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
package org.pkl.core.util.url;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import org.jspecify.annotations.Nullable;
import org.pkl.core.util.ErrorMessages;

/**
 * A parser for <a href="https://www.rfc-editor.org/rfc/rfc3986">RFC 3986</a> URI references.
 *
 * <p>Both shapes of {@code URI-reference} (section 4.1) are accepted: a {@code URI}, which states a
 * scheme, and a {@code relative-ref}, which does not.
 *
 * <p>Reference resolution is not part of parsing; see {@link #resolve}.
 *
 * <p>An IPv6 address may carry the zone identifier of <a
 * href="https://www.rfc-editor.org/rfc/rfc6874">RFC 6874</a>, as in {@code [fe80::1%25eth0]}..
 */
@SuppressWarnings("JavadocLinkAsPlainText")
public final class UrlParser {
  private UrlParser() {}

  /**
   * The components of a URI reference, each percent-encoded, so that it holds nothing that cannot
   * appear literally in it.
   *
   * <p>{@code scheme} is {@code null} for a relative reference. {@code host} is {@code null} when
   * the reference has no authority. {@code userInfo} and {@code port} are only ever set alongside a
   * host.
   */
  public record Parsed(
      @Nullable String scheme,
      @Nullable String userInfo,
      @Nullable String host,
      @Nullable String port,
      String path,
      @Nullable String query,
      @Nullable String fragment) {

    /** Serializes these components (section 5.3). */
    @TruffleBoundary
    public String serialize() {
      var sb = new StringBuilder();
      if (scheme != null) {
        sb.append(scheme).append(':');
      }
      if (host != null) {
        sb.append("//").append(serializeAuthority(userInfo, host, port));
      }
      sb.append(path);
      if (query != null) {
        sb.append('?').append(query);
      }
      if (fragment != null) {
        sb.append('#').append(fragment);
      }
      return sb.toString();
    }

    public @Nullable String authority() {
      return host == null ? null : serializeAuthority(userInfo, host, port);
    }
  }

  /** Serializes an authority (section 3.2) from its percent-encoded components. */
  @TruffleBoundary
  static String serializeAuthority(@Nullable String userInfo, String host, @Nullable String port) {
    var sb = new StringBuilder();
    if (userInfo != null) {
      sb.append(userInfo).append('@');
    }
    sb.append(host);
    if (port != null) {
      sb.append(':').append(port);
    }
    return sb.toString();
  }

  // Parsing (https://www.rfc-editor.org/rfc/rfc3986#section-3)

  /** The outcome of parsing. */
  sealed interface Result {
    record Success(Parsed url) implements Result {}

    record Failure(String hint) implements Result {}
  }

  private static @Nullable String encodeOptional(@Nullable String component, IntPredicate allowed) {
    return component == null ? null : PercentEncoder.encode(component, allowed);
  }

  /**
   * Parses {@code input} as a URI reference, percent-encoding whatever its components cannot hold
   * literally.
   */
  static Result parse(String input) {
    return parseAsWritten(input, true);
  }

  private static Result parseAsWritten(String input, boolean encode) {
    var length = input.length();

    // scheme = ALPHA *( ALPHA / DIGIT / "+" / "-" / "." ) ":"
    // Absent a scheme, this is a relative reference and any ":" belongs to the path.
    String scheme = null;
    var pointer = 0;
    if (length > 0 && PercentEncoder.isAlpha(input.charAt(0))) {
      var end = 1;
      while (end < length && isSchemeChar(input.charAt(end))) {
        end++;
      }
      if (end < length && input.charAt(end) == ':') {
        scheme = input.substring(0, end);
        pointer = end + 1;
      }
    }

    // authority = [ userinfo "@" ] host [ ":" port ]
    String userInfo = null;
    String host = null;
    String port = null;
    if (input.startsWith("//", pointer)) {
      pointer += 2;
      var end = pointer;
      while (end < length && !isAuthorityTerminator(input.charAt(end))) {
        end++;
      }
      var authority = input.substring(pointer, end);
      pointer = end;

      // the userinfo runs to the last "@", because "@" cannot appear literally in a host
      var at = authority.lastIndexOf('@');
      if (at >= 0) {
        userInfo = authority.substring(0, at);
        var failure = percentEncodingFailure(userInfo);
        if (failure != null) {
          return failure;
        }
      }
      host = authority.substring(at + 1);

      var colon = portSeparator(host);
      if (colon >= 0) {
        port = host.substring(colon + 1);
        host = host.substring(0, colon);
        if (!isPort(port)) {
          return new Result.Failure("The port `" + port + "` can only hold digits.");
        }
      }
      var failure = hostFailure(host);
      if (failure != null) {
        return failure;
      }
    }

    var pathEnd = pointer;
    while (pathEnd < length && input.charAt(pathEnd) != '?' && input.charAt(pathEnd) != '#') {
      pathEnd++;
    }
    var path = input.substring(pointer, pathEnd);
    var pathFailure = pathFailure(path, scheme != null, host != null);
    if (pathFailure != null) {
      return pathFailure;
    }
    pointer = pathEnd;

    String query = null;
    if (pointer < length && input.charAt(pointer) == '?') {
      var end = input.indexOf('#', pointer + 1);
      if (end < 0) {
        end = length;
      }
      query = input.substring(pointer + 1, end);
      var failure = percentEncodingFailure(query);
      if (failure != null) {
        return failure;
      }
      pointer = end;
    }

    String fragment = null;
    if (pointer < length && input.charAt(pointer) == '#') {
      fragment = input.substring(pointer + 1);
      var failure = percentEncodingFailure(fragment);
      if (failure != null) {
        return failure;
      }
    }

    if (encode) {
      return new Result.Success(
          new Parsed(
              scheme,
              encodeOptional(userInfo, PercentEncoder.USERINFO),
              // an IP literal has already been validated, and none of its characters may be encoded
              host == null || isIpLiteral(host)
                  ? host
                  : PercentEncoder.encode(host, PercentEncoder.REG_NAME),
              port,
              PercentEncoder.encode(path, PercentEncoder.PATH),
              encodeOptional(query, PercentEncoder.QUERY_OR_FRAGMENT),
              encodeOptional(fragment, PercentEncoder.QUERY_OR_FRAGMENT)));
    }
    return new Result.Success(new Parsed(scheme, userInfo, host, port, path, query, fragment));
  }

  // Reference resolution (https://www.rfc-editor.org/rfc/rfc3986#section-5.2.2)

  /**
   * Resolves {@code ref} against {@code base}.
   *
   * <p>This is the strict form of the transform, which never reinterprets a reference that repeats
   * the base's scheme as a relative one.
   *
   * <p>{@code base} is expected to state a scheme, as section 5.1 requires. Resolving against one
   * that does not is not defined, and would only produce another relative reference.
   */
  public static Parsed resolve(Parsed base, Parsed ref) {
    if (ref.scheme() != null) {
      return new Parsed(
          ref.scheme(),
          ref.userInfo(),
          ref.host(),
          ref.port(),
          removeDotSegments(ref.path(), ref.host() != null),
          ref.query(),
          ref.fragment());
    }
    if (ref.host() != null) {
      return new Parsed(
          base.scheme(),
          ref.userInfo(),
          ref.host(),
          ref.port(),
          removeDotSegments(ref.path()),
          ref.query(),
          ref.fragment());
    }
    String path;
    String query;
    if (ref.path().isEmpty()) {
      path = base.path();
      query = ref.query() != null ? ref.query() : base.query();
    } else {
      path =
          removeDotSegments(
              ref.path().charAt(0) == '/' ? ref.path() : merge(base, ref.path()),
              base.host() != null);
      query = ref.query();
    }
    return new Parsed(
        base.scheme(), base.userInfo(), base.host(), base.port(), path, query, ref.fragment());
  }

  /** https://www.rfc-editor.org/rfc/rfc3986#section-5.2.3 */
  private static String merge(Parsed base, String path) {
    if (base.host() != null && base.path().isEmpty()) {
      return "/" + path;
    }
    var lastSlash = base.path().lastIndexOf('/');
    return lastSlash < 0 ? path : base.path().substring(0, lastSlash + 1) + path;
  }

  private static String removeDotSegments(String path, boolean hasAuthority) {
    var result = removeDotSegments(path);
    return !hasAuthority && result.startsWith("//") ? "/." + result : result;
  }

  /** https://www.rfc-editor.org/rfc/rfc3986#section-5.2.4 */
  static String removeDotSegments(String path) {
    var out = new StringBuilder(path.length());
    var length = path.length();
    var pointer = 0;
    while (pointer < length) {
      if (path.startsWith("../", pointer)) {
        pointer += 3;
      } else if (path.startsWith("./", pointer)) {
        pointer += 2;
      } else if (path.startsWith("/./", pointer)) {
        pointer += 2;
      } else if (pointer + 2 == length && path.startsWith("/.", pointer)) {
        out.append('/');
        pointer = length;
      } else if (path.startsWith("/../", pointer)) {
        removeLastSegment(out);
        pointer += 3;
      } else if (pointer + 3 == length && path.startsWith("/..", pointer)) {
        removeLastSegment(out);
        out.append('/');
        pointer = length;
      } else if (pointer + 1 == length && path.charAt(pointer) == '.') {
        pointer = length;
      } else if (pointer + 2 == length && path.startsWith("..", pointer)) {
        pointer = length;
      } else {
        // move the first segment, along with any leading "/", to the output
        var end = path.indexOf('/', path.charAt(pointer) == '/' ? pointer + 1 : pointer);
        if (end < 0) {
          end = length;
        }
        out.append(path, pointer, end);
        pointer = end;
      }
    }
    return out.toString();
  }

  private static void removeLastSegment(StringBuilder out) {
    var lastSlash = out.lastIndexOf("/");
    out.setLength(Math.max(lastSlash, 0));
  }

  // Derived views

  /** The percent-decoded segments of {@code path}. */
  @TruffleBoundary
  public static List<String> segments(String path) {
    if (path.isEmpty()) {
      return List.of();
    }
    var segments = new ArrayList<String>();
    var start = path.charAt(0) == '/' ? 1 : 0;
    while (true) {
      var slash = path.indexOf('/', start);
      if (slash < 0) {
        segments.add(PercentEncoder.decode(path.substring(start)));
        return segments;
      }
      segments.add(PercentEncoder.decode(path.substring(start, slash)));
      start = slash + 1;
    }
  }

  /**
   * The percent-decoded parameters of {@code query}, which is read as {@code
   * application/x-www-form-urlencoded}.
   *
   * <p>A name that repeats collects the values of all its occurrences, in the order they are
   * written. A parameter that states no {@code =} holds no value, and contributes nothing.
   */
  static Map<String, List<String>> queryParameters(String query) {
    if (query.isEmpty()) {
      return Map.of();
    }
    var parameters = new LinkedHashMap<String, List<String>>();
    var start = 0;
    while (start < query.length()) {
      var end = query.indexOf('&', start);
      if (end < 0) {
        end = query.length();
      }
      var separator = query.indexOf('=', start);
      // an empty pair ("a=1&&b=2") and a bare name ("a=1&b") both hold no parameter
      if (end > start && separator >= 0 && separator < end) {
        var name = PercentEncoder.decodeForm(query.substring(start, separator));
        var value = PercentEncoder.decodeForm(query.substring(separator + 1, end));
        parameters.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
      }
      start = end + 1;
    }
    return parameters;
  }

  /**
   * Whether {@code left} and {@code right} identify the same resource
   * (https://www.rfc-editor.org/rfc/rfc3986#section-6).
   *
   * <p>Both are put through the syntax-based normalization of section 6.2.2 first, so that two ways
   * of writing the same URL compare equal. A default port is kept.
   */
  @TruffleBoundary
  public static boolean isEquivalent(Parsed left, Parsed right) {
    return normalize(left).equals(normalize(right));
  }

  /**
   * The syntax-based normalization of {@code url}
   * (https://www.rfc-editor.org/rfc/rfc3986#section-6.2.2).
   *
   * <p>Nothing that would take knowing the scheme is normalized, so a default port is kept.
   */
  @TruffleBoundary
  public static Parsed normalize(Parsed url) {
    return new Parsed(
        url.scheme() == null ? null : toLowerAscii(url.scheme()),
        normalizeOptional(url.userInfo()),
        url.host() == null ? null : normalizeHost(url.host()),
        url.port(),
        normalizePath(url),
        normalizeOptional(url.query()),
        normalizeOptional(url.fragment()));
  }

  private static @Nullable String normalizeOptional(@Nullable String component) {
    return component == null ? null : PercentEncoder.normalize(component);
  }

  private static String normalizeHost(String host) {
    if (!isIpLiteral(host)) {
      // the hex digits of a percent-encoded octet are uppercase even in a component that is
      // otherwise folded to lower case (section 6.2.2.1)
      return toLowerAsciiOutsideOctets(PercentEncoder.normalize(host));
    }
    // an IP literal holds nothing that may be encoded, and its zone identifier, unlike the address
    // in front of it, names an interface and is case-sensitive
    var zone = host.indexOf("%25");
    return zone < 0
        ? toLowerAscii(host)
        : toLowerAscii(host.substring(0, zone)) + host.substring(zone);
  }

  private static String normalizePath(Parsed url) {
    var path = PercentEncoder.normalize(url.path());
    if (path.isEmpty()) {
      // a URL with an authority and no path names the same resource as one whose path is "/"
      // (section 6.2.3)
      return url.host() == null ? path : "/";
    }
    // dot segments are only removable from an absolute path
    return path.charAt(0) == '/' ? removeDotSegments(path, url.host() != null) : path;
  }

  static Result.@Nullable Failure percentEncodingFailure(String input) {
    for (var i = input.indexOf('%'); i >= 0; i = input.indexOf('%', i + 3)) {
      if (i + 2 >= input.length()
          || !PercentEncoder.isHexDigit(input.charAt(i + 1))
          || !PercentEncoder.isHexDigit(input.charAt(i + 2))) {
        var octet = input.substring(i, Math.min(i + 3, input.length()));
        return new Result.Failure("`" + octet + "` is not a percent-encoded octet.");
      }
    }
    return null;
  }

  /**
   * Whether {@code input} is already percent-encoded for a component that holds {@code allowed}
   * literally: it holds nothing else, and every {@code %} begins a percent-encoded octet.
   */
  private static boolean isEncodedComponent(String input, IntPredicate allowed) {
    return PercentEncoder.isEncoded(input, allowed) && percentEncodingFailure(input) == null;
  }

  // The checks below are stricter than parsing, which encodes whatever a component cannot hold
  // literally: each of them only accepts a component that is already encoded.

  /** Whether {@code input} is a percent-encoded {@code userinfo}. */
  public static boolean isValidUserInfo(String input) {
    return isEncodedComponent(input, PercentEncoder.USERINFO);
  }

  /** Whether {@code input} is a percent-encoded {@code query} or {@code fragment}. */
  public static boolean isValidQueryOrFragment(String input) {
    return isEncodedComponent(input, PercentEncoder.QUERY_OR_FRAGMENT);
  }

  /**
   * Whether {@code input} is an absolute URL that is already written the way RFC 3986 spells one
   * out. Backs {@code String.isValidUrl}.
   *
   * <p>This is stricter than {@link #parse}, which is lenient in the two ways text taken from the
   * outside world usually needs it to be:
   *
   * <ul>
   *   <li>a relative reference, such as {@code ./foo}, parses but is not a URL
   *   <li>nothing is encoded here, so a character that its component cannot hold literally has to
   *       already be percent-encoded: {@code http://example.com/some path} is not a URL, but {@code
   *       http://example.com/some%20path} is
   * </ul>
   */
  public static @Nullable String urlParsingFailure(String input) {
    var result = parseAsWritten(input, false);
    if (result instanceof Result.Failure parseFailure) {
      return parseFailure.hint();
    }
    var parsed = ((Result.Success) result).url();
    if (parsed.scheme() == null) {
      return ErrorMessages.create("urlIsRelativeReference", input);
    }
    if (parsed.userInfo() != null) {
      var failure = encodingFailure("user info", parsed.userInfo(), PercentEncoder.USERINFO);
      if (failure != null) return failure;
    }
    if (parsed.host() != null) {
      var hostFailure = hostFailure(parsed.host());
      if (hostFailure != null) return hostFailure.hint();
      if (!isIpLiteral(parsed.host())) {
        var failure = encodingFailure("host", parsed.host(), PercentEncoder.REG_NAME);
        if (failure != null) return failure;
      }
    }
    var pathFailure = pathFailure(parsed.path(), true, parsed.host() != null);
    if (pathFailure != null) return pathFailure.hint();
    var failure = encodingFailure("path", parsed.path(), PercentEncoder.PATH);
    if (failure != null) return failure;
    if (parsed.query() != null) {
      failure = encodingFailure("query", parsed.query(), PercentEncoder.QUERY_OR_FRAGMENT);
      if (failure != null) return failure;
    }
    if (parsed.fragment() != null) {
      failure = encodingFailure("fragment", parsed.fragment(), PercentEncoder.QUERY_OR_FRAGMENT);
      return failure;
    }
    return null;
  }

  private static @Nullable String encodingFailure(
      String componentName, String component, IntPredicate allowed) {
    var offending = component.codePoints().filter(c -> c != '%' && !allowed.test(c)).findFirst();
    if (offending.isEmpty()) return null;
    return ErrorMessages.create(
        "urlComponentNotPercentEncoded",
        componentName,
        component,
        Character.toString(offending.getAsInt()));
  }

  /** Whether {@code input} is a scheme. Unlike parsing, the trailing {@code :} is not accepted. */
  public static boolean isValidScheme(String input) {
    if (input.isEmpty() || !PercentEncoder.isAlpha(input.charAt(0))) {
      return false;
    }
    for (var i = 1; i < input.length(); i++) {
      if (!isSchemeChar(input.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  static Result.@Nullable Failure hostFailure(String host) {
    if (isIpLiteral(host)) {
      if (host.length() < 3) {
        return new Result.Failure("The IP literal `" + host + "` is empty.");
      }
      var address = host.substring(1, host.length() - 1);
      // "v" cannot begin an IPv6address, as it is not a hex digit, so it tells the two forms apart
      if (address.charAt(0) == 'v' || address.charAt(0) == 'V') {
        return isIpvFuture(address)
            ? null
            : new Result.Failure("`" + address + "` is not an IPvFuture address.");
      }
      // IPv6addrz = IPv6address "%25" ZoneID (https://www.rfc-editor.org/rfc/rfc6874#section-2)
      var zone = address.indexOf("%25");
      if (zone < 0) {
        if (isIpv6Address(address)) {
          return null;
        }
        return address.indexOf('%') < 0
            ? new Result.Failure("`" + address + "` is not an IPv6 address.")
            : new Result.Failure(
                "A zone identifier must be preceded by `%25`, as in `[fe80::1%25eth0]`.");
      }
      if (zone == 0) {
        return new Result.Failure(
            "The IP literal `" + host + "` states a zone identifier but no address.");
      }
      var address6 = address.substring(0, zone);
      if (!isIpv6Address(address6)) {
        return new Result.Failure("`" + address6 + "` is not an IPv6 address.");
      }
      var zoneId = address.substring(zone + 3);
      if (zoneId.isEmpty()) {
        return new Result.Failure("The zone identifier of `" + host + "` is empty.");
      }
      return isZoneId(zoneId)
          ? null
          : new Result.Failure(
              "The zone identifier `"
                  + zoneId
                  + "` may only hold unreserved characters and percent-encoded octets.");
    }
    if (host.startsWith("[")) {
      return host.indexOf(']') < 0
          ? new Result.Failure("The IP literal `" + host + "` is missing a closing `]`.")
          : new Result.Failure(
              "The IP literal `" + host + "` has trailing characters after its `]`.");
    }
    if (host.indexOf('[') >= 0 || host.indexOf(']') >= 0) {
      return new Result.Failure(
          "A registered name cannot contain `[` or `]`; percent-encode them, or enclose an IP"
              + " address in brackets.");
    }
    if (host.indexOf(':') >= 0) {
      return new Result.Failure(
          "A registered name cannot contain `:`; percent-encode it, or enclose an IPv6 address in brackets.");
    }
    return percentEncodingFailure(host);
  }

  /**
   * What {@code host} is: {@code "ipv6"} or {@code "ipvFuture"} for an IP literal, {@code "ipv4"}
   * for an {@code IPv4address}, and {@code "name"} for any other, registered, name (section 3.2.2).
   */
  public static String hostKind(String host) {
    if (isIpLiteral(host)) {
      var c = host.charAt(1);
      return c == 'v' || c == 'V' ? "ipvFuture" : "ipv6";
    }
    return isIpv4Address(host) ? "ipv4" : "name";
  }

  /**
   * The percent-decoded zone identifier of {@code host}, or {@code null} if it is not an IPv6
   * address that states one.
   */
  @TruffleBoundary
  public static @Nullable String zoneId(String host) {
    if (!isIpLiteral(host)) {
      return null;
    }
    // "%" cannot appear in an IPvFuture, so it can only begin a zone identifier
    var zone = host.indexOf("%25");
    return zone < 0 ? null : PercentEncoder.decode(host.substring(zone + 3, host.length() - 1));
  }

  /** Whether {@code host} is a percent-encoded {@code host}. */
  public static boolean isValidHost(String host) {
    return hostFailure(host) == null
        && (isIpLiteral(host) || PercentEncoder.isEncoded(host, PercentEncoder.REG_NAME));
  }

  /**
   * Whether {@code address} is an {@code IPv6address}: eight 16-bit pieces, the last two of which
   * may be written as an {@code IPv4address}, and a single {@code "::"} that stands for one or more
   * pieces of zeros (section 3.2.2).
   */
  private static boolean isIpv6Address(String address) {
    var elision = address.indexOf("::");
    if (elision < 0) {
      return countIpv6Pieces(address) == 8;
    }
    if (address.indexOf("::", elision + 1) >= 0) {
      return false;
    }
    var head = address.substring(0, elision);
    var tail = address.substring(elision + 2);
    // an IPv4address can only end the address, so it cannot sit in front of the "::"
    var headPieces = head.isEmpty() ? 0 : head.indexOf('.') >= 0 ? -1 : countIpv6Pieces(head);
    var tailPieces = tail.isEmpty() ? 0 : countIpv6Pieces(tail);
    return headPieces >= 0 && tailPieces >= 0 && headPieces + tailPieces <= 7;
  }

  private static int countIpv6Pieces(String input) {
    var pieces = 0;
    var start = 0;
    while (true) {
      var colon = input.indexOf(':', start);
      if (colon < 0) {
        if (input.indexOf('.', start) >= 0) {
          return isIpv4Address(input.substring(start)) ? pieces + 2 : -1;
        }
        return isH16(input, start, input.length()) ? pieces + 1 : -1;
      }
      if (!isH16(input, start, colon)) {
        return -1;
      }
      pieces++;
      start = colon + 1;
    }
  }

  private static boolean isH16(String input, int start, int end) {
    if (end <= start || end - start > 4) {
      return false;
    }
    for (var i = start; i < end; i++) {
      if (!PercentEncoder.isHexDigit(input.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  /** IPv4address = dec-octet "." dec-octet "." dec-octet "." dec-octet */
  @TruffleBoundary
  private static boolean isIpv4Address(String input) {
    var octets = 0;
    var start = 0;
    while (true) {
      var dot = input.indexOf('.', start);
      var end = dot < 0 ? input.length() : dot;
      if (!isDecOctet(input, start, end)) {
        return false;
      }
      octets++;
      if (dot < 0) {
        return octets == 4;
      }
      start = dot + 1;
    }
  }

  /** A decimal number between 0 and 255, with no leading zeros. */
  private static boolean isDecOctet(String input, int start, int end) {
    var length = end - start;
    if (length < 1 || length > 3 || (length > 1 && input.charAt(start) == '0')) {
      return false;
    }
    var value = 0;
    for (var i = start; i < end; i++) {
      var c = input.charAt(i);
      if (!PercentEncoder.isDigit(c)) {
        return false;
      }
      value = value * 10 + (c - '0');
    }
    return value <= 255;
  }

  /** Whether {@code zoneId} is a {@code ZoneID}: {@code 1*( unreserved / pct-encoded )}. */
  private static boolean isZoneId(String zoneId) {
    if (zoneId.isEmpty()) {
      return false;
    }
    for (var i = 0; i < zoneId.length(); i++) {
      var c = zoneId.charAt(i);
      if (c == '%') {
        if (i + 2 >= zoneId.length()
            || !PercentEncoder.isHexDigit(zoneId.charAt(i + 1))
            || !PercentEncoder.isHexDigit(zoneId.charAt(i + 2))) {
          return false;
        }
        i += 2;
      } else if (!PercentEncoder.UNRESERVED.test(c)) {
        return false;
      }
    }
    return true;
  }

  /** IPvFuture = "v" 1*HEXDIG "." 1*( unreserved / sub-delims / ":" ) */
  private static boolean isIpvFuture(String address) {
    var dot = address.indexOf('.');
    if (dot < 2 || dot == address.length() - 1) {
      return false;
    }
    for (var i = 1; i < dot; i++) {
      if (!PercentEncoder.isHexDigit(address.charAt(i))) {
        return false;
      }
    }
    for (var i = dot + 1; i < address.length(); i++) {
      // the tail of an IPvFuture is drawn from the same set as a userinfo
      if (!PercentEncoder.USERINFO.test(address.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  static Result.@Nullable Failure pathFailure(
      String path, boolean hasScheme, boolean hasAuthority) {
    var failure = percentEncodingFailure(path);
    if (failure != null) {
      return failure;
    }
    if (hasAuthority) {
      // path-abempty
      return path.isEmpty() || path.charAt(0) == '/'
          ? null
          : new Result.Failure("A path that follows an authority must start with `/`.");
    }
    if (path.startsWith("//")) {
      return new Result.Failure("A path that follows no authority cannot start with `//`.");
    }
    if (!hasScheme && startsWithColonSegment(path)) {
      // path-noscheme (section 4.2)
      return new Result.Failure(
          "The first segment of a relative path cannot contain `:`; precede it with `./`, as in"
              + " `./a:b`.");
    }
    // path-absolute / path-rootless / path-empty
    return null;
  }

  /**
   * Whether {@code path} is percent-encoded, and can sit next to a scheme and an authority, or next
   * to no scheme and no authority, as {@code hasScheme} and {@code hasAuthority} say.
   */
  public static boolean isValidPath(String path, boolean hasScheme, boolean hasAuthority) {
    return pathFailure(path, hasScheme, hasAuthority) == null
        && PercentEncoder.isEncoded(path, PercentEncoder.PATH);
  }

  private static boolean isIpLiteral(String host) {
    return host.startsWith("[") && host.endsWith("]");
  }

  /** Whether the first segment of {@code path} holds a {@code ":"}. */
  private static boolean startsWithColonSegment(String path) {
    var colon = path.indexOf(':');
    if (colon < 0) {
      return false;
    }
    var slash = path.indexOf('/');
    return slash < 0 || colon < slash;
  }

  /**
   * The index of the {@code ":"} that separates the host from the port in {@code hostAndPort}, or
   * {@code -1} if it states no port.
   */
  private static int portSeparator(String hostAndPort) {
    if (hostAndPort.startsWith("[")) {
      var close = hostAndPort.indexOf(']');
      if (close < 0) {
        // an unterminated IP literal; let host validation reject it
        return -1;
      }
      var next = close + 1;
      return next < hostAndPort.length() && hostAndPort.charAt(next) == ':' ? next : -1;
    }
    return hostAndPort.lastIndexOf(':');
  }

  /**
   * Whether {@code input} is a {@code port}: {@code *DIGIT}, so it may be empty, and its leading
   * zeros are part of it.
   */
  private static boolean isPort(String input) {
    for (var i = 0; i < input.length(); i++) {
      if (!PercentEncoder.isDigit(input.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isSchemeChar(int c) {
    return PercentEncoder.isAlpha(c)
        || PercentEncoder.isDigit(c)
        || c == '+'
        || c == '-'
        || c == '.';
  }

  /** The gen-delims that end an authority and start the component after it. */
  private static boolean isAuthorityTerminator(int c) {
    return c == '/' || c == '?' || c == '#';
  }

  private static String toLowerAscii(String input) {
    var out = new StringBuilder(input.length());
    for (var i = 0; i < input.length(); i++) {
      var c = input.charAt(i);
      out.append((char) ((c >= 'A' && c <= 'Z') ? c + 0x20 : c));
    }
    return out.toString();
  }

  /** Lowercases {@code input}, leaving the hex digits of its percent-encoded octets as written. */
  private static String toLowerAsciiOutsideOctets(String input) {
    var out = new StringBuilder(input.length());
    for (var i = 0; i < input.length(); i++) {
      var c = input.charAt(i);
      if (c == '%') {
        out.append(input, i, i + 3);
        i += 2;
      } else {
        out.append((char) ((c >= 'A' && c <= 'Z') ? c + 0x20 : c));
      }
    }
    return out.toString();
  }
}
