package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record MoveStmt(
    Operand source, List<IdentifierRef> targets, boolean corresponding, SourceSpan span)
    implements Statement {
  public MoveStmt {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(targets, "targets");
    Objects.requireNonNull(span, "span");
    targets = List.copyOf(targets);
  }

  public MoveStmt(Operand source, List<IdentifierRef> targets, SourceSpan span) {
    this(source, targets, false, span);
  }
}
