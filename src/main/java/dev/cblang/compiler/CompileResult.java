package dev.cblang.compiler;

import dev.cblang.diagnostic.Diagnostic;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public record CompileResult(boolean success, Path outputDir, List<Diagnostic> diagnostics) {
    public CompileResult {
        Objects.requireNonNull(outputDir, "outputDir");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
    }
}
