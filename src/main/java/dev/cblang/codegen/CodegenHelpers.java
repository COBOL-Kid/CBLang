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
        """),
    IDX_CHECK(
        List.of(),
        """
            private static int _cblIdxCheck(long idx, int max) {
                if (idx < 1L || idx > max) {
                    throw new java.lang.IndexOutOfBoundsException(
                            "COBOL subscript out of bounds: " + idx + " (valid: 1.." + max + ")");
                }
                return (int) (idx - 1L);
            }
        """),
    GET_ALPHA(
        List.of(),
        """
            private static String _cblGetAlpha(byte[] buf, int off, int len) {
                char[] cs = new char[len];
                for (int i = 0; i < len; i++) {
                    cs[i] = (char) (buf[off + i] & 0xFF);
                }
                return new String(cs);
            }
        """),
    PUT_ALPHA(
        List.of(),
        """
            private static void _cblPutAlpha(byte[] buf, int off, int len, String s) {
                int n = Math.min(s.length(), len);
                for (int i = 0; i < n; i++) {
                    buf[off + i] = (byte) s.charAt(i);
                }
                for (int i = n; i < len; i++) {
                    buf[off + i] = (byte) 0x20;
                }
            }
        """),
    GET_ZONED_LONG(
        List.of(),
        """
            private static long _cblGetZonedLong(byte[] buf, int off, int digits, int signMode) {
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
                            d = 0;
                        } else if (c >= 'A' && c <= 'I') {
                            d = c - 'A' + 1;
                        } else if (c == '}') {
                            d = 0;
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
        """),
    PUT_ZONED_LONG(
        List.of(),
        """
            private static void _cblPutZonedLong(byte[] buf, int off, int digits, int signMode, long v) {
                boolean neg = signMode != 0 && v < 0L;
                long abs = v < 0L ? -v : v;
                int digitOff = (signMode == 4) ? off + 1 : off;
                for (int i = digits - 1; i >= 0; i--) {
                    int d = (int) (abs % 10L);
                    abs /= 10L;
                    buf[digitOff + i] = (byte) ('0' + d);
                }
                if (signMode == 1 || signMode == 2) {
                    int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
                    int d = buf[pos] - '0';
                    buf[pos] = (byte) (neg
                            ? (d == 0 ? '}' : ('J' + d - 1))
                            : (d == 0 ? '{' : ('A' + d - 1)));
                } else if (signMode == 3) {
                    buf[off + digits] = (byte) (neg ? '-' : '+');
                } else if (signMode == 4) {
                    buf[off] = (byte) (neg ? '-' : '+');
                }
            }
        """),
    GET_ZONED_DEC(
        List.of("java.math.BigDecimal"),
        """
            private static BigDecimal _cblGetZonedDec(byte[] buf, int off, int intD, int fracD, int signMode) {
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
                            d = 0;
                        } else if (c >= 'A' && c <= 'I') {
                            d = c - 'A' + 1;
                        } else if (c == '}') {
                            d = 0;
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
        """),
    PUT_ZONED_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static void _cblPutZonedDec(
                    byte[] buf, int off, int intD, int fracD, int signMode, BigDecimal v) {
                int digits = intD + fracD;
                BigDecimal scaled = v.setScale(fracD, RoundingMode.DOWN);
                boolean neg = signMode != 0 && scaled.signum() < 0;
                String s = scaled.abs().unscaledValue().toString();
                int digitOff = (signMode == 4) ? off + 1 : off;
                int pad = digits - s.length();
                for (int i = 0; i < digits; i++) {
                    char ch = (i < pad) ? '0' : s.charAt(i - pad);
                    buf[digitOff + i] = (byte) ch;
                }
                if (signMode == 1 || signMode == 2) {
                    int pos = (signMode == 1) ? digitOff + digits - 1 : digitOff;
                    int d = buf[pos] - '0';
                    buf[pos] = (byte) (neg
                            ? (d == 0 ? '}' : ('J' + d - 1))
                            : (d == 0 ? '{' : ('A' + d - 1)));
                } else if (signMode == 3) {
                    buf[off + digits] = (byte) (neg ? '-' : '+');
                } else if (signMode == 4) {
                    buf[off] = (byte) (neg ? '-' : '+');
                }
            }
        """),
    GET_COMP3_LONG(
        List.of(),
        """
            private static long _cblGetComp3Long(byte[] buf, int off, int digits, boolean signed) {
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
        """),
    PUT_COMP3_LONG(
        List.of(),
        """
            private static void _cblPutComp3Long(byte[] buf, int off, int digits, boolean signed, long v) {
                int byteLen = (digits / 2) + 1;
                for (int i = 0; i < byteLen; i++) {
                    buf[off + i] = 0;
                }
                boolean neg = signed && v < 0L;
                long abs = v < 0L ? -v : v;
                int signNibble = !signed ? 0x0F : (neg ? 0x0D : 0x0C);
                buf[off + byteLen - 1] = (byte) signNibble;
                int nibbleIdx = byteLen * 2 - 2;
                for (int i = 0; i < digits; i++) {
                    int d = (int) (abs % 10L);
                    abs /= 10L;
                    int bytePos = off + (nibbleIdx / 2);
                    if (nibbleIdx % 2 == 0) {
                        buf[bytePos] = (byte) ((buf[bytePos] & 0x0F) | (d << 4));
                    } else {
                        buf[bytePos] = (byte) ((buf[bytePos] & 0xF0) | d);
                    }
                    nibbleIdx--;
                }
            }
        """),
    GET_COMP3_DEC(
        List.of("java.math.BigDecimal"),
        """
            private static BigDecimal _cblGetComp3Dec(
                    byte[] buf, int off, int intD, int fracD, boolean signed) {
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
        """),
    PUT_COMP3_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static void _cblPutComp3Dec(
                    byte[] buf, int off, int intD, int fracD, boolean signed, BigDecimal v) {
                int digits = intD + fracD;
                int byteLen = (digits / 2) + 1;
                for (int i = 0; i < byteLen; i++) {
                    buf[off + i] = 0;
                }
                BigDecimal scaled = v.setScale(fracD, RoundingMode.DOWN);
                boolean neg = signed && scaled.signum() < 0;
                String s = scaled.abs().unscaledValue().toString();
                int signNibble = !signed ? 0x0F : (neg ? 0x0D : 0x0C);
                buf[off + byteLen - 1] = (byte) signNibble;
                int nibbleIdx = byteLen * 2 - 2;
                int sIdx = s.length() - 1;
                for (int i = 0; i < digits; i++) {
                    int d = (sIdx >= 0) ? (s.charAt(sIdx--) - '0') : 0;
                    int bytePos = off + (nibbleIdx / 2);
                    if (nibbleIdx % 2 == 0) {
                        buf[bytePos] = (byte) ((buf[bytePos] & 0x0F) | (d << 4));
                    } else {
                        buf[bytePos] = (byte) ((buf[bytePos] & 0xF0) | d);
                    }
                    nibbleIdx--;
                }
            }
        """),
    GET_BIN_LONG(
        List.of(),
        """
            private static long _cblGetBinLong(byte[] buf, int off, int bytes, boolean signed) {
                if (bytes == 2) {
                    int v = ((buf[off] & 0xFF) << 8) | (buf[off + 1] & 0xFF);
                    return signed ? (short) v : (v & 0xFFFFL);
                }
                if (bytes == 4) {
                    int v = ((buf[off] & 0xFF) << 24)
                            | ((buf[off + 1] & 0xFF) << 16)
                            | ((buf[off + 2] & 0xFF) << 8)
                            | (buf[off + 3] & 0xFF);
                    return signed ? v : (v & 0xFFFFFFFFL);
                }
                long v = 0L;
                for (int i = 0; i < 8; i++) {
                    v = (v << 8) | (buf[off + i] & 0xFFL);
                }
                return v;
            }
        """),
    PUT_BIN_LONG(
        List.of(),
        """
            private static void _cblPutBinLong(byte[] buf, int off, int bytes, long v) {
                for (int i = bytes - 1; i >= 0; i--) {
                    buf[off + i] = (byte) (v & 0xFFL);
                    v >>>= 8;
                }
            }
        """),
    PUT_BIN_DEC(
        List.of("java.math.BigDecimal", "java.math.RoundingMode"),
        """
            private static void _cblPutBinDec(byte[] buf, int off, int bytes, int fracD, BigDecimal v) {
                long unscaled = v.setScale(fracD, RoundingMode.DOWN).unscaledValue().longValue();
                for (int i = bytes - 1; i >= 0; i--) {
                    buf[off + i] = (byte) (unscaled & 0xFFL);
                    unscaled >>>= 8;
                }
            }
        """),
    GET_COMP1(
        List.of(),
        """
            private static float _cblGetComp1(byte[] buf, int off) {
                int bits = ((buf[off] & 0xFF) << 24)
                        | ((buf[off + 1] & 0xFF) << 16)
                        | ((buf[off + 2] & 0xFF) << 8)
                        | (buf[off + 3] & 0xFF);
                return Float.intBitsToFloat(bits);
            }
        """),
    PUT_COMP1(
        List.of(),
        """
            private static void _cblPutComp1(byte[] buf, int off, float v) {
                int bits = Float.floatToRawIntBits(v);
                buf[off] = (byte) (bits >>> 24);
                buf[off + 1] = (byte) (bits >>> 16);
                buf[off + 2] = (byte) (bits >>> 8);
                buf[off + 3] = (byte) bits;
            }
        """),
    GET_COMP2(
        List.of(),
        """
            private static double _cblGetComp2(byte[] buf, int off) {
                long bits = 0L;
                for (int i = 0; i < 8; i++) {
                    bits = (bits << 8) | (buf[off + i] & 0xFFL);
                }
                return Double.longBitsToDouble(bits);
            }
        """),
    PUT_COMP2(
        List.of(),
        """
            private static void _cblPutComp2(byte[] buf, int off, double v) {
                long bits = Double.doubleToRawLongBits(v);
                for (int i = 7; i >= 0; i--) {
                    buf[off + i] = (byte) (bits & 0xFFL);
                    bits >>>= 8;
                }
            }
        """),
    STOP_RUN_EXC(
        List.of(),
        """
            private static final class _CblStopRun extends java.lang.RuntimeException {
                private static final long serialVersionUID = 1L;
                static final _CblStopRun INSTANCE = new _CblStopRun();
                private _CblStopRun() {
                    super(null, null, false, false);
                }
            }
        """),
    EXIT_SECTION_EXC(
        List.of(),
        """
            private static final class _CblExitSection extends java.lang.RuntimeException {
                private static final long serialVersionUID = 1L;
                static final _CblExitSection INSTANCE = new _CblExitSection();
                private _CblExitSection() {
                    super(null, null, false, false);
                }
            }
        """),
    FILE_IO(
        List.of(
            "java.io.BufferedReader",
            "java.io.BufferedWriter",
            "java.io.IOException",
            "java.io.RandomAccessFile",
            "java.nio.charset.StandardCharsets",
            "java.nio.file.Files",
            "java.nio.file.Path",
            "java.nio.file.StandardOpenOption",
            "java.util.Arrays"),
        """
            private static final class _CblFile {
                static final int INPUT = 1;
                static final int OUTPUT = 2;
                static final int EXTEND = 3;
                static final int IO = 4;

                private final boolean lineSeq;
                private final byte[] buf;
                private final int recLen;
                private int mode;
                private boolean atEof;
                private long lastReadPos = -1L;
                private BufferedReader reader;
                private BufferedWriter writer;
                private RandomAccessFile raf;

                _CblFile(boolean lineSeq, byte[] buf, int recLen) {
                    this.lineSeq = lineSeq;
                    this.buf = buf;
                    this.recLen = recLen;
                }

                private static Path resolvePath(String target, boolean ddName) {
                    if (ddName) {
                        String v = System.getenv("DD_" + target);
                        if (v != null && !v.isEmpty()) {
                            return Path.of(v);
                        }
                        v = System.getenv(target);
                        if (v != null && !v.isEmpty()) {
                            return Path.of(v);
                        }
                        return Path.of(target);
                    }
                    return Path.of(target.trim());
                }

                String open(int openMode, String target, boolean ddName) {
                    if (mode != 0) {
                        return "41";
                    }
                    if (target == null || target.trim().isEmpty()) {
                        return "30";
                    }
                    if (lineSeq && openMode == IO) {
                        return "30";
                    }
                    try {
                        Path p = resolvePath(target, ddName);
                        if (openMode == INPUT) {
                            if (!Files.exists(p)) {
                                return "35";
                            }
                            if (Files.isDirectory(p)) {
                                return "30";
                            }
                            if (lineSeq) {
                                reader = Files.newBufferedReader(p, StandardCharsets.ISO_8859_1);
                            } else {
                                raf = new RandomAccessFile(p.toFile(), "r");
                            }
                        } else if (openMode == OUTPUT) {
                            if (Files.isDirectory(p)) {
                                return "30";
                            }
                            if (lineSeq) {
                                writer = Files.newBufferedWriter(
                                        p,
                                        StandardCharsets.ISO_8859_1,
                                        StandardOpenOption.CREATE,
                                        StandardOpenOption.TRUNCATE_EXISTING,
                                        StandardOpenOption.WRITE);
                            } else {
                                raf = new RandomAccessFile(p.toFile(), "rw");
                                raf.setLength(0L);
                            }
                        } else if (openMode == EXTEND) {
                            if (Files.isDirectory(p)) {
                                return "30";
                            }
                            if (lineSeq) {
                                writer = Files.newBufferedWriter(
                                        p,
                                        StandardCharsets.ISO_8859_1,
                                        StandardOpenOption.CREATE,
                                        StandardOpenOption.APPEND,
                                        StandardOpenOption.WRITE);
                            } else {
                                raf = new RandomAccessFile(p.toFile(), "rw");
                                raf.seek(raf.length());
                            }
                        } else if (openMode == IO) {
                            if (!Files.exists(p)) {
                                return "35";
                            }
                            if (Files.isDirectory(p)) {
                                return "30";
                            }
                            raf = new RandomAccessFile(p.toFile(), "rw");
                        } else {
                            return "30";
                        }
                        mode = openMode;
                        atEof = false;
                        lastReadPos = -1L;
                        return "00";
                    } catch (IOException | java.lang.IllegalArgumentException e) {
                        closeQuietly();
                        return "30";
                    }
                }

                String read() {
                    if (mode != INPUT && mode != IO) {
                        return "47";
                    }
                    if (atEof) {
                        return "46";
                    }
                    lastReadPos = -1L;
                    try {
                        if (lineSeq) {
                            String line = reader.readLine();
                            if (line == null) {
                                atEof = true;
                                return "10";
                            }
                            int n = Math.min(line.length(), recLen);
                            for (int i = 0; i < n; i++) {
                                buf[i] = (byte) line.charAt(i);
                            }
                            if (n < recLen) {
                                Arrays.fill(buf, n, recLen, (byte) 0x20);
                            }
                            return "00";
                        }
                        long pos = raf.getFilePointer();
                        int total = 0;
                        while (total < recLen) {
                            int r = raf.read(buf, total, recLen - total);
                            if (r < 0) {
                                break;
                            }
                            total += r;
                        }
                        if (total == 0) {
                            atEof = true;
                            return "10";
                        }
                        if (total < recLen) {
                            Arrays.fill(buf, total, recLen, (byte) 0x20);
                        }
                        lastReadPos = pos;
                        return "00";
                    } catch (IOException e) {
                        return "30";
                    }
                }

                String write(int writeLen, int beforeAdv, int afterAdv) {
                    if (mode != OUTPUT && mode != EXTEND) {
                        return "48";
                    }
                    lastReadPos = -1L;
                    try {
                        if (lineSeq) {
                            if (beforeAdv < 0) {
                                writer.write('\\f');
                            } else {
                                for (int i = 0; i < beforeAdv; i++) {
                                    writer.write('\\n');
                                }
                            }
                            int end = Math.min(writeLen, recLen);
                            while (end > 0 && buf[end - 1] == (byte) 0x20) {
                                end--;
                            }
                            for (int i = 0; i < end; i++) {
                                writer.write(buf[i] & 0xFF);
                            }
                            if (afterAdv < 0) {
                                writer.write('\\f');
                            } else {
                                for (int i = 0; i < afterAdv; i++) {
                                    writer.write('\\n');
                                }
                            }
                            return "00";
                        }
                        raf.write(buf, 0, recLen);
                        return "00";
                    } catch (IOException e) {
                        return "30";
                    }
                }

                String rewrite() {
                    if (mode != IO) {
                        return "49";
                    }
                    if (lineSeq || lastReadPos < 0L) {
                        return "43";
                    }
                    try {
                        raf.seek(lastReadPos);
                        raf.write(buf, 0, recLen);
                        lastReadPos = -1L;
                        return "00";
                    } catch (IOException e) {
                        return "30";
                    }
                }

                String close() {
                    if (mode == 0) {
                        return "42";
                    }
                    mode = 0;
                    atEof = false;
                    lastReadPos = -1L;
                    try {
                        if (reader != null) {
                            BufferedReader r = reader;
                            reader = null;
                            r.close();
                        }
                        if (writer != null) {
                            BufferedWriter w = writer;
                            writer = null;
                            w.close();
                        }
                        if (raf != null) {
                            RandomAccessFile f = raf;
                            raf = null;
                            f.close();
                        }
                        return "00";
                    } catch (IOException e) {
                        return "30";
                    }
                }

                void closeQuietly() {
                    if (mode == 0 && reader == null && writer == null && raf == null) {
                        return;
                    }
                    mode = 0;
                    atEof = false;
                    lastReadPos = -1L;
                    try {
                        if (reader != null) {
                            BufferedReader r = reader;
                            reader = null;
                            r.close();
                        }
                    } catch (IOException ignored) {
                    }
                    try {
                        if (writer != null) {
                            BufferedWriter w = writer;
                            writer = null;
                            w.close();
                        }
                    } catch (IOException ignored) {
                    }
                    try {
                        if (raf != null) {
                            RandomAccessFile f = raf;
                            raf = null;
                            f.close();
                        }
                    } catch (IOException ignored) {
                    }
                }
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
