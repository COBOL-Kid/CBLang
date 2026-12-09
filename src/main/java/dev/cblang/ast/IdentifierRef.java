package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record IdentifierRef(
    String name, List<String> qualifiers, List<Expr> subscripts, SourceSpan span)
    implements Operand {
  public IdentifierRef {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    Objects.requireNonNull(qualifiers, "qualifiers");
    qualifiers = List.copyOf(qualifiers);
    for (String q : qualifiers) {
      if (q.isBlank()) {
        throw new IllegalArgumentException("qualifier must not be blank");
      }
    }
    Objects.requireNonNull(subscripts, "subscripts");
    subscripts = List.copyOf(subscripts);
    Objects.requireNonNull(span, "span");
  }

  public IdentifierRef(String name, SourceSpan span) {
    this(name, List.of(), List.of(), span);
  }

  public boolean isQualified() {
    return !qualifiers.isEmpty();
  }

  public boolean isSubscripted() {
    return !subscripts.isEmpty();
  }
}
