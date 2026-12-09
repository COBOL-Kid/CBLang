package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record PerformStmt(
    ProcedureRef target,
    ProcedureRef thruTarget,
    PerformLoop loop,
    List<Statement> inlineBody,
    SourceSpan span)
    implements Statement {

  public PerformStmt {
    if (thruTarget != null && target == null) {
      throw new IllegalArgumentException("thruTarget requires a non-null target");
    }
    Objects.requireNonNull(loop, "loop");
    Objects.requireNonNull(inlineBody, "inlineBody");
    Objects.requireNonNull(span, "span");
    inlineBody = List.copyOf(inlineBody);
    if (target != null && !inlineBody.isEmpty()) {
      throw new IllegalArgumentException("out-of-line PERFORM must have empty inlineBody");
    }
  }

  public boolean isInline() {
    return target == null;
  }

  public sealed interface PerformLoop
      permits PerformLoop.Once, PerformLoop.Times, PerformLoop.Until, PerformLoop.Varying {

    record Once() implements PerformLoop {}

    record Times(Operand count) implements PerformLoop {
      public Times {
        Objects.requireNonNull(count, "count");
      }
    }

    record Until(boolean testAfter, Condition condition) implements PerformLoop {
      public Until {
        Objects.requireNonNull(condition, "condition");
      }
    }

    record Varying(boolean testAfter, List<VaryingClause> clauses) implements PerformLoop {
      public Varying {
        Objects.requireNonNull(clauses, "clauses");
        clauses = List.copyOf(clauses);
        if (clauses.isEmpty()) {
          throw new IllegalArgumentException("clauses must not be empty");
        }
      }
    }
  }

  public record VaryingClause(
      IdentifierRef target, Operand from, Operand by, Condition until, SourceSpan span) {
    public VaryingClause {
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(by, "by");
      Objects.requireNonNull(until, "until");
      Objects.requireNonNull(span, "span");
    }
  }
}
