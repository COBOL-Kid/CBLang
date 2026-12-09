package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public sealed interface SetStmt extends Statement
    permits SetStmt.ToTrue, SetStmt.ToValue, SetStmt.UpDownBy {

  record ToTrue(List<IdentifierRef> targets, SourceSpan span) implements SetStmt {
    public ToTrue {
      Objects.requireNonNull(targets, "targets");
      targets = List.copyOf(targets);
      if (targets.isEmpty()) {
        throw new IllegalArgumentException("targets must not be empty");
      }
      Objects.requireNonNull(span, "span");
    }
  }

  record ToValue(List<IdentifierRef> targets, Operand value, SourceSpan span) implements SetStmt {
    public ToValue {
      Objects.requireNonNull(targets, "targets");
      targets = List.copyOf(targets);
      if (targets.isEmpty()) {
        throw new IllegalArgumentException("targets must not be empty");
      }
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(span, "span");
    }
  }

  record UpDownBy(List<IdentifierRef> targets, boolean up, Operand delta, SourceSpan span)
      implements SetStmt {
    public UpDownBy {
      Objects.requireNonNull(targets, "targets");
      targets = List.copyOf(targets);
      if (targets.isEmpty()) {
        throw new IllegalArgumentException("targets must not be empty");
      }
      Objects.requireNonNull(delta, "delta");
      Objects.requireNonNull(span, "span");
    }
  }
}
