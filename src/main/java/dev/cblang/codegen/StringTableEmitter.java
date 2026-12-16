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

  boolean emitString(StringStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
    List<String> srcExprs = new ArrayList<>();
    List<String> delimExprs = new ArrayList<>();
    for (StringStmt.SourceGroup group : stmt.sources()) {
      String delimExpr = group.delimiter() == null ? "null" : emitStringOperand(group.delimiter());
      for (Operand op : group.operands()) {
        srcExprs.add(emitStringOperand(op));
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
    if (stmt.pointer() != null) {
      em.line(indent, "if (" + ptr.writeBackGuard() + ") {");
      emitWriteLongToItem(
          stmt.pointer(), ptr.item(), "((long) " + resVar + ".pointer())", indent + 1);
      em.line(indent, "}");
    }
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
    List<UnstringGroupExtent> targetExtents = new ArrayList<>();
    List<UnstringGroupExtent> delimiterExtents = new ArrayList<>();
    // Earlier receivers may change the ODO counter or the reference modification operands.
    for (UnstringStmt.IntoTarget t : stmt.intoTargets()) {
      UnstringGroupExtent targetExtent = snapshotUnstringGroupExtent(t.target(), indent);
      targetExtents.add(targetExtent);
      lenExprs.add(emitUnstringTargetLengthExpr(t.target(), targetExtent));
      delimiterExtents.add(snapshotUnstringGroupExtent(t.delimiterIn(), indent));
    }
    ClampedPointer ptr = emitClampedPointerInit(stmt.pointer(), indent);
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
    for (int i = 0; i < stmt.intoTargets().size(); i++) {
      UnstringStmt.IntoTarget t = stmt.intoTargets().get(i);
      em.line(indent, "if (" + resVar + ".receivingCount() > " + i + ") {");
      ResolvedDataItem targetItem = em.resolve(t.target());
      String valExpr = resVar + ".values()[" + i + "]";
      if (t.target().hasRefMod()
          || targetItem.isGroup()
          || (targetItem.isString() && !targetItem.isNumericEdited())) {
        emitUnstringAlphaWriteBack(
            t.target(), targetItem, targetExtents.get(i), valExpr, indent + 1);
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
        em.moveArithEmitter.assignFromBigDecimal(
            t.target(), targetItem, parseExpr, false, null, false, indent + 1);
      }
      if (t.delimiterIn() != null) {
        ResolvedDataItem dItem = em.resolve(t.delimiterIn());
        String dVal = resVar + ".delimiters()[" + i + "]";
        emitUnstringAlphaWriteBack(
            t.delimiterIn(), dItem, delimiterExtents.get(i), dVal, indent + 1);
      }
      if (t.countIn() != null) {
        ResolvedDataItem cItem = em.resolve(t.countIn());
        emitWriteLongToItem(
            t.countIn(), cItem, "((long) " + resVar + ".counts()[" + i + "])", indent + 1);
      }
      em.line(indent, "}");
    }
    if (stmt.pointer() != null) {
      em.line(indent, "if (" + ptr.writeBackGuard() + ") {");
      emitWriteLongToItem(
          stmt.pointer(), ptr.item(), "((long) " + resVar + ".pointer())", indent + 1);
      em.line(indent, "}");
    }
    if (stmt.tallying() != null) {
      ResolvedDataItem talItem = em.resolve(stmt.tallying());
      emitIncrementItemByLong(
          stmt.tallying(), talItem, "(long) " + resVar + ".receivingCount()", indent);
    }
    return emitOverflowBranches(
        resVar + ".overflow()", stmt.onOverflow(), stmt.notOnOverflow(), indent);
  }

  private record UnstringGroupExtent(String offset, String width, String start, String length) {}

  private UnstringGroupExtent snapshotUnstringGroupExtent(IdentifierRef ref, int indent) {
    if (ref == null) {
      return null;
    }
    ResolvedDataItem item = em.resolve(ref);
    if (!em.isDynamicOdoGroup(item)) {
      return null;
    }
    String offset = em.emitOffsetExpr(item, ref.subscripts());
    if (!ref.subscripts().isEmpty()) {
      String offsetVar = em.nextTemp();
      em.line(indent, "int " + offsetVar + " = " + offset + ";");
      offset = offsetVar;
    }
    String width = em.nextTemp();
    em.line(indent, "int " + width + " = " + em.emitGroupEffectiveByteLengthExpr(item, true) + ";");
    String start = null;
    String length = null;
    if (ref.hasRefMod()) {
      start = em.nextTemp();
      em.line(
          indent, "long " + start + " = " + em.emitSubscriptLongExpr(ref.refMod().start()) + ";");
      if (ref.refMod().length() != null) {
        length = em.nextTemp();
        em.line(
            indent,
            "long " + length + " = " + em.emitSubscriptLongExpr(ref.refMod().length()) + ";");
      }
    }
    return new UnstringGroupExtent(offset, width, start, length);
  }

  private String emitUnstringTargetLengthExpr(IdentifierRef ref, UnstringGroupExtent extent) {
    ResolvedDataItem item = em.resolve(ref);
    if (ref.hasRefMod()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      IdentifierRef.RefMod rm = ref.refMod();
      String lengthExpr;
      if (rm.length() != null) {
        lengthExpr = extent == null ? em.emitSubscriptLongExpr(rm.length()) : extent.length();
      } else {
        String baseWidth =
            extent == null ? item.storageByteLength() + "L" : "((long) " + extent.width() + ")";
        String start = extent == null ? em.emitSubscriptLongExpr(rm.start()) : extent.start();
        lengthExpr = baseWidth + " - (" + start + ") + 1L";
      }
      return "Math.max(0, CblData.clampToInt(" + lengthExpr + "))";
    }
    if (extent != null) {
      return extent.width();
    }
    int itemWidth =
        item.isGroup()
            ? item.byteLength()
            : (item.isNumeric() && item.effectiveUsage() == Usage.DISPLAY
                ? item.storageByteLength()
                : item.length());
    return Integer.toString(Math.max(1, itemWidth));
  }

  private void emitUnstringAlphaWriteBack(
      IdentifierRef ref,
      ResolvedDataItem item,
      UnstringGroupExtent extent,
      String value,
      int indent) {
    if (extent != null) {
      emitAlphaWriteBack(
          ref,
          item,
          extent.offset(),
          extent.width(),
          extent.start(),
          extent.length(),
          value,
          indent);
    } else if (ref.hasRefMod()) {
      em.line(indent, em.emitWriteStmt(ref, value));
    } else {
      em.moveArithEmitter.emitMoveStringExprToTarget(
          value, item, em.emitOffsetExpr(item, ref.subscripts()), indent);
    }
  }

  private record ClampedPointer(ResolvedDataItem item, String ptrExpr, String writeBackGuard) {}

  private ClampedPointer emitClampedPointerInit(IdentifierRef ptrRef, int indent) {
    if (ptrRef == null) {
      return new ClampedPointer(null, "1", null);
    }
    ResolvedDataItem ptrItem = em.resolve(ptrRef);
    if (ptrItem.javaType() == JavaTypeKind.BIG_DECIMAL) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String rawVar = em.nextTemp();
      String inRangeVar = em.nextTemp();
      em.line(indent, "BigDecimal " + rawVar + " = " + em.emitRead(ptrRef) + ";");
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
      return new ClampedPointer(ptrItem, ptrExpr, inRangeVar);
    }
    String rawVar = em.nextTemp();
    String clampedVar = em.nextTemp();
    em.line(
        indent,
        "long " + rawVar + " = " + em.moveArithEmitter.emitIntegerOperandAsLong(ptrRef) + ";");
    em.line(
        indent,
        "int "
            + clampedVar
            + " = Math.clamp("
            + rawVar
            + ", Integer.MIN_VALUE, Integer.MAX_VALUE);");
    return new ClampedPointer(ptrItem, clampedVar, rawVar + " == " + clampedVar);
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

  private void emitWriteLongToItem(
      IdentifierRef ref, ResolvedDataItem item, String longExpr, int indent) {
    if (item.javaType() == JavaTypeKind.LONG) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (item.isComp5()) {
        em.line(
            indent,
            em.emitWriteStmt(
                ref,
                "CblData.fixComp5Long("
                    + longExpr
                    + ", "
                    + item.comp5ByteWidth()
                    + ", "
                    + item.signed()
                    + ")"));
      } else if (item.scalingPositions() > 0) {
        em.line(
            indent,
            em.emitWriteStmt(
                ref,
                "CblData.fixScaledLong("
                    + longExpr
                    + ", "
                    + item.storageDigits()
                    + ", "
                    + item.scalingPositions()
                    + ", "
                    + item.signed()
                    + ")"));
      } else {
        long mod = CodegenHelpers.pow10Long(item.integerDigits());
        em.line(
            indent,
            em.emitWriteStmt(
                ref, "CblData.fixLong(" + longExpr + ", " + mod + "L, " + item.signed() + ")"));
      }
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.moveArithEmitter.assignFromBigDecimal(
          ref, item, "BigDecimal.valueOf(" + longExpr + ")", false, null, false, indent);
    }
  }

  private void emitIncrementItemByLong(
      IdentifierRef ref, ResolvedDataItem item, String deltaLongExpr, int indent) {
    switch (item.javaType()) {
      case LONG ->
          emitWriteLongToItem(
              ref, item, "(" + em.emitRead(ref) + " + (" + deltaLongExpr + "))", indent);
      case INT ->
          em.line(
              indent,
              em.emitWriteStmt(ref, "(" + em.emitRead(ref) + " + (int) (" + deltaLongExpr + "))"));
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        em.moveArithEmitter.assignFromBigDecimal(
            ref,
            item,
            em.emitRead(ref) + ".add(BigDecimal.valueOf(" + deltaLongExpr + "))",
            false,
            null,
            false,
            indent);
      }
      case FLOAT ->
          em.moveArithEmitter.assignFromFloat(
              ref,
              item,
              "(" + em.emitRead(ref) + " + (float) (" + deltaLongExpr + "))",
              false,
              null,
              false,
              indent);
      case DOUBLE ->
          em.moveArithEmitter.assignFromDouble(
              ref,
              item,
              "(" + em.emitRead(ref) + " + (double) (" + deltaLongExpr + "))",
              false,
              null,
              false,
              indent);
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
    if (targetItem.isBufferBacked() && !targetRef.subscripts().isEmpty()) {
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
      widthExpr = em.emitGroupEffectiveByteLengthExpr(targetItem, mutating);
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
                + targetItem.javaFieldName()
                + ", "
                + rmStartVar
                + lenArg
                + ")";
      } else {
        readExpr =
            "CblStringOps.refModGet("
                + targetItem.recordBuffer().javaFieldName()
                + ", "
                + offExpr
                + ", "
                + widthExpr
                + ", "
                + rmStartVar
                + lenArg
                + ")";
      }
    } else if (dynamicGroup) {
      readExpr =
          em.emitBufferAlphaReadExpr(targetItem.recordBuffer().javaFieldName(), offExpr, widthExpr);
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

    if (hasTallies) {
      record FlatTally(IdentifierRef counter, ResolvedDataItem item, InspectStmt.TallyRule rule) {}
      List<FlatTally> flatTallies = new ArrayList<>();
      for (InspectStmt.TallyClause clause : stmt.tallies()) {
        ResolvedDataItem cntItem = em.resolve(clause.counter());
        for (InspectStmt.TallyRule rule : clause.rules()) {
          flatTallies.add(new FlatTally(clause.counter(), cntItem, rule));
        }
      }
      if (flatTallies.size() == 1) {
        FlatTally ft = flatTallies.getFirst();
        InspectStmt.TallyRule rule = ft.rule();
        String modeConst = tallyModeConst(rule.mode());
        String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
        String beforeExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE);
        String afterExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER);
        String tallyCall =
            "CblStringOps.inspectTally("
                + sVar
                + ", "
                + modeConst
                + ", "
                + patExpr
                + ", "
                + beforeExpr
                + ", "
                + afterExpr
                + ")";
        emitIncrementItemByLong(ft.counter(), ft.item(), tallyCall, indent);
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
        String countsVar = em.nextTemp();
        em.line(
            indent,
            "long[] "
                + countsVar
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
        for (int i = 0; i < flatTallies.size(); i++) {
          FlatTally ft = flatTallies.get(i);
          emitIncrementItemByLong(ft.counter(), ft.item(), countsVar + "[" + i + "]", indent);
        }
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
      emitAlphaWriteBack(
          targetRef, targetItem, offExpr, widthExpr, rmStartVar, rmLenVar, sVar, indent);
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
      emitAlphaWriteBack(
          targetRef, targetItem, offExpr, widthExpr, rmStartVar, rmLenVar, sVar, indent);
    }
  }

  private void emitAlphaWriteBack(
      IdentifierRef targetRef,
      ResolvedDataItem targetItem,
      String offExpr,
      String widthExpr,
      String rmStartVar,
      String rmLenVar,
      String sVar,
      int indent) {
    if (targetRef.hasRefMod()) {
      String lenArg = rmLenVar != null ? ", " + rmLenVar : "";
      if (!targetItem.isBufferBacked()) {
        em.line(
            indent,
            targetItem.javaFieldName()
                + " = CblStringOps.refModSet("
                + targetItem.javaFieldName()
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
                + targetItem.recordBuffer().javaFieldName()
                + ", "
                + offExpr
                + ", "
                + widthExpr
                + ", "
                + rmStartVar
                + lenArg
                + ", "
                + sVar
                + ");");
      }
    } else if (widthExpr != null) {
      em.line(
          indent,
          em.emitBufferAlphaWriteStmt(
              targetItem.recordBuffer().javaFieldName(), offExpr, widthExpr, sVar));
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

    String idxField = rs.primaryIndex().javaFieldName();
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
            idxField = vIdx.javaFieldName();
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
        em.line(indent + 1, varyingIndex.javaFieldName() + "++;");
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
          cmpExpr = "CblData.cmpAlpha(" + keyRead + ", " + rhsStr + ")";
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
    int base = keyItem.byteOffset();
    StringBuilder sb = new StringBuilder();
    sb.append(base);
    for (int i = 0; i < dims.size(); i++) {
      OccursDimension dim = dims.get(i);
      String zeroBased =
          i < snapOuterIdxVars.size() ? snapOuterIdxVars.get(i) : "(" + idxField + " - 1)";
      if (dim.elementStride() == 1) {
        sb.append(" + ").append(zeroBased);
      } else {
        sb.append(" + ").append(zeroBased).append(" * ").append(dim.elementStride());
      }
    }
    return sb.toString();
  }
}
