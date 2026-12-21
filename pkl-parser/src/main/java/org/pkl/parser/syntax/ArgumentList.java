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

import java.util.List;
import org.pkl.parser.ParserVisitor;
import org.pkl.parser.Span;

public final class ArgumentList extends AbstractNode {

  public ArgumentList(List<Argument> arguments, Span span) {
    super(span, arguments);
  }

  @Override
  public <T> T accept(ParserVisitor<T> visitor) {
    return visitor.visitArgumentList(this);
  }

  @SuppressWarnings("unchecked")
  public List<Argument> getArguments() {
    return (List<Argument>) children;
  }

  public static final class Argument extends AbstractNode {
    private final Kind kind;

    public Argument(Expr expr, Kind kind, Span span) {
      super(span, List.of(expr));
      this.kind = kind;
    }

    @Override
    public <T> T accept(ParserVisitor<T> visitor) {
      return visitor.visitArgument(this);
    }

    public Kind getKind() {
      return kind;
    }

    public Expr getExpr() {
      var ret = (Expr) children.get(0);
      assert ret != null;
      return ret;
    }

    public enum Kind {
      NORMAL,
      SPREAD,
      NULLABLE_SPREAD
    }
  }
}
