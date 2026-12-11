package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record InvokeStmt(
    IdentifierRef target,
    String methodName,
    SourceSpan methodNameSpan,
    List<UsingArg> arguments,
    IdentifierRef returningTarget,
    List<Statement> onException,
    List<Statement> notOnException,
    SourceSpan span)
    implements Statement {
  public enum PassingMode {
    BY_VALUE,
    BY_REFERENCE,
    BY_CONTENT
  }

  public record UsingArg(PassingMode mode, Operand operand, SourceSpan span) {
    public UsingArg {
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(operand, "operand");
      Objects.requireNonNull(span, "span");
    }
  }

  public InvokeStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(methodNameSpan, "methodNameSpan");
    Objects.requireNonNull(arguments, "arguments");
    arguments = List.copyOf(arguments);
    // returningTarget may be null
    Objects.requireNonNull(onException, "onException");
    onException = List.copyOf(onException);
    Objects.requireNonNull(notOnException, "notOnException");
    notOnException = List.copyOf(notOnException);
    Objects.requireNonNull(span, "span");
  }

  public boolean hasExceptionHandlers() {
    return !onException.isEmpty() || !notOnException.isEmpty();
  }
}
