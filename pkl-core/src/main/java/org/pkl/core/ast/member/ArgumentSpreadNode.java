/*
 * Copyright © 2026 Apple Inc. and the Pkl project authors. All rights reserved.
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
package org.pkl.core.ast.member;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.profiles.LoopConditionProfile;
import com.oracle.truffle.api.source.SourceSection;
import org.pkl.core.ast.PklNode;
import org.pkl.core.ast.internal.ReadCursorValueNode;
import org.pkl.core.ast.internal.ReadCursorValueNodeGen;
import org.pkl.core.runtime.VmBytes;
import org.pkl.core.runtime.VmCollection;
import org.pkl.core.runtime.VmDynamic;
import org.pkl.core.runtime.VmIntSeq;
import org.pkl.core.runtime.VmListing;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmUtils;

public abstract class ArgumentSpreadNode extends PklNode {
  private final LoopConditionProfile loopConditionProfile = LoopConditionProfile.create();

  @Child
  private ReadCursorValueNode readCursorValueNode = ReadCursorValueNodeGen.create(sourceSection);

  public ArgumentSpreadNode() {}

  public abstract void execute(
      VirtualFrame frame,
      Object iterable,
      SourceSection argSourceSection,
      VmCollection.Builder<?> builder);

  @Specialization
  @SuppressWarnings("unused")
  protected void eval(
      VmNull iterable, SourceSection argSourceSection, VmCollection.Builder<?> builder) {
    // do nothing; error is raised by MethodArgumentSpreadNode in case of `...null`
  }

  private void doEvalIterable(Iterable<?> iterable, VmCollection.Builder<?> builder) {
    builder.addAll(iterable);
  }

  @Specialization
  protected void eval(
      VmCollection iterable,
      @SuppressWarnings("unused") SourceSection argSourceSection,
      VmCollection.Builder<?> builder) {
    doEvalIterable(iterable, builder);
  }

  @Specialization
  protected void eval(
      VmIntSeq iterable,
      @SuppressWarnings("unused") SourceSection argSourceSection,
      VmCollection.Builder<?> builder) {
    doEvalIterable(iterable, builder);
  }

  @Specialization
  protected void eval(
      VmBytes iterable,
      @SuppressWarnings("unused") SourceSection argSourceSection,
      VmCollection.Builder<?> builder) {
    doEvalIterable(iterable, builder);
  }

  @Specialization
  protected void eval(
      VirtualFrame frame,
      VmDynamic iterable,
      SourceSection argSourceSection,
      VmCollection.Builder<?> builder) {
    var cursor = iterable.members();
    loopConditionProfile.profileCounted(iterable.getLength());
    while (loopConditionProfile.inject(cursor.advance())) {
      var member = cursor.member();
      checkDynamicMemberType(member, argSourceSection);
      builder.add(readCursorValueNode.execute(frame, cursor));
    }
  }

  @Specialization
  protected void eval(
      VirtualFrame frame,
      VmListing iterable,
      @SuppressWarnings("unused") SourceSection argSourceSection,
      VmCollection.Builder<?> builder) {
    var cursor = iterable.elements();
    loopConditionProfile.profileCounted(cursor.getLength());
    while (loopConditionProfile.inject(cursor.advance())) {
      builder.add(readCursorValueNode.execute(frame, cursor));
    }
  }

  @Fallback
  @SuppressWarnings("unused")
  protected void fallback(
      Object iterable, SourceSection argSourceSection, VmCollection.Builder<?> builder) {
    CompilerDirectives.transferToInterpreter();
    throw exceptionBuilder()
        .evalError("cannotSpreadArgument", VmUtils.getClass(iterable))
        .withSourceSection(argSourceSection)
        .withProgramValue("Value", iterable)
        .build();
  }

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
}
