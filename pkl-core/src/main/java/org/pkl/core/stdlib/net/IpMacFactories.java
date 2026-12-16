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

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.pkl.core.PklBugException;
import org.pkl.core.runtime.NetModule;
import org.pkl.core.runtime.VmBytes;
import org.pkl.core.runtime.VmExceptionBuilder;
import org.pkl.core.runtime.VmNull;
import org.pkl.core.runtime.VmTyped;
import org.pkl.core.stdlib.VmObjectFactory;
import org.pkl.core.stdlib.net.IpAddress.Ipv4Address;
import org.pkl.core.stdlib.net.IpAddress.Ipv6Address;
import org.pkl.core.util.ErrorMessages;
import org.pkl.core.util.UInt128;

public class IpMacFactories {
  
  public static final VmObjectFactory<IpAddress> ipAddressFactory =
    new VmObjectFactory<IpAddress>(NetModule::getIpAddressClass)
      .addBooleanProperty("isIpv4", it -> it instanceof Ipv4Address)
      .addBooleanProperty("isIpv6", it -> it instanceof Ipv6Address)
      .addStringProperty("expandedStringValue", IpAddress::toExpandedString)
      .addIntProperty("bitWidth", IpAddress::getBitWidth)
      .addBooleanProperty("isGlobalUnicast", IpAddress::isGlobalUnicast)
      .addBooleanProperty("isInterfaceLocalMulticast", IpAddress::isInterfaceLocalMulticast)
      .addBooleanProperty("isIpv4Mapped", IpAddress::isIpv4Mapped)
      .addBooleanProperty("isLinkLocalMulticast", IpAddress::isLinkLocalMulticast)
      .addBooleanProperty("isLinkLocalUnicast", IpAddress::isLinkLocalUnicast)
      .addBooleanProperty("isLoopback", IpAddress::isLoopback)
      .addBooleanProperty("isMulticast", IpAddress::isMulticast)
      .addBooleanProperty("isPrivate", IpAddress::isPrivate)
      .addBooleanProperty("isUnspecified", IpAddress::isUnspecified)
      .addProperty("scopeId", it -> VmNull.lift(it.getScopeId()))
      .addStringProperty("reverseDnsHostname", IpAddress::getReverseDnsHostname)
      .addProperty("unmapped", IpAddress::getUnmapped);

  public static final VmObjectFactory<IpNetwork> ipNetworkFactory =
    new VmObjectFactory<IpNetwork>(NetModule::getIpNetworkClass)
      .addProperty("base", IpNetwork::base)
      .addIntProperty("prefix", IpNetwork::prefix)
      .addProperty("firstAddress", IpNetwork::getFirstAddress)
      .addProperty("lastAddress", IpNetwork::getLastAddress)
      .addProperty("reverseDnsZone", it -> VmNull.lift(it.getReverseDnsZone()));

  public static final VmObjectFactory<MacAddress> macAddressFactory =
      new VmObjectFactory<MacAddress>(NetModule::getMacAddressClass).addProperty("bytes", it ->
        new VmBytes(it.getBytes())
        );

  public static IpAddress getIpAddress(VmTyped addr) {
    assert addr.getVmClass() == NetModule.getIpAddressClass();
    return (IpAddress) addr.getExtraStorage();
  }

  public static IpNetwork getIpNetwork(VmTyped addr) {
    assert addr.getVmClass() == NetModule.getIpNetworkClass();
    return (IpNetwork) addr.getExtraStorage();
  }

  public static final class ParseError extends Exception {

    private final String messageName;
    private final Object[] args;

    ParseError(String messageName, Object... args) {
      super();
      this.messageName = messageName;
      this.args = args;
    }

    public String getMessageName() {
      return messageName;
    }

    public Object[] getArgs() {
      return args;
    }

    @Override
    public String getMessage() {
      return ErrorMessages.create(messageName, args);
    }
  }
}
