package dev.cblang.diagnostic;

import java.util.Objects;

public record SourcePosition(String sourceName, int line, int column, SourcePosition includedFrom) {
  public SourcePosition {
    Objects.requireNonNull(sourceName, "sourceName");
    if (line < 1) {
      throw new IllegalArgumentException("line must be >= 1, got " + line);
    }
    if (column < 1) {
      throw new IllegalArgumentException("column must be >= 1, got " + column);
    }
  }

  public SourcePosition(String sourceName, int line, int column) {
    this(sourceName, line, column, null);
  }

  public SourcePosition withIncludedFrom(SourcePosition parent) {
    return new SourcePosition(sourceName, line, column, parent);
  }
}
