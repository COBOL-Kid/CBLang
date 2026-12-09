package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record EvaluateStmt(
    List<EvaluateSubject> subjects,
    List<WhenBranch> whenBranches,
    List<Statement> whenOther,
    SourceSpan span)
    implements Statement {

  public EvaluateStmt {
    Objects.requireNonNull(subjects, "subjects");
    subjects = List.copyOf(subjects);
    if (subjects.isEmpty()) {
      throw new IllegalArgumentException("subjects must not be empty");
    }
    Objects.requireNonNull(whenBranches, "whenBranches");
    whenBranches = List.copyOf(whenBranches);
    Objects.requireNonNull(whenOther, "whenOther");
    whenOther = List.copyOf(whenOther);
    Objects.requireNonNull(span, "span");
  }

  public sealed interface EvaluateSubject
      permits EvaluateSubject.True,
          EvaluateSubject.False,
          EvaluateSubject.ExprSubject,
          EvaluateSubject.ConditionSubject {
    SourceSpan span();

    record True(SourceSpan span) implements EvaluateSubject {
      public True {
        Objects.requireNonNull(span, "span");
      }
    }

    record False(SourceSpan span) implements EvaluateSubject {
      public False {
        Objects.requireNonNull(span, "span");
      }
    }

    record ExprSubject(Expr expr, SourceSpan span) implements EvaluateSubject {
      public ExprSubject {
        Objects.requireNonNull(expr, "expr");
        Objects.requireNonNull(span, "span");
      }
    }

    record ConditionSubject(Condition condition, SourceSpan span) implements EvaluateSubject {
      public ConditionSubject {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(span, "span");
      }
    }
  }

  public record WhenBranch(
      List<List<EvaluateObject>> tuples, List<Statement> body, SourceSpan span) {
    public WhenBranch {
      Objects.requireNonNull(tuples, "tuples");
      if (tuples.isEmpty()) {
        throw new IllegalArgumentException("tuples must not be empty");
      }
      tuples =
          tuples.stream()
              .map(t -> {
                Objects.requireNonNull(t, "tuple");
                List<EvaluateObject> copy = List.copyOf(t);
                if (copy.isEmpty()) {
                  throw new IllegalArgumentException("tuple must not be empty");
                }
                return copy;
              })
              .toList();
      Objects.requireNonNull(body, "body");
      body = List.copyOf(body);
      Objects.requireNonNull(span, "span");
    }
  }

  public sealed interface EvaluateObject
      permits EvaluateObject.Any,
          EvaluateObject.True,
          EvaluateObject.False,
          EvaluateObject.ExprObj,
          EvaluateObject.ConditionObj {
    SourceSpan span();

    record Any(SourceSpan span) implements EvaluateObject {
      public Any {
        Objects.requireNonNull(span, "span");
      }
    }

    record True(SourceSpan span) implements EvaluateObject {
      public True {
        Objects.requireNonNull(span, "span");
      }
    }

    record False(SourceSpan span) implements EvaluateObject {
      public False {
        Objects.requireNonNull(span, "span");
      }
    }

    record ExprObj(boolean negated, Expr low, Expr high, SourceSpan span)
        implements EvaluateObject {
      public ExprObj {
        Objects.requireNonNull(low, "low");
        Objects.requireNonNull(span, "span");
      }

      public boolean isRange() {
        return high != null;
      }
    }

    record ConditionObj(Condition condition, SourceSpan span) implements EvaluateObject {
      public ConditionObj {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(span, "span");
      }
    }
  }
}
