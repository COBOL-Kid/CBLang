package dev.cblang.diagnostic;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class DiagnosticBag {
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private boolean hasErrors;
    private boolean hasWarnings;

    public void error(SourcePosition pos, String message) {
        add(new Diagnostic(Severity.ERROR, pos, message));
    }

    public void error(SourceSpan span, String message) {
        Objects.requireNonNull(span, "span");
        error(span.start(), message);
    }

    public void warning(SourcePosition pos, String message) {
        add(new Diagnostic(Severity.WARNING, pos, message));
    }

    public void warning(SourceSpan span, String message) {
        Objects.requireNonNull(span, "span");
        warning(span.start(), message);
    }

    public void add(Diagnostic diagnostic) {
        Objects.requireNonNull(diagnostic, "diagnostic");
        diagnostics.add(diagnostic);
        switch (diagnostic.severity()) {
            case ERROR -> hasErrors = true;
            case WARNING -> hasWarnings = true;
        }
    }

    public void addAll(List<Diagnostic> diagnostics) {
        // Copy before mutating so a null list or null element fails atomically.
        List<Diagnostic> copy = List.copyOf(diagnostics);
        for (Diagnostic diagnostic : copy) {
            add(diagnostic);
        }
    }

    public boolean hasErrors() {
        return hasErrors;
    }

    public boolean hasWarnings() {
        return hasWarnings;
    }

    public List<Diagnostic> all() {
        return List.copyOf(diagnostics);
    }

    public List<Diagnostic> errors() {
        return diagnostics.stream()
                .filter(d -> d.severity() == Severity.ERROR)
                .toList();
    }

    public List<Diagnostic> warnings() {
        return diagnostics.stream()
                .filter(d -> d.severity() == Severity.WARNING)
                .toList();
    }

    public void printTo(PrintStream out) {
        Objects.requireNonNull(out, "out");
        for (Diagnostic diagnostic : diagnostics) {
            out.println(diagnostic.format());
        }
    }
}
