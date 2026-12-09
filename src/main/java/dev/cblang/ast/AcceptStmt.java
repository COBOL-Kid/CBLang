package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record AcceptStmt(IdentifierRef target, AcceptSource source, SourceSpan span)
    implements Statement {
  public AcceptStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(span, "span");
  }
}
