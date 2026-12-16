package org.pkl.core.stdlib.net;

import org.pkl.core.stdlib.net.IpMacFactories.ParseError;

public record MacAddress(long repr) {
 
  public static MacAddress parse(String str) throws ParseError {
    str = str.replaceAll("[.:-]", "");
    if (str.length() != 12) {
      throw new ParseError("expected 12 hexadecimal digits");
    }
    try {
      return new MacAddress(Long.parseLong(str, 16));
    } catch (NumberFormatException e) {
      throw new ParseError("invalid hexadecimal value");
    }
  }
  
  public byte[] getBytes() {
    return new byte[]{
      (byte)((repr >>> 40) & 0xff),
      (byte)((repr >>> 32) & 0xff),
      (byte)((repr >>> 24) & 0xff),
      (byte)((repr >>> 16) & 0xff),
      (byte)((repr >>> 8) & 0xff),
      (byte)(repr & 0xff),
    };
  }

}
