package dev.cblang.codegen;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitKind;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InitializeStmt;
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
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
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
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedFile;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import dev.cblang.semantic.SymbolTable;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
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
  private static final String IMPORT_CBL_STOP_RUN = "dev.cblang.runtime.data.CblStopRun";
  private static final String IMPORT_CBL_EXIT_SECTION = "dev.cblang.runtime.data.CblExitSection";
  private static final String IMPORT_CBL_CONSOLE = "dev.cblang.runtime.io.CblConsole";
  private static final String IMPORT_CBL_FILE = "dev.cblang.runtime.io.CblFile";
  private static final String IMPORT_CBL_OPEN_MODE = "dev.cblang.runtime.io.CblOpenMode";
  private static final int DISPLAY_STRING_BUILDER_THRESHOLD = 32;
  private static final int SUM_ACCUMULATOR_THRESHOLD = 32;

  private JavaCodeGenerator() {}

  public static GeneratedJava generate(AnalyzedProgram program) {
    Objects.requireNonNull(program, "program");
    return new Emitter(program).emit();
  }

  private static final class Emitter {
    private final AnalyzedProgram program;
    private final SymbolTable symbols;
    private final ProcedureTable procedures;
    private final FileTable files;
    private final ControlFlowMode mode;
    private final Set<String> imports = new TreeSet<>();
    private boolean emittedStopRun = false;
    private boolean emittedExitSection = false;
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

    Emitter(AnalyzedProgram program) {
      this.program = program;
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
      for (String imp : imports) {
        out.append("import ").append(imp).append(";\n");
      }
      if (!imports.isEmpty()) {
        out.append('\n');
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
          boolean lineSeq = file.organization() == FileOrganization.LINE_SEQUENTIAL;
          out.append("        this.")
              .append(file.javaFieldName())
              .append(" = new CblFile(this._cblCtx, ")
              .append(lineSeq)
              .append(", ")
              .append(file.recordBuffer().javaFieldName())
              .append(", ")
              .append(file.recordLength())
              .append(");\n");
        }
      }
      out.append("    }\n\n");
      out.append("    public void run() {\n");
      out.append(bodyBuf);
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
      out.append("        new ")
          .append(className)
          .append("(CblRuntimeContext.fromMainArgs(args)).run();\n");
      out.append("    }\n");
      out.append("}\n");
      return new GeneratedJava(className, out.toString());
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
        case LONG -> "long";
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          yield "BigDecimal";
        }
        case FLOAT -> "float";
        case DOUBLE -> "double";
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
        case BIG_DECIMAL -> read + ".longValue()";
        case FLOAT, DOUBLE -> "((long) " + read + ")";
        case STRING ->
            throw new IllegalArgumentException("Expected numeric item: " + item.cobolName());
      };
    }

    private String emitRead(IdentifierRef ref) {
      ResolvedDataItem item = resolve(ref);
      return emitReadAtOffset(item, emitOffsetExpr(item, ref.subscripts()));
    }

    private String emitReadAtOffset(ResolvedDataItem item, String offExpr) {
      if (!item.isBufferBacked()) {
        return item.javaFieldName();
      }
      String buf = item.recordBuffer().javaFieldName();
      if (item.isGroup() || item.isString()) {
        useImport(IMPORT_CBL_CODEC);
        return "CblCodec.getAlpha(" + buf + ", " + offExpr + ", " + item.byteLength() + ")";
      }
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          if (item.javaType() == JavaTypeKind.LONG) {
            useImport(IMPORT_CBL_CODEC);
            yield "CblCodec.getZonedLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signMode()
                + ")";
          }
          useImport(IMPORT_CBL_CODEC);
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
          if (item.javaType() == JavaTypeKind.LONG) {
            useImport(IMPORT_CBL_CODEC);
            yield "CblCodec.getComp3Long("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signed()
                + ")";
          }
          useImport(IMPORT_CBL_CODEC);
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
        case COMP, COMP_4, BINARY -> {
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
            yield binCall;
          }
          useImport(IMPORT_BIG_DECIMAL);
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
      };
    }

    private String emitWriteStmt(IdentifierRef ref, String valExpr) {
      ResolvedDataItem item = resolve(ref);
      return emitWriteStmtAtOffset(item, emitOffsetExpr(item, ref.subscripts()), valExpr);
    }

    private String emitWriteStmtAtOffset(ResolvedDataItem item, String offExpr, String valExpr) {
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
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          if (item.javaType() == JavaTypeKind.LONG) {
            useImport(IMPORT_CBL_CODEC);
            yield "CblCodec.putZonedLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signMode()
                + ", "
                + valExpr
                + ");";
          }
          useImport(IMPORT_CBL_CODEC);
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
          if (item.javaType() == JavaTypeKind.LONG) {
            useImport(IMPORT_CBL_CODEC);
            yield "CblCodec.putComp3Long("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signed()
                + ", "
                + valExpr
                + ");";
          }
          useImport(IMPORT_CBL_CODEC);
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
        case COMP, COMP_4, BINARY -> {
          if (item.javaType() == JavaTypeKind.LONG) {
            useImport(IMPORT_CBL_CODEC);
            yield "CblCodec.putBinLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.byteLength()
                + ", "
                + valExpr
                + ");";
          }
          useImport(IMPORT_CBL_CODEC);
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
      };
    }

    // --- WORKING-STORAGE fields & _cblInitBuffers() ---

    private void emitFields() {
      for (ResolvedDataItem item : symbols.items()) {
        if (item.isBufferBacked()) {
          continue;
        }
        String type = javaTypeName(item.javaType());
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
        case LONG -> {
          if (init == null || isZeroFigurative(init)) {
            yield "0L";
          }
          if (init instanceof NumericLiteral num) {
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

    private String emitStringInitialValue(ResolvedDataItem item, Literal init) {
      int width = item.length();
      if (init == null) {
        return CodegenHelpers.repeatedCharExpr(' ', width);
      }
      if (init instanceof FigurativeLiteral fig) {
        if (fig.kind() == FigurativeKind.SPACE) {
          return CodegenHelpers.repeatedCharExpr(' ', width);
        }
        if (item.isAlphabetic()) {
          throw new IllegalArgumentException(
              "ZERO VALUE is invalid for PIC A item: " + item.cobolName());
        }
        return CodegenHelpers.repeatedCharExpr('0', width);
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
        case StopRunStmt ignored -> emitStopRun(indent);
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
        case WriteStmt writeStmt -> {
          emitWrite(writeStmt, indent);
          yield false;
        }
        case RewriteStmt rewriteStmt -> {
          emitRewrite(rewriteStmt, indent);
          yield false;
        }
      };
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

    private boolean emitReadStmt(ReadStmt stmt, int indent) {
      ResolvedFile file = files.lookupFile(stmt.fileName());
      boolean needTmp = file.fileStatus() != null || stmt.intoTarget() != null || stmt.hasAtEnd();
      if (!needTmp) {
        line(indent, file.javaFieldName() + ".read();");
        return false;
      }
      String tmp = nextTemp();
      line(indent, "String " + tmp + " = " + file.javaFieldName() + ".read();");
      emitSetFileStatus(file, tmp, indent);

      boolean hasAtEnd = !stmt.atEnd().isEmpty();
      boolean hasNotAtEnd = !stmt.notAtEnd().isEmpty();
      IdentifierRef intoRef = stmt.intoTarget();

      if (hasAtEnd && hasNotAtEnd) {
        line(indent, "if (\"10\".equals(" + tmp + ")) {");
        emitStatements(stmt.atEnd(), indent + 1);
        line(indent, "} else if (\"00\".equals(" + tmp + ")) {");
        if (intoRef != null) {
          emitReadIntoTransfer(file, intoRef, indent + 1);
        }
        emitStatements(stmt.notAtEnd(), indent + 1);
        line(indent, "}");
        return false;
      }
      if (hasAtEnd) {
        line(indent, "if (\"10\".equals(" + tmp + ")) {");
        emitStatements(stmt.atEnd(), indent + 1);
        if (intoRef != null) {
          line(indent, "} else if (\"00\".equals(" + tmp + ")) {");
          emitReadIntoTransfer(file, intoRef, indent + 1);
        }
        line(indent, "}");
        return false;
      }
      if (hasNotAtEnd) {
        line(indent, "if (\"00\".equals(" + tmp + ")) {");
        if (intoRef != null) {
          emitReadIntoTransfer(file, intoRef, indent + 1);
        }
        emitStatements(stmt.notAtEnd(), indent + 1);
        line(indent, "}");
        return false;
      }
      if (intoRef != null) {
        line(indent, "if (\"00\".equals(" + tmp + ")) {");
        emitReadIntoTransfer(file, intoRef, indent + 1);
        line(indent, "}");
      }
      return false;
    }

    private void emitReadIntoTransfer(ResolvedFile file, IdentifierRef intoRef, int indent) {
      ResolvedDataItem target = resolve(intoRef);
      if (target.isGroup() || target.isString()) {
        String offExpr = emitOffsetExpr(target, intoRef.subscripts());
        useImport(IMPORT_CBL_CODEC);
        String alphaExpr =
            "CblCodec.getAlpha("
                + file.recordBuffer().javaFieldName()
                + ", 0, "
                + file.recordLength()
                + ")";
        if (!target.isBufferBacked()) {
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

    private void emitWrite(WriteStmt stmt, int indent) {
      ResolvedDataItem rec = resolve(stmt.recordName());
      ResolvedFile file = files.fileForRecord(rec);
      if (stmt.fromSource() != null) {
        emitMove(new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
      }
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
      String call =
          file.javaFieldName()
              + ".write("
              + rec.byteLength()
              + ", "
              + beforeExpr
              + ", "
              + afterExpr
              + ")";
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        line(indent, call + ";");
      }
    }

    private void emitRewrite(RewriteStmt stmt, int indent) {
      ResolvedDataItem rec = resolve(stmt.recordName());
      ResolvedFile file = files.fileForRecord(rec);
      if (stmt.fromSource() != null) {
        emitMove(new MoveStmt(stmt.fromSource(), List.of(stmt.recordName()), stmt.span()), indent);
      }
      String call = file.javaFieldName() + ".rewrite()";
      if (file.fileStatus() != null) {
        emitSetFileStatus(file, call, indent);
      } else {
        line(indent, call + ";");
      }
    }

    private boolean emitStopRun(int indent) {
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
                  OperandExpr(FigurativeLiteral(FigurativeKind kind, var ignored3), var ignored2)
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
                : CodegenHelpers.repeatedCharExpr('0', Math.max(1, subjectWidth));
        case NumericLiteral ignored ->
            throw new IllegalArgumentException(
                "Numeric literal cannot be compared alphanumerically in EVALUATE");
      };
    }

    // --- DISPLAY ---

    private void emitDisplay(DisplayStmt stmt, int indent) {
      List<Operand> operands = stmt.operands();
      if (operands.isEmpty()) {
        if (!stmt.noAdvancing()) {
          line(indent, "System.out.println();");
        }
        return;
      }
      String printCall = stmt.noAdvancing() ? "System.out.print" : "System.out.println";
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
          yield switch (item.javaType()) {
            case STRING -> readExpr;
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
            case FLOAT, DOUBLE -> "String.valueOf(" + readExpr + ")";
          };
        }
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case NumericLiteral num ->
            CodegenHelpers.escapeJavaString(CodegenHelpers.formatDisplayNumericLiteral(num.raw()));
        case FigurativeLiteral fig -> fig.kind() == FigurativeKind.SPACE ? "\" \"" : "\"0\"";
      };
    }

    // --- MOVE ---

    private void emitMove(MoveStmt stmt, int indent) {
      if (stmt.targets().isEmpty()) {
        throw new IllegalArgumentException("MOVE requires at least one target");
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
      if (source instanceof IdentifierRef srcRef) {
        ResolvedDataItem src = resolve(srcRef);
        boolean needNativeSrc =
            src.isGroup() || anyNonGroupTarget || !src.isBufferBacked() || src.isString();
        String srcNativeExpr = null;
        if (needNativeSrc) {
          srcNativeExpr = emitRead(srcRef);
          if (targets.size() > 1) {
            // Snapshot source in its own type so heterogeneous targets and aliasing
            // (MOVE A TO A B) stay exact.
            String tmp = nextTemp();
            line(indent, javaTypeName(src.javaType()) + " " + tmp + " = " + srcNativeExpr + ";");
            srcNativeExpr = tmp;
          }
        }
        boolean needRawAlphaSrc =
            !src.isGroup() && anyGroupTarget && src.isBufferBacked() && !src.isString();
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
          boolean isGroupTransfer = src.isGroup() || dst.isGroup();
          if (isGroupTransfer) {
            String srcStr;
            if (src.isGroup() || src.isString()) {
              srcStr = srcNativeExpr;
            } else if (srcRawAlphaExpr != null) {
              srcStr = srcRawAlphaExpr;
            } else {
              srcStr =
                  switch (src.javaType()) {
                    case STRING -> srcNativeExpr;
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
                    case FLOAT, DOUBLE -> "String.valueOf(" + srcNativeExpr + ")";
                  };
            }
            if (dst.isBufferBacked()) {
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
            emitMoveFromItem(src, srcNativeExpr, dst, dstOff, indent);
          }
        }
      } else {
        Literal lit = (Literal) source;
        for (int i = 0; i < targets.size(); i++) {
          ResolvedDataItem target = targets.get(i);
          String dstOff = emitOffsetExpr(target, targetRefs.get(i).subscripts());
          emitMoveFromLiteral(lit, target, dstOff, indent);
        }
      }
    }

    private void emitMoveFromItem(
        ResolvedDataItem src, String srcExpr, ResolvedDataItem dst, String dstOff, int indent) {
      switch (dst.javaType()) {
        case STRING -> {
          switch (src.javaType()) {
            case STRING -> {
              if (dst.isBufferBacked() || src.length() == dst.length()) {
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
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.intToAlpha("
                          + srcExpr
                          + ", "
                          + src.integerDigits()
                          + ", "
                          + dst.length()
                          + ")"));
            }
            case BIG_DECIMAL -> {
              if (dst.isAlphabetic() || src.fractionalDigits() != 0) {
                throw new IllegalArgumentException(
                    "Cannot MOVE fractional/incompatible item to " + dst.cobolName());
              }
              useImport(IMPORT_CBL_DATA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "CblData.decIntToAlpha("
                          + srcExpr
                          + ", "
                          + src.integerDigits()
                          + ", "
                          + dst.length()
                          + ")"));
            }
            case FLOAT, DOUBLE ->
                throw new IllegalArgumentException(
                    "Cannot MOVE floating-point item to string target: " + dst.cobolName());
          }
        }
        case LONG -> {
          long mod = CodegenHelpers.pow10Long(dst.integerDigits());
          switch (src.javaType()) {
            case LONG -> {
              if (src.integerDigits() <= dst.integerDigits() && (!src.signed() || dst.signed())) {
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
            case STRING ->
                throw new IllegalArgumentException(
                    "Cannot MOVE string item to LONG target: " + dst.cobolName());
          }
        }
        case BIG_DECIMAL -> {
          switch (src.javaType()) {
            case LONG -> {
              useImport(IMPORT_BIG_DECIMAL);
              if (src.integerDigits() <= dst.integerDigits()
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
            case STRING ->
                throw new IllegalArgumentException(
                    "Cannot MOVE string item to BIG_DECIMAL target: " + dst.cobolName());
          }
        }
        case FLOAT -> {
          switch (src.javaType()) {
            case LONG, FLOAT -> line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            case BIG_DECIMAL ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".floatValue() + 0.0f"));
            case DOUBLE ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, "(float) " + srcExpr + " + 0.0f"));
            case STRING ->
                throw new IllegalArgumentException(
                    "Cannot MOVE string item to FLOAT target: " + dst.cobolName());
          }
        }
        case DOUBLE -> {
          switch (src.javaType()) {
            case LONG, FLOAT, DOUBLE -> line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr));
            case BIG_DECIMAL ->
                line(indent, emitWriteStmtAtOffset(dst, dstOff, srcExpr + ".doubleValue() + 0.0d"));
            case STRING ->
                throw new IllegalArgumentException(
                    "Cannot MOVE string item to DOUBLE target: " + dst.cobolName());
          }
        }
      }
    }

    private void emitMoveFromLiteral(Literal lit, ResolvedDataItem dst, String dstOff, int indent) {
      switch (dst.javaType()) {
        case STRING -> {
          switch (lit) {
            case StringLiteral str ->
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        CodegenHelpers.fitStringLiteralExpr(str.value(), dst.length())));
            case FigurativeLiteral fig -> {
              if (fig.kind() == FigurativeKind.SPACE) {
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst, dstOff, CodegenHelpers.repeatedCharExpr(' ', dst.length())));
              } else {
                if (dst.isAlphabetic()) {
                  throw new IllegalArgumentException(
                      "Cannot MOVE ZERO to PIC A: " + dst.cobolName());
                }
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst, dstOff, CodegenHelpers.repeatedCharExpr('0', dst.length())));
              }
            }
            case NumericLiteral num -> {
              if (dst.isAlphabetic() || num.raw().indexOf('.') >= 0) {
                throw new IllegalArgumentException(
                    "Cannot MOVE literal '" + num.raw() + "' to " + dst.cobolName());
              }
              String digits = CodegenHelpers.stripLeadingSign(num.raw());
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst, dstOff, CodegenHelpers.fitStringLiteralExpr(digits, dst.length())));
            }
          }
        }
        case LONG -> {
          if (isZeroFigurative(lit)) {
            line(indent, emitWriteStmtAtOffset(dst, dstOff, "0L"));
          } else if (lit instanceof NumericLiteral num) {
            line(
                indent,
                emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    CodegenHelpers.fitLongLiteralExpr(
                        num.value(), dst.integerDigits(), dst.signed())));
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
            line(
                indent,
                emitWriteStmtAtOffset(
                    dst,
                    dstOff,
                    CodegenHelpers.fitBigDecimalLiteralExpr(
                        num.value(), dst.integerDigits(), dst.fractionalDigits(), dst.signed())));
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

    private String fitFromBigDecimal(
        ResolvedDataItem target, String bdExpr, boolean rounded, boolean checkOverflow) {
      if (checkOverflow) {
        return switch (target.javaType()) {
          case LONG -> {
            useImport(IMPORT_CBL_DATA);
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
          case STRING ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to STRING target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useImport(IMPORT_CBL_DATA);
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          String fn = rounded ? "CblData.decToLongRound" : "CblData.decToLong";
          yield fn + "(" + bdExpr + ", " + mod + "L, " + target.signed() + ")";
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_CBL_DATA);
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
        case STRING ->
            throw new IllegalArgumentException(
                "Cannot assign numeric result to STRING target: " + target.cobolName());
      };
    }

    private String fitFromDouble(
        ResolvedDataItem target, String dblExpr, boolean rounded, boolean checkOverflow) {
      if (checkOverflow) {
        return switch (target.javaType()) {
          case LONG -> {
            useImport(IMPORT_CBL_DATA);
            useImport(IMPORT_CBL_DATA);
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
          case STRING ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to STRING target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useImport(IMPORT_CBL_DATA);
          useImport(IMPORT_CBL_DATA);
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
        case STRING ->
            throw new IllegalArgumentException(
                "Cannot assign numeric result to STRING target: " + target.cobolName());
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
      if (stmt.source() == AcceptSource.STDIN) {
        if (target.isString()) {
          if (target.isBufferBacked()) {
            line(indent, emitWriteStmt(targetRef, "_cblCtx.console().readLine()"));
          } else {
            useImport(IMPORT_CBL_DATA);
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "CblData.fixAlpha(_cblCtx.console().readLine(), " + target.length() + ")"));
          }
        } else {
          useImport(IMPORT_CBL_DATA);
          assignFromBigDecimal(
              targetRef,
              target,
              "CblData.parseDec(_cblCtx.console().readLine())",
              false,
              null,
              false,
              indent);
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
            case STDIN -> throw new IllegalStateException("Unreachable");
          };
      int conceptualWidth =
          switch (stmt.source()) {
            case DATE -> 6;
            case DATE_YYYYMMDD, TIME -> 8;
            case DAY -> 5;
            case DAY_YYYYDDD -> 7;
            case DAY_OF_WEEK -> 1;
            case STDIN -> throw new IllegalStateException("Unreachable");
          };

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
          if (conceptualWidth <= target.integerDigits()) {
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
              if (item.javaType() == JavaTypeKind.LONG) {
                useImport(IMPORT_CBL_DATA);
                long mod = CodegenHelpers.pow10Long(item.integerDigits());
                line(
                    indent,
                    emitWriteStmt(
                        target,
                        "CblData.fixLong(" + srcLong + ", " + mod + "L, " + item.signed() + ")"));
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
          for (IdentifierRef target : upDown.targets()) {
            ResolvedIndexName idx = ((ResolvedRef.IndexNameRef) resolveRef(target)).indexName();
            line(indent, idx.javaFieldName() + op + deltaExpr + ";");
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
          yield emitReadAsLong(item, emitOffsetExpr(item, ref.subscripts()));
        }
        case NumericLiteral num -> num.value().longValue() + "L";
        case FigurativeLiteral ignored -> "0L";
        case StringLiteral ignored ->
            throw new IllegalArgumentException("Expected integer operand in SET");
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
        } else {
          replacing.put(
              clause.category(), new ReplacingSnapshot(null, null, (Literal) clause.value()));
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
        ReplacingSnapshot snap = replacing.get(item.category());
        if (snap != null) {
          if (snap.srcItem() != null) {
            emitMoveFromItem(snap.srcItem(), snap.srcExpr(), item, offExpr, indent);
          } else {
            emitMoveFromLiteral(snap.lit(), item, offExpr, indent);
          }
        } else {
          Literal defLit =
              item.isNumeric()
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
        case LONG -> "BigDecimal.valueOf(" + read + ")";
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
          throw new IllegalArgumentException("SPACE cannot be used in numeric expression");
        }
        case StringLiteral ignored ->
            throw new IllegalArgumentException(
                "String literal cannot be used in numeric expression");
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
        case LONG, FLOAT -> "((double) " + read + ")";
        case BIG_DECIMAL -> read + ".doubleValue()";
        case DOUBLE -> read;
        case STRING ->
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
          throw new IllegalArgumentException("SPACE cannot be used in numeric expression");
        }
        case StringLiteral ignored ->
            throw new IllegalArgumentException(
                "String literal cannot be used in numeric expression");
      };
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
      };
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
          rightStr = CodegenHelpers.repeatedCharExpr('0', parent.length());
        }
      } else {
        throw new IllegalArgumentException(
            "Incompatible level-88 literal for non-numeric parent: " + parent.cobolName());
      }
      useImport(IMPORT_CBL_DATA);
      return "(CblData.cmpAlpha(" + parentRead + ", " + rightStr + ") " + opSym + " 0)";
    }

    private String emitComparison(ComparisonCondition cmp) {
      Expr left = cmp.left();
      Expr right = cmp.right();
      String opSym = opSymbol(cmp.op());
      String result;

      if (isNumericOrZero(left) && isNumericOrZero(right)) {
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

    private boolean isNumericOrZero(Expr expr) {
      return switch (expr) {
        case UnaryExpr ignored -> true;
        case BinaryExpr ignored -> true;
        case OperandExpr opExpr ->
            switch (opExpr.operand()) {
              case NumericLiteral ignored -> true;
              case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
              case IdentifierRef ref -> {
                ResolvedRef resolved = resolveRef(ref);
                if (resolved instanceof ResolvedRef.IndexNameRef) {
                  yield true;
                }
                yield ((ResolvedRef.DataItemRef) resolved).item().isNumeric();
              }
              case StringLiteral ignored -> false;
            };
      };
    }

    private String tryEmitExactLong(Expr expr) {
      if (!(expr instanceof OperandExpr opExpr)) {
        return null;
      }
      return switch (opExpr.operand()) {
        case IdentifierRef ref -> {
          ResolvedRef resolved = resolveRef(ref);
          if (resolved instanceof ResolvedRef.IndexNameRef(ResolvedIndexName idx)) {
            yield "((long) " + idx.javaFieldName() + ")";
          }
          ResolvedDataItem item = ((ResolvedRef.DataItemRef) resolved).item();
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
      };
    }

    private String emitAlphaCompareOperand(Operand op, Operand other) {
      return switch (op) {
        case IdentifierRef ref -> {
          ResolvedDataItem item = resolve(ref);
          if (!item.isString()) {
            throw new IllegalArgumentException(
                "Expected string item in alpha comparison: " + ref.name());
          }
          yield emitRead(ref);
        }
        case StringLiteral str -> CodegenHelpers.escapeJavaString(str.value());
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.SPACE) {
            // CblData.cmpAlpha pads the shorter string with ' ', so "" equals any run of spaces.
            yield "\"\"";
          }
          if (other instanceof IdentifierRef otherRef) {
            ResolvedDataItem otherItem = resolve(otherRef);
            if (!otherItem.isAlphanumeric()) {
              throw new IllegalArgumentException(
                  "ZERO can only compare against PIC X, not: " + otherRef.name());
            }
            yield CodegenHelpers.repeatedCharExpr('0', otherItem.length());
          }
          if (other instanceof StringLiteral otherStr) {
            yield CodegenHelpers.repeatedCharExpr('0', Math.max(1, otherStr.value().length()));
          }
          throw new IllegalArgumentException("Invalid ZERO alphanumeric comparison");
        }
        case NumericLiteral ignored ->
            throw new IllegalArgumentException(
                "Numeric literal cannot be compared alphanumerically");
      };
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
