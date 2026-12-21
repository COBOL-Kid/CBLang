package dev.cblang.semantic;

import dev.cblang.ast.Expr;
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
import dev.cblang.ast.Statement;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.DiagnosticBag;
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

  boolean usesExceptionObject;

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
      String javaClassName;
      if (program.programId().isBlank()) {
        diagnostics.error(program.programIdSpan(), "PROGRAM-ID must not be blank");
        javaClassName = "CobolProgram";
      } else {
        javaClassName = NamingUtil.toPascalCaseClassName(program.programId());
      }
      String programFqcn =
          effectivePackage.isEmpty() ? javaClassName : effectivePackage + "." + javaClassName;

      Set<String> invalidSymbols = new HashSet<>();
      Set<String> invalidFiles = new HashSet<>();
      Set<String> usedJavaFieldNames = new HashSet<>();

      // Stage 0: Resolve REPOSITORY class entries via isolated ClasspathResolver.
      Map<String, ResolvedClass> resolvedClasses = new LinkedHashMap<>();
      Map<String, Class<?>> loadedClasses = new HashMap<>();
      Set<String> invalidRepositoryAliases = new HashSet<>();
      if (!program.repositoryEntries().isEmpty()) {
        ClasspathResolver resolver = resolverSupplier.get();
        for (RepositoryEntry entry : program.repositoryEntries()) {
          String aliasKey = NamingUtil.canonicalCobolKey(entry.alias());
          if (resolvedClasses.containsKey(aliasKey)
              || invalidRepositoryAliases.contains(aliasKey)) {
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
              continue;
            }
            String shadowReason =
                describeProgramIdShadowing(
                    cls, javaClassName, programFqcn, effectivePackage, resolver);
            if (shadowReason != null) {
              diagnostics.error(
                  entry.classNameSpan(),
                  "REPOSITORY class '" + entry.className() + "' " + shadowReason);
              invalidRepositoryAliases.add(aliasKey);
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
          }
        }
      }
      Set<String> reservedPackageRoots =
          DataDivisionValidator.collectReservedPackageRoots(
              effectivePackage, loadedClasses.values());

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
              fd.fileNameSpan(),
              "FD '" + fd.fileName() + "' has no matching SELECT in FILE-CONTROL");
          invalidFiles.add(e.getKey());
          DataDivisionValidator.recordItemNamesAsInvalid(fd.records(), invalidSymbols);
        }
      }

      // Stage 1b: Stack-based hierarchy construction, level validation, and USAGE inheritance.
      Set<String> rootSiblingKeys = new HashSet<>();
      List<BuildNode> roots =
          DataDivisionValidator.buildHierarchy(
              program.workingStorage(), false, rootSiblingKeys, invalidSymbols, diagnostics);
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
          DataDivisionValidator.collectBufferPromotionKeys(program, roots, fdGroups, fdsByKey);
      DataLayoutCalculator.LayoutResult layout =
          DataLayoutCalculator.compute(
              roots,
              fdGroups,
              usedJavaFieldNames,
              invalidSymbols,
              resolvedClasses,
              promotionKeys.refModTargetKeys(),
              promotionKeys.rawTransferTargets(),
              reservedPackageRoots,
              diagnostics);

      // Stage 3: Build hierarchical SymbolTable, validate VALUE/88s, ODOs, and FileTable.
      SymbolTable symbols =
          layout.allItems().isEmpty()
              ? SymbolTable.empty()
              : new SymbolTable(
                  layout.allItems(),
                  layout.rootItems(),
                  layout.recordBuffers(),
                  layout.conditionNames(),
                  layout.indexNames());

      DataDivisionValidator.validateIndexNameCollisions(layout, diagnostics);
      DataDivisionValidator.validateAllInitialValues(
          layout.allItems(), layout.fdBuffers(), diagnostics);
      DataDivisionValidator.validateAllConditionValues(layout.conditionNames(), diagnostics);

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
              programFqcn,
              effectivePackage);
      analyzer.dataValidator.resolveOdoDimensions(layout.allItems());
      analyzer.dataValidator.resolveOccursKeys(layout.allItems());
      FileTable fileTable =
          analyzer.dataValidator.buildFileTable(
              selectsByKey, fdsByKey, layout, usedJavaFieldNames, reservedPackageRoots);
      analyzer.files = fileTable;

      // Stage 4: Build procedure table (if paragraphs/sections exist) and analyze statements.
      if (!program.hasProcedures()) {
        analyzer.stmtAnalyzer.analyzeStatements(program.statements());
        ProcedureTable flatProcedures =
            analyzer.hasStopRun
                ? new ProcedureTable(List.of(), List.of(), ControlFlowMode.FLAT, true, false)
                : ProcedureTable.empty();
        return new AnalyzedProgram(
            program,
            javaClassName,
            symbols,
            analyzer.resolvedRefs,
            flatProcedures,
            analyzer.resolvedProcedures,
            fileTable,
            analyzer.correspondingPairs,
            analyzer.resolvedSearches,
            resolvedClasses,
            analyzer.resolvedInvokes,
            analyzer.usesExceptionObject,
            effectivePackage,
            analyzer.longRangeIntegerCalls,
            List.copyOf(analyzer.referencedInteropTypes));
      }

      ProcedureTable procedures = analyzer.buildAndAnalyzeProcedures(program, usedJavaFieldNames);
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
          List.copyOf(analyzer.referencedInteropTypes));
    } finally {
      if (dependencyOriginListener != null) {
        for (Path origin : lazyResolver.loadedDependencyPaths()) {
          dependencyOriginListener.accept(origin);
        }
      }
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
        cls, programSimpleClassName, programFqcn, effectivePackage, resolverSupplier.get());
  }

  public static String describeProgramIdShadowing(
      Class<?> cls, String programSimpleClassName, String programFqcn) {
    return describeProgramIdShadowing(cls, programSimpleClassName, programFqcn, "", null);
  }

  static String describeProgramIdShadowing(
      Class<?> cls,
      String programSimpleClassName,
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
        clsPkg, topLevel.getSimpleName(), programSimpleClassName, effectivePackage, resolver);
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
    return describePackageOrTopNameShadowing(clsPkg, topSimple, programSimpleClassName, "", null);
  }

  private static String describePackageOrTopNameShadowing(
      String clsPkg,
      String topSimpleName,
      String programSimpleClassName,
      String effectivePackage,
      ClasspathResolver resolver) {
    int pkgDot = clsPkg.indexOf('.');
    String pkgRoot = pkgDot >= 0 ? clsPkg.substring(0, pkgDot) : clsPkg;
    if (!pkgRoot.isEmpty()) {
      if (pkgRoot.equals(programSimpleClassName)) {
        return "package prefix '"
            + pkgRoot
            + "' is shadowed by generated program class '"
            + programSimpleClassName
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
    } else if (!topSimpleName.isEmpty()
        && (NamingUtil.isShadowedTypeName(topSimpleName)
            || isGeneratedFieldOrLocalName(topSimpleName))) {
      return "unnamed-package type '"
          + topSimpleName
          + "' is shadowed by "
          + (NamingUtil.isShadowedTypeName(topSimpleName) ? "imported type '" : "generated field '")
          + topSimpleName
          + "'";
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
