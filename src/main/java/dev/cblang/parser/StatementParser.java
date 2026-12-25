package dev.cblang.parser;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.ComputeStmt;
import dev.cblang.ast.Condition;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.DisplayTarget;
import dev.cblang.ast.DivideForm;
import dev.cblang.ast.DivideStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.InspectStmt;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.MultiplyStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class StatementParser {
  private final Parser p;

  StatementParser(Parser p) {
    this.p = p;
  }

  Statement parseStatement() {
    return switch (p.peek().type()) {
      case DISPLAY -> parseDisplayStmt();
      case MOVE -> parseMoveStmt();
      case ADD -> parseAddStmt();
      case SUBTRACT -> parseSubtractStmt();
      case MULTIPLY -> parseMultiplyStmt();
      case DIVIDE -> parseDivideStmt();
      case COMPUTE -> parseComputeStmt();
      case IF -> p.controlFlowParser.parseIfStmt();
      case STOP -> p.controlFlowParser.parseStopRunStmt();
      case GOBACK -> p.controlFlowParser.parseGobackStmt();
      case CONTINUE -> p.controlFlowParser.parseContinueStmt();
      case ACCEPT -> parseAcceptStmt();
      case SET -> parseSetStmt();
      case INITIALIZE -> parseInitializeStmt();
      case PERFORM -> p.controlFlowParser.parsePerformStmt();
      case EVALUATE -> p.controlFlowParser.parseEvaluateStmt();
      case EXIT -> p.controlFlowParser.parseExitStmt();
      case OPEN -> p.controlFlowParser.parseOpenStmt();
      case CLOSE -> p.controlFlowParser.parseCloseStmt();
      case READ -> p.controlFlowParser.parseReadStmt();
      case WRITE -> p.controlFlowParser.parseWriteStmt();
      case REWRITE -> p.controlFlowParser.parseRewriteStmt();
      case UNSTRING -> parseUnstringStmt();
      case INSPECT -> parseInspectStmt();
      case SEARCH -> parseSearchStmt();
      case INVOKE -> p.controlFlowParser.parseInvokeStmt();
      case CALL -> p.controlFlowParser.parseCallStmt();
      case CANCEL -> p.controlFlowParser.parseCancelStmt();
      default -> {
        if (p.isIdentAt(0, "GO") && p.atOffset(1, TokenType.TO)) {
          yield p.controlFlowParser.parseGoToStmt();
        }
        if (p.isIdentAt(0, "STRING")) {
          yield parseStringStmt();
        }
        if (p.isIdentAt(0, "START")) {
          yield p.controlFlowParser.parseStartStmt();
        }
        if (p.isIdentAt(0, "DELETE")) {
          yield p.controlFlowParser.parseDeleteStmt();
        }
        yield parseDeferredOrUnexpectedStatement();
      }
    };
  }

  private Statement parseDeferredOrUnexpectedStatement() {
    if (p.isSizeErrorStart()) {
      Token startTok = p.peek();
      p.consumeSizeErrorHeader();
      p.diagnostics.error(
          startTok.span(), "Unexpected 'ON SIZE ERROR' without matching arithmetic statement");
      return null;
    }
    if (p.isOverflowStart()) {
      Token startTok = p.peek();
      p.consumeOverflowHeader();
      p.diagnostics.error(
          startTok.span(),
          "Unexpected 'ON OVERFLOW' without matching STRING/UNSTRING/CALL statement");
      return null;
    }
    if (p.isExceptionStart()) {
      Token startTok = p.peek();
      p.consumeExceptionHeader();
      p.diagnostics.error(
          startTok.span(), "Unexpected 'ON EXCEPTION' without matching INVOKE/CALL statement");
      return null;
    }
    if ((p.isIdentAt(0, "AT") && p.isIdentAt(1, "END")) || p.isNotAtEndStart()) {
      Token startTok = p.peek();
      p.consumeAtEndHeader();
      p.diagnostics.error(startTok.span(), "Unexpected 'AT END' without matching 'READ' statement");
      return null;
    }
    if (p.isInvalidKeyStart()) {
      Token startTok = p.peek();
      p.consumeInvalidKeyHeader();
      p.diagnostics.error(
          startTok.span(),
          "Unexpected 'INVALID KEY' without matching READ/WRITE/REWRITE/START/DELETE statement");
      return null;
    }
    if (p.at(TokenType.WHEN)) {
      Token tok = p.advance();
      p.diagnostics.error(tok.span(), "Unexpected 'WHEN' without matching 'EVALUATE'");
      return null;
    }
    String strayVerb = Parser.matchingVerbForTerminator(p.peek().type());
    if (strayVerb != null) {
      Token tok = p.advance();
      p.diagnostics.error(
          tok.span(),
          "Unexpected '"
              + Parser.endTokenName(tok.type())
              + "' without matching '"
              + strayVerb
              + "'");
      return null;
    }
    if (p.at(TokenType.ROUNDED)) {
      Token rounded = p.advance();
      p.diagnostics.error(
          rounded.span(), "Unexpected 'ROUNDED' without matching arithmetic target");
      return null;
    }
    if (p.at(TokenType.IDENT)) {
      String upper = p.peek().lexeme().toUpperCase(Locale.ROOT);
      if (upper.equals("NEXT") && p.isIdentAt(1, "SENTENCE")) {
        Token nextTok = p.advance();
        p.advance(); // SENTENCE
        p.diagnostics.error(nextTok.span(), "'NEXT SENTENCE' is not supported");
        return null;
      }
    }
    Token bad = p.advance();
    p.diagnostics.error(
        bad.span(), "Unexpected " + Parser.describeFound(bad) + "; expected a statement");
    p.synchronizeToStatementOrPeriod();
    return null;
  }

  private boolean matchCorresponding() {
    if (p.isIdentAt(0, "CORRESPONDING") || p.isIdentAt(0, "CORR")) {
      p.checkAreaB(p.peek());
      p.advance();
      return true;
    }
    return false;
  }

  // 1. DISPLAY
  private Statement parseDisplayStmt() {
    Token startTok = p.consumeAreaB();
    List<Operand> operands = new ArrayList<>();
    boolean sawAttempt = false;
    while (p.exprParser.isOperandStart(true, p.activeSizeErrorDepth > 0, operands.isEmpty())
        && !p.isIdentAt(0, "UPON")) {
      sawAttempt = true;
      Operand op = p.exprParser.parseOperand();
      if (op != null) {
        operands.add(op);
      }
    }
    boolean valid = !operands.isEmpty();
    if (!valid && !sawAttempt) {
      p.diagnostics.error(p.peek().span(), "DISPLAY requires at least one operand");
    }
    DisplayTarget target = DisplayTarget.SYSOUT;
    if (p.isIdentAt(0, "UPON")) {
      p.checkAreaB(p.peek());
      p.advance(); // UPON
      if (p.isIdentAt(0, "SYSOUT")) {
        p.advance();
      } else if (p.isIdentAt(0, "SYSERR")) {
        p.advance();
        target = DisplayTarget.SYSERR;
      } else if (p.isIdentAt(0, "ENVIRONMENT-NAME")) {
        p.advance();
        target = DisplayTarget.ENVIRONMENT_NAME;
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected 'SYSOUT', 'SYSERR', or 'ENVIRONMENT-NAME' after UPON, found "
                + Parser.describeFound(p.peek()));
        valid = false;
      }
    }
    boolean noAdvancing = false;
    if (p.matchAreaBClause(TokenType.WITH)) {
      if (p.match(TokenType.NO)) {
        if (p.match(TokenType.ADVANCING)) {
          noAdvancing = true;
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected 'ADVANCING' after 'WITH NO' in DISPLAY statement");
          valid = false;
        }
      } else {
        p.diagnostics.error(p.peek().span(), "Expected 'NO' after 'WITH' in DISPLAY statement");
        valid = false;
      }
    } else if (p.matchAreaBClause(TokenType.NO)) {
      if (p.match(TokenType.ADVANCING)) {
        noAdvancing = true;
      } else {
        p.diagnostics.error(
            p.peek().span(), "Expected 'ADVANCING' after 'NO' in DISPLAY statement");
        valid = false;
      }
    }
    p.matchAreaBClause(TokenType.END_DISPLAY);
    return valid
        ? new DisplayStmt(operands, noAdvancing, target, Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // 2. MOVE
  private Statement parseMoveStmt() {
    Token startTok = p.consumeAreaB();
    boolean corresponding = matchCorresponding();
    Operand source = null;
    // TO is MOVE's own clause keyword, so a variable named GO before TO must not look like GO TO.
    if (p.exprParser.isOperandStart(false, false)) {
      source = p.exprParser.parseOperand();
    } else {
      p.diagnostics.error(p.peek().span(), "Expected source operand after MOVE");
    }
    if (corresponding && source != null && !(source instanceof IdentifierRef)) {
      p.diagnostics.error(source.span(), "MOVE CORRESPONDING source must be a group identifier");
      source = null;
    }
    if (!p.matchAreaBClause(TokenType.TO)) {
      p.diagnostics.error(p.peek().span(), "Expected 'TO' in MOVE statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    ExpressionConditionParser.TargetListResult targets =
        p.exprParser.parseTargetList("MOVE", true, p.activeSizeErrorDepth > 0);
    if (targets.targets().isEmpty() && !targets.sawAttempt()) {
      p.diagnostics.error(
          p.peek().span(), "Expected at least one target identifier after TO in MOVE statement");
    }
    if (source == null || targets.targets().isEmpty()) {
      return null;
    }
    return new MoveStmt(
        source, targets.targets(), corresponding, Parser.span(startTok, p.lastConsumed()));
  }

  // 3. ADD
  private Statement parseAddStmt() {
    Token startTok = p.consumeAreaB();
    boolean corresponding = matchCorresponding();
    if (corresponding) {
      IdentifierRef source = null;
      boolean valid = true;
      if (p.at(TokenType.IDENT) && !p.isDeferredKeywordAtCurrentPos(false, false)) {
        source = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(
            p.peek().span(), "Expected source group identifier after ADD CORRESPONDING");
        valid = false;
      }
      if (!p.matchAreaBClause(TokenType.TO)) {
        p.diagnostics.error(p.peek().span(), "Expected 'TO' in ADD CORRESPONDING statement");
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      IdentifierRef target = null;
      if (p.at(TokenType.IDENT) && !p.isDeferredKeywordAtCurrentPos(true, true)) {
        target = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(
            p.peek().span(), "Expected target group identifier after TO in ADD CORRESPONDING");
        valid = false;
      }
      boolean rounded = p.matchAreaBClause(TokenType.ROUNDED);
      if (p.matchAreaBClause(TokenType.GIVING)) {
        p.diagnostics.error(
            p.lastConsumed().span(), "GIVING is not allowed with ADD CORRESPONDING");
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("ADD", TokenType.END_ADD, startTok);
      return valid
          ? new AddStmt(
              List.of(source),
              List.of(target),
              List.of(rounded),
              List.of(),
              se.onSizeError(),
              se.notOnSizeError(),
              true,
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }
    // TO is ADD's own clause keyword, so a variable named GO before TO must not look like GO TO.
    ExpressionConditionParser.OperandListResult addends =
        p.exprParser.parseOperandList(false, false);
    boolean valid = !addends.operands().isEmpty();
    if (!valid && !addends.sawAttempt()) {
      p.diagnostics.error(p.peek().span(), "Expected at least one operand after ADD");
    }

    if (p.matchAreaBClause(TokenType.TO)) {
      ExpressionConditionParser.RoundedOperandListResult toOps =
          p.exprParser.parseRoundedOperandList(true, true);
      if (!toOps.valid()) {
        valid = false;
      }
      if (toOps.operands().isEmpty()) {
        if (!toOps.sawAttempt()) {
          p.diagnostics.error(
              p.peek().span(), "Expected at least one operand after TO in ADD statement");
        }
        valid = false;
      }
      if (p.matchAreaBClause(TokenType.GIVING)) {
        if (toOps.operands().size() > 1) {
          p.diagnostics.error(
              toOps.operands().get(1).span(),
              "Only one operand is allowed after TO when GIVING is specified");
          valid = false;
        }
        if (toOps.firstRoundedSpan() != null) {
          p.diagnostics.error(
              toOps.firstRoundedSpan(),
              "ROUNDED is not allowed on TO operand when GIVING is specified");
          valid = false;
        }
        ExpressionConditionParser.ArithmeticTargetListResult giving =
            p.exprParser.parseArithmeticTargetList("ADD ... GIVING", true, true);
        if (!giving.valid()) {
          valid = false;
        }
        if (giving.targets().isEmpty()) {
          if (!giving.sawAttempt()) {
            p.diagnostics.error(
                p.peek().span(),
                "Expected at least one target identifier after GIVING in ADD statement");
          }
          valid = false;
        }
        SizeErrorResult se = parseSizeErrorClauses("ADD", TokenType.END_ADD, startTok);
        return valid
            ? new AddStmt(
                addends.operands(),
                toOps.operands(),
                List.of(),
                giving.targets(),
                se.onSizeError(),
                se.notOnSizeError(),
                Parser.span(startTok, p.lastConsumed()))
            : null;
      }
      if (!p.exprParser.validateAllIdentifiers(toOps.operands(), "ADD ... TO")) {
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("ADD", TokenType.END_ADD, startTok);
      return valid
          ? new AddStmt(
              addends.operands(),
              toOps.operands(),
              toOps.rounded(),
              List.of(),
              se.onSizeError(),
              se.notOnSizeError(),
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }

    if (p.matchAreaBClause(TokenType.GIVING)) {
      Token givingTok = p.lastConsumed();
      if (addends.operands().size() < 2) {
        p.diagnostics.error(
            givingTok.span(), "ADD ... GIVING without TO requires at least two addends");
        valid = false;
      }
      ExpressionConditionParser.ArithmeticTargetListResult giving =
          p.exprParser.parseArithmeticTargetList("ADD ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected at least one target identifier after GIVING in ADD statement");
        }
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("ADD", TokenType.END_ADD, startTok);
      return valid
          ? new AddStmt(
              addends.operands(),
              List.of(),
              List.of(),
              giving.targets(),
              se.onSizeError(),
              se.notOnSizeError(),
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }

    p.diagnostics.error(p.peek().span(), "Expected 'TO' or 'GIVING' in ADD statement");
    p.synchronizeToStatementOrPeriod();
    return null;
  }

  // 4. SUBTRACT
  private Statement parseSubtractStmt() {
    Token startTok = p.consumeAreaB();
    boolean corresponding = matchCorresponding();
    if (corresponding) {
      IdentifierRef source = null;
      boolean valid = true;
      if (p.at(TokenType.IDENT) && !p.isDeferredKeywordAtCurrentPos(true, false)) {
        source = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(
            p.peek().span(), "Expected source group identifier after SUBTRACT CORRESPONDING");
        valid = false;
      }
      if (!p.matchAreaBClause(TokenType.FROM)) {
        p.diagnostics.error(p.peek().span(), "Expected 'FROM' in SUBTRACT CORRESPONDING statement");
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      IdentifierRef target = null;
      if (p.at(TokenType.IDENT) && !p.isDeferredKeywordAtCurrentPos(true, true)) {
        target = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected target group identifier after FROM in SUBTRACT CORRESPONDING");
        valid = false;
      }
      boolean rounded = p.matchAreaBClause(TokenType.ROUNDED);
      if (p.matchAreaBClause(TokenType.GIVING)) {
        p.diagnostics.error(
            p.lastConsumed().span(), "GIVING is not allowed with SUBTRACT CORRESPONDING");
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("SUBTRACT", TokenType.END_SUBTRACT, startTok);
      return valid
          ? new SubtractStmt(
              List.of(source),
              List.of(target),
              List.of(rounded),
              List.of(),
              se.onSizeError(),
              se.notOnSizeError(),
              true,
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }
    ExpressionConditionParser.OperandListResult subtrahends =
        p.exprParser.parseOperandList(true, false);
    boolean valid = !subtrahends.operands().isEmpty();
    if (!valid && !subtrahends.sawAttempt()) {
      p.diagnostics.error(p.peek().span(), "Expected at least one operand after SUBTRACT");
    }
    if (!p.matchAreaBClause(TokenType.FROM)) {
      p.diagnostics.error(p.peek().span(), "Expected 'FROM' in SUBTRACT statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    ExpressionConditionParser.RoundedOperandListResult fromOps =
        p.exprParser.parseRoundedOperandList(true, true);
    if (!fromOps.valid()) {
      valid = false;
    }
    if (fromOps.operands().isEmpty()) {
      if (!fromOps.sawAttempt()) {
        p.diagnostics.error(
            p.peek().span(), "Expected at least one operand after FROM in SUBTRACT statement");
      }
      valid = false;
    }
    if (p.matchAreaBClause(TokenType.GIVING)) {
      if (fromOps.operands().size() > 1) {
        p.diagnostics.error(
            fromOps.operands().get(1).span(),
            "Only one operand is allowed after FROM when GIVING is specified");
        valid = false;
      }
      if (fromOps.firstRoundedSpan() != null) {
        p.diagnostics.error(
            fromOps.firstRoundedSpan(),
            "ROUNDED is not allowed on FROM operand when GIVING is specified");
        valid = false;
      }
      ExpressionConditionParser.ArithmeticTargetListResult giving =
          p.exprParser.parseArithmeticTargetList("SUBTRACT ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected at least one target identifier after GIVING in SUBTRACT statement");
        }
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("SUBTRACT", TokenType.END_SUBTRACT, startTok);
      return valid
          ? new SubtractStmt(
              subtrahends.operands(),
              fromOps.operands(),
              List.of(),
              giving.targets(),
              se.onSizeError(),
              se.notOnSizeError(),
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }
    if (!p.exprParser.validateAllIdentifiers(fromOps.operands(), "SUBTRACT ... FROM")) {
      valid = false;
    }
    SizeErrorResult se = parseSizeErrorClauses("SUBTRACT", TokenType.END_SUBTRACT, startTok);
    return valid
        ? new SubtractStmt(
            subtrahends.operands(),
            fromOps.operands(),
            fromOps.rounded(),
            List.of(),
            se.onSizeError(),
            se.notOnSizeError(),
            Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // 5. MULTIPLY
  private Statement parseMultiplyStmt() {
    Token startTok = p.consumeAreaB();
    Operand factor = null;
    if (p.exprParser.isOperandStart(true, false)) {
      factor = p.exprParser.parseOperand();
    } else {
      p.diagnostics.error(p.peek().span(), "Expected operand after MULTIPLY");
    }
    if (!p.matchAreaBClause(TokenType.BY)) {
      p.diagnostics.error(p.peek().span(), "Expected 'BY' in MULTIPLY statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    boolean valid = factor != null;
    ExpressionConditionParser.RoundedOperandListResult byOps =
        p.exprParser.parseRoundedOperandList(true, true);
    if (!byOps.valid()) {
      valid = false;
    }
    if (byOps.operands().isEmpty()) {
      if (!byOps.sawAttempt()) {
        p.diagnostics.error(
            p.peek().span(), "Expected at least one operand after BY in MULTIPLY statement");
      }
      valid = false;
    }
    if (p.matchAreaBClause(TokenType.GIVING)) {
      if (byOps.operands().size() > 1) {
        p.diagnostics.error(
            byOps.operands().get(1).span(),
            "Only one operand is allowed after BY when GIVING is specified");
        valid = false;
      }
      if (byOps.firstRoundedSpan() != null) {
        p.diagnostics.error(
            byOps.firstRoundedSpan(),
            "ROUNDED is not allowed on BY operand when GIVING is specified");
        valid = false;
      }
      ExpressionConditionParser.ArithmeticTargetListResult giving =
          p.exprParser.parseArithmeticTargetList("MULTIPLY ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected at least one target identifier after GIVING in MULTIPLY statement");
        }
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("MULTIPLY", TokenType.END_MULTIPLY, startTok);
      return valid
          ? new MultiplyStmt(
              factor,
              byOps.operands(),
              List.of(),
              giving.targets(),
              se.onSizeError(),
              se.notOnSizeError(),
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }
    if (!p.exprParser.validateAllIdentifiers(byOps.operands(), "MULTIPLY ... BY")) {
      valid = false;
    }
    SizeErrorResult se = parseSizeErrorClauses("MULTIPLY", TokenType.END_MULTIPLY, startTok);
    return valid
        ? new MultiplyStmt(
            factor,
            byOps.operands(),
            byOps.rounded(),
            List.of(),
            se.onSizeError(),
            se.notOnSizeError(),
            Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // 6. DIVIDE
  private Statement parseDivideStmt() {
    Token startTok = p.consumeAreaB();
    Operand first = null;
    if (p.exprParser.isOperandStart(true, false)) {
      first = p.exprParser.parseOperand();
    } else {
      p.diagnostics.error(p.peek().span(), "Expected operand after DIVIDE");
    }
    DivideForm form;
    if (p.matchAreaBClause(TokenType.INTO)) {
      form = DivideForm.INTO;
    } else if (p.matchAreaBClause(TokenType.BY)) {
      form = DivideForm.BY;
    } else {
      p.diagnostics.error(p.peek().span(), "Expected 'INTO' or 'BY' in DIVIDE statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }

    boolean valid = first != null;
    ExpressionConditionParser.RoundedOperandListResult secondOps =
        p.exprParser.parseRoundedOperandList(true, true);
    if (!secondOps.valid()) {
      valid = false;
    }
    if (secondOps.operands().isEmpty()) {
      if (!secondOps.sawAttempt()) {
        p.diagnostics.error(
            p.peek().span(), "Expected operand after " + form + " in DIVIDE statement");
      }
      valid = false;
    }

    List<ArithmeticTarget> givingTargets = List.of();
    List<Boolean> secondRounded = List.of();
    IdentifierRef remainderTarget = null;

    if (p.matchAreaBClause(TokenType.GIVING)) {
      if (secondOps.operands().size() > 1) {
        p.diagnostics.error(
            secondOps.operands().get(1).span(),
            "Only one operand is allowed after " + form + " when GIVING is specified");
        valid = false;
      }
      if (secondOps.firstRoundedSpan() != null) {
        p.diagnostics.error(
            secondOps.firstRoundedSpan(),
            "ROUNDED is not allowed on " + form + " operand when GIVING is specified");
        valid = false;
      }
      ExpressionConditionParser.ArithmeticTargetListResult giving =
          p.exprParser.parseArithmeticTargetList("DIVIDE ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      givingTargets = giving.targets();
      if (givingTargets.isEmpty()) {
        if (!giving.sawAttempt()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected at least one target identifier after GIVING in DIVIDE statement");
        }
        valid = false;
      }
      if (p.matchAreaBClause(TokenType.REMAINDER)) {
        Token remTok = p.lastConsumed();
        if (givingTargets.size() > 1) {
          p.diagnostics.error(
              remTok.span(), "DIVIDE with REMAINDER allows only a single GIVING target");
          valid = false;
        }
        if (p.at(TokenType.IDENT) && !p.isDeferredKeywordAtCurrentPos(true, true)) {
          remainderTarget = p.exprParser.parseIdentifierRef();
          if (p.at(TokenType.ROUNDED)) {
            Token r = p.advance();
            p.diagnostics.error(r.span(), "ROUNDED is not allowed on REMAINDER target");
            valid = false;
          }
        } else if (p.exprParser.isOperandStart(true, true)) {
          Operand bad = p.exprParser.parseOperand();
          p.diagnostics.error(
              bad != null ? bad.span() : p.peek().span(),
              "Target of REMAINDER must be an identifier, not a literal");
          if (p.at(TokenType.ROUNDED)) {
            p.advance();
          }
          valid = false;
        } else {
          p.diagnostics.error(p.peek().span(), "Expected target identifier after REMAINDER");
          valid = false;
        }
        while (p.exprParser.isOperandStart(true, true)) {
          Operand extra = p.exprParser.parseOperand();
          p.diagnostics.error(
              extra != null ? extra.span() : p.peek().span(),
              "REMAINDER allows only a single target identifier");
          valid = false;
        }
      }
    } else {
      secondRounded = secondOps.rounded();
      if (form == DivideForm.BY) {
        p.diagnostics.error(startTok.span(), "DIVIDE ... BY requires a GIVING clause");
        valid = false;
      } else if (!p.exprParser.validateAllIdentifiers(secondOps.operands(), "DIVIDE ... INTO")) {
        valid = false;
      }
      if (p.matchAreaBClause(TokenType.REMAINDER)) {
        p.diagnostics.error(
            p.lastConsumed().span(), "REMAINDER requires a GIVING clause in DIVIDE statement");
        valid = false;
        while (p.exprParser.isOperandStart(true, true)) {
          p.exprParser.parseOperand();
        }
      }
    }

    SizeErrorResult se = parseSizeErrorClauses("DIVIDE", TokenType.END_DIVIDE, startTok);
    return valid
        ? new DivideStmt(
            first,
            form,
            secondOps.operands(),
            secondRounded,
            givingTargets,
            remainderTarget,
            se.onSizeError(),
            se.notOnSizeError(),
            Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // 7. COMPUTE
  private Statement parseComputeStmt() {
    Token startTok = p.consumeAreaB();
    ExpressionConditionParser.ArithmeticTargetListResult targets =
        p.exprParser.parseArithmeticTargetList("COMPUTE", true, true);
    boolean valid = targets.valid();
    if (targets.targets().isEmpty() && !targets.sawAttempt()) {
      p.diagnostics.error(p.peek().span(), "Expected at least one target identifier after COMPUTE");
    }
    if (!p.match(TokenType.EQ) && !p.match(TokenType.EQUAL)) {
      p.diagnostics.error(p.peek().span(), "Expected '=' in COMPUTE statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Expr expr = p.exprParser.parseExpr(true);
    SizeErrorResult se = parseSizeErrorClauses("COMPUTE", TokenType.END_COMPUTE, startTok);
    if (!valid || targets.targets().isEmpty() || expr == null) {
      return null;
    }
    return new ComputeStmt(
        targets.targets(),
        expr,
        se.onSizeError(),
        se.notOnSizeError(),
        Parser.span(startTok, p.lastConsumed()));
  }

  // 11. ACCEPT
  private Statement parseAcceptStmt() {
    Token startTok = p.consumeAreaB();
    IdentifierRef target = null;
    boolean valid = true;
    if (p.exprParser.isRequiredIdentifierStart(true, true)) {
      target = p.exprParser.parseIdentifierRef();
    } else if (p.exprParser.isRequiredOperandStart(true, true)) {
      Token badStart = p.peek();
      Operand bad = p.exprParser.parseOperand();
      p.diagnostics.error(
          bad != null ? bad.span() : badStart.span(),
          "Target of ACCEPT must be an identifier, not a literal");
      valid = false;
    } else {
      p.diagnostics.error(p.peek().span(), "Expected target identifier after ACCEPT");
      valid = false;
    }

    AcceptSource source = AcceptSource.STDIN;
    Operand envName = null;
    if (p.matchAreaBClause(TokenType.FROM)) {
      if (p.isIdentAt(0, "DATE")) {
        p.advance();
        if (p.isIdentAt(0, "YYYYMMDD")) {
          p.advance();
          source = AcceptSource.DATE_YYYYMMDD;
        } else {
          source = AcceptSource.DATE;
        }
      } else if (p.isIdentAt(0, "DAY")) {
        p.advance();
        if (p.isIdentAt(0, "YYYYDDD")) {
          p.advance();
          source = AcceptSource.DAY_YYYYDDD;
        } else {
          source = AcceptSource.DAY;
        }
      } else if (p.isIdentAt(0, "DAY-OF-WEEK")) {
        p.advance();
        source = AcceptSource.DAY_OF_WEEK;
      } else if (p.isIdentAt(0, "TIME")) {
        p.advance();
        source = AcceptSource.TIME;
      } else if (p.isIdentAt(0, "COMMAND-LINE")) {
        p.advance();
        source = AcceptSource.COMMAND_LINE;
      } else if (p.isIdentAt(0, "ENVIRONMENT-VALUE")) {
        p.advance();
        source = AcceptSource.ENVIRONMENT_VALUE;
      } else if (p.at(TokenType.ENVIRONMENT)) {
        p.advance();
        source = AcceptSource.ENVIRONMENT;
        if (p.exprParser.isRequiredOperandStart(true, p.activeSizeErrorDepth > 0)) {
          envName = p.exprParser.parseOperand();
          if (envName == null) {
            valid = false;
          }
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected environment variable name operand after ACCEPT ... FROM ENVIRONMENT");
          valid = false;
        }
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected 'DATE', 'DAY', 'DAY-OF-WEEK', 'TIME', 'COMMAND-LINE', "
                + "'ENVIRONMENT-VALUE', or 'ENVIRONMENT' after 'ACCEPT ... FROM', found "
                + Parser.describeFound(p.peek()));
        valid = false;
        if (!p.isAtProcedureEnd()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.ELSE)
            && !p.isStatementStart()
            && Parser.matchingVerbForTerminator(p.peek().type()) == null
            && !p.isDeferredStatementOrTerminatorStart()) {
          p.advance();
        }
      }
    }

    return valid
        ? new AcceptStmt(target, source, envName, Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // M3.3: STRING
  private Statement parseStringStmt() {
    Token startTok = p.consumeAreaB();
    List<StringStmt.SourceGroup> groups = new ArrayList<>();
    boolean valid = true;

    boolean prevInStringOperandList = p.inStringOperandList;
    p.inStringOperandList = true;
    try {
      while (!p.at(TokenType.INTO)
          && !p.at(TokenType.PERIOD)
          && !p.at(TokenType.END_STRING)
          && !p.isAtProcedureEnd()) {
        Token groupStart = p.peek();
        List<Operand> groupOps = new ArrayList<>();
        while (p.exprParser.isOperandStart(true, false)
            && !p.isIdentAt(0, "DELIMITED")
            && !p.isOverflowStart()) {
          Operand op = p.exprParser.parseOperand();
          if (op != null) {
            groupOps.add(op);
          }
        }
        if (groupOps.isEmpty()) {
          p.diagnostics.error(p.peek().span(), "Expected source operand in STRING statement");
          valid = false;
          break;
        }
        if (!p.isIdentAt(0, "DELIMITED")) {
          p.diagnostics.error(p.peek().span(), "Expected 'DELIMITED' in STRING statement");
          valid = false;
          break;
        }
        p.advance(); // DELIMITED
        p.match(TokenType.BY);
        Operand delim = null;
        if (p.isIdentAt(0, "SIZE")) {
          p.advance();
        } else if (p.exprParser.isOperandStart(true, false) && !p.isOverflowStart()) {
          delim = p.exprParser.parseOperand();
          if (delim == null) {
            valid = false;
          }
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected 'SIZE' or delimiter operand after DELIMITED BY in STRING");
          valid = false;
          break;
        }
        groups.add(
            new StringStmt.SourceGroup(groupOps, delim, Parser.span(groupStart, p.lastConsumed())));
      }
    } finally {
      p.inStringOperandList = prevInStringOperandList;
    }

    if (groups.isEmpty()) {
      if (valid) {
        p.diagnostics.error(p.peek().span(), "STRING requires at least one source group");
      }
      valid = false;
    }

    IdentifierRef intoTarget = null;
    if (!p.matchAreaBClause(TokenType.INTO)) {
      p.diagnostics.error(p.peek().span(), "Expected 'INTO' in STRING statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    if (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, false)
        && !p.isOverflowStart()) {
      intoTarget = p.exprParser.parseIdentifierRef();
    } else {
      p.diagnostics.error(
          p.peek().span(), "Expected target identifier after INTO in STRING statement");
      valid = false;
    }

    IdentifierRef pointer = null;
    if (p.matchAreaBClause(TokenType.WITH) || p.isIdentAt(0, "POINTER")) {
      if (p.lastConsumed().type() == TokenType.WITH && !p.isIdentAt(0, "POINTER")) {
        p.diagnostics.error(p.peek().span(), "Expected 'POINTER' after 'WITH' in STRING statement");
        valid = false;
      } else {
        if (p.isIdentAt(0, "POINTER")) {
          p.advance();
        }
        if (p.at(TokenType.IDENT)
            && !p.isDeferredKeywordAtCurrentPos(true, false)
            && !p.isOverflowStart()) {
          pointer = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected pointer identifier after POINTER in STRING");
          valid = false;
        }
      }
    }

    OverflowResult ov = parseOverflowClauses("STRING", TokenType.END_STRING, startTok);
    return valid
        ? new StringStmt(
            groups,
            intoTarget,
            pointer,
            ov.onOverflow(),
            ov.notOnOverflow(),
            Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // M3.3: UNSTRING
  private Statement parseUnstringStmt() {
    Token startTok = p.consumeAreaB();
    boolean valid = true;
    IdentifierRef source = null;
    if (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, false)
        && !p.isOverflowStart()) {
      source = p.exprParser.parseIdentifierRef();
    } else {
      p.diagnostics.error(p.peek().span(), "Expected source identifier after UNSTRING");
      valid = false;
    }

    List<UnstringStmt.DelimiterSpec> delimiters = new ArrayList<>();
    if (p.isIdentAt(0, "DELIMITED")) {
      p.checkAreaB(p.peek());
      p.advance(); // DELIMITED
      p.match(TokenType.BY);
      while (true) {
        Token specStart = p.peek();
        boolean isAll = p.match(TokenType.ALL);
        if (!p.exprParser.isOperandStart(true, false) || p.isOverflowStart()) {
          p.diagnostics.error(p.peek().span(), "Expected delimiter operand in UNSTRING statement");
          valid = false;
          break;
        }
        Operand val = p.exprParser.parseOperand();
        if (val != null) {
          delimiters.add(
              new UnstringStmt.DelimiterSpec(isAll, val, Parser.span(specStart, p.lastConsumed())));
        }
        if (!p.match(TokenType.OR)) {
          break;
        }
      }
    }

    if (!p.matchAreaBClause(TokenType.INTO)) {
      p.diagnostics.error(p.peek().span(), "Expected 'INTO' in UNSTRING statement");
      p.synchronizeToStatementOrPeriod();
      return null;
    }

    List<UnstringStmt.IntoTarget> intoTargets = new ArrayList<>();
    while (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, p.activeSizeErrorDepth > 0)
        && !p.isIdentAt(0, "POINTER")
        && !p.isIdentAt(0, "TALLYING")
        && !p.isOverflowStart()) {
      Token targetStart = p.peek();
      IdentifierRef target = p.exprParser.parseIdentifierRef();
      IdentifierRef delimiterIn = null;
      IdentifierRef countIn = null;
      if (p.isIdentAt(0, "DELIMITER")) {
        p.advance();
        p.match(TokenType.IN);
        if (p.at(TokenType.IDENT)
            && !p.isDeferredKeywordAtCurrentPos(true, false)
            && !p.isOverflowStart()) {
          delimiterIn = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected identifier after DELIMITER IN in UNSTRING");
          valid = false;
        }
      }
      if (p.isIdentAt(0, "COUNT")) {
        p.advance();
        p.match(TokenType.IN);
        if (p.at(TokenType.IDENT)
            && !p.isDeferredKeywordAtCurrentPos(true, false)
            && !p.isOverflowStart()) {
          countIn = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(p.peek().span(), "Expected identifier after COUNT IN in UNSTRING");
          valid = false;
        }
      }
      intoTargets.add(
          new UnstringStmt.IntoTarget(
              target, delimiterIn, countIn, Parser.span(targetStart, p.lastConsumed())));
    }
    if (intoTargets.isEmpty()) {
      p.diagnostics.error(p.peek().span(), "UNSTRING INTO requires at least one receiving target");
      valid = false;
    }

    IdentifierRef pointer = null;
    IdentifierRef tallying = null;
    boolean seenPointer = false;
    boolean seenTallying = false;
    while (true) {
      if (p.isIdentAt(0, "POINTER") || p.at(TokenType.WITH)) {
        if (p.at(TokenType.WITH) && !p.isIdentAt(1, "POINTER")) {
          if (!seenPointer) {
            p.checkAreaB(p.peek());
            p.advance(); // WITH
            p.diagnostics.error(
                p.peek().span(), "Expected 'POINTER' after 'WITH' in UNSTRING statement");
            valid = false;
            seenPointer = true;
            continue;
          }
          break;
        }
        if (seenPointer) {
          p.diagnostics.error(p.peek().span(), "Duplicate POINTER clause in UNSTRING statement");
          valid = false;
        }
        seenPointer = true;
        if (p.matchAreaBClause(TokenType.WITH)) {
          p.advance(); // POINTER
        } else {
          p.checkAreaB(p.peek());
          p.advance(); // POINTER
        }
        if (p.at(TokenType.IDENT)
            && !p.isDeferredKeywordAtCurrentPos(true, false)
            && !p.isOverflowStart()) {
          IdentifierRef ref = p.exprParser.parseIdentifierRef();
          if (pointer == null) {
            pointer = ref;
          }
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected pointer identifier after POINTER in UNSTRING");
          valid = false;
        }
      } else if (p.isIdentAt(0, "TALLYING")) {
        if (seenTallying) {
          p.diagnostics.error(p.peek().span(), "Duplicate TALLYING clause in UNSTRING statement");
          valid = false;
        }
        seenTallying = true;
        p.checkAreaB(p.peek());
        p.advance();
        p.match(TokenType.IN);
        if (p.at(TokenType.IDENT)
            && !p.isDeferredKeywordAtCurrentPos(true, false)
            && !p.isOverflowStart()) {
          IdentifierRef ref = p.exprParser.parseIdentifierRef();
          if (tallying == null) {
            tallying = ref;
          }
        } else {
          p.diagnostics.error(p.peek().span(), "Expected identifier after TALLYING IN in UNSTRING");
          valid = false;
        }
      } else {
        break;
      }
    }

    OverflowResult ov = parseOverflowClauses("UNSTRING", TokenType.END_UNSTRING, startTok);
    return valid
        ? new UnstringStmt(
            source,
            delimiters,
            intoTargets,
            pointer,
            tallying,
            ov.onOverflow(),
            ov.notOnOverflow(),
            Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  // M3.3: INSPECT
  private Statement parseInspectStmt() {
    Token startTok = p.consumeAreaB();
    boolean valid = true;
    if (!p.at(TokenType.IDENT) || p.isDeferredKeywordAtCurrentPos(true, false)) {
      p.diagnostics.error(p.peek().span(), "Expected target identifier after INSPECT");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef target = p.exprParser.parseIdentifierRef();

    if (p.isIdentAt(0, "CONVERTING")) {
      Token convStart = p.advance();
      Operand from = p.exprParser.isOperandStart(true, false) ? p.exprParser.parseOperand() : null;
      if (from == null) {
        p.diagnostics.error(
            p.peek().span(), "Expected source operand after INSPECT ... CONVERTING");
        valid = false;
      }
      if (!p.match(TokenType.TO)) {
        p.diagnostics.error(p.peek().span(), "Expected 'TO' in INSPECT CONVERTING statement");
        valid = false;
      }
      Operand to = p.exprParser.isOperandStart(true, false) ? p.exprParser.parseOperand() : null;
      if (to == null) {
        p.diagnostics.error(p.peek().span(), "Expected replacement operand after TO in INSPECT");
        valid = false;
      }
      List<InspectStmt.BoundClause> bounds = parseInspectBounds();
      return valid
          ? new InspectStmt(
              target,
              List.of(),
              List.of(),
              new InspectStmt.ConvertingClause(
                  from, to, bounds, Parser.span(convStart, p.lastConsumed())),
              Parser.span(startTok, p.lastConsumed()))
          : null;
    }

    List<InspectStmt.TallyClause> tallies = new ArrayList<>();
    if (p.isIdentAt(0, "TALLYING")) {
      p.checkAreaB(p.peek());
      p.advance(); // TALLYING
      while (p.at(TokenType.IDENT)
          && !p.isDeferredKeywordAtCurrentPos(true, p.activeSizeErrorDepth > 0)
          && !p.at(TokenType.REPLACING)) {
        Token clauseStart = p.peek();
        IdentifierRef counter = p.exprParser.parseIdentifierRef();
        if (!p.isIdentAt(0, "FOR")) {
          p.diagnostics.error(p.peek().span(), "Expected 'FOR' after counter in INSPECT TALLYING");
          valid = false;
          break;
        }
        p.advance(); // FOR
        List<InspectStmt.TallyRule> rules = new ArrayList<>();
        while (!p.at(TokenType.PERIOD)
            && !p.at(TokenType.REPLACING)
            && !p.isAtProcedureEnd()
            && !p.isStatementStart()
            && !p.at(TokenType.ELSE)
            && !p.at(TokenType.WHEN)
            && Parser.matchingVerbForTerminator(p.peek().type()) == null) {
          if (p.isIdentAt(0, "CHARACTERS")) {
            Token modeTok = p.advance();
            List<InspectStmt.BoundClause> bounds = parseInspectBounds();
            rules.add(
                new InspectStmt.TallyRule(
                    InspectStmt.TallyMode.CHARACTERS,
                    null,
                    bounds,
                    Parser.span(modeTok, p.lastConsumed())));
          } else if (p.at(TokenType.ALL) || p.isIdentAt(0, "LEADING")) {
            boolean isAll = p.at(TokenType.ALL);
            Token modeTok = p.advance();
            InspectStmt.TallyMode mode =
                isAll ? InspectStmt.TallyMode.ALL : InspectStmt.TallyMode.LEADING;
            boolean parsedPat = false;
            while (p.exprParser.isOperandStart(true, p.activeSizeErrorDepth > 0)
                && !p.isIdentAt(0, "CHARACTERS")
                && !p.isIdentAt(0, "LEADING")
                && (!parsedPat || !p.at(TokenType.ALL))
                && !isTallyCounterAhead()) {
              Operand pat = p.exprParser.parseOperand();
              if (pat == null) {
                break;
              }
              List<InspectStmt.BoundClause> bounds = parseInspectBounds();
              rules.add(
                  new InspectStmt.TallyRule(
                      mode, pat, bounds, Parser.span(modeTok, p.lastConsumed())));
              parsedPat = true;
            }
            if (!parsedPat) {
              p.diagnostics.error(
                  p.peek().span(), "Expected pattern operand in INSPECT TALLYING clause");
              valid = false;
              break;
            }
          } else {
            break;
          }
        }
        if (rules.isEmpty()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected CHARACTERS, ALL, or LEADING after FOR in INSPECT TALLYING");
          valid = false;
          break;
        }
        tallies.add(
            new InspectStmt.TallyClause(
                counter, rules, Parser.span(clauseStart, p.lastConsumed())));
      }
    }

    List<InspectStmt.ReplaceRule> replacements = new ArrayList<>();
    if (p.matchAreaBClause(TokenType.REPLACING)) {
      while (!p.at(TokenType.PERIOD)
          && !p.isAtProcedureEnd()
          && !p.isStatementStart()
          && !p.at(TokenType.ELSE)
          && !p.at(TokenType.WHEN)
          && Parser.matchingVerbForTerminator(p.peek().type()) == null) {
        if (p.isIdentAt(0, "CHARACTERS")) {
          Token modeTok = p.advance();
          if (!p.match(TokenType.BY)) {
            p.diagnostics.error(
                p.peek().span(), "Expected 'BY' after CHARACTERS in INSPECT REPLACING");
            valid = false;
            break;
          }
          Operand repl =
              p.exprParser.isOperandStart(true, false) ? p.exprParser.parseOperand() : null;
          if (repl == null) {
            p.diagnostics.error(
                p.peek().span(), "Expected replacement operand in INSPECT REPLACING");
            valid = false;
            break;
          }
          List<InspectStmt.BoundClause> bounds = parseInspectBounds();
          replacements.add(
              new InspectStmt.ReplaceRule(
                  InspectStmt.ReplaceMode.CHARACTERS,
                  null,
                  repl,
                  bounds,
                  Parser.span(modeTok, p.lastConsumed())));
        } else if (p.at(TokenType.ALL) || p.isIdentAt(0, "LEADING") || p.isIdentAt(0, "FIRST")) {
          InspectStmt.ReplaceMode mode =
              p.at(TokenType.ALL)
                  ? InspectStmt.ReplaceMode.ALL
                  : (p.isIdentAt(0, "LEADING")
                      ? InspectStmt.ReplaceMode.LEADING
                      : InspectStmt.ReplaceMode.FIRST);
          Token modeTok = p.advance();
          boolean parsedPair = false;
          while (p.exprParser.isOperandStart(true, false)
              && !p.isIdentAt(0, "CHARACTERS")
              && !p.isIdentAt(0, "LEADING")
              && !p.isIdentAt(0, "FIRST")
              && (!parsedPair || !p.at(TokenType.ALL))) {
            Operand pat = p.exprParser.parseOperand();
            if (pat == null) {
              break;
            }
            if (!p.match(TokenType.BY)) {
              p.diagnostics.error(p.peek().span(), "Expected 'BY' in INSPECT REPLACING clause");
              valid = false;
              break;
            }
            Operand repl =
                p.exprParser.isOperandStart(true, false) ? p.exprParser.parseOperand() : null;
            if (repl == null) {
              p.diagnostics.error(
                  p.peek().span(), "Expected replacement operand after BY in INSPECT REPLACING");
              valid = false;
              break;
            }
            List<InspectStmt.BoundClause> bounds = parseInspectBounds();
            replacements.add(
                new InspectStmt.ReplaceRule(
                    mode, pat, repl, bounds, Parser.span(modeTok, p.lastConsumed())));
            parsedPair = true;
          }
          if (!parsedPair) {
            p.diagnostics.error(p.peek().span(), "Expected pattern BY replacement in INSPECT");
            valid = false;
            break;
          }
        } else {
          break;
        }
      }
    }

    if (tallies.isEmpty() && replacements.isEmpty()) {
      p.diagnostics.error(
          p.peek().span(), "INSPECT requires TALLYING, REPLACING, or CONVERTING clause");
      valid = false;
    }

    return valid
        ? new InspectStmt(
            target, tallies, replacements, null, Parser.span(startTok, p.lastConsumed()))
        : null;
  }

  private List<InspectStmt.BoundClause> parseInspectBounds() {
    List<InspectStmt.BoundClause> bounds = new ArrayList<>();
    while (p.at(TokenType.BEFORE) || p.at(TokenType.AFTER)) {
      Token boundTok = p.advance();
      InspectStmt.BoundKind kind =
          boundTok.type() == TokenType.BEFORE
              ? InspectStmt.BoundKind.BEFORE
              : InspectStmt.BoundKind.AFTER;
      if (p.isIdentAt(0, "INITIAL")) {
        p.advance();
      }
      Operand delim = p.exprParser.isOperandStart(true, false) ? p.exprParser.parseOperand() : null;
      if (delim == null) {
        p.diagnostics.error(
            p.peek().span(), "Expected delimiter operand after BEFORE/AFTER in INSPECT");
        break;
      }
      bounds.add(new InspectStmt.BoundClause(kind, delim, Parser.span(boundTok, p.lastConsumed())));
    }
    return bounds;
  }

  private boolean isTallyCounterAhead() {
    if (!p.at(TokenType.IDENT)) {
      return false;
    }
    int i = p.pos + 1;
    while (i < p.tokens.size()) {
      TokenType t = p.tokens.get(i).type();
      if ((t == TokenType.OF || t == TokenType.IN)
          && i + 1 < p.tokens.size()
          && p.tokens.get(i + 1).type() == TokenType.IDENT) {
        i += 2;
      } else if (t == TokenType.LPAREN) {
        int depth = 1;
        i++;
        while (i < p.tokens.size() && depth > 0) {
          TokenType pt = p.tokens.get(i).type();
          if (pt == TokenType.LPAREN) {
            depth++;
          } else if (pt == TokenType.RPAREN) {
            depth--;
          }
          i++;
        }
      } else {
        break;
      }
    }
    return i < p.tokens.size()
        && p.tokens.get(i).type() == TokenType.IDENT
        && p.tokens.get(i).lexeme().equalsIgnoreCase("FOR");
  }

  // M3.3: SEARCH / SEARCH ALL
  private Statement parseSearchStmt() {
    Token startTok = p.consumeAreaB();
    boolean isAll = p.match(TokenType.ALL);
    boolean valid = true;
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || p.isAtEndStart()) {
      p.diagnostics.error(p.peek().span(), "Expected table identifier after SEARCH");
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef table = p.exprParser.parseIdentifierRef();

    IdentifierRef varying = null;
    if (p.matchAreaBClause(TokenType.VARYING)) {
      if (p.at(TokenType.IDENT)
          && !p.isDeferredKeywordAtCurrentPos(true, false)
          && !p.isAtEndStart()) {
        varying = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(p.peek().span(), "Expected identifier after SEARCH ... VARYING");
        valid = false;
      }
    }

    if (!p.enterNesting(startTok)) {
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    p.activeTerminators.push(TokenType.END_SEARCH);
    try {
      List<Statement> atEnd = new ArrayList<>();
      if (p.isOnAtEndStart()) {
        p.consumeAtEndHeader();
        while (!p.at(TokenType.WHEN)
            && !p.at(TokenType.END_SEARCH)
            && !p.at(TokenType.PERIOD)
            && !p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.isEnclosingScopeBoundary(TokenType.END_SEARCH)) {
          int before = p.pos;
          Statement s = parseStatement();
          if (s != null) {
            atEnd.add(s);
          }
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
      }

      List<SearchStmt.WhenClause> whenClauses = new ArrayList<>();
      while (p.at(TokenType.WHEN) && !p.atOffset(1, TokenType.OTHER)) {
        Token whenTok = p.consumeAreaB();
        Condition cond = p.exprParser.parseOrCondition();
        if (cond == null) {
          valid = false;
          p.synchronizeCondition();
        }
        List<Statement> body = new ArrayList<>();
        while (!p.at(TokenType.WHEN)
            && !p.at(TokenType.END_SEARCH)
            && !p.at(TokenType.PERIOD)
            && !p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.isEnclosingScopeBoundary(TokenType.END_SEARCH)) {
          int before = p.pos;
          Statement s = parseStatement();
          if (s != null) {
            body.add(s);
          }
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (cond != null) {
          whenClauses.add(
              new SearchStmt.WhenClause(cond, body, Parser.span(whenTok, p.lastConsumed())));
        }
      }
      if (whenClauses.isEmpty()) {
        p.diagnostics.error(p.peek().span(), "SEARCH requires at least one WHEN clause");
        valid = false;
      }
      if (p.at(TokenType.END_SEARCH)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD) && !p.isEnclosingScopeBoundary(TokenType.END_SEARCH)) {
        p.diagnostics.error(
            startTok.span(),
            "Unterminated SEARCH statement: expected 'END-SEARCH' or '.' before "
                + Parser.describeFound(p.peek()));
        if (p.isAtProcedureEnd() || p.isProcedureHeaderStart()) {
          p.unterminatedBlockAtProcedureEnd = true;
        }
      }
      return valid
          ? new SearchStmt(
              isAll, table, varying, atEnd, whenClauses, Parser.span(startTok, p.lastConsumed()))
          : null;
    } finally {
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  private record OverflowResult(List<Statement> onOverflow, List<Statement> notOnOverflow) {}

  private OverflowResult parseOverflowClauses(String verb, TokenType endToken, Token startTok) {
    if (!p.isOverflowStart()) {
      p.matchAreaBClause(endToken);
      return new OverflowResult(List.of(), List.of());
    }
    if (!p.enterNesting(startTok)) {
      p.synchronizeToPeriod();
      return new OverflowResult(List.of(), List.of());
    }
    p.activeTerminators.push(endToken);
    p.activeOverflowDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> onOverflow = new ArrayList<>();
      List<Statement> notOnOverflow = new ArrayList<>();
      boolean sawOn = false;

      if (p.isOnOverflowStart()) {
        sawOn = true;
        Token clauseStart = p.consumeOverflowHeader();
        boolean onAttempted = false;
        p.openOverflowAwaitingNot++;
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isNotOnOverflowStart()
            && !p.isEnclosingScopeBoundary(endToken)) {
          if (p.isOnOverflowStart()) {
            Token dup = p.consumeOverflowHeader();
            p.diagnostics.error(
                dup.span(), "Duplicate 'ON OVERFLOW' clause in " + verb + " statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = parseStatement();
          if (s != null) {
            onOverflow.add(s);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (onOverflow.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'ON OVERFLOW' clause requires at least one statement");
        }
      }

      if (p.isNotOnOverflowStart()) {
        if (holdingNotSlot) {
          p.openOverflowAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = p.consumeOverflowHeader();
        boolean notOnAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isEnclosingScopeBoundary(endToken)
            && !(p.isNotOnOverflowStart() && p.openOverflowAwaitingNot > 0)) {
          if (p.isOnOverflowStart()) {
            Token badOn = p.consumeOverflowHeader();
            p.diagnostics.error(
                badOn.span(),
                sawOn
                    ? "Duplicate 'ON OVERFLOW' clause in " + verb + " statement"
                    : "'ON OVERFLOW' must precede 'NOT ON OVERFLOW' in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          if (p.isNotOnOverflowStart()) {
            Token dupNot = p.consumeOverflowHeader();
            p.diagnostics.error(
                dupNot.span(), "Duplicate 'NOT ON OVERFLOW' clause in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = parseStatement();
          if (s != null) {
            notOnOverflow.add(s);
          }
          notOnAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notOnOverflow.isEmpty() && !notOnAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'NOT ON OVERFLOW' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        p.openOverflowAwaitingNot--;
        holdingNotSlot = false;
      }

      if (p.at(endToken)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(endToken)
          && !(p.isNotOnOverflowStart() && p.openOverflowAwaitingNot > 0)) {
        p.diagnostics.error(
            startTok.span(),
            "Unterminated "
                + verb
                + " statement: expected '"
                + Parser.endTokenName(endToken)
                + "' or '.' before "
                + Parser.describeFound(p.peek()));
        p.unterminatedBlockAtProcedureEnd = true;
      }

      return new OverflowResult(onOverflow, notOnOverflow);
    } finally {
      if (holdingNotSlot) {
        p.openOverflowAwaitingNot--;
      }
      p.activeOverflowDepth--;
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  // 12. SET
  private Statement parseSetStmt() {
    Token startTok = p.consumeAreaB();
    List<IdentifierRef> targets = new ArrayList<>();
    while (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, false, targets.isEmpty())) {
      targets.add(p.exprParser.parseIdentifierRef());
    }
    if (targets.isEmpty()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected target identifier after SET, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    if (p.matchAreaBClause(TokenType.TO)) {
      if (p.match(TokenType.TRUE)) {
        return new SetStmt.ToTrue(targets, Parser.span(startTok.span(), p.lastConsumed().span()));
      }
      if (p.exprParser.isRequiredOperandStart(true, false)) {
        Operand value = p.exprParser.parseOperand();
        if (value == null) {
          return null;
        }
        return new SetStmt.ToValue(
            targets, value, Parser.span(startTok.span(), p.lastConsumed().span()));
      }
      p.diagnostics.error(
          p.peek().span(),
          "Expected TRUE or value after SET ... TO, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    if (p.at(TokenType.UP) || p.at(TokenType.DOWN)) {
      boolean up = p.advance().type() == TokenType.UP;
      if (!p.matchAreaBClause(TokenType.BY)) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected BY after SET ... "
                + (up ? "UP" : "DOWN")
                + ", found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      if (p.exprParser.isRequiredOperandStart(true, false)) {
        Operand delta = p.exprParser.parseOperand();
        if (delta == null) {
          return null;
        }
        return new SetStmt.UpDownBy(
            targets, up, delta, Parser.span(startTok.span(), p.lastConsumed().span()));
      }
      p.diagnostics.error(
          p.peek().span(),
          "Expected operand after SET ... BY, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    p.diagnostics.error(
        p.peek().span(),
        "Expected TO, UP BY, or DOWN BY in SET statement, found " + Parser.describeFound(p.peek()));
    p.synchronizeToStatementOrPeriod();
    return null;
  }

  // 13. INITIALIZE
  private Statement parseInitializeStmt() {
    Token startTok = p.consumeAreaB();
    ExpressionConditionParser.TargetListResult targetResult =
        p.exprParser.parseTargetList("INITIALIZE", true, p.activeSizeErrorDepth > 0);
    boolean valid = !targetResult.targets().isEmpty();
    if (!targetResult.sawAttempt()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected target identifier after INITIALIZE, found " + Parser.describeFound(p.peek()));
    }
    List<InitializeStmt.ReplacingClause> replacing = new ArrayList<>();
    if (p.matchAreaBClause(TokenType.REPLACING)) {
      boolean parsedAny = false;
      while (true) {
        DataCategory cat = parseInitializeCategory();
        if (cat == null) {
          break;
        }
        Token catTok = p.lastConsumed();
        p.match(TokenType.DATA);
        if (!p.matchAreaBClause(TokenType.BY)) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected BY in INITIALIZE REPLACING clause, found "
                  + Parser.describeFound(p.peek()));
          valid = false;
          break;
        }
        if (p.exprParser.isRequiredOperandStart(true, p.activeSizeErrorDepth > 0)) {
          Operand val = p.exprParser.parseOperand();
          if (val != null) {
            replacing.add(
                new InitializeStmt.ReplacingClause(
                    cat, val, Parser.span(catTok.span(), val.span())));
          } else {
            valid = false;
          }
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected replacement value after BY in INITIALIZE REPLACING, found "
                  + Parser.describeFound(p.peek()));
          valid = false;
          break;
        }
        parsedAny = true;
      }
      if (!parsedAny) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected category (ALPHABETIC, ALPHANUMERIC, ALPHANUMERIC-EDITED, NUMERIC, or"
                + " NUMERIC-EDITED) after REPLACING, found "
                + Parser.describeFound(p.peek()));
        valid = false;
      }
    }
    if (!valid) {
      return null;
    }
    return new InitializeStmt(
        targetResult.targets(), replacing, Parser.span(startTok.span(), p.lastConsumed().span()));
  }

  private DataCategory parseInitializeCategory() {
    if (p.isIdentAt(0, "ALPHABETIC")) {
      p.advance();
      return DataCategory.ALPHABETIC;
    }
    if (p.isIdentAt(0, "ALPHANUMERIC")) {
      p.advance();
      return DataCategory.ALPHANUMERIC;
    }
    if (p.isIdentAt(0, "ALPHANUMERIC-EDITED")) {
      p.advance();
      return DataCategory.ALPHANUMERIC_EDITED;
    }
    if (p.isIdentAt(0, "NUMERIC")) {
      p.advance();
      return DataCategory.NUMERIC;
    }
    if (p.isIdentAt(0, "NUMERIC-EDITED")) {
      p.advance();
      return DataCategory.NUMERIC_EDITED;
    }
    return null;
  }

  // -------------------------------------------------------------------------
  // [NOT] [ON] SIZE ERROR clauses & scope boundaries
  // -------------------------------------------------------------------------

  private record SizeErrorResult(List<Statement> onSizeError, List<Statement> notOnSizeError) {
    static final SizeErrorResult EMPTY = new SizeErrorResult(List.of(), List.of());
  }

  private SizeErrorResult parseSizeErrorClauses(String verb, TokenType endToken, Token startTok) {
    if (!p.isSizeErrorStart()) {
      p.matchAreaBClause(endToken);
      return SizeErrorResult.EMPTY;
    }
    if (!p.enterNesting(p.peek())) {
      p.synchronizeToPeriod();
      return SizeErrorResult.EMPTY;
    }
    p.activeTerminators.push(endToken);
    p.activeSizeErrorDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> onSizeError = new ArrayList<>();
      List<Statement> notOnSizeError = new ArrayList<>();
      boolean sawOn = false;

      if (p.isOnSizeErrorStart()) {
        sawOn = true;
        Token clauseStart = p.consumeSizeErrorHeader();
        boolean onAttempted = false;
        p.openSizeErrorAwaitingNot++;
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isNotOnSizeErrorStart()
            && !p.isEnclosingScopeBoundary(endToken)) {
          if (p.isOnSizeErrorStart()) {
            Token dup = p.consumeSizeErrorHeader();
            p.diagnostics.error(
                dup.span(), "Duplicate 'ON SIZE ERROR' clause in " + verb + " statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            onSizeError.add(stmt);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (onSizeError.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'ON SIZE ERROR' clause requires at least one statement");
        }
      }

      if (p.isNotOnSizeErrorStart()) {
        if (holdingNotSlot) {
          p.openSizeErrorAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = p.consumeSizeErrorHeader();
        boolean notOnAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isEnclosingScopeBoundary(endToken)
            && !(p.isNotOnSizeErrorStart() && p.openSizeErrorAwaitingNot > 0)) {
          if (p.isOnSizeErrorStart()) {
            Token badOn = p.consumeSizeErrorHeader();
            p.diagnostics.error(
                badOn.span(),
                sawOn
                    ? "Duplicate 'ON SIZE ERROR' clause in " + verb + " statement"
                    : "'ON SIZE ERROR' must precede 'NOT ON SIZE ERROR' in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          if (p.isNotOnSizeErrorStart()) {
            Token dupNot = p.consumeSizeErrorHeader();
            p.diagnostics.error(
                dupNot.span(), "Duplicate 'NOT ON SIZE ERROR' clause in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            notOnSizeError.add(stmt);
          }
          notOnAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notOnSizeError.isEmpty() && !notOnAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'NOT ON SIZE ERROR' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        p.openSizeErrorAwaitingNot--;
        holdingNotSlot = false;
      }

      if (p.at(endToken)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(endToken)
          && !(p.isNotOnSizeErrorStart() && p.openSizeErrorAwaitingNot > 0)) {
        // Leave enclosing boundary unconsumed for outer scope.
        p.diagnostics.error(
            startTok.span(),
            "Unterminated "
                + verb
                + " statement: expected '"
                + Parser.endTokenName(endToken)
                + "' or '.' before "
                + Parser.describeFound(p.peek()));
        p.unterminatedBlockAtProcedureEnd = true;
      }

      return new SizeErrorResult(onSizeError, notOnSizeError);
    } finally {
      if (holdingNotSlot) {
        p.openSizeErrorAwaitingNot--;
      }
      p.activeSizeErrorDepth--;
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }
}
