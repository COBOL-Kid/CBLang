package dev.cblang.codegen;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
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
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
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
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.codegen.CodegenHelpers.Helper;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.RecordBuffer;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.ResolvedIndexName;
import dev.cblang.semantic.ResolvedRef;
import dev.cblang.semantic.SymbolTable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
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
    private final Set<String> imports = new TreeSet<>();
    private final EnumSet<Helper> helpers = EnumSet.noneOf(Helper.class);
    private final StringBuilder fieldsBuf = new StringBuilder();
    private final StringBuilder bodyBuf = new StringBuilder();
    private final StringBuilder initBuffersBuf = new StringBuilder();
    private int tempCounter = 0;

    Emitter(AnalyzedProgram program) {
      this.program = program;
      this.symbols = program.symbols();
    }

    GeneratedJava emit() {
      emitFields();
      boolean hasBuffers = !symbols.recordBuffers().isEmpty();
      if (hasBuffers) {
        line(2, "_cblInitBuffers();");
        emitInitBuffersMethod();
      }
      emitStatements(program.ast().statements(), 2);

      for (Helper helper : helpers) {
        imports.addAll(helper.requiredImports);
      }

      String className = program.javaClassName();
      StringBuilder out =
          new StringBuilder(fieldsBuf.length() + bodyBuf.length() + initBuffersBuf.length() + 512);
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
      out.append("    public void run() {\n");
      out.append(bodyBuf);
      out.append("    }\n");
      if (hasBuffers) {
        out.append('\n');
        out.append(initBuffersBuf);
      }
      out.append('\n');
      out.append("    public static void main(String[] args) {\n");
      out.append("        new ").append(className).append("().run();\n");
      out.append("    }\n");
      for (Helper helper : helpers) {
        out.append('\n').append(helper.source);
      }
      out.append("}\n");
      return new GeneratedJava(className, out.toString());
    }

    private void useImport(String fqn) {
      imports.add(fqn);
    }

    private void useHelper(Helper helper) {
      helpers.add(helper);
    }

    private String nextTemp() {
      // NamingUtil field names start with [a-z] or _[0-9], so _tmpN is disjoint from every COBOL
      // field.
      return "_tmp" + (tempCounter++);
    }

    private void line(int indent, String text) {
      bodyBuf.append("    ".repeat(indent)).append(text).append('\n');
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
        useHelper(Helper.IDX_CHECK);
        String subLong = emitSubscriptLongExpr(subscripts.get(i));
        String maxExpr = emitOccursLimitExpr(dim);
        String idxExpr = "_cblIdxCheck(" + subLong + ", " + maxExpr + ")";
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
        useHelper(Helper.GET_ALPHA);
        return "_cblGetAlpha(" + buf + ", " + offExpr + ", " + item.byteLength() + ")";
      }
      return switch (item.effectiveUsage()) {
        case DISPLAY -> {
          if (item.javaType() == JavaTypeKind.LONG) {
            useHelper(Helper.GET_ZONED_LONG);
            yield "_cblGetZonedLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signMode()
                + ")";
          }
          useHelper(Helper.GET_ZONED_DEC);
          yield "_cblGetZonedDec("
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
            useHelper(Helper.GET_COMP3_LONG);
            yield "_cblGetComp3Long("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.integerDigits()
                + ", "
                + item.signed()
                + ")";
          }
          useHelper(Helper.GET_COMP3_DEC);
          yield "_cblGetComp3Dec("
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
          useHelper(Helper.GET_BIN_LONG);
          String binCall =
              "_cblGetBinLong("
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
          useHelper(Helper.GET_COMP1);
          yield "_cblGetComp1(" + buf + ", " + offExpr + ")";
        }
        case COMP_2 -> {
          useHelper(Helper.GET_COMP2);
          yield "_cblGetComp2(" + buf + ", " + offExpr + ")";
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
        useHelper(Helper.PUT_ALPHA);
        return "_cblPutAlpha("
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
            useHelper(Helper.PUT_ZONED_LONG);
            yield "_cblPutZonedLong("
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
          useHelper(Helper.PUT_ZONED_DEC);
          yield "_cblPutZonedDec("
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
            useHelper(Helper.PUT_COMP3_LONG);
            yield "_cblPutComp3Long("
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
          useHelper(Helper.PUT_COMP3_DEC);
          yield "_cblPutComp3Dec("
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
            useHelper(Helper.PUT_BIN_LONG);
            yield "_cblPutBinLong("
                + buf
                + ", "
                + offExpr
                + ", "
                + item.byteLength()
                + ", "
                + valExpr
                + ");";
          }
          useHelper(Helper.PUT_BIN_DEC);
          yield "_cblPutBinDec("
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
          useHelper(Helper.PUT_COMP1);
          yield "_cblPutComp1(" + buf + ", " + offExpr + ", " + valExpr + ");";
        }
        case COMP_2 -> {
          useHelper(Helper.PUT_COMP2);
          yield "_cblPutComp2(" + buf + ", " + offExpr + ", " + valExpr + ");";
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
        case StopRunStmt ignored -> {
          line(indent, "return;");
          yield true;
        }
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
              useHelper(Helper.FMT_LONG);
              yield "_cblFmtLong(" + readExpr + ", " + item.integerDigits() + ")";
            }
            case BIG_DECIMAL -> {
              useHelper(Helper.FMT_DEC);
              yield "_cblFmtDec("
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
          useHelper(Helper.GET_ALPHA);
          String rawExpr =
              "_cblGetAlpha("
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
                      useHelper(Helper.INT_TO_ALPHA);
                      yield "_cblIntToAlpha("
                          + srcNativeExpr
                          + ", "
                          + src.integerDigits()
                          + ", "
                          + src.integerDigits()
                          + ")";
                    }
                    case BIG_DECIMAL -> {
                      useHelper(Helper.DEC_INT_TO_ALPHA);
                      yield "_cblDecIntToAlpha("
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
              useHelper(Helper.PUT_ALPHA);
              line(
                  indent,
                  "_cblPutAlpha("
                      + dst.recordBuffer().javaFieldName()
                      + ", "
                      + emitOffsetExpr(dst, dstRef.subscripts())
                      + ", "
                      + dst.byteLength()
                      + ", "
                      + srcStr
                      + ");");
            } else if (dst.isString()) {
              useHelper(Helper.FIX_ALPHA);
              line(
                  indent,
                  dst.javaFieldName() + " = _cblFixAlpha(" + srcStr + ", " + dst.length() + ");");
            } else {
              useHelper(Helper.PARSE_DEC);
              assignFromBigDecimal(
                  dstRef, dst, "_cblParseDec(" + srcStr + ")", false, null, false, indent);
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
                useHelper(Helper.FIX_ALPHA);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst, dstOff, "_cblFixAlpha(" + srcExpr + ", " + dst.length() + ")"));
              }
            }
            case LONG -> {
              if (dst.isAlphabetic()) {
                throw new IllegalArgumentException(
                    "Cannot MOVE numeric item to PIC A: " + dst.cobolName());
              }
              useHelper(Helper.INT_TO_ALPHA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblIntToAlpha("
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
              useHelper(Helper.DEC_INT_TO_ALPHA);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblDecIntToAlpha("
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
                useHelper(Helper.FIX_LONG);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        "_cblFixLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
              }
            }
            case BIG_DECIMAL -> {
              useHelper(Helper.DEC_TO_LONG);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblDecToLong(" + srcExpr + ", " + mod + "L, " + dst.signed() + ")"));
            }
            case FLOAT -> {
              useHelper(Helper.DEC_TO_LONG);
              useHelper(Helper.FLOAT_TO_DEC);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblDecToLong(_cblFloatToDec("
                          + srcExpr
                          + "), "
                          + mod
                          + "L, "
                          + dst.signed()
                          + ")"));
            }
            case DOUBLE -> {
              useHelper(Helper.DEC_TO_LONG);
              useHelper(Helper.DOUBLE_TO_DEC);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblDecToLong(_cblDoubleToDec("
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
                useHelper(Helper.FIX_DEC);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        "_cblFixDec(BigDecimal.valueOf("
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
                useHelper(Helper.FIX_DEC);
                line(
                    indent,
                    emitWriteStmtAtOffset(
                        dst,
                        dstOff,
                        "_cblFixDec("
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
              useHelper(Helper.FIX_DEC);
              useHelper(Helper.FLOAT_TO_DEC);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblFixDec(_cblFloatToDec("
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
              useHelper(Helper.FIX_DEC);
              useHelper(Helper.DOUBLE_TO_DEC);
              line(
                  indent,
                  emitWriteStmtAtOffset(
                      dst,
                      dstOff,
                      "_cblFixDec(_cblDoubleToDec("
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
          useHelper(Helper.DIV_DOUBLE);
          assignFromDouble(
              target.ref(),
              target.item(),
              "_cblDivDouble("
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
            useHelper(Helper.DIV_DOUBLE);
            assignFromDouble(
                target.ref(),
                item,
                "_cblDivDouble(" + toDoubleRef(target.ref()) + ", " + divExpr + ")",
                target.rounded(),
                seVar,
                wrapEach,
                indent);
          } else if (item.isFloatingPoint()) {
            useHelper(Helper.DIV_DOUBLE);
            assignFromDouble(
                target.ref(),
                item,
                "_cblDivDouble(" + toDoubleRef(target.ref()) + ", " + divExpr + ".doubleValue())",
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
        useHelper(Helper.DIV_DOUBLE);
        assignDoubleToTargets(
            "_cblDivDouble(" + toDoubleExpr(dividend) + ", " + toDoubleExpr(divisor) + ")",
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
        useHelper(Helper.DIV_DOUBLE);
        if (!qTarget.isFloatingPoint()) {
          useImport(IMPORT_BIG_DECIMAL);
          useImport(IMPORT_ROUNDING_MODE);
          useHelper(Helper.DOUBLE_TO_DEC);
          String qIntVar;
          String qFitSource;
          if (qRounded) {
            String qFullVar = nextTemp();
            line(
                indent,
                "BigDecimal "
                    + qFullVar
                    + " = _cblDoubleToDec(_cblDivDouble("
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
                    + " = _cblDoubleToDec(_cblDivDouble("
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
                "_cblDoubleToDec("
                    + divdVar
                    + ").subtract("
                    + qIntVar
                    + ".multiply(_cblDoubleToDec("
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
                      "_cblDivDouble(" + divdVar + ", " + divrVar + ")",
                      qRounded,
                      checkOverflow)
                  + ";");
          if (!rTarget.isFloatingPoint()) {
            useHelper(Helper.DOUBLE_TO_DEC);
            String qAsBd;
            if (qTarget.javaType() == JavaTypeKind.FLOAT) {
              useHelper(Helper.FLOAT_TO_DEC);
              qAsBd = "_cblFloatToDec(" + qValVar + ")";
            } else {
              qAsBd = "_cblDoubleToDec(" + qValVar + ")";
            }
            String remBd =
                "_cblDoubleToDec("
                    + divdVar
                    + ").subtract("
                    + qAsBd
                    + ".multiply(_cblDoubleToDec("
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
              useHelper(Helper.FLOAT_TO_DEC);
              qAsBd = "_cblFloatToDec(" + qValVar + ")";
            } else {
              useHelper(Helper.DOUBLE_TO_DEC);
              qAsBd = "_cblDoubleToDec(" + qValVar + ")";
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
            useHelper(Helper.CHECK_DEC_TO_LONG);
            yield "_cblCheckDecToLong("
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
            useHelper(Helper.CHECK_FIX_DEC);
            yield "_cblCheckFixDec("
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
            useHelper(Helper.CHECK_FLOAT);
            yield "_cblCheckFloat((" + bdExpr + ").floatValue())";
          }
          case DOUBLE -> {
            useHelper(Helper.CHECK_DOUBLE);
            yield "_cblCheckDouble((" + bdExpr + ").doubleValue())";
          }
          case STRING ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to STRING target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useHelper(rounded ? Helper.DEC_TO_LONG_ROUND : Helper.DEC_TO_LONG);
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          String fn = rounded ? "_cblDecToLongRound" : "_cblDecToLong";
          yield fn + "(" + bdExpr + ", " + mod + "L, " + target.signed() + ")";
        }
        case BIG_DECIMAL -> {
          useHelper(rounded ? Helper.FIX_DEC_ROUND : Helper.FIX_DEC);
          String fn = rounded ? "_cblFixDecRound" : "_cblFixDec";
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
            useHelper(Helper.CHECK_DEC_TO_LONG);
            useHelper(Helper.DOUBLE_TO_DEC);
            yield "_cblCheckDecToLong(_cblDoubleToDec("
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
            useHelper(Helper.CHECK_FIX_DEC);
            useHelper(Helper.DOUBLE_TO_DEC);
            yield "_cblCheckFixDec(_cblDoubleToDec("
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
            useHelper(Helper.CHECK_FLOAT);
            yield "_cblCheckFloat((float) (" + dblExpr + "))";
          }
          case DOUBLE -> {
            useHelper(Helper.CHECK_DOUBLE);
            yield "_cblCheckDouble(" + dblExpr + ")";
          }
          case STRING ->
              throw new IllegalArgumentException(
                  "Cannot assign numeric result to STRING target: " + target.cobolName());
        };
      }
      return switch (target.javaType()) {
        case LONG -> {
          useHelper(rounded ? Helper.DEC_TO_LONG_ROUND : Helper.DEC_TO_LONG);
          useHelper(Helper.DOUBLE_TO_DEC);
          long mod = CodegenHelpers.pow10Long(target.integerDigits());
          String fn = rounded ? "_cblDecToLongRound" : "_cblDecToLong";
          yield fn + "(_cblDoubleToDec(" + dblExpr + "), " + mod + "L, " + target.signed() + ")";
        }
        case BIG_DECIMAL -> {
          useHelper(rounded ? Helper.FIX_DEC_ROUND : Helper.FIX_DEC);
          useHelper(Helper.DOUBLE_TO_DEC);
          String fn = rounded ? "_cblFixDecRound" : "_cblFixDec";
          yield fn
              + "(_cblDoubleToDec("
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
        useHelper(Helper.ACCEPT_STDIN);
        if (target.isString()) {
          if (target.isBufferBacked()) {
            line(indent, emitWriteStmt(targetRef, "_cblReadLine()"));
          } else {
            useHelper(Helper.FIX_ALPHA);
            line(
                indent,
                emitWriteStmt(targetRef, "_cblFixAlpha(_cblReadLine(), " + target.length() + ")"));
          }
        } else {
          useHelper(Helper.PARSE_DEC);
          assignFromBigDecimal(
              targetRef, target, "_cblParseDec(_cblReadLine())", false, null, false, indent);
        }
        return;
      }

      String callExpr =
          switch (stmt.source()) {
            case DATE -> {
              useHelper(Helper.ACCEPT_DATE);
              yield "_cblAcceptDate()";
            }
            case DATE_YYYYMMDD -> {
              useHelper(Helper.ACCEPT_DATE_YYYYMMDD);
              yield "_cblAcceptDateYyyymmdd()";
            }
            case DAY -> {
              useHelper(Helper.ACCEPT_DAY);
              yield "_cblAcceptDay()";
            }
            case DAY_YYYYDDD -> {
              useHelper(Helper.ACCEPT_DAY_YYYYDDD);
              yield "_cblAcceptDayYyyyddd()";
            }
            case DAY_OF_WEEK -> {
              useHelper(Helper.ACCEPT_DAY_OF_WEEK);
              yield "_cblAcceptDayOfWeek()";
            }
            case TIME -> {
              useHelper(Helper.ACCEPT_TIME);
              yield "_cblAcceptTime()";
            }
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
          useHelper(Helper.INT_TO_ALPHA);
          line(
              indent,
              emitWriteStmt(
                  targetRef,
                  "_cblIntToAlpha("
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
            useHelper(Helper.FIX_LONG);
            long mod = CodegenHelpers.pow10Long(target.integerDigits());
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "_cblFixLong(" + callExpr + ", " + mod + "L, " + target.signed() + ")"));
          }
        }
        case BIG_DECIMAL -> {
          useImport(IMPORT_BIG_DECIMAL);
          if (conceptualWidth <= target.integerDigits() && target.fractionalDigits() == 0) {
            line(indent, emitWriteStmt(targetRef, "BigDecimal.valueOf(" + callExpr + ")"));
          } else {
            useHelper(Helper.FIX_DEC);
            line(
                indent,
                emitWriteStmt(
                    targetRef,
                    "_cblFixDec(BigDecimal.valueOf("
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
                useHelper(Helper.FIX_LONG);
                long mod = CodegenHelpers.pow10Long(item.integerDigits());
                line(
                    indent,
                    emitWriteStmt(
                        target,
                        "_cblFixLong(" + srcLong + ", " + mod + "L, " + item.signed() + ")"));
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
              useHelper(Helper.POW);
              yield "_cblPow(" + left + ", " + right + ")";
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
              useHelper(Helper.DIV_DOUBLE);
              yield "_cblDivDouble(" + left + ", " + right + ")";
            }
            case POW -> {
              useHelper(Helper.POW_DOUBLE);
              yield "_cblPowDouble(" + left + ", " + right + ")";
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
      useHelper(Helper.CMP_ALPHA);
      return "(_cblCmpAlpha(" + parentRead + ", " + rightStr + ") " + opSym + " 0)";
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
        useHelper(Helper.CMP_ALPHA);
        result = "(_cblCmpAlpha(" + leftStr + ", " + rightStr + ") " + opSym + " 0)";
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
            // _cblCmpAlpha pads the shorter string with ' ', so "" equals any run of spaces.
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
