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
package org.pkl.core.settings;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.pkl.core.*;
import org.pkl.core.evaluatorSettings.PklEvaluatorSettings;
import org.pkl.core.module.ModuleKeyFactories;
import org.pkl.core.resource.ResourceReaders;
import org.pkl.core.runtime.VmEvalException;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.util.DebugLogger;
import org.pkl.core.util.IoUtils;

/// Java representation of a Pkl settings file. A Pkl settings file is a Pkl module amending the
/// `pkl.settings` standard library module. To load a settings file, use one of the static `load`
/// methods.
public record PklSettings(Editor editor, PklEvaluatorSettings.@Nullable Http http) {
  // keep in sync with stdlib/settings.pkl
  public static final PklSettings defaultInstance = new PklSettings(Editor.SYSTEM, null);

  private static final List<Pattern> ALLOWED_MODULES =
      List.of(Pattern.compile("pkl:"), Pattern.compile("file:"));

  private static final List<Pattern> ALLOWED_RESOURCES =
      List.of(Pattern.compile("env:"), Pattern.compile("file:"));

  /// Loads the user settings file.
  ///
  /// Prefers XDG_CONFIG_HOME (e.g. `~/.config/pkl/settings.pkl`), falling back to the legacy
  /// `~/.pkl/settings.pkl`.
  ///
  /// If neither file exists, returns default settings defined by module `pkl.settings`.
  public static PklSettings loadFromSystem() throws VmEvalException {
    return loadFromSystem(IoUtils.getSystemModuleCacheDir());
  }

  /// Loads the user settings file, using the given module cache directory.
  ///
  /// @param moduleCacheDir the directory where packages are cached; `null` disables caching
  /// @see #loadFromSystem()
  public static PklSettings loadFromSystem(@Nullable Path moduleCacheDir) throws VmEvalException {
    var file = IoUtils.getSystemSettingsFile();
    if (Files.exists(file)) {
      DebugLogger.log("Loading settings file from " + file.normalize().toAbsolutePath());
      return load(ModuleSource.path(file), moduleCacheDir);
    }
    return defaultInstance;
  }

  /// Loads the user settings file.
  ///
  /// @deprecated As of 0.33.0, use [#loadFromSystem()], which now prefers
  ///   `~/.config/pkl/settings.pkl` over the legacy `~/.pkl/settings.pkl`.
  @Deprecated(since = "0.33.0", forRemoval = true)
  public static PklSettings loadFromPklHomeDir() throws VmEvalException {
    var candidate = IoUtils.getLegacyPklHomeDir().resolve("settings.pkl");
    if (Files.exists(candidate)) {
      return load(ModuleSource.path(candidate));
    }
    return defaultInstance;
  }

  /// For testing only.
  static PklSettings loadFromSettingsDir(Path settingsDir) throws VmEvalException {
    return loadFromSettingsFile(settingsDir.resolve("settings.pkl"));
  }

  private static PklSettings loadFromSettingsFile(Path path) throws VmEvalException {
    return Files.exists(path)
        ? load(ModuleSource.path(path))
        : new PklSettings(Editor.SYSTEM, null);
  }

  /// Loads a settings file from the given path.
  public static PklSettings load(ModuleSource moduleSource) throws VmEvalException {
    return load(moduleSource, IoUtils.getSystemModuleCacheDir());
  }

  /// Loads a settings file from the given path, using the given module cache directory.
  ///
  /// @param moduleCacheDir the directory where packages are cached; `null` disables caching
  public static PklSettings load(ModuleSource moduleSource, @Nullable Path moduleCacheDir)
      throws VmEvalException {
    try (var evaluator =
        EvaluatorBuilder.unconfigured()
            .setSecurityManager(
                SecurityManagers.standard(
                    ALLOWED_MODULES, ALLOWED_RESOURCES, SecurityManagers.defaultTrustLevels, null))
            .setStackFrameTransformer(StackFrameTransformers.defaultTransformer)
            .addModuleKeyFactory(ModuleKeyFactories.standardLibrary)
            .addModuleKeyFactory(ModuleKeyFactories.file)
            .addResourceReader(ResourceReaders.environmentVariable())
            .addResourceReader(ResourceReaders.file())
            .addEnvironmentVariables(System.getenv())
            .setModuleCacheDir(moduleCacheDir)
            .build()) {
      var module = evaluator.evaluateOutputValueAs(moduleSource, PClassInfo.Settings);
      return parseSettings(module, moduleSource);
    }
  }

  private static PklSettings parseSettings(PObject module, ModuleSource location)
      throws VmEvalException {

    if (!(module.getPropertyOrNull("editor") instanceof PObject pObject)
        || !(pObject.getPropertyOrNull("urlScheme") instanceof String str)) {
      throw new VmExceptionBuilder().evalError("invalidSettingsFile", location.getUri()).build();
    }
    var editor = new Editor(str);
    var httpSettings = PklEvaluatorSettings.Http.parse((Value) module.getProperty("http"));
    return new PklSettings(editor, httpSettings);
  }

  /// Returns the editor for viewing and editing Pkl files.
  ///
  /// This method is deprecated, use [#editor()] instead.
  @Deprecated(forRemoval = true)
  public Editor getEditor() {
    return editor;
  }

  /// An editor for viewing and editing Pkl files.
  public record Editor(String urlScheme) {
    /// The editor associated with `file:` URLs ending in `.pkl`.
    public static final Editor SYSTEM = new Editor("%{url}, line %{line}");

    /// The [IntelliJ IDEA](https://www.jetbrains.com/idea) editor.
    public static final Editor IDEA = new Editor("idea://open?file=%{path}&line=%{line}");

    /// The [TextMate](https://macromates.com) editor.
    public static final Editor TEXT_MATE =
        new Editor("txmt://open?url=%{url}&line=%{line}&column=%{column}");

    /// The [Sublime Text](https://www.sublimetext.com) editor.
    public static final Editor SUBLIME =
        new Editor("subl://open?url=%{url}&line=%{line}&column=%{column}");

    /// The [Atom](https://atom.io) editor.
    public static final Editor ATOM =
        new Editor("atom://open?url=%{url}&line=%{line}&column=%{column}");

    /// The [Visual Studio Code](https://code.visualstudio.com) editor.
    public static final Editor VS_CODE = new Editor("vscode://file/%{path}:%{line}:%{column}");

    /// Returns the URL scheme for opening files in this editor. The following placeholders are
    /// supported: `%{url}`, `%{path}`, `%{line}`, `%{column}`.
    ///
    /// This method is deprecated; use [#urlScheme()] instead.
    @Deprecated(forRemoval = true)
    public String getUrlScheme() {
      return urlScheme;
    }
  }
}
