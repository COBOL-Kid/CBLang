package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ConditionNameCondition(IdentifierRef conditionName, SourceSpan span)
    implements Condition {
  public ConditionNameCondition {
    Objects.requireNonNull(conditionName, "conditionName");
    Objects.requireNonNull(span, "span");
  }
}
