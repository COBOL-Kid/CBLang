package dev.cblang.semantic;

import dev.cblang.ast.InvokeStmt;
import java.util.List;
import java.util.Objects;

public record ResolvedInvoke(
    InvokeKind kind,
    String ownerJavaTypeName,
    String methodName,
    List<ResolvedInvokeArg> args,
    boolean varArgs,
    int fixedParamCount,
    String returnJavaTypeName,
    MarshalKind returnMarshalKind,
    boolean returnBoxed,
    boolean throwsCheckedException,
    boolean throwsThrowable,
    boolean usesRawTypes,
    String varArgComponentJavaTypeName,
    boolean directVarArgs) {

  public ResolvedInvoke(
      InvokeKind kind,
      String ownerJavaTypeName,
      String methodName,
      List<ResolvedInvokeArg> args,
      boolean varArgs,
      int fixedParamCount,
      String returnJavaTypeName,
      MarshalKind returnMarshalKind,
      boolean returnBoxed,
      boolean throwsCheckedException,
      boolean throwsThrowable,
      boolean usesRawTypes) {
    this(
        kind,
        ownerJavaTypeName,
        methodName,
        args,
        varArgs,
        fixedParamCount,
        returnJavaTypeName,
        returnMarshalKind,
        returnBoxed,
        throwsCheckedException,
        throwsThrowable,
        usesRawTypes,
        null,
        false);
  }

  public ResolvedInvoke(
      InvokeKind kind,
      String ownerJavaTypeName,
      String methodName,
      List<ResolvedInvokeArg> args,
      boolean varArgs,
      int fixedParamCount,
      String returnJavaTypeName,
      MarshalKind returnMarshalKind,
      boolean returnBoxed,
      boolean throwsCheckedException,
      boolean throwsThrowable,
      boolean usesRawTypes,
      String varArgComponentJavaTypeName) {
    this(
        kind,
        ownerJavaTypeName,
        methodName,
        args,
        varArgs,
        fixedParamCount,
        returnJavaTypeName,
        returnMarshalKind,
        returnBoxed,
        throwsCheckedException,
        throwsThrowable,
        usesRawTypes,
        varArgComponentJavaTypeName,
        false);
  }

  public enum InvokeKind {
    CONSTRUCTOR,
    STATIC_METHOD,
    INSTANCE_METHOD
  }

  public enum MarshalKind {
    VOID,
    STRING,
    CHAR_SEQUENCE,
    BYTES_FROM_GROUP,
    BYTES_FROM_ALPHA,
    BYTE,
    SHORT,
    INT,
    LONG,
    BOOLEAN,
    FLOAT,
    DOUBLE,
    BIG_DECIMAL,
    OBJECT_REF,
    NULL
  }

  public record ResolvedInvokeArg(
      InvokeStmt.UsingArg astArg,
      String targetJavaTypeName,
      MarshalKind marshalKind,
      boolean copyBackBytes) {
    public ResolvedInvokeArg {
      Objects.requireNonNull(astArg, "astArg");
      Objects.requireNonNull(targetJavaTypeName, "targetJavaTypeName");
      Objects.requireNonNull(marshalKind, "marshalKind");
    }
  }

  public ResolvedInvoke {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(ownerJavaTypeName, "ownerJavaTypeName");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(args, "args");
    args = List.copyOf(args);
    Objects.requireNonNull(returnJavaTypeName, "returnJavaTypeName");
    Objects.requireNonNull(returnMarshalKind, "returnMarshalKind");
  }
}
