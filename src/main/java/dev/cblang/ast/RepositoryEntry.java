package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record RepositoryEntry(
    String alias,
    String className,
    SourceSpan aliasSpan,
    SourceSpan classNameSpan,
    SourceSpan span) {
  public RepositoryEntry {
    Objects.requireNonNull(alias, "alias");
    if (alias.isBlank()) {
      throw new IllegalArgumentException("alias must not be blank");
    }
    Objects.requireNonNull(className, "className");
    if (className.isBlank()) {
      throw new IllegalArgumentException("className must not be blank");
    }
    Objects.requireNonNull(aliasSpan, "aliasSpan");
    Objects.requireNonNull(classNameSpan, "classNameSpan");
    Objects.requireNonNull(span, "span");
  }
}
