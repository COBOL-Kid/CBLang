package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

public record NumericLiteral(String raw, BigDecimal value, SourceSpan span) implements Literal {
    private static final Pattern NUMERIC_PATTERN =
            Pattern.compile("[+-]?(?:\\d+(?:\\.\\d+)?|\\.\\d+)");

    public NumericLiteral {
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(span, "span");
        if (!NUMERIC_PATTERN.matcher(raw).matches()) {
            throw new IllegalArgumentException("Invalid numeric literal: '" + raw + "'");
        }
        BigDecimal parsed = new BigDecimal(raw);
        if (parsed.compareTo(value) != 0) {
            throw new IllegalArgumentException(
                    "NumericLiteral value " + value + " does not match raw '" + raw + "'");
        }
    }

    public static NumericLiteral of(String raw, SourceSpan span) {
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(span, "span");
        if (!NUMERIC_PATTERN.matcher(raw).matches()) {
            throw new IllegalArgumentException("Invalid numeric literal: '" + raw + "'");
        }
        return new NumericLiteral(raw, new BigDecimal(raw), span);
    }

    public boolean isNegative() {
        return value.signum() < 0;
    }
}
