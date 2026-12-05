package dev.cblang.parser;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.PicClause;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.Locale;
import java.util.Objects;

public final class PicParser {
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

        int i = 0;
        boolean signed = false;
        boolean seenV = false;
        DataCategory category = null;
        long integerDigits = 0;
        long fractionalDigits = 0;

        if (toAsciiUpper(rawPic.charAt(0)) == 'S') {
            signed = true;
            category = DataCategory.NUMERIC;
            i = 1;
            if (i < len && rawPic.charAt(i) == '(') {
                diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'S' cannot have a repeat count");
                return null;
            }
        }

        while (i < len) {
            char rawCh = rawPic.charAt(i);
            char ch = toAsciiUpper(rawCh);
            switch (ch) {
                case 'S' -> {
                    diagnostics.error(
                            span,
                            "Invalid PIC '" + rawPic
                                    + "': 'S' may only appear once at the beginning of a numeric PIC");
                    return null;
                }
                case 'V' -> {
                    if (category != null && category != DataCategory.NUMERIC) {
                        diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'V' is only valid in numeric PIC");
                        return null;
                    }
                    if (seenV) {
                        diagnostics.error(
                                span,
                                "Invalid PIC '" + rawPic + "': multiple 'V' symbols are not allowed");
                        return null;
                    }
                    category = DataCategory.NUMERIC;
                    seenV = true;
                    i++;
                    if (i < len && rawPic.charAt(i) == '(') {
                        diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'V' cannot have a repeat count");
                        return null;
                    }
                }
                case '9', 'X', 'A' -> {
                    DataCategory symbolCategory = switch (ch) {
                        case '9' -> DataCategory.NUMERIC;
                        case 'X' -> DataCategory.ALPHANUMERIC;
                        case 'A' -> DataCategory.ALPHABETIC;
                        default -> throw new AssertionError();
                    };
                    if (category == null) {
                        category = symbolCategory;
                    } else if (category != symbolCategory) {
                        if (integerDigits == 0 && fractionalDigits == 0 && signed) {
                            diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'S' is only valid in numeric PIC");
                        } else if (integerDigits == 0 && fractionalDigits == 0 && seenV) {
                            diagnostics.error(span, "Invalid PIC '" + rawPic + "': 'V' is only valid in numeric PIC");
                        } else {
                            diagnostics.error(
                                    span,
                                    "Invalid PIC '" + rawPic + "': cannot mix '" + rawCh
                                            + "' with " + category + " PIC");
                        }
                        return null;
                    }
                    i++;
                    long count = 1;
                    if (i < len && rawPic.charAt(i) == '(') {
                        i++; // consume '('
                        int digitsStart = i;
                        long parsed = 0;
                        while (i < len && rawPic.charAt(i) != ')') {
                            char d = rawPic.charAt(i);
                            // Restrict to ASCII digits so non-ASCII digits like '３' are rejected.
                            if (d < '0' || d > '9') {
                                diagnostics.error(
                                        span,
                                        "Invalid PIC '" + rawPic + "': repeat count must be a positive integer");
                                return null;
                            }
                            parsed = parsed * 10 + (d - '0');
                            if (parsed > Integer.MAX_VALUE) {
                                diagnostics.error(
                                        span,
                                        "Invalid PIC '" + rawPic + "': repeat count exceeds maximum ("
                                                + Integer.MAX_VALUE + ")");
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
                            diagnostics.error(span, "Invalid PIC '" + rawPic + "': repeat count must be greater than 0");
                            return null;
                        }
                        i++; // consume ')'
                        count = parsed;
                    }
                    if (seenV) {
                        fractionalDigits += count;
                    } else {
                        integerDigits += count;
                    }
                    if (integerDigits + fractionalDigits > Integer.MAX_VALUE) {
                        diagnostics.error(
                                span,
                                "Invalid PIC '" + rawPic + "': total length exceeds maximum ("
                                        + Integer.MAX_VALUE + ")");
                        return null;
                    }
                }
                case '(', ')' -> {
                    diagnostics.error(
                            span,
                            "Invalid PIC '" + rawPic + "': unexpected '" + rawCh + "'");
                    return null;
                }
                default -> {
                    diagnostics.error(
                            span,
                            "Invalid PIC '" + rawPic + "': unsupported symbol '" + formatChar(rawCh) + "'");
                    return null;
                }
            }
        }

        if (category == null || integerDigits + fractionalDigits == 0) {
            diagnostics.error(
                    span,
                    "Invalid PIC '" + rawPic + "': must specify at least one digit or character position");
            return null;
        }

        return new PicClause(rawPic, category, signed, (int) integerDigits, (int) fractionalDigits, span);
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
