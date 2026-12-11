package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record FigurativeLiteral(FigurativeKind kind, String allLiteral, SourceSpan span)
    implements Literal {
  public FigurativeLiteral {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(span, "span");
    if (kind == FigurativeKind.ALL && (allLiteral == null || allLiteral.isEmpty())) {
      throw new IllegalArgumentException("ALL figurative literal requires non-empty allLiteral");
    }
  }

  public FigurativeLiteral(FigurativeKind kind, SourceSpan span) {
    this(kind, null, span);
  }
}
