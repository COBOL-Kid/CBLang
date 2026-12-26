package dev.cblang.parser;

import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallArgMode;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.CancelStmt;
import dev.cblang.ast.CloseStmt;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.ContinueStmt;
import dev.cblang.ast.DeleteStmt;
import dev.cblang.ast.EvaluateStmt;
import dev.cblang.ast.ExitKind;
import dev.cblang.ast.ExitStmt;
import dev.cblang.ast.Expr;
import dev.cblang.ast.GoToStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.IfStmt;
import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.OpenMode;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class ControlFlowFileIoParser {
  private final Parser p;

  ControlFlowFileIoParser(Parser p) {
    this.p = p;
  }

  // -------------------------------------------------------------------------
  // M2.5: Sequential File I/O statements (OPEN, CLOSE, READ, WRITE, REWRITE)
  // -------------------------------------------------------------------------

  private OpenMode parseOpenModeIfPresent() {
    if (!p.at(TokenType.IDENT)) {
      return null;
    }
    return switch (p.peek().lexeme().toUpperCase(Locale.ROOT)) {
      case "INPUT" -> OpenMode.INPUT;
      case "OUTPUT" -> OpenMode.OUTPUT;
      case "EXTEND" -> OpenMode.EXTEND;
      case "I-O" -> OpenMode.I_O;
      default -> null;
    };
  }

  Statement parseOpenStmt() {
    Token startTok = p.consumeAreaB();
    List<OpenStmt.OpenEntry> entries = new ArrayList<>();
    SourceSpan endSpan = startTok.span();

    while (!p.isAtProcedureEnd() && !p.at(TokenType.PERIOD)) {
      OpenMode mode = parseOpenModeIfPresent();
      if (mode == null) {
        break;
      }
      Token modeTok = p.advance();
      endSpan = modeTok.span();
      int countForMode = 0;
      while (p.at(TokenType.IDENT)
          && parseOpenModeIfPresent() == null
          && !p.isDeferredKeywordAtCurrentPos(true, p.activeSizeErrorDepth > 0)
          && !(p.activeAtEndDepth > 0 && p.isOnAtEndStart())) {
        Token fileTok = p.advance();
        entries.add(new OpenStmt.OpenEntry(mode, fileTok.lexeme(), fileTok.span()));
        endSpan = fileTok.span();
        countForMode++;
      }
      if (countForMode == 0) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected file name after 'OPEN "
                + modeTok.lexeme().toUpperCase(Locale.ROOT)
                + "', found "
                + Parser.describeFound(p.peek()));
      }
    }

    if (entries.isEmpty()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected INPUT, OUTPUT, EXTEND, or I-O after 'OPEN', found "
              + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    return new OpenStmt(entries, Parser.span(startTok.span(), endSpan));
  }

  Statement parseCloseStmt() {
    Token startTok = p.consumeAreaB();
    List<CloseStmt.CloseEntry> entries = new ArrayList<>();
    SourceSpan endSpan = startTok.span();

    while (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, p.activeSizeErrorDepth > 0)
        && !(p.activeAtEndDepth > 0 && p.isOnAtEndStart())) {
      Token fileTok = p.advance();
      entries.add(new CloseStmt.CloseEntry(fileTok.lexeme(), fileTok.span()));
      endSpan = fileTok.span();
      if (p.match(TokenType.WITH)) {
        endSpan = p.previous().span();
      }
      if (p.at(TokenType.NO) && p.isIdentAt(1, "REWIND")) {
        p.advance(); // NO
        endSpan = p.advance().span(); // REWIND
      } else if (p.isIdentAt(0, "LOCK")) {
        endSpan = p.advance().span();
      }
    }

    if (entries.isEmpty()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected file name after 'CLOSE', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    return new CloseStmt(entries, Parser.span(startTok.span(), endSpan));
  }

  private record AtEndResult(List<Statement> atEnd, List<Statement> notAtEnd) {
    static final AtEndResult EMPTY = new AtEndResult(List.of(), List.of());
  }

  Statement parseReadStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || (p.isIdentAt(0, "AT") && p.isIdentAt(1, "END"))
        || p.isNotAtEndStart()
        || p.isInvalidKeyStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected file name after 'READ', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = p.advance();

    boolean nextRecord = false;
    boolean previousRecord = false;
    if (p.isIdentAt(0, "NEXT") && !p.isIdentAt(1, "SENTENCE")) {
      p.advance();
      nextRecord = true;
      if (p.isIdentAt(0, "RECORD")) {
        p.advance();
      }
    } else if (p.isIdentAt(0, "PREVIOUS")) {
      p.advance();
      previousRecord = true;
      if (p.isIdentAt(0, "RECORD")) {
        p.advance();
      }
    } else if (p.isIdentAt(0, "RECORD")) {
      p.advance();
    }

    IdentifierRef intoTarget = null;
    if (p.match(TokenType.INTO)) {
      if (!p.at(TokenType.IDENT)
          || p.isDeferredKeywordAtCurrentPos(true, false)
          || (p.isIdentAt(0, "AT") && p.isIdentAt(1, "END"))
          || p.isNotAtEndStart()
          || p.isInvalidKeyStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected target identifier after 'INTO' in READ statement, found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      intoTarget = p.exprParser.parseIdentifierRef();
    }

    IdentifierRef keyRef = null;
    if (p.isIdentAt(0, "KEY")) {
      p.advance();
      p.match(TokenType.IS);
      if (!p.at(TokenType.IDENT)
          || p.isDeferredKeywordAtCurrentPos(true, false)
          || (p.isIdentAt(0, "AT") && p.isIdentAt(1, "END"))
          || p.isNotAtEndStart()
          || p.isInvalidKeyStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected key identifier after 'KEY' in READ statement, found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      keyRef = p.exprParser.parseIdentifierRef();
    }

    List<Statement> atEnd = List.of();
    List<Statement> notAtEnd = List.of();
    List<Statement> invalidKey = List.of();
    List<Statement> notInvalidKey = List.of();
    boolean deferOuterNotInvalidKey =
        (nextRecord || previousRecord)
            && p.isNotInvalidKeyStart()
            && p.openInvalidKeyAwaitingNot > 0;
    boolean deferOuterNotAtEnd =
        keyRef != null && p.isNotAtEndStart() && p.openAtEndAwaitingNot > 0;
    if (p.isInvalidKeyStart() && !deferOuterNotInvalidKey) {
      InvalidKeyResult ik = parseInvalidKeyClauses("READ", TokenType.END_READ, startTok);
      invalidKey = ik.invalidKey();
      notInvalidKey = ik.notInvalidKey();
    } else if (p.isAtEndStart() && !deferOuterNotAtEnd) {
      AtEndResult atEndResult = parseAtEndClauses(startTok);
      atEnd = atEndResult.atEnd();
      notAtEnd = atEndResult.notAtEnd();
    } else {
      p.matchAreaBClause(TokenType.END_READ);
    }

    return new ReadStmt(
        fileTok.lexeme(),
        fileTok.span(),
        nextRecord,
        previousRecord,
        intoTarget,
        keyRef,
        atEnd,
        notAtEnd,
        invalidKey,
        notInvalidKey,
        Parser.span(startTok.span(), p.previous().span()));
  }

  private record InvalidKeyResult(List<Statement> invalidKey, List<Statement> notInvalidKey) {
    static final InvalidKeyResult EMPTY = new InvalidKeyResult(List.of(), List.of());
  }

  private InvalidKeyResult parseInvalidKeyClauses(String verb, TokenType endToken, Token startTok) {
    if (!p.isInvalidKeyStart()) {
      p.matchAreaBClause(endToken);
      return InvalidKeyResult.EMPTY;
    }
    if (!p.enterNesting(p.peek())) {
      p.synchronizeToPeriod();
      return InvalidKeyResult.EMPTY;
    }
    p.activeTerminators.push(endToken);
    p.activeInvalidKeyDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> invalidKey = new ArrayList<>();
      List<Statement> notInvalidKey = new ArrayList<>();
      boolean sawInvalidKey = false;

      if (p.isOnInvalidKeyStart()) {
        sawInvalidKey = true;
        Token clauseStart = p.consumeInvalidKeyHeader();
        boolean onAttempted = false;
        p.openInvalidKeyAwaitingNot++;
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isNotInvalidKeyStart()
            && !p.isEnclosingScopeBoundary(endToken, false, true)) {
          if (p.isOnInvalidKeyStart()) {
            Token dup = p.consumeInvalidKeyHeader();
            p.diagnostics.error(
                dup.span(), "Duplicate 'INVALID KEY' clause in " + verb + " statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            invalidKey.add(stmt);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (invalidKey.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'INVALID KEY' clause requires at least one statement");
        }
      }

      if (p.isNotInvalidKeyStart()) {
        if (holdingNotSlot) {
          p.openInvalidKeyAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = p.consumeInvalidKeyHeader();
        boolean notAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(endToken)
            && !p.isEnclosingScopeBoundary(endToken, false, true)
            && !(p.isNotInvalidKeyStart() && p.openInvalidKeyAwaitingNot > 0)) {
          if (p.isOnInvalidKeyStart()) {
            Token badOn = p.consumeInvalidKeyHeader();
            p.diagnostics.error(
                badOn.span(),
                sawInvalidKey
                    ? "Duplicate 'INVALID KEY' clause in " + verb + " statement"
                    : "'INVALID KEY' must precede 'NOT INVALID KEY' in " + verb + " statement");
            notAttempted = true;
            continue;
          }
          if (p.isNotInvalidKeyStart()) {
            Token dupNot = p.consumeInvalidKeyHeader();
            p.diagnostics.error(
                dupNot.span(), "Duplicate 'NOT INVALID KEY' clause in " + verb + " statement");
            notAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            notInvalidKey.add(stmt);
          }
          notAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notInvalidKey.isEmpty() && !notAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'NOT INVALID KEY' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        p.openInvalidKeyAwaitingNot--;
        holdingNotSlot = false;
      }

      if (p.at(endToken)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(endToken, false, true)
          && !(p.isNotInvalidKeyStart() && p.openInvalidKeyAwaitingNot > 0)) {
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

      return new InvalidKeyResult(invalidKey, notInvalidKey);
    } finally {
      if (holdingNotSlot) {
        p.openInvalidKeyAwaitingNot--;
      }
      p.activeInvalidKeyDepth--;
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  private AtEndResult parseAtEndClauses(Token startTok) {
    if (!p.isAtEndStart()) {
      p.matchAreaBClause(TokenType.END_READ);
      return AtEndResult.EMPTY;
    }
    if (!p.enterNesting(p.peek())) {
      p.synchronizeToPeriod();
      return AtEndResult.EMPTY;
    }
    p.activeTerminators.push(TokenType.END_READ);
    p.activeAtEndDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> atEnd = new ArrayList<>();
      List<Statement> notAtEnd = new ArrayList<>();
      boolean sawAtEnd = false;

      if (p.isOnAtEndStart()) {
        sawAtEnd = true;
        Token clauseStart = p.consumeAtEndHeader();
        boolean onAttempted = false;
        p.openAtEndAwaitingNot++;
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_READ)
            && !p.isNotAtEndStart()
            && !p.isEnclosingScopeBoundary(TokenType.END_READ, true, false)) {
          if (p.isOnAtEndStart()) {
            Token dup = p.consumeAtEndHeader();
            p.diagnostics.error(dup.span(), "Duplicate 'AT END' clause in READ statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            atEnd.add(stmt);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (atEnd.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'AT END' clause requires at least one statement");
        }
      }

      if (p.isNotAtEndStart()) {
        if (holdingNotSlot) {
          p.openAtEndAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = p.consumeAtEndHeader();
        boolean notAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_READ)
            && !p.isEnclosingScopeBoundary(TokenType.END_READ, true, false)
            && !(p.isNotAtEndStart() && p.openAtEndAwaitingNot > 0)) {
          if (p.isOnAtEndStart()) {
            Token badOn = p.consumeAtEndHeader();
            p.diagnostics.error(
                badOn.span(),
                sawAtEnd
                    ? "Duplicate 'AT END' clause in READ statement"
                    : "'AT END' must precede 'NOT AT END' in READ statement");
            notAttempted = true;
            continue;
          }
          if (p.isNotAtEndStart()) {
            Token dupNot = p.consumeAtEndHeader();
            p.diagnostics.error(dupNot.span(), "Duplicate 'NOT AT END' clause in READ statement");
            notAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            notAtEnd.add(stmt);
          }
          notAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notAtEnd.isEmpty() && !notAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'NOT AT END' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        p.openAtEndAwaitingNot--;
        holdingNotSlot = false;
      }

      if (p.at(TokenType.END_READ)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(TokenType.END_READ, true, false)
          && !(p.isNotAtEndStart() && p.openAtEndAwaitingNot > 0)) {
        // Leave enclosing boundary unconsumed for outer scope.
        p.diagnostics.error(
            startTok.span(),
            "Unterminated READ statement: expected 'END-READ' or '.' before "
                + Parser.describeFound(p.peek()));
        p.unterminatedBlockAtProcedureEnd = true;
      }

      return new AtEndResult(atEnd, notAtEnd);
    } finally {
      if (holdingNotSlot) {
        p.openAtEndAwaitingNot--;
      }
      p.activeAtEndDepth--;
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  Statement parseWriteStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || p.isInvalidKeyStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected record name after 'WRITE', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef recordName = p.exprParser.parseIdentifierRef();

    Operand fromSource = null;
    if (p.match(TokenType.FROM)) {
      if (p.isInvalidKeyStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected source operand after 'FROM' in WRITE statement, found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      fromSource = p.exprParser.parseOperand();
      if (fromSource == null) {
        p.synchronizeToStatementOrPeriod();
        return null;
      }
    }

    WriteStmt.AdvancingClause advancing = null;
    if (p.at(TokenType.BEFORE) || p.at(TokenType.AFTER)) {
      Token posTok = p.advance();
      WriteStmt.AdvancingPosition advPos =
          posTok.type() == TokenType.BEFORE
              ? WriteStmt.AdvancingPosition.BEFORE
              : WriteStmt.AdvancingPosition.AFTER;
      p.match(TokenType.ADVANCING);
      if (p.isIdentAt(0, "PAGE")) {
        Token pageTok = p.advance();
        advancing =
            new WriteStmt.AdvancingClause(
                advPos, null, true, Parser.span(posTok.span(), pageTok.span()));
      } else {
        if (p.isInvalidKeyStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected line count or 'PAGE' after ADVANCING in WRITE statement, found "
                  + Parser.describeFound(p.peek()));
          p.synchronizeToStatementOrPeriod();
          return null;
        }
        Operand lines = p.exprParser.parseOperand();
        if (lines == null) {
          p.synchronizeToStatementOrPeriod();
          return null;
        }
        SourceSpan advEnd = lines.span();
        if (p.isIdentAt(0, "LINE") || p.isIdentAt(0, "LINES")) {
          advEnd = p.advance().span();
        }
        advancing =
            new WriteStmt.AdvancingClause(advPos, lines, false, Parser.span(posTok.span(), advEnd));
      }
    }

    InvalidKeyResult ik;
    if (advancing != null && p.isNotInvalidKeyStart() && p.openInvalidKeyAwaitingNot > 0) {
      p.matchAreaBClause(TokenType.END_WRITE);
      ik = InvalidKeyResult.EMPTY;
    } else {
      ik = parseInvalidKeyClauses("WRITE", TokenType.END_WRITE, startTok);
    }
    return new WriteStmt(
        recordName,
        fromSource,
        advancing,
        ik.invalidKey(),
        ik.notInvalidKey(),
        Parser.span(startTok.span(), p.previous().span()));
  }

  Statement parseRewriteStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || p.isInvalidKeyStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected record name after 'REWRITE', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef recordName = p.exprParser.parseIdentifierRef();

    Operand fromSource = null;
    if (p.match(TokenType.FROM)) {
      if (p.isInvalidKeyStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected source operand after 'FROM' in REWRITE statement, found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      fromSource = p.exprParser.parseOperand();
      if (fromSource == null) {
        p.synchronizeToStatementOrPeriod();
        return null;
      }
    }

    InvalidKeyResult ik = parseInvalidKeyClauses("REWRITE", TokenType.END_REWRITE, startTok);
    return new RewriteStmt(
        recordName,
        fromSource,
        ik.invalidKey(),
        ik.notInvalidKey(),
        Parser.span(startTok.span(), p.previous().span()));
  }

  Statement parseStartStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || p.isInvalidKeyStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected file name after 'START', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = p.advance();

    IdentifierRef keyRef = null;
    ComparisonOp op;
    boolean negated = false;
    if (p.isIdentAt(0, "KEY")) {
      p.advance();
      p.match(TokenType.IS);
      negated = p.match(TokenType.NOT);
      if (p.match(TokenType.EQ)) {
        op = ComparisonOp.EQ;
      } else if (p.match(TokenType.EQUAL)) {
        p.match(TokenType.TO);
        op = ComparisonOp.EQ;
      } else if (p.match(TokenType.GE)) {
        op = ComparisonOp.GE;
      } else if (p.match(TokenType.LE)) {
        op = ComparisonOp.LE;
      } else if (p.match(TokenType.GT)) {
        op = ComparisonOp.GT;
      } else if (p.match(TokenType.LT)) {
        op = ComparisonOp.LT;
      } else if (p.match(TokenType.GREATER)) {
        p.match(TokenType.THAN);
        if (p.at(TokenType.OR) && (p.atOffset(1, TokenType.EQUAL) || p.atOffset(1, TokenType.EQ))) {
          p.advance();
          p.advance();
          p.match(TokenType.TO);
          op = ComparisonOp.GE;
        } else {
          op = ComparisonOp.GT;
        }
      } else if (p.match(TokenType.LESS)) {
        p.match(TokenType.THAN);
        if (p.at(TokenType.OR) && (p.atOffset(1, TokenType.EQUAL) || p.atOffset(1, TokenType.EQ))) {
          p.advance();
          p.advance();
          p.match(TokenType.TO);
          op = ComparisonOp.LE;
        } else {
          op = ComparisonOp.LT;
        }
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected relational operator in START KEY clause, found "
                + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      if (!p.at(TokenType.IDENT)
          || p.isDeferredKeywordAtCurrentPos(true, false)
          || p.isInvalidKeyStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected key identifier in START KEY clause, found " + Parser.describeFound(p.peek()));
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      keyRef = p.exprParser.parseIdentifierRef();
    } else {
      op = ComparisonOp.EQ;
    }

    InvalidKeyResult ik = parseInvalidKeyClauses("START", TokenType.END_START, startTok);
    return new StartStmt(
        fileTok.lexeme(),
        fileTok.span(),
        keyRef,
        op,
        negated,
        ik.invalidKey(),
        ik.notInvalidKey(),
        Parser.span(startTok.span(), p.previous().span()));
  }

  Statement parseDeleteStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false)
        || p.isInvalidKeyStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected file name after 'DELETE', found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = p.advance();
    if (p.isIdentAt(0, "RECORD")) {
      p.advance();
    }
    InvalidKeyResult ik = parseInvalidKeyClauses("DELETE", TokenType.END_DELETE, startTok);
    return new DeleteStmt(
        fileTok.lexeme(),
        fileTok.span(),
        ik.invalidKey(),
        ik.notInvalidKey(),
        Parser.span(startTok.span(), p.previous().span()));
  }

  // -------------------------------------------------------------------------
  // M2.4: PERFORM, GO TO, EXIT, EVALUATE
  // -------------------------------------------------------------------------

  private ProcedureRef parseProcedureRef() {
    if (!p.isProcedureNameToken(p.peek()) || p.isDeferredKeywordAtCurrentPos(true, false, true)) {
      p.diagnostics.error(
          p.peek().span(), "Expected procedure name, found " + Parser.describeFound(p.peek()));
      return null;
    }
    Token nameTok = p.advance();
    String sectionQualifier = null;
    if (p.at(TokenType.OF) || p.at(TokenType.IN)) {
      p.advance();
      if (p.isProcedureNameToken(p.peek()) && !p.isDeferredKeywordAtCurrentPos(true, false, true)) {
        sectionQualifier = p.advance().lexeme();
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected section name after OF/IN, found " + Parser.describeFound(p.peek()));
        return null;
      }
    }
    return new ProcedureRef(
        nameTok.lexeme(), sectionQualifier, Parser.span(nameTok, p.lastConsumed()));
  }

  private int skipBalancedParensOffset(int offset) {
    int depth = 0;
    while (true) {
      TokenType t = p.peekAt(offset).type();
      if (t == TokenType.LPAREN) {
        depth++;
      } else if (t == TokenType.RPAREN) {
        depth--;
        if (depth == 0) {
          return offset + 1;
        }
      } else if (t == TokenType.EOF || t == TokenType.PERIOD) {
        return -1;
      }
      offset++;
    }
  }

  private boolean isInlineTimesAfterCurrentOperand() {
    int offset = 0;
    Token first = p.peekAt(offset);
    if (first.type() == TokenType.ZERO
        || first.type() == TokenType.ZEROS
        || first.type() == TokenType.ZEROES) {
      return p.peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (first.type() == TokenType.PLUS || first.type() == TokenType.MINUS) {
      offset++;
      first = p.peekAt(offset);
      return first.type() == TokenType.NUMBER
          && !first.precededByWhitespace()
          && p.peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (first.type() == TokenType.NUMBER) {
      return p.peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (p.isIdentAt(0, "FUNCTION") && p.atOffset(1, TokenType.IDENT)) {
      String fnName = p.peekAt(1).lexeme().toUpperCase(Locale.ROOT);
      if (Parser.KNOWN_INTRINSIC_FUNCTIONS.contains(fnName) || p.atOffset(2, TokenType.LPAREN)) {
        offset = 2;
        for (int parens = 0; parens < 2 && p.peekAt(offset).type() == TokenType.LPAREN; parens++) {
          offset = skipBalancedParensOffset(offset);
          if (offset < 0) {
            return false;
          }
        }
        return p.peekAt(offset).type() == TokenType.TIMES;
      }
    }
    if (first.type() == TokenType.IDENT) {
      offset++;
      while (true) {
        if ((p.peekAt(offset).type() == TokenType.OF || p.peekAt(offset).type() == TokenType.IN)
            && p.peekAt(offset + 1).type() == TokenType.IDENT) {
          offset += 2;
        } else if (p.peekAt(offset).type() == TokenType.LPAREN) {
          offset = skipBalancedParensOffset(offset);
          if (offset < 0) {
            return false;
          }
        } else {
          break;
        }
      }
      return p.peekAt(offset).type() == TokenType.TIMES;
    }
    return false;
  }

  private PerformStmt.PerformLoop parsePerformLoopClause() {
    if (isInlineTimesAfterCurrentOperand()) {
      Operand count = p.exprParser.parseOperand();
      p.match(TokenType.TIMES);
      return count == null ? null : new PerformStmt.PerformLoop.Times(count);
    }
    if (p.at(TokenType.WITH)
        || p.at(TokenType.TEST)
        || p.at(TokenType.UNTIL)
        || p.at(TokenType.VARYING)) {
      boolean testAfter;
      boolean hasTestClause = false;
      if (p.matchAreaBClause(TokenType.WITH) || p.at(TokenType.TEST)) {
        hasTestClause = true;
        if (!p.match(TokenType.TEST)) {
          p.diagnostics.error(p.peek().span(), "Expected 'TEST' after 'WITH' in PERFORM statement");
          return null;
        }
        if (p.match(TokenType.BEFORE)) {
          testAfter = false;
        } else if (p.match(TokenType.AFTER)) {
          testAfter = true;
        } else {
          p.diagnostics.error(
              p.peek().span(), "Expected 'BEFORE' or 'AFTER' after 'TEST' in PERFORM statement");
          return null;
        }
      } else {
        testAfter = false;
      }
      if (p.matchAreaBClause(TokenType.UNTIL)) {
        Condition cond = p.exprParser.parseOrCondition();
        return cond == null ? null : new PerformStmt.PerformLoop.Until(testAfter, cond);
      }
      if (p.matchAreaBClause(TokenType.VARYING)) {
        List<PerformStmt.VaryingClause> clauses = new ArrayList<>();
        do {
          PerformStmt.VaryingClause clause = parseVaryingClause(p.lastConsumed());
          if (clause != null) {
            clauses.add(clause);
          }
        } while (p.matchAreaBClause(TokenType.AFTER));
        return clauses.isEmpty() ? null : new PerformStmt.PerformLoop.Varying(testAfter, clauses);
      }
      if (hasTestClause) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected 'UNTIL' or 'VARYING' after TEST clause in PERFORM statement");
        return null;
      }
    }
    return new PerformStmt.PerformLoop.Once();
  }

  private PerformStmt.VaryingClause parseVaryingClause(Token clauseStart) {
    if (!p.at(TokenType.IDENT) || p.isDeferredKeywordAtCurrentPos(true, false)) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected identifier in PERFORM VARYING, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef target = p.exprParser.parseIdentifierRef();
    if (!p.match(TokenType.FROM)) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected 'FROM' in PERFORM VARYING, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Operand from = p.exprParser.parseOperand();
    if (from == null) {
      return null;
    }
    if (!p.match(TokenType.BY)) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected 'BY' in PERFORM VARYING, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Operand by = p.exprParser.parseOperand();
    if (by == null) {
      return null;
    }
    if (!p.match(TokenType.UNTIL)) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected 'UNTIL' in PERFORM VARYING, found " + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Condition until = p.exprParser.parseOrCondition();
    if (until == null) {
      return null;
    }
    return new PerformStmt.VaryingClause(
        target, from, by, until, Parser.span(clauseStart, p.lastConsumed()));
  }

  Statement parsePerformStmt() {
    Token startTok = p.consumeAreaB();
    boolean inline =
        p.at(TokenType.WITH)
            || p.at(TokenType.TEST)
            || p.at(TokenType.UNTIL)
            || p.at(TokenType.VARYING)
            || isInlineTimesAfterCurrentOperand()
            || p.isStatementStart()
            || p.at(TokenType.END_PERFORM)
            || p.at(TokenType.PERIOD);

    if (inline) {
      PerformStmt.PerformLoop loop = parsePerformLoopClause();
      if (!p.enterNesting(startTok)) {
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      p.activeTerminators.push(TokenType.END_PERFORM);
      try {
        List<Statement> body = new ArrayList<>();
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_PERFORM)
            && !p.isEnclosingScopeBoundary(TokenType.END_PERFORM)) {
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            body.add(stmt);
          }
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (p.at(TokenType.END_PERFORM)) {
          p.consumeAreaB();
        } else {
          p.diagnostics.error(
              startTok.span(),
              "Unterminated inline PERFORM statement: expected 'END-PERFORM' before "
                  + Parser.describeFound(p.peek()));
          if (p.isAtProcedureEnd() || p.isProcedureHeaderStart()) {
            p.unterminatedBlockAtProcedureEnd = true;
          }
        }
        return loop != null
            ? new PerformStmt(null, null, loop, body, Parser.span(startTok, p.lastConsumed()))
            : null;
      } finally {
        p.activeTerminators.pop();
        p.nestingDepth--;
      }
    }

    ProcedureRef target = parseProcedureRef();
    if (target == null) {
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    ProcedureRef thruTarget = null;
    if (p.match(TokenType.THRU) || p.match(TokenType.THROUGH)) {
      thruTarget = parseProcedureRef();
      if (thruTarget == null) {
        p.synchronizeToStatementOrPeriod();
        return null;
      }
    }
    PerformStmt.PerformLoop loop = parsePerformLoopClause();
    if (loop == null) {
      return null;
    }
    return new PerformStmt(
        target, thruTarget, loop, List.of(), Parser.span(startTok, p.lastConsumed()));
  }

  Statement parseGoToStmt() {
    Token startTok = p.consumeAreaB(); // GO
    p.advance(); // TO
    List<ProcedureRef> targets = new ArrayList<>();
    while (p.isProcedureNameToken(p.peek())
        && !p.isIdentAt(0, "DEPENDING")
        && !p.isDeferredKeywordAtCurrentPos(true, p.activeSizeErrorDepth > 0, targets.isEmpty())) {
      ProcedureRef ref = parseProcedureRef();
      if (ref == null) {
        break;
      }
      targets.add(ref);
    }
    IdentifierRef dependingOn = null;
    if (p.isIdentAt(0, "DEPENDING")) {
      p.advance(); // DEPENDING
      if (p.isIdentAt(0, "ON")) {
        p.advance(); // optional ON
      }
      if (p.exprParser.isRequiredIdentifierStart(true, false)) {
        dependingOn = p.exprParser.parseIdentifierRef();
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected identifier after 'DEPENDING ON' in GO TO, found "
                + Parser.describeFound(p.peek()));
        return null;
      }
    }
    if (targets.isEmpty()) {
      p.diagnostics.error(p.peek().span(), "GO TO requires at least one procedure target");
      return null;
    }
    if (dependingOn == null && targets.size() > 1) {
      p.diagnostics.error(
          targets.get(1).span(),
          "Unconditional GO TO allows only one target (missing 'DEPENDING ON'?)");
      return null;
    }
    return new GoToStmt(targets, dependingOn, Parser.span(startTok, p.lastConsumed()));
  }

  Statement parseExitStmt() {
    Token startTok = p.consumeAreaB();
    if (p.match(TokenType.PERFORM)) {
      if (p.isIdentAt(0, "CYCLE")) {
        p.advance();
        return new ExitStmt(ExitKind.PERFORM_CYCLE, Parser.span(startTok, p.lastConsumed()));
      }
      return new ExitStmt(ExitKind.PERFORM, Parser.span(startTok, p.lastConsumed()));
    }
    if (p.isIdentAt(0, "PARAGRAPH")) {
      p.advance();
      return new ExitStmt(ExitKind.PARAGRAPH, Parser.span(startTok, p.lastConsumed()));
    }
    if (p.match(TokenType.SECTION)) {
      return new ExitStmt(ExitKind.SECTION, Parser.span(startTok, p.lastConsumed()));
    }
    if (p.isIdentAt(0, "PROGRAM")) {
      p.advance();
      return new ExitStmt(ExitKind.PROGRAM, Parser.span(startTok, p.lastConsumed()));
    }
    return new ExitStmt(ExitKind.PARAGRAPH_NOP, startTok.span());
  }

  Statement parseEvaluateStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.enterNesting(startTok)) {
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    p.activeTerminators.push(TokenType.END_EVALUATE);
    try {
      List<EvaluateStmt.EvaluateSubject> subjects = new ArrayList<>();
      do {
        EvaluateStmt.EvaluateSubject subj = parseEvaluateSubject();
        if (subj != null) {
          subjects.add(subj);
        }
      } while (p.match(TokenType.ALSO));

      List<EvaluateStmt.WhenBranch> whenBranches = new ArrayList<>();
      List<Statement> whenOther = new ArrayList<>();
      boolean seenWhenOther = false;

      while (p.at(TokenType.WHEN)) {
        if (p.atOffset(1, TokenType.OTHER)) {
          Token whenTok = p.consumeAreaB();
          p.advance(); // OTHER
          if (seenWhenOther) {
            p.diagnostics.error(
                whenTok.span(), "Duplicate 'WHEN OTHER' clause in EVALUATE statement");
          }
          seenWhenOther = true;
          List<Statement> otherBody = new ArrayList<>();
          while (!p.isAtProcedureEnd()
              && !p.isProcedureHeaderStart()
              && !p.at(TokenType.PERIOD)
              && !p.at(TokenType.WHEN)
              && !p.at(TokenType.END_EVALUATE)
              && !p.isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
            int before = p.pos;
            Statement stmt = p.stmtParser.parseStatement();
            if (stmt != null) {
              otherBody.add(stmt);
            }
            if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
              p.advance();
            }
          }
          if (whenOther.isEmpty()) {
            whenOther.addAll(otherBody);
          }
        } else {
          Token firstWhenTok = p.peek();
          if (seenWhenOther) {
            p.diagnostics.error(
                firstWhenTok.span(), "'WHEN OTHER' must be the last WHEN clause in EVALUATE");
          }
          List<List<EvaluateStmt.EvaluateObject>> tuples = new ArrayList<>();
          while (p.at(TokenType.WHEN) && !p.atOffset(1, TokenType.OTHER)) {
            p.consumeAreaB(); // WHEN
            List<EvaluateStmt.EvaluateObject> tuple = new ArrayList<>();
            do {
              EvaluateStmt.EvaluateObject obj = parseEvaluateObject();
              if (obj != null) {
                tuple.add(obj);
              }
            } while (p.match(TokenType.ALSO));
            if (!tuple.isEmpty()) {
              tuples.add(tuple);
            }
          }
          List<Statement> branchBody = new ArrayList<>();
          while (!p.isAtProcedureEnd()
              && !p.isProcedureHeaderStart()
              && !p.at(TokenType.PERIOD)
              && !p.at(TokenType.WHEN)
              && !p.at(TokenType.END_EVALUATE)
              && !p.isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
            int before = p.pos;
            Statement stmt = p.stmtParser.parseStatement();
            if (stmt != null) {
              branchBody.add(stmt);
            }
            if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
              p.advance();
            }
          }
          if (!tuples.isEmpty()) {
            whenBranches.add(
                new EvaluateStmt.WhenBranch(
                    tuples, branchBody, Parser.span(firstWhenTok, p.lastConsumed())));
          }
        }
      }

      if (p.at(TokenType.END_EVALUATE)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD) && !p.isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
        // Leave enclosing boundary unconsumed for outer scope or sentence terminator.
        p.diagnostics.error(
            startTok.span(),
            "Unterminated EVALUATE statement: expected 'END-EVALUATE' or '.' before "
                + Parser.describeFound(p.peek()));
        if (p.isAtProcedureEnd() || p.isProcedureHeaderStart()) {
          p.unterminatedBlockAtProcedureEnd = true;
        }
      }

      return subjects.isEmpty()
          ? null
          : new EvaluateStmt(
              subjects, whenBranches, whenOther, Parser.span(startTok, p.lastConsumed()));
    } finally {
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  private ExpressionConditionParser.ExprOrCondition parseEvalPrimaryExprOrCondition() {
    if (p.at(TokenType.LPAREN)) {
      ExpressionConditionParser.ExprOrCondition res = p.exprParser.parseParenExprOrCondition();
      if (res == null) {
        return null;
      }
      if (res instanceof ExpressionConditionParser.JustCondition) {
        return res;
      }
      Expr fullExpr = p.exprParser.parseExprTail(((ExpressionConditionParser.JustExpr) res).expr());
      if (fullExpr == null) {
        return null;
      }
      if (p.exprParser.isConditionTailStart()) {
        Condition cond = p.exprParser.parseConditionTail(fullExpr);
        return cond == null ? null : new ExpressionConditionParser.JustCondition(cond);
      }
      return new ExpressionConditionParser.JustExpr(fullExpr);
    }
    Expr expr = p.exprParser.parseExpr();
    if (expr == null) {
      return null;
    }
    if (p.exprParser.isConditionTailStart()) {
      Condition cond = p.exprParser.parseConditionTail(expr);
      return cond == null ? null : new ExpressionConditionParser.JustCondition(cond);
    }
    return new ExpressionConditionParser.JustExpr(expr);
  }

  private EvaluateStmt.EvaluateSubject parseEvaluateSubject() {
    Parser.AbbrevContext savedAbbrev = p.abbrevContext;
    p.abbrevContext = null;
    try {
      if (p.at(TokenType.TRUE)) {
        return new EvaluateStmt.EvaluateSubject.True(p.advance().span());
      }
      if (p.at(TokenType.FALSE)) {
        return new EvaluateStmt.EvaluateSubject.False(p.advance().span());
      }
      if (p.at(TokenType.NOT)) {
        Condition cond = p.exprParser.parseOrCondition();
        return cond == null
            ? null
            : new EvaluateStmt.EvaluateSubject.ConditionSubject(cond, cond.span());
      }
      ExpressionConditionParser.ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
      if (eoc == null) {
        return null;
      }
      if (eoc instanceof ExpressionConditionParser.JustCondition(Condition c)) {
        Condition full = p.exprParser.parseOrTail(p.exprParser.parseAndTail(c));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateSubject.ConditionSubject(full, full.span());
      }
      Expr expr = ((ExpressionConditionParser.JustExpr) eoc).expr();
      if ((p.at(TokenType.AND) || p.at(TokenType.OR))
          && expr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        p.lastCondHeight = 0;
        Condition full =
            p.exprParser.parseOrTail(p.exprParser.parseAndTail(new ConditionNameCondition(ref, s)));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateSubject.ConditionSubject(full, full.span());
      }
      return new EvaluateStmt.EvaluateSubject.ExprSubject(expr, expr.span());
    } finally {
      p.abbrevContext = savedAbbrev;
    }
  }

  private EvaluateStmt.EvaluateObject parseEvaluateObject() {
    Parser.AbbrevContext savedAbbrev = p.abbrevContext;
    p.abbrevContext = null;
    try {
      if (p.at(TokenType.ANY)) {
        return new EvaluateStmt.EvaluateObject.Any(p.advance().span());
      }
      if (p.at(TokenType.TRUE)) {
        return new EvaluateStmt.EvaluateObject.True(p.advance().span());
      }
      if (p.at(TokenType.FALSE)) {
        return new EvaluateStmt.EvaluateObject.False(p.advance().span());
      }
      if (p.at(TokenType.NOT)) {
        Token notTok = p.advance();
        if (p.at(TokenType.NOT)) {
          Condition inner = p.exprParser.parseNotCondition();
          if (inner == null) {
            return null;
          }
          Condition negated = new NotCondition(inner, Parser.span(notTok.span(), inner.span()));
          Condition full = p.exprParser.parseOrTail(p.exprParser.parseAndTail(negated));
          return full == null
              ? null
              : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
        }
        ExpressionConditionParser.ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
        if (eoc == null) {
          return null;
        }
        if (eoc instanceof ExpressionConditionParser.JustCondition(Condition c)) {
          Condition negated = new NotCondition(c, Parser.span(notTok.span(), c.span()));
          Condition full = p.exprParser.parseOrTail(p.exprParser.parseAndTail(negated));
          return full == null
              ? null
              : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
        }
        Expr low = ((ExpressionConditionParser.JustExpr) eoc).expr();
        if ((p.at(TokenType.AND) || p.at(TokenType.OR))
            && low instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
          p.lastCondHeight = 0;
          Condition negated =
              new NotCondition(new ConditionNameCondition(ref, s), Parser.span(notTok.span(), s));
          Condition full = p.exprParser.parseOrTail(p.exprParser.parseAndTail(negated));
          return full == null
              ? null
              : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
        }
        Expr high = null;
        if (p.match(TokenType.THRU) || p.match(TokenType.THROUGH)) {
          high = p.exprParser.parseExpr();
          if (high == null) {
            return null;
          }
        }
        return new EvaluateStmt.EvaluateObject.ExprObj(
            true, low, high, Parser.span(notTok.span(), high != null ? high.span() : low.span()));
      }

      ExpressionConditionParser.ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
      if (eoc == null) {
        return null;
      }
      if (eoc instanceof ExpressionConditionParser.JustCondition(Condition c)) {
        Condition full = p.exprParser.parseOrTail(p.exprParser.parseAndTail(c));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
      }
      Expr low = ((ExpressionConditionParser.JustExpr) eoc).expr();
      if ((p.at(TokenType.AND) || p.at(TokenType.OR))
          && low instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        p.lastCondHeight = 0;
        Condition full =
            p.exprParser.parseOrTail(p.exprParser.parseAndTail(new ConditionNameCondition(ref, s)));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
      }
      Expr high = null;
      if (p.match(TokenType.THRU) || p.match(TokenType.THROUGH)) {
        high = p.exprParser.parseExpr();
        if (high == null) {
          return null;
        }
      }
      return new EvaluateStmt.EvaluateObject.ExprObj(
          false, low, high, Parser.span(low.span(), high != null ? high.span() : low.span()));
    } finally {
      p.abbrevContext = savedAbbrev;
    }
  }

  // 8. IF / ELSE / END-IF & period-scoped nesting
  Statement parseIfStmt() {
    Token ifTok = p.consumeAreaB();
    if (!p.enterNesting(ifTok)) {
      p.synchronizeToPeriod();
      return null;
    }
    p.activeTerminators.push(TokenType.END_IF);
    try {
      Condition cond = p.exprParser.parseOrCondition();
      if (cond == null) {
        p.synchronizeCondition();
      }
      p.matchAreaBClause(TokenType.THEN);

      List<Statement> thenBranch = new ArrayList<>();
      List<Statement> elseBranch = new ArrayList<>();
      boolean thenAttempted = false;
      boolean holdingSlot = true;
      p.openIfsWithoutElse++;
      try {
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.ELSE)
            && !p.at(TokenType.END_IF)
            && !p.isEnclosingScopeBoundary(TokenType.END_IF)) {
          int before = p.pos;
          Statement stmt = p.stmtParser.parseStatement();
          if (stmt != null) {
            thenBranch.add(stmt);
          }
          thenAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (thenBranch.isEmpty() && !thenAttempted) {
          p.diagnostics.error(
              p.peek().span(), "IF statement requires at least one statement in the THEN branch");
        }

        if (p.at(TokenType.ELSE)) {
          p.openIfsWithoutElse--;
          holdingSlot = false;
          Token elseTok = p.consumeAreaB();
          boolean elseAttempted = false;
          // Stop before an ELSE that belongs to an enclosing IF still lacking an ELSE.
          while (!p.isAtProcedureEnd()
              && !p.isProcedureHeaderStart()
              && !p.at(TokenType.PERIOD)
              && !p.at(TokenType.END_IF)
              && !p.isEnclosingScopeBoundary(TokenType.END_IF)
              && !(p.at(TokenType.ELSE) && p.openIfsWithoutElse > 0)) {
            if (p.at(TokenType.ELSE)) {
              Token dupElse = p.advance();
              p.diagnostics.error(dupElse.span(), "Duplicate 'ELSE' clause in IF statement");
              elseAttempted = true;
              continue;
            }
            int before = p.pos;
            Statement stmt = p.stmtParser.parseStatement();
            if (stmt != null) {
              elseBranch.add(stmt);
            }
            elseAttempted = true;
            if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
              p.advance();
            }
          }
          if (elseBranch.isEmpty() && !elseAttempted) {
            p.diagnostics.error(elseTok.span(), "ELSE branch requires at least one statement");
          }
        }

        if (holdingSlot) {
          p.openIfsWithoutElse--;
          holdingSlot = false;
        }

        if (p.at(TokenType.END_IF)) {
          p.consumeAreaB();
        } else if (!p.at(TokenType.PERIOD)
            && !p.at(TokenType.ELSE)
            && !p.isEnclosingScopeBoundary(TokenType.END_IF)) {
          // Leave PERIOD / enclosing ELSE / outer terminator unconsumed for outer scope.
          p.diagnostics.error(
              ifTok.span(),
              "Unterminated IF statement: expected 'END-IF' or '.' before "
                  + Parser.describeFound(p.peek()));
          p.unterminatedBlockAtProcedureEnd = true;
        }
      } finally {
        if (holdingSlot) {
          p.openIfsWithoutElse--;
        }
      }

      if (cond == null) {
        return null;
      }
      return new IfStmt(cond, thenBranch, elseBranch, Parser.span(ifTok, p.lastConsumed()));
    } finally {
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  // 9. STOP RUN / GOBACK
  Statement parseStopRunStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.match(TokenType.RUN)) {
      p.diagnostics.error(
          p.peek().span(), "Expected 'RUN' after 'STOP', found " + Parser.describeFound(p.peek()));
      if (p.at(TokenType.STRING) || p.at(TokenType.NUMBER)) {
        p.advance();
      }
      return null;
    }
    Operand returning = parseOptionalReturning();
    return new StopRunStmt(returning, false, Parser.span(startTok, p.lastConsumed()));
  }

  Statement parseGobackStmt() {
    Token startTok = p.consumeAreaB();
    Operand returning = parseOptionalReturning();
    return new StopRunStmt(returning, true, Parser.span(startTok, p.lastConsumed()));
  }

  private Operand parseOptionalReturning() {
    if (!p.isIdentAt(0, "RETURNING")) {
      return null;
    }
    p.checkAreaB(p.peek());
    p.advance(); // RETURNING
    if (p.exprParser.isRequiredOperandStart(true, p.activeSizeErrorDepth > 0)) {
      return p.exprParser.parseOperand();
    }
    p.diagnostics.error(p.peek().span(), "Expected operand after RETURNING");
    return null;
  }

  // 10. CONTINUE
  Statement parseContinueStmt() {
    Token startTok = p.consumeAreaB();
    return new ContinueStmt(startTok.span());
  }

  private record ExceptionResult(List<Statement> onException, List<Statement> notOnException) {}

  Statement parseInvokeStmt() {
    Token startTok = p.consumeAreaB();
    if (!p.at(TokenType.IDENT)
        || p.isDeferredKeywordAtCurrentPos(true, false, true)
        || p.isExceptionStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected class name or object reference after INVOKE, found "
              + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef target = p.exprParser.parseIdentifierRef();
    if (!p.at(TokenType.STRING)) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected method name string literal (or \"NEW\") in INVOKE statement, found "
              + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    Token methodTok = p.advance();
    String methodName = methodTok.lexeme();
    if (methodName.isBlank()) {
      p.diagnostics.error(
          methodTok.span(), "Method name in INVOKE statement must not be empty or blank");
    }

    List<InvokeStmt.UsingArg> arguments = new ArrayList<>();
    if (p.isIdentAt(0, "USING")) {
      p.checkAreaB(p.peek());
      Token usingTok = p.advance();
      InvokeStmt.PassingMode currentMode = InvokeStmt.PassingMode.BY_VALUE;
      while (!p.at(TokenType.EOF)
          && !p.at(TokenType.PERIOD)
          && !p.at(TokenType.END_INVOKE)
          && !p.isIdentAt(0, "RETURNING")
          && !p.isExceptionStart()
          && !p.isAtProcedureEnd()
          && !p.isEnclosingScopeBoundary(TokenType.END_INVOKE)
          && !p.isStatementStart()
          && Parser.matchingVerbForTerminator(p.peek().type()) == null) {
        Token argStart = p.peek();
        if (p.match(TokenType.BY)) {
          if (p.match(TokenType.VALUE)) {
            currentMode = InvokeStmt.PassingMode.BY_VALUE;
          } else if (p.isIdentAt(0, "REFERENCE")) {
            p.advance();
            currentMode = InvokeStmt.PassingMode.BY_REFERENCE;
          } else if (p.isIdentAt(0, "CONTENT")) {
            p.advance();
            currentMode = InvokeStmt.PassingMode.BY_CONTENT;
          } else {
            p.diagnostics.error(
                p.peek().span(),
                "Expected VALUE, REFERENCE, or CONTENT after BY in INVOKE USING, found "
                    + Parser.describeFound(p.peek()));
            break;
          }
        } else if (p.match(TokenType.VALUE)) {
          currentMode = InvokeStmt.PassingMode.BY_VALUE;
        } else if (p.isIdentAt(0, "REFERENCE") && isBareInvokeModeModifier()) {
          p.advance();
          currentMode = InvokeStmt.PassingMode.BY_REFERENCE;
        } else if (p.isIdentAt(0, "CONTENT") && isBareInvokeModeModifier()) {
          p.advance();
          currentMode = InvokeStmt.PassingMode.BY_CONTENT;
        }
        if (!p.exprParser.isRequiredOperandStart(true, false) || p.isExceptionStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected argument operand in INVOKE USING, found " + Parser.describeFound(p.peek()));
          break;
        }
        Operand arg = p.exprParser.parseOperand();
        if (arg == null) {
          break;
        }
        arguments.add(
            new InvokeStmt.UsingArg(currentMode, arg, Parser.span(argStart.span(), arg.span())));
      }
      if (arguments.isEmpty()) {
        p.diagnostics.error(
            usingTok.span(), "Expected at least one argument after USING in INVOKE statement");
      }
    }

    IdentifierRef returningTarget = null;
    if (p.isIdentAt(0, "RETURNING")) {
      p.checkAreaB(p.peek());
      p.advance();
      if (!p.at(TokenType.IDENT)
          || p.isDeferredKeywordAtCurrentPos(true, false, true)
          || p.isExceptionStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected target identifier after RETURNING in INVOKE statement, found "
                + Parser.describeFound(p.peek()));
        if (!p.at(TokenType.PERIOD)
            && !p.at(TokenType.EOF)
            && !p.at(TokenType.END_INVOKE)
            && !p.isExceptionStart()
            && !p.isStatementStart()) {
          p.advance();
        }
      } else {
        returningTarget = p.exprParser.parseIdentifierRef();
      }
    }

    ExceptionResult ex = parseExceptionClauses(startTok);
    return new InvokeStmt(
        target,
        methodName,
        methodTok.span(),
        arguments,
        returningTarget,
        ex.onException(),
        ex.notOnException(),
        Parser.span(startTok.span(), p.lastConsumed().span()));
  }

  private boolean isBareInvokeModeModifier() {
    Token next = p.peekAt(1);
    return switch (next.type()) {
      case OF, IN, LPAREN, PERIOD, EOF, END_INVOKE -> false;
      case NUMBER,
          STRING,
          SPACE,
          SPACES,
          ZERO,
          ZEROS,
          ZEROES,
          HIGH_VALUE,
          HIGH_VALUES,
          LOW_VALUE,
          LOW_VALUES,
          QUOTE,
          QUOTES,
          NULL,
          NULLS,
          ALL,
          PLUS,
          MINUS ->
          true;
      case IDENT ->
          !p.isIdentAt(1, "RETURNING") && !p.isExceptionStartAt(1) && !p.isStatementStartAt(1);
      default -> false;
    };
  }

  private ExceptionResult parseExceptionClauses(Token startTok) {
    if (!p.isExceptionStart()) {
      p.matchAreaBClause(TokenType.END_INVOKE);
      return new ExceptionResult(List.of(), List.of());
    }
    if (!p.enterNesting(startTok)) {
      p.synchronizeToPeriod();
      return new ExceptionResult(List.of(), List.of());
    }
    p.activeTerminators.push(TokenType.END_INVOKE);
    p.activeExceptionDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> onException = new ArrayList<>();
      List<Statement> notOnException = new ArrayList<>();
      boolean sawOn = false;

      if (p.isOnExceptionStart()) {
        sawOn = true;
        Token clauseStart = p.consumeExceptionHeader();
        boolean onAttempted = false;
        p.openExceptionAwaitingNot++;
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_INVOKE)
            && !p.isNotOnExceptionStart()
            && !p.isEnclosingScopeBoundary(TokenType.END_INVOKE)) {
          if (p.isOnExceptionStart()) {
            Token dup = p.consumeExceptionHeader();
            p.diagnostics.error(dup.span(), "Duplicate 'ON EXCEPTION' clause in INVOKE statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = p.stmtParser.parseStatement();
          if (s != null) {
            onException.add(s);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (onException.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'ON EXCEPTION' clause requires at least one statement");
        }
      }

      if (p.isNotOnExceptionStart()) {
        if (holdingNotSlot) {
          p.openExceptionAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = p.consumeExceptionHeader();
        boolean notOnAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_INVOKE)
            && !p.isEnclosingScopeBoundary(TokenType.END_INVOKE)
            && !(p.isNotOnExceptionStart() && p.openExceptionAwaitingNot > 0)) {
          if (p.isOnExceptionStart()) {
            Token badOn = p.consumeExceptionHeader();
            p.diagnostics.error(
                badOn.span(),
                sawOn
                    ? "Duplicate 'ON EXCEPTION' clause in INVOKE statement"
                    : "'ON EXCEPTION' must precede 'NOT ON EXCEPTION' in INVOKE statement");
            notOnAttempted = true;
            continue;
          }
          if (p.isNotOnExceptionStart()) {
            Token dupNot = p.consumeExceptionHeader();
            p.diagnostics.error(
                dupNot.span(), "Duplicate 'NOT ON EXCEPTION' clause in INVOKE statement");
            notOnAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = p.stmtParser.parseStatement();
          if (s != null) {
            notOnException.add(s);
          }
          notOnAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notOnException.isEmpty() && !notOnAttempted) {
          p.diagnostics.error(
              clauseStart.span(), "'NOT ON EXCEPTION' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        p.openExceptionAwaitingNot--;
        holdingNotSlot = false;
      }

      if (p.at(TokenType.END_INVOKE)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(TokenType.END_INVOKE)
          && !(p.isNotOnExceptionStart() && p.openExceptionAwaitingNot > 0)) {
        p.diagnostics.error(
            startTok.span(),
            "Unterminated INVOKE statement: expected 'END-INVOKE' or '.' before "
                + Parser.describeFound(p.peek()));
        p.unterminatedBlockAtProcedureEnd = true;
      }

      return new ExceptionResult(onException, notOnException);
    } finally {
      if (holdingNotSlot) {
        p.openExceptionAwaitingNot--;
      }
      p.activeExceptionDepth--;
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }

  Statement parseCancelStmt() {
    Token startTok = p.consumeAreaB();
    Operand target;
    if (p.at(TokenType.STRING)) {
      Token tok = p.advance();
      target = new StringLiteral(tok.lexeme(), tok.span());
    } else if (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, false, true)
        && !p.isExceptionStart()
        && !p.isOverflowStart()
        && !p.isAtEndStart()
        && !p.isInvalidKeyStart()
        && !p.isStatementStart()) {
      target = p.exprParser.parseIdentifierRef();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected program name literal or identifier after CANCEL, found "
              + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }
    return new CancelStmt(target, Parser.span(startTok.span(), p.lastConsumed().span()));
  }

  Statement parseCallStmt() {
    Token startTok = p.consumeAreaB();
    Operand target;
    if (p.at(TokenType.STRING)) {
      Token tok = p.advance();
      if (tok.lexeme().isBlank()) {
        p.diagnostics.error(
            tok.span(), "Program name in CALL statement must not be empty or blank");
      }
      target = new StringLiteral(tok.lexeme(), tok.span());
    } else if (p.at(TokenType.IDENT)
        && !p.isDeferredKeywordAtCurrentPos(true, false, true)
        && !p.isExceptionStart()
        && !p.isOverflowStart()) {
      target = p.exprParser.parseIdentifierRef();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected program name literal or identifier after CALL, found "
              + Parser.describeFound(p.peek()));
      p.synchronizeToStatementOrPeriod();
      return null;
    }

    List<CallArg> arguments = new ArrayList<>();
    if (p.isIdentAt(0, "USING")) {
      p.checkAreaB(p.peek());
      Token usingTok = p.advance();
      CallArgMode currentMode = CallArgMode.REFERENCE;
      while (!p.at(TokenType.EOF)
          && !p.at(TokenType.PERIOD)
          && !p.at(TokenType.END_CALL)
          && !p.isIdentAt(0, "RETURNING")
          && !p.at(TokenType.GIVING)
          && !p.isExceptionStart()
          && !p.isOverflowStart()
          && !p.isAtProcedureEnd()
          && !p.isEnclosingScopeBoundary(TokenType.END_CALL)
          && !p.isStatementStart()
          && Parser.matchingVerbForTerminator(p.peek().type()) == null) {
        Token argStart = p.peek();
        if (p.match(TokenType.BY)) {
          if (p.match(TokenType.VALUE)) {
            currentMode = CallArgMode.VALUE;
          } else if (p.isIdentAt(0, "REFERENCE")) {
            p.advance();
            currentMode = CallArgMode.REFERENCE;
          } else if (p.isIdentAt(0, "CONTENT")) {
            p.advance();
            currentMode = CallArgMode.CONTENT;
          } else {
            p.diagnostics.error(
                p.peek().span(),
                "Expected REFERENCE, CONTENT, or VALUE after BY in CALL USING, found "
                    + Parser.describeFound(p.peek()));
            break;
          }
        } else if (p.match(TokenType.VALUE)) {
          currentMode = CallArgMode.VALUE;
        } else if (p.isIdentAt(0, "REFERENCE") && isBareCallModeModifier()) {
          p.advance();
          currentMode = CallArgMode.REFERENCE;
        } else if (p.isIdentAt(0, "CONTENT") && isBareCallModeModifier()) {
          p.advance();
          currentMode = CallArgMode.CONTENT;
        }

        if (p.isIdentAt(0, "OMITTED")) {
          Token omTok = p.advance();
          if (currentMode == CallArgMode.VALUE) {
            p.diagnostics.error(
                omTok.span(), "OMITTED cannot be passed BY VALUE in CALL statement");
          }
          arguments.add(CallArg.omitted(currentMode, Parser.span(argStart.span(), omTok.span())));
          continue;
        }
        if (currentMode == CallArgMode.VALUE) {
          if (p.isIdentAt(0, "RETURNING")
              || p.isDivisionOrEndProgramStart()
              || p.isExceptionStart()
              || p.isOverflowStart()
              || (!p.at(TokenType.LPAREN)
                  && !p.at(TokenType.PLUS)
                  && !p.at(TokenType.MINUS)
                  && !p.exprParser.isRequiredOperandStart(true, false))) {
            p.diagnostics.error(
                p.peek().span(),
                "Expected argument expression or operand in CALL USING BY VALUE, found "
                    + Parser.describeFound(p.peek()));
            break;
          }
          Expr expr = p.exprParser.parseExpr();
          if (expr == null) {
            break;
          }
          arguments.add(
              CallArg.ofExpr(expr, currentMode, Parser.span(argStart.span(), expr.span())));
          continue;
        }
        if (p.isIdentAt(0, "RETURNING")
            || p.isDivisionOrEndProgramStart()
            || !p.exprParser.isRequiredOperandStart(true, false)
            || p.isExceptionStart()
            || p.isOverflowStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected argument operand or OMITTED in CALL USING, found "
                  + Parser.describeFound(p.peek()));
          break;
        }
        Operand arg = p.exprParser.parseOperand();
        if (arg == null) {
          break;
        }
        arguments.add(
            new CallArg(arg, currentMode, false, Parser.span(argStart.span(), arg.span())));
      }
      if (arguments.isEmpty()) {
        p.diagnostics.error(
            usingTok.span(), "Expected at least one argument after USING in CALL statement");
      }
    }

    IdentifierRef returningTarget = null;
    if (p.isIdentAt(0, "RETURNING") || p.at(TokenType.GIVING)) {
      p.checkAreaB(p.peek());
      Token retKw = p.advance();
      if (!p.at(TokenType.IDENT)
          || p.isDeferredKeywordAtCurrentPos(true, false, true)
          || p.isExceptionStart()
          || p.isOverflowStart()) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected target identifier after "
                + retKw.lexeme().toUpperCase(java.util.Locale.ROOT)
                + " in CALL statement, found "
                + Parser.describeFound(p.peek()));
        if (!p.at(TokenType.PERIOD)
            && !p.at(TokenType.EOF)
            && !p.at(TokenType.END_CALL)
            && !p.isExceptionStart()
            && !p.isOverflowStart()
            && !p.isStatementStart()) {
          p.advance();
        }
      } else {
        returningTarget = p.exprParser.parseIdentifierRef();
      }
    }

    CallExceptionResult ex = parseCallExceptionClauses(startTok);
    return new CallStmt(
        target,
        arguments,
        returningTarget,
        ex.onException(),
        ex.notOnException(),
        ex.overflowKeyword(),
        Parser.span(startTok.span(), p.lastConsumed().span()));
  }

  private record CallExceptionResult(
      List<Statement> onException, List<Statement> notOnException, boolean overflowKeyword) {}

  private boolean isBareCallModeModifier() {
    Token next = p.peekAt(1);
    return switch (next.type()) {
      case OF, IN, LPAREN, PERIOD, EOF, END_CALL, GIVING -> false;
      case NUMBER,
          STRING,
          SPACE,
          SPACES,
          ZERO,
          ZEROS,
          ZEROES,
          HIGH_VALUE,
          HIGH_VALUES,
          LOW_VALUE,
          LOW_VALUES,
          QUOTE,
          QUOTES,
          NULL,
          NULLS,
          ALL,
          PLUS,
          MINUS ->
          true;
      case IDENT ->
          !p.isIdentAt(1, "RETURNING")
              && !p.isExceptionStartAt(1)
              && !p.isOverflowStartAt(1)
              && !p.isStatementStartAt(1);
      default -> false;
    };
  }

  private CallExceptionResult parseCallExceptionClauses(Token startTok) {
    boolean startsException =
        p.isOnExceptionStart() || (p.isNotOnExceptionStart() && p.openExceptionAwaitingNot == 0);
    boolean startsOverflow =
        p.isOnOverflowStart() || (p.isNotOnOverflowStart() && p.openOverflowAwaitingNot == 0);
    if (!startsException && !startsOverflow) {
      p.matchAreaBClause(TokenType.END_CALL);
      return new CallExceptionResult(List.of(), List.of(), false);
    }
    if (!p.enterNesting(startTok)) {
      p.synchronizeToPeriod();
      return new CallExceptionResult(List.of(), List.of(), startsOverflow);
    }
    boolean isOverflow = startsOverflow;
    p.activeTerminators.push(TokenType.END_CALL);
    if (isOverflow) {
      p.activeOverflowDepth++;
    } else {
      p.activeExceptionDepth++;
    }
    boolean holdingNotSlot = false;
    try {
      List<Statement> onClause = new ArrayList<>();
      List<Statement> notOnClause = new ArrayList<>();
      boolean sawOn = false;

      if (p.isOnExceptionStart() || p.isOnOverflowStart()) {
        sawOn = true;
        boolean onIsOverflow = p.isOnOverflowStart();
        if (onIsOverflow != isOverflow) {
          p.diagnostics.error(
              p.peek().span(),
              "Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement");
        }
        Token clauseStart = onIsOverflow ? p.consumeOverflowHeader() : p.consumeExceptionHeader();
        boolean onAttempted = false;
        if (isOverflow) {
          p.openOverflowAwaitingNot++;
        } else {
          p.openExceptionAwaitingNot++;
        }
        holdingNotSlot = true;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_CALL)
            && !p.isNotOnExceptionStart()
            && !p.isNotOnOverflowStart()
            && !p.isEnclosingScopeBoundary(TokenType.END_CALL)) {
          if (p.isOnExceptionStart() || p.isOnOverflowStart()) {
            boolean dupOverflow = p.isOnOverflowStart();
            Token dup = dupOverflow ? p.consumeOverflowHeader() : p.consumeExceptionHeader();
            p.diagnostics.error(
                dup.span(),
                dupOverflow != isOverflow
                    ? "Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement"
                    : "Duplicate 'ON "
                        + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                        + "' clause in CALL statement");
            onAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = p.stmtParser.parseStatement();
          if (s != null) {
            onClause.add(s);
          }
          onAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (onClause.isEmpty() && !onAttempted) {
          p.diagnostics.error(
              clauseStart.span(),
              "'ON "
                  + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                  + "' clause requires at least one statement");
        }
      }

      boolean canConsumeNot =
          (p.isNotOnExceptionStart() && (!isOverflow || p.openExceptionAwaitingNot == 0))
              || (p.isNotOnOverflowStart() && (isOverflow || p.openOverflowAwaitingNot == 0));
      if (canConsumeNot) {
        if (holdingNotSlot) {
          if (isOverflow) {
            p.openOverflowAwaitingNot--;
          } else {
            p.openExceptionAwaitingNot--;
          }
          holdingNotSlot = false;
        }
        boolean notIsOverflow = p.isNotOnOverflowStart();
        if (notIsOverflow != isOverflow) {
          p.diagnostics.error(
              p.peek().span(),
              "Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement");
        }
        Token clauseStart = notIsOverflow ? p.consumeOverflowHeader() : p.consumeExceptionHeader();
        boolean notOnAttempted = false;
        while (!p.isAtProcedureEnd()
            && !p.isProcedureHeaderStart()
            && !p.at(TokenType.PERIOD)
            && !p.at(TokenType.END_CALL)
            && !p.isEnclosingScopeBoundary(TokenType.END_CALL)
            && !(p.isNotOnOverflowStart() && p.openOverflowAwaitingNot > 0)
            && !(p.isNotOnExceptionStart() && p.openExceptionAwaitingNot > 0)) {
          if (p.isOnExceptionStart() || p.isOnOverflowStart()) {
            boolean badOverflow = p.isOnOverflowStart();
            Token badOn = badOverflow ? p.consumeOverflowHeader() : p.consumeExceptionHeader();
            p.diagnostics.error(
                badOn.span(),
                badOverflow != isOverflow
                    ? "Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement"
                    : sawOn
                        ? "Duplicate 'ON "
                            + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                            + "' clause in CALL statement"
                        : "'ON "
                            + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                            + "' must precede 'NOT ON "
                            + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                            + "' in CALL statement");
            notOnAttempted = true;
            continue;
          }
          if (p.isNotOnExceptionStart() || p.isNotOnOverflowStart()) {
            boolean dupNotOverflow = p.isNotOnOverflowStart();
            Token dupNot = dupNotOverflow ? p.consumeOverflowHeader() : p.consumeExceptionHeader();
            p.diagnostics.error(
                dupNot.span(),
                dupNotOverflow != isOverflow
                    ? "Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement"
                    : "Duplicate 'NOT ON "
                        + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                        + "' clause in CALL statement");
            notOnAttempted = true;
            continue;
          }
          int before = p.pos;
          Statement s = p.stmtParser.parseStatement();
          if (s != null) {
            notOnClause.add(s);
          }
          notOnAttempted = true;
          if (p.pos == before && !p.isAtProcedureEnd() && !p.isProcedureHeaderStart()) {
            p.advance();
          }
        }
        if (notOnClause.isEmpty() && !notOnAttempted) {
          p.diagnostics.error(
              clauseStart.span(),
              "'NOT ON "
                  + (isOverflow ? "OVERFLOW" : "EXCEPTION")
                  + "' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        if (isOverflow) {
          p.openOverflowAwaitingNot--;
        } else {
          p.openExceptionAwaitingNot--;
        }
        holdingNotSlot = false;
      }

      if (p.at(TokenType.END_CALL)) {
        p.consumeAreaB();
      } else if (!p.at(TokenType.PERIOD)
          && !p.isEnclosingScopeBoundary(TokenType.END_CALL)
          && !(p.isNotOnOverflowStart() && p.openOverflowAwaitingNot > 0)
          && !(p.isNotOnExceptionStart() && p.openExceptionAwaitingNot > 0)) {
        p.diagnostics.error(
            startTok.span(),
            "Unterminated CALL statement: expected 'END-CALL' or '.' before "
                + Parser.describeFound(p.peek()));
        p.unterminatedBlockAtProcedureEnd = true;
      }

      return new CallExceptionResult(onClause, notOnClause, isOverflow);
    } finally {
      if (holdingNotSlot) {
        if (isOverflow) {
          p.openOverflowAwaitingNot--;
        } else {
          p.openExceptionAwaitingNot--;
        }
      }
      if (isOverflow) {
        p.activeOverflowDepth--;
      } else {
        p.activeExceptionDepth--;
      }
      p.activeTerminators.pop();
      p.nestingDepth--;
    }
  }
}
