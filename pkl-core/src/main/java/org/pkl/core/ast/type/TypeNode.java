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
package org.pkl.core.ast.type;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.CompilationFinal;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.profiles.LoopConditionProfile;
import com.oracle.truffle.api.source.SourceSection;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PType;
import org.pkl.core.PklBugException;
import org.pkl.core.ast.*;
import org.pkl.core.ast.expression.primary.GetModuleNode;
import org.pkl.core.ast.expression.primary.GetReceiverClassNode;
import org.pkl.core.ast.expression.primary.GetReceiverNode;
import org.pkl.core.ast.frame.WriteFrameSlotNode;
import org.pkl.core.ast.frame.WriteFrameSlotNodeGen;
import org.pkl.core.ast.internal.SyntheticNode;
import org.pkl.core.ast.member.DefaultPropertyBodyNode;
import org.pkl.core.ast.member.ListingOrMappingTypeCastNode;
import org.pkl.core.ast.member.ObjectMember;
import org.pkl.core.ast.member.UntypedObjectMemberNode;
import org.pkl.core.runtime.*;
import org.pkl.core.runtime.TypeParameter.OwnerType;
import org.pkl.core.stdlib.VmObjectFactory;
import org.pkl.core.util.EconomicMaps;
import org.pkl.core.util.EconomicSets;
import org.pkl.core.util.LateInit;
import org.pkl.core.util.MutableBoolean;

public abstract class TypeNode extends PklNode {
  @CompilationFinal private @Nullable VmType type;

  /// Type node that corresponds to a user-defined class (or module class).
  public interface UserClassTypeNode {
    VmType getType();
  }

  protected TypeNode(SourceSection sourceSection) {
    super(sourceSection);
  }

  protected abstract VmType doGetType();

  public VmType getType() {
    if (type == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      type = doGetType();
    }
    return type;
  }

  @Override
  public final Node deepCopy() {
    // Reset cached type after deepCopy
    // This avoids incorrect getType() returns in this case:
    // ```
    // typealias List2<E> = List<E>
    // res1: List2<Int>
    // ```
    // 1. Evaluator.evaluateSchema runs
    // 2. List2 alias is exported: VmTypeAlias -> TypeAlias, body is exported TypeNode -> VmType
    // (cached) -> PType
    // 3. res1 property is exported: TypeAliasTypeNode is exported -> aliasedType is exported
    // (post-instantiation deepCopy), but includes copied cached VmType
    var copy = (TypeNode) super.deepCopy();
    copy.type = null;
    return copy;
  }

  public boolean isNoopTypeCheck() {
    return false;
  }

  public abstract FrameSlotKind getFrameSlotKind();

  /// Initializes this node's frame slot. Called if this node is a function/method parameter type.
  /// Kept separate from constructor so that [TypeAliasTypeNode] can initialize frame slot of its
  /// cloned child node.
  public abstract TypeNode initWriteSlotNode(int slot);

  /// Checks if `value` conforms to this type.
  ///
  /// Possibly returns a new object with type-casted members, in the case of [MappingTypeNode] or
  /// [ListingTypeNode].
  ///
  /// If [VmLocalContext#shouldEagerTypecheck()] is true, this method will always do an eager check.
  ///
  /// If not, throws a [VmTypeMismatchException].
  public final Object execute(VirtualFrame frame, Object value) {
    var localContext = VmLanguage.get(this).localContext.get();
    if (localContext.shouldEagerTypecheck()) {
      return executeEagerly(frame, value);
    }
    return executeLazily(frame, value);
  }

  /// Checks if `value` conforms to this type, and possibly casts it in the case of
  /// [MappingTypeNode] or [ListingTypeNode].
  protected abstract Object executeLazily(VirtualFrame frame, Object value);

  /// Checks if `value` conforms to this type, and possibly casts its value.
  ///
  /// If `value` is conforming, sets `slot` to `value`. Otherwise, throws a
  /// [VmTypeMismatchException].
  public abstract Object executeAndSet(VirtualFrame frame, Object value);

  /// Checks if `value` conforms to this type.
  ///
  /// In the case of a parameterized [VmObject] (e.g. [VmListing]), shallow-force and check its
  /// members.
  public Object executeEagerly(VirtualFrame frame, Object value) {
    return executeLazily(frame, value);
  }

  // method arguments are used when default value contains a root node
  public @Nullable Object createDefaultValue(
      VirtualFrame frame,
      VmLanguage language,
      // header section of the property or method that carries the type annotation
      SourceSection headerSection,
      // qualified name of the property or method that carries the type annotation
      String qualifiedName,
      boolean isPreCall,
      VmTypeArgument @Nullable [] typeArgumentOverrides) {
    return null;
  }

  // method arguments are used when default value contains a root node
  public final @Nullable Object createDefaultValue(
      VirtualFrame frame,
      VmLanguage language,
      // header section of the property or method that carries the type annotation
      SourceSection headerSection,
      // qualified name of the property or method that carries the type annotation
      String qualifiedName) {
    return createDefaultValue(frame, language, headerSection, qualifiedName, false, null);
  }

  @Idempotent
  public final boolean isFinalType() {
    var ret = new MutableBoolean(true);
    acceptTypeNode(
        true,
        typeNode -> {
          // assumption: don't need to worry about `NonFinalClassTypeNode`
          if (typeNode instanceof NonFinalSelfTypeNode
              || (typeNode instanceof TypeVariableNode typeVariable
                  && typeVariable.ownerType == TypeParameter.OwnerType.METHOD)) {
            ret.set(false);
            return false;
          }
          return true;
        });
    return ret.get();
  }

  public final boolean isSelfType() {
    var ret = new MutableBoolean(false);
    acceptTypeNode(
        true,
        typeNode -> {
          if (typeNode instanceof NonFinalSelfTypeNode || typeNode instanceof FinalSelfTypeNode) {
            ret.set(true);
            return false;
          }
          return true;
        });
    return ret.get();
  }

  public final boolean getTypeArgumentRequiresFrame() {
    var ret = new MutableBoolean(false);
    acceptTypeNode(
        true,
        typeNode -> {
          if (typeNode instanceof ConstrainedTypeNode
              || typeNode instanceof NonFinalSelfTypeNode
              || typeNode instanceof ListingOrMappingTypeNode // lazy checks need captured frame
              || (typeNode instanceof TypeVariableNode typeVar
                  && typeVar.ownerType == TypeParameter.OwnerType.METHOD)) {
            ret.set(true);
            return false;
          }
          return true;
        });
    return ret.get();
  }

  /// Visit child type nodes of this type.
  protected abstract boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer);

  @TruffleBoundary
  protected VmTypeMismatchException constraintException(Object value, SourceSection sourceSection) {
    throw new VmTypeMismatchException.Constraint(
        sourceSection,
        value,
        sourceSection,
        Map.of(new SyntheticNode(sourceSection), List.of(false)));
  }

  public static TypeNode forClass(SourceSection sourceSection, VmClass clazz) {
    return clazz.isClosed()
        ? new FinalClassTypeNode(sourceSection, clazz)
        : TypeNodeFactory.NonFinalClassTypeNodeGen.create(sourceSection, clazz);
  }

  public static PType export(@Nullable TypeNode node) {
    return node != null ? node.getType().export() : PType.UNKNOWN;
  }

  public static VmTyped getMirror(@Nullable TypeNode node) {
    return node != null ? node.getMirror() : MirrorFactories.unknownTypeFactory.create(null);
  }

  public static VmList getMirrors(TypeNode[] nodes) {
    var builder = VmList.EMPTY.builder();
    for (var node : nodes) {
      builder.add(node.getMirror());
    }
    return builder.build();
  }

  public VmTyped getMirror() {
    return MirrorFactories.classTypeFactory.create(this);
  }

  public VmList getTypeArgumentMirrors() {
    return VmList.EMPTY;
  }

  protected final VmTypeMismatchException typeMismatch(Object actualValue, Object expectedType) {
    return new VmTypeMismatchException.Simple(sourceSection, actualValue, expectedType);
  }

  /// Base class for types whose `executeAndSet` method assigns values to slots with
  /// `frame.setXYZ(slot, value)`.
  public abstract static class FrameSlotTypeNode extends TypeNode {
    @CompilationFinal protected int slot = -1;

    protected FrameSlotTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    public TypeNode initWriteSlotNode(int slot) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      this.slot = slot;
      return this;
    }
  }

  public abstract static class IntSlotTypeNode extends FrameSlotTypeNode {
    protected IntSlotTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    public final FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Long;
    }

    @Override
    public final Object executeAndSet(VirtualFrame frame, Object value) {
      execute(frame, value);
      frame.setLong(slot, (long) value);
      return value;
    }
  }

  public abstract static class ObjectSlotTypeNode extends FrameSlotTypeNode {
    protected ObjectSlotTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    public final FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Object;
    }

    @Override
    public final Object executeAndSet(VirtualFrame frame, Object value) {
      var result = execute(frame, value);
      frame.setObject(slot, result);
      return result;
    }
  }

  /// Base class for types whose `executeAndSet` method assigns values to slots with a
  /// `WriteFrameSlotNode`.
  public abstract static class WriteFrameSlotTypeNode extends TypeNode {
    @Child @LateInit private WriteFrameSlotNode writeSlotNode;

    protected WriteFrameSlotTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    public final FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Illegal;
    }

    @Override
    public TypeNode initWriteSlotNode(int slot) {
      writeSlotNode = WriteFrameSlotNodeGen.create(VmUtils.unavailableSourceSection(), slot, null);
      return this;
    }

    @Override
    public final Object executeAndSet(VirtualFrame frame, Object value) {
      var result = executeLazily(frame, value);
      writeSlotNode.executeWithValue(frame, result);
      return result;
    }
  }

  /// The `unknown` type.
  public static final class UnknownTypeNode extends WriteFrameSlotTypeNode {
    public UnknownTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return VmType.UnknownType.INSTANCE;
    }

    @Override
    public boolean isNoopTypeCheck() {
      return true;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      // do nothing
      return value;
    }

    public VmTyped getMirror() {
      return MirrorFactories.unknownTypeFactory.create(null);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  /// The `nothing` type.
  public static final class NothingTypeNode extends TypeNode {
    public NothingTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return VmType.NothingType.INSTANCE;
    }

    @Override
    public TypeNode initWriteSlotNode(int slot) {
      // do nothing
      return this;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      throw new VmTypeMismatchException.Nothing(sourceSection, value);
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      executeLazily(frame, value);
      // guaranteed to never run (execute will always throw).
      CompilerDirectives.transferToInterpreter();
      throw PklBugException.unreachableCode();
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Illegal;
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.nothingTypeFactory.create(null);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  /// The `module` or `this` type for a final module or class.
  public static final class FinalSelfTypeNode extends ObjectSlotTypeNode {
    private final VmClass clazz;
    private final Function<VmClass, VmType> typeConstructor;
    private final VmObjectFactory<Void> mirrorFactory;

    private FinalSelfTypeNode(
        SourceSection sourceSection,
        VmClass clazz,
        Function<VmClass, VmType> typeConstructor,
        VmObjectFactory<Void> mirrorFactory) {
      super(sourceSection);
      this.clazz = clazz;
      this.typeConstructor = typeConstructor;
      this.mirrorFactory = mirrorFactory;
    }

    public static FinalSelfTypeNode moduleType(SourceSection sourceSection, VmClass clazz) {
      return new FinalSelfTypeNode(
          sourceSection, clazz, VmType.FinalModuleType::new, MirrorFactories.moduleTypeFactory);
    }

    public static FinalSelfTypeNode thisType(SourceSection sourceSection, VmClass clazz) {
      return new FinalSelfTypeNode(
          sourceSection, clazz, VmType.FinalThisType::new, MirrorFactories.thisTypeFactory);
    }

    @Override
    protected VmType doGetType() {
      return typeConstructor.apply(clazz);
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (VmUtils.getClass(value) == clazz) return value;
      throw typeMismatch(value, clazz);
    }

    @Override
    public VmTyped getMirror() {
      return mirrorFactory.create(null);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return TypeNode.createDefaultValue(clazz);
    }
  }

  /// The `module` or `this` type for an open module or class.
  public static final class NonFinalSelfTypeNode extends ObjectSlotTypeNode {
    private final VmClass clazz; // only used by getVmClass()
    @Child private ExpressionNode getTargetNode;
    private final Function<VmClass, VmType> typeConstructor;
    private final VmObjectFactory<Void> mirrorFactory;

    private NonFinalSelfTypeNode(
        SourceSection sourceSection,
        VmClass clazz,
        ExpressionNode getTargetNode,
        Function<VmClass, VmType> typeConstructor,
        VmObjectFactory<Void> mirrorFactory) {
      super(sourceSection);
      this.clazz = clazz;
      this.getTargetNode = getTargetNode;
      this.typeConstructor = typeConstructor;
      this.mirrorFactory = mirrorFactory;
    }

    public static NonFinalSelfTypeNode moduleType(SourceSection sourceSection, VmClass clazz) {
      return new NonFinalSelfTypeNode(
          sourceSection,
          clazz,
          new GetModuleNode(sourceSection),
          VmType.NonFinalModuleType::new,
          MirrorFactories.moduleTypeFactory);
    }

    public static NonFinalSelfTypeNode thisType(SourceSection sourceSection, VmClass clazz) {
      return new NonFinalSelfTypeNode(
          sourceSection,
          clazz,
          new GetReceiverNode(),
          VmType.NonFinalThisType::new,
          MirrorFactories.thisTypeFactory);
    }

    @Override
    protected VmType doGetType() {
      return typeConstructor.apply(clazz);
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      var clazz = ((VmObjectLike) getTargetNode.executeGeneric(frame)).getVmClass();
      if (clazz.isSuperclassOf(VmUtils.getClass(value))) return value;
      throw typeMismatch(value, clazz);
    }

    @Override
    public VmTyped getMirror() {
      return mirrorFactory.create(null);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      var clazz = ((VmObjectLike) getTargetNode.executeGeneric(frame)).getVmClass();
      return TypeNode.createDefaultValue(clazz);
    }
  }

  public static final class StringLiteralTypeNode extends ObjectSlotTypeNode {
    private final String literal;

    public StringLiteralTypeNode(SourceSection sourceSection, String literal) {
      super(sourceSection);
      this.literal = literal;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.StringLiteralType(literal);
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (literal.equals(value)) return value;

      throw typeMismatch(value, literal);
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.stringLiteralTypeFactory.create(this);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    @Override
    public Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return literal;
    }

    public String getLiteral() {
      return literal;
    }
  }

  public static final class TypedTypeNode extends ObjectSlotTypeNode {
    public TypedTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getTypedClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmTyped) return value;

      throw typeMismatch(value, BaseModule.getTypedClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class DynamicTypeNode extends ObjectSlotTypeNode {
    public DynamicTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getDynamicClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmDynamic) return value;

      throw typeMismatch(value, BaseModule.getDynamicClass());
    }

    @Override
    public Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return VmDynamic.empty();
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  /// A non-open and non-abstract class type. Since this node is not used for
  /// String/Boolean/Int/Float and their supertypes, only `VmValue`s can possibly pass its type
  /// check.
  public static final class FinalClassTypeNode extends ObjectSlotTypeNode
      implements UserClassTypeNode {
    private final VmClass clazz;

    public FinalClassTypeNode(SourceSection sourceSection, VmClass clazz) {
      super(sourceSection);
      this.clazz = clazz;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(clazz);
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmValue vmValue && clazz == vmValue.getVmClass()) return value;
      throw typeMismatch(value, clazz);
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      // `List<X>` is represented by `ListTypeNode`,
      // but `List` is represented by `FinalClassTypeNode`
      return createUnknownTypeArgumentMirrors(clazz);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {

      return TypeNode.createDefaultValue(clazz);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  /// An `open` or `abstract` class type. Since this node is not used for String/Boolean/Int/Float
  /// and their supertypes, only [VmValue]s can possibly pass its type check.
  public abstract static class NonFinalClassTypeNode extends ObjectSlotTypeNode
      implements UserClassTypeNode {
    protected final VmClass clazz;

    public NonFinalClassTypeNode(SourceSection sourceSection, VmClass clazz) {
      super(sourceSection);
      this.clazz = clazz;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(clazz);
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      // `Collection<X>` is represented by `CollectionTypeNode`,
      // but `Collection` is represented by `NonFinalClassTypeNode`
      return createUnknownTypeArgumentMirrors(clazz);
    }

    @ExplodeLoop
    @SuppressWarnings("unused")
    @Specialization(guards = "value.getVmClass() == cachedClass")
    protected Object eval(
        VmValue value,
        @Cached("value.getVmClass()") VmClass cachedClass,
        @Cached("clazz.isSuperclassOf(cachedClass)") boolean isSuperclass) {
      if (isSuperclass) return value;
      throw typeMismatch(value, clazz);
    }

    @Specialization
    protected Object eval(VmValue value) {
      if (clazz.isSuperclassOf(value.getVmClass())) return value;
      throw typeMismatch(value, clazz);
    }

    @Fallback
    protected Object eval(Object value) {
      throw typeMismatch(value, clazz);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return TypeNode.createDefaultValue(clazz);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static class NullableTypeNode extends WriteFrameSlotTypeNode {
    @Child private TypeNode elementTypeNode;

    public NullableTypeNode(SourceSection sourceSection, TypeNode elementTypeNode) {
      super(sourceSection);
      this.elementTypeNode = elementTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.NullableType(elementTypeNode.getType());
    }

    public TypeNode getElementTypeNode() {
      return elementTypeNode;
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.nullableTypeFactory.create(this);
    }

    public VmTyped getElementTypeMirror() {
      return elementTypeNode.getMirror();
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return VmNull.withDefault(
          elementTypeNode.createDefaultValue(
              frame, language, headerSection, qualifiedName, isPreCall, typeArgumentOverrides));
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmNull) {
        // do nothing
        return value;
      }
      return elementTypeNode.executeLazily(frame, value);
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (value instanceof VmNull) {
        // do nothing
        return value;
      }
      return elementTypeNode.executeEagerly(frame, value);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this) && elementTypeNode.acceptTypeNode(visitTypeArguments, consumer);
    }
  }

  public abstract static class UnionTypeNode extends WriteFrameSlotTypeNode {
    @Children final TypeNode[] elementTypeNodes;
    private final int defaultIndex;

    public UnionTypeNode(
        SourceSection sourceSection, int defaultIndex, TypeNode[] elementTypeNodes) {
      super(sourceSection);
      assert elementTypeNodes.length > 0;
      this.elementTypeNodes = elementTypeNodes;
      this.defaultIndex = defaultIndex;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.UnionType(defaultIndex, toTypes(elementTypeNodes));
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.unionTypeFactory.create(this);
    }

    public final VmList getElementTypeMirrors() {
      return getMirrors(elementTypeNodes);
    }

    public final TypeNode[] getElementTypeNodes() {
      return elementTypeNodes;
    }

    @Override
    public final boolean isNoopTypeCheck() {
      for (var element : elementTypeNodes) {
        if (!element.isNoopTypeCheck()) return false;
      }
      return true;
    }

    @Override
    public final @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {

      return defaultIndex == -1
          ? null
          : elementTypeNodes[defaultIndex].createDefaultValue(
              frame, language, headerSection, qualifiedName, isPreCall, typeArgumentOverrides);
    }

    /// Tells if the union type should be eagerly checked or not (shallow-force members of
    /// Listing/Mapping).
    ///
    /// Union types should be eagerly checked if two of the alternatives are the same generic type;
    /// e.g. `Listing<Person>|Listing<Animal>`
    @TruffleBoundary
    protected final boolean shouldEagerCheck() {
      var seenParameterizedClasses = EconomicSets.<VmClass>create();
      var ret = new MutableBoolean(false);
      this.acceptTypeNode(
          false,
          typeNode -> {
            if (!typeNode.getType().isParametric()) {
              return true;
            }
            var typeNodeClass = typeNode.getType().getVmClass();
            if (typeNodeClass == null) {
              return true;
            }
            if (seenParameterizedClasses.contains(typeNodeClass)) {
              ret.set(true);
              return false;
            } else {
              EconomicSets.add(seenParameterizedClasses, typeNodeClass);
              return true;
            }
          });
      return ret.get();
    }

    // All members failed to type check; if enabled, re-execute type checks to generate power
    // assertions.
    //
    // Intentionally no `@ExplodeLoop` because this is the error path (prevent error path code from
    // exploding the compiled IR node count).
    //
    // Needs a `MaterializedFrame` (rather than VirtualFrame): this method is called from within an
    // `@ExplodeLoop` caller, and passing a VirtualFrame into a separately-compiled method called
    // from a loop makes Graal's escape analysis unable to prove the frame can stay virtual across
    // the call, causing a permanent "must not let virtual object escape" bailout.
    //
    // Materializing here is fine; this only runs once all union members have already failed to type
    // check.
    protected final VmTypeMismatchException.Union computeLazyUnionMismatch(
        MaterializedFrame frame,
        Object value,
        VmTypeMismatchException[] typeMismatches,
        boolean shouldEagerCheck,
        VmLocalContext localContext,
        boolean wasInTypeTest) {
      localContext.setInTypeTest(wasInTypeTest);
      if (VmContext.get(this).getPowerAssertionsEnabled()
          && (!wasInTypeTest || localContext.hasActiveTracker())) {
        for (var i = 0; i < elementTypeNodes.length; i++) {
          var elementTypeNode = elementTypeNodes[i];
          try {
            if (shouldEagerCheck) {
              elementTypeNode.executeEagerly(frame, value);
            } else {
              elementTypeNode.executeLazily(frame, value);
            }
          } catch (VmTypeMismatchException e) {
            typeMismatches[i] = e;
          }
        }
      }
      return new VmTypeMismatchException.Union(sourceSection, value, this, typeMismatches);
    }

    // All members failed to type check; if enabled, re-execute type checks to generate power
    // assertions.
    //
    // Intentionally no `@ExplodeLoop` because this is the error path (prevent error path code from
    // exploding the compiled IR node count).
    //
    // Needs a `MaterializedFrame`, see comment on `computeLazyUnionMismatch` for details.
    protected final VmTypeMismatchException.Union computeEagerUnionMismatch(
        MaterializedFrame frame,
        Object value,
        VmTypeMismatchException[] typeMismatches,
        VmLocalContext localContext,
        boolean wasInTypeTest) {
      localContext.setInTypeTest(wasInTypeTest);
      if (VmContext.get(this).getPowerAssertionsEnabled()
          && (!wasInTypeTest || localContext.hasActiveTracker())) {
        for (var i = 0; i < elementTypeNodes.length; i++) {
          try {
            elementTypeNodes[i].executeEagerly(frame, value);
          } catch (VmTypeMismatchException e) {
            typeMismatches[i] = e;
          }
        }
      }
      return new VmTypeMismatchException.Union(sourceSection, value, this, typeMismatches);
    }
  }

  public static class UnionTypeNodeExploded extends UnionTypeNode {
    public UnionTypeNodeExploded(
        SourceSection sourceSection, int defaultIndex, TypeNode[] elementTypeNodes) {
      super(sourceSection, defaultIndex, elementTypeNodes);
    }

    @Override
    @ExplodeLoop
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (!consumer.accept(this)) {
        return false;
      }
      for (var elementTypeNode : elementTypeNodes) {
        if (!elementTypeNode.acceptTypeNode(visitTypeArguments, consumer)) {
          return false;
        }
      }
      return true;
    }

    @SuppressWarnings("DuplicatedCode")
    @ExplodeLoop
    protected final Object executeLazily(VirtualFrame frame, Object value) {
      // escape analysis should remove this allocation in compiled code
      var typeMismatches = new VmTypeMismatchException[elementTypeNodes.length];

      // disallow power assertions from triggering in case one union member checks successfully
      var localContext = VmLanguage.get(this).localContext.get();
      var wasInTypeTest = localContext.isInTypeTest();
      localContext.setInTypeTest(true);

      // Do eager checks (shallow-force) if there are two listings or two mappings represented.
      // (we can't know that `new Listing { 0; "hi" }[0]` fails for `Listing<Int>|Listing<String>`
      // without checking both index 0 and index 1).
      var shouldEagerCheck = shouldEagerCheck();
      for (var i = 0; i < elementTypeNodes.length; i++) {
        var elementTypeNode = elementTypeNodes[i];
        try {
          var result =
              shouldEagerCheck
                  ? elementTypeNode.executeEagerly(frame, value)
                  : elementTypeNode.executeLazily(frame, value);
          localContext.setInTypeTest(wasInTypeTest);
          return result;
        } catch (VmTypeMismatchException e) {
          typeMismatches[i] = e;
        }
      }

      throw computeLazyUnionMismatch(
          frame.materialize(),
          value,
          typeMismatches,
          shouldEagerCheck,
          localContext,
          wasInTypeTest);
    }

    @ExplodeLoop
    public final Object executeEagerly(VirtualFrame frame, Object value) {
      // escape analysis should remove this allocation in compiled code
      var typeMismatches = new VmTypeMismatchException[elementTypeNodes.length];

      // disallow power assertions from triggering in case one union member checks successfully
      var localContext = VmLanguage.get(this).localContext.get();
      var wasInTypeTest = localContext.isInTypeTest();
      localContext.setInTypeTest(true);

      for (var i = 0; i < elementTypeNodes.length; i++) {
        // eager checks
        try {
          var result = elementTypeNodes[i].executeEagerly(frame, value);
          localContext.setInTypeTest(wasInTypeTest);
          return result;
        } catch (VmTypeMismatchException e) {
          typeMismatches[i] = e;
        }
      }

      throw computeEagerUnionMismatch(
          frame.materialize(), value, typeMismatches, localContext, wasInTypeTest);
    }
  }

  public static class UnionTypeNodeLooped extends UnionTypeNode {
    private final LoopConditionProfile loopConditionProfile = LoopConditionProfile.create();

    public UnionTypeNodeLooped(
        SourceSection sourceSection, int defaultIndex, TypeNode[] elementTypeNodes) {
      super(sourceSection, defaultIndex, elementTypeNodes);
    }

    // keep in sync with UnionTypeNodeExploded.acceptTypeNode
    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (!consumer.accept(this)) {
        return false;
      }
      for (var i = 0; loopConditionProfile.inject(i < elementTypeNodes.length); i++) {
        if (!elementTypeNodes[i].acceptTypeNode(visitTypeArguments, consumer)) {
          return false;
        }
      }
      return true;
    }

    @SuppressWarnings("DuplicatedCode")
    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      // escape analysis should remove this allocation in compiled code
      var typeMismatches = new VmTypeMismatchException[elementTypeNodes.length];
      var materializedFrame = frame.materialize();

      // disallow power assertions from triggering in case one union member checks successfully
      var localContext = VmLanguage.get(this).localContext.get();
      var wasInTypeTest = localContext.isInTypeTest();
      localContext.setInTypeTest(true);

      // Do eager checks (shallow-force) if there are two listings or two mappings represented.
      // (we can't know that `new Listing { 0; "hi" }[0]` fails for `Listing<Int>|Listing<String>`
      // without checking both index 0 and index 1).
      var shouldEagerCheck = shouldEagerCheck();
      for (var i = 0; loopConditionProfile.inject(i < elementTypeNodes.length); i++) {
        var elementTypeNode = elementTypeNodes[i];
        try {
          var result =
              shouldEagerCheck
                  ? elementTypeNode.executeEagerly(materializedFrame, value)
                  : elementTypeNode.executeLazily(materializedFrame, value);
          localContext.setInTypeTest(wasInTypeTest);
          return result;
        } catch (VmTypeMismatchException e) {
          typeMismatches[i] = e;
        }
      }

      throw computeLazyUnionMismatch(
          materializedFrame, value, typeMismatches, shouldEagerCheck, localContext, wasInTypeTest);
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      // escape analysis should remove this allocation in compiled code
      var typeMismatches = new VmTypeMismatchException[elementTypeNodes.length];
      var materializedFrame = frame.materialize();

      // disallow power assertions from triggering in case one union member checks successfully
      var localContext = VmLanguage.get(this).localContext.get();
      var wasInTypeTest = localContext.isInTypeTest();
      localContext.setInTypeTest(true);

      for (var i = 0; loopConditionProfile.inject(i < elementTypeNodes.length); i++) {
        // eager checks
        try {
          var result = elementTypeNodes[i].executeEagerly(materializedFrame, value);
          localContext.setInTypeTest(wasInTypeTest);
          return result;
        } catch (VmTypeMismatchException e) {
          typeMismatches[i] = e;
        }
      }

      throw computeEagerUnionMismatch(
          materializedFrame, value, typeMismatches, localContext, wasInTypeTest);
    }
  }

  public static final class UnionOfStringLiteralsTypeNode extends ObjectSlotTypeNode {
    private final int defaultIndex;
    private final List<String> declaredStringLiterals;
    // intentionally not marked `@Child` because this only used for metadata, and never executed.
    private final @Nullable TypeNode originalUnionTypeNode;
    private final Set<String> stringLiterals;

    UnionOfStringLiteralsTypeNode(
        SourceSection sourceSection,
        int defaultIndex,
        List<String> declaredStringLiterals,
        @Nullable TypeNode originalUnionTypeNode) {
      super(sourceSection);
      assert !declaredStringLiterals.isEmpty();
      this.defaultIndex = defaultIndex;
      this.declaredStringLiterals = declaredStringLiterals;
      this.originalUnionTypeNode = originalUnionTypeNode;
      this.stringLiterals = new HashSet<>(declaredStringLiterals);
    }

    @Override
    @TruffleBoundary
    protected VmType doGetType() {
      if (originalUnionTypeNode != null) {
        return originalUnionTypeNode.getType();
      }
      return new VmType.UnionType(defaultIndex, declaredStringLiterals.toArray(new String[0]));
    }

    @Override
    public VmTyped getMirror() {
      if (originalUnionTypeNode != null) {
        return originalUnionTypeNode.getMirror();
      }
      return MirrorFactories.unionOfStringLiteralsTypeFactory.create(this);
    }

    public VmList getElementTypeMirrors() {
      var builder = VmList.EMPTY.builder();
      for (var literal : declaredStringLiterals) {
        builder.add(MirrorFactories.stringLiteralTypeFactory2.create(literal));
      }
      return builder.build();
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (contains(value)) return value;
      throw typeMismatch(value, declaredStringLiterals);
    }

    @TruffleBoundary
    private boolean contains(Object value) {
      //noinspection SuspiciousMethodCalls
      return stringLiterals.contains(value);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    @Override
    public @Nullable String createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      if (defaultIndex == -1) {
        return null;
      }
      return declaredStringLiterals.get(defaultIndex);
    }

    public int getDefaultIndex() {
      return defaultIndex;
    }

    public List<String> getDeclaredStringLiterals() {
      return declaredStringLiterals;
    }
  }

  public static final class CollectionTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode elementTypeNode;
    private final LoopConditionProfile listLoopProfile = LoopConditionProfile.create();
    private final LoopConditionProfile setLoopProfile = LoopConditionProfile.create();

    public CollectionTypeNode(SourceSection sourceSection, TypeNode elementTypeNode) {
      super(sourceSection);
      this.elementTypeNode = elementTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getCollectionClass(), elementTypeNode.getType());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmList vmList) {
        return evalList(frame, vmList);
      }
      if (value instanceof VmSet vmSet) {
        return evalSet(frame, vmSet);
      }
      throw typeMismatch(value, BaseModule.getCollectionClass());
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (value instanceof VmList vmList) {
        return evalListEagerly(frame, vmList);
      }
      if (value instanceof VmSet vmSet) {
        // sets are always checked eagerly
        return evalSet(frame, vmSet);
      }
      throw typeMismatch(value, BaseModule.getCollectionClass());
    }

    @Override
    public Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return VmList.EMPTY;
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(elementTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this) && elementTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }

    @SuppressWarnings("DuplicatedCode")
    private Object evalList(VirtualFrame frame, VmList value) {
      var ret = value;
      var idx = 0;
      listLoopProfile.profileCounted(value.getLength());

      for (var i = 0; listLoopProfile.inject(i < value.getLength()); i++) {
        TruffleSafepoint.poll(this);
        var elem = value.get(i);
        var result = elementTypeNode.executeLazily(frame, elem);
        if (result != elem) {
          ret = ret.replace(idx, result);
        }
        idx++;
      }

      LoopNode.reportLoopCount(this, value.getLength());
      return ret;
    }

    private Object evalListEagerly(VirtualFrame frame, VmList value) {
      var length = value.getLength();
      listLoopProfile.profileCounted(length);
      for (var i = 0; listLoopProfile.inject(i < length); i++) {
        TruffleSafepoint.poll(this);
        elementTypeNode.executeEagerly(frame, value.get(i));
      }

      LoopNode.reportLoopCount(this, length);
      return value;
    }

    private Object evalSet(VirtualFrame frame, VmSet value) {
      var iterator = value.iterator();
      var count = 0;
      while (setLoopProfile.inject(iterator.hasNext())) {
        TruffleSafepoint.poll(this);
        elementTypeNode.executeEagerly(frame, iterator.next());
        count++;
      }
      LoopNode.reportLoopCount(this, count);
      return value;
    }
  }

  public static final class ListTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode elementTypeNode;

    public ListTypeNode(SourceSection sourceSection, TypeNode elementTypeNode) {
      super(sourceSection);
      this.elementTypeNode = elementTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getListClass(), elementTypeNode.getType());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this) && elementTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }

    @Override
    public Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return VmList.EMPTY;
    }

    public TypeNode getElementTypeNode() {
      return elementTypeNode;
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(elementTypeNode.getMirror());
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (!(value instanceof VmList vmList)) {
        throw typeMismatch(value, BaseModule.getListClass());
      }
      if (elementTypeNode.isNoopTypeCheck()) return vmList;

      for (var elem : vmList) {
        TruffleSafepoint.poll(this);
        elementTypeNode.executeEagerly(frame, elem);
      }

      LoopNode.reportLoopCount(this, vmList.getLength());
      return value;
    }

    @SuppressWarnings("DuplicatedCode")
    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (!(value instanceof VmList vmList)) {
        throw typeMismatch(value, BaseModule.getListClass());
      }
      if (elementTypeNode.isNoopTypeCheck()) return vmList;
      var ret = vmList;
      var idx = 0;

      for (var elem : vmList) {
        TruffleSafepoint.poll(this);
        var result = elementTypeNode.executeLazily(frame, elem);
        if (result != elem) {
          ret = ret.replace(idx, result);
        }
        idx++;
      }

      LoopNode.reportLoopCount(this, vmList.getLength());
      return ret;
    }
  }

  public abstract static class SetTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode elementTypeNode;

    protected SetTypeNode(SourceSection sourceSection, TypeNode elementTypeNode) {
      super(sourceSection);
      this.elementTypeNode = elementTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getSetClass(), elementTypeNode.getType());
    }

    @Override
    public final Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return VmSet.EMPTY;
    }

    public TypeNode getElementTypeNode() {
      return elementTypeNode;
    }

    @Override
    public final VmList getTypeArgumentMirrors() {
      return VmList.of(elementTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this) && elementTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }

    @Specialization
    protected Object eval(VirtualFrame frame, VmSet value) {
      if (elementTypeNode.isNoopTypeCheck()) return value;
      for (var elem : value) {
        TruffleSafepoint.poll(this);
        // no point doing a lazy check because set members have their hash code computed, which
        // necessarily deep-forces them.
        elementTypeNode.executeEagerly(frame, elem);
      }

      LoopNode.reportLoopCount(this, value.getLength());
      return value;
    }

    @Fallback
    protected Object fallback(Object value) {
      throw typeMismatch(value, BaseModule.getSetClass());
    }
  }

  public static final class MapTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode keyTypeNode;
    @Child private TypeNode valueTypeNode;

    public MapTypeNode(SourceSection sourceSection, TypeNode keyTypeNode, TypeNode valueTypeNode) {
      super(sourceSection);
      this.keyTypeNode = keyTypeNode;
      this.valueTypeNode = valueTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(
          BaseModule.getMapClass(), keyTypeNode.getType(), valueTypeNode.getType());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmMap vmMap) {
        TruffleSafepoint.poll(this);
        return eval(frame, vmMap);
      }
      throw typeMismatch(value, BaseModule.getMapClass());
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (value instanceof VmMap vmMap) {
        TruffleSafepoint.poll(this);
        return evalEager(frame, vmMap);
      }
      throw typeMismatch(value, BaseModule.getMapClass());
    }

    @Override
    public Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {

      return VmMap.EMPTY;
    }

    public TypeNode getValueTypeNode() {
      return valueTypeNode;
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(keyTypeNode.getMirror(), valueTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this)
            && keyTypeNode.acceptTypeNode(true, consumer)
            && valueTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }

    private Object eval(VirtualFrame frame, VmMap value) {
      if (keyTypeNode.isNoopTypeCheck() && valueTypeNode.isNoopTypeCheck()) return value;
      var ret = value;

      for (var entry : value) {
        var key = VmUtils.getKey(entry);
        keyTypeNode.executeEagerly(frame, key);
        var result = valueTypeNode.executeLazily(frame, VmUtils.getValue(entry));
        if (result != VmUtils.getValue(entry)) {
          ret = ret.put(key, result);
        }
      }

      LoopNode.reportLoopCount(this, value.getLength());
      return ret;
    }

    private Object evalEager(VirtualFrame frame, VmMap value) {
      if (keyTypeNode.isNoopTypeCheck() && valueTypeNode.isNoopTypeCheck()) return value;
      for (var entry : value) {
        keyTypeNode.executeEagerly(frame, VmUtils.getKey(entry));
        valueTypeNode.executeEagerly(frame, VmUtils.getValue(entry));
      }

      LoopNode.reportLoopCount(this, value.getLength());
      return value;
    }
  }

  public static final class ListingTypeNode extends ListingOrMappingTypeNode {
    public ListingTypeNode(
        SourceSection sourceSection, VmLanguage language, TypeNode valueTypeNode) {
      super(sourceSection, language, null, valueTypeNode);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getListingClass(), valueTypeNode.getType());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (!(value instanceof VmListing vmListing)) {
        throw typeMismatch(value, BaseModule.getListingClass());
      }
      if (vmListing.isValueTypeKnownSubtypeOf(valueTypeNode)) {
        return vmListing;
      }
      return new VmListing(
          frame.materialize(),
          vmListing,
          EconomicMaps.emptyMap(),
          vmListing.getLength(),
          getValueTypeCastNode(frame.getFrameDescriptor()),
          VmUtils.getReceiver(frame),
          VmUtils.getOwner(frame));
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (!(value instanceof VmListing vmListing)) {
        throw typeMismatch(value, BaseModule.getListingClass());
      }
      doEagerCheck(frame, vmListing);
      return value;
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(valueTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this) && valueTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }
  }

  public static final class MappingTypeNode extends ListingOrMappingTypeNode {
    public MappingTypeNode(
        SourceSection sourceSection,
        VmLanguage language,
        TypeNode keyTypeNode,
        TypeNode valueTypeNode) {
      super(sourceSection, language, keyTypeNode, valueTypeNode);
    }

    @Override
    protected VmType doGetType() {
      assert keyTypeNode != null;
      return new VmType.ClassType(
          BaseModule.getMappingClass(), keyTypeNode.getType(), valueTypeNode.getType());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (!(value instanceof VmMapping vmMapping)) {
        throw typeMismatch(value, BaseModule.getMappingClass());
      }
      // execute type checks on mapping keys
      doEagerCheck(frame, vmMapping, false, true);
      if (vmMapping.isValueTypeKnownSubtypeOf(valueTypeNode)) {
        return vmMapping;
      }
      return new VmMapping(
          frame.materialize(),
          vmMapping,
          EconomicMaps.emptyMap(),
          getValueTypeCastNode(frame.getFrameDescriptor()),
          VmUtils.getReceiver(frame),
          VmUtils.getOwner(frame));
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (!(value instanceof VmMapping vmMapping)) {
        throw typeMismatch(value, BaseModule.getMappingClass());
      }
      doEagerCheck(frame, vmMapping, false, false);
      return value;
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      assert keyTypeNode != null;
      return VmList.of(keyTypeNode.getMirror(), valueTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        assert keyTypeNode != null;
        return consumer.accept(this) && valueTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }
  }

  public abstract static class ListingOrMappingTypeNode extends ObjectSlotTypeNode {
    private final VmLanguage language;
    @Child protected @Nullable TypeNode keyTypeNode;
    @Child protected TypeNode valueTypeNode;
    // Not a @Child: a RootNode must never be adopted as a child (it always has a null parent).
    // It is only ever invoked indirectly, via an IndirectCallNode held by the VmListing/VmMapping
    // values this type node produces (see ElementOrEntryNode).
    @Nullable protected ListingOrMappingTypeCastNode valueTypeCastNode;

    protected ListingOrMappingTypeNode(
        SourceSection sourceSection,
        VmLanguage language,
        @Nullable TypeNode keyTypeNode,
        TypeNode valueTypeNode) {
      super(sourceSection);
      this.language = language;
      this.keyTypeNode = keyTypeNode;
      this.valueTypeNode = valueTypeNode;
    }

    private boolean isListing() {
      return keyTypeNode == null;
    }

    public @Nullable TypeNode getKeyTypeNode() {
      return keyTypeNode;
    }

    public TypeNode getValueTypeNode() {
      return valueTypeNode;
    }

    protected ListingOrMappingTypeCastNode getValueTypeCastNode(FrameDescriptor descriptor) {
      if (valueTypeCastNode == null) {
        CompilerDirectives.transferToInterpreterAndInvalidate();
        // `valueTypeNode` is already an adopted @Child of `this`, and is also executed directly
        // by `this` (see executeEagerly()/executeLazily() below). It must not be reused as a
        // @Child of a second, unrelated root node -- a node can only ever have one parent, and
        // doing so corrupts `valueTypeNode.getRootNode()`, which breaks the compiler's ability to
        // constant-fold context/language lookups reached through it.
        valueTypeCastNode =
            new ListingOrMappingTypeCastNode(
                language, descriptor, (TypeNode) valueTypeNode.deepCopy(), getRootNode().getName());
      }
      return valueTypeCastNode;
    }

    @TruffleBoundary
    private Object newEmptyListingOrMapping() {
      if (isListing()) {
        return new VmListing(
            VmUtils.createEmptyMaterializedFrame(),
            BaseModule.getListingClass().getPrototype(),
            EconomicMaps.create(),
            0);
      }

      return new VmMapping(
          VmUtils.createEmptyMaterializedFrame(),
          BaseModule.getMappingClass().getPrototype(),
          EconomicMaps.create());
    }

    @TruffleBoundary
    private Object newEmptyListingOrMapping(ObjectMember defaultMember) {
      if (isListing()) {
        return new VmListing(
            VmUtils.createEmptyMaterializedFrame(),
            BaseModule.getListingClass().getPrototype(),
            EconomicMaps.of(Identifier.DEFAULT, defaultMember),
            0);
      }

      return new VmMapping(
          VmUtils.createEmptyMaterializedFrame(),
          BaseModule.getMappingClass().getPrototype(),
          EconomicMaps.of(Identifier.DEFAULT, defaultMember));
    }

    @TruffleBoundary
    private ObjectMember createDefaultMember(
        SourceSection headerSection, String qualifiedName, @Nullable Object defaultMemberValue) {
      var defaultMember =
          new ObjectMember(
              headerSection,
              headerSection,
              VmModifier.HIDDEN,
              Identifier.DEFAULT,
              VmUtils.concat(qualifiedName, ".default"));
      if (defaultMemberValue == null) {
        defaultMember.initMemberNode(
            new UntypedObjectMemberNode(
                language,
                new FrameDescriptor(),
                defaultMember,
                new DefaultPropertyBodyNode(headerSection, Identifier.DEFAULT, null)));
      } else {
        //noinspection ConstantConditions
        defaultMember.initConstantValue(
            new VmFunction(
                // Assumption: don't need to set the correct `thisValue`
                // because it is guaranteed to be never accessed.
                VmUtils.createEmptyMaterializedFrame(),
                null,
                1,
                new SimpleRootNode(
                    language,
                    new FrameDescriptor(),
                    headerSection,
                    VmUtils.concat(defaultMember.getQualifiedName(), ".<function>"),
                    new ConstantValueNode(defaultMemberValue)),
                null));
      }
      return defaultMember;
    }

    // either (if defaultMemberValue != null):
    // x: Listing<Foo> // = new Listing {
    //   default = name -> new Foo {}
    // }
    // or (if defaultMemberValue == null):
    // x: Listing<Int> // = new Listing {
    //   default = Undefined()
    // }
    @Override
    public final Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {

      if (valueTypeNode instanceof UnknownTypeNode) {
        return newEmptyListingOrMapping();
      }

      var defaultMemberValue =
          valueTypeNode.createDefaultValue(
              frame, language, headerSection, qualifiedName, isPreCall, typeArgumentOverrides);

      var defaultMember = createDefaultMember(headerSection, qualifiedName, defaultMemberValue);

      return newEmptyListingOrMapping(defaultMember);
    }

    protected void doEagerCheck(VirtualFrame frame, VmObject object) {
      doEagerCheck(
          frame,
          object,
          keyTypeNode == null || keyTypeNode.isNoopTypeCheck(),
          valueTypeNode.isNoopTypeCheck());
    }

    protected void doEagerCheck(
        VirtualFrame frame,
        VmObject object,
        boolean skipKeyTypeChecks,
        boolean skipValueTypeChecks) {
      if (skipKeyTypeChecks && skipValueTypeChecks) return;

      var loopCount = 0;

      // similar to shallow forcing
      for (var owner = object; owner != null; owner = owner.getParent()) {
        var cursor = EconomicMaps.getEntries(owner.getMembers());
        while (cursor.advance()) {
          TruffleSafepoint.poll(this);
          loopCount += 1;
          var member = cursor.getValue();
          if (member.isProp()) continue;

          var memberKey = cursor.getKey();

          if (!skipKeyTypeChecks) {
            assert keyTypeNode != null;
            try {
              keyTypeNode.executeEagerly(frame, memberKey);
            } catch (VmTypeMismatchException e) {
              putStackFrame(member, e);
              throw e;
            }
          }

          if (!skipValueTypeChecks) {
            var memberValue = object.getCachedValue(memberKey);
            if (memberValue == null) {
              memberValue = member.getConstantValue();
              if (memberValue == null) {
                var callTarget = member.getCallTarget();
                memberValue = callTarget.call(object, owner, memberKey);
              }
              object.setCachedValue(memberKey, memberValue);
            }
            valueTypeNode.executeEagerly(frame, memberValue);
          }
        }
      }

      LoopNode.reportLoopCount(this, loopCount);
    }

    @TruffleBoundary
    private void putStackFrame(ObjectMember member, VmTypeMismatchException e) {
      e.putInsertedStackFrame(
          getRootNode().getCallTarget(),
          VmUtils.createStackFrame(member.getHeaderSection(), member.getQualifiedName()));
    }
  }

  // A type such as `(Int, String) -> Duration`.
  public abstract static class FunctionTypeNode extends ObjectSlotTypeNode {
    private final TypeNode[] parameterTypeNodes;
    private final TypeNode returnTypeNode;

    protected FunctionTypeNode(
        SourceSection sourceSection, TypeNode[] parameterTypeNodes, TypeNode returnTypeNode) {
      super(sourceSection);
      this.parameterTypeNodes = parameterTypeNodes;
      this.returnTypeNode = returnTypeNode;
    }

    @Override
    protected VmType doGetType() {
      var typeArguments = toTypes(parameterTypeNodes, parameterTypeNodes.length + 1);
      typeArguments[parameterTypeNodes.length] = returnTypeNode.getType();
      return new VmType.ClassType(
          BaseModule.getFunctionNClass(parameterTypeNodes.length), typeArguments);
    }

    @Override
    public final VmTyped getMirror() {
      return MirrorFactories.functionTypeFactory.create(this);
    }

    public final VmList getParameterTypeMirrors() {
      return getMirrors(parameterTypeNodes);
    }

    public final VmTyped getReturnTypeMirror() {
      return returnTypeNode.getMirror();
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    protected VmClass getVmClass() {
      return BaseModule.getFunctionNClass(parameterTypeNodes.length);
    }

    @SuppressWarnings("unused")
    @Specialization(guards = "value.getVmClass() == getVmClass()")
    protected Object eval(VmFunction value) {
      // do nothing
      return value;
    }

    @Fallback
    protected Object fallback(Object value) {
      throw typeMismatch(value, getVmClass());
    }
  }

  // A type such as `Function<Duration>` (but not `FunctionN<...>`).
  public abstract static class FunctionClassTypeNode extends ObjectSlotTypeNode {
    private final TypeNode typeArgumentNode;

    protected FunctionClassTypeNode(SourceSection sourceSection, TypeNode typeArgumentNode) {
      super(sourceSection);
      this.typeArgumentNode = typeArgumentNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getFunctionClass(), typeArgumentNode.getType());
    }

    public final VmList getTypeArgumentMirrors() {
      return VmList.of(typeArgumentNode.getMirror());
    }

    @Specialization
    protected Object eval(VmFunction value) {
      // do nothing
      return value;
    }

    @Fallback
    protected void fallback(Object value) {
      throw typeMismatch(value, BaseModule.getFunctionClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  // A type such as `Function2<Int, String, Duration>`.
  public abstract static class FunctionNClassTypeNode extends ObjectSlotTypeNode {
    private final TypeNode[] typeArgumentNodes;

    protected FunctionNClassTypeNode(SourceSection sourceSection, TypeNode[] typeArgumentNodes) {
      super(sourceSection);
      this.typeArgumentNodes = typeArgumentNodes;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(
          BaseModule.getFunctionNClass(typeArgumentNodes.length - 1), toTypes(typeArgumentNodes));
    }

    public final VmList getTypeArgumentMirrors() {
      return getMirrors(typeArgumentNodes);
    }

    protected VmClass getVmClass() {
      return BaseModule.getFunctionNClass(typeArgumentNodes.length - 1);
    }

    @SuppressWarnings("unused")
    @Specialization(guards = "value.getVmClass() == getVmClass()")
    protected Object eval(VmFunction value) {
      // do nothing
      return value;
    }

    @Fallback
    protected Object fallback(Object value) {
      throw typeMismatch(value, getVmClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public abstract static class ReferenceTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode domainTypeNode;
    @Child private TypeNode referentTypeNode;
    @Child private ExpressionNode getReceiverClassNode;
    @Child private ExpressionNode getModuleNode;

    public ReferenceTypeNode(
        SourceSection sourceSection, TypeNode domainTypeNode, TypeNode referentTypeNode) {
      super(sourceSection);
      this.domainTypeNode = domainTypeNode;
      this.referentTypeNode = referentTypeNode;
      this.getReceiverClassNode = new GetReceiverClassNode(sourceSection);
      this.getModuleNode = new GetModuleNode(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(
          RefModule.getReferenceClass(), domainTypeNode.getType(), referentTypeNode.getType());
    }

    @Specialization
    protected Object eval(VirtualFrame frame, VmReference value) {
      if (domainTypeNode.isNoopTypeCheck() && referentTypeNode.isNoopTypeCheck()) {
        return value;
      }

      var realType = (VmType.ClassType) getType().reify(frame);
      try {
        domainTypeNode.execute(frame, value.getDomain());
      } catch (VmTypeMismatchException e) {
        CompilerDirectives.transferToInterpreter();
        throw typeMismatch(value, realType);
      }

      var module = (VmTyped) getModuleNode.executeGeneric(frame);
      if (value.referentTypeIsSubtypeOf(
          realType.getTypeArguments()[1],
          (VmClass) getReceiverClassNode.executeGeneric(frame),
          module.getVmClass())) {
        return value;
      }

      throw typeMismatch(value, realType);
    }

    @Fallback
    protected Object fallback(Object value) {
      throw typeMismatch(value, RefModule.getReferenceClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments)
        return consumer.accept(this)
            && consumer.accept(domainTypeNode)
            && consumer.accept(referentTypeNode);
      return consumer.accept(this);
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(domainTypeNode.getMirror(), referentTypeNode.getMirror());
    }
  }

  public static final class PairTypeNode extends ObjectSlotTypeNode {
    @Child private TypeNode firstTypeNode;
    @Child private TypeNode secondTypeNode;

    public PairTypeNode(
        SourceSection sourceSection, TypeNode firstTypeNode, TypeNode secondTypeNode) {
      super(sourceSection);
      this.firstTypeNode = firstTypeNode;
      this.secondTypeNode = secondTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(
          BaseModule.getPairClass(), firstTypeNode.getType(), secondTypeNode.getType());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmPair vmPair) {
        var first = firstTypeNode.executeLazily(frame, vmPair.getFirst());
        var second = secondTypeNode.executeLazily(frame, vmPair.getSecond());
        if (first == vmPair.getFirst() && second == vmPair.getSecond()) {
          return vmPair;
        }
        return new VmPair(first, second);
      }
      throw typeMismatch(value, BaseModule.getPairClass());
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      if (value instanceof VmPair vmPair) {
        firstTypeNode.executeEagerly(frame, vmPair.getFirst());
        secondTypeNode.executeEagerly(frame, vmPair.getSecond());
        return value;
      }
      throw typeMismatch(value, BaseModule.getPairClass());
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(firstTypeNode.getMirror(), secondTypeNode.getMirror());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this)
            && firstTypeNode.acceptTypeNode(true, consumer)
            && secondTypeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }
  }

  public static class VarArgsTypeNode extends ObjectSlotTypeNode {
    private final TypeNode elementTypeNode; // not a child: never executes

    public VarArgsTypeNode(SourceSection sourceSection, TypeNode elementTypeNode) {
      super(sourceSection);
      this.elementTypeNode = elementTypeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getVarArgsClass(), elementTypeNode.getType());
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      CompilerDirectives.transferToInterpreter();
      throw exceptionBuilder()
          .evalError("internalStdLibClass", "VarArgs")
          .withSourceSection(headerSection)
          .build();
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      CompilerDirectives.transferToInterpreter();
      throw exceptionBuilder().evalError("internalStdLibClass", "VarArgs").build();
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class TypeVariableNode extends WriteFrameSlotTypeNode {
    private final TypeParameter typeParameter;
    private final int levelsUp;
    private final TypeParameter.OwnerType ownerType;
    @Child private CallTypeArgumentNode callTypeArgumentNode;

    public TypeVariableNode(
        SourceSection sourceSection,
        TypeParameter typeParameter,
        TypeParameter.OwnerType ownerType,
        int levelsUp) {
      super(sourceSection);
      this.typeParameter = typeParameter;
      this.ownerType = ownerType;
      this.levelsUp = levelsUp;
      callTypeArgumentNode = CallTypeArgumentNodeGen.create(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.TypeVariableType(typeParameter, ownerType, levelsUp);
    }

    public TypeParameter getTypeParameter() {
      return typeParameter;
    }

    @Override
    public boolean isNoopTypeCheck() {
      return levelsUp < 0 || ownerType != TypeParameter.OwnerType.METHOD;
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeVariableFactory.create(this);
    }

    public VmTyped getTypeParameterMirror() {
      return MirrorFactories.typeParameterFactory.create(typeParameter);
    }

    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      return doExecute(frame, value, false);
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      return doExecute(frame, value, true);
    }

    private Object doExecute(VirtualFrame frame, Object value, boolean lazy) {
      if (ownerType != OwnerType.METHOD) return value;

      var typeArg = VmUtils.getTypeArgumentOrNull(frame, typeParameter.slot(), levelsUp);
      if (typeArg == null) return value;

      try {
        return callTypeArgumentNode.execute(frame, typeArg, value, lazy);
      } catch (VmTypeMismatchException e) {
        CompilerDirectives.transferToInterpreter();
        if (!VmUtils.sourceSectionContains(sourceSection, e.sourceSection)) {
          var rootNode = getRootNode();
          e.putInsertedStackFrame(
              rootNode.getCallTarget(),
              VmUtils.createStackFrame(sourceSection, rootNode.getName()));
        }
        throw e;
      }
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }

    private @Nullable VmTypeArgument getTypeArgumentForDefaultValue(
        VirtualFrame frame, boolean isPreCall, VmTypeArgument @Nullable [] typeArgumentOverrides) {
      // when creating default value for a method argument, the type node is 1 level _lower_ than
      // what was resolved lexically.
      //
      // edge case: if `levelsUp == 0`, we need to resolve the type argument from
      // `typeArgumentOverrides` rather than the frame.
      //
      // e.g.
      // ```
      // function foo<T>(arg: T)
      // res = foo<Person>(new {}) // `Person` is passed in via `typeArgumentOverrides`
      // ```
      if (levelsUp == 0 && isPreCall) {
        return typeArgumentOverrides == null ? null : typeArgumentOverrides[typeParameter.index()];
      }
      return VmUtils.getTypeArgumentOrNull(frame, typeParameter.slot(), levelsUp);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      if (ownerType != OwnerType.METHOD) return null;

      var typeArg = getTypeArgumentForDefaultValue(frame, isPreCall, typeArgumentOverrides);
      if (typeArg != null) {
        return typeArg.createDefaultValue(language, headerSection, qualifiedName);
      }

      return null;
    }
  }

  public static final class NonNullTypeAliasTypeNode extends WriteFrameSlotTypeNode {
    public NonNullTypeAliasTypeNode() {
      super(VmUtils.unavailableSourceSection());
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(BaseModule.getNonNullTypeAlias());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof VmNull) {
        throw constraintException(value, BaseModule.getNonNullTypeAlias().getConstraintSection());
      }
      return value;
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static sealed class IntMaskSlotTypeNode extends IntSlotTypeNode
      permits UInt8TypeAliasTypeNode {
    protected final long mask;
    private final VmTypeAlias typeAlias;

    public IntMaskSlotTypeNode(VmTypeAlias typeAlias, long mask) {
      super(VmUtils.unavailableSourceSection());
      this.mask = mask;
      this.typeAlias = typeAlias;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(typeAlias, BaseModule.getIntClass());
    }

    @Override
    protected final Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long l) {
        if ((l & mask) == l) return value;

        var sourceSection = typeAlias.getConstraintSection();
        throw constraintException(value, sourceSection);
      }

      throw new VmTypeMismatchException.Simple(
          typeAlias.getBaseTypeSection(), value, BaseModule.getIntClass());
    }

    @Override
    public final VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    protected final boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class UInt8TypeAliasTypeNode extends IntMaskSlotTypeNode {
    public UInt8TypeAliasTypeNode() {
      super(BaseModule.getUInt8TypeAlias(), 0x00000000000000FFL);
    }
  }

  public static final class Int8TypeAliasTypeNode extends IntSlotTypeNode {
    public Int8TypeAliasTypeNode() {
      super(VmUtils.unavailableSourceSection());
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(BaseModule.getInt8TypeAlias(), BaseModule.getIntClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long l) {
        if (l == l.byteValue()) return value;

        var sourceSection = BaseModule.getInt8TypeAlias().getConstraintSection();
        throw constraintException(value, sourceSection);
      }

      throw new VmTypeMismatchException.Simple(
          BaseModule.getInt8TypeAlias().getBaseTypeSection(), value, BaseModule.getIntClass());
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class Int16TypeAliasTypeNode extends IntSlotTypeNode {
    public Int16TypeAliasTypeNode() {
      super(VmUtils.unavailableSourceSection());
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(BaseModule.getInt16TypeAlias(), BaseModule.getIntClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long l) {
        if (l == l.shortValue()) return value;

        var sourceSection = BaseModule.getInt16TypeAlias().getConstraintSection();
        throw constraintException(value, sourceSection);
      }

      throw new VmTypeMismatchException.Simple(
          BaseModule.getInt16TypeAlias().getBaseTypeSection(), value, BaseModule.getIntClass());
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class Int32TypeAliasTypeNode extends IntSlotTypeNode {
    public Int32TypeAliasTypeNode() {
      super(VmUtils.unavailableSourceSection());
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(BaseModule.getInt32TypeAlias(), BaseModule.getIntClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long l) {
        if (l == l.intValue()) return value;

        throw constraintException(value, BaseModule.getInt32TypeAlias().getConstraintSection());
      }

      throw new VmTypeMismatchException.Simple(
          BaseModule.getInt32TypeAlias().getBaseTypeSection(), value, BaseModule.getIntClass());
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class TypeAliasTypeNode extends TypeNode {
    private final VmTypeAlias typeAlias;
    private final TypeNode[] typeArgumentNodes;
    @Child private TypeNode aliasedTypeNode;

    public TypeAliasTypeNode(
        SourceSection sourceSection, VmTypeAlias typeAlias, TypeNode[] typeArgumentNodes) {
      super(sourceSection);

      if (!typeAlias.isInitialized()) {
        CompilerDirectives.transferToInterpreter();
        throw exceptionBuilder().evalError("cyclicTypeAlias").build();
      }

      if (typeArgumentNodes.length > 0
          && typeArgumentNodes.length != typeAlias.getTypeParameterCount()) {
        CompilerDirectives.transferToInterpreter();
        throw exceptionBuilder()
            .evalError(
                "wrongTypeArgumentCount",
                typeAlias.getTypeParameterCount(),
                typeArgumentNodes.length)
            .build();
      }

      this.typeAlias = typeAlias;
      this.typeArgumentNodes = typeArgumentNodes;
      aliasedTypeNode = typeAlias.instantiate(typeArgumentNodes);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.AliasType(typeAlias, toTypes(typeArgumentNodes), aliasedTypeNode.getType());
    }

    public VmTypeAlias getTypeAlias() {
      return typeAlias;
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return aliasedTypeNode.getFrameSlotKind();
    }

    @Override
    public TypeNode initWriteSlotNode(int slot) {
      aliasedTypeNode.initWriteSlotNode(slot);
      return this;
    }

    @Override
    public VmTyped getMirror() {
      return MirrorFactories.typeAliasTypeFactory.create(this);
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return getMirrors(typeArgumentNodes);
    }

    protected Object executeLazily(VirtualFrame frame, Object value) {
      try {
        return aliasedTypeNode.executeLazily(frame, value);
      } catch (VmTypeMismatchException e) {
        throw withInsertedStackFrame(e);
      }
    }

    /// See docstring on [TypeAliasTypeNode#executeLazily].
    @Override
    public Object executeEagerly(VirtualFrame frame, Object value) {
      try {
        return aliasedTypeNode.executeEagerly(frame, value);
      } catch (VmTypeMismatchException e) {
        throw withInsertedStackFrame(e);
      }
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      try {
        return aliasedTypeNode.executeAndSet(frame, value);
      } catch (VmTypeMismatchException e) {
        throw withInsertedStackFrame(e);
      }
    }

    @TruffleBoundary
    private VmTypeMismatchException withInsertedStackFrame(VmTypeMismatchException e) {
      // include the typealias usage site in the call stack
      e.putInsertedStackFrame(
          getRootNode().getCallTarget(),
          VmUtils.createStackFrame(sourceSection, getRootNode().getName()));
      return e;
    }

    @TruffleBoundary
    private VmFunction newMixin(VmLanguage language, String qualifiedName) {
      //noinspection ConstantConditions
      return new VmFunction(
          VmUtils.createEmptyMaterializedFrame(),
          // Assumption: don't need to set the correct `thisValue`
          // because it is guaranteed to be never accessed.
          null,
          1,
          new IdentityMixinNode(
              language,
              new FrameDescriptor(),
              getSourceSection(),
              qualifiedName,
              typeArgumentNodes.length == 1
                  ?
                  // shouldn't need to deepCopy() this node because it isn't used as @Child
                  // anywhere else
                  typeArgumentNodes[0]
                  : null),
          null);
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      if (typeAlias == BaseModule.getMixinTypeAlias()) {
        return newMixin(language, qualifiedName);
      }

      return aliasedTypeNode.createDefaultValue(
          frame, language, headerSection, qualifiedName, isPreCall, typeArgumentOverrides);
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this) && aliasedTypeNode.acceptTypeNode(visitTypeArguments, consumer);
    }

    public TypeNode getAliasedTypeNode() {
      return aliasedTypeNode;
    }
  }

  public static final class ConstrainedTypeNode extends TypeNode {

    private final VmLanguage language;
    @Child private TypeNode childNode;
    @Children private final TypeConstraintNode[] constraintNodes;
    @CompilationFinal private @Nullable FrameDescriptor fallbackFrameDescriptor;

    public ConstrainedTypeNode(
        SourceSection sourceSection,
        VmLanguage language,
        TypeNode childNode,
        TypeConstraintNode[] constraintNodes) {
      super(sourceSection);
      this.language = language;
      this.childNode = childNode;
      this.constraintNodes = constraintNodes;
    }

    @Override
    @TruffleBoundary
    protected VmType doGetType() {
      return new VmType.ConstrainedType(
          childNode.getType(),
          Arrays.stream(constraintNodes).map(TypeConstraintNode::export).toArray(String[]::new),
          System.identityHashCode(this));
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return childNode.getFrameSlotKind();
    }

    @Override
    public TypeNode initWriteSlotNode(int slot) {
      childNode.initWriteSlotNode(slot);
      return this;
    }

    private FrameDescriptor getFallbackFrameDescriptor() {
      if (fallbackFrameDescriptor == null) {
        CompilerDirectives.transferToInterpreterAndInvalidate();
        fallbackFrameDescriptor = VmUtils.createCustomThisFrameDescriptor();
      }
      return fallbackFrameDescriptor;
    }

    @ExplodeLoop
    protected Object executeLazily(VirtualFrame frame, Object value) {
      var ret = childNode.executeLazily(frame, value);

      var localContext = language.localContext.get();
      var prevShouldTypeCheck = localContext.shouldEagerTypecheck();
      localContext.shouldEagerTypecheck(true);
      var descriptor = frame.getFrameDescriptor();
      VirtualFrame constraintFrame;
      if (descriptor.getNumberOfSlots() == 0) {
        // Caller frame has no slots (e.g. an inlined constrained typealias in a 0-local root node).
        // Execute constraints on a 1-slot frame so 0-local root nodes stay 0-slot.
        constraintFrame =
            Truffle.getRuntime()
                .createVirtualFrame(frame.getArguments(), getFallbackFrameDescriptor());
        constraintFrame.setObject(0, value);
      } else {
        constraintFrame = frame;
        VmUtils.setCustomThis(constraintFrame, value);
      }
      try {
        for (var node : constraintNodes) {
          node.execute(constraintFrame);
        }
        return ret;
      } finally {
        localContext.shouldEagerTypecheck(prevShouldTypeCheck);
      }
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      var ret = execute(frame, value);
      childNode.executeAndSet(frame, ret);
      return ret;
    }

    @Override
    public @Nullable Object createDefaultValue(
        VirtualFrame frame,
        VmLanguage language,
        SourceSection headerSection,
        String qualifiedName,
        boolean isPreCall,
        VmTypeArgument @Nullable [] typeArgumentOverrides) {
      return childNode.createDefaultValue(
          frame, language, headerSection, qualifiedName, isPreCall, typeArgumentOverrides);
    }

    public SourceSection getBaseTypeSection() {
      return childNode.getSourceSection();
    }

    public SourceSection getFirstConstraintSection() {
      return constraintNodes[0].getSourceSection();
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (!consumer.accept(this)) {
        return false;
      }
      return childNode.acceptTypeNode(visitTypeArguments, consumer);
    }

    public VmTyped getMirror() {
      // pkl:reflect doesn't currently expose constraints
      return childNode.getMirror();
    }
  }

  public static final class AnyTypeNode extends WriteFrameSlotTypeNode {
    public AnyTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getAnyClass());
    }

    @Override
    public boolean isNoopTypeCheck() {
      return true;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      // do nothing
      return value;
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class StringTypeNode extends ObjectSlotTypeNode {
    public StringTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getStringClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof String) return value;

      throw typeMismatch(value, BaseModule.getStringClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class NumberTypeNode extends FrameSlotTypeNode {
    public NumberTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getNumberClass());
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Illegal;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long || value instanceof Double) return value;

      throw typeMismatch(value, BaseModule.getNumberClass());
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      var kind = frame.getFrameDescriptor().getSlotKind(slot);
      if (value instanceof Long l) {
        if (kind == FrameSlotKind.Double || kind == FrameSlotKind.Object) {
          frame.getFrameDescriptor().setSlotKind(slot, FrameSlotKind.Object);
          frame.setObject(slot, l);
        } else {
          frame.getFrameDescriptor().setSlotKind(slot, FrameSlotKind.Long);
          frame.setLong(slot, l);
        }
        return value;
      } else if (value instanceof Double d) {
        if (kind == FrameSlotKind.Long || kind == FrameSlotKind.Object) {
          frame.getFrameDescriptor().setSlotKind(slot, FrameSlotKind.Object);
          frame.setObject(slot, d);
        } else {
          frame.getFrameDescriptor().setSlotKind(slot, FrameSlotKind.Double);
          frame.setDouble(slot, d);
        }
        return value;
      } else {
        throw typeMismatch(value, BaseModule.getNumberClass());
      }
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class IntTypeNode extends IntSlotTypeNode {
    public IntTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getIntClass());
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Long) return value;

      throw typeMismatch(value, BaseModule.getIntClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class FloatTypeNode extends FrameSlotTypeNode {
    public FloatTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getFloatClass());
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Double;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Double) return value;

      throw typeMismatch(value, BaseModule.getFloatClass());
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      executeLazily(frame, value);
      frame.setDouble(slot, (double) value);
      return value;
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public static final class BooleanTypeNode extends FrameSlotTypeNode {
    public BooleanTypeNode(SourceSection sourceSection) {
      super(sourceSection);
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getBooleanClass());
    }

    @Override
    public FrameSlotKind getFrameSlotKind() {
      return FrameSlotKind.Boolean;
    }

    @Override
    protected Object executeLazily(VirtualFrame frame, Object value) {
      if (value instanceof Boolean) return value;

      throw typeMismatch(value, BaseModule.getBooleanClass());
    }

    @Override
    public Object executeAndSet(VirtualFrame frame, Object value) {
      execute(frame, value);
      frame.setBoolean(slot, (boolean) value);
      return value;
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      return consumer.accept(this);
    }
  }

  public abstract static class ClassClassTypeNode extends ObjectSlotTypeNode {

    @Child private TypeNode typeNode;
    @CompilationFinal private boolean initialized = false;
    @CompilationFinal private @Nullable VmClass clazz = null;

    public ClassClassTypeNode(SourceSection sourceSection, TypeNode typeNode) {
      super(sourceSection);
      this.typeNode = typeNode;
    }

    @Override
    protected VmType doGetType() {
      return new VmType.ClassType(BaseModule.getClassClass(), typeNode.getType());
    }

    private void initVmClass() {
      if (initialized) return;

      CompilerDirectives.transferToInterpreterAndInvalidate();
      initialized = true;

      var type = typeNode.getType();
      while (type instanceof VmType.AliasType typeAliasType) {
        type = typeAliasType.getAliasedType();
      }

      if (type == VmType.UnknownType.INSTANCE || type instanceof VmType.TypeVariableType) {
        clazz = BaseModule.getAnyClass();
      } else if (!type.isParametric()) {
        clazz = type.getVmClass();
      }
    }

    @Specialization
    protected Object eval(VmClass value) {
      // safe to init clazz here (instead of on init and typealias instantiate)
      // because in the typealias case this node will never execute prior to instantiation
      initVmClass();

      // Fast path: all classes match Class<Any> / Class<unknown> / Class<type arg>.
      // In this case, skip the subclass check and behave like a bare `Class` type annotation.
      if (clazz == BaseModule.getAnyClass()) {
        return value;
      }

      // clazz will be null iff the type arg is a not a valid class type
      if (clazz == null) {
        throw new VmTypeMismatchException.ClassType(sourceSection, value, getType());
      }

      if (!value.isSubclassOf(clazz)) {
        throw new VmTypeMismatchException.ClassType(sourceSection, value, clazz);
      }

      return value;
    }

    @Fallback
    protected Object fallback(Object value) {
      throw typeMismatch(value, BaseModule.getClassClass());
    }

    @Override
    protected boolean acceptTypeNode(boolean visitTypeArguments, TypeNodeConsumer consumer) {
      if (visitTypeArguments) {
        return consumer.accept(this) && typeNode.acceptTypeNode(true, consumer);
      }
      return consumer.accept(this);
    }

    @Override
    public VmList getTypeArgumentMirrors() {
      return VmList.of(typeNode.getMirror());
    }
  }

  public static VmType[] toTypes(TypeNode[] typeNodes) {
    return toTypes(typeNodes, typeNodes.length);
  }

  // this variant is used for maps that need to change length (e.g. FunctionTypeNode -> ClassType)
  static VmType[] toTypes(TypeNode[] typeNodes, int len) {
    var result = new VmType[len];
    for (var i = 0; i < typeNodes.length; i++) {
      result[i] = typeNodes[i].getType();
    }
    return result;
  }

  private static @Nullable Object createDefaultValue(VmClass clazz) {
    if (clazz.isInstantiable()) {
      if (clazz.isListingClass()) return VmListing.empty();
      if (clazz.isMappingClass()) return VmMapping.empty();
      if (clazz.isDynamicClass()) return VmDynamic.empty();
      return clazz.getPrototype();
    }

    if (clazz.isListClass()) return VmList.EMPTY;
    if (clazz.isSetClass()) return VmSet.EMPTY;
    if (clazz.isMapClass()) return VmMap.EMPTY;
    if (clazz.isCollectionClass()) return VmList.EMPTY;
    if (clazz.isNullClass()) return VmNull.withoutDefault();

    return null;
  }

  private static VmList createUnknownTypeArgumentMirrors(VmClass clazz) {
    var typeParameterCount = clazz.getTypeParameterCount();
    if (typeParameterCount == 0) return VmList.EMPTY;

    var builder = VmList.EMPTY.builder();
    for (var i = 0; i < typeParameterCount; i++) {
      builder.add(MirrorFactories.unknownTypeFactory.create(null));
    }
    return builder.build();
  }

  @FunctionalInterface
  protected interface TypeNodeConsumer {
    /// Returns true if the visitor should continue visiting type nodes.
    boolean accept(TypeNode typeNode);
  }
}
