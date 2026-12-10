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

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.pkl.core.Release;
import org.pkl.core.util.AnsiStringBuilder;
import org.pkl.core.util.AnsiTheme;
import org.pkl.core.util.ErrorMessages;

public final class VmExceptionRenderer {
  private final @Nullable StackTraceRenderer stackTraceRenderer;
  private final boolean color;
  private final boolean powerAssertions;

  /**
   * Constructs an error renderer with the given stack trace renderer. If stack trace renderer is
   * {@code null}, stack traces will not be included in error output.
   */
  public VmExceptionRenderer(
      @Nullable StackTraceRenderer stackTraceRenderer, boolean color, boolean powerAssertions) {
    this.stackTraceRenderer = stackTraceRenderer;
    this.color = color;
    this.powerAssertions = powerAssertions;
  }

  @TruffleBoundary
  public String render(VmException exception) {
    var formatter = new AnsiStringBuilder(color);
    render(exception, formatter);
    return formatter.toString();
  }

  private void render(VmException exception, AnsiStringBuilder out) {
    if (exception instanceof VmBugException bugException) {
      renderBugException(bugException, out);
    } else {
      renderException(exception, out, true);
    }
  }

  private void renderBugException(VmBugException exception, AnsiStringBuilder out) {
    // if a cause exists, it's more useful to report just that
    var exceptionToReport = exception.getCause() != null ? exception.getCause() : exception;
    var exceptionUrl = URLEncoder.encode(exceptionToReport.toString(), StandardCharsets.UTF_8);

    out.append("An unexpected error has occurred. Would you mind filing a bug report?")
        .append('\n')
        .append("Cmd+Double-click the link below to open an issue.")
        .append('\n')
        .append("Please copy and paste the entire error output into the issue's description.")
        .append("\n".repeat(2))
        .append("https://github.com/apple/pkl/issues/new")
        .append("\n".repeat(2))
        .append(exceptionUrl.replaceAll("\\+", "%20"))
        .append("\n\n");

    renderException(exception, out, true);

    out.append('\n').append(Release.current().versionInfo()).append("\n".repeat(2));

    exceptionToReport.printStackTrace(out.toPrintWriter());
  }

  private record RenderedMessage(@Nullable String message, @Nullable String hint) {}

  private RenderedMessage appendExceptionMessage(
      VmException exception, AnsiStringBuilder out, boolean styled) {
    @Nullable String message = null;
    @Nullable String hint = null;
    if (exception.getMessageBuilder() != null) {
      var messageBuilder = exception.getMessageBuilder();
      if (styled) {
        out.append(AnsiTheme.ERROR_MESSAGE, () -> messageBuilder.accept(out, powerAssertions));
      } else {
        messageBuilder.accept(out, powerAssertions);
      }
    } else {
      var exceptionMessage = exception.getMessage();
      assert exceptionMessage != null; // VmException has either message builder or message
      var messageArguments = exception.getMessageArguments();
      if (exception.isExternalMessage()) {
        var totalMessage = ErrorMessages.create(exceptionMessage, messageArguments);
        // first paragraph is message, remainder is hint
        var index = totalMessage.indexOf("\n\n");
        if (index != -1) {
          message = totalMessage.substring(0, index);
          hint = totalMessage.substring(index + 2);
        } else {
          message = totalMessage;
        }
      } else if (messageArguments.length != 0) {
        message = String.format(exceptionMessage, messageArguments);
      } else {
        message = exceptionMessage;
      }
      if (styled) {
        out.append(AnsiTheme.ERROR_MESSAGE, message);
      } else {
        out.append(message);
      }
    }
    return new RenderedMessage(message, hint);
  }

  private void renderException(VmException exception, AnsiStringBuilder out, boolean withHeader) {
    if (withHeader) {
      out.append(AnsiTheme.ERROR_HEADER, "–– Pkl Error ––").append('\n');
    }
    var rendered = appendExceptionMessage(exception, out, true);
    out.append('\n');
    var message = rendered.message();
    var hint = rendered.hint();

    // include cause's message unless it's the same as this exception's message
    if (exception.getCause() != null) {
      var cause = exception.getCause();
      var causeMessage = cause.getMessage();
      // null for Truffle's LazyStackTrace
      if (causeMessage != null && !causeMessage.equals(message)) {
        out.append(cause.getClass().getSimpleName()).append(": ").append(causeMessage).append('\n');
      }
    }

    var maxNameLength =
        exception.getProgramValues().stream().mapToInt(v -> v.name().length()).max().orElse(0);

    for (var value : exception.getProgramValues()) {
      out.append(value.name())
          .append(" ".repeat(Math.max(0, maxNameLength - value.name().length())))
          .append(": ");
      try {
        out.append(value.toString());
      } catch (VmException e) {
        out.append("<error: ");
        try {
          var temp = new AnsiStringBuilder(false);
          appendExceptionMessage(e, temp, false);
          out.append(temp.toString());
        } catch (VmException ignored) {
          out.append(e.getClass().getSimpleName());
        }
        out.append('>');
      }
      out.append('\n');
    }

    if (stackTraceRenderer != null) {
      var frames = StackTraceGenerator.capture(exception);

      if (exception instanceof VmWrappedEvalException vmWrappedEvalException) {
        var sb = out.newInstance();
        renderException(vmWrappedEvalException.getWrappedException(), sb, false);
        hint = sb.toString().lines().map((it) -> ">\t" + it).collect(Collectors.joining("\n"));
      }

      var hintBuilder = exception.getHintBuilder();
      if (!frames.isEmpty()) {
        stackTraceRenderer.render(
            frames, hint, hintBuilder, out.append('\n'), exception.isForExpressionInput());
      } else if (hint != null) {
        // render hint if there are no stack frames
        out.append('\n').append(AnsiTheme.ERROR_MESSAGE_HINT, hint);
      } else if (hintBuilder != null) {
        out.append('\n')
            .append(AnsiTheme.ERROR_MESSAGE_HINT, () -> hintBuilder.accept(out, powerAssertions));
      }
    }
  }
}
