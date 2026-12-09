package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record SignClause(SignPosition position, boolean separate, SourceSpan span) {
  public SignClause {
    Objects.requireNonNull(position, "position");
    Objects.requireNonNull(span, "span");
  }
}
