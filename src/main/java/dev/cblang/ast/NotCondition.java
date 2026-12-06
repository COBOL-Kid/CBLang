package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record NotCondition(Condition inner, SourceSpan span) implements Condition {
    public NotCondition {
        Objects.requireNonNull(inner, "inner");
        Objects.requireNonNull(span, "span");
    }
}
