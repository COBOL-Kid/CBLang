package dev.cblang.semantic;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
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
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.Usage;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.semantic.DataLayoutCalculator.BuildNode;
import dev.cblang.semantic.DataLayoutCalculator.FdBuildGroup;
import dev.cblang.semantic.DataLayoutCalculator.FdLayoutResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
    UNKNOWN
  }

  private final SymbolTable symbols;
  private final Set<String> invalidSymbols;
  private final Set<String> invalidFiles;
  private final DiagnosticBag diagnostics;
  private FileTable files = FileTable.empty();
  private final Map<IdentifierRef, ResolvedRef> resolvedRefs = new IdentityHashMap<>();
  private final Map<ProcedureRef, ProcedureTable.ResolvedProcedure> resolvedProcedures =
      new IdentityHashMap<>();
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

  private SemanticAnalyzer(
      SymbolTable symbols,
      Set<String> invalidSymbols,
      Set<String> invalidFiles,
      DiagnosticBag diagnostics) {
    this.symbols = symbols;
    this.invalidSymbols = invalidSymbols;
    this.invalidFiles = invalidFiles;
    this.diagnostics = diagnostics;
  }

  public static AnalyzedProgram analyze(Program program, DiagnosticBag diagnostics) {
    Objects.requireNonNull(program, "program");
    Objects.requireNonNull(diagnostics, "diagnostics");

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
            fd.fileNameSpan(), "FD '" + fd.fileName() + "' has no matching SELECT in FILE-CONTROL");
        invalidFiles.add(e.getKey());
        recordItemNamesAsInvalid(fd.records(), invalidSymbols);
      }
    }

    // Stage 1b: Stack-based hierarchy construction, level validation, and USAGE inheritance.
    Set<String> rootSiblingKeys = new HashSet<>();
    List<BuildNode> roots =
        buildHierarchy(
            program.workingStorage(), false, rootSiblingKeys, invalidSymbols, diagnostics);
    validateTreeNodes(roots, Usage.DISPLAY, invalidSymbols, diagnostics);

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
      validateTreeNodes(fdRoots, Usage.DISPLAY, invalidSymbols, diagnostics);
      fdGroups.add(new FdBuildGroup(fd.fileName(), fdRoots));
    }

    // Stage 2: Hybrid storage classification, byte layout, REDEFINES, OCCURS, and INDEXED BY.
    DataLayoutCalculator.LayoutResult layout =
        DataLayoutCalculator.compute(
            roots, fdGroups, usedJavaFieldNames, invalidSymbols, diagnostics);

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
        new SemanticAnalyzer(symbols, invalidSymbols, invalidFiles, diagnostics);
    analyzer.resolveOdoDimensions(layout.allItems());
    FileTable fileTable = analyzer.buildFileTable(selectsByKey, layout, usedJavaFieldNames);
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
          fileTable);
    }

    ProcedureTable procedures = analyzer.buildAndAnalyzeProcedures(program, usedJavaFieldNames);
    return new AnalyzedProgram(
        program,
        javaClassName,
        symbols,
        analyzer.resolvedRefs,
        procedures,
        analyzer.resolvedProcedures,
        fileTable);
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
        if (!groupOk) {
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        validateTreeNodes(node.children, effective, invalidSymbols, diagnostics);
      } else {
        PicClause pic = item.pic();
        if (effective == Usage.COMP_1 || effective == Usage.COMP_2) {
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
          if (item.sign() != null) {
            diagnostics.error(
                item.sign().span(),
                "SIGN clause is not allowed on floating-point item '" + item.displayName() + "'");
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

      ResolvedDataItem statusItem = null;
      if (select.fileStatus() != null) {
        IdentifierRef statusRef = select.fileStatus();
        if (statusRef.isSubscripted()) {
          diagnostics.error(
              statusRef.span(),
              "FILE STATUS item '" + statusRef.name() + "' cannot be subscripted");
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

      String javaFieldName = "_cblFile" + resolvedFiles.size();
      usedJavaFieldNames.add(javaFieldName);
      resolvedFiles.add(
          new ResolvedFile(
              select.fileName(),
              javaFieldName,
              select.organization(),
              assign,
              fdLayout.buffer(),
              fdLayout.records(),
              statusItem,
              select.span()));
    }
    return resolvedFiles.isEmpty() ? FileTable.empty() : new FileTable(resolvedFiles);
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
                "Figurative constant SPACE cannot initialize numeric data item '"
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
    } else if (resolved.isAlphanumeric()) {
      switch (initialValue) {
        case StringLiteral str -> {}
        case FigurativeLiteral fig -> {}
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
          if (fig.kind() != FigurativeKind.SPACE) {
            diagnostics.error(
                fig.span(),
                "Figurative constant ZERO cannot initialize alphabetic data item '"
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
      case StopRunStmt ignored -> hasStopRun = true;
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
    }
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
      if (file != null && target != null && target.recordBuffer() == file.recordBuffer()) {
        diagnostics.error(
            stmt.intoTarget().span(),
            "READ INTO target '"
                + target.cobolName()
                + "' cannot be in the same FD record area as file '"
                + file.cobolName()
                + "'");
      }
    }
    analyzeStatements(stmt.atEnd());
    analyzeStatements(stmt.notAtEnd());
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
    if (stmt.advancing() != null && !stmt.advancing().page()) {
      validateIntegerOrIndexOperand(stmt.advancing().lines(), "WRITE ADVANCING", false);
    }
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
          if (!isIntegerNumeric(item)) {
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
          diagnostics.error(fig.span(), "SPACE figurative constant cannot be used in " + context);
        }
      }
      case StringLiteral str ->
          diagnostics.error(str.span(), "String literal cannot be used in " + context);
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
        case EvaluateStmt.EvaluateSubject.ExprSubject(Expr expr, SourceSpan ignored) -> {
          if (expr instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored2)) {
            ResolvedRef resolved = resolveRef(ref);
            if (resolved instanceof ResolvedRef.ConditionNameRef) {
              subjectKinds.add(new EvalSubjectKind.BooleanSubject());
            } else {
              subjectKinds.add(new EvalSubjectKind.ValueSubject(exprKindOfResolvedRef(resolved)));
            }
          } else {
            subjectKinds.add(new EvalSubjectKind.ValueSubject(analyzeExpr(expr)));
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
        if (!areComparable(expectedKind, lowKind)) {
          diagnostics.error(span, "Incompatible types in EVALUATE WHEN comparison");
        }
        if (high != null) {
          ExprKind highKind = analyzeExpr(high);
          if (!areComparable(expectedKind, highKind) || !areComparable(lowKind, highKind)) {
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
      if (item.isGroup()) {
        return ExprKind.ALPHANUMERIC;
      }
      return switch (item.category()) {
        case NUMERIC -> ExprKind.NUMERIC;
        case ALPHANUMERIC -> ExprKind.ALPHANUMERIC;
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
      }
    }
  }

  private void analyzeMove(MoveStmt stmt) {
    if (stmt.targets().isEmpty()) {
      diagnostics.error(stmt.span(), "MOVE requires at least one target");
    }
    ResolvedDataItem sourceItem = null;
    boolean sourceUnknown = false;
    if (stmt.source() instanceof IdentifierRef srcRef) {
      sourceItem = resolveDataItemRead(srcRef, "MOVE");
      sourceUnknown = (sourceItem == null);
    }
    for (IdentifierRef targetRef : stmt.targets()) {
      ResolvedDataItem targetItem = resolveDataItemWrite(targetRef, "MOVE");
      if (targetItem == null || sourceUnknown) {
        continue;
      }
      validateMoveCompatibility(stmt.source(), sourceItem, targetItem, targetRef.span());
    }
  }

  private void validateMoveCompatibility(
      Operand source, ResolvedDataItem sourceItem, ResolvedDataItem target, SourceSpan targetSpan) {
    if (target.isGroup() || (sourceItem != null && sourceItem.isGroup())) {
      // Group MOVEs are alphanumeric transfers; reject only non-integer numeric literal to group.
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
          if (!sourceItem.isNumeric()) {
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
                targetSpan, "Cannot MOVE SPACE to numeric target '" + target.cobolName() + "'");
          }
        }
        case StringLiteral str ->
            diagnostics.error(
                targetSpan,
                "Cannot MOVE string literal to numeric target '" + target.cobolName() + "'");
      }
    } else if (target.isAlphanumeric()) {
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
      }
    } else {
      switch (source) {
        case IdentifierRef ref -> {
          if (sourceItem.isNumeric()) {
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
          if (fig.kind() != FigurativeKind.SPACE) {
            diagnostics.error(
                targetSpan, "Cannot MOVE ZERO to alphabetic target '" + target.cobolName() + "'");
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
      }
    }
  }

  private void analyzeAdd(AddStmt stmt) {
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
        validateNumericTarget(target.target(), "ADD");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeSubtract(SubtractStmt stmt) {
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
        validateNumericTarget(target.target(), "SUBTRACT");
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
        validateNumericTarget(target.target(), "MULTIPLY");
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
        validateNumericTarget(target.target(), "DIVIDE");
      }
      if (stmt.remainderTarget() != null) {
        if (stmt.givingTargets().size() > 1) {
          diagnostics.error(
              stmt.remainderTarget().span(),
              "DIVIDE ... REMAINDER is only valid with a single GIVING target");
        }
        validateNumericTarget(stmt.remainderTarget(), "DIVIDE");
      }
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void analyzeCompute(ComputeStmt stmt) {
    if (stmt.targets().isEmpty()) {
      diagnostics.error(stmt.span(), "COMPUTE requires at least one target");
    }
    for (ArithmeticTarget target : stmt.targets()) {
      validateNumericTarget(target.target(), "COMPUTE");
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
    if (target == null) {
      return;
    }
    if (stmt.source() != AcceptSource.STDIN && target.isAlphabetic()) {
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
        boolean srcOk = true;
        switch (toValue.value()) {
          case IdentifierRef idRef -> {
            srcRef = resolveRef(idRef);
            if (srcRef == null) {
              srcOk = false;
            } else if (srcRef instanceof ResolvedRef.IndexNameRef) {
              srcIsIndex = true;
            } else if (srcRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (isIntegerNumeric(item)) {
                srcIsInt = true;
              } else {
                diagnostics.error(
                    idRef.span(),
                    "SET ... TO source '"
                        + item.cobolName()
                        + "' must be an index name or integer numeric item");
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
            } else {
              diagnostics.error(fig.span(), "SET ... TO source cannot be SPACE");
              srcOk = false;
            }
          }
          case StringLiteral str -> {
            diagnostics.error(str.span(), "SET ... TO source cannot be a string literal");
            srcOk = false;
          }
        }

        for (IdentifierRef target : toValue.targets()) {
          ResolvedRef tRef = resolveRef(target);
          if (tRef == null || !srcOk) {
            continue;
          }
          if (tRef instanceof ResolvedRef.IndexNameRef) {
            // Index target accepts index or integer numeric source.
            if (!srcIsIndex && !srcIsInt) {
              diagnostics.error(
                  target.span(),
                  "SET index target '" + target.name() + "' requires an integer or index source");
            }
          } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (!srcIsIndex) {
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
                    + "' must be an index name or integer numeric data item");
          }
        }
      }
      case SetStmt.UpDownBy upDown -> {
        for (IdentifierRef target : upDown.targets()) {
          ResolvedRef tRef = resolveRef(target);
          if (tRef == null) {
            continue;
          }
          if (!(tRef instanceof ResolvedRef.IndexNameRef)) {
            diagnostics.error(
                target.span(),
                "SET ... "
                    + (upDown.up() ? "UP" : "DOWN")
                    + " BY target '"
                    + target.name()
                    + "' must be an index name");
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
              diagnostics.error(fig.span(), "SET ... BY operand cannot be SPACE");
            }
          }
          case StringLiteral str ->
              diagnostics.error(str.span(), "SET ... BY operand cannot be a string literal");
        }
      }
    }
  }

  private void analyzeInitialize(InitializeStmt stmt) {
    for (IdentifierRef target : stmt.targets()) {
      resolveDataItemWrite(target, "INITIALIZE");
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
      }
      if (!valUnknown) {
        validateInitializeReplacingOperand(
            clause.category(), clause.value(), valItem, clause.span());
      }
    }
  }

  private void validateInitializeReplacingOperand(
      DataCategory category, Operand value, ResolvedDataItem valItem, SourceSpan span) {
    switch (category) {
      case NUMERIC -> {
        switch (value) {
          case IdentifierRef ignored -> {
            if (!valItem.isNumeric()) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING NUMERIC BY requires a numeric operand, found '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral ignored -> {}
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.ZERO) {
              diagnostics.error(span, "INITIALIZE REPLACING NUMERIC BY cannot use SPACE");
            }
          }
          case StringLiteral ignored ->
              diagnostics.error(span, "INITIALIZE REPLACING NUMERIC BY cannot use string literal");
        }
      }
      case ALPHANUMERIC -> {
        switch (value) {
          case IdentifierRef ignored -> {
            if (valItem.isNumeric() && !isIntegerNumeric(valItem)) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHANUMERIC BY cannot use non-integer numeric item '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHANUMERIC BY cannot use fractional numeric literal");
            }
          }
          case FigurativeLiteral ignored -> {}
          case StringLiteral ignored -> {}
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
              diagnostics.error(span, "INITIALIZE REPLACING ALPHABETIC BY cannot use ZERO");
            }
          }
          case StringLiteral str -> {
            if (!isAlphabeticString(str.value())) {
              diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHABETIC BY string literal must contain only ASCII letters and spaces");
            }
          }
        }
      }
    }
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
      case ComparisonCondition cmp -> {
        ExprKind leftKind = analyzeExpr(cmp.left());
        ExprKind rightKind = analyzeExpr(cmp.right());
        if (!areComparable(leftKind, rightKind)) {
          diagnostics.error(
              cmp.span(),
              "Incompatible types in comparison: cannot compare "
                  + describeExprKind(leftKind)
                  + " with "
                  + describeExprKind(rightKind));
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
        yield switch (resolved) {
          case ResolvedRef.IndexNameRef ignored -> ExprKind.NUMERIC;
          case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) -> {
            diagnostics.error(
                ref.span(),
                "Condition name '" + cond.cobolName() + "' cannot be used as a value operand");
            yield ExprKind.UNKNOWN;
          }
          case ResolvedRef.DataItemRef(ResolvedDataItem item) -> {
            if (item.isAlphabetic()) {
              yield ExprKind.ALPHABETIC;
            }
            if (item.isAlphanumeric()) {
              yield ExprKind.ALPHANUMERIC;
            }
            yield ExprKind.NUMERIC;
          }
        };
      }
      case NumericLiteral num -> ExprKind.NUMERIC;
      case StringLiteral str -> ExprKind.STRING_LITERAL;
      case FigurativeLiteral fig ->
          fig.kind() == FigurativeKind.ZERO ? ExprKind.ZERO_FIGURATIVE : ExprKind.SPACE_FIGURATIVE;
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
          diagnostics.error(fig.span(), statementName + " operand cannot be SPACE");
        }
      }
      case StringLiteral str ->
          diagnostics.error(str.span(), statementName + " operand cannot be a string literal");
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

    SymbolTable.ResolutionResult res = symbols.resolve(ref.name(), ref.qualifiers());
    return switch (res) {
      case SymbolTable.ResolutionResult.Found(ResolvedRef found) -> {
        resolvedRefs.put(ref, found);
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
      case BINARY -> "BINARY";
      case PACKED_DECIMAL -> "PACKED-DECIMAL";
    };
  }
}
