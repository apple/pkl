package org.pkl.core.stdlib.net;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import org.jspecify.annotations.Nullable;
import org.pkl.core.runtime.VmList;
import org.pkl.core.stdlib.net.IpAddress.Ipv4Address;
import org.pkl.core.stdlib.net.IpAddress.Ipv6Address;
import org.pkl.core.stdlib.net.IpMacFactories.ParseError;

public record IpNetwork(IpAddress base, long prefix) {
  
  private interface ParseIpFunction {
    IpAddress parse(String str) throws ParseError;
  }
  
  @TruffleBoundary
  public static IpNetwork parseIpv4(String cidr) throws ParseError {
    return doParse(cidr, Ipv4Address::parse);
  }

  @TruffleBoundary
  public static IpNetwork parseIpv6(String cidr) throws ParseError {
    return doParse(cidr, Ipv6Address::parse);
  }
  
  private static IpNetwork doParse(String cidr, ParseIpFunction parseIp) throws ParseError {
    var slashIdx = cidr.lastIndexOf('/');
    if (slashIdx == -1) {
      throw new ParseError("TODO");
    }
    var baseStr = cidr.substring(0, slashIdx);
    var base = parseIp.parse(baseStr);
    if (base.getScopeId() != null) {
      throw new ParseError("TODO");
    }
    var prefixStr = cidr.substring(slashIdx + 1);
    try {
      var prefix = Long.parseLong(prefixStr);
      if (prefix < 0 || prefix > base.getBitWidth()) {
        throw new ParseError("TODO");
      }
      return new IpNetwork(base, prefix);
    } catch (NumberFormatException e) {
      throw new ParseError("TODO");
    }
  }
  
  public IpAddress getFirstAddress() {
    return base.getFirstAddress(prefix);
  }

  public IpAddress getLastAddress() {
    return base.getLastAddress(prefix);
  }
  
  public boolean contains(IpAddress addr) {
    
    
    // return Integer.compareUnsigned(getFirstAddress(repr, prefix), ip) <= 0
    //          && Integer.compareUnsigned(ip, getLastAddress(repr, prefix)) <= 0;
    
    
    
    
//    var base = getIpv6Base(self);
//      var repr = getIpv6Repr(base);
//      var scopeId = getIpv6ScopeId(base);
//
//      var otherRepr = getIpv6Repr(addr);
//      var otherScopeId = getIpv6ScopeId(addr);
//
//      if (scopeId != null && otherScopeId != null && !Objects.equals(scopeId, otherScopeId))
//        return false;
//
//      var prefix = getIpv6Prefix(self);
//      return getFirstAddress(repr, prefix).le(otherRepr)
//          && otherRepr.le(getLastAddress(repr, prefix));
  }

  public boolean contains(IpNetwork net) {
    
//      return prefix <= netPrefix
//        && getFirstAddress(repr, prefix) == getFirstAddress(netRepr, prefix);
    
    
    
    
//    var base = getIpv6Base(self);
//      var repr = getIpv6Repr(base);
//      var scopeId = getIpv6ScopeId(base);
//
//      var netBase = getIpv6Base(net);
//      var netRepr = getIpv6Repr(netBase);
//      var netScopeId = getIpv6ScopeId(netBase);
//
//      if (scopeId != null && netScopeId != null && !Objects.equals(scopeId, netScopeId))
//        return false;
//
//      var prefix = getIpv6Prefix(self);
//      var netPrefix = getIpv6Prefix(net);
//      return prefix <= netPrefix
//          && getFirstAddress(repr, prefix).equals(getFirstAddress(netRepr, prefix));
  }

  public boolean overlaps(IpNetwork net) {
    
  }
  
  public VmList subdivideTo(long target) {


//    var prefix = getIpv4Prefix(self);
//    var addr = getFirstAddress(getIpv4Repr(getIpv4Base(self)), prefix);
//    if (prefix == target) {
//      return VmList.of(makeIpv4Network(makeIpv4Address(addr), target));
//    }
//    assert target > prefix && target <= Integer.SIZE;
//    var count = 1L << (target - prefix);
//    var step = 1 << (Integer.SIZE - target);
//    var builder = VmList.EMPTY.builder();
//    for (var i = 0L; i < count; i++, addr += step) {
//      builder.add(makeIpv4Network(makeIpv4Address(addr), target));
//    }
//    return builder.build();
    
    
    
    
//    var prefix = getIpv6Prefix(self);
//      var base = getIpv6Base(self);
//      var scopeId = getIpv6ScopeId(base);
//      var addr = getFirstAddress(getIpv6Repr(base), prefix);
//      if (prefix == target) {
//        return VmList.of(makeIpv6Network(makeIpv6Address(addr, scopeId, this), target));
//      }
//      assert target > prefix && target <= UInt128.SIZE;
//      var count = UInt128.mask(target - prefix);
//      var step = UInt128.mask(UInt128.SIZE - target);
//      var builder = VmList.EMPTY.builder();
//      for (var i = UInt128.ZERO; i.lt(count); i = i.add(1), addr = addr.add(step)) {
//        builder.add(makeIpv6Network(makeIpv6Address(addr, scopeId, this), target));
//      }
//      return builder.build();
  }
  
  public IpNetwork subnet(long target, long n) {



//    var prefix = getIpv4Prefix(self);
//    var base = getIpv4Base(self);
//    var init = getFirstAddress(getIpv4Repr(base), prefix);
//    if (prefix == target) {
//      return makeIpv4Network(makeIpv4Address(init), target);
//    }
//    assert target > prefix && target <= Integer.SIZE;
//    var step = 1 << (Integer.SIZE - target);
//    try {
//      var offset = StrictMath.multiplyExact(step, n);
//      return makeIpv4Network(makeIpv4Address((int) (init + offset)), target);
//    } catch (ArithmeticException e) {
//      throw exceptionBuilder().evalError("integerOverflow").build();
//    }
    
    
    
//    var prefix = getIpv6Prefix(self);
//      var base = getIpv6Base(self);
//      var scopeId = getIpv6ScopeId(base);
//      var init = getFirstAddress(getIpv6Repr(base), prefix);
//      if (prefix == target) {
//        return makeIpv6Network(makeIpv6Address(init, scopeId, this), target);
//      }
//      assert target > prefix && target <= UInt128.SIZE;
//      var step = UInt128.mask(UInt128.SIZE - target);
//      try {
//        var offset = step.mult(n);
//        return makeIpv6Network(
//            makeIpv6Address(init.add(offset), getIpv6ScopeId(base), this), target);
//      } catch (ArithmeticException e) {
//        throw exceptionBuilder().evalError("integerOverflow").build();
//      }
  }

  public @Nullable String getReverseDnsZone() {
    return base.getReverseDnsZone(prefix);
  }

  @Override
  public String toString() {
    return String.format("%s/%d", base, prefix);
  }
}
