package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record FunctionCall(
    String name,
    List<Expr> arguments,
    TrimMode trimMode,
    IdentifierRef.RefMod refMod,
    SourceSpan span)
    implements Operand {
  public enum TrimMode {
    BOTH,
    LEADING,
    TRAILING
  }

  public FunctionCall {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    Objects.requireNonNull(arguments, "arguments");
    arguments = List.copyOf(arguments);
    Objects.requireNonNull(trimMode, "trimMode");
    Objects.requireNonNull(span, "span");
  }

  public FunctionCall(
      String name, List<Expr> arguments, IdentifierRef.RefMod refMod, SourceSpan span) {
    this(name, arguments, TrimMode.BOTH, refMod, span);
  }

  public boolean hasRefMod() {
    return refMod != null;
  }
}
