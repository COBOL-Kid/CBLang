package dev.cblang.frontend;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class SourcePreprocessor {
  public static final int INDICATOR_COLUMN = 7;
  public static final int AREA_A_START = 8;
  public static final int AREA_A_END = 11;
  public static final int AREA_B_START = 12;
  public static final int AREA_B_END = 72;

  private static final int AREA_A_WIDTH = AREA_A_END - AREA_A_START + 1;

  private SourcePreprocessor() {}

  public static PreprocessedSource preprocess(
      String sourceName, String rawSource, DiagnosticBag diagnostics) {
    return preprocess(sourceName, rawSource, SourceFormat.FIXED, diagnostics);
  }

  public static PreprocessedSource preprocess(
      String sourceName, String rawSource, SourceFormat initialFormat, DiagnosticBag diagnostics) {
    Objects.requireNonNull(sourceName, "sourceName");
    Objects.requireNonNull(rawSource, "rawSource");
    Objects.requireNonNull(initialFormat, "initialFormat");
    Objects.requireNonNull(diagnostics, "diagnostics");

    SplitLines split = splitLines(rawSource);
    List<String> physicalLines = split.lines();
    SourcePosition eofPosition =
        computeEofPosition(sourceName, physicalLines, split.endsWithLineTerminator());
    SourceBuilder buf = new SourceBuilder(rawSource.length());

    SourceFormat currentFormat = initialFormat;
    boolean hasActiveLine = false;
    boolean canFixedContinue = false;
    int activeLineNum = 0;
    int activeLineEndCol = 0;
    boolean activeLineFreeFormat = false;
    char openQuote = 0;
    char col72ClosingQuote = 0;
    int lastNonSpaceBufLen = 0;
    char pendingFreeQuote = 0;
    SourcePosition pendingFreeQuotePos = null;

    for (int idx = 0; idx < physicalLines.size(); idx++) {
      int lineNum = idx + 1;
      String rawLine = physicalLines.get(idx);

      DirectiveMatch directive = matchDirective(rawLine, currentFormat);
      if (directive != null) {
        SourceFormat targetFormat =
            parseDirectiveFormat(
                directive.text(), sourceName, lineNum, directive.startCol(), diagnostics);
        if (targetFormat != null) {
          if (pendingFreeQuote != 0) {
            diagnostics.error(
                new SourcePosition(sourceName, lineNum, directive.startCol()),
                "Cannot switch source format during an active string literal continuation");
            pendingFreeQuote = 0;
            pendingFreeQuotePos = null;
          }
          currentFormat = targetFormat;
          canFixedContinue = false;
          openQuote = 0;
          col72ClosingQuote = 0;
        }
        continue;
      }

      if (currentFormat == SourceFormat.FREE) {
        if (pendingFreeQuote != 0) {
          int firstNonBlank = findFirstNonSpace(rawLine, 0, rawLine.length());
          if (firstNonBlank == -1 || rawLine.startsWith("*>", firstNonBlank)) {
            continue;
          }
          char firstChar = rawLine.charAt(firstNonBlank);
          if (firstChar != pendingFreeQuote) {
            diagnostics.error(
                new SourcePosition(sourceName, lineNum, firstNonBlank + 1),
                "Expected opening quote ("
                    + pendingFreeQuote
                    + ") on continuation line, found '"
                    + formatChar(firstChar)
                    + "'");
            pendingFreeQuote = 0;
            pendingFreeQuotePos = null;
            continue;
          }

          String stripped = stripInlineComment(rawLine, firstNonBlank + 1, pendingFreeQuote);
          FreeContinuation cont =
              detectFreeContinuation(stripped, firstNonBlank + 1, pendingFreeQuote);
          if (cont != null) {
            for (int i = firstNonBlank + 1; i < cont.closingQuoteIdx(); i++) {
              buf.append(stripped.charAt(i), lineNum, i + 1, true);
            }
            pendingFreeQuote = cont.quoteChar();
            pendingFreeQuotePos =
                new SourcePosition(sourceName, lineNum, cont.closingQuoteIdx() + 1);
          } else {
            for (int i = firstNonBlank + 1; i < stripped.length(); i++) {
              buf.append(stripped.charAt(i), lineNum, i + 1, true);
            }
            pendingFreeQuote = 0;
            pendingFreeQuotePos = null;
          }
          activeLineNum = lineNum;
          activeLineEndCol = rawLine.length();
          activeLineFreeFormat = true;
          continue;
        }

        String stripped = stripInlineComment(rawLine, 0, (char) 0);
        if (isAllSpaces(stripped)) {
          continue;
        }
        if (hasActiveLine) {
          buf.append('\n', activeLineNum, activeLineEndCol + 1, activeLineFreeFormat);
        }
        FreeContinuation cont = detectFreeContinuation(stripped, 0, (char) 0);
        if (cont != null) {
          for (int i = 0; i < cont.closingQuoteIdx(); i++) {
            buf.append(stripped.charAt(i), lineNum, i + 1, true);
          }
          pendingFreeQuote = cont.quoteChar();
          pendingFreeQuotePos = new SourcePosition(sourceName, lineNum, cont.closingQuoteIdx() + 1);
        } else {
          for (int i = 0; i < stripped.length(); i++) {
            buf.append(stripped.charAt(i), lineNum, i + 1, true);
          }
        }
        hasActiveLine = true;
        canFixedContinue = false;
        activeLineNum = lineNum;
        activeLineEndCol = rawLine.length();
        activeLineFreeFormat = true;
        continue;
      }

      // FIXED mode processing (100% Phase 1 compatible + *> inline comments in cols 8-72).
      if (rawLine.length() < INDICATOR_COLUMN) {
        continue;
      }

      char indicator = rawLine.charAt(INDICATOR_COLUMN - 1);
      // Strip columns 1-6 and 73+ before *> scanning, blankness, or open string literal checks.
      String code =
          rawLine.length() > INDICATOR_COLUMN
              ? rawLine.substring(INDICATOR_COLUMN, Math.min(rawLine.length(), AREA_B_END))
              : "";

      switch (indicator) {
        case '*', '/', 'D', 'd' -> {
          // Comment and debug lines are ignored without disrupting active continuations.
        }
        case ' ' -> {
          String strippedCode = stripInlineComment(code, 0, (char) 0);
          if (isAllSpaces(strippedCode)) {
            continue;
          }
          if (hasActiveLine) {
            buf.append('\n', activeLineNum, activeLineEndCol + 1, activeLineFreeFormat);
          }
          for (int i = 0; i < strippedCode.length(); i++) {
            char ch = strippedCode.charAt(i);
            buf.append(ch, lineNum, AREA_A_START + i, false);
            if (!isBlankChar(ch)) {
              lastNonSpaceBufLen = buf.length();
            }
          }
          hasActiveLine = true;
          canFixedContinue = true;
          activeLineNum = lineNum;
          activeLineEndCol = INDICATOR_COLUMN + strippedCode.length();
          activeLineFreeFormat = false;
          QuoteState qs = updateQuoteState((char) 0, strippedCode, 0);
          openQuote = qs.openQuote();
          col72ClosingQuote = qs.col72ClosingQuote();
        }
        case '-' -> {
          if (!canFixedContinue) {
            diagnostics.error(
                new SourcePosition(sourceName, lineNum, INDICATOR_COLUMN),
                "Continuation line '-' has no preceding code line");
            continue;
          }

          int firstAreaAIdx = findFirstNonSpace(code, 0, Math.min(AREA_A_WIDTH, code.length()));
          if (firstAreaAIdx != -1) {
            diagnostics.warning(
                new SourcePosition(sourceName, lineNum, AREA_A_START + firstAreaAIdx),
                "Continuation line content should start in Area B (column 12 or later)");
          }

          int firstAll = findFirstNonSpace(code, 0, code.length());
          if (openQuote != 0) {
            if (firstAll == -1 || code.charAt(firstAll) != openQuote) {
              int errCol = firstAll == -1 ? INDICATOR_COLUMN : AREA_A_START + firstAll;
              String msg =
                  firstAll == -1
                      ? "Missing opening quote ("
                          + openQuote
                          + ") on continuation line for unclosed string literal"
                      : "Expected opening quote ("
                          + openQuote
                          + ") on continuation line, found '"
                          + formatChar(code.charAt(firstAll))
                          + "'";
              diagnostics.error(new SourcePosition(sourceName, lineNum, errCol), msg);
              continue;
            }

            String strippedCode = stripInlineComment(code, firstAll + 1, openQuote);
            // ANSI COBOL-85: unclosed continued string literal implicitly pads through col 72.
            for (int col = activeLineEndCol + 1; col <= AREA_B_END; col++) {
              buf.append(' ', activeLineNum, col, false);
            }
            for (int i = firstAll + 1; i < strippedCode.length(); i++) {
              char ch = strippedCode.charAt(i);
              buf.append(ch, lineNum, AREA_A_START + i, false);
              if (!isBlankChar(ch)) {
                lastNonSpaceBufLen = buf.length();
              }
            }
            activeLineNum = lineNum;
            activeLineEndCol = INDICATOR_COLUMN + strippedCode.length();
            activeLineFreeFormat = false;
            QuoteState qs = updateQuoteState(openQuote, strippedCode, firstAll + 1);
            openQuote = qs.openQuote();
            col72ClosingQuote = qs.col72ClosingQuote();
          } else if (col72ClosingQuote != 0
              && firstAll != -1
              && code.charAt(firstAll) == col72ClosingQuote) {
            if (firstAll + 1 < code.length() && code.charAt(firstAll + 1) == col72ClosingQuote) {
              String strippedCode = stripInlineComment(code, firstAll + 2, col72ClosingQuote);
              // ANSI COBOL-85: doubled quote split across col 72 and continuation opener (e.g.
              // ...A" + - ""B").
              for (int i = firstAll + 1; i < strippedCode.length(); i++) {
                char ch = strippedCode.charAt(i);
                buf.append(ch, lineNum, AREA_A_START + i, false);
                if (!isBlankChar(ch)) {
                  lastNonSpaceBufLen = buf.length();
                }
              }
              activeLineNum = lineNum;
              activeLineEndCol = INDICATOR_COLUMN + strippedCode.length();
              activeLineFreeFormat = false;
              QuoteState qs = updateQuoteState(col72ClosingQuote, strippedCode, firstAll + 2);
              openQuote = qs.openQuote();
              col72ClosingQuote = qs.col72ClosingQuote();
            } else {
              diagnostics.error(
                  new SourcePosition(sourceName, lineNum, AREA_A_START + firstAll),
                  "Expected doubled quote ("
                      + col72ClosingQuote
                      + col72ClosingQuote
                      + ") on continuation line after quote in column 72");
              col72ClosingQuote = 0;
              continue;
            }
          } else {
            String strippedCode = stripInlineComment(code, 0, (char) 0);
            int firstStripped = findFirstNonSpace(strippedCode, 0, strippedCode.length());
            if (firstStripped == -1) {
              continue;
            }
            if (lastNonSpaceBufLen > 0) {
              char prevChar = buf.charAt(lastNonSpaceBufLen - 1);
              char nextChar = strippedCode.charAt(firstStripped);
              if ((prevChar == '"' || prevChar == '\'') && nextChar == prevChar) {
                diagnostics.error(
                    new SourcePosition(sourceName, lineNum, AREA_A_START + firstStripped),
                    "Cannot continue closed string literal with '" + nextChar + "'");
                col72ClosingQuote = 0;
                continue;
              }
            }
            buf.truncate(lastNonSpaceBufLen);
            for (int i = firstStripped; i < strippedCode.length(); i++) {
              char ch = strippedCode.charAt(i);
              buf.append(ch, lineNum, AREA_A_START + i, false);
              if (!isBlankChar(ch)) {
                lastNonSpaceBufLen = buf.length();
              }
            }
            activeLineNum = lineNum;
            activeLineEndCol = INDICATOR_COLUMN + strippedCode.length();
            activeLineFreeFormat = false;
            QuoteState qs = updateQuoteState((char) 0, strippedCode, firstStripped);
            openQuote = qs.openQuote();
            col72ClosingQuote = qs.col72ClosingQuote();
          }
        }
        default ->
            diagnostics.error(
                new SourcePosition(sourceName, lineNum, INDICATOR_COLUMN),
                "Invalid indicator character '" + formatChar(indicator) + "' in column 7");
      }
    }

    if (pendingFreeQuote != 0) {
      diagnostics.error(
          pendingFreeQuotePos,
          "Unterminated string literal continuation: expected continuation line starting with '"
              + pendingFreeQuote
              + "'");
    }

    return buf.build(sourceName, eofPosition);
  }

  private record DirectiveMatch(String text, int startCol) {}

  private static DirectiveMatch matchDirective(String rawLine, SourceFormat currentFormat) {
    int firstNonBlank = findFirstNonSpace(rawLine, 0, rawLine.length());
    if (firstNonBlank == -1) {
      return null;
    }
    if (currentFormat == SourceFormat.FREE) {
      if (rawLine.startsWith(">>", firstNonBlank)) {
        return new DirectiveMatch(rawLine.substring(firstNonBlank), firstNonBlank + 1);
      }
      return null;
    }

    // In FIXED mode, allow >> directives starting in columns 1-7 (e.g. col 1 >>SOURCE FORMAT FREE)
    // without misclassifying col-7 comment lines such as "      *>>SOURCE" or "000100*>>SOURCE".
    if (firstNonBlank < INDICATOR_COLUMN && rawLine.startsWith(">>", firstNonBlank)) {
      return new DirectiveMatch(rawLine.substring(firstNonBlank), firstNonBlank + 1);
    }
    if (rawLine.length() >= INDICATOR_COLUMN && rawLine.charAt(INDICATOR_COLUMN - 1) == ' ') {
      String code =
          rawLine.length() > INDICATOR_COLUMN
              ? rawLine.substring(INDICATOR_COLUMN, Math.min(rawLine.length(), AREA_B_END))
              : "";
      int firstCode = findFirstNonSpace(code, 0, code.length());
      if (firstCode != -1 && code.startsWith(">>", firstCode)) {
        return new DirectiveMatch(code.substring(firstCode), AREA_A_START + firstCode);
      }
    }
    return null;
  }

  private static SourceFormat parseDirectiveFormat(
      String directiveText,
      String sourceName,
      int lineNum,
      int startCol,
      DiagnosticBag diagnostics) {
    String stripped = stripInlineComment(directiveText, 0, (char) 0);
    String body = stripped.substring(2).trim();
    if (body.isEmpty()) {
      diagnostics.error(
          new SourcePosition(sourceName, lineNum, startCol), "Empty compiler directive '>>'");
      return null;
    }
    String[] parts = body.split("[ \\t]+");
    String first = parts[0].toUpperCase(Locale.ROOT);
    if (!first.equals("SOURCE")) {
      diagnostics.error(
          new SourcePosition(sourceName, lineNum, startCol),
          "Unsupported compiler directive '" + stripped.trim() + "'");
      return null;
    }

    String formatWord = null;
    if (parts.length == 2) {
      formatWord = parts[1].toUpperCase(Locale.ROOT);
    } else if (parts.length == 3 && parts[1].equalsIgnoreCase("FORMAT")) {
      formatWord = parts[2].toUpperCase(Locale.ROOT);
    } else if (parts.length == 4
        && parts[1].equalsIgnoreCase("FORMAT")
        && parts[2].equalsIgnoreCase("IS")) {
      formatWord = parts[3].toUpperCase(Locale.ROOT);
    }

    if ("FREE".equals(formatWord)) {
      return SourceFormat.FREE;
    }
    if ("FIXED".equals(formatWord)) {
      return SourceFormat.FIXED;
    }
    diagnostics.error(
        new SourcePosition(sourceName, lineNum, startCol),
        "Invalid compiler directive '"
            + stripped.trim()
            + "'; expected '>>SOURCE FORMAT [IS] FREE|FIXED'");
    return null;
  }

  private static String stripInlineComment(String text, int startIdx, char initialOpenQuote) {
    char openQuote = initialOpenQuote;
    int len = text.length();
    int i = startIdx;
    while (i < len) {
      char ch = text.charAt(i);
      if (openQuote == 0) {
        if (ch == '*' && i + 1 < len && text.charAt(i + 1) == '>') {
          return text.substring(0, i);
        }
        if (ch == '"' || ch == '\'') {
          openQuote = ch;
        }
        i++;
      } else if (ch == openQuote) {
        if (i + 1 < len && text.charAt(i + 1) == openQuote) {
          i += 2;
        } else {
          openQuote = 0;
          i++;
        }
      } else {
        i++;
      }
    }
    return text;
  }

  private record FreeContinuation(int closingQuoteIdx, char quoteChar) {}

  private static FreeContinuation detectFreeContinuation(
      String stripped, int startIdx, char initialOpenQuote) {
    int lastNonBlank = findLastNonSpace(stripped);
    if (lastNonBlank <= startIdx || stripped.charAt(lastNonBlank) != '-') {
      return null;
    }

    char openQuote = initialOpenQuote;
    int lastClosingQuoteIdx = -1;
    char lastClosingQuoteChar = 0;
    int len = stripped.length();
    int i = startIdx;
    while (i < len) {
      char ch = stripped.charAt(i);
      if (openQuote == 0) {
        if (ch == '"' || ch == '\'') {
          openQuote = ch;
        }
        i++;
      } else if (ch == openQuote) {
        if (i + 1 < len && stripped.charAt(i + 1) == openQuote) {
          i += 2;
        } else {
          lastClosingQuoteIdx = i;
          lastClosingQuoteChar = openQuote;
          openQuote = 0;
          i++;
        }
      } else {
        i++;
      }
    }

    if (lastClosingQuoteIdx == lastNonBlank - 1) {
      return new FreeContinuation(lastClosingQuoteIdx, lastClosingQuoteChar);
    }
    return null;
  }

  private record QuoteState(char openQuote, char col72ClosingQuote) {}

  private static QuoteState updateQuoteState(char openQuote, String text, int startIdx) {
    int i = startIdx;
    int len = text.length();
    char col72ClosingQuote = 0;
    while (i < len) {
      char ch = text.charAt(i);
      if (openQuote == 0) {
        if (ch == '"' || ch == '\'') {
          openQuote = ch;
        }
        i++;
      } else if (ch == openQuote) {
        if (i + 1 < len && text.charAt(i + 1) == openQuote) {
          i += 2;
        } else {
          if (len == AREA_B_END - INDICATOR_COLUMN && i == len - 1) {
            col72ClosingQuote = openQuote;
          }
          openQuote = 0;
          i++;
        }
      } else {
        i++;
      }
    }
    return new QuoteState(openQuote, col72ClosingQuote);
  }

  private static boolean isBlankChar(char ch) {
    return ch == ' ' || ch == '\t';
  }

  private static boolean isAllSpaces(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (!isBlankChar(text.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static int findFirstNonSpace(String text, int startIdx, int endIdxExclusive) {
    for (int i = startIdx; i < endIdxExclusive; i++) {
      if (!isBlankChar(text.charAt(i))) {
        return i;
      }
    }
    return -1;
  }

  private static int findLastNonSpace(String text) {
    for (int i = text.length() - 1; i >= 0; i--) {
      if (!isBlankChar(text.charAt(i))) {
        return i;
      }
    }
    return -1;
  }

  private static SourcePosition computeEofPosition(
      String sourceName, List<String> lines, boolean endsWithLineTerminator) {
    if (lines.isEmpty()) {
      return new SourcePosition(sourceName, 1, 1);
    }
    if (endsWithLineTerminator) {
      return new SourcePosition(sourceName, lines.size() + 1, 1);
    }
    String lastLine = lines.get(lines.size() - 1);
    return new SourcePosition(sourceName, lines.size(), lastLine.length() + 1);
  }

  private static SplitLines splitLines(String rawSource) {
    List<String> lines = new ArrayList<>();
    int len = rawSource.length();
    int start = 0;
    int i = 0;
    while (i < len) {
      char ch = rawSource.charAt(i);
      if (ch == '\n' || ch == '\r') {
        lines.add(rawSource.substring(start, i));
        if (ch == '\r' && i + 1 < len && rawSource.charAt(i + 1) == '\n') {
          i += 2;
        } else {
          i++;
        }
        start = i;
      } else {
        i++;
      }
    }
    boolean endsWithTerminator = len > 0 && start == len;
    if (start < len) {
      lines.add(rawSource.substring(start, len));
    }
    return new SplitLines(lines, endsWithTerminator);
  }

  static String formatChar(char ch) {
    if (ch == '\t') {
      return "\\t";
    }
    if (ch >= 0x20 && ch <= 0x7E) {
      return String.valueOf(ch);
    }
    return String.format("\\u%04X", (int) ch);
  }

  private record SplitLines(List<String> lines, boolean endsWithLineTerminator) {}

  private static final class SourceBuilder {
    private final StringBuilder text;
    private int[] lines;
    private int[] columns;
    private boolean[] freeFormat;
    private int size;

    SourceBuilder(int initialCapacity) {
      int cap = Math.max(16, initialCapacity);
      this.text = new StringBuilder(cap);
      this.lines = new int[cap];
      this.columns = new int[cap];
      this.freeFormat = new boolean[cap];
    }

    void append(char ch, int line, int column, boolean isFreeFormat) {
      if (size == lines.length) {
        int nextCap = lines.length * 2;
        lines = Arrays.copyOf(lines, nextCap);
        columns = Arrays.copyOf(columns, nextCap);
        freeFormat = Arrays.copyOf(freeFormat, nextCap);
      }
      text.append(ch);
      lines[size] = line;
      columns[size] = column;
      freeFormat[size] = isFreeFormat;
      size++;
    }

    int length() {
      return size;
    }

    char charAt(int index) {
      return text.charAt(index);
    }

    void truncate(int newLength) {
      text.setLength(newLength);
      size = newLength;
    }

    PreprocessedSource build(String sourceName, SourcePosition eofPosition) {
      return new PreprocessedSource(
          sourceName,
          text.toString(),
          Arrays.copyOf(lines, size),
          Arrays.copyOf(columns, size),
          Arrays.copyOf(freeFormat, size),
          eofPosition,
          false);
    }
  }
}
