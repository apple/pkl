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

import static org.pkl.core.stdlib.net.IpMacFactories.getIpAddress;
import static org.pkl.core.stdlib.net.IpMacFactories.getIpNetwork;
import static org.pkl.core.stdlib.net.IpMacFactories.ipNetworkFactory;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.ImportStatic;
import com.oracle.truffle.api.dsl.Specialization;
import org.pkl.core.runtime.NetModule;
import org.pkl.core.runtime.VmList;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.stdlib.ExternalMethod0Node;
import org.pkl.core.stdlib.ExternalMethod1Node;
import org.pkl.core.stdlib.ExternalMethod2Node;

public class IpNetworkNodes {

  @ImportStatic(NetModule.class)
  public abstract static class contains extends ExternalMethod1Node {
    @Specialization(guards = "addr.getVmClass() == getIpAddressClass()")
    protected boolean eval(VmTyped self, VmTyped addr) {
      return getIpNetwork(self).contains(getIpAddress(addr));
    }

    @Specialization(guards = "addr.getVmClass() == getIpNetworkClass()")
    protected boolean evalIpv6(VmTyped self, VmTyped net) {
      return getIpNetwork(self).contains(getIpNetwork(net));
    }
  }

  public abstract static class overlaps extends ExternalMethod1Node {
    @Specialization
    protected boolean eval(VmTyped self, VmTyped net) {
      return getIpNetwork(self).overlaps(getIpNetwork(net));
    }
  }

  public abstract static class subdivideTo extends ExternalMethod1Node {
    @Specialization
    protected VmList eval(VmTyped self, long target) {
      return getIpNetwork(self).subdivideTo(target);
    }
  }

  public abstract static class subnet extends ExternalMethod2Node {
    @Specialization
    protected VmTyped eval(VmTyped self, long target, long n) {
      return ipNetworkFactory.create(getIpNetwork(self).subnet(target, n));
    }
  }

  public abstract static class toString extends ExternalMethod0Node {
    @Specialization
    @TruffleBoundary
    protected String eval(VmTyped self) {
      return getIpNetwork(self).toString();
    }
  }
}
