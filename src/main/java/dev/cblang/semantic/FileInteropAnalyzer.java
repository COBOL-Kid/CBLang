package dev.cblang.semantic;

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
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OpenMode;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.SourceSpan;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class FileInteropAnalyzer {
  private final SemanticAnalyzer sem;

  FileInteropAnalyzer(SemanticAnalyzer sem) {
    this.sem = sem;
  }

  Class<?> resolveObjectRefClass(ResolvedDataItem item) {
    if (item == null || !item.isObjectRef()) {
      return null;
    }
    if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
      return Throwable.class;
    }
    return item.resolvedObjectClass();
  }

  void analyzeInvoke(InvokeStmt stmt) {
    IdentifierRef targetRef = stmt.target();
    boolean isClassAliasTarget = false;
    Class<?> ownerClass = null;
    boolean targetValid = true;

    if (targetRef.qualifiers().isEmpty()
        && targetRef.subscripts().isEmpty()
        && !targetRef.hasRefMod()) {
      String key = NamingUtil.canonicalCobolKey(targetRef.name());
      if (sem.loadedClasses.containsKey(key)) {
        isClassAliasTarget = true;
        ownerClass = sem.loadedClasses.get(key);
        String shadowReason = sem.describeProgramIdShadowing(ownerClass);
        if (shadowReason != null) {
          sem.diagnostics.error(
              targetRef.span(), "REPOSITORY class '" + ownerClass.getName() + "' " + shadowReason);
          targetValid = false;
        }
      } else if (sem.invalidRepositoryAliases.contains(key)) {
        isClassAliasTarget = true;
        targetValid = false;
      }
    }

    if (!isClassAliasTarget) {
      ResolvedDataItem targetItem = sem.resolveDataItemRead(targetRef, "INVOKE");
      if (targetItem == null) {
        targetValid = false;
      } else if (!targetItem.isObjectRef()) {
        sem.diagnostics.error(
            targetRef.span(),
            "INVOKE target '"
                + targetItem.cobolName()
                + "' must be a REPOSITORY class alias or USAGE OBJECT REFERENCE item");
        targetValid = false;
      } else {
        ownerClass = resolveObjectRefClass(targetItem);
        if (ownerClass == null) {
          targetValid = false;
        }
      }
    }

    boolean isConstructor = stmt.methodName().equals("NEW");
    if (isConstructor && !isClassAliasTarget && targetValid) {
      sem.diagnostics.error(
          stmt.methodNameSpan(),
          "Constructor \"NEW\" must be invoked on a REPOSITORY class alias, not an object"
              + " instance");
      targetValid = false;
    }

    // Analyze USING arguments
    List<ClasspathResolver.CobolArg> cobolArgs = new ArrayList<>(stmt.arguments().size());
    List<ResolvedDataItem> argDataItems = new ArrayList<>(stmt.arguments().size());
    boolean argsValid = true;
    for (InvokeStmt.UsingArg usingArg : stmt.arguments()) {
      Operand op = usingArg.operand();
      ResolvedDataItem argItem = null;
      if (usingArg.mode() == InvokeStmt.PassingMode.BY_REFERENCE) {
        if (!(op instanceof IdentifierRef ref)) {
          sem.diagnostics.error(
              op.span(), "INVOKE USING BY REFERENCE argument must be a mutable data item");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        if (ref.hasRefMod()) {
          sem.diagnostics.error(
              ref.span(), "INVOKE USING BY REFERENCE argument cannot use reference modification");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        argItem = sem.resolveDataItemWrite(ref, "INVOKE USING BY REFERENCE");
        if (argItem == null) {
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        if (argItem == SymbolTable.EXCEPTION_OBJECT_ITEM) {
          sem.diagnostics.error(
              ref.span(), "Special register EXCEPTION-OBJECT cannot be passed BY REFERENCE");
          argsValid = false;
          cobolArgs.add(null);
          argDataItems.add(null);
          continue;
        }
        cobolArgs.add(classifyDataItemArg(argItem));
        argDataItems.add(argItem);
      } else {
        ClasspathResolver.CobolArg classified = classifyOperandArg(op);
        if (classified == null) {
          argsValid = false;
        }
        if (op instanceof IdentifierRef ref
            && !ref.hasRefMod()
            && sem.resolvedRefs.get(ref)
                instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          argItem = item;
        }
        cobolArgs.add(classified);
        argDataItems.add(argItem);
      }
    }

    // Resolve RETURNING target (always analyze ref even if call fails)
    ResolvedDataItem returningItem = null;
    boolean returningValid = true;
    if (stmt.returningTarget() != null) {
      if (stmt.returningTarget().hasRefMod()) {
        sem.diagnostics.error(
            stmt.returningTarget().span(),
            "INVOKE RETURNING target cannot use reference modification");
        returningValid = false;
      } else {
        returningItem = sem.resolveDataItemWrite(stmt.returningTarget(), "INVOKE RETURNING");
        if (returningItem == null) {
          returningValid = false;
        } else if (returningItem == SymbolTable.EXCEPTION_OBJECT_ITEM) {
          sem.diagnostics.error(
              stmt.returningTarget().span(), "Special register EXCEPTION-OBJECT is read-only");
          returningValid = false;
        }
      }
    }

    if (targetValid && argsValid && ownerClass != null && !stmt.methodName().isBlank()) {
      try {
        ClasspathResolver resolver = sem.resolverSupplier.get();
        ClasspathResolver.ResolveResult res =
            isConstructor
                ? resolver.resolveConstructor(ownerClass, cobolArgs, sem.effectivePackage)
                : resolver.resolveMethod(
                    ownerClass,
                    stmt.methodName(),
                    isClassAliasTarget,
                    cobolArgs,
                    sem.effectivePackage);
        switch (res) {
          case ClasspathResolver.ResolveResult.NotFound(String reason) ->
              sem.diagnostics.error(stmt.methodNameSpan(), reason);
          case ClasspathResolver.ResolveResult.Ambiguous(List<String> sigs) ->
              sem.diagnostics.error(
                  stmt.methodNameSpan(),
                  "Ambiguous INVOKE call for '"
                      + stmt.methodName()
                      + "' on '"
                      + ClasspathResolver.javaSourceTypeName(ownerClass)
                      + "'; matching overloads: "
                      + String.join(", ", sigs));
          case ClasspathResolver.ResolveResult.Found found -> {
            java.lang.reflect.Executable exec = found.executable();
            boolean usedVarArgs = found.usedVarArgs();
            boolean directVarArgs = found.directVarArgs();
            int fixedParamCount = found.fixedParamCount();
            Class<?>[] paramTypes = found.resolvedParamTypes();
            Class<?> resolvedReturnType = found.resolvedReturnType();
            List<ResolvedInvoke.ResolvedInvokeArg> resolvedArgs =
                new ArrayList<>(stmt.arguments().size());
            boolean usesRawTypes = usesRawGenericType(ownerClass);
            String varArgComponentJavaTypeName = null;
            if (usedVarArgs) {
              Class<?> varArgComp =
                  ClasspathResolver.varArgComponentType(paramTypes, fixedParamCount, cobolArgs);
              varArgComponentJavaTypeName = ClasspathResolver.javaSourceTypeName(varArgComp);
              sem.recordReferencedInteropType(varArgComp);
              String varArgShadowReason = sem.describeProgramIdShadowing(varArgComp);
              if (varArgShadowReason != null) {
                sem.diagnostics.error(
                    stmt.span(),
                    "Varargs element type '"
                        + varArgComponentJavaTypeName
                        + "' of '"
                        + stmt.methodName()
                        + "' "
                        + varArgShadowReason);
              }
              if (usesRawGenericType(varArgComp)) {
                usesRawTypes = true;
              }
            }
            for (int i = 0; i < stmt.arguments().size(); i++) {
              InvokeStmt.UsingArg uArg = stmt.arguments().get(i);
              ClasspathResolver.CobolArg cArg = cobolArgs.get(i);
              ResolvedDataItem argItem = argDataItems.get(i);
              Class<?> paramType =
                  usedVarArgs && i >= fixedParamCount
                      ? paramTypes[fixedParamCount].getComponentType()
                      : paramTypes[i];
              if (cArg.kind() == ClasspathResolver.CobolArgKind.NULL_LITERAL
                  && !(usedVarArgs && i >= fixedParamCount)) {
                sem.recordReferencedInteropType(paramType);
                String argShadowReason = sem.describeProgramIdShadowing(paramType);
                if (argShadowReason != null) {
                  sem.diagnostics.error(
                      uArg.operand().span(),
                      "Parameter type '"
                          + ClasspathResolver.javaSourceTypeName(paramType)
                          + "' for NULL argument of '"
                          + stmt.methodName()
                          + "' "
                          + argShadowReason);
                }
              }
              if (usesRawGenericType(paramType)) {
                usesRawTypes = true;
              }
              ResolvedInvoke.MarshalKind mk = marshalKindForArg(cArg, paramType);
              boolean copyBack =
                  uArg.mode() == InvokeStmt.PassingMode.BY_REFERENCE
                      && paramType == byte[].class
                      && argItem != null
                      && (argItem.isGroup() || argItem.isString());
              resolvedArgs.add(
                  new ResolvedInvoke.ResolvedInvokeArg(
                      uArg, ClasspathResolver.javaSourceTypeName(paramType), mk, copyBack));
            }

            Class<?> returnType = isConstructor ? ownerClass : resolvedReturnType;
            if (usesRawGenericType(returnType)) {
              usesRawTypes = true;
            }
            ResolvedInvoke.MarshalKind retMarshal = ResolvedInvoke.MarshalKind.VOID;
            boolean retBoxed = false;
            if (stmt.returningTarget() != null && returningValid && returningItem != null) {
              if (returnType == void.class) {
                sem.diagnostics.error(
                    stmt.returningTarget().span(),
                    "Cannot use RETURNING with void method '" + stmt.methodName() + "'");
              } else if (!ClasspathResolver.isAccessibleReturnType(returnType)) {
                sem.diagnostics.error(
                    stmt.returningTarget().span(),
                    "Return type '"
                        + returnType.getTypeName()
                        + "' of method '"
                        + stmt.methodName()
                        + "' is not publicly accessible from COBOL program");
              } else {
                sem.recordReferencedInteropType(returnType);
                String returnShadowReason = sem.describeProgramIdShadowing(returnType);
                if (returnShadowReason != null) {
                  sem.diagnostics.error(
                      stmt.returningTarget().span(),
                      "Return type '"
                          + ClasspathResolver.javaSourceTypeName(returnType)
                          + "' of method '"
                          + stmt.methodName()
                          + "' "
                          + returnShadowReason);
                } else {
                  retMarshal =
                      validateAndClassifyReturn(
                          returnType, returningItem, stmt.returningTarget().span());
                  retBoxed = isBoxedReturnType(returnType);
                }
              }
            }

            boolean throwsChecked = false;
            boolean throwsThrowable = false;
            for (Class<?> exType : exec.getExceptionTypes()) {
              if (!RuntimeException.class.isAssignableFrom(exType)
                  && !Error.class.isAssignableFrom(exType)) {
                throwsChecked = true;
                if (!Exception.class.isAssignableFrom(exType)) {
                  throwsThrowable = true;
                }
              }
            }

            ResolvedInvoke.InvokeKind kind =
                isConstructor
                    ? ResolvedInvoke.InvokeKind.CONSTRUCTOR
                    : (isClassAliasTarget
                        ? ResolvedInvoke.InvokeKind.STATIC_METHOD
                        : ResolvedInvoke.InvokeKind.INSTANCE_METHOD);
            sem.resolvedInvokes.put(
                stmt,
                new ResolvedInvoke(
                    kind,
                    ClasspathResolver.javaSourceTypeName(ownerClass),
                    stmt.methodName(),
                    resolvedArgs,
                    usedVarArgs,
                    fixedParamCount,
                    ClasspathResolver.javaSourceTypeName(returnType),
                    retMarshal,
                    retBoxed,
                    throwsChecked,
                    throwsThrowable,
                    usesRawTypes,
                    varArgComponentJavaTypeName,
                    directVarArgs));
          }
        }
      } catch (LinkageError | TypeNotPresentException e) {
        String ownerLabel;
        try {
          ownerLabel = ClasspathResolver.javaSourceTypeName(ownerClass);
        } catch (LinkageError | TypeNotPresentException ignored) {
          ownerLabel = ownerClass.getName();
        }
        sem.diagnostics.error(
            stmt.methodNameSpan(),
            "Cannot inspect signature of '"
                + stmt.methodName()
                + "' on '"
                + ownerLabel
                + "': missing dependency ("
                + e.getMessage()
                + ")");
      }
    }

    sem.stmtAnalyzer.analyzeStatements(stmt.onException());
    sem.stmtAnalyzer.analyzeStatements(stmt.notOnException());
  }

  private static boolean usesRawGenericType(Class<?> type) {
    Class<?> c = type;
    while (c != null && c.isArray()) {
      c = c.getComponentType();
    }
    for (Class<?> cur = c; cur != null; ) {
      if (cur.getTypeParameters().length > 0) {
        return true;
      }
      cur =
          java.lang.reflect.Modifier.isStatic(cur.getModifiers()) ? null : cur.getEnclosingClass();
    }
    return false;
  }

  private ClasspathResolver.CobolArg classifyOperandArg(Operand op) {
    return switch (op) {
      case IdentifierRef ref -> {
        ResolvedRef resolved = sem.resolveRef(ref);
        if (resolved == null) {
          yield null;
        }
        if (ref.hasRefMod()) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
        }
        yield switch (resolved) {
          case ResolvedRef.IndexNameRef ignored ->
              ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
          case ResolvedRef.ConditionNameRef(ResolvedConditionName cond) -> {
            sem.diagnostics.error(
                ref.span(),
                "Condition name '" + cond.cobolName() + "' cannot be passed as INVOKE argument");
            yield null;
          }
          case ResolvedRef.DataItemRef(ResolvedDataItem item) -> classifyDataItemArg(item);
        };
      }
      case StringLiteral ignored ->
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      case NumericLiteral num -> {
        if (num.raw().indexOf('.') >= 0) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
        }
        try {
          long v = Long.parseLong(num.raw());
          if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
            yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
          }
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_64);
        } catch (NumberFormatException e) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_UNSCALED);
        }
      }
      case FigurativeLiteral fig -> {
        if (fig.kind() == FigurativeKind.NULL) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);
        }
        if (fig.kind() == FigurativeKind.ZERO) {
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
        }
        yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      }
      case FunctionCall fn -> {
        SemanticAnalyzer.ExprKind k = sem.stmtAnalyzer.analyzeFunctionCall(fn);
        if (k == SemanticAnalyzer.ExprKind.UNKNOWN) {
          yield null;
        }
        if (k == SemanticAnalyzer.ExprKind.NUMERIC) {
          if (sem.stmtAnalyzer.isIntegerFunctionCall(fn)) {
            ClasspathResolver.CobolArgKind intKind =
                "LENGTH".equalsIgnoreCase(fn.name())
                    ? ClasspathResolver.CobolArgKind.INT_32
                    : (sem.stmtAnalyzer.isLongRangeIntegerFunctionCall(fn)
                        ? ClasspathResolver.CobolArgKind.INT_64
                        : ClasspathResolver.CobolArgKind.DECIMAL_UNSCALED);
            yield ClasspathResolver.CobolArg.of(intKind);
          }
          yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
        }
        yield ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      }
    };
  }

  private ClasspathResolver.CobolArg classifyDataItemArg(ResolvedDataItem item) {
    if (item.isObjectRef()) {
      Class<?> cls = resolveObjectRefClass(item);
      return cls != null ? ClasspathResolver.CobolArg.objectRef(cls) : null;
    }
    if (item.isGroup()) {
      return ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.GROUP);
    }
    if (item.isUsageIndex()) {
      return ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
    }
    return switch (item.javaType()) {
      case STRING -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      case INT -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      case LONG -> {
        // COMP-5 and buffer-backed binary items can hold their full native binary range
        // (including trailing-P scaling), not just the declared PIC digit count.
        boolean fitsInt =
            (item.isComp5()
                    || (item.isBufferBacked()
                        && DataLayoutCalculator.isBinaryUsage(item.effectiveUsage())))
                ? DataLayoutCalculator.binaryFitsInt(
                    item.storageByteLength(), item.signed(), item.scalingPositions())
                : item.integerDigits() <= 9;
        yield fitsInt
            ? ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32)
            : ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_64);
      }
      case BIG_DECIMAL ->
          item.fractionalDigits() == 0
              ? ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_UNSCALED)
              : ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DECIMAL_SCALED);
      case FLOAT -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.FLOAT);
      case DOUBLE -> ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.DOUBLE);
      case OBJECT_REF -> ClasspathResolver.CobolArg.objectRef(Object.class);
    };
  }

  private static ResolvedInvoke.MarshalKind marshalKindForArg(
      ClasspathResolver.CobolArg arg, Class<?> paramType) {
    if (arg.kind() == ClasspathResolver.CobolArgKind.NULL_LITERAL) {
      return ResolvedInvoke.MarshalKind.NULL;
    }
    if (arg.kind() == ClasspathResolver.CobolArgKind.OBJECT_REF) {
      return ResolvedInvoke.MarshalKind.OBJECT_REF;
    }
    if (paramType == byte[].class) {
      return arg.kind() == ClasspathResolver.CobolArgKind.GROUP
          ? ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
          : ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA;
    }
    if (paramType == String.class) {
      return ResolvedInvoke.MarshalKind.STRING;
    }
    if (paramType == CharSequence.class) {
      return ResolvedInvoke.MarshalKind.CHAR_SEQUENCE;
    }
    if (paramType == byte.class || paramType == Byte.class) {
      return ResolvedInvoke.MarshalKind.BYTE;
    }
    if (paramType == short.class || paramType == Short.class) {
      return ResolvedInvoke.MarshalKind.SHORT;
    }
    if (paramType == int.class || paramType == Integer.class) {
      return ResolvedInvoke.MarshalKind.INT;
    }
    if (paramType == long.class || paramType == Long.class) {
      return ResolvedInvoke.MarshalKind.LONG;
    }
    if (paramType == boolean.class || paramType == Boolean.class) {
      return ResolvedInvoke.MarshalKind.BOOLEAN;
    }
    if (paramType == float.class || paramType == Float.class) {
      return ResolvedInvoke.MarshalKind.FLOAT;
    }
    if (paramType == double.class || paramType == Double.class) {
      return ResolvedInvoke.MarshalKind.DOUBLE;
    }
    if (paramType == java.math.BigDecimal.class) {
      return ResolvedInvoke.MarshalKind.BIG_DECIMAL;
    }
    // Fallback for Object / Number parameter types: marshal using natural Java representation
    return switch (arg.kind()) {
      case ALPHA, GROUP -> ResolvedInvoke.MarshalKind.STRING;
      case INT_32 -> ResolvedInvoke.MarshalKind.INT;
      case INT_64 -> ResolvedInvoke.MarshalKind.LONG;
      case DECIMAL_UNSCALED, DECIMAL_SCALED -> ResolvedInvoke.MarshalKind.BIG_DECIMAL;
      case FLOAT -> ResolvedInvoke.MarshalKind.FLOAT;
      case DOUBLE -> ResolvedInvoke.MarshalKind.DOUBLE;
      default -> throw new IllegalStateException("Unexpected COBOL arg kind: " + arg.kind());
    };
  }

  private ResolvedInvoke.MarshalKind validateAndClassifyReturn(
      Class<?> returnType, ResolvedDataItem target, SourceSpan span) {
    if (target.isObjectRef()) {
      if (returnType.isPrimitive()) {
        sem.diagnostics.error(
            span,
            "Cannot assign primitive Java return type '"
                + returnType.getName()
                + "' to USAGE OBJECT REFERENCE target '"
                + target.cobolName()
                + "'");
        return ResolvedInvoke.MarshalKind.OBJECT_REF;
      }
      Class<?> targetCls = resolveObjectRefClass(target);
      if (targetCls != null && !targetCls.isAssignableFrom(returnType)) {
        sem.diagnostics.error(
            span,
            "Incompatible INVOKE RETURNING type: cannot assign '"
                + ClasspathResolver.javaSourceTypeName(returnType)
                + "' to '"
                + ClasspathResolver.javaSourceTypeName(targetCls)
                + "'");
      }
      return ResolvedInvoke.MarshalKind.OBJECT_REF;
    }
    if (target.isGroup() || (target.isString() && !target.isNumericEdited())) {
      if (returnType == String.class) {
        return ResolvedInvoke.MarshalKind.STRING;
      }
      if (returnType == byte[].class) {
        return target.isGroup()
            ? ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
            : ResolvedInvoke.MarshalKind.BYTES_FROM_ALPHA;
      }
      if (CharSequence.class.isAssignableFrom(returnType)) {
        return ResolvedInvoke.MarshalKind.CHAR_SEQUENCE;
      }
      sem.diagnostics.error(
          span,
          "Cannot assign Java return type '"
              + ClasspathResolver.javaSourceTypeName(returnType)
              + "' to alphanumeric/group target '"
              + target.cobolName()
              + "'");
      return ResolvedInvoke.MarshalKind.STRING;
    }
    // Numeric or USAGE INDEX target
    if (returnType == boolean.class || returnType == Boolean.class) {
      return ResolvedInvoke.MarshalKind.BOOLEAN;
    }
    if (returnType == byte.class || returnType == Byte.class) {
      return ResolvedInvoke.MarshalKind.BYTE;
    }
    if (returnType == short.class || returnType == Short.class) {
      return ResolvedInvoke.MarshalKind.SHORT;
    }
    if (returnType == int.class || returnType == Integer.class) {
      return ResolvedInvoke.MarshalKind.INT;
    }
    if (returnType == long.class || returnType == Long.class) {
      return ResolvedInvoke.MarshalKind.LONG;
    }
    if (!target.isUsageIndex()) {
      if (returnType == float.class || returnType == Float.class) {
        return ResolvedInvoke.MarshalKind.FLOAT;
      }
      if (returnType == double.class || returnType == Double.class) {
        return ResolvedInvoke.MarshalKind.DOUBLE;
      }
      if (returnType == java.math.BigDecimal.class) {
        return ResolvedInvoke.MarshalKind.BIG_DECIMAL;
      }
    }
    sem.diagnostics.error(
        span,
        "Cannot assign Java return type '"
            + ClasspathResolver.javaSourceTypeName(returnType)
            + "' to "
            + (target.isUsageIndex() ? "USAGE INDEX" : "numeric")
            + " target '"
            + target.cobolName()
            + "'");
    return ResolvedInvoke.MarshalKind.LONG;
  }

  private static boolean isBoxedReturnType(Class<?> returnType) {
    return returnType == Boolean.class
        || returnType == Byte.class
        || returnType == Short.class
        || returnType == Integer.class
        || returnType == Long.class
        || returnType == Float.class
        || returnType == Double.class;
  }

  private ResolvedFile resolveFile(String fileName, SourceSpan span) {
    ResolvedFile file = sem.files.lookupFile(fileName);
    if (file == null && !sem.invalidFiles.contains(NamingUtil.canonicalCobolKey(fileName))) {
      sem.diagnostics.error(span, "Undefined file '" + fileName + "'");
    }
    return file;
  }

  void analyzeOpen(OpenStmt stmt) {
    Set<String> seenInStmt = new HashSet<>();
    for (OpenStmt.OpenEntry entry : stmt.entries()) {
      ResolvedFile file = resolveFile(entry.fileName(), entry.span());
      String key = NamingUtil.canonicalCobolKey(entry.fileName());
      if (!seenInStmt.add(key)) {
        sem.diagnostics.error(
            entry.span(), "Duplicate file '" + entry.fileName() + "' in OPEN statement");
        continue;
      }
      if (file != null
          && entry.mode() == OpenMode.I_O
          && file.organization() == FileOrganization.LINE_SEQUENTIAL) {
        sem.diagnostics.error(
            entry.span(),
            "OPEN I-O is not supported for LINE SEQUENTIAL file '"
                + file.cobolName()
                + "'; use ORGANIZATION IS SEQUENTIAL");
      }
      if (file != null
          && entry.mode() == OpenMode.EXTEND
          && (file.organization() == FileOrganization.RELATIVE
              || (file.organization() == FileOrganization.INDEXED
                  && file.accessMode() != FileAccessMode.SEQUENTIAL))) {
        sem.diagnostics.error(
            entry.span(),
            "OPEN EXTEND is not supported for "
                + file.organization().name()
                + " file '"
                + file.cobolName()
                + "'"
                + (file.organization() == FileOrganization.INDEXED
                    ? " with ACCESS MODE " + file.accessMode().name()
                    : ""));
      }
    }
  }

  void analyzeClose(CloseStmt stmt) {
    Set<String> seenInStmt = new HashSet<>();
    for (CloseStmt.CloseEntry entry : stmt.entries()) {
      resolveFile(entry.fileName(), entry.span());
      String key = NamingUtil.canonicalCobolKey(entry.fileName());
      if (!seenInStmt.add(key)) {
        sem.diagnostics.error(
            entry.span(), "Duplicate file '" + entry.fileName() + "' in CLOSE statement");
      }
    }
  }

  void analyzeRead(ReadStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (stmt.intoTarget() != null) {
      ResolvedDataItem target = sem.resolveDataItemWrite(stmt.intoTarget(), "READ INTO");
      if (target != null && target.isUsageIndex()) {
        sem.diagnostics.error(
            stmt.intoTarget().span(),
            "Cannot READ INTO USAGE INDEX item '" + target.cobolName() + "'");
      } else if (target != null && target.isObjectRef()) {
        sem.diagnostics.error(
            stmt.intoTarget().span(),
            "OBJECT REFERENCE item '" + target.cobolName() + "' cannot be used in READ INTO");
      } else if (file != null && target != null && target.recordBuffer() == file.recordBuffer()) {
        sem.diagnostics.error(
            stmt.intoTarget().span(),
            "READ INTO target '"
                + target.cobolName()
                + "' cannot be in the same FD record area as file '"
                + file.cobolName()
                + "'");
      } else if (file != null
          && target != null
          && !file.isVariableLength()
          && file.records().size() == 1
          && !file.records().getFirst().isGroup()
          && (stmt.intoTarget().hasRefMod() || !target.isGroup())) {
        ResolvedDataItem firstRec = file.records().getFirst();
        if (firstRec.isUsageIndex()) {
          sem.diagnostics.error(
              stmt.intoTarget().span(),
              "Cannot READ INTO from USAGE INDEX record '" + firstRec.cobolName() + "'");
        } else {
          boolean alphaIntoNumeric =
              firstRec.isAlphanumeric()
                  && !stmt.intoTarget().hasRefMod()
                  && (target.isNumeric() || target.isNumericEdited());
          if (!alphaIntoNumeric) {
            sem.stmtAnalyzer.validateMoveCompatibility(
                new IdentifierRef(firstRec.cobolName(), stmt.intoTarget().span()),
                firstRec,
                false,
                target,
                stmt.intoTarget().hasRefMod(),
                stmt.intoTarget().span());
          }
        }
      }
    }

    if (file != null) {
      FileOrganization org = file.organization();
      FileAccessMode acc = file.accessMode();
      boolean isSeqOrg =
          org == FileOrganization.SEQUENTIAL || org == FileOrganization.LINE_SEQUENTIAL;
      if (stmt.nextRecord() && acc == FileAccessMode.RANDOM) {
        sem.diagnostics.error(
            stmt.span(),
            "READ NEXT is not valid for file '" + file.cobolName() + "' with ACCESS MODE RANDOM");
      }
      if (stmt.previousRecord() && (isSeqOrg || acc == FileAccessMode.RANDOM)) {
        sem.diagnostics.error(
            stmt.span(),
            "READ PREVIOUS is only valid for RELATIVE or INDEXED files with ACCESS MODE SEQUENTIAL"
                + " or DYNAMIC");
      }
      if (stmt.keyRef() != null) {
        if (org != FileOrganization.INDEXED || acc == FileAccessMode.SEQUENTIAL) {
          sem.diagnostics.error(
              stmt.keyRef().span(),
              "READ KEY IS is only valid for INDEXED files with ACCESS MODE RANDOM or DYNAMIC");
        } else if (stmt.nextRecord() || stmt.previousRecord()) {
          sem.diagnostics.error(
              stmt.keyRef().span(), "READ KEY IS cannot be combined with NEXT or PREVIOUS");
        } else if (stmt.keyRef().isSubscripted() || stmt.keyRef().refMod() != null) {
          sem.diagnostics.error(
              stmt.keyRef().span(),
              "READ KEY IS item '"
                  + stmt.keyRef().name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundKey = sem.resolveRefInternal(stmt.keyRef(), true);
          if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
            if (file.findKey(keyItem) == null) {
              sem.diagnostics.error(
                  stmt.keyRef().span(),
                  "READ KEY IS item '"
                      + keyItem.cobolName()
                      + "' is not a RECORD KEY or ALTERNATE RECORD KEY of file '"
                      + file.cobolName()
                      + "'");
            }
          } else if (foundKey != null) {
            sem.diagnostics.error(
                stmt.keyRef().span(),
                "READ KEY IS item '"
                    + stmt.keyRef().name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }
      if (stmt.hasAtEnd() && stmt.hasInvalidKey()) {
        sem.diagnostics.error(
            stmt.span(), "READ statement cannot specify both AT END and INVALID KEY clauses");
      }
      if (stmt.hasInvalidKey()
          && (isSeqOrg
              || acc == FileAccessMode.SEQUENTIAL
              || stmt.nextRecord()
              || stmt.previousRecord())) {
        sem.diagnostics.error(
            stmt.span(),
            "INVALID KEY on READ is only valid for random READ on RELATIVE or INDEXED files");
      }
      boolean isRandomRead =
          !isSeqOrg
              && acc != FileAccessMode.SEQUENTIAL
              && !stmt.nextRecord()
              && !stmt.previousRecord();
      if (stmt.hasAtEnd() && (isRandomRead || stmt.keyRef() != null)) {
        sem.diagnostics.error(
            stmt.span(), "AT END on READ is not valid for random READ; use INVALID KEY");
      }
    }

    sem.stmtAnalyzer.analyzeStatements(stmt.atEnd());
    sem.stmtAnalyzer.analyzeStatements(stmt.notAtEnd());
    sem.stmtAnalyzer.analyzeStatements(stmt.invalidKey());
    sem.stmtAnalyzer.analyzeStatements(stmt.notInvalidKey());
  }

  void analyzeWrite(WriteStmt stmt) {
    if (stmt.recordName().hasRefMod()) {
      sem.diagnostics.error(
          stmt.recordName().refMod().span(),
          "WRITE target '" + stmt.recordName().name() + "' cannot be reference-modified");
    }
    ResolvedDataItem recItem = sem.resolveDataItemRead(stmt.recordName(), "WRITE");
    ResolvedFile file = null;
    if (recItem != null) {
      file = sem.files.fileForRecord(recItem);
      if (file == null && !sem.invalidFdBuffers.contains(recItem.recordBuffer())) {
        sem.diagnostics.error(
            stmt.recordName().span(),
            "WRITE target '"
                + recItem.cobolName()
                + "' must be a level 01 record defined in an FD (FILE SECTION)");
      }
    }
    if (stmt.fromSource() != null) {
      analyzeFromSource(stmt.fromSource(), file, recItem, "WRITE FROM");
    }
    if (stmt.advancing() != null) {
      if (file != null
          && (file.organization() == FileOrganization.RELATIVE
              || file.organization() == FileOrganization.INDEXED)) {
        sem.diagnostics.error(
            stmt.advancing().span(),
            "WRITE ADVANCING is not supported for "
                + file.organization().name()
                + " file '"
                + file.cobolName()
                + "'");
      }
      if (!stmt.advancing().page()) {
        sem.stmtAnalyzer.validateIntegerOrIndexOperand(
            stmt.advancing().lines(), "WRITE ADVANCING", false);
      }
    }
    if (file != null
        && stmt.hasInvalidKey()
        && (file.organization() == FileOrganization.SEQUENTIAL
            || file.organization() == FileOrganization.LINE_SEQUENTIAL)) {
      sem.diagnostics.error(
          stmt.span(), "INVALID KEY on WRITE is only valid for RELATIVE or INDEXED files");
    }
    sem.stmtAnalyzer.analyzeStatements(stmt.invalidKey());
    sem.stmtAnalyzer.analyzeStatements(stmt.notInvalidKey());
  }

  void analyzeRewrite(RewriteStmt stmt) {
    if (stmt.recordName().hasRefMod()) {
      sem.diagnostics.error(
          stmt.recordName().refMod().span(),
          "REWRITE target '" + stmt.recordName().name() + "' cannot be reference-modified");
    }
    ResolvedDataItem recItem = sem.resolveDataItemRead(stmt.recordName(), "REWRITE");
    ResolvedFile file = null;
    if (recItem != null) {
      file = sem.files.fileForRecord(recItem);
      if (file == null) {
        if (!sem.invalidFdBuffers.contains(recItem.recordBuffer())) {
          sem.diagnostics.error(
              stmt.recordName().span(),
              "REWRITE target '"
                  + recItem.cobolName()
                  + "' must be a level 01 record defined in an FD (FILE SECTION)");
        }
      } else if (file.organization() == FileOrganization.LINE_SEQUENTIAL) {
        sem.diagnostics.error(
            stmt.recordName().span(),
            "REWRITE is not supported for LINE SEQUENTIAL file '"
                + file.cobolName()
                + "'; use ORGANIZATION IS SEQUENTIAL");
      }
    }
    if (stmt.fromSource() != null) {
      analyzeFromSource(stmt.fromSource(), file, recItem, "REWRITE FROM");
    }
    if (file != null
        && stmt.hasInvalidKey()
        && (file.organization() == FileOrganization.SEQUENTIAL
            || file.organization() == FileOrganization.LINE_SEQUENTIAL)) {
      sem.diagnostics.error(
          stmt.span(), "INVALID KEY on REWRITE is only valid for RELATIVE or INDEXED files");
    }
    sem.stmtAnalyzer.analyzeStatements(stmt.invalidKey());
    sem.stmtAnalyzer.analyzeStatements(stmt.notInvalidKey());
  }

  private void analyzeFromSource(
      Operand fromSource, ResolvedFile file, ResolvedDataItem recItem, String statementName) {
    ProcedureStatementAnalyzer.PreparedMoveSource prepared =
        sem.stmtAnalyzer.prepareMoveSource(fromSource, statementName);
    if (file != null
        && prepared.sourceItem() != null
        && prepared.sourceItem().recordBuffer() == file.recordBuffer()) {
      sem.diagnostics.error(
          fromSource.span(),
          statementName
              + " source '"
              + prepared.sourceItem().cobolName()
              + "' cannot be in the same FD record area as file '"
              + file.cobolName()
              + "'");
    }
    if (recItem != null) {
      if (recItem.isUsageIndex()) {
        sem.diagnostics.error(
            fromSource.span(),
            "USAGE INDEX item '"
                + recItem.cobolName()
                + "' cannot be target of "
                + statementName
                + "; use SET");
        return;
      }
      sem.stmtAnalyzer.validatePreparedMove(
          fromSource, prepared, recItem, false, fromSource.span());
    }
  }

  void analyzeStart(StartStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (file != null) {
      FileOrganization org = file.organization();
      if (org != FileOrganization.RELATIVE && org != FileOrganization.INDEXED) {
        sem.diagnostics.error(
            stmt.span(),
            "START is only valid for RELATIVE or INDEXED files, not '" + file.cobolName() + "'");
      } else if (file.accessMode() == FileAccessMode.RANDOM) {
        sem.diagnostics.error(
            stmt.span(),
            "START is not valid for file '" + file.cobolName() + "' with ACCESS MODE RANDOM");
      }
      if (stmt.negated() && stmt.op() != ComparisonOp.LT) {
        sem.diagnostics.error(stmt.span(), "START KEY only supports NOT LESS THAN (NOT <)");
      }
      if (org == FileOrganization.RELATIVE) {
        if (file.relativeKey() == null) {
          sem.diagnostics.error(
              stmt.span(),
              "START on RELATIVE file '" + file.cobolName() + "' requires a RELATIVE KEY clause");
        } else if (stmt.keyRef() != null) {
          if (stmt.keyRef().isSubscripted() || stmt.keyRef().refMod() != null) {
            sem.diagnostics.error(
                stmt.keyRef().span(),
                "START KEY item '"
                    + stmt.keyRef().name()
                    + "' cannot be subscripted or reference-modified");
          } else {
            ResolvedRef foundKey = sem.resolveRefInternal(stmt.keyRef(), true);
            if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
              if (keyItem != file.relativeKey()) {
                sem.diagnostics.error(
                    stmt.keyRef().span(),
                    "START KEY item '"
                        + keyItem.cobolName()
                        + "' must match RELATIVE KEY '"
                        + file.relativeKey().cobolName()
                        + "' of file '"
                        + file.cobolName()
                        + "'");
              }
            } else if (foundKey != null) {
              sem.diagnostics.error(
                  stmt.keyRef().span(),
                  "START KEY item '"
                      + stmt.keyRef().name()
                      + "' must be a data item, not a condition or index name");
            }
          }
        }
      } else if (org == FileOrganization.INDEXED && stmt.keyRef() != null) {
        if (stmt.keyRef().isSubscripted()) {
          sem.diagnostics.error(
              stmt.keyRef().span(),
              "START KEY item '" + stmt.keyRef().name() + "' cannot be subscripted");
        } else {
          ResolvedRef foundKey = sem.resolveRefInternal(stmt.keyRef(), stmt.keyRef().hasRefMod());
          if (foundKey instanceof ResolvedRef.DataItemRef(ResolvedDataItem keyItem)) {
            ResolvedFile.ResolvedFileKey matchedKey = file.findKey(keyItem);
            if (matchedKey == null) {
              matchedKey = file.findPrefixKey(keyItem);
            }
            if (matchedKey == null) {
              sem.diagnostics.error(
                  stmt.keyRef().span(),
                  "START KEY item '"
                      + keyItem.cobolName()
                      + "' is not a RECORD KEY, ALTERNATE RECORD KEY, or leading key prefix of file '"
                      + file.cobolName()
                      + "'");
            } else if (stmt.keyRef().hasRefMod()) {
              IdentifierRef.RefMod rm = stmt.keyRef().refMod();
              Long staticStart = ProcedureStatementAnalyzer.evalStaticLong(rm.start());
              if (staticStart != null && staticStart != 1L) {
                sem.diagnostics.error(
                    rm.start().span(),
                    "START KEY reference modification must start at position 1, got "
                        + staticStart);
              } else if (staticStart == null
                  && rm.start() instanceof OperandExpr(NumericLiteral sLit, SourceSpan ignoredS)) {
                if (sLit.value().stripTrailingZeros().scale() > 0) {
                  sem.diagnostics.error(
                      rm.start().span(),
                      "START KEY reference modification start must be an integer, got "
                          + sLit.value().stripTrailingZeros().toPlainString());
                } else if (sLit.value().compareTo(BigDecimal.ONE) != 0) {
                  sem.diagnostics.error(
                      rm.start().span(),
                      "START KEY reference modification must start at position 1, got "
                          + sLit.value().stripTrailingZeros().toPlainString());
                }
              }
              if (rm.length() != null) {
                Long staticLen = ProcedureStatementAnalyzer.evalStaticLong(rm.length());
                if (staticLen != null && (staticLen < 1L || staticLen > keyItem.byteLength())) {
                  sem.diagnostics.error(
                      rm.length().span(),
                      "START KEY reference modification length must be between 1 and "
                          + keyItem.byteLength()
                          + ", got "
                          + staticLen);
                } else if (staticLen == null
                    && rm.length()
                        instanceof OperandExpr(NumericLiteral lLit, SourceSpan ignoredL)) {
                  if (lLit.value().stripTrailingZeros().scale() > 0) {
                    sem.diagnostics.error(
                        rm.length().span(),
                        "START KEY reference modification length must be an integer, got "
                            + lLit.value().stripTrailingZeros().toPlainString());
                  } else {
                    BigDecimal maxLen = BigDecimal.valueOf(keyItem.byteLength());
                    if (lLit.value().compareTo(BigDecimal.ONE) < 0
                        || lLit.value().compareTo(maxLen) > 0) {
                      sem.diagnostics.error(
                          rm.length().span(),
                          "START KEY reference modification length must be between 1 and "
                              + keyItem.byteLength()
                              + ", got "
                              + lLit.value().stripTrailingZeros().toPlainString());
                    }
                  }
                }
              }
            }
          } else if (foundKey != null) {
            sem.diagnostics.error(
                stmt.keyRef().span(),
                "START KEY item '"
                    + stmt.keyRef().name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }
    }
    sem.stmtAnalyzer.analyzeStatements(stmt.invalidKey());
    sem.stmtAnalyzer.analyzeStatements(stmt.notInvalidKey());
  }

  void analyzeDelete(DeleteStmt stmt) {
    ResolvedFile file = resolveFile(stmt.fileName(), stmt.fileNameSpan());
    if (file != null) {
      if (file.organization() != FileOrganization.RELATIVE
          && file.organization() != FileOrganization.INDEXED) {
        sem.diagnostics.error(
            stmt.span(),
            "DELETE is only valid for RELATIVE or INDEXED files, not '" + file.cobolName() + "'");
      } else if (stmt.hasInvalidKey() && file.accessMode() == FileAccessMode.SEQUENTIAL) {
        sem.diagnostics.error(
            stmt.span(),
            "INVALID KEY on DELETE is not valid for file '"
                + file.cobolName()
                + "' with ACCESS MODE SEQUENTIAL");
      }
    }
    sem.stmtAnalyzer.analyzeStatements(stmt.invalidKey());
    sem.stmtAnalyzer.analyzeStatements(stmt.notInvalidKey());
  }
}
