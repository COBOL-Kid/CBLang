package dev.cblang.runtime.data;

import java.math.BigDecimal;
import java.math.BigInteger;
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
      return BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY);
    }
    v = v.setScale(k, RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      v = v.remainder(BigDecimal.ONE.scaleByPowerOfTen(m)).setScale(k, RoundingMode.DOWN);
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY) : v;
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
    String rawIntPart = plain.substring(0, dot);
    String intPart = (m == 0 && rawIntPart.equals("0")) ? "" : rawIntPart;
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

  public static int cmpAlpha(String a, String b, CblCollation collation) {
    if (collation == null || collation.isNativeAscii()) {
      return cmpAlpha(a, b);
    }
    return collation.compare(a, b);
  }

  public static int cmpAlphaFigurative(String figPattern, String value) {
    String fig = repeatToLength(figPattern, Math.max(1, value.length()));
    return cmpAlpha(fig, value);
  }

  public static int cmpAlphaFigurative(String figPattern, String value, CblCollation collation) {
    String fig = repeatToLength(figPattern, Math.max(1, value.length()));
    return cmpAlpha(fig, value, collation);
  }

  public static int cmpAlphaToFigurative(String value, String figPattern) {
    String fig = repeatToLength(figPattern, Math.max(1, value.length()));
    return cmpAlpha(value, fig);
  }

  public static int cmpAlphaToFigurative(String value, String figPattern, CblCollation collation) {
    String fig = repeatToLength(figPattern, Math.max(1, value.length()));
    return cmpAlpha(value, fig, collation);
  }

  public static int cmpFigurativeToFigurative(String leftPattern, String rightPattern) {
    String lp = (leftPattern == null || leftPattern.isEmpty()) ? " " : leftPattern;
    String rp = (rightPattern == null || rightPattern.isEmpty()) ? " " : rightPattern;
    int leftLen = lp.length();
    int rightLen = rp.length();
    long limit = (long) leftLen + rightLen;
    for (long i = 0L; i < limit; i++) {
      char ca = lp.charAt((int) (i % leftLen));
      char cb = rp.charAt((int) (i % rightLen));
      if (ca != cb) {
        return ca - cb;
      }
    }
    return 0;
  }

  public static int cmpFigurativeToFigurative(
      String leftPattern, String rightPattern, CblCollation collation) {
    if (collation == null || collation.isNativeAscii()) {
      return cmpFigurativeToFigurative(leftPattern, rightPattern);
    }
    String lp = (leftPattern == null || leftPattern.isEmpty()) ? " " : leftPattern;
    String rp = (rightPattern == null || rightPattern.isEmpty()) ? " " : rightPattern;
    int leftLen = lp.length();
    int rightLen = rp.length();
    long limit = (long) leftLen + rightLen;
    for (long i = 0L; i < limit; i++) {
      char ca = lp.charAt((int) (i % leftLen));
      char cb = rp.charAt((int) (i % rightLen));
      int cmp = collation.compareChar(ca, cb);
      if (cmp != 0) {
        return cmp;
      }
    }
    return 0;
  }

  public static int cmpDouble(double a, double b) {
    if (Double.isNaN(a)) {
      return 1;
    }
    if (Double.isNaN(b)) {
      return -1;
    }
    return a < b ? -1 : (a > b ? 1 : 0);
  }

  private static final BigDecimal BIG_LONG_MAX = BigDecimal.valueOf(Long.MAX_VALUE);
  private static final BigDecimal BIG_LONG_MIN = BigDecimal.valueOf(Long.MIN_VALUE);

  public static long clampToLong(BigDecimal v) {
    if (v == null || v.signum() == 0) {
      return 0L;
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits <= 0L) {
      return 0L;
    }
    if (intDigits > 19L) {
      return v.signum() > 0 ? Long.MAX_VALUE : Long.MIN_VALUE;
    }
    BigDecimal t = v.setScale(0, RoundingMode.DOWN);
    if (t.compareTo(BIG_LONG_MAX) >= 0) {
      return Long.MAX_VALUE;
    }
    if (t.compareTo(BIG_LONG_MIN) <= 0) {
      return Long.MIN_VALUE;
    }
    return t.longValue();
  }

  public static int clampToInt(long v) {
    if (v > Integer.MAX_VALUE) {
      return Integer.MAX_VALUE;
    }
    if (v < Integer.MIN_VALUE) {
      return Integer.MIN_VALUE;
    }
    return (int) v;
  }

  public static String intToAlpha(long v, int m, int n) {
    String d = v < 0L ? Long.toString(v).substring(1) : Long.toString(v);
    if (d.length() < m) {
      d = "0".repeat(m - d.length()) + d;
    } else if (d.length() > m) {
      d = d.substring(d.length() - m);
    }
    return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
  }

  public static String decIntToAlpha(BigDecimal v, int m, int n) {
    String d;
    if (v == null || v.signum() == 0) {
      d = "0";
    } else {
      long intDigits = (long) v.precision() - v.scale();
      if (intDigits <= 0L) {
        d = "0";
      } else if (m <= 0) {
        d = "";
      } else if (v.scale() <= -m) {
        d = "0".repeat(m);
      } else {
        d = v.setScale(0, RoundingMode.DOWN).abs().toPlainString();
      }
    }
    if (d.length() < m) {
      d = "0".repeat(m - d.length()) + d;
    } else if (d.length() > m) {
      d = d.substring(d.length() - m);
    }
    return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
  }

  public static BigDecimal floatToDec(float v) {
    if (!Float.isFinite(v)) {
      throw new ArithmeticException("Non-finite floating-point value");
    }
    // When spacing exceeds 2, the shortest round-trip decimal may differ by whole units.
    if (Math.ulp(v) > 2.0f) {
      return new BigDecimal((double) v);
    }
    return new BigDecimal(Float.toString(v));
  }

  public static BigDecimal doubleToDec(double v) {
    if (!Double.isFinite(v)) {
      throw new ArithmeticException("Non-finite floating-point value");
    }
    // When spacing exceeds 2, the shortest round-trip decimal may differ by whole units.
    if (Math.ulp(v) > 2.0d) {
      return new BigDecimal(v);
    }
    return BigDecimal.valueOf(v);
  }

  static final int EXACT_COMPUTE_MAX_DIGITS = 2_048;
  private static final int FALLBACK_GUARD_DIGITS = 16;
  private static final BigDecimal MAX_POW_EXPONENT = BigDecimal.valueOf(999_999_999L);
  private static final MathContext EXACT_DIV_CONTEXT =
      new MathContext(EXACT_COMPUTE_MAX_DIGITS, RoundingMode.UNNECESSARY);

  private static MathContext fallbackMathContext(int maxOperandPrecision) {
    if (maxOperandPrecision <= 34 - FALLBACK_GUARD_DIGITS) {
      return MathContext.DECIMAL128;
    }
    int digits = Math.min(EXACT_COMPUTE_MAX_DIGITS, maxOperandPrecision + FALLBACK_GUARD_DIGITS);
    return new MathContext(digits, RoundingMode.HALF_EVEN);
  }

  /**
   * Divides two fixed-point decimals, returning an exact quotient for power-of-10 divisors and
   * terminating base-10 quotients up to {@link #EXACT_COMPUTE_MAX_DIGITS} significant digits.
   * Non-terminating or wider quotients round HALF_EVEN to {@code min(2048, max(34,
   * maxOperandPrecision + 16))} significant digits.
   */
  public static BigDecimal div(BigDecimal dividend, BigDecimal divisor) {
    if (divisor.signum() == 0) {
      throw new ArithmeticException("Division by zero");
    }
    if (dividend.signum() == 0) {
      return BigDecimal.ZERO;
    }
    BigDecimal strippedDivisor = divisor.stripTrailingZeros();
    if (strippedDivisor.unscaledValue().abs().equals(BigInteger.ONE)) {
      BigDecimal scaled = dividend.scaleByPowerOfTen(strippedDivisor.scale());
      return strippedDivisor.signum() < 0 ? scaled.negate() : scaled;
    }
    if (dividend.precision() <= EXACT_COMPUTE_MAX_DIGITS
        && strippedDivisor.precision() <= EXACT_COMPUTE_MAX_DIGITS) {
      try {
        return dividend.divide(strippedDivisor, EXACT_DIV_CONTEXT);
      } catch (ArithmeticException ignored) {
        // Non-terminating, exceeds exact precision cap, or scale overflow; fall through.
      }
    }
    return dividend.divide(
        divisor, fallbackMathContext(Math.max(dividend.precision(), divisor.precision())));
  }

  public static double divDouble(double a, double b) {
    if (b == 0.0d) {
      throw new ArithmeticException("Division by zero");
    }
    return a / b;
  }

  public static BigDecimal pow(BigDecimal base, BigDecimal exp) {
    return powInternal(base, exp, false);
  }

  public static BigDecimal powChecked(BigDecimal base, BigDecimal exp) {
    return powInternal(base, exp, true);
  }

  private static BigDecimal powInternal(
      BigDecimal base, BigDecimal exp, boolean sizeErrorOnZeroPowZero) {
    if (exp.signum() == 0) {
      if (sizeErrorOnZeroPowZero && base.signum() == 0) {
        throw new ArithmeticException("Zero raised to zero power");
      }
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
      if (stripped.abs().compareTo(MAX_POW_EXPONENT) > 0) {
        throw new ArithmeticException("Exponent out of range");
      }
      int n = stripped.intValueExact();
      if (n == 1) {
        return base;
      }
      BigDecimal strippedBase = base.stripTrailingZeros();
      if (strippedBase.unscaledValue().abs().equals(BigInteger.ONE)) {
        long newScale = (long) strippedBase.scale() * n;
        if (newScale < Integer.MIN_VALUE || newScale > Integer.MAX_VALUE) {
          throw new ArithmeticException("Exponentiation scale overflow");
        }
        long sign = (strippedBase.signum() < 0 && (n & 1) != 0) ? -1L : 1L;
        return BigDecimal.valueOf(sign, (int) newScale);
      }
      BigDecimal exact =
          n > 0 ? tryExactPositivePow(strippedBase, n) : tryExactNegativePow(strippedBase, -n);
      if (exact != null) {
        return exact;
      }
      return strippedBase.pow(n, fallbackMathContext(base.precision()));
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

  private static BigDecimal tryExactPositivePow(BigDecimal strippedBase, int n) {
    long newScale = (long) strippedBase.scale() * n;
    if (newScale < Integer.MIN_VALUE || newScale > Integer.MAX_VALUE) {
      return null;
    }
    BigInteger mag = strippedBase.unscaledValue().abs();
    // 2^(bitLen - 1) <= mag, so (bitLen - 1) * n <= log2(mag^n) < 4 * EXACT_COMPUTE_MAX_DIGITS
    // for every result within 2048 decimal digits while bounding candidate computation size.
    if ((long) (mag.bitLength() - 1) * n > 4L * EXACT_COMPUTE_MAX_DIGITS) {
      return null;
    }
    BigDecimal result = strippedBase.pow(n);
    return result.precision() <= EXACT_COMPUTE_MAX_DIGITS ? result : null;
  }

  private static BigDecimal tryExactNegativePow(BigDecimal strippedBase, int absN) {
    BigDecimal reciprocal;
    try {
      reciprocal = BigDecimal.ONE.divide(strippedBase, EXACT_DIV_CONTEXT).stripTrailingZeros();
    } catch (ArithmeticException ignored) {
      return null;
    }
    return tryExactPositivePow(reciprocal, absN);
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

  public static double powDoubleChecked(double base, double exp) {
    if (base == 0.0d && exp == 0.0d) {
      throw new ArithmeticException("Zero raised to zero power");
    }
    return powDouble(base, exp);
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
      return BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY);
    }
    v = v.setScale(k, RoundingMode.HALF_UP);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      v = v.remainder(BigDecimal.ONE.scaleByPowerOfTen(m)).setScale(k, RoundingMode.DOWN);
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY) : v;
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
      return BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY);
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits > m) {
      throw new ArithmeticException("Size error");
    }
    if (rounded ? intDigits < -(long) k : intDigits <= -(long) k) {
      return BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY);
    }
    v = v.setScale(k, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
      throw new ArithmeticException("Size error");
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    return v.signum() == 0 ? BigDecimal.ZERO.setScale(k, RoundingMode.UNNECESSARY) : v;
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

  public static BigDecimal parseSeparateSignDec(String s, boolean leading) {
    if (s == null) {
      return BigDecimal.ZERO;
    }
    String t = s.trim();
    if (t.isEmpty()) {
      return BigDecimal.ZERO;
    }
    if (leading) {
      char first = t.charAt(0);
      if (first == '+' || first == '-') {
        String body = t.substring(1).trim();
        if (body.isEmpty()) {
          return BigDecimal.ZERO;
        }
        return parseDec(first + body);
      }
      return parseDec(t);
    }
    char last = t.charAt(t.length() - 1);
    if (last == '+' || last == '-') {
      String body = t.substring(0, t.length() - 1).trim();
      if (body.isEmpty()) {
        return BigDecimal.ZERO;
      }
      return parseDec(last + body);
    }
    return parseDec(t);
  }

  public static int idxCheck(long idx, int max) {
    if (idx < 1L || idx > max) {
      throw new IndexOutOfBoundsException(
          "COBOL subscript out of bounds: " + idx + " (valid: 1.." + max + ")");
    }
    return (int) (idx - 1L);
  }

  public static String fixAlphaRight(String s, int n) {
    if (s.length() >= n) {
      return s.substring(s.length() - n);
    }
    return " ".repeat(n - s.length()) + s;
  }

  public static long fixComp5Long(long v, int bytes, boolean signed) {
    if (!signed) {
      if (v == Long.MIN_VALUE) {
        if (bytes == 8) {
          throw new ArithmeticException("Size error");
        }
        return 0L;
      }
      if (v < 0L) {
        v = -v;
      }
    }
    return switch (bytes) {
      case 2 -> signed ? (short) v : (v & 0xFFFFL);
      case 4 -> signed ? (int) v : (v & 0xFFFFFFFFL);
      default -> v;
    };
  }

  public static long decToComp5Long(BigDecimal v, int bytes, boolean signed, boolean rounded) {
    if (bytes == 8 && !signed) {
      return checkDecToComp5Long(v, bytes, false, rounded);
    }
    if (v.signum() == 0) {
      return 0L;
    }
    long intDigits = (long) v.precision() - v.scale();
    if ((rounded ? intDigits < 0L : intDigits <= 0L) || v.scale() <= -64) {
      return 0L;
    }
    BigDecimal scaled = v.setScale(0, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
    if (!signed && scaled.signum() < 0) {
      scaled = scaled.abs();
    }
    long lowBits = scaled.toBigInteger().longValue();
    return switch (bytes) {
      case 2 -> signed ? (short) lowBits : (lowBits & 0xFFFFL);
      case 4 -> signed ? (int) lowBits : (lowBits & 0xFFFFFFFFL);
      default -> lowBits;
    };
  }

  public static BigDecimal fixComp5Dec(
      BigDecimal v, int bytes, int scale, boolean signed, boolean rounded) {
    // If the scale shift would underflow, the value is already large enough for native overflow.
    BigDecimal unscaled =
        (long) v.scale() - scale < Integer.MIN_VALUE ? v : v.scaleByPowerOfTen(scale);
    return BigDecimal.valueOf(decToComp5Long(unscaled, bytes, signed, rounded), scale);
  }

  public static long checkDecToComp5Long(BigDecimal v, int bytes, boolean signed, boolean rounded) {
    if (v.signum() == 0) {
      return 0L;
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits > 20L) {
      throw new ArithmeticException("Size error");
    }
    if (rounded ? intDigits < 0L : intDigits <= 0L) {
      return 0L;
    }
    BigDecimal scaled = v.setScale(0, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
    if (!signed) {
      BigDecimal abs = scaled.abs();
      BigDecimal max =
          switch (bytes) {
            case 2 -> BigDecimal.valueOf(0xFFFFL);
            case 4 -> BigDecimal.valueOf(0xFFFFFFFFL);
            default -> BigDecimal.valueOf(Long.MAX_VALUE);
          };
      if (abs.compareTo(max) > 0) {
        throw new ArithmeticException("Size error");
      }
      return abs.longValue();
    }
    BigDecimal min =
        switch (bytes) {
          case 2 -> BigDecimal.valueOf(Short.MIN_VALUE);
          case 4 -> BigDecimal.valueOf(Integer.MIN_VALUE);
          default -> BigDecimal.valueOf(Long.MIN_VALUE);
        };
    BigDecimal max =
        switch (bytes) {
          case 2 -> BigDecimal.valueOf(Short.MAX_VALUE);
          case 4 -> BigDecimal.valueOf(Integer.MAX_VALUE);
          default -> BigDecimal.valueOf(Long.MAX_VALUE);
        };
    if (scaled.compareTo(min) < 0 || scaled.compareTo(max) > 0) {
      throw new ArithmeticException("Size error");
    }
    return scaled.longValueExact();
  }

  public static long fixScaledLong(long v, int storageDigits, int trailingP, boolean signed) {
    long scale = pow10(trailingP);
    long mod = pow10(storageDigits);
    long q = (v / scale) % mod;
    if (!signed && q < 0L) {
      q = -q;
    }
    return q * scale;
  }

  public static BigDecimal fixScaledDec(
      BigDecimal v, int storageDigits, int pScale, boolean signed, boolean rounded) {
    RoundingMode mode = rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN;
    if (pScale > 0) {
      if (v.signum() == 0) {
        return BigDecimal.ZERO;
      }
      long shiftedIntDigits = (long) v.precision() - v.scale() - pScale;
      long shiftedScale = (long) v.scale() + pScale;
      if ((rounded ? shiftedIntDigits < 0L : shiftedIntDigits <= 0L)
          || (shiftedScale < 0L && -shiftedScale >= storageDigits)) {
        return BigDecimal.ZERO;
      }
      BigDecimal shifted = v.movePointLeft(pScale).setScale(0, mode);
      if (shifted.signum() != 0 && (long) shifted.precision() - shifted.scale() > storageDigits) {
        shifted = shifted.remainder(BigDecimal.ONE.scaleByPowerOfTen(storageDigits));
      }
      if (!signed && shifted.signum() < 0) {
        shifted = shifted.abs();
      }
      BigDecimal result = shifted.movePointRight(pScale).setScale(0, RoundingMode.DOWN);
      return result.signum() == 0 ? BigDecimal.ZERO : result;
    }
    int totalFrac = (-pScale) + storageDigits;
    BigDecimal zero = BigDecimal.ZERO.setScale(totalFrac, RoundingMode.UNNECESSARY);
    if (v.signum() == 0) {
      return zero;
    }
    long intDigits = (long) v.precision() - v.scale();
    if ((rounded ? intDigits < -(long) totalFrac : intDigits <= -(long) totalFrac)
        || ((long) v.scale() < pScale)) {
      return zero;
    }
    BigDecimal scaled = v.setScale(totalFrac, mode);
    BigDecimal limit = BigDecimal.ONE.scaleByPowerOfTen(pScale);
    if (scaled.abs().compareTo(limit) >= 0) {
      scaled = scaled.remainder(limit).setScale(totalFrac, RoundingMode.DOWN);
    }
    if (!signed && scaled.signum() < 0) {
      scaled = scaled.abs();
    }
    return scaled.signum() == 0 ? zero : scaled;
  }

  public static BigDecimal checkFixScaledDec(
      BigDecimal v, int storageDigits, int pScale, boolean signed, boolean rounded) {
    RoundingMode mode = rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN;
    if (pScale > 0) {
      if (v.signum() == 0) {
        return BigDecimal.ZERO;
      }
      long shiftedIntDigits = (long) v.precision() - v.scale() - pScale;
      if (shiftedIntDigits > storageDigits) {
        throw new ArithmeticException("Size error");
      }
      if (rounded ? shiftedIntDigits < 0L : shiftedIntDigits <= 0L) {
        return BigDecimal.ZERO;
      }
      BigDecimal shifted = v.movePointLeft(pScale).setScale(0, mode);
      if (shifted.signum() != 0 && (long) shifted.precision() - shifted.scale() > storageDigits) {
        throw new ArithmeticException("Size error");
      }
      if (!signed && shifted.signum() < 0) {
        shifted = shifted.abs();
      }
      BigDecimal result = shifted.movePointRight(pScale).setScale(0, RoundingMode.DOWN);
      return result.signum() == 0 ? BigDecimal.ZERO : result;
    }
    int totalFrac = (-pScale) + storageDigits;
    BigDecimal zero = BigDecimal.ZERO.setScale(totalFrac, RoundingMode.UNNECESSARY);
    if (v.signum() == 0) {
      return zero;
    }
    long intDigits = (long) v.precision() - v.scale();
    if (intDigits > pScale) {
      throw new ArithmeticException("Size error");
    }
    if (rounded ? intDigits < -(long) totalFrac : intDigits <= -(long) totalFrac) {
      return zero;
    }
    BigDecimal scaled = v.setScale(totalFrac, mode);
    BigDecimal limit = BigDecimal.ONE.scaleByPowerOfTen(pScale);
    if (scaled.abs().compareTo(limit) >= 0) {
      throw new ArithmeticException("Size error");
    }
    if (!signed && scaled.signum() < 0) {
      scaled = scaled.abs();
    }
    return scaled.signum() == 0 ? zero : scaled;
  }

  public static String repeatToLength(String pattern, int width) {
    if (width <= 0 || pattern == null || pattern.isEmpty()) {
      return "";
    }
    if (pattern.length() == 1) {
      return pattern.repeat(width);
    }
    StringBuilder sb = new StringBuilder(width);
    while (sb.length() < width) {
      int rem = width - sb.length();
      if (rem >= pattern.length()) {
        sb.append(pattern);
      } else {
        sb.append(pattern, 0, rem);
      }
    }
    return sb.toString();
  }

  public static boolean isNumeric(String s) {
    if (s == null || s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  public static boolean isAlphabetic(String s) {
    if (s == null || s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == ' ')) {
        return false;
      }
    }
    return true;
  }

  public static boolean isAlphabeticLower(String s) {
    if (s == null || s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (!((c >= 'a' && c <= 'z') || c == ' ')) {
        return false;
      }
    }
    return true;
  }

  public static boolean isAlphabeticUpper(String s) {
    if (s == null || s.isEmpty()) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (!((c >= 'A' && c <= 'Z') || c == ' ')) {
        return false;
      }
    }
    return true;
  }

  private static long pow10(int exp) {
    long r = 1L;
    for (int i = 0; i < exp; i++) {
      r *= 10L;
    }
    return r;
  }
}
