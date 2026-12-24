package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

/** COBOL {@code CANCEL} statement. */
public record CancelStmt(Operand target, SourceSpan span) implements Statement {
  public CancelStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(span, "span");
  }
}
