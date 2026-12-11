package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record AcceptStmt(
    IdentifierRef target, AcceptSource source, Operand environmentName, SourceSpan span)
    implements Statement {
  public AcceptStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(span, "span");
  }

  public AcceptStmt(IdentifierRef target, AcceptSource source, SourceSpan span) {
    this(target, source, null, span);
  }
}
