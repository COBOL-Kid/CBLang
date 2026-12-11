package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record RecordVaryingClause(
    Integer minLength, Integer maxLength, IdentifierRef dependingOn, SourceSpan span) {
  public RecordVaryingClause {
    Objects.requireNonNull(span, "span");
  }
}
