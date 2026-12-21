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
package org.pkl.parser.syntax;

import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.pkl.parser.ParserVisitor;
import org.pkl.parser.Span;

public abstract sealed class Parameter extends AbstractNode {

  private final boolean isVarArg;

  public boolean isVarArg() {
    return isVarArg;
  }

  public Parameter(boolean isVarArg, Span span, List<? extends @Nullable Node> children) {
    super(span, children);
    this.isVarArg = isVarArg;
  }

  @Override
  public <T> T accept(ParserVisitor<T> visitor) {
    return visitor.visitParameter(this);
  }

  public static final class Underscore extends Parameter {
    public Underscore(boolean isVarArg, Span span) {
      super(isVarArg, span, List.of());
    }
  }

  public static final class TypedIdentifier extends Parameter {
    public TypedIdentifier(
        Identifier identifier,
        @Nullable TypeAnnotation typeAnnotation,
        boolean isVarArg,
        Span span) {
      super(isVarArg, span, Arrays.asList(identifier, typeAnnotation));
    }

    public TypedIdentifier(
        Identifier identifier, @Nullable TypeAnnotation typeAnnotation, Span span) {
      this(identifier, typeAnnotation, false, span);
    }

    public Identifier getIdentifier() {
      var ret = (Identifier) children.get(0);
      assert ret != null;
      return ret;
    }

    public @Nullable TypeAnnotation getTypeAnnotation() {
      return (TypeAnnotation) children.get(1);
    }
  }
}
