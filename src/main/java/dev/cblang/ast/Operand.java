package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;

public sealed interface Operand permits IdentifierRef, Literal, FunctionCall {
  SourceSpan span();
}
