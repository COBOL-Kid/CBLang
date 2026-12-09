package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;

public sealed interface Statement
    permits DisplayStmt,
        MoveStmt,
        AddStmt,
        SubtractStmt,
        MultiplyStmt,
        DivideStmt,
        ComputeStmt,
        IfStmt,
        StopRunStmt,
        ContinueStmt,
        AcceptStmt,
        SetStmt,
        InitializeStmt {
  SourceSpan span();
}
