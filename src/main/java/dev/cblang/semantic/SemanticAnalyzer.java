package dev.cblang.semantic;

import dev.cblang.ast.AddStmt;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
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
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Program;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SemanticAnalyzer {
    private static final int MAX_NUMERIC_PIC_DIGITS = 1_000;
    private static final int MAX_ALPHA_PIC_LENGTH = 1_000_000;

    private enum ExprKind {
        NUMERIC,
        ALPHANUMERIC,
        ALPHABETIC,
        STRING_LITERAL,
        ZERO_FIGURATIVE,
        SPACE_FIGURATIVE,
        UNKNOWN
    }

    private final SymbolTable symbols;
    private final Set<String> invalidSymbols;
    private final DiagnosticBag diagnostics;

    private SemanticAnalyzer(SymbolTable symbols, Set<String> invalidSymbols, DiagnosticBag diagnostics) {
        this.symbols = symbols;
        this.invalidSymbols = invalidSymbols;
        this.diagnostics = diagnostics;
    }

    public static AnalyzedProgram analyze(Program program, DiagnosticBag diagnostics) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(diagnostics, "diagnostics");

        String javaClassName;
        if (program.programId().isBlank()) {
            diagnostics.error(program.programIdSpan(), "PROGRAM-ID must not be blank");
            javaClassName = "CobolProgram";
        } else {
            javaClassName = NamingUtil.toPascalCaseClassName(program.programId());
        }

        Set<String> seenNames = new HashSet<>();
        Set<String> invalidSymbols = new HashSet<>();
        Set<String> usedJavaFieldNames = new HashSet<>();
        List<ResolvedDataItem> resolvedItems = new ArrayList<>();

        for (DataItem item : program.workingStorage()) {
            String key = NamingUtil.canonicalCobolKey(item.name());
            if (item.level() != 1 && item.level() != 77) {
                diagnostics.error(
                        item.span(),
                        "Unsupported level number " + item.level() + " for data item '" + item.name()
                                + "': Phase 1 supports only levels 01 and 77");
                invalidSymbols.add(key);
                continue;
            }
            if (!seenNames.add(key)) {
                diagnostics.error(item.span(), "Duplicate data item '" + item.name() + "'");
                continue;
            }

            Usage usage = item.usage();
            PicClause pic = item.pic();
            if (usage == Usage.COMP_1 || usage == Usage.COMP_2) {
                if (pic != null) {
                    diagnostics.error(
                            pic.span(),
                            "Data item '" + item.name() + "' with USAGE " + formatUsage(usage)
                                    + " must not have a PIC clause");
                    invalidSymbols.add(key);
                    continue;
                }
            } else {
                if (pic == null) {
                    diagnostics.error(
                            item.span(),
                            "Data item '" + item.name() + "' with USAGE " + formatUsage(usage)
                                    + " requires a PIC clause");
                    invalidSymbols.add(key);
                    continue;
                }
                if (usage != Usage.DISPLAY && pic.category() != DataCategory.NUMERIC) {
                    diagnostics.error(
                            pic.span(),
                            "Data item '" + item.name() + "' with USAGE " + formatUsage(usage)
                                    + " requires a numeric PIC clause, found PIC " + pic.raw());
                    invalidSymbols.add(key);
                    continue;
                }
                if (pic.category() == DataCategory.NUMERIC && pic.totalDigits() > MAX_NUMERIC_PIC_DIGITS) {
                    diagnostics.error(
                            pic.span(),
                            "Numeric PIC '" + pic.raw() + "' exceeds maximum supported digits ("
                                    + MAX_NUMERIC_PIC_DIGITS + ")");
                    invalidSymbols.add(key);
                    continue;
                }
                if (pic.category() != DataCategory.NUMERIC && pic.length() > MAX_ALPHA_PIC_LENGTH) {
                    diagnostics.error(
                            pic.span(),
                            "Alphanumeric/alphabetic PIC '" + pic.raw() + "' exceeds maximum supported length ("
                                    + MAX_ALPHA_PIC_LENGTH + ")");
                    invalidSymbols.add(key);
                    continue;
                }
            }

            JavaTypeKind javaType = resolveJavaType(usage, pic);
            String javaFieldName = NamingUtil.resolveUniqueFieldName(item.name(), usedJavaFieldNames);
            usedJavaFieldNames.add(javaFieldName);
            ResolvedDataItem resolved = buildResolvedDataItem(item, javaType, javaFieldName);

            if (item.initialValue() != null) {
                validateInitialValue(resolved, item.initialValue(), diagnostics);
            }
            // Register even when VALUE failed so PROCEDURE DIVISION statements still type-check cleanly.
            resolvedItems.add(resolved);
        }

        SymbolTable symbols = resolvedItems.isEmpty() ? SymbolTable.empty() : new SymbolTable(resolvedItems);
        SemanticAnalyzer analyzer = new SemanticAnalyzer(symbols, invalidSymbols, diagnostics);
        analyzer.analyzeStatements(program.statements());
        return new AnalyzedProgram(program, javaClassName, symbols);
    }

    private static JavaTypeKind resolveJavaType(Usage usage, PicClause pic) {
        return switch (usage) {
            case COMP_1 -> JavaTypeKind.FLOAT;
            case COMP_2 -> JavaTypeKind.DOUBLE;
            case COMP_3, PACKED_DECIMAL -> JavaTypeKind.BIG_DECIMAL;
            case DISPLAY, COMP, COMP_4, BINARY -> {
                if (pic.category() != DataCategory.NUMERIC) {
                    yield JavaTypeKind.STRING;
                }
                if (pic.fractionalDigits() > 0 || pic.totalDigits() > 18) {
                    yield JavaTypeKind.BIG_DECIMAL;
                }
                yield JavaTypeKind.LONG;
            }
        };
    }

    private static ResolvedDataItem buildResolvedDataItem(
            DataItem item, JavaTypeKind javaType, String javaFieldName) {
        PicClause pic = item.pic();
        return switch (javaType) {
            case STRING -> new ResolvedDataItem(item, javaType, javaFieldName, 0, 0, false, pic.length());
            case LONG, BIG_DECIMAL -> new ResolvedDataItem(
                    item,
                    javaType,
                    javaFieldName,
                    pic.integerDigits(),
                    pic.fractionalDigits(),
                    pic.signed(),
                    pic.totalDigits());
            case FLOAT, DOUBLE -> new ResolvedDataItem(item, javaType, javaFieldName, 0, 0, true, 0);
        };
    }

    private static void validateInitialValue(
            ResolvedDataItem resolved, Literal initialValue, DiagnosticBag diagnostics) {
        if (resolved.isNumeric()) {
            switch (initialValue) {
                case NumericLiteral num -> {
                    if (!resolved.signed() && num.isNegative()) {
                        diagnostics.error(
                                num.span(),
                                "Unsigned numeric data item '" + resolved.cobolName()
                                        + "' cannot have negative VALUE " + num.raw());
                    }
                }
                case FigurativeLiteral fig -> {
                    if (fig.kind() != FigurativeKind.ZERO) {
                        diagnostics.error(
                                fig.span(),
                                "Figurative constant SPACE cannot initialize numeric data item '"
                                        + resolved.cobolName() + "'");
                    }
                }
                case StringLiteral str -> diagnostics.error(
                        str.span(),
                        "String literal cannot initialize numeric data item '" + resolved.cobolName() + "'");
            }
        } else if (resolved.isAlphanumeric()) {
            switch (initialValue) {
                case StringLiteral str -> {}
                case FigurativeLiteral fig -> {}
                case NumericLiteral num -> diagnostics.error(
                        num.span(),
                        "Numeric literal cannot initialize alphanumeric data item '"
                                + resolved.cobolName() + "'");
            }
        } else {
            switch (initialValue) {
                case StringLiteral str -> {
                    if (!isAlphabeticString(str.value())) {
                        diagnostics.error(
                                str.span(),
                                "Alphabetic data item '" + resolved.cobolName()
                                        + "' VALUE must contain only ASCII letters and spaces");
                    }
                }
                case FigurativeLiteral fig -> {
                    if (fig.kind() != FigurativeKind.SPACE) {
                        diagnostics.error(
                                fig.span(),
                                "Figurative constant ZERO cannot initialize alphabetic data item '"
                                        + resolved.cobolName() + "'");
                    }
                }
                case NumericLiteral num -> diagnostics.error(
                        num.span(),
                        "Numeric literal cannot initialize alphabetic data item '"
                                + resolved.cobolName() + "'");
            }
        }
    }

    private void analyzeStatements(List<Statement> statements) {
        for (Statement stmt : statements) {
            analyzeStatement(stmt);
        }
    }

    private void analyzeStatement(Statement stmt) {
        switch (stmt) {
            case DisplayStmt displayStmt -> analyzeDisplay(displayStmt);
            case MoveStmt moveStmt -> analyzeMove(moveStmt);
            case AddStmt addStmt -> analyzeAdd(addStmt);
            case SubtractStmt subtractStmt -> analyzeSubtract(subtractStmt);
            case MultiplyStmt multiplyStmt -> analyzeMultiply(multiplyStmt);
            case DivideStmt divideStmt -> analyzeDivide(divideStmt);
            case ComputeStmt computeStmt -> analyzeCompute(computeStmt);
            case IfStmt ifStmt -> analyzeIf(ifStmt);
            case StopRunStmt stopRunStmt -> {}
        }
    }

    private void analyzeDisplay(DisplayStmt stmt) {
        if (stmt.operands().isEmpty()) {
            diagnostics.error(stmt.span(), "DISPLAY requires at least one operand");
        }
        for (Operand op : stmt.operands()) {
            if (op instanceof IdentifierRef ref) {
                resolveIdentifier(ref);
            }
        }
    }

    private void analyzeMove(MoveStmt stmt) {
        if (stmt.targets().isEmpty()) {
            diagnostics.error(stmt.span(), "MOVE requires at least one target");
        }
        ResolvedDataItem sourceItem = null;
        boolean sourceUnknown = false;
        if (stmt.source() instanceof IdentifierRef srcRef) {
            sourceItem = resolveIdentifier(srcRef);
            sourceUnknown = (sourceItem == null);
        }
        for (IdentifierRef targetRef : stmt.targets()) {
            ResolvedDataItem targetItem = resolveIdentifier(targetRef);
            if (targetItem == null || sourceUnknown) {
                continue;
            }
            validateMoveCompatibility(stmt.source(), sourceItem, targetItem, targetRef.span());
        }
    }

    private void validateMoveCompatibility(
            Operand source, ResolvedDataItem sourceItem, ResolvedDataItem target, SourceSpan targetSpan) {
        if (target.isNumeric()) {
            switch (source) {
                case IdentifierRef ref -> {
                    if (!sourceItem.isNumeric()) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE non-numeric data item '" + sourceItem.cobolName()
                                        + "' to numeric target '" + target.cobolName() + "'");
                    }
                }
                case NumericLiteral num -> {}
                case FigurativeLiteral fig -> {
                    if (fig.kind() != FigurativeKind.ZERO) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE SPACE to numeric target '" + target.cobolName() + "'");
                    }
                }
                case StringLiteral str -> diagnostics.error(
                        targetSpan,
                        "Cannot MOVE string literal to numeric target '" + target.cobolName() + "'");
            }
        } else if (target.isAlphanumeric()) {
            switch (source) {
                case IdentifierRef ref -> {
                    if (sourceItem.isNumeric() && !isIntegerNumeric(sourceItem)) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE non-integer numeric data item '" + sourceItem.cobolName()
                                        + "' to alphanumeric target '" + target.cobolName() + "'");
                    }
                }
                case NumericLiteral num -> {
                    // Check raw text rather than BigDecimal.scale() so 42.0 is rejected as non-integer.
                    if (num.raw().indexOf('.') >= 0) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE fractional numeric literal " + num.raw()
                                        + " to alphanumeric target '" + target.cobolName() + "'");
                    }
                }
                case FigurativeLiteral fig -> {}
                case StringLiteral str -> {}
            }
        } else {
            switch (source) {
                case IdentifierRef ref -> {
                    if (sourceItem.isNumeric()) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE numeric data item '" + sourceItem.cobolName()
                                        + "' to alphabetic target '" + target.cobolName() + "'");
                    }
                }
                case NumericLiteral num -> diagnostics.error(
                        targetSpan,
                        "Cannot MOVE numeric literal " + num.raw()
                                + " to alphabetic target '" + target.cobolName() + "'");
                case FigurativeLiteral fig -> {
                    if (fig.kind() != FigurativeKind.SPACE) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE ZERO to alphabetic target '" + target.cobolName() + "'");
                    }
                }
                case StringLiteral str -> {
                    if (!isAlphabeticString(str.value())) {
                        diagnostics.error(
                                targetSpan,
                                "Cannot MOVE non-alphabetic string literal to alphabetic target '"
                                        + target.cobolName() + "'");
                    }
                }
            }
        }
    }

    private void analyzeAdd(AddStmt stmt) {
        if (stmt.addends().isEmpty()) {
            diagnostics.error(stmt.span(), "ADD requires at least one addend");
        }
        if (stmt.givingTargets().isEmpty()) {
            if (stmt.toOperands().isEmpty()) {
                diagnostics.error(stmt.span(), "ADD without GIVING requires at least one TO target");
            }
            for (Operand addend : stmt.addends()) {
                validateNumericOperand(addend, "ADD");
            }
            for (Operand toOperand : stmt.toOperands()) {
                validateNumericTargetOperand(toOperand, "ADD");
            }
        } else {
            if (stmt.toOperands().isEmpty() && !stmt.addends().isEmpty() && stmt.addends().size() < 2) {
                diagnostics.error(stmt.span(), "ADD ... GIVING without TO requires at least two addends");
            }
            if (stmt.toOperands().size() > 1) {
                diagnostics.error(
                        stmt.toOperands().get(1).span(),
                        "ADD ... TO ... GIVING allows at most one TO operand");
            }
            for (Operand addend : stmt.addends()) {
                validateNumericOperand(addend, "ADD");
            }
            for (Operand toOperand : stmt.toOperands()) {
                validateNumericOperand(toOperand, "ADD");
            }
            for (IdentifierRef target : stmt.givingTargets()) {
                validateNumericTarget(target, "ADD");
            }
        }
    }

    private void analyzeSubtract(SubtractStmt stmt) {
        if (stmt.subtrahends().isEmpty()) {
            diagnostics.error(stmt.span(), "SUBTRACT requires at least one subtrahend");
        }
        if (stmt.fromOperands().isEmpty()) {
            diagnostics.error(stmt.span(), "SUBTRACT requires at least one FROM operand");
        }
        for (Operand subtrahend : stmt.subtrahends()) {
            validateNumericOperand(subtrahend, "SUBTRACT");
        }
        if (stmt.givingTargets().isEmpty()) {
            for (Operand fromOperand : stmt.fromOperands()) {
                validateNumericTargetOperand(fromOperand, "SUBTRACT");
            }
        } else {
            if (stmt.fromOperands().size() > 1) {
                diagnostics.error(
                        stmt.fromOperands().get(1).span(),
                        "SUBTRACT ... FROM ... GIVING allows only one FROM operand");
            }
            for (Operand fromOperand : stmt.fromOperands()) {
                validateNumericOperand(fromOperand, "SUBTRACT");
            }
            for (IdentifierRef target : stmt.givingTargets()) {
                validateNumericTarget(target, "SUBTRACT");
            }
        }
    }

    private void analyzeMultiply(MultiplyStmt stmt) {
        if (stmt.byOperands().isEmpty()) {
            diagnostics.error(stmt.span(), "MULTIPLY requires at least one BY operand");
        }
        validateNumericOperand(stmt.factor(), "MULTIPLY");
        if (stmt.givingTargets().isEmpty()) {
            for (Operand byOperand : stmt.byOperands()) {
                validateNumericTargetOperand(byOperand, "MULTIPLY");
            }
        } else {
            if (stmt.byOperands().size() > 1) {
                diagnostics.error(
                        stmt.byOperands().get(1).span(),
                        "MULTIPLY ... BY ... GIVING allows only one BY operand");
            }
            for (Operand byOperand : stmt.byOperands()) {
                validateNumericOperand(byOperand, "MULTIPLY");
            }
            for (IdentifierRef target : stmt.givingTargets()) {
                validateNumericTarget(target, "MULTIPLY");
            }
        }
    }

    private void analyzeDivide(DivideStmt stmt) {
        if (stmt.secondOperands().isEmpty()) {
            diagnostics.error(stmt.span(), "DIVIDE requires at least one " + stmt.form().name() + " operand");
        }
        validateNumericOperand(stmt.first(), "DIVIDE");
        if (stmt.givingTargets().isEmpty()) {
            if (stmt.form() == DivideForm.BY) {
                diagnostics.error(stmt.span(), "DIVIDE ... BY requires a GIVING clause");
                // Validate secondOperands as read operands so a literal divisor doesn't emit a bogus mutability error.
                for (Operand second : stmt.secondOperands()) {
                    validateNumericOperand(second, "DIVIDE");
                }
            } else {
                for (Operand second : stmt.secondOperands()) {
                    validateNumericTargetOperand(second, "DIVIDE");
                }
            }
            if (stmt.remainderTarget() != null) {
                diagnostics.error(
                        stmt.remainderTarget().span(),
                        "DIVIDE ... REMAINDER requires a GIVING clause");
                validateNumericTarget(stmt.remainderTarget(), "DIVIDE");
            }
        } else {
            if (stmt.secondOperands().size() > 1) {
                diagnostics.error(
                        stmt.secondOperands().get(1).span(),
                        "DIVIDE ... GIVING allows only one " + stmt.form().name() + " operand");
            }
            for (Operand second : stmt.secondOperands()) {
                validateNumericOperand(second, "DIVIDE");
            }
            for (IdentifierRef target : stmt.givingTargets()) {
                validateNumericTarget(target, "DIVIDE");
            }
            if (stmt.remainderTarget() != null) {
                if (stmt.givingTargets().size() > 1) {
                    diagnostics.error(
                            stmt.remainderTarget().span(),
                            "DIVIDE ... REMAINDER is only valid with a single GIVING target");
                }
                validateNumericTarget(stmt.remainderTarget(), "DIVIDE");
            }
        }
    }

    private void analyzeCompute(ComputeStmt stmt) {
        if (stmt.targets().isEmpty()) {
            diagnostics.error(stmt.span(), "COMPUTE requires at least one target");
        }
        for (IdentifierRef target : stmt.targets()) {
            validateNumericTarget(target, "COMPUTE");
        }
        ExprKind exprKind = analyzeExpr(stmt.expression());
        if (exprKind != ExprKind.UNKNOWN && !isNumericOrZero(exprKind)) {
            diagnostics.error(stmt.expression().span(), "COMPUTE expression must be numeric");
        }
    }

    private void analyzeIf(IfStmt stmt) {
        analyzeCondition(stmt.condition());
        analyzeStatements(stmt.thenBranch());
        analyzeStatements(stmt.elseBranch());
    }

    private void analyzeCondition(Condition condition) {
        switch (condition) {
            case NotCondition notCond -> analyzeCondition(notCond.inner());
            case LogicalCondition logicalCond -> {
                analyzeCondition(logicalCond.left());
                analyzeCondition(logicalCond.right());
            }
            case ComparisonCondition cmp -> {
                ExprKind leftKind = analyzeExpr(cmp.left());
                ExprKind rightKind = analyzeExpr(cmp.right());
                if (!areComparable(leftKind, rightKind)) {
                    diagnostics.error(
                            cmp.span(),
                            "Incompatible types in comparison: cannot compare "
                                    + describeExprKind(leftKind) + " with " + describeExprKind(rightKind));
                }
            }
        }
    }

    private ExprKind analyzeExpr(Expr expr) {
        return switch (expr) {
            case OperandExpr operandExpr -> analyzeOperand(operandExpr.operand());
            case UnaryExpr unaryExpr -> {
                ExprKind inner = analyzeExpr(unaryExpr.operand());
                if (inner == ExprKind.UNKNOWN) {
                    yield ExprKind.UNKNOWN;
                }
                if (!isNumericOrZero(inner)) {
                    diagnostics.error(unaryExpr.operand().span(), "Unary operator requires a numeric operand");
                    yield ExprKind.UNKNOWN;
                }
                // Unary +/- always produces a numeric expression (not a bare ZERO figurative constant).
                yield ExprKind.NUMERIC;
            }
            case BinaryExpr binaryExpr -> {
                ExprKind leftKind = analyzeExpr(binaryExpr.left());
                ExprKind rightKind = analyzeExpr(binaryExpr.right());
                boolean ok = true;
                if (leftKind == ExprKind.UNKNOWN) {
                    ok = false;
                } else if (!isNumericOrZero(leftKind)) {
                    diagnostics.error(
                            binaryExpr.left().span(),
                            "Arithmetic operator requires a numeric left operand");
                    ok = false;
                }
                if (rightKind == ExprKind.UNKNOWN) {
                    ok = false;
                } else if (!isNumericOrZero(rightKind)) {
                    diagnostics.error(
                            binaryExpr.right().span(),
                            "Arithmetic operator requires a numeric right operand");
                    ok = false;
                }
                yield ok ? ExprKind.NUMERIC : ExprKind.UNKNOWN;
            }
        };
    }

    private ExprKind analyzeOperand(Operand operand) {
        return switch (operand) {
            case IdentifierRef ref -> {
                ResolvedDataItem item = resolveIdentifier(ref);
                if (item == null) {
                    yield ExprKind.UNKNOWN;
                }
                if (item.isAlphabetic()) {
                    yield ExprKind.ALPHABETIC;
                }
                if (item.isAlphanumeric()) {
                    yield ExprKind.ALPHANUMERIC;
                }
                yield ExprKind.NUMERIC;
            }
            case NumericLiteral num -> ExprKind.NUMERIC;
            case StringLiteral str -> ExprKind.STRING_LITERAL;
            case FigurativeLiteral fig -> fig.kind() == FigurativeKind.ZERO
                    ? ExprKind.ZERO_FIGURATIVE
                    : ExprKind.SPACE_FIGURATIVE;
        };
    }

    private void validateNumericOperand(Operand operand, String statementName) {
        switch (operand) {
            case IdentifierRef ref -> {
                ResolvedDataItem item = resolveIdentifier(ref);
                if (item != null && !item.isNumeric()) {
                    diagnostics.error(ref.span(), statementName + " operand '" + ref.name() + "' must be numeric");
                }
            }
            case NumericLiteral num -> {}
            case FigurativeLiteral fig -> {
                if (fig.kind() != FigurativeKind.ZERO) {
                    diagnostics.error(fig.span(), statementName + " operand cannot be SPACE");
                }
            }
            case StringLiteral str -> diagnostics.error(
                    str.span(), statementName + " operand cannot be a string literal");
        }
    }

    private void validateNumericTargetOperand(Operand operand, String statementName) {
        if (operand instanceof IdentifierRef ref) {
            validateNumericTarget(ref, statementName);
        } else {
            diagnostics.error(
                    operand.span(),
                    "Target of " + statementName + " must be a numeric identifier, not a literal");
        }
    }

    private void validateNumericTarget(IdentifierRef target, String statementName) {
        ResolvedDataItem item = resolveIdentifier(target);
        if (item != null && !item.isNumeric()) {
            diagnostics.error(target.span(), statementName + " target '" + target.name() + "' must be numeric");
        }
    }

    private ResolvedDataItem resolveIdentifier(IdentifierRef ref) {
        Optional<ResolvedDataItem> found = symbols.lookup(ref.name());
        if (found.isPresent()) {
            return found.get();
        }
        // Suppress cascading "Undefined variable" when declaration already failed in WORKING-STORAGE.
        if (!invalidSymbols.contains(NamingUtil.canonicalCobolKey(ref.name()))) {
            diagnostics.error(ref.span(), "Undefined variable '" + ref.name() + "'");
        }
        return null;
    }

    private static boolean areComparable(ExprKind left, ExprKind right) {
        if (left == ExprKind.UNKNOWN || right == ExprKind.UNKNOWN) {
            return true;
        }
        if (isNumericOrZero(left) && isNumericOrZero(right)) {
            return true;
        }
        if (isNonNumeric(left) && isNonNumeric(right)) {
            return true;
        }
        return (left == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(right))
                || (right == ExprKind.ZERO_FIGURATIVE && isAlphanumericForZero(left));
    }

    private static boolean isNumericOrZero(ExprKind kind) {
        return kind == ExprKind.NUMERIC || kind == ExprKind.ZERO_FIGURATIVE;
    }

    private static boolean isNonNumeric(ExprKind kind) {
        return kind == ExprKind.ALPHANUMERIC
                || kind == ExprKind.ALPHABETIC
                || kind == ExprKind.STRING_LITERAL
                || kind == ExprKind.SPACE_FIGURATIVE;
    }

    private static boolean isAlphanumericForZero(ExprKind kind) {
        return kind == ExprKind.ALPHANUMERIC || kind == ExprKind.STRING_LITERAL;
    }

    private static boolean isIntegerNumeric(ResolvedDataItem item) {
        return (item.javaType() == JavaTypeKind.LONG || item.javaType() == JavaTypeKind.BIG_DECIMAL)
                && item.fractionalDigits() == 0;
    }

    private static boolean isAlphabeticString(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean valid = (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || ch == ' ';
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    private static String formatUsage(Usage usage) {
        return usage.name().replace('_', '-');
    }

    private static String describeExprKind(ExprKind kind) {
        return switch (kind) {
            case NUMERIC -> "numeric";
            case ALPHANUMERIC -> "alphanumeric";
            case ALPHABETIC -> "alphabetic";
            case STRING_LITERAL -> "string literal";
            case ZERO_FIGURATIVE -> "ZERO";
            case SPACE_FIGURATIVE -> "SPACE";
            case UNKNOWN -> "unknown";
        };
    }
}
