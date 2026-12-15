package dev.cblang.runtime.data;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Runtime formatting and de-editing helpers for COBOL {@code NUMERIC_EDITED} and {@code
 * ALPHANUMERIC_EDITED} picture masks.
 */
public final class CblEdit {
  private CblEdit() {}

  public static String formatNumericEdited(long value, String mask, boolean blankWhenZero) {
    return formatNumericEdited(BigDecimal.valueOf(value), mask, blankWhenZero);
  }

  public static String formatNumericEdited(BigDecimal value, String mask, boolean blankWhenZero) {
    ParsedMask pm = parseNumericMask(mask);
    BigDecimal raw = value == null ? BigDecimal.ZERO : value;
    BigDecimal scaled;
    if (raw.signum() == 0
        || (long) raw.precision() - raw.scale() <= -(long) pm.fracDigits
        || (raw.scale() < 0 && -(long) raw.scale() >= pm.intDigits)) {
      scaled = BigDecimal.ZERO.setScale(pm.fracDigits, RoundingMode.UNNECESSARY);
    } else {
      scaled = raw.setScale(pm.fracDigits, RoundingMode.DOWN);
    }
    if (pm.intDigits > 0 && scaled.signum() != 0) {
      long presentInt = (long) scaled.precision() - scaled.scale();
      if (presentInt > pm.intDigits) {
        scaled =
            scaled
                .remainder(BigDecimal.ONE.scaleByPowerOfTen(pm.intDigits))
                .setScale(pm.fracDigits, RoundingMode.DOWN);
      }
    } else if (pm.intDigits == 0 && scaled.signum() != 0) {
      scaled = scaled.remainder(BigDecimal.ONE).setScale(pm.fracDigits, RoundingMode.DOWN);
    }

    boolean neg = scaled.signum() < 0;
    BigDecimal absVal = scaled.abs();
    boolean isZero = absVal.signum() == 0;

    if (isZero && blankWhenZero) {
      return " ".repeat(pm.displayLength);
    }
    if (isZero && pm.allDigitsSuppressible && pm.suppressChar == ' ') {
      return " ".repeat(pm.displayLength);
    }
    if (isZero && pm.allDigitsSuppressible && pm.suppressChar == '*') {
      StringBuilder starOut = new StringBuilder(pm.displayLength);
      for (int i = 0; i < pm.slots.length; i++) {
        char s = pm.slots[i];
        if (s == 'V') {
          continue;
        }
        if (s == '.') {
          starOut.append('.');
        } else if (s == 'C' || s == 'D') {
          starOut.append("  ");
        } else if (s == '+') {
          starOut.append('+');
        } else if (s == '-') {
          starOut.append(' ');
        } else if (s == '$' && pm.floatingChar == 0) {
          starOut.append('$');
        } else {
          starOut.append('*');
        }
      }
      return starOut.toString();
    }

    String unscaled = absVal.unscaledValue().toString();
    int totalDigits = pm.intDigits + pm.fracDigits;
    if (unscaled.length() < totalDigits) {
      unscaled = "0".repeat(totalDigits - unscaled.length()) + unscaled;
    } else if (unscaled.length() > totalDigits) {
      unscaled = unscaled.substring(unscaled.length() - totalDigits);
    }

    char[] out = new char[pm.displayLength];
    int outIdx = 0;
    int digitIdx = 0;
    boolean significant = false;
    boolean afterDecimal = false;
    boolean floatPlaced = false;
    int lastFloatPos = -1;
    boolean seenFirstFloat = false;
    char floatSym =
        pm.floatingChar == '$'
            ? '$'
            : (pm.floatingChar == '+' ? (neg ? '-' : '+') : (neg ? '-' : ' '));

    for (int i = 0; i < pm.slots.length; i++) {
      char s = pm.slots[i];
      if (s == 'V') {
        if (pm.floatingChar != 0 && !floatPlaced && lastFloatPos >= 0) {
          out[lastFloatPos] = floatSym;
          floatPlaced = true;
        }
        afterDecimal = true;
        continue;
      }
      if (s == '.') {
        if (pm.floatingChar != 0 && !floatPlaced && lastFloatPos >= 0) {
          out[lastFloatPos] = floatSym;
          floatPlaced = true;
        }
        out[outIdx++] = '.';
        afterDecimal = true;
        continue;
      }
      if (s == 'C') {
        if (neg) {
          out[outIdx++] = 'C';
          out[outIdx++] = 'R';
        } else {
          out[outIdx++] = ' ';
          out[outIdx++] = ' ';
        }
        continue;
      }
      if (s == 'D') {
        if (neg) {
          out[outIdx++] = 'D';
          out[outIdx++] = 'B';
        } else {
          out[outIdx++] = ' ';
          out[outIdx++] = ' ';
        }
        continue;
      }

      if (!afterDecimal) {
        if (pm.floatingChar != 0
            && !floatPlaced
            && lastFloatPos >= 0
            && i > pm.lastFloatBeforeDec) {
          out[lastFloatPos] = floatSym;
          floatPlaced = true;
        }
        if (s == '9') {
          if (pm.floatingChar != 0 && !floatPlaced && lastFloatPos >= 0) {
            out[lastFloatPos] = floatSym;
            floatPlaced = true;
          }
          significant = true;
          out[outIdx++] = unscaled.charAt(digitIdx++);
        } else if (s == 'Z' || s == '*') {
          char d = unscaled.charAt(digitIdx++);
          if (significant || d != '0') {
            significant = true;
            out[outIdx++] = d;
          } else {
            out[outIdx++] = pm.suppressChar;
          }
        } else if (pm.floatingChar != 0 && s == pm.floatingChar) {
          if (!seenFirstFloat) {
            seenFirstFloat = true;
            lastFloatPos = outIdx;
            out[outIdx++] = ' ';
          } else {
            char d = unscaled.charAt(digitIdx++);
            if (significant) {
              out[outIdx++] = d;
            } else if (d != '0') {
              if (lastFloatPos >= 0) {
                out[lastFloatPos] = floatSym;
                floatPlaced = true;
              }
              significant = true;
              out[outIdx++] = d;
            } else {
              lastFloatPos = outIdx;
              out[outIdx++] = ' ';
            }
          }
        } else if (s == '$') {
          out[outIdx++] = '$';
        } else if (s == '+') {
          out[outIdx++] = neg ? '-' : '+';
        } else if (s == '-') {
          out[outIdx++] = neg ? '-' : ' ';
        } else if (s == ',' || s == 'B' || s == '0' || s == '/') {
          boolean enclosedInFloat =
              pm.floatingChar != 0 && i > pm.firstFloatBeforeDec && i <= pm.lastFloatBeforeDec;
          boolean precedesFloat =
              pm.floatingChar != 0
                  && pm.firstFloatBeforeDec >= 0
                  && i < pm.firstFloatBeforeDec
                  && (s == ','
                      || (digitIdx < unscaled.length() && unscaled.charAt(digitIdx) == '0'));
          boolean enclosedInSuppress =
              pm.floatingChar == 0
                  && pm.firstSuppressBeforeDec >= 0
                  && i > pm.firstSuppressBeforeDec
                  && i <= pm.lastSuppressBeforeDec;
          boolean precedesSuppress =
              pm.floatingChar == 0
                  && pm.firstSuppressBeforeDec >= 0
                  && i < pm.firstSuppressBeforeDec
                  && (s == ','
                      || (digitIdx < unscaled.length() && unscaled.charAt(digitIdx) == '0'));
          if (enclosedInFloat && !significant) {
            if (!floatPlaced) {
              lastFloatPos = outIdx;
            }
            out[outIdx++] = ' ';
          } else if (precedesFloat && !significant) {
            out[outIdx++] = ' ';
          } else if ((enclosedInSuppress || precedesSuppress) && !significant) {
            out[outIdx++] = pm.suppressChar;
          } else {
            out[outIdx++] = (s == 'B') ? ' ' : s;
          }
        }
      } else {
        // After decimal point
        if (pm.floatingChar != 0 && s == pm.floatingChar && !seenFirstFloat) {
          seenFirstFloat = true;
          lastFloatPos = outIdx;
          out[outIdx++] = ' ';
        } else if (s == '9'
            || s == 'Z'
            || s == '*'
            || (pm.floatingChar != 0 && s == pm.floatingChar)) {
          if (pm.floatingChar != 0 && !floatPlaced && lastFloatPos >= 0) {
            out[lastFloatPos] = floatSym;
            floatPlaced = true;
          }
          out[outIdx++] = unscaled.charAt(digitIdx++);
        } else if (pm.floatingChar != 0
            && seenFirstFloat
            && !floatPlaced
            && (s == ',' || s == 'B' || s == '0' || s == '/')) {
          lastFloatPos = outIdx;
          out[outIdx++] = ' ';
        } else if (s == '+') {
          out[outIdx++] = neg ? '-' : '+';
        } else if (s == '-') {
          out[outIdx++] = neg ? '-' : ' ';
        } else if (s == 'B') {
          out[outIdx++] = ' ';
        } else {
          out[outIdx++] = s;
        }
      }
    }

    if (pm.floatingChar != 0 && !floatPlaced && lastFloatPos >= 0) {
      out[lastFloatPos] = floatSym;
    }

    return new String(out);
  }

  public static String formatAlphanumericEdited(String value, String mask) {
    String src = value == null ? "" : value;
    StringBuilder out = new StringBuilder(mask.length());
    int srcIdx = 0;
    for (int i = 0; i < mask.length(); i++) {
      char m = mask.charAt(i);
      switch (m) {
        case 'X', 'A', '9' -> out.append(srcIdx < src.length() ? src.charAt(srcIdx++) : ' ');
        case 'B' -> out.append(' ');
        case '0' -> out.append('0');
        case '/' -> out.append('/');
        default -> out.append(m);
      }
    }
    return out.toString();
  }

  public static BigDecimal deeditNumeric(String edited, String mask) {
    if (edited == null || edited.isBlank()) {
      return BigDecimal.ZERO;
    }
    ParsedMask pm = parseNumericMask(mask);
    boolean neg = false;
    StringBuilder digits = new StringBuilder();
    boolean afterDecimal = false;
    boolean seenFirstFloat = false;
    int fracCount = 0;
    int pos = 0;

    for (int i = 0; i < pm.slots.length; i++) {
      char s = pm.slots[i];
      if (s == 'V') {
        afterDecimal = true;
        continue;
      }
      if (s == 'C') {
        if (pos + 2 <= edited.length()) {
          String sub = edited.substring(pos, pos + 2);
          if (sub.equalsIgnoreCase("CR")) {
            neg = true;
          }
        }
        pos += 2;
        continue;
      }
      if (s == 'D') {
        if (pos + 2 <= edited.length()) {
          String sub = edited.substring(pos, pos + 2);
          if (sub.equalsIgnoreCase("DB")) {
            neg = true;
          }
        }
        pos += 2;
        continue;
      }
      char c = pos < edited.length() ? edited.charAt(pos) : ' ';
      pos++;

      if (s == '.') {
        afterDecimal = true;
        continue;
      }
      boolean isFloatSlot = pm.floatingChar != 0 && s == pm.floatingChar;
      boolean isFloatLead = false;
      if (isFloatSlot && !seenFirstFloat) {
        seenFirstFloat = true;
        isFloatLead = true;
      }
      if (c == '-') {
        neg = true;
      } else if (c >= '0' && c <= '9') {
        if (s == '9' || s == 'Z' || s == '*' || (isFloatSlot && !isFloatLead)) {
          digits.append(c);
          if (afterDecimal) {
            fracCount++;
          }
        }
      } else if (afterDecimal
          && (s == '9' || s == 'Z' || s == '*' || (isFloatSlot && !isFloatLead))) {
        digits.append('0');
        fracCount++;
      }
    }

    if (digits.isEmpty()) {
      return BigDecimal.ZERO;
    }
    BigDecimal result = new BigDecimal(digits.toString()).movePointLeft(fracCount);
    return neg && result.signum() != 0 ? result.negate() : result;
  }

  public static boolean isNumericEditedInRange(
      String edited, String mask, boolean blankWhenZero, BigDecimal low, BigDecimal high) {
    if (edited == null) {
      return false;
    }
    BigDecimal val = deeditNumeric(edited, mask);
    String canonical = formatNumericEdited(val, mask, blankWhenZero);
    if (CblData.cmpAlpha(edited, canonical) != 0) {
      return false;
    }
    return (low == null || val.compareTo(low) >= 0) && (high == null || val.compareTo(high) <= 0);
  }

  private record ParsedMask(
      char[] slots,
      int intDigits,
      int fracDigits,
      int displayLength,
      char floatingChar,
      char suppressChar,
      boolean allDigitsSuppressible,
      int firstFloatBeforeDec,
      int lastFloatBeforeDec,
      int firstSuppressBeforeDec,
      int lastSuppressBeforeDec) {}

  private static ParsedMask parseNumericMask(String mask) {
    // Convert mask string into slot chars ('C' represents CR, 'D' represents DB)
    char[] tmp = new char[mask.length()];
    int n = 0;
    int dollarCount = 0;
    int plusCount = 0;
    int minusCount = 0;
    boolean hasStar = false;
    int displayLen = 0;

    for (int i = 0; i < mask.length(); i++) {
      char c = mask.charAt(i);
      if (c == 'C' && i + 1 < mask.length() && mask.charAt(i + 1) == 'R') {
        tmp[n++] = 'C';
        displayLen += 2;
        i++;
      } else if (c == 'D' && i + 1 < mask.length() && mask.charAt(i + 1) == 'B') {
        tmp[n++] = 'D';
        displayLen += 2;
        i++;
      } else if (c == 'V') {
        tmp[n++] = 'V';
      } else {
        tmp[n++] = c;
        displayLen++;
        if (c == '$') {
          dollarCount++;
        } else if (c == '+') {
          plusCount++;
        } else if (c == '-') {
          minusCount++;
        } else if (c == '*') {
          hasStar = true;
        }
      }
    }

    char[] slots = new char[n];
    System.arraycopy(tmp, 0, slots, 0, n);

    char floatingChar = 0;
    if (dollarCount >= 2) {
      floatingChar = '$';
    } else if (plusCount >= 2) {
      floatingChar = '+';
    } else if (minusCount >= 2) {
      floatingChar = '-';
    }

    char suppressChar = hasStar ? '*' : ' ';
    int intDigits = 0;
    int fracDigits = 0;
    boolean afterDec = false;
    boolean seenFirstFloat = false;
    boolean hasNine = false;
    boolean hasSuppress = false;
    int firstFloatBeforeDec = -1;
    int lastFloatBeforeDec = -1;
    int firstSuppressBeforeDec = -1;
    int lastSuppressBeforeDec = -1;
    int decimalIdx = slots.length;

    for (int i = 0; i < slots.length; i++) {
      char s = slots[i];
      if (s == '.' || s == 'V') {
        decimalIdx = i;
        afterDec = true;
        continue;
      }
      if (s == '9') {
        hasNine = true;
        if (afterDec) {
          fracDigits++;
        } else {
          intDigits++;
        }
      } else if (s == 'Z' || s == '*') {
        hasSuppress = true;
        if (afterDec) {
          fracDigits++;
        } else {
          intDigits++;
          if (firstSuppressBeforeDec < 0) {
            firstSuppressBeforeDec = i;
          }
          lastSuppressBeforeDec = i;
        }
      } else if (floatingChar != 0 && s == floatingChar) {
        hasSuppress = true;
        if (!afterDec) {
          if (firstFloatBeforeDec < 0) {
            firstFloatBeforeDec = i;
          }
          lastFloatBeforeDec = i;
        }
        if (!seenFirstFloat) {
          seenFirstFloat = true;
        } else {
          if (afterDec) {
            fracDigits++;
          } else {
            intDigits++;
          }
        }
      }
    }

    // Grouping commas immediately following Z/* or floating strings suppress until significant.
    while (lastFloatBeforeDec >= 0
        && lastFloatBeforeDec + 1 < decimalIdx
        && slots[lastFloatBeforeDec + 1] == ',') {
      lastFloatBeforeDec++;
    }
    while (lastSuppressBeforeDec >= 0
        && lastSuppressBeforeDec + 1 < decimalIdx
        && slots[lastSuppressBeforeDec + 1] == ',') {
      lastSuppressBeforeDec++;
    }

    boolean allDigitsSuppressible = hasSuppress && !hasNine;
    return new ParsedMask(
        slots,
        intDigits,
        fracDigits,
        displayLen,
        floatingChar,
        suppressChar,
        allDigitsSuppressible,
        firstFloatBeforeDec,
        lastFloatBeforeDec,
        firstSuppressBeforeDec,
        lastSuppressBeforeDec);
  }
}
