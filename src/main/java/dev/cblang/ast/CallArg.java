package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

/** Single argument in a COBOL {@code CALL ... USING} statement. */
public record CallArg(
    Operand value, Expr valueExpr, CallArgMode mode, boolean omitted, SourceSpan span) {
  public CallArg {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(span, "span");
    if (!omitted) {
      if (value == null && valueExpr == null) {
        throw new NullPointerException("value or valueExpr must not be null");
      }
      if (value == null && valueExpr instanceof OperandExpr opExpr) {
        value = opExpr.operand();
      }
      if (valueExpr == null && value != null) {
        valueExpr = new OperandExpr(value, value.span());
      }
    }
  }

  public CallArg(Operand value, CallArgMode mode, boolean omitted, SourceSpan span) {
    this(value, value != null ? new OperandExpr(value, value.span()) : null, mode, omitted, span);
  }

  public static CallArg ofExpr(Expr expr, CallArgMode mode, SourceSpan span) {
    Objects.requireNonNull(expr, "expr");
    Operand op = expr instanceof OperandExpr opExpr ? opExpr.operand() : null;
    return new CallArg(op, expr, mode, false, span);
  }

  public static CallArg omitted(CallArgMode mode, SourceSpan span) {
    return new CallArg(null, null, mode, true, span);
  }
}
