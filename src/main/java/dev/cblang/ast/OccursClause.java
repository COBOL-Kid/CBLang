package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record OccursClause(
    int minTimes,
    int maxTimes,
    IdentifierRef dependingOn,
    List<String> indexedBy,
    List<OccursKey> keys,
    SourceSpan span) {
  public OccursClause {
    Objects.requireNonNull(indexedBy, "indexedBy");
    indexedBy = List.copyOf(indexedBy);
    for (String idx : indexedBy) {
      if (idx.isBlank()) {
        throw new IllegalArgumentException("indexedBy entry must not be blank");
      }
    }
    Objects.requireNonNull(keys, "keys");
    keys = List.copyOf(keys);
    Objects.requireNonNull(span, "span");
  }

  public OccursClause(
      int minTimes,
      int maxTimes,
      IdentifierRef dependingOn,
      List<String> indexedBy,
      SourceSpan span) {
    this(minTimes, maxTimes, dependingOn, indexedBy, List.of(), span);
  }

  public boolean isVariable() {
    return dependingOn != null;
  }
}
