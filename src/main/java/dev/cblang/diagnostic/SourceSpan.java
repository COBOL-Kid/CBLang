package dev.cblang.diagnostic;

import java.util.Objects;

public record SourceSpan(
    String sourceName,
    int startLine,
    int startColumn,
    int endLine,
    int endColumn,
    SourcePosition includedFrom) {
  public SourceSpan {
    Objects.requireNonNull(sourceName, "sourceName");
    if (startLine < 1) {
      throw new IllegalArgumentException("startLine must be >= 1, got " + startLine);
    }
    if (startColumn < 1) {
      throw new IllegalArgumentException("startColumn must be >= 1, got " + startColumn);
    }
    if (endLine < 1) {
      throw new IllegalArgumentException("endLine must be >= 1, got " + endLine);
    }
    if (endColumn < 1) {
      throw new IllegalArgumentException("endColumn must be >= 1, got " + endColumn);
    }
    // Multi-line spans (e.g. COBOL '-' continuations) may have endColumn < startColumn.
    if (endLine < startLine || (endLine == startLine && endColumn < startColumn)) {
      throw new IllegalArgumentException(
          "End position ("
              + endLine
              + ":"
              + endColumn
              + ") precedes start position ("
              + startLine
              + ":"
              + startColumn
              + ")");
    }
  }

  public SourceSpan(String sourceName, int startLine, int startColumn, int endLine, int endColumn) {
    this(sourceName, startLine, startColumn, endLine, endColumn, null);
  }

  public SourcePosition start() {
    return new SourcePosition(sourceName, startLine, startColumn, includedFrom);
  }

  public SourcePosition end() {
    return new SourcePosition(sourceName, endLine, endColumn, includedFrom);
  }

  public static SourceSpan point(SourcePosition pos) {
    Objects.requireNonNull(pos, "pos");
    return new SourceSpan(
        pos.sourceName(), pos.line(), pos.column(), pos.line(), pos.column(), pos.includedFrom());
  }

  public static SourceSpan of(SourcePosition start, SourcePosition end) {
    Objects.requireNonNull(start, "start");
    Objects.requireNonNull(end, "end");
    if (!start.sourceName().equals(end.sourceName())) {
      throw new IllegalArgumentException(
          "Mismatched source names: '" + start.sourceName() + "' vs '" + end.sourceName() + "'");
    }
    if (!Objects.equals(start.includedFrom(), end.includedFrom())) {
      throw new IllegalArgumentException(
          "Mismatched include origins for '"
              + start.sourceName()
              + "': "
              + start.includedFrom()
              + " vs "
              + end.includedFrom());
    }
    return new SourceSpan(
        start.sourceName(),
        start.line(),
        start.column(),
        end.line(),
        end.column(),
        start.includedFrom());
  }
}
