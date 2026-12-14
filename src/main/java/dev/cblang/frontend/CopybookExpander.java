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
    Objects.requireNonNull(rootPreprocessed, "rootPreprocessed");
    Objects.requireNonNull(diagnostics, "diagnostics");

    CopybookResolver effectiveResolver = resolver != null ? resolver : CopybookResolver.empty();
    List<TextToken> rootTokens = scan(rootPreprocessed);

    // Fast path: no COPY or REPLACE directive in root source -> zero extra allocations.
    if (!containsCopyOrReplace(rootTokens)) {
      return rootPreprocessed;
    }

    Path rootDir = null;
    Deque<StackFrame> activeStack = new ArrayDeque<>();
    if (sourcePath != null) {
      Path absPath = sourcePath.toAbsolutePath().normalize();
      rootDir = absPath.getParent();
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
            rootTokens,
            rootContext,
            null,
            activeStack,
            effectiveResolver,
            diagnostics);

    List<ExpandedPiece> afterReplace = applyStandaloneReplace(afterCopies, diagnostics);

    return buildExpandedSource(rootPreprocessed, afterReplace);
  }

  private static String canonicalKeyForPath(Path absPath) {
    try {
      return absPath.toRealPath().toUri().toString();
    } catch (IOException ignored) {
      return absPath.toUri().toString();
    }
  }

  private static boolean containsCopyOrReplace(List<TextToken> tokens) {
    for (TextToken tok : tokens) {
      if (tok.kind() == TextTokenKind.WORD
          && (tok.text().equalsIgnoreCase("COPY") || tok.text().equalsIgnoreCase("REPLACE"))) {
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

  private record TextToken(TextTokenKind kind, int start, int end, String text) {
    boolean isTrivia() {
      return kind == TextTokenKind.WHITESPACE || kind == TextTokenKind.SEPARATOR;
    }
  }

  private static List<TextToken> scan(PreprocessedSource src) {
    return scanString(src.text());
  }

  private static List<TextToken> scanString(String text) {
    int len = text.length();
    List<TextToken> tokens = new ArrayList<>();
    int i = 0;
    int parenDepth = 0;
    while (i < len) {
      char ch = text.charAt(i);
      if (isWhitespaceChar(ch)) {
        int start = i;
        while (i < len && isWhitespaceChar(text.charAt(i))) {
          i++;
        }
        tokens.add(new TextToken(TextTokenKind.WHITESPACE, start, i, text.substring(start, i)));
      } else if (ch == '"' || ch == '\'') {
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
        tokens.add(new TextToken(TextTokenKind.STRING_LITERAL, start, i, text.substring(start, i)));
      } else if ((ch == ',' || ch == ';') && isSeparatorEnd(text, i + 1)) {
        tokens.add(new TextToken(TextTokenKind.SEPARATOR, i, i + 1, text.substring(i, i + 1)));
        i++;
      } else if (ch == '.' && isPeriodAt(text, i, tokens)) {
        parenDepth = 0;
        tokens.add(new TextToken(TextTokenKind.PERIOD, i, i + 1, "."));
        i++;
      } else if ((ch == '<' || ch == '>') && i + 1 < len && text.charAt(i + 1) == '=') {
        // Emit '<='/'>=' only for an isolated '='; leave >=2 '='s separate for contextual ==.
        if (countEquals(text, i + 1) == 1) {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 2, text.substring(i, i + 2)));
          i += 2;
        } else {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)));
          i++;
        }
      } else if (ch == '*' && i + 1 < len && text.charAt(i + 1) == '*') {
        tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 2, "**"));
        i += 2;
      } else if (ch == ':') {
        boolean isRefModColon =
            parenDepth > 0
                && hasRefModStartBeforeColon(tokens)
                && isRefModColonInsideParens(text, i);
        int tagEnd = isRefModColon ? -1 : matchColonTagEnd(text, i);
        if (tagEnd > i) {
          int start = i;
          i = continueWordScan(text, tagEnd, parenDepth > 0, false, false);
          tokens.add(new TextToken(TextTokenKind.WORD, start, i, text.substring(start, i)));
        } else {
          tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, ":"));
          i++;
        }
      } else if (ch == '-' || isSinglePunctChar(ch)) {
        if (ch == '(') {
          parenDepth++;
        } else if (ch == ')' && parenDepth > 0) {
          parenDepth--;
        }
        tokens.add(new TextToken(TextTokenKind.PUNCT, i, i + 1, text.substring(i, i + 1)));
        i++;
      } else {
        int start = i;
        boolean inPicMask = isAfterPicKeyword(tokens);
        boolean allowDecimal;
        if (ch == '.') {
          i++;
          allowDecimal = false;
        } else {
          allowDecimal = inPicMask || (ch >= '0' && ch <= '9');
        }
        i = continueWordScan(text, i, parenDepth > 0, allowDecimal, inPicMask);
        tokens.add(new TextToken(TextTokenKind.WORD, start, i, text.substring(start, i)));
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
      String text, int i, boolean insideParens, boolean allowDecimal, boolean inPicMask) {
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
        if (allowDecimal
            && (isAsciiDigitAt(text, i + 1) || (inPicMask && isPicSymbolAt(text, i + 1)))) {
          allowDecimal = false;
          i++;
          continue;
        }
        break;
      }
      if (allowDecimal && !inPicMask && (c < '0' || c > '9')) {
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

  private static boolean isPicSymbolAt(String text, int index) {
    if (index >= text.length()) {
      return false;
    }
    char c = Character.toUpperCase(text.charAt(index));
    return c == '9' || c == 'Z' || c == '*' || c == '$' || c == '+' || c == '-' || c == 'B'
        || c == '0' || c == '/' || c == ',' || c == 'V';
  }

  private static boolean isRefModColonInsideParens(String text, int colonIdx) {
    if (colonIdx > 0) {
      char prevChar = text.charAt(colonIdx - 1);
      if (prevChar == '-' || prevChar == '_') {
        return false;
      }
    }
    if ((countRemainingColonsInContiguousSegment(text, colonIdx) & 1) == 0) {
      return false;
    }
    int tagEnd = matchColonTagEnd(text, colonIdx);
    if (tagEnd < 0) {
      return true;
    }
    if (tagEnd < text.length() && text.charAt(tagEnd) == ':') {
      return false;
    }
    char firstBody = text.charAt(colonIdx + 1);
    char lastBody = text.charAt(tagEnd - 2);
    if (firstBody == '-' || firstBody == '_' || lastBody == '-' || lastBody == '_') {
      return true;
    }
    // Odd remaining colons with a balanced :TAG: starting at tagEnd - 1 (e.g. 1:WS:TAG:) means
    // colonIdx is the reference-modification colon and (tagEnd - 1) opens :TAG:.
    int nextTagEnd = matchColonTagEnd(text, tagEnd - 1);
    if (nextTagEnd > tagEnd - 1) {
      char nextFirst = text.charAt(tagEnd);
      char nextLast = text.charAt(nextTagEnd - 2);
      return nextFirst != '-' && nextFirst != '_' && nextLast != '-' && nextLast != '_';
    }
    return false;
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

  private static int countRemainingColonsInContiguousSegment(String text, int start) {
    int len = text.length();
    int colons = 0;
    for (int j = start; j < len; j++) {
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
      if (c == ':') {
        colons++;
      }
    }
    return colons;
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
    return nextIndex >= text.length() || isWhitespaceChar(text.charAt(nextIndex));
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
      String text)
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

  private record MatchToken(TextTokenKind kind, String text, boolean requireAdjacent) {
    MatchToken(TextTokenKind kind, String text) {
      this(kind, text, false);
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
      String partialWord) {}

  // -------------------------------------------------------------------------
  // Pass 1: Recursive COPY expansion
  // -------------------------------------------------------------------------

  private static List<ExpandedPiece> expandCopies(
      PreprocessedSource currentSource,
      List<TextToken> tokens,
      CopybookResolver.IncludeContext currentContext,
      SourcePosition currentIncludedFrom,
      Deque<StackFrame> activeStack,
      CopybookResolver resolver,
      DiagnosticBag diagnostics) {
    List<ExpandedPiece> out = new ArrayList<>(tokens.size());
    int i = 0;
    while (i < tokens.size()) {
      TextToken tok = tokens.get(i);
      // Skip REPLACE ... . directives untouched so COPY inside pseudo-text is never expanded.
      if (tok.kind() == TextTokenKind.WORD && tok.text().equalsIgnoreCase("REPLACE")) {
        int next = skipReplaceDirectiveTokens(tokens, i);
        for (int k = i; k < next; k++) {
          TextToken repTok = tokens.get(k);
          out.add(
              new SlicePiece(
                  currentSource,
                  repTok.start(),
                  repTok.end(),
                  currentIncludedFrom,
                  repTok.kind(),
                  repTok.text()));
        }
        i = next;
        continue;
      }
      if (tok.kind() == TextTokenKind.WORD && tok.text().equalsIgnoreCase("COPY")) {
        SourcePosition copySitePos =
            currentSource.positionAt(tok.start()).withIncludedFrom(currentIncludedFrom);
        SourceFormat activeFormat =
            currentSource.isFreeFormatAt(tok.start()) ? SourceFormat.FREE : SourceFormat.FIXED;

        CopyParseResult parsed =
            parseCopyStatement(tokens, i, currentSource, currentIncludedFrom, diagnostics);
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

        List<TextToken> copyTokens = scan(copyPreprocessed);
        List<ExpandedPiece> childPieces;
        activeStack.addLast(new StackFrame(resolved.canonicalKey(), resolved.sourceName()));
        try {
          childPieces =
              expandCopies(
                  copyPreprocessed,
                  copyTokens,
                  resolvedWithCtx.childContext(),
                  copySitePos,
                  activeStack,
                  resolver,
                  diagnostics);
        } finally {
          activeStack.removeLast();
        }

        if (!parsed.rules().isEmpty()) {
          childPieces = applyRules(childPieces, parsed.rules());
        }

        // Prevent gluing adjacent non-whitespace tokens across the COPY splice boundary.
        if (!childPieces.isEmpty()) {
          if (needsSpaceBefore(out, childPieces.get(0))) {
            out.add(
                new SynthPiece(
                    " ", copySitePos, activeFormat == SourceFormat.FREE, TextTokenKind.WHITESPACE));
          }
          out.addAll(childPieces);
        }
        if (i < tokens.size() && needsSpaceAfter(out, tokens.get(i))) {
          out.add(
              new SynthPiece(
                  " ", copySitePos, activeFormat == SourceFormat.FREE, TextTokenKind.WHITESPACE));
        }
      } else {
        out.add(
            new SlicePiece(
                currentSource,
                tok.start(),
                tok.end(),
                currentIncludedFrom,
                tok.kind(),
                tok.text()));
        i++;
      }
    }
    return out;
  }

  private static int skipReplaceDirectiveTokens(List<TextToken> tokens, int replaceIdx) {
    int k = replaceIdx + 1;
    while (k < tokens.size()) {
      if (tokens.get(k).kind() == TextTokenKind.PERIOD) {
        return k + 1;
      }
      if (isPseudoDelimStartTokens(tokens, k)) {
        int close = findClosingPseudoTokens(tokens, k + 2);
        if (close < 0) {
          return tokens.size();
        }
        k = close + 2;
        continue;
      }
      k++;
    }
    return tokens.size();
  }

  private static boolean needsSpaceBefore(List<ExpandedPiece> out, ExpandedPiece firstChild) {
    if (out.isEmpty()) {
      return false;
    }
    ExpandedPiece prev = out.get(out.size() - 1);
    if (prev.kind() == TextTokenKind.SEPARATOR) {
      return firstChild.kind() != TextTokenKind.WHITESPACE;
    }
    if (firstChild.isTrivia() || firstChild.kind() == TextTokenKind.PERIOD) {
      return false;
    }
    return !prev.isTrivia();
  }

  private static boolean needsSpaceAfter(List<ExpandedPiece> out, TextToken nextParentToken) {
    if (out.isEmpty()) {
      return false;
    }
    ExpandedPiece last = out.get(out.size() - 1);
    if (last.kind() == TextTokenKind.SEPARATOR) {
      return nextParentToken.kind() != TextTokenKind.WHITESPACE;
    }
    if (nextParentToken.isTrivia() || nextParentToken.kind() == TextTokenKind.PERIOD) {
      return false;
    }
    return !last.isTrivia();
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
  // COPY statement parser (over TextToken list)
  // -------------------------------------------------------------------------

  private record CopyParseResult(
      boolean valid,
      String copybookName,
      String libraryName,
      List<ReplaceRule> rules,
      int nextIndex) {}

  private static CopyParseResult parseCopyStatement(
      List<TextToken> tokens,
      int copyIndex,
      PreprocessedSource src,
      SourcePosition includedFrom,
      DiagnosticBag diagnostics) {
    SourcePosition copyPos =
        src.positionAt(tokens.get(copyIndex).start()).withIncludedFrom(includedFrom);
    int idx = skipTriviaTokens(tokens, copyIndex + 1);
    if (idx >= tokens.size() || tokens.get(idx).kind() == TextTokenKind.PERIOD) {
      diagnostics.error(copyPos, "Expected copybook name after COPY");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
    }

    TextToken nameTok = tokens.get(idx);
    String copybookName = extractNameOrLiteral(nameTok);
    if (copybookName == null || copybookName.isBlank()) {
      SourcePosition pos = src.positionAt(nameTok.start()).withIncludedFrom(includedFrom);
      diagnostics.error(pos, "Expected copybook name or string literal after COPY");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
    }
    idx = skipTriviaTokens(tokens, idx + 1);

    String libraryName = null;
    if (idx < tokens.size()
        && tokens.get(idx).kind() == TextTokenKind.WORD
        && (tokens.get(idx).text().equalsIgnoreCase("OF")
            || tokens.get(idx).text().equalsIgnoreCase("IN"))) {
      TextToken ofTok = tokens.get(idx);
      idx = skipTriviaTokens(tokens, idx + 1);
      if (idx >= tokens.size() || tokens.get(idx).kind() == TextTokenKind.PERIOD) {
        SourcePosition pos = src.positionAt(ofTok.start()).withIncludedFrom(includedFrom);
        diagnostics.error(pos, "Expected library name after " + ofTok.text());
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
      }
      TextToken libTok = tokens.get(idx);
      libraryName = extractNameOrLiteral(libTok);
      if (libraryName == null || libraryName.isBlank()) {
        SourcePosition pos = src.positionAt(libTok.start()).withIncludedFrom(includedFrom);
        diagnostics.error(pos, "Expected library name or string literal after " + ofTok.text());
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
      }
      idx = skipTriviaTokens(tokens, idx + 1);
    }

    if (idx < tokens.size()
        && tokens.get(idx).kind() == TextTokenKind.WORD
        && tokens.get(idx).text().equalsIgnoreCase("SUPPRESS")) {
      idx = skipTriviaTokens(tokens, idx + 1);
    }

    List<ReplaceRule> rules = new ArrayList<>();
    if (idx < tokens.size()
        && tokens.get(idx).kind() == TextTokenKind.WORD
        && tokens.get(idx).text().equalsIgnoreCase("REPLACING")) {
      TextToken repTok = tokens.get(idx);
      idx = skipTriviaTokens(tokens, idx + 1);
      if (idx >= tokens.size() || tokens.get(idx).kind() == TextTokenKind.PERIOD) {
        SourcePosition pos = src.positionAt(repTok.start()).withIncludedFrom(includedFrom);
        diagnostics.error(pos, "Expected replacement clause after REPLACING");
        return new CopyParseResult(
            false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
      }
      while (idx < tokens.size() && tokens.get(idx).kind() != TextTokenKind.PERIOD) {
        RuleParseResult<TextToken> rr =
            parseReplaceRuleFromTokens(tokens, idx, src, includedFrom, diagnostics);
        if (!rr.valid()) {
          return new CopyParseResult(
              false, null, null, List.of(), recoverAfterPeriodTokens(tokens, rr.nextIndex()));
        }
        rules.add(rr.rule());
        idx = skipTriviaTokens(tokens, rr.nextIndex());
      }
    }

    if (idx >= tokens.size() || tokens.get(idx).kind() != TextTokenKind.PERIOD) {
      SourcePosition pos =
          idx < tokens.size()
              ? src.positionAt(tokens.get(idx).start()).withIncludedFrom(includedFrom)
              : copyPos;
      diagnostics.error(pos, "Expected '.' to terminate COPY statement");
      return new CopyParseResult(
          false, null, null, List.of(), recoverAfterPeriodTokens(tokens, idx));
    }

    return new CopyParseResult(true, copybookName, libraryName, rules, idx + 1);
  }

  private record RuleParseResult<T>(boolean valid, ReplaceRule rule, int nextIndex) {}

  private static RuleParseResult<TextToken> parseReplaceRuleFromTokens(
      List<TextToken> tokens,
      int startIdx,
      PreprocessedSource src,
      SourcePosition includedFrom,
      DiagnosticBag diagnostics) {
    int idx = skipTriviaTokens(tokens, startIdx);
    MatchMode mode = MatchMode.EXACT;
    if (idx < tokens.size() && tokens.get(idx).kind() == TextTokenKind.WORD) {
      if (tokens.get(idx).text().equalsIgnoreCase("LEADING")) {
        mode = MatchMode.LEADING;
        idx = skipTriviaTokens(tokens, idx + 1);
      } else if (tokens.get(idx).text().equalsIgnoreCase("TRAILING")) {
        mode = MatchMode.TRAILING;
        idx = skipTriviaTokens(tokens, idx + 1);
      }
    }

    if (idx >= tokens.size() || tokens.get(idx).kind() == TextTokenKind.PERIOD) {
      SourcePosition pos =
          startIdx < tokens.size()
              ? src.positionAt(tokens.get(startIdx).start()).withIncludedFrom(includedFrom)
              : src.eofPosition().withIncludedFrom(includedFrom);
      diagnostics.error(pos, "Expected replacement pattern");
      return new RuleParseResult<>(false, null, idx);
    }

    boolean pseudoText = false;
    String partialWord = null;
    List<MatchToken> oldTokens;
    TextToken firstOld = tokens.get(idx);
    if (isPseudoDelimStartTokens(tokens, idx)) {
      pseudoText = true;
      int closeIdx = findClosingPseudoTokens(tokens, idx + 2);
      if (closeIdx < 0) {
        diagnostics.error(
            src.positionAt(firstOld.start()).withIncludedFrom(includedFrom),
            "Unterminated pseudo-text delimiter '=='");
        return new RuleParseResult<>(false, null, tokens.size());
      }
      oldTokens = extractMatchTokensFromTokens(tokens, idx + 2, closeIdx);
      if (oldTokens.isEmpty()) {
        diagnostics.error(
            src.positionAt(firstOld.start()).withIncludedFrom(includedFrom),
            "Replacement source pseudo-text must not be empty");
        return new RuleParseResult<>(false, null, closeIdx + 2);
      }
      partialWord =
          extractContiguousPseudoWord(
              oldTokens, containsInternalTriviaTokens(tokens, idx + 2, closeIdx));
      if (mode != MatchMode.EXACT) {
        if (partialWord == null) {
          diagnostics.error(
              src.positionAt(firstOld.start()).withIncludedFrom(includedFrom),
              mode + " requires a single text-word inside pseudo-text");
          return new RuleParseResult<>(false, null, closeIdx + 2);
        }
        oldTokens = List.of(new MatchToken(TextTokenKind.WORD, partialWord));
      }
      idx = skipTriviaTokens(tokens, closeIdx + 2);
    } else if (mode != MatchMode.EXACT) {
      diagnostics.error(
          src.positionAt(firstOld.start()).withIncludedFrom(includedFrom),
          mode + " requires a '==pseudo-text==' operand");
      return new RuleParseResult<>(false, null, idx);
    } else if (firstOld.kind() == TextTokenKind.STRING_LITERAL) {
      oldTokens = List.of(new MatchToken(TextTokenKind.STRING_LITERAL, firstOld.text()));
      idx = skipTriviaTokens(tokens, idx + 1);
    } else if (firstOld.kind() == TextTokenKind.WORD) {
      OperandScanResult<MatchToken> op = scanNonPseudoIdentifierTokens(tokens, idx);
      oldTokens = op.items();
      idx = skipTriviaTokens(tokens, op.nextIndex());
    } else if (isAdjacentSignedNumber(tokens, idx)) {
      oldTokens =
          List.of(
              new MatchToken(TextTokenKind.PUNCT, firstOld.text(), false),
              new MatchToken(TextTokenKind.WORD, tokens.get(idx + 1).text(), true));
      idx = skipTriviaTokens(tokens, idx + 2);
    } else {
      diagnostics.error(
          src.positionAt(firstOld.start()).withIncludedFrom(includedFrom),
          "Unexpected token '" + firstOld.text() + "' in REPLACING operand");
      return new RuleParseResult<>(false, null, idx);
    }

    if (idx >= tokens.size()
        || tokens.get(idx).kind() != TextTokenKind.WORD
        || !tokens.get(idx).text().equalsIgnoreCase("BY")) {
      SourcePosition pos =
          idx < tokens.size()
              ? src.positionAt(tokens.get(idx).start()).withIncludedFrom(includedFrom)
              : src.positionAt(firstOld.start()).withIncludedFrom(includedFrom);
      diagnostics.error(pos, "Expected 'BY' in replacement clause");
      return new RuleParseResult<>(false, null, idx);
    }
    TextToken byTok = tokens.get(idx);
    idx = skipTriviaTokens(tokens, idx + 1);

    if (idx >= tokens.size() || tokens.get(idx).kind() == TextTokenKind.PERIOD) {
      diagnostics.error(
          src.positionAt(byTok.start()).withIncludedFrom(includedFrom),
          "Expected replacement value after 'BY'");
      return new RuleParseResult<>(false, null, idx);
    }

    String newRawText;
    TextToken firstNew = tokens.get(idx);
    if (isPseudoDelimStartTokens(tokens, idx)) {
      int closeIdx = findClosingPseudoTokens(tokens, idx + 2);
      if (closeIdx < 0) {
        diagnostics.error(
            src.positionAt(firstNew.start()).withIncludedFrom(includedFrom),
            "Unterminated pseudo-text delimiter '=='");
        return new RuleParseResult<>(false, null, tokens.size());
      }
      List<MatchToken> newMatchTokens = extractMatchTokensFromTokens(tokens, idx + 2, closeIdx);
      String newSingleWord =
          extractContiguousPseudoWord(
              newMatchTokens, containsInternalTriviaTokens(tokens, idx + 2, closeIdx));
      if (mode != MatchMode.EXACT && !newMatchTokens.isEmpty() && newSingleWord == null) {
        diagnostics.error(
            src.positionAt(firstNew.start()).withIncludedFrom(includedFrom),
            mode + " replacement must be empty or a single text-word inside pseudo-text");
        return new RuleParseResult<>(false, null, closeIdx + 2);
      }
      newRawText =
          mode == MatchMode.EXACT
              ? joinPseudoTokens(tokens, idx + 2, closeIdx)
              : (newSingleWord != null ? newSingleWord : "");
      idx = closeIdx + 2;
    } else if (mode != MatchMode.EXACT) {
      diagnostics.error(
          src.positionAt(firstNew.start()).withIncludedFrom(includedFrom),
          mode + " replacement requires a '==pseudo-text==' operand");
      return new RuleParseResult<>(false, null, idx);
    } else if (firstNew.kind() == TextTokenKind.STRING_LITERAL) {
      newRawText = firstNew.text();
      idx = idx + 1;
    } else if (firstNew.kind() == TextTokenKind.WORD) {
      OperandScanResult<MatchToken> op = scanNonPseudoIdentifierTokens(tokens, idx);
      newRawText = joinRawTokens(tokens, idx, op.nextIndex());
      idx = op.nextIndex();
    } else if (isAdjacentSignedNumber(tokens, idx)) {
      newRawText = firstNew.text() + tokens.get(idx + 1).text();
      idx = idx + 2;
    } else {
      diagnostics.error(
          src.positionAt(firstNew.start()).withIncludedFrom(includedFrom),
          "Unexpected token '" + firstNew.text() + "' after 'BY'");
      return new RuleParseResult<>(false, null, idx);
    }

    return new RuleParseResult<>(
        true, new ReplaceRule(mode, pseudoText, oldTokens, newRawText, partialWord), idx);
  }

  private static boolean containsInternalTriviaTokens(
      List<TextToken> tokens, int start, int endExclusive) {
    int first = skipTriviaTokens(tokens, start);
    if (first >= endExclusive) {
      return false;
    }
    int last = endExclusive - 1;
    while (last > first && tokens.get(last).isTrivia()) {
      last--;
    }
    for (int i = first + 1; i < last; i++) {
      if (tokens.get(i).isTrivia()) {
        return true;
      }
    }
    return false;
  }

  private static boolean isAdjacentSignedNumber(List<TextToken> tokens, int idx) {
    if (idx + 1 >= tokens.size()) {
      return false;
    }
    TextToken signTok = tokens.get(idx);
    TextToken nextTok = tokens.get(idx + 1);
    return signTok.kind() == TextTokenKind.PUNCT
        && (signTok.text().equals("-") || signTok.text().equals("+"))
        && nextTok.kind() == TextTokenKind.WORD
        && nextTok.start() == signTok.end()
        && isUnsignedNumericWord(nextTok.text());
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

  private static OperandScanResult<MatchToken> scanNonPseudoIdentifierTokens(
      List<TextToken> tokens, int startIdx) {
    List<MatchToken> result = new ArrayList<>();
    TextToken base = tokens.get(startIdx);
    result.add(new MatchToken(base.kind(), base.text()));
    int idx = startIdx + 1;
    while (true) {
      int next = skipTriviaTokens(tokens, idx);
      if (next < tokens.size()
          && tokens.get(next).kind() == TextTokenKind.WORD
          && (tokens.get(next).text().equalsIgnoreCase("OF")
              || tokens.get(next).text().equalsIgnoreCase("IN"))) {
        int qualIdx = skipTriviaTokens(tokens, next + 1);
        if (qualIdx < tokens.size() && tokens.get(qualIdx).kind() == TextTokenKind.WORD) {
          result.add(new MatchToken(TextTokenKind.WORD, tokens.get(next).text()));
          result.add(new MatchToken(TextTokenKind.WORD, tokens.get(qualIdx).text()));
          idx = qualIdx + 1;
          continue;
        }
      }
      if (next < tokens.size()
          && tokens.get(next).kind() == TextTokenKind.PUNCT
          && tokens.get(next).text().equals("(")) {
        int depth = 1;
        result.add(new MatchToken(TextTokenKind.PUNCT, "("));
        int p = next + 1;
        boolean prevCanLeadSign = false;
        boolean prevWasValueEnding = false;
        boolean sawTriviaSincePrev = false;
        while (p < tokens.size() && depth > 0) {
          TextToken t = tokens.get(p);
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

  private static boolean isPseudoDelimStartTokens(List<TextToken> tokens, int idx) {
    return idx + 1 < tokens.size()
        && isSingleEq(tokens.get(idx).kind(), tokens.get(idx).text())
        && isSingleEq(tokens.get(idx + 1).kind(), tokens.get(idx + 1).text());
  }

  private static int countAdjacentEqualsTokens(List<TextToken> tokens, int idx) {
    int count = 0;
    while (idx + count < tokens.size()
        && isSingleEq(tokens.get(idx + count).kind(), tokens.get(idx + count).text())) {
      count++;
    }
    return count;
  }

  private static int findClosingPseudoTokens(List<TextToken> tokens, int contentStart) {
    int k = contentStart;
    while (k < tokens.size()) {
      TextToken tok = tokens.get(k);
      if (tok.kind() == TextTokenKind.PUNCT && (tok.text().equals("<") || tok.text().equals(">"))) {
        int eqCount = countAdjacentEqualsTokens(tokens, k + 1);
        if (eqCount >= 2) {
          return (eqCount % 2 == 0) ? (k + 1) : (k + 2);
        }
        k++;
        continue;
      }
      if (isSingleEq(tok.kind(), tok.text())) {
        int eqCount = countAdjacentEqualsTokens(tokens, k);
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

  private static List<MatchToken> extractMatchTokensFromTokens(
      List<TextToken> tokens, int start, int endExclusive) {
    List<MatchToken> result = new ArrayList<>();
    boolean prevCanLeadSign = false;
    boolean prevWasValueEnding = false;
    boolean sawTriviaSincePrev = true;
    for (int i = start; i < endExclusive; i++) {
      TextToken t = tokens.get(i);
      if (t.isTrivia()) {
        sawTriviaSincePrev = true;
        continue;
      }
      TextTokenKind kind = t.kind();
      String text = t.text();
      // Merge adjacent '<'/'=' or '>'/'=' kept split during scan for multi-'=' pseudo-text parsing.
      if (kind == TextTokenKind.PUNCT
          && (text.equals("<") || text.equals(">"))
          && i + 1 < endExclusive
          && isSingleEq(tokens.get(i + 1).kind(), tokens.get(i + 1).text())) {
        text = text + "=";
        i++;
      }
      boolean requireAdjacent =
          !sawTriviaSincePrev && prevCanLeadSign && kind == TextTokenKind.WORD;
      result.add(new MatchToken(kind, text, requireAdjacent));
      boolean canLeadSign = isSignPunct(kind, text) && (sawTriviaSincePrev || !prevWasValueEnding);
      prevCanLeadSign = canLeadSign;
      prevWasValueEnding = isValueEndingToken(kind, text);
      sawTriviaSincePrev = false;
    }
    return result;
  }

  private static String joinPseudoTokens(List<TextToken> tokens, int start, int endExclusive) {
    StringBuilder sb = new StringBuilder();
    for (int i = start; i < endExclusive; i++) {
      sb.append(tokens.get(i).text());
    }
    return sb.toString().trim();
  }

  private static String joinRawTokens(List<TextToken> tokens, int start, int endExclusive) {
    StringBuilder sb = new StringBuilder();
    for (int i = start; i < endExclusive; i++) {
      sb.append(tokens.get(i).text());
    }
    return sb.toString().trim();
  }

  private static int skipTriviaTokens(List<TextToken> tokens, int idx) {
    while (idx < tokens.size() && tokens.get(idx).isTrivia()) {
      idx++;
    }
    return idx;
  }

  private static int recoverAfterPeriodTokens(List<TextToken> tokens, int idx) {
    while (idx < tokens.size()) {
      if (tokens.get(idx).kind() == TextTokenKind.PERIOD) {
        return idx + 1;
      }
      idx++;
    }
    return idx;
  }

  private static String extractNameOrLiteral(TextToken tok) {
    if (tok.kind() == TextTokenKind.WORD) {
      return tok.text();
    }
    if (tok.kind() == TextTokenKind.STRING_LITERAL) {
      return unquoteLiteral(tok.text());
    }
    return null;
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
      List<ExpandedPiece> pieces, DiagnosticBag diagnostics) {
    Deque<List<ReplaceRule>> replaceStack = new ArrayDeque<>();
    List<ExpandedPiece> out = new ArrayList<>(pieces.size());
    boolean checkGlue = false;
    boolean spaceAfterBinarySign = false;
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece piece = pieces.get(i);
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("REPLACE")) {
        i = parseAndApplyReplaceDirective(pieces, i, replaceStack, diagnostics);
        checkGlue = true;
        spaceAfterBinarySign = false;
        continue;
      }

      if (piece.isTrivia()) {
        if (checkGlue
            && piece.kind() == TextTokenKind.SEPARATOR
            && !out.isEmpty()
            && out.get(out.size() - 1).kind() == TextTokenKind.SEPARATOR) {
          out.add(glueSpacePiece(piece));
        }
        out.add(piece);
        checkGlue = false;
        spaceAfterBinarySign = false;
        i++;
        continue;
      }

      if (replaceStack.isEmpty()) {
        if (spaceAfterBinarySign
            && piece.kind() == TextTokenKind.WORD
            && !piece.text().isEmpty()
            && Character.isDigit(piece.text().charAt(0))) {
          out.add(glueSpacePiece(piece));
        } else if (checkGlue && !out.isEmpty() && wouldGlueTokens(out.get(out.size() - 1), piece)) {
          out.add(glueSpacePiece(piece));
        }
        out.add(piece);
        checkGlue = false;
        spaceAfterBinarySign = false;
        i++;
        continue;
      }

      List<ReplaceRule> activeRules = flattenReplaceStack(replaceStack);
      MatchOutcome outcome = tryMatchRules(pieces, i, activeRules);
      if (outcome != null) {
        int beforeSize = out.size();
        emitReplacement(outcome, piece, out);
        boolean insertedLeftSpace = false;
        if (out.size() > beforeSize
            && beforeSize > 0
            && wouldGlueTokens(out.get(beforeSize - 1), out.get(beforeSize))) {
          out.add(beforeSize, glueSpacePiece(out.get(beforeSize)));
          insertedLeftSpace = true;
        }
        checkGlue = true;
        spaceAfterBinarySign =
            insertedLeftSpace
                && out.size() > beforeSize
                && isSignPunct(out.get(out.size() - 1).kind(), out.get(out.size() - 1).text());
        i = outcome.nextIndex();
      } else {
        if (spaceAfterBinarySign
            && piece.kind() == TextTokenKind.WORD
            && !piece.text().isEmpty()
            && Character.isDigit(piece.text().charAt(0))) {
          out.add(glueSpacePiece(piece));
        } else if (checkGlue && !out.isEmpty() && wouldGlueTokens(out.get(out.size() - 1), piece)) {
          out.add(glueSpacePiece(piece));
        }
        out.add(piece);
        checkGlue = false;
        spaceAfterBinarySign = false;
        i++;
      }
    }
    return out;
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
      RuleParseResult<ExpandedPiece> rr = parseReplaceRuleFromPieces(pieces, idx, diagnostics);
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

  private static RuleParseResult<ExpandedPiece> parseReplaceRuleFromPieces(
      List<ExpandedPiece> pieces, int startIdx, DiagnosticBag diagnostics) {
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
              : pieces.get(pieces.size() - 1).startPosition();
      diagnostics.error(pos, "Expected replacement pattern in REPLACE statement");
      return new RuleParseResult<>(false, null, idx);
    }

    ExpandedPiece firstOld = pieces.get(idx);
    if (!isPseudoDelimStartPieces(pieces, idx)) {
      diagnostics.error(
          firstOld.startPosition(), "REPLACE statement requires '==pseudo-text==' operands");
      return new RuleParseResult<>(false, null, idx);
    }

    int closeOld = findClosingPseudoPieces(pieces, idx + 2);
    if (closeOld < 0) {
      diagnostics.error(firstOld.startPosition(), "Unterminated pseudo-text delimiter '=='");
      return new RuleParseResult<>(false, null, pieces.size());
    }
    List<MatchToken> oldTokens = extractMatchTokensFromPieces(pieces, idx + 2, closeOld);
    if (oldTokens.isEmpty()) {
      diagnostics.error(firstOld.startPosition(), "REPLACE source pseudo-text must not be empty");
      return new RuleParseResult<>(false, null, closeOld + 2);
    }
    String oldSingleWord =
        extractContiguousPseudoWord(
            oldTokens, containsInternalTriviaPieces(pieces, idx + 2, closeOld));
    if (mode != MatchMode.EXACT) {
      if (oldSingleWord == null) {
        diagnostics.error(
            firstOld.startPosition(), mode + " requires a single text-word inside pseudo-text");
        return new RuleParseResult<>(false, null, closeOld + 2);
      }
      oldTokens = List.of(new MatchToken(TextTokenKind.WORD, oldSingleWord));
    }

    idx = skipTriviaPieces(pieces, closeOld + 2);
    if (idx >= pieces.size()
        || pieces.get(idx).kind() != TextTokenKind.WORD
        || !pieces.get(idx).text().equalsIgnoreCase("BY")) {
      SourcePosition pos =
          idx < pieces.size() ? pieces.get(idx).startPosition() : firstOld.startPosition();
      diagnostics.error(pos, "Expected 'BY' in REPLACE statement");
      return new RuleParseResult<>(false, null, idx);
    }
    ExpandedPiece byPiece = pieces.get(idx);
    idx = skipTriviaPieces(pieces, idx + 1);

    if (idx >= pieces.size() || !isPseudoDelimStartPieces(pieces, idx)) {
      SourcePosition pos =
          idx < pieces.size() ? pieces.get(idx).startPosition() : byPiece.startPosition();
      diagnostics.error(pos, "Expected '==pseudo-text==' after 'BY' in REPLACE statement");
      return new RuleParseResult<>(false, null, idx);
    }

    ExpandedPiece firstNew = pieces.get(idx);
    int closeNew = findClosingPseudoPieces(pieces, idx + 2);
    if (closeNew < 0) {
      diagnostics.error(firstNew.startPosition(), "Unterminated pseudo-text delimiter '=='");
      return new RuleParseResult<>(false, null, pieces.size());
    }
    List<MatchToken> newTokens = extractMatchTokensFromPieces(pieces, idx + 2, closeNew);
    String newSingleWord =
        extractContiguousPseudoWord(
            newTokens, containsInternalTriviaPieces(pieces, idx + 2, closeNew));
    if (mode != MatchMode.EXACT && !newTokens.isEmpty() && newSingleWord == null) {
      diagnostics.error(
          firstNew.startPosition(),
          mode + " replacement must be empty or a single text-word inside pseudo-text");
      return new RuleParseResult<>(false, null, closeNew + 2);
    }
    String newRawText =
        mode == MatchMode.EXACT
            ? joinPseudoPieces(pieces, idx + 2, closeNew)
            : (newSingleWord != null ? newSingleWord : "");
    return new RuleParseResult<>(
        true, new ReplaceRule(mode, true, oldTokens, newRawText, oldSingleWord), closeNew + 2);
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
      if (kind == TextTokenKind.PUNCT
          && (text.equals("<") || text.equals(">"))
          && i + 1 < endExclusive
          && isSingleEq(pieces.get(i + 1).kind(), pieces.get(i + 1).text())) {
        text = text + "=";
        i++;
      }
      boolean requireAdjacent =
          !sawTriviaSincePrev && prevCanLeadSign && kind == TextTokenKind.WORD;
      result.add(new MatchToken(kind, text, requireAdjacent));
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

  private record MatchOutcome(String replacementText, int nextIndex) {}

  private static List<ExpandedPiece> applyRules(
      List<ExpandedPiece> pieces, List<ReplaceRule> rules) {
    List<ExpandedPiece> out = new ArrayList<>(pieces.size());
    boolean checkGlue = false;
    boolean spaceAfterBinarySign = false;
    int i = 0;
    while (i < pieces.size()) {
      ExpandedPiece piece = pieces.get(i);
      // Preserve child REPLACE directive headers untouched under outer COPY ... REPLACING.
      if (piece.kind() == TextTokenKind.WORD && piece.text().equalsIgnoreCase("REPLACE")) {
        if (checkGlue && !out.isEmpty() && wouldGlueTokens(out.get(out.size() - 1), piece)) {
          out.add(glueSpacePiece(piece));
        }
        int next = skipReplaceDirectivePieces(pieces, i);
        for (int k = i; k < next; k++) {
          out.add(pieces.get(k));
        }
        checkGlue = false;
        spaceAfterBinarySign = false;
        i = next;
        continue;
      }
      if (piece.isTrivia()) {
        if (checkGlue
            && piece.kind() == TextTokenKind.SEPARATOR
            && !out.isEmpty()
            && out.get(out.size() - 1).kind() == TextTokenKind.SEPARATOR) {
          out.add(glueSpacePiece(piece));
        }
        out.add(piece);
        checkGlue = false;
        spaceAfterBinarySign = false;
        i++;
        continue;
      }
      MatchOutcome outcome = tryMatchRules(pieces, i, rules);
      if (outcome != null) {
        int beforeSize = out.size();
        emitReplacement(outcome, piece, out);
        boolean insertedLeftSpace = false;
        if (out.size() > beforeSize
            && beforeSize > 0
            && wouldGlueTokens(out.get(beforeSize - 1), out.get(beforeSize))) {
          out.add(beforeSize, glueSpacePiece(out.get(beforeSize)));
          insertedLeftSpace = true;
        }
        checkGlue = true;
        spaceAfterBinarySign =
            insertedLeftSpace
                && out.size() > beforeSize
                && isSignPunct(out.get(out.size() - 1).kind(), out.get(out.size() - 1).text());
        i = outcome.nextIndex();
      } else {
        if (spaceAfterBinarySign
            && piece.kind() == TextTokenKind.WORD
            && !piece.text().isEmpty()
            && Character.isDigit(piece.text().charAt(0))) {
          out.add(glueSpacePiece(piece));
        } else if (checkGlue && !out.isEmpty() && wouldGlueTokens(out.get(out.size() - 1), piece)) {
          out.add(glueSpacePiece(piece));
        }
        out.add(piece);
        checkGlue = false;
        spaceAfterBinarySign = false;
        i++;
      }
    }
    return out;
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
        return new MatchOutcome(rule.newRawText() + word.substring(oldWord.length()), index + 1);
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
            word.substring(0, word.length() - oldWord.length()) + rule.newRawText(), index + 1);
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
      if (pIdx >= pieces.size() || !tokenMatches(pieces.get(pIdx), expected)) {
        matched = false;
        break;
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
      return new MatchOutcome(rule.newRawText(), lastMatchedIdx + 1);
    }

    // Pseudo-text partial-word fallback (e.g. ==:TAG:-== BY ==WS-==, ==-IN== BY ==-OUT==).
    if (rule.pseudoText() && rule.partialWord() != null && first.kind() == TextTokenKind.WORD) {
      String oldWord = rule.partialWord();
      if (isPartialWordEligible(oldWord)) {
        String replaced = replacePartialWord(first.text(), oldWord, rule.newRawText());
        if (replaced != null) {
          return new MatchOutcome(replaced, index + 1);
        }
      }
    }

    return null;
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
    boolean freeFmt = anchorPiece.startFreeFormat();
    // Always re-scan synthesized text so downstream REPLACE sees tokens (even from
    // LEADING/TRAILING).
    List<TextToken> scanned = scanString(text);
    int curLine = anchorPos.line();
    int curCol = anchorPos.column();
    for (TextToken tok : scanned) {
      String tokText = tok.text();
      SourcePosition tokPos =
          new SourcePosition(anchorPos.sourceName(), curLine, curCol, anchorPos.includedFrom());
      out.add(new SynthPiece(tokText, tokPos, freeFmt, tok.kind()));
      for (int k = 0; k < tokText.length(); k++) {
        if (tokText.charAt(k) == '\n') {
          curLine++;
          curCol = freeFmt ? 1 : SourcePreprocessor.AREA_A_START;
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
