package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DisplayStmt(
    List<Operand> operands, boolean noAdvancing, DisplayTarget target, SourceSpan span)
    implements Statement {
  public DisplayStmt {
    Objects.requireNonNull(operands, "operands");
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(span, "span");
    operands = List.copyOf(operands);
  }

  public DisplayStmt(List<Operand> operands, boolean noAdvancing, SourceSpan span) {
    this(operands, noAdvancing, DisplayTarget.SYSOUT, span);
  }
}
