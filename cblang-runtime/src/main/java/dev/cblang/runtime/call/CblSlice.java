package dev.cblang.runtime.call;

import java.util.Arrays;
import java.util.Objects;

/**
 * Bounds-validated view over a backing byte array used for zero-copy {@code BY REFERENCE} and
 * {@code LINKAGE SECTION} parameter passing.
 */
public record CblSlice(byte[] buf, int offset, int length) {
  public CblSlice {
    Objects.requireNonNull(buf, "buf must not be null");
    if (offset < 0 || length < 0 || offset > buf.length - length) {
      throw new IndexOutOfBoundsException(
          "Slice [offset="
              + offset
              + ", length="
              + length
              + "] out of bounds for length "
              + buf.length);
    }
  }

  public static CblSlice of(byte[] buf) {
    Objects.requireNonNull(buf, "buf must not be null");
    return new CblSlice(buf, 0, buf.length);
  }

  public static CblSlice copyOf(byte[] buf, int offset, int length) {
    Objects.requireNonNull(buf, "buf must not be null");
    if (offset < 0 || length < 0 || offset > buf.length - length) {
      throw new IndexOutOfBoundsException(
          "Slice [offset="
              + offset
              + ", length="
              + length
              + "] out of bounds for length "
              + buf.length);
    }
    byte[] copy = Arrays.copyOfRange(buf, offset, offset + length);
    return new CblSlice(copy, 0, copy.length);
  }

  public CblSlice copy() {
    byte[] copy = Arrays.copyOfRange(buf, offset, offset + length);
    return new CblSlice(copy, 0, copy.length);
  }

  public CblSlice slice(int relOffset, int subLength) {
    if (relOffset < 0 || subLength < 0 || relOffset > length - subLength) {
      throw new IndexOutOfBoundsException(
          "Sub-slice [offset="
              + relOffset
              + ", length="
              + subLength
              + "] out of bounds for slice length "
              + length);
    }
    return new CblSlice(buf, offset + relOffset, subLength);
  }

  public byte[] toByteArray() {
    return Arrays.copyOfRange(buf, offset, offset + length);
  }

  public void requireMinLength(int minLength, String paramName) {
    if (length < minLength) {
      throw new CblLinkageException(
          "LINKAGE parameter '"
              + paramName
              + "' requires at least "
              + minLength
              + " bytes, but caller passed "
              + length);
    }
  }
}
