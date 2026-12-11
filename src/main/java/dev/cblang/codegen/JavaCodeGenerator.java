package dev.cblang.codegen;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DisplayTarget;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitKind;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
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
import dev.cblang.semantic.ResolvedAssign;
import dev.cblang.semantic.ResolvedClass;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedInvoke;
import dev.cblang.semantic.ResolvedRef;
import dev.cblang.semantic.SymbolTable;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class JavaCodeGenerator {
  private static final String IMPORT_ARRAYS = "java.util.Arrays";
  private static final String IMPORT_BIG_DECIMAL = "java.math.BigDecimal";
  private static final String IMPORT_MATH_CONTEXT = "java.math.MathContext";
  private static final String IMPORT_ROUNDING_MODE = "java.math.RoundingMode";
  private static final String IMPORT_CBL_RUNTIME_CONTEXT =
      "dev.cblang.runtime.config.CblRuntimeContext";
  private static final String IMPORT_CBL_DATA = "dev.cblang.runtime.data.CblData";
  private static final String IMPORT_CBL_CODEC = "dev.cblang.runtime.data.CblCodec";
  private static final String IMPORT_CBL_EDIT = "dev.cblang.runtime.data.CblEdit";
  private static final String IMPORT_CBL_STRING_OPS = "dev.cblang.runtime.data.CblStringOps";
  private static final String IMPORT_CBL_FUNCTIONS = "dev.cblang.runtime.data.CblFunctions";
  private static final String IMPORT_CBL_STOP_RUN = "dev.cblang.runtime.data.CblStopRun";
  private static final String IMPORT_CBL_EXIT_SECTION = "dev.cblang.runtime.data.CblExitSection";
  private static final String IMPORT_CBL_CONSOLE = "dev.cblang.runtime.io.CblConsole";
  private static final String IMPORT_CBL_FILE = "dev.cblang.runtime.io.CblFile";
  private static final String IMPORT_CBL_FILE_SPEC = "dev.cblang.runtime.io.CblFileSpec";
  private static final String IMPORT_CBL_OPEN_MODE = "dev.cblang.runtime.io.CblOpenMode";
  private static final String IMPORT_CBL_START_OP = "dev.cblang.runtime.io.CblStartOp";
  private static final String IMPORT_CBL_INTEROP = "dev.cblang.runtime.interop.CblInterop";
  private static final String IMPORT_CBL_INTEROP_EXCEPTION =
      "dev.cblang.runtime.interop.CblInteropException";
  private static final int DISPLAY_STRING_BUILDER_THRESHOLD = 32;
  private static final int SUM_ACCUMULATOR_THRESHOLD = 32;

  private JavaCodeGenerator() {}

  public static GeneratedJava generate(AnalyzedProgram program) {
    return generate(program, "");
  }

  public static GeneratedJava generate(AnalyzedProgram program, String packageName) {
    Objects.requireNonNull(program, "program");
    Objects.requireNonNull(packageName, "packageName");
    return new Emitter(program, packageName).emit();
  }

  private static final class Emitter {
    private final AnalyzedProgram program;
    private final String packageName;
    private final SymbolTable symbols;
    private final ProcedureTable procedures;
    private final FileTable files;
    private final ControlFlowMode mode;
    private final Set<String> imports = new TreeSet<>();
    private boolean emittedStopRun = false;
    private boolean emittedExitSection = false;
    private boolean usesRawTypes = false;
    private final StringBuilder fieldsBuf = new StringBuilder();
    private final StringBuilder bodyBuf = new StringBuilder();
    private final StringBuilder methodsBuf = new StringBuilder();
    private final StringBuilder initBuffersBuf = new StringBuilder();
    private StringBuilder currentBuf = bodyBuf;
    private int tempCounter = 0;
    private int perfLabelCounter = 0;
    private final Deque<PerfFrame> perfFrames = new ArrayDeque<>();

    private static final class PerfFrame {
      final String exitStmt;
      final String cycleStmt;
      boolean emittedExit;
      boolean emittedCycle;

      PerfFrame(String exitStmt, String cycleStmt) {
        this.exitStmt = exitStmt;
        this.cycleStmt = cycleStmt;
      }
    }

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
      fieldsBuf.append("    private int _cblReturnCode = 0;\n");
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
        line(2, "_cblInitBuffers();");
        emitInitBuffersMethod();
      }

      boolean hasFiles = !files.isEmpty();
      switch (mode) {
        case FLAT -> {
          if (hasFiles) {
            line(2, "try {");
            emitStatements(program.ast().statements(), 3);
            line(2, "} finally {");
            line(3, "_cblCloseAll();");
            line(2, "}");
          } else {
            emitStatements(program.ast().statements(), 2);
          }
        }
        case STRUCTURED -> emitStructuredProcedures(hasFiles);
        case DISPATCHER -> emitDispatcherProcedures(hasFiles);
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
      out.append("        this(CblRuntimeContext.resolveDefault());\n");
      out.append("    }\n\n");
      out.append("    public ").append(className).append("(CblRuntimeContext context) {\n");
      out.append(
          "        this._cblCtx = context != null ? context : CblRuntimeContext.resolveDefault();\n");
      if (hasFiles) {
        for (ResolvedFile file : files.files()) {
          out.append("        this.")
              .append(file.javaFieldName())
              .append(" = new CblFile(this._cblCtx, ")
              .append(emitCblFileSpecExpr(file))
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
      out.append("        return _cblReturnCode;\n");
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
          .append("(CblRuntimeContext.fromMainArgs(args));\n");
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

    private void emitStructuredProcedures(boolean hasFiles) {
      // Emit all procedure unit methods first so we know whether CblStopRun / CblExitSection
      // are actually reachable before emitting run().
      currentBuf = methodsBuf;
      for (ProcedureTable.ProcedureUnit unit : procedures.units()) {
        methodsBuf.append('\n');
        line(1, "private void " + unit.javaMethodName() + "() {");
        emitStatements(unit.statements(), 2);
        line(1, "}");
      }
      currentBuf = bodyBuf;

      boolean catchStop = emittedStopRun;
      boolean wrapTry = catchStop || hasFiles;
      int baseIndent = wrapTry ? 3 : 2;
      if (wrapTry) {
        line(2, "try {");
      }
      emitStructuredCallRange(0, procedures.units().size() - 1, baseIndent);
      if (catchStop && hasFiles) {
        line(2, "} catch (CblStopRun _stop) {");
        line(3, "return;");
        line(2, "} finally {");
        line(3, "_cblCloseAll();");
        line(2, "}");
      } else if (catchStop) {
        line(2, "} catch (CblStopRun _stop) {");
        line(3, "return;");
        line(2, "}");
      } else if (hasFiles) {
        line(2, "} finally {");
        line(3, "_cblCloseAll();");
        line(2, "}");
      }
    }

    private void emitStructuredCallRange(int startPc, int endPc, int indent) {
      List<ProcedureTable.ProcedureUnit> units = procedures.units();
      boolean wrapSections =
          procedures.hasExitSection() && (currentBuf != bodyBuf || emittedExitSection);
      int pc = startPc;
      while (pc <= endPc) {
        ProcedureTable.ProcedureUnit unit = units.get(pc);
        int secIdx = unit.sectionIndex();
        if (wrapSections && secIdx >= 0) {
          useImport(IMPORT_CBL_EXIT_SECTION);
          emittedExitSection = true;
          line(indent, "try {");
          while (pc <= endPc && units.get(pc).sectionIndex() == secIdx) {
            line(indent + 1, units.get(pc).javaMethodName() + "();");
            pc++;
          }
          line(indent, "} catch (CblExitSection _ex) {}");
        } else {
          line(indent, unit.javaMethodName() + "();");
          pc++;
        }
      }
    }

    private void emitDispatcherProcedures(boolean hasFiles) {
      List<ProcedureTable.ProcedureUnit> units = procedures.units();
      currentBuf = methodsBuf;
      for (ProcedureTable.ProcedureUnit unit : units) {
        methodsBuf.append('\n');
        line(1, "private int " + unit.javaMethodName() + "() {");
        boolean terminated = emitStatements(unit.statements(), 2);
        if (!terminated) {
          line(2, "return _NEXT;");
        }
        line(1, "}");
      }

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
        line(3, "if (res == _EXIT_SEC) {");
        line(4, "int secEnd = _cblSecEnd(cur);");
        line(4, "if (secEnd < 0 || secEnd >= endPc) {");
        line(5, "return _NEXT;");
        line(4, "}");
        line(4, "pc = secEnd + 1;");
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
        line(1, "private static int _cblSecEnd(int pc) {");
        line(2, "return switch (pc) {");
        for (ProcedureTable.ResolvedSection sec : procedures.sections()) {
          StringBuilder cases = new StringBuilder();
          for (int p = sec.startPc(); p <= sec.endPc(); p++) {
            if (!cases.isEmpty()) {
              cases.append(", ");
            }
            cases.append(p);
          }
          line(3, "case " + cases + " -> " + sec.endPc() + ";");
        }
        line(3, "default -> -1;");
        line(2, "};");
        line(1, "}");
      }

      currentBuf = bodyBuf;
      if (!units.isEmpty()) {
        if (hasFiles) {
          line(2, "try {");
          line(3, "_cblExec(0, " + (units.size() - 1) + ");");
          line(2, "} finally {");
          line(3, "_cblCloseAll();");
          line(2, "}");
        } else {
          line(2, "_cblExec(0, " + (units.size() - 1) + ");");
        }
      }
    }

    private void useImport(String fqn) {
      imports.add(fqn);
    }

    private String nextTemp() {
      // NamingUtil field names start with [a-z] or _[0-9], so _tmpN is disjoint from every COBOL
      // field.
      return "_tmp" + (tempCounter++);
    }

    private String nextPerfLabel(String prefix) {
      return prefix + (perfLabelCounter++);
    }

    private void line(int indent, String text) {
      currentBuf.append("    ".repeat(indent)).append(text).append('\n');
    }

    private void initLine(int indent, String text) {
      initBuffersBuf.append("    ".repeat(indent)).append(text).append('\n');
    }

    private String javaTypeName(JavaTypeKind kind) {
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

    private ResolvedRef resolveRef(IdentifierRef ref) {
      ResolvedRef found = program.resolve(ref);
      if (found == null) {
        throw new IllegalArgumentException("Unresolved identifier: " + ref.name());
      }
      return found;
    }

    private ResolvedDataItem resolve(IdentifierRef ref) {
      ResolvedRef found = resolveRef(ref);
      if (found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
        return item;
      }
      throw new IllegalArgumentException("Expected data item: " + ref.name());
    }

    private ResolvedDataItem resolveNumeric(IdentifierRef ref) {
      ResolvedDataItem item = resolve(ref);
      if (!item.isNumeric()) {
        throw new IllegalArgumentException("Expected numeric data item: " + ref.name());
      }
      return item;
    }

    private record ResolvedTarget(IdentifierRef ref, ResolvedDataItem item, boolean rounded) {}

    private List<ResolvedTarget> resolveArithmeticTargets(List<ArithmeticTarget> targets) {
      List<ResolvedTarget> result = new ArrayList<>(targets.size());
      for (ArithmeticTarget target : targets) {
        result.add(
            new ResolvedTarget(target.target(), resolveNumeric(target.target()), target.rounded()));
      }
      return result;
    }

    private List<ResolvedTarget> resolveOperandTargets(
        List<Operand> operands, List<Boolean> roundedFlags) {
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

    // --- Storage-aware byte-offset, read, and write helpers ---

    private static String addOffset(String baseExpr, int delta) {
      if (delta == 0) {
        return baseExpr;
      }
      if (baseExpr.equals("0")) {
        return String.valueOf(delta);
      }
      return baseExpr + " + " + delta;
    }

    private static String addOffsetExpr(String baseExpr, String deltaExpr) {
      if (baseExpr.equals("0")) {
        return deltaExpr;
      }
      return baseExpr + " + " + deltaExpr;
    }

    private String emitOffsetExpr(ResolvedDataItem item, List<Expr> subscripts) {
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

    private String emitOccursLimitExpr(OccursDimension dim) {
      if (dim.isVariable() && dim.dependingOnItem() != null) {
        String odoLong =
            emitReadAsLong(dim.dependingOnItem(), emitOffsetExpr(dim.dependingOnItem(), List.of()));
        return "(int) Math.min(Math.max(" + odoLong + ", 0L), " + dim.maxTimes() + "L)";
      }
      return String.valueOf(dim.maxTimes());
    }

    private String emitSubscriptLongExpr(Expr expr) {
      String exact = tryEmitExactLong(expr);
      if (exact != null) {
        return exact;
      }
      if (exprContainsFloatingPoint(expr)) {
        return "((long) (" + emitDoubleExpr(expr) + "))";
      }
      return emitBigDecimalExpr(expr).concat(".longValue()");
    }

    private String emitReadAsLong(ResolvedDataItem item, String offExpr) {
      String read = emitReadAtOffset(item, offExpr);
      return switch (item.javaType()) {
        case LONG -> read;
        case INT -> "((long) " + read + ")";
        case BIG_DECIMAL -> read + ".longValue()";
        case FLOAT, DOUBLE -> "((long) " + read + ")";
        case STRING, OBJECT_REF ->
            throw new IllegalArgumentException("Expected numeric item: " + item.cobolName());
      };
    }

    private String emitRead(IdentifierRef ref) {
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
            + item.byteLength()
            + ", "
            + startExpr
            + lenArg
            + ")";
      }
      return emitReadAtOffset(item, emitOffsetExpr(item, ref.subscripts()));
    }

    private String emitReadAtOffset(ResolvedDataItem item, String offExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "((long) _cblReturnCode)";
      }
      if (item == SymbolTable.EXCEPTION_OBJECT_ITEM) {
        return "_cblExceptionObject";
      }
      if (!item.isBufferBacked()) {
        return item.javaFieldName();
      }
      String buf = item.recordBuffer().javaFieldName();
      if (item.isGroup() || item.isString()) {
        useImport(IMPORT_CBL_CODEC);
        return "CblCodec.getAlpha(" + buf + ", " + offExpr + ", " + item.byteLength() + ")";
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
            yield pScale > 0
                ? raw + ".movePointRight(" + pScale + ")"
                : raw + ".movePointLeft(" + (storageDigits - pScale) + ")";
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
            yield pScale > 0
                ? raw + ".movePointRight(" + pScale + ")"
                : raw + ".movePointLeft(" + (storageDigits - pScale) + ")";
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
                  + item.byteLength()
                  + ", "
                  + item.signed()
                  + ")";
          if (item.javaType() == JavaTypeKind.LONG) {
            yield pScale > 0
                ? "(" + binCall + " * " + CodegenHelpers.pow10Long(pScale) + "L)"
                : binCall;
          }
          useImport(IMPORT_BIG_DECIMAL);
          if (pScale > 0) {
            yield "BigDecimal.valueOf(" + binCall + ").movePointRight(" + pScale + ")";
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

    private String emitWriteStmt(IdentifierRef ref, String valExpr) {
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
            + item.byteLength()
            + ", "
            + startExpr
            + lenArg
            + ", "
            + valExpr
            + ");";
      }
      return emitWriteStmtAtOffset(item, emitOffsetExpr(item, ref.subscripts()), valExpr);
    }

    private String emitWriteStmtAtOffset(ResolvedDataItem item, String offExpr, String valExpr) {
      if (item == SymbolTable.RETURN_CODE_ITEM) {
        return "_cblReturnCode = (int) (" + valExpr + ");";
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
            + item.byteLength()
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
            String unscaled =
                pScale > 0
                    ? "(" + valExpr + ").movePointLeft(" + pScale + ")"
                    : "(" + valExpr + ").movePointRight(" + (storageDigits - pScale) + ")";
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
            String unscaled =
                pScale > 0
                    ? "(" + valExpr + ").movePointLeft(" + pScale + ")"
                    : "(" + valExpr + ").movePointRight(" + (storageDigits - pScale) + ")";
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
          if (pScale > 0) {
            yield "CblCodec.putBinDec("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.byteLength()
                + ", 0, ("
                + valExpr
                + ").movePointLeft("
                + pScale
                + "));";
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

    // --- WORKING-STORAGE fields & _cblInitBuffers() ---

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
              useImport(IMPORT_CBL_DATA);
              yield "CblData.fixScaledLong("
                  + num.value().longValue()
                  + "L, "
                  + item.storageDigits()
                  + ", "
                  + item.scalingPositions()
                  + ", "
                  + item.signed()
                  + ")";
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

    private String emitFigurativeForWidth(FigurativeLiteral fig, int width) {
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

    private String emitFigurativeSingleChar(FigurativeLiteral fig) {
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
        return CodegenHelpers.fitStringLiteralExpr(str.value(), width);
      }
      throw new IllegalArgumentException("Incompatible VALUE for STRING item: " + item.cobolName());
    }

    private static boolean isZeroFigurative(Literal lit) {
      return lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO;
    }

    // --- Statements & JLS 14.22 definite termination ---

    private boolean emitStatements(List<Statement> statements, int indent) {
      for (Statement stmt : statements) {
        if (emitStatement(stmt, indent)) {
          // Omit dead statements in the same block to avoid javac unreachable-statement errors
          // and avoid pulling in helpers/imports from dead code.
          return true;
        }
      }
      return false;
    }

    private boolean emitStatement(Statement stmt, int indent) {
      return switch (stmt) {
        case DisplayStmt display -> {
          emitDisplay(display, indent);
          yield false;
        }
        case MoveStmt move -> {
          emitMove(move, indent);
          yield false;
        }
        case AddStmt add -> emitAdd(add, indent);
        case SubtractStmt sub -> emitSubtract(sub, indent);
        case MultiplyStmt mul -> emitMultiply(mul, indent);
        case DivideStmt div -> emitDivide(div, indent);
        case ComputeStmt compute -> emitCompute(compute, indent);
        case IfStmt ifStmt -> emitIf(ifStmt, indent);
        case StopRunStmt stopRunStmt -> emitStopRun(stopRunStmt, indent);
        case ContinueStmt ignored -> false;
        case AcceptStmt accept -> {
          emitAccept(accept, indent);
          yield false;
        }
        case SetStmt setStmt -> {
          emitSet(setStmt, indent);
          yield false;
        }
        case InitializeStmt initStmt -> {
          emitInitialize(initStmt, indent);
          yield false;
        }
        case PerformStmt performStmt -> emitPerform(performStmt, indent);
        case GoToStmt goToStmt -> emitGoTo(goToStmt, indent);
        case ExitStmt exitStmt -> emitExit(exitStmt, indent);
        case EvaluateStmt evaluateStmt -> emitEvaluate(evaluateStmt, indent);
        case OpenStmt openStmt -> {
          emitOpen(openStmt, indent);
          yield false;
        }
        case CloseStmt closeStmt -> {
          emitClose(closeStmt, indent);
          yield false;
        }
        case ReadStmt readStmt -> emitReadStmt(readStmt, indent);
        case WriteStmt writeStmt -> emitWrite(writeStmt, indent);
        case RewriteStmt rewriteStmt -> emitRewrite(rewriteStmt, indent);
        case StartStmt startStmt -> emitStart(startStmt, indent);
        case DeleteStmt deleteStmt -> emitDelete(deleteStmt, indent);
        case StringStmt stringStmt -> emitString(stringStmt, indent);
        case UnstringStmt unstringStmt -> emitUnstring(unstringStmt, indent);
        case InspectStmt inspectStmt -> {
          emitInspect(inspectStmt, indent);
          yield false;
        }
        case SearchStmt searchStmt -> emitSearch(searchStmt, indent);
        case InvokeStmt invokeStmt -> emitInvoke(invokeStmt, indent);
      };
    }

    // --- OO COBOL INVOKE statement ---

    private boolean emitInvoke(InvokeStmt stmt, int indent) {
      ResolvedInvoke resolved = program.resolvedInvoke(stmt);
      if (resolved == null) {
        return false;
      }
      if (resolved.usesRawTypes()) {
        usesRawTypes = true;
      }
      if (stmt.hasExceptionHandlers()) {
        useImport(IMPORT_CBL_STOP_RUN);
        useImport(IMPORT_CBL_EXIT_SECTION);
        String okVar = nextTemp();
        String exVar = nextTemp();
        String srVar = nextTemp();
        String esVar = nextTemp();
        line(indent, "boolean " + okVar + " = false;");
        line(indent, "try {");
        emitInvokeBody(stmt, resolved, indent + 1);
        line(indent + 1, okVar + " = true;");
        line(indent, "} catch (Throwable " + exVar + ") {");
        line(indent + 1, "if (" + exVar + " instanceof CblStopRun " + srVar + ") {");
        line(indent + 2, "throw " + srVar + ";");
        line(indent + 1, "}");
        line(indent + 1, "if (" + exVar + " instanceof CblExitSection " + esVar + ") {");
        line(indent + 2, "throw " + esVar + ";");
        line(indent + 1, "}");
        if (program.usesExceptionObject()) {
          line(indent + 1, "_cblExceptionObject = " + exVar + ";");
        }
        line(indent, "}");

        boolean hasOn = !stmt.onException().isEmpty();
        boolean hasNotOn = !stmt.notOnException().isEmpty();
        if (hasOn && hasNotOn) {
          line(indent, "if (" + okVar + ") {");
          boolean notTerm = emitStatements(stmt.notOnException(), indent + 1);
          line(indent, "} else {");
          boolean onTerm = emitStatements(stmt.onException(), indent + 1);
          line(indent, "}");
          return notTerm && onTerm;
        } else if (hasOn) {
          line(indent, "if (!" + okVar + ") {");
          emitStatements(stmt.onException(), indent + 1);
          line(indent, "}");
          return false;
        } else {
          line(indent, "if (" + okVar + ") {");
          emitStatements(stmt.notOnException(), indent + 1);
          line(indent, "}");
          return false;
        }
      }

      if (!resolved.throwsCheckedException()) {
        emitInvokeBody(stmt, resolved, indent);
        return false;
      }

      useImport(IMPORT_CBL_INTEROP_EXCEPTION);
      String reVar = nextTemp();
      line(indent, "try {");
      emitInvokeBody(stmt, resolved, indent + 1);
      line(indent, "} catch (RuntimeException " + reVar + ") {");
      line(indent + 1, "throw " + reVar + ";");
      if (resolved.throwsThrowable()) {
        String errVar = nextTemp();
        String thVar = nextTemp();
        line(indent, "} catch (Error " + errVar + ") {");
        line(indent + 1, "throw " + errVar + ";");
        line(indent, "} catch (Throwable " + thVar + ") {");
        line(indent + 1, "throw new CblInteropException(" + thVar + ");");
      } else {
        String chVar = nextTemp();
        line(indent, "} catch (Exception " + chVar + ") {");
        line(indent + 1, "throw new CblInteropException(" + chVar + ");");
      }
      line(indent, "}");
      return false;
    }

    private void emitInvokeBody(InvokeStmt stmt, ResolvedInvoke resolved, int indent) {
      List<String> argExprs = new ArrayList<>(resolved.args().size());
      List<String> copyBackStmts = new ArrayList<>();

      for (ResolvedInvoke.ResolvedInvokeArg rArg : resolved.args()) {
        if (rArg.copyBackBytes()) {
          IdentifierRef idRef = (IdentifierRef) rArg.astArg().operand();
          ResolvedDataItem item = resolve(idRef);
          useImport(IMPORT_CBL_INTEROP);
          String arrVar = nextTemp();
          if (item.isBufferBacked()) {
            String offVar = nextTemp();
            line(indent, "int " + offVar + " = " + emitOffsetExpr(item, idRef.subscripts()) + ";");
            line(
                indent,
                "byte[] "
                    + arrVar
                    + " = CblInterop.sliceBytes("
                    + item.recordBuffer().javaFieldName()
                    + ", "
                    + offVar
                    + ", "
                    + item.byteLength()
                    + ");");
            copyBackStmts.add(
                "CblInterop.copyBackBytes("
                    + arrVar
                    + ", "
                    + item.recordBuffer().javaFieldName()
                    + ", "
                    + offVar
                    + ", "
                    + item.byteLength()
                    + ");");
          } else {
            line(
                indent,
                "byte[] " + arrVar + " = CblInterop.stringToBytes(" + emitRead(idRef) + ");");
            useImport(IMPORT_CBL_DATA);
            copyBackStmts.add(
                emitWriteStmt(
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

      String joinedArgs = String.join(", ", argExprs);
      String callExpr =
          switch (resolved.kind()) {
            case CONSTRUCTOR -> "new " + resolved.ownerJavaTypeName() + "(" + joinedArgs + ")";
            case STATIC_METHOD ->
                resolved.ownerJavaTypeName() + "." + resolved.methodName() + "(" + joinedArgs + ")";
            case INSTANCE_METHOD ->
                emitRead(stmt.target()) + "." + resolved.methodName() + "(" + joinedArgs + ")";
          };

      if (stmt.returningTarget() != null) {
        String retVar = nextTemp();
        line(indent, resolved.returnJavaTypeName() + " " + retVar + " = " + callExpr + ";");
        for (String cb : copyBackStmts) {
          line(indent, cb);
        }
        emitInvokeReturnAssign(stmt.returningTarget(), resolved, retVar, indent);
      } else {
        line(indent, callExpr + ";");
        for (String cb : copyBackStmts) {
          line(indent, cb);
        }
      }
    }

    private String emitInvokeArgExpr(ResolvedInvoke.ResolvedInvokeArg rArg) {
      Operand op = rArg.astArg().operand();
      return switch (rArg.marshalKind()) {
        case VOID -> throw new IllegalStateException("VOID argument marshalKind");
        case NULL -> "((" + rArg.targetJavaTypeName() + ") null)";
        case OBJECT_REF -> emitRead((IdentifierRef) op);
        case STRING, CHAR_SEQUENCE -> emitOperandAsString(op);
        case BYTES_FROM_GROUP -> {
          useImport(IMPORT_CBL_INTEROP);
          IdentifierRef idRef = (IdentifierRef) op;
          ResolvedDataItem item = resolve(idRef);
          if (item.isBufferBacked()) {
            yield "CblInterop.sliceBytes("
                + item.recordBuffer().javaFieldName()
                + ", "
                + emitOffsetExpr(item, idRef.subscripts())
                + ", "
                + item.byteLength()
                + ")";
          }
          yield "CblInterop.stringToBytes(" + emitRead(idRef) + ")";
        }
        case BYTES_FROM_ALPHA -> {
          useImport(IMPORT_CBL_INTEROP);
          yield "CblInterop.stringToBytes(" + emitOperandAsString(op) + ")";
        }
        case BYTE -> "((byte) (" + emitOperandAsLong(op) + "))";
        case SHORT -> "((short) (" + emitOperandAsLong(op) + "))";
        case INT -> "((int) (" + emitOperandAsLong(op) + "))";
        case LONG -> emitOperandAsLong(op);
        case BOOLEAN -> {
          useImport(IMPORT_CBL_INTEROP);
          if (isOperandBigDecimal(op)) {
            yield "CblInterop.toBoolean(" + emitOperandAsBigDecimal(op) + ")";
          }
          yield "CblInterop.toBoolean(" + emitOperandAsLong(op) + ")";
        }
        case FLOAT -> "((float) (" + emitOperandAsDouble(op) + "))";
        case DOUBLE -> emitOperandAsDouble(op);
        case BIG_DECIMAL -> emitOperandAsBigDecimal(op);
      };
    }

    private boolean isOperandBigDecimal(Operand op) {
      if (op instanceof IdentifierRef ref && !ref.hasRefMod()) {
        ResolvedRef resolved = resolveRef(ref);
        return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && item.javaType() == JavaTypeKind.BIG_DECIMAL;
      }
      return false;
    }

    private String emitOperandAsString(Operand op) {
      return switch (op) {
        case IdentifierRef ref -> emitRead(ref);
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case FigurativeLiteral fig -> emitFigurativeSingleChar(fig);
        case FunctionCall fn -> emitAlphaFunctionCall(fn);
        case NumericLiteral num -> CodegenHelpers.escapeJavaString(num.raw());
      };
    }

    private String emitOperandAsLong(Operand op) {
      String exact = tryEmitExactLong(new OperandExpr(op, op.span()));
      if (exact != null) {
        return exact;
      }
      if (op instanceof IdentifierRef ref && !ref.hasRefMod()) {
        ResolvedDataItem item = resolve(ref);
        if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
          return emitRead(ref) + ".longValue()";
        }
        if (item.isFloatingPoint()) {
          return "((long) (" + emitRead(ref) + "))";
        }
      }
      return emitBigDecimalExpr(new OperandExpr(op, op.span())) + ".longValue()";
    }

    private String emitOperandAsDouble(Operand op) {
      return emitDoubleExpr(new OperandExpr(op, op.span()));
    }

    private String emitOperandAsBigDecimal(Operand op) {
      return emitBigDecimalExpr(new OperandExpr(op, op.span()));
    }

    private void emitInvokeReturnAssign(
        IdentifierRef targetRef, ResolvedInvoke resolved, String retVar, int indent) {
      ResolvedDataItem target = resolve(targetRef);
      if (target.isObjectRef()) {
        line(indent, emitWriteStmt(targetRef, retVar));
        return;
      }
      if (target.isGroup() || target.isString()) {
        String strExpr =
            switch (resolved.returnMarshalKind()) {
              case STRING -> "(" + retVar + " == null ? \"\" : " + retVar + ")";
              case CHAR_SEQUENCE -> {
                useImport(IMPORT_CBL_INTEROP);
                yield "CblInterop.toStringOrEmpty(" + retVar + ")";
              }
              case BYTES_FROM_GROUP, BYTES_FROM_ALPHA -> {
                useImport(IMPORT_CBL_INTEROP);
                yield "CblInterop.bytesToString(" + retVar + ")";
              }
              default -> throw new IllegalStateException("Unexpected string return marshal");
            };
        if (target.isGroup()
            && resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.BYTES_FROM_GROUP
            && target.isBufferBacked()) {
          useImport(IMPORT_CBL_INTEROP);
          line(
              indent,
              "CblInterop.copyBackBytes("
                  + retVar
                  + ", "
                  + target.recordBuffer().javaFieldName()
                  + ", "
                  + emitOffsetExpr(target, targetRef.subscripts())
                  + ", "
                  + target.byteLength()
                  + ");");
          return;
        }
        useImport(IMPORT_CBL_DATA);
        String fixed =
            target.isJustifiedRight()
                ? "CblData.fixAlphaRight(" + strExpr + ", " + target.length() + ")"
                : "CblData.fixAlpha(" + strExpr + ", " + target.length() + ")";
        line(indent, emitWriteStmt(targetRef, fixed));
        return;
      }

      // Numeric or USAGE INDEX target
      boolean boxed = resolved.returnBoxed();
      switch (resolved.returnMarshalKind()) {
        case BOOLEAN -> {
          useImport(IMPORT_CBL_INTEROP);
          String longVal = "CblInterop.fromBoolean(" + retVar + ")";
          assignNumericFromLong(targetRef, target, longVal, indent);
        }
        case BYTE, SHORT, INT, LONG -> {
          String longVal;
          if (boxed) {
            useImport(IMPORT_CBL_INTEROP);
            longVal = "CblInterop.unboxLong(" + retVar + ")";
          } else {
            longVal =
                resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.LONG
                    ? retVar
                    : "((long) " + retVar + ")";
          }
          assignNumericFromLong(targetRef, target, longVal, indent);
        }
        case FLOAT, DOUBLE -> {
          String dblVal;
          if (boxed) {
            useImport(IMPORT_CBL_INTEROP);
            dblVal =
                resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.FLOAT
                    ? "((double) CblInterop.unboxFloat(" + retVar + "))"
                    : "CblInterop.unboxDouble(" + retVar + ")";
          } else {
            dblVal =
                resolved.returnMarshalKind() == ResolvedInvoke.MarshalKind.DOUBLE
                    ? retVar
                    : "((double) " + retVar + ")";
          }
          if (target.javaType() == JavaTypeKind.FLOAT) {
            line(indent, emitWriteStmt(targetRef, "((float) (" + dblVal + "))"));
          } else if (target.javaType() == JavaTypeKind.DOUBLE) {
            line(indent, emitWriteStmt(targetRef, dblVal));
          } else {
            useImport(IMPORT_BIG_DECIMAL);
            assignFromBigDecimal(
                targetRef,
                target,
                "BigDecimal.valueOf(" + dblVal + ")",
                false,
                null,
                false,
                indent);
          }
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_INTEROP);
          useImport(IMPORT_BIG_DECIMAL);
          String decVal = "CblInterop.nonNullDec(" + retVar + ")";
          assignFromBigDecimal(targetRef, target, decVal, false, null, false, indent);
        }
        default -> throw new IllegalStateException("Unexpected numeric return marshal");
      }
    }

    private void assignNumericFromLong(
        IdentifierRef targetRef, ResolvedDataItem target, String longExpr, int indent) {
      if (target.isUsageIndex()) {
        line(indent, emitWriteStmt(targetRef, "((int) (" + longExpr + "))"));
        return;
      }
      if (target.javaType() == JavaTypeKind.LONG) {
        useImport(IMPORT_CBL_DATA);
        if (target.isComp5()) {
          line(
              indent,
              emitWriteStmt(
                  targetRef,
                  "CblData.fixComp5Long("
                      + longExpr
                      + ", "
                      + target.comp5ByteWidth()
                      + ", "
                      + target.signed()
                      + ")"));
        } else {
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          line(
              indent,
              emitWriteStmt(
                  targetRef,
                  "CblData.fixLong(" + longExpr + ", " + mod + "L, " + target.signed() + ")"));
        }
      } else if (target.javaType() == JavaTypeKind.FLOAT) {
        line(indent, emitWriteStmt(targetRef, "((float) (" + longExpr + "))"));
      } else if (target.javaType() == JavaTypeKind.DOUBLE) {
        line(indent, emitWriteStmt(targetRef, "((double) (" + longExpr + "))"));
      } else {
        useImport(IMPORT_BIG_DECIMAL);
        assignFromBigDecimal(
            targetRef, target, "BigDecimal.valueOf(" + longExpr + ")", false, null, false, indent);
      }
    }

    // --- File I/O statements ---

    private void emitSetFileStatus(ResolvedFile file, String statusExpr, int indent) {
      ResolvedDataItem statusItem = file.fileStatus();
      if (statusItem == null) {
        return;
      }
      String offExpr = statusItem.isBufferBacked() ? emitOffsetExpr(statusItem, List.of()) : null;
      if (statusItem.isString()) {
        line(indent, emitWriteStmtAtOffset(statusItem, offExpr, statusExpr));
      } else if (statusItem.javaType() == JavaTypeKind.LONG) {
        line(
            indent,
            emitWriteStmtAtOffset(statusItem, offExpr, "Long.parseLong(" + statusExpr + ")"));
      } else {
        useImport(IMPORT_BIG_DECIMAL);
        line(
            indent,
            emitWriteStmtAtOffset(statusItem, offExpr, "new BigDecimal(" + statusExpr + ")"));
      }
    }

    private void emitOpen(OpenStmt stmt, int indent) {
      useImport(IMPORT_CBL_OPEN_MODE);
      for (OpenStmt.OpenEntry entry : stmt.entries()) {
        ResolvedFile file = files.lookupFile(entry.fileName());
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
            String offExpr = item.isBufferBacked() ? emitOffsetExpr(item, List.of()) : null;
            targetExpr = emitReadAtOffset(item, offExpr);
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
          line(indent, call + ";");
        }
      }
    }

    private void emitClose(CloseStmt stmt, int indent) {
      for (CloseStmt.CloseEntry entry : stmt.entries()) {
        ResolvedFile file = files.lookupFile(entry.fileName());
        String call = file.javaFieldName() + ".close()";
        if (file.fileStatus() != null) {
          emitSetFileStatus(file, call, indent);
        } else {
          line(indent, call + ";");
        }
      }
    }

    private static String emitCblFileSpecExpr(ResolvedFile file) {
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
      String offExpr = item.isBufferBacked() ? emitOffsetExpr(item, List.of()) : null;
      return emitReadAsLong(item, offExpr);
    }

    private void emitWriteLongToDataItem(ResolvedDataItem item, String longExpr, int indent) {
      String offExpr = item.isBufferBacked() ? emitOffsetExpr(item, List.of()) : null;
      if (item.javaType() == JavaTypeKind.LONG) {
        useImport(IMPORT_CBL_DATA);
        if (item.isComp5()) {
          line(
              indent,
              emitWriteStmtAtOffset(
                  item,
                  offExpr,
                  "CblData.fixComp5Long("
                      + longExpr
                      + ", "
                      + item.comp5ByteWidth()
                      + ", "
                      + item.signed()
                      + ")"));
        } else {
          long mod = CodegenHelpers.pow10Long(item.integerDigits());
          line(
              indent,
              emitWriteStmtAtOffset(
                  item,
                  offExpr,
                  "CblData.fixLong(" + longExpr + ", " + mod + "L, " + item.signed() + ")"));
        }
      } else {
        useImport(IMPORT_BIG_DECIMAL);
        useImport(IMPORT_CBL_DATA);
        line(
            indent,
            emitWriteStmtAtOffset(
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

    private String emitIndexedKeyNameArg(ResolvedFile file, IdentifierRef keyRef) {
      if (keyRef == null) {
        return "null";
      }
      ResolvedDataItem keyItem = resolve(keyRef);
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
        line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
        emitStatements(invalidKey, indent + 1);
        line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
        emitStatements(notInvalidKey, indent + 1);
        line(indent, "}");
      } else if (hasIk) {
        line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
        emitStatements(invalidKey, indent + 1);
        line(indent, "}");
      } else if (hasNotIk) {
        line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
        emitStatements(notInvalidKey, indent + 1);
        line(indent, "}");
      }
    }

    private boolean emitReadStmt(ReadStmt stmt, int indent) {
      ResolvedFile file = files.lookupFile(stmt.fileName());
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
        line(indent, call + ";");
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + call + ";");
      emitSetFileStatus(file, tmp, indent);

      boolean hasAtEnd = !stmt.atEnd().isEmpty();
      boolean hasNotAtEnd = !stmt.notAtEnd().isEmpty();
      boolean hasIk = !stmt.invalidKey().isEmpty();
      boolean hasNotIk = !stmt.notInvalidKey().isEmpty();

      if (hasIk || hasNotIk) {
        if (hasIk && (hasNotIk || hasSuccessActions)) {
          line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
          emitStatements(stmt.invalidKey(), indent + 1);
          line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
          emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
          if (hasNotIk) {
            emitStatements(stmt.notInvalidKey(), indent + 1);
          }
          line(indent, "}");
        } else if (hasIk) {
          line(indent, "if (" + tmp + ".startsWith(\"2\")) {");
          emitStatements(stmt.invalidKey(), indent + 1);
          line(indent, "}");
        } else {
          line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
          emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
          emitStatements(stmt.notInvalidKey(), indent + 1);
          line(indent, "}");
        }
        return false;
      }

      if (hasAtEnd && (hasNotAtEnd || hasSuccessActions)) {
        line(indent, "if (\"10\".equals(" + tmp + ")) {");
        emitStatements(stmt.atEnd(), indent + 1);
        line(indent, "} else if (" + tmp + ".startsWith(\"0\")) {");
        emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
        if (hasNotAtEnd) {
          emitStatements(stmt.notAtEnd(), indent + 1);
        }
        line(indent, "}");
        return false;
      }
      if (hasAtEnd) {
        line(indent, "if (\"10\".equals(" + tmp + ")) {");
        emitStatements(stmt.atEnd(), indent + 1);
        line(indent, "}");
        return false;
      }
      if (hasNotAtEnd) {
        line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
        emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
        emitStatements(stmt.notAtEnd(), indent + 1);
        line(indent, "}");
        return false;
      }
      if (hasSuccessActions) {
        line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
        emitReadSuccessActions(file, syncVarying, syncRelKey, intoRef, indent + 1);
        line(indent, "}");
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
      ResolvedDataItem target = resolve(intoRef);
      if (intoRef.hasRefMod()) {
        useImport(IMPORT_CBL_CODEC);
        String alphaExpr =
            "CblCodec.getAlpha("
                + file.recordBuffer().javaFieldName()
                + ", 0, "
                + file.recordLength()
                + ")";
        line(indent, emitWriteStmt(intoRef, alphaExpr));
        return;
      }
      if (target.isGroup() || target.isString()) {
        String offExpr = emitOffsetExpr(target, intoRef.subscripts());
        useImport(IMPORT_CBL_CODEC);
        String alphaExpr =
            "CblCodec.getAlpha("
                + file.recordBuffer().javaFieldName()
                + ", 0, "
                + file.recordLength()
                + ")";
        if (target.isJustifiedRight()) {
          useImport(IMPORT_CBL_DATA);
          alphaExpr = "CblData.fixAlphaRight(" + alphaExpr + ", " + target.length() + ")";
        } else if (!target.isBufferBacked()) {
          useImport(IMPORT_CBL_DATA);
          alphaExpr = "CblData.fixAlpha(" + alphaExpr + ", " + target.length() + ")";
        }
        line(indent, emitWriteStmtAtOffset(target, offExpr, alphaExpr));
      } else {
        ResolvedDataItem firstRec = file.records().getFirst();
        if (firstRec.isNumeric()) {
          String offExpr = emitOffsetExpr(target, intoRef.subscripts());
          emitMoveFromItem(firstRec, emitReadAtOffset(firstRec, "0"), target, offExpr, indent);
        } else {
          useImport(IMPORT_CBL_CODEC);
          useImport(IMPORT_CBL_DATA);
          String alphaExpr =
              "CblCodec.getAlpha("
                  + file.recordBuffer().javaFieldName()
                  + ", 0, "
                  + file.recordLength()
                  + ")";
          assignFromBigDecimal(
              intoRef, target, "CblData.parseDec(" + alphaExpr + ")", false, null, false, indent);
        }
      }
    }

    private boolean emitWrite(WriteStmt stmt, int indent) {
      ResolvedDataItem rec = resolve(stmt.recordName());
      ResolvedFile file = files.fileForRecord(rec);
      if (stmt.fromSource() != null) {
        emitMove(new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
      }
      String writeLenExpr =
          file.varyingDependingOn() != null
              ? "(int) (" + emitReadDataItemAsLong(file.varyingDependingOn()) + ")"
              : String.valueOf(rec.byteLength());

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
        String beforeExpr = "0";
        String afterExpr = "1";
        if (stmt.advancing() != null) {
          WriteStmt.AdvancingClause adv = stmt.advancing();
          if (adv.page()) {
            if (adv.position() == WriteStmt.AdvancingPosition.BEFORE) {
              beforeExpr = "0";
              afterExpr = "-1";
            } else {
              beforeExpr = "-1";
              afterExpr = "1";
            }
          } else {
            String linesExpr = emitIntegerOperandAsLong(adv.lines());
            if (adv.position() == WriteStmt.AdvancingPosition.BEFORE) {
              beforeExpr = "0";
              afterExpr = "(int) Math.max(0L, " + linesExpr + ")";
            } else {
              beforeExpr = "(int) Math.max(0L, (" + linesExpr + ") - 1L)";
              afterExpr = "1";
            }
          }
        }
        call =
            file.javaFieldName()
                + ".write("
                + writeLenExpr
                + ", "
                + beforeExpr
                + ", "
                + afterExpr
                + ")";
        syncSeqRelKey =
            file.organization() == FileOrganization.RELATIVE && file.relativeKey() != null;
      }

      boolean needTmp = file.fileStatus() != null || stmt.hasInvalidKey() || syncSeqRelKey;
      if (!needTmp) {
        line(indent, call + ";");
        return false;
      }
      if (!stmt.hasInvalidKey() && !syncSeqRelKey) {
        emitSetFileStatus(file, call, indent);
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + call + ";");
      emitSetFileStatus(file, tmp, indent);
      if (syncSeqRelKey) {
        line(indent, "if (" + tmp + ".startsWith(\"0\")) {");
        emitWriteLongToDataItem(
            file.relativeKey(), file.javaFieldName() + ".lastRelativeKey()", indent + 1);
        line(indent, "}");
      }
      emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
      return false;
    }

    private boolean emitRewrite(RewriteStmt stmt, int indent) {
      ResolvedDataItem rec = resolve(stmt.recordName());
      ResolvedFile file = files.fileForRecord(rec);
      if (stmt.fromSource() != null) {
        emitMove(new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
      }
      String writeLenExpr =
          file.varyingDependingOn() != null
              ? "(int) (" + emitReadDataItemAsLong(file.varyingDependingOn()) + ")"
              : String.valueOf(rec.byteLength());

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
      } else if (file.isVariableLength()) {
        call = file.javaFieldName() + ".rewrite(" + writeLenExpr + ")";
      } else {
        call = file.javaFieldName() + ".rewrite()";
      }

      if (!stmt.hasInvalidKey()) {
        if (file.fileStatus() != null) {
          emitSetFileStatus(file, call, indent);
        } else {
          line(indent, call + ";");
        }
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + call + ";");
      emitSetFileStatus(file, tmp, indent);
      emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
      return false;
    }

    private boolean emitStart(StartStmt stmt, int indent) {
      ResolvedFile file = files.lookupFile(stmt.fileName());
      useImport(IMPORT_CBL_START_OP);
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
          line(indent, call + ";");
        }
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + call + ";");
      emitSetFileStatus(file, tmp, indent);
      emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
      return false;
    }

    private boolean emitDelete(DeleteStmt stmt, int indent) {
      ResolvedFile file = files.lookupFile(stmt.fileName());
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
          line(indent, call + ";");
        }
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + call + ";");
      emitSetFileStatus(file, tmp, indent);
      emitInvalidKeyBlocks(tmp, stmt.invalidKey(), stmt.notInvalidKey(), indent);
      return false;
    }

    private boolean emitStopRun(StopRunStmt stmt, int indent) {
      if (stmt.returning() != null) {
        line(
            indent, "_cblReturnCode = (int) (" + emitIntegerOperandAsLong(stmt.returning()) + ");");
      }
      switch (mode) {
        case FLAT -> line(indent, "return;");
        case STRUCTURED -> {
          useImport(IMPORT_CBL_STOP_RUN);
          emittedStopRun = true;
          line(indent, "throw CblStopRun.INSTANCE;");
        }
        case DISPATCHER -> line(indent, "return _STOP;");
      }
      return true;
    }

    // --- STRING / UNSTRING / INSPECT / SEARCH ---

    private String emitStringOperand(Operand op) {
      return switch (op) {
        case IdentifierRef ref -> {
          ResolvedDataItem item = resolve(ref);
          if (ref.hasRefMod() || item.isString() || item.isGroup()) {
            yield emitRead(ref);
          }
          yield emitDisplayOperand(op);
        }
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case FigurativeLiteral fig -> emitFigurativeSingleChar(fig);
        case NumericLiteral num ->
            CodegenHelpers.escapeJavaString(CodegenHelpers.stripLeadingSign(num.raw()));
        case FunctionCall fn -> emitAlphaFunctionCall(fn);
      };
    }

    private boolean emitString(StringStmt stmt, int indent) {
      useImport(IMPORT_CBL_STRING_OPS);
      List<String> srcExprs = new ArrayList<>();
      List<String> delimExprs = new ArrayList<>();
      for (StringStmt.SourceGroup group : stmt.sources()) {
        String delimExpr =
            group.delimiter() == null ? "null" : emitStringOperand(group.delimiter());
        for (Operand op : group.operands()) {
          srcExprs.add(emitStringOperand(op));
          delimExprs.add(delimExpr);
        }
      }
      String ptrExpr =
          stmt.pointer() != null ? "(int) (" + emitIntegerOperandAsLong(stmt.pointer()) + ")" : "1";
      String resVar = nextTemp();
      line(
          indent,
          "CblStringOps.StringResult "
              + resVar
              + " = CblStringOps.string("
              + emitRead(stmt.intoTarget())
              + ", "
              + ptrExpr
              + ", new String[]{"
              + String.join(", ", srcExprs)
              + "}, new String[]{"
              + String.join(", ", delimExprs)
              + "});");
      line(indent, emitWriteStmt(stmt.intoTarget(), resVar + ".value()"));
      if (stmt.pointer() != null) {
        ResolvedDataItem ptrItem = resolve(stmt.pointer());
        emitWriteLongToItem(stmt.pointer(), ptrItem, "((long) " + resVar + ".pointer())", indent);
      }
      return emitOverflowBranches(
          resVar + ".overflow()", stmt.onOverflow(), stmt.notOnOverflow(), indent);
    }

    private boolean emitUnstring(UnstringStmt stmt, int indent) {
      useImport(IMPORT_CBL_STRING_OPS);
      List<String> delimExprs = new ArrayList<>();
      List<String> allExprs = new ArrayList<>();
      for (UnstringStmt.DelimiterSpec spec : stmt.delimiters()) {
        delimExprs.add(emitStringOperand(spec.value()));
        allExprs.add(Boolean.toString(spec.all()));
      }
      List<String> lenExprs = new ArrayList<>();
      for (UnstringStmt.IntoTarget t : stmt.intoTargets()) {
        ResolvedDataItem item = resolve(t.target());
        if (t.target().hasRefMod()) {
          IdentifierRef.RefMod rm = t.target().refMod();
          if (rm.length() != null) {
            lenExprs.add("(int) (" + emitSubscriptLongExpr(rm.length()) + ")");
          } else {
            lenExprs.add(
                "(int) ("
                    + item.length()
                    + "L - ("
                    + emitSubscriptLongExpr(rm.start())
                    + ") + 1L)");
          }
        } else {
          lenExprs.add(Integer.toString(Math.max(1, item.length())));
        }
      }
      String ptrExpr =
          stmt.pointer() != null ? "(int) (" + emitIntegerOperandAsLong(stmt.pointer()) + ")" : "1";
      String resVar = nextTemp();
      line(
          indent,
          "CblStringOps.UnstringResult "
              + resVar
              + " = CblStringOps.unstring("
              + emitRead(stmt.source())
              + ", "
              + ptrExpr
              + ", new String[]{"
              + String.join(", ", delimExprs)
              + "}, new boolean[]{"
              + String.join(", ", allExprs)
              + "}, new int[]{"
              + String.join(", ", lenExprs)
              + "});");
      for (int i = 0; i < stmt.intoTargets().size(); i++) {
        UnstringStmt.IntoTarget t = stmt.intoTargets().get(i);
        line(indent, "if (" + resVar + ".receivingCount() > " + i + ") {");
        ResolvedDataItem targetItem = resolve(t.target());
        String valExpr = resVar + ".values()[" + i + "]";
        if (t.target().hasRefMod()) {
          line(indent + 1, emitWriteStmt(t.target(), valExpr));
        } else if (targetItem.isString() || targetItem.isGroup()) {
          if (targetItem.isJustifiedRight()) {
            useImport(IMPORT_CBL_DATA);
            line(
                indent + 1,
                emitWriteStmt(
                    t.target(),
                    "CblData.fixAlphaRight(" + valExpr + ", " + targetItem.length() + ")"));
          } else if (targetItem.isBufferBacked()) {
            line(indent + 1, emitWriteStmt(t.target(), valExpr));
          } else {
            useImport(IMPORT_CBL_DATA);
            line(
                indent + 1,
                emitWriteStmt(
                    t.target(), "CblData.fixAlpha(" + valExpr + ", " + targetItem.length() + ")"));
          }
        } else {
          useImport(IMPORT_CBL_DATA);
          assignFromBigDecimal(
              t.target(),
              targetItem,
              "CblData.parseDec(" + valExpr + ")",
              false,
              null,
              false,
              indent + 1);
        }
        if (t.delimiterIn() != null) {
          ResolvedDataItem dItem = resolve(t.delimiterIn());
          String dVal = resVar + ".delimiters()[" + i + "]";
          if (dItem.isBufferBacked() || t.delimiterIn().hasRefMod()) {
            line(indent + 1, emitWriteStmt(t.delimiterIn(), dVal));
          } else {
            useImport(IMPORT_CBL_DATA);
            line(
                indent + 1,
                emitWriteStmt(
                    t.delimiterIn(), "CblData.fixAlpha(" + dVal + ", " + dItem.length() + ")"));
          }
        }
        if (t.countIn() != null) {
          ResolvedDataItem cItem = resolve(t.countIn());
          emitWriteLongToItem(
              t.countIn(), cItem, "((long) " + resVar + ".counts()[" + i + "])", indent + 1);
        }
        line(indent, "}");
      }
      if (stmt.pointer() != null) {
        ResolvedDataItem ptrItem = resolve(stmt.pointer());
        emitWriteLongToItem(stmt.pointer(), ptrItem, "((long) " + resVar + ".pointer())", indent);
      }
      if (stmt.tallying() != null) {
        ResolvedDataItem talItem = resolve(stmt.tallying());
        emitWriteLongToItem(
            stmt.tallying(),
            talItem,
            "("
                + emitIntegerOperandAsLong(stmt.tallying())
                + " + (long) "
                + resVar
                + ".receivingCount())",
            indent);
      }
      return emitOverflowBranches(
          resVar + ".overflow()", stmt.onOverflow(), stmt.notOnOverflow(), indent);
    }

    private boolean emitOverflowBranches(
        String condExpr, List<Statement> onOverflow, List<Statement> notOnOverflow, int indent) {
      boolean hasOn = !onOverflow.isEmpty();
      boolean hasNotOn = !notOnOverflow.isEmpty();
      if (hasOn && hasNotOn) {
        line(indent, "if (" + condExpr + ") {");
        boolean onTerm = emitStatements(onOverflow, indent + 1);
        line(indent, "} else {");
        boolean notOnTerm = emitStatements(notOnOverflow, indent + 1);
        line(indent, "}");
        return onTerm && notOnTerm;
      }
      if (hasOn) {
        line(indent, "if (" + condExpr + ") {");
        emitStatements(onOverflow, indent + 1);
        line(indent, "}");
        return false;
      }
      if (hasNotOn) {
        line(indent, "if (!(" + condExpr + ")) {");
        emitStatements(notOnOverflow, indent + 1);
        line(indent, "}");
        return false;
      }
      return false;
    }

    private void emitWriteLongToItem(
        IdentifierRef ref, ResolvedDataItem item, String longExpr, int indent) {
      if (item.javaType() == JavaTypeKind.LONG) {
        useImport(IMPORT_CBL_DATA);
        if (item.isComp5()) {
          line(
              indent,
              emitWriteStmt(
                  ref,
                  "CblData.fixComp5Long("
                      + longExpr
                      + ", "
                      + item.comp5ByteWidth()
                      + ", "
                      + item.signed()
                      + ")"));
        } else {
          long mod = CodegenHelpers.pow10Long(item.integerDigits());
          line(
              indent,
              emitWriteStmt(
                  ref, "CblData.fixLong(" + longExpr + ", " + mod + "L, " + item.signed() + ")"));
        }
      } else {
        useImport(IMPORT_BIG_DECIMAL);
        assignFromBigDecimal(
            ref, item, "BigDecimal.valueOf(" + longExpr + ")", false, null, false, indent);
      }
    }

    private void emitInspect(InspectStmt stmt, int indent) {
      useImport(IMPORT_CBL_STRING_OPS);
      String sVar = nextTemp();
      line(indent, "String " + sVar + " = " + emitRead(stmt.target()) + ";");
      if (!stmt.tallies().isEmpty()) {
        record FlatTally(
            IdentifierRef counter, ResolvedDataItem item, InspectStmt.TallyRule rule) {}
        List<FlatTally> flatTallies = new ArrayList<>();
        for (InspectStmt.TallyClause clause : stmt.tallies()) {
          ResolvedDataItem cntItem = resolve(clause.counter());
          for (InspectStmt.TallyRule rule : clause.rules()) {
            flatTallies.add(new FlatTally(clause.counter(), cntItem, rule));
          }
        }
        if (flatTallies.size() == 1) {
          FlatTally ft = flatTallies.getFirst();
          InspectStmt.TallyRule rule = ft.rule();
          String modeConst = tallyModeConst(rule.mode());
          String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
          String beforeExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE);
          String afterExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER);
          String tallyCall =
              "CblStringOps.inspectTally("
                  + sVar
                  + ", "
                  + modeConst
                  + ", "
                  + patExpr
                  + ", "
                  + beforeExpr
                  + ", "
                  + afterExpr
                  + ")";
          emitWriteLongToItem(
              ft.counter(),
              ft.item(),
              "(" + emitIntegerOperandAsLong(ft.counter()) + " + " + tallyCall + ")",
              indent);
        } else if (!flatTallies.isEmpty()) {
          List<String> modes = new ArrayList<>();
          List<String> pats = new ArrayList<>();
          List<String> befores = new ArrayList<>();
          List<String> afters = new ArrayList<>();
          for (FlatTally ft : flatTallies) {
            InspectStmt.TallyRule rule = ft.rule();
            modes.add(tallyModeConst(rule.mode()));
            pats.add(rule.pattern() == null ? "null" : emitStringOperand(rule.pattern()));
            befores.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE));
            afters.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER));
          }
          String countsVar = nextTemp();
          line(
              indent,
              "long[] "
                  + countsVar
                  + " = CblStringOps.inspectTally("
                  + sVar
                  + ", new int[]{"
                  + String.join(", ", modes)
                  + "}, new String[]{"
                  + String.join(", ", pats)
                  + "}, new String[]{"
                  + String.join(", ", befores)
                  + "}, new String[]{"
                  + String.join(", ", afters)
                  + "});");
          for (int i = 0; i < flatTallies.size(); i++) {
            FlatTally ft = flatTallies.get(i);
            emitWriteLongToItem(
                ft.counter(),
                ft.item(),
                "(" + emitIntegerOperandAsLong(ft.counter()) + " + " + countsVar + "[" + i + "])",
                indent);
          }
        }
      }
      if (!stmt.replacements().isEmpty()) {
        if (stmt.replacements().size() == 1) {
          InspectStmt.ReplaceRule rule = stmt.replacements().getFirst();
          String modeConst = replaceModeConst(rule.mode());
          String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
          String replExpr = emitInspectReplacement(rule, patExpr, indent);
          String effectivePat = patExpr;
          if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
              && rule.replacement() instanceof FigurativeLiteral) {
            String patVar = nextTemp();
            line(indent, "String " + patVar + " = " + patExpr + ";");
            effectivePat = patVar;
            replExpr = emitInspectReplacement(rule, patVar, indent);
          }
          String beforeExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE);
          String afterExpr = emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER);
          line(
              indent,
              sVar
                  + " = CblStringOps.inspectReplace("
                  + sVar
                  + ", "
                  + modeConst
                  + ", "
                  + effectivePat
                  + ", "
                  + replExpr
                  + ", "
                  + beforeExpr
                  + ", "
                  + afterExpr
                  + ");");
        } else {
          List<String> modes = new ArrayList<>();
          List<String> pats = new ArrayList<>();
          List<String> repls = new ArrayList<>();
          List<String> befores = new ArrayList<>();
          List<String> afters = new ArrayList<>();
          for (InspectStmt.ReplaceRule rule : stmt.replacements()) {
            modes.add(replaceModeConst(rule.mode()));
            String patExpr = rule.pattern() == null ? "null" : emitStringOperand(rule.pattern());
            String effectivePat = patExpr;
            if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
                && rule.replacement() instanceof FigurativeLiteral) {
              String patVar = nextTemp();
              line(indent, "String " + patVar + " = " + patExpr + ";");
              effectivePat = patVar;
            }
            pats.add(effectivePat);
            repls.add(emitInspectReplacement(rule, effectivePat, indent));
            befores.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.BEFORE));
            afters.add(emitInspectBound(rule.bounds(), InspectStmt.BoundKind.AFTER));
          }
          line(
              indent,
              sVar
                  + " = CblStringOps.inspectReplace("
                  + sVar
                  + ", new int[]{"
                  + String.join(", ", modes)
                  + "}, new String[]{"
                  + String.join(", ", pats)
                  + "}, new String[]{"
                  + String.join(", ", repls)
                  + "}, new String[]{"
                  + String.join(", ", befores)
                  + "}, new String[]{"
                  + String.join(", ", afters)
                  + "});");
        }
        line(indent, emitWriteStmt(stmt.target(), sVar));
      }
      if (stmt.converting() != null) {
        InspectStmt.ConvertingClause conv = stmt.converting();
        String fromExpr = emitStringOperand(conv.from());
        String toExpr = emitStringOperand(conv.to());
        String beforeExpr = emitInspectBound(conv.bounds(), InspectStmt.BoundKind.BEFORE);
        String afterExpr = emitInspectBound(conv.bounds(), InspectStmt.BoundKind.AFTER);
        line(
            indent,
            sVar
                + " = CblStringOps.inspectConvert("
                + sVar
                + ", "
                + fromExpr
                + ", "
                + toExpr
                + ", "
                + beforeExpr
                + ", "
                + afterExpr
                + ");");
        line(indent, emitWriteStmt(stmt.target(), sVar));
      }
    }

    private static String tallyModeConst(InspectStmt.TallyMode mode) {
      return switch (mode) {
        case CHARACTERS -> "CblStringOps.MODE_CHARACTERS";
        case ALL -> "CblStringOps.MODE_ALL";
        case LEADING -> "CblStringOps.MODE_LEADING";
      };
    }

    private static String replaceModeConst(InspectStmt.ReplaceMode mode) {
      return switch (mode) {
        case CHARACTERS -> "CblStringOps.MODE_CHARACTERS";
        case ALL -> "CblStringOps.MODE_ALL";
        case LEADING -> "CblStringOps.MODE_LEADING";
        case FIRST -> "CblStringOps.MODE_FIRST";
      };
    }

    private String emitInspectReplacement(
        InspectStmt.ReplaceRule rule, String patExpr, int indent) {
      if (rule.mode() != InspectStmt.ReplaceMode.CHARACTERS
          && rule.replacement() instanceof FigurativeLiteral fig) {
        useImport(IMPORT_CBL_DATA);
        return "CblData.repeatToLength("
            + emitFigurativeSingleChar(fig)
            + ", ("
            + patExpr
            + ").length())";
      }
      return emitStringOperand(rule.replacement());
    }

    private String emitInspectBound(
        List<InspectStmt.BoundClause> bounds, InspectStmt.BoundKind kind) {
      for (InspectStmt.BoundClause b : bounds) {
        if (b.kind() == kind) {
          return emitStringOperand(b.delimiter());
        }
      }
      return "null";
    }

    private boolean emitSearch(SearchStmt stmt, int indent) {
      AnalyzedProgram.ResolvedSearch rs = program.resolvedSearch(stmt);
      if (rs == null) {
        return false;
      }
      String limitExpr = emitOccursLimitExpr(rs.dimension());
      String foundVar = nextTemp();
      line(indent, "boolean " + foundVar + " = false;");

      if (!stmt.all()) {
        // Linear SEARCH
        String idxField = rs.primaryIndex().javaFieldName();
        boolean varyingIsSameTableIndex = false;
        ResolvedIndexName varyingIndex = null;
        ResolvedDataItem varyingItem = null;
        if (stmt.varying() != null) {
          ResolvedRef vr = resolveRef(stmt.varying());
          if (vr instanceof ResolvedRef.IndexNameRef(ResolvedIndexName vIdx)) {
            if (vIdx.tableItem() == rs.tableItem()) {
              idxField = vIdx.javaFieldName();
              varyingIsSameTableIndex = true;
            } else {
              varyingIndex = vIdx;
            }
          } else if (vr instanceof ResolvedRef.DataItemRef(ResolvedDataItem vItem)) {
            varyingItem = vItem;
          }
        }
        String limVar = nextTemp();
        line(indent, "int " + limVar + " = " + limitExpr + ";");
        line(indent, "while (" + idxField + " >= 1 && " + idxField + " <= " + limVar + ") {");
        for (int i = 0; i < stmt.whenClauses().size(); i++) {
          SearchStmt.WhenClause wc = stmt.whenClauses().get(i);
          String kw = i == 0 ? "if (" : "} else if (";
          line(indent + 1, kw + emitCondition(wc.condition()) + ") {");
          line(indent + 2, foundVar + " = true;");
          boolean term = emitStatements(wc.statements(), indent + 2);
          if (!term) {
            line(indent + 2, "break;");
          }
        }
        line(indent + 1, "}");
        line(indent + 1, idxField + "++;");
        if (!varyingIsSameTableIndex && varyingIndex != null) {
          line(indent + 1, varyingIndex.javaFieldName() + "++;");
        } else if (varyingItem != null) {
          if (varyingItem.isUsageIndex()) {
            line(
                indent + 1,
                emitWriteStmt(stmt.varying(), "(" + emitRead(stmt.varying()) + " + 1)"));
          } else {
            emitWriteLongToItem(
                stmt.varying(),
                varyingItem,
                "(" + emitIntegerOperandAsLong(stmt.varying()) + " + 1L)",
                indent + 1);
          }
        }
        line(indent, "}");
      } else {
        // Binary SEARCH ALL
        String idxField = rs.primaryIndex().javaFieldName();
        String loVar = nextTemp();
        String hiVar = nextTemp();
        line(indent, "int " + loVar + " = 1;");
        line(indent, "int " + hiVar + " = " + limitExpr + ";");
        line(indent, "while (" + loVar + " <= " + hiVar + ") {");
        line(indent + 1, idxField + " = " + loVar + " + ((" + hiVar + " - " + loVar + ") >>> 1);");
        String cmpVar = nextTemp();
        line(indent + 1, "int " + cmpVar + " = 0;");
        List<Expr> outerSubs = stmt.table().subscripts();
        for (AnalyzedProgram.SearchKeyMatch match : rs.keyMatches()) {
          ResolvedDataItem keyItem = match.key().keyItem();
          List<Expr> keySubs = new ArrayList<>(outerSubs.size() + 1);
          keySubs.addAll(outerSubs);
          keySubs.add(
              new OperandExpr(
                  new IdentifierRef(rs.primaryIndex().cobolName(), stmt.span()), stmt.span()));
          // Compute offset of keyItem at [outerSubs..., primaryIndex]
          String keyOff = emitSearchKeyOffsetExpr(keyItem, outerSubs, idxField);
          String keyRead = emitReadAtOffset(keyItem, keyOff);
          String cmpExpr;
          if (keyItem.isNumeric()) {
            if (keyItem.isFloatingPoint()) {
              cmpExpr =
                  "Double.compare(" + keyRead + ", " + emitDoubleExpr(match.valueExpr()) + ")";
            } else if (keyItem.javaType() == JavaTypeKind.LONG) {
              String rhsLong = tryEmitExactLong(match.valueExpr());
              if (rhsLong != null) {
                cmpExpr = "Long.compare(" + keyRead + ", " + rhsLong + ")";
              } else {
                useImport(IMPORT_BIG_DECIMAL);
                cmpExpr =
                    "BigDecimal.valueOf("
                        + keyRead
                        + ").compareTo("
                        + emitBigDecimalExpr(match.valueExpr())
                        + ")";
              }
            } else {
              cmpExpr = keyRead + ".compareTo(" + emitBigDecimalExpr(match.valueExpr()) + ")";
            }
          } else {
            useImport(IMPORT_CBL_DATA);
            Operand rhsOp = ((OperandExpr) match.valueExpr()).operand();
            String rhsStr = emitAlphaCompareOperand(rhsOp, keyItem.length());
            cmpExpr = "CblData.cmpAlpha(" + keyRead + ", " + rhsStr + ")";
          }
          line(indent + 1, "if (" + cmpVar + " == 0) {");
          line(
              indent + 2,
              cmpVar + " = " + (match.key().ascending() ? cmpExpr : "-(" + cmpExpr + ")") + ";");
          line(indent + 1, "}");
        }
        line(indent + 1, "if (" + cmpVar + " == 0) {");
        line(indent + 2, foundVar + " = true;");
        boolean term = emitStatements(stmt.whenClauses().getFirst().statements(), indent + 2);
        if (!term) {
          line(indent + 2, "break;");
        }
        line(indent + 1, "} else if (" + cmpVar + " < 0) {");
        line(indent + 2, loVar + " = " + idxField + " + 1;");
        line(indent + 1, "} else {");
        line(indent + 2, hiVar + " = " + idxField + " - 1;");
        line(indent + 1, "}");
        line(indent, "}");
      }

      if (!stmt.atEnd().isEmpty()) {
        line(indent, "if (!" + foundVar + ") {");
        emitStatements(stmt.atEnd(), indent + 1);
        line(indent, "}");
      }
      return false;
    }

    private String emitSearchKeyOffsetExpr(
        ResolvedDataItem keyItem, List<Expr> outerSubs, String idxField) {
      List<OccursDimension> dims = keyItem.dimensions();
      int base = keyItem.byteOffset();
      StringBuilder sb = new StringBuilder();
      sb.append(base);
      for (int i = 0; i < dims.size(); i++) {
        OccursDimension dim = dims.get(i);
        String zeroBased;
        if (i < outerSubs.size()) {
          useImport(IMPORT_CBL_DATA);
          zeroBased =
              "CblData.idxCheck("
                  + emitSubscriptLongExpr(outerSubs.get(i))
                  + ", "
                  + emitOccursLimitExpr(dim)
                  + ")";
        } else {
          zeroBased = "(" + idxField + " - 1)";
        }
        if (dim.elementStride() == 1) {
          sb.append(" + ").append(zeroBased);
        } else {
          sb.append(" + ").append(zeroBased).append(" * ").append(dim.elementStride());
        }
      }
      return sb.toString();
    }

    // --- EXIT ---

    private boolean emitExit(ExitStmt stmt, int indent) {
      return switch (stmt.kind()) {
        case PARAGRAPH_NOP -> false;
        case PERFORM -> {
          PerfFrame frame = perfFrames.peek();
          frame.emittedExit = true;
          line(indent, frame.exitStmt);
          yield true;
        }
        case PERFORM_CYCLE -> {
          PerfFrame frame = perfFrames.peek();
          frame.emittedCycle = true;
          line(indent, frame.cycleStmt);
          yield true;
        }
        case PARAGRAPH -> {
          line(indent, mode == ControlFlowMode.DISPATCHER ? "return _NEXT;" : "return;");
          yield true;
        }
        case SECTION -> {
          if (mode == ControlFlowMode.DISPATCHER) {
            line(indent, "return _EXIT_SEC;");
          } else {
            useImport(IMPORT_CBL_EXIT_SECTION);
            emittedExitSection = true;
            line(indent, "throw CblExitSection.INSTANCE;");
          }
          yield true;
        }
      };
    }

    // --- GO TO ---

    private boolean emitGoTo(GoToStmt stmt, int indent) {
      if (!stmt.isComputed()) {
        ProcedureTable.ResolvedProcedure target = program.resolveProcedure(stmt.targets().get(0));
        line(indent, "return " + target.startPc() + ";");
        return true;
      }
      String tmp = nextTemp();
      ResolvedRef depResolved = resolveRef(stmt.dependingOn());
      if (depResolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem depItem)
          && depItem.javaType() == JavaTypeKind.BIG_DECIMAL) {
        useImport(IMPORT_BIG_DECIMAL);
        line(indent, "BigDecimal " + tmp + " = " + emitRead(stmt.dependingOn()) + ";");
        line(
            indent,
            "if ("
                + tmp
                + ".compareTo(BigDecimal.ONE) >= 0 && "
                + tmp
                + ".compareTo(BigDecimal.valueOf("
                + stmt.targets().size()
                + "L)) <= 0) {");
        line(indent + 1, "switch (" + tmp + ".intValue()) {");
      } else {
        line(indent, "long " + tmp + " = " + emitIntegerOperandAsLong(stmt.dependingOn()) + ";");
        line(indent, "if (" + tmp + " >= 1L && " + tmp + " <= " + stmt.targets().size() + "L) {");
        line(indent + 1, "switch ((int) " + tmp + ") {");
      }
      for (int i = 0; i < stmt.targets().size(); i++) {
        ProcedureTable.ResolvedProcedure target = program.resolveProcedure(stmt.targets().get(i));
        line(indent + 2, "case " + (i + 1) + " -> { return " + target.startPc() + "; }");
      }
      line(indent + 2, "default -> {}");
      line(indent + 1, "}");
      line(indent, "}");
      return false;
    }

    // --- PERFORM ---

    private record ExitPerformScan(boolean hasExit, boolean hasCycle) {}

    private static ExitPerformScan scanInlinePerformExits(List<Statement> stmts) {
      boolean[] flags = new boolean[2]; // [0] = hasExit, [1] = hasCycle
      scanStatementsForExitPerform(stmts, flags);
      return new ExitPerformScan(flags[0], flags[1]);
    }

    private static void scanStatementsForExitPerform(List<Statement> stmts, boolean[] flags) {
      for (Statement s : stmts) {
        switch (s) {
          case ExitStmt exit -> {
            if (exit.kind() == ExitKind.PERFORM) {
              flags[0] = true;
            } else if (exit.kind() == ExitKind.PERFORM_CYCLE) {
              flags[1] = true;
            }
          }
          case IfStmt ifStmt -> {
            scanStatementsForExitPerform(ifStmt.thenBranch(), flags);
            scanStatementsForExitPerform(ifStmt.elseBranch(), flags);
          }
          case EvaluateStmt evalStmt -> {
            for (EvaluateStmt.WhenBranch branch : evalStmt.whenBranches()) {
              scanStatementsForExitPerform(branch.body(), flags);
            }
            scanStatementsForExitPerform(evalStmt.whenOther(), flags);
          }
          case AddStmt add -> {
            scanStatementsForExitPerform(add.onSizeError(), flags);
            scanStatementsForExitPerform(add.notOnSizeError(), flags);
          }
          case SubtractStmt sub -> {
            scanStatementsForExitPerform(sub.onSizeError(), flags);
            scanStatementsForExitPerform(sub.notOnSizeError(), flags);
          }
          case MultiplyStmt mul -> {
            scanStatementsForExitPerform(mul.onSizeError(), flags);
            scanStatementsForExitPerform(mul.notOnSizeError(), flags);
          }
          case DivideStmt div -> {
            scanStatementsForExitPerform(div.onSizeError(), flags);
            scanStatementsForExitPerform(div.notOnSizeError(), flags);
          }
          case ComputeStmt comp -> {
            scanStatementsForExitPerform(comp.onSizeError(), flags);
            scanStatementsForExitPerform(comp.notOnSizeError(), flags);
          }
          case ReadStmt read -> {
            scanStatementsForExitPerform(read.atEnd(), flags);
            scanStatementsForExitPerform(read.notAtEnd(), flags);
            scanStatementsForExitPerform(read.invalidKey(), flags);
            scanStatementsForExitPerform(read.notInvalidKey(), flags);
          }
          case WriteStmt write -> {
            scanStatementsForExitPerform(write.invalidKey(), flags);
            scanStatementsForExitPerform(write.notInvalidKey(), flags);
          }
          case RewriteStmt rewrite -> {
            scanStatementsForExitPerform(rewrite.invalidKey(), flags);
            scanStatementsForExitPerform(rewrite.notInvalidKey(), flags);
          }
          case StartStmt start -> {
            scanStatementsForExitPerform(start.invalidKey(), flags);
            scanStatementsForExitPerform(start.notInvalidKey(), flags);
          }
          case DeleteStmt del -> {
            scanStatementsForExitPerform(del.invalidKey(), flags);
            scanStatementsForExitPerform(del.notInvalidKey(), flags);
          }
          case SearchStmt search -> {
            scanStatementsForExitPerform(search.atEnd(), flags);
            for (SearchStmt.WhenClause wc : search.whenClauses()) {
              scanStatementsForExitPerform(wc.statements(), flags);
            }
          }
          case StringStmt str -> {
            scanStatementsForExitPerform(str.onOverflow(), flags);
            scanStatementsForExitPerform(str.notOnOverflow(), flags);
          }
          case UnstringStmt unstr -> {
            scanStatementsForExitPerform(unstr.onOverflow(), flags);
            scanStatementsForExitPerform(unstr.notOnOverflow(), flags);
          }
          case InvokeStmt inv -> {
            scanStatementsForExitPerform(inv.onException(), flags);
            scanStatementsForExitPerform(inv.notOnException(), flags);
          }
          // Do NOT descend into nested inline PERFORMs: their EXIT PERFORM targets themselves.
          default -> {}
        }
      }
    }

    private boolean emitPerform(PerformStmt stmt, int indent) {
      ExitPerformScan scan =
          stmt.isInline()
              ? scanInlinePerformExits(stmt.inlineBody())
              : new ExitPerformScan(false, false);

      return switch (stmt.loop()) {
        case PerformStmt.PerformLoop.Once ignored -> {
          if (!stmt.isInline()) {
            emitOutOfLinePerformCall(stmt, indent);
            yield false;
          }
          if (scan.hasExit() || scan.hasCycle()) {
            String lbl = nextPerfLabel("_perf");
            PerfFrame frame = new PerfFrame("break " + lbl + ";", "break " + lbl + ";");
            perfFrames.push(frame);
            boolean bodyTerm;
            try {
              line(indent, lbl + ": {");
              bodyTerm = emitStatements(stmt.inlineBody(), indent + 1);
              line(indent, "}");
            } finally {
              perfFrames.pop();
            }
            yield bodyTerm && !frame.emittedExit && !frame.emittedCycle;
          }
          yield emitStatements(stmt.inlineBody(), indent);
        }
        case PerformStmt.PerformLoop.Times(Operand count) -> {
          String countVar = nextTemp();
          String idxVar = nextTemp();
          line(indent, "long " + countVar + " = " + emitIntegerOperandAsLong(count) + ";");
          boolean labeled = scan.hasExit() || scan.hasCycle();
          String lbl = labeled ? nextPerfLabel("_perf") : null;
          String prefix = labeled ? lbl + ": " : "";
          line(
              indent,
              prefix
                  + "for (long "
                  + idxVar
                  + " = 0L; "
                  + idxVar
                  + " < "
                  + countVar
                  + "; "
                  + idxVar
                  + "++) {");
          if (labeled) {
            perfFrames.push(new PerfFrame("break " + lbl + ";", "continue " + lbl + ";"));
          }
          try {
            emitPerformBody(stmt, indent + 1);
          } finally {
            if (labeled) {
              perfFrames.pop();
            }
          }
          line(indent, "}");
          yield false;
        }
        case PerformStmt.PerformLoop.Until(boolean testAfter, Condition cond) -> {
          if (!testAfter) {
            boolean labeled = scan.hasExit() || scan.hasCycle();
            String lbl = labeled ? nextPerfLabel("_perf") : null;
            String prefix = labeled ? lbl + ": " : "";
            line(indent, prefix + "while (true) {");
            line(indent + 1, "if (" + emitCondition(cond) + ") {");
            line(indent + 2, "break;");
            line(indent + 1, "}");
            if (labeled) {
              perfFrames.push(new PerfFrame("break " + lbl + ";", "continue " + lbl + ";"));
            }
            try {
              emitPerformBody(stmt, indent + 1);
            } finally {
              if (labeled) {
                perfFrames.pop();
              }
            }
            line(indent, "}");
            yield false;
          }
          // TEST AFTER UNTIL: use while (true) with trailing condition check so unconditionally
          // terminating bodies remain JLS 14.22 compliant.
          String exitLbl = scan.hasExit() ? nextPerfLabel("_perf") : null;
          String cycLbl = scan.hasCycle() ? nextPerfLabel("_perfCyc") : null;
          String prefix = exitLbl != null ? exitLbl + ": " : "";
          line(indent, prefix + "while (true) {");
          PerfFrame frame =
              (exitLbl != null || cycLbl != null)
                  ? new PerfFrame(
                      exitLbl != null ? "break " + exitLbl + ";" : null,
                      cycLbl != null ? "break " + cycLbl + ";" : null)
                  : null;
          if (frame != null) {
            perfFrames.push(frame);
          }
          boolean bodyTerm;
          try {
            if (cycLbl != null) {
              line(indent + 1, cycLbl + ": {");
              bodyTerm = emitPerformBody(stmt, indent + 2);
              line(indent + 1, "}");
            } else {
              bodyTerm = emitPerformBody(stmt, indent + 1);
            }
          } finally {
            if (frame != null) {
              perfFrames.pop();
            }
          }
          boolean emittedExit = frame != null && frame.emittedExit;
          boolean emittedCycle = frame != null && frame.emittedCycle;
          boolean loopTerminates;
          if (!bodyTerm || emittedCycle) {
            line(indent + 1, "if (" + emitCondition(cond) + ") {");
            line(indent + 2, "break;");
            line(indent + 1, "}");
            loopTerminates = false;
          } else {
            loopTerminates = !emittedExit;
          }
          line(indent, "}");
          yield loopTerminates;
        }
        case PerformStmt.PerformLoop.Varying(
                boolean testAfter,
                List<PerformStmt.VaryingClause> clauses) -> {
          String exitLbl = scan.hasExit() ? nextPerfLabel("_perf") : null;
          String cycLbl = scan.hasCycle() ? nextPerfLabel("_perfCyc") : null;
          PerfFrame frame =
              (exitLbl != null || cycLbl != null)
                  ? new PerfFrame(
                      exitLbl != null ? "break " + exitLbl + ";" : null,
                      cycLbl != null ? "break " + cycLbl + ";" : null)
                  : null;
          if (frame != null) {
            perfFrames.push(frame);
          }
          boolean term;
          try {
            term = emitVaryingLevel(stmt, clauses, 0, testAfter, exitLbl, cycLbl, frame, indent);
          } finally {
            if (frame != null) {
              perfFrames.pop();
            }
          }
          yield term && !(frame != null && frame.emittedExit);
        }
      };
    }

    private boolean emitVaryingLevel(
        PerformStmt stmt,
        List<PerformStmt.VaryingClause> clauses,
        int index,
        boolean testAfter,
        String exitLbl,
        String cycLbl,
        PerfFrame frame,
        int indent) {
      PerformStmt.VaryingClause clause = clauses.get(index);
      if (testAfter) {
        emitVaryingSet(clause.target(), clause.from(), indent);
      } else if (index == 0) {
        // ANSI COBOL-85 Figure 12 (TEST BEFORE): initialize all VARYING/AFTER counters up front.
        for (PerformStmt.VaryingClause c : clauses) {
          emitVaryingSet(c.target(), c.from(), indent);
        }
      }
      String prefix = (index == 0 && exitLbl != null) ? exitLbl + ": " : "";
      if (!testAfter) {
        line(indent, prefix + "while (true) {");
        line(indent + 1, "if (" + emitCondition(clause.until()) + ") {");
        line(indent + 2, "break;");
        line(indent + 1, "}");
        if (index + 1 < clauses.size()) {
          emitVaryingLevel(stmt, clauses, index + 1, false, exitLbl, cycLbl, frame, indent + 1);
          emitVaryingAugment(clause.target(), clause.by(), indent + 1);
          for (int r = index + 1; r < clauses.size(); r++) {
            PerformStmt.VaryingClause inner = clauses.get(r);
            emitVaryingSet(inner.target(), inner.from(), indent + 1);
          }
        } else {
          boolean bodyTerm;
          if (cycLbl != null) {
            line(indent + 1, cycLbl + ": {");
            bodyTerm = emitPerformBody(stmt, indent + 2);
            line(indent + 1, "}");
          } else {
            bodyTerm = emitPerformBody(stmt, indent + 1);
          }
          if (!bodyTerm || (frame != null && frame.emittedCycle)) {
            emitVaryingAugment(clause.target(), clause.by(), indent + 1);
          }
        }
        line(indent, "}");
        return false;
      }

      // ANSI COBOL-85 TEST AFTER: check UNTIL before augmenting so final value is not over-stepped.
      line(indent, prefix + "while (true) {");
      boolean innerTerm;
      if (index + 1 < clauses.size()) {
        innerTerm =
            emitVaryingLevel(stmt, clauses, index + 1, true, exitLbl, cycLbl, frame, indent + 1);
      } else {
        boolean bodyTerm;
        if (cycLbl != null) {
          line(indent + 1, cycLbl + ": {");
          bodyTerm = emitPerformBody(stmt, indent + 2);
          line(indent + 1, "}");
        } else {
          bodyTerm = emitPerformBody(stmt, indent + 1);
        }
        innerTerm = bodyTerm && !(frame != null && frame.emittedCycle);
      }
      if (!innerTerm) {
        line(indent + 1, "if (" + emitCondition(clause.until()) + ") {");
        line(indent + 2, "break;");
        line(indent + 1, "}");
        emitVaryingAugment(clause.target(), clause.by(), indent + 1);
        line(indent, "}");
        return false;
      }
      line(indent, "}");
      return true;
    }

    private void emitVaryingSet(IdentifierRef targetRef, Operand from, int indent) {
      ResolvedRef targetResolved = resolveRef(targetRef);
      if (targetResolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
        line(indent, idx.javaFieldName() + " = (int) (" + emitIntegerOperandAsLong(from) + ");");
        return;
      }
      ResolvedDataItem target = ((ResolvedRef.DataItemRef) targetResolved).item();
      if (target.isFloatingPoint()) {
        assignFromDouble(targetRef, target, toDoubleExpr(from), false, null, false, indent);
      } else {
        assignFromBigDecimal(targetRef, target, toBigDecimalExpr(from), false, null, false, indent);
      }
    }

    private void emitVaryingAugment(IdentifierRef targetRef, Operand by, int indent) {
      ResolvedRef targetResolved = resolveRef(targetRef);
      if (targetResolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
        line(indent, idx.javaFieldName() + " += (int) (" + emitIntegerOperandAsLong(by) + ");");
        return;
      }
      ResolvedDataItem target = ((ResolvedRef.DataItemRef) targetResolved).item();
      if (target.isFloatingPoint()) {
        String cur = toDoubleExpr(targetRef);
        String step = toDoubleExpr(by);
        assignFromDouble(
            targetRef, target, "(" + cur + " + " + step + ")", false, null, false, indent);
      } else {
        String cur = toBigDecimalExpr(targetRef);
        String step = toBigDecimalExpr(by);
        assignFromBigDecimal(
            targetRef, target, cur + ".add(" + step + ")", false, null, false, indent);
      }
    }

    private boolean emitPerformBody(PerformStmt stmt, int indent) {
      if (stmt.isInline()) {
        return emitStatements(stmt.inlineBody(), indent);
      }
      emitOutOfLinePerformCall(stmt, indent);
      return false;
    }

    private void emitOutOfLinePerformCall(PerformStmt stmt, int indent) {
      ProcedureTable.ResolvedProcedure startProc = program.resolveProcedure(stmt.target());
      int startPc = startProc.startPc();
      int endPc =
          stmt.thruTarget() != null
              ? program.resolveProcedure(stmt.thruTarget()).endPc()
              : startProc.endPc();
      if (mode == ControlFlowMode.DISPATCHER) {
        line(indent, "if (_cblExec(" + startPc + ", " + endPc + ") == _STOP) {");
        line(indent + 1, "return _STOP;");
        line(indent, "}");
        return;
      }
      emitStructuredCallRange(startPc, endPc, indent);
    }

    // --- EVALUATE ---

    private sealed interface EvalSnap
        permits EvalSnap.ConstBool,
            EvalSnap.BoolVar,
            EvalSnap.ZeroConst,
            EvalSnap.LongVar,
            EvalSnap.DoubleVar,
            EvalSnap.BigDecimalVar,
            EvalSnap.StringVar {
      record ConstBool(boolean value) implements EvalSnap {}

      record BoolVar(String varName) implements EvalSnap {}

      record ZeroConst() implements EvalSnap {}

      record LongVar(String varName) implements EvalSnap {}

      record DoubleVar(String varName) implements EvalSnap {}

      record BigDecimalVar(String varName) implements EvalSnap {}

      record StringVar(String varName, int width) implements EvalSnap {}
    }

    private boolean emitEvaluate(EvaluateStmt stmt, int indent) {
      if (stmt.whenBranches().isEmpty()) {
        return emitStatements(stmt.whenOther(), indent);
      }

      List<EvaluateStmt.EvaluateSubject> subjects = stmt.subjects();
      List<EvalSnap> snaps = new ArrayList<>(subjects.size());
      for (int i = 0; i < subjects.size(); i++) {
        EvaluateStmt.EvaluateSubject subj = subjects.get(i);
        boolean allAny = isEvaluateColumnAllAny(stmt.whenBranches(), i);
        snaps.add(emitEvaluateSubjectSnapshot(subj, allAny, indent));
      }

      boolean allWhenTerminated = true;
      for (int b = 0; b < stmt.whenBranches().size(); b++) {
        EvaluateStmt.WhenBranch branch = stmt.whenBranches().get(b);
        String cond = emitWhenBranchCondition(branch, snaps);
        String header = (b == 0 ? "if (" : "} else if (") + cond + ") {";
        line(indent, header);
        boolean branchTerm = emitStatements(branch.body(), indent + 1);
        allWhenTerminated &= branchTerm;
      }

      boolean whenOtherTerminated = false;
      if (!stmt.whenOther().isEmpty()) {
        line(indent, "} else {");
        whenOtherTerminated = emitStatements(stmt.whenOther(), indent + 1);
      }
      line(indent, "}");
      return allWhenTerminated && whenOtherTerminated;
    }

    private static boolean isEvaluateColumnAllAny(
        List<EvaluateStmt.WhenBranch> branches, int colIndex) {
      for (EvaluateStmt.WhenBranch branch : branches) {
        for (List<EvaluateStmt.EvaluateObject> tuple : branch.tuples()) {
          if (colIndex < tuple.size()
              && !(tuple.get(colIndex) instanceof EvaluateStmt.EvaluateObject.Any)) {
            return false;
          }
        }
      }
      return true;
    }

    private EvalSnap emitEvaluateSubjectSnapshot(
        EvaluateStmt.EvaluateSubject subj, boolean allAny, int indent) {
      return switch (subj) {
        case EvaluateStmt.EvaluateSubject.True ignored -> new EvalSnap.ConstBool(true);
        case EvaluateStmt.EvaluateSubject.False ignored -> new EvalSnap.ConstBool(false);
        case EvaluateStmt.EvaluateSubject.ConditionSubject(Condition cond, var ignored) -> {
          if (allAny) {
            yield new EvalSnap.ConstBool(true);
          }
          String tmp = nextTemp();
          line(indent, "boolean " + tmp + " = " + emitCondition(cond) + ";");
          yield new EvalSnap.BoolVar(tmp);
        }
        case EvaluateStmt.EvaluateSubject.ExprSubject(Expr expr, var ignored) -> {
          if (allAny) {
            yield new EvalSnap.ConstBool(true);
          }
          if (expr instanceof OperandExpr(IdentifierRef ref, var ignored2)
              && resolveRef(ref) instanceof ResolvedRef.ConditionNameRef) {
            String tmp = nextTemp();
            line(
                indent,
                "boolean "
                    + tmp
                    + " = "
                    + emitCondition(new ConditionNameCondition(ref, ref.span()))
                    + ";");
            yield new EvalSnap.BoolVar(tmp);
          }
          if (expr
                  instanceof
                  OperandExpr(
                      FigurativeLiteral(FigurativeKind kind, var ignoredAll, var ignored3),
                      var ignored2)
              && kind == FigurativeKind.ZERO) {
            yield new EvalSnap.ZeroConst();
          }
          if (isNumericOrZero(expr)) {
            if (exprContainsFloatingPoint(expr)) {
              String tmp = nextTemp();
              line(indent, "double " + tmp + " = " + emitDoubleExpr(expr) + ";");
              yield new EvalSnap.DoubleVar(tmp);
            }
            String exactLong = tryEmitExactLong(expr);
            if (exactLong != null) {
              String tmp = nextTemp();
              line(indent, "long " + tmp + " = " + exactLong + ";");
              yield new EvalSnap.LongVar(tmp);
            }
            useImport(IMPORT_BIG_DECIMAL);
            String tmp = nextTemp();
            line(indent, "BigDecimal " + tmp + " = " + emitBigDecimalExpr(expr) + ";");
            yield new EvalSnap.BigDecimalVar(tmp);
          }
          int width = inferAlphaSubjectWidth(expr);
          String tmp = nextTemp();
          line(indent, "String " + tmp + " = " + emitAlphaEvalOperand(expr, width) + ";");
          yield new EvalSnap.StringVar(tmp, width);
        }
      };
    }

    private int inferAlphaSubjectWidth(Expr expr) {
      if (expr instanceof OperandExpr opExpr) {
        if (opExpr.operand() instanceof IdentifierRef ref) {
          return resolve(ref).length();
        }
        if (opExpr.operand() instanceof StringLiteral str) {
          return Math.max(1, str.value().length());
        }
      }
      return 1;
    }

    private String emitWhenBranchCondition(EvaluateStmt.WhenBranch branch, List<EvalSnap> snaps) {
      List<String> tupleExprs = new ArrayList<>(branch.tuples().size());
      for (List<EvaluateStmt.EvaluateObject> tuple : branch.tuples()) {
        List<String> preds = new ArrayList<>(tuple.size());
        for (int i = 0; i < tuple.size(); i++) {
          EvaluateStmt.EvaluateObject obj = tuple.get(i);
          if (obj instanceof EvaluateStmt.EvaluateObject.Any) {
            continue;
          }
          preds.add(emitEvaluateObjectMatch(obj, snaps.get(i)));
        }
        if (preds.isEmpty()) {
          tupleExprs.add("true");
        } else if (preds.size() == 1) {
          tupleExprs.add(preds.get(0));
        } else {
          tupleExprs.add("(" + String.join(" && ", preds) + ")");
        }
      }
      if (tupleExprs.size() == 1) {
        return tupleExprs.get(0);
      }
      return String.join(" || ", tupleExprs);
    }

    private String emitEvaluateObjectMatch(EvaluateStmt.EvaluateObject obj, EvalSnap snap) {
      return switch (obj) {
        case EvaluateStmt.EvaluateObject.Any ignored -> "true";
        case EvaluateStmt.EvaluateObject.True ignored -> emitBoolMatch(snap, true);
        case EvaluateStmt.EvaluateObject.False ignored -> emitBoolMatch(snap, false);
        case EvaluateStmt.EvaluateObject.ConditionObj(Condition cond, var ignored) ->
            emitBoolExprMatch(snap, emitCondition(cond));
        case EvaluateStmt.EvaluateObject.ExprObj(
                boolean negated,
                Expr low,
                Expr high,
                var ignored) -> {
          if (snap instanceof EvalSnap.ConstBool || snap instanceof EvalSnap.BoolVar) {
            IdentifierRef ref = (IdentifierRef) ((OperandExpr) low).operand();
            String condExpr = emitCondition(new ConditionNameCondition(ref, ref.span()));
            if (negated) {
              condExpr = "(!" + condExpr + ")";
            }
            yield emitBoolExprMatch(snap, condExpr);
          }
          if (snap instanceof EvalSnap.StringVar(String varName, int width)) {
            useImport(IMPORT_CBL_DATA);
            String lowStr = emitAlphaEvalOperand(low, width);
            if (high == null) {
              yield "(CblData.cmpAlpha("
                  + varName
                  + ", "
                  + lowStr
                  + ") "
                  + (negated ? "!= 0)" : "== 0)");
            }
            String highStr = emitAlphaEvalOperand(high, width);
            String inRange =
                "(CblData.cmpAlpha("
                    + varName
                    + ", "
                    + lowStr
                    + ") >= 0 && CblData.cmpAlpha("
                    + varName
                    + ", "
                    + highStr
                    + ") <= 0)";
            yield negated ? "(!" + inRange + ")" : inRange;
          }
          if (snap instanceof EvalSnap.ZeroConst) {
            boolean numericObj = isNumericOrZero(low) && (high == null || isNumericOrZero(high));
            if (numericObj) {
              if (high == null) {
                String eq = emitNumericSnapCompare(snap, ComparisonOp.EQ, low);
                yield negated ? "(!" + eq + ")" : eq;
              }
              String ge = emitNumericSnapCompare(snap, ComparisonOp.GE, low);
              String le = emitNumericSnapCompare(snap, ComparisonOp.LE, high);
              String inRange = "(" + ge + " && " + le + ")";
              yield negated ? "(!" + inRange + ")" : inRange;
            }
            useImport(IMPORT_CBL_DATA);
            int lowWidth = inferAlphaSubjectWidth(low);
            String zeroLow = CodegenHelpers.repeatedCharExpr('0', lowWidth);
            String lowStr = emitAlphaEvalOperand(low, lowWidth);
            if (high == null) {
              yield "(CblData.cmpAlpha("
                  + zeroLow
                  + ", "
                  + lowStr
                  + ") "
                  + (negated ? "!= 0)" : "== 0)");
            }
            int highWidth = inferAlphaSubjectWidth(high);
            String zeroHigh = CodegenHelpers.repeatedCharExpr('0', highWidth);
            String highStr = emitAlphaEvalOperand(high, highWidth);
            String inRange =
                "(CblData.cmpAlpha("
                    + zeroLow
                    + ", "
                    + lowStr
                    + ") >= 0 && CblData.cmpAlpha("
                    + zeroHigh
                    + ", "
                    + highStr
                    + ") <= 0)";
            yield negated ? "(!" + inRange + ")" : inRange;
          }
          // Numeric snapshot comparison
          if (high == null) {
            String eq = emitNumericSnapCompare(snap, ComparisonOp.EQ, low);
            yield negated ? "(!" + eq + ")" : eq;
          }
          String ge = emitNumericSnapCompare(snap, ComparisonOp.GE, low);
          String le = emitNumericSnapCompare(snap, ComparisonOp.LE, high);
          String inRange = "(" + ge + " && " + le + ")";
          yield negated ? "(!" + inRange + ")" : inRange;
        }
      };
    }

    private static String emitBoolMatch(EvalSnap snap, boolean expected) {
      if (snap instanceof EvalSnap.ConstBool(boolean val)) {
        return val == expected ? "true" : "false";
      }
      String varName = ((EvalSnap.BoolVar) snap).varName();
      return expected ? varName : "(!" + varName + ")";
    }

    private static String emitBoolExprMatch(EvalSnap snap, String condExpr) {
      if (snap instanceof EvalSnap.ConstBool(boolean val)) {
        return val ? "(" + condExpr + ")" : "(!(" + condExpr + "))";
      }
      String varName = ((EvalSnap.BoolVar) snap).varName();
      return "(" + varName + " == (" + condExpr + "))";
    }

    private String emitNumericSnapCompare(EvalSnap snap, ComparisonOp op, Expr rhs) {
      String opSym = opSymbol(op);
      return switch (snap) {
        case EvalSnap.ZeroConst ignored -> {
          if (exprContainsFloatingPoint(rhs)) {
            yield "(0.0d " + opSym + " " + emitDoubleExpr(rhs) + ")";
          }
          String rhsLong = tryEmitExactLong(rhs);
          if (rhsLong != null) {
            yield "(0L " + opSym + " " + rhsLong + ")";
          }
          useImport(IMPORT_BIG_DECIMAL);
          yield "(BigDecimal.ZERO.compareTo(" + emitBigDecimalExpr(rhs) + ") " + opSym + " 0)";
        }
        case EvalSnap.DoubleVar(String v) ->
            "(" + v + " " + opSym + " " + emitDoubleExpr(rhs) + ")";
        case EvalSnap.LongVar(String v) -> {
          if (exprContainsFloatingPoint(rhs)) {
            yield "(((double) " + v + ") " + opSym + " " + emitDoubleExpr(rhs) + ")";
          }
          String rhsLong = tryEmitExactLong(rhs);
          if (rhsLong != null) {
            yield "(" + v + " " + opSym + " " + rhsLong + ")";
          }
          useImport(IMPORT_BIG_DECIMAL);
          yield "(BigDecimal.valueOf("
              + v
              + ").compareTo("
              + emitBigDecimalExpr(rhs)
              + ") "
              + opSym
              + " 0)";
        }
        case EvalSnap.BigDecimalVar(String v) -> {
          if (exprContainsFloatingPoint(rhs)) {
            yield "(" + v + ".doubleValue() " + opSym + " " + emitDoubleExpr(rhs) + ")";
          }
          yield "(" + v + ".compareTo(" + emitBigDecimalExpr(rhs) + ") " + opSym + " 0)";
        }
        default -> throw new IllegalStateException("Expected numeric snapshot: " + snap);
      };
    }

    private String emitAlphaEvalOperand(Expr expr, int subjectWidth) {
      Operand op = ((OperandExpr) expr).operand();
      return switch (op) {
        case IdentifierRef ref -> emitRead(ref);
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case FigurativeLiteral fig ->
            fig.kind() == FigurativeKind.SPACE
                ? "\"\""
                : emitFigurativeForWidth(fig, Math.max(1, subjectWidth));
        case NumericLiteral ignored ->
            throw new IllegalArgumentException(
                "Numeric literal cannot be compared alphanumerically in EVALUATE");
        case FunctionCall fn -> emitAlphaFunctionCall(fn);
      };
    }

    // --- DISPLAY ---

    private void emitDisplay(DisplayStmt stmt, int indent) {
      List<Operand> operands = stmt.operands();
      if (stmt.target() == DisplayTarget.ENVIRONMENT_NAME) {
        StringBuilder expr = new StringBuilder();
        for (int i = 0; i < operands.size(); i++) {
          if (i > 0) {
            expr.append(" + ");
          }
          expr.append(emitDisplayOperand(operands.get(i)));
        }
        line(
            indent,
            "_cblCtx.console().setEnvironmentName(" + (expr.isEmpty() ? "\"\"" : expr) + ");");
        return;
      }
      String stream = stmt.target() == DisplayTarget.SYSERR ? "System.err" : "System.out";
      if (operands.isEmpty()) {
        if (!stmt.noAdvancing()) {
          line(indent, stream + ".println();");
        }
        return;
      }
      String printCall = stmt.noAdvancing() ? stream + ".print" : stream + ".println";
      if (operands.size() > DISPLAY_STRING_BUILDER_THRESHOLD) {
        String sb = nextTemp();
        line(indent, "StringBuilder " + sb + " = new StringBuilder();");
        for (Operand op : operands) {
          line(indent, sb + ".append(" + emitDisplayOperand(op) + ");");
        }
        line(indent, printCall + "(" + sb + ".toString());");
        return;
      }
      StringBuilder expr = new StringBuilder();
      for (int i = 0; i < operands.size(); i++) {
        if (i > 0) {
          expr.append(" + ");
        }
        expr.append(emitDisplayOperand(operands.get(i)));
      }
      line(indent, printCall + "(" + expr + ");");
    }

    // Always emits an expression of static Java type String so adjacent operands concatenate, never
    // add.
    private String emitDisplayOperand(Operand op) {
      return switch (op) {
        case IdentifierRef ref -> {
          ResolvedRef resolved = resolveRef(ref);
          if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            yield "String.valueOf(" + idx.javaFieldName() + ")";
          }
          ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
          String readExpr = emitRead(ref);
          if (ref.hasRefMod()) {
            yield readExpr;
          }
          yield switch (item.javaType()) {
            case STRING -> readExpr;
            case INT -> "String.valueOf(" + readExpr + ")";
            case LONG -> {
              useImport(IMPORT_CBL_DATA);
              yield "CblData.fmtLong(" + readExpr + ", " + item.integerDigits() + ")";
            }
            case BIG_DECIMAL -> {
              useImport(IMPORT_CBL_DATA);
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
        case FigurativeLiteral fig -> emitFigurativeSingleChar(fig);
        case FunctionCall fn -> emitDisplayFunctionCall(fn);
      };
    }

    // --- MOVE ---

    private void emitMove(MoveStmt stmt, int indent) {
      if (stmt.targets().isEmpty()) {
        throw new IllegalArgumentException("MOVE requires at least one target");
      }
      if (stmt.corresponding()) {
        IdentifierRef srcRef = (IdentifierRef) stmt.source();
        List<AnalyzedProgram.CorrespondingPair> pairs = program.correspondingPairs(stmt);
        for (AnalyzedProgram.CorrespondingPair pair : pairs) {
          IdentifierRef dstRef =
              pair.targetRef() != null ? pair.targetRef() : stmt.targets().getFirst();
          String srcOff = emitOffsetExpr(pair.source(), srcRef.subscripts());
          String dstOff = emitOffsetExpr(pair.target(), dstRef.subscripts());
          emitMoveFromItem(
              pair.source(),
              emitReadAtOffset(pair.source(), srcOff),
              false,
              pair.target(),
              dstOff,
              indent);
        }
        return;
      }

      List<IdentifierRef> targetRefs = stmt.targets();
      List<ResolvedDataItem> targets = new ArrayList<>(targetRefs.size());
      boolean anyGroupTarget = false;
      boolean anyNonGroupTarget = false;
      for (IdentifierRef ref : targetRefs) {
        ResolvedDataItem t = resolve(ref);
        targets.add(t);
        if (t.isGroup()) {
          anyGroupTarget = true;
        } else {
          anyNonGroupTarget = true;
        }
      }
      Operand source = stmt.source();
      if (source instanceof FunctionCall fn) {
        boolean fnNumeric = isFunctionNumeric(fn);
        String fnExpr = fnNumeric ? emitNumericFunctionAsBigDecimal(fn) : emitAlphaFunctionCall(fn);
        if (targets.size() > 1) {
          String tmp = nextTemp();
          line(indent, (fnNumeric ? "BigDecimal " : "String ") + tmp + " = " + fnExpr + ";");
          fnExpr = tmp;
        }
        for (int i = 0; i < targets.size(); i++) {
          ResolvedDataItem dst = targets.get(i);
          IdentifierRef dstRef = targetRefs.get(i);
          if (dstRef.hasRefMod()) {
            String strVal = fnNumeric ? fnExpr + ".toPlainString()" : fnExpr;
            line(indent, emitWriteStmt(dstRef, strVal));
          } else if (fnNumeric) {
            if (dst.isNumeric() || dst.isNumericEdited()) {
              assignFromBigDecimal(dstRef, dst, fnExpr, false, null, false, indent);
            } else {
              useImport(IMPORT_CBL_DATA);
              String s =
                  dst.isJustifiedRight()
                      ? "CblData.fixAlphaRight("
                          + fnExpr
                          + ".toPlainString(), "
                          + dst.length()
                          + ")"
                      : "CblData.fixAlpha(" + fnExpr + ".toPlainString(), " + dst.length() + ")";
              line(indent, emitWriteStmt(dstRef, s));
            }
          } else {
            String dstOff = emitOffsetExpr(dst, dstRef.subscripts());
            emitMoveStringExprToTarget(fnExpr, dst, dstOff, indent);
          }
        }
        return;
      }
      if (source instanceof IdentifierRef srcRef) {
        ResolvedDataItem src = resolve(srcRef);
        boolean srcRefMod = srcRef.hasRefMod();
        boolean needNativeSrc =
            srcRefMod
                || src.isGroup()
                || anyNonGroupTarget
                || !src.isBufferBacked()
                || src.isString();
        String srcNativeExpr = null;
        if (needNativeSrc) {
          srcNativeExpr = emitRead(srcRef);
          if (targets.size() > 1) {
            String tmp = nextTemp();
            String typeName = srcRefMod ? "String" : javaTypeName(src.javaType());
            line(indent, typeName + " " + tmp + " = " + srcNativeExpr + ";");
            srcNativeExpr = tmp;
          }
        }
        boolean needRawAlphaSrc =
            !srcRefMod
                && !src.isGroup()
                && anyGroupTarget
                && src.isBufferBacked()
                && !src.isString();
        String srcRawAlphaExpr = null;
        if (needRawAlphaSrc) {
          useImport(IMPORT_CBL_CODEC);
          String rawExpr =
              "CblCodec.getAlpha("
                  + src.recordBuffer().javaFieldName()
                  + ", "
                  + emitOffsetExpr(src, srcRef.subscripts())
                  + ", "
                  + src.byteLength()
                  + ")";
          if (targets.size() > 1) {
            String tmp = nextTemp();
            line(indent, "String " + tmp + " = " + rawExpr + ";");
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
            line(indent, emitWriteStmt(dstRef, srcStr));
            continue;
          }
          boolean isGroupTransfer = !srcRefMod && (src.isGroup() || dst.isGroup());
          if (isGroupTransfer) {
            String srcStr;
            if (src.isGroup() || src.isString()) {
              srcStr = srcNativeExpr;
            } else if (srcRawAlphaExpr != null) {
              srcStr = srcRawAlphaExpr;
            } else {
              srcStr = emitNumericItemAsAlpha(src, srcNativeExpr);
            }
            if (dst.isJustifiedRight()) {
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      emitOffsetExpr(dst, dstRef.subscripts()),
                      "CblData.fixAlphaRight(" + srcStr + ", " + dst.length() + ")"));
            } else if (dst.isBufferBacked()) {
              useImport(IMPORT_CBL_CODEC);
              line(
                  indent,
                  "CblCodec.putAlpha("
                      + dst.recordBuffer().javaFieldName()
                      + ", "
                      + emitOffsetExpr(dst, dstRef.subscripts())
                      + ", "
                      + dst.byteLength()
                      + ", "
                      + srcStr
                      + ");");
            } else if (dst.isString()) {
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  dst.javaFieldName()
                      + " = CblData.fixAlpha("
                      + srcStr
                      + ", "
                      + dst.length()
                      + ");");
            } else {
              useImport(IMPORT_CBL_DATA);
              assignFromBigDecimal(
                  dstRef, dst, "CblData.parseDec(" + srcStr + ")", false, null, false, indent);
            }
          } else {
            String dstOff = emitOffsetExpr(dst, dstRef.subscripts());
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
                          : emitFigurativeForWidth(f, target.length());
                };
            line(indent, emitWriteStmt(dstRef, strExpr));
          } else {
            String dstOff = emitOffsetExpr(target, dstRef.subscripts());
            emitMoveFromLiteral(lit, target, dstOff, indent);
          }
        }
      }
    }

    private String emitNumericItemAsAlpha(ResolvedDataItem src, String srcNativeExpr) {
      return switch (src.javaType()) {
        case STRING -> srcNativeExpr;
        case INT -> "String.valueOf(" + srcNativeExpr + ")";
        case LONG -> {
          useImport(IMPORT_CBL_DATA);
          yield "CblData.intToAlpha("
              + srcNativeExpr
              + ", "
              + src.integerDigits()
              + ", "
              + src.integerDigits()
              + ")";
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_DATA);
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

    private void emitMoveStringExprToTarget(
        String strExpr, ResolvedDataItem dst, String dstOff, int indent) {
      if (dst.isAlphanumericEdited()) {
        useImport(IMPORT_CBL_EDIT);
        line(
            indent,
            emitWriteStmtAtOffset(
                dst,
                dstOff,
                "CblEdit.formatAlphanumericEdited("
                    + strExpr
                    + ", "
                    + CodegenHelpers.escapeJavaString(dst.effectiveEditMask())
                    + ")"));
      } else if (dst.isJustifiedRight()) {
        useImport(IMPORT_CBL_DATA);
        line(
            indent,
            emitWriteStmtAtOffset(
                dst, dstOff, "CblData.fixAlphaRight(" + strExpr + ", " + dst.length() + ")"));
      } else if (dst.isBufferBacked()) {
        line(indent, emitWriteStmtAtOffset(dst, dstOff, strExpr));
      } else {
        useImport(IMPORT_CBL_DATA);
        line(
            indent,
            emitWriteStmtAtOffset(
                dst, dstOff, "CblData.fixAlpha(" + strExpr + ", " + dst.length() + ")"));
      }
    }

    private void emitMoveFromItem(
        ResolvedDataItem src, String srcExpr, ResolvedDataItem dst, String dstOff, int indent) {
      emitMoveFromItem(src, srcExpr, false, dst, dstOff, indent);
    }

    private void emitMoveFromItem(
        ResolvedDataItem src,
        String srcExpr,
        boolean srcRefMod,
        ResolvedDataItem dst,
        String dstOff,
        int indent) {
      // De-editing: NUMERIC_EDITED source -> NUMERIC or NUMERIC_EDITED target
      if (!srcRefMod && src.isNumericEdited() && (dst.isNumeric() || dst.isNumericEdited())) {
        useImport(IMPORT_CBL_EDIT);
        String deeditExpr =
            "CblEdit.deeditNumeric("
                + srcExpr
                + ", "
                + CodegenHelpers.escapeJavaString(src.effectiveEditMask())
                + ")";
        if (dst.isNumericEdited()) {
          line(
              indent,
              emitWriteStmtAtOffset(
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
          line(indent, emitWriteStmtAtOffset(dst, dstOff, fit));
        }
        return;
      }

      // Formatting: numeric source -> NUMERIC_EDITED target
      if (dst.isNumericEdited()) {
        useImport(IMPORT_CBL_EDIT);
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
                useImport(IMPORT_CBL_DATA);
                yield "CblEdit.formatNumericEdited(CblData.floatToDec("
                    + srcExpr
                    + "), "
                    + maskLit
                    + ", "
                    + dst.isBlankWhenZero()
                    + ")";
              }
              case DOUBLE -> {
                useImport(IMPORT_CBL_DATA);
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
        line(indent, emitWriteStmtAtOffset(dst, dstOff, formatted));
        return;
      }

      // Formatting: any compatible source -> ALPHANUMERIC_EDITED target
      if (dst.isAlphanumericEdited()) {
        useImport(IMPORT_CBL_EDIT);
        String rawStr =
            (srcRefMod || src.isString()) ? srcExpr : emitNumericItemAsAlpha(src, srcExpr);
        line(
            indent,
            emitWriteStmtAtOffset(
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
          if (srcRefMod) {
            emitMoveStringExprToTarget(srcExpr, dst, dstOff, indent);
            return;
          }
          switch (src.javaType()) {
            case STRING -> {
              if (dst.isJustifiedRight()) {
                useImport(IMPORT_CBL_DATA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        "CblData.fixAlphaRight(" + srcExpr + ", " + dst.length() + ")"));
              } else if (dst.isBufferBacked() || src.length() == dst.length()) {
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
              } else {
                useImport(IMPORT_CBL_DATA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst, dstOff, "CblData.fixAlpha(" + srcExpr + ", " + dst.length() + ")"));
              }
            }
            case LONG -> {
              if (dst.isAlphabetic()) {
                throw new IllegalArgumentException(
                    "Cannot MOVE numeric item to PIC A: " + dst.cobolName());
              }
              useImport(IMPORT_CBL_DATA);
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
              line(indent, emitWriteStmtAtOffset(dst, dstOff, alpha));
            }
            case BIG_DECIMAL -> {
              if (dst.isAlphabetic() || src.fractionalDigits() != 0) {
                throw new IllegalArgumentException(
                    "Cannot MOVE fractional/incompatible item to " + dst.cobolName());
              }
              useImport(IMPORT_CBL_DATA);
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
              line(indent, emitWriteStmtAtOffset(dst, dstOff, alpha));
            }
            case FLOAT, DOUBLE, INT, OBJECT_REF ->
                throw new IllegalArgumentException(
                    "Cannot MOVE floating-point/index/object item to string target: "
                        + dst.cobolName());
          }
        }
        case LONG -> {
          if (dst.isComp5()) {
            useImport(IMPORT_CBL_DATA);
            int bytes = dst.comp5ByteWidth();
            String expr =
                switch (src.javaType()) {
                  case LONG ->
                      "CblData.fixComp5Long(" + srcExpr + ", " + bytes + ", " + dst.signed() + ")";
                  case BIG_DECIMAL ->
                      "CblData.decToComp5Long("
                          + srcExpr
                          + ", "
                          + bytes
                          + ", "
                          + dst.signed()
                          + ", false)";
                  case FLOAT ->
                      "CblData.decToComp5Long(CblData.floatToDec("
                          + srcExpr
                          + "), "
                          + bytes
                          + ", "
                          + dst.signed()
                          + ", false)";
                  case DOUBLE ->
                      "CblData.decToComp5Long(CblData.doubleToDec("
                          + srcExpr
                          + "), "
                          + bytes
                          + ", "
                          + dst.signed()
                          + ", false)";
                  case STRING, INT, OBJECT_REF ->
                      throw new IllegalArgumentException(
                          "Cannot MOVE string/index/object item to COMP-5 target: "
                              + dst.cobolName());
                };
            line(indent, emitWriteStmtAtOffset(dst, dstOff, expr));
            return;
          }
          if (dst.scalingPositions() > 0) {
            useImport(IMPORT_CBL_DATA);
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
                          "Cannot MOVE string/index/object item to LONG target: "
                              + dst.cobolName());
                };
            line(indent, emitWriteStmtAtOffset(dst, dstOff, expr));
            return;
          }
          long mod = CodegenHelpers.pow10Long(dst.integerDigits());
          switch (src.javaType()) {
            case LONG -> {
              if (!src.isComp5()
                  && src.integerDigits() <= dst.integerDigits()
                  && (!src.signed() || dst.signed())) {
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
              } else {
                useImport(IMPORT_CBL_DATA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        "CblData.fixLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
              }
            }
            case BIG_DECIMAL -> {
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.decToLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
            }
            case FLOAT -> {
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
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
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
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
            useImport(IMPORT_CBL_DATA);
            useImport(IMPORT_BIG_DECIMAL);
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
            line(
                indent,
                emitWriteStmtAtOffset(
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
              useImport(IMPORT_BIG_DECIMAL);
              if (!src.isComp5()
                  && src.integerDigits() <= dst.integerDigits()
                  && dst.fractionalDigits() == 0
                  && (!src.signed() || dst.signed())) {
                line(
                    indent,
                    emitWriteStmtAtOffset(dst, dstOff, "BigDecimal.valueOf(" + srcExpr + ")"));
              } else {
                useImport(IMPORT_CBL_DATA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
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
              if (src.integerDigits() <= dst.integerDigits()
                  && src.fractionalDigits() == dst.fractionalDigits()
                  && (!src.signed() || dst.signed())) {
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
              } else {
                useImport(IMPORT_CBL_DATA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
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
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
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
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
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
            case LONG, FLOAT -> line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            case BIG_DECIMAL ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".floatValue() + 0.0f"));
            case DOUBLE ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, "(float) " + srcExpr + " + 0.0f"));
            case STRING, INT ->
                throw new IllegalArgumentException(
                    "Cannot MOVE string/index item to FLOAT target: " + dst.cobolName());
          }
        }
        case DOUBLE -> {
          switch (src.javaType()) {
            case LONG, FLOAT, DOUBLE -> line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            case BIG_DECIMAL ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".doubleValue() + 0.0d"));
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

    private void emitMoveFromLiteral(Literal lit, ResolvedDataItem dst, String dstOff, int indent) {
      if (dst.isNumericEdited()) {
        useImport(IMPORT_CBL_EDIT);
        String maskLit = CodegenHelpers.escapeJavaString(dst.effectiveEditMask());
        if (isZeroFigurative(lit)) {
          line(
              indent,
              emitWriteStmtAtOffset(
                  dst,
                  dstOff,
                  "CblEdit.formatNumericEdited(0L, "
                      + maskLit
                      + ", "
                      + dst.isBlankWhenZero()
                      + ")"));
          return;
        }
        if (lit instanceof NumericLiteral num) {
          useImport(IMPORT_BIG_DECIMAL);
          line(
              indent,
              emitWriteStmtAtOffset(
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
        useImport(IMPORT_CBL_EDIT);
        String rawStr =
            switch (lit) {
              case StringLiteral s -> CodegenHelpers.escapeJavaString(s.value());
              case FigurativeLiteral f -> emitFigurativeForWidth(f, dst.length());
              case NumericLiteral n ->
                  CodegenHelpers.escapeJavaString(CodegenHelpers.stripLeadingSign(n.raw()));
            };
        line(
            indent,
            emitWriteStmtAtOffset(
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
              line(indent, emitWriteStmtAtOffset(dst, dstOff, fitted));
            }
            case FigurativeLiteral fig ->
                line(
                    indent,
                    emitWriteStmtAtOffset(dst, dstOff, emitFigurativeForWidth(fig, dst.length())));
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
              line(indent, emitWriteStmtAtOffset(dst, dstOff, fitted));
            }
          }
        }
        case LONG -> {
          if (isZeroFigurative(lit)) {
            line(indent, emitWriteStmtAtOffset(dst, dstOff, "0L"));
          } else if (lit instanceof NumericLiteral num) {
            String fitted;
            if (dst.isComp5()) {
              fitted =
                  CodegenHelpers.fitComp5LongLiteralExpr(
                      num.value(), dst.comp5ByteWidth(), dst.signed());
            } else if (dst.scalingPositions() > 0) {
              useImport(IMPORT_CBL_DATA);
              fitted =
                  "CblData.fixScaledLong("
                      + num.value().longValue()
                      + "L, "
                      + dst.storageDigits()
                      + ", "
                      + dst.scalingPositions()
                      + ", "
                      + dst.signed()
                      + ")";
            } else {
              fitted =
                  CodegenHelpers.fitLongLiteralExpr(num.value(), dst.integerDigits(), dst.signed());
            }
            line(indent, emitWriteStmtAtOffset(dst, dstOff, fitted));
          } else {
            throw new IllegalArgumentException(
                "Cannot MOVE non-numeric literal to LONG: " + dst.cobolName());
          }
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          if (isZeroFigurative(lit)) {
            line(
                indent,
                emitWriteStmtAtOffset(
                    dst, dstOff, CodegenHelpers.zeroBigDecimalExpr(dst.fractionalDigits())));
          } else if (lit instanceof NumericLiteral num) {
            String fitted;
            if (dst.scalingPositions() != 0) {
              useImport(IMPORT_CBL_DATA);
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
            line(indent, emitWriteStmtAtOffset(dst, dstOff, fitted));
          } else {
            throw new IllegalArgumentException(
                "Cannot MOVE non-numeric literal to BIG_DECIMAL: " + dst.cobolName());
          }
        }
        case FLOAT -> {
          if (isZeroFigurative(lit)) {
            line(indent, emitWriteStmtAtOffset(dst, dstOff, "0.0f"));
          } else if (lit instanceof NumericLiteral num) {
            line(
                indent,
                emitWriteStmtAtOffset(
                    dst, dstOff, CodegenHelpers.safeFloatLiteralExpr(num.value())));
          } else {
            throw new IllegalArgumentException(
                "Cannot MOVE non-numeric literal to FLOAT: " + dst.cobolName());
          }
        }
        case DOUBLE -> {
          if (isZeroFigurative(lit)) {
            line(indent, emitWriteStmtAtOffset(dst, dstOff, "0.0d"));
          } else if (lit instanceof NumericLiteral num) {
            line(
                indent,
                emitWriteStmtAtOffset(
                    dst, dstOff, CodegenHelpers.safeDoubleLiteralExpr(num.value())));
          } else {
            throw new IllegalArgumentException(
                "Cannot MOVE non-numeric literal to DOUBLE: " + dst.cobolName());
          }
        }
        case INT ->
            throw new IllegalArgumentException(
                "Cannot MOVE literal to USAGE INDEX: " + dst.cobolName());
      }
    }

    // --- Arithmetic: ADD / SUBTRACT / MULTIPLY / DIVIDE / COMPUTE ---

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
      String seVar = nextTemp();
      String excVar = nextTemp();
      line(indent, "boolean " + seVar + " = false;");
      line(indent, "try {");
      body.emit(seVar, indent + 1);
      line(indent, "} catch (java.lang.ArithmeticException " + excVar + ") {");
      line(indent + 1, seVar + " = true;");
      line(indent, "}");
      return emitSizeErrorBranches(seVar, onSizeError, notOnSizeError, indent);
    }

    private boolean emitSizeErrorBranches(
        String seVar, List<Statement> onSizeError, List<Statement> notOnSizeError, int indent) {
      boolean hasOn = !onSizeError.isEmpty();
      boolean hasNotOn = !notOnSizeError.isEmpty();
      if (hasOn && hasNotOn) {
        line(indent, "if (" + seVar + ") {");
        boolean onTerm = emitStatements(onSizeError, indent + 1);
        line(indent, "} else {");
        boolean notOnTerm = emitStatements(notOnSizeError, indent + 1);
        line(indent, "}");
        return onTerm && notOnTerm;
      }
      if (hasOn) {
        line(indent, "if (" + seVar + ") {");
        emitStatements(onSizeError, indent + 1);
        line(indent, "}");
        return false;
      }
      if (hasNotOn) {
        line(indent, "if (!" + seVar + ") {");
        emitStatements(notOnSizeError, indent + 1);
        line(indent, "}");
        return false;
      }
      return false;
    }

    private void emitTargetAssignment(
        String assignmentStmt, String seVar, boolean wrapPerTarget, int indent) {
      if (seVar != null && wrapPerTarget) {
        String excVar = nextTemp();
        line(indent, "try {");
        line(indent + 1, assignmentStmt);
        line(indent, "} catch (java.lang.ArithmeticException " + excVar + ") {");
        line(indent + 1, seVar + " = true;");
        line(indent, "}");
      } else {
        line(indent, assignmentStmt);
      }
    }

    private boolean emitAdd(AddStmt stmt, int indent) {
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
        boolean rounded = stmt.isToRounded(0);
        List<AnalyzedProgram.CorrespondingPair> pairs = program.correspondingPairs(stmt);
        boolean wrapEach = checkOverflow && pairs.size() > 1;
        for (AnalyzedProgram.CorrespondingPair pair : pairs) {
          emitCorrespondingArithPair(
              pair.source(),
              srcRef.subscripts(),
              pair.target(),
              dstRef.subscripts(),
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
        List<ResolvedTarget> targets = resolveOperandTargets(stmt.toOperands(), stmt.toRounded());
        boolean srcDouble = anyFloatingPoint(stmt.addends());
        if (targets.size() == 1 && (srcDouble || targets.get(0).item().isFloatingPoint())) {
          ResolvedTarget target = targets.get(0);
          String sumExpr = sumDouble(stmt.addends(), indent);
          assignFromDouble(
              target.ref(),
              target.item(),
              "(" + toDoubleRef(target.ref()) + " + " + sumExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
          return;
        }
        String sumExpr =
            srcDouble ? sumDouble(stmt.addends(), indent) : sumBigDecimal(stmt.addends(), indent);
        if (targets.size() > 1 && stmt.addends().size() <= SUM_ACCUMULATOR_THRESHOLD) {
          String tmp = nextTemp();
          line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + sumExpr + ";");
          sumExpr = tmp;
        }
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (ResolvedTarget target : targets) {
          ResolvedDataItem item = target.item();
          if (srcDouble) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " + " + sumExpr + ")",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else if (item.isFloatingPoint()) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " + " + sumExpr + ".doubleValue())",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else {
            assignFromBigDecimal(
                target.ref(),
                item,
                toBigDecimalRef(target.ref()) + ".add(" + sumExpr + ")",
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
      List<ResolvedTarget> targets = resolveArithmeticTargets(stmt.givingTargets());
      boolean useDouble = anyFloatingPoint(allSources);
      if (useDouble) {
        String sumExpr = sumDouble(allSources, indent);
        if (allSources.size() > SUM_ACCUMULATOR_THRESHOLD) {
          boolean wrapEach = checkOverflow && targets.size() > 1;
          for (ResolvedTarget target : targets) {
            assignFromDouble(
                target.ref(), target.item(), sumExpr, target.rounded(), seVar, wrapEach, indent);
          }
        } else {
          assignDoubleToTargets(sumExpr, targets, seVar, indent);
        }
      } else {
        String sumExpr = sumBigDecimal(allSources, indent);
        if (allSources.size() > SUM_ACCUMULATOR_THRESHOLD) {
          boolean wrapEach = checkOverflow && targets.size() > 1;
          for (ResolvedTarget target : targets) {
            assignFromBigDecimal(
                target.ref(), target.item(), sumExpr, target.rounded(), seVar, wrapEach, indent);
          }
        } else {
          assignBigDecimalToTargets(sumExpr, targets, seVar, indent);
        }
      }
    }

    private boolean emitSubtract(SubtractStmt stmt, int indent) {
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
        boolean rounded = stmt.isFromRounded(0);
        List<AnalyzedProgram.CorrespondingPair> pairs = program.correspondingPairs(stmt);
        boolean wrapEach = checkOverflow && pairs.size() > 1;
        for (AnalyzedProgram.CorrespondingPair pair : pairs) {
          emitCorrespondingArithPair(
              pair.source(),
              srcRef.subscripts(),
              pair.target(),
              dstRef.subscripts(),
              false,
              rounded,
              seVar,
              wrapEach,
              indent);
        }
        return;
      }
      if (stmt.givingTargets().isEmpty()) {
        List<ResolvedTarget> targets =
            resolveOperandTargets(stmt.fromOperands(), stmt.fromRounded());
        boolean srcDouble = anyFloatingPoint(stmt.subtrahends());
        if (targets.size() == 1 && (srcDouble || targets.get(0).item().isFloatingPoint())) {
          ResolvedTarget target = targets.get(0);
          String subExpr = sumDouble(stmt.subtrahends(), indent);
          assignFromDouble(
              target.ref(),
              target.item(),
              "(" + toDoubleRef(target.ref()) + " - " + subExpr + ")",
              target.rounded(),
              seVar,
              false,
              indent);
          return;
        }
        String subExpr =
            srcDouble
                ? sumDouble(stmt.subtrahends(), indent)
                : sumBigDecimal(stmt.subtrahends(), indent);
        if (targets.size() > 1 && stmt.subtrahends().size() <= SUM_ACCUMULATOR_THRESHOLD) {
          String tmp = nextTemp();
          line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + subExpr + ";");
          subExpr = tmp;
        }
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (ResolvedTarget target : targets) {
          ResolvedDataItem item = target.item();
          if (srcDouble) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " - " + subExpr + ")",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else if (item.isFloatingPoint()) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " - " + subExpr + ".doubleValue())",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else {
            assignFromBigDecimal(
                target.ref(),
                item,
                toBigDecimalRef(target.ref()) + ".subtract(" + subExpr + ")",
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
      List<ResolvedTarget> targets = resolveArithmeticTargets(stmt.givingTargets());
      boolean useDouble = anyFloatingPoint(stmt.subtrahends()) || isFloatingPoint(minuend);
      if (useDouble) {
        String subExpr = sumDouble(stmt.subtrahends(), indent);
        assignDoubleToTargets(
            "(" + toDoubleExpr(minuend) + " - " + subExpr + ")", targets, seVar, indent);
      } else {
        String subExpr = sumBigDecimal(stmt.subtrahends(), indent);
        assignBigDecimalToTargets(
            toBigDecimalExpr(minuend) + ".subtract(" + subExpr + ")", targets, seVar, indent);
      }
    }

    private boolean emitMultiply(MultiplyStmt stmt, int indent) {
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
        List<ResolvedTarget> targets = resolveOperandTargets(stmt.byOperands(), stmt.byRounded());
        boolean srcDouble = isFloatingPoint(stmt.factor());
        if (targets.size() == 1 && (srcDouble || targets.get(0).item().isFloatingPoint())) {
          ResolvedTarget target = targets.get(0);
          assignFromDouble(
              target.ref(),
              target.item(),
              "(" + toDoubleRef(target.ref()) + " * " + toDoubleExpr(stmt.factor()) + ")",
              target.rounded(),
              seVar,
              false,
              indent);
          return;
        }
        String factorExpr =
            srcDouble ? toDoubleExpr(stmt.factor()) : toBigDecimalExpr(stmt.factor());
        if (targets.size() > 1) {
          String tmp = nextTemp();
          line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + factorExpr + ";");
          factorExpr = tmp;
        }
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (ResolvedTarget target : targets) {
          ResolvedDataItem item = target.item();
          if (srcDouble) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " * " + factorExpr + ")",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else if (item.isFloatingPoint()) {
            assignFromDouble(
                target.ref(),
                item,
                "(" + toDoubleRef(target.ref()) + " * " + factorExpr + ".doubleValue())",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else {
            assignFromBigDecimal(
                target.ref(),
                item,
                toBigDecimalRef(target.ref()) + ".multiply(" + factorExpr + ")",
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
      List<ResolvedTarget> targets = resolveArithmeticTargets(stmt.givingTargets());
      boolean useDouble = isFloatingPoint(stmt.factor()) || isFloatingPoint(right);
      if (useDouble) {
        assignDoubleToTargets(
            "(" + toDoubleExpr(stmt.factor()) + " * " + toDoubleExpr(right) + ")",
            targets,
            seVar,
            indent);
      } else {
        assignBigDecimalToTargets(
            toBigDecimalExpr(stmt.factor()) + ".multiply(" + toBigDecimalExpr(right) + ")",
            targets,
            seVar,
            indent);
      }
    }

    private boolean emitDivide(DivideStmt stmt, int indent) {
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
        List<ResolvedTarget> targets =
            resolveOperandTargets(stmt.secondOperands(), stmt.secondRounded());
        boolean srcDouble = isFloatingPoint(stmt.first());
        if (targets.size() == 1 && (srcDouble || targets.get(0).item().isFloatingPoint())) {
          ResolvedTarget target = targets.get(0);
          useImport(IMPORT_CBL_DATA);
          assignFromDouble(
              target.ref(),
              target.item(),
              "CblData.divDouble("
                  + toDoubleRef(target.ref())
                  + ", "
                  + toDoubleExpr(stmt.first())
                  + ")",
              target.rounded(),
              seVar,
              false,
              indent);
          return;
        }
        String divExpr = srcDouble ? toDoubleExpr(stmt.first()) : toBigDecimalExpr(stmt.first());
        if (targets.size() > 1) {
          String tmp = nextTemp();
          line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + divExpr + ";");
          divExpr = tmp;
        }
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (ResolvedTarget target : targets) {
          ResolvedDataItem item = target.item();
          if (srcDouble) {
            useImport(IMPORT_CBL_DATA);
            assignFromDouble(
                target.ref(),
                item,
                "CblData.divDouble(" + toDoubleRef(target.ref()) + ", " + divExpr + ")",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else if (item.isFloatingPoint()) {
            useImport(IMPORT_CBL_DATA);
            assignFromDouble(
                target.ref(),
                item,
                "CblData.divDouble("
                    + toDoubleRef(target.ref())
                    + ", "
                    + divExpr
                    + ".doubleValue())",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else {
            // Target-scale division stays exact past 34 digits (e.g. PIC 9(40), PIC V9(34)).
            useImport(IMPORT_ROUNDING_MODE);
            String mode = target.rounded() ? "RoundingMode.HALF_UP" : "RoundingMode.DOWN";
            assignFromBigDecimal(
                target.ref(),
                item,
                toBigDecimalRef(target.ref())
                    + ".divide("
                    + divExpr
                    + ", "
                    + item.fractionalDigits()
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
      Operand dividend =
          stmt.form() == DivideForm.INTO ? stmt.secondOperands().get(0) : stmt.first();
      Operand divisor =
          stmt.form() == DivideForm.INTO ? stmt.first() : stmt.secondOperands().get(0);
      boolean useDouble = isFloatingPoint(dividend) || isFloatingPoint(divisor);

      if (stmt.remainderTarget() != null) {
        if (stmt.givingTargets().size() != 1) {
          throw new IllegalArgumentException(
              "DIVIDE ... REMAINDER requires exactly one GIVING target");
        }
        ArithmeticTarget qAst = stmt.givingTargets().get(0);
        ResolvedDataItem qTarget = resolveNumeric(qAst.target());
        ResolvedDataItem rTarget = resolveNumeric(stmt.remainderTarget());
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

      List<ResolvedTarget> targets = resolveArithmeticTargets(stmt.givingTargets());
      if (useDouble) {
        useImport(IMPORT_CBL_DATA);
        assignDoubleToTargets(
            "CblData.divDouble(" + toDoubleExpr(dividend) + ", " + toDoubleExpr(divisor) + ")",
            targets,
            seVar,
            indent);
        return;
      }

      boolean hasFixed = false;
      boolean hasFloat = false;
      boolean anyFixedRounded = false;
      int maxFixedScale = 0;
      for (ResolvedTarget t : targets) {
        if (t.item().isFloatingPoint()) {
          hasFloat = true;
        } else {
          hasFixed = true;
          maxFixedScale = Math.max(maxFixedScale, t.item().fractionalDigits());
          if (t.rounded()) {
            anyFixedRounded = true;
          }
        }
      }
      // One extra DOWN digit preserves exact base-10 HALF_UP rounding with zero double-rounding.
      int divideScale = anyFixedRounded ? maxFixedScale + 1 : maxFixedScale;
      if (!hasFloat) {
        useImport(IMPORT_ROUNDING_MODE);
        String qExpr =
            toBigDecimalExpr(dividend)
                + ".divide("
                + toBigDecimalExpr(divisor)
                + ", "
                + divideScale
                + ", RoundingMode.DOWN)";
        assignBigDecimalToTargets(qExpr, targets, seVar, indent);
      } else if (!hasFixed) {
        useImport(IMPORT_MATH_CONTEXT);
        String qExpr =
            toBigDecimalExpr(dividend)
                + ".divide("
                + toBigDecimalExpr(divisor)
                + ", MathContext.DECIMAL128)";
        assignBigDecimalToTargets(qExpr, targets, seVar, indent);
      } else {
        // Mixed fixed-point and floating-point GIVING targets need separate precision modes.
        useImport(IMPORT_BIG_DECIMAL);
        useImport(IMPORT_ROUNDING_MODE);
        useImport(IMPORT_MATH_CONTEXT);
        String divdVar = nextTemp();
        String divrVar = nextTemp();
        String fixedQ = nextTemp();
        String floatQ = nextTemp();
        line(indent, "BigDecimal " + divdVar + " = " + toBigDecimalExpr(dividend) + ";");
        line(indent, "BigDecimal " + divrVar + " = " + toBigDecimalExpr(divisor) + ";");
        line(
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
        line(
            indent,
            "BigDecimal "
                + floatQ
                + " = "
                + divdVar
                + ".divide("
                + divrVar
                + ", MathContext.DECIMAL128);");
        boolean wrapEach = checkOverflow && targets.size() > 1;
        for (ResolvedTarget t : targets) {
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
        String divdVar = nextTemp();
        String divrVar = nextTemp();
        line(indent, "double " + divdVar + " = " + toDoubleExpr(dividend) + ";");
        line(indent, "double " + divrVar + " = " + toDoubleExpr(divisor) + ";");
        useImport(IMPORT_CBL_DATA);
        if (!qTarget.isFloatingPoint()) {
          useImport(IMPORT_BIG_DECIMAL);
          useImport(IMPORT_ROUNDING_MODE);
          useImport(IMPORT_CBL_DATA);
          String qIntVar;
          String qFitSource;
          if (qRounded) {
            String qFullVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qFullVar
                    + " = CblData.doubleToDec(CblData.divDouble("
                    + divdVar
                    + ", "
                    + divrVar
                    + "));");
            qIntVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qIntVar
                    + " = "
                    + qFullVar
                    + ".setScale("
                    + qTarget.fractionalDigits()
                    + ", RoundingMode.DOWN);");
            qFitSource = qFullVar;
          } else {
            qIntVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qIntVar
                    + " = CblData.doubleToDec(CblData.divDouble("
                    + divdVar
                    + ", "
                    + divrVar
                    + ")).setScale("
                    + qTarget.fractionalDigits()
                    + ", RoundingMode.DOWN);");
            qFitSource = qIntVar;
          }
          qValVar = nextTemp();
          line(
              indent,
              javaTypeName(qTarget.javaType())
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
          qValVar = nextTemp();
          line(
              indent,
              javaTypeName(qTarget.javaType())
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
            useImport(IMPORT_CBL_DATA);
            String qAsBd;
            if (qTarget.javaType() == JavaTypeKind.FLOAT) {
              useImport(IMPORT_CBL_DATA);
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
        useImport(IMPORT_BIG_DECIMAL);
        String divdVar = nextTemp();
        String divrVar = nextTemp();
        line(indent, "BigDecimal " + divdVar + " = " + toBigDecimalExpr(dividend) + ";");
        line(indent, "BigDecimal " + divrVar + " = " + toBigDecimalExpr(divisor) + ";");
        if (!qTarget.isFloatingPoint()) {
          useImport(IMPORT_ROUNDING_MODE);
          String qIntVar;
          String qFitSource;
          if (qRounded) {
            String qRawVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qRawVar
                    + " = "
                    + divdVar
                    + ".divide("
                    + divrVar
                    + ", "
                    + (qTarget.fractionalDigits() + 1)
                    + ", RoundingMode.DOWN);");
            qIntVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qIntVar
                    + " = "
                    + qRawVar
                    + ".setScale("
                    + qTarget.fractionalDigits()
                    + ", RoundingMode.DOWN);");
            qFitSource = qRawVar;
          } else {
            qIntVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qIntVar
                    + " = "
                    + divdVar
                    + ".divide("
                    + divrVar
                    + ", "
                    + qTarget.fractionalDigits()
                    + ", RoundingMode.DOWN);");
            qFitSource = qIntVar;
          }
          qValVar = nextTemp();
          line(
              indent,
              javaTypeName(qTarget.javaType())
                  + " "
                  + qValVar
                  + " = "
                  + fitFromBigDecimal(qTarget, qFitSource, qRounded, checkOverflow)
                  + ";");
          String remBd = divdVar + ".subtract(" + qIntVar + ".multiply(" + divrVar + "))";
          rAssignExpr = fitFromBigDecimal(rTarget, remBd, false, checkOverflow);
        } else {
          useImport(IMPORT_MATH_CONTEXT);
          qValVar = nextTemp();
          line(
              indent,
              javaTypeName(qTarget.javaType())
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
              useImport(IMPORT_CBL_DATA);
              qAsBd = "CblData.floatToDec(" + qValVar + ")";
            } else {
              useImport(IMPORT_CBL_DATA);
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
        line(indent, emitWriteStmt(qRef, qValVar));
        emitTargetAssignment(emitWriteStmt(rRef, rAssignExpr), seVar, true, indent);
      } else {
        String rValVar = nextTemp();
        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = " + rAssignExpr + ";");
        line(indent, emitWriteStmt(qRef, qValVar));
        line(indent, emitWriteStmt(rRef, rValVar));
      }
    }

    private boolean emitCompute(ComputeStmt stmt, int indent) {
      if (stmt.targets().isEmpty()) {
        throw new IllegalArgumentException("COMPUTE requires at least one target");
      }
      return emitWithSizeError(
          stmt.hasSizeError(),
          stmt.onSizeError(),
          stmt.notOnSizeError(),
          indent,
          (seVar, bodyIndent) -> {
            List<ResolvedTarget> targets = resolveArithmeticTargets(stmt.targets());
            boolean useDouble = exprContainsFloatingPoint(stmt.expression());
            if (useDouble) {
              assignDoubleToTargets(emitDoubleExpr(stmt.expression()), targets, seVar, bodyIndent);
            } else {
              assignBigDecimalToTargets(
                  emitBigDecimalExpr(stmt.expression()), targets, seVar, bodyIndent);
            }
          });
    }

    private void assignBigDecimalToTargets(
        String bdExpr, List<ResolvedTarget> targets, String seVar, int indent) {
      String expr = bdExpr;
      if (targets.size() > 1) {
        useImport(IMPORT_BIG_DECIMAL);
        String tmp = nextTemp();
        line(indent, "BigDecimal " + tmp + " = " + bdExpr + ";");
        expr = tmp;
      }
      boolean wrapEach = seVar != null && targets.size() > 1;
      for (ResolvedTarget target : targets) {
        assignFromBigDecimal(
            target.ref(), target.item(), expr, target.rounded(), seVar, wrapEach, indent);
      }
    }

    private void assignDoubleToTargets(
        String dblExpr, List<ResolvedTarget> targets, String seVar, int indent) {
      String expr = dblExpr;
      if (targets.size() > 1) {
        String tmp = nextTemp();
        line(indent, "double " + tmp + " = " + dblExpr + ";");
        expr = tmp;
      }
      boolean wrapEach = seVar != null && targets.size() > 1;
      for (ResolvedTarget target : targets) {
        assignFromDouble(
            target.ref(), target.item(), expr, target.rounded(), seVar, wrapEach, indent);
      }
    }

    private void emitCorrespondingArithPair(
        ResolvedDataItem src,
        List<Expr> srcSubs,
        ResolvedDataItem dst,
        List<Expr> dstSubs,
        boolean isAdd,
        boolean rounded,
        String seVar,
        boolean wrapEach,
        int indent) {
      String srcOff = emitOffsetExpr(src, srcSubs);
      String dstOff = emitOffsetExpr(dst, dstSubs);
      String srcRead = emitReadAtOffset(src, srcOff);
      String dstRead = emitReadAtOffset(dst, dstOff);
      if (src.isFloatingPoint() || dst.isFloatingPoint()) {
        String srcD =
            src.javaType() == JavaTypeKind.BIG_DECIMAL
                ? srcRead + ".doubleValue()"
                : "((double) " + srcRead + ")";
        String dstD =
            dst.javaType() == JavaTypeKind.BIG_DECIMAL
                ? dstRead + ".doubleValue()"
                : "((double) " + dstRead + ")";
        String op = isAdd ? " + " : " - ";
        String fit = fitFromDouble(dst, "(" + dstD + op + srcD + ")", rounded, seVar != null);
        emitTargetAssignment(emitWriteStmtAtOffset(dst, dstOff, fit), seVar, wrapEach, indent);
      } else {
        useImport(IMPORT_BIG_DECIMAL);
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
        emitTargetAssignment(emitWriteStmtAtOffset(dst, dstOff, fit), seVar, wrapEach, indent);
      }
    }

    private String fitFromBigDecimal(
        ResolvedDataItem target, String bdExpr, boolean rounded, boolean checkOverflow) {
      if (target.isNumericEdited()) {
        useImport(IMPORT_CBL_EDIT);
        useImport(IMPORT_ROUNDING_MODE);
        String val =
            rounded
                ? "("
                    + bdExpr
                    + ").setScale("
                    + target.ast().pic().fractionalDigits()
                    + ", RoundingMode.HALF_UP)"
                : bdExpr;
        if (checkOverflow) {
          useImport(IMPORT_CBL_DATA);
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
        return switch (target.javaType()) {
          case LONG -> {
            useImport(IMPORT_CBL_DATA);
            if (target.isComp5()) {
              yield "CblData.checkDecToComp5Long("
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
            useImport(IMPORT_CBL_DATA);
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
            useImport(IMPORT_CBL_DATA);
            yield "CblData.checkFloat((" + bdExpr + ").floatValue())";
          }
          case DOUBLE -> {
            useImport(IMPORT_CBL_DATA);
            yield "CblData.checkDouble((" + bdExpr + ").doubleValue())";
          }
          case STRING, INT, OBJECT_REF ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useImport(IMPORT_CBL_DATA);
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
          useImport(IMPORT_CBL_DATA);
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

    private String fitFromDouble(
        ResolvedDataItem target, String dblExpr, boolean rounded, boolean checkOverflow) {
      if (target.isNumericEdited()) {
        useImport(IMPORT_CBL_DATA);
        return fitFromBigDecimal(
            target, "CblData.doubleToDec(" + dblExpr + ")", rounded, checkOverflow);
      }
      if (checkOverflow) {
        return switch (target.javaType()) {
          case LONG -> {
            useImport(IMPORT_CBL_DATA);
            if (target.isComp5()) {
              yield "CblData.checkDecToComp5Long(CblData.doubleToDec("
                  + dblExpr
                  + "), "
                  + target.comp5ByteWidth()
                  + ", "
                  + target.signed()
                  + ", "
                  + rounded
                  + ")";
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
            useImport(IMPORT_CBL_DATA);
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
            useImport(IMPORT_CBL_DATA);
            yield "CblData.checkFloat((float) (" + dblExpr + "))";
          }
          case DOUBLE -> {
            useImport(IMPORT_CBL_DATA);
            yield "CblData.checkDouble(" + dblExpr + ")";
          }
          case STRING, INT, OBJECT_REF ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useImport(IMPORT_CBL_DATA);
          if (target.isComp5()) {
            yield "CblData.decToComp5Long(CblData.doubleToDec("
                + dblExpr
                + "), "
                + target.comp5ByteWidth()
                + ", "
                + target.signed()
                + ", "
                + rounded
                + ")";
          }
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          String fn = rounded ? "CblData.decToLongRound" : "CblData.decToLong";
          yield fn
              + "(CblData.doubleToDec("
              + dblExpr
              + "), "
              + mod
              + "L, "
              + target.signed()
              + ")";
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_DATA);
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

    private void assignFromBigDecimal(
        IdentifierRef ref,
        ResolvedDataItem target,
        String bdExpr,
        boolean rounded,
        String seVar,
        boolean wrapPerTarget,
        int indent) {
      String fit = fitFromBigDecimal(target, bdExpr, rounded, seVar != null);
      emitTargetAssignment(emitWriteStmt(ref, fit), seVar, wrapPerTarget, indent);
    }

    private void assignFromDouble(
        IdentifierRef ref,
        ResolvedDataItem target,
        String dblExpr,
        boolean rounded,
        String seVar,
        boolean wrapPerTarget,
        int indent) {
      String fit = fitFromDouble(target, dblExpr, rounded, seVar != null);
      emitTargetAssignment(emitWriteStmt(ref, fit), seVar, wrapPerTarget, indent);
    }

    // --- ACCEPT ---

    private void emitAccept(AcceptStmt stmt, int indent) {
      IdentifierRef targetRef = stmt.target();
      ResolvedDataItem target = resolve(targetRef);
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
                  "_cblCtx.getEnvironmentValue(" + emitStringOperand(stmt.environmentName()) + ")";
              default -> throw new IllegalStateException("Unreachable");
            };
        if (targetRef.hasRefMod()) {
          line(indent, emitWriteStmt(targetRef, rawExpr));
        } else if (target.isString() && !target.isNumericEdited()) {
          if (target.isJustifiedRight()) {
            useImport(IMPORT_CBL_DATA);
            line(
                indent,
                emitWriteStmt(
                    targetRef, "CblData.fixAlphaRight(" + rawExpr + ", " + target.length() + ")"));
          } else if (target.isBufferBacked()) {
            line(indent, emitWriteStmt(targetRef, rawExpr));
          } else {
            useImport(IMPORT_CBL_DATA);
            line(
                indent,
                emitWriteStmt(
                    targetRef, "CblData.fixAlpha(" + rawExpr + ", " + target.length() + ")"));
          }
        } else {
          useImport(IMPORT_CBL_DATA);
          assignFromBigDecimal(
              targetRef, target, "CblData.parseDec(" + rawExpr + ")", false, null, false, indent);
        }
        return;
      }

      useImport(IMPORT_CBL_CONSOLE);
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
        useImport(IMPORT_CBL_DATA);
        line(
            indent,
            emitWriteStmt(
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
        useImport(IMPORT_CBL_EDIT);
        line(
            indent,
            emitWriteStmt(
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
          useImport(IMPORT_CBL_DATA);
          line(
              indent,
              emitWriteStmt(
                  targetRef,
                  "CblData.intToAlpha("
                      + callExpr
                      + ", "
                      + conceptualWidth
                      + ", "
                      + target.length()
                      + ")"));
        }
        case LONG -> {
          if (target.isComp5()) {
            useImport(IMPORT_CBL_DATA);
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "CblData.fixComp5Long("
                        + callExpr
                        + ", "
                        + target.comp5ByteWidth()
                        + ", "
                        + target.signed()
                        + ")"));
          } else if (conceptualWidth <= target.integerDigits()) {
            line(indent, emitWriteStmt(targetRef, callExpr));
          } else {
            useImport(IMPORT_CBL_DATA);
            long mod = CodegenHelpers.pow10Long(target.integerDigits());
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "CblData.fixLong(" + callExpr + ", " + mod + "L, " + target.signed() + ")"));
          }
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          if (conceptualWidth <= target.integerDigits() && target.fractionalDigits() == 0) {
            line(indent, emitWriteStmt(targetRef, "BigDecimal.valueOf(" + callExpr + ")"));
          } else {
            useImport(IMPORT_CBL_DATA);
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "CblData.fixDec(BigDecimal.valueOf("
                        + callExpr
                        + "), "
                        + target.integerDigits()
                        + ", "
                        + target.fractionalDigits()
                        + ", "
                        + target.signed()
                        + ")"));
          }
        }
        case FLOAT, DOUBLE -> line(indent, emitWriteStmt(targetRef, callExpr));
        case INT -> line(indent, emitWriteStmt(targetRef, "(int) (" + callExpr + ")"));
      }
    }

    // --- SET ---

    private void emitSet(SetStmt stmt, int indent) {
      switch (stmt) {
        case SetStmt.ToTrue toTrue -> {
          for (IdentifierRef target : toTrue.targets()) {
            ResolvedRef resolved = resolveRef(target);
            ResolvedConditionName cond = ((ResolvedRef.ConditionNameRef) resolved).conditionName();
            Literal firstVal = cond.values().getFirst().low();
            ResolvedDataItem parent = cond.parent();
            String offExpr = emitOffsetExpr(parent, target.subscripts());
            emitMoveFromLiteral(firstVal, parent, offExpr, indent);
          }
        }
        case SetStmt.ToValue toValue -> {
          boolean isObjSet =
              (toValue.value() instanceof FigurativeLiteral fig
                      && fig.kind() == FigurativeKind.NULL)
                  || (toValue.value() instanceof IdentifierRef idRef
                      && resolveRef(idRef) instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                      && item.isObjectRef());
          if (isObjSet) {
            String srcExpr =
                toValue.value() instanceof FigurativeLiteral
                    ? "null"
                    : emitRead((IdentifierRef) toValue.value());
            for (IdentifierRef target : toValue.targets()) {
              line(indent, emitWriteStmt(target, srcExpr));
            }
            break;
          }
          String srcLong = emitIntegerOperandAsLong(toValue.value());
          if (toValue.targets().size() > 1) {
            String tmp = nextTemp();
            line(indent, "long " + tmp + " = " + srcLong + ";");
            srcLong = tmp;
          }
          for (IdentifierRef target : toValue.targets()) {
            ResolvedRef tRef = resolveRef(target);
            if (tRef instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
              line(indent, idx.javaFieldName() + " = (int) (" + srcLong + ");");
            } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (item.isUsageIndex()) {
                line(indent, emitWriteStmt(target, "(int) (" + srcLong + ")"));
              } else if (item.javaType() == JavaTypeKind.LONG) {
                useImport(IMPORT_CBL_DATA);
                if (item.isComp5()) {
                  line(
                      indent,
                      emitWriteStmt(
                          target,
                          "CblData.fixComp5Long("
                              + srcLong
                              + ", "
                              + item.comp5ByteWidth()
                              + ", "
                              + item.signed()
                              + ")"));
                } else {
                  long mod = CodegenHelpers.pow10Long(item.integerDigits());
                  line(
                      indent,
                      emitWriteStmt(
                          target,
                          "CblData.fixLong(" + srcLong + ", " + mod + "L, " + item.signed() + ")"));
                }
              } else {
                useImport(IMPORT_BIG_DECIMAL);
                assignFromBigDecimal(
                    target,
                    item,
                    "BigDecimal.valueOf(" + srcLong + ")",
                    false,
                    null,
                    false,
                    indent);
              }
            }
          }
        }
        case SetStmt.UpDownBy upDown -> {
          String deltaLong = emitIntegerOperandAsLong(upDown.delta());
          String deltaExpr = "(int) (" + deltaLong + ")";
          if (upDown.targets().size() > 1) {
            String tmp = nextTemp();
            line(indent, "int " + tmp + " = " + deltaExpr + ";");
            deltaExpr = tmp;
          }
          String op = upDown.up() ? " += " : " -= ";
          String arithOp = upDown.up() ? " + " : " - ";
          for (IdentifierRef target : upDown.targets()) {
            ResolvedRef tRef = resolveRef(target);
            if (tRef instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
              line(indent, idx.javaFieldName() + op + deltaExpr + ";");
            } else if (tRef instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
                && item.isUsageIndex()) {
              line(
                  indent,
                  emitWriteStmt(target, "(" + emitRead(target) + arithOp + deltaExpr + ")"));
            }
          }
        }
      }
    }

    private String emitIntegerOperandAsLong(Operand op) {
      return switch (op) {
        case IdentifierRef ref -> {
          ResolvedRef resolved = resolveRef(ref);
          if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            yield "((long) " + idx.javaFieldName() + ")";
          }
          ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
          if (item.isUsageIndex()) {
            yield "((long) " + emitRead(ref) + ")";
          }
          yield emitReadAsLong(item, emitOffsetExpr(item, ref.subscripts()));
        }
        case NumericLiteral num -> num.value().longValue() + "L";
        case FigurativeLiteral ignored -> "0L";
        case StringLiteral ignored ->
            throw new IllegalArgumentException("Expected integer operand in SET");
        case FunctionCall fn -> emitNumericFunctionAsLong(fn);
      };
    }

    // --- INITIALIZE ---

    private record ReplacingSnapshot(ResolvedDataItem srcItem, String srcExpr, Literal lit) {}

    private void emitInitialize(InitializeStmt stmt, int indent) {
      Map<DataCategory, ReplacingSnapshot> replacing = new EnumMap<>(DataCategory.class);
      for (InitializeStmt.ReplacingClause clause : stmt.replacing()) {
        if (clause.value() instanceof IdentifierRef valRef) {
          ResolvedDataItem srcItem = resolve(valRef);
          String tmp = nextTemp();
          line(
              indent,
              javaTypeName(srcItem.javaType()) + " " + tmp + " = " + emitRead(valRef) + ";");
          replacing.put(clause.category(), new ReplacingSnapshot(srcItem, tmp, null));
        } else if (clause.value() instanceof Literal lit) {
          replacing.put(clause.category(), new ReplacingSnapshot(null, null, lit));
        }
      }

      for (IdentifierRef targetRef : stmt.targets()) {
        ResolvedDataItem target = resolve(targetRef);
        String baseOff = emitOffsetExpr(target, targetRef.subscripts());
        emitInitializeNode(target, baseOff, replacing, indent, 0);
      }
    }

    private void emitInitializeNode(
        ResolvedDataItem item,
        String offExpr,
        Map<DataCategory, ReplacingSnapshot> replacing,
        int indent,
        int loopDepth) {
      if (!item.isGroup()) {
        if (item.isUsageIndex() || item.isObjectRef()) {
          return;
        }
        ReplacingSnapshot snap = replacing.get(item.category());
        if (snap != null) {
          if (snap.srcItem() != null) {
            emitMoveFromItem(snap.srcItem(), snap.srcExpr(), item, offExpr, indent);
          } else {
            emitMoveFromLiteral(snap.lit(), item, offExpr, indent);
          }
        } else {
          Literal defLit =
              (item.isNumeric() || item.isNumericEdited())
                  ? new FigurativeLiteral(FigurativeKind.ZERO, item.ast().span())
                  : new FigurativeLiteral(FigurativeKind.SPACE, item.ast().span());
          emitMoveFromLiteral(defLit, item, offExpr, indent);
        }
        return;
      }

      for (ResolvedDataItem child : item.children()) {
        if (child.isFiller() || child.isRedefines()) {
          continue;
        }
        int relOff = child.byteOffset() - item.byteOffset();
        String childBaseOff = addOffset(offExpr, relOff);
        if (child.ast().occurs() != null) {
          OccursDimension dim = child.dimensions().getLast();
          String idxVar = "_i" + loopDepth;
          String limitExpr = emitOccursLimitExpr(dim);
          line(
              indent,
              "for (int "
                  + idxVar
                  + " = 0; "
                  + idxVar
                  + " < "
                  + limitExpr
                  + "; "
                  + idxVar
                  + "++) {");
          String elemOff =
              addOffsetExpr(
                  childBaseOff,
                  dim.elementStride() == 1
                      ? idxVar
                      : "(" + idxVar + " * " + dim.elementStride() + ")");
          emitInitializeNode(child, elemOff, replacing, indent + 1, loopDepth + 1);
          line(indent, "}");
        } else {
          emitInitializeNode(child, childBaseOff, replacing, indent, loopDepth);
        }
      }
    }

    // --- Expressions ---

    private boolean anyFloatingPoint(List<Operand> operands) {
      for (Operand op : operands) {
        if (isFloatingPoint(op)) {
          return true;
        }
      }
      return false;
    }

    private boolean isFloatingPoint(Operand op) {
      if (!(op instanceof IdentifierRef ref)) {
        return false;
      }
      ResolvedRef resolved = resolveRef(ref);
      return resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
          && item.isFloatingPoint();
    }

    private boolean exprContainsFloatingPoint(Expr expr) {
      return switch (expr) {
        case OperandExpr opExpr -> isFloatingPoint(opExpr.operand());
        case UnaryExpr unary -> exprContainsFloatingPoint(unary.operand());
        case BinaryExpr binary ->
            exprContainsFloatingPoint(binary.left()) || exprContainsFloatingPoint(binary.right());
      };
    }

    private String sumBigDecimal(List<Operand> operands, int indent) {
      if (operands.size() > SUM_ACCUMULATOR_THRESHOLD) {
        useImport(IMPORT_BIG_DECIMAL);
        String tmp = nextTemp();
        line(indent, "BigDecimal " + tmp + " = " + toBigDecimalExpr(operands.get(0)) + ";");
        for (int i = 1; i < operands.size(); i++) {
          line(indent, tmp + " = " + tmp + ".add(" + toBigDecimalExpr(operands.get(i)) + ");");
        }
        return tmp;
      }
      StringBuilder sb = new StringBuilder(toBigDecimalExpr(operands.get(0)));
      for (int i = 1; i < operands.size(); i++) {
        sb.append(".add(").append(toBigDecimalExpr(operands.get(i))).append(')');
      }
      return sb.toString();
    }

    private String sumDouble(List<Operand> operands, int indent) {
      if (operands.size() > SUM_ACCUMULATOR_THRESHOLD) {
        String tmp = nextTemp();
        line(indent, "double " + tmp + " = " + toDoubleExpr(operands.get(0)) + ";");
        for (int i = 1; i < operands.size(); i++) {
          line(indent, tmp + " += " + toDoubleExpr(operands.get(i)) + ";");
        }
        return tmp;
      }
      String expr = toDoubleExpr(operands.get(0));
      for (int i = 1; i < operands.size(); i++) {
        expr = "(" + expr + " + " + toDoubleExpr(operands.get(i)) + ")";
      }
      return expr;
    }

    private String toBigDecimalRef(IdentifierRef ref) {
      useImport(IMPORT_BIG_DECIMAL);
      ResolvedRef resolved = resolveRef(ref);
      if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
        return "BigDecimal.valueOf(" + idx.javaFieldName() + ")";
      }
      ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
      String read = emitRead(ref);
      return switch (item.javaType()) {
        case LONG, INT -> "BigDecimal.valueOf(" + read + ")";
        case BIG_DECIMAL -> read;
        default ->
            throw new IllegalArgumentException(
                "Expected fixed-point numeric item: " + item.cobolName());
      };
    }

    private String toBigDecimalExpr(Operand op) {
      useImport(IMPORT_BIG_DECIMAL);
      return switch (op) {
        case IdentifierRef ref -> toBigDecimalRef(ref);
        case NumericLiteral num ->
            num.value().signum() == 0
                ? "BigDecimal.ZERO"
                : "new BigDecimal("
                    + CodegenHelpers.escapeJavaString(num.value().toPlainString())
                    + ")";
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.ZERO) {
            yield "BigDecimal.ZERO";
          }
          throw new IllegalArgumentException(fig.kind() + " cannot be used in numeric expression");
        }
        case StringLiteral ignored ->
            throw new IllegalArgumentException(
                "String literal cannot be used in numeric expression");
        case FunctionCall fn -> emitNumericFunctionAsBigDecimal(fn);
      };
    }

    private String toDoubleRef(IdentifierRef ref) {
      ResolvedRef resolved = resolveRef(ref);
      if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
        return "((double) " + idx.javaFieldName() + ")";
      }
      ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
      String read = emitRead(ref);
      return switch (item.javaType()) {
        case LONG, INT, FLOAT -> "((double) " + read + ")";
        case BIG_DECIMAL -> read + ".doubleValue()";
        case DOUBLE -> read;
        case STRING, OBJECT_REF ->
            throw new IllegalArgumentException(
                "Expected numeric item for double expression: " + item.cobolName());
      };
    }

    private String toDoubleExpr(Operand op) {
      return switch (op) {
        case IdentifierRef ref -> toDoubleRef(ref);
        case NumericLiteral num -> CodegenHelpers.safeDoubleLiteralExpr(num.value());
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.ZERO) {
            yield "0.0d";
          }
          throw new IllegalArgumentException(fig.kind() + " cannot be used in numeric expression");
        }
        case StringLiteral ignored ->
            throw new IllegalArgumentException(
                "String literal cannot be used in numeric expression");
        case FunctionCall fn -> emitNumericFunctionAsDouble(fn);
      };
    }

    // --- Intrinsic FUNCTION emitters ---

    private boolean isFunctionNumeric(FunctionCall fn) {
      String name = fn.name().toUpperCase(Locale.ROOT);
      return switch (name) {
        case "LENGTH", "NUMVAL", "NUMVAL-C", "INTEGER", "MOD" -> true;
        case "MAX", "MIN" ->
            !fn.arguments().isEmpty() && isNumericOrZero(fn.arguments().getFirst());
        default -> false;
      };
    }

    private String emitExprAsString(Expr expr) {
      if (expr instanceof OperandExpr opExpr) {
        return emitStringOperand(opExpr.operand());
      }
      return emitBigDecimalExpr(expr) + ".toPlainString()";
    }

    private String emitAlphaFunctionCall(FunctionCall fn) {
      useImport(IMPORT_CBL_FUNCTIONS);
      String name = fn.name().toUpperCase(Locale.ROOT);
      String raw =
          switch (name) {
            case "TRIM" -> {
              String arg = emitExprAsString(fn.arguments().getFirst());
              yield switch (fn.trimMode()) {
                case BOTH -> "CblFunctions.trim(" + arg + ")";
                case LEADING -> "CblFunctions.trimLeading(" + arg + ")";
                case TRAILING -> "CblFunctions.trimTrailing(" + arg + ")";
              };
            }
            case "UPPER-CASE" ->
                "CblFunctions.upperCase(" + emitExprAsString(fn.arguments().getFirst()) + ")";
            case "LOWER-CASE" ->
                "CblFunctions.lowerCase(" + emitExprAsString(fn.arguments().getFirst()) + ")";
            case "REVERSE" ->
                "CblFunctions.reverse(" + emitExprAsString(fn.arguments().getFirst()) + ")";
            case "CURRENT-DATE" -> "CblFunctions.currentDate()";
            case "MAX" -> {
              List<String> args = new ArrayList<>();
              for (Expr a : fn.arguments()) {
                args.add(emitExprAsString(a));
              }
              yield "CblFunctions.maxAlpha(" + String.join(", ", args) + ")";
            }
            case "MIN" -> {
              List<String> args = new ArrayList<>();
              for (Expr a : fn.arguments()) {
                args.add(emitExprAsString(a));
              }
              yield "CblFunctions.minAlpha(" + String.join(", ", args) + ")";
            }
            default ->
                throw new IllegalArgumentException(
                    "FUNCTION " + fn.name() + " is not an alphanumeric function");
          };
      if (fn.hasRefMod()) {
        useImport(IMPORT_CBL_STRING_OPS);
        String startExpr = emitSubscriptLongExpr(fn.refMod().start());
        String lenArg =
            fn.refMod().length() != null ? ", " + emitSubscriptLongExpr(fn.refMod().length()) : "";
        return "CblStringOps.refModGet(" + raw + ", " + startExpr + lenArg + ")";
      }
      return raw;
    }

    private String emitNumericFunctionAsLong(FunctionCall fn) {
      useImport(IMPORT_CBL_FUNCTIONS);
      String name = fn.name().toUpperCase(Locale.ROOT);
      return switch (name) {
        case "LENGTH" -> emitLengthFunction(fn.arguments().getFirst());
        case "INTEGER" -> {
          Expr arg = fn.arguments().getFirst();
          String exactLong = tryEmitExactLong(arg);
          if (exactLong != null) {
            yield "CblFunctions.integer(" + exactLong + ")";
          }
          if (exprContainsFloatingPoint(arg)) {
            yield "CblFunctions.integer(" + emitDoubleExpr(arg) + ")";
          }
          yield "CblFunctions.integer(" + emitBigDecimalExpr(arg) + ")";
        }
        case "MOD" -> {
          String aLong = tryEmitExactLong(fn.arguments().get(0));
          String bLong = tryEmitExactLong(fn.arguments().get(1));
          if (aLong != null && bLong != null) {
            yield "CblFunctions.mod(" + aLong + ", " + bLong + ")";
          }
          yield "CblFunctions.mod("
              + emitBigDecimalExpr(fn.arguments().get(0))
              + ", "
              + emitBigDecimalExpr(fn.arguments().get(1))
              + ").longValue()";
        }
        case "MAX", "MIN" -> emitNumericFunctionAsBigDecimal(fn) + ".longValue()";
        case "NUMVAL", "NUMVAL-C" -> emitNumericFunctionAsBigDecimal(fn) + ".longValue()";
        default ->
            throw new IllegalArgumentException(
                "FUNCTION " + fn.name() + " is not a numeric function");
      };
    }

    private String emitLengthFunction(Expr arg) {
      if (arg instanceof OperandExpr(IdentifierRef ref, var ignored) && !ref.hasRefMod()) {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
          return item.storageByteLength() + "L";
        }
      }
      return "CblFunctions.length(" + emitExprAsString(arg) + ")";
    }

    private String emitNumericFunctionAsBigDecimal(FunctionCall fn) {
      useImport(IMPORT_CBL_FUNCTIONS);
      useImport(IMPORT_BIG_DECIMAL);
      String name = fn.name().toUpperCase(Locale.ROOT);
      return switch (name) {
        case "LENGTH" ->
            "BigDecimal.valueOf(" + emitLengthFunction(fn.arguments().getFirst()) + ")";
        case "NUMVAL" -> "CblFunctions.numval(" + emitExprAsString(fn.arguments().getFirst()) + ")";
        case "NUMVAL-C" -> {
          String arg0 = emitExprAsString(fn.arguments().getFirst());
          String arg1 =
              fn.arguments().size() >= 2 ? emitExprAsString(fn.arguments().get(1)) : "null";
          yield "CblFunctions.numvalC(" + arg0 + ", " + arg1 + ")";
        }
        case "INTEGER" -> "BigDecimal.valueOf(" + emitNumericFunctionAsLong(fn) + ")";
        case "MOD" ->
            "CblFunctions.mod("
                + emitBigDecimalExpr(fn.arguments().get(0))
                + ", "
                + emitBigDecimalExpr(fn.arguments().get(1))
                + ")";
        case "MAX", "MIN" -> {
          String helper = name.equals("MAX") ? "CblFunctions.max(" : "CblFunctions.min(";
          List<String> args = new ArrayList<>();
          for (Expr a : fn.arguments()) {
            args.add(emitBigDecimalExpr(a));
          }
          yield helper + String.join(", ", args) + ")";
        }
        default ->
            throw new IllegalArgumentException(
                "FUNCTION " + fn.name() + " is not a numeric function");
      };
    }

    private String emitNumericFunctionAsDouble(FunctionCall fn) {
      String name = fn.name().toUpperCase(Locale.ROOT);
      if (name.equals("LENGTH") || name.equals("INTEGER")) {
        return "((double) " + emitNumericFunctionAsLong(fn) + ")";
      }
      return emitNumericFunctionAsBigDecimal(fn) + ".doubleValue()";
    }

    private String emitDisplayFunctionCall(FunctionCall fn) {
      if (!isFunctionNumeric(fn)) {
        return emitAlphaFunctionCall(fn);
      }
      String name = fn.name().toUpperCase(Locale.ROOT);
      if (name.equals("LENGTH") || name.equals("INTEGER")) {
        return "String.valueOf(" + emitNumericFunctionAsLong(fn) + ")";
      }
      return emitNumericFunctionAsBigDecimal(fn) + ".toPlainString()";
    }

    private String emitBigDecimalExpr(Expr expr) {
      return switch (expr) {
        case OperandExpr opExpr -> toBigDecimalExpr(opExpr.operand());
        case UnaryExpr unary ->
            switch (unary.op()) {
              case PLUS -> emitBigDecimalExpr(unary.operand());
              case MINUS -> emitBigDecimalExpr(unary.operand()) + ".negate()";
            };
        case BinaryExpr binary -> {
          String left = emitBigDecimalExpr(binary.left());
          String right = emitBigDecimalExpr(binary.right());
          yield switch (binary.op()) {
            case ADD -> left + ".add(" + right + ")";
            case SUB -> left + ".subtract(" + right + ")";
            case MUL -> left + ".multiply(" + right + ")";
            case DIV -> {
              useImport(IMPORT_MATH_CONTEXT);
              yield left + ".divide(" + right + ", MathContext.DECIMAL128)";
            }
            case POW -> {
              useImport(IMPORT_CBL_DATA);
              yield "CblData.pow(" + left + ", " + right + ")";
            }
          };
        }
      };
    }

    private String emitDoubleExpr(Expr expr) {
      return switch (expr) {
        case OperandExpr opExpr -> toDoubleExpr(opExpr.operand());
        case UnaryExpr unary ->
            switch (unary.op()) {
              case PLUS -> emitDoubleExpr(unary.operand());
              // Always parenthesize unary minus so `- - x` never emits Java pre-decrement `--x`.
              case MINUS -> "(-(" + emitDoubleExpr(unary.operand()) + "))";
            };
        case BinaryExpr binary -> {
          String left = emitDoubleExpr(binary.left());
          String right = emitDoubleExpr(binary.right());
          yield switch (binary.op()) {
            case ADD -> "(" + left + " + " + right + ")";
            case SUB -> "(" + left + " - " + right + ")";
            case MUL -> "(" + left + " * " + right + ")";
            case DIV -> {
              useImport(IMPORT_CBL_DATA);
              yield "CblData.divDouble(" + left + ", " + right + ")";
            }
            case POW -> {
              useImport(IMPORT_CBL_DATA);
              yield "CblData.powDouble(" + left + ", " + right + ")";
            }
          };
        }
      };
    }

    // --- IF & Conditions ---

    private boolean emitIf(IfStmt stmt, int indent) {
      line(indent, "if (" + emitCondition(stmt.condition()) + ") {");
      boolean thenTerm = emitStatements(stmt.thenBranch(), indent + 1);
      if (stmt.elseBranch().isEmpty()) {
        line(indent, "}");
        return false;
      }
      line(indent, "} else {");
      boolean elseTerm = emitStatements(stmt.elseBranch(), indent + 1);
      line(indent, "}");
      return thenTerm && elseTerm;
    }

    private String emitCondition(Condition condition) {
      return switch (condition) {
        case NotCondition not -> "!(" + emitCondition(not.inner()) + ")";
        case LogicalCondition logical -> {
          String op = logical.op() == LogicalOp.AND ? " && " : " || ";
          yield "(" + emitCondition(logical.left()) + op + emitCondition(logical.right()) + ")";
        }
        case ComparisonCondition cmp -> emitComparison(cmp);
        case ConditionNameCondition condName -> emitConditionNameCondition(condName);
        case ClassCondition classCond -> emitClassCondition(classCond);
        case SignCondition signCond -> emitSignCondition(signCond);
      };
    }

    private String emitClassCondition(ClassCondition cond) {
      String testExpr;
      if (cond.kind() == ClassCondition.ClassKind.NUMERIC
          && cond.operand() instanceof IdentifierRef ref
          && !ref.hasRefMod()) {
        ResolvedRef resolved = resolveRef(ref);
        if (resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
            && item.isNumeric()) {
          if (item.isBufferBacked() && item.effectiveUsage() == dev.cblang.ast.Usage.DISPLAY) {
            useImport(IMPORT_CBL_CODEC);
            testExpr =
                "CblCodec.isZonedNumeric("
                    + item.recordBuffer().javaFieldName()
                    + ", "
                    + emitOffsetExpr(item, ref.subscripts())
                    + ", "
                    + item.storageDigits()
                    + ", "
                    + item.signMode()
                    + ")";
          } else {
            testExpr = "true";
          }
          return cond.negated() ? "!(" + testExpr + ")" : testExpr;
        }
      }
      useImport(IMPORT_CBL_DATA);
      String strExpr = emitStringOperand(cond.operand());
      testExpr =
          switch (cond.kind()) {
            case NUMERIC -> "CblData.isNumeric(" + strExpr + ")";
            case ALPHABETIC -> "CblData.isAlphabetic(" + strExpr + ")";
            case ALPHABETIC_LOWER -> "CblData.isAlphabeticLower(" + strExpr + ")";
            case ALPHABETIC_UPPER -> "CblData.isAlphabeticUpper(" + strExpr + ")";
          };
      return cond.negated() ? "!(" + testExpr + ")" : testExpr;
    }

    private String emitSignCondition(SignCondition cond) {
      Expr operand = cond.operand();
      String opSym =
          switch (cond.kind()) {
            case POSITIVE -> ">";
            case NEGATIVE -> "<";
            case ZERO -> "==";
          };
      String testExpr;
      if (exprContainsFloatingPoint(operand)) {
        testExpr = "(" + emitDoubleExpr(operand) + " " + opSym + " 0.0d)";
      } else {
        String longExpr = tryEmitExactLong(operand);
        if (longExpr != null) {
          testExpr = "(" + longExpr + " " + opSym + " 0L)";
        } else {
          testExpr = "(" + emitBigDecimalExpr(operand) + ".signum() " + opSym + " 0)";
        }
      }
      return cond.negated() ? "!" + testExpr : testExpr;
    }

    private String emitConditionNameCondition(ConditionNameCondition condName) {
      IdentifierRef ref = condName.conditionName();
      ResolvedConditionName cond = ((ResolvedRef.ConditionNameRef) resolveRef(ref)).conditionName();
      ResolvedDataItem parent = cond.parent();
      String parentRead = emitReadAtOffset(parent, emitOffsetExpr(parent, ref.subscripts()));

      List<ConditionValue> values = cond.values();
      StringBuilder sb = new StringBuilder();
      if (values.size() > 1) {
        sb.append('(');
      }
      for (int i = 0; i < values.size(); i++) {
        if (i > 0) {
          sb.append(" || ");
        }
        ConditionValue cv = values.get(i);
        if (!cv.isRange()) {
          sb.append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.EQ, cv.low()));
        } else {
          sb.append('(')
              .append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.GE, cv.low()))
              .append(" && ")
              .append(emitParentLiteralCompare(parent, parentRead, ComparisonOp.LE, cv.high()))
              .append(')');
        }
      }
      if (values.size() > 1) {
        sb.append(')');
      }
      return sb.toString();
    }

    private String emitParentLiteralCompare(
        ResolvedDataItem parent, String parentRead, ComparisonOp op, Literal lit) {
      String opSym = opSymbol(op);
      if (parent.isNumeric()) {
        if (parent.isFloatingPoint()) {
          String leftDbl =
              parent.javaType() == JavaTypeKind.FLOAT
                  ? "((double) " + parentRead + ")"
                  : parentRead;
          return "(" + leftDbl + " " + opSym + " " + toDoubleExpr(lit) + ")";
        }
        if (parent.javaType() == JavaTypeKind.LONG) {
          String litLong = tryEmitExactLong(new OperandExpr(lit, lit.span()));
          if (litLong != null) {
            return "(" + parentRead + " " + opSym + " " + litLong + ")";
          }
          useImport(IMPORT_BIG_DECIMAL);
          return "(BigDecimal.valueOf("
              + parentRead
              + ").compareTo("
              + toBigDecimalExpr(lit)
              + ") "
              + opSym
              + " 0)";
        }
        return "(" + parentRead + ".compareTo(" + toBigDecimalExpr(lit) + ") " + opSym + " 0)";
      }
      // Alphanumeric, alphabetic, or group parent
      String rightStr;
      if (lit instanceof StringLiteral str) {
        rightStr = CodegenHelpers.escapeJavaString(str.value());
      } else if (lit instanceof FigurativeLiteral fig) {
        if (fig.kind() == FigurativeKind.SPACE) {
          rightStr = "\"\"";
        } else {
          rightStr = emitFigurativeForWidth(fig, parent.length());
        }
      } else {
        throw new IllegalArgumentException(
            "Incompatible level-88 literal for non-numeric parent: " + parent.cobolName());
      }
      useImport(IMPORT_CBL_DATA);
      return "(CblData.cmpAlpha(" + parentRead + ", " + rightStr + ") " + opSym + " 0)";
    }

    private String emitComparison(ComparisonCondition cmp) {
      if (cmp.abbreviatedObject()
          && cmp.right() instanceof OperandExpr(IdentifierRef ref, var ignored)
          && !ref.hasRefMod()
          && resolveRef(ref) instanceof ResolvedRef.ConditionNameRef) {
        String condExpr = emitConditionNameCondition(new ConditionNameCondition(ref, cmp.span()));
        return cmp.abbreviatedExplicitNot() ? "!" + condExpr : condExpr;
      }
      Expr left = cmp.left();
      Expr right = cmp.right();
      String opSym = opSymbol(cmp.op());
      String result;

      if (isObjectRefOrNull(left) || isObjectRefOrNull(right)) {
        String leftRef = emitObjectRefCompareOperand(left);
        String rightRef = emitObjectRefCompareOperand(right);
        result = "(" + leftRef + " == " + rightRef + ")";
      } else if (isNumericOrZero(left) && isNumericOrZero(right)) {
        if (exprContainsFloatingPoint(left) || exprContainsFloatingPoint(right)) {
          // Use Java relational ops (never Double.compare) so -0.0 == 0.0 is true.
          result = "(" + emitDoubleExpr(left) + " " + opSym + " " + emitDoubleExpr(right) + ")";
        } else {
          String leftLong = tryEmitExactLong(left);
          String rightLong = leftLong != null ? tryEmitExactLong(right) : null;
          if (leftLong != null && rightLong != null) {
            result = "(" + leftLong + " " + opSym + " " + rightLong + ")";
          } else {
            result =
                "("
                    + emitBigDecimalExpr(left)
                    + ".compareTo("
                    + emitBigDecimalExpr(right)
                    + ") "
                    + opSym
                    + " 0)";
          }
        }
      } else {
        if (!(left instanceof OperandExpr leftOp) || !(right instanceof OperandExpr rightOp)) {
          throw new IllegalArgumentException("Non-numeric comparison requires simple operands");
        }
        String leftStr = emitAlphaCompareOperand(leftOp.operand(), rightOp.operand());
        String rightStr = emitAlphaCompareOperand(rightOp.operand(), leftOp.operand());
        useImport(IMPORT_CBL_DATA);
        result = "(CblData.cmpAlpha(" + leftStr + ", " + rightStr + ") " + opSym + " 0)";
      }

      return cmp.negated() ? "!" + result : result;
    }

    private boolean isObjectRefOrNull(Expr expr) {
      if (!(expr instanceof OperandExpr opExpr)) {
        return false;
      }
      return switch (opExpr.operand()) {
        case FigurativeLiteral fig -> fig.kind() == FigurativeKind.NULL;
        case IdentifierRef ref -> {
          if (ref.hasRefMod()) {
            yield false;
          }
          ResolvedRef resolved = resolveRef(ref);
          yield resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)
              && item.isObjectRef();
        }
        default -> false;
      };
    }

    private String emitObjectRefCompareOperand(Expr expr) {
      Operand op = ((OperandExpr) expr).operand();
      if (op instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.NULL) {
        return "null";
      }
      return emitRead((IdentifierRef) op);
    }

    private boolean isNumericOrZero(Expr expr) {
      return switch (expr) {
        case UnaryExpr ignored -> true;
        case BinaryExpr ignored -> true;
        case OperandExpr opExpr ->
            switch (opExpr.operand()) {
              case NumericLiteral ignored -> true;
              case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
              case IdentifierRef ref -> {
                if (ref.hasRefMod()) {
                  yield false;
                }
                ResolvedRef resolved = resolveRef(ref);
                if (resolved instanceof ResolvedRef.IndexNameRef) {
                  yield true;
                }
                ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
                yield item.isNumeric() || item.isUsageIndex();
              }
              case StringLiteral ignored -> false;
              case FunctionCall fn -> isFunctionNumeric(fn);
            };
      };
    }

    private String tryEmitExactLong(Expr expr) {
      if (!(expr instanceof OperandExpr opExpr)) {
        return null;
      }
      return switch (opExpr.operand()) {
        case IdentifierRef ref -> {
          if (ref.hasRefMod()) {
            yield null;
          }
          ResolvedRef resolved = resolveRef(ref);
          if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            yield "((long) " + idx.javaFieldName() + ")";
          }
          ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
          if (item.javaType() == JavaTypeKind.INT) {
            yield "((long) " + emitRead(ref) + ")";
          }
          yield item.javaType() == JavaTypeKind.LONG ? emitRead(ref) : null;
        }
        case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO ? "0L" : null;
        case NumericLiteral num -> {
          BigDecimal stripped = num.value().stripTrailingZeros();
          if (stripped.scale() <= 0) {
            try {
              long val = stripped.longValueExact();
              if (val != Long.MIN_VALUE) {
                yield val + "L";
              }
            } catch (ArithmeticException ignored) {
              // Fall through to BigDecimal comparison.
            }
          }
          yield null;
        }
        case StringLiteral ignored -> null;
        case FunctionCall fn -> {
          String name = fn.name().toUpperCase(Locale.ROOT);
          if (name.equals("LENGTH") || name.equals("INTEGER")) {
            yield emitNumericFunctionAsLong(fn);
          }
          yield null;
        }
      };
    }

    private String emitAlphaCompareOperand(Operand op, Operand other) {
      return switch (op) {
        case IdentifierRef ref -> {
          if (ref.hasRefMod()) {
            yield emitRead(ref);
          }
          ResolvedDataItem item = resolve(ref);
          if (!item.isString()) {
            throw new IllegalArgumentException(
                "Expected string item in alpha comparison: " + ref.name());
          }
          yield emitRead(ref);
        }
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case FunctionCall fn -> emitAlphaFunctionCall(fn);
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.SPACE) {
            // CblData.cmpAlpha pads the shorter string with ' ', so "" equals any run of spaces.
            yield "\"\"";
          }
          if (other instanceof IdentifierRef otherRef) {
            if (otherRef.hasRefMod()) {
              useImport(IMPORT_CBL_DATA);
              String pat = emitFigurativeSingleChar(fig);
              yield "CblData.repeatToLength(" + pat + ", (" + emitRead(otherRef) + ").length())";
            }
            ResolvedDataItem otherItem = resolve(otherRef);
            yield emitFigurativeForWidth(fig, otherItem.length());
          }
          if (other instanceof StringLiteral otherStr) {
            yield emitFigurativeForWidth(fig, Math.max(1, otherStr.value().length()));
          }
          if (other instanceof FunctionCall otherFn) {
            useImport(IMPORT_CBL_DATA);
            String pat = emitFigurativeSingleChar(fig);
            yield "CblData.repeatToLength("
                + pat
                + ", ("
                + emitAlphaFunctionCall(otherFn)
                + ").length())";
          }
          yield emitFigurativeSingleChar(fig);
        }
        case NumericLiteral ignored ->
            throw new IllegalArgumentException(
                "Numeric literal cannot be compared alphanumerically");
      };
    }

    private String emitAlphaCompareOperand(Operand op, int otherWidth) {
      if (op instanceof FigurativeLiteral fig) {
        if (fig.kind() == FigurativeKind.SPACE) {
          return "\"\"";
        }
        return emitFigurativeForWidth(fig, Math.max(1, otherWidth));
      }
      return emitAlphaCompareOperand(op, null);
    }

    private static String opSymbol(ComparisonOp op) {
      return switch (op) {
        case EQ -> "==";
        case GT -> ">";
        case LT -> "<";
        case GE -> ">=";
        case LE -> "<=";
      };
    }
  }
}
