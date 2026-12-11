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
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.NodeChild;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.InstrumentableNode.WrapperNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.SourceSection;
import java.util.List;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.PklNode;
import org.pkl.core.ast.expression.member.ReadPropertyNode;
import org.pkl.core.ast.lambda.ApplyVmFunction1Node;
import org.pkl.core.runtime.BaseModule;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmFunction;
import org.pkl.core.runtime.VmLanguage;
import org.pkl.core.runtime.VmUtils;

@NodeChild(value = "bodyNode", type = ExpressionNode.class)
public abstract class TypeConstraintNode extends PklNode {

  @CompilationFinal private int customThisSlot = -1;

  protected TypeConstraintNode(SourceSection sourceSection) {
    super(sourceSection);
  }

  public abstract void execute(VirtualFrame frame);

  protected abstract ExpressionNode getBodyNode();

  public String export() {
    return getSourceSection().getCharacters().toString();
  }

  @Specialization
  protected void eval(VirtualFrame frame, boolean result) {
    initConstraintSlot(frame);

    if (!result) {
      throw typeMismatchException(frame.materialize());
    }
  }

  @TruffleBoundary
  private VmTypeMismatchException typeMismatchException(MaterializedFrame frame) {
    var vmContext = VmContext.get(this);
    var localContext = VmLanguage.get(this).localContext.get();
    // Use power assertions if enabled and not in type test or already instrumenting.
    // This prevents `is` checks from triggering instrumentation, but allows them to
    // participate if instrumentation is already active.
    var usePowerAssertions =
        vmContext.getPowerAssertionsEnabled()
            && (!localContext.isInTypeTest() || localContext.hasActiveTracker());
    if (usePowerAssertions) {
      // If a constraint body is just a plain property read, diagram that resolved property body
      // instead. Handles cases like `String(isRegex)`.
      Node underlyingNode = getBodyNode();
      if (underlyingNode instanceof WrapperNode wrapperNode) {
        underlyingNode = wrapperNode.getDelegateNode();
      }
      var sectionToDiagram = sourceSection;
      if (underlyingNode instanceof ReadPropertyNode readPropertyNode) {
        var member = readPropertyNode.getObjectMember(frame);
        if (member != null) {
          var memberSection = member.getBodySection();
          if (memberSection.isAvailable()) {
            sectionToDiagram = memberSection;
          }
        }
      }
      // Mark the tracked body as re-evaluating so that the truffle node is executed again
      // rather than reading from cached values.
      var previousSections =
          localContext.setReevaluationSections(List.of(sourceSection, sectionToDiagram));
      try (var valueTracker = vmContext.getValueTrackerFactory().create()) {
        try {
          // Fetch the body node again: attaching the tracker's instrumentation replaces it with
          // a wrapper node, and executing the stale reference would bypass the wrapper (and miss
          // the body's own value).
          getBodyNode().executeGeneric(frame);
        } finally {
          localContext.setReevaluationSections(previousSections);
        }
        return new VmTypeMismatchException.Constraint(
            sourceSection,
            frame.getAuxiliarySlot(customThisSlot),
            sectionToDiagram,
            valueTracker.values());
      }
    } else {
      return new VmTypeMismatchException.Constraint(
          sourceSection, frame.getAuxiliarySlot(customThisSlot), sourceSection, null);
    }
  }

  @Specialization
  protected void eval(
      VirtualFrame frame,
      VmFunction function,
      @Cached(value = "createApplyNode()", neverDefault = true) ApplyVmFunction1Node applyNode) {
    initConstraintSlot(frame);

    var value = frame.getAuxiliarySlot(customThisSlot);
    var result = applyNode.executeBoolean(function, value);
    if (!result) {
      throw typeMismatchException(function, value, applyNode);
    }
  }

  @TruffleBoundary
  private VmTypeMismatchException typeMismatchException(
      VmFunction function, Object value, ApplyVmFunction1Node applyNode) {
    var vmContext = VmContext.get(this);
    var localContext = VmLanguage.get(this).localContext.get();
    // Use power assertions if enabled and not in type test or already instrumenting.
    // This prevents `is` checks from triggering instrumentation, but allows them to
    // participate if instrumentation is already active.
    var usePowerAssertions =
        vmContext.getPowerAssertionsEnabled()
            && (!localContext.isInTypeTest() || localContext.hasActiveTracker());
    if (usePowerAssertions) {
      try (var valueTracker = vmContext.getValueTrackerFactory().create()) {
        applyNode.executeBoolean(function, value);
        return new VmTypeMismatchException.Constraint(
            sourceSection, value, function.getRootNode().getSourceSection(), valueTracker.values());
      }
    } else {
      return new VmTypeMismatchException.Constraint(
          sourceSection, value, function.getRootNode().getSourceSection(), null);
    }
  }

  @Fallback
  protected void fallback(Object object) {
    // supplying a type constraint that's neither a boolean nor a function
    // is always fatal (even within a union type), hence throw VmEvalException
    CompilerDirectives.transferToInterpreter();
    throw exceptionBuilder()
        .typeMismatch(object, BaseModule.getBooleanClass(), BaseModule.getFunctionClass())
        .build();
  }

  protected static ApplyVmFunction1Node createApplyNode() {
    return ApplyVmFunction1Node.create();
  }

  private void initConstraintSlot(VirtualFrame frame) {
    if (customThisSlot == -1) {
      CompilerDirectives.transferToInterpreterAndInvalidate();
      // deferred until execution time s.t. nodes of inlined type aliases get the right frame slot
      customThisSlot = VmUtils.findCustomThisSlot(frame);
    }
  }
}
