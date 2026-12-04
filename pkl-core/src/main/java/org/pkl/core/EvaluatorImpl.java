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
package org.pkl.core;

import com.oracle.truffle.api.nodes.IndirectCallNode;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.graalvm.polyglot.Context;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageBufferPacker;
import org.msgpack.core.MessagePack;
import org.pkl.core.ast.ConstantValueNode;
import org.pkl.core.ast.internal.ToStringNodeGen;
import org.pkl.core.evaluatorSettings.TraceMode;
import org.pkl.core.http.HttpClient;
import org.pkl.core.module.ModuleKeyFactory;
import org.pkl.core.module.ProjectDependenciesManager;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.packages.PackageResolver;
import org.pkl.core.project.DeclaredDependencies;
import org.pkl.core.resource.ResourceReader;
import org.pkl.core.runtime.BaseModule;
import org.pkl.core.runtime.CommandSpecParser;
import org.pkl.core.runtime.Identifier;
import org.pkl.core.runtime.ModuleResolver;
import org.pkl.core.runtime.ResourceManager;
import org.pkl.core.runtime.TestRunner;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmException;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.runtime.VmLanguage;
import org.pkl.core.runtime.VmPklBinaryEncoder;
import org.pkl.core.runtime.VmStackOverflowException;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.runtime.VmUtils;
import org.pkl.core.runtime.VmValue;
import org.pkl.core.runtime.VmValueRenderer;
import org.pkl.core.util.ErrorMessages;
import org.pkl.core.util.IoUtils;
import org.pkl.messaging.externalreader.ExternalReaderProcessException;

public final class EvaluatorImpl implements Evaluator {
  private final StackFrameTransformer frameTransformer;
  private final boolean color;
  private final ModuleResolver moduleResolver;
  private final Context polyglotContext;
  private final @Nullable Duration timeout;
  private final @Nullable ScheduledExecutorService timeoutExecutor;
  private final SecurityManager securityManager;
  private final BufferedLogger logger;
  private final PackageResolver packageResolver;
  private final VmValueRenderer vmValueRenderer = VmValueRenderer.singleLine(1000);
  private final @Nullable URI projectFileUri;
  private @Nullable MessageBufferPacker messagePacker;

  public EvaluatorImpl(
      StackFrameTransformer transformer,
      boolean color,
      SecurityManager manager,
      HttpClient httpClient,
      Logger logger,
      Collection<ModuleKeyFactory> factories,
      Collection<ResourceReader> readers,
      Map<String, String> environmentVariables,
      Map<String, String> externalProperties,
      @Nullable Duration timeout,
      @Nullable Path moduleCacheDir,
      @Nullable DeclaredDependencies projectDependencies,
      @Nullable String outputFormat,
      TraceMode traceMode,
      boolean powerAssertions) {

    securityManager = manager;
    frameTransformer = transformer;
    this.color = color;
    moduleResolver = new ModuleResolver(factories);
    this.logger = new BufferedLogger(logger);
    packageResolver = PackageResolver.getInstance(securityManager, httpClient, moduleCacheDir);
    if (projectDependencies != null) {
      this.projectFileUri = projectDependencies.projectFileUri();
    } else {
      this.projectFileUri = null;
    }
    polyglotContext =
        VmUtils.createContext(
            () -> {
              VmContext vmContext = VmContext.get(null);
              vmContext.initialize(
                  new VmContext.Holder(
                      transformer,
                      manager,
                      httpClient,
                      moduleResolver,
                      new ResourceManager(manager, readers),
                      this.logger,
                      environmentVariables,
                      externalProperties,
                      moduleCacheDir,
                      outputFormat,
                      packageResolver,
                      projectDependencies == null
                          ? null
                          : new ProjectDependenciesManager(
                              projectDependencies, moduleResolver, securityManager),
                      traceMode,
                      powerAssertions));
            });
    this.timeout = timeout;
    // NOTE: would probably make sense to share executor between evaluators
    // (blocked on https://github.com/oracle/graal/issues/1230)
    timeoutExecutor =
        timeout == null
            ? null
            : Executors.newSingleThreadScheduledExecutor(
                runnable -> {
                  Thread t = new Thread(runnable, "Pkl Timeout Scheduler");
                  t.setDaemon(true);
                  return t;
                });
  }

  @Override
  public PModule evaluate(ModuleSource moduleSource) {
    return doEvaluate(moduleSource, this::exportModule);
  }

  @Override
  public PModule evaluate(ModuleSource moduleSource, EvaluationContext context) {
    return doEvaluate(moduleSource, context, this::exportModule);
  }

  private PModule exportModule(VmTyped module) {
    module.force(false);
    return (PModule) module.export();
  }

  @Override
  public String evaluateOutputText(ModuleSource moduleSource) {
    return doEvaluate(moduleSource, this::readModuleOutputText);
  }

  @Override
  public String evaluateOutputText(ModuleSource moduleSource, EvaluationContext context) {
    return doEvaluate(moduleSource, context, this::readModuleOutputText);
  }

  private String readModuleOutputText(VmTyped module) {
    var output = VmUtils.readModuleOutput(module);
    return VmUtils.readTextProperty(output);
  }

  public byte[] evaluateOutputBytes(ModuleSource moduleSource) {
    return doEvaluate(moduleSource, this::readModuleOutputBytes);
  }

  @Override
  public byte[] evaluateOutputBytes(ModuleSource moduleSource, EvaluationContext context) {
    return doEvaluate(moduleSource, context, this::readModuleOutputBytes);
  }

  private byte[] readModuleOutputBytes(VmTyped module) {
    var output = VmUtils.readModuleOutput(module);
    var vmBytes = VmUtils.readBytesProperty(output);
    return vmBytes.export();
  }

  @Override
  public Object evaluateOutputValue(ModuleSource moduleSource) {
    return doEvaluate(moduleSource, this::readModuleOutputValue);
  }

  @Override
  public Object evaluateOutputValue(ModuleSource moduleSource, EvaluationContext context) {
    return doEvaluate(moduleSource, context, this::readModuleOutputValue);
  }

  private Object readModuleOutputValue(VmTyped module) {
    var output = VmUtils.readModuleOutput(module);
    var value = VmUtils.readMember(output, Identifier.VALUE);
    if (value instanceof VmValue vmValue) {
      vmValue.force(false);
      return vmValue.export();
    }
    return value;
  }

  @Override
  public Map<String, FileOutput> evaluateOutputFiles(ModuleSource moduleSource) {
    return doEvaluate(
        moduleSource,
        (module) -> {
          var output = VmUtils.readModuleOutput(module);
          return VmUtils.readFilesProperty(
              output,
              (fileOutput) -> new FileOutputImpl(this, fileOutput),
              IndirectCallNode.getUncached());
        });
  }

  @Override
  public Object evaluateExpression(ModuleSource moduleSource, String expression) {
    return doEvaluateExpression(moduleSource, expression, null);
  }

  @Override
  public Object evaluateExpression(
      ModuleSource moduleSource, String expression, EvaluationContext context) {
    return doEvaluateExpression(moduleSource, expression, context);
  }

  private Object doEvaluateExpression(
      ModuleSource moduleSource, String expression, @Nullable EvaluationContext context) {
    // optimization: if the expression is `output.text`, `output.value` or `output.bytes` (the
    // common cases), read members directly instead of creating new truffle nodes.
    return switch (expression) {
      case "output.text" -> doEvaluate(moduleSource, context, this::readModuleOutputText);
      case "output.value" -> doEvaluate(moduleSource, context, this::readModuleOutputValue);
      case "output.bytes" -> doEvaluate(moduleSource, context, this::readModuleOutputBytes);
      default ->
          doEvaluate(moduleSource, context, (module) -> evaluateExpression(module, expression));
    };
  }

  private Object evaluateExpression(VmTyped module, String expression) {
    var expressionResult =
        VmUtils.evaluateExpression(module, expression, securityManager, moduleResolver);
    if (expressionResult instanceof VmValue value) {
      value.force(false);
      return value.export();
    }
    return expressionResult;
  }

  private MessageBufferPacker getMessagePacker() {
    if (messagePacker == null) {
      messagePacker = MessagePack.newDefaultBufferPacker();
    }
    messagePacker.clear();
    return messagePacker;
  }

  @Override
  public byte[] evaluateExpressionPklBinary(ModuleSource moduleSource, String expression) {
    return doEvaluate(
        moduleSource,
        (module) -> {
          var expressionResult =
              switch (expression) {
                case "module" -> module;
                case "output.text" -> VmUtils.readTextProperty(VmUtils.readModuleOutput(module));
                case "output.value" ->
                    VmUtils.readMember(VmUtils.readModuleOutput(module), Identifier.VALUE);
                case "output.bytes" -> VmUtils.readBytesProperty(VmUtils.readModuleOutput(module));
                default ->
                    VmUtils.evaluateExpression(module, expression, securityManager, moduleResolver);
              };
          VmValue.force(expressionResult, false);

          var packer = getMessagePacker();
          new VmPklBinaryEncoder(packer).renderDocument(expressionResult);
          return packer.toByteArray();
        });
  }

  @Override
  public String evaluateExpressionString(ModuleSource moduleSource, String expression) {
    // optimization: if the expression is `output.text` (the common case), read members
    // directly instead of creating new truffle nodes.
    if (expression.equals("output.text")) {
      return evaluateOutputText(moduleSource);
    }
    return doEvaluate(
        moduleSource,
        (module) -> {
          var expressionResult =
              VmUtils.evaluateExpression(module, expression, securityManager, moduleResolver);
          var toStringNode =
              ToStringNodeGen.create(
                  VmUtils.unavailableSourceSection(), new ConstantValueNode(expressionResult));
          var stringified = toStringNode.executeGeneric(VmUtils.createEmptyMaterializedFrame());
          return (String) stringified;
        });
  }

  @Override
  public ModuleSchema evaluateSchema(ModuleSource moduleSource) {
    return doEvaluate(moduleSource, (module) -> module.getModuleInfo().getModuleSchema(module));
  }

  @Override
  public TestResults evaluateTest(ModuleSource moduleSource, boolean overwrite) {
    return doEvaluate(
        moduleSource,
        (module) -> {
          var testRunner = new TestRunner(logger, frameTransformer, overwrite, color);
          return testRunner.run(module);
        });
  }

  @Override
  public void evaluateCommand(
      ModuleSource moduleSource,
      Set<String> reservedFlagNames,
      Set<String> reservedFlagShortNames,
      Consumer<CommandSpec> run) {
    doEvaluate(
        moduleSource,
        (module) -> {
          var commandRunner =
              new CommandSpecParser(
                  moduleResolver,
                  securityManager,
                  frameTransformer,
                  color,
                  reservedFlagNames,
                  reservedFlagShortNames,
                  (fileOutput) -> new FileOutputImpl(this, fileOutput));
          run.accept(commandRunner.parse(module));
          return true; // return value is not used; returning null would violate nullness
        });
  }

  @Override
  @SuppressWarnings("unchecked")
  public <T> T evaluateOutputValueAs(ModuleSource moduleSource, PClassInfo<T> classInfo) {
    return doEvaluate(
        moduleSource,
        (module) -> {
          var output = VmUtils.readModuleOutput(module);
          var value = VmUtils.readMember(output, Identifier.VALUE);
          var valueClassInfo = VmUtils.getClass(value).getPClassInfo();
          if (valueClassInfo.equals(classInfo)) {
            if (value instanceof VmValue vmValue) {
              vmValue.force(false);
              return (T) vmValue.export();
            }
            return (T) value;
          }
          throw moduleOutputValueTypeMismatch(module, classInfo, value, output);
        });
  }

  @Override
  public void close() {
    // if currently executing, blocks until cancellation has completed (see
    // https://github.com/oracle/graal/issues/1230)
    polyglotContext.close(true);
    try {
      packageResolver.close();
    } catch (IOException ignored) {
    }

    if (timeoutExecutor != null) {
      timeoutExecutor.shutdown();
    }
  }

  // for use in tests to determine whether an evaluator ever triggered instrumentation
  boolean isInstrumentationEverUsed() {
    polyglotContext.enter();
    try {
      return VmLanguage.get(null).localContext.get().isInstrumentationEverUsed();
    } finally {
      polyglotContext.leave();
    }
  }

  String evaluateOutputText(VmTyped fileOutput) {
    return doEvaluate(() -> VmUtils.readTextProperty(fileOutput));
  }

  byte[] evaluateOutputBytes(VmTyped fileOutput) {
    return doEvaluate(() -> VmUtils.readBytesProperty(fileOutput).export());
  }

  private <T> T doEvaluate(Supplier<T> supplier) {
    return doEvaluate(null, supplier);
  }

  private <T> T doEvaluate(@Nullable EvaluationContext context, Supplier<T> supplier) {
    @Nullable TimeoutTask timeoutTask = null;
    logger.clear();
    if (timeout != null) {
      assert timeoutExecutor != null;
      timeoutTask = new TimeoutTask();
      timeoutExecutor.schedule(timeoutTask, timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    polyglotContext.enter();
    VmContext.@Nullable EvaluationScope evaluationScope = null;
    T evalResult;
    // There is a chance that a timeout is triggered just when evaluation completes on its own.
    // In this case, if evaluation completed normally or with an expected exception (VmException),
    // nevertheless report the timeout. (For technical reasons, timeout implies that evaluator is
    // being closed,
    // which needs to be communicated to the client.)
    // If evaluation completed with an unexpected exception (translated to PklBugException) or
    // error,
    // report that instead of the timeout so as not to swallow a fundamental problem.
    try {
      if (context != null) {
        evaluationScope = VmContext.get(null).enterEvaluationScope(context);
      }
      evalResult = supplier.get();
    } catch (VmStackOverflowException e) {
      if (VmUtils.isPklBug(e)) {
        throw new VmExceptionBuilder()
            .bug("Stack overflow")
            .withCause(e.getCause())
            .build()
            .toPklException(frameTransformer, color);
      }
      handleTimeout(timeoutTask);
      throw e.toPklException(frameTransformer, color);
    } catch (VmException e) {
      handleTimeout(timeoutTask);
      throw e.toPklException(frameTransformer, color);
    } catch (PklException e) {
      // evaluateCommand can throw PklException from the CLI layer, pass them through
      throw e;
    } catch (Exception e) {
      throw new PklBugException(e);
    } catch (ExceptionInInitializerError e) {
      if (!(e.getCause() instanceof VmException vmException)) {
        throw new PklBugException(e);
      }
      var pklException = vmException.toPklException(frameTransformer, color);
      var error = new ExceptionInInitializerError(pklException);
      error.setStackTrace(e.getStackTrace());
      throw new PklBugException(error);
    } catch (Throwable e) {
      if (e.getClass()
          .getName()
          .equals("com.oracle.truffle.polyglot.PolyglotEngineImpl$CancelExecution")) {
        // Truffle canceled evaluation in response to polyglotContext.close(true) triggered by
        // TimeoutTask
        handleTimeout(timeoutTask);
        throw PklBugException.unreachableCode();
      } else {
        throw e;
      }
    } finally {
      if (evaluationScope != null) {
        evaluationScope.close();
      }
      try {
        polyglotContext.leave();
      } catch (IllegalStateException ignored) {
        // happens if evaluation has already been canceled with polyglotContext.close(true)
      }
    }

    handleTimeout(timeoutTask);
    return evalResult;
  }

  /** Resolve dependency notation URIs (e.g. `@foo/bar.pkl`) to its resolved absolute URI. */
  private ModuleSource normalizeModuleSource(ModuleSource moduleSource) {
    if (moduleSource.getContents() != null
        || moduleSource.getUri().isAbsolute()
        || !moduleSource.getUri().getPath().startsWith("@")) {
      return moduleSource;
    }
    try {
      if (projectFileUri != null) {
        var moduleKey = moduleResolver.resolve(projectFileUri);
        var uri = IoUtils.resolve(securityManager, moduleKey, moduleSource.getUri());
        return ModuleSource.uri(uri);
      } else {
        throw new PackageLoadError("cannotResolveDependencyNoProject");
      }
    } catch (URISyntaxException e) {
      // impossible condition
      throw PklBugException.unreachableCode();
    } catch (IOException e) {
      throw new VmExceptionBuilder()
          .evalError("ioErrorLoadingModule", moduleSource.getUri())
          .build();
    } catch (ExternalReaderProcessException | SecurityManagerException | PackageLoadError e) {
      throw new VmExceptionBuilder().withCause(e).build();
    }
  }

  private <T> T doEvaluate(ModuleSource moduleSource, Function<VmTyped, T> doEvaluate) {
    return doEvaluate(moduleSource, null, doEvaluate);
  }

  private <T> T doEvaluate(
      ModuleSource moduleSource,
      @Nullable EvaluationContext context,
      Function<VmTyped, T> doEvaluate) {
    return doEvaluate(
        context,
        () -> {
          var moduleKey = moduleResolver.resolve(normalizeModuleSource(moduleSource));
          var module = VmLanguage.get(null).loadModule(moduleKey);
          return doEvaluate.apply(module);
        });
  }

  private void handleTimeout(@Nullable TimeoutTask timeoutTask) {
    if (timeoutTask == null || timeoutTask.cancel()) return;

    assert timeout != null;
    // TODO: use a different exception type so that clients can tell apart timeouts from other
    // errors
    throw new PklException(
        ErrorMessages.create(
            "evaluationTimedOut", (timeout.getSeconds() + timeout.getNano() / 1_000_000_000d)));
  }

  private VmException moduleOutputValueTypeMismatch(
      VmTyped module, PClassInfo<?> expectedClassInfo, Object value, VmTyped output) {
    var moduleUri = module.getModuleInfo().getModuleKey().getUri();
    var builder =
        new VmExceptionBuilder()
            .evalError(
                "invalidModuleOutput",
                "output.value",
                expectedClassInfo.getDisplayName(),
                VmUtils.getClass(value).getPClassInfo().getDisplayName(),
                moduleUri);
    var outputValueMember = output.getMember(Identifier.VALUE);
    assert outputValueMember != null;
    var uriOfValueMember = outputValueMember.getSourceSection().getSource().getURI();
    // If `value` was explicitly re-assigned, show that in the stack trace.
    // Otherwise, show the module header.
    if (!uriOfValueMember.equals(PClassInfo.pklBaseUri)) {
      return builder
          .withSourceSection(outputValueMember.getBodySection())
          .withMemberName("value")
          .build();
    } else {
      // if the module does not extend or amend anything, suggest amending the module URI
      if (module.getParent() != null
          && module.getParent().getVmClass().equals(BaseModule.getModuleClass())
          && expectedClassInfo.isModuleClass()) {
        builder.withHint(
            String.format(
                "Try adding `amends %s` to the module header.",
                vmValueRenderer.render(expectedClassInfo.getModuleUri().toString())));
      }
      return builder
          .withSourceSection(module.getModuleInfo().getHeaderSection())
          .withMemberName(module.getModuleInfo().getModuleName())
          .build();
    }
  }

  // ScheduledFuture.cancel() is problematic, so let's handle cancellation on our own
  private final class TimeoutTask implements Runnable {
    // both fields guarded by synchronizing on `this`
    private boolean started = false;
    private boolean cancelled = false;

    @Override
    public void run() {
      synchronized (this) {
        if (cancelled) return;

        started = true;
      }

      // may take a while
      close();
    }

    /** Returns `true` if this task was successfully cancelled before it had started. */
    public synchronized boolean cancel() {
      if (started) return false;

      cancelled = true;
      return true;
    }
  }
}
