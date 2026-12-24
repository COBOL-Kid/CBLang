package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

/** Parameter declaration in {@code PROCEDURE DIVISION USING}. */
public record UsingParam(IdentifierRef target, ParamMode mode, SourceSpan span) {
  public enum ParamMode {
    REFERENCE,
    VALUE
  }

  public UsingParam {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(span, "span");
  }
}
