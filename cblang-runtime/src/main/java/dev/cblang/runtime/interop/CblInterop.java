package dev.cblang.runtime.interop;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Runtime marshaling helpers for COBOL {@code INVOKE} Java interoperability. */
public final class CblInterop {
  private CblInterop() {}

  public static byte[] sliceBytes(byte[] buf, int off, int len) {
    return Arrays.copyOfRange(buf, off, off + len);
  }

  public static void copyBackBytes(byte[] src, byte[] dst, int off, int len) {
    if (src == null) {
      Arrays.fill(dst, off, off + len, (byte) 0x20);
      return;
    }
    int n = Math.min(src.length, len);
    System.arraycopy(src, 0, dst, off, n);
    if (n < len) {
      Arrays.fill(dst, off + n, off + len, (byte) 0x20);
    }
  }

  public static byte[] stringToBytes(String s) {
    return s == null ? new byte[0] : s.getBytes(StandardCharsets.ISO_8859_1);
  }

  public static String bytesToString(byte[] bytes) {
    return bytes == null ? "" : new String(bytes, StandardCharsets.ISO_8859_1);
  }

  public static String toStringOrEmpty(CharSequence cs) {
    return cs == null ? "" : cs.toString();
  }

  public static boolean toBoolean(long v) {
    return v != 0L;
  }

  public static boolean toBoolean(BigDecimal v) {
    return v != null && v.signum() != 0;
  }

  public static long fromBoolean(boolean v) {
    return v ? 1L : 0L;
  }

  public static long fromBoolean(Boolean v) {
    return Boolean.TRUE.equals(v) ? 1L : 0L;
  }

  public static long unboxLong(Number n) {
    return n == null ? 0L : n.longValue();
  }

  public static double unboxDouble(Number n) {
    return n == null ? 0.0d : n.doubleValue();
  }

  public static float unboxFloat(Number n) {
    return n == null ? 0.0f : n.floatValue();
  }

  public static float requireFiniteFloat(float v) {
    if (!Float.isFinite(v)) {
      throw new ArithmeticException("Non-finite float return value from Java INVOKE: " + v);
    }
    return v + 0.0f;
  }

  public static double requireFiniteDouble(double v) {
    if (!Double.isFinite(v)) {
      throw new ArithmeticException("Non-finite double return value from Java INVOKE: " + v);
    }
    return v + 0.0d;
  }

  public static BigDecimal nonNullDec(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }
}
