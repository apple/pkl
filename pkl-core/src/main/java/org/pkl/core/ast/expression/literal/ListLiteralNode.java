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
package org.pkl.core.ast.expression.literal;

import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.source.SourceSection;
import org.jspecify.annotations.Nullable;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.member.ArgumentSpreadNode;
import org.pkl.core.ast.member.ArgumentSpreadNodeGen;
import org.pkl.core.ast.member.FunctionNode.ArgumentSpread;
import org.pkl.core.runtime.VmList;

@NodeInfo(shortName = "List()")
public final class ListLiteralNode extends ExpressionNode {
  @Children private final ExpressionNode[] elements;
  @Child private @Nullable ArgumentSpreadNode argSpreadNode;

  public ListLiteralNode(
      SourceSection sourceSection, ExpressionNode[] elements, boolean containsSpread) {
    super(sourceSection);
    this.elements = elements;
    argSpreadNode = containsSpread ? ArgumentSpreadNodeGen.create() : null;
  }

  @Override
  @ExplodeLoop
  public VmList executeGeneric(VirtualFrame frame) {
    if (elements.length == 1 && argSpreadNode != null) {
      var spread = (ArgumentSpread) elements[0].executeGeneric(frame);
      if (spread.value() instanceof VmList vmList) return vmList;
      var builder = VmList.EMPTY.builder();
      argSpreadNode.execute(frame, spread.value(), spread.sourceSection(), builder);
      return builder.build();
    }

    var builder = VmList.EMPTY.builder();
    for (var element : elements) {
      TruffleSafepoint.poll(this);
      var elem = element.executeGeneric(frame);
      if (elem instanceof ArgumentSpread spread) {
        assert argSpreadNode != null;
        argSpreadNode.execute(frame, spread.value(), spread.sourceSection(), builder);
      } else {
        builder.add(elem);
      }
    }

    return builder.build();
  }
}
