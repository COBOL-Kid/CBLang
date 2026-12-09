package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ContinueStmt(SourceSpan span) implements Statement {
  public ContinueStmt {
    Objects.requireNonNull(span, "span");
  }
}
