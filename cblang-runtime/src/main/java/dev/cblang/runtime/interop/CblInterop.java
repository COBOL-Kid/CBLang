package dev.cblang.runtime.interop;

import dev.cblang.runtime.data.CblEncoding;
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
    copyBackBytes(src, dst, off, len, CblEncoding.ASCII);
  }

  public static void copyBackBytes(byte[] src, byte[] dst, int off, int len, CblEncoding encoding) {
    byte pad = (encoding == null ? CblEncoding.ASCII : encoding).spaceByte();
    if (src == null) {
      Arrays.fill(dst, off, off + len, pad);
      return;
    }
    int n = Math.min(src.length, len);
    System.arraycopy(src, 0, dst, off, n);
    if (n < len) {
      Arrays.fill(dst, off + n, off + len, pad);
    }
  }

  public static byte[] stringToBytes(String s) {
    return s == null ? new byte[0] : s.getBytes(StandardCharsets.ISO_8859_1);
  }

  public static byte[] stringToBytes(String s, CblEncoding encoding) {
    if (s == null) {
      return new byte[0];
    }
    if (encoding == null || !encoding.isEbcdic()) {
      return s.getBytes(StandardCharsets.ISO_8859_1);
    }
    return encoding.encode(s);
  }

  public static String bytesToString(byte[] bytes) {
    return bytes == null ? "" : new String(bytes, StandardCharsets.ISO_8859_1);
  }

  public static String bytesToString(byte[] bytes, CblEncoding encoding) {
    if (bytes == null) {
      return "";
    }
    if (encoding == null || !encoding.isEbcdic()) {
      return new String(bytes, StandardCharsets.ISO_8859_1);
    }
    return encoding.decode(bytes);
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

  /**
   * Per-call tracker for multiple {@code BY REFERENCE} {@code byte[]} slices sharing a COBOL record
   * buffer. Identical slices reuse the same Java array and copy back once; disjoint slices remain
   * independent; partially overlapping slices are rejected before invocation.
   */
  public static final class RefSliceTracker {
    private final CblEncoding encoding;
    private byte[][] buffers;
    private int[] offsets;
    private int[] lengths;
    private byte[][] slices;
    private int size;

    public RefSliceTracker(int initialCapacity) {
      this(initialCapacity, CblEncoding.ASCII);
    }

    public RefSliceTracker(int initialCapacity, CblEncoding encoding) {
      int cap = Math.max(2, initialCapacity);
      this.encoding = encoding == null ? CblEncoding.ASCII : encoding;
      this.buffers = new byte[cap][];
      this.offsets = new int[cap];
      this.lengths = new int[cap];
      this.slices = new byte[cap][];
    }

    public byte[] slice(byte[] buf, int off, int len) {
      if (buf == null) {
        throw new NullPointerException("Record buffer must not be null");
      }
      if (off < 0 || len < 0 || off > buf.length - len) {
        throw new IndexOutOfBoundsException(
            "Invalid byte slice ["
                + off
                + ", "
                + ((long) off + len)
                + ") for buffer length "
                + buf.length);
      }
      long end = (long) off + len;
      for (int i = 0; i < size; i++) {
        if (buffers[i] != buf) {
          continue;
        }
        int existingOff = offsets[i];
        int existingLen = lengths[i];
        if (existingOff == off && existingLen == len) {
          return slices[i];
        }
        long existingEnd = (long) existingOff + existingLen;
        if (len > 0 && existingLen > 0 && off < existingEnd && existingOff < end) {
          throw new IllegalArgumentException(
              "Partially overlapping BY REFERENCE byte[] arguments are not supported: slice ["
                  + off
                  + ", "
                  + end
                  + ") overlaps ["
                  + existingOff
                  + ", "
                  + existingEnd
                  + ")");
        }
      }
      byte[] copy = sliceBytes(buf, off, len);
      if (size == buffers.length) {
        int newCap = buffers.length * 2;
        buffers = Arrays.copyOf(buffers, newCap);
        offsets = Arrays.copyOf(offsets, newCap);
        lengths = Arrays.copyOf(lengths, newCap);
        slices = Arrays.copyOf(slices, newCap);
      }
      buffers[size] = buf;
      offsets[size] = off;
      lengths[size] = len;
      slices[size] = copy;
      size++;
      return copy;
    }

    public void copyBackAll() {
      for (int i = 0; i < size; i++) {
        copyBackBytes(slices[i], buffers[i], offsets[i], lengths[i], encoding);
      }
    }
  }
}
