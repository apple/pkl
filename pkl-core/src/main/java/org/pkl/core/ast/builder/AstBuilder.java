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
package org.pkl.core.ast.builder;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.graalvm.collections.EconomicMap;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PClassInfo;
import org.pkl.core.PklBugException;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.TypeParameter.Variance;
import org.pkl.core.ast.ByteConstantValueNode;
import org.pkl.core.ast.ConstantNode;
import org.pkl.core.ast.ConstantValueNode;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.MemberLookupMode;
import org.pkl.core.ast.PklRootNode;
import org.pkl.core.ast.VmModifier;
import org.pkl.core.ast.builder.MethodResolution.ImplicitBaseMethod;
import org.pkl.core.ast.builder.MethodResolution.ImplicitThisMethod;
import org.pkl.core.ast.builder.MethodResolution.LexicalMethod;
import org.pkl.core.ast.builder.SymbolTable.AnnotationScope;
import org.pkl.core.ast.builder.SymbolTable.ClassScope;
import org.pkl.core.ast.builder.SymbolTable.LetExpressionScope;
import org.pkl.core.ast.builder.SymbolTable.ModuleScope;
import org.pkl.core.ast.builder.SymbolTable.ObjectScope;
import org.pkl.core.ast.builder.SymbolTable.Scope;
import org.pkl.core.ast.builder.VariableResolution.ForGeneratorVariableOrLetBinding;
import org.pkl.core.ast.builder.VariableResolution.ImplicitBaseProperty;
import org.pkl.core.ast.builder.VariableResolution.ImplicitThisProperty;
import org.pkl.core.ast.builder.VariableResolution.LexicalProperty;
import org.pkl.core.ast.builder.VariableResolution.Parameter;
import org.pkl.core.ast.expression.binary.AdditionNodeGen;
import org.pkl.core.ast.expression.binary.DivisionNodeGen;
import org.pkl.core.ast.expression.binary.EqualNodeGen;
import org.pkl.core.ast.expression.binary.ExponentiationNodeGen;
import org.pkl.core.ast.expression.binary.GreaterThanNodeGen;
import org.pkl.core.ast.expression.binary.GreaterThanOrEqualNodeGen;
import org.pkl.core.ast.expression.binary.LessThanNodeGen;
import org.pkl.core.ast.expression.binary.LessThanOrEqualNodeGen;
import org.pkl.core.ast.expression.binary.LetExprNodeGen;
import org.pkl.core.ast.expression.binary.LogicalAndNodeGen;
import org.pkl.core.ast.expression.binary.LogicalOrNodeGen;
import org.pkl.core.ast.expression.binary.MultiplicationNodeGen;
import org.pkl.core.ast.expression.binary.NotEqualNodeGen;
import org.pkl.core.ast.expression.binary.NullCoalescingNodeGen;
import org.pkl.core.ast.expression.binary.PipeNodeGen;
import org.pkl.core.ast.expression.binary.RemainderNodeGen;
import org.pkl.core.ast.expression.binary.SubscriptNodeGen;
import org.pkl.core.ast.expression.binary.SubtractionNodeGen;
import org.pkl.core.ast.expression.binary.TruncatingDivisionNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorElementNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorEntryNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorForNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorMemberNode;
import org.pkl.core.ast.expression.generator.GeneratorObjectLiteralNode;
import org.pkl.core.ast.expression.generator.GeneratorObjectLiteralNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorPredicateMemberNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorPropertyNode;
import org.pkl.core.ast.expression.generator.GeneratorPropertyNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorSpreadNodeGen;
import org.pkl.core.ast.expression.generator.GeneratorWhenNode;
import org.pkl.core.ast.expression.generator.RestoreForBindingsNode;
import org.pkl.core.ast.expression.literal.AmendModuleNodeGen;
import org.pkl.core.ast.expression.literal.BytesLiteralNodeGen;
import org.pkl.core.ast.expression.literal.CheckIsAnnotationClassNode;
import org.pkl.core.ast.expression.literal.ConstantEntriesLiteralNodeGen;
import org.pkl.core.ast.expression.literal.ElementsEntriesLiteralNodeGen;
import org.pkl.core.ast.expression.literal.ElementsLiteralNodeGen;
import org.pkl.core.ast.expression.literal.EmptyObjectLiteralNodeGen;
import org.pkl.core.ast.expression.literal.EntriesLiteralNodeGen;
import org.pkl.core.ast.expression.literal.FalseLiteralNode;
import org.pkl.core.ast.expression.literal.FloatLiteralNode;
import org.pkl.core.ast.expression.literal.FunctionLiteralNode;
import org.pkl.core.ast.expression.literal.IntLiteralNode;
import org.pkl.core.ast.expression.literal.InterpolatedStringLiteralNode;
import org.pkl.core.ast.expression.literal.ListLiteralNode;
import org.pkl.core.ast.expression.literal.MapLiteralNode;
import org.pkl.core.ast.expression.literal.PropertiesLiteralNodeGen;
import org.pkl.core.ast.expression.literal.SetLiteralNode;
import org.pkl.core.ast.expression.literal.TrueLiteralNode;
import org.pkl.core.ast.expression.member.InferParentWithinLetBindingNodeGen;
import org.pkl.core.ast.expression.member.InferParentWithinMethodArgumentNodeGen;
import org.pkl.core.ast.expression.member.InferParentWithinMethodNodeGen;
import org.pkl.core.ast.expression.member.InferParentWithinObjectMethodNodeGen;
import org.pkl.core.ast.expression.member.InferParentWithinPropertyNodeGen;
import org.pkl.core.ast.expression.member.InvokeLexicalClassMethodNode;
import org.pkl.core.ast.expression.member.InvokeLexicalObjectMethodNode;
import org.pkl.core.ast.expression.member.InvokeMethodDirectNode;
import org.pkl.core.ast.expression.member.InvokeMethodVirtualNodeGen;
import org.pkl.core.ast.expression.member.InvokeQualifiedClassMethodNode;
import org.pkl.core.ast.expression.member.InvokeQualifiedObjectMethodNode;
import org.pkl.core.ast.expression.member.InvokeSuperMethodNodeGen;
import org.pkl.core.ast.expression.member.ReadAmbiguousLocalityPropertyNode;
import org.pkl.core.ast.expression.member.ReadLexicalLocalPropertyNode;
import org.pkl.core.ast.expression.member.ReadPropertyNodeGen;
import org.pkl.core.ast.expression.member.ReadQualifiedLocalPropertyNode;
import org.pkl.core.ast.expression.member.ReadSuperEntryNodeGen;
import org.pkl.core.ast.expression.member.ReadSuperPropertyNodeGen;
import org.pkl.core.ast.expression.primary.ExecuteCustomThisWithRootNode;
import org.pkl.core.ast.expression.primary.GetCustomThisReceiverClassNode;
import org.pkl.core.ast.expression.primary.GetEnclosingReceiverNode;
import org.pkl.core.ast.expression.primary.GetMemberKeyNode;
import org.pkl.core.ast.expression.primary.GetModuleNode;
import org.pkl.core.ast.expression.primary.GetModuleOwnerNode;
import org.pkl.core.ast.expression.primary.GetOwnerNode;
import org.pkl.core.ast.expression.primary.GetReceiverClassNode;
import org.pkl.core.ast.expression.primary.GetReceiverNode;
import org.pkl.core.ast.expression.primary.GetTypeAliasModuleNode;
import org.pkl.core.ast.expression.primary.MethodArgumentSpreadNode;
import org.pkl.core.ast.expression.primary.OuterNode;
import org.pkl.core.ast.expression.primary.ThisNode;
import org.pkl.core.ast.expression.ternary.IfElseNode;
import org.pkl.core.ast.expression.unary.AbstractImportNode;
import org.pkl.core.ast.expression.unary.AbstractReadNode;
import org.pkl.core.ast.expression.unary.ImportGlobNode;
import org.pkl.core.ast.expression.unary.ImportNode;
import org.pkl.core.ast.expression.unary.LogicalNotNodeGen;
import org.pkl.core.ast.expression.unary.NonNullNode;
import org.pkl.core.ast.expression.unary.NullPropagatingOperationNode;
import org.pkl.core.ast.expression.unary.PropagateNullReceiverNodeGen;
import org.pkl.core.ast.expression.unary.ReadGlobNodeGen;
import org.pkl.core.ast.expression.unary.ReadNodeGen;
import org.pkl.core.ast.expression.unary.ReadOrNullNodeGen;
import org.pkl.core.ast.expression.unary.ThrowNodeGen;
import org.pkl.core.ast.expression.unary.TraceNode;
import org.pkl.core.ast.expression.unary.UnaryMinusNodeGen;
import org.pkl.core.ast.frame.ReadExactFrameSlotNodeGen;
import org.pkl.core.ast.frame.ReadFrameSlotNodeGen;
import org.pkl.core.ast.internal.GetBaseModuleClassNode;
import org.pkl.core.ast.internal.GetClassNodeGen;
import org.pkl.core.ast.internal.ToStringNodeGen;
import org.pkl.core.ast.lambda.ApplyVmFunction1NodeGen;
import org.pkl.core.ast.member.ClassNode;
import org.pkl.core.ast.member.ElementOrEntryNodeGen;
import org.pkl.core.ast.member.Lambda;
import org.pkl.core.ast.member.ModuleNode;
import org.pkl.core.ast.member.ObjectMember;
import org.pkl.core.ast.member.ObjectMethodNode;
import org.pkl.core.ast.member.TypeAliasNode;
import org.pkl.core.ast.member.UnresolvedFunctionNode;
import org.pkl.core.ast.member.UnresolvedMethodNode;
import org.pkl.core.ast.member.UnresolvedPropertyNode;
import org.pkl.core.ast.member.UntypedObjectMemberNode;
import org.pkl.core.ast.type.GetParentForTypeNodeGen;
import org.pkl.core.ast.type.ResolveDeclaredTypeNode;
import org.pkl.core.ast.type.ResolveQualifiedDeclaredTypeNode;
import org.pkl.core.ast.type.ResolveSimpleDeclaredTypeNode;
import org.pkl.core.ast.type.TypeCastNode;
import org.pkl.core.ast.type.TypeConstraintNode;
import org.pkl.core.ast.type.TypeConstraintNodeGen;
import org.pkl.core.ast.type.TypeNode.UnknownTypeNode;
import org.pkl.core.ast.type.TypeTestNode;
import org.pkl.core.ast.type.UnresolvedTypeNode;
import org.pkl.core.ast.type.UnresolvedTypeNode.Constrained;
import org.pkl.core.ast.type.UnresolvedTypeNode.Declared;
import org.pkl.core.ast.type.UnresolvedTypeNode.Function;
import org.pkl.core.ast.type.UnresolvedTypeNode.Nothing;
import org.pkl.core.ast.type.UnresolvedTypeNode.Parameterized;
import org.pkl.core.ast.type.UnresolvedTypeNode.StringLiteral;
import org.pkl.core.ast.type.UnresolvedTypeNode.This;
import org.pkl.core.ast.type.UnresolvedTypeNode.TypeVariable;
import org.pkl.core.ast.type.UnresolvedTypeNode.Union;
import org.pkl.core.ast.type.UnresolvedTypeNode.UnionOfStringLiterals;
import org.pkl.core.ast.type.UnresolvedTypeNode.Unknown;
import org.pkl.core.module.ModuleKey;
import org.pkl.core.module.ModuleKeys;
import org.pkl.core.module.ResolvedModuleKey;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.runtime.BaseModule;
import org.pkl.core.runtime.FrameDescriptorBuilder;
import org.pkl.core.runtime.FrameSlotVariable;
import org.pkl.core.runtime.ModuleInfo;
import org.pkl.core.runtime.ModuleResolver;
import org.pkl.core.runtime.TypeParameter;
import org.pkl.core.runtime.VmBytes;
import org.pkl.core.runtime.VmClass;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmDataSize;
import org.pkl.core.runtime.VmDuration;
import org.pkl.core.runtime.VmException;
import org.pkl.core.runtime.VmException.ProgramValue;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.runtime.VmLanguage;
import org.pkl.core.runtime.VmList;
import org.pkl.core.runtime.VmMap;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmSet;
import org.pkl.core.runtime.VmUtils;
import org.pkl.core.stdlib.LanguageAwareNode;
import org.pkl.core.stdlib.registry.ExternalMemberRegistry;
import org.pkl.core.stdlib.registry.MemberRegistryFactory;
import org.pkl.core.util.ArrayUtils;
import org.pkl.core.util.CollectionUtils;
import org.pkl.core.util.EconomicMaps;
import org.pkl.core.util.IoUtils;
import org.pkl.core.util.Pair;
import org.pkl.messaging.externalreader.ExternalReaderProcessException;
import org.pkl.parser.Span;
import org.pkl.parser.syntax.Annotation;
import org.pkl.parser.syntax.ArgumentList;
import org.pkl.parser.syntax.ArgumentList.Argument.Kind;
import org.pkl.parser.syntax.Class;
import org.pkl.parser.syntax.ClassMethod;
import org.pkl.parser.syntax.ClassProperty;
import org.pkl.parser.syntax.Expr;
import org.pkl.parser.syntax.Expr.AmendsExpr;
import org.pkl.parser.syntax.Expr.BinaryOperatorExpr;
import org.pkl.parser.syntax.Expr.BoolLiteralExpr;
import org.pkl.parser.syntax.Expr.FloatLiteralExpr;
import org.pkl.parser.syntax.Expr.FunctionLiteralExpr;
import org.pkl.parser.syntax.Expr.IfExpr;
import org.pkl.parser.syntax.Expr.ImportExpr;
import org.pkl.parser.syntax.Expr.IntLiteralExpr;
import org.pkl.parser.syntax.Expr.LetExpr;
import org.pkl.parser.syntax.Expr.LogicalNotExpr;
import org.pkl.parser.syntax.Expr.ModuleExpr;
import org.pkl.parser.syntax.Expr.MultiLineStringLiteralExpr;
import org.pkl.parser.syntax.Expr.NewExpr;
import org.pkl.parser.syntax.Expr.NonNullExpr;
import org.pkl.parser.syntax.Expr.NullLiteralExpr;
import org.pkl.parser.syntax.Expr.OuterExpr;
import org.pkl.parser.syntax.Expr.ParenthesizedExpr;
import org.pkl.parser.syntax.Expr.QualifiedAccessExpr;
import org.pkl.parser.syntax.Expr.ReadExpr;
import org.pkl.parser.syntax.Expr.SingleLineStringLiteralExpr;
import org.pkl.parser.syntax.Expr.SubscriptExpr;
import org.pkl.parser.syntax.Expr.SuperAccessExpr;
import org.pkl.parser.syntax.Expr.SuperSubscriptExpr;
import org.pkl.parser.syntax.Expr.ThisExpr;
import org.pkl.parser.syntax.Expr.ThrowExpr;
import org.pkl.parser.syntax.Expr.TraceExpr;
import org.pkl.parser.syntax.Expr.TypeCastExpr;
import org.pkl.parser.syntax.Expr.TypeCheckExpr;
import org.pkl.parser.syntax.Expr.UnaryMinusExpr;
import org.pkl.parser.syntax.Expr.UnqualifiedAccessExpr;
import org.pkl.parser.syntax.ExtendsOrAmendsClause;
import org.pkl.parser.syntax.Identifier;
import org.pkl.parser.syntax.ImportClause;
import org.pkl.parser.syntax.Modifier;
import org.pkl.parser.syntax.Modifier.ModifierValue;
import org.pkl.parser.syntax.Module;
import org.pkl.parser.syntax.Node;
import org.pkl.parser.syntax.ObjectBody;
import org.pkl.parser.syntax.ObjectMember.ForGenerator;
import org.pkl.parser.syntax.ObjectMember.MemberPredicate;
import org.pkl.parser.syntax.ObjectMember.ObjectElement;
import org.pkl.parser.syntax.ObjectMember.ObjectEntry;
import org.pkl.parser.syntax.ObjectMember.ObjectMethod;
import org.pkl.parser.syntax.ObjectMember.ObjectProperty;
import org.pkl.parser.syntax.ObjectMember.ObjectSpread;
import org.pkl.parser.syntax.ObjectMember.WhenGenerator;
import org.pkl.parser.syntax.Parameter.TypedIdentifier;
import org.pkl.parser.syntax.ParameterList;
import org.pkl.parser.syntax.QualifiedIdentifier;
import org.pkl.parser.syntax.StringConstant;
import org.pkl.parser.syntax.StringPart;
import org.pkl.parser.syntax.StringPart.StringChars;
import org.pkl.parser.syntax.StringPart.StringInterpolation;
import org.pkl.parser.syntax.Type;
import org.pkl.parser.syntax.Type.ConstrainedType;
import org.pkl.parser.syntax.Type.DeclaredType;
import org.pkl.parser.syntax.Type.FunctionType;
import org.pkl.parser.syntax.Type.ModuleType;
import org.pkl.parser.syntax.Type.NothingType;
import org.pkl.parser.syntax.Type.NullableType;
import org.pkl.parser.syntax.Type.ParenthesizedType;
import org.pkl.parser.syntax.Type.StringLiteralType;
import org.pkl.parser.syntax.Type.ThisType;
import org.pkl.parser.syntax.Type.UnionType;
import org.pkl.parser.syntax.Type.UnknownType;
import org.pkl.parser.syntax.TypeAlias;
import org.pkl.parser.syntax.TypeAnnotation;
import org.pkl.parser.syntax.TypeArgumentList;
import org.pkl.parser.syntax.TypeParameterList;

public class AstBuilder extends AbstractAstBuilder<Object> {
  private final VmLanguage language;
  private final ModuleInfo moduleInfo;

  private final ModuleKey moduleKey;
  private final ModuleResolver moduleResolver;
  private final boolean isBaseModule;
  private final boolean isStdLibModule;
  private final ExternalMemberRegistry externalMemberRegistry;
  private final SymbolTable symbolTable;
  private final boolean isMethodReturnTypeChecked;
  private @Nullable Node lastVisited;

  public AstBuilder(
      Source source, VmLanguage language, ModuleInfo moduleInfo, ModuleResolver moduleResolver) {
    super(source);
    this.language = language;
    this.moduleInfo = moduleInfo;

    moduleKey = moduleInfo.getModuleKey();
    this.moduleResolver = moduleResolver;
    isBaseModule = ModuleKeys.isBaseModule(moduleKey);
    isStdLibModule = ModuleKeys.isStdLibModule(moduleKey);
    externalMemberRegistry = MemberRegistryFactory.get(moduleKey);
    symbolTable = new SymbolTable(moduleInfo, isBaseModule);
    isMethodReturnTypeChecked = !isStdLibModule || IoUtils.isTestMode();
  }

  public static AstBuilder create(
      Source source,
      VmLanguage language,
      Module ctx,
      ModuleKey moduleKey,
      ResolvedModuleKey resolvedModuleKey,
      ModuleResolver moduleResolver) {
    var moduleDecl = ctx.getDecl();
    var sourceSection = createSourceSection(source, ctx);
    var headerSection =
        moduleDecl != null
            ? createSourceSection(source, moduleDecl.headerSpan())
            :
            // no explicit module declaration; designate start of file as header section
            source.createSection(0, 0);
    var docComment =
        moduleDecl != null ? createDocSourceSection(source, moduleDecl.getDocComment()) : null;

    ModuleInfo moduleInfo;
    if (moduleDecl == null) {
      var moduleName = IoUtils.inferModuleName(moduleKey);
      moduleInfo =
          new ModuleInfo(
              sourceSection, headerSection, null, moduleName, moduleKey, resolvedModuleKey, false);
    } else {
      var declaredModuleName = moduleDecl.getName();
      var moduleName =
          declaredModuleName != null
              ? declaredModuleName.text()
              : IoUtils.inferModuleName(moduleKey);
      var clause = moduleDecl.getExtendsOrAmendsDecl();
      var isAmend = clause != null && clause.getType() == ExtendsOrAmendsClause.Type.AMENDS;
      moduleInfo =
          new ModuleInfo(
              sourceSection,
              headerSection,
              docComment,
              moduleName,
              moduleKey,
              resolvedModuleKey,
              isAmend);
    }

    return new AstBuilder(source, language, moduleInfo, moduleResolver);
  }

  @Override
  public UnresolvedTypeNode visitUnknownType(UnknownType type) {
    return new Unknown(createSourceSection(type));
  }

  @Override
  public UnresolvedTypeNode visitNothingType(NothingType type) {
    return new Nothing(createSourceSection(type));
  }

  @Override
  public UnresolvedTypeNode visitModuleType(ModuleType type) {
    var sourceSection = createSourceSection(type);
    checkModuleType(type, sourceSection);
    return new UnresolvedTypeNode.Module(sourceSection);
  }

  private void checkModuleType(ModuleType type, SourceSection sourceSection) {
    // `class X extends module` is fine
    if (type.parent() instanceof Class classNode && classNode.getSuperClass() == type) {
      return;
    }
    var currentScope = symbolTable.getCurrentScope();
    if (!currentScope.getConstLevel().isConst()) {
      return;
    }
    // only classes/typealiases/annotations will apply "MODULE" const level
    if (currentScope.getConstLevel() == ConstLevel.MODULE) {
      for (var scope = currentScope; scope != null; scope = scope.getParent()) {
        if (scope.isAnnotationScope()) {
          throw exceptionBuilder()
              .withSourceSection(sourceSection)
              .evalError("invalidModuleTypeInAnnotation")
              .build();
        } else if (scope.isClassScope()) {
          throw exceptionBuilder()
              .withSourceSection(sourceSection)
              .evalError("invalidModuleTypeInClass")
              .build();
        } else if (scope.isTypeAliasScope()) {
          throw exceptionBuilder()
              .withSourceSection(sourceSection)
              .evalError("invalidModuleTypeInTypeAlias")
              .build();
        }
      }
    }
    // Only properties and methods will apply "ALL" const level
    else {
      for (var scope = currentScope; scope != null; scope = scope.getParent()) {
        if (scope.isPropertyScope() || scope.isMethodScope()) {
          var parentScope = scope.getParent();
          assert parentScope != null;
          // if the parent also has "ALL", we haven't found the originating const property/method
          // yet.
          if (parentScope.getConstLevel() == ConstLevel.ALL) {
            continue;
          }
          var message =
              scope.isPropertyScope() ? "invalidModuleTypeInProperty" : "invalidModuleTypeInMethod";
          throw exceptionBuilder()
              .withSourceSection(sourceSection)
              .evalError(message, scope.getQualifiedName())
              .build();
        }
      }
    }

    // we should always throw a real exception before we get here!
    throw PklBugException.unreachableCode();
  }

  @Override
  public UnresolvedTypeNode visitThisType(ThisType type) {
    var sourceSection = createSourceSection(type);
    var currentScope = symbolTable.getCurrentScope();
    if (!currentScope.isCustomThisScope()
        && currentScope.getConstLevel() == ConstLevel.ALL
        && currentScope.getConstDepth() == -1) {
      var message =
          currentScope.isPropertyScope() ? "invalidThisTypeInProperty" : "invalidThisTypeInMethod";
      throw exceptionBuilder()
          .evalError(message, currentScope.getQualifiedName())
          .withSourceSection(sourceSection)
          .build();
    }
    // need to pass explicit class name for property and method arg/return type annotations.
    // this is because type annotations on class properties/methods are initialized when the
    // ClassNode
    // is executed, and the frame's receiver is the enclosing module rather than the class.
    // do not need: when in any object or at the module level (where `this` is the receiver's class)
    org.pkl.core.runtime.Identifier className = null;
    for (var scope = currentScope; scope != null; scope = scope.getParent()) {
      if (scope.isObjectScope() || scope.isCustomThisScope()) {
        break;
      }
      if (scope instanceof ClassScope foundClassScope) {
        className = foundClassScope.getName();
        break;
      }
      // it's still safe to break on ObjectScope because this is valid:
      // typealias Foo = List(any((it) -> it == new Dynamic { it is this })) // this == Dynamic
      if (scope.isTypeAliasScope()) {
        throw exceptionBuilder()
            .withSourceSection(sourceSection)
            .evalError("invalidThisTypeInTypeAlias")
            .build();
      }
    }

    ExpressionNode getClassNode;
    if (isBaseModule && className != null) {
      getClassNode = new GetBaseModuleClassNode(className);
    } else if (className == null) {
      getClassNode =
          currentScope.isCustomThisScope()
              ? new GetCustomThisReceiverClassNode(sourceSection)
              : new GetReceiverClassNode(sourceSection);
    } else if (className.isLocalProp()) {
      getClassNode =
          new ReadQualifiedLocalPropertyNode(
              sourceSection, className, false, new GetModuleNode(sourceSection));
    } else {
      getClassNode =
          ReadPropertyNodeGen.create(
              sourceSection, className, false, new GetModuleNode(sourceSection));
    }
    return new This(sourceSection, getClassNode);
  }

  @Override
  public UnresolvedTypeNode visitStringLiteralType(StringLiteralType type) {
    return new StringLiteral(createSourceSection(type), type.getStr().getString());
  }

  @Override
  public UnresolvedTypeNode visitDeclaredType(DeclaredType type) {
    var identifier = type.getName();
    var args = type.getArgs();

    if (args == null) {
      if (identifier.getIdentifiers().size() == 1) {
        var text = identifier.getIdentifiers().get(0).getValue();
        var typeParameterResolution = symbolTable.getCurrentScope().resolveTypeParameter(text);
        if (typeParameterResolution != null) {
          return new TypeVariable(
              createSourceSection(type),
              typeParameterResolution.typeParameter(),
              typeParameterResolution.ownerType(),
              typeParameterResolution.levelsUp());
        }
      }

      return new Declared(createSourceSection(type), doVisitTypeName(identifier));
    }

    var targs = args.getTypes();
    var argTypes = new UnresolvedTypeNode[targs.size()];
    for (var i = 0; i < targs.size(); i++) {
      argTypes[i] = visitType(targs.get(i));
    }

    return new Parameterized(
        createSourceSection(type), language, doVisitTypeName(identifier), argTypes);
  }

  @Override
  public UnresolvedTypeNode visitParenthesizedType(ParenthesizedType type) {
    return visitType(type.getType());
  }

  @Override
  public UnresolvedTypeNode visitNullableType(NullableType type) {
    return new UnresolvedTypeNode.Nullable(createSourceSection(type), visitType(type.getType()));
  }

  @Override
  public UnresolvedTypeNode visitConstrainedType(ConstrainedType type) {
    var childNode = visitType(type.getType());

    return symbolTable.enterCustomThisScope(
        scope -> {
          var exprs = type.getExprs();
          var constraints = new TypeConstraintNode[exprs.size()];
          for (var i = 0; i < constraints.length; i++) {
            var initialState = scope.frameDescriptorBuilder.state();
            var expr = visitExpr(exprs.get(i));
            var needsFrameSlots = scope.frameDescriptorBuilder.state() > initialState;
            // If a constraint expression writes to frame slots, create a new root node and execute
            // the constraint within this root node.
            //
            // This can happen if the constraint contains a let expression, or if it contains a
            // method call argument with an inferred `new {}`, e.g.
            //
            //   * String(let (x = this) x.length > 5)
            //   * String(isFoo(new {}))
            //
            // We only need to do this if we are in a typealias because they get inlined into their
            // usage site (they don't influence the frame descriptor of where they are inlined).
            if (needsFrameSlots && symbolTable.isInTypeAliasScope) {
              expr = getExprWithinCustomThis(scope, expr);
            }
            constraints[i] = TypeConstraintNodeGen.create(expr.getSourceSection(), expr);
          }
          return new Constrained(createSourceSection(type), language, childNode, constraints);
        });
  }

  private ExpressionNode getExprWithinCustomThis(Scope scope, ExpressionNode expr) {
    return new ExecuteCustomThisWithRootNode(
        expr.getSourceSection(),
        expr,
        scope.frameDescriptorBuilder.build(),
        scope.getQualifiedName(),
        scope.forGeneratorSlots,
        scope.parameterSlots);
  }

  @Override
  public UnresolvedTypeNode visitUnionType(UnionType type) {
    var elementTypes = type.getTypes();

    boolean isUnionOfStringLiterals = true;
    for (var typ : elementTypes) {
      if (!(typ instanceof StringLiteralType)) {
        isUnionOfStringLiterals = false;
        break;
      }
    }
    int defaultIndex = type.getDefaultIndex();

    if (isUnionOfStringLiterals) {
      return new UnionOfStringLiterals(
          createSourceSection(type),
          defaultIndex,
          elementTypes.stream().map(it -> ((StringLiteralType) it).getStr().getString()).toList());
    }

    var elements = new UnresolvedTypeNode[elementTypes.size()];
    for (int i = 0; i < elementTypes.size(); i++) {
      elements[i] = visitType(elementTypes.get(i));
    }

    return new Union(createSourceSection(type), defaultIndex, elements);
  }

  @Override
  public UnresolvedTypeNode visitFunctionType(FunctionType type) {
    var pars = new UnresolvedTypeNode[type.getArgs().size()];
    for (int i = 0; i < pars.length; i++) {
      pars[i] = visitType(type.getArgs().get(i));
    }

    return new Function(createSourceSection(type), pars, visitType(type.getRet()));
  }

  @Override
  public ExpressionNode visitThisExpr(ThisExpr expr) {
    if (!(expr.parent() instanceof QualifiedAccessExpr)) {
      var currentScope = symbolTable.getCurrentScope();
      var needsConst =
          currentScope.getConstLevel() == ConstLevel.ALL
              && currentScope.getConstDepth() == -1
              && !currentScope.isCustomThisScope();
      if (needsConst) {
        throw exceptionBuilder()
            .withSourceSection(createSourceSection(expr))
            .evalError("thisIsNotConst")
            .build();
      }
    }
    return VmUtils.createThisNode(
        createSourceSection(expr), symbolTable.getCurrentScope().isCustomThisScope());
  }

  // TODO: `outer.` should probably have semantics similar to `super.`,
  // rather than just performing a lookup in the immediately enclosing object
  // also, consider interpreting `x = ... x ...` as `x = ... outer.x ...`
  @Override
  public OuterNode visitOuterExpr(OuterExpr expr) {
    if (!(expr.parent() instanceof QualifiedAccessExpr)) {
      var constLevel = symbolTable.getCurrentScope().getConstLevel();
      var outerScope = getParentLexicalScope();
      if (outerScope != null && constLevel.bigger(outerScope.getConstLevel())) {
        throw exceptionBuilder()
            .evalError("outerIsNotConst")
            .withSourceSection(createSourceSection(expr))
            .build();
      }
    }
    return new OuterNode(createSourceSection(expr));
  }

  @Override
  public ExpressionNode visitModuleExpr(ModuleExpr expr) {
    var currentScope = symbolTable.getCurrentScope();
    // cannot use unqualified `module` in a const context
    if (currentScope.getConstLevel().isConst() && !(expr.parent() instanceof QualifiedAccessExpr)) {
      var scope = currentScope;
      while (scope != null
          && !(scope instanceof AnnotationScope)
          && !(scope instanceof ClassScope)) {
        scope = scope.getParent();
      }
      if (scope == null) {
        throw exceptionBuilder()
            .evalError("moduleIsNotConst", currentScope.getName().toString())
            .withSourceSection(createSourceSection(expr))
            .build();
      }
      var messageKey =
          scope instanceof AnnotationScope ? "moduleIsNotConstAnnotation" : "moduleIsNotConstClass";
      throw exceptionBuilder()
          .evalError(messageKey)
          .withSourceSection(createSourceSection(expr))
          .build();
    }
    return symbolTable.isInTypeAliasScope
        ? new GetTypeAliasModuleNode(createSourceSection(expr))
        : new GetModuleNode(createSourceSection(expr));
  }

  @Override
  public ConstantValueNode visitNullLiteralExpr(NullLiteralExpr expr) {
    return new ConstantValueNode(createSourceSection(expr), VmNull.withoutDefault());
  }

  @Override
  public ExpressionNode visitBoolLiteralExpr(BoolLiteralExpr expr) {
    if (expr.isB()) {
      return new TrueLiteralNode(createSourceSection(expr));
    } else {
      return new FalseLiteralNode(createSourceSection(expr));
    }
  }

  private <T> T parseInt(IntLiteralExpr expr, BiFunction<String, Integer, T> parser) {
    var text =
        VmUtils.removeUnderscoresFromNumber(expr.getNumber(), false).toLowerCase(Locale.ROOT);
    var radix = 10;
    if (text.length() >= 2 && text.charAt(0) == '0') {
      radix =
          switch (text.charAt(1)) {
            case 'x', 'X' -> 16;
            case 'b', 'B' -> 2;
            case 'o', 'O' -> 8;
            default -> 10;
          };
      if (radix != 10) {
        text = text.substring(2);
      }
    }

    // relies on grammar rule nesting depth, but a breakage won't go unnoticed by tests
    if (expr.parent() instanceof UnaryMinusExpr) {
      // handle negation here to make parsing of base.MinInt work
      // also moves negation from runtime to parse time
      text = "-" + text;
    }
    return parser.apply(text, radix);
  }

  @Override
  public IntLiteralNode visitIntLiteralExpr(IntLiteralExpr expr) {
    var section = createSourceSection(expr);
    try {
      var num = parseInt(expr, Long::parseLong);
      return new IntLiteralNode(section, num);
    } catch (NumberFormatException e) {
      var text = expr.getNumber();
      throw exceptionBuilder().evalError("intTooLarge", text).withSourceSection(section).build();
    }
  }

  @Override
  public FloatLiteralNode visitFloatLiteralExpr(FloatLiteralExpr expr) {
    var section = createSourceSection(expr);
    var text = VmUtils.removeUnderscoresFromNumber(expr.getNumber(), true);
    // relies on grammar rule nesting depth, but a breakage won't go unnoticed by tests
    if (expr.parent() instanceof UnaryMinusExpr) {
      // handle negation here for consistency with visitIntegerLiteral
      // also moves negation from runtime to parse time
      text = "-" + text;
    }

    try {
      var num = Double.parseDouble(text);
      return new FloatLiteralNode(section, num);
    } catch (NumberFormatException e) {
      throw exceptionBuilder().evalError("floatTooLarge", text).withSourceSection(section).build();
    }
  }

  @Override
  public ExpressionNode visitThrowExpr(ThrowExpr expr) {
    return ThrowNodeGen.create(createSourceSection(expr), visitExpr(expr.getExpr()));
  }

  @Override
  public TraceNode visitTraceExpr(TraceExpr expr) {
    return new TraceNode(createSourceSection(expr), visitExpr(expr.getExpr()));
  }

  @Override
  public AbstractImportNode visitImportExpr(ImportExpr expr) {
    var importUriCtx = expr.getImportStr();
    return doVisitImport(expr.isGlob(), expr, importUriCtx);
  }

  private AbstractImportNode doVisitImport(
      boolean isGlobImport, Node node, StringConstant importUriNode) {
    var section = createSourceSection(node);
    var importUri = importUriNode.getString();
    if (isGlobImport && importUri.startsWith("...")) {
      throw exceptionBuilder().evalError("cannotGlobTripleDots").withSourceSection(section).build();
    }
    var resolvedUri = resolveImport(importUri, importUriNode);
    if (isGlobImport) {
      return new ImportGlobNode(section, moduleInfo.getResolvedModuleKey(), resolvedUri, importUri);
    }
    return new ImportNode(language, section, moduleInfo.getResolvedModuleKey(), resolvedUri);
  }

  @Override
  public AbstractReadNode visitReadExpr(ReadExpr expr) {
    return switch (expr.getReadType()) {
      case READ ->
          ReadNodeGen.create(createSourceSection(expr), moduleKey, visitExpr(expr.getExpr()));
      case NULL ->
          ReadOrNullNodeGen.create(createSourceSection(expr), moduleKey, visitExpr(expr.getExpr()));
      case GLOB ->
          ReadGlobNodeGen.create(createSourceSection(expr), moduleKey, visitExpr(expr.getExpr()));
    };
  }

  private ExpressionNode resolveReadVariable(UnqualifiedAccessExpr expr) {
    var name = expr.getIdentifier().getValue();
    var scope = symbolTable.getCurrentScope();
    var sourceSection = createSourceSection(expr);
    var constLevel = scope.getConstLevel();
    var constDepth = scope.getConstDepth();
    var resolution = scope.resolveVariable(name);
    if (resolution instanceof LexicalProperty p) {
      var needsConst =
          switch (constLevel) {
            case NONE -> false;
            case MODULE -> p.isModuleScope();
            case ALL -> p.levelsUp() > constDepth;
          };
      // Assumption: typealiases can only be declared on the module.
      // If we ever allow typealiases in classes, this code needs to change.
      if (symbolTable.isInTypeAliasScope && p.isModuleScope()) {
        var getModuleNode = new GetTypeAliasModuleNode(sourceSection);
        if (p.isLocal()) {
          return new ReadQualifiedLocalPropertyNode(
              sourceSection,
              org.pkl.core.runtime.Identifier.localProperty(name),
              needsConst,
              getModuleNode);
        }
        return ReadPropertyNodeGen.create(
            sourceSection,
            org.pkl.core.runtime.Identifier.get(name),
            MemberLookupMode.IMPLICIT_LEXICAL,
            needsConst,
            getModuleNode);
      }
      if (p.isAmbiguousLocality()) {
        return new ReadAmbiguousLocalityPropertyNode(
            sourceSection, org.pkl.core.runtime.Identifier.get(name), p.levelsUp(), needsConst);
      }
      if (p.isLocal()) {
        return new ReadLexicalLocalPropertyNode(
            sourceSection,
            org.pkl.core.runtime.Identifier.localProperty(name),
            p.levelsUp(),
            needsConst);
      }
      return ReadPropertyNodeGen.create(
          sourceSection,
          org.pkl.core.runtime.Identifier.get(name),
          MemberLookupMode.IMPLICIT_LEXICAL,
          needsConst,
          p.levelsUp() == 0 ? new GetReceiverNode() : new GetEnclosingReceiverNode(p.levelsUp()));
    } else if (resolution instanceof ForGeneratorVariableOrLetBinding p) {
      // Parameters can possibly write to frame slots actually in a frame that is one level
      // higher than what we can tell at parse time. However, let exprs and for generator variables
      // always write to frame slots in the same frame.
      //
      // function foo(bar) = new Mixin {
      //   res = bar            <--- actually 1 level, not 0
      //   for (elem in qux) {
      //     elem               <--- actually 0 level
      //   }
      // }
      //
      // This is clearer when considering the desugared code:
      //
      // function foo(bar) = (it) -> (it) {
      //   res = bar
      //   for (elem in qux) {
      //     elem
      //   }
      // }
      return p.levelsUp() == 0 && !p.needsFrameSkip()
          ? ReadExactFrameSlotNodeGen.create(sourceSection, p.slot())
          : ReadFrameSlotNodeGen.create(sourceSection, p.slot(), p.levelsUp());
    } else if (resolution instanceof Parameter p) {
      return ReadFrameSlotNodeGen.create(sourceSection, p.slot(), p.levelsUp());
    } else if (resolution instanceof ImplicitBaseProperty) {
      return ReadPropertyNodeGen.create(
          sourceSection,
          org.pkl.core.runtime.Identifier.get(name),
          MemberLookupMode.IMPLICIT_BASE,
          false,
          new ConstantValueNode(BaseModule.getModule()));
    } else if (resolution instanceof ImplicitThisProperty) {
      var isCustomThisScope = scope.isCustomThisScope();
      var needsConst = constLevel == ConstLevel.ALL && constDepth == -1 && !isCustomThisScope;
      return ReadPropertyNodeGen.create(
          sourceSection,
          org.pkl.core.runtime.Identifier.get(name),
          MemberLookupMode.IMPLICIT_THIS,
          needsConst,
          VmUtils.createThisNode(VmUtils.unavailableSourceSection(), isCustomThisScope));
    } else {
      throw PklBugException.unreachableCode();
    }
  }

  private UnresolvedTypeNode @Nullable [] doVisitMethodTypeArguments(
      @Nullable TypeArgumentList typeArgumentList) {
    if (typeArgumentList == null) return null;
    var types = typeArgumentList.getTypes();
    var res = new UnresolvedTypeNode[types.size()];
    for (var i = 0; i < res.length; i++) {
      res[i] = visitType(types.get(i));
    }
    return res;
  }

  private ExpressionNode resolvedMethodCall(UnqualifiedAccessExpr expr, ArgumentList argList) {
    var name = expr.getIdentifier().getValue();
    var typeArgs = doVisitMethodTypeArguments(expr.getTypeArgumentList());
    var scope = symbolTable.getCurrentScope();
    var sourceSection = createSourceSection(expr);
    var constLevel = scope.getConstLevel();
    var constDepth = scope.getConstDepth();
    var resolution = scope.resolveMethod(name);
    if (resolution instanceof LexicalMethod method) {
      var levelsUp = method.levelsUp();
      var identifier = org.pkl.core.runtime.Identifier.method(name, method.isLocal());
      var argInfo = visitArgumentList(argList);
      var needsConst =
          switch (constLevel) {
            case NONE -> false;
            case MODULE -> method.isModuleScope();
            case ALL -> method.levelsUp() > constDepth;
          };
      // Assumption: typealiases can only be declared on the module.
      // If we ever allow typealiases in classes, this code needs to change.
      if (symbolTable.isInTypeAliasScope && method.isModuleScope()) {
        var getModuleNode = new GetTypeAliasModuleNode(sourceSection);
        if (method.isObjectMethod()) {
          return new InvokeQualifiedObjectMethodNode(
              sourceSection,
              identifier,
              typeArgs,
              argInfo.arguments,
              needsConst,
              getModuleNode,
              argInfo.methodSlot,
              scope.getQualifiedName());
        }
        if (method.isOnClosedClass() || method.isLocal() || method.isExternal()) {
          return new InvokeQualifiedClassMethodNode(
              sourceSection,
              identifier,
              typeArgs,
              argInfo.arguments,
              needsConst,
              getModuleNode,
              argInfo.methodSlot,
              scope.getQualifiedName());
        }
        return InvokeMethodVirtualNodeGen.create(
            sourceSection,
            identifier,
            typeArgs,
            argInfo.arguments,
            MemberLookupMode.IMPLICIT_LEXICAL,
            needsConst,
            argInfo.methodSlot,
            scope.getQualifiedName(),
            getModuleNode,
            GetClassNodeGen.create(null));
      }
      if (method.isObjectMethod()) {
        return new InvokeLexicalObjectMethodNode(
            sourceSection,
            identifier,
            levelsUp,
            typeArgs,
            argInfo.arguments,
            needsConst,
            argInfo.methodSlot,
            scope.getQualifiedName());
      }
      if (method.isOnClosedClass() || method.isLocal() || method.isExternal()) {
        return new InvokeLexicalClassMethodNode(
            sourceSection,
            identifier,
            levelsUp,
            typeArgs,
            argInfo.arguments,
            needsConst,
            argInfo.methodSlot,
            scope.getQualifiedName());
      }
      return InvokeMethodVirtualNodeGen.create(
          sourceSection,
          identifier,
          typeArgs,
          argInfo.arguments,
          MemberLookupMode.IMPLICIT_LEXICAL,
          needsConst,
          argInfo.methodSlot,
          scope.getQualifiedName(),
          levelsUp == 0 ? new GetReceiverNode() : new GetEnclosingReceiverNode(levelsUp),
          GetClassNodeGen.create(null));
    } else if (resolution instanceof ImplicitBaseMethod) {
      // TODO: support qualified calls (e.g., `import("pkl:base").List()`) for
      // correctness
      var identifier = org.pkl.core.runtime.Identifier.get(name);
      // Assumption: `pkl:base` does not call List/Set/Map/Bytes constructors.
      // `resolveMethod` never returns `ImplicitBase` when resolving within
      // pkl:base itself.
      if (identifier == org.pkl.core.runtime.Identifier.LIST) {
        return doVisitListLiteral(expr, argList);
      } else if (identifier == org.pkl.core.runtime.Identifier.SET) {
        return doVisitSetLiteral(expr, argList);
      } else if (identifier == org.pkl.core.runtime.Identifier.MAP) {
        return doVisitMapLiteral(expr, argList);
      } else if (identifier == org.pkl.core.runtime.Identifier.BYTES_CONSTRUCTOR) {
        return doVisitBytesLiteral(expr, argList);
      } else {
        var baseModule = BaseModule.getModule();
        var method = baseModule.getVmClass().getDeclaredMethod(identifier);
        assert method != null;
        var argInfo = visitArgumentList(argList);
        return new InvokeMethodDirectNode(
            createSourceSection(expr),
            method,
            new ConstantValueNode(baseModule),
            typeArgs,
            argInfo.arguments,
            argInfo.methodSlot,
            scope.getQualifiedName());
      }
    } else if (resolution instanceof ImplicitThisMethod) {
      var isCustomThis = scope.isCustomThisScope();
      var needsConst = constLevel == ConstLevel.ALL && constDepth == -1 && !isCustomThis;
      var argInfo = visitArgumentList(argList);
      var arguments = argInfo.arguments;
      var methodSlot = argInfo.methodSlot;
      return InvokeMethodVirtualNodeGen.create(
          sourceSection,
          org.pkl.core.runtime.Identifier.get(name),
          typeArgs,
          arguments,
          MemberLookupMode.IMPLICIT_THIS,
          needsConst,
          methodSlot,
          scope.getQualifiedName(),
          VmUtils.createThisNode(VmUtils.unavailableSourceSection(), isCustomThis),
          GetClassNodeGen.create(null));
    } else {
      throw PklBugException.unreachableCode();
    }
  }

  @Override
  public ExpressionNode visitUnqualifiedAccessExpr(UnqualifiedAccessExpr expr) {
    var argList = expr.getArgumentList();
    return argList == null ? resolveReadVariable(expr) : resolvedMethodCall(expr, argList);
  }

  @Override
  public ExpressionNode visitStringConstant(StringConstant expr) {
    return new ConstantValueNode(createSourceSection(expr), expr.getString());
  }

  @Override
  public ExpressionNode visitStringPart(StringPart spart) {
    return doVisitStringPart(spart, spart.span());
  }

  private ExpressionNode doVisitStringPart(StringPart spart, Span span) {
    if (spart instanceof StringInterpolation si) {
      return ToStringNodeGen.create(createSourceSection(span), visitExpr(si.getExpr()));
    }
    if (spart instanceof StringChars sparts) {
      return new ConstantValueNode(createSourceSection(span), sparts.getString());
    }
    throw exceptionBuilder().unreachableCode().build();
  }

  @Override
  public ExpressionNode visitSingleLineStringLiteralExpr(SingleLineStringLiteralExpr expr) {
    var parts = expr.getParts();
    if (parts.isEmpty()) {
      return new ConstantValueNode(createSourceSection(expr), "");
    }
    if (parts.size() == 1) {
      return doVisitStringPart(parts.get(0), expr.span());
    }

    var nodes = new ExpressionNode[parts.size()];
    for (int i = 0; i < nodes.length; i++) {
      nodes[i] = visitStringPart(parts.get(i));
    }
    return new InterpolatedStringLiteralNode(createSourceSection(expr), nodes);
  }

  @Override
  public ExpressionNode visitMultiLineStringLiteralExpr(MultiLineStringLiteralExpr expr) {
    var parts = expr.getParts();

    if (parts.size() == 1) {
      return doVisitStringPart(parts.get(0), expr.span());
    }

    var nodes = new ExpressionNode[parts.size()];
    for (int i = 0; i < nodes.length; i++) {
      nodes[i] = visitStringPart(parts.get(i));
    }
    return new InterpolatedStringLiteralNode(createSourceSection(expr), nodes);
  }

  @Override
  public ExpressionNode visitNewExpr(NewExpr expr) {
    var type = expr.getType();
    return type != null
        ? doVisitNewExprWithExplicitParent(expr, type)
        : doVisitNewExprWithInferredParent(expr);
  }

  // `new Listing<Person> {}` is sugar for: `new Listing<Person> {} as Listing<Person>`
  private ExpressionNode doVisitNewExprWithExplicitParent(NewExpr newExpr, Type type) {
    var parentType = visitType(type);
    var expr =
        doVisitObjectBody(
            newExpr.getBody(),
            GetParentForTypeNodeGen.create(
                createSourceSection(newExpr),
                language,
                parentType,
                symbolTable.getCurrentScope().getQualifiedName()));
    if (type instanceof DeclaredType declaredType && declaredType.getArgs() != null) {
      return new TypeCastNode(parentType.getSourceSection(), expr, parentType);
    }
    return expr;
  }

  private ExpressionNode doVisitNewExprWithInferredParent(NewExpr expr) {
    var sourceSection = createSourceSection(expr.newSpan());
    ExpressionNode inferredParentNode;

    Node child = expr;
    var parent = expr.parent();
    var scope = symbolTable.getCurrentScope();

    while (parent instanceof IfExpr ifExpr
            && (ifExpr.getThen() == child || ifExpr.getEls() == child)
        || parent instanceof TraceExpr
        || parent instanceof LetExpr letExpr && letExpr.getExpr() == child
        || parent instanceof ParenthesizedExpr
        || parent instanceof ArgumentList.Argument arg && arg.getKind() == Kind.NORMAL) {
      child = parent;
      parent = parent.parent();
    }

    if (parent instanceof ClassProperty || parent instanceof ObjectProperty) {
      inferredParentNode =
          InferParentWithinPropertyNodeGen.create(
              sourceSection, scope.getName(), new GetOwnerNode());
    } else if (parent instanceof ObjectElement
        || parent instanceof ObjectEntry objectEntry && objectEntry.getValue() == child) {
      inferredParentNode =
          ApplyVmFunction1NodeGen.create(
              ReadPropertyNodeGen.create(
                  sourceSection, org.pkl.core.runtime.Identifier.DEFAULT, new GetReceiverNode()),
              new GetMemberKeyNode());
    } else if (parent instanceof ClassMethod || parent instanceof ObjectMethod) {
      var isObjectMethod =
          parent instanceof ObjectMethod
              || parent.parent() instanceof Module && moduleInfo.isAmend();
      org.pkl.core.runtime.Identifier scopeName = scope.getName();
      inferredParentNode =
          isObjectMethod
              ? InferParentWithinObjectMethodNodeGen.create(
                  sourceSection, language, scopeName, new GetOwnerNode())
              : InferParentWithinMethodNodeGen.create(
                  sourceSection, language, scopeName, new GetOwnerNode());
    } else if (parent instanceof LetExpr letExpr && letExpr.getBindingExpr() == child) {
      inferredParentNode = InferParentWithinLetBindingNodeGen.create(sourceSection, language);
    } else if (parent instanceof ArgumentList argumentList) {
      // cases we can't cover currently
      // - FunctionN.apply: the parameter type nodes are not stored
      // - pkl.base intrinsic constructors: List(), Set(), Map(), Bytes()
      // - generic methods: pkl.base#Pair(), etc.
      // these will throw cannotInferParent at runtime
      @SuppressWarnings("SuspiciousMethodCalls")
      var argIndex = argumentList.getArguments().indexOf(child);
      var methodSlot = symbolTable.getCurrentScope().frameDescriptorBuilder.getOrAddMethodSlot();
      inferredParentNode =
          InferParentWithinMethodArgumentNodeGen.create(
              sourceSection, language, argIndex, methodSlot);
    } else {
      throw exceptionBuilder()
          .evalError("cannotInferParent")
          .withSourceSection(sourceSection)
          .build();
    }

    return doVisitObjectBody(expr.getBody(), inferredParentNode);
  }

  @Override
  public ExpressionNode visitAmendsExpr(AmendsExpr expr) {
    // parentExpr is always New, Amends or Parenthesized. The parser makes sure of it in
    // `Parser.parseExprRest`
    return doVisitObjectBody(expr.getBody(), visitExpr(expr.getExpr()));
  }

  @Override
  public ExpressionNode visitSuperAccessExpr(SuperAccessExpr expr) {
    var sourceSection = createSourceSection(expr);
    var memberName = toIdentifier(expr.getIdentifier().getValue());
    var argCtx = expr.getArgumentList();
    var currentScope = symbolTable.getCurrentScope();
    var needsConst =
        currentScope.getConstLevel() == ConstLevel.ALL && currentScope.getConstDepth() == -1;

    if (argCtx != null) { // supermethod call
      if (!symbolTable.getCurrentScope().isClassMemberScope()) {
        throw exceptionBuilder()
            .evalError("cannotInvokeSupermethodFromHere")
            .withSourceSection(sourceSection)
            .build();
      }

      var typeArgs = doVisitMethodTypeArguments(expr.getTypeArgumentList());
      var argInfo = visitArgumentList(argCtx);
      return InvokeSuperMethodNodeGen.create(
          sourceSection,
          memberName,
          typeArgs,
          argInfo.arguments,
          needsConst,
          argInfo.methodSlot,
          currentScope.getQualifiedName());
    }

    // superproperty call
    return ReadSuperPropertyNodeGen.create(createSourceSection(expr), memberName, needsConst);
  }

  @Override
  public ExpressionNode visitSuperSubscriptExpr(SuperSubscriptExpr expr) {
    return ReadSuperEntryNodeGen.create(createSourceSection(expr), visitExpr(expr.getArg()));
  }

  @Override
  public ExpressionNode visitQualifiedAccessExpr(QualifiedAccessExpr expr) {
    var argList = expr.getArgumentList();
    return argList != null
        ? doVisitMethodAccessExpr(expr, argList)
        : doVisitPropertyInvocationExpr(expr);
  }

  @Override
  public ExpressionNode visitSubscriptExpr(SubscriptExpr expr) {
    return SubscriptNodeGen.create(
        createSourceSection(expr), visitExpr(expr.getExpr()), visitExpr(expr.getArg()));
  }

  @Override
  public ExpressionNode visitNonNullExpr(NonNullExpr expr) {
    return new NonNullNode(createSourceSection(expr), visitExpr(expr.getExpr()));
  }

  @Override
  public ExpressionNode visitUnaryMinusExpr(UnaryMinusExpr expr) {
    var childNode = expr.getExpr();
    var childExpr = visitExpr(childNode);
    if (childNode instanceof IntLiteralExpr || childNode instanceof FloatLiteralExpr) {
      // negation already handled (see visitIntLiteral/visitFloatLiteral)
      return childExpr;
    }
    return UnaryMinusNodeGen.create(createSourceSection(expr), childExpr);
  }

  @Override
  public ExpressionNode visitLogicalNotExpr(LogicalNotExpr expr) {
    return LogicalNotNodeGen.create(createSourceSection(expr), visitExpr(expr.getExpr()));
  }

  @Override
  public ExpressionNode visitBinaryOperatorExpr(BinaryOperatorExpr expr) {
    return switch (expr.getOp()) {
      case POW ->
          ExponentiationNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case MULT ->
          MultiplicationNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case DIV ->
          DivisionNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case INT_DIV ->
          TruncatingDivisionNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case MOD ->
          RemainderNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case PLUS ->
          AdditionNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case MINUS ->
          SubtractionNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case LT ->
          LessThanNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case GT ->
          GreaterThanNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case LTE ->
          LessThanOrEqualNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case GTE ->
          GreaterThanOrEqualNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case EQ_EQ ->
          EqualNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case NOT_EQ ->
          NotEqualNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case AND ->
          LogicalAndNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getRight()), visitExpr(expr.getLeft()));
      case OR ->
          LogicalOrNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getRight()), visitExpr(expr.getLeft()));
      case PIPE ->
          PipeNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getLeft()), visitExpr(expr.getRight()));
      case NULL_COALESCE ->
          NullCoalescingNodeGen.create(
              createSourceSection(expr), visitExpr(expr.getRight()), visitExpr(expr.getLeft()));
      default -> throw PklBugException.unreachableCode();
    };
  }

  @Override
  public ExpressionNode visitTypeCheckExpr(TypeCheckExpr expr) {
    return new TypeTestNode(
        createSourceSection(expr), language, visitExpr(expr.getExpr()), visitType(expr.getType()));
  }

  @Override
  public ExpressionNode visitTypeCastExpr(TypeCastExpr expr) {
    return new TypeCastNode(
        createSourceSection(expr), visitExpr(expr.getExpr()), visitType(expr.getType()));
  }

  @Override
  public ExpressionNode visitIfExpr(IfExpr expr) {
    return new IfElseNode(
        createSourceSection(expr),
        visitExpr(expr.getCond()),
        visitExpr(expr.getThen()),
        visitExpr(expr.getEls()));
  }

  @Override
  public ExpressionNode visitLetExpr(LetExpr letExpr) {
    var sourceSection = createSourceSection(letExpr);
    var parameter = letExpr.getParameter();
    UnresolvedTypeNode typeNode = null;
    @Nullable FrameSlotVariable binding = null;
    var frameDescriptorBuilder = symbolTable.getCurrentScope().frameDescriptorBuilder;
    if (parameter instanceof TypedIdentifier par) {
      typeNode = visitTypeAnnotation(par.getTypeAnnotation());
      binding =
          frameDescriptorBuilder.addSlot(
              FrameSlotKind.Illegal,
              toIdentifier(par.getIdentifier().getValue()),
              LetExpressionScope.LET_BINDING_SLOT,
              false);
    }
    var bindingExpr = visitExpr(letExpr.getBindingExpr());
    var t = typeNode;
    var b = binding;
    return symbolTable.enterLetExpression(
        binding,
        scope -> {
          var bodyExpr = visitExpr(letExpr.getExpr());
          return LetExprNodeGen.create(
              sourceSection,
              scope.getQualifiedName(),
              t,
              bodyExpr,
              b == null ? -1 : b.slot(),
              bindingExpr);
        });
  }

  @Override
  public ExpressionNode visitFunctionLiteralExpr(FunctionLiteralExpr expr) {
    var sourceSection = createSourceSection(expr);
    var params = expr.getParameterList();
    var descriptorBuilderAndBindings = createFrameDescriptorBuilderAndSlotVariables(params, null);
    var paramCount = params.getParameters().size();
    var descriptorBuilder = descriptorBuilderAndBindings.builder;
    var bindings = descriptorBuilderAndBindings.bindings;
    if (paramCount > 5) {
      throw exceptionBuilder()
          .evalError("tooManyFunctionParameters")
          .withSourceSection(sourceSection)
          .build();
    }

    var isCustomThisScope = symbolTable.getCurrentScope().isCustomThisScope();

    return symbolTable.enterLambda(
        bindings,
        descriptorBuilder,
        scope -> {
          var exprNode = visitExpr(expr.getExpr());
          var parameterTypeNodes = doVisitParameterTypes(params.getParameters(), "lambdas");
          var functionNode =
              new UnresolvedFunctionNode(
                  language,
                  scope.buildFrameDescriptor(),
                  new Lambda(sourceSection, scope.getQualifiedName()),
                  paramCount,
                  parameterTypeNodes.first,
                  null,
                  exprNode);

          return new FunctionLiteralNode(sourceSection, functionNode, isCustomThisScope);
        });
  }

  @Override
  public ExpressionNode visitParenthesizedExpr(ParenthesizedExpr expr) {
    return visitExpr(expr.getExpr());
  }

  private ExpressionNode doVisitListLiteral(Expr expr, ArgumentList argList) {
    var elementNodes = createCollectionArgumentNodes(argList);

    if (elementNodes.arguments.length == 0) {
      return new ConstantValueNode(VmList.EMPTY);
    }

    return elementNodes.isAllConstants
        ? new ConstantValueNode(
            createSourceSection(expr), VmList.createFromConstantNodes(elementNodes.arguments))
        : new ListLiteralNode(
            createSourceSection(expr), elementNodes.arguments, elementNodes.containsSpread);
  }

  private ExpressionNode doVisitSetLiteral(Expr expr, ArgumentList argList) {
    var elementNodes = createCollectionArgumentNodes(argList);

    if (elementNodes.arguments.length == 0) {
      return new ConstantValueNode(VmSet.EMPTY);
    }

    return elementNodes.isAllConstants
        ? new ConstantValueNode(
            createSourceSection(expr), VmSet.createFromConstantNodes(elementNodes.arguments))
        : new SetLiteralNode(
            createSourceSection(expr), elementNodes.arguments, elementNodes.containsSpread);
  }

  private ExpressionNode doVisitMapLiteral(Expr expr, ArgumentList argList) {
    var keyAndValueNodes = createCollectionArgumentNodes(argList);

    if (keyAndValueNodes.arguments.length == 0) {
      return new ConstantValueNode(VmMap.EMPTY);
    }

    var sourceSection = createSourceSection(expr);
    if (keyAndValueNodes.containsSpread) {
      throw exceptionBuilder()
          .evalError("spreadNotAllowedInMapConstructor")
          .withSourceSection(sourceSection)
          .build();
    }

    if (keyAndValueNodes.arguments.length % 2 != 0) {
      throw exceptionBuilder()
          .evalError("missingMapValue")
          .withSourceSection(createSourceSection(argList.span().stopSpan()))
          .build();
    }

    return keyAndValueNodes.isAllConstants
        ? new ConstantValueNode(
            sourceSection, VmMap.createFromConstantNodes(keyAndValueNodes.arguments))
        : new MapLiteralNode(sourceSection, keyAndValueNodes.arguments);
  }

  private ExpressionNode doVisitBytesLiteral(Expr expr, ArgumentList argList) {
    var elementNodes = createCollectionArgumentBytesNodes(argList);

    if (elementNodes.arguments.length == 0) {
      return new ConstantValueNode(VmBytes.EMPTY);
    }
    return elementNodes.isAllConstants
        ? new ConstantValueNode(
            createSourceSection(expr), VmBytes.createFromConstantNodes(elementNodes.arguments))
        : BytesLiteralNodeGen.create(
            createSourceSection(expr), elementNodes.arguments, elementNodes.containsSpread);
  }

  private ConstructorInfo createCollectionArgumentNodes(ArgumentList exprs) {
    var args = exprs.getArguments();
    var elementNodes = new ExpressionNode[args.size()];
    var isConstantNodes = true;
    var containsSpreads = false;

    for (var i = 0; i < elementNodes.length; i++) {
      var arg = args.get(i);
      var exprNode = visitExpr(arg.getExpr());
      elementNodes[i] =
          switch (arg.getKind()) {
            case NORMAL -> exprNode;
            case SPREAD -> {
              containsSpreads = true;
              yield new MethodArgumentSpreadNode(exprNode, false, createSourceSection(arg));
            }
            case NULLABLE_SPREAD -> {
              containsSpreads = true;
              yield new MethodArgumentSpreadNode(exprNode, true, createSourceSection(arg));
            }
          };
      isConstantNodes = isConstantNodes && !containsSpread && exprNode instanceof ConstantNode;
    }

    return new ConstructorInfo(elementNodes, isConstantNodes, containsSpreads);
  }

  private ConstructorInfo createCollectionArgumentBytesNodes(ArgumentList exprs) {
    var args = exprs.getArguments();
    var expressionNodes = new ExpressionNode[args.size()];
    var isAllByteLiterals = true;
    var containsSpreads = false;

    for (var i = 0; i < args.size(); i++) {
      var arg = args.get(i);
      var expr = arg.getExpr();
      if (arg.getKind() == Kind.NORMAL
          && expr instanceof IntLiteralExpr intLiteralExpr
          && isAllByteLiterals) {
        try {
          var byt = parseInt(intLiteralExpr, Byte::parseByte);
          expressionNodes[i] = new ByteConstantValueNode(byt);
        } catch (NumberFormatException e) {
          // proceed with initializing a constant value node; we'll throw an error inside
          // BytesLiteralNode.
          isAllByteLiterals = false;
          expressionNodes[i] = visitExpr(expr);
        }
      } else {
        isAllByteLiterals = false;
        var exprNode = visitExpr(arg.getExpr());
        expressionNodes[i] =
            switch (arg.getKind()) {
              case NORMAL -> exprNode;
              case SPREAD -> {
                containsSpreads = true;
                yield new MethodArgumentSpreadNode(exprNode, false, createSourceSection(arg));
              }
              case NULLABLE_SPREAD -> {
                containsSpreads = true;
                yield new MethodArgumentSpreadNode(exprNode, true, createSourceSection(arg));
              }
            };
      }
    }

    return new ConstructorInfo(expressionNodes, isAllByteLiterals, containsSpreads);
  }

  public GeneratorMemberNode visitObjectMember(org.pkl.parser.syntax.ObjectMember member) {
    return (GeneratorMemberNode) member.accept(this);
  }

  @Override
  public GeneratorPropertyNode visitObjectProperty(ObjectProperty member) {
    checkNotInsideForGenerator(member, "forGeneratorCannotGenerateProperties");
    var memberNode = doVisitObjectProperty(member);
    return GeneratorPropertyNodeGen.create(memberNode);
  }

  @Override
  public GeneratorMemberNode visitObjectMethod(ObjectMethod memberNode) {
    checkNotInsideForGenerator(memberNode, "forGeneratorCannotGenerateMethods");
    var member = doVisitObjectMethod(memberNode);
    return GeneratorPropertyNodeGen.create(member);
  }

  @Override
  public GeneratorMemberNode visitMemberPredicate(MemberPredicate ctx) {
    var keyNode =
        symbolTable.enterEagerGenerator(
            (scp) -> symbolTable.enterCustomThisScope(scope -> visitExpr(ctx.getPred())));
    var member =
        doVisitObjectEntryBody(createSourceSection(ctx), keyNode, ctx.getExpr(), ctx.getBodyList());
    var isFrameStored =
        member.getMemberNode() != null && symbolTable.getCurrentScope().isForGeneratorScope();
    return GeneratorPredicateMemberNodeGen.create(keyNode, member, isFrameStored);
  }

  @Override
  public GeneratorMemberNode visitObjectElement(ObjectElement member) {
    var memberNode = doVisitObjectElement(member);
    var isFrameStored =
        memberNode.getMemberNode() != null && symbolTable.getCurrentScope().isForGeneratorScope();
    return GeneratorElementNodeGen.create(memberNode, isFrameStored);
  }

  @Override
  public GeneratorMemberNode visitObjectEntry(ObjectEntry member) {
    var keyNodeAndMember = doVisitObjectEntry(member);
    var keyNode = keyNodeAndMember.first;
    var memberNode = keyNodeAndMember.second;
    var isFrameStored =
        memberNode.getMemberNode() != null && symbolTable.getCurrentScope().isForGeneratorScope();

    return GeneratorEntryNodeGen.create(keyNode, memberNode, isFrameStored);
  }

  @Override
  public GeneratorMemberNode visitObjectSpread(ObjectSpread member) {
    var expr = symbolTable.enterEagerGenerator((ignored) -> visitExpr(member.getExpr()));
    return GeneratorSpreadNodeGen.create(createSourceSection(member), expr, member.isNullable());
  }

  @Override
  public GeneratorMemberNode visitWhenGenerator(WhenGenerator member) {
    var sourceSection = createSourceSection(member);
    var thenNodes = doVisitForWhenBody(member.getThenClause());
    var elseNodes =
        member.getElseClause() == null
            ? new GeneratorMemberNode[0]
            : doVisitForWhenBody(member.getElseClause());

    // when predicates cannot see their direct scope
    var predicateNode =
        symbolTable.enterEagerGenerator((scope) -> visitExpr(member.getPredicate()));
    return new GeneratorWhenNode(sourceSection, predicateNode, thenNodes, elseNodes);
  }

  private GeneratorMemberNode[] doVisitForWhenBody(ObjectBody body) {
    if (!body.getParameters().isEmpty()) {
      throw exceptionBuilder()
          .evalError("forWhenBodyCannotHaveParameters")
          .withSourceSection(createSourceSection(body.getParameters().get(0)))
          .build();
    }
    return doVisitGeneratorMemberNodes(body.getMembers());
  }

  private @Nullable FrameSlotVariable makeBinding(
      org.pkl.parser.syntax.@Nullable Parameter parameter) {
    if (!(parameter instanceof TypedIdentifier typedIdentifier)) {
      return null;
    }
    var name = typedIdentifier.getIdentifier().getValue();
    return symbolTable
        .getCurrentScope()
        .frameDescriptorBuilder
        .addSlot(FrameSlotKind.Illegal, toIdentifier(name), null, false);
  }

  @Override
  public GeneratorMemberNode visitForGenerator(ForGenerator ctx) {
    var keyParameter = ctx.getP2() == null ? null : ctx.getP1();
    var valueParameter = ctx.getP2() == null ? ctx.getP1() : ctx.getP2();
    var keyBinding = makeBinding(keyParameter);
    var valueBinding = makeBinding(valueParameter);
    var keyIdentifier =
        keyParameter instanceof TypedIdentifier keyTypedIdentifier ? keyTypedIdentifier : null;
    var valueIdentifier =
        valueParameter instanceof TypedIdentifier valueTypedIdentifier
            ? valueTypedIdentifier
            : null;
    if (keyIdentifier != null
        && valueIdentifier != null
        && keyIdentifier
            .getIdentifier()
            .getValue()
            .equals(valueIdentifier.getIdentifier().getValue())) {
      throw exceptionBuilder()
          .evalError("duplicateDefinition", valueIdentifier.getIdentifier().getValue())
          .withSourceSection(createSourceSection(valueIdentifier))
          .build();
    }

    var header =
        symbolTable.enterEagerGenerator(
            scope ->
                new ForGeneratorHeader(
                    keyIdentifier == null
                        ? null
                        : visitTypeAnnotation(keyIdentifier.getTypeAnnotation()),
                    valueIdentifier == null
                        ? null
                        : visitTypeAnnotation(valueIdentifier.getTypeAnnotation()),
                    visitExpr(ctx.getExpr())));

    // if possible, initialize immediately to avoid later insert
    var keyTypeNode =
        header.unresolvedKeyTypeNode == null && keyBinding != null
            ? new UnknownTypeNode(VmUtils.unavailableSourceSection())
                .initWriteSlotNode(keyBinding.slot())
            : null;
    // if possible, initialize immediately to avoid later insert
    var valueTypeNode =
        header.unresolvedValueTypeNode == null && valueBinding != null
            ? new UnknownTypeNode(VmUtils.unavailableSourceSection())
                .initWriteSlotNode(valueBinding.slot())
            : null;

    var outerScope = symbolTable.getCurrentScope();
    return symbolTable.enterForGenerator(
        keyBinding,
        valueBinding,
        symbolTable.getCurrentScope().frameDescriptorBuilder,
        scope -> {
          var memberNodes = doVisitForWhenBody(ctx.getBody());
          return GeneratorForNodeGen.create(
              createSourceSection(ctx),
              scope.frameDescriptorBuilder.build(),
              header.iterableNode,
              header.unresolvedKeyTypeNode,
              header.unresolvedValueTypeNode,
              memberNodes,
              keyTypeNode,
              valueTypeNode,
              keyBinding == null ? -1 : keyBinding.slot(),
              valueBinding == null ? -1 : valueBinding.slot(),
              outerScope.getForGeneratorSlots(),
              scope.getParameterSlots());
        });
  }

  @Override
  public PklRootNode visitModule(Module mod) {
    var moduleDecl = mod.getDecl();
    int modifiers;
    if (moduleDecl == null) {
      modifiers = VmModifier.NONE;
    } else {
      var modifierNodes = moduleDecl.getModifiers();
      modifiers =
          doVisitModifiers(
              modifierNodes, VmModifier.VALID_MODULE_MODIFIERS, "invalidModuleModifier");
      // doing this in a second step gives better error messages
      if (moduleInfo.isAmend()) {
        modifiers =
            doVisitModifiers(
                modifierNodes,
                VmModifier.VALID_AMENDING_MODULE_MODIFIERS,
                "invalidAmendingModuleModifier");
      }
    }

    var scope = (ModuleScope) symbolTable.getCurrentScope();
    scope.setModifiers(modifiers);

    checkAbstractMethodsAllowed(modifiers, mod.getMethods(), "module");

    // visit imports first so that we already have the object member name available
    var imports = mod.getImports();
    var importMembers = new ObjectMember[imports.size()];
    for (var i = 0; i < imports.size(); i++) {
      importMembers[i] = visitImportClause(imports.get(i));
    }

    registerModuleScopeNames(mod, importMembers);

    var annotationNodes =
        moduleDecl != null
            ? doVisitAnnotations(moduleDecl.getAnnotations(), null)
            : new ExpressionNode[] {};

    var extendsOrAmendsClause = moduleDecl != null ? moduleDecl.getExtendsOrAmendsDecl() : null;

    var supermoduleNode =
        extendsOrAmendsClause == null
            ? resolveBaseModuleClass(
                org.pkl.core.runtime.Identifier.MODULE, BaseModule::getModuleClass)
            : doVisitImport(false, extendsOrAmendsClause, extendsOrAmendsClause.getUrl());

    var propertyNames =
        CollectionUtils.<String>newHashSet(
            mod.getImports().size()
                + mod.getClasses().size()
                + mod.getTypeAliases().size()
                + mod.getProperties().size());

    if (!moduleInfo.isAmend()) {
      var supertypeNode = new Declared(supermoduleNode.getSourceSection(), supermoduleNode);
      var moduleProperties =
          doVisitModuleProperties(
              importMembers,
              mod.getClasses(),
              mod.getTypeAliases(),
              List.of(),
              propertyNames,
              moduleInfo);
      var unresolvedPropertyNodes = doVisitClassProperties(mod.getProperties(), propertyNames);

      var classNode =
          new ClassNode(
              moduleInfo.getSourceSection(),
              moduleInfo.getHeaderSection(),
              moduleInfo.getDocComment(),
              annotationNodes,
              modifiers,
              PClassInfo.forModuleClass(
                  moduleInfo.getModuleName(), moduleInfo.getModuleKey().getUri()),
              new TypeParameter[0],
              moduleInfo,
              supertypeNode,
              moduleProperties,
              unresolvedPropertyNodes,
              doVisitMethodDefs(mod.getMethods()),
              language);

      return new ModuleNode(
          language, moduleInfo.getSourceSection(), moduleInfo.getModuleName(), classNode);
    }

    var moduleProperties =
        doVisitModuleProperties(
            importMembers,
            mod.getClasses(),
            mod.getTypeAliases(),
            mod.getProperties(),
            propertyNames,
            moduleInfo);

    for (var methodCtx : mod.getMethods()) {
      assert methodCtx.getExpr() != null;
      var localMethod =
          doVisitObjectMethod(
              methodCtx,
              methodCtx.getModifiers(),
              methodCtx.getHeaderSpan(),
              methodCtx.getName(),
              methodCtx.getParameterList(),
              methodCtx.getTypeParameterList(),
              methodCtx.getExpr(),
              methodCtx.getTypeAnnotation(),
              true);
      EconomicMaps.put(moduleProperties, localMethod.getName(), localMethod);
    }

    var moduleNode =
        AmendModuleNodeGen.create(
            moduleInfo.getHeaderSection(),
            language,
            annotationNodes,
            moduleProperties,
            moduleInfo,
            supermoduleNode);

    return new ModuleNode(
        language, moduleInfo.getSourceSection(), moduleInfo.getModuleName(), moduleNode);
  }

  private EconomicMap<Object, ObjectMember> doVisitModuleProperties(
      ObjectMember[] imports,
      List<Class> classes,
      List<TypeAlias> typeAliases,
      List<ClassProperty> properties,
      Set<String> propertyNames,
      ModuleInfo moduleInfo) {

    var totalSize = imports.length + classes.size() + typeAliases.size() + properties.size();
    var result = EconomicMaps.<Object, ObjectMember>create(totalSize);

    for (var member : imports) {
      checkDuplicateMember(member.getName(), member.getHeaderSection(), propertyNames);
      EconomicMaps.put(result, member.getName(), member);
    }

    for (var clazz : classes) {
      ObjectMember member = visitClass(clazz);

      if (moduleInfo.isAmend() && !member.isLocal()) {
        throw exceptionBuilder()
            .evalError("classMustBeLocal")
            .withSourceSection(member.getHeaderSection())
            .build();
      }

      checkDuplicateMember(member.getName(), member.getHeaderSection(), propertyNames);
      EconomicMaps.put(result, member.getName(), member);
    }

    for (var typeAlias : typeAliases) {
      var member = visitTypeAlias(typeAlias);

      if (moduleInfo.isAmend() && !member.isLocal()) {
        throw exceptionBuilder()
            .evalError("typeAliasMustBeLocal")
            .withSourceSection(member.getHeaderSection())
            .build();
      }

      checkDuplicateMember(member.getName(), member.getHeaderSection(), propertyNames);
      EconomicMaps.put(result, member.getName(), member);
    }

    for (var ctx : properties) {
      var member =
          doVisitObjectProperty(
              ctx,
              ctx.getModifiers(),
              ctx.getName(),
              ctx.getTypeAnnotation(),
              ctx.getExpr(),
              ctx.getBodyList());

      if (moduleInfo.isAmend() && !member.isLocal() && ctx.getTypeAnnotation() != null) {
        throw exceptionBuilder()
            .evalError("nonLocalObjectPropertyCannotHaveTypeAnnotation")
            .withSourceSection(createSourceSection(ctx.getTypeAnnotation().getType()))
            .build();
      }

      checkDuplicateMember(member.getName(), member.getHeaderSection(), propertyNames);
      EconomicMaps.put(result, member.getName(), member);
    }

    return result;
  }

  @Override
  public ObjectMember visitImportClause(ImportClause imp) {
    var importNode = doVisitImport(imp.isGlob(), imp, imp.getImportStr());
    var moduleKey = moduleResolver.resolve(importNode.getImportUri());
    var importName =
        org.pkl.core.runtime.Identifier.property(
            imp.getAlias() != null ? imp.getAlias().getValue() : IoUtils.inferModuleName(moduleKey),
            true);

    return symbolTable.enterProperty(
        importName,
        ConstLevel.NONE,
        scope -> {
          var baseModifiers = VmModifier.IMPORT | VmModifier.LOCAL | VmModifier.CONST;
          var modifiers = imp.isGlob() ? baseModifiers | VmModifier.GLOB : baseModifiers;
          var result =
              new ObjectMember(
                  importNode.getSourceSection(),
                  importNode.getSourceSection(),
                  modifiers,
                  scope.getName(),
                  scope.getQualifiedName());

          result.initMemberNode(
              new UntypedObjectMemberNode(
                  language, scope.buildFrameDescriptor(), result, importNode));

          return result;
        });
  }

  private void registerClassScopeNames(
      Scope scope, List<ClassProperty> properties, List<ClassMethod> methods) {
    for (var prop : properties) {
      var local = hasLocalModifier(prop.getModifiers());
      scope.addProperty(
          org.pkl.core.runtime.Identifier.property(prop.getName().getValue(), local),
          local ? VmModifier.LOCAL : VmModifier.NONE);
    }
    for (var method : methods) {
      var local = hasLocalModifier(method.getModifiers());
      scope.addMethod(
          org.pkl.core.runtime.Identifier.method(method.getName().getValue(), local),
          local ? VmModifier.LOCAL : VmModifier.NONE);
    }
  }

  @Override
  public ObjectMember visitClass(Class clazz) {

    var sourceSection = createSourceSection(clazz);
    var headerSection = createSourceSection(clazz.getHeaderSpan());

    var typeParameterList = clazz.getTypeParameterList();
    if (clazz.getTypeParameterList() != null && !isStdLibModule) {
      throw exceptionBuilder()
          .evalError("cannotDeclareTypeParameter")
          .withSourceSection(createSourceSection(typeParameterList.getParameters().get(0)))
          .build();
    }
    var typeParameters = visitTypeParameterList(typeParameterList, null);

    var modifiers =
        doVisitModifiers(
                clazz.getModifiers(), VmModifier.VALID_CLASS_MODIFIERS, "invalidClassModifier")
            | VmModifier.CLASS;

    var isLocalClass = VmModifier.isLocal(modifiers);

    var className =
        org.pkl.core.runtime.Identifier.property(clazz.getName().getValue(), isLocalClass);

    var annotations = doVisitAnnotations(clazz.getAnnotations(), className);

    return symbolTable.enterClass(
        className,
        modifiers,
        typeParameters,
        scope -> {
          var bodyNode = clazz.getBody();

          List<ClassProperty> properties = bodyNode != null ? bodyNode.getProperties() : List.of();
          List<ClassMethod> methods = bodyNode != null ? bodyNode.getMethods() : List.of();
          registerClassScopeNames(scope, properties, methods);
          checkAbstractMethodsAllowed(modifiers, methods, "class");

          var supertypeCtx = clazz.getSuperClass();

          // needs to be inside `enterClass` so that class' type parameters are in scope
          var supertypeNode =
              supertypeCtx != null
                  ? visitType(supertypeCtx)
                  : isBaseModule && className == org.pkl.core.runtime.Identifier.ANY
                      ? null
                      : new Declared(
                          VmUtils.unavailableSourceSection(),
                          resolveBaseModuleClass(
                              org.pkl.core.runtime.Identifier.TYPED, BaseModule::getTypedClass));

          if (!(supertypeNode == null
              || supertypeNode instanceof Declared
              || supertypeNode instanceof Parameterized
              || supertypeNode instanceof UnresolvedTypeNode.Module)) {
            throw exceptionBuilder()
                .evalError("invalidSupertype", supertypeNode.getSourceSection().getCharacters())
                .withSourceSection(supertypeNode.getSourceSection())
                .build();
          }

          var classInfo =
              PClassInfo.get(
                  moduleInfo.getModuleName(),
                  className.toString(),
                  moduleInfo.getModuleKey().getUri());
          var propertyNames = CollectionUtils.<String>newHashSet(properties.size());

          var classNode =
              new ClassNode(
                  sourceSection,
                  headerSection,
                  createDocSourceSection(clazz.getDocComment()),
                  annotations,
                  modifiers,
                  classInfo,
                  typeParameters,
                  null,
                  supertypeNode,
                  EconomicMaps.create(),
                  doVisitClassProperties(properties, propertyNames),
                  doVisitMethodDefs(methods),
                  language);

          var result =
              new ObjectMember(
                  sourceSection,
                  headerSection,
                  isLocalClass
                      ? VmModifier.LOCAL_CLASS_OBJECT_MEMBER
                      : VmModifier.CLASS_OBJECT_MEMBER,
                  scope.getName(),
                  scope.getQualifiedName());

          result.initMemberNode(
              new UntypedObjectMemberNode(
                  language, scope.buildFrameDescriptor(), result, classNode));

          return result;
        });
  }

  private ExpressionNode resolveBaseModuleClass(
      org.pkl.core.runtime.Identifier className, Supplier<VmClass> clazz) {
    return isBaseModule
        ?
        // Can't access BaseModule.getXYZClass() while parsing base module
        new GetBaseModuleClassNode(className)
        : new ConstantValueNode(clazz.get());
  }

  @Override
  public Integer visitModifier(Modifier modifier) {
    return toModifier(modifier);
  }

  private int toModifier(Modifier modifier) {
    return switch (modifier.getValue()) {
      case EXTERNAL -> VmModifier.EXTERNAL;
      case ABSTRACT -> VmModifier.ABSTRACT;
      case OPEN -> VmModifier.OPEN;
      case LOCAL -> VmModifier.LOCAL;
      case HIDDEN -> VmModifier.HIDDEN;
      case FIXED -> VmModifier.FIXED;
      case CONST -> VmModifier.CONST;
    };
  }

  private void checkAbstractMethodsAllowed(
      int enclosingModifiers, List<ClassMethod> methods, String context) {
    if (VmModifier.isAbstract(enclosingModifiers)) {
      return;
    }
    for (var method : methods) {
      for (var modifier : method.getModifiers()) {
        if (modifier.getValue() == ModifierValue.ABSTRACT) {
          throw exceptionBuilder()
              .evalError("abstractMethodInNonAbstractType", context)
              .withSourceSection(createSourceSection(modifier.span()))
              .build();
        }
      }
    }
  }

  private UnresolvedPropertyNode[] doVisitClassProperties(
      List<ClassProperty> propertyContexts, Set<String> propertyNames) {
    var propertyNodes = new UnresolvedPropertyNode[propertyContexts.size()];

    for (var i = 0; i < propertyNodes.length; i++) {
      var propertyNode = visitClassProperty(propertyContexts.get(i));
      checkDuplicateMember(propertyNode.getName(), propertyNode.getHeaderSection(), propertyNames);
      propertyNodes[i] = propertyNode;
    }

    return propertyNodes;
  }

  private UnresolvedMethodNode[] doVisitMethodDefs(List<ClassMethod> methodDefs) {
    var methodNodes = new UnresolvedMethodNode[methodDefs.size()];
    var methodNames = CollectionUtils.<String>newHashSet(methodDefs.size());

    for (var i = 0; i < methodNodes.length; i++) {
      var methodNode = visitClassMethod(methodDefs.get(i));
      checkDuplicateMember(methodNode.getName(), methodNode.getHeaderSection(), methodNames);
      methodNodes[i] = methodNode;
    }

    return methodNodes;
  }

  @Override
  public UnresolvedPropertyNode visitClassProperty(ClassProperty entry) {
    var docCom = entry.getDocComment();
    var annotations = entry.getAnnotations();
    var modifierList = entry.getModifiers();
    var name = entry.getName();
    var typeAnnotation = entry.getTypeAnnotation();
    var expr = entry.getExpr();
    var objectBodies = entry.getBodyList();
    var docComment = createDocSourceSection(docCom);
    var sourceSection = createSourceSection(entry);
    var headerStart = !modifierList.isEmpty() ? modifierList.get(0).span() : name.span();
    var headerEnd = typeAnnotation != null ? typeAnnotation.span() : name.span();
    var headerSection = createSourceSection(headerStart.endWith(headerEnd));

    var fullModifiers =
        doVisitModifiers(
            modifierList, VmModifier.VALID_PROPERTY_MODIFIERS, "invalidPropertyModifier");
    // for compat, properties may be abstract, but ignore this
    var modifiers = fullModifiers & ~VmModifier.ABSTRACT;

    var isLocal = VmModifier.isLocal(modifiers);
    var propertyName = org.pkl.core.runtime.Identifier.property(name.getValue(), isLocal);
    var annotationNodes = doVisitAnnotations(annotations, propertyName);

    return symbolTable.enterProperty(
        propertyName,
        getConstLevel(modifiers),
        scope -> {
          ExpressionNode bodyNode;

          if (expr != null) { // prop = expr
            if (VmModifier.isExternal(modifiers)) {
              throw exceptionBuilder()
                  .evalError("externalMemberCannotHaveBody")
                  .withSourceSection(headerSection)
                  .build();
            }
            bodyNode = visitExpr(expr);
          } else if (!objectBodies.isEmpty()) { // prop { ... }
            if (typeAnnotation != null) {
              throw exceptionBuilder()
                  .evalError("cannotAmendPropertyDefinition")
                  .withSourceSection(createSourceSection(entry))
                  .build();
            }
            bodyNode =
                doVisitObjectBody(
                    objectBodies,
                    ReadSuperPropertyNodeGen.create(
                        unavailableSourceSection(),
                        scope.getName(),
                        scope.getConstLevel() == ConstLevel.ALL));
          } else { // no value given
            if (isLocal) {
              assert typeAnnotation != null;
              throw missingLocalPropertyValue(typeAnnotation);
            }
            if (VmModifier.isExternal(modifiers)) {
              bodyNode =
                  externalMemberRegistry.getPropertyBody(scope.getQualifiedName(), headerSection);
              if (bodyNode instanceof LanguageAwareNode languageAwareNode) {
                languageAwareNode.initLanguage(language);
              }
            } else {
              bodyNode = null; // will be given a default by UnresolvedPropertyNode
            }
          }

          var typeAnnNode = visitTypeAnnotation(typeAnnotation);

          return new UnresolvedPropertyNode(
              language,
              sourceSection,
              headerSection,
              createSourceSection(name),
              scope.buildFrameDescriptor(),
              docComment,
              annotationNodes,
              modifiers,
              scope.getName(),
              scope.getQualifiedName(),
              typeAnnNode,
              bodyNode);
        });
  }

  @Override
  public UnresolvedMethodNode visitClassMethod(ClassMethod entry) {
    var headerSection = createSourceSection(entry.getHeaderSpan());

    var modifiers =
        doVisitModifiers(
            entry.getModifiers(), VmModifier.VALID_METHOD_MODIFIERS, "invalidMethodModifier");

    var isLocal = VmModifier.isLocal(modifiers);
    var methodName = org.pkl.core.runtime.Identifier.method(entry.getName().getValue(), isLocal);

    var bodyContext = entry.getExpr();
    var paramListCtx = entry.getParameterList();
    var descriptorBuilderAndBindings =
        createFrameDescriptorBuilderAndSlotVariables(paramListCtx, entry.getTypeParameterList());
    var paramCount = paramListCtx.getParameters().size();

    var descriptorBuilder = descriptorBuilderAndBindings.builder;
    var bindings = descriptorBuilderAndBindings.bindings;
    var typeBindings = descriptorBuilderAndBindings.typeBindings;
    var typeParameters = visitTypeParameterList(entry.getTypeParameterList(), typeBindings);

    var annotations = doVisitAnnotations(entry.getAnnotations(), methodName);

    return symbolTable.enterMethod(
        methodName,
        getConstLevel(modifiers),
        ArrayUtils.concat(bindings, typeBindings),
        descriptorBuilder,
        typeParameters,
        scope -> {
          ExpressionNode bodyNode;
          if (bodyContext != null) {
            if (VmModifier.isExternal(modifiers)) {
              throw exceptionBuilder()
                  .evalError("externalMemberCannotHaveBody")
                  .withSourceSection(headerSection)
                  .build();
            }
            if (VmModifier.isAbstract(modifiers)) {
              throw exceptionBuilder()
                  .evalError("abstractMemberCannotHaveBody")
                  .withSourceSection(headerSection)
                  .build();
            }
            bodyNode = visitExpr(bodyContext);
          } else {
            if (VmModifier.isExternal(modifiers)) {
              bodyNode =
                  externalMemberRegistry.getFunctionBody(
                      scope.getQualifiedName(), headerSection, paramCount);
              if (bodyNode instanceof LanguageAwareNode languageAwareNode) {
                languageAwareNode.initLanguage(language);
              }
            } else if (VmModifier.isAbstract(modifiers)) {
              bodyNode =
                  new CannotInvokeAbstractFunctionNode(headerSection, scope.getQualifiedName());
            } else {
              throw exceptionBuilder()
                  .evalError("missingMethodBody", methodName)
                  .withSourceSection(headerSection)
                  .build();
            }
          }
          var parameterTypes = doVisitParameterTypes(paramListCtx);
          var typeAnnotationNode = visitTypeAnnotation(entry.getTypeAnnotation());

          return new UnresolvedMethodNode(
              language,
              createSourceSection(entry),
              headerSection,
              scope.buildFrameDescriptor(),
              createDocSourceSection(entry.getDocComment()),
              annotations,
              modifiers,
              methodName,
              scope.getQualifiedName(),
              paramCount,
              typeParameters,
              parameterTypes.first,
              parameterTypes.second,
              typeAnnotationNode,
              isMethodReturnTypeChecked,
              bodyNode);
        });
  }

  @Override
  public ObjectMember visitTypeAlias(TypeAlias typeAlias) {
    var sourceSection = createSourceSection(typeAlias);
    var headerSection = createSourceSection(typeAlias.getHeaderSpan());

    var modifiers =
        doVisitModifiers(
                typeAlias.getModifiers(),
                VmModifier.VALID_TYPE_ALIAS_MODIFIERS,
                "invalidTypeAliasModifier")
            | VmModifier.TYPE_ALIAS;

    var isLocal = VmModifier.isLocal(modifiers);
    var name = org.pkl.core.runtime.Identifier.property(typeAlias.getName().getValue(), isLocal);

    var typeParameters = visitTypeParameterList(typeAlias.getTypeParameterList(), null);
    var objectMemberModifiers =
        isLocal ? VmModifier.LOCAL_TYPEALIAS_OBJECT_MEMBER : VmModifier.TYPEALIAS_OBJECT_MEMBER;

    var annotations = doVisitAnnotations(typeAlias.getAnnotations(), name);

    return symbolTable.enterTypeAlias(
        name,
        typeParameters,
        scope -> {
          var scopeName = scope.getName();
          var typeAliasNode =
              new TypeAliasNode(
                  sourceSection,
                  headerSection,
                  createDocSourceSection(typeAlias.getDocComment()),
                  annotations,
                  modifiers,
                  scopeName.toString(),
                  scope.getQualifiedName(),
                  typeParameters,
                  visitType(typeAlias.getType()));

          var result =
              new ObjectMember(
                  sourceSection,
                  headerSection,
                  objectMemberModifiers,
                  scopeName,
                  scope.getQualifiedName());

          result.initMemberNode(
              new UntypedObjectMemberNode(
                  language, scope.buildFrameDescriptor(), result, typeAliasNode));

          return result;
        });
  }

  public ExpressionNode visitAnnotation(
      Annotation annotation, org.pkl.core.runtime.@Nullable Identifier annotatedMemberName) {
    var verifyNode = new CheckIsAnnotationClassNode(visitType(annotation.getType()));

    var bodyCtx = annotation.getBody();
    if (bodyCtx == null) {
      return EmptyObjectLiteralNodeGen.create(createSourceSection(annotation), verifyNode);
    }

    return symbolTable.enterAnnotationScope(
        annotatedMemberName, (scope) -> doVisitObjectBody(bodyCtx, verifyNode));
  }

  private ExpressionNode[] doVisitAnnotations(
      List<? extends Annotation> annotations,
      org.pkl.core.runtime.@Nullable Identifier annotatedMemberName) {
    var nodes = new ExpressionNode[annotations.size()];
    for (var i = 0; i < nodes.length; i++) {
      nodes[i] = visitAnnotation(annotations.get(i), annotatedMemberName);
    }
    return nodes;
  }

  public UnresolvedTypeNode visitType(Type type) {
    lastVisited = type;
    return (UnresolvedTypeNode) type.accept(this);
  }

  public ExpressionNode visitExpr(Expr expr) {
    lastVisited = expr;
    return (ExpressionNode) expr.accept(this);
  }

  /** Returns the source section of the last type or expression that was entered. */
  public @Nullable SourceSection getLastVisitedSection() {
    return lastVisited == null ? null : createSourceSection(lastVisited);
  }

  public TypeParameter[] visitTypeParameterList(
      @Nullable TypeParameterList ctx, FrameSlotVariable @Nullable [] typeBindings) {
    if (ctx == null) return new TypeParameter[0];

    var params = ctx.getParameters();
    var size = params.size();
    var result = new TypeParameter[size];

    for (var i = 0; i < size; i++) {
      var paramCtx = params.get(i);
      Variance variance;
      var nodeVariance = paramCtx.getVariance();
      if (nodeVariance == null) {
        variance = Variance.INVARIANT;
      } else {
        variance =
            switch (nodeVariance) {
              case IN -> Variance.CONTRAVARIANT;
              case OUT -> Variance.COVARIANT;
            };
      }
      var parameterName = paramCtx.getIdentifier().getValue();
      for (var j = 0; j < i; j++) {
        if (result[j].name().equals(parameterName)) {
          throw exceptionBuilder()
              .evalError("duplicateTypeParameter", parameterName)
              .withSourceSection(createSourceSection(paramCtx))
              .build();
        }
      }
      result[i] =
          new TypeParameter(
              createSourceSection(paramCtx),
              typeBindings != null ? typeBindings[i].slot() : -1,
              i,
              parameterName,
              variance);
    }
    return result;
  }

  @Override
  public @Nullable UnresolvedTypeNode visitTypeAnnotation(@Nullable TypeAnnotation typeAnnotation) {
    return typeAnnotation == null ? null : visitType(typeAnnotation.getType());
  }

  @Override
  public ArgInfo visitArgumentList(ArgumentList argumentList) {
    var args = argumentList.getArguments();
    var arguments = new ExpressionNode[args.size()];
    var frameDescriptorBuilder = symbolTable.getCurrentScope().frameDescriptorBuilder;
    var initialState = frameDescriptorBuilder.state();
    for (var i = 0; i < arguments.length; i++) {
      var arg = args.get(i);
      var exprNode = visitExpr(arg.getExpr());
      arguments[i] =
          switch (arg.getKind()) {
            case NORMAL -> exprNode;
            case SPREAD -> new MethodArgumentSpreadNode(exprNode, false, createSourceSection(arg));
            case NULLABLE_SPREAD ->
                new MethodArgumentSpreadNode(exprNode, true, createSourceSection(arg));
          };
    }
    var argsRequiresInference = frameDescriptorBuilder.state() > initialState;
    var methodSlot =
        argsRequiresInference
            ? symbolTable.getCurrentScope().frameDescriptorBuilder.getMethodSlot()
            : -1;
    return new ArgInfo(arguments, methodSlot);
  }

  @Override
  protected Object defaultValue() {
    throw PklBugException.unreachableCode();
  }

  public FrameDescriptor buildModuleFrameDescriptor() {
    return symbolTable.getCurrentScope().buildFrameDescriptor();
  }

  private ResolveDeclaredTypeNode doVisitTypeName(QualifiedIdentifier ctx) {
    var identifiers = ctx.getIdentifiers();
    var getModuleNode =
        isBaseModule
            ? new ConstantValueNode(BaseModule.getModule())
            : symbolTable.isInTypeAliasScope
                ? new GetTypeAliasModuleNode(VmUtils.unavailableSourceSection())
                : new GetModuleOwnerNode(VmUtils.unavailableSourceSection());
    return switch (identifiers.size()) {
      case 1 -> {
        var identifier = identifiers.get(0);
        var sourceSection = createSourceSection(identifier);
        yield new ResolveSimpleDeclaredTypeNode(
            sourceSection,
            org.pkl.core.runtime.Identifier.get(identifier.getValue()),
            isBaseModule,
            getModuleNode);
      }
      case 2 -> {
        var identifier1 = identifiers.get(0);
        var identifier2 = identifiers.get(1);
        yield new ResolveQualifiedDeclaredTypeNode(
            createSourceSection(ctx),
            createSourceSection(identifier1),
            createSourceSection(identifier2),
            org.pkl.core.runtime.Identifier.localProperty(identifier1.getValue()),
            org.pkl.core.runtime.Identifier.get(identifier2.getValue()),
            getModuleNode);
      }
      default ->
          throw exceptionBuilder()
              .evalError("invalidTypeName", ctx.text())
              .withSourceSection(createSourceSection(ctx))
              .build();
    };
  }

  private ExpressionNode doVisitObjectBody(
      List<? extends ObjectBody> bodies, ExpressionNode parentNode) {
    for (var ctx : bodies) {
      parentNode = doVisitObjectBody(ctx, parentNode);
    }
    return parentNode;
  }

  private void addObjectNamesToScope(ObjectScope scope, ObjectBody body) {
    for (var member : body.getMembers()) {
      if (member instanceof ObjectProperty prop) {
        var local = hasLocalModifier(prop.getModifiers());
        scope.addProperty(
            org.pkl.core.runtime.Identifier.property(prop.getIdentifier().getValue(), local),
            local ? VmModifier.LOCAL : VmModifier.NONE);
      } else if (member instanceof ObjectMethod method) {
        var local = hasLocalModifier(method.getModifiers());
        scope.addMethod(
            org.pkl.core.runtime.Identifier.method(method.getIdentifier().getValue(), local),
            local ? VmModifier.LOCAL : VmModifier.NONE);
      } else if (member instanceof WhenGenerator whenGenerator) {
        addObjectNamesToScope(scope, whenGenerator.getThenClause());
        var elseClause = whenGenerator.getElseClause();
        if (elseClause != null) {
          addObjectNamesToScope(scope, elseClause);
        }
      }
    }
  }

  private ExpressionNode doVisitObjectBody(ObjectBody body, ExpressionNode parentNode) {
    var parametersDescriptorAndBindings = createFrameDescriptorBuilderAndSlotVariables(body);
    var bindings =
        parametersDescriptorAndBindings == null
            ? new FrameSlotVariable[0]
            : parametersDescriptorAndBindings.bindings;
    var parametersFrameDescriptorBuilder =
        parametersDescriptorAndBindings == null ? null : parametersDescriptorAndBindings.builder;

    return symbolTable.enterObjectScope(
        bindings,
        parametersFrameDescriptorBuilder,
        (scope) -> {
          addObjectNamesToScope(scope, body);

          // must visit parameter types before building the parameters frame descriptor, since
          // constraints (e.g. containing `let` expressions) may add further slots to it
          // must visit paramter types prior to empty body optimization to catch disallowed varargs
          var parameterTypes = doVisitParameterTypes(body);
          var parametersDescriptor =
              parametersFrameDescriptorBuilder == null
                  ? null
                  : parametersFrameDescriptorBuilder.build();

          var objectMembers = body.getMembers();
          if (objectMembers.isEmpty()) {
            return EmptyObjectLiteralNodeGen.create(
                Objects.requireNonNull(createSourceSection(body.parent())), parentNode);
          }
          var sourceSection = createSourceSection(body.parent());

          var members = EconomicMaps.<Object, ObjectMember>create();
          var elements = new ArrayList<ObjectMember>();
          var keyNodes = new ArrayList<ExpressionNode>();
          var values = new ArrayList<ObjectMember>();
          var isConstantKeyNodes = true;

          checkSpaceSeparatedObjectMembers(body);
          for (var memberCtx : objectMembers) {
            if (memberCtx instanceof ObjectProperty property) {
              addProperty(members, doVisitObjectProperty(property));
              continue;
            }

            if (memberCtx instanceof ObjectEntry entry) {
              var keyAndValue = doVisitObjectEntry(entry);
              var key = keyAndValue.first;
              keyNodes.add(key);
              isConstantKeyNodes = isConstantKeyNodes && key instanceof ConstantNode;
              values.add(keyAndValue.second);
              continue;
            }

            if (memberCtx instanceof ObjectElement elementCtx) {
              var element = doVisitObjectElement(elementCtx);
              elements.add(element);
              continue;
            }

            if (memberCtx instanceof ObjectMethod methodCtx) {
              addProperty(members, doVisitObjectMethod(methodCtx));
              continue;
            }

            assert memberCtx instanceof ForGenerator
                || memberCtx instanceof WhenGenerator
                || memberCtx instanceof MemberPredicate
                || memberCtx instanceof ObjectSpread;
            // bail out and create GeneratorObjectLiteralNode instead
            // (but can't we easily reuse members/elements/keyNodes/values?)
            return doVisitGeneratorObjectBody(
                body, parentNode, parametersDescriptor, parameterTypes);
          }

          var currentScope = symbolTable.getCurrentScope();
          if (!elements.isEmpty()) {
            if (isConstantKeyNodes) { // true if zero key nodes
              addConstantEntries(members, keyNodes, values);
              //noinspection ConstantConditions
              return ElementsLiteralNodeGen.create(
                  sourceSection,
                  language,
                  currentScope.getQualifiedName(),
                  currentScope.isCustomThisScope(),
                  parametersDescriptor,
                  parameterTypes,
                  members,
                  elements.toArray(new ObjectMember[0]),
                  parentNode);
            }
            //noinspection ConstantConditions
            return ElementsEntriesLiteralNodeGen.create(
                sourceSection,
                language,
                currentScope.getQualifiedName(),
                currentScope.isCustomThisScope(),
                parametersDescriptor,
                parameterTypes,
                members,
                elements.toArray(new ObjectMember[0]),
                keyNodes.toArray(new ExpressionNode[0]),
                values.toArray(new ObjectMember[0]),
                parentNode);
          }

          if (!keyNodes.isEmpty()) {
            if (isConstantKeyNodes) {
              addConstantEntries(members, keyNodes, values);
              //noinspection ConstantConditions
              return ConstantEntriesLiteralNodeGen.create(
                  sourceSection,
                  language,
                  currentScope.getQualifiedName(),
                  currentScope.isCustomThisScope(),
                  parametersDescriptor,
                  parameterTypes,
                  members,
                  parentNode);
            }
            //noinspection ConstantConditions
            return EntriesLiteralNodeGen.create(
                sourceSection,
                language,
                currentScope.getQualifiedName(),
                currentScope.isCustomThisScope(),
                parametersDescriptor,
                parameterTypes,
                members,
                keyNodes.toArray(new ExpressionNode[0]),
                values.toArray(new ObjectMember[0]),
                parentNode);
          }
          //noinspection ConstantConditions
          return PropertiesLiteralNodeGen.create(
              sourceSection,
              language,
              currentScope.getQualifiedName(),
              currentScope.isCustomThisScope(),
              parametersDescriptor,
              parameterTypes,
              members,
              parentNode);
        });
  }

  private void checkSpaceSeparatedObjectMembers(ObjectBody objectBody) {
    var members = objectBody.getMembers();
    if (members.size() < 2) {
      return;
    }
    var previous = members.get(0).span();
    for (var i = 1; i < members.size(); i++) {
      var member = members.get(i);
      if (previous.adjacent(member.span())) {
        throw exceptionBuilder()
            .evalError("unseparatedObjectMembers")
            .withSourceSection(createSourceSection(member.span()))
            .build();
      }
      previous = member.span();
    }
  }

  private ObjectMember doVisitObjectProperty(ObjectProperty prop) {
    var modifierNodes = prop.getModifiers();
    var propertyName = prop.getIdentifier();
    var modifiers =
        doVisitModifiers(
            modifierNodes, VmModifier.VALID_OBJECT_MEMBER_MODIFIERS, "invalidObjectMemberModifier");
    if (VmModifier.isConst(modifiers) && !VmModifier.isLocal(modifiers)) {
      @SuppressWarnings("OptionalGetWithoutIsPresent")
      var constModifierCtx =
          modifierNodes.stream()
              .filter((it) -> it.getValue() == ModifierValue.CONST)
              .findFirst()
              .get();
      throw exceptionBuilder()
          .evalError("invalidConstObjectMemberModifier")
          .withSourceSection(createSourceSection(constModifierCtx))
          .build();
    }
    return doVisitObjectProperty(
        createSourceSection(prop),
        createSourceSection(propertyName),
        modifiers,
        propertyName.getValue(),
        prop.getTypeAnnotation(),
        prop.getExpr(),
        prop.getBodyList());
  }

  private ObjectMember doVisitObjectProperty(
      Node node,
      List<? extends Modifier> modifierNodes,
      Identifier propertyName,
      @Nullable TypeAnnotation typeAnn,
      @Nullable Expr expr,
      @Nullable List<? extends ObjectBody> bodies) {
    var modifiers =
        doVisitModifiers(
            modifierNodes, VmModifier.VALID_OBJECT_MEMBER_MODIFIERS, "invalidObjectMemberModifier");
    if (VmModifier.isConst(modifiers) && !VmModifier.isLocal(modifiers)) {
      @SuppressWarnings("OptionalGetWithoutIsPresent")
      var constModifierCtx =
          modifierNodes.stream()
              .filter((it) -> it.getValue() == ModifierValue.CONST)
              .findFirst()
              .get();
      throw exceptionBuilder()
          .evalError("invalidConstObjectMemberModifier")
          .withSourceSection(createSourceSection(constModifierCtx))
          .build();
    }
    return doVisitObjectProperty(
        createSourceSection(node),
        createSourceSection(propertyName),
        modifiers,
        propertyName.getValue(),
        typeAnn,
        expr,
        bodies);
  }

  private ObjectMember doVisitObjectProperty(
      SourceSection sourceSection,
      SourceSection headerSection,
      int modifiers,
      String propertyName,
      @Nullable TypeAnnotation typeAnn,
      @Nullable Expr expr,
      @Nullable List<? extends ObjectBody> body) {

    var isLocal = VmModifier.isLocal(modifiers);
    var identifier = org.pkl.core.runtime.Identifier.property(propertyName, isLocal);

    return symbolTable.enterProperty(
        identifier,
        getConstLevel(modifiers),
        scope -> {
          if (isLocal) {
            if (expr == null
                && typeAnn != null) { // module property that has type annotation but no value
              throw missingLocalPropertyValue(typeAnn);
            }
          } else {
            if (typeAnn != null) {
              throw exceptionBuilder()
                  .evalError("nonLocalObjectPropertyCannotHaveTypeAnnotation")
                  .withSourceSection(createSourceSection(typeAnn.getType()))
                  .build();
            }
          }
          var typeAnnotation = visitTypeAnnotation(typeAnn);

          ExpressionNode bodyNode;
          if (body != null && !body.isEmpty()) { // foo { ... }
            if (isLocal) {
              throw exceptionBuilder()
                  .evalError("cannotAmendLocalPropertyDefinition")
                  .withSourceSection(createSourceSection(body.get(0)))
                  .build();
            }
            bodyNode =
                doVisitObjectBody(
                    body,
                    ReadSuperPropertyNodeGen.create(
                        unavailableSourceSection(),
                        scope.getName(),
                        // Never need a const check for amends declarations. In `foo { ... }`:
                        // 1. if `foo` is const, i.e. `const foo { ... }`, `super.foo` is required
                        // to be const (the const-ness of a property cannot be changed)
                        // 2. if in a const scope (i.e. `const bar = new { foo { ... } }`),
                        // `super.foo` does not reference something outside the scope.
                        false));
          } else { // foo = ...
            assert expr != null;
            bodyNode = visitExpr(expr);
          }

          return isLocal
              ? VmUtils.createLocalObjectProperty(
                  language,
                  sourceSection,
                  headerSection,
                  scope.getName(),
                  scope.getQualifiedName(),
                  scope.buildFrameDescriptor(),
                  modifiers,
                  bodyNode,
                  typeAnnotation)
              : VmUtils.createObjectProperty(
                  language,
                  sourceSection,
                  headerSection,
                  scope.getName(),
                  scope.getQualifiedName(),
                  scope.buildFrameDescriptor(),
                  modifiers,
                  bodyNode,
                  null);
        });
  }

  private Pair<ExpressionNode, ObjectMember> doVisitObjectEntry(ObjectEntry entry) {
    var keyNode = symbolTable.enterEagerGenerator((scp) -> visitExpr(entry.getKey()));
    var member =
        doVisitObjectEntryBody(
            createSourceSection(entry), keyNode, entry.getValue(), entry.getBodyList());
    return Pair.of(keyNode, member);
  }

  private ObjectMember doVisitObjectElement(ObjectElement element) {
    var outerScope = symbolTable.getCurrentScope();
    var isForGeneratorScope = outerScope.isForGeneratorScope();
    return symbolTable.enterEntryOrElement(
        null,
        scope -> {
          var elementNode = visitExpr(element.getExpr());

          var modifier = VmModifier.ELEMENT;
          var member =
              new ObjectMember(
                  createSourceSection(element),
                  elementNode.getSourceSection(),
                  modifier,
                  null,
                  scope.getQualifiedName());

          if (elementNode instanceof ConstantNode constantNode) {
            member.initConstantValue(constantNode);
          } else {
            if (isForGeneratorScope) {
              elementNode =
                  new RestoreForBindingsNode(
                      elementNode, scope.getParameterSlots(), scope.getForGeneratorSlots());
            }
            member.initMemberNode(
                ElementOrEntryNodeGen.create(
                    language, scope.buildFrameDescriptor(), member, elementNode));
          }

          return member;
        });
  }

  private ObjectMember doVisitObjectMethod(ObjectMethod method) {
    return doVisitObjectMethod(method, false);
  }

  private ObjectMember doVisitObjectMethod(ObjectMethod method, boolean isModuleMethod) {
    return doVisitObjectMethod(
        method,
        method.getModifiers(),
        method.headerSpan(),
        method.getIdentifier(),
        method.getParamList(),
        method.getTypeParameterList(),
        method.getExpr(),
        method.getTypeAnnotation(),
        isModuleMethod);
  }

  private ObjectMember doVisitObjectMethod(
      Node method,
      List<Modifier> modifierNodes,
      Span headerSpan,
      Identifier identifier,
      ParameterList paramList,
      @Nullable TypeParameterList typeParamList,
      Expr expr,
      @Nullable TypeAnnotation typeAnnotation,
      boolean isModuleMethod) {

    var modifiers =
        doVisitModifiers(
            modifierNodes, VmModifier.VALID_OBJECT_MEMBER_MODIFIERS, "invalidObjectMemberModifier");

    if (!VmModifier.isLocal(modifiers)) {
      throw exceptionBuilder()
          .evalError(isModuleMethod ? "moduleMethodMustBeLocal" : "objectMethodMustBeLocal")
          .withSourceSection(createSourceSection(headerSpan))
          .build();
    }

    var methodName = org.pkl.core.runtime.Identifier.method(identifier.getValue(), true);

    var frameDescriptorBuilderAndBindings =
        createFrameDescriptorBuilderAndSlotVariables(paramList, typeParamList);

    var frameDescriptorBuilder = frameDescriptorBuilderAndBindings.builder;
    var bindings = frameDescriptorBuilderAndBindings.bindings;
    var typeBindings = frameDescriptorBuilderAndBindings.typeBindings;
    var typeParameters = visitTypeParameterList(typeParamList, typeBindings);

    return symbolTable.enterMethod(
        methodName,
        getConstLevel(modifiers),
        ArrayUtils.concat(bindings, typeBindings),
        frameDescriptorBuilder,
        typeParameters,
        scope -> {
          var member =
              new ObjectMember(
                  createSourceSection(method),
                  createSourceSection(headerSpan),
                  modifiers,
                  scope.getName(),
                  scope.getQualifiedName());
          var body = visitExpr(expr);
          var typeNode = visitTypeAnnotation(typeAnnotation);
          var parameterTypeNodes = doVisitParameterTypes(paramList);
          var node =
              new ObjectMethodNode(
                  language,
                  scope.buildFrameDescriptor(),
                  member,
                  body,
                  paramList.getParameters().size(),
                  typeParameters,
                  parameterTypeNodes.first,
                  parameterTypeNodes.second,
                  typeNode);

          member.initMemberNode(node);
          return member;
        });
  }

  private GeneratorObjectLiteralNode doVisitGeneratorObjectBody(
      ObjectBody body,
      ExpressionNode parentNode,
      @Nullable FrameDescriptor parametersDescriptor,
      UnresolvedTypeNode[] parameterTypes) {
    var memberNodes = doVisitGeneratorMemberNodes(body.getMembers());
    var currentScope = symbolTable.getCurrentScope();
    //noinspection ConstantConditions
    return GeneratorObjectLiteralNodeGen.create(
        createSourceSection(body.parent()),
        language,
        currentScope.getQualifiedName(),
        currentScope.isCustomThisScope(),
        parametersDescriptor,
        parameterTypes,
        memberNodes,
        parentNode);
  }

  private GeneratorMemberNode[] doVisitGeneratorMemberNodes(
      List<? extends org.pkl.parser.syntax.ObjectMember> members) {
    var result = new GeneratorMemberNode[members.size()];
    for (var i = 0; i < result.length; i++) {
      result[i] = visitObjectMember(members.get(i));
    }
    return result;
  }

  private ExpressionNode doVisitPropertyInvocationExpr(QualifiedAccessExpr expr) {
    var sourceSection = createSourceSection(expr);
    var propertyName = toIdentifier(expr.getIdentifier().getValue());
    var receiver = visitExpr(expr.getExpr());

    if (receiver instanceof IntLiteralNode intLiteralNode) {
      var durationUnit = VmDuration.toUnit(propertyName);
      if (durationUnit != null) {
        //noinspection ConstantConditions
        return new ConstantValueNode(
            sourceSection, new VmDuration(intLiteralNode.executeInt(null), durationUnit));
      }
      var dataSizeUnit = VmDataSize.toUnit(propertyName);
      if (dataSizeUnit != null) {
        //noinspection ConstantConditions
        return new ConstantValueNode(
            sourceSection, new VmDataSize(intLiteralNode.executeInt(null), dataSizeUnit));
      }
    }

    if (receiver instanceof FloatLiteralNode floatLiteralNode) {
      var durationUnit = VmDuration.toUnit(propertyName);
      if (durationUnit != null) {
        //noinspection ConstantConditions
        return new ConstantValueNode(
            sourceSection, new VmDuration(floatLiteralNode.executeFloat(null), durationUnit));
      }
      var dataSizeUnit = VmDataSize.toUnit(propertyName);
      if (dataSizeUnit != null) {
        //noinspection ConstantConditions
        return new ConstantValueNode(
            sourceSection, new VmDataSize(floatLiteralNode.executeFloat(null), dataSizeUnit));
      }
    }

    var needsConst = needsConst(receiver);
    if (expr.isNullable()) {
      return new NullPropagatingOperationNode(
          sourceSection,
          ReadPropertyNodeGen.create(
              sourceSection,
              propertyName,
              needsConst,
              PropagateNullReceiverNodeGen.create(unavailableSourceSection(), receiver)));
    }

    return ReadPropertyNodeGen.create(sourceSection, propertyName, needsConst, receiver);
  }

  private ExpressionNode doVisitMethodAccessExpr(QualifiedAccessExpr expr, ArgumentList argList) {
    var sourceSection = createSourceSection(expr);
    var functionName = toIdentifier(expr.getIdentifier().getValue());
    var typeArgs = doVisitMethodTypeArguments(expr.getTypeArgumentList());
    var receiver = visitExpr(expr.getExpr());
    var needsConst = needsConst(receiver);
    var argInfo = visitArgumentList(argList);
    var currentScope = symbolTable.getCurrentScope();

    if (expr.isNullable()) {
      //noinspection ConstantConditions
      return new NullPropagatingOperationNode(
          sourceSection,
          InvokeMethodVirtualNodeGen.create(
              sourceSection,
              functionName,
              typeArgs,
              argInfo.arguments,
              MemberLookupMode.EXPLICIT_RECEIVER,
              needsConst,
              argInfo.methodSlot,
              currentScope.getQualifiedName(),
              PropagateNullReceiverNodeGen.create(unavailableSourceSection(), receiver),
              GetClassNodeGen.create(null)));
    }

    //noinspection ConstantConditions
    return InvokeMethodVirtualNodeGen.create(
        sourceSection,
        functionName,
        typeArgs,
        argInfo.arguments,
        MemberLookupMode.EXPLICIT_RECEIVER,
        needsConst,
        argInfo.methodSlot,
        currentScope.getQualifiedName(),
        receiver,
        GetClassNodeGen.create(null));
  }

  private void addConstantEntries(
      EconomicMap<Object, ObjectMember> members,
      List<ExpressionNode> keyNodes,
      List<ObjectMember> values) {

    for (var i = 0; i < keyNodes.size(); i++) {
      var key = ((ConstantNode) keyNodes.get(i)).getValue();
      var value = values.get(i);
      var previousValue = EconomicMaps.put(members, key, value);
      if (previousValue != null) {
        CompilerDirectives.transferToInterpreter();
        throw exceptionBuilder()
            .evalError("duplicateDefinition", new ProgramValue("", key))
            .withSourceSection(value.getHeaderSection())
            .build();
      }
    }
  }

  private int doVisitModifiers(
      List<? extends Modifier> modifiers, int validModifiers, String errorMessage) {

    var result = VmModifier.NONE;
    for (var ctx : modifiers) {
      int modifier = visitModifier(ctx);
      if ((modifier & validModifiers) == 0) {
        throw exceptionBuilder()
            .evalError(errorMessage, ctx.getValue().name().toLowerCase(Locale.ROOT))
            .withSourceSection(createSourceSection(ctx))
            .build();
      }
      result += modifier;
    }

    // flag modifier combinations that are never valid right away

    if (VmModifier.isExternal(result) && !ModuleKeys.isStdLibModule(moduleKey)) {
      throw exceptionBuilder()
          .evalError("cannotDefineExternalMember")
          .withSourceSection(createSourceSection(modifiers, ModifierValue.EXTERNAL))
          .build();
    }

    if (VmModifier.isLocal(result) && VmModifier.isHidden(result)) {
      throw exceptionBuilder()
          .evalError("redundantHiddenModifier")
          .withSourceSection(createSourceSection(modifiers, ModifierValue.HIDDEN))
          .build();
    }

    if (VmModifier.isLocal(result) && VmModifier.isFixed(result)) {
      throw exceptionBuilder()
          .evalError("redundantFixedModifier")
          .withSourceSection(createSourceSection(modifiers, ModifierValue.FIXED))
          .build();
    }

    if (VmModifier.isAbstract(result) && VmModifier.isOpen(result)) {
      throw exceptionBuilder()
          .evalError("redundantOpenModifier")
          .withSourceSection(createSourceSection(modifiers, ModifierValue.OPEN))
          .build();
    }

    return result;
  }

  private UnresolvedTypeNode[] doVisitParameterTypes(ObjectBody body) {
    return doVisitParameterTypes(body.getParameters(), "object bodies").first;
  }

  private Pair<UnresolvedTypeNode[], Boolean> doVisitParameterTypes(ParameterList paramList) {
    return doVisitParameterTypes(paramList.getParameters(), null);
  }

  private Pair<UnresolvedTypeNode[], Boolean> doVisitParameterTypes(
      List<org.pkl.parser.syntax.Parameter> params, @Nullable String forbidVarArgContext) {
    var typeNodes = new UnresolvedTypeNode[params.size()];
    var isVarArgs = false;
    for (int i = 0; i < typeNodes.length; i++) {
      var param = params.get(i);
      if (param.isVarArg()) {
        if (forbidVarArgContext != null) {
          throw exceptionBuilder()
              .evalError("varargsNotAllowed", forbidVarArgContext)
              .withSourceSection(createSourceSection(param))
              .build();
        }
        if (i != typeNodes.length - 1) {
          throw exceptionBuilder()
              .evalError("varargsOnlyAllowedForLastParameter")
              .withSourceSection(createSourceSection(param))
              .build();
        }
        isVarArgs = true;
      }
      if (param instanceof TypedIdentifier typedIdentifier) {
        typeNodes[i] = visitTypeAnnotation(typedIdentifier.getTypeAnnotation());
      } else {
        typeNodes[i] = null;
      }
    }
    return Pair.of(typeNodes, isVarArgs);
  }

  // TODO: use Set<String> and checkDuplicateMember() to find duplicates between local and non-local
  //       properties
  private void addProperty(EconomicMap<Object, ObjectMember> objectMembers, ObjectMember property) {
    if (EconomicMaps.put(objectMembers, property.getName(), property) != null) {
      throw exceptionBuilder()
          .evalError("duplicateDefinition", property.getName())
          .withSourceSection(property.getHeaderSection())
          .build();
    }
  }

  private ObjectMember doVisitObjectEntryBody(
      SourceSection sourceSection,
      ExpressionNode keyNode,
      @Nullable Expr valueCtx,
      @Nullable List<? extends ObjectBody> objectBodyCtxs) {
    var outerScope = symbolTable.getCurrentScope();
    var isForGeneratorScope = outerScope.isForGeneratorScope();
    return symbolTable.enterEntryOrElement(
        keyNode,
        scope -> {
          var modifier = VmModifier.ENTRY;
          var member =
              new ObjectMember(
                  sourceSection,
                  keyNode.getSourceSection(),
                  modifier,
                  null,
                  scope.getQualifiedName());
          if (valueCtx != null) { // ["key"] = value
            var valueNode = visitExpr(valueCtx);
            if (valueNode instanceof ConstantNode constantNode) {
              member.initConstantValue(constantNode);
            } else {
              if (isForGeneratorScope) {
                valueNode =
                    new RestoreForBindingsNode(
                        valueNode, scope.getParameterSlots(), scope.getForGeneratorSlots());
              }
              member.initMemberNode(
                  ElementOrEntryNodeGen.create(
                      language, scope.buildFrameDescriptor(), member, valueNode));
            }
          } else { // ["key"] { ... }
            assert objectBodyCtxs != null;
            var objectBody =
                doVisitObjectBody(
                    objectBodyCtxs,
                    ReadSuperEntryNodeGen.create(
                        unavailableSourceSection(), new GetMemberKeyNode()));
            if (isForGeneratorScope) {
              objectBody =
                  new RestoreForBindingsNode(
                      objectBody, scope.getParameterSlots(), scope.getForGeneratorSlots());
            }
            member.initMemberNode(
                ElementOrEntryNodeGen.create(
                    language, scope.buildFrameDescriptor(), member, objectBody));
          }

          return member;
        });
  }

  private boolean needsConst(ExpressionNode receiver) {
    var scope = symbolTable.getCurrentScope();
    var constLevel = scope.getConstLevel();
    var needsConst = false;
    if (receiver instanceof OuterNode) {
      var outerScope = getParentLexicalScope();
      if (outerScope != null) {
        needsConst =
            switch (constLevel) {
              case MODULE -> outerScope.isModuleScope();
              case ALL -> outerScope.getConstLevel() != ConstLevel.ALL;
              case NONE -> false;
            };
      }
    } else if (receiver instanceof GetModuleNode) {
      needsConst = constLevel != ConstLevel.NONE;
    } else if (receiver instanceof ThisNode) {
      var constDepth = scope.getConstDepth();
      needsConst = constLevel == ConstLevel.ALL && constDepth == -1;
    }
    return needsConst;
  }

  private FrameSlotVariable[] getSlotVariables(
      List<org.pkl.parser.syntax.Parameter> params, FrameDescriptorBuilder frameDescriptorBuilder) {
    var slotVariables = new FrameSlotVariable[params.size()];
    for (var i = 0; i < params.size(); i++) {
      var param = params.get(i);
      org.pkl.core.runtime.Identifier identifier;
      if (param instanceof TypedIdentifier typedIdentifier) {
        identifier = toIdentifier(typedIdentifier.getIdentifier().getValue());
      } else {
        identifier = org.pkl.core.runtime.Identifier.ILLEGAL;
      }
      slotVariables[i] =
          frameDescriptorBuilder.addSlot(FrameSlotKind.Illegal, identifier, null, false);
    }
    return slotVariables;
  }

  private FrameSlotVariable[] getTypeSlotVariables(
      List<org.pkl.parser.syntax.TypeParameter> typeParams,
      FrameDescriptorBuilder frameDescriptorBuilder) {
    var slotVariables = new FrameSlotVariable[typeParams.size()];
    for (var i = 0; i < typeParams.size(); i++) {
      var param = typeParams.get(i);
      slotVariables[i] =
          frameDescriptorBuilder.addSlot(
              FrameSlotKind.Object, toIdentifier(param.getIdentifier().getValue()), null, true);
    }
    return slotVariables;
  }

  private record FrameBindings(
      FrameDescriptorBuilder builder,
      FrameSlotVariable[] bindings,
      FrameSlotVariable[] typeBindings) {}

  private FrameBindings createFrameDescriptorBuilderAndSlotVariables(
      ParameterList params, @Nullable TypeParameterList typeParamList) {
    List<org.pkl.parser.syntax.TypeParameter> typeParams =
        typeParamList != null ? typeParamList.getParameters() : List.of();
    var builder = new FrameDescriptorBuilder(params.getParameters().size() + typeParams.size());
    // NB: param slots are allocated before type param slots intentionally
    // despite type args coming before args in FunctionNode calls
    // this is because many places assume that param index == slot
    // if desired, we could change this in the future since it's just the internal frame layout
    var paramSlots = getSlotVariables(params.getParameters(), builder);
    var typeParamSlots = getTypeSlotVariables(typeParams, builder);
    return new FrameBindings(builder, paramSlots, typeParamSlots);
  }

  private @Nullable FrameBindings createFrameDescriptorBuilderAndSlotVariables(ObjectBody body) {
    if (body.getParameters().isEmpty()) return null;

    var builder = new FrameDescriptorBuilder(body.getParameters().size());
    return new FrameBindings(
        builder, getSlotVariables(body.getParameters(), builder), new FrameSlotVariable[0]);
  }

  private void checkNotInsideForGenerator(Node ctx, String errorMessageKey) {
    if (!symbolTable.getCurrentScope().isForGeneratorScope()) {
      return;
    }
    var forExprCtx = ctx.parent();
    while (forExprCtx != null && forExprCtx.getClass() != ForGenerator.class) {
      forExprCtx = forExprCtx.parent();
    }
    assert forExprCtx != null;
    throw exceptionBuilder()
        .evalError(errorMessageKey)
        .withSourceSection(createSourceSection(((ForGenerator) forExprCtx).forSpan()))
        .build();
  }

  private void checkDuplicateMember(
      org.pkl.core.runtime.Identifier memberName,
      SourceSection headerSection,
      // use Set<String> rather than Set<Identifier>
      // to detect conflicts between local and non-local identifiers
      Set<String> visited) {

    if (!visited.add(memberName.toString())) {
      throw exceptionBuilder()
          .evalError("duplicateDefinition", memberName)
          .withSourceSection(headerSection)
          .build();
    }
  }

  protected VmExceptionBuilder exceptionBuilder() {
    return new VmExceptionBuilder()
        .withMemberName(symbolTable.getCurrentScope().getQualifiedName());
  }

  private @Nullable Scope getParentLexicalScope() {
    var parent = symbolTable.getCurrentScope().getLexicalScope().getParent();
    if (parent != null) return parent.getLexicalScope();
    return null;
  }

  private org.pkl.core.runtime.Identifier toIdentifier(String text) {
    return org.pkl.core.runtime.Identifier.get(text);
  }

  private URI resolveImport(String importUri, StringConstant ctx) {
    URI parsedUri;
    try {
      parsedUri = IoUtils.toUri(importUri);
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", importUri)
          .withHint(e.getReason())
          .withSourceSection(createSourceSection(ctx))
          .build();
    }
    URI resolvedUri;
    var context = VmContext.get(null);
    try {
      resolvedUri = IoUtils.resolve(context.getSecurityManager(), moduleKey, parsedUri);
    } catch (FileNotFoundException e) {

      var exceptionBuilder =
          exceptionBuilder()
              .evalError("cannotFindModule", importUri)
              .withSourceSection(createSourceSection(ctx));
      var path = parsedUri.getPath();
      if (path != null && path.contains("\\")) {
        exceptionBuilder.withHint(
            "To resolve modules in nested directories, use `/` as the directory separator.");
      }
      throw exceptionBuilder.build();
    } catch (URISyntaxException e) {
      throw exceptionBuilder()
          .evalError("invalidModuleUri", importUri)
          .withHint(e.getReason())
          .withSourceSection(createSourceSection(ctx))
          .build();
    } catch (IOException e) {
      throw exceptionBuilder()
          .evalError("ioErrorLoadingModule", importUri)
          .withCause(e)
          .withSourceSection(createSourceSection(ctx))
          .build();
    } catch (SecurityManagerException | PackageLoadError e) {
      throw exceptionBuilder().withSourceSection(createSourceSection(ctx)).withCause(e).build();
    } catch (VmException e) {
      throw exceptionBuilder()
          .evalError(e.getMessage(), e.getMessageArguments())
          .withCause(e.getCause())
          .withHintBuilder(e.getHintBuilder())
          .withSourceSection(createSourceSection(ctx))
          .build();
    } catch (ExternalReaderProcessException e) {
      throw exceptionBuilder()
          .evalError("externalReaderFailure")
          .withCause(e.getCause())
          .withSourceSection(createSourceSection(ctx))
          .build();
    }

    if (!resolvedUri.isAbsolute()) {
      throw exceptionBuilder()
          .evalError("cannotHaveRelativeImport", moduleKey.getUri())
          .withSourceSection(createSourceSection(ctx))
          .build();
    }
    return resolvedUri;
  }

  private ConstLevel getConstLevel(int modifiers) {
    if (VmModifier.isConst(modifiers)) return ConstLevel.ALL;
    return symbolTable.getCurrentScope().getConstLevel();
  }

  private VmException missingLocalPropertyValue(TypeAnnotation typeAnn) {
    var stop = typeAnn.span().stopIndex();
    return exceptionBuilder()
        .evalError("missingLocalPropertyValue")
        .withSourceSection(source.createSection(stop + 1, 0))
        .build();
  }

  private static SourceSection unavailableSourceSection() {
    return VmUtils.unavailableSourceSection();
  }

  private void registerModuleScopeNames(Module mod, ObjectMember[] importMembers) {
    var scope = symbolTable.getCurrentScope();

    for (var imp : importMembers) {
      scope.addProperty(imp.getName(), imp.getModifiers());
    }

    for (var clazz : mod.getClasses()) {
      var isLocal = hasLocalModifier(clazz.getModifiers());
      scope.addProperty(
          org.pkl.core.runtime.Identifier.property(clazz.getName().getValue(), isLocal),
          isLocal ? VmModifier.LOCAL : VmModifier.NONE);
    }

    for (var typealias : mod.getTypeAliases()) {
      var isLocal = hasLocalModifier(typealias.getModifiers());
      scope.addProperty(
          org.pkl.core.runtime.Identifier.property(typealias.getName().getValue(), isLocal),
          isLocal ? VmModifier.LOCAL : VmModifier.NONE);
    }

    for (var prop : mod.getProperties()) {
      var isLocal = hasLocalModifier(prop.getModifiers());
      scope.addProperty(
          org.pkl.core.runtime.Identifier.property(prop.getName().getValue(), isLocal),
          isLocal ? VmModifier.LOCAL : VmModifier.NONE);
    }

    for (var method : mod.getMethods()) {
      var isLocal = hasLocalModifier(method.getModifiers());
      scope.addMethod(
          org.pkl.core.runtime.Identifier.method(method.getName().getValue(), isLocal),
          isLocal ? VmModifier.LOCAL : VmModifier.NONE);
    }
  }

  private static boolean hasLocalModifier(List<Modifier> modifiers) {
    for (var m : modifiers) {
      if (m.getValue() == ModifierValue.LOCAL) return true;
    }
    return false;
  }

  public record ArgInfo(ExpressionNode[] arguments, int methodSlot) {}

  private record ConstructorInfo(
      ExpressionNode[] arguments, boolean isAllConstants, boolean containsSpread) {}

  private record ForGeneratorHeader(
      @Nullable UnresolvedTypeNode unresolvedKeyTypeNode,
      @Nullable UnresolvedTypeNode unresolvedValueTypeNode,
      ExpressionNode iterableNode) {}
}
