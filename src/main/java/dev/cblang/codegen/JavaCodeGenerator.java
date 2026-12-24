package dev.cblang.codegen;

import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.UsingParam;
import dev.cblang.ast.WriteStmt;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.ControlFlowMode;
import dev.cblang.semantic.FileTable;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.LengthExpr;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.OffsetExpr;
import dev.cblang.semantic.ProcedureTable;
import dev.cblang.semantic.RecordBuffer;
import dev.cblang.semantic.ResolvedClass;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import dev.cblang.semantic.SemanticAnalyzer;
import dev.cblang.semantic.SymbolTable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntConsumer;

public final class JavaCodeGenerator {
  static final String IMPORT_ARRAYS = "java.util.Arrays";
  static final String IMPORT_LIST = "java.util.List";
  static final String IMPORT_BIG_DECIMAL = "java.math.BigDecimal";
  static final String IMPORT_BIG_INTEGER = "java.math.BigInteger";
  static final String IMPORT_MATH_CONTEXT = "java.math.MathContext";
  static final String IMPORT_ROUNDING_MODE = "java.math.RoundingMode";
  static final String IMPORT_CBL_RUNTIME_CONTEXT = "dev.cblang.runtime.config.CblRuntimeContext";
  static final String IMPORT_CBL_DATA = "dev.cblang.runtime.data.CblData";
  static final String IMPORT_CBL_CODEC = "dev.cblang.runtime.data.CblCodec";
  static final String IMPORT_CBL_COLLATION = "dev.cblang.runtime.data.CblCollation";
  static final String IMPORT_CBL_ENCODING = "dev.cblang.runtime.data.CblEncoding";
  static final String IMPORT_CBL_EDIT = "dev.cblang.runtime.data.CblEdit";
  static final String IMPORT_CBL_STRING_OPS = "dev.cblang.runtime.data.CblStringOps";
  static final String IMPORT_CBL_FUNCTIONS = "dev.cblang.runtime.data.CblFunctions";
  static final String IMPORT_CBL_CONTROL_FLOW_SIGNAL =
      "dev.cblang.runtime.data.CblControlFlowSignal";
  static final String IMPORT_CBL_STOP_RUN = "dev.cblang.runtime.data.CblStopRun";
  static final String IMPORT_CBL_EXIT_SECTION = "dev.cblang.runtime.data.CblExitSection";
  static final String IMPORT_CBL_ADVANCING = "dev.cblang.runtime.io.CblAdvancing";
  static final String IMPORT_CBL_CONSOLE = "dev.cblang.runtime.io.CblConsole";
  static final String IMPORT_CBL_FILE = "dev.cblang.runtime.io.CblFile";
  static final String IMPORT_CBL_FILE_SPEC = "dev.cblang.runtime.io.CblFileSpec";
  static final String IMPORT_CBL_OPEN_MODE = "dev.cblang.runtime.io.CblOpenMode";
  static final String IMPORT_CBL_START_OP = "dev.cblang.runtime.io.CblStartOp";
  static final String IMPORT_CBL_INTEROP = "dev.cblang.runtime.interop.CblInterop";
  static final String IMPORT_CBL_INTEROP_EXCEPTION =
      "dev.cblang.runtime.interop.CblInteropException";
  static final String IMPORT_CBL_SUBPROGRAM = "dev.cblang.runtime.call.CblSubprogram";
  static final String IMPORT_CBL_ARG = "dev.cblang.runtime.call.CblArg";
  static final String IMPORT_CBL_SLICE = "dev.cblang.runtime.call.CblSlice";
  static final String IMPORT_CBL_OBJECT_REF = "dev.cblang.runtime.call.CblObjectRef";
  static final String IMPORT_CBL_EXIT_PROGRAM = "dev.cblang.runtime.call.CblExitProgram";
  static final String IMPORT_CBL_CALL_EXCEPTION = "dev.cblang.runtime.call.CblCallException";
  static final String IMPORT_CBL_LINKAGE_EXCEPTION = "dev.cblang.runtime.call.CblLinkageException";
  static final int DISPLAY_STRING_BUILDER_THRESHOLD = 32;
  static final int SUM_ACCUMULATOR_THRESHOLD = 32;

  private JavaCodeGenerator() {}

  public static GeneratedJava generate(AnalyzedProgram program) {
    Objects.requireNonNull(program, "program");
    return generate(program, program.targetPackage());
  }

  public static GeneratedJava generate(AnalyzedProgram program, String packageName) {
    Objects.requireNonNull(program, "program");
    Objects.requireNonNull(packageName, "packageName");
    validateOverriddenPackage(program, packageName);
    return new Emitter(program, packageName).emit();
  }

  private static void validateOverriddenPackage(AnalyzedProgram program, String packageName) {
    if (!packageName.isEmpty()
        && !dev.cblang.compiler.JavaSourceCompiler.isValidPackageName(packageName)) {
      throw new IllegalArgumentException("Invalid Java package name: '" + packageName + "'");
    }
    if (packageName.equals(program.targetPackage())) {
      return;
    }
    String fqcn =
        packageName.isEmpty()
            ? program.javaClassName()
            : packageName + "." + program.javaClassName();
    for (AnalyzedProgram.ReferencedInteropType rt : program.referencedInteropTypes()) {
      if (!packageName.isEmpty() && !rt.binaryName().contains(".")) {
        throw new IllegalArgumentException(
            "Cannot reference unnamed-package interop class '"
                + rt.javaSourceTypeName()
                + "' when generating into package '"
                + packageName
                + "'");
      }
      String shadowReason =
          SemanticAnalyzer.describeProgramIdShadowing(
              rt.javaSourceTypeName(), rt.binaryName(), program.javaClassName(), fqcn);
      if (shadowReason != null) {
        throw new IllegalArgumentException(
            "Referenced Java class '" + rt.javaSourceTypeName() + "' " + shadowReason);
      }
    }
  }

  static final class Emitter {
    final AnalyzedProgram program;

    final String packageName;

    final SymbolTable symbols;

    final ProcedureTable procedures;

    final FileTable files;

    final ControlFlowMode mode;

    final boolean isSubprogram;

    final boolean isInitial;

    final boolean isRecursive;

    final List<RecordBuffer> wsAndFdBuffers = new ArrayList<>();

    final List<RecordBuffer> localStorageBuffers = new ArrayList<>();

    final List<RecordBuffer> linkageBuffers = new ArrayList<>();

    final Set<RecordBuffer> localStorageBufferSet =
        Collections.newSetFromMap(new IdentityHashMap<>());

    final Set<RecordBuffer> linkageBufferSet = Collections.newSetFromMap(new IdentityHashMap<>());

    final List<ResolvedDataItem> localStoragePlainItems = new ArrayList<>();

    final List<ResolvedDataItem> linkageObjectRefItems = new ArrayList<>();

    final Map<ResolvedDataItem, UsingParam.ParamMode> linkageParamModes = new IdentityHashMap<>();

    final Set<ResolvedIndexName> localStorageIndexNames =
        Collections.newSetFromMap(new IdentityHashMap<>());

    final Set<String> imports;

    String encodingOverride;

    final RecordViewEmitter recordViewEmitter = new RecordViewEmitter(this);

    boolean emittedStopRun = false;

    boolean emittedExitSection = false;

    boolean emittedExitProgram = false;

    boolean usesCollation = false;

    boolean usesRequireLinkage = false;

    boolean usesRequireLinkageObj = false;

    final List<String> plainRawByteInitStmts = new ArrayList<>();

    final StringBuilder initLocalStorageBuf = new StringBuilder();

    int currentSectionIndex = -1;

    boolean usesRawTypes = false;

    final StringBuilder fieldsBuf = new StringBuilder();

    final StringBuilder bodyBuf = new StringBuilder();

    final StringBuilder methodsBuf = new StringBuilder();

    final StringBuilder initBuffersBuf = new StringBuilder();

    StringBuilder currentBuf = bodyBuf;

    int tempCounter = 0;

    int perfLabelCounter = 0;

    final Deque<PerfFrame> perfFrames = new ArrayDeque<>();

    static final class PerfFrame {
      final String exitStmt;
      final String cycleStmt;
      boolean emittedExit;
      boolean emittedCycle;

      PerfFrame(String exitStmt, String cycleStmt) {
        this.exitStmt = exitStmt;
        this.cycleStmt = cycleStmt;
      }
    }

    final FileIoInteropEmitter fileIoEmitter = new FileIoInteropEmitter(this);
    final StringTableEmitter stringTableEmitter = new StringTableEmitter(this);
    final ControlFlowExprEmitter controlFlowExprEmitter = new ControlFlowExprEmitter(this);
    final MoveArithmeticEmitter moveArithEmitter = new MoveArithmeticEmitter(this);

    Emitter(AnalyzedProgram program, String packageName) {
      this(program, packageName, new TreeSet<>());
    }

    Emitter(AnalyzedProgram program, String packageName, Set<String> sharedImports) {
      this.program = program;
      this.packageName = packageName;
      this.imports = sharedImports;
      this.symbols = program.symbols();
      this.procedures = program.procedures();
      this.files = program.files();
      this.mode = program.controlFlowMode();
      this.isSubprogram =
          program.isNested() || program.hasSubprogramFeatures() || program.hasCalls();
      this.isInitial = program.ast().attributes().initial();
      this.isRecursive = program.ast().attributes().recursive();
      for (AnalyzedProgram.ResolvedUsingParam p : program.resolvedUsingParams()) {
        linkageParamModes.put(p.item(), p.mode());
      }
      Set<RecordBuffer> seenBufs = Collections.newSetFromMap(new IdentityHashMap<>());
      for (ResolvedDataItem root : symbols.rootItems()) {
        if (root.isBufferBacked() && seenBufs.add(root.recordBuffer())) {
          if (root.isLinkage()) {
            linkageBuffers.add(root.recordBuffer());
            linkageBufferSet.add(root.recordBuffer());
          } else if (root.isLocalStorage()) {
            localStorageBuffers.add(root.recordBuffer());
            localStorageBufferSet.add(root.recordBuffer());
          } else {
            wsAndFdBuffers.add(root.recordBuffer());
          }
        }
      }
      for (RecordBuffer buf : symbols.recordBuffers()) {
        if (seenBufs.add(buf)) {
          wsAndFdBuffers.add(buf);
        }
      }
      for (ResolvedDataItem item : symbols.items()) {
        if (!item.isBufferBacked()) {
          if (item.isLocalStorage()) {
            localStoragePlainItems.add(item);
          } else if (item.isLinkage() && item.isObjectRef()) {
            linkageObjectRefItems.add(item);
          }
        }
      }
      for (ResolvedIndexName idx : symbols.indexNames()) {
        if (idx.tableItem().isLocalStorage() || (isRecursive && idx.tableItem().isLinkage())) {
          localStorageIndexNames.add(idx);
        }
      }
    }

    String collationExpr() {
      usesCollation = true;
      return "_cblCollation";
    }

    String encodingExpr() {
      return encodingOverride != null ? encodingOverride : "_cblCtx.encoding()";
    }

    String ownerPrefix(int hops) {
      return hops <= 0 ? "" : "_cblParent.".repeat(hops);
    }

    String fileExpr(ResolvedFile file) {
      return ownerPrefix(files.ownerHops(file)) + file.javaFieldName();
    }

    String fileBufRef(ResolvedFile file) {
      return ownerPrefix(files.ownerHops(file)) + file.recordBuffer().javaFieldName();
    }

    String rawBufRef(ResolvedDataItem item) {
      int hops = symbols.ownerHops(item);
      if (hops > 0) {
        return ownerPrefix(hops) + item.recordBuffer().javaFieldName();
      }
      String name = item.recordBuffer().javaFieldName();
      if (isRecursive && (item.isLocalStorage() || item.isLinkage())) {
        return "_cblFrame.get()." + name;
      }
      return name;
    }

    String bufExpr(ResolvedDataItem item) {
      String ref = rawBufRef(item);
      if (item.isLinkage()) {
        usesRequireLinkage = true;
        return "requireLinkage("
            + ref
            + ", "
            + CodegenHelpers.escapeJavaString(item.cobolName())
            + ")";
      }
      return ref;
    }

    String linkageObjRefExpr(ResolvedDataItem item) {
      String name = item.javaFieldName() + "Ref";
      return isRecursive ? "_cblFrame.get()." + name : name;
    }

    boolean isLinkageRefObject(ResolvedDataItem item) {
      if (!item.isLinkage() || !item.isObjectRef()) {
        return false;
      }
      UsingParam.ParamMode pm = linkageParamModes.get(item);
      return pm == UsingParam.ParamMode.REFERENCE;
    }

    String plainFieldExpr(ResolvedDataItem item) {
      int hops = symbols.ownerHops(item);
      if (hops > 0) {
        return ownerPrefix(hops) + item.javaFieldName();
      }
      if (item.isLinkage() && item.isObjectRef()) {
        if (isLinkageRefObject(item)) {
          usesRequireLinkageObj = true;
          return "requireLinkageObj("
              + linkageObjRefExpr(item)
              + ", "
              + CodegenHelpers.escapeJavaString(item.cobolName())
              + ").get()";
        }
        return isRecursive ? "_cblFrame.get()." + item.javaFieldName() : item.javaFieldName();
      }
      if (isRecursive && item.isLocalStorage()) {
        return "_cblFrame.get()." + item.javaFieldName();
      }
      return item.javaFieldName();
    }

    String indexFieldExpr(ResolvedIndexName idx) {
      int hops = symbols.ownerHops(idx);
      if (hops > 0) {
        return ownerPrefix(hops) + idx.javaFieldName();
      }
      return (isRecursive && localStorageIndexNames.contains(idx))
          ? "_cblFrame.get()." + idx.javaFieldName()
          : idx.javaFieldName();
    }

    String isSubprogramExpr() {
      return isRecursive ? "Boolean.TRUE.equals(_cblIsSubprogram.get())" : "_cblIsSubprogram";
    }

    boolean hasLocalStorageState() {
      return !localStorageBuffers.isEmpty()
          || !localStoragePlainItems.isEmpty()
          || !localStorageIndexNames.isEmpty();
    }

    GeneratedJava emit() {
      useImport(IMPORT_CBL_RUNTIME_CONTEXT);
      if (isSubprogram) {
        useImport(IMPORT_CBL_SUBPROGRAM);
        useImport(IMPORT_CBL_ARG);
        useImport(IMPORT_CBL_EXIT_PROGRAM);
        useImport(IMPORT_CBL_LINKAGE_EXCEPTION);
      }
      fieldsBuf.append("    private final CblRuntimeContext _cblCtx;\n");
      if (isRecursive) {
        fieldsBuf.append(
            "    private final ThreadLocal<Boolean> _cblIsSubprogram = new ThreadLocal<>();\n");
        fieldsBuf.append(
            "    private final ThreadLocal<_Frame> _cblFrame = new ThreadLocal<>();\n");
      } else if (isSubprogram) {
        fieldsBuf.append("    private boolean _cblIsSubprogram;\n");
      }
      emitFields();
      if (mode == ControlFlowMode.DISPATCHER) {
        fieldsBuf.append("    private static final int _NEXT = -1;\n");
        fieldsBuf.append("    private static final int _STOP = -2;\n");
        if (procedures.hasExitSection()) {
          fieldsBuf.append("    private static final int _EXIT_SEC = -3;\n");
        }
      }

      boolean hasBuffers = !wsAndFdBuffers.isEmpty();
      if (hasBuffers) {
        emitInitBuffersMethod();
      }
      boolean emitInitLocal = hasLocalStorageState();
      if (emitInitLocal) {
        emitInitLocalStorageMethod();
      }

      boolean hasFiles = !files.isEmpty();
      boolean hasNested = !program.nestedPrograms().isEmpty();
      boolean needsCloseAll = hasFiles || hasNested;
      boolean hasInvokes = !program.resolvedInvokes().isEmpty();
      if (isSubprogram) {
        switch (mode) {
          case FLAT -> {
            currentBuf = methodsBuf;
            methodsBuf.append('\n');
            line(1, "private void execProgramBody() {");
            emitStatements(program.ast().statements(), 2);
            line(1, "}");
            currentBuf = bodyBuf;
          }
          case STRUCTURED -> {
            currentBuf = methodsBuf;
            for (ProcedureTable.ProcedureUnit unit : procedures.units()) {
              methodsBuf.append('\n');
              line(1, "private void " + unit.javaMethodName() + "() {");
              currentSectionIndex = unit.sectionIndex();
              emitStatements(unit.statements(), 2);
              line(1, "}");
            }
            currentSectionIndex = -1;
            methodsBuf.append('\n');
            line(1, "private void execProgramBody() {");
            emitStructuredCallRange(0, procedures.units().size() - 1, 2);
            line(1, "}");
            currentBuf = bodyBuf;
          }
          case DISPATCHER -> {
            emitDispatcherProcedures(needsCloseAll, hasInvokes);
            bodyBuf.setLength(0);
          }
        }
        if (!program.isNested()) {
          emitSubprogramRunBody(needsCloseAll, hasInvokes, emitInitLocal);
        }
        emitSubprogramMethods(needsCloseAll, emitInitLocal);
      } else {
        switch (mode) {
          case FLAT ->
              emitRunTryWrapper(
                  false,
                  hasInvokes,
                  needsCloseAll,
                  false,
                  indent -> emitStatements(program.ast().statements(), indent));
          case STRUCTURED -> emitStructuredProcedures(needsCloseAll, hasInvokes);
          case DISPATCHER -> emitDispatcherProcedures(needsCloseAll, hasInvokes);
        }
      }

      if (hasFiles) {
        useImport(IMPORT_CBL_FILE_SPEC);
      }
      if (needsCloseAll) {
        emitCloseAllMethod();
      }
      if (usesRequireLinkage) {
        useImport(IMPORT_CBL_LINKAGE_EXCEPTION);
        emitRequireLinkageHelper();
      }
      if (usesRequireLinkageObj) {
        useImport(IMPORT_CBL_LINKAGE_EXCEPTION);
        useImport(IMPORT_CBL_OBJECT_REF);
        emitRequireLinkageObjHelper();
      }

      String collationInitExpr = null;
      if (usesCollation) {
        useImport(IMPORT_CBL_COLLATION);
        fieldsBuf.append("    private final CblCollation _cblCollation;\n");
        collationInitExpr = emitCollationInitExpr();
      }

      String className = program.javaClassName();
      Set<String> reservedTypeNames = new HashSet<>();
      reservedTypeNames.add(className);
      List<String> childCacheBases = new ArrayList<>(program.nestedPrograms().size());
      Set<String> usedCacheBases = new HashSet<>();
      for (AnalyzedProgram child : program.nestedPrograms()) {
        reservedTypeNames.add(child.javaClassName());
        String cacheBase =
            NamingUtil.resolveUniqueFieldName(child.ast().programId(), usedCacheBases);
        usedCacheBases.add(cacheBase);
        childCacheBases.add(cacheBase);
      }

      Map<ResolvedDataItem, String> rootViewNames =
          program.hasTypedJavaApi()
              ? recordViewEmitter.allocateRootViewNames(reservedTypeNames)
              : Map.of();
      StringBuilder viewsAndCallsBuf = new StringBuilder();
      if (program.hasTypedJavaApi() && !program.isNested()) {
        recordViewEmitter.emitRootViewClasses(viewsAndCallsBuf, rootViewNames);
        recordViewEmitter.emitDualCallOverloads(viewsAndCallsBuf, rootViewNames, isInitial);
      }

      StringBuilder nestedClassesBuf = new StringBuilder();
      StringBuilder nestedHelpersBuf = new StringBuilder();
      if (hasNested) {
        emitNestedChildrenAndHelpers(nestedClassesBuf, nestedHelpersBuf, childCacheBases);
      }

      StringBuilder classOut = new StringBuilder();
      if (usesRawTypes) {
        classOut.append("@SuppressWarnings({\"rawtypes\", \"unchecked\"})\n");
      }
      if (program.isNested()) {
        classOut
            .append("private static final class ")
            .append(className)
            .append(" implements CblSubprogram {\n");
      } else {
        classOut
            .append("public class ")
            .append(className)
            .append(isSubprogram ? " implements CblSubprogram" : "")
            .append(" {\n");
      }
      if (program.isNested()) {
        classOut
            .append("    private final ")
            .append(program.enclosingClassName())
            .append(" _cblParent;\n");
      }
      if (!fieldsBuf.isEmpty()) {
        classOut.append(fieldsBuf).append('\n');
      }
      if (isRecursive) {
        emitRecursiveFrameClass(classOut);
      }
      if (program.isNested()) {
        classOut
            .append("    private ")
            .append(className)
            .append("(CblRuntimeContext context, ")
            .append(program.enclosingClassName())
            .append(" parent) {\n");
        classOut.append("        this._cblCtx = context;\n");
        classOut.append("        this._cblParent = parent;\n");
      } else {
        classOut.append("    public ").append(className).append("() {\n");
        classOut
            .append("        this(CblRuntimeContext.resolveDefault(")
            .append(className)
            .append(".class));\n");
        classOut.append("    }\n\n");
        classOut.append("    public ").append(className).append("(CblRuntimeContext context) {\n");
        classOut
            .append(
                "        this._cblCtx = context != null ? context :"
                    + " CblRuntimeContext.resolveDefault(")
            .append(className)
            .append(".class);\n");
      }
      if (usesCollation) {
        classOut.append("        this._cblCollation = ").append(collationInitExpr).append(";\n");
      }
      for (String stmt : plainRawByteInitStmts) {
        classOut.append("        ").append(stmt).append('\n');
      }
      if (hasBuffers) {
        classOut.append("        _cblInitBuffers();\n");
      }
      if (hasFiles) {
        for (ResolvedFile file : files.files()) {
          classOut
              .append("        this.")
              .append(file.javaFieldName())
              .append(" = new CblFile(this._cblCtx, ")
              .append(FileIoInteropEmitter.emitCblFileSpecExpr(file))
              .append(", ")
              .append(file.recordBuffer().javaFieldName())
              .append(");\n");
        }
      }
      classOut.append("    }\n");
      if (!program.isNested()) {
        classOut.append('\n');
        classOut.append("    public void run() {\n");
        classOut.append(bodyBuf);
        classOut.append("    }\n\n");
        classOut.append("    public int getReturnCode() {\n");
        classOut.append("        return _cblCtx.returnCode();\n");
        classOut.append("    }\n");
      }
      if (hasBuffers) {
        classOut.append('\n');
        classOut.append(initBuffersBuf);
      }
      if (emitInitLocal) {
        classOut.append('\n');
        classOut.append(initLocalStorageBuf);
      }
      if (!methodsBuf.isEmpty()) {
        classOut.append(methodsBuf);
      }
      if (!nestedHelpersBuf.isEmpty()) {
        classOut.append(nestedHelpersBuf);
      }
      if (!viewsAndCallsBuf.isEmpty()) {
        classOut.append(viewsAndCallsBuf);
      }
      if (!nestedClassesBuf.isEmpty()) {
        classOut.append(nestedClassesBuf);
      }
      if (!program.isNested()) {
        classOut.append('\n');
        classOut.append("    public static void main(String[] args) {\n");
        classOut
            .append("        ")
            .append(className)
            .append(" program = new ")
            .append(className)
            .append("(CblRuntimeContext.fromMainArgs(args, ")
            .append(className)
            .append(".class));\n");
        classOut.append("        program.run();\n");
        classOut.append("        int rc = program.getReturnCode();\n");
        classOut.append("        if (rc != 0) {\n");
        classOut.append("            System.exit(rc);\n");
        classOut.append("        }\n");
        classOut.append("    }\n");
      }
      classOut.append("}\n");

      if (program.isNested()) {
        return new GeneratedJava(packageName, className, classOut.toString());
      }

      StringBuilder out = new StringBuilder(classOut.length() + 512);
      if (!packageName.isEmpty()) {
        out.append("package ").append(packageName).append(";\n\n");
      }
      for (String imp : imports) {
        out.append("import ").append(imp).append(";\n");
      }
      if (!imports.isEmpty()) {
        out.append('\n');
      }
      out.append(classOut);
      return new GeneratedJava(packageName, className, out.toString());
    }

    private void emitNestedChildrenAndHelpers(
        StringBuilder nestedClassesBuf,
        StringBuilder nestedHelpersBuf,
        List<String> childCacheBases) {
      useImport(IMPORT_CBL_ARG);
      useImport(IMPORT_CBL_CALL_EXCEPTION);
      List<AnalyzedProgram> children = program.nestedPrograms();
      for (int i = 0; i < children.size(); i++) {
        AnalyzedProgram child = children.get(i);
        String childClass = child.javaClassName();
        String base = childCacheBases.get(i);
        String idUpper = child.ast().programId().trim().toUpperCase(Locale.ROOT);
        boolean childInitial = child.ast().attributes().initial();
        boolean childRecursive = child.ast().attributes().recursive();
        boolean childHasClose = !child.files().isEmpty() || !child.nestedPrograms().isEmpty();

        fieldsBuf
            .append("    private final Object _cblNestedLock_")
            .append(base)
            .append(" = new Object();\n");
        if (!childInitial) {
          fieldsBuf
              .append("    private ")
              .append(childClass)
              .append(" _cblNestedInst_")
              .append(base)
              .append(";\n");
        }
        fieldsBuf.append("    private int _cblNestedActive_").append(base).append(";\n");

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
                  "                throw new CblCallException(\"Recursive CALL to non-RECURSIVE nested program '")
              .append(idUpper)
              .append("'\");\n");
          nestedHelpersBuf.append("            }\n");
          nestedHelpersBuf.append("            _cblNestedActive_").append(base).append("++;\n");
          nestedHelpersBuf.append("        }\n");
          nestedHelpersBuf
              .append("        ")
              .append(childClass)
              .append(" _inst = new ")
              .append(childClass)
              .append("(this._cblCtx, this);\n");
          nestedHelpersBuf.append("        try {\n");
          nestedHelpersBuf.append("            return _inst.invoke(_args, _hasRet);\n");
          nestedHelpersBuf.append("        } finally {\n");
          if (childHasClose) {
            nestedHelpersBuf.append("            _inst._cblCloseAll();\n");
          }
          nestedHelpersBuf
              .append("            synchronized (_cblNestedLock_")
              .append(base)
              .append(") {\n");
          nestedHelpersBuf.append("                _cblNestedActive_").append(base).append("--;\n");
          nestedHelpersBuf.append("            }\n");
          nestedHelpersBuf.append("        }\n");
          nestedHelpersBuf.append("    }\n\n");
          nestedHelpersBuf
              .append("    private void _cblCancelNested_")
              .append(base)
              .append("() {\n");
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
                  "                throw new CblCallException(\"Cannot CANCEL active nested program '")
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
                    "                throw new CblCallException(\"Recursive CALL to non-RECURSIVE nested program '")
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
          nestedHelpersBuf
              .append("    private void _cblCancelNested_")
              .append(base)
              .append("() {\n");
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
                  "                throw new CblCallException(\"Cannot CANCEL active nested program '")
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

        Emitter childEmitter = new Emitter(child, packageName, imports);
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

    private void emitRequireLinkageHelper() {
      StringBuilder prev = currentBuf;
      currentBuf = methodsBuf;
      methodsBuf.append('\n');
      line(1, "private byte[] requireLinkage(byte[] buf, String paramName) {");
      line(2, "if (buf == null) {");
      line(
          3,
          "throw new CblLinkageException(\"Attempted to access OMITTED LINKAGE parameter '\" +"
              + " paramName + \"'\");");
      line(2, "}");
      line(2, "return buf;");
      line(1, "}");
      currentBuf = prev;
    }

    private void emitRequireLinkageObjHelper() {
      StringBuilder prev = currentBuf;
      currentBuf = methodsBuf;
      methodsBuf.append('\n');
      line(
          1,
          "private <T> CblObjectRef<T> requireLinkageObj(CblObjectRef<T> ref, String paramName)"
              + " {");
      line(2, "if (ref == null) {");
      line(
          3,
          "throw new CblLinkageException(\"Attempted to access OMITTED LINKAGE parameter '\" +"
              + " paramName + \"'\");");
      line(2, "}");
      line(2, "return ref;");
      line(1, "}");
      currentBuf = prev;
    }

    private void emitCloseAllMethod() {
      StringBuilder prev = currentBuf;
      currentBuf = methodsBuf;
      methodsBuf.append('\n');
      line(1, "private void _cblCloseAll() {");
      for (ResolvedFile file : files.files()) {
        line(2, file.javaFieldName() + ".closeQuietly();");
      }
      Set<String> usedCacheBases = new HashSet<>();
      for (AnalyzedProgram child : program.nestedPrograms()) {
        String base = NamingUtil.resolveUniqueFieldName(child.ast().programId(), usedCacheBases);
        usedCacheBases.add(base);
        if (!child.ast().attributes().initial()
            && (!child.files().isEmpty() || !child.nestedPrograms().isEmpty())) {
          line(2, child.javaClassName() + " _nc_" + base + ";");
          line(2, "synchronized (_cblNestedLock_" + base + ") {");
          line(3, "_nc_" + base + " = _cblNestedInst_" + base + ";");
          line(2, "}");
          line(2, "if (_nc_" + base + " != null) {");
          line(3, "_nc_" + base + "._cblCloseAll();");
          line(2, "}");
        }
      }
      line(1, "}");
      currentBuf = prev;
    }

    private void emitRunTryWrapper(
        boolean catchStop,
        boolean catchControlFlowSignal,
        boolean hasFiles,
        boolean hasCalls,
        IntConsumer emitBody) {
      boolean catchAny = catchStop || catchControlFlowSignal;
      String catchType = null;
      if (catchControlFlowSignal) {
        useImport(IMPORT_CBL_CONTROL_FLOW_SIGNAL);
        catchType = "CblControlFlowSignal";
      } else if (catchStop) {
        useImport(IMPORT_CBL_STOP_RUN);
        catchType = "CblStopRun";
      }
      boolean wrapTry = catchAny || hasFiles || hasCalls;
      int baseIndent = wrapTry ? 3 : 2;
      if (wrapTry) {
        line(2, "try {");
      }
      emitBody.accept(baseIndent);
      if (catchAny) {
        line(2, "} catch (" + catchType + " _stop) {");
        line(3, "if (_cblCtx.programRegistry().isSubprogramInvocation(this)) {");
        line(4, "throw _stop;");
        line(3, "}");
        line(3, "return;");
      }
      if (hasFiles || hasCalls) {
        line(2, "} finally {");
        line(3, "if (!_cblCtx.programRegistry().isSubprogramInvocation(this)) {");
        if (hasCalls) {
          line(4, "_cblCtx.programRegistry().closeAll();");
        }
        if (hasFiles) {
          line(4, "_cblCloseAll();");
        }
        line(3, "}");
        line(2, "}");
      } else if (catchAny) {
        line(2, "}");
      }
    }

    private void emitStructuredProcedures(boolean hasFiles, boolean hasInvokes) {
      // Emit all procedure unit methods first so we know whether CblStopRun / CblExitSection
      // are actually reachable before emitting run().
      currentBuf = methodsBuf;
      for (ProcedureTable.ProcedureUnit unit : procedures.units()) {
        methodsBuf.append('\n');
        line(1, "private void " + unit.javaMethodName() + "() {");
        currentSectionIndex = unit.sectionIndex();
        emitStatements(unit.statements(), 2);
        line(1, "}");
      }
      currentSectionIndex = -1;
      currentBuf = bodyBuf;

      emitRunTryWrapper(
          emittedStopRun,
          hasInvokes,
          hasFiles,
          false,
          indent -> emitStructuredCallRange(0, procedures.units().size() - 1, indent));
    }

    void emitStructuredCallRange(int startPc, int endPc, int indent) {
      List<ProcedureTable.ProcedureUnit> units = procedures.units();
      boolean wrapSections =
          procedures.hasExitSection() && (currentBuf != bodyBuf || emittedExitSection);
      int pc = startPc;
      while (pc <= endPc) {
        ProcedureTable.ProcedureUnit unit = units.get(pc);
        int secIdx = unit.sectionIndex();
        ProcedureTable.ResolvedSection sec =
            (wrapSections && secIdx >= 0) ? procedures.sections().get(secIdx) : null;
        if (sec != null
            && (secIdx != currentSectionIndex
                || sec.endPc() < endPc
                || (startPc <= sec.startPc() && endPc >= sec.endPc()))) {
          useImport(IMPORT_CBL_EXIT_SECTION);
          line(indent, "try {");
          while (pc <= endPc && units.get(pc).sectionIndex() == secIdx) {
            line(indent + 1, units.get(pc).javaMethodName() + "();");
            pc++;
          }
          line(indent, "} catch (CblExitSection _ex) {");
          line(
              indent + 1, "if (_ex.sectionIndex() >= 0 && _ex.sectionIndex() != " + secIdx + ") {");
          line(indent + 2, "throw _ex;");
          line(indent + 1, "}");
          line(indent, "}");
        } else {
          line(indent, unit.javaMethodName() + "();");
          pc++;
        }
      }
    }

    private void emitDispatcherProcedures(boolean hasFiles, boolean hasInvokes) {
      List<ProcedureTable.ProcedureUnit> units = procedures.units();
      currentBuf = methodsBuf;
      for (ProcedureTable.ProcedureUnit unit : units) {
        methodsBuf.append('\n');
        line(1, "private int " + unit.javaMethodName() + "() {");
        currentSectionIndex = unit.sectionIndex();
        boolean terminated = emitStatements(unit.statements(), 2);
        if (!terminated) {
          line(2, "return _NEXT;");
        }
        line(1, "}");
      }
      currentSectionIndex = -1;

      methodsBuf.append('\n');
      line(1, "private int _cblExec(int startPc, int endPc) {");
      line(2, "int pc = startPc;");
      line(2, "while (pc >= 0 && pc < " + units.size() + ") {");
      line(3, "int cur = pc;");
      line(3, "int res = switch (pc) {");
      for (ProcedureTable.ProcedureUnit unit : units) {
        line(4, "case " + unit.pc() + " -> " + unit.javaMethodName() + "();");
      }
      line(4, "default -> _NEXT;");
      line(3, "};");
      line(3, "if (res == _STOP) {");
      line(4, "return _STOP;");
      line(3, "}");
      if (procedures.hasExitSection()) {
        line(3, "if (res == _EXIT_SEC || res <= -10) {");
        line(4, "int secIdx = res == _EXIT_SEC ? _cblSecIdx(cur) : (-res - 10);");
        line(4, "int secStart = _cblSecStart(secIdx);");
        line(4, "int secEnd = _cblSecEnd(secIdx);");
        line(4, "if (secStart < 0 || secEnd < 0) {");
        line(5, "return _NEXT;");
        line(4, "}");
        // A range starting partway through a section can still resume in the next one.
        line(4, "if (secEnd >= startPc && secEnd < endPc) {");
        line(5, "pc = secEnd + 1;");
        line(5, "continue;");
        line(4, "}");
        line(4, "if (secStart < startPc || secEnd > endPc) {");
        line(5, "return -(secIdx + 10);");
        line(4, "}");
        line(4, "return _NEXT;");
        line(3, "} else if (res == _NEXT) {");
      } else {
        line(3, "if (res == _NEXT) {");
      }
      line(4, "if (cur == endPc) {");
      line(5, "return _NEXT;");
      line(4, "}");
      line(4, "pc = cur + 1;");
      line(3, "} else {");
      line(4, "pc = res;");
      line(3, "}");
      line(2, "}");
      line(2, "return _NEXT;");
      line(1, "}");

      if (procedures.hasExitSection()) {
        methodsBuf.append('\n');
        line(1, "private static int _cblSecIdx(int pc) {");
        line(2, "return switch (pc) {");
        for (ProcedureTable.ResolvedSection sec : procedures.sections()) {
          StringBuilder cases = new StringBuilder();
          for (int p = sec.startPc(); p <= sec.endPc(); p++) {
            if (!cases.isEmpty()) {
              cases.append(", ");
            }
            cases.append(p);
          }
          line(3, "case " + cases + " -> " + sec.sectionIndex() + ";");
        }
        line(3, "default -> -1;");
        line(2, "};");
        line(1, "}");

        methodsBuf.append('\n');
        line(1, "private static int _cblSecStart(int secIdx) {");
        line(2, "return switch (secIdx) {");
        for (ProcedureTable.ResolvedSection sec : procedures.sections()) {
          line(3, "case " + sec.sectionIndex() + " -> " + sec.startPc() + ";");
        }
        line(3, "default -> -1;");
        line(2, "};");
        line(1, "}");

        methodsBuf.append('\n');
        line(1, "private static int _cblSecEnd(int secIdx) {");
        line(2, "return switch (secIdx) {");
        for (ProcedureTable.ResolvedSection sec : procedures.sections()) {
          line(3, "case " + sec.sectionIndex() + " -> " + sec.endPc() + ";");
        }
        line(3, "default -> -1;");
        line(2, "};");
        line(1, "}");
      }

      currentBuf = bodyBuf;
      if (!units.isEmpty()) {
        emitRunTryWrapper(
            false,
            hasInvokes,
            hasFiles,
            false,
            indent -> line(indent, "_cblExec(0, " + (units.size() - 1) + ");"));
      }
    }

    void useImport(String fqn) {
      imports.add(fqn);
    }

    String nextTemp() {
      // NamingUtil field names start with [a-z] or _[0-9], so _tmpN is disjoint from every COBOL
      // field.
      return "_tmp" + (tempCounter++);
    }

    String nextPerfLabel(String prefix) {
      return prefix + (perfLabelCounter++);
    }

    void line(int indent, String text) {
      currentBuf.append("    ".repeat(indent)).append(text).append('\n');
    }

    StringBuilder activeInitBuf = initBuffersBuf;

    void initLine(int indent, String text) {
      activeInitBuf.append("    ".repeat(indent)).append(text).append('\n');
    }

    String javaTypeName(JavaTypeKind kind) {
      return switch (kind) {
        case STRING -> "String";
        case INT -> "int";
        case LONG -> "long";
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          yield "BigDecimal";
        }
        case FLOAT -> "float";
        case DOUBLE -> "double";
        case OBJECT_REF -> "Object";
      };
    }

    ResolvedRef resolveRef(IdentifierRef ref) {
      ResolvedRef found = program.resolve(ref);
      if (found == null) {
        throw new IllegalArgumentException("Unresolved identifier: " + ref.name());
      }
      return found;
    }

    ResolvedDataItem resolve(IdentifierRef ref) {
      ResolvedRef found = resolveRef(ref);
      if (found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
        return item;
      }
      throw new IllegalArgumentException("Expected data item: " + ref.name());
    }

    ResolvedDataItem resolveNumeric(IdentifierRef ref) {
      ResolvedDataItem item = resolve(ref);
      if (!item.isNumeric()) {
        throw new IllegalArgumentException("Expected numeric data item: " + ref.name());
      }
      return item;
    }

    ResolvedDataItem resolveNumericOrEdited(IdentifierRef ref) {
      ResolvedDataItem item = resolve(ref);
      if (!item.isNumeric() && !item.isNumericEdited()) {
        throw new IllegalArgumentException(
            "Expected numeric or numeric-edited data item: " + ref.name());
      }
      return item;
    }

    record ResolvedTarget(IdentifierRef ref, ResolvedDataItem item, boolean rounded) {}

    List<ResolvedTarget> resolveArithmeticTargets(List<ArithmeticTarget> targets) {
      List<ResolvedTarget> result = new ArrayList<>(targets.size());
      for (ArithmeticTarget target : targets) {
        result.add(
            new ResolvedTarget(
                target.target(), resolveNumericOrEdited(target.target()), target.rounded()));
      }
      return result;
    }

    List<ResolvedTarget> resolveOperandTargets(List<Operand> operands, List<Boolean> roundedFlags) {
      List<ResolvedTarget> result = new ArrayList<>(operands.size());
      for (int i = 0; i < operands.size(); i++) {
        Operand op = operands.get(i);
        if (!(op instanceof IdentifierRef ref)) {
          throw new IllegalArgumentException("Expected mutable numeric identifier target");
        }
        boolean rounded = i < roundedFlags.size() && roundedFlags.get(i);
        result.add(new ResolvedTarget(ref, resolveNumeric(ref), rounded));
      }
      return result;
    }

    static String addOffset(String baseExpr, int delta) {
      if (delta == 0) {
        return baseExpr;
      }
      if (baseExpr.equals("0")) {
        return String.valueOf(delta);
      }
      return baseExpr + " + " + delta;
    }

    static String addOffsetExpr(String baseExpr, String deltaExpr) {
      if (baseExpr.equals("0")) {
        return deltaExpr;
      }
      return baseExpr + " + " + deltaExpr;
    }

    String emitOffsetExpr(ResolvedDataItem item, List<Expr> subscripts) {
      if (!item.isBufferBacked()) {
        return "0";
      }
      OffsetExpr offsetExpr = item.offsetExpr();
      if (offsetExpr instanceof OffsetExpr.Constant) {
        String expr =
            item.isLinkage()
                ? addOffset(rawBufRef(item) + "Off", item.byteOffset())
                : String.valueOf(item.byteOffset());
        List<OccursDimension> dims = item.dimensions();
        for (int i = 0; i < dims.size(); i++) {
          OccursDimension dim = dims.get(i);
          useImport(IMPORT_CBL_DATA);
          String subLong = emitSubscriptLongExpr(subscripts.get(i));
          String maxExpr = emitOccursLimitExpr(dim);
          String idxExpr = "CblData.idxCheck(" + subLong + ", " + maxExpr + ")";
          String strideExpr = emitElementStrideExpr(dim);
          String term = strideExpr.equals("1") ? idxExpr : "(" + idxExpr + " * " + strideExpr + ")";
          expr = addOffsetExpr(expr, term);
        }
        return expr;
      }
      String expr = item.isLinkage() ? rawBufRef(item) + "Off" : "0";
      int dimIdx = 0;
      for (OffsetExpr.Step step : ((OffsetExpr.Dynamic) offsetExpr).steps()) {
        if (!(step.relativeOffset() instanceof LengthExpr.Constant c && c.bytes() == 0)) {
          expr = addOffsetExpr(expr, emitLengthExpr(step.relativeOffset()));
        }
        if (step.dimension() != null) {
          OccursDimension dim = step.dimension();
          useImport(IMPORT_CBL_DATA);
          String subLong = emitSubscriptLongExpr(subscripts.get(dimIdx++));
          String maxExpr = emitOccursLimitExpr(dim);
          String idxExpr = "CblData.idxCheck(" + subLong + ", " + maxExpr + ")";
          String strideExpr = emitElementStrideExpr(dim);
          String term = strideExpr.equals("1") ? idxExpr : "(" + idxExpr + " * " + strideExpr + ")";
          expr = addOffsetExpr(expr, term);
        }
      }
      return expr;
    }

    String emitOffsetExprForZeroBased(ResolvedDataItem item, List<String> zeroBasedExprs) {
      OffsetExpr offsetExpr = item.offsetExpr();
      if (offsetExpr instanceof OffsetExpr.Constant) {
        String expr =
            item.isLinkage()
                ? addOffset(rawBufRef(item) + "Off", item.byteOffset())
                : String.valueOf(item.byteOffset());
        List<OccursDimension> dims = item.dimensions();
        for (int i = 0; i < dims.size(); i++) {
          OccursDimension dim = dims.get(i);
          String zeroBased = zeroBasedExprs.get(i);
          String strideExpr = emitElementStrideExpr(dim);
          String term =
              strideExpr.equals("1") ? zeroBased : "(" + zeroBased + " * " + strideExpr + ")";
          expr = addOffsetExpr(expr, term);
        }
        return expr;
      }
      String expr = item.isLinkage() ? rawBufRef(item) + "Off" : "0";
      int dimIdx = 0;
      for (OffsetExpr.Step step : ((OffsetExpr.Dynamic) offsetExpr).steps()) {
        if (!(step.relativeOffset() instanceof LengthExpr.Constant c && c.bytes() == 0)) {
          expr = addOffsetExpr(expr, emitLengthExpr(step.relativeOffset()));
        }
        if (step.dimension() != null) {
          OccursDimension dim = step.dimension();
          String zeroBased = zeroBasedExprs.get(dimIdx++);
          String strideExpr = emitElementStrideExpr(dim);
          String term =
              strideExpr.equals("1") ? zeroBased : "(" + zeroBased + " * " + strideExpr + ")";
          expr = addOffsetExpr(expr, term);
        }
      }
      return expr;
    }

    String emitPathOffsetExpr(ResolvedDataItem ancestor, ResolvedDataItem target) {
      OffsetExpr offsetExpr = OffsetExpr.relative(ancestor, target);
      if (offsetExpr instanceof OffsetExpr.Constant(int off)) {
        return String.valueOf(off);
      }
      String expr = "0";
      for (OffsetExpr.Step step : ((OffsetExpr.Dynamic) offsetExpr).steps()) {
        if (!(step.relativeOffset() instanceof LengthExpr.Constant c && c.bytes() == 0)) {
          expr = addOffsetExpr(expr, emitLengthExpr(step.relativeOffset()));
        }
      }
      return expr;
    }

    private static int minPossibleLength(LengthExpr expr) {
      return switch (expr) {
        case LengthExpr.Constant(int bytes) -> bytes;
        case LengthExpr.Add(LengthExpr l, LengthExpr r) ->
            minPossibleLength(l) + minPossibleLength(r);
        case LengthExpr.Max(LengthExpr l, LengthExpr r) ->
            Math.max(minPossibleLength(l), minPossibleLength(r));
        case LengthExpr.Occurs(OccursDimension dim, LengthExpr elem) ->
            // Match emitOccursLimitExpr's 0L lower-bound clamp per Decision #10.
            dim.isVariable() ? 0 : dim.minTimes() * minPossibleLength(elem);
      };
    }

    String emitElementStrideExpr(OccursDimension dim) {
      return emitElementStrideExpr(dim, null, null);
    }

    String emitElementStrideExpr(
        OccursDimension dim,
        Map<OccursDimension, String> odoLimitVars,
        ResolvedDataItem rootTarget) {
      if (!dim.hasVariableElementLength()) {
        return String.valueOf(dim.elementStride());
      }
      return emitLengthExpr(dim.elementLengthExpr(), odoLimitVars, rootTarget);
    }

    String emitLengthExpr(LengthExpr expr) {
      return emitLengthExpr(expr, null, null);
    }

    String emitLengthExpr(
        LengthExpr expr, Map<OccursDimension, String> odoLimitVars, ResolvedDataItem rootTarget) {
      return switch (expr) {
        case LengthExpr.Constant(int bytes) -> String.valueOf(bytes);
        case LengthExpr.Add(LengthExpr left, LengthExpr right) ->
            "("
                + emitLengthExpr(left, odoLimitVars, rootTarget)
                + " + "
                + emitLengthExpr(right, odoLimitVars, rootTarget)
                + ")";
        case LengthExpr.Max(LengthExpr left, LengthExpr right) ->
            "Math.max("
                + emitLengthExpr(left, odoLimitVars, rootTarget)
                + ", "
                + emitLengthExpr(right, odoLimitVars, rootTarget)
                + ")";
        case LengthExpr.Occurs(OccursDimension dim, LengthExpr elemLen) -> {
          String countExpr;
          if (odoLimitVars != null && odoLimitVars.containsKey(dim)) {
            countExpr = odoLimitVars.get(dim);
          } else if (!dim.isVariable()) {
            countExpr = String.valueOf(dim.maxTimes());
          } else if (rootTarget != null
              && dim.dependingOnItem() != null
              && isAncestorOrSelf(rootTarget, dim.dependingOnItem())) {
            countExpr = String.valueOf(dim.maxTimes());
          } else {
            countExpr = emitOccursLimitExpr(dim);
          }
          String elemExpr = emitLengthExpr(elemLen, odoLimitVars, rootTarget);
          if (elemExpr.equals("1")) {
            yield countExpr;
          }
          if (elemExpr.equals("0")) {
            yield "0";
          }
          yield "(" + countExpr + " * " + elemExpr + ")";
        }
      };
    }

    String emitOccursLimitExpr(OccursDimension dim) {
      if (dim.isVariable() && dim.dependingOnItem() != null) {
        String odoLong =
            emitReadAsLong(dim.dependingOnItem(), emitOffsetExpr(dim.dependingOnItem(), List.of()));
        // Keep 0L lower-bound clamp per Decision #10 for Phase 3 Simple ODO compatibility.
        return "(int) Math.min(Math.max(" + odoLong + ", 0L), " + dim.maxTimes() + "L)";
      }
      return String.valueOf(dim.maxTimes());
    }

    String emitSubscriptLongExpr(Expr expr) {
      String exact = controlFlowExprEmitter.tryEmitExactLong(expr);
      if (exact != null) {
        return exact;
      }
      if (controlFlowExprEmitter.exprContainsFloatingPoint(expr)) {
        return "((long) (" + controlFlowExprEmitter.emitDoubleExpr(expr) + "))";
      }
      useImport(IMPORT_CBL_DATA);
      return "CblData.clampToLong(" + controlFlowExprEmitter.emitBigDecimalExpr(expr) + ")";
    }

    String emitReadAsLong(ResolvedDataItem item, String offExpr) {
      String read = emitReadAtOffset(item, offExpr);
      return switch (item.javaType()) {
        case LONG -> read;
        case INT -> "((long) " + read + ")";
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_DATA);
          yield "CblData.clampToLong(" + read + ")";
        }
        case FLOAT, DOUBLE -> "((long) " + read + ")";
        case STRING, OBJECT_REF ->
            throw new IllegalArgumentException("Expected numeric item: " + item.cobolName());
      };
    }

    static boolean isAncestorOrSelf(ResolvedDataItem ancestor, ResolvedDataItem node) {
      ResolvedDataItem curr = node;
      while (curr != null) {
        if (curr == ancestor) {
          return true;
        }
        curr = curr.parent();
      }
      return false;
    }

    static boolean containsOdo(ResolvedDataItem node) {
      if (node.ast().occurs() != null && node.ast().occurs().isVariable()) {
        return true;
      }
      for (ResolvedDataItem child : node.children()) {
        if (!child.isRedefines() && containsOdo(child)) {
          return true;
        }
      }
      return false;
    }

    static boolean containsOwnOdoObject(ResolvedDataItem rootGroup, ResolvedDataItem node) {
      if (node.ast().occurs() != null && node.ast().occurs().isVariable()) {
        OccursDimension dim = node.dimensions().getLast();
        if (dim.dependingOnItem() != null && isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
          return true;
        }
      }
      for (ResolvedDataItem child : node.children()) {
        if (!child.isRedefines() && containsOwnOdoObject(rootGroup, child)) {
          return true;
        }
      }
      return false;
    }

    boolean isDynamicOdoGroup(ResolvedDataItem item) {
      return item.isGroup() && item.isBufferBacked() && containsOdo(item);
    }

    String emitGroupEffectiveByteLengthExpr(ResolvedDataItem group, boolean receiving) {
      if (!group.isGroup() || !group.isBufferBacked()) {
        return String.valueOf(group.storageByteLength());
      }
      if (receiving && containsOwnOdoObject(group, group)) {
        return String.valueOf(group.byteLength());
      }
      return emitLengthExpr(group.elementLengthExpr());
    }

    String emitRead(IdentifierRef ref) {
      return emitRead(ref, false);
    }

    String emitRead(IdentifierRef ref, boolean receiving) {
      ResolvedDataItem item = resolve(ref);
      if (ref.hasRefMod()) {
        useImport(IMPORT_CBL_STRING_OPS);
        String startExpr = emitSubscriptLongExpr(ref.refMod().start());
        String lenArg =
            ref.refMod().length() != null
                ? ", " + emitSubscriptLongExpr(ref.refMod().length())
                : "";
        if (!item.isBufferBacked()) {
          return "CblStringOps.refModGet(" + plainFieldExpr(item) + ", " + startExpr + lenArg + ")";
        }
        return "CblStringOps.refModGet("
            + bufExpr(item)
            + ", "
            + emitOffsetExpr(item, ref.subscripts())
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, receiving)
            + ", "
            + startExpr
            + lenArg
            + ", "
            + encodingExpr()
            + ")";
      }
      String offExpr = emitOffsetExpr(item, ref.subscripts());
      if (receiving && item.isGroup() && item.isBufferBacked()) {
        return emitBufferAlphaReadExpr(
            bufExpr(item), offExpr, emitGroupEffectiveByteLengthExpr(item, true));
      }
      return emitReadAtOffset(item, offExpr);
    }

    String emitReadAtOffset(ResolvedDataItem item, String offExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "((long) _cblCtx.returnCode())";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return "_cblExceptionObject";
      }
      if (!item.isBufferBacked()) {
        return plainFieldExpr(item);
      }
      return emitBufferReadExpr(item, bufExpr(item), offExpr);
    }

    String emitBufferAlphaReadExpr(String buf, String offExpr, String widthExpr) {
      useImport(IMPORT_CBL_CODEC);
      return "CblCodec.getAlpha("
          + buf
          + ", "
          + offExpr
          + ", "
          + widthExpr
          + ", "
          + encodingExpr()
          + ")";
    }

    String emitBufferReadExpr(ResolvedDataItem item, String buf, String offExpr) {
      if (item.isGroup() || item.isString()) {
        return emitBufferAlphaReadExpr(buf, offExpr, emitGroupEffectiveByteLengthExpr(item, false));
      }
      int pScale = item.scalingPositions();
      int storageDigits = item.storageDigits();
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            String raw =
                "CblCodec.getZonedLong("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + storageDigits
                    + ", "
                    + item.signMode()
                    + ", "
                    + encodingExpr()
                    + ")";
            yield pScale > 0 ? "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)" : raw;
          }
          if (pScale != 0) {
            String raw =
                "CblCodec.getZonedDec("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + storageDigits
                    + ", 0, "
                    + item.signMode()
                    + ", "
                    + encodingExpr()
                    + ")";
            yield fromUnscaledStorageDecExpr(item, raw);
          }
          yield "CblCodec.getZonedDec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.integerDigits()
              + ", "
              + item.fractionalDigits()
              + ", "
              + item.signMode()
              + ", "
              + encodingExpr()
              + ")";
        }
        case COMP_3, PACKED_DECIMAL -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            String raw =
                "CblCodec.getComp3Long("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + storageDigits
                    + ", "
                    + item.signed()
                    + ")";
            yield pScale > 0 ? "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)" : raw;
          }
          if (pScale != 0) {
            String raw =
                "CblCodec.getComp3Dec("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + storageDigits
                    + ", 0, "
                    + item.signed()
                    + ")";
            yield fromUnscaledStorageDecExpr(item, raw);
          }
          yield "CblCodec.getComp3Dec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.integerDigits()
              + ", "
              + item.fractionalDigits()
              + ", "
              + item.signed()
              + ")";
        }
        case COMP, COMP_4, COMP_5, BINARY -> {
          useImport(IMPORT_CBL_CODEC);
          String binCall =
              "CblCodec.getBinLong("
                  + buf
                  + ", "
                  + offExpr
                  + ", "
                  + item.storageByteLength()
                  + ", "
                  + item.signed()
                  + ")";
          if (item.javaType() == JavaTypeKind.LONG) {
            yield pScale > 0
                ? "(" + binCall + " * " + CodegenHelpers.pow10Long(pScale) + "L)"
                : binCall;
          }
          useImport(IMPORT_BIG_DECIMAL);
          if (pScale != 0) {
            yield fromUnscaledStorageDecExpr(item, "BigDecimal.valueOf(" + binCall + ")");
          }
          yield "BigDecimal.valueOf(" + binCall + ", " + item.fractionalDigits() + ")";
        }
        case COMP_1 -> {
          useImport(IMPORT_CBL_CODEC);
          yield "CblCodec.getComp1(" + buf + ", " + offExpr + ")";
        }
        case COMP_2 -> {
          useImport(IMPORT_CBL_CODEC);
          yield "CblCodec.getComp2(" + buf + ", " + offExpr + ")";
        }
        case INDEX -> {
          useImport(IMPORT_CBL_CODEC);
          yield "((int) CblCodec.getBinLong(" + buf + ", " + offExpr + ", 4, true))";
        }
        case OBJECT_REFERENCE ->
            throw new IllegalStateException("OBJECT REFERENCE item cannot be buffer-backed");
      };
    }

    // Canonical PIC P scaling helpers shared by buffer codecs and PLAIN raw-alpha byte emission.
    String toUnscaledStorageDecExpr(ResolvedDataItem item, String valDecExpr) {
      int pScale = item.scalingPositions();
      if (pScale > 0) {
        return "(" + valDecExpr + ").movePointLeft(" + pScale + ")";
      }
      if (pScale < 0) {
        return "(" + valDecExpr + ").movePointRight(" + (item.storageDigits() - pScale) + ")";
      }
      return valDecExpr;
    }

    String fromUnscaledStorageDecExpr(ResolvedDataItem item, String rawDecExpr) {
      int pScale = item.scalingPositions();
      if (pScale > 0) {
        useImport(IMPORT_ROUNDING_MODE);
        return rawDecExpr + ".movePointRight(" + pScale + ").setScale(0, RoundingMode.UNNECESSARY)";
      }
      if (pScale < 0) {
        return rawDecExpr + ".movePointLeft(" + (item.storageDigits() - pScale) + ")";
      }
      return rawDecExpr;
    }

    String emitWriteStmt(IdentifierRef ref, String valExpr) {
      ResolvedDataItem item = resolve(ref);
      if (ref.hasRefMod()) {
        useImport(IMPORT_CBL_STRING_OPS);
        String startExpr = emitSubscriptLongExpr(ref.refMod().start());
        String lenArg =
            ref.refMod().length() != null
                ? ", " + emitSubscriptLongExpr(ref.refMod().length())
                : "";
        if (!item.isBufferBacked()) {
          String field = plainFieldExpr(item);
          return field
              + " = CblStringOps.refModSet("
              + field
              + ", "
              + startExpr
              + lenArg
              + ", "
              + valExpr
              + ");";
        }
        return "CblStringOps.refModSet("
            + bufExpr(item)
            + ", "
            + emitOffsetExpr(item, ref.subscripts())
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, true)
            + ", "
            + startExpr
            + lenArg
            + ", "
            + valExpr
            + ", "
            + encodingExpr()
            + ");";
      }
      return emitWriteStmtAtOffset(item, emitOffsetExpr(item, ref.subscripts()), valExpr);
    }

    String emitBufferAlphaWriteStmt(String buf, String offExpr, String widthExpr, String valExpr) {
      useImport(IMPORT_CBL_CODEC);
      return "CblCodec.putAlpha("
          + buf
          + ", "
          + offExpr
          + ", "
          + widthExpr
          + ", "
          + valExpr
          + ", "
          + encodingExpr()
          + ");";
    }

    String emitWriteStmtAtOffset(ResolvedDataItem item, String offExpr, String valExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "_cblCtx.setReturnCode((int) (" + valExpr + "));";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return "_cblExceptionObject = " + valExpr + ";";
      }
      if (!item.isBufferBacked()) {
        if (isLinkageRefObject(item)) {
          usesRequireLinkageObj = true;
          return "requireLinkageObj("
              + linkageObjRefExpr(item)
              + ", "
              + CodegenHelpers.escapeJavaString(item.cobolName())
              + ").set("
              + valExpr
              + ");";
        }
        return plainFieldExpr(item) + " = " + valExpr + ";";
      }
      String buf = bufExpr(item);
      if (item.isGroup() || item.isString()) {
        return emitBufferAlphaWriteStmt(
            buf, offExpr, emitGroupEffectiveByteLengthExpr(item, true), valExpr);
      }
      return emitWriteNumericToBufStmt(item, buf, offExpr, valExpr);
    }

    String emitWriteNumericToBufStmt(
        ResolvedDataItem item, String buf, String offExpr, String valExpr) {
      int pScale = item.scalingPositions();
      int storageDigits = item.storageDigits();
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            String unscaled =
                pScale > 0
                    ? "((" + valExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                    : valExpr;
            yield "CblCodec.putZonedLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + storageDigits
                + ", "
                + item.signMode()
                + ", "
                + unscaled
                + ", "
                + encodingExpr()
                + ");";
          }
          if (pScale != 0) {
            String unscaled = toUnscaledStorageDecExpr(item, valExpr);
            yield "CblCodec.putZonedDec("
                + buf
                + ", "
                + offExpr
                + ", "
                + storageDigits
                + ", 0, "
                + item.signMode()
                + ", "
                + unscaled
                + ", "
                + encodingExpr()
                + ");";
          }
          yield "CblCodec.putZonedDec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.integerDigits()
              + ", "
              + item.fractionalDigits()
              + ", "
              + item.signMode()
              + ", "
              + valExpr
              + ", "
              + encodingExpr()
              + ");";
        }
        case COMP_3, PACKED_DECIMAL -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            String unscaled =
                pScale > 0
                    ? "((" + valExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                    : valExpr;
            yield "CblCodec.putComp3Long("
                + buf
                + ", "
                + offExpr
                + ", "
                + storageDigits
                + ", "
                + item.signed()
                + ", "
                + unscaled
                + ");";
          }
          if (pScale != 0) {
            String unscaled = toUnscaledStorageDecExpr(item, valExpr);
            yield "CblCodec.putComp3Dec("
                + buf
                + ", "
                + offExpr
                + ", "
                + storageDigits
                + ", 0, "
                + item.signed()
                + ", "
                + unscaled
                + ");";
          }
          yield "CblCodec.putComp3Dec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.integerDigits()
              + ", "
              + item.fractionalDigits()
              + ", "
              + item.signed()
              + ", "
              + valExpr
              + ");";
        }
        case COMP, COMP_4, COMP_5, BINARY -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            String unscaled =
                pScale > 0
                    ? "((" + valExpr + ") / " + CodegenHelpers.pow10Long(pScale) + "L)"
                    : valExpr;
            yield "CblCodec.putBinLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.storageByteLength()
                + ", "
                + unscaled
                + ");";
          }
          if (pScale != 0) {
            String unscaled = toUnscaledStorageDecExpr(item, valExpr);
            yield "CblCodec.putBinDec("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.storageByteLength()
                + ", 0, "
                + unscaled
                + ");";
          }
          yield "CblCodec.putBinDec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.storageByteLength()
              + ", "
              + item.fractionalDigits()
              + ", "
              + valExpr
              + ");";
        }
        case COMP_1 -> {
          useImport(IMPORT_CBL_CODEC);
          yield "CblCodec.putComp1(" + buf + ", " + offExpr + ", " + valExpr + ");";
        }
        case COMP_2 -> {
          useImport(IMPORT_CBL_CODEC);
          yield "CblCodec.putComp2(" + buf + ", " + offExpr + ", " + valExpr + ");";
        }
        case INDEX -> {
          useImport(IMPORT_CBL_CODEC);
          yield "CblCodec.putBinLong(" + buf + ", " + offExpr + ", 4, " + valExpr + ");";
        }
        case OBJECT_REFERENCE ->
            throw new IllegalStateException("OBJECT REFERENCE item cannot be buffer-backed");
      };
    }

    private String resolvePlainType(ResolvedDataItem item) {
      if (item.isObjectRef()) {
        String alias = item.ast().objectClassAlias();
        if (alias != null) {
          ResolvedClass rc = program.resolvedClasses().get(NamingUtil.canonicalCobolKey(alias));
          if (rc != null && rc.generic()) {
            usesRawTypes = true;
          }
        }
        return item.objectClassTypeName();
      }
      return javaTypeName(item.javaType());
    }

    private boolean isPlainRawHighLow(ResolvedDataItem item) {
      Literal initLit = item.ast().initialValue();
      return item.javaType() == JavaTypeKind.STRING
          && initLit instanceof FigurativeLiteral fig
          && (fig.kind() == FigurativeKind.HIGH_VALUE || fig.kind() == FigurativeKind.LOW_VALUE);
    }

    private String plainRawHighLowExpr(ResolvedDataItem item) {
      FigurativeLiteral fig = (FigurativeLiteral) item.ast().initialValue();
      String byteLit = fig.kind() == FigurativeKind.HIGH_VALUE ? "(byte) 0xFF" : "(byte) 0x00";
      String chExpr = "String.valueOf(this._cblCtx.encoding().decodeByte(" + byteLit + "))";
      return item.length() == 1 ? chExpr : chExpr + ".repeat(" + item.length() + ")";
    }

    private void emitFields() {
      if (program.usesExceptionObject()) {
        fieldsBuf.append("    private java.lang.Throwable _cblExceptionObject = null;\n");
      }
      for (ResolvedDataItem item : symbols.items()) {
        if (item.isBufferBacked()) {
          continue;
        }
        if (item.isLinkage()) {
          if (!isRecursive) {
            String type = resolvePlainType(item);
            if (isLinkageRefObject(item)) {
              useImport(IMPORT_CBL_OBJECT_REF);
              fieldsBuf
                  .append("    private CblObjectRef<")
                  .append(type)
                  .append("> ")
                  .append(item.javaFieldName())
                  .append("Ref;\n");
            } else {
              fieldsBuf
                  .append("    private ")
                  .append(type)
                  .append(' ')
                  .append(item.javaFieldName())
                  .append(";\n");
            }
          }
          continue;
        }
        if (isRecursive && item.isLocalStorage()) {
          continue;
        }
        String type = resolvePlainType(item);
        boolean rawHighLow = isPlainRawHighLow(item);
        String init = rawHighLow ? "\"\"" : emitInitialValue(item);
        fieldsBuf
            .append("    private ")
            .append(type)
            .append(' ')
            .append(item.javaFieldName())
            .append(" = ")
            .append(init)
            .append(";\n");
        if (rawHighLow && !item.isLocalStorage()) {
          String expr = plainRawHighLowExpr(item);
          plainRawByteInitStmts.add("this." + item.javaFieldName() + " = " + expr + ";");
        }
      }
      for (RecordBuffer buf : wsAndFdBuffers) {
        fieldsBuf
            .append("    private final byte[] ")
            .append(buf.javaFieldName())
            .append(" = new byte[")
            .append(buf.byteLength())
            .append("];\n");
      }
      if (!isRecursive) {
        for (RecordBuffer buf : localStorageBuffers) {
          fieldsBuf
              .append("    private final byte[] ")
              .append(buf.javaFieldName())
              .append(" = new byte[")
              .append(buf.byteLength())
              .append("];\n");
        }
        for (RecordBuffer buf : linkageBuffers) {
          fieldsBuf.append("    private byte[] ").append(buf.javaFieldName()).append(";\n");
          fieldsBuf.append("    private int ").append(buf.javaFieldName()).append("Off;\n");
          fieldsBuf.append("    private int ").append(buf.javaFieldName()).append("Len;\n");
        }
      }
      for (ResolvedIndexName idx : symbols.indexNames()) {
        if (isRecursive && localStorageIndexNames.contains(idx)) {
          continue;
        }
        fieldsBuf.append("    private int ").append(idx.javaFieldName()).append(" = 1;\n");
      }
      if (!files.isEmpty()) {
        useImport(IMPORT_CBL_FILE);
        for (ResolvedFile file : files.files()) {
          fieldsBuf.append("    private final CblFile ").append(file.javaFieldName()).append(";\n");
        }
      }
    }

    private void emitRecursiveFrameClass(StringBuilder out) {
      out.append("    private static final class _Frame {\n");
      for (ResolvedDataItem item : localStoragePlainItems) {
        String type = resolvePlainType(item);
        String init = isPlainRawHighLow(item) ? "\"\"" : emitInitialValue(item);
        out.append("        ")
            .append(type)
            .append(' ')
            .append(item.javaFieldName())
            .append(" = ")
            .append(init)
            .append(";\n");
      }
      for (RecordBuffer buf : localStorageBuffers) {
        out.append("        final byte[] ")
            .append(buf.javaFieldName())
            .append(" = new byte[")
            .append(buf.byteLength())
            .append("];\n");
      }
      for (ResolvedIndexName idx : localStorageIndexNames) {
        out.append("        int ").append(idx.javaFieldName()).append(" = 1;\n");
      }
      for (RecordBuffer buf : linkageBuffers) {
        out.append("        byte[] ").append(buf.javaFieldName()).append(";\n");
        out.append("        int ").append(buf.javaFieldName()).append("Off;\n");
        out.append("        int ").append(buf.javaFieldName()).append("Len;\n");
      }
      for (ResolvedDataItem item : linkageObjectRefItems) {
        String type = resolvePlainType(item);
        if (isLinkageRefObject(item)) {
          useImport(IMPORT_CBL_OBJECT_REF);
          out.append("        CblObjectRef<")
              .append(type)
              .append("> ")
              .append(item.javaFieldName())
              .append("Ref;\n");
        } else {
          out.append("        ")
              .append(type)
              .append(' ')
              .append(item.javaFieldName())
              .append(";\n");
        }
      }
      out.append("    }\n\n");
    }

    private void emitInitBuffersMethod() {
      useImport(IMPORT_ARRAYS);
      StringBuilder prev = activeInitBuf;
      activeInitBuf = initBuffersBuf;
      try {
        initLine(1, "private void _cblInitBuffers() {");
        for (RecordBuffer buf : wsAndFdBuffers) {
          initLine(2, "Arrays.fill(" + buf.javaFieldName() + ", _cblCtx.encoding().spaceByte());");
        }
        List<ResolvedDataItem> fixedRoots = new ArrayList<>();
        List<ResolvedDataItem> dynamicRoots = new ArrayList<>();
        for (ResolvedDataItem root : symbols.rootItems()) {
          if (!root.isBufferBacked()
              || root.isRedefines()
              || root.isLocalStorage()
              || root.isLinkage()) {
            continue;
          }
          if (hasDynamicLayout(root)) {
            dynamicRoots.add(root);
          } else {
            fixedRoots.add(root);
          }
        }
        for (ResolvedDataItem root : fixedRoots) {
          emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0, false);
        }
        if (!dynamicRoots.isEmpty()) {
          // Ensure buffer-backed ODO objects inside dynamic roots are initialized before any
          // dynamic offset/loop reads them, regardless of declaration order.
          Set<ResolvedDataItem> odoObjs =
              java.util.Collections.newSetFromMap(new IdentityHashMap<>());
          for (ResolvedDataItem root : dynamicRoots) {
            collectOdoObjects(root, odoObjs);
          }
          for (ResolvedDataItem dep : odoObjs) {
            if (dep.isBufferBacked()
                && !dep.isLocalStorage()
                && !dep.isLinkage()
                && dynamicRoots.contains(rootOf(dep))) {
              emitInitBufferNodeBody(dep, String.valueOf(dep.byteOffset()), 2, 0, false);
            }
          }
          for (ResolvedDataItem root : dynamicRoots) {
            emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0, false);
          }
        }
        initLine(1, "}");
      } finally {
        activeInitBuf = prev;
      }
    }

    private void emitInitLocalStorageMethod() {
      if (!localStorageBuffers.isEmpty()) {
        useImport(IMPORT_ARRAYS);
      }
      StringBuilder prev = activeInitBuf;
      activeInitBuf = initLocalStorageBuf;
      try {
        initLine(1, "private void initLocalStorage() {");
        for (ResolvedDataItem item : localStoragePlainItems) {
          String ref = plainFieldExpr(item);
          String init =
              isPlainRawHighLow(item) ? plainRawHighLowExpr(item) : emitInitialValue(item);
          initLine(2, ref + " = " + init + ";");
        }
        for (RecordBuffer buf : localStorageBuffers) {
          String ref = isRecursive ? "_cblFrame.get()." + buf.javaFieldName() : buf.javaFieldName();
          initLine(2, "Arrays.fill(" + ref + ", _cblCtx.encoding().spaceByte());");
        }
        List<ResolvedDataItem> fixedRoots = new ArrayList<>();
        List<ResolvedDataItem> dynamicRoots = new ArrayList<>();
        for (ResolvedDataItem root : symbols.rootItems()) {
          if (!root.isBufferBacked() || root.isRedefines() || !root.isLocalStorage()) {
            continue;
          }
          if (hasDynamicLayout(root)) {
            dynamicRoots.add(root);
          } else {
            fixedRoots.add(root);
          }
        }
        for (ResolvedDataItem root : fixedRoots) {
          emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0, false);
        }
        if (!dynamicRoots.isEmpty()) {
          Set<ResolvedDataItem> odoObjs =
              java.util.Collections.newSetFromMap(new IdentityHashMap<>());
          for (ResolvedDataItem root : dynamicRoots) {
            collectOdoObjects(root, odoObjs);
          }
          for (ResolvedDataItem dep : odoObjs) {
            if (dep.isBufferBacked()
                && dep.isLocalStorage()
                && dynamicRoots.contains(rootOf(dep))) {
              emitInitBufferNodeBody(dep, String.valueOf(dep.byteOffset()), 2, 0, false);
            }
          }
          for (ResolvedDataItem root : dynamicRoots) {
            emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0, false);
          }
        }
        for (ResolvedIndexName idx : localStorageIndexNames) {
          initLine(2, indexFieldExpr(idx) + " = 1;");
        }
        initLine(1, "}");
      } finally {
        activeInitBuf = prev;
      }
    }

    private static ResolvedDataItem rootOf(ResolvedDataItem item) {
      ResolvedDataItem curr = item;
      while (curr.parent() != null) {
        curr = curr.parent();
      }
      return curr;
    }

    private static boolean hasDynamicLayout(ResolvedDataItem item) {
      if (item.isVariablyLocated() || item.hasVariableElementLength()) {
        return true;
      }
      for (ResolvedDataItem child : item.children()) {
        if (!child.isRedefines() && hasDynamicLayout(child)) {
          return true;
        }
      }
      return false;
    }

    private static void collectOdoObjects(ResolvedDataItem item, Set<ResolvedDataItem> out) {
      OccursDimension dim = item.ownDimension();
      if (dim != null && dim.isVariable() && dim.dependingOnItem() != null) {
        out.add(dim.dependingOnItem());
      }
      for (ResolvedDataItem child : item.children()) {
        if (!child.isRedefines()) {
          collectOdoObjects(child, out);
        }
      }
    }

    static boolean hasVariablyLocatedSiblingAfter(ResolvedDataItem item) {
      ResolvedDataItem curr = item;
      while (curr.parent() != null) {
        ResolvedDataItem parent = curr.parent();
        boolean seen = false;
        for (ResolvedDataItem sib : parent.children()) {
          if (sib == curr) {
            seen = true;
            continue;
          }
          if (seen && !sib.isRedefines() && sib.isVariablyLocated()) {
            return true;
          }
        }
        curr = parent;
      }
      return false;
    }

    private void emitSubprogramRunBody(
        boolean hasFiles, boolean hasInvokes, boolean emitInitLocal) {
      StringBuilder prev = currentBuf;
      currentBuf = bodyBuf;
      try {
        if (isRecursive) {
          line(2, "Boolean _prevIsSub = this._cblIsSubprogram.get();");
          line(2, "this._cblIsSubprogram.set(Boolean.FALSE);");
          line(2, "_Frame _prevFrame = this._cblFrame.get();");
          line(2, "this._cblFrame.set(new _Frame());");
        } else {
          line(2, "boolean _prevIsSub = this._cblIsSubprogram;");
          line(2, "this._cblIsSubprogram = false;");
        }
        line(2, "boolean _cblMainReg = _cblCtx.programRegistry().enterMain(this);");
        line(2, "try {");
        if (emitInitLocal) {
          line(3, "initLocalStorage();");
        }
        switch (mode) {
          case FLAT, STRUCTURED -> line(3, "execProgramBody();");
          case DISPATCHER -> line(3, "_cblExec(0, " + (procedures.units().size() - 1) + ");");
        }
        if (hasInvokes) {
          useImport(IMPORT_CBL_CONTROL_FLOW_SIGNAL);
          line(2, "} catch (CblControlFlowSignal _stop) {");
          line(3, "return;");
        } else if (emittedStopRun || emittedExitProgram || program.hasCalls()) {
          useImport(IMPORT_CBL_STOP_RUN);
          line(2, "} catch (CblStopRun _stop) {");
          line(3, "return;");
        }
        line(2, "} finally {");
        if (isRecursive) {
          line(3, "if (_prevFrame == null) {");
          line(4, "this._cblFrame.remove();");
          line(3, "} else {");
          line(4, "this._cblFrame.set(_prevFrame);");
          line(3, "}");
          line(3, "if (_prevIsSub == null) {");
          line(4, "this._cblIsSubprogram.remove();");
          line(3, "} else {");
          line(4, "this._cblIsSubprogram.set(_prevIsSub);");
          line(3, "}");
        } else {
          line(3, "this._cblIsSubprogram = _prevIsSub;");
        }
        line(3, "_cblCtx.programRegistry().exitMain(this, _cblMainReg);");
        if (program.hasCalls()) {
          line(3, "_cblCtx.programRegistry().closeAll();");
        }
        if (hasFiles) {
          line(3, "_cblCloseAll();");
        }
        line(2, "}");
      } finally {
        currentBuf = prev;
      }
    }

    private void emitSubprogramMethods(boolean hasFiles, boolean emitInitLocal) {
      StringBuilder prev = currentBuf;
      currentBuf = methodsBuf;
      try {
        methodsBuf.append('\n');
        line(1, "@Override");
        line(1, "public String programId() {");
        line(
            2,
            "return "
                + CodegenHelpers.escapeJavaString(
                    program.ast().programId().trim().toUpperCase(Locale.ROOT))
                + ";");
        line(1, "}");

        if (isInitial) {
          methodsBuf.append('\n');
          line(1, "@Override");
          line(1, "public boolean isInitial() {");
          line(2, "return true;");
          line(1, "}");
        }
        if (isRecursive) {
          methodsBuf.append('\n');
          line(1, "@Override");
          line(1, "public boolean isRecursive() {");
          line(2, "return true;");
          line(1, "}");
        }
        if (hasFiles) {
          methodsBuf.append('\n');
          line(1, "@Override");
          line(1, "public void closeFiles() {");
          line(2, "_cblCloseAll();");
          line(1, "}");
        }

        List<AnalyzedProgram.ResolvedUsingParam> usingParams = program.resolvedUsingParams();
        ResolvedDataItem retItem = program.resolvedReturningItem();
        int usingCount = usingParams.size();
        methodsBuf.append('\n');
        line(1, "@Override");
        line(1, "public Object invoke(CblArg[] _cblArgs, boolean _cblHasReturning) {");
        line(2, "CblArg[] _args = _cblArgs == null ? new CblArg[0] : _cblArgs;");
        int maxArgs = usingCount + (retItem != null ? 1 : 0);
        if (usingCount == 0 && retItem == null) {
          line(2, "if (_args.length != 0) {");
          line(
              3,
              "throw new CblLinkageException(\"Program '\" + programId() + \"' expects 0 USING"
                  + " arguments, got \" + _args.length);");
          line(2, "}");
        } else {
          line(2, "if (_args.length < " + usingCount + " || _args.length > " + maxArgs + ") {");
          line(
              3,
              "throw new CblLinkageException(\"Program '\" + programId() + \"' expected "
                  + usingCount
                  + " USING argument(s), got \" + _args.length);");
          line(2, "}");
        }

        if (isRecursive) {
          line(2, "Boolean _prevIsSub = this._cblIsSubprogram.get();");
          line(2, "_Frame _prevFrame = this._cblFrame.get();");
          line(2, "_Frame _frame = new _Frame();");
        } else {
          line(2, "boolean _prevIsSub = this._cblIsSubprogram;");
        }
        String targetPrefix = isRecursive ? "_frame." : "this.";
        for (int i = 0; i < usingCount; i++) {
          AnalyzedProgram.ResolvedUsingParam param = usingParams.get(i);
          emitBindUsingParam(param, i, targetPrefix);
        }
        if (retItem != null) {
          emitBindReturningParam(retItem, usingCount, targetPrefix);
        }
        if (isRecursive) {
          line(2, "this._cblFrame.set(_frame);");
          line(2, "this._cblIsSubprogram.set(Boolean.TRUE);");
        } else {
          line(2, "this._cblIsSubprogram = true;");
        }
        line(2, "try {");
        if (emitInitLocal) {
          line(3, "initLocalStorage();");
        }
        switch (mode) {
          case FLAT, STRUCTURED -> line(3, "execProgramBody();");
          case DISPATCHER -> line(3, "_cblExec(0, " + (procedures.units().size() - 1) + ");");
        }
        line(2, "} catch (CblExitProgram _ignored) {");
        line(2, "} finally {");
        if (isRecursive) {
          line(3, "if (_prevFrame == null) {");
          line(4, "this._cblFrame.remove();");
          line(3, "} else {");
          line(4, "this._cblFrame.set(_prevFrame);");
          line(3, "}");
          line(3, "if (_prevIsSub == null) {");
          line(4, "this._cblIsSubprogram.remove();");
          line(3, "} else {");
          line(4, "this._cblIsSubprogram.set(_prevIsSub);");
          line(3, "}");
        } else {
          line(3, "this._cblIsSubprogram = _prevIsSub;");
        }
        if (isInitial && hasFiles) {
          line(3, "_cblCloseAll();");
        }
        line(2, "}");

        if (retItem != null) {
          if (retItem.isObjectRef()) {
            String fName = targetPrefix + retItem.javaFieldName();
            line(2, "return _cblHasReturning ? " + fName + " : null;");
          } else {
            useImport(IMPORT_CBL_SLICE);
            String bufName = targetPrefix + retItem.recordBuffer().javaFieldName();
            line(
                2,
                "return _cblHasReturning ? new CblSlice("
                    + bufName
                    + ", "
                    + bufName
                    + "Off, "
                    + bufName
                    + "Len) : null;");
          }
        } else {
          line(2, "return null;");
        }
        line(1, "}");
      } finally {
        currentBuf = prev;
      }
    }

    private void emitBindUsingParam(
        AnalyzedProgram.ResolvedUsingParam param, int index, String targetPrefix) {
      ResolvedDataItem item = param.item();
      String argVar = "_arg" + index;
      line(2, "CblArg " + argVar + " = _args[" + index + "];");
      String pNameQuoted = CodegenHelpers.escapeJavaString(item.cobolName());
      String pName = pNameQuoted.substring(1, pNameQuoted.length() - 1);
      if (item.isObjectRef()) {
        String type = resolvePlainType(item);
        boolean isObject = "java.lang.Object".equals(type);
        String cast = isObject ? "" : "(" + type + ") ";
        if (param.mode() == UsingParam.ParamMode.REFERENCE) {
          useImport(IMPORT_CBL_OBJECT_REF);
          String field = targetPrefix + item.javaFieldName() + "Ref";
          line(2, "if (" + argVar + ".isOmitted()) {");
          line(3, field + " = null;");
          line(2, "} else if (" + argVar + " instanceof CblArg.ObjectRef _or" + index + ") {");
          if (!isObject) {
            String valVar = "_ov" + index;
            line(3, "Object " + valVar + " = _or" + index + ".ref().get();");
            emitCheckObjectRefType(valVar, type, "BY REFERENCE", pName);
          }
          line(3, field + " = (CblObjectRef<" + type + ">) _or" + index + ".ref();");
          usesRawTypes = true;
          line(2, "} else {");
          line(
              3,
              "throw new CblLinkageException(\"Invalid argument kind for BY REFERENCE OBJECT"
                  + " REFERENCE parameter '"
                  + pName
                  + "'\");");
          line(2, "}");
        } else {
          String field = targetPrefix + item.javaFieldName();
          line(2, "if (" + argVar + ".isOmitted()) {");
          line(
              3,
              "throw new CblLinkageException(\"OMITTED cannot be passed to BY VALUE parameter '"
                  + pName
                  + "'\");");
          line(2, "} else if (" + argVar + " instanceof CblArg.ByObject _bo" + index + ") {");
          if (!isObject) {
            String valVar = "_ov" + index;
            line(3, "Object " + valVar + " = _bo" + index + ".value();");
            emitCheckObjectRefType(valVar, type, "BY VALUE", pName);
            line(3, field + " = " + cast + valVar + ";");
          } else {
            line(3, field + " = _bo" + index + ".value();");
          }
          line(2, "} else if (" + argVar + " instanceof CblArg.ObjectRef _or" + index + ") {");
          if (!isObject) {
            String valVar = "_ov" + index;
            line(3, "Object " + valVar + " = _or" + index + ".ref().get();");
            emitCheckObjectRefType(valVar, type, "BY VALUE", pName);
            line(3, field + " = " + cast + valVar + ";");
          } else {
            line(3, field + " = _or" + index + ".ref().get();");
          }
          line(2, "} else {");
          line(
              3,
              "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                  + pName
                  + "'\");");
          line(2, "}");
        }
        return;
      }

      String bufName = targetPrefix + item.recordBuffer().javaFieldName();
      int minLen = item.byteLength();
      int bufCap = item.recordBuffer().byteLength();
      if (param.mode() == UsingParam.ParamMode.REFERENCE) {
        useImport(IMPORT_CBL_SLICE);
        line(2, "if (" + argVar + ".isOmitted()) {");
        line(3, bufName + " = null;");
        line(3, bufName + "Off = 0;");
        line(3, bufName + "Len = 0;");
        line(2, "} else if (" + argVar + " instanceof CblArg.Reference _r" + index + ") {");
        line(3, "CblSlice _s" + index + " = _r" + index + ".slice();");
        line(3, "_s" + index + ".requireMinLength(" + minLen + ", \"" + pName + "\");");
        line(3, bufName + " = _s" + index + ".buf();");
        line(3, bufName + "Off = _s" + index + ".offset();");
        line(3, bufName + "Len = _s" + index + ".length();");
        line(2, "} else if (" + argVar + " instanceof CblArg.Content _c" + index + ") {");
        line(3, "CblSlice _s" + index + " = _c" + index + ".slice();");
        if (containsOdo(item)) {
          useImport(IMPORT_ARRAYS);
          int contentMinLen = minPossibleLength(item.elementLengthExpr());
          line(3, "_s" + index + ".requireMinLength(" + contentMinLen + ", \"" + pName + "\");");
          line(3, "if (_s" + index + ".length() < " + bufCap + ") {");
          line(4, "byte[] _pad" + index + " = new byte[" + bufCap + "];");
          line(4, "Arrays.fill(_pad" + index + ", _cblCtx.encoding().spaceByte());");
          line(
              4,
              "System.arraycopy(_s"
                  + index
                  + ".buf(), _s"
                  + index
                  + ".offset(), _pad"
                  + index
                  + ", 0, _s"
                  + index
                  + ".length());");
          line(4, bufName + " = _pad" + index + ";");
          line(4, bufName + "Off = 0;");
          line(4, bufName + "Len = " + bufCap + ";");
          line(3, "} else {");
          line(4, bufName + " = _s" + index + ".buf();");
          line(4, bufName + "Off = _s" + index + ".offset();");
          line(4, bufName + "Len = _s" + index + ".length();");
          line(3, "}");
        } else {
          line(3, "_s" + index + ".requireMinLength(" + minLen + ", \"" + pName + "\");");
          line(3, bufName + " = _s" + index + ".buf();");
          line(3, bufName + "Off = _s" + index + ".offset();");
          line(3, bufName + "Len = _s" + index + ".length();");
        }
        if (item.isNumeric()) {
          useImport(IMPORT_ARRAYS);
          String copyVar = "_valBuf" + index;
          line(2, "} else if (" + argVar + " instanceof CblArg.ContentValue _cv" + index + ") {");
          line(3, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
          line(3, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
          emitByValueNumberDispatch(item, copyVar, "_cv" + index + ".value()");
          line(3, bufName + " = " + copyVar + ";");
          line(3, bufName + "Off = 0;");
          line(3, bufName + "Len = " + bufCap + ";");
        }
        line(2, "} else {");
        line(
            3,
            "throw new CblLinkageException(\"Invalid argument kind for BY REFERENCE parameter '"
                + pName
                + "'\");");
        line(2, "}");
      } else {
        // BY VALUE into a buffer-backed LINKAGE item: allocate a fresh local copy.
        useImport(IMPORT_ARRAYS);
        useImport(IMPORT_CBL_SLICE);
        String copyVar = "_valBuf" + index;
        line(2, "if (" + argVar + ".isOmitted()) {");
        line(
            3,
            "throw new CblLinkageException(\"OMITTED cannot be passed to BY VALUE parameter '"
                + pName
                + "'\");");
        line(2, "}");
        line(2, "byte[] " + copyVar + " = new byte[" + bufCap + "];");
        line(2, "Arrays.fill(" + copyVar + ", _cblCtx.encoding().spaceByte());");
        line(2, "if (" + argVar + " instanceof CblArg.Content _c" + index + ") {");
        line(3, "CblSlice _s" + index + " = _c" + index + ".slice();");
        int contentMinLen =
            containsOdo(item) ? minPossibleLength(item.elementLengthExpr()) : minLen;
        line(3, "_s" + index + ".requireMinLength(" + contentMinLen + ", \"" + pName + "\");");
        line(
            3,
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
        line(2, "} else if (" + argVar + " instanceof CblArg.Reference _r" + index + ") {");
        line(3, "CblSlice _s" + index + " = _r" + index + ".slice();");
        line(3, "_s" + index + ".requireMinLength(" + minLen + ", \"" + pName + "\");");
        line(
            3,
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
        if (item.isNumeric()) {
          String savedBuf = bufName;
          line(2, "} else if (" + argVar + " instanceof CblArg.ContentValue _cv" + index + ") {");
          emitByValueNumberDispatch(item, copyVar, "_cv" + index + ".value()");
          line(2, "} else if (" + argVar + " instanceof CblArg.ByLong _bl" + index + ") {");
          emitByValueNumericWrite(item, copyVar, "_bl" + index + ".value()", "long");
          line(2, "} else if (" + argVar + " instanceof CblArg.ByDouble _bd" + index + ") {");
          emitByValueNumericWrite(item, copyVar, "_bd" + index + ".value()", "double");
          line(2, "} else if (" + argVar + " instanceof CblArg.ByFloat _bf" + index + ") {");
          emitByValueNumericWrite(item, copyVar, "_bf" + index + ".value()", "float");
          line(
              2,
              "} else if ("
                  + argVar
                  + " instanceof CblArg.ByObject _bo"
                  + index
                  + " && _bo"
                  + index
                  + ".value() instanceof Number _bn"
                  + index
                  + ") {");
          emitByValueNumberDispatch(item, copyVar, "_bn" + index);
          line(2, "} else {");
          line(
              3,
              "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                  + pName
                  + "'\");");
          line(2, "}");
          bufName = savedBuf;
        } else {
          useImport(IMPORT_CBL_CODEC);
          line(2, "} else if (" + argVar + " instanceof CblArg.ByObject _bo" + index + ") {");
          line(
              3,
              "CblCodec.putAlpha("
                  + copyVar
                  + ", 0, "
                  + minLen
                  + ", String.valueOf(_bo"
                  + index
                  + ".value()), "
                  + encodingExpr()
                  + ");");
          line(2, "} else {");
          line(
              3,
              "throw new CblLinkageException(\"Invalid argument kind for BY VALUE parameter '"
                  + pName
                  + "'\");");
          line(2, "}");
        }
        line(2, bufName + " = " + copyVar + ";");
        line(2, bufName + "Off = 0;");
        line(2, bufName + "Len = " + bufCap + ";");
      }
    }

    void emitNumberDispatchToBuf(
        ResolvedDataItem item, String bufVar, String offExpr, String numExpr, int indent) {
      useImport(IMPORT_CBL_ARG);
      useImport(IMPORT_BIG_DECIMAL);
      useImport(IMPORT_BIG_INTEGER);
      String snapVar = nextTemp();
      String bdVar = nextTemp();
      String biVar = nextTemp();
      line(indent, "Number " + snapVar + " = CblArg.snapshotNumber(" + numExpr + ");");
      line(indent, "if (" + snapVar + " instanceof BigDecimal " + bdVar + ") {");
      emitFittedNumericWrite(item, bufVar, offExpr, bdVar, "BigDecimal", indent + 1);
      line(indent, "} else if (" + snapVar + " instanceof BigInteger " + biVar + ") {");
      emitFittedNumericWrite(
          item, bufVar, offExpr, "new BigDecimal(" + biVar + ")", "BigDecimal", indent + 1);
      line(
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
      line(indent, "} else if (" + snapVar + " instanceof Float) {");
      emitFittedNumericWrite(item, bufVar, offExpr, snapVar + ".floatValue()", "float", indent + 1);
      line(indent, "} else {");
      emitFittedNumericWrite(
          item, bufVar, offExpr, snapVar + ".doubleValue()", "double", indent + 1);
      line(indent, "}");
    }

    private void emitByValueNumberDispatch(ResolvedDataItem item, String bufVar, String numExpr) {
      emitNumberDispatchToBuf(item, bufVar, "0", numExpr, 3);
    }

    private void emitByValueNumericWrite(
        ResolvedDataItem item, String bufVar, String rawExpr, String kind) {
      emitFittedNumericWrite(item, bufVar, "0", rawExpr, kind, 3);
    }

    private void emitFittedNumericWrite(
        ResolvedDataItem item,
        String bufVar,
        String offExpr,
        String rawExpr,
        String kind,
        int indent) {
      String valExpr =
          switch (item.javaType()) {
            case BIG_DECIMAL, LONG -> {
              useImport(IMPORT_CBL_DATA);
              if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
                useImport(IMPORT_BIG_DECIMAL);
              }
              yield switch (kind) {
                case "BigDecimal" ->
                    moveArithEmitter.fitFromBigDecimal(item, rawExpr, false, false);
                case "float" -> moveArithEmitter.fitFromFloat(item, rawExpr, false, false);
                case "double" -> moveArithEmitter.fitFromDouble(item, rawExpr, false, false);
                case "long" -> {
                  if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
                    yield moveArithEmitter.fitFromBigDecimal(
                        item, "BigDecimal.valueOf(" + rawExpr + ")", false, false);
                  }
                  if (item.isComp5()) {
                    yield "CblData.fixComp5Long("
                        + rawExpr
                        + ", "
                        + item.comp5ByteWidth()
                        + ", "
                        + item.signed()
                        + ")";
                  }
                  if (item.scalingPositions() > 0) {
                    yield "CblData.fixScaledLong("
                        + rawExpr
                        + ", "
                        + item.storageDigits()
                        + ", "
                        + item.scalingPositions()
                        + ", "
                        + item.signed()
                        + ")";
                  }
                  long mod = CodegenHelpers.pow10Long(item.integerDigits());
                  yield "CblData.fixLong(" + rawExpr + ", " + mod + "L, " + item.signed() + ")";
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
                "BigDecimal".equals(kind) ? rawExpr + ".intValue()" : "(int) (" + rawExpr + ")";
            default -> rawExpr;
          };
      line(indent, emitWriteNumericToBufStmt(item, bufVar, offExpr, valExpr));
    }

    private void emitCheckObjectRefType(
        String valVar, String type, String modeLabel, String pName) {
      line(3, "if (" + valVar + " != null && !" + type + ".class.isInstance(" + valVar + ")) {");
      line(
          4,
          "throw new CblLinkageException(\"Invalid runtime type for "
              + modeLabel
              + " OBJECT REFERENCE parameter '"
              + pName
              + "': expected "
              + type
              + ", got \" + "
              + valVar
              + ".getClass().getName());");
      line(3, "}");
    }

    private void emitBindReturningParam(
        ResolvedDataItem retItem, int retArgIdx, String targetPrefix) {
      if (retItem.isObjectRef()) {
        line(2, targetPrefix + retItem.javaFieldName() + " = null;");
        return;
      }
      useImport(IMPORT_ARRAYS);
      useImport(IMPORT_CBL_SLICE);
      String bufName = targetPrefix + retItem.recordBuffer().javaFieldName();
      int minLen = retItem.byteLength();
      int bufCap = retItem.recordBuffer().byteLength();
      String pNameQuoted = CodegenHelpers.escapeJavaString(retItem.cobolName());
      String pName = pNameQuoted.substring(1, pNameQuoted.length() - 1);
      line(
          2,
          "if (_cblHasReturning && _args.length > "
              + retArgIdx
              + " && _args["
              + retArgIdx
              + "] instanceof CblArg.Reference _retRef) {");
      line(3, "CblSlice _retSlice = _retRef.slice();");
      line(3, "_retSlice.requireMinLength(" + minLen + ", \"" + pName + "\");");
      line(3, bufName + " = _retSlice.buf();");
      line(3, bufName + "Off = _retSlice.offset();");
      line(3, bufName + "Len = _retSlice.length();");
      line(2, "} else {");
      line(3, "byte[] _retScratch = new byte[" + bufCap + "];");
      line(3, "Arrays.fill(_retScratch, _cblCtx.encoding().spaceByte());");
      line(3, bufName + " = _retScratch;");
      line(3, bufName + "Off = 0;");
      line(3, bufName + "Len = " + bufCap + ";");
      line(2, "}");
    }

    private void emitInitBufferNode(
        ResolvedDataItem item,
        String offExpr,
        int indent,
        int loopDepth,
        boolean insideVariableElementTable) {
      if (item.isRedefines()) {
        return;
      }
      if (item.ast().occurs() != null) {
        OccursDimension dim = item.dimensions().getLast();
        String idxVar = "_i" + loopDepth;
        boolean boundToActive =
            dim.isVariable()
                && (hasVariablyLocatedSiblingAfter(item) || insideVariableElementTable);
        String limitExpr =
            boundToActive ? emitOccursLimitExpr(dim) : String.valueOf(dim.maxTimes());
        String strideExpr = emitElementStrideExpr(dim);
        initLine(
            indent,
            "for (int " + idxVar + " = 0; " + idxVar + " < " + limitExpr + "; " + idxVar + "++) {");
        String elemOff =
            addOffsetExpr(
                offExpr, strideExpr.equals("1") ? idxVar : "(" + idxVar + " * " + strideExpr + ")");
        emitInitBufferNodeBody(
            item,
            elemOff,
            indent + 1,
            loopDepth + 1,
            insideVariableElementTable || dim.hasVariableElementLength());
        initLine(indent, "}");
      } else {
        emitInitBufferNodeBody(item, offExpr, indent, loopDepth, insideVariableElementTable);
      }
    }

    private void emitInitBufferNodeBody(
        ResolvedDataItem item,
        String offExpr,
        int indent,
        int loopDepth,
        boolean insideVariableElementTable) {
      Literal init = item.ast().initialValue();
      if ((item.isGroup() || item.isString())
          && init instanceof FigurativeLiteral fig
          && (fig.kind() == FigurativeKind.HIGH_VALUE || fig.kind() == FigurativeKind.LOW_VALUE)) {
        String fillByte = fig.kind() == FigurativeKind.HIGH_VALUE ? "(byte) 0xFF" : "(byte) 0x00";
        int width = item.isGroup() ? item.byteLength() : item.length();
        initLine(
            indent,
            "Arrays.fill("
                + rawBufRef(item)
                + ", "
                + offExpr
                + ", "
                + addOffset(offExpr, width)
                + ", "
                + fillByte
                + ");");
        return;
      }
      if (item.isGroup()) {
        if (init != null) {
          initLine(
              indent, emitWriteStmtAtOffset(item, offExpr, emitStringInitialValue(item, init)));
          return;
        }
        for (ResolvedDataItem child : item.children()) {
          if (child.isRedefines()) {
            continue;
          }
          String childOff =
              child.relativeOffsetExpr().isConstant()
                  ? addOffset(offExpr, child.byteOffset() - item.byteOffset())
                  : addOffsetExpr(offExpr, emitLengthExpr(child.relativeOffsetExpr()));
          emitInitBufferNode(child, childOff, indent, loopDepth, insideVariableElementTable);
        }
        return;
      }
      // Elementary buffer-backed item: skip default/SPACE strings since buffer was filled with
      // the active encoding's space byte.
      if (item.isString()
          && (init == null
              || (init instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.SPACE))) {
        return;
      }
      initLine(indent, emitWriteStmtAtOffset(item, offExpr, emitInitialValue(item)));
    }

    private String emitInitialValue(ResolvedDataItem item) {
      Literal init = item.ast().initialValue();
      return switch (item.javaType()) {
        case STRING -> emitStringInitialValue(item, init);
        case INT -> "1";
        case OBJECT_REF -> "null";
        case LONG -> {
          if (init == null || isZeroFigurative(init)) {
            yield "0L";
          }
          if (init instanceof NumericLiteral num) {
            if (item.isComp5()) {
              yield CodegenHelpers.fitComp5LongLiteralExpr(
                  num.value(), item.comp5ByteWidth(), item.signed());
            }
            if (item.scalingPositions() > 0) {
              yield CodegenHelpers.fitScaledLongLiteralExpr(
                  num.value(), item.storageDigits(), item.scalingPositions(), item.signed());
            }
            yield CodegenHelpers.fitLongLiteralExpr(
                num.value(), item.integerDigits(), item.signed());
          }
          throw new IllegalArgumentException(
              "Incompatible VALUE for LONG item: " + item.cobolName());
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          if (init == null || isZeroFigurative(init)) {
            yield CodegenHelpers.zeroBigDecimalExpr(item.fractionalDigits());
          }
          if (init instanceof NumericLiteral num) {
            if (item.isComp5()) {
              yield CodegenHelpers.fitComp5DecLiteralExpr(
                  num.value(), item.comp5ByteWidth(), item.fractionalDigits(), item.signed());
            }
            if (item.scalingPositions() != 0) {
              useImport(IMPORT_CBL_DATA);
              yield "CblData.fixScaledDec(new BigDecimal("
                  + CodegenHelpers.escapeJavaString(num.value().toPlainString())
                  + "), "
                  + item.storageDigits()
                  + ", "
                  + item.scalingPositions()
                  + ", "
                  + item.signed()
                  + ", false)";
            }
            yield CodegenHelpers.fitBigDecimalLiteralExpr(
                num.value(), item.integerDigits(), item.fractionalDigits(), item.signed());
          }
          throw new IllegalArgumentException(
              "Incompatible VALUE for BIG_DECIMAL item: " + item.cobolName());
        }
        case FLOAT -> {
          if (init == null || isZeroFigurative(init)) {
            yield "0.0f";
          }
          if (init instanceof NumericLiteral num) {
            yield CodegenHelpers.safeFloatLiteralExpr(num.value());
          }
          throw new IllegalArgumentException(
              "Incompatible VALUE for FLOAT item: " + item.cobolName());
        }
        case DOUBLE -> {
          if (init == null || isZeroFigurative(init)) {
            yield "0.0d";
          }
          if (init instanceof NumericLiteral num) {
            yield CodegenHelpers.safeDoubleLiteralExpr(num.value());
          }
          throw new IllegalArgumentException(
              "Incompatible VALUE for DOUBLE item: " + item.cobolName());
        }
      };
    }

    private String emitDataDivisionFigurativeForWidth(FigurativeLiteral fig, int width) {
      return switch (fig.kind()) {
        case SPACE -> CodegenHelpers.repeatedCharExpr(' ', width);
        case ZERO -> CodegenHelpers.repeatedCharExpr('0', width);
        case HIGH_VALUE -> CodegenHelpers.repeatedCharExpr('\u00FF', width);
        case LOW_VALUE -> CodegenHelpers.repeatedCharExpr('\u0000', width);
        case QUOTE -> CodegenHelpers.repeatedCharExpr('"', width);
        case ALL -> CodegenHelpers.repeatedStringExpr(fig.allLiteral(), width);
        case NULL -> throw new IllegalStateException("Unexpected NULL figurative for string width");
      };
    }

    String emitFigurativeForWidth(FigurativeLiteral fig, int width) {
      return switch (fig.kind()) {
        case SPACE -> CodegenHelpers.repeatedCharExpr(' ', width);
        case ZERO -> CodegenHelpers.repeatedCharExpr('0', width);
        case HIGH_VALUE ->
            width == 1
                ? "String.valueOf(" + collationExpr() + ".highValue())"
                : collationExpr() + ".highValueString(" + width + ")";
        case LOW_VALUE ->
            width == 1
                ? "String.valueOf(" + collationExpr() + ".lowValue())"
                : collationExpr() + ".lowValueString(" + width + ")";
        case QUOTE -> CodegenHelpers.repeatedCharExpr('"', width);
        case ALL -> CodegenHelpers.repeatedStringExpr(fig.allLiteral(), width);
        case NULL -> throw new IllegalStateException("Unexpected NULL figurative for string width");
      };
    }

    String emitFigurativeSingleChar(FigurativeLiteral fig) {
      return switch (fig.kind()) {
        case SPACE -> "\" \"";
        case ZERO -> "\"0\"";
        case HIGH_VALUE -> "String.valueOf(" + collationExpr() + ".highValue())";
        case LOW_VALUE -> "String.valueOf(" + collationExpr() + ".lowValue())";
        case QUOTE -> "\"\\\"\"";
        case ALL -> CodegenHelpers.escapeJavaString(fig.allLiteral());
        case NULL -> throw new IllegalStateException("Unexpected NULL figurative for single char");
      };
    }

    private String emitCollationInitExpr() {
      Alphabet alpha = program.resolvedCollatingAlphabet();
      if (alpha == null || alpha.kind() == Alphabet.Kind.NATIVE) {
        return "CblCollation.nativeFor(this._cblCtx.encoding())";
      }
      return switch (alpha.kind()) {
        case STANDARD_1 -> "CblCollation.standard1()";
        case STANDARD_2 -> "CblCollation.standard2()";
        case NATIVE -> "CblCollation.nativeFor(this._cblCtx.encoding())";
        case EBCDIC -> "CblCollation.ebcdic()";
        case CUSTOM -> {
          useImport(IMPORT_LIST);
          List<String> items = new ArrayList<>();
          for (AlphabetEntry entry : alpha.entries()) {
            if (entry instanceof AlphabetEntry.LiteralItem lit) {
              appendAlphabetLiteralEntries(lit, items);
            } else if (entry instanceof AlphabetEntry.RangeItem range) {
              if (range.start().numericOrdinal()) {
                items.add(
                    "new CblCollation.OrdinalRange("
                        + Integer.parseInt(range.start().value())
                        + ", "
                        + Integer.parseInt(range.end().value())
                        + ")");
              } else {
                items.add(
                    "new CblCollation.CharRange("
                        + emitCharLiteral(range.start().value().charAt(0))
                        + ", "
                        + emitCharLiteral(range.end().value().charAt(0))
                        + ")");
              }
            } else if (entry instanceof AlphabetEntry.AlsoItem also) {
              List<String> members = new ArrayList<>();
              for (AlphabetEntry.LiteralItem m : also.items()) {
                appendAlphabetLiteralEntries(m, members);
              }
              items.add("new CblCollation.Also(List.of(" + String.join(", ", members) + "))");
            }
          }
          yield "CblCollation.custom(this._cblCtx.encoding(), List.of("
              + String.join(", ", items)
              + "))";
        }
      };
    }

    private static void appendAlphabetLiteralEntries(
        AlphabetEntry.LiteralItem lit, List<String> out) {
      if (lit.numericOrdinal()) {
        out.add("new CblCollation.SingleOrdinal(" + Integer.parseInt(lit.value()) + ")");
        return;
      }
      String val = lit.value();
      for (int i = 0; i < val.length(); i++) {
        out.add("new CblCollation.SingleChar(" + emitCharLiteral(val.charAt(i)) + ")");
      }
    }

    private static String emitCharLiteral(char c) {
      return switch (c) {
        case '\'' -> "'\\''";
        case '\\' -> "'\\\\'";
        case '\n' -> "'\\n'";
        case '\r' -> "'\\r'";
        case '\t' -> "'\\t'";
        default -> {
          if (c >= 0x20 && c <= 0x7E) {
            yield "'" + c + "'";
          }
          yield String.format("'\\u%04x'", (int) c);
        }
      };
    }

    private String emitStringInitialValue(ResolvedDataItem item, Literal init) {
      int width = item.length();
      if (init == null) {
        return CodegenHelpers.repeatedCharExpr(' ', width);
      }
      if (item.isNumericEdited()) {
        if (init instanceof NumericLiteral num) {
          useImport(IMPORT_CBL_EDIT);
          useImport(IMPORT_BIG_DECIMAL);
          return "CblEdit.formatNumericEdited(new BigDecimal("
              + CodegenHelpers.escapeJavaString(num.value().toPlainString())
              + "), "
              + CodegenHelpers.escapeJavaString(item.effectiveEditMask())
              + ", "
              + item.isBlankWhenZero()
              + ")";
        }
        if (init instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO) {
          useImport(IMPORT_CBL_EDIT);
          return "CblEdit.formatNumericEdited(0L, "
              + CodegenHelpers.escapeJavaString(item.effectiveEditMask())
              + ", "
              + item.isBlankWhenZero()
              + ")";
        }
      }
      if (init instanceof FigurativeLiteral fig) {
        return emitDataDivisionFigurativeForWidth(fig, width);
      }
      if (init instanceof StringLiteral str) {
        return item.isJustifiedRight()
            ? CodegenHelpers.fitStringLiteralRightExpr(str.value(), width)
            : CodegenHelpers.fitStringLiteralExpr(str.value(), width);
      }
      throw new IllegalArgumentException("Incompatible VALUE for STRING item: " + item.cobolName());
    }

    static boolean isZeroFigurative(Literal lit) {
      return lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO;
    }

    boolean emitStatements(List<Statement> statements, int indent) {
      for (Statement stmt : statements) {
        if (emitStatement(stmt, indent)) {
          // Omit dead statements in the same block to avoid javac unreachable-statement errors
          // and avoid pulling in helpers/imports from dead code.
          return true;
        }
      }
      return false;
    }

    boolean emitStatement(Statement stmt, int indent) {
      return switch (stmt) {
        case DisplayStmt display -> {
          moveArithEmitter.emitDisplay(display, indent);
          yield false;
        }
        case MoveStmt move -> {
          moveArithEmitter.emitMove(move, indent);
          yield false;
        }
        case AddStmt add -> moveArithEmitter.emitAdd(add, indent);
        case SubtractStmt sub -> moveArithEmitter.emitSubtract(sub, indent);
        case MultiplyStmt mul -> moveArithEmitter.emitMultiply(mul, indent);
        case DivideStmt div -> moveArithEmitter.emitDivide(div, indent);
        case ComputeStmt compute -> moveArithEmitter.emitCompute(compute, indent);
        case IfStmt ifStmt -> controlFlowExprEmitter.emitIf(ifStmt, indent);
        case StopRunStmt stopRunStmt -> controlFlowExprEmitter.emitStopRun(stopRunStmt, indent);
        case ContinueStmt ignored -> false;
        case AcceptStmt accept -> {
          moveArithEmitter.emitAccept(accept, indent);
          yield false;
        }
        case SetStmt setStmt -> {
          moveArithEmitter.emitSet(setStmt, indent);
          yield false;
        }
        case InitializeStmt initStmt -> {
          moveArithEmitter.emitInitialize(initStmt, indent);
          yield false;
        }
        case PerformStmt performStmt -> controlFlowExprEmitter.emitPerform(performStmt, indent);
        case GoToStmt goToStmt -> controlFlowExprEmitter.emitGoTo(goToStmt, indent);
        case ExitStmt exitStmt -> controlFlowExprEmitter.emitExit(exitStmt, indent);
        case EvaluateStmt evaluateStmt -> controlFlowExprEmitter.emitEvaluate(evaluateStmt, indent);
        case OpenStmt openStmt -> {
          fileIoEmitter.emitOpen(openStmt, indent);
          yield false;
        }
        case CloseStmt closeStmt -> {
          fileIoEmitter.emitClose(closeStmt, indent);
          yield false;
        }
        case ReadStmt readStmt -> fileIoEmitter.emitReadStmt(readStmt, indent);
        case WriteStmt writeStmt -> fileIoEmitter.emitWrite(writeStmt, indent);
        case RewriteStmt rewriteStmt -> fileIoEmitter.emitRewrite(rewriteStmt, indent);
        case StartStmt startStmt -> fileIoEmitter.emitStart(startStmt, indent);
        case DeleteStmt deleteStmt -> fileIoEmitter.emitDelete(deleteStmt, indent);
        case StringStmt stringStmt -> stringTableEmitter.emitString(stringStmt, indent);
        case UnstringStmt unstringStmt -> stringTableEmitter.emitUnstring(unstringStmt, indent);
        case InspectStmt inspectStmt -> {
          stringTableEmitter.emitInspect(inspectStmt, indent);
          yield false;
        }
        case SearchStmt searchStmt -> stringTableEmitter.emitSearch(searchStmt, indent);
        case InvokeStmt invokeStmt -> fileIoEmitter.emitInvoke(invokeStmt, indent);
        case CallStmt callStmt -> fileIoEmitter.emitCall(callStmt, indent);
        case CancelStmt cancelStmt -> {
          fileIoEmitter.emitCancel(cancelStmt, indent);
          yield false;
        }
      };
    }
  }
}
