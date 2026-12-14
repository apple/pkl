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
package org.pkl.core.runtime;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.TruffleSafepoint;
import com.oracle.truffle.api.TruffleStackTrace;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.frame.*;
import com.oracle.truffle.api.nodes.*;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.jspecify.annotations.Nullable;
import org.organicdesign.fp.collections.ImMap;
import org.pkl.core.FileOutput;
import org.pkl.core.PClassInfo;
import org.pkl.core.PObject;
import org.pkl.core.SecurityManager;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.StackFrame;
import org.pkl.core.StackFrameTransformer;
import org.pkl.core.ast.ConstantNode;
import org.pkl.core.ast.ExpressionNode;
import org.pkl.core.ast.SimpleRootNode;
import org.pkl.core.ast.VmModifier;
import org.pkl.core.ast.builder.AstBuilder;
import org.pkl.core.ast.expression.primary.CustomThisNode;
import org.pkl.core.ast.expression.primary.ThisNode;
import org.pkl.core.ast.member.*;
import org.pkl.core.ast.type.TypeNode;
import org.pkl.core.ast.type.TypeParameterNode;
import org.pkl.core.ast.type.UnresolvedTypeNode;
import org.pkl.core.module.ModuleKey;
import org.pkl.core.module.ModuleKeys;
import org.pkl.core.module.ResolvedModuleKey;
import org.pkl.core.runtime.VmObjectCursor.CursorOption;
import org.pkl.core.util.EconomicMaps;
import org.pkl.core.util.Pair;
import org.pkl.parser.Parser;
import org.pkl.parser.ParserError;
import org.pkl.parser.syntax.Expr;
import org.pkl.parser.syntax.ImportClause;
import org.pkl.parser.syntax.ModuleDecl;

public final class VmUtils {
  /** See {@link VmUtils#shouldRunTypeCheck(VirtualFrame)}. */
  public static final Object SKIP_TYPECHECK_MARKER = new Object();

  public static final String REPL_TEXT = "repl:text";

  public static final URI REPL_TEXT_URI = URI.create(REPL_TEXT);

  public static final Object CUSTOM_THIS_FRAME_SLOT_ID =
      new Object() {
        @Override
        public String toString() {
          return "customThisSlot";
        }
      };

  public static final int REGEX_FLAGS = Pattern.UNICODE_CHARACTER_CLASS | Pattern.UNICODE_CASE;

  // must be a singleton because stdlib modules are singletons; otherwise we get "invalid sharing of
  // AST Nodes"
  private static final Engine PKL_ENGINE = makePklEngine();

  @SuppressWarnings("MagicConstant")
  private static final Pattern DOC_COMMENT_LINE_START =
      Pattern.compile("(?:^|\n|\r\n?)[ \t\f]*///[ \t\f]?", REGEX_FLAGS);

  private static final SourceSection UNAVAILABLE_SOURCE_SECTION =
      Source.newBuilder("pkl", "", "unavailable")
          .mimeType(VmLanguage.MIME_TYPE)
          .uri(URI.create("source:unavailable"))
          .cached(false)
          .build()
          .createUnavailableSection();

  private static final DecimalFormatSymbols ROOT_DECIMAL_FORMAT_SYMBOLS =
      DecimalFormatSymbols.getInstance(Locale.ROOT);

  public static final String EXPRESSION_PREAMBLE = "`THE REPL TEXT EXPR` = ";

  private static final Parser parser = new Parser();

  private VmUtils() {}

  public static Engine getEngine() {
    return PKL_ENGINE;
  }

  private static Engine makePklEngine() {
    return Engine.newBuilder("pkl").option("engine.WarnInterpreterOnly", "false").build();
  }

  static VmTyped createEmptyModule() {
    return new VmTyped(createEmptyMaterializedFrame(), null, EconomicMaps.create());
  }

  @TruffleBoundary
  public static MaterializedFrame createEmptyMaterializedFrame() {
    return Truffle.getRuntime().createMaterializedFrame(new @Nullable Object[] {null, null});
  }

  public static Context createContext(Runnable initializer) {
    var context = Context.newBuilder("pkl").engine(PKL_ENGINE).build();
    context.initialize("pkl");
    context.enter();
    try {
      initializer.run();
    } finally {
      context.leave();
    }
    return context;
  }

  public static int countLeadingWhitespace(String str) {
    var idx = 0;
    while (idx < str.length() && Character.isWhitespace(str.charAt(idx))) {
      idx += 1;
    }
    return idx;
  }

  public static String indent(String text, String indent) {
    return text.lines().map(line -> indent + line).collect(Collectors.joining("\n"));
  }

  /** Returns the receiver of the message that was dispatched to the currently executing code. */
  public static @Nullable Object getReceiverOrNull(Frame frame) {
    return frame.getArguments()[0];
  }

  /** Returns the receiver of the message that was dispatched to the currently executing code. */
  public static Object getReceiver(Frame frame) {
    var result = getReceiverOrNull(frame);
    assert result != null;
    return result;
  }

  public static VmObjectLike getObjectReceiver(Frame frame) {
    return (VmObjectLike) getReceiver(frame);
  }

  public static VmObjectLike getObjectReceiver(VirtualFrame frame, int levelsUp) {
    return (VmObjectLike) getReceiver(frame, levelsUp);
  }

  public static VmTyped getTypedObjectReceiver(Frame frame) {
    return (VmTyped) getReceiver(frame);
  }

  /** Returns the type arguments of the currently executing code. */
  public static @Nullable VmTypeArgument getTypeArgumentOrNull(Frame frame, int slot) {
    if (slot < 0) return null;
    return (VmTypeArgument) frame.getObject(slot);
  }

  public static @Nullable VmTypeArgument getTypeArgumentOrNull(
      Frame frame, int slot, int levelsUp) {
    if (slot < 0) return null;
    if (levelsUp == 0) {
      return getTypeArgumentOrNull(frame, slot);
    }
    return getTypeArgumentOrNull(getEnclosingFrame(getOwner(frame), levelsUp), slot);
  }

  /** Returns the owner of the currently executing code. */
  public static @Nullable VmObjectLike getOwnerOrNull(Frame frame) {
    return (VmObjectLike) frame.getArguments()[1];
  }

  /** Returns the owner of the currently executing code. */
  public static VmObjectLike getOwner(Frame frame) {
    var result = getOwnerOrNull(frame);
    assert result != null;
    return result;
  }

  public static VmObjectLike getOwner(VirtualFrame frame, int levelsUp) {
    var owner = getOwner(frame);
    if (levelsUp == 0 && !owner.isParseTimeInvisibleScope()) {
      return owner;
    }
    return getOwner(getEnclosingFrame(owner, levelsUp));
  }

  public static Object getReceiver(VirtualFrame frame, int levelsUp) {
    var owner = getOwner(frame);
    if (levelsUp == 0 && !owner.isParseTimeInvisibleScope()) {
      return getReceiver(frame);
    }
    return getReceiver(getEnclosingFrame(owner, levelsUp));
  }

  public static MaterializedFrame getEnclosingFrame(VmObjectLike owner, int levelsUp) {
    assert !(levelsUp == 0 && !owner.isParseTimeInvisibleScope())
        : "Must check for levelsUp == 0 && owner.isParseTimeInvisibleScope() before calling this method";
    var isInvisibleScope = owner.isParseTimeInvisibleScope();
    var enclosingFrame = owner.getEnclosingFrame();
    var remainingLevels = isInvisibleScope ? levelsUp : levelsUp - 1;
    return doGetFrame(enclosingFrame, remainingLevels);
  }

  private static MaterializedFrame doGetFrame(MaterializedFrame frame, int levelsUp) {
    frame = skipInvisibleScopes(frame);
    if (levelsUp == 0) {
      return frame;
    }
    var owner = getOwner(frame);
    for (var i = 0; i < levelsUp; i++) {
      frame = owner.getEnclosingFrame();
      owner = getOwner(frame);
      if (owner.isParseTimeInvisibleScope()) {
        i--;
      }
    }
    return frame;
  }

  private static MaterializedFrame skipInvisibleScopes(MaterializedFrame frame) {
    var owner = getOwner(frame);
    while (owner.isParseTimeInvisibleScope()) {
      frame = owner.getEnclosingFrame();
      owner = getOwner(frame);
    }
    return frame;
  }

  /** Returns a `ObjectMember`'s key while executing the corresponding `MemberNode`. */
  public static Object getMemberKey(Frame frame) {
    return frame.getArguments()[2];
  }

  public static ModuleInfo getModuleInfo(VmObjectLike composite) {
    assert composite.isModuleObject();
    return (ModuleInfo) composite.getExtraStorage();
  }

  public static String readTextProperty(VmObjectLike receiver) {
    return (String) VmUtils.readMember(receiver, Identifier.TEXT);
  }

  public static String readTextProperty(Object receiver) {
    assert receiver instanceof VmObjectLike;
    return (String) VmUtils.readMember((VmObjectLike) receiver, Identifier.TEXT);
  }

  public static VmBytes readBytesProperty(VmObjectLike receiver) {
    return (VmBytes) VmUtils.readMember(receiver, Identifier.BYTES);
  }

  public static VmTyped readModuleOutput(VmTyped module) {
    var value = VmUtils.readMember(module, Identifier.OUTPUT);
    if (value instanceof VmTyped typedOutput
        && typedOutput.getVmClass().getPClassInfo() == PClassInfo.ModuleOutput) {
      return typedOutput;
    }

    var moduleUri = module.getModuleInfo().getModuleKey().getUri();
    var builder =
        new VmExceptionBuilder()
            .evalError(
                "invalidModuleOutput",
                "output",
                PClassInfo.ModuleOutput.getDisplayName(),
                VmUtils.getClass(value).getPClassInfo().getDisplayName(),
                moduleUri);
    var outputMember = module.getMember(Identifier.OUTPUT);
    assert outputMember != null;
    var uriOfValueMember = outputMember.getSourceSection().getSource().getURI();
    // If `output` was explicitly re-assigned, show that in the stack trace.
    if (!uriOfValueMember.equals(PClassInfo.pklBaseUri)) {
      builder.withSourceSection(outputMember.getBodySection()).withMemberName("output");
    }
    throw builder.build();
  }

  public static Map<String, FileOutput> readFilesProperty(
      VmObjectLike receiver,
      Function<VmTyped, FileOutput> fileOutputFactory,
      IndirectCallNode callNode) {
    var filesOrNull = VmUtils.readMember(receiver, Identifier.FILES, callNode);
    if (filesOrNull instanceof VmNull) {
      return Map.of();
    }
    var files = (VmMapping) filesOrNull;
    var result = new LinkedHashMap<String, FileOutput>();
    for (var cursor = files.members(CursorOption.ALL_VALUES); cursor.advance(); ) {
      var key = cursor.key();
      var member = cursor.member();
      assert member.isEntry();
      var value = (VmTyped) cursor.value(callNode);
      result.put((String) key, fileOutputFactory.apply(value));
    }
    return result;
  }

  public static Object readMember(VmObjectLike receiver, Object memberKey) {
    var result = readMemberOrNull(receiver, memberKey);
    if (result != null) return result;

    CompilerDirectives.transferToInterpreter();
    throw new VmExceptionBuilder().cannotFindMember(receiver, memberKey).build();
  }

  public static @Nullable Object readMemberOrNull(
      VmObjectLike receiver, Object memberKey, boolean checkType) {
    return readMemberOrNull(receiver, memberKey, checkType, IndirectCallNode.getUncached());
  }

  public static @Nullable Object readMemberOrNull(
      VmObjectLike receiver, Object memberKey, IndirectCallNode callNode) {
    return readMemberOrNull(receiver, memberKey, true, callNode);
  }

  public static @Nullable Object readMemberOrNull(VmObjectLike receiver, Object memberKey) {
    var cachedValue = receiver.getCachedValue(memberKey);
    if (cachedValue != null) {
      return cachedValue;
    }
    return readMemberOrNull(receiver, memberKey, true, IndirectCallNode.getUncached());
  }

  /**
   * Before calling this method, always try `VmObject.getCachedValue()`. (This method writes to the
   * cache, but doesn't read from it.)
   */
  public static Object doReadMember(
      VmObjectLike receiver, VmObjectLike owner, Object memberKey, ObjectMember member) {
    return doReadMember(receiver, owner, memberKey, member, true, IndirectCallNode.getUncached());
  }

  public static Object readMember(
      VmObjectLike receiver, Object memberKey, IndirectCallNode callNode) {
    var result = readMemberOrNull(receiver, memberKey, true, callNode);
    if (result != null) return result;
    CompilerDirectives.transferToInterpreter();

    throw new VmExceptionBuilder()
        .cannotFindMember(receiver, memberKey)
        .withLocation(callNode)
        .build();
  }

  public static @Nullable Object readMemberOrNull(
      VmObjectLike receiver, Object memberKey, boolean checkType, IndirectCallNode callNode) {
    assert (!(memberKey instanceof Identifier identifier) || !identifier.isLocalProp())
        : "Must use ReadLocalPropertyNode for local properties.";

    var cachedValue = receiver.getCachedValue(memberKey);
    if (cachedValue != null) return cachedValue;

    for (var owner = receiver; owner != null; owner = owner.getParent()) {
      var member = owner.getMember(memberKey);
      if (member == null) continue;
      return doReadMember(receiver, owner, memberKey, member, checkType, callNode);
    }

    return null;
  }

  /**
   * Whether {@code node} is being re-evaluated so that a value tracker can observe it, in which
   * case it must not serve its result from a cache.
   *
   * <p>Only call this after a cache hit: there is no need to ask on a miss.
   */
  public static boolean isReevaluating(Node node) {
    return VmLanguage.get(node).localContext.get().isReevaluating(node.getSourceSection());
  }

  /**
   * Like {@link #readMemberOrNull(VmObjectLike, Object, boolean, IndirectCallNode)}, but for a read
   * performed by {@code node}: a cached value is ignored (and the cache left untouched) if {@code
   * node} is being re-evaluated for value tracking.
   */
  public static @Nullable Object readMemberOrNull(
      Node node,
      VmObjectLike receiver,
      Object memberKey,
      boolean checkType,
      IndirectCallNode callNode) {
    var cachedValue = receiver.getCachedValue(memberKey);
    if (cachedValue == null) {
      return readMemberOrNull(receiver, memberKey, checkType, callNode);
    }
    return isReevaluating(node)
        ? readMemberOrNullUncached(receiver, memberKey, checkType, callNode)
        : cachedValue;
  }

  /**
   * Reads the local, non-constant {@code property}, which is defined in {@code owner}, of {@code
   * receiver} on behalf of {@code node}. The value is cached, unless {@code node} is being
   * re-evaluated for value tracking (in which case it is computed again and the cache is left
   * untouched).
   */
  public static Object readLocalMember(
      Node node,
      VmObjectLike receiver,
      VmObjectLike owner,
      ObjectMember property,
      DirectCallNode callNode) {
    var result = receiver.getCachedValue(property);
    if (result == null) {
      result = callNode.call(receiver, owner, property.getName());
      receiver.setCachedValue(property, result);
      return result;
    }
    return isReevaluating(node) ? callNode.call(receiver, owner, property.getName()) : result;
  }

  /**
   * Like {@link #readMemberOrNull(VmObjectLike, Object, boolean, IndirectCallNode)}, but executes
   * the member's body even if its value is cached, and leaves the cache untouched. Used to
   * re-evaluate a member so that its sub-expressions can be observed.
   */
  public static @Nullable Object readMemberOrNullUncached(
      VmObjectLike receiver, Object memberKey, boolean checkType, IndirectCallNode callNode) {
    for (var owner = receiver; owner != null; owner = owner.getParent()) {
      var member = owner.getMember(memberKey);
      if (member == null) continue;
      if (member.getConstantValue() != null || (member.isConst() && owner != receiver)) {
        // nothing to observe, or a value that is shared with the prototype
        return doReadMember(receiver, owner, memberKey, member, checkType, callNode);
      }
      var callTarget = member.getCallTarget();
      return checkType
          ? callNode.call(callTarget, receiver, owner, memberKey)
          : callNode.call(callTarget, receiver, owner, memberKey, VmUtils.SKIP_TYPECHECK_MARKER);
    }
    return null;
  }

  /**
   * Before calling this method, always try `VmObject.getCachedValue()`. (This method writes to the
   * cache, but doesn't read from it. When {@code checkType} is {@code false}, the computed value is
   * not cached because it might not have been type checked.)
   */
  public static Object doReadMember(
      VmObjectLike receiver,
      VmObjectLike owner,
      Object memberKey,
      ObjectMember member,
      boolean checkType,
      IndirectCallNode callNode) {

    final var constantValue = member.getConstantValue();

    // const members only need to be executed once on the prototype, and its cached value
    // can be re-used for all children in the amends chain.
    if (member.isConst() && owner != receiver) {
      assert member.isProp();
      // `const` properties can possibly be declared on non-prototypes, but they must be also
      // declared `local`; and that code path goes through `Read*LocalPropertyNode`.
      // thus, this assertion is correct here.
      assert owner.isPrototype();
      var cachedValue = owner.getCachedValue(memberKey);
      if (cachedValue != null) {
        receiver.setCachedValue(memberKey, cachedValue);
        return cachedValue;
      }
      var result = doReadMember(owner, owner, memberKey, member, checkType, callNode);
      if (checkType) {
        receiver.setCachedValue(memberKey, result);
      }
      return result;
    }

    if (constantValue != null) {
      var result = constantValue;
      // for a property, Listing element, or Mapping value, do a type check
      if (member.isProp()) {
        var property = receiver.getVmClass().getProperty(member.getName());
        if (property != null && property.getTypeNode() != null) {
          var callTarget = property.getTypeNode().getCallTarget();
          try {
            if (checkType) {
              result = callNode.call(callTarget, receiver, property.getOwner(), constantValue);
            } else {
              result =
                  callNode.call(
                      callTarget,
                      receiver,
                      property.getOwner(),
                      constantValue,
                      VmUtils.SKIP_TYPECHECK_MARKER);
            }
          } catch (VmException e) {
            CompilerDirectives.transferToInterpreter();
            insertStackFrame(member, callTarget, e);
            throw e;
          }
        }
      } else if (receiver instanceof VmListingOrMapping listingOrMapping
          && owner instanceof VmListingOrMapping) {
        // `owner instanceof VmListingOrMapping` guards against
        // PropertiesRenderer amending VmDynamic with VmListing (hack?)
        result = listingOrMapping.executeTypeCasts(constantValue, owner, callNode, member);
      }

      if (checkType) {
        receiver.setCachedValue(memberKey, result);
      }
      return result;
    }

    var callTarget = member.getCallTarget();
    Object result;
    if (checkType) {
      result = callNode.call(callTarget, receiver, owner, memberKey);
      receiver.setCachedValue(memberKey, result);
    } else {
      result = callNode.call(callTarget, receiver, owner, memberKey, VmUtils.SKIP_TYPECHECK_MARKER);
    }
    return result;
  }

  /**
   * Copies the slots specified by {@code slotsToCopy} locals from {@code sourceFrame} into {@code
   * targetFrame}.
   */
  public static void copyLocals(
      VirtualFrame sourceFrame, VirtualFrame targetFrame, int[] slotsToCopy) {
    if (slotsToCopy.length == 0) return;
    var sourceDescriptor = sourceFrame.getFrameDescriptor();
    var targetDescriptor = targetFrame.getFrameDescriptor();
    for (var slot : slotsToCopy) {
      // If, for a particular call site of this method,
      // slot kinds of `sourceDescriptor` will reach a steady state,
      // then slot kinds of `targetDescriptor` will too.
      var slotKind = sourceDescriptor.getSlotKind(slot);
      switch (slotKind) {
        case Boolean -> {
          targetDescriptor.setSlotKind(slot, FrameSlotKind.Boolean);
          targetFrame.setBoolean(slot, sourceFrame.getBoolean(slot));
        }
        case Long -> {
          targetDescriptor.setSlotKind(slot, FrameSlotKind.Long);
          targetFrame.setLong(slot, sourceFrame.getLong(slot));
        }
        case Double -> {
          targetDescriptor.setSlotKind(slot, FrameSlotKind.Double);
          targetFrame.setDouble(slot, sourceFrame.getDouble(slot));
        }
        case Object -> {
          targetDescriptor.setSlotKind(slot, FrameSlotKind.Object);
          targetFrame.setObject(
              slot,
              sourceFrame instanceof MaterializedFrame
                  // Even though sourceDescriptor.getSlotKind is now Object,
                  // it may have been a primitive kind when `sourceFrame`'s local was written.
                  // Hence, we need to read the local with getValue() instead of getObject().
                  ? sourceFrame.getValue(slot)
                  : sourceFrame.getObject(slot));
        }
        default -> {
          CompilerDirectives.transferToInterpreter();
          throw new VmExceptionBuilder().bug("Unexpected FrameSlotKind: " + slotKind).build();
        }
      }
    }
  }

  // A failed property type check looks as follows in the stack trace:
  // x: Int(isPositive)
  // at ...
  // x = -10
  // at ...
  // However, if the value of `x` is a parse-time constant (as in `x = -10`),
  // there's no root node for it and hence no stack trace element.
  // In this case, insert a stack trace element to make the stack trace look the same
  // as in the non-constant case. (Parse-time constants are an internal optimization.)
  public static void insertStackFrame(
      ObjectMember member, CallTarget location, VmException exception) {
    var sourceSection = member.getBodySection();
    if (!sourceSection.isAvailable()) {
      sourceSection = member.getSourceSection();
    }
    if (sourceSection.isAvailable()) {
      exception
          .getInsertedStackFrames()
          .put(location, createStackFrame(sourceSection, member.getQualifiedName()));
    }
  }

  public static @Nullable ObjectMember findMember(VmObjectLike receiver, Object memberKey) {
    for (var owner = receiver; owner != null; owner = owner.getParent()) {
      var member = owner.getMember(memberKey);
      if (member != null) return member;
    }

    return null;
  }

  public static ExpressionNode createThisNode(
      SourceSection sourceSection, boolean isCustomThisScope) {
    return isCustomThisScope ? new CustomThisNode(sourceSection) : new ThisNode(sourceSection);
  }

  public static boolean isPcfRenderDirective(Object value) {
    return value instanceof VmTyped typed
        && typed.getVmClass().getPClassInfo() == PClassInfo.PcfRenderDirective;
  }

  @TruffleBoundary
  public static NodeInfo getNodeInfo(Node node) {
    var info = node.getClass().getAnnotation(NodeInfo.class);
    if (info != null) return info;
    throw new VmExceptionBuilder()
        .bug("Node class `%s` is missing a `@NodeInfo` annotation.", node.getClass().getName())
        .build();
  }

  // implements same behavior as AnyNodes#getClass
  @Idempotent
  public static VmClass getClass(Object value) {
    if (value instanceof VmValue vmValue) {
      return vmValue.getVmClass();
    }
    if (value instanceof String) {
      return BaseModule.getStringClass();
    }
    if (value instanceof Boolean) {
      return BaseModule.getBooleanClass();
    }
    if (value instanceof Long) {
      return BaseModule.getIntClass();
    }
    if (value instanceof Double) {
      return BaseModule.getFloatClass();
    }

    CompilerDirectives.transferToInterpreter();
    throw new VmExceptionBuilder().bug("Unknown Pkl data type `%s`.", value).build();
  }

  @SuppressWarnings("unused")
  public static String getConfigValue(TruffleLanguage.Env env, String name, String defaultValue) {
    var rawValue = env.getConfig().get(name);
    if (rawValue == null) return defaultValue;

    return rawValue.toString();
  }

  public static SourceSection unavailableSourceSection() {
    return UNAVAILABLE_SOURCE_SECTION;
  }

  @TruffleBoundary
  public static ImMap<Object, Object> put(ImMap<Object, Object> map, String key, Object value) {
    return map.assoc(key, value);
  }

  @TruffleBoundary
  public static StringBuilder createBuilder() {
    return new StringBuilder();
  }

  @TruffleBoundary
  public static void appendToBuilder(StringBuilder builder, String string) {
    builder.append(string);
  }

  @TruffleBoundary
  public static void appendToBuilder(StringBuilder builder, Object object) {
    builder.append(object);
  }

  @TruffleBoundary
  public static String builderToString(StringBuilder builder) {
    return builder.toString();
  }

  public static void checkPositive(long n) {
    if (n < 0) {
      CompilerDirectives.transferToInterpreter();
      throw new VmExceptionBuilder().evalError("expectedPositiveNumber", n).build();
    }
  }

  public static Source loadSource(ResolvedModuleKey resolvedKey) {
    try {
      var text = resolvedKey.loadSource();
      return createSource(resolvedKey.getOriginal(), text);
    } catch (IOException e) {
      throw new VmExceptionBuilder()
          .evalError("ioErrorLoadingModule", resolvedKey.getOriginal().getUri())
          .withCause(e)
          .build();
    }
  }

  public static Source createSource(ModuleKey moduleKey, String text) {
    return Source.newBuilder("pkl", text, moduleKey.getUri().toString())
        .mimeType(VmLanguage.MIME_TYPE)
        .uri(moduleKey.getUri())
        .cached(false)
        .build();
  }

  public static VmException toVmException(
      ParserError e, String text, URI moduleUri, String moduleName) {
    var source =
        Source.newBuilder("pkl", text, moduleName)
            .mimeType(VmLanguage.MIME_TYPE)
            .uri(moduleUri)
            .cached(false)
            .build();
    return toVmException(e, source, moduleName);
  }

  // wanted to keep Parser/ParserError API free from
  // Truffle classes (Source), hence put this method here
  public static VmException toVmException(ParserError e, Source source, String moduleName) {
    return new VmExceptionBuilder()
        .adhocEvalError(e.getMessage())
        .withSourceSection(source.createSection(e.span().charIndex(), e.span().length()))
        .withMemberName(moduleName)
        .build();
  }

  public static @Nullable String exportDocComment(SourceSection @Nullable [] docComment) {
    if (docComment == null) return null;

    var builder = new StringBuilder();
    for (var i = 0; i < docComment.length; i++) {
      if (i > 0) {
        builder.append("\n");
      }
      var matcher = DOC_COMMENT_LINE_START.matcher(docComment[i].getCharacters());
      var firstMatch = true;
      while (matcher.find()) {
        if (firstMatch) {
          matcher.appendReplacement(builder, "");
          firstMatch = false;
        } else {
          matcher.appendReplacement(builder, "\n");
        }
      }
      matcher.appendTail(builder);
    }
    return builder.toString();
  }

  public static List<PObject> exportAnnotations(List<VmTyped> annotations) {
    var result = new ArrayList<PObject>(annotations.size());
    exportAnnotations(annotations, result);
    return result;
  }

  public static void exportAnnotations(List<VmTyped> annotations, List<PObject> result) {
    for (var annotation : annotations) {
      annotation.force(false);
      result.add((PObject) annotation.export());
    }
  }

  public static List<VmTyped> evaluateAnnotations(
      VirtualFrame frame, Node node, ExpressionNode[] annotationNodes) {
    var result = new ArrayList<VmTyped>(annotationNodes.length);
    evaluateAnnotations(frame, node, annotationNodes, result);
    return result;
  }

  @ExplodeLoop
  public static void evaluateAnnotations(
      VirtualFrame frame, Node node, ExpressionNode[] annotationNodes, List<VmTyped> result) {

    for (var annotationNode : annotationNodes) {
      TruffleSafepoint.poll(node);
      var annotation = (VmTyped) annotationNode.executeGeneric(frame);
      // do not force annotations here because running other code
      // during class resolution will likely cause evaluation cycles
      result.add(annotation);
    }
  }

  public static int codePointOffsetToCharOffset(String string, long codePointOffset) {
    return codePointOffsetToCharOffset(string, codePointOffset, 0);
  }

  @TruffleBoundary
  public static int codePointOffsetToCharOffset(
      String string, long codePointOffset, int startIndex) {
    assert startIndex >= 0;
    assert startIndex <= string.length();

    var length = string.length();
    var charOffset = startIndex;

    while (charOffset < length && codePointOffset > 0) {
      var ch = string.charAt(charOffset);
      charOffset++;
      if (Character.isHighSurrogate(ch)
          && charOffset < length
          && Character.isLowSurrogate(string.charAt(charOffset))) {
        charOffset++;
      }
      codePointOffset--;
    }

    return codePointOffset != 0 ? -1 : charOffset;
  }

  @TruffleBoundary
  public static int codePointOffsetFromEndToCharOffset(String string, long codePointOffset) {
    var charOffset = string.length();

    while (charOffset > 0 && codePointOffset > 0) {
      charOffset--;
      char ch = string.charAt(charOffset);
      if (Character.isLowSurrogate(ch)
          && charOffset > 0
          && Character.isHighSurrogate(string.charAt(charOffset - 1))) {
        charOffset--;
      }
      codePointOffset--;
    }

    return codePointOffset != 0 ? -1 : charOffset;
  }

  public static DecimalFormat createDecimalFormat(int fractionDigits) {
    var format = new DecimalFormat();
    format.setDecimalFormatSymbols(ROOT_DECIMAL_FORMAT_SYMBOLS);
    format.setMinimumFractionDigits(fractionDigits);
    format.setMaximumFractionDigits(fractionDigits);
    format.setGroupingUsed(false);
    return format;
  }

  /** Creates a constant object property that has no corresponding definition in Pkl code. */
  public static ObjectMember createSyntheticObjectProperty(
      @Nullable Identifier identifier, String qualifiedName, Object constantValue) {
    var member =
        new ObjectMember(
            unavailableSourceSection(),
            unavailableSourceSection(),
            VmModifier.NONE,
            identifier,
            qualifiedName);
    member.initConstantValue(constantValue);
    return member;
  }

  /** Creates a constant object entry that has no corresponding definition in Pkl code. */
  public static ObjectMember createSyntheticObjectEntry(
      String qualifiedName, Object constantValue) {
    var member =
        new ObjectMember(
            unavailableSourceSection(),
            unavailableSourceSection(),
            VmModifier.ENTRY,
            null,
            qualifiedName);
    member.initConstantValue(constantValue);
    return member;
  }

  /** Creates a constant object element that has no corresponding definition in Pkl code. */
  public static ObjectMember createSyntheticObjectElement(
      String qualifiedName, Object constantValue) {
    var member =
        new ObjectMember(
            unavailableSourceSection(),
            unavailableSourceSection(),
            VmModifier.ELEMENT,
            null,
            qualifiedName);
    member.initConstantValue(constantValue);
    return member;
  }

  @SuppressWarnings("DuplicatedCode")
  public static ObjectMember createObjectProperty(
      VmLanguage language,
      SourceSection sourceSection,
      SourceSection headerSection,
      Identifier propertyName,
      String qualifiedName,
      FrameDescriptor descriptor,
      int modifiers,
      ExpressionNode bodyNode,
      @Nullable PropertyTypeNode typeNode) {

    var property =
        new ObjectMember(sourceSection, headerSection, modifiers, propertyName, qualifiedName);

    // can't use ConstantNode for a local typed property
    // because constant type check wouldn't find the property (type)
    var isLocalTyped = property.isLocal() && typeNode != null;

    if (bodyNode instanceof ConstantNode constantNode && !isLocalTyped) {
      property.initConstantValue(constantNode);
      return property;
    }

    property.initMemberNode(
        typeNode != null
            ? new TypedPropertyNode(language, descriptor, property, bodyNode, typeNode)
            : property.isLocal()
                ? new UntypedObjectMemberNode(language, descriptor, property, bodyNode)
                : TypeCheckedPropertyNodeGen.create(language, descriptor, property, bodyNode));

    return property;
  }

  @SuppressWarnings("DuplicatedCode")
  public static ObjectMember createLocalObjectProperty(
      VmLanguage language,
      SourceSection sourceSection,
      SourceSection headerSection,
      Identifier propertyName,
      String qualifiedName,
      FrameDescriptor descriptor,
      int modifiers,
      ExpressionNode bodyNode,
      @Nullable UnresolvedTypeNode typeNode) {

    var property =
        new ObjectMember(sourceSection, headerSection, modifiers, propertyName, qualifiedName);

    // can't use ConstantNode for a local typed property
    // because constant type check wouldn't find the property (type)
    var isLocalTyped = property.isLocal() && typeNode != null;

    if (bodyNode instanceof ConstantNode constantNode && !isLocalTyped) {
      property.initConstantValue(constantNode);
      return property;
    }

    property.initMemberNode(
        typeNode != null
            ? new LocalTypedPropertyNode(language, descriptor, property, bodyNode, typeNode)
            : new UntypedObjectMemberNode(language, descriptor, property, bodyNode));

    return property;
  }

  public static TypeNode[] resolveParameterTypes(
      VirtualFrame frame,
      FrameDescriptor descriptor,
      @Nullable UnresolvedTypeNode[] parameterTypeNodes) {

    var resolvedNodes = new TypeNode[parameterTypeNodes.length];

    for (var i = 0; i < parameterTypeNodes.length; i++) {
      var unresolvedNode = parameterTypeNodes[i];
      var typeNode =
          unresolvedNode == null
              ?
              // resolved parameter type nodes are never null because they have
              // another function besides type checking, namely setting frame slot
              new TypeNode.UnknownTypeNode(VmUtils.unavailableSourceSection())
              : unresolvedNode.execute(frame);

      descriptor.setSlotKind(i, typeNode.getFrameSlotKind());
      typeNode.initWriteSlotNode(i);
      resolvedNodes[i] = typeNode;
    }

    return resolvedNodes;
  }

  public static TypeParameterNode[] resolveTypeParameters(TypeParameter[] typeParameters) {
    var typeParameterNodes = new TypeParameterNode[typeParameters.length];
    for (var i = 0; i < typeParameters.length; i++) {
      typeParameterNodes[i] = new TypeParameterNode(typeParameters[i]);
    }
    return typeParameterNodes;
  }

  public static void checkIsInstantiable(VmClass parentClass, Node parentNode, Node callerNode) {
    if (parentClass.isInstantiable()) return;

    CompilerDirectives.transferToInterpreter();

    if (parentClass.isAbstract()) {
      throw new VmExceptionBuilder()
          .evalError("cannotInstantiateAbstractClass", parentClass)
          .withOptionalLocation(
              parentNode.getSourceSection().isAvailable() ? parentNode : callerNode)
          .build();
    }

    assert parentClass.isExternal();
    throw new VmExceptionBuilder()
        .evalError("cannotInstantiateExternalClass", parentClass)
        .withOptionalLocation(parentNode.getSourceSection().isAvailable() ? parentNode : callerNode)
        .build();
  }

  @TruffleBoundary
  public static Pattern compilePattern(String pattern, Node location) {
    try {
      //noinspection MagicConstant
      return Pattern.compile(pattern, REGEX_FLAGS);
    } catch (PatternSyntaxException e) {
      throw new VmExceptionBuilder()
          .withLocation(location)
          .evalError("invalidRegexSyntax", pattern, e.getMessage())
          .build();
    }
  }

  @TruffleBoundary
  public static <K, V> K getKey(Map.Entry<K, V> entry) {
    return entry.getKey();
  }

  @TruffleBoundary
  public static <K, V> V getValue(Map.Entry<K, V> entry) {
    return entry.getValue();
  }

  public static String getDisplayUri(SourceSection section, StackFrameTransformer transformer) {
    return getDisplayUri(
        section.getSource().getURI().toString(),
        section.getStartLine(),
        section.getStartColumn(),
        section.getEndLine(),
        section.getEndColumn(),
        transformer);
  }

  public static String getDisplayUri(URI moduleUri, StackFrameTransformer transformer) {
    return getDisplayUri(moduleUri.toString(), 1, 1, 1, 1, transformer);
  }

  public static String getDisplayUri(
      String moduleUri,
      int startLine,
      int startColumn,
      int endLine,
      int endColumn,
      StackFrameTransformer transformer) {
    var frame =
        new StackFrame(moduleUri, null, List.of(), startLine, startColumn, endLine, endColumn);
    StackFrame transformed = transformer.apply(frame);
    return transformed.getModuleUri();
  }

  public static StackFrame createStackFrame(SourceSection section, @Nullable String memberName) {
    var moduleUri = section.getSource().getURI().toString();
    var startLine = section.getStartLine();
    var endLine = section.getEndLine();

    var sourceLines = new ArrayList<String>(endLine - startLine + 1);
    for (var line = startLine; line <= endLine; line++) {
      sourceLines.add(section.getSource().getCharacters(line).toString());
    }

    return new StackFrame(
        moduleUri,
        memberName,
        sourceLines,
        startLine,
        section.getStartColumn(),
        endLine,
        section.getEndColumn());
  }

  private static Expr parseExpressionNode(String expression, Source source) {
    try {
      return new Parser().parseExpressionInput(expression);
    } catch (ParserError e) {
      throw VmUtils.toVmException(e, source, REPL_TEXT);
    }
  }

  /**
   * Create a fake module that declares all the local properties that exist in {@code module}, so
   * that AstBuilder can correctly resolve variables.
   *
   * <p>Additionally, return a {@link org.pkl.parser.syntax.Node} with its span calculated in terms
   * of this fake module.
   *
   * <p>This created module is never executed.
   */
  public static Pair<String, org.pkl.parser.syntax.Node> buildSyntheticModuleText(
      org.pkl.parser.syntax.Node syntaxNode, VmTyped module, String srcText) {
    if (syntaxNode instanceof ModuleDecl) {
      return Pair.of(srcText, syntaxNode);
    }
    var sb = new StringBuilder();
    var nodeText = syntaxNode.text(srcText.toCharArray());
    var adjustedNode = syntaxNode;
    if (syntaxNode instanceof Expr) {
      sb.append(EXPRESSION_PREAMBLE).append(nodeText).append('\n');
    } else {
      sb.append(nodeText).append('\n');
    }
    var mod = parser.parseModule(sb.toString());
    if (syntaxNode instanceof Expr) {
      adjustedNode = mod.getProperties().get(0).getExpr();
    } else if (syntaxNode instanceof ImportClause) {
      adjustedNode = mod.getImports().get(0);
    } else if (syntaxNode instanceof org.pkl.parser.syntax.ClassProperty) {
      adjustedNode = mod.getProperties().get(0);
    } else if (syntaxNode instanceof org.pkl.parser.syntax.Class) {
      adjustedNode = mod.getClasses().get(0);
    } else if (syntaxNode instanceof org.pkl.parser.syntax.TypeAlias) {
      adjustedNode = mod.getTypeAliases().get(0);
    } else if (syntaxNode instanceof org.pkl.parser.syntax.ClassMethod) {
      adjustedNode = mod.getMethods().get(0);
    }
    var cursor = EconomicMaps.getEntries(module.getMembers());
    while (cursor.advance()) {
      var key = cursor.getKey();
      var value = cursor.getValue();
      if (value.isLocal()) {
        sb.append("local ").append(key).append(" = Undefined()\n\n");
      }
    }
    assert adjustedNode != null;
    return Pair.of(sb.toString(), adjustedNode);
  }

  public static Object evaluateExpression(
      VmTyped module,
      String expression,
      SecurityManager securityManager,
      ModuleResolver moduleResolver) {
    org.pkl.parser.syntax.Node node;
    try {
      node = parser.parseExpressionInput(expression);
    } catch (ParserError e) {
      throw toVmException(e, expression, REPL_TEXT_URI, "");
    }
    var pair = buildSyntheticModuleText(node, module, expression);
    var syntheticModuleText = pair.first;
    var adjustedNode = pair.second;
    var syntheticModule = ModuleKeys.synthetic(REPL_TEXT_URI, syntheticModuleText);
    ResolvedModuleKey resolvedModule;
    try {
      resolvedModule = syntheticModule.resolve(securityManager);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (SecurityManagerException e) {
      throw new VmExceptionBuilder().withCause(e).build();
    }
    var source = VmUtils.loadSource(resolvedModule);
    var moduleInfo =
        new ModuleInfo(
            source.createSection(0, source.getLength()),
            VmUtils.unavailableSourceSection(),
            null,
            REPL_TEXT,
            syntheticModule,
            resolvedModule,
            false);
    var language = VmLanguage.get(null);
    var builder = new AstBuilder(source, language, moduleInfo, moduleResolver);
    var mod = parser.parseModule(syntheticModuleText);
    builder.visitModule(mod);
    var exprNode = builder.visitExpr((Expr) adjustedNode);
    var rootNode =
        new SimpleRootNode(
            language,
            builder.buildModuleFrameDescriptor(),
            exprNode.getSourceSection(),
            "",
            exprNode);
    var callNode = Truffle.getRuntime().createIndirectCallNode();
    try {
      return callNode.call(rootNode.getCallTarget(), module, module);
    } catch (VmException e) {
      e.setForExpressionInput(true);
      throw e;
    }
  }

  public static int findCustomThisSlot(VirtualFrame frame) {
    var result = frame.getFrameDescriptor().getAuxiliarySlots().get(CUSTOM_THIS_FRAME_SLOT_ID);
    assert result != null;
    return result;
  }

  @TruffleBoundary
  public static <K, V> @Nullable V getMapValue(Map<K, V> map, K key) {
    return map.get(key);
  }

  /**
   * If true, the value computed by this node is not the final value exposed to user code but will
   * still be amended.
   *
   * <p>Used to disable type check for to-be-amended properties. See {@link
   * org.pkl.core.runtime.VmUtils#SKIP_TYPECHECK_MARKER}. IDEA: might be more appropriate to only
   * skip constraints check
   */
  public static boolean shouldRunTypeCheck(VirtualFrame frame) {
    return frame.getArguments().length != 4
        || frame.getArguments()[3] != VmUtils.SKIP_TYPECHECK_MARKER;
  }

  @TruffleBoundary
  public static String concat(String str1, String str2) {
    return str1 + str2;
  }

  /** Check that a value is a VmTyped and that it inherits from the given class */
  public static VmTyped checkAmends(Object value, VmClass clazz) {
    if (!(value instanceof VmTyped typed)) {
      throw new VmExceptionBuilder().typeMismatch(value, clazz).build();
    }
    return checkAmends(typed, clazz);
  }

  /** Check that a typed value inherits from the given class */
  public static VmTyped checkAmends(VmTyped value, VmClass clazz) {
    if (!value.getVmClass().isSubclassOf(clazz)) {
      throw new VmExceptionBuilder().typeMismatch(value.getVmClass(), clazz).build();
    }
    return value;
  }

  public static String toPklString(Object value) {
    if (value instanceof VmValue vmValue) {
      return vmValue.toPklString();
    }
    return toString(value);
  }

  @TruffleBoundary
  private static String toString(Object value) {
    return value.toString();
  }

  public static boolean isPklBug(VmStackOverflowException e) {
    // There's no good way to tell if a StackOverflowError came from Pkl, or from our
    // implementation.
    // This is a simple heuristic; it's pretty likely that any stack overflow error that occurs
    // if there's less than 100 truffle frames is due to our own doing.
    var truffleStackTraceElements = TruffleStackTrace.getStackTrace(e);
    return truffleStackTraceElements != null && truffleStackTraceElements.size() < 100;
  }

  /** Removes `_` from numbers to be parsed. Returns the string unmodified if it's invalid. */
  public static String removeUnderscoresFromNumber(String number, boolean allowExponents) {
    if (number.indexOf('_') < 0) return number;

    var builder = new StringBuilder();
    var numberStart = true;
    for (var i = 0; i < number.length(); i++) {
      var c = number.charAt(i);
      if (c != '_') {
        builder.append(c);
      } else if (numberStart) {
        // invalid: _ at start or after [.eE]
        return number;
      }

      numberStart = c == '.' || (allowExponents && (c == 'e' || c == 'E'));
    }

    return builder.toString();
  }

  public static boolean sourceSectionContains(SourceSection thisSource, SourceSection otherSource) {
    if (!thisSource.getSource().equals(otherSource.getSource())) {
      return false;
    }
    return thisSource.getCharIndex() <= otherSource.getCharIndex()
        && thisSource.getCharEndIndex() >= otherSource.getCharEndIndex();
  }
}
