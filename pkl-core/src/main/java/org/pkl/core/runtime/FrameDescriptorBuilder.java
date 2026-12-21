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
package org.pkl.core.runtime;

import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/// A wrapper for Truffle's [FrameDescriptor.Builder], but also helps track size, identifiers, and
/// other metadata.
public class FrameDescriptorBuilder {

  private FrameSlotKind[] kinds;
  private @Nullable Identifier[] names;
  private @Nullable Object[] infos;
  private int size;

  private static final int DEFAULT_CAPACITY = 8;
  private int methodSlot = -1;
  private boolean hasCustomThisSlot;
  private int state = 0;

  public FrameDescriptorBuilder() {
    this(DEFAULT_CAPACITY);
  }

  public FrameDescriptorBuilder(int capacity) {
    var initialCapacity = Math.max(capacity, 1);
    this.kinds = new FrameSlotKind[initialCapacity];
    this.names = new Identifier[initialCapacity];
    this.infos = new Object[initialCapacity];
  }

  private void ensureCapacity(int count) {
    if (names.length < size + count) {
      var newLength = Math.max(size + count, size * 2);
      kinds = Arrays.copyOf(kinds, newLength);
      names = Arrays.copyOf(names, newLength);
      infos = Arrays.copyOf(infos, newLength);
    }
  }

  public FrameSlotVariable addSlot(
      FrameSlotKind kind, Identifier name, @Nullable Object info, boolean isTypeParameter) {
    ensureCapacity(1);
    var slot = size;
    kinds[slot] = kind;
    names[slot] = name;
    infos[slot] = info;
    size++;
    state++;
    return new FrameSlotVariable(name.toString(), slot, isTypeParameter);
  }

  /// A monotonically increasing number representing the "virtual" state of the frame descriptor; a
  /// higher number means that something tried to modify the descriptor (but did not necessarily
  /// change the actual descriptor).
  public int state() {
    return state;
  }

  public int getOrAddMethodSlot() {
    state++;
    if (methodSlot != -1) {
      return methodSlot;
    }
    ensureCapacity(1);
    methodSlot = size;
    kinds[methodSlot] = FrameSlotKind.Object;
    names[methodSlot] = null;
    infos[methodSlot] = null;
    size++;
    return methodSlot;
  }

  public int getMethodSlot() {
    return methodSlot;
  }

  public void requireCustomThisSlot() {
    hasCustomThisSlot = true;
  }

  public FrameDescriptor build() {
    if (size == 0 && !hasCustomThisSlot) {
      return new FrameDescriptor();
    }
    var builder = FrameDescriptor.newBuilder(size + 1);
    for (var i = 0; i < size; i++) {
      builder.addSlot(kinds[i], names[i], infos[i]);
    }
    builder.addSlot(FrameSlotKind.Object, null, VmUtils.CUSTOM_THIS_FRAME_SLOT_ID);
    return builder.build();
  }

  public int getSize() {
    return size;
  }
}
