package dev.cblang.codegen;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

// On-demand standalone runtime helpers and compile-time literal/initializer fitting utilities.
final class CodegenHelpers {
  private static final char[] HEX = "0123456789abcdef".toCharArray();
  // 16,000 chars * max 3 bytes in Modified UTF-8 = 48,000 bytes (< 65,535 JVM constant limit).
  private static final int MAX_STRING_CHUNK = 16_000;

  private CodegenHelpers() {}

  // Order defines deterministic emission order at the bottom of the generated class.
  // Helpers only reference NamingUtil-guarded JDK types unqualified; Throwable uses JLS 6.5.1
  // TypeName `java.lang.ArithmeticException` so neither `01 JAVA` nor `PROGRAM-ID.
  // ARITHMETIC-EXCEPTION` shadows it.
  enum Helper {
    FIX_ALPHA(
        List.of(),
        """
            private static String _cblFixAlpha(String s, int n) {
                if (s.length() >= n) {
                    return s.substring(0, n);
                }
                return s + " ".repeat(n - s.length());
            }
        """),
    FIX_LONG(
        List.of(),
        """
            private static long _cblFixLong(long v, long mod, boolean signed) {
                long r = v % mod;
                return (!signed && r < 0L) ? -r : r;
            }
        """),
    DEC_TO_LONG(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static long _cblDecToLong(BigDecimal v, long mod, boolean signed) {
                if (v.signum() == 0 || v.scale() <= -18 || (long) v.precision() - v.scale() <= 0L) {
                    return 0L;
                }
                long r = v.setScale(0, RoundingMode.DOWN).remainder(BigDecimal.valueOf(mod)).longValue();
                return (!signed && r < 0L) ? -r : r;
            }
        """),
    FIX_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static BigDecimal _cblFixDec(BigDecimal v, int m, int k, boolean signed) {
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
        """),
    FMT_LONG(
        List.of(),
        """
            private static String _cblFmtLong(long v, int m) {
                boolean neg = v < 0L;
                String digits = neg ? Long.toString(v).substring(1) : Long.toString(v);
                int pad = m - digits.length();
                if (pad > 0) {
                    digits = "0".repeat(pad) + digits;
                }
                return neg ? "-" + digits : digits;
            }
        """),
    FMT_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static String _cblFmtDec(BigDecimal v, int m, int k) {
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
        """),
    CMP_ALPHA(
        List.of(),
        """
            private static int _cblCmpAlpha(String a, String b) {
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
        """),
    INT_TO_ALPHA(
        List.of(),
        """
            private static String _cblIntToAlpha(long v, int m, int n) {
                String d = v < 0L ? Long.toString(v).substring(1) : Long.toString(v);
                if (d.length() < m) {
                    d = "0".repeat(m - d.length()) + d;
                }
                return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
            }
        """),
    DEC_INT_TO_ALPHA(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static String _cblDecIntToAlpha(BigDecimal v, int m, int n) {
                String d = v.setScale(0, RoundingMode.DOWN).abs().toPlainString();
                if (d.length() < m) {
                    d = "0".repeat(m - d.length()) + d;
                }
                return d.length() >= n ? d.substring(0, n) : d + " ".repeat(n - d.length());
            }
        """),
    FLOAT_TO_DEC(
        List.of("java.math.BigDecimal"),
        """
            private static BigDecimal _cblFloatToDec(float v) {
                if (!Float.isFinite(v)) {
                    throw new java.lang.ArithmeticException("Non-finite floating-point value");
                }
                return new BigDecimal(Float.toString(v));
            }
        """),
    DOUBLE_TO_DEC(
        List.of("java.math.BigDecimal"),
        """
            private static BigDecimal _cblDoubleToDec(double v) {
                if (!Double.isFinite(v)) {
                    throw new java.lang.ArithmeticException("Non-finite floating-point value");
                }
                return BigDecimal.valueOf(v);
            }
        """),
    DIV_DOUBLE(
        List.of(),
        """
            private static double _cblDivDouble(double a, double b) {
                if (b == 0.0d) {
                    throw new java.lang.ArithmeticException("Division by zero");
                }
                return a / b;
            }
        """),
    POW(
        List.of("java.math.BigDecimal", "java.math.MathContext"),
        """
            private static BigDecimal _cblPow(BigDecimal base, BigDecimal exp) {
                if (exp.signum() == 0) {
                    return BigDecimal.ONE;
                }
                if (base.signum() == 0) {
                    if (exp.signum() < 0) {
                        throw new java.lang.ArithmeticException("Zero raised to negative power");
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
                        throw new java.lang.ArithmeticException("Exponent out of range");
                    }
                    return base.pow(stripped.intValueExact(), MathContext.DECIMAL128);
                }
                if (base.signum() < 0) {
                    throw new java.lang.ArithmeticException("Negative base with fractional exponent");
                }
                double res = Math.pow(base.doubleValue(), exp.doubleValue());
                if (!Double.isFinite(res)) {
                    throw new java.lang.ArithmeticException("Exponentiation overflow");
                }
                return BigDecimal.valueOf(res);
            }
        """),
    POW_DOUBLE(
        List.of(),
        """
            private static double _cblPowDouble(double base, double exp) {
                if (base == 0.0d && exp < 0.0d) {
                    throw new java.lang.ArithmeticException("Zero raised to negative power");
                }
                if (base < 0.0d && (!Double.isFinite(exp) || exp != Math.rint(exp))) {
                    throw new java.lang.ArithmeticException("Negative base with non-integer exponent");
                }
                double res = Math.pow(base, exp);
                if (Double.isNaN(res)) {
                    throw new java.lang.ArithmeticException("Invalid exponentiation result");
                }
                return res;
            }
        """),
    DEC_TO_LONG_ROUND(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static long _cblDecToLongRound(BigDecimal v, long mod, boolean signed) {
                if (v.signum() == 0 || v.scale() <= -18 || (long) v.precision() - v.scale() < 0L) {
                    return 0L;
                }
                long r = v.setScale(0, RoundingMode.HALF_UP).remainder(BigDecimal.valueOf(mod)).longValue();
                return (!signed && r < 0L) ? -r : r;
            }
        """),
    FIX_DEC_ROUND(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static BigDecimal _cblFixDecRound(BigDecimal v, int m, int k, boolean signed) {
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
        """),
    CHECK_DEC_TO_LONG(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static long _cblCheckDecToLong(BigDecimal v, int m, boolean signed, boolean rounded) {
                if (v.signum() == 0) {
                    return 0L;
                }
                long intDigits = (long) v.precision() - v.scale();
                if (intDigits > m) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                if (rounded ? intDigits < 0L : intDigits <= 0L) {
                    return 0L;
                }
                v = v.setScale(0, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
                if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                long r = v.longValue();
                return (!signed && r < 0L) ? -r : r;
            }
        """),
    CHECK_FIX_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static BigDecimal _cblCheckFixDec(
                    BigDecimal v, int m, int k, boolean signed, boolean rounded) {
                if (v.signum() == 0) {
                    return BigDecimal.ZERO.setScale(k);
                }
                long intDigits = (long) v.precision() - v.scale();
                if (intDigits > m) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                if (rounded ? intDigits < -(long) k : intDigits <= -(long) k) {
                    return BigDecimal.ZERO.setScale(k);
                }
                v = v.setScale(k, rounded ? RoundingMode.HALF_UP : RoundingMode.DOWN);
                if (v.signum() != 0 && (long) v.precision() - v.scale() > m) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                if (!signed && v.signum() < 0) {
                    v = v.abs();
                }
                return v.signum() == 0 ? BigDecimal.ZERO.setScale(k) : v;
            }
        """),
    CHECK_FLOAT(
        List.of(),
        """
            private static float _cblCheckFloat(float v) {
                if (!Float.isFinite(v)) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                return v + 0.0f;
            }
        """),
    CHECK_DOUBLE(
        List.of(),
        """
            private static double _cblCheckDouble(double v) {
                if (!Double.isFinite(v)) {
                    throw new java.lang.ArithmeticException("Size error");
                }
                return v + 0.0d;
            }
        """),
    ACCEPT_STDIN(
        List.of(
            "java.io.BufferedReader",
            "java.io.IOException",
            "java.io.InputStreamReader",
            "java.nio.charset.StandardCharsets"),
        """
            private BufferedReader _cblStdin;

            private String _cblReadLine() {
                try {
                    if (_cblStdin == null) {
                        _cblStdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                    }
                    String line = _cblStdin.readLine();
                    return line == null ? "" : line;
                } catch (IOException e) {
                    return "";
                }
            }
        """),
    PARSE_DEC(
        List.of("java.math.BigDecimal"),
        """
            private static BigDecimal _cblParseDec(String s) {
                String t = s.trim();
                if (t.isEmpty()) {
                    return BigDecimal.ZERO;
                }
                try {
                    return new BigDecimal(t);
                } catch (java.lang.NumberFormatException e) {
                    return BigDecimal.ZERO;
                }
            }
        """),
    ACCEPT_DATE(
        List.of("java.time.LocalDate"),
        """
            private static long _cblAcceptDate() {
                LocalDate d = LocalDate.now();
                return ((long) (d.getYear() % 100)) * 10000L + d.getMonthValue() * 100L + d.getDayOfMonth();
            }
        """),
    ACCEPT_DATE_YYYYMMDD(
        List.of("java.time.LocalDate"),
        """
            private static long _cblAcceptDateYyyymmdd() {
                LocalDate d = LocalDate.now();
                return ((long) d.getYear()) * 10000L + d.getMonthValue() * 100L + d.getDayOfMonth();
            }
        """),
    ACCEPT_DAY(
        List.of("java.time.LocalDate"),
        """
            private static long _cblAcceptDay() {
                LocalDate d = LocalDate.now();
                return ((long) (d.getYear() % 100)) * 1000L + d.getDayOfYear();
            }
        """),
    ACCEPT_DAY_YYYYDDD(
        List.of("java.time.LocalDate"),
        """
            private static long _cblAcceptDayYyyyddd() {
                LocalDate d = LocalDate.now();
                return ((long) d.getYear()) * 1000L + d.getDayOfYear();
            }
        """),
    ACCEPT_DAY_OF_WEEK(
        List.of("java.time.LocalDate"),
        """
            private static long _cblAcceptDayOfWeek() {
                return LocalDate.now().getDayOfWeek().getValue();
            }
        """),
    ACCEPT_TIME(
        List.of("java.time.LocalTime"),
        """
            private static long _cblAcceptTime() {
                LocalTime t = LocalTime.now();
                return ((long) t.getHour()) * 1000000L
                        + t.getMinute() * 10000L
                        + t.getSecond() * 100L
                        + (t.getNano() / 10_000_000L);
            }
        """);

    final List<String> requiredImports;
    final String source;

    Helper(List<String> requiredImports, String source) {
      this.requiredImports = requiredImports;
      this.source = source;
    }
  }

  static long pow10Long(int digits) {
    if (digits < 1 || digits > 18) {
      throw new IllegalArgumentException("LONG digits must be in 1..18, got: " + digits);
    }
    long mod = 1L;
    for (int i = 0; i < digits; i++) {
      mod *= 10L;
    }
    return mod;
  }

  static String repeatedCharExpr(char ch, int count) {
    String single = escapeJavaString(String.valueOf(ch));
    return count == 1 ? single : single + ".repeat(" + count + ")";
  }

  static String fitStringLiteralExpr(String value, int width) {
    String prefix = value.length() > width ? value.substring(0, width) : value;
    int pad = width - prefix.length();
    if (prefix.isEmpty()) {
      return repeatedCharExpr(' ', width);
    }
    if (pad == 0) {
      return escapeJavaString(prefix);
    }
    if (width <= 64) {
      return escapeJavaString(prefix + " ".repeat(pad));
    }
    return escapeJavaString(prefix) + " + " + repeatedCharExpr(' ', pad);
  }

  static String fitLongLiteralExpr(BigDecimal value, int integerDigits, boolean signed) {
    if (value.signum() == 0
        || value.scale() <= -18
        || (long) value.precision() - value.scale() <= 0L) {
      return "0L";
    }
    BigDecimal truncated =
        value.setScale(0, RoundingMode.DOWN).remainder(BigDecimal.TEN.pow(integerDigits));
    long fitted = truncated.longValue();
    if (!signed && fitted < 0L) {
      fitted = -fitted;
    }
    return fitted + "L";
  }

  static String zeroBigDecimalExpr(int scale) {
    if (scale == 0) {
      return "BigDecimal.ZERO";
    }
    if (scale <= 64) {
      return "new BigDecimal(\"0." + "0".repeat(scale) + "\")";
    }
    return "BigDecimal.ZERO.setScale(" + scale + ")";
  }

  static String fitBigDecimalLiteralExpr(
      BigDecimal value, int intDigits, int fracDigits, boolean signed) {
    if (value.signum() == 0
        || (long) value.precision() - value.scale() <= -(long) fracDigits
        || (value.scale() < 0 && -(long) value.scale() >= intDigits)) {
      return zeroBigDecimalExpr(fracDigits);
    }
    BigDecimal v = value.setScale(fracDigits, RoundingMode.DOWN);
    if (v.signum() != 0 && (long) v.precision() - v.scale() > intDigits) {
      v =
          v.remainder(BigDecimal.ONE.scaleByPowerOfTen(intDigits))
              .setScale(fracDigits, RoundingMode.DOWN);
    }
    if (!signed && v.signum() < 0) {
      v = v.abs();
    }
    if (v.signum() == 0) {
      return zeroBigDecimalExpr(fracDigits);
    }
    return "new BigDecimal(" + escapeJavaString(v.toPlainString()) + ")";
  }

  static String safeFloatLiteralExpr(BigDecimal value) {
    float fv = value.floatValue();
    if (fv == 0.0f) {
      return "0.0f";
    }
    if (Float.isInfinite(fv)) {
      return fv > 0.0f ? "Float.POSITIVE_INFINITY" : "Float.NEGATIVE_INFINITY";
    }
    if (Float.isNaN(fv)) {
      return "Float.NaN";
    }
    return Float.toString(fv) + "f";
  }

  static String safeDoubleLiteralExpr(BigDecimal value) {
    double dv = value.doubleValue();
    if (dv == 0.0d) {
      return "0.0d";
    }
    if (Double.isInfinite(dv)) {
      return dv > 0.0d ? "Double.POSITIVE_INFINITY" : "Double.NEGATIVE_INFINITY";
    }
    if (Double.isNaN(dv)) {
      return "Double.NaN";
    }
    return Double.toString(dv) + "d";
  }

  static String formatDisplayNumericLiteral(String raw) {
    return new BigDecimal(raw).toPlainString();
  }

  static String stripLeadingSign(String raw) {
    if (!raw.isEmpty() && (raw.charAt(0) == '+' || raw.charAt(0) == '-')) {
      return raw.substring(1);
    }
    return raw;
  }

  // Emits pure 7-bit ASCII Java string expressions, avoiding JLS 3.3 Unicode pre-pass hazards
  // (U+000A/U+000D/U+0022/U+005C), octal \0 ambiguity, and JVM 65KB Modified UTF-8 string limits.
  static String escapeJavaString(String s) {
    if (s.length() <= MAX_STRING_CHUNK) {
      return quoteChunk(s, 0, s.length());
    }
    StringBuilder sb = new StringBuilder(s.length() + 64);
    sb.append("String.join(\"\"");
    int start = 0;
    while (start < s.length()) {
      int end = Math.min(start + MAX_STRING_CHUNK, s.length());
      if (end < s.length() && Character.isHighSurrogate(s.charAt(end - 1)) && end - start > 1) {
        end--;
      }
      sb.append(", ").append(quoteChunk(s, start, end));
      start = end;
    }
    sb.append(')');
    return sb.toString();
  }

  private static String quoteChunk(String s, int start, int end) {
    StringBuilder sb = new StringBuilder((end - start) + 2);
    sb.append('"');
    for (int i = start; i < end; i++) {
      char ch = s.charAt(i);
      switch (ch) {
        case '\\' -> sb.append("\\\\");
        case '"' -> sb.append("\\\"");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        case '\b' -> sb.append("\\b");
        case '\f' -> sb.append("\\f");
        default -> {
          if (ch >= 0x20 && ch <= 0x7E) {
            sb.append(ch);
          } else {
            sb.append("\\u")
                .append(HEX[(ch >>> 12) & 0xF])
                .append(HEX[(ch >>> 8) & 0xF])
                .append(HEX[(ch >>> 4) & 0xF])
                .append(HEX[ch & 0xF]);
          }
        }
      }
    }
    sb.append('"');
    return sb.toString();
  }
}
