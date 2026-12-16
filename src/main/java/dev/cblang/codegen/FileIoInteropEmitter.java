package dev.cblang.codegen;

import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.Usage;
import dev.cblang.ast.WriteStmt;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.ResolvedAssign;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedInvoke;
import dev.cblang.semantic.ResolvedRef;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

final class FileIoInteropEmitter {
  private final JavaCodeGenerator.Emitter em;

  FileIoInteropEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  boolean emitInvoke(InvokeStmt stmt, int indent) {
    ResolvedInvoke resolved = em.program.resolvedInvoke(stmt);
    if (resolved == null) {
      return false;
    }
    if (resolved.usesRawTypes()) {
      em.usesRawTypes = true;
    }
    if (stmt.hasExceptionHandlers()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CONTROL_FLOW_SIGNAL);
      String okVar = em.nextTemp();
      String exVar = em.nextTemp();
      String sigVar = em.nextTemp();
      em.line(indent, "boolean " + okVar + " = false;");
      em.line(indent, "try {");
      emitInvokeBody(stmt, resolved, indent + 1);
      em.line(indent + 1, okVar + " = true;");
      em.line(indent, "} catch (Throwable " + exVar + ") {");
      em.line(indent + 1, "if (" + exVar + " instanceof CblControlFlowSignal " + sigVar + ") {");
      em.line(indent + 2, "throw " + sigVar + ";");
      em.line(indent + 1, "}");
      if (em.program.usesExceptionObject()) {
        em.line(indent + 1, "_cblExceptionObject = " + exVar + ";");
      }
      em.line(indent, "}");

      boolean hasOn = !stmt.onException().isEmpty();
      boolean hasNotOn = !stmt.notOnException().isEmpty();
      if (hasOn && hasNotOn) {
        em.line(indent, "if (" + okVar + ") {");
        boolean notTerm = em.emitStatements(stmt.notOnException(), indent + 1);
        em.line(indent, "} else {");
        boolean onTerm = em.emitStatements(stmt.onException(), indent + 1);
        em.line(indent, "}");
        return notTerm && onTerm;
      } else if (hasOn) {
        em.line(indent, "if (!" + okVar + ") {");
        em.emitStatements(stmt.onException(), indent + 1);
        em.line(indent, "}");
        return false;
      } else {
        em.line(indent, "if (" + okVar + ") {");
        em.emitStatements(stmt.notOnException(), indent + 1);
        em.line(indent, "}");
        return false;
      }
    }

    if (!resolved.throwsCheckedException()) {
      emitInvokeBody(stmt, resolved, indent);
      return false;
    }

    em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP_EXCEPTION);
    String reVar = em.nextTemp();
    em.line(indent, "try {");
    emitInvokeBody(stmt, resolved, indent + 1);
    em.line(indent, "} catch (RuntimeException " + reVar + ") {");
    em.line(indent + 1, "throw " + reVar + ";");
    if (resolved.throwsThrowable()) {
      String errVar = em.nextTemp();
      String thVar = em.nextTemp();
      em.line(indent, "} catch (Error " + errVar + ") {");
      em.line(indent + 1, "throw " + errVar + ";");
      em.line(indent, "} catch (Throwable " + thVar + ") {");
      em.line(indent + 1, "throw new CblInteropException(" + thVar + ");");
    } else {
      String chVar = em.nextTemp();
      em.line(indent, "} catch (Exception " + chVar + ") {");
      em.line(indent + 1, "throw new CblInteropException(" + chVar + ");");
    }
    em.line(indent, "}");
    return false;
  }

  private void emitInvokeBody(InvokeStmt stmt, ResolvedInvoke resolved, int indent) {
    List<String> argExprs = new ArrayList<>(resolved.args().size());
    List<String> copyBackStmts = new ArrayList<>();

    for (ResolvedInvoke.ResolvedInvokeArg rArg : resolved.args()) {
      if (rArg.copyBackBytes()) {
        IdentifierRef idRef = (IdentifierRef) rArg.astArg().operand();
        ResolvedDataItem item = em.resolve(idRef);
        em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
        String arrVar = em.nextTemp();
        if (item.isBufferBacked()) {
          String offVar = em.nextTemp();
          em.line(
              indent, "int " + offVar + " = " + em.emitOffsetExpr(item, idRef.subscripts()) + ";");
          String lenExpr = em.emitGroupEffectiveByteLengthExpr(item, true);
          if (em.isDynamicOdoGroup(item)) {
            String lenVar = em.nextTemp();
            em.line(indent, "int " + lenVar + " = " + lenExpr + ";");
            lenExpr = lenVar;
          }
          em.line(
              indent,
              "byte[] "
                  + arrVar
                  + " = CblInterop.sliceBytes("
                  + item.recordBuffer().javaFieldName()
                  + ", "
                  + offVar
                  + ", "
                  + lenExpr
                  + ");");
          copyBackStmts.add(
              "CblInterop.copyBackBytes("
                  + arrVar
                  + ", "
                  + item.recordBuffer().javaFieldName()
                  + ", "
                  + offVar
                  + ", "
                  + lenExpr
                  + ");");
        } else {
          em.line(
              indent,
              "byte[] " + arrVar + " = CblInterop.stringToBytes(" + em.emitRead(idRef) + ");");
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          copyBackStmts.add(
              em.emitWriteStmt(
                  idRef,
                  "CblData.fixAlpha(CblInterop.bytesToString("
                      + arrVar
                      + "), "
                      + item.length()
                      + ")"));
        }
        argExprs.add(arrVar);
      } else {
        argExprs.add(emitInvokeArgExpr(rArg));
      }
    }

    String joinedArgs;
    if (resolved.varArgs() && resolved.varArgComponentJavaTypeName() != null) {
      int fixed = resolved.fixedParamCount();
      int varArgCount = argExprs.size() - fixed;
      boolean packVarArgs =
          !resolved.directVarArgs()
              || (varArgCount == 1
                  && (resolved.args().get(fixed).marshalKind() == ResolvedInvoke.MarshalKind.NULL
                      || isArrayTypedInvokeArg(resolved.args().get(fixed))));
      if (packVarArgs) {
        List<String> finalArgs = new ArrayList<>(fixed + 1);
        for (int i = 0; i < fixed; i++) {
          finalArgs.add(argExprs.get(i));
        }
        String packCompType = resolveVarArgPackComponentType(resolved, fixed, varArgCount);
        StringBuilder varArgArr = new StringBuilder();
        varArgArr.append("new ").append(packCompType).append("[] {");
        for (int i = fixed; i < argExprs.size(); i++) {
          if (i > fixed) {
            varArgArr.append(", ");
          }
          varArgArr.append(argExprs.get(i));
        }
        varArgArr.append('}');
        finalArgs.add(varArgArr.toString());
        joinedArgs = String.join(", ", finalArgs);
      } else {
        joinedArgs = String.join(", ", argExprs);
      }
    } else {
      joinedArgs = String.join(", ", argExprs);
    }
    String callExpr =
        switch (resolved.kind()) {
          case CONSTRUCTOR -> "new " + resolved.ownerJavaTypeName() + "(" + joinedArgs + ")";
          case STATIC_METHOD ->
              resolved.ownerJavaTypeName() + "." + resolved.methodName() + "(" + joinedArgs + ")";
          case INSTANCE_METHOD ->
              em.emitRead(stmt.target()) + "." + resolved.methodName() + "(" + joinedArgs + ")";
        };

    if (stmt.returningTarget() != null) {
      String retVar = em.nextTemp();
      em.line(indent, resolved.returnJavaTypeName() + " " + retVar + " = " + callExpr + ";");
      for (String cb : copyBackStmts) {
        em.line(indent, cb);
      }
      emitInvokeReturnAssign(stmt.returningTarget(), resolved, retVar, indent);
    } else {
      em.line(indent, callExpr + ";");
      for (String cb : copyBackStmts) {
        em.line(indent, cb);
      }
    }
  }

  private String emitInvokeArgExpr(ResolvedInvoke.ResolvedInvokeArg rArg) {
    Operand op = rArg.astArg().operand();
    String expr =
        switch (rArg.marshalKind()) {
          case VOID -> throw new IllegalStateException("VOID argument marshalKind");
          case NULL -> "((" + rArg.targetJavaTypeName() + ") null)";
          case OBJECT_REF -> em.emitRead((IdentifierRef) op);
          case STRING, CHAR_SEQUENCE -> emitOperandAsString(op);
          case BYTES_FROM_GROUP -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            IdentifierRef idRef = (IdentifierRef) op;
            ResolvedDataItem item = em.resolve(idRef);
            if (item.isBufferBacked()) {
              yield "CblInterop.sliceBytes("
                  + item.recordBuffer().javaFieldName()
                  + ", "
                  + em.emitOffsetExpr(item, idRef.subscripts())
                  + ", "
                  + em.emitGroupEffectiveByteLengthExpr(item, false)
                  + ")";
            }
            yield "CblInterop.stringToBytes(" + em.emitRead(idRef) + ")";
          }
          case BYTES_FROM_ALPHA -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            yield "CblInterop.stringToBytes(" + emitOperandAsString(op) + ")";
          }
          case BYTE -> "((byte) (" + emitOperandAsLong(op) + "))";
          case SHORT -> "((short) (" + emitOperandAsLong(op) + "))";
          case INT -> "((int) (" + emitOperandAsLong(op) + "))";
          case LONG -> emitOperandAsLong(op);
          case BOOLEAN -> {
            String exactLong =
                em.controlFlowExprEmitter.tryEmitExactLong(new OperandExpr(op, op.span()));
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            if (exactLong != null) {
              yield "CblInterop.toBoolean(" + exactLong + ")";
            }
            yield "CblInterop.toBoolean(" + emitOperandAsBigDecimal(op) + ")";
          }
          case FLOAT -> em.controlFlowExprEmitter.toFloatExpr(op);
          case DOUBLE -> emitOperandAsDouble(op);
          case BIG_DECIMAL -> emitOperandAsBigDecimal(op);
        };
    return switch (rArg.marshalKind()) {
      case BYTE, SHORT, INT, LONG, BOOLEAN, FLOAT, DOUBLE ->
          isBoxedWrapperType(rArg.targetJavaTypeName())
              ? rArg.targetJavaTypeName() + ".valueOf(" + expr + ")"
              : expr;
      default -> expr;
    };
  }

  private String resolveVarArgPackComponentType(
      ResolvedInvoke resolved, int fixed, int varArgCount) {
    if (varArgCount == 1) {
      ResolvedInvoke.ResolvedInvokeArg single = resolved.args().get(fixed);
      if (single.marshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
          || single.marshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA) {
        return "byte[]";
      }
      if (single.marshalKind() == ResolvedInvoke.MarshalKind.OBJECT_REF
          && single.astArg().operand() instanceof IdentifierRef idRef) {
        ResolvedDataItem item = em.resolve(idRef);
        if (item.objectClassTypeName() != null && item.objectClassTypeName().endsWith("[]")) {
          return item.objectClassTypeName();
        }
      }
    }
    return resolved.varArgComponentJavaTypeName();
  }

  private boolean isArrayTypedInvokeArg(ResolvedInvoke.ResolvedInvokeArg rArg) {
    if (rArg.marshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
        || rArg.marshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA
        || rArg.targetJavaTypeName().endsWith("[]")) {
      return true;
    }
    if (rArg.marshalKind() == ResolvedInvoke.MarshalKind.OBJECT_REF
        && rArg.astArg().operand() instanceof IdentifierRef idRef) {
      ResolvedDataItem item = em.resolve(idRef);
      return item.objectClassTypeName() != null && item.objectClassTypeName().endsWith("[]");
    }
    return false;
  }

  private static boolean isBoxedWrapperType(String javaTypeName) {
    return switch (javaTypeName) {
      case "java.lang.Byte",
          "java.lang.Short",
          "java.lang.Integer",
          "java.lang.Long",
          "java.lang.Boolean",
          "java.lang.Float",
          "java.lang.Double" ->
          true;
      default -> false;
    };
  }

  private String emitOperandAsString(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> em.emitRead(ref);
      case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
      case FigurativeLiteral fig -> em.emitFigurativeSingleChar(fig);
      case FunctionCall fn -> em.controlFlowExprEmitter.emitAlphaFunctionCall(fn);
      case NumericLiteral num -> CodegenHelpers.escapeJavaString(num.raw());
    };
  }

  private String emitOperandAsLong(Operand op) {
    String exact = em.controlFlowExprEmitter.tryEmitExactLong(new OperandExpr(op, op.span()));
    if (exact != null) {
      return exact;
    }
    if (op instanceof IdentifierRef ref && !ref.hasRefMod()) {
      ResolvedDataItem item = em.resolve(ref);
      if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
        return em.emitRead(ref) + ".longValue()";
      }
      if (item.isFloatingPoint()) {
        return "((long) (" + em.emitRead(ref) + "))";
      }
    }
    return em.controlFlowExprEmitter.emitBigDecimalExpr(new OperandExpr(op, op.span()))
        + ".longValue()";
  }

  private String emitOperandAsDouble(Operand op) {
    return em.controlFlowExprEmitter.emitDoubleExpr(new OperandExpr(op, op.span()));
  }

  private String emitOperandAsBigDecimal(Operand op) {
    return em.controlFlowExprEmitter.emitBigDecimalExpr(new OperandExpr(op, op.span()));
  }

  private void emitInvokeReturnAssign(
      IdentifierRef targetRef, ResolvedInvoke resolved, String retVar, int indent) {
    ResolvedDataItem target = em.resolve(targetRef);
    if (target.isObjectRef()) {
      em.line(indent, em.emitWriteStmt(targetRef, retVar));
      return;
    }
    if (targetRef.hasRefMod()
        || target.isGroup()
        || (target.isString() && !target.isNumericEdited())) {
      String strExpr =
          switch (resolved.returnMarshalKind()) {
            case STRING -> "(" + retVar + " == null ? \"\" : " + retVar + ")";
            case CHAR_SEQUENCE -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
              yield "CblInterop.toStringOrEmpty(" + retVar + ")";
            }
            case BYTES_FROM_GROUP, BYTES_FROM_ALPHA -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
              yield "CblInterop.bytesToString(" + retVar + ")";
            }
            default -> throw new IllegalStateException("Unexpected string return marshal");
          };
      if (!targetRef.hasRefMod()
          && target.isGroup()
          && resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
          && target.isBufferBacked()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
        em.line(
            indent,
            "CblInterop.copyBackBytes("
                + retVar
                + ", "
                + target.recordBuffer().javaFieldName()
                + ", "
                + em.emitOffsetExpr(target, targetRef.subscripts())
                + ", "
                + em.emitGroupEffectiveByteLengthExpr(target, true)
                + ");");
        return;
      }
      if (targetRef.hasRefMod()) {
        em.line(indent, em.emitWriteStmt(targetRef, strExpr));
      } else {
        em.moveArithEmitter.emitMoveStringExprToTarget(
            strExpr, target, em.emitOffsetExpr(target, targetRef.subscripts()), indent);
      }
      return;
    }

    // Numeric or USAGE INDEX target
    boolean boxed = resolved.returnBoxed();
    switch (resolved.returnMarshalKind()) {
      case BOOLEAN -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
        String longVal = "CblInterop.fromBoolean(" + retVar + ")";
        assignNumericFromLong(targetRef, target, longVal, indent);
      }
      case BYTE, SHORT, INT, LONG -> {
        String longVal;
        if (boxed) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          longVal = "CblInterop.unboxLong(" + retVar + ")";
        } else {
          longVal =
              resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.LONG
                  ? retVar
                  : "((long) " + retVar + ")";
        }
        assignNumericFromLong(targetRef, target, longVal, indent);
      }
      case FLOAT -> {
        String floatVal;
        if (boxed) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          floatVal = "CblInterop.unboxFloat(" + retVar + ")";
        } else {
          floatVal = retVar;
        }
        if (target.javaType() == JavaTypeKind.FLOAT) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          em.line(
              indent,
              em.emitWriteStmt(targetRef, "CblInterop.requireFiniteFloat(" + floatVal + ")"));
        } else if (target.javaType() == JavaTypeKind.DOUBLE) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef, "CblInterop.requireFiniteDouble((double) (" + floatVal + "))"));
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          em.moveArithEmitter.assignFromBigDecimal(
              targetRef,
              target,
              "CblData.floatToDec(" + floatVal + ")",
              false,
              null,
              false,
              indent);
        }
      }
      case DOUBLE -> {
        String dblVal;
        if (boxed) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          dblVal = "CblInterop.unboxDouble(" + retVar + ")";
        } else {
          dblVal = retVar;
        }
        if (target.javaType() == JavaTypeKind.FLOAT) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          em.line(
              indent,
              em.emitWriteStmt(
                  targetRef,
                  "CblInterop.requireFiniteFloat((float) CblInterop.requireFiniteDouble("
                      + dblVal
                      + "))"));
        } else if (target.javaType() == JavaTypeKind.DOUBLE) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          em.line(
              indent,
              em.emitWriteStmt(targetRef, "CblInterop.requireFiniteDouble(" + dblVal + ")"));
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          em.moveArithEmitter.assignFromBigDecimal(
              targetRef, target, "CblData.doubleToDec(" + dblVal + ")", false, null, false, indent);
        }
      }
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        String decVal = "CblInterop.nonNullDec(" + retVar + ")";
        em.moveArithEmitter.assignFromBigDecimal(
            targetRef, target, decVal, false, null, false, indent);
      }
      default -> throw new IllegalStateException("Unexpected numeric return marshal");
    }
  }

  private void assignNumericFromLong(
      IdentifierRef targetRef, ResolvedDataItem target, String longExpr, int indent) {
    if (target.isUsageIndex()) {
      em.line(indent, em.emitWriteStmt(targetRef, "((int) (" + longExpr + "))"));
      return;
    }
    if (target.javaType() == JavaTypeKind.LONG) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (target.isComp5()) {
        em.line(
            indent,
            em.emitWriteStmt(
                targetRef,
                "CblData.fixComp5Long("
                    + longExpr
                    + ", "
                    + target.comp5ByteWidth()
                    + ", "
                    + target.signed()
                    + ")"));
      } else if (target.scalingPositions() > 0) {
        em.line(
            indent,
            em.emitWriteStmt(
                targetRef,
                "CblData.fixScaledLong("
                    + longExpr
                    + ", "
                    + target.storageDigits()
                    + ", "
                    + target.scalingPositions()
                    + ", "
                    + target.signed()
                    + ")"));
      } else {
        long mod = CodegenHelpers.pow10Long(target.integerDigits());
        em.line(
            indent,
            em.emitWriteStmt(
                targetRef,
                "CblData.fixLong(" + longExpr + ", " + mod + "L, " + target.signed() + ")"));
      }
    } else if (target.javaType() == JavaTypeKind.FLOAT) {
      em.line(indent, em.emitWriteStmt(targetRef, "((float) (" + longExpr + "))"));
    } else if (target.javaType() == JavaTypeKind.DOUBLE) {
      em.line(indent, em.emitWriteStmt(targetRef, "((double) (" + longExpr + "))"));
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.moveArithEmitter.assignFromBigDecimal(
          targetRef, target, "BigDecimal.valueOf(" + longExpr + ")", false, null, false, indent);
    }
  }

  private void emitSetFileStatus(ResolvedFile file, String statusExpr, int indent) {
    ResolvedDataItem statusItem = file.fileStatus();
    if (statusItem == null) {
      return;
    }
    String offExpr = statusItem.isBufferBacked() ? em.emitOffsetExpr(statusItem, List.of()) : null;
    if (statusItem.isString()) {
      em.line(indent, em.emitWriteStmtAtOffset(statusItem, offExpr, statusExpr));
    } else if (statusItem.javaType() == JavaTypeKind.LONG) {
      em.line(
          indent,
          em.emitWriteStmtAtOffset(statusItem, offExpr, "Long.parseLong(" + statusExpr + ")"));
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.line(
          indent,
          em.emitWriteStmtAtOffset(statusItem, offExpr, "new BigDecimal(" + statusExpr + ")"));
    }
  }

  void emitOpen(OpenStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_OPEN_MODE);
    for (OpenStmt.OpenEntry entry : stmt.entries()) {
      ResolvedFile file = em.files.lookupFile(entry.fileName());
      String modeConst =
          switch (entry.mode()) {
            case INPUT -> "CblOpenMode.INPUT";
            case OUTPUT -> "CblOpenMode.OUTPUT";
            case EXTEND -> "CblOpenMode.EXTEND";
            case I_O -> "CblOpenMode.IO";
          };
      String targetExpr;
      boolean ddName;
      switch (file.assign()) {
        case ResolvedAssign.LiteralPath(String path) -> {
          targetExpr = CodegenHelpers.escapeJavaString(path);
          ddName = false;
        }
        case ResolvedAssign.DynamicItem(ResolvedDataItem item) -> {
          String offExpr = item.isBufferBacked() ? em.emitOffsetExpr(item, List.of()) : null;
          targetExpr = em.emitReadAtOffset(item, offExpr);
          ddName = false;
        }
        case ResolvedAssign.DdName(String name) -> {
          targetExpr = CodegenHelpers.escapeJavaString(NamingUtil.canonicalCobolKey(name));
          ddName = true;
        }
      }
      String call =
          file.javaFieldName() + ".open(" + modeConst + ", " + targetExpr + ", " + ddName + ")";
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        em.line(indent, call + ";");
      }
    }
  }

  void emitClose(CloseStmt stmt, int indent) {
    for (CloseStmt.CloseEntry entry : stmt.entries()) {
      ResolvedFile file = em.files.lookupFile(entry.fileName());
      String call = file.javaFieldName() + ".close()";
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        em.line(indent, call + ";");
      }
    }
  }

  static String emitCblFileSpecExpr(ResolvedFile file) {
    StringBuilder sb = new StringBuilder();
    sb.append("new CblFileSpec(CblFileSpec.Organization.")
        .append(file.organization().name())
        .append(", CblFileSpec.AccessMode.")
        .append(file.accessMode().name())
        .append(", ")
        .append(file.optional())
        .append(", ")
        .append(file.recordLength())
        .append(", ")
        .append(file.minRecordLength())
        .append(", ")
        .append(file.maxRecordLength())
        .append(", ");
    if (file.primaryKey() != null) {
      sb.append(emitKeySpecExpr(file.primaryKey()));
    } else {
      sb.append("null");
    }
    sb.append(", CblFileSpec.keys(");
    List<ResolvedFile.ResolvedFileKey> alts = file.alternateKeys();
    for (int i = 0; i < alts.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(emitKeySpecExpr(alts.get(i)));
    }
    sb.append("))");
    return sb.toString();
  }

  private static String emitKeySpecExpr(ResolvedFile.ResolvedFileKey key) {
    return "new CblFileSpec.KeySpec("
        + CodegenHelpers.escapeJavaString(key.canonicalName())
        + ", "
        + key.byteOffset()
        + ", "
        + key.byteLength()
        + ", "
        + key.withDuplicates()
        + ")";
  }

  private String emitReadDataItemAsLong(ResolvedDataItem item) {
    String offExpr = item.isBufferBacked() ? em.emitOffsetExpr(item, List.of()) : null;
    return em.emitReadAsLong(item, offExpr);
  }

  private void emitWriteLongToDataItem(ResolvedDataItem item, String longExpr, int indent) {
    String offExpr = item.isBufferBacked() ? em.emitOffsetExpr(item, List.of()) : null;
    if (item.javaType() == JavaTypeKind.LONG) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (item.isComp5()) {
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                item,
                offExpr,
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
            em.emitWriteStmtAtOffset(
                item,
                offExpr,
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
            em.emitWriteStmtAtOffset(
                item,
                offExpr,
                "CblData.fixLong(" + longExpr + ", " + mod + "L, " + item.signed() + ")"));
      }
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      if (item.scalingPositions() != 0) {
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                item,
                offExpr,
                "CblData.fixScaledDec(BigDecimal.valueOf("
                    + longExpr
                    + "), "
                    + item.storageDigits()
                    + ", "
                    + item.scalingPositions()
                    + ", "
                    + item.signed()
                    + ", false)"));
      } else {
        em.line(
            indent,
            em.emitWriteStmtAtOffset(
                item,
                offExpr,
                "CblData.fixDec(BigDecimal.valueOf("
                    + longExpr
                    + "), "
                    + item.integerDigits()
                    + ", "
                    + item.fractionalDigits()
                    + ", "
                    + item.signed()
                    + ")"));
      }
    }
  }

  private String emitIndexedKeyNameArg(ResolvedFile file, IdentifierRef keyRef) {
    if (keyRef == null) {
      return "null";
    }
    ResolvedDataItem keyItem = em.resolve(keyRef);
    ResolvedFile.ResolvedFileKey fk = file.findKey(keyItem);
    if (fk == null || fk == file.primaryKey()) {
      return "null";
    }
    return CodegenHelpers.escapeJavaString(fk.canonicalName());
  }

  private void emitInvalidKeyBlocks(
      String tmp, List<Statement> invalidKey, List<Statement> notInvalidKey, int indent) {
    boolean hasIk = !invalidKey.isEmpty();
    boolean hasNotIk = !notInvalidKey.isEmpty();
    if (hasIk && hasNotIk) {
      em.line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
      em.emitStatements(invalidKey, indent + 1);
      em.line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
      em.emitStatements(notInvalidKey, indent + 1);
      em.line(indent, "}");
    } else if (hasIk) {
      em.line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
      em.emitStatements(invalidKey, indent + 1);
      em.line(indent, "}");
    } else if (hasNotIk) {
      em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
      em.emitStatements(notInvalidKey, indent + 1);
      em.line(indent, "}");
    }
  }

  boolean emitReadStmt(ReadStmt stmt, int indent) {
    ResolvedFile file = em.files.lookupFile(stmt.fileName());
    boolean isSequentialRead =
        stmt.nextRecord()
            || stmt.previousRecord()
            || file.accessMode() == FileAccessMode.SEQUENTIAL;

    String call;
    if (stmt.previousRecord()) {
      call = file.javaFieldName() + ".readPrevious()";
    } else if (isSequentialRead) {
      call = file.javaFieldName() + ".read()";
    } else if (file.organization() == FileOrganization.RELATIVE) {
      call =
          file.javaFieldName()
              + ".readRelative("
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      call =
          file.javaFieldName() + ".readByKey(" + emitIndexedKeyNameArg(file, stmt.keyRef()) + ")";
    }

    boolean syncVarying = file.varyingDependingOn() != null;
    boolean syncRelKey =
        isSequentialRead
            && file.organization() == FileOrganization.RELATIVE
            && file.relativeKey() != null;
    IdentifierRef intoRef = stmt.intoTarget();
    boolean hasSuccessActions = syncVarying || syncRelKey || intoRef != null;
    boolean needTmp =
        file.fileStatus() != null || hasSuccessActions || stmt.hasAtEnd() || stmt.hasInvalidKey();

    if (!needTmp) {
      em.line(indent, call + ";");
      return false;
    }
    String tmp = em.nextTemp();
    em.line(indent, "String " + tmp + " = " + call + ";");
    if (syncRelKey) {
      String maxKeyExpr = emitRelativeKeyMaxExpr(file.relativeKey());
      if (maxKeyExpr != null) {
        em.line(
            indent,
            "if ("
                + tmp
                + ".startsWith(\"0\") && "
                + file.javaFieldName()
                + ".lastRelativeKey() > "
                + maxKeyExpr
                + ") {");
        em.line(indent + 1, tmp + " = \"14\";");
        em.line(indent, "}");
      }
    }
    emitSetFileStatus(file, tmp, indent);

    boolean hasAtEnd = !stmt.atEnd().isEmpty();
    boolean hasNotAtEnd = !stmt.notAtEnd().isEmpty();
    boolean hasIk = !stmt.invalidKey().isEmpty();
    boolean hasNotIk = !stmt.notInvalidKey().isEmpty();

    if (hasIk || hasNotIk) {
      if (hasIk && (hasNotIk || hasSuccessActions)) {
        em.line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
        em.emitStatements(stmt.invalidKey(), indent + 1);
        em.line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
        emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
        if (hasNotIk) {
          em.emitStatements(stmt.notInvalidKey(), indent + 1);
        }
        em.line(indent, "}");
      } else if (hasIk) {
        em.line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
        em.emitStatements(stmt.invalidKey(), indent + 1);
        em.line(indent, "}");
      } else {
        em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
        emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
        em.emitStatements(stmt.notInvalidKey(), indent + 1);
        em.line(indent, "}");
      }
      return false;
    }

    if (hasAtEnd && (hasNotAtEnd || hasSuccessActions)) {
      em.line(indent, "if (" + tmp + ".startsWith(\"1\")) {");
      em.emitStatements(stmt.atEnd(), indent + 1);
      em.line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
      emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
      if (hasNotAtEnd) {
        em.emitStatements(stmt.notAtEnd(), indent + 1);
      }
      em.line(indent, "}");
      return false;
    }
    if (hasAtEnd) {
      em.line(indent, "if (" + tmp + ".startsWith(\"1\")) {");
      em.emitStatements(stmt.atEnd(), indent + 1);
      em.line(indent, "}");
      return false;
    }
    if (hasNotAtEnd) {
      em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
      emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
      em.emitStatements(stmt.notAtEnd(), indent + 1);
      em.line(indent, "}");
      return false;
    }
    if (hasSuccessActions) {
      em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
      emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
      em.line(indent, "}");
    }
    return false;
  }

  private void emitReadSuccessActions(
      ResolvedFile file,
      boolean syncVarying,
      boolean syncRelKey,
      IdentifierRef intoRef,
      int indent) {
    if (syncVarying) {
      emitWriteLongToDataItem(
          file.varyingDependingOn(), file.javaFieldName() + ".lastReadLength()", indent);
    }
    if (syncRelKey) {
      emitWriteLongToDataItem(
          file.relativeKey(), file.javaFieldName() + ".lastRelativeKey()", indent);
    }
    if (intoRef != null) {
      emitReadIntoTransfer(file, intoRef, indent);
    }
  }

  private void emitReadIntoTransfer(ResolvedFile file, IdentifierRef intoRef, int indent) {
    ResolvedDataItem target = em.resolve(intoRef);
    ResolvedDataItem firstRec = file.records().getFirst();
    boolean groupSend = file.records().size() != 1 || firstRec.isGroup();
    String fdBuf = file.recordBuffer().javaFieldName();
    String readLenExpr =
        file.isVariableLength()
            ? "Math.min("
                + file.recordLength()
                + ", Math.max(0, "
                + file.javaFieldName()
                + ".lastReadLength()))"
            : String.valueOf(file.recordLength());
    String alphaExpr = "CblCodec.getAlpha(" + fdBuf + ", 0, " + readLenExpr + ")";
    if (intoRef.hasRefMod()) {
      if (!groupSend && firstRec.isNumeric()) {
        if (!file.isVariableLength()) {
          em.line(
              indent,
              em.emitWriteStmt(
                  intoRef,
                  em.moveArithEmitter.emitNumericItemAsAlpha(
                      firstRec, em.emitReadAtOffset(firstRec, "0"))));
        } else {
          emitVaryingNumericReadInto(file, firstRec, intoRef, target, null, indent);
        }
        return;
      }
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      em.line(indent, em.emitWriteStmt(intoRef, alphaExpr));
      return;
    }
    if (groupSend || target.isGroup()) {
      // Multi-01 FDs and group records always transfer raw record bytes as a group move.
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      em.moveArithEmitter.emitMoveGroupAlphaToTarget(alphaExpr, intoRef, target, indent);
      return;
    }
    String offExpr = em.emitOffsetExpr(target, intoRef.subscripts());
    if (firstRec.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      if (target.isNumeric() || target.isNumericEdited()) {
        em.moveArithEmitter.emitMoveFromItem(firstRec, alphaExpr, target, offExpr, indent);
      } else {
        em.moveArithEmitter.emitMoveStringExprToTarget(alphaExpr, target, offExpr, indent);
      }
    } else if (firstRec.isNumeric()) {
      if (!file.isVariableLength()) {
        em.moveArithEmitter.emitMoveFromItem(
            firstRec, em.emitReadAtOffset(firstRec, "0"), target, offExpr, indent);
      } else {
        emitVaryingNumericReadInto(file, firstRec, intoRef, target, offExpr, indent);
      }
    } else if (target.isString() && !target.isNumericEdited()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      em.moveArithEmitter.emitMoveStringExprToTarget(alphaExpr, target, offExpr, indent);
    } else {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
      em.moveArithEmitter.assignFromBigDecimal(
          intoRef, target, "CblData.parseDec(" + alphaExpr + ")", false, null, false, indent);
    }
  }

  private void emitVaryingNumericReadInto(
      ResolvedFile file,
      ResolvedDataItem firstRec,
      IdentifierRef intoRef,
      ResolvedDataItem target,
      String offExpr,
      int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
    String fdBuf = file.recordBuffer().javaFieldName();
    String lenVar = em.nextTemp();
    em.line(
        indent,
        "int "
            + lenVar
            + " = Math.min("
            + file.recordLength()
            + ", Math.max(0, "
            + file.javaFieldName()
            + ".lastReadLength()));");
    int pScale = firstRec.scalingPositions();
    int storageDigits = firstRec.storageDigits();
    if (firstRec.effectiveUsage() == Usage.DISPLAY) {
      int signMode = firstRec.signMode();
      String dVar = em.nextTemp();
      String dExpr =
          (signMode == 3 || signMode == 4)
              ? "Math.max(0, Math.min(" + storageDigits + ", " + lenVar + " - 1))"
              : "Math.min(" + storageDigits + ", " + lenVar + ")";
      em.line(indent, "int " + dVar + " = " + dExpr + ";");
      if (firstRec.javaType() == JavaTypeKind.LONG) {
        String raw =
            "("
                + dVar
                + " == 0 ? 0L : CblCodec.getZonedLong("
                + fdBuf
                + ", 0, "
                + dVar
                + ", "
                + signMode
                + "))";
        if (pScale > 0) {
          raw = "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)";
        }
        if (intoRef.hasRefMod()) {
          em.line(
              indent,
              em.emitWriteStmt(intoRef, em.moveArithEmitter.emitNumericItemAsAlpha(firstRec, raw)));
        } else {
          em.moveArithEmitter.emitMoveFromItem(firstRec, raw, target, offExpr, indent);
        }
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        String decExpr;
        if (pScale > 0) {
          em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
          decExpr =
              "("
                  + dVar
                  + " == 0 ? BigDecimal.ZERO : CblCodec.getZonedDec("
                  + fdBuf
                  + ", 0, "
                  + dVar
                  + ", 0, "
                  + signMode
                  + ").movePointRight("
                  + pScale
                  + ").setScale(0, RoundingMode.UNNECESSARY))";
        } else if (pScale < 0) {
          decExpr =
              "("
                  + dVar
                  + " == 0 ? BigDecimal.ZERO : CblCodec.getZonedDec("
                  + fdBuf
                  + ", 0, "
                  + dVar
                  + ", 0, "
                  + signMode
                  + ").movePointLeft("
                  + dVar
                  + " + "
                  + (-pScale)
                  + "))";
        } else {
          String intDVar = em.nextTemp();
          em.line(
              indent,
              "int " + intDVar + " = Math.min(" + dVar + ", " + firstRec.integerDigits() + ");");
          decExpr =
              "("
                  + dVar
                  + " == 0 ? BigDecimal.ZERO : CblCodec.getZonedDec("
                  + fdBuf
                  + ", 0, "
                  + intDVar
                  + ", "
                  + dVar
                  + " - "
                  + intDVar
                  + ", "
                  + signMode
                  + "))";
        }
        if (intoRef.hasRefMod()) {
          em.line(
              indent,
              em.emitWriteStmt(
                  intoRef, em.moveArithEmitter.emitNumericItemAsAlpha(firstRec, decExpr)));
        } else if (target.isString() && !target.isNumericEdited()) {
          em.moveArithEmitter.emitMoveFromItem(firstRec, decExpr, target, offExpr, indent);
        } else {
          // Always normalize scale/sign through assignFromBigDecimal because short records may have
          // fewer fractional digits than firstRec's declared PIC.
          em.moveArithEmitter.assignFromBigDecimal(
              intoRef, target, decExpr, false, null, false, indent);
        }
      }
      return;
    }
    String tmpBuf = em.nextTemp();
    em.line(indent, "byte[] " + tmpBuf + " = " + fdBuf + ";");
    em.line(indent, "if (" + lenVar + " < " + firstRec.byteLength() + ") {");
    em.line(indent + 1, tmpBuf + " = new byte[" + firstRec.byteLength() + "];");
    em.line(indent + 1, "System.arraycopy(" + fdBuf + ", 0, " + tmpBuf + ", 0, " + lenVar + ");");
    em.line(indent, "}");
    String decodedExpr =
        switch (firstRec.effectiveUsage()) {
          case COMP_3, PACKED_DECIMAL -> {
            if (firstRec.javaType() == JavaTypeKind.LONG) {
              String raw =
                  "CblCodec.getComp3Long("
                      + tmpBuf
                      + ", 0, "
                      + storageDigits
                      + ", "
                      + firstRec.signed()
                      + ")";
              yield pScale > 0 ? "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)" : raw;
            }
            if (pScale != 0) {
              String raw =
                  "CblCodec.getComp3Dec("
                      + tmpBuf
                      + ", 0, "
                      + storageDigits
                      + ", 0, "
                      + firstRec.signed()
                      + ")";
              if (pScale > 0) {
                em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
                yield raw + ".movePointRight(" + pScale + ").setScale(0, RoundingMode.UNNECESSARY)";
              }
              yield raw + ".movePointLeft(" + (storageDigits - pScale) + ")";
            }
            yield "CblCodec.getComp3Dec("
                + tmpBuf
                + ", 0, "
                + firstRec.integerDigits()
                + ", "
                + firstRec.fractionalDigits()
                + ", "
                + firstRec.signed()
                + ")";
          }
          case COMP, COMP_4, COMP_5, BINARY -> {
            String binCall =
                "CblCodec.getBinLong("
                    + tmpBuf
                    + ", 0, "
                    + firstRec.byteLength()
                    + ", "
                    + firstRec.signed()
                    + ")";
            if (firstRec.javaType() == JavaTypeKind.LONG) {
              yield pScale > 0
                  ? "(" + binCall + " * " + CodegenHelpers.pow10Long(pScale) + "L)"
                  : binCall;
            }
            em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
            if (pScale != 0) {
              if (pScale > 0) {
                em.useImport(JavaCodeGenerator.IMPORT_ROUNDING_MODE);
                yield "BigDecimal.valueOf("
                    + binCall
                    + ").movePointRight("
                    + pScale
                    + ").setScale(0, RoundingMode.UNNECESSARY)";
              }
              yield "BigDecimal.valueOf("
                  + binCall
                  + ").movePointLeft("
                  + (storageDigits - pScale)
                  + ")";
            }
            yield "BigDecimal.valueOf(" + binCall + ", " + firstRec.fractionalDigits() + ")";
          }
          case COMP_1 -> "CblCodec.getComp1(" + tmpBuf + ", 0)";
          case COMP_2 -> "CblCodec.getComp2(" + tmpBuf + ", 0)";
          default ->
              throw new IllegalStateException(
                  "Unexpected numeric usage in READ INTO: " + firstRec.effectiveUsage());
        };
    if (intoRef.hasRefMod()) {
      em.line(
          indent,
          em.emitWriteStmt(
              intoRef, em.moveArithEmitter.emitNumericItemAsAlpha(firstRec, decodedExpr)));
    } else {
      em.moveArithEmitter.emitMoveFromItem(firstRec, decodedExpr, target, offExpr, indent);
    }
  }

  private static String emitRelativeKeyMaxExpr(ResolvedDataItem relKey) {
    if (relKey == null) {
      return null;
    }
    if (relKey.isComp5()) {
      return switch (relKey.comp5ByteWidth()) {
        case 2 -> "65535L";
        case 4 -> "4294967295L";
        default -> null;
      };
    }
    int digits = relKey.integerDigits();
    if (digits >= 1 && digits <= 18) {
      return (CodegenHelpers.pow10Long(digits) - 1L) + "L";
    }
    return null;
  }

  private String emitWriteRecordLengthExpr(ResolvedFile file, ResolvedDataItem rec) {
    ResolvedDataItem dep = file.varyingDependingOn();
    if (dep == null) {
      return em.emitGroupEffectiveByteLengthExpr(rec, false);
    }
    if (dep.javaType() == JavaTypeKind.BIG_DECIMAL) {
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      String offExpr = dep.isBufferBacked() ? em.emitOffsetExpr(dep, List.of()) : null;
      return "("
          + em.emitReadAtOffset(dep, offExpr)
          + ").max(BigDecimal.valueOf(Integer.MIN_VALUE))"
          + ".min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue()";
    }
    return "Math.clamp(" + emitReadDataItemAsLong(dep) + ", Integer.MIN_VALUE, Integer.MAX_VALUE)";
  }

  private String emitAdvancingLinesExpr(Operand lines) {
    return switch (lines) {
      case IdentifierRef ref -> {
        if (!ref.hasRefMod()
            && em.resolveRef(ref) instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && item.javaType() == JavaTypeKind.BIG_DECIMAL) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          yield "("
              + em.emitRead(ref)
              + ").max(BigDecimal.ZERO).min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue()";
        }
        yield "Math.clamp("
            + em.moveArithEmitter.emitIntegerOperandAsLong(ref)
            + ", 0, Integer.MAX_VALUE)";
      }
      case NumericLiteral num ->
          String.valueOf(
              num.value()
                  .max(BigDecimal.ZERO)
                  .min(BigDecimal.valueOf(Integer.MAX_VALUE))
                  .intValue());
      case FigurativeLiteral ignored -> "0";
      case FunctionCall fn -> {
        String exactLong =
            em.controlFlowExprEmitter.tryEmitExactLong(new OperandExpr(fn, fn.span()));
        if (exactLong != null) {
          yield "Math.clamp(" + exactLong + ", 0, Integer.MAX_VALUE)";
        }
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "("
            + em.controlFlowExprEmitter.emitNumericFunctionAsBigDecimal(fn)
            + ").max(BigDecimal.ZERO).min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue()";
      }
      case StringLiteral ignored ->
          throw new IllegalArgumentException("Expected integer operand in ADVANCING");
    };
  }

  boolean emitWrite(WriteStmt stmt, int indent) {
    ResolvedDataItem rec = em.resolve(stmt.recordName());
    ResolvedFile file = em.files.fileForRecord(rec);
    if (stmt.fromSource() != null) {
      em.moveArithEmitter.emitMove(
          new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
    }
    String writeLenExpr = emitWriteRecordLengthExpr(file, rec);

    String call;
    boolean syncSeqRelKey = false;
    if (file.organization() == FileOrganization.RELATIVE
        && file.accessMode() != FileAccessMode.SEQUENTIAL) {
      call =
          file.javaFieldName()
              + ".writeRelative("
              + writeLenExpr
              + ", "
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      if (stmt.advancing() == null) {
        call = file.javaFieldName() + ".write(" + writeLenExpr + ")";
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_ADVANCING);
        WriteStmt.AdvancingClause adv = stmt.advancing();
        String advModeExpr;
        String advLinesExpr;
        if (adv.page()) {
          advModeExpr =
              adv.position() == WriteStmt.AdvancingPosition.BEFORE
                  ? "CblAdvancing.BEFORE_PAGE"
                  : "CblAdvancing.AFTER_PAGE";
          advLinesExpr = "0";
        } else {
          advModeExpr =
              adv.position() == WriteStmt.AdvancingPosition.BEFORE
                  ? "CblAdvancing.BEFORE_LINES"
                  : "CblAdvancing.AFTER_LINES";
          advLinesExpr = emitAdvancingLinesExpr(adv.lines());
        }
        call =
            file.javaFieldName()
                + ".write("
                + writeLenExpr
                + ", "
                + advModeExpr
                + ", "
                + advLinesExpr
                + ")";
      }
      syncSeqRelKey =
          file.organization() == FileOrganization.RELATIVE && file.relativeKey() != null;
    }

    boolean needTmp = file.fileStatus() != null || stmt.hasInvalidKey() || syncSeqRelKey;
    if (!needTmp) {
      em.line(indent, call + ";");
      return false;
    }
    if (!stmt.hasInvalidKey() && !syncSeqRelKey) {
      emitSetFileStatus(file, call, indent);
      return false;
    }
    String tmp = em.nextTemp();
    String maxKeyExpr = syncSeqRelKey ? emitRelativeKeyMaxExpr(file.relativeKey()) : null;
    if (maxKeyExpr != null) {
      em.line(
          indent,
          "String "
              + tmp
              + " = ("
              + file.javaFieldName()
              + ".lastRelativeKey() >= "
              + maxKeyExpr
              + ") ? \"24\" : "
              + call
              + ";");
    } else {
      em.line(indent, "String " + tmp + " = " + call + ";");
    }
    emitSetFileStatus(file, tmp, indent);
    if (syncSeqRelKey) {
      em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
      emitWriteLongToDataItem(
          file.relativeKey(), file.javaFieldName() + ".lastRelativeKey()", indent + 1);
      em.line(indent, "}");
    }
    emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
    return false;
  }

  boolean emitRewrite(RewriteStmt stmt, int indent) {
    ResolvedDataItem rec = em.resolve(stmt.recordName());
    ResolvedFile file = em.files.fileForRecord(rec);
    if (stmt.fromSource() != null) {
      em.moveArithEmitter.emitMove(
          new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
    }
    String writeLenExpr = emitWriteRecordLengthExpr(file, rec);

    String call;
    if (file.organization() == FileOrganization.RELATIVE
        && file.accessMode() != FileAccessMode.SEQUENTIAL) {
      call =
          file.javaFieldName()
              + ".rewriteRelative("
              + writeLenExpr
              + ", "
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      call = file.javaFieldName() + ".rewrite(" + writeLenExpr + ")";
    }

    if (!stmt.hasInvalidKey()) {
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        em.line(indent, call + ";");
      }
      return false;
    }
    String tmp = em.nextTemp();
    em.line(indent, "String " + tmp + " = " + call + ";");
    emitSetFileStatus(file, tmp, indent);
    emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
    return false;
  }

  boolean emitStart(StartStmt stmt, int indent) {
    ResolvedFile file = em.files.lookupFile(stmt.fileName());
    em.useImport(JavaCodeGenerator.IMPORT_CBL_START_OP);
    String opExpr;
    if (stmt.negated() && stmt.op() == ComparisonOp.LT) {
      opExpr = "CblStartOp.GREATER_EQUAL";
    } else {
      opExpr =
          switch (stmt.op()) {
            case EQ -> "CblStartOp.EQUAL";
            case GT -> "CblStartOp.GREATER";
            case GE -> "CblStartOp.GREATER_EQUAL";
            case LT -> "CblStartOp.LESS";
            case LE -> "CblStartOp.LESS_EQUAL";
          };
    }
    String call;
    if (file.organization() == FileOrganization.RELATIVE) {
      call =
          file.javaFieldName()
              + ".startRelative("
              + emitReadDataItemAsLong(file.relativeKey())
              + ", "
              + opExpr
              + ")";
    } else {
      call =
          file.javaFieldName()
              + ".startIndexed("
              + emitIndexedKeyNameArg(file, stmt.keyRef())
              + ", "
              + opExpr
              + ")";
    }
    if (!stmt.hasInvalidKey()) {
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        em.line(indent, call + ";");
      }
      return false;
    }
    String tmp = em.nextTemp();
    em.line(indent, "String " + tmp + " = " + call + ";");
    emitSetFileStatus(file, tmp, indent);
    emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
    return false;
  }

  boolean emitDelete(DeleteStmt stmt, int indent) {
    ResolvedFile file = em.files.lookupFile(stmt.fileName());
    String call;
    if (file.organization() == FileOrganization.RELATIVE
        && file.accessMode() != FileAccessMode.SEQUENTIAL) {
      call =
          file.javaFieldName()
              + ".deleteRelative("
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      call = file.javaFieldName() + ".delete()";
    }
    if (!stmt.hasInvalidKey()) {
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        em.line(indent, call + ";");
      }
      return false;
    }
    String tmp = em.nextTemp();
    em.line(indent, "String " + tmp + " = " + call + ";");
    emitSetFileStatus(file, tmp, indent);
    emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
    return false;
  }
}
