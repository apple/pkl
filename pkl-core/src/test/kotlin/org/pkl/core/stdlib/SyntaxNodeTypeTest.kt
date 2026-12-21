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
package org.pkl.core.stdlib

import java.util.Locale
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.pkl.core.ast.type.TypeNode
import org.pkl.core.runtime.SyntaxModule
import org.pkl.parser.syntax.generic.NodeType

class SyntaxNodeTypeTest {

  @Test
  fun `all generic parser node types are represented in syntax module`() {
    val syntaxNodeTypes =
      (SyntaxModule.getNodeTypeTypeAlias().typeNode as TypeNode.UnionOfStringLiteralsTypeNode)
        .stringLiterals
    val parserNodeTypes = NodeType.entries.map { it.name.lowercase(Locale.ROOT) }.toSet()
    assertThat(syntaxNodeTypes).containsExactlyInAnyOrderElementsOf(parserNodeTypes)
  }
}
