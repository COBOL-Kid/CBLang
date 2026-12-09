package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ArithmeticTarget(IdentifierRef target, boolean rounded) {
  public ArithmeticTarget {
    Objects.requireNonNull(target, "target");
  }

  public ArithmeticTarget(IdentifierRef target) {
    this(target, false);
  }

  public String name() {
    return target.name();
  }

  public SourceSpan span() {
    return target.span();
  }
}
