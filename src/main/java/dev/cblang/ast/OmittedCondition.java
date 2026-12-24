package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

/** COBOL {@code <param> IS [NOT] OMITTED} condition. */
public record OmittedCondition(IdentifierRef subject, boolean negated, SourceSpan span)
    implements Condition {
  public OmittedCondition {
    Objects.requireNonNull(subject, "subject");
    Objects.requireNonNull(span, "span");
  }
}
