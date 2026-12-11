package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record StringStmt(
    List<SourceGroup> sources,
    IdentifierRef intoTarget,
    IdentifierRef pointer,
    List<Statement> onOverflow,
    List<Statement> notOnOverflow,
    SourceSpan span)
    implements Statement {
  public record SourceGroup(List<Operand> operands, Operand delimiter, SourceSpan span) {
    public SourceGroup {
      Objects.requireNonNull(operands, "operands");
      operands = List.copyOf(operands);
      Objects.requireNonNull(span, "span");
    }
  }

  public StringStmt {
    Objects.requireNonNull(sources, "sources");
    sources = List.copyOf(sources);
    Objects.requireNonNull(intoTarget, "intoTarget");
    Objects.requireNonNull(onOverflow, "onOverflow");
    onOverflow = List.copyOf(onOverflow);
    Objects.requireNonNull(notOnOverflow, "notOnOverflow");
    notOnOverflow = List.copyOf(notOnOverflow);
    Objects.requireNonNull(span, "span");
  }

  public boolean hasOverflow() {
    return !onOverflow.isEmpty() || !notOnOverflow.isEmpty();
  }
}
