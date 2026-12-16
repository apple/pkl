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

import com.oracle.truffle.api.dsl.Specialization;
import org.pkl.core.runtime.VmList;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.stdlib.ExternalMethod0Node;
import org.pkl.core.stdlib.ExternalMethod1Node;

public class IpAddressNodes {

  public abstract static class withScopeId extends ExternalMethod1Node {
    @Specialization
    protected VmTyped eval(VmTyped self, Object scopeId) {
      return IpMacFactories.ipAddressFactory.create(
          getIpAddress(self).withScopeId((String) VmNull.unwrap(scopeId)));
    }
  }

  public abstract static class add extends ExternalMethod1Node {
    @Specialization
    protected VmTyped eval(VmTyped self, long n) {
      return IpMacFactories.ipAddressFactory.create(getIpAddress(self).add(n));
    }
  }

  public abstract static class rangeTo extends ExternalMethod1Node {
    @Specialization
    protected VmList eval(VmTyped self, VmTyped other) {
      return getIpAddress(self).rangeTo(getIpAddress(other));
    }
  }

  public abstract static class toNetwork extends ExternalMethod1Node {
    @Specialization
    protected VmTyped eval(VmTyped self, long prefix) {
      return IpMacFactories.ipNetworkFactory.create(
          new IpNetwork(getIpAddress(self).withScopeId(null), prefix));
    }
  }

  public abstract static class toString extends ExternalMethod0Node {
    @Specialization
    protected String eval(VmTyped self) {
      return getIpAddress(self).toString();
    }
  }
}
