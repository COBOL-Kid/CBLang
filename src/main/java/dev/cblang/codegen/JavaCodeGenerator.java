package dev.cblang.codegen;

import dev.cblang.ast.AddStmt;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.codegen.CodegenHelpers.Helper;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.SymbolTable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class JavaCodeGenerator {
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
        private int tempCounter = 0;

        Emitter(AnalyzedProgram program) {
            this.program = program;
            this.symbols = program.symbols();
        }

        GeneratedJava emit() {
            emitFields();
            emitStatements(program.ast().statements(), 2);

            for (Helper helper : helpers) {
                imports.addAll(helper.requiredImports);
            }

            String className = program.javaClassName();
            StringBuilder out = new StringBuilder(fieldsBuf.length() + bodyBuf.length() + 512);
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
            out.append("    }\n\n");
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
            // NamingUtil field names start with [a-z] or _[0-9], so _tmpN is disjoint from every COBOL field.
            return "_tmp" + (tempCounter++);
        }

        private void line(int indent, String text) {
            bodyBuf.append("    ".repeat(indent)).append(text).append('\n');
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

        private ResolvedDataItem resolve(IdentifierRef ref) {
            return symbols.lookup(ref.name())
                    .orElseThrow(() -> new IllegalArgumentException("Unresolved identifier: " + ref.name()));
        }

        private ResolvedDataItem resolveNumeric(IdentifierRef ref) {
            ResolvedDataItem item = resolve(ref);
            if (!item.isNumeric()) {
                throw new IllegalArgumentException("Expected numeric data item: " + ref.name());
            }
            return item;
        }

        private List<ResolvedDataItem> resolveNumericTargets(List<IdentifierRef> refs) {
            List<ResolvedDataItem> result = new ArrayList<>(refs.size());
            for (IdentifierRef ref : refs) {
                result.add(resolveNumeric(ref));
            }
            return result;
        }

        private List<ResolvedDataItem> resolveNumericOperandTargets(List<Operand> operands) {
            List<ResolvedDataItem> result = new ArrayList<>(operands.size());
            for (Operand op : operands) {
                if (!(op instanceof IdentifierRef ref)) {
                    throw new IllegalArgumentException("Expected mutable numeric identifier target");
                }
                result.add(resolveNumeric(ref));
            }
            return result;
        }

        // --- WORKING-STORAGE fields ---

        private void emitFields() {
            for (ResolvedDataItem item : symbols.items()) {
                String type = javaTypeName(item.javaType());
                String init = emitInitialValue(item);
                fieldsBuf.append("    private ")
                        .append(type)
                        .append(' ')
                        .append(item.javaFieldName())
                        .append(" = ")
                        .append(init)
                        .append(";\n");
            }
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
                        yield CodegenHelpers.fitLongLiteralExpr(num.value(), item.integerDigits(), item.signed());
                    }
                    throw new IllegalArgumentException("Incompatible VALUE for LONG item: " + item.cobolName());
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
                    throw new IllegalArgumentException("Incompatible VALUE for BIG_DECIMAL item: " + item.cobolName());
                }
                case FLOAT -> {
                    if (init == null || isZeroFigurative(init)) {
                        yield "0.0f";
                    }
                    if (init instanceof NumericLiteral num) {
                        yield CodegenHelpers.safeFloatLiteralExpr(num.value());
                    }
                    throw new IllegalArgumentException("Incompatible VALUE for FLOAT item: " + item.cobolName());
                }
                case DOUBLE -> {
                    if (init == null || isZeroFigurative(init)) {
                        yield "0.0d";
                    }
                    if (init instanceof NumericLiteral num) {
                        yield CodegenHelpers.safeDoubleLiteralExpr(num.value());
                    }
                    throw new IllegalArgumentException("Incompatible VALUE for DOUBLE item: " + item.cobolName());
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
                    throw new IllegalArgumentException("ZERO VALUE is invalid for PIC A item: " + item.cobolName());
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
                case AddStmt add -> {
                    emitAdd(add, indent);
                    yield false;
                }
                case SubtractStmt sub -> {
                    emitSubtract(sub, indent);
                    yield false;
                }
                case MultiplyStmt mul -> {
                    emitMultiply(mul, indent);
                    yield false;
                }
                case DivideStmt div -> {
                    emitDivide(div, indent);
                    yield false;
                }
                case ComputeStmt compute -> {
                    emitCompute(compute, indent);
                    yield false;
                }
                case IfStmt ifStmt -> emitIf(ifStmt, indent);
                case StopRunStmt ignored -> {
                    line(indent, "return;");
                    yield true;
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

        // Always emits an expression of static Java type String so adjacent operands concatenate, never add.
        private String emitDisplayOperand(Operand op) {
            return switch (op) {
                case IdentifierRef ref -> {
                    ResolvedDataItem item = resolve(ref);
                    yield switch (item.javaType()) {
                        case STRING -> item.javaFieldName();
                        case LONG -> {
                            useHelper(Helper.FMT_LONG);
                            yield "_cblFmtLong(" + item.javaFieldName() + ", " + item.integerDigits() + ")";
                        }
                        case BIG_DECIMAL -> {
                            useHelper(Helper.FMT_DEC);
                            yield "_cblFmtDec(" + item.javaFieldName() + ", "
                                    + item.integerDigits() + ", " + item.fractionalDigits() + ")";
                        }
                        case FLOAT, DOUBLE -> "String.valueOf(" + item.javaFieldName() + ")";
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
            List<ResolvedDataItem> targets = new ArrayList<>(stmt.targets().size());
            for (IdentifierRef ref : stmt.targets()) {
                targets.add(resolve(ref));
            }
            Operand source = stmt.source();
            if (source instanceof IdentifierRef srcRef) {
                ResolvedDataItem src = resolve(srcRef);
                String srcExpr = src.javaFieldName();
                if (targets.size() > 1) {
                    // Snapshot source in its own type so heterogeneous targets and aliasing (MOVE A TO A B) stay exact.
                    String tmp = nextTemp();
                    line(indent, javaTypeName(src.javaType()) + " " + tmp + " = " + srcExpr + ";");
                    srcExpr = tmp;
                }
                for (ResolvedDataItem target : targets) {
                    emitMoveFromItem(src, srcExpr, target, indent);
                }
            } else {
                Literal lit = (Literal) source;
                for (ResolvedDataItem target : targets) {
                    emitMoveFromLiteral(lit, target, indent);
                }
            }
        }

        private void emitMoveFromItem(ResolvedDataItem src, String srcExpr, ResolvedDataItem dst, int indent) {
            String dstField = dst.javaFieldName();
            switch (dst.javaType()) {
                case STRING -> {
                    switch (src.javaType()) {
                        case STRING -> {
                            if (src.length() == dst.length()) {
                                line(indent, dstField + " = " + srcExpr + ";");
                            } else {
                                useHelper(Helper.FIX_ALPHA);
                                line(indent, dstField + " = _cblFixAlpha(" + srcExpr + ", " + dst.length() + ");");
                            }
                        }
                        case LONG -> {
                            if (dst.isAlphabetic()) {
                                throw new IllegalArgumentException("Cannot MOVE numeric item to PIC A: " + dst.cobolName());
                            }
                            useHelper(Helper.INT_TO_ALPHA);
                            line(indent, dstField + " = _cblIntToAlpha("
                                    + srcExpr + ", " + src.integerDigits() + ", " + dst.length() + ");");
                        }
                        case BIG_DECIMAL -> {
                            if (dst.isAlphabetic() || src.fractionalDigits() != 0) {
                                throw new IllegalArgumentException(
                                        "Cannot MOVE fractional/incompatible item to " + dst.cobolName());
                            }
                            useHelper(Helper.DEC_INT_TO_ALPHA);
                            line(indent, dstField + " = _cblDecIntToAlpha("
                                    + srcExpr + ", " + src.integerDigits() + ", " + dst.length() + ");");
                        }
                        case FLOAT, DOUBLE -> throw new IllegalArgumentException(
                                "Cannot MOVE floating-point item to string target: " + dst.cobolName());
                    }
                }
                case LONG -> {
                    long mod = CodegenHelpers.pow10Long(dst.integerDigits());
                    switch (src.javaType()) {
                        case LONG -> {
                            if (src.integerDigits() <= dst.integerDigits() && (!src.signed() || dst.signed())) {
                                line(indent, dstField + " = " + srcExpr + ";");
                            } else {
                                useHelper(Helper.FIX_LONG);
                                line(indent, dstField + " = _cblFixLong("
                                        + srcExpr + ", " + mod + "L, " + dst.signed() + ");");
                            }
                        }
                        case BIG_DECIMAL -> {
                            useHelper(Helper.DEC_TO_LONG);
                            line(indent, dstField + " = _cblDecToLong("
                                    + srcExpr + ", " + mod + "L, " + dst.signed() + ");");
                        }
                        case FLOAT -> {
                            useHelper(Helper.DEC_TO_LONG);
                            useHelper(Helper.FLOAT_TO_DEC);
                            line(indent, dstField + " = _cblDecToLong(_cblFloatToDec("
                                    + srcExpr + "), " + mod + "L, " + dst.signed() + ");");
                        }
                        case DOUBLE -> {
                            useHelper(Helper.DEC_TO_LONG);
                            useHelper(Helper.DOUBLE_TO_DEC);
                            line(indent, dstField + " = _cblDecToLong(_cblDoubleToDec("
                                    + srcExpr + "), " + mod + "L, " + dst.signed() + ");");
                        }
                        case STRING -> throw new IllegalArgumentException(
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
                                line(indent, dstField + " = BigDecimal.valueOf(" + srcExpr + ");");
                            } else {
                                useHelper(Helper.FIX_DEC);
                                line(indent, dstField + " = _cblFixDec(BigDecimal.valueOf(" + srcExpr + "), "
                                        + dst.integerDigits() + ", " + dst.fractionalDigits()
                                        + ", " + dst.signed() + ");");
                            }
                        }
                        case BIG_DECIMAL -> {
                            if (src.integerDigits() <= dst.integerDigits()
                                    && src.fractionalDigits() == dst.fractionalDigits()
                                    && (!src.signed() || dst.signed())) {
                                line(indent, dstField + " = " + srcExpr + ";");
                            } else {
                                useHelper(Helper.FIX_DEC);
                                line(indent, dstField + " = _cblFixDec(" + srcExpr + ", "
                                        + dst.integerDigits() + ", " + dst.fractionalDigits()
                                        + ", " + dst.signed() + ");");
                            }
                        }
                        case FLOAT -> {
                            useHelper(Helper.FIX_DEC);
                            useHelper(Helper.FLOAT_TO_DEC);
                            line(indent, dstField + " = _cblFixDec(_cblFloatToDec(" + srcExpr + "), "
                                    + dst.integerDigits() + ", " + dst.fractionalDigits()
                                    + ", " + dst.signed() + ");");
                        }
                        case DOUBLE -> {
                            useHelper(Helper.FIX_DEC);
                            useHelper(Helper.DOUBLE_TO_DEC);
                            line(indent, dstField + " = _cblFixDec(_cblDoubleToDec(" + srcExpr + "), "
                                    + dst.integerDigits() + ", " + dst.fractionalDigits()
                                    + ", " + dst.signed() + ");");
                        }
                        case STRING -> throw new IllegalArgumentException(
                                "Cannot MOVE string item to BIG_DECIMAL target: " + dst.cobolName());
                    }
                }
                case FLOAT -> {
                    switch (src.javaType()) {
                        case LONG, FLOAT -> line(indent, dstField + " = " + srcExpr + ";");
                        case BIG_DECIMAL -> line(indent, dstField + " = " + srcExpr + ".floatValue() + 0.0f;");
                        case DOUBLE -> line(indent, dstField + " = (float) " + srcExpr + " + 0.0f;");
                        case STRING -> throw new IllegalArgumentException(
                                "Cannot MOVE string item to FLOAT target: " + dst.cobolName());
                    }
                }
                case DOUBLE -> {
                    switch (src.javaType()) {
                        case LONG, FLOAT, DOUBLE -> line(indent, dstField + " = " + srcExpr + ";");
                        case BIG_DECIMAL -> line(indent, dstField + " = " + srcExpr + ".doubleValue() + 0.0d;");
                        case STRING -> throw new IllegalArgumentException(
                                "Cannot MOVE string item to DOUBLE target: " + dst.cobolName());
                    }
                }
            }
        }

        private void emitMoveFromLiteral(Literal lit, ResolvedDataItem dst, int indent) {
            String dstField = dst.javaFieldName();
            switch (dst.javaType()) {
                case STRING -> {
                    switch (lit) {
                        case StringLiteral str -> line(
                                indent, dstField + " = " + CodegenHelpers.fitStringLiteralExpr(str.value(), dst.length()) + ";");
                        case FigurativeLiteral fig -> {
                            if (fig.kind() == FigurativeKind.SPACE) {
                                line(indent, dstField + " = " + CodegenHelpers.repeatedCharExpr(' ', dst.length()) + ";");
                            } else {
                                if (dst.isAlphabetic()) {
                                    throw new IllegalArgumentException("Cannot MOVE ZERO to PIC A: " + dst.cobolName());
                                }
                                line(indent, dstField + " = " + CodegenHelpers.repeatedCharExpr('0', dst.length()) + ";");
                            }
                        }
                        case NumericLiteral num -> {
                            if (dst.isAlphabetic() || num.raw().indexOf('.') >= 0) {
                                throw new IllegalArgumentException(
                                        "Cannot MOVE literal '" + num.raw() + "' to " + dst.cobolName());
                            }
                            String digits = CodegenHelpers.stripLeadingSign(num.raw());
                            line(indent, dstField + " = " + CodegenHelpers.fitStringLiteralExpr(digits, dst.length()) + ";");
                        }
                    }
                }
                case LONG -> {
                    if (isZeroFigurative(lit)) {
                        line(indent, dstField + " = 0L;");
                    } else if (lit instanceof NumericLiteral num) {
                        line(indent, dstField + " = "
                                + CodegenHelpers.fitLongLiteralExpr(num.value(), dst.integerDigits(), dst.signed()) + ";");
                    } else {
                        throw new IllegalArgumentException("Cannot MOVE non-numeric literal to LONG: " + dst.cobolName());
                    }
                }
                case BIG_DECIMAL -> {
                    useImport(IMPORT_BIG_DECIMAL);
                    if (isZeroFigurative(lit)) {
                        line(indent, dstField + " = " + CodegenHelpers.zeroBigDecimalExpr(dst.fractionalDigits()) + ";");
                    } else if (lit instanceof NumericLiteral num) {
                        line(indent, dstField + " = "
                                + CodegenHelpers.fitBigDecimalLiteralExpr(
                                        num.value(), dst.integerDigits(), dst.fractionalDigits(), dst.signed())
                                + ";");
                    } else {
                        throw new IllegalArgumentException(
                                "Cannot MOVE non-numeric literal to BIG_DECIMAL: " + dst.cobolName());
                    }
                }
                case FLOAT -> {
                    if (isZeroFigurative(lit)) {
                        line(indent, dstField + " = 0.0f;");
                    } else if (lit instanceof NumericLiteral num) {
                        line(indent, dstField + " = " + CodegenHelpers.safeFloatLiteralExpr(num.value()) + ";");
                    } else {
                        throw new IllegalArgumentException("Cannot MOVE non-numeric literal to FLOAT: " + dst.cobolName());
                    }
                }
                case DOUBLE -> {
                    if (isZeroFigurative(lit)) {
                        line(indent, dstField + " = 0.0d;");
                    } else if (lit instanceof NumericLiteral num) {
                        line(indent, dstField + " = " + CodegenHelpers.safeDoubleLiteralExpr(num.value()) + ";");
                    } else {
                        throw new IllegalArgumentException("Cannot MOVE non-numeric literal to DOUBLE: " + dst.cobolName());
                    }
                }
            }
        }

        // --- Arithmetic: ADD / SUBTRACT / MULTIPLY / DIVIDE / COMPUTE ---

        private void emitAdd(AddStmt stmt, int indent) {
            if (stmt.addends().isEmpty()) {
                throw new IllegalArgumentException("ADD requires at least one addend");
            }
            if (stmt.givingTargets().isEmpty()) {
                if (stmt.toOperands().isEmpty()) {
                    throw new IllegalArgumentException("ADD without GIVING requires TO targets");
                }
                List<ResolvedDataItem> targets = resolveNumericOperandTargets(stmt.toOperands());
                boolean srcDouble = anyFloatingPoint(stmt.addends());
                if (targets.size() == 1 && (srcDouble || targets.get(0).isFloatingPoint())) {
                    ResolvedDataItem target = targets.get(0);
                    String sumExpr = sumDouble(stmt.addends(), indent);
                    assignFromDouble(target, "(" + toDoubleItem(target) + " + " + sumExpr + ")", indent);
                    return;
                }
                String sumExpr = srcDouble
                        ? sumDouble(stmt.addends(), indent)
                        : sumBigDecimal(stmt.addends(), indent);
                if (targets.size() > 1 && stmt.addends().size() <= SUM_ACCUMULATOR_THRESHOLD) {
                    String tmp = nextTemp();
                    line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + sumExpr + ";");
                    sumExpr = tmp;
                }
                for (ResolvedDataItem target : targets) {
                    if (srcDouble) {
                        assignFromDouble(target, "(" + toDoubleItem(target) + " + " + sumExpr + ")", indent);
                    } else if (target.isFloatingPoint()) {
                        assignFromDouble(target, "(" + toDoubleItem(target) + " + " + sumExpr + ".doubleValue())", indent);
                    } else {
                        assignFromBigDecimal(target, toBigDecimalItem(target) + ".add(" + sumExpr + ")", indent);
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
            List<ResolvedDataItem> targets = resolveNumericTargets(stmt.givingTargets());
            boolean useDouble = anyFloatingPoint(allSources);
            if (useDouble) {
                String sumExpr = sumDouble(allSources, indent);
                if (allSources.size() > SUM_ACCUMULATOR_THRESHOLD) {
                    for (ResolvedDataItem target : targets) {
                        assignFromDouble(target, sumExpr, indent);
                    }
                } else {
                    assignDoubleToTargets(sumExpr, targets, indent);
                }
            } else {
                String sumExpr = sumBigDecimal(allSources, indent);
                if (allSources.size() > SUM_ACCUMULATOR_THRESHOLD) {
                    for (ResolvedDataItem target : targets) {
                        assignFromBigDecimal(target, sumExpr, indent);
                    }
                } else {
                    assignBigDecimalToTargets(sumExpr, targets, indent);
                }
            }
        }

        private void emitSubtract(SubtractStmt stmt, int indent) {
            if (stmt.subtrahends().isEmpty() || stmt.fromOperands().isEmpty()) {
                throw new IllegalArgumentException("SUBTRACT requires subtrahends and FROM operands");
            }
            if (stmt.givingTargets().isEmpty()) {
                List<ResolvedDataItem> targets = resolveNumericOperandTargets(stmt.fromOperands());
                boolean srcDouble = anyFloatingPoint(stmt.subtrahends());
                if (targets.size() == 1 && (srcDouble || targets.get(0).isFloatingPoint())) {
                    ResolvedDataItem target = targets.get(0);
                    String subExpr = sumDouble(stmt.subtrahends(), indent);
                    assignFromDouble(target, "(" + toDoubleItem(target) + " - " + subExpr + ")", indent);
                    return;
                }
                String subExpr = srcDouble
                        ? sumDouble(stmt.subtrahends(), indent)
                        : sumBigDecimal(stmt.subtrahends(), indent);
                if (targets.size() > 1 && stmt.subtrahends().size() <= SUM_ACCUMULATOR_THRESHOLD) {
                    String tmp = nextTemp();
                    line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + subExpr + ";");
                    subExpr = tmp;
                }
                for (ResolvedDataItem target : targets) {
                    if (srcDouble) {
                        assignFromDouble(target, "(" + toDoubleItem(target) + " - " + subExpr + ")", indent);
                    } else if (target.isFloatingPoint()) {
                        assignFromDouble(target, "(" + toDoubleItem(target) + " - " + subExpr + ".doubleValue())", indent);
                    } else {
                        assignFromBigDecimal(target, toBigDecimalItem(target) + ".subtract(" + subExpr + ")", indent);
                    }
                }
                return;
            }
            if (stmt.fromOperands().size() != 1) {
                throw new IllegalArgumentException("SUBTRACT ... GIVING requires exactly one FROM operand");
            }
            Operand minuend = stmt.fromOperands().get(0);
            List<ResolvedDataItem> targets = resolveNumericTargets(stmt.givingTargets());
            boolean useDouble = anyFloatingPoint(stmt.subtrahends()) || isFloatingPoint(minuend);
            if (useDouble) {
                String subExpr = sumDouble(stmt.subtrahends(), indent);
                assignDoubleToTargets(
                        "(" + toDoubleExpr(minuend) + " - " + subExpr + ")", targets, indent);
            } else {
                String subExpr = sumBigDecimal(stmt.subtrahends(), indent);
                assignBigDecimalToTargets(
                        toBigDecimalExpr(minuend) + ".subtract(" + subExpr + ")",
                        targets,
                        indent);
            }
        }

        private void emitMultiply(MultiplyStmt stmt, int indent) {
            if (stmt.byOperands().isEmpty()) {
                throw new IllegalArgumentException("MULTIPLY requires at least one BY operand");
            }
            if (stmt.givingTargets().isEmpty()) {
                List<ResolvedDataItem> targets = resolveNumericOperandTargets(stmt.byOperands());
                boolean srcDouble = isFloatingPoint(stmt.factor());
                if (targets.size() == 1 && (srcDouble || targets.get(0).isFloatingPoint())) {
                    ResolvedDataItem target = targets.get(0);
                    assignFromDouble(
                            target, "(" + toDoubleItem(target) + " * " + toDoubleExpr(stmt.factor()) + ")", indent);
                    return;
                }
                String factorExpr = srcDouble ? toDoubleExpr(stmt.factor()) : toBigDecimalExpr(stmt.factor());
                if (targets.size() > 1) {
                    String tmp = nextTemp();
                    line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + factorExpr + ";");
                    factorExpr = tmp;
                }
                for (ResolvedDataItem target : targets) {
                    if (srcDouble) {
                        assignFromDouble(target, "(" + toDoubleItem(target) + " * " + factorExpr + ")", indent);
                    } else if (target.isFloatingPoint()) {
                        assignFromDouble(
                                target, "(" + toDoubleItem(target) + " * " + factorExpr + ".doubleValue())", indent);
                    } else {
                        assignFromBigDecimal(target, toBigDecimalItem(target) + ".multiply(" + factorExpr + ")", indent);
                    }
                }
                return;
            }
            if (stmt.byOperands().size() != 1) {
                throw new IllegalArgumentException("MULTIPLY ... GIVING requires exactly one BY operand");
            }
            Operand right = stmt.byOperands().get(0);
            List<ResolvedDataItem> targets = resolveNumericTargets(stmt.givingTargets());
            boolean useDouble = isFloatingPoint(stmt.factor()) || isFloatingPoint(right);
            if (useDouble) {
                assignDoubleToTargets(
                        "(" + toDoubleExpr(stmt.factor()) + " * " + toDoubleExpr(right) + ")", targets, indent);
            } else {
                assignBigDecimalToTargets(
                        toBigDecimalExpr(stmt.factor()) + ".multiply(" + toBigDecimalExpr(right) + ")",
                        targets,
                        indent);
            }
        }

        private void emitDivide(DivideStmt stmt, int indent) {
            if (stmt.secondOperands().isEmpty()) {
                throw new IllegalArgumentException("DIVIDE requires at least one second operand");
            }
            if (stmt.givingTargets().isEmpty()) {
                if (stmt.form() != DivideForm.INTO || stmt.remainderTarget() != null) {
                    throw new IllegalArgumentException("DIVIDE without GIVING requires INTO form and no REMAINDER");
                }
                List<ResolvedDataItem> targets = resolveNumericOperandTargets(stmt.secondOperands());
                boolean srcDouble = isFloatingPoint(stmt.first());
                if (targets.size() == 1 && (srcDouble || targets.get(0).isFloatingPoint())) {
                    ResolvedDataItem target = targets.get(0);
                    useHelper(Helper.DIV_DOUBLE);
                    assignFromDouble(
                            target,
                            "_cblDivDouble(" + toDoubleItem(target) + ", " + toDoubleExpr(stmt.first()) + ")",
                            indent);
                    return;
                }
                String divExpr = srcDouble ? toDoubleExpr(stmt.first()) : toBigDecimalExpr(stmt.first());
                if (targets.size() > 1) {
                    String tmp = nextTemp();
                    line(indent, (srcDouble ? "double " : "BigDecimal ") + tmp + " = " + divExpr + ";");
                    divExpr = tmp;
                }
                for (ResolvedDataItem target : targets) {
                    if (srcDouble) {
                        useHelper(Helper.DIV_DOUBLE);
                        assignFromDouble(target, "_cblDivDouble(" + toDoubleItem(target) + ", " + divExpr + ")", indent);
                    } else if (target.isFloatingPoint()) {
                        useHelper(Helper.DIV_DOUBLE);
                        assignFromDouble(
                                target,
                                "_cblDivDouble(" + toDoubleItem(target) + ", " + divExpr + ".doubleValue())",
                                indent);
                    } else {
                        // Target-scale DOWN division stays exact past 34 digits (e.g. PIC 9(40), PIC V9(34)).
                        useImport(IMPORT_ROUNDING_MODE);
                        assignFromBigDecimal(
                                target,
                                toBigDecimalItem(target) + ".divide(" + divExpr + ", "
                                        + target.fractionalDigits() + ", RoundingMode.DOWN)",
                                indent);
                    }
                }
                return;
            }

            if (stmt.secondOperands().size() != 1) {
                throw new IllegalArgumentException("DIVIDE ... GIVING requires exactly one second operand");
            }
            Operand dividend = stmt.form() == DivideForm.INTO ? stmt.secondOperands().get(0) : stmt.first();
            Operand divisor = stmt.form() == DivideForm.INTO ? stmt.first() : stmt.secondOperands().get(0);
            boolean useDouble = isFloatingPoint(dividend) || isFloatingPoint(divisor);

            if (stmt.remainderTarget() != null) {
                if (stmt.givingTargets().size() != 1) {
                    throw new IllegalArgumentException("DIVIDE ... REMAINDER requires exactly one GIVING target");
                }
                ResolvedDataItem qTarget = resolveNumeric(stmt.givingTargets().get(0));
                ResolvedDataItem rTarget = resolveNumeric(stmt.remainderTarget());
                emitDivideRemainder(dividend, divisor, qTarget, rTarget, useDouble, indent);
                return;
            }

            List<ResolvedDataItem> targets = resolveNumericTargets(stmt.givingTargets());
            if (useDouble) {
                useHelper(Helper.DIV_DOUBLE);
                assignDoubleToTargets(
                        "_cblDivDouble(" + toDoubleExpr(dividend) + ", " + toDoubleExpr(divisor) + ")",
                        targets,
                        indent);
                return;
            }

            boolean hasFixed = false;
            boolean hasFloat = false;
            int maxFixedScale = 0;
            for (ResolvedDataItem t : targets) {
                if (t.isFloatingPoint()) {
                    hasFloat = true;
                } else {
                    hasFixed = true;
                    maxFixedScale = Math.max(maxFixedScale, t.fractionalDigits());
                }
            }
            if (!hasFloat) {
                useImport(IMPORT_ROUNDING_MODE);
                String qExpr = toBigDecimalExpr(dividend) + ".divide("
                        + toBigDecimalExpr(divisor) + ", " + maxFixedScale + ", RoundingMode.DOWN)";
                assignBigDecimalToTargets(qExpr, targets, indent);
            } else if (!hasFixed) {
                useImport(IMPORT_MATH_CONTEXT);
                String qExpr = toBigDecimalExpr(dividend) + ".divide("
                        + toBigDecimalExpr(divisor) + ", MathContext.DECIMAL128)";
                assignBigDecimalToTargets(qExpr, targets, indent);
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
                line(indent, "BigDecimal " + fixedQ + " = " + divdVar + ".divide("
                        + divrVar + ", " + maxFixedScale + ", RoundingMode.DOWN);");
                line(indent, "BigDecimal " + floatQ + " = " + divdVar + ".divide("
                        + divrVar + ", MathContext.DECIMAL128);");
                for (ResolvedDataItem t : targets) {
                    assignFromBigDecimal(t, t.isFloatingPoint() ? floatQ : fixedQ, indent);
                }
            }
        }

        private void emitDivideRemainder(
                Operand dividend,
                Operand divisor,
                ResolvedDataItem qTarget,
                ResolvedDataItem rTarget,
                boolean useDouble,
                int indent) {
            // Compute both fitted quotient and remainder into locals before mutating either target:
            // (1) REMAINDER uses the signed scale-truncated intermediate quotient before unsigned
            // sign-stripping or integer left-truncation; (2) overflow stays atomic if conversion throws;
            // (3) writing qTarget then rTarget preserves GIVING A REMAINDER A aliasing semantics.
            String qValVar;
            String rValVar;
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
                    String qIntVar = nextTemp();
                    line(indent, "BigDecimal " + qIntVar + " = _cblDoubleToDec(_cblDivDouble("
                            + divdVar + ", " + divrVar + ")).setScale("
                            + qTarget.fractionalDigits() + ", RoundingMode.DOWN);");
                    qValVar = nextTemp();
                    line(indent, javaTypeName(qTarget.javaType()) + " " + qValVar + " = "
                            + fitFromBigDecimal(qTarget, qIntVar) + ";");
                    rValVar = nextTemp();
                    if (!rTarget.isFloatingPoint()) {
                        String remBd = "_cblDoubleToDec(" + divdVar + ").subtract("
                                + qIntVar + ".multiply(_cblDoubleToDec(" + divrVar + ")))";
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromBigDecimal(rTarget, remBd) + ";");
                    } else {
                        String remDbl = "(" + divdVar + " - (" + qIntVar + ".doubleValue() * " + divrVar + "))";
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromDouble(rTarget, remDbl) + ";");
                    }
                } else {
                    qValVar = nextTemp();
                    line(indent, javaTypeName(qTarget.javaType()) + " " + qValVar + " = "
                            + fitFromDouble(qTarget, "_cblDivDouble(" + divdVar + ", " + divrVar + ")") + ";");
                    rValVar = nextTemp();
                    if (!rTarget.isFloatingPoint()) {
                        useHelper(Helper.DOUBLE_TO_DEC);
                        String qAsBd;
                        if (qTarget.javaType() == JavaTypeKind.FLOAT) {
                            useHelper(Helper.FLOAT_TO_DEC);
                            qAsBd = "_cblFloatToDec(" + qValVar + ")";
                        } else {
                            qAsBd = "_cblDoubleToDec(" + qValVar + ")";
                        }
                        String remBd = "_cblDoubleToDec(" + divdVar + ").subtract("
                                + qAsBd + ".multiply(_cblDoubleToDec(" + divrVar + ")))";
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromBigDecimal(rTarget, remBd) + ";");
                    } else {
                        String qAsDouble = qTarget.javaType() == JavaTypeKind.FLOAT
                                ? "((double) " + qValVar + ")"
                                : qValVar;
                        String remDbl = "(" + divdVar + " - (" + qAsDouble + " * " + divrVar + "))";
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromDouble(rTarget, remDbl) + ";");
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
                    String qIntVar = nextTemp();
                    line(indent, "BigDecimal " + qIntVar + " = " + divdVar + ".divide("
                            + divrVar + ", " + qTarget.fractionalDigits() + ", RoundingMode.DOWN);");
                    qValVar = nextTemp();
                    line(indent, javaTypeName(qTarget.javaType()) + " " + qValVar + " = "
                            + fitFromBigDecimal(qTarget, qIntVar) + ";");
                    rValVar = nextTemp();
                    String remBd = divdVar + ".subtract(" + qIntVar + ".multiply(" + divrVar + "))";
                    line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                            + fitFromBigDecimal(rTarget, remBd) + ";");
                } else {
                    useImport(IMPORT_MATH_CONTEXT);
                    qValVar = nextTemp();
                    line(indent, javaTypeName(qTarget.javaType()) + " " + qValVar + " = "
                            + fitFromBigDecimal(qTarget, divdVar + ".divide(" + divrVar + ", MathContext.DECIMAL128)")
                            + ";");
                    rValVar = nextTemp();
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
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromBigDecimal(rTarget, remBd) + ";");
                    } else {
                        String qAsDouble = qTarget.javaType() == JavaTypeKind.FLOAT
                                ? "((double) " + qValVar + ")"
                                : qValVar;
                        String remDbl = "(" + divdVar + ".doubleValue() - ("
                                + qAsDouble + " * " + divrVar + ".doubleValue()))";
                        line(indent, javaTypeName(rTarget.javaType()) + " " + rValVar + " = "
                                + fitFromDouble(rTarget, remDbl) + ";");
                    }
                }
            }
            line(indent, qTarget.javaFieldName() + " = " + qValVar + ";");
            line(indent, rTarget.javaFieldName() + " = " + rValVar + ";");
        }

        private void emitCompute(ComputeStmt stmt, int indent) {
            if (stmt.targets().isEmpty()) {
                throw new IllegalArgumentException("COMPUTE requires at least one target");
            }
            List<ResolvedDataItem> targets = resolveNumericTargets(stmt.targets());
            boolean useDouble = exprContainsFloatingPoint(stmt.expression());
            if (useDouble) {
                assignDoubleToTargets(emitDoubleExpr(stmt.expression()), targets, indent);
            } else {
                assignBigDecimalToTargets(emitBigDecimalExpr(stmt.expression()), targets, indent);
            }
        }

        private void assignBigDecimalToTargets(String bdExpr, List<ResolvedDataItem> targets, int indent) {
            String expr = bdExpr;
            if (targets.size() > 1) {
                useImport(IMPORT_BIG_DECIMAL);
                String tmp = nextTemp();
                line(indent, "BigDecimal " + tmp + " = " + bdExpr + ";");
                expr = tmp;
            }
            for (ResolvedDataItem target : targets) {
                assignFromBigDecimal(target, expr, indent);
            }
        }

        private void assignDoubleToTargets(String dblExpr, List<ResolvedDataItem> targets, int indent) {
            String expr = dblExpr;
            if (targets.size() > 1) {
                String tmp = nextTemp();
                line(indent, "double " + tmp + " = " + dblExpr + ";");
                expr = tmp;
            }
            for (ResolvedDataItem target : targets) {
                assignFromDouble(target, expr, indent);
            }
        }

        private String fitFromBigDecimal(ResolvedDataItem target, String bdExpr) {
            return switch (target.javaType()) {
                case LONG -> {
                    useHelper(Helper.DEC_TO_LONG);
                    long mod = CodegenHelpers.pow10Long(target.integerDigits());
                    yield "_cblDecToLong(" + bdExpr + ", " + mod + "L, " + target.signed() + ")";
                }
                case BIG_DECIMAL -> {
                    useHelper(Helper.FIX_DEC);
                    yield "_cblFixDec(" + bdExpr + ", "
                            + target.integerDigits() + ", " + target.fractionalDigits()
                            + ", " + target.signed() + ")";
                }
                case FLOAT -> "(" + bdExpr + ").floatValue() + 0.0f";
                case DOUBLE -> "(" + bdExpr + ").doubleValue() + 0.0d";
                case STRING -> throw new IllegalArgumentException(
                        "Cannot assign numeric result to STRING target: " + target.cobolName());
            };
        }

        private String fitFromDouble(ResolvedDataItem target, String dblExpr) {
            return switch (target.javaType()) {
                case LONG -> {
                    useHelper(Helper.DEC_TO_LONG);
                    useHelper(Helper.DOUBLE_TO_DEC);
                    long mod = CodegenHelpers.pow10Long(target.integerDigits());
                    yield "_cblDecToLong(_cblDoubleToDec("
                            + dblExpr + "), " + mod + "L, " + target.signed() + ")";
                }
                case BIG_DECIMAL -> {
                    useHelper(Helper.FIX_DEC);
                    useHelper(Helper.DOUBLE_TO_DEC);
                    yield "_cblFixDec(_cblDoubleToDec(" + dblExpr + "), "
                            + target.integerDigits() + ", " + target.fractionalDigits()
                            + ", " + target.signed() + ")";
                }
                case FLOAT -> "(float) (" + dblExpr + ") + 0.0f";
                case DOUBLE -> "(" + dblExpr + ") + 0.0d";
                case STRING -> throw new IllegalArgumentException(
                        "Cannot assign numeric result to STRING target: " + target.cobolName());
            };
        }

        private void assignFromBigDecimal(ResolvedDataItem target, String bdExpr, int indent) {
            line(indent, target.javaFieldName() + " = " + fitFromBigDecimal(target, bdExpr) + ";");
        }

        private void assignFromDouble(ResolvedDataItem target, String dblExpr, int indent) {
            line(indent, target.javaFieldName() + " = " + fitFromDouble(target, dblExpr) + ";");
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
            return op instanceof IdentifierRef ref && resolve(ref).isFloatingPoint();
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

        private String toBigDecimalItem(ResolvedDataItem item) {
            useImport(IMPORT_BIG_DECIMAL);
            return switch (item.javaType()) {
                case LONG -> "BigDecimal.valueOf(" + item.javaFieldName() + ")";
                case BIG_DECIMAL -> item.javaFieldName();
                default -> throw new IllegalArgumentException(
                        "Expected fixed-point numeric item: " + item.cobolName());
            };
        }

        private String toBigDecimalExpr(Operand op) {
            useImport(IMPORT_BIG_DECIMAL);
            return switch (op) {
                case IdentifierRef ref -> toBigDecimalItem(resolve(ref));
                case NumericLiteral num -> num.value().signum() == 0
                        ? "BigDecimal.ZERO"
                        : "new BigDecimal(" + CodegenHelpers.escapeJavaString(num.value().toPlainString()) + ")";
                case FigurativeLiteral fig -> {
                    if (fig.kind() == FigurativeKind.ZERO) {
                        yield "BigDecimal.ZERO";
                    }
                    throw new IllegalArgumentException("SPACE cannot be used in numeric expression");
                }
                case StringLiteral ignored ->
                        throw new IllegalArgumentException("String literal cannot be used in numeric expression");
            };
        }

        private String toDoubleItem(ResolvedDataItem item) {
            return switch (item.javaType()) {
                case LONG, FLOAT -> "((double) " + item.javaFieldName() + ")";
                case BIG_DECIMAL -> item.javaFieldName() + ".doubleValue()";
                case DOUBLE -> item.javaFieldName();
                case STRING -> throw new IllegalArgumentException(
                        "Expected numeric item for double expression: " + item.cobolName());
            };
        }

        private String toDoubleExpr(Operand op) {
            return switch (op) {
                case IdentifierRef ref -> toDoubleItem(resolve(ref));
                case NumericLiteral num -> CodegenHelpers.safeDoubleLiteralExpr(num.value());
                case FigurativeLiteral fig -> {
                    if (fig.kind() == FigurativeKind.ZERO) {
                        yield "0.0d";
                    }
                    throw new IllegalArgumentException("SPACE cannot be used in numeric expression");
                }
                case StringLiteral ignored ->
                        throw new IllegalArgumentException("String literal cannot be used in numeric expression");
            };
        }

        private String emitBigDecimalExpr(Expr expr) {
            return switch (expr) {
                case OperandExpr opExpr -> toBigDecimalExpr(opExpr.operand());
                case UnaryExpr unary -> switch (unary.op()) {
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
                case UnaryExpr unary -> switch (unary.op()) {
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
            };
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
                        result = "(" + emitBigDecimalExpr(left) + ".compareTo("
                                + emitBigDecimalExpr(right) + ") " + opSym + " 0)";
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
                case OperandExpr opExpr -> switch (opExpr.operand()) {
                    case NumericLiteral ignored -> true;
                    case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO;
                    case IdentifierRef ref -> resolve(ref).isNumeric();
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
                    ResolvedDataItem item = resolve(ref);
                    yield item.javaType() == JavaTypeKind.LONG ? item.javaFieldName() : null;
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
                        throw new IllegalArgumentException("Expected string item in alpha comparison: " + ref.name());
                    }
                    yield item.javaFieldName();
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
                        throw new IllegalArgumentException("Numeric literal cannot be compared alphanumerically");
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
