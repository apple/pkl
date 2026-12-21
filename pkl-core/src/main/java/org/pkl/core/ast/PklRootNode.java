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
package org.pkl.core.ast;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.dsl.TypeSystemReference;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.SourceSection;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PklBugException;
import org.pkl.core.ast.type.VmTypeMismatchException;
import org.pkl.core.runtime.*;

@NodeInfo(language = "Pkl")
@TypeSystemReference(VmTypes.class)
public abstract class PklRootNode extends RootNode {
  private final boolean propagateTypeMismatchExceptions;

  static {
    // Eagerly init the VmStackOverflowException class.
    // Otherwise, it's possible that `new VmStackOverflowException(e)` inside the catch block within
    // `execute` can trigger another StackOverflowException during class loading for
    // `VmStackOverflowException`.
    var loader = PklRootNode.class.getClassLoader();
    try {
      Class.forName("org.pkl.core.runtime.VmStackOverflowException", true, loader);
    } catch (ClassNotFoundException e) {
      throw PklBugException.unreachableCode();
    }
  }

  protected PklRootNode(@Nullable VmLanguage language, FrameDescriptor descriptor) {
    this(language, descriptor, false);
  }

  protected PklRootNode(
      @Nullable VmLanguage language,
      FrameDescriptor descriptor,
      boolean propagateTypeMismatchExceptions) {
    super(language, descriptor);
    assert descriptor.getNumberOfSlots() == 0 || VmUtils.getCustomThisSlot(descriptor) >= 0;
    this.propagateTypeMismatchExceptions = propagateTypeMismatchExceptions;
  }

  public abstract SourceSection getSourceSection();

  public abstract @Nullable String getName();

  // name must start with `execute` (see Javadoc of @Specialization)
  protected abstract Object executeImpl(VirtualFrame frame);

  @Override
  public final Object execute(VirtualFrame frame) {
    try {
      return executeImpl(frame);
    } catch (VmTypeMismatchException e) {
      CompilerDirectives.transferToInterpreter();
      throw propagateTypeMismatchExceptions ? e : e.toVmException();
    } catch (VmException e) {
      CompilerDirectives.transferToInterpreter();
      throw e;
    } catch (StackOverflowError e) {
      CompilerDirectives.transferToInterpreter();
      throw new VmStackOverflowException(e);
    } catch (Exception e) {
      CompilerDirectives.transferToInterpreter();
      throw exceptionBuilder().bug(e.getMessage()).withCause(e).build();
    }
  }

  protected VmExceptionBuilder exceptionBuilder() {
    return new VmExceptionBuilder().withLocation(this);
  }
}
