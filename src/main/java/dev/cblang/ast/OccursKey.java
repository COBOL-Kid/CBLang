package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record OccursKey(boolean ascending, List<String> keyNames, SourceSpan span) {
  public OccursKey {
    Objects.requireNonNull(keyNames, "keyNames");
    keyNames = List.copyOf(keyNames);
    for (String k : keyNames) {
      if (k.isBlank()) {
        throw new IllegalArgumentException("keyName must not be blank");
      }
    }
    Objects.requireNonNull(span, "span");
  }
}
