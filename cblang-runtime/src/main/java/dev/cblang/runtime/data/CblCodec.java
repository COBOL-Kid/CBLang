package dev.cblang.runtime.data;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Objects;

/** Byte-array record buffer codecs for COBOL DISPLAY, zoned, COMP-3, BINARY, and COMP-1/COMP-2. */
public final class CblCodec {
  private CblCodec() {}

  public static String getAlpha(byte[] buf, int off, int len) {
    Objects.requireNonNull(buf, "buf must not be null");
    Objects.checkFromIndexSize(off, len, buf.length);
    if (len == 0) {
      return "";
    }
    char[] cs = new char[len];
    for (int i = 0; i < len; i++) {
      cs[i] = (char) (buf[off + i] & 0xFF);
    }
    return new String(cs);
  }

  public static String getAlpha(byte[] buf, int off, int len, CblEncoding encoding) {
    if (encoding == null || encoding == CblEncoding.ASCII) {
      return getAlpha(buf, off, len);
    }
    return encoding.decodeAlpha(buf, off, len);
  }

  public static void putAlpha(byte[] buf, int off, int len, String s) {
    CblEncoding.ASCII.encodeAlpha(s, buf, off, len);
  }

  public static void putAlpha(byte[] buf, int off, int len, String s, CblEncoding encoding) {
    (encoding == null ? CblEncoding.ASCII : encoding).encodeAlpha(s, buf, off, len);
  }

  /**
   * Copies a raw byte-preserving Latin-1 string (such as output from {@code *ToAlpha}) into {@code
   * buf} without character transcoding, padding any remaining bytes with {@code padByte}.
   */
  public static void putRawAlpha(byte[] buf, int off, int len, String raw, byte padByte) {
    Objects.requireNonNull(buf, "buf must not be null");
    Objects.requireNonNull(raw, "raw must not be null");
    Objects.checkFromIndexSize(off, len, buf.length);
    int n = Math.min(raw.length(), len);
    for (int i = 0; i < n; i++) {
      char c = raw.charAt(i);
      if (c > 0xFF) {
        throw new IllegalArgumentException(
            String.format(
                Locale.ROOT,
                "Character U+%04X is not representable as a single raw byte",
                (int) c));
      }
    }
    for (int i = 0; i < n; i++) {
      buf[off + i] = (byte) raw.charAt(i);
    }
    for (int i = n; i < len; i++) {
      buf[off + i] = padByte;
    }
  }

  public static long getZonedLong(byte[] buf, int off, int digits, int signMode) {
    boolean neg = false;
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      neg = (buf[off + digits] == (byte) '-');
    } else if (signMode == 4) {
      neg = (buf[off] == (byte) '-');
    }
    long v = 0L;
    for (int i = 0; i < digits; i++) {
      char c = (char) (buf[digitOff + i] & 0xFF);
      int d = 0;
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        if (c == '{') {
          // Positive overpunched zero; d is already 0.
        } else if (c >= 'A' && c <= 'I') {
          d = c - 'A' + 1;
        } else if (c == '}') {
          neg = true;
        } else if (c >= 'J' && c <= 'R') {
          d = c - 'J' + 1;
          neg = true;
        } else if (c >= '0' && c <= '9') {
          d = c - '0';
        }
      } else if (c >= '0' && c <= '9') {
        d = c - '0';
      }
      v = v * 10L + d;
    }
    return neg ? -v : v;
  }

  public static long getZonedLong(
      byte[] buf, int off, int digits, int signMode, CblEncoding encoding) {
    if (encoding == null || !encoding.isEbcdic()) {
      return getZonedLong(buf, off, digits, signMode);
    }
    boolean neg = false;
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      neg = ((buf[off + digits] & 0xFF) == 0x60);
    } else if (signMode == 4) {
      neg = ((buf[off] & 0xFF) == 0x60);
    }
    long v = 0L;
    for (int i = 0; i < digits; i++) {
      int b = buf[digitOff + i] & 0xFF;
      int zone = b & 0xF0;
      int low = b & 0x0F;
      int d = 0;
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        if (low <= 9) {
          if (zone == 0xB0 || zone == 0xD0) {
            d = low;
            neg = true;
          } else if (zone == 0xA0 || zone == 0xC0 || zone == 0xE0 || zone == 0xF0) {
            d = low;
          }
        }
      } else if (zone == 0xF0 && low <= 9) {
        d = low;
      }
      v = v * 10L + d;
    }
    return neg ? -v : v;
  }

  public static void putZonedLong(byte[] buf, int off, int digits, int signMode, long v) {
    boolean neg = signMode != 0 && v < 0L;
    long rem = v;
    int digitOff = (signMode == 4) ? off + 1 : off;
    boolean anyNonZeroDigit = false;
    for (int i = digits - 1; i >= 0; i--) {
      int d = Math.abs((int) (rem % 10L));
      rem /= 10L;
      if (d != 0) {
        anyNonZeroDigit = true;
      }
      buf[digitOff + i] = (byte) ('0' + d);
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    if (signMode == 1 || signMode == 2) {
      int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
      int d = buf[pos] - '0';
      buf[pos] = (byte) (neg ? (d == 0 ? '}' : ('J' + d - 1)) : (d == 0 ? '{' : ('A' + d - 1)));
    } else if (signMode == 3) {
      buf[off + digits] = (byte) (neg ? '-' : '+');
    } else if (signMode == 4) {
      buf[off] = (byte) (neg ? '-' : '+');
    }
  }

  public static void putZonedLong(
      byte[] buf, int off, int digits, int signMode, long v, CblEncoding encoding) {
    if (encoding == null || !encoding.isEbcdic()) {
      putZonedLong(buf, off, digits, signMode, v);
      return;
    }
    boolean neg = signMode != 0 && v < 0L;
    long rem = v;
    int digitOff = (signMode == 4) ? off + 1 : off;
    boolean anyNonZeroDigit = false;
    for (int i = digits - 1; i >= 0; i--) {
      int d = Math.abs((int) (rem % 10L));
      rem /= 10L;
      if (d != 0) {
        anyNonZeroDigit = true;
      }
      buf[digitOff + i] = (byte) (0xF0 | d);
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    if (signMode == 1 || signMode == 2) {
      int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
      int d = buf[pos] & 0x0F;
      buf[pos] = (byte) ((neg ? 0xD0 : 0xC0) | d);
    } else if (signMode == 3) {
      buf[off + digits] = (byte) (neg ? 0x60 : 0x4E);
    } else if (signMode == 4) {
      buf[off] = (byte) (neg ? 0x60 : 0x4E);
    }
  }

  public static BigDecimal getZonedDec(byte[] buf, int off, int intD, int fracD, int signMode) {
    int digits = intD + fracD;
    boolean neg = false;
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      neg = (buf[off + digits] == (byte) '-');
    } else if (signMode == 4) {
      neg = (buf[off] == (byte) '-');
    }
    char[] cs = new char[digits + 1];
    for (int i = 0; i < digits; i++) {
      char c = (char) (buf[digitOff + i] & 0xFF);
      int d = 0;
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        if (c == '{') {
          // Positive overpunched zero; d is already 0.
        } else if (c >= 'A' && c <= 'I') {
          d = c - 'A' + 1;
        } else if (c == '}') {
          neg = true;
        } else if (c >= 'J' && c <= 'R') {
          d = c - 'J' + 1;
          neg = true;
        } else if (c >= '0' && c <= '9') {
          d = c - '0';
        }
      } else if (c >= '0' && c <= '9') {
        d = c - '0';
      }
      cs[i + 1] = (char) ('0' + d);
    }
    cs[0] = neg ? '-' : '+';
    return new BigDecimal(cs).movePointLeft(fracD);
  }

  public static BigDecimal getZonedDec(
      byte[] buf, int off, int intD, int fracD, int signMode, CblEncoding encoding) {
    if (encoding == null || !encoding.isEbcdic()) {
      return getZonedDec(buf, off, intD, fracD, signMode);
    }
    int digits = intD + fracD;
    boolean neg = false;
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      neg = ((buf[off + digits] & 0xFF) == 0x60);
    } else if (signMode == 4) {
      neg = ((buf[off] & 0xFF) == 0x60);
    }
    char[] cs = new char[digits + 1];
    for (int i = 0; i < digits; i++) {
      int b = buf[digitOff + i] & 0xFF;
      int zone = b & 0xF0;
      int low = b & 0x0F;
      int d = 0;
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        if (low <= 9) {
          if (zone == 0xB0 || zone == 0xD0) {
            d = low;
            neg = true;
          } else if (zone == 0xA0 || zone == 0xC0 || zone == 0xE0 || zone == 0xF0) {
            d = low;
          }
        }
      } else if (zone == 0xF0 && low <= 9) {
        d = low;
      }
      cs[i + 1] = (char) ('0' + d);
    }
    cs[0] = neg ? '-' : '+';
    return new BigDecimal(cs).movePointLeft(fracD);
  }

  public static void putZonedDec(
      byte[] buf, int off, int intD, int fracD, int signMode, BigDecimal v) {
    int digits = intD + fracD;
    BigDecimal scaled = v.setScale(fracD, RoundingMode.DOWN);
    boolean neg = signMode != 0 && scaled.signum() < 0;
    String s = scaled.abs().unscaledValue().toString();
    int digitOff = (signMode == 4) ? off + 1 : off;
    int pad = digits - s.length();
    boolean anyNonZeroDigit = false;
    for (int i = 0; i < digits; i++) {
      char ch = (i < pad) ? '0' : s.charAt(i - pad);
      if (ch != '0') {
        anyNonZeroDigit = true;
      }
      buf[digitOff + i] = (byte) ch;
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    if (signMode == 1 || signMode == 2) {
      int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
      int d = buf[pos] - '0';
      buf[pos] = (byte) (neg ? (d == 0 ? '}' : ('J' + d - 1)) : (d == 0 ? '{' : ('A' + d - 1)));
    } else if (signMode == 3) {
      buf[off + digits] = (byte) (neg ? '-' : '+');
    } else if (signMode == 4) {
      buf[off] = (byte) (neg ? '-' : '+');
    }
  }

  public static void putZonedDec(
      byte[] buf, int off, int intD, int fracD, int signMode, BigDecimal v, CblEncoding encoding) {
    if (encoding == null || !encoding.isEbcdic()) {
      putZonedDec(buf, off, intD, fracD, signMode, v);
      return;
    }
    int digits = intD + fracD;
    BigDecimal scaled = v.setScale(fracD, RoundingMode.DOWN);
    boolean neg = signMode != 0 && scaled.signum() < 0;
    String s = scaled.abs().unscaledValue().toString();
    int digitOff = (signMode == 4) ? off + 1 : off;
    int pad = digits - s.length();
    boolean anyNonZeroDigit = false;
    for (int i = 0; i < digits; i++) {
      int d = (i < pad) ? 0 : (s.charAt(i - pad) - '0');
      if (d != 0) {
        anyNonZeroDigit = true;
      }
      buf[digitOff + i] = (byte) (0xF0 | d);
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    if (signMode == 1 || signMode == 2) {
      int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
      int d = buf[pos] & 0x0F;
      buf[pos] = (byte) ((neg ? 0xD0 : 0xC0) | d);
    } else if (signMode == 3) {
      buf[off + digits] = (byte) (neg ? 0x60 : 0x4E);
    } else if (signMode == 4) {
      buf[off] = (byte) (neg ? 0x60 : 0x4E);
    }
  }

  public static long getComp3Long(byte[] buf, int off, int digits, boolean signed) {
    int byteLen = (digits / 2) + 1;
    int signNibble = buf[off + byteLen - 1] & 0x0F;
    boolean neg = signed && (signNibble == 0x0B || signNibble == 0x0D);
    long v = 0L;
    int totalNibbles = byteLen * 2 - 1;
    int startNibble = totalNibbles - digits;
    for (int n = startNibble; n < totalNibbles; n++) {
      int b = buf[off + (n / 2)] & 0xFF;
      int d = (n % 2 == 0) ? (b >>> 4) : (b & 0x0F);
      v = v * 10L + d;
    }
    return neg ? -v : v;
  }

  public static void putComp3Long(byte[] buf, int off, int digits, boolean signed, long v) {
    int byteLen = (digits / 2) + 1;
    for (int i = 0; i < byteLen; i++) {
      buf[off + i] = 0;
    }
    boolean neg = signed && v < 0L;
    long rem = v;
    int nibbleIdx = byteLen * 2 - 2;
    boolean anyNonZeroDigit = false;
    for (int i = 0; i < digits; i++) {
      int d = Math.abs((int) (rem % 10L));
      rem /= 10L;
      if (d != 0) {
        anyNonZeroDigit = true;
      }
      int bytePos = off + (nibbleIdx / 2);
      if (nibbleIdx % 2 == 0) {
        buf[bytePos] = (byte) ((buf[bytePos] & 0x0F) | (d << 4));
      } else {
        buf[bytePos] = (byte) ((buf[bytePos] & 0xF0) | d);
      }
      nibbleIdx--;
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    int signNibble = !signed ? 0x0F : (neg ? 0x0D : 0x0C);
    buf[off + byteLen - 1] = (byte) ((buf[off + byteLen - 1] & 0xF0) | signNibble);
  }

  public static BigDecimal getComp3Dec(byte[] buf, int off, int intD, int fracD, boolean signed) {
    int digits = intD + fracD;
    int byteLen = (digits / 2) + 1;
    int signNibble = buf[off + byteLen - 1] & 0x0F;
    boolean neg = signed && (signNibble == 0x0B || signNibble == 0x0D);
    char[] cs = new char[digits + 1];
    cs[0] = neg ? '-' : '+';
    int totalNibbles = byteLen * 2 - 1;
    int startNibble = totalNibbles - digits;
    for (int i = 0; i < digits; i++) {
      int n = startNibble + i;
      int b = buf[off + (n / 2)] & 0xFF;
      int d = (n % 2 == 0) ? (b >>> 4) : (b & 0x0F);
      cs[i + 1] = (char) ('0' + d);
    }
    return new BigDecimal(cs).movePointLeft(fracD);
  }

  public static void putComp3Dec(
      byte[] buf, int off, int intD, int fracD, boolean signed, BigDecimal v) {
    int digits = intD + fracD;
    int byteLen = (digits / 2) + 1;
    for (int i = 0; i < byteLen; i++) {
      buf[off + i] = 0;
    }
    BigDecimal scaled = v.setScale(fracD, RoundingMode.DOWN);
    boolean neg = signed && scaled.signum() < 0;
    String s = scaled.abs().unscaledValue().toString();
    int nibbleIdx = byteLen * 2 - 2;
    int sIdx = s.length() - 1;
    boolean anyNonZeroDigit = false;
    for (int i = 0; i < digits; i++) {
      int d = (sIdx >= 0) ? (s.charAt(sIdx--) - '0') : 0;
      if (d != 0) {
        anyNonZeroDigit = true;
      }
      int bytePos = off + (nibbleIdx / 2);
      if (nibbleIdx % 2 == 0) {
        buf[bytePos] = (byte) ((buf[bytePos] & 0x0F) | (d << 4));
      } else {
        buf[bytePos] = (byte) ((buf[bytePos] & 0xF0) | d);
      }
      nibbleIdx--;
    }
    if (!anyNonZeroDigit) {
      neg = false;
    }
    int signNibble = !signed ? 0x0F : (neg ? 0x0D : 0x0C);
    buf[off + byteLen - 1] = (byte) ((buf[off + byteLen - 1] & 0xF0) | signNibble);
  }

  public static long getBinLong(byte[] buf, int off, int bytes, boolean signed) {
    if (bytes == 2) {
      int v = ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
      return signed ? (short) v : (v & 0xFFFFL);
    }
    if (bytes == 4) {
      int v =
          ((buf[off] & 0xFF) << 24)
              | ((buf[off + 1] & 0xFF) << 16)
              | ((buf[off + 2] & 0xFF) << 8)
              | (buf[off + 3] & 0xFF);
      return signed ? v : (v & 0xFFFFFFFFL);
    }
    long v = 0L;
    for (int i = 0; i < 8; i++) {
      v = (v << 8) | (buf[off + i] & 0xFFL);
    }
    if (!signed && v < 0L) {
      throw new ArithmeticException("Unsigned binary value exceeds Long.MAX_VALUE");
    }
    return v;
  }

  public static void putBinLong(byte[] buf, int off, int bytes, long v) {
    for (int i = bytes - 1; i >= 0; i--) {
      buf[off + i] = (byte) (v & 0xFFL);
      v >>>= 8;
    }
  }

  public static void putBinDec(byte[] buf, int off, int bytes, int fracD, BigDecimal v) {
    long unscaled = v.setScale(fracD, RoundingMode.DOWN).unscaledValue().longValue();
    for (int i = bytes - 1; i >= 0; i--) {
      buf[off + i] = (byte) (unscaled & 0xFFL);
      unscaled >>>= 8;
    }
  }

  public static float getComp1(byte[] buf, int off) {
    int bits =
        ((buf[off] & 0xFF) << 24)
            | ((buf[off + 1] & 0xFF) << 16)
            | ((buf[off + 2] & 0xFF) << 8)
            | (buf[off + 3] & 0xFF);
    return Float.intBitsToFloat(bits);
  }

  public static void putComp1(byte[] buf, int off, float v) {
    int bits = Float.floatToRawIntBits(v);
    buf[off] = (byte) (bits >>> 24);
    buf[off + 1] = (byte) (bits >>> 16);
    buf[off + 2] = (byte) (bits >>> 8);
    buf[off + 3] = (byte) bits;
  }

  public static double getComp2(byte[] buf, int off) {
    long bits = 0L;
    for (int i = 0; i < 8; i++) {
      bits = (bits << 8) | (buf[off + i] & 0xFFL);
    }
    return Double.longBitsToDouble(bits);
  }

  public static void putComp2(byte[] buf, int off, double v) {
    long bits = Double.doubleToRawLongBits(v);
    for (int i = 7; i >= 0; i--) {
      buf[off + i] = (byte) (bits & 0xFFL);
      bits >>>= 8;
    }
  }

  private static boolean isValidZonedSlice(byte[] buf, int off, int digits, int signMode) {
    if (buf == null || digits <= 0) {
      return false;
    }
    int extra = (signMode == 3 || signMode == 4) ? 1 : 0;
    if (digits > Integer.MAX_VALUE - extra) {
      return false;
    }
    int byteLen = digits + extra;
    return byteLen > 0 && off >= 0 && off <= buf.length - byteLen;
  }

  public static boolean isZonedNumeric(byte[] buf, int off, int digits, int signMode) {
    if (!isValidZonedSlice(buf, off, digits, signMode)) {
      return false;
    }
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      byte s = buf[off + digits];
      if (s != (byte) '+' && s != (byte) '-') {
        return false;
      }
    } else if (signMode == 4) {
      byte s = buf[off];
      if (s != (byte) '+' && s != (byte) '-') {
        return false;
      }
    }
    for (int i = 0; i < digits; i++) {
      char c = (char) (buf[digitOff + i] & 0xFF);
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        boolean valid =
            (c >= '0' && c <= '9')
                || c == '{'
                || (c >= 'A' && c <= 'I')
                || c == '}'
                || (c >= 'J' && c <= 'R');
        if (!valid) {
          return false;
        }
      } else if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  public static boolean isZonedNumeric(
      byte[] buf, int off, int digits, int signMode, CblEncoding encoding) {
    if (encoding == null || !encoding.isEbcdic()) {
      return isZonedNumeric(buf, off, digits, signMode);
    }
    if (!isValidZonedSlice(buf, off, digits, signMode)) {
      return false;
    }
    int digitOff = (signMode == 4) ? off + 1 : off;
    if (signMode == 3) {
      int s = buf[off + digits] & 0xFF;
      if (s != 0x4E && s != 0x60) {
        return false;
      }
    } else if (signMode == 4) {
      int s = buf[off] & 0xFF;
      if (s != 0x4E && s != 0x60) {
        return false;
      }
    }
    for (int i = 0; i < digits; i++) {
      int b = buf[digitOff + i] & 0xFF;
      int zone = b & 0xF0;
      int low = b & 0x0F;
      if (low > 9) {
        return false;
      }
      boolean overpunch = (signMode == 1 && i == digits - 1) || (signMode == 2 && i == 0);
      if (overpunch) {
        if (zone != 0xA0
            && zone != 0xB0
            && zone != 0xC0
            && zone != 0xD0
            && zone != 0xE0
            && zone != 0xF0) {
          return false;
        }
      } else if (zone != 0xF0) {
        return false;
      }
    }
    return true;
  }

  public static boolean isValidComp3(byte[] buf, int off, int digits, boolean signed) {
    if (digits <= 0) {
      return false;
    }
    int byteLen = (digits / 2) + 1;
    if (buf == null || off < 0 || off > buf.length - byteLen) {
      return false;
    }
    // IBM Enterprise COBOL 6.4 (NUMPROC(NOPFD)): ignore the unused leftmost high nibble on
    // even-digit COMP-3; unsigned COMP-3 requires sign nibble 0xF, signed accepts 0xA..0xF.
    int totalNibbles = byteLen * 2 - 1;
    int startNibble = totalNibbles - digits;
    for (int n = startNibble; n < totalNibbles; n++) {
      int b = buf[off + (n / 2)] & 0xFF;
      int d = (n % 2 == 0) ? (b >>> 4) : (b & 0x0F);
      if (d > 9) {
        return false;
      }
    }
    int signNibble = buf[off + byteLen - 1] & 0x0F;
    return signed ? signNibble >= 0x0A : signNibble == 0x0F;
  }

  public static String zonedLongToAlpha(int digits, int signMode, long v) {
    return zonedLongToAlpha(digits, signMode, v, CblEncoding.ASCII);
  }

  public static String zonedLongToAlpha(int digits, int signMode, long v, CblEncoding encoding) {
    int len = digits + (signMode == 3 || signMode == 4 ? 1 : 0);
    byte[] tmp = new byte[len];
    putZonedLong(tmp, 0, digits, signMode, v, encoding);
    return getAlpha(tmp, 0, len);
  }

  public static String zonedDecToAlpha(int intD, int fracD, int signMode, BigDecimal v) {
    return zonedDecToAlpha(intD, fracD, signMode, v, CblEncoding.ASCII);
  }

  public static String zonedDecToAlpha(
      int intD, int fracD, int signMode, BigDecimal v, CblEncoding encoding) {
    int len = intD + fracD + (signMode == 3 || signMode == 4 ? 1 : 0);
    byte[] tmp = new byte[len];
    putZonedDec(tmp, 0, intD, fracD, signMode, v, encoding);
    return getAlpha(tmp, 0, len);
  }

  public static String comp3LongToAlpha(int digits, boolean signed, long v) {
    int len = (digits / 2) + 1;
    byte[] tmp = new byte[len];
    putComp3Long(tmp, 0, digits, signed, v);
    return getAlpha(tmp, 0, len);
  }

  public static String comp3DecToAlpha(int intD, int fracD, boolean signed, BigDecimal v) {
    int len = ((intD + fracD) / 2) + 1;
    byte[] tmp = new byte[len];
    putComp3Dec(tmp, 0, intD, fracD, signed, v);
    return getAlpha(tmp, 0, len);
  }

  public static String binLongToAlpha(int bytes, long v) {
    byte[] tmp = new byte[bytes];
    putBinLong(tmp, 0, bytes, v);
    return getAlpha(tmp, 0, bytes);
  }

  public static String binDecToAlpha(int bytes, int fracD, BigDecimal v) {
    byte[] tmp = new byte[bytes];
    if (bytes <= 8) {
      putBinDec(tmp, 0, bytes, fracD, v);
    } else {
      byte[] raw = v.setScale(fracD, RoundingMode.DOWN).unscaledValue().toByteArray();
      byte fill = raw.length > 0 && raw[0] < 0 ? (byte) 0xFF : (byte) 0x00;
      java.util.Arrays.fill(tmp, fill);
      int copyLen = Math.min(raw.length, bytes);
      System.arraycopy(raw, raw.length - copyLen, tmp, bytes - copyLen, copyLen);
    }
    return getAlpha(tmp, 0, bytes);
  }

  public static String comp1ToAlpha(float v) {
    byte[] tmp = new byte[4];
    putComp1(tmp, 0, v);
    return getAlpha(tmp, 0, 4);
  }

  public static String comp2ToAlpha(double v) {
    byte[] tmp = new byte[8];
    putComp2(tmp, 0, v);
    return getAlpha(tmp, 0, 8);
  }
}
