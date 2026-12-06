package dev.cblang.frontend;

import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class FixedFormatPreprocessor {
    public static final int INDICATOR_COLUMN = 7;
    public static final int AREA_A_START = 8;
    public static final int AREA_A_END = 11;
    public static final int AREA_B_START = 12;
    public static final int AREA_B_END = 72;

    private static final int AREA_A_WIDTH = AREA_A_END - AREA_A_START + 1;

    private FixedFormatPreprocessor() {}

    public static PreprocessedSource preprocess(
            String sourceName, String rawSource, DiagnosticBag diagnostics) {
        Objects.requireNonNull(sourceName, "sourceName");
        Objects.requireNonNull(rawSource, "rawSource");
        Objects.requireNonNull(diagnostics, "diagnostics");

        SplitLines split = splitLines(rawSource);
        List<String> physicalLines = split.lines();
        SourcePosition eofPosition = computeEofPosition(sourceName, physicalLines, split.endsWithLineTerminator());
        SourceBuilder buf = new SourceBuilder(rawSource.length());

        boolean hasActiveLine = false;
        int activeLineNum = 0;
        int activeLineEndCol = 0;
        char openQuote = 0;
        char col72ClosingQuote = 0;
        int lastNonSpaceBufLen = 0;

        for (int idx = 0; idx < physicalLines.size(); idx++) {
            int lineNum = idx + 1;
            String rawLine = physicalLines.get(idx);
            if (rawLine.length() < INDICATOR_COLUMN) {
                continue;
            }

            char indicator = rawLine.charAt(INDICATOR_COLUMN - 1);
            // Strip columns 1-6 and 73+ before checking blankness or open string literals.
            String code = rawLine.length() > INDICATOR_COLUMN
                    ? rawLine.substring(INDICATOR_COLUMN, Math.min(rawLine.length(), AREA_B_END))
                    : "";

            switch (indicator) {
                case '*', '/', 'D', 'd' -> {
                    // Comment and debug lines are ignored without disrupting active continuations.
                }
                case ' ' -> {
                    if (isAllSpaces(code)) {
                        continue;
                    }
                    if (hasActiveLine) {
                        buf.append('\n', activeLineNum, activeLineEndCol + 1);
                    }
                    for (int i = 0; i < code.length(); i++) {
                        char ch = code.charAt(i);
                        buf.append(ch, lineNum, AREA_A_START + i);
                        if (!isBlankChar(ch)) {
                            lastNonSpaceBufLen = buf.length();
                        }
                    }
                    hasActiveLine = true;
                    activeLineNum = lineNum;
                    activeLineEndCol = INDICATOR_COLUMN + code.length();
                    QuoteState qs = updateQuoteState((char) 0, code, 0);
                    openQuote = qs.openQuote();
                    col72ClosingQuote = qs.col72ClosingQuote();
                }
                case '-' -> {
                    if (!hasActiveLine) {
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
                            String msg = firstAll == -1
                                    ? "Missing opening quote (" + openQuote
                                            + ") on continuation line for unclosed string literal"
                                    : "Expected opening quote (" + openQuote
                                            + ") on continuation line, found '"
                                            + formatChar(code.charAt(firstAll)) + "'";
                            diagnostics.error(new SourcePosition(sourceName, lineNum, errCol), msg);
                            continue;
                        }

                        // ANSI COBOL-85: unclosed continued string literal implicitly pads through col 72.
                        for (int col = activeLineEndCol + 1; col <= AREA_B_END; col++) {
                            buf.append(' ', activeLineNum, col);
                        }
                        for (int i = firstAll + 1; i < code.length(); i++) {
                            char ch = code.charAt(i);
                            buf.append(ch, lineNum, AREA_A_START + i);
                            if (!isBlankChar(ch)) {
                                lastNonSpaceBufLen = buf.length();
                            }
                        }
                        activeLineNum = lineNum;
                        activeLineEndCol = INDICATOR_COLUMN + code.length();
                        QuoteState qs = updateQuoteState(openQuote, code, firstAll + 1);
                        openQuote = qs.openQuote();
                        col72ClosingQuote = qs.col72ClosingQuote();
                    } else if (col72ClosingQuote != 0
                            && firstAll != -1
                            && code.charAt(firstAll) == col72ClosingQuote) {
                        if (firstAll + 1 < code.length() && code.charAt(firstAll + 1) == col72ClosingQuote) {
                            // ANSI COBOL-85: doubled quote split across col 72 and continuation opener (e.g. ...A" + - ""B").
                            for (int i = firstAll + 1; i < code.length(); i++) {
                                char ch = code.charAt(i);
                                buf.append(ch, lineNum, AREA_A_START + i);
                                if (!isBlankChar(ch)) {
                                    lastNonSpaceBufLen = buf.length();
                                }
                            }
                            activeLineNum = lineNum;
                            activeLineEndCol = INDICATOR_COLUMN + code.length();
                            QuoteState qs = updateQuoteState(col72ClosingQuote, code, firstAll + 2);
                            openQuote = qs.openQuote();
                            col72ClosingQuote = qs.col72ClosingQuote();
                        } else {
                            diagnostics.error(
                                    new SourcePosition(sourceName, lineNum, AREA_A_START + firstAll),
                                    "Expected doubled quote (" + col72ClosingQuote + col72ClosingQuote
                                            + ") on continuation line after quote in column 72");
                            col72ClosingQuote = 0;
                            continue;
                        }
                    } else {
                        if (firstAll == -1) {
                            continue;
                        }
                        if (lastNonSpaceBufLen > 0) {
                            char prevChar = buf.charAt(lastNonSpaceBufLen - 1);
                            char nextChar = code.charAt(firstAll);
                            if ((prevChar == '"' || prevChar == '\'') && nextChar == prevChar) {
                                diagnostics.error(
                                        new SourcePosition(sourceName, lineNum, AREA_A_START + firstAll),
                                        "Cannot continue closed string literal with '" + nextChar + "'");
                                col72ClosingQuote = 0;
                                continue;
                            }
                        }
                        buf.truncate(lastNonSpaceBufLen);
                        for (int i = firstAll; i < code.length(); i++) {
                            char ch = code.charAt(i);
                            buf.append(ch, lineNum, AREA_A_START + i);
                            if (!isBlankChar(ch)) {
                                lastNonSpaceBufLen = buf.length();
                            }
                        }
                        activeLineNum = lineNum;
                        activeLineEndCol = INDICATOR_COLUMN + code.length();
                        QuoteState qs = updateQuoteState((char) 0, code, firstAll);
                        openQuote = qs.openQuote();
                        col72ClosingQuote = qs.col72ClosingQuote();
                    }
                }
                default -> diagnostics.error(
                        new SourcePosition(sourceName, lineNum, INDICATOR_COLUMN),
                        "Invalid indicator character '" + formatChar(indicator) + "' in column 7");
            }
        }

        return buf.build(sourceName, eofPosition);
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
        private int size;

        SourceBuilder(int initialCapacity) {
            int cap = Math.max(16, initialCapacity);
            this.text = new StringBuilder(cap);
            this.lines = new int[cap];
            this.columns = new int[cap];
        }

        void append(char ch, int line, int column) {
            if (size == lines.length) {
                int nextCap = lines.length * 2;
                lines = Arrays.copyOf(lines, nextCap);
                columns = Arrays.copyOf(columns, nextCap);
            }
            text.append(ch);
            lines[size] = line;
            columns[size] = column;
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
                    eofPosition,
                    false);
        }
    }
}
