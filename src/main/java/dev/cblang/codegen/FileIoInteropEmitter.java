package dev.cblang.codegen;

import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.FigurativeKind;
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
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.ResolvedAssign;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedInvoke;
import dev.cblang.semantic.ResolvedRef;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    int bufferRefCount = 0;
    boolean hasSharedRecordBuffer = false;
    Set<String> seenRecordBuffers = null;
    for (ResolvedInvoke.ResolvedInvokeArg rArg : resolved.args()) {
      if (rArg.copyBackBytes()) {
        IdentifierRef idRef = (IdentifierRef) rArg.astArg().operand();
        ResolvedDataItem item = em.resolve(idRef);
        if (item.isBufferBacked()) {
          bufferRefCount++;
          if (seenRecordBuffers == null) {
            seenRecordBuffers = new HashSet<>();
          }
          if (!seenRecordBuffers.add(item.recordBuffer().javaFieldName())) {
            hasSharedRecordBuffer = true;
          }
        }
      }
    }

    String trackerVar = null;
    if (hasSharedRecordBuffer) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
      trackerVar = em.nextTemp();
      em.line(
          indent,
          "CblInterop.RefSliceTracker "
              + trackerVar
              + " = new CblInterop.RefSliceTracker("
              + bufferRefCount
              + ", "
              + em.encodingExpr()
              + ");");
    }

    Map<ResolvedDataItem, String> standaloneRefTemps = null;

    for (ResolvedInvoke.ResolvedInvokeArg rArg : resolved.args()) {
      if (rArg.copyBackBytes()) {
        IdentifierRef idRef = (IdentifierRef) rArg.astArg().operand();
        ResolvedDataItem item = em.resolve(idRef);
        if (item.isBufferBacked()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
          String arrVar = em.nextTemp();
          if (trackerVar != null) {
            em.line(
                indent,
                "byte[] "
                    + arrVar
                    + " = "
                    + trackerVar
                    + ".slice("
                    + em.bufExpr(item)
                    + ", "
                    + em.emitOffsetExpr(item, idRef.subscripts())
                    + ", "
                    + em.emitGroupEffectiveByteLengthExpr(item, true)
                    + ");");
          } else {
            String offVar = em.nextTemp();
            em.line(
                indent,
                "int " + offVar + " = " + em.emitOffsetExpr(item, idRef.subscripts()) + ";");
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
                    + em.bufExpr(item)
                    + ", "
                    + offVar
                    + ", "
                    + lenExpr
                    + ");");
            copyBackStmts.add(
                "CblInterop.copyBackBytes("
                    + arrVar
                    + ", "
                    + em.bufExpr(item)
                    + ", "
                    + offVar
                    + ", "
                    + lenExpr
                    + ", "
                    + em.encodingExpr()
                    + ");");
          }
          argExprs.add(arrVar);
        } else {
          String existingArr = standaloneRefTemps == null ? null : standaloneRefTemps.get(item);
          if (existingArr != null) {
            argExprs.add(existingArr);
          } else {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            String arrVar = em.nextTemp();
            em.line(
                indent,
                "byte[] "
                    + arrVar
                    + " = CblInterop.stringToBytes("
                    + em.emitRead(idRef)
                    + ", "
                    + em.encodingExpr()
                    + ");");
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            copyBackStmts.add(
                em.emitWriteStmt(
                    idRef,
                    "CblData.fixAlpha(CblInterop.bytesToString("
                        + arrVar
                        + ", "
                        + em.encodingExpr()
                        + "), "
                        + item.length()
                        + ")"));
            if (standaloneRefTemps == null) {
              standaloneRefTemps = new IdentityHashMap<>();
            }
            standaloneRefTemps.put(item, arrVar);
            argExprs.add(arrVar);
          }
        }
      } else {
        argExprs.add(emitInvokeArgExpr(rArg));
      }
    }

    if (trackerVar != null) {
      copyBackStmts.add(trackerVar + ".copyBackAll();");
    }

    String joinedArgs;
    if (resolved.varArgs()
        && !resolved.directVarArgs()
        && resolved.varArgComponentJavaTypeName() != null) {
      int fixed = resolved.fixedParamCount();
      List<String> finalArgs = new ArrayList<>(argExprs.subList(0, fixed));
      String elements = String.join(", ", argExprs.subList(fixed, argExprs.size()));
      finalArgs.add("new " + resolved.varArgComponentJavaTypeName() + "[] {" + elements + "}");
      joinedArgs = String.join(", ", finalArgs);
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
                  + em.bufExpr(item)
                  + ", "
                  + em.emitOffsetExpr(item, idRef.subscripts())
                  + ", "
                  + em.emitGroupEffectiveByteLengthExpr(item, false)
                  + ")";
            }
            yield "CblInterop.stringToBytes(" + em.emitRead(idRef) + ", " + em.encodingExpr() + ")";
          }
          case BYTES_FROM_ALPHA -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            yield "CblInterop.stringToBytes("
                + emitOperandAsString(op)
                + ", "
                + em.encodingExpr()
                + ")";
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
              yield "CblInterop.bytesToString(" + retVar + ", " + em.encodingExpr() + ")";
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
                + em.bufExpr(target)
                + ", "
                + em.emitOffsetExpr(target, targetRef.subscripts())
                + ", "
                + em.emitGroupEffectiveByteLengthExpr(target, true)
                + ", "
                + em.encodingExpr()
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
      String call =
          switch (file.assign()) {
            case ResolvedAssign.LiteralPath(String path) ->
                em.fileExpr(file)
                    + ".openLiteral("
                    + modeConst
                    + ", "
                    + CodegenHelpers.escapeJavaString(path)
                    + ")";
            case ResolvedAssign.DynamicItem(ResolvedDataItem item) -> {
              String offExpr = item.isBufferBacked() ? em.emitOffsetExpr(item, List.of()) : null;
              yield em.fileExpr(file)
                  + ".open("
                  + modeConst
                  + ", "
                  + em.emitReadAtOffset(item, offExpr)
                  + ", false)";
            }
            case ResolvedAssign.DdName(String name) ->
                em.fileExpr(file)
                    + ".open("
                    + modeConst
                    + ", "
                    + CodegenHelpers.escapeJavaString(NamingUtil.canonicalCobolKey(name))
                    + ", true)";
          };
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
      String call = em.fileExpr(file) + ".close()";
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
    boolean syncRelKey =
        isSequentialRead
            && file.organization() == FileOrganization.RELATIVE
            && file.relativeKey() != null;

    String call;
    if (isSequentialRead) {
      String maxKeyExpr = syncRelKey ? emitRelativeKeyMaxExpr(file.relativeKey()) : null;
      String method = stmt.previousRecord() ? ".readPrevious(" : ".read(";
      call = em.fileExpr(file) + method + (maxKeyExpr == null ? "" : maxKeyExpr) + ")";
    } else if (file.organization() == FileOrganization.RELATIVE) {
      call =
          em.fileExpr(file) + ".readRelative(" + emitReadDataItemAsLong(file.relativeKey()) + ")";
    } else {
      call = em.fileExpr(file) + ".readByKey(" + emitIndexedKeyNameArg(file, stmt.keyRef()) + ")";
    }

    boolean syncVarying = file.varyingDependingOn() != null;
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
          file.varyingDependingOn(), em.fileExpr(file) + ".lastReadLength()", indent);
    }
    if (syncRelKey) {
      emitWriteLongToDataItem(file.relativeKey(), em.fileExpr(file) + ".lastRelativeKey()", indent);
    }
    if (intoRef != null) {
      emitReadIntoTransfer(file, intoRef, indent);
    }
  }

  private void emitReadIntoTransfer(ResolvedFile file, IdentifierRef intoRef, int indent) {
    ResolvedDataItem target = em.resolve(intoRef);
    ResolvedDataItem firstRec = file.records().getFirst();
    boolean singleRecord = file.records().size() == 1;
    boolean groupSend = !singleRecord || firstRec.isGroup() || file.isVariableLength();
    String fdBuf = em.fileBufRef(file);
    String readLenExpr = String.valueOf(file.recordLength());
    if (file.isVariableLength()) {
      int maxReadLen = Math.min(file.recordLength(), file.maxRecordLength());
      readLenExpr =
          "Math.min(" + maxReadLen + ", Math.max(0, " + em.fileExpr(file) + ".lastReadLength()))";
    } else if (singleRecord && em.isDynamicOdoGroup(firstRec)) {
      readLenExpr = em.emitGroupEffectiveByteLengthExpr(firstRec, false);
    }
    String alphaExpr =
        "CblCodec.getAlpha(" + fdBuf + ", 0, " + readLenExpr + ", " + em.encodingExpr() + ")";
    if (intoRef.hasRefMod()) {
      if (!groupSend && firstRec.isNumeric()) {
        em.line(
            indent,
            em.emitWriteStmt(
                intoRef,
                em.moveArithEmitter.emitNumericItemAsAlpha(
                    firstRec, em.emitReadAtOffset(firstRec, "0"))));
        return;
      }
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      em.line(indent, em.emitWriteStmt(intoRef, alphaExpr));
      return;
    }
    if (groupSend || target.isGroup()) {
      // Multi-01 FDs, group records, and RECORD IS VARYING files always transfer raw record bytes
      // as a group move.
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
      em.moveArithEmitter.emitMoveFromItem(
          firstRec, em.emitReadAtOffset(firstRec, "0"), target, offExpr, indent);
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
          em.fileExpr(file)
              + ".writeRelative("
              + writeLenExpr
              + ", "
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      if (stmt.advancing() == null) {
        call = em.fileExpr(file) + ".write(" + writeLenExpr + ")";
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
            em.fileExpr(file)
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
      call =
          em.fileExpr(file) + ".writeSequentialRelative(" + writeLenExpr + ", " + maxKeyExpr + ")";
    }
    em.line(indent, "String " + tmp + " = " + call + ";");
    emitSetFileStatus(file, tmp, indent);
    if (syncSeqRelKey) {
      em.line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
      emitWriteLongToDataItem(
          file.relativeKey(), em.fileExpr(file) + ".lastRelativeKey()", indent + 1);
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
          em.fileExpr(file)
              + ".rewriteRelative("
              + writeLenExpr
              + ", "
              + emitReadDataItemAsLong(file.relativeKey())
              + ")";
    } else {
      call = em.fileExpr(file) + ".rewrite(" + writeLenExpr + ")";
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
          em.fileExpr(file)
              + ".startRelative("
              + emitReadDataItemAsLong(file.relativeKey())
              + ", "
              + opExpr
              + ")";
    } else {
      ResolvedDataItem keyItem = stmt.keyRef() != null ? em.resolve(stmt.keyRef()) : null;
      ResolvedFile.ResolvedFileKey fk = keyItem == null ? null : file.findKey(keyItem);
      if (fk == null && keyItem != null) {
        fk = file.findPrefixKey(keyItem);
      }
      String keyNameArg =
          (fk == null || fk == file.primaryKey())
              ? "null"
              : CodegenHelpers.escapeJavaString(fk.canonicalName());
      String prefixLenArg = null;
      if (stmt.keyRef() != null && stmt.keyRef().hasRefMod() && keyItem != null) {
        IdentifierRef.RefMod rm = stmt.keyRef().refMod();
        if (!(rm.start() instanceof OperandExpr(NumericLiteral sLit, SourceSpan ignoredStart)
            && sLit.value().compareTo(BigDecimal.ONE) == 0)) {
          String startVar = em.nextTemp();
          em.line(indent, "long " + startVar + " = " + em.emitSubscriptLongExpr(rm.start()) + ";");
          em.line(indent, "if (" + startVar + " != 1L) {");
          em.line(
              indent + 1,
              "throw new IllegalArgumentException(\"START KEY reference modification must start at position 1, got \" + "
                  + startVar
                  + ");");
          em.line(indent, "}");
        }
        int maxLen = keyItem.byteLength();
        if (rm.length() == null) {
          if (fk != null && maxLen < fk.byteLength()) {
            prefixLenArg = String.valueOf(maxLen);
          }
        } else if (rm.length() instanceof OperandExpr(NumericLiteral lLit, SourceSpan ignoredLen)
            && lLit.value().stripTrailingZeros().scale() <= 0
            && lLit.value().compareTo(BigDecimal.ONE) >= 0
            && lLit.value().compareTo(BigDecimal.valueOf(maxLen)) <= 0) {
          prefixLenArg = String.valueOf(lLit.value().intValueExact());
        } else {
          String lenVar = em.nextTemp();
          em.line(indent, "long " + lenVar + " = " + em.emitSubscriptLongExpr(rm.length()) + ";");
          em.line(indent, "if (" + lenVar + " < 1L || " + lenVar + " > " + maxLen + "L) {");
          em.line(
              indent + 1,
              "throw new IllegalArgumentException(\"START KEY prefix length must be between 1 and "
                  + maxLen
                  + ", got \" + "
                  + lenVar
                  + ");");
          em.line(indent, "}");
          prefixLenArg = "(int) " + lenVar;
        }
      } else if (fk != null && keyItem != null && keyItem.byteLength() < fk.byteLength()) {
        prefixLenArg = String.valueOf(keyItem.byteLength());
      }
      if (prefixLenArg != null) {
        call =
            em.fileExpr(file)
                + ".startIndexed("
                + keyNameArg
                + ", "
                + prefixLenArg
                + ", "
                + opExpr
                + ")";
      } else {
        call = em.fileExpr(file) + ".startIndexed(" + keyNameArg + ", " + opExpr + ")";
      }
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
          em.fileExpr(file) + ".deleteRelative(" + emitReadDataItemAsLong(file.relativeKey()) + ")";
    } else {
      call = em.fileExpr(file) + ".delete()";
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

  void emitCancel(CancelStmt stmt, int indent) {
    AnalyzedProgram.ResolvedNestedCall nested = em.program.resolvedNestedCancel(stmt);
    if (nested != null) {
      em.line(
          indent,
          em.ownerPrefix(nested.ancestorHops())
              + "_cblCancelNested_"
              + nested.cacheFieldBase()
              + "();");
      return;
    }
    em.line(
        indent, "_cblCtx.programRegistry().cancel(" + emitProgramTargetExpr(stmt.target()) + ");");
  }

  boolean emitCall(CallStmt stmt, int indent) {
    boolean hasOnEx = !stmt.onException().isEmpty();
    boolean hasNotOnEx = !stmt.notOnException().isEmpty();
    boolean hasExHandlers = hasOnEx || hasNotOnEx;
    String okVar = hasNotOnEx ? em.nextTemp() : null;

    if (hasExHandlers) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CONTROL_FLOW_SIGNAL);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CALL_EXCEPTION);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_LINKAGE_EXCEPTION);
      if (hasNotOnEx) {
        em.line(indent, "boolean " + okVar + " = false;");
      }
      em.line(indent, "try {");
    }

    int bodyIndent = hasExHandlers ? indent + 1 : indent;
    emitCallInvocation(stmt, bodyIndent);
    if (hasNotOnEx) {
      em.line(bodyIndent, okVar + " = true;");
    }

    if (hasExHandlers) {
      String sigVar = em.nextTemp();
      String exVar = em.nextTemp();
      em.line(indent, "} catch (CblControlFlowSignal " + sigVar + ") {");
      em.line(indent + 1, "throw " + sigVar + ";");
      em.line(indent, "} catch (CblCallException | CblLinkageException " + exVar + ") {");
      if (hasOnEx) {
        em.emitStatements(stmt.onException(), indent + 1);
      }
      em.line(indent, "}");
      if (hasNotOnEx) {
        em.line(indent, "if (" + okVar + ") {");
        em.emitStatements(stmt.notOnException(), indent + 1);
        em.line(indent, "}");
      }
    }
    return false;
  }

  private void emitCallInvocation(CallStmt stmt, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ARG);
    String targetExpr = emitProgramTargetExpr(stmt.target());
    List<String> objRefWriteBacks = new ArrayList<>();
    Map<ResolvedDataItem, String> objRefHolders = null;
    List<String> argExprs = new ArrayList<>(stmt.usingArgs().size() + 1);

    for (CallArg arg : stmt.usingArgs()) {
      if (arg.omitted()) {
        argExprs.add("CblArg.OMITTED");
        continue;
      }
      Operand op = arg.value();
      switch (arg.mode()) {
        case REFERENCE -> {
          IdentifierRef ref = (IdentifierRef) op;
          ResolvedDataItem item = em.resolve(ref);
          if (item.isObjectRef()) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_OBJECT_REF);
            if (em.isLinkageRefObject(item)) {
              em.usesRequireLinkageObj = true;
              argExprs.add(
                  "CblArg.objectRef(requireLinkageObj("
                      + em.linkageObjRefExpr(item)
                      + ", "
                      + CodegenHelpers.escapeJavaString(item.cobolName())
                      + "))");
            } else {
              boolean cacheable = ref.subscripts().isEmpty();
              String holderVar = null;
              if (cacheable && objRefHolders != null) {
                holderVar = objRefHolders.get(item);
              }
              if (holderVar == null) {
                holderVar = em.nextTemp();
                String objType = item.objectClassTypeName();
                em.line(
                    indent,
                    "CblObjectRef<"
                        + objType
                        + "> "
                        + holderVar
                        + " = new CblObjectRef<>("
                        + em.plainFieldExpr(item)
                        + ");");
                objRefWriteBacks.add(em.plainFieldExpr(item) + " = " + holderVar + ".get();");
                if (cacheable) {
                  if (objRefHolders == null) {
                    objRefHolders = new IdentityHashMap<>();
                  }
                  objRefHolders.put(item, holderVar);
                }
              }
              argExprs.add("CblArg.objectRef(" + holderVar + ")");
            }
          } else if (ref.hasRefMod()) {
            SliceExprs slice =
                emitBufferRefModSlice(
                    ref,
                    em.bufExpr(item),
                    em.emitOffsetExpr(item, ref.subscripts()),
                    em.emitGroupEffectiveByteLengthExpr(item, true),
                    indent);
            argExprs.add(
                "CblArg.byReference("
                    + slice.bufExpr()
                    + ", "
                    + slice.offExpr()
                    + ", "
                    + slice.lenExpr()
                    + ")");
          } else {
            String buf = em.bufExpr(item);
            String off = em.emitOffsetExpr(item, ref.subscripts());
            String len = String.valueOf(item.byteLength());
            argExprs.add("CblArg.byReference(" + buf + ", " + off + ", " + len + ")");
          }
        }
        case CONTENT -> {
          if (op instanceof IdentifierRef ref) {
            ResolvedRef resolved = em.resolveRef(ref);
            if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
              argExprs.add("CblArg.byContentValue(((long) " + em.indexFieldExpr(idx) + "))");
            } else {
              ResolvedDataItem item = em.resolve(ref);
              if (item.isBufferBacked()) {
                String buf = em.bufExpr(item);
                String off = em.emitOffsetExpr(item, ref.subscripts());
                if (ref.hasRefMod()) {
                  SliceExprs slice =
                      emitBufferRefModSlice(
                          ref, buf, off, em.emitGroupEffectiveByteLengthExpr(item, false), indent);
                  argExprs.add(
                      "CblArg.byContent("
                          + slice.bufExpr()
                          + ", "
                          + slice.offExpr()
                          + ", "
                          + slice.lenExpr()
                          + ")");
                } else {
                  String len = em.emitGroupEffectiveByteLengthExpr(item, false);
                  argExprs.add("CblArg.byContent(" + buf + ", " + off + ", " + len + ")");
                }
              } else if (item.isNumeric() || item.isUsageIndex()) {
                String tmpBuf = em.nextTemp();
                int byteLen = item.isUsageIndex() ? 4 : item.storageByteLength();
                em.line(indent, "byte[] " + tmpBuf + " = new byte[" + byteLen + "];");
                em.line(
                    indent,
                    em.emitWriteNumericToBufStmt(item, tmpBuf, "0", em.plainFieldExpr(item)));
                if (ref.hasRefMod()) {
                  SliceExprs slice =
                      emitBufferRefModSlice(ref, tmpBuf, "0", String.valueOf(byteLen), indent);
                  argExprs.add(
                      "CblArg.byContent("
                          + slice.bufExpr()
                          + ", "
                          + slice.offExpr()
                          + ", "
                          + slice.lenExpr()
                          + ")");
                } else {
                  argExprs.add("CblArg.byContent(" + tmpBuf + ", 0, " + byteLen + ")");
                }
              } else if (item.isObjectRef()) {
                argExprs.add("CblArg.byValue(" + em.emitRead(ref) + ")");
              } else {
                em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
                argExprs.add(
                    "CblArg.byContent(CblInterop.stringToBytes("
                        + em.emitRead(ref)
                        + ", "
                        + em.encodingExpr()
                        + "))");
              }
            }
          } else if (op instanceof StringLiteral sLit) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            argExprs.add(
                "CblArg.byContent(CblInterop.stringToBytes("
                    + CodegenHelpers.escapeJavaString(sLit.value())
                    + ", "
                    + em.encodingExpr()
                    + "))");
          } else if (op instanceof NumericLiteral) {
            argExprs.add("CblArg.byContentValue(" + emitCallValueExpr(op) + ")");
          } else if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO) {
            argExprs.add("CblArg.byContentValue(0L)");
          } else if (op instanceof FigurativeLiteral fig) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
            argExprs.add(
                "CblArg.byContent(CblInterop.stringToBytes("
                    + em.emitFigurativeSingleChar(fig)
                    + ", "
                    + em.encodingExpr()
                    + "))");
          } else if (op instanceof FunctionCall fn) {
            if (em.controlFlowExprEmitter.isFunctionNumeric(fn)) {
              argExprs.add("CblArg.byContentValue(" + emitCallValueExpr(fn) + ")");
            } else {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
              argExprs.add(
                  "CblArg.byContent(CblInterop.stringToBytes("
                      + emitCallValueExpr(fn)
                      + ", "
                      + em.encodingExpr()
                      + "))");
            }
          }
        }
        case VALUE -> {
          if (arg.value() != null) {
            argExprs.add("CblArg.byValue(" + emitCallValueExpr(arg.value()) + ")");
          } else {
            String exactLong = em.controlFlowExprEmitter.tryEmitExactLong(arg.valueExpr());
            if (exactLong != null) {
              argExprs.add("CblArg.byValue(" + exactLong + ")");
            } else if (em.controlFlowExprEmitter.exprContainsFloatingPoint(arg.valueExpr())) {
              argExprs.add(
                  "CblArg.byValue("
                      + em.controlFlowExprEmitter.emitDoubleExpr(arg.valueExpr())
                      + ")");
            } else {
              argExprs.add(
                  "CblArg.byValue("
                      + em.controlFlowExprEmitter.emitBigDecimalExpr(arg.valueExpr())
                      + ")");
            }
          }
        }
      }
    }

    IdentifierRef retRef = stmt.returningTarget();
    ResolvedDataItem retItem = retRef != null ? em.resolve(retRef) : null;
    String retBufVar = null;
    String retOffVar = null;
    String retLenVar = null;
    if (retItem != null && !retItem.isObjectRef() && retItem.isBufferBacked()) {
      retBufVar = em.nextTemp();
      retOffVar = em.nextTemp();
      retLenVar = em.nextTemp();
      em.line(indent, "byte[] " + retBufVar + " = " + em.bufExpr(retItem) + ";");
      em.line(
          indent,
          "int " + retOffVar + " = " + em.emitOffsetExpr(retItem, retRef.subscripts()) + ";");
      em.line(indent, "int " + retLenVar + " = " + retItem.byteLength() + ";");
      argExprs.add("CblArg.byReference(" + retBufVar + ", " + retOffVar + ", " + retLenVar + ")");
    }

    String argsArray =
        argExprs.isEmpty()
            ? "new CblArg[0]"
            : "new CblArg[] { " + String.join(", ", argExprs) + " }";
    String hasRetExpr = retItem != null ? "true" : "false";
    AnalyzedProgram.ResolvedNestedCall nested = em.program.resolvedNestedCall(stmt);
    String callExpr;
    if (nested != null) {
      callExpr =
          em.ownerPrefix(nested.ancestorHops())
              + "_cblCallNested_"
              + nested.cacheFieldBase()
              + "("
              + argsArray
              + ", "
              + hasRetExpr
              + ")";
    } else {
      callExpr =
          "_cblCtx.programRegistry().call("
              + targetExpr
              + ", "
              + argsArray
              + ", "
              + hasRetExpr
              + ", "
              + em.program.javaClassName()
              + ".class)";
    }

    if (!objRefWriteBacks.isEmpty()) {
      String retVar = retItem != null ? em.nextTemp() : null;
      if (retVar != null) {
        em.line(indent, "Object " + retVar + ";");
      }
      em.line(indent, "try {");
      em.line(indent + 1, retVar != null ? retVar + " = " + callExpr + ";" : callExpr + ";");
      em.line(indent, "} finally {");
      for (String wb : objRefWriteBacks) {
        em.line(indent + 1, wb);
      }
      em.line(indent, "}");
      if (retVar != null) {
        // Assign RETURNING after BY REFERENCE write-backs so an aliased item keeps the return
        // value.
        emitCallResultAssign(retItem, retRef, retBufVar, retOffVar, retLenVar, retVar, indent);
      }
    } else if (retItem != null) {
      String retVar = em.nextTemp();
      em.line(indent, "Object " + retVar + " = " + callExpr + ";");
      emitCallResultAssign(retItem, retRef, retBufVar, retOffVar, retLenVar, retVar, indent);
    } else {
      em.line(indent, callExpr + ";");
    }
  }

  private void emitCallResultAssign(
      ResolvedDataItem retItem,
      IdentifierRef retRef,
      String retBufVar,
      String retOffVar,
      String retLenVar,
      String retVar,
      int indent) {
    if (retItem.isObjectRef()) {
      String retType = retItem.objectClassTypeName();
      String cast = "java.lang.Object".equals(retType) ? "" : "(" + retType + ") ";
      em.line(indent, em.emitWriteStmt(retRef, cast + retVar));
      return;
    }
    if (retBufVar != null) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      em.line(
          indent,
          "if ("
              + retVar
              + " instanceof CblSlice _rs"
              + retVar
              + " && (_rs"
              + retVar
              + ".buf() != "
              + retBufVar
              + " || _rs"
              + retVar
              + ".offset() != "
              + retOffVar
              + ")) {");
      em.line(
          indent + 1,
          "System.arraycopy(_rs"
              + retVar
              + ".buf(), _rs"
              + retVar
              + ".offset(), "
              + retBufVar
              + ", "
              + retOffVar
              + ", Math.min(_rs"
              + retVar
              + ".length(), "
              + retLenVar
              + "));");
      if (retItem.isNumeric()) {
        String nVar = "_rn" + retVar;
        em.line(indent, "} else if (" + retVar + " instanceof Number " + nVar + ") {");
        em.emitNumberDispatchToBuf(retItem, retBufVar, retOffVar, nVar, indent + 1);
      } else if (retItem.isString()) {
        em.line(indent, "} else if (" + retVar + " instanceof String _rst" + retVar + ") {");
        em.line(indent + 1, em.emitWriteStmtAtOffset(retItem, retOffVar, "_rst" + retVar));
      }
      em.line(indent, "}");
    }
  }

  private record SliceExprs(String bufExpr, String offExpr, String lenExpr) {}

  private SliceExprs emitBufferRefModSlice(
      IdentifierRef ref, String baseBuf, String baseOff, String totalLenExpr, int indent) {
    String totalVar = em.nextTemp();
    String rmStartVar = em.nextTemp();
    String rmOffVar = em.nextTemp();
    String rmLenVar = em.nextTemp();
    em.line(indent, "int " + totalVar + " = " + totalLenExpr + ";");
    em.line(
        indent,
        "long " + rmStartVar + " = " + em.emitSubscriptLongExpr(ref.refMod().start()) + ";");
    if (ref.refMod().length() != null) {
      String rawLenVar = em.nextTemp();
      em.line(
          indent,
          "long " + rawLenVar + " = " + em.emitSubscriptLongExpr(ref.refMod().length()) + ";");
      em.line(
          indent,
          "if ("
              + rmStartVar
              + " < 1L || "
              + rmStartVar
              + " > "
              + totalVar
              + " || "
              + rawLenVar
              + " < 1L || "
              + rawLenVar
              + " > ("
              + totalVar
              + " - "
              + rmStartVar
              + " + 1L)) {");
      em.line(
          indent + 1,
          "throw new IndexOutOfBoundsException(\"COBOL reference modification out of bounds\");");
      em.line(indent, "}");
      em.line(indent, "int " + rmLenVar + " = (int) " + rawLenVar + ";");
    } else {
      em.line(indent, "if (" + rmStartVar + " < 1L || " + rmStartVar + " > " + totalVar + ") {");
      em.line(
          indent + 1,
          "throw new IndexOutOfBoundsException(\"COBOL reference modification out of bounds\");");
      em.line(indent, "}");
      em.line(indent, "int " + rmLenVar + " = " + totalVar + " - (int) (" + rmStartVar + " - 1L);");
    }
    em.line(indent, "int " + rmOffVar + " = (" + baseOff + ") + (int) (" + rmStartVar + " - 1L);");
    return new SliceExprs(baseBuf, rmOffVar, rmLenVar);
  }

  private String emitCallValueExpr(Operand op) {
    if (op instanceof StringLiteral sLit) {
      return CodegenHelpers.escapeJavaString(sLit.value());
    }
    if (op instanceof NumericLiteral nLit) {
      BigDecimal bd = nLit.value();
      if (bd.scale() <= 0) {
        try {
          return bd.longValueExact() + "L";
        } catch (ArithmeticException ignoredEx) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
          return "new BigDecimal(\"" + bd.toPlainString() + "\")";
        }
      }
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      return "new BigDecimal(\"" + bd.toPlainString() + "\")";
    }
    if (op instanceof FigurativeLiteral fig) {
      if (fig.kind() == FigurativeKind.ZERO) {
        return "0L";
      }
      return em.emitFigurativeSingleChar(fig);
    }
    if (op instanceof FunctionCall fn) {
      if (em.controlFlowExprEmitter.isFunctionNumeric(fn)) {
        String exactLong =
            em.controlFlowExprEmitter.tryEmitExactLong(new OperandExpr(fn, fn.span()));
        if (exactLong != null) {
          return exactLong;
        }
        return em.controlFlowExprEmitter.emitNumericFunctionAsBigDecimal(fn);
      }
      return em.controlFlowExprEmitter.emitAlphaFunctionCall(fn);
    }
    if (op instanceof IdentifierRef ref) {
      ResolvedRef resolved = em.resolveRef(ref);
      if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
        return "((long) " + em.indexFieldExpr(idx) + ")";
      }
      return em.emitRead(ref);
    }
    return emitOperandAsString(op);
  }

  private String emitProgramTargetExpr(Operand target) {
    if (target instanceof StringLiteral sLit) {
      return CodegenHelpers.escapeJavaString(
          sLit.value().trim().toUpperCase(java.util.Locale.ROOT));
    }
    if (target instanceof IdentifierRef ref) {
      return em.stringTableEmitter.emitStringOperand(ref) + ".trim()";
    }
    return emitOperandAsString(target) + ".trim()";
  }
}
