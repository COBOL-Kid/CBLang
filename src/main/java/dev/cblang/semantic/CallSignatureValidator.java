package dev.cblang.semantic;

import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallArgMode;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.Operand;
import dev.cblang.ast.Program;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.Usage;
import dev.cblang.ast.UsingParam;
import dev.cblang.diagnostic.DiagnosticBag;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class CallSignatureValidator {
  private CallSignatureValidator() {}

  static void validateStaticCallsRecursive(
      AnalyzedProgram prog,
      Map<String, AnalyzedProgram> nestedByKey,
      Set<String> enclosingKeys,
      Map<String, AnalyzedProgram> topByIdKey,
      Map<Program, List<CallStmt>> callsByProgram,
      DiagnosticBag diagnostics) {
    List<CallStmt> calls = callsByProgram.getOrDefault(prog.ast(), List.of());
    for (CallStmt call : calls) {
      if (!(call.target() instanceof StringLiteral strLit)) {
        continue;
      }
      String targetKey = NamingUtil.canonicalCobolKey(strLit.value().trim());
      AnalyzedProgram targetProg;
      AnalyzedProgram.ResolvedNestedCall nestedCall = prog.resolvedNestedCall(call);
      if (nestedCall != null) {
        targetProg = nestedByKey.get(targetKey);
      } else if (enclosingKeys.contains(targetKey)) {
        // Enclosing ancestor CALL was already diagnosed as an error in ProcedureStatementAnalyzer.
        continue;
      } else {
        targetProg = topByIdKey.get(targetKey);
      }
      if (targetProg == null) {
        continue;
      }
      validateStaticCallSignature(prog, call, strLit.value().trim(), targetProg, diagnostics);
    }
    if (!prog.nestedPrograms().isEmpty()) {
      Set<String> childEnclosing = new HashSet<>(enclosingKeys);
      if (!prog.ast().programId().isBlank()) {
        childEnclosing.add(NamingUtil.canonicalCobolKey(prog.ast().programId().trim()));
      }
      for (AnalyzedProgram child : prog.nestedPrograms()) {
        validateStaticCallsRecursive(
            child, nestedByKey, childEnclosing, topByIdKey, callsByProgram, diagnostics);
      }
    }
  }

  private static void validateStaticCallSignature(
      AnalyzedProgram caller,
      CallStmt call,
      String targetName,
      AnalyzedProgram callee,
      DiagnosticBag diagnostics) {
    List<CallArg> args = call.usingArgs();
    List<AnalyzedProgram.ResolvedUsingParam> params = callee.resolvedUsingParams();
    if (args.size() != params.size()) {
      diagnostics.error(
          call.span(),
          "CALL '"
              + targetName
              + "' passed "
              + args.size()
              + " argument(s), but program '"
              + callee.ast().programId()
              + "' declares "
              + params.size()
              + " USING parameter(s)");
      return;
    }
    for (int i = 0; i < args.size(); i++) {
      CallArg arg = args.get(i);
      AnalyzedProgram.ResolvedUsingParam param = params.get(i);
      if (arg.omitted()) {
        if (param.mode() == UsingParam.ParamMode.VALUE) {
          diagnostics.error(
              arg.span(),
              "OMITTED cannot be passed to BY VALUE parameter '"
                  + param.item().cobolName()
                  + "' of '"
                  + callee.ast().programId()
                  + "'");
        }
        continue;
      }
      if (arg.mode() == CallArgMode.VALUE && param.mode() == UsingParam.ParamMode.REFERENCE) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " passed BY VALUE to BY REFERENCE parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      if (arg.mode() == CallArgMode.REFERENCE && param.mode() == UsingParam.ParamMode.VALUE) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " passed BY REFERENCE to BY VALUE parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      boolean paramIsObj = param.item().isObjectRef();
      boolean argIsObjOrNull = isObjectOrNullArg(caller, arg);
      if (paramIsObj && !argIsObjOrNull) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " must be an OBJECT REFERENCE (or NULL) for parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      if (!paramIsObj && argIsObjOrNull) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (i + 1)
                + " cannot pass OBJECT REFERENCE/NULL to non-object parameter '"
                + param.item().cobolName()
                + "'");
        continue;
      }
      if (arg.mode() == CallArgMode.CONTENT
          && param.mode() == UsingParam.ParamMode.VALUE
          && param.item().isNumeric()
          && !param.item().isGroup()) {
        validateByContentToNumericByValue(caller, arg, i, targetName, param, diagnostics);
      }
    }
    if (call.returningTarget() != null) {
      if (callee.resolvedReturningItem() == null) {
        diagnostics.error(
            call.returningTarget().span(),
            "CALL '"
                + targetName
                + "' specifies RETURNING, but program '"
                + callee.ast().programId()
                + "' does not declare PROCEDURE DIVISION RETURNING");
      } else {
        ResolvedRef retResolved = caller.resolve(call.returningTarget());
        if (retResolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem retItem)) {
          boolean calleeIsObj = callee.resolvedReturningItem().isObjectRef();
          boolean callerIsObj = retItem.isObjectRef();
          if (calleeIsObj && !callerIsObj) {
            diagnostics.error(
                call.returningTarget().span(),
                "CALL '"
                    + targetName
                    + "' RETURNING target '"
                    + retItem.cobolName()
                    + "' must be an OBJECT REFERENCE to receive RETURNING item '"
                    + callee.resolvedReturningItem().cobolName()
                    + "'");
          } else if (!calleeIsObj && callerIsObj) {
            diagnostics.error(
                call.returningTarget().span(),
                "CALL '"
                    + targetName
                    + "' RETURNING target '"
                    + retItem.cobolName()
                    + "' cannot be an OBJECT REFERENCE for non-object RETURNING item '"
                    + callee.resolvedReturningItem().cobolName()
                    + "'");
          }
        }
      }
    }
  }

  private static void validateByContentToNumericByValue(
      AnalyzedProgram caller,
      CallArg arg,
      int argIndex,
      String targetName,
      AnalyzedProgram.ResolvedUsingParam param,
      DiagnosticBag diagnostics) {
    Operand value = arg.value();
    if (value instanceof IdentifierRef argRef) {
      if (argRef.hasRefMod()) {
        diagnostics.error(
            arg.span(),
            "CALL '"
                + targetName
                + "' argument "
                + (argIndex + 1)
                + " passed BY CONTENT is reference-modified and incompatible with numeric BY VALUE"
                + " parameter '"
                + param.item().cobolName()
                + "'; use BY VALUE or a matching numeric item");
        return;
      }
      ResolvedRef resolved = caller.resolve(argRef);
      if (resolved instanceof ResolvedRef.IndexNameRef) {
        return;
      }
      if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem argItem)) {
        if (argItem.isUsageIndex() || !argItem.isNumeric() || argItem.isGroup()) {
          diagnostics.error(
              arg.span(),
              "CALL '"
                  + targetName
                  + "' argument "
                  + (argIndex + 1)
                  + " passed BY CONTENT is non-numeric ('"
                  + argItem.cobolName()
                  + "') and incompatible with numeric BY VALUE parameter '"
                  + param.item().cobolName()
                  + "'; use BY VALUE or a matching numeric item");
          return;
        }
        if (canonicalNumericUsage(argItem.effectiveUsage())
                != canonicalNumericUsage(param.item().effectiveUsage())
            || argItem.storageByteLength() != param.item().storageByteLength()
            || argItem.signed() != param.item().signed()
            || argItem.signMode() != param.item().signMode()
            || argItem.fractionalDigits() != param.item().fractionalDigits()
            || argItem.scalingPositions() != param.item().scalingPositions()) {
          diagnostics.error(
              arg.span(),
              "CALL '"
                  + targetName
                  + "' argument "
                  + (argIndex + 1)
                  + " passed BY CONTENT has incompatible numeric USAGE/PIC for BY VALUE parameter '"
                  + param.item().cobolName()
                  + "'; use BY VALUE or matching storage layout");
        }
      }
      return;
    }
    if (value instanceof StringLiteral
        || (value instanceof FigurativeLiteral fig && fig.kind() != FigurativeKind.ZERO)) {
      diagnostics.error(
          arg.span(),
          "CALL '"
              + targetName
              + "' argument "
              + (argIndex + 1)
              + " passed BY CONTENT is a non-numeric literal and incompatible with numeric BY VALUE"
              + " parameter '"
              + param.item().cobolName()
              + "'; use BY VALUE or a numeric literal");
    }
  }

  private static Usage canonicalNumericUsage(Usage usage) {
    return switch (usage) {
      case COMP, COMP_4, BINARY -> Usage.BINARY;
      case COMP_3, PACKED_DECIMAL -> Usage.PACKED_DECIMAL;
      default -> usage;
    };
  }

  private static boolean isObjectOrNullArg(AnalyzedProgram caller, CallArg arg) {
    if (arg.value() instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
      return true;
    }
    if (arg.value() instanceof IdentifierRef ref) {
      ResolvedRef resolved = caller.resolve(ref);
      return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
          && item.isObjectRef();
    }
    return false;
  }
}
