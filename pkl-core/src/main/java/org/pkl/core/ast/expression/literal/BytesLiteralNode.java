/*
 * Copyright © 2025-2026 Apple Inc. and the Pkl project authors. All rights reserved.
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
package org.pkl.core.ast.expression.literal;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.profiles.LoopConditionProfile;
import com.oracle.truffle.api.source.SourceSection;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PklBugException;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.internal.ReadCursorValueNode;
import org.pkl.core.ast.internal.ReadCursorValueNodeGen;
import org.pkl.core.ast.member.FunctionNode.ArgumentSpread;
import org.pkl.core.ast.member.ObjectMember;
import org.pkl.core.ast.type.TypeNode;
import org.pkl.core.ast.type.TypeNode.UInt8TypeAliasTypeNode;
import org.pkl.core.ast.type.VmTypeMismatchException;
import org.pkl.core.runtime.VmBytes;
import org.pkl.core.runtime.VmCollection;
import org.pkl.core.runtime.VmDynamic;
import org.pkl.core.runtime.VmIntSeq;
import org.pkl.core.runtime.VmListing;
import org.pkl.core.runtime.VmUtils;

@NodeInfo(shortName = "Bytes()")
public abstract class BytesLiteralNode extends ExpressionNode {
  @Children protected final ExpressionNode[] elements;
  @Child private TypeNode typeNode = new UInt8TypeAliasTypeNode();
  protected final boolean containsSpread;

  private final LoopConditionProfile loopConditionProfile = LoopConditionProfile.create();
  @Child private @Nullable ReadCursorValueNode readCursorValueNode;

  public BytesLiteralNode(
      SourceSection sourceSection, ExpressionNode[] elements, boolean containsSpread) {
    super(sourceSection);
    this.elements = elements;
    this.containsSpread = containsSpread;
  }

  @Specialization(guards = "!containsSpread")
  @ExplodeLoop
  protected Object eval(VirtualFrame frame) {
    var bytes = new byte[elements.length];
    for (var i = 0; i < elements.length; i++) {
      var elem = elements[i];
      try {
        TruffleSafepoint.poll(this);
        var result = (Long) typeNode.execute(frame, elem.executeGeneric(frame));
        bytes[i] = result.byteValue();
      } catch (VmTypeMismatchException err) {
        CompilerDirectives.transferToInterpreter();
        // optimization: don't create a new stack frame to check the type, but pretend that one
        // exists.
        err.putInsertedStackFrame(
            getRootNode().getCallTarget(),
            VmUtils.createStackFrame(elem.getSourceSection(), getRootNode().getName()));
        throw err.toVmException();
      }
    }
    return new VmBytes(bytes);
  }

  @Specialization(guards = {"containsSpread", "elements.length == 1"})
  protected Object evalSingle(VirtualFrame frame) {
    var spread = (ArgumentSpread) elements[0].executeGeneric(frame);
    if (spread.value() instanceof VmBytes vmBytes) return vmBytes;
    return doEvalSpread(frame);
  }

  @Specialization(guards = {"containsSpread", "elements.length != 1"})
  protected Object evalSpread(VirtualFrame frame) {
    return doEvalSpread(frame);
  }

  @ExplodeLoop
  private Object doEvalSpread(VirtualFrame frame) {
    // loop twice:
    // - first to eval each arg and determine the final length of the VmBytes
    // - then (in buildBytes) pre-allocate the byte[] and loop again to fill it

    var elementValues = new Object[elements.length];
    var length = 0L;

    for (var i = 0; i < elements.length; i++) {
      TruffleSafepoint.poll(this);
      var elem = elements[i].executeGeneric(frame);
      elementValues[i] = elem;
      if (elem instanceof ArgumentSpread spread) {
        var iterable = spread.value();
        if (iterable instanceof VmCollection vmCollection) {
          length += vmCollection.getLength();
        } else if (iterable instanceof VmIntSeq vmIntSeq) {
          length += vmIntSeq.getLength();
        } else if (iterable instanceof VmBytes vmBytes) {
          length += vmBytes.getLength();
        } else if (iterable instanceof VmListing vmListing) {
          length += vmListing.getLength();
        } else if (iterable instanceof VmDynamic vmDynamic) {
          length += vmDynamic.getLength();
        } else {
          CompilerDirectives.transferToInterpreter();
          throw exceptionBuilder()
              .evalError("cannotSpreadArgument", VmUtils.getClass(iterable))
              .withSourceSection(spread.sourceSection())
              .withProgramValue("Value", iterable)
              .build();
        }
      } else {
        length++;
      }
    }

    return buildBytes(frame, elementValues, (int) length);
  }

  private Object buildBytes(VirtualFrame frame, Object[] elementValues, int length) {
    var bytes = new byte[length];
    var i = 0;
    for (var elem : elementValues) {
      if (elem instanceof ArgumentSpread spread) {
        var iterable = spread.value();
        if (iterable instanceof VmCollection vmCollection) {
          for (var val : vmCollection) {
            bytes[i++] = ((Long) typeNode.execute(frame, val)).byteValue();
          }
        } else if (iterable instanceof VmIntSeq vmIntSeq) {
          for (var val : vmIntSeq) {
            bytes[i++] = ((Long) typeNode.execute(frame, val)).byteValue();
          }
        } else if (iterable instanceof VmBytes vmBytes) {
          var b = vmBytes.getBytes();
          System.arraycopy(b, 0, bytes, i, b.length);
          i += b.length;
        } else if (iterable instanceof VmListing vmListing) {
          var readNode = getReadCursorValueNode();
          var cursor = vmListing.elements();
          while (loopConditionProfile.inject(cursor.advance())) {
            var value = readNode.execute(frame, cursor);
            bytes[i++] = ((Long) typeNode.execute(frame, value)).byteValue();
          }
        } else if (iterable instanceof VmDynamic vmDynamic) {
          var readNode = getReadCursorValueNode();
          var cursor = vmDynamic.members();
          while (loopConditionProfile.inject(cursor.advance())) {
            var member = cursor.member();
            checkDynamicMemberType(member, spread.sourceSection());
            var value = readNode.execute(frame, cursor);
            bytes[i++] = ((Long) typeNode.execute(frame, value)).byteValue();
          }
        } else {
          CompilerDirectives.transferToInterpreter();
          // error would be thrown by first loop in doEvalSpread
          throw PklBugException.unreachableCode();
        }
      } else {
        bytes[i++] = ((Long) typeNode.execute(frame, elem)).byteValue();
      }
    }
    return new VmBytes(bytes);
  }

  // keep in sync with ArgumentSpreadNode
  private void checkDynamicMemberType(ObjectMember member, SourceSection argSourceSection) {
    if (member.isElement()) return;

    CompilerDirectives.transferToInterpreter();
    var builder = exceptionBuilder().withSourceSection(argSourceSection);
    if (member.isEntry()) {
      builder.evalError("argumentCannotHaveSpreadEntry");
    } else {
      builder.evalError("argumentCannotHaveSpreadProperty");
    }
    var exception = builder.build();
    // add the member's source section to the stack trace if it exists.
    if (member.getHeaderSection().isAvailable()) {
      exception
          .getInsertedStackFrames()
          .put(
              getRootNode().getCallTarget(),
              VmUtils.createStackFrame(member.getHeaderSection(), member.getQualifiedName()));
    }
    throw exception;
  }

  private ReadCursorValueNode getReadCursorValueNode() {
    if (readCursorValueNode == null) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      readCursorValueNode = ReadCursorValueNodeGen.create(sourceSection);
    }

    return readCursorValueNode;
  }
}
