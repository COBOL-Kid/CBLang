package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record OpenStmt(List<OpenEntry> entries, SourceSpan span) implements Statement {
  public record OpenEntry(OpenMode mode, String fileName, SourceSpan span) {
    public OpenEntry {
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(fileName, "fileName");
      if (fileName.isBlank()) {
        throw new IllegalArgumentException("fileName must not be blank");
      }
      Objects.requireNonNull(span, "span");
    }
  }

  public OpenStmt {
    Objects.requireNonNull(entries, "entries");
    Objects.requireNonNull(span, "span");
    entries = List.copyOf(entries);
    if (entries.isEmpty()) {
      throw new IllegalArgumentException("entries must not be empty");
    }
  }
}
