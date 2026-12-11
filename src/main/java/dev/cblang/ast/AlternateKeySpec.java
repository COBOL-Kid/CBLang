package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record AlternateKeySpec(IdentifierRef keyRef, boolean withDuplicates, SourceSpan span) {
  public AlternateKeySpec {
    Objects.requireNonNull(keyRef, "keyRef");
    Objects.requireNonNull(span, "span");
  }
}
