package dev.cblang.semantic;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.BinaryOp;
import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallArgMode;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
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
import dev.cblang.ast.OmittedCondition;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.ReadStmt;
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
import dev.cblang.ast.UnaryOp;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.SourceSpan;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class ProcedureStatementAnalyzer {
  private final SemanticAnalyzer sem;

  ProcedureStatementAnalyzer(SemanticAnalyzer sem) {
    this.sem = sem;
  }

  void analyzeStatements(List<Statement> statements) {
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
        sem.hasStopRun = true;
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
      case OpenStmt openStmt -> sem.fileInteropAnalyzer.analyzeOpen(openStmt);
      case CloseStmt closeStmt -> sem.fileInteropAnalyzer.analyzeClose(closeStmt);
      case ReadStmt readStmt -> sem.fileInteropAnalyzer.analyzeRead(readStmt);
      case WriteStmt writeStmt -> sem.fileInteropAnalyzer.analyzeWrite(writeStmt);
      case RewriteStmt rewriteStmt -> sem.fileInteropAnalyzer.analyzeRewrite(rewriteStmt);
      case StartStmt startStmt -> sem.fileInteropAnalyzer.analyzeStart(startStmt);
      case DeleteStmt deleteStmt -> sem.fileInteropAnalyzer.analyzeDelete(deleteStmt);
      case StringStmt stringStmt -> analyzeString(stringStmt);
      case UnstringStmt unstringStmt -> analyzeUnstring(unstringStmt);
      case InspectStmt inspectStmt -> analyzeInspect(inspectStmt);
      case SearchStmt searchStmt -> analyzeSearch(searchStmt);
      case InvokeStmt invokeStmt -> sem.fileInteropAnalyzer.analyzeInvoke(invokeStmt);
      case CallStmt callStmt -> analyzeCall(callStmt);
      case CancelStmt cancelStmt -> analyzeCancel(cancelStmt);
    }
  }

  private ProcedureTable.ResolvedProcedure resolveProcedureRef(ProcedureRef ref) {
    if (ref.isQualified()) {
      String secKey = NamingUtil.canonicalCobolKey(ref.sectionQualifier());
      ProcedureTable.ResolvedSection sec = sem.sectionsByKey.get(secKey);
      if (sec == null) {
        sem.diagnostics.error(ref.span(), "Undefined section '" + ref.sectionQualifier() + "'");
        return null;
      }
      String paraKey = NamingUtil.canonicalCobolKey(ref.name());
      ProcedureTable.ResolvedProcedure para =
          sem.paragraphsBySection.getOrDefault(sec.sectionIndex(), Map.of()).get(paraKey);
      if (para == null) {
        sem.diagnostics.error(
            ref.span(),
            "Undefined paragraph '" + ref.name() + "' in section '" + ref.sectionQualifier() + "'");
        return null;
      }
      sem.resolvedProcedures.put(ref, para);
      return para;
    }

    String key = NamingUtil.canonicalCobolKey(ref.name());
    ProcedureTable.ResolvedSection sec = sem.sectionsByKey.get(key);
    if (sec != null) {
      ProcedureTable.ResolvedProcedure rp =
          new ProcedureTable.ResolvedProcedure(
              ProcedureTable.TargetKind.SECTION,
              sec.cobolName(),
              sec.cobolName(),
              sec.sectionIndex(),
              sec.startPc(),
              sec.endPc());
      sem.resolvedProcedures.put(ref, rp);
      return rp;
    }

    List<ProcedureTable.ResolvedProcedure> matches =
        sem.allParagraphsByKey.getOrDefault(key, List.of());
    if (matches.isEmpty()) {
      sem.diagnostics.error(ref.span(), "Undefined procedure '" + ref.name() + "'");
      return null;
    }
    if (matches.size() == 1) {
      sem.resolvedProcedures.put(ref, matches.get(0));
      return matches.get(0);
    }
    // ANSI COBOL-85 same-section disambiguation.
    if (sem.currentSectionIndex >= 0) {
      ProcedureTable.ResolvedProcedure sameSec = null;
      int sameSecCount = 0;
      for (ProcedureTable.ResolvedProcedure m : matches) {
        if (m.sectionIndex() == sem.currentSectionIndex) {
          sameSec = m;
          sameSecCount++;
        }
      }
      if (sameSecCount == 1) {
        sem.resolvedProcedures.put(ref, sameSec);
        return sameSec;
      }
    }
    sem.diagnostics.error(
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
          sem.diagnostics.error(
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
          ResolvedRef targetRef = sem.resolveRef(clause.target());
          if (targetRef instanceof ResolvedRef.IndexNameRef) {
            validateIntegerOrIndexOperand(clause.from(), "PERFORM VARYING FROM", true);
            validateIntegerOrIndexOperand(clause.by(), "PERFORM VARYING BY", false);
          } else if (targetRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (!SemanticAnalyzer.isNumericRef(clause.target(), item)) {
              sem.diagnostics.error(
                  clause.target().span(),
                  "PERFORM VARYING target '" + item.cobolName() + "' must be numeric");
            }
            validateNumericOperand(clause.from(), "PERFORM VARYING FROM");
            validateNonIndexNumericOperand(clause.by(), "PERFORM VARYING BY");
          } else if (targetRef
              instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
            sem.diagnostics.error(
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
      sem.inlinePerformDepth++;
      try {
        analyzeStatements(stmt.inlineBody());
      } finally {
        sem.inlinePerformDepth--;
      }
    }
  }

  private void validateIntegerTimesOperand(Operand count) {
    validateIntegerOrIndexOperand(count, "PERFORM TIMES", false);
  }

  void validateIntegerOrIndexOperand(Operand op, String context, boolean allowIndex) {
    switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef) {
          if (!allowIndex) {
            sem.diagnostics.error(ref.span(), "Index name cannot be used in " + context);
          }
        } else if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          if (item.isUsageIndex()) {
            if (!allowIndex) {
              sem.diagnostics.error(
                  ref.span(),
                  "USAGE INDEX item '" + item.cobolName() + "' cannot be used in " + context);
            }
          } else if (!SemanticAnalyzer.isIntegerNumericRef(ref, item)) {
            sem.diagnostics.error(
                ref.span(),
                context + " operand '" + item.cobolName() + "' must be an integer numeric item");
          }
        } else if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          sem.diagnostics.error(
              ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in " + context);
        }
      }
      case NumericLiteral num -> {
        if (num.raw().indexOf('.') >= 0) {
          sem.diagnostics.error(num.span(), context + " operand must be an integer");
        }
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() != FigurativeKind.ZERO) {
          sem.diagnostics.error(
              fig.span(), fig.kind() + " figurative constant cannot be used in " + context);
        }
      }
      case StringLiteral str ->
          sem.diagnostics.error(str.span(), "String literal cannot be used in " + context);
      case FunctionCall fn -> {
        SemanticAnalyzer.ExprKind k = analyzeFunctionCall(fn);
        if (k != SemanticAnalyzer.ExprKind.UNKNOWN && k != SemanticAnalyzer.ExprKind.NUMERIC) {
          sem.diagnostics.error(
              fn.span(), "FUNCTION " + fn.name() + " cannot be used in " + context);
        } else if (k == SemanticAnalyzer.ExprKind.NUMERIC && !isIntegerFunctionCall(fn)) {
          sem.diagnostics.error(
              fn.span(), context + " operand FUNCTION " + fn.name() + " must return an integer");
        }
      }
    }
  }

  private void validateNonIndexNumericOperand(Operand op, String context) {
    if (op instanceof IdentifierRef ref) {
      ResolvedRef resolved = sem.resolveRef(ref);
      if (resolved instanceof ResolvedRef.IndexNameRef) {
        sem.diagnostics.error(ref.span(), "Index name cannot be used in " + context);
        return;
      }
      if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
        if (!SemanticAnalyzer.isNumericRef(ref, item)) {
          sem.diagnostics.error(
              ref.span(), context + " operand '" + item.cobolName() + "' must be numeric");
        }
        return;
      }
      if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
        sem.diagnostics.error(
            ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in " + context);
      }
      return;
    }
    validateNumericOperand(op, context);
  }

  private void analyzeGoTo(GoToStmt stmt) {
    sem.hasGoTo = true;
    for (ProcedureRef target : stmt.targets()) {
      resolveProcedureRef(target);
    }
    if (stmt.dependingOn() != null) {
      ResolvedDataItem item = sem.resolveDataItemRead(stmt.dependingOn(), "GO TO DEPENDING ON");
      if (item != null && !SemanticAnalyzer.isIntegerNumericRef(stmt.dependingOn(), item)) {
        sem.diagnostics.error(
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
        if (sem.inlinePerformDepth <= 0) {
          sem.diagnostics.error(
              stmt.span(), "EXIT PERFORM can only appear inside an inline PERFORM statement");
        }
      }
      case PERFORM_CYCLE -> {
        if (sem.inlinePerformDepth <= 0) {
          sem.diagnostics.error(
              stmt.span(), "EXIT PERFORM CYCLE can only appear inside an inline PERFORM statement");
        }
      }
      case PARAGRAPH -> {
        if (!sem.inParagraph) {
          sem.diagnostics.error(stmt.span(), "EXIT PARAGRAPH can only appear inside a paragraph");
        }
      }
      case SECTION -> {
        if (sem.currentSectionIndex < 0) {
          sem.diagnostics.error(stmt.span(), "EXIT SECTION can only appear inside a section");
        } else {
          sem.hasExitSection = true;
        }
      }
      case PROGRAM -> sem.hasExitProgram = true;
    }
  }

  private sealed interface EvalSubjectKind
      permits EvalSubjectKind.BooleanSubject, EvalSubjectKind.ValueSubject {
    record BooleanSubject() implements EvalSubjectKind {}

    record ValueSubject(SemanticAnalyzer.ExprKind exprKind) implements EvalSubjectKind {}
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
            ResolvedRef resolved = sem.resolveRef(ref);
            if (resolved instanceof ResolvedRef.ConditionNameRef) {
              subjectKinds.add(new EvalSubjectKind.BooleanSubject());
            } else {
              SemanticAnalyzer.ExprKind kind = exprKindOfResolvedRef(ref, resolved);
              if (kind == SemanticAnalyzer.ExprKind.OBJECT_REF
                  || kind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE) {
                sem.diagnostics.error(
                    span, "OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject");
                subjectKinds.add(
                    new EvalSubjectKind.ValueSubject(SemanticAnalyzer.ExprKind.UNKNOWN));
              } else if (kind == SemanticAnalyzer.ExprKind.INDEX_DATA) {
                sem.diagnostics.error(
                    span, "USAGE INDEX item cannot be used as an EVALUATE subject");
                subjectKinds.add(
                    new EvalSubjectKind.ValueSubject(SemanticAnalyzer.ExprKind.UNKNOWN));
              } else {
                subjectKinds.add(new EvalSubjectKind.ValueSubject(kind));
              }
            }
          } else {
            SemanticAnalyzer.ExprKind kind = analyzeExpr(expr);
            if (kind == SemanticAnalyzer.ExprKind.OBJECT_REF
                || kind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE) {
              sem.diagnostics.error(
                  span, "OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject");
              subjectKinds.add(new EvalSubjectKind.ValueSubject(SemanticAnalyzer.ExprKind.UNKNOWN));
            } else if (kind == SemanticAnalyzer.ExprKind.INDEX_DATA) {
              sem.diagnostics.error(span, "USAGE INDEX item cannot be used as an EVALUATE subject");
              subjectKinds.add(new EvalSubjectKind.ValueSubject(SemanticAnalyzer.ExprKind.UNKNOWN));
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
          sem.diagnostics.error(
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
            ResolvedRef resolved = sem.resolveRef(ref);
            if (resolved instanceof ResolvedRef.ConditionNameRef) {
              return;
            }
            if (resolved != null) {
              sem.diagnostics.error(
                  span, "EVALUATE boolean subject requires a condition, TRUE, FALSE, or ANY");
            }
            return;
          }
          analyzeExpr(low);
          if (high != null) {
            analyzeExpr(high);
          }
          sem.diagnostics.error(
              span, "EVALUATE boolean subject requires a condition, TRUE, FALSE, or ANY");
        }
      }
      return;
    }

    SemanticAnalyzer.ExprKind expectedKind = ((EvalSubjectKind.ValueSubject) subjKind).exprKind();
    switch (obj) {
      case EvaluateStmt.EvaluateObject.Any ignored -> {}
      case EvaluateStmt.EvaluateObject.True(SourceSpan span) ->
          sem.diagnostics.error(
              span, "EVALUATE value subject cannot be matched against TRUE/FALSE");
      case EvaluateStmt.EvaluateObject.False(SourceSpan span) ->
          sem.diagnostics.error(
              span, "EVALUATE value subject cannot be matched against TRUE/FALSE");
      case EvaluateStmt.EvaluateObject.ConditionObj(Condition cond, SourceSpan span) -> {
        analyzeCondition(cond);
        sem.diagnostics.error(
            span,
            "EVALUATE value subject cannot be matched against a condition; use EVALUATE TRUE");
      }
      case EvaluateStmt.EvaluateObject.ExprObj(
              boolean ignored,
              Expr low,
              Expr high,
              SourceSpan span) -> {
        SemanticAnalyzer.ExprKind lowKind = analyzeExpr(low);
        if (lowKind == SemanticAnalyzer.ExprKind.OBJECT_REF
            || lowKind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE) {
          sem.diagnostics.error(
              low.span(), "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN");
        } else if (lowKind == SemanticAnalyzer.ExprKind.INDEX_DATA) {
          sem.diagnostics.error(low.span(), "USAGE INDEX item cannot be used in EVALUATE WHEN");
        } else if (!SemanticAnalyzer.areComparable(expectedKind, lowKind)) {
          sem.diagnostics.error(span, "Incompatible types in EVALUATE WHEN comparison");
        }
        if (high != null) {
          SemanticAnalyzer.ExprKind highKind = analyzeExpr(high);
          if (highKind == SemanticAnalyzer.ExprKind.OBJECT_REF
              || highKind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE) {
            sem.diagnostics.error(
                high.span(), "OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN THRU");
          } else if (highKind == SemanticAnalyzer.ExprKind.INDEX_DATA) {
            sem.diagnostics.error(
                high.span(), "USAGE INDEX item cannot be used in EVALUATE WHEN THRU");
          } else if (!SemanticAnalyzer.areComparable(expectedKind, highKind)
              || (expectedKind == SemanticAnalyzer.ExprKind.ZERO_FIGURATIVE
                  && !SemanticAnalyzer.areComparable(lowKind, highKind))) {
            sem.diagnostics.error(span, "Incompatible types in EVALUATE WHEN THRU range");
          }
        }
      }
    }
  }

  private SemanticAnalyzer.ExprKind exprKindOfResolvedRef(IdentifierRef ref, ResolvedRef resolved) {
    if (resolved == null) {
      return SemanticAnalyzer.ExprKind.UNKNOWN;
    }
    if (ref.hasRefMod()) {
      return SemanticAnalyzer.ExprKind.ALPHANUMERIC;
    }
    if (resolved instanceof ResolvedRef.IndexNameRef) {
      return SemanticAnalyzer.ExprKind.NUMERIC;
    }
    if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      if (item.isObjectRef()) {
        return SemanticAnalyzer.ExprKind.OBJECT_REF;
      }
      if (item.isUsageIndex()) {
        return SemanticAnalyzer.ExprKind.INDEX_DATA;
      }
      if (item.isGroup()) {
        return SemanticAnalyzer.ExprKind.ALPHANUMERIC;
      }
      return switch (item.category()) {
        case NUMERIC -> SemanticAnalyzer.ExprKind.NUMERIC;
        case ALPHANUMERIC, NUMERIC_EDITED, ALPHANUMERIC_EDITED ->
            SemanticAnalyzer.ExprKind.ALPHANUMERIC;
        case ALPHABETIC -> SemanticAnalyzer.ExprKind.ALPHABETIC;
      };
    }
    return SemanticAnalyzer.ExprKind.UNKNOWN;
  }

  private void analyzeDisplay(DisplayStmt stmt) {
    if (stmt.operands().isEmpty()) {
      sem.diagnostics.error(stmt.span(), "DISPLAY requires at least one operand");
    }
    for (Operand op : stmt.operands()) {
      if (op instanceof IdentifierRef ref) {
        ResolvedRef resolved = sem.resolveRef(ref);
        if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          sem.diagnostics.error(
              ref.span(), "Condition name '" + cond.cobolName() + "' cannot be used in DISPLAY");
        }
      } else if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
        sem.diagnostics.error(fig.span(), "Figurative constant NULL cannot be used in DISPLAY");
      } else if (op instanceof FunctionCall fn) {
        analyzeFunctionCall(fn);
      }
    }
  }

  private void analyzeMove(MoveStmt stmt) {
    if (stmt.targets().isEmpty()) {
      sem.diagnostics.error(stmt.span(), "MOVE requires at least one target");
    }
    if (stmt.corresponding()) {
      if (!(stmt.source() instanceof IdentifierRef srcRef)) {
        sem.diagnostics.error(
            stmt.source().span(), "MOVE CORRESPONDING source must be a group item");
        return;
      }
      ResolvedDataItem srcGroup = sem.resolveDataItemRead(srcRef, "MOVE CORRESPONDING");
      if (srcRef.refMod() != null) {
        sem.diagnostics.error(
            srcRef.span(), "MOVE CORRESPONDING operand cannot be reference-modified");
        return;
      }
      if (srcGroup != null && !srcGroup.isGroup()) {
        sem.diagnostics.error(
            srcRef.span(),
            "MOVE CORRESPONDING source '" + srcGroup.cobolName() + "' must be a group item");
      }
      List<AnalyzedProgram.CorrespondingPair> allPairs = new ArrayList<>();
      for (IdentifierRef targetRef : stmt.targets()) {
        ResolvedDataItem dstGroup = sem.resolveDataItemWrite(targetRef, "MOVE CORRESPONDING");
        if (targetRef.refMod() != null) {
          sem.diagnostics.error(
              targetRef.span(), "MOVE CORRESPONDING operand cannot be reference-modified");
          continue;
        }
        if (dstGroup == null) {
          continue;
        }
        if (!dstGroup.isGroup()) {
          sem.diagnostics.error(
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
      sem.correspondingPairs.put(stmt, allPairs);
      return;
    }

    PreparedMoveSource prepared = prepareMoveSource(stmt.source(), "MOVE");
    for (IdentifierRef targetRef : stmt.targets()) {
      ResolvedDataItem targetItem = sem.resolveDataItemWrite(targetRef, "MOVE");
      if (targetItem == null) {
        continue;
      }
      if (targetItem.isUsageIndex()) {
        sem.diagnostics.error(
            targetRef.span(),
            "USAGE INDEX item '"
                + targetItem.cobolName()
                + "' cannot be modified by MOVE; use SET");
        continue;
      }
      if (targetItem.isObjectRef()) {
        sem.diagnostics.error(
            targetRef.span(),
            "USAGE OBJECT REFERENCE item '"
                + targetItem.cobolName()
                + "' cannot be modified by MOVE; use SET");
        continue;
      }
      validatePreparedMove(
          stmt.source(), prepared, targetItem, targetRef.hasRefMod(), targetRef.span());
    }
  }

  record PreparedMoveSource(
      ResolvedDataItem sourceItem,
      boolean sourceUnknown,
      boolean srcRefMod,
      SemanticAnalyzer.ExprKind fnSourceKind) {}

  PreparedMoveSource prepareMoveSource(Operand source, String statementName) {
    ResolvedDataItem sourceItem = null;
    boolean sourceUnknown = false;
    boolean srcRefMod = false;
    SemanticAnalyzer.ExprKind fnSourceKind = SemanticAnalyzer.ExprKind.UNKNOWN;
    if (source instanceof IdentifierRef srcRef) {
      sourceItem = sem.resolveDataItemRead(srcRef, statementName);
      sourceUnknown = (sourceItem == null);
      srcRefMod = srcRef.hasRefMod();
      if (sourceItem != null && sourceItem.isUsageIndex()) {
        sem.diagnostics.error(
            srcRef.span(),
            "USAGE INDEX item '"
                + sourceItem.cobolName()
                + "' cannot be used in "
                + statementName
                + "; use SET");
        sourceUnknown = true;
      } else if (sourceItem != null && sourceItem.isObjectRef()) {
        sem.diagnostics.error(
            srcRef.span(),
            "USAGE OBJECT REFERENCE item '"
                + sourceItem.cobolName()
                + "' cannot be used in "
                + statementName
                + "; use SET");
        sourceUnknown = true;
      }
    } else if (source instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      sem.diagnostics.error(
          fig.span(), "Figurative constant NULL cannot be used in " + statementName + "; use SET");
      sourceUnknown = true;
    } else if (source instanceof FunctionCall fn) {
      fnSourceKind = analyzeFunctionCall(fn);
      sourceUnknown = (fnSourceKind == SemanticAnalyzer.ExprKind.UNKNOWN);
    }
    return new PreparedMoveSource(sourceItem, sourceUnknown, srcRefMod, fnSourceKind);
  }

  void validatePreparedMove(
      Operand source,
      PreparedMoveSource prepared,
      ResolvedDataItem target,
      boolean dstRefMod,
      SourceSpan targetSpan) {
    if (target.isUsageIndex()) {
      sem.diagnostics.error(
          targetSpan, "USAGE INDEX item '" + target.cobolName() + "' cannot be modified; use SET");
      return;
    }
    if (prepared.sourceUnknown()) {
      return;
    }
    if (source instanceof FunctionCall fn) {
      if (!dstRefMod && (target.isNumeric() || target.isNumericEdited())) {
        if (prepared.fnSourceKind() != SemanticAnalyzer.ExprKind.NUMERIC) {
          sem.diagnostics.error(
              targetSpan,
              "Cannot MOVE non-numeric FUNCTION result to numeric target '"
                  + target.cobolName()
                  + "'");
        }
      } else if (prepared.fnSourceKind() == SemanticAnalyzer.ExprKind.NUMERIC) {
        if (!dstRefMod && target.isAlphabetic()) {
          sem.diagnostics.error(
              targetSpan,
              "Cannot MOVE numeric FUNCTION result to alphabetic target '"
                  + target.cobolName()
                  + "'");
        } else if (!isIntegerFunctionCall(fn)) {
          sem.diagnostics.error(
              targetSpan,
              "Cannot MOVE non-integer numeric FUNCTION result to alphanumeric target '"
                  + target.cobolName()
                  + "'");
        }
      }
      return;
    }
    validateMoveCompatibility(
        source, prepared.sourceItem(), prepared.srcRefMod(), target, dstRefMod, targetSpan);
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
      } else if (!numericOnly) {
        out.add(new AnalyzedProgram.CorrespondingPair(srcChild, dstChild, dstRef));
      } else if (!srcChild.isGroup()
          && !dstChild.isGroup()
          && srcChild.isNumeric()
          && dstChild.isNumeric()) {
        out.add(new AnalyzedProgram.CorrespondingPair(srcChild, dstChild, dstRef));
      }
    }
  }

  void validateMoveCompatibility(
      Operand source,
      ResolvedDataItem sourceItem,
      boolean srcRefMod,
      ResolvedDataItem target,
      boolean dstRefMod,
      SourceSpan targetSpan) {
    if (source instanceof IdentifierRef && sourceItem == null) {
      return;
    }
    boolean isGroupMove =
        (!dstRefMod && target.isGroup())
            || (!srcRefMod && sourceItem != null && sourceItem.isGroup());
    if (isGroupMove) {
      if (source instanceof NumericLiteral num
          && (num.raw().indexOf('.') >= 0 || num.raw().toUpperCase().indexOf('E') >= 0)) {
        sem.diagnostics.error(
            targetSpan,
            "Cannot MOVE fractional numeric literal "
                + num.raw()
                + " to alphanumeric target '"
                + target.cobolName()
                + "'");
      }
      return;
    }
    if (dstRefMod || srcRefMod) {
      if ((target.isNumeric() || target.isNumericEdited()) && !dstRefMod) {
        sem.diagnostics.error(
            targetSpan,
            "Cannot MOVE reference-modified item to numeric target '" + target.cobolName() + "'");
        return;
      }
      if (source instanceof NumericLiteral num
          && (num.raw().indexOf('.') >= 0 || num.raw().toUpperCase().indexOf('E') >= 0)) {
        sem.diagnostics.error(
            targetSpan,
            "Cannot MOVE fractional numeric literal "
                + num.raw()
                + " to alphanumeric target '"
                + target.cobolName()
                + "'");
      } else if (!srcRefMod
          && sourceItem != null
          && sourceItem.isNumeric()
          && (sourceItem.fractionalDigits() > 0 || sourceItem.isFloatingPoint())) {
        sem.diagnostics.error(
            targetSpan,
            "Cannot MOVE non-integer numeric item '"
                + sourceItem.cobolName()
                + "' to alphanumeric target '"
                + target.cobolName()
                + "'");
      }
      return;
    }
    if (target.isNumeric()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (!sourceItem.isNumeric() && !sourceItem.isNumericEdited()) {
            sem.diagnostics.error(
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
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE " + fig.kind() + " to numeric target '" + target.cobolName() + "'");
          }
        }
        case StringLiteral str ->
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE string literal to numeric target '" + target.cobolName() + "'");
        case FunctionCall ignored -> {}
      }
    } else if (target.isNumericEdited()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (!sourceItem.isNumeric() && !sourceItem.isNumericEdited()) {
            sem.diagnostics.error(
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
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE "
                    + fig.kind()
                    + " to numeric-edited target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case StringLiteral str ->
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE string literal to numeric-edited target '" + target.cobolName() + "'");
        case FunctionCall ignored -> {}
      }
    } else if (target.isAlphanumeric() || target.isAlphanumericEdited()) {
      switch (source) {
        case IdentifierRef ref -> {
          if (sourceItem.isNumeric() && !SemanticAnalyzer.isIntegerNumeric(sourceItem)) {
            sem.diagnostics.error(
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
            sem.diagnostics.error(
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
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE numeric data item '"
                    + sourceItem.cobolName()
                    + "' to alphabetic target '"
                    + target.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE numeric literal "
                    + num.raw()
                    + " to alphabetic target '"
                    + target.cobolName()
                    + "'");
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE
              && !(fig.kind() == FigurativeKind.ALL
                  && SemanticAnalyzer.isAlphabeticString(fig.allLiteral()))) {
            sem.diagnostics.error(
                targetSpan,
                "Cannot MOVE " + fig.kind() + " to alphabetic target '" + target.cobolName() + "'");
          }
        }
        case StringLiteral str -> {
          if (!SemanticAnalyzer.isAlphabeticString(str.value())) {
            sem.diagnostics.error(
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
      if (!stmt.givingTargets().isEmpty()) {
        sem.diagnostics.error(stmt.span(), "ADD CORRESPONDING cannot have a GIVING clause");
      }
      if (stmt.addends().size() != 1 || stmt.toOperands().size() != 1) {
        sem.diagnostics.error(
            stmt.span(),
            "ADD CORRESPONDING requires exactly one source group and one target group");
      } else if (!(stmt.addends().getFirst() instanceof IdentifierRef srcRef)) {
        sem.diagnostics.error(
            stmt.addends().getFirst().span(), "ADD CORRESPONDING source must be a group data item");
      } else if (!(stmt.toOperands().getFirst() instanceof IdentifierRef dstRef)) {
        sem.diagnostics.error(
            stmt.toOperands().getFirst().span(),
            "ADD CORRESPONDING target must be a group data item");
      } else {
        ResolvedDataItem src = sem.resolveDataItemRead(srcRef, "ADD CORRESPONDING");
        ResolvedDataItem dst = sem.resolveDataItemWrite(dstRef, "ADD CORRESPONDING");
        if (srcRef.refMod() != null || dstRef.refMod() != null) {
          if (srcRef.refMod() != null) {
            sem.diagnostics.error(
                srcRef.span(), "ADD CORRESPONDING operand cannot be reference-modified");
          }
          if (dstRef.refMod() != null) {
            sem.diagnostics.error(
                dstRef.span(), "ADD CORRESPONDING operand cannot be reference-modified");
          }
          return;
        }
        if (src != null && !src.isGroup()) {
          sem.diagnostics.error(
              srcRef.span(), "ADD CORRESPONDING source '" + src.cobolName() + "' must be a group");
        }
        if (dst != null && !dst.isGroup()) {
          sem.diagnostics.error(
              dstRef.span(), "ADD CORRESPONDING target '" + dst.cobolName() + "' must be a group");
        }
        if (src != null && src.isGroup() && dst != null && dst.isGroup()) {
          List<AnalyzedProgram.CorrespondingPair> pairs = new ArrayList<>();
          collectCorrespondingPairs(src, dst, dstRef, true, pairs);
          sem.correspondingPairs.put(stmt, pairs);
        }
      }
      analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
      return;
    }
    if (stmt.addends().isEmpty()) {
      sem.diagnostics.error(stmt.span(), "ADD requires at least one addend");
    }
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.toOperands().isEmpty()) {
        sem.diagnostics.error(stmt.span(), "ADD without GIVING requires at least one TO target");
      }
      for (Operand addend : stmt.addends()) {
        validateNumericOperand(addend, "ADD");
      }
      for (Operand toOperand : stmt.toOperands()) {
        validateNumericTargetOperand(toOperand, "ADD");
      }
    } else {
      if (stmt.toOperands().isEmpty() && !stmt.addends().isEmpty() && stmt.addends().size() < 2) {
        sem.diagnostics.error(
            stmt.span(), "ADD ... GIVING without TO requires at least two addends");
      }
      if (stmt.toOperands().size() > 1) {
        sem.diagnostics.error(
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
      if (!stmt.givingTargets().isEmpty()) {
        sem.diagnostics.error(stmt.span(), "SUBTRACT CORRESPONDING cannot have a GIVING clause");
      }
      if (stmt.subtrahends().size() != 1 || stmt.fromOperands().size() != 1) {
        sem.diagnostics.error(
            stmt.span(),
            "SUBTRACT CORRESPONDING requires exactly one source group and one target group");
      } else if (!(stmt.subtrahends().getFirst() instanceof IdentifierRef srcRef)) {
        sem.diagnostics.error(
            stmt.subtrahends().getFirst().span(),
            "SUBTRACT CORRESPONDING source must be a group data item");
      } else if (!(stmt.fromOperands().getFirst() instanceof IdentifierRef dstRef)) {
        sem.diagnostics.error(
            stmt.fromOperands().getFirst().span(),
            "SUBTRACT CORRESPONDING target must be a group data item");
      } else {
        ResolvedDataItem src = sem.resolveDataItemRead(srcRef, "SUBTRACT CORRESPONDING");
        ResolvedDataItem dst = sem.resolveDataItemWrite(dstRef, "SUBTRACT CORRESPONDING");
        if (srcRef.refMod() != null || dstRef.refMod() != null) {
          if (srcRef.refMod() != null) {
            sem.diagnostics.error(
                srcRef.span(), "SUBTRACT CORRESPONDING operand cannot be reference-modified");
          }
          if (dstRef.refMod() != null) {
            sem.diagnostics.error(
                dstRef.span(), "SUBTRACT CORRESPONDING operand cannot be reference-modified");
          }
          return;
        }
        if (src != null && !src.isGroup()) {
          sem.diagnostics.error(
              srcRef.span(),
              "SUBTRACT CORRESPONDING source '" + src.cobolName() + "' must be a group");
        }
        if (dst != null && !dst.isGroup()) {
          sem.diagnostics.error(
              dstRef.span(),
              "SUBTRACT CORRESPONDING target '" + dst.cobolName() + "' must be a group");
        }
        if (src != null && src.isGroup() && dst != null && dst.isGroup()) {
          List<AnalyzedProgram.CorrespondingPair> pairs = new ArrayList<>();
          collectCorrespondingPairs(src, dst, dstRef, true, pairs);
          sem.correspondingPairs.put(stmt, pairs);
        }
      }
      analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
      return;
    }
    if (stmt.subtrahends().isEmpty()) {
      sem.diagnostics.error(stmt.span(), "SUBTRACT requires at least one subtrahend");
    }
    if (stmt.fromOperands().isEmpty()) {
      sem.diagnostics.error(stmt.span(), "SUBTRACT requires at least one FROM operand");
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
        sem.diagnostics.error(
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
      sem.diagnostics.error(stmt.span(), "MULTIPLY requires at least one BY operand");
    }
    validateNumericOperand(stmt.factor(), "MULTIPLY");
    if (stmt.givingTargets().isEmpty()) {
      for (Operand byOperand : stmt.byOperands()) {
        validateNumericTargetOperand(byOperand, "MULTIPLY");
      }
    } else {
      if (stmt.byOperands().size() > 1) {
        sem.diagnostics.error(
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
      sem.diagnostics.error(
          stmt.span(), "DIVIDE requires at least one " + stmt.form().name() + " operand");
    }
    validateNumericOperand(stmt.first(), "DIVIDE");
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.form() == DivideForm.BY) {
        sem.diagnostics.error(stmt.span(), "DIVIDE ... BY requires a GIVING clause");
        for (Operand second : stmt.secondOperands()) {
          validateNumericOperand(second, "DIVIDE");
        }
      } else {
        for (Operand second : stmt.secondOperands()) {
          validateNumericTargetOperand(second, "DIVIDE");
        }
      }
      if (stmt.remainderTarget() != null) {
        sem.diagnostics.error(
            stmt.remainderTarget().span(), "DIVIDE ... REMAINDER requires a GIVING clause");
        validateNumericTarget(stmt.remainderTarget(), "DIVIDE");
      }
    } else {
      if (stmt.secondOperands().size() > 1) {
        sem.diagnostics.error(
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
          sem.diagnostics.error(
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
      sem.diagnostics.error(stmt.span(), "COMPUTE requires at least one target");
    }
    for (ArithmeticTarget target : stmt.targets()) {
      validateNumericOrEditedTarget(target.target(), "COMPUTE");
    }
    SemanticAnalyzer.ExprKind exprKind = analyzeExpr(stmt.expression());
    if (exprKind != SemanticAnalyzer.ExprKind.UNKNOWN
        && !SemanticAnalyzer.isNumericOrZero(exprKind)) {
      sem.diagnostics.error(stmt.expression().span(), "COMPUTE expression must be numeric");
    }
    analyzeSizeErrorClauses(stmt.onSizeError(), stmt.notOnSizeError());
  }

  private void checkNoRoundedWithGiving(List<Operand> operands, List<Boolean> roundedFlags) {
    for (int i = 0; i < roundedFlags.size(); i++) {
      if (roundedFlags.get(i)) {
        sem.diagnostics.error(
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
    ResolvedDataItem target = sem.resolveDataItemWrite(stmt.target(), "ACCEPT");
    if (stmt.source() == AcceptSource.ENVIRONMENT && stmt.environmentName() != null) {
      SemanticAnalyzer.ExprKind envKind = analyzeOperand(stmt.environmentName());
      if (envKind == SemanticAnalyzer.ExprKind.NUMERIC
          || envKind == SemanticAnalyzer.ExprKind.ZERO_FIGURATIVE
          || envKind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE
          || envKind == SemanticAnalyzer.ExprKind.OBJECT_REF) {
        sem.diagnostics.error(
            stmt.environmentName().span(),
            "ACCEPT FROM ENVIRONMENT variable name must be alphanumeric or string literal");
      }
    }
    if (target == null) {
      return;
    }
    if (target.isUsageIndex()) {
      sem.diagnostics.error(
          stmt.target().span(),
          "USAGE INDEX item '" + target.cobolName() + "' cannot be used in ACCEPT; use SET");
      return;
    }
    if (target.isObjectRef()) {
      sem.diagnostics.error(
          stmt.target().span(),
          "OBJECT REFERENCE item '" + target.cobolName() + "' cannot be used in ACCEPT");
      return;
    }
    boolean stringSource =
        stmt.source() == AcceptSource.STDIN
            || stmt.source() == AcceptSource.COMMAND_LINE
            || stmt.source() == AcceptSource.ENVIRONMENT_VALUE
            || stmt.source() == AcceptSource.ENVIRONMENT;
    if (!stringSource && !stmt.target().hasRefMod() && target.isAlphabetic()) {
      sem.diagnostics.error(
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
          ResolvedRef ref = sem.resolveRef(target);
          if (ref == null) {
            continue;
          }
          if (!(ref instanceof ResolvedRef.ConditionNameRef)) {
            sem.diagnostics.error(
                target.span(),
                "SET ... TO TRUE target '" + target.name() + "' must be a level 88 condition name");
          }
        }
      }
      case SetStmt.ToValue toValue -> {
        // Resolve source operand first.
        boolean srcIsIndex = false;
        boolean srcIsInt = false;
        boolean srcIsObjectRef = false;
        boolean srcIsNull = false;
        ResolvedDataItem srcObjectItem = null;
        boolean srcOk = true;
        switch (toValue.value()) {
          case IdentifierRef idRef -> {
            ResolvedRef srcRef = sem.resolveRef(idRef);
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
              } else if (SemanticAnalyzer.isIntegerNumericRef(idRef, item)) {
                srcIsInt = true;
              } else {
                sem.diagnostics.error(
                    idRef.span(),
                    "SET ... TO source '"
                        + item.cobolName()
                        + "' must be an index name, object reference, or integer numeric item");
                srcOk = false;
              }
            } else {
              sem.diagnostics.error(
                  idRef.span(),
                  "Condition name '" + idRef.name() + "' cannot be used in SET ... TO");
              srcOk = false;
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              sem.diagnostics.error(num.span(), "SET ... TO literal must be an integer");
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
              sem.diagnostics.error(fig.span(), "SET ... TO source cannot be " + fig.kind());
              srcOk = false;
            }
          }
          case StringLiteral str -> {
            sem.diagnostics.error(str.span(), "SET ... TO source cannot be a string literal");
            srcOk = false;
          }
          case FunctionCall fn -> {
            SemanticAnalyzer.ExprKind k = analyzeFunctionCall(fn);
            if (k == SemanticAnalyzer.ExprKind.UNKNOWN) {
              srcOk = false;
            } else if (k != SemanticAnalyzer.ExprKind.NUMERIC) {
              sem.diagnostics.error(fn.span(), "SET ... TO source FUNCTION must be numeric");
              srcOk = false;
            } else if (!isIntegerFunctionCall(fn)) {
              sem.diagnostics.error(
                  fn.span(), "SET ... TO source FUNCTION '" + fn.name() + "' must be integer");
              srcOk = false;
            } else {
              srcIsInt = true;
            }
          }
        }

        for (IdentifierRef target : toValue.targets()) {
          ResolvedRef tRef = sem.resolveRef(target);
          if (tRef == null || !srcOk) {
            continue;
          }
          if (tRef instanceof ResolvedRef.IndexNameRef) {
            if (!srcIsIndex && !srcIsInt) {
              sem.diagnostics.error(
                  target.span(),
                  "SET index target '" + target.name() + "' requires an integer or index source");
            }
          } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (item.isObjectRef()) {
              if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
                sem.diagnostics.error(
                    target.span(), "Special register EXCEPTION-OBJECT is read-only");
              } else if (!srcIsObjectRef && !srcIsNull) {
                sem.diagnostics.error(
                    target.span(),
                    "SET OBJECT REFERENCE target '"
                        + item.cobolName()
                        + "' requires NULL or an OBJECT REFERENCE source");
              } else if (srcIsObjectRef) {
                Class<?> dstCls = sem.fileInteropAnalyzer.resolveObjectRefClass(item);
                Class<?> srcCls = sem.fileInteropAnalyzer.resolveObjectRefClass(srcObjectItem);
                if (dstCls != null && srcCls != null && !dstCls.isAssignableFrom(srcCls)) {
                  sem.diagnostics.error(
                      target.span(),
                      "Incompatible OBJECT REFERENCE assignment: cannot assign '"
                          + ClasspathResolver.javaSourceTypeName(srcCls)
                          + "' to '"
                          + ClasspathResolver.javaSourceTypeName(dstCls)
                          + "'");
                }
              }
            } else if (srcIsObjectRef || srcIsNull) {
              sem.diagnostics.error(
                  target.span(),
                  "OBJECT REFERENCE or NULL can only be assigned to a USAGE OBJECT REFERENCE"
                      + " target");
            } else if (item.isUsageIndex()) {
              if (!srcIsIndex && !srcIsInt) {
                sem.diagnostics.error(
                    target.span(),
                    "SET USAGE INDEX target '"
                        + item.cobolName()
                        + "' requires an integer or index source");
              }
            } else if (!srcIsIndex) {
              sem.diagnostics.error(
                  target.span(),
                  "SET data item target '" + item.cobolName() + "' requires an index name source");
            } else if (!SemanticAnalyzer.isIntegerNumericRef(target, item)) {
              sem.diagnostics.error(
                  target.span(),
                  "SET target '" + item.cobolName() + "' must be an integer numeric data item");
            }
          } else {
            sem.diagnostics.error(
                target.span(),
                "SET ... TO target '"
                    + target.name()
                    + "' must be an index name, object reference, or integer numeric data item");
          }
        }
      }
      case SetStmt.UpDownBy upDown -> {
        for (IdentifierRef target : upDown.targets()) {
          ResolvedRef tRef = sem.resolveRef(target);
          if (tRef == null) {
            continue;
          }
          boolean validTarget =
              tRef instanceof ResolvedRef.IndexNameRef
                  || (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                      && item.isUsageIndex());
          if (!validTarget) {
            sem.diagnostics.error(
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
            ResolvedRef dRef = sem.resolveRef(idRef);
            if (dRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (!SemanticAnalyzer.isIntegerNumericRef(idRef, item)) {
                sem.diagnostics.error(
                    idRef.span(),
                    "SET ... BY operand '"
                        + item.cobolName()
                        + "' must be an integer numeric item");
              }
            } else if (dRef != null) {
              sem.diagnostics.error(
                  idRef.span(),
                  "SET ... BY operand '" + idRef.name() + "' must be an integer numeric item");
            }
          }
          case NumericLiteral num -> {
            if (num.raw().indexOf('.') >= 0) {
              sem.diagnostics.error(num.span(), "SET ... BY literal must be an integer");
            }
          }
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.ZERO) {
              sem.diagnostics.error(fig.span(), "SET ... BY operand cannot be " + fig.kind());
            }
          }
          case StringLiteral str ->
              sem.diagnostics.error(str.span(), "SET ... BY operand cannot be a string literal");
          case FunctionCall fn -> {
            SemanticAnalyzer.ExprKind k = analyzeFunctionCall(fn);
            if (k != SemanticAnalyzer.ExprKind.UNKNOWN) {
              if (k != SemanticAnalyzer.ExprKind.NUMERIC) {
                sem.diagnostics.error(fn.span(), "SET ... BY operand FUNCTION must be numeric");
              } else if (!isIntegerFunctionCall(fn)) {
                sem.diagnostics.error(
                    fn.span(), "SET ... BY operand FUNCTION '" + fn.name() + "' must be integer");
              }
            }
          }
        }
      }
    }
  }

  private void analyzeInitialize(InitializeStmt stmt) {
    for (IdentifierRef target : stmt.targets()) {
      if (target.hasRefMod()) {
        sem.diagnostics.error(target.span(), "INITIALIZE target cannot be reference-modified");
      }
      ResolvedDataItem targetItem = sem.resolveDataItemWrite(target, "INITIALIZE");
      if (targetItem != null && targetItem.isObjectRef()) {
        sem.diagnostics.error(
            target.span(),
            "OBJECT REFERENCE item '" + targetItem.cobolName() + "' cannot be used in INITIALIZE");
      } else if (targetItem != null && targetItem.isUsageIndex()) {
        sem.diagnostics.error(
            target.span(),
            "USAGE INDEX item '"
                + targetItem.cobolName()
                + "' cannot be used in INITIALIZE; use SET");
      }
    }
    EnumSet<DataCategory> seenCategories = EnumSet.noneOf(DataCategory.class);
    for (InitializeStmt.ReplacingClause clause : stmt.replacing()) {
      if (!seenCategories.add(clause.category())) {
        sem.diagnostics.error(
            clause.span(),
            "Duplicate INITIALIZE REPLACING category '" + clause.category().name() + "'");
      }
      ResolvedDataItem valItem = null;
      boolean valUnknown = false;
      if (clause.value() instanceof IdentifierRef valRef) {
        valItem = sem.resolveDataItemRead(valRef, "INITIALIZE");
        valUnknown = (valItem == null);
      } else if (clause.value() instanceof FunctionCall fn) {
        SemanticAnalyzer.ExprKind kind = analyzeFunctionCall(fn);
        if (kind == SemanticAnalyzer.ExprKind.UNKNOWN) {
          continue;
        }
        switch (clause.category()) {
          case NUMERIC, NUMERIC_EDITED -> {
            if (kind != SemanticAnalyzer.ExprKind.NUMERIC) {
              sem.diagnostics.error(
                  clause.span(),
                  "INITIALIZE REPLACING "
                      + clause.category().name()
                      + " BY requires a numeric FUNCTION result");
            }
          }
          case ALPHANUMERIC, ALPHANUMERIC_EDITED -> {
            if (kind == SemanticAnalyzer.ExprKind.NUMERIC && !isIntegerFunctionCall(fn)) {
              sem.diagnostics.error(
                  clause.span(),
                  "INITIALIZE REPLACING "
                      + clause.category().name()
                      + " BY cannot use non-integer numeric FUNCTION '"
                      + fn.name()
                      + "'");
            }
          }
          case ALPHABETIC -> {
            if (kind == SemanticAnalyzer.ExprKind.NUMERIC) {
              sem.diagnostics.error(
                  clause.span(),
                  "INITIALIZE REPLACING ALPHABETIC BY cannot use numeric FUNCTION '"
                      + fn.name()
                      + "'");
            }
          }
        }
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
    if (value instanceof IdentifierRef && valItem == null) {
      return;
    }
    if (value instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      sem.diagnostics.error(
          span, "Figurative constant NULL cannot be used in INITIALIZE REPLACING");
      return;
    }
    if (value instanceof IdentifierRef && valItem.isObjectRef()) {
      sem.diagnostics.error(
          span,
          "OBJECT REFERENCE item '"
              + valItem.cobolName()
              + "' cannot be used in INITIALIZE REPLACING");
      return;
    }
    if (value instanceof IdentifierRef && valItem.isUsageIndex()) {
      sem.diagnostics.error(
          span,
          "USAGE INDEX item '" + valItem.cobolName() + "' cannot be used in INITIALIZE REPLACING");
      return;
    }
    switch (category) {
      case NUMERIC, NUMERIC_EDITED -> {
        switch (value) {
          case IdentifierRef idRef -> {
            if (idRef.hasRefMod()) {
              sem.diagnostics.error(
                  span,
                  "INITIALIZE REPLACING "
                      + category.name()
                      + " BY cannot use reference-modified item '"
                      + valItem.cobolName()
                      + "'");
            } else if (!valItem.isGroup() && !valItem.isNumeric() && !valItem.isNumericEdited()) {
              sem.diagnostics.error(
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
              sem.diagnostics.error(
                  span, "INITIALIZE REPLACING " + category.name() + " BY cannot use " + fig.kind());
            }
          }
          case StringLiteral ignored ->
              sem.diagnostics.error(
                  span,
                  "INITIALIZE REPLACING " + category.name() + " BY cannot use string literal");
          case FunctionCall ignored -> {}
        }
      }
      case ALPHANUMERIC, ALPHANUMERIC_EDITED -> {
        switch (value) {
          case IdentifierRef idRef -> {
            if (!idRef.hasRefMod()
                && valItem.isNumeric()
                && !SemanticAnalyzer.isIntegerNumeric(valItem)) {
              sem.diagnostics.error(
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
              sem.diagnostics.error(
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
          case IdentifierRef idRef -> {
            if (!idRef.hasRefMod() && (valItem.isNumeric() || valItem.isNumericEdited())) {
              sem.diagnostics.error(
                  span,
                  "INITIALIZE REPLACING ALPHABETIC BY cannot use numeric item '"
                      + valItem.cobolName()
                      + "'");
            }
          }
          case NumericLiteral ignored ->
              sem.diagnostics.error(
                  span, "INITIALIZE REPLACING ALPHABETIC BY cannot use numeric literal");
          case FigurativeLiteral fig -> {
            if (fig.kind() != FigurativeKind.SPACE
                && !(fig.kind() == FigurativeKind.ALL
                    && SemanticAnalyzer.isAlphabeticString(fig.allLiteral()))) {
              sem.diagnostics.error(
                  span, "INITIALIZE REPLACING ALPHABETIC BY cannot use " + fig.kind());
            }
          }
          case StringLiteral str -> {
            if (!SemanticAnalyzer.isAlphabeticString(str.value())) {
              sem.diagnostics.error(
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
        validateStringOperand(op, "STRING", true);
      }
      if (group.delimiter() != null) {
        validateStringOperand(group.delimiter(), "STRING", true);
      }
    }
    ResolvedDataItem intoItem = sem.resolveDataItemWrite(stmt.intoTarget(), "STRING");
    if (intoItem != null) {
      if (intoItem.isUsageIndex()) {
        sem.diagnostics.error(
            stmt.intoTarget().span(),
            "USAGE INDEX item '" + intoItem.cobolName() + "' cannot be used in STRING INTO");
      } else if (!SemanticAnalyzer.isAlphanumericLikeRef(stmt.intoTarget(), intoItem)) {
        sem.diagnostics.error(
            stmt.intoTarget().span(),
            "STRING INTO target '" + intoItem.cobolName() + "' must be alphanumeric or group");
      } else if (!stmt.intoTarget().hasRefMod()) {
        if (intoItem.isEdited()) {
          sem.diagnostics.error(
              stmt.intoTarget().span(),
              "STRING INTO target '" + intoItem.cobolName() + "' cannot be an edited data item");
        } else if (intoItem.isJustifiedRight()) {
          sem.diagnostics.error(
              stmt.intoTarget().span(),
              "STRING INTO target '" + intoItem.cobolName() + "' cannot be JUSTIFIED RIGHT");
        }
      }
    }
    if (stmt.pointer() != null) {
      validateStringPointer(
          stmt.pointer(), "STRING POINTER", stmt.intoTarget(), intoItem, "receiver length");
    }
    analyzeStatements(stmt.onOverflow());
    analyzeStatements(stmt.notOnOverflow());
  }

  private void analyzeUnstring(UnstringStmt stmt) {
    ResolvedDataItem srcItem = sem.resolveDataItemRead(stmt.source(), "UNSTRING");
    if (srcItem != null && !SemanticAnalyzer.isAlphanumericLikeRef(stmt.source(), srcItem)) {
      sem.diagnostics.error(
          stmt.source().span(),
          "UNSTRING source '" + srcItem.cobolName() + "' must be alphanumeric or group");
    }
    for (UnstringStmt.DelimiterSpec spec : stmt.delimiters()) {
      validateStringOperand(spec.value(), "UNSTRING", false);
    }
    for (UnstringStmt.IntoTarget t : stmt.intoTargets()) {
      ResolvedDataItem intoItem = sem.resolveDataItemWrite(t.target(), "UNSTRING INTO");
      if (intoItem != null && intoItem.isObjectRef()) {
        sem.diagnostics.error(
            t.target().span(),
            "OBJECT REFERENCE item '" + intoItem.cobolName() + "' cannot be used in UNSTRING INTO");
      } else if (intoItem != null && intoItem.isUsageIndex()) {
        sem.diagnostics.error(
            t.target().span(),
            "USAGE INDEX item '" + intoItem.cobolName() + "' cannot be used in UNSTRING INTO");
      } else if (intoItem != null
          && !t.target().hasRefMod()
          && (intoItem.isFloatingPoint() || intoItem.scalingPositions() != 0)) {
        sem.diagnostics.error(
            t.target().span(),
            "UNSTRING INTO target '"
                + intoItem.cobolName()
                + "' cannot be floating-point or P-scaled numeric");
      }
      if (t.delimiterIn() != null) {
        if (stmt.delimiters().isEmpty()) {
          sem.diagnostics.error(
              t.delimiterIn().span(), "UNSTRING DELIMITER IN requires a DELIMITED BY clause");
        }
        ResolvedDataItem dItem = sem.resolveDataItemWrite(t.delimiterIn(), "UNSTRING DELIMITER IN");
        if (dItem != null
            && (!SemanticAnalyzer.isAlphanumericLikeRef(t.delimiterIn(), dItem)
                || (!t.delimiterIn().hasRefMod()
                    && (dItem.isNumericEdited() || dItem.isAlphabetic())))) {
          sem.diagnostics.error(
              t.delimiterIn().span(),
              "UNSTRING DELIMITER IN '" + dItem.cobolName() + "' must be alphanumeric");
        }
      }
      if (t.countIn() != null) {
        validateUnscaledIntegerWrite(t.countIn(), "UNSTRING COUNT IN");
      }
    }
    if (stmt.pointer() != null) {
      validateStringPointer(
          stmt.pointer(), "UNSTRING POINTER", stmt.source(), srcItem, "source length");
    }
    if (stmt.tallying() != null) {
      validateUnscaledIntegerWrite(stmt.tallying(), "UNSTRING TALLYING");
    }
    analyzeStatements(stmt.onOverflow());
    analyzeStatements(stmt.notOnOverflow());
  }

  private void analyzeInspect(InspectStmt stmt) {
    boolean mutating = !stmt.replacements().isEmpty() || stmt.converting() != null;
    ResolvedDataItem target =
        mutating
            ? sem.resolveDataItemWrite(stmt.target(), "INSPECT")
            : sem.resolveDataItemRead(stmt.target(), "INSPECT");
    if (target != null
        && (!SemanticAnalyzer.isAlphanumericLikeRef(stmt.target(), target)
            || (!stmt.target().hasRefMod()
                && (target.isNumericEdited() || target.isBlankWhenZero())))) {
      sem.diagnostics.error(
          stmt.target().span(),
          "INSPECT target '" + target.cobolName() + "' must be alphanumeric, alphabetic, or group");
    }
    for (InspectStmt.TallyClause clause : stmt.tallies()) {
      ResolvedDataItem cnt = sem.resolveDataItemWrite(clause.counter(), "INSPECT TALLYING");
      if (cnt != null) {
        if (!SemanticAnalyzer.isNumericRef(clause.counter(), cnt)) {
          sem.diagnostics.error(
              clause.counter().span(),
              "INSPECT TALLYING counter '" + cnt.cobolName() + "' must be numeric");
        } else if (cnt.scalingPositions() != 0) {
          sem.diagnostics.error(
              clause.counter().span(),
              "INSPECT TALLYING counter '" + cnt.cobolName() + "' cannot use 'P' scaling");
        }
      }
      for (InspectStmt.TallyRule rule : clause.rules()) {
        if (rule.pattern() != null) {
          validateStringOperand(rule.pattern(), "INSPECT", false);
          Integer patLen = staticOperandLength(rule.pattern());
          if (patLen != null && patLen == 0) {
            sem.diagnostics.error(
                rule.pattern().span(), "INSPECT TALLYING pattern must not be empty");
          }
        }
        validateInspectBounds(rule.bounds());
      }
    }
    for (InspectStmt.ReplaceRule rule : stmt.replacements()) {
      if (rule.pattern() != null) {
        validateStringOperand(rule.pattern(), "INSPECT", false);
      }
      validateStringOperand(rule.replacement(), "INSPECT", false);
      if (rule.mode() == InspectStmt.ReplaceMode.CHARACTERS) {
        Integer replLen = staticOperandLength(rule.replacement());
        if (replLen != null && replLen != 1) {
          sem.diagnostics.error(
              rule.replacement().span(),
              "INSPECT REPLACING CHARACTERS replacement must have length 1");
        }
      } else {
        Integer patLen = staticOperandLength(rule.pattern());
        Integer replLen = staticOperandLength(rule.replacement());
        if (patLen != null && patLen == 0) {
          sem.diagnostics.error(
              rule.pattern().span(), "INSPECT REPLACING pattern must not be empty");
        } else if (replLen != null && replLen == 0) {
          sem.diagnostics.error(
              rule.replacement().span(), "INSPECT REPLACING replacement must not be empty");
        } else if (patLen != null
            && replLen != null
            && !(rule.replacement() instanceof FigurativeLiteral)
            && !patLen.equals(replLen)) {
          sem.diagnostics.error(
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
      validateStringOperand(conv.from(), "INSPECT", false);
      validateStringOperand(conv.to(), "INSPECT", false);
      Integer fromLen = staticOperandLength(conv.from());
      Integer toLen = staticOperandLength(conv.to());
      if ((fromLen != null && fromLen == 0) || (toLen != null && toLen == 0)) {
        sem.diagnostics.error(conv.span(), "INSPECT CONVERTING FROM and TO must not be empty");
      } else if (fromLen != null
          && toLen != null
          && !(conv.to() instanceof FigurativeLiteral)
          && !fromLen.equals(toLen)) {
        sem.diagnostics.error(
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
      validateStringOperand(b.delimiter(), "INSPECT", false);
      Integer delimLen = staticOperandLength(b.delimiter());
      if (delimLen != null && delimLen == 0) {
        sem.diagnostics.error(
            b.delimiter().span(), "INSPECT BEFORE/AFTER INITIAL delimiter must not be empty");
      }
      if (b.kind() == InspectStmt.BoundKind.BEFORE) {
        if (seenBefore) {
          sem.diagnostics.error(b.span(), "Duplicate BEFORE clause in INSPECT");
        }
        seenBefore = true;
      } else {
        if (seenAfter) {
          sem.diagnostics.error(b.span(), "Duplicate AFTER clause in INSPECT");
        }
        seenAfter = true;
      }
    }
  }

  private void validateStringOperand(Operand op, String context, boolean allowIntegerIdentifier) {
    SemanticAnalyzer.ExprKind kind = analyzeOperand(op);
    if (kind == SemanticAnalyzer.ExprKind.UNKNOWN) {
      return;
    }
    switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolvedRefs.get(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          sem.diagnostics.error(
              ref.span(),
              "Index name '" + idx.cobolName() + "' cannot be used in " + context + "; use SET");
        } else if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          if (ref.hasRefMod()) {
            return;
          }
          if (item.isObjectRef()) {
            sem.diagnostics.error(
                ref.span(),
                "OBJECT REFERENCE item '" + item.cobolName() + "' cannot be used in " + context);
          } else if (item.isUsageIndex()) {
            sem.diagnostics.error(
                ref.span(),
                "USAGE INDEX item '"
                    + item.cobolName()
                    + "' cannot be used in "
                    + context
                    + "; use SET");
          } else if (allowIntegerIdentifier
              && SemanticAnalyzer.isIntegerNumeric(item)
              && item.scalingPositions() != 0) {
            sem.diagnostics.error(
                ref.span(), context + " operand '" + item.cobolName() + "' cannot use 'P' scaling");
          } else if (!item.isString()
              && !item.isGroup()
              && !(allowIntegerIdentifier && SemanticAnalyzer.isIntegerNumeric(item))) {
            sem.diagnostics.error(
                ref.span(),
                context
                    + " operand '"
                    + item.cobolName()
                    + "' must be "
                    + (allowIntegerIdentifier
                        ? "alphanumeric, alphabetic, group, or integer numeric"
                        : "alphanumeric, alphabetic, or group"));
          }
        }
      }
      case StringLiteral ignored -> {}
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.NULL) {
          sem.diagnostics.error(
              fig.span(), "Figurative constant NULL cannot be used in " + context);
        }
      }
      case NumericLiteral ignored ->
          sem.diagnostics.error(op.span(), context + " operand cannot be a numeric literal");
      case FunctionCall fn -> {
        if (kind != SemanticAnalyzer.ExprKind.ALPHANUMERIC) {
          sem.diagnostics.error(
              fn.span(), context + " operand FUNCTION " + fn.name() + " must be alphanumeric");
        }
      }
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
      ResolvedRef r = sem.resolvedRefs.get(ref);
      if (r instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
          && item.isString()
          && !hasVariableGroupWidth(item)) {
        return item.length();
      }
    }
    return null;
  }

  private ResolvedDataItem validateUnscaledIntegerWrite(IdentifierRef ref, String role) {
    ResolvedDataItem item = sem.resolveDataItemWrite(ref, role);
    if (item == null) {
      return null;
    }
    if (!SemanticAnalyzer.isIntegerNumericRef(ref, item)) {
      sem.diagnostics.error(
          ref.span(), role + " '" + item.cobolName() + "' must be an integer numeric item");
      return null;
    }
    if (item.scalingPositions() != 0) {
      sem.diagnostics.error(
          ref.span(), role + " '" + item.cobolName() + "' cannot use 'P' scaling");
      return null;
    }
    return item;
  }

  private void validateStringPointer(
      IdentifierRef ptrRef,
      String role,
      IdentifierRef areaRef,
      ResolvedDataItem areaItem,
      String areaKind) {
    ResolvedDataItem ptrItem = validateUnscaledIntegerWrite(ptrRef, role);
    if (ptrItem != null && SemanticAnalyzer.isAlphanumericLikeRef(areaRef, areaItem)) {
      long required = (long) maxPointerAreaLength(areaRef, areaItem) + 1L;
      if (!DataDivisionValidator.canHoldRecordLength(ptrItem, required)) {
        sem.diagnostics.error(
            ptrRef.span(),
            role
                + " '"
                + ptrItem.cobolName()
                + "' cannot hold "
                + areaKind
                + " + 1 ("
                + required
                + ")");
      }
    }
  }

  private static int maxPointerAreaLength(IdentifierRef ref, ResolvedDataItem item) {
    int baseLen = item.storageByteLength();
    if (!ref.hasRefMod()) {
      return baseLen;
    }
    Long staticStart = evalStaticLong(ref.refMod().start());
    int maxFromStart =
        (staticStart != null && staticStart >= 1)
            ? (staticStart <= baseLen ? baseLen - (int) staticStart.longValue() + 1 : 0)
            : baseLen;
    if (ref.refMod().length() == null) {
      return maxFromStart;
    }
    Long staticLen = evalStaticLong(ref.refMod().length());
    if (staticLen != null) {
      if (staticLen <= 0) {
        return 0;
      }
      return (int) Math.min(staticLen, maxFromStart);
    }
    return maxFromStart;
  }

  static Long evalStaticLong(Expr expr) {
    return switch (expr) {
      case OperandExpr(Operand op, SourceSpan ignored) ->
          switch (op) {
            case NumericLiteral num -> {
              try {
                yield num.value().longValueExact();
              } catch (ArithmeticException ex) {
                yield null;
              }
            }
            case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> 0L;
            default -> null;
          };
      case UnaryExpr(UnaryOp op, Expr inner, SourceSpan ignored) -> {
        Long val = evalStaticLong(inner);
        if (val == null) {
          yield null;
        }
        yield switch (op) {
          case PLUS -> val;
          case MINUS -> val == Long.MIN_VALUE ? null : -val;
        };
      }
      case BinaryExpr(Expr left, BinaryOp op, Expr right, SourceSpan ignored) -> {
        Long l = evalStaticLong(left);
        Long r = evalStaticLong(right);
        if (l == null || r == null) {
          yield null;
        }
        try {
          yield switch (op) {
            case ADD -> Math.addExact(l, r);
            case SUB -> Math.subtractExact(l, r);
            case MUL -> Math.multiplyExact(l, r);
            case DIV -> (r != 0 && l % r == 0) ? (l / r) : null;
            case POW -> powExact(l, r);
          };
        } catch (ArithmeticException ex) {
          yield null;
        }
      }
    };
  }

  private static Long powExact(long base, long exp) {
    // Matches runtime unchecked CblData.pow semantics (0 ** 0 = 1) using bounded exact arithmetic.
    if (exp == 0L) {
      return 1L;
    }
    if (base == 0L) {
      return exp > 0L ? 0L : null;
    }
    if (base == 1L) {
      return 1L;
    }
    if (base == -1L) {
      return (exp & 1L) == 0L ? 1L : -1L;
    }
    if (exp < 0L || exp > 63L) {
      return null;
    }
    long result = 1L;
    long factor = base;
    long e = exp;
    try {
      while (e > 0L) {
        if ((e & 1L) != 0L) {
          result = Math.multiplyExact(result, factor);
        }
        e >>>= 1;
        if (e > 0L) {
          factor = Math.multiplyExact(factor, factor);
        }
      }
      return result;
    } catch (ArithmeticException ex) {
      return null;
    }
  }

  private static boolean hasVariableGroupWidth(ResolvedDataItem item) {
    // Any ODO table inside the group (leading, middle, trailing, or nested inside a table
    // element) changes the group's byte width at runtime.
    for (ResolvedDataItem child : item.children()) {
      if (child.isRedefines()) {
        continue;
      }
      OccursDimension dimension = child.ownDimension();
      if (dimension != null && dimension.isVariable() && child.byteLength() > 0) {
        return true;
      }
      if (child.isGroup() && hasVariableGroupWidth(child)) {
        return true;
      }
    }
    return false;
  }

  private void analyzeSearch(SearchStmt stmt) {
    if (stmt.table().hasRefMod()) {
      sem.diagnostics.error(
          stmt.table().refMod().span(), "SEARCH target cannot be reference-modified");
    }
    for (Expr sub : stmt.table().subscripts()) {
      SemanticAnalyzer.ExprKind k = analyzeExpr(sub);
      if (k != SemanticAnalyzer.ExprKind.UNKNOWN && !SemanticAnalyzer.isNumericOrZero(k)) {
        sem.diagnostics.error(sub.span(), "Subscript expression must be numeric");
      }
    }
    ResolvedRef resolvedTable = sem.resolveRefInternal(stmt.table(), false);
    ResolvedDataItem tableItem = null;
    OccursDimension tableDim = null;
    ResolvedIndexName primaryIndex = null;

    if (resolvedTable instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      tableItem = item;
      if (item.ast().occurs() == null) {
        sem.diagnostics.error(
            stmt.table().span(),
            "SEARCH target '" + item.cobolName() + "' must have an OCCURS clause");
      } else {
        int expectedOuterSubs = item.dimensions().size() - 1;
        if (stmt.table().subscripts().size() != expectedOuterSubs) {
          sem.diagnostics.error(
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
          sem.diagnostics.error(
              stmt.table().span(),
              "SEARCH target '" + item.cobolName() + "' must have an INDEXED BY clause");
        } else {
          String firstIdxName = item.ast().occurs().indexedBy().getFirst();
          SymbolTable.ResolutionResult idxRes = sem.symbols.resolve(firstIdxName, List.of());
          if (idxRes
              instanceof
              SymbolTable.ResolutionResult.Found(ResolvedRef.IndexNameRef(ResolvedIndexName idx))) {
            primaryIndex = idx;
          }
        }
      }
    } else if (resolvedTable != null) {
      sem.diagnostics.error(
          stmt.table().span(), "SEARCH target '" + stmt.table().name() + "' must be a table item");
    }

    if (stmt.varying() != null) {
      if (stmt.all()) {
        sem.diagnostics.error(stmt.varying().span(), "VARYING is not allowed with SEARCH ALL");
      } else {
        ResolvedRef vRef = sem.resolveRef(stmt.varying());
        if (vRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem vItem)) {
          if (!vItem.isUsageIndex()
              && !SemanticAnalyzer.isIntegerNumericRef(stmt.varying(), vItem)) {
            sem.diagnostics.error(
                stmt.varying().span(),
                "SEARCH VARYING '"
                    + vItem.cobolName()
                    + "' must be an index name, USAGE INDEX, or integer numeric item");
          }
          if (primaryIndex != null) {
            for (Expr sub : stmt.varying().subscripts()) {
              if (exprReferencesIndex(sub, primaryIndex)) {
                sem.diagnostics.error(
                    sub.span(),
                    "SEARCH VARYING '"
                        + vItem.cobolName()
                        + "' cannot be subscripted by primary index '"
                        + primaryIndex.cobolName()
                        + "'");
              }
            }
          }
        } else if (vRef != null && !(vRef instanceof ResolvedRef.IndexNameRef)) {
          sem.diagnostics.error(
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
        sem.diagnostics.error(stmt.span(), "SEARCH ALL must have exactly one WHEN clause");
      }
      if (tableDim != null) {
        if (tableDim.keys().isEmpty()) {
          sem.diagnostics.error(
              stmt.table().span(),
              "SEARCH ALL target '"
                  + tableItem.cobolName()
                  + "' requires an OCCURS ASCENDING/DESCENDING KEY clause");
        } else if (!stmt.whenClauses().isEmpty()) {
          List<ComparisonCondition> conjuncts = new ArrayList<>();
          if (!collectSearchAllConjuncts(stmt.whenClauses().getFirst().condition(), conjuncts)) {
            sem.diagnostics.error(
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
                sem.diagnostics.error(
                    cmp.span(), "SEARCH ALL WHEN condition only supports '=' comparisons");
                hasConjunctError = true;
                continue;
              }
              SearchKeyCandidate leftCand =
                  classifySearchKeyCandidate(
                      cmp.left(), tableItem, stmt.table().subscripts(), primaryIndex);
              SearchKeyCandidate rightCand =
                  classifySearchKeyCandidate(
                      cmp.right(), tableItem, stmt.table().subscripts(), primaryIndex);
              ResolvedDataItem matchedKey;
              Expr valExpr;
              if (leftCand.validKey() != null && rightCand.validKey() == null) {
                matchedKey = leftCand.validKey();
                valExpr = cmp.right();
              } else if (rightCand.validKey() != null && leftCand.validKey() == null) {
                matchedKey = rightCand.validKey();
                valExpr = cmp.left();
              } else {
                if (leftCand.errorMessage() != null) {
                  sem.diagnostics.error(leftCand.errorSpan(), leftCand.errorMessage());
                } else if (rightCand.errorMessage() != null) {
                  sem.diagnostics.error(rightCand.errorSpan(), rightCand.errorMessage());
                } else if (!leftCand.invalidTableRef() && !rightCand.invalidTableRef()) {
                  sem.diagnostics.error(
                      cmp.span(),
                      "SEARCH ALL WHEN comparison must compare a table KEY item against a search value");
                }
                hasConjunctError = true;
                continue;
              }
              if (primaryIndex != null && exprReferencesIndex(valExpr, primaryIndex)) {
                sem.diagnostics.error(
                    valExpr.span(),
                    "SEARCH ALL WHEN search value cannot reference table index '"
                        + primaryIndex.cobolName()
                        + "'");
                hasConjunctError = true;
                continue;
              }
              if (!declaredKeys.containsKey(matchedKey)) {
                sem.diagnostics.error(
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
                sem.diagnostics.error(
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
                sem.diagnostics.error(
                    stmt.whenClauses().getFirst().condition().span(),
                    "SEARCH ALL WHEN condition must match the primary KEY of '"
                        + tableItem.cobolName()
                        + "'");
              } else if (keyMatches.size() != conjuncts.size()) {
                sem.diagnostics.error(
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
      sem.resolvedSearches.put(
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

  private record SearchKeyCandidate(
      ResolvedDataItem validKey,
      SourceSpan errorSpan,
      String errorMessage,
      boolean invalidTableRef) {}

  private SearchKeyCandidate classifySearchKeyCandidate(
      Expr expr,
      ResolvedDataItem tableItem,
      List<Expr> outerSubscripts,
      ResolvedIndexName primaryIndex) {
    if (!(expr instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored))) {
      return new SearchKeyCandidate(null, null, null, false);
    }
    ResolvedRef r = sem.resolvedRefs.get(ref);
    if (!(r instanceof ResolvedRef.DataItemRef(ResolvedDataItem item))
        || !DataDivisionValidator.isAncestorOrSelf(tableItem, item)) {
      return new SearchKeyCandidate(null, null, null, false);
    }
    if (ref.hasRefMod()) {
      return new SearchKeyCandidate(
          null,
          ref.refMod().span(),
          "SEARCH ALL WHEN key '" + item.cobolName() + "' cannot be reference-modified",
          true);
    }
    int expectedSubscripts = outerSubscripts.size() + 1;
    if (ref.subscripts().size() != expectedSubscripts) {
      return new SearchKeyCandidate(null, null, null, true);
    }
    for (int i = 0; i < outerSubscripts.size(); i++) {
      if (!exprsStructurallyEqual(ref.subscripts().get(i), outerSubscripts.get(i))) {
        return new SearchKeyCandidate(
            null,
            ref.subscripts().get(i).span(),
            "SEARCH ALL WHEN key '"
                + item.cobolName()
                + "' outer subscript must match searched table '"
                + tableItem.cobolName()
                + "'",
            true);
      }
    }
    if (primaryIndex != null) {
      Expr idxSub = ref.subscripts().getLast();
      boolean matchesPrimaryIndex =
          idxSub instanceof OperandExpr(IdentifierRef idxRef, SourceSpan ignored2)
              && !idxRef.hasRefMod()
              && idxRef.subscripts().isEmpty()
              && sem.resolvedRefs.get(idxRef)
                  instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)
              && idx == primaryIndex;
      if (!matchesPrimaryIndex) {
        return new SearchKeyCandidate(
            null,
            idxSub.span(),
            "SEARCH ALL WHEN key '"
                + item.cobolName()
                + "' must be subscripted by primary index '"
                + primaryIndex.cobolName()
                + "'",
            true);
      }
    }
    return new SearchKeyCandidate(item, null, null, false);
  }

  private boolean exprReferencesIndex(Expr expr, ResolvedIndexName index) {
    return switch (expr) {
      case OperandExpr(Operand op, SourceSpan ignored) -> operandReferencesIndex(op, index);
      case UnaryExpr(UnaryOp ignoredOp, Expr inner, SourceSpan ignoredSpan) ->
          exprReferencesIndex(inner, index);
      case BinaryExpr(Expr left, BinaryOp ignoredOp, Expr right, SourceSpan ignoredSpan) ->
          exprReferencesIndex(left, index) || exprReferencesIndex(right, index);
    };
  }

  private boolean operandReferencesIndex(Operand op, ResolvedIndexName index) {
    return switch (op) {
      case IdentifierRef ref -> {
        if (sem.resolvedRefs.get(ref) instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)
            && idx == index) {
          yield true;
        }
        for (Expr sub : ref.subscripts()) {
          if (exprReferencesIndex(sub, index)) {
            yield true;
          }
        }
        if (ref.hasRefMod()) {
          IdentifierRef.RefMod rm = ref.refMod();
          if (exprReferencesIndex(rm.start(), index)
              || (rm.length() != null && exprReferencesIndex(rm.length(), index))) {
            yield true;
          }
        }
        yield false;
      }
      case FunctionCall fn -> {
        for (Expr arg : fn.arguments()) {
          if (exprReferencesIndex(arg, index)) {
            yield true;
          }
        }
        if (fn.hasRefMod()) {
          IdentifierRef.RefMod rm = fn.refMod();
          if (exprReferencesIndex(rm.start(), index)
              || (rm.length() != null && exprReferencesIndex(rm.length(), index))) {
            yield true;
          }
        }
        yield false;
      }
      case Literal ignored -> false;
    };
  }

  private static boolean exprsStructurallyEqual(Expr a, Expr b) {
    if (a == b) {
      return true;
    }
    if (a == null || b == null) {
      return false;
    }
    return switch (a) {
      case OperandExpr(Operand oa, SourceSpan ignored) ->
          b instanceof OperandExpr(Operand ob, SourceSpan ignored2)
              && operandsStructurallyEqual(oa, ob);
      case UnaryExpr(UnaryOp opA, Expr innerA, SourceSpan ignored) ->
          b instanceof UnaryExpr(UnaryOp opB, Expr innerB, SourceSpan ignored2)
              && opA == opB
              && exprsStructurallyEqual(innerA, innerB);
      case BinaryExpr(Expr leftA, BinaryOp opA, Expr rightA, SourceSpan ignored) ->
          b instanceof BinaryExpr(Expr leftB, BinaryOp opB, Expr rightB, SourceSpan ignored2)
              && opA == opB
              && exprsStructurallyEqual(leftA, leftB)
              && exprsStructurallyEqual(rightA, rightB);
    };
  }

  private static boolean operandsStructurallyEqual(Operand a, Operand b) {
    return switch (a) {
      case IdentifierRef ra -> {
        if (!(b instanceof IdentifierRef rb)
            || !NamingUtil.canonicalCobolKey(ra.name())
                .equals(NamingUtil.canonicalCobolKey(rb.name()))
            || ra.qualifiers().size() != rb.qualifiers().size()
            || ra.subscripts().size() != rb.subscripts().size()
            || ra.hasRefMod() != rb.hasRefMod()) {
          yield false;
        }
        for (int i = 0; i < ra.qualifiers().size(); i++) {
          if (!NamingUtil.canonicalCobolKey(ra.qualifiers().get(i))
              .equals(NamingUtil.canonicalCobolKey(rb.qualifiers().get(i)))) {
            yield false;
          }
        }
        for (int i = 0; i < ra.subscripts().size(); i++) {
          if (!exprsStructurallyEqual(ra.subscripts().get(i), rb.subscripts().get(i))) {
            yield false;
          }
        }
        yield !ra.hasRefMod()
            || (exprsStructurallyEqual(ra.refMod().start(), rb.refMod().start())
                && exprsStructurallyEqual(ra.refMod().length(), rb.refMod().length()));
      }
      case NumericLiteral na ->
          b instanceof NumericLiteral nb && na.value().compareTo(nb.value()) == 0;
      case StringLiteral sa -> b instanceof StringLiteral sb && sa.value().equals(sb.value());
      case FigurativeLiteral fa ->
          b instanceof FigurativeLiteral fb
              && fa.kind() == fb.kind()
              && Objects.equals(fa.allLiteral(), fb.allLiteral());
      case FunctionCall fa -> {
        if (!(b instanceof FunctionCall fb)
            || !NamingUtil.canonicalCobolKey(fa.name())
                .equals(NamingUtil.canonicalCobolKey(fb.name()))
            || fa.arguments().size() != fb.arguments().size()
            || fa.hasRefMod() != fb.hasRefMod()) {
          yield false;
        }
        for (int i = 0; i < fa.arguments().size(); i++) {
          if (!exprsStructurallyEqual(fa.arguments().get(i), fb.arguments().get(i))) {
            yield false;
          }
        }
        yield !fa.hasRefMod()
            || (exprsStructurallyEqual(fa.refMod().start(), fb.refMod().start())
                && exprsStructurallyEqual(fa.refMod().length(), fb.refMod().length()));
      }
    };
  }

  SemanticAnalyzer.ExprKind analyzeFunctionCall(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    List<SemanticAnalyzer.ExprKind> argKinds = new ArrayList<>(fn.arguments().size());
    for (Expr arg : fn.arguments()) {
      SemanticAnalyzer.ExprKind kind = analyzeExpr(arg);
      if (kind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE
          || kind == SemanticAnalyzer.ExprKind.OBJECT_REF
          || (kind == SemanticAnalyzer.ExprKind.INDEX_DATA && !"LENGTH".equals(name))) {
        sem.diagnostics.error(
            arg.span(),
            (kind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE
                    ? "Figurative constant NULL"
                    : (kind == SemanticAnalyzer.ExprKind.OBJECT_REF
                        ? "OBJECT REFERENCE"
                        : "USAGE INDEX"))
                + " cannot be passed as an argument to FUNCTION "
                + name);
        argKinds.add(SemanticAnalyzer.ExprKind.UNKNOWN);
      } else {
        argKinds.add(kind);
      }
    }
    if (fn.hasRefMod()) {
      SemanticAnalyzer.ExprKind startKind = analyzeExpr(fn.refMod().start());
      if (startKind != SemanticAnalyzer.ExprKind.UNKNOWN
          && !SemanticAnalyzer.isNumericOrZero(startKind)) {
        sem.diagnostics.error(
            fn.refMod().start().span(), "Reference modification start position must be numeric");
      }
      if (fn.refMod().length() != null) {
        SemanticAnalyzer.ExprKind lenKind = analyzeExpr(fn.refMod().length());
        if (lenKind != SemanticAnalyzer.ExprKind.UNKNOWN
            && !SemanticAnalyzer.isNumericOrZero(lenKind)) {
          sem.diagnostics.error(
              fn.refMod().length().span(), "Reference modification length must be numeric");
        }
      }
    }

    SemanticAnalyzer.ExprKind resultKind =
        switch (name) {
          case "LENGTH" -> {
            if (fn.arguments().size() != 1) {
              sem.diagnostics.error(fn.span(), "FUNCTION LENGTH requires exactly 1 argument");
            } else if (argKinds.getFirst() != SemanticAnalyzer.ExprKind.UNKNOWN) {
              validateLengthFunctionArg(fn.arguments().getFirst(), argKinds.getFirst());
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
          case "TRIM", "UPPER-CASE", "LOWER-CASE", "REVERSE" -> {
            if (fn.arguments().size() != 1) {
              sem.diagnostics.error(fn.span(), "FUNCTION " + name + " requires exactly 1 argument");
            } else if (argKinds.getFirst() != SemanticAnalyzer.ExprKind.UNKNOWN
                && !SemanticAnalyzer.isNonNumeric(argKinds.getFirst())) {
              sem.diagnostics.error(
                  fn.arguments().getFirst().span(),
                  "FUNCTION " + name + " argument must be alphanumeric");
            }
            yield SemanticAnalyzer.ExprKind.ALPHANUMERIC;
          }
          case "CURRENT-DATE" -> {
            if (!fn.arguments().isEmpty()) {
              sem.diagnostics.error(fn.span(), "FUNCTION CURRENT-DATE takes no arguments");
            }
            yield SemanticAnalyzer.ExprKind.ALPHANUMERIC;
          }
          case "NUMVAL" -> {
            if (fn.arguments().size() != 1) {
              sem.diagnostics.error(fn.span(), "FUNCTION NUMVAL requires exactly 1 argument");
            } else if (argKinds.getFirst() != SemanticAnalyzer.ExprKind.UNKNOWN
                && !SemanticAnalyzer.isNonNumeric(argKinds.getFirst())) {
              sem.diagnostics.error(
                  fn.arguments().getFirst().span(),
                  "FUNCTION NUMVAL argument must be alphanumeric");
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
          case "NUMVAL-C" -> {
            if (fn.arguments().isEmpty() || fn.arguments().size() > 2) {
              sem.diagnostics.error(fn.span(), "FUNCTION NUMVAL-C requires 1 or 2 arguments");
            } else {
              for (int i = 0; i < fn.arguments().size(); i++) {
                if (argKinds.get(i) != SemanticAnalyzer.ExprKind.UNKNOWN
                    && !SemanticAnalyzer.isNonNumeric(argKinds.get(i))) {
                  sem.diagnostics.error(
                      fn.arguments().get(i).span(),
                      "FUNCTION NUMVAL-C argument must be alphanumeric");
                }
              }
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
          case "INTEGER" -> {
            if (fn.arguments().size() != 1) {
              sem.diagnostics.error(fn.span(), "FUNCTION INTEGER requires exactly 1 argument");
            } else if (argKinds.getFirst() != SemanticAnalyzer.ExprKind.UNKNOWN
                && !SemanticAnalyzer.isNumericOrZero(argKinds.getFirst())) {
              sem.diagnostics.error(
                  fn.arguments().getFirst().span(), "FUNCTION INTEGER argument must be numeric");
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
          case "MOD" -> {
            if (fn.arguments().size() != 2) {
              sem.diagnostics.error(fn.span(), "FUNCTION MOD requires exactly 2 arguments");
            } else {
              for (int i = 0; i < 2; i++) {
                if (argKinds.get(i) != SemanticAnalyzer.ExprKind.UNKNOWN
                    && !SemanticAnalyzer.isNumericOrZero(argKinds.get(i))) {
                  sem.diagnostics.error(
                      fn.arguments().get(i).span(), "FUNCTION MOD arguments must be numeric");
                }
              }
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
          case "MAX", "MIN" -> {
            if (fn.arguments().isEmpty()) {
              sem.diagnostics.error(
                  fn.span(), "FUNCTION " + name + " requires at least 1 argument");
              yield SemanticAnalyzer.ExprKind.UNKNOWN;
            }
            boolean anyNumeric = false;
            boolean anyNonNumeric = false;
            for (SemanticAnalyzer.ExprKind k : argKinds) {
              if (SemanticAnalyzer.isNumericOrZero(k)) {
                anyNumeric = true;
              } else if (SemanticAnalyzer.isNonNumeric(k)) {
                anyNonNumeric = true;
              }
            }
            if (anyNumeric && anyNonNumeric) {
              sem.diagnostics.error(
                  fn.span(),
                  "FUNCTION " + name + " arguments must be either all numeric or all alphanumeric");
              yield SemanticAnalyzer.ExprKind.UNKNOWN;
            }
            yield anyNonNumeric
                ? SemanticAnalyzer.ExprKind.ALPHANUMERIC
                : SemanticAnalyzer.ExprKind.NUMERIC;
          }
          default -> {
            sem.diagnostics.error(fn.span(), "Unknown intrinsic function '" + fn.name() + "'");
            yield SemanticAnalyzer.ExprKind.UNKNOWN;
          }
        };

    if (fn.hasRefMod() && resultKind == SemanticAnalyzer.ExprKind.NUMERIC) {
      sem.diagnostics.error(
          fn.refMod().span(),
          "Reference modification is not allowed on numeric FUNCTION " + fn.name());
    }
    if (resultKind == SemanticAnalyzer.ExprKind.NUMERIC && isLongRangeIntegerFunctionCall(fn)) {
      sem.longRangeIntegerCalls.add(fn);
    }
    return resultKind;
  }

  private void validateLengthFunctionArg(Expr arg, SemanticAnalyzer.ExprKind argKind) {
    if (!(arg instanceof OperandExpr(Operand op, SourceSpan ignoredSpan))) {
      sem.diagnostics.error(
          arg.span(), "FUNCTION LENGTH argument must be a data item or alphanumeric expression");
      return;
    }
    switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolvedRefs.get(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          sem.diagnostics.error(
              ref.span(),
              "Index name '" + idx.cobolName() + "' cannot be passed to FUNCTION LENGTH");
        }
      }
      case StringLiteral ignored -> {}
      case FigurativeLiteral ignored -> {}
      case NumericLiteral ignored ->
          sem.diagnostics.error(arg.span(), "FUNCTION LENGTH argument cannot be a numeric literal");
      case FunctionCall inner -> {
        if (argKind != SemanticAnalyzer.ExprKind.ALPHANUMERIC) {
          sem.diagnostics.error(
              arg.span(),
              "FUNCTION LENGTH argument FUNCTION " + inner.name() + " must be alphanumeric");
        }
      }
    }
  }

  boolean isLongRangeIntegerFunctionCall(FunctionCall fn) {
    return isLongRangeIntegerFunctionCall(fn, false);
  }

  private boolean isLongRangeIntegerFunctionCall(FunctionCall fn, boolean underUnary) {
    if (fn.hasRefMod()) {
      return false;
    }
    return switch (fn.name().toUpperCase(Locale.ROOT)) {
      case "LENGTH" -> true;
      case "INTEGER" ->
          fn.arguments().size() == 1
              && isLongRangeNumericExpr(fn.arguments().getFirst(), underUnary);
      case "MOD", "MAX", "MIN" ->
          !fn.arguments().isEmpty()
              && fn.arguments().stream().allMatch(arg -> isLongRangeIntegerExpr(arg, underUnary));
      default -> false;
    };
  }

  private boolean isLongRangeNumericExpr(Expr expr, boolean underUnary) {
    return switch (expr) {
      case OperandExpr(Operand op, SourceSpan ignored) ->
          switch (op) {
            case NumericLiteral lit -> isLongRangeFloorLiteral(lit);
            case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
            case StringLiteral ignoredStr -> false;
            case IdentifierRef ref -> {
              ResolvedRef resolved = sem.resolvedRefs.get(ref);
              yield switch (resolved) {
                case ResolvedRef.IndexNameRef ignoredIdx -> true;
                case ResolvedRef.DataItemRef(ResolvedDataItem item) ->
                    !ref.hasRefMod()
                        && (item.isUsageIndex()
                            || (item.isNumeric()
                                && !item.isFloatingPoint()
                                && item.integerDigits() <= 18
                                && isLongRangeSafeItem(item, underUnary)));
                case null, default -> false;
              };
            }
            case FunctionCall inner -> isLongRangeIntegerFunctionCall(inner, underUnary);
          };
      case UnaryExpr(UnaryOp ignoredOp, Expr inner, SourceSpan ignoredSpan) ->
          isLongRangeNumericExpr(inner, true);
      case BinaryExpr ignored -> false;
    };
  }

  private static boolean isLongRangeFloorLiteral(NumericLiteral lit) {
    try {
      long posFloor = lit.value().setScale(0, RoundingMode.FLOOR).longValueExact();
      long negFloor = lit.value().negate().setScale(0, RoundingMode.FLOOR).longValueExact();
      return posFloor > Long.MIN_VALUE && negFloor > Long.MIN_VALUE;
    } catch (ArithmeticException e) {
      return false;
    }
  }

  private boolean isLongRangeIntegerExpr(Expr expr, boolean underUnary) {
    return switch (expr) {
      case OperandExpr(Operand op, SourceSpan ignored) ->
          switch (op) {
            case NumericLiteral lit -> isLongRangeNumericLiteral(lit);
            case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
            case StringLiteral ignoredStr -> false;
            case IdentifierRef ref -> {
              ResolvedRef resolved = sem.resolvedRefs.get(ref);
              yield switch (resolved) {
                case ResolvedRef.IndexNameRef ignoredIdx -> true;
                case ResolvedRef.DataItemRef(ResolvedDataItem item) ->
                    item.isUsageIndex()
                        || (SemanticAnalyzer.isIntegerNumericRef(ref, item)
                            && item.javaType() != JavaTypeKind.BIG_DECIMAL
                            && isLongRangeSafeItem(item, underUnary));
                case null, default -> false;
              };
            }
            case FunctionCall inner -> isLongRangeIntegerFunctionCall(inner, underUnary);
          };
      case UnaryExpr(UnaryOp ignoredOp, Expr inner, SourceSpan ignoredSpan) ->
          isLongRangeIntegerExpr(inner, true);
      case BinaryExpr ignored -> false;
    };
  }

  private static boolean isLongRangeSafeItem(ResolvedDataItem item, boolean underUnary) {
    if (item.isComp5() && item.comp5ByteWidth() == 8 && (!item.signed() || underUnary)) {
      return false;
    }
    if (item.storageKind() == StorageKind.BUFFER
        && DataLayoutCalculator.isBinaryUsage(item.effectiveUsage())) {
      if (item.byteLength() == 8 && !item.isComp5()) {
        return false;
      }
      if (item.scalingPositions() > 0
          && !DataLayoutCalculator.bufferedBinaryFitsLong(item.ast().pic())) {
        return false;
      }
    }
    return true;
  }

  private static boolean isLongRangeNumericLiteral(NumericLiteral lit) {
    try {
      return lit.value().longValueExact() > Long.MIN_VALUE;
    } catch (ArithmeticException e) {
      return false;
    }
  }

  boolean isIntegerFunctionCall(FunctionCall fn) {
    if (fn.hasRefMod()) {
      return false;
    }
    return switch (fn.name().toUpperCase(Locale.ROOT)) {
      case "LENGTH", "INTEGER" -> true;
      case "MOD", "MAX", "MIN" ->
          !fn.arguments().isEmpty() && fn.arguments().stream().allMatch(this::isIntegerValuedExpr);
      default -> false;
    };
  }

  private boolean isIntegerValuedExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr(Operand op, SourceSpan ignored) ->
          switch (op) {
            case NumericLiteral num ->
                num.raw().indexOf('.') < 0 && num.raw().toUpperCase(Locale.ROOT).indexOf('E') < 0;
            case IdentifierRef ref -> {
              if (ref.hasRefMod()) {
                yield false;
              }
              ResolvedRef resolved = sem.resolvedRefs.get(ref);
              if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
                yield item.isUsageIndex()
                    || (item.isNumeric()
                        && !item.isFloatingPoint()
                        && item.fractionalDigits() == 0);
              }
              yield resolved instanceof ResolvedRef.IndexNameRef;
            }
            case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
            case FunctionCall fn -> isIntegerFunctionCall(fn);
            case StringLiteral ignored2 -> false;
          };
      case UnaryExpr(UnaryOp ignored, Expr inner, SourceSpan ignored2) ->
          isIntegerValuedExpr(inner);
      case BinaryExpr(Expr left, BinaryOp op, Expr right, SourceSpan ignored) ->
          op != BinaryOp.DIV
              && op != BinaryOp.POW
              && isIntegerValuedExpr(left)
              && isIntegerValuedExpr(right);
    };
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
        ResolvedRef resolved = sem.resolveRef(condName.conditionName());
        if (resolved != null && !(resolved instanceof ResolvedRef.ConditionNameRef)) {
          sem.diagnostics.error(
              condName.span(),
              "'"
                  + condName.conditionName().name()
                  + "' is not a level 88 condition name and requires a relational comparison");
        }
      }
      case ClassCondition classCond -> validateClassCondition(classCond);
      case OmittedCondition omittedCond -> {
        ResolvedRef resolved = sem.resolveRef(omittedCond.subject());
        if (omittedCond.subject().hasRefMod()) {
          sem.diagnostics.error(
              omittedCond.span(),
              "Reference modification is not allowed in IS OMITTED condition for '"
                  + omittedCond.subject().name()
                  + "'");
        } else if (!omittedCond.subject().subscripts().isEmpty()) {
          sem.diagnostics.error(
              omittedCond.span(),
              "Subscripts are not allowed in IS OMITTED condition for '"
                  + omittedCond.subject().name()
                  + "'");
        } else if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          if (!item.isLinkage() || (item.ast().level() != 1 && item.ast().level() != 77)) {
            sem.diagnostics.error(
                omittedCond.span(),
                "IS OMITTED requires a level 01 or 77 LINKAGE SECTION parameter, not '"
                    + item.cobolName()
                    + "'");
          } else {
            dev.cblang.ast.UsingParam.ParamMode paramMode = sem.usingParamModes.get(item);
            if (paramMode == null) {
              sem.diagnostics.error(
                  omittedCond.span(),
                  "IS OMITTED parameter '"
                      + item.cobolName()
                      + "' is not declared in PROCEDURE DIVISION USING");
            } else if (paramMode == dev.cblang.ast.UsingParam.ParamMode.VALUE) {
              sem.diagnostics.error(
                  omittedCond.span(),
                  "IS OMITTED is not allowed for BY VALUE parameter '" + item.cobolName() + "'");
            }
          }
        } else if (resolved != null) {
          sem.diagnostics.error(
              omittedCond.span(),
              "IS OMITTED requires a level 01 or 77 LINKAGE SECTION parameter, not '"
                  + omittedCond.subject().name()
                  + "'");
        }
      }
      case SignCondition signCond -> {
        SemanticAnalyzer.ExprKind k = analyzeExpr(signCond.operand());
        if (k != SemanticAnalyzer.ExprKind.UNKNOWN && !SemanticAnalyzer.isNumericOrZero(k)) {
          sem.diagnostics.error(signCond.span(), "Sign condition requires a numeric operand");
        }
      }
      case ComparisonCondition cmp -> {
        if (cmp.abbreviatedObject()
            && cmp.right() instanceof OperandExpr(IdentifierRef ref, var ignored)
            && !ref.hasRefMod()
            && sem.symbols.resolve(ref.name(), ref.qualifiers())
                instanceof SymbolTable.ResolutionResult.Found(ResolvedRef.ConditionNameRef cnr)) {
          sem.resolveRef(ref);
          break;
        }
        SemanticAnalyzer.ExprKind leftKind = analyzeExpr(cmp.left());
        SemanticAnalyzer.ExprKind rightKind = analyzeExpr(cmp.right());
        if (!SemanticAnalyzer.areComparable(leftKind, rightKind)) {
          sem.diagnostics.error(
              cmp.span(),
              "Incompatible types in comparison: cannot compare "
                  + SemanticAnalyzer.describeExprKind(leftKind)
                  + " with "
                  + SemanticAnalyzer.describeExprKind(rightKind));
        } else if ((leftKind == SemanticAnalyzer.ExprKind.OBJECT_REF
                || leftKind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE
                || rightKind == SemanticAnalyzer.ExprKind.OBJECT_REF
                || rightKind == SemanticAnalyzer.ExprKind.NULL_FIGURATIVE)
            && cmp.op() != ComparisonOp.EQ) {
          sem.diagnostics.error(
              cmp.span(), "Object reference comparison only supports '=' and 'NOT ='");
        } else if (cmp.op() == ComparisonOp.EQ
            && leftKind == SemanticAnalyzer.ExprKind.OBJECT_REF
            && rightKind == SemanticAnalyzer.ExprKind.OBJECT_REF) {
          Class<?> leftCls = resolveExprObjectRefClass(cmp.left());
          Class<?> rightCls = resolveExprObjectRefClass(cmp.right());
          if (!SemanticAnalyzer.areObjectRefTypesComparable(leftCls, rightCls)) {
            sem.diagnostics.error(
                cmp.span(),
                "Incompatible object reference types in comparison: cannot compare '"
                    + ClasspathResolver.javaSourceTypeName(leftCls)
                    + "' with '"
                    + ClasspathResolver.javaSourceTypeName(rightCls)
                    + "'");
          }
        }
      }
    }
  }

  private Class<?> resolveExprObjectRefClass(Expr expr) {
    if (expr instanceof OperandExpr(IdentifierRef ref, SourceSpan ignored)
        && !ref.hasRefMod()
        && sem.resolvedRefs.get(ref) instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
      return sem.fileInteropAnalyzer.resolveObjectRefClass(item);
    }
    return null;
  }

  private void validateClassCondition(ClassCondition classCond) {
    Operand op = classCond.operand();
    SemanticAnalyzer.ExprKind kind = analyzeOperand(op);
    if (kind == SemanticAnalyzer.ExprKind.UNKNOWN) {
      return;
    }
    boolean isNumericClass = classCond.kind() == ClassCondition.ClassKind.NUMERIC;
    String classLabel = isNumericClass ? "NUMERIC" : "ALPHABETIC";
    switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolvedRefs.get(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          sem.diagnostics.error(
              classCond.span(),
              classLabel
                  + " class condition cannot be applied to index name '"
                  + idx.cobolName()
                  + "'");
        } else if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && !ref.hasRefMod()) {
          if (item.isObjectRef()) {
            sem.diagnostics.error(
                classCond.span(),
                classLabel
                    + " class condition cannot be applied to OBJECT REFERENCE item '"
                    + item.cobolName()
                    + "'");
          } else if (item.isUsageIndex()) {
            sem.diagnostics.error(
                classCond.span(),
                classLabel
                    + " class condition cannot be applied to USAGE INDEX item '"
                    + item.cobolName()
                    + "'");
          } else if (isNumericClass) {
            if (item.isFloatingPoint()) {
              sem.diagnostics.error(
                  classCond.span(),
                  "NUMERIC class condition cannot be applied to floating-point item '"
                      + item.cobolName()
                      + "'");
            } else if (item.isAlphabetic()) {
              sem.diagnostics.error(
                  classCond.span(),
                  "NUMERIC class condition cannot be applied to alphabetic item '"
                      + item.cobolName()
                      + "'");
            }
          } else if (item.isNumeric()) {
            sem.diagnostics.error(
                classCond.span(),
                "ALPHABETIC class condition cannot be applied to a numeric operand");
          }
        }
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.NULL) {
          sem.diagnostics.error(
              classCond.span(),
              classLabel + " class condition cannot be applied to figurative constant NULL");
        } else if (!isNumericClass && fig.kind() == FigurativeKind.ZERO) {
          sem.diagnostics.error(
              classCond.span(),
              "ALPHABETIC class condition cannot be applied to a numeric operand");
        }
      }
      case NumericLiteral ignored ->
          sem.diagnostics.error(
              classCond.span(),
              classLabel + " class condition cannot be applied to a numeric literal");
      case StringLiteral ignored -> {}
      case FunctionCall fn -> {
        if (kind != SemanticAnalyzer.ExprKind.ALPHANUMERIC) {
          sem.diagnostics.error(
              classCond.span(),
              classLabel + " class condition cannot be applied to numeric FUNCTION " + fn.name());
        }
      }
    }
  }

  SemanticAnalyzer.ExprKind analyzeExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr operandExpr -> analyzeOperand(operandExpr.operand());
      case UnaryExpr unaryExpr -> {
        SemanticAnalyzer.ExprKind inner = analyzeExpr(unaryExpr.operand());
        if (inner == SemanticAnalyzer.ExprKind.UNKNOWN) {
          yield SemanticAnalyzer.ExprKind.UNKNOWN;
        }
        if (!SemanticAnalyzer.isNumericOrZero(inner)) {
          sem.diagnostics.error(
              unaryExpr.operand().span(), "Unary operator requires a numeric operand");
          yield SemanticAnalyzer.ExprKind.UNKNOWN;
        }
        yield SemanticAnalyzer.ExprKind.NUMERIC;
      }
      case BinaryExpr binaryExpr -> {
        SemanticAnalyzer.ExprKind leftKind = analyzeExpr(binaryExpr.left());
        SemanticAnalyzer.ExprKind rightKind = analyzeExpr(binaryExpr.right());
        boolean ok = true;
        if (leftKind == SemanticAnalyzer.ExprKind.UNKNOWN) {
          ok = false;
        } else if (!SemanticAnalyzer.isNumericOrZero(leftKind)) {
          sem.diagnostics.error(
              binaryExpr.left().span(), "Arithmetic operator requires a numeric left operand");
          ok = false;
        }
        if (rightKind == SemanticAnalyzer.ExprKind.UNKNOWN) {
          ok = false;
        } else if (!SemanticAnalyzer.isNumericOrZero(rightKind)) {
          sem.diagnostics.error(
              binaryExpr.right().span(), "Arithmetic operator requires a numeric right operand");
          ok = false;
        }
        yield ok ? SemanticAnalyzer.ExprKind.NUMERIC : SemanticAnalyzer.ExprKind.UNKNOWN;
      }
    };
  }

  private SemanticAnalyzer.ExprKind analyzeOperand(Operand operand) {
    return switch (operand) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolveRef(ref);
        if (resolved == null) {
          yield SemanticAnalyzer.ExprKind.UNKNOWN;
        }
        if (ref.hasRefMod()) {
          yield SemanticAnalyzer.ExprKind.ALPHANUMERIC;
        }
        yield switch (resolved) {
          case ResolvedRef.IndexNameRef ignored -> SemanticAnalyzer.ExprKind.NUMERIC;
          case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) -> {
            sem.diagnostics.error(
                ref.span(),
                "Condition name '" + cond.cobolName() + "' cannot be used as a value operand");
            yield SemanticAnalyzer.ExprKind.UNKNOWN;
          }
          case ResolvedRef.DataItemRef(ResolvedDataItem item) -> {
            if (item.isObjectRef()) {
              yield SemanticAnalyzer.ExprKind.OBJECT_REF;
            }
            if (item.isUsageIndex()) {
              yield SemanticAnalyzer.ExprKind.INDEX_DATA;
            }
            if (item.isAlphabetic()) {
              yield SemanticAnalyzer.ExprKind.ALPHABETIC;
            }
            if (item.isAlphanumeric() || item.isEdited()) {
              yield SemanticAnalyzer.ExprKind.ALPHANUMERIC;
            }
            yield SemanticAnalyzer.ExprKind.NUMERIC;
          }
        };
      }
      case NumericLiteral num -> SemanticAnalyzer.ExprKind.NUMERIC;
      case StringLiteral str -> SemanticAnalyzer.ExprKind.STRING_LITERAL;
      case FigurativeLiteral fig ->
          switch (fig.kind()) {
            case ZERO -> SemanticAnalyzer.ExprKind.ZERO_FIGURATIVE;
            case SPACE -> SemanticAnalyzer.ExprKind.SPACE_FIGURATIVE;
            case HIGH_VALUE, LOW_VALUE, QUOTE, ALL ->
                SemanticAnalyzer.ExprKind.ALPHANUMERIC_FIGURATIVE;
            case NULL -> SemanticAnalyzer.ExprKind.NULL_FIGURATIVE;
          };
      case FunctionCall fn -> analyzeFunctionCall(fn);
    };
  }

  private void validateNumericOperand(Operand operand, String statementName) {
    switch (operand) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef) {
          return;
        }
        if (resolved instanceof ResolvedRef.ConditionNameRef(ResolvedConditionName cond)) {
          sem.diagnostics.error(
              ref.span(),
              statementName + " operand '" + cond.cobolName() + "' cannot be a condition name");
          return;
        }
        if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && !SemanticAnalyzer.isNumericRef(ref, item)) {
          sem.diagnostics.error(
              ref.span(), statementName + " operand '" + ref.name() + "' must be numeric");
        }
      }
      case NumericLiteral num -> {}
      case FigurativeLiteral fig -> {
        if (fig.kind() != FigurativeKind.ZERO) {
          sem.diagnostics.error(fig.span(), statementName + " operand cannot be " + fig.kind());
        }
      }
      case StringLiteral str ->
          sem.diagnostics.error(str.span(), statementName + " operand cannot be a string literal");
      case FunctionCall fn -> {
        SemanticAnalyzer.ExprKind k = analyzeFunctionCall(fn);
        if (k != SemanticAnalyzer.ExprKind.UNKNOWN && k != SemanticAnalyzer.ExprKind.NUMERIC) {
          sem.diagnostics.error(
              fn.span(), statementName + " operand FUNCTION " + fn.name() + " must be numeric");
        }
      }
    }
  }

  private void validateNumericTargetOperand(Operand operand, String statementName) {
    if (operand instanceof IdentifierRef ref) {
      validateNumericTarget(ref, statementName);
    } else {
      sem.diagnostics.error(
          operand.span(),
          "Target of " + statementName + " must be a numeric identifier, not a literal");
    }
  }

  private void validateNumericTarget(IdentifierRef target, String statementName) {
    ResolvedDataItem item = sem.resolveDataItemWrite(target, statementName);
    if (item != null && !SemanticAnalyzer.isNumericRef(target, item)) {
      sem.diagnostics.error(
          target.span(), statementName + " target '" + target.name() + "' must be numeric");
    }
  }

  private void validateNumericOrEditedTarget(IdentifierRef target, String statementName) {
    ResolvedDataItem item = sem.resolveDataItemWrite(target, statementName);
    if (item != null && (target.hasRefMod() || (!item.isNumeric() && !item.isNumericEdited()))) {
      sem.diagnostics.error(
          target.span(),
          statementName + " target '" + target.name() + "' must be numeric or numeric-edited");
    }
  }

  private void analyzeCall(CallStmt stmt) {
    sem.hasCalls = true;
    sem.recordedCalls.add(stmt);
    validateProgramTarget(stmt.target(), "CALL");
    if (stmt.target() instanceof StringLiteral strLit && !strLit.value().isBlank()) {
      String targetName = strLit.value().trim();
      String targetKey = NamingUtil.canonicalCobolKey(targetName);
      AnalyzedProgram.ResolvedNestedCall visible = sem.visibleNestedTargets.get(targetKey);
      if (visible != null) {
        sem.resolvedNestedCalls.put(stmt, visible);
      } else if (sem.enclosingAncestorKeys.contains(targetKey)) {
        sem.diagnostics.error(
            strLit.span(),
            "Nested program '"
                + sem.currentProgramId
                + "' cannot CALL enclosing program '"
                + targetName
                + "'");
      } else if (sem.allNestedKeysInUnit.contains(targetKey)
          && !targetKey.equals(NamingUtil.canonicalCobolKey(sem.currentProgramId.trim()))) {
        sem.diagnostics.error(
            strLit.span(),
            "Nested program '"
                + targetName
                + "' is not visible from '"
                + sem.currentProgramId
                + "' (must be a direct child or an enclosing IS COMMON sibling)");
      }
    }
    for (CallArg arg : stmt.usingArgs()) {
      if (arg.omitted()) {
        if (arg.mode() == CallArgMode.CONTENT) {
          sem.diagnostics.error(
              arg.span(), "OMITTED cannot be passed BY CONTENT in CALL statement");
        }
        continue;
      }
      if (arg.mode() == CallArgMode.REFERENCE) {
        if (!(arg.value() instanceof IdentifierRef ref)) {
          sem.diagnostics.error(
              arg.span(), "CALL BY REFERENCE argument must be a data item identifier");
        } else {
          ResolvedDataItem item = sem.resolveDataItemWrite(ref, "CALL BY REFERENCE");
          if (item != null && item.isUsageIndex()) {
            sem.diagnostics.error(
                ref.span(),
                "USAGE INDEX item '"
                    + item.cobolName()
                    + "' cannot be passed BY REFERENCE in CALL statement");
          } else if (item == SymbolTable.RETURN_CODE_ITEM) {
            sem.diagnostics.error(
                ref.span(),
                "Special register RETURN-CODE cannot be passed BY REFERENCE in CALL statement; use"
                    + " BY CONTENT or BY VALUE");
          }
        }
      } else if (arg.value() != null) {
        analyzeOperand(arg.value());
      } else {
        SemanticAnalyzer.ExprKind k = analyzeExpr(arg.valueExpr());
        if (k != SemanticAnalyzer.ExprKind.UNKNOWN && !SemanticAnalyzer.isNumericOrZero(k)) {
          sem.diagnostics.error(arg.span(), "CALL BY VALUE arithmetic expression must be numeric");
        }
      }
    }
    if (stmt.returningTarget() != null) {
      IdentifierRef retRef = stmt.returningTarget();
      ResolvedDataItem retItem = sem.resolveDataItemWrite(retRef, "CALL RETURNING");
      if (retItem != null) {
        if (retItem.isUsageIndex()) {
          sem.diagnostics.error(
              retRef.span(),
              "USAGE INDEX item '"
                  + retItem.cobolName()
                  + "' cannot be used as CALL RETURNING target");
        } else if (retRef.hasRefMod()) {
          sem.diagnostics.error(
              retRef.span(),
              "Reference-modified item '"
                  + retRef.name()
                  + "' cannot be used as CALL RETURNING target");
        }
      }
    }
    analyzeStatements(stmt.onException());
    analyzeStatements(stmt.notOnException());
  }

  private void analyzeCancel(CancelStmt stmt) {
    sem.hasCalls = true;
    validateProgramTarget(stmt.target(), "CANCEL");
    if (stmt.target() instanceof StringLiteral strLit && !strLit.value().isBlank()) {
      String targetName = strLit.value().trim();
      String targetKey = NamingUtil.canonicalCobolKey(targetName);
      String selfKey = NamingUtil.canonicalCobolKey(sem.currentProgramId.trim());
      if (sem.enclosingAncestorKeys.contains(targetKey)) {
        sem.diagnostics.error(
            strLit.span(),
            "Nested program '"
                + sem.currentProgramId
                + "' cannot CANCEL enclosing program '"
                + targetName
                + "'");
      } else if (targetKey.equals(selfKey) && !sem.enclosingAncestorKeys.isEmpty()) {
        sem.diagnostics.error(
            strLit.span(), "Nested program '" + sem.currentProgramId + "' cannot CANCEL itself");
      } else {
        AnalyzedProgram.ResolvedNestedCall visible = sem.visibleNestedTargets.get(targetKey);
        if (visible != null) {
          sem.resolvedNestedCancels.put(stmt, visible);
        } else if (sem.allNestedKeysInUnit.contains(targetKey)) {
          sem.diagnostics.error(
              strLit.span(),
              "Nested program '"
                  + targetName
                  + "' is not visible from '"
                  + sem.currentProgramId
                  + "' for CANCEL");
        }
      }
    }
  }

  private void validateProgramTarget(Operand target, String verb) {
    if (target instanceof Literal lit) {
      if (!(lit instanceof StringLiteral str)) {
        sem.diagnostics.error(
            target.span(), verb + " target must be an alphanumeric literal or identifier");
      } else if (str.value().isBlank()) {
        sem.diagnostics.error(str.span(), verb + " program name must not be blank");
      }
    } else if (target instanceof IdentifierRef ref) {
      SemanticAnalyzer.ExprKind kind = analyzeOperand(ref);
      if (kind != SemanticAnalyzer.ExprKind.UNKNOWN
          && kind != SemanticAnalyzer.ExprKind.ALPHANUMERIC
          && kind != SemanticAnalyzer.ExprKind.ALPHABETIC) {
        sem.diagnostics.error(
            ref.span(),
            verb + " target identifier '" + ref.name() + "' must be alphanumeric or a group item");
      }
    } else {
      sem.diagnostics.error(
          target.span(), verb + " target must be an alphanumeric literal or identifier");
    }
  }
}
