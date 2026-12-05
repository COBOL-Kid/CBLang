package dev.cblang.semantic;

import dev.cblang.ast.Program;
import java.util.Objects;

public record AnalyzedProgram(Program ast, String javaClassName, SymbolTable symbols) {
    public AnalyzedProgram {
        Objects.requireNonNull(ast, "ast");
        Objects.requireNonNull(javaClassName, "javaClassName");
        if (javaClassName.isBlank()) {
            throw new IllegalArgumentException("javaClassName must not be blank");
        }
        Objects.requireNonNull(symbols, "symbols");
    }
}
