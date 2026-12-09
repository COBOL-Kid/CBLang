package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ProcedureRef(String name, String sectionQualifier, SourceSpan span) {
  public ProcedureRef {
    Objects.requireNonNull(name, "name");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    if (sectionQualifier != null && sectionQualifier.isBlank()) {
      throw new IllegalArgumentException("sectionQualifier must not be blank");
    }
    Objects.requireNonNull(span, "span");
  }

  public ProcedureRef(String name, SourceSpan span) {
    this(name, null, span);
  }

  public boolean isQualified() {
    return sectionQualifier != null;
  }
}
