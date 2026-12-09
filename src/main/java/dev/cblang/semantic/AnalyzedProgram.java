package dev.cblang.semantic;

import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.Program;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

public record AnalyzedProgram(
    Program ast,
    String javaClassName,
    SymbolTable symbols,
    Map<IdentifierRef, ResolvedRef> resolvedRefs,
    ProcedureTable procedures,
    Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
    FileTable files) {
  public AnalyzedProgram {
    Objects.requireNonNull(ast, "ast");
    Objects.requireNonNull(javaClassName, "javaClassName");
    if (javaClassName.isBlank()) {
      throw new IllegalArgumentException("javaClassName must not be blank");
    }
    Objects.requireNonNull(symbols, "symbols");
    Objects.requireNonNull(resolvedRefs, "resolvedRefs");
    Objects.requireNonNull(procedures, "procedures");
    Objects.requireNonNull(resolvedProcedures, "resolvedProcedures");
    Objects.requireNonNull(files, "files");
    IdentityHashMap<IdentifierRef, ResolvedRef> copy = new IdentityHashMap<>(resolvedRefs);
    resolvedRefs = Collections.unmodifiableMap(copy);
    IdentityHashMap<ProcedureRef, ProcedureTable.ResolvedProcedure> procCopy =
        new IdentityHashMap<>(resolvedProcedures);
    resolvedProcedures = Collections.unmodifiableMap(procCopy);
  }

  public AnalyzedProgram(Program ast, String javaClassName, SymbolTable symbols) {
    this(
        ast,
        javaClassName,
        symbols,
        new IdentityHashMap<>(),
        ProcedureTable.empty(),
        new IdentityHashMap<>(),
        FileTable.empty());
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        ProcedureTable.empty(),
        new IdentityHashMap<>(),
        FileTable.empty());
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        FileTable.empty());
  }

  public ResolvedRef resolve(IdentifierRef ref) {
    ResolvedRef direct = resolvedRefs.get(ref);
    if (direct != null) {
      return direct;
    }
    // Fallback for synthetic 3-arg AnalyzedProgram instances constructed in unit tests.
    SymbolTable.ResolutionResult res = symbols.resolve(ref.name(), ref.qualifiers());
    if (res instanceof SymbolTable.ResolutionResult.Found(ResolvedRef found)) {
      return found;
    }
    return null;
  }

  public ProcedureTable.ResolvedProcedure resolveProcedure(ProcedureRef ref) {
    return resolvedProcedures.get(ref);
  }

  public ControlFlowMode controlFlowMode() {
    return procedures.controlFlowMode();
  }

  public boolean hasFiles() {
    return !files.isEmpty();
  }
}
