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
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.profiles.LoopConditionProfile;
import org.pkl.core.ast.internal.ReadCursorValueNode;
import org.pkl.core.runtime.VmListing;
import org.pkl.core.runtime.VmMapping;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.runtime.VmUtils;
import org.pkl.core.stdlib.ExternalMethod1Node;
import org.pkl.core.stdlib.net.IpAddress.Ipv4Address;
import org.pkl.core.stdlib.net.IpAddress.Ipv6Address;
import org.pkl.core.stdlib.net.IpMacFactories.ParseError;
import org.pkl.core.util.url.PercentEncoder;
import org.pkl.core.util.url.UrlFactory;

/// Backing nodes for `pkl:net`'s module-level members.
public final class NetNodes {
  private NetNodes() {}

  public abstract static class Url extends ExternalMethod1Node {
    @Specialization
    protected Object eval(@SuppressWarnings("unused") VmTyped self, String input) {
      return UrlFactory.create(UrlFactory.parseOrThrow(input, this));
    }
  }

  public abstract static class encodeUrlComponent extends ExternalMethod1Node {
    @Specialization
    @TruffleBoundary
    protected String eval(@SuppressWarnings("unused") VmTyped self, String value) {
      var out = new StringBuilder(value.length());
      PercentEncoder.encodeComponent(out, value);
      return out.toString();
    }
  }

  public abstract static class decodeUrlComponent extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String value) {
      UrlFactory.checkPercentEncoding(value, "cannotDecodeUrlComponent", this);
      return PercentEncoder.decode(value);
    }
  }

  public abstract static class buildQuery extends ExternalMethod1Node {
    @Specialization
    protected String eval(
        VirtualFrame frame,
        @SuppressWarnings("unused") VmTyped self,
        VmMapping parameters,
        @Cached("create()") ReadCursorValueNode readCursorValueNode,
        @Cached("create()") LoopConditionProfile outerLoopProfile,
        @Cached("create()") LoopConditionProfile innerLoopProfile) {
      var out = VmUtils.createBuilder();
      var count = 0;
      var isFirst = true;
      // don't use `inject()` for outer loop because mapping length can possibly transfer to
      // interpreter.
      for (var cursor = parameters.members(); outerLoopProfile.profile(cursor.advance()); ) {
        var values = (VmListing) readCursorValueNode.execute(frame, cursor);
        innerLoopProfile.profileCounted(values.getLength());
        for (var listingCursor = values.members();
            innerLoopProfile.inject(listingCursor.advance()); ) {
          count++;
          if (isFirst) {
            isFirst = false;
          } else {
            VmUtils.appendToBuilder(out, '&');
          }
          PercentEncoder.encodeForm(out, cursor.keyToString());
          VmUtils.appendToBuilder(out, '=');
          var value = (String) readCursorValueNode.execute(frame, listingCursor);
          PercentEncoder.encodeForm(out, value);
        }
      }
      LoopNode.reportLoopCount(this, count);
      return VmUtils.builderToString(out);
    }
  }

  public abstract static class parseQuery extends ExternalMethod1Node {
    @Specialization
    protected VmMapping eval(@SuppressWarnings("unused") VmTyped self, String query) {
      UrlFactory.checkPercentEncoding(query, "cannotParseQuery", this);
      return UrlFactory.createQueryParameters(query);
    }
  }

  public abstract static class IpAddress extends ExternalMethod1Node {
    @Specialization
    @TruffleBoundary
    protected VmTyped eval(@SuppressWarnings("unused") VmTyped self, String addr) {
      try {
        var ip = addr.indexOf(':') < 0
          ? Ipv4Address.parse(addr)
          : Ipv6Address.parse(addr);
        return IpMacFactories.ipAddressFactory.create(ip);
      } catch (ParseError exc) {
        throw exceptionBuilder().evalError(exc.getMessageName(), exc.getArgs()).build();
      }
    }
  }

  public abstract static class IpNetwork extends ExternalMethod1Node {
    @Specialization
    @TruffleBoundary
    protected VmTyped eval(@SuppressWarnings("unused") VmTyped self, String cidr) {
      try {
        var net = cidr.indexOf(':') < 0
          ? org.pkl.core.stdlib.net.IpNetwork.parseIpv4(cidr)
          : org.pkl.core.stdlib.net.IpNetwork.parseIpv6(cidr);
        return IpMacFactories.ipNetworkFactory.create(net);
      } catch (ParseError exc) {
        throw exceptionBuilder().evalError(exc.getMessageName(), exc.getArgs()).build();
      }
    }
  }

  public abstract static class MacAddress extends ExternalMethod1Node {
    @Specialization
    @TruffleBoundary
    protected VmTyped eval(@SuppressWarnings("unused") VmTyped self, String mac) {
      try {
          return IpMacFactories.macAddressFactory.create(org.pkl.core.stdlib.net.MacAddress.parse(mac));
      } catch (ParseError exc) {
        throw exceptionBuilder().evalError(exc.getMessageName(), exc.getArgs()).build();
      }
    }
  }

  public abstract static class parseIpv4AddressFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        Ipv4Address.parse(str);
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseIpv6AddressFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        Ipv6Address.parse(str);
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseIpv4CidrFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        org.pkl.core.stdlib.net.IpNetwork.parseIpv4(str);
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseIpv6CidrFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        org.pkl.core.stdlib.net.IpNetwork.parseIpv6(str);
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseIpv4NetworkFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        var net = org.pkl.core.stdlib.net.IpNetwork.parseIpv4(str);
        if (!net.base().equals(net.getFirstAddress())) {
          throw new ParseError("TODO");
        }
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseIpv6NetworkFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        var net = org.pkl.core.stdlib.net.IpNetwork.parseIpv6(str);
        if (!net.base().equals(net.getFirstAddress())) {
          throw new ParseError("TODO");
        }
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }

  public abstract static class parseMacAddressFailure extends ExternalMethod1Node {
    @Specialization
    protected String eval(@SuppressWarnings("unused") VmTyped self, String str) {
      try {
        org.pkl.core.stdlib.net.MacAddress.parse(str);
        return "";
      } catch (ParseError e) {
        return e.getMessage();
      }
    }
  }
}
