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
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntConsumer;

public final class JavaCodeGenerator {
  static final String IMPORT_ARRAYS = "java.util.Arrays";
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
    validateOverriddenPackageTree(program, packageName, program.javaClassName(), fqcn);
  }

  private static void validateOverriddenPackageTree(
      AnalyzedProgram prog, String packageName, String rootClassName, String rootFqcn) {
    for (AnalyzedProgram.ReferencedInteropType rt : prog.referencedInteropTypes()) {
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
              rt.javaSourceTypeName(), rt.binaryName(), rootClassName, rootFqcn);
      if (shadowReason != null) {
        throw new IllegalArgumentException(
            "Referenced Java class '" + rt.javaSourceTypeName() + "' " + shadowReason);
      }
    }
    for (AnalyzedProgram child : prog.nestedPrograms()) {
      validateOverriddenPackageTree(child, packageName, rootClassName, rootFqcn);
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

    final Emitter parentEmitter;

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

    boolean usesLinkageAlphaGet = false;

    boolean usesLinkageRefModGet1 = false;

    boolean usesLinkageRefModGet2 = false;

    boolean usesLinkageSliceBytes = false;

    boolean usesLinkageZonedLong = false;

    boolean usesLinkageZonedDec = false;

    boolean usesLinkageComp3Long = false;

    boolean usesLinkageComp3Dec = false;

    boolean usesLinkageBinLong = false;

    boolean usesLinkageComp1 = false;

    boolean usesLinkageComp2 = false;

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
    final SubprogramEmitter subprogramEmitter = new SubprogramEmitter(this);

    enum InitContext {
      NONE,
      CONSTRUCTOR,
      LOCAL_STORAGE
    }

    InitContext initContext = InitContext.NONE;

    Emitter(AnalyzedProgram program, String packageName) {
      this(program, packageName, new TreeSet<>(), null);
    }

    Emitter(
        AnalyzedProgram program,
        String packageName,
        Set<String> sharedImports,
        Emitter parentEmitter) {
      this.program = program;
      this.packageName = packageName;
      this.imports = sharedImports;
      this.parentEmitter = parentEmitter;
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

    private boolean isAncestorRecursive(int hops) {
      Emitter cur = this;
      for (int i = 0; i < hops && cur != null; i++) {
        cur = cur.parentEmitter;
      }
      return cur != null && cur.isRecursive;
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
        String prefix = ownerPrefix(hops);
        if (isAncestorRecursive(hops) && (item.isLocalStorage() || item.isLinkage())) {
          prefix = prefix + "_cblFrame.get().";
        }
        return prefix + item.recordBuffer().javaFieldName();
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
        return "_cblRequireLinkage("
            + ref
            + ", "
            + CodegenHelpers.escapeJavaString(item.cobolName())
            + ")";
      }
      return ref;
    }

    String linkageObjRefFieldName(ResolvedDataItem item) {
      return "_cblRef_" + item.javaFieldName();
    }

    String linkageObjRefExpr(ResolvedDataItem item) {
      String name = linkageObjRefFieldName(item);
      return isRecursive ? "_cblFrame.get()." + name : name;
    }

    boolean isLinkageRefObject(ResolvedDataItem item) {
      if (!item.isLinkage() || !item.isObjectRef()) {
        return false;
      }
      UsingParam.ParamMode pm = linkageParamModes.get(item);
      return pm == UsingParam.ParamMode.REFERENCE;
    }

    boolean isBoxedWsObjectRef(ResolvedDataItem item) {
      if (!item.isObjectRef() || item.isLinkage() || item.isLocalStorage()) {
        return false;
      }
      int hops = symbols.ownerHops(item);
      return item.isGlobal() || isAncestorRecursive(hops);
    }

    String boxedWsObjRefExpr(ResolvedDataItem item) {
      return ownerPrefix(symbols.ownerHops(item)) + item.javaFieldName();
    }

    String plainFieldExpr(ResolvedDataItem item) {
      if (isBoxedWsObjectRef(item)) {
        return boxedWsObjRefExpr(item) + ".get()";
      }
      int hops = symbols.ownerHops(item);
      if (hops > 0) {
        String prefix = ownerPrefix(hops);
        if (isAncestorRecursive(hops) && (item.isLocalStorage() || item.isLinkage())) {
          prefix = prefix + "_cblFrame.get().";
        }
        return prefix + item.javaFieldName();
      }
      if (item.isLinkage() && item.isObjectRef()) {
        if (isLinkageRefObject(item)) {
          usesRequireLinkageObj = true;
          return "_cblRequireLinkageObj("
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
        String prefix = ownerPrefix(hops);
        if (isAncestorRecursive(hops)
            && (idx.tableItem().isLocalStorage() || idx.tableItem().isLinkage())) {
          prefix = prefix + "_cblFrame.get().";
        }
        return prefix + idx.javaFieldName();
      }
      return (isRecursive && localStorageIndexNames.contains(idx))
          ? "_cblFrame.get()." + idx.javaFieldName()
          : idx.javaFieldName();
    }

    String isSubprogramExpr() {
      return isRecursive ? "Boolean.TRUE.equals(_cblIsSubprogram.get())" : "_cblIsSubprogram";
    }

    String exceptionObjectExpr() {
      return isRecursive ? "_cblFrame.get()._cblExceptionObject" : "_cblExceptionObject";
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
            "    private final java.lang.ThreadLocal<Boolean> _cblIsSubprogram = new"
                + " java.lang.ThreadLocal<>();\n");
        fieldsBuf.append(
            "    private final java.lang.ThreadLocal<_Frame> _cblFrame = new"
                + " java.lang.ThreadLocal<>();\n");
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
            line(1, "private void _cblExecProgramBody() {");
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
            line(1, "private void _cblExecProgramBody() {");
            emitStructuredCallRange(0, procedures.units().size() - 1, 2);
            line(1, "}");
            currentBuf = bodyBuf;
          }
          case DISPATCHER -> emitDispatcherProcedures(needsCloseAll, hasInvokes, false);
        }
        if (!program.isNested()) {
          subprogramEmitter.emitSubprogramRunBody(needsCloseAll, hasInvokes, emitInitLocal);
        }
        subprogramEmitter.emitSubprogramMethods(needsCloseAll, emitInitLocal);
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
          case DISPATCHER -> emitDispatcherProcedures(needsCloseAll, hasInvokes, true);
        }
      }

      if (hasFiles) {
        useImport(IMPORT_CBL_FILE_SPEC);
      }
      if (needsCloseAll) {
        subprogramEmitter.emitCloseAllMethod();
      }
      if (usesRequireLinkage) {
        useImport(IMPORT_CBL_LINKAGE_EXCEPTION);
        subprogramEmitter.emitRequireLinkageHelper();
      }
      if (usesRequireLinkageObj) {
        useImport(IMPORT_CBL_LINKAGE_EXCEPTION);
        useImport(IMPORT_CBL_OBJECT_REF);
        subprogramEmitter.emitRequireLinkageObjHelper();
      }
      subprogramEmitter.emitLinkageReadHelpers();

      String collationInitExpr = null;
      if (usesCollation) {
        useImport(IMPORT_CBL_COLLATION);
        fieldsBuf.append("    private final CblCollation _cblCollation;\n");
        collationInitExpr = emitCollationInitExpr("this._cblCtx.encoding()");
      }

      String className = program.javaClassName();
      Set<String> reservedTypeNames = new HashSet<>();
      reservedTypeNames.add(className);
      if (packageName.isEmpty()) {
        collectUnnamedInteropSimpleNames(program, reservedTypeNames);
      }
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
        subprogramEmitter.emitNestedChildrenAndHelpers(
            nestedClassesBuf, nestedHelpersBuf, childCacheBases);
      }

      StringBuilder frameClassBuf = new StringBuilder();
      if (isRecursive) {
        subprogramEmitter.emitRecursiveFrameClass(frameClassBuf);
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
            .append(
                isSubprogram
                    ? " implements CblSubprogram"
                    : (needsCloseAll ? " implements java.lang.AutoCloseable" : ""))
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
      if (!frameClassBuf.isEmpty()) {
        classOut.append(frameClassBuf);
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

    private static void collectUnnamedInteropSimpleNames(
        AnalyzedProgram prog, Set<String> reservedTypeNames) {
      for (AnalyzedProgram.ReferencedInteropType rt : prog.referencedInteropTypes()) {
        if (!rt.binaryName().contains(".")) {
          String top = rt.binaryName();
          int dollar = top.indexOf('$');
          reservedTypeNames.add(dollar >= 0 ? top.substring(0, dollar) : top);
        }
      }
      for (AnalyzedProgram child : prog.nestedPrograms()) {
        collectUnnamedInteropSimpleNames(child, reservedTypeNames);
      }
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

    private void emitDispatcherProcedures(
        boolean hasFiles, boolean hasInvokes, boolean emitRunBody) {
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
      if (emitRunBody && !units.isEmpty()) {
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
      return emitOffsetExprWithIndex(
          item,
          (dim, idx) -> {
            useImport(IMPORT_CBL_DATA);
            return "CblData.idxCheck("
                + emitSubscriptLongExpr(subscripts.get(idx))
                + ", "
                + emitOccursLimitExpr(dim)
                + ")";
          });
    }

    String emitOffsetExprForZeroBased(ResolvedDataItem item, List<String> zeroBasedExprs) {
      return emitOffsetExprWithIndex(item, (dim, idx) -> zeroBasedExprs.get(idx));
    }

    private String emitOffsetExprWithIndex(
        ResolvedDataItem item, BiFunction<OccursDimension, Integer, String> zeroBasedIndexFn) {
      OffsetExpr offsetExpr = item.offsetExpr();
      if (offsetExpr instanceof OffsetExpr.Constant) {
        String expr =
            item.isLinkage()
                ? addOffset(rawBufRef(item) + "_off", item.byteOffset())
                : String.valueOf(item.byteOffset());
        List<OccursDimension> dims = item.dimensions();
        for (int i = 0; i < dims.size(); i++) {
          OccursDimension dim = dims.get(i);
          expr = addOffsetExpr(expr, emitDimensionOffsetTerm(dim, zeroBasedIndexFn.apply(dim, i)));
        }
        return expr;
      }
      String expr = item.isLinkage() ? rawBufRef(item) + "_off" : "0";
      int dimIdx = 0;
      for (OffsetExpr.Step step : ((OffsetExpr.Dynamic) offsetExpr).steps()) {
        if (!(step.relativeOffset() instanceof LengthExpr.Constant c && c.bytes() == 0)) {
          expr = addOffsetExpr(expr, emitLengthExpr(step.relativeOffset()));
        }
        if (step.dimension() != null) {
          OccursDimension dim = step.dimension();
          expr =
              addOffsetExpr(
                  expr, emitDimensionOffsetTerm(dim, zeroBasedIndexFn.apply(dim, dimIdx++)));
        }
      }
      return expr;
    }

    private String emitDimensionOffsetTerm(OccursDimension dim, String zeroBased) {
      String strideExpr = emitElementStrideExpr(dim);
      return strideExpr.equals("1") ? zeroBased : "(" + zeroBased + " * " + strideExpr + ")";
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
      return formatLengthExpr(expr, odoLimitVars, rootTarget, this::emitOccursLimitExpr);
    }

    static String formatLengthExpr(
        LengthExpr expr,
        Map<OccursDimension, String> odoLimitVars,
        ResolvedDataItem maxTarget,
        Function<OccursDimension, String> occursLimitFn) {
      return switch (expr) {
        case LengthExpr.Constant(int bytes) -> String.valueOf(bytes);
        case LengthExpr.Add(LengthExpr left, LengthExpr right) ->
            "("
                + formatLengthExpr(left, odoLimitVars, maxTarget, occursLimitFn)
                + " + "
                + formatLengthExpr(right, odoLimitVars, maxTarget, occursLimitFn)
                + ")";
        case LengthExpr.Max(LengthExpr left, LengthExpr right) ->
            "Math.max("
                + formatLengthExpr(left, odoLimitVars, maxTarget, occursLimitFn)
                + ", "
                + formatLengthExpr(right, odoLimitVars, maxTarget, occursLimitFn)
                + ")";
        case LengthExpr.Occurs(OccursDimension dim, LengthExpr elemLen) -> {
          String countExpr;
          if (odoLimitVars != null && odoLimitVars.containsKey(dim)) {
            countExpr = odoLimitVars.get(dim);
          } else if (!dim.isVariable()) {
            countExpr = String.valueOf(dim.maxTimes());
          } else if (maxTarget != null
              && dim.dependingOnItem() != null
              && isAncestorOrSelf(maxTarget, dim.dependingOnItem())) {
            countExpr = String.valueOf(dim.maxTimes());
          } else {
            countExpr = occursLimitFn.apply(dim);
          }
          String elemExpr = formatLengthExpr(elemLen, odoLimitVars, maxTarget, occursLimitFn);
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

    static String clampOccursLimitExpr(String odoLongExpr, int maxTimes) {
      // Keep 0L lower-bound clamp per Decision #10 for Phase 3 Simple ODO compatibility.
      return "(int) Math.min(Math.max(" + odoLongExpr + ", 0L), " + maxTimes + "L)";
    }

    String emitOccursLimitExpr(OccursDimension dim) {
      if (dim.isVariable() && dim.dependingOnItem() != null) {
        ResolvedDataItem dep = dim.dependingOnItem();
        if (initContext == InitContext.CONSTRUCTOR && (dep.isLinkage() || dep.isLocalStorage())) {
          return "0";
        }
        String odoLong = emitReadAsLong(dep, emitOffsetExpr(dep, List.of()));
        String limitExpr = clampOccursLimitExpr(odoLong, dim.maxTimes());
        if (initContext == InitContext.LOCAL_STORAGE && dep.isLinkage() && dep.isBufferBacked()) {
          return "(" + rawBufRef(dep) + " == null ? 0 : " + limitExpr + ")";
        }
        return limitExpr;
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
      return coerceNumericReadToLong(item, emitReadAtOffset(item, offExpr));
    }

    String coerceNumericReadToLong(ResolvedDataItem item, String readExpr) {
      return switch (item.javaType()) {
        case LONG -> readExpr;
        case INT -> "((long) " + readExpr + ")";
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_DATA);
          yield "CblData.clampToLong(" + readExpr + ")";
        }
        case FLOAT, DOUBLE -> "((long) " + readExpr + ")";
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
      OccursDimension dim = node.ownDimension();
      if (dim != null
          && dim.isVariable()
          && dim.dependingOnItem() != null
          && isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
        return true;
      }
      for (ResolvedDataItem child : node.children()) {
        if (!child.isRedefines() && containsOwnOdoObject(rootGroup, child)) {
          return true;
        }
      }
      return false;
    }

    static boolean hasFollowingNonsubordinateSibling(ResolvedDataItem item) {
      ResolvedDataItem curr = item;
      while (curr != null && curr.parent() != null) {
        ResolvedDataItem parent = curr.parent();
        List<ResolvedDataItem> siblings = parent.children();
        int idx = siblings.indexOf(curr);
        for (int i = idx + 1; i < siblings.size(); i++) {
          if (!siblings.get(i).isRedefines()) {
            return true;
          }
        }
        curr = parent;
      }
      return false;
    }

    boolean isDynamicOdoGroup(ResolvedDataItem item) {
      return item.isGroup() && item.isBufferBacked() && item.hasVariableElementLength();
    }

    enum EffectiveLengthMode {
      /**
       * Current actual runtime byte length (sending, ref-mod base, INSPECT, LENGTH, BY CONTENT),
       * clamped to bound LINKAGE slice capacity.
       */
      ACTUAL,
      /**
       * Receiving group write length (max for internal ODO unless sibling-followed; active for
       * external ODO), clamped to bound LINKAGE slice capacity.
       */
      RECEIVING,
      /**
       * Reference-passing / RETURNING staging slice capacity (active if sibling-followed dynamic
       * ODO, else static max), clamped to bound LINKAGE slice capacity.
       */
      REFERENCE_SLICE,
      /**
       * Unclamped current actual runtime byte length (for deferred LINKAGE slice capacity
       * validation).
       */
      UNCLAMPED_ACTUAL
    }

    boolean hasLinkageDynamicOffset(ResolvedDataItem item) {
      return item.isLinkage()
          && item.isBufferBacked()
          && (!item.offsetExpr().isConstant() || !item.dimensions().isEmpty());
    }

    boolean needsLinkageAlphaGuard(ResolvedDataItem item) {
      return item.isLinkage()
          && item.isBufferBacked()
          && (hasLinkageDynamicOffset(item) || containsOdo(rootOf(item)));
    }

    boolean needsLinkageNumericBoundsCheck(ResolvedDataItem item) {
      if (!item.isLinkage() || !item.isBufferBacked()) {
        return false;
      }
      ResolvedDataItem root = rootOf(item);
      if (!containsOdo(root)) {
        return false;
      }
      if (!item.offsetExpr().isConstant() || !item.dimensions().isEmpty()) {
        return true;
      }
      return item.byteOffset() + item.storageByteLength() > root.minPossibleElementByteLength();
    }

    String emitRawEffectiveByteLengthExpr(ResolvedDataItem item, EffectiveLengthMode mode) {
      if (mode == EffectiveLengthMode.REFERENCE_SLICE) {
        return hasFollowingNonsubordinateSibling(item) && isDynamicOdoGroup(item)
            ? emitLengthExpr(item.elementLengthExpr())
            : String.valueOf(item.byteLength());
      }
      if (!item.isGroup() || !item.isBufferBacked()) {
        return String.valueOf(item.storageByteLength());
      }
      if (mode == EffectiveLengthMode.RECEIVING && !hasFollowingNonsubordinateSibling(item)) {
        // IBM Enterprise COBOL 6.4: a receiving group containing its own ODO object uses maximum
        // length for internal ODO tables only if not followed by a nonsubordinate item in the
        // record; external ODO tables always use their active count.
        return emitLengthExpr(item.elementLengthExpr(), null, item);
      }
      return emitLengthExpr(item.elementLengthExpr());
    }

    String emitEffectiveByteLengthExpr(
        ResolvedDataItem item, String offExpr, EffectiveLengthMode mode) {
      String rawLen = emitRawEffectiveByteLengthExpr(item, mode);
      if (mode == EffectiveLengthMode.UNCLAMPED_ACTUAL
          || !item.isLinkage()
          || !item.isBufferBacked()) {
        return rawLen;
      }
      String bufRef = rawBufRef(item);
      String remExpr;
      if (item.offsetExpr() instanceof OffsetExpr.Constant && item.dimensions().isEmpty()) {
        int relOff = item.byteOffset();
        remExpr =
            relOff == 0 ? bufRef + "_len" : "Math.max(0, " + bufRef + "_len - " + relOff + ")";
      } else {
        Objects.requireNonNull(offExpr, "offExpr");
        remExpr = "Math.max(0, (" + bufRef + "_off + " + bufRef + "_len) - (" + offExpr + "))";
      }
      return "Math.min(" + rawLen + ", " + remExpr + ")";
    }

    String emitFitLongExpr(ResolvedDataItem item, String longExpr) {
      useImport(IMPORT_CBL_DATA);
      if (item.isComp5()) {
        return "CblData.fixComp5Long("
            + longExpr
            + ", "
            + item.comp5ByteWidth()
            + ", "
            + item.signed()
            + ")";
      }
      if (item.scalingPositions() > 0) {
        return "CblData.fixScaledLong("
            + longExpr
            + ", "
            + item.storageDigits()
            + ", "
            + item.scalingPositions()
            + ", "
            + item.signed()
            + ")";
      }
      long mod = CodegenHelpers.pow10Long(item.integerDigits());
      return "CblData.fixLong(" + longExpr + ", " + mod + "L, " + item.signed() + ")";
    }

    String emitRead(IdentifierRef ref) {
      return emitRead(ref, false);
    }

    String emitRead(IdentifierRef ref, boolean receiving) {
      ResolvedDataItem item = resolve(ref);
      if (ref.hasRefMod()) {
        useImport(IMPORT_CBL_STRING_OPS);
        String startExpr = emitSubscriptLongExpr(ref.refMod().start());
        boolean hasLen = ref.refMod().length() != null;
        String lenArg = hasLen ? ", " + emitSubscriptLongExpr(ref.refMod().length()) : "";
        if (!item.isBufferBacked()) {
          return "CblStringOps.refModGet(" + plainFieldExpr(item) + ", " + startExpr + lenArg + ")";
        }
        String offExpr = emitOffsetExpr(item, ref.subscripts());
        if (hasLinkageDynamicOffset(item)) {
          if (hasLen) {
            usesLinkageRefModGet2 = true;
          } else {
            usesLinkageRefModGet1 = true;
          }
          String rawBuf = rawBufRef(item);
          return "_cblLinkageRefModGet("
              + bufExpr(item)
              + ", "
              + offExpr
              + ", "
              + emitRawEffectiveByteLengthExpr(item, EffectiveLengthMode.ACTUAL)
              + ", "
              + rawBuf
              + "_off, "
              + rawBuf
              + "_len, "
              + startExpr
              + lenArg
              + ")";
        }
        return "CblStringOps.refModGet("
            + bufExpr(item)
            + ", "
            + offExpr
            + ", "
            + emitEffectiveByteLengthExpr(item, offExpr, EffectiveLengthMode.ACTUAL)
            + ", "
            + startExpr
            + lenArg
            + ", "
            + encodingExpr()
            + ")";
      }
      String offExpr = emitOffsetExpr(item, ref.subscripts());
      if (receiving && item.isGroup() && item.isBufferBacked()) {
        return emitLinkageAwareAlphaReadExpr(item, offExpr, EffectiveLengthMode.RECEIVING);
      }
      return emitReadAtOffset(item, offExpr);
    }

    String emitReadAtOffset(ResolvedDataItem item, String offExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "((long) _cblCtx.returnCode())";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return exceptionObjectExpr();
      }
      if (!item.isBufferBacked()) {
        return plainFieldExpr(item);
      }
      if (item.isGroup() || item.isString()) {
        return emitLinkageAwareAlphaReadExpr(item, offExpr, EffectiveLengthMode.ACTUAL);
      }
      if (needsLinkageNumericBoundsCheck(item)) {
        return emitLinkageGuardedNumericReadExpr(item, bufExpr(item), offExpr);
      }
      return emitBufferReadExpr(item, bufExpr(item), offExpr);
    }

    String emitLinkageAwareAlphaReadExpr(
        ResolvedDataItem item, String offExpr, EffectiveLengthMode mode) {
      if (needsLinkageAlphaGuard(item)) {
        usesLinkageAlphaGet = true;
        useImport(IMPORT_CBL_CODEC);
        String rawBuf = rawBufRef(item);
        return "_cblLinkageAlphaGet("
            + bufExpr(item)
            + ", "
            + offExpr
            + ", "
            + emitRawEffectiveByteLengthExpr(item, mode)
            + ", "
            + rawBuf
            + "_off, "
            + rawBuf
            + "_len)";
      }
      return emitBufferAlphaReadExpr(
          bufExpr(item), offExpr, emitEffectiveByteLengthExpr(item, offExpr, mode));
    }

    private String emitLinkageGuardedNumericReadExpr(
        ResolvedDataItem item, String buf, String offExpr) {
      String rawBuf = rawBufRef(item);
      String sliceArgs = rawBuf + "_off, " + rawBuf + "_len";
      int byteLen = item.storageByteLength();
      int pScale = item.scalingPositions();
      int storageDigits = item.storageDigits();
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            usesLinkageZonedLong = true;
            String raw =
                "_cblLinkageZonedLong("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + byteLen
                    + ", "
                    + sliceArgs
                    + ", "
                    + storageDigits
                    + ", "
                    + item.signMode()
                    + ")";
            yield pScale > 0 ? "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)" : raw;
          }
          usesLinkageZonedDec = true;
          useImport(IMPORT_BIG_DECIMAL);
          if (pScale != 0) {
            String raw =
                "_cblLinkageZonedDec("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + byteLen
                    + ", "
                    + sliceArgs
                    + ", "
                    + storageDigits
                    + ", 0, "
                    + item.signMode()
                    + ")";
            yield fromUnscaledStorageDecExpr(item, raw);
          }
          yield "_cblLinkageZonedDec("
              + buf
              + ", "
              + offExpr
              + ", "
              + byteLen
              + ", "
              + sliceArgs
              + ", "
              + item.integerDigits()
              + ", "
              + item.fractionalDigits()
              + ", "
              + item.signMode()
              + ")";
        }
        case COMP_3, PACKED_DECIMAL -> {
          useImport(IMPORT_CBL_CODEC);
          if (item.javaType() == JavaTypeKind.LONG) {
            usesLinkageComp3Long = true;
            String raw =
                "_cblLinkageComp3Long("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + byteLen
                    + ", "
                    + sliceArgs
                    + ", "
                    + storageDigits
                    + ", "
                    + item.signed()
                    + ")";
            yield pScale > 0 ? "(" + raw + " * " + CodegenHelpers.pow10Long(pScale) + "L)" : raw;
          }
          usesLinkageComp3Dec = true;
          useImport(IMPORT_BIG_DECIMAL);
          if (pScale != 0) {
            String raw =
                "_cblLinkageComp3Dec("
                    + buf
                    + ", "
                    + offExpr
                    + ", "
                    + byteLen
                    + ", "
                    + sliceArgs
                    + ", "
                    + storageDigits
                    + ", 0, "
                    + item.signed()
                    + ")";
            yield fromUnscaledStorageDecExpr(item, raw);
          }
          yield "_cblLinkageComp3Dec("
              + buf
              + ", "
              + offExpr
              + ", "
              + byteLen
              + ", "
              + sliceArgs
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
          usesLinkageBinLong = true;
          String binCall =
              "_cblLinkageBinLong("
                  + buf
                  + ", "
                  + offExpr
                  + ", "
                  + byteLen
                  + ", "
                  + sliceArgs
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
          usesLinkageComp1 = true;
          yield "_cblLinkageComp1(" + buf + ", " + offExpr + ", " + sliceArgs + ")";
        }
        case COMP_2 -> {
          useImport(IMPORT_CBL_CODEC);
          usesLinkageComp2 = true;
          yield "_cblLinkageComp2(" + buf + ", " + offExpr + ", " + sliceArgs + ")";
        }
        case INDEX -> {
          useImport(IMPORT_CBL_CODEC);
          usesLinkageBinLong = true;
          yield "((int) _cblLinkageBinLong("
              + buf
              + ", "
              + offExpr
              + ", 4, "
              + sliceArgs
              + ", true))";
        }
        case OBJECT_REFERENCE ->
            throw new IllegalStateException("OBJECT REFERENCE item cannot be buffer-backed");
      };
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
        return emitBufferAlphaReadExpr(
            buf, offExpr, emitEffectiveByteLengthExpr(item, offExpr, EffectiveLengthMode.ACTUAL));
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
        String offExpr = emitOffsetExpr(item, ref.subscripts());
        if (hasLinkageDynamicOffset(item)) {
          String bufVar = nextTemp();
          String offVar = nextTemp();
          return "{ byte[] "
              + bufVar
              + " = "
              + bufExpr(item)
              + "; int "
              + offVar
              + " = "
              + offExpr
              + "; CblStringOps.refModSet("
              + bufVar
              + ", "
              + offVar
              + ", "
              + emitEffectiveByteLengthExpr(item, offVar, EffectiveLengthMode.ACTUAL)
              + ", "
              + startExpr
              + lenArg
              + ", "
              + valExpr
              + ", "
              + encodingExpr()
              + "); }";
        }
        return "CblStringOps.refModSet("
            + bufExpr(item)
            + ", "
            + offExpr
            + ", "
            + emitEffectiveByteLengthExpr(item, offExpr, EffectiveLengthMode.ACTUAL)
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
        return exceptionObjectExpr() + " = " + valExpr + ";";
      }
      if (!item.isBufferBacked()) {
        if (isBoxedWsObjectRef(item)) {
          return boxedWsObjRefExpr(item) + ".set(" + valExpr + ");";
        }
        if (isLinkageRefObject(item)) {
          usesRequireLinkageObj = true;
          return "_cblRequireLinkageObj("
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
        if (needsLinkageAlphaGuard(item)) {
          String bufVar = nextTemp();
          String offVar = nextTemp();
          String lenVar = nextTemp();
          String rawBuf = rawBufRef(item);
          String widthExpr =
              emitEffectiveByteLengthExpr(item, offVar, EffectiveLengthMode.RECEIVING);
          return "{ byte[] "
              + bufVar
              + " = "
              + buf
              + "; int "
              + offVar
              + " = "
              + offExpr
              + "; int "
              + lenVar
              + " = "
              + widthExpr
              + "; if ("
              + offVar
              + " >= "
              + rawBuf
              + "_off && "
              + lenVar
              + " > 0) { "
              + emitBufferAlphaWriteStmt(bufVar, offVar, lenVar, valExpr)
              + " } }";
        }
        return emitBufferAlphaWriteStmt(
            buf,
            offExpr,
            emitEffectiveByteLengthExpr(item, offExpr, EffectiveLengthMode.RECEIVING),
            valExpr);
      }
      if (needsLinkageNumericBoundsCheck(item)) {
        String bufVar = nextTemp();
        String offVar = nextTemp();
        String rawBuf = rawBufRef(item);
        int byteLen = item.storageByteLength();
        String writeStmt = emitWriteNumericToBufStmt(item, bufVar, offVar, valExpr);
        return "{ byte[] "
            + bufVar
            + " = "
            + buf
            + "; int "
            + offVar
            + " = "
            + offExpr
            + "; if ("
            + offVar
            + " >= "
            + rawBuf
            + "_off && "
            + offVar
            + " <= "
            + rawBuf
            + "_off + "
            + rawBuf
            + "_len - "
            + byteLen
            + ") { "
            + writeStmt
            + " } }";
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

    String resolvePlainType(ResolvedDataItem item) {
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

    boolean isPlainRawHighLow(ResolvedDataItem item) {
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
      if (program.usesExceptionObject() && !isRecursive) {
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
                  .append(linkageObjRefFieldName(item))
                  .append(";\n");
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
        if (isBoxedWsObjectRef(item)) {
          useImport(IMPORT_CBL_OBJECT_REF);
          String type = resolvePlainType(item);
          fieldsBuf
              .append("    private final CblObjectRef<")
              .append(type)
              .append("> ")
              .append(item.javaFieldName())
              .append(" = new CblObjectRef<>(")
              .append(type)
              .append(".class, null);\n");
          continue;
        }
        String type = resolvePlainType(item);
        if (item.isLocalStorage()) {
          fieldsBuf
              .append("    private ")
              .append(type)
              .append(' ')
              .append(item.javaFieldName())
              .append(";\n");
          continue;
        }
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
        if (rawHighLow) {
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
          fieldsBuf.append("    private int ").append(buf.javaFieldName()).append("_off;\n");
          fieldsBuf.append("    private int ").append(buf.javaFieldName()).append("_len;\n");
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

    private void emitInitBuffersMethod() {
      useImport(IMPORT_ARRAYS);
      StringBuilder prev = activeInitBuf;
      InitContext prevCtx = initContext;
      activeInitBuf = initBuffersBuf;
      initContext = InitContext.CONSTRUCTOR;
      try {
        initLine(1, "private void _cblInitBuffers() {");
        for (RecordBuffer buf : wsAndFdBuffers) {
          initLine(2, "Arrays.fill(" + buf.javaFieldName() + ", _cblCtx.encoding().spaceByte());");
        }
        emitInitSectionBufferRoots(false);
        initLine(1, "}");
      } finally {
        activeInitBuf = prev;
        initContext = prevCtx;
      }
    }

    private void emitInitLocalStorageMethod() {
      if (!localStorageBuffers.isEmpty()) {
        useImport(IMPORT_ARRAYS);
      }
      StringBuilder prev = activeInitBuf;
      InitContext prevCtx = initContext;
      activeInitBuf = initLocalStorageBuf;
      initContext = InitContext.LOCAL_STORAGE;
      try {
        initLine(1, "private void _cblInitLocalStorage() {");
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
        emitInitSectionBufferRoots(true);
        for (ResolvedIndexName idx : localStorageIndexNames) {
          initLine(2, indexFieldExpr(idx) + " = 1;");
        }
        initLine(1, "}");
      } finally {
        activeInitBuf = prev;
        initContext = prevCtx;
      }
    }

    private void emitInitSectionBufferRoots(boolean localStorage) {
      List<ResolvedDataItem> fixedRoots = new ArrayList<>();
      List<ResolvedDataItem> dynamicRoots = new ArrayList<>();
      for (ResolvedDataItem root : symbols.rootItems()) {
        if (!root.isBufferBacked()
            || root.isRedefines()
            || !matchesInitSection(root, localStorage)) {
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
        Set<ResolvedDataItem> odoObjs = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ResolvedDataItem root : dynamicRoots) {
          collectOdoObjects(root, odoObjs);
        }
        Set<ResolvedDataItem> preInitialized = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ResolvedDataItem dep : odoObjs) {
          if (dep.isBufferBacked()
              && matchesInitSection(dep, localStorage)
              && dynamicRoots.contains(rootOf(dep))) {
            ResolvedDataItem initTarget = preInitTargetForOdoObject(dep);
            if (preInitialized.add(initTarget)) {
              emitInitBufferNodeBody(
                  initTarget, String.valueOf(initTarget.byteOffset()), 2, 0, false);
            }
          }
        }
        for (ResolvedDataItem root : dynamicRoots) {
          emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0, false);
        }
      }
    }

    private static boolean matchesInitSection(ResolvedDataItem item, boolean localStorage) {
      return localStorage ? item.isLocalStorage() : (!item.isLocalStorage() && !item.isLinkage());
    }

    private static ResolvedDataItem preInitTargetForOdoObject(ResolvedDataItem dep) {
      for (ResolvedDataItem curr = dep; curr != null; curr = curr.parent()) {
        if (curr.redefinesTarget() != null) {
          ResolvedDataItem base = curr.redefinesTarget();
          while (base.redefinesTarget() != null) {
            base = base.redefinesTarget();
          }
          return outermostValueAncestor(base);
        }
      }
      return outermostValueAncestor(dep);
    }

    private static ResolvedDataItem outermostValueAncestor(ResolvedDataItem dep) {
      ResolvedDataItem target = dep;
      for (ResolvedDataItem curr = dep.parent(); curr != null; curr = curr.parent()) {
        if (curr.ast().initialValue() != null) {
          target = curr;
        }
      }
      return target;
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

    static void collectOdoObjects(ResolvedDataItem item, Set<ResolvedDataItem> out) {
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

    String emitInitialValue(ResolvedDataItem item) {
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
        case HIGH_VALUE, LOW_VALUE ->
            throw new IllegalStateException(
                "Unexpected " + fig.kind() + " figurative for data division string width");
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

    String emitCollationInitExpr(String encodingExpr) {
      Alphabet alpha = program.resolvedCollatingAlphabet();
      if (alpha == null) {
        return "CblCollation.nativeFor(" + encodingExpr + ")";
      }
      return switch (alpha.kind()) {
        case STANDARD_1 -> "CblCollation.standard1()";
        case STANDARD_2 -> "CblCollation.standard2()";
        case NATIVE -> "CblCollation.nativeFor(" + encodingExpr + ")";
        case EBCDIC -> "CblCollation.ebcdic()";
        case CUSTOM -> {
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
              } else if ((range.start().isLowValue() || range.start().isHighValue())
                  && (range.end().isLowValue() || range.end().isHighValue())) {
                int from = range.start().isLowValue() ? 1 : 256;
                int to = range.end().isLowValue() ? 1 : 256;
                items.add("new CblCollation.OrdinalRange(" + from + ", " + to + ")");
              } else {
                items.add(
                    "new CblCollation.CharRange("
                        + emitAlphabetRangeCharExpr(range.start(), encodingExpr)
                        + ", "
                        + emitAlphabetRangeCharExpr(range.end(), encodingExpr)
                        + ")");
              }
            } else if (entry instanceof AlphabetEntry.AlsoItem also) {
              List<String> members = new ArrayList<>();
              for (AlphabetEntry.LiteralItem m : also.items()) {
                appendAlphabetLiteralEntries(m, members);
              }
              items.add(
                  "new CblCollation.Also(java.util.List.of(" + String.join(", ", members) + "))");
            }
          }
          yield "CblCollation.custom("
              + encodingExpr
              + ", java.util.List.of("
              + String.join(", ", items)
              + "))";
        }
      };
    }

    private static String emitAlphabetRangeCharExpr(
        AlphabetEntry.LiteralItem lit, String encodingExpr) {
      if (lit.isLowValue()) {
        return encodingExpr + ".decodeByte((byte) 0)";
      }
      if (lit.isHighValue()) {
        return encodingExpr + ".decodeByte((byte) 0xFF)";
      }
      return emitCharLiteral(lit.value().charAt(0));
    }

    private static void appendAlphabetLiteralEntries(
        AlphabetEntry.LiteralItem lit, List<String> out) {
      if (lit.isLowValue()) {
        out.add("new CblCollation.SingleOrdinal(1)");
        return;
      }
      if (lit.isHighValue()) {
        out.add("new CblCollation.SingleOrdinal(256)");
        return;
      }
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
        case CallStmt callStmt -> subprogramEmitter.emitCall(callStmt, indent);
        case CancelStmt cancelStmt -> {
          subprogramEmitter.emitCancel(cancelStmt, indent);
          yield false;
        }
      };
    }
  }
}
