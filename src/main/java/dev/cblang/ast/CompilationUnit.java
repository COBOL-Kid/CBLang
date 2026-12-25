package dev.cblang.ast;

import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/**
 * Top-level COBOL compilation unit containing one or more top-level {@link Program} declarations
 * (standalone single program or batched multi-program source file).
 */
public record CompilationUnit(List<Program> programs, SourceSpan span) {
  public CompilationUnit {
    Objects.requireNonNull(programs, "programs");
    programs = List.copyOf(programs);
    Objects.requireNonNull(span, "span");
  }

  public CompilationUnit(List<Program> programs) {
    this(programs, computeSpan(programs));
  }

  public Program singleProgram() {
    if (programs.size() != 1) {
      throw new IllegalStateException("Expected single program, found " + programs.size());
    }
    return programs.getFirst();
  }

  private static SourceSpan computeSpan(List<Program> programs) {
    if (programs == null || programs.isEmpty()) {
      return SourceSpan.point(new SourcePosition("<input>", 1, 1));
    }
    SourceSpan first = programs.getFirst().span();
    SourceSpan last = programs.getLast().span();
    if (!first.sourceName().equals(last.sourceName())
        || !Objects.equals(first.includedFrom(), last.includedFrom())
        || last.endLine() < first.startLine()
        || (last.endLine() == first.startLine() && last.endColumn() < first.startColumn())) {
      return first;
    }
    return new SourceSpan(
        first.sourceName(),
        first.startLine(),
        first.startColumn(),
        last.endLine(),
        last.endColumn(),
        first.includedFrom());
  }
}
