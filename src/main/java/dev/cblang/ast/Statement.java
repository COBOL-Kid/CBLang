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
        InitializeStmt,
        PerformStmt,
        GoToStmt,
        ExitStmt,
        EvaluateStmt,
        OpenStmt,
        CloseStmt,
        ReadStmt,
        WriteStmt,
        RewriteStmt,
        StartStmt,
        DeleteStmt,
        StringStmt,
        UnstringStmt,
        InspectStmt,
        SearchStmt,
        InvokeStmt,
        CallStmt,
        CancelStmt {
  SourceSpan span();
}
