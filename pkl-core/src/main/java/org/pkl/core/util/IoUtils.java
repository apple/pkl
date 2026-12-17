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
package org.pkl.core.util;

import com.oracle.truffle.api.TruffleOptions;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PklBugException;
import org.pkl.core.Platform;
import org.pkl.core.SecurityManager;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.externalreader.ExternalReaderProcessException;
import org.pkl.core.module.ModuleKey;
import org.pkl.core.packages.PackageLoadError;
import org.pkl.core.runtime.ReaderBase;
import org.pkl.core.runtime.VmContext;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.util.GlobResolver.InvalidGlobPatternException;

public final class IoUtils {
  // Don't match paths like `C:\`, which are drive letters on Windows.
  private static final Pattern uriLike = Pattern.compile("[\\w+.-]+:[^\\\\].*");

  public static final Pattern windowsDriveLetterLike = Pattern.compile("[a-zA-Z]:.*");

  private static final Pattern headerNameLike = Pattern.compile("[a-zA-Z0-9!#$%&'*+-.^_`|~]+");

  private static final Pattern headerValueLike =
      Pattern.compile("[\\t\\u0020-\\u007E\\u0080-\\u00FF]*");

  public static final Pattern doubleStarGlob;

  static {
    try {
      doubleStarGlob = GlobResolver.toRegexPattern("**");
    } catch (InvalidGlobPatternException e) {
      throw PklBugException.unreachableCode();
    }
  }

  // keep in sync with stdlib `EvaluatorSettings.ReservedHttpHeaderName`
  private static final String[] reservedHeaderNames = {
    "connection",
    "keep-alive",
    "content-length",
    "expect",
    "host",
    "upgrade",
    "te",
    "transfer-encoding",
    "trailer"
  };

  // keep in sync with stdlib `EvaluatorSettings.reservedHttpHeaderPrefix`
  private static final String[] reservedHeaderPrefixes = {"proxy-", "sec-"};

  private static final Pattern DOT_SEGMENT = Pattern.compile("\\.|%2[eE]");
  private static final Pattern DOT_DOT_SEGMENT = Pattern.compile("(?:\\.|%2[eE]){2}");
  private static final Pattern PATH_SEPARATOR = Pattern.compile("/|%2[fF]");

  private IoUtils() {}

  public static URL toUrl(URI uri) throws IOException {
    try {
      return uri.toURL();
    } catch (Error e) {
      // best we can do for now
      // rely on caller to provide context, e.g., the requested module URI
      if (e.getClass().getName().equals("com.oracle.svm.core.jdk.UnsupportedFeatureError")) {
        throw new IOException("Unsupported protocol: " + uri.getScheme());
      }

      throw e;
    }
  }

  /** Checks whether the given string is "URI-like", i.e. matches a pattern like {@code foo:bar}. */
  public static boolean isUriLike(String str) {
    return uriLike.matcher(str).matches();
  }

  public static boolean isWindowsAbsolutePath(String str) {
    return windowsDriveLetterLike.matcher(str).matches();
  }

  /**
   * Converts the given string to a {@link URI}. This method MUST be used for constructing module
   * and resource URIs. Unlike {@code new URI(str)}, it correctly escapes paths of relative URIs.
   */
  public static URI toUri(String str) throws URISyntaxException {
    if (isUriLike(str)) {
      return new URI(str);
    }
    return new URI(null, null, str, null);
  }

  /** Converts a URI to a Path, normalizing any non-ASCII characters. */
  public static Path pathOf(URI uri) {
    // Path.of(URI) throws on non-ASCII characters so the module URI here must be normalized to
    // ASCII
    // Unfortunately there's no way to go from URI -> ASCII URI directly
    // so this must transform URI -> ASCII String -> ASCII URI
    try {
      return Path.of(new URI(uri.toASCIIString()));
    } catch (URISyntaxException e) {
      // impossible to get here; we started from a valid URI to begin with
      throw PklBugException.unreachableCode();
    }
  }

  /** Like {@link #toUri(String)}, except without checked exceptions. */
  public static URI createUri(String str) {
    try {
      return toUri(str);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    }
  }

  public static URI stripFragment(URI uri) {
    try {
      return new URI(
          uri.getScheme(),
          uri.getUserInfo(),
          uri.getHost(),
          uri.getPort(),
          uri.getPath(),
          uri.getQuery(),
          null);
    } catch (URISyntaxException e) {
      throw PklBugException.unreachableCode();
    }
  }

  public static String readString(URL url) throws IOException {
    if (HttpUtils.isHttpUrl(url)) {
      throw new IllegalArgumentException("Should use HTTP client to GET " + url);
    }
    try (var stream = url.openStream()) {
      return readString(stream);
    }
  }

  public static String readString(InputStream inputStream) throws IOException {
    return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
  }

  public static byte[] readBytes(URI uri) throws IOException {
    if (HttpUtils.isHttpUrl(uri)) {
      throw new IllegalArgumentException("Should use HTTP client to GET " + uri);
    }
    try (var stream = IoUtils.toUrl(uri).openStream()) {
      return stream.readAllBytes();
    }
  }

  public static String readString(Reader reader) throws IOException {
    var builder = new StringBuilder();
    var bytesRead = 0;
    var buffer = new char[8 * 1024];
    while ((bytesRead = reader.read(buffer, 0, buffer.length)) != -1) {
      builder.append(buffer, 0, bytesRead);
    }
    return builder.toString();
  }

  public static String readClassPathResourceAsString(Class<?> clazz, String path)
      throws IOException {
    // use Class.getResourceAsStream() instead of ClassLoader.getResourceAsStream()
    // because AOT doesn't support class loaders
    var inputStream = clazz.getResourceAsStream(path);
    if (inputStream == null) {
      throw new IOException(String.format("Cannot find class path resource `%s`.", path));
    }
    try (inputStream) {
      return readString(inputStream);
    }
  }

  public static void zipDirectory(Path sourceDir, Path targetFile) throws IOException {
    try (var zipStream = new ZipOutputStream(Files.newOutputStream(targetFile))) {
      Files.walkFileTree(
          sourceDir,
          new SimpleFileVisitor<>() {
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                throws IOException {
              var relativePath = relativize(file, sourceDir);
              zipStream.putNextEntry(new ZipEntry(toNormalizedPathString(relativePath)));
              Files.copy(file, zipStream);
              zipStream.closeEntry();
              return FileVisitResult.CONTINUE;
            }
          });
    }
  }

  // not stored to avoid build-time initialization by native-image
  public static Path getCurrentWorkingDir() {
    return Path.of(System.getProperty("user.dir"));
  }

  // not stored to avoid build-time initialization by native-image
  public static Path getLegacyPklHomeDir() {
    return Path.of(System.getProperty("user.home"), ".pkl");
  }

  public static @Nullable Path getSystemModuleCacheDir() {
    return BaseDirectories.cache.getHome();
  }

  public static Path getSystemSettingsFile() {
    var path = BaseDirectories.config.firstMatchingPath("settings.pkl", Files::exists);
    if (path == null) {
      return getLegacyPklHomeDir().resolve("settings.pkl");
    }
    return path;
  }

  public static Path getSystemCaCertsDir() {
    var path = BaseDirectories.config.firstMatchingPath("cacerts", Files::isDirectory);
    if (path == null) {
      return getLegacyPklHomeDir().resolve("cacerts");
    }
    return path;
  }

  // not stored to avoid build-time initialization by native-image
  public static @Nullable Path getReplHistoryFile() {
    return BaseDirectories.state.resolveHome("repl-history");
  }

  // not stored to avoid build-time initialization by native-image
  @SuppressWarnings("SystemGetProperty")
  public static String getLineSeparator() {
    return System.getProperty("line.separator");
  }

  public static Boolean isWindows() {
    return Platform.current().operatingSystem().name().equals("Windows");
  }

  public static String getName(String path) {
    var lastSep = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
    return path.substring(lastSep + 1);
  }

  public static String getName(Path path) {
    return getName(path.toString());
  }

  public static String getNameWithoutExtension(String path) {
    var lastSep = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
    var lastDot = path.lastIndexOf('.');
    return lastDot == -1 || lastDot < lastSep
        ? path.substring(lastSep + 1)
        : path.substring(lastSep + 1, lastDot);
  }

  public static String takeLastSegment(String name, char separator) {
    var lastSep = name.lastIndexOf(separator);
    return name.substring(lastSep + 1);
  }

  public static String dropLastSegment(String name, char separator) {
    var lastSep = name.lastIndexOf(separator);
    return lastSep == -1 ? name : name.substring(0, lastSep);
  }

  public static @Nullable Path toPath(URI uri) {
    if (!uri.isAbsolute()) {
      throw new IllegalArgumentException("Expected absolute URI, but got: " + uri);
    }

    try {
      return Path.of(uri);
    } catch (IllegalArgumentException | FileSystemNotFoundException e) {
      return null;
    }
  }

  private static String doInferModuleName(URI moduleUri) {
    var path = moduleUri.getPath();
    if (path == null) { // equivalent to `URI.isOpaque()`
      // convention: take last segment of dot-separated name
      // after stripping any colon-separated version number
      return takeLastSegment(dropLastSegment(moduleUri.getSchemeSpecificPart(), ':'), '.');
    }
    return getNameWithoutExtension(path);
  }

  public static String inferModuleName(ModuleKey moduleKey) {
    var moduleUri = moduleKey.getUri();
    if ("jar".equalsIgnoreCase(moduleUri.getScheme())) {
      var uriString = moduleUri.toString();
      var index = getExclamationMarkIndex(uriString);
      var path = uriString.substring(index + 1);

      return getNameWithoutExtension(path);
    }

    if (moduleKey.hasFragmentPaths()) {
      var fragment = moduleUri.getFragment();
      return getNameWithoutExtension(fragment);
    }

    return doInferModuleName(moduleUri);
  }

  public static URI ensurePathEndsWithSlash(URI uri) {
    try {
      // opaque uris don't have a path
      if (uri.isOpaque()) return uri;

      // nothing to do
      if (uri.getPath().endsWith("/")) return uri;

      return new URI(
          uri.getScheme(),
          uri.getUserInfo(),
          uri.getHost(),
          uri.getPort(),
          uri.getPath() + '/',
          uri.getQuery(),
          uri.getFragment());
    } catch (URISyntaxException e) {
      // adding a trailing slash should never cause this exception
      throw new AssertionError(e);
    }
  }

  public static URI resolve(ReaderBase reader, URI baseUri, String importUri) {
    return resolve(reader, baseUri, createUri(importUri));
  }

  public static URI resolve(ReaderBase reader, URI baseUri, URI importUri) {
    if (reader.hasFragmentPaths() && !importUri.isAbsolute() && importUri.getPath() != null) {
      var fragment = baseUri.getFragment();
      var newFragment = resolve(createUri(fragment), importUri);
      return stripFragment(baseUri).resolve("#" + newFragment);
    }
    return resolve(baseUri, importUri);
  }

  private static URI resolveTripleDotImport(
      SecurityManager securityManager, ModuleKey moduleKey, String tripleDotPath)
      throws IOException, SecurityManagerException, ExternalReaderProcessException {
    var moduleKeyUri = moduleKey.getUri();
    if (!moduleKey.isLocal() || !moduleKey.hasHierarchicalUris()) {
      throw new VmExceptionBuilder()
          .evalError("cannotResolveTripleDotImports", moduleKeyUri)
          .build();
    }
    var currentPath =
        moduleKey.hasFragmentPaths() ? moduleKeyUri.getFragment() : moduleKeyUri.getPath();
    var effectiveImportPath =
        tripleDotPath.isEmpty()
            ? currentPath.substring(currentPath.lastIndexOf('/') + 1)
            : tripleDotPath;

    var index = currentPath.lastIndexOf('/');
    index = currentPath.lastIndexOf('/', index - 1);
    var basePath = currentPath;
    while (index > 0) {
      basePath = basePath.substring(0, index + 1);
      var candidatePath = basePath + effectiveImportPath;
      // make sure triple-dot cannot resolve to the same path.
      var candidateUri = resolve(moduleKey, moduleKeyUri, candidatePath);
      if (!candidatePath.equals(currentPath)
          && moduleKey.hasElement(securityManager, candidateUri)) {
        return fixTripleSlashUri(moduleKeyUri, candidateUri);
      }
      index = basePath.lastIndexOf('/', index - 1);
    }
    var candidatePath = '/' + effectiveImportPath;
    var candidateUri = resolve(moduleKey, moduleKeyUri, candidatePath);
    if (!candidatePath.equals(currentPath) && moduleKey.hasElement(securityManager, candidateUri)) {
      return fixTripleSlashUri(moduleKeyUri, candidateUri);
    }
    throw new FileNotFoundException();
  }

  public static Pair<String, String> parseDependencyNotation(String importPath) {
    var idx = importPath.indexOf('/');
    if (idx == -1) {
      // treat named dependency without a subpath as the root path.
      // i.e. resolve to `@foo` to `package://example.com/foo@1.0.0#/`
      return Pair.of(importPath.substring(1), "/");
    }
    return Pair.of(importPath.substring(1, idx), importPath.substring(idx));
  }

  private static URI resolveProjectDependency(ModuleKey moduleKey, String notation)
      throws IOException, ExternalReaderProcessException {
    var parsed = parseDependencyNotation(notation);
    var name = parsed.getFirst();
    var path = parsed.getSecond();
    var projectDependenciesManager = VmContext.get(null).getProjectDependenciesManager();
    if (!moduleKey.hasHierarchicalUris() && projectDependenciesManager != null) {
      throw new PackageLoadError(
          "cannotResolveDependencyWithoutHierarchicalUris",
          projectDependenciesManager.getProjectFileUri());
    }
    if (projectDependenciesManager == null
        || !projectDependenciesManager.hasUri(moduleKey.getUri())) {
      throw new PackageLoadError("cannotResolveDependencyNoProject");
    }
    var dependency = projectDependenciesManager.getDependencies().get(name);
    if (dependency != null) {
      return dependency.getPackageUri().toPackageAssetUri(path).getUri();
    }
    throw new PackageLoadError("cannotFindDependencyInProject", name);
  }

  /**
   * Normalizes {@code uri} for the purpose of security checks.
   *
   * <p>In hierarchical URIs of any scheme, removes {@code .} and {@code ..} path segments, and
   * treats {@code %2E} as equivalent to {@code .}. {@code .} is an unreserved character, so a
   * percent-encoded {@code .} is equivalent to a literal one (RFC 3986, section 6.2.2.2). All other
   * parts of the URI are left as is. In particular, {@code %2F} is not treated as a path separator,
   * because it might be distinct from {@code /} (for example, in HTTP).
   *
   * <p>For {@code file:} URIs, also treats {@code %2F} as equivalent to {@code /}, because file
   * systems do.
   *
   * <p>For {@code package:} and {@code projectpackage:} URIs, also normalizes the path of the asset
   * in the fragment, treating {@code %2E} and {@code %2F} the same way as for {@code file:} URIs.
   *
   * <p>For {@code jar:} URIs, only the URI of the archive is normalized. The path within the
   * archive is left as is, because zip file systems treat {@code ..} as a verbatim name.
   */
  public static URI normalizeUri(URI uri, boolean hasHierarchicalUris) {
    var scheme = uri.getScheme();
    if ("jar".equalsIgnoreCase(scheme)) {
      return normalizeJarUri(uri);
    }
    if ("file".equalsIgnoreCase(scheme)) {
      return normalizeUriPath(uri, true);
    }
    if ("package".equalsIgnoreCase(scheme) || "projectpackage".equalsIgnoreCase(scheme)) {
      return normalizePackageUri(uri);
    }
    if (hasHierarchicalUris) {
      return normalizeUriPath(uri, false);
    }
    return uri;
  }

  private static URI normalizePackageUri(URI uri) {
    var assetPath = uri.getRawFragment();
    if (assetPath == null || !assetPath.startsWith("/")) {
      return uri;
    }
    var normalizedPath = normalizeRawPath(assetPath, true);
    if (normalizedPath.equals(uri.getRawFragment())) {
      return uri;
    }
    var uriString = uri.toString();
    var hashIndex = uriString.indexOf('#');
    return URI.create(uriString.substring(0, hashIndex) + "#" + normalizedPath);
  }

  /**
   * Normalizes the path of {@code uri}.
   *
   * @param decodeSlash whether to treat {@code %2F} as a path separator
   */
  private static URI normalizeUriPath(URI uri, boolean decodeSlash) {
    if (uri.isOpaque() || uri.getScheme() == null) {
      return uri;
    }
    // Use string builder instead of component-wise accessors/constructors because component-wise
    // will re-encode (e.g. turn %2F into `/`), and can fail for unusual authorities.
    var uriString = uri.toString();
    var rawPath = uri.getRawPath();
    var pathStart = uriString.indexOf(':') + 1;
    var hasAuthority = uriString.startsWith("//", pathStart);
    if (hasAuthority) {
      var rawAuthority = uri.getRawAuthority();
      pathStart += 2 + (rawAuthority == null ? 0 : rawAuthority.length());
    }
    assert uriString.startsWith(rawPath, pathStart);
    var normalizedPath = normalizeRawPath(rawPath, decodeSlash);
    if (normalizedPath.equals(rawPath)) {
      return uri;
    }
    var sb = new StringBuilder(uriString.substring(0, pathStart));
    if (!hasAuthority && normalizedPath.startsWith("//")) {
      // avoid the path being misinterpreted as an authority
      sb.append("/.");
    }
    sb.append(normalizedPath);
    var pathEnd = pathStart + rawPath.length();
    sb.append(uriString, pathEnd, uriString.length());
    return URI.create(sb.toString());
  }

  /** Normalizes the URI of the archive of {@code jar:<archive-uri>!/<path-in-archive>}. */
  private static URI normalizeJarUri(URI uri) {
    var uriString = uri.toString();
    var index = uriString.indexOf("!/");
    if (index == -1) {
      return uri;
    }
    var archiveUri = URI.create(uriString.substring(uri.getScheme().length() + 1, index));
    var normalizedArchiveUri = normalizeUri(archiveUri, true);
    if (normalizedArchiveUri.equals(archiveUri)) {
      return uri;
    }
    return URI.create(uri.getScheme() + ":" + normalizedArchiveUri + uriString.substring(index));
  }

  /** Returns `<archive-uri>` from `jar:<archive-uri>!/<path-in-archive>`. */
  public static URI getArchiveUriFromJarUri(URI uri) {
    var uriString = uri.getSchemeSpecificPart();
    var index = uriString.indexOf("!/");
    if (index == -1) return uri;
    return URI.create(uriString.substring(0, index));
  }

  /**
   * Removes {@code .} and {@code ..} segments from a raw (percent-encoded) path.
   *
   * <p>Segments written as {@code %2e} are treated as dots, because readers decode the path before
   * using it. All other segments are kept verbatim. A {@code ..} that cannot be resolved is kept,
   * so the result does not match patterns it shouldn't.
   *
   * <p>If {@code decodeSlash} is true, treats either {@code /} or {@code %2F} as the path
   * separator, and replaces {@code %2F} with {@code /}. Otherwise, {@code %2F} is kept as is.
   *
   * <p>Don't need to treat {@code %5F} ({@code \}) as a slash on Windows; we reject any {@code \}
   * as a path separator (see {@code org.pkl.core.module.ModuleKeys.File#resolve}).
   */
  static String normalizeRawPath(String rawPath, boolean decodeSlash) {
    var isAbsolute = rawPath.startsWith("/");
    var rawSegments = (isAbsolute ? rawPath.substring(1) : rawPath);
    var segments = decodeSlash ? PATH_SEPARATOR.split(rawSegments, -1) : rawSegments.split("/", -1);
    var result = new ArrayList<String>(segments.length);
    for (var i = 0; i < segments.length; i++) {
      var segment = segments[i];
      var isLast = i == segments.length - 1;
      if (DOT_SEGMENT.matcher(segment).matches()) {
        if (isLast) result.add("");
      } else if (DOT_DOT_SEGMENT.matcher(segment).matches()) {
        if (!result.isEmpty()
            && !DOT_DOT_SEGMENT.matcher(result.get(result.size() - 1)).matches()) {
          result.remove(result.size() - 1);
        } else {
          result.add(segment);
        }
        if (isLast) result.add("");
      } else {
        result.add(segment);
      }
    }
    return (isAbsolute ? "/" : "") + String.join("/", result);
  }

  /**
   * Resolves {@code importUri} against the module key.
   *
   * <p>When {@code importUri} contains a triple-dot, it is resolved if the module key returns true
   * for both {@link ModuleKey#isLocal()} and {@link ModuleKey#hasHierarchicalUris()}. Otherwise, an
   * error is thrown.
   *
   * <p>When {@code importUri} starts with a {@code @}, it is resolved if the module key supports
   * dependency notation ()
   */
  public static URI resolve(SecurityManager securityManager, ModuleKey moduleKey, URI importUri)
      throws URISyntaxException,
          IOException,
          SecurityManagerException,
          ExternalReaderProcessException {
    if (importUri.isAbsolute()) {
      return moduleKey.resolveUri(importUri);
    }
    var tripleDotPath = parseTripleDotPath(importUri);
    if (tripleDotPath != null) {
      return resolveTripleDotImport(securityManager, moduleKey, tripleDotPath);
    }
    var moduleScheme = moduleKey.getUri().getScheme();
    var isPackage =
        moduleScheme.equalsIgnoreCase("package") || moduleScheme.equalsIgnoreCase("projectpackage");
    var relativePart = importUri.getSchemeSpecificPart();
    // Special-case handling of project dependencies.
    // We'll allow the Package and ProjectPackage module keys to resolve dependency notation on
    // their own.
    if (relativePart.startsWith("@") && !isPackage) {
      return resolveProjectDependency(moduleKey, relativePart);
    }
    return moduleKey.resolveUri(importUri);
  }

  public static URI resolve(URI baseUri, URI newUri) {
    if (newUri.isAbsolute()) return newUri;

    var scheme = baseUri.getScheme();

    // Support resolving relative URI against base URI
    // of the form "jar:file:///some/archive.zip!/foo/bar.pkl".
    // See: https://bugs.openjdk.java.net/browse/JDK-8020755
    if ("jar".equalsIgnoreCase(scheme)) {
      var baseUriString = baseUri.toString();
      var index = getExclamationMarkIndex(baseUriString);
      var jarUri = baseUriString.substring(0, index + 1);
      var jarPath = baseUriString.substring(index + 1);
      var resolvedPath = resolve(URI.create(jarPath), newUri);
      return URI.create(jarUri + resolvedPath);
    }

    return fixTripleSlashUri(baseUri, baseUri.resolve(newUri));
  }

  public static URI resolve(URI uri, String str) {
    try {
      return resolve(uri, toUri(str));
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException(e.getMessage(), e);
    }
  }

  // URI.relativize won't construct relative paths containing `..`.
  // Can't use Path.relativize because certain URI characters will throw InvalidPathException
  // on Windows.
  public static URI relativize(URI uri, URI base) {
    if (uri.isOpaque()
        || base.isOpaque()
        || !Objects.equals(uri.getScheme(), base.getScheme())
        || !Objects.equals(uri.getAuthority(), base.getAuthority())) {
      return uri;
    }
    var uriPath = uri.normalize().getPath();
    var basePath = base.normalize().getPath();
    try {
      if (basePath.isEmpty()) {
        return uri;
      }
      var uriParts = Arrays.asList(uriPath.split("/"));
      var baseParts = Arrays.asList(basePath.split("/"));
      if (!basePath.endsWith("/")) {
        // strip the last path segment of the base uri, unless it ends in a slash. `/foo/bar.pkl` ->
        // `/foo`
        baseParts = baseParts.subList(0, baseParts.size() - 1);
      }
      if (uriParts.equals(baseParts)) {
        return new URI(null, null, null, -1, "", uri.getQuery(), uri.getFragment());
      }
      var start = 0;
      while (start < Math.min(uriParts.size(), baseParts.size())) {
        if (!uriParts.get(start).equals(baseParts.get(start))) {
          break;
        }
        start++;
      }
      var uriPartsRemaining = uriParts.subList(start, uriParts.size());
      var basePartsRemaining = baseParts.subList(start, baseParts.size());
      if (basePartsRemaining.isEmpty()) {
        return new URI(
            null,
            null,
            null,
            -1,
            String.join("/", uriPartsRemaining),
            uri.getQuery(),
            uri.getFragment());
      }
      var resultingPath =
          "../".repeat(basePartsRemaining.size()) + String.join("/", uriPartsRemaining);
      return new URI(null, null, null, -1, resultingPath, uri.getQuery(), uri.getFragment());
    } catch (URISyntaxException e) {
      // Impossible; started from a valid URI to begin with.
      throw PklBugException.unreachableCode();
    }
  }

  // On Windows, `Path.relativize` will fail if the two paths have different roots.
  public static Path relativize(Path path, Path base) {
    if (isWindows()) {
      if (path.isAbsolute() && base.isAbsolute() && !path.getRoot().equals(base.getRoot())) {
        return path;
      }
    }
    return base.relativize(path);
  }

  public static boolean isWhitespace(String str) {
    return str.codePoints().allMatch(Character::isWhitespace);
  }

  /**
   * Capitalizes the first Unicode character of the given string (rather than the first character of
   * each word).
   */
  public static String capitalize(String str) {
    if (str.isEmpty()) return str;

    var cp = str.codePointAt(0);
    if (Character.isTitleCase(cp)) return str;

    var builder = new StringBuilder();
    // title case seems more appropriate than upper case
    builder.appendCodePoint(Character.toTitleCase(cp));
    builder.append(str.substring(Character.charCount(cp)));
    return builder.toString();
  }

  public static int getMaxLineLength(String str) {
    return str.lines().map(String::length).max(Comparator.naturalOrder()).orElse(0);
  }

  public static <T> ServiceLoader<T> createServiceLoader(Class<T> serviceClass) {
    if (TruffleOptions.AOT) {
      // don't use ServiceLoader.load(Class, ClassLoader)
      // because Class.getClassLoader() returns null in AOT mode
      return ServiceLoader.load(serviceClass);
    }

    // don't use ServiceLoader.load(Class)
    // because loading services from thread context class loader doesn't work inside Gradle plugins
    return ServiceLoader.load(serviceClass, IoUtils.class.getClassLoader());
  }

  // not a static field to avoid compile-time evaluation by native-image
  public static boolean isTestMode() {
    return Boolean.getBoolean("org.pkl.testMode");
  }

  public static void setTestMode() {
    System.setProperty("org.pkl.testMode", "true");
  }

  public static void setSystemProxy(URI proxyAddress) {
    // Set HTTP proxy settings to configure the certificate revocation checker, because
    // there is no other way to configure it. (see https://bugs.openjdk.org/browse/JDK-8256409)
    //
    // This only influences the behavior of the revocation checker.
    // Otherwise, proxying is handled by [ProxySelector].
    System.setProperty("http.proxyHost", proxyAddress.getHost());
    System.setProperty(
        "http.proxyPort",
        proxyAddress.getPort() == -1 ? "80" : String.valueOf(proxyAddress.getPort()));
  }

  public static @Nullable String parseTripleDotPath(URI importUri) throws URISyntaxException {
    var importScheme = importUri.getScheme();
    if (importScheme != null) return null;

    var schemeSpecificPart = importUri.getSchemeSpecificPart();
    if (!schemeSpecificPart.startsWith("...")) return null;

    if (schemeSpecificPart.length() == 3) return "";

    if (schemeSpecificPart.charAt(3) != '/' || schemeSpecificPart.length() == 4) {
      throw new URISyntaxException(
          importUri.toString(), ErrorMessages.create("invalidTripleDotSyntax"));
    }

    return schemeSpecificPart.substring(4);
  }

  public static String toUnicodeEscape(int ch) {
    var hex = Integer.toHexString(ch);
    return switch (hex.length()) {
      case 1 -> "\\u000" + hex;
      case 2 -> "\\u00" + hex;
      case 3 -> "\\u0" + hex;
      case 4 -> "\\u" + hex;
      default -> throw new IllegalArgumentException(String.valueOf(ch));
    };
  }

  public static String toHexEscape(int ch) {
    var hex = Integer.toHexString(ch);
    return switch (hex.length()) {
      case 1 -> "\\x0" + hex;
      case 2 -> "\\x" + hex;
      default -> throw new IllegalArgumentException(String.valueOf(ch));
    };
  }

  public static boolean isHexDigit(char ch) {
    return switch (ch) {
      case '0',
          '1',
          '2',
          '3',
          '4',
          '5',
          '6',
          '7',
          '8',
          '9',
          'A',
          'B',
          'C',
          'D',
          'E',
          'F',
          'a',
          'b',
          'c',
          'd',
          'e',
          'f' ->
          true;
      default -> false;
    };
  }

  public static boolean isHexDigitOrUnderscore(char ch) {
    return switch (ch) {
      case '0',
          '1',
          '2',
          '3',
          '4',
          '5',
          '6',
          '7',
          '8',
          '9',
          'A',
          'B',
          'C',
          'D',
          'E',
          'F',
          'a',
          'b',
          'c',
          'd',
          'e',
          'f',
          '_' ->
          true;
      default -> false;
    };
  }

  @SuppressWarnings("BooleanMethodIsAlwaysInverted")
  public static boolean isDecimalDigit(char ch) {
    return switch (ch) {
      case '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> true;
      default -> false;
    };
  }

  @SuppressWarnings("BooleanMethodIsAlwaysInverted")
  public static boolean isDecimalDigitOrUnderscore(char ch) {
    return switch (ch) {
      case '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '_' -> true;
      default -> false;
    };
  }

  public static boolean isNonZeroDecimalDigit(char ch) {
    return switch (ch) {
      case '1', '2', '3', '4', '5', '6', '7', '8', '9' -> true;
      default -> false;
    };
  }

  public static boolean isOctalDigit(char ch) {
    return switch (ch) {
      case '0', '1', '2', '3', '4', '5', '6', '7' -> true;
      default -> false;
    };
  }

  public static boolean isOctalDigitOrUnderscore(char ch) {
    return switch (ch) {
      case '0', '1', '2', '3', '4', '5', '6', '7', '_' -> true;
      default -> false;
    };
  }

  public static boolean isBinaryDigitOrUnderscore(char ch) {
    return switch (ch) {
      case '0', '1', '_' -> true;
      default -> false;
    };
  }

  /**
   * Fix an issue where triple-slash URI's turn into single-slash URI's when using {@link
   * URI#resolve(URI)}
   */
  public static URI fixTripleSlashUri(URI baseUri, URI newUri) {
    // `getHost()` is erroneously `null` when parsing triple-slash URIs.
    // Ensure that they are preserved during resolution.
    if (baseUri.getScheme() != null
        && baseUri.getScheme().equalsIgnoreCase(newUri.getScheme())
        && baseUri.getSchemeSpecificPart().startsWith("///")
        && newUri.getHost() == null) {
      try {
        return new URI(
            newUri.getScheme(),
            newUri.getUserInfo(),
            "",
            newUri.getPort(),
            newUri.getPath(),
            newUri.getQuery(),
            newUri.getFragment());
      } catch (URISyntaxException e) {
        throw new IllegalArgumentException(e.getMessage(), e);
      }
    }

    return newUri;
  }

  public static boolean isReservedFilenameChar(char character) {
    if (isWindows()) {
      return isReservedWindowsFilenameChar(character);
    }
    // posix; only NULL and `/` are reserved.
    return character == 0 || character == '/';
  }

  /** Tells if this character cannot be used for filenames on Windows. */
  public static boolean isReservedWindowsFilenameChar(char character) {
    return switch (character) {
      case 0,
          1,
          2,
          3,
          4,
          5,
          6,
          7,
          8,
          9,
          10,
          11,
          12,
          13,
          14,
          15,
          16,
          17,
          18,
          19,
          20,
          21,
          22,
          23,
          24,
          25,
          26,
          27,
          28,
          29,
          30,
          31,
          '<',
          '>',
          ':',
          '"',
          '\\',
          '/',
          '|',
          '?',
          '*' ->
          true;
      default -> false;
    };
  }

  /**
   * Windows reserves characters {@code <>:"\|?*} in filenames.
   *
   * <p>For any such characters, enclose their decimal character code with parentheses. Verbatim
   * {@code (} is encoded as {@code ((}.
   */
  public static String encodePath(String path) {
    if (path.isEmpty()) return path;
    var sb = new StringBuilder();
    for (var i = 0; i < path.length(); i++) {
      var character = path.charAt(i);
      if (isReservedWindowsFilenameChar(character) && character != '/') {
        sb.append('(');
        sb.append(ByteArrayUtils.toHex(new byte[] {(byte) character}));
        sb.append(")");
      } else if (character == '(') {
        sb.append("((");
      } else {
        sb.append(character);
      }
    }
    return sb.toString();
  }

  /** Returns a path string that uses unix-like path separators. */
  public static String toNormalizedPathString(Path path) {
    if (isWindows()) {
      return path.toString().replace("\\", "/");
    }
    return path.toString();
  }

  private static int getExclamationMarkIndex(String jarUri) {
    var index = jarUri.indexOf("!/");
    if (index == -1) {
      throw new IllegalArgumentException("Invalid `jar:` URI (missing `!/`): " + jarUri);
    }
    return index;
  }

  public static void validateFileUri(URI uri) throws URISyntaxException {
    if (!uri.getSchemeSpecificPart().startsWith("/")) {
      throw new URISyntaxException(uri.toString(), ErrorMessages.create("invalidOpaqueFileUri"));
    }
    if (uri.getRawAuthority() != null) {
      throw new URISyntaxException(uri.toString(), ErrorMessages.create("invalidRemoteFileUri"));
    }
  }

  public static void validateRewriteRule(URI rewrite) {
    if (!Objects.equals(rewrite.getScheme(), "http")
        && !Objects.equals(rewrite.getScheme(), "https")) {
      throw new IllegalArgumentException(
          "Rewrite rule must start with 'http://' or 'https://', but was '%s'".formatted(rewrite));
    }

    if (!rewrite.toString().endsWith("/")) {
      throw new IllegalArgumentException(
          "Rewrite rule must end with '/', but was '%s'".formatted(rewrite));
    }
  }

  private static boolean isReservedHeaderName(String headerName) {
    var normalizedHeader = headerName.toLowerCase(Locale.ROOT);
    for (var reservedHeader : reservedHeaderNames) {
      if (normalizedHeader.equals(reservedHeader)) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasReservedHeaderPrefix(String headerName) {
    var normalizedHeader = headerName.toLowerCase(Locale.ROOT);
    for (var prefix : reservedHeaderPrefixes) {
      if (normalizedHeader.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }

  // keep in sync with stdlib EvaluatorSettings.HttpHeaderName
  public static void validateHeaderName(String headerName) {
    if (isReservedHeaderName(headerName)) {
      throw new IllegalArgumentException(
          ErrorMessages.create("invalidHttpHeaderReserved", headerName));
    }

    if (hasReservedHeaderPrefix(headerName)) {
      throw new IllegalArgumentException(
          ErrorMessages.create("invalidHttpHeaderReservedPrefix", headerName));
    }

    if (!headerNameLike.matcher(headerName).matches()) {
      throw new IllegalArgumentException(ErrorMessages.create("invalidHttpHeaderName", headerName));
    }
  }

  public static void validateHeaderValue(String headerValue) {
    if (!headerValueLike.matcher(headerValue).matches()) {
      throw new IllegalArgumentException(
          ErrorMessages.create("invalidHttpHeaderValue", headerValue));
    }
    if (headerValue.length() > 4096) {
      throw new IllegalArgumentException(
          ErrorMessages.create("invalidHttpHeaderValueTooLong", headerValue));
    }
  }

  private static @Nullable String getFilenameExtension(String fileName) {
    var dotIndex = fileName.lastIndexOf('.');
    // 0 if hidden file (e.g. `.gitignore`); not an extension
    if (dotIndex == -1 || dotIndex == 0) {
      return null;
    }
    return fileName.substring(dotIndex + 1);
  }

  public static @Nullable Path findExecutableOnPath(String executable) {
    var pathEnvVar = System.getenv("PATH");
    if (pathEnvVar == null) {
      return null;
    }
    var executableExtension = getFilenameExtension(executable);
    List<String> extensions;
    if (executableExtension != null || !isWindows()) {
      extensions = List.of("");
    } else {
      extensions = List.of(".exe", ".cmd", ".bat", ".com");
    }
    var pathDirs = pathEnvVar.split(File.pathSeparator);
    for (var dir : pathDirs) {
      for (var extension : extensions) {
        var candidate = Path.of(dir, executable + extension);
        if (Files.exists(candidate) && Files.isExecutable(candidate)) {
          return candidate;
        }
      }
    }
    return null;
  }

  public static URI fixFileUri(URI uri) {
    if ("file".equals(uri.getScheme()) && !uri.getSchemeSpecificPart().startsWith("//")) {
      return URI.create("file://" + uri.getSchemeSpecificPart());
    }
    return uri;
  }
}
