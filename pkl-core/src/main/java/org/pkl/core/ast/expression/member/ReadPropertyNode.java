/*
 * Copyright © 2024-2026 Apple Inc. and the Pkl project authors. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.pkl.core.ast.expression.member;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.*;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.source.SourceSection;
import org.jspecify.annotations.Nullable;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.MemberLookupMode;
import org.pkl.core.ast.member.ClassProperty;
import org.pkl.core.ast.member.ObjectMember;
import org.pkl.core.runtime.*;
import org.pkl.core.runtime.VmReference.VmReferenceAccessError;
import org.pkl.core.util.ErrorMessages;

@NodeInfo(shortName = ".")
@ImportStatic({BaseModule.class, VmUtils.class})
@NodeChild(value = "receiverNode", type = ExpressionNode.class)
public abstract class ReadPropertyNode extends ExpressionNode {
  protected final Identifier propertyName;
  private final MemberLookupMode lookupMode;
  private final boolean needsConst;
  @CompilationFinal private boolean isConstChecked;

  protected ReadPropertyNode(
      SourceSection sourceSection,
      Identifier propertyName,
      MemberLookupMode lookupMode,
      boolean needsConst) {

    super(sourceSection);
    this.propertyName = propertyName;
    this.lookupMode = lookupMode;
    this.needsConst = needsConst;

    assert !propertyName.isLocalProp() : "Must use ReadLocalPropertyNode for local properties.";
  }

  protected ReadPropertyNode(
      SourceSection sourceSection, Identifier propertyName, boolean needsConst) {
    this(sourceSection, propertyName, MemberLookupMode.EXPLICIT_RECEIVER, needsConst);
  }

  protected ReadPropertyNode(SourceSection sourceSection, Identifier propertyName) {
    this(sourceSection, propertyName, MemberLookupMode.EXPLICIT_RECEIVER, false);
  }

  /**
   * Returns the object member of the property being read, or {@code null} if the receiver is not an
   * object and its class has no such property, or if the receiver object has no such member.
   */
  public @Nullable ObjectMember getObjectMember(VirtualFrame frame) {
    var receiver = getReceiverNode().executeGeneric(frame);
    if (receiver instanceof VmObjectLike objectLike) {
      return VmUtils.findMember(objectLike, propertyName);
    }
    var property = VmUtils.getClass(receiver).getProperty(propertyName);
    return property == null ? null : property.getInitializer();
  }

  protected abstract ExpressionNode getReceiverNode();

  protected String getReferenceErrorHint(VmReference reference, VmReferenceAccessError err) {
    var myType = reference.getReferentType();
    return switch (err.getErrorType()) {
      case CANNOT_FIND_MEMBER ->
          err.getType().equals(myType)
              ? ErrorMessages.create("cannotFindPropertyInType", propertyName, myType)
              : ErrorMessages.create(
                  "cannotFindPropertyInType2", propertyName, myType, err.getType());
      case EXTERNAL_MEMBER ->
          ErrorMessages.create("cannotReferenceExternalProperty", propertyName, err.getType());
      case DEFAULT_MEMBER ->
          ErrorMessages.create(
              "cannotReferenceDefaultProperty",
              ((VmType.ClassType) err.getType()).getVmClass().getSimpleName());
      case EXTERNAL_CLASS ->
          ErrorMessages.create(
              "cannotReferencePropertyInExternalClass", propertyName, err.getType());
    };
  }

  @Specialization
  protected VmReference evalReference(VmReference receiver) {
    assert lookupMode == MemberLookupMode.EXPLICIT_RECEIVER;
    try {
      return receiver.withPropertyAccess(propertyName);
    } catch (VmReferenceAccessError err) {
      CompilerDirectives.transferToInterpreter();
      throw exceptionBuilder()
          .evalError("cannotFindPropertyInObjectNoHint", propertyName, receiver.getType())
          .withHint(getReferenceErrorHint(receiver, err))
          .build();
    }
  }

  // This method effectively covers `VmObject receiver` but is implemented in a more
  // efficient way. See:
  // https://www.graalvm.org/22.0/graalvm-as-a-platform/language-implementation-framework/TruffleLibraries/#strategy-2-java-interfaces
  @Specialization(guards = "receiver.getClass() == cachedClass", limit = "99")
  protected Object evalObject(
      VirtualFrame frame,
      Object receiver,
      @Cached("getVmObjectSubclassOrNull(receiver)") Class<? extends VmObjectLike> cachedClass,
      @Cached("create()") IndirectCallNode callNode) {

    var object = cachedClass.cast(receiver);
    checkConst(object);
    var result = VmUtils.readMemberOrNull(this, object, propertyName, true, callNode);
    if (result != null) return result;

    CompilerDirectives.transferToInterpreter();
    throw cannotFindProperty(VmUtils.getOwner(frame), object);
  }

  // specializations for all other types
  @Specialization(guards = "receiver.getClass() == cachedClass", limit = "99")
  protected Object evalOther(
      VirtualFrame frame,
      Object receiver,
      @Cached("receiver.getClass()") @SuppressWarnings("unused") Class<?> cachedClass,
      @Cached("resolveProperty(getOwner(frame), receiver)") ClassProperty resolvedProperty,
      @Cached("createCallNode(resolvedProperty)") DirectCallNode callNode) {

    return callNode.call(receiver, resolvedProperty.getOwner(), resolvedProperty.getName());
  }

  protected static @Nullable Class<? extends VmObjectLike> getVmObjectSubclassOrNull(Object value) {
    // OK to perform slow cast here (not a guard)
    return value instanceof VmObjectLike objectLike ? objectLike.getClass() : null;
  }

  protected ClassProperty resolveProperty(VmObjectLike owner, Object value) {
    var clazz = VmUtils.getClass(value);
    var propertyDef = clazz.getProperty(propertyName);
    if (propertyDef != null) return propertyDef;

    CompilerDirectives.transferToInterpreter();
    throw cannotFindProperty(owner, clazz.getPrototype());
  }

  // This method should only be used for standard library properties implemented as nodes.
  protected static DirectCallNode createCallNode(ClassProperty resolvedProperty) {
    var callTarget = resolvedProperty.getInitializer().getCallTarget();
    return DirectCallNode.create(callTarget);
  }

  @TruffleBoundary
  private VmException cannotFindProperty(VmObjectLike owner, VmObjectLike receiver) {
    return exceptionBuilder()
        .cannotFindProperty(receiver, owner, propertyName, true, lookupMode, getReceiverNode())
        .build();
  }

  // Only ever need to check once per node because `needsConst` is only true in the case of:
  //
  // * implicit receiver in class (and module) bodies
  // * `local const` object members
  //
  // and the const-ness of a resolved property cannot be changed by subclasses / amending objects.
  private void checkConst(VmObjectLike receiver) {
    if (needsConst && !isConstChecked) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      var property = receiver.getVmClass().getProperty(propertyName);
      if (property != null && !property.isConst()) {
        throw exceptionBuilder().evalError("propertyMustBeConst", propertyName.toString()).build();
      }
      var objectMember = receiver.getMember(propertyName);
      if (objectMember != null && !objectMember.isConst()) {
        throw exceptionBuilder().evalError("propertyMustBeConst", propertyName.toString()).build();
      }
      if (property == null && objectMember == null) {
        // fall through; `cannotFindProperty` gets thrown when we attempt to read the property.
        return;
      }
      isConstChecked = true;
    }
  }
}
