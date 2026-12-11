package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record SearchStmt(
    boolean all,
    IdentifierRef table,
    IdentifierRef varying,
    List<Statement> atEnd,
    List<WhenClause> whenClauses,
    SourceSpan span)
    implements Statement {
  public record WhenClause(Condition condition, List<Statement> statements, SourceSpan span) {
    public WhenClause {
      Objects.requireNonNull(condition, "condition");
      Objects.requireNonNull(statements, "statements");
      statements = List.copyOf(statements);
      Objects.requireNonNull(span, "span");
    }
  }

  public SearchStmt {
    Objects.requireNonNull(table, "table");
    Objects.requireNonNull(atEnd, "atEnd");
    atEnd = List.copyOf(atEnd);
    Objects.requireNonNull(whenClauses, "whenClauses");
    whenClauses = List.copyOf(whenClauses);
    Objects.requireNonNull(span, "span");
  }
}
