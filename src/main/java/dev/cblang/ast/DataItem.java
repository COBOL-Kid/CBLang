package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record DataItem(
        int level,
        String name,
        PicClause pic,
        Usage usage,
        Literal initialValue,
        SourceSpan span) {
    public DataItem {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        // pic may be null (COMP-1/COMP-2, or omitted/invalid PIC reported by parser/semantic stages)
        Objects.requireNonNull(usage, "usage");
        // initialValue may be null when no VALUE clause is specified
        Objects.requireNonNull(span, "span");
    }
}
