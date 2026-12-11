package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record StopRunStmt(Operand returning, boolean goback, SourceSpan span) implements Statement {
  public StopRunStmt {
    Objects.requireNonNull(span, "span");
  }

  public StopRunStmt(SourceSpan span) {
    this(null, false, span);
  }
}
