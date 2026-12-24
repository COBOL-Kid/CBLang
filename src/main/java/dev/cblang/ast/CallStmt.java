package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/** COBOL {@code CALL} statement (static literal or dynamic identifier). */
public record CallStmt(
    Operand target,
    List<CallArg> usingArgs,
    IdentifierRef returningTarget,
    List<Statement> onException,
    List<Statement> notOnException,
    boolean overflowKeyword,
    SourceSpan span)
    implements Statement {
  public CallStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(usingArgs, "usingArgs");
    Objects.requireNonNull(onException, "onException");
    Objects.requireNonNull(notOnException, "notOnException");
    Objects.requireNonNull(span, "span");
    usingArgs = List.copyOf(usingArgs);
    onException = List.copyOf(onException);
    notOnException = List.copyOf(notOnException);
  }
}
