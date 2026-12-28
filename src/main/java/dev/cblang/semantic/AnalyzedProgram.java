package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.Program;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.UsingParam;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record AnalyzedProgram(
    Program ast,
    String javaClassName,
    SymbolTable symbols,
    Map<IdentifierRef, ResolvedRef> resolvedRefs,
    ProcedureTable procedures,
    Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
    FileTable files,
    Map<Statement, List<CorrespondingPair>> correspondingPairs,
    Map<SearchStmt, ResolvedSearch> resolvedSearches,
    Map<String, ResolvedClass> resolvedClasses,
    Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
    boolean usesExceptionObject,
    String targetPackage,
    Set<FunctionCall> longRangeIntegerCalls,
    List<ReferencedInteropType> referencedInteropTypes,
    Alphabet resolvedCollatingAlphabet,
    List<ResolvedUsingParam> resolvedUsingParams,
    ResolvedDataItem resolvedReturningItem,
    boolean hasCalls,
    boolean hasExitProgram,
    List<AnalyzedProgram> nestedPrograms,
    Map<CallStmt, ResolvedNestedCall> resolvedNestedCalls,
    Map<Operand, ResolvedNestedCall> resolvedNestedCancels,
    String enclosingClassName,
    int nestingDepth) {

  public record ResolvedNestedCall(
      String targetProgramId,
      String targetJavaType,
      String cacheFieldBase,
      int ancestorHops,
      boolean isDirectChild,
      boolean isCommon,
      boolean isInitial,
      boolean isRecursive) {
    public ResolvedNestedCall {
      Objects.requireNonNull(targetProgramId, "targetProgramId");
      Objects.requireNonNull(targetJavaType, "targetJavaType");
      Objects.requireNonNull(cacheFieldBase, "cacheFieldBase");
    }
  }

  public record ResolvedUsingParam(ResolvedDataItem item, UsingParam.ParamMode mode) {
    public ResolvedUsingParam {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(mode, "mode");
    }
  }

  public record ReferencedInteropType(String javaSourceTypeName, String binaryName) {
    public ReferencedInteropType {
      Objects.requireNonNull(javaSourceTypeName, "javaSourceTypeName");
      Objects.requireNonNull(binaryName, "binaryName");
    }
  }

  public record CorrespondingPair(
      ResolvedDataItem source, ResolvedDataItem target, IdentifierRef targetRef) {
    public CorrespondingPair(ResolvedDataItem source, ResolvedDataItem target) {
      this(source, target, null);
    }

    public CorrespondingPair {
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(target, "target");
    }
  }

  public record SearchKeyMatch(OccursDimension.ResolvedOccursKey key, Expr valueExpr) {
    public SearchKeyMatch {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(valueExpr, "valueExpr");
    }
  }

  public record ResolvedSearch(
      ResolvedDataItem tableItem,
      OccursDimension dimension,
      ResolvedIndexName primaryIndex,
      List<SearchKeyMatch> keyMatches) {
    public ResolvedSearch {
      Objects.requireNonNull(tableItem, "tableItem");
      Objects.requireNonNull(dimension, "dimension");
      Objects.requireNonNull(primaryIndex, "primaryIndex");
      Objects.requireNonNull(keyMatches, "keyMatches");
      keyMatches = List.copyOf(keyMatches);
    }
  }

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
    Objects.requireNonNull(correspondingPairs, "correspondingPairs");
    Objects.requireNonNull(resolvedSearches, "resolvedSearches");
    Objects.requireNonNull(resolvedClasses, "resolvedClasses");
    Objects.requireNonNull(resolvedInvokes, "resolvedInvokes");
    IdentityHashMap<IdentifierRef, ResolvedRef> copy = new IdentityHashMap<>(resolvedRefs);
    resolvedRefs = Collections.unmodifiableMap(copy);
    IdentityHashMap<ProcedureRef, ProcedureTable.ResolvedProcedure> procCopy =
        new IdentityHashMap<>(resolvedProcedures);
    resolvedProcedures = Collections.unmodifiableMap(procCopy);
    IdentityHashMap<Statement, List<CorrespondingPair>> corrCopy =
        new IdentityHashMap<>(correspondingPairs);
    correspondingPairs = Collections.unmodifiableMap(corrCopy);
    IdentityHashMap<SearchStmt, ResolvedSearch> searchCopy =
        new IdentityHashMap<>(resolvedSearches);
    resolvedSearches = Collections.unmodifiableMap(searchCopy);
    resolvedClasses = Map.copyOf(resolvedClasses);
    IdentityHashMap<InvokeStmt, ResolvedInvoke> invCopy = new IdentityHashMap<>(resolvedInvokes);
    resolvedInvokes = Collections.unmodifiableMap(invCopy);
    targetPackage = targetPackage == null ? "" : targetPackage;
    Set<FunctionCall> longRangeCopy = Collections.newSetFromMap(new IdentityHashMap<>());
    if (longRangeIntegerCalls != null) {
      longRangeCopy.addAll(longRangeIntegerCalls);
    }
    longRangeIntegerCalls = Collections.unmodifiableSet(longRangeCopy);
    LinkedHashSet<ReferencedInteropType> allInteropTypes = new LinkedHashSet<>();
    for (ResolvedClass rc : resolvedClasses.values()) {
      allInteropTypes.add(new ReferencedInteropType(rc.javaSourceTypeName(), rc.binaryName()));
    }
    if (referencedInteropTypes != null) {
      allInteropTypes.addAll(referencedInteropTypes);
    }
    referencedInteropTypes = List.copyOf(allInteropTypes);
    resolvedUsingParams =
        resolvedUsingParams == null ? List.of() : List.copyOf(resolvedUsingParams);
    nestedPrograms = nestedPrograms == null ? List.of() : List.copyOf(nestedPrograms);
    if (resolvedNestedCalls == null || resolvedNestedCalls.isEmpty()) {
      resolvedNestedCalls = Map.of();
    } else {
      IdentityHashMap<CallStmt, ResolvedNestedCall> ncCopy =
          new IdentityHashMap<>(resolvedNestedCalls);
      resolvedNestedCalls = Collections.unmodifiableMap(ncCopy);
    }
    if (resolvedNestedCancels == null || resolvedNestedCancels.isEmpty()) {
      resolvedNestedCancels = Map.of();
    } else {
      IdentityHashMap<Operand, ResolvedNestedCall> ncCopy =
          new IdentityHashMap<>(resolvedNestedCancels);
      resolvedNestedCancels = Collections.unmodifiableMap(ncCopy);
    }
  }

  public boolean hasSubprogramFeatures() {
    return ast.hasSubprogramFeatures() || hasExitProgram;
  }

  public boolean isNested() {
    return nestingDepth > 0;
  }

  public ResolvedNestedCall resolvedNestedCall(CallStmt stmt) {
    return resolvedNestedCalls.get(stmt);
  }

  public ResolvedNestedCall resolvedNestedCancel(Operand target) {
    return resolvedNestedCancels.get(target);
  }

  public ResolvedNestedCall resolvedNestedCancel(CancelStmt stmt) {
    if (stmt == null || stmt.targets().isEmpty()) {
      return null;
    }
    return resolvedNestedCancels.get(stmt.targets().getFirst());
  }

  public List<ResolvedDataItem> linkageRootGroups() {
    return symbols.rootItems().stream()
        .filter(item ->
            item.isLinkage()
                && item.ast().level() == 1
                && item.isGroup()
                && !item.isFiller()
                && item.redefinesTarget() == null)
        .toList();
  }

  public boolean hasTypedJavaApi() {
    return !linkageRootGroups().isEmpty()
        || !resolvedUsingParams.isEmpty()
        || resolvedReturningItem != null;
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches,
      Map<String, ResolvedClass> resolvedClasses,
      Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
      boolean usesExceptionObject,
      String targetPackage,
      Set<FunctionCall> longRangeIntegerCalls,
      List<ReferencedInteropType> referencedInteropTypes,
      Alphabet resolvedCollatingAlphabet,
      List<ResolvedUsingParam> resolvedUsingParams,
      ResolvedDataItem resolvedReturningItem,
      boolean hasCalls,
      boolean hasExitProgram) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        resolvedClasses,
        resolvedInvokes,
        usesExceptionObject,
        targetPackage,
        longRangeIntegerCalls,
        referencedInteropTypes,
        resolvedCollatingAlphabet,
        resolvedUsingParams,
        resolvedReturningItem,
        hasCalls,
        hasExitProgram,
        List.of(),
        Map.of(),
        Map.of(),
        null,
        0);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches,
      Map<String, ResolvedClass> resolvedClasses,
      Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
      boolean usesExceptionObject,
      String targetPackage,
      Set<FunctionCall> longRangeIntegerCalls,
      List<ReferencedInteropType> referencedInteropTypes,
      Alphabet resolvedCollatingAlphabet) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        resolvedClasses,
        resolvedInvokes,
        usesExceptionObject,
        targetPackage,
        longRangeIntegerCalls,
        referencedInteropTypes,
        resolvedCollatingAlphabet,
        List.of(),
        null,
        false,
        false);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches,
      Map<String, ResolvedClass> resolvedClasses,
      Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
      boolean usesExceptionObject,
      String targetPackage,
      Set<FunctionCall> longRangeIntegerCalls,
      List<ReferencedInteropType> referencedInteropTypes) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        resolvedClasses,
        resolvedInvokes,
        usesExceptionObject,
        targetPackage,
        longRangeIntegerCalls,
        referencedInteropTypes,
        null);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches,
      Map<String, ResolvedClass> resolvedClasses,
      Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
      boolean usesExceptionObject,
      String targetPackage,
      Set<FunctionCall> longRangeIntegerCalls) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        resolvedClasses,
        resolvedInvokes,
        usesExceptionObject,
        targetPackage,
        longRangeIntegerCalls,
        List.of(),
        null);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches,
      Map<String, ResolvedClass> resolvedClasses,
      Map<InvokeStmt, ResolvedInvoke> resolvedInvokes,
      boolean usesExceptionObject) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        resolvedClasses,
        resolvedInvokes,
        usesExceptionObject,
        "",
        Set.of());
  }

  public AnalyzedProgram(Program ast, String javaClassName, SymbolTable symbols) {
    this(
        ast,
        javaClassName,
        symbols,
        new IdentityHashMap<>(),
        ProcedureTable.empty(),
        new IdentityHashMap<>(),
        FileTable.empty(),
        new IdentityHashMap<>(),
        new IdentityHashMap<>(),
        Map.of(),
        new IdentityHashMap<>(),
        false);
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
        FileTable.empty(),
        new IdentityHashMap<>(),
        new IdentityHashMap<>(),
        Map.of(),
        new IdentityHashMap<>(),
        false);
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
        FileTable.empty(),
        new IdentityHashMap<>(),
        new IdentityHashMap<>(),
        Map.of(),
        new IdentityHashMap<>(),
        false);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        new IdentityHashMap<>(),
        new IdentityHashMap<>(),
        Map.of(),
        new IdentityHashMap<>(),
        false);
  }

  public AnalyzedProgram(
      Program ast,
      String javaClassName,
      SymbolTable symbols,
      Map<IdentifierRef, ResolvedRef> resolvedRefs,
      ProcedureTable procedures,
      Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures,
      FileTable files,
      Map<Statement, List<CorrespondingPair>> correspondingPairs,
      Map<SearchStmt, ResolvedSearch> resolvedSearches) {
    this(
        ast,
        javaClassName,
        symbols,
        resolvedRefs,
        procedures,
        resolvedProcedures,
        files,
        correspondingPairs,
        resolvedSearches,
        Map.of(),
        new IdentityHashMap<>(),
        false);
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

  public List<CorrespondingPair> correspondingPairs(Statement stmt) {
    return correspondingPairs.getOrDefault(stmt, List.of());
  }

  public ResolvedSearch resolvedSearch(SearchStmt stmt) {
    return resolvedSearches.get(stmt);
  }

  public ResolvedInvoke resolvedInvoke(InvokeStmt stmt) {
    return resolvedInvokes.get(stmt);
  }

  public ControlFlowMode controlFlowMode() {
    return procedures.controlFlowMode();
  }

  public boolean hasFiles() {
    return !files.isEmpty();
  }
}
