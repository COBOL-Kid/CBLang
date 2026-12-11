package dev.cblang.semantic;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.AlternateKeySpec;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OccursKey;
import dev.cblang.ast.OpenMode;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.Paragraph;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.ProcedureSection;
import dev.cblang.ast.Program;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RecordVaryingClause;
import dev.cblang.ast.RepositoryEntry;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.Usage;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.semantic.DataLayoutCalculator.BuildNode;
import dev.cblang.semantic.DataLayoutCalculator.FdBuildGroup;
import dev.cblang.semantic.DataLayoutCalculator.FdLayoutResult;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class SemanticAnalyzer {
  private static final int MAX_NUMERIC_PIC_DIGITS = 1_000;
  private static final int MAX_ALPHA_PIC_LENGTH = 1_000_000;

  private enum ExprKind {
    NUMERIC,
    ALPHANUMERIC,
    ALPHABETIC,
    STRING_LITERAL,
    ZERO_FIGURATIVE,
    SPACE_FIGURATIVE,
    OBJECT_REF,
    NULL_FIGURATIVE,
    UNKNOWN
  }

  private final SymbolTable symbols;
  private final Set<String> invalidSymbols;
  private final Set<String> invalidFiles;
  private final Map<String, ResolvedClass> resolvedClasses;
  private final Map<String, Class<?>> loadedClasses;
  private final Set<String> invalidRepositoryAliases;
  private final Supplier<ClasspathResolver> resolverSupplier;
  private final DiagnosticBag diagnostics;
  private FileTable files = FileTable.empty();
  private final Map<IdentifierRef, ResolvedRef> resolvedRefs = new IdentityHashMap<>();
  private final Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures =
      new IdentityHashMap<>();
  private final Map<Statement, List<AnalyzedProgram.CorrespondingPair>> correspondingPairs =
      new IdentityHashMap<>();
  private final Map<SearchStmt, AnalyzedProgram.ResolvedSearch> resolvedSearches =
      new IdentityHashMap<>();
  private final Map<InvokeStmt, ResolvedInvoke> resolvedInvokes = new IdentityHashMap<>();
  private final Map<String, ProcedureTable.ResolvedSection> sectionsByKey = new HashMap<>();
  private final Map<Integer, Map<String, ProcedureTable.ResolvedProcedure>> paragraphsBySection =
      new HashMap<>();
  private final Map<String, List<ProcedureTable.ResolvedProcedure>> allParagraphsByKey =
      new HashMap<>();

  private int inlinePerformDepth;
  private boolean inParagraph;
  private int currentSectionIndex = -1;
  private boolean hasGoTo;
  private boolean hasStopRun;
  private boolean hasExitSection;
  private boolean usesExceptionObject;

  private SemanticAnalyzer(
      SymbolTable symbols,
      Set<String> invalidSymbols,
      Set<String> invalidFiles,
      Map<String, ResolvedClass> resolvedClasses,
      Map<String, Class<?>> loadedClasses,
      Set<String> invalidRepositoryAliases,
      Supplier<ClasspathResolver> resolverSupplier,
      DiagnosticBag diagnostics) {
    this.symbols = symbols;
    this.invalidSymbols = invalidSymbols;
    this.invalidFiles = invalidFiles;
    this.resolvedClasses = resolvedClasses;
    this.loadedClasses = loadedClasses;
    this.invalidRepositoryAliases = invalidRepositoryAliases;
    this.resolverSupplier = resolverSupplier;
    this.diagnostics = diagnostics;
  }

  public static AnalyzedProgram analyze(Program program, DiagnosticBag diagnostics) {
    return analyze(program, diagnostics, List.of());
  }

  public static AnalyzedProgram analyze(
      Program program, DiagnosticBag diagnostics, List<Path> extraClasspath) {
    Objects.requireNonNull(program, "program");
    Objects.requireNonNull(diagnostics, "diagnostics");
    Objects.requireNonNull(extraClasspath, "extraClasspath");

    ClasspathResolver[] resolverHolder = new ClasspathResolver[1];
    Supplier<ClasspathResolver> resolverSupplier =
        () -> {
          if (resolverHolder[0] == null) {
            resolverHolder[0] = ClasspathResolver.create(extraClasspath);
          }
          return resolverHolder[0];
        };

    try {
      String javaClassName;
      if (program.programId().isBlank()) {
        diagnostics.error(program.programIdSpan(), "PROGRAM-ID must not be blank");
        javaClassName = "CobolProgram";
      } else {
        javaClassName = NamingUtil.toPascalCaseClassName(program.programId());
      }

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
        }
      }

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
          recordItemNamesAsInvalid(fd.records(), invalidSymbols);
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
          recordItemNamesAsInvalid(fd.records(), invalidSymbols);
        }
      }

      // Stage 1b: Stack-based hierarchy construction, level validation, and USAGE inheritance.
      Set<String> rootSiblingKeys = new HashSet<>();
      List<BuildNode> roots =
          buildHierarchy(
              program.workingStorage(), false, rootSiblingKeys, invalidSymbols, diagnostics);
      validateTreeNodes(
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
            buildHierarchy(fd.records(), true, rootSiblingKeys, invalidSymbols, diagnostics);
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
            fdRoot.valid = false;
            if (!fdRoot.ast.filler() && fdRoot.ast.name() != null) {
              invalidSymbols.add(NamingUtil.canonicalCobolKey(fdRoot.ast.name()));
            }
          }
        }
        validateTreeNodes(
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
      DataLayoutCalculator.LayoutResult layout =
          DataLayoutCalculator.compute(
              roots, fdGroups, usedJavaFieldNames, invalidSymbols, resolvedClasses, diagnostics);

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

      validateIndexNameCollisions(layout, diagnostics);
      validateAllInitialValues(layout.allItems(), layout.fdBuffers(), diagnostics);
      validateAllConditionValues(layout.conditionNames(), diagnostics);

      SemanticAnalyzer analyzer =
          new SemanticAnalyzer(
              symbols,
              invalidSymbols,
              invalidFiles,
              resolvedClasses,
              loadedClasses,
              invalidRepositoryAliases,
              resolverSupplier,
              diagnostics);
      analyzer.resolveOdoDimensions(layout.allItems());
      analyzer.resolveOccursKeys(layout.allItems());
      FileTable fileTable =
          analyzer.buildFileTable(selectsByKey, fdsByKey, layout, usedJavaFieldNames);
      analyzer.files = fileTable;

      // Stage 4: Build procedure table (if paragraphs/sections exist) and analyze statements.
      if (!program.hasProcedures()) {
        analyzer.analyzeStatements(program.statements());
        return new AnalyzedProgram(
            program,
            javaClassName,
            symbols,
            analyzer.resolvedRefs,
            ProcedureTable.empty(),
            analyzer.resolvedProcedures,
            fileTable,
            analyzer.correspondingPairs,
            analyzer.resolvedSearches,
            resolvedClasses,
            analyzer.resolvedInvokes,
            analyzer.usesExceptionObject);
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
          analyzer.usesExceptionObject);
    } finally {
      if (resolverHolder[0] != null) {
        resolverHolder[0].close();
      }
    }
  }

  private static void recordItemNamesAsInvalid(List<DataItem> items, Set<String> invalidSymbols) {
    for (DataItem item : items) {
      if (!item.filler() && item.name() != null) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
      }
    }
  }

  // -------------------------------------------------------------------------
  // Stage 1: Hierarchy building & data-item validation
  // -------------------------------------------------------------------------

  private static List<BuildNode> buildHierarchy(
      List<DataItem> items,
      boolean fileSection,
      Set<String> rootSiblingKeys,
      Set<String> invalidSymbols,
      DiagnosticBag diagnostics) {
    List<BuildNode> roots = new ArrayList<>();
    Deque<BuildNode> stack = new ArrayDeque<>();
    BuildNode lastDataNode = null;
    Map<BuildNode, Set<String>> childSiblingKeys = new IdentityHashMap<>();
    Map<BuildNode, Set<String>> condNameKeys = new IdentityHashMap<>();

    for (DataItem item : items) {
      int level = item.level();
      boolean validLevel = (level >= 1 && level <= 49) || level == 77 || level == 88;
      if (!validLevel) {
        diagnostics.error(
            item.span(),
            "Unsupported level number "
                + level
                + " for data item '"
                + item.displayName()
                + "': expected 01-49, 77, or 88");
        if (!item.filler() && item.name() != null) {
          invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
        }
        continue;
      }

      if (fileSection && level == 77) {
        diagnostics.error(
            item.span(),
            "Level 77 data item '" + item.displayName() + "' is not allowed in FILE SECTION");
        if (!item.filler() && item.name() != null) {
          invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
        }
        stack.clear();
        lastDataNode = null;
        continue;
      }

      if (level == 88) {
        if (lastDataNode == null) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '"
                  + item.displayName()
                  + "' requires a preceding data item");
          if (item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        if (item.filler() || item.name() == null) {
          diagnostics.error(item.span(), "Level 88 condition item requires a condition name");
          continue;
        }
        String condKey = NamingUtil.canonicalCobolKey(item.name());
        Set<String> siblingConds = condNameKeys.computeIfAbsent(lastDataNode, k -> new HashSet<>());
        if (!siblingConds.add(condKey)) {
          diagnostics.error(item.span(), "Duplicate condition name '" + item.name() + "'");
          continue;
        }
        boolean condOk = true;
        if (item.pic() != null) {
          diagnostics.error(
              item.pic().span(),
              "Level 88 condition name '" + item.name() + "' must not have a PIC clause");
          condOk = false;
        }
        if (item.usageExplicit()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a USAGE clause");
          condOk = false;
        }
        if (item.sign() != null) {
          diagnostics.error(
              item.sign().span(),
              "Level 88 condition name '" + item.name() + "' must not have a SIGN clause");
          condOk = false;
        }
        if (item.redefinesTarget() != null) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a REDEFINES clause");
          condOk = false;
        }
        if (item.occurs() != null) {
          diagnostics.error(
              item.occurs().span(),
              "Level 88 condition name '" + item.name() + "' must not have an OCCURS clause");
          condOk = false;
        }
        if (item.conditionValues().isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' requires at least one VALUE");
          condOk = false;
        }
        if (condOk) {
          lastDataNode.conditionItems.add(item);
        } else {
          invalidSymbols.add(condKey);
        }
        continue;
      }

      if (level == 1 || level == 77) {
        stack.clear();
        if (!item.filler() && item.name() != null) {
          String key = NamingUtil.canonicalCobolKey(item.name());
          if (!rootSiblingKeys.add(key)) {
            diagnostics.error(item.span(), "Duplicate data item '" + item.name() + "'");
            lastDataNode = null;
            continue;
          }
        }
        BuildNode node = new BuildNode(item, null);
        roots.add(node);
        stack.push(node);
        lastDataNode = node;
      } else {
        // Subordinate level 02-49
        if (stack.isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level "
                  + String.format("%02d", level)
                  + " data item '"
                  + item.displayName()
                  + "' must be subordinate to a level 01-48 item");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        if (stack.peek().ast.level() == 77) {
          diagnostics.error(
              item.span(),
              "Level 77 data item '"
                  + stack.peek().ast.displayName()
                  + "' cannot have subordinate item '"
                  + item.displayName()
                  + "'");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        while (!stack.isEmpty() && stack.peek().ast.level() >= level) {
          stack.pop();
        }
        if (stack.isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level "
                  + String.format("%02d", level)
                  + " data item '"
                  + item.displayName()
                  + "' must be subordinate to a level 01-48 item");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        BuildNode parent = stack.peek();
        if (!item.filler() && item.name() != null) {
          String key = NamingUtil.canonicalCobolKey(item.name());
          Set<String> siblings = childSiblingKeys.computeIfAbsent(parent, k -> new HashSet<>());
          if (!siblings.add(key)) {
            diagnostics.error(item.span(), "Duplicate data item '" + item.name() + "'");
            continue;
          }
        }
        BuildNode node = new BuildNode(item, parent);
        parent.children.add(node);
        stack.push(node);
        lastDataNode = node;
      }
    }
    return roots;
  }

  private static void validateTreeNodes(
      List<BuildNode> nodes,
      Usage inheritedUsage,
      boolean inFileSection,
      Map<String, ResolvedClass> resolvedClasses,
      Set<String> invalidRepositoryAliases,
      Set<String> invalidSymbols,
      DiagnosticBag diagnostics) {
    for (BuildNode node : nodes) {
      DataItem item = node.ast;
      Usage effective = item.usageExplicit() ? item.usage() : inheritedUsage;
      node.effectiveUsage = effective;

      if (item.occurs() != null && (item.level() == 1 || item.level() == 77)) {
        diagnostics.error(
            item.occurs().span(),
            "OCCURS clause is not allowed on level "
                + String.format("%02d", item.level())
                + " data item '"
                + item.displayName()
                + "'");
        markNodeInvalid(node, invalidSymbols);
        continue;
      }

      if (node.isGroup()) {
        boolean groupOk = true;
        if (effective == Usage.OBJECT_REFERENCE) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' cannot have USAGE OBJECT REFERENCE");
          groupOk = false;
        }
        if (item.pic() != null) {
          diagnostics.error(
              item.pic().span(),
              "Group item '" + item.displayName() + "' must not have a PIC clause");
          groupOk = false;
        }
        if (item.sign() != null) {
          diagnostics.error(
              item.sign().span(),
              "Group item '" + item.displayName() + "' must not have a SIGN clause");
          groupOk = false;
        }
        if (item.justifiedRight()) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' must not have a JUSTIFIED clause");
          groupOk = false;
        }
        if (item.blankWhenZero()) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' must not have a BLANK WHEN ZERO clause");
          groupOk = false;
        }
        if (!groupOk) {
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        validateTreeNodes(
            node.children,
            effective,
            inFileSection,
            resolvedClasses,
            invalidRepositoryAliases,
            invalidSymbols,
            diagnostics);
      } else {
        PicClause pic = item.pic();
        if (effective == Usage.OBJECT_REFERENCE) {
          if (inFileSection || node.parent != null) {
            diagnostics.error(
                item.span(),
                "USAGE OBJECT REFERENCE item '"
                    + item.displayName()
                    + "' must be a level 01 or 77 item in WORKING-STORAGE");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE OBJECT REFERENCE must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null
              || item.justifiedRight()
              || item.blankWhenZero()
              || item.occurs() != null
              || item.redefinesTarget() != null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE OBJECT REFERENCE cannot have SIGN, JUSTIFIED, BLANK WHEN ZERO,"
                    + " OCCURS, or REDEFINES");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.objectClassAlias() != null) {
            String aliasKey = NamingUtil.canonicalCobolKey(item.objectClassAlias());
            if (!resolvedClasses.containsKey(aliasKey)
                && !invalidRepositoryAliases.contains(aliasKey)) {
              diagnostics.error(
                  item.objectClassAliasSpan() != null ? item.objectClassAliasSpan() : item.span(),
                  "Unknown REPOSITORY class alias '"
                      + item.objectClassAlias()
                      + "' on USAGE OBJECT REFERENCE item '"
                      + item.displayName()
                      + "'");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (invalidRepositoryAliases.contains(aliasKey)) {
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
        } else if (effective == Usage.INDEX) {
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE INDEX must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null
              || item.justifiedRight()
              || item.blankWhenZero()
              || item.initialValue() != null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE INDEX cannot have SIGN, JUSTIFIED, BLANK WHEN ZERO, or VALUE");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
        } else if (effective == Usage.COMP_1 || effective == Usage.COMP_2) {
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + formatUsage(effective)
                    + " must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null || item.justifiedRight() || item.blankWhenZero()) {
            diagnostics.error(
                item.span(),
                "SIGN, JUSTIFIED, and BLANK WHEN ZERO are not allowed on floating-point item '"
                    + item.displayName()
                    + "'");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
        } else {
          if (pic == null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + formatUsage(effective)
                    + " requires a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (effective != Usage.DISPLAY && pic.category() != DataCategory.NUMERIC) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + formatUsage(effective)
                    + " requires a numeric PIC clause, found PIC "
                    + pic.raw());
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (effective == Usage.COMP_5 && pic.storageDigits() > 18) {
            diagnostics.error(
                pic.span(),
                "COMP-5 data item '" + item.displayName() + "' cannot exceed 18 digits");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.justifiedRight()) {
            if (effective != Usage.DISPLAY
                || (pic.category() != DataCategory.ALPHANUMERIC
                    && pic.category() != DataCategory.ALPHABETIC)) {
              diagnostics.error(
                  item.span(),
                  "JUSTIFIED RIGHT on '"
                      + item.displayName()
                      + "' is only allowed on elementary alphabetic or alphanumeric items");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
          if (item.blankWhenZero()) {
            if (effective != Usage.DISPLAY
                || (pic.category() != DataCategory.NUMERIC
                    && pic.category() != DataCategory.NUMERIC_EDITED)) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' is only allowed on numeric or numeric-edited USAGE DISPLAY items");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (pic.normalizedMask() != null && pic.normalizedMask().indexOf('*') >= 0) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' cannot be combined with '*' check protection");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
          if (pic.category() == DataCategory.NUMERIC
              && pic.totalDigits() > MAX_NUMERIC_PIC_DIGITS) {
            diagnostics.error(
                pic.span(),
                "Numeric PIC '"
                    + pic.raw()
                    + "' exceeds maximum supported digits ("
                    + MAX_NUMERIC_PIC_DIGITS
                    + ")");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (pic.category() != DataCategory.NUMERIC && pic.length() > MAX_ALPHA_PIC_LENGTH) {
            diagnostics.error(
                pic.span(),
                "Alphanumeric/alphabetic PIC '"
                    + pic.raw()
                    + "' exceeds maximum supported length ("
                    + MAX_ALPHA_PIC_LENGTH
                    + ")");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null) {
            if (effective != Usage.DISPLAY
                || pic.category() != DataCategory.NUMERIC
                || !pic.signed()) {
              diagnostics.error(
                  item.sign().span(),
                  "SIGN clause on '"
                      + item.displayName()
                      + "' requires a signed numeric USAGE DISPLAY item");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
        }
      }
    }
  }

  private static void markNodeInvalid(BuildNode node, Set<String> invalidSymbols) {
    node.valid = false;
    if (!node.ast.filler() && node.ast.name() != null) {
      invalidSymbols.add(NamingUtil.canonicalCobolKey(node.ast.name()));
    }
    for (DataItem cond : node.conditionItems) {
      if (cond.name() != null) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(cond.name()));
      }
    }
    for (BuildNode child : node.children) {
      markNodeInvalid(child, invalidSymbols);
    }
  }

  private static void validateIndexNameCollisions(
      DataLayoutCalculator.LayoutResult layout, DiagnosticBag diagnostics) {
    Set<String> dataAndCondKeys = new HashSet<>();
    for (ResolvedDataItem item : layout.allItems()) {
      if (!item.isFiller()) {
        dataAndCondKeys.add(NamingUtil.canonicalCobolKey(item.ast().name()));
      }
    }
    for (ResolvedConditionName cond : layout.conditionNames()) {
      dataAndCondKeys.add(NamingUtil.canonicalCobolKey(cond.cobolName()));
    }
    for (ResolvedIndexName idx : layout.indexNames()) {
      String key = NamingUtil.canonicalCobolKey(idx.cobolName());
      if (dataAndCondKeys.contains(key)) {
        diagnostics.error(
            idx.span(),
            "Index name '"
                + idx.cobolName()
                + "' conflicts with an existing data or condition name");
      }
    }
  }

  private static void validateAllInitialValues(
      List<ResolvedDataItem> items, Set<RecordBuffer> fdBuffers, DiagnosticBag diagnostics) {
    for (ResolvedDataItem item : items) {
      Literal init = item.ast().initialValue();
      if (init == null) {
        continue;
      }
      if (isFileSectionItem(item, fdBuffers)) {
        diagnostics.error(
            init.span(),
            "VALUE clause is not allowed on FILE SECTION data item '"
                + item.cobolName()
                + "' (only allowed on level 88 condition names)");
        continue;
      }
      if (isInsideRedefines(item)) {
        diagnostics.error(
            init.span(),
            "VALUE clause is not allowed on REDEFINES item or subordinate '"
                + item.cobolName()
                + "'");
        continue;
      }
      if (item.isGroup()) {
        if (hasSubordinateValueOrOccursOrRedefines(item)) {
          diagnostics.error(
              init.span(),
              "Group item '"
                  + item.cobolName()
                  + "' with VALUE clause cannot contain subordinate VALUE, OCCURS, or REDEFINES");
          continue;
        }
      }
      validateInitialValue(item, init, diagnostics);
    }
  }

  private static boolean isFileSectionItem(ResolvedDataItem item, Set<RecordBuffer> fdBuffers) {
    return item.recordBuffer() != null && fdBuffers.contains(item.recordBuffer());
  }

  private static boolean isValidFileStatusItem(ResolvedDataItem item) {
    if (item.isAlphanumeric() && item.length() == 2) {
      return true;
    }
    return item.isNumeric()
        && !item.isGroup()
        && item.effectiveUsage() == Usage.DISPLAY
        && !item.signed()
        && item.integerDigits() == 2
        && item.fractionalDigits() == 0;
  }

  private FileTable buildFileTable(
      Map<String, FileControlEntry> selectsByKey,
      Map<String, FileDescription> fdsByKey,
      DataLayoutCalculator.LayoutResult layout,
      Set<String> usedJavaFieldNames) {
    if (selectsByKey.isEmpty()) {
      return FileTable.empty();
    }
    List<ResolvedFile> resolvedFiles = new ArrayList<>();
    for (Map.Entry<String, FileControlEntry> e : selectsByKey.entrySet()) {
      String key = e.getKey();
      FileControlEntry select = e.getValue();
      FdLayoutResult fdLayout = layout.fdLayouts().get(key);
      if (fdLayout == null) {
        invalidFiles.add(key);
        continue;
      }
      FileDescription fd = fdsByKey.get(key);

      ResolvedAssign assign;
      if (select.assignIsLiteral()) {
        if (select.assignTarget().isBlank()) {
          diagnostics.error(select.assignSpan(), "ASSIGN TO path literal must not be blank");
          invalidFiles.add(key);
          continue;
        }
        assign = new ResolvedAssign.LiteralPath(select.assignTarget());
      } else {
        SymbolTable.ResolutionResult res = symbols.resolve(select.assignTarget(), List.of());
        switch (res) {
          case SymbolTable.ResolutionResult.NotFound ignored ->
              assign = new ResolvedAssign.DdName(select.assignTarget());
          case SymbolTable.ResolutionResult.Ambiguous ignored -> {
            diagnostics.error(
                select.assignSpan(),
                "Ambiguous ASSIGN TO data item '" + select.assignTarget() + "'");
            invalidFiles.add(key);
            continue;
          }
          case SymbolTable.ResolutionResult.Found(ResolvedRef found) -> {
            if (found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (isFileSectionItem(item, layout.fdBuffers())) {
                diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '"
                        + item.cobolName()
                        + "' must be defined in WORKING-STORAGE SECTION, not FILE SECTION");
                invalidFiles.add(key);
                continue;
              }
              if (!item.isString()) {
                diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '"
                        + item.cobolName()
                        + "' must be an alphanumeric or group item");
                invalidFiles.add(key);
                continue;
              }
              if (!item.dimensions().isEmpty()) {
                diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '" + item.cobolName() + "' cannot be an OCCURS item");
                invalidFiles.add(key);
                continue;
              }
              assign = new ResolvedAssign.DynamicItem(item);
            } else {
              diagnostics.error(
                  select.assignSpan(),
                  "ASSIGN TO '"
                      + select.assignTarget()
                      + "' cannot reference a condition name or index name");
              invalidFiles.add(key);
              continue;
            }
          }
        }
      }

      // Access mode vs organization validation.
      FileOrganization org = select.organization();
      FileAccessMode accessMode = select.accessMode();
      if ((org == FileOrganization.SEQUENTIAL || org == FileOrganization.LINE_SEQUENTIAL)
          && accessMode != FileAccessMode.SEQUENTIAL) {
        diagnostics.error(
            select.span(),
            "ACCESS MODE "
                + accessMode.name()
                + " is not valid for "
                + org.name().replace('_', ' ')
                + " file '"
                + select.fileName()
                + "'; only SEQUENTIAL is allowed");
      }

      // FILE STATUS validation.
      ResolvedDataItem statusItem = null;
      if (select.fileStatus() != null) {
        IdentifierRef statusRef = select.fileStatus();
        if (statusRef.isSubscripted() || statusRef.refMod() != null) {
          diagnostics.error(
              statusRef.span(),
              "FILE STATUS item '"
                  + statusRef.name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundStatus = resolveRefInternal(statusRef, false);
          if (foundStatus instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (isFileSectionItem(item, layout.fdBuffers())) {
              diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '"
                      + item.cobolName()
                      + "' must be defined in WORKING-STORAGE SECTION, not FILE SECTION");
            } else if (!item.dimensions().isEmpty()) {
              diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '" + item.cobolName() + "' cannot be an OCCURS item");
            } else if (!isValidFileStatusItem(item)) {
              diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '"
                      + item.cobolName()
                      + "' must be a 2-character alphanumeric (PIC X(2)) or 2-digit unsigned"
                      + " DISPLAY numeric (PIC 9(2)) item");
            } else {
              statusItem = item;
            }
          } else if (foundStatus != null) {
            diagnostics.error(
                statusRef.span(),
                "FILE STATUS item '"
                    + statusRef.name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }

      // RELATIVE KEY validation.
      ResolvedDataItem relativeKeyItem = null;
      if (select.relativeKey() != null) {
        IdentifierRef relRef = select.relativeKey();
        if (org != FileOrganization.RELATIVE) {
          diagnostics.error(
              relRef.span(),
              "RELATIVE KEY clause is only valid for ORGANIZATION IS RELATIVE files");
        } else if (relRef.isSubscripted() || relRef.refMod() != null) {
          diagnostics.error(
              relRef.span(),
              "RELATIVE KEY item '"
                  + relRef.name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundRel = resolveRefInternal(relRef, false);
          if (foundRel instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (isFileSectionItem(item, layout.fdBuffers())) {
              diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '"
                      + item.cobolName()
                      + "' must be defined in WORKING-STORAGE SECTION, not FILE SECTION");
            } else if (!item.dimensions().isEmpty()) {
              diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '" + item.cobolName() + "' cannot be an OCCURS item");
            } else if (!item.isNumeric()
                || item.isFloatingPoint()
                || item.fractionalDigits() != 0
                || item.signed()) {
              diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '"
                      + item.cobolName()
                      + "' must be an unsigned integer numeric item");
            } else {
              relativeKeyItem = item;
            }
          } else if (foundRel != null) {
            diagnostics.error(
                relRef.span(),
                "RELATIVE KEY item '"
                    + relRef.name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      } else if (org == FileOrganization.RELATIVE
          && (accessMode == FileAccessMode.RANDOM || accessMode == FileAccessMode.DYNAMIC)) {
        diagnostics.error(
            select.span(),
            "RELATIVE KEY clause is required for ORGANIZATION IS RELATIVE file '"
                + select.fileName()
                + "' with ACCESS MODE "
                + accessMode.name());
      }

      // RECORD KEY validation.
      ResolvedFile.ResolvedFileKey primaryKey = null;
      Set<String> seenKeyNames = new HashSet<>();
      if (select.recordKey() != null) {
        IdentifierRef recKeyRef = select.recordKey();
        if (org != FileOrganization.INDEXED) {
          diagnostics.error(
              recKeyRef.span(),
              "RECORD KEY clause is only valid for ORGANIZATION IS INDEXED files");
        } else {
          primaryKey =
              validateIndexedKey(
                  recKeyRef, "RECORD KEY", false, fdLayout.buffer(), select.fileName());
          if (primaryKey != null) {
            seenKeyNames.add(primaryKey.canonicalName());
          }
        }
      } else if (org == FileOrganization.INDEXED) {
        diagnostics.error(
            select.span(),
            "RECORD KEY clause is required for ORGANIZATION IS INDEXED file '"
                + select.fileName()
                + "'");
      }

      // ALTERNATE RECORD KEY validation.
      List<ResolvedFile.ResolvedFileKey> alternateKeys = new ArrayList<>();
      for (AlternateKeySpec altSpec : select.alternateKeys()) {
        if (org != FileOrganization.INDEXED) {
          diagnostics.error(
              altSpec.span(),
              "ALTERNATE RECORD KEY clause is only valid for ORGANIZATION IS INDEXED files");
          continue;
        }
        ResolvedFile.ResolvedFileKey resolvedAlt =
            validateIndexedKey(
                altSpec.keyRef(),
                "ALTERNATE RECORD KEY",
                altSpec.withDuplicates(),
                fdLayout.buffer(),
                select.fileName());
        if (resolvedAlt != null) {
          if (!seenKeyNames.add(resolvedAlt.canonicalName())) {
            diagnostics.error(
                altSpec.span(),
                "Duplicate key '"
                    + resolvedAlt.item().cobolName()
                    + "' in SELECT for file '"
                    + select.fileName()
                    + "'");
          } else {
            alternateKeys.add(resolvedAlt);
          }
        }
      }

      // RECORD IS VARYING validation.
      int minRecordLength = 0;
      int maxRecordLength = 0;
      ResolvedDataItem varyingDependingOn = null;
      if (fd != null && fd.recordVarying() != null) {
        RecordVaryingClause varying = fd.recordVarying();
        if (org != FileOrganization.SEQUENTIAL) {
          diagnostics.error(
              varying.span(),
              "RECORD IS VARYING is only supported for ORGANIZATION IS SEQUENTIAL files");
        } else {
          int recordLen = fdLayout.buffer().byteLength();
          int min01Len = recordLen;
          for (ResolvedDataItem rec : fdLayout.records()) {
            min01Len = Math.min(min01Len, rec.byteLength());
          }
          int maxLen = varying.maxLength() != null ? varying.maxLength() : recordLen;
          int minLen =
              varying.minLength() != null ? varying.minLength() : Math.min(min01Len, maxLen);
          if (minLen < 0 || maxLen <= 0 || minLen > maxLen || maxLen > recordLen) {
            diagnostics.error(
                varying.span(),
                "Invalid RECORD IS VARYING bounds (min="
                    + minLen
                    + ", max="
                    + maxLen
                    + ") for FD '"
                    + select.fileName()
                    + "' with record length "
                    + recordLen);
          } else {
            minRecordLength = minLen;
            maxRecordLength = maxLen;
          }
          if (varying.dependingOn() != null) {
            IdentifierRef depRef = varying.dependingOn();
            if (depRef.isSubscripted() || depRef.refMod() != null) {
              diagnostics.error(
                  depRef.span(),
                  "RECORD VARYING DEPENDING ON item '"
                      + depRef.name()
                      + "' cannot be subscripted or reference-modified");
            } else {
              ResolvedRef foundDep = resolveRefInternal(depRef, false);
              if (foundDep instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
                if (isFileSectionItem(item, layout.fdBuffers())) {
                  diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' must be defined in WORKING-STORAGE SECTION, not FILE SECTION");
                } else if (!item.dimensions().isEmpty()) {
                  diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' cannot be an OCCURS item");
                } else if (!item.isNumeric()
                    || item.isFloatingPoint()
                    || item.fractionalDigits() != 0) {
                  diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' must be an integer numeric item");
                } else {
                  varyingDependingOn = item;
                }
              } else if (foundDep != null) {
                diagnostics.error(
                    depRef.span(),
                    "RECORD VARYING DEPENDING ON item '"
                        + depRef.name()
                        + "' must be a data item, not a condition or index name");
              }
            }
          }
        }
      }

      String javaFieldName = "_cblFile" + resolvedFiles.size();
      usedJavaFieldNames.add(javaFieldName);
      resolvedFiles.add(
          new ResolvedFile(
              select.fileName(),
              javaFieldName,
              org,
              accessMode,
              select.optional(),
              assign,
              fdLayout.buffer(),
              fdLayout.records(),
              statusItem,
              relativeKeyItem,
              primaryKey,
              alternateKeys,
              minRecordLength,
              maxRecordLength,
              varyingDependingOn,
              select.span()));
    }
    return resolvedFiles.isEmpty() ? FileTable.empty() : new FileTable(resolvedFiles);
  }

  private ResolvedFile.ResolvedFileKey validateIndexedKey(
      IdentifierRef keyRef,
      String clauseName,
      boolean withDuplicates,
      RecordBuffer fdBuffer,
      String fileName) {
    if (keyRef.isSubscripted() || keyRef.refMod() != null) {
      diagnostics.error(
          keyRef.span(),
          clauseName + " item '" + keyRef.name() + "' cannot be subscripted or reference-modified");
      return null;
    }
    ResolvedRef found = resolveRefInternal(keyRef, false);
    if (!(found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item))) {
      if (found != null) {
        diagnostics.error(
            keyRef.span(),
            clauseName
                + " item '"
                + keyRef.name()
                + "' must be a data item, not a condition or index name");
      }
      return null;
    }
    if (item.recordBuffer() != fdBuffer) {
      diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' must be defined within FD '"
              + fileName
              + "'");
      return null;
    }
    if (!item.dimensions().isEmpty()) {
      diagnostics.error(
          keyRef.span(), clauseName + " item '" + item.cobolName() + "' cannot be an OCCURS item");
      return null;
    }
    if (item.isObjectRef() || item.isUsageIndex()) {
      diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' cannot be USAGE OBJECT REFERENCE or USAGE INDEX");
      return null;
    }
    if (item.byteLength() <= 0 || item.byteOffset() + item.byteLength() > fdBuffer.byteLength()) {
      diagnostics.error(
          keyRef.span(), clauseName + " item '" + item.cobolName() + "' exceeds FD record bounds");
      return null;
    }
    return new ResolvedFile.ResolvedFileKey(
        item,
        NamingUtil.canonicalCobolKey(item.cobolName()),
        item.byteOffset(),
        item.byteLength(),
        withDuplicates);
  }

  private static boolean isInsideRedefines(ResolvedDataItem item) {
    ResolvedDataItem curr = item;
    while (curr != null) {
      if (curr.isRedefines()) {
        return true;
      }
      curr = curr.parent();
    }
    return false;
  }

  private static boolean hasSubordinateValueOrOccursOrRedefines(ResolvedDataItem group) {
    for (ResolvedDataItem child : group.children()) {
      if (child.ast().initialValue() != null
          || child.ast().occurs() != null
          || child.isRedefines()
          || hasSubordinateValueOrOccursOrRedefines(child)) {
        return true;
      }
    }
    return false;
  }

  private static void validateAllConditionValues(
      List<ResolvedConditionName> conditionNames, DiagnosticBag diagnostics) {
    for (ResolvedConditionName cond : conditionNames) {
      for (ConditionValue cv : cond.values()) {
        validateInitialValue(cond.parent(), cv.low(), diagnostics);
        if (cv.isRange()) {
          validateInitialValue(cond.parent(), cv.high(), diagnostics);
        }
      }
    }
  }

  private void resolveOdoDimensions(List<ResolvedDataItem> allItems) {
    for (ResolvedDataItem item : allItems) {
      if (item.ast().occurs() == null || !item.ast().occurs().isVariable()) {
        continue;
      }
      OccursDimension dim = item.dimensions().getLast();
      IdentifierRef depRef = dim.dependingOnRef();
      if (depRef.isSubscripted()) {
        diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '" + depRef.name() + "' cannot be subscripted");
        continue;
      }
      ResolvedRef resolved = resolveRefInternal(depRef, false);
      if (resolved == null) {
        continue;
      }
      if (!(resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem depItem))) {
        diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '" + depRef.name() + "' must be a data item");
        continue;
      }
      if (!depItem.isNumeric() || depItem.isFloatingPoint() || depItem.fractionalDigits() != 0) {
        diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' must be an integer numeric data item");
        continue;
      }
      if (!depItem.dimensions().isEmpty()) {
        diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' cannot be subordinate to an OCCURS clause");
        continue;
      }
      if (isAncestorOrSelf(item, depItem)) {
        diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' cannot be subordinate to the OCCURS item '"
                + item.cobolName()
                + "'");
        continue;
      }
      dim.setDependingOnItem(depItem);
    }
  }

  private void resolveOccursKeys(List<ResolvedDataItem> allItems) {
    for (ResolvedDataItem item : allItems) {
      if (item.ast().occurs() == null || item.ast().occurs().keys().isEmpty()) {
        continue;
      }
      OccursDimension dim = item.dimensions().getLast();
      List<OccursDimension.ResolvedOccursKey> resolvedKeys = new ArrayList<>();
      for (OccursKey keySpec : item.ast().occurs().keys()) {
        for (String keyName : keySpec.keyNames()) {
          ResolvedDataItem found = findOccursKeyItem(item, keyName);
          if (found == null) {
            diagnostics.error(
                keySpec.span(),
                "OCCURS KEY '"
                    + keyName
                    + "' must be the table item '"
                    + item.cobolName()
                    + "' or a subordinate item");
            continue;
          }
          resolvedKeys.add(new OccursDimension.ResolvedOccursKey(keySpec.ascending(), found));
        }
      }
      dim.setKeys(resolvedKeys);
    }
  }

  private static ResolvedDataItem findOccursKeyItem(ResolvedDataItem tableItem, String keyName) {
    String key = NamingUtil.canonicalCobolKey(keyName);
    if (!tableItem.isFiller()
        && tableItem.ast().name() != null
        && NamingUtil.canonicalCobolKey(tableItem.ast().name()).equals(key)) {
      return tableItem;
    }
    return findSubordinateByKey(tableItem, key);
  }

  private static ResolvedDataItem findSubordinateByKey(ResolvedDataItem parent, String key) {
    for (ResolvedDataItem child : parent.children()) {
      if (!child.isFiller()
          && child.ast().name() != null
          && NamingUtil.canonicalCobolKey(child.ast().name()).equals(key)) {
        return child;
      }
      if (child.isGroup()) {
        ResolvedDataItem nested = findSubordinateByKey(child, key);
        if (nested != null) {
          return nested;
        }
      }
    }
    return null;
  }

  private static boolean isAncestorOrSelf(ResolvedDataItem ancestor, ResolvedDataItem node) {
    ResolvedDataItem curr = node;
    while (curr != null) {
      if (curr == ancestor) {
        return true;
      }
      curr = curr.parent();
    }
    return false;
  }

  private static void validateInitialValue(
      ResolvedDataItem resolved, Literal initialValue, DiagnosticBag diagnostics) {
    if (resolved.isUsageIndex()) {
      diagnostics.error(
          initialValue.span(),
          "USAGE INDEX item '" + resolved.cobolName() + "' cannot have a VALUE clause");
      return;
    }
    if (resolved.isObjectRef()) {
      if (!(initialValue instanceof FigurativeLiteral fig) || fig.kind() != FigurativeKind.NULL) {
        diagnostics.error(
            initialValue.span(),
            "USAGE OBJECT REFERENCE item '"
                + resolved.cobolName()
                + "' can only be initialized with VALUE NULL");
      }
      return;
    }
    if (resolved.isNumeric()) {
      switch (initialValue) {
        case NumericLiteral num -> {
          if (!resolved.signed() && num.isNegative()) {
            diagnostics.error(
                num.span(),
                "Unsigned numeric data item '"
                    + resolved.cobolName()
                    + "' cannot have negative VALUE "
                    + num.raw());
          }
        }
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize numeric data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case StringLiteral str ->
            diagnostics.error(
                str.span(),
                "String literal cannot initialize numeric data item '"
                    + resolved.cobolName()
                    + "'");
      }
    } else if (resolved.isNumericEdited()) {
      switch (initialValue) {
        case StringLiteral ignored -> {}
        case NumericLiteral ignored -> {}
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE && fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize numeric-edited data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
      }
    } else if (resolved.isAlphanumeric() || resolved.isAlphanumericEdited()) {
      switch (initialValue) {
        case StringLiteral str -> {}
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.NULL) {
            diagnostics.error(
                fig.span(),
                "Figurative constant NULL cannot initialize alphanumeric data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            diagnostics.error(
                num.span(),
                "Numeric literal cannot initialize alphanumeric data item '"
                    + resolved.cobolName()
                    + "'");
      }
    } else {
      switch (initialValue) {
        case StringLiteral str -> {
          if (!isAlphabeticString(str.value())) {
            diagnostics.error(
                str.span(),
                "Alphabetic data item '"
                    + resolved.cobolName()
                    + "' VALUE must contain only ASCII letters and spaces");
          }
        }
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE
              && !(fig.kind() == FigurativeKind.ALL && isAlphabeticString(fig.allLiteral()))) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize alphabetic data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            diagnostics.error(
                num.span(),
                "Numeric literal cannot initialize alphabetic data item '"
                    + resolved.cobolName()
                    + "'");
      }
    }
  }

  // -------------------------------------------------------------------------
  // Stage 4: Statement, condition, and expression analysis
  // -------------------------------------------------------------------------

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
              units.size(),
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
      analyzeStatements(unit.statements());
    }

    ControlFlowMode mode = hasGoTo ? ControlFlowMode.DISPATCHER : ControlFlowMode.STRUCTURED;
    return new ProcedureTable(units, resolvedSections, mode, hasStopRun, hasExitSection);
  }

  private void analyzeStatements(List<Statement> statements) {
    for (Statement stmt : statements) {
      analyzeStatement(stmt);
    }
  }

  private void analyzeStatement(Statement stmt) {
    switch (stmt) {
      case DisplayStmt displayStmt -> analyzeDisplay(displayStmt);
      case MoveStmt moveStmt -> analyzeMove(moveStmt);
      case AddStmt addStmt -> analyzeAdd(addStmt);
      case SubtractStmt subtractStmt -> analyzeSubtract(subtractStmt);
      case MultiplyStmt multiplyStmt -> analyzeMultiply(multiplyStmt);
      case DivideStmt divideStmt -> analyzeDivide(divideStmt);
      case ComputeStmt computeStmt -> analyzeCompute(computeStmt);
      case IfStmt ifStmt -> analyzeIf(ifStmt);
      case StopRunStmt stopRunStmt -> {
        hasStopRun = true;
        if (stopRunStmt.returning() != null) {
          validateNumericOperand(
              stopRunStmt.returning(),
              stopRunStmt.goback() ? "GOBACK RETURNING" : "STOP RUN RETURNING");
        }
      }
      case ContinueStmt ignored -> {}
      case AcceptStmt acceptStmt -> analyzeAccept(acceptStmt);
      case SetStmt setStmt -> analyzeSet(setStmt);
      case InitializeStmt initStmt -> analyzeInitialize(initStmt);
      case PerformStmt performStmt -> analyzePerform(performStmt);
      case GoToStmt goToStmt -> analyzeGoTo(goToStmt);
      case ExitStmt exitStmt -> analyzeExit(exitStmt);
      case EvaluateStmt evaluateStmt -> analyzeEvaluate(evaluateStmt);
      case OpenStmt openStmt -> analyzeOpen(openStmt);
      case CloseStmt closeStmt -> analyzeClose(closeStmt);
      case ReadStmt readStmt -> analyzeRead(readStmt);
      case WriteStmt writeStmt -> analyzeWrite(writeStmt);
      case RewriteStmt rewriteStmt -> analyzeRewrite(rewriteStmt);
      case StartStmt startStmt -> analyzeStart(startStmt);
      case DeleteStmt deleteStmt -> analyzeDelete(deleteStmt);
      case StringStmt stringStmt -> analyzeString(stringStmt);
      case UnstringStmt unstringStmt -> analyzeUnstring(unstringStmt);
      case InspectStmt inspectStmt -> analyzeInspect(inspectStmt);
      case SearchStmt searchStmt -> analyzeSearch(searchStmt);
      case InvokeStmt invokeStmt -> analyzeInvoke(invokeStmt);
    }
  }

  private Class<?> resolveObjectRefClass(ResolvedDataItem item) {
    if (item == null || !item.isObjectRef()) {
      return null;
    }
    if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
      return Throwable.class;
    }
    String alias = item.ast().objectClassAlias();
    if (alias == null) {
      return Object.class;
    }
    return loadedClasses.get(NamingUtil.canonicalCobolKey(alias));
  }

  private void analyzeInvoke(InvokeStmt stmt) {
    IdentifierRef targetRef = stmt.target();
    boolean isClassAliasTarget = false;
    Class<?> ownerClass = null;
    boolean targetValid = true;

    if (targetRef.qualifiers().isEmpty()
        && targetRef.subscripts().isEmpty()
        && !targetRef.hasRefMod()) {
      String key = NamingUtil.canonicalCobolKey(targetRef.name());
      if (loadedClasses.containsKey(key)) {
        isClassAliasTarget = true;
        ownerClass = loadedClasses.get(key);
      } else if (invalidRepositoryAliases.contains(key)) {
        isClassAliasTarget = true;
        targetValid = false;
      }
    }

    if (!isClassAliasTarget) {
      ResolvedDataItem targetItem = resolveDataItemRead(targetRef, "INVOKE");
      if (targetItem == null) {
        targetValid = false;
      } else if (!targetItem.isObjectRef()) {
        diagnostics.error(
            targetRef.span(),
            "INVOKE target '"
                + targetItem.cobolName()
                + "' must be a REPOSITORY class alias or USAGE OBJECT REFERENCE item");
        targetValid = false;
      } else {
        ownerClass = resolveObjectRefClass(targetItem);
        if (ownerClass == null) {
          targetValid = false;
        }
      }
    }

    boolean isConstructor = stmt.methodName().equals("NEW");
    if (isConstructor && !isClassAliasTarget && targetValid) {
      diagnostics.error(
          stmt.methodNameSpan(),
          "Constructor \"NEW\" must be invoked on a REPOSITORY class alias, not an object"
              + " instance");
      targetValid = false;
    }

    // Analyze USING arguments
    List<ClasspathResolver.CobolArg> cobolArgs = new ArrayList<>(stmt.arguments().size());
    List<ResolvedDataItem> argDataItems = new ArrayList<>(stmt.arguments().size());
    boolean argsValid = true;
    for (InvokeStmt.UsingArg usingArg : stmt.arguments()) {
      Operand op = usingArg.operand();
      ResolvedDataItem argItem = null;
      if (usingArg.mode() == InvokeStmt.PassingMode.BY_REFERENCE) {
        if (!(op instanceof IdentifierRef ref)) {
          diagnostics.error(
              op.span(), "INVOKE USING BY REFERENCE argument must be a mutable data item");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        if (ref.hasRefMod()) {
          diagnostics.error(
              ref.span(), "INVOKE USING BY REFERENCE argument cannot use reference modification");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        argItem = resolveDataItemWrite(ref, "INVOKE USING BY REFERENCE");
        if (argItem == null) {
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        if (argItem == SymbolTable.EXCEPTION_OBJECT_ITEM) {
          diagnostics.error(
              ref.span(), "Special register EXCEPTION-OBJECT cannot be passed BY REFERENCE");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        cobolArgs.add(classifyDataItemArg(argItem));
        argDataItems.add(argItem);
      } else {
        ClasspathResolver.CobolArg classified = classifyOperandArg(op);
        if (classified == null) {
          argsValid = false;
        }
        if (op instanceof IdentifierRef ref
            && !ref.hasRefMod()
            && resolvedRefs.get(ref) instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          argItem = item;
        }
        cobolArgs.add(classified);
        argDataItems.add(argItem);
      }
    }

    // Resolve RETURNING target (always analyze ref even if call fails)
    ResolvedDataItem returningItem = null;
    boolean returningValid = true;
    if (stmt.returningTarget() != null) {
      if (stmt.returningTarget().hasRefMod()) {
        diagnostics.error(
            stmt.returningTarget().span(),
            "INVOKE RETURNING target cannot use reference modification");
        returningValid = false;
      } else {
        returningItem = resolveDataItemWrite(stmt.returningTarget(), "INVOKE RETURNING");
        if (returningItem == null) {
          returningValid = false;
        } else if (returningItem == SymbolTable.EXCEPTION_OBJECT_ITEM) {
          diagnostics.error(
              stmt.returningTarget().span(), "Special register EXCEPTION-OBJECT is read-only");
          returningValid = false;
        }
      }
    }

    if (targetValid && argsValid && ownerClass != null && !stmt.methodName().isBlank()) {
      ClasspathResolver resolver = resolverSupplier.get();
      ClasspathResolver.ResolveResult res =
          isConstructor
              ? resolver.resolveConstructor(ownerClass, cobolArgs)
              : resolver.resolveMethod(
                  ownerClass, stmt.methodName(), isClassAliasTarget, cobolArgs);
      switch (res) {
        case ClasspathResolver.ResolveResult.NotFound(String reason) ->
            diagnostics.error(stmt.methodNameSpan(), reason);
        case ClasspathResolver.ResolveResult.Ambiguous(List<String> sigs) ->
            diagnostics.error(
                stmt.methodNameSpan(),
                "Ambiguous INVOKE call for '"
                    + stmt.methodName()
                    + "' on '"
                    + ClasspathResolver.javaSourceTypeName(ownerClass)
                    + "'; matching overloads: "
                    + String.join(", ", sigs));
        case ClasspathResolver.ResolveResult.Found(
                java.lang.reflect.Executable exec,
                boolean usedVarArgs,
                int fixedParamCount) -> {
          Class<?>[] paramTypes = exec.getParameterTypes();
          List<ResolvedInvoke.ResolvedInvokeArg> resolvedArgs =
              new ArrayList<>(stmt.arguments().size());
          boolean usesRawTypes = ownerClass.getTypeParameters().length > 0;
          for (int i = 0; i < stmt.arguments().size(); i++) {
            InvokeStmt.UsingArg uArg = stmt.arguments().get(i);
            ClasspathResolver.CobolArg cArg = cobolArgs.get(i);
            ResolvedDataItem argItem = argDataItems.get(i);
            Class<?> paramType =
                usedVarArgs && i >= fixedParamCount
                    ? paramTypes[fixedParamCount].getComponentType()
                    : paramTypes[i];
            if (paramType.getTypeParameters().length > 0) {
              usesRawTypes = true;
            }
            ResolvedInvoke.MarshalKind mk = marshalKindForArg(cArg, paramType);
            boolean copyBack =
                uArg.mode() == InvokeStmt.PassingMode.BY_REFERENCE
                    && paramType == byte[].class
                    && argItem != null
                    && (argItem.isGroup() || argItem.isString());
            resolvedArgs.add(
                new ResolvedInvoke.ResolvedInvokeArg(
                    uArg, ClasspathResolver.javaSourceTypeName(paramType), mk, copyBack));
          }

          Class<?> returnType =
              isConstructor ? ownerClass : ((java.lang.reflect.Method) exec).getReturnType();
          if (returnType.getTypeParameters().length > 0) {
            usesRawTypes = true;
          }
          ResolvedInvoke.MarshalKind retMarshal = ResolvedInvoke.MarshalKind.VOID;
          boolean retBoxed = false;
          if (stmt.returningTarget() != null && returningValid && returningItem != null) {
            if (returnType == void.class) {
              diagnostics.error(
                  stmt.returningTarget().span(),
                  "Cannot use RETURNING with void method '" + stmt.methodName() + "'");
            } else {
              retMarshal =
                  validateAndClassifyReturn(
                      returnType, returningItem, stmt.returningTarget().span());
              retBoxed = isBoxedReturnType(returnType);
            }
          }

          boolean throwsChecked = false;
          boolean throwsThrowable = false;
          for (Class<?> exType : exec.getExceptionTypes()) {
            if (!RuntimeException.class.isAssignableFrom(exType)
                && !Error.class.isAssignableFrom(exType)) {
              throwsChecked = true;
              if (!Exception.class.isAssignableFrom(exType)) {
                throwsThrowable = true;
              }
            }
          }

          ResolvedInvoke.InvokeKind kind =
              isConstructor
                  ? ResolvedInvoke.InvokeKind.CONSTRUCTOR
                  : (isClassAliasTarget
                      ? ResolvedInvoke.InvokeKind.STATIC_METHOD
                      : ResolvedInvoke.InvokeKind.INSTANCE_METHOD);
          resolvedInvokes.put(
              stmt,
              new ResolvedInvoke(
                  kind,
                  ClasspathResolver.javaSourceTypeName(ownerClass),
                  stmt.methodName(),
                  resolvedArgs,
                  usedVarArgs,
                  fixedParamCount,
                  ClasspathResolver.javaSourceTypeName(returnType),
                  retMarshal,
                  retBoxed,
                  throwsChecked,
                  throwsThrowable,
                  usesRawTypes));
        }
      }
    }

    analyzeStatements(stmt.onException());
    analyzeStatements(stmt.notOnException());
  }

  private ClasspathResolver.CobolArg classifyOperandArg(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved == null) {
          yield null;
        }
        if (ref.hasRefMod()) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
        }
        yield switch (resolved) {
          case ResolvedRef.IndexNameRef ignored ->
              ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
          case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) -> {
            diagnostics.error(
                ref.span(),
                "Condition name '" + cond.cobolName() + "' cannot be passed as INVOKE argument");
            yield null;
          }
          case ResolvedRef.DataItemRef(ResolvedDataItem item) -> classifyDataItemArg(item);
        };
      }
      case StringLiteral ignored ->
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      case NumericLiteral num -> {
        if (num.raw().indexOf('.') >= 0) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
        }
        try {
          long v = Long.parseLong(num.raw());
          if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
            yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
          }
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_64);
        } catch (NumberFormatException e) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_UNSCALED);
        }
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.NULL) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);
        }
        if (fig.kind() == FigurativeKind.ZERO) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
        }
        yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      }
      case FunctionCall fn -> {
        ExprKind k = analyzeFunctionCall(fn);
        if (k == ExprKind.UNKNOWN) {
          yield null;
        }
        if (k == ExprKind.NUMERIC) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
        }
        yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      }
    };
  }

  private ClasspathResolver.CobolArg classifyDataItemArg(ResolvedDataItem item) {
    if (item.isObjectRef()) {
      Class<?> cls = resolveObjectRefClass(item);
      return cls != null ? ClasspathResolver.CobolArg.objectRef(cls) : null;
    }
    if (item.isGroup()) {
      return ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.GROUP);
    }
    if (item.isUsageIndex()) {
      return ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
    }
    return switch (item.javaType()) {
      case STRING -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      case INT -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      case LONG ->
          item.integerDigits() <= 9
              ? ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32)
              : ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_64);
      case BIG_DECIMAL ->
          item.fractionalDigits() == 0
              ? ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_UNSCALED)
              : ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
      case FLOAT -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.FLOAT);
      case DOUBLE -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DOUBLE);
      case OBJECT_REF -> ClasspathResolver.CobolArg.objectRef(Object.class);
    };
  }

  private static ResolvedInvoke.MarshalKind marshalKindForArg(
      ClasspathResolver.CobolArg arg, Class<?> paramType) {
    if (arg.kind() == ClasspathResolver.CobolArgKind.NULL_LITERAL) {
      return ResolvedInvoke.MarshalKind.NULL;
    }
    if (arg.kind() == ClasspathResolver.CobolArgKind.OBJECT_REF) {
      return ResolvedInvoke.MarshalKind.OBJECT_REF;
    }
    if (paramType == byte[].class) {
      return arg.kind() == ClasspathResolver.CobolArgKind.GROUP
          ? ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
          : ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA;
    }
    if (paramType == String.class) {
      return ResolvedInvoke.MarshalKind.STRING;
    }
    if (paramType == CharSequence.class) {
      return ResolvedInvoke.MarshalKind.CHAR_SEQUENCE;
    }
    if (paramType == byte.class || paramType == Byte.class) {
      return ResolvedInvoke.MarshalKind.BYTE;
    }
    if (paramType == short.class || paramType == Short.class) {
      return ResolvedInvoke.MarshalKind.SHORT;
    }
    if (paramType == int.class || paramType == Integer.class) {
      return ResolvedInvoke.MarshalKind.INT;
    }
    if (paramType == long.class || paramType == Long.class) {
      return ResolvedInvoke.MarshalKind.LONG;
    }
    if (paramType == boolean.class || paramType == Boolean.class) {
      return ResolvedInvoke.MarshalKind.BOOLEAN;
    }
    if (paramType == float.class || paramType == Float.class) {
      return ResolvedInvoke.MarshalKind.FLOAT;
    }
    if (paramType == double.class || paramType == Double.class) {
      return ResolvedInvoke.MarshalKind.DOUBLE;
    }
    if (paramType == java.math.BigDecimal.class) {
      return ResolvedInvoke.MarshalKind.BIG_DECIMAL;
    }
    // Fallback for Object / Number parameter types: marshal using natural Java representation
    return switch (arg.kind()) {
      case ALPHA, GROUP -> ResolvedInvoke.MarshalKind.STRING;
      case INT_32 -> ResolvedInvoke.MarshalKind.INT;
      case INT_64 -> ResolvedInvoke.MarshalKind.LONG;
      case DECIMAL_UNSCALED, DECIMAL_SCALED -> ResolvedInvoke.MarshalKind.BIG_DECIMAL;
      case FLOAT -> ResolvedInvoke.MarshalKind.FLOAT;
      case DOUBLE -> ResolvedInvoke.MarshalKind.DOUBLE;
      case OBJECT_REF -> ResolvedInvoke.MarshalKind.OBJECT_REF;
      case NULL_LITERAL -> ResolvedInvoke.MarshalKind.NULL;
    };
  }

  private ResolvedInvoke.MarshalKind validateAndClassifyReturn(
      Class<?> returnType, ResolvedDataItem target, SourceSpan span) {
    if (target.isObjectRef()) {
      if (returnType.isPrimitive()) {
        diagnostics.error(
            span,
            "Cannot assign primitive Java return type '"
                + returnType.getName()
                + "' to USAGE OBJECT REFERENCE target '"
                + target.cobolName()
                + "'");
        return ResolvedInvoke.MarshalKind.OBJECT_REF;
      }
      Class<?> targetCls = resolveObjectRefClass(target);
      if (targetCls != null && !targetCls.isAssignableFrom(returnType)) {
        diagnostics.error(
            span,
            "Incompatible INVOKE RETURNING type: cannot assign '"
                + ClasspathResolver.javaSourceTypeName(returnType)
                + "' to '"
                + ClasspathResolver.javaSourceTypeName(targetCls)
                + "'");
      }
      return ResolvedInvoke.MarshalKind.OBJECT_REF;
    }
    if (target.isGroup() || target.isString()) {
      if (returnType == String.class) {
        return ResolvedInvoke.MarshalKind.STRING;
      }
      if (returnType == byte[].class) {
        return target.isGroup()
            ? ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
            : ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA;
      }
      if (CharSequence.class.isAssignableFrom(returnType)) {
        return ResolvedInvoke.MarshalKind.CHAR_SEQUENCE;
      }
      diagnostics.error(
          span,
          "Cannot assign Java return type '"
              + ClasspathResolver.javaSourceTypeName(returnType)
              + "' to alphanumeric/group target '"
              + target.cobolName()
              + "'");
      return ResolvedInvoke.MarshalKind.STRING;
    }
    // Numeric or USAGE INDEX target
    if (returnType == boolean.class || returnType == Boolean.class) {
      return ResolvedInvoke.MarshalKind.BOOLEAN;
    }
    if (returnType == byte.class || returnType == Byte.class) {
      return ResolvedInvoke.MarshalKind.BYTE;
    }
    if (returnType == short.class || returnType == Short.class) {
      return ResolvedInvoke.MarshalKind.SHORT;
    }
    if (returnType == int.class || returnType == Integer.class) {
      return ResolvedInvoke.MarshalKind.INT;
    }
    if (returnType == long.class || returnType == Long.class) {
      return ResolvedInvoke.MarshalKind.LONG;
    }
    if (!target.isUsageIndex()) {
      if (returnType == float.class || returnType == Float.class) {
        return ResolvedInvoke.MarshalKind.FLOAT;
      }
      if (returnType == double.class || returnType == Double.class) {
        return ResolvedInvoke.MarshalKind.DOUBLE;
      }
      if (returnType == java.math.BigDecimal.class) {
        return ResolvedInvoke.MarshalKind.BIG_DECIMAL;
      }
    }
    diagnostics.error(
        span,
        "Cannot assign Java return type '"
            + ClasspathResolver.javaSourceTypeName(returnType)
            + "' to "
            + (target.isUsageIndex() ? "USAGE INDEX" : "numeric")
            + " target '"
            + target.cobolName()
            + "'");
    return ResolvedInvoke.MarshalKind.LONG;
  }

  private static boolean isBoxedReturnType(Class<?> returnType) {
    return returnType == Boolean.class
        || returnType == Byte.class
        || returnType == Short.class
        || returnType == Integer.class
        || returnType == Long.class
        || returnType == Float.class
        || returnType == Double.class;
  }

  private ResolvedFile resolveFile(String fileName, SourceSpan span) {
    ResolvedFile file = files.lookupFile(fileName);
    if (file == null && !invalidFiles.contains(NamingUtil.canonicalCobolKey(fileName))) {
      diagnostics.error(span, "Undefined file '" + fileName + "'");
    }
    return file;
  }

  private void analyzeOpen(OpenStmt stmt) {
    Set<String> seenInStmt = new HashSet<>();
    for (OpenStmt.OpenEntry entry : stmt.entries()) {
      ResolvedFile file = resolveFile(entry.fileName(), entry.span());
      String key = NamingUtil.canonicalCobolKey(entry.fileName());
      if (!seenInStmt.add(key)) {
        diagnostics.error(
            entry.span(), "Duplicate file '" + entry.fileName() + "' in OPEN statement");
        continue;
      }
      if (file != null
          && entry.mode() == OpenMode.I_O
          && file.organization() == FileOrganization.LINE_SEQUENTIAL) {
        diagnostics.error(
            entry.span(),
            "OPEN I-O is not supported for LINE SEQUENTIAL file '"
                + file.cobolName()
                + "'; use ORGANIZATION IS SEQUENTIAL");
      }
      if (file != null
          && entry.mode() == OpenMode.EXTEND
          && (file.organization() == FileOrganization.RELATIVE
              || file.organization() == FileOrganization.INDEXED)) {
        diagnostics.error(
            entry.span(),
            "OPEN EXTEND is not supported for "
                + file.organization().name()
                + " file '"
                + file.cobolName()
                + "'");
      }
    }
  }

  private void analyzeClose(CloseStmt stmt) {
    Set<String> seenInStmt = new HashSet<>();
    for (CloseStmt.CloseEntry entry : stmt.entries()) {
      resolveFile(entry.fileName(), entry.span());
      String key = NamingUtil.canonicalCobolKey(entry.fileName());
      if (!seenInStmt.add(key)) {
        diagnostics.error(
            entry.span(), "Duplicate file '" + entry.fileName() + "' in CLOSE statement");
      }
    }
  }

  private void analyzeRead(ReadStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (stmt.intoTarget() != null) {
      ResolvedDataItem target = resolveDataItemWrite(stmt.intoTarget(), "READ INTO");
      if (target != null && target.isObjectRef()) {
        diagnostics.error(
            stmt.intoTarget().span(),
            "OBJECT REFERENCE item '" + target.cobolName() + "' cannot be used in READ INTO");
      } else if (file != null && target != null && target.recordBuffer() == file.recordBuffer()) {
        diagnostics.error(
            stmt.intoTarget().span(),
            "READ INTO target '"
                + target.cobolName()
                + "' cannot be in the same FD record area as file '"
                + file.cobolName()
                + "'");
      }
    }

    if (file != null) {
      FileOrganization org = file.organization();
      FileAccessMode acc = file.accessMode();
      boolean isSeqOrg =
          org == FileOrganization.SEQUENTIAL || org == FileOrganization.LINE_SEQUENTIAL;
      if (stmt.nextRecord() && acc == FileAccessMode.RANDOM) {
        diagnostics.error(
            stmt.span(),
            "READ NEXT is not valid for file '" + file.cobolName() + "' with ACCESS MODE RANDOM");
      }
      if (stmt.previousRecord() && (isSeqOrg || acc == FileAccessMode.RANDOM)) {
        diagnostics.error(
            stmt.span(),
            "READ PREVIOUS is only valid for RELATIVE or INDEXED files with ACCESS MODE SEQUENTIAL"
                + " or DYNAMIC");
      }
      if (stmt.keyRef() != null) {
        if (org != FileOrganization.INDEXED || acc == FileAccessMode.SEQUENTIAL) {
          diagnostics.error(
              stmt.keyRef().span(),
              "READ KEY IS is only valid for INDEXED files with ACCESS MODE RANDOM or DYNAMIC");
        } else if (stmt.nextRecord() || stmt.previousRecord()) {
          diagnostics.error(
              stmt.keyRef().span(), "READ KEY IS cannot be combined with NEXT or PREVIOUS");
        } else if (stmt.keyRef().isSubscripted() || stmt.keyRef().refMod() != null) {
          diagnostics.error(
              stmt.keyRef().span(),
              "READ KEY IS item '"
                  + stmt.keyRef().name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundKey = resolveRefInternal(stmt.keyRef(), true);
          if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
            if (file.findKey(keyItem) == null) {
              diagnostics.error(
                  stmt.keyRef().span(),
                  "READ KEY IS item '"
                      + keyItem.cobolName()
                      + "' is not a RECORD KEY or ALTERNATE RECORD KEY of file '"
                      + file.cobolName()
                      + "'");
            }
          } else if (foundKey != null) {
            diagnostics.error(
                stmt.keyRef().span(),
                "READ KEY IS item '"
                    + stmt.keyRef().name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }
      if (stmt.hasAtEnd() && stmt.hasInvalidKey()) {
        diagnostics.error(
            stmt.span(), "READ statement cannot specify both AT END and INVALID KEY clauses");
      }
      if (stmt.hasInvalidKey()
          && (isSeqOrg
              || acc == FileAccessMode.SEQUENTIAL
              || stmt.nextRecord()
              || stmt.previousRecord())) {
        diagnostics.error(
            stmt.span(),
            "INVALID KEY on READ is only valid for random READ on RELATIVE or INDEXED files");
      }
      boolean isRandomRead =
          !isSeqOrg
              && acc != FileAccessMode.SEQUENTIAL
              && !stmt.nextRecord()
              && !stmt.previousRecord();
      if (stmt.hasAtEnd() && (isRandomRead || stmt.keyRef() != null)) {
        diagnostics.error(
            stmt.span(), "AT END on READ is not valid for random READ; use INVALID KEY");
      }
    }

    analyzeStatements(stmt.atEnd());
    analyzeStatements(stmt.notAtEnd());
    analyzeStatements(stmt.invalidKey());
    analyzeStatements(stmt.notInvalidKey());
  }

  private void analyzeWrite(WriteStmt stmt) {
    ResolvedDataItem recItem = resolveDataItemRead(stmt.recordName(), "WRITE");
    ResolvedFile file = null;
    if (recItem != null) {
      file = files.fileForRecord(recItem);
      if (file == null) {
        diagnostics.error(
            stmt.recordName().span(),
            "WRITE target '"
                + recItem.cobolName()
                + "' must be a level 01 record defined in an FD (FILE SECTION)");
      }
    }
    if (stmt.fromSource() != null) {
      ResolvedDataItem fromItem = null;
      if (stmt.fromSource() instanceof IdentifierRef fromRef) {
        fromItem = resolveDataItemRead(fromRef, "WRITE FROM");
        if (file != null && fromItem != null && fromItem.recordBuffer() == file.recordBuffer()) {
          diagnostics.error(
              fromRef.span(),
              "WRITE FROM source '"
                  + fromItem.cobolName()
                  + "' cannot be in the same FD record area as file '"
                  + file.cobolName()
                  + "'");
        }
      }
      if (recItem != null && (fromItem != null || !(stmt.fromSource() instanceof IdentifierRef))) {
        validateMoveCompatibility(stmt.fromSource(), fromItem, recItem, stmt.fromSource().span());
      }
    }
    if (stmt.advancing() != null) {
      if (file != null
          && (file.organization() == FileOrganization.RELATIVE
              || file.organization() == FileOrganization.INDEXED)) {
        diagnostics.error(
            stmt.advancing().span(),
            "WRITE ADVANCING is not supported for "
                + file.organization().name()
                + " file '"
                + file.cobolName()
                + "'");
      }
      if (!stmt.advancing().page()) {
        validateIntegerOrIndexOperand(stmt.advancing().lines(), "WRITE ADVANCING", false);
      }
    }
    if (file != null
        && stmt.hasInvalidKey()
        && (file.organization() == FileOrganization.SEQUENTIAL
            || file.organization() == FileOrganization.LINE_SEQUENTIAL)) {
      diagnostics.error(
          stmt.span(), "INVALID KEY on WRITE is only valid for RELATIVE or INDEXED files");
    }
    analyzeStatements(stmt.invalidKey());
    analyzeStatements(stmt.notInvalidKey());
  }

  private void analyzeRewrite(RewriteStmt stmt) {
    ResolvedDataItem recItem = resolveDataItemRead(stmt.recordName(), "REWRITE");
    ResolvedFile file = null;
    if (recItem != null) {
      file = files.fileForRecord(recItem);
      if (file == null) {
        diagnostics.error(
            stmt.recordName().span(),
            "REWRITE target '"
                + recItem.cobolName()
                + "' must be a level 01 record defined in an FD (FILE SECTION)");
      } else if (file.organization() == FileOrganization.LINE_SEQUENTIAL) {
        diagnostics.error(
            stmt.recordName().span(),
            "REWRITE is not supported for LINE SEQUENTIAL file '"
                + file.cobolName()
                + "'; use ORGANIZATION IS SEQUENTIAL");
      }
    }
    if (stmt.fromSource() != null) {
      ResolvedDataItem fromItem = null;
      if (stmt.fromSource() instanceof IdentifierRef fromRef) {
        fromItem = resolveDataItemRead(fromRef, "REWRITE FROM");
        if (file != null && fromItem != null && fromItem.recordBuffer() == file.recordBuffer()) {
          diagnostics.error(
              fromRef.span(),
              "REWRITE FROM source '"
                  + fromItem.cobolName()
                  + "' cannot be in the same FD record area as file '"
                  + file.cobolName()
                  + "'");
        }
      }
      if (recItem != null && (fromItem != null || !(stmt.fromSource() instanceof IdentifierRef))) {
        validateMoveCompatibility(stmt.fromSource(), fromItem, recItem, stmt.fromSource().span());
      }
    }
    if (file != null
        && stmt.hasInvalidKey()
        && (file.organization() == FileOrganization.SEQUENTIAL
            || file.organization() == FileOrganization.LINE_SEQUENTIAL)) {
      diagnostics.error(
          stmt.span(), "INVALID KEY on REWRITE is only valid for RELATIVE or INDEXED files");
    }
    analyzeStatements(stmt.invalidKey());
    analyzeStatements(stmt.notInvalidKey());
  }

  private void analyzeStart(StartStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (file != null) {
      FileOrganization org = file.organization();
      if (org != FileOrganization.RELATIVE && org != FileOrganization.INDEXED) {
        diagnostics.error(
            stmt.span(),
            "START is only valid for RELATIVE or INDEXED files, not '" + file.cobolName() + "'");
      } else if (file.accessMode() == FileAccessMode.RANDOM) {
        diagnostics.error(
            stmt.span(),
            "START is not valid for file '" + file.cobolName() + "' with ACCESS MODE RANDOM");
      }
      if (stmt.negated() && stmt.op() != ComparisonOp.LT) {
        diagnostics.error(stmt.span(), "START KEY only supports NOT LESS THAN (NOT <)");
      }
      if (org == FileOrganization.RELATIVE) {
        if (file.relativeKey() == null) {
          diagnostics.error(
              stmt.span(),
              "START on RELATIVE file '" + file.cobolName() + "' requires a RELATIVE KEY clause");
        } else if (stmt.keyRef() != null) {
          if (stmt.keyRef().isSubscripted() || stmt.keyRef().refMod() != null) {
            diagnostics.error(
                stmt.keyRef().span(),
                "START KEY item '"
                    + stmt.keyRef().name()
                    + "' cannot be subscripted or reference-modified");
          } else {
            ResolvedRef foundKey = resolveRefInternal(stmt.keyRef(), true);
            if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
              if (keyItem != file.relativeKey()) {
                diagnostics.error(
                    stmt.keyRef().span(),
                    "START KEY item '"
                        + keyItem.cobolName()
                        + "' must match RELATIVE KEY '"
                        + file.relativeKey().cobolName()
                        + "' of file '"
                        + file.cobolName()
                        + "'");
              }
            } else if (foundKey != null) {
              diagnostics.error(
                  stmt.keyRef().span(),
                  "START KEY item '"
                      + stmt.keyRef().name()
                      + "' must be a data item, not a condition or index name");
            }
          }
        }
      } else if (org == FileOrganization.INDEXED && stmt.keyRef() != null) {
        if (stmt.keyRef().isSubscripted() || stmt.keyRef().refMod() != null) {
          diagnostics.error(
              stmt.keyRef().span(),
              "START KEY item '"
                  + stmt.keyRef().name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundKey = resolveRefInternal(stmt.keyRef(), true);
          if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
            if (file.findKey(keyItem) == null) {
              diagnostics.error(
                  stmt.keyRef().span(),
                  "START KEY item '"
                      + keyItem.cobolName()
                      + "' is not a RECORD KEY or ALTERNATE RECORD KEY of file '"
                      + file.cobolName()
                      + "'");
            }
          } else if (foundKey != null) {
            diagnostics.error(
                stmt.keyRef().span(),
                "START KEY item '"
                    + stmt.keyRef().name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }
    }
    analyzeStatements(stmt.invalidKey());
    analyzeStatements(stmt.notInvalidKey());
  }

  private void analyzeDelete(DeleteStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (file != null) {
      if (file.organization() != FileOrganization.RELATIVE
          && file.organization() != FileOrganization.INDEXED) {
        diagnostics.error(
            stmt.span(),
            "DELETE is only valid for RELATIVE or INDEXED files, not '" + file.cobolName() + "'");
      } else if (stmt.hasInvalidKey() && file.accessMode() == FileAccessMode.SEQUENTIAL) {
        diagnostics.error(
            stmt.span(),
            "INVALID KEY on DELETE is not valid for file '"
                + file.cobolName()
                + "' with ACCESS MODE SEQUENTIAL");
      }
    }
    analyzeStatements(stmt.invalidKey());
    analyzeStatements(stmt.notInvalidKey());
  }

  private ProcedureTable.ResolvedProcedure resolveProcedureRef(ProcedureRef ref) {
    if (ref.isQualified()) {
      String secKey = NamingUtil.canonicalCobolKey(ref.sectionQualifier());
      ProcedureTable.ResolvedSection sec = sectionsByKey.get(secKey);
      if (sec == null) {
        diagnostics.error(ref.span(), "Undefined section '" + ref.sectionQualifier() + "'");
        return null;
      }
      String paraKey = NamingUtil.canonicalCobolKey(ref.name());
      ProcedureTable.ResolvedProcedure para =
          paragraphsBySection.getOrDefault(sec.sectionIndex(), Map.of()).get(paraKey);
      if (para == null) {
        diagnostics.error(
            ref.span(),
            "Undefined paragraph '" + ref.name() + "' in section '" + ref.sectionQualifier() + "'");
        return null;
      }
      resolvedProcedures.put(ref, para);
      return para;
    }

    String key = NamingUtil.canonicalCobolKey(ref.name());
    ProcedureTable.ResolvedSection sec = sectionsByKey.get(key);
    if (sec != null) {
      ProcedureTable.ResolvedProcedure rp =
          new ProcedureTable.ResolvedProcedure(
              ProcedureTable.TargetKind.SECTION,
              sec.cobolName(),
              sec.cobolName(),
              sec.sectionIndex(),
              sec.startPc(),
              sec.endPc());
      resolvedProcedures.put(ref, rp);
      return rp;
    }

    List<ProcedureTable.ResolvedProcedure> matches =
        allParagraphsByKey.getOrDefault(key, List.of());
    if (matches.isEmpty()) {
      diagnostics.error(ref.span(), "Undefined procedure '" + ref.name() + "'");
      return null;
    }
    if (matches.size() == 1) {
      resolvedProcedures.put(ref, matches.get(0));
      return matches.get(0);
    }
    // ANSI COBOL-85 same-section disambiguation.
    if (currentSectionIndex >= 0) {
      ProcedureTable.ResolvedProcedure sameSec = null;
      int sameSecCount = 0;
      for (ProcedureTable.ResolvedProcedure m : matches) {
        if (m.sectionIndex() == currentSectionIndex) {
          sameSec = m;
          sameSecCount++;
        }
      }
      if (sameSecCount == 1) {
        resolvedProcedures.put(ref, sameSec);
        return sameSec;
      }
    }
    diagnostics.error(
        ref.span(),
        "Ambiguous procedure reference '"
            + ref.name()
            + "' matches "
            + matches.size()
            + " paragraphs; qualify with OF/IN <section>");
    return null;
  }

  private void analyzePerform(PerformStmt stmt) {
    if (!stmt.isInline()) {
      ProcedureTable.ResolvedProcedure startProc = resolveProcedureRef(stmt.target());
      if (stmt.thruTarget() != null) {
        ProcedureTable.ResolvedProcedure endProc = resolveProcedureRef(stmt.thruTarget());
        if (startProc != null && endProc != null && endProc.endPc() < startProc.startPc()) {
          diagnostics.error(
              stmt.thruTarget().span(),
              "PERFORM THRU target '"
                  + stmt.thruTarget().name()
                  + "' precedes start target '"
                  + stmt.target().name()
                  + "'");
        }
      }
    }

    switch (stmt.loop()) {
      case PerformStmt.PerformLoop.Once ignored -> {}
      case PerformStmt.PerformLoop.Times(Operand count) -> validateIntegerTimesOperand(count);
      case PerformStmt.PerformLoop.Until(boolean ignored, Condition cond) -> analyzeCondition(cond);
      case PerformStmt.PerformLoop.Varying(
              boolean ignored,
              List<PerformStmt.VaryingClause> clauses) -> {
        for (PerformStmt.VaryingClause clause : clauses) {
          ResolvedRef targetRef = resolveRef(clause.target());
          if (targetRef instanceof ResolvedRef.IndexNameRef) {
            validateIntegerOrIndexOperand(clause.from(), "PERFORM VARYING FROM", true);
            validateIntegerOrIndexOperand(clause.by(), "PERFORM VARYING BY", false);
          } else if (targetRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (!item.isNumeric()) {
              diagnostics.error(
                  clause.target().span(),
                  "PERFORM VARYING target '" + item.cobolName() + "' must be numeric");
            }
            validateNumericOperand(clause.from(), "PERFORM VARYING FROM");
            validateNonIndexNumericOperand(clause.by(), "PERFORM VARYING BY");
          } else if (targetRef
              instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
            diagnostics.error(
                clause.target().span(),
                "Condition name '"
                    + cond.cobolName()
                    + "' cannot be used as PERFORM VARYING target");
          }
          analyzeCondition(clause.until());
        }
      }
    }

    if (stmt.isInline()) {
      inlinePerformDepth++;
      try {
        analyzeStatements(stmt.inlineBody());
      } finally {
        inlinePerformDepth--;
      }
    }
  }

  private void validateIntegerTimesOperand(Operand count) {
    validateIntegerOrIndexOperand(count, "PERFORM TIMES", false);
  }

  private void validateIntegerOrIndexOperand(Operand op, String context, boolean allowIndex) {
    switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef) {
          if (!allowIndex) {
            diagnostics.error(ref.span(), "Index name cannot be used in " + context);
          }
        } else if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          if (item.isUsageIndex()) {
            if (!allowIndex) {
              diagnostics.error(
                  ref.span(),
                  "USAGE INDEX item '" + item.cobolName() + "' cannot be used in " + context);
            }
          } else if (!isIntegerNumeric(item)) {
            diagnostics.error(
                ref.span(),
                context + " operand '" + item.cobolName() + "' must be an integer numeric item");
          }
        } else if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          diagnostics.error(
              ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in " + context);
        }
      }
      case NumericLiteral num -> {
        if (num.raw().indexOf('.') >= 0) {
          diagnostics.error(num.span(), context + " operand must be an integer");
        }
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() != FigurativeKind.ZERO) {
          diagnostics.error(
              fig.span(), fig.kind() + " figurative constant cannot be used in " + context);
        }
      }
      case StringLiteral str ->
          diagnostics.error(str.span(), "String literal cannot be used in " + context);
      case FunctionCall fn -> {
        ExprKind k = analyzeFunctionCall(fn);
        if (k != ExprKind.UNKNOWN && k != ExprKind.NUMERIC) {
          diagnostics.error(fn.span(), "FUNCTION " + fn.name() + " cannot be used in " + context);
        }
      }
    }
  }

  private void validateNonIndexNumericOperand(Operand op, String context) {
    if (op instanceof IdentifierRef ref) {
      ResolvedRef resolved = resolveRef(ref);
      if (resolved instanceof ResolvedRef.IndexNameRef) {
        diagnostics.error(ref.span(), "Index name cannot be used in " + context);
        return;
      }
      if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
        if (!item.isNumeric()) {
          diagnostics.error(
              ref.span(), context + " operand '" + item.cobolName() + "' must be numeric");
        }
        return;
      }
      if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
        diagnostics.error(
            ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in " + context);
      }
      return;
    }
    validateNumericOperand(op, context);
  }

  private void analyzeGoTo(GoToStmt stmt) {
    hasGoTo = true;
    for (ProcedureRef target : stmt.targets()) {
      resolveProcedureRef(target);
    }
    if (stmt.dependingOn() != null) {
      ResolvedDataItem item = resolveDataItemRead(stmt.dependingOn(), "GO TO DEPENDING ON");
      if (item != null && !isIntegerNumeric(item)) {
        diagnostics.error(
            stmt.dependingOn().span(),
            "GO TO DEPENDING ON operand '"
                + item.cobolName()
                + "' must be an integer numeric data item");
      }
    }
  }

  private void analyzeExit(ExitStmt stmt) {
    switch (stmt.kind()) {
      case PARAGRAPH_NOP -> {}
      case PERFORM -> {
        if (inlinePerformDepth <= 0) {
          diagnostics.error(
              stmt.span(), "EXIT PERFORM can only appear inside an inline PERFORM statement");
        }
      }
      case PERFORM_CYCLE -> {
        if (inlinePerformDepth <= 0) {
          diagnostics.error(
              stmt.span(), "EXIT PERFORM CYCLE can only appear inside an inline PERFORM statement");
        }
      }
      case PARAGRAPH -> {
        if (!inParagraph) {
          diagnostics.error(stmt.span(), "EXIT PARAGRAPH can only appear inside a paragraph");
        }
      }
      case SECTION -> {
        if (currentSectionIndex < 0) {
          diagnostics.error(stmt.span(), "EXIT SECTION can only appear inside a section");
        } else {
          hasExitSection = true;
        }
      }
    }
  }

  private sealed interface EvalSubjectKind
      permits EvalSubjectKind.BooleanSubject, EvalSubjectKind.ValueSubject {
    record BooleanSubject() implements EvalSubjectKind {}

    record ValueSubject(ExprKind exprKind) implements EvalSubjectKind {}
  }

  private void analyzeEvaluate(EvaluateStmt stmt) {
    List<EvalSubjectKind> subjectKinds = new ArrayList<>(stmt.subjects().size());
    for (EvaluateStmt.EvaluateSubject subj : stmt.subjects()) {
      switch (subj) {
        case EvaluateStmt.EvaluateSubject.True ignored ->
            subjectKinds.add(new EvalSubjectKind.BooleanSubject());
        case EvaluateStmt.EvaluateSubject.False ignored ->
            subjectKinds.add(new EvalSubjectKind.BooleanSubject());
        case EvaluateStmt.EvaluateSubject.ConditionSubject(Condition cond, SourceSpan ignored) -> {
          analyzeCondition(cond);
          subjectKinds.add(new EvalSubjectKind.BooleanSubject());
        }
        case EvaluateStmt.EvaluateSubject.ExprSubject(Expr expr, SourceSpan span) -> {
          if (expr instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored2)) {
            ResolvedRef resolved = resolveRef(ref);
            if (resolved instanceof ResolvedRef.ConditionNameRef) {
              subjectKinds.add(new EvalSubjectKind.BooleanSubject());
            } else {
              ExprKind kind = exprKindOfResolvedRef(resolved);
              if (kind == ExprKind.OBJECT_REF || kind == ExprKind.NULL_FIGURATIVE) {
                diagnostics.error(
                    span, "OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject");
                subjectKinds.add(new EvalSubjectKind.ValueSubject(ExprKind.UNKNOWN));
              } else {
                subjectKinds.add(new EvalSubjectKind.ValueSubject(kind));
              }
            }
          } else {
            ExprKind kind = analyzeExpr(expr);
            if (kind == ExprKind.OBJECT_REF || kind == ExprKind.NULL_FIGURATIVE) {
              diagnostics.error(
                  span, "OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject");
              subjectKinds.add(new EvalSubjectKind.ValueSubject(ExprKind.UNKNOWN));
            } else {
              subjectKinds.add(new EvalSubjectKind.ValueSubject(kind));
            }
          }
        }
      }
    }

    for (EvaluateStmt.WhenBranch branch : stmt.whenBranches()) {
      for (List<EvaluateStmt.EvaluateObject> tuple : branch.tuples()) {
        if (tuple.size() != subjectKinds.size()) {
          diagnostics.error(
              branch.span(),
              "EVALUATE WHEN clause has "
                  + tuple.size()
                  + " object(s), expected "
                  + subjectKinds.size());
          continue;
        }
        for (int i = 0; i < tuple.size(); i++) {
          validateEvaluateObject(tuple.get(i), subjectKinds.get(i));
        }
      }
      analyzeStatements(branch.body());
    }
    analyzeStatements(stmt.whenOther());
  }

  private void validateEvaluateObject(EvaluateStmt.EvaluateObject obj, EvalSubjectKind subjKind) {
    if (obj instanceof EvaluateStmt.EvaluateObject.Any) {
      return;
    }
    if (subjKind instanceof EvalSubjectKind.BooleanSubject) {
      switch (obj) {
        case EvaluateStmt.EvaluateObject.Any ignored -> {}
        case EvaluateStmt.EvaluateObject.True ignored -> {}
        case EvaluateStmt.EvaluateObject.False ignored -> {}
        case EvaluateStmt.EvaluateObject.ConditionObj(Condition cond, SourceSpan ignored) ->
            analyzeCondition(cond);
        case EvaluateStmt.EvaluateObject.ExprObj(
                boolean ignored,
                Expr low,
                Expr high,
                SourceSpan span) -> {
          if (high == null && low instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored2)) {
            ResolvedRef resolved = resolveRef(ref);
            if (resolved instanceof ResolvedRef.ConditionNameRef) {
              return;
            }
            if (resolved != null) {
              diagnostics.error(
                  span, "EVALUATE boolean subject requires a condition, TRUE, FALSE, or ANY");
            }
            return;
          }
          analyzeExpr(low);
          if (high != null) {
            analyzeExpr(high);
          }
          diagnostics.error(
              span, "EVALUATE boolean subject requires a condition, TRUE, FALSE, or ANY");
        }
      }
      return;
    }

    ExprKind expectedKind = ((EvalSubjectKind.ValueSubject) subjKind).exprKind();
    switch (obj) {
      case EvaluateStmt.EvaluateObject.Any ignored -> {}
      case EvaluateStmt.EvaluateObject.True(SourceSpan span) ->
          diagnostics.error(span, "EVALUATE value subject cannot be matched against TRUE/FALSE");
      case EvaluateStmt.EvaluateObject.False(SourceSpan span) ->
          diagnostics.error(span, "EVALUATE value subject cannot be matched against TRUE/FALSE");
      case EvaluateStmt.EvaluateObject.ConditionObj(Condition cond, SourceSpan span) -> {
        analyzeCondition(cond);
        diagnostics.error(
            span,
            "EVALUATE value subject cannot be matched against a condition; use EVALUATE TRUE");
      }
      case EvaluateStmt.EvaluateObject.ExprObj(
              boolean ignored,
              Expr low,
              Expr high,
              SourceSpan span) -> {
        ExprKind lowKind = analyzeExpr(low);
        if (lowKind == ExprKind.OBJECT_REF || lowKind == ExprKind.NULL_FIGURATIVE) {
          diagnostics.error(low.span(), "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN");
        } else if (!areComparable(expectedKind, lowKind)) {
          diagnostics.error(span, "Incompatible types in EVALUATE WHEN comparison");
        }
        if (high != null) {
          ExprKind highKind = analyzeExpr(high);
          if (highKind == ExprKind.OBJECT_REF || highKind == ExprKind.NULL_FIGURATIVE) {
            diagnostics.error(
                high.span(), "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN THRU");
          } else if (!areComparable(expectedKind, highKind) || !areComparable(lowKind, highKind)) {
            diagnostics.error(span, "Incompatible types in EVALUATE WHEN THRU range");
          }
        }
      }
    }
  }

  private ExprKind exprKindOfResolvedRef(ResolvedRef resolved) {
    if (resolved instanceof ResolvedRef.IndexNameRef) {
      return ExprKind.NUMERIC;
    }
    if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      if (item.isObjectRef()) {
        return ExprKind.OBJECT_REF;
      }
      if (item.isGroup()) {
        return ExprKind.ALPHANUMERIC;
      }
      return switch (item.category()) {
        case NUMERIC -> ExprKind.NUMERIC;
        case ALPHANUMERIC, NUMERIC_EDITED, ALPHANUMERIC_EDITED -> ExprKind.ALPHANUMERIC;
        case ALPHABETIC -> ExprKind.ALPHABETIC;
      };
    }
    return ExprKind.UNKNOWN;
  }

  private void analyzeDisplay(DisplayStmt stmt) {
    if (stmt.operands().isEmpty()) {
      diagnostics.error(stmt.span(), "DISPLAY requires at least one operand");
    }
    for (Operand op : stmt.operands()) {
      if (op instanceof IdentifierRef ref) {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          diagnostics.error(
              ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in DISPLAY");
        }
      } else if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
        diagnostics.error(fig.span(), "Figurative constant NULL cannot be used in DISPLAY");
      } else if (op instanceof FunctionCall fn) {
        analyzeFunctionCall(fn);
      }
    }
  }

  private void analyzeMove(MoveStmt stmt) {
    if (stmt.targets().isEmpty()) {
      diagnostics.error(stmt.span(), "MOVE requires at least one target");
    }
    if (stmt.corresponding()) {
      if (!(stmt.source() instanceof IdentifierRef srcRef)) {
        diagnostics.error(stmt.source().span(), "MOVE CORRESPONDING source must be a group item");
        return;
      }
      ResolvedDataItem srcGroup = resolveDataItemRead(srcRef, "MOVE CORRESPONDING");
      if (srcGroup != null && !srcGroup.isGroup()) {
        diagnostics.error(
            srcRef.span(),
            "MOVE CORRESPONDING source '" + srcGroup.cobolName() + "' must be a group item");
      }
      List<AnalyzedProgram.CorrespondingPair> allPairs = new ArrayList<>();
      for (IdentifierRef targetRef : stmt.targets()) {
        ResolvedDataItem dstGroup = resolveDataItemWrite(targetRef, "MOVE CORRESPONDING");
        if (dstGroup == null) {
          continue;
        }
        if (!dstGroup.isGroup()) {
          diagnostics.error(
              targetRef.span(),
              "MOVE CORRESPONDING target '" + dstGroup.cobolName() + "' must be a group item");
          continue;
        }
        if (srcGroup != null && srcGroup.isGroup()) {
          List<AnalyzedProgram.CorrespondingPair> pairs = new ArrayList<>();
          collectCorrespondingPairs(srcGroup, dstGroup, targetRef, false, pairs);
          for (AnalyzedProgram.CorrespondingPair pair : pairs) {
            validateMoveCompatibility(
                new IdentifierRef(pair.source().cobolName(), srcRef.span()),
                pair.source(),
                false,
                pair.target(),
                false,
                targetRef.span());
          }
          allPairs.addAll(pairs);
        }
      }
      correspondingPairs.put(stmt, allPairs);
      return;
    }

    ResolvedDataItem sourceItem = null;
    boolean sourceUnknown = false;
    boolean srcRefMod = false;
    ExprKind fnSourceKind = ExprKind.UNKNOWN;
    if (stmt.source() instanceof IdentifierRef srcRef) {
      sourceItem = resolveDataItemRead(srcRef, "MOVE");
      sourceUnknown = (sourceItem == null);
      srcRefMod = srcRef.hasRefMod();
      if (sourceItem != null && sourceItem.isUsageIndex()) {
        diagnostics.error(
            srcRef.span(),
            "USAGE INDEX item '" + sourceItem.cobolName() + "' cannot be used in MOVE; use SET");
        sourceUnknown = true;
      } else if (sourceItem != null && sourceItem.isObjectRef()) {
        diagnostics.error(
            srcRef.span(),
            "USAGE OBJECT REFERENCE item '"
                + sourceItem.cobolName()
                + "' cannot be used in MOVE; use SET");
        sourceUnknown = true;
      }
    } else if (stmt.source() instanceof FigurativeLiteral fig
        && fig.kind() == FigurativeKind.NULL) {
      diagnostics.error(fig.span(), "Figurative constant NULL cannot be used in MOVE; use SET");
      sourceUnknown = true;
    } else if (stmt.source() instanceof FunctionCall fn) {
      fnSourceKind = analyzeFunctionCall(fn);
      sourceUnknown = (fnSourceKind == ExprKind.UNKNOWN);
    }
    for (IdentifierRef targetRef : stmt.targets()) {
      ResolvedDataItem targetItem = resolveDataItemWrite(targetRef, "MOVE");
      if (targetItem == null) {
        continue;
      }
      if (targetItem.isUsageIndex()) {
        diagnostics.error(
            targetRef.span(),
            "USAGE INDEX item '"
                + targetItem.cobolName()
                + "' cannot be modified by MOVE; use SET");
        continue;
      }
      if (targetItem.isObjectRef()) {
        diagnostics.error(
            targetRef.span(),
            "USAGE OBJECT REFERENCE item '"
                + targetItem.cobolName()
                + "' cannot be modified by MOVE; use SET");
        continue;
      }
      if (sourceUnknown) {
        continue;
      }
      if (stmt.source() instanceof FunctionCall) {
        if (targetItem.isNumeric() || targetItem.isNumericEdited()) {
          if (fnSourceKind != ExprKind.NUMERIC) {
            diagnostics.error(
                targetRef.span(),
                "Cannot MOVE non-numeric FUNCTION result to numeric target '"
                    + targetItem.cobolName()
                    + "'");
          }
        }
        continue;
      }
      validateMoveCompatibility(
          stmt.source(),
          sourceItem,
          srcRefMod,
          targetItem,
          targetRef.hasRefMod(),
          targetRef.span());
    }
  }

  private static void collectCorrespondingPairs(
      ResolvedDataItem srcGroup,
      ResolvedDataItem dstGroup,
      IdentifierRef dstRef,
      boolean numericOnly,
      List<AnalyzedProgram.CorrespondingPair> out) {
    Map<String, ResolvedDataItem> dstByKey = new LinkedHashMap<>();
    for (ResolvedDataItem child : dstGroup.children()) {
      if (child.isFiller()
          || child.redefinesTarget() != null
          || child.ast().occurs() != null
          || child.isUsageIndex()) {
        continue;
      }
      dstByKey.put(NamingUtil.canonicalCobolKey(child.ast().name()), child);
    }
    for (ResolvedDataItem srcChild : srcGroup.children()) {
      if (srcChild.isFiller()
          || srcChild.redefinesTarget() != null
          || srcChild.ast().occurs() != null
          || srcChild.isUsageIndex()) {
        continue;
      }
      String key = NamingUtil.canonicalCobolKey(srcChild.ast().name());
      ResolvedDataItem dstChild = dstByKey.get(key);
      if (dstChild == null) {
        continue;
      }
      if (srcChild.isGroup() && dstChild.isGroup()) {
        collectCorrespondingPairs(srcChild, dstChild, dstRef, numericOnly, out);
      } else if (!srcChild.isGroup() && !dstChild.isGroup()) {
        if (!numericOnly || (srcChild.isNumeric() && dstChild.isNumeric())) {
          out.add(new AnalyzedProgram.CorrespondingPair(srcChild, dstChild, dstRef));
        }
      }
    }
  }

  private void validateMoveCompatibility(
      Operand source, ResolvedDataItem sourceItem, ResolvedDataItem target, SourceSpan targetSpan) {
    boolean srcRefMod = source instanceof IdentifierRef r && r.hasRefMod();
    validateMoveCompatibility(source, sourceItem, srcRefMod, target, false, targetSpan);
  }

  private void validateMoveCompatibility(
      Operand source,
      ResolvedDataItem sourceItem,
      boolean srcRefMod,
      ResolvedDataItem target,
      boolean dstRefMod,
      SourceSpan targetSpan) {
    if (dstRefMod
        || target.isGroup()
        || (sourceItem != null && (sourceItem.isGroup() || srcRefMod))) {
      if (dstRefMod && target.isNumeric()) {
        return; // already rejected in resolveRefInternal
      }
      if (target.isNumeric() && !dstRefMod) {
        if (srcRefMod) {
          diagnostics.error(
              targetSpan,
              "Cannot MOVE reference-modified item to numeric target '" + target.cobolName() + "'");
        }
        return;
      }
      if (source instanceof NumericLiteral num && num.raw().indexOf('.') >= 0) {
        diagnostics.error(
            targetSpan,
            "Cannot MOVE fractional numeric literal "
                + num.raw()
                + " to alphanumeric target '"
                + target.cobolName()
                + "'");
      }
      return;
    }
    if (target.isNumeric()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (!sourceItem.isNumeric() && !sourceItem.isNumericEdited()) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE non-numeric data item '"
                    + sourceItem.cobolName()
                    + "' to numeric target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num -> {}
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE " + fig.kind() + " to numeric target '" + target.cobolName() + "'");
          }
        }
        case StringLiteral str ->
            diagnostics.error(
                targetSpan,
                "Cannot MOVE string literal to numeric target '" + target.cobolName() + "'");
        case FunctionCall ignored -> {}
      }
    } else if (target.isNumericEdited()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (!sourceItem.isNumeric() && !sourceItem.isNumericEdited()) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE non-numeric data item '"
                    + sourceItem.cobolName()
                    + "' to numeric-edited target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num -> {}
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE "
                    + fig.kind()
                    + " to numeric-edited target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case StringLiteral str ->
            diagnostics.error(
                targetSpan,
                "Cannot MOVE string literal to numeric-edited target '" + target.cobolName() + "'");
        case FunctionCall ignored -> {}
      }
    } else if (target.isAlphanumeric() || target.isAlphanumericEdited()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (sourceItem.isNumeric() && !isIntegerNumeric(sourceItem)) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE non-integer numeric data item '"
                    + sourceItem.cobolName()
                    + "' to alphanumeric target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num -> {
          if (num.raw().indexOf('.') >= 0) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE fractional numeric literal "
                    + num.raw()
                    + " to alphanumeric target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case FigurativeLiteral fig -> {}
        case StringLiteral str -> {}
        case FunctionCall ignored -> {}
      }
    } else {
      switch (source) {
        case IdentifierRef ref -> {
          if (sourceItem.isNumeric() || sourceItem.isNumericEdited()) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE numeric data item '"
                    + sourceItem.cobolName()
                    + "' to alphabetic target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            diagnostics.error(
                targetSpan,
                "Cannot MOVE numeric literal "
                    + num.raw()
                    + " to alphabetic target '"
                    + target.cobolName()
                    + "'");
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE
              && !(fig.kind() == FigurativeKind.ALL && isAlphabeticString(fig.allLiteral()))) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE " + fig.kind() + " to alphabetic target '" + target.cobolName() + "'");
          }
        }
        case StringLiteral str -> {
          if (!isAlphabeticString(str.value())) {
            diagnostics.error(
                targetSpan,
                "Cannot MOVE non-alphabetic string literal to alphabetic target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case FunctionCall ignored -> {}
      }
    }
  }

  private void analyzeAdd(AddStmt stmt) {
    if (stmt.corresponding()) {
      if (stmt.addends().size() == 1
          && stmt.toOperands().size() == 1
          && stmt.addends().getFirst() instanceof IdentifierRef srcRef
          && stmt.toOperands().getFirst() instanceof IdentifierRef dstRef) {
        ResolvedDataItem src = resolveDataItemRead(srcRef, "ADD CORRESPONDING");
        ResolvedDataItem dst = resolveDataItemWrite(dstRef, "ADD CORRESPONDING");
        if (src != null && !src.isGroup()) {
          diagnostics.error(
              srcRef.span(), "ADD CORRESPONDING source '" + src.cobolName() + "' must be a group");
        }
        if (dst != null && !dst.isGroup()) {
          diagnostics.error(
              dstRef.span(), "ADD CORRESPONDING target '" + dst.cobolName() + "' must be a group");
        }
        if (src != null && src.isGroup() && dst != null && dst.isGroup()) {
          List<AnalyzedProgram.CorrespondingPair> pairs = new ArrayList<>();
          collectCorrespondingPairs(src, dst, dstRef, true, pairs);
          correspondingPairs.put(stmt, pairs);
        }
      }
      analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
      return;
    }
    if (stmt.addends().isEmpty()) {
      diagnostics.error(stmt.span(), "ADD requires at least one addend");
    }
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.toOperands().isEmpty()) {
        diagnostics.error(stmt.span(), "ADD without GIVING requires at least one TO target");
      }
      for (Operand addend : stmt.addends()) {
        validateNumericOperand(addend, "ADD");
      }
      for (Operand toOperand : stmt.toOperands()) {
        validateNumericTargetOperand(toOperand, "ADD");
      }
    } else {
      if (stmt.toOperands().isEmpty() && !stmt.addends().isEmpty() && stmt.addends().size() < 2) {
        diagnostics.error(stmt.span(), "ADD ... GIVING without TO requires at least two addends");
      }
      if (stmt.toOperands().size() > 1) {
        diagnostics.error(
            stmt.toOperands().get(1).span(), "ADD ... TO ... GIVING allows at most one TO operand");
      }
      checkNoRoundedWithGiving(stmt.toOperands(), stmt.toRounded());
      for (Operand addend : stmt.addends()) {
        validateNumericOperand(addend, "ADD");
      }
      for (Operand toOperand : stmt.toOperands()) {
        validateNumericOperand(toOperand, "ADD");
      }
      for (ArithmeticTarget target : stmt.givingTargets()) {
        validateNumericOrEditedTarget(target.target(), "ADD");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeSubtract(SubtractStmt stmt) {
    if (stmt.corresponding()) {
      if (stmt.subtrahends().size() == 1
          && stmt.fromOperands().size() == 1
          && stmt.subtrahends().getFirst() instanceof IdentifierRef srcRef
          && stmt.fromOperands().getFirst() instanceof IdentifierRef dstRef) {
        ResolvedDataItem src = resolveDataItemRead(srcRef, "SUBTRACT CORRESPONDING");
        ResolvedDataItem dst = resolveDataItemWrite(dstRef, "SUBTRACT CORRESPONDING");
        if (src != null && !src.isGroup()) {
          diagnostics.error(
              srcRef.span(),
              "SUBTRACT CORRESPONDING source '" + src.cobolName() + "' must be a group");
        }
        if (dst != null && !dst.isGroup()) {
          diagnostics.error(
              dstRef.span(),
              "SUBTRACT CORRESPONDING target '" + dst.cobolName() + "' must be a group");
        }
        if (src != null && src.isGroup() && dst != null && dst.isGroup()) {
          List<AnalyzedProgram.CorrespondingPair> pairs = new ArrayList<>();
          collectCorrespondingPairs(src, dst, dstRef, true, pairs);
          correspondingPairs.put(stmt, pairs);
        }
      }
      analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
      return;
    }
    if (stmt.subtrahends().isEmpty()) {
      diagnostics.error(stmt.span(), "SUBTRACT requires at least one subtrahend");
    }
    if (stmt.fromOperands().isEmpty()) {
      diagnostics.error(stmt.span(), "SUBTRACT requires at least one FROM operand");
    }
    for (Operand subtrahend : stmt.subtrahends()) {
      validateNumericOperand(subtrahend, "SUBTRACT");
    }
    if (stmt.givingTargets().isEmpty()) {
      for (Operand fromOperand : stmt.fromOperands()) {
        validateNumericTargetOperand(fromOperand, "SUBTRACT");
      }
    } else {
      if (stmt.fromOperands().size() > 1) {
        diagnostics.error(
            stmt.fromOperands().get(1).span(),
            "SUBTRACT ... FROM ... GIVING allows only one FROM operand");
      }
      checkNoRoundedWithGiving(stmt.fromOperands(), stmt.fromRounded());
      for (Operand fromOperand : stmt.fromOperands()) {
        validateNumericOperand(fromOperand, "SUBTRACT");
      }
      for (ArithmeticTarget target : stmt.givingTargets()) {
        validateNumericOrEditedTarget(target.target(), "SUBTRACT");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeMultiply(MultiplyStmt stmt) {
    if (stmt.byOperands().isEmpty()) {
      diagnostics.error(stmt.span(), "MULTIPLY requires at least one BY operand");
    }
    validateNumericOperand(stmt.factor(), "MULTIPLY");
    if (stmt.givingTargets().isEmpty()) {
      for (Operand byOperand : stmt.byOperands()) {
        validateNumericTargetOperand(byOperand, "MULTIPLY");
      }
    } else {
      if (stmt.byOperands().size() > 1) {
        diagnostics.error(
            stmt.byOperands().get(1).span(),
            "MULTIPLY ... BY ... GIVING allows only one BY operand");
      }
      checkNoRoundedWithGiving(stmt.byOperands(), stmt.byRounded());
      for (Operand byOperand : stmt.byOperands()) {
        validateNumericOperand(byOperand, "MULTIPLY");
      }
      for (ArithmeticTarget target : stmt.givingTargets()) {
        validateNumericOrEditedTarget(target.target(), "MULTIPLY");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeDivide(DivideStmt stmt) {
    if (stmt.secondOperands().isEmpty()) {
      diagnostics.error(
          stmt.span(), "DIVIDE requires at least one " + stmt.form().name() + " operand");
    }
    validateNumericOperand(stmt.first(), "DIVIDE");
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.form() == DivideForm.BY) {
        diagnostics.error(stmt.span(), "DIVIDE ... BY requires a GIVING clause");
        for (Operand second : stmt.secondOperands()) {
          validateNumericOperand(second, "DIVIDE");
        }
      } else {
        for (Operand second : stmt.secondOperands()) {
          validateNumericTargetOperand(second, "DIVIDE");
        }
      }
      if (stmt.remainderTarget() != null) {
        diagnostics.error(
            stmt.remainderTarget().span(), "DIVIDE ... REMAINDER requires a GIVING clause");
        validateNumericTarget(stmt.remainderTarget(), "DIVIDE");
      }
    } else {
      if (stmt.secondOperands().size() > 1) {
        diagnostics.error(
            stmt.secondOperands().get(1).span(),
            "DIVIDE ... GIVING allows only one " + stmt.form().name() + " operand");
      }
      checkNoRoundedWithGiving(stmt.secondOperands(), stmt.secondRounded());
      for (Operand second : stmt.secondOperands()) {
        validateNumericOperand(second, "DIVIDE");
      }
      for (ArithmeticTarget target : stmt.givingTargets()) {
        validateNumericOrEditedTarget(target.target(), "DIVIDE");
      }
      if (stmt.remainderTarget() != null) {
        if (stmt.givingTargets().size() > 1) {
          diagnostics.error(
              stmt.remainderTarget().span(),
              "DIVIDE ... REMAINDER is only valid with a single GIVING target");
        }
        validateNumericOrEditedTarget(stmt.remainderTarget(), "DIVIDE");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeCompute(ComputeStmt stmt) {
    if (stmt.targets().isEmpty()) {
      diagnostics.error(stmt.span(), "COMPUTE requires at least one target");
    }
    for (ArithmeticTarget target : stmt.targets()) {
      validateNumericOrEditedTarget(target.target(), "COMPUTE");
    }
    ExprKind exprKind = analyzeExpr(stmt.expression());
    if (exprKind != ExprKind.UNKNOWN && !isNumericOrZero(exprKind)) {
      diagnostics.error(stmt.expression().span(), "COMPUTE expression must be numeric");
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void checkNoRoundedWithGiving(List<Operand> operands, List<Boolean> roundedFlags) {
    for (int i = 0; i < roundedFlags.size(); i++) {
      if (roundedFlags.get(i)) {
        diagnostics.error(
            operands.get(i).span(),
            "ROUNDED is not allowed on non-target operand when GIVING is specified");
      }
    }
  }

  private void analyzeSizeErrorClauses(
      List<Statement> onSizeError, List<Statement> notOnSizeError) {
    analyzeStatements(onSizeError);
    analyzeStatements(notOnSizeError);
  }

  private void analyzeAccept(AcceptStmt stmt) {
    ResolvedDataItem target = resolveDataItemWrite(stmt.target(), "ACCEPT");
    if (stmt.source() == AcceptSource.ENVIRONMENT && stmt.environmentName() != null) {
      ExprKind envKind = analyzeOperand(stmt.environmentName());
      if (envKind == ExprKind.NUMERIC
          || envKind == ExprKind.ZERO_FIGURATIVE
          || envKind == ExprKind.NULL_FIGURATIVE
          || envKind == ExprKind.OBJECT_REF) {
        diagnostics.error(
            stmt.environmentName().span(),
            "ACCEPT FROM ENVIRONMENT variable name must be alphanumeric or string literal");
      }
    }
    if (target == null) {
      return;
    }
    if (target.isObjectRef()) {
      diagnostics.error(
          stmt.target().span(),
          "OBJECT REFERENCE item '" + target.cobolName() + "' cannot be used in ACCEPT");
      return;
    }
    boolean stringSource =
        stmt.source() == AcceptSource.STDIN
            || stmt.source() == AcceptSource.COMMAND_LINE
            || stmt.source() == AcceptSource.ENVIRONMENT_VALUE
            || stmt.source() == AcceptSource.ENVIRONMENT;
    if (!stringSource && target.isAlphabetic()) {
      diagnostics.error(
          stmt.target().span(),
          "Cannot ACCEPT "
              + formatAcceptSource(stmt.source())
              + " into alphabetic data item '"
              + target.cobolName()
              + "'");
    }
  }

  private void analyzeSet(SetStmt stmt) {
    switch (stmt) {
      case SetStmt.ToTrue toTrue -> {
        for (IdentifierRef target : toTrue.targets()) {
          ResolvedRef ref = resolveRef(target);
          if (ref == null) {
            continue;
          }
          if (!(ref instanceof ResolvedRef.ConditionNameRef)) {
            diagnostics.error(
                target.span(),
                "SET ... TO TRUE target '" + target.name() + "' must be a level 88 condition name");
          }
        }
      }
      case SetStmt.ToValue toValue -> {
        // Resolve source operand first.
        ResolvedRef srcRef = null;
        boolean srcIsIndex = false;
        boolean srcIsInt = false;
        boolean srcIsObjectRef = false;
        boolean srcIsNull = false;
        ResolvedDataItem srcObjectItem = null;
        boolean srcOk = true;
        switch (toValue.value()) {
          case IdentifierRef idRef -> {
            srcRef = resolveRef(idRef);
            if (srcRef == null) {
              srcOk = false;
            } else if (srcRef instanceof ResolvedRef.IndexNameRef) {
              srcIsIndex = true;
            } else if (srcRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (item.isObjectRef()) {
                srcIsObjectRef = true;
                srcObjectItem = item;
              } else if (item.isUsageIndex()) {
                srcIsIndex = true;
              } else if (isIntegerNumeric(item)) {
                srcIsInt = true;
              } else {
                diagnostics.error(
                    idRef.span(),
                    "SET ... TO source '"
                        + item.cobolName()
                        + "' must be an index name, object reference, or integer numeric item");
                srcOk = false;
              }
            } else {
              diagnostics.error(
                  idRef.span(),
                  "Condition name '" + idRef.name() + "' cannot be used in SET ... TO");
              srcOk = false;
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              diagnostics.error(num.span(), "SET ... TO literal must be an integer");
              srcOk = false;
            } else {
              srcIsInt = true;
            }
          }
          case FigurativeLiteral fig -> {
            if (fig.kind() == FigurativeKind.ZERO) {
              srcIsInt = true;
            } else if (fig.kind() == FigurativeKind.NULL) {
              srcIsNull = true;
            } else {
              diagnostics.error(fig.span(), "SET ... TO source cannot be " + fig.kind());
              srcOk = false;
            }
          }
          case StringLiteral str -> {
            diagnostics.error(str.span(), "SET ... TO source cannot be a string literal");
            srcOk = false;
          }
          case FunctionCall fn -> {
            ExprKind k = analyzeFunctionCall(fn);
            if (k == ExprKind.NUMERIC) {
              srcIsInt = true;
            } else if (k != ExprKind.UNKNOWN) {
              diagnostics.error(fn.span(), "SET ... TO source FUNCTION must be numeric");
              srcOk = false;
            }
          }
        }

        for (IdentifierRef target : toValue.targets()) {
          ResolvedRef tRef = resolveRef(target);
          if (tRef == null || !srcOk) {
            continue;
          }
          if (tRef instanceof ResolvedRef.IndexNameRef) {
            if (!srcIsIndex && !srcIsInt) {
              diagnostics.error(
                  target.span(),
                  "SET index target '" + target.name() + "' requires an integer or index source");
            }
          } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (item.isObjectRef()) {
              if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
                diagnostics.error(target.span(), "Special register EXCEPTION-OBJECT is read-only");
              } else if (!srcIsObjectRef && !srcIsNull) {
                diagnostics.error(
                    target.span(),
                    "SET OBJECT REFERENCE target '"
                        + item.cobolName()
                        + "' requires NULL or an OBJECT REFERENCE source");
              } else if (srcIsObjectRef) {
                Class<?> dstCls = resolveObjectRefClass(item);
                Class<?> srcCls = resolveObjectRefClass(srcObjectItem);
                if (dstCls != null && srcCls != null && !dstCls.isAssignableFrom(srcCls)) {
                  diagnostics.error(
                      target.span(),
                      "Incompatible OBJECT REFERENCE assignment: cannot assign '"
                          + ClasspathResolver.javaSourceTypeName(srcCls)
                          + "' to '"
                          + ClasspathResolver.javaSourceTypeName(dstCls)
                          + "'");
                }
              }
            } else if (srcIsObjectRef || srcIsNull) {
              diagnostics.error(
                  target.span(),
                  "OBJECT REFERENCE or NULL can only be assigned to a USAGE OBJECT REFERENCE"
                      + " target");
            } else if (item.isUsageIndex()) {
              if (!srcIsIndex && !srcIsInt) {
                diagnostics.error(
                    target.span(),
                    "SET USAGE INDEX target '"
                        + item.cobolName()
                        + "' requires an integer or index source");
              }
            } else if (!srcIsIndex) {
              diagnostics.error(
                  target.span(),
                  "SET data item target '" + item.cobolName() + "' requires an index name source");
            } else if (!isIntegerNumeric(item)) {
              diagnostics.error(
                  target.span(),
                  "SET target '" + item.cobolName() + "' must be an integer numeric data item");
            }
          } else {
            diagnostics.error(
                target.span(),
                "SET ... TO target '"
                    + target.name()
                    + "' must be an index name, object reference, or integer numeric data item");
          }
        }
      }
      case SetStmt.UpDownBy upDown -> {
        for (IdentifierRef target : upDown.targets()) {
          ResolvedRef tRef = resolveRef(target);
          if (tRef == null) {
            continue;
          }
          boolean validTarget =
              tRef instanceof ResolvedRef.IndexNameRef
                  || (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                      && item.isUsageIndex());
          if (!validTarget) {
            diagnostics.error(
                target.span(),
                "SET ... "
                    + (upDown.up() ? "UP" : "DOWN")
                    + " BY target '"
                    + target.name()
                    + "' must be an index name or USAGE INDEX item");
          }
        }
        switch (upDown.delta()) {
          case IdentifierRef idRef -> {
            ResolvedRef dRef = resolveRef(idRef);
            if (dRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (!isIntegerNumeric(item)) {
                diagnostics.error(
                    idRef.span(),
                    "SET ... BY operand '"
                        + item.cobolName()
                        + "' must be an integer numeric item");
              }
            } else if (dRef != null) {
              diagnostics.error(
                  idRef.span(),
                  "SET ... BY operand '" + idRef.name() + "' must be an integer numeric item");
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              diagnostics.error(num.span(), "SET ... BY literal must be an integer");
            }
          }
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.ZERO) {
              diagnostics.error(fig.span(), "SET ... BY operand cannot be " + fig.kind());
            }
          }
          case StringLiteral str ->
              diagnostics.error(str.span(), "SET ... BY operand cannot be a string literal");
          case FunctionCall fn -> {
            ExprKind k = analyzeFunctionCall(fn);
            if (k != ExprKind.UNKNOWN && k != ExprKind.NUMERIC) {
              diagnostics.error(fn.span(), "SET ... BY operand FUNCTION must be numeric");
            }
          }
        }
      }
    }
  }

  private void analyzeInitialize(InitializeStmt stmt) {
    for (IdentifierRef target : stmt.targets()) {
      if (target.hasRefMod()) {
        diagnostics.error(target.span(), "INITIALIZE target cannot be reference-modified");
      }
      ResolvedDataItem targetItem = resolveDataItemWrite(target, "INITIALIZE");
      if (targetItem != null && targetItem.isObjectRef()) {
        diagnostics.error(
            target.span(),
            "OBJECT REFERENCE item '" + targetItem.cobolName() + "' cannot be used in INITIALIZE");
      }
    }
    EnumSet<DataCategory> seenCategories = EnumSet.noneOf(DataCategory.class);
    for (InitializeStmt.ReplacingClause clause : stmt.replacing()) {
      if (!seenCategories.add(clause.category())) {
        diagnostics.error(
            clause.span(),
            "Duplicate INITIALIZE REPLACING category '" + clause.category().name() + "'");
      }
      ResolvedDataItem valItem = null;
      boolean valUnknown = false;
      if (clause.value() instanceof IdentifierRef valRef) {
        valItem = resolveDataItemRead(valRef, "INITIALIZE");
        valUnknown = (valItem == null);
      } else if (clause.value() instanceof FunctionCall fn) {
        analyzeFunctionCall(fn);
        continue;
      }
      if (!valUnknown) {
        validateInitializeReplacingOperand(
            clause.category(), clause.value(), valItem, clause.span());
      }
    }
  }

  private void validateInitializeReplacingOperand(
      DataCategory category, Operand value, ResolvedDataItem valItem, SourceSpan span) {
    if (value instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      diagnostics.error(span, "Figurative constant NULL cannot be used in INITIALIZE REPLACING");
      return;
    }
    if (value instanceof IdentifierRef && valItem != null && valItem.isObjectRef()) {
      diagnostics.error(
          span,
          "OBJECT REFERENCE item '"
              + valItem.cobolName()
              + "' cannot be used in INITIALIZE REPLACING");
      return;
    }
    switch (category) {
      case NUMERIC, NUMERIC_EDITED -> {
        switch (value) {
          case IdentifierRef ignored -> {
            if (!valItem.isNumeric() && !valItem.isNumericEdited()) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING "
                      + category.name()
                      + " BY requires a numeric operand, found '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral ignored -> {}
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.ZERO) {
              diagnostics.error(
                  span, "INITIALIZE REPLACING " + category.name() + " BY cannot use " + fig.kind());
            }
          }
          case StringLiteral ignored ->
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING " + category.name() + " BY cannot use string literal");
          case FunctionCall ignored -> {}
        }
      }
      case ALPHANUMERIC, ALPHANUMERIC_EDITED -> {
        switch (value) {
          case IdentifierRef ignored -> {
            if (valItem.isNumeric() && !isIntegerNumeric(valItem)) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING "
                      + category.name()
                      + " BY cannot use non-integer numeric item '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING "
                      + category.name()
                      + " BY cannot use fractional numeric literal");
            }
          }
          case FigurativeLiteral ignored -> {}
          case StringLiteral ignored -> {}
          case FunctionCall ignored -> {}
        }
      }
      case ALPHABETIC -> {
        switch (value) {
          case IdentifierRef ignored -> {
            if (valItem.isNumeric()) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHABETIC BY cannot use numeric item '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral ignored ->
              diagnostics.error(
                  span, "INITIALIZE REPLACING ALPHABETIC BY cannot use numeric literal");
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.SPACE) {
              diagnostics.error(
                  span, "INITIALIZE REPLACING ALPHABETIC BY cannot use " + fig.kind());
            }
          }
          case StringLiteral str -> {
            if (!isAlphabeticString(str.value())) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHABETIC BY string literal must contain only ASCII letters and spaces");
            }
          }
          case FunctionCall ignored -> {}
        }
      }
    }
  }

  private void analyzeString(StringStmt stmt) {
    for (StringStmt.SourceGroup group : stmt.sources()) {
      for (Operand op : group.operands()) {
        analyzeOperand(op);
        rejectNullFigurative(op, "STRING");
      }
      if (group.delimiter() != null) {
        analyzeOperand(group.delimiter());
        rejectNullFigurative(group.delimiter(), "STRING");
      }
    }
    ResolvedDataItem intoItem = resolveDataItemWrite(stmt.intoTarget(), "STRING");
    if (intoItem != null && !intoItem.isString() && !intoItem.isGroup()) {
      diagnostics.error(
          stmt.intoTarget().span(),
          "STRING INTO target '" + intoItem.cobolName() + "' must be alphanumeric or group");
    }
    if (stmt.pointer() != null) {
      ResolvedDataItem ptrItem = resolveDataItemWrite(stmt.pointer(), "STRING POINTER");
      if (ptrItem != null && !isIntegerNumeric(ptrItem)) {
        diagnostics.error(
            stmt.pointer().span(),
            "STRING POINTER '" + ptrItem.cobolName() + "' must be an integer numeric item");
      }
    }
    analyzeStatements(stmt.onOverflow());
    analyzeStatements(stmt.notOnOverflow());
  }

  private void analyzeUnstring(UnstringStmt stmt) {
    ResolvedDataItem srcItem = resolveDataItemRead(stmt.source(), "UNSTRING");
    if (srcItem != null && !srcItem.isString() && !srcItem.isGroup()) {
      diagnostics.error(
          stmt.source().span(),
          "UNSTRING source '" + srcItem.cobolName() + "' must be alphanumeric or group");
    }
    for (UnstringStmt.DelimiterSpec spec : stmt.delimiters()) {
      analyzeOperand(spec.value());
      rejectNullFigurative(spec.value(), "UNSTRING");
    }
    for (UnstringStmt.IntoTarget t : stmt.intoTargets()) {
      ResolvedDataItem intoItem = resolveDataItemWrite(t.target(), "UNSTRING INTO");
      if (intoItem != null && intoItem.isObjectRef()) {
        diagnostics.error(
            t.target().span(),
            "OBJECT REFERENCE item '" + intoItem.cobolName() + "' cannot be used in UNSTRING INTO");
      }
      if (t.delimiterIn() != null) {
        if (stmt.delimiters().isEmpty()) {
          diagnostics.error(
              t.delimiterIn().span(), "UNSTRING DELIMITER IN requires a DELIMITED BY clause");
        }
        ResolvedDataItem dItem = resolveDataItemWrite(t.delimiterIn(), "UNSTRING DELIMITER IN");
        if (dItem != null && !dItem.isString() && !dItem.isGroup()) {
          diagnostics.error(
              t.delimiterIn().span(),
              "UNSTRING DELIMITER IN '" + dItem.cobolName() + "' must be alphanumeric");
        }
      }
      if (t.countIn() != null) {
        ResolvedDataItem cItem = resolveDataItemWrite(t.countIn(), "UNSTRING COUNT IN");
        if (cItem != null && !isIntegerNumeric(cItem)) {
          diagnostics.error(
              t.countIn().span(),
              "UNSTRING COUNT IN '" + cItem.cobolName() + "' must be an integer numeric item");
        }
      }
    }
    if (stmt.pointer() != null) {
      ResolvedDataItem ptrItem = resolveDataItemWrite(stmt.pointer(), "UNSTRING POINTER");
      if (ptrItem != null && !isIntegerNumeric(ptrItem)) {
        diagnostics.error(
            stmt.pointer().span(),
            "UNSTRING POINTER '" + ptrItem.cobolName() + "' must be an integer numeric item");
      }
    }
    if (stmt.tallying() != null) {
      ResolvedDataItem talItem = resolveDataItemWrite(stmt.tallying(), "UNSTRING TALLYING");
      if (talItem != null && !isIntegerNumeric(talItem)) {
        diagnostics.error(
            stmt.tallying().span(),
            "UNSTRING TALLYING '" + talItem.cobolName() + "' must be an integer numeric item");
      }
    }
    analyzeStatements(stmt.onOverflow());
    analyzeStatements(stmt.notOnOverflow());
  }

  private void analyzeInspect(InspectStmt stmt) {
    boolean mutating = !stmt.replacements().isEmpty() || stmt.converting() != null;
    ResolvedDataItem target =
        mutating
            ? resolveDataItemWrite(stmt.target(), "INSPECT")
            : resolveDataItemRead(stmt.target(), "INSPECT");
    if (target != null && !target.isString() && !target.isGroup()) {
      diagnostics.error(
          stmt.target().span(),
          "INSPECT target '" + target.cobolName() + "' must be alphanumeric, alphabetic, or group");
    }
    for (InspectStmt.TallyClause clause : stmt.tallies()) {
      ResolvedDataItem cnt = resolveDataItemWrite(clause.counter(), "INSPECT TALLYING");
      if (cnt != null && !cnt.isNumeric()) {
        diagnostics.error(
            clause.counter().span(),
            "INSPECT TALLYING counter '" + cnt.cobolName() + "' must be numeric");
      }
      for (InspectStmt.TallyRule rule : clause.rules()) {
        if (rule.pattern() != null) {
          analyzeOperand(rule.pattern());
          rejectNullFigurative(rule.pattern(), "INSPECT");
        }
        validateInspectBounds(rule.bounds());
      }
    }
    for (InspectStmt.ReplaceRule rule : stmt.replacements()) {
      if (rule.pattern() != null) {
        analyzeOperand(rule.pattern());
        rejectNullFigurative(rule.pattern(), "INSPECT");
      }
      analyzeOperand(rule.replacement());
      rejectNullFigurative(rule.replacement(), "INSPECT");
      if (rule.mode() == InspectStmt.ReplaceMode.CHARACTERS) {
        Integer replLen = staticOperandLength(rule.replacement());
        if (replLen != null && replLen != 1) {
          diagnostics.error(
              rule.replacement().span(),
              "INSPECT REPLACING CHARACTERS replacement must have length 1");
        }
      } else {
        Integer patLen = staticOperandLength(rule.pattern());
        Integer replLen = staticOperandLength(rule.replacement());
        if (patLen != null
            && replLen != null
            && !(rule.replacement() instanceof FigurativeLiteral)
            && !patLen.equals(replLen)) {
          diagnostics.error(
              rule.span(),
              "INSPECT REPLACING pattern and replacement must have equal length ("
                  + patLen
                  + " vs "
                  + replLen
                  + ")");
        }
      }
      validateInspectBounds(rule.bounds());
    }
    if (stmt.converting() != null) {
      InspectStmt.ConvertingClause conv = stmt.converting();
      analyzeOperand(conv.from());
      rejectNullFigurative(conv.from(), "INSPECT");
      analyzeOperand(conv.to());
      rejectNullFigurative(conv.to(), "INSPECT");
      Integer fromLen = staticOperandLength(conv.from());
      Integer toLen = staticOperandLength(conv.to());
      if (fromLen != null
          && toLen != null
          && !(conv.to() instanceof FigurativeLiteral)
          && !fromLen.equals(toLen)) {
        diagnostics.error(
            conv.span(),
            "INSPECT CONVERTING FROM and TO must have equal length ("
                + fromLen
                + " vs "
                + toLen
                + ")");
      }
      validateInspectBounds(conv.bounds());
    }
  }

  private void validateInspectBounds(List<InspectStmt.BoundClause> bounds) {
    boolean seenBefore = false;
    boolean seenAfter = false;
    for (InspectStmt.BoundClause b : bounds) {
      analyzeOperand(b.delimiter());
      rejectNullFigurative(b.delimiter(), "INSPECT");
      if (b.kind() == InspectStmt.BoundKind.BEFORE) {
        if (seenBefore) {
          diagnostics.error(b.span(), "Duplicate BEFORE clause in INSPECT");
        }
        seenBefore = true;
      } else {
        if (seenAfter) {
          diagnostics.error(b.span(), "Duplicate AFTER clause in INSPECT");
        }
        seenAfter = true;
      }
    }
  }

  private void rejectNullFigurative(Operand op, String context) {
    if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      diagnostics.error(fig.span(), "Figurative constant NULL cannot be used in " + context);
    }
  }

  private Integer staticOperandLength(Operand op) {
    if (op instanceof StringLiteral s) {
      return s.value().length();
    }
    if (op instanceof FigurativeLiteral fig) {
      return fig.kind() == FigurativeKind.ALL ? fig.allLiteral().length() : 1;
    }
    if (op instanceof IdentifierRef ref && !ref.hasRefMod()) {
      ResolvedRef r = resolvedRefs.get(ref);
      if (r instanceof ResolvedRef.DataItemRef(ResolvedDataItem item) && item.isString()) {
        return item.length();
      }
    }
    return null;
  }

  private void analyzeSearch(SearchStmt stmt) {
    for (Expr sub : stmt.table().subscripts()) {
      ExprKind k = analyzeExpr(sub);
      if (k != ExprKind.UNKNOWN && !isNumericOrZero(k)) {
        diagnostics.error(sub.span(), "Subscript expression must be numeric");
      }
    }
    ResolvedRef resolvedTable = resolveRefInternal(stmt.table(), false);
    ResolvedDataItem tableItem = null;
    OccursDimension tableDim = null;
    ResolvedIndexName primaryIndex = null;

    if (resolvedTable instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      tableItem = item;
      if (item.ast().occurs() == null) {
        diagnostics.error(
            stmt.table().span(),
            "SEARCH target '" + item.cobolName() + "' must have an OCCURS clause");
      } else {
        int expectedOuterSubs = item.dimensions().size() - 1;
        if (stmt.table().subscripts().size() != expectedOuterSubs) {
          diagnostics.error(
              stmt.table().span(),
              "SEARCH target '"
                  + item.cobolName()
                  + "' expects "
                  + expectedOuterSubs
                  + " outer subscript(s), found "
                  + stmt.table().subscripts().size());
        }
        tableDim = item.dimensions().getLast();
        if (item.ast().occurs().indexedBy().isEmpty()) {
          diagnostics.error(
              stmt.table().span(),
              "SEARCH target '" + item.cobolName() + "' must have an INDEXED BY clause");
        } else {
          String firstIdxName = item.ast().occurs().indexedBy().getFirst();
          SymbolTable.ResolutionResult idxRes = symbols.resolve(firstIdxName, List.of());
          if (idxRes
              instanceof
              SymbolTable.ResolutionResult.Found(ResolvedRef.IndexNameRef(ResolvedIndexName idx))) {
            primaryIndex = idx;
          }
        }
      }
    } else if (resolvedTable != null) {
      diagnostics.error(
          stmt.table().span(), "SEARCH target '" + stmt.table().name() + "' must be a table item");
    }

    if (stmt.varying() != null) {
      if (stmt.all()) {
        diagnostics.error(stmt.varying().span(), "VARYING is not allowed with SEARCH ALL");
      } else {
        ResolvedRef vRef = resolveRef(stmt.varying());
        if (vRef instanceof ResolvedRef.IndexNameRef) {
          // valid
        } else if (vRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem vItem)) {
          if (!vItem.isUsageIndex() && !isIntegerNumeric(vItem)) {
            diagnostics.error(
                stmt.varying().span(),
                "SEARCH VARYING '"
                    + vItem.cobolName()
                    + "' must be an index name, USAGE INDEX, or integer numeric item");
          }
        } else if (vRef != null) {
          diagnostics.error(
              stmt.varying().span(),
              "SEARCH VARYING '" + stmt.varying().name() + "' must be an index or integer item");
        }
      }
    }

    analyzeStatements(stmt.atEnd());
    for (SearchStmt.WhenClause wc : stmt.whenClauses()) {
      analyzeCondition(wc.condition());
      analyzeStatements(wc.statements());
    }

    List<AnalyzedProgram.SearchKeyMatch> keyMatches = new ArrayList<>();
    if (stmt.all()) {
      if (stmt.whenClauses().size() != 1) {
        diagnostics.error(stmt.span(), "SEARCH ALL must have exactly one WHEN clause");
      }
      if (tableDim != null) {
        if (tableDim.keys().isEmpty()) {
          diagnostics.error(
              stmt.table().span(),
              "SEARCH ALL target '"
                  + tableItem.cobolName()
                  + "' requires an OCCURS ASCENDING/DESCENDING KEY clause");
        } else if (!stmt.whenClauses().isEmpty()) {
          List<ComparisonCondition> conjuncts = new ArrayList<>();
          if (!collectSearchAllConjuncts(stmt.whenClauses().getFirst().condition(), conjuncts)) {
            diagnostics.error(
                stmt.whenClauses().getFirst().condition().span(),
                "SEARCH ALL WHEN condition must be an AND-conjunction of '=' key comparisons");
          } else {
            Map<ResolvedDataItem, Boolean> declaredKeys = new IdentityHashMap<>();
            for (OccursDimension.ResolvedOccursKey key : tableDim.keys()) {
              declaredKeys.put(key.keyItem(), Boolean.TRUE);
            }
            Map<ResolvedDataItem, Expr> matchedByKey = new IdentityHashMap<>();
            boolean hasConjunctError = false;
            for (ComparisonCondition cmp : conjuncts) {
              if (cmp.negated() || cmp.op() != ComparisonOp.EQ) {
                diagnostics.error(
                    cmp.span(), "SEARCH ALL WHEN condition only supports '=' comparisons");
                hasConjunctError = true;
                continue;
              }
              ResolvedDataItem leftKey = extractSearchKeyItem(cmp.left(), tableItem);
              ResolvedDataItem rightKey = extractSearchKeyItem(cmp.right(), tableItem);
              ResolvedDataItem matchedKey;
              Expr valExpr;
              if (leftKey != null && rightKey == null) {
                matchedKey = leftKey;
                valExpr = cmp.right();
              } else if (rightKey != null && leftKey == null) {
                matchedKey = rightKey;
                valExpr = cmp.left();
              } else {
                diagnostics.error(
                    cmp.span(),
                    "SEARCH ALL WHEN comparison must compare a table KEY item against a search value");
                hasConjunctError = true;
                continue;
              }
              if (!declaredKeys.containsKey(matchedKey)) {
                diagnostics.error(
                    cmp.span(),
                    "SEARCH ALL WHEN condition references '"
                        + matchedKey.cobolName()
                        + "', which is not a declared OCCURS KEY of '"
                        + tableItem.cobolName()
                        + "'");
                hasConjunctError = true;
                continue;
              }
              if (matchedByKey.containsKey(matchedKey)) {
                diagnostics.error(
                    cmp.span(),
                    "Duplicate SEARCH ALL WHEN comparison for KEY '"
                        + matchedKey.cobolName()
                        + "'");
                hasConjunctError = true;
                continue;
              }
              matchedByKey.put(matchedKey, valExpr);
            }
            for (OccursDimension.ResolvedOccursKey key : tableDim.keys()) {
              Expr val = matchedByKey.get(key.keyItem());
              if (val != null) {
                keyMatches.add(new AnalyzedProgram.SearchKeyMatch(key, val));
              } else {
                break;
              }
            }
            if (!hasConjunctError) {
              if (keyMatches.isEmpty()) {
                diagnostics.error(
                    stmt.whenClauses().getFirst().condition().span(),
                    "SEARCH ALL WHEN condition must match the primary KEY of '"
                        + tableItem.cobolName()
                        + "'");
              } else if (keyMatches.size() != conjuncts.size()) {
                diagnostics.error(
                    stmt.whenClauses().getFirst().condition().span(),
                    "SEARCH ALL WHEN condition must match a contiguous prefix of declared OCCURS KEYs of '"
                        + tableItem.cobolName()
                        + "'");
              }
            }
          }
        }
      }
    }

    if (tableItem != null && tableDim != null && primaryIndex != null) {
      resolvedSearches.put(
          stmt, new AnalyzedProgram.ResolvedSearch(tableItem, tableDim, primaryIndex, keyMatches));
    }
  }

  private static boolean collectSearchAllConjuncts(Condition cond, List<ComparisonCondition> out) {
    if (cond instanceof ComparisonCondition cmp) {
      out.add(cmp);
      return true;
    }
    if (cond instanceof LogicalCondition lc && lc.op() == LogicalOp.AND) {
      return collectSearchAllConjuncts(lc.left(), out)
          && collectSearchAllConjuncts(lc.right(), out);
    }
    return false;
  }

  private ResolvedDataItem extractSearchKeyItem(Expr expr, ResolvedDataItem tableItem) {
    if (!(expr instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored))) {
      return null;
    }
    ResolvedRef r = resolvedRefs.get(ref);
    if (r instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
        && isAncestorOrSelf(tableItem, item)) {
      return item;
    }
    return null;
  }

  private ExprKind analyzeFunctionCall(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    List<ExprKind> argKinds = new ArrayList<>(fn.arguments().size());
    for (Expr arg : fn.arguments()) {
      ExprKind kind = analyzeExpr(arg);
      if (kind == ExprKind.NULL_FIGURATIVE || kind == ExprKind.OBJECT_REF) {
        diagnostics.error(
            arg.span(),
            (kind == ExprKind.NULL_FIGURATIVE ? "Figurative constant NULL" : "OBJECT REFERENCE")
                + " cannot be passed as an argument to FUNCTION "
                + name);
        argKinds.add(ExprKind.UNKNOWN);
      } else {
        argKinds.add(kind);
      }
    }
    if (fn.hasRefMod()) {
      ExprKind startKind = analyzeExpr(fn.refMod().start());
      if (startKind != ExprKind.UNKNOWN && !isNumericOrZero(startKind)) {
        diagnostics.error(
            fn.refMod().start().span(), "Reference modification start position must be numeric");
      }
      if (fn.refMod().length() != null) {
        ExprKind lenKind = analyzeExpr(fn.refMod().length());
        if (lenKind != ExprKind.UNKNOWN && !isNumericOrZero(lenKind)) {
          diagnostics.error(
              fn.refMod().length().span(), "Reference modification length must be numeric");
        }
      }
    }

    ExprKind resultKind =
        switch (name) {
          case "LENGTH" -> {
            if (fn.arguments().size() != 1) {
              diagnostics.error(fn.span(), "FUNCTION LENGTH requires exactly 1 argument");
            }
            yield ExprKind.NUMERIC;
          }
          case "TRIM", "UPPER-CASE", "LOWER-CASE", "REVERSE" -> {
            if (fn.arguments().size() != 1) {
              diagnostics.error(fn.span(), "FUNCTION " + name + " requires exactly 1 argument");
            }
            yield ExprKind.ALPHANUMERIC;
          }
          case "CURRENT-DATE" -> {
            if (!fn.arguments().isEmpty()) {
              diagnostics.error(fn.span(), "FUNCTION CURRENT-DATE takes no arguments");
            }
            yield ExprKind.ALPHANUMERIC;
          }
          case "NUMVAL" -> {
            if (fn.arguments().size() != 1) {
              diagnostics.error(fn.span(), "FUNCTION NUMVAL requires exactly 1 argument");
            }
            yield ExprKind.NUMERIC;
          }
          case "NUMVAL-C" -> {
            if (fn.arguments().isEmpty() || fn.arguments().size() > 2) {
              diagnostics.error(fn.span(), "FUNCTION NUMVAL-C requires 1 or 2 arguments");
            }
            yield ExprKind.NUMERIC;
          }
          case "INTEGER" -> {
            if (fn.arguments().size() != 1) {
              diagnostics.error(fn.span(), "FUNCTION INTEGER requires exactly 1 argument");
            } else if (argKinds.getFirst() != ExprKind.UNKNOWN
                && !isNumericOrZero(argKinds.getFirst())) {
              diagnostics.error(
                  fn.arguments().getFirst().span(), "FUNCTION INTEGER argument must be numeric");
            }
            yield ExprKind.NUMERIC;
          }
          case "MOD" -> {
            if (fn.arguments().size() != 2) {
              diagnostics.error(fn.span(), "FUNCTION MOD requires exactly 2 arguments");
            } else {
              for (int i = 0; i < 2; i++) {
                if (argKinds.get(i) != ExprKind.UNKNOWN && !isNumericOrZero(argKinds.get(i))) {
                  diagnostics.error(
                      fn.arguments().get(i).span(), "FUNCTION MOD arguments must be numeric");
                }
              }
            }
            yield ExprKind.NUMERIC;
          }
          case "MAX", "MIN" -> {
            if (fn.arguments().isEmpty()) {
              diagnostics.error(fn.span(), "FUNCTION " + name + " requires at least 1 argument");
              yield ExprKind.UNKNOWN;
            }
            boolean anyNumeric = false;
            boolean anyNonNumeric = false;
            for (ExprKind k : argKinds) {
              if (k == ExprKind.NUMERIC) {
                anyNumeric = true;
              } else if (isNonNumeric(k)) {
                anyNonNumeric = true;
              }
            }
            if (anyNumeric && anyNonNumeric) {
              diagnostics.error(
                  fn.span(),
                  "FUNCTION " + name + " arguments must be either all numeric or all alphanumeric");
              yield ExprKind.UNKNOWN;
            }
            yield anyNonNumeric ? ExprKind.ALPHANUMERIC : ExprKind.NUMERIC;
          }
          default -> {
            diagnostics.error(fn.span(), "Unknown intrinsic function '" + fn.name() + "'");
            yield ExprKind.UNKNOWN;
          }
        };

    if (fn.hasRefMod() && resultKind == ExprKind.NUMERIC) {
      diagnostics.error(
          fn.refMod().span(),
          "Reference modification is not allowed on numeric FUNCTION " + fn.name());
    }
    return resultKind;
  }

  private static String formatAcceptSource(AcceptSource source) {
    return switch (source) {
      case STDIN -> "STDIN";
      case DATE -> "DATE";
      case DATE_YYYYMMDD -> "DATE YYYYMMDD";
      case DAY -> "DAY";
      case DAY_YYYYDDD -> "DAY YYYYDDD";
      case DAY_OF_WEEK -> "DAY-OF-WEEK";
      case TIME -> "TIME";
      case COMMAND_LINE -> "COMMAND-LINE";
      case ENVIRONMENT_VALUE -> "ENVIRONMENT-VALUE";
      case ENVIRONMENT -> "ENVIRONMENT";
    };
  }

  private void analyzeIf(IfStmt stmt) {
    analyzeCondition(stmt.condition());
    analyzeStatements(stmt.thenBranch());
    analyzeStatements(stmt.elseBranch());
  }

  private void analyzeCondition(Condition condition) {
    switch (condition) {
      case NotCondition notCond -> analyzeCondition(notCond.inner());
      case LogicalCondition logicalCond -> {
        analyzeCondition(logicalCond.left());
        analyzeCondition(logicalCond.right());
      }
      case ConditionNameCondition condName -> {
        ResolvedRef resolved = resolveRef(condName.conditionName());
        if (resolved != null && !(resolved instanceof ResolvedRef.ConditionNameRef)) {
          diagnostics.error(
              condName.span(),
              "'"
                  + condName.conditionName().name()
                  + "' is not a level 88 condition name and requires a relational comparison");
        }
      }
      case ClassCondition classCond -> {
        ExprKind k = analyzeOperand(classCond.operand());
        if (k != ExprKind.UNKNOWN && classCond.kind() != ClassCondition.ClassKind.NUMERIC) {
          if (k == ExprKind.NUMERIC || k == ExprKind.ZERO_FIGURATIVE) {
            diagnostics.error(
                classCond.span(),
                "ALPHABETIC class condition cannot be applied to a numeric operand");
          }
        }
      }
      case SignCondition signCond -> {
        ExprKind k = analyzeExpr(signCond.operand());
        if (k != ExprKind.UNKNOWN && !isNumericOrZero(k)) {
          diagnostics.error(signCond.span(), "Sign condition requires a numeric operand");
        }
      }
      case ComparisonCondition cmp -> {
        if (cmp.abbreviatedObject()
            && cmp.right() instanceof OperandExpr(IdentifierRef ref, var ignored)
            && !ref.hasRefMod()
            && symbols.resolve(ref.name(), ref.qualifiers())
                instanceof SymbolTable.ResolutionResult.Found(ResolvedRef.ConditionNameRef cnr)) {
          resolveRef(ref);
          break;
        }
        ExprKind leftKind = analyzeExpr(cmp.left());
        ExprKind rightKind = analyzeExpr(cmp.right());
        if (!areComparable(leftKind, rightKind)) {
          diagnostics.error(
              cmp.span(),
              "Incompatible types in comparison: cannot compare "
                  + describeExprKind(leftKind)
                  + " with "
                  + describeExprKind(rightKind));
        } else if ((leftKind == ExprKind.OBJECT_REF
                || leftKind == ExprKind.NULL_FIGURATIVE
                || rightKind == ExprKind.OBJECT_REF
                || rightKind == ExprKind.NULL_FIGURATIVE)
            && cmp.op() != ComparisonOp.EQ) {
          diagnostics.error(
              cmp.span(), "Object reference comparison only supports '=' and 'NOT ='");
        }
      }
    }
  }

  private ExprKind analyzeExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr operandExpr -> analyzeOperand(operandExpr.operand());
      case UnaryExpr unaryExpr -> {
        ExprKind inner = analyzeExpr(unaryExpr.operand());
        if (inner == ExprKind.UNKNOWN) {
          yield ExprKind.UNKNOWN;
        }
        if (!isNumericOrZero(inner)) {
          diagnostics.error(
              unaryExpr.operand().span(), "Unary operator requires a numeric operand");
          yield ExprKind.UNKNOWN;
        }
        yield ExprKind.NUMERIC;
      }
      case BinaryExpr binaryExpr -> {
        ExprKind leftKind = analyzeExpr(binaryExpr.left());
        ExprKind rightKind = analyzeExpr(binaryExpr.right());
        boolean ok = true;
        if (leftKind == ExprKind.UNKNOWN) {
          ok = false;
        } else if (!isNumericOrZero(leftKind)) {
          diagnostics.error(
              binaryExpr.left().span(), "Arithmetic operator requires a numeric left operand");
          ok = false;
        }
        if (rightKind == ExprKind.UNKNOWN) {
          ok = false;
        } else if (!isNumericOrZero(rightKind)) {
          diagnostics.error(
              binaryExpr.right().span(), "Arithmetic operator requires a numeric right operand");
          ok = false;
        }
        yield ok ? ExprKind.NUMERIC : ExprKind.UNKNOWN;
      }
    };
  }

  private ExprKind analyzeOperand(Operand operand) {
    return switch (operand) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved == null) {
          yield ExprKind.UNKNOWN;
        }
        if (ref.hasRefMod()) {
          yield ExprKind.ALPHANUMERIC;
        }
        yield switch (resolved) {
          case ResolvedRef.IndexNameRef ignored -> ExprKind.NUMERIC;
          case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) -> {
            diagnostics.error(
                ref.span(),
                "Condition name '" + cond.cobolName() + "' cannot be used as a value operand");
            yield ExprKind.UNKNOWN;
          }
          case ResolvedRef.DataItemRef(ResolvedDataItem item) -> {
            if (item.isObjectRef()) {
              yield ExprKind.OBJECT_REF;
            }
            if (item.isAlphabetic()) {
              yield ExprKind.ALPHABETIC;
            }
            if (item.isAlphanumeric() || item.isEdited()) {
              yield ExprKind.ALPHANUMERIC;
            }
            yield ExprKind.NUMERIC;
          }
        };
      }
      case NumericLiteral num -> ExprKind.NUMERIC;
      case StringLiteral str -> ExprKind.STRING_LITERAL;
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.ZERO) {
          yield ExprKind.ZERO_FIGURATIVE;
        }
        if (fig.kind() == FigurativeKind.NULL) {
          yield ExprKind.NULL_FIGURATIVE;
        }
        yield ExprKind.SPACE_FIGURATIVE;
      }
      case FunctionCall fn -> analyzeFunctionCall(fn);
    };
  }

  private void validateNumericOperand(Operand operand, String statementName) {
    switch (operand) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef) {
          return;
        }
        if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          diagnostics.error(
              ref.span(),
              statementName + " operand '" + cond.cobolName() + "' cannot be a condition name");
          return;
        }
        if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && !item.isNumeric()) {
          diagnostics.error(
              ref.span(), statementName + " operand '" + ref.name() + "' must be numeric");
        }
      }
      case NumericLiteral num -> {}
      case FigurativeLiteral fig -> {
        if (fig.kind() != FigurativeKind.ZERO) {
          diagnostics.error(fig.span(), statementName + " operand cannot be " + fig.kind());
        }
      }
      case StringLiteral str ->
          diagnostics.error(str.span(), statementName + " operand cannot be a string literal");
      case FunctionCall fn -> {
        ExprKind k = analyzeFunctionCall(fn);
        if (k != ExprKind.UNKNOWN && k != ExprKind.NUMERIC) {
          diagnostics.error(
              fn.span(), statementName + " operand FUNCTION " + fn.name() + " must be numeric");
        }
      }
    }
  }

  private void validateNumericTargetOperand(Operand operand, String statementName) {
    if (operand instanceof IdentifierRef ref) {
      validateNumericTarget(ref, statementName);
    } else {
      diagnostics.error(
          operand.span(),
          "Target of " + statementName + " must be a numeric identifier, not a literal");
    }
  }

  private void validateNumericTarget(IdentifierRef target, String statementName) {
    ResolvedDataItem item = resolveDataItemWrite(target, statementName);
    if (item != null && !item.isNumeric()) {
      diagnostics.error(
          target.span(), statementName + " target '" + target.name() + "' must be numeric");
    }
  }

  private void validateNumericOrEditedTarget(IdentifierRef target, String statementName) {
    ResolvedDataItem item = resolveDataItemWrite(target, statementName);
    if (item != null && !item.isNumeric() && !item.isNumericEdited()) {
      diagnostics.error(
          target.span(),
          statementName + " target '" + target.name() + "' must be numeric or numeric-edited");
    }
  }

  private ResolvedDataItem resolveDataItemRead(IdentifierRef ref, String statementName) {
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

  private ResolvedDataItem resolveDataItemWrite(IdentifierRef ref, String statementName) {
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

  private ResolvedRef resolveRef(IdentifierRef ref) {
    return resolveRefInternal(ref, true);
  }

  private ResolvedRef resolveRefInternal(IdentifierRef ref, boolean validateSubscripts) {
    // Analyze subscript expressions first so all nested refs are checked and recorded.
    if (validateSubscripts) {
      for (Expr sub : ref.subscripts()) {
        ExprKind subKind = analyzeExpr(sub);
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
        ExprKind startKind = analyzeExpr(ref.refMod().start());
        if (startKind != ExprKind.UNKNOWN && !isNumericOrZero(startKind)) {
          diagnostics.error(
              ref.refMod().start().span(), "Reference modification start position must be numeric");
        }
        if (ref.refMod().length() != null) {
          ExprKind lenKind = analyzeExpr(ref.refMod().length());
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
                if (!item.isGroup() && !item.isString()) {
                  diagnostics.error(
                      ref.refMod().span(),
                      "Reference modification target '"
                          + item.cobolName()
                          + "' must be alphanumeric, alphabetic, edited, or group");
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

  private static boolean areComparable(ExprKind left, ExprKind right) {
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
    if (isNumericOrZero(left) && isNumericOrZero(right)) {
      return true;
    }
    if (isNonNumeric(left) && isNonNumeric(right)) {
      return true;
    }
    return (left == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(right))
        || (right == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(left));
  }

  private static boolean isNumericOrZero(ExprKind kind) {
    return kind == ExprKind.NUMERIC || kind == ExprKind.ZERO_FIGURATIVE;
  }

  private static boolean isNonNumeric(ExprKind kind) {
    return kind == ExprKind.ALPHANUMERIC
        || kind == ExprKind.ALPHABETIC
        || kind == ExprKind.STRING_LITERAL
        || kind == ExprKind.SPACE_FIGURATIVE;
  }

  private static boolean isAlphanumericForZero(ExprKind kind) {
    return kind == ExprKind.ALPHANUMERIC || kind == ExprKind.STRING_LITERAL;
  }

  private static String describeExprKind(ExprKind kind) {
    return switch (kind) {
      case NUMERIC -> "numeric";
      case ALPHANUMERIC -> "alphanumeric";
      case ALPHABETIC -> "alphabetic";
      case STRING_LITERAL -> "string literal";
      case ZERO_FIGURATIVE -> "ZERO";
      case SPACE_FIGURATIVE -> "SPACE";
      case OBJECT_REF -> "object reference";
      case NULL_FIGURATIVE -> "NULL";
      case UNKNOWN -> "unknown";
    };
  }

  private static boolean isIntegerNumeric(ResolvedDataItem item) {
    return item.isNumeric() && !item.isFloatingPoint() && item.fractionalDigits() == 0;
  }

  private static boolean isAlphabeticString(String value) {
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (!((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == ' ')) {
        return false;
      }
    }
    return true;
  }

  private static String formatUsage(Usage usage) {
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
