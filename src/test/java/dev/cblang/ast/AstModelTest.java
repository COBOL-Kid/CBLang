package dev.cblang.ast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.diagnostic.SourceSpan;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AstModelTest {

  private static final SourceSpan SPAN = new SourceSpan("test.cbl", 1, 8, 1, 20);

  @Test
  void picClauseHelpersAndValidation() {
    PicClause alphaNum = new PicClause("X(20)", DataCategory.ALPHANUMERIC, false, 20, 0, SPAN);
    assertEquals(20, alphaNum.totalDigits());
    assertEquals(20, alphaNum.length());

    PicClause alpha = new PicClause("A(5)", DataCategory.ALPHABETIC, false, 5, 0, SPAN);
    assertEquals(5, alpha.totalDigits());
    assertEquals(5, alpha.length());

    PicClause int18 = new PicClause("9(18)", DataCategory.NUMERIC, false, 18, 0, SPAN);
    assertEquals(18, int18.totalDigits());
    assertEquals(18, int18.length());

    PicClause signedDec = new PicClause("S9(5)V9(2)", DataCategory.NUMERIC, true, 5, 2, SPAN);
    assertEquals(7, signedDec.totalDigits());
    assertEquals(7, signedDec.length());
    assertTrue(signedDec.signed());

    PicClause fracOnly = new PicClause("V9(2)", DataCategory.NUMERIC, false, 0, 2, SPAN);
    assertEquals(2, fracOnly.totalDigits());
    assertEquals(2, fracOnly.length());

    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, -1, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, 1, -1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, 0, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, Integer.MAX_VALUE, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("X(5)", DataCategory.ALPHANUMERIC, true, 5, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("X(5)", DataCategory.ALPHANUMERIC, false, 5, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("A(5)", DataCategory.ALPHABETIC, true, 5, 0, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("A(5)", DataCategory.ALPHABETIC, false, 5, 1, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PicClause("   ", DataCategory.NUMERIC, false, 1, 0, SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new PicClause(null, DataCategory.NUMERIC, false, 1, 0, SPAN));
    assertThrows(NullPointerException.class, () -> new PicClause("9", null, false, 1, 0, SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new PicClause("9", DataCategory.NUMERIC, false, 1, 0, null));
  }

  @Test
  void numericLiteralParsingAndInvariants() {
    NumericLiteral plusDec = NumericLiteral.of("+12.34", SPAN);
    assertEquals("+12.34", plusDec.raw());
    assertEquals(new BigDecimal("12.34"), plusDec.value());
    assertEquals("12.34", plusDec.value().toPlainString());
    assertFalse(plusDec.isNegative());
    assertEquals(SPAN, plusDec.span());

    NumericLiteral negDec = NumericLiteral.of("-0.5", SPAN);
    assertEquals("-0.5", negDec.value().toPlainString());
    assertTrue(negDec.isNegative());

    NumericLiteral leadDot = NumericLiteral.of(".5", SPAN);
    assertEquals("0.5", leadDot.value().toPlainString());
    assertFalse(leadDot.isNegative());

    NumericLiteral negLeadDot = NumericLiteral.of("-.5", SPAN);
    assertEquals("-0.5", negLeadDot.value().toPlainString());
    assertTrue(negLeadDot.isNegative());

    NumericLiteral posLeadDot = NumericLiteral.of("+.5", SPAN);
    assertEquals("0.5", posLeadDot.value().toPlainString());
    assertFalse(posLeadDot.isNegative());

    NumericLiteral padded = NumericLiteral.of("0042", SPAN);
    assertEquals("0042", padded.raw());
    assertEquals("42", padded.value().toPlainString());
    assertFalse(padded.isNegative());

    NumericLiteral negZero = NumericLiteral.of("-0", SPAN);
    assertEquals("0", negZero.value().toPlainString());
    assertFalse(negZero.isNegative());

    NumericLiteral negZeroDec = NumericLiteral.of("-0.00", SPAN);
    assertEquals("0.00", negZeroDec.value().toPlainString());
    assertFalse(negZeroDec.isNegative());

    String big25 = "1234567890123456789012345";
    NumericLiteral bigLit = NumericLiteral.of(big25, SPAN);
    assertEquals(big25, bigLit.value().toPlainString());
    assertFalse(bigLit.isNegative());

    for (String invalid : List.of("", " ", "abc", "12.", ".", "-", "+", "1e5", " 42")) {
      assertThrows(IllegalArgumentException.class, () -> NumericLiteral.of(invalid, SPAN), invalid);
    }
    assertThrows(
        IllegalArgumentException.class, () -> new NumericLiteral("5", BigDecimal.TEN, SPAN));
    assertThrows(NullPointerException.class, () -> NumericLiteral.of(null, SPAN));
    assertThrows(NullPointerException.class, () -> NumericLiteral.of("42", null));
    assertThrows(NullPointerException.class, () -> new NumericLiteral("5", null, SPAN));
    assertThrows(
        NullPointerException.class, () -> new NumericLiteral("5", BigDecimal.valueOf(5), null));
  }

  @Test
  void nullabilityContracts() {
    DataItem comp1 = new DataItem(77, "WS-FLOAT", null, Usage.COMP_1, null, SPAN);
    assertNull(comp1.pic());
    assertNull(comp1.initialValue());

    PicClause pic = new PicClause("9(4)", DataCategory.NUMERIC, false, 4, 0, SPAN);
    DataItem noValue = new DataItem(1, "WS-COUNT", pic, Usage.DISPLAY, null, SPAN);
    assertEquals(pic, noValue.pic());
    assertNull(noValue.initialValue());

    IdentifierRef a = new IdentifierRef("A", SPAN);
    IdentifierRef b = new IdentifierRef("B", SPAN);
    DivideStmt noRem = new DivideStmt(a, DivideForm.INTO, List.of(b), List.of(), null, SPAN);
    assertNull(noRem.remainderTarget());

    StringLiteral emptyStr = new StringLiteral("", SPAN);
    assertEquals("", emptyStr.value());

    Program recoveryProg = new Program("", SPAN, List.of(), List.of(), SPAN);
    assertEquals("", recoveryProg.programId());

    assertThrows(
        NullPointerException.class, () -> new Program(null, SPAN, List.of(), List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new Program("P", null, List.of(), List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new Program("P", SPAN, List.of(), List.of(), null));
    assertThrows(
        NullPointerException.class, () -> new DataItem(1, null, pic, Usage.DISPLAY, null, SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new DataItem(1, "  ", pic, Usage.DISPLAY, null, SPAN));
    assertThrows(NullPointerException.class, () -> new DataItem(1, "WS-A", pic, null, null, SPAN));
    assertThrows(
        NullPointerException.class, () -> new DataItem(1, "WS-A", pic, Usage.DISPLAY, null, null));
    assertThrows(NullPointerException.class, () -> new IdentifierRef(null, SPAN));
    assertThrows(IllegalArgumentException.class, () -> new IdentifierRef(" ", SPAN));
    assertThrows(NullPointerException.class, () -> new IdentifierRef("WS-A", null));
    assertThrows(NullPointerException.class, () -> new StringLiteral(null, SPAN));
    assertThrows(NullPointerException.class, () -> new FigurativeLiteral(null, SPAN));
    assertThrows(NullPointerException.class, () -> new OperandExpr(null, SPAN));
    assertThrows(
        NullPointerException.class, () -> new UnaryExpr(null, new OperandExpr(a, SPAN), SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new BinaryExpr(new OperandExpr(a, SPAN), null, new OperandExpr(b, SPAN), SPAN));
    assertThrows(
        NullPointerException.class,
        () ->
            new ComparisonCondition(
                new OperandExpr(a, SPAN), null, false, new OperandExpr(b, SPAN), SPAN));
    assertThrows(NullPointerException.class, () -> new NotCondition(null, SPAN));
    assertThrows(
        NullPointerException.class,
        () ->
            new LogicalCondition(
                null,
                LogicalOp.AND,
                new ComparisonCondition(
                    new OperandExpr(a, SPAN),
                    ComparisonOp.EQ,
                    false,
                    new OperandExpr(b, SPAN),
                    SPAN),
                SPAN));
    assertThrows(NullPointerException.class, () -> new MoveStmt(null, List.of(a), SPAN));
    assertThrows(
        NullPointerException.class, () -> new MultiplyStmt(null, List.of(a), List.of(), SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new DivideStmt(a, null, List.of(b), List.of(), null, SPAN));
    assertThrows(NullPointerException.class, () -> new ComputeStmt(List.of(a), null, SPAN));
    assertThrows(NullPointerException.class, () -> new IfStmt(null, List.of(), List.of(), SPAN));
    assertThrows(NullPointerException.class, () -> new StopRunStmt(null));
  }

  @Test
  void defensiveImmutabilityOfListFields() {
    IdentifierRef a = new IdentifierRef("A", SPAN);
    IdentifierRef b = new IdentifierRef("B", SPAN);
    IdentifierRef c = new IdentifierRef("C", SPAN);
    StopRunStmt stop = new StopRunStmt(SPAN);
    DataItem item = new DataItem(77, "A", null, Usage.COMP_2, null, SPAN);
    Expr expr = new OperandExpr(a, SPAN);
    Condition cond = new ComparisonCondition(expr, ComparisonOp.EQ, false, expr, SPAN);

    ArrayList<DataItem> items = new ArrayList<>(List.of(item));
    ArrayList<Statement> stmts = new ArrayList<>(List.of(stop));
    Program program = new Program("TEST", SPAN, items, stmts, SPAN);
    items.clear();
    stmts.clear();
    assertEquals(1, program.workingStorage().size());
    assertEquals(1, program.statements().size());
    assertThrows(UnsupportedOperationException.class, () -> program.workingStorage().add(item));
    assertThrows(UnsupportedOperationException.class, () -> program.statements().add(stop));

    ArrayList<Operand> ops1 = new ArrayList<>(List.of(a));
    ArrayList<Operand> ops2 = new ArrayList<>(List.of(b));
    ArrayList<IdentifierRef> targets = new ArrayList<>(List.of(c));
    ArrayList<Statement> thenStmts = new ArrayList<>(List.of(stop));
    ArrayList<Statement> elseStmts = new ArrayList<>(List.of(stop));

    DisplayStmt display = new DisplayStmt(ops1, false, SPAN);
    MoveStmt move = new MoveStmt(a, targets, SPAN);
    AddStmt add = new AddStmt(ops1, ops2, targets, SPAN);
    SubtractStmt sub = new SubtractStmt(ops1, ops2, targets, SPAN);
    MultiplyStmt mul = new MultiplyStmt(a, ops2, targets, SPAN);
    DivideStmt div = new DivideStmt(a, DivideForm.BY, ops2, targets, null, SPAN);
    ComputeStmt compute = new ComputeStmt(targets, expr, SPAN);
    IfStmt ifStmt = new IfStmt(cond, thenStmts, elseStmts, SPAN);

    ops1.clear();
    ops2.clear();
    targets.clear();
    thenStmts.clear();
    elseStmts.clear();

    assertEquals(1, display.operands().size());
    assertEquals(1, move.targets().size());
    assertEquals(1, add.addends().size());
    assertEquals(1, add.toOperands().size());
    assertEquals(1, add.givingTargets().size());
    assertEquals(1, sub.subtrahends().size());
    assertEquals(1, sub.fromOperands().size());
    assertEquals(1, sub.givingTargets().size());
    assertEquals(1, mul.byOperands().size());
    assertEquals(1, mul.givingTargets().size());
    assertEquals(1, div.secondOperands().size());
    assertEquals(1, div.givingTargets().size());
    assertEquals(1, compute.targets().size());
    assertEquals(1, ifStmt.thenBranch().size());
    assertEquals(1, ifStmt.elseBranch().size());

    assertThrows(UnsupportedOperationException.class, () -> display.operands().clear());
    assertThrows(UnsupportedOperationException.class, () -> move.targets().clear());
    assertThrows(UnsupportedOperationException.class, () -> add.addends().clear());
    assertThrows(UnsupportedOperationException.class, () -> add.toOperands().clear());
    assertThrows(UnsupportedOperationException.class, () -> add.givingTargets().clear());
    assertThrows(UnsupportedOperationException.class, () -> sub.subtrahends().clear());
    assertThrows(UnsupportedOperationException.class, () -> sub.fromOperands().clear());
    assertThrows(UnsupportedOperationException.class, () -> sub.givingTargets().clear());
    assertThrows(UnsupportedOperationException.class, () -> mul.byOperands().clear());
    assertThrows(UnsupportedOperationException.class, () -> mul.givingTargets().clear());
    assertThrows(UnsupportedOperationException.class, () -> div.secondOperands().clear());
    assertThrows(UnsupportedOperationException.class, () -> div.givingTargets().clear());
    assertThrows(UnsupportedOperationException.class, () -> compute.targets().clear());
    assertThrows(UnsupportedOperationException.class, () -> ifStmt.thenBranch().clear());
    assertThrows(UnsupportedOperationException.class, () -> ifStmt.elseBranch().clear());

    List<Operand> nullOpList = Arrays.asList(a, null);
    List<IdentifierRef> nullTargetList = Arrays.asList(c, null);
    List<Statement> nullStmtList = Arrays.asList(stop, null);
    List<DataItem> nullItemList = Arrays.asList(item, null);

    assertThrows(NullPointerException.class, () -> new Program("P", SPAN, null, List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new Program("P", SPAN, nullItemList, List.of(), SPAN));
    assertThrows(NullPointerException.class, () -> new Program("P", SPAN, List.of(), null, SPAN));
    assertThrows(
        NullPointerException.class, () -> new Program("P", SPAN, List.of(), nullStmtList, SPAN));
    assertThrows(NullPointerException.class, () -> new DisplayStmt(null, false, SPAN));
    assertThrows(NullPointerException.class, () -> new DisplayStmt(nullOpList, false, SPAN));
    assertThrows(NullPointerException.class, () -> new MoveStmt(a, null, SPAN));
    assertThrows(NullPointerException.class, () -> new MoveStmt(a, nullTargetList, SPAN));
    assertThrows(
        NullPointerException.class, () -> new AddStmt(nullOpList, List.of(), List.of(), SPAN));
    assertThrows(NullPointerException.class, () -> new AddStmt(List.of(a), null, List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new AddStmt(List.of(a), List.of(), nullTargetList, SPAN));
    assertThrows(
        NullPointerException.class, () -> new SubtractStmt(null, List.of(b), List.of(), SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new SubtractStmt(List.of(a), nullOpList, List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new SubtractStmt(List.of(a), List.of(b), null, SPAN));
    assertThrows(
        NullPointerException.class, () -> new MultiplyStmt(a, nullOpList, List.of(), SPAN));
    assertThrows(
        NullPointerException.class, () -> new MultiplyStmt(a, List.of(b), nullTargetList, SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new DivideStmt(a, DivideForm.INTO, null, List.of(), null, SPAN));
    assertThrows(
        NullPointerException.class,
        () -> new DivideStmt(a, DivideForm.INTO, List.of(b), nullTargetList, null, SPAN));
    assertThrows(NullPointerException.class, () -> new ComputeStmt(nullTargetList, expr, SPAN));
    assertThrows(NullPointerException.class, () -> new IfStmt(cond, nullStmtList, List.of(), SPAN));
    assertThrows(NullPointerException.class, () -> new IfStmt(cond, List.of(), null, SPAN));
  }

  @Test
  void exhaustiveSwitchOverOperandAndLiteral() {
    List<Literal> literals =
        List.of(
            NumericLiteral.of("42", SPAN),
            new StringLiteral("HELLO", SPAN),
            new FigurativeLiteral(FigurativeKind.SPACE, SPAN),
            new FigurativeLiteral(FigurativeKind.ZERO, SPAN));

    List<String> litLabels =
        literals.stream()
            .map(lit ->
                switch (lit) {
                  case NumericLiteral n -> "NUM:" + n.raw();
                  case StringLiteral s -> "STR:" + s.value();
                  case FigurativeLiteral f ->
                      "FIG:"
                          + switch (f.kind()) {
                            case SPACE -> "SPACE";
                            case ZERO -> "ZERO";
                            case HIGH_VALUE -> "HIGH_VALUE";
                            case LOW_VALUE -> "LOW_VALUE";
                            case QUOTE -> "QUOTE";
                            case ALL -> "ALL";
                            case NULL -> "NULL";
                          };
                })
            .toList();
    assertEquals(List.of("NUM:42", "STR:HELLO", "FIG:SPACE", "FIG:ZERO"), litLabels);

    List<Operand> operands =
        List.of(
            new IdentifierRef("WS-NAME", SPAN), literals.get(0), literals.get(1), literals.get(2));

    for (Operand op : operands) {
      assertEquals(SPAN, op.span());
      String coarse =
          switch (op) {
            case IdentifierRef id -> "ID:" + id.name();
            case Literal l -> "LIT";
            case FunctionCall fn -> "FN:" + fn.name();
          };
      String flat =
          switch (op) {
            case IdentifierRef id -> "ID:" + id.name();
            case NumericLiteral n -> "NUM:" + n.raw();
            case StringLiteral s -> "STR:" + s.value();
            case FigurativeLiteral f -> "FIG:" + f.kind();
            case FunctionCall fn -> "FN:" + fn.name();
          };
      assertFalse(coarse.isEmpty());
      assertFalse(flat.isEmpty());
    }
  }

  @Test
  void exhaustiveSwitchOverExprAndCondition() {
    Expr base = new OperandExpr(new IdentifierRef("WS-X", SPAN), SPAN);
    List<Expr> exprs = new ArrayList<>();
    exprs.add(base);
    for (UnaryOp op : UnaryOp.values()) {
      exprs.add(new UnaryExpr(op, base, SPAN));
    }
    for (BinaryOp op : BinaryOp.values()) {
      exprs.add(new BinaryExpr(base, op, base, SPAN));
    }

    for (Expr expr : exprs) {
      assertEquals(SPAN, expr.span());
      String tag =
          switch (expr) {
            case OperandExpr o -> "OP";
            case UnaryExpr u -> "UNARY:" + u.op();
            case BinaryExpr b -> "BIN:" + b.op();
          };
      assertFalse(tag.isEmpty());
    }
    assertEquals(1 + UnaryOp.values().length + BinaryOp.values().length, exprs.size());

    List<Condition> conditions = new ArrayList<>();
    for (ComparisonOp op : ComparisonOp.values()) {
      conditions.add(new ComparisonCondition(base, op, false, base, SPAN));
      conditions.add(new ComparisonCondition(base, op, true, base, SPAN));
    }
    Condition first = conditions.get(0);
    conditions.add(new NotCondition(first, SPAN));
    for (LogicalOp op : LogicalOp.values()) {
      conditions.add(new LogicalCondition(first, op, conditions.get(1), SPAN));
    }

    conditions.add(new ConditionNameCondition(new IdentifierRef("WS-FLAG", SPAN), SPAN));

    for (Condition cond : conditions) {
      assertEquals(SPAN, cond.span());
      String tag =
          switch (cond) {
            case ComparisonCondition c -> (c.negated() ? "NOT_" : "") + c.op();
            case NotCondition n -> "NOT";
            case LogicalCondition l -> "LOG:" + l.op();
            case ConditionNameCondition cn -> "COND88:" + cn.conditionName().name();
            case ClassCondition cc -> "CLASS:" + cc.kind();
            case SignCondition sc -> "SIGN:" + sc.kind();
          };
      assertFalse(tag.isEmpty());
    }
    assertEquals(
        ComparisonOp.values().length * 2 + 1 + LogicalOp.values().length + 1, conditions.size());
  }

  @Test
  void exhaustiveSwitchOverAllStatements() {
    IdentifierRef a = new IdentifierRef("WS-A", SPAN);
    IdentifierRef b = new IdentifierRef("WS-B", SPAN);
    IdentifierRef c = new IdentifierRef("WS-C", SPAN);
    IdentifierRef r = new IdentifierRef("WS-R", SPAN);
    Expr expr = new OperandExpr(a, SPAN);
    Condition cond = new ComparisonCondition(expr, ComparisonOp.GT, false, expr, SPAN);

    List<DataItem> items =
        Arrays.stream(Usage.values())
            .map(u ->
                new DataItem(
                    77,
                    "WS-" + u.name(),
                    (u == Usage.COMP_1 || u == Usage.COMP_2 || u == Usage.INDEX)
                        ? null
                        : new PicClause("9(4)", DataCategory.NUMERIC, false, 4, 0, SPAN),
                    u,
                    u == Usage.INDEX ? null : NumericLiteral.of("0", SPAN),
                    SPAN))
            .toList();

    List<Statement> statements =
        List.of(
            new DisplayStmt(List.of(a), false, SPAN),
            new DisplayStmt(List.of(new StringLiteral("HI", SPAN)), true, SPAN),
            new MoveStmt(NumericLiteral.of("1", SPAN), List.of(a, b), SPAN),
            new AddStmt(List.of(a), List.of(b), List.of(), SPAN),
            new AddStmt(List.of(a), List.of(b), List.of(c), SPAN),
            new SubtractStmt(List.of(a), List.of(b), List.of(), SPAN),
            new SubtractStmt(List.of(a), List.of(b), List.of(c), SPAN),
            new MultiplyStmt(a, List.of(b), List.of(), SPAN),
            new MultiplyStmt(a, List.of(b), List.of(c), SPAN),
            new DivideStmt(a, DivideForm.INTO, List.of(b), List.of(), null, SPAN),
            new DivideStmt(a, DivideForm.BY, List.of(b), List.of(c), r, SPAN),
            new ComputeStmt(List.of(c), expr, SPAN),
            new IfStmt(cond, List.of(new StopRunStmt(SPAN)), List.of(), SPAN),
            new IfStmt(
                cond,
                List.of(new DisplayStmt(List.of(a), false, SPAN)),
                List.of(new StopRunStmt(SPAN)),
                SPAN),
            new ContinueStmt(SPAN),
            new AcceptStmt(a, AcceptSource.STDIN, SPAN),
            new AcceptStmt(b, AcceptSource.DATE_YYYYMMDD, SPAN),
            new SetStmt.ToTrue(List.of(a), SPAN),
            new InitializeStmt(List.of(a), List.of(), SPAN),
            new PerformStmt(
                new ProcedureRef("P1", SPAN),
                null,
                new PerformStmt.PerformLoop.Once(),
                List.of(),
                SPAN),
            new GoToStmt(List.of(new ProcedureRef("P1", SPAN)), null, SPAN),
            new ExitStmt(ExitKind.PARAGRAPH_NOP, SPAN),
            new EvaluateStmt(
                List.of(new EvaluateStmt.EvaluateSubject.True(SPAN)),
                List.of(
                    new EvaluateStmt.WhenBranch(
                        List.of(List.of(new EvaluateStmt.EvaluateObject.Any(SPAN))),
                        List.of(new ContinueStmt(SPAN)),
                        SPAN)),
                List.of(),
                SPAN),
            new StopRunStmt(SPAN));

    Program program = new Program("ALL-STMTS", SPAN, items, statements, SPAN);
    assertEquals(Usage.values().length, program.workingStorage().size());

    List<String> kinds =
        program.statements().stream()
            .map(stmt -> {
              assertEquals(SPAN, stmt.span());
              return switch (stmt) {
                case DisplayStmt d -> d.noAdvancing() ? "DISPLAY_NO_ADV" : "DISPLAY";
                case MoveStmt m -> "MOVE";
                case AddStmt s -> s.givingTargets().isEmpty() ? "ADD" : "ADD_GIVING";
                case SubtractStmt s -> s.givingTargets().isEmpty() ? "SUB" : "SUB_GIVING";
                case MultiplyStmt s -> s.givingTargets().isEmpty() ? "MUL" : "MUL_GIVING";
                case DivideStmt d ->
                    "DIV_" + d.form() + (d.remainderTarget() != null ? "_REM" : "");
                case ComputeStmt s -> "COMPUTE";
                case IfStmt i -> i.elseBranch().isEmpty() ? "IF" : "IF_ELSE";
                case ContinueStmt cont -> "CONTINUE";
                case AcceptStmt ac -> "ACCEPT_" + ac.source();
                case SetStmt set -> "SET";
                case InitializeStmt init -> "INITIALIZE";
                case PerformStmt perf -> "PERFORM";
                case GoToStmt gt -> "GO_TO";
                case ExitStmt ex -> "EXIT";
                case EvaluateStmt ev -> "EVALUATE";
                case OpenStmt op -> "OPEN";
                case CloseStmt cl -> "CLOSE";
                case ReadStmt rd -> "READ";
                case WriteStmt wr -> "WRITE";
                case RewriteStmt rw -> "REWRITE";
                case StartStmt stt -> "START";
                case DeleteStmt del -> "DELETE";
                case StringStmt st -> "STRING";
                case UnstringStmt un -> "UNSTRING";
                case InspectStmt ins -> "INSPECT";
                case SearchStmt sr -> "SEARCH";
                case InvokeStmt inv -> "INVOKE";
                case StopRunStmt s -> "STOP_RUN";
              };
            })
            .toList();

    assertEquals(
        List.of(
            "DISPLAY",
            "DISPLAY_NO_ADV",
            "MOVE",
            "ADD",
            "ADD_GIVING",
            "SUB",
            "SUB_GIVING",
            "MUL",
            "MUL_GIVING",
            "DIV_INTO",
            "DIV_BY_REM",
            "COMPUTE",
            "IF",
            "IF_ELSE",
            "CONTINUE",
            "ACCEPT_STDIN",
            "ACCEPT_DATE_YYYYMMDD",
            "SET",
            "INITIALIZE",
            "PERFORM",
            "GO_TO",
            "EXIT",
            "EVALUATE",
            "STOP_RUN"),
        kinds);
  }

  @Test
  void milestone22AstContractsAndImmutability() {
    IdentifierRef a = new IdentifierRef("A", SPAN);
    IdentifierRef b = new IdentifierRef("B", SPAN);
    ArithmeticTarget tRounded = new ArithmeticTarget(a, true);
    ArithmeticTarget tPlain = new ArithmeticTarget(b);
    assertTrue(tRounded.rounded());
    assertFalse(tPlain.rounded());
    assertEquals("A", tRounded.name());
    assertEquals(SPAN, tRounded.span());
    assertThrows(NullPointerException.class, () -> new ArithmeticTarget(null, true));

    assertThrows(NullPointerException.class, () -> new ContinueStmt(null));
    assertThrows(NullPointerException.class, () -> new AcceptStmt(null, AcceptSource.STDIN, SPAN));
    assertThrows(NullPointerException.class, () -> new AcceptStmt(a, null, SPAN));
    assertThrows(NullPointerException.class, () -> new AcceptStmt(a, AcceptSource.TIME, null));

    List<Statement> onErr = new ArrayList<>();
    onErr.add(new ContinueStmt(SPAN));
    List<Statement> notOnErr = new ArrayList<>();
    notOnErr.add(new StopRunStmt(SPAN));

    AddStmt add =
        new AddStmt(List.of(a), List.of(b), List.of(true), List.of(), onErr, notOnErr, SPAN);
    onErr.clear();
    notOnErr.clear();
    assertTrue(add.isToRounded(0));
    assertFalse(add.isToRounded(1));
    assertTrue(add.hasSizeError());
    assertEquals(1, add.onSizeError().size());
    assertEquals(1, add.notOnSizeError().size());
    assertThrows(
        UnsupportedOperationException.class, () -> add.onSizeError().add(new ContinueStmt(SPAN)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new AddStmt(
                List.of(a),
                List.of(b),
                List.of(true, false),
                List.of(),
                List.of(),
                List.of(),
                SPAN));
  }

  @Test
  void fileIoAstNodesAndProgramCompatConstructors() {
    FileControlEntry fc =
        new FileControlEntry(
            "IN-FILE",
            "in.txt",
            true,
            FileOrganization.LINE_SEQUENTIAL,
            new IdentifierRef("WS-ST", SPAN),
            SPAN);
    FileDescription fd = new FileDescription("IN-FILE", List.of(), SPAN);
    Program p5 = new Program("P5", SPAN, List.of(), List.of(), SPAN);
    Program p7 = new Program("P7", SPAN, List.of(), List.of(), List.of(), List.of(), SPAN);
    Program p9 =
        new Program(
            "P9", SPAN, List.of(fc), List.of(fd), List.of(), List.of(), List.of(), List.of(), SPAN);
    assertFalse(p5.hasFiles());
    assertFalse(p7.hasFiles());
    assertTrue(p9.hasFiles());
    assertEquals(1, p9.fileControls().size());
    assertEquals(1, p9.fileDescriptions().size());

    OpenStmt open =
        new OpenStmt(List.of(new OpenStmt.OpenEntry(OpenMode.INPUT, "IN-FILE", SPAN)), SPAN);
    CloseStmt close = new CloseStmt(List.of(new CloseStmt.CloseEntry("IN-FILE", SPAN)), SPAN);
    ReadStmt read =
        new ReadStmt(
            "IN-FILE",
            SPAN,
            new IdentifierRef("WS-REC", SPAN),
            List.of(new ContinueStmt(SPAN)),
            List.of(),
            SPAN);
    WriteStmt writeCompat = new WriteStmt(new IdentifierRef("OUT-REC", SPAN), null, SPAN);
    WriteStmt.AdvancingClause advPage =
        new WriteStmt.AdvancingClause(WriteStmt.AdvancingPosition.AFTER, null, true, SPAN);
    WriteStmt writeAdv = new WriteStmt(new IdentifierRef("OUT-REC", SPAN), null, advPage, SPAN);
    RewriteStmt rewrite = new RewriteStmt(new IdentifierRef("OUT-REC", SPAN), null, SPAN);

    assertEquals(1, open.entries().size());
    assertEquals(1, close.entries().size());
    assertTrue(read.hasAtEnd());
    assertNull(writeCompat.advancing());
    assertTrue(writeAdv.advancing().page());
    assertEquals("OUT-REC", rewrite.recordName().name());

    assertThrows(IllegalArgumentException.class, () -> new OpenStmt(List.of(), SPAN));
    assertThrows(IllegalArgumentException.class, () -> new CloseStmt(List.of(), SPAN));
    assertThrows(
        IllegalArgumentException.class,
        () -> new WriteStmt.AdvancingClause(WriteStmt.AdvancingPosition.BEFORE, null, false, SPAN));
  }
}
