package dev.cblang.codegen;

import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SignPosition;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.Usage;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import java.util.ArrayList;
import java.util.List;

final class StringTableEmitter {
  private final JavaCodeGenerator.Emitter em;

  StringTableEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  String emitStringOperand(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> {
        ResolvedDataItem item = em.resolve(ref);
        if (ref.hasRefMod() || item.isString() || item.isGroup()) {
          yield em.emitRead(ref);
        }
        if (item.ast().sign() != null && item.ast().sign().separate()) {
          yield em.moveArithEmitter.emitPlainNumericRawAlpha(item, em.emitRead(ref));
        }
        yield em.moveArithEmitter.emitNumericItemAsAlpha(item, em.emitRead(ref));
      }
      case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
      case FigurativeLiteral fig -> em.emitFigurativeSingleChar(fig);
      case NumericLiteral num ->
          CodegenHelpers.escapeJavaString(CodegenHelpers.stripLeadingSign(num.raw()));
      case FunctionCall fn -> em.controlFlowExprEmitter.emitAlphaFunctionCall(fn);
    };
  }

  String emitStringStmtOperand(Operand op) {
    if (op instanceof IdentifierRef ref) {
      ResolvedDataItem item = em.resolve(ref);
      if (!ref.hasRefMod() && item.isNumeric() && item.effectiveUsage() == Usage.DISPLAY) {
        if (item.isBufferBacked()) {
          String offExpr = em.emitOffsetExpr(item, ref.subscripts());
          return em.emitLinkageAwareAlphaReadExpr(
              item, offExpr, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
        }
        return em.moveArithEmitter.emitPlainNumericRawAlpha(item, em.emitRead(ref));
      }
    }
    return emitStringOperand(op);
  }

  boolean emitString(StringStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
    List<String> srcExprs = new ArrayList<>();
    List<String> delimExprs = new ArrayList<>();
    for (StringStmt.SourceGroup group : stmt.sources()) {
      String delimExpr =
          group.delimiter() == null ? "null" : emitStringStmtOperand(group.delimiter());
      for (Operand op : group.operands()) {
        srcExprs.add(emitStringStmtOperand(op));
        delimExprs.add(delimExpr);
      }
    }
    ClampedPointer ptr = emitClampedPointerInit(stmt.pointer(), indent);
    String resVar = em.nextTemp();
    em.line(
        indent,
        "CblStringOps.StringResult "
            + resVar
            + " = CblStringOps.string("
            + em.emitRead(stmt.intoTarget(), true)
            + ", "
            + ptr.ptrExpr()
            + ", new String[]{"
            + String.join(", ", srcExprs)
            + "}, new String[]{"
            + String.join(", ", delimExprs)
            + "});");
    em.line(indent, em.emitWriteStmt(stmt.intoTarget(), resVar + ".value()"));
    emitPointerWriteBack(ptr, resVar, indent);
    return emitOverflowBranches(
        resVar + ".overflow()", stmt.onOverflow(), stmt.notOnOverflow(), indent);
  }

  boolean emitUnstring(UnstringStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
    List<String> delimExprs = new ArrayList<>();
    List<String> allExprs = new ArrayList<>();
    for (UnstringStmt.DelimiterSpec spec : stmt.delimiters()) {
      delimExprs.add(emitStringOperand(spec.value()));
      allExprs.add(Boolean.toString(spec.all()));
    }
    List<String> lenExprs = new ArrayList<>();
    record IntoReceivers(
        UnstringReceiver target, UnstringReceiver delimiter, UnstringReceiver count) {}
    List<IntoReceivers> receivers = new ArrayList<>();
    // Earlier writes may change subscripts, ODO bounds, or reference modification operands.
    for (UnstringStmt.IntoTarget t : stmt.intoTargets()) {
      UnstringReceiver target = snapshotUnstringReceiver(t.target(), indent);
      lenExprs.add(emitUnstringTargetLengthExpr(target));
      receivers.add(
          new IntoReceivers(
              target,
              snapshotUnstringReceiver(t.delimiterIn(), indent),
              snapshotUnstringReceiver(t.countIn(), indent)));
    }
    UnstringReceiver pointer = snapshotUnstringReceiver(stmt.pointer(), indent);
    UnstringReceiver tally = snapshotUnstringReceiver(stmt.tallying(), indent);
    ClampedPointer ptr =
        pointer == null
            ? emitClampedPointerInit(null, null, indent)
            : emitClampedPointerInit(pointer.item(), pointer.offset(), indent);
    String resVar = em.nextTemp();
    em.line(
        indent,
        "CblStringOps.UnstringResult "
            + resVar
            + " = CblStringOps.unstring("
            + em.emitRead(stmt.source())
            + ", "
            + ptr.ptrExpr()
            + ", new String[]{"
            + String.join(", ", delimExprs)
            + "}, new boolean[]{"
            + String.join(", ", allExprs)
            + "}, new int[]{"
            + String.join(", ", lenExprs)
            + "});");
    for (int i = 0; i < receivers.size(); i++) {
      IntoReceivers into = receivers.get(i);
      UnstringReceiver target = into.target();
      em.line(indent, "if (" + resVar + ".receivingCount() > " + i + ") {");
      ResolvedDataItem targetItem = target.item();
      String valExpr = resVar + ".values()[" + i + "]";
      if (target.start() != null
          || targetItem.isGroup()
          || (targetItem.isString() && !targetItem.isNumericEdited())) {
        emitUnstringAlphaWriteBack(target, valExpr, indent + 1);
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        String parseExpr =
            (targetItem.effectiveUsage() == Usage.DISPLAY
                    && targetItem.ast().sign() != null
                    && targetItem.ast().sign().separate())
                ? "CblData.parseSeparateSignDec("
                    + valExpr
                    + ", "
                    + (targetItem.ast().sign().position() == SignPosition.LEADING)
                    + ")"
                : "CblData.parseDec(" + valExpr + ")";
        emitAssignDecimal(targetItem, target.offset(), parseExpr, indent + 1);
      }
      if (into.delimiter() != null) {
        emitUnstringAlphaWriteBack(
            into.delimiter(), resVar + ".delimiters()[" + i + "]", indent + 1);
      }
      if (into.count() != null) {
        emitWriteLongToItem(
            into.count().item(),
            into.count().offset(),
            "((long) " + resVar + ".counts()[" + i + "])",
            indent + 1);
      }
      em.line(indent, "}");
    }
    emitPointerWriteBack(ptr, resVar, indent);
    if (tally != null) {
      emitIncrementItemByLong(
          tally.item(), tally.offset(), "(long) " + resVar + ".receivingCount()", indent);
    }
    return emitOverflowBranches(
        resVar + ".overflow()", stmt.onOverflow(), stmt.notOnOverflow(), indent);
  }

  private record UnstringReceiver(
      ResolvedDataItem item, String offset, String width, String start, String length) {}

  private UnstringReceiver snapshotUnstringReceiver(IdentifierRef ref, int indent) {
    if (ref == null) {
      return null;
    }
    ResolvedDataItem item = em.resolve(ref);
    String offset = snapshotOffset(item, ref, indent);
    String width = null;
    if (em.isDynamicOdoGroup(item)) {
      JavaCodeGenerator.Emitter.EffectiveLengthMode mode =
          ref.hasRefMod()
              ? JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL
              : JavaCodeGenerator.Emitter.EffectiveLengthMode.RECEIVING;
      width = snapshot("int", em.emitEffectiveByteLengthExpr(item, offset, mode), indent);
    } else if (ref.hasRefMod()) {
      width =
          item.isBufferBacked()
              ? em.emitEffectiveByteLengthExpr(
                  item, offset, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL)
              : Integer.toString(item.storageByteLength());
    }
    String start = null;
    String length = null;
    if (ref.hasRefMod()) {
      start = snapshot("long", em.emitSubscriptLongExpr(ref.refMod().start()), indent);
      if (ref.refMod().length() != null) {
        length = snapshot("long", em.emitSubscriptLongExpr(ref.refMod().length()), indent);
      }
    }
    return new UnstringReceiver(item, offset, width, start, length);
  }

  private String snapshotOffset(ResolvedDataItem item, IdentifierRef ref, int indent) {
    String offset = em.emitOffsetExpr(item, ref.subscripts());
    if (!ref.subscripts().isEmpty() || item.isVariablyLocated()) {
      offset = snapshot("int", offset, indent);
    }
    return offset;
  }

  private String snapshot(String type, String expr, int indent) {
    String var = em.nextTemp();
    em.line(indent, type + " " + var + " = " + expr + ";");
    return var;
  }

  private String emitUnstringTargetLengthExpr(UnstringReceiver receiver) {
    if (receiver.start() != null) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      String lengthExpr =
          receiver.length() != null
              ? receiver.length()
              : receiver.width() + " - " + receiver.start() + " + 1L";
      return "Math.max(0, CblData.clampToInt(" + lengthExpr + "))";
    }
    if (receiver.width() != null) {
      return receiver.width();
    }
    ResolvedDataItem item = receiver.item();
    // IBM UNSTRING Table 58 counts integer digit positions, not separate signs or fractions.
    return Integer.toString(
        item.isNumeric()
            ? item.integerDigits()
            : Math.max(1, item.isGroup() ? item.byteLength() : item.length()));
  }

  private void emitUnstringAlphaWriteBack(UnstringReceiver receiver, String value, int indent) {
    if (receiver.width() != null) {
      emitAlphaWriteBack(
          receiver.item(),
          receiver.offset(),
          receiver.width(),
          receiver.start(),
          receiver.length(),
          value,
          indent);
    } else {
      em.moveArithEmitter.emitMoveStringExprToTarget(
          value, receiver.item(), receiver.offset(), indent);
    }
  }

  private record ClampedPointer(
      ResolvedDataItem item, String offset, String ptrExpr, String writeBackGuard) {}

  private ClampedPointer emitClampedPointerInit(IdentifierRef ptrRef, int indent) {
    if (ptrRef == null) {
      return emitClampedPointerInit(null, null, indent);
    }
    ResolvedDataItem item = em.resolve(ptrRef);
    return emitClampedPointerInit(item, snapshotOffset(item, ptrRef, indent), indent);
  }

  private ClampedPointer emitClampedPointerInit(
      ResolvedDataItem ptrItem, String offset, int indent) {
    if (ptrItem == null) {
      return new ClampedPointer(null, null, "1", null);
    }
    if (ptrItem.javaType() == JavaTypeKind.BIG_DECIMAL) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String rawVar = em.nextTemp();
      String inRangeVar = em.nextTemp();
      em.line(indent, "BigDecimal " + rawVar + " = " + em.emitReadAtOffset(ptrItem, offset) + ";");
      em.line(
          indent,
          "boolean "
              + inRangeVar
              + " = "
              + rawVar
              + ".compareTo(BigDecimal.valueOf(Integer.MIN_VALUE)) >= 0 && "
              + rawVar
              + ".compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0;");
      String ptrExpr =
          "("
              + inRangeVar
              + " ? "
              + rawVar
              + ".intValue() : ("
              + rawVar
              + ".signum() < 0 ? Integer.MIN_VALUE : Integer.MAX_VALUE))";
      return new ClampedPointer(ptrItem, offset, ptrExpr, inRangeVar);
    }
    String rawVar = em.nextTemp();
    String clampedVar = em.nextTemp();
    em.line(indent, "long " + rawVar + " = " + em.emitReadAsLong(ptrItem, offset) + ";");
    em.line(
        indent,
        "int "
            + clampedVar
            + " = Math.clamp("
            + rawVar
            + ", Integer.MIN_VALUE, Integer.MAX_VALUE);");
    return new ClampedPointer(ptrItem, offset, clampedVar, rawVar + " == " + clampedVar);
  }

  private void emitPointerWriteBack(ClampedPointer ptr, String result, int indent) {
    if (ptr.item() != null) {
      em.line(indent, "if (" + ptr.writeBackGuard() + ") {");
      emitWriteLongToItem(
          ptr.item(), ptr.offset(), "((long) " + result + ".pointer())", indent + 1);
      em.line(indent, "}");
    }
  }

  private boolean emitOverflowBranches(
      String condExpr, List<Statement> onOverflow, List<Statement> notOnOverflow, int indent) {
    boolean hasOn = !onOverflow.isEmpty();
    boolean hasNotOn = !notOnOverflow.isEmpty();
    if (hasOn && hasNotOn) {
      em.line(indent, "if (" + condExpr + ") {");
      boolean onTerm = em.emitStatements(onOverflow, indent + 1);
      em.line(indent, "} else {");
      boolean notOnTerm = em.emitStatements(notOnOverflow, indent + 1);
      em.line(indent, "}");
      return onTerm && notOnTerm;
    }
    if (hasOn) {
      em.line(indent, "if (" + condExpr + ") {");
      em.emitStatements(onOverflow, indent + 1);
      em.line(indent, "}");
      return false;
    }
    if (hasNotOn) {
      em.line(indent, "if (!(" + condExpr + ")) {");
      em.emitStatements(notOnOverflow, indent + 1);
      em.line(indent, "}");
      return false;
    }
    return false;
  }

  private void emitAssignDecimal(
      ResolvedDataItem item, String offset, String decimalExpr, int indent) {
    String fitted = em.moveArithEmitter.fitFromBigDecimal(item, decimalExpr, false, false);
    em.line(indent, em.emitWriteStmtAtOffset(item, offset, fitted));
  }

  private void emitWriteLongToItem(
      ResolvedDataItem item, String offset, String longExpr, int indent) {
    if (item.javaType() == JavaTypeKind.LONG) {
      em.line(indent, em.emitWriteStmtAtOffset(item, offset, em.emitFitLongExpr(item, longExpr)));
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      emitAssignDecimal(item, offset, "BigDecimal.valueOf(" + longExpr + ")", indent);
    }
  }

  private void emitIncrementItemByLong(
      IdentifierRef ref, ResolvedDataItem item, String deltaLongExpr, int indent) {
    emitIncrementItemByLong(item, em.emitOffsetExpr(item, ref.subscripts()), deltaLongExpr, indent);
  }

  private void emitIncrementItemByLong(
      ResolvedDataItem item, String offset, String deltaLongExpr, int indent) {
    String read = em.emitReadAtOffset(item, offset);
    switch (item.javaType()) {
      case LONG -> {
        boolean bufferedWideBinary =
            item.isBufferBacked()
                && (item.effectiveUsage() == Usage.BINARY
                    || item.effectiveUsage() == Usage.COMP
                    || item.effectiveUsage() == Usage.COMP_4);
        if (item.comp5ByteWidth() == 8
            && ((item.isComp5() && !item.signed()) || bufferedWideBinary)) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          emitAssignDecimal(
              item,
              offset,
              "BigDecimal.valueOf(" + read + ").add(BigDecimal.valueOf(" + deltaLongExpr + "))",
              indent);
        } else {
          emitWriteLongToItem(item, offset, "(" + read + " + (" + deltaLongExpr + "))", indent);
        }
      }
      case INT ->
          em.line(
              indent,
              em.emitWriteStmtAtOffset(
                  item, offset, "(" + read + " + (int) (" + deltaLongExpr + "))"));
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        emitAssignDecimal(
            item, offset, read + ".add(BigDecimal.valueOf(" + deltaLongExpr + "))", indent);
      }
      case FLOAT -> {
        String expr = "(" + read + " + (float) (" + deltaLongExpr + "))";
        String fitted = em.moveArithEmitter.fitFromFloat(item, expr, false, false);
        em.line(indent, em.emitWriteStmtAtOffset(item, offset, fitted));
      }
      case DOUBLE -> {
        String expr = "(" + read + " + (double) (" + deltaLongExpr + "))";
        String fitted = em.moveArithEmitter.fitFromDouble(item, expr, false, false);
        em.line(indent, em.emitWriteStmtAtOffset(item, offset, fitted));
      }
      default ->
          throw new IllegalArgumentException(
              "Expected numeric or index counter item: " + item.cobolName());
    }
  }

  private record SnapReplaceRule(
      String modeConst, String patExpr, String replExpr, String beforeExpr, String afterExpr) {}

  private record SnapConverting(
      String fromExpr, String toExpr, boolean figurativeTo, String beforeExpr, String afterExpr) {}

  void emitInspect(InspectStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
    IdentifierRef targetRef = stmt.target();
    ResolvedDataItem targetItem = em.resolve(targetRef);
    String offExpr =
        targetItem.isBufferBacked() ? em.emitOffsetExpr(targetItem, targetRef.subscripts()) : "0";
    if (targetItem.isBufferBacked()
        && (!targetRef.subscripts().isEmpty() || targetItem.isVariablyLocated())) {
      String offVar = em.nextTemp();
      em.line(indent, "int " + offVar + " = " + offExpr + ";");
      offExpr = offVar;
    }
    String rmStartVar = null;
    String rmLenVar = null;
    if (targetRef.hasRefMod()) {
      rmStartVar = em.nextTemp();
      em.line(
          indent,
          "long "
              + rmStartVar
              + " = "
              + em.emitSubscriptLongExpr(targetRef.refMod().start())
              + ";");
      if (targetRef.refMod().length() != null) {
        rmLenVar = em.nextTemp();
        em.line(
            indent,
            "long "
                + rmLenVar
                + " = "
                + em.emitSubscriptLongExpr(targetRef.refMod().length())
                + ";");
      }
    }
    boolean mutating = !stmt.replacements().isEmpty() || stmt.converting() != null;
    boolean dynamicGroup = em.isDynamicOdoGroup(targetItem);
    String widthExpr = null;
    if (dynamicGroup || (targetRef.hasRefMod() && targetItem.isBufferBacked())) {
      widthExpr =
          em.emitEffectiveByteLengthExpr(
              targetItem, offExpr, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
      if (mutating && dynamicGroup) {
        // A tally may change the ODO counter before write-back.
        String widthVar = em.nextTemp();
        em.line(indent, "int " + widthVar + " = " + widthExpr + ";");
        widthExpr = widthVar;
      }
    }
    String readExpr;
    if (targetRef.hasRefMod()) {
      String lenArg = rmLenVar != null ? ", " + rmLenVar : "";
      if (!targetItem.isBufferBacked()) {
        readExpr =
            "CblStringOps.refModGet("
                + em.plainFieldExpr(targetItem)
                + ", "
                + rmStartVar
                + lenArg
                + ")";
      } else {
        readExpr =
            "CblStringOps.refModGet("
                + em.bufExpr(targetItem)
                + ", "
                + offExpr
                + ", "
                + widthExpr
                + ", "
                + rmStartVar
                + lenArg
                + ", "
                + em.encodingExpr()
                + ")";
      }
    } else if (dynamicGroup) {
      if (em.needsLinkageAlphaGuard(targetItem)) {
        if (mutating) {
          String bufVar = em.nextTemp();
          em.line(indent, "byte[] " + bufVar + " = " + em.bufExpr(targetItem) + ";");
          readExpr =
              "("
                  + offExpr
                  + " < "
                  + em.rawBufRef(targetItem)
                  + "_off || "
                  + widthExpr
                  + " <= 0 ? \"\" : "
                  + em.emitBufferAlphaReadExpr(bufVar, offExpr, widthExpr)
                  + ")";
        } else {
          readExpr =
              em.emitLinkageAwareAlphaReadExpr(
                  targetItem, offExpr, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
        }
      } else {
        readExpr = em.emitBufferAlphaReadExpr(em.bufExpr(targetItem), offExpr, widthExpr);
      }
    } else {
      readExpr = em.emitReadAtOffset(targetItem, offExpr);
    }
    String sVar = em.nextTemp();
    em.line(indent, "String " + sVar + " = " + readExpr + ";");

    boolean hasTallies = !stmt.tallies().isEmpty();
    List<SnapReplaceRule> snapRepls = null;
    SnapConverting snapConv = null;
    if (hasTallies && !stmt.replacements().isEmpty()) {
      snapRepls = new ArrayList<>(stmt.replacements().size());
      for (InspectStmt.ReplaceRule rule : stmt.replacements()) {
        String patExpr = "null";
        if (rule.pattern() != null) {
          String patVar = em.nextTemp();
          em.line(indent, "String " + patVar + " = " + emitStringOperand(rule.pattern()) + ";");
          patExpr = patVar;
        }
        String replVar = em.nextTemp();
        em.line(
            indent,
            "String " + replVar + " = " + emitInspectReplacement(rule, patExpr, indent) + ";");
        String beforeExpr =
            snapshotInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE, indent);
        String afterExpr = snapshotInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER, indent);
        snapRepls.add(
            new SnapReplaceRule(
                replaceModeConst(rule.mode()), patExpr, replVar, beforeExpr, afterExpr));
      }
    }
    if (hasTallies && stmt.converting() != null) {
      InspectStmt.ConvertingClause conv = stmt.converting();
      String fromVar = em.nextTemp();
      em.line(indent, "String " + fromVar + " = " + emitStringOperand(conv.from()) + ";");
      String toExpr;
      if (conv.to() instanceof FigurativeLiteral fig
          && fig.kind() == FigurativeKind.ALL
          && fig.allLiteral().length() > 1) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        toExpr =
            "CblData.repeatToLength("
                + CodegenHelpers.escapeJavaString(fig.allLiteral())
                + ", "
                + fromVar
                + ".length())";
      } else {
        toExpr = emitStringOperand(conv.to());
      }
      String toVar = em.nextTemp();
      em.line(indent, "String " + toVar + " = " + toExpr + ";");
      String beforeExpr = snapshotInspectBound(conv.bounds(), InspectStmt.BoundKind.BEFORE, indent);
      String afterExpr = snapshotInspectBound(conv.bounds(), InspectStmt.BoundKind.AFTER, indent);
      snapConv =
          new SnapConverting(
              fromVar, toVar, conv.to() instanceof FigurativeLiteral, beforeExpr, afterExpr);
    }

    record FlatTally(ResolvedDataItem item, String offset, InspectStmt.TallyRule rule) {}
    List<FlatTally> flatTallies = List.of();
    String singleTallyVar = null;
    String multiTallyVar = null;
    if (hasTallies) {
      flatTallies = new ArrayList<>();
      // Snapshot counter offsets before any tally updates can change subscripts or ODO bounds.
      for (InspectStmt.TallyClause clause : stmt.tallies()) {
        ResolvedDataItem cntItem = em.resolve(clause.counter());
        String cntOffset = snapshotOffset(cntItem, clause.counter(), indent);
        for (InspectStmt.TallyRule rule : clause.rules()) {
          flatTallies.add(new FlatTally(cntItem, cntOffset, rule));
        }
      }
      if (flatTallies.size() == 1) {
        FlatTally ft = flatTallies.getFirst();
        InspectStmt.TallyRule rule = ft.rule();
        String modeConst = tallyModeConst(rule.mode());
        String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
        String beforeExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE);
        String afterExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER);
        singleTallyVar = em.nextTemp();
        em.line(
            indent,
            "long "
                + singleTallyVar
                + " = CblStringOps.inspectTally("
                + sVar
                + ", "
                + modeConst
                + ", "
                + patExpr
                + ", "
                + beforeExpr
                + ", "
                + afterExpr
                + ");");
      } else if (!flatTallies.isEmpty()) {
        List<String> modes = new ArrayList<>();
        List<String> pats = new ArrayList<>();
        List<String> befores = new ArrayList<>();
        List<String> afters = new ArrayList<>();
        for (FlatTally ft : flatTallies) {
          InspectStmt.TallyRule rule = ft.rule();
          modes.add(tallyModeConst(rule.mode()));
          pats.add(rule.pattern() == null ? "null" : emitStringOperand(rule.pattern()));
          befores.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE));
          afters.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER));
        }
        multiTallyVar = em.nextTemp();
        em.line(
            indent,
            "long[] "
                + multiTallyVar
                + " = CblStringOps.inspectTally("
                + sVar
                + ", new int[]{"
                + String.join(", ", modes)
                + "}, new String[]{"
                + String.join(", ", pats)
                + "}, new String[]{"
                + String.join(", ", befores)
                + "}, new String[]{"
                + String.join(", ", afters)
                + "});");
      }
    }
    if (!stmt.replacements().isEmpty()) {
      if (snapRepls != null) {
        if (snapRepls.size() == 1) {
          SnapReplaceRule sr = snapRepls.getFirst();
          em.line(
              indent,
              sVar
                  + " = CblStringOps.inspectReplace("
                  + sVar
                  + ", "
                  + sr.modeConst()
                  + ", "
                  + sr.patExpr()
                  + ", "
                  + sr.replExpr()
                  + ", "
                  + sr.beforeExpr()
                  + ", "
                  + sr.afterExpr()
                  + ");");
        } else {
          List<String> modes = new ArrayList<>(snapRepls.size());
          List<String> pats = new ArrayList<>(snapRepls.size());
          List<String> repls = new ArrayList<>(snapRepls.size());
          List<String> befores = new ArrayList<>(snapRepls.size());
          List<String> afters = new ArrayList<>(snapRepls.size());
          for (SnapReplaceRule sr : snapRepls) {
            modes.add(sr.modeConst());
            pats.add(sr.patExpr());
            repls.add(sr.replExpr());
            befores.add(sr.beforeExpr());
            afters.add(sr.afterExpr());
          }
          em.line(
              indent,
              sVar
                  + " = CblStringOps.inspectReplace("
                  + sVar
                  + ", new int[]{"
                  + String.join(", ", modes)
                  + "}, new String[]{"
                  + String.join(", ", pats)
                  + "}, new String[]{"
                  + String.join(", ", repls)
                  + "}, new String[]{"
                  + String.join(", ", befores)
                  + "}, new String[]{"
                  + String.join(", ", afters)
                  + "});");
        }
      } else if (stmt.replacements().size() == 1) {
        InspectStmt.ReplaceRule rule = stmt.replacements().getFirst();
        String modeConst = replaceModeConst(rule.mode());
        String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
        String effectivePat = patExpr;
        String replExpr;
        if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
            && rule.replacement() instanceof FigurativeLiteral) {
          String patVar = em.nextTemp();
          em.line(indent, "String " + patVar + " = " + patExpr + ";");
          effectivePat = patVar;
          replExpr = emitInspectReplacement(rule, patVar, indent);
        } else {
          replExpr = emitInspectReplacement(rule, patExpr, indent);
        }
        String beforeExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE);
        String afterExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER);
        em.line(
            indent,
            sVar
                + " = CblStringOps.inspectReplace("
                + sVar
                + ", "
                + modeConst
                + ", "
                + effectivePat
                + ", "
                + replExpr
                + ", "
                + beforeExpr
                + ", "
                + afterExpr
                + ");");
      } else {
        List<String> modes = new ArrayList<>();
        List<String> pats = new ArrayList<>();
        List<String> repls = new ArrayList<>();
        List<String> befores = new ArrayList<>();
        List<String> afters = new ArrayList<>();
        for (InspectStmt.ReplaceRule rule : stmt.replacements()) {
          modes.add(replaceModeConst(rule.mode()));
          String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
          String effectivePat = patExpr;
          if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
              && rule.replacement() instanceof FigurativeLiteral) {
            String patVar = em.nextTemp();
            em.line(indent, "String " + patVar + " = " + patExpr + ";");
            effectivePat = patVar;
          }
          pats.add(effectivePat);
          repls.add(emitInspectReplacement(rule, effectivePat, indent));
          befores.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE));
          afters.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER));
        }
        em.line(
            indent,
            sVar
                + " = CblStringOps.inspectReplace("
                + sVar
                + ", new int[]{"
                + String.join(", ", modes)
                + "}, new String[]{"
                + String.join(", ", pats)
                + "}, new String[]{"
                + String.join(", ", repls)
                + "}, new String[]{"
                + String.join(", ", befores)
                + "}, new String[]{"
                + String.join(", ", afters)
                + "});");
      }
    }
    if (stmt.converting() != null) {
      String fromExpr;
      String toExpr;
      boolean figTo;
      String beforeExpr;
      String afterExpr;
      if (snapConv != null) {
        fromExpr = snapConv.fromExpr();
        toExpr = snapConv.toExpr();
        figTo = snapConv.figurativeTo();
        beforeExpr = snapConv.beforeExpr();
        afterExpr = snapConv.afterExpr();
      } else {
        InspectStmt.ConvertingClause conv = stmt.converting();
        fromExpr = emitStringOperand(conv.from());
        if (conv.to() instanceof FigurativeLiteral fig
            && fig.kind() == FigurativeKind.ALL
            && fig.allLiteral().length() > 1) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          String fromVar = em.nextTemp();
          em.line(indent, "String " + fromVar + " = " + fromExpr + ";");
          fromExpr = fromVar;
          toExpr =
              "CblData.repeatToLength("
                  + CodegenHelpers.escapeJavaString(fig.allLiteral())
                  + ", "
                  + fromVar
                  + ".length())";
        } else {
          toExpr = emitStringOperand(conv.to());
        }
        figTo = conv.to() instanceof FigurativeLiteral;
        beforeExpr = emitInspectBound(conv.bounds(), InspectStmt.BoundKind.BEFORE);
        afterExpr = emitInspectBound(conv.bounds(), InspectStmt.BoundKind.AFTER);
      }
      em.line(
          indent,
          sVar
              + " = CblStringOps.inspectConvert("
              + sVar
              + ", "
              + fromExpr
              + ", "
              + toExpr
              + ", "
              + figTo
              + ", "
              + beforeExpr
              + ", "
              + afterExpr
              + ");");
    }
    // Mutate counters and target only after all tally/replace/convert operands have validated.
    if (singleTallyVar != null) {
      FlatTally ft = flatTallies.getFirst();
      emitIncrementItemByLong(ft.item(), ft.offset(), singleTallyVar, indent);
    } else if (multiTallyVar != null) {
      for (int i = 0; i < flatTallies.size(); i++) {
        FlatTally ft = flatTallies.get(i);
        emitIncrementItemByLong(ft.item(), ft.offset(), multiTallyVar + "[" + i + "]", indent);
      }
    }
    if (mutating) {
      emitAlphaWriteBack(targetItem, offExpr, widthExpr, rmStartVar, rmLenVar, sVar, indent);
    }
  }

  private void emitAlphaWriteBack(
      ResolvedDataItem targetItem,
      String offExpr,
      String widthExpr,
      String rmStartVar,
      String rmLenVar,
      String sVar,
      int indent) {
    if (rmStartVar != null) {
      String lenArg = rmLenVar != null ? ", " + rmLenVar : "";
      if (!targetItem.isBufferBacked()) {
        em.line(
            indent,
            em.plainFieldExpr(targetItem)
                + " = CblStringOps.refModSet("
                + em.plainFieldExpr(targetItem)
                + ", "
                + rmStartVar
                + lenArg
                + ", "
                + sVar
                + ");");
      } else {
        em.line(
            indent,
            "CblStringOps.refModSet("
                + em.bufExpr(targetItem)
                + ", "
                + offExpr
                + ", "
                + widthExpr
                + ", "
                + rmStartVar
                + lenArg
                + ", "
                + sVar
                + ", "
                + em.encodingExpr()
                + ");");
      }
    } else if (widthExpr != null) {
      if (em.needsLinkageAlphaGuard(targetItem)) {
        String bufVar = em.nextTemp();
        String lenVar = em.nextTemp();
        em.line(indent, "byte[] " + bufVar + " = " + em.bufExpr(targetItem) + ";");
        em.line(indent, "int " + lenVar + " = " + widthExpr + ";");
        em.line(
            indent,
            "if ("
                + offExpr
                + " >= "
                + em.rawBufRef(targetItem)
                + "_off && "
                + lenVar
                + " > 0) {");
        em.line(indent + 1, em.emitBufferAlphaWriteStmt(bufVar, offExpr, lenVar, sVar));
        em.line(indent, "}");
      } else {
        em.line(
            indent, em.emitBufferAlphaWriteStmt(em.bufExpr(targetItem), offExpr, widthExpr, sVar));
      }
    } else {
      em.line(indent, em.emitWriteStmtAtOffset(targetItem, offExpr, sVar));
    }
  }

  private String snapshotInspectBound(
      List<InspectStmt.BoundClause> bounds, InspectStmt.BoundKind kind, int indent) {
    for (InspectStmt.BoundClause b : bounds) {
      if (b.kind() == kind) {
        String var = em.nextTemp();
        em.line(indent, "String " + var + " = " + emitStringOperand(b.delimiter()) + ";");
        return var;
      }
    }
    return "null";
  }

  private static String tallyModeConst(InspectStmt.TallyMode mode) {
    return switch (mode) {
      case CHARACTERS -> "CblStringOps.MODE_CHARACTERS";
      case ALL -> "CblStringOps.MODE_ALL";
      case LEADING -> "CblStringOps.MODE_LEADING";
    };
  }

  private static String replaceModeConst(InspectStmt.ReplaceMode mode) {
    return switch (mode) {
      case CHARACTERS -> "CblStringOps.MODE_CHARACTERS";
      case ALL -> "CblStringOps.MODE_ALL";
      case LEADING -> "CblStringOps.MODE_LEADING";
      case FIRST -> "CblStringOps.MODE_FIRST";
    };
  }

  private String emitInspectReplacement(InspectStmt.ReplaceRule rule, String patExpr, int indent) {
    if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
        && rule.replacement() instanceof FigurativeLiteral fig) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      return "CblData.repeatToLength("
          + em.emitFigurativeSingleChar(fig)
          + ", ("
          + patExpr
          + ").length())";
    }
    return emitStringOperand(rule.replacement());
  }

  private String emitInspectBound(
      List<InspectStmt.BoundClause> bounds, InspectStmt.BoundKind kind) {
    for (InspectStmt.BoundClause b : bounds) {
      if (b.kind() == kind) {
        return emitStringOperand(b.delimiter());
      }
    }
    return "null";
  }

  boolean emitSearch(SearchStmt stmt, int indent) {
    AnalyzedProgram.ResolvedSearch rs = em.program.resolvedSearch(stmt);
    if (rs == null) {
      return false;
    }
    String limitExpr = em.emitOccursLimitExpr(rs.dimension());
    String foundVar = em.nextTemp();
    em.line(indent, "boolean " + foundVar + " = false;");

    String idxField = em.indexFieldExpr(rs.primaryIndex());
    List<Expr> outerSubs = stmt.table().subscripts();
    List<String> snapOuterIdxVars = stmt.all() ? new ArrayList<>(outerSubs.size()) : List.of();
    if (!outerSubs.isEmpty()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      List<OccursDimension> tableDims = rs.tableItem().dimensions();
      for (int i = 0; i < outerSubs.size(); i++) {
        String checkExpr =
            "CblData.idxCheck("
                + em.emitSubscriptLongExpr(outerSubs.get(i))
                + ", "
                + em.emitOccursLimitExpr(tableDims.get(i))
                + ");";
        if (stmt.all()) {
          String subVar = em.nextTemp();
          em.line(indent, "int " + subVar + " = " + checkExpr);
          snapOuterIdxVars.add(subVar);
        } else {
          em.line(indent, checkExpr);
        }
      }
    }
    if (!stmt.all()) {
      // Linear SEARCH
      boolean varyingIsSameTableIndex = false;
      ResolvedIndexName varyingIndex = null;
      ResolvedDataItem varyingItem = null;
      if (stmt.varying() != null) {
        ResolvedRef vr = em.resolveRef(stmt.varying());
        if (vr instanceof ResolvedRef.IndexNameRef(ResolvedIndexName vIdx)) {
          if (vIdx.tableItem() == rs.tableItem()) {
            idxField = em.indexFieldExpr(vIdx);
            varyingIsSameTableIndex = true;
          } else {
            varyingIndex = vIdx;
          }
        } else if (vr instanceof ResolvedRef.DataItemRef(ResolvedDataItem vItem)) {
          varyingItem = vItem;
        }
      }
      String limVar = em.nextTemp();
      em.line(indent, "int " + limVar + " = " + limitExpr + ";");
      em.line(indent, "while (" + idxField + " >= 1 && " + idxField + " <= " + limVar + ") {");
      for (int i = 0; i < stmt.whenClauses().size(); i++) {
        SearchStmt.WhenClause wc = stmt.whenClauses().get(i);
        String kw = i == 0 ? "if (" : "} else if (";
        em.line(indent + 1, kw + em.controlFlowExprEmitter.emitCondition(wc.condition()) + ") {");
        em.line(indent + 2, foundVar + " = true;");
        boolean term = em.emitStatements(wc.statements(), indent + 2);
        if (!term) {
          em.line(indent + 2, "break;");
        }
      }
      em.line(indent + 1, "}");
      em.line(indent + 1, idxField + "++;");
      if (!varyingIsSameTableIndex && varyingIndex != null) {
        em.line(indent + 1, em.indexFieldExpr(varyingIndex) + "++;");
      } else if (varyingItem != null) {
        emitIncrementItemByLong(stmt.varying(), varyingItem, "1L", indent + 1);
      }
      em.line(indent, "}");
    } else {
      // Binary SEARCH ALL
      String loVar = em.nextTemp();
      String hiVar = em.nextTemp();
      em.line(indent, "int " + loVar + " = 1;");
      em.line(indent, "int " + hiVar + " = " + limitExpr + ";");
      em.line(indent, "while (" + loVar + " <= " + hiVar + ") {");
      em.line(indent + 1, idxField + " = " + loVar + " + ((" + hiVar + " - " + loVar + ") >>> 1);");
      String cmpVar = em.nextTemp();
      em.line(indent + 1, "int " + cmpVar + " = 0;");
      for (AnalyzedProgram.SearchKeyMatch match : rs.keyMatches()) {
        ResolvedDataItem keyItem = match.key().keyItem();
        // Compute offset of keyItem at [snapOuterIdxVars..., primaryIndex]
        String keyOff = emitSearchKeyOffsetExpr(keyItem, snapOuterIdxVars, idxField);
        String keyRead = em.emitReadAtOffset(keyItem, keyOff);
        String cmpExpr;
        if (keyItem.isNumeric()) {
          if (keyItem.isFloatingPoint()
              || em.controlFlowExprEmitter.exprContainsFloatingPoint(match.valueExpr())) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            boolean useFloat =
                keyItem.javaType() != JavaTypeKind.DOUBLE
                    && !em.controlFlowExprEmitter.exprContainsDouble(match.valueExpr());
            String lhsExpr;
            if (useFloat) {
              lhsExpr =
                  keyItem.javaType() == JavaTypeKind.BIG_DECIMAL
                      ? keyRead + ".floatValue()"
                      : (keyItem.javaType() == JavaTypeKind.FLOAT
                          ? keyRead
                          : "((float) " + keyRead + ")");
            } else {
              lhsExpr =
                  keyItem.javaType() == JavaTypeKind.BIG_DECIMAL
                      ? keyRead + ".doubleValue()"
                      : (keyItem.javaType() == JavaTypeKind.DOUBLE
                          ? keyRead
                          : "((double) " + keyRead + ")");
            }
            String rhsExpr =
                useFloat
                    ? em.controlFlowExprEmitter.emitFloatExpr(match.valueExpr())
                    : em.controlFlowExprEmitter.emitDoubleExpr(match.valueExpr());
            cmpExpr = "CblData.cmpDouble(" + lhsExpr + ", " + rhsExpr + ")";
          } else if (keyItem.javaType() == JavaTypeKind.LONG) {
            String rhsLong = em.controlFlowExprEmitter.tryEmitExactLong(match.valueExpr());
            if (rhsLong != null) {
              cmpExpr = "Long.compare(" + keyRead + ", " + rhsLong + ")";
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
              cmpExpr =
                  "BigDecimal.valueOf("
                      + keyRead
                      + ").compareTo("
                      + em.controlFlowExprEmitter.emitBigDecimalExpr(match.valueExpr())
                      + ")";
            }
          } else {
            cmpExpr =
                keyRead
                    + ".compareTo("
                    + em.controlFlowExprEmitter.emitBigDecimalExpr(match.valueExpr())
                    + ")";
          }
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          Operand rhsOp = ((OperandExpr) match.valueExpr()).operand();
          String rhsStr =
              em.controlFlowExprEmitter.emitAlphaCompareOperand(rhsOp, keyItem.length());
          cmpExpr = "CblData.cmpAlpha(" + keyRead + ", " + rhsStr + ", " + em.collationExpr() + ")";
        }
        em.line(indent + 1, "if (" + cmpVar + " == 0) {");
        em.line(
            indent + 2,
            cmpVar + " = " + (match.key().ascending() ? cmpExpr : "-(" + cmpExpr + ")") + ";");
        em.line(indent + 1, "}");
      }
      em.line(indent + 1, "if (" + cmpVar + " == 0) {");
      em.line(indent + 2, foundVar + " = true;");
      boolean term = em.emitStatements(stmt.whenClauses().getFirst().statements(), indent + 2);
      if (!term) {
        em.line(indent + 2, "break;");
      }
      em.line(indent + 1, "} else if (" + cmpVar + " < 0) {");
      em.line(indent + 2, loVar + " = " + idxField + " + 1;");
      em.line(indent + 1, "} else {");
      em.line(indent + 2, hiVar + " = " + idxField + " - 1;");
      em.line(indent + 1, "}");
      em.line(indent, "}");
    }

    if (!stmt.atEnd().isEmpty()) {
      em.line(indent, "if (!" + foundVar + ") {");
      em.emitStatements(stmt.atEnd(), indent + 1);
      em.line(indent, "}");
    }
    return false;
  }

  private String emitSearchKeyOffsetExpr(
      ResolvedDataItem keyItem, List<String> snapOuterIdxVars, String idxField) {
    List<OccursDimension> dims = keyItem.dimensions();
    List<String> zeroBased = new ArrayList<>(dims.size());
    for (int i = 0; i < dims.size(); i++) {
      zeroBased.add(
          i < snapOuterIdxVars.size() ? snapOuterIdxVars.get(i) : "(" + idxField + " - 1)");
    }
    return em.emitOffsetExprForZeroBased(keyItem, zeroBased);
  }
}
