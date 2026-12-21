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
package org.pkl.core.stdlib.net;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.pkl.core.runtime.VmList;
import org.pkl.core.stdlib.net.IpMacFactories.ParseError;
import org.pkl.core.util.UInt128;

public abstract sealed class IpAddress {

  public abstract byte[] getBytes();

  public abstract String toExpandedString();

  public abstract long getBitWidth();

  public abstract boolean isGlobalUnicast();

  public abstract boolean isInterfaceLocalMulticast();

  public abstract boolean isIpv4Mapped();

  public abstract boolean isLinkLocalMulticast();

  public abstract boolean isLinkLocalUnicast();

  public abstract boolean isLoopback();

  public abstract boolean isMulticast();

  public abstract boolean isPrivate();

  public abstract boolean isUnspecified();

  public abstract IpAddress getUnmapped();

  public abstract IpAddress withScopeId(@Nullable String scopeId);

  public abstract @Nullable String getScopeId();

  public abstract String getReverseDnsHostname();

  public abstract @Nullable String getReverseDnsZone(long prefix);

  public abstract IpAddress getFirstAddress(long prefix);

  public abstract IpAddress getLastAddress(long prefix);

  public abstract IpAddress add(long n);

  public abstract VmList rangeTo(IpAddress other);

  public static final class Ipv4Address extends IpAddress {

    private static final long MASK = 0xffffffffL;
    private static final byte REVERSE_RESOLUTION = 8;

    private final int repr;

    public Ipv4Address(int repr) {
      this.repr = repr;
    }

    @TruffleBoundary
    public static Ipv4Address parse(String addr) throws ParseError {
      if (addr.length() > 15) {
        throw new ParseError("TODO");
      }
      var parts = addr.split("\\.", 4);
      if (parts.length != 4) {
        throw new ParseError("TODO");
      }
      try {
        var repr =
            (Integer.parseInt(parts[0]) << 24)
                | (Integer.parseInt(parts[1]) << 16)
                | (Integer.parseInt(parts[2]) << 8)
                | Integer.parseInt(parts[3]);
        return new Ipv4Address(repr);
      } catch (NumberFormatException e) {
        throw new ParseError("TODO");
      }
    }

    @Override
    public byte[] getBytes() {
      return new byte[] {
        (byte) (repr >>> 24),
        (byte) ((repr >>> 16) & 0xff),
        (byte) ((repr >>> 8) & 0xff),
        (byte) (repr & 0xff),
      };
    }

    @Override
    public String toExpandedString() {
      return toString();
    }

    @Override
    public long getBitWidth() {
      return 32;
    }

    @Override
    public boolean isGlobalUnicast() {
      // everything but 0.0.0.0 and 255.255.255.255
      return repr != 0 && repr != -1;
    }

    @Override
    public boolean isInterfaceLocalMulticast() {
      return false;
    }

    @Override
    public boolean isIpv4Mapped() {
      return false;
    }

    @Override
    public boolean isLinkLocalMulticast() {
      // 224.0.0.0/24
      return (repr & 0xffffff00) == 0xe0000000;
    }

    @Override
    public boolean isLinkLocalUnicast() {
      // 169.254.0.0/16
      return (repr & 0xffff0000) == 0xa9fe0000;
    }

    @Override
    public boolean isLoopback() {
      // 127.0.0.0/8
      return (repr & 0xff000000) == 0x7f000000;
    }

    @Override
    public boolean isMulticast() {
      // 239.0.0.0/4
      return (repr & 0xf0000000) == 0xe0000000;
    }

    @Override
    public boolean isPrivate() {
      // 10.0.0.0/8, 172.16.0.0/12, and 192.168.0.0/16
      return (repr & 0xff000000) == 0x0a000000
          || (repr & 0xfff00000) == 0xac100000
          || (repr & 0xffff0000) == 0xc0a80000;
    }

    @Override
    public boolean isUnspecified() {
      // 0.0.0.0
      return repr == 0;
    }

    @Override
    public IpAddress getUnmapped() {
      return this;
    }

    @Override
    public IpAddress withScopeId(@Nullable String scopeId) {
      return this;
    }

    @Override
    public @Nullable String getScopeId() {
      return null;
    }

    @Override
    public String getReverseDnsHostname() {
      return String.join(
              ".",
              Integer.toString(repr & 0xff),
              Integer.toString((repr >>> 8) & 0xff),
              Integer.toString((repr >>> 16) & 0xff),
              Integer.toString((repr >>> 24) & 0xff))
          + ".in-addr.arpa";
    }

    @Override
    public @Nullable String getReverseDnsZone(long prefix) {
      if (prefix < REVERSE_RESOLUTION) return null;

      var sb = new StringBuilder();
      // i is (prefix len - REVERSE_RESOLUTION) for each hostname segment
      // aaa.bbb.ccc.ddd.in-addr.arpa
      // ^^^ ^^^ ^^^ ^^^
      // 24  16  8   0
      for (var i = prefix - (prefix % REVERSE_RESOLUTION) - REVERSE_RESOLUTION;
          i >= 0;
          i -= REVERSE_RESOLUTION) {
        sb.append((repr >>> (Integer.SIZE - REVERSE_RESOLUTION - i)) & 0xff);
        sb.append('.');
      }
      sb.append("in-addr.arpa");
      return sb.toString();
    }

    @Override
    public IpAddress getFirstAddress(long prefix) {
      return new Ipv4Address(repr & maskHi(prefix));
    }

    @Override
    public IpAddress getLastAddress(long prefix) {
      return new Ipv4Address(repr | maskLo(Integer.SIZE - prefix));
    }

    private static int maskHi(long prefix) {
      if (prefix == 0) return 0;
      assert prefix <= 32 && prefix > 0;
      var shift = 32 - prefix;
      return (-1 >>> shift) << shift;
    }

    private static int maskLo(long suffix) {
      if (suffix == 0) return 0;
      assert suffix <= 32 && suffix > 0;
      var shift = 32 - suffix;
      return -1 >>> shift;
    }

    @Override
    public IpAddress add(long n) {
      return new Ipv4Address((int) (repr + n & MASK));
    }

    @Override
    public VmList rangeTo(IpAddress addr) {
      var other = (Ipv4Address) addr; // guaranteed by parameter type constraint

      var builder = VmList.EMPTY.builder();
      for (var r = repr; Integer.compareUnsigned(r, other.repr) <= 0; r++) {
        builder.add(new Ipv4Address(r));
        // refuse to wrap around (other.repr == 0xffffffff)
        if (repr == -1) break;
      }
      return builder.build();
    }

    @Override
    public String toString() {
      return String.format(
          "%d.%d.%d.%d",
          (repr >>> 24) & 0xff, (repr >>> 16) & 0xff, (repr >>> 8) & 0xff, repr & 0xff);
    }
  }

  public static final class Ipv6Address extends IpAddress {

    private static final byte REVERSE_RESOLUTION = 4;
    private static final Pattern IPV4_IN_IPV6 =
        Pattern.compile(
            ":((25[0-5]|2[0-4]\\d|[01]?\\d{1,2})\\.){3}(25[0-5]|2[0-4]\\d|[01]?\\d{1,2})$");

    private final UInt128 repr;
    private final @Nullable String scopeId;

    public Ipv6Address(UInt128 repr, @Nullable String scopeId) {
      this.repr = repr;
      this.scopeId = scopeId;
    }

    @TruffleBoundary
    public static Ipv6Address parse(String addr) throws ParseError {
      var pctIdx = addr.indexOf('%');
      String scopeId = null;
      if (pctIdx >= 0) {
        scopeId = addr.substring(pctIdx + 1);
        addr = addr.substring(0, pctIdx);
      }
      if (addr.length() > 39) {
        throw new ParseError("TODO");
      }

      var ipv4Matcher = IPV4_IN_IPV6.matcher(addr);
      String[] ipv4 = null;
      if (ipv4Matcher.find()) {
        var ipv4Str = addr.substring(ipv4Matcher.start() + 1);
        ipv4 = ipv4Str.split("\\.");
        assert ipv4.length == 4;
        addr = addr.substring(0, ipv4Matcher.start() + 1) + "0:0";
      }

      var bytes = new byte[16];
      var dcolonIdx = addr.indexOf("::");
      if (dcolonIdx < 0) {
        var parts = addr.split(":", 8);
        assert parts.length == 8;
        var part = Integer.parseInt(parts[0], 16);
        bytes[0] = (byte) (part >>> 8);
        bytes[1] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[1], 16);
        bytes[2] = (byte) (part >>> 8);
        bytes[3] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[2], 16);
        bytes[4] = (byte) (part >>> 8);
        bytes[5] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[3], 16);
        bytes[6] = (byte) (part >>> 8);
        bytes[7] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[4], 16);
        bytes[8] = (byte) (part >>> 8);
        bytes[9] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[5], 16);
        bytes[10] = (byte) (part >>> 8);
        bytes[11] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[6], 16);
        bytes[12] = (byte) (part >>> 8);
        bytes[13] = (byte) (part & 0xff);
        part = Integer.parseInt(parts[7], 16);
        bytes[14] = (byte) (part >>> 8);
        bytes[15] = (byte) (part & 0xff);
      } else {
        var pre = addr.substring(0, dcolonIdx).split(":");
        var post = addr.substring(dcolonIdx + 2).split(":");
        var j = 0;
        if (dcolonIdx > 0) {
          for (var s : pre) {
            assert s.length() <= 4;
            var part = Integer.parseInt(s, 16);
            bytes[j++] = (byte) (part >>> 8);
            bytes[j++] = (byte) (part & 0xff);
          }
        }
        if (dcolonIdx < addr.length() - 2) {
          j = 16 - post.length - post.length;
          for (String s : post) {
            assert s.length() <= 4;
            var part = Integer.parseInt(s, 16);
            bytes[j++] = (byte) (part >>> 8);
            bytes[j++] = (byte) (part & 0xff);
          }
        }
      }

      if (ipv4 != null) {
        try {
          // parse as int then cast because Byte.parseByte() can't parse 255
          bytes[12] = (byte) Integer.parseInt(ipv4[0]);
          bytes[13] = (byte) Integer.parseInt(ipv4[1]);
          bytes[14] = (byte) Integer.parseInt(ipv4[2]);
          bytes[15] = (byte) Integer.parseInt(ipv4[3]);
        } catch (NumberFormatException e) {
          // input string known valid already
          throw PklBugException.unreachableCode();
        }
      }

      return new Ipv6Address(UInt128.fromBytes(bytes), scopeId);
    }

    @Override
    public byte[] getBytes() {
      return repr.getBytes();
    }

    @Override
    public String toExpandedString() {
      return scopeId == null ? toAddressString(true) : toAddressString(true) + "%" + scopeId;
    }

    @Override
    public long getBitWidth() {
      return 128;
    }

    @Override
    public boolean isGlobalUnicast() {
      if (isIpv4Mapped()) getUnmapped().isGlobalUnicast();
      return !repr.equals(UInt128.ZERO)
          && !repr.equals(UInt128.ONE)
          && !isMulticast()
          && !isLinkLocalUnicast();
    }

    @Override
    public boolean isInterfaceLocalMulticast() {
      // no isIpv4Mapped() check, since it's always false for IPv4
      // ff?1::/112
      return (repr.getShort(0) & 0xff0f) == 0xff01;
    }

    @Override
    public boolean isIpv4Mapped() {
      // ::ffff:0:0/96
      return repr.hi() == 0 && repr.getShort(4) == 0 && repr.getShort(5) == 0xffff;
    }

    @Override
    public boolean isLinkLocalMulticast() {
      if (isIpv4Mapped()) return getUnmapped().isLinkLocalMulticast();
      // ff?2::/112
      return (repr.getShort(0) & 0xff0f) == 0xff02;
    }

    @Override
    public boolean isLinkLocalUnicast() {
      if (isIpv4Mapped()) return getUnmapped().isLinkLocalUnicast();
      // ff80::/10
      return (repr.getShort(0) & 0xffc0) == 0xff80;
    }

    @Override
    public boolean isLoopback() {
      if (isIpv4Mapped()) getUnmapped().isLoopback();
      // ::1
      return repr.equals(UInt128.ONE);
    }

    @Override
    public boolean isMulticast() {
      if (isIpv4Mapped()) getUnmapped().isLoopback();
      // 0xff00::/8
      return repr.getByte(0) == 0xff;
    }

    @Override
    public boolean isPrivate() {
      if (isIpv4Mapped()) getUnmapped().isPrivate();
      // fc00::/7
      return (repr.getByte(0) & 0xfe) == 0xfc;
    }

    @Override
    public boolean isUnspecified() {
      // NB: IPv4-wrapped ::ffff:0.0.0.0 is not considered unspecified
      return repr.equals(UInt128.ZERO);
    }

    @Override
    public IpAddress getUnmapped() {
      if (!isIpv4Mapped()) return this;
      return new Ipv4Address((int) (repr.lo() & Ipv4Address.MASK));
    }

    @Override
    public IpAddress withScopeId(@Nullable String scopeId) {
      return new Ipv6Address(repr, scopeId);
    }

    @Override
    public @Nullable String getScopeId() {
      return scopeId;
    }

    @Override
    public String getReverseDnsHostname() {
      var bytes = repr.getBytes();
      return String.format(
          "%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.%x.ip6.arpa",
          bytes[15] & 0xf,
          (bytes[15] >>> 4) & 0xf,
          bytes[14] & 0xf,
          (bytes[14] >>> 4) & 0xf,
          bytes[13] & 0xf,
          (bytes[13] >>> 4) & 0xf,
          bytes[12] & 0xf,
          (bytes[12] >>> 4) & 0xf,
          bytes[11] & 0xf,
          (bytes[11] >>> 4) & 0xf,
          bytes[10] & 0xf,
          (bytes[10] >>> 4) & 0xf,
          bytes[9] & 0xf,
          (bytes[9] >>> 4) & 0xf,
          bytes[8] & 0xf,
          (bytes[8] >>> 4) & 0xf,
          bytes[7] & 0xf,
          (bytes[7] >>> 4) & 0xf,
          bytes[6] & 0xf,
          (bytes[6] >>> 4) & 0xf,
          bytes[5] & 0xf,
          (bytes[5] >>> 4) & 0xf,
          bytes[4] & 0xf,
          (bytes[4] >>> 4) & 0xf,
          bytes[3] & 0xf,
          (bytes[3] >>> 4) & 0xf,
          bytes[2] & 0xf,
          (bytes[2] >>> 4) & 0xf,
          bytes[1] & 0xf,
          (bytes[1] >>> 4) & 0xf,
          bytes[0] & 0xf,
          (bytes[0] >>> 4) & 0xf);
    }

    private static final char[] HEX_LUT =
        new char[] {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'};

    @Override
    public @Nullable String getReverseDnsZone(long prefix) {
      if (prefix < REVERSE_RESOLUTION) return null;

      var r = repr.getBytes();
      var sb = new StringBuilder();
      // i is (prefix len - REVERSE_RESOLUTION) for each hostname segment
      // a.b.c.d.e.f.g.h.i.j.k.l.m.n.o.p.q.r.s.t.u.v.w.x.y.z.0.1.2.3.4.5.ip6.arpa
      // ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^ ^
      // | 120 112 104 96| 88| 80| 72| 64| 56| 48| 40| 32| 24| 16| 8 | 0
      // 124 116 108 100 92  84  76  68  60  52  44  36  28  20  12  4
      for (var i = (int) (prefix - (prefix % REVERSE_RESOLUTION) - REVERSE_RESOLUTION);
          i >= 0;
          i -= REVERSE_RESOLUTION) {
        var b = r[i >> 3];
        sb.append(HEX_LUT[(i % Byte.SIZE == 0 ? (b >>> 4) : b) & 0xf]);
        sb.append('.');
      }
      sb.append("ip6.arpa");
      return sb.toString();
    }

    @Override
    public IpAddress getFirstAddress(long prefix) {
      return new Ipv6Address(repr.and(UInt128.maskHi(prefix)), null);
    }

    @Override
    public IpAddress getLastAddress(long prefix) {
      return new Ipv6Address(repr.or(UInt128.maskLo(UInt128.SIZE - prefix)), null);
    }

    @Override
    public IpAddress add(long n) {
      return new Ipv6Address(repr.add(n), scopeId);
    }

    @Override
    public VmList rangeTo(IpAddress addr) {
      var other = (Ipv6Address) addr; // guaranteed by parameter type constraint
      var effectiveScopeId = Objects.equals(scopeId, other.scopeId) ? scopeId : null;
      var builder = VmList.EMPTY.builder();
      for (var r = repr; r.le(other.repr); r = r.add(1)) {
        builder.add(new Ipv6Address(r, effectiveScopeId));
        // refuse to wrap around (max == UInt128.MAX_VALUE)
        if (r.equals(UInt128.MAX_VALUE)) break;
      }
      return builder.build();
    }

    @Override
    public String toString() {
      return scopeId == null ? toAddressString(false) : toAddressString(false) + "%" + scopeId;
    }

    @TruffleBoundary
    public String toAddressString(boolean expand) {
      var isIpv4 = isIpv4Mapped();
      var dcolonIdx = -1; // index in :-delimited segments
      var dcolonLen = -1; // length in :-delimited segments
      var bytes = repr.getBytes();

      // if applicable find the segment index and length of the ::
      // this is the longest stretch of 0 segments
      if (!expand) {
        var zeroStart = -1;
        var j = 0;
        var maxLen = isIpv4 ? 6 : 8;
        for (var i = 0; i < maxLen; i++, j += 2) {
          if (bytes[j] == 0 && bytes[j + 1] == 0) {
            if (zeroStart < 0) {
              zeroStart = i;
            }
          } else {
            if (zeroStart >= 0) {
              var zeroLen = i - zeroStart;
              if (zeroLen > dcolonLen) {
                dcolonIdx = zeroStart;
                dcolonLen = zeroLen;
              }
            }
            zeroStart = -1;
          }
        }
        if (zeroStart >= 0) {
          var zeroLen = maxLen - zeroStart;
          if (zeroLen > dcolonLen) {
            dcolonIdx = zeroStart;
            dcolonLen = zeroLen;
          }
        }
        // don't compress runs of a single segment
        if (dcolonLen <= 1) {
          dcolonIdx = -1;
          dcolonLen = -1;
        }
      }

      var sb = new StringBuilder();
      var j = 0;
      for (var i = 0; i < 8; i++) {
        if (i == dcolonIdx) {
          i += dcolonLen - 1; // 1 offsets i++ in loop
          j += dcolonLen + dcolonLen;
          sb.append(':');
          // if the last segment, insert both ::
          // otherwise the next segment adds its own :
          if (i + 1 == 8 || dcolonLen == 8) {
            sb.append(':');
          }
        } else {
          if (i > 0) {
            sb.append(':');
          }
          if (isIpv4 && i == 6) {
            // break the loop and append the v4 segment after
            break;
          }
          var val = Byte.toUnsignedInt(bytes[j++]) << 8 | Byte.toUnsignedInt(bytes[j++]);
          sb.append(String.format(expand ? "%04x" : "%x", val));
        }
      }

      if (isIpv4) {
        sb.append(
            String.format(
                "%d.%d.%d.%d",
                Byte.toUnsignedInt(bytes[12]),
                Byte.toUnsignedInt(bytes[13]),
                Byte.toUnsignedInt(bytes[14]),
                Byte.toUnsignedInt(bytes[15])));
      }

      return sb.toString();
    }
  }
}
