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
package org.pkl.gradle.utils;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.gradle.api.InvalidUserDataException;
import org.gradle.api.file.FileSystemLocation;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.jspecify.annotations.Nullable;
import org.pkl.commons.cli.TestReporter;
import org.pkl.core.ImportGraph;
import org.pkl.core.util.IoUtils;

public final class PluginUtils {
  private PluginUtils() {}

  /// Parses the specified source module notation into a "parsed" notation which is then used for
  /// input path tracking and as an argument for the CLI API.
  ///
  /// This method accepts the following input types:
  ///
  /// - [URI] - used as is.
  /// - [File] - used as is.
  /// - [Path] - converted to a [File]. This conversion may fail because not all [Path]s point to
  ///   the local file system.
  /// - [URL] - converted to a [URI]. This conversion may fail because [URL] allows for URLs which
  ///   are not compliant URIs.
  /// - [CharSequence] - first, converted to a string. If this string is "URI-like" (see
  ///   [IoUtils#isUriLike(String)]), then we attempt to parse it as a [URI], which may fail.
  ///   Otherwise, we attempt to parse it as a [Path], which is then converted to a [File] (both of
  ///   these operations may fail).
  /// - [FileSystemLocation] - converted to a [File] via the [FileSystemLocation#getAsFile()]
  ///   method.
  ///
  /// In case the returned value is determined to be a [URI], then this URI is first checked for
  /// whether its scheme is `file`, like `file:///example/path`. In such case, this method returns a
  /// [File] corresponding to the file path in the URI. Otherwise, a [URI] instance is returned.
  ///
  /// @throws InvalidUserDataException In case the input is none of the types described above, or
  ///   when the underlying value cannot be parsed correctly.
  public static Object parseModuleNotation(Object notation) {
    if (notation instanceof URI uri) {
      if ("file".equals(uri.getScheme())) {
        return new File(uri.getPath());
      }
      return uri;
    } else if (notation instanceof File) {
      return notation;
    } else if (notation instanceof Path path) {
      try {
        return path.toFile();
      } catch (UnsupportedOperationException e) {
        throw new InvalidUserDataException("Failed to parse Pkl module file path: " + notation, e);
      }
    } else if (notation instanceof URL url) {
      try {
        return parseModuleNotation(url.toURI());
      } catch (URISyntaxException e) {
        throw new InvalidUserDataException("Failed to parse Pkl module URI: " + notation, e);
      }
    } else if (notation instanceof CharSequence) {
      var s = notation.toString();
      if (IoUtils.isUriLike(s)) {
        try {
          return parseModuleNotation(IoUtils.toUri(s));
        } catch (URISyntaxException e) {
          throw new InvalidUserDataException("Failed to parse Pkl module URI: " + s, e);
        }
      } else {
        try {
          return Paths.get(s).toFile();
        } catch (InvalidPathException | UnsupportedOperationException e) {
          throw new InvalidUserDataException("Failed to parse Pkl module file path: " + s, e);
        }
      }
    } else if (notation instanceof FileSystemLocation location) {
      return location.getAsFile();
    } else {
      throw new InvalidUserDataException(
          "Unsupported value of type "
              + notation.getClass()
              + " used as a module path: "
              + notation);
    }
  }

  /// Converts either a file or a URI to a URI. We convert a relative file to a URI via the
  /// [IoUtils#createUri(String)] because other ways of conversion can make relative paths into
  /// absolute URIs, which may break module loading.
  public static URI parsedModuleNotationToUri(Object notation) {
    if (notation instanceof File file) {
      if (file.isAbsolute()) {
        return file.toPath().toUri();
      }
      return IoUtils.createUri(IoUtils.toNormalizedPathString(file.toPath()));
    } else if (notation instanceof URI uri) {
      return uri;
    }
    throw new IllegalArgumentException("Invalid parsed module notation: " + notation);
  }

  public static URI parseModuleNotationToUri(Object m) {
    var parsed1 = PluginUtils.parseModuleNotation(m);
    return parsedModuleNotationToUri(parsed1);
  }

  /// Parses the list of file-scheme transitive imports from the JSON output file produced by an
  /// analyze imports task. Returns an empty list if the file does not exist. Throws a
  /// [RuntimeException] if the file exists but cannot be read or parsed, so that upstream errors
  /// are not silently lost.
  ///
  /// The automatically-created `GatherImports` tasks always write JSON, so this method assumes JSON
  /// format and should only be called for those tasks.
  ///
  /// @param outputFile the output file produced by the analyze imports task
  /// @return the list of file-based transitive import paths
  public static List<File> parseTransitiveFiles(RegularFile outputFile) {
    if (!outputFile.getAsFile().exists()) {
      return Collections.emptyList();
    }
    try {
      var contents = Files.readString(outputFile.getAsFile().toPath());
      var importGraph = ImportGraph.parseFromJson(contents);
      var imports = importGraph.resolvedImports().values();
      return imports.stream()
          .filter(it -> it.getScheme().equalsIgnoreCase("file"))
          .map(File::new)
          .toList();
    } catch (Exception e) {
      throw new RuntimeException(
          "Failed to parse transitive imports from " + outputFile.getAsFile(), e);
    }
  }

  /// Equivalent to `provider.map(it -> f.apply(it)).getOrNull()`.
  ///
  /// This function is necessary because in some cases doing `someProvider.map(...).getOrNull()` may
  /// trigger validation errors inside Gradle, when `someProvider` is derived from a property.
  public static <T, U> @Nullable U mapAndGetOrNull(Provider<T> provider, Function<T, U> f) {
    @Nullable T value = provider.getOrNull();
    return value == null ? null : f.apply(value);
  }

  public static TestReporter toTestReporter(Provider<String> input) {
    var inputStr = input.getOrNull();
    if (inputStr == null) {
      return TestReporter.getDefault();
    }
    try {
      return TestReporter.valueOf(inputStr.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      var sb = new StringBuilder("Invalid test reporter: '");
      sb.append(inputStr).append("'. ");
      sb.append("Valid reporters: ");
      var isFirst = true;
      // `enumEntries()` is not available in Kotlin versions below 1.8
      //noinspection EnumValuesSoftDeprecateInJava
      for (var value : TestReporter.values()) {
        if (isFirst) {
          isFirst = false;
        } else {
          sb.append(", ");
        }
        sb.append('\'').append(value.toString().toLowerCase(Locale.ROOT)).append('\'');
      }
      sb.append(".");
      throw new InvalidUserDataException(sb.toString());
    }
  }
}
