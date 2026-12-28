package dev.cblang.semantic;

import java.util.Objects;

/**
 * Immutable descriptor of a data item's effective byte length at runtime. Fixed items fold to
 * {@link Constant} for zero runtime overhead and Phase 3 codegen parity.
 */
public sealed interface LengthExpr {
  boolean isConstant();

  /** Maximum static byte length (matches allocated buffer capacity). */
  int maxBytes();

  /** Declared COBOL minimum byte length (uses {@code OCCURS minTimes}). */
  int minBytes();

  /**
   * Minimum possible runtime byte length under Decision #10's {@code 0L} lower-bound clamp for
   * variable {@code OCCURS DEPENDING ON} dimensions.
   */
  int minRuntimeBytes();

  record Constant(int bytes) implements LengthExpr {
    public Constant {
      if (bytes < 0) {
        throw new IllegalArgumentException("bytes must be >= 0: " + bytes);
      }
    }

    @Override
    public boolean isConstant() {
      return true;
    }

    @Override
    public int maxBytes() {
      return bytes;
    }

    @Override
    public int minBytes() {
      return bytes;
    }

    @Override
    public int minRuntimeBytes() {
      return bytes;
    }
  }

  record Add(LengthExpr left, LengthExpr right) implements LengthExpr {
    public Add {
      Objects.requireNonNull(left, "left");
      Objects.requireNonNull(right, "right");
    }

    @Override
    public boolean isConstant() {
      return false;
    }

    @Override
    public int maxBytes() {
      return left.maxBytes() + right.maxBytes();
    }

    @Override
    public int minBytes() {
      return left.minBytes() + right.minBytes();
    }

    @Override
    public int minRuntimeBytes() {
      return left.minRuntimeBytes() + right.minRuntimeBytes();
    }
  }

  record Max(LengthExpr left, LengthExpr right) implements LengthExpr {
    public Max {
      Objects.requireNonNull(left, "left");
      Objects.requireNonNull(right, "right");
    }

    @Override
    public boolean isConstant() {
      return false;
    }

    @Override
    public int maxBytes() {
      return Math.max(left.maxBytes(), right.maxBytes());
    }

    @Override
    public int minBytes() {
      return Math.max(left.minBytes(), right.minBytes());
    }

    @Override
    public int minRuntimeBytes() {
      return Math.max(left.minRuntimeBytes(), right.minRuntimeBytes());
    }
  }

  record Occurs(OccursDimension dimension, LengthExpr elementLength) implements LengthExpr {
    public Occurs {
      Objects.requireNonNull(dimension, "dimension");
      Objects.requireNonNull(elementLength, "elementLength");
    }

    @Override
    public boolean isConstant() {
      return false;
    }

    @Override
    public int maxBytes() {
      return dimension.maxTimes() * elementLength.maxBytes();
    }

    @Override
    public int minBytes() {
      return dimension.minTimes() * elementLength.minBytes();
    }

    @Override
    public int minRuntimeBytes() {
      return dimension.isVariable() ? 0 : dimension.minTimes() * elementLength.minRuntimeBytes();
    }
  }

  static LengthExpr constant(int bytes) {
    return new Constant(bytes);
  }

  static LengthExpr add(LengthExpr a, LengthExpr b) {
    if (a instanceof Constant ca && b instanceof Constant cb) {
      return new Constant(ca.bytes() + cb.bytes());
    }
    if (a instanceof Constant ca && ca.bytes() == 0) {
      return b;
    }
    if (b instanceof Constant cb && cb.bytes() == 0) {
      return a;
    }
    if (a instanceof Add(LengthExpr al, Constant ac) && b instanceof Constant bc) {
      return new Add(al, new Constant(ac.bytes() + bc.bytes()));
    }
    return new Add(a, b);
  }

  static LengthExpr max(LengthExpr a, LengthExpr b) {
    if (a instanceof Constant ca && b instanceof Constant cb) {
      return new Constant(Math.max(ca.bytes(), cb.bytes()));
    }
    return new Max(a, b);
  }

  static LengthExpr occurs(OccursDimension dim, LengthExpr elementLength) {
    if (!dim.isVariable() && elementLength instanceof Constant ec) {
      return new Constant(dim.maxTimes() * ec.bytes());
    }
    if (elementLength instanceof Constant ec && ec.bytes() == 0) {
      return new Constant(0);
    }
    return new Occurs(dim, elementLength);
  }
}
