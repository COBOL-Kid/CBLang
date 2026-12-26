package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallArgMode;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Paragraph;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.ProcedureSection;
import dev.cblang.ast.Program;
import dev.cblang.ast.RepositoryEntry;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SpecialNames;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.Usage;
import dev.cblang.ast.UsingParam;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.semantic.DataLayoutCalculator.BuildNode;
import dev.cblang.semantic.DataLayoutCalculator.FdBuildGroup;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class SemanticAnalyzer {
  static final int MAX_NUMERIC_PIC_DIGITS = 1_000;

  static final int MAX_ALPHA_PIC_LENGTH = 1_000_000;

  enum ExprKind {
    NUMERIC,
    INDEX_DATA,
    ALPHANUMERIC,
    ALPHABETIC,
    STRING_LITERAL,
    ZERO_FIGURATIVE,
    SPACE_FIGURATIVE,
    ALPHANUMERIC_FIGURATIVE,
    OBJECT_REF,
    NULL_FIGURATIVE,
    UNKNOWN
  }

  final SymbolTable symbols;

  final Set<String> invalidSymbols;

  final Set<String> invalidFiles;

  final Set<RecordBuffer> invalidFdBuffers = Collections.newSetFromMap(new IdentityHashMap<>());

  final Map<String, ResolvedClass> resolvedClasses;

  final Map<String, Class<?>> loadedClasses;

  final Set<String> invalidRepositoryAliases;

  final Supplier<ClasspathResolver> resolverSupplier;

  final DiagnosticBag diagnostics;

  final String programSimpleClassName;

  final String programFqcn;

  final Set<String> inScopeTypeNames;

  final String effectivePackage;

  FileTable files = FileTable.empty();

  final Map<IdentifierRef, ResolvedRef> resolvedRefs = new IdentityHashMap<>();

  final Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures =
      new IdentityHashMap<>();

  final Map<Statement, List<AnalyzedProgram.CorrespondingPair>> correspondingPairs =
      new IdentityHashMap<>();

  final Map<SearchStmt, AnalyzedProgram.ResolvedSearch> resolvedSearches = new IdentityHashMap<>();

  final Map<InvokeStmt, ResolvedInvoke> resolvedInvokes = new IdentityHashMap<>();

  final Set<AnalyzedProgram.ReferencedInteropType> referencedInteropTypes = new LinkedHashSet<>();

  final Set<FunctionCall> longRangeIntegerCalls =
      Collections.newSetFromMap(new IdentityHashMap<>());

  final Map<String, ProcedureTable.ResolvedSection> sectionsByKey = new HashMap<>();

  final Map<Integer, Map<String, ProcedureTable.ResolvedProcedure>> paragraphsBySection =
      new HashMap<>();

  final Map<String, List<ProcedureTable.ResolvedProcedure>> allParagraphsByKey = new HashMap<>();

  int inlinePerformDepth;

  boolean inParagraph;

  int currentSectionIndex = -1;

  boolean hasGoTo;

  boolean hasStopRun;

  boolean hasExitSection;

  boolean hasCalls;

  boolean hasExitProgram;

  boolean usesExceptionObject;

  String currentProgramId = "";

  Map<String, AnalyzedProgram.ResolvedNestedCall> visibleNestedTargets = Map.of();

  Set<String> allNestedKeysInUnit = Set.of();

  Set<String> enclosingAncestorKeys = Set.of();

  final Map<CallStmt, AnalyzedProgram.ResolvedNestedCall> resolvedNestedCalls =
      new IdentityHashMap<>();

  final Map<CancelStmt, AnalyzedProgram.ResolvedNestedCall> resolvedNestedCancels =
      new IdentityHashMap<>();

  final List<CallStmt> recordedCalls = new ArrayList<>();

  final Map<ResolvedDataItem, UsingParam.ParamMode> usingParamModes = new IdentityHashMap<>();

  final DataDivisionValidator dataValidator = new DataDivisionValidator(this);
  final FileInteropAnalyzer fileInteropAnalyzer = new FileInteropAnalyzer(this);
  final ProcedureStatementAnalyzer stmtAnalyzer = new ProcedureStatementAnalyzer(this);

  private SemanticAnalyzer(
      SymbolTable symbols,
      Set<String> invalidSymbols,
      Set<String> invalidFiles,
      Map<String, ResolvedClass> resolvedClasses,
      Map<String, Class<?>> loadedClasses,
      Set<String> invalidRepositoryAliases,
      Supplier<ClasspathResolver> resolverSupplier,
      DiagnosticBag diagnostics,
      String programSimpleClassName,
      String programFqcn,
      Set<String> inScopeTypeNames,
      String effectivePackage) {
    this.symbols = symbols;
    this.invalidSymbols = invalidSymbols;
    this.invalidFiles = invalidFiles;
    this.resolvedClasses = resolvedClasses;
    this.loadedClasses = loadedClasses;
    this.invalidRepositoryAliases = invalidRepositoryAliases;
    this.resolverSupplier = resolverSupplier;
    this.diagnostics = diagnostics;
    this.programSimpleClassName = programSimpleClassName;
    this.programFqcn = programFqcn;
    this.inScopeTypeNames = Set.copyOf(inScopeTypeNames);
    this.effectivePackage = effectivePackage == null ? "" : effectivePackage;
  }

  public static AnalyzedProgram analyze(Program program, DiagnosticBag diagnostics) {
    return analyze(program, diagnostics, List.of(), "");
  }

  public static AnalyzedProgram analyze(
      Program program, DiagnosticBag diagnostics, List<Path> extraClasspath) {
    return analyze(program, diagnostics, extraClasspath, "");
  }

  public static AnalyzedProgram analyze(
      Program program, DiagnosticBag diagnostics, List<Path> extraClasspath, String targetPackage) {
    return analyze(program, diagnostics, extraClasspath, targetPackage, null);
  }

  public static AnalyzedProgram analyze(
      Program program,
      DiagnosticBag diagnostics,
      List<Path> extraClasspath,
      String targetPackage,
      Consumer<Path> dependencyOriginListener) {
    return analyze(
        program, diagnostics, extraClasspath, targetPackage, dependencyOriginListener, 0);
  }

  public static List<AnalyzedProgram> analyzeCompilationUnit(
      CompilationUnit unit,
      DiagnosticBag diagnostics,
      List<Path> extraClasspath,
      String targetPackage,
      Consumer<Path> dependencyOriginListener,
      int targetRelease) {
    Objects.requireNonNull(unit, "unit");
    return analyzePrograms(
        unit.programs(),
        diagnostics,
        extraClasspath,
        targetPackage,
        dependencyOriginListener,
        targetRelease);
  }

  public static List<AnalyzedProgram> analyzePrograms(
      List<Program> topLevelPrograms,
      DiagnosticBag diagnostics,
      List<Path> extraClasspath,
      String targetPackage,
      Consumer<Path> dependencyOriginListener,
      int targetRelease) {
    Objects.requireNonNull(topLevelPrograms, "topLevelPrograms");
    Objects.requireNonNull(diagnostics, "diagnostics");
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    String effectivePackage = targetPackage == null ? "" : targetPackage;

    if (topLevelPrograms.isEmpty()) {
      return List.of();
    }

    // Check FQCN & PROGRAM-ID collisions across top-level programs in the batch/multi-file build.
    Map<String, Program> seenFqcns = new LinkedHashMap<>();
    Map<String, String> seenFqcnNames = new LinkedHashMap<>();
    Map<String, Program> seenProgIds = new LinkedHashMap<>();
    List<String> topClassNames = new ArrayList<>(topLevelPrograms.size());
    for (Program prog : topLevelPrograms) {
      String javaClassName =
          prog.programId().isBlank()
              ? "CobolProgram"
              : NamingUtil.toPascalCaseClassName(prog.programId());
      topClassNames.add(javaClassName);
      if (!prog.programId().isBlank()) {
        String idKey = NamingUtil.canonicalCobolKey(prog.programId().trim());
        Program prevId = seenProgIds.putIfAbsent(idKey, prog);
        if (prevId != null) {
          diagnostics.error(
              prog.programIdSpan(),
              "Duplicate PROGRAM-ID '"
                  + prog.programId()
                  + "' conflicts with program '"
                  + prevId.programId()
                  + "'");
        }
      }
      String fqcn =
          effectivePackage.isEmpty() ? javaClassName : effectivePackage + "." + javaClassName;
      String fqcnKey = fqcn.toLowerCase(java.util.Locale.ROOT);
      Program prevFqcn = seenFqcns.putIfAbsent(fqcnKey, prog);
      String prevFqcnName = seenFqcnNames.putIfAbsent(fqcnKey, fqcn);
      if (prevFqcn != null) {
        diagnostics.error(
            prog.programIdSpan(),
            "duplicate generated Java class '"
                + fqcn
                + "' for PROGRAM-ID '"
                + prog.programId()
                + "' conflicts with '"
                + prevFqcnName
                + "' for PROGRAM-ID '"
                + prevFqcn.programId()
                + "'");
      }
    }

    ClasspathResolver lazyResolver = ClasspathResolver.createLazy(extraClasspath, targetRelease);
    try (lazyResolver) {
      Supplier<ClasspathResolver> resolverSupplier = () -> lazyResolver;
      List<AnalyzedProgram> analyzedTopLevel = new ArrayList<>(topLevelPrograms.size());
      Map<Program, List<CallStmt>> callsByProgram = new IdentityHashMap<>();
      Map<String, AnalyzedProgram> topByIdKey = new LinkedHashMap<>();
      List<Map<String, AnalyzedProgram>> nestedMaps = new ArrayList<>(topLevelPrograms.size());

      for (int i = 0; i < topLevelPrograms.size(); i++) {
        Program prog = topLevelPrograms.get(i);
        Set<String> unitNestedKeys = new HashSet<>();
        Map<String, Program> seenUnitIds = new LinkedHashMap<>();
        if (!prog.programId().isBlank()) {
          seenUnitIds.put(NamingUtil.canonicalCobolKey(prog.programId().trim()), prog);
        }
        collectNestedProgramIds(prog.nestedPrograms(), seenUnitIds, unitNestedKeys, diagnostics);

        Map<String, AnalyzedProgram> nestedByKeyPerRoot = new LinkedHashMap<>();
        AnalyzedProgram analyzed =
            analyzeProgramTree(
                prog,
                topClassNames.get(i),
                null,
                0,
                null,
                null,
                Map.of(),
                null,
                Set.of(),
                Set.of(),
                InheritedConfig.EMPTY,
                unitNestedKeys,
                resolverSupplier,
                diagnostics,
                effectivePackage,
                callsByProgram,
                nestedByKeyPerRoot);
        analyzedTopLevel.add(analyzed);
        nestedMaps.add(nestedByKeyPerRoot);
        if (!prog.programId().isBlank()) {
          topByIdKey.putIfAbsent(NamingUtil.canonicalCobolKey(prog.programId().trim()), analyzed);
        }
      }

      // Cross-program static CALL signature validation (lexical nested first, then batch
      // top-level).
      for (int i = 0; i < analyzedTopLevel.size(); i++) {
        validateStaticCallsRecursive(
            analyzedTopLevel.get(i),
            nestedMaps.get(i),
            Set.of(),
            topByIdKey,
            callsByProgram,
            diagnostics);
      }

      return List.copyOf(analyzedTopLevel);
    } finally {
      if (dependencyOriginListener != null) {
        for (Path origin : lazyResolver.loadedDependencyPaths()) {
          dependencyOriginListener.accept(origin);
        }
      }
    }
  }

  private static void collectNestedProgramIds(
      List<Program> children,
      Map<String, Program> seenIds,
      Set<String> unitNestedKeys,
      DiagnosticBag diagnostics) {
    for (Program child : children) {
      if (!child.programId().isBlank()) {
        String key = NamingUtil.canonicalCobolKey(child.programId().trim());
        unitNestedKeys.add(key);
        Program prev = seenIds.putIfAbsent(key, child);
        if (prev != null) {
          diagnostics.error(
              child.programIdSpan(),
              "Duplicate nested PROGRAM-ID '"
                  + child.programId()
                  + "' conflicts with program '"
                  + prev.programId()
                  + "'");
        }
      }
      collectNestedProgramIds(child.nestedPrograms(), seenIds, unitNestedKeys, diagnostics);
    }
  }

  private static void validateStaticCallsRecursive(
      AnalyzedProgram prog,
      Map<String, AnalyzedProgram> nestedByKey,
      Set<String> enclosingKeys,
      Map<String, AnalyzedProgram> topByIdKey,
      Map<Program, List<CallStmt>> callsByProgram,
      DiagnosticBag diagnostics) {
    List<CallStmt> calls = callsByProgram.getOrDefault(prog.ast(), List.of());
    for (CallStmt call : calls) {
      if (!(call.target() instanceof StringLiteral strLit)) {
        continue;
      }
      String targetKey = NamingUtil.canonicalCobolKey(strLit.value().trim());
      AnalyzedProgram targetProg;
      AnalyzedProgram.ResolvedNestedCall nestedCall = prog.resolvedNestedCall(call);
      if (nestedCall != null) {
        targetProg = nestedByKey.get(targetKey);
      } else if (enclosingKeys.contains(targetKey)) {
        // Enclosing ancestor CALL was already diagnosed as an error in ProcedureStatementAnalyzer.
        continue;
      } else {
        targetProg = topByIdKey.get(targetKey);
      }
      if (targetProg == null) {
        continue;
      }
      validateStaticCallSignature(prog, call, strLit.value().trim(), targetProg, diagnostics);
    }
    if (!prog.nestedPrograms().isEmpty()) {
      Set<String> childEnclosing = new HashSet<>(enclosingKeys);
      if (!prog.ast().programId().isBlank()) {
        childEnclosing.add(NamingUtil.canonicalCobolKey(prog.ast().programId().trim()));
      }
      for (AnalyzedProgram child : prog.nestedPrograms()) {
        validateStaticCallsRecursive(
            child, nestedByKey, childEnclosing, topByIdKey, callsByProgram, diagnostics);
      }
    }
  }

  private static void validateStaticCallSignature(
      AnalyzedProgram caller,
      CallStmt call,
      String targetName,
      AnalyzedProgram callee,
      DiagnosticBag diagnostics) {
    List<CallArg> args = call.usingArgs();
    List<AnalyzedProgram.ResolvedUsingParam> params = callee.resolvedUsingParams();
    if (args.size() != params.size()) {
      diagnostics.error(
          call.span(),
          "CALL '"
              + targetName
              + "' passed "
              + args.size()
              + " argument(s), but program '"
              + callee.ast().programId()
              + "' declares "
              + params.size()
              + " USING parameter(s)");
      return;
    }
    for (int i = 0; i < args.size(); i++) {
      CallArg arg = args.get(i);
      AnalyzedProgram.ResolvedUsingParam param = params.get(i);
      if (arg.omitted()) {
        if (param.mode() == UsingParam.ParamMode.VALUE) {
          diagnostics.error(
              arg.span(),
              "OMITTED cannot be passed to BY VALUE parameter '"
                  + param.item().cobolName()
                  + "' of '"
                  + callee.ast().programId()
                  + "'");
        }
        continue;
      }
      if (arg.mode() == CallArgMode.VALUE && param.mode() == UsingParam.ParamMode.REFERENCE) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " passed BY VALUE to BY REFERENCE parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      if (arg.mode() == CallArgMode.REFERENCE && param.mode() == UsingParam.ParamMode.VALUE) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " passed BY REFERENCE to BY VALUE parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      if (arg.mode() == CallArgMode.CONTENT
          && param.mode() == UsingParam.ParamMode.VALUE
          && arg.value() instanceof IdentifierRef argRef
          && !argRef.hasRefMod()
          && caller.resolve(argRef) instanceof ResolvedRef.DataItemRef(ResolvedDataItem argItem)
          && argItem.isNumeric()
          && !argItem.isGroup()
          && param.item().isNumeric()
          && !param.item().isGroup()
          && (argItem.effectiveUsage() != param.item().effectiveUsage()
              || argItem.storageByteLength() != param.item().storageByteLength()
              || argItem.signed() != param.item().signed()
              || argItem.fractionalDigits() != param.item().fractionalDigits()
              || argItem.scalingPositions() != param.item().scalingPositions())) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " passed BY CONTENT has incompatible numeric USAGE/PIC for BY VALUE parameter '"
                + param.item().cobolName()
                + "'; use BY VALUE or matching storage layout");
        continue;
      }
      boolean paramIsObj = param.item().isObjectRef();
      boolean argIsObjOrNull = isObjectOrNullArg(caller, arg);
      if (paramIsObj && !argIsObjOrNull) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " must be an OBJECT REFERENCE (or NULL) for parameter '"
                + param.item().cobolName()
                + "'");
      } else if (!paramIsObj && argIsObjOrNull) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " cannot pass OBJECT REFERENCE/NULL to non-object parameter '"
                + param.item().cobolName()
                + "'");
      }
    }
    if (call.returningTarget() != null) {
      if (callee.resolvedReturningItem() == null) {
        diagnostics.error(
            call.returningTarget().span(),
            "CALL '"
                + targetName
                + "' specifies RETURNING, but program '"
                + callee.ast().programId()
                + "' does not declare PROCEDURE DIVISION RETURNING");
      } else {
        ResolvedRef retResolved = caller.resolve(call.returningTarget());
        if (retResolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem retItem)) {
          boolean calleeIsObj = callee.resolvedReturningItem().isObjectRef();
          boolean callerIsObj = retItem.isObjectRef();
          if (calleeIsObj && !callerIsObj) {
            diagnostics.error(
                call.returningTarget().span(),
                "CALL '"
                    + targetName
                    + "' RETURNING target '"
                    + retItem.cobolName()
                    + "' must be an OBJECT REFERENCE to receive RETURNING item '"
                    + callee.resolvedReturningItem().cobolName()
                    + "'");
          } else if (!calleeIsObj && callerIsObj) {
            diagnostics.error(
                call.returningTarget().span(),
                "CALL '"
                    + targetName
                    + "' RETURNING target '"
                    + retItem.cobolName()
                    + "' cannot be an OBJECT REFERENCE for non-object RETURNING item '"
                    + callee.resolvedReturningItem().cobolName()
                    + "'");
          }
        }
      }
    }
  }

  private static boolean isObjectOrNullArg(AnalyzedProgram caller, CallArg arg) {
    if (arg.value() instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      return true;
    }
    if (arg.value() instanceof IdentifierRef ref) {
      ResolvedRef resolved = caller.resolve(ref);
      return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
          && item.isObjectRef();
    }
    return false;
  }

  public static AnalyzedProgram analyze(
      Program program,
      DiagnosticBag diagnostics,
      List<Path> extraClasspath,
      String targetPackage,
      Consumer<Path> dependencyOriginListener,
      int targetRelease) {
    Objects.requireNonNull(program, "program");
    Objects.requireNonNull(diagnostics, "diagnostics");
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    String effectivePackage = targetPackage == null ? "" : targetPackage;

    ClasspathResolver lazyResolver = ClasspathResolver.createLazy(extraClasspath, targetRelease);
    try (lazyResolver) {
      Supplier<ClasspathResolver> resolverSupplier = () -> lazyResolver;
      String javaClassName =
          program.programId().isBlank()
              ? "CobolProgram"
              : NamingUtil.toPascalCaseClassName(program.programId());
      Set<String> unitNestedKeys = new HashSet<>();
      Map<String, Program> seenUnitIds = new LinkedHashMap<>();
      if (!program.programId().isBlank()) {
        seenUnitIds.put(NamingUtil.canonicalCobolKey(program.programId().trim()), program);
      }
      collectNestedProgramIds(program.nestedPrograms(), seenUnitIds, unitNestedKeys, diagnostics);
      Map<Program, List<CallStmt>> callsByProgram = new IdentityHashMap<>();
      Map<String, AnalyzedProgram> nestedByKey = new LinkedHashMap<>();
      AnalyzedProgram analyzed =
          analyzeProgramTree(
              program,
              javaClassName,
              null,
              0,
              null,
              null,
              Map.of(),
              null,
              Set.of(),
              Set.of(),
              InheritedConfig.EMPTY,
              unitNestedKeys,
              resolverSupplier,
              diagnostics,
              effectivePackage,
              callsByProgram,
              nestedByKey);
      Map<String, AnalyzedProgram> topMap =
          program.programId().isBlank()
              ? Map.of()
              : Map.of(NamingUtil.canonicalCobolKey(program.programId().trim()), analyzed);
      validateStaticCallsRecursive(
          analyzed, nestedByKey, Set.of(), topMap, callsByProgram, diagnostics);
      return analyzed;
    } finally {
      if (dependencyOriginListener != null) {
        for (Path origin : lazyResolver.loadedDependencyPaths()) {
          dependencyOriginListener.accept(origin);
        }
      }
    }
  }

  private record InheritedConfig(
      Map<String, Alphabet> alphabets,
      Alphabet collatingAlphabet,
      Map<String, ResolvedClass> resolvedClasses,
      Map<String, Class<?>> loadedClasses,
      Set<String> enclosingMemberTypeNames,
      String topLevelFqcn) {
    static final InheritedConfig EMPTY =
        new InheritedConfig(Map.of(), null, Map.of(), Map.of(), Set.of(), null);
  }

  private static AnalyzedProgram analyzeProgramTree(
      Program program,
      String javaClassName,
      String enclosingClassName,
      int nestingDepth,
      SymbolTable parentSymbols,
      FileTable parentFiles,
      Map<String, AnalyzedProgram.ResolvedNestedCall> inheritedVisibleCommon,
      AnalyzedProgram.ResolvedNestedCall selfSlot,
      Set<String> enclosingAncestorKeys,
      Set<String> enclosingTypeNames,
      InheritedConfig inheritedConfig,
      Set<String> unitNestedKeys,
      Supplier<ClasspathResolver> resolverSupplier,
      DiagnosticBag diagnostics,
      String effectivePackage,
      Map<Program, List<CallStmt>> callsByProgram,
      Map<String, AnalyzedProgram> nestedByKey) {
    if (program.programId().isBlank()) {
      diagnostics.error(program.programIdSpan(), "PROGRAM-ID must not be blank");
    }
    String topLevelFqcn =
        inheritedConfig.topLevelFqcn() != null
            ? inheritedConfig.topLevelFqcn()
            : (effectivePackage.isEmpty() ? javaClassName : effectivePackage + "." + javaClassName);

    // Pre-allocate nested child class names and cache field bases for lexical CALL resolution.
    Set<String> usedNestedTypeNames = new HashSet<>(enclosingTypeNames);
    usedNestedTypeNames.add(javaClassName);
    for (AnalyzedProgram.ResolvedNestedCall inherited : inheritedVisibleCommon.values()) {
      usedNestedTypeNames.add(inherited.targetJavaType());
    }
    List<String> childClassNames = new ArrayList<>(program.nestedPrograms().size());
    List<String> childCacheBases = new ArrayList<>(program.nestedPrograms().size());
    Map<String, AnalyzedProgram.ResolvedNestedCall> directChildEntries = new LinkedHashMap<>();
    Set<String> usedCacheBases = new HashSet<>();
    for (Program child : program.nestedPrograms()) {
      String childClass =
          NamingUtil.resolveUniqueNestedClassName(child.programId(), usedNestedTypeNames);
      usedNestedTypeNames.add(childClass);
      childClassNames.add(childClass);
      String cacheBase = NamingUtil.resolveUniqueFieldName(child.programId(), usedCacheBases);
      usedCacheBases.add(cacheBase);
      childCacheBases.add(cacheBase);
      if (!child.programId().isBlank()) {
        String key = NamingUtil.canonicalCobolKey(child.programId().trim());
        directChildEntries.putIfAbsent(
            key,
            new AnalyzedProgram.ResolvedNestedCall(
                child.programId().trim().toUpperCase(java.util.Locale.ROOT),
                childClass,
                cacheBase,
                0,
                true,
                child.attributes().common(),
                child.attributes().initial(),
                child.attributes().recursive()));
      }
    }

    Set<String> inScopeTypeNames = new HashSet<>(enclosingTypeNames);
    inScopeTypeNames.add(javaClassName);
    inScopeTypeNames.addAll(inheritedConfig.enclosingMemberTypeNames());
    inScopeTypeNames.addAll(childClassNames);

    Map<String, AnalyzedProgram.ResolvedNestedCall> visibleTargets =
        new LinkedHashMap<>(inheritedVisibleCommon);
    visibleTargets.putAll(directChildEntries);
    if (selfSlot != null && !program.programId().isBlank()) {
      String selfKey = NamingUtil.canonicalCobolKey(program.programId().trim());
      visibleTargets.putIfAbsent(selfKey, selfSlot);
    }

    Set<String> invalidSymbols = new HashSet<>();
    Set<String> invalidFiles = new HashSet<>();
    Set<String> usedJavaFieldNames = new HashSet<>();

    Map<String, Alphabet> effectiveAlphabets = new LinkedHashMap<>(inheritedConfig.alphabets());
    Alphabet resolvedCollatingAlphabet =
        resolveSpecialNames(
            program.specialNames(),
            effectiveAlphabets,
            inheritedConfig.collatingAlphabet(),
            diagnostics);

    // Stage 0: Resolve REPOSITORY class entries via isolated ClasspathResolver, inheriting
    // enclosing CONFIGURATION SECTION entries while allowing local overrides.
    Map<String, ResolvedClass> resolvedClasses =
        new LinkedHashMap<>(inheritedConfig.resolvedClasses());
    Map<String, Class<?>> loadedClasses = new HashMap<>(inheritedConfig.loadedClasses());
    Set<String> localRepositoryAliases = new HashSet<>();
    Set<String> invalidRepositoryAliases = new HashSet<>();
    if (!program.repositoryEntries().isEmpty()) {
      ClasspathResolver resolver = resolverSupplier.get();
      for (RepositoryEntry entry : program.repositoryEntries()) {
        String aliasKey = NamingUtil.canonicalCobolKey(entry.alias());
        if (!localRepositoryAliases.add(aliasKey)) {
          diagnostics.error(
              entry.aliasSpan(), "Duplicate REPOSITORY class alias '" + entry.alias() + "'");
          continue;
        }
        Optional<Class<?>> resolved = resolver.resolveClass(entry.className());
        if (resolved.isEmpty()) {
          diagnostics.error(
              entry.classNameSpan(),
              "Class '"
                  + entry.className()
                  + "' in REPOSITORY entry '"
                  + entry.alias()
                  + "' could not be found on the classpath");
          invalidRepositoryAliases.add(aliasKey);
          resolvedClasses.remove(aliasKey);
          loadedClasses.remove(aliasKey);
          continue;
        }
        Class<?> cls = resolved.get();
        try {
          if (!ClasspathResolver.isPubliclyAccessible(cls)) {
            diagnostics.error(
                entry.classNameSpan(),
                "Class '"
                    + entry.className()
                    + "' in REPOSITORY entry '"
                    + entry.alias()
                    + "' is not publicly accessible");
            invalidRepositoryAliases.add(aliasKey);
            resolvedClasses.remove(aliasKey);
            loadedClasses.remove(aliasKey);
            continue;
          }
          if (!effectivePackage.isEmpty() && cls.getPackageName().isEmpty()) {
            diagnostics.error(
                entry.classNameSpan(),
                "Cannot reference unnamed-package class '"
                    + entry.className()
                    + "' when compiling into package '"
                    + effectivePackage
                    + "'");
            invalidRepositoryAliases.add(aliasKey);
            resolvedClasses.remove(aliasKey);
            loadedClasses.remove(aliasKey);
            continue;
          }
          String shadowReason =
              describeProgramIdShadowing(
                  cls, inScopeTypeNames, topLevelFqcn, effectivePackage, resolver);
          if (shadowReason != null) {
            diagnostics.error(
                entry.classNameSpan(),
                "REPOSITORY class '" + entry.className() + "' " + shadowReason);
            invalidRepositoryAliases.add(aliasKey);
            resolvedClasses.remove(aliasKey);
            loadedClasses.remove(aliasKey);
            continue;
          }
          resolvedClasses.put(
              aliasKey,
              new ResolvedClass(
                  entry.alias(),
                  cls.getName(),
                  ClasspathResolver.javaSourceTypeName(cls),
                  cls.getTypeParameters().length > 0,
                  cls.isInterface(),
                  Modifier.isAbstract(cls.getModifiers())));
          loadedClasses.put(aliasKey, cls);
        } catch (LinkageError | TypeNotPresentException e) {
          diagnostics.error(
              entry.classNameSpan(),
              "Cannot inspect class '"
                  + entry.className()
                  + "' in REPOSITORY entry '"
                  + entry.alias()
                  + "': missing dependency ("
                  + e.getMessage()
                  + ")");
          invalidRepositoryAliases.add(aliasKey);
          resolvedClasses.remove(aliasKey);
          loadedClasses.remove(aliasKey);
        }
      }
    }
    Set<String> reservedPackageRoots =
        DataDivisionValidator.collectReservedPackageRoots(effectivePackage, loadedClasses.values());

    // Stage 1a: 1-to-1 SELECT <-> FD matching.
    Map<String, FileControlEntry> selectsByKey = new LinkedHashMap<>();
    for (FileControlEntry entry : program.fileControls()) {
      String key = NamingUtil.canonicalCobolKey(entry.fileName());
      if (selectsByKey.containsKey(key)) {
        diagnostics.error(
            entry.fileNameSpan(), "Duplicate SELECT for file '" + entry.fileName() + "'");
      } else {
        selectsByKey.put(key, entry);
      }
    }

    Map<String, FileDescription> fdsByKey = new LinkedHashMap<>();
    for (FileDescription fd : program.fileDescriptions()) {
      String key = NamingUtil.canonicalCobolKey(fd.fileName());
      if (fdsByKey.containsKey(key)) {
        diagnostics.error(fd.fileNameSpan(), "Duplicate FD for file '" + fd.fileName() + "'");
        DataDivisionValidator.recordItemNamesAsInvalid(fd.records(), invalidSymbols);
      } else {
        fdsByKey.put(key, fd);
      }
    }

    for (Map.Entry<String, FileControlEntry> e : selectsByKey.entrySet()) {
      if (!fdsByKey.containsKey(e.getKey())) {
        FileControlEntry entry = e.getValue();
        diagnostics.error(
            entry.fileNameSpan(),
            "SELECT file '" + entry.fileName() + "' has no matching FD in FILE SECTION");
        invalidFiles.add(e.getKey());
      }
    }

    for (Map.Entry<String, FileDescription> e : fdsByKey.entrySet()) {
      if (!selectsByKey.containsKey(e.getKey())) {
        FileDescription fd = e.getValue();
        diagnostics.error(
            fd.fileNameSpan(), "FD '" + fd.fileName() + "' has no matching SELECT in FILE-CONTROL");
        invalidFiles.add(e.getKey());
        DataDivisionValidator.recordItemNamesAsInvalid(fd.records(), invalidSymbols);
      }
    }

    // Stage 1b: Stack-based hierarchy construction, level validation, and USAGE inheritance.
    Set<String> rootSiblingKeys = new HashSet<>();
    List<BuildNode> wsRoots =
        DataDivisionValidator.buildHierarchy(
            program.workingStorage(), false, rootSiblingKeys, invalidSymbols, diagnostics);
    DataDivisionValidator.markSection(wsRoots, DataSection.WORKING_STORAGE);
    List<BuildNode> lsRoots =
        DataDivisionValidator.buildHierarchy(
            program.localStorage(), false, rootSiblingKeys, invalidSymbols, diagnostics);
    DataDivisionValidator.markSection(lsRoots, DataSection.LOCAL_STORAGE);
    List<BuildNode> lkRoots =
        DataDivisionValidator.buildHierarchy(
            program.linkageSection(), false, rootSiblingKeys, invalidSymbols, diagnostics);
    DataDivisionValidator.markSection(lkRoots, DataSection.LINKAGE);
    List<BuildNode> roots = new ArrayList<>(wsRoots.size() + lsRoots.size() + lkRoots.size());
    roots.addAll(wsRoots);
    roots.addAll(lsRoots);
    roots.addAll(lkRoots);
    DataDivisionValidator.validateTreeNodes(
        roots,
        Usage.DISPLAY,
        false,
        resolvedClasses,
        invalidRepositoryAliases,
        invalidSymbols,
        diagnostics);

    List<FdBuildGroup> fdGroups = new ArrayList<>();
    for (Map.Entry<String, FileControlEntry> e : selectsByKey.entrySet()) {
      String key = e.getKey();
      FileDescription fd = fdsByKey.get(key);
      if (fd == null) {
        continue;
      }
      List<BuildNode> fdRoots =
          DataDivisionValidator.buildHierarchy(
              fd.records(), true, rootSiblingKeys, invalidSymbols, diagnostics);
      DataDivisionValidator.markSection(fdRoots, DataSection.FILE);
      if (fdRoots.isEmpty()) {
        diagnostics.error(
            fd.fileNameSpan(),
            "FD '" + fd.fileName() + "' must contain at least one level 01 record description");
        invalidFiles.add(key);
        continue;
      }
      for (BuildNode fdRoot : fdRoots) {
        if (fdRoot.ast.redefinesTarget() != null) {
          diagnostics.error(
              fdRoot.ast.span(),
              "REDEFINES clause is not allowed on level 01 record '"
                  + fdRoot.ast.displayName()
                  + "' in FILE SECTION; multiple 01 records under the same FD implicitly share the"
                  + " record buffer");
          DataDivisionValidator.markNodeInvalid(fdRoot, invalidSymbols);
        }
      }
      DataDivisionValidator.validateTreeNodes(
          fdRoots,
          Usage.DISPLAY,
          true,
          resolvedClasses,
          invalidRepositoryAliases,
          invalidSymbols,
          diagnostics);
      fdGroups.add(new FdBuildGroup(fd.fileName(), fdRoots));
    }

    // Stage 2: Hybrid storage classification, byte layout, REDEFINES, OCCURS, and INDEXED BY.
    DataDivisionValidator.BufferPromotionKeys promotionKeys =
        DataDivisionValidator.collectBufferPromotionKeys(
            program, roots, fdGroups, fdsByKey, parentSymbols, parentFiles);
    DataLayoutCalculator.LayoutResult layout =
        DataLayoutCalculator.compute(
            roots,
            fdGroups,
            usedJavaFieldNames,
            invalidSymbols,
            resolvedClasses,
            promotionKeys.refModTargetKeys(),
            promotionKeys.rawTransferTargets(),
            promotionKeys.byRefPromotionTargets(),
            reservedPackageRoots,
            diagnostics);
    DataDivisionValidator.propagateGlobalFlags(layout.rootItems(), fdsByKey, layout);
    for (ResolvedDataItem item : layout.allItems()) {
      if (item.isObjectRef()) {
        String alias = item.ast().objectClassAlias();
        if (alias == null) {
          item.setResolvedObjectClass(Object.class);
        } else {
          String aliasKey = NamingUtil.canonicalCobolKey(alias);
          Class<?> cls = loadedClasses.get(aliasKey);
          if (cls != null && !localRepositoryAliases.contains(aliasKey)) {
            String shadowReason =
                describeProgramIdShadowing(
                    cls, inScopeTypeNames, topLevelFqcn, effectivePackage, resolverSupplier.get());
            if (shadowReason != null) {
              diagnostics.error(
                  item.ast().objectClassAliasSpan() != null
                      ? item.ast().objectClassAliasSpan()
                      : item.ast().span(),
                  "REPOSITORY class '" + cls.getName() + "' " + shadowReason);
            }
          }
          item.setResolvedObjectClass(cls);
        }
      }
    }

    // Stage 3: Build hierarchical SymbolTable, validate VALUE/88s, ODOs, and FileTable.
    SymbolTable symbols =
        layout.allItems().isEmpty()
            ? (parentSymbols != null
                ? new SymbolTable(
                    List.of(), List.of(), List.of(), List.of(), List.of(), parentSymbols)
                : SymbolTable.empty())
            : new SymbolTable(
                layout.allItems(),
                layout.rootItems(),
                layout.recordBuffers(),
                layout.conditionNames(),
                layout.indexNames(),
                parentSymbols);

    DataDivisionValidator.validateIndexNameCollisions(layout, diagnostics);
    DataDivisionValidator.validateAllInitialValues(
        layout.allItems(), layout.fdBuffers(), diagnostics);
    DataDivisionValidator.validateAllConditionValues(
        layout.conditionNames(), resolvedCollatingAlphabet, diagnostics);

    SemanticAnalyzer analyzer =
        new SemanticAnalyzer(
            symbols,
            invalidSymbols,
            invalidFiles,
            resolvedClasses,
            loadedClasses,
            invalidRepositoryAliases,
            resolverSupplier,
            diagnostics,
            javaClassName,
            topLevelFqcn,
            inScopeTypeNames,
            effectivePackage);
    analyzer.currentProgramId = program.programId();
    analyzer.visibleNestedTargets = visibleTargets;
    analyzer.allNestedKeysInUnit = unitNestedKeys;
    analyzer.enclosingAncestorKeys = enclosingAncestorKeys;
    analyzer.files =
        parentFiles != null ? new FileTable(List.of(), parentFiles) : FileTable.empty();
    analyzer.dataValidator.resolveOdoDimensions(layout.allItems());
    analyzer.dataValidator.resolveOccursKeys(layout.allItems());
    FileTable fileTable =
        analyzer.dataValidator.buildFileTable(
            selectsByKey, fdsByKey, layout, usedJavaFieldNames, reservedPackageRoots);
    analyzer.files = fileTable;

    // Stage 3b: Validate PROCEDURE DIVISION USING / RETURNING against LINKAGE SECTION.
    List<AnalyzedProgram.ResolvedUsingParam> resolvedUsing = new ArrayList<>();
    Set<ResolvedDataItem> seenUsingItems = Collections.newSetFromMap(new IdentityHashMap<>());
    for (UsingParam param : program.usingParams()) {
      if (!param.target().subscripts().isEmpty() || param.target().hasRefMod()) {
        diagnostics.error(
            param.span(),
            "PROCEDURE DIVISION USING parameter '"
                + param.target().name()
                + "' must be an unqualified or qualified 01/77 LINKAGE SECTION name");
        continue;
      }
      ResolvedRef ref = analyzer.resolveRef(param.target());
      if (ref == null) {
        continue;
      }
      if (!(ref instanceof ResolvedRef.DataItemRef(ResolvedDataItem item))) {
        diagnostics.error(
            param.span(),
            "PROCEDURE DIVISION USING parameter '"
                + param.target().name()
                + "' must be a data item, not a condition or index name");
        continue;
      }
      if (!validateLinkageRootParam(item, param.span(), "USING", diagnostics)) {
        continue;
      }
      if (!seenUsingItems.add(item)) {
        diagnostics.error(
            param.span(),
            "Duplicate parameter '" + item.cobolName() + "' in PROCEDURE DIVISION USING");
        continue;
      }
      resolvedUsing.add(new AnalyzedProgram.ResolvedUsingParam(item, param.mode()));
      analyzer.usingParamModes.put(item, param.mode());
    }

    ResolvedDataItem resolvedReturning = null;
    if (program.returningItem() != null) {
      IdentifierRef retRef = program.returningItem();
      if (!retRef.subscripts().isEmpty() || retRef.hasRefMod()) {
        diagnostics.error(
            retRef.span(),
            "PROCEDURE DIVISION RETURNING item '"
                + retRef.name()
                + "' must be a 01/77 LINKAGE SECTION name");
      } else {
        ResolvedRef ref = analyzer.resolveRef(retRef);
        if (ref instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          if (validateLinkageRootParam(item, retRef.span(), "RETURNING", diagnostics)) {
            if (seenUsingItems.contains(item)) {
              diagnostics.error(
                  retRef.span(),
                  "PROCEDURE DIVISION RETURNING item '"
                      + item.cobolName()
                      + "' must not also appear in USING");
            } else {
              resolvedReturning = item;
            }
          }
        } else if (ref != null) {
          diagnostics.error(
              retRef.span(),
              "PROCEDURE DIVISION RETURNING item '"
                  + retRef.name()
                  + "' must be a data item, not a condition or index name");
        }
      }
    }

    // Stage 4: Build procedure table (if paragraphs/sections exist) and analyze statements.
    ProcedureTable procedures;
    if (!program.hasProcedures()) {
      analyzer.stmtAnalyzer.analyzeStatements(program.statements());
      procedures =
          analyzer.hasStopRun
              ? new ProcedureTable(List.of(), List.of(), ControlFlowMode.FLAT, true, false)
              : ProcedureTable.empty();
    } else {
      procedures = analyzer.buildAndAnalyzeProcedures(program, usedJavaFieldNames);
    }

    callsByProgram.put(program, List.copyOf(analyzer.recordedCalls));

    // Stage 5: Recursively analyze nested programs with parent-chained SymbolTable / FileTable.
    List<AnalyzedProgram> analyzedNested = new ArrayList<>(program.nestedPrograms().size());
    Set<String> childEnclosingTypeNames = new HashSet<>(enclosingTypeNames);
    childEnclosingTypeNames.add(javaClassName);
    Set<String> childMemberTypeNames = new HashSet<>(inheritedConfig.enclosingMemberTypeNames());
    childMemberTypeNames.addAll(childClassNames);
    InheritedConfig childInheritedConfig =
        new InheritedConfig(
            effectiveAlphabets,
            resolvedCollatingAlphabet,
            resolvedClasses,
            loadedClasses,
            childMemberTypeNames,
            topLevelFqcn);
    for (int i = 0; i < program.nestedPrograms().size(); i++) {
      Program child = program.nestedPrograms().get(i);
      String childKey = NamingUtil.canonicalCobolKey(child.programId().trim());
      String childClassName = childClassNames.get(i);
      String childCacheBase = childCacheBases.get(i);

      Map<String, AnalyzedProgram.ResolvedNestedCall> childInherited = new LinkedHashMap<>();
      for (Map.Entry<String, AnalyzedProgram.ResolvedNestedCall> e :
          inheritedVisibleCommon.entrySet()) {
        AnalyzedProgram.ResolvedNestedCall prev = e.getValue();
        if (prev.isCommon() && !e.getKey().equals(childKey)) {
          childInherited.put(
              e.getKey(),
              new AnalyzedProgram.ResolvedNestedCall(
                  prev.targetProgramId(),
                  prev.targetJavaType(),
                  prev.cacheFieldBase(),
                  prev.ancestorHops() + 1,
                  false,
                  true,
                  prev.isInitial(),
                  prev.isRecursive()));
        }
      }
      for (Map.Entry<String, AnalyzedProgram.ResolvedNestedCall> e :
          directChildEntries.entrySet()) {
        AnalyzedProgram.ResolvedNestedCall sib = e.getValue();
        if (sib.isCommon() && !e.getKey().equals(childKey)) {
          childInherited.put(
              e.getKey(),
              new AnalyzedProgram.ResolvedNestedCall(
                  sib.targetProgramId(),
                  sib.targetJavaType(),
                  sib.cacheFieldBase(),
                  1,
                  false,
                  true,
                  sib.isInitial(),
                  sib.isRecursive()));
        }
      }
      AnalyzedProgram.ResolvedNestedCall childSelfSlot =
          new AnalyzedProgram.ResolvedNestedCall(
              child.programId().trim().toUpperCase(java.util.Locale.ROOT),
              childClassName,
              childCacheBase,
              1,
              false,
              child.attributes().common(),
              child.attributes().initial(),
              child.attributes().recursive());
      Set<String> childAncestors = new HashSet<>(enclosingAncestorKeys);
      if (!program.programId().isBlank()) {
        childAncestors.add(NamingUtil.canonicalCobolKey(program.programId().trim()));
      }

      AnalyzedProgram analyzedChild =
          analyzeProgramTree(
              child,
              childClassName,
              javaClassName,
              nestingDepth + 1,
              symbols,
              fileTable,
              childInherited,
              childSelfSlot,
              childAncestors,
              childEnclosingTypeNames,
              childInheritedConfig,
              unitNestedKeys,
              resolverSupplier,
              diagnostics,
              effectivePackage,
              callsByProgram,
              nestedByKey);
      analyzedNested.add(analyzedChild);
      if (!childKey.isEmpty()) {
        nestedByKey.putIfAbsent(childKey, analyzedChild);
      }
    }

    return new AnalyzedProgram(
        program,
        javaClassName,
        symbols,
        analyzer.resolvedRefs,
        procedures,
        analyzer.resolvedProcedures,
        fileTable,
        analyzer.correspondingPairs,
        analyzer.resolvedSearches,
        resolvedClasses,
        analyzer.resolvedInvokes,
        analyzer.usesExceptionObject,
        effectivePackage,
        analyzer.longRangeIntegerCalls,
        List.copyOf(analyzer.referencedInteropTypes),
        resolvedCollatingAlphabet,
        resolvedUsing,
        resolvedReturning,
        analyzer.hasCalls,
        analyzer.hasExitProgram,
        analyzedNested,
        analyzer.resolvedNestedCalls,
        analyzer.resolvedNestedCancels,
        enclosingClassName,
        nestingDepth);
  }

  private static boolean validateLinkageRootParam(
      ResolvedDataItem item,
      dev.cblang.diagnostic.SourceSpan span,
      String clauseName,
      DiagnosticBag diagnostics) {
    if (!item.isLinkage()) {
      diagnostics.error(
          span,
          "PROCEDURE DIVISION "
              + clauseName
              + " item '"
              + item.cobolName()
              + "' must be declared in LINKAGE SECTION");
      return false;
    }
    int level = item.ast().level();
    if (level != 1 && level != 77) {
      diagnostics.error(
          span,
          "PROCEDURE DIVISION "
              + clauseName
              + " item '"
              + item.cobolName()
              + "' must be a level 01 or 77 LINKAGE SECTION entry");
      return false;
    }
    if (item.redefinesTarget() != null) {
      diagnostics.error(
          span,
          "PROCEDURE DIVISION "
              + clauseName
              + " item '"
              + item.cobolName()
              + "' must not be a REDEFINES entry");
      return false;
    }
    return true;
  }

  private static Alphabet resolveSpecialNames(
      SpecialNames specialNames,
      Map<String, Alphabet> effectiveAlphabets,
      Alphabet inheritedCollatingAlphabet,
      DiagnosticBag diagnostics) {
    if (specialNames == null || specialNames.isEmpty()) {
      return inheritedCollatingAlphabet;
    }
    Set<String> localAlphabetKeys = new HashSet<>();
    Set<String> invalidCustomAlphabets = new HashSet<>();
    for (Alphabet alpha : specialNames.alphabets()) {
      String key = NamingUtil.canonicalCobolKey(alpha.name());
      if (!localAlphabetKeys.add(key)) {
        diagnostics.error(
            alpha.nameSpan(), "Duplicate ALPHABET name '" + alpha.name() + "' in SPECIAL-NAMES");
        continue;
      }
      if (alpha.kind() == Alphabet.Kind.CUSTOM) {
        int errorsBefore = diagnostics.errors().size();
        validateCustomAlphabet(alpha, diagnostics);
        if (diagnostics.errors().size() > errorsBefore) {
          invalidCustomAlphabets.add(key);
          effectiveAlphabets.remove(key);
          continue;
        }
      }
      effectiveAlphabets.put(key, alpha);
    }
    if (specialNames.collatingSequence() == null) {
      return inheritedCollatingAlphabet;
    }
    String seqName = specialNames.collatingSequence();
    String seqKey = NamingUtil.canonicalCobolKey(seqName);
    if (invalidCustomAlphabets.contains(seqKey)) {
      return null;
    }
    Alphabet resolved = effectiveAlphabets.get(seqKey);
    if (resolved == null) {
      diagnostics.error(
          specialNames.collatingSequenceSpan(),
          "PROGRAM COLLATING SEQUENCE '"
              + seqName
              + "' does not match any ALPHABET declared in SPECIAL-NAMES");
      return null;
    }
    return resolved;
  }

  private static void validateCustomAlphabet(Alphabet alpha, DiagnosticBag diagnostics) {
    int errorsBefore = diagnostics.errors().size();
    Set<Character> seenChars = new HashSet<>();
    Set<Integer> seenOrdinals = new HashSet<>();
    for (AlphabetEntry entry : alpha.entries()) {
      if (entry instanceof AlphabetEntry.LiteralItem lit) {
        validateAlphabetLiteral(alpha.name(), lit, false, seenChars, seenOrdinals, diagnostics);
      } else if (entry instanceof AlphabetEntry.RangeItem range) {
        AlphabetEntry.LiteralItem start = range.start();
        AlphabetEntry.LiteralItem end = range.end();
        if (start.numericOrdinal() != end.numericOrdinal()) {
          diagnostics.error(
              range.span(),
              "THRU endpoints in ALPHABET '"
                  + alpha.name()
                  + "' must both be literals or both be ordinals");
          continue;
        }
        if (start.numericOrdinal()) {
          int s = parseAlphabetOrdinal(alpha.name(), start, diagnostics);
          int e = parseAlphabetOrdinal(alpha.name(), end, diagnostics);
          if (s >= 1 && e >= 1) {
            int step = s <= e ? 1 : -1;
            for (int ord = s; ; ord += step) {
              if (!seenOrdinals.add(ord)) {
                diagnostics.error(
                    range.span(),
                    "Duplicate ordinal " + ord + " in ALPHABET '" + alpha.name() + "'");
                break;
              }
              if (ord == e) {
                break;
              }
            }
          }
        } else {
          if (start.value().length() != 1) {
            diagnostics.error(
                start.span(),
                "THRU start literal in ALPHABET '" + alpha.name() + "' must be a single character");
          } else if (end.value().length() != 1) {
            diagnostics.error(
                end.span(),
                "THRU end literal in ALPHABET '" + alpha.name() + "' must be a single character");
          } else {
            char sc = start.value().charAt(0);
            char ec = end.value().charAt(0);
            if (sc > 0xFF || ec > 0xFF) {
              diagnostics.error(
                  range.span(),
                  "THRU literals in ALPHABET '"
                      + alpha.name()
                      + "' must be single-byte Latin-1 characters");
            } else {
              if (!seenChars.add(sc)) {
                diagnostics.error(
                    start.span(),
                    "Duplicate character '" + sc + "' in ALPHABET '" + alpha.name() + "'");
              }
              if (ec != sc && !seenChars.add(ec)) {
                diagnostics.error(
                    end.span(),
                    "Duplicate character '" + ec + "' in ALPHABET '" + alpha.name() + "'");
              }
            }
          }
        }
      } else if (entry instanceof AlphabetEntry.AlsoItem also) {
        Boolean expectNumeric = null;
        for (AlphabetEntry.LiteralItem item : also.items()) {
          if (expectNumeric == null) {
            expectNumeric = item.numericOrdinal();
          } else if (expectNumeric != item.numericOrdinal()) {
            diagnostics.error(
                item.span(),
                "ALSO entries in ALPHABET '"
                    + alpha.name()
                    + "' cannot mix numeric ordinals and alphanumeric literals");
            continue;
          }
          validateAlphabetLiteral(alpha.name(), item, true, seenChars, seenOrdinals, diagnostics);
        }
      }
    }
    if (diagnostics.errors().size() == errorsBefore) {
      CblEncoding[] encodings = {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047};
      List<String> failedEncodings = new ArrayList<>();
      String firstFailure = null;
      for (CblEncoding encoding : encodings) {
        try {
          DataDivisionValidator.buildCollation(alpha, encoding);
        } catch (IllegalArgumentException ex) {
          failedEncodings.add(encoding.name());
          if (firstFailure == null) {
            firstFailure = ex.getMessage();
          }
        }
      }
      if (failedEncodings.size() == encodings.length) {
        diagnostics.error(
            alpha.nameSpan(), "Invalid ALPHABET '" + alpha.name() + "': " + firstFailure);
      } else if (!failedEncodings.isEmpty()) {
        diagnostics.warning(
            alpha.nameSpan(),
            "ALPHABET '"
                + alpha.name()
                + "' is invalid under "
                + String.join(", ", failedEncodings)
                + ": "
                + firstFailure);
      }
    }
  }

  private static void validateAlphabetLiteral(
      String alphaName,
      AlphabetEntry.LiteralItem lit,
      boolean requireSingleChar,
      Set<Character> seenChars,
      Set<Integer> seenOrdinals,
      DiagnosticBag diagnostics) {
    if (lit.numericOrdinal()) {
      int ord = parseAlphabetOrdinal(alphaName, lit, diagnostics);
      if (ord >= 1 && !seenOrdinals.add(ord)) {
        diagnostics.error(
            lit.span(), "Duplicate ordinal " + ord + " in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    String val = lit.value();
    if (requireSingleChar && val.length() != 1) {
      diagnostics.error(
          lit.span(), "ALSO literal in ALPHABET '" + alphaName + "' must be a single character");
      return;
    }
    if (val.isEmpty()) {
      diagnostics.error(lit.span(), "Literal in ALPHABET '" + alphaName + "' must not be empty");
      return;
    }
    for (int i = 0; i < val.length(); i++) {
      char c = val.charAt(i);
      if (c > 0xFF) {
        diagnostics.error(
            lit.span(),
            "Character U+"
                + Integer.toHexString(c)
                + " in ALPHABET '"
                + alphaName
                + "' is not representable in a single-byte encoding");
        return;
      }
      if (!seenChars.add(c)) {
        diagnostics.error(
            lit.span(), "Duplicate character '" + c + "' in ALPHABET '" + alphaName + "'");
        return;
      }
    }
  }

  private static int parseAlphabetOrdinal(
      String alphaName, AlphabetEntry.LiteralItem lit, DiagnosticBag diagnostics) {
    try {
      int ord = Integer.parseInt(lit.value());
      if (ord < 1 || ord > 256) {
        diagnostics.error(
            lit.span(),
            "Ordinal " + ord + " in ALPHABET '" + alphaName + "' must be between 1 and 256");
        return -1;
      }
      return ord;
    } catch (NumberFormatException e) {
      diagnostics.error(
          lit.span(),
          "Ordinal '"
              + lit.value()
              + "' in ALPHABET '"
              + alphaName
              + "' must be an integer between 1 and 256");
      return -1;
    }
  }

  private ProcedureTable buildAndAnalyzeProcedures(
      Program program, Set<String> usedJavaFieldNames) {
    Set<String> usedMethodNames = new HashSet<>(usedJavaFieldNames);
    List<ProcedureTable.ProcedureUnit> units = new ArrayList<>();
    List<ProcedureTable.ResolvedSection> resolvedSections = new ArrayList<>();

    // Pre-collect all section names so top-level paragraphs colliding with later sections are
    // caught.
    Set<String> allSectionKeys = new HashSet<>();
    for (ProcedureSection sec : program.sections()) {
      allSectionKeys.add(NamingUtil.canonicalCobolKey(sec.name()));
    }

    if (!program.statements().isEmpty()) {
      String methodName = NamingUtil.resolveUniqueMethodName("entry", usedMethodNames);
      usedMethodNames.add(methodName);
      units.add(
          new ProcedureTable.ProcedureUnit(
              0,
              ProcedureTable.UnitKind.PROGRAM_LEADING,
              null,
              methodName,
              -1,
              program.statements(),
              program.statements().get(0).span()));
    }

    Map<String, ProcedureTable.ResolvedProcedure> topLevelMap =
        paragraphsBySection.computeIfAbsent(-1, k -> new HashMap<>());
    for (Paragraph p : program.paragraphs()) {
      String key = NamingUtil.canonicalCobolKey(p.name());
      boolean conflictsSection = allSectionKeys.contains(key);
      if (conflictsSection) {
        diagnostics.error(
            p.span(), "Procedure name '" + p.name() + "' conflicts with a section name");
      }
      boolean dupPara = topLevelMap.containsKey(key);
      if (dupPara) {
        diagnostics.error(p.span(), "Duplicate paragraph name '" + p.name() + "'");
      }
      int pc = units.size();
      String methodName = NamingUtil.resolveUniqueMethodName(p.name(), usedMethodNames);
      usedMethodNames.add(methodName);
      units.add(
          new ProcedureTable.ProcedureUnit(
              pc,
              ProcedureTable.UnitKind.PARAGRAPH,
              p.name(),
              methodName,
              -1,
              p.statements(),
              p.span()));
      if (!dupPara && !conflictsSection) {
        ProcedureTable.ResolvedProcedure rp =
            new ProcedureTable.ResolvedProcedure(
                ProcedureTable.TargetKind.PARAGRAPH, p.name(), null, -1, pc, pc);
        topLevelMap.put(key, rp);
        allParagraphsByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(rp);
      }
    }

    for (ProcedureSection sec : program.sections()) {
      String secKey = NamingUtil.canonicalCobolKey(sec.name());
      boolean dupSec = sectionsByKey.containsKey(secKey);
      if (dupSec) {
        diagnostics.error(sec.span(), "Duplicate section name '" + sec.name() + "'");
      }
      int secIdx = resolvedSections.size();
      int startPc = units.size();
      if (!sec.leadingStatements().isEmpty() || sec.paragraphs().isEmpty()) {
        String methodName = NamingUtil.resolveUniqueMethodName(sec.name(), usedMethodNames);
        usedMethodNames.add(methodName);
        units.add(
            new ProcedureTable.ProcedureUnit(
                units.size(),
                ProcedureTable.UnitKind.SECTION_LEADING,
                sec.name(),
                methodName,
                secIdx,
                sec.leadingStatements(),
                sec.span()));
      }
      Map<String, ProcedureTable.ResolvedProcedure> secParaMap =
          paragraphsBySection.computeIfAbsent(secIdx, k -> new HashMap<>());
      for (Paragraph p : sec.paragraphs()) {
        String pKey = NamingUtil.canonicalCobolKey(p.name());
        boolean conflictsSection = allSectionKeys.contains(pKey);
        if (conflictsSection) {
          diagnostics.error(
              p.span(), "Procedure name '" + p.name() + "' conflicts with a section name");
        }
        boolean dupPara = secParaMap.containsKey(pKey);
        if (dupPara) {
          diagnostics.error(
              p.span(),
              "Duplicate paragraph name '" + p.name() + "' in section '" + sec.name() + "'");
        }
        int pc = units.size();
        String methodName = NamingUtil.resolveUniqueMethodName(p.name(), usedMethodNames);
        usedMethodNames.add(methodName);
        units.add(
            new ProcedureTable.ProcedureUnit(
                pc,
                ProcedureTable.UnitKind.PARAGRAPH,
                p.name(),
                methodName,
                secIdx,
                p.statements(),
                p.span()));
        if (!dupPara && !conflictsSection && !dupSec) {
          ProcedureTable.ResolvedProcedure rp =
              new ProcedureTable.ResolvedProcedure(
                  ProcedureTable.TargetKind.PARAGRAPH, p.name(), sec.name(), secIdx, pc, pc);
          secParaMap.put(pKey, rp);
          allParagraphsByKey.computeIfAbsent(pKey, k -> new ArrayList<>()).add(rp);
        }
      }
      int endPc = units.size() - 1;
      ProcedureTable.ResolvedSection resolvedSec =
          new ProcedureTable.ResolvedSection(secIdx, sec.name(), startPc, endPc, sec.span());
      resolvedSections.add(resolvedSec);
      if (!dupSec) {
        sectionsByKey.put(secKey, resolvedSec);
      }
    }

    for (ProcedureTable.ProcedureUnit unit : units) {
      this.inParagraph = unit.kind() == ProcedureTable.UnitKind.PARAGRAPH;
      this.currentSectionIndex = unit.sectionIndex();
      stmtAnalyzer.analyzeStatements(unit.statements());
    }

    ControlFlowMode mode = hasGoTo ? ControlFlowMode.DISPATCHER : ControlFlowMode.STRUCTURED;
    return new ProcedureTable(units, resolvedSections, mode, hasStopRun, hasExitSection);
  }

  ResolvedDataItem resolveDataItemRead(IdentifierRef ref, String statementName) {
    ResolvedRef resolved = resolveRef(ref);
    if (resolved == null) {
      return null;
    }
    if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      return item;
    }
    if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
      diagnostics.error(
          ref.span(),
          "Condition name '" + cond.cobolName() + "' cannot be used in " + statementName);
      return null;
    }
    if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      diagnostics.error(
          ref.span(),
          "Index name '" + idx.cobolName() + "' cannot be used in " + statementName + "; use SET");
      return null;
    }
    return null;
  }

  ResolvedDataItem resolveDataItemWrite(IdentifierRef ref, String statementName) {
    ResolvedRef resolved = resolveRef(ref);
    if (resolved == null) {
      return null;
    }
    if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        diagnostics.error(ref.span(), "Special register EXCEPTION-OBJECT is read-only");
        return null;
      }
      return item;
    }
    if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      diagnostics.error(
          ref.span(),
          "Index name '"
              + idx.cobolName()
              + "' cannot be modified by "
              + statementName
              + "; use SET instead");
      return null;
    }
    if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
      diagnostics.error(
          ref.span(),
          "Condition name '"
              + cond.cobolName()
              + "' cannot be modified by "
              + statementName
              + "; use SET ... TO TRUE instead");
      return null;
    }
    return null;
  }

  ResolvedRef resolveRef(IdentifierRef ref) {
    return resolveRefInternal(ref, true);
  }

  ResolvedRef resolveRefInternal(IdentifierRef ref, boolean validateSubscripts) {
    // Analyze subscript expressions first so all nested refs are checked and recorded.
    if (validateSubscripts) {
      for (Expr sub : ref.subscripts()) {
        ExprKind subKind = stmtAnalyzer.analyzeExpr(sub);
        if (subKind != ExprKind.UNKNOWN && !isNumericOrZero(subKind)) {
          diagnostics.error(sub.span(), "Subscript expression must be numeric");
        }
      }
    }
    if (ref.hasRefMod()) {
      if (!validateSubscripts) {
        diagnostics.error(
            ref.refMod().span(), "Reference modification is not allowed in this context");
      } else {
        ExprKind startKind = stmtAnalyzer.analyzeExpr(ref.refMod().start());
        if (startKind != ExprKind.UNKNOWN && !isNumericOrZero(startKind)) {
          diagnostics.error(
              ref.refMod().start().span(), "Reference modification start position must be numeric");
        }
        if (ref.refMod().length() != null) {
          ExprKind lenKind = stmtAnalyzer.analyzeExpr(ref.refMod().length());
          if (lenKind != ExprKind.UNKNOWN && !isNumericOrZero(lenKind)) {
            diagnostics.error(
                ref.refMod().length().span(), "Reference modification length must be numeric");
          }
        }
      }
    }

    SymbolTable.ResolutionResult res = symbols.resolve(ref.name(), ref.qualifiers());
    return switch (res) {
      case SymbolTable.ResolutionResult.Found(ResolvedRef found) -> {
        resolvedRefs.put(ref, found);
        if (found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
          usesExceptionObject = true;
        }
        if (validateSubscripts) {
          int expectedDims =
              switch (found) {
                case ResolvedRef.DataItemRef(ResolvedDataItem item) -> item.dimensions().size();
                case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) ->
                    cond.parent().dimensions().size();
                case ResolvedRef.IndexNameRef ignored -> 0;
              };
          int actualDims = ref.subscripts().size();
          if (actualDims != expectedDims) {
            if (expectedDims == 0) {
              diagnostics.error(
                  ref.span(),
                  "Data item '"
                      + ref.name()
                      + "' is not an OCCURS table and cannot be subscripted");
            } else {
              diagnostics.error(
                  ref.span(),
                  "Expected "
                      + expectedDims
                      + " subscript(s) for '"
                      + ref.name()
                      + "', found "
                      + actualDims);
            }
          }
          if (ref.hasRefMod()) {
            switch (found) {
              case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) ->
                  diagnostics.error(
                      ref.refMod().span(),
                      "Condition name '" + cond.cobolName() + "' cannot be reference-modified");
              case ResolvedRef.IndexNameRef(ResolvedIndexName idx) ->
                  diagnostics.error(
                      ref.refMod().span(),
                      "Index name '" + idx.cobolName() + "' cannot be reference-modified");
              case ResolvedRef.DataItemRef(ResolvedDataItem item) -> {
                if (!item.isGroup()
                    && !item.isString()
                    && !(item.isNumeric() && item.effectiveUsage() == Usage.DISPLAY)) {
                  diagnostics.error(
                      ref.refMod().span(),
                      "Reference modification target '"
                          + item.cobolName()
                          + "' must be alphanumeric, alphabetic, edited, group, or USAGE DISPLAY numeric");
                }
              }
            }
          }
        }
        yield found;
      }
      case SymbolTable.ResolutionResult.Ambiguous(int count) -> {
        diagnostics.error(
            ref.span(),
            "Ambiguous reference '"
                + formatQualifiedName(ref)
                + "' matches "
                + count
                + " items; qualify with OF/IN");
        yield null;
      }
      case SymbolTable.ResolutionResult.NotFound ignored -> {
        if (ref.isQualified()
            || !invalidSymbols.contains(NamingUtil.canonicalCobolKey(ref.name()))) {
          diagnostics.error(ref.span(), "Undefined variable '" + formatQualifiedName(ref) + "'");
        }
        yield null;
      }
    };
  }

  void recordReferencedInteropType(Class<?> cls) {
    if (cls == null) {
      return;
    }
    Class<?> base = cls;
    while (base.isArray()) {
      base = base.getComponentType();
    }
    if (base.isPrimitive() || base == void.class) {
      return;
    }
    referencedInteropTypes.add(
        new AnalyzedProgram.ReferencedInteropType(
            ClasspathResolver.javaSourceTypeName(base), base.getName()));
  }

  String describeProgramIdShadowing(Class<?> cls) {
    return describeProgramIdShadowing(
        cls, inScopeTypeNames, programFqcn, effectivePackage, resolverSupplier.get());
  }

  public static String describeProgramIdShadowing(
      Class<?> cls, String programSimpleClassName, String programFqcn) {
    return describeProgramIdShadowing(cls, Set.of(programSimpleClassName), programFqcn, "", null);
  }

  static String describeProgramIdShadowing(
      Class<?> cls,
      Set<String> inScopeTypeNames,
      String programFqcn,
      String effectivePackage,
      ClasspathResolver resolver) {
    if (cls == null) {
      return null;
    }
    Class<?> base = cls;
    while (base.isArray()) {
      base = base.getComponentType();
    }
    if (base.isPrimitive()) {
      return null;
    }
    Class<?> topLevel = base;
    try {
      for (Class<?> c = base; c != null; c = c.getEnclosingClass()) {
        topLevel = c;
        if (programFqcn.equals(c.getCanonicalName())) {
          return "collides with generated program class '" + programFqcn + "'";
        }
      }
    } catch (LinkageError | TypeNotPresentException e) {
      return "cannot be inspected due to missing dependency (" + e.getMessage() + ")";
    }
    String clsPkg = base.getPackageName();
    return describePackageOrTopNameShadowing(
        clsPkg, topLevel.getSimpleName(), inScopeTypeNames, effectivePackage, resolver);
  }

  public static String describeProgramIdShadowing(
      String candidateCanonicalName,
      String candidateBinaryName,
      String programSimpleClassName,
      String programFqcn) {
    if (candidateCanonicalName == null || candidateCanonicalName.isEmpty()) {
      return null;
    }
    if (programFqcn.equals(candidateCanonicalName)) {
      return "collides with generated program class '" + programFqcn + "'";
    }
    // Check enclosing class prefixes for nested types (e.g. pkg.Outer.Inner vs pkg.Outer).
    if (candidateBinaryName != null && candidateBinaryName.indexOf('$') >= 0) {
      String cur = candidateCanonicalName;
      int dollarCount = 0;
      for (int i = 0; i < candidateBinaryName.length(); i++) {
        if (candidateBinaryName.charAt(i) == '$') {
          dollarCount++;
        }
      }
      for (int k = 0; k < dollarCount; k++) {
        int lastDot = cur.lastIndexOf('.');
        if (lastDot <= 0) {
          break;
        }
        cur = cur.substring(0, lastDot);
        if (programFqcn.equals(cur)) {
          return "collides with generated program class '" + programFqcn + "'";
        }
      }
    }
    String binary = candidateBinaryName != null ? candidateBinaryName : candidateCanonicalName;
    int pkgDot = binary.lastIndexOf('.');
    String clsPkg = pkgDot >= 0 ? binary.substring(0, pkgDot) : "";
    String topClassBinary = pkgDot >= 0 ? binary.substring(pkgDot + 1) : binary;
    int dollar = topClassBinary.indexOf('$');
    String topSimple = dollar >= 0 ? topClassBinary.substring(0, dollar) : topClassBinary;
    return describePackageOrTopNameShadowing(
        clsPkg, topSimple, Set.of(programSimpleClassName), "", null);
  }

  private static String describePackageOrTopNameShadowing(
      String clsPkg,
      String topSimpleName,
      Set<String> inScopeTypeNames,
      String effectivePackage,
      ClasspathResolver resolver) {
    int pkgDot = clsPkg.indexOf('.');
    String pkgRoot = pkgDot >= 0 ? clsPkg.substring(0, pkgDot) : clsPkg;
    if (!pkgRoot.isEmpty()) {
      if (inScopeTypeNames.contains(pkgRoot)) {
        return "package prefix '"
            + pkgRoot
            + "' is shadowed by generated program class '"
            + pkgRoot
            + "'";
      }
      if (isGeneratedFieldOrLocalName(pkgRoot)) {
        return "package prefix '" + pkgRoot + "' is shadowed by generated field '" + pkgRoot + "'";
      }
      if (NamingUtil.isShadowedTypeName(pkgRoot)) {
        return "package prefix '" + pkgRoot + "' is shadowed by imported type '" + pkgRoot + "'";
      }
      if (effectivePackage != null
          && !effectivePackage.isEmpty()
          && resolver != null
          && resolver.resolveClass(effectivePackage + "." + pkgRoot).isPresent()) {
        return "package prefix '"
            + pkgRoot
            + "' is shadowed by same-package class '"
            + effectivePackage
            + "."
            + pkgRoot
            + "'";
      }
    } else if (!topSimpleName.isEmpty()) {
      if (inScopeTypeNames.contains(topSimpleName)) {
        return "unnamed-package type '"
            + topSimpleName
            + "' is shadowed by generated program class '"
            + topSimpleName
            + "'";
      }
      if (NamingUtil.isShadowedTypeName(topSimpleName)
          || isGeneratedFieldOrLocalName(topSimpleName)) {
        return "unnamed-package type '"
            + topSimpleName
            + "' is shadowed by "
            + (NamingUtil.isShadowedTypeName(topSimpleName)
                ? "imported type '"
                : "generated field '")
            + topSimpleName
            + "'";
      }
    }
    return null;
  }

  private static boolean isGeneratedFieldOrLocalName(String name) {
    if (name.equals("_cblCtx")
        || name.equals("_NEXT")
        || name.equals("_STOP")
        || name.equals("_EXIT_SEC")
        || name.equals("_cblExceptionObject")) {
      return true;
    }
    if (name.startsWith("_tmp") && name.length() > 4) {
      for (int i = 4; i < name.length(); i++) {
        char ch = name.charAt(i);
        if (ch < '0' || ch > '9') {
          return false;
        }
      }
      return true;
    }
    return false;
  }

  private static String formatQualifiedName(IdentifierRef ref) {
    if (!ref.isQualified()) {
      return ref.name();
    }
    StringBuilder sb = new StringBuilder(ref.name());
    for (String q : ref.qualifiers()) {
      sb.append(" OF ").append(q);
    }
    return sb.toString();
  }

  static boolean areObjectRefTypesComparable(Class<?> left, Class<?> right) {
    return areObjectRefTypesComparable(left, right, new HashSet<>());
  }

  private static boolean areObjectRefTypesComparable(
      Class<?> left, Class<?> right, Set<String> visited) {
    if (left == null || right == null) {
      return true;
    }
    if (left.isAssignableFrom(right) || right.isAssignableFrom(left)) {
      return true;
    }
    if (left.isArray() && right.isArray()) {
      return areObjectRefTypesComparable(
          left.getComponentType(), right.getComponentType(), visited);
    }
    if (left.isArray() || right.isArray()) {
      return false;
    }
    String pairKey = left.getName() + "<>" + right.getName();
    if (!visited.add(pairKey)) {
      return false;
    }
    try {
      if (left.isSealed()) {
        Class<?>[] permitted = left.getPermittedSubclasses();
        if (permitted != null) {
          for (Class<?> sub : permitted) {
            if (areObjectRefTypesComparable(sub, right, visited)) {
              return true;
            }
          }
          return false;
        }
      }
      if (right.isSealed()) {
        Class<?>[] permitted = right.getPermittedSubclasses();
        if (permitted != null) {
          for (Class<?> sub : permitted) {
            if (areObjectRefTypesComparable(left, sub, visited)) {
              return true;
            }
          }
          return false;
        }
      }
    } catch (LinkageError | TypeNotPresentException e) {
      // Fall back to non-sealed comparability if a permitted subtype is absent from classpath.
    }
    if (left.isInterface() && right.isInterface()) {
      return true;
    }
    if (left.isInterface()) {
      return !Modifier.isFinal(right.getModifiers());
    }
    if (right.isInterface()) {
      return !Modifier.isFinal(left.getModifiers());
    }
    return false;
  }

  static boolean areComparable(ExprKind left, ExprKind right) {
    if (left == ExprKind.UNKNOWN || right == ExprKind.UNKNOWN) {
      return true;
    }
    if (left == ExprKind.OBJECT_REF
        || left == ExprKind.NULL_FIGURATIVE
        || right == ExprKind.OBJECT_REF
        || right == ExprKind.NULL_FIGURATIVE) {
      return (left == ExprKind.OBJECT_REF || left == ExprKind.NULL_FIGURATIVE)
          && (right == ExprKind.OBJECT_REF || right == ExprKind.NULL_FIGURATIVE);
    }
    if (left == ExprKind.INDEX_DATA || right == ExprKind.INDEX_DATA) {
      return (left == ExprKind.INDEX_DATA || isNumericOrZero(left))
          && (right == ExprKind.INDEX_DATA || isNumericOrZero(right));
    }
    if (isNumericOrZero(left) && isNumericOrZero(right)) {
      return true;
    }
    if (isNonNumeric(left) && isNonNumeric(right)) {
      return true;
    }
    return (left == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(right))
        || (right == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(left));
  }

  static boolean isNumericOrZero(ExprKind kind) {
    return kind == ExprKind.NUMERIC || kind == ExprKind.ZERO_FIGURATIVE;
  }

  static boolean isNonNumeric(ExprKind kind) {
    return kind == ExprKind.ALPHANUMERIC
        || kind == ExprKind.ALPHABETIC
        || kind == ExprKind.STRING_LITERAL
        || kind == ExprKind.SPACE_FIGURATIVE
        || kind == ExprKind.ALPHANUMERIC_FIGURATIVE;
  }

  static boolean isAlphanumericForZero(ExprKind kind) {
    return kind == ExprKind.ALPHANUMERIC
        || kind == ExprKind.STRING_LITERAL
        || kind == ExprKind.ALPHANUMERIC_FIGURATIVE;
  }

  static String describeExprKind(ExprKind kind) {
    return switch (kind) {
      case NUMERIC -> "numeric";
      case INDEX_DATA -> "USAGE INDEX";
      case ALPHANUMERIC -> "alphanumeric";
      case ALPHABETIC -> "alphabetic";
      case STRING_LITERAL -> "string literal";
      case ZERO_FIGURATIVE -> "ZERO";
      case SPACE_FIGURATIVE -> "SPACE";
      case ALPHANUMERIC_FIGURATIVE -> "alphanumeric figurative";
      case OBJECT_REF -> "object reference";
      case NULL_FIGURATIVE -> "NULL";
      case UNKNOWN -> "unknown";
    };
  }

  static boolean isIntegerNumeric(ResolvedDataItem item) {
    return item.isNumeric() && !item.isFloatingPoint() && item.fractionalDigits() == 0;
  }

  static boolean isNumericRef(IdentifierRef ref, ResolvedDataItem item) {
    return item != null && !ref.hasRefMod() && item.isNumeric();
  }

  static boolean isIntegerNumericRef(IdentifierRef ref, ResolvedDataItem item) {
    return item != null && !ref.hasRefMod() && isIntegerNumeric(item);
  }

  static boolean isAlphanumericLikeRef(IdentifierRef ref, ResolvedDataItem item) {
    return item != null && (ref.hasRefMod() || item.isString() || item.isGroup());
  }

  static boolean isAlphabeticString(String value) {
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (!((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == ' ')) {
        return false;
      }
    }
    return true;
  }

  static String formatUsage(Usage usage) {
    return switch (usage) {
      case DISPLAY -> "DISPLAY";
      case COMP -> "COMP";
      case COMP_1 -> "COMP-1";
      case COMP_2 -> "COMP-2";
      case COMP_3 -> "COMP-3";
      case COMP_4 -> "COMP-4";
      case COMP_5 -> "COMP-5";
      case BINARY -> "BINARY";
      case PACKED_DECIMAL -> "PACKED-DECIMAL";
      case INDEX -> "INDEX";
      case OBJECT_REFERENCE -> "OBJECT REFERENCE";
    };
  }
}
