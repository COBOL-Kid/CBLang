package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ProcedureSection(
    String name, List<Statement> leadingStatements, List<Paragraph> paragraphs, SourceSpan span) {
  public ProcedureSection {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    Objects.requireNonNull(leadingStatements, "leadingStatements");
    Objects.requireNonNull(paragraphs, "paragraphs");
    Objects.requireNonNull(span, "span");
    leadingStatements = List.copyOf(leadingStatements);
    paragraphs = List.copyOf(paragraphs);
  }
}
