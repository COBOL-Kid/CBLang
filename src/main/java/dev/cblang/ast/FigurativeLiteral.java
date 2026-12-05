package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record FigurativeLiteral(FigurativeKind kind, SourceSpan span) implements Literal {
    public FigurativeLiteral {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(span, "span");
    }
}
