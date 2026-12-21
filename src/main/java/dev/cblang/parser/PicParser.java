package dev.cblang.parser;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.PicClause;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class PicParser {
  private static final int MAX_EDITED_DISPLAY_LENGTH = 65_535;

  private enum Kind {
    S,
    V,
    NINE,
    X,
    A,
    P,
    Z,
    STAR,
    DOLLAR,
    COMMA,
    DOT,
    PLUS,
    MINUS,
    CR,
    DB,
    B,
    ZERO,
    SLASH
  }

  private record PicToken(Kind kind, long count) {}

  private PicParser() {}

  public static PicClause parse(String rawPic, SourceSpan span, DiagnosticBag diagnostics) {
    Objects.requireNonNull(rawPic, "rawPic");
    Objects.requireNonNull(span, "span");
    Objects.requireNonNull(diagnostics, "diagnostics");

    int len = rawPic.length();
    if (len == 0) {
      diagnostics.error(span, "PIC clause cannot be empty");
      return null;
    }

    List<PicToken> tokens = new ArrayList<>();
    int i = 0;
    while (i < len) {
      char rawCh = rawPic.charAt(i);
      char ch = toAsciiUpper(rawCh);
      Kind kind;
      boolean allowRepeat = true;
      int advance = 1;

      switch (ch) {
        case 'S' -> {
          kind = Kind.S;
          allowRepeat = false;
        }
        case 'V' -> {
          kind = Kind.V;
          allowRepeat = false;
        }
        case '9' -> kind = Kind.NINE;
        case 'X' -> kind = Kind.X;
        case 'A' -> kind = Kind.A;
        case 'P' -> kind = Kind.P;
        case 'Z' -> kind = Kind.Z;
        case '*' -> kind = Kind.STAR;
        case '$' -> kind = Kind.DOLLAR;
        case ',' -> kind = Kind.COMMA;
        case '.' -> {
          kind = Kind.DOT;
          allowRepeat = false;
        }
        case '+' -> kind = Kind.PLUS;
        case '-' -> kind = Kind.MINUS;
        case 'B' -> kind = Kind.B;
        case '0' -> kind = Kind.ZERO;
        case '/' -> kind = Kind.SLASH;
        case 'C' -> {
          if (i + 1 < len && toAsciiUpper(rawPic.charAt(i + 1)) == 'R') {
            kind = Kind.CR;
            allowRepeat = false;
            advance = 2;
          } else {
            diagnostics.error(
                span,
                "Invalid PIC '" + rawPic + "': unsupported symbol '" + formatChar(rawCh) + "'");
            return null;
          }
        }
        case 'D' -> {
          if (i + 1 < len && toAsciiUpper(rawPic.charAt(i + 1)) == 'B') {
            kind = Kind.DB;
            allowRepeat = false;
            advance = 2;
          } else {
            diagnostics.error(
                span,
                "Invalid PIC '" + rawPic + "': unsupported symbol '" + formatChar(rawCh) + "'");
            return null;
          }
        }
        case '(', ')' -> {
          diagnostics.error(span, "Invalid PIC '" + rawPic + "': unexpected '" + rawCh + "'");
          return null;
        }
        default -> {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': unsupported symbol '" + formatChar(rawCh) + "'");
          return null;
        }
      }

      i += advance;
      long count = 1;
      if (i < len && rawPic.charAt(i) == '(') {
        if (!allowRepeat) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': '"
                  + tokenSymbol(kind)
                  + "' cannot have a repeat count");
          return null;
        }
        i++; // consume '('
        int digitsStart = i;
        long parsed = 0;
        while (i < len && rawPic.charAt(i) != ')') {
          char d = rawPic.charAt(i);
          if (d < '0' || d > '9') {
            diagnostics.error(
                span, "Invalid PIC '" + rawPic + "': repeat count must be a positive integer");
            return null;
          }
          parsed = parsed * 10 + (d - '0');
          if (parsed > Integer.MAX_VALUE) {
            diagnostics.error(
                span,
                "Invalid PIC '"
                    + rawPic
                    + "': repeat count exceeds maximum ("
                    + Integer.MAX_VALUE
                    + ")");
            return null;
          }
          i++;
        }
        if (i >= len) {
          diagnostics.error(span, "Invalid PIC '" + rawPic + "': unclosed '(' in repeat count");
          return null;
        }
        if (i == digitsStart) {
          diagnostics.error(span, "Invalid PIC '" + rawPic + "': empty repeat count '()'");
          return null;
        }
        if (parsed == 0) {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': repeat count must be greater than 0");
          return null;
        }
        i++; // consume ')'
        count = parsed;
      }

      tokens.add(new PicToken(kind, count));
    }

    boolean hasX = false;
    boolean hasA = false;
    boolean hasNine = false;
    boolean hasAlphaEdit = false;
    boolean hasNumericEdit = false;

    for (PicToken tok : tokens) {
      switch (tok.kind) {
        case X -> hasX = true;
        case A -> hasA = true;
        case NINE -> hasNine = true;
        case B, ZERO, SLASH -> hasAlphaEdit = true;
        case Z, STAR, DOLLAR, COMMA, DOT, PLUS, MINUS, CR, DB -> hasNumericEdit = true;
        default -> {}
      }
    }

    if (hasX || hasA) {
      return parseAlphaOrAlphaEdited(
          rawPic, tokens, hasX, hasA, hasNine, hasAlphaEdit, span, diagnostics);
    }
    if (hasNumericEdit || hasAlphaEdit) {
      return parseNumericEdited(rawPic, tokens, span, diagnostics);
    }
    return parsePureNumeric(rawPic, tokens, span, diagnostics);
  }

  private static PicClause parseAlphaOrAlphaEdited(
      String rawPic,
      List<PicToken> tokens,
      boolean hasX,
      boolean hasA,
      boolean hasNine,
      boolean hasAlphaEdit,
      SourceSpan span,
      DiagnosticBag diagnostics) {
    for (PicToken tok : tokens) {
      switch (tok.kind) {
        case X, A, NINE, B, ZERO, SLASH -> {}
        case S -> {
          diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'S' is only valid in numeric PIC");
          return null;
        }
        case V -> {
          diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'V' is only valid in numeric PIC");
          return null;
        }
        default -> {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': cannot combine '"
                  + tokenSymbol(tok.kind)
                  + "' with alphanumeric/alphabetic PIC");
          return null;
        }
      }
    }

    if (hasAlphaEdit) {
      long totalLen = 0;
      for (PicToken tok : tokens) {
        totalLen += tok.count;
        if (totalLen > MAX_EDITED_DISPLAY_LENGTH) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': edited PIC length exceeds maximum ("
                  + MAX_EDITED_DISPLAY_LENGTH
                  + ")");
          return null;
        }
      }
      StringBuilder mask = new StringBuilder((int) totalLen);
      for (PicToken tok : tokens) {
        String sym = tokenSymbol(tok.kind);
        for (int k = 0; k < tok.count; k++) {
          mask.append(sym);
        }
      }
      int len = (int) totalLen;
      return new PicClause(
          rawPic, DataCategory.ALPHANUMERIC_EDITED, false, len, 0, len, 0, mask.toString(), span);
    }

    if ((hasX && hasA) || (hasX && hasNine) || (hasA && hasNine)) {
      diagnostics.error(
          span,
          "Invalid PIC '" + rawPic + "': cannot mix 'X', 'A', and '9' without editing symbols");
      return null;
    }

    long totalLen = 0;
    for (PicToken tok : tokens) {
      totalLen += tok.count;
      if (totalLen > Integer.MAX_VALUE) {
        diagnostics.error(
            span,
            "Invalid PIC '"
                + rawPic
                + "': total length exceeds maximum ("
                + Integer.MAX_VALUE
                + ")");
        return null;
      }
    }
    DataCategory cat = hasX ? DataCategory.ALPHANUMERIC : DataCategory.ALPHABETIC;
    return new PicClause(rawPic, cat, false, (int) totalLen, 0, (int) totalLen, 0, null, span);
  }

  private static PicClause parsePureNumeric(
      String rawPic, List<PicToken> tokens, SourceSpan span, DiagnosticBag diagnostics) {
    boolean signed = false;
    boolean seenV = false;
    long nineBeforeV = 0;
    long nineAfterV = 0;
    long leadingP = 0;
    long trailingP = 0;
    boolean seenNine = false;
    boolean seenLeadingP = false;
    boolean seenTrailingP = false;

    for (int idx = 0; idx < tokens.size(); idx++) {
      PicToken tok = tokens.get(idx);
      switch (tok.kind) {
        case S -> {
          if (idx != 0) {
            diagnostics.error(
                span,
                "Invalid PIC '"
                    + rawPic
                    + "': 'S' may only appear once at the beginning of a numeric PIC");
            return null;
          }
          signed = true;
        }
        case V -> {
          if (seenV) {
            diagnostics.error(
                span, "Invalid PIC '" + rawPic + "': multiple 'V' symbols are not allowed");
            return null;
          }
          if (seenLeadingP) {
            diagnostics.error(
                span,
                "Invalid PIC '" + rawPic + "': 'V' cannot follow leading 'P' scaling symbols");
            return null;
          }
          seenV = true;
        }
        case P -> {
          if (!seenNine) {
            if (seenTrailingP) {
              diagnostics.error(span, "Invalid PIC '" + rawPic + "': invalid 'P' placement");
              return null;
            }
            seenLeadingP = true;
            leadingP += tok.count;
          } else {
            if (seenLeadingP || seenV) {
              diagnostics.error(
                  span,
                  "Invalid PIC '"
                      + rawPic
                      + "': 'P' scaling symbols must be strictly leading or trailing");
              return null;
            }
            seenTrailingP = true;
            trailingP += tok.count;
          }
        }
        case NINE -> {
          if (seenTrailingP) {
            diagnostics.error(
                span, "Invalid PIC '" + rawPic + "': '9' cannot follow trailing 'P' symbols");
            return null;
          }
          seenNine = true;
          if (seenV || seenLeadingP) {
            nineAfterV += tok.count;
          } else {
            nineBeforeV += tok.count;
          }
        }
        default -> {
          diagnostics.error(
              span,
              "Invalid PIC '" + rawPic + "': unexpected symbol '" + tokenSymbol(tok.kind) + "'");
          return null;
        }
      }
      if (nineBeforeV + nineAfterV + leadingP + trailingP > Integer.MAX_VALUE) {
        diagnostics.error(
            span,
            "Invalid PIC '"
                + rawPic
                + "': total length exceeds maximum ("
                + Integer.MAX_VALUE
                + ")");
        return null;
      }
    }

    long totalNine = nineBeforeV + nineAfterV;
    if (totalNine == 0) {
      diagnostics.error(
          span,
          "Invalid PIC '" + rawPic + "': must specify at least one digit or character position");
      return null;
    }

    if (leadingP > 0) {
      int frac = (int) (leadingP + totalNine);
      return new PicClause(
          rawPic,
          DataCategory.NUMERIC,
          signed,
          0,
          frac,
          (int) totalNine,
          -(int) leadingP,
          null,
          span);
    }
    if (trailingP > 0) {
      int intD = (int) (totalNine + trailingP);
      return new PicClause(
          rawPic,
          DataCategory.NUMERIC,
          signed,
          intD,
          0,
          (int) totalNine,
          (int) trailingP,
          null,
          span);
    }
    return new PicClause(
        rawPic,
        DataCategory.NUMERIC,
        signed,
        (int) nineBeforeV,
        (int) nineAfterV,
        (int) totalNine,
        0,
        null,
        span);
  }

  private static PicClause parseNumericEdited(
      String rawPic, List<PicToken> tokens, SourceSpan span, DiagnosticBag diagnostics) {
    long dollarTotal = 0;
    long plusTotal = 0;
    long minusTotal = 0;
    boolean hasZ = false;
    boolean hasStar = false;
    boolean hasCr = false;
    boolean hasDb = false;
    int decimalCount = 0;
    long displayLen = 0;

    for (int idx = 0; idx < tokens.size(); idx++) {
      PicToken tok = tokens.get(idx);
      switch (tok.kind) {
        case S -> {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': 'S' is not allowed in numeric-edited PIC");
          return null;
        }
        case P -> {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': 'P' is not supported in numeric-edited PIC");
          return null;
        }
        case V -> decimalCount++;
        case COMMA -> {
          if (idx == tokens.size() - 1) {
            diagnostics.error(
                span,
                "Invalid PIC '" + rawPic + "': ',' cannot be the last symbol in a PIC clause");
            return null;
          }
          displayLen += tok.count;
        }
        case DOT -> {
          if (idx == tokens.size() - 1) {
            diagnostics.error(
                span,
                "Invalid PIC '" + rawPic + "': '.' cannot be the last symbol in a PIC clause");
            return null;
          }
          decimalCount++;
          displayLen++;
        }
        case Z -> {
          hasZ = true;
          displayLen += tok.count;
        }
        case STAR -> {
          hasStar = true;
          displayLen += tok.count;
        }
        case DOLLAR -> {
          dollarTotal += tok.count;
          displayLen += tok.count;
        }
        case PLUS -> {
          plusTotal += tok.count;
          displayLen += tok.count;
        }
        case MINUS -> {
          minusTotal += tok.count;
          displayLen += tok.count;
        }
        case CR -> {
          if (idx != tokens.size() - 1) {
            diagnostics.error(
                span, "Invalid PIC '" + rawPic + "': 'CR' must appear at the end of the PIC");
            return null;
          }
          hasCr = true;
          displayLen += 2;
        }
        case DB -> {
          if (idx != tokens.size() - 1) {
            diagnostics.error(
                span, "Invalid PIC '" + rawPic + "': 'DB' must appear at the end of the PIC");
            return null;
          }
          hasDb = true;
          displayLen += 2;
        }
        default -> displayLen += tok.count;
      }
      if (displayLen > MAX_EDITED_DISPLAY_LENGTH) {
        diagnostics.error(
            span,
            "Invalid PIC '"
                + rawPic
                + "': edited PIC length exceeds maximum ("
                + MAX_EDITED_DISPLAY_LENGTH
                + ")");
        return null;
      }
    }

    if (decimalCount > 1) {
      diagnostics.error(
          span, "Invalid PIC '" + rawPic + "': multiple decimal indicators ('.' or 'V')");
      return null;
    }
    if (hasZ && hasStar) {
      diagnostics.error(span, "Invalid PIC '" + rawPic + "': cannot mix 'Z' and '*'");
      return null;
    }
    int signTypes =
        (plusTotal > 0 ? 1 : 0) + (minusTotal > 0 ? 1 : 0) + (hasCr ? 1 : 0) + (hasDb ? 1 : 0);
    if (signTypes > 1) {
      diagnostics.error(
          span, "Invalid PIC '" + rawPic + "': cannot combine multiple sign indicators");
      return null;
    }

    boolean floatingDollar = dollarTotal >= 2;
    boolean floatingPlus = plusTotal >= 2;
    boolean floatingMinus = minusTotal >= 2;
    int floatingTypes = (floatingDollar ? 1 : 0) + (floatingPlus ? 1 : 0) + (floatingMinus ? 1 : 0);
    if (floatingTypes > 1) {
      diagnostics.error(
          span, "Invalid PIC '" + rawPic + "': cannot combine multiple floating insertion symbols");
      return null;
    }
    if (floatingTypes > 0 && (hasZ || hasStar)) {
      diagnostics.error(
          span, "Invalid PIC '" + rawPic + "': cannot combine floating insertion with 'Z' or '*'");
      return null;
    }

    // Validate placement of fixed/floating signs, fixed '$', and 9-before-suppress
    boolean afterDec = false;
    boolean seenNine = false;
    boolean seenSuppressAfterDec = false;
    boolean seenAnyDigitBeforeDec = false;
    boolean seenFirstFloat = false;
    boolean seenFloatBeforeDec = false;
    boolean seenFloatAfterDec = false;
    int intDigits = 0;
    int fracDigits = 0;

    for (int idx = 0; idx < tokens.size(); idx++) {
      PicToken tok = tokens.get(idx);
      boolean isFirst = idx == 0;
      boolean isLast = idx == tokens.size() - 1;

      if (tok.kind == Kind.DOT || tok.kind == Kind.V) {
        afterDec = true;
        continue;
      }

      if (tok.kind == Kind.PLUS && !floatingPlus) {
        if (!isFirst && !isLast) {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': fixed '+' must be leading or trailing");
          return null;
        }
        continue;
      }
      if (tok.kind == Kind.MINUS && !floatingMinus) {
        if (!isFirst && !isLast) {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': fixed '-' must be leading or trailing");
          return null;
        }
        continue;
      }
      if (tok.kind == Kind.DOLLAR && !floatingDollar) {
        if (floatingPlus || floatingMinus) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': cannot combine fixed '$' with floating '"
                  + (floatingPlus ? "+" : "-")
                  + "'");
          return null;
        }
        boolean validFixedDollar =
            isFirst
                || (idx == 1
                    && (tokens.get(0).kind == Kind.PLUS || tokens.get(0).kind == Kind.MINUS));
        if (!validFixedDollar) {
          diagnostics.error(
              span, "Invalid PIC '" + rawPic + "': fixed '$' must appear at the start of the PIC");
          return null;
        }
        continue;
      }

      boolean isFloatingTok =
          (floatingDollar && tok.kind == Kind.DOLLAR)
              || (floatingPlus && tok.kind == Kind.PLUS)
              || (floatingMinus && tok.kind == Kind.MINUS);

      if (tok.kind == Kind.NINE) {
        if (afterDec && (seenSuppressAfterDec || (seenFloatBeforeDec && seenFloatAfterDec))) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': '9' cannot follow 'Z', '*', or floating insertion symbols after decimal"
                  + " point");
          return null;
        }
        seenNine = true;
        if (afterDec) {
          fracDigits += (int) tok.count;
        } else {
          seenAnyDigitBeforeDec = true;
          intDigits += (int) tok.count;
        }
      } else if (tok.kind == Kind.Z || tok.kind == Kind.STAR) {
        if (seenNine) {
          diagnostics.error(
              span,
              "Invalid PIC '" + rawPic + "': '" + tokenSymbol(tok.kind) + "' cannot follow '9'");
          return null;
        }
        if (afterDec) {
          seenSuppressAfterDec = true;
          fracDigits += (int) tok.count;
        } else {
          seenAnyDigitBeforeDec = true;
          intDigits += (int) tok.count;
        }
      } else if (isFloatingTok) {
        if (seenNine) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': floating '"
                  + tokenSymbol(tok.kind)
                  + "' cannot follow '9'");
          return null;
        }
        if (!seenFirstFloat && seenAnyDigitBeforeDec) {
          diagnostics.error(
              span,
              "Invalid PIC '"
                  + rawPic
                  + "': floating '"
                  + tokenSymbol(tok.kind)
                  + "' must precede digit positions");
          return null;
        }
        long digitCount = seenFirstFloat ? tok.count : tok.count - 1;
        seenFirstFloat = true;
        if (afterDec) {
          seenFloatAfterDec = true;
          fracDigits += (int) digitCount;
        } else {
          seenFloatBeforeDec = true;
          if (digitCount > 0) {
            seenAnyDigitBeforeDec = true;
          }
          intDigits += (int) digitCount;
        }
      }
    }

    if (intDigits + fracDigits == 0) {
      diagnostics.error(
          span,
          "Invalid PIC '" + rawPic + "': numeric-edited PIC must have at least one digit position");
      return null;
    }

    StringBuilder mask = new StringBuilder((int) displayLen + 1);
    for (PicToken tok : tokens) {
      String sym = tokenSymbol(tok.kind);
      for (int k = 0; k < tok.count; k++) {
        mask.append(sym);
      }
    }

    boolean signed = signTypes > 0;
    return new PicClause(
        rawPic,
        DataCategory.NUMERIC_EDITED,
        signed,
        intDigits,
        fracDigits,
        (int) displayLen,
        0,
        mask.toString(),
        span);
  }

  private static String tokenSymbol(Kind kind) {
    return switch (kind) {
      case S -> "S";
      case V -> "V";
      case NINE -> "9";
      case X -> "X";
      case A -> "A";
      case P -> "P";
      case Z -> "Z";
      case STAR -> "*";
      case DOLLAR -> "$";
      case COMMA -> ",";
      case DOT -> ".";
      case PLUS -> "+";
      case MINUS -> "-";
      case CR -> "CR";
      case DB -> "DB";
      case B -> "B";
      case ZERO -> "0";
      case SLASH -> "/";
    };
  }

  // Pure ASCII case folding avoids locale-dependent quirks (e.g. Turkish tr-TR).
  private static char toAsciiUpper(char ch) {
    return (ch >= 'a' && ch <= 'z') ? (char) (ch - ('a' - 'A')) : ch;
  }

  private static String formatChar(char ch) {
    if (ch == '\t') {
      return "\\t";
    }
    if (ch >= 0x20 && ch <= 0x7E) {
      return String.valueOf(ch);
    }
    return String.format(Locale.ROOT, "\\u%04X", (int) ch);
  }
}
