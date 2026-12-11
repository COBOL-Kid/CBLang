package dev.cblang.runtime.data;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Fixed-width COBOL alphanumeric, numeric, rounding, size-error, and subscript helpers. */
public final class CblData {
  private CblData() {}

  public static String fixAlpha(String s, int n) {
    if (s.length() >= n) {
      return s.substring(0, n);
    }
    return s + " ".repeat(n - s.length());
  }

  public static long fixLong(long v, long mod, boolean signed) {
    long r = v % mod;
    return (!signed && r < 0L) ? -r : r;
  }

  public static long decToLong(BigDecimal v, long mod, boolean signed) {
    if (v.signum() == 0 || v.scale() <= -18 || (long) v.precision() - v.scale() <= 0L) {
      return 0L;
    }
    long r = v.setScale(0, RoundingMode.DOWN).remainder(BigDecimal.valueOf(mod)).longValue();
    return (!signed && r < 0L) ? -r : r;
  }

  public static BigDecimal fixDec(BigDecimal v, int m, int k, boolean signed) {
    if (v.signum() == 0
        || (long) v.precision() - v.scale() <= -(long) k
        || (v.scale() < 0 && -(long) v.scale() >= m)) {
      return BigDecimal.ZERO.setScale(k);
    }
    v = v.setScale(k, RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      v = v.remainder(BigDecimal.ONE.scaleByPowerOfTen(m)).setScale(k, RoundingMode.DOWN);
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k) : v;
  }

  public static String fmtLong(long v, int m) {
    boolean neg = v < 0L;
    String digits = neg ? Long.toString(v).substring(1) : Long.toString(v);
    int pad = m - digits.length();
    if (pad > 0) {
      digits = "0".repeat(pad) + digits;
    }
    return neg ? "-" + digits : digits;
  }

  public static String fmtDec(BigDecimal v, int m, int k) {
    v = v.setScale(k, RoundingMode.DOWN);
    boolean neg = v.signum() < 0;
    String plain = (neg ? v.negate() : v).toPlainString();
    if (k == 0) {
      int pad = m - plain.length();
      if (pad > 0) {
        plain = "0".repeat(pad) + plain;
      }
      return neg ? "-" + plain : plain;
    }
    int dot = plain.indexOf('.');
    String intPart = m == 0 ? "" : plain.substring(0, dot);
    String fracPart = plain.substring(dot + 1);
    if (m > 0 && intPart.length() < m) {
      intPart = "0".repeat(m - intPart.length()) + intPart;
    }
    return (neg ? "-" : "") + intPart + "." + fracPart;
  }

  public static int cmpAlpha(String a, String b) {
    int lenA = a.length();
    int lenB = b.length();
    int max = Math.max(lenA, lenB);
    for (int i = 0; i < max; i++) {
      char ca = i < lenA ? a.charAt(i) : ' ';
      char cb = i < lenB ? b.charAt(i) : ' ';
      if (ca != cb) {
        return ca - cb;
      }
    }
    return 0;
  }

  public static String intToAlpha(long v, int m, int n) {
    String d = v < 0L ? Long.toString(v).substring(1) : Long.toString(v);
    if (d.length() < m) {
      d = "0".repeat(m - d.length()) + d;
    }
    return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
  }

  public static String decIntToAlpha(BigDecimal v, int m, int n) {
    String d = v.setScale(0, RoundingMode.DOWN).abs().toPlainString();
    if (d.length() < m) {
      d = "0".repeat(m - d.length()) + d;
    }
    return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
  }

  public static BigDecimal floatToDec(float v) {
    if (!Float.isFinite(v)) {
      throw new ArithmeticException("Non-finite floating-point value");
    }
    return new BigDecimal(Float.toString(v));
  }

  public static BigDecimal doubleToDec(double v) {
    if (!Double.isFinite(v)) {
      throw new ArithmeticException("Non-finite floating-point value");
    }
    return BigDecimal.valueOf(v);
  }

  public static double divDouble(double a, double b) {
    if (b == 0.0d) {
      throw new ArithmeticException("Division by zero");
    }
    return a / b;
  }

  public static BigDecimal pow(BigDecimal base, BigDecimal exp) {
    if (exp.signum() == 0) {
      return BigDecimal.ONE;
    }
    if (base.signum() == 0) {
      if (exp.signum() < 0) {
        throw new ArithmeticException("Zero raised to negative power");
      }
      return BigDecimal.ZERO;
    }
    if (base.compareTo(BigDecimal.ONE) == 0) {
      return BigDecimal.ONE;
    }
    BigDecimal stripped = exp.stripTrailingZeros();
    if (stripped.scale() <= 0) {
      if (base.compareTo(BigDecimal.ONE.negate()) == 0) {
        return (stripped.scale() < 0 || !stripped.unscaledValue().testBit(0))
            ? BigDecimal.ONE
            : BigDecimal.ONE.negate();
      }
      if (stripped.abs().compareTo(BigDecimal.valueOf(999_999_999L)) > 0) {
        throw new ArithmeticException("Exponent out of range");
      }
      return base.pow(stripped.intValueExact(), MathContext.DECIMAL128);
    }
    if (base.signum() < 0) {
      throw new ArithmeticException("Negative base with fractional exponent");
    }
    double res = Math.pow(base.doubleValue(), exp.doubleValue());
    if (!Double.isFinite(res)) {
      throw new ArithmeticException("Exponentiation overflow");
    }
    return BigDecimal.valueOf(res);
  }

  public static double powDouble(double base, double exp) {
    if (base == 0.0d && exp < 0.0d) {
      throw new ArithmeticException("Zero raised to negative power");
    }
    if (base < 0.0d && (!Double.isFinite(exp) || exp != Math.rint(exp))) {
      throw new ArithmeticException("Negative base with non-integer exponent");
    }
    double res = Math.pow(base, exp);
    if (Double.isNaN(res)) {
      throw new ArithmeticException("Invalid exponentiation result");
    }
    return res;
  }

  public static long decToLongRound(BigDecimal v, long mod, boolean signed) {
    if (v.signum() == 0 || v.scale() <= -18 || (long) v.precision() - v.scale() < 0L) {
      return 0L;
    }
    long r = v.setScale(0, RoundingMode.HALF_UP).remainder(BigDecimal.valueOf(mod)).longValue();
    return (!signed && r < 0L) ? -r : r;
  }

  public static BigDecimal fixDecRound(BigDecimal v, int m, int k, boolean signed) {
    if (v.signum() == 0
        || (long) v.precision() - v.scale() < -(long) k
        || (v.scale() < 0 && -(long) v.scale() >= m)) {
      return BigDecimal.ZERO.setScale(k);
    }
    v = v.setScale(k, RoundingMode.HALF_UP);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      v = v.remainder(BigDecimal.ONE.scaleByPowerOfTen(m)).setScale(k, RoundingMode.DOWN);
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k) : v;
  }

  public static long checkDecToLong(BigDecimal v, int m, boolean signed, boolean rounded) {
    if (v.signum() == 0) {
      return 0L;
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits > m) {
      throw new ArithmeticException("Size error");
    }
    if (rounded ? intDigits < 0L : intDigits <= 0L) {
      return 0L;
    }
    v = v.setScale(0, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      throw new ArithmeticException("Size error");
    }
    long r = v.longValue();
    return (!signed && r < 0L) ? -r : r;
  }

  public static BigDecimal checkFixDec(
      BigDecimal v, int m, int k, boolean signed, boolean rounded) {
    if (v.signum() == 0) {
      return BigDecimal.ZERO.setScale(k);
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits > m) {
      throw new ArithmeticException("Size error");
    }
    if (rounded ? intDigits < -(long) k : intDigits <= -(long) k) {
      return BigDecimal.ZERO.setScale(k);
    }
    v = v.setScale(k, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      throw new ArithmeticException("Size error");
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k) : v;
  }

  public static float checkFloat(float v) {
    if (!Float.isFinite(v)) {
      throw new ArithmeticException("Size error");
    }
    return v + 0.0f;
  }

  public static double checkDouble(double v) {
    if (!Double.isFinite(v)) {
      throw new ArithmeticException("Size error");
    }
    return v + 0.0d;
  }

  public static BigDecimal parseDec(String s) {
    String t = s.trim();
    if (t.isEmpty()) {
      return BigDecimal.ZERO;
    }
    try {
      return new BigDecimal(t);
    } catch (NumberFormatException e) {
      return BigDecimal.ZERO;
    }
  }

  public static int idxCheck(long idx, int max) {
    if (idx < 1L || idx > max) {
      throw new IndexOutOfBoundsException(
          "COBOL subscript out of bounds: " + idx + " (valid: 1.." + max + ")");
    }
    return (int) (idx - 1L);
  }
}
