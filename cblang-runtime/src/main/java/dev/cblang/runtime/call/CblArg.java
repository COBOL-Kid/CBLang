package dev.cblang.runtime.call;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/** Argument carrier for dynamic and static COBOL {@code CALL} invocations. */
public sealed interface CblArg
    permits CblArg.Reference,
        CblArg.Content,
        CblArg.ContentValue,
        CblArg.ObjectRef,
        CblArg.ByLong,
        CblArg.ByDouble,
        CblArg.ByFloat,
        CblArg.ByObject,
        CblArg.Figurative,
        CblArg.Omitted {

  Omitted OMITTED = Omitted.INSTANCE;

  default boolean isOmitted() {
    return this == OMITTED;
  }

  static CblArg byReference(CblSlice slice) {
    return new Reference(slice);
  }

  static CblArg byReference(byte[] buf, int offset, int length) {
    return new Reference(new CblSlice(buf, offset, length));
  }

  static CblArg byReference(byte[] buf) {
    return new Reference(CblSlice.of(buf));
  }

  static CblArg byContent(CblSlice slice) {
    Objects.requireNonNull(slice, "slice must not be null");
    return new Content(slice);
  }

  static CblArg byContent(byte[] buf, int offset, int length) {
    return new Content(new CblSlice(buf, offset, length));
  }

  static CblArg byContent(byte[] buf) {
    Objects.requireNonNull(buf, "buf must not be null");
    return new Content(CblSlice.of(buf));
  }

  static CblArg byContentValue(Number value) {
    Objects.requireNonNull(value, "value must not be null");
    return new ContentValue(value);
  }

  public static Number snapshotNumber(Number value) {
    Objects.requireNonNull(value, "value must not be null");
    Class<?> cls = value.getClass();
    if (cls == Long.class
        || cls == Integer.class
        || cls == Short.class
        || cls == Byte.class
        || cls == Double.class
        || cls == Float.class
        || cls == BigDecimal.class
        || cls == BigInteger.class) {
      return value;
    }
    if (value instanceof BigDecimal bd) {
      BigInteger unscaled = bd.unscaledValue();
      if (unscaled.getClass() != BigInteger.class) {
        unscaled = new BigInteger(unscaled.toByteArray());
      }
      return new BigDecimal(unscaled, bd.scale());
    }
    if (value instanceof BigInteger bi) {
      return new BigInteger(bi.toByteArray());
    }
    if (value instanceof AtomicInteger ai) {
      return ai.get();
    }
    if (value instanceof AtomicLong al) {
      return al.get();
    }
    if (value instanceof LongAdder || value instanceof LongAccumulator) {
      return value.longValue();
    }
    return value.doubleValue();
  }

  static <T> CblArg objectRef(CblObjectRef<T> ref) {
    return new ObjectRef(ref);
  }

  static CblArg byValue(long value) {
    return new ByLong(value);
  }

  static CblArg byValue(double value) {
    return new ByDouble(value);
  }

  static CblArg byValue(float value) {
    return new ByFloat(value);
  }

  static CblArg byValue(Object value) {
    return new ByObject(value);
  }

  static CblArg byFigurative(String pattern, boolean numericZero) {
    return new Figurative(pattern, numericZero);
  }

  record Reference(CblSlice slice) implements CblArg {
    public Reference {
      Objects.requireNonNull(slice, "slice must not be null");
    }
  }

  /**
   * {@code BY CONTENT} byte-slice argument.
   *
   * <p>The constructor defensively copies the source slice so mutations by the callee cannot affect
   * the caller's storage. Because {@link #slice()} exposes that copied buffer directly for callee
   * access, each {@code Content} instance is single-use and must not be reused across multiple
   * {@code CALL} invocations.
   */
  record Content(CblSlice slice) implements CblArg {
    public Content {
      Objects.requireNonNull(slice, "slice must not be null");
      slice = slice.copy();
    }
  }

  record ContentValue(Number value) implements CblArg {
    public ContentValue {
      Objects.requireNonNull(value, "value must not be null");
      value = snapshotNumber(value);
    }
  }

  record ObjectRef(CblObjectRef<?> ref) implements CblArg {
    public ObjectRef {
      Objects.requireNonNull(ref, "ref must not be null");
    }
  }

  record ByLong(long value) implements CblArg {}

  record ByDouble(double value) implements CblArg {}

  record ByFloat(float value) implements CblArg {}

  record ByObject(Object value) implements CblArg {}

  record Figurative(String pattern, boolean numericZero) implements CblArg {
    public Figurative {
      Objects.requireNonNull(pattern, "pattern must not be null");
      if (pattern.isEmpty()) {
        throw new IllegalArgumentException("pattern must not be empty");
      }
    }
  }

  final class Omitted implements CblArg {
    public static final Omitted INSTANCE = new Omitted();

    private Omitted() {}

    @Override
    public String toString() {
      return "OMITTED";
    }
  }
}
