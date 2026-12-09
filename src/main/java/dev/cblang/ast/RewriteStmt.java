package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record RewriteStmt(IdentifierRef recordName, Operand fromSource, SourceSpan span)
    implements Statement {
  public RewriteStmt {
    Objects.requireNonNull(recordName, "recordName");
    Objects.requireNonNull(span, "span");
  }
}
