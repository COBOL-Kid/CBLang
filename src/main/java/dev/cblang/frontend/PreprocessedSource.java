package dev.cblang.frontend;

import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public final class PreprocessedSource {
  private final String sourceName;
  private final String text;
  private final int[] lines;
  private final int[] columns;
  private final boolean[] freeFormat;
  private final SourcePosition eofPosition;

  public PreprocessedSource(
      String sourceName, String text, int[] lines, int[] columns, SourcePosition eofPosition) {
    this(
        sourceName,
        text,
        lines,
        columns,
        text != null ? new boolean[text.length()] : null,
        eofPosition,
        true);
  }

  public PreprocessedSource(
      String sourceName,
      String text,
      int[] lines,
      int[] columns,
      boolean[] freeFormat,
      SourcePosition eofPosition) {
    this(sourceName, text, lines, columns, freeFormat, eofPosition, true);
  }

  // Allows SourcePreprocessor to hand off freshly copied arrays without a second clone.
  PreprocessedSource(
      String sourceName,
      String text,
      int[] lines,
      int[] columns,
      boolean[] freeFormat,
      SourcePosition eofPosition,
      boolean cloneArrays) {
    Objects.requireNonNull(sourceName, "sourceName");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(lines, "lines");
    Objects.requireNonNull(columns, "columns");
    Objects.requireNonNull(freeFormat, "freeFormat");
    Objects.requireNonNull(eofPosition, "eofPosition");

    int[] lineData = cloneArrays ? lines.clone() : lines;
    int[] columnData = cloneArrays ? columns.clone() : columns;
    boolean[] freeFormatData = cloneArrays ? freeFormat.clone() : freeFormat;
    int len = text.length();
    if (lineData.length != len || columnData.length != len || freeFormatData.length != len) {
      throw new IllegalArgumentException(
          "Coordinate array lengths ("
              + lineData.length
              + ", "
              + columnData.length
              + ", "
              + freeFormatData.length
              + ") must match text length ("
              + len
              + ")");
    }
    if (!eofPosition.sourceName().equals(sourceName)) {
      throw new IllegalArgumentException(
          "eofPosition sourceName '"
              + eofPosition.sourceName()
              + "' must match sourceName '"
              + sourceName
              + "'");
    }
    for (int i = 0; i < len; i++) {
      int line = lineData[i];
      int col = columnData[i];
      if (line < 1 || col < 1) {
        throw new IllegalArgumentException(
            "Coordinates must be >= 1 at index " + i + ", got (" + line + ", " + col + ")");
      }
      if (i > 0) {
        int prevLine = lineData[i - 1];
        int prevCol = columnData[i - 1];
        if (line < prevLine || (line == prevLine && col < prevCol)) {
          throw new IllegalArgumentException(
              "Coordinates must be monotonically non-decreasing at index "
                  + i
                  + ": ("
                  + prevLine
                  + ":"
                  + prevCol
                  + ") -> ("
                  + line
                  + ":"
                  + col
                  + ")");
        }
      }
    }

    this.sourceName = sourceName;
    this.text = text;
    this.lines = lineData;
    this.columns = columnData;
    this.freeFormat = freeFormatData;
    this.eofPosition = eofPosition;
  }

  public String sourceName() {
    return sourceName;
  }

  public String text() {
    return text;
  }

  public int length() {
    return text.length();
  }

  public boolean isEmpty() {
    return text.isEmpty();
  }

  public char charAt(int index) {
    return text.charAt(index);
  }

  public int lineAt(int index) {
    return lines[index];
  }

  public int columnAt(int index) {
    return columns[index];
  }

  public boolean isFreeFormatAt(int index) {
    return freeFormat[index];
  }

  public SourcePosition positionAt(int index) {
    return new SourcePosition(sourceName, lines[index], columns[index]);
  }

  public String substring(int startIndex, int endIndexExclusive) {
    return text.substring(startIndex, endIndexExclusive);
  }

  public SourceSpan span(int startIndex, int endIndexExclusive) {
    int len = text.length();
    if (startIndex < 0 || endIndexExclusive < 0 || startIndex > len || endIndexExclusive > len) {
      throw new IndexOutOfBoundsException(
          "Span range ["
              + startIndex
              + ", "
              + endIndexExclusive
              + ") out of bounds for length "
              + len);
    }
    if (startIndex >= endIndexExclusive) {
      throw new IllegalArgumentException(
          "Span range must be non-empty: [" + startIndex + ", " + endIndexExclusive + ")");
    }
    int last = endIndexExclusive - 1;
    return new SourceSpan(
        sourceName, lines[startIndex], columns[startIndex], lines[last], columns[last]);
  }

  public SourcePosition eofPosition() {
    return eofPosition;
  }
}
