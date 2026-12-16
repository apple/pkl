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
import java.io.ByteArrayOutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.function.IntPredicate;

/// Percent-encoding, and the character classes of [RFC 3986's
/// ABNF](https://www.rfc-editor.org/rfc/rfc3986#appendix-A).
///
/// Each `IntPredicate` here holds for the characters that may appear literally in a component.
/// Anything else has to be percent-encoded to appear there at all.
public final class PercentEncoder {
  private PercentEncoder() {}

  /// unreserved = ALPHA / DIGIT / "-" / "." / "_" / "~"
  static final IntPredicate UNRESERVED = PercentEncoder::isUnreserved;

  /// userinfo = *( unreserved / pct-encoded / sub-delims / ":" )
  static final IntPredicate USERINFO = c -> isUnreserved(c) || isSubDelim(c) || c == ':';

  /// reg-name = *( unreserved / pct-encoded / sub-delims )
  static final IntPredicate REG_NAME = c -> isUnreserved(c) || isSubDelim(c);

  /// `*( pchar / "/" )`, which covers every shape of path.
  static final IntPredicate PATH = c -> isPchar(c) || c == '/';

  /// `query` and `fragment` share a set: `*( pchar / "/" / "?" )`.
  static final IntPredicate QUERY_OR_FRAGMENT = c -> isPchar(c) || c == '/' || c == '?';

  private static boolean isUnreserved(int c) {
    return isAlpha(c) || isDigit(c) || c == '-' || c == '.' || c == '_' || c == '~';
  }

  /// sub-delims = "!" / "$" / "&" / "'" / "(" / ")" / "*" / "+" / "," / ";" / "="
  private static boolean isSubDelim(int c) {
    return switch (c) {
      case '!', '$', '&', '\'', '(', ')', '*', '+', ',', ';', '=' -> true;
      default -> false;
    };
  }

  /// pchar = unreserved / pct-encoded / sub-delims / ":" / "@"
  private static boolean isPchar(int c) {
    return isUnreserved(c) || isSubDelim(c) || c == ':' || c == '@';
  }

  static boolean isAlpha(int c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  static boolean isDigit(int c) {
    return c >= '0' && c <= '9';
  }

  @SuppressWarnings("BooleanMethodIsAlwaysInverted")
  static boolean isHexDigit(int c) {
    return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
  }

  /// Percent-encodes every character of `value` that is not `allowed`.
  ///
  /// A `%` is passed through rather than encoded, so this leaves an already percent-encoded value
  /// alone. Callers are expected to have checked that every `%` begins a percent-encoded octet; see
  /// [UrlParser#percentEncodingFailure].
  static String encode(String value, IntPredicate allowed) {
    if (isEncoded(value, allowed)) {
      return value;
    }
    var out = new StringBuilder(value.length());
    value
        .codePoints()
        .forEach(codePoint -> {
          if (codePoint == '%' || allowed.test(codePoint)) {
            out.appendCodePoint(codePoint);
          } else {
            encodeUtf8(codePoint, out);
          }
        });
    return out.toString();
  }

  static boolean isEncoded(String value, IntPredicate allowed) {
    return value.codePoints().allMatch(c -> c == '%' || allowed.test(c));
  }

  /// Returns the percent-encoded `value` in the form section 6.2.2 compares it in.
  ///
  /// This makes a component that was written in a different but equivalent way compare equal.
  static String normalize(String value) {
    if (value.indexOf('%') < 0) {
      return value;
    }
    var out = new StringBuilder(value.length());
    var i = 0;
    while (i < value.length()) {
      var octet = octetAt(value, i);
      if (octet < 0) {
        out.append(value.charAt(i));
        i++;
      } else {
        if (isUnreserved(octet)) {
          out.append((char) octet);
        } else {
          out.append('%').append(toUpperHexDigit(octet >> 4)).append(toUpperHexDigit(octet & 0xF));
        }
        i += 3;
      }
    }
    return out.toString();
  }

  private static int octetAt(String value, int index) {
    if (value.charAt(index) != '%'
        || index + 2 >= value.length()
        || !isHexDigit(value.charAt(index + 1))
        || !isHexDigit(value.charAt(index + 2))) {
      return -1;
    }
    return (Character.digit(value.charAt(index + 1), 16) << 4)
        | Character.digit(value.charAt(index + 2), 16);
  }

  /// UTF-8 percent-encodes `codePoint` and appends the result to `out`.
  static void encodeUtf8(int codePoint, StringBuilder out) {
    var bytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
    for (var b : bytes) {
      out.append('%');
      out.append(toUpperHexDigit((b >> 4) & 0xF));
      out.append(toUpperHexDigit(b & 0xF));
    }
  }

  /// Appends `value` to `out`, percent-encoding everything that is not [#UNRESERVED], `%` included.
  ///
  /// Unlike [#encode], this treats its input as entirely undecoded, which is what a value that is
  /// about to be interpolated into a URL component is.
  public static void encodeComponent(StringBuilder out, String value) {
    value
        .codePoints()
        .forEach(codePoint -> {
          if (isUnreserved(codePoint)) {
            out.appendCodePoint(codePoint);
          } else {
            encodeUtf8(codePoint, out);
          }
        });
  }

  private static char toUpperHexDigit(int value) {
    return Character.toUpperCase(Character.forDigit(value, 16));
  }

  /// Percent-decodes `input` and interprets the decoded bytes as UTF-8.
  ///
  /// Callers are expected to have checked that every `%` begins a percent-encoded octet; see
  /// [UrlParser#percentEncodingFailure]. One that does not is kept as-is.
  @TruffleBoundary
  public static String decode(String input) {
    if (input.indexOf('%') < 0) {
      return input;
    }
    var in = input.getBytes(StandardCharsets.UTF_8);
    var bytes = new ByteArrayOutputStream(in.length);
    for (var i = 0; i < in.length; i++) {
      if (in[i] != '%' || i + 2 >= in.length || !isHexDigit(in[i + 1]) || !isHexDigit(in[i + 2])) {
        bytes.write(in[i]);
      } else {
        bytes.write((Character.digit(in[i + 1], 16) << 4) | Character.digit(in[i + 2], 16));
        i += 2;
      }
    }
    return bytes.toString(StandardCharsets.UTF_8);
  }

  /// Percent-decodes `input` as an `application/x-www-form-urlencoded`.
  ///
  /// Callers are expected to have checked that every `%` begins a percent-encoded octet; see
  /// [UrlParser#percentEncodingFailure]. [URLDecoder] throws on one that does not.
  @TruffleBoundary
  static String decodeForm(String input) {
    return URLDecoder.decode(input, StandardCharsets.UTF_8);
  }

  /// Appends `value` to `out` as an `application/x-www-form-urlencoded`.
  ///
  /// The inverse of [#decodeForm].
  @TruffleBoundary
  public static void encodeForm(StringBuilder out, String value) {
    out.append(URLEncoder.encode(value, StandardCharsets.UTF_8));
  }
}
