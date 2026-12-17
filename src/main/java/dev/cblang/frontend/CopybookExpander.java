package dev.cblang.frontend;

import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Expands COBOL {@code COPY} (with {@code OF}/{@code IN}, {@code SUPPRESS}, {@code REPLACING}) and
 * standalone {@code REPLACE} / {@code REPLACE ALSO} / {@code REPLACE [LAST] OFF} directives after
 * per-file {@link SourcePreprocessor} normalization and before {@link Lexer} tokenization.
 */
public final class CopybookExpander {
  private static final int MAX_INCLUDE_DEPTH = 64;

  private CopybookExpander() {}

  public static PreprocessedSource expand(
      String sourceName,
      String rawSource,
      SourceFormat initialFormat,
      Path sourcePath,
      CopybookResolver resolver,
      DiagnosticBag diagnostics) {
    Objects.requireNonNull(sourceName, "sourceName");
    Objects.requireNonNull(rawSource, "rawSource");
    Objects.requireNonNull(initialFormat, "initialFormat");
    Objects.requireNonNull(diagnostics, "diagnostics");

    PreprocessedSource rootPreprocessed =
        SourcePreprocessor.preprocess(sourceName, rawSource, initialFormat, diagnostics);
    return expand(rootPreprocessed, sourcePath, resolver, diagnostics);
  }

  public static PreprocessedSource expand(
      PreprocessedSource rootPreprocessed,
      Path sourcePath,
      CopybookResolver resolver,
      DiagnosticBag diagnostics) {
    return expand(rootPreprocessed, sourcePath, resolver, diagnostics, null);
  }

  public static PreprocessedSource expand(
      PreprocessedSource rootPreprocessed,
      Path sourcePath,
      CopybookResolver resolver,
      DiagnosticBag diagnostics,
      Consumer<Path> consumedCopybookListener) {
    Objects.requireNonNull(rootPreprocessed, "rootPreprocessed");
    Objects.requireNonNull(diagnostics, "diagnostics");

    CopybookResolver effectiveResolver = resolver != null ? resolver : CopybookResolver.empty();
    // Zero-allocation fast path when neither COPY nor REPLACE appears anywhere in the source text.
    if (!mayContainCopyOrReplace(rootPreprocessed.text())) {
      return rootPreprocessed;
    }

    List<ExpandedPiece> rootPieces = scanSource(rootPreprocessed, null, false, false);
    if (!containsCopyOrReplace(rootPieces)) {
      return rootPreprocessed;
    }

    Path rootDir = null;
    Deque<StackFrame> activeStack = new ArrayDeque<>();
    if (sourcePath != null) {
      Path absPath = sourcePath.toAbsolutePath();
      rootDir = CopybookResolver.resolveBaseDir(absPath.getParent());
      String rootKey = canonicalKeyForPath(absPath);
      activeStack.addLast(new StackFrame(rootKey, rootPreprocessed.sourceName()));
    } else {
      activeStack.addLast(
          new StackFrame("memory:" + rootPreprocessed.sourceName(), rootPreprocessed.sourceName()));
    }

    CopybookResolver.IncludeContext rootContext =
        rootDir != null ? new CopybookResolver.FilesystemInclude(rootDir) : null;
    List<ExpandedPiece> afterCopies =
        expandCopies(
            rootPreprocessed,
            rootPieces,
            rootContext,
            null,
            activeStack,
            effectiveResolver,
            diagnostics,
            consumedCopybookListener);

    afterCopies = coalescePicMasks(afterCopies);

    List<ExpandedPiece> afterReplace =
        applyStandaloneReplace(afterCopies, rootPreprocessed.eofPosition(), diagnostics);

    return buildExpandedSource(rootPreprocessed, afterReplace);
  }

  private static String canonicalKeyForPath(Path absPath) {
    try {
      return absPath.toRealPath().toUri().toString();
    } catch (IOException ignored) {
      return absPath.toUri().toString();
    }
  }

  private static boolean mayContainCopyOrReplace(String text) {
    int len = text.length();
    for (int i = 0; i < len; i++) {
      char c = text.charAt(i);
      if ((c == 'C' || c == 'c') && i + 4 <= len && text.regionMatches(true, i, "COPY", 0, 4)) {
        return true;
      }
      if ((c == 'R' || c == 'r') && i + 7 <= len && text.regionMatches(true, i, "REPLACE", 0, 7)) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsCopyOrReplace(List<ExpandedPiece> pieces) {
    for (ExpandedPiece piece : pieces) {
      if (piece.kind() == TextTokenKind.WORD
          && (piece.text().equalsIgnoreCase("COPY") || piece.text().equalsIgnoreCase("REPLACE"))) {
        return true;
      }
    }
    return false;
  }

  // -------------------------------------------------------------------------
  // Lightweight text-word / literal / separator / pseudo-text scanner
  // -------------------------------------------------------------------------

  private enum TextTokenKind {
    WHITESPACE,
    SEPARATOR,
    PERIOD,
    STRING_LITERAL,
    PUNCT,
    WORD
  }

  private record TextToken(
      TextTokenKind kind,
      int start,
      int end,
      String text,
      boolean inIdDivision,
      boolean inIdCommentEntry) {
    TextToken(TextTokenKind kind, int start, int end, String text) {
      this(kind, start, end, text, false, false);
    }

    boolean isTrivia() {
      return kind == TextTokenKind.WHITESPACE || kind == TextTokenKind.SEPARATOR;
    }
  }

  private static List<ExpandedPiece> scanSource(
      PreprocessedSource src,
      SourcePosition includedFrom,
      boolean initialInIdDivision,
      boolean initialInIdCommentEntry) {
    List<TextToken> raw = scanText(src.text(), src, initialInIdDivision, initialInIdCommentEntry);
    List<ExpandedPiece> pieces = new ArrayList<>(raw.size());
    for (TextToken tok : raw) {
      pieces.add(
          new SlicePiece(
              src,
              tok.start(),
              tok.end(),
              includedFrom,
              tok.kind(),
              tok.text(),
              tok.inIdDivision(),
              tok.inIdCommentEntry()));
    }
    return pieces;
  }

  private static List<TextToken> scanString(String text) {
    return scanText(text, null, false, false);
  }

  private static boolean isIdMetadataParagraphWord(String upper) {
    return upper.equals("AUTHOR")
        || upper.equals("INSTALLATION")
        || upper.equals("DATE-WRITTEN")
        || upper.equals("DATE-COMPILED")
        || upper.equals("SECURITY")
        || upper.equals("REMARKS");
  }

  private static boolean isAtLineStartOffset(String text, int offset) {
    for (int j = offset - 1; j >= 0; j--) {
      char c = text.charAt(j);
      if (c == '\n' || c == '\r') {
        return true;
      }
      if (c != ' ' && c != '\t') {
        return false;
      }
    }
    return true;
  }

  private static boolean hasHorizontalPeriodAfterOffset(String text, int idx) {
    int len = text.length();
    int j = idx;
    while (j < len && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) {
      j++;
    }
    return j < len && text.charAt(j) == '.' && !isAsciiDigitAt(text, j + 1);
  }

  private static boolean hasFreeEndProgramPeriodAfterOffset(String text, int idx) {
    int len = text.length();
    int scan = idx;
    while (scan < len && (text.charAt(scan) == ' ' || text.charAt(scan) == '\t')) {
      scan++;
    }
    if (scan == idx || scan >= len) {
      return false;
    }
    char ch = text.charAt(scan);
    if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) {
      while (scan < len) {
        char c = text.charAt(scan);
        if ((c >= 'A' && c <= 'Z')
            || (c >= 'a' && c <= 'z')
            || (c >= '0' && c <= '9')
            || c == '-') {
          scan++;
        } else {
          break;
        }
      }
      if (text.charAt(scan - 1) == '-') {
        return false;
      }
    } else if (ch == '"' || ch == '\'') {
      char quote = ch;
      scan++;
      boolean closed = false;
      while (scan < len) {
        char c = text.charAt(scan);
        if (c == '\n' || c == '\r') {
          return false;
        }
        scan++;
        if (c == quote) {
          if (scan < len && text.charAt(scan) == quote) {
            scan++;
          } else {
            closed = true;
            break;
          }
        }
      }
      if (!closed) {
        return false;
      }
    } else {
      return false;
    }
    return hasHorizontalPeriodAfterOffset(text, scan);
  }

  private static List<TextToken> scanText(
      String text,
      PreprocessedSource src,
      boolean initialInIdDivision,
      boolean initialInIdCommentEntry) {
    int len = text.length();
    List<TextToken> tokens = new ArrayList<>();
    int i = 0;
    int parenDepth = 0;
    boolean inIdDivision = src != null && initialInIdDivision;
    boolean inIdCommentEntry = src != null && initialInIdCommentEntry;
    boolean idDirectiveUntilPeriod = false;
    String prevWordUpper = null;
    int prevWordStart = -1;
    while (i < len) {
      char ch = text.charAt(i);
      if (isWhitespaceChar(ch)) {
        int start = i;
        while (i < len && isWhitespaceChar(text.charAt(i))) {
          i++;
        }
        tokens.add(new TextToken(TextTokenKind.WHITESPACE, start, i, text.substring(start, i)));
      } else if (ch == '"' || ch == '\'') {
        if (inIdCommentEntry && !idDirectiveUntilPeriod) {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)));
          i++;
        } else {
          int start = i;
          char quote = ch;
          i++;
          while (i < len) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
              break;
            }
            i++;
            if (c == quote) {
              if (i < len && text.charAt(i) == quote) {
                i++;
              } else {
                break;
              }
            }
          }
          tokens.add(
              new TextToken(TextTokenKind.STRING_LITERAL, start, i, text.substring(start, i)));
        }
        prevWordUpper = null;
        prevWordStart = -1;
      } else if ((ch == ',' || ch == ';') && isSeparatorEnd(text, i + 1)) {
        tokens.add(new TextToken(TextTokenKind.SEPARATOR, i, i + 1, text.substring(i, i + 1)));
        i++;
      } else if (isAfterPicKeyword(tokens) && !(ch == '=' && countEquals(text, i) >= 2)) {
        // ISO COBOL-85 §12.4: a PICTURE character-string after PIC/PICTURE [IS] is a single
        // text-word (e.g. X(10), Z(3).ZZ, .ZZ, ---.--, X(:LEN:)), stripping a trailing sentence
        // '.'.
        int start = i;
        while (i < len) {
          char c = text.charAt(i);
          if (isWhitespaceChar(c)) {
            break;
          }
          if ((c == ',' || c == ';') && isSeparatorEnd(text, i + 1)) {
            break;
          }
          if (c == '=' && countEquals(text, i) >= 2) {
            break;
          }
          i++;
        }
        if (i > start && text.charAt(i - 1) == '.') {
          i--;
        }
        if (i > start) {
          tokens.add(new TextToken(TextTokenKind.WORD, start, i, text.substring(start, i)));
        } else {
          parenDepth = 0;
          tokens.add(new TextToken(TextTokenKind.PERIOD, start, start + 1, "."));
          i = start + 1;
        }
        prevWordUpper = null;
        prevWordStart = -1;
      } else if (ch == '.' && isPeriodAt(text, i, tokens)) {
        parenDepth = 0;
        tokens.add(new TextToken(TextTokenKind.PERIOD, i, i + 1, "."));
        i++;
        idDirectiveUntilPeriod = false;
        prevWordUpper = null;
        prevWordStart = -1;
      } else if ((ch == '<' || ch == '>') && i + 1 < len && text.charAt(i + 1) == '=') {
        // Emit '<='/'>=' only for an isolated '='; leave >=2 '='s separate for contextual ==.
        if (countEquals(text, i + 1) == 1) {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 2, text.substring(i, i + 2)));
          i += 2;
        } else {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)));
          i++;
        }
        prevWordUpper = null;
        prevWordStart = -1;
      } else if (ch == '*' && i + 1 < len && text.charAt(i + 1) == '*') {
        tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 2, "**"));
        i += 2;
        prevWordUpper = null;
        prevWordStart = -1;
      } else if (ch == ':') {
        boolean isRefModColon =
            parenDepth > 0
                && hasRefModStartBeforeColon(tokens)
                && isRefModColonInsideParens(text, i);
        int tagEnd = isRefModColon ? -1 : matchColonTagEnd(text, i);
        if (tagEnd > i) {
          int start = i;
          i = continueWordScan(text, tagEnd, parenDepth > 0, false);
          tokens.add(new TextToken(TextTokenKind.WORD, start, i, text.substring(start, i)));
        } else {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, ":"));
          i++;
        }
        prevWordUpper = null;
        prevWordStart = -1;
      } else if (ch == '-' || isSinglePunctChar(ch)) {
        if (ch == '(') {
          parenDepth++;
        } else if (ch == ')' && parenDepth > 0) {
          parenDepth--;
        }
        tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)));
        i++;
        prevWordUpper = null;
        prevWordStart = -1;
      } else {
        int start = i;
        boolean allowDecimal;
        if (ch == '.') {
          i++;
          allowDecimal = false;
        } else {
          allowDecimal = (ch >= '0' && ch <= '9');
        }
        i = continueWordScan(text, i, parenDepth > 0, allowDecimal);
        String word = text.substring(start, i);
        tokens.add(
            new TextToken(TextTokenKind.WORD, start, i, word, inIdDivision, inIdCommentEntry));
        if (src != null) {
          String upper = word.toUpperCase(Locale.ROOT);
          if (upper.equals("DIVISION") && prevWordUpper != null) {
            boolean isDivBoundary =
                prevWordStart >= 0
                    && (src.isFreeFormatAt(prevWordStart)
                        ? hasHorizontalPeriodAfterOffset(text, i)
                        : (isAtLineStartOffset(text, prevWordStart)
                            && src.columnAt(prevWordStart) >= SourcePreprocessor.AREA_A_START
                            && src.columnAt(prevWordStart) <= SourcePreprocessor.AREA_A_END));
            if (prevWordUpper.equals("IDENTIFICATION") || prevWordUpper.equals("ID")) {
              if (!inIdCommentEntry || isDivBoundary) {
                inIdDivision = true;
                inIdCommentEntry = false;
                idDirectiveUntilPeriod = false;
              }
            } else if (prevWordUpper.equals("ENVIRONMENT")
                || prevWordUpper.equals("DATA")
                || prevWordUpper.equals("PROCEDURE")) {
              if (isDivBoundary) {
                inIdDivision = false;
                inIdCommentEntry = false;
                idDirectiveUntilPeriod = false;
              }
            }
          } else if (upper.equals("PROGRAM") && "END".equals(prevWordUpper)) {
            boolean isEndProgBoundary =
                !inIdCommentEntry
                    || (prevWordStart >= 0
                        && (src.isFreeFormatAt(prevWordStart)
                            ? hasFreeEndProgramPeriodAfterOffset(text, i)
                            : (isAtLineStartOffset(text, prevWordStart)
                                && src.columnAt(prevWordStart) >= SourcePreprocessor.AREA_A_START
                                && src.columnAt(prevWordStart) <= SourcePreprocessor.AREA_A_END)));
            if (isEndProgBoundary) {
              inIdDivision = false;
              inIdCommentEntry = false;
              idDirectiveUntilPeriod = false;
            }
          } else if (inIdDivision) {
            if (upper.equals("COPY") || upper.equals("REPLACE")) {
              idDirectiveUntilPeriod = true;
            } else if (upper.equals("PROGRAM-ID")
                && inIdCommentEntry
                && (src.isFreeFormatAt(start)
                    ? hasHorizontalPeriodAfterOffset(text, i)
                    : (isAtLineStartOffset(text, start)
                        && src.columnAt(start) >= SourcePreprocessor.AREA_A_START
                        && src.columnAt(start) <= SourcePreprocessor.AREA_A_END))) {
              inIdCommentEntry = false;
            } else if (!idDirectiveUntilPeriod
                && isIdMetadataParagraphWord(upper)
                && isAtLineStartOffset(text, start)
                && hasHorizontalPeriodAfterOffset(text, i)
                && (src.isFreeFormatAt(start)
                    || (src.columnAt(start) >= SourcePreprocessor.AREA_A_START
                        && src.columnAt(start) <= SourcePreprocessor.AREA_A_END))) {
              inIdCommentEntry = true;
            }
          }
          prevWordUpper = upper;
          prevWordStart = start;
        }
      }
    }
    return tokens;
  }

  private static boolean hasRefModStartBeforeColon(List<TextToken> tokens) {
    for (int k = tokens.size() - 1; k >= 0; k--) {
      TextToken prev = tokens.get(k);
      if (prev.kind() == TextTokenKind.WHITESPACE) {
        continue;
      }
      return prev.kind() == TextTokenKind.WORD
          || (prev.kind() == TextTokenKind.PUNCT && prev.text().equals(")"));
    }
    return false;
  }

  private static boolean isAfterPicKeyword(List<TextToken> tokens) {
    for (int k = tokens.size() - 1; k >= 0; k--) {
      TextToken prev = tokens.get(k);
      if (prev.isTrivia()) {
        continue;
      }
      if (prev.kind() != TextTokenKind.WORD) {
        return false;
      }
      String upper = prev.text().toUpperCase(Locale.ROOT);
      if (upper.equals("PIC") || upper.equals("PICTURE")) {
        return true;
      }
      if (upper.equals("IS")) {
        for (int j = k - 1; j >= 0; j--) {
          TextToken beforeIs = tokens.get(j);
          if (beforeIs.isTrivia()) {
            continue;
          }
          return beforeIs.kind() == TextTokenKind.WORD
              && (beforeIs.text().equalsIgnoreCase("PIC")
                  || beforeIs.text().equalsIgnoreCase("PICTURE"));
        }
      }
      return false;
    }
    return false;
  }

  private static int continueWordScan(
      String text, int i, boolean insideParens, boolean allowDecimal) {
    int len = text.length();
    while (i < len) {
      char c = text.charAt(i);
      if (isWhitespaceChar(c) || c == '"' || c == '\'') {
        break;
      }
      if ((c == ',' || c == ';') && isSeparatorEnd(text, i + 1)) {
        break;
      }
      if (c == '.') {
        if (allowDecimal && isAsciiDigitAt(text, i + 1)) {
          allowDecimal = false;
          i++;
          continue;
        }
        break;
      }
      if (allowDecimal && (c < '0' || c > '9')) {
        allowDecimal = false;
      }
      if (isSinglePunctChar(c)) {
        break;
      }
      if (c == ':') {
        if (insideParens && isRefModColonInsideParens(text, i)) {
          break;
        }
        int tagEnd = matchColonTagEnd(text, i);
        if (tagEnd > i) {
          i = tagEnd;
          continue;
        }
        break;
      }
      i++;
    }
    return i;
  }

  private static boolean isRefModColonInsideParens(String text, int colonIdx) {
    if (colonIdx > 0) {
      char prevChar = text.charAt(colonIdx - 1);
      if (prevChar == '-' || prevChar == '_') {
        return false;
      }
    }
    int segStart = findContiguousSegmentStart(text, colonIdx);
    int segEnd = findContiguousSegmentEnd(text, colonIdx);
    return findRefModColonInSegment(text, segStart, segEnd) == colonIdx;
  }

  private static int findRefModColonInSegment(String text, int segStart, int segEnd) {
    int colons = 0;
    int firstColon = -1;
    for (int j = segStart; j < segEnd; j++) {
      if (text.charAt(j) == ':') {
        if (firstColon < 0) {
          firstColon = j;
        }
        colons++;
      }
    }
    if ((colons & 1) == 0) {
      return -1;
    }
    if (firstColon > segStart
        && isAllAsciiDigits(text.substring(segStart, firstColon))
        && allColonsFormValidTags(text, firstColon + 1, segEnd)) {
      return firstColon;
    }
    int p = segStart;
    while (p < segEnd) {
      if (text.charAt(p) == ':') {
        int tagEnd = matchValidColonTagEnd(text, p, segEnd);
        if (tagEnd > p) {
          p = tagEnd;
          continue;
        }
        return p;
      }
      p++;
    }
    return -1;
  }

  private static boolean allColonsFormValidTags(String text, int start, int end) {
    int p = start;
    while (p < end) {
      if (text.charAt(p) == ':') {
        int tagEnd = matchValidColonTagEnd(text, p, end);
        if (tagEnd <= p) {
          return false;
        }
        p = tagEnd;
        continue;
      }
      p++;
    }
    return true;
  }

  private static int matchValidColonTagEnd(String text, int colonIdx, int limit) {
    int tagEnd = matchColonTagEnd(text, colonIdx);
    if (tagEnd <= colonIdx || tagEnd > limit) {
      return -1;
    }
    char firstBody = text.charAt(colonIdx + 1);
    char lastBody = text.charAt(tagEnd - 2);
    if (firstBody == '-' || firstBody == '_' || lastBody == '-' || lastBody == '_') {
      return -1;
    }
    return tagEnd;
  }

  private static int findContiguousSegmentStart(String text, int idx) {
    int j = idx - 1;
    while (j >= 0) {
      char c = text.charAt(j);
      if (isWhitespaceChar(c) || c == '"' || c == '\'') {
        break;
      }
      if ((c == ',' || c == ';') && isSeparatorEnd(text, j + 1)) {
        break;
      }
      if (c == '.'
          && (!isAsciiDigitAt(text, j + 1)
              || (j > 0
                  && !isAsciiDigitAt(text, j - 1)
                  && !isWhitespaceChar(text.charAt(j - 1))
                  && !isSinglePunctChar(text.charAt(j - 1))))) {
        break;
      }
      if (isSinglePunctChar(c)) {
        break;
      }
      j--;
    }
    return j + 1;
  }

  private static int findContiguousSegmentEnd(String text, int start) {
    int len = text.length();
    int j = start;
    while (j < len) {
      char c = text.charAt(j);
      if (isWhitespaceChar(c) || c == '"' || c == '\'') {
        break;
      }
      if ((c == ',' || c == ';') && isSeparatorEnd(text, j + 1)) {
        break;
      }
      if (c == '.' && !isAsciiDigitAt(text, j + 1)) {
        break;
      }
      if (isSinglePunctChar(c)) {
        break;
      }
      j++;
    }
    return j;
  }

  private static boolean isPeriodAt(String text, int index, List<TextToken> tokens) {
    if (!isAsciiDigitAt(text, index + 1)) {
      return true;
    }
    if (tokens.isEmpty()) {
      return false;
    }
    TextToken prev = tokens.getLast();
    return prev.end() == index
        && prev.kind() == TextTokenKind.WORD
        && !isAllAsciiDigits(prev.text());
  }

  private static boolean isAllAsciiDigits(String text) {
    if (text.isEmpty()) {
      return false;
    }
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  private static int countEquals(String text, int index) {
    int count = 0;
    int len = text.length();
    while (index + count < len && text.charAt(index + count) == '=') {
      count++;
    }
    return count;
  }

  private static int matchColonTagEnd(String text, int colonIdx) {
    int len = text.length();
    if (colonIdx < 0 || colonIdx >= len || text.charAt(colonIdx) != ':') {
      return -1;
    }
    int j = colonIdx + 1;
    while (j < len) {
      char c = text.charAt(j);
      if (c == ':') {
        return j > colonIdx + 1 ? j + 1 : -1;
      }
      if (!isColonTagBodyChar(c)) {
        return -1;
      }
      j++;
    }
    return -1;
  }

  private static boolean isColonTagBodyChar(char c) {
    return (c >= 'A' && c <= 'Z')
        || (c >= 'a' && c <= 'z')
        || (c >= '0' && c <= '9')
        || c == '-'
        || c == '_';
  }

  private static boolean isWhitespaceChar(char ch) {
    return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
  }

  private static boolean isSeparatorEnd(String text, int nextIndex) {
    if (nextIndex >= text.length() || isWhitespaceChar(text.charAt(nextIndex))) {
      return true;
    }
    return text.charAt(nextIndex) == '=' && countEquals(text, nextIndex) >= 2;
  }

  private static boolean isAsciiDigitAt(String text, int index) {
    if (index >= text.length()) {
      return false;
    }
    char c = text.charAt(index);
    return c >= '0' && c <= '9';
  }

  private static boolean isSinglePunctChar(char ch) {
    return ch == '(' || ch == ')' || ch == '=' || ch == '<' || ch == '>' || ch == '+' || ch == '*'
        || ch == '/' || ch == '&';
  }

  // -------------------------------------------------------------------------
  // Expanded piece model & replacement rule structures
  // -------------------------------------------------------------------------

  private sealed interface ExpandedPiece permits SlicePiece, SynthPiece {
    TextTokenKind kind();

    String text();

    SourcePosition startPosition();

    boolean startFreeFormat();

    default boolean inIdDivision() {
      return false;
    }

    default boolean inIdCommentEntry() {
      return false;
    }

    default boolean isTrivia() {
      return kind() == TextTokenKind.WHITESPACE || kind() == TextTokenKind.SEPARATOR;
    }
  }

  private record SlicePiece(
      PreprocessedSource source,
      int startOffset,
      int endOffset,
      SourcePosition includedFrom,
      TextTokenKind kind,
      String text,
      boolean inIdDivision,
      boolean inIdCommentEntry)
      implements ExpandedPiece {
    @Override
    public SourcePosition startPosition() {
      return source.positionAt(startOffset).withIncludedFrom(includedFrom);
    }

    @Override
    public boolean startFreeFormat() {
      return source.isFreeFormatAt(startOffset);
    }
  }

  private record SynthPiece(
      String text, SourcePosition anchorPos, boolean freeFormat, TextTokenKind kind)
      implements ExpandedPiece {
    @Override
    public SourcePosition startPosition() {
      return anchorPos;
    }

    @Override
    public boolean startFreeFormat() {
      return freeFormat;
    }
  }

  private record StackFrame(String canonicalKey, String sourceName) {}

  private enum MatchMode {
    EXACT,
    LEADING,
    TRAILING
  }

  private record MatchToken(
      TextTokenKind kind, String text, boolean requireAdjacent, boolean contiguousWithPrevious) {
    MatchToken(TextTokenKind kind, String text) {
      this(kind, text, false, false);
    }

    MatchToken(TextTokenKind kind, String text, boolean requireAdjacent) {
      this(kind, text, requireAdjacent, false);
    }
  }

  private static boolean isSignPunct(TextTokenKind kind, String text) {
    return kind == TextTokenKind.PUNCT && (text.equals("-") || text.equals("+"));
  }

  private static boolean isValueEndingToken(TextTokenKind kind, String text) {
    return kind == TextTokenKind.WORD
        || kind == TextTokenKind.STRING_LITERAL
        || (kind == TextTokenKind.PUNCT && text.equals(")"));
  }

  private record ReplaceRule(
      MatchMode mode,
      boolean pseudoText,
      List<MatchToken> oldTokens,
      String newRawText,
      String partialWord,
      Integer firstTokenFixedCol,
      boolean freeFormat) {}

  // -------------------------------------------------------------------------
  // Pass 1: Recursive COPY expansion (over ExpandedPiece list)
  // -------------------------------------------------------------------------

  private static List<ExpandedPiece> expandCopies(
      PreprocessedSource currentSource,
      List<ExpandedPiece> pieces,
      CopybookResolver.IncludeContext currentContext,
      SourcePosition currentIncludedFrom,
      Deque<StackFrame> activeStack,
      CopybookResolver resolver,
      DiagnosticBag diagnostics,
      Consumer<Path> consumedCopybookListener) {
    SourcePosition eofPos = currentSource.eofPosition().withIncludedFrom(currentIncludedFrom);
    List<ExpandedPiece> out = new ArrayList<>(pieces.size());
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece piece = pieces.get(i);
      // Skip REPLACE ... . directives untouched so COPY inside pseudo-text is never expanded.
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("REPLACE")) {
        int next = skipReplaceDirectivePieces(pieces, i);
        for (int k = i; k < next; k++) {
          out.add(pieces.get(k));
        }
        i = next;
        continue;
      }
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("COPY")) {
        SourcePosition copySitePos = piece.startPosition();
        SourceFormat activeFormat =
            piece.startFreeFormat() ? SourceFormat.FREE : SourceFormat.FIXED;

        CopyParseResult parsed = parseCopyStatement(pieces, i, eofPos, diagnostics);
        i = parsed.nextIndex();
        if (!parsed.valid()) {
          continue;
        }

        CopybookResolver.ResolvedWithContext resolvedWithCtx =
            resolver.resolveWithContext(
                parsed.copybookName(), parsed.libraryName(), currentContext);
        CopybookResolver.ResolveResult res = resolvedWithCtx.result();
        if (res instanceof CopybookResolver.NotFound nf) {
          String libSuffix =
              nf.libraryName() != null ? " in library '" + nf.libraryName() + "'" : "";
          diagnostics.error(
              copySitePos, "Copybook '" + nf.copybookName() + "'" + libSuffix + " not found");
          continue;
        }
        if (res instanceof CopybookResolver.ReadError re) {
          diagnostics.error(
              copySitePos, "Failed to read copybook '" + re.path() + "': " + re.reason());
          continue;
        }

        CopybookResolver.ResolvedCopybook resolved = ((CopybookResolver.Found) res).copybook();
        if (consumedCopybookListener != null && resolvedWithCtx.resolvedFile() != null) {
          consumedCopybookListener.accept(resolvedWithCtx.resolvedFile());
        }
        if (isInActiveStack(activeStack, resolved.canonicalKey())) {
          diagnostics.error(
              copySitePos,
              "Circular COPY detected: " + formatCycleChain(activeStack, resolved.sourceName()));
          continue;
        }
        if (activeStack.size() >= MAX_INCLUDE_DEPTH) {
          diagnostics.error(
              copySitePos,
              "Maximum COPY include depth ("
                  + MAX_INCLUDE_DEPTH
                  + ") exceeded while including '"
                  + resolved.sourceName()
                  + "'");
          continue;
        }

        DiagnosticBag copyDiag = new DiagnosticBag();
        PreprocessedSource copyPreprocessed =
            SourcePreprocessor.preprocess(
                resolved.sourceName(), resolved.content(), activeFormat, copyDiag);
        for (Diagnostic d : copyDiag.all()) {
          diagnostics.add(
              new Diagnostic(
                  d.severity(), d.position().withIncludedFrom(copySitePos), d.message()));
        }

        List<ExpandedPiece> copyPieces =
            scanSource(
                copyPreprocessed, copySitePos, piece.inIdDivision(), piece.inIdCommentEntry());
        List<ExpandedPiece> childPieces;
        activeStack.addLast(new StackFrame(resolved.canonicalKey(), resolved.sourceName()));
        try {
          childPieces =
              expandCopies(
                  copyPreprocessed,
                  copyPieces,
                  resolvedWithCtx.childContext(),
                  copySitePos,
                  activeStack,
                  resolver,
                  diagnostics,
                  consumedCopybookListener);
        } finally {
          activeStack.removeLast();
        }

        childPieces = coalescePicMasks(childPieces);
        if (!parsed.rules().isEmpty()) {
          childPieces = applyRules(childPieces, parsed.rules());
          childPieces = coalescePicMasks(childPieces);
        }

        // Prevent gluing adjacent non-whitespace tokens across the COPY splice boundary.
        if (!childPieces.isEmpty()) {
          if (needsSpaceBetween(out, childPieces.get(0))) {
            out.add(
                new SynthPiece(
                    " ", copySitePos, activeFormat == SourceFormat.FREE, TextTokenKind.WHITESPACE));
          }
          out.addAll(childPieces);
        }
        if (i < pieces.size() && needsSpaceBetween(out, pieces.get(i))) {
          out.add(
              new SynthPiece(
                  " ", copySitePos, activeFormat == SourceFormat.FREE, TextTokenKind.WHITESPACE));
        }
      } else {
        out.add(piece);
        i++;
      }
    }
    return out;
  }

  private static boolean needsSpaceBetween(List<ExpandedPiece> out, ExpandedPiece next) {
    if (out.isEmpty()) {
      return false;
    }
    ExpandedPiece prev = out.get(out.size() - 1);
    if (prev.kind() == TextTokenKind.SEPARATOR) {
      return next.kind() != TextTokenKind.WHITESPACE;
    }
    if (next.isTrivia() || next.kind() == TextTokenKind.PERIOD) {
      return false;
    }
    return !prev.isTrivia();
  }

  private static boolean isInActiveStack(Deque<StackFrame> stack, String canonicalKey) {
    for (StackFrame frame : stack) {
      if (frame.canonicalKey().equals(canonicalKey)) {
        return true;
      }
    }
    return false;
  }

  private static String formatCycleChain(Deque<StackFrame> stack, String targetSourceName) {
    StringBuilder sb = new StringBuilder();
    for (StackFrame frame : stack) {
      if (!sb.isEmpty()) {
        sb.append(" -> ");
      }
      sb.append(frame.sourceName());
    }
    if (!sb.isEmpty()) {
      sb.append(" -> ");
    }
    sb.append(targetSourceName);
    return sb.toString();
  }

  // -------------------------------------------------------------------------
  // COPY statement parser (over ExpandedPiece list)
  // -------------------------------------------------------------------------

  private record CopyParseResult(
      boolean valid,
      String copybookName,
      String libraryName,
      List<ReplaceRule> rules,
      int nextIndex) {}

  private static CopyParseResult parseCopyStatement(
      List<ExpandedPiece> pieces, int copyIndex, SourcePosition eofPos, DiagnosticBag diagnostics) {
    SourcePosition copyPos = pieces.get(copyIndex).startPosition();
    int idx = skipTriviaPieces(pieces, copyIndex + 1);
    if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
      diagnostics.error(copyPos, "Expected copybook name after COPY");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
    }

    ExpandedPiece namePiece = pieces.get(idx);
    String copybookName;
    if (namePiece.kind() == TextTokenKind.STRING_LITERAL) {
      StringLitScan lit = consumeStringLiteralPieces(pieces, idx);
      copybookName = lit.unquoted();
      idx = skipTriviaPieces(pieces, lit.nextIndex());
    } else {
      copybookName = extractNameOrLiteral(namePiece);
      idx = skipTriviaPieces(pieces, idx + 1);
    }
    if (copybookName == null || copybookName.isBlank()) {
      diagnostics.error(
          namePiece.startPosition(), "Expected copybook name or string literal after COPY");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
    }

    String libraryName = null;
    if (idx < pieces.size()
        && pieces.get(idx).kind() == TextTokenKind.WORD
        && (pieces.get(idx).text().equalsIgnoreCase("OF")
            || pieces.get(idx).text().equalsIgnoreCase("IN"))) {
      ExpandedPiece ofPiece = pieces.get(idx);
      idx = skipTriviaPieces(pieces, idx + 1);
      if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
        diagnostics.error(ofPiece.startPosition(), "Expected library name after " + ofPiece.text());
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
      }
      ExpandedPiece libPiece = pieces.get(idx);
      if (libPiece.kind() == TextTokenKind.STRING_LITERAL) {
        StringLitScan libLit = consumeStringLiteralPieces(pieces, idx);
        libraryName = libLit.unquoted();
        idx = skipTriviaPieces(pieces, libLit.nextIndex());
      } else {
        libraryName = extractNameOrLiteral(libPiece);
        idx = skipTriviaPieces(pieces, idx + 1);
      }
      if (libraryName == null || libraryName.isBlank()) {
        diagnostics.error(
            libPiece.startPosition(),
            "Expected library name or string literal after " + ofPiece.text());
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
      }
    }

    if (idx < pieces.size()
        && pieces.get(idx).kind() == TextTokenKind.WORD
        && pieces.get(idx).text().equalsIgnoreCase("SUPPRESS")) {
      idx = skipTriviaPieces(pieces, idx + 1);
    }

    List<ReplaceRule> rules = new ArrayList<>();
    if (idx < pieces.size()
        && pieces.get(idx).kind() == TextTokenKind.WORD
        && pieces.get(idx).text().equalsIgnoreCase("REPLACING")) {
      ExpandedPiece repPiece = pieces.get(idx);
      idx = skipTriviaPieces(pieces, idx + 1);
      if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
        diagnostics.error(repPiece.startPosition(), "Expected replacement clause after REPLACING");
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
      }
      while (idx < pieces.size() && pieces.get(idx).kind() != TextTokenKind.PERIOD) {
        RuleParseResult rr = parseReplaceRule(pieces, idx, true, eofPos, diagnostics);
        if (!rr.valid()) {
          return new CopyParseResult(
              false, null, null, List.of(), recoverAfterPeriodPieces(pieces, rr.nextIndex()));
        }
        rules.add(rr.rule());
        idx = skipTriviaPieces(pieces, rr.nextIndex());
      }
    }

    if (idx >= pieces.size() || pieces.get(idx).kind() != TextTokenKind.PERIOD) {
      SourcePosition pos = idx < pieces.size() ? pieces.get(idx).startPosition() : copyPos;
      diagnostics.error(pos, "Expected '.' to terminate COPY statement");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodPieces(pieces, idx));
    }

    return new CopyParseResult(true, copybookName, libraryName, rules, idx + 1);
  }

  private record RuleParseResult(boolean valid, ReplaceRule rule, int nextIndex) {}

  private static boolean isDirectlyAdjacent(ExpandedPiece left, ExpandedPiece right) {
    if (left instanceof SlicePiece ls && right instanceof SlicePiece rs) {
      return ls.source() == rs.source()
          && Objects.equals(ls.includedFrom(), rs.includedFrom())
          && rs.startOffset() == ls.endOffset();
    }
    return !left.isTrivia() && !right.isTrivia();
  }

  private static boolean isAdjacentSignedNumber(List<ExpandedPiece> pieces, int idx) {
    if (idx + 1 >= pieces.size()) {
      return false;
    }
    ExpandedPiece signPiece = pieces.get(idx);
    ExpandedPiece nextPiece = pieces.get(idx + 1);
    return signPiece.kind() == TextTokenKind.PUNCT
        && (signPiece.text().equals("-") || signPiece.text().equals("+"))
        && nextPiece.kind() == TextTokenKind.WORD
        && isDirectlyAdjacent(signPiece, nextPiece)
        && isUnsignedNumericWord(nextPiece.text());
  }

  private static boolean isUnsignedNumericWord(String text) {
    if (text == null || text.isEmpty()) {
      return false;
    }
    int len = text.length();
    int i = 0;
    boolean sawDigit = false;
    while (i < len && text.charAt(i) >= '0' && text.charAt(i) <= '9') {
      sawDigit = true;
      i++;
    }
    if (i < len && text.charAt(i) == '.') {
      i++;
      while (i < len && text.charAt(i) >= '0' && text.charAt(i) <= '9') {
        sawDigit = true;
        i++;
      }
    }
    if (!sawDigit) {
      return false;
    }
    if (i < len && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
      i++;
      if (i < len && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
        i++;
      }
      boolean sawExpDigit = false;
      while (i < len && text.charAt(i) >= '0' && text.charAt(i) <= '9') {
        sawExpDigit = true;
        i++;
      }
      if (!sawExpDigit) {
        return false;
      }
    }
    return i == len;
  }

  private record OperandScanResult<T>(List<T> items, int nextIndex) {}

  private static OperandScanResult<MatchToken> scanNonPseudoIdentifierPieces(
      List<ExpandedPiece> pieces, int startIdx) {
    List<MatchToken> result = new ArrayList<>();
    ExpandedPiece base = pieces.get(startIdx);
    result.add(new MatchToken(base.kind(), base.text()));
    int idx = startIdx + 1;
    while (true) {
      int next = skipTriviaPieces(pieces, idx);
      if (next < pieces.size()
          && pieces.get(next).kind() == TextTokenKind.WORD
          && (pieces.get(next).text().equalsIgnoreCase("OF")
              || pieces.get(next).text().equalsIgnoreCase("IN"))) {
        int qualIdx = skipTriviaPieces(pieces, next + 1);
        if (qualIdx < pieces.size() && pieces.get(qualIdx).kind() == TextTokenKind.WORD) {
          result.add(new MatchToken(TextTokenKind.WORD, pieces.get(next).text()));
          result.add(new MatchToken(TextTokenKind.WORD, pieces.get(qualIdx).text()));
          idx = qualIdx + 1;
          continue;
        }
      }
      if (next < pieces.size()
          && pieces.get(next).kind() == TextTokenKind.PUNCT
          && pieces.get(next).text().equals("(")) {
        int depth = 1;
        result.add(new MatchToken(TextTokenKind.PUNCT, "("));
        int p = next + 1;
        boolean prevCanLeadSign = false;
        boolean prevWasValueEnding = false;
        boolean sawTriviaSincePrev = false;
        while (p < pieces.size() && depth > 0) {
          ExpandedPiece t = pieces.get(p);
          if (t.kind() == TextTokenKind.PERIOD) {
            break;
          }
          if (t.isTrivia()) {
            sawTriviaSincePrev = true;
            p++;
            continue;
          }
          if (t.kind() == TextTokenKind.PUNCT && t.text().equals("(")) {
            depth++;
          } else if (t.kind() == TextTokenKind.PUNCT && t.text().equals(")")) {
            depth--;
          }
          boolean requireAdjacent =
              !sawTriviaSincePrev && prevCanLeadSign && t.kind() == TextTokenKind.WORD;
          result.add(new MatchToken(t.kind(), t.text(), requireAdjacent));
          boolean canLeadSign =
              isSignPunct(t.kind(), t.text()) && (sawTriviaSincePrev || !prevWasValueEnding);
          prevCanLeadSign = canLeadSign;
          prevWasValueEnding = isValueEndingToken(t.kind(), t.text());
          sawTriviaSincePrev = false;
          p++;
        }
        idx = p;
        continue;
      }
      break;
    }
    return new OperandScanResult<>(result, idx);
  }

  private static boolean isSingleEq(TextTokenKind kind, String text) {
    return kind == TextTokenKind.PUNCT && text.equals("=");
  }

  private static String extractNameOrLiteral(ExpandedPiece piece) {
    if (piece.kind() == TextTokenKind.WORD) {
      return piece.text();
    }
    if (piece.kind() == TextTokenKind.STRING_LITERAL) {
      return unquoteLiteral(piece.text());
    }
    return null;
  }

  private record StringLitScan(String quoted, String unquoted, int nextIndex) {}

  private static StringLitScan consumeStringLiteralPieces(
      List<ExpandedPiece> pieces, int startIdx) {
    ExpandedPiece first = pieces.get(startIdx);
    String firstRaw = first.text();
    StringBuilder unquoted = new StringBuilder(unquoteLiteral(firstRaw));
    int next = startIdx + 1;
    boolean concatenated = false;
    while (true) {
      int ampIdx = skipTriviaPieces(pieces, next);
      if (ampIdx < pieces.size()
          && pieces.get(ampIdx).kind() == TextTokenKind.PUNCT
          && pieces.get(ampIdx).text().equals("&")
          && pieces.get(ampIdx).startFreeFormat()) {
        int rhsIdx = skipTriviaPieces(pieces, ampIdx + 1);
        if (rhsIdx < pieces.size() && pieces.get(rhsIdx).kind() == TextTokenKind.STRING_LITERAL) {
          unquoted.append(unquoteLiteral(pieces.get(rhsIdx).text()));
          next = rhsIdx + 1;
          concatenated = true;
          continue;
        }
      }
      break;
    }
    String combinedUnquoted = unquoted.toString();
    String quoted = concatenated ? quoteCobolString(combinedUnquoted) : firstRaw;
    return new StringLitScan(quoted, combinedUnquoted, next);
  }

  private static String quoteCobolString(String value) {
    return "\"" + value.replace("\"", "\"\"") + "\"";
  }

  private static List<ExpandedPiece> coalescePicMasks(List<ExpandedPiece> pieces) {
    List<ExpandedPiece> out = new ArrayList<>(pieces.size());
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece p = pieces.get(i);
      if (p.kind() == TextTokenKind.WORD && p.text().equalsIgnoreCase("REPLACE")) {
        int next = skipReplaceDirectivePieces(pieces, i);
        for (int k = i; k < next; k++) {
          out.add(pieces.get(k));
        }
        i = next;
        continue;
      }
      out.add(p);
      i++;
      if (p.kind() == TextTokenKind.WORD
          && (p.text().equalsIgnoreCase("PIC") || p.text().equalsIgnoreCase("PICTURE"))) {
        int afterPic = skipTriviaPieces(pieces, i);
        if (afterPic < pieces.size()
            && pieces.get(afterPic).kind() == TextTokenKind.WORD
            && pieces.get(afterPic).text().equalsIgnoreCase("IS")) {
          for (int k = i; k <= afterPic; k++) {
            out.add(pieces.get(k));
          }
          i = afterPic + 1;
        }
        int mStart = skipTriviaPieces(pieces, i);
        for (int k = i; k < mStart; k++) {
          out.add(pieces.get(k));
        }
        i = mStart;
        if (mStart >= pieces.size() || isPseudoDelimStartPieces(pieces, mStart)) {
          continue;
        }
        int mEnd = mStart;
        while (mEnd < pieces.size()) {
          ExpandedPiece mp = pieces.get(mEnd);
          if (mp.isTrivia() || isPseudoDelimStartPieces(pieces, mEnd)) {
            break;
          }
          mEnd++;
        }
        if (mEnd > mStart && pieces.get(mEnd - 1).kind() == TextTokenKind.PERIOD) {
          mEnd--;
        }
        if (mEnd > mStart + 1
            || (mEnd == mStart + 1 && pieces.get(mStart).kind() != TextTokenKind.WORD)) {
          StringBuilder sb = new StringBuilder();
          for (int k = mStart; k < mEnd; k++) {
            sb.append(pieces.get(k).text());
          }
          ExpandedPiece firstMask = pieces.get(mStart);
          out.add(
              new SynthPiece(
                  sb.toString(),
                  firstMask.startPosition(),
                  firstMask.startFreeFormat(),
                  TextTokenKind.WORD));
          i = mEnd;
        }
      }
    }
    return out;
  }

  private static String unquoteLiteral(String raw) {
    if (raw.length() < 2) {
      return raw;
    }
    char quote = raw.charAt(0);
    if ((quote != '"' && quote != '\'') || raw.charAt(raw.length() - 1) != quote) {
      return raw;
    }
    String inner = raw.substring(1, raw.length() - 1);
    String doubled = String.valueOf(quote) + quote;
    return inner.replace(doubled, String.valueOf(quote));
  }

  // -------------------------------------------------------------------------
  // Pass 2: Linear standalone REPLACE / REPLACE ALSO / REPLACE [LAST] OFF
  // -------------------------------------------------------------------------

  private static List<ExpandedPiece> applyStandaloneReplace(
      List<ExpandedPiece> pieces, SourcePosition eofPos, DiagnosticBag diagnostics) {
    Deque<List<ReplaceRule>> replaceStack = new ArrayDeque<>();
    ReplacementStreamState state = new ReplacementStreamState(pieces.size());
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece piece = pieces.get(i);
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("REPLACE")) {
        i = parseAndApplyReplaceDirective(pieces, i, replaceStack, eofPos, diagnostics);
        state.markDirectiveStripped();
        continue;
      }
      if (piece.isTrivia()) {
        state.appendTrivia(piece);
        i++;
        continue;
      }
      if (replaceStack.isEmpty()) {
        state.appendPassthrough(piece);
        i++;
        continue;
      }
      List<ReplaceRule> activeRules = flattenReplaceStack(replaceStack);
      i = state.applyNext(pieces, i, activeRules);
    }
    return state.out;
  }

  private static List<ReplaceRule> flattenReplaceStack(Deque<List<ReplaceRule>> stack) {
    if (stack.size() == 1) {
      return stack.peekFirst();
    }
    List<ReplaceRule> merged = new ArrayList<>();
    for (List<ReplaceRule> frame : stack) {
      merged.addAll(frame);
    }
    return merged;
  }

  private static int parseAndApplyReplaceDirective(
      List<ExpandedPiece> pieces,
      int replaceIdx,
      Deque<List<ReplaceRule>> replaceStack,
      SourcePosition eofPos,
      DiagnosticBag diagnostics) {
    SourcePosition repPos = pieces.get(replaceIdx).startPosition();
    int idx = skipTriviaPieces(pieces, replaceIdx + 1);
    if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
      diagnostics.error(repPos, "Expected replacement clause or OFF after REPLACE");
      return recoverAfterPeriodPieces(pieces, idx);
    }

    // REPLACE OFF .
    if (pieces.get(idx).kind() == TextTokenKind.WORD
        && pieces.get(idx).text().equalsIgnoreCase("OFF")) {
      int dotIdx = skipTriviaPieces(pieces, idx + 1);
      if (dotIdx >= pieces.size() || pieces.get(dotIdx).kind() != TextTokenKind.PERIOD) {
        diagnostics.error(pieces.get(idx).startPosition(), "Expected '.' after REPLACE OFF");
        return recoverAfterPeriodPieces(pieces, dotIdx);
      }
      replaceStack.clear();
      return dotIdx + 1;
    }

    // REPLACE LAST OFF .
    if (pieces.get(idx).kind() == TextTokenKind.WORD
        && pieces.get(idx).text().equalsIgnoreCase("LAST")) {
      int offIdx = skipTriviaPieces(pieces, idx + 1);
      if (offIdx < pieces.size()
          && pieces.get(offIdx).kind() == TextTokenKind.WORD
          && pieces.get(offIdx).text().equalsIgnoreCase("OFF")) {
        int dotIdx = skipTriviaPieces(pieces, offIdx + 1);
        if (dotIdx >= pieces.size() || pieces.get(dotIdx).kind() != TextTokenKind.PERIOD) {
          diagnostics.error(
              pieces.get(offIdx).startPosition(), "Expected '.' after REPLACE LAST OFF");
          return recoverAfterPeriodPieces(pieces, dotIdx);
        }
        if (!replaceStack.isEmpty()) {
          replaceStack.removeFirst();
        }
        return dotIdx + 1;
      }
      diagnostics.error(pieces.get(idx).startPosition(), "Expected OFF after REPLACE LAST");
      return recoverAfterPeriodPieces(pieces, offIdx);
    }

    // REPLACE [ALSO] <rule>+ .
    boolean also = false;
    if (pieces.get(idx).kind() == TextTokenKind.WORD
        && pieces.get(idx).text().equalsIgnoreCase("ALSO")) {
      also = true;
      idx = skipTriviaPieces(pieces, idx + 1);
    }

    if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
      diagnostics.error(repPos, "Expected replacement clause in REPLACE statement");
      return recoverAfterPeriodPieces(pieces, idx);
    }

    List<ReplaceRule> rules = new ArrayList<>();
    while (idx < pieces.size() && pieces.get(idx).kind() != TextTokenKind.PERIOD) {
      RuleParseResult rr = parseReplaceRule(pieces, idx, false, eofPos, diagnostics);
      if (!rr.valid()) {
        return recoverAfterPeriodPieces(pieces, rr.nextIndex());
      }
      rules.add(rr.rule());
      idx = skipTriviaPieces(pieces, rr.nextIndex());
    }

    if (idx >= pieces.size() || pieces.get(idx).kind() != TextTokenKind.PERIOD) {
      diagnostics.error(repPos, "Expected '.' to terminate REPLACE statement");
      return recoverAfterPeriodPieces(pieces, idx);
    }

    if (!also) {
      replaceStack.clear();
    }
    // Push onto front so newer REPLACE ALSO frames take precedence over earlier ones.
    replaceStack.addFirst(rules);
    return idx + 1;
  }

  private static RuleParseResult parseReplaceRule(
      List<ExpandedPiece> pieces,
      int startIdx,
      boolean allowNonPseudo,
      SourcePosition eofPos,
      DiagnosticBag diagnostics) {
    int idx = skipTriviaPieces(pieces, startIdx);
    MatchMode mode = MatchMode.EXACT;
    if (idx < pieces.size() && pieces.get(idx).kind() == TextTokenKind.WORD) {
      if (pieces.get(idx).text().equalsIgnoreCase("LEADING")) {
        mode = MatchMode.LEADING;
        idx = skipTriviaPieces(pieces, idx + 1);
      } else if (pieces.get(idx).text().equalsIgnoreCase("TRAILING")) {
        mode = MatchMode.TRAILING;
        idx = skipTriviaPieces(pieces, idx + 1);
      }
    }

    if (idx >= pieces.size() || pieces.get(idx).kind() == TextTokenKind.PERIOD) {
      SourcePosition pos =
          startIdx < pieces.size()
              ? pieces.get(startIdx).startPosition()
              : (!pieces.isEmpty() ? pieces.get(pieces.size() - 1).startPosition() : eofPos);
      diagnostics.error(
          pos,
          allowNonPseudo
              ? "Expected replacement pattern"
              : "Expected replacement pattern in REPLACE statement");
      return new RuleParseResult(false, null, idx);
    }

    boolean pseudoText = false;
    String partialWord = null;
    List<MatchToken> oldTokens;
    ExpandedPiece firstOld = pieces.get(idx);
    if (isPseudoDelimStartPieces(pieces, idx)) {
      pseudoText = true;
      int closeOld = findClosingPseudoPieces(pieces, idx + 2);
      if (closeOld < 0) {
        diagnostics.error(firstOld.startPosition(), "Unterminated pseudo-text delimiter '=='");
        return new RuleParseResult(false, null, pieces.size());
      }
      oldTokens = extractMatchTokensFromPieces(pieces, idx + 2, closeOld);
      if (oldTokens.isEmpty()) {
        diagnostics.error(
            firstOld.startPosition(),
            allowNonPseudo
                ? "Replacement source pseudo-text must not be empty"
                : "REPLACE source pseudo-text must not be empty");
        return new RuleParseResult(false, null, closeOld + 2);
      }
      boolean hasInternalTrivia = containsInternalTriviaPieces(pieces, idx + 2, closeOld);
      partialWord = extractContiguousPseudoWord(oldTokens, hasInternalTrivia);
      if (mode != MatchMode.EXACT) {
        if (partialWord == null) {
          diagnostics.error(
              firstOld.startPosition(), mode + " requires a single text-word inside pseudo-text");
          return new RuleParseResult(false, null, closeOld + 2);
        }
        oldTokens = List.of(new MatchToken(TextTokenKind.WORD, partialWord));
      }
      idx = skipTriviaPieces(pieces, closeOld + 2);
    } else if (!allowNonPseudo) {
      diagnostics.error(
          firstOld.startPosition(), "REPLACE statement requires '==pseudo-text==' operands");
      return new RuleParseResult(false, null, idx);
    } else if (mode != MatchMode.EXACT) {
      diagnostics.error(firstOld.startPosition(), mode + " requires a '==pseudo-text==' operand");
      return new RuleParseResult(false, null, idx);
    } else if (firstOld.kind() == TextTokenKind.STRING_LITERAL) {
      StringLitScan oldLit = consumeStringLiteralPieces(pieces, idx);
      oldTokens = List.of(new MatchToken(TextTokenKind.STRING_LITERAL, oldLit.quoted()));
      idx = skipTriviaPieces(pieces, oldLit.nextIndex());
    } else if (firstOld.kind() == TextTokenKind.WORD) {
      OperandScanResult<MatchToken> op = scanNonPseudoIdentifierPieces(pieces, idx);
      oldTokens = op.items();
      idx = skipTriviaPieces(pieces, op.nextIndex());
    } else if (isAdjacentSignedNumber(pieces, idx)) {
      oldTokens =
          List.of(
              new MatchToken(TextTokenKind.PUNCT, firstOld.text(), false),
              new MatchToken(TextTokenKind.WORD, pieces.get(idx + 1).text(), true));
      idx = skipTriviaPieces(pieces, idx + 2);
    } else {
      diagnostics.error(
          firstOld.startPosition(),
          "Unexpected token '" + firstOld.text() + "' in REPLACING operand");
      return new RuleParseResult(false, null, idx);
    }

    if (idx >= pieces.size()
        || pieces.get(idx).kind() != TextTokenKind.WORD
        || !pieces.get(idx).text().equalsIgnoreCase("BY")) {
      SourcePosition pos =
          idx < pieces.size() ? pieces.get(idx).startPosition() : firstOld.startPosition();
      diagnostics.error(
          pos,
          allowNonPseudo
              ? "Expected 'BY' in replacement clause"
              : "Expected 'BY' in REPLACE statement");
      return new RuleParseResult(false, null, idx);
    }
    ExpandedPiece byPiece = pieces.get(idx);
    idx = skipTriviaPieces(pieces, idx + 1);

    if (idx >= pieces.size()
        || (allowNonPseudo && pieces.get(idx).kind() == TextTokenKind.PERIOD)) {
      diagnostics.error(
          byPiece.startPosition(),
          allowNonPseudo
              ? "Expected replacement value after 'BY'"
              : "Expected '==pseudo-text==' after 'BY' in REPLACE statement");
      return new RuleParseResult(false, null, idx);
    }

    String newRawText;
    Integer firstTokenFixedCol = null;
    ExpandedPiece firstNew = pieces.get(idx);
    if (isPseudoDelimStartPieces(pieces, idx)) {
      int closeNew = findClosingPseudoPieces(pieces, idx + 2);
      if (closeNew < 0) {
        diagnostics.error(firstNew.startPosition(), "Unterminated pseudo-text delimiter '=='");
        return new RuleParseResult(false, null, pieces.size());
      }
      List<MatchToken> newTokens = extractMatchTokensFromPieces(pieces, idx + 2, closeNew);
      String newSingleWord =
          extractContiguousPseudoWord(
              newTokens, containsInternalTriviaPieces(pieces, idx + 2, closeNew));
      if (mode != MatchMode.EXACT && !newTokens.isEmpty() && newSingleWord == null) {
        diagnostics.error(
            firstNew.startPosition(),
            mode + " replacement must be empty or a single text-word inside pseudo-text");
        return new RuleParseResult(false, null, closeNew + 2);
      }
      newRawText =
          mode == MatchMode.EXACT
              ? joinPseudoPieces(pieces, idx + 2, closeNew)
              : (newSingleWord != null ? newSingleWord : "");
      if (mode == MatchMode.EXACT && !firstNew.startFreeFormat()) {
        firstTokenFixedCol = findMultilineFixedStartColumn(pieces, idx + 2, closeNew);
      }
      idx = closeNew + 2;
    } else if (!allowNonPseudo) {
      diagnostics.error(
          firstNew.startPosition(), "Expected '==pseudo-text==' after 'BY' in REPLACE statement");
      return new RuleParseResult(false, null, idx);
    } else if (mode != MatchMode.EXACT) {
      diagnostics.error(
          firstNew.startPosition(), mode + " replacement requires a '==pseudo-text==' operand");
      return new RuleParseResult(false, null, idx);
    } else if (firstNew.kind() == TextTokenKind.STRING_LITERAL) {
      StringLitScan newLit = consumeStringLiteralPieces(pieces, idx);
      newRawText = newLit.quoted();
      idx = newLit.nextIndex();
    } else if (firstNew.kind() == TextTokenKind.WORD) {
      OperandScanResult<MatchToken> op = scanNonPseudoIdentifierPieces(pieces, idx);
      newRawText = joinPseudoPieces(pieces, idx, op.nextIndex());
      idx = op.nextIndex();
    } else if (isAdjacentSignedNumber(pieces, idx)) {
      newRawText = firstNew.text() + pieces.get(idx + 1).text();
      idx = idx + 2;
    } else {
      diagnostics.error(
          firstNew.startPosition(), "Unexpected token '" + firstNew.text() + "' after 'BY'");
      return new RuleParseResult(false, null, idx);
    }

    return new RuleParseResult(
        true,
        new ReplaceRule(
            mode,
            pseudoText,
            oldTokens,
            newRawText,
            partialWord,
            firstTokenFixedCol,
            firstNew.startFreeFormat()),
        idx);
  }

  private static Integer findMultilineFixedStartColumn(
      List<ExpandedPiece> pieces, int start, int endExclusive) {
    boolean sawNewlineBeforeContent = false;
    for (int i = start; i < endExclusive; i++) {
      ExpandedPiece p = pieces.get(i);
      if (p.isTrivia()) {
        if (p.text().indexOf('\n') >= 0 || p.text().indexOf('\r') >= 0) {
          sawNewlineBeforeContent = true;
        }
        continue;
      }
      if (sawNewlineBeforeContent && !p.startFreeFormat()) {
        return p.startPosition().column();
      }
      return null;
    }
    return null;
  }

  private static String extractContiguousPseudoWord(List<MatchToken> tokens, boolean hasTrivia) {
    if (hasTrivia || tokens.isEmpty()) {
      return null;
    }
    if (tokens.size() == 1 && tokens.get(0).kind() == TextTokenKind.WORD) {
      return tokens.get(0).text();
    }
    if (tokens.size() == 2
        && tokens.get(0).kind() == TextTokenKind.PUNCT
        && tokens.get(0).text().equals("-")
        && tokens.get(1).kind() == TextTokenKind.WORD) {
      return "-" + tokens.get(1).text();
    }
    return null;
  }

  private static boolean containsInternalTriviaPieces(
      List<ExpandedPiece> pieces, int start, int endExclusive) {
    int first = skipTriviaPieces(pieces, start);
    if (first >= endExclusive) {
      return false;
    }
    int last = endExclusive - 1;
    while (last > first && pieces.get(last).isTrivia()) {
      last--;
    }
    for (int i = first + 1; i < last; i++) {
      if (pieces.get(i).isTrivia()) {
        return true;
      }
    }
    return false;
  }

  private static boolean isPseudoDelimStartPieces(List<ExpandedPiece> pieces, int idx) {
    return idx + 1 < pieces.size()
        && isSingleEq(pieces.get(idx).kind(), pieces.get(idx).text())
        && isSingleEq(pieces.get(idx + 1).kind(), pieces.get(idx + 1).text());
  }

  private static int countAdjacentEqualsPieces(List<ExpandedPiece> pieces, int idx) {
    int count = 0;
    while (idx + count < pieces.size()
        && isSingleEq(pieces.get(idx + count).kind(), pieces.get(idx + count).text())) {
      count++;
    }
    return count;
  }

  private static int findClosingPseudoPieces(List<ExpandedPiece> pieces, int contentStart) {
    int k = contentStart;
    while (k < pieces.size()) {
      ExpandedPiece piece = pieces.get(k);
      if (piece.kind() == TextTokenKind.PUNCT
          && (piece.text().equals("<") || piece.text().equals(">"))) {
        int eqCount = countAdjacentEqualsPieces(pieces, k + 1);
        if (eqCount >= 2) {
          return (eqCount % 2 == 0) ? (k + 1) : (k + 2);
        }
        k++;
        continue;
      }
      if (isSingleEq(piece.kind(), piece.text())) {
        int eqCount = countAdjacentEqualsPieces(pieces, k);
        if (eqCount >= 2) {
          return (eqCount % 2 == 0) ? k : (k + 1);
        }
        k++;
        continue;
      }
      k++;
    }
    return -1;
  }

  private static List<MatchToken> extractMatchTokensFromPieces(
      List<ExpandedPiece> pieces, int start, int endExclusive) {
    List<ExpandedPiece> window = pieces.subList(0, endExclusive);
    List<MatchToken> result = new ArrayList<>();
    boolean prevCanLeadSign = false;
    boolean prevWasValueEnding = false;
    boolean sawTriviaSincePrev = true;
    for (int i = start; i < endExclusive; i++) {
      ExpandedPiece p = pieces.get(i);
      if (p.isTrivia()) {
        sawTriviaSincePrev = true;
        continue;
      }
      TextTokenKind kind = p.kind();
      String text = p.text();
      if (kind == TextTokenKind.STRING_LITERAL) {
        StringLitScan lit = consumeStringLiteralPieces(window, i);
        text = lit.quoted();
        i = lit.nextIndex() - 1;
      } else if (kind == TextTokenKind.PUNCT
          && (text.equals("<") || text.equals(">"))
          && i + 1 < endExclusive
          && isSingleEq(pieces.get(i + 1).kind(), pieces.get(i + 1).text())) {
        text = text + "=";
        i++;
      }
      boolean requireAdjacent =
          !sawTriviaSincePrev && prevCanLeadSign && kind == TextTokenKind.WORD;
      result.add(new MatchToken(kind, text, requireAdjacent, !sawTriviaSincePrev));
      boolean canLeadSign = isSignPunct(kind, text) && (sawTriviaSincePrev || !prevWasValueEnding);
      prevCanLeadSign = canLeadSign;
      prevWasValueEnding = isValueEndingToken(kind, text);
      sawTriviaSincePrev = false;
    }
    return result;
  }

  private static String joinPseudoPieces(List<ExpandedPiece> pieces, int start, int endExclusive) {
    StringBuilder sb = new StringBuilder();
    for (int i = start; i < endExclusive; i++) {
      sb.append(pieces.get(i).text());
    }
    return sb.toString().trim();
  }

  private static int skipTriviaPieces(List<ExpandedPiece> pieces, int idx) {
    while (idx < pieces.size() && pieces.get(idx).isTrivia()) {
      idx++;
    }
    return idx;
  }

  private static int recoverAfterPeriodPieces(List<ExpandedPiece> pieces, int idx) {
    while (idx < pieces.size()) {
      if (pieces.get(idx).kind() == TextTokenKind.PERIOD) {
        return idx + 1;
      }
      idx++;
    }
    return idx;
  }

  // -------------------------------------------------------------------------
  // Shared replacement matching engine (COPY ... REPLACING & REPLACE)
  // -------------------------------------------------------------------------

  private record MatchOutcome(
      String replacementText, int nextIndex, Integer firstTokenFixedCol, Boolean freeFormat) {}

  private static final class ReplacementStreamState {
    final List<ExpandedPiece> out;
    boolean checkGlue = false;
    boolean spaceAfterBinarySign = false;

    ReplacementStreamState(int initialCapacity) {
      this.out = new ArrayList<>(initialCapacity);
    }

    void markDirectiveStripped() {
      checkGlue = true;
      spaceAfterBinarySign = false;
    }

    void appendPreservedDirective(List<ExpandedPiece> pieces, int start, int endExclusive) {
      if (start < endExclusive
          && checkGlue
          && !out.isEmpty()
          && wouldGlueTokens(out.get(out.size() - 1), pieces.get(start))) {
        out.add(glueSpacePiece(pieces.get(start)));
      }
      for (int k = start; k < endExclusive; k++) {
        out.add(pieces.get(k));
      }
      checkGlue = false;
      spaceAfterBinarySign = false;
    }

    void appendTrivia(ExpandedPiece piece) {
      if (checkGlue
          && piece.kind() == TextTokenKind.SEPARATOR
          && !out.isEmpty()
          && out.get(out.size() - 1).kind() == TextTokenKind.SEPARATOR) {
        out.add(glueSpacePiece(piece));
      }
      out.add(piece);
      checkGlue = false;
      spaceAfterBinarySign = false;
    }

    void appendPassthrough(ExpandedPiece piece) {
      if ((spaceAfterBinarySign && isNumericWordPiece(piece))
          || (checkGlue && !out.isEmpty() && wouldGlueTokens(out.get(out.size() - 1), piece))) {
        out.add(glueSpacePiece(piece));
      }
      out.add(piece);
      checkGlue = false;
      spaceAfterBinarySign = false;
    }

    int applyNext(List<ExpandedPiece> pieces, int index, List<ReplaceRule> rules) {
      ExpandedPiece piece = pieces.get(index);
      MatchOutcome outcome = tryMatchRules(pieces, index, rules);
      if (outcome == null) {
        appendPassthrough(piece);
        return index + 1;
      }
      int beforeSize = out.size();
      emitReplacement(outcome, piece, out);
      boolean insertedLeftSpace = false;
      if (out.size() > beforeSize && beforeSize > 0) {
        ExpandedPiece firstNew = out.get(beforeSize);
        if ((spaceAfterBinarySign && isNumericWordPiece(firstNew))
            || wouldGlueTokens(out.get(beforeSize - 1), firstNew)) {
          out.add(beforeSize, glueSpacePiece(firstNew));
          insertedLeftSpace = true;
        }
      }
      checkGlue = true;
      if (out.size() > beforeSize) {
        ExpandedPiece lastNew = out.get(out.size() - 1);
        spaceAfterBinarySign = insertedLeftSpace && isSignPunct(lastNew.kind(), lastNew.text());
      }
      return outcome.nextIndex();
    }

    private static boolean isNumericWordPiece(ExpandedPiece piece) {
      return piece.kind() == TextTokenKind.WORD && isUnsignedNumericWord(piece.text());
    }
  }

  private static List<ExpandedPiece> applyRules(
      List<ExpandedPiece> pieces, List<ReplaceRule> rules) {
    ReplacementStreamState state = new ReplacementStreamState(pieces.size());
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece piece = pieces.get(i);
      // Preserve child REPLACE directive headers untouched under outer COPY ... REPLACING.
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("REPLACE")) {
        int next = skipReplaceDirectivePieces(pieces, i);
        state.appendPreservedDirective(pieces, i, next);
        i = next;
        continue;
      }
      if (piece.isTrivia()) {
        state.appendTrivia(piece);
        i++;
        continue;
      }
      i = state.applyNext(pieces, i, rules);
    }
    return state.out;
  }

  private static int skipReplaceDirectivePieces(List<ExpandedPiece> pieces, int replaceIdx) {
    int k = replaceIdx + 1;
    while (k < pieces.size()) {
      if (pieces.get(k).kind() == TextTokenKind.PERIOD) {
        return k + 1;
      }
      if (isPseudoDelimStartPieces(pieces, k)) {
        int close = findClosingPseudoPieces(pieces, k + 2);
        if (close < 0) {
          return pieces.size();
        }
        k = close + 2;
        continue;
      }
      k++;
    }
    return pieces.size();
  }

  private static SynthPiece glueSpacePiece(ExpandedPiece nextPiece) {
    return new SynthPiece(
        " ", nextPiece.startPosition(), nextPiece.startFreeFormat(), TextTokenKind.WHITESPACE);
  }

  private static boolean wouldGlueTokens(ExpandedPiece left, ExpandedPiece right) {
    if (left.kind() == TextTokenKind.SEPARATOR) {
      return right.kind() != TextTokenKind.WHITESPACE;
    }
    if (left.isTrivia() || right.isTrivia()) {
      return false;
    }
    String leftText = left.text();
    String rightText = right.text();
    if (leftText.isEmpty() || rightText.isEmpty()) {
      return false;
    }
    if (left.kind() == TextTokenKind.PERIOD) {
      return right.kind() == TextTokenKind.WORD && Character.isDigit(rightText.charAt(0));
    }
    if (right.kind() == TextTokenKind.PERIOD) {
      return false;
    }
    if ((left.kind() == TextTokenKind.PUNCT && isNonGluePunct(leftText))
        || (right.kind() == TextTokenKind.PUNCT && isNonGluePunct(rightText))) {
      return false;
    }
    if (left.kind() == TextTokenKind.WORD) {
      return right.kind() == TextTokenKind.WORD
          || right.kind() == TextTokenKind.STRING_LITERAL
          || (right.kind() == TextTokenKind.PUNCT && rightText.equals("-"));
    }
    if (left.kind() == TextTokenKind.STRING_LITERAL) {
      return right.kind() == TextTokenKind.WORD || right.kind() == TextTokenKind.STRING_LITERAL;
    }
    if (left.kind() == TextTokenKind.PUNCT && right.kind() == TextTokenKind.PUNCT) {
      String combined = leftText + rightText;
      return combined.equals("==")
          || combined.equals("<=")
          || combined.equals(">=")
          || combined.equals("**");
    }
    return false;
  }

  private static boolean isNonGluePunct(String text) {
    return text.equals("(") || text.equals(")") || text.equals(":");
  }

  private static boolean isBinarySignAt(List<ExpandedPiece> pieces, int signIdx) {
    if (signIdx <= 0) {
      return false;
    }
    ExpandedPiece prev = pieces.get(signIdx - 1);
    return !prev.isTrivia() && isValueEndingToken(prev.kind(), prev.text());
  }

  private static boolean isContiguousLeadingSignedNumberAt(List<ExpandedPiece> pieces, int numIdx) {
    if (numIdx <= 0) {
      return false;
    }
    ExpandedPiece prev = pieces.get(numIdx - 1);
    return isSignPunct(prev.kind(), prev.text()) && !isBinarySignAt(pieces, numIdx - 1);
  }

  private static boolean isPicMaskAt(List<ExpandedPiece> pieces, int index) {
    boolean allowIs = true;
    for (int i = index - 1; i >= 0; i--) {
      ExpandedPiece piece = pieces.get(i);
      if (piece.isTrivia()) {
        continue;
      }
      if (piece.kind() != TextTokenKind.WORD) {
        return false;
      }
      if (allowIs && piece.text().equalsIgnoreCase("IS")) {
        allowIs = false;
        continue;
      }
      return piece.text().equalsIgnoreCase("PIC") || piece.text().equalsIgnoreCase("PICTURE");
    }
    return false;
  }

  private static MatchOutcome tryMatchRules(
      List<ExpandedPiece> pieces, int index, List<ReplaceRule> rules) {
    for (ReplaceRule rule : rules) {
      MatchOutcome outcome = tryMatchRule(pieces, index, rule);
      if (outcome != null) {
        return outcome;
      }
    }
    return null;
  }

  private static MatchOutcome tryMatchRule(
      List<ExpandedPiece> pieces, int index, ReplaceRule rule) {
    ExpandedPiece first = pieces.get(index);

    if (rule.mode() == MatchMode.LEADING) {
      if (first.kind() != TextTokenKind.WORD) {
        return null;
      }
      String oldWord = rule.oldTokens().get(0).text();
      String word = first.text();
      if (isUnsignedNumericWord(word) && isContiguousLeadingSignedNumberAt(pieces, index)) {
        return null;
      }
      if (word.length() >= oldWord.length()
          && word.regionMatches(true, 0, oldWord, 0, oldWord.length())) {
        return new MatchOutcome(
            rule.newRawText() + word.substring(oldWord.length()),
            index + 1,
            null,
            rule.freeFormat());
      }
      return null;
    }

    if (rule.mode() == MatchMode.TRAILING) {
      if (first.kind() != TextTokenKind.WORD) {
        return null;
      }
      String oldWord = rule.oldTokens().get(0).text();
      String word = first.text();
      if (isUnsignedNumericWord(word) && isContiguousLeadingSignedNumberAt(pieces, index)) {
        return null;
      }
      if (word.length() >= oldWord.length()
          && word.regionMatches(
              true, word.length() - oldWord.length(), oldWord, 0, oldWord.length())) {
        return new MatchOutcome(
            word.substring(0, word.length() - oldWord.length()) + rule.newRawText(),
            index + 1,
            null,
            rule.freeFormat());
      }
      return null;
    }

    // MatchMode.EXACT: try exact token-sequence match first.
    List<MatchToken> pattern = rule.oldTokens();
    if (pattern.get(0).kind() == TextTokenKind.WORD
        && isUnsignedNumericWord(pattern.get(0).text())
        && isContiguousLeadingSignedNumberAt(pieces, index)) {
      return null;
    }
    int pIdx = index;
    int lastMatchedIdx = index;
    boolean matched = true;
    for (int k = 0; k < pattern.size(); k++) {
      MatchToken expected = pattern.get(k);
      if (k > 0 && !expected.requireAdjacent()) {
        int beforeTrivia = pIdx;
        pIdx = skipTriviaPieces(pieces, pIdx);
        // Spaced sign + number rule (e.g. == - 1 ==) must not match contiguous unary -1.
        if (pIdx < pieces.size()
            && expected.kind() == TextTokenKind.WORD
            && isUnsignedNumericWord(expected.text())
            && isSignPunct(pattern.get(k - 1).kind(), pattern.get(k - 1).text())
            && pIdx == beforeTrivia
            && !isBinarySignAt(pieces, lastMatchedIdx)) {
          matched = false;
          break;
        }
      }
      if (pIdx >= pieces.size()) {
        matched = false;
        break;
      }
      if (expected.kind() == TextTokenKind.STRING_LITERAL
          && pieces.get(pIdx).kind() == TextTokenKind.STRING_LITERAL) {
        StringLitScan scannedLit = consumeStringLiteralPieces(pieces, pIdx);
        if (!scannedLit.unquoted().equals(unquoteLiteral(expected.text()))) {
          matched = false;
          break;
        }
        lastMatchedIdx = scannedLit.nextIndex() - 1;
        pIdx = scannedLit.nextIndex();
        continue;
      }
      if (!tokenMatches(pieces.get(pIdx), expected)) {
        int maskEnd = rule.pseudoText() ? matchPicMask(pieces, pIdx, pattern, k) : -1;
        if (maskEnd < 0) {
          matched = false;
          break;
        }
        k = maskEnd;
        lastMatchedIdx = pIdx++;
        continue;
      }
      if (k + 1 < pattern.size()
          && pattern.get(k + 1).requireAdjacent()
          && isSignPunct(expected.kind(), expected.text())
          && isBinarySignAt(pieces, pIdx)) {
        matched = false;
        break;
      }
      lastMatchedIdx = pIdx;
      pIdx++;
    }
    if (matched) {
      ExpandedPiece lastMatched = pieces.get(lastMatchedIdx);
      if (isSignPunct(lastMatched.kind(), lastMatched.text())
          && !isBinarySignAt(pieces, lastMatchedIdx)
          && lastMatchedIdx + 1 < pieces.size()) {
        ExpandedPiece afterSign = pieces.get(lastMatchedIdx + 1);
        if (afterSign.kind() == TextTokenKind.WORD && isUnsignedNumericWord(afterSign.text())) {
          matched = false;
        }
      }
    }
    if (matched) {
      return new MatchOutcome(
          rule.newRawText(), lastMatchedIdx + 1, rule.firstTokenFixedCol(), rule.freeFormat());
    }

    // Pseudo-text partial-word fallback (e.g. ==:TAG:-== BY ==WS-==, ==-IN== BY ==-OUT==).
    if (rule.pseudoText() && rule.partialWord() != null && first.kind() == TextTokenKind.WORD) {
      String oldWord = rule.partialWord();
      if (isPartialWordEligible(oldWord)) {
        String replaced = replacePartialWord(first.text(), oldWord, rule.newRawText());
        if (replaced != null) {
          return new MatchOutcome(replaced, index + 1, null, rule.freeFormat());
        }
      }
    }

    return null;
  }

  private static int matchPicMask(
      List<ExpandedPiece> pieces, int index, List<MatchToken> pattern, int start) {
    ExpandedPiece piece = pieces.get(index);
    if (piece.kind() != TextTokenKind.WORD) {
      return -1;
    }
    // Outside PIC context, pseudo-text can scan a mask as punctuation or split it into tokens.
    String mask = piece.text();
    int offset = 0;
    for (int k = start; k < pattern.size(); k++) {
      MatchToken fragment = pattern.get(k);
      String text = fragment.text();
      if ((k > start && !fragment.contiguousWithPrevious())
          || !mask.regionMatches(true, offset, text, 0, text.length())) {
        return -1;
      }
      offset += text.length();
      if (offset == mask.length()) {
        return (k > start || fragment.kind() == TextTokenKind.PUNCT) && isPicMaskAt(pieces, index)
            ? k
            : -1;
      }
    }
    return -1;
  }

  private static boolean isPartialWordEligible(String oldWord) {
    if (oldWord.length() <= 1) {
      return false;
    }
    if (oldWord.startsWith("-")
        && !oldWord.endsWith("-")
        && isUnsignedNumericWord(oldWord.substring(1))) {
      return false;
    }
    return oldWord.indexOf(':') >= 0 || oldWord.startsWith("-") || oldWord.endsWith("-");
  }

  private static String replacePartialWord(String text, String target, String replacement) {
    int targetLen = target.length();
    int textLen = text.length();
    if (targetLen == 0 || targetLen > textLen) {
      return null;
    }
    if (target.indexOf(':') >= 0 || (target.startsWith("-") && target.endsWith("-"))) {
      return replaceAllIgnoreCase(text, target, replacement);
    }
    if (target.startsWith("-")) {
      if (textLen > targetLen
          && text.regionMatches(true, textLen - targetLen, target, 0, targetLen)) {
        return text.substring(0, textLen - targetLen) + replacement;
      }
      return null;
    }
    if (target.endsWith("-")) {
      if (textLen > targetLen && text.regionMatches(true, 0, target, 0, targetLen)) {
        return replacement + text.substring(targetLen);
      }
      return null;
    }
    return null;
  }

  private static String replaceAllIgnoreCase(String text, String target, String replacement) {
    int targetLen = target.length();
    int textLen = text.length();
    if (targetLen == 0 || targetLen > textLen) {
      return null;
    }
    StringBuilder sb = null;
    int i = 0;
    while (i <= textLen - targetLen) {
      if (text.regionMatches(true, i, target, 0, targetLen)) {
        if (sb == null) {
          sb = new StringBuilder(textLen);
          sb.append(text, 0, i);
        }
        sb.append(replacement);
        i += targetLen;
      } else {
        if (sb != null) {
          sb.append(text.charAt(i));
        }
        i++;
      }
    }
    if (sb == null) {
      return null;
    }
    if (i < textLen) {
      sb.append(text, i, textLen);
    }
    return sb.toString();
  }

  private static boolean tokenMatches(ExpandedPiece piece, MatchToken expected) {
    if (piece.kind() != expected.kind()) {
      return false;
    }
    return switch (expected.kind()) {
      case WORD -> piece.text().equalsIgnoreCase(expected.text());
      case STRING_LITERAL -> unquoteLiteral(piece.text()).equals(unquoteLiteral(expected.text()));
      case PUNCT, PERIOD -> piece.text().equals(expected.text());
      case WHITESPACE, SEPARATOR -> false;
    };
  }

  private static void emitReplacement(
      MatchOutcome outcome, ExpandedPiece anchorPiece, List<ExpandedPiece> out) {
    String text = outcome.replacementText();
    if (text.isEmpty()) {
      return;
    }
    SourcePosition anchorPos = anchorPiece.startPosition();
    boolean anchorFreeFmt = anchorPiece.startFreeFormat();
    boolean lineFreeFmt = outcome.freeFormat() != null ? outcome.freeFormat() : anchorFreeFmt;
    // Always re-scan synthesized text so downstream REPLACE sees tokens (even from
    // LEADING/TRAILING).
    List<TextToken> scanned = scanString(text);
    int fixedLine = anchorPos.line();
    boolean curFreeFmt = anchorFreeFmt;
    int curCol =
        (!anchorFreeFmt && outcome.firstTokenFixedCol() != null)
            ? outcome.firstTokenFixedCol()
            : anchorPos.column();
    for (TextToken tok : scanned) {
      String tokText = tok.text();
      SourcePosition tokPos =
          new SourcePosition(anchorPos.sourceName(), fixedLine, curCol, anchorPos.includedFrom());
      out.add(new SynthPiece(tokText, tokPos, curFreeFmt, tok.kind()));
      for (int k = 0; k < tokText.length(); k++) {
        if (tokText.charAt(k) == '\n') {
          curFreeFmt = lineFreeFmt;
          curCol = curFreeFmt ? 1 : SourcePreprocessor.AREA_A_START;
        } else {
          curCol++;
        }
      }
    }
  }

  // -------------------------------------------------------------------------
  // Splicing ExpandedPiece list back into a segmented PreprocessedSource
  // -------------------------------------------------------------------------

  private static PreprocessedSource buildExpandedSource(
      PreprocessedSource root, List<ExpandedPiece> pieces) {
    ExpandedSourceBuilder builder = new ExpandedSourceBuilder();
    for (ExpandedPiece piece : pieces) {
      if (piece instanceof SlicePiece slice) {
        PreprocessedSource src = slice.source();
        String segSourceName = src.sourceName();
        SourcePosition segIncludedFrom = slice.includedFrom();
        for (int idx = slice.startOffset(); idx < slice.endOffset(); idx++) {
          builder.append(
              src.charAt(idx),
              src.lineAt(idx),
              src.columnAt(idx),
              src.isFreeFormatAt(idx),
              segSourceName,
              segIncludedFrom);
        }
      } else if (piece instanceof SynthPiece synth) {
        SourcePosition pos = synth.anchorPos();
        String text = synth.text();
        int curLine = pos.line();
        int curCol = pos.column();
        for (int k = 0; k < text.length(); k++) {
          char ch = text.charAt(k);
          builder.append(
              ch, curLine, curCol, synth.freeFormat(), pos.sourceName(), pos.includedFrom());
          if (ch == '\n') {
            curLine++;
            curCol = synth.freeFormat() ? 1 : SourcePreprocessor.AREA_A_START;
          } else {
            curCol++;
          }
        }
      }
    }
    return builder.build(root.sourceName(), root.eofPosition());
  }

  private static final class ExpandedSourceBuilder {
    private final StringBuilder text = new StringBuilder();
    private int[] lines = new int[256];
    private int[] columns = new int[256];
    private boolean[] freeFormat = new boolean[256];
    private int size = 0;
    private final List<PreprocessedSource.Segment> segments = new ArrayList<>();
    private PreprocessedSource.Segment lastSegment = null;
    private int prevLine = 0;
    private int prevCol = 0;

    void append(
        char ch,
        int line,
        int column,
        boolean isFree,
        String sourceName,
        SourcePosition includedFrom) {
      boolean needNewSegment =
          lastSegment == null
              || !lastSegment.sourceName().equals(sourceName)
              || !Objects.equals(lastSegment.includedFrom(), includedFrom)
              || line < prevLine
              || (line == prevLine && column < prevCol);
      if (needNewSegment) {
        lastSegment = new PreprocessedSource.Segment(size, sourceName, includedFrom);
        segments.add(lastSegment);
      }

      if (size == lines.length) {
        int newCap = lines.length * 2;
        lines = Arrays.copyOf(lines, newCap);
        columns = Arrays.copyOf(columns, newCap);
        freeFormat = Arrays.copyOf(freeFormat, newCap);
      }
      text.append(ch);
      lines[size] = line;
      columns[size] = column;
      freeFormat[size] = isFree;
      size++;
      prevLine = line;
      prevCol = column;
    }

    PreprocessedSource build(String rootSourceName, SourcePosition rootEof) {
      return new PreprocessedSource(
          rootSourceName,
          text.toString(),
          Arrays.copyOf(lines, size),
          Arrays.copyOf(columns, size),
          Arrays.copyOf(freeFormat, size),
          rootEof,
          segments,
          false);
    }
  }
}
