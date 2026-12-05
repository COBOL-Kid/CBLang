package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record PicClause(
        String raw,
        DataCategory category,
        boolean signed,
        int integerDigits,
        int fractionalDigits,
        SourceSpan span) {
    public PicClause {
        Objects.requireNonNull(raw, "raw");
        if (raw.isBlank()) {
            throw new IllegalArgumentException("raw must not be blank");
        }
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(span, "span");
        if (integerDigits < 0) {
            throw new IllegalArgumentException("integerDigits must be >= 0: " + integerDigits);
        }
        if (fractionalDigits < 0) {
            throw new IllegalArgumentException("fractionalDigits must be >= 0: " + fractionalDigits);
        }
        long total = (long) integerDigits + fractionalDigits;
        if (total <= 0 || total > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("totalDigits must be positive and fit in int: " + total);
        }
        if (category != DataCategory.NUMERIC && (signed || fractionalDigits != 0)) {
            throw new IllegalArgumentException(
                    "Non-numeric PIC (" + category + ") cannot be signed or have fractional digits");
        }
    }

    public int totalDigits() {
        return integerDigits + fractionalDigits;
    }

    // In COBOL, S and V are implied operational characters, so character length equals total digit/char slots.
    public int length() {
        return totalDigits();
    }
}
