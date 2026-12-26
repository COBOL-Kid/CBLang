package dev.cblang.runtime.data;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Locale;

/** Runtime implementations of COBOL core intrinsic {@code FUNCTION}s. */
public final class CblFunctions {
  private CblFunctions() {}

  public static long length(String s) {
    return s == null ? 0L : s.length();
  }

  public static String trim(String s) {
    if (s == null || s.isEmpty()) {
      return "";
    }
    int start = 0;
    int end = s.length();
    while (start < end && s.charAt(start) == ' ') {
      start++;
    }
    while (end > start && s.charAt(end - 1) == ' ') {
      end--;
    }
    return s.substring(start, end);
  }

  public static String trimLeading(String s) {
    if (s == null || s.isEmpty()) {
      return "";
    }
    int start = 0;
    int end = s.length();
    while (start < end && s.charAt(start) == ' ') {
      start++;
    }
    return s.substring(start, end);
  }

  public static String trimTrailing(String s) {
    if (s == null || s.isEmpty()) {
      return "";
    }
    int end = s.length();
    while (end > 0 && s.charAt(end - 1) == ' ') {
      end--;
    }
    return s.substring(0, end);
  }

  public static String upperCase(String s) {
    if (s == null || s.isEmpty()) {
      return "";
    }
    char[] out = null;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= 'a' && c <= 'z') {
        if (out == null) {
          out = s.toCharArray();
        }
        out[i] = (char) (c - ('a' - 'A'));
      }
    }
    return out == null ? s : new String(out);
  }

  public static String lowerCase(String s) {
    if (s == null || s.isEmpty()) {
      return "";
    }
    char[] out = null;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= 'A' && c <= 'Z') {
        if (out == null) {
          out = s.toCharArray();
        }
        out[i] = (char) (c + ('a' - 'A'));
      }
    }
    return out == null ? s : new String(out);
  }

  public static BigDecimal numval(String s) {
    return parseNumval(s, null);
  }

  public static BigDecimal numvalC(String s, String currency) {
    if (currency == null) {
      return parseNumval(s, "$");
    }
    for (int i = 0; i < currency.length(); i++) {
      char cc = currency.charAt(i);
      if ((cc == ' ' && (i == 0 || i == currency.length() - 1))
          || (cc >= '0' && cc <= '9')
          || cc == '+'
          || cc == '-'
          || cc == '.'
          || cc == ',') {
        throw new ArithmeticException("Invalid NUMVAL-C currency string: '" + currency + "'");
      }
    }
    return parseNumval(s, currency);
  }

  private static BigDecimal parseNumval(String raw, String currency) {
    if (raw == null) {
      throw new ArithmeticException("Invalid NUMVAL input: null");
    }
    String s = trim(raw);
    if (s.isEmpty()) {
      throw new ArithmeticException("Invalid NUMVAL input: blank");
    }
    boolean neg = false;
    boolean hasSign = false;

    if (s.startsWith("+") || s.startsWith("-")) {
      neg = s.charAt(0) == '-';
      hasSign = true;
      s = trim(s.substring(1));
    }

    if (currency != null && !currency.isEmpty() && s.startsWith(currency)) {
      s = trim(s.substring(currency.length()));
      if (!hasSign && (s.startsWith("+") || s.startsWith("-"))) {
        neg = s.charAt(0) == '-';
        hasSign = true;
        s = trim(s.substring(1));
      }
    }

    if (s.endsWith("+") || s.endsWith("-")) {
      if (hasSign) {
        throw new ArithmeticException("Invalid NUMVAL input: multiple signs in '" + raw + "'");
      }
      neg = s.charAt(s.length() - 1) == '-';
      s = trim(s.substring(0, s.length() - 1));
    } else if (s.length() >= 2) {
      String tail = s.substring(s.length() - 2);
      if (tail.equalsIgnoreCase("CR") || tail.equalsIgnoreCase("DB")) {
        if (hasSign) {
          throw new ArithmeticException("Invalid NUMVAL input: multiple signs in '" + raw + "'");
        }
        neg = true;
        s = trim(s.substring(0, s.length() - 2));
      }
    }

    if (currency != null && s.indexOf(',') >= 0) {
      int dotIdx = s.indexOf('.');
      if (dotIdx >= 0 && s.indexOf(',', dotIdx) >= 0) {
        throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
      }
      String intPart = dotIdx >= 0 ? s.substring(0, dotIdx) : s;
      if (intPart.startsWith(",") || intPart.endsWith(",") || intPart.contains(",,")) {
        throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
      }
      s = s.replace(",", "");
    }
    if (s.isEmpty()) {
      throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
    }
    boolean sawDigit = false;
    boolean sawDot = false;
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch >= '0' && ch <= '9') {
        sawDigit = true;
      } else if (ch == '.' && !sawDot) {
        sawDot = true;
      } else {
        throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
      }
    }
    if (!sawDigit) {
      throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
    }
    try {
      BigDecimal bd = new BigDecimal(s);
      return neg && bd.signum() != 0 ? bd.negate() : bd;
    } catch (NumberFormatException e) {
      throw new ArithmeticException("Invalid NUMVAL input: '" + raw + "'");
    }
  }

  public static String currentDate() {
    ZonedDateTime now = ZonedDateTime.now();
    int centis = now.getNano() / 10_000_000;
    ZoneOffset offset = now.getOffset();
    int totalSeconds = offset.getTotalSeconds();
    char sign = totalSeconds < 0 ? '-' : '+';
    int absSeconds = Math.abs(totalSeconds);
    int offHours = absSeconds / 3600;
    int offMins = (absSeconds % 3600) / 60;
    return String.format(
        Locale.ROOT,
        "%04d%02d%02d%02d%02d%02d%02d%c%02d%02d",
        now.getYear(),
        now.getMonthValue(),
        now.getDayOfMonth(),
        now.getHour(),
        now.getMinute(),
        now.getSecond(),
        centis,
        sign,
        offHours,
        offMins);
  }

  public static BigDecimal integerDec(BigDecimal value) {
    if (value.signum() == 0) {
      return BigDecimal.ZERO;
    }
    if ((long) value.precision() - value.scale() <= 0L) {
      return value.signum() < 0 ? BigDecimal.ONE.negate() : BigDecimal.ZERO;
    }
    if (value.scale() < -1000) {
      return value;
    }
    return value.setScale(0, RoundingMode.FLOOR);
  }

  public static long integer(BigDecimal v) {
    if (v.signum() != 0 && (long) v.precision() - v.scale() > 19L) {
      throw new ArithmeticException("Overflow");
    }
    return integerDec(v).longValueExact();
  }

  private static double floorFiniteDouble(double v) {
    if (!Double.isFinite(v)) {
      throw new ArithmeticException("Non-finite argument to FUNCTION INTEGER");
    }
    return Math.floor(v);
  }

  public static BigDecimal integerDec(double v) {
    double floored = floorFiniteDouble(v);
    // Avoid BigDecimal(-0.0) and expand exact integer binary value, not Double.toString().
    return floored == 0.0d ? BigDecimal.ZERO : new BigDecimal(floored);
  }

  public static long integer(double v) {
    double floored = floorFiniteDouble(v);
    if (floored < -0x1.0p63d || floored >= 0x1.0p63d) {
      throw new ArithmeticException("Overflow in FUNCTION INTEGER: " + v);
    }
    return (long) floored;
  }

  public static long integer(long v) {
    return v;
  }

  public static long mod(long a, long b) {
    if (b == 0L) {
      throw new ArithmeticException("Division by zero in FUNCTION MOD");
    }
    return Math.floorMod(a, b);
  }

  public static BigDecimal mod(BigDecimal a, BigDecimal b) {
    if (b.signum() == 0) {
      throw new ArithmeticException("Division by zero in FUNCTION MOD");
    }
    BigDecimal q = a.divide(b, 0, RoundingMode.FLOOR);
    return a.subtract(b.multiply(q));
  }

  public static long max(long... vals) {
    long best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (vals[i] > best) {
        best = vals[i];
      }
    }
    return best;
  }

  public static BigDecimal max(BigDecimal... vals) {
    BigDecimal best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (vals[i].compareTo(best) > 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static double max(double... vals) {
    double best = vals[0];
    if (Double.isNaN(best)) {
      return Double.NaN;
    }
    for (int i = 1; i < vals.length; i++) {
      if (Double.isNaN(vals[i])) {
        return Double.NaN;
      }
      if (vals[i] > best) {
        best = vals[i];
      }
    }
    return best;
  }

  public static String maxAlpha(String... vals) {
    String best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (CblData.cmpAlpha(vals[i], best) > 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static String maxAlpha(CblCollation collation, String... vals) {
    String best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (CblData.cmpAlpha(vals[i], best, collation) > 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static long min(long... vals) {
    long best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (vals[i] < best) {
        best = vals[i];
      }
    }
    return best;
  }

  public static BigDecimal min(BigDecimal... vals) {
    BigDecimal best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (vals[i].compareTo(best) < 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static double min(double... vals) {
    double best = vals[0];
    if (Double.isNaN(best)) {
      return Double.NaN;
    }
    for (int i = 1; i < vals.length; i++) {
      if (Double.isNaN(vals[i])) {
        return Double.NaN;
      }
      if (vals[i] < best) {
        best = vals[i];
      }
    }
    return best;
  }

  public static String minAlpha(String... vals) {
    String best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (CblData.cmpAlpha(vals[i], best) < 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static String minAlpha(CblCollation collation, String... vals) {
    String best = vals[0];
    for (int i = 1; i < vals.length; i++) {
      if (CblData.cmpAlpha(vals[i], best, collation) < 0) {
        best = vals[i];
      }
    }
    return best;
  }

  public static String reverse(String s) {
    return s == null ? "" : new StringBuilder(s).reverse().toString();
  }
}
