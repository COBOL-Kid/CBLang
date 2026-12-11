package dev.cblang.frontend;

import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public final class PreprocessedSource {
  public record Segment(int startOffset, String sourceName, SourcePosition includedFrom) {
    public Segment {
      if (startOffset < 0) {
        throw new IllegalArgumentException("startOffset must be >= 0, got " + startOffset);
      }
      Objects.requireNonNull(sourceName, "sourceName");
    }
  }

  private final String sourceName;
  private final String text;
  private final int[] lines;
  private final int[] columns;
  private final boolean[] freeFormat;
  private final SourcePosition eofPosition;
  private final Segment[] segments;

  public PreprocessedSource(
      String sourceName, String text, int[] lines, int[] columns, SourcePosition eofPosition) {
    this(
        sourceName,
        text,
        lines,
        columns,
        text != null ? new boolean[text.length()] : null,
        eofPosition,
        null,
        true);
  }

  public PreprocessedSource(
      String sourceName,
      String text,
      int[] lines,
      int[] columns,
      boolean[] freeFormat,
      SourcePosition eofPosition) {
    this(sourceName, text, lines, columns, freeFormat, eofPosition, null, true);
  }

  public PreprocessedSource(
      String sourceName,
      String text,
      int[] lines,
      int[] columns,
      boolean[] freeFormat,
      SourcePosition eofPosition,
      List<Segment> segments) {
    this(
        sourceName,
        text,
        lines,
        columns,
        freeFormat,
        eofPosition,
        Objects.requireNonNull(segments, "segments"),
        true);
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
    this(sourceName, text, lines, columns, freeFormat, eofPosition, null, cloneArrays);
  }

  PreprocessedSource(
      String sourceName,
      String text,
      int[] lines,
      int[] columns,
      boolean[] freeFormat,
      SourcePosition eofPosition,
      List<Segment> segments,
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

    Segment[] segArray = null;
    if (segments != null) {
      segArray = new Segment[segments.size()];
      for (int i = 0; i < segArray.length; i++) {
        segArray[i] = Objects.requireNonNull(segments.get(i), "segments[" + i + "]");
      }
      if (len == 0) {
        if (segArray.length > 1 || (segArray.length == 1 && segArray[0].startOffset() != 0)) {
          throw new IllegalArgumentException(
              "Segments for empty text must be empty or a single segment at offset 0");
        }
      } else {
        if (segArray.length == 0) {
          throw new IllegalArgumentException("Non-empty text requires at least one segment");
        }
        if (segArray[0].startOffset() != 0) {
          throw new IllegalArgumentException(
              "First segment must start at offset 0, got " + segArray[0].startOffset());
        }
        for (int k = 1; k < segArray.length; k++) {
          int prevOff = segArray[k - 1].startOffset();
          int currOff = segArray[k].startOffset();
          if (currOff <= prevOff || currOff >= len) {
            throw new IllegalArgumentException(
                "Segment startOffset must be strictly increasing and < "
                    + len
                    + " at index "
                    + k
                    + ": "
                    + prevOff
                    + " -> "
                    + currOff);
          }
        }
      }
    }

    int segIdx = 0;
    for (int i = 0; i < len; i++) {
      int line = lineData[i];
      int col = columnData[i];
      if (line < 1 || col < 1) {
        throw new IllegalArgumentException(
            "Coordinates must be >= 1 at index " + i + ", got (" + line + ", " + col + ")");
      }
      boolean atSegmentStart = false;
      if (segArray != null
          && segIdx + 1 < segArray.length
          && i == segArray[segIdx + 1].startOffset()) {
        segIdx++;
        atSegmentStart = true;
      }
      if (i > 0 && !atSegmentStart) {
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
    this.segments = segArray;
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

  public List<Segment> segments() {
    if (segments != null) {
      return List.of(segments);
    }
    return text.isEmpty() ? List.of() : List.of(new Segment(0, sourceName, null));
  }

  private int segmentIndexAt(int index) {
    int lo = 0;
    int hi = segments.length - 1;
    while (lo <= hi) {
      int mid = (lo + hi) >>> 1;
      if (segments[mid].startOffset() <= index) {
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    return hi;
  }

  public SourcePosition positionAt(int index) {
    int line = lines[index];
    int col = columns[index];
    if (segments == null) {
      return new SourcePosition(sourceName, line, col);
    }
    Segment seg = segments[segmentIndexAt(index)];
    return new SourcePosition(seg.sourceName(), line, col, seg.includedFrom());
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
    if (segments == null) {
      return new SourceSpan(
          sourceName, lines[startIndex], columns[startIndex], lines[last], columns[last]);
    }
    int startSegIdx = segmentIndexAt(startIndex);
    int endSegIdx = segmentIndexAt(last);
    Segment startSeg = segments[startSegIdx];
    if (startSegIdx == endSegIdx) {
      return new SourceSpan(
          startSeg.sourceName(),
          lines[startIndex],
          columns[startIndex],
          lines[last],
          columns[last],
          startSeg.includedFrom());
    }
    // Cross-segment span (e.g. free-format '&' string concatenation across a COPY boundary):
    // clamp to the end of startIndex's segment so coordinates remain valid and monotonic.
    int segLast = segments[startSegIdx + 1].startOffset() - 1;
    return new SourceSpan(
        startSeg.sourceName(),
        lines[startIndex],
        columns[startIndex],
        lines[segLast],
        columns[segLast],
        startSeg.includedFrom());
  }

  public SourcePosition eofPosition() {
    return eofPosition;
  }
}
