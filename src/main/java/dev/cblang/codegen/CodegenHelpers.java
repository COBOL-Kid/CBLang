package dev.cblang.codegen;

import java.math.BigDecimal;
import java.math.RoundingMode;

// Compile-time literal/initializer fitting and Java string escaping utilities.
final class CodegenHelpers {
  private static final char[] HEX = "0123456789abcdef".toCharArray();
  // 16,000 chars * max 3 bytes in Modified UTF-8 = 48,000 bytes (< 65,535 JVM constant limit).
  private static final int MAX_STRING_CHUNK = 16_000;

  private CodegenHelpers() {}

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

  static String repeatedStringExpr(String pattern, int width) {
    if (width <= 0 || pattern.isEmpty()) {
      return "\"\"";
    }
    if (pattern.length() == 1) {
      return repeatedCharExpr(pattern.charAt(0), width);
    }
    if (width <= 64) {
      StringBuilder sb = new StringBuilder(width);
      while (sb.length() < width) {
        int rem = width - sb.length();
        sb.append(rem >= pattern.length() ? pattern : pattern.substring(0, rem));
      }
      return escapeJavaString(sb.toString());
    }
    int fullRepeats = width / pattern.length();
    int rem = width % pattern.length();
    if (fullRepeats == 0) {
      return escapeJavaString(pattern.substring(0, rem));
    }
    String base =
        fullRepeats == 1
            ? escapeJavaString(pattern)
            : escapeJavaString(pattern) + ".repeat(" + fullRepeats + ")";
    return rem == 0 ? base : base + " + " + escapeJavaString(pattern.substring(0, rem));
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

  static String fitStringLiteralRightExpr(String value, int width) {
    String suffix = value.length() > width ? value.substring(value.length() - width) : value;
    int pad = width - suffix.length();
    if (suffix.isEmpty()) {
      return repeatedCharExpr(' ', width);
    }
    if (pad == 0) {
      return escapeJavaString(suffix);
    }
    if (width <= 64) {
      return escapeJavaString(" ".repeat(pad) + suffix);
    }
    return repeatedCharExpr(' ', pad) + " + " + escapeJavaString(suffix);
  }

  static String fitComp5LongLiteralExpr(BigDecimal value, int bytes, boolean signed) {
    if (value.signum() == 0) {
      return "0L";
    }
    BigDecimal scaled = value.setScale(0, RoundingMode.DOWN);
    if (!signed && scaled.signum() < 0) {
      scaled = scaled.abs();
    }
    if (bytes == 8 && !signed && scaled.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
      return "dev.cblang.runtime.data.CblData.decToComp5Long(new java.math.BigDecimal("
          + escapeJavaString(value.toString())
          + "), 8, false, false)";
    }
    long v = scaled.longValue();
    long fitted =
        switch (bytes) {
          case 2 -> signed ? (short) v : (v & 0xFFFFL);
          case 4 -> signed ? (int) v : (v & 0xFFFFFFFFL);
          default -> v;
        };
    return fitted + "L";
  }

  static String fitComp5DecLiteralExpr(BigDecimal value, int bytes, int scale, boolean signed) {
    String unscaled = fitComp5LongLiteralExpr(value.scaleByPowerOfTen(scale), bytes, signed);
    return "BigDecimal.valueOf(" + unscaled + ", " + scale + ")";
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

  static String fitScaledLongLiteralExpr(
      BigDecimal value, int storageDigits, int scalingPositions, boolean signed) {
    if (scalingPositions <= 0) {
      return fitLongLiteralExpr(value, storageDigits, signed);
    }
    if (value.signum() == 0
        || value.scale() <= -(storageDigits + scalingPositions)
        || (long) value.precision() - value.scale() <= scalingPositions) {
      return "0L";
    }
    BigDecimal shifted =
        value
            .movePointLeft(scalingPositions)
            .setScale(0, RoundingMode.DOWN)
            .remainder(BigDecimal.TEN.pow(storageDigits));
    if (!signed && shifted.signum() < 0) {
      shifted = shifted.abs();
    }
    if (shifted.signum() == 0) {
      return "0L";
    }
    return shifted.movePointRight(scalingPositions).longValueExact() + "L";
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

  static String escapeJavaStringContent(String s) {
    StringBuilder sb = new StringBuilder(s.length() + 8);
    appendEscapedJavaChars(sb, s, 0, s.length());
    return sb.toString();
  }

  private static String quoteChunk(String s, int start, int end) {
    StringBuilder sb = new StringBuilder((end - start) + 2);
    sb.append('"');
    appendEscapedJavaChars(sb, s, start, end);
    sb.append('"');
    return sb.toString();
  }

  private static void appendEscapedJavaChars(StringBuilder sb, String s, int start, int end) {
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
  }
}
