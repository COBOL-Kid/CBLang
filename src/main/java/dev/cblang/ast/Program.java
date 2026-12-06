package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record Program(
        String programId,
        SourceSpan programIdSpan,
        List<DataItem> workingStorage,
        List<Statement> statements,
        SourceSpan span) {
    public Program {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(programIdSpan, "programIdSpan");
        Objects.requireNonNull(workingStorage, "workingStorage");
        Objects.requireNonNull(statements, "statements");
        Objects.requireNonNull(span, "span");
        workingStorage = List.copyOf(workingStorage);
        statements = List.copyOf(statements);
    }
}
