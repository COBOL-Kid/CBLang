package dev.cblang.codegen;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DisplayTarget;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.runtime.data.CblData;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

final class MoveArithmeticEmitter {
  private final JavaCodeGenerator.Emitter em;

  MoveArithmeticEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  void emitDisplay(DisplayStmt stmt, int indent) {
    List<Operand> operands = stmt.operands();
    if (stmt.target() == DisplayTarget.ENVIRONMENT_NAME) {
      StringBuilder expr = new StringBuilder();
      for (int i = 0; i < operands.size(); i++) {
        if (i > 0) {
          expr.append(" + ");
        }
        expr.append(emitDisplayOperand(operands.get(i)));
      }
      em.line(
          indent,
          "_cblCtx.console().setEnvironmentName("
              + (expr.isEmpty() ? "\"\"" : expr.toString())
              + ");");
      return;
    }
    boolean isErr = stmt.target() == DisplayTarget.SYSERR;
    if (operands.isEmpty()) {
      if (!stmt.noAdvancing()) {
        em.line(
            indent, isErr ? "_cblCtx.console().printlnErr();" : "_cblCtx.console().printlnOut();");
      }
      return;
    }
    String printCall =
        "_cblCtx.console()."
            + (isErr
                ? (stmt.noAdvancing() ? "printErr" : "printlnErr")
                : (stmt.noAdvancing() ? "printOut" : "printlnOut"));
    if (operands.size() > JavaCodeGenerator.DISPLAY_STRING_BUILDER_THRESHOLD) {
      String sb = em.nextTemp();
      em.line(indent, "StringBuilder " + sb + " = new StringBuilder();");
      for (Operand op : operands) {
        em.line(indent, sb + ".append(" + emitDisplayOperand(op) + ");");
      }
      em.line(indent, printCall + "(" + sb + ".toString());");
      return;
    }
    StringBuilder expr = new StringBuilder();
    for (int i = 0; i < operands.size(); i++) {
      if (i > 0) {
        expr.append(" + ");
      }
      expr.append(emitDisplayOperand(operands.get(i)));
    }
    em.line(indent, printCall + "(" + expr + ");");
  }

  // Always emits an expression of static Java type String so adjacent operands concatenate, never
  // add.
  String emitDisplayOperand(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = em.resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          yield "String.valueOf(" + em.indexFieldExpr(idx) + ")";
        }
        ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
        String readExpr = em.emitRead(ref);
        if (ref.hasRefMod()) {
          yield readExpr;
        }
        yield switch (item.javaType()) {
          case STRING -> readExpr;
          case INT -> "String.valueOf(" + readExpr + ")";
          case LONG -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield "CblData.fmtLong(" + readExpr + ", " + item.integerDigits() + ")";
          }
          case BIG_DECIMAL -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield "CblData.fmtDec("
                + readExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.fractionalDigits()
                + ")";
          }
          case FLOAT, DOUBLE, OBJECT_REF -> "String.valueOf(" + readExpr + ")";
        };
      }
      case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
      case NumericLiteral num ->
          CodegenHelpers.escapeJavaString(CodegenHelpers.formatDisplayNumericLiteral(num.raw()));
      case FigurativeLiteral fig -> em.emitFigurativeSingleChar(fig);
      case FunctionCall fn -> em.controlFlowExprEmitter.emitDisplayFunctionCall(fn);
    };
  }

  void emitMove(MoveStmt stmt, int indent) {
    if (stmt.targets().isEmpty()) {
      throw new IllegalArgumentException("MOVE requires at least one target");
    }
    if (stmt.corresponding()) {
      IdentifierRef srcRef = (IdentifierRef) stmt.source();
      ResolvedDataItem srcGroup = em.resolve(srcRef);
      String srcBaseVar = null;
      if (srcGroup.isBufferBacked() && !srcRef.subscripts().isEmpty()) {
        srcBaseVar = em.nextTemp();
        em.line(
            indent,
            "int " + srcBaseVar + " = " + em.emitOffsetExpr(srcGroup, srcRef.subscripts()) + ";");
      }
      List<AnalyzedProgram.CorrespondingPair> pairs = em.program.correspondingPairs(stmt);
      int groupStart = 0;
      while (groupStart < pairs.size()) {
        IdentifierRef dstRef =
            pairs.get(groupStart).targetRef() != null
                ? pairs.get(groupStart).targetRef()
                : stmt.targets().getFirst();
        int groupEnd = groupStart + 1;
        while (groupEnd < pairs.size()) {
          IdentifierRef nextRef =
              pairs.get(groupEnd).targetRef() != null
                  ? pairs.get(groupEnd).targetRef()
                  : stmt.targets().getFirst();
          if (nextRef != dstRef) {
            break;
          }
          groupEnd++;
        }
        // Pairs are grouped in receiver order. Earlier transfers can change later subscripts,
        // while variably located offsets within a receiver transfer are snapshotted at entry.
        ResolvedDataItem dstGroup = em.resolve(dstRef);
        String dstBaseVar = null;
        if (dstGroup.isBufferBacked() && !dstRef.subscripts().isEmpty()) {
          dstBaseVar = em.nextTemp();
          em.line(
              indent,
              "int " + dstBaseVar + " = " + em.emitOffsetExpr(dstGroup, dstRef.subscripts()) + ";");
        }
        CorrespondingOffsets offsets =
            snapshotCorrespondingOffsets(
                pairs,
                groupStart,
                groupEnd,
                srcRef,
                srcGroup,
                srcBaseVar,
                dstRef,
                dstGroup,
                dstBaseVar,
                indent);
        for (int idx = 0; idx < groupEnd - groupStart; idx++) {
          AnalyzedProgram.CorrespondingPair pair = pairs.get(groupStart + idx);
          String srcOff = offsets.srcOffs()[idx];
          String dstOff = offsets.dstOffs()[idx];
          ResolvedDataItem src = pair.source();
          ResolvedDataItem dst = pair.target();
          if (src.isGroup() || dst.isGroup()) {
            String srcStr;
            boolean rawBytes = false;
            if (src.isGroup() || src.isString()) {
              srcStr = em.emitReadAtOffset(src, srcOff);
            } else if (src.isBufferBacked()) {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
              srcStr =
                  "CblCodec.getAlpha("
                      + em.bufExpr(src)
                      + ", "
                      + srcOff
                      + ", "
                      + src.byteLength()
                      + ", "
                      + em.encodingExpr()
                      + ")";
            } else {
              srcStr = emitPlainNumericRawAlpha(src, em.emitReadAtOffset(src, srcOff));
              rawBytes = isRawBinaryPlainNumeric(src);
            }
            emitMoveGroupAlphaToTargetAtOffset(srcStr, dst, dstOff, rawBytes, indent);
          } else {
            emitMoveFromItem(src, em.emitReadAtOffset(src, srcOff), false, dst, dstOff, indent);
          }
        }
        groupStart = groupEnd;
      }
      return;
    }

    List<IdentifierRef> targetRefs = stmt.targets();
    List<ResolvedDataItem> targets = new ArrayList<>(targetRefs.size());
    boolean anyGroupTarget = false;
    boolean anyNonGroupTarget = false;
    for (IdentifierRef ref : targetRefs) {
      ResolvedDataItem t = em.resolve(ref);
      targets.add(t);
      if (t.isGroup() && !ref.hasRefMod()) {
        anyGroupTarget = true;
      } else {
        anyNonGroupTarget = true;
      }
    }
    Operand source = stmt.source();
    if (source instanceof FunctionCall fn) {
      boolean fnNumeric = em.controlFlowExprEmitter.isFunctionNumeric(fn);
      String fnExpr =
          fnNumeric
              ? em.controlFlowExprEmitter.emitNumericFunctionAsBigDecimal(fn)
              : em.controlFlowExprEmitter.emitAlphaFunctionCall(fn);
      if (targets.size() > 1) {
        if (fnNumeric) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        String tmp = em.nextTemp();
        em.line(indent, (fnNumeric ? "BigDecimal " : "String ") + tmp + " = " + fnExpr + ";");
        fnExpr = tmp;
      }
      for (int i = 0; i < targets.size(); i++) {
        ResolvedDataItem dst = targets.get(i);
        IdentifierRef dstRef = targetRefs.get(i);
        if (dstRef.hasRefMod()) {
          String strVal = fnNumeric ? fnExpr + ".abs().toPlainString()" : fnExpr;
          em.line(indent, em.emitWriteStmt(dstRef, strVal));
        } else if (fnNumeric) {
          if (dst.isNumeric() || dst.isNumericEdited()) {
            assignFromBigDecimal(dstRef, dst, fnExpr, false, null, false, indent);
          } else {
            String dstOff = em.emitOffsetExpr(dst, dstRef.subscripts());
            emitMoveStringExprToTarget(fnExpr + ".abs().toPlainString()", dst, dstOff, indent);
          }
        } else {
          String dstOff = em.emitOffsetExpr(dst, dstRef.subscripts());
          emitMoveStringExprToTarget(fnExpr, dst, dstOff, indent);
        }
      }
      return;
    }
    if (source instanceof IdentifierRef srcRef) {
      ResolvedDataItem src = em.resolve(srcRef);
      boolean srcRefMod = srcRef.hasRefMod();
      boolean needNativeSrc =
          srcRefMod
              || src.isGroup()
              || anyNonGroupTarget
              || !src.isBufferBacked()
              || src.isString();
      String srcNativeExpr = null;
      if (needNativeSrc) {
        srcNativeExpr = em.emitRead(srcRef);
        if (targets.size() > 1) {
          String tmp = em.nextTemp();
          String typeName = srcRefMod ? "String" : em.javaTypeName(src.javaType());
          em.line(indent, typeName + " " + tmp + " = " + srcNativeExpr + ";");
          srcNativeExpr = tmp;
        }
      }
      boolean needRawAlphaSrc =
          !srcRefMod && !src.isGroup() && anyGroupTarget && src.isBufferBacked() && !src.isString();
      String srcRawAlphaExpr = null;
      if (needRawAlphaSrc) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        String rawExpr =
            "CblCodec.getAlpha("
                + em.bufExpr(src)
                + ", "
                + em.emitOffsetExpr(src, srcRef.subscripts())
                + ", "
                + src.byteLength()
                + ", "
                + em.encodingExpr()
                + ")";
        if (targets.size() > 1) {
          String tmp = em.nextTemp();
          em.line(indent, "String " + tmp + " = " + rawExpr + ";");
          srcRawAlphaExpr = tmp;
        } else {
          srcRawAlphaExpr = rawExpr;
        }
      }
      for (int i = 0; i < targets.size(); i++) {
        ResolvedDataItem dst = targets.get(i);
        IdentifierRef dstRef = targetRefs.get(i);
        if (dstRef.hasRefMod()) {
          String srcStr =
              (srcRefMod || src.isGroup() || src.isString())
                  ? srcNativeExpr
                  : emitNumericItemAsAlpha(src, srcNativeExpr);
          em.line(indent, em.emitWriteStmt(dstRef, srcStr));
          continue;
        }
        boolean isGroupTransfer = !srcRefMod && (src.isGroup() || dst.isGroup());
        if (isGroupTransfer) {
          String srcStr;
          boolean rawBytes = false;
          if (src.isGroup() || src.isString()) {
            srcStr = srcNativeExpr;
          } else if (srcRawAlphaExpr != null) {
            srcStr = srcRawAlphaExpr;
          } else {
            srcStr = emitPlainNumericRawAlpha(src, srcNativeExpr);
            rawBytes = isRawBinaryPlainNumeric(src);
          }
          emitMoveGroupAlphaToTarget(srcStr, dstRef, dst, rawBytes, indent);
        } else {
          String dstOff = em.emitOffsetExpr(dst, dstRef.subscripts());
          emitMoveFromItem(src, srcNativeExpr, srcRefMod, dst, dstOff, indent);
        }
      }
    } else {
      Literal lit = (Literal) source;
      for (int i = 0; i < targets.size(); i++) {
        ResolvedDataItem target = targets.get(i);
        IdentifierRef dstRef = targetRefs.get(i);
        if (dstRef.hasRefMod()) {
          String strExpr =
              switch (lit) {
                case StringLiteral s -> CodegenHelpers.escapeJavaString(s.value());
                case NumericLiteral n ->
                    CodegenHelpers.escapeJavaString(CodegenHelpers.stripLeadingSign(n.raw()));
                case FigurativeLiteral f ->
                    f.kind() == FigurativeKind.SPACE
                        ? "\"\""
                        : em.emitFigurativeForWidth(f, target.storageByteLength());
              };
          em.line(indent, em.emitWriteStmt(dstRef, strExpr));
        } else {
          String dstOff = em.emitOffsetExpr(target, dstRef.subscripts());
          emitMoveFromLiteral(lit, target, dstOff, indent);
        }
      }
    }
  }

  private static boolean isRawBinaryPlainNumeric(ResolvedDataItem item) {
    return switch (item.effectiveUsage()) {
      case COMP_3, PACKED_DECIMAL, COMP, COMP_4, COMP_5, BINARY, COMP_1, COMP_2 -> true;
      default -> false;
    };
  }

  String emitPlainNumericRawAlpha(ResolvedDataItem src, String srcNativeExpr) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
    int pScale = src.scalingPositions();
    return switch (src.effectiveUsage()) {
      case DISPLAY -> {
        if (src.javaType() == JavaTypeKind.LONG) {
          String val =
              pScale > 0
                  ? "((" + srcNativeExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                  : srcNativeExpr;
          yield "CblCodec.zonedLongToAlpha("
              + src.storageDigits()
              + ", "
              + src.signMode()
              + ", "
              + val
              + ")";
        }
        String val = em.toUnscaledStorageDecExpr(src, srcNativeExpr);
        int intD = pScale != 0 ? src.storageDigits() : src.integerDigits();
        int fracD = pScale != 0 ? 0 : src.fractionalDigits();
        yield "CblCodec.zonedDecToAlpha("
            + intD
            + ", "
            + fracD
            + ", "
            + src.signMode()
            + ", "
            + val
            + ")";
      }
      case COMP_3, PACKED_DECIMAL -> {
        if (src.javaType() == JavaTypeKind.LONG) {
          String val =
              pScale > 0
                  ? "((" + srcNativeExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                  : srcNativeExpr;
          yield "CblCodec.comp3LongToAlpha("
              + src.storageDigits()
              + ", "
              + src.signed()
              + ", "
              + val
              + ")";
        }
        String val = em.toUnscaledStorageDecExpr(src, srcNativeExpr);
        int intD = pScale != 0 ? src.storageDigits() : src.integerDigits();
        int fracD = pScale != 0 ? 0 : src.fractionalDigits();
        yield "CblCodec.comp3DecToAlpha("
            + intD
            + ", "
            + fracD
            + ", "
            + src.signed()
            + ", "
            + val
            + ")";
      }
      case COMP, COMP_4, COMP_5, BINARY -> {
        if (src.javaType() == JavaTypeKind.LONG) {
          String val =
              pScale > 0
                  ? "((" + srcNativeExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                  : srcNativeExpr;
          yield "CblCodec.binLongToAlpha(" + src.storageByteLength() + ", " + val + ")";
        }
        String val = em.toUnscaledStorageDecExpr(src, srcNativeExpr);
        int fracD = pScale != 0 ? 0 : src.fractionalDigits();
        yield "CblCodec.binDecToAlpha(" + src.storageByteLength() + ", " + fracD + ", " + val + ")";
      }
      case COMP_1 -> "CblCodec.comp1ToAlpha(" + srcNativeExpr + ")";
      case COMP_2 -> "CblCodec.comp2ToAlpha(" + srcNativeExpr + ")";
      default -> emitNumericItemAsAlpha(src, srcNativeExpr);
    };
  }

  String emitNumericItemAsAlpha(ResolvedDataItem src, String srcNativeExpr) {
    return switch (src.javaType()) {
      case STRING -> srcNativeExpr;
      case INT -> "String.valueOf(" + srcNativeExpr + ")";
      case LONG -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.intToAlpha("
            + srcNativeExpr
            + ", "
            + src.integerDigits()
            + ", "
            + src.integerDigits()
            + ")";
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        yield "CblData.decIntToAlpha("
            + srcNativeExpr
            + ", "
            + src.integerDigits()
            + ", "
            + src.integerDigits()
            + ")";
      }
      case FLOAT, DOUBLE, OBJECT_REF -> "String.valueOf(" + srcNativeExpr + ")";
    };
  }

  void emitMoveStringExprToTarget(String strExpr, ResolvedDataItem dst, String dstOff, int indent) {
    if (dst.isAlphanumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst,
              dstOff,
              "CblEdit.formatAlphanumericEdited("
                  + strExpr
                  + ", "
                  + CodegenHelpers.escapeJavaString(dst.effectiveEditMask())
                  + ")"));
    } else if (dst.isJustifiedRight()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst, dstOff, "CblData.fixAlphaRight(" + strExpr + ", " + dst.length() + ")"));
    } else if (dst.isBufferBacked()) {
      em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, strExpr));
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst, dstOff, "CblData.fixAlpha(" + strExpr + ", " + dst.length() + ")"));
    }
  }

  void emitMoveFromItem(
      ResolvedDataItem src, String srcExpr, ResolvedDataItem dst, String dstOff, int indent) {
    emitMoveFromItem(src, srcExpr, false, dst, dstOff, indent);
  }

  void emitMoveFromItem(
      ResolvedDataItem src,
      String srcExpr,
      boolean srcRefMod,
      ResolvedDataItem dst,
      String dstOff,
      int indent) {
    // De-editing: NUMERIC_EDITED source -> NUMERIC or NUMERIC_EDITED target
    if (!srcRefMod && src.isNumericEdited() && (dst.isNumeric() || dst.isNumericEdited())) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      String deeditExpr =
          "CblEdit.deeditNumeric("
              + srcExpr
              + ", "
              + CodegenHelpers.escapeJavaString(src.effectiveEditMask())
              + ")";
      if (dst.isNumericEdited()) {
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                dst,
                dstOff,
                "CblEdit.formatNumericEdited("
                    + deeditExpr
                    + ", "
                    + CodegenHelpers.escapeJavaString(dst.effectiveEditMask())
                    + ", "
                    + dst.isBlankWhenZero()
                    + ")"));
      } else {
        String fit = fitFromBigDecimal(dst, deeditExpr, false, false);
        em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fit));
      }
      return;
    }

    // Formatting: numeric source -> NUMERIC_EDITED target
    if (dst.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      String maskLit = CodegenHelpers.escapeJavaString(dst.effectiveEditMask());
      String formatted =
          switch (src.javaType()) {
            case LONG ->
                "CblEdit.formatNumericEdited("
                    + srcExpr
                    + ", "
                    + maskLit
                    + ", "
                    + dst.isBlankWhenZero()
                    + ")";
            case BIG_DECIMAL ->
                "CblEdit.formatNumericEdited("
                    + srcExpr
                    + ", "
                    + maskLit
                    + ", "
                    + dst.isBlankWhenZero()
                    + ")";
            case FLOAT -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              yield "CblEdit.formatNumericEdited(CblData.floatToDec("
                  + srcExpr
                  + "), "
                  + maskLit
                  + ", "
                  + dst.isBlankWhenZero()
                  + ")";
            }
            case DOUBLE -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              yield "CblEdit.formatNumericEdited(CblData.doubleToDec("
                  + srcExpr
                  + "), "
                  + maskLit
                  + ", "
                  + dst.isBlankWhenZero()
                  + ")";
            }
            case STRING, INT, OBJECT_REF ->
                throw new IllegalArgumentException(
                    "Cannot MOVE non-numeric item to numeric-edited target: " + dst.cobolName());
          };
      em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, formatted));
      return;
    }

    // Formatting: any compatible source -> ALPHANUMERIC_EDITED target
    if (dst.isAlphanumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      String rawStr =
          (srcRefMod || src.isString()) ? srcExpr : emitNumericItemAsAlpha(src, srcExpr);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst,
              dstOff,
              "CblEdit.formatAlphanumericEdited("
                  + rawStr
                  + ", "
                  + CodegenHelpers.escapeJavaString(dst.effectiveEditMask())
                  + ")"));
      return;
    }

    if (dst.isComp5()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      String fitted;
      if (src.javaType() == JavaTypeKind.LONG && dst.javaType() == JavaTypeKind.LONG) {
        fitted =
            "CblData.fixComp5Long("
                + srcExpr
                + ", "
                + dst.comp5ByteWidth()
                + ", "
                + dst.signed()
                + ")";
      } else {
        String decimal =
            switch (src.javaType()) {
              case LONG -> {
                em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
                yield "BigDecimal.valueOf(" + srcExpr + ")";
              }
              case BIG_DECIMAL -> srcExpr;
              case FLOAT -> "CblData.floatToDec(" + srcExpr + ")";
              case DOUBLE -> "CblData.doubleToDec(" + srcExpr + ")";
              case STRING, INT, OBJECT_REF ->
                  throw new IllegalArgumentException(
                      "Cannot MOVE string/index/object item to COMP-5 target: " + dst.cobolName());
            };
        fitted = fitFromBigDecimal(dst, decimal, false, false);
      }
      em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fitted));
      return;
    }

    switch (dst.javaType()) {
      case STRING -> {
        if (srcRefMod) {
          emitMoveStringExprToTarget(srcExpr, dst, dstOff, indent);
          return;
        }
        switch (src.javaType()) {
          case STRING -> {
            if (dst.isJustifiedRight()) {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst, dstOff, "CblData.fixAlphaRight(" + srcExpr + ", " + dst.length() + ")"));
            } else if (dst.isBufferBacked()
                || (!em.isDynamicOdoGroup(src) && src.length() == dst.length())) {
              em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst, dstOff, "CblData.fixAlpha(" + srcExpr + ", " + dst.length() + ")"));
            }
          }
          case LONG -> {
            if (dst.isAlphabetic()) {
              throw new IllegalArgumentException(
                  "Cannot MOVE numeric item to PIC A: " + dst.cobolName());
            }
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String alpha =
                "CblData.intToAlpha("
                    + srcExpr
                    + ", "
                    + src.integerDigits()
                    + ", "
                    + (dst.isJustifiedRight() ? src.integerDigits() : dst.length())
                    + ")";
            if (dst.isJustifiedRight()) {
              alpha = "CblData.fixAlphaRight(" + alpha + ", " + dst.length() + ")";
            }
            em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, alpha));
          }
          case BIG_DECIMAL -> {
            if (dst.isAlphabetic() || src.fractionalDigits() != 0) {
              throw new IllegalArgumentException(
                  "Cannot MOVE fractional/incompatible item to " + dst.cobolName());
            }
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            String alpha =
                "CblData.decIntToAlpha("
                    + srcExpr
                    + ", "
                    + src.integerDigits()
                    + ", "
                    + (dst.isJustifiedRight() ? src.integerDigits() : dst.length())
                    + ")";
            if (dst.isJustifiedRight()) {
              alpha = "CblData.fixAlphaRight(" + alpha + ", " + dst.length() + ")";
            }
            em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, alpha));
          }
          case FLOAT, DOUBLE, INT, OBJECT_REF ->
              throw new IllegalArgumentException(
                  "Cannot MOVE floating-point/index/object item to string target: "
                      + dst.cobolName());
        }
      }
      case LONG -> {
        if (dst.scalingPositions() > 0) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          String expr =
              switch (src.javaType()) {
                case LONG ->
                    "CblData.fixScaledLong("
                        + srcExpr
                        + ", "
                        + dst.storageDigits()
                        + ", "
                        + dst.scalingPositions()
                        + ", "
                        + dst.signed()
                        + ")";
                case BIG_DECIMAL ->
                    "CblData.fixScaledDec("
                        + srcExpr
                        + ", "
                        + dst.storageDigits()
                        + ", "
                        + dst.scalingPositions()
                        + ", "
                        + dst.signed()
                        + ", false).longValue()";
                case FLOAT ->
                    "CblData.fixScaledDec(CblData.floatToDec("
                        + srcExpr
                        + "), "
                        + dst.storageDigits()
                        + ", "
                        + dst.scalingPositions()
                        + ", "
                        + dst.signed()
                        + ", false).longValue()";
                case DOUBLE ->
                    "CblData.fixScaledDec(CblData.doubleToDec("
                        + srcExpr
                        + "), "
                        + dst.storageDigits()
                        + ", "
                        + dst.scalingPositions()
                        + ", "
                        + dst.signed()
                        + ", false).longValue()";
                case STRING, INT, OBJECT_REF ->
                    throw new IllegalArgumentException(
                        "Cannot MOVE string/index/object item to LONG target: " + dst.cobolName());
              };
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, expr));
          return;
        }
        long mod = CodegenHelpers.pow10Long(dst.integerDigits());
        switch (src.javaType()) {
          case LONG -> {
            if (!mayExceedDeclaredPic(src)
                && src.integerDigits() <= dst.integerDigits()
                && (!src.signed() || dst.signed())) {
              em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.fixLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
            }
          }
          case BIG_DECIMAL -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    "CblData.decToLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
          }
          case FLOAT -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    "CblData.decToLong(CblData.floatToDec("
                        + srcExpr
                        + "), "
                        + mod
                        + "L, "
                        + dst.signed()
                        + ")"));
          }
          case DOUBLE -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    "CblData.decToLong(CblData.doubleToDec("
                        + srcExpr
                        + "), "
                        + mod
                        + "L, "
                        + dst.signed()
                        + ")"));
          }
          case STRING, INT, OBJECT_REF ->
              throw new IllegalArgumentException(
                  "Cannot MOVE string/index/object item to LONG target: " + dst.cobolName());
        }
      }
      case BIG_DECIMAL -> {
        if (dst.scalingPositions() != 0) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          String bdSrc =
              switch (src.javaType()) {
                case LONG -> "BigDecimal.valueOf(" + srcExpr + ")";
                case BIG_DECIMAL -> srcExpr;
                case FLOAT -> "CblData.floatToDec(" + srcExpr + ")";
                case DOUBLE -> "CblData.doubleToDec(" + srcExpr + ")";
                case STRING, INT, OBJECT_REF ->
                    throw new IllegalArgumentException(
                        "Cannot MOVE string/index/object item to BIG_DECIMAL target: "
                            + dst.cobolName());
              };
          em.line(
              indent,
              em.emitWriteStmtAtOffset(
                  dst,
                  dstOff,
                  "CblData.fixScaledDec("
                      + bdSrc
                      + ", "
                      + dst.storageDigits()
                      + ", "
                      + dst.scalingPositions()
                      + ", "
                      + dst.signed()
                      + ", false)"));
          return;
        }
        switch (src.javaType()) {
          case LONG -> {
            em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
            if (!mayExceedDeclaredPic(src)
                && src.integerDigits() <= dst.integerDigits()
                && dst.fractionalDigits() == 0
                && (!src.signed() || dst.signed())) {
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(dst, dstOff, "BigDecimal.valueOf(" + srcExpr + ")"));
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.fixDec(BigDecimal.valueOf("
                          + srcExpr
                          + "), "
                          + dst.integerDigits()
                          + ", "
                          + dst.fractionalDigits()
                          + ", "
                          + dst.signed()
                          + ")"));
            }
          }
          case BIG_DECIMAL -> {
            if (!mayExceedDeclaredPic(src)
                && src.integerDigits() <= dst.integerDigits()
                && src.fractionalDigits() == dst.fractionalDigits()
                && (!src.signed() || dst.signed())) {
              em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.fixDec("
                          + srcExpr
                          + ", "
                          + dst.integerDigits()
                          + ", "
                          + dst.fractionalDigits()
                          + ", "
                          + dst.signed()
                          + ")"));
            }
          }
          case FLOAT -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    "CblData.fixDec(CblData.floatToDec("
                        + srcExpr
                        + "), "
                        + dst.integerDigits()
                        + ", "
                        + dst.fractionalDigits()
                        + ", "
                        + dst.signed()
                        + ")"));
          }
          case DOUBLE -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    "CblData.fixDec(CblData.doubleToDec("
                        + srcExpr
                        + "), "
                        + dst.integerDigits()
                        + ", "
                        + dst.fractionalDigits()
                        + ", "
                        + dst.signed()
                        + ")"));
          }
          case STRING, INT ->
              throw new IllegalArgumentException(
                  "Cannot MOVE string/index item to BIG_DECIMAL target: " + dst.cobolName());
        }
      }
      case FLOAT -> {
        switch (src.javaType()) {
          case LONG, FLOAT -> em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr));
          case BIG_DECIMAL ->
              em.line(
                  indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".floatValue() + 0.0f"));
          case DOUBLE ->
              em.line(
                  indent, em.emitWriteStmtAtOffset(dst, dstOff, "(float) " + srcExpr + " + 0.0f"));
          case STRING, INT ->
              throw new IllegalArgumentException(
                  "Cannot MOVE string/index item to FLOAT target: " + dst.cobolName());
        }
      }
      case DOUBLE -> {
        switch (src.javaType()) {
          case LONG, FLOAT, DOUBLE ->
              em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr));
          case BIG_DECIMAL ->
              em.line(
                  indent, em.emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".doubleValue() + 0.0d"));
          case STRING, INT ->
              throw new IllegalArgumentException(
                  "Cannot MOVE string/index item to DOUBLE target: " + dst.cobolName());
        }
      }
      case INT ->
          throw new IllegalArgumentException(
              "Cannot MOVE to USAGE INDEX target: " + dst.cobolName());
    }
  }

  private static boolean mayExceedDeclaredPic(ResolvedDataItem item) {
    if (item.isComp5()) {
      return true;
    }
    // Buffer-backed binary items can hold arbitrary 2/4/8-byte values via REDEFINES, group MOVE,
    // or file I/O that exceed their declared decimal PIC width.
    if (!item.isBufferBacked()) {
      return false;
    }
    return switch (item.effectiveUsage()) {
      case COMP, COMP_4, BINARY -> true;
      default -> false;
    };
  }

  private void emitMoveFromLiteral(Literal lit, ResolvedDataItem dst, String dstOff, int indent) {
    if (dst.isNumericEdited()) {
      String maskLit = CodegenHelpers.escapeJavaString(dst.effectiveEditMask());
      if (JavaCodeGenerator.Emitter.isZeroFigurative(lit)) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                dst,
                dstOff,
                "CblEdit.formatNumericEdited(0L, " + maskLit + ", " + dst.isBlankWhenZero() + ")"));
        return;
      }
      if (lit instanceof NumericLiteral num) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                dst,
                dstOff,
                "CblEdit.formatNumericEdited(new BigDecimal("
                    + CodegenHelpers.escapeJavaString(num.value().toPlainString())
                    + "), "
                    + maskLit
                    + ", "
                    + dst.isBlankWhenZero()
                    + ")"));
        return;
      }
    }
    if (dst.isAlphanumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      String rawStr =
          switch (lit) {
            case StringLiteral s -> CodegenHelpers.escapeJavaString(s.value());
            case FigurativeLiteral f -> em.emitFigurativeForWidth(f, dst.length());
            case NumericLiteral n ->
                CodegenHelpers.escapeJavaString(CodegenHelpers.stripLeadingSign(n.raw()));
          };
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst,
              dstOff,
              "CblEdit.formatAlphanumericEdited("
                  + rawStr
                  + ", "
                  + CodegenHelpers.escapeJavaString(dst.effectiveEditMask())
                  + ")"));
      return;
    }

    switch (dst.javaType()) {
      case STRING -> {
        switch (lit) {
          case StringLiteral str -> {
            String fitted =
                dst.isJustifiedRight()
                    ? CodegenHelpers.fitStringLiteralRightExpr(str.value(), dst.length())
                    : CodegenHelpers.fitStringLiteralExpr(str.value(), dst.length());
            em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fitted));
          }
          case FigurativeLiteral fig ->
              em.line(
                  indent,
                  em.emitWriteStmtAtOffset(
                      dst, dstOff, em.emitFigurativeForWidth(fig, dst.length())));
          case NumericLiteral num -> {
            if (dst.isAlphabetic() || num.raw().indexOf('.') >= 0) {
              throw new IllegalArgumentException(
                  "Cannot MOVE literal '" + num.raw() + "' to " + dst.cobolName());
            }
            String digits = CodegenHelpers.stripLeadingSign(num.raw());
            String fitted =
                dst.isJustifiedRight()
                    ? CodegenHelpers.fitStringLiteralRightExpr(digits, dst.length())
                    : CodegenHelpers.fitStringLiteralExpr(digits, dst.length());
            em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fitted));
          }
        }
      }
      case LONG -> {
        if (JavaCodeGenerator.Emitter.isZeroFigurative(lit)) {
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, "0L"));
        } else if (lit instanceof NumericLiteral num) {
          String fitted;
          if (dst.isComp5()) {
            fitted =
                CodegenHelpers.fitComp5LongLiteralExpr(
                    num.value(), dst.comp5ByteWidth(), dst.signed());
          } else if (dst.scalingPositions() > 0) {
            fitted =
                CodegenHelpers.fitScaledLongLiteralExpr(
                    num.value(), dst.storageDigits(), dst.scalingPositions(), dst.signed());
          } else {
            fitted =
                CodegenHelpers.fitLongLiteralExpr(num.value(), dst.integerDigits(), dst.signed());
          }
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fitted));
        } else {
          throw new IllegalArgumentException(
              "Cannot MOVE non-numeric literal to LONG: " + dst.cobolName());
        }
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        if (JavaCodeGenerator.Emitter.isZeroFigurative(lit)) {
          em.line(
              indent,
              em.emitWriteStmtAtOffset(
                  dst, dstOff, CodegenHelpers.zeroBigDecimalExpr(dst.fractionalDigits())));
        } else if (lit instanceof NumericLiteral num) {
          String fitted;
          if (dst.isComp5()) {
            fitted =
                CodegenHelpers.fitComp5DecLiteralExpr(
                    num.value(), dst.comp5ByteWidth(), dst.fractionalDigits(), dst.signed());
          } else if (dst.scalingPositions() != 0) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            fitted =
                "CblData.fixScaledDec(new BigDecimal("
                    + CodegenHelpers.escapeJavaString(num.value().toPlainString())
                    + "), "
                    + dst.storageDigits()
                    + ", "
                    + dst.scalingPositions()
                    + ", "
                    + dst.signed()
                    + ", false)";
          } else {
            fitted =
                CodegenHelpers.fitBigDecimalLiteralExpr(
                    num.value(), dst.integerDigits(), dst.fractionalDigits(), dst.signed());
          }
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, fitted));
        } else {
          throw new IllegalArgumentException(
              "Cannot MOVE non-numeric literal to BIG_DECIMAL: " + dst.cobolName());
        }
      }
      case FLOAT -> {
        if (JavaCodeGenerator.Emitter.isZeroFigurative(lit)) {
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, "0.0f"));
        } else if (lit instanceof NumericLiteral num) {
          em.line(
              indent,
              em.emitWriteStmtAtOffset(
                  dst, dstOff, CodegenHelpers.safeFloatLiteralExpr(num.value())));
        } else {
          throw new IllegalArgumentException(
              "Cannot MOVE non-numeric literal to FLOAT: " + dst.cobolName());
        }
      }
      case DOUBLE -> {
        if (JavaCodeGenerator.Emitter.isZeroFigurative(lit)) {
          em.line(indent, em.emitWriteStmtAtOffset(dst, dstOff, "0.0d"));
        } else if (lit instanceof NumericLiteral num) {
          em.line(
              indent,
              em.emitWriteStmtAtOffset(
                  dst, dstOff, CodegenHelpers.safeDoubleLiteralExpr(num.value())));
        } else {
          throw new IllegalArgumentException(
              "Cannot MOVE non-numeric literal to DOUBLE: " + dst.cobolName());
        }
      }
      case INT ->
          throw new IllegalArgumentException(
              "Cannot MOVE literal to USAGE INDEX: " + dst.cobolName());
      case OBJECT_REF ->
          throw new IllegalArgumentException(
              "Cannot MOVE literal to OBJECT REFERENCE: " + dst.cobolName());
    }
  }

  @FunctionalInterface
  private interface SizeErrorBody {
    void emit(String seVar, int bodyIndent);
  }

  private boolean emitWithSizeError(
      boolean hasSizeError,
      List<Statement> onSizeError,
      List<Statement> notOnSizeError,
      int indent,
      SizeErrorBody body) {
    if (!hasSizeError) {
      body.emit(null, indent);
      return false;
    }
    String seVar = em.nextTemp();
    String excVar = em.nextTemp();
    em.line(indent, "boolean " + seVar + " = false;");
    em.line(indent, "try {");
    boolean prevSizeError = em.controlFlowExprEmitter.enterSizeErrorContext();
    try {
      body.emit(seVar, indent + 1);
    } finally {
      em.controlFlowExprEmitter.exitSizeErrorContext(prevSizeError);
    }
    em.line(indent, "} catch (java.lang.ArithmeticException " + excVar + ") {");
    em.line(indent + 1, seVar + " = true;");
    em.line(indent, "}");
    return emitSizeErrorBranches(seVar, onSizeError, notOnSizeError, indent);
  }

  private boolean emitSizeErrorBranches(
      String seVar, List<Statement> onSizeError, List<Statement> notOnSizeError, int indent) {
    boolean hasOn = !onSizeError.isEmpty();
    boolean hasNotOn = !notOnSizeError.isEmpty();
    if (hasOn && hasNotOn) {
      em.line(indent, "if (" + seVar + ") {");
      boolean onTerm = em.emitStatements(onSizeError, indent + 1);
      em.line(indent, "} else {");
      boolean notOnTerm = em.emitStatements(notOnSizeError, indent + 1);
      em.line(indent, "}");
      return onTerm && notOnTerm;
    }
    if (hasOn) {
      em.line(indent, "if (" + seVar + ") {");
      em.emitStatements(onSizeError, indent + 1);
      em.line(indent, "}");
      return false;
    }
    if (hasNotOn) {
      em.line(indent, "if (!" + seVar + ") {");
      em.emitStatements(notOnSizeError, indent + 1);
      em.line(indent, "}");
      return false;
    }
    return false;
  }

  private void emitTargetAssignment(
      String assignmentStmt, String seVar, boolean wrapPerTarget, int indent) {
    if (seVar != null && wrapPerTarget) {
      String excVar = em.nextTemp();
      em.line(indent, "try {");
      em.line(indent + 1, assignmentStmt);
      em.line(indent, "} catch (java.lang.ArithmeticException " + excVar + ") {");
      em.line(indent + 1, seVar + " = true;");
      em.line(indent, "}");
    } else {
      em.line(indent, assignmentStmt);
    }
  }

  boolean emitAdd(AddStmt stmt, int indent) {
    if (stmt.addends().isEmpty()) {
      throw new IllegalArgumentException("ADD requires at least one addend");
    }
    return emitWithSizeError(
        stmt.hasSizeError(),
        stmt.onSizeError(),
        stmt.notOnSizeError(),
        indent,
        (seVar, bodyIndent) -> emitAddBody(stmt, seVar, bodyIndent));
  }

  private void emitAddBody(AddStmt stmt, String seVar, int indent) {
    boolean checkOverflow = seVar != null;
    if (stmt.corresponding()) {
      IdentifierRef srcRef = (IdentifierRef) stmt.addends().getFirst();
      IdentifierRef dstRef = (IdentifierRef) stmt.toOperands().getFirst();
      ResolvedDataItem srcGroup = em.resolve(srcRef);
      ResolvedDataItem dstGroup = em.resolve(dstRef);
      String srcBaseVar = null;
      if (srcGroup.isBufferBacked() && !srcRef.subscripts().isEmpty()) {
        srcBaseVar = em.nextTemp();
        em.line(
            indent,
            "int " + srcBaseVar + " = " + em.emitOffsetExpr(srcGroup, srcRef.subscripts()) + ";");
      }
      String dstBaseVar = null;
      if (dstGroup.isBufferBacked() && !dstRef.subscripts().isEmpty()) {
        dstBaseVar = em.nextTemp();
        em.line(
            indent,
            "int " + dstBaseVar + " = " + em.emitOffsetExpr(dstGroup, dstRef.subscripts()) + ";");
      }
      boolean rounded = stmt.isToRounded(0);
      List<AnalyzedProgram.CorrespondingPair> pairs = em.program.correspondingPairs(stmt);
      boolean wrapEach = checkOverflow && pairs.size() > 1;
      CorrespondingOffsets offsets =
          snapshotCorrespondingOffsets(
              pairs,
              0,
              pairs.size(),
              srcRef,
              srcGroup,
              srcBaseVar,
              dstRef,
              dstGroup,
              dstBaseVar,
              indent);
      for (int idx = 0; idx < pairs.size(); idx++) {
        AnalyzedProgram.CorrespondingPair pair = pairs.get(idx);
        emitCorrespondingArithPair(
            pair.source(),
            offsets.srcOffs()[idx],
            pair.target(),
            offsets.dstOffs()[idx],
            true,
            rounded,
            seVar,
            wrapEach,
            indent);
      }
      return;
    }
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.toOperands().isEmpty()) {
        throw new IllegalArgumentException("ADD without GIVING requires TO targets");
      }
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
          em.resolveOperandTargets(stmt.toOperands(), stmt.toRounded());
      boolean srcFloat = em.controlFlowExprEmitter.anyFloatingPoint(stmt.addends());
      boolean srcHasDouble = em.controlFlowExprEmitter.anyDouble(stmt.addends());
      if (targets.size() == 1 && (srcFloat || targets.get(0).item().isFloatingPoint())) {
        JavaCodeGenerator.Emitter.ResolvedTarget target = targets.get(0);
        boolean useDouble = srcHasDouble || target.item().javaType() == JavaTypeKind.DOUBLE;
        if (!useDouble) {
          String sumExpr = em.controlFlowExprEmitter.sumFloat(stmt.addends(), indent);
          assignFromFloat(
              target.ref(),
              target.item(),
              "(" + em.controlFlowExprEmitter.toFloatRef(target.ref()) + " + " + sumExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        } else {
          String sumExpr = em.controlFlowExprEmitter.sumDouble(stmt.addends(), indent);
          assignFromDouble(
              target.ref(),
              target.item(),
              "(" + em.controlFlowExprEmitter.toDoubleRef(target.ref()) + " + " + sumExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        }
        return;
      }
      boolean srcUseSingleFloat = srcFloat && !srcHasDouble;
      String sumExpr =
          srcUseSingleFloat
              ? em.controlFlowExprEmitter.sumFloat(stmt.addends(), indent)
              : (srcFloat
                  ? em.controlFlowExprEmitter.sumDouble(stmt.addends(), indent)
                  : em.controlFlowExprEmitter.sumBigDecimal(stmt.addends(), indent));
      if (targets.size() > 1
          && stmt.addends().size() <= JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
        if (!srcFloat) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        String tmp = em.nextTemp();
        String tmpType = srcUseSingleFloat ? "float " : (srcFloat ? "double " : "BigDecimal ");
        em.line(indent, tmpType + tmp + " = " + sumExpr + ";");
        sumExpr = tmp;
      }
      boolean wrapEach = checkOverflow && targets.size() > 1;
      for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
        ResolvedDataItem item = target.item();
        if (srcUseSingleFloat && item.javaType() != JavaTypeKind.DOUBLE) {
          assignFromFloat(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toFloatRef(target.ref()) + " + " + sumExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (srcFloat) {
          assignFromDouble(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toDoubleRef(target.ref()) + " + " + sumExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.javaType() == JavaTypeKind.FLOAT) {
          assignFromFloat(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + " + "
                  + sumExpr
                  + ".floatValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.isFloatingPoint()) {
          assignFromDouble(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + " + "
                  + sumExpr
                  + ".doubleValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else {
          assignFromBigDecimal(
              target.ref(),
              item,
              em.controlFlowExprEmitter.toBigDecimalRef(target.ref()) + ".add(" + sumExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        }
      }
      return;
    }
    if (stmt.toOperands().size() > 1) {
      throw new IllegalArgumentException("ADD ... GIVING allows at most one TO operand");
    }
    List<Operand> allSources = new ArrayList<>(stmt.addends().size() + stmt.toOperands().size());
    allSources.addAll(stmt.addends());
    allSources.addAll(stmt.toOperands());
    List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
        em.resolveArithmeticTargets(stmt.givingTargets());
    boolean useFloat = em.controlFlowExprEmitter.anyFloatingPoint(allSources);
    boolean useDouble = useFloat && em.controlFlowExprEmitter.anyDouble(allSources);
    if (useFloat && !useDouble) {
      String sumExpr = em.controlFlowExprEmitter.sumFloat(allSources, indent);
      if (allSources.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
          assignFromFloat(
              target.ref(), target.item(), sumExpr, target.rounded(), seVar, wrapEach, indent);
        }
      } else {
        assignFloatToTargets(sumExpr, targets, seVar, indent);
      }
    } else if (useDouble) {
      String sumExpr = em.controlFlowExprEmitter.sumDouble(allSources, indent);
      if (allSources.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
          assignFromDouble(
              target.ref(), target.item(), sumExpr, target.rounded(), seVar, wrapEach, indent);
        }
      } else {
        assignDoubleToTargets(sumExpr, targets, seVar, indent);
      }
    } else {
      String sumExpr = em.controlFlowExprEmitter.sumBigDecimal(allSources, indent);
      if (allSources.size() > JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
          assignFromBigDecimal(
              target.ref(), target.item(), sumExpr, target.rounded(), seVar, wrapEach, indent);
        }
      } else {
        assignBigDecimalToTargets(sumExpr, targets, seVar, indent);
      }
    }
  }

  boolean emitSubtract(SubtractStmt stmt, int indent) {
    if (stmt.subtrahends().isEmpty() || stmt.fromOperands().isEmpty()) {
      throw new IllegalArgumentException("SUBTRACT requires subtrahends and FROM operands");
    }
    return emitWithSizeError(
        stmt.hasSizeError(),
        stmt.onSizeError(),
        stmt.notOnSizeError(),
        indent,
        (seVar, bodyIndent) -> emitSubtractBody(stmt, seVar, bodyIndent));
  }

  private void emitSubtractBody(SubtractStmt stmt, String seVar, int indent) {
    boolean checkOverflow = seVar != null;
    if (stmt.corresponding()) {
      IdentifierRef srcRef = (IdentifierRef) stmt.subtrahends().getFirst();
      IdentifierRef dstRef = (IdentifierRef) stmt.fromOperands().getFirst();
      ResolvedDataItem srcGroup = em.resolve(srcRef);
      ResolvedDataItem dstGroup = em.resolve(dstRef);
      String srcBaseVar = null;
      if (srcGroup.isBufferBacked() && !srcRef.subscripts().isEmpty()) {
        srcBaseVar = em.nextTemp();
        em.line(
            indent,
            "int " + srcBaseVar + " = " + em.emitOffsetExpr(srcGroup, srcRef.subscripts()) + ";");
      }
      String dstBaseVar = null;
      if (dstGroup.isBufferBacked() && !dstRef.subscripts().isEmpty()) {
        dstBaseVar = em.nextTemp();
        em.line(
            indent,
            "int " + dstBaseVar + " = " + em.emitOffsetExpr(dstGroup, dstRef.subscripts()) + ";");
      }
      boolean rounded = stmt.isFromRounded(0);
      List<AnalyzedProgram.CorrespondingPair> pairs = em.program.correspondingPairs(stmt);
      boolean wrapEach = checkOverflow && pairs.size() > 1;
      CorrespondingOffsets offsets =
          snapshotCorrespondingOffsets(
              pairs,
              0,
              pairs.size(),
              srcRef,
              srcGroup,
              srcBaseVar,
              dstRef,
              dstGroup,
              dstBaseVar,
              indent);
      for (int idx = 0; idx < pairs.size(); idx++) {
        AnalyzedProgram.CorrespondingPair pair = pairs.get(idx);
        emitCorrespondingArithPair(
            pair.source(),
            offsets.srcOffs()[idx],
            pair.target(),
            offsets.dstOffs()[idx],
            false,
            rounded,
            seVar,
            wrapEach,
            indent);
      }
      return;
    }
    if (stmt.givingTargets().isEmpty()) {
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
          em.resolveOperandTargets(stmt.fromOperands(), stmt.fromRounded());
      boolean srcFloat = em.controlFlowExprEmitter.anyFloatingPoint(stmt.subtrahends());
      boolean srcHasDouble = em.controlFlowExprEmitter.anyDouble(stmt.subtrahends());
      if (targets.size() == 1 && (srcFloat || targets.get(0).item().isFloatingPoint())) {
        JavaCodeGenerator.Emitter.ResolvedTarget target = targets.get(0);
        boolean useDouble = srcHasDouble || target.item().javaType() == JavaTypeKind.DOUBLE;
        if (!useDouble) {
          String subExpr = em.controlFlowExprEmitter.sumFloat(stmt.subtrahends(), indent);
          assignFromFloat(
              target.ref(),
              target.item(),
              "(" + em.controlFlowExprEmitter.toFloatRef(target.ref()) + " - " + subExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        } else {
          String subExpr = em.controlFlowExprEmitter.sumDouble(stmt.subtrahends(), indent);
          assignFromDouble(
              target.ref(),
              target.item(),
              "(" + em.controlFlowExprEmitter.toDoubleRef(target.ref()) + " - " + subExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        }
        return;
      }
      boolean srcUseSingleFloat = srcFloat && !srcHasDouble;
      String subExpr =
          srcUseSingleFloat
              ? em.controlFlowExprEmitter.sumFloat(stmt.subtrahends(), indent)
              : (srcFloat
                  ? em.controlFlowExprEmitter.sumDouble(stmt.subtrahends(), indent)
                  : em.controlFlowExprEmitter.sumBigDecimal(stmt.subtrahends(), indent));
      if (targets.size() > 1
          && stmt.subtrahends().size() <= JavaCodeGenerator.SUM_ACCUMULATOR_THRESHOLD) {
        if (!srcFloat) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        String tmp = em.nextTemp();
        String tmpType = srcUseSingleFloat ? "float " : (srcFloat ? "double " : "BigDecimal ");
        em.line(indent, tmpType + tmp + " = " + subExpr + ";");
        subExpr = tmp;
      }
      boolean wrapEach = checkOverflow && targets.size() > 1;
      for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
        ResolvedDataItem item = target.item();
        if (srcUseSingleFloat && item.javaType() != JavaTypeKind.DOUBLE) {
          assignFromFloat(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toFloatRef(target.ref()) + " - " + subExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (srcFloat) {
          assignFromDouble(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toDoubleRef(target.ref()) + " - " + subExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.javaType() == JavaTypeKind.FLOAT) {
          assignFromFloat(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + " - "
                  + subExpr
                  + ".floatValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.isFloatingPoint()) {
          assignFromDouble(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + " - "
                  + subExpr
                  + ".doubleValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else {
          assignFromBigDecimal(
              target.ref(),
              item,
              em.controlFlowExprEmitter.toBigDecimalRef(target.ref())
                  + ".subtract("
                  + subExpr
                  + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        }
      }
      return;
    }
    if (stmt.fromOperands().size() != 1) {
      throw new IllegalArgumentException("SUBTRACT ... GIVING requires exactly one FROM operand");
    }
    Operand minuend = stmt.fromOperands().get(0);
    List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
        em.resolveArithmeticTargets(stmt.givingTargets());
    boolean useFloat =
        em.controlFlowExprEmitter.anyFloatingPoint(stmt.subtrahends())
            || em.controlFlowExprEmitter.isFloatingPoint(minuend);
    boolean useDouble =
        useFloat
            && (em.controlFlowExprEmitter.anyDouble(stmt.subtrahends())
                || em.controlFlowExprEmitter.isDouble(minuend));
    if (useFloat && !useDouble) {
      String subExpr = em.controlFlowExprEmitter.sumFloat(stmt.subtrahends(), indent);
      assignFloatToTargets(
          "(" + em.controlFlowExprEmitter.toFloatExpr(minuend) + " - " + subExpr + ")",
          targets,
          seVar,
          indent);
    } else if (useDouble) {
      String subExpr = em.controlFlowExprEmitter.sumDouble(stmt.subtrahends(), indent);
      assignDoubleToTargets(
          "(" + em.controlFlowExprEmitter.toDoubleExpr(minuend) + " - " + subExpr + ")",
          targets,
          seVar,
          indent);
    } else {
      String subExpr = em.controlFlowExprEmitter.sumBigDecimal(stmt.subtrahends(), indent);
      assignBigDecimalToTargets(
          em.controlFlowExprEmitter.toBigDecimalExpr(minuend) + ".subtract(" + subExpr + ")",
          targets,
          seVar,
          indent);
    }
  }

  boolean emitMultiply(MultiplyStmt stmt, int indent) {
    if (stmt.byOperands().isEmpty()) {
      throw new IllegalArgumentException("MULTIPLY requires at least one BY operand");
    }
    return emitWithSizeError(
        stmt.hasSizeError(),
        stmt.onSizeError(),
        stmt.notOnSizeError(),
        indent,
        (seVar, bodyIndent) -> emitMultiplyBody(stmt, seVar, bodyIndent));
  }

  private void emitMultiplyBody(MultiplyStmt stmt, String seVar, int indent) {
    boolean checkOverflow = seVar != null;
    if (stmt.givingTargets().isEmpty()) {
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
          em.resolveOperandTargets(stmt.byOperands(), stmt.byRounded());
      boolean srcFloat = em.controlFlowExprEmitter.isFloatingPoint(stmt.factor());
      boolean srcHasDouble = em.controlFlowExprEmitter.isDouble(stmt.factor());
      if (targets.size() == 1 && (srcFloat || targets.get(0).item().isFloatingPoint())) {
        JavaCodeGenerator.Emitter.ResolvedTarget target = targets.get(0);
        boolean useDouble = srcHasDouble || target.item().javaType() == JavaTypeKind.DOUBLE;
        if (!useDouble) {
          assignFromFloat(
              target.ref(),
              target.item(),
              "("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + " * "
                  + em.controlFlowExprEmitter.toFloatExpr(stmt.factor())
                  + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        } else {
          assignFromDouble(
              target.ref(),
              target.item(),
              "("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + " * "
                  + em.controlFlowExprEmitter.toDoubleExpr(stmt.factor())
                  + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        }
        return;
      }
      boolean srcUseSingleFloat = srcFloat && !srcHasDouble;
      String factorExpr =
          srcUseSingleFloat
              ? em.controlFlowExprEmitter.toFloatExpr(stmt.factor())
              : (srcFloat
                  ? em.controlFlowExprEmitter.toDoubleExpr(stmt.factor())
                  : em.controlFlowExprEmitter.toBigDecimalExpr(stmt.factor()));
      if (targets.size() > 1) {
        if (!srcFloat) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        String tmp = em.nextTemp();
        String tmpType = srcUseSingleFloat ? "float " : (srcFloat ? "double " : "BigDecimal ");
        em.line(indent, tmpType + tmp + " = " + factorExpr + ";");
        factorExpr = tmp;
      }
      boolean wrapEach = checkOverflow && targets.size() > 1;
      for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
        ResolvedDataItem item = target.item();
        if (srcUseSingleFloat && item.javaType() != JavaTypeKind.DOUBLE) {
          assignFromFloat(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toFloatRef(target.ref()) + " * " + factorExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (srcFloat) {
          assignFromDouble(
              target.ref(),
              item,
              "(" + em.controlFlowExprEmitter.toDoubleRef(target.ref()) + " * " + factorExpr + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.javaType() == JavaTypeKind.FLOAT) {
          assignFromFloat(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + " * "
                  + factorExpr
                  + ".floatValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.isFloatingPoint()) {
          assignFromDouble(
              target.ref(),
              item,
              "("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + " * "
                  + factorExpr
                  + ".doubleValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else {
          assignFromBigDecimal(
              target.ref(),
              item,
              em.controlFlowExprEmitter.toBigDecimalRef(target.ref())
                  + ".multiply("
                  + factorExpr
                  + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        }
      }
      return;
    }
    if (stmt.byOperands().size() != 1) {
      throw new IllegalArgumentException("MULTIPLY ... GIVING requires exactly one BY operand");
    }
    Operand right = stmt.byOperands().get(0);
    List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
        em.resolveArithmeticTargets(stmt.givingTargets());
    boolean useFloat =
        em.controlFlowExprEmitter.isFloatingPoint(stmt.factor())
            || em.controlFlowExprEmitter.isFloatingPoint(right);
    boolean useDouble =
        useFloat
            && (em.controlFlowExprEmitter.isDouble(stmt.factor())
                || em.controlFlowExprEmitter.isDouble(right));
    if (useFloat && !useDouble) {
      assignFloatToTargets(
          "("
              + em.controlFlowExprEmitter.toFloatExpr(stmt.factor())
              + " * "
              + em.controlFlowExprEmitter.toFloatExpr(right)
              + ")",
          targets,
          seVar,
          indent);
    } else if (useDouble) {
      assignDoubleToTargets(
          "("
              + em.controlFlowExprEmitter.toDoubleExpr(stmt.factor())
              + " * "
              + em.controlFlowExprEmitter.toDoubleExpr(right)
              + ")",
          targets,
          seVar,
          indent);
    } else {
      assignBigDecimalToTargets(
          em.controlFlowExprEmitter.toBigDecimalExpr(stmt.factor())
              + ".multiply("
              + em.controlFlowExprEmitter.toBigDecimalExpr(right)
              + ")",
          targets,
          seVar,
          indent);
    }
  }

  boolean emitDivide(DivideStmt stmt, int indent) {
    if (stmt.secondOperands().isEmpty()) {
      throw new IllegalArgumentException("DIVIDE requires at least one second operand");
    }
    return emitWithSizeError(
        stmt.hasSizeError(),
        stmt.onSizeError(),
        stmt.notOnSizeError(),
        indent,
        (seVar, bodyIndent) -> emitDivideBody(stmt, seVar, bodyIndent));
  }

  private void emitDivideBody(DivideStmt stmt, String seVar, int indent) {
    boolean checkOverflow = seVar != null;
    if (stmt.givingTargets().isEmpty()) {
      if (stmt.form() != DivideForm.INTO || stmt.remainderTarget() != null) {
        throw new IllegalArgumentException(
            "DIVIDE without GIVING requires INTO form and no REMAINDER");
      }
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
          em.resolveOperandTargets(stmt.secondOperands(), stmt.secondRounded());
      boolean srcFloat = em.controlFlowExprEmitter.isFloatingPoint(stmt.first());
      boolean srcHasDouble = em.controlFlowExprEmitter.isDouble(stmt.first());
      if (targets.size() == 1 && (srcFloat || targets.get(0).item().isFloatingPoint())) {
        JavaCodeGenerator.Emitter.ResolvedTarget target = targets.get(0);
        boolean useDouble = srcHasDouble || target.item().javaType() == JavaTypeKind.DOUBLE;
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (!useDouble) {
          assignFromFloat(
              target.ref(),
              target.item(),
              "((float) CblData.divDouble("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + ", "
                  + em.controlFlowExprEmitter.toFloatExpr(stmt.first())
                  + "))",
              target.rounded(),
              seVar,
              false,
              indent);
        } else {
          assignFromDouble(
              target.ref(),
              target.item(),
              "CblData.divDouble("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + ", "
                  + em.controlFlowExprEmitter.toDoubleExpr(stmt.first())
                  + ")",
              target.rounded(),
              seVar,
              false,
              indent);
        }
        return;
      }
      boolean srcUseSingleFloat = srcFloat && !srcHasDouble;
      String divExpr =
          srcUseSingleFloat
              ? em.controlFlowExprEmitter.toFloatExpr(stmt.first())
              : (srcFloat
                  ? em.controlFlowExprEmitter.toDoubleExpr(stmt.first())
                  : em.controlFlowExprEmitter.toBigDecimalExpr(stmt.first()));
      if (targets.size() > 1) {
        if (!srcFloat) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        String tmp = em.nextTemp();
        String tmpType = srcUseSingleFloat ? "float " : (srcFloat ? "double " : "BigDecimal ");
        em.line(indent, tmpType + tmp + " = " + divExpr + ";");
        divExpr = tmp;
      }
      boolean wrapEach = checkOverflow && targets.size() > 1;
      for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
        ResolvedDataItem item = target.item();
        if (srcUseSingleFloat && item.javaType() != JavaTypeKind.DOUBLE) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          assignFromFloat(
              target.ref(),
              item,
              "((float) CblData.divDouble("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + ", "
                  + divExpr
                  + "))",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (srcFloat) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          assignFromDouble(
              target.ref(),
              item,
              "CblData.divDouble("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + ", "
                  + divExpr
                  + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.javaType() == JavaTypeKind.FLOAT) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          assignFromFloat(
              target.ref(),
              item,
              "((float) CblData.divDouble("
                  + em.controlFlowExprEmitter.toFloatRef(target.ref())
                  + ", "
                  + divExpr
                  + ".floatValue()))",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else if (item.isFloatingPoint()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          assignFromDouble(
              target.ref(),
              item,
              "CblData.divDouble("
                  + em.controlFlowExprEmitter.toDoubleRef(target.ref())
                  + ", "
                  + divExpr
                  + ".doubleValue())",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        } else {
          // Target-scale division stays exact past 34 digits (e.g. PIC 9(40), PIC V9(34)).
          em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
          String mode = target.rounded() ? "RoundingMode.HALF_UP" : "RoundingMode.DOWN";
          assignFromBigDecimal(
              target.ref(),
              item,
              em.controlFlowExprEmitter.toBigDecimalRef(target.ref())
                  + ".divide("
                  + divExpr
                  + ", "
                  + arithmeticScale(item)
                  + ", "
                  + mode
                  + ")",
              target.rounded(),
              seVar,
              wrapEach,
              indent);
        }
      }
      return;
    }

    if (stmt.secondOperands().size() != 1) {
      throw new IllegalArgumentException("DIVIDE ... GIVING requires exactly one second operand");
    }
    Operand dividend = stmt.form() == DivideForm.INTO ? stmt.secondOperands().get(0) : stmt.first();
    Operand divisor = stmt.form() == DivideForm.INTO ? stmt.first() : stmt.secondOperands().get(0);
    boolean useDouble =
        em.controlFlowExprEmitter.isFloatingPoint(dividend)
            || em.controlFlowExprEmitter.isFloatingPoint(divisor);

    if (stmt.remainderTarget() != null) {
      if (stmt.givingTargets().size() != 1) {
        throw new IllegalArgumentException(
            "DIVIDE ... REMAINDER requires exactly one GIVING target");
      }
      ArithmeticTarget qAst = stmt.givingTargets().get(0);
      ResolvedDataItem qTarget = em.resolveNumericOrEdited(qAst.target());
      ResolvedDataItem rTarget = em.resolveNumericOrEdited(stmt.remainderTarget());
      emitDivideRemainder(
          dividend,
          divisor,
          qAst.target(),
          qTarget,
          qAst.rounded(),
          stmt.remainderTarget(),
          rTarget,
          useDouble,
          seVar,
          indent);
      return;
    }

    List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
        em.resolveArithmeticTargets(stmt.givingTargets());
    boolean srcHasDouble =
        useDouble
            && (em.controlFlowExprEmitter.isDouble(dividend)
                || em.controlFlowExprEmitter.isDouble(divisor));
    if (useDouble && !srcHasDouble) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      assignFloatToTargets(
          "((float) CblData.divDouble("
              + em.controlFlowExprEmitter.toFloatExpr(dividend)
              + ", "
              + em.controlFlowExprEmitter.toFloatExpr(divisor)
              + "))",
          targets,
          seVar,
          indent);
      return;
    }
    if (useDouble) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      assignDoubleToTargets(
          "CblData.divDouble("
              + em.controlFlowExprEmitter.toDoubleExpr(dividend)
              + ", "
              + em.controlFlowExprEmitter.toDoubleExpr(divisor)
              + ")",
          targets,
          seVar,
          indent);
      return;
    }

    boolean hasFixed = false;
    boolean hasFloat = false;
    boolean anyFixedRounded = false;
    int maxFixedScale = 0;
    for (JavaCodeGenerator.Emitter.ResolvedTarget t : targets) {
      if (t.item().isFloatingPoint()) {
        hasFloat = true;
      } else {
        int scale = arithmeticScale(t.item());
        maxFixedScale = hasFixed ? Math.max(maxFixedScale, scale) : scale;
        hasFixed = true;
        if (t.rounded()) {
          anyFixedRounded = true;
        }
      }
    }
    // One extra DOWN digit preserves exact base-10 HALF_UP rounding with zero double-rounding.
    int divideScale = anyFixedRounded ? maxFixedScale + 1 : maxFixedScale;
    if (!hasFloat) {
      em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
      String qExpr =
          em.controlFlowExprEmitter.toBigDecimalExpr(dividend)
              + ".divide("
              + em.controlFlowExprEmitter.toBigDecimalExpr(divisor)
              + ", "
              + divideScale
              + ", RoundingMode.DOWN)";
      assignBigDecimalToTargets(qExpr, targets, seVar, indent);
    } else if (!hasFixed) {
      em.useImport(JavaCodeGenerator.IMPORT_MATH_CONTEXT);
      String qExpr =
          em.controlFlowExprEmitter.toBigDecimalExpr(dividend)
              + ".divide("
              + em.controlFlowExprEmitter.toBigDecimalExpr(divisor)
              + ", MathContext.DECIMAL128)";
      assignBigDecimalToTargets(qExpr, targets, seVar, indent);
    } else {
      // Mixed fixed-point and floating-point GIVING targets need separate precision modes.
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
      em.useImport(JavaCodeGenerator.IMPORT_MATH_CONTEXT);
      String divdVar = em.nextTemp();
      String divrVar = em.nextTemp();
      String fixedQ = em.nextTemp();
      String floatQ = em.nextTemp();
      em.line(
          indent,
          "BigDecimal "
              + divdVar
              + " = "
              + em.controlFlowExprEmitter.toBigDecimalExpr(dividend)
              + ";");
      em.line(
          indent,
          "BigDecimal "
              + divrVar
              + " = "
              + em.controlFlowExprEmitter.toBigDecimalExpr(divisor)
              + ";");
      em.line(
          indent,
          "BigDecimal "
              + fixedQ
              + " = "
              + divdVar
              + ".divide("
              + divrVar
              + ", "
              + divideScale
              + ", RoundingMode.DOWN);");
      em.line(
          indent,
          "BigDecimal "
              + floatQ
              + " = "
              + divdVar
              + ".divide("
              + divrVar
              + ", MathContext.DECIMAL128);");
      boolean wrapEach = checkOverflow && targets.size() > 1;
      for (JavaCodeGenerator.Emitter.ResolvedTarget t : targets) {
        assignFromBigDecimal(
            t.ref(),
            t.item(),
            t.item().isFloatingPoint() ? floatQ : fixedQ,
            t.rounded(),
            seVar,
            wrapEach,
            indent);
      }
    }
  }

  private void emitDivideRemainder(
      Operand dividend,
      Operand divisor,
      IdentifierRef qRef,
      ResolvedDataItem qTarget,
      boolean qRounded,
      IdentifierRef rRef,
      ResolvedDataItem rTarget,
      boolean useDouble,
      String seVar,
      int indent) {
    // Compute fitted quotient first, then remainder from the truncated intermediate quotient:
    // (1) REMAINDER always uses the signed scale-truncated intermediate quotient (even when Q is
    // ROUNDED); (2) with ON SIZE ERROR, Q overflow leaves both Q and R unchanged while R overflow
    // preserves R after updating Q; (3) writing qTarget then rTarget preserves aliasing.
    boolean checkOverflow = seVar != null;
    String qValVar;
    String rAssignExpr;
    if (useDouble) {
      String divdVar = em.nextTemp();
      String divrVar = em.nextTemp();
      em.line(
          indent,
          "double " + divdVar + " = " + em.controlFlowExprEmitter.toDoubleExpr(dividend) + ";");
      em.line(
          indent,
          "double " + divrVar + " = " + em.controlFlowExprEmitter.toDoubleExpr(divisor) + ";");
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (!qTarget.isFloatingPoint()) {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        int qScale = arithmeticScale(qTarget);
        String qIntVar;
        String qFitSource;
        if (qRounded) {
          String qFullVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qFullVar
                  + " = CblData.doubleToDec(CblData.divDouble("
                  + divdVar
                  + ", "
                  + divrVar
                  + "));");
          qIntVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qIntVar
                  + " = "
                  + qFullVar
                  + ".setScale("
                  + qScale
                  + ", RoundingMode.DOWN);");
          qFitSource = qFullVar;
        } else {
          qIntVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qIntVar
                  + " = CblData.doubleToDec(CblData.divDouble("
                  + divdVar
                  + ", "
                  + divrVar
                  + ")).setScale("
                  + qScale
                  + ", RoundingMode.DOWN);");
          qFitSource = qIntVar;
        }
        qValVar = em.nextTemp();
        em.line(
            indent,
            em.javaTypeName(qTarget.javaType())
                + " "
                + qValVar
                + " = "
                + fitFromBigDecimal(qTarget, qFitSource, qRounded, checkOverflow)
                + ";");
        if (!rTarget.isFloatingPoint()) {
          String remBd =
              "CblData.doubleToDec("
                  + divdVar
                  + ").subtract("
                  + qIntVar
                  + ".multiply(CblData.doubleToDec("
                  + divrVar
                  + ")))";
          rAssignExpr = fitFromBigDecimal(rTarget, remBd, false, checkOverflow);
        } else {
          String remDbl = "(" + divdVar + " - (" + qIntVar + ".doubleValue() * " + divrVar + "))";
          rAssignExpr = fitFromDouble(rTarget, remDbl, false, checkOverflow);
        }
      } else {
        qValVar = em.nextTemp();
        em.line(
            indent,
            em.javaTypeName(qTarget.javaType())
                + " "
                + qValVar
                + " = "
                + fitFromDouble(
                    qTarget,
                    "CblData.divDouble(" + divdVar + ", " + divrVar + ")",
                    qRounded,
                    checkOverflow)
                + ";");
        if (!rTarget.isFloatingPoint()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          String qAsBd;
          if (qTarget.javaType() == JavaTypeKind.FLOAT) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            qAsBd = "CblData.floatToDec(" + qValVar + ")";
          } else {
            qAsBd = "CblData.doubleToDec(" + qValVar + ")";
          }
          String remBd =
              "CblData.doubleToDec("
                  + divdVar
                  + ").subtract("
                  + qAsBd
                  + ".multiply(CblData.doubleToDec("
                  + divrVar
                  + ")))";
          rAssignExpr = fitFromBigDecimal(rTarget, remBd, false, checkOverflow);
        } else {
          String qAsDouble =
              qTarget.javaType() == JavaTypeKind.FLOAT ? "((double) " + qValVar + ")" : qValVar;
          String remDbl = "(" + divdVar + " - (" + qAsDouble + " * " + divrVar + "))";
          rAssignExpr = fitFromDouble(rTarget, remDbl, false, checkOverflow);
        }
      }
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String divdVar = em.nextTemp();
      String divrVar = em.nextTemp();
      em.line(
          indent,
          "BigDecimal "
              + divdVar
              + " = "
              + em.controlFlowExprEmitter.toBigDecimalExpr(dividend)
              + ";");
      em.line(
          indent,
          "BigDecimal "
              + divrVar
              + " = "
              + em.controlFlowExprEmitter.toBigDecimalExpr(divisor)
              + ";");
      if (!qTarget.isFloatingPoint()) {
        em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
        int qScale = arithmeticScale(qTarget);
        String qIntVar;
        String qFitSource;
        if (qRounded) {
          String qRawVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qRawVar
                  + " = "
                  + divdVar
                  + ".divide("
                  + divrVar
                  + ", "
                  + (qScale + 1)
                  + ", RoundingMode.DOWN);");
          qIntVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qIntVar
                  + " = "
                  + qRawVar
                  + ".setScale("
                  + qScale
                  + ", RoundingMode.DOWN);");
          qFitSource = qRawVar;
        } else {
          qIntVar = em.nextTemp();
          em.line(
              indent,
              "BigDecimal "
                  + qIntVar
                  + " = "
                  + divdVar
                  + ".divide("
                  + divrVar
                  + ", "
                  + qScale
                  + ", RoundingMode.DOWN);");
          qFitSource = qIntVar;
        }
        qValVar = em.nextTemp();
        em.line(
            indent,
            em.javaTypeName(qTarget.javaType())
                + " "
                + qValVar
                + " = "
                + fitFromBigDecimal(qTarget, qFitSource, qRounded, checkOverflow)
                + ";");
        String remBd = divdVar + ".subtract(" + qIntVar + ".multiply(" + divrVar + "))";
        rAssignExpr = fitFromBigDecimal(rTarget, remBd, false, checkOverflow);
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_MATH_CONTEXT);
        qValVar = em.nextTemp();
        em.line(
            indent,
            em.javaTypeName(qTarget.javaType())
                + " "
                + qValVar
                + " = "
                + fitFromBigDecimal(
                    qTarget,
                    divdVar + ".divide(" + divrVar + ", MathContext.DECIMAL128)",
                    qRounded,
                    checkOverflow)
                + ";");
        if (!rTarget.isFloatingPoint()) {
          String qAsBd;
          if (qTarget.javaType() == JavaTypeKind.FLOAT) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            qAsBd = "CblData.floatToDec(" + qValVar + ")";
          } else {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            qAsBd = "CblData.doubleToDec(" + qValVar + ")";
          }
          String remBd = divdVar + ".subtract(" + qAsBd + ".multiply(" + divrVar + "))";
          rAssignExpr = fitFromBigDecimal(rTarget, remBd, false, checkOverflow);
        } else {
          String qAsDouble =
              qTarget.javaType() == JavaTypeKind.FLOAT ? "((double) " + qValVar + ")" : qValVar;
          String remDbl =
              "("
                  + divdVar
                  + ".doubleValue() - ("
                  + qAsDouble
                  + " * "
                  + divrVar
                  + ".doubleValue()))";
          rAssignExpr = fitFromDouble(rTarget, remDbl, false, checkOverflow);
        }
      }
    }
    if (checkOverflow) {
      em.line(indent, em.emitWriteStmt(qRef, qValVar));
      emitTargetAssignment(em.emitWriteStmt(rRef, rAssignExpr), seVar, true, indent);
    } else {
      String rValVar = em.nextTemp();
      em.line(
          indent, em.javaTypeName(rTarget.javaType()) + " " + rValVar + " = " + rAssignExpr + ";");
      em.line(indent, em.emitWriteStmt(qRef, qValVar));
      em.line(indent, em.emitWriteStmt(rRef, rValVar));
    }
  }

  boolean emitCompute(ComputeStmt stmt, int indent) {
    if (stmt.targets().isEmpty()) {
      throw new IllegalArgumentException("COMPUTE requires at least one target");
    }
    return emitWithSizeError(
        stmt.hasSizeError(),
        stmt.onSizeError(),
        stmt.notOnSizeError(),
        indent,
        (seVar, bodyIndent) -> {
          List<JavaCodeGenerator.Emitter.ResolvedTarget> targets =
              em.resolveArithmeticTargets(stmt.targets());
          boolean useFloat = em.controlFlowExprEmitter.exprContainsFloatingPoint(stmt.expression());
          if (useFloat) {
            if (!em.controlFlowExprEmitter.exprContainsDouble(stmt.expression())) {
              assignFloatToTargets(
                  em.controlFlowExprEmitter.emitFloatExpr(stmt.expression()),
                  targets,
                  seVar,
                  bodyIndent);
            } else {
              assignDoubleToTargets(
                  em.controlFlowExprEmitter.emitDoubleExpr(stmt.expression()),
                  targets,
                  seVar,
                  bodyIndent);
            }
          } else {
            assignBigDecimalToTargets(
                em.controlFlowExprEmitter.emitBigDecimalExpr(stmt.expression()),
                targets,
                seVar,
                bodyIndent);
          }
        });
  }

  private void assignBigDecimalToTargets(
      String bdExpr,
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets,
      String seVar,
      int indent) {
    String expr = bdExpr;
    if (targets.size() > 1) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String tmp = em.nextTemp();
      em.line(indent, "BigDecimal " + tmp + " = " + bdExpr + ";");
      expr = tmp;
    }
    boolean wrapEach = seVar != null && targets.size() > 1;
    for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
      assignFromBigDecimal(
          target.ref(), target.item(), expr, target.rounded(), seVar, wrapEach, indent);
    }
  }

  private void assignFloatToTargets(
      String fltExpr,
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets,
      String seVar,
      int indent) {
    String expr = fltExpr;
    if (targets.size() > 1) {
      String tmp = em.nextTemp();
      em.line(indent, "float " + tmp + " = " + fltExpr + ";");
      expr = tmp;
    }
    boolean wrapEach = seVar != null && targets.size() > 1;
    for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
      assignFromFloat(target.ref(), target.item(), expr, target.rounded(), seVar, wrapEach, indent);
    }
  }

  private void assignDoubleToTargets(
      String dblExpr,
      List<JavaCodeGenerator.Emitter.ResolvedTarget> targets,
      String seVar,
      int indent) {
    String expr = dblExpr;
    if (targets.size() > 1) {
      String tmp = em.nextTemp();
      em.line(indent, "double " + tmp + " = " + dblExpr + ";");
      expr = tmp;
    }
    boolean wrapEach = seVar != null && targets.size() > 1;
    for (JavaCodeGenerator.Emitter.ResolvedTarget target : targets) {
      assignFromDouble(
          target.ref(), target.item(), expr, target.rounded(), seVar, wrapEach, indent);
    }
  }

  private void emitCorrespondingArithPair(
      ResolvedDataItem src,
      String srcOff,
      ResolvedDataItem dst,
      String dstOff,
      boolean isAdd,
      boolean rounded,
      String seVar,
      boolean wrapEach,
      int indent) {
    String srcRead = em.emitReadAtOffset(src, srcOff);
    String dstRead = em.emitReadAtOffset(dst, dstOff);
    if (src.isFloatingPoint() || dst.isFloatingPoint()) {
      boolean useDouble =
          src.javaType() == JavaTypeKind.DOUBLE || dst.javaType() == JavaTypeKind.DOUBLE;
      String op = isAdd ? " + " : " - ";
      if (!useDouble) {
        String srcF =
            src.javaType() == JavaTypeKind.BIG_DECIMAL
                ? srcRead + ".floatValue()"
                : (src.javaType() == JavaTypeKind.FLOAT ? srcRead : "((float) " + srcRead + ")");
        String dstF =
            dst.javaType() == JavaTypeKind.BIG_DECIMAL
                ? dstRead + ".floatValue()"
                : (dst.javaType() == JavaTypeKind.FLOAT ? dstRead : "((float) " + dstRead + ")");
        String fit = fitFromFloat(dst, "(" + dstF + op + srcF + ")", rounded, seVar != null);
        emitTargetAssignment(em.emitWriteStmtAtOffset(dst, dstOff, fit), seVar, wrapEach, indent);
      } else {
        String srcD =
            src.javaType() == JavaTypeKind.BIG_DECIMAL
                ? srcRead + ".doubleValue()"
                : "((double) " + srcRead + ")";
        String dstD =
            dst.javaType() == JavaTypeKind.BIG_DECIMAL
                ? dstRead + ".doubleValue()"
                : "((double) " + dstRead + ")";
        String fit = fitFromDouble(dst, "(" + dstD + op + srcD + ")", rounded, seVar != null);
        emitTargetAssignment(em.emitWriteStmtAtOffset(dst, dstOff, fit), seVar, wrapEach, indent);
      }
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String srcBd =
          src.javaType() == JavaTypeKind.BIG_DECIMAL
              ? srcRead
              : "BigDecimal.valueOf(" + srcRead + ")";
      String dstBd =
          dst.javaType() == JavaTypeKind.BIG_DECIMAL
              ? dstRead
              : "BigDecimal.valueOf(" + dstRead + ")";
      String expr = isAdd ? dstBd + ".add(" + srcBd + ")" : dstBd + ".subtract(" + srcBd + ")";
      String fit = fitFromBigDecimal(dst, expr, rounded, seVar != null);
      emitTargetAssignment(em.emitWriteStmtAtOffset(dst, dstOff, fit), seVar, wrapEach, indent);
    }
  }

  void emitMoveGroupAlphaToTarget(
      String srcStr, IdentifierRef dstRef, ResolvedDataItem dst, int indent) {
    emitMoveGroupAlphaToTarget(srcStr, dstRef, dst, false, indent);
  }

  void emitMoveGroupAlphaToTarget(
      String srcStr, IdentifierRef dstRef, ResolvedDataItem dst, boolean rawBytes, int indent) {
    emitMoveGroupAlphaToTargetAtOffset(
        srcStr, dst, em.emitOffsetExpr(dst, dstRef.subscripts()), rawBytes, indent);
  }

  void emitMoveGroupAlphaToTargetAtOffset(
      String srcStr, ResolvedDataItem dst, String dstOff, int indent) {
    emitMoveGroupAlphaToTargetAtOffset(srcStr, dst, dstOff, false, indent);
  }

  void emitMoveGroupAlphaToTargetAtOffset(
      String srcStr, ResolvedDataItem dst, String dstOff, boolean rawBytes, int indent) {
    if (dst.isJustifiedRight()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(
              dst, dstOff, "CblData.fixAlphaRight(" + srcStr + ", " + dst.length() + ")"));
    } else if (dst.isBufferBacked()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      if (rawBytes) {
        em.line(
            indent,
            "CblCodec.putRawAlpha("
                + em.bufExpr(dst)
                + ", "
                + dstOff
                + ", "
                + em.emitGroupEffectiveByteLengthExpr(dst, true)
                + ", "
                + srcStr
                + ", "
                + em.encodingExpr()
                + ".spaceByte());");
      } else {
        em.line(
            indent,
            "CblCodec.putAlpha("
                + em.bufExpr(dst)
                + ", "
                + dstOff
                + ", "
                + em.emitGroupEffectiveByteLengthExpr(dst, true)
                + ", "
                + srcStr
                + ", "
                + em.encodingExpr()
                + ");");
      }
    } else if (dst.isString()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.line(
          indent,
          em.plainFieldExpr(dst) + " = CblData.fixAlpha(" + srcStr + ", " + dst.length() + ");");
    } else {
      // Group/alphanumeric MOVE to PLAIN numeric: copy raw left-aligned space-padded bytes
      // into a temporary storage buffer and decode using the exact storage codec for dst.
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      String tmpBuf = em.nextTemp();
      int byteLen = dst.storageByteLength();
      em.line(indent, "byte[] " + tmpBuf + " = new byte[" + byteLen + "];");
      if (rawBytes) {
        em.line(
            indent,
            "CblCodec.putRawAlpha("
                + tmpBuf
                + ", 0, "
                + byteLen
                + ", "
                + srcStr
                + ", "
                + em.encodingExpr()
                + ".spaceByte());");
      } else {
        em.line(
            indent,
            "CblCodec.putAlpha("
                + tmpBuf
                + ", 0, "
                + byteLen
                + ", "
                + srcStr
                + ", "
                + em.encodingExpr()
                + ");");
      }
      em.line(indent, em.emitWriteStmtAtOffset(dst, "0", em.emitBufferReadExpr(dst, tmpBuf, "0")));
    }
  }

  private static int arithmeticScale(ResolvedDataItem item) {
    if (item.javaType() == JavaTypeKind.STRING) {
      return item.ast().pic().fractionalDigits();
    }
    if (item.scalingPositions() > 0) {
      return -item.scalingPositions();
    }
    return item.fractionalDigits();
  }

  String fitFromBigDecimal(
      ResolvedDataItem target, String bdExpr, boolean rounded, boolean checkOverflow) {
    if (target.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      String val;
      if (checkOverflow) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        val =
            "CblData.checkFixDec("
                + bdExpr
                + ", "
                + target.ast().pic().integerDigits()
                + ", "
                + target.ast().pic().fractionalDigits()
                + ", "
                + target.ast().pic().signed()
                + ", "
                + rounded
                + ")";
      } else if (rounded) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        val =
            "CblData.fixDecRound("
                + bdExpr
                + ", "
                + target.ast().pic().integerDigits()
                + ", "
                + target.ast().pic().fractionalDigits()
                + ", "
                + target.ast().pic().signed()
                + ")";
      } else {
        val = bdExpr;
      }
      return "CblEdit.formatNumericEdited("
          + val
          + ", "
          + CodegenHelpers.escapeJavaString(target.effectiveEditMask())
          + ", "
          + target.isBlankWhenZero()
          + ")";
    }
    if (checkOverflow) {
      // Size-error arithmetic uses decimal PIC bounds even for COMP-5.
      return switch (target.javaType()) {
        case LONG -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          if (target.scalingPositions() > 0) {
            yield "CblData.checkFixScaledDec("
                + bdExpr
                + ", "
                + target.storageDigits()
                + ", "
                + target.scalingPositions()
                + ", "
                + target.signed()
                + ", "
                + rounded
                + ").longValue()";
          }
          yield "CblData.checkDecToLong("
              + bdExpr
              + ", "
              + target.integerDigits()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        case BIG_DECIMAL -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          if (target.scalingPositions() != 0) {
            yield "CblData.checkFixScaledDec("
                + bdExpr
                + ", "
                + target.storageDigits()
                + ", "
                + target.scalingPositions()
                + ", "
                + target.signed()
                + ", "
                + rounded
                + ")";
          }
          yield "CblData.checkFixDec("
              + bdExpr
              + ", "
              + target.integerDigits()
              + ", "
              + target.fractionalDigits()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        case FLOAT -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          yield "CblData.checkFloat((" + bdExpr + ").floatValue())";
        }
        case DOUBLE -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          yield "CblData.checkDouble((" + bdExpr + ").doubleValue())";
        }
        case STRING, INT, OBJECT_REF ->
            throw new IllegalArgumentException(
                "Cannot assign numeric result to target: " + target.cobolName());
      };
    }
    return switch (target.javaType()) {
      case LONG -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (target.isComp5()) {
          yield "CblData.decToComp5Long("
              + bdExpr
              + ", "
              + target.comp5ByteWidth()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        if (target.scalingPositions() > 0) {
          yield "CblData.fixScaledDec("
              + bdExpr
              + ", "
              + target.storageDigits()
              + ", "
              + target.scalingPositions()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ").longValue()";
        }
        long mod = CodegenHelpers.pow10Long(target.integerDigits());
        String fn = rounded ? "CblData.decToLongRound" : "CblData.decToLong";
        yield fn + "(" + bdExpr + ", " + mod + "L, " + target.signed() + ")";
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (target.isComp5()) {
          yield "CblData.fixComp5Dec("
              + bdExpr
              + ", "
              + target.comp5ByteWidth()
              + ", "
              + target.fractionalDigits()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        if (target.scalingPositions() != 0) {
          yield "CblData.fixScaledDec("
              + bdExpr
              + ", "
              + target.storageDigits()
              + ", "
              + target.scalingPositions()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        String fn = rounded ? "CblData.fixDecRound" : "CblData.fixDec";
        yield fn
            + "("
            + bdExpr
            + ", "
            + target.integerDigits()
            + ", "
            + target.fractionalDigits()
            + ", "
            + target.signed()
            + ")";
      }
      case FLOAT -> "(" + bdExpr + ").floatValue() + 0.0f";
      case DOUBLE -> "(" + bdExpr + ").doubleValue() + 0.0d";
      case STRING, INT, OBJECT_REF ->
          throw new IllegalArgumentException(
              "Cannot assign numeric result to target: " + target.cobolName());
    };
  }

  void assignFromFloat(
      IdentifierRef targetRef,
      ResolvedDataItem target,
      String fltExpr,
      boolean rounded,
      String seVar,
      boolean wrapEach,
      int indent) {
    String fitted = fitFromFloat(target, fltExpr, rounded, seVar != null);
    emitTargetAssignment(em.emitWriteStmt(targetRef, fitted), seVar, wrapEach, indent);
  }

  String fitFromFloat(
      ResolvedDataItem target, String fltExpr, boolean rounded, boolean checkOverflow) {
    if (target.javaType() == JavaTypeKind.FLOAT) {
      if (checkOverflow) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        return "CblData.checkFloat(" + fltExpr + ")";
      }
      return "(" + fltExpr + ") + 0.0f";
    }
    if (target.javaType() == JavaTypeKind.DOUBLE) {
      if (checkOverflow) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        return "CblData.checkDouble((double) (" + fltExpr + "))";
      }
      return "((double) (" + fltExpr + ")) + 0.0d";
    }
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    return fitFromBigDecimal(target, "CblData.floatToDec(" + fltExpr + ")", rounded, checkOverflow);
  }

  String fitFromDouble(
      ResolvedDataItem target, String dblExpr, boolean rounded, boolean checkOverflow) {
    if (target.isComp5() || target.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      return fitFromBigDecimal(
          target, "CblData.doubleToDec(" + dblExpr + ")", rounded, checkOverflow);
    }
    if (checkOverflow) {
      return switch (target.javaType()) {
        case LONG -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          if (target.scalingPositions() > 0) {
            yield "CblData.checkFixScaledDec(CblData.doubleToDec("
                + dblExpr
                + "), "
                + target.storageDigits()
                + ", "
                + target.scalingPositions()
                + ", "
                + target.signed()
                + ", "
                + rounded
                + ").longValue()";
          }
          yield "CblData.checkDecToLong(CblData.doubleToDec("
              + dblExpr
              + "), "
              + target.integerDigits()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        case BIG_DECIMAL -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          if (target.scalingPositions() != 0) {
            yield "CblData.checkFixScaledDec(CblData.doubleToDec("
                + dblExpr
                + "), "
                + target.storageDigits()
                + ", "
                + target.scalingPositions()
                + ", "
                + target.signed()
                + ", "
                + rounded
                + ")";
          }
          yield "CblData.checkFixDec(CblData.doubleToDec("
              + dblExpr
              + "), "
              + target.integerDigits()
              + ", "
              + target.fractionalDigits()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        case FLOAT -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          yield "CblData.checkFloat((float) (" + dblExpr + "))";
        }
        case DOUBLE -> {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          yield "CblData.checkDouble(" + dblExpr + ")";
        }
        case STRING, INT, OBJECT_REF ->
            throw new IllegalArgumentException(
                "Cannot assign numeric result to target: " + target.cobolName());
      };
    }
    return switch (target.javaType()) {
      case LONG -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (target.scalingPositions() > 0) {
          yield "CblData.fixScaledDec(CblData.doubleToDec("
              + dblExpr
              + "), "
              + target.storageDigits()
              + ", "
              + target.scalingPositions()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ").longValue()";
        }
        long mod = CodegenHelpers.pow10Long(target.integerDigits());
        String fn = rounded ? "CblData.decToLongRound" : "CblData.decToLong";
        yield fn + "(CblData.doubleToDec(" + dblExpr + "), " + mod + "L, " + target.signed() + ")";
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (target.scalingPositions() != 0) {
          yield "CblData.fixScaledDec(CblData.doubleToDec("
              + dblExpr
              + "), "
              + target.storageDigits()
              + ", "
              + target.scalingPositions()
              + ", "
              + target.signed()
              + ", "
              + rounded
              + ")";
        }
        String fn = rounded ? "CblData.fixDecRound" : "CblData.fixDec";
        yield fn
            + "(CblData.doubleToDec("
            + dblExpr
            + "), "
            + target.integerDigits()
            + ", "
            + target.fractionalDigits()
            + ", "
            + target.signed()
            + ")";
      }
      case FLOAT -> "(float) (" + dblExpr + ") + 0.0f";
      case DOUBLE -> "(" + dblExpr + ") + 0.0d";
      case STRING, INT, OBJECT_REF ->
          throw new IllegalArgumentException(
              "Cannot assign numeric result to target: " + target.cobolName());
    };
  }

  void assignFromBigDecimal(
      IdentifierRef ref,
      ResolvedDataItem target,
      String bdExpr,
      boolean rounded,
      String seVar,
      boolean wrapPerTarget,
      int indent) {
    String fit = fitFromBigDecimal(target, bdExpr, rounded, seVar != null);
    emitTargetAssignment(em.emitWriteStmt(ref, fit), seVar, wrapPerTarget, indent);
  }

  void assignFromDouble(
      IdentifierRef ref,
      ResolvedDataItem target,
      String dblExpr,
      boolean rounded,
      String seVar,
      boolean wrapPerTarget,
      int indent) {
    String fit = fitFromDouble(target, dblExpr, rounded, seVar != null);
    emitTargetAssignment(em.emitWriteStmt(ref, fit), seVar, wrapPerTarget, indent);
  }

  void emitAccept(AcceptStmt stmt, int indent) {
    IdentifierRef targetRef = stmt.target();
    ResolvedDataItem target = em.resolve(targetRef);
    if (stmt.source() == AcceptSource.STDIN
        || stmt.source() == AcceptSource.COMMAND_LINE
        || stmt.source() == AcceptSource.ENVIRONMENT_VALUE
        || stmt.source() == AcceptSource.ENVIRONMENT) {
      String rawExpr =
          switch (stmt.source()) {
            case STDIN -> "_cblCtx.console().readLine()";
            case COMMAND_LINE -> "_cblCtx.commandLine()";
            case ENVIRONMENT_VALUE -> "_cblCtx.getEnvironmentValue()";
            case ENVIRONMENT ->
                "_cblCtx.getEnvironmentValue("
                    + em.stringTableEmitter.emitStringOperand(stmt.environmentName())
                    + ")";
            default -> throw new IllegalStateException("Unreachable");
          };
      if (targetRef.hasRefMod()) {
        em.line(indent, em.emitWriteStmt(targetRef, rawExpr));
      } else if (target.isString() && !target.isNumericEdited()) {
        emitMoveStringExprToTarget(
            rawExpr, target, em.emitOffsetExpr(target, targetRef.subscripts()), indent);
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        assignFromBigDecimal(
            targetRef, target, "CblData.parseDec(" + rawExpr + ")", false, null, false, indent);
      }
      return;
    }

    em.useImport(JavaCodeGenerator.IMPORT_CBL_CONSOLE);
    String callExpr =
        switch (stmt.source()) {
          case DATE -> "CblConsole.acceptDate()";
          case DATE_YYYYMMDD -> "CblConsole.acceptDateYyyymmdd()";
          case DAY -> "CblConsole.acceptDay()";
          case DAY_YYYYDDD -> "CblConsole.acceptDayYyyyddd()";
          case DAY_OF_WEEK -> "CblConsole.acceptDayOfWeek()";
          case TIME -> "CblConsole.acceptTime()";
          case STDIN, COMMAND_LINE, ENVIRONMENT_VALUE, ENVIRONMENT ->
              throw new IllegalStateException("Unreachable");
        };
    int conceptualWidth =
        switch (stmt.source()) {
          case DATE -> 6;
          case DATE_YYYYMMDD, TIME -> 8;
          case DAY -> 5;
          case DAY_YYYYDDD -> 7;
          case DAY_OF_WEEK -> 1;
          case STDIN, COMMAND_LINE, ENVIRONMENT_VALUE, ENVIRONMENT ->
              throw new IllegalStateException("Unreachable");
        };

    if (targetRef.hasRefMod()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.line(
          indent,
          em.emitWriteStmt(
              targetRef,
              "CblData.intToAlpha("
                  + callExpr
                  + ", "
                  + conceptualWidth
                  + ", "
                  + conceptualWidth
                  + ")"));
      return;
    }

    if (target.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      em.line(
          indent,
          em.emitWriteStmt(
              targetRef,
              "CblEdit.formatNumericEdited("
                  + callExpr
                  + ", "
                  + CodegenHelpers.escapeJavaString(target.effectiveEditMask())
                  + ", "
                  + target.isBlankWhenZero()
                  + ")"));
      return;
    }

    switch (target.javaType()) {
      case STRING -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        int rawWidth =
            (target.isAlphanumericEdited() || target.isJustifiedRight())
                ? conceptualWidth
                : target.length();
        String strExpr =
            "CblData.intToAlpha(" + callExpr + ", " + conceptualWidth + ", " + rawWidth + ")";
        if (target.isAlphanumericEdited()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef,
                  "CblEdit.formatAlphanumericEdited("
                      + strExpr
                      + ", "
                      + CodegenHelpers.escapeJavaString(target.effectiveEditMask())
                      + ")"));
        } else if (target.isJustifiedRight()) {
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef, "CblData.fixAlphaRight(" + strExpr + ", " + target.length() + ")"));
        } else {
          em.line(indent, em.emitWriteStmt(targetRef, strExpr));
        }
      }
      case LONG -> {
        if (target.isComp5()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef,
                  "CblData.fixComp5Long("
                      + callExpr
                      + ", "
                      + target.comp5ByteWidth()
                      + ", "
                      + target.signed()
                      + ")"));
        } else if (target.scalingPositions() > 0) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef,
                  "CblData.fixScaledLong("
                      + callExpr
                      + ", "
                      + target.storageDigits()
                      + ", "
                      + target.scalingPositions()
                      + ", "
                      + target.signed()
                      + ")"));
        } else if (conceptualWidth <= target.integerDigits()) {
          em.line(indent, em.emitWriteStmt(targetRef, callExpr));
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef,
                  "CblData.fixLong(" + callExpr + ", " + mod + "L, " + target.signed() + ")"));
        }
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        String bdExpr = "BigDecimal.valueOf(" + callExpr + ")";
        if (!target.isComp5()
            && target.scalingPositions() == 0
            && conceptualWidth <= target.integerDigits()
            && target.fractionalDigits() == 0) {
          em.line(indent, em.emitWriteStmt(targetRef, bdExpr));
        } else {
          em.line(
              indent, em.emitWriteStmt(targetRef, fitFromBigDecimal(target, bdExpr, false, false)));
        }
      }
      case FLOAT, DOUBLE -> em.line(indent, em.emitWriteStmt(targetRef, callExpr));
      case INT -> em.line(indent, em.emitWriteStmt(targetRef, "(int) (" + callExpr + ")"));
    }
  }

  void emitSet(SetStmt stmt, int indent) {
    switch (stmt) {
      case SetStmt.ToTrue toTrue -> {
        for (IdentifierRef target : toTrue.targets()) {
          ResolvedRef resolved = em.resolveRef(target);
          ResolvedConditionName cond = ((ResolvedRef.ConditionNameRef) resolved).conditionName();
          Literal firstVal = cond.values().getFirst().low();
          ResolvedDataItem parent = cond.parent();
          String offExpr = em.emitOffsetExpr(parent, target.subscripts());
          if (parent.isAlphanumericEdited()) {
            // Level-88 VALUE clauses on alphanumeric-edited items store the already-edited text.
            String rawVal =
                switch (firstVal) {
                  case StringLiteral str ->
                      CodegenHelpers.fitStringLiteralExpr(str.value(), parent.length());
                  case FigurativeLiteral fig -> em.emitFigurativeForWidth(fig, parent.length());
                  default ->
                      throw new IllegalArgumentException(
                          "Incompatible level-88 literal for alphanumeric-edited parent: "
                              + parent.cobolName());
                };
            em.line(indent, em.emitWriteStmtAtOffset(parent, offExpr, rawVal));
          } else {
            emitMoveFromLiteral(firstVal, parent, offExpr, indent);
          }
        }
      }
      case SetStmt.ToValue toValue -> {
        boolean isObjSet =
            (toValue.value() instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL)
                || (toValue.value() instanceof IdentifierRef idRef
                    && em.resolveRef(idRef)
                        instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                    && item.isObjectRef());
        if (isObjSet) {
          String srcExpr =
              toValue.value() instanceof FigurativeLiteral
                  ? "null"
                  : em.emitRead((IdentifierRef) toValue.value());
          for (IdentifierRef target : toValue.targets()) {
            em.line(indent, em.emitWriteStmt(target, srcExpr));
          }
          break;
        }
        String srcLong = emitIntegerOperandAsLong(toValue.value());
        if (toValue.targets().size() > 1) {
          String tmp = em.nextTemp();
          em.line(indent, "long " + tmp + " = " + srcLong + ";");
          srcLong = tmp;
        }
        for (IdentifierRef target : toValue.targets()) {
          ResolvedRef tRef = em.resolveRef(target);
          if (tRef instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            em.line(indent, em.indexFieldExpr(idx) + " = (int) (" + srcLong + ");");
          } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (item.isUsageIndex()) {
              em.line(indent, em.emitWriteStmt(target, "(int) (" + srcLong + ")"));
            } else if (item.javaType() == JavaTypeKind.LONG) {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              if (item.isComp5()) {
                em.line(
                    indent,
                    em.emitWriteStmt(
                        target,
                        "CblData.fixComp5Long("
                            + srcLong
                            + ", "
                            + item.comp5ByteWidth()
                            + ", "
                            + item.signed()
                            + ")"));
              } else if (item.scalingPositions() > 0) {
                em.line(
                    indent,
                    em.emitWriteStmt(
                        target,
                        "CblData.fixScaledLong("
                            + srcLong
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
                        target,
                        "CblData.fixLong(" + srcLong + ", " + mod + "L, " + item.signed() + ")"));
              }
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
              assignFromBigDecimal(
                  target, item, "BigDecimal.valueOf(" + srcLong + ")", false, null, false, indent);
            }
          }
        }
      }
      case SetStmt.UpDownBy upDown -> {
        String deltaLong = emitIntegerOperandAsLong(upDown.delta());
        String deltaExpr = "(int) (" + deltaLong + ")";
        if (upDown.targets().size() > 1) {
          String tmp = em.nextTemp();
          em.line(indent, "int " + tmp + " = " + deltaExpr + ";");
          deltaExpr = tmp;
        }
        String op = upDown.up() ? " += " : " -= ";
        String arithOp = upDown.up() ? " + " : " - ";
        for (IdentifierRef target : upDown.targets()) {
          ResolvedRef tRef = em.resolveRef(target);
          if (tRef instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            em.line(indent, em.indexFieldExpr(idx) + op + deltaExpr + ";");
          } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
              && item.isUsageIndex()) {
            em.line(
                indent,
                em.emitWriteStmt(target, "(" + em.emitRead(target) + arithOp + deltaExpr + ")"));
          }
        }
      }
    }
  }

  String emitIntegerOperandAsLong(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = em.resolveRef(ref);
        if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
          yield "((long) " + em.indexFieldExpr(idx) + ")";
        }
        ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
        if (item.isUsageIndex()) {
          yield "((long) " + em.emitRead(ref) + ")";
        }
        yield em.emitReadAsLong(item, em.emitOffsetExpr(item, ref.subscripts()));
      }
      case NumericLiteral num -> CblData.clampToLong(num.value()) + "L";
      case FigurativeLiteral ignored -> "0L";
      case StringLiteral ignored ->
          throw new IllegalArgumentException("Expected integer operand in SET");
      case FunctionCall fn -> em.controlFlowExprEmitter.emitNumericFunctionAsLong(fn);
    };
  }

  private record ReplacingSnapshot(
      ResolvedDataItem srcItem,
      String srcExpr,
      boolean srcRefMod,
      Literal lit,
      String fnNumericExpr,
      String fnAlphaExpr) {}

  void emitInitialize(InitializeStmt stmt, int indent) {
    Map<DataCategory, ReplacingSnapshot> replacing = new EnumMap<>(DataCategory.class);
    for (InitializeStmt.ReplacingClause clause : stmt.replacing()) {
      switch (clause.value()) {
        case IdentifierRef valRef -> {
          ResolvedDataItem srcItem = em.resolve(valRef);
          boolean srcRefMod = valRef.hasRefMod();
          String tmp = em.nextTemp();
          String typeName = srcRefMod ? "String" : em.javaTypeName(srcItem.javaType());
          em.line(indent, typeName + " " + tmp + " = " + em.emitRead(valRef) + ";");
          replacing.put(
              clause.category(), new ReplacingSnapshot(srcItem, tmp, srcRefMod, null, null, null));
        }
        case Literal lit ->
            replacing.put(
                clause.category(), new ReplacingSnapshot(null, null, false, lit, null, null));
        case FunctionCall fn -> {
          if (em.controlFlowExprEmitter.isFunctionNumeric(fn)) {
            em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
            String tmp = em.nextTemp();
            em.line(
                indent,
                "BigDecimal "
                    + tmp
                    + " = "
                    + em.controlFlowExprEmitter.emitNumericFunctionAsBigDecimal(fn)
                    + ";");
            replacing.put(
                clause.category(), new ReplacingSnapshot(null, null, false, null, tmp, null));
          } else {
            String tmp = em.nextTemp();
            em.line(
                indent,
                "String "
                    + tmp
                    + " = "
                    + em.controlFlowExprEmitter.emitAlphaFunctionCall(fn)
                    + ";");
            replacing.put(
                clause.category(), new ReplacingSnapshot(null, null, false, null, null, tmp));
          }
        }
      }
    }

    for (IdentifierRef targetRef : stmt.targets()) {
      ResolvedDataItem target = em.resolve(targetRef);
      String baseOff = em.emitOffsetExpr(target, targetRef.subscripts());
      if (target.isBufferBacked()
          && (!targetRef.subscripts().isEmpty() || target.isVariablyLocated())) {
        String offVar = em.nextTemp();
        em.line(indent, "int " + offVar + " = " + baseOff + ";");
        baseOff = offVar;
      }
      boolean numericInitialized =
          replacing.isEmpty() || replacing.containsKey(DataCategory.NUMERIC);
      Map<OccursDimension, String> odoLimitVars = new IdentityHashMap<>();
      snapshotInitializeOdoLimits(target, target, odoLimitVars, numericInitialized, indent);
      emitInitializeNode(target, target, baseOff, replacing, odoLimitVars, indent, 0, false);
    }
  }

  private void snapshotInitializeOdoLimits(
      ResolvedDataItem rootTarget,
      ResolvedDataItem item,
      Map<OccursDimension, String> odoLimitVars,
      boolean numericInitialized,
      int indent) {
    if (!item.isGroup()) {
      return;
    }
    for (ResolvedDataItem child : item.children()) {
      if (child.isRedefines()) {
        continue;
      }
      if (child.ast().occurs() != null) {
        OccursDimension dim = child.dimensions().getLast();
        boolean internal =
            dim.dependingOnItem() != null
                && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootTarget, dim.dependingOnItem());
        if (dim.isVariable()
            && dim.dependingOnItem() != null
            && (!internal || !numericInitialized)
            && !odoLimitVars.containsKey(dim)) {
          String limVar = em.nextTemp();
          em.line(indent, "int " + limVar + " = " + em.emitOccursLimitExpr(dim) + ";");
          odoLimitVars.put(dim, limVar);
        }
      }
      if (child.isGroup()) {
        snapshotInitializeOdoLimits(rootTarget, child, odoLimitVars, numericInitialized, indent);
      }
    }
  }

  private void emitInitializeNode(
      ResolvedDataItem rootTarget,
      ResolvedDataItem item,
      String offExpr,
      Map<DataCategory, ReplacingSnapshot> replacing,
      Map<OccursDimension, String> odoLimitVars,
      int indent,
      int loopDepth,
      boolean insideVariableElementTable) {
    if (!item.isGroup()) {
      if (item.isUsageIndex() || item.isObjectRef()) {
        return;
      }
      ReplacingSnapshot snap = replacing.get(item.category());
      if (snap != null) {
        if (snap.srcItem() != null) {
          if (!snap.srcRefMod() && snap.srcItem().isGroup()) {
            emitMoveGroupAlphaToTargetAtOffset(snap.srcExpr(), item, offExpr, indent);
          } else {
            emitMoveFromItem(
                snap.srcItem(), snap.srcExpr(), snap.srcRefMod(), item, offExpr, indent);
          }
        } else if (snap.fnNumericExpr() != null) {
          if (item.isNumeric() || item.isNumericEdited()) {
            em.line(
                indent,
                em.emitWriteStmtAtOffset(
                    item, offExpr, fitFromBigDecimal(item, snap.fnNumericExpr(), false, false)));
          } else {
            emitMoveStringExprToTarget(
                snap.fnNumericExpr() + ".abs().toPlainString()", item, offExpr, indent);
          }
        } else if (snap.fnAlphaExpr() != null) {
          emitMoveStringExprToTarget(snap.fnAlphaExpr(), item, offExpr, indent);
        } else {
          emitMoveFromLiteral(snap.lit(), item, offExpr, indent);
        }
      } else if (replacing.isEmpty()) {
        Literal defLit =
            (item.isNumeric() || item.isNumericEdited())
                ? new FigurativeLiteral(FigurativeKind.ZERO, item.ast().span())
                : new FigurativeLiteral(FigurativeKind.SPACE, item.ast().span());
        emitMoveFromLiteral(defLit, item, offExpr, indent);
      }
      return;
    }

    for (ResolvedDataItem child : item.children()) {
      if (child.isRedefines() || (child.isFiller() && !child.isGroup())) {
        continue;
      }
      String childBaseOff =
          child.relativeOffsetExpr().isConstant()
              ? JavaCodeGenerator.Emitter.addOffset(offExpr, child.byteOffset() - item.byteOffset())
              : JavaCodeGenerator.Emitter.addOffsetExpr(
                  offExpr, em.emitLengthExpr(child.relativeOffsetExpr(), odoLimitVars, null));
      if (child.ast().occurs() != null) {
        OccursDimension dim = child.dimensions().getLast();
        String idxVar = "_i" + loopDepth;
        boolean boundToActive =
            dim.isVariable()
                && (JavaCodeGenerator.Emitter.hasVariablyLocatedSiblingAfter(child)
                    || insideVariableElementTable);
        String limitExpr;
        if (odoLimitVars.containsKey(dim)) {
          limitExpr = odoLimitVars.get(dim);
        } else if (!boundToActive
            && dim.dependingOnItem() != null
            && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootTarget, dim.dependingOnItem())) {
          limitExpr = String.valueOf(dim.maxTimes());
        } else {
          limitExpr = em.emitOccursLimitExpr(dim);
        }
        String strideExpr = em.emitElementStrideExpr(dim, odoLimitVars, null);
        em.line(
            indent,
            "for (int " + idxVar + " = 0; " + idxVar + " < " + limitExpr + "; " + idxVar + "++) {");
        String elemOff =
            JavaCodeGenerator.Emitter.addOffsetExpr(
                childBaseOff,
                strideExpr.equals("1") ? idxVar : "(" + idxVar + " * " + strideExpr + ")");
        emitInitializeNode(
            rootTarget,
            child,
            elemOff,
            replacing,
            odoLimitVars,
            indent + 1,
            loopDepth + 1,
            insideVariableElementTable || dim.hasVariableElementLength());
        em.line(indent, "}");
      } else {
        emitInitializeNode(
            rootTarget,
            child,
            childBaseOff,
            replacing,
            odoLimitVars,
            indent,
            loopDepth,
            insideVariableElementTable);
      }
    }
  }

  private record CorrespondingOffsets(String[] srcOffs, String[] dstOffs) {}

  private CorrespondingOffsets snapshotCorrespondingOffsets(
      List<AnalyzedProgram.CorrespondingPair> pairs,
      int startIdx,
      int endIdx,
      IdentifierRef srcRef,
      ResolvedDataItem srcGroup,
      String srcBaseVar,
      IdentifierRef dstRef,
      ResolvedDataItem dstGroup,
      String dstBaseVar,
      int indent) {
    int count = endIdx - startIdx;
    String[] srcOffs = new String[count];
    String[] dstOffs = new String[count];
    // Snapshot variably located offsets before mutating any pair in this receiver group so an
    // earlier pair updating an ODO object cannot shift subsequent pair locations mid-statement.
    for (int i = 0; i < count; i++) {
      AnalyzedProgram.CorrespondingPair pair = pairs.get(startIdx + i);
      boolean srcDynamic =
          srcBaseVar != null
              ? !pair.source().isFixedOffsetFrom(srcGroup)
              : pair.source().isVariablyLocated();
      String srcExpr =
          srcBaseVar != null
              ? (pair.source().isFixedOffsetFrom(srcGroup)
                  ? JavaCodeGenerator.Emitter.addOffset(
                      srcBaseVar, pair.source().byteOffset() - srcGroup.byteOffset())
                  : JavaCodeGenerator.Emitter.addOffsetExpr(
                      srcBaseVar, em.emitPathOffsetExpr(srcGroup, pair.source())))
              : em.emitOffsetExpr(pair.source(), srcRef.subscripts());
      if (srcDynamic && pair.source().isBufferBacked()) {
        String tmp = em.nextTemp();
        em.line(indent, "int " + tmp + " = " + srcExpr + ";");
        srcOffs[i] = tmp;
      } else {
        srcOffs[i] = srcExpr;
      }

      boolean dstDynamic =
          dstBaseVar != null
              ? !pair.target().isFixedOffsetFrom(dstGroup)
              : pair.target().isVariablyLocated();
      String dstExpr =
          dstBaseVar != null
              ? (pair.target().isFixedOffsetFrom(dstGroup)
                  ? JavaCodeGenerator.Emitter.addOffset(
                      dstBaseVar, pair.target().byteOffset() - dstGroup.byteOffset())
                  : JavaCodeGenerator.Emitter.addOffsetExpr(
                      dstBaseVar, em.emitPathOffsetExpr(dstGroup, pair.target())))
              : em.emitOffsetExpr(pair.target(), dstRef.subscripts());
      if (dstDynamic && pair.target().isBufferBacked()) {
        String tmp = em.nextTemp();
        em.line(indent, "int " + tmp + " = " + dstExpr + ";");
        dstOffs[i] = tmp;
      } else {
        dstOffs[i] = dstExpr;
      }
    }
    return new CorrespondingOffsets(srcOffs, dstOffs);
  }
}
