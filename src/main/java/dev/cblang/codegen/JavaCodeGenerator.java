package dev.cblang.codegen;

import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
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
import dev.cblang.ast.WriteStmt;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.ControlFlowMode;
import dev.cblang.semantic.FileTable;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.OccursDimension;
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
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntConsumer;

public final class JavaCodeGenerator {
  static final String IMPORT_ARRAYS = "java.util.Arrays";
  static final String IMPORT_BIG_DECIMAL = "java.math.BigDecimal";
  static final String IMPORT_MATH_CONTEXT = "java.math.MathContext";
  static final String IMPORT_ROUNDING_MODE = "java.math.RoundingMode";
  static final String IMPORT_CBL_RUNTIME_CONTEXT = "dev.cblang.runtime.config.CblRuntimeContext";
  static final String IMPORT_CBL_DATA = "dev.cblang.runtime.data.CblData";
  static final String IMPORT_CBL_CODEC = "dev.cblang.runtime.data.CblCodec";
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

    final Set<String> imports = new TreeSet<>();

    boolean emittedStopRun = false;

    boolean emittedExitSection = false;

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
      this.program = program;
      this.packageName = packageName;
      this.symbols = program.symbols();
      this.procedures = program.procedures();
      this.files = program.files();
      this.mode = program.controlFlowMode();
    }

    GeneratedJava emit() {
      useImport(IMPORT_CBL_RUNTIME_CONTEXT);
      fieldsBuf.append("    private final CblRuntimeContext _cblCtx;\n");
      emitFields();
      if (mode == ControlFlowMode.DISPATCHER) {
        fieldsBuf.append("    private static final int _NEXT = -1;\n");
        fieldsBuf.append("    private static final int _STOP = -2;\n");
        if (procedures.hasExitSection()) {
          fieldsBuf.append("    private static final int _EXIT_SEC = -3;\n");
        }
      }

      boolean hasBuffers = !symbols.recordBuffers().isEmpty();
      if (hasBuffers) {
        emitInitBuffersMethod();
      }

      boolean hasFiles = !files.isEmpty();
      boolean hasInvokes = !program.resolvedInvokes().isEmpty();
      switch (mode) {
        case FLAT ->
            emitRunTryWrapper(
                false,
                hasInvokes,
                hasFiles,
                indent -> emitStatements(program.ast().statements(), indent));
        case STRUCTURED -> emitStructuredProcedures(hasFiles, hasInvokes);
        case DISPATCHER -> emitDispatcherProcedures(hasFiles, hasInvokes);
      }

      if (hasFiles) {
        useImport(IMPORT_CBL_FILE_SPEC);
        emitCloseAllMethod();
      }

      String className = program.javaClassName();
      StringBuilder out =
          new StringBuilder(
              fieldsBuf.length()
                  + bodyBuf.length()
                  + methodsBuf.length()
                  + initBuffersBuf.length()
                  + 512);
      if (!packageName.isEmpty()) {
        out.append("package ").append(packageName).append(";\n\n");
      }
      for (String imp : imports) {
        out.append("import ").append(imp).append(";\n");
      }
      if (!imports.isEmpty()) {
        out.append('\n');
      }
      if (usesRawTypes) {
        out.append("@SuppressWarnings({\"rawtypes\", \"unchecked\"})\n");
      }
      out.append("public class ").append(className).append(" {\n");
      if (!fieldsBuf.isEmpty()) {
        out.append(fieldsBuf).append('\n');
      }
      out.append("    public ").append(className).append("() {\n");
      out.append("        this(CblRuntimeContext.resolveDefault(")
          .append(className)
          .append(".class));\n");
      out.append("    }\n\n");
      out.append("    public ").append(className).append("(CblRuntimeContext context) {\n");
      out.append(
              "        this._cblCtx = context != null ? context : CblRuntimeContext.resolveDefault(")
          .append(className)
          .append(".class);\n");
      if (hasBuffers) {
        out.append("        _cblInitBuffers();\n");
      }
      if (hasFiles) {
        for (ResolvedFile file : files.files()) {
          out.append("        this.")
              .append(file.javaFieldName())
              .append(" = new CblFile(this._cblCtx, ")
              .append(FileIoInteropEmitter.emitCblFileSpecExpr(file))
              .append(", ")
              .append(file.recordBuffer().javaFieldName())
              .append(");\n");
        }
      }
      out.append("    }\n\n");
      out.append("    public void run() {\n");
      out.append(bodyBuf);
      out.append("    }\n\n");
      out.append("    public int getReturnCode() {\n");
      out.append("        return _cblCtx.returnCode();\n");
      out.append("    }\n");
      if (hasBuffers) {
        out.append('\n');
        out.append(initBuffersBuf);
      }
      if (!methodsBuf.isEmpty()) {
        out.append(methodsBuf);
      }
      out.append('\n');
      out.append("    public static void main(String[] args) {\n");
      out.append("        ")
          .append(className)
          .append(" program = new ")
          .append(className)
          .append("(CblRuntimeContext.fromMainArgs(args, ")
          .append(className)
          .append(".class));\n");
      out.append("        program.run();\n");
      out.append("        int rc = program.getReturnCode();\n");
      out.append("        if (rc != 0) {\n");
      out.append("            System.exit(rc);\n");
      out.append("        }\n");
      out.append("    }\n");
      out.append("}\n");
      return new GeneratedJava(packageName, className, out.toString());
    }

    private void emitCloseAllMethod() {
      StringBuilder prev = currentBuf;
      currentBuf = methodsBuf;
      methodsBuf.append('\n');
      line(1, "private void _cblCloseAll() {");
      for (ResolvedFile file : files.files()) {
        line(2, file.javaFieldName() + ".closeQuietly();");
      }
      line(1, "}");
      currentBuf = prev;
    }

    private void emitRunTryWrapper(
        boolean catchStop, boolean catchControlFlowSignal, boolean hasFiles, IntConsumer emitBody) {
      boolean catchAny = catchStop || catchControlFlowSignal;
      String catchType = null;
      if (catchControlFlowSignal) {
        useImport(IMPORT_CBL_CONTROL_FLOW_SIGNAL);
        catchType = "CblControlFlowSignal";
      } else if (catchStop) {
        useImport(IMPORT_CBL_STOP_RUN);
        catchType = "CblStopRun";
      }
      boolean wrapTry = catchAny || hasFiles;
      int baseIndent = wrapTry ? 3 : 2;
      if (wrapTry) {
        line(2, "try {");
      }
      emitBody.accept(baseIndent);
      if (catchAny && hasFiles) {
        line(2, "} catch (" + catchType + " _stop) {");
        line(3, "return;");
        line(2, "} finally {");
        line(3, "_cblCloseAll();");
        line(2, "}");
      } else if (catchAny) {
        line(2, "} catch (" + catchType + " _stop) {");
        line(3, "return;");
        line(2, "}");
      } else if (hasFiles) {
        line(2, "} finally {");
        line(3, "_cblCloseAll();");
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

    void initLine(int indent, String text) {
      initBuffersBuf.append("    ".repeat(indent)).append(text).append('\n');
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
      String expr = String.valueOf(item.byteOffset());
      List<OccursDimension> dims = item.dimensions();
      for (int i = 0; i < dims.size(); i++) {
        OccursDimension dim = dims.get(i);
        useImport(IMPORT_CBL_DATA);
        String subLong = emitSubscriptLongExpr(subscripts.get(i));
        String maxExpr = emitOccursLimitExpr(dim);
        String idxExpr = "CblData.idxCheck(" + subLong + ", " + maxExpr + ")";
        String term =
            dim.elementStride() == 1 ? idxExpr : "(" + idxExpr + " * " + dim.elementStride() + ")";
        expr = addOffsetExpr(expr, term);
      }
      return expr;
    }

    String emitOccursLimitExpr(OccursDimension dim) {
      if (dim.isVariable() && dim.dependingOnItem() != null) {
        String odoLong =
            emitReadAsLong(dim.dependingOnItem(), emitOffsetExpr(dim.dependingOnItem(), List.of()));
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
      return hasChildOdo(node);
    }

    static boolean hasChildOdo(ResolvedDataItem node) {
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
      return emitGroupEffectiveBodyLengthExpr(group);
    }

    private String emitGroupEffectiveBodyLengthExpr(ResolvedDataItem group) {
      ResolvedDataItem lastChild = null;
      for (ResolvedDataItem child : group.children()) {
        if (!child.isRedefines()) {
          lastChild = child;
        }
      }
      if (lastChild == null || !containsOdo(lastChild)) {
        return String.valueOf(group.byteLength());
      }
      int fixedPrefix = lastChild.byteOffset() - group.byteOffset();
      String tailExpr;
      if (lastChild.ast().occurs() != null) {
        OccursDimension dim = lastChild.dimensions().getLast();
        int stride = dim.elementStride();
        boolean childHasNestedOdo = lastChild.isGroup() && hasChildOdo(lastChild);
        if (dim.isVariable()) {
          String countExpr = emitOccursLimitExpr(dim);
          if (!childHasNestedOdo) {
            tailExpr = stride == 1 ? countExpr : "(" + countExpr + " * " + stride + ")";
          } else {
            String elemLen = emitGroupEffectiveBodyLengthExpr(lastChild);
            tailExpr =
                "(("
                    + countExpr
                    + ") <= 0 ? 0 : (((("
                    + countExpr
                    + ") - 1) * "
                    + stride
                    + ") + ("
                    + elemLen
                    + ")))";
          }
        } else {
          String elemLen = emitGroupEffectiveBodyLengthExpr(lastChild);
          int prefixElementsBytes = (dim.maxTimes() - 1) * stride;
          tailExpr =
              prefixElementsBytes == 0
                  ? elemLen
                  : "(" + prefixElementsBytes + " + (" + elemLen + "))";
        }
      } else {
        tailExpr = emitGroupEffectiveBodyLengthExpr(lastChild);
      }
      return fixedPrefix == 0 ? tailExpr : "(" + fixedPrefix + " + " + tailExpr + ")";
    }

    String emitRead(IdentifierRef ref) {
      ResolvedDataItem item = resolve(ref);
      if (ref.hasRefMod()) {
        useImport(IMPORT_CBL_STRING_OPS);
        String startExpr = emitSubscriptLongExpr(ref.refMod().start());
        String lenArg =
            ref.refMod().length() != null
                ? ", " + emitSubscriptLongExpr(ref.refMod().length())
                : "";
        if (!item.isBufferBacked()) {
          return "CblStringOps.refModGet(" + item.javaFieldName() + ", " + startExpr + lenArg + ")";
        }
        return "CblStringOps.refModGet("
            + item.recordBuffer().javaFieldName()
            + ", "
            + emitOffsetExpr(item, ref.subscripts())
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, false)
            + ", "
            + startExpr
            + lenArg
            + ")";
      }
      return emitReadAtOffset(item, emitOffsetExpr(item, ref.subscripts()));
    }

    String emitReadAtOffset(ResolvedDataItem item, String offExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "((long) _cblCtx.returnCode())";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return "_cblExceptionObject";
      }
      if (!item.isBufferBacked()) {
        return item.javaFieldName();
      }
      return emitBufferReadExpr(item, item.recordBuffer().javaFieldName(), offExpr);
    }

    String emitBufferReadExpr(ResolvedDataItem item, String buf, String offExpr) {
      if (item.isGroup() || item.isString()) {
        useImport(IMPORT_CBL_CODEC);
        return "CblCodec.getAlpha("
            + buf
            + ", "
            + offExpr
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, false)
            + ")";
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
          return item.javaFieldName()
              + " = CblStringOps.refModSet("
              + item.javaFieldName()
              + ", "
              + startExpr
              + lenArg
              + ", "
              + valExpr
              + ");";
        }
        return "CblStringOps.refModSet("
            + item.recordBuffer().javaFieldName()
            + ", "
            + emitOffsetExpr(item, ref.subscripts())
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, true)
            + ", "
            + startExpr
            + lenArg
            + ", "
            + valExpr
            + ");";
      }
      return emitWriteStmtAtOffset(item, emitOffsetExpr(item, ref.subscripts()), valExpr);
    }

    String emitWriteStmtAtOffset(ResolvedDataItem item, String offExpr, String valExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "_cblCtx.setReturnCode((int) (" + valExpr + "));";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return "_cblExceptionObject = " + valExpr + ";";
      }
      if (!item.isBufferBacked()) {
        return item.javaFieldName() + " = " + valExpr + ";";
      }
      String buf = item.recordBuffer().javaFieldName();
      if (item.isGroup() || item.isString()) {
        useImport(IMPORT_CBL_CODEC);
        return "CblCodec.putAlpha("
            + buf
            + ", "
            + offExpr
            + ", "
            + emitGroupEffectiveByteLengthExpr(item, true)
            + ", "
            + valExpr
            + ");";
      }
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
                + item.byteLength()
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
                + item.byteLength()
                + ", 0, "
                + unscaled
                + ");";
          }
          yield "CblCodec.putBinDec("
              + buf
              + ", "
              + offExpr
              + ", "
              + item.byteLength()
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

    private void emitFields() {
      if (program.usesExceptionObject()) {
        fieldsBuf.append("    private java.lang.Throwable _cblExceptionObject = null;\n");
      }
      for (ResolvedDataItem item : symbols.items()) {
        if (item.isBufferBacked()) {
          continue;
        }
        String type;
        if (item.isObjectRef()) {
          type = item.objectClassTypeName();
          String alias = item.ast().objectClassAlias();
          if (alias != null) {
            ResolvedClass rc = program.resolvedClasses().get(NamingUtil.canonicalCobolKey(alias));
            if (rc != null && rc.generic()) {
              usesRawTypes = true;
            }
          }
        } else {
          type = javaTypeName(item.javaType());
        }
        String init = emitInitialValue(item);
        fieldsBuf
            .append("    private ")
            .append(type)
            .append(' ')
            .append(item.javaFieldName())
            .append(" = ")
            .append(init)
            .append(";\n");
      }
      for (RecordBuffer buf : symbols.recordBuffers()) {
        fieldsBuf
            .append("    private final byte[] ")
            .append(buf.javaFieldName())
            .append(" = new byte[")
            .append(buf.byteLength())
            .append("];\n");
      }
      for (ResolvedIndexName idx : symbols.indexNames()) {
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
      initLine(1, "private void _cblInitBuffers() {");
      for (RecordBuffer buf : symbols.recordBuffers()) {
        initLine(2, "Arrays.fill(" + buf.javaFieldName() + ", (byte) 0x20);");
      }
      for (ResolvedDataItem root : symbols.rootItems()) {
        if (!root.isBufferBacked() || root.isRedefines()) {
          continue;
        }
        emitInitBufferNode(root, String.valueOf(root.byteOffset()), 2, 0);
      }
      initLine(1, "}");
    }

    private void emitInitBufferNode(
        ResolvedDataItem item, String offExpr, int indent, int loopDepth) {
      if (item.isRedefines()) {
        return;
      }
      if (item.ast().occurs() != null) {
        OccursDimension dim = item.dimensions().getLast();
        String idxVar = "_i" + loopDepth;
        initLine(
            indent,
            "for (int "
                + idxVar
                + " = 0; "
                + idxVar
                + " < "
                + dim.maxTimes()
                + "; "
                + idxVar
                + "++) {");
        String elemOff =
            addOffsetExpr(
                offExpr,
                dim.elementStride() == 1
                    ? idxVar
                    : "(" + idxVar + " * " + dim.elementStride() + ")");
        emitInitBufferNodeBody(item, elemOff, indent + 1, loopDepth + 1);
        initLine(indent, "}");
      } else {
        emitInitBufferNodeBody(item, offExpr, indent, loopDepth);
      }
    }

    private void emitInitBufferNodeBody(
        ResolvedDataItem item, String offExpr, int indent, int loopDepth) {
      Literal init = item.ast().initialValue();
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
          int relOff = child.byteOffset() - item.byteOffset();
          emitInitBufferNode(child, addOffset(offExpr, relOff), indent, loopDepth);
        }
        return;
      }
      // Elementary buffer-backed item: skip default/SPACE strings since buffer was filled with
      // 0x20.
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

    String emitFigurativeForWidth(FigurativeLiteral fig, int width) {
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

    String emitFigurativeSingleChar(FigurativeLiteral fig) {
      return switch (fig.kind()) {
        case SPACE -> "\" \"";
        case ZERO -> "\"0\"";
        case HIGH_VALUE -> "\"\\u00ff\"";
        case LOW_VALUE -> "\"\\u0000\"";
        case QUOTE -> "\"\\\"\"";
        case ALL -> CodegenHelpers.escapeJavaString(fig.allLiteral());
        case NULL -> throw new IllegalStateException("Unexpected NULL figurative for single char");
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
        return emitFigurativeForWidth(fig, width);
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
      };
    }
  }
}
