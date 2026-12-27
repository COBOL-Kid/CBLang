package dev.cblang.parser;

import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.BinaryOp;
import dev.cblang.ast.ClassCondition;
import dev.cblang.ast.ComparisonCondition;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.Condition;
import dev.cblang.ast.ConditionNameCondition;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FunctionCall;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.LogicalCondition;
import dev.cblang.ast.LogicalOp;
import dev.cblang.ast.NotCondition;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OmittedCondition;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.UnaryOp;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class ExpressionConditionParser {
  private final Parser p;

  ExpressionConditionParser(Parser p) {
    this.p = p;
  }

  // -------------------------------------------------------------------------
  // Operands & targets (non-COMPUTE and arithmetic statements)
  // -------------------------------------------------------------------------

  record OperandListResult(List<Operand> operands, boolean sawAttempt) {}

  record TargetListResult(List<IdentifierRef> targets, boolean sawAttempt) {}

  record ArithmeticTargetListResult(
      List<ArithmeticTarget> targets, boolean sawAttempt, boolean valid) {}

  record RoundedOperandListResult(
      List<Operand> operands,
      List<Boolean> rounded,
      boolean sawAttempt,
      SourceSpan firstRoundedSpan,
      boolean valid) {}

  OperandListResult parseOperandList(boolean stopOnGoTo, boolean stopOnSizeError) {
    List<Operand> operands = new ArrayList<>();
    boolean sawAttempt = false;
    while (isOperandStart(stopOnGoTo, stopOnSizeError, operands.isEmpty())) {
      sawAttempt = true;
      Operand op = parseOperand();
      if (op != null) {
        operands.add(op);
      }
    }
    return new OperandListResult(operands, sawAttempt);
  }

  RoundedOperandListResult parseRoundedOperandList(boolean stopOnGoTo, boolean stopOnSizeError) {
    List<Operand> operands = new ArrayList<>();
    List<Boolean> rounded = new ArrayList<>();
    boolean sawAttempt = false;
    SourceSpan firstRoundedSpan = null;
    boolean valid = true;
    while (true) {
      if (p.at(TokenType.ROUNDED)) {
        Token r = p.advance();
        p.diagnostics.error(r.span(), "ROUNDED must immediately follow a target identifier");
        sawAttempt = true;
        valid = false;
        continue;
      }
      if (!isOperandStart(stopOnGoTo, stopOnSizeError, operands.isEmpty())) {
        break;
      }
      sawAttempt = true;
      Operand op = parseOperand();
      boolean isRounded = false;
      if (p.matchAreaBClause(TokenType.ROUNDED)) {
        Token rTok = p.lastConsumed();
        if (op instanceof IdentifierRef) {
          isRounded = true;
          if (firstRoundedSpan == null) {
            firstRoundedSpan = rTok.span();
          }
        } else {
          p.diagnostics.error(rTok.span(), "ROUNDED cannot be applied to a literal");
          valid = false;
        }
        while (p.at(TokenType.ROUNDED)) {
          Token dup = p.advance();
          p.diagnostics.error(dup.span(), "Duplicate ROUNDED clause");
          valid = false;
        }
      }
      if (op != null) {
        operands.add(op);
        rounded.add(isRounded);
      }
    }
    return new RoundedOperandListResult(operands, rounded, sawAttempt, firstRoundedSpan, valid);
  }

  TargetListResult parseTargetList(String context, boolean stopOnGoTo, boolean stopOnSizeError) {
    List<IdentifierRef> targets = new ArrayList<>();
    boolean sawAttempt = false;
    while (isOperandStart(stopOnGoTo, stopOnSizeError, targets.isEmpty())) {
      sawAttempt = true;
      if (p.at(TokenType.IDENT)) {
        targets.add(parseIdentifierRef());
      } else {
        Token badStart = p.peek();
        Operand bad = parseOperand();
        p.diagnostics.error(
            bad != null ? bad.span() : badStart.span(),
            "Target of " + context + " must be an identifier, not a literal");
      }
    }
    return new TargetListResult(targets, sawAttempt);
  }

  ArithmeticTargetListResult parseArithmeticTargetList(
      String context, boolean stopOnGoTo, boolean stopOnSizeError) {
    List<ArithmeticTarget> targets = new ArrayList<>();
    boolean sawAttempt = false;
    boolean valid = true;
    while (true) {
      if (p.at(TokenType.ROUNDED)) {
        Token r = p.advance();
        p.diagnostics.error(r.span(), "ROUNDED must immediately follow a target identifier");
        sawAttempt = true;
        valid = false;
        continue;
      }
      if (!isOperandStart(stopOnGoTo, stopOnSizeError, targets.isEmpty())) {
        break;
      }
      sawAttempt = true;
      if (p.at(TokenType.IDENT)) {
        IdentifierRef targetRef = parseIdentifierRef();
        boolean isRounded = p.matchAreaBClause(TokenType.ROUNDED);
        while (p.at(TokenType.ROUNDED)) {
          Token dup = p.advance();
          p.diagnostics.error(dup.span(), "Duplicate ROUNDED clause");
          valid = false;
        }
        targets.add(new ArithmeticTarget(targetRef, isRounded));
      } else {
        Token badStart = p.peek();
        Operand bad = parseOperand();
        p.diagnostics.error(
            bad != null ? bad.span() : badStart.span(),
            "Target of " + context + " must be an identifier, not a literal");
        if (p.at(TokenType.ROUNDED)) {
          p.advance();
        }
        valid = false;
      }
    }
    return new ArithmeticTargetListResult(targets, sawAttempt, valid);
  }

  boolean validateAllIdentifiers(List<Operand> operands, String context) {
    boolean allValid = true;
    for (Operand op : operands) {
      if (!(op instanceof IdentifierRef)) {
        p.diagnostics.error(
            op.span(), "Target of " + context + " must be an identifier, not a literal");
        allValid = false;
      }
    }
    return allValid;
  }

  private boolean hasTopLevelColonInParens() {
    int depth = 1;
    for (int i = p.pos + 1; i < p.tokens.size(); i++) {
      TokenType t = p.tokens.get(i).type();
      if (t == TokenType.LPAREN) {
        depth++;
      } else if (t == TokenType.RPAREN) {
        if (--depth == 0) {
          return false;
        }
      } else if (t == TokenType.COLON && depth == 1) {
        return true;
      } else if (t == TokenType.EOF || t == TokenType.PERIOD) {
        return false;
      }
    }
    return false;
  }

  private IdentifierRef.RefMod parseRefMod() {
    Token lparen = p.advance();
    if (!p.enterNesting(lparen)) {
      return null;
    }
    boolean savedInSpaceSep = p.inSpaceSeparatedExprList;
    p.inSpaceSeparatedExprList = false;
    try {
      Expr start = parseExpr();
      if (start == null) {
        p.diagnostics.error(p.peek().span(), "Expected reference modification start expression");
      }
      if (!p.match(TokenType.COLON)) {
        p.diagnostics.error(p.peek().span(), "Expected ':' in reference modification");
      }
      Expr length = null;
      if (!p.at(TokenType.RPAREN)
          && !p.at(TokenType.EOF)
          && !p.at(TokenType.PERIOD)
          && !p.isDivisionOrEndProgramStart()) {
        length = parseExpr();
      }
      if (!p.match(TokenType.RPAREN)) {
        p.diagnostics.error(p.peek().span(), "Expected ')' to close reference modification");
      }
      return start != null
          ? new IdentifierRef.RefMod(
              start, length, Parser.span(lparen.span(), p.lastConsumed().span()))
          : null;
    } finally {
      p.inSpaceSeparatedExprList = savedInSpaceSep;
      p.nestingDepth--;
    }
  }

  IdentifierRef parseIdentifierRef() {
    Token nameTok = p.advance();
    List<String> qualifiers = new ArrayList<>();
    List<Expr> subscripts = new ArrayList<>();
    boolean seenSubscripts = false;
    IdentifierRef.RefMod refMod = null;
    while (true) {
      if (p.at(TokenType.OF) || p.at(TokenType.IN)) {
        if (refMod != null) {
          break;
        }
        p.advance();
        if (p.at(TokenType.IDENT) && !p.isIdDivisionStart() && !p.isEndProgramStart()) {
          qualifiers.add(p.advance().lexeme());
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected qualifier name after OF/IN, found " + Parser.describeFound(p.peek()));
          break;
        }
      } else if (p.at(TokenType.LPAREN) && !p.peek().precededByComma()) {
        if (hasTopLevelColonInParens()) {
          if (refMod != null) {
            p.diagnostics.error(
                p.peek().span(), "Identifier reference cannot have multiple reference modifiers");
            parseRefMod();
          } else {
            refMod = parseRefMod();
          }
        } else if (refMod != null) {
          p.diagnostics.error(p.peek().span(), "Subscripts must precede reference modification");
          Token lparen = p.advance();
          if (!p.enterNesting(lparen)) {
            break;
          }
          boolean savedInSpaceSep = p.inSpaceSeparatedExprList;
          p.inSpaceSeparatedExprList = false;
          try {
            while (!p.at(TokenType.RPAREN)
                && !p.at(TokenType.EOF)
                && !p.at(TokenType.PERIOD)
                && !p.isDivisionOrEndProgramStart()) {
              if (parseExpr() == null) {
                break;
              }
            }
            p.match(TokenType.RPAREN);
          } finally {
            p.inSpaceSeparatedExprList = savedInSpaceSep;
            p.nestingDepth--;
          }
        } else {
          Token lparen = p.advance();
          boolean duplicateSubscripts = seenSubscripts;
          if (duplicateSubscripts) {
            p.diagnostics.error(
                lparen.span(),
                "Identifier reference cannot have multiple subscript lists; combine subscripts in a"
                    + " single '(...)'");
          }
          seenSubscripts = true;
          if (!p.enterNesting(lparen)) {
            break;
          }
          boolean savedInSpaceSep = p.inSpaceSeparatedExprList;
          p.inSpaceSeparatedExprList = false;
          try {
            boolean parsedAny = false;
            while (!p.at(TokenType.RPAREN)
                && !p.at(TokenType.EOF)
                && !p.at(TokenType.PERIOD)
                && !p.isDivisionOrEndProgramStart()) {
              Expr sub = parseExpr();
              if (sub == null) {
                break;
              }
              if (!duplicateSubscripts) {
                subscripts.add(sub);
              }
              parsedAny = true;
            }
            if (!parsedAny) {
              p.diagnostics.error(
                  p.peek().span(), "Expected subscript expression inside parentheses");
            }
            if (!p.match(TokenType.RPAREN)) {
              p.diagnostics.error(p.peek().span(), "Expected ')' to close subscript list");
            }
          } finally {
            p.inSpaceSeparatedExprList = savedInSpaceSep;
            p.nestingDepth--;
          }
        }
      } else {
        break;
      }
    }
    return new IdentifierRef(
        nameTok.lexeme(),
        qualifiers,
        subscripts,
        refMod,
        Parser.span(nameTok.span(), p.lastConsumed().span()));
  }

  private boolean isFunctionCallStart() {
    if (!p.isIdentAt(0, "FUNCTION") || !p.atOffset(1, TokenType.IDENT)) {
      return false;
    }
    String fnName = p.peekAt(1).lexeme().toUpperCase(Locale.ROOT);
    return Parser.KNOWN_INTRINSIC_FUNCTIONS.contains(fnName) || p.atOffset(2, TokenType.LPAREN);
  }

  private FunctionCall parseFunctionCall() {
    Token fnKw = p.advance(); // FUNCTION
    Token nameTok = p.advance();
    String fnName = nameTok.lexeme().toUpperCase(Locale.ROOT);
    List<Expr> args = new ArrayList<>();
    FunctionCall.TrimMode trimMode = FunctionCall.TrimMode.BOTH;
    IdentifierRef.RefMod refMod = null;

    if (p.at(TokenType.LPAREN)) {
      if (hasTopLevelColonInParens()) {
        // Zero-arg function with immediate reference modification, e.g. FUNCTION CURRENT-DATE(1:8)
        refMod = parseRefMod();
      } else {
        Token lparen = p.advance();
        if (p.enterNesting(lparen)) {
          boolean savedInSpaceSep = p.inSpaceSeparatedExprList;
          p.inSpaceSeparatedExprList = true;
          try {
            while (!p.at(TokenType.RPAREN)
                && !p.at(TokenType.EOF)
                && !p.at(TokenType.PERIOD)
                && !p.isDivisionOrEndProgramStart()) {
              if (fnName.equals("TRIM")
                  && !args.isEmpty()
                  && (p.isIdentAt(0, "LEADING") || p.isIdentAt(0, "TRAILING"))) {
                trimMode =
                    p.isIdentAt(0, "LEADING")
                        ? FunctionCall.TrimMode.LEADING
                        : FunctionCall.TrimMode.TRAILING;
                p.advance();
                break;
              }
              Expr arg = parseExpr();
              if (arg == null) {
                break;
              }
              args.add(arg);
            }
            if (!p.match(TokenType.RPAREN)) {
              p.diagnostics.error(p.peek().span(), "Expected ')' to close FUNCTION argument list");
            }
          } finally {
            p.inSpaceSeparatedExprList = savedInSpaceSep;
            p.nestingDepth--;
          }
        }
        if (p.at(TokenType.LPAREN) && hasTopLevelColonInParens()) {
          refMod = parseRefMod();
        }
      }
    }

    return new FunctionCall(
        fnName, args, trimMode, refMod, Parser.span(fnKw.span(), p.lastConsumed().span()));
  }

  Operand parseOperand() {
    Token tok = p.peek();
    return switch (tok.type()) {
      case IDENT -> {
        if (p.isIdDivisionStart() || p.isEndProgramStart()) {
          p.diagnostics.error(tok.span(), "Expected operand, found " + Parser.describeFound(tok));
          yield null;
        }
        yield isFunctionCallStart() ? parseFunctionCall() : parseIdentifierRef();
      }
      case NUMBER -> {
        p.advance();
        yield NumericLiteral.of(tok.lexeme(), tok.span());
      }
      case PLUS, MINUS -> {
        Token signTok = p.advance();
        if (p.at(TokenType.NUMBER) && !p.peek().precededByWhitespace()) {
          Token numTok = p.advance();
          yield NumericLiteral.of(
              signTok.lexeme() + numTok.lexeme(), Parser.span(signTok.span(), numTok.span()));
        }
        p.diagnostics.error(
            signTok.span(),
            "Sign '" + signTok.lexeme() + "' must be immediately followed by a numeric literal");
        yield null;
      }
      case STRING -> {
        p.advance();
        yield new StringLiteral(tok.lexeme(), tok.span());
      }
      case SPACE, SPACES -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.SPACE, tok.span());
      }
      case ZERO, ZEROS, ZEROES -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.ZERO, tok.span());
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.HIGH_VALUE, tok.span());
      }
      case LOW_VALUE, LOW_VALUES -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.LOW_VALUE, tok.span());
      }
      case QUOTE, QUOTES -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.QUOTE, tok.span());
      }
      case NULL, NULLS -> {
        p.advance();
        yield new FigurativeLiteral(FigurativeKind.NULL, tok.span());
      }
      case ALL -> p.parseAllFigurative();
      default -> {
        p.diagnostics.error(tok.span(), "Expected operand, found " + Parser.describeFound(tok));
        yield null;
      }
    };
  }

  boolean isOperandStart(boolean stopOnGoTo, boolean stopOnSizeError) {
    return isOperandStart(stopOnGoTo, stopOnSizeError, false);
  }

  boolean isRequiredOperandStart(boolean stopOnGoTo, boolean stopOnSizeError) {
    return isOperandStart(stopOnGoTo, stopOnSizeError, true);
  }

  boolean isRequiredIdentifierStart(boolean stopOnGoTo, boolean stopOnSizeError) {
    return p.at(TokenType.IDENT)
        && !isFunctionCallStart()
        && !p.isDeferredKeywordAtCurrentPos(stopOnGoTo, stopOnSizeError, true);
  }

  boolean isOperandStart(
      boolean stopOnGoTo, boolean stopOnSizeError, boolean allowBareHandlerIdent) {
    return switch (p.peek().type()) {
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
          isFunctionCallStart()
              || !p.isDeferredKeywordAtCurrentPos(
                  stopOnGoTo, stopOnSizeError, allowBareHandlerIdent);
      default -> false;
    };
  }

  // -------------------------------------------------------------------------
  // Expressions (ISO COBOL-85 precedence: () > unary +/- > ** > * / > + -)
  // -------------------------------------------------------------------------

  Expr parseExpr() {
    return parseExpr(false);
  }

  Expr parseExpr(boolean stopOnSizeError) {
    p.lastExprHeight = 0;
    return parseAddExpr(stopOnSizeError);
  }

  private Expr parseAddExpr(boolean stopOnSizeError) {
    return parseAddTail(parseMulExpr(stopOnSizeError), stopOnSizeError);
  }

  private boolean isListElementSignStart() {
    Token opTok = p.peek();
    if (opTok.type() != TokenType.PLUS && opTok.type() != TokenType.MINUS) {
      return false;
    }
    if (opTok.precededByComma()) {
      return true;
    }
    if (!p.inSpaceSeparatedExprList) {
      return false;
    }
    // Space-separated signed argument inside FUNCTION(...) or CALL USING BY VALUE: whitespace
    // before sign, no whitespace between sign and operand/parenthesized expression (e.g.
    // FUNCTION MAX(10 -WS-X) or CALL "SUB" USING BY VALUE 10 -5).
    Token nextTok = p.peekAt(1);
    if (opTok.precededByWhitespace() && !nextTok.precededByWhitespace()) {
      return switch (nextTok.type()) {
        case NUMBER, IDENT, LPAREN, PLUS, MINUS -> true;
        default -> false;
      };
    }
    return false;
  }

  private Expr parseAddTail(Expr left, boolean stopOnSizeError) {
    if (left == null) {
      return null;
    }
    int leftHeight = p.lastExprHeight;
    while ((p.at(TokenType.PLUS) || p.at(TokenType.MINUS)) && !isListElementSignStart()) {
      Token opTok = p.advance();
      if (p.nestingDepth + leftHeight >= Parser.MAX_NESTING_DEPTH) {
        p.diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + Parser.MAX_NESTING_DEPTH + ") exceeded");
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      BinaryOp op = opTok.type() == TokenType.PLUS ? BinaryOp.ADD : BinaryOp.SUB;
      p.nestingDepth++;
      Expr right;
      try {
        right = parseMulExpr(stopOnSizeError);
      } finally {
        p.nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, p.lastExprHeight) + 1;
      left = new BinaryExpr(left, op, right, Parser.span(left.span(), right.span()));
    }
    p.lastExprHeight = leftHeight;
    return left;
  }

  private Expr parseMulExpr(boolean stopOnSizeError) {
    return parseMulTail(parsePowExpr(stopOnSizeError), stopOnSizeError);
  }

  private Expr parseMulTail(Expr left, boolean stopOnSizeError) {
    if (left == null) {
      return null;
    }
    int leftHeight = p.lastExprHeight;
    while (p.at(TokenType.STAR) || p.at(TokenType.SLASH)) {
      Token opTok = p.advance();
      if (p.nestingDepth + leftHeight >= Parser.MAX_NESTING_DEPTH) {
        p.diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + Parser.MAX_NESTING_DEPTH + ") exceeded");
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      BinaryOp op = opTok.type() == TokenType.STAR ? BinaryOp.MUL : BinaryOp.DIV;
      p.nestingDepth++;
      Expr right;
      try {
        right = parsePowExpr(stopOnSizeError);
      } finally {
        p.nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, p.lastExprHeight) + 1;
      left = new BinaryExpr(left, op, right, Parser.span(left.span(), right.span()));
    }
    p.lastExprHeight = leftHeight;
    return left;
  }

  private Expr parsePowExpr(boolean stopOnSizeError) {
    return parsePowTail(parseUnaryExpr(stopOnSizeError), stopOnSizeError);
  }

  private Expr parsePowTail(Expr left, boolean stopOnSizeError) {
    if (left == null) {
      return null;
    }
    // Left-associative ** with unary +/- on RHS (e.g. -2 ** 2 == (-2) ** 2, 2 ** -3 == 2 ** (-3)).
    int leftHeight = p.lastExprHeight;
    while (p.at(TokenType.STAR_STAR)) {
      Token opTok = p.advance();
      if (p.nestingDepth + leftHeight >= Parser.MAX_NESTING_DEPTH) {
        p.diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + Parser.MAX_NESTING_DEPTH + ") exceeded");
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      p.nestingDepth++;
      Expr right;
      try {
        right = parseUnaryExpr(stopOnSizeError);
      } finally {
        p.nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, p.lastExprHeight) + 1;
      left = new BinaryExpr(left, BinaryOp.POW, right, Parser.span(left.span(), right.span()));
    }
    p.lastExprHeight = leftHeight;
    return left;
  }

  Expr parseExprTail(Expr primary) {
    return parseAddTail(parseMulTail(parsePowTail(primary, false), false), false);
  }

  private Expr parseUnaryExpr(boolean stopOnSizeError) {
    if (p.at(TokenType.PLUS) || p.at(TokenType.MINUS)) {
      Token opTok = p.advance();
      if (!p.enterNesting(opTok)) {
        p.synchronizeToStatementOrPeriod();
        return null;
      }
      try {
        UnaryOp op = opTok.type() == TokenType.PLUS ? UnaryOp.PLUS : UnaryOp.MINUS;
        Expr operand = parseUnaryExpr(stopOnSizeError);
        if (operand == null) {
          return null;
        }
        p.lastExprHeight++;
        return new UnaryExpr(op, operand, Parser.span(opTok.span(), operand.span()));
      } finally {
        p.nestingDepth--;
      }
    }
    return parsePrimaryExpr(stopOnSizeError);
  }

  private Expr parsePrimaryExpr(boolean stopOnSizeError) {
    Token tok = p.peek();
    return switch (tok.type()) {
      case LPAREN -> {
        Token lparen = p.advance();
        if (!p.enterNesting(lparen)) {
          p.synchronizeToStatementOrPeriod();
          yield null;
        }
        boolean savedInSpaceSep = p.inSpaceSeparatedExprList;
        p.inSpaceSeparatedExprList = false;
        try {
          Expr inner = parseExpr();
          if (inner == null) {
            p.match(TokenType.RPAREN);
            yield null;
          }
          if (!p.match(TokenType.RPAREN)) {
            p.diagnostics.error(p.peek().span(), "Expected ')' to close parenthesized expression");
            yield inner.withSpan(Parser.span(lparen.span(), inner.span()));
          }
          // Preserve lastExprHeight from inner so enclosing tail loops see true subtree height.
          yield inner.withSpan(Parser.span(lparen.span(), p.lastConsumed().span()));
        } finally {
          p.inSpaceSeparatedExprList = savedInSpaceSep;
          p.nestingDepth--;
        }
      }
      case IDENT -> {
        if (isFunctionCallStart()) {
          FunctionCall fn = parseFunctionCall();
          p.lastExprHeight = 0;
          yield new OperandExpr(fn, fn.span());
        }
        if (p.isDeferredKeywordAtCurrentPos(false, stopOnSizeError, true)) {
          p.diagnostics.error(
              tok.span(), "Expected expression, found " + Parser.describeFound(tok));
          yield null;
        }
        IdentifierRef ref = parseIdentifierRef();
        p.lastExprHeight = 0;
        yield new OperandExpr(ref, ref.span());
      }
      case NUMBER -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(NumericLiteral.of(tok.lexeme(), tok.span()), tok.span());
      }
      case STRING -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(new StringLiteral(tok.lexeme(), tok.span()), tok.span());
      }
      case SPACE, SPACES -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.SPACE, tok.span()), tok.span());
      }
      case ZERO, ZEROS, ZEROES -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.ZERO, tok.span()), tok.span());
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(
            new FigurativeLiteral(FigurativeKind.HIGH_VALUE, tok.span()), tok.span());
      }
      case LOW_VALUE, LOW_VALUES -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(
            new FigurativeLiteral(FigurativeKind.LOW_VALUE, tok.span()), tok.span());
      }
      case QUOTE, QUOTES -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.QUOTE, tok.span()), tok.span());
      }
      case NULL, NULLS -> {
        p.advance();
        p.lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.NULL, tok.span()), tok.span());
      }
      case ALL -> {
        FigurativeLiteral allLit = p.parseAllFigurative();
        p.lastExprHeight = 0;
        yield allLit != null ? new OperandExpr(allLit, allLit.span()) : null;
      }
      default -> {
        p.diagnostics.error(tok.span(), "Expected expression, found " + Parser.describeFound(tok));
        yield null;
      }
    };
  }

  // -------------------------------------------------------------------------
  // Conditions (zero-backtracking O(n) disambiguation of '(' and 'NOT')
  // -------------------------------------------------------------------------

  sealed interface ExprOrCondition permits JustExpr, JustCondition {}

  record JustExpr(Expr expr) implements ExprOrCondition {}

  record JustCondition(Condition condition) implements ExprOrCondition {}

  Condition parseOrCondition() {
    Parser.AbbrevContext saved = p.abbrevContext;
    p.abbrevContext = null;
    p.lastCondHeight = 0;
    try {
      return parseOrTail(parseAndCondition());
    } finally {
      p.abbrevContext = saved;
    }
  }

  Condition parseOrTail(Condition left) {
    if (left == null) {
      return null;
    }
    int leftHeight = p.lastCondHeight;
    while (p.at(TokenType.OR)) {
      Token opTok = p.advance();
      if (p.nestingDepth + leftHeight >= Parser.MAX_NESTING_DEPTH) {
        p.diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + Parser.MAX_NESTING_DEPTH + ") exceeded");
        p.synchronizeCondition();
        return null;
      }
      p.nestingDepth++;
      Condition right;
      try {
        right = parseAndCondition();
      } finally {
        p.nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, p.lastCondHeight) + 1;
      left =
          new LogicalCondition(left, LogicalOp.OR, right, Parser.span(left.span(), right.span()));
    }
    p.lastCondHeight = leftHeight;
    return left;
  }

  private Condition parseAndCondition() {
    return parseAndTail(parseNotCondition());
  }

  Condition parseAndTail(Condition left) {
    if (left == null) {
      return null;
    }
    int leftHeight = p.lastCondHeight;
    while (p.at(TokenType.AND)) {
      Token opTok = p.advance();
      if (p.nestingDepth + leftHeight >= Parser.MAX_NESTING_DEPTH) {
        p.diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + Parser.MAX_NESTING_DEPTH + ") exceeded");
        p.synchronizeCondition();
        return null;
      }
      p.nestingDepth++;
      Condition right;
      try {
        right = parseNotCondition();
      } finally {
        p.nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, p.lastCondHeight) + 1;
      left =
          new LogicalCondition(left, LogicalOp.AND, right, Parser.span(left.span(), right.span()));
    }
    p.lastCondHeight = leftHeight;
    return left;
  }

  private boolean isAbbrevExplicitRelOpStart() {
    return switch (p.peek().type()) {
      case EQ, GT, LT, GE, LE, EQUAL, GREATER, LESS -> true;
      case IS -> isDirectRelOpAt(1) || (p.atOffset(1, TokenType.NOT) && isDirectRelOpAt(2));
      case NOT -> isDirectRelOpAt(1);
      default -> false;
    };
  }

  private boolean isDirectRelOpAt(int offset) {
    return switch (p.peekAt(offset).type()) {
      case EQ, GT, LT, GE, LE, EQUAL, GREATER, LESS -> true;
      default -> false;
    };
  }

  Condition parseNotCondition() {
    if (p.abbrevContext != null && isAbbrevExplicitRelOpStart()) {
      return parseComparisonTail(p.abbrevContext.subject());
    }
    if (p.at(TokenType.NOT)) {
      Token notTok = p.advance();
      if (!p.enterNesting(notTok)) {
        p.synchronizeCondition();
        return null;
      }
      try {
        if (p.abbrevContext != null && !p.at(TokenType.LPAREN) && !p.at(TokenType.NOT)) {
          Expr expr = parseExpr();
          if (expr == null) {
            return null;
          }
          if (isConditionTailStart()) {
            Condition inner = parseConditionTail(expr);
            if (inner == null) {
              return null;
            }
            p.lastCondHeight++;
            return new NotCondition(inner, Parser.span(notTok.span(), inner.span()));
          }
          // Abbreviated object with NOT, e.g. IF A = 1 OR NOT 2 (or IF A = 1 AND NOT FLAG-OK)
          p.lastCondHeight = p.lastExprHeight;
          return new ComparisonCondition(
              p.abbrevContext.subject(),
              p.abbrevContext.op(),
              !p.abbrevContext.negated(),
              expr,
              Parser.span(notTok.span(), expr.span()),
              true,
              true);
        }
        Condition inner = parseNotCondition();
        if (inner == null) {
          return null;
        }
        p.lastCondHeight++;
        return new NotCondition(inner, Parser.span(notTok.span(), inner.span()));
      } finally {
        p.nestingDepth--;
      }
    }
    return parsePrimaryCondition();
  }

  private Condition parsePrimaryCondition() {
    if (p.abbrevContext != null && isAbbrevExplicitRelOpStart()) {
      return parseComparisonTail(p.abbrevContext.subject());
    }
    if (p.at(TokenType.LPAREN)) {
      ExprOrCondition res = parseParenExprOrCondition();
      if (res == null) {
        return null;
      }
      if (res instanceof JustCondition(Condition cond)) {
        return cond;
      }
      Expr fullExpr = parseExprTail(((JustExpr) res).expr());
      if (fullExpr == null) {
        return null;
      }
      if (isConditionTailStart()) {
        return parseConditionTail(fullExpr);
      }
      if (p.abbrevContext != null) {
        p.lastCondHeight = p.lastExprHeight;
        return new ComparisonCondition(
            p.abbrevContext.subject(),
            p.abbrevContext.op(),
            p.abbrevContext.negated(),
            fullExpr,
            fullExpr.span(),
            true,
            false);
      }
      if (fullExpr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        p.lastCondHeight = 0;
        return new ConditionNameCondition(ref, s);
      }
      return parseConditionTail(fullExpr);
    }
    Expr left = parseExpr();
    if (left == null) {
      return null;
    }
    if (isConditionTailStart()) {
      return parseConditionTail(left);
    }
    if (p.abbrevContext != null) {
      p.lastCondHeight = p.lastExprHeight;
      return new ComparisonCondition(
          p.abbrevContext.subject(),
          p.abbrevContext.op(),
          p.abbrevContext.negated(),
          left,
          left.span(),
          true,
          false);
    }
    if (left instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
      p.lastCondHeight = 0;
      return new ConditionNameCondition(ref, s);
    }
    return parseConditionTail(left);
  }

  ExprOrCondition parseParenExprOrCondition() {
    Token lparen = p.advance();
    if (!p.enterNesting(lparen)) {
      p.synchronizeCondition();
      return null;
    }
    Parser.AbbrevContext savedAbbrev = p.abbrevContext;
    ExprOrCondition inner = null;
    try {
      if (p.abbrevContext != null && isAbbrevExplicitRelOpStart()) {
        Condition cmp = parseComparisonTail(p.abbrevContext.subject());
        Condition full = cmp == null ? null : parseOrTail(parseAndTail(cmp));
        inner = full == null ? null : new JustCondition(full);
      } else if (p.at(TokenType.NOT)) {
        // Arithmetic expressions can never start with NOT, so this is deterministically a
        // condition; preserve and propagate abbrevContext across the parenthesized condition.
        Condition cond = parseOrTail(parseAndCondition());
        inner = cond == null ? null : new JustCondition(cond);
      } else if (p.at(TokenType.LPAREN) && !p.peek().precededByComma()) {
        ExprOrCondition sub = parseParenExprOrCondition();
        if (sub instanceof JustCondition(Condition subCond)) {
          Condition full = parseOrTail(parseAndTail(subCond));
          inner = full == null ? null : new JustCondition(full);
        } else if (sub != null) {
          Expr fullExpr = parseExprTail(((JustExpr) sub).expr());
          if (fullExpr != null) {
            if (isConditionTailStart()) {
              Condition cmp = parseConditionTail(fullExpr);
              Condition full = cmp == null ? null : parseOrTail(parseAndTail(cmp));
              inner = full == null ? null : new JustCondition(full);
            } else if (p.at(TokenType.AND) || p.at(TokenType.OR)) {
              if (p.abbrevContext != null) {
                p.lastCondHeight = p.lastExprHeight;
                Condition abbrevCmp =
                    new ComparisonCondition(
                        p.abbrevContext.subject(),
                        p.abbrevContext.op(),
                        p.abbrevContext.negated(),
                        fullExpr,
                        fullExpr.span(),
                        true,
                        false);
                Condition full = parseOrTail(parseAndTail(abbrevCmp));
                inner = full == null ? null : new JustCondition(full);
              } else if (fullExpr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
                p.lastCondHeight = 0;
                Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
                inner = full == null ? null : new JustCondition(full);
              } else {
                inner = new JustExpr(fullExpr);
              }
            } else {
              inner = new JustExpr(fullExpr);
            }
          }
        }
      } else {
        Expr expr = parseExpr();
        if (expr != null) {
          if (isConditionTailStart()) {
            Condition cmp = parseConditionTail(expr);
            Condition full = cmp == null ? null : parseOrTail(parseAndTail(cmp));
            inner = full == null ? null : new JustCondition(full);
          } else if (p.at(TokenType.AND) || p.at(TokenType.OR)) {
            if (p.abbrevContext != null) {
              p.lastCondHeight = p.lastExprHeight;
              Condition abbrevCmp =
                  new ComparisonCondition(
                      p.abbrevContext.subject(),
                      p.abbrevContext.op(),
                      p.abbrevContext.negated(),
                      expr,
                      expr.span(),
                      true,
                      false);
              Condition full = parseOrTail(parseAndTail(abbrevCmp));
              inner = full == null ? null : new JustCondition(full);
            } else if (expr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
              p.lastCondHeight = 0;
              Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
              inner = full == null ? null : new JustCondition(full);
            } else {
              inner = new JustExpr(expr);
            }
          } else {
            inner = new JustExpr(expr);
          }
        }
      }

      if (inner == null) {
        p.match(TokenType.RPAREN);
        return null;
      }
      if (!p.match(TokenType.RPAREN)) {
        p.diagnostics.error(
            p.peek().span(), "Expected ')' to close parenthesized expression or condition");
      } else if (inner instanceof JustExpr(Expr e)) {
        inner = new JustExpr(e.withSpan(Parser.span(lparen.span(), p.lastConsumed().span())));
      }
      return inner;
    } finally {
      if (inner == null || inner instanceof JustExpr) {
        p.abbrevContext = savedAbbrev;
      }
      p.nestingDepth--;
    }
  }

  Condition parseConditionTail(Expr left) {
    int leftExprHeight = p.lastExprHeight;
    boolean seenIs = p.match(TokenType.IS);
    boolean negated = p.match(TokenType.NOT);

    ClassCondition.ClassKind classKind = matchClassKind();
    if (classKind != null) {
      p.abbrevContext = null;
      p.lastCondHeight = leftExprHeight;
      if (left instanceof OperandExpr(Operand op, SourceSpan s)) {
        return new ClassCondition(op, classKind, negated, Parser.span(s, p.lastConsumed().span()));
      }
      p.diagnostics.error(
          left.span(), "Class condition requires an identifier or operand, not an expression");
      return null;
    }

    SignCondition.SignKind signKind = matchSignKind();
    if (signKind != null) {
      p.abbrevContext = null;
      p.lastCondHeight = leftExprHeight;
      return new SignCondition(
          left, signKind, negated, Parser.span(left.span(), p.lastConsumed().span()));
    }

    if (p.isIdentAt(0, "OMITTED")) {
      p.advance();
      p.abbrevContext = null;
      p.lastCondHeight = leftExprHeight;
      if (left instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        return new OmittedCondition(ref, negated, Parser.span(s, p.lastConsumed().span()));
      }
      p.diagnostics.error(
          left.span(), "OMITTED condition requires a LINKAGE SECTION parameter identifier");
      return null;
    }

    return parseComparisonOpAndRight(left, leftExprHeight, seenIs, negated);
  }

  private ClassCondition.ClassKind matchClassKind() {
    if (p.isIdentAt(0, "NUMERIC")) {
      p.advance();
      return ClassCondition.ClassKind.NUMERIC;
    }
    if (p.isIdentAt(0, "ALPHABETIC")) {
      p.advance();
      return ClassCondition.ClassKind.ALPHABETIC;
    }
    if (p.isIdentAt(0, "ALPHABETIC-LOWER")) {
      p.advance();
      return ClassCondition.ClassKind.ALPHABETIC_LOWER;
    }
    if (p.isIdentAt(0, "ALPHABETIC-UPPER")) {
      p.advance();
      return ClassCondition.ClassKind.ALPHABETIC_UPPER;
    }
    return null;
  }

  private SignCondition.SignKind matchSignKind() {
    if (p.isIdentAt(0, "POSITIVE")) {
      p.advance();
      return SignCondition.SignKind.POSITIVE;
    }
    if (p.isIdentAt(0, "NEGATIVE")) {
      p.advance();
      return SignCondition.SignKind.NEGATIVE;
    }
    if (p.at(TokenType.ZERO) || p.at(TokenType.ZEROS) || p.at(TokenType.ZEROES)) {
      p.advance();
      return SignCondition.SignKind.ZERO;
    }
    return null;
  }

  ComparisonCondition parseComparisonTail(Expr left) {
    int leftExprHeight = p.lastExprHeight;
    boolean seenIs = p.match(TokenType.IS);
    boolean negated = p.match(TokenType.NOT);
    return parseComparisonOpAndRight(left, leftExprHeight, seenIs, negated);
  }

  private ComparisonCondition parseComparisonOpAndRight(
      Expr left, int leftExprHeight, boolean seenIs, boolean negated) {
    ComparisonOp op;
    switch (p.peek().type()) {
      case EQ -> {
        p.advance();
        op = ComparisonOp.EQ;
      }
      case GT -> {
        p.advance();
        op = ComparisonOp.GT;
      }
      case LT -> {
        p.advance();
        op = ComparisonOp.LT;
      }
      case GE -> {
        p.advance();
        op = ComparisonOp.GE;
      }
      case LE -> {
        p.advance();
        op = ComparisonOp.LE;
      }
      case EQUAL -> {
        p.advance();
        p.match(TokenType.TO);
        op = ComparisonOp.EQ;
      }
      case GREATER -> {
        p.advance();
        p.match(TokenType.THAN);
        // Only consume OR as part of GREATER [THAN] OR EQUAL [TO] when followed by EQUAL.
        if (p.at(TokenType.OR) && p.atOffset(1, TokenType.EQUAL)) {
          p.advance();
          p.advance();
          p.match(TokenType.TO);
          op = ComparisonOp.GE;
        } else {
          op = ComparisonOp.GT;
        }
      }
      case LESS -> {
        p.advance();
        p.match(TokenType.THAN);
        if (p.at(TokenType.OR) && p.atOffset(1, TokenType.EQUAL)) {
          p.advance();
          p.advance();
          p.match(TokenType.TO);
          op = ComparisonOp.LE;
        } else {
          op = ComparisonOp.LT;
        }
      }
      default -> {
        if (negated) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected relational operator after 'NOT', found " + Parser.describeFound(p.peek()));
        } else if (seenIs) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected relational operator after 'IS', found " + Parser.describeFound(p.peek()));
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected relational operator, found " + Parser.describeFound(p.peek()));
        }
        return null;
      }
    }

    Expr right = parseExpr();
    if (right == null) {
      return null;
    }
    p.lastCondHeight = Math.max(leftExprHeight, p.lastExprHeight);
    p.abbrevContext = new Parser.AbbrevContext(left, op, negated);
    return new ComparisonCondition(
        left, op, negated, right, Parser.span(left.span(), right.span()));
  }

  private boolean isClassOrSignKeywordAt(int offset) {
    TokenType t = p.peekAt(offset).type();
    if (t == TokenType.ZERO || t == TokenType.ZEROS || t == TokenType.ZEROES) {
      return true;
    }
    if (t != TokenType.IDENT) {
      return false;
    }
    String u = p.peekAt(offset).lexeme().toUpperCase(Locale.ROOT);
    return u.equals("NUMERIC")
        || u.equals("ALPHABETIC")
        || u.equals("ALPHABETIC-LOWER")
        || u.equals("ALPHABETIC-UPPER")
        || u.equals("POSITIVE")
        || u.equals("NEGATIVE")
        || u.equals("OMITTED");
  }

  boolean isConditionTailStart() {
    if (isRelOpStart()) {
      return true;
    }
    return isClassOrSignKeywordAt(0);
  }

  boolean isRelOpStart() {
    return switch (p.peek().type()) {
      case EQ, GT, LT, GE, LE, IS, EQUAL, GREATER, LESS -> true;
      case NOT ->
          !p.isNotAtEndStart()
              && !p.isNotInvalidKeyStart()
              && !p.isNotOnSizeErrorStart()
              && !p.isNotOnOverflowStart()
              && !p.isNotOnExceptionStart();
      default -> false;
    };
  }
}
