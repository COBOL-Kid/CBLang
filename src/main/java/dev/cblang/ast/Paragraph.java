package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record Paragraph(String name, List<Statement> statements, SourceSpan span) {
  public Paragraph {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    Objects.requireNonNull(statements, "statements");
    Objects.requireNonNull(span, "span");
    statements = List.copyOf(statements);
  }
}
