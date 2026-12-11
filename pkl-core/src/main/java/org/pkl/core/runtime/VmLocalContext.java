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
package org.pkl.core.runtime;

import com.oracle.truffle.api.source.SourceSection;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** A per-context thread-local value that can be used to influence execution. */
public class VmLocalContext {
  private boolean shouldEagerTypecheck = false;

  /** Whether we are currently inside a type test ({@code is} check). */
  private boolean inTypeTest = false;

  /** The number of classes currently being initialized. */
  private int classDepth = 0;

  /** The classes currently being initialized. */
  private final Deque<VmClass> pendingClasses = new ArrayDeque<>();

  /**
   * Number of active {@link VmValueTracker} instances. Used to determine if instrumentation is
   * already active.
   */
  private int activeTrackerDepth = 0;

  private boolean instrumentationEverUsed = false;

  /**
   * The source sections being re-evaluated so that a {@link VmValueTracker} can observe them, or
   * {@code null} if not currently re-evaluating.
   *
   * <p>While set, reading a member from a node located within one of these sections must not be
   * served from a value cache, so that the member's body executes again.
   */
  private @Nullable List<SourceSection> reevaluationSections = null;

  public VmLocalContext() {}

  public void shouldEagerTypecheck(boolean shouldEagerTypecheck) {
    this.shouldEagerTypecheck = shouldEagerTypecheck;
  }

  public boolean shouldEagerTypecheck() {
    return this.shouldEagerTypecheck;
  }

  public void setInTypeTest(boolean inTypeTest) {
    this.inTypeTest = inTypeTest;
  }

  public boolean isInTypeTest() {
    return inTypeTest;
  }

  public void beginClassInit(VmClass vmClass) {
    classDepth++;
    pendingClasses.add(vmClass);
  }

  public void endClassInit() {
    classDepth--;
    if (classDepth > 0) {
      return;
    }
    while (!pendingClasses.isEmpty()) {
      var clazz = pendingClasses.pop();
      clazz.onFullyInitialized();
    }
  }

  public void clearClassInitState() {
    pendingClasses.clear();
    classDepth = 0;
  }

  public void enterTracker() {
    activeTrackerDepth++;
    instrumentationEverUsed = true;
  }

  public void exitTracker() {
    activeTrackerDepth--;
  }

  public boolean hasActiveTracker() {
    return activeTrackerDepth > 0;
  }

  public boolean isInstrumentationEverUsed() {
    return instrumentationEverUsed;
  }

  /**
   * Sets the sections that are re-evaluated for value tracking, and returns the previous value so
   * that it can be restored.
   */
  public @Nullable List<SourceSection> setReevaluationSections(
      @Nullable List<SourceSection> sections) {
    var previous = reevaluationSections;
    reevaluationSections = sections;
    return previous;
  }

  /**
   * Whether we are re-evaluating for value tracking, and {@code section} lies within a section that
   * is being re-evaluated.
   */
  public boolean isReevaluating(SourceSection section) {
    if (reevaluationSections == null || !section.isAvailable()) {
      return false;
    }
    for (var candidate : reevaluationSections) {
      if (candidate.isAvailable()
          && candidate.getSource().equals(section.getSource())
          && candidate.getCharIndex() <= section.getCharIndex()
          && section.getCharEndIndex() <= candidate.getCharEndIndex()) {
        return true;
      }
    }
    return false;
  }
}
