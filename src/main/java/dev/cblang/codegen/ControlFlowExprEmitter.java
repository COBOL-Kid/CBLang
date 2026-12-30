package dev.cblang.codegen;

import dev.cblang.ast.AddStmt;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitKind;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OmittedCondition;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.WriteStmt;
import dev.cblang.runtime.data.CblEdit;
import dev.cblang.semantic.ControlFlowMode;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.ProcedureTable;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class ControlFlowExprEmitter {
  private final JavaCodeGenerator.Emitter em;
  private boolean sizeErrorContext;

  ControlFlowExprEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  boolean enterSizeErrorContext() {
    boolean previous = sizeErrorContext;
    sizeErrorContext = true;
    return previous;
  }

  void exitSizeErrorContext(boolean previous) {
    sizeErrorContext = previous;
  }

  boolean emitStopRun(StopRunStmt stmt, int indent) {
    if (stmt.returning() != null) {
      em.line(indent, "_cblCtx.setReturnCode(" + emitReturnCodeIntExpr(stmt.returning()) + ");");
    }
    if (stmt.goback()) {
      if (em.isSubprogram) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_EXIT_PROGRAM);
        em.emittedExitProgram = true;
        em.line(indent, "if (" + em.isSubprogramExpr() + ") {");
        em.line(indent + 1, "throw CblExitProgram.INSTANCE;");
        em.line(indent, "}");
      } else {
        em.line(indent, "if (_cblCtx.programRegistry().isSubprogramInvocation(this)) {");
        switch (em.mode) {
          case FLAT -> em.line(indent + 1, "return;");
          case STRUCTURED -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_EXIT_PROGRAM);
            em.emittedExitProgram = true;
            em.line(indent + 1, "throw CblExitProgram.INSTANCE;");
          }
          case DISPATCHER -> em.line(indent + 1, "return _STOP;");
        }
        em.line(indent, "}");
      }
    }
    em.line(indent, "_cblCtx.programRegistry().closeAll();");
    if (em.isSubprogram) {
      if (em.mode != ControlFlowMode.STRUCTURED && !stmt.goback()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_STOP_RUN);
        em.emittedStopRun = true;
        em.line(indent, "if (" + em.isSubprogramExpr() + ") {");
        em.line(indent + 1, "throw CblStopRun.INSTANCE;");
        em.line(indent, "}");
      }
    } else if (!stmt.goback()) {
      em.line(indent, "_cblCtx.programRegistry().stopRunIfSubprogram(this);");
    }
    switch (em.mode) {
      case FLAT -> em.line(indent, "return;");
      case STRUCTURED -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_STOP_RUN);
        em.emittedStopRun = true;
        em.line(indent, "throw CblStopRun.INSTANCE;");
      }
      case DISPATCHER -> em.line(indent, "return _STOP;");
    }
    return true;
  }

  private String emitReturnCodeIntExpr(Operand op) {
    String exact = tryEmitExactLong(new OperandExpr(op, op.span()));
    if (exact != null) {
      return "(int) (" + exact + ")";
    }
    if (isFloatingPoint(op)) {
      return "(int) (" + toDoubleExpr(op) + ")";
    }
    return toBigDecimalExpr(op) + ".intValue()";
  }

  boolean emitExit(ExitStmt stmt, int indent) {
    return switch (stmt.kind()) {
      case PARAGRAPH_NOP -> false;
      case PERFORM -> {
        JavaCodeGenerator.Emitter.PerfFrame frame = em.perfFrames.peek();
        if (frame == null) {
          throw new IllegalStateException("EXIT PERFORM outside PERFORM frame");
        }
        frame.emittedExit = true;
        em.line(indent, frame.exitStmt);
        yield true;
      }
      case PERFORM_CYCLE -> {
        JavaCodeGenerator.Emitter.PerfFrame frame = em.perfFrames.peek();
        if (frame == null) {
          throw new IllegalStateException("EXIT PERFORM CYCLE outside PERFORM frame");
        }
        frame.emittedCycle = true;
        em.line(indent, frame.cycleStmt);
        yield true;
      }
      case PARAGRAPH -> {
        em.line(indent, em.mode == ControlFlowMode.DISPATCHER ? "return _NEXT;" : "return;");
        yield true;
      }
      case SECTION -> {
        if (em.mode == ControlFlowMode.DISPATCHER) {
          em.line(indent, "return _EXIT_SEC;");
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_EXIT_SECTION);
          em.emittedExitSection = true;
          String expr =
              em.currentSectionIndex >= 0
                  ? "CblExitSection.forSection(" + em.currentSectionIndex + ")"
                  : "CblExitSection.INSTANCE";
          em.line(indent, "throw " + expr + ";");
        }
        yield true;
      }
      case PROGRAM -> {
        if (em.isSubprogram) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_EXIT_PROGRAM);
          em.emittedExitProgram = true;
          em.line(indent, "if (" + em.isSubprogramExpr() + ") {");
          em.line(indent + 1, "throw CblExitProgram.INSTANCE;");
          em.line(indent, "}");
        }
        // EXIT PROGRAM is a no-op when executing as the main program (Decision #3).
        yield false;
      }
    };
  }

  boolean emitGoTo(GoToStmt stmt, int indent) {
    if (!stmt.isComputed()) {
      ProcedureTable.ResolvedProcedure target = em.program.resolveProcedure(stmt.targets().get(0));
      em.line(indent, "return " + target.startPc() + ";");
      return true;
    }
    String tmp = em.nextTemp();
    ResolvedRef depResolved = em.resolveRef(stmt.dependingOn());
    if (depResolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem depItem)
        && depItem.javaType() == JavaTypeKind.BIG_DECIMAL) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.line(indent, "BigDecimal " + tmp + " = " + em.emitRead(stmt.dependingOn()) + ";");
      em.line(
          indent,
          "if ("
              + tmp
              + ".compareTo(BigDecimal.ONE) >= 0 && "
              + tmp
              + ".compareTo(BigDecimal.valueOf("
              + stmt.targets().size()
              + "L)) <= 0) {");
      em.line(indent + 1, "switch (" + tmp + ".intValue()) {");
    } else {
      em.line(
          indent,
          "long "
              + tmp
              + " = "
              + em.moveArithEmitter.emitIntegerOperandAsLong(stmt.dependingOn())
              + ";");
      em.line(indent, "if (" + tmp + " >= 1L && " + tmp + " <= " + stmt.targets().size() + "L) {");
      em.line(indent + 1, "switch ((int) " + tmp + ") {");
    }
    for (int i = 0; i < stmt.targets().size(); i++) {
      ProcedureTable.ResolvedProcedure target = em.program.resolveProcedure(stmt.targets().get(i));
      em.line(indent + 2, "case " + (i + 1) + " -> { return " + target.startPc() + "; }");
    }
    em.line(indent + 2, "default -> {}");
    em.line(indent + 1, "}");
    em.line(indent, "}");
    return false;
  }

  private record ExitPerformScan(boolean hasExit, boolean hasCycle) {}

  private static ExitPerformScan scanInlinePerformExits(List<Statement> stmts) {
    boolean[] flags = new boolean[2]; // [0] = hasExit, [1] = hasCycle
    scanStatementsForExitPerform(stmts, flags);
    return new ExitPerformScan(flags[0], flags[1]);
  }

  private static void scanStatementsForExitPerform(List<Statement> stmts, boolean[] flags) {
    for (Statement s : stmts) {
      switch (s) {
        case ExitStmt exit -> {
          if (exit.kind() == ExitKind.PERFORM) {
            flags[0] = true;
          } else if (exit.kind() == ExitKind.PERFORM_CYCLE) {
            flags[1] = true;
          }
        }
        case IfStmt ifStmt -> {
          scanStatementsForExitPerform(ifStmt.thenBranch(), flags);
          scanStatementsForExitPerform(ifStmt.elseBranch(), flags);
        }
        case EvaluateStmt evalStmt -> {
          for (EvaluateStmt.WhenBranch branch : evalStmt.whenBranches()) {
            scanStatementsForExitPerform(branch.body(), flags);
          }
          scanStatementsForExitPerform(evalStmt.whenOther(), flags);
        }
        case AddStmt add -> {
          scanStatementsForExitPerform(add.onSizeError(), flags);
          scanStatementsForExitPerform(add.notOnSizeError(), flags);
        }
        case SubtractStmt sub -> {
          scanStatementsForExitPerform(sub.onSizeError(), flags);
          scanStatementsForExitPerform(sub.notOnSizeError(), flags);
        }
        case MultiplyStmt mul -> {
          scanStatementsForExitPerform(mul.onSizeError(), flags);
          scanStatementsForExitPerform(mul.notOnSizeError(), flags);
        }
        case DivideStmt div -> {
          scanStatementsForExitPerform(div.onSizeError(), flags);
          scanStatementsForExitPerform(div.notOnSizeError(), flags);
        }
        case ComputeStmt comp -> {
          scanStatementsForExitPerform(comp.onSizeError(), flags);
          scanStatementsForExitPerform(comp.notOnSizeError(), flags);
        }
        case ReadStmt read -> {
          scanStatementsForExitPerform(read.atEnd(), flags);
          scanStatementsForExitPerform(read.notAtEnd(), flags);
          scanStatementsForExitPerform(read.invalidKey(), flags);
          scanStatementsForExitPerform(read.notInvalidKey(), flags);
        }
        case WriteStmt write -> {
          scanStatementsForExitPerform(write.invalidKey(), flags);
          scanStatementsForExitPerform(write.notInvalidKey(), flags);
        }
        case RewriteStmt rewrite -> {
          scanStatementsForExitPerform(rewrite.invalidKey(), flags);
          scanStatementsForExitPerform(rewrite.notInvalidKey(), flags);
        }
        case StartStmt start -> {
          scanStatementsForExitPerform(start.invalidKey(), flags);
          scanStatementsForExitPerform(start.notInvalidKey(), flags);
        }
        case DeleteStmt del -> {
          scanStatementsForExitPerform(del.invalidKey(), flags);
          scanStatementsForExitPerform(del.notInvalidKey(), flags);
        }
        case SearchStmt search -> {
          scanStatementsForExitPerform(search.atEnd(), flags);
          for (SearchStmt.WhenClause wc : search.whenClauses()) {
            scanStatementsForExitPerform(wc.statements(), flags);
          }
        }
        case StringStmt str -> {
          scanStatementsForExitPerform(str.onOverflow(), flags);
          scanStatementsForExitPerform(str.notOnOverflow(), flags);
        }
        case UnstringStmt unstr -> {
          scanStatementsForExitPerform(unstr.onOverflow(), flags);
          scanStatementsForExitPerform(unstr.notOnOverflow(), flags);
        }
        case InvokeStmt inv -> {
          scanStatementsForExitPerform(inv.onException(), flags);
          scanStatementsForExitPerform(inv.notOnException(), flags);
        }
        case CallStmt call -> {
          scanStatementsForExitPerform(call.onException(), flags);
          scanStatementsForExitPerform(call.notOnException(), flags);
        }
        // Do NOT descend into nested inline PERFORMs: their EXIT PERFORM targets themselves.
        default -> {}
      }
    }
  }

  boolean emitPerform(PerformStmt stmt, int indent) {
    ExitPerformScan scan =
        stmt.isInline()
            ? scanInlinePerformExits(stmt.inlineBody())
            : new ExitPerformScan(false, false);

    return switch (stmt.loop()) {
      case PerformStmt.PerformLoop.Once ignored -> {
        if (!stmt.isInline()) {
          emitOutOfLinePerformCall(stmt, indent);
          yield false;
        }
        if (scan.hasExit() || scan.hasCycle()) {
          String lbl = em.nextPerfLabel("_perf");
          JavaCodeGenerator.Emitter.PerfFrame frame =
              new JavaCodeGenerator.Emitter.PerfFrame("break " + lbl + ";", "break " + lbl + ";");
          em.perfFrames.push(frame);
          boolean bodyTerm;
          try {
            em.line(indent, lbl + ": {");
            bodyTerm = em.emitStatements(stmt.inlineBody(), indent + 1);
            em.line(indent, "}");
          } finally {
            em.perfFrames.pop();
          }
          yield bodyTerm && !frame.emittedExit && !frame.emittedCycle;
        }
        yield em.emitStatements(stmt.inlineBody(), indent);
      }
      case PerformStmt.PerformLoop.Times(Operand count) -> {
        String countVar = em.nextTemp();
        String idxVar = em.nextTemp();
        em.line(
            indent,
            "long " + countVar + " = " + em.moveArithEmitter.emitIntegerOperandAsLong(count) + ";");
        boolean labeled = scan.hasExit() || scan.hasCycle();
        String lbl = labeled ? em.nextPerfLabel("_perf") : null;
        String prefix = labeled ? lbl + ": " : "";
        em.line(
            indent,
            prefix
                + "for (long "
                + idxVar
                + " = 0L; "
                + idxVar
                + " < "
                + countVar
                + "; "
                + idxVar
                + "++) {");
        if (labeled) {
          em.perfFrames.push(
              new JavaCodeGenerator.Emitter.PerfFrame(
                  "break " + lbl + ";", "continue " + lbl + ";"));
        }
        try {
          emitPerformBody(stmt, indent + 1);
        } finally {
          if (labeled) {
            em.perfFrames.pop();
          }
        }
        em.line(indent, "}");
        yield false;
      }
      case PerformStmt.PerformLoop.Until(boolean testAfter, Condition cond) -> {
        if (!testAfter) {
          boolean labeled = scan.hasExit() || scan.hasCycle();
          String lbl = labeled ? em.nextPerfLabel("_perf") : null;
          String prefix = labeled ? lbl + ": " : "";
          em.line(indent, prefix + "while (true) {");
          em.line(indent + 1, "if (" + emitCondition(cond) + ") {");
          em.line(indent + 2, "break;");
          em.line(indent + 1, "}");
          if (labeled) {
            em.perfFrames.push(
                new JavaCodeGenerator.Emitter.PerfFrame(
                    "break " + lbl + ";", "continue " + lbl + ";"));
          }
          try {
            emitPerformBody(stmt, indent + 1);
          } finally {
            if (labeled) {
              em.perfFrames.pop();
            }
          }
          em.line(indent, "}");
          yield false;
        }
        // TEST AFTER UNTIL: use while (true) with trailing condition check so unconditionally
        // terminating bodies remain JLS 14.22 compliant.
        String exitLbl = scan.hasExit() ? em.nextPerfLabel("_perf") : null;
        String cycLbl = scan.hasCycle() ? em.nextPerfLabel("_perfCyc") : null;
        String prefix = exitLbl != null ? exitLbl + ": " : "";
        em.line(indent, prefix + "while (true) {");
        JavaCodeGenerator.Emitter.PerfFrame frame =
            (exitLbl != null || cycLbl != null)
                ? new JavaCodeGenerator.Emitter.PerfFrame(
                    exitLbl != null ? "break " + exitLbl + ";" : null,
                    cycLbl != null ? "break " + cycLbl + ";" : null)
                : null;
        if (frame != null) {
          em.perfFrames.push(frame);
        }
        boolean bodyTerm;
        try {
          if (cycLbl != null) {
            em.line(indent + 1, cycLbl + ": {");
            bodyTerm = emitPerformBody(stmt, indent + 2);
            em.line(indent + 1, "}");
          } else {
            bodyTerm = emitPerformBody(stmt, indent + 1);
          }
        } finally {
          if (frame != null) {
            em.perfFrames.pop();
          }
        }
        boolean emittedExit = frame != null && frame.emittedExit;
        boolean emittedCycle = frame != null && frame.emittedCycle;
        boolean loopTerminates;
        if (!bodyTerm || emittedCycle) {
          em.line(indent + 1, "if (" + emitCondition(cond) + ") {");
          em.line(indent + 2, "break;");
          em.line(indent + 1, "}");
          loopTerminates = false;
        } else {
          loopTerminates = !emittedExit;
        }
        em.line(indent, "}");
        yield loopTerminates;
      }
      case PerformStmt.PerformLoop.Varying(
              boolean testAfter,
              List<PerformStmt.VaryingClause> clauses) -> {
        String exitLbl = scan.hasExit() ? em.nextPerfLabel("_perf") : null;
        String cycLbl = scan.hasCycle() ? em.nextPerfLabel("_perfCyc") : null;
        JavaCodeGenerator.Emitter.PerfFrame frame =
            (exitLbl != null || cycLbl != null)
                ? new JavaCodeGenerator.Emitter.PerfFrame(
                    exitLbl != null ? "break " + exitLbl + ";" : null,
                    cycLbl != null ? "break " + cycLbl + ";" : null)
                : null;
        if (frame != null) {
          em.perfFrames.push(frame);
        }
        boolean term;
        try {
          term = emitVaryingLevel(stmt, clauses, 0, testAfter, exitLbl, cycLbl, frame, indent);
        } finally {
          if (frame != null) {
            em.perfFrames.pop();
          }
        }
        yield term && !(frame != null && frame.emittedExit);
      }
    };
  }

  private boolean emitVaryingLevel(
      PerformStmt stmt,
      List<PerformStmt.VaryingClause> clauses,
      int index,
      boolean testAfter,
      String exitLbl,
      String cycLbl,
      JavaCodeGenerator.Emitter.PerfFrame frame,
      int indent) {
    PerformStmt.VaryingClause clause = clauses.get(index);
    if (testAfter) {
      emitVaryingSet(clause.target(), clause.from(), indent);
    } else if (index == 0) {
      // ANSI COBOL-85 Figure 12 (TEST BEFORE): initialize all VARYING/AFTER counters up front.
      for (PerformStmt.VaryingClause c : clauses) {
        emitVaryingSet(c.target(), c.from(), indent);
      }
    }
    String prefix = (index == 0 && exitLbl != null) ? exitLbl + ": " : "";
    if (!testAfter) {
      em.line(indent, prefix + "while (true) {");
      em.line(indent + 1, "if (" + emitCondition(clause.until()) + ") {");
      em.line(indent + 2, "break;");
      em.line(indent + 1, "}");
      if (index + 1 < clauses.size()) {
        emitVaryingLevel(stmt, clauses, index + 1, false, exitLbl, cycLbl, frame, indent + 1);
        emitVaryingAugment(clause.target(), clause.by(), indent + 1);
        for (int r = index + 1; r < clauses.size(); r++) {
          PerformStmt.VaryingClause inner = clauses.get(r);
          emitVaryingSet(inner.target(), inner.from(), indent + 1);
        }
      } else {
        boolean bodyTerm;
        if (cycLbl != null) {
          em.line(indent + 1, cycLbl + ": {");
          bodyTerm = emitPerformBody(stmt, indent + 2);
          em.line(indent + 1, "}");
        } else {
          bodyTerm = emitPerformBody(stmt, indent + 1);
        }
        if (!bodyTerm || (frame != null && frame.emittedCycle)) {
          emitVaryingAugment(clause.target(), clause.by(), indent + 1);
        }
      }
      em.line(indent, "}");
      return false;
    }

    // ANSI COBOL-85 TEST AFTER: check UNTIL before augmenting so final value is not over-stepped.
    em.line(indent, prefix + "while (true) {");
    boolean innerTerm;
    if (index + 1 < clauses.size()) {
      innerTerm =
          emitVaryingLevel(stmt, clauses, index + 1, true, exitLbl, cycLbl, frame, indent + 1);
    } else {
      boolean bodyTerm;
      if (cycLbl != null) {
        em.line(indent + 1, cycLbl + ": {");
        bodyTerm = emitPerformBody(stmt, indent + 2);
        em.line(indent + 1, "}");
      } else {
        bodyTerm = emitPerformBody(stmt, indent + 1);
      }
      innerTerm = bodyTerm && !(frame != null && frame.emittedCycle);
    }
    if (!innerTerm) {
      em.line(indent + 1, "if (" + emitCondition(clause.until()) + ") {");
      em.line(indent + 2, "break;");
      em.line(indent + 1, "}");
      emitVaryingAugment(clause.target(), clause.by(), indent + 1);
      em.line(indent, "}");
      return false;
    }
    em.line(indent, "}");
    return true;
  }

  private void emitVaryingSet(IdentifierRef targetRef, Operand from, int indent) {
    ResolvedRef targetResolved = em.resolveRef(targetRef);
    if (targetResolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      em.line(
          indent,
          em.indexFieldExpr(idx)
              + " = (int) ("
              + em.moveArithEmitter.emitIntegerOperandAsLong(from)
              + ");");
      return;
    }
    ResolvedDataItem target = ((ResolvedRef.DataItemRef) targetResolved).item();
    if (target.javaType() == JavaTypeKind.FLOAT && !isDouble(from)) {
      em.moveArithEmitter.assignFromFloat(
          targetRef, target, toFloatExpr(from), false, null, false, indent);
    } else if (target.isFloatingPoint()) {
      em.moveArithEmitter.assignFromDouble(
          targetRef, target, toDoubleExpr(from), false, null, false, indent);
    } else {
      em.moveArithEmitter.assignFromBigDecimal(
          targetRef, target, toBigDecimalExpr(from), false, null, false, indent);
    }
  }

  private void emitVaryingAugment(IdentifierRef targetRef, Operand by, int indent) {
    ResolvedRef targetResolved = em.resolveRef(targetRef);
    if (targetResolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      em.line(
          indent,
          em.indexFieldExpr(idx)
              + " += (int) ("
              + em.moveArithEmitter.emitIntegerOperandAsLong(by)
              + ");");
      return;
    }
    ResolvedDataItem target = ((ResolvedRef.DataItemRef) targetResolved).item();
    if (target.javaType() == JavaTypeKind.FLOAT && !isDouble(by)) {
      String cur = toFloatExpr(targetRef);
      String step = toFloatExpr(by);
      em.moveArithEmitter.assignFromFloat(
          targetRef, target, "(" + cur + " + " + step + ")", false, null, false, indent);
    } else if (target.isFloatingPoint()) {
      String cur = toDoubleExpr(targetRef);
      String step = toDoubleExpr(by);
      em.moveArithEmitter.assignFromDouble(
          targetRef, target, "(" + cur + " + " + step + ")", false, null, false, indent);
    } else {
      String cur = toBigDecimalExpr(targetRef);
      String step = toBigDecimalExpr(by);
      em.moveArithEmitter.assignFromBigDecimal(
          targetRef, target, cur + ".add(" + step + ")", false, null, false, indent);
    }
  }

  private boolean emitPerformBody(PerformStmt stmt, int indent) {
    if (stmt.isInline()) {
      return em.emitStatements(stmt.inlineBody(), indent);
    }
    emitOutOfLinePerformCall(stmt, indent);
    return false;
  }

  private void emitOutOfLinePerformCall(PerformStmt stmt, int indent) {
    ProcedureTable.ResolvedProcedure startProc = em.program.resolveProcedure(stmt.target());
    int startPc = startProc.startPc();
    int endPc =
        stmt.thruTarget() != null
            ? em.program.resolveProcedure(stmt.thruTarget()).endPc()
            : startProc.endPc();
    if (em.mode == ControlFlowMode.DISPATCHER) {
      if (em.procedures.hasExitSection()) {
        String resVar = em.nextTemp();
        em.line(indent, "int " + resVar + " = _cblExec(" + startPc + ", " + endPc + ");");
        String propCond =
            em.currentSectionIndex >= 0
                ? resVar + " == _STOP || " + resVar + " == " + (-(em.currentSectionIndex + 10))
                : resVar + " == _STOP";
        em.line(indent, "if (" + propCond + ") {");
        em.line(indent + 1, "return " + resVar + ";");
        em.line(indent, "}");
      } else {
        em.line(indent, "if (_cblExec(" + startPc + ", " + endPc + ") == _STOP) {");
        em.line(indent + 1, "return _STOP;");
        em.line(indent, "}");
      }
      return;
    }
    em.emitStructuredCallRange(startPc, endPc, indent);
  }

  private sealed interface EvalSnap
      permits EvalSnap.ConstBool,
          EvalSnap.BoolVar,
          EvalSnap.ZeroConst,
          EvalSnap.FigurativeConst,
          EvalSnap.LongVar,
          EvalSnap.FloatVar,
          EvalSnap.DoubleVar,
          EvalSnap.BigDecimalVar,
          EvalSnap.StringVar {
    record ConstBool(boolean value) implements EvalSnap {}

    record BoolVar(String varName) implements EvalSnap {}

    record ZeroConst() implements EvalSnap {}

    record FigurativeConst(FigurativeLiteral fig) implements EvalSnap {}

    record LongVar(String varName) implements EvalSnap {}

    record FloatVar(String varName) implements EvalSnap {}

    record DoubleVar(String varName) implements EvalSnap {}

    record BigDecimalVar(String varName) implements EvalSnap {}

    record StringVar(String varName, int width) implements EvalSnap {}
  }

  boolean emitEvaluate(EvaluateStmt stmt, int indent) {
    if (stmt.whenBranches().isEmpty()) {
      for (EvaluateStmt.EvaluateSubject subj : stmt.subjects()) {
        emitEvaluateSubjectSnapshot(subj, indent);
      }
      return em.emitStatements(stmt.whenOther(), indent);
    }

    List<EvaluateStmt.EvaluateSubject> subjects = stmt.subjects();
    List<EvalSnap> snaps = new ArrayList<>(subjects.size());
    for (EvaluateStmt.EvaluateSubject subj : subjects) {
      snaps.add(emitEvaluateSubjectSnapshot(subj, indent));
    }

    boolean allWhenTerminated = true;
    for (int b = 0; b < stmt.whenBranches().size(); b++) {
      EvaluateStmt.WhenBranch branch = stmt.whenBranches().get(b);
      String cond = emitWhenBranchCondition(branch, snaps);
      String header = (b == 0 ? "if (" : "} else if (") + cond + ") {";
      em.line(indent, header);
      boolean branchTerm = em.emitStatements(branch.body(), indent + 1);
      allWhenTerminated &= branchTerm;
    }

    boolean whenOtherTerminated = false;
    if (!stmt.whenOther().isEmpty()) {
      em.line(indent, "} else {");
      whenOtherTerminated = em.emitStatements(stmt.whenOther(), indent + 1);
    }
    em.line(indent, "}");
    return allWhenTerminated && whenOtherTerminated;
  }

  private EvalSnap emitEvaluateSubjectSnapshot(EvaluateStmt.EvaluateSubject subj, int indent) {
    return switch (subj) {
      case EvaluateStmt.EvaluateSubject.True ignored -> new EvalSnap.ConstBool(true);
      case EvaluateStmt.EvaluateSubject.False ignored -> new EvalSnap.ConstBool(false);
      case EvaluateStmt.EvaluateSubject.ConditionSubject(Condition cond, var ignored) -> {
        String tmp = em.nextTemp();
        em.line(indent, "boolean " + tmp + " = " + emitCondition(cond) + ";");
        yield new EvalSnap.BoolVar(tmp);
      }
      case EvaluateStmt.EvaluateSubject.ExprSubject(Expr expr, var ignored) -> {
        if (expr instanceof OperandExpr(IdentifierRef ref, var ignored2)
            && em.resolveRef(ref) instanceof ResolvedRef.ConditionNameRef) {
          String tmp = em.nextTemp();
          em.line(
              indent,
              "boolean "
                  + tmp
                  + " = "
                  + emitCondition(new ConditionNameCondition(ref, ref.span()))
                  + ";");
          yield new EvalSnap.BoolVar(tmp);
        }
        if (expr
                instanceof
                OperandExpr(
                    FigurativeLiteral(FigurativeKind kind, var ignoredAll, var ignored3),
                    var ignored2)
            && kind == FigurativeKind.ZERO) {
          yield new EvalSnap.ZeroConst();
        }
        if (expr instanceof OperandExpr(FigurativeLiteral fig, var ignored2)
            && fig.kind() != FigurativeKind.NULL) {
          yield new EvalSnap.FigurativeConst(fig);
        }
        if (isNumericOrZero(expr)) {
          if (exprContainsFloatingPoint(expr)) {
            String tmp = em.nextTemp();
            if (!exprContainsDouble(expr)) {
              em.line(indent, "float " + tmp + " = " + emitFloatExpr(expr) + ";");
              yield new EvalSnap.FloatVar(tmp);
            }
            em.line(indent, "double " + tmp + " = " + emitDoubleExpr(expr) + ";");
            yield new EvalSnap.DoubleVar(tmp);
          }
          String exactLong = tryEmitExactLong(expr);
          if (exactLong != null) {
            String tmp = em.nextTemp();
            em.line(indent, "long " + tmp + " = " + exactLong + ";");
            yield new EvalSnap.LongVar(tmp);
          }
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          String tmp = em.nextTemp();
          em.line(indent, "BigDecimal " + tmp + " = " + emitBigDecimalExpr(expr) + ";");
          yield new EvalSnap.BigDecimalVar(tmp);
        }
        int width = inferAlphaSubjectWidth(expr);
        String tmp = em.nextTemp();
        em.line(indent, "String " + tmp + " = " + emitAlphaEvalOperand(expr, width) + ";");
        yield new EvalSnap.StringVar(tmp, width);
      }
    };
  }

  private int inferAlphaSubjectWidth(Expr expr) {
    if (expr instanceof OperandExpr opExpr) {
      if (opExpr.operand() instanceof IdentifierRef ref) {
        if (ref.hasRefMod()) {
          return -1;
        }
        ResolvedDataItem item = em.resolve(ref);
        return em.isDynamicOdoGroup(item) ? -1 : item.length();
      }
      if (opExpr.operand() instanceof StringLiteral str) {
        return str.value().isEmpty() ? -1 : str.value().length();
      }
      if (opExpr.operand() instanceof FunctionCall) {
        return -1;
      }
    }
    return -1;
  }

  private String emitWhenBranchCondition(EvaluateStmt.WhenBranch branch, List<EvalSnap> snaps) {
    List<String> tupleExprs = new ArrayList<>(branch.tuples().size());
    for (List<EvaluateStmt.EvaluateObject> tuple : branch.tuples()) {
      List<String> preds = new ArrayList<>(tuple.size());
      for (int i = 0; i < tuple.size(); i++) {
        EvaluateStmt.EvaluateObject obj = tuple.get(i);
        if (obj instanceof EvaluateStmt.EvaluateObject.Any) {
          continue;
        }
        preds.add(emitEvaluateObjectMatch(obj, snaps.get(i)));
      }
      if (preds.isEmpty()) {
        tupleExprs.add("true");
      } else if (preds.size() == 1) {
        tupleExprs.add(preds.get(0));
      } else {
        tupleExprs.add("(" + String.join(" && ", preds) + ")");
      }
    }
    if (tupleExprs.size() == 1) {
      return tupleExprs.get(0);
    }
    return String.join(" || ", tupleExprs);
  }

  private String emitEvaluateObjectMatch(EvaluateStmt.EvaluateObject obj, EvalSnap snap) {
    return switch (obj) {
      case EvaluateStmt.EvaluateObject.Any ignored -> "true";
      case EvaluateStmt.EvaluateObject.True ignored -> emitBoolMatch(snap, true);
      case EvaluateStmt.EvaluateObject.False ignored -> emitBoolMatch(snap, false);
      case EvaluateStmt.EvaluateObject.ConditionObj(Condition cond, var ignored) ->
          emitBoolExprMatch(snap, emitCondition(cond));
      case EvaluateStmt.EvaluateObject.ExprObj(
              boolean negated,
              Expr low,
              Expr high,
              var ignored) -> {
        if (snap instanceof EvalSnap.ConstBool || snap instanceof EvalSnap.BoolVar) {
          IdentifierRef ref = (IdentifierRef) ((OperandExpr) low).operand();
          String condExpr = emitCondition(new ConditionNameCondition(ref, ref.span()));
          if (negated) {
            condExpr = "(!" + condExpr + ")";
          }
          yield emitBoolExprMatch(snap, condExpr);
        }
        if (snap instanceof EvalSnap.StringVar(String varName, int width)) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          String lowStr = emitAlphaEvalOperand(low, width, varName);
          if (high == null) {
            yield "(CblData.cmpAlpha("
                + varName
                + ", "
                + lowStr
                + ", "
                + em.collationExpr()
                + ") "
                + (negated ? "!= 0)" : "== 0)");
          }
          String highStr = emitAlphaEvalOperand(high, width, varName);
          String inRange =
              "(CblData.cmpAlpha("
                  + varName
                  + ", "
                  + lowStr
                  + ", "
                  + em.collationExpr()
                  + ") >= 0 && CblData.cmpAlpha("
                  + varName
                  + ", "
                  + highStr
                  + ", "
                  + em.collationExpr()
                  + ") <= 0)";
          yield negated ? "(!" + inRange + ")" : inRange;
        }
        if (snap instanceof EvalSnap.ZeroConst) {
          boolean numericObj = isNumericOrZero(low) && (high == null || isNumericOrZero(high));
          if (numericObj) {
            if (high == null) {
              String eq = emitNumericSnapCompare(snap, ComparisonOp.EQ, low);
              yield negated ? "(!" + eq + ")" : eq;
            }
            String ge = emitNumericSnapCompare(snap, ComparisonOp.GE, low);
            String le = emitNumericSnapCompare(snap, ComparisonOp.LE, high);
            String inRange = "(" + ge + " && " + le + ")";
            yield negated ? "(!" + inRange + ")" : inRange;
          }
          yield emitFigurativeSnapAlphaMatch(
              new FigurativeLiteral(FigurativeKind.ZERO, low.span()), negated, low, high);
        }
        if (snap instanceof EvalSnap.FigurativeConst(FigurativeLiteral fig)) {
          yield emitFigurativeSnapAlphaMatch(fig, negated, low, high);
        }
        // Numeric snapshot comparison
        if (high == null) {
          String eq = emitNumericSnapCompare(snap, ComparisonOp.EQ, low);
          yield negated ? "(!" + eq + ")" : eq;
        }
        String ge = emitNumericSnapCompare(snap, ComparisonOp.GE, low);
        String le = emitNumericSnapCompare(snap, ComparisonOp.LE, high);
        String inRange = "(" + ge + " && " + le + ")";
        yield negated ? "(!" + inRange + ")" : inRange;
      }
    };
  }

  private String emitFigurativeSnapAlphaMatch(
      FigurativeLiteral fig, boolean negated, Expr low, Expr high) {
    if (high == null) {
      return "(" + emitFigurativeSnapAlphaCompare(fig, low) + (negated ? " != 0)" : " == 0)");
    }
    String inRange =
        "("
            + emitFigurativeSnapAlphaCompare(fig, low)
            + " >= 0 && "
            + emitFigurativeSnapAlphaCompare(fig, high)
            + " <= 0)";
    return negated ? "(!" + inRange + ")" : inRange;
  }

  private String emitFigurativeSnapAlphaCompare(FigurativeLiteral fig, Expr objExpr) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    if (objExpr instanceof OperandExpr(FigurativeLiteral objFig, var ignored)) {
      return "CblData.cmpFigurativeToFigurative("
          + em.emitFigurativeSingleChar(fig)
          + ", "
          + em.emitFigurativeSingleChar(objFig)
          + ", "
          + em.collationExpr()
          + ")";
    }
    int objWidth = inferAlphaSubjectWidth(objExpr);
    if (objWidth >= 1) {
      String figExpanded = em.emitFigurativeForWidth(fig, comparisonFigurativeWidth(objWidth));
      String objStr = emitAlphaEvalOperand(objExpr, objWidth);
      return "CblData.cmpAlpha(" + figExpanded + ", " + objStr + ", " + em.collationExpr() + ")";
    }
    String pat = em.emitFigurativeSingleChar(fig);
    String objStr = emitAlphaEvalOperand(objExpr, 1);
    return "CblData.cmpAlphaFigurative(" + pat + ", " + objStr + ", " + em.collationExpr() + ")";
  }

  private static String emitBoolMatch(EvalSnap snap, boolean expected) {
    if (snap instanceof EvalSnap.ConstBool(boolean val)) {
      return Boolean.toString(val == expected);
    }
    String varName = ((EvalSnap.BoolVar) snap).varName();
    return expected ? varName : "(!" + varName + ")";
  }

  private static String emitBoolExprMatch(EvalSnap snap, String condExpr) {
    if (snap instanceof EvalSnap.ConstBool(boolean val)) {
      return val ? "(" + condExpr + ")" : "(!(" + condExpr + "))";
    }
    String varName = ((EvalSnap.BoolVar) snap).varName();
    return "(" + varName + " == (" + condExpr + "))";
  }

  private String emitNumericSnapCompare(EvalSnap snap, ComparisonOp op, Expr rhs) {
    String opSym = opSymbol(op);
    return switch (snap) {
      case EvalSnap.ZeroConst ignored -> {
        if (exprContainsFloatingPoint(rhs)) {
          if (!exprContainsDouble(rhs)) {
            yield "(0.0f " + opSym + " " + emitFloatExpr(rhs) + ")";
          }
          yield "(0.0d " + opSym + " " + emitDoubleExpr(rhs) + ")";
        }
        String rhsLong = tryEmitExactLong(rhs);
        if (rhsLong != null) {
          yield "(0L " + opSym + " " + rhsLong + ")";
        }
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "(BigDecimal.ZERO.compareTo(" + emitBigDecimalExpr(rhs) + ") " + opSym + " 0)";
      }
      case EvalSnap.FloatVar(String v) -> {
        if (exprContainsDouble(rhs)) {
          yield "(((double) " + v + ") " + opSym + " " + emitDoubleExpr(rhs) + ")";
        }
        yield "(" + v + " " + opSym + " " + emitFloatExpr(rhs) + ")";
      }
      case EvalSnap.DoubleVar(String v) -> "(" + v + " " + opSym + " " + emitDoubleExpr(rhs) + ")";
      case EvalSnap.LongVar(String v) -> {
        if (exprContainsFloatingPoint(rhs)) {
          if (!exprContainsDouble(rhs)) {
            yield "(((float) " + v + ") " + opSym + " " + emitFloatExpr(rhs) + ")";
          }
          yield "(((double) " + v + ") " + opSym + " " + emitDoubleExpr(rhs) + ")";
        }
        String rhsLong = tryEmitExactLong(rhs);
        if (rhsLong != null) {
          yield "(" + v + " " + opSym + " " + rhsLong + ")";
        }
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "(BigDecimal.valueOf("
            + v
            + ").compareTo("
            + emitBigDecimalExpr(rhs)
            + ") "
            + opSym
            + " 0)";
      }
      case EvalSnap.BigDecimalVar(String v) -> {
        if (exprContainsFloatingPoint(rhs)) {
          if (!exprContainsDouble(rhs)) {
            yield "(" + v + ".floatValue() " + opSym + " " + emitFloatExpr(rhs) + ")";
          }
          yield "(" + v + ".doubleValue() " + opSym + " " + emitDoubleExpr(rhs) + ")";
        }
        yield "(" + v + ".compareTo(" + emitBigDecimalExpr(rhs) + ") " + opSym + " 0)";
      }
      default -> throw new IllegalStateException("Expected numeric snapshot: " + snap);
    };
  }

  private String emitAlphaEvalOperand(Expr expr, int subjectWidth) {
    return emitAlphaEvalOperand(expr, subjectWidth, null);
  }

  private String emitAlphaEvalOperand(Expr expr, int subjectWidth, String subjectVarName) {
    Operand op = ((OperandExpr) expr).operand();
    return switch (op) {
      case IdentifierRef ref -> em.emitRead(ref);
      case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.SPACE) {
          yield "\"\"";
        }
        if (subjectWidth < 0 && subjectVarName != null) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          yield "CblData.repeatToLength("
              + em.emitFigurativeSingleChar(fig)
              + ", Math.max(1, "
              + subjectVarName
              + ".length()))";
        }
        yield em.emitFigurativeForWidth(fig, comparisonFigurativeWidth(subjectWidth));
      }
      case NumericLiteral ignored ->
          throw new IllegalArgumentException(
              "Numeric literal cannot be compared alphanumerically in EVALUATE");
      case FunctionCall fn -> emitAlphaFunctionCall(fn);
    };
  }

  boolean anyFloatingPoint(List<Operand> operands) {
    for (Operand op : operands) {
      if (isFloatingPoint(op)) {
        return true;
      }
    }
    return false;
  }

  boolean isFloatingPoint(Operand op) {
    if (!(op instanceof IdentifierRef ref)) {
      return false;
    }
    ResolvedRef resolved = em.resolveRef(ref);
    return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
        && item.isFloatingPoint();
  }

  boolean exprContainsFloatingPoint(Expr expr) {
    return switch (expr) {
      case OperandExpr opExpr -> isFloatingPoint(opExpr.operand());
      case UnaryExpr unary -> exprContainsFloatingPoint(unary.operand());
      case BinaryExpr binary ->
          exprContainsFloatingPoint(binary.left()) || exprContainsFloatingPoint(binary.right());
    };
  }

  boolean anyDouble(List<Operand> operands) {
    for (Operand op : operands) {
      if (isDouble(op)) {
        return true;
      }
    }
    return false;
  }

  boolean isDouble(Operand op) {
    if (!(op instanceof IdentifierRef ref)) {
      return false;
    }
    ResolvedRef resolved = em.resolveRef(ref);
    return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
        && item.javaType() == JavaTypeKind.DOUBLE;
  }

  boolean exprContainsDouble(Expr expr) {
    return switch (expr) {
      case OperandExpr opExpr -> isDouble(opExpr.operand());
      case UnaryExpr unary -> exprContainsDouble(unary.operand());
      case BinaryExpr binary ->
          exprContainsDouble(binary.left()) || exprContainsDouble(binary.right());
    };
  }

  String sumBigDecimal(List<Operand> operands, int indent) {
    if (operands.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String tmp = em.nextTemp();
      em.line(indent, "BigDecimal " + tmp + " = " + toBigDecimalExpr(operands.get(0)) + ";");
      for (int i = 1; i < operands.size(); i++) {
        em.line(indent, tmp + " = " + tmp + ".add(" + toBigDecimalExpr(operands.get(i)) + ");");
      }
      return tmp;
    }
    StringBuilder sb = new StringBuilder(toBigDecimalExpr(operands.get(0)));
    for (int i = 1; i < operands.size(); i++) {
      sb.append(".add(").append(toBigDecimalExpr(operands.get(i))).append(')');
    }
    return sb.toString();
  }

  String sumFloat(List<Operand> operands, int indent) {
    if (operands.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
      String tmp = em.nextTemp();
      em.line(indent, "float " + tmp + " = " + toFloatExpr(operands.get(0)) + ";");
      for (int i = 1; i < operands.size(); i++) {
        em.line(indent, tmp + " += " + toFloatExpr(operands.get(i)) + ";");
      }
      return tmp;
    }
    StringBuilder sb = new StringBuilder();
    sb.append("(".repeat(operands.size() - 1));
    sb.append(toFloatExpr(operands.get(0)));
    for (int i = 1; i < operands.size(); i++) {
      sb.append(" + ").append(toFloatExpr(operands.get(i))).append(')');
    }
    return sb.toString();
  }

  String sumDouble(List<Operand> operands, int indent) {
    if (operands.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
      String tmp = em.nextTemp();
      em.line(indent, "double " + tmp + " = " + toDoubleExpr(operands.get(0)) + ";");
      for (int i = 1; i < operands.size(); i++) {
        em.line(indent, tmp + " += " + toDoubleExpr(operands.get(i)) + ";");
      }
      return tmp;
    }
    StringBuilder sb = new StringBuilder();
    sb.append("(".repeat(operands.size() - 1));
    sb.append(toDoubleExpr(operands.get(0)));
    for (int i = 1; i < operands.size(); i++) {
      sb.append(" + ").append(toDoubleExpr(operands.get(i))).append(')');
    }
    return sb.toString();
  }

  String toBigDecimalRef(IdentifierRef ref) {
    ResolvedRef resolved = em.resolveRef(ref);
    if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      return "BigDecimal.valueOf(" + em.indexFieldExpr(idx) + ")";
    }
    ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
    String read = em.emitRead(ref);
    return switch (item.javaType()) {
      case LONG, INT -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "BigDecimal.valueOf(" + read + ")";
      }
      case BIG_DECIMAL -> read;
      case FLOAT -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.floatToDec(" + read + ")";
      }
      case DOUBLE -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.doubleToDec(" + read + ")";
      }
      default ->
          throw new IllegalArgumentException(
              "Expected fixed-point numeric item: " + item.cobolName());
    };
  }

  String toBigDecimalExpr(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> toBigDecimalRef(ref);
      case NumericLiteral num -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield num.value().signum() == 0
            ? "BigDecimal.ZERO"
            : "new BigDecimal("
                + CodegenHelpers.escapeJavaString(num.value().toPlainString())
                + ")";
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.ZERO) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          yield "BigDecimal.ZERO";
        }
        throw new IllegalArgumentException(fig.kind() + " cannot be used in numeric expression");
      }
      case StringLiteral ignored ->
          throw new IllegalArgumentException("String literal cannot be used in numeric expression");
      case FunctionCall fn -> emitNumericFunctionAsBigDecimal(fn);
    };
  }

  String toFloatRef(IdentifierRef ref) {
    ResolvedRef resolved = em.resolveRef(ref);
    if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      return "((float) " + em.indexFieldExpr(idx) + ")";
    }
    ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
    String read = em.emitRead(ref);
    return switch (item.javaType()) {
      case LONG, INT, DOUBLE -> "((float) " + read + ")";
      case BIG_DECIMAL -> read + ".floatValue()";
      case FLOAT -> read;
      case STRING, OBJECT_REF ->
          throw new IllegalArgumentException(
              "Expected numeric item for float expression: " + item.cobolName());
    };
  }

  String toFloatExpr(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> toFloatRef(ref);
      case NumericLiteral num -> CodegenHelpers.safeFloatLiteralExpr(num.value());
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.ZERO) {
          yield "0.0f";
        }
        throw new IllegalArgumentException(fig.kind() + " cannot be used in numeric expression");
      }
      case StringLiteral ignored ->
          throw new IllegalArgumentException("String literal cannot be used in numeric expression");
      case FunctionCall fn -> emitNumericFunctionAsFloat(fn);
    };
  }

  String toDoubleRef(IdentifierRef ref) {
    ResolvedRef resolved = em.resolveRef(ref);
    if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
      return "((double) " + em.indexFieldExpr(idx) + ")";
    }
    ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
    String read = em.emitRead(ref);
    return switch (item.javaType()) {
      case LONG, INT, FLOAT -> "((double) " + read + ")";
      case BIG_DECIMAL -> read + ".doubleValue()";
      case DOUBLE -> read;
      case STRING, OBJECT_REF ->
          throw new IllegalArgumentException(
              "Expected numeric item for double expression: " + item.cobolName());
    };
  }

  String toDoubleExpr(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> toDoubleRef(ref);
      case NumericLiteral num -> CodegenHelpers.safeDoubleLiteralExpr(num.value());
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.ZERO) {
          yield "0.0d";
        }
        throw new IllegalArgumentException(fig.kind() + " cannot be used in numeric expression");
      }
      case StringLiteral ignored ->
          throw new IllegalArgumentException("String literal cannot be used in numeric expression");
      case FunctionCall fn -> emitNumericFunctionAsDouble(fn);
    };
  }

  boolean isFunctionNumeric(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    return switch (name) {
      case "LENGTH", "NUMVAL", "NUMVAL-C", "INTEGER", "MOD" -> true;
      case "MAX", "MIN" -> !fn.arguments().isEmpty() && isNumericOrZero(fn.arguments().getFirst());
      default -> false;
    };
  }

  private String emitExprAsString(Expr expr) {
    if (expr instanceof OperandExpr opExpr) {
      return em.stringTableEmitter.emitStringOperand(opExpr.operand());
    }
    return emitBigDecimalExpr(expr) + ".toPlainString()";
  }

  String emitAlphaFunctionCall(FunctionCall fn) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_FUNCTIONS);
    String name = fn.name().toUpperCase(Locale.ROOT);
    String raw =
        switch (name) {
          case "TRIM" -> {
            String arg = emitExprAsString(fn.arguments().getFirst());
            yield switch (fn.trimMode()) {
              case BOTH -> "CblFunctions.trim(" + arg + ")";
              case LEADING -> "CblFunctions.trimLeading(" + arg + ")";
              case TRAILING -> "CblFunctions.trimTrailing(" + arg + ")";
            };
          }
          case "UPPER-CASE" ->
              "CblFunctions.upperCase(" + emitExprAsString(fn.arguments().getFirst()) + ")";
          case "LOWER-CASE" ->
              "CblFunctions.lowerCase(" + emitExprAsString(fn.arguments().getFirst()) + ")";
          case "REVERSE" ->
              "CblFunctions.reverse(" + emitExprAsString(fn.arguments().getFirst()) + ")";
          case "CURRENT-DATE" -> "CblFunctions.currentDate()";
          case "MAX" -> {
            List<String> args = new ArrayList<>();
            for (Expr a : fn.arguments()) {
              args.add(emitExprAsString(a));
            }
            yield "CblFunctions.maxAlpha("
                + em.collationExpr()
                + ", "
                + String.join(", ", args)
                + ")";
          }
          case "MIN" -> {
            List<String> args = new ArrayList<>();
            for (Expr a : fn.arguments()) {
              args.add(emitExprAsString(a));
            }
            yield "CblFunctions.minAlpha("
                + em.collationExpr()
                + ", "
                + String.join(", ", args)
                + ")";
          }
          default ->
              throw new IllegalArgumentException(
                  "FUNCTION " + fn.name() + " is not an alphanumeric function");
        };
    if (fn.hasRefMod()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
      String startExpr = em.emitSubscriptLongExpr(fn.refMod().start());
      String lenArg =
          fn.refMod().length() != null ? ", " + em.emitSubscriptLongExpr(fn.refMod().length()) : "";
      return "CblStringOps.refModGet(" + raw + ", " + startExpr + lenArg + ")";
    }
    return raw;
  }

  private String emitFloatingIntegerArg(Expr arg) {
    return exprContainsDouble(arg)
        ? emitDoubleExpr(arg)
        : "((double) (" + emitFloatExpr(arg) + "))";
  }

  String emitNumericFunctionAsLong(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    if (!name.equals("LENGTH")) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_FUNCTIONS);
    }
    return switch (name) {
      case "LENGTH" -> emitLengthFunction(fn.arguments().getFirst());
      case "INTEGER" -> {
        Expr arg = fn.arguments().getFirst();
        String exactLong = tryEmitExactLong(arg);
        if (exactLong != null) {
          yield "CblFunctions.integer(" + exactLong + ")";
        }
        if (exprContainsFloatingPoint(arg)) {
          yield "CblFunctions.integer(" + emitFloatingIntegerArg(arg) + ")";
        }
        if (isLongRangeIntegerFunctionCall(fn)) {
          yield "CblFunctions.integer(" + emitBigDecimalExpr(arg) + ")";
        }
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.clampToLong(CblFunctions.integerDec(" + emitBigDecimalExpr(arg) + "))";
      }
      case "MOD" -> {
        String aLong = tryEmitExactLong(fn.arguments().get(0));
        String bLong = tryEmitExactLong(fn.arguments().get(1));
        if (aLong != null && bLong != null) {
          yield "CblFunctions.mod(" + aLong + ", " + bLong + ")";
        }
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.clampToLong(CblFunctions.mod("
            + emitBigDecimalExpr(fn.arguments().get(0))
            + ", "
            + emitBigDecimalExpr(fn.arguments().get(1))
            + "))";
      }
      case "MAX", "MIN" -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.clampToLong(" + emitNumericFunctionAsBigDecimal(fn) + ")";
      }
      case "NUMVAL", "NUMVAL-C" -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.clampToLong(" + emitNumericFunctionAsBigDecimal(fn) + ")";
      }
      default ->
          throw new IllegalArgumentException(
              "FUNCTION " + fn.name() + " is not a numeric function");
    };
  }

  private String emitLengthFunction(Expr arg) {
    if (arg instanceof OperandExpr(IdentifierRef ref, var ignored) && !ref.hasRefMod()) {
      ResolvedRef resolved = em.resolveRef(ref);
      if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
        if (em.isDynamicOdoGroup(item)) {
          String offExpr = em.emitOffsetExpr(item, ref.subscripts());
          String lenExpr =
              em.emitEffectiveByteLengthExpr(
                  item, offExpr, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
          if (item.isLinkage() && item.isBufferBacked()) {
            return "(" + em.bufExpr(item) + " != null ? ((long) (" + lenExpr + ")) : 0L)";
          }
          return "((long) (" + lenExpr + "))";
        }
        return item.storageByteLength() + "L";
      }
    }
    em.useImport(JavaCodeGenerator.IMPORT_CBL_FUNCTIONS);
    return "CblFunctions.length(" + emitExprAsString(arg) + ")";
  }

  String emitNumericFunctionAsBigDecimal(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    if (!name.equals("LENGTH")) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_FUNCTIONS);
    }
    return switch (name) {
      case "LENGTH" -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "BigDecimal.valueOf(" + emitLengthFunction(fn.arguments().getFirst()) + ")";
      }
      case "NUMVAL" -> "CblFunctions.numval(" + emitExprAsString(fn.arguments().getFirst()) + ")";
      case "NUMVAL-C" -> {
        String arg0 = emitExprAsString(fn.arguments().getFirst());
        String arg1 = fn.arguments().size() >= 2 ? emitExprAsString(fn.arguments().get(1)) : "null";
        yield "CblFunctions.numvalC(" + arg0 + ", " + arg1 + ")";
      }
      case "INTEGER" -> {
        Expr arg = fn.arguments().getFirst();
        String exactLong = tryEmitExactLong(arg);
        if (exactLong != null) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          yield "BigDecimal.valueOf(CblFunctions.integer(" + exactLong + "))";
        }
        if (exprContainsFloatingPoint(arg)) {
          yield "CblFunctions.integerDec(" + emitFloatingIntegerArg(arg) + ")";
        }
        yield "CblFunctions.integerDec(" + emitBigDecimalExpr(arg) + ")";
      }
      case "MOD" ->
          "CblFunctions.mod("
              + emitBigDecimalExpr(fn.arguments().get(0))
              + ", "
              + emitBigDecimalExpr(fn.arguments().get(1))
              + ")";
      case "MAX", "MIN" -> {
        String helper = name.equals("MAX") ? "CblFunctions.max(" : "CblFunctions.min(";
        List<String> args = new ArrayList<>();
        for (Expr a : fn.arguments()) {
          args.add(emitBigDecimalExpr(a));
        }
        yield helper + String.join(", ", args) + ")";
      }
      default ->
          throw new IllegalArgumentException(
              "FUNCTION " + fn.name() + " is not a numeric function");
    };
  }

  private String emitNumericFunctionAsFloat(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    if (name.equals("LENGTH") || (name.equals("INTEGER") && isLongRangeIntegerFunctionCall(fn))) {
      return "((float) " + emitNumericFunctionAsLong(fn) + ")";
    }
    return emitNumericFunctionAsBigDecimal(fn) + ".floatValue()";
  }

  private String emitNumericFunctionAsDouble(FunctionCall fn) {
    String name = fn.name().toUpperCase(Locale.ROOT);
    if (name.equals("LENGTH") || (name.equals("INTEGER") && isLongRangeIntegerFunctionCall(fn))) {
      return "((double) " + emitNumericFunctionAsLong(fn) + ")";
    }
    return emitNumericFunctionAsBigDecimal(fn) + ".doubleValue()";
  }

  String emitDisplayFunctionCall(FunctionCall fn) {
    if (!isFunctionNumeric(fn)) {
      return emitAlphaFunctionCall(fn);
    }
    String name = fn.name().toUpperCase(Locale.ROOT);
    if (name.equals("LENGTH") || (name.equals("INTEGER") && isLongRangeIntegerFunctionCall(fn))) {
      return "String.valueOf(" + emitNumericFunctionAsLong(fn) + ")";
    }
    return emitNumericFunctionAsBigDecimal(fn) + ".toPlainString()";
  }

  String emitBigDecimalExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr opExpr -> toBigDecimalExpr(opExpr.operand());
      case UnaryExpr unary ->
          switch (unary.op()) {
            case PLUS -> emitBigDecimalExpr(unary.operand());
            case MINUS -> emitBigDecimalExpr(unary.operand()) + ".negate()";
          };
      case BinaryExpr binary -> {
        String left = emitBigDecimalExpr(binary.left());
        String right = emitBigDecimalExpr(binary.right());
        yield switch (binary.op()) {
          case ADD -> left + ".add(" + right + ")";
          case SUB -> left + ".subtract(" + right + ")";
          case MUL -> left + ".multiply(" + right + ")";
          case DIV -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield "CblData.div(" + left + ", " + right + ")";
          }
          case POW -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String powHelper = sizeErrorContext ? "CblData.powChecked(" : "CblData.pow(";
            yield powHelper + left + ", " + right + ")";
          }
        };
      }
    };
  }

  String emitFloatExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr opExpr -> toFloatExpr(opExpr.operand());
      case UnaryExpr unary ->
          switch (unary.op()) {
            case PLUS -> emitFloatExpr(unary.operand());
            // Always parenthesize unary minus so `- - x` never emits Java pre-decrement `--x`.
            case MINUS -> "(-(" + emitFloatExpr(unary.operand()) + "))";
          };
      case BinaryExpr binary -> {
        String left = emitFloatExpr(binary.left());
        String right = emitFloatExpr(binary.right());
        yield switch (binary.op()) {
          case ADD -> "(" + left + " + " + right + ")";
          case SUB -> "(" + left + " - " + right + ")";
          case MUL -> "(" + left + " * " + right + ")";
          case DIV -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield "((float) CblData.divDouble(" + left + ", " + right + "))";
          }
          case POW -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String powHelper =
                sizeErrorContext ? "CblData.powDoubleChecked(" : "CblData.powDouble(";
            yield "((float) " + powHelper + left + ", " + right + "))";
          }
        };
      }
    };
  }

  String emitDoubleExpr(Expr expr) {
    return switch (expr) {
      case OperandExpr opExpr -> toDoubleExpr(opExpr.operand());
      case UnaryExpr unary ->
          switch (unary.op()) {
            case PLUS -> emitDoubleExpr(unary.operand());
            // Always parenthesize unary minus so `- - x` never emits Java pre-decrement `--x`.
            case MINUS -> "(-(" + emitDoubleExpr(unary.operand()) + "))";
          };
      case BinaryExpr binary -> {
        String left = emitDoubleExpr(binary.left());
        String right = emitDoubleExpr(binary.right());
        yield switch (binary.op()) {
          case ADD -> "(" + left + " + " + right + ")";
          case SUB -> "(" + left + " - " + right + ")";
          case MUL -> "(" + left + " * " + right + ")";
          case DIV -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield "CblData.divDouble(" + left + ", " + right + ")";
          }
          case POW -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String powHelper =
                sizeErrorContext ? "CblData.powDoubleChecked(" : "CblData.powDouble(";
            yield powHelper + left + ", " + right + ")";
          }
        };
      }
    };
  }

  boolean emitIf(IfStmt stmt, int indent) {
    em.line(indent, "if (" + emitCondition(stmt.condition()) + ") {");
    boolean thenTerm = em.emitStatements(stmt.thenBranch(), indent + 1);
    if (stmt.elseBranch().isEmpty()) {
      em.line(indent, "}");
      return false;
    }
    em.line(indent, "} else {");
    boolean elseTerm = em.emitStatements(stmt.elseBranch(), indent + 1);
    em.line(indent, "}");
    return thenTerm && elseTerm;
  }

  String emitCondition(Condition condition) {
    return switch (condition) {
      case NotCondition not -> "!(" + emitCondition(not.inner()) + ")";
      case LogicalCondition logical -> {
        String op = logical.op() == LogicalOp.AND ? " && " : " || ";
        yield "(" + emitCondition(logical.left()) + op + emitCondition(logical.right()) + ")";
      }
      case ComparisonCondition cmp -> emitComparison(cmp);
      case ConditionNameCondition condName -> emitConditionNameCondition(condName);
      case ClassCondition classCond -> emitClassCondition(classCond);
      case OmittedCondition omittedCond -> emitOmittedCondition(omittedCond);
      case SignCondition signCond -> emitSignCondition(signCond);
    };
  }

  private String emitOmittedCondition(OmittedCondition cond) {
    ResolvedDataItem item = em.resolve(cond.subject());
    String test;
    if (em.isLinkageRefObject(item)) {
      test = "(" + em.linkageObjRefExpr(item) + " == null)";
    } else {
      test = "(" + em.rawBufRef(item) + " == null)";
    }
    return cond.negated() ? "!" + test : test;
  }

  private String emitClassCondition(ClassCondition cond) {
    String testExpr;
    if (cond.kind() == ClassCondition.ClassKind.NUMERIC
        && cond.operand() instanceof IdentifierRef ref
        && !ref.hasRefMod()) {
      ResolvedRef resolved = em.resolveRef(ref);
      if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item) && item.isNumeric()) {
        if (item.isBufferBacked() && item.effectiveUsage() == dev.cblang.ast.Usage.DISPLAY) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
          testExpr =
              "CblCodec.isZonedNumeric("
                  + em.bufExpr(item)
                  + ", "
                  + em.emitOffsetExpr(item, ref.subscripts())
                  + ", "
                  + item.storageDigits()
                  + ", "
                  + item.signMode()
                  + ", "
                  + em.encodingExpr()
                  + ")";
        } else if (item.isBufferBacked()
            && (item.effectiveUsage() == dev.cblang.ast.Usage.COMP_3
                || item.effectiveUsage() == dev.cblang.ast.Usage.PACKED_DECIMAL)) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
          testExpr =
              "CblCodec.isValidComp3("
                  + em.bufExpr(item)
                  + ", "
                  + em.emitOffsetExpr(item, ref.subscripts())
                  + ", "
                  + item.storageDigits()
                  + ", "
                  + item.signed()
                  + ")";
        } else if (item.isLinkage() && item.isBufferBacked()) {
          testExpr = "(" + em.bufExpr(item) + " != null)";
        } else {
          testExpr = "true";
        }
        return cond.negated() ? "!(" + testExpr + ")" : testExpr;
      }
    }
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    String strExpr = em.stringTableEmitter.emitStringOperand(cond.operand());
    testExpr =
        switch (cond.kind()) {
          case NUMERIC -> "CblData.isNumeric(" + strExpr + ")";
          case ALPHABETIC -> "CblData.isAlphabetic(" + strExpr + ")";
          case ALPHABETIC_LOWER -> "CblData.isAlphabeticLower(" + strExpr + ")";
          case ALPHABETIC_UPPER -> "CblData.isAlphabeticUpper(" + strExpr + ")";
        };
    return cond.negated() ? "!(" + testExpr + ")" : testExpr;
  }

  private String emitSignCondition(SignCondition cond) {
    Expr operand = cond.operand();
    String opSym =
        switch (cond.kind()) {
          case POSITIVE -> ">";
          case NEGATIVE -> "<";
          case ZERO -> "==";
        };
    String testExpr;
    if (exprContainsFloatingPoint(operand)) {
      if (!exprContainsDouble(operand)) {
        testExpr = "(" + emitFloatExpr(operand) + " " + opSym + " 0.0f)";
      } else {
        testExpr = "(" + emitDoubleExpr(operand) + " " + opSym + " 0.0d)";
      }
    } else {
      String longExpr = tryEmitExactLong(operand);
      if (longExpr != null) {
        testExpr = "(" + longExpr + " " + opSym + " 0L)";
      } else {
        testExpr = "(" + emitBigDecimalExpr(operand) + ".signum() " + opSym + " 0)";
      }
    }
    return cond.negated() ? "!" + testExpr : testExpr;
  }

  private String emitConditionNameCondition(ConditionNameCondition condName) {
    IdentifierRef ref = condName.conditionName();
    ResolvedConditionName cond =
        ((ResolvedRef.ConditionNameRef) em.resolveRef(ref)).conditionName();
    ResolvedDataItem parent = cond.parent();
    String parentRead = em.emitReadAtOffset(parent, em.emitOffsetExpr(parent, ref.subscripts()));

    List<ConditionValue> values = cond.values();
    StringBuilder sb = new StringBuilder();
    if (values.size() > 1) {
      sb.append('(');
    }
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        sb.append(" || ");
      }
      ConditionValue cv = values.get(i);
      if (!cv.isRange()) {
        sb.append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.EQ, cv.low()));
      } else if (parent.isNumericEdited()
          && isNumericOrZeroLiteral(cv.low())
          && isNumericOrZeroLiteral(cv.high())) {
        sb.append(emitNumericEditedRangeCompare(parent, parentRead, cv.low(), cv.high()));
      } else {
        sb.append('(')
            .append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.GE, cv.low()))
            .append(" && ")
            .append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.LE, cv.high()))
            .append(')');
      }
    }
    if (values.size() > 1) {
      sb.append(')');
    }
    return sb.toString();
  }

  private static boolean isNumericOrZeroLiteral(Literal lit) {
    return lit instanceof NumericLiteral
        || (lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO);
  }

  private String emitNumericEditedRangeCompare(
      ResolvedDataItem parent, String parentRead, Literal low, Literal high) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
    String maskLit = CodegenHelpers.escapeJavaString(parent.effectiveEditMask());
    String lowExpr = low != null ? toBigDecimalExpr(low) : "null";
    String highExpr = high != null ? toBigDecimalExpr(high) : "null";
    return "CblEdit.isNumericEditedInRange("
        + parentRead
        + ", "
        + maskLit
        + ", "
        + parent.isBlankWhenZero()
        + ", "
        + lowExpr
        + ", "
        + highExpr
        + ")";
  }

  private String emitParentLiteralCompare(
      ResolvedDataItem parent, String parentRead, ComparisonOp op, Literal lit) {
    String opSym = opSymbol(op);
    if (parent.isNumeric()) {
      if (parent.isFloatingPoint()) {
        if (parent.javaType() == JavaTypeKind.FLOAT) {
          return "(" + parentRead + " " + opSym + " " + toFloatExpr(lit) + ")";
        }
        return "(" + parentRead + " " + opSym + " " + toDoubleExpr(lit) + ")";
      }
      if (parent.javaType() == JavaTypeKind.LONG) {
        String litLong = tryEmitExactLong(new OperandExpr(lit, lit.span()));
        if (litLong != null) {
          return "(" + parentRead + " " + opSym + " " + litLong + ")";
        }
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        return "(BigDecimal.valueOf("
            + parentRead
            + ").compareTo("
            + toBigDecimalExpr(lit)
            + ") "
            + opSym
            + " 0)";
      }
      return "(" + parentRead + ".compareTo(" + toBigDecimalExpr(lit) + ") " + opSym + " 0)";
    }
    if (parent.isNumericEdited() && isNumericOrZeroLiteral(lit)) {
      if (op == ComparisonOp.EQ) {
        String mask = parent.effectiveEditMask();
        BigDecimal targetVal = (lit instanceof NumericLiteral num) ? num.value() : BigDecimal.ZERO;
        String formatted = CblEdit.formatNumericEdited(targetVal, mask, parent.isBlankWhenZero());
        BigDecimal roundTripped = CblEdit.deeditNumeric(formatted, mask);
        if (roundTripped.compareTo(targetVal) != 0) {
          return "false";
        }
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        return "(CblData.cmpAlpha("
            + parentRead
            + ", "
            + CodegenHelpers.escapeJavaString(formatted)
            + ", "
            + em.collationExpr()
            + ") == 0)";
      }
      return emitNumericEditedRangeCompare(
          parent,
          parentRead,
          op == ComparisonOp.GE ? lit : null,
          op == ComparisonOp.LE ? lit : null);
    }
    // Alphanumeric, alphabetic, or group parent
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    String rightStr;
    if (lit instanceof StringLiteral str) {
      rightStr =
          parent.isJustifiedRight()
              ? CodegenHelpers.fitStringLiteralRightExpr(str.value(), parent.length())
              : CodegenHelpers.escapeJavaString(str.value());
    } else if (lit instanceof FigurativeLiteral fig) {
      if (fig.kind() == FigurativeKind.SPACE) {
        rightStr = "\"\"";
      } else if (isNonSpaceFigurative(fig) && em.isDynamicOdoGroup(parent)) {
        return "(CblData.cmpAlphaToFigurative("
            + parentRead
            + ", "
            + em.emitFigurativeSingleChar(fig)
            + ", "
            + em.collationExpr()
            + ") "
            + opSym
            + " 0)";
      } else {
        rightStr = em.emitFigurativeForWidth(fig, comparisonFigurativeWidth(parent.length()));
      }
    } else {
      throw new IllegalArgumentException(
          "Incompatible level-88 literal for non-numeric parent: " + parent.cobolName());
    }
    return "(CblData.cmpAlpha("
        + parentRead
        + ", "
        + rightStr
        + ", "
        + em.collationExpr()
        + ") "
        + opSym
        + " 0)";
  }

  private String emitComparison(ComparisonCondition cmp) {
    if (cmp.abbreviatedObject()
        && cmp.right() instanceof OperandExpr(IdentifierRef ref, var ignored)
        && !ref.hasRefMod()
        && em.resolveRef(ref) instanceof ResolvedRef.ConditionNameRef) {
      String condExpr = emitConditionNameCondition(new ConditionNameCondition(ref, cmp.span()));
      return cmp.abbreviatedExplicitNot() ? "!" + condExpr : condExpr;
    }
    Expr left = cmp.left();
    Expr right = cmp.right();
    String opSym = opSymbol(cmp.op());
    String result;

    if (isObjectRefOrNull(left) || isObjectRefOrNull(right)) {
      String leftRef = emitObjectRefCompareOperand(left);
      String rightRef = emitObjectRefCompareOperand(right);
      result = "(" + leftRef + " == " + rightRef + ")";
    } else if (isNumericOrZero(left) && isNumericOrZero(right)) {
      if (exprContainsFloatingPoint(left) || exprContainsFloatingPoint(right)) {
        // Use Java relational ops (never Float/Double.compare) so -0.0 == 0.0 is true.
        if (!exprContainsDouble(left) && !exprContainsDouble(right)) {
          result = "(" + emitFloatExpr(left) + " " + opSym + " " + emitFloatExpr(right) + ")";
        } else {
          result = "(" + emitDoubleExpr(left) + " " + opSym + " " + emitDoubleExpr(right) + ")";
        }
      } else {
        String leftLong = tryEmitExactLong(left);
        String rightLong = leftLong != null ? tryEmitExactLong(right) : null;
        if (leftLong != null && rightLong != null) {
          result = "(" + leftLong + " " + opSym + " " + rightLong + ")";
        } else {
          result =
              "("
                  + emitBigDecimalExpr(left)
                  + ".compareTo("
                  + emitBigDecimalExpr(right)
                  + ") "
                  + opSym
                  + " 0)";
        }
      }
    } else {
      if (!(left instanceof OperandExpr leftOp) || !(right instanceof OperandExpr rightOp)) {
        throw new IllegalArgumentException("Non-numeric comparison requires simple operands");
      }
      Operand lOperand = leftOp.operand();
      Operand rOperand = rightOp.operand();
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (lOperand instanceof FigurativeLiteral lFig
          && rOperand instanceof FigurativeLiteral rFig) {
        result =
            "(CblData.cmpFigurativeToFigurative("
                + em.emitFigurativeSingleChar(lFig)
                + ", "
                + em.emitFigurativeSingleChar(rFig)
                + ", "
                + em.collationExpr()
                + ") "
                + opSym
                + " 0)";
      } else if (lOperand instanceof FigurativeLiteral lFig
          && isNonSpaceFigurative(lFig)
          && isDynamicAlphaOperand(rOperand)) {
        String pat = em.emitFigurativeSingleChar(lFig);
        String rightStr = emitAlphaCompareOperand(rOperand, null);
        result =
            "(CblData.cmpAlphaFigurative("
                + pat
                + ", "
                + rightStr
                + ", "
                + em.collationExpr()
                + ") "
                + opSym
                + " 0)";
      } else if (rOperand instanceof FigurativeLiteral rFig
          && isNonSpaceFigurative(rFig)
          && isDynamicAlphaOperand(lOperand)) {
        String leftStr = emitAlphaCompareOperand(lOperand, null);
        String pat = em.emitFigurativeSingleChar(rFig);
        result =
            "(CblData.cmpAlphaToFigurative("
                + leftStr
                + ", "
                + pat
                + ", "
                + em.collationExpr()
                + ") "
                + opSym
                + " 0)";
      } else {
        String leftStr = emitAlphaCompareOperand(lOperand, rOperand);
        String rightStr = emitAlphaCompareOperand(rOperand, lOperand);
        result =
            "(CblData.cmpAlpha("
                + leftStr
                + ", "
                + rightStr
                + ", "
                + em.collationExpr()
                + ") "
                + opSym
                + " 0)";
      }
    }

    return cmp.negated() ? "!" + result : result;
  }

  private static boolean isNonSpaceFigurative(FigurativeLiteral fig) {
    return fig.kind() != FigurativeKind.SPACE && fig.kind() != FigurativeKind.NULL;
  }

  private boolean isDynamicAlphaOperand(Operand op) {
    return (op instanceof IdentifierRef ref
            && (ref.hasRefMod() || em.isDynamicOdoGroup(em.resolve(ref))))
        || op instanceof FunctionCall;
  }

  private boolean isObjectRefOrNull(Expr expr) {
    if (!(expr instanceof OperandExpr opExpr)) {
      return false;
    }
    return switch (opExpr.operand()) {
      case FigurativeLiteral fig -> fig.kind() == FigurativeKind.NULL;
      case IdentifierRef ref -> {
        if (ref.hasRefMod()) {
          yield false;
        }
        ResolvedRef resolved = em.resolveRef(ref);
        yield resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && item.isObjectRef();
      }
      default -> false;
    };
  }

  private String emitObjectRefCompareOperand(Expr expr) {
    Operand op = ((OperandExpr) expr).operand();
    if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      return "null";
    }
    if (op instanceof IdentifierRef ref) {
      return em.emitRead(ref);
    }
    throw new IllegalArgumentException("Expected object reference or NULL operand: " + op);
  }

  private boolean isNumericOrZero(Expr expr) {
    return switch (expr) {
      case UnaryExpr ignored -> true;
      case BinaryExpr ignored -> true;
      case OperandExpr opExpr ->
          switch (opExpr.operand()) {
            case NumericLiteral ignored -> true;
            case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
            case IdentifierRef ref -> {
              if (ref.hasRefMod()) {
                yield false;
              }
              ResolvedRef resolved = em.resolveRef(ref);
              if (resolved instanceof ResolvedRef.IndexNameRef) {
                yield true;
              }
              ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
              yield item.isNumeric() || item.isUsageIndex();
            }
            case StringLiteral ignored -> false;
            case FunctionCall fn -> isFunctionNumeric(fn);
          };
    };
  }

  String tryEmitExactLong(Expr expr) {
    if (!(expr instanceof OperandExpr opExpr)) {
      return null;
    }
    return switch (opExpr.operand()) {
      case IdentifierRef ref -> {
        if (ref.hasRefMod()) {
          yield null;
        }
        ResolvedRef resolved = em.resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          yield "((long) " + em.indexFieldExpr(idx) + ")";
        }
        ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
        if (item.javaType() == JavaTypeKind.INT) {
          yield "((long) " + em.emitRead(ref) + ")";
        }
        yield item.javaType() == JavaTypeKind.LONG ? em.emitRead(ref) : null;
      }
      case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO ? "0L" : null;
      case NumericLiteral num -> {
        BigDecimal stripped = num.value().stripTrailingZeros();
        if (stripped.scale() <= 0) {
          try {
            long val = stripped.longValueExact();
            if (val != Long.MIN_VALUE) {
              yield val + "L";
            }
          } catch (ArithmeticException ignored) {
            // Fall through to BigDecimal comparison.
          }
        }
        yield null;
      }
      case StringLiteral ignored -> null;
      case FunctionCall fn -> {
        String name = fn.name().toUpperCase(Locale.ROOT);
        if (name.equals("LENGTH")
            || (name.equals("INTEGER") && isLongRangeIntegerFunctionCall(fn))) {
          yield emitNumericFunctionAsLong(fn);
        }
        yield null;
      }
    };
  }

  private boolean isLongRangeIntegerFunctionCall(FunctionCall fn) {
    return em.program.longRangeIntegerCalls().contains(fn);
  }

  String emitAlphaCompareOperand(Operand op, Operand other) {
    return switch (op) {
      case IdentifierRef ref -> {
        if (ref.hasRefMod()) {
          yield em.emitRead(ref);
        }
        ResolvedDataItem item = em.resolve(ref);
        if (!item.isString()) {
          throw new IllegalArgumentException(
              "Expected string item in alpha comparison: " + ref.name());
        }
        yield em.emitRead(ref);
      }
      case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
      case FunctionCall fn -> emitAlphaFunctionCall(fn);
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.SPACE) {
          // CblData.cmpAlpha pads the shorter string with ' ', so "" equals any run of spaces.
          yield "\"\"";
        }
        if (other instanceof IdentifierRef otherRef) {
          ResolvedDataItem otherItem = em.resolve(otherRef);
          if (otherRef.hasRefMod() || em.isDynamicOdoGroup(otherItem)) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String pat = em.emitFigurativeSingleChar(fig);
            yield "CblData.repeatToLength("
                + pat
                + ", Math.max(1, ("
                + em.emitRead(otherRef)
                + ").length()))";
          }
          yield em.emitFigurativeForWidth(fig, comparisonFigurativeWidth(otherItem.length()));
        }
        if (other instanceof StringLiteral otherStr) {
          yield em.emitFigurativeForWidth(
              fig, comparisonFigurativeWidth(otherStr.value().length()));
        }
        if (other instanceof FunctionCall otherFn) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          String pat = em.emitFigurativeSingleChar(fig);
          yield "CblData.repeatToLength("
              + pat
              + ", Math.max(1, ("
              + emitAlphaFunctionCall(otherFn)
              + ").length()))";
        }
        yield em.emitFigurativeSingleChar(fig);
      }
      case NumericLiteral ignored ->
          throw new IllegalArgumentException("Numeric literal cannot be compared alphanumerically");
    };
  }

  String emitAlphaCompareOperand(Operand op, int otherWidth) {
    if (op instanceof FigurativeLiteral fig) {
      if (fig.kind() == FigurativeKind.SPACE) {
        return "\"\"";
      }
      return em.emitFigurativeForWidth(fig, comparisonFigurativeWidth(otherWidth));
    }
    return emitAlphaCompareOperand(op, null);
  }

  private static int comparisonFigurativeWidth(int peerWidth) {
    return Math.max(1, peerWidth);
  }

  private static String opSymbol(ComparisonOp op) {
    return switch (op) {
      case EQ -> "==";
      case GT -> ">";
      case LT -> "<";
      case GE -> ">=";
      case LE -> "<=";
    };
  }
}
