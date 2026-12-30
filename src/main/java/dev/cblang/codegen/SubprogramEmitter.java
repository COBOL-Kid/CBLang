package dev.cblang.codegen;

import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.UsingParam;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Emits subprogram lifecycle scaffolding, nested program wrappers, linkage parameter binding,
 * {@code CALL}/{@code CANCEL} invocations, and shared numeric fitting helpers.
 */
final class SubprogramEmitter {
  private final JavaCodeGenerator.Emitter em;

  SubprogramEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  void emitNestedChildrenAndHelpers(
      StringBuilder nestedClassesBuf,
      StringBuilder nestedHelpersBuf,
      List<String> childCacheBases) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ARG);
    em.useImport(JavaCodeGenerator.IMPORT_CBL_CALL_EXCEPTION);
    List<AnalyzedProgram> children = em.program.nestedPrograms();
    for (int i = 0; i < children.size(); i++) {
      AnalyzedProgram child = children.get(i);
      String childClass = child.javaClassName();
      String base = childCacheBases.get(i);
      String idUpper =
          CodegenHelpers.escapeJavaStringContent(
              child.ast().programId().trim().toUpperCase(Locale.ROOT));
      boolean childInitial = child.ast().attributes().initial();
      boolean childRecursive = child.ast().attributes().recursive();
      boolean childHasClose = !child.files().isEmpty() || !child.nestedPrograms().isEmpty();

      em.fieldsBuf
          .append("    private final Object _cblNestedLock_")
          .append(base)
          .append(" = new Object();\n");
      if (!childInitial) {
        em.fieldsBuf
            .append("    private ")
            .append(childClass)
            .append(" _cblNestedInst_")
            .append(base)
            .append(";\n");
      }
      em.fieldsBuf.append("    private int _cblNestedActive_").append(base).append(";\n");

      nestedHelpersBuf.append('\n');
      nestedHelpersBuf
          .append("    private Object _cblCallNested_")
          .append(base)
          .append("(CblArg[] _args, boolean _hasRet) {\n");
      if (childInitial) {
        nestedHelpersBuf
            .append("        synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        nestedHelpersBuf
            .append("            if (_cblNestedActive_")
            .append(base)
            .append(" > 0) {\n");
        nestedHelpersBuf
            .append(
                "                throw new CblCallException(\"Recursive CALL to non-RECURSIVE"
                    + " nested program '")
            .append(idUpper)
            .append("'\");\n");
        nestedHelpersBuf.append("            }\n");
        nestedHelpersBuf.append("            _cblNestedActive_").append(base).append("++;\n");
        nestedHelpersBuf.append("        }\n");
        nestedHelpersBuf.append("        ").append(childClass).append(" _inst = null;\n");
        nestedHelpersBuf.append("        try {\n");
        nestedHelpersBuf
            .append("            _inst = new ")
            .append(childClass)
            .append("(this._cblCtx, this);\n");
        nestedHelpersBuf.append("            return _inst.invoke(_args, _hasRet);\n");
        nestedHelpersBuf.append("        } finally {\n");
        if (childHasClose) {
          nestedHelpersBuf.append("            if (_inst != null) {\n");
          nestedHelpersBuf.append("                _inst._cblCloseAll();\n");
          nestedHelpersBuf.append("            }\n");
        }
        nestedHelpersBuf
            .append("            synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        nestedHelpersBuf.append("                _cblNestedActive_").append(base).append("--;\n");
        nestedHelpersBuf.append("            }\n");
        nestedHelpersBuf.append("        }\n");
        nestedHelpersBuf.append("    }\n\n");
        nestedHelpersBuf.append("    private void _cblCancelNested_").append(base).append("() {\n");
        nestedHelpersBuf
            .append("        synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        nestedHelpersBuf
            .append("            if (_cblNestedActive_")
            .append(base)
            .append(" > 0) {\n");
        nestedHelpersBuf
            .append(
                "                throw new CblCallException(\"Cannot CANCEL active nested program"
                    + " '")
            .append(idUpper)
            .append("'\");\n");
        nestedHelpersBuf.append("            }\n");
        nestedHelpersBuf.append("        }\n");
        nestedHelpersBuf.append("    }\n");
      } else {
        nestedHelpersBuf.append("        ").append(childClass).append(" _inst;\n");
        nestedHelpersBuf
            .append("        synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        if (!childRecursive) {
          nestedHelpersBuf
              .append("            if (_cblNestedActive_")
              .append(base)
              .append(" > 0) {\n");
          nestedHelpersBuf
              .append(
                  "                throw new CblCallException(\"Recursive CALL to non-RECURSIVE"
                      + " nested program '")
              .append(idUpper)
              .append("'\");\n");
          nestedHelpersBuf.append("            }\n");
        }
        nestedHelpersBuf
            .append("            if (_cblNestedInst_")
            .append(base)
            .append(" == null) {\n");
        nestedHelpersBuf
            .append("                _cblNestedInst_")
            .append(base)
            .append(" = new ")
            .append(childClass)
            .append("(this._cblCtx, this);\n");
        nestedHelpersBuf.append("            }\n");
        nestedHelpersBuf.append("            _inst = _cblNestedInst_").append(base).append(";\n");
        nestedHelpersBuf.append("            _cblNestedActive_").append(base).append("++;\n");
        nestedHelpersBuf.append("        }\n");
        nestedHelpersBuf.append("        try {\n");
        nestedHelpersBuf.append("            return _inst.invoke(_args, _hasRet);\n");
        nestedHelpersBuf.append("        } finally {\n");
        nestedHelpersBuf
            .append("            synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        nestedHelpersBuf.append("                _cblNestedActive_").append(base).append("--;\n");
        nestedHelpersBuf.append("            }\n");
        nestedHelpersBuf.append("        }\n");
        nestedHelpersBuf.append("    }\n\n");
        nestedHelpersBuf.append("    private void _cblCancelNested_").append(base).append("() {\n");
        if (childHasClose) {
          nestedHelpersBuf.append("        ").append(childClass).append(" _toClose;\n");
        }
        nestedHelpersBuf
            .append("        synchronized (_cblNestedLock_")
            .append(base)
            .append(") {\n");
        nestedHelpersBuf
            .append("            if (_cblNestedActive_")
            .append(base)
            .append(" > 0) {\n");
        nestedHelpersBuf
            .append(
                "                throw new CblCallException(\"Cannot CANCEL active nested program"
                    + " '")
            .append(idUpper)
            .append("'\");\n");
        nestedHelpersBuf.append("            }\n");
        if (childHasClose) {
          nestedHelpersBuf
              .append("            _toClose = _cblNestedInst_")
              .append(base)
              .append(";\n");
        }
        nestedHelpersBuf.append("            _cblNestedInst_").append(base).append(" = null;\n");
        nestedHelpersBuf.append("        }\n");
        if (childHasClose) {
          nestedHelpersBuf.append("        if (_toClose != null) {\n");
          nestedHelpersBuf.append("            _toClose._cblCloseAll();\n");
          nestedHelpersBuf.append("        }\n");
        }
        nestedHelpersBuf.append("    }\n");
      }

      JavaCodeGenerator.Emitter childEmitter =
          new JavaCodeGenerator.Emitter(child, em.packageName, em.imports, em);
      GeneratedJava childJava = childEmitter.emit();
      nestedClassesBuf.append('\n');
      for (String line : childJava.sourceCode().split("\n", -1)) {
        if (!line.isEmpty()) {
          nestedClassesBuf.append("    ").append(line).append('\n');
        } else {
          nestedClassesBuf.append('\n');
        }
      }
    }
  }

  void emitRecursiveFrameClass(StringBuilder out) {
    out.append("    private static final class _Frame {\n");
    if (em.program.usesExceptionObject()) {
      out.append("        java.lang.Throwable _cblExceptionObject = null;\n");
    }
    for (ResolvedDataItem item : em.localStoragePlainItems) {
      String type = em.resolvePlainType(item);
      out.append("        ").append(type).append(' ').append(item.javaFieldName()).append(";\n");
    }
    for (var buf : em.localStorageBuffers) {
      out.append("        final byte[] ")
          .append(buf.javaFieldName())
          .append(" = new byte[")
          .append(buf.byteLength())
          .append("];\n");
    }
    for (ResolvedIndexName idx : em.localStorageIndexNames) {
      out.append("        int ").append(idx.javaFieldName()).append(" = 1;\n");
    }
    for (var buf : em.linkageBuffers) {
      out.append("        byte[] ").append(buf.javaFieldName()).append(";\n");
      out.append("        int ").append(buf.javaFieldName()).append("_off;\n");
      out.append("        int ").append(buf.javaFieldName()).append("_len;\n");
    }
    for (ResolvedDataItem item : em.linkageObjectRefItems) {
      String type = em.resolvePlainType(item);
      if (em.isLinkageRefObject(item)) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_OBJECT_REF);
        out.append("        CblObjectRef<")
            .append(type)
            .append("> ")
            .append(em.linkageObjRefFieldName(item))
            .append(";\n");
      } else {
        out.append("        ").append(type).append(' ').append(item.javaFieldName()).append(";\n");
      }
    }
    out.append("    }\n\n");
  }

  void emitRequireLinkageHelper() {
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.methodsBuf;
    try {
      em.methodsBuf.append('\n');
      em.line(1, "private byte[] _cblRequireLinkage(byte[] buf, String paramName) {");
      em.line(2, "if (buf == null) {");
      em.line(
          3,
          "throw new CblLinkageException(\"Attempted to access OMITTED LINKAGE parameter '\" +"
              + " paramName + \"'\");");
      em.line(2, "}");
      em.line(2, "return buf;");
      em.line(1, "}");
    } finally {
      em.currentBuf = prev;
    }
  }

  void emitRequireLinkageObjHelper() {
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.methodsBuf;
    try {
      em.methodsBuf.append('\n');
      em.line(
          1,
          "private <T> CblObjectRef<T> _cblRequireLinkageObj(CblObjectRef<T> ref, String paramName)"
              + " {");
      em.line(2, "if (ref == null) {");
      em.line(
          3,
          "throw new CblLinkageException(\"Attempted to access OMITTED LINKAGE parameter '\" +"
              + " paramName + \"'\");");
      em.line(2, "}");
      em.line(2, "return ref;");
      em.line(1, "}");
    } finally {
      em.currentBuf = prev;
    }
  }

  void emitLinkageReadHelpers() {
    if (!em.usesLinkageAlphaGet
        && !em.usesLinkageRefModGet1
        && !em.usesLinkageRefModGet2
        && !em.usesLinkageSliceBytes
        && !em.usesLinkageZonedLong
        && !em.usesLinkageZonedDec
        && !em.usesLinkageComp3Long
        && !em.usesLinkageComp3Dec
        && !em.usesLinkageBinLong
        && !em.usesLinkageComp1
        && !em.usesLinkageComp2) {
      return;
    }
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.methodsBuf;
    try {
      if (em.usesLinkageAlphaGet) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private String _cblLinkageAlphaGet(byte[] buf, int off, int rawLen, int sliceOff, int"
                + " sliceLen) {");
        em.line(2, "int rem = off < sliceOff ? 0 : Math.max(0, (sliceOff + sliceLen) - off);");
        em.line(2, "int len = Math.min(rawLen, rem);");
        em.line(
            2,
            "return len <= 0 ? \"\" : CblCodec.getAlpha(buf, off, len, _cblCtx.encoding());");
        em.line(1, "}");
      }
      if (em.usesLinkageRefModGet1) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private String _cblLinkageRefModGet(byte[] buf, int off, int rawLen, int sliceOff, int"
                + " sliceLen, long start) {");
        em.line(2, "int rem = off < sliceOff ? 0 : Math.max(0, (sliceOff + sliceLen) - off);");
        em.line(
            2,
            "return CblStringOps.refModGet(buf, off, Math.min(rawLen, rem), start,"
                + " _cblCtx.encoding());");
        em.line(1, "}");
      }
      if (em.usesLinkageRefModGet2) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_STRING_OPS);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private String _cblLinkageRefModGet(byte[] buf, int off, int rawLen, int sliceOff, int"
                + " sliceLen, long start, long len) {");
        em.line(2, "int rem = off < sliceOff ? 0 : Math.max(0, (sliceOff + sliceLen) - off);");
        em.line(
            2,
            "return CblStringOps.refModGet(buf, off, Math.min(rawLen, rem), start, len,"
                + " _cblCtx.encoding());");
        em.line(1, "}");
      }
      if (em.usesLinkageSliceBytes) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_INTEROP);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private byte[] _cblLinkageSliceBytes(byte[] buf, int off, int rawLen, int sliceOff,"
                + " int sliceLen) {");
        em.line(2, "int rem = off < sliceOff ? 0 : Math.max(0, (sliceOff + sliceLen) - off);");
        em.line(2, "int len = Math.min(rawLen, rem);");
        em.line(2, "return len <= 0 ? new byte[0] : CblInterop.sliceBytes(buf, off, len);");
        em.line(1, "}");
      }
      if (em.usesLinkageZonedLong) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private long _cblLinkageZonedLong(byte[] buf, int off, int byteLen, int sliceOff, int"
                + " sliceLen, int digits, int signMode) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - byteLen) ?"
                + " CblCodec.getZonedLong(buf, off, digits, signMode, _cblCtx.encoding()) : 0L;");
        em.line(1, "}");
      }
      if (em.usesLinkageZonedDec) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private BigDecimal _cblLinkageZonedDec(byte[] buf, int off, int byteLen, int sliceOff,"
                + " int sliceLen, int intDigits, int fracDigits, int signMode) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - byteLen) ?"
                + " CblCodec.getZonedDec(buf, off, intDigits, fracDigits, signMode,"
                + " _cblCtx.encoding()) : BigDecimal.ZERO;");
        em.line(1, "}");
      }
      if (em.usesLinkageComp3Long) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private long _cblLinkageComp3Long(byte[] buf, int off, int byteLen, int sliceOff, int"
                + " sliceLen, int digits, boolean signed) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - byteLen) ?"
                + " CblCodec.getComp3Long(buf, off, digits, signed) : 0L;");
        em.line(1, "}");
      }
      if (em.usesLinkageComp3Dec) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private BigDecimal _cblLinkageComp3Dec(byte[] buf, int off, int byteLen, int sliceOff,"
                + " int sliceLen, int intDigits, int fracDigits, boolean signed) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - byteLen) ?"
                + " CblCodec.getComp3Dec(buf, off, intDigits, fracDigits, signed) :"
                + " BigDecimal.ZERO;");
        em.line(1, "}");
      }
      if (em.usesLinkageBinLong) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private long _cblLinkageBinLong(byte[] buf, int off, int byteLen, int sliceOff, int"
                + " sliceLen, boolean signed) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - byteLen) ?"
                + " CblCodec.getBinLong(buf, off, byteLen, signed) : 0L;");
        em.line(1, "}");
      }
      if (em.usesLinkageComp1) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private float _cblLinkageComp1(byte[] buf, int off, int sliceOff, int sliceLen) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - 4) ? CblCodec.getComp1(buf,"
                + " off) : 0.0f;");
        em.line(1, "}");
      }
      if (em.usesLinkageComp2) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.methodsBuf.append('\n');
        em.line(
            1,
            "private double _cblLinkageComp2(byte[] buf, int off, int sliceOff, int sliceLen) {");
        em.line(
            2,
            "return (off >= sliceOff && off <= sliceOff + sliceLen - 8) ? CblCodec.getComp2(buf,"
                + " off) : 0.0d;");
        em.line(1, "}");
      }
    } finally {
      em.currentBuf = prev;
    }
  }

  void emitCloseAllMethod() {
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.methodsBuf;
    try {
      em.methodsBuf.append('\n');
      em.line(1, "private void _cblCloseAll() {");
      for (ResolvedFile file : em.files.files()) {
        em.line(2, file.javaFieldName() + ".closeQuietly();");
      }
      Set<String> usedCacheBases = new HashSet<>();
      for (AnalyzedProgram child : em.program.nestedPrograms()) {
        String base = NamingUtil.resolveUniqueFieldName(child.ast().programId(), usedCacheBases);
        usedCacheBases.add(base);
        if (!child.ast().attributes().initial()
            && (!child.files().isEmpty() || !child.nestedPrograms().isEmpty())) {
          em.line(2, child.javaClassName() + " _nc_" + base + ";");
          em.line(2, "synchronized (_cblNestedLock_" + base + ") {");
          em.line(3, "_nc_" + base + " = _cblNestedInst_" + base + ";");
          em.line(2, "}");
          em.line(2, "if (_nc_" + base + " != null) {");
          em.line(3, "_nc_" + base + "._cblCloseAll();");
          em.line(2, "}");
        }
      }
      em.line(1, "}");
      if (!em.isSubprogram) {
        em.methodsBuf.append('\n');
        em.line(1, "@Override");
        em.line(1, "public void close() {");
        em.line(2, "_cblCloseAll();");
        em.line(1, "}");
      }
    } finally {
      em.currentBuf = prev;
    }
  }

  void emitSubprogramRunBody(boolean hasFiles, boolean hasInvokes, boolean emitInitLocal) {
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.bodyBuf;
    try {
      em.line(2, "boolean _cblMainReg = _cblCtx.programRegistry().enterMain(this);");
      if (em.isRecursive) {
        em.line(2, "Boolean _prevIsSub = this._cblIsSubprogram.get();");
        em.line(2, "this._cblIsSubprogram.set(Boolean.FALSE);");
        em.line(2, "_Frame _prevFrame = this._cblFrame.get();");
        em.line(2, "this._cblFrame.set(new _Frame());");
      } else {
        em.line(2, "boolean _prevIsSub = this._cblIsSubprogram;");
        em.line(2, "this._cblIsSubprogram = false;");
      }
      em.line(2, "try {");
      if (emitInitLocal) {
        em.line(3, "_cblInitLocalStorage();");
      }
      switch (em.mode) {
        case FLAT, STRUCTURED -> em.line(3, "_cblExecProgramBody();");
        case DISPATCHER -> em.line(3, "_cblExec(0, " + (em.procedures.units().size() - 1) + ");");
      }
      if (hasInvokes) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CONTROL_FLOW_SIGNAL);
        em.line(2, "} catch (CblControlFlowSignal _stop) {");
        em.line(3, "return;");
      } else if (em.emittedStopRun || em.emittedExitProgram || em.program.hasCalls()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_STOP_RUN);
        em.line(2, "} catch (CblStopRun _stop) {");
        em.line(3, "return;");
      }
      em.line(2, "} finally {");
      if (em.isRecursive) {
        em.line(3, "if (_prevFrame == null) {");
        em.line(4, "this._cblFrame.remove();");
        em.line(3, "} else {");
        em.line(4, "this._cblFrame.set(_prevFrame);");
        em.line(3, "}");
        em.line(3, "if (_prevIsSub == null) {");
        em.line(4, "this._cblIsSubprogram.remove();");
        em.line(3, "} else {");
        em.line(4, "this._cblIsSubprogram.set(_prevIsSub);");
        em.line(3, "}");
      } else {
        em.line(3, "this._cblIsSubprogram = _prevIsSub;");
      }
      em.line(3, "_cblCtx.programRegistry().exitMain(this, _cblMainReg);");
      if (em.program.hasCalls()) {
        em.line(3, "_cblCtx.programRegistry().closeAll();");
      }
      if (hasFiles) {
        em.line(3, "_cblCloseAll();");
      }
      em.line(2, "}");
    } finally {
      em.currentBuf = prev;
    }
  }

  void emitSubprogramMethods(boolean hasFiles, boolean emitInitLocal) {
    StringBuilder prev = em.currentBuf;
    em.currentBuf = em.methodsBuf;
    try {
      em.methodsBuf.append('\n');
      em.line(1, "@Override");
      em.line(1, "public String programId() {");
      em.line(
          2,
          "return "
              + CodegenHelpers.escapeJavaString(
                  em.program.ast().programId().trim().toUpperCase(Locale.ROOT))
              + ";");
      em.line(1, "}");

      if (em.isInitial) {
        em.methodsBuf.append('\n');
        em.line(1, "@Override");
        em.line(1, "public boolean isInitial() {");
        em.line(2, "return true;");
        em.line(1, "}");
      }
      if (em.isRecursive) {
        em.methodsBuf.append('\n');
        em.line(1, "@Override");
        em.line(1, "public boolean isRecursive() {");
        em.line(2, "return true;");
        em.line(1, "}");
      }
      if (hasFiles) {
        em.methodsBuf.append('\n');
        em.line(1, "@Override");
        em.line(1, "public void closeFiles() {");
        em.line(2, "_cblCloseAll();");
        em.line(1, "}");
      }

      List<AnalyzedProgram.ResolvedUsingParam> usingParams = em.program.resolvedUsingParams();
      ResolvedDataItem retItem = em.program.resolvedReturningItem();
      int usingCount = usingParams.size();
      em.methodsBuf.append('\n');
      em.line(1, "@Override");
      em.line(1, "public Object invoke(CblArg[] _cblArgs, boolean _cblHasReturning) {");
      em.line(2, "CblArg[] _args = _cblArgs == null ? new CblArg[0] : _cblArgs;");
      if (retItem != null && retItem.isObjectRef()) {
        em.line(
            2,
            "if (_cblHasReturning && _args.length == "
                + (usingCount + 1)
                + " && _args["
                + usingCount
                + "] instanceof CblArg.Reference) {");
        em.line(
            3,
            "throw new CblLinkageException(\"Program '\" + programId() + \"' returns OBJECT"
                + " REFERENCE, which is incompatible with a non-object RETURNING target\");");
        em.line(2, "}");
        em.line(2, "if (_args.length != " + usingCount + ") {");
        em.line(
            3,
            "throw new CblLinkageException(\"Program '\" + programId() + \"' expected "
                + usingCount
                + " USING argument(s), got \" + _args.length);");
        em.line(2, "}");
      } else {
        em.line(
            2,
            "if (_args.length != "
                + usingCount
                + " && !(_cblHasReturning && _args.length == "
                + (usingCount + 1)
                + " && _args["
                + usingCount
                + "] instanceof CblArg.Reference)) {");
        em.line(
            3,
            "throw new CblLinkageException(\"Program '\" + programId() + \"' expected "
                + usingCount
                + " USING argument(s), got \" + _args.length);");
        em.line(2, "}");
      }

      if (em.isRecursive) {
        em.line(2, "Boolean _prevIsSub = this._cblIsSubprogram.get();");
        em.line(2, "_Frame _prevFrame = this._cblFrame.get();");
        em.line(2, "_Frame _frame = new _Frame();");
      } else {
        em.line(2, "boolean _prevIsSub = this._cblIsSubprogram;");
      }
      String targetPrefix = em.isRecursive ? "_frame." : "this.";
      boolean clearLinkageOnExit =
          !em.isRecursive && (!em.linkageBuffers.isEmpty() || !em.linkageObjectRefItems.isEmpty());
      em.line(2, "Object _cblResult = null;");
      em.line(2, "try {");
      List<DeferredOdoCheck> deferredOdoChecks = new ArrayList<>();
      for (int i = 0; i < usingCount; i++) {
        emitBindUsingParam(usingParams.get(i), i, targetPrefix, deferredOdoChecks);
      }
      if (retItem != null) {
        emitBindReturningParam(retItem, usingCount, targetPrefix);
      }
      if (em.isRecursive) {
        em.line(3, "this._cblFrame.set(_frame);");
        em.line(3, "this._cblIsSubprogram.set(Boolean.TRUE);");
      } else {
        em.line(3, "this._cblIsSubprogram = true;");
      }
      if (emitInitLocal) {
        em.line(3, "_cblInitLocalStorage();");
      }
      emitDeferredOdoLengthChecks(deferredOdoChecks, 3);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CALL_EXCEPTION);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_LINKAGE_EXCEPTION);
      em.line(3, "try {");
      switch (em.mode) {
        case FLAT, STRUCTURED -> em.line(4, "_cblExecProgramBody();");
        case DISPATCHER -> em.line(4, "_cblExec(0, " + (em.procedures.units().size() - 1) + ");");
      }
      em.line(3, "} catch (CblExitProgram _ignored) {");
      em.line(3, "} catch (CblCallException _cblBodyEx) {");
      em.line(4, "throw _cblBodyEx.markPostEntry();");
      em.line(3, "} catch (CblLinkageException _cblBodyEx) {");
      em.line(4, "throw _cblBodyEx.markPostEntry();");
      em.line(3, "}");
      if (retItem != null) {
        if (retItem.isObjectRef()) {
          String fName = targetPrefix + retItem.javaFieldName();
          em.line(3, "_cblResult = _cblHasReturning ? " + fName + " : null;");
        } else {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
          String bufName = targetPrefix + retItem.recordBuffer().javaFieldName();
          em.line(
              3,
              "_cblResult = _cblHasReturning ? new CblSlice("
                  + bufName
                  + ", "
                  + bufName
                  + "_off, "
                  + bufName
                  + "_len) : null;");
        }
      } else {
        em.line(3, "_cblResult = _cblHasReturning ? ((long) _cblCtx.returnCode()) : null;");
      }
      em.line(2, "} finally {");
      if (em.isRecursive) {
        em.line(3, "if (_prevFrame == null) {");
        em.line(4, "this._cblFrame.remove();");
        em.line(3, "} else {");
        em.line(4, "this._cblFrame.set(_prevFrame);");
        em.line(3, "}");
        em.line(3, "if (_prevIsSub == null) {");
        em.line(4, "this._cblIsSubprogram.remove();");
        em.line(3, "} else {");
        em.line(4, "this._cblIsSubprogram.set(_prevIsSub);");
        em.line(3, "}");
      } else {
        em.line(3, "this._cblIsSubprogram = _prevIsSub;");
      }
      if (clearLinkageOnExit) {
        for (var lb : em.linkageBuffers) {
          String f = "this." + lb.javaFieldName();
          em.line(3, f + " = null;");
          em.line(3, f + "_off = 0;");
          em.line(3, f + "_len = 0;");
        }
        for (ResolvedDataItem objItem : em.linkageObjectRefItems) {
          String fName =
              em.isLinkageRefObject(objItem)
                  ? em.linkageObjRefFieldName(objItem)
                  : objItem.javaFieldName();
          em.line(3, "this." + fName + " = null;");
        }
      }
      if (em.isInitial && hasFiles) {
        em.line(3, "_cblCloseAll();");
      }
      em.line(2, "}");
      em.line(2, "return _cblResult;");
      em.line(1, "}");
    } finally {
      em.currentBuf = prev;
    }
  }

  private record DeferredOdoCheck(ResolvedDataItem item, String bufName, String escapedName) {}

  private void emitDeferredOdoLengthChecks(List<DeferredOdoCheck> checks, int indent) {
    for (int i = 0; i < checks.size(); i++) {
      DeferredOdoCheck check = checks.get(i);
      Set<ResolvedDataItem> deps = Collections.newSetFromMap(new IdentityHashMap<>());
      JavaCodeGenerator.Emitter.collectOdoObjects(check.item(), deps);
      StringBuilder guard = new StringBuilder();
      guard.append(check.bufName()).append(" != null");
      Set<String> seenDepBufs = new HashSet<>();
      seenDepBufs.add(check.bufName());
      for (ResolvedDataItem dep : deps) {
        if (dep.isLinkage()
            && dep.isBufferBacked()
            && !JavaCodeGenerator.Emitter.isAncestorOrSelf(check.item(), dep)) {
          String depBuf = em.rawBufRef(dep);
          if (seenDepBufs.add(depBuf)) {
            guard.append(" && ").append(depBuf).append(" != null");
          }
        }
      }
      String actVar = "_actLen" + i;
      em.line(indent, "if (" + guard + ") {");
      em.line(
          indent + 1,
          "int "
              + actVar
              + " = "
              + em.emitEffectiveByteLengthExpr(
                  check.item(),
                  null,
                  JavaCodeGenerator.Emitter.EffectiveLengthMode.UNCLAMPED_ACTUAL)
              + ";");
      em.line(indent + 1, "if (" + check.bufName() + "_len < " + actVar + ") {");
      em.line(
          indent + 2,
          "throw new CblLinkageException(\"LINKAGE parameter '"
              + check.escapedName()
              + "' requires at least \" + "
              + actVar
              + " + \" bytes, but caller passed \" + "
              + check.bufName()
              + "_len);");
      em.line(indent + 1, "}");
      em.line(indent, "}");
    }
  }

  private void emitBindUsingParam(
      AnalyzedProgram.ResolvedUsingParam param,
      int index,
      String targetPrefix,
      List<DeferredOdoCheck> deferredOdoChecks) {
    ResolvedDataItem item = param.item();
    String argVar = "_arg" + index;
    em.line(3, "CblArg " + argVar + " = _args[" + index + "];");
    String pName = CodegenHelpers.escapeJavaStringContent(item.cobolName());
    if (item.isObjectRef()) {
      String type = em.resolvePlainType(item);
      boolean isObject = "java.lang.Object".equals(type);
      String cast = isObject ? "" : "(" + type + ") ";
      if (param.mode() == UsingParam.ParamMode.REFERENCE) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_OBJECT_REF);
        String field = targetPrefix + em.linkageObjRefFieldName(item);
        em.line(3, "if (" + argVar + ".isOmitted()) {");
        em.line(4, field + " = null;");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ObjectRef _or" + index + ") {");
        em.line(4, field + " = _or" + index + ".ref().narrow(" + type + ".class);");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ByObject _bo" + index + ") {");
        if (!isObject) {
          String valVar = "_bov" + index;
          em.line(4, "Object " + valVar + " = _bo" + index + ".value();");
          emitCheckObjectRefType(valVar, type, "BY REFERENCE", pName);
          em.line(4, field + " = new CblObjectRef<>(" + type + ".class, " + cast + valVar + ");");
        } else {
          em.line(
              4,
              field + " = new CblObjectRef<>(java.lang.Object.class, _bo" + index + ".value());");
        }
        em.line(3, "} else {");
        em.line(
            4,
            "throw new CblLinkageException(\"Invalid argument kind for BY REFERENCE OBJECT"
                + " REFERENCE parameter '"
                + pName
                + "'\");");
        em.line(3, "}");
      } else {
        String field = targetPrefix + item.javaFieldName();
        em.line(3, "if (" + argVar + ".isOmitted()) {");
        em.line(
            4,
            "throw new CblLinkageException(\"OMITTED cannot be passed to BY VALUE parameter '"
                + pName
                + "'\");");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ByObject _bo" + index + ") {");
        if (!isObject) {
          String valVar = "_ov" + index;
          em.line(4, "Object " + valVar + " = _bo" + index + ".value();");
          emitCheckObjectRefType(valVar, type, "BY VALUE", pName);
          em.line(4, field + " = " + cast + valVar + ";");
        } else {
          em.line(4, field + " = _bo" + index + ".value();");
        }
        em.line(3, "} else {");
        em.line(
            4,
            "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                + pName
                + "'\");");
        em.line(3, "}");
      }
      return;
    }

    String bufName = targetPrefix + item.recordBuffer().javaFieldName();
    int itemLen = item.byteLength();
    int bufCap = item.recordBuffer().byteLength();
    int minLen = Math.max(itemLen, bufCap);
    boolean hasOdo = JavaCodeGenerator.Emitter.containsOdo(item);
    if (param.mode() == UsingParam.ParamMode.REFERENCE) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      em.line(3, "if (" + argVar + ".isOmitted()) {");
      em.line(4, bufName + " = null;");
      em.line(4, bufName + "_off = 0;");
      em.line(4, bufName + "_len = 0;");
      em.line(3, "} else if (" + argVar + " instanceof CblArg.Reference _r" + index + ") {");
      em.line(4, "CblSlice _s" + index + " = _r" + index + ".slice();");
      if (hasOdo) {
        int refMinLen = item.minPossibleElementByteLength();
        em.line(4, "_s" + index + ".requireMinLength(" + refMinLen + ", \"" + pName + "\");");
        deferredOdoChecks.add(new DeferredOdoCheck(item, bufName, pName));
      } else {
        em.line(4, "_s" + index + ".requireMinLength(" + minLen + ", \"" + pName + "\");");
      }
      em.line(4, bufName + " = _s" + index + ".buf();");
      em.line(4, bufName + "_off = _s" + index + ".offset();");
      em.line(4, bufName + "_len = _s" + index + ".length();");
      em.line(3, "} else if (" + argVar + " instanceof CblArg.Content _c" + index + ") {");
      em.line(4, "CblSlice _s" + index + " = _c" + index + ".slice();");
      if (hasOdo) {
        em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
        int contentMinLen = item.minPossibleElementByteLength();
        em.line(4, "_s" + index + ".requireMinLength(" + contentMinLen + ", \"" + pName + "\");");
        em.line(4, "if (_s" + index + ".length() < " + bufCap + ") {");
        em.line(5, "byte[] _pad" + index + " = new byte[" + bufCap + "];");
        em.line(5, "Arrays.fill(_pad" + index + ", _cblCtx.encoding().spaceByte());");
        em.line(
            5,
            "System.arraycopy(_s"
                + index
                + ".buf(), _s"
                + index
                + ".offset(), _pad"
                + index
                + ", 0, _s"
                + index
                + ".length());");
        em.line(5, bufName + " = _pad" + index + ";");
        em.line(5, bufName + "_off = 0;");
        em.line(5, bufName + "_len = " + bufCap + ";");
        em.line(4, "} else {");
        em.line(5, bufName + " = _s" + index + ".buf();");
        em.line(5, bufName + "_off = _s" + index + ".offset();");
        em.line(5, bufName + "_len = _s" + index + ".length();");
        em.line(4, "}");
      } else {
        em.line(4, "_s" + index + ".requireMinLength(" + minLen + ", \"" + pName + "\");");
        em.line(4, bufName + " = _s" + index + ".buf();");
        em.line(4, bufName + "_off = _s" + index + ".offset();");
        em.line(4, bufName + "_len = _s" + index + ".length();");
      }
      if (item.isNumeric() || item.isUsageIndex()) {
        em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
        String copyVar = "_valBuf" + index;
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ContentValue _cv" + index + ") {");
        em.line(4, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
        em.line(4, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
        emitByValueNumberDispatch(item, copyVar, "_cv" + index + ".value()");
        em.line(4, bufName + " = " + copyVar + ";");
        em.line(4, bufName + "_off = 0;");
        em.line(4, bufName + "_len = " + bufCap + ";");
        em.line(
            3,
            "} else if ("
                + argVar
                + " instanceof CblArg.Figurative _fig"
                + index
                + " && _fig"
                + index
                + ".numericZero()) {");
        em.line(4, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
        em.line(4, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
        emitByValueNumericWrite(item, copyVar, "0L", "long");
        em.line(4, bufName + " = " + copyVar + ";");
        em.line(4, bufName + "_off = 0;");
        em.line(4, bufName + "_len = " + bufCap + ";");
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        String copyVar = "_valBuf" + index;
        em.line(3, "} else if (" + argVar + " instanceof CblArg.Figurative _fig" + index + ") {");
        em.line(4, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
        em.line(4, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
        em.line(
            4,
            "CblCodec.putAlpha("
                + copyVar
                + ", 0, "
                + itemLen
                + ", CblData.repeatToLength(_fig"
                + index
                + ".pattern(), "
                + itemLen
                + "), "
                + em.encodingExpr()
                + ");");
        em.line(4, bufName + " = " + copyVar + ";");
        em.line(4, bufName + "_off = 0;");
        em.line(4, bufName + "_len = " + bufCap + ";");
      }
      em.line(3, "} else {");
      em.line(
          4,
          "throw new CblLinkageException(\"Invalid argument kind for BY REFERENCE parameter '"
              + pName
              + "'\");");
      em.line(3, "}");
    } else {
      // BY VALUE into a buffer-backed LINKAGE item: allocate a fresh local copy.
      em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      String copyVar = "_valBuf" + index;
      em.line(3, "if (" + argVar + ".isOmitted()) {");
      em.line(
          4,
          "throw new CblLinkageException(\"OMITTED cannot be passed to BY VALUE parameter '"
              + pName
              + "'\");");
      em.line(3, "}");
      em.line(3, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
      em.line(3, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
      em.line(3, "if (" + argVar + " instanceof CblArg.Content _c" + index + ") {");
      em.line(4, "CblSlice _s" + index + " = _c" + index + ".slice();");
      int contentMinLen = hasOdo ? item.minPossibleElementByteLength() : minLen;
      em.line(4, "_s" + index + ".requireMinLength(" + contentMinLen + ", \"" + pName + "\");");
      em.line(
          4,
          "System.arraycopy(_s"
              + index
              + ".buf(), _s"
              + index
              + ".offset(), "
              + copyVar
              + ", 0, Math.min(_s"
              + index
              + ".length(), "
              + bufCap
              + "));");
      if (item.isNumeric() || item.isUsageIndex()) {
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ContentValue _cv" + index + ") {");
        emitByValueNumberDispatch(item, copyVar, "_cv" + index + ".value()");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ByLong _bl" + index + ") {");
        emitByValueNumericWrite(item, copyVar, "_bl" + index + ".value()", "long");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ByDouble _bd" + index + ") {");
        emitByValueNumericWrite(item, copyVar, "_bd" + index + ".value()", "double");
        em.line(3, "} else if (" + argVar + " instanceof CblArg.ByFloat _bf" + index + ") {");
        emitByValueNumericWrite(item, copyVar, "_bf" + index + ".value()", "float");
        em.line(
            3,
            "} else if ("
                + argVar
                + " instanceof CblArg.Figurative _fig"
                + index
                + " && _fig"
                + index
                + ".numericZero()) {");
        emitByValueNumericWrite(item, copyVar, "0L", "long");
        em.line(
            3,
            "} else if ("
                + argVar
                + " instanceof CblArg.ByObject _bo"
                + index
                + " && _bo"
                + index
                + ".value() instanceof java.lang.Number _bn"
                + index
                + ") {");
        emitByValueNumberDispatch(item, copyVar, "_bn" + index);
        em.line(3, "} else {");
        em.line(
            4,
            "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                + pName
                + "'\");");
        em.line(3, "}");
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        em.line(3, "} else if (" + argVar + " instanceof CblArg.Figurative _fig" + index + ") {");
        em.line(
            4,
            "CblCodec.putAlpha("
                + copyVar
                + ", 0, "
                + itemLen
                + ", CblData.repeatToLength(_fig"
                + index
                + ".pattern(), "
                + itemLen
                + "), "
                + em.encodingExpr()
                + ");");
        String strExpr = "_cs" + index + ".toString()";
        if (item.isString() && item.isJustifiedRight()) {
          strExpr = "CblData.fixAlphaRight(" + strExpr + ", " + item.length() + ")";
        }
        em.line(
            3,
            "} else if ("
                + argVar
                + " instanceof CblArg.ByObject _bo"
                + index
                + " && _bo"
                + index
                + ".value() instanceof CharSequence _cs"
                + index
                + ") {");
        em.line(
            4,
            "CblCodec.putAlpha("
                + copyVar
                + ", 0, "
                + itemLen
                + ", "
                + strExpr
                + ", "
                + em.encodingExpr()
                + ");");
        em.line(3, "} else {");
        em.line(
            4,
            "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                + pName
                + "'\");");
        em.line(3, "}");
      }
      em.line(3, bufName + " = " + copyVar + ";");
      em.line(3, bufName + "_off = 0;");
      em.line(3, bufName + "_len = " + bufCap + ";");
    }
  }

  void emitNumberDispatchToBuf(
      ResolvedDataItem item, String bufVar, String offExpr, String numExpr, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ARG);
    em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
    em.useImport(JavaCodeGenerator.IMPORT_BIG_INTEGER);
    String snapVar = em.nextTemp();
    String bdVar = em.nextTemp();
    String biVar = em.nextTemp();
    em.line(indent, "java.lang.Number " + snapVar + " = CblArg.snapshotNumber(" + numExpr + ");");
    em.line(indent, "if (" + snapVar + " instanceof BigDecimal " + bdVar + ") {");
    emitFittedNumericWrite(item, bufVar, offExpr, bdVar, "BigDecimal", indent + 1);
    em.line(indent, "} else if (" + snapVar + " instanceof BigInteger " + biVar + ") {");
    emitFittedNumericWrite(
        item, bufVar, offExpr, "new BigDecimal(" + biVar + ")", "BigDecimal", indent + 1);
    em.line(
        indent,
        "} else if ("
            + snapVar
            + " instanceof Long || "
            + snapVar
            + " instanceof Integer || "
            + snapVar
            + " instanceof Short || "
            + snapVar
            + " instanceof Byte) {");
    emitFittedNumericWrite(item, bufVar, offExpr, snapVar + ".longValue()", "long", indent + 1);
    em.line(indent, "} else if (" + snapVar + " instanceof Float) {");
    emitFittedNumericWrite(item, bufVar, offExpr, snapVar + ".floatValue()", "float", indent + 1);
    em.line(indent, "} else {");
    emitFittedNumericWrite(item, bufVar, offExpr, snapVar + ".doubleValue()", "double", indent + 1);
    em.line(indent, "}");
  }

  private void emitByValueNumberDispatch(ResolvedDataItem item, String bufVar, String numExpr) {
    emitNumberDispatchToBuf(item, bufVar, "0", numExpr, 4);
  }

  private void emitByValueNumericWrite(
      ResolvedDataItem item, String bufVar, String rawExpr, String kind) {
    emitFittedNumericWrite(item, bufVar, "0", rawExpr, kind, 4);
  }

  private void emitFittedNumericWrite(
      ResolvedDataItem item,
      String bufVar,
      String offExpr,
      String rawExpr,
      String kind,
      int indent) {
    String valExpr = fitNumericExpr(item, rawExpr, kind);
    em.line(indent, em.emitWriteNumericToBufStmt(item, bufVar, offExpr, valExpr));
  }

  String fitNumericExpr(ResolvedDataItem item, String rawExpr, String kind) {
    return switch (item.javaType()) {
      case BIG_DECIMAL, LONG -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
          em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        }
        yield switch (kind) {
          case "BigDecimal" -> em.moveArithEmitter.fitFromBigDecimal(item, rawExpr, false, false);
          case "float" -> em.moveArithEmitter.fitFromFloat(item, rawExpr, false, false);
          case "double" -> em.moveArithEmitter.fitFromDouble(item, rawExpr, false, false);
          case "long" -> {
            if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
              yield em.moveArithEmitter.fitFromBigDecimal(
                  item, "BigDecimal.valueOf(" + rawExpr + ")", false, false);
            }
            yield em.emitFitLongExpr(item, rawExpr);
          }
          default -> throw new IllegalArgumentException("Unexpected numeric kind: " + kind);
        };
      }
      case FLOAT ->
          switch (kind) {
            case "BigDecimal" -> rawExpr + ".floatValue()";
            case "float" -> rawExpr;
            default -> "(float) (" + rawExpr + ")";
          };
      case DOUBLE ->
          switch (kind) {
            case "BigDecimal" -> rawExpr + ".doubleValue()";
            case "double" -> rawExpr;
            default -> "(double) (" + rawExpr + ")";
          };
      case INT ->
          "BigDecimal".equals(kind)
              ? rawExpr + ".intValue()"
              : ("int".equals(kind) ? rawExpr : "(int) (" + rawExpr + ")");
      default -> rawExpr;
    };
  }

  private void emitCheckObjectRefType(String valVar, String type, String modeLabel, String pName) {
    em.line(4, "if (" + valVar + " != null && !" + type + ".class.isInstance(" + valVar + ")) {");
    em.line(
        5,
        "throw new CblLinkageException(\"Invalid runtime type for "
            + modeLabel
            + " OBJECT REFERENCE parameter '"
            + pName
            + "': expected "
            + type
            + ", got \" + "
            + valVar
            + ".getClass().getName());");
    em.line(4, "}");
  }

  private void emitBindReturningParam(
      ResolvedDataItem retItem, int retArgIdx, String targetPrefix) {
    if (retItem.isObjectRef()) {
      em.line(3, targetPrefix + retItem.javaFieldName() + " = null;");
      return;
    }
    em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
    em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
    String bufName = targetPrefix + retItem.recordBuffer().javaFieldName();
    int bufCap = retItem.recordBuffer().byteLength();
    int minLen = Math.max(retItem.byteLength(), bufCap);
    boolean hasOdo = JavaCodeGenerator.Emitter.containsOdo(retItem);
    String pName = CodegenHelpers.escapeJavaStringContent(retItem.cobolName());
    em.line(
        3,
        "if (_cblHasReturning && _args.length > "
            + retArgIdx
            + " && _args["
            + retArgIdx
            + "] instanceof CblArg.Reference _retRef) {");
    em.line(4, "CblSlice _retSlice = _retRef.slice();");
    if (hasOdo) {
      int retMinLen = retItem.minPossibleElementByteLength();
      em.line(4, "_retSlice.requireMinLength(" + retMinLen + ", \"" + pName + "\");");
      em.line(4, bufName + " = _retSlice.buf();");
      em.line(4, bufName + "_off = _retSlice.offset();");
      em.line(4, bufName + "_len = Math.min(_retSlice.length(), " + minLen + ");");
    } else {
      em.line(4, "_retSlice.requireMinLength(" + minLen + ", \"" + pName + "\");");
      em.line(4, bufName + " = _retSlice.buf();");
      em.line(4, bufName + "_off = _retSlice.offset();");
      em.line(4, bufName + "_len = " + minLen + ";");
    }
    em.line(3, "} else {");
    em.line(4, "byte[] _retScratch = new byte[" + bufCap + "];");
    em.line(4, "Arrays.fill(_retScratch, _cblCtx.encoding().spaceByte());");
    em.line(4, bufName + " = _retScratch;");
    em.line(4, bufName + "_off = 0;");
    em.line(4, bufName + "_len = " + bufCap + ";");
    em.line(3, "}");
  }

  void emitCancel(CancelStmt stmt, int indent) {
    for (Operand target : stmt.targets()) {
      AnalyzedProgram.ResolvedNestedCall nested = em.program.resolvedNestedCancel(target);
      if (nested != null) {
        em.line(
            indent,
            em.ownerPrefix(nested.ancestorHops())
                + "_cblCancelNested_"
                + nested.cacheFieldBase()
                + "();");
      } else {
        em.line(indent, "_cblCtx.programRegistry().cancel(" + emitProgramTargetExpr(target) + ");");
      }
    }
  }

  boolean emitCall(CallStmt stmt, int indent) {
    boolean hasOnEx = !stmt.onException().isEmpty();
    boolean hasNotOnEx = !stmt.notOnException().isEmpty();
    boolean hasExHandlers = hasOnEx || hasNotOnEx;
    String okVar = hasNotOnEx ? em.nextTemp() : null;

    if (hasExHandlers) {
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
      String exVar = em.nextTemp();
      String callExVar = em.nextTemp();
      em.line(indent, "} catch (CblCallException | CblLinkageException " + exVar + ") {");
      em.line(
          indent + 1,
          "if ("
              + exVar
              + " instanceof CblCallException "
              + callExVar
              + " ? "
              + callExVar
              + ".isPostEntry() : ((CblLinkageException) "
              + exVar
              + ").isPostEntry()) {");
      em.line(indent + 2, "throw " + exVar + ";");
      em.line(indent + 1, "}");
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
            if (em.isLinkageRefObject(item)
                && item.parent() == null
                && ref.subscripts().isEmpty()
                && !ref.hasRefMod()) {
              String objRefVar = em.nextTemp();
              String objType = em.resolvePlainType(item);
              em.line(
                  indent,
                  "CblObjectRef<"
                      + objType
                      + "> "
                      + objRefVar
                      + " = "
                      + em.linkageObjRefExpr(item)
                      + ";");
              argExprs.add(
                  objRefVar + " == null ? CblArg.OMITTED : CblArg.objectRef(" + objRefVar + ")");
            } else if (em.isLinkageRefObject(item)) {
              em.usesRequireLinkageObj = true;
              argExprs.add(
                  "CblArg.objectRef(_cblRequireLinkageObj("
                      + em.linkageObjRefExpr(item)
                      + ", "
                      + CodegenHelpers.escapeJavaString(item.cobolName())
                      + "))");
            } else if (em.isBoxedWsObjectRef(item)) {
              argExprs.add("CblArg.objectRef(" + em.boxedWsObjRefExpr(item) + ")");
            } else {
              boolean cacheable = ref.subscripts().isEmpty();
              String holderVar = null;
              if (cacheable && objRefHolders != null) {
                holderVar = objRefHolders.get(item);
              }
              if (holderVar == null) {
                holderVar = em.nextTemp();
                String objType = em.resolvePlainType(item);
                em.line(
                    indent,
                    "CblObjectRef<"
                        + objType
                        + "> "
                        + holderVar
                        + " = new CblObjectRef<>("
                        + objType
                        + ".class, "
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
            SliceExprs slice = emitBufferRefModSlice(ref, item, indent);
            argExprs.add(
                "CblArg.byReference("
                    + slice.bufExpr()
                    + ", "
                    + slice.offExpr()
                    + ", "
                    + slice.lenExpr()
                    + ")");
          } else if (item.isLinkage()
              && item.parent() == null
              && (item.ast().level() == 1 || item.ast().level() == 77)
              && ref.subscripts().isEmpty()) {
            String bufVar = em.nextTemp();
            em.line(indent, "byte[] " + bufVar + " = " + em.rawBufRef(item) + ";");
            String off = em.emitOffsetExpr(item, List.of());
            String len =
                em.emitEffectiveByteLengthExpr(
                    item, off, JavaCodeGenerator.Emitter.EffectiveLengthMode.REFERENCE_SLICE);
            argExprs.add(
                bufVar
                    + " == null ? CblArg.OMITTED : CblArg.byReference("
                    + bufVar
                    + ", "
                    + off
                    + ", "
                    + len
                    + ")");
          } else {
            String buf = em.bufExpr(item);
            String off = em.emitOffsetExpr(item, ref.subscripts());
            if (item.isLinkage()
                && (!ref.subscripts().isEmpty()
                    || item.isVariablyLocated()
                    || em.needsLinkageAlphaGuard(item))) {
              String bufVar = em.nextTemp();
              String offVar = em.nextTemp();
              String lenVar = em.nextTemp();
              em.line(indent, "byte[] " + bufVar + " = " + buf + ";");
              em.line(indent, "int " + offVar + " = " + off + ";");
              em.line(
                  indent,
                  "int "
                      + lenVar
                      + " = "
                      + em.emitEffectiveByteLengthExpr(
                          item,
                          offVar,
                          JavaCodeGenerator.Emitter.EffectiveLengthMode.REFERENCE_SLICE)
                      + ";");
              String rawBuf = em.rawBufRef(item);
              String safeOff =
                  "("
                      + lenVar
                      + " == 0 ? "
                      + rawBuf
                      + "_off + "
                      + rawBuf
                      + "_len : "
                      + offVar
                      + ")";
              argExprs.add("CblArg.byReference(" + bufVar + ", " + safeOff + ", " + lenVar + ")");
            } else {
              String len =
                  em.emitEffectiveByteLengthExpr(
                      item, off, JavaCodeGenerator.Emitter.EffectiveLengthMode.REFERENCE_SLICE);
              argExprs.add("CblArg.byReference(" + buf + ", " + off + ", " + len + ")");
            }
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
                if (ref.hasRefMod()) {
                  SliceExprs slice = emitBufferRefModSlice(ref, item, indent);
                  argExprs.add(
                      "CblArg.byContent("
                          + slice.bufExpr()
                          + ", "
                          + slice.offExpr()
                          + ", "
                          + slice.lenExpr()
                          + ")");
                } else {
                  String buf = em.bufExpr(item);
                  String off = em.emitOffsetExpr(item, ref.subscripts());
                  if (item.isLinkage()
                      && (!ref.subscripts().isEmpty()
                          || item.isVariablyLocated()
                          || em.needsLinkageAlphaGuard(item))) {
                    String bufVar = em.nextTemp();
                    String offVar = em.nextTemp();
                    String lenVar = em.nextTemp();
                    em.line(indent, "byte[] " + bufVar + " = " + buf + ";");
                    em.line(indent, "int " + offVar + " = " + off + ";");
                    em.line(
                        indent,
                        "int "
                            + lenVar
                            + " = "
                            + em.emitEffectiveByteLengthExpr(
                                item, offVar, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL)
                            + ";");
                    String rawBuf = em.rawBufRef(item);
                    String safeOff =
                        "("
                            + lenVar
                            + " == 0 ? "
                            + rawBuf
                            + "_off + "
                            + rawBuf
                            + "_len : "
                            + offVar
                            + ")";
                    argExprs.add(
                        "CblArg.byContent(" + bufVar + ", " + safeOff + ", " + lenVar + ")");
                  } else {
                    String len =
                        em.emitEffectiveByteLengthExpr(
                            item, off, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
                    argExprs.add("CblArg.byContent(" + buf + ", " + off + ", " + len + ")");
                  }
                }
              } else if (item.isNumeric() || item.isUsageIndex()) {
                String tmpBuf = em.nextTemp();
                int byteLen = item.isUsageIndex() ? 4 : item.storageByteLength();
                em.line(indent, "byte[] " + tmpBuf + " = new byte[" + byteLen + "];");
                em.line(
                    indent,
                    em.emitWriteNumericToBufStmt(
                        item, tmpBuf, "0", em.emitReadAtOffset(item, "0")));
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
          } else if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
            argExprs.add("CblArg.byValue((Object) null)");
          } else if (op instanceof FigurativeLiteral fig) {
            if (fig.kind() == FigurativeKind.ZERO) {
              argExprs.add("CblArg.byFigurative(\"0\", true)");
            } else if (fig.kind() == FigurativeKind.ALL
                && (fig.allLiteral() == null || fig.allLiteral().isEmpty())) {
              argExprs.add("CblArg.byFigurative(\" \", false)");
            } else {
              argExprs.add("CblArg.byFigurative(" + em.emitFigurativeSingleChar(fig) + ", false)");
            }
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
          if (arg.value() instanceof FigurativeLiteral fig && fig.kind() != FigurativeKind.NULL) {
            if (fig.kind() == FigurativeKind.ZERO) {
              argExprs.add("CblArg.byFigurative(\"0\", true)");
            } else if (fig.kind() == FigurativeKind.ALL
                && (fig.allLiteral() == null || fig.allLiteral().isEmpty())) {
              argExprs.add("CblArg.byFigurative(\" \", false)");
            } else {
              argExprs.add("CblArg.byFigurative(" + em.emitFigurativeSingleChar(fig) + ", false)");
            }
          } else if (arg.value() != null) {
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
    boolean retNeedsWriteBack = false;
    if (retItem != null && !retItem.isObjectRef()) {
      retBufVar = em.nextTemp();
      retOffVar = em.nextTemp();
      retLenVar = em.nextTemp();
      if (retItem.isBufferBacked()) {
        em.line(indent, "byte[] " + retBufVar + " = " + em.bufExpr(retItem) + ";");
        em.line(
            indent,
            "int " + retOffVar + " = " + em.emitOffsetExpr(retItem, retRef.subscripts()) + ";");
        em.line(
            indent,
            "int "
                + retLenVar
                + " = "
                + em.emitEffectiveByteLengthExpr(
                    retItem,
                    retOffVar,
                    JavaCodeGenerator.Emitter.EffectiveLengthMode.REFERENCE_SLICE)
                + ";");
        // Stage RETURNING into a temporary buffer so caller storage stays unchanged on ON
        // EXCEPTION.
        String retStageVar = em.nextTemp();
        em.line(indent, "byte[] " + retStageVar + " = new byte[" + retLenVar + "];");
        em.line(indent, "if (" + retLenVar + " > 0) {");
        em.line(
            indent + 1,
            "System.arraycopy("
                + retBufVar
                + ", "
                + retOffVar
                + ", "
                + retStageVar
                + ", 0, "
                + retLenVar
                + ");");
        em.line(indent, "}");
        argExprs.add("CblArg.byReference(" + retStageVar + ", 0, " + retLenVar + ")");
      } else {
        int byteLen = retItem.storageByteLength();
        em.line(indent, "byte[] " + retBufVar + " = new byte[" + byteLen + "];");
        if (retItem.isString()) {
          em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
          em.line(indent, "Arrays.fill(" + retBufVar + ", " + em.encodingExpr() + ".spaceByte());");
          em.line(
              indent,
              em.emitBufferAlphaWriteStmt(
                  retBufVar, "0", String.valueOf(byteLen), em.emitReadAtOffset(retItem, "0")));
        } else {
          em.line(
              indent,
              em.emitWriteNumericToBufStmt(
                  retItem, retBufVar, "0", em.emitReadAtOffset(retItem, "0")));
        }
        em.line(indent, "int " + retOffVar + " = 0;");
        em.line(indent, "int " + retLenVar + " = " + byteLen + ";");
        retNeedsWriteBack = true;
        argExprs.add("CblArg.byReference(" + retBufVar + ", " + retOffVar + ", " + retLenVar + ")");
      }
    }

    String argsArray =
        argExprs.isEmpty()
            ? "new CblArg[0]"
            : "new CblArg[] { " + String.join(", ", argExprs) + " }";
    String hasRetExpr = Boolean.toString(retItem != null);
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
        emitCallResultAssign(
            retItem, retRef, retBufVar, retOffVar, retLenVar, retVar, retNeedsWriteBack, indent);
      }
    } else if (retItem != null) {
      String retVar = em.nextTemp();
      em.line(indent, "Object " + retVar + " = " + callExpr + ";");
      emitCallResultAssign(
          retItem, retRef, retBufVar, retOffVar, retLenVar, retVar, retNeedsWriteBack, indent);
    } else {
      em.line(indent, callExpr + ";");
    }
  }

  private void emitNumberDispatchToNumericEdited(
      ResolvedDataItem item, String offExpr, String numExpr, int indent) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ARG);
    em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
    em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
    em.useImport(JavaCodeGenerator.IMPORT_BIG_INTEGER);
    String snapVar = em.nextTemp();
    String bdVar = em.nextTemp();
    String biVar = em.nextTemp();
    String edVar = em.nextTemp();
    String maskLit = CodegenHelpers.escapeJavaString(item.effectiveEditMask());
    String bwz = Boolean.toString(item.isBlankWhenZero());
    em.line(indent, "java.lang.Number " + snapVar + " = CblArg.snapshotNumber(" + numExpr + ");");
    em.line(indent, "String " + edVar + ";");
    em.line(indent, "if (" + snapVar + " instanceof BigDecimal " + bdVar + ") {");
    em.line(
        indent + 1,
        edVar + " = CblEdit.formatNumericEdited(" + bdVar + ", " + maskLit + ", " + bwz + ");");
    em.line(indent, "} else if (" + snapVar + " instanceof BigInteger " + biVar + ") {");
    em.line(
        indent + 1,
        edVar
            + " = CblEdit.formatNumericEdited(new BigDecimal("
            + biVar
            + "), "
            + maskLit
            + ", "
            + bwz
            + ");");
    em.line(
        indent,
        "} else if ("
            + snapVar
            + " instanceof Long || "
            + snapVar
            + " instanceof Integer || "
            + snapVar
            + " instanceof Short || "
            + snapVar
            + " instanceof Byte) {");
    em.line(
        indent + 1,
        edVar
            + " = CblEdit.formatNumericEdited("
            + snapVar
            + ".longValue(), "
            + maskLit
            + ", "
            + bwz
            + ");");
    em.line(indent, "} else if (" + snapVar + " instanceof Float) {");
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    em.line(
        indent + 1,
        edVar
            + " = CblEdit.formatNumericEdited(CblData.floatToDec("
            + snapVar
            + ".floatValue()), "
            + maskLit
            + ", "
            + bwz
            + ");");
    em.line(indent, "} else {");
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    em.line(
        indent + 1,
        edVar
            + " = CblEdit.formatNumericEdited(CblData.doubleToDec("
            + snapVar
            + ".doubleValue()), "
            + maskLit
            + ", "
            + bwz
            + ");");
    em.line(indent, "}");
    em.line(indent, em.emitWriteStmtAtOffset(item, offExpr, edVar));
  }

  private void emitCallResultAssign(
      ResolvedDataItem retItem,
      IdentifierRef retRef,
      String retBufVar,
      String retOffVar,
      String retLenVar,
      String retVar,
      boolean retNeedsWriteBack,
      int indent) {
    String nameEsc = CodegenHelpers.escapeJavaStringContent(retItem.cobolName());
    if (retItem.isObjectRef()) {
      String retType = em.resolvePlainType(retItem);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_LINKAGE_EXCEPTION);
      em.line(indent, "if (" + retVar + " instanceof CblSlice) {");
      em.line(
          indent + 1,
          "throw new CblLinkageException(\"Cannot assign non-object return value to CALL RETURNING"
              + " OBJECT REFERENCE target '"
              + nameEsc
              + "'\");");
      em.line(indent, "}");
      if (!"java.lang.Object".equals(retType)) {
        em.line(
            indent,
            "if (" + retVar + " != null && !" + retType + ".class.isInstance(" + retVar + ")) {");
        em.line(
            indent + 1,
            "throw new CblLinkageException(\"Invalid runtime type for CALL RETURNING target '"
                + nameEsc
                + "': expected "
                + retType
                + ", got \" + "
                + retVar
                + ".getClass().getName());");
        em.line(indent, "}");
      }
      String cast = "java.lang.Object".equals(retType) ? "" : "(" + retType + ") ";
      em.line(indent, em.emitWriteStmt(retRef, cast + retVar));
      return;
    }
    if (retBufVar != null) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
      em.useImport(JavaCodeGenerator.IMPORT_CBL_LINKAGE_EXCEPTION);
      String rsVar = "_rs" + retVar;
      String rcVar = "_rc" + retVar;
      em.line(indent, "if (" + retVar + " instanceof CblSlice " + rsVar + ") {");
      em.line(
          indent + 1, "int " + rcVar + " = Math.min(" + rsVar + ".length(), " + retLenVar + ");");
      em.line(
          indent + 1,
          "if ("
              + rcVar
              + " > 0 && ("
              + rsVar
              + ".buf() != "
              + retBufVar
              + " || "
              + rsVar
              + ".offset() != "
              + retOffVar
              + ")) {");
      em.line(
          indent + 2,
          "System.arraycopy("
              + rsVar
              + ".buf(), "
              + rsVar
              + ".offset(), "
              + retBufVar
              + ", "
              + retOffVar
              + ", "
              + rcVar
              + ");");
      em.line(indent + 1, "}");
      em.line(indent + 1, "if (" + rcVar + " < " + retLenVar + ") {");
      em.line(
          indent + 2,
          "Arrays.fill("
              + retBufVar
              + ", "
              + retOffVar
              + " + "
              + rcVar
              + ", "
              + retOffVar
              + " + "
              + retLenVar
              + ", "
              + em.encodingExpr()
              + ".spaceByte());");
      em.line(indent + 1, "}");
      if (retNeedsWriteBack) {
        em.line(
            indent + 1,
            em.emitWriteStmtAtOffset(retItem, "0", em.emitBufferReadExpr(retItem, retBufVar, "0")));
      }
      if (retItem.isNumeric()) {
        String nVar = "_rn" + retVar;
        em.line(indent, "} else if (" + retVar + " instanceof java.lang.Number " + nVar + ") {");
        if (!retNeedsWriteBack && em.needsLinkageNumericBoundsCheck(retItem)) {
          em.line(
              indent + 1,
              "if ("
                  + retOffVar
                  + " >= "
                  + em.rawBufRef(retItem)
                  + "_off && "
                  + retLenVar
                  + " >= "
                  + retItem.storageByteLength()
                  + ") {");
          emitNumberDispatchToBuf(retItem, retBufVar, retOffVar, nVar, indent + 2);
          em.line(indent + 1, "}");
        } else {
          emitNumberDispatchToBuf(retItem, retBufVar, retOffVar, nVar, indent + 1);
        }
        if (retNeedsWriteBack) {
          em.line(
              indent + 1,
              em.emitWriteStmtAtOffset(
                  retItem, "0", em.emitBufferReadExpr(retItem, retBufVar, "0")));
        }
      } else if (retItem.isNumericEdited()) {
        String nVar = "_rn" + retVar;
        em.line(indent, "} else if (" + retVar + " instanceof java.lang.Number " + nVar + ") {");
        emitNumberDispatchToNumericEdited(retItem, retOffVar, nVar, indent + 1);
        String strVar = "_rst" + retVar;
        em.line(indent, "} else if (" + retVar + " instanceof String " + strVar + ") {");
        String valExpr = strVar;
        if (!retItem.isBufferBacked()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          valExpr = "CblData.fixAlpha(" + strVar + ", " + retItem.length() + ")";
        }
        em.line(indent + 1, em.emitWriteStmtAtOffset(retItem, retOffVar, valExpr));
      } else if (retItem.isString()) {
        String strVar = "_rst" + retVar;
        em.line(indent, "} else if (" + retVar + " instanceof String " + strVar + ") {");
        String valExpr = strVar;
        if (retItem.isJustifiedRight()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          valExpr = "CblData.fixAlphaRight(" + strVar + ", " + retItem.length() + ")";
        } else if (!retItem.isBufferBacked()) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
          valExpr = "CblData.fixAlpha(" + strVar + ", " + retItem.length() + ")";
        }
        em.line(indent + 1, em.emitWriteStmtAtOffset(retItem, retOffVar, valExpr));
      }
      em.line(indent, "} else if (" + retVar + " != null) {");
      em.line(
          indent + 1,
          "throw new CblLinkageException(\"Incompatible return value type \" + "
              + retVar
              + ".getClass().getName() + \" for CALL RETURNING target '"
              + nameEsc
              + "'\");");
      em.line(indent, "}");
    }
  }

  private record SliceExprs(String bufExpr, String offExpr, String lenExpr) {}

  private SliceExprs emitBufferRefModSlice(IdentifierRef ref, ResolvedDataItem item, int indent) {
    String bufVar = em.nextTemp();
    String offVar = em.nextTemp();
    em.line(indent, "byte[] " + bufVar + " = " + em.bufExpr(item) + ";");
    em.line(indent, "int " + offVar + " = " + em.emitOffsetExpr(item, ref.subscripts()) + ";");
    String totalLenExpr =
        em.emitEffectiveByteLengthExpr(
            item, offVar, JavaCodeGenerator.Emitter.EffectiveLengthMode.ACTUAL);
    return emitBufferRefModSlice(ref, bufVar, offVar, totalLenExpr, indent);
  }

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
          "throw new java.lang.IndexOutOfBoundsException(\"COBOL reference modification out of"
              + " bounds\");");
      em.line(indent, "}");
      em.line(indent, "int " + rmLenVar + " = (int) " + rawLenVar + ";");
    } else {
      em.line(indent, "if (" + rmStartVar + " < 1L || " + rmStartVar + " > " + totalVar + ") {");
      em.line(
          indent + 1,
          "throw new java.lang.IndexOutOfBoundsException(\"COBOL reference modification out of"
              + " bounds\");");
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
      if (fig.kind() == FigurativeKind.NULL) {
        return "(Object) null";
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
    return em.fileIoEmitter.emitOperandAsString(op);
  }

  private String emitProgramTargetExpr(Operand target) {
    if (target instanceof StringLiteral sLit) {
      return CodegenHelpers.escapeJavaString(
          sLit.value().trim().toUpperCase(java.util.Locale.ROOT));
    }
    if (target instanceof IdentifierRef ref) {
      return em.stringTableEmitter.emitStringStmtOperand(ref) + ".trim()";
    }
    return em.fileIoEmitter.emitOperandAsString(target) + ".trim()";
  }
}
