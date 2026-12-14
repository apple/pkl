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
package org.pkl.core.stdlib.syntax;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.nodes.Node;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.pkl.core.ast.lambda.ApplyVmFunction1Node;
import org.pkl.core.ast.lambda.ApplyVmFunction2Node;
import org.pkl.core.ast.lambda.ApplyVmFunction2NodeGen;
import org.pkl.core.runtime.Identifier;
import org.pkl.core.runtime.SyntaxModule;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.runtime.VmFunction;
import org.pkl.core.runtime.VmList;
import org.pkl.core.runtime.VmListing;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmObjectBuilder;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.runtime.VmUtils;
import org.pkl.core.stdlib.ExternalMethod1Node;
import org.pkl.core.stdlib.ExternalMethod2Node;
import org.pkl.core.stdlib.ExternalPropertyNode;
import org.pkl.core.stdlib.PklName;
import org.pkl.core.stdlib.syntax.SyntaxNodes.SpanData;
import org.pkl.parser.Lexer;
import org.pkl.parser.syntax.Operator;
import org.pkl.parser.syntax.generic.FullSpan;

/** Backs the members of {@code pkl.syntax#SyntaxNode}. */
public final class SyntaxNodeNodes {
  private SyntaxNodeNodes() {}

  @PklName("builtNode")
  public abstract static class builtNode extends ExternalPropertyNode {
    @Specialization
    @TruffleBoundary
    protected Object eval(VmTyped self) {
      return build(self);
    }
  }

  public abstract static class fold extends ExternalMethod2Node {
    @Child private ApplyVmFunction2Node applyAccumulate = ApplyVmFunction2NodeGen.create();
    @Child private IndirectCallNode callNode = IndirectCallNode.create();

    @Specialization
    protected Object eval(VmTyped self, Object initial, VmFunction operator) {
      var pending = new ArrayDeque<VmTyped>();
      pending.push(self);
      var result = initial;
      var visited = 0;
      while (!pending.isEmpty()) {
        var node = pending.pop();
        result = applyAccumulate.execute(operator, result, node);
        pushChildren(pending, node, callNode);
        visited += 1;
      }
      LoopNode.reportLoopCount(this, visited);
      return result;
    }
  }

  public abstract static class findChild extends ExternalMethod1Node {
    @Child private ApplyVmFunction1Node applyPredicate = ApplyVmFunction1Node.create();
    @Child private IndirectCallNode callNode = IndirectCallNode.create();

    @Specialization
    protected VmTyped eval(VmTyped self, VmFunction predicate) {
      var result = findFirstChild(this, self, predicate, applyPredicate, callNode);
      if (result == null) {
        CompilerDirectives.transferToInterpreter();
        throw exceptionBuilder().evalError("cannotFindMatchingChildNode").build();
      }
      return result;
    }
  }

  public abstract static class findChildOrNull extends ExternalMethod1Node {
    @Child private ApplyVmFunction1Node applyPredicate = ApplyVmFunction1Node.create();
    @Child private IndirectCallNode callNode = IndirectCallNode.create();

    @Specialization
    protected Object eval(VmTyped self, VmFunction predicate) {
      return VmNull.lift(findFirstChild(this, self, predicate, applyPredicate, callNode));
    }
  }

  public abstract static class findChildren extends ExternalMethod1Node {
    @Child private ApplyVmFunction1Node applyPredicate = ApplyVmFunction1Node.create();
    @Child private IndirectCallNode callNode = IndirectCallNode.create();

    @Specialization
    protected VmList eval(VmTyped self, VmFunction predicate) {
      var matches = new ArrayList<VmTyped>();
      var pending = new ArrayDeque<VmTyped>();
      pushChildren(pending, self, callNode);
      var visited = 0;
      while (!pending.isEmpty()) {
        var node = pending.pop();
        visited += 1;
        if (applyPredicate.executeBoolean(predicate, node)) {
          matches.add(node);
        }
        pushChildren(pending, node, callNode);
      }
      LoopNode.reportLoopCount(this, visited);
      return VmList.create(matches);
    }
  }

  private static @Nullable VmTyped findFirstChild(
      Node owner,
      VmTyped self,
      VmFunction predicate,
      ApplyVmFunction1Node applyPredicate,
      IndirectCallNode callNode) {
    var pending = new ArrayDeque<VmTyped>();
    pushChildren(pending, self, callNode);
    var visited = 0;
    try {
      while (!pending.isEmpty()) {
        var node = pending.pop();
        visited += 1;
        if (applyPredicate.executeBoolean(predicate, node)) {
          return node;
        }
        pushChildren(pending, node, callNode);
      }
      return null;
    } finally {
      LoopNode.reportLoopCount(owner, visited);
    }
  }

  private static void pushChildren(
      ArrayDeque<VmTyped> pending, VmTyped node, IndirectCallNode callNode) {
    var children = childrenOf(node, callNode);
    for (var i = children.size() - 1; i >= 0; i--) {
      pending.push(children.get(i));
    }
  }

  // The syntax nodes directly below `node`, in source order.
  @TruffleBoundary
  private static List<VmTyped> childrenOf(VmTyped node, IndirectCallNode callNode) {
    var vmClass = node.getVmClass();
    var result = new ArrayList<VmTyped>();
    for (var name : vmClass.getAllRegularPropertyNames()) {
      var property = vmClass.getProperty((Identifier) name);
      if (property != null && property.isFixed()) {
        continue;
      }
      var value = VmUtils.readMember(node, name, callNode);
      if (value instanceof VmListing listing) {
        for (var i = 0; i < listing.getLength(); i++) {
          addChild(result, VmUtils.readMember(listing, (long) i, callNode), callNode);
        }
      } else {
        addChild(result, value, callNode);
      }
    }
    return result;
  }

  private static void addChild(List<VmTyped> children, Object value, IndirectCallNode callNode) {
    if (!(value instanceof VmTyped typed)) {
      return;
    }
    var vmClass = typed.getVmClass();
    if (vmClass.isSubclassOf(SyntaxModule.getSyntaxNodeClass())) {
      children.add(typed);
    } else if (vmClass == SyntaxModule.getStringInterpolationNodeClass()) {
      // not a syntax node itself, but the expression it holds is
      children.add((VmTyped) VmUtils.readMember(typed, Identifier.EXPRESSION, callNode));
    }
  }

  private static VmTyped build(VmTyped self) {
    if (self.hasExtraStorage()
        && self.getExtraStorage() instanceof VmTyped node
        && node.getVmClass() == SyntaxModule.getNodeClass()) {
      return node;
    }
    var className = self.getVmClass().getSimpleName();
    var binaryOperator = binaryOperator(className);
    if (binaryOperator != null) {
      return buildBinaryOp(self, binaryOperator);
    }
    return switch (className) {
      case "ModuleNode" -> buildModule(self);
      case "ModuleDeclarationNode" -> buildModuleDeclaration(self);
      case "ExtendsOrAmendsClauseNode" -> {
        var keyword = str(self, "keyword");
        yield branch(
            keyword.equals("amends") ? "amends_clause" : "extends_clause",
            List.of(terminal(keyword), stringCharsNode(str(self, "uri"))));
      }
      case "ImportNode" -> buildImport(self);
      case "ClassNode" -> buildClass(self);
      case "TypeAliasNode" -> buildTypeAlias(self);
      case "ClassBodyNode" -> buildClassBody(self);
      case "ClassPropertyNode" -> buildClassProperty(self);
      case "ClassMethodNode" -> buildClassMethod(self);
      case "ObjectBodyNode" -> buildObjectBody(self);
      case "ObjectPropertyNode" -> buildObjectProperty(self);
      case "ObjectMethodNode" -> buildObjectMethod(self);
      case "ObjectEntryNode" -> buildObjectEntry(self);
      case "ObjectSpreadNode" ->
          branch(
              "object_spread",
              List.of(terminal(str(self, "operator")), build(reqNode(self, "expression"))));
      case "MemberPredicateNode" -> buildMemberPredicate(self);
      case "ForGeneratorNode" -> buildForGenerator(self);
      case "WhenGeneratorNode" -> buildWhenGenerator(self);
      case "ThisExprNode" -> leaf("this_expr", "this");
      case "OuterExprNode" -> leaf("outer_expr", "outer");
      case "ModuleExprNode" -> leaf("module_expr", "module");
      case "NullLiteralExprNode" -> leaf("null_expr", "null");
      case "BooleanLiteralExprNode" ->
          leaf("bool_literal_expr", Boolean.toString(bool(self, "value")));
      case "IntLiteralExprNode" -> leaf("int_literal_expr", numText(member(self, "value")));
      case "FloatLiteralExprNode" -> leaf("float_literal_expr", numText(member(self, "value")));
      case "SingleLineStringLiteralExprNode" -> buildSingleLineString(self);
      case "MultiLineStringLiteralExprNode" -> buildMultiLineString(self);
      case "UnqualifiedAccessExprNode" -> buildUnqualifiedAccess(self);
      case "QualifiedAccessExprNode" -> buildQualifiedAccess(self);
      case "SubscriptExprNode" ->
          branch(
              "subscript_expr",
              List.of(
                  buildExprIn(reqNode(self, "receiver"), 0, SUBSCRIPT),
                  operatorLeaf("["),
                  build(reqNode(self, "index")),
                  terminal("]")));
      case "SuperAccessExprNode" -> buildSuperAccess(self);
      case "SuperSubscriptExprNode" ->
          branch(
              "super_subscript_expr",
              List.of(
                  terminal("super"), terminal("["), build(reqNode(self, "index")), terminal("]")));
      case "IfExprNode" -> buildIf(self);
      case "LetExprNode" -> buildLet(self);
      case "ThrowExprNode" -> buildCall("throw_expr", "throw", build(reqNode(self, "expression")));
      case "TraceExprNode" -> buildCall("trace_expr", "trace", build(reqNode(self, "expression")));
      case "ImportExprNode" ->
          buildCall("import_expr", str(self, "keyword"), stringCharsNode(str(self, "uri")));
      case "ReadExprNode" ->
          buildCall("read_expr", str(self, "keyword"), build(reqNode(self, "expression")));
      case "NewExprNode" -> buildNew(self);
      case "AmendsExprNode" -> buildAmends(self);
      case "TypeCheckExprNode" -> buildTypeOp(self, "is");
      case "TypeCastExprNode" -> buildTypeOp(self, "as");
      case "UnaryMinusExprNode" ->
          branch(
              "unary_minus_expr",
              List.of(
                  terminal("-"), buildExprIn(reqNode(self, "operand"), UNARY_MINUS_OPERAND, 0)));
      case "LogicalNotExprNode" ->
          branch(
              "logical_not_expr",
              List.of(
                  terminal("!"), buildExprIn(reqNode(self, "operand"), LOGICAL_NOT_OPERAND, 0)));
      case "NonNullExprNode" ->
          branch(
              "non_null_expr",
              List.of(buildExprIn(reqNode(self, "operand"), 0, NON_NULL), operatorLeaf("!!")));
      case "FunctionLiteralExprNode" -> buildFunctionLiteral(self);
      case "ParenthesizedExprNode" -> parenthesizedExpr(build(reqNode(self, "expression")));
      case "UnknownTypeNode" -> leaf("unknown_type", "unknown");
      case "NothingTypeNode" -> leaf("nothing_type", "nothing");
      case "ModuleTypeNode" -> leaf("module_type", "module");
      case "ThisTypeNode" -> leaf("this_type", "this");
      case "DeclaredTypeNode" -> buildDeclaredType(self);
      case "NullableTypeNode" ->
          branch(
              "nullable_type",
              List.of(buildTypeIn(reqNode(self, "member"), TYPE_END, QUESTION), terminal("?")));
      case "UnionTypeNode" -> buildUnionType(self);
      case "FunctionTypeNode" -> buildFunctionType(self);
      case "ConstrainedTypeNode" -> buildConstrainedType(self);
      case "ParenthesizedTypeNode" -> parenthesizedType(build(reqNode(self, "type")));
      case "StringLiteralTypeNode" ->
          branch("string_literal_type", List.of(stringCharsNode(str(self, "value"))));
      case "AnnotationNode" -> buildAnnotation(self);
      case "ParameterNode" -> buildParameter(self);
      case "TypeParameterNode" -> buildTypeParameter(self);
      case "IdentifierNode" -> leaf("identifier", identifierText(self));
      case "QualifiedIdentifierNode" ->
          branch(
              "qualified_identifier",
              interleave(buildAll(listMember(self, "identifiers")), () -> terminal(".")));
      case "DocCommentNode" -> buildDocComment(self);
      default ->
          throw new VmExceptionBuilder()
              .bug("Unexpected syntax node: " + self.getVmClass().getSimpleName())
              .build();
    };
  }

  private static VmTyped buildModule(VmTyped self) {
    var children = new ArrayList<>();
    var declaration = optNode(self, "declaration");
    if (declaration != null) {
      children.add(build(declaration));
    }
    var imports = listMember(self, "imports");
    if (!imports.isEmpty()) {
      children.add(branch("import_list", buildAll(imports)));
    }
    children.addAll(buildAll(listMember(self, "members")));
    return branch("module", children);
  }

  private static VmTyped buildModuleDeclaration(VmTyped self) {
    var children = docAndAnnotations(self);
    var name = optNode(self, "name");
    var modifiers = listMember(self, "modifiers");
    if (name != null) {
      var definition = new ArrayList<>();
      if (!modifiers.isEmpty()) {
        definition.add(modifierListNode(modifiers));
      }
      definition.add(terminal("module"));
      definition.add(build(name));
      children.add(branch("module_definition", definition));
    } else if (!modifiers.isEmpty()) {
      children.add(modifierListNode(modifiers));
    }
    var clause = optNode(self, "extendsOrAmendsClause");
    if (clause != null) {
      children.add(build(clause));
    }
    return branch("module_declaration", children);
  }

  private static VmTyped buildImport(VmTyped self) {
    var children = new ArrayList<>();
    children.add(terminal(str(self, "keyword")));
    children.add(stringCharsNode(str(self, "uri")));
    var alias = optNode(self, "alias");
    if (alias != null) {
      children.add(branch("import_alias", List.of(terminal("as"), build(alias))));
    }
    return branch("import", children);
  }

  private static VmTyped buildClass(VmTyped self) {
    var children = docAndAnnotations(self);
    var header = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      header.add(modifierListNode(modifiers));
    }
    header.add(terminal("class"));
    header.add(build(reqNode(self, "identifier")));
    header.addAll(typeParameterListNodes(listMember(self, "typeParameters")));
    var superType = optNode(self, "superType");
    if (superType != null) {
      header.add(branch("class_header_extends", List.of(terminal("extends"), build(superType))));
    }
    children.add(branch("class_header", header));
    var body = optNode(self, "body");
    if (body != null) {
      children.add(build(body));
    }
    return branch("class", children);
  }

  private static VmTyped buildTypeAlias(VmTyped self) {
    var children = docAndAnnotations(self);
    var header = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      header.add(modifierListNode(modifiers));
    }
    header.add(terminal("typealias"));
    header.add(build(reqNode(self, "identifier")));
    header.addAll(typeParameterListNodes(listMember(self, "typeParameters")));
    children.add(branch("typealias_header", header));
    children.add(terminal("="));
    children.add(branch("typealias_body", List.of(build(reqNode(self, "type")))));
    return branch("typealias", children);
  }

  private static VmTyped buildClassBody(VmTyped self) {
    var members = buildAll(listMember(self, "members"));
    var children = new ArrayList<>();
    children.add(terminal("{"));
    if (!members.isEmpty()) {
      children.add(branch("class_body_elements", members));
    }
    children.add(terminal("}"));
    return branch("class_body", children);
  }

  private static VmTyped buildClassProperty(VmTyped self) {
    var children = docAndAnnotations(self);
    var headerBegin = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      headerBegin.add(modifierListNode(modifiers));
    }
    headerBegin.add(build(reqNode(self, "identifier")));
    children.add(
        branch(
            "class_property_header", List.of(branch("class_property_header_begin", headerBegin))));
    children.addAll(typeAnnotationNodes(optNode(self, "typeAnnotation")));
    var value = optNode(self, "value");
    if (value != null) {
      children.add(terminal("="));
      children.add(branch("class_property_body", List.of(build(value))));
    } else {
      children.addAll(buildAll(listMember(self, "objectBodies")));
    }
    return branch("class_property", children);
  }

  private static VmTyped buildClassMethod(VmTyped self) {
    var children = docAndAnnotations(self);
    var header = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      header.add(modifierListNode(modifiers));
    }
    header.add(terminal("function"));
    header.add(build(reqNode(self, "identifier")));
    children.add(branch("method_header", header));
    children.addAll(typeParameterListNodes(listMember(self, "typeParameters")));
    children.add(parameterListNode(listMember(self, "parameters")));
    children.addAll(typeAnnotationNodes(optNode(self, "returnType")));
    var body = optNode(self, "body");
    if (body != null) {
      children.add(terminal("="));
      children.add(branch("method_body", List.of(build(body))));
    }
    return branch("class_method", children);
  }

  private static VmTyped buildObjectBody(VmTyped self) {
    var children = new ArrayList<>();
    children.add(terminal("{"));
    var parameters = listMember(self, "parameters");
    if (!parameters.isEmpty()) {
      var elements = interleave(buildAll(parameters), SyntaxNodeNodes::comma);
      elements.add(terminal("->"));
      children.add(branch("object_parameter_list", elements));
    }
    var members = new ArrayList<>();
    for (var member : listMember(self, "members")) {
      members.add(buildObjectMember((VmTyped) member));
    }
    if (!members.isEmpty()) {
      children.add(branch("object_member_elements", members));
    }
    children.add(terminal("}"));
    return branch("object_body", children);
  }

  private static VmTyped buildObjectMember(VmTyped member) {
    var built = build(member);
    return member.getVmClass().isSubclassOf(SyntaxModule.getExprNodeClass())
        ? branch("object_element", List.of(built))
        : built;
  }

  private static VmTyped buildObjectProperty(VmTyped self) {
    var headerBegin = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      headerBegin.add(modifierListNode(modifiers));
    }
    headerBegin.add(build(reqNode(self, "identifier")));
    var children = new ArrayList<>();
    children.add(
        branch(
            "object_property_header",
            List.of(branch("object_property_header_begin", headerBegin))));
    children.addAll(typeAnnotationNodes(optNode(self, "typeAnnotation")));
    var value = optNode(self, "value");
    if (value != null) {
      children.add(terminal("="));
      children.add(branch("object_property_body", List.of(build(value))));
    } else {
      children.addAll(buildAll(listMember(self, "objectBodies")));
    }
    return branch("object_property", children);
  }

  private static VmTyped buildObjectMethod(VmTyped self) {
    var header = new ArrayList<>();
    var modifiers = listMember(self, "modifiers");
    if (!modifiers.isEmpty()) {
      header.add(modifierListNode(modifiers));
    }
    header.add(terminal("function"));
    header.add(build(reqNode(self, "identifier")));
    var children = new ArrayList<>();
    children.add(branch("method_header", header));
    children.addAll(typeParameterListNodes(listMember(self, "typeParameters")));
    children.add(parameterListNode(listMember(self, "parameters")));
    children.addAll(typeAnnotationNodes(optNode(self, "returnType")));
    children.add(terminal("="));
    children.add(branch("method_body", List.of(build(reqNode(self, "body")))));
    return branch("object_method", children);
  }

  private static VmTyped buildObjectEntry(VmTyped self) {
    var header = new ArrayList<>();
    header.add(terminal("["));
    header.add(build(reqNode(self, "key")));
    header.add(terminal("]"));
    var children = new ArrayList<>();
    children.add(branch("object_entry_header", header));
    var value = optNode(self, "value");
    if (value != null) {
      children.add(terminal("="));
      children.add(build(value));
    } else {
      children.addAll(buildAll(listMember(self, "objectBodies")));
    }
    return branch("object_entry", children);
  }

  private static VmTyped buildMemberPredicate(VmTyped self) {
    var header = new ArrayList<>();
    header.add(terminal("[["));
    header.add(build(reqNode(self, "condition")));
    header.add(terminal("]"));
    header.add(terminal("]"));
    var children = new ArrayList<>();
    children.add(branch("member_predicate_header", header));
    var value = optNode(self, "value");
    if (value != null) {
      children.add(terminal("="));
      children.add(build(value));
    } else {
      children.addAll(buildAll(listMember(self, "objectBodies")));
    }
    return branch("member_predicate", children);
  }

  private static VmTyped buildForGenerator(VmTyped self) {
    var definitionHeader = new ArrayList<>();
    var keyParameter = optNode(self, "keyParameter");
    if (keyParameter == null) {
      definitionHeader.add(build(reqNode(self, "valueParameter")));
    } else {
      definitionHeader.add(build(keyParameter));
      definitionHeader.add(terminal(","));
      definitionHeader.add(build(reqNode(self, "valueParameter")));
    }
    definitionHeader.add(terminal("in"));
    List<Object> definition =
        List.of(
            branch("for_generator_header_definition_header", definitionHeader),
            build(reqNode(self, "iterable")));
    List<Object> header =
        List.of(
            terminal("("), branch("for_generator_header_definition", definition), terminal(")"));
    return branch(
        "for_generator",
        List.of(
            terminal("for"), branch("for_generator_header", header), build(reqNode(self, "body"))));
  }

  private static VmTyped buildWhenGenerator(VmTyped self) {
    var children = new ArrayList<>();
    children.add(terminal("when"));
    children.add(
        branch(
            "when_generator_header",
            List.of(terminal("("), build(reqNode(self, "condition")), terminal(")"))));
    children.add(build(reqNode(self, "thenBody")));
    var elseBody = optNode(self, "elseBody");
    if (elseBody != null) {
      children.add(terminal("else"));
      children.add(build(elseBody));
    }
    return branch("when_generator", children);
  }

  private static VmTyped buildSingleLineString(VmTyped self) {
    var children = new ArrayList<>();
    children.add(leaf("string_start", "\""));
    children.addAll(buildStringParts(listMember(self, "parts")));
    children.add(leaf("string_end", "\""));
    return branch("single_line_string_literal_expr", children);
  }

  private static VmTyped buildMultiLineString(VmTyped self) {
    var children = new ArrayList<>();
    children.add(leaf("string_multi_start", "\"\"\""));
    children.addAll(buildStringParts(listMember(self, "parts")));
    // The formatter uses the start column of the closing `"""` to determine the indentation to
    // strip from each content line.
    var closingSpan =
        SyntaxNodes.spanFactory.create(new SpanData(new FullSpan(0, 0, 0, 1, 0, 0), null));
    children.add(makeNode("string_end", null, "\"\"\"", closingSpan));
    return branch("multi_line_string_literal_expr", children);
  }

  private static List<Object> buildStringParts(List<Object> parts) {
    var result = new ArrayList<>();
    for (var part : parts) {
      result.addAll(buildStringPart((VmTyped) part));
    }
    return result;
  }

  // String parts are not `Node`s, so they are handled here rather than through `build`.
  private static List<Object> buildStringPart(VmTyped part) {
    return switch (part.getVmClass().getSimpleName()) {
      case "StringCharsNode" -> List.of(leaf("string_chars", str(part, "value")));
      case "StringEscapeNode" -> List.of(leaf("string_escape", str(part, "value")));
      case "StringNewlineNode" -> List.of(leaf("string_newline", "\n"));
      // rebuilt strings never have custom delimiters, so the continuation needs no `#`s
      case "StringContinuationNode" -> List.of(leaf("string_continuation", "\\\n"));
      case "StringInterpolationNode" ->
          List.of(terminal("\\("), build(reqNode(part, "expression")), terminal(")"));
      default ->
          throw new VmExceptionBuilder()
              .bug("Unexpected string-part node: " + part.getVmClass().getSimpleName())
              .build();
    };
  }

  private static VmTyped buildUnqualifiedAccess(VmTyped self) {
    var children = new ArrayList<>();
    children.add(build(reqNode(self, "identifier")));
    addTypeArgumentList(children, self);
    var arguments = optList(self, "arguments");
    if (arguments != null) {
      children.add(argumentListNode(arguments));
    }
    return branch("unqualified_access_expr", children);
  }

  private static VmTyped buildQualifiedAccess(VmTyped self) {
    var member = new ArrayList<>();
    member.add(build(reqNode(self, "identifier")));
    addTypeArgumentList(member, self);
    var arguments = optList(self, "arguments");
    if (arguments != null) {
      member.add(argumentListNode(arguments));
    }
    return branch(
        "qualified_access_expr",
        List.of(
            buildExprIn(reqNode(self, "receiver"), 0, DOT),
            operatorLeaf(str(self, "operator")),
            branch("unqualified_access_expr", member)));
  }

  private static VmTyped buildSuperAccess(VmTyped self) {
    var children = new ArrayList<>();
    children.add(terminal("super"));
    children.add(terminal("."));
    children.add(build(reqNode(self, "identifier")));
    addTypeArgumentList(children, self);
    var arguments = optList(self, "arguments");
    if (arguments != null) {
      children.add(argumentListNode(arguments));
    }
    return branch("super_access_expr", children);
  }

  private static VmTyped buildIf(VmTyped self) {
    return branch(
        "if_expr",
        List.of(
            branch(
                "if_header",
                List.of(
                    terminal("if"),
                    branch(
                        "if_condition",
                        List.of(
                            terminal("("),
                            branch("if_condition_expr", List.of(build(reqNode(self, "condition")))),
                            terminal(")"))))),
            branch("if_then_expr", List.of(build(reqNode(self, "thenExpr")))),
            terminal("else"),
            branch("if_else_expr", List.of(build(reqNode(self, "elseExpr"))))));
  }

  private static VmTyped buildLet(VmTyped self) {
    return branch(
        "let_expr",
        List.of(
            terminal("let"),
            branch(
                "let_parameter_definition",
                List.of(
                    terminal("("),
                    branch(
                        "let_parameter",
                        List.of(
                            build(reqNode(self, "parameter")),
                            terminal("="),
                            build(reqNode(self, "bindingValue")))),
                    terminal(")"))),
            build(reqNode(self, "body"))));
  }

  private static VmTyped buildNew(VmTyped self) {
    var type = optNode(self, "type");
    var header =
        type == null
            ? List.<Object>of(terminal("new"))
            : List.<Object>of(terminal("new"), build(type));
    return branch("new_expr", List.of(branch("new_header", header), build(reqNode(self, "body"))));
  }

  private static VmTyped buildAmends(VmTyped self) {
    return branch(
        "amends_expr",
        List.of(buildAmendsParent(reqNode(self, "parentExpr")), build(reqNode(self, "body"))));
  }

  private static VmTyped buildAmendsParent(VmTyped node) {
    var built = build(node);
    return switch (node.getVmClass().getSimpleName()) {
      case "ParenthesizedExprNode", "NewExprNode", "AmendsExprNode" -> built;
      default -> parenthesizedExpr(built);
    };
  }

  private static VmTyped buildBinaryOp(VmTyped self, String operator) {
    var op = Operator.byName(operator);
    var prec = op.getPrec();
    return branch(
        "binary_op_expr",
        List.of(
            buildExprIn(reqNode(self, "left"), 0, prec),
            operatorLeaf(operator),
            buildExprIn(reqNode(self, "right"), op.isLeftAssoc() ? prec + 1 : prec, 0)));
  }

  private static VmTyped buildTypeOp(VmTyped self, String operator) {
    return branch(
        "binary_op_expr",
        List.of(
            buildExprIn(reqNode(self, "expression"), 0, Operator.byName(operator).getPrec()),
            operatorLeaf(operator),
            build(reqNode(self, "type"))));
  }

  private static VmTyped buildFunctionLiteral(VmTyped self) {
    return branch(
        "function_literal_expr",
        List.of(
            parameterListNode(listMember(self, "parameters")),
            terminal("->"),
            branch("function_literal_body", List.of(build(reqNode(self, "body"))))));
  }

  private static VmTyped buildDeclaredType(VmTyped self) {
    var children = new ArrayList<>();
    children.add(build(reqNode(self, "name")));
    addTypeArgumentList(children, self);
    return branch("declared_type", children);
  }

  // Appends a `type_argument_list` for the `typeArguments` of `self`, if there are any.
  private static void addTypeArgumentList(List<Object> children, VmTyped self) {
    var typeArguments = listMember(self, "typeArguments");
    if (typeArguments.isEmpty()) {
      return;
    }
    children.add(
        branch(
            "type_argument_list",
            List.of(
                terminal("<"),
                branch(
                    "type_argument_list_elements",
                    interleave(buildAll(typeArguments), SyntaxNodeNodes::comma)),
                terminal(">"))));
  }

  private static VmTyped buildUnionType(VmTyped self) {
    var members = new ArrayList<>();
    for (var member : listMember(self, "members")) {
      members.add(buildTypeIn((VmTyped) member, TYPE_END, UNION_TYPE));
    }
    return branch("union_type", interleave(members, () -> terminal("|")));
  }

  private static VmTyped buildFunctionType(VmTyped self) {
    var parameterTypes = listMember(self, "parameterTypes");
    var parameters =
        parameterTypes.isEmpty()
            ? List.<Object>of(terminal("("), terminal(")"))
            : List.<Object>of(
                terminal("("),
                branch(
                    "parenthesized_type_elements",
                    interleave(buildAll(parameterTypes), SyntaxNodeNodes::comma)),
                terminal(")"));
    return branch(
        "function_type",
        List.of(
            branch("function_type_parameters", parameters),
            terminal("->"),
            buildTypeIn(reqNode(self, "returnType"), FUNCTION_TYPE, 0)));
  }

  private static VmTyped buildConstrainedType(VmTyped self) {
    return branch(
        "constrained_type",
        List.of(
            buildTypeIn(reqNode(self, "baseType"), TYPE_END, 0),
            branch(
                "constrained_type_constraint",
                List.of(
                    terminal("("),
                    branch(
                        "constrained_type_elements",
                        interleave(
                            buildAll(listMember(self, "constraints")), SyntaxNodeNodes::comma)),
                    terminal(")")))));
  }

  private static VmTyped buildAnnotation(VmTyped self) {
    var children = new ArrayList<>();
    children.add(terminal("@"));
    children.add(build(reqNode(self, "type")));
    var body = optNode(self, "body");
    if (body != null) {
      children.add(build(body));
    }
    return branch("annotation", children);
  }

  private static VmTyped buildParameter(VmTyped self) {
    var identifier = optNode(self, "identifier");
    if (identifier == null) {
      return branch("parameter", List.of(terminal("_")));
    }
    var typeAnnotation = optNode(self, "typeAnnotation");
    if (typeAnnotation == null) {
      return branch("parameter", List.of(build(identifier)));
    }
    var children = new ArrayList<>();
    children.add(build(identifier));
    children.addAll(typeAnnotationNodes(typeAnnotation));
    return branch("parameter", children);
  }

  private static VmTyped buildTypeParameter(VmTyped self) {
    var children = new ArrayList<>();
    // Unlike other modifiers, variance modifiers are plain terminals rather than a `modifier_list`.
    for (var modifier : listMember(self, "modifiers")) {
      children.add(terminal((String) modifier));
    }
    children.add(build(reqNode(self, "identifier")));
    return branch("type_parameter", children);
  }

  private static VmTyped buildDocComment(VmTyped self) {
    var value = str(self, "value");
    var children = new ArrayList<>();
    for (var line : value.split("\n", -1)) {
      children.add(leaf("doc_comment_line", "/// " + line));
    }
    return branch("doc_comment", children);
  }

  private static VmTyped buildCall(String type, String keyword, VmTyped inner) {
    return branch(type, List.of(terminal(keyword), terminal("("), inner, terminal(")")));
  }

  // =====================
  // Parenthesization
  // =====================

  // The binding power of an expression or type node as seen from the outside: `lp` is the
  // precedence of the tightest operator that may directly precede the node's rendering, `rp` the
  // precedence of the tightest operator that may directly follow it.
  private record Prec(int lp, int rp) {}

  private static final int UNBOUNDED = Integer.MAX_VALUE;

  // An expression that neither begins nor ends with a subexpression.
  private static final Prec ATOM = new Prec(UNBOUNDED, UNBOUNDED);

  private static final int DOT = Operator.DOT.getPrec();
  private static final int SUBSCRIPT = Operator.SUBSCRIPT.getPrec();
  private static final int NON_NULL = Operator.NON_NULL.getPrec();

  private static final int UNARY_MINUS_OPERAND = 12;
  private static final int LOGICAL_NOT_OPERAND = 11;

  // `is` and `as` are followed by a type, which absorbs a trailing `.foo`.
  private static final int TYPE_OPERATOR_RP = DOT - 1;

  private static final int FUNCTION_TYPE = 1;
  private static final int UNION_TYPE = 2;
  private static final int TYPE_END = 3;

  // The `?` of a nullable type cannot follow another `?`
  // because the two would lex as a single `??` token.
  private static final int QUESTION = TYPE_END + 1;

  private static Prec prec(VmTyped node) {
    var className = node.getVmClass().getSimpleName();
    var binaryOperator = binaryOperator(className);
    if (binaryOperator != null) {
      var op = Operator.byName(binaryOperator);
      // an operator of the same precedence may follow a left-associative operator (`a - b - c`
      // groups to the left), but not a right-associative one (`a ?? b ?? c` groups to the right).
      return new Prec(op.getPrec(), op.isLeftAssoc() ? op.getPrec() : op.getPrec() - 1);
    }
    return switch (className) {
      case "QualifiedAccessExprNode" -> new Prec(DOT, UNBOUNDED);
      case "SubscriptExprNode" -> new Prec(SUBSCRIPT, UNBOUNDED);
      case "NonNullExprNode" -> new Prec(NON_NULL, UNBOUNDED);
      case "TypeCheckExprNode", "TypeCastExprNode" ->
          new Prec(Operator.IS.getPrec(), TYPE_OPERATOR_RP);
      case "UnaryMinusExprNode" -> new Prec(UNBOUNDED, UNARY_MINUS_OPERAND - 1);
      case "LogicalNotExprNode" -> new Prec(UNBOUNDED, LOGICAL_NOT_OPERAND - 1);
      case "IfExprNode", "LetExprNode", "FunctionLiteralExprNode" -> new Prec(UNBOUNDED, 0);
      case "IntLiteralExprNode", "FloatLiteralExprNode" ->
          numText(member(node, "value")).startsWith("-")
              ? new Prec(UNBOUNDED, UNARY_MINUS_OPERAND - 1)
              : ATOM;
      case "FunctionTypeNode" -> new Prec(FUNCTION_TYPE, FUNCTION_TYPE);
      case "UnionTypeNode" -> new Prec(UNION_TYPE, UNION_TYPE);
      case "NullableTypeNode" -> new Prec(TYPE_END, TYPE_END);
      case "ConstrainedTypeNode" -> new Prec(TYPE_END, UNBOUNDED);
      default -> ATOM;
    };
  }

  private static @Nullable String binaryOperator(String className) {
    return switch (className) {
      case "ExponentiationExprNode" -> "**";
      case "MultiplicationExprNode" -> "*";
      case "DivisionExprNode" -> "/";
      case "IntDivisionExprNode" -> "~/";
      case "RemainderExprNode" -> "%";
      case "AdditionExprNode" -> "+";
      case "SubtractionExprNode" -> "-";
      case "LessThanExprNode" -> "<";
      case "LessThanOrEqualExprNode" -> "<=";
      case "GreaterThanExprNode" -> ">";
      case "GreaterThanOrEqualExprNode" -> ">=";
      case "EqualExprNode" -> "==";
      case "NotEqualExprNode" -> "!=";
      case "LogicalAndExprNode" -> "&&";
      case "LogicalOrExprNode" -> "||";
      case "PipeExprNode" -> "|>";
      case "NullCoalescingExprNode" -> "??";
      default -> null;
    };
  }

  // Builds the expression `node` for a slot whose contents are parsed at `minPrecedence`, and that
  // is directly followed by an operator of precedence `followingPrecedence` within its parent
  // (`0` if a keyword, a closing terminal, or nothing follows).
  private static VmTyped buildExprIn(VmTyped node, int minPrecedence, int followingPrecedence) {
    var built = build(node);
    return needsParens(node, minPrecedence, followingPrecedence) ? parenthesizedExpr(built) : built;
  }

  // Same as `buildExprIn`, but for a type slot.
  private static VmTyped buildTypeIn(VmTyped node, int minPrecedence, int followingPrecedence) {
    var built = build(node);
    return needsParens(node, minPrecedence, followingPrecedence) ? parenthesizedType(built) : built;
  }

  private static VmTyped parenthesizedExpr(VmTyped built) {
    return branch("parenthesized_expr", List.of(terminal("("), built, terminal(")")));
  }

  private static VmTyped parenthesizedType(VmTyped built) {
    return branch(
        "parenthesized_type",
        List.of(
            terminal("("), branch("parenthesized_type_elements", List.of(built)), terminal(")")));
  }

  private static boolean needsParens(VmTyped node, int minPrecedence, int followingPrecedence) {
    var prec = prec(node);
    return prec.lp() < minPrecedence || prec.rp() < followingPrecedence;
  }

  private static String identifierText(VmTyped self) {
    return Lexer.maybeQuoteIdentifier(str(self, "name"));
  }

  // The doc comment (if any) followed by the annotations of a declaration.
  private static List<Object> docAndAnnotations(VmTyped self) {
    var result = new ArrayList<>();
    var docComment = optNode(self, "docComment");
    if (docComment != null) {
      result.add(build(docComment));
    }
    result.addAll(buildAll(listMember(self, "annotations")));
    return result;
  }

  private static VmTyped modifierListNode(List<Object> modifiers) {
    var children = new ArrayList<>();
    for (var modifier : modifiers) {
      children.add(leaf("modifier", (String) modifier));
    }
    return branch("modifier_list", children);
  }

  // A `string_constant` node for a string constant like `"foo"`.
  private static VmTyped stringCharsNode(String value) {
    var children = new ArrayList<>();
    children.add(leaf("string_start", "\""));
    if (!value.isEmpty()) {
      children.add(leaf("string_chars", value));
    }
    children.add(leaf("string_end", "\""));
    return makeNode("string_constant", children, "\"" + value + "\"", null);
  }

  private static VmTyped parameterListNode(List<Object> parameters) {
    if (parameters.isEmpty()) {
      return branch("parameter_list", List.of(terminal("("), terminal(")")));
    }
    return branch(
        "parameter_list",
        List.of(
            terminal("("),
            branch(
                "parameter_list_elements",
                interleave(buildAll(parameters), SyntaxNodeNodes::comma)),
            terminal(")")));
  }

  private static VmTyped argumentListNode(List<Object> arguments) {
    if (arguments.isEmpty()) {
      return branch("argument_list", List.of(terminal("("), terminal(")")));
    }
    return branch(
        "argument_list",
        List.of(
            terminal("("),
            branch(
                "argument_list_elements", interleave(buildAll(arguments), SyntaxNodeNodes::comma)),
            terminal(")")));
  }

  private static List<Object> typeParameterListNodes(List<Object> typeParameters) {
    if (typeParameters.isEmpty()) {
      return List.of();
    }
    return List.of(
        branch(
            "type_parameter_list",
            List.of(
                terminal("<"),
                branch(
                    "type_parameter_list_elements",
                    interleave(buildAll(typeParameters), SyntaxNodeNodes::comma)),
                terminal(">"))));
  }

  private static List<Object> typeAnnotationNodes(@Nullable VmTyped type) {
    if (type == null) {
      return List.of();
    }
    return List.of(branch("type_annotation", List.of(terminal(":"), build(type))));
  }

  private static VmTyped comma() {
    return terminal(",");
  }

  // Interleave `items` with fresh separators.
  private static ArrayList<Object> interleave(
      List<Object> items, java.util.function.Supplier<VmTyped> separator) {
    var result = new ArrayList<>(items.isEmpty() ? 0 : items.size() * 2 - 1);
    for (var item : items) {
      if (!result.isEmpty()) {
        result.add(separator.get());
      }
      result.add(item);
    }
    return result;
  }

  private static VmTyped terminal(String text) {
    return leaf(terminalType(text), text);
  }

  // The `NodeType` of the terminal with the given source text.
  private static String terminalType(String text) {
    return switch (text) {
      // keywords
      case "amends" -> "amends_keyword";
      case "as" -> "as_keyword";
      case "class" -> "class_keyword";
      case "else" -> "else_keyword";
      case "extends" -> "extends_keyword";
      case "for" -> "for_keyword";
      case "function" -> "function_keyword";
      case "if" -> "if_keyword";
      case "import" -> "import_keyword";
      case "import*" -> "import_star_keyword";
      case "in" -> "in_keyword";
      case "let" -> "let_keyword";
      case "module" -> "module_keyword";
      case "new" -> "new_keyword";
      case "out" -> "out_keyword";
      case "read" -> "read_keyword";
      case "read?" -> "read_question_keyword";
      case "read*" -> "read_star_keyword";
      case "super" -> "super_keyword";
      case "throw" -> "throw_keyword";
      case "trace" -> "trace_keyword";
      case "typealias" -> "typealias_keyword";
      case "when" -> "when_keyword";
      // punctuation
      case "->" -> "arrow";
      case "=" -> "assign";
      case "@" -> "at";
      case ":" -> "colon";
      case "," -> "comma";
      case "." -> "dot";
      case ">" -> "gt";
      case "{" -> "lbrace";
      case "[" -> "lbrack";
      case "(" -> "lparen";
      case "[[" -> "lpred";
      case "<" -> "lt";
      case "-" -> "minus";
      case "!" -> "not";
      case "...?" -> "qspread";
      case "?" -> "question";
      case "}" -> "rbrace";
      case "]" -> "rbrack";
      case ")" -> "rparen";
      case "..." -> "spread";
      case "*" -> "star";
      case "_" -> "underscore";
      case "|" -> "union";
      // string delimiters
      case "\\(" -> "interpolation_start";
      default -> throw new VmExceptionBuilder().bug("Unexpected terminal text: " + text).build();
    };
  }

  private static VmTyped operatorLeaf(String text) {
    return leaf("operator", text);
  }

  private static VmTyped branch(String type, List<Object> children) {
    return makeNode(type, children, null, null);
  }

  private static VmTyped leaf(String type, String text) {
    return makeNode(type, null, text, null);
  }

  // Build a `Node`, setting only the members that differ from the class defaults (`text` and
  // `span` default to null; `parent` is not set, as the built tree is not attached to a parent).
  private static VmTyped makeNode(
      String type, @Nullable List<Object> children, @Nullable String text, @Nullable VmTyped span) {
    var builder = new VmObjectBuilder(4);
    builder.addProperty(Identifier.TYPE, type);
    builder.addProperty(
        Identifier.CHILDREN, children == null ? VmList.EMPTY : VmList.create(children.toArray()));
    if (text != null) {
      builder.addProperty(Identifier.TEXT, text);
    }
    if (span != null) {
      builder.addProperty(Identifier.SPAN, span);
    }
    return builder.toTyped(SyntaxModule.getNodeClass());
  }

  private static List<Object> buildAll(List<Object> nodes) {
    var result = new ArrayList<>();
    for (var node : nodes) {
      result.add(build((VmTyped) node));
    }
    return result;
  }

  private static Object member(VmTyped self, String name) {
    return VmUtils.readMember(self, Identifier.get(name));
  }

  private static VmTyped reqNode(VmTyped self, String name) {
    return (VmTyped) member(self, name);
  }

  private static @Nullable VmTyped optNode(VmTyped self, String name) {
    return member(self, name) instanceof VmTyped node ? node : null;
  }

  private static List<Object> listMember(VmTyped self, String name) {
    return elementsOf((VmListing) member(self, name));
  }

  private static @Nullable List<Object> optList(VmTyped self, String name) {
    return member(self, name) instanceof VmListing listing ? elementsOf(listing) : null;
  }

  // The elements of `listing`, in order.
  private static List<Object> elementsOf(VmListing listing) {
    var result = new ArrayList<>(listing.getLength());
    for (var i = 0; i < listing.getLength(); i++) {
      result.add(VmUtils.readMember(listing, (long) i));
    }
    return result;
  }

  private static String str(VmTyped self, String name) {
    return (String) member(self, name);
  }

  private static boolean bool(VmTyped self, String name) {
    return (Boolean) member(self, name);
  }

  private static String numText(Object value) {
    return value instanceof String s ? s : value.toString();
  }
}
