package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;

public sealed interface Condition
    permits ComparisonCondition,
        NotCondition,
        LogicalCondition,
        ConditionNameCondition,
        ClassCondition,
        SignCondition,
        OmittedCondition {
  SourceSpan span();
}
