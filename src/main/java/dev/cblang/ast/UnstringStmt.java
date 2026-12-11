package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record UnstringStmt(
    IdentifierRef source,
    List<DelimiterSpec> delimiters,
    List<IntoTarget> intoTargets,
    IdentifierRef pointer,
    IdentifierRef tallying,
    List<Statement> onOverflow,
    List<Statement> notOnOverflow,
    SourceSpan span)
    implements Statement {
  public record DelimiterSpec(boolean all, Operand value, SourceSpan span) {
    public DelimiterSpec {
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(span, "span");
    }
  }

  public record IntoTarget(
      IdentifierRef target, IdentifierRef delimiterIn, IdentifierRef countIn, SourceSpan span) {
    public IntoTarget {
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(span, "span");
    }
  }

  public UnstringStmt {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(delimiters, "delimiters");
    delimiters = List.copyOf(delimiters);
    Objects.requireNonNull(intoTargets, "intoTargets");
    intoTargets = List.copyOf(intoTargets);
    Objects.requireNonNull(onOverflow, "onOverflow");
    onOverflow = List.copyOf(onOverflow);
    Objects.requireNonNull(notOnOverflow, "notOnOverflow");
    notOnOverflow = List.copyOf(notOnOverflow);
    Objects.requireNonNull(span, "span");
  }

  public boolean hasOverflow() {
    return !onOverflow.isEmpty() || !notOnOverflow.isEmpty();
  }
}
