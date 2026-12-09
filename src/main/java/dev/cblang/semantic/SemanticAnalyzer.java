package dev.cblang.semantic;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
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
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Program;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.semantic.DataLayoutCalculator.BuildNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
  private final DiagnosticBag diagnostics;
  private final Map<IdentifierRef, ResolvedRef> resolvedRefs = new IdentityHashMap<>();

  private SemanticAnalyzer(
      SymbolTable symbols, Set<String> invalidSymbols, DiagnosticBag diagnostics) {
    this.symbols = symbols;
    this.invalidSymbols = invalidSymbols;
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
    Set<String> usedJavaFieldNames = new HashSet<>();

    // Stage 1: Stack-based hierarchy construction, level validation, and USAGE inheritance.
    List<BuildNode> roots = buildHierarchy(program.workingStorage(), invalidSymbols, diagnostics);
    validateTreeNodes(roots, Usage.DISPLAY, invalidSymbols, diagnostics);

    // Stage 2: Hybrid storage classification, byte layout, REDEFINES, OCCURS, and INDEXED BY.
    DataLayoutCalculator.LayoutResult layout =
        DataLayoutCalculator.compute(roots, usedJavaFieldNames, invalidSymbols, diagnostics);

    // Stage 3: Build hierarchical SymbolTable, validate VALUE/88s, and resolve ODO objects.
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
    validateAllInitialValues(layout.allItems(), diagnostics);
    validateAllConditionValues(layout.conditionNames(), diagnostics);

    SemanticAnalyzer analyzer = new SemanticAnalyzer(symbols, invalidSymbols, diagnostics);
    analyzer.resolveOdoDimensions(layout.allItems());

    // Stage 4: Analyze PROCEDURE DIVISION statements and record resolvedRefs.
    analyzer.analyzeStatements(program.statements());
    return new AnalyzedProgram(program, javaClassName, symbols, analyzer.resolvedRefs);
  }

  // -------------------------------------------------------------------------
  // Stage 1: Hierarchy building & data-item validation
  // -------------------------------------------------------------------------

  private static List<BuildNode> buildHierarchy(
      List<DataItem> items, Set<String> invalidSymbols, DiagnosticBag diagnostics) {
    List<BuildNode> roots = new ArrayList<>();
    Deque<BuildNode> stack = new ArrayDeque<>();
    BuildNode lastDataNode = null;
    Set<String> rootSiblingKeys = new HashSet<>();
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
      List<ResolvedDataItem> items, DiagnosticBag diagnostics) {
    for (ResolvedDataItem item : items) {
      Literal init = item.ast().initialValue();
      if (init == null) {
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
      case StopRunStmt stopRunStmt -> {}
      case ContinueStmt ignored -> {}
      case AcceptStmt acceptStmt -> analyzeAccept(acceptStmt);
      case SetStmt setStmt -> analyzeSet(setStmt);
      case InitializeStmt initStmt -> analyzeInitialize(initStmt);
    }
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
