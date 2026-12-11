package dev.cblang.parser;

import dev.cblang.ast.AcceptSource;
import dev.cblang.ast.AcceptStmt;
import dev.cblang.ast.AddStmt;
import dev.cblang.ast.AlternateKeySpec;
import dev.cblang.ast.ArithmeticTarget;
import dev.cblang.ast.BinaryExpr;
import dev.cblang.ast.BinaryOp;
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
import dev.cblang.ast.DataItem;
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
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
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
import dev.cblang.ast.OccursClause;
import dev.cblang.ast.OccursKey;
import dev.cblang.ast.OpenMode;
import dev.cblang.ast.OpenStmt;
import dev.cblang.ast.Operand;
import dev.cblang.ast.OperandExpr;
import dev.cblang.ast.Paragraph;
import dev.cblang.ast.PerformStmt;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.ProcedureRef;
import dev.cblang.ast.ProcedureSection;
import dev.cblang.ast.Program;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RecordVaryingClause;
import dev.cblang.ast.RepositoryEntry;
import dev.cblang.ast.RewriteStmt;
import dev.cblang.ast.SearchStmt;
import dev.cblang.ast.SetStmt;
import dev.cblang.ast.SignClause;
import dev.cblang.ast.SignCondition;
import dev.cblang.ast.SignPosition;
import dev.cblang.ast.StartStmt;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.StringStmt;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.UnaryExpr;
import dev.cblang.ast.UnaryOp;
import dev.cblang.ast.UnstringStmt;
import dev.cblang.ast.Usage;
import dev.cblang.ast.WriteStmt;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class Parser {
  private static final int MAX_NESTING_DEPTH = 128;

  private static final Set<String> UNSUPPORTED_DATA_CLAUSES =
      Set.of("SYNCHRONIZED", "SYNC", "GLOBAL", "EXTERNAL");

  private static final Set<String> ID_METADATA_PARAGRAPHS =
      Set.of("AUTHOR", "INSTALLATION", "DATE-WRITTEN", "DATE-COMPILED", "SECURITY");

  private static final Set<String> KNOWN_INTRINSIC_FUNCTIONS =
      Set.of(
          "LENGTH",
          "TRIM",
          "UPPER-CASE",
          "LOWER-CASE",
          "NUMVAL",
          "NUMVAL-C",
          "CURRENT-DATE",
          "INTEGER",
          "MOD",
          "MAX",
          "MIN",
          "REVERSE");

  private record AbbrevContext(Expr subject, ComparisonOp op, boolean negated) {}

  private final List<Token> tokens;
  private final DiagnosticBag diagnostics;

  private int pos;
  private int nestingDepth;
  private int lastExprHeight;
  private int lastCondHeight;
  private boolean inFunctionArgList;
  private final ArrayDeque<TokenType> activeTerminators = new ArrayDeque<>();
  private int openIfsWithoutElse;
  private int openSizeErrorAwaitingNot;
  private int activeSizeErrorDepth;
  private int openAtEndAwaitingNot;
  private int activeAtEndDepth;
  private int openInvalidKeyAwaitingNot;
  private int activeInvalidKeyDepth;
  private int openOverflowAwaitingNot;
  private int activeOverflowDepth;
  private int openExceptionAwaitingNot;
  private int activeExceptionDepth;
  private final Set<String> declaredFileNames = new HashSet<>();
  private AbbrevContext abbrevContext;
  private boolean inFileSection;
  private boolean unterminatedBlockAtProcedureEnd;

  private boolean seenProgramId;
  private String programId = "";
  private SourceSpan programIdSpan;

  private Parser(List<Token> tokens, DiagnosticBag diagnostics) {
    this.tokens = tokens;
    this.diagnostics = diagnostics;
  }

  public static Program parse(List<Token> tokens, DiagnosticBag diagnostics) {
    Objects.requireNonNull(tokens, "tokens");
    Objects.requireNonNull(diagnostics, "diagnostics");
    List<Token> normalized = normalizeTokens(tokens);
    return new Parser(normalized, diagnostics).parseProgram();
  }

  private static List<Token> normalizeTokens(List<Token> rawTokens) {
    List<Token> copied = List.copyOf(rawTokens);
    if (copied.isEmpty()) {
      SourceSpan fallback = SourceSpan.point(new SourcePosition("<input>", 1, 1));
      return List.of(new Token(TokenType.EOF, "", fallback));
    }
    Token last = copied.get(copied.size() - 1);
    if (last.type() == TokenType.EOF) {
      return copied;
    }
    List<Token> withEof = new ArrayList<>(copied.size() + 1);
    withEof.addAll(copied);
    withEof.add(new Token(TokenType.EOF, "", SourceSpan.point(last.span().end())));
    return List.copyOf(withEof);
  }

  // -------------------------------------------------------------------------
  // Program structure (F10)
  // -------------------------------------------------------------------------

  private Program parseProgram() {
    List<RepositoryEntry> repositoryEntries = new ArrayList<>();
    List<FileControlEntry> fileControls = new ArrayList<>();
    List<FileDescription> fileDescriptions = new ArrayList<>();
    List<DataItem> workingStorage = new ArrayList<>();
    List<Statement> statements = new ArrayList<>();
    List<Paragraph> paragraphs = new ArrayList<>();
    List<ProcedureSection> sections = new ArrayList<>();

    boolean seenIdentification = false;
    boolean seenEnvironment = false;
    boolean seenData = false;
    boolean seenProcedure = false;
    boolean seenEndProgram = false;
    boolean reportedMissingIdentification = false;
    int maxDivisionOrder = 0;

    while (!at(TokenType.EOF)) {
      if (isEndProgramStart()) {
        Token endTok = peek();
        checkAreaA(endTok);
        advance(); // END
        advance(); // PROGRAM
        if (seenEndProgram) {
          diagnostics.error(endTok.span(), "Duplicate END PROGRAM header");
        }
        seenEndProgram = true;
        String endId = null;
        SourceSpan endIdSpan = peek().span();
        if (at(TokenType.IDENT)) {
          Token idTok = advance();
          endId = idTok.lexeme();
          endIdSpan = idTok.span();
        } else if (at(TokenType.STRING)) {
          Token idTok = advance();
          endId = idTok.lexeme();
          endIdSpan = idTok.span();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected program name after END PROGRAM, found " + describeFound(peek()));
        }
        if (endId != null && seenProgramId && !endId.equalsIgnoreCase(programId)) {
          diagnostics.error(
              endIdSpan,
              "END PROGRAM name '" + endId + "' does not match PROGRAM-ID '" + programId + "'");
        }
        if (!match(TokenType.PERIOD)) {
          diagnostics.error(peek().span(), "Expected '.' after END PROGRAM");
        }
        continue;
      }
      switch (peek().type()) {
        case IDENTIFICATION -> {
          if (seenIdentification) {
            diagnostics.error(peek().span(), "Duplicate IDENTIFICATION DIVISION");
          } else if (maxDivisionOrder > 1) {
            diagnostics.error(
                peek().span(),
                "IDENTIFICATION DIVISION is out of order (must be the first division)");
          }
          seenIdentification = true;
          maxDivisionOrder = Math.max(maxDivisionOrder, 1);
          parseDivisionHeader("IDENTIFICATION");
          parseIdentificationDivisionBody();
        }
        case ENVIRONMENT -> {
          boolean duplicate = seenEnvironment;
          if (duplicate) {
            diagnostics.error(peek().span(), "Duplicate ENVIRONMENT DIVISION");
          } else if (maxDivisionOrder > 2) {
            diagnostics.error(
                peek().span(),
                "ENVIRONMENT DIVISION is out of order (must precede DATA and PROCEDURE divisions)");
          }
          seenEnvironment = true;
          maxDivisionOrder = Math.max(maxDivisionOrder, 2);
          parseDivisionHeader("ENVIRONMENT");
          parseEnvironmentDivisionBody(
              duplicate ? new ArrayList<>() : repositoryEntries,
              duplicate ? new ArrayList<>() : fileControls);
        }
        case DATA -> {
          boolean duplicate = seenData;
          if (duplicate) {
            diagnostics.error(peek().span(), "Duplicate DATA DIVISION");
          } else if (maxDivisionOrder > 3) {
            diagnostics.error(
                peek().span(), "DATA DIVISION is out of order (must precede PROCEDURE DIVISION)");
          }
          seenData = true;
          maxDivisionOrder = Math.max(maxDivisionOrder, 3);
          parseDivisionHeader("DATA");
          parseDataDivisionBody(
              duplicate ? new ArrayList<>() : fileDescriptions,
              duplicate ? new ArrayList<>() : workingStorage);
        }
        case PROCEDURE -> {
          boolean duplicate = seenProcedure;
          if (duplicate) {
            diagnostics.error(peek().span(), "Duplicate PROCEDURE DIVISION");
          }
          seenProcedure = true;
          maxDivisionOrder = 4;
          parseDivisionHeader("PROCEDURE");
          parseProcedureDivisionBody(
              duplicate ? new ArrayList<>() : statements,
              duplicate ? new ArrayList<>() : paragraphs,
              duplicate ? new ArrayList<>() : sections);
        }
        case PROGRAM_ID -> {
          if (!seenIdentification && !reportedMissingIdentification) {
            diagnostics.error(
                peek().span(), "PROGRAM-ID must appear inside IDENTIFICATION DIVISION");
            reportedMissingIdentification = true;
          }
          parseProgramIdClause();
        }
        default -> {
          diagnostics.error(
              peek().span(),
              "Unexpected " + describeFound(peek()) + "; expected a division header");
          advance();
          while (!at(TokenType.EOF)
              && !isDivisionStart()
              && !at(TokenType.PROGRAM_ID)
              && !isEndProgramStart()) {
            advance();
          }
        }
      }
    }

    if (tokens.get(0).type() == TokenType.EOF) {
      diagnostics.error(tokens.get(0).span(), "Expected IDENTIFICATION DIVISION");
    } else {
      if (!seenIdentification && !reportedMissingIdentification) {
        diagnostics.error(tokens.get(0).span(), "Missing required IDENTIFICATION DIVISION");
      }
      if (!seenProcedure) {
        diagnostics.error(peek().span(), "Missing required PROCEDURE DIVISION");
      }
    }

    SourceSpan resolvedProgramIdSpan = programIdSpan != null ? programIdSpan : tokens.get(0).span();
    SourceSpan programSpan = computeProgramSpan();
    return new Program(
        programId,
        resolvedProgramIdSpan,
        repositoryEntries,
        fileControls,
        fileDescriptions,
        workingStorage,
        statements,
        paragraphs,
        sections,
        programSpan);
  }

  private SourceSpan computeProgramSpan() {
    Token first = tokens.get(0);
    if (first.type() == TokenType.EOF) {
      return first.span();
    }
    SourceSpan firstSpan = first.span();
    Token lastMatching = first;
    for (int i = tokens.size() - 1; i >= 0; i--) {
      Token tok = tokens.get(i);
      if (tok.type() != TokenType.EOF
          && tok.span().sourceName().equals(firstSpan.sourceName())
          && Objects.equals(tok.span().includedFrom(), firstSpan.includedFrom())) {
        lastMatching = tok;
        break;
      }
    }
    return span(firstSpan, lastMatching.span());
  }

  private void parseDivisionHeader(String divisionName) {
    Token divKw = peek();
    checkAreaA(divKw);
    advance();
    if (at(TokenType.DIVISION)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected 'DIVISION' after '" + divisionName + "', found " + describeFound(peek()));
    }
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected '.' after '" + divisionName + " DIVISION', found " + describeFound(peek()));
    }
  }

  private boolean isIdMetadataParagraphStart() {
    return at(TokenType.IDENT)
        && ID_METADATA_PARAGRAPHS.contains(peek().lexeme().toUpperCase(Locale.ROOT));
  }

  private void parseIdentificationDivisionBody() {
    while (!at(TokenType.EOF) && !isDivisionStart() && !isEndProgramStart()) {
      if (at(TokenType.PROGRAM_ID)) {
        parseProgramIdClause();
      } else if (isIdMetadataParagraphStart()) {
        checkAreaA(peek());
        advance(); // paragraph name
        match(TokenType.PERIOD);
        while (!at(TokenType.EOF)
            && !isDivisionStart()
            && !at(TokenType.PROGRAM_ID)
            && !isEndProgramStart()
            && !(isIdMetadataParagraphStart() && startsNewLine(pos))) {
          advance();
        }
      } else {
        diagnostics.error(
            peek().span(), "Unexpected " + describeFound(peek()) + " in IDENTIFICATION DIVISION");
        advance();
        while (!at(TokenType.EOF)
            && !isDivisionStart()
            && !at(TokenType.PROGRAM_ID)
            && !isIdMetadataParagraphStart()) {
          if (at(TokenType.PERIOD)) {
            advance();
            break;
          }
          advance();
        }
      }
    }
    if (!seenProgramId) {
      diagnostics.error(peek().span(), "Expected PROGRAM-ID in IDENTIFICATION DIVISION");
    }
  }

  private void parseProgramIdClause() {
    Token progIdTok = peek();
    checkAreaA(progIdTok);
    advance();
    boolean duplicate = seenProgramId;
    if (duplicate) {
      diagnostics.error(progIdTok.span(), "Duplicate PROGRAM-ID clause");
    }
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(peek().span(), "Expected '.' after PROGRAM-ID");
    }

    boolean parsedName = false;
    if (at(TokenType.IDENT)) {
      Token nameTok = advance();
      parsedName = true;
      if (!duplicate) {
        programId = nameTok.lexeme();
        programIdSpan = nameTok.span();
      }
    } else {
      diagnostics.error(
          peek().span(),
          "Expected program name identifier after PROGRAM-ID., found " + describeFound(peek()));
      if (programIdSpan == null) {
        programIdSpan = progIdTok.span();
      }
      // Avoid swallowing the next division header when the program name was simply omitted.
      boolean nextIsDivisionHeader = isDivisionStart() && atOffset(1, TokenType.DIVISION);
      if (!at(TokenType.PERIOD)
          && !at(TokenType.EOF)
          && !nextIsDivisionHeader
          && !at(TokenType.PROGRAM_ID)) {
        advance();
      }
    }

    if (at(TokenType.PERIOD)) {
      advance();
    } else if (parsedName) {
      diagnostics.error(peek().span(), "Expected '.' after PROGRAM-ID entry");
    }
    seenProgramId = true;
  }

  private void parseEnvironmentDivisionBody(
      List<RepositoryEntry> repositoryEntries, List<FileControlEntry> fileControls) {
    boolean seenConfig = false;
    boolean seenInputOutput = false;

    while (!at(TokenType.EOF) && !isDivisionStart()) {
      if (at(TokenType.CONFIGURATION)) {
        Token tok = peek();
        checkAreaA(tok);
        advance();
        boolean duplicateConfig = seenConfig;
        if (duplicateConfig) {
          diagnostics.error(tok.span(), "Duplicate CONFIGURATION SECTION");
        } else if (seenInputOutput) {
          diagnostics.error(tok.span(), "CONFIGURATION SECTION must precede INPUT-OUTPUT SECTION");
        }
        seenConfig = true;
        parseSectionHeaderTail("CONFIGURATION");
        if (isIdentAt(0, "REPOSITORY")) {
          parseRepositoryParagraph(duplicateConfig ? new ArrayList<>() : repositoryEntries);
        }
      } else if (at(TokenType.INPUT_OUTPUT)) {
        Token tok = peek();
        checkAreaA(tok);
        advance();
        boolean duplicateIo = seenInputOutput;
        if (duplicateIo) {
          diagnostics.error(tok.span(), "Duplicate INPUT-OUTPUT SECTION");
        }
        seenInputOutput = true;
        parseSectionHeaderTail("INPUT-OUTPUT");
        if (isIdentAt(0, "FILE-CONTROL")) {
          Token fcTok = peek();
          checkAreaA(fcTok);
          advance();
          if (at(TokenType.PERIOD)) {
            advance();
          } else {
            diagnostics.error(
                peek().span(), "Expected '.' after 'FILE-CONTROL', found " + describeFound(peek()));
          }
          parseFileControlEntries(duplicateIo ? new ArrayList<>() : fileControls);
        }
      } else {
        if (at(TokenType.WORKING_STORAGE)) {
          diagnostics.error(peek().span(), "WORKING-STORAGE SECTION must appear in DATA DIVISION");
        } else if (at(TokenType.IDENT) && atOffset(1, TokenType.SECTION)) {
          diagnostics.error(
              peek().span(),
              "Unsupported section '"
                  + peek().lexeme().toUpperCase(Locale.ROOT)
                  + " SECTION' in ENVIRONMENT DIVISION");
        } else {
          diagnostics.error(
              peek().span(), "Unexpected " + describeFound(peek()) + " in ENVIRONMENT DIVISION");
        }
        advance();
        while (!at(TokenType.EOF)
            && !isDivisionStart()
            && !at(TokenType.CONFIGURATION)
            && !at(TokenType.INPUT_OUTPUT)) {
          advance();
        }
      }
    }
  }

  private void parseRepositoryParagraph(List<RepositoryEntry> entries) {
    Token repoTok = peek();
    checkAreaA(repoTok);
    advance();
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(), "Expected '.' after 'REPOSITORY', found " + describeFound(peek()));
    }
    boolean hadPeriod = false;
    while (!at(TokenType.EOF)
        && !isDivisionStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      if (isIdentAt(0, "CLASS")) {
        hadPeriod = false;
        Token classTok = consumeAreaB();
        if (!at(TokenType.IDENT)) {
          diagnostics.error(
              peek().span(),
              "Expected class alias identifier after 'CLASS' in REPOSITORY, found "
                  + describeFound(peek()));
          while (!at(TokenType.EOF)
              && !at(TokenType.PERIOD)
              && !isDivisionStart()
              && !at(TokenType.CONFIGURATION)
              && !at(TokenType.INPUT_OUTPUT)
              && !isIdentAt(0, "CLASS")) {
            advance();
          }
          if (match(TokenType.PERIOD)) {
            hadPeriod = true;
          }
          continue;
        }
        Token aliasTok = advance();
        String alias = aliasTok.lexeme();
        SourceSpan aliasSpan = aliasTok.span();
        String className = alias;
        SourceSpan classNameSpan = aliasSpan;
        boolean sawIs = match(TokenType.IS);
        if (at(TokenType.STRING)) {
          Token strTok = advance();
          if (strTok.lexeme().isBlank()) {
            diagnostics.error(
                strTok.span(), "External class name in REPOSITORY must not be empty or blank");
          } else {
            className = strTok.lexeme();
            classNameSpan = strTok.span();
          }
        } else if (sawIs) {
          diagnostics.error(
              peek().span(),
              "Expected external class name string literal after 'IS' in REPOSITORY CLASS entry,"
                  + " found "
                  + describeFound(peek()));
        }
        entries.add(
            new RepositoryEntry(
                alias,
                className,
                aliasSpan,
                classNameSpan,
                span(classTok.span(), lastConsumed().span())));
        if (match(TokenType.PERIOD)) {
          hadPeriod = true;
          if (!isIdentAt(0, "CLASS")) {
            break;
          }
        }
      } else if (at(TokenType.PERIOD)) {
        advance();
        hadPeriod = true;
        break;
      } else {
        diagnostics.error(
            peek().span(),
            "Unexpected " + describeFound(peek()) + " in REPOSITORY paragraph; expected 'CLASS'");
        advance();
        while (!at(TokenType.EOF)
            && !at(TokenType.PERIOD)
            && !isDivisionStart()
            && !at(TokenType.CONFIGURATION)
            && !at(TokenType.INPUT_OUTPUT)
            && !isIdentAt(0, "CLASS")) {
          advance();
        }
        if (match(TokenType.PERIOD)) {
          hadPeriod = true;
        }
      }
    }
    if (!entries.isEmpty() && !hadPeriod) {
      diagnostics.error(peek().span(), "Expected '.' at end of REPOSITORY paragraph");
    }
  }

  private void parseFileControlEntries(List<FileControlEntry> fileControls) {
    while (!at(TokenType.EOF)
        && !isDivisionStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      int before = pos;
      if (isIdentAt(0, "SELECT")) {
        FileControlEntry entry = parseSelectEntry();
        if (entry != null) {
          fileControls.add(entry);
        }
      } else {
        diagnostics.error(
            peek().span(), "Expected 'SELECT' in FILE-CONTROL, found " + describeFound(peek()));
        advance();
        recoverSelectEntry();
      }
      if (pos == before && !at(TokenType.EOF)) {
        advance();
      }
    }
  }

  private FileControlEntry parseSelectEntry() {
    Token selectTok = consumeAreaB();
    boolean optional = false;
    if (isIdentAt(0, "OPTIONAL")) {
      advance();
      optional = true;
    }
    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected file name after 'SELECT', found " + describeFound(peek()));
      recoverSelectEntry();
      return null;
    }
    Token fileNameTok = advance();
    declaredFileNames.add(fileNameTok.lexeme().toUpperCase(Locale.ROOT));

    String assignTarget = null;
    boolean assignIsLiteral = false;
    SourceSpan assignSpan = null;
    boolean seenAssign = false;
    FileOrganization organization = FileOrganization.SEQUENTIAL;
    boolean seenOrganization = false;
    FileAccessMode accessMode = FileAccessMode.SEQUENTIAL;
    boolean seenAccess = false;
    IdentifierRef relativeKey = null;
    boolean seenRelativeKey = false;
    IdentifierRef recordKey = null;
    boolean seenRecordKey = false;
    List<AlternateKeySpec> alternateKeys = new ArrayList<>();
    IdentifierRef fileStatus = null;
    boolean seenFileStatus = false;
    boolean valid = true;

    while (!at(TokenType.EOF)
        && !at(TokenType.PERIOD)
        && !isDivisionStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !isIdentAt(0, "SELECT")) {
      int before = pos;
      if (isIdentAt(0, "ASSIGN")) {
        Token assignTok = advance();
        if (seenAssign) {
          diagnostics.error(assignTok.span(), "Duplicate ASSIGN clause in SELECT entry");
        }
        seenAssign = true;
        match(TokenType.TO);
        if (at(TokenType.STRING)) {
          Token strTok = advance();
          assignTarget = strTok.lexeme();
          assignIsLiteral = true;
          assignSpan = strTok.span();
        } else if (at(TokenType.IDENT)) {
          Token idTok = advance();
          assignTarget = idTok.lexeme();
          assignIsLiteral = false;
          assignSpan = idTok.span();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected file path literal or identifier after 'ASSIGN', found "
                  + describeFound(peek()));
          valid = false;
        }
      } else if (isIdentAt(0, "ORGANIZATION")) {
        Token orgTok = advance();
        if (seenOrganization) {
          diagnostics.error(orgTok.span(), "Duplicate ORGANIZATION clause in SELECT entry");
        }
        seenOrganization = true;
        match(TokenType.IS);
        if (isIdentAt(0, "LINE")) {
          advance();
          if (isIdentAt(0, "SEQUENTIAL")) {
            advance();
            organization = FileOrganization.LINE_SEQUENTIAL;
          } else {
            diagnostics.error(
                peek().span(),
                "Expected 'SEQUENTIAL' after 'LINE', found " + describeFound(peek()));
            valid = false;
          }
        } else if (isIdentAt(0, "SEQUENTIAL")) {
          advance();
          organization = FileOrganization.SEQUENTIAL;
        } else if (isIdentAt(0, "RELATIVE")) {
          advance();
          organization = FileOrganization.RELATIVE;
        } else if (isIdentAt(0, "INDEXED")) {
          advance();
          organization = FileOrganization.INDEXED;
        } else {
          diagnostics.error(
              peek().span(),
              "Expected 'SEQUENTIAL', 'LINE SEQUENTIAL', 'RELATIVE', or 'INDEXED' after"
                  + " 'ORGANIZATION', found "
                  + describeFound(peek()));
          valid = false;
        }
      } else if (isIdentAt(0, "ACCESS")) {
        Token accTok = advance();
        if (seenAccess) {
          diagnostics.error(accTok.span(), "Duplicate ACCESS MODE clause in SELECT entry");
        }
        seenAccess = true;
        if (isIdentAt(0, "MODE")) {
          advance();
        }
        match(TokenType.IS);
        if (isIdentAt(0, "SEQUENTIAL")) {
          advance();
          accessMode = FileAccessMode.SEQUENTIAL;
        } else if (isIdentAt(0, "RANDOM")) {
          advance();
          accessMode = FileAccessMode.RANDOM;
        } else if (isIdentAt(0, "DYNAMIC")) {
          advance();
          accessMode = FileAccessMode.DYNAMIC;
        } else {
          diagnostics.error(
              peek().span(),
              "Expected 'SEQUENTIAL', 'RANDOM', or 'DYNAMIC' in ACCESS MODE clause, found "
                  + describeFound(peek()));
          valid = false;
        }
      } else if (isIdentAt(0, "RELATIVE") && isIdentAt(1, "KEY")) {
        Token relTok = advance();
        advance(); // KEY
        if (seenRelativeKey) {
          diagnostics.error(relTok.span(), "Duplicate RELATIVE KEY clause in SELECT entry");
        }
        seenRelativeKey = true;
        match(TokenType.IS);
        IdentifierRef ref = parseIdentifierRef();
        if (ref != null) {
          relativeKey = ref;
        } else {
          valid = false;
        }
      } else if (isIdentAt(0, "RECORD") && isIdentAt(1, "KEY")) {
        Token recTok = advance();
        advance(); // KEY
        if (seenRecordKey) {
          diagnostics.error(recTok.span(), "Duplicate RECORD KEY clause in SELECT entry");
        }
        seenRecordKey = true;
        match(TokenType.IS);
        IdentifierRef ref = parseIdentifierRef();
        if (ref != null) {
          recordKey = ref;
        } else {
          valid = false;
        }
      } else if (isIdentAt(0, "ALTERNATE")) {
        Token altTok = advance();
        if (isIdentAt(0, "RECORD")) {
          advance();
        }
        if (isIdentAt(0, "KEY")) {
          advance();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected 'KEY' in ALTERNATE RECORD KEY clause, found " + describeFound(peek()));
          valid = false;
          continue;
        }
        match(TokenType.IS);
        IdentifierRef ref = parseIdentifierRef();
        if (ref == null) {
          valid = false;
          continue;
        }
        SourceSpan altEnd = ref.span();
        boolean withDuplicates = false;
        if (at(TokenType.WITH) && isIdentAt(1, "DUPLICATES")) {
          advance();
          altEnd = advance().span();
          withDuplicates = true;
        } else if (isIdentAt(0, "DUPLICATES")) {
          altEnd = advance().span();
          withDuplicates = true;
        }
        alternateKeys.add(new AlternateKeySpec(ref, withDuplicates, span(altTok.span(), altEnd)));
      } else if ((isIdentAt(0, "FILE") && isIdentAt(1, "STATUS")) || isIdentAt(0, "STATUS")) {
        Token statusTok = peek();
        if (isIdentAt(0, "FILE")) {
          advance();
        }
        advance(); // STATUS
        if (seenFileStatus) {
          diagnostics.error(statusTok.span(), "Duplicate FILE STATUS clause in SELECT entry");
        }
        seenFileStatus = true;
        match(TokenType.IS);
        IdentifierRef ref = parseIdentifierRef();
        if (ref != null) {
          fileStatus = ref;
        } else {
          valid = false;
        }
      } else {
        Token bad = advance();
        diagnostics.error(bad.span(), "Unexpected " + describeFound(bad) + " in SELECT entry");
        valid = false;
      }
      if (pos == before && !at(TokenType.EOF)) {
        advance();
      }
    }

    SourceSpan endSpan = previous().span();
    if (at(TokenType.PERIOD)) {
      endSpan = advance().span();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected '.' after SELECT entry for '"
              + fileNameTok.lexeme()
              + "', found "
              + describeFound(peek()));
    }

    if (!seenAssign || assignTarget == null || assignSpan == null) {
      if (!seenAssign) {
        diagnostics.error(
            fileNameTok.span(),
            "Missing required ASSIGN clause in SELECT for file '" + fileNameTok.lexeme() + "'");
      }
      return null;
    }
    if (!valid) {
      return null;
    }
    return new FileControlEntry(
        fileNameTok.lexeme(),
        fileNameTok.span(),
        optional,
        assignTarget,
        assignIsLiteral,
        assignSpan,
        organization,
        accessMode,
        relativeKey,
        recordKey,
        alternateKeys,
        fileStatus,
        span(selectTok.span(), endSpan));
  }

  private void recoverSelectEntry() {
    while (!at(TokenType.EOF)
        && !isDivisionStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !isIdentAt(0, "SELECT")) {
      if (at(TokenType.PERIOD)) {
        advance();
        return;
      }
      advance();
    }
  }

  private void parseSectionHeaderTail(String sectionName) {
    if (at(TokenType.SECTION)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected 'SECTION' after '" + sectionName + "', found " + describeFound(peek()));
    }
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected '.' after '" + sectionName + " SECTION', found " + describeFound(peek()));
    }
  }

  private void parseDataDivisionBody(
      List<FileDescription> fileDescriptions, List<DataItem> workingStorage) {
    boolean seenFileSection = false;
    boolean seenWorkingStorage = false;

    while (!at(TokenType.EOF) && !isDivisionStart()) {
      if (at(TokenType.WORKING_STORAGE)) {
        Token wsTok = peek();
        checkAreaA(wsTok);
        advance();
        boolean duplicate = seenWorkingStorage;
        if (duplicate) {
          diagnostics.error(wsTok.span(), "Duplicate WORKING-STORAGE SECTION");
        }
        seenWorkingStorage = true;
        parseSectionHeaderTail("WORKING-STORAGE");
        List<DataItem> targetList = duplicate ? new ArrayList<>() : workingStorage;
        while (!at(TokenType.EOF) && !isDivisionStart() && !isDataSectionStart()) {
          int before = pos;
          DataItem item = parseDataItem();
          if (item != null) {
            targetList.add(item);
          }
          if (pos == before && !at(TokenType.EOF)) {
            advance();
          }
        }
      } else if (isIdentAt(0, "FILE") && atOffset(1, TokenType.SECTION)) {
        Token fileTok = peek();
        checkAreaA(fileTok);
        advance();
        boolean duplicate = seenFileSection;
        if (duplicate) {
          diagnostics.error(fileTok.span(), "Duplicate FILE SECTION");
        } else if (seenWorkingStorage) {
          diagnostics.error(fileTok.span(), "FILE SECTION must precede WORKING-STORAGE SECTION");
        }
        seenFileSection = true;
        parseSectionHeaderTail("FILE");
        List<FileDescription> targetList = duplicate ? new ArrayList<>() : fileDescriptions;
        while (!at(TokenType.EOF) && !isDivisionStart() && !isDataSectionStart()) {
          int before = pos;
          if (isIdentAt(0, "FD")) {
            FileDescription fd = parseFileDescription();
            if (fd != null) {
              targetList.add(fd);
            }
          } else {
            diagnostics.error(
                peek().span(), "Expected 'FD' in FILE SECTION, found " + describeFound(peek()));
            advance();
            while (!at(TokenType.EOF)
                && !isDivisionStart()
                && !isDataSectionStart()
                && !isIdentAt(0, "FD")) {
              advance();
            }
          }
          if (pos == before && !at(TokenType.EOF)) {
            advance();
          }
        }
      } else if (at(TokenType.IDENT) && atOffset(1, TokenType.SECTION)) {
        Token secTok = advance();
        advance(); // SECTION
        match(TokenType.PERIOD);
        diagnostics.error(
            secTok.span(),
            "Unsupported section '"
                + secTok.lexeme().toUpperCase(Locale.ROOT)
                + " SECTION' in Phase 2");
        skipUntilDataSectionOrDivision();
      } else if ((at(TokenType.CONFIGURATION) || at(TokenType.INPUT_OUTPUT))
          && atOffset(1, TokenType.SECTION)) {
        Token secTok = advance();
        advance(); // SECTION
        match(TokenType.PERIOD);
        diagnostics.error(
            secTok.span(),
            "Section '"
                + secTok.lexeme().toUpperCase(Locale.ROOT)
                + " SECTION' must appear in ENVIRONMENT DIVISION");
        skipUntilDataSectionOrDivision();
      } else {
        if (at(TokenType.NUMBER)) {
          diagnostics.error(
              peek().span(),
              "Data items in DATA DIVISION must appear inside FILE SECTION or WORKING-STORAGE"
                  + " SECTION");
        } else {
          diagnostics.error(
              peek().span(), "Unexpected " + describeFound(peek()) + " in DATA DIVISION");
        }
        advance();
        skipUntilDataSectionOrDivision();
      }
    }
  }

  private FileDescription parseFileDescription() {
    Token fdTok = peek();
    checkAreaA(fdTok);
    advance(); // FD

    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected file name after 'FD', found " + describeFound(peek()));
      while (!at(TokenType.EOF)
          && !isDivisionStart()
          && !isDataSectionStart()
          && !isIdentAt(0, "FD")) {
        if (at(TokenType.PERIOD)) {
          advance();
          break;
        }
        advance();
      }
      return null;
    }
    Token fileNameTok = advance();
    RecordVaryingClause recordVarying = null;

    // Parse optional FD clauses until period.
    while (!at(TokenType.EOF)
        && !at(TokenType.PERIOD)
        && !isDivisionStart()
        && !isDataSectionStart()
        && !isIdentAt(0, "FD")
        && !(at(TokenType.NUMBER) && startsNewLine(pos) && isCobolLevelLexeme(peek().lexeme()))) {
      int before = pos;
      if (isIdentAt(0, "LABEL")) {
        advance();
        if (isIdentAt(0, "RECORD") || isIdentAt(0, "RECORDS")) {
          advance();
        }
        if (at(TokenType.IS) || isIdentAt(0, "ARE")) {
          advance();
        }
        if (isIdentAt(0, "STANDARD") || isIdentAt(0, "OMITTED")) {
          advance();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected 'STANDARD' or 'OMITTED' in LABEL RECORDS clause, found "
                  + describeFound(peek()));
        }
      } else if (isIdentAt(0, "RECORDING")) {
        advance();
        if (isIdentAt(0, "MODE")) {
          advance();
        }
        match(TokenType.IS);
        if (at(TokenType.IDENT)) {
          advance();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected recording mode after 'RECORDING', found " + describeFound(peek()));
        }
      } else if (isIdentAt(0, "BLOCK")) {
        advance();
        if (isIdentAt(0, "CONTAINS")) {
          advance();
        }
        if (at(TokenType.NUMBER)) {
          advance();
        }
        if (match(TokenType.TO) && at(TokenType.NUMBER)) {
          advance();
        }
        if (isIdentAt(0, "RECORDS") || isIdentAt(0, "CHARACTERS")) {
          advance();
        }
      } else if (isIdentAt(0, "RECORD")) {
        Token recTok = advance();
        if (isIdentAt(0, "CONTAINS")) {
          advance();
          Integer firstLen = null;
          Integer secondLen = null;
          if (at(TokenType.NUMBER)) {
            firstLen = parseNonNegativeIntToken(advance(), "RECORD CONTAINS length");
          }
          if (match(TokenType.TO)) {
            if (at(TokenType.NUMBER)) {
              secondLen = parseNonNegativeIntToken(advance(), "RECORD CONTAINS max length");
            } else {
              diagnostics.error(
                  peek().span(),
                  "Expected integer after 'TO' in RECORD CONTAINS clause, found "
                      + describeFound(peek()));
            }
          }
          if (isIdentAt(0, "CHARACTERS")) {
            advance();
          }
          if (secondLen != null) {
            if (recordVarying != null) {
              diagnostics.error(recTok.span(), "Duplicate RECORD VARYING clause in FD entry");
            } else {
              recordVarying =
                  new RecordVaryingClause(
                      firstLen, secondLen, null, span(recTok.span(), previous().span()));
            }
          }
        } else if ((at(TokenType.IS) && atOffset(1, TokenType.VARYING)) || at(TokenType.VARYING)) {
          match(TokenType.IS);
          advance(); // VARYING
          if (match(TokenType.IN)) {
            if (isIdentAt(0, "SIZE")) {
              advance();
            }
          } else if (isIdentAt(0, "SIZE")) {
            advance();
          }
          Integer minLen = null;
          Integer maxLen = null;
          IdentifierRef dependingOn = null;
          if (match(TokenType.FROM)) {
            if (at(TokenType.NUMBER)) {
              minLen = parseNonNegativeIntToken(advance(), "RECORD VARYING FROM length");
            } else {
              diagnostics.error(
                  peek().span(),
                  "Expected integer after 'FROM' in RECORD VARYING clause, found "
                      + describeFound(peek()));
            }
          }
          if (match(TokenType.TO)) {
            if (at(TokenType.NUMBER)) {
              maxLen = parseNonNegativeIntToken(advance(), "RECORD VARYING TO length");
            } else {
              diagnostics.error(
                  peek().span(),
                  "Expected integer after 'TO' in RECORD VARYING clause, found "
                      + describeFound(peek()));
            }
          }
          if (isIdentAt(0, "CHARACTERS")) {
            advance();
          }
          if (isIdentAt(0, "DEPENDING")) {
            advance();
            if (isIdentAt(0, "ON")) {
              advance();
            }
            dependingOn = parseIdentifierRef();
          }
          if (recordVarying != null) {
            diagnostics.error(recTok.span(), "Duplicate RECORD VARYING clause in FD entry");
          } else {
            recordVarying =
                new RecordVaryingClause(
                    minLen, maxLen, dependingOn, span(recTok.span(), previous().span()));
          }
        } else {
          diagnostics.error(
              peek().span(),
              "Expected 'CONTAINS' or 'VARYING' after 'RECORD' in FD entry, found "
                  + describeFound(peek()));
        }
      } else if (at(TokenType.DATA) && !atOffset(1, TokenType.DIVISION)) {
        advance();
        if (isIdentAt(0, "RECORD") || isIdentAt(0, "RECORDS")) {
          advance();
        }
        if (at(TokenType.IS) || isIdentAt(0, "ARE")) {
          advance();
        }
        while (at(TokenType.IDENT)
            && !isIdentAt(0, "LABEL")
            && !isIdentAt(0, "RECORDING")
            && !isIdentAt(0, "BLOCK")
            && !isIdentAt(0, "RECORD")
            && !isIdentAt(0, "FD")) {
          advance();
        }
      } else {
        Token bad = advance();
        diagnostics.error(bad.span(), "Unexpected " + describeFound(bad) + " in FD entry");
      }
      if (pos == before && !at(TokenType.EOF)) {
        advance();
      }
    }

    SourceSpan endSpan = previous().span();
    if (at(TokenType.PERIOD)) {
      endSpan = advance().span();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected '.' after FD '" + fileNameTok.lexeme() + "', found " + describeFound(peek()));
    }

    List<DataItem> records = new ArrayList<>();
    boolean prevInFileSection = inFileSection;
    inFileSection = true;
    try {
      while (!at(TokenType.EOF)
          && !isDivisionStart()
          && !isDataSectionStart()
          && !isIdentAt(0, "FD")) {
        int before = pos;
        DataItem item = parseDataItem();
        if (item != null) {
          records.add(item);
          endSpan = item.span();
        }
        if (pos == before && !at(TokenType.EOF)) {
          advance();
        }
      }
    } finally {
      inFileSection = prevInFileSection;
    }

    return new FileDescription(
        fileNameTok.lexeme(),
        fileNameTok.span(),
        records,
        recordVarying,
        span(fdTok.span(), endSpan));
  }

  private Integer parseNonNegativeIntToken(Token tok, String context) {
    try {
      int value = Integer.parseInt(tok.lexeme());
      if (value < 0) {
        diagnostics.error(tok.span(), context + " must be a non-negative integer");
        return null;
      }
      return value;
    } catch (NumberFormatException e) {
      diagnostics.error(tok.span(), context + " must be a non-negative integer");
      return null;
    }
  }

  private void skipUntilDataSectionOrDivision() {
    while (!at(TokenType.EOF) && !isDivisionStart() && !isDataSectionStart()) {
      advance();
    }
  }

  // -------------------------------------------------------------------------
  // WORKING-STORAGE and FILE SECTION data items (F11-F14)
  // -------------------------------------------------------------------------

  private DataItem parseDataItem() {
    if (!at(TokenType.NUMBER)) {
      Token bad = advance();
      diagnostics.error(
          bad.span(),
          "Expected level number in "
              + (inFileSection ? "FILE SECTION" : "WORKING-STORAGE SECTION")
              + ", found "
              + describeFound(bad));
      if (bad.type() != TokenType.PERIOD) {
        recoverDataItem();
      }
      return null;
    }

    Token levelTok = advance();
    String rawLevel = levelTok.lexeme();
    int level = parseLevelNumber(rawLevel);
    if (level == 1 || level == 77) {
      checkAreaA(levelTok);
    } else if ((level >= 2 && level <= 49) || level == 88) {
      // Valid subordinate and level-88 condition items (allowed in Area A or B).
    } else if (level == 66) {
      diagnostics.error(
          levelTok.span(), "Unsupported level number '66': RENAMES (level 66) is not supported");
      recoverDataItem();
      return null;
    } else {
      diagnostics.error(
          levelTok.span(), "Invalid level number '" + rawLevel + "': expected 01-49, 77, or 88");
      recoverDataItem();
      return null;
    }

    String name;
    boolean filler;
    if (at(TokenType.FILLER)) {
      advance();
      name = null;
      filler = true;
    } else if (at(TokenType.IDENT)
        && !(level == 88 && isIdentAt(0, "VALUES"))
        && !isContextualDataClauseStart()) {
      name = advance().lexeme();
      filler = false;
    } else if (at(TokenType.PERIOD)
        || isDataClauseStart(peek().type())
        || isContextualDataClauseStart()
        || (level == 88 && isIdentAt(0, "VALUES"))) {
      name = null;
      filler = true;
    } else {
      if (at(TokenType.EOF) || isDivisionStart() || isDataSectionStart()) {
        diagnostics.error(
            peek().span(), "Expected data item name after level number '" + rawLevel + "'");
      } else if (isKeywordToken(peek().type())) {
        diagnostics.error(
            peek().span(),
            "Expected data item name, found reserved keyword '" + peek().lexeme() + "'");
      } else {
        diagnostics.error(peek().span(), "Expected data item name, found " + describeFound(peek()));
      }
      recoverDataItem();
      return null;
    }

    if (level == 88 && filler) {
      diagnostics.error(levelTok.span(), "Level 88 condition item requires a condition name");
      recoverDataItem();
      return null;
    }

    String displayName = filler ? "FILLER" : name;
    PicClause pic = null;
    boolean seenPic = false;
    Usage usage = Usage.DISPLAY;
    boolean seenUsage = false;
    Literal initialValue = null;
    boolean seenValue = false;
    SignClause sign = null;
    boolean seenSign = false;
    String redefinesTarget = null;
    SourceSpan redefinesTargetSpan = null;
    boolean seenRedefines = false;
    OccursClause occurs = null;
    boolean seenOccurs = false;
    boolean justifiedRight = false;
    boolean seenJustified = false;
    boolean blankWhenZero = false;
    boolean seenBlankWhenZero = false;
    String objectClassAlias = null;
    SourceSpan objectClassAliasSpan = null;
    List<ConditionValue> conditionValues = new ArrayList<>();

    while (true) {
      if (at(TokenType.PERIOD)) {
        advance();
        break;
      }
      if (at(TokenType.REDEFINES)) {
        checkAreaB(peek());
        Token redefKw = advance();
        if (seenRedefines) {
          diagnostics.error(
              redefKw.span(), "Duplicate REDEFINES clause in data item '" + displayName + "'");
        } else if (seenPic
            || seenUsage
            || seenValue
            || seenSign
            || seenOccurs
            || seenJustified
            || seenBlankWhenZero) {
          diagnostics.error(
              redefKw.span(), "REDEFINES clause must immediately follow the data item name");
        }
        if (at(TokenType.IDENT) && !isDataSectionStart()) {
          Token targetTok = advance();
          if (!seenRedefines) {
            redefinesTarget = targetTok.lexeme();
            redefinesTargetSpan = targetTok.span();
          }
        } else {
          diagnostics.error(
              peek().span(),
              "Expected target data item name after REDEFINES, found " + describeFound(peek()));
        }
        seenRedefines = true;
      } else if (at(TokenType.PIC) || at(TokenType.PICTURE)) {
        checkAreaB(peek());
        Token picKw = advance();
        if (seenPic) {
          diagnostics.error(
              picKw.span(), "Duplicate PIC/PICTURE clause in data item '" + displayName + "'");
        }
        match(TokenType.IS);
        if (at(TokenType.PIC_STRING)) {
          Token picStr = advance();
          PicClause parsed = PicParser.parse(picStr.lexeme(), picStr.span(), diagnostics);
          if (!seenPic) {
            pic = parsed;
          }
        } else {
          diagnostics.error(
              peek().span(), "Expected PICTURE character-string after " + picKw.lexeme());
        }
        seenPic = true;
      } else if (at(TokenType.USAGE)) {
        checkAreaB(peek());
        Token usageKw = advance();
        if (seenUsage) {
          diagnostics.error(
              usageKw.span(), "Duplicate USAGE clause in data item '" + displayName + "'");
        }
        match(TokenType.IS);
        if (isIdentAt(0, "OBJECT")) {
          advance(); // OBJECT
          if (isIdentAt(0, "REFERENCE")) {
            advance(); // REFERENCE
            String parsedAlias = null;
            SourceSpan parsedAliasSpan = null;
            if (isObjectRefAliasToken()) {
              Token aliasTok = advance();
              parsedAlias = aliasTok.lexeme();
              parsedAliasSpan = aliasTok.span();
            }
            if (!seenUsage) {
              usage = Usage.OBJECT_REFERENCE;
              objectClassAlias = parsedAlias;
              objectClassAliasSpan = parsedAliasSpan;
            }
          } else {
            diagnostics.error(
                peek().span(),
                "Expected 'REFERENCE' after 'OBJECT' in USAGE clause, found "
                    + describeFound(peek()));
          }
        } else {
          Usage parsed = usageFromCurrentToken();
          if (parsed != null) {
            advance();
            if (!seenUsage) {
              usage = parsed;
            }
          } else {
            diagnostics.error(
                peek().span(),
                "Expected USAGE type (DISPLAY, COMP, COMP-1, COMP-2, COMP-3, COMP-4, COMP-5, "
                    + "BINARY, PACKED-DECIMAL, INDEX, OBJECT REFERENCE), found "
                    + describeFound(peek()));
            if (at(TokenType.IDENT) && !isDataSectionStart()) {
              advance();
            }
          }
        }
        seenUsage = true;
      } else if (isIdentAt(0, "OBJECT") && isIdentAt(1, "REFERENCE")) {
        checkAreaB(peek());
        Token objTok = advance(); // OBJECT
        advance(); // REFERENCE
        String parsedAlias = null;
        SourceSpan parsedAliasSpan = null;
        if (isObjectRefAliasToken()) {
          Token aliasTok = advance();
          parsedAlias = aliasTok.lexeme();
          parsedAliasSpan = aliasTok.span();
        }
        if (seenUsage) {
          diagnostics.error(
              objTok.span(), "Duplicate USAGE clause in data item '" + displayName + "'");
        } else {
          usage = Usage.OBJECT_REFERENCE;
          objectClassAlias = parsedAlias;
          objectClassAliasSpan = parsedAliasSpan;
        }
        seenUsage = true;
      } else if (usageFromCurrentToken() != null) {
        checkAreaB(peek());
        Usage parsed = usageFromCurrentToken();
        Token usageTok = advance();
        if (seenUsage) {
          diagnostics.error(
              usageTok.span(), "Duplicate USAGE clause in data item '" + displayName + "'");
        } else {
          usage = parsed;
        }
        seenUsage = true;
      } else if (at(TokenType.SIGN)) {
        checkAreaB(peek());
        Token signKw = advance();
        if (seenSign) {
          diagnostics.error(
              signKw.span(), "Duplicate SIGN clause in data item '" + displayName + "'");
        }
        match(TokenType.IS);
        SignPosition signPos = null;
        if (isIdentAt(0, "LEADING")) {
          advance();
          signPos = SignPosition.LEADING;
        } else if (isIdentAt(0, "TRAILING")) {
          advance();
          signPos = SignPosition.TRAILING;
        } else {
          diagnostics.error(
              peek().span(),
              "Expected LEADING or TRAILING after SIGN, found " + describeFound(peek()));
        }
        boolean separate = false;
        if (isIdentAt(0, "SEPARATE")) {
          advance();
          separate = true;
          if (isIdentAt(0, "CHARACTER")) {
            advance();
          }
        }
        if (!seenSign && signPos != null) {
          sign = new SignClause(signPos, separate, span(signKw.span(), lastConsumed().span()));
        }
        seenSign = true;
      } else if (at(TokenType.OCCURS)) {
        checkAreaB(peek());
        Token occursKw = advance();
        if (seenOccurs) {
          diagnostics.error(
              occursKw.span(), "Duplicate OCCURS clause in data item '" + displayName + "'");
        }
        Integer firstCount = parseOccursInteger("OCCURS");
        int minTimes = firstCount != null ? firstCount : 1;
        int maxTimes = minTimes;
        boolean hasToRange = false;
        if (match(TokenType.TO)) {
          hasToRange = true;
          Integer secondCount = parseOccursInteger("OCCURS ... TO");
          if (secondCount != null) {
            maxTimes = secondCount;
          }
        }
        match(TokenType.TIMES);
        IdentifierRef dependingOn = null;
        if (isIdentAt(0, "DEPENDING")) {
          advance();
          if (isIdentAt(0, "ON")) {
            advance();
          }
          if (at(TokenType.IDENT) && !isDataSectionStart()) {
            dependingOn = parseIdentifierRef();
          } else {
            diagnostics.error(
                peek().span(),
                "Expected data item name after DEPENDING ON, found " + describeFound(peek()));
          }
        } else if (hasToRange) {
          diagnostics.error(peek().span(), "OCCURS ... TO requires DEPENDING ON clause");
        }
        List<OccursKey> occursKeys = new ArrayList<>();
        List<String> indexedBy = new ArrayList<>();
        while (true) {
          if (isIdentAt(0, "ASCENDING") || isIdentAt(0, "DESCENDING")) {
            boolean ascending = isIdentAt(0, "ASCENDING");
            Token dirTok = advance();
            if (isIdentAt(0, "KEY")) {
              advance();
            }
            match(TokenType.IS);
            List<String> keyNames = new ArrayList<>();
            while (at(TokenType.IDENT)
                && !isDataSectionStart()
                && !isIdentAt(0, "VALUES")
                && !isIdentAt(0, "ASCENDING")
                && !isIdentAt(0, "DESCENDING")
                && !isIdentAt(0, "INDEXED")
                && !isContextualDataClauseStart()
                && !isMissingDataItemPeriodBoundary()) {
              keyNames.add(advance().lexeme());
            }
            if (keyNames.isEmpty()) {
              diagnostics.error(
                  peek().span(),
                  "Expected at least one key name after "
                      + (ascending ? "ASCENDING" : "DESCENDING")
                      + " KEY, found "
                      + describeFound(peek()));
            } else {
              occursKeys.add(
                  new OccursKey(ascending, keyNames, span(dirTok.span(), lastConsumed().span())));
            }
          } else if (isIdentAt(0, "INDEXED")) {
            advance();
            match(TokenType.BY);
            int beforeCount = indexedBy.size();
            while (at(TokenType.IDENT)
                && !isDataSectionStart()
                && !isIdentAt(0, "VALUES")
                && !isIdentAt(0, "ASCENDING")
                && !isIdentAt(0, "DESCENDING")
                && !isIdentAt(0, "INDEXED")
                && !isContextualDataClauseStart()
                && !isMissingDataItemPeriodBoundary()) {
              indexedBy.add(advance().lexeme());
            }
            if (indexedBy.size() == beforeCount) {
              diagnostics.error(
                  peek().span(),
                  "Expected at least one index name after INDEXED BY, found "
                      + describeFound(peek()));
            }
          } else {
            break;
          }
        }
        if (!seenOccurs && firstCount != null) {
          occurs =
              new OccursClause(
                  minTimes,
                  maxTimes,
                  dependingOn,
                  indexedBy,
                  occursKeys,
                  span(occursKw.span(), lastConsumed().span()));
        }
        seenOccurs = true;
      } else if (isIdentAt(0, "JUSTIFIED") || isIdentAt(0, "JUST")) {
        checkAreaB(peek());
        Token justTok = advance();
        if (seenJustified) {
          diagnostics.error(
              justTok.span(), "Duplicate JUSTIFIED clause in data item '" + displayName + "'");
        }
        if (isIdentAt(0, "RIGHT")) {
          advance();
        }
        justifiedRight = true;
        seenJustified = true;
      } else if (isIdentAt(0, "BLANK")) {
        checkAreaB(peek());
        Token blankTok = advance();
        if (seenBlankWhenZero) {
          diagnostics.error(
              blankTok.span(),
              "Duplicate BLANK WHEN ZERO clause in data item '" + displayName + "'");
        }
        match(TokenType.WHEN);
        if (match(TokenType.ZERO) || match(TokenType.ZEROS) || match(TokenType.ZEROES)) {
          blankWhenZero = true;
        } else {
          diagnostics.error(
              peek().span(),
              "Expected ZERO/ZEROS/ZEROES in BLANK WHEN ZERO clause, found "
                  + describeFound(peek()));
        }
        seenBlankWhenZero = true;
      } else if (at(TokenType.VALUE) || (level == 88 && isIdentAt(0, "VALUES"))) {
        checkAreaB(peek());
        Token valueKw = advance();
        if (seenValue) {
          diagnostics.error(
              valueKw.span(), "Duplicate VALUE clause in data item '" + displayName + "'");
        }
        if (level == 88) {
          if (!match(TokenType.IS) && isIdentAt(0, "ARE")) {
            advance();
          }
          boolean parsedAny = false;
          while (isValueLiteralStart() && !isMissingDataItemPeriodBoundary()) {
            Literal low = parseValueLiteral();
            if (low == null) {
              break;
            }
            Literal high = null;
            if (match(TokenType.THRU) || match(TokenType.THROUGH)) {
              high = parseValueLiteral();
              if (high == null) {
                break;
              }
            }
            if (!seenValue) {
              conditionValues.add(new ConditionValue(low, high));
            }
            parsedAny = true;
          }
          if (!parsedAny) {
            diagnostics.error(
                peek().span(), "Expected at least one literal value in level 88 VALUE clause");
          }
        } else {
          match(TokenType.IS);
          Literal parsedLit = parseValueLiteral();
          if (!seenValue && parsedLit != null) {
            initialValue = parsedLit;
          }
        }
        seenValue = true;
      } else if (isMissingDataItemPeriodBoundary()) {
        diagnostics.error(peek().span(), "Expected '.' at end of data item '" + displayName + "'");
        break;
      } else {
        Token bad = peek();
        if (bad.type() == TokenType.IDENT
            && UNSUPPORTED_DATA_CLAUSES.contains(bad.lexeme().toUpperCase(Locale.ROOT))) {
          diagnostics.error(
              bad.span(),
              "Unsupported data clause '" + bad.lexeme().toUpperCase(Locale.ROOT) + "' in Phase 1");
        } else {
          diagnostics.error(
              bad.span(),
              "Unexpected " + describeFound(bad) + " in data item '" + displayName + "'");
        }
        advance();
        recoverDataItem();
        break;
      }
    }

    return new DataItem(
        level,
        name,
        filler,
        pic,
        usage,
        seenUsage,
        initialValue,
        sign,
        redefinesTarget,
        redefinesTargetSpan,
        occurs,
        conditionValues,
        justifiedRight,
        blankWhenZero,
        objectClassAlias,
        objectClassAliasSpan,
        span(levelTok.span(), lastConsumed().span()));
  }

  private Integer parseOccursInteger(String context) {
    if (!at(TokenType.NUMBER)) {
      diagnostics.error(
          peek().span(),
          "Expected integer count after " + context + ", found " + describeFound(peek()));
      return null;
    }
    Token numTok = advance();
    String lex = numTok.lexeme();
    if (lex.indexOf('.') >= 0) {
      diagnostics.error(numTok.span(), "OCCURS count must be an integer, found '" + lex + "'");
      return null;
    }
    try {
      return Integer.parseInt(lex);
    } catch (NumberFormatException e) {
      diagnostics.error(numTok.span(), "OCCURS count '" + lex + "' is out of integer range");
      return null;
    }
  }

  private boolean isValueLiteralStart() {
    return switch (peek().type()) {
      case NUMBER,
          PLUS,
          MINUS,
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
          ALL ->
          true;
      default -> false;
    };
  }

  private boolean isMissingDataItemPeriodBoundary() {
    if (at(TokenType.EOF)
        || isDivisionStart()
        || isDataSectionStart()
        || isEndProgramStart()
        || (inFileSection && isIdentAt(0, "FD"))) {
      return true;
    }
    if (at(TokenType.NUMBER)) {
      String lex = peek().lexeme();
      if (startsNewLine(pos) && isCobolLevelLexeme(lex)) {
        return true;
      }
      if ((lex.equals("01") || lex.equals("77"))
          && (atOffset(1, TokenType.IDENT)
              || atOffset(1, TokenType.FILLER)
              || isDataClauseStart(peekAt(1).type()))) {
        return true;
      }
    }
    return false;
  }

  private Literal parseValueLiteral() {
    Token tok = peek();
    return switch (tok.type()) {
      case NUMBER -> {
        // Do not swallow the next line's data item level number after a truncated VALUE clause.
        if (startsNewLine(pos)
            && isCobolLevelLexeme(tok.lexeme())
            && (atOffset(1, TokenType.IDENT)
                || atOffset(1, TokenType.FILLER)
                || isDataClauseStart(peekAt(1).type()))) {
          diagnostics.error(
              tok.span(),
              "Expected literal or figurative constant in VALUE clause, found "
                  + describeFound(tok));
          yield null;
        }
        advance();
        yield NumericLiteral.of(tok.lexeme(), tok.span());
      }
      case PLUS, MINUS -> {
        Token signTok = advance();
        // Do not swallow the next line's data item level number after a truncated sign.
        boolean nextIsNewLineLevel =
            at(TokenType.NUMBER)
                && startsNewLine(pos)
                && isCobolLevelLexeme(peek().lexeme())
                && !atOffset(1, TokenType.PERIOD)
                && !atOffset(1, TokenType.EOF)
                && !isDataClauseStart(peekAt(1).type())
                && (atOffset(1, TokenType.IDENT)
                    || atOffset(1, TokenType.FILLER)
                    || (!peek().freeFormat()
                        && peek().span().startColumn() <= SourcePreprocessor.AREA_A_END));
        if (at(TokenType.NUMBER) && !nextIsNewLineLevel) {
          Token numTok = advance();
          yield NumericLiteral.of(
              signTok.lexeme() + numTok.lexeme(), span(signTok.span(), numTok.span()));
        }
        diagnostics.error(
            peek().span(),
            "Expected numeric literal after '" + signTok.lexeme() + "' in VALUE clause");
        yield null;
      }
      case STRING -> {
        advance();
        yield new StringLiteral(tok.lexeme(), tok.span());
      }
      case SPACE, SPACES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.SPACE, tok.span());
      }
      case ZERO, ZEROS, ZEROES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.ZERO, tok.span());
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.HIGH_VALUE, tok.span());
      }
      case LOW_VALUE, LOW_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.LOW_VALUE, tok.span());
      }
      case QUOTE, QUOTES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.QUOTE, tok.span());
      }
      case NULL, NULLS -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.NULL, tok.span());
      }
      case ALL -> parseAllFigurative();
      default -> {
        diagnostics.error(
            tok.span(),
            "Expected literal or figurative constant in VALUE clause, found " + describeFound(tok));
        if (at(TokenType.IDENT) && !isDataSectionStart()) {
          advance();
        }
        yield null;
      }
    };
  }

  private FigurativeLiteral parseAllFigurative() {
    Token allTok = advance();
    Token next = peek();
    return switch (next.type()) {
      case STRING -> {
        advance();
        if (next.lexeme().isEmpty()) {
          diagnostics.error(next.span(), "ALL figurative literal cannot be empty");
          yield null;
        }
        yield new FigurativeLiteral(
            FigurativeKind.ALL, next.lexeme(), span(allTok.span(), next.span()));
      }
      case SPACE, SPACES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.SPACE, span(allTok.span(), next.span()));
      }
      case ZERO, ZEROS, ZEROES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.ZERO, span(allTok.span(), next.span()));
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.HIGH_VALUE, span(allTok.span(), next.span()));
      }
      case LOW_VALUE, LOW_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.LOW_VALUE, span(allTok.span(), next.span()));
      }
      case QUOTE, QUOTES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.QUOTE, span(allTok.span(), next.span()));
      }
      default -> {
        diagnostics.error(
            next.span(),
            "Expected non-numeric literal or figurative constant after ALL, found "
                + describeFound(next));
        yield null;
      }
    };
  }

  private void recoverDataItem() {
    while (!at(TokenType.EOF)
        && !isDivisionStart()
        && !isDataSectionStart()
        && !isEndProgramStart()
        && !(inFileSection && isIdentAt(0, "FD"))) {
      if (at(TokenType.PERIOD)) {
        advance();
        return;
      }
      if (at(TokenType.NUMBER) && startsNewLine(pos) && isCobolLevelLexeme(peek().lexeme())) {
        return;
      }
      advance();
    }
  }

  private static int parseLevelNumber(String raw) {
    int len = raw.length();
    if (len < 1 || len > 2) {
      return -1;
    }
    int val = 0;
    for (int i = 0; i < len; i++) {
      char ch = raw.charAt(i);
      if (ch < '0' || ch > '9') {
        return -1;
      }
      val = val * 10 + (ch - '0');
    }
    return val;
  }

  private static boolean isCobolLevelLexeme(String raw) {
    int n = parseLevelNumber(raw);
    return (n >= 1 && n <= 49) || n == 66 || n == 77 || n == 88;
  }

  private static Usage usageFromToken(TokenType type) {
    return switch (type) {
      case DISPLAY -> Usage.DISPLAY;
      case COMP -> Usage.COMP;
      case COMP_1 -> Usage.COMP_1;
      case COMP_2 -> Usage.COMP_2;
      case COMP_3 -> Usage.COMP_3;
      case COMP_4 -> Usage.COMP_4;
      case BINARY -> Usage.BINARY;
      case PACKED_DECIMAL -> Usage.PACKED_DECIMAL;
      default -> null;
    };
  }

  private Usage usageFromCurrentToken() {
    Usage fromTok = usageFromToken(peek().type());
    if (fromTok != null) {
      return fromTok;
    }
    if (isIdentAt(0, "COMP-5") || isIdentAt(0, "COMPUTATIONAL-5")) {
      return Usage.COMP_5;
    }
    if (isIdentAt(0, "INDEX")) {
      return Usage.INDEX;
    }
    return null;
  }

  private boolean isContextualDataClauseStart() {
    if (!at(TokenType.IDENT)) {
      return false;
    }
    String u = peek().lexeme().toUpperCase(Locale.ROOT);
    if (u.equals("OBJECT")) {
      return isIdentAt(1, "REFERENCE");
    }
    if (u.equals("JUSTIFIED") || u.equals("JUST")) {
      return isIdentAt(1, "RIGHT");
    }
    if (u.equals("BLANK")) {
      return isIdentAt(1, "WHEN")
          || atOffset(1, TokenType.ZERO)
          || atOffset(1, TokenType.ZEROS)
          || atOffset(1, TokenType.ZEROES);
    }
    return u.equals("COMP-5")
        || u.equals("COMPUTATIONAL-5")
        || UNSUPPORTED_DATA_CLAUSES.contains(u);
  }

  private boolean isObjectRefAliasToken() {
    return at(TokenType.IDENT)
        && !isDataSectionStart()
        && !isContextualDataClauseStart()
        && !isIdentAt(0, "JUSTIFIED")
        && !isIdentAt(0, "JUST")
        && !isIdentAt(0, "BLANK")
        && !isMissingDataItemPeriodBoundary();
  }

  private static boolean isDataClauseStart(TokenType type) {
    return type == TokenType.PIC
        || type == TokenType.PICTURE
        || type == TokenType.USAGE
        || type == TokenType.VALUE
        || type == TokenType.REDEFINES
        || type == TokenType.OCCURS
        || type == TokenType.SIGN
        || usageFromToken(type) != null;
  }

  private static boolean isKeywordToken(TokenType type) {
    return switch (type) {
      case IDENT,
          NUMBER,
          STRING,
          PIC_STRING,
          PLUS,
          MINUS,
          STAR,
          SLASH,
          STAR_STAR,
          EQ,
          GT,
          LT,
          GE,
          LE,
          LPAREN,
          RPAREN,
          PERIOD,
          COLON,
          EOF ->
          false;
      default -> true;
    };
  }

  // -------------------------------------------------------------------------
  // PROCEDURE DIVISION & sentences (F16-F25)
  // -------------------------------------------------------------------------

  private void parseProcedureDivisionBody(
      List<Statement> leadingStatements,
      List<Paragraph> topLevelParagraphs,
      List<ProcedureSection> sections) {
    String currentSectionName = null;
    SourceSpan currentSectionStart = null;
    SourceSpan currentSectionEnd = null;
    List<Statement> currentSectionLeading = null;
    List<Paragraph> currentSectionParagraphs = null;

    String currentParaName = null;
    SourceSpan currentParaStart = null;
    SourceSpan currentParaEnd = null;
    List<Statement> currentParaStatements = null;

    while (!isAtProcedureEnd()) {
      if (match(TokenType.PERIOD)) {
        continue;
      }
      if (at(TokenType.ELSE)) {
        Token tok = advance();
        diagnostics.error(tok.span(), "Unexpected 'ELSE' without matching 'IF'");
        continue;
      }
      if (at(TokenType.WHEN)) {
        Token tok = advance();
        diagnostics.error(tok.span(), "Unexpected 'WHEN' without matching 'EVALUATE'");
        continue;
      }
      String strayVerb = matchingVerbForTerminator(peek().type());
      if (strayVerb != null) {
        Token tok = advance();
        diagnostics.error(
            tok.span(),
            "Unexpected '" + endTokenName(tok.type()) + "' without matching '" + strayVerb + "'");
        continue;
      }
      if (!isDeferredStatementOrTerminatorStart() && isProcedureNameToken(peek())) {
        if (atOffset(1, TokenType.SECTION)) {
          // Flush open paragraph into current section or top-level paragraphs
          if (currentParaName != null) {
            Paragraph para =
                new Paragraph(
                    currentParaName, currentParaStatements, span(currentParaStart, currentParaEnd));
            if (currentSectionName != null) {
              currentSectionParagraphs.add(para);
              currentSectionEnd = para.span();
            } else {
              topLevelParagraphs.add(para);
            }
            currentParaName = null;
            currentParaStart = null;
            currentParaEnd = null;
            currentParaStatements = null;
          }
          // Flush open section
          if (currentSectionName != null) {
            sections.add(
                new ProcedureSection(
                    currentSectionName,
                    currentSectionLeading,
                    currentSectionParagraphs,
                    span(currentSectionStart, currentSectionEnd)));
          }
          Token nameTok = peek();
          checkAreaA(nameTok);
          advance(); // name
          Token secTok = advance(); // SECTION
          Token endTok = secTok;
          if (match(TokenType.PERIOD)) {
            endTok = lastConsumed();
          } else {
            diagnostics.error(
                peek().span(), "Expected '.' after '" + nameTok.lexeme() + " SECTION'");
          }
          currentSectionName = nameTok.lexeme();
          currentSectionStart = nameTok.span();
          currentSectionEnd = endTok.span();
          currentSectionLeading = new ArrayList<>();
          currentSectionParagraphs = new ArrayList<>();
          continue;
        }
        if (atOffset(1, TokenType.PERIOD)) {
          if (currentParaName != null) {
            Paragraph para =
                new Paragraph(
                    currentParaName, currentParaStatements, span(currentParaStart, currentParaEnd));
            if (currentSectionName != null) {
              currentSectionParagraphs.add(para);
              currentSectionEnd = para.span();
            } else {
              topLevelParagraphs.add(para);
            }
          }
          Token nameTok = peek();
          checkAreaA(nameTok);
          advance(); // name
          Token dotTok = advance(); // PERIOD
          currentParaName = nameTok.lexeme();
          currentParaStart = nameTok.span();
          currentParaEnd = dotTok.span();
          currentParaStatements = new ArrayList<>();
          continue;
        }
      }

      boolean parsedAny = false;
      unterminatedBlockAtProcedureEnd = false;
      while (!isAtProcedureEnd() && !at(TokenType.PERIOD)) {
        if (parsedAny && isProcedureHeaderStart()) {
          break;
        }
        if (at(TokenType.ELSE)) {
          Token tok = advance();
          diagnostics.error(tok.span(), "Unexpected 'ELSE' without matching 'IF'");
          parsedAny = true;
          continue;
        }
        if (at(TokenType.WHEN)) {
          Token tok = advance();
          diagnostics.error(tok.span(), "Unexpected 'WHEN' without matching 'EVALUATE'");
          parsedAny = true;
          continue;
        }
        String innerStrayVerb = matchingVerbForTerminator(peek().type());
        if (innerStrayVerb != null) {
          Token tok = advance();
          diagnostics.error(
              tok.span(),
              "Unexpected '"
                  + endTokenName(tok.type())
                  + "' without matching '"
                  + innerStrayVerb
                  + "'");
          parsedAny = true;
          continue;
        }
        int before = pos;
        Statement stmt = parseStatement();
        if (stmt != null) {
          if (currentParaName != null) {
            currentParaStatements.add(stmt);
            currentParaEnd = stmt.span();
          } else if (currentSectionName != null) {
            currentSectionLeading.add(stmt);
            currentSectionEnd = stmt.span();
          } else {
            leadingStatements.add(stmt);
          }
        }
        parsedAny = true;
        if (pos == before && !isAtProcedureEnd()) {
          advance();
        }
      }

      if (match(TokenType.PERIOD)) {
        continue;
      }
      if (parsedAny && !unterminatedBlockAtProcedureEnd) {
        diagnostics.error(
            peek().span(), "Expected '.' at end of sentence before " + describeFound(peek()));
      }
    }

    // Flush trailing paragraph and section at end of PROCEDURE DIVISION.
    if (currentParaName != null) {
      Paragraph para =
          new Paragraph(
              currentParaName, currentParaStatements, span(currentParaStart, currentParaEnd));
      if (currentSectionName != null) {
        currentSectionParagraphs.add(para);
        currentSectionEnd = para.span();
      } else {
        topLevelParagraphs.add(para);
      }
    }
    if (currentSectionName != null) {
      sections.add(
          new ProcedureSection(
              currentSectionName,
              currentSectionLeading,
              currentSectionParagraphs,
              span(currentSectionStart, currentSectionEnd)));
    }
  }

  private boolean isProcedureNameToken(Token tok) {
    return tok.type() == TokenType.IDENT
        || (tok.type() == TokenType.NUMBER && isIntegerLexeme(tok.lexeme()));
  }

  private boolean isProcedureHeaderStart() {
    return !isDeferredStatementOrTerminatorStart()
        && isProcedureNameToken(peek())
        && (atOffset(1, TokenType.SECTION) || atOffset(1, TokenType.PERIOD));
  }

  private Statement parseStatement() {
    return switch (peek().type()) {
      case DISPLAY -> parseDisplayStmt();
      case MOVE -> parseMoveStmt();
      case ADD -> parseAddStmt();
      case SUBTRACT -> parseSubtractStmt();
      case MULTIPLY -> parseMultiplyStmt();
      case DIVIDE -> parseDivideStmt();
      case COMPUTE -> parseComputeStmt();
      case IF -> parseIfStmt();
      case STOP -> parseStopRunStmt();
      case GOBACK -> parseGobackStmt();
      case CONTINUE -> parseContinueStmt();
      case ACCEPT -> parseAcceptStmt();
      case SET -> parseSetStmt();
      case INITIALIZE -> parseInitializeStmt();
      case PERFORM -> parsePerformStmt();
      case EVALUATE -> parseEvaluateStmt();
      case EXIT -> parseExitStmt();
      case OPEN -> parseOpenStmt();
      case CLOSE -> parseCloseStmt();
      case READ -> parseReadStmt();
      case WRITE -> parseWriteStmt();
      case REWRITE -> parseRewriteStmt();
      case UNSTRING -> parseUnstringStmt();
      case INSPECT -> parseInspectStmt();
      case SEARCH -> parseSearchStmt();
      case INVOKE -> parseInvokeStmt();
      default -> {
        if (isIdentAt(0, "GO") && atOffset(1, TokenType.TO)) {
          yield parseGoToStmt();
        }
        if (isIdentAt(0, "STRING")) {
          yield parseStringStmt();
        }
        if (isIdentAt(0, "START")) {
          yield parseStartStmt();
        }
        if (isIdentAt(0, "DELETE")) {
          yield parseDeleteStmt();
        }
        yield parseDeferredOrUnexpectedStatement();
      }
    };
  }

  private Statement parseDeferredOrUnexpectedStatement() {
    if (isSizeErrorStart()) {
      Token startTok = peek();
      consumeSizeErrorHeader();
      diagnostics.error(
          startTok.span(), "Unexpected 'ON SIZE ERROR' without matching arithmetic statement");
      return null;
    }
    if (isOverflowStart()) {
      Token startTok = peek();
      consumeOverflowHeader();
      diagnostics.error(
          startTok.span(), "Unexpected 'ON OVERFLOW' without matching STRING/UNSTRING statement");
      return null;
    }
    if (isExceptionStart()) {
      Token startTok = peek();
      consumeExceptionHeader();
      diagnostics.error(
          startTok.span(), "Unexpected 'ON EXCEPTION' without matching INVOKE statement");
      return null;
    }
    if ((isIdentAt(0, "AT") && isIdentAt(1, "END")) || isNotAtEndStart()) {
      Token startTok = peek();
      consumeAtEndHeader();
      diagnostics.error(startTok.span(), "Unexpected 'AT END' without matching 'READ' statement");
      return null;
    }
    if (isInvalidKeyStart()) {
      Token startTok = peek();
      consumeInvalidKeyHeader();
      diagnostics.error(
          startTok.span(),
          "Unexpected 'INVALID KEY' without matching READ/WRITE/REWRITE/START/DELETE statement");
      return null;
    }
    if (at(TokenType.WHEN)) {
      Token tok = advance();
      diagnostics.error(tok.span(), "Unexpected 'WHEN' without matching 'EVALUATE'");
      return null;
    }
    String strayVerb = matchingVerbForTerminator(peek().type());
    if (strayVerb != null) {
      Token tok = advance();
      diagnostics.error(
          tok.span(),
          "Unexpected '" + endTokenName(tok.type()) + "' without matching '" + strayVerb + "'");
      return null;
    }
    if (at(TokenType.ROUNDED)) {
      Token rounded = advance();
      diagnostics.error(rounded.span(), "Unexpected 'ROUNDED' without matching arithmetic target");
      return null;
    }
    if (at(TokenType.IDENT)) {
      String upper = peek().lexeme().toUpperCase(Locale.ROOT);
      if (upper.equals("NEXT") && isIdentAt(1, "SENTENCE")) {
        Token nextTok = advance();
        advance(); // SENTENCE
        diagnostics.error(nextTok.span(), "'NEXT SENTENCE' is not supported in Phase 1");
        return null;
      }
    }
    Token bad = advance();
    diagnostics.error(bad.span(), "Unexpected " + describeFound(bad) + "; expected a statement");
    synchronizeToStatementOrPeriod();
    return null;
  }

  // -------------------------------------------------------------------------
  // M2.5: Sequential File I/O statements (OPEN, CLOSE, READ, WRITE, REWRITE)
  // -------------------------------------------------------------------------

  private OpenMode parseOpenModeIfPresent() {
    if (!at(TokenType.IDENT)) {
      return null;
    }
    return switch (peek().lexeme().toUpperCase(Locale.ROOT)) {
      case "INPUT" -> OpenMode.INPUT;
      case "OUTPUT" -> OpenMode.OUTPUT;
      case "EXTEND" -> OpenMode.EXTEND;
      case "I-O" -> OpenMode.I_O;
      default -> null;
    };
  }

  private Statement parseOpenStmt() {
    Token startTok = consumeAreaB();
    List<OpenStmt.OpenEntry> entries = new ArrayList<>();
    SourceSpan endSpan = startTok.span();

    while (!isAtProcedureEnd() && !at(TokenType.PERIOD)) {
      OpenMode mode = parseOpenModeIfPresent();
      if (mode == null) {
        break;
      }
      Token modeTok = advance();
      endSpan = modeTok.span();
      int countForMode = 0;
      while (at(TokenType.IDENT)
          && parseOpenModeIfPresent() == null
          && !isDeferredKeywordAtCurrentPos(true, activeSizeErrorDepth > 0)
          && !(activeAtEndDepth > 0 && isOnAtEndStart())) {
        Token fileTok = advance();
        entries.add(new OpenStmt.OpenEntry(mode, fileTok.lexeme(), fileTok.span()));
        endSpan = fileTok.span();
        countForMode++;
      }
      if (countForMode == 0) {
        diagnostics.error(
            peek().span(),
            "Expected file name after 'OPEN "
                + modeTok.lexeme().toUpperCase(Locale.ROOT)
                + "', found "
                + describeFound(peek()));
      }
    }

    if (entries.isEmpty()) {
      diagnostics.error(
          peek().span(),
          "Expected INPUT, OUTPUT, EXTEND, or I-O after 'OPEN', found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    return new OpenStmt(entries, span(startTok.span(), endSpan));
  }

  private Statement parseCloseStmt() {
    Token startTok = consumeAreaB();
    List<CloseStmt.CloseEntry> entries = new ArrayList<>();
    SourceSpan endSpan = startTok.span();

    while (at(TokenType.IDENT)
        && !isDeferredKeywordAtCurrentPos(true, activeSizeErrorDepth > 0)
        && !(activeAtEndDepth > 0 && isOnAtEndStart())) {
      Token fileTok = advance();
      entries.add(new CloseStmt.CloseEntry(fileTok.lexeme(), fileTok.span()));
      endSpan = fileTok.span();
      if (match(TokenType.WITH)) {
        endSpan = previous().span();
      }
      if (at(TokenType.NO) && isIdentAt(1, "REWIND")) {
        advance(); // NO
        endSpan = advance().span(); // REWIND
      } else if (isIdentAt(0, "LOCK")) {
        endSpan = advance().span();
      }
    }

    if (entries.isEmpty()) {
      diagnostics.error(
          peek().span(), "Expected file name after 'CLOSE', found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    return new CloseStmt(entries, span(startTok.span(), endSpan));
  }

  private record AtEndResult(List<Statement> atEnd, List<Statement> notAtEnd) {
    static final AtEndResult EMPTY = new AtEndResult(List.of(), List.of());
  }

  private Statement parseReadStmt() {
    Token startTok = consumeAreaB();
    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected file name after 'READ', found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = advance();

    boolean nextRecord = false;
    boolean previousRecord = false;
    if (isIdentAt(0, "NEXT") && !isIdentAt(1, "SENTENCE")) {
      advance();
      nextRecord = true;
      if (isIdentAt(0, "RECORD")) {
        advance();
      }
    } else if (isIdentAt(0, "PREVIOUS")) {
      advance();
      previousRecord = true;
      if (isIdentAt(0, "RECORD")) {
        advance();
      }
    } else if (isIdentAt(0, "RECORD")) {
      advance();
    }

    IdentifierRef intoTarget = null;
    if (match(TokenType.INTO)) {
      intoTarget = parseIdentifierRef();
      if (intoTarget == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
    }

    IdentifierRef keyRef = null;
    if (isIdentAt(0, "KEY")) {
      advance();
      match(TokenType.IS);
      keyRef = parseIdentifierRef();
      if (keyRef == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
    }

    List<Statement> atEnd = List.of();
    List<Statement> notAtEnd = List.of();
    List<Statement> invalidKey = List.of();
    List<Statement> notInvalidKey = List.of();
    if (isInvalidKeyStart()) {
      InvalidKeyResult ik = parseInvalidKeyClauses("READ", TokenType.END_READ, startTok);
      invalidKey = ik.invalidKey();
      notInvalidKey = ik.notInvalidKey();
    } else if (isAtEndStart()) {
      AtEndResult atEndResult = parseAtEndClauses(startTok);
      atEnd = atEndResult.atEnd();
      notAtEnd = atEndResult.notAtEnd();
    } else {
      matchAreaBClause(TokenType.END_READ);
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
        span(startTok.span(), previous().span()));
  }

  private record InvalidKeyResult(List<Statement> invalidKey, List<Statement> notInvalidKey) {
    static final InvalidKeyResult EMPTY = new InvalidKeyResult(List.of(), List.of());
  }

  private InvalidKeyResult parseInvalidKeyClauses(String verb, TokenType endToken, Token startTok) {
    if (!isInvalidKeyStart()) {
      matchAreaBClause(endToken);
      return InvalidKeyResult.EMPTY;
    }
    if (!enterNesting(peek())) {
      synchronizeToPeriod();
      return InvalidKeyResult.EMPTY;
    }
    activeTerminators.push(endToken);
    activeInvalidKeyDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> invalidKey = new ArrayList<>();
      List<Statement> notInvalidKey = new ArrayList<>();
      boolean sawInvalidKey = false;

      if (isOnInvalidKeyStart()) {
        sawInvalidKey = true;
        Token clauseStart = consumeInvalidKeyHeader();
        boolean onAttempted = false;
        openInvalidKeyAwaitingNot++;
        holdingNotSlot = true;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(endToken)
            && !isNotInvalidKeyStart()
            && !isEnclosingScopeBoundary(endToken)) {
          if (isOnInvalidKeyStart()) {
            Token dup = consumeInvalidKeyHeader();
            diagnostics.error(
                dup.span(), "Duplicate 'INVALID KEY' clause in " + verb + " statement");
            onAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            invalidKey.add(stmt);
          }
          onAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (invalidKey.isEmpty() && !onAttempted) {
          diagnostics.error(
              clauseStart.span(), "'INVALID KEY' clause requires at least one statement");
        }
      }

      if (isNotInvalidKeyStart()) {
        if (holdingNotSlot) {
          openInvalidKeyAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = consumeInvalidKeyHeader();
        boolean notAttempted = false;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(endToken)
            && !isEnclosingScopeBoundary(endToken)
            && !(isNotInvalidKeyStart() && openInvalidKeyAwaitingNot > 0)) {
          if (isOnInvalidKeyStart()) {
            Token badOn = consumeInvalidKeyHeader();
            diagnostics.error(
                badOn.span(),
                sawInvalidKey
                    ? "Duplicate 'INVALID KEY' clause in " + verb + " statement"
                    : "'INVALID KEY' must precede 'NOT INVALID KEY' in " + verb + " statement");
            notAttempted = true;
            continue;
          }
          if (isNotInvalidKeyStart()) {
            Token dupNot = consumeInvalidKeyHeader();
            diagnostics.error(
                dupNot.span(), "Duplicate 'NOT INVALID KEY' clause in " + verb + " statement");
            notAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            notInvalidKey.add(stmt);
          }
          notAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (notInvalidKey.isEmpty() && !notAttempted) {
          diagnostics.error(
              clauseStart.span(), "'NOT INVALID KEY' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        openInvalidKeyAwaitingNot--;
        holdingNotSlot = false;
      }

      if (at(endToken)) {
        consumeAreaB();
      } else if (at(TokenType.PERIOD)
          || isEnclosingScopeBoundary(endToken)
          || (isNotInvalidKeyStart() && openInvalidKeyAwaitingNot > 0)) {
        // Leave enclosing boundary unconsumed for outer scope.
      } else {
        diagnostics.error(
            startTok.span(),
            "Unterminated "
                + verb
                + " statement: expected '"
                + endTokenName(endToken)
                + "' or '.' before "
                + describeFound(peek()));
        unterminatedBlockAtProcedureEnd = true;
      }

      return new InvalidKeyResult(invalidKey, notInvalidKey);
    } finally {
      if (holdingNotSlot) {
        openInvalidKeyAwaitingNot--;
      }
      activeInvalidKeyDepth--;
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private AtEndResult parseAtEndClauses(Token startTok) {
    if (!isAtEndStart()) {
      matchAreaBClause(TokenType.END_READ);
      return AtEndResult.EMPTY;
    }
    if (!enterNesting(peek())) {
      synchronizeToPeriod();
      return AtEndResult.EMPTY;
    }
    activeTerminators.push(TokenType.END_READ);
    activeAtEndDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> atEnd = new ArrayList<>();
      List<Statement> notAtEnd = new ArrayList<>();
      boolean sawAtEnd = false;

      if (isOnAtEndStart()) {
        sawAtEnd = true;
        Token clauseStart = consumeAtEndHeader();
        boolean onAttempted = false;
        openAtEndAwaitingNot++;
        holdingNotSlot = true;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(TokenType.END_READ)
            && !isNotAtEndStart()
            && !isEnclosingScopeBoundary(TokenType.END_READ)) {
          if (isOnAtEndStart()) {
            Token dup = consumeAtEndHeader();
            diagnostics.error(dup.span(), "Duplicate 'AT END' clause in READ statement");
            onAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            atEnd.add(stmt);
          }
          onAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (atEnd.isEmpty() && !onAttempted) {
          diagnostics.error(clauseStart.span(), "'AT END' clause requires at least one statement");
        }
      }

      if (isNotAtEndStart()) {
        if (holdingNotSlot) {
          openAtEndAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = consumeAtEndHeader();
        boolean notAttempted = false;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(TokenType.END_READ)
            && !isEnclosingScopeBoundary(TokenType.END_READ)
            && !(isNotAtEndStart() && openAtEndAwaitingNot > 0)) {
          if (isOnAtEndStart()) {
            Token badOn = consumeAtEndHeader();
            diagnostics.error(
                badOn.span(),
                sawAtEnd
                    ? "Duplicate 'AT END' clause in READ statement"
                    : "'AT END' must precede 'NOT AT END' in READ statement");
            notAttempted = true;
            continue;
          }
          if (isNotAtEndStart()) {
            Token dupNot = consumeAtEndHeader();
            diagnostics.error(dupNot.span(), "Duplicate 'NOT AT END' clause in READ statement");
            notAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            notAtEnd.add(stmt);
          }
          notAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (notAtEnd.isEmpty() && !notAttempted) {
          diagnostics.error(
              clauseStart.span(), "'NOT AT END' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        openAtEndAwaitingNot--;
        holdingNotSlot = false;
      }

      if (at(TokenType.END_READ)) {
        consumeAreaB();
      } else if (at(TokenType.PERIOD)
          || isEnclosingScopeBoundary(TokenType.END_READ)
          || (isNotAtEndStart() && openAtEndAwaitingNot > 0)) {
        // Leave enclosing boundary unconsumed for outer scope.
      } else {
        diagnostics.error(
            startTok.span(),
            "Unterminated READ statement: expected 'END-READ' or '.' before "
                + describeFound(peek()));
        unterminatedBlockAtProcedureEnd = true;
      }

      return new AtEndResult(atEnd, notAtEnd);
    } finally {
      if (holdingNotSlot) {
        openAtEndAwaitingNot--;
      }
      activeAtEndDepth--;
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private Statement parseWriteStmt() {
    Token startTok = consumeAreaB();
    IdentifierRef recordName = parseIdentifierRef();
    if (recordName == null) {
      synchronizeToStatementOrPeriod();
      return null;
    }

    Operand fromSource = null;
    if (match(TokenType.FROM)) {
      fromSource = parseOperand();
      if (fromSource == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
    }

    WriteStmt.AdvancingClause advancing = null;
    if (at(TokenType.BEFORE) || at(TokenType.AFTER)) {
      Token posTok = advance();
      WriteStmt.AdvancingPosition advPos =
          posTok.type() == TokenType.BEFORE
              ? WriteStmt.AdvancingPosition.BEFORE
              : WriteStmt.AdvancingPosition.AFTER;
      match(TokenType.ADVANCING);
      if (isIdentAt(0, "PAGE")) {
        Token pageTok = advance();
        advancing =
            new WriteStmt.AdvancingClause(advPos, null, true, span(posTok.span(), pageTok.span()));
      } else {
        Operand lines = parseOperand();
        if (lines == null) {
          synchronizeToStatementOrPeriod();
          return null;
        }
        SourceSpan advEnd = lines.span();
        if (isIdentAt(0, "LINE") || isIdentAt(0, "LINES")) {
          advEnd = advance().span();
        }
        advancing =
            new WriteStmt.AdvancingClause(advPos, lines, false, span(posTok.span(), advEnd));
      }
    }

    InvalidKeyResult ik = parseInvalidKeyClauses("WRITE", TokenType.END_WRITE, startTok);
    return new WriteStmt(
        recordName,
        fromSource,
        advancing,
        ik.invalidKey(),
        ik.notInvalidKey(),
        span(startTok.span(), previous().span()));
  }

  private Statement parseRewriteStmt() {
    Token startTok = consumeAreaB();
    IdentifierRef recordName = parseIdentifierRef();
    if (recordName == null) {
      synchronizeToStatementOrPeriod();
      return null;
    }

    Operand fromSource = null;
    if (match(TokenType.FROM)) {
      fromSource = parseOperand();
      if (fromSource == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
    }

    InvalidKeyResult ik = parseInvalidKeyClauses("REWRITE", TokenType.END_REWRITE, startTok);
    return new RewriteStmt(
        recordName,
        fromSource,
        ik.invalidKey(),
        ik.notInvalidKey(),
        span(startTok.span(), previous().span()));
  }

  private Statement parseStartStmt() {
    Token startTok = consumeAreaB();
    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected file name after 'START', found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = advance();

    IdentifierRef keyRef = null;
    ComparisonOp op = ComparisonOp.EQ;
    boolean negated = false;
    if (isIdentAt(0, "KEY")) {
      advance();
      match(TokenType.IS);
      negated = match(TokenType.NOT);
      if (match(TokenType.EQ)) {
        op = ComparisonOp.EQ;
      } else if (match(TokenType.EQUAL)) {
        match(TokenType.TO);
        op = ComparisonOp.EQ;
      } else if (match(TokenType.GE)) {
        op = ComparisonOp.GE;
      } else if (match(TokenType.LE)) {
        op = ComparisonOp.LE;
      } else if (match(TokenType.GT)) {
        op = ComparisonOp.GT;
      } else if (match(TokenType.LT)) {
        op = ComparisonOp.LT;
      } else if (match(TokenType.GREATER)) {
        match(TokenType.THAN);
        if (at(TokenType.OR) && (atOffset(1, TokenType.EQUAL) || atOffset(1, TokenType.EQ))) {
          advance();
          advance();
          match(TokenType.TO);
          op = ComparisonOp.GE;
        } else {
          op = ComparisonOp.GT;
        }
      } else if (match(TokenType.LESS)) {
        match(TokenType.THAN);
        if (at(TokenType.OR) && (atOffset(1, TokenType.EQUAL) || atOffset(1, TokenType.EQ))) {
          advance();
          advance();
          match(TokenType.TO);
          op = ComparisonOp.LE;
        } else {
          op = ComparisonOp.LT;
        }
      } else {
        diagnostics.error(
            peek().span(),
            "Expected relational operator in START KEY clause, found " + describeFound(peek()));
        synchronizeToStatementOrPeriod();
        return null;
      }
      keyRef = parseIdentifierRef();
      if (keyRef == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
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
        span(startTok.span(), previous().span()));
  }

  private Statement parseDeleteStmt() {
    Token startTok = consumeAreaB();
    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected file name after 'DELETE', found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Token fileTok = advance();
    if (isIdentAt(0, "RECORD")) {
      advance();
    }
    InvalidKeyResult ik = parseInvalidKeyClauses("DELETE", TokenType.END_DELETE, startTok);
    return new DeleteStmt(
        fileTok.lexeme(),
        fileTok.span(),
        ik.invalidKey(),
        ik.notInvalidKey(),
        span(startTok.span(), previous().span()));
  }

  // -------------------------------------------------------------------------
  // M2.4: PERFORM, GO TO, EXIT, EVALUATE
  // -------------------------------------------------------------------------

  private ProcedureRef parseProcedureRef() {
    if (!isProcedureNameToken(peek())) {
      diagnostics.error(peek().span(), "Expected procedure name, found " + describeFound(peek()));
      return null;
    }
    Token nameTok = advance();
    String sectionQualifier = null;
    if (at(TokenType.OF) || at(TokenType.IN)) {
      advance();
      if (isProcedureNameToken(peek())) {
        sectionQualifier = advance().lexeme();
      } else {
        diagnostics.error(
            peek().span(), "Expected section name after OF/IN, found " + describeFound(peek()));
        return null;
      }
    }
    return new ProcedureRef(nameTok.lexeme(), sectionQualifier, span(nameTok, lastConsumed()));
  }

  private boolean isInlineTimesAfterCurrentOperand() {
    int offset = 0;
    Token first = peekAt(offset);
    if (first.type() == TokenType.ZERO
        || first.type() == TokenType.ZEROS
        || first.type() == TokenType.ZEROES) {
      return peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (first.type() == TokenType.PLUS || first.type() == TokenType.MINUS) {
      offset++;
      first = peekAt(offset);
      return first.type() == TokenType.NUMBER && peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (first.type() == TokenType.NUMBER) {
      return peekAt(offset + 1).type() == TokenType.TIMES;
    }
    if (first.type() == TokenType.IDENT) {
      offset++;
      while (true) {
        if ((peekAt(offset).type() == TokenType.OF || peekAt(offset).type() == TokenType.IN)
            && peekAt(offset + 1).type() == TokenType.IDENT) {
          offset += 2;
        } else if (peekAt(offset).type() == TokenType.LPAREN) {
          int depth = 0;
          while (true) {
            TokenType t = peekAt(offset).type();
            if (t == TokenType.LPAREN) {
              depth++;
            } else if (t == TokenType.RPAREN) {
              depth--;
              if (depth == 0) {
                offset++;
                break;
              }
            } else if (t == TokenType.EOF || t == TokenType.PERIOD) {
              return false;
            }
            offset++;
          }
        } else {
          break;
        }
      }
      return peekAt(offset).type() == TokenType.TIMES;
    }
    return false;
  }

  private PerformStmt.PerformLoop parsePerformLoopClause() {
    if (isInlineTimesAfterCurrentOperand()) {
      Operand count = parseOperand();
      match(TokenType.TIMES);
      return count == null ? null : new PerformStmt.PerformLoop.Times(count);
    }
    if (at(TokenType.WITH) || at(TokenType.TEST) || at(TokenType.UNTIL) || at(TokenType.VARYING)) {
      boolean testAfter = false;
      boolean hasTestClause = false;
      if (matchAreaBClause(TokenType.WITH) || at(TokenType.TEST)) {
        hasTestClause = true;
        if (!match(TokenType.TEST)) {
          diagnostics.error(peek().span(), "Expected 'TEST' after 'WITH' in PERFORM statement");
          return null;
        }
        if (match(TokenType.BEFORE)) {
          testAfter = false;
        } else if (match(TokenType.AFTER)) {
          testAfter = true;
        } else {
          diagnostics.error(
              peek().span(), "Expected 'BEFORE' or 'AFTER' after 'TEST' in PERFORM statement");
          return null;
        }
      }
      if (matchAreaBClause(TokenType.UNTIL)) {
        Condition cond = parseOrCondition();
        return cond == null ? null : new PerformStmt.PerformLoop.Until(testAfter, cond);
      }
      if (matchAreaBClause(TokenType.VARYING)) {
        List<PerformStmt.VaryingClause> clauses = new ArrayList<>();
        PerformStmt.VaryingClause first = parseVaryingClause(lastConsumed());
        if (first != null) {
          clauses.add(first);
        }
        while (matchAreaBClause(TokenType.AFTER)) {
          PerformStmt.VaryingClause next = parseVaryingClause(lastConsumed());
          if (next != null) {
            clauses.add(next);
          }
        }
        return clauses.isEmpty() ? null : new PerformStmt.PerformLoop.Varying(testAfter, clauses);
      }
      if (hasTestClause) {
        diagnostics.error(
            peek().span(), "Expected 'UNTIL' or 'VARYING' after TEST clause in PERFORM statement");
        return null;
      }
    }
    return new PerformStmt.PerformLoop.Once();
  }

  private PerformStmt.VaryingClause parseVaryingClause(Token clauseStart) {
    if (!at(TokenType.IDENT)) {
      diagnostics.error(
          peek().span(), "Expected identifier in PERFORM VARYING, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef target = parseIdentifierRef();
    if (!match(TokenType.FROM)) {
      diagnostics.error(
          peek().span(), "Expected 'FROM' in PERFORM VARYING, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Operand from = parseOperand();
    if (from == null) {
      return null;
    }
    if (!match(TokenType.BY)) {
      diagnostics.error(
          peek().span(), "Expected 'BY' in PERFORM VARYING, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Operand by = parseOperand();
    if (by == null) {
      return null;
    }
    if (!match(TokenType.UNTIL)) {
      diagnostics.error(
          peek().span(), "Expected 'UNTIL' in PERFORM VARYING, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Condition until = parseOrCondition();
    if (until == null) {
      return null;
    }
    return new PerformStmt.VaryingClause(
        target, from, by, until, span(clauseStart, lastConsumed()));
  }

  private Statement parsePerformStmt() {
    Token startTok = consumeAreaB();
    boolean inline =
        at(TokenType.WITH)
            || at(TokenType.TEST)
            || at(TokenType.UNTIL)
            || at(TokenType.VARYING)
            || isInlineTimesAfterCurrentOperand()
            || isStatementStart()
            || at(TokenType.END_PERFORM)
            || at(TokenType.PERIOD);

    if (inline) {
      PerformStmt.PerformLoop loop = parsePerformLoopClause();
      if (!enterNesting(startTok)) {
        synchronizeToStatementOrPeriod();
        return null;
      }
      activeTerminators.push(TokenType.END_PERFORM);
      try {
        List<Statement> body = new ArrayList<>();
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(TokenType.END_PERFORM)
            && !isEnclosingScopeBoundary(TokenType.END_PERFORM)) {
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            body.add(stmt);
          }
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (at(TokenType.END_PERFORM)) {
          consumeAreaB();
        } else {
          diagnostics.error(
              startTok.span(),
              "Unterminated inline PERFORM statement: expected 'END-PERFORM' before "
                  + describeFound(peek()));
          if (isAtProcedureEnd()) {
            unterminatedBlockAtProcedureEnd = true;
          }
        }
        return loop != null
            ? new PerformStmt(null, null, loop, body, span(startTok, lastConsumed()))
            : null;
      } finally {
        activeTerminators.pop();
        nestingDepth--;
      }
    }

    ProcedureRef target = parseProcedureRef();
    if (target == null) {
      synchronizeToStatementOrPeriod();
      return null;
    }
    ProcedureRef thruTarget = null;
    if (match(TokenType.THRU) || match(TokenType.THROUGH)) {
      thruTarget = parseProcedureRef();
      if (thruTarget == null) {
        synchronizeToStatementOrPeriod();
        return null;
      }
    }
    PerformStmt.PerformLoop loop = parsePerformLoopClause();
    if (loop == null) {
      return null;
    }
    return new PerformStmt(target, thruTarget, loop, List.of(), span(startTok, lastConsumed()));
  }

  private Statement parseGoToStmt() {
    Token startTok = consumeAreaB(); // GO
    advance(); // TO
    List<ProcedureRef> targets = new ArrayList<>();
    while (isProcedureNameToken(peek())
        && !isIdentAt(0, "DEPENDING")
        && !isDeferredKeywordAtCurrentPos(true, activeSizeErrorDepth > 0)) {
      ProcedureRef ref = parseProcedureRef();
      if (ref == null) {
        break;
      }
      targets.add(ref);
    }
    IdentifierRef dependingOn = null;
    if (isIdentAt(0, "DEPENDING")) {
      advance(); // DEPENDING
      if (isIdentAt(0, "ON")) {
        advance(); // optional ON
      }
      if (at(TokenType.IDENT)) {
        dependingOn = parseIdentifierRef();
      } else {
        diagnostics.error(
            peek().span(),
            "Expected identifier after 'DEPENDING ON' in GO TO, found " + describeFound(peek()));
        return null;
      }
    }
    if (targets.isEmpty()) {
      diagnostics.error(peek().span(), "GO TO requires at least one procedure target");
      return null;
    }
    if (dependingOn == null && targets.size() > 1) {
      diagnostics.error(
          targets.get(1).span(),
          "Unconditional GO TO allows only one target (missing 'DEPENDING ON'?)");
      return null;
    }
    return new GoToStmt(targets, dependingOn, span(startTok, lastConsumed()));
  }

  private Statement parseExitStmt() {
    Token startTok = consumeAreaB();
    if (match(TokenType.PERFORM)) {
      if (isIdentAt(0, "CYCLE")) {
        advance();
        return new ExitStmt(ExitKind.PERFORM_CYCLE, span(startTok, lastConsumed()));
      }
      return new ExitStmt(ExitKind.PERFORM, span(startTok, lastConsumed()));
    }
    if (isIdentAt(0, "PARAGRAPH")) {
      advance();
      return new ExitStmt(ExitKind.PARAGRAPH, span(startTok, lastConsumed()));
    }
    if (match(TokenType.SECTION)) {
      return new ExitStmt(ExitKind.SECTION, span(startTok, lastConsumed()));
    }
    return new ExitStmt(ExitKind.PARAGRAPH_NOP, startTok.span());
  }

  private Statement parseEvaluateStmt() {
    Token startTok = consumeAreaB();
    if (!enterNesting(startTok)) {
      synchronizeToStatementOrPeriod();
      return null;
    }
    activeTerminators.push(TokenType.END_EVALUATE);
    try {
      List<EvaluateStmt.EvaluateSubject> subjects = new ArrayList<>();
      EvaluateStmt.EvaluateSubject firstSubj = parseEvaluateSubject();
      if (firstSubj != null) {
        subjects.add(firstSubj);
      }
      while (match(TokenType.ALSO)) {
        EvaluateStmt.EvaluateSubject nextSubj = parseEvaluateSubject();
        if (nextSubj != null) {
          subjects.add(nextSubj);
        }
      }

      List<EvaluateStmt.WhenBranch> whenBranches = new ArrayList<>();
      List<Statement> whenOther = new ArrayList<>();
      boolean seenWhenOther = false;

      while (at(TokenType.WHEN)) {
        if (atOffset(1, TokenType.OTHER)) {
          Token whenTok = consumeAreaB();
          advance(); // OTHER
          if (seenWhenOther) {
            diagnostics.error(
                whenTok.span(), "Duplicate 'WHEN OTHER' clause in EVALUATE statement");
          }
          seenWhenOther = true;
          List<Statement> otherBody = new ArrayList<>();
          while (!isAtProcedureEnd()
              && !at(TokenType.PERIOD)
              && !at(TokenType.WHEN)
              && !at(TokenType.END_EVALUATE)
              && !isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
            int before = pos;
            Statement stmt = parseStatement();
            if (stmt != null) {
              otherBody.add(stmt);
            }
            if (pos == before && !isAtProcedureEnd()) {
              advance();
            }
          }
          if (whenOther.isEmpty()) {
            whenOther.addAll(otherBody);
          }
        } else {
          Token firstWhenTok = peek();
          if (seenWhenOther) {
            diagnostics.error(
                firstWhenTok.span(), "'WHEN OTHER' must be the last WHEN clause in EVALUATE");
          }
          List<List<EvaluateStmt.EvaluateObject>> tuples = new ArrayList<>();
          while (at(TokenType.WHEN) && !atOffset(1, TokenType.OTHER)) {
            consumeAreaB(); // WHEN
            List<EvaluateStmt.EvaluateObject> tuple = new ArrayList<>();
            EvaluateStmt.EvaluateObject firstObj = parseEvaluateObject();
            if (firstObj != null) {
              tuple.add(firstObj);
            }
            while (match(TokenType.ALSO)) {
              EvaluateStmt.EvaluateObject nextObj = parseEvaluateObject();
              if (nextObj != null) {
                tuple.add(nextObj);
              }
            }
            if (!tuple.isEmpty()) {
              tuples.add(tuple);
            }
          }
          List<Statement> branchBody = new ArrayList<>();
          while (!isAtProcedureEnd()
              && !at(TokenType.PERIOD)
              && !at(TokenType.WHEN)
              && !at(TokenType.END_EVALUATE)
              && !isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
            int before = pos;
            Statement stmt = parseStatement();
            if (stmt != null) {
              branchBody.add(stmt);
            }
            if (pos == before && !isAtProcedureEnd()) {
              advance();
            }
          }
          if (!tuples.isEmpty()) {
            whenBranches.add(
                new EvaluateStmt.WhenBranch(
                    tuples, branchBody, span(firstWhenTok, lastConsumed())));
          }
        }
      }

      if (at(TokenType.END_EVALUATE)) {
        consumeAreaB();
      } else if (at(TokenType.PERIOD) || isEnclosingScopeBoundary(TokenType.END_EVALUATE)) {
        // Leave enclosing boundary unconsumed for outer scope or sentence terminator.
      } else {
        diagnostics.error(
            startTok.span(),
            "Unterminated EVALUATE statement: expected 'END-EVALUATE' or '.' before "
                + describeFound(peek()));
        unterminatedBlockAtProcedureEnd = true;
      }

      return subjects.isEmpty()
          ? null
          : new EvaluateStmt(subjects, whenBranches, whenOther, span(startTok, lastConsumed()));
    } finally {
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private ExprOrCondition parseEvalPrimaryExprOrCondition() {
    if (at(TokenType.LPAREN)) {
      ExprOrCondition res = parseParenExprOrCondition();
      if (res == null) {
        return null;
      }
      if (res instanceof JustCondition) {
        return res;
      }
      Expr fullExpr = parseExprTail(((JustExpr) res).expr());
      if (fullExpr == null) {
        return null;
      }
      if (isRelOpStart()) {
        ComparisonCondition cmp = parseComparisonTail(fullExpr);
        return cmp == null ? null : new JustCondition(cmp);
      }
      return new JustExpr(fullExpr);
    }
    Expr expr = parseExpr();
    if (expr == null) {
      return null;
    }
    if (isRelOpStart()) {
      ComparisonCondition cmp = parseComparisonTail(expr);
      return cmp == null ? null : new JustCondition(cmp);
    }
    return new JustExpr(expr);
  }

  private EvaluateStmt.EvaluateSubject parseEvaluateSubject() {
    if (at(TokenType.TRUE)) {
      return new EvaluateStmt.EvaluateSubject.True(advance().span());
    }
    if (at(TokenType.FALSE)) {
      return new EvaluateStmt.EvaluateSubject.False(advance().span());
    }
    if (at(TokenType.NOT)) {
      Condition cond = parseOrCondition();
      return cond == null
          ? null
          : new EvaluateStmt.EvaluateSubject.ConditionSubject(cond, cond.span());
    }
    ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
    if (eoc == null) {
      return null;
    }
    if (eoc instanceof JustCondition(Condition c)) {
      Condition full = parseOrTail(parseAndTail(c));
      return full == null
          ? null
          : new EvaluateStmt.EvaluateSubject.ConditionSubject(full, full.span());
    }
    Expr expr = ((JustExpr) eoc).expr();
    if ((at(TokenType.AND) || at(TokenType.OR))
        && expr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
      lastCondHeight = 0;
      Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
      return full == null
          ? null
          : new EvaluateStmt.EvaluateSubject.ConditionSubject(full, full.span());
    }
    return new EvaluateStmt.EvaluateSubject.ExprSubject(expr, expr.span());
  }

  private EvaluateStmt.EvaluateObject parseEvaluateObject() {
    if (at(TokenType.ANY)) {
      return new EvaluateStmt.EvaluateObject.Any(advance().span());
    }
    if (at(TokenType.TRUE)) {
      return new EvaluateStmt.EvaluateObject.True(advance().span());
    }
    if (at(TokenType.FALSE)) {
      return new EvaluateStmt.EvaluateObject.False(advance().span());
    }
    if (at(TokenType.NOT)) {
      Token notTok = advance();
      if (at(TokenType.NOT)) {
        Condition inner = parseNotCondition();
        if (inner == null) {
          return null;
        }
        Condition negated = new NotCondition(inner, span(notTok.span(), inner.span()));
        Condition full = parseOrTail(parseAndTail(negated));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
      }
      ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
      if (eoc == null) {
        return null;
      }
      if (eoc instanceof JustCondition(Condition c)) {
        Condition negated = new NotCondition(c, span(notTok.span(), c.span()));
        Condition full = parseOrTail(parseAndTail(negated));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
      }
      Expr low = ((JustExpr) eoc).expr();
      if ((at(TokenType.AND) || at(TokenType.OR))
          && low instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        lastCondHeight = 0;
        Condition negated =
            new NotCondition(new ConditionNameCondition(ref, s), span(notTok.span(), s));
        Condition full = parseOrTail(parseAndTail(negated));
        return full == null
            ? null
            : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
      }
      Expr high = null;
      if (match(TokenType.THRU) || match(TokenType.THROUGH)) {
        high = parseExpr();
        if (high == null) {
          return null;
        }
      }
      return new EvaluateStmt.EvaluateObject.ExprObj(
          true, low, high, span(notTok.span(), high != null ? high.span() : low.span()));
    }

    ExprOrCondition eoc = parseEvalPrimaryExprOrCondition();
    if (eoc == null) {
      return null;
    }
    if (eoc instanceof JustCondition(Condition c)) {
      Condition full = parseOrTail(parseAndTail(c));
      return full == null ? null : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
    }
    Expr low = ((JustExpr) eoc).expr();
    if ((at(TokenType.AND) || at(TokenType.OR))
        && low instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
      lastCondHeight = 0;
      Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
      return full == null ? null : new EvaluateStmt.EvaluateObject.ConditionObj(full, full.span());
    }
    Expr high = null;
    if (match(TokenType.THRU) || match(TokenType.THROUGH)) {
      high = parseExpr();
      if (high == null) {
        return null;
      }
    }
    return new EvaluateStmt.EvaluateObject.ExprObj(
        false, low, high, span(low.span(), high != null ? high.span() : low.span()));
  }

  private boolean matchCorresponding() {
    if (isIdentAt(0, "CORRESPONDING") || isIdentAt(0, "CORR")) {
      checkAreaB(peek());
      advance();
      return true;
    }
    return false;
  }

  // 1. DISPLAY
  private Statement parseDisplayStmt() {
    Token startTok = consumeAreaB();
    List<Operand> operands = new ArrayList<>();
    boolean sawAttempt = false;
    while (isOperandStart(true, activeSizeErrorDepth > 0 && sawAttempt) && !isIdentAt(0, "UPON")) {
      sawAttempt = true;
      Operand op = parseOperand();
      if (op != null) {
        operands.add(op);
      }
    }
    boolean valid = !operands.isEmpty();
    if (!valid && !sawAttempt) {
      diagnostics.error(peek().span(), "DISPLAY requires at least one operand");
    }
    DisplayTarget target = DisplayTarget.SYSOUT;
    if (isIdentAt(0, "UPON")) {
      checkAreaB(peek());
      advance(); // UPON
      if (isIdentAt(0, "SYSOUT")) {
        advance();
        target = DisplayTarget.SYSOUT;
      } else if (isIdentAt(0, "SYSERR")) {
        advance();
        target = DisplayTarget.SYSERR;
      } else if (isIdentAt(0, "ENVIRONMENT-NAME")) {
        advance();
        target = DisplayTarget.ENVIRONMENT_NAME;
      } else {
        diagnostics.error(
            peek().span(),
            "Expected 'SYSOUT', 'SYSERR', or 'ENVIRONMENT-NAME' after UPON, found "
                + describeFound(peek()));
        valid = false;
      }
    }
    boolean noAdvancing = false;
    if (matchAreaBClause(TokenType.WITH)) {
      if (match(TokenType.NO)) {
        if (match(TokenType.ADVANCING)) {
          noAdvancing = true;
        } else {
          diagnostics.error(
              peek().span(), "Expected 'ADVANCING' after 'WITH NO' in DISPLAY statement");
          valid = false;
        }
      } else {
        diagnostics.error(peek().span(), "Expected 'NO' after 'WITH' in DISPLAY statement");
        valid = false;
      }
    }
    matchAreaBClause(TokenType.END_DISPLAY);
    return valid
        ? new DisplayStmt(operands, noAdvancing, target, span(startTok, lastConsumed()))
        : null;
  }

  // 2. MOVE
  private Statement parseMoveStmt() {
    Token startTok = consumeAreaB();
    boolean corresponding = matchCorresponding();
    Operand source = null;
    // TO is MOVE's own clause keyword, so a variable named GO before TO must not look like GO TO.
    if (isOperandStart(false, false)) {
      source = parseOperand();
    } else {
      diagnostics.error(peek().span(), "Expected source operand after MOVE");
    }
    if (corresponding && source != null && !(source instanceof IdentifierRef)) {
      diagnostics.error(source.span(), "MOVE CORRESPONDING source must be a group identifier");
      source = null;
    }
    if (!matchAreaBClause(TokenType.TO)) {
      diagnostics.error(peek().span(), "Expected 'TO' in MOVE statement");
      synchronizeToStatementOrPeriod();
      return null;
    }
    TargetListResult targets = parseTargetList("MOVE", true, activeSizeErrorDepth > 0);
    if (targets.targets().isEmpty() && !targets.sawAttempt()) {
      diagnostics.error(
          peek().span(), "Expected at least one target identifier after TO in MOVE statement");
    }
    if (source == null || targets.targets().isEmpty()) {
      return null;
    }
    return new MoveStmt(source, targets.targets(), corresponding, span(startTok, lastConsumed()));
  }

  // 3. ADD
  private Statement parseAddStmt() {
    Token startTok = consumeAreaB();
    boolean corresponding = matchCorresponding();
    if (corresponding) {
      IdentifierRef source = null;
      boolean valid = true;
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(false, false)) {
        source = parseIdentifierRef();
      } else {
        diagnostics.error(
            peek().span(), "Expected source group identifier after ADD CORRESPONDING");
        valid = false;
      }
      if (!matchAreaBClause(TokenType.TO)) {
        diagnostics.error(peek().span(), "Expected 'TO' in ADD CORRESPONDING statement");
        synchronizeToStatementOrPeriod();
        return null;
      }
      IdentifierRef target = null;
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, true)) {
        target = parseIdentifierRef();
      } else {
        diagnostics.error(
            peek().span(), "Expected target group identifier after TO in ADD CORRESPONDING");
        valid = false;
      }
      boolean rounded = matchAreaBClause(TokenType.ROUNDED);
      if (matchAreaBClause(TokenType.GIVING)) {
        diagnostics.error(lastConsumed().span(), "GIVING is not allowed with ADD CORRESPONDING");
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("ADD", TokenType.END_ADD, startTok);
      return (valid && source != null && target != null)
          ? new AddStmt(
              List.of(source),
              List.of(target),
              List.of(rounded),
              List.of(),
              se.onSizeError(),
              se.notOnSizeError(),
              true,
              span(startTok, lastConsumed()))
          : null;
    }
    // TO is ADD's own clause keyword, so a variable named GO before TO must not look like GO TO.
    OperandListResult addends = parseOperandList(false, false);
    boolean valid = !addends.operands().isEmpty();
    if (!valid && !addends.sawAttempt()) {
      diagnostics.error(peek().span(), "Expected at least one operand after ADD");
    }

    if (matchAreaBClause(TokenType.TO)) {
      RoundedOperandListResult toOps = parseRoundedOperandList(true, true);
      if (!toOps.valid()) {
        valid = false;
      }
      if (toOps.operands().isEmpty()) {
        if (!toOps.sawAttempt()) {
          diagnostics.error(
              peek().span(), "Expected at least one operand after TO in ADD statement");
        }
        valid = false;
      }
      if (matchAreaBClause(TokenType.GIVING)) {
        if (toOps.operands().size() > 1) {
          diagnostics.error(
              toOps.operands().get(1).span(),
              "Only one operand is allowed after TO when GIVING is specified");
          valid = false;
        }
        if (toOps.firstRoundedSpan() != null) {
          diagnostics.error(
              toOps.firstRoundedSpan(),
              "ROUNDED is not allowed on TO operand when GIVING is specified");
          valid = false;
        }
        ArithmeticTargetListResult giving = parseArithmeticTargetList("ADD ... GIVING", true, true);
        if (!giving.valid()) {
          valid = false;
        }
        if (giving.targets().isEmpty()) {
          if (!giving.sawAttempt()) {
            diagnostics.error(
                peek().span(),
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
                span(startTok, lastConsumed()))
            : null;
      }
      if (!validateAllIdentifiers(toOps.operands(), "ADD ... TO")) {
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
              span(startTok, lastConsumed()))
          : null;
    }

    if (matchAreaBClause(TokenType.GIVING)) {
      Token givingTok = lastConsumed();
      if (addends.operands().size() < 2) {
        diagnostics.error(
            givingTok.span(), "ADD ... GIVING without TO requires at least two addends");
        valid = false;
      }
      ArithmeticTargetListResult giving = parseArithmeticTargetList("ADD ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          diagnostics.error(
              peek().span(),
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
              span(startTok, lastConsumed()))
          : null;
    }

    diagnostics.error(peek().span(), "Expected 'TO' or 'GIVING' in ADD statement");
    synchronizeToStatementOrPeriod();
    return null;
  }

  // 4. SUBTRACT
  private Statement parseSubtractStmt() {
    Token startTok = consumeAreaB();
    boolean corresponding = matchCorresponding();
    if (corresponding) {
      IdentifierRef source = null;
      boolean valid = true;
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
        source = parseIdentifierRef();
      } else {
        diagnostics.error(
            peek().span(), "Expected source group identifier after SUBTRACT CORRESPONDING");
        valid = false;
      }
      if (!matchAreaBClause(TokenType.FROM)) {
        diagnostics.error(peek().span(), "Expected 'FROM' in SUBTRACT CORRESPONDING statement");
        synchronizeToStatementOrPeriod();
        return null;
      }
      IdentifierRef target = null;
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, true)) {
        target = parseIdentifierRef();
      } else {
        diagnostics.error(
            peek().span(), "Expected target group identifier after FROM in SUBTRACT CORRESPONDING");
        valid = false;
      }
      boolean rounded = matchAreaBClause(TokenType.ROUNDED);
      if (matchAreaBClause(TokenType.GIVING)) {
        diagnostics.error(
            lastConsumed().span(), "GIVING is not allowed with SUBTRACT CORRESPONDING");
        valid = false;
      }
      SizeErrorResult se = parseSizeErrorClauses("SUBTRACT", TokenType.END_SUBTRACT, startTok);
      return (valid && source != null && target != null)
          ? new SubtractStmt(
              List.of(source),
              List.of(target),
              List.of(rounded),
              List.of(),
              se.onSizeError(),
              se.notOnSizeError(),
              true,
              span(startTok, lastConsumed()))
          : null;
    }
    OperandListResult subtrahends = parseOperandList(true, false);
    boolean valid = !subtrahends.operands().isEmpty();
    if (!valid && !subtrahends.sawAttempt()) {
      diagnostics.error(peek().span(), "Expected at least one operand after SUBTRACT");
    }
    if (!matchAreaBClause(TokenType.FROM)) {
      diagnostics.error(peek().span(), "Expected 'FROM' in SUBTRACT statement");
      synchronizeToStatementOrPeriod();
      return null;
    }
    RoundedOperandListResult fromOps = parseRoundedOperandList(true, true);
    if (!fromOps.valid()) {
      valid = false;
    }
    if (fromOps.operands().isEmpty()) {
      if (!fromOps.sawAttempt()) {
        diagnostics.error(
            peek().span(), "Expected at least one operand after FROM in SUBTRACT statement");
      }
      valid = false;
    }
    if (matchAreaBClause(TokenType.GIVING)) {
      if (fromOps.operands().size() > 1) {
        diagnostics.error(
            fromOps.operands().get(1).span(),
            "Only one operand is allowed after FROM when GIVING is specified");
        valid = false;
      }
      if (fromOps.firstRoundedSpan() != null) {
        diagnostics.error(
            fromOps.firstRoundedSpan(),
            "ROUNDED is not allowed on FROM operand when GIVING is specified");
        valid = false;
      }
      ArithmeticTargetListResult giving =
          parseArithmeticTargetList("SUBTRACT ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          diagnostics.error(
              peek().span(),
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
              span(startTok, lastConsumed()))
          : null;
    }
    if (!validateAllIdentifiers(fromOps.operands(), "SUBTRACT ... FROM")) {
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
            span(startTok, lastConsumed()))
        : null;
  }

  // 5. MULTIPLY
  private Statement parseMultiplyStmt() {
    Token startTok = consumeAreaB();
    Operand factor = null;
    if (isOperandStart(true, false)) {
      factor = parseOperand();
    } else {
      diagnostics.error(peek().span(), "Expected operand after MULTIPLY");
    }
    if (!matchAreaBClause(TokenType.BY)) {
      diagnostics.error(peek().span(), "Expected 'BY' in MULTIPLY statement");
      synchronizeToStatementOrPeriod();
      return null;
    }
    boolean valid = factor != null;
    RoundedOperandListResult byOps = parseRoundedOperandList(true, true);
    if (!byOps.valid()) {
      valid = false;
    }
    if (byOps.operands().isEmpty()) {
      if (!byOps.sawAttempt()) {
        diagnostics.error(
            peek().span(), "Expected at least one operand after BY in MULTIPLY statement");
      }
      valid = false;
    }
    if (matchAreaBClause(TokenType.GIVING)) {
      if (byOps.operands().size() > 1) {
        diagnostics.error(
            byOps.operands().get(1).span(),
            "Only one operand is allowed after BY when GIVING is specified");
        valid = false;
      }
      if (byOps.firstRoundedSpan() != null) {
        diagnostics.error(
            byOps.firstRoundedSpan(),
            "ROUNDED is not allowed on BY operand when GIVING is specified");
        valid = false;
      }
      ArithmeticTargetListResult giving =
          parseArithmeticTargetList("MULTIPLY ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      if (giving.targets().isEmpty()) {
        if (!giving.sawAttempt()) {
          diagnostics.error(
              peek().span(),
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
              span(startTok, lastConsumed()))
          : null;
    }
    if (!validateAllIdentifiers(byOps.operands(), "MULTIPLY ... BY")) {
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
            span(startTok, lastConsumed()))
        : null;
  }

  // 6. DIVIDE
  private Statement parseDivideStmt() {
    Token startTok = consumeAreaB();
    Operand first = null;
    if (isOperandStart(true, false)) {
      first = parseOperand();
    } else {
      diagnostics.error(peek().span(), "Expected operand after DIVIDE");
    }
    DivideForm form;
    if (matchAreaBClause(TokenType.INTO)) {
      form = DivideForm.INTO;
    } else if (matchAreaBClause(TokenType.BY)) {
      form = DivideForm.BY;
    } else {
      diagnostics.error(peek().span(), "Expected 'INTO' or 'BY' in DIVIDE statement");
      synchronizeToStatementOrPeriod();
      return null;
    }

    boolean valid = first != null;
    RoundedOperandListResult secondOps = parseRoundedOperandList(true, true);
    if (!secondOps.valid()) {
      valid = false;
    }
    if (secondOps.operands().isEmpty()) {
      if (!secondOps.sawAttempt()) {
        diagnostics.error(peek().span(), "Expected operand after " + form + " in DIVIDE statement");
      }
      valid = false;
    }

    List<ArithmeticTarget> givingTargets = List.of();
    List<Boolean> secondRounded = List.of();
    IdentifierRef remainderTarget = null;

    if (matchAreaBClause(TokenType.GIVING)) {
      if (secondOps.operands().size() > 1) {
        diagnostics.error(
            secondOps.operands().get(1).span(),
            "Only one operand is allowed after " + form + " when GIVING is specified");
        valid = false;
      }
      if (secondOps.firstRoundedSpan() != null) {
        diagnostics.error(
            secondOps.firstRoundedSpan(),
            "ROUNDED is not allowed on " + form + " operand when GIVING is specified");
        valid = false;
      }
      ArithmeticTargetListResult giving =
          parseArithmeticTargetList("DIVIDE ... GIVING", true, true);
      if (!giving.valid()) {
        valid = false;
      }
      givingTargets = giving.targets();
      if (givingTargets.isEmpty()) {
        if (!giving.sawAttempt()) {
          diagnostics.error(
              peek().span(),
              "Expected at least one target identifier after GIVING in DIVIDE statement");
        }
        valid = false;
      }
      if (matchAreaBClause(TokenType.REMAINDER)) {
        Token remTok = lastConsumed();
        if (givingTargets.size() > 1) {
          diagnostics.error(
              remTok.span(), "DIVIDE with REMAINDER allows only a single GIVING target");
          valid = false;
        }
        if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
          remainderTarget = parseIdentifierRef();
          if (at(TokenType.ROUNDED)) {
            Token r = advance();
            diagnostics.error(r.span(), "ROUNDED is not allowed on REMAINDER target");
            valid = false;
          }
        } else if (isOperandStart(true, false)) {
          Operand bad = parseOperand();
          diagnostics.error(
              bad != null ? bad.span() : peek().span(),
              "Target of REMAINDER must be an identifier, not a literal");
          if (at(TokenType.ROUNDED)) {
            advance();
          }
          valid = false;
        } else {
          diagnostics.error(peek().span(), "Expected target identifier after REMAINDER");
          valid = false;
        }
        while (isOperandStart(true, true)) {
          Operand extra = parseOperand();
          diagnostics.error(
              extra != null ? extra.span() : peek().span(),
              "REMAINDER allows only a single target identifier");
          valid = false;
        }
      }
    } else {
      secondRounded = secondOps.rounded();
      if (form == DivideForm.BY) {
        diagnostics.error(startTok.span(), "DIVIDE ... BY requires a GIVING clause");
        valid = false;
      } else if (!validateAllIdentifiers(secondOps.operands(), "DIVIDE ... INTO")) {
        valid = false;
      }
      if (matchAreaBClause(TokenType.REMAINDER)) {
        diagnostics.error(
            lastConsumed().span(), "REMAINDER requires a GIVING clause in DIVIDE statement");
        valid = false;
        boolean consumedRem = false;
        while (isOperandStart(true, consumedRem)) {
          parseOperand();
          consumedRem = true;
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
            span(startTok, lastConsumed()))
        : null;
  }

  // 7. COMPUTE
  private Statement parseComputeStmt() {
    Token startTok = consumeAreaB();
    ArithmeticTargetListResult targets = parseArithmeticTargetList("COMPUTE", true, false);
    boolean valid = targets.valid();
    if (targets.targets().isEmpty() && !targets.sawAttempt()) {
      diagnostics.error(peek().span(), "Expected at least one target identifier after COMPUTE");
    }
    if (!match(TokenType.EQ) && !match(TokenType.EQUAL)) {
      diagnostics.error(peek().span(), "Expected '=' in COMPUTE statement");
      synchronizeToStatementOrPeriod();
      return null;
    }
    Expr expr = parseExpr();
    SizeErrorResult se = parseSizeErrorClauses("COMPUTE", TokenType.END_COMPUTE, startTok);
    if (!valid || targets.targets().isEmpty() || expr == null) {
      return null;
    }
    return new ComputeStmt(
        targets.targets(),
        expr,
        se.onSizeError(),
        se.notOnSizeError(),
        span(startTok, lastConsumed()));
  }

  // 8. IF / ELSE / END-IF & period-scoped nesting
  private Statement parseIfStmt() {
    Token ifTok = consumeAreaB();
    if (!enterNesting(ifTok)) {
      synchronizeToPeriod();
      return null;
    }
    activeTerminators.push(TokenType.END_IF);
    try {
      Condition cond = parseOrCondition();
      if (cond == null) {
        synchronizeCondition();
      }
      matchAreaBClause(TokenType.THEN);

      List<Statement> thenBranch = new ArrayList<>();
      List<Statement> elseBranch = new ArrayList<>();
      boolean thenAttempted = false;
      boolean holdingSlot = true;
      openIfsWithoutElse++;
      try {
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(TokenType.ELSE)
            && !at(TokenType.END_IF)
            && !isEnclosingScopeBoundary(TokenType.END_IF)) {
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            thenBranch.add(stmt);
          }
          thenAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (thenBranch.isEmpty() && !thenAttempted) {
          diagnostics.error(
              peek().span(), "IF statement requires at least one statement in the THEN branch");
        }

        if (at(TokenType.ELSE)) {
          openIfsWithoutElse--;
          holdingSlot = false;
          Token elseTok = consumeAreaB();
          boolean elseAttempted = false;
          // Stop before an ELSE that belongs to an enclosing IF still lacking an ELSE.
          while (!isAtProcedureEnd()
              && !at(TokenType.PERIOD)
              && !at(TokenType.END_IF)
              && !isEnclosingScopeBoundary(TokenType.END_IF)
              && !(at(TokenType.ELSE) && openIfsWithoutElse > 0)) {
            if (at(TokenType.ELSE)) {
              Token dupElse = advance();
              diagnostics.error(dupElse.span(), "Duplicate 'ELSE' clause in IF statement");
              elseAttempted = true;
              continue;
            }
            int before = pos;
            Statement stmt = parseStatement();
            if (stmt != null) {
              elseBranch.add(stmt);
            }
            elseAttempted = true;
            if (pos == before && !isAtProcedureEnd()) {
              advance();
            }
          }
          if (elseBranch.isEmpty() && !elseAttempted) {
            diagnostics.error(elseTok.span(), "ELSE branch requires at least one statement");
          }
        }

        if (holdingSlot) {
          openIfsWithoutElse--;
          holdingSlot = false;
        }

        if (at(TokenType.END_IF)) {
          consumeAreaB();
        } else if (at(TokenType.PERIOD)) {
          // Leave PERIOD unconsumed so one '.' closes all open IFs in the sentence.
        } else if (at(TokenType.ELSE)) {
          // Leave ELSE unconsumed for the enclosing open IF without an ELSE.
        } else if (isEnclosingScopeBoundary(TokenType.END_IF)) {
          // Leave enclosing terminator or NOT ON SIZE ERROR unconsumed for outer scope.
        } else {
          diagnostics.error(
              ifTok.span(),
              "Unterminated IF statement: expected 'END-IF' or '.' before "
                  + describeFound(peek()));
          unterminatedBlockAtProcedureEnd = true;
        }
      } finally {
        if (holdingSlot) {
          openIfsWithoutElse--;
        }
      }

      if (cond == null) {
        return null;
      }
      return new IfStmt(cond, thenBranch, elseBranch, span(ifTok, lastConsumed()));
    } finally {
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  // 9. STOP RUN / GOBACK
  private Statement parseStopRunStmt() {
    Token startTok = consumeAreaB();
    if (!match(TokenType.RUN)) {
      diagnostics.error(
          peek().span(), "Expected 'RUN' after 'STOP', found " + describeFound(peek()));
      if (at(TokenType.STRING) || at(TokenType.NUMBER)) {
        advance();
      }
      return null;
    }
    Operand returning = parseOptionalReturning();
    return new StopRunStmt(returning, false, span(startTok, lastConsumed()));
  }

  private Statement parseGobackStmt() {
    Token startTok = consumeAreaB();
    Operand returning = parseOptionalReturning();
    return new StopRunStmt(returning, true, span(startTok, lastConsumed()));
  }

  private Operand parseOptionalReturning() {
    if (!isIdentAt(0, "RETURNING")) {
      return null;
    }
    checkAreaB(peek());
    advance(); // RETURNING
    if (isOperandStart(true, activeSizeErrorDepth > 0)) {
      return parseOperand();
    }
    diagnostics.error(peek().span(), "Expected operand after RETURNING");
    return null;
  }

  // 10. CONTINUE
  private Statement parseContinueStmt() {
    Token startTok = consumeAreaB();
    return new ContinueStmt(startTok.span());
  }

  // 11. ACCEPT
  private Statement parseAcceptStmt() {
    Token startTok = consumeAreaB();
    IdentifierRef target = null;
    boolean valid = true;
    if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, true)) {
      target = parseIdentifierRef();
    } else if (isOperandStart(true, true)) {
      Token badStart = peek();
      Operand bad = parseOperand();
      diagnostics.error(
          bad != null ? bad.span() : badStart.span(),
          "Target of ACCEPT must be an identifier, not a literal");
      valid = false;
    } else {
      diagnostics.error(peek().span(), "Expected target identifier after ACCEPT");
      valid = false;
    }

    AcceptSource source = AcceptSource.STDIN;
    Operand envName = null;
    if (matchAreaBClause(TokenType.FROM)) {
      if (isIdentAt(0, "DATE")) {
        advance();
        if (isIdentAt(0, "YYYYMMDD")) {
          advance();
          source = AcceptSource.DATE_YYYYMMDD;
        } else {
          source = AcceptSource.DATE;
        }
      } else if (isIdentAt(0, "DAY")) {
        advance();
        if (isIdentAt(0, "YYYYDDD")) {
          advance();
          source = AcceptSource.DAY_YYYYDDD;
        } else {
          source = AcceptSource.DAY;
        }
      } else if (isIdentAt(0, "DAY-OF-WEEK")) {
        advance();
        source = AcceptSource.DAY_OF_WEEK;
      } else if (isIdentAt(0, "TIME")) {
        advance();
        source = AcceptSource.TIME;
      } else if (isIdentAt(0, "COMMAND-LINE")) {
        advance();
        source = AcceptSource.COMMAND_LINE;
      } else if (isIdentAt(0, "ENVIRONMENT-VALUE")) {
        advance();
        source = AcceptSource.ENVIRONMENT_VALUE;
      } else if (at(TokenType.ENVIRONMENT)) {
        advance();
        source = AcceptSource.ENVIRONMENT;
        if (isOperandStart(true, activeSizeErrorDepth > 0)) {
          envName = parseOperand();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected environment variable name operand after ACCEPT ... FROM ENVIRONMENT");
          valid = false;
        }
      } else {
        diagnostics.error(
            peek().span(),
            "Expected 'DATE', 'DAY', 'DAY-OF-WEEK', 'TIME', 'COMMAND-LINE', "
                + "'ENVIRONMENT-VALUE', or 'ENVIRONMENT' after 'ACCEPT ... FROM', found "
                + describeFound(peek()));
        valid = false;
        if (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(TokenType.ELSE)
            && !isStatementStart()
            && matchingVerbForTerminator(peek().type()) == null
            && !isDeferredStatementOrTerminatorStart()) {
          advance();
        }
      }
    }

    return (valid && target != null)
        ? new AcceptStmt(target, source, envName, span(startTok, lastConsumed()))
        : null;
  }

  // M3.3: STRING
  private Statement parseStringStmt() {
    Token startTok = consumeAreaB();
    List<StringStmt.SourceGroup> groups = new ArrayList<>();
    boolean valid = true;

    while (!at(TokenType.INTO)
        && !at(TokenType.PERIOD)
        && !at(TokenType.END_STRING)
        && !isAtProcedureEnd()) {
      Token groupStart = peek();
      List<Operand> groupOps = new ArrayList<>();
      while (isOperandStart(true, false) && !isIdentAt(0, "DELIMITED")) {
        Operand op = parseOperand();
        if (op != null) {
          groupOps.add(op);
        }
      }
      if (groupOps.isEmpty()) {
        diagnostics.error(peek().span(), "Expected source operand in STRING statement");
        valid = false;
        break;
      }
      if (!isIdentAt(0, "DELIMITED")) {
        diagnostics.error(peek().span(), "Expected 'DELIMITED' in STRING statement");
        valid = false;
        break;
      }
      advance(); // DELIMITED
      match(TokenType.BY);
      Operand delim = null;
      if (isIdentAt(0, "SIZE")) {
        advance();
      } else if (isOperandStart(true, false)) {
        delim = parseOperand();
        if (delim == null) {
          valid = false;
        }
      } else {
        diagnostics.error(
            peek().span(), "Expected 'SIZE' or delimiter operand after DELIMITED BY in STRING");
        valid = false;
        break;
      }
      groups.add(new StringStmt.SourceGroup(groupOps, delim, span(groupStart, lastConsumed())));
    }

    if (groups.isEmpty()) {
      if (valid) {
        diagnostics.error(peek().span(), "STRING requires at least one source group");
      }
      valid = false;
    }

    IdentifierRef intoTarget = null;
    if (!matchAreaBClause(TokenType.INTO)) {
      diagnostics.error(peek().span(), "Expected 'INTO' in STRING statement");
      synchronizeToStatementOrPeriod();
      return null;
    }
    if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
      intoTarget = parseIdentifierRef();
    } else {
      diagnostics.error(peek().span(), "Expected target identifier after INTO in STRING statement");
      valid = false;
    }

    IdentifierRef pointer = null;
    if (matchAreaBClause(TokenType.WITH) || isIdentAt(0, "POINTER")) {
      if (lastConsumed().type() == TokenType.WITH && !isIdentAt(0, "POINTER")) {
        diagnostics.error(peek().span(), "Expected 'POINTER' after 'WITH' in STRING statement");
        valid = false;
      } else {
        if (isIdentAt(0, "POINTER")) {
          advance();
        }
        if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
          pointer = parseIdentifierRef();
        } else {
          diagnostics.error(peek().span(), "Expected pointer identifier after POINTER in STRING");
          valid = false;
        }
      }
    }

    OverflowResult ov = parseOverflowClauses("STRING", TokenType.END_STRING, startTok);
    return (valid && intoTarget != null)
        ? new StringStmt(
            groups,
            intoTarget,
            pointer,
            ov.onOverflow(),
            ov.notOnOverflow(),
            span(startTok, lastConsumed()))
        : null;
  }

  // M3.3: UNSTRING
  private Statement parseUnstringStmt() {
    Token startTok = consumeAreaB();
    boolean valid = true;
    IdentifierRef source = null;
    if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
      source = parseIdentifierRef();
    } else {
      diagnostics.error(peek().span(), "Expected source identifier after UNSTRING");
      valid = false;
    }

    List<UnstringStmt.DelimiterSpec> delimiters = new ArrayList<>();
    if (isIdentAt(0, "DELIMITED")) {
      checkAreaB(peek());
      advance(); // DELIMITED
      match(TokenType.BY);
      while (true) {
        Token specStart = peek();
        boolean isAll = match(TokenType.ALL);
        if (!isOperandStart(true, false)) {
          diagnostics.error(peek().span(), "Expected delimiter operand in UNSTRING statement");
          valid = false;
          break;
        }
        Operand val = parseOperand();
        if (val != null) {
          delimiters.add(
              new UnstringStmt.DelimiterSpec(isAll, val, span(specStart, lastConsumed())));
        }
        if (!match(TokenType.OR)) {
          break;
        }
      }
    }

    if (!matchAreaBClause(TokenType.INTO)) {
      diagnostics.error(peek().span(), "Expected 'INTO' in UNSTRING statement");
      synchronizeToStatementOrPeriod();
      return null;
    }

    List<UnstringStmt.IntoTarget> intoTargets = new ArrayList<>();
    while (at(TokenType.IDENT)
        && !isDeferredKeywordAtCurrentPos(true, false)
        && !isIdentAt(0, "POINTER")
        && !isIdentAt(0, "TALLYING")
        && !isOverflowStart()) {
      Token targetStart = peek();
      IdentifierRef target = parseIdentifierRef();
      IdentifierRef delimiterIn = null;
      IdentifierRef countIn = null;
      if (isIdentAt(0, "DELIMITER")) {
        advance();
        match(TokenType.IN);
        if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
          delimiterIn = parseIdentifierRef();
        } else {
          diagnostics.error(peek().span(), "Expected identifier after DELIMITER IN in UNSTRING");
          valid = false;
        }
      }
      if (isIdentAt(0, "COUNT")) {
        advance();
        match(TokenType.IN);
        if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
          countIn = parseIdentifierRef();
        } else {
          diagnostics.error(peek().span(), "Expected identifier after COUNT IN in UNSTRING");
          valid = false;
        }
      }
      intoTargets.add(
          new UnstringStmt.IntoTarget(
              target, delimiterIn, countIn, span(targetStart, lastConsumed())));
    }
    if (intoTargets.isEmpty()) {
      diagnostics.error(peek().span(), "UNSTRING INTO requires at least one receiving target");
      valid = false;
    }

    IdentifierRef pointer = null;
    if (matchAreaBClause(TokenType.WITH) || isIdentAt(0, "POINTER")) {
      if (lastConsumed().type() == TokenType.WITH && !isIdentAt(0, "POINTER")) {
        diagnostics.error(peek().span(), "Expected 'POINTER' after 'WITH' in UNSTRING statement");
        valid = false;
      } else {
        if (isIdentAt(0, "POINTER")) {
          advance();
        }
        if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
          pointer = parseIdentifierRef();
        } else {
          diagnostics.error(peek().span(), "Expected pointer identifier after POINTER in UNSTRING");
          valid = false;
        }
      }
    }

    IdentifierRef tallying = null;
    if (isIdentAt(0, "TALLYING")) {
      checkAreaB(peek());
      advance();
      match(TokenType.IN);
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
        tallying = parseIdentifierRef();
      } else {
        diagnostics.error(peek().span(), "Expected identifier after TALLYING IN in UNSTRING");
        valid = false;
      }
    }

    OverflowResult ov = parseOverflowClauses("UNSTRING", TokenType.END_UNSTRING, startTok);
    return (valid && source != null && !intoTargets.isEmpty())
        ? new UnstringStmt(
            source,
            delimiters,
            intoTargets,
            pointer,
            tallying,
            ov.onOverflow(),
            ov.notOnOverflow(),
            span(startTok, lastConsumed()))
        : null;
  }

  // M3.3: INSPECT
  private Statement parseInspectStmt() {
    Token startTok = consumeAreaB();
    boolean valid = true;
    IdentifierRef target = null;
    if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
      target = parseIdentifierRef();
    } else {
      diagnostics.error(peek().span(), "Expected target identifier after INSPECT");
      synchronizeToStatementOrPeriod();
      return null;
    }

    if (isIdentAt(0, "CONVERTING")) {
      Token convStart = advance();
      Operand from = isOperandStart(true, false) ? parseOperand() : null;
      if (from == null) {
        diagnostics.error(peek().span(), "Expected source operand after INSPECT ... CONVERTING");
        valid = false;
      }
      if (!match(TokenType.TO)) {
        diagnostics.error(peek().span(), "Expected 'TO' in INSPECT CONVERTING statement");
        valid = false;
      }
      Operand to = isOperandStart(true, false) ? parseOperand() : null;
      if (to == null) {
        diagnostics.error(peek().span(), "Expected replacement operand after TO in INSPECT");
        valid = false;
      }
      List<InspectStmt.BoundClause> bounds = parseInspectBounds();
      return (valid && from != null && to != null)
          ? new InspectStmt(
              target,
              List.of(),
              List.of(),
              new InspectStmt.ConvertingClause(from, to, bounds, span(convStart, lastConsumed())),
              span(startTok, lastConsumed()))
          : null;
    }

    List<InspectStmt.TallyClause> tallies = new ArrayList<>();
    if (isIdentAt(0, "TALLYING")) {
      checkAreaB(peek());
      advance(); // TALLYING
      while (at(TokenType.IDENT)
          && !isDeferredKeywordAtCurrentPos(true, false)
          && !at(TokenType.REPLACING)) {
        Token clauseStart = peek();
        IdentifierRef counter = parseIdentifierRef();
        if (!isIdentAt(0, "FOR")) {
          diagnostics.error(peek().span(), "Expected 'FOR' after counter in INSPECT TALLYING");
          valid = false;
          break;
        }
        advance(); // FOR
        List<InspectStmt.TallyRule> rules = new ArrayList<>();
        while (!at(TokenType.PERIOD)
            && !at(TokenType.REPLACING)
            && !isAtProcedureEnd()
            && !isStatementStart()
            && !at(TokenType.ELSE)
            && !at(TokenType.WHEN)
            && matchingVerbForTerminator(peek().type()) == null) {
          if (isIdentAt(0, "CHARACTERS")) {
            Token modeTok = advance();
            List<InspectStmt.BoundClause> bounds = parseInspectBounds();
            rules.add(
                new InspectStmt.TallyRule(
                    InspectStmt.TallyMode.CHARACTERS, null, bounds, span(modeTok, lastConsumed())));
          } else if (at(TokenType.ALL) || isIdentAt(0, "LEADING")) {
            boolean isAll = at(TokenType.ALL);
            Token modeTok = advance();
            InspectStmt.TallyMode mode =
                isAll ? InspectStmt.TallyMode.ALL : InspectStmt.TallyMode.LEADING;
            boolean parsedPat = false;
            while (isOperandStart(true, false)
                && !isIdentAt(0, "CHARACTERS")
                && !isIdentAt(0, "LEADING")
                && !at(TokenType.ALL)
                && !isTallyCounterAhead()) {
              Operand pat = parseOperand();
              if (pat == null) {
                break;
              }
              List<InspectStmt.BoundClause> bounds = parseInspectBounds();
              rules.add(
                  new InspectStmt.TallyRule(mode, pat, bounds, span(modeTok, lastConsumed())));
              parsedPat = true;
            }
            if (!parsedPat) {
              diagnostics.error(
                  peek().span(), "Expected pattern operand in INSPECT TALLYING clause");
              valid = false;
              break;
            }
          } else {
            break;
          }
        }
        if (rules.isEmpty()) {
          diagnostics.error(
              peek().span(), "Expected CHARACTERS, ALL, or LEADING after FOR in INSPECT TALLYING");
          valid = false;
          break;
        }
        tallies.add(new InspectStmt.TallyClause(counter, rules, span(clauseStart, lastConsumed())));
      }
    }

    List<InspectStmt.ReplaceRule> replacements = new ArrayList<>();
    if (matchAreaBClause(TokenType.REPLACING)) {
      while (!at(TokenType.PERIOD)
          && !isAtProcedureEnd()
          && !isStatementStart()
          && !at(TokenType.ELSE)
          && !at(TokenType.WHEN)
          && matchingVerbForTerminator(peek().type()) == null) {
        if (isIdentAt(0, "CHARACTERS")) {
          Token modeTok = advance();
          if (!match(TokenType.BY)) {
            diagnostics.error(peek().span(), "Expected 'BY' after CHARACTERS in INSPECT REPLACING");
            valid = false;
            break;
          }
          Operand repl = isOperandStart(true, false) ? parseOperand() : null;
          if (repl == null) {
            diagnostics.error(peek().span(), "Expected replacement operand in INSPECT REPLACING");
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
                  span(modeTok, lastConsumed())));
        } else if (at(TokenType.ALL) || isIdentAt(0, "LEADING") || isIdentAt(0, "FIRST")) {
          InspectStmt.ReplaceMode mode =
              at(TokenType.ALL)
                  ? InspectStmt.ReplaceMode.ALL
                  : (isIdentAt(0, "LEADING")
                      ? InspectStmt.ReplaceMode.LEADING
                      : InspectStmt.ReplaceMode.FIRST);
          Token modeTok = advance();
          boolean parsedPair = false;
          while (isOperandStart(true, false)
              && !isIdentAt(0, "CHARACTERS")
              && !isIdentAt(0, "LEADING")
              && !isIdentAt(0, "FIRST")
              && !at(TokenType.ALL)) {
            Operand pat = parseOperand();
            if (pat == null) {
              break;
            }
            if (!match(TokenType.BY)) {
              diagnostics.error(peek().span(), "Expected 'BY' in INSPECT REPLACING clause");
              valid = false;
              break;
            }
            Operand repl = isOperandStart(true, false) ? parseOperand() : null;
            if (repl == null) {
              diagnostics.error(
                  peek().span(), "Expected replacement operand after BY in INSPECT REPLACING");
              valid = false;
              break;
            }
            List<InspectStmt.BoundClause> bounds = parseInspectBounds();
            replacements.add(
                new InspectStmt.ReplaceRule(
                    mode, pat, repl, bounds, span(modeTok, lastConsumed())));
            parsedPair = true;
          }
          if (!parsedPair) {
            diagnostics.error(peek().span(), "Expected pattern BY replacement in INSPECT");
            valid = false;
            break;
          }
        } else {
          break;
        }
      }
    }

    if (tallies.isEmpty() && replacements.isEmpty()) {
      diagnostics.error(
          peek().span(), "INSPECT requires TALLYING, REPLACING, or CONVERTING clause");
      valid = false;
    }

    return valid
        ? new InspectStmt(target, tallies, replacements, null, span(startTok, lastConsumed()))
        : null;
  }

  private List<InspectStmt.BoundClause> parseInspectBounds() {
    List<InspectStmt.BoundClause> bounds = new ArrayList<>();
    while (at(TokenType.BEFORE) || at(TokenType.AFTER)) {
      Token boundTok = advance();
      InspectStmt.BoundKind kind =
          boundTok.type() == TokenType.BEFORE
              ? InspectStmt.BoundKind.BEFORE
              : InspectStmt.BoundKind.AFTER;
      if (isIdentAt(0, "INITIAL")) {
        advance();
      }
      Operand delim = isOperandStart(true, false) ? parseOperand() : null;
      if (delim == null) {
        diagnostics.error(
            peek().span(), "Expected delimiter operand after BEFORE/AFTER in INSPECT");
        break;
      }
      bounds.add(new InspectStmt.BoundClause(kind, delim, span(boundTok, lastConsumed())));
    }
    return bounds;
  }

  private boolean isTallyCounterAhead() {
    if (!at(TokenType.IDENT)) {
      return false;
    }
    int i = pos + 1;
    while (i < tokens.size()) {
      TokenType t = tokens.get(i).type();
      if ((t == TokenType.OF || t == TokenType.IN)
          && i + 1 < tokens.size()
          && tokens.get(i + 1).type() == TokenType.IDENT) {
        i += 2;
      } else if (t == TokenType.LPAREN) {
        int depth = 1;
        i++;
        while (i < tokens.size() && depth > 0) {
          TokenType pt = tokens.get(i).type();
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
    return i < tokens.size()
        && tokens.get(i).type() == TokenType.IDENT
        && tokens.get(i).lexeme().equalsIgnoreCase("FOR");
  }

  // M3.3: SEARCH / SEARCH ALL
  private Statement parseSearchStmt() {
    Token startTok = consumeAreaB();
    boolean isAll = match(TokenType.ALL);
    boolean valid = true;
    IdentifierRef table = null;
    if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
      table = parseIdentifierRef();
    } else {
      diagnostics.error(peek().span(), "Expected table identifier after SEARCH");
      synchronizeToStatementOrPeriod();
      return null;
    }

    IdentifierRef varying = null;
    if (matchAreaBClause(TokenType.VARYING)) {
      if (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
        varying = parseIdentifierRef();
      } else {
        diagnostics.error(peek().span(), "Expected identifier after SEARCH ... VARYING");
        valid = false;
      }
    }

    if (!enterNesting(startTok)) {
      synchronizeToStatementOrPeriod();
      return null;
    }
    activeTerminators.push(TokenType.END_SEARCH);
    try {
      List<Statement> atEnd = new ArrayList<>();
      if (isOnAtEndStart()) {
        consumeAtEndHeader();
        while (!at(TokenType.WHEN)
            && !at(TokenType.END_SEARCH)
            && !at(TokenType.PERIOD)
            && !isAtProcedureEnd()
            && !isEnclosingScopeBoundary(TokenType.END_SEARCH)) {
          Statement s = parseStatement();
          if (s != null) {
            atEnd.add(s);
          }
        }
      }

      List<SearchStmt.WhenClause> whenClauses = new ArrayList<>();
      while (at(TokenType.WHEN)) {
        Token whenTok = consumeAreaB();
        Condition cond = parseOrCondition();
        if (cond == null) {
          valid = false;
          synchronizeCondition();
        }
        List<Statement> body = new ArrayList<>();
        while (!at(TokenType.WHEN)
            && !at(TokenType.END_SEARCH)
            && !at(TokenType.PERIOD)
            && !isAtProcedureEnd()
            && !isEnclosingScopeBoundary(TokenType.END_SEARCH)) {
          Statement s = parseStatement();
          if (s != null) {
            body.add(s);
          }
        }
        if (cond != null) {
          whenClauses.add(new SearchStmt.WhenClause(cond, body, span(whenTok, lastConsumed())));
        }
      }
      if (whenClauses.isEmpty()) {
        diagnostics.error(peek().span(), "SEARCH requires at least one WHEN clause");
        valid = false;
      }
      matchAreaBClause(TokenType.END_SEARCH);
      return valid
          ? new SearchStmt(
              isAll, table, varying, atEnd, whenClauses, span(startTok, lastConsumed()))
          : null;
    } finally {
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private record OverflowResult(List<Statement> onOverflow, List<Statement> notOnOverflow) {}

  private OverflowResult parseOverflowClauses(String verb, TokenType endToken, Token startTok) {
    if (!isOverflowStart()) {
      matchAreaBClause(endToken);
      return new OverflowResult(List.of(), List.of());
    }
    if (!enterNesting(startTok)) {
      synchronizeToStatementOrPeriod();
      return new OverflowResult(List.of(), List.of());
    }
    List<Statement> onOverflow = new ArrayList<>();
    List<Statement> notOnOverflow = new ArrayList<>();
    boolean seenOn = false;
    boolean seenNotOn = false;
    boolean holdingNotSlot = false;
    activeTerminators.push(endToken);
    activeOverflowDepth++;
    try {
      while (isOverflowStart()) {
        boolean isNot = isNotOnOverflowStart();
        Token headerTok = consumeOverflowHeader();
        if (isNot) {
          if (holdingNotSlot) {
            openOverflowAwaitingNot--;
            holdingNotSlot = false;
          }
          if (seenNotOn) {
            diagnostics.error(
                headerTok.span(), "Duplicate 'NOT ON OVERFLOW' clause in " + verb + " statement");
          }
          seenNotOn = true;
        } else {
          if (seenOn) {
            diagnostics.error(
                headerTok.span(), "Duplicate 'ON OVERFLOW' clause in " + verb + " statement");
          }
          seenOn = true;
          if (!seenNotOn && !holdingNotSlot) {
            openOverflowAwaitingNot++;
            holdingNotSlot = true;
          }
        }
        List<Statement> target = isNot ? notOnOverflow : onOverflow;
        while (!at(endToken)
            && !at(TokenType.PERIOD)
            && !isAtProcedureEnd()
            && !isOverflowStart()
            && !isEnclosingScopeBoundary(endToken)) {
          Statement s = parseStatement();
          if (s != null) {
            target.add(s);
          }
        }
      }
      if (!matchAreaBClause(endToken) && isAtProcedureEnd()) {
        unterminatedBlockAtProcedureEnd = true;
      }
      return new OverflowResult(onOverflow, notOnOverflow);
    } finally {
      if (holdingNotSlot) {
        openOverflowAwaitingNot--;
      }
      activeOverflowDepth--;
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private record ExceptionResult(List<Statement> onException, List<Statement> notOnException) {}

  private Statement parseInvokeStmt() {
    Token startTok = consumeAreaB();
    if (!at(TokenType.IDENT) || isDeferredKeywordAtCurrentPos(true, false)) {
      diagnostics.error(
          peek().span(),
          "Expected class name or object reference after INVOKE, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    IdentifierRef target = parseIdentifierRef();
    if (target == null) {
      synchronizeToStatementOrPeriod();
      return null;
    }
    if (!at(TokenType.STRING)) {
      diagnostics.error(
          peek().span(),
          "Expected method name string literal (or \"NEW\") in INVOKE statement, found "
              + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    Token methodTok = advance();
    String methodName = methodTok.lexeme();
    if (methodName.isBlank()) {
      diagnostics.error(
          methodTok.span(), "Method name in INVOKE statement must not be empty or blank");
    }

    List<InvokeStmt.UsingArg> arguments = new ArrayList<>();
    if (isIdentAt(0, "USING")) {
      checkAreaB(peek());
      Token usingTok = advance();
      InvokeStmt.PassingMode currentMode = InvokeStmt.PassingMode.BY_VALUE;
      while (!at(TokenType.EOF)
          && !at(TokenType.PERIOD)
          && !at(TokenType.END_INVOKE)
          && !isIdentAt(0, "RETURNING")
          && !isExceptionStart()
          && !isAtProcedureEnd()
          && !isEnclosingScopeBoundary(TokenType.END_INVOKE)
          && !isStatementStart()
          && matchingVerbForTerminator(peek().type()) == null) {
        Token argStart = peek();
        if (match(TokenType.BY)) {
          if (match(TokenType.VALUE)) {
            currentMode = InvokeStmt.PassingMode.BY_VALUE;
          } else if (isIdentAt(0, "REFERENCE")) {
            advance();
            currentMode = InvokeStmt.PassingMode.BY_REFERENCE;
          } else if (isIdentAt(0, "CONTENT")) {
            advance();
            currentMode = InvokeStmt.PassingMode.BY_CONTENT;
          } else {
            diagnostics.error(
                peek().span(),
                "Expected VALUE, REFERENCE, or CONTENT after BY in INVOKE USING, found "
                    + describeFound(peek()));
            break;
          }
        } else if (match(TokenType.VALUE)) {
          currentMode = InvokeStmt.PassingMode.BY_VALUE;
        }
        if (!isOperandStart(true, false)) {
          diagnostics.error(
              peek().span(),
              "Expected argument operand in INVOKE USING, found " + describeFound(peek()));
          break;
        }
        Operand arg = parseOperand();
        if (arg == null) {
          break;
        }
        arguments.add(new InvokeStmt.UsingArg(currentMode, arg, span(argStart.span(), arg.span())));
      }
      if (arguments.isEmpty()) {
        diagnostics.error(
            usingTok.span(), "Expected at least one argument after USING in INVOKE statement");
      }
    }

    IdentifierRef returningTarget = null;
    if (isIdentAt(0, "RETURNING")) {
      checkAreaB(peek());
      advance();
      if (!at(TokenType.IDENT) || isDeferredKeywordAtCurrentPos(true, false)) {
        diagnostics.error(
            peek().span(),
            "Expected target identifier after RETURNING in INVOKE statement, found "
                + describeFound(peek()));
      } else {
        returningTarget = parseIdentifierRef();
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
        span(startTok.span(), lastConsumed().span()));
  }

  private ExceptionResult parseExceptionClauses(Token startTok) {
    if (!isExceptionStart()) {
      matchAreaBClause(TokenType.END_INVOKE);
      return new ExceptionResult(List.of(), List.of());
    }
    if (!enterNesting(startTok)) {
      synchronizeToStatementOrPeriod();
      return new ExceptionResult(List.of(), List.of());
    }
    List<Statement> onException = new ArrayList<>();
    List<Statement> notOnException = new ArrayList<>();
    boolean seenOn = false;
    boolean seenNotOn = false;
    boolean holdingNotSlot = false;
    activeTerminators.push(TokenType.END_INVOKE);
    activeExceptionDepth++;
    try {
      while (isExceptionStart()) {
        boolean isNot = isNotOnExceptionStart();
        Token headerTok = consumeExceptionHeader();
        if (isNot) {
          if (holdingNotSlot) {
            openExceptionAwaitingNot--;
            holdingNotSlot = false;
          }
          if (seenNotOn) {
            diagnostics.error(
                headerTok.span(), "Duplicate 'NOT ON EXCEPTION' clause in INVOKE statement");
          }
          seenNotOn = true;
        } else {
          if (seenOn) {
            diagnostics.error(
                headerTok.span(), "Duplicate 'ON EXCEPTION' clause in INVOKE statement");
          }
          seenOn = true;
          if (!seenNotOn && !holdingNotSlot) {
            openExceptionAwaitingNot++;
            holdingNotSlot = true;
          }
        }
        List<Statement> target = isNot ? notOnException : onException;
        while (!at(TokenType.END_INVOKE)
            && !at(TokenType.PERIOD)
            && !isAtProcedureEnd()
            && !isExceptionStart()
            && !isEnclosingScopeBoundary(TokenType.END_INVOKE)) {
          Statement s = parseStatement();
          if (s != null) {
            target.add(s);
          }
        }
      }
      if (!matchAreaBClause(TokenType.END_INVOKE) && isAtProcedureEnd()) {
        unterminatedBlockAtProcedureEnd = true;
      }
      return new ExceptionResult(onException, notOnException);
    } finally {
      if (holdingNotSlot) {
        openExceptionAwaitingNot--;
      }
      activeExceptionDepth--;
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  // 12. SET
  private Statement parseSetStmt() {
    Token startTok = consumeAreaB();
    List<IdentifierRef> targets = new ArrayList<>();
    while (at(TokenType.IDENT) && !isDeferredKeywordAtCurrentPos(true, false)) {
      targets.add(parseIdentifierRef());
    }
    if (targets.isEmpty()) {
      diagnostics.error(
          peek().span(), "Expected target identifier after SET, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    if (matchAreaBClause(TokenType.TO)) {
      if (match(TokenType.TRUE)) {
        return new SetStmt.ToTrue(targets, span(startTok.span(), lastConsumed().span()));
      }
      if (isOperandStart(true, false)) {
        Operand value = parseOperand();
        if (value == null) {
          return null;
        }
        return new SetStmt.ToValue(targets, value, span(startTok.span(), lastConsumed().span()));
      }
      diagnostics.error(
          peek().span(), "Expected TRUE or value after SET ... TO, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    if (at(TokenType.UP) || at(TokenType.DOWN)) {
      boolean up = advance().type() == TokenType.UP;
      if (!matchAreaBClause(TokenType.BY)) {
        diagnostics.error(
            peek().span(),
            "Expected BY after SET ... "
                + (up ? "UP" : "DOWN")
                + ", found "
                + describeFound(peek()));
        synchronizeToStatementOrPeriod();
        return null;
      }
      if (isOperandStart(true, false)) {
        Operand delta = parseOperand();
        if (delta == null) {
          return null;
        }
        return new SetStmt.UpDownBy(
            targets, up, delta, span(startTok.span(), lastConsumed().span()));
      }
      diagnostics.error(
          peek().span(), "Expected operand after SET ... BY, found " + describeFound(peek()));
      synchronizeToStatementOrPeriod();
      return null;
    }
    diagnostics.error(
        peek().span(),
        "Expected TO, UP BY, or DOWN BY in SET statement, found " + describeFound(peek()));
    synchronizeToStatementOrPeriod();
    return null;
  }

  // 13. INITIALIZE
  private Statement parseInitializeStmt() {
    Token startTok = consumeAreaB();
    TargetListResult targetResult = parseTargetList("INITIALIZE", true, activeSizeErrorDepth > 0);
    boolean valid = !targetResult.targets().isEmpty();
    if (!targetResult.sawAttempt()) {
      diagnostics.error(
          peek().span(),
          "Expected target identifier after INITIALIZE, found " + describeFound(peek()));
    }
    List<InitializeStmt.ReplacingClause> replacing = new ArrayList<>();
    if (matchAreaBClause(TokenType.REPLACING)) {
      boolean parsedAny = false;
      while (true) {
        DataCategory cat = parseInitializeCategory();
        if (cat == null) {
          break;
        }
        Token catTok = lastConsumed();
        match(TokenType.DATA);
        if (!matchAreaBClause(TokenType.BY)) {
          diagnostics.error(
              peek().span(),
              "Expected BY in INITIALIZE REPLACING clause, found " + describeFound(peek()));
          valid = false;
          break;
        }
        if (isOperandStart(true, activeSizeErrorDepth > 0)) {
          Operand val = parseOperand();
          if (val != null) {
            replacing.add(
                new InitializeStmt.ReplacingClause(cat, val, span(catTok.span(), val.span())));
          } else {
            valid = false;
          }
        } else {
          diagnostics.error(
              peek().span(),
              "Expected replacement value after BY in INITIALIZE REPLACING, found "
                  + describeFound(peek()));
          valid = false;
          break;
        }
        parsedAny = true;
      }
      if (!parsedAny) {
        diagnostics.error(
            peek().span(),
            "Expected category (ALPHABETIC, ALPHANUMERIC, or NUMERIC) after REPLACING, found "
                + describeFound(peek()));
        valid = false;
      }
    }
    if (!valid) {
      return null;
    }
    return new InitializeStmt(
        targetResult.targets(), replacing, span(startTok.span(), lastConsumed().span()));
  }

  private DataCategory parseInitializeCategory() {
    if (isIdentAt(0, "ALPHABETIC")) {
      advance();
      return DataCategory.ALPHABETIC;
    }
    if (isIdentAt(0, "ALPHANUMERIC")) {
      advance();
      return DataCategory.ALPHANUMERIC;
    }
    if (isIdentAt(0, "NUMERIC")) {
      advance();
      return DataCategory.NUMERIC;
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
    if (!isSizeErrorStart()) {
      matchAreaBClause(endToken);
      return SizeErrorResult.EMPTY;
    }
    if (!enterNesting(peek())) {
      synchronizeToPeriod();
      return SizeErrorResult.EMPTY;
    }
    activeTerminators.push(endToken);
    activeSizeErrorDepth++;
    boolean holdingNotSlot = false;
    try {
      List<Statement> onSizeError = new ArrayList<>();
      List<Statement> notOnSizeError = new ArrayList<>();
      boolean sawOn = false;

      if (isOnSizeErrorStart()) {
        sawOn = true;
        Token clauseStart = consumeSizeErrorHeader();
        boolean onAttempted = false;
        openSizeErrorAwaitingNot++;
        holdingNotSlot = true;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(endToken)
            && !isNotOnSizeErrorStart()
            && !isEnclosingScopeBoundary(endToken)) {
          if (isOnSizeErrorStart()) {
            Token dup = consumeSizeErrorHeader();
            diagnostics.error(
                dup.span(), "Duplicate 'ON SIZE ERROR' clause in " + verb + " statement");
            onAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            onSizeError.add(stmt);
          }
          onAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (onSizeError.isEmpty() && !onAttempted) {
          diagnostics.error(
              clauseStart.span(), "'ON SIZE ERROR' clause requires at least one statement");
        }
      }

      if (isNotOnSizeErrorStart()) {
        if (holdingNotSlot) {
          openSizeErrorAwaitingNot--;
          holdingNotSlot = false;
        }
        Token clauseStart = consumeSizeErrorHeader();
        boolean notOnAttempted = false;
        while (!isAtProcedureEnd()
            && !at(TokenType.PERIOD)
            && !at(endToken)
            && !isEnclosingScopeBoundary(endToken)
            && !(isNotOnSizeErrorStart() && openSizeErrorAwaitingNot > 0)) {
          if (isOnSizeErrorStart()) {
            Token badOn = consumeSizeErrorHeader();
            diagnostics.error(
                badOn.span(),
                sawOn
                    ? "Duplicate 'ON SIZE ERROR' clause in " + verb + " statement"
                    : "'ON SIZE ERROR' must precede 'NOT ON SIZE ERROR' in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          if (isNotOnSizeErrorStart()) {
            Token dupNot = consumeSizeErrorHeader();
            diagnostics.error(
                dupNot.span(), "Duplicate 'NOT ON SIZE ERROR' clause in " + verb + " statement");
            notOnAttempted = true;
            continue;
          }
          int before = pos;
          Statement stmt = parseStatement();
          if (stmt != null) {
            notOnSizeError.add(stmt);
          }
          notOnAttempted = true;
          if (pos == before && !isAtProcedureEnd()) {
            advance();
          }
        }
        if (notOnSizeError.isEmpty() && !notOnAttempted) {
          diagnostics.error(
              clauseStart.span(), "'NOT ON SIZE ERROR' clause requires at least one statement");
        }
      }

      if (holdingNotSlot) {
        openSizeErrorAwaitingNot--;
        holdingNotSlot = false;
      }

      if (at(endToken)) {
        consumeAreaB();
      } else if (at(TokenType.PERIOD)
          || isEnclosingScopeBoundary(endToken)
          || (isNotOnSizeErrorStart() && openSizeErrorAwaitingNot > 0)) {
        // Leave enclosing boundary unconsumed for outer scope.
      } else {
        diagnostics.error(
            startTok.span(),
            "Unterminated "
                + verb
                + " statement: expected '"
                + endTokenName(endToken)
                + "' or '.' before "
                + describeFound(peek()));
        unterminatedBlockAtProcedureEnd = true;
      }

      return new SizeErrorResult(onSizeError, notOnSizeError);
    } finally {
      if (holdingNotSlot) {
        openSizeErrorAwaitingNot--;
      }
      activeSizeErrorDepth--;
      activeTerminators.pop();
      nestingDepth--;
    }
  }

  private boolean isEnclosingScopeBoundary(TokenType ownEndToken) {
    TokenType nextType = peek().type();
    if (nextType != ownEndToken && activeTerminators.contains(nextType)) {
      return true;
    }
    if (ownEndToken != TokenType.END_IF && at(TokenType.ELSE) && openIfsWithoutElse > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_EVALUATE
        && ownEndToken != TokenType.END_SEARCH
        && at(TokenType.WHEN)
        && (activeTerminators.contains(TokenType.END_EVALUATE)
            || activeTerminators.contains(TokenType.END_SEARCH))) {
      return true;
    }
    if (ownEndToken != TokenType.END_READ && isNotAtEndStart() && openAtEndAwaitingNot > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_READ
        && ownEndToken != TokenType.END_WRITE
        && ownEndToken != TokenType.END_REWRITE
        && ownEndToken != TokenType.END_START
        && ownEndToken != TokenType.END_DELETE
        && isNotInvalidKeyStart()
        && openInvalidKeyAwaitingNot > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_STRING
        && ownEndToken != TokenType.END_UNSTRING
        && isNotOnOverflowStart()
        && openOverflowAwaitingNot > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_INVOKE
        && isNotOnExceptionStart()
        && openExceptionAwaitingNot > 0) {
      return true;
    }
    return (ownEndToken == TokenType.END_IF
            || ownEndToken == TokenType.END_READ
            || ownEndToken == TokenType.END_WRITE
            || ownEndToken == TokenType.END_REWRITE
            || ownEndToken == TokenType.END_START
            || ownEndToken == TokenType.END_DELETE
            || ownEndToken == TokenType.END_SEARCH
            || ownEndToken == TokenType.END_STRING
            || ownEndToken == TokenType.END_UNSTRING
            || ownEndToken == TokenType.END_INVOKE)
        && isNotOnSizeErrorStart()
        && openSizeErrorAwaitingNot > 0;
  }

  // -------------------------------------------------------------------------
  // Operands & targets (non-COMPUTE and arithmetic statements)
  // -------------------------------------------------------------------------

  private record OperandListResult(List<Operand> operands, boolean sawAttempt) {}

  private record TargetListResult(List<IdentifierRef> targets, boolean sawAttempt) {}

  private record ArithmeticTargetListResult(
      List<ArithmeticTarget> targets, boolean sawAttempt, boolean valid) {}

  private record RoundedOperandListResult(
      List<Operand> operands,
      List<Boolean> rounded,
      boolean sawAttempt,
      SourceSpan firstRoundedSpan,
      boolean valid) {}

  private OperandListResult parseOperandList(boolean stopOnGoTo, boolean stopOnSizeError) {
    List<Operand> operands = new ArrayList<>();
    boolean sawAttempt = false;
    while (true) {
      if (!isOperandStart(stopOnGoTo, stopOnSizeError && sawAttempt)) {
        break;
      }
      sawAttempt = true;
      Operand op = parseOperand();
      if (op != null) {
        operands.add(op);
      }
    }
    return new OperandListResult(operands, sawAttempt);
  }

  private RoundedOperandListResult parseRoundedOperandList(
      boolean stopOnGoTo, boolean stopOnSizeError) {
    List<Operand> operands = new ArrayList<>();
    List<Boolean> rounded = new ArrayList<>();
    boolean sawAttempt = false;
    SourceSpan firstRoundedSpan = null;
    boolean valid = true;
    while (true) {
      if (at(TokenType.ROUNDED)) {
        Token r = advance();
        diagnostics.error(r.span(), "ROUNDED must immediately follow a target identifier");
        sawAttempt = true;
        valid = false;
        continue;
      }
      if (!isOperandStart(stopOnGoTo, stopOnSizeError && sawAttempt)) {
        break;
      }
      sawAttempt = true;
      Operand op = parseOperand();
      boolean isRounded = false;
      if (matchAreaBClause(TokenType.ROUNDED)) {
        Token rTok = lastConsumed();
        if (op instanceof IdentifierRef) {
          isRounded = true;
          if (firstRoundedSpan == null) {
            firstRoundedSpan = rTok.span();
          }
        } else {
          diagnostics.error(rTok.span(), "ROUNDED cannot be applied to a literal");
          valid = false;
        }
        while (at(TokenType.ROUNDED)) {
          Token dup = advance();
          diagnostics.error(dup.span(), "Duplicate ROUNDED clause");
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

  private TargetListResult parseTargetList(
      String context, boolean stopOnGoTo, boolean stopOnSizeError) {
    List<IdentifierRef> targets = new ArrayList<>();
    boolean sawAttempt = false;
    while (true) {
      if (!isOperandStart(stopOnGoTo, stopOnSizeError && sawAttempt)) {
        break;
      }
      sawAttempt = true;
      if (at(TokenType.IDENT)) {
        targets.add(parseIdentifierRef());
      } else {
        Token badStart = peek();
        Operand bad = parseOperand();
        diagnostics.error(
            bad != null ? bad.span() : badStart.span(),
            "Target of " + context + " must be an identifier, not a literal");
      }
    }
    return new TargetListResult(targets, sawAttempt);
  }

  private ArithmeticTargetListResult parseArithmeticTargetList(
      String context, boolean stopOnGoTo, boolean stopOnSizeError) {
    List<ArithmeticTarget> targets = new ArrayList<>();
    boolean sawAttempt = false;
    boolean valid = true;
    while (true) {
      if (at(TokenType.ROUNDED)) {
        Token r = advance();
        diagnostics.error(r.span(), "ROUNDED must immediately follow a target identifier");
        sawAttempt = true;
        valid = false;
        continue;
      }
      if (!isOperandStart(stopOnGoTo, stopOnSizeError && sawAttempt)) {
        break;
      }
      sawAttempt = true;
      if (at(TokenType.IDENT)) {
        IdentifierRef targetRef = parseIdentifierRef();
        boolean isRounded = matchAreaBClause(TokenType.ROUNDED);
        while (at(TokenType.ROUNDED)) {
          Token dup = advance();
          diagnostics.error(dup.span(), "Duplicate ROUNDED clause");
          valid = false;
        }
        targets.add(new ArithmeticTarget(targetRef, isRounded));
      } else {
        Token badStart = peek();
        Operand bad = parseOperand();
        diagnostics.error(
            bad != null ? bad.span() : badStart.span(),
            "Target of " + context + " must be an identifier, not a literal");
        if (at(TokenType.ROUNDED)) {
          advance();
        }
        valid = false;
      }
    }
    return new ArithmeticTargetListResult(targets, sawAttempt, valid);
  }

  private boolean validateAllIdentifiers(List<Operand> operands, String context) {
    boolean allValid = true;
    for (Operand op : operands) {
      if (!(op instanceof IdentifierRef)) {
        diagnostics.error(
            op.span(), "Target of " + context + " must be an identifier, not a literal");
        allValid = false;
      }
    }
    return allValid;
  }

  private boolean hasTopLevelColonInParens() {
    int depth = 1;
    for (int i = pos + 1; i < tokens.size(); i++) {
      TokenType t = tokens.get(i).type();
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
    Token lparen = advance();
    if (!enterNesting(lparen)) {
      return null;
    }
    try {
      Expr start = parseExpr();
      if (start == null) {
        diagnostics.error(peek().span(), "Expected reference modification start expression");
      }
      if (!match(TokenType.COLON)) {
        diagnostics.error(peek().span(), "Expected ':' in reference modification");
      }
      Expr length = null;
      if (!at(TokenType.RPAREN)
          && !at(TokenType.EOF)
          && !at(TokenType.PERIOD)
          && !isDivisionStart()) {
        length = parseExpr();
      }
      if (!match(TokenType.RPAREN)) {
        diagnostics.error(peek().span(), "Expected ')' to close reference modification");
      }
      return start != null
          ? new IdentifierRef.RefMod(start, length, span(lparen.span(), lastConsumed().span()))
          : null;
    } finally {
      nestingDepth--;
    }
  }

  private IdentifierRef parseIdentifierRef() {
    Token nameTok = advance();
    List<String> qualifiers = new ArrayList<>();
    List<Expr> subscripts = new ArrayList<>();
    boolean seenSubscripts = false;
    IdentifierRef.RefMod refMod = null;
    while (true) {
      if (at(TokenType.OF) || at(TokenType.IN)) {
        if (refMod != null) {
          break;
        }
        advance();
        if (at(TokenType.IDENT)) {
          qualifiers.add(advance().lexeme());
        } else {
          diagnostics.error(
              peek().span(), "Expected qualifier name after OF/IN, found " + describeFound(peek()));
          break;
        }
      } else if (at(TokenType.LPAREN)) {
        if (hasTopLevelColonInParens()) {
          if (refMod != null) {
            diagnostics.error(
                peek().span(), "Identifier reference cannot have multiple reference modifiers");
            parseRefMod();
          } else {
            refMod = parseRefMod();
          }
        } else if (refMod != null) {
          diagnostics.error(peek().span(), "Subscripts must precede reference modification");
          Token lparen = advance();
          if (!enterNesting(lparen)) {
            break;
          }
          try {
            while (!at(TokenType.RPAREN)
                && !at(TokenType.EOF)
                && !at(TokenType.PERIOD)
                && !isDivisionStart()) {
              if (parseExpr() == null) {
                break;
              }
            }
            match(TokenType.RPAREN);
          } finally {
            nestingDepth--;
          }
        } else {
          Token lparen = advance();
          boolean duplicateSubscripts = seenSubscripts;
          if (duplicateSubscripts) {
            diagnostics.error(
                lparen.span(),
                "Identifier reference cannot have multiple subscript lists; combine subscripts in a single '(...)'");
          }
          seenSubscripts = true;
          if (!enterNesting(lparen)) {
            break;
          }
          try {
            boolean parsedAny = false;
            while (!at(TokenType.RPAREN)
                && !at(TokenType.EOF)
                && !at(TokenType.PERIOD)
                && !isDivisionStart()) {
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
              diagnostics.error(peek().span(), "Expected subscript expression inside parentheses");
            }
            if (!match(TokenType.RPAREN)) {
              diagnostics.error(peek().span(), "Expected ')' to close subscript list");
            }
          } finally {
            nestingDepth--;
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
        span(nameTok.span(), lastConsumed().span()));
  }

  private boolean isFunctionCallStart() {
    if (!isIdentAt(0, "FUNCTION") || !atOffset(1, TokenType.IDENT)) {
      return false;
    }
    String fnName = peekAt(1).lexeme().toUpperCase(Locale.ROOT);
    return KNOWN_INTRINSIC_FUNCTIONS.contains(fnName) || atOffset(2, TokenType.LPAREN);
  }

  private FunctionCall parseFunctionCall() {
    Token fnKw = advance(); // FUNCTION
    Token nameTok = advance();
    String fnName = nameTok.lexeme().toUpperCase(Locale.ROOT);
    List<Expr> args = new ArrayList<>();
    FunctionCall.TrimMode trimMode = FunctionCall.TrimMode.BOTH;
    IdentifierRef.RefMod refMod = null;

    if (at(TokenType.LPAREN)) {
      if (hasTopLevelColonInParens()) {
        // Zero-arg function with immediate reference modification, e.g. FUNCTION CURRENT-DATE(1:8)
        refMod = parseRefMod();
      } else {
        Token lparen = advance();
        if (enterNesting(lparen)) {
          boolean savedInFnArg = inFunctionArgList;
          inFunctionArgList = true;
          try {
            while (!at(TokenType.RPAREN)
                && !at(TokenType.EOF)
                && !at(TokenType.PERIOD)
                && !isDivisionStart()) {
              if (fnName.equals("TRIM")
                  && !args.isEmpty()
                  && (isIdentAt(0, "LEADING") || isIdentAt(0, "TRAILING"))) {
                trimMode =
                    isIdentAt(0, "LEADING")
                        ? FunctionCall.TrimMode.LEADING
                        : FunctionCall.TrimMode.TRAILING;
                advance();
                break;
              }
              Expr arg = parseExpr();
              if (arg == null) {
                break;
              }
              args.add(arg);
            }
            if (!match(TokenType.RPAREN)) {
              diagnostics.error(peek().span(), "Expected ')' to close FUNCTION argument list");
            }
          } finally {
            inFunctionArgList = savedInFnArg;
            nestingDepth--;
          }
        }
        if (at(TokenType.LPAREN) && hasTopLevelColonInParens()) {
          refMod = parseRefMod();
        }
      }
    }

    return new FunctionCall(
        fnName, args, trimMode, refMod, span(fnKw.span(), lastConsumed().span()));
  }

  private Operand parseOperand() {
    Token tok = peek();
    return switch (tok.type()) {
      case IDENT -> isFunctionCallStart() ? parseFunctionCall() : parseIdentifierRef();
      case NUMBER -> {
        advance();
        yield NumericLiteral.of(tok.lexeme(), tok.span());
      }
      case PLUS, MINUS -> {
        Token signTok = advance();
        if (at(TokenType.NUMBER)) {
          Token numTok = advance();
          yield NumericLiteral.of(
              signTok.lexeme() + numTok.lexeme(), span(signTok.span(), numTok.span()));
        }
        diagnostics.error(
            signTok.span(),
            "Sign '" + signTok.lexeme() + "' must be followed by a numeric literal");
        yield null;
      }
      case STRING -> {
        advance();
        yield new StringLiteral(tok.lexeme(), tok.span());
      }
      case SPACE, SPACES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.SPACE, tok.span());
      }
      case ZERO, ZEROS, ZEROES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.ZERO, tok.span());
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.HIGH_VALUE, tok.span());
      }
      case LOW_VALUE, LOW_VALUES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.LOW_VALUE, tok.span());
      }
      case QUOTE, QUOTES -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.QUOTE, tok.span());
      }
      case NULL, NULLS -> {
        advance();
        yield new FigurativeLiteral(FigurativeKind.NULL, tok.span());
      }
      case ALL -> parseAllFigurative();
      default -> {
        diagnostics.error(tok.span(), "Expected operand, found " + describeFound(tok));
        yield null;
      }
    };
  }

  private boolean isOperandStart(boolean stopOnGoTo, boolean stopOnSizeError) {
    return switch (peek().type()) {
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
          isFunctionCallStart() || !isDeferredKeywordAtCurrentPos(stopOnGoTo, stopOnSizeError);
      default -> false;
    };
  }

  // -------------------------------------------------------------------------
  // Expressions (ISO COBOL-85 precedence: () > unary +/- > ** > * / > + -)
  // -------------------------------------------------------------------------

  private Expr parseExpr() {
    lastExprHeight = 0;
    return parseAddExpr();
  }

  private Expr parseAddExpr() {
    return parseAddTail(parseMulExpr());
  }

  private boolean isFunctionArgSignStart(Expr left) {
    if (!inFunctionArgList) {
      return false;
    }
    Token opTok = peek();
    if (opTok.type() != TokenType.PLUS && opTok.type() != TokenType.MINUS) {
      return false;
    }
    if (opTok.precededByComma()) {
      return true;
    }
    // Space-separated signed literal (e.g. FUNCTION MAX(10 -5)): whitespace before sign,
    // no whitespace between sign and numeric literal.
    if (atOffset(1, TokenType.NUMBER)) {
      Token numTok = peekAt(1);
      boolean signAdjacentToNum =
          opTok.span().endLine() == numTok.span().startLine()
              && opTok.span().endColumn() + 1 == numTok.span().startColumn();
      boolean leftAdjacentToSign =
          left.span().endLine() == opTok.span().startLine()
              && left.span().endColumn() + 1 == opTok.span().startColumn();
      if (signAdjacentToNum && !leftAdjacentToSign) {
        return true;
      }
    }
    return false;
  }

  private Expr parseAddTail(Expr left) {
    if (left == null) {
      return null;
    }
    int leftHeight = lastExprHeight;
    while ((at(TokenType.PLUS) || at(TokenType.MINUS)) && !isFunctionArgSignStart(left)) {
      Token opTok = advance();
      if (nestingDepth + leftHeight >= MAX_NESTING_DEPTH) {
        diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
        synchronizeToStatementOrPeriod();
        return null;
      }
      BinaryOp op = opTok.type() == TokenType.PLUS ? BinaryOp.ADD : BinaryOp.SUB;
      nestingDepth++;
      Expr right;
      try {
        right = parseMulExpr();
      } finally {
        nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, lastExprHeight) + 1;
      left = new BinaryExpr(left, op, right, span(left.span(), right.span()));
    }
    lastExprHeight = leftHeight;
    return left;
  }

  private Expr parseMulExpr() {
    return parseMulTail(parsePowExpr());
  }

  private Expr parseMulTail(Expr left) {
    if (left == null) {
      return null;
    }
    int leftHeight = lastExprHeight;
    while (at(TokenType.STAR) || at(TokenType.SLASH)) {
      Token opTok = advance();
      if (nestingDepth + leftHeight >= MAX_NESTING_DEPTH) {
        diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
        synchronizeToStatementOrPeriod();
        return null;
      }
      BinaryOp op = opTok.type() == TokenType.STAR ? BinaryOp.MUL : BinaryOp.DIV;
      nestingDepth++;
      Expr right;
      try {
        right = parsePowExpr();
      } finally {
        nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, lastExprHeight) + 1;
      left = new BinaryExpr(left, op, right, span(left.span(), right.span()));
    }
    lastExprHeight = leftHeight;
    return left;
  }

  private Expr parsePowExpr() {
    return parsePowTail(parseUnaryExpr());
  }

  private Expr parsePowTail(Expr left) {
    if (left == null) {
      return null;
    }
    // Left-associative ** with unary +/- on RHS (e.g. -2 ** 2 == (-2) ** 2, 2 ** -3 == 2 ** (-3)).
    int leftHeight = lastExprHeight;
    while (at(TokenType.STAR_STAR)) {
      Token opTok = advance();
      if (nestingDepth + leftHeight >= MAX_NESTING_DEPTH) {
        diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
        synchronizeToStatementOrPeriod();
        return null;
      }
      nestingDepth++;
      Expr right;
      try {
        right = parseUnaryExpr();
      } finally {
        nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, lastExprHeight) + 1;
      left = new BinaryExpr(left, BinaryOp.POW, right, span(left.span(), right.span()));
    }
    lastExprHeight = leftHeight;
    return left;
  }

  private Expr parseExprTail(Expr primary) {
    return parseAddTail(parseMulTail(parsePowTail(primary)));
  }

  private Expr parseUnaryExpr() {
    if (at(TokenType.PLUS) || at(TokenType.MINUS)) {
      Token opTok = advance();
      if (!enterNesting(opTok)) {
        synchronizeToStatementOrPeriod();
        return null;
      }
      try {
        UnaryOp op = opTok.type() == TokenType.PLUS ? UnaryOp.PLUS : UnaryOp.MINUS;
        Expr operand = parseUnaryExpr();
        if (operand == null) {
          return null;
        }
        lastExprHeight++;
        return new UnaryExpr(op, operand, span(opTok.span(), operand.span()));
      } finally {
        nestingDepth--;
      }
    }
    return parsePrimaryExpr();
  }

  private Expr parsePrimaryExpr() {
    Token tok = peek();
    return switch (tok.type()) {
      case LPAREN -> {
        Token lparen = advance();
        if (!enterNesting(lparen)) {
          synchronizeToStatementOrPeriod();
          yield null;
        }
        boolean savedInFnArg = inFunctionArgList;
        inFunctionArgList = false;
        try {
          Expr inner = parseExpr();
          if (inner == null) {
            match(TokenType.RPAREN);
            yield null;
          }
          if (!match(TokenType.RPAREN)) {
            diagnostics.error(peek().span(), "Expected ')' to close parenthesized expression");
          }
          // Preserve lastExprHeight from inner so enclosing tail loops see true subtree height.
          yield inner;
        } finally {
          inFunctionArgList = savedInFnArg;
          nestingDepth--;
        }
      }
      case IDENT -> {
        if (isFunctionCallStart()) {
          FunctionCall fn = parseFunctionCall();
          lastExprHeight = 0;
          yield new OperandExpr(fn, fn.span());
        }
        if (isDeferredKeywordAtCurrentPos(false, false)) {
          diagnostics.error(tok.span(), "Expected expression, found " + describeFound(tok));
          yield null;
        }
        IdentifierRef ref = parseIdentifierRef();
        lastExprHeight = 0;
        yield new OperandExpr(ref, ref.span());
      }
      case NUMBER -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(NumericLiteral.of(tok.lexeme(), tok.span()), tok.span());
      }
      case STRING -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(new StringLiteral(tok.lexeme(), tok.span()), tok.span());
      }
      case SPACE, SPACES -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.SPACE, tok.span()), tok.span());
      }
      case ZERO, ZEROS, ZEROES -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.ZERO, tok.span()), tok.span());
      }
      case HIGH_VALUE, HIGH_VALUES -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(
            new FigurativeLiteral(FigurativeKind.HIGH_VALUE, tok.span()), tok.span());
      }
      case LOW_VALUE, LOW_VALUES -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(
            new FigurativeLiteral(FigurativeKind.LOW_VALUE, tok.span()), tok.span());
      }
      case QUOTE, QUOTES -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.QUOTE, tok.span()), tok.span());
      }
      case NULL, NULLS -> {
        advance();
        lastExprHeight = 0;
        yield new OperandExpr(new FigurativeLiteral(FigurativeKind.NULL, tok.span()), tok.span());
      }
      case ALL -> {
        FigurativeLiteral allLit = parseAllFigurative();
        lastExprHeight = 0;
        yield allLit != null ? new OperandExpr(allLit, allLit.span()) : null;
      }
      default -> {
        diagnostics.error(tok.span(), "Expected expression, found " + describeFound(tok));
        yield null;
      }
    };
  }

  // -------------------------------------------------------------------------
  // Conditions (zero-backtracking O(n) disambiguation of '(' and 'NOT')
  // -------------------------------------------------------------------------

  private sealed interface ExprOrCondition permits JustExpr, JustCondition {}

  private record JustExpr(Expr expr) implements ExprOrCondition {}

  private record JustCondition(Condition condition) implements ExprOrCondition {}

  private Condition parseOrCondition() {
    AbbrevContext saved = abbrevContext;
    abbrevContext = null;
    lastCondHeight = 0;
    try {
      return parseOrTail(parseAndCondition());
    } finally {
      abbrevContext = saved;
    }
  }

  private Condition parseOrTail(Condition left) {
    if (left == null) {
      return null;
    }
    int leftHeight = lastCondHeight;
    while (at(TokenType.OR)) {
      Token opTok = advance();
      if (nestingDepth + leftHeight >= MAX_NESTING_DEPTH) {
        diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
        synchronizeCondition();
        return null;
      }
      nestingDepth++;
      Condition right;
      try {
        right = parseAndCondition();
      } finally {
        nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, lastCondHeight) + 1;
      left = new LogicalCondition(left, LogicalOp.OR, right, span(left.span(), right.span()));
    }
    lastCondHeight = leftHeight;
    return left;
  }

  private Condition parseAndCondition() {
    return parseAndTail(parseNotCondition());
  }

  private Condition parseAndTail(Condition left) {
    if (left == null) {
      return null;
    }
    int leftHeight = lastCondHeight;
    while (at(TokenType.AND)) {
      Token opTok = advance();
      if (nestingDepth + leftHeight >= MAX_NESTING_DEPTH) {
        diagnostics.error(
            opTok.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
        synchronizeCondition();
        return null;
      }
      nestingDepth++;
      Condition right;
      try {
        right = parseNotCondition();
      } finally {
        nestingDepth--;
      }
      if (right == null) {
        return null;
      }
      leftHeight = Math.max(leftHeight, lastCondHeight) + 1;
      left = new LogicalCondition(left, LogicalOp.AND, right, span(left.span(), right.span()));
    }
    lastCondHeight = leftHeight;
    return left;
  }

  private boolean isAbbrevExplicitRelOpStart() {
    return switch (peek().type()) {
      case EQ, GT, LT, GE, LE, EQUAL, GREATER, LESS -> true;
      case IS -> isDirectRelOpAt(1) || (atOffset(1, TokenType.NOT) && isDirectRelOpAt(2));
      case NOT -> isDirectRelOpAt(1);
      default -> false;
    };
  }

  private boolean isDirectRelOpAt(int offset) {
    return switch (peekAt(offset).type()) {
      case EQ, GT, LT, GE, LE, EQUAL, GREATER, LESS -> true;
      default -> false;
    };
  }

  private Condition parseNotCondition() {
    if (abbrevContext != null && isAbbrevExplicitRelOpStart()) {
      return parseComparisonTail(abbrevContext.subject());
    }
    if (at(TokenType.NOT)) {
      Token notTok = advance();
      if (!enterNesting(notTok)) {
        synchronizeCondition();
        return null;
      }
      try {
        if (abbrevContext != null && !at(TokenType.LPAREN) && !at(TokenType.NOT)) {
          Expr expr = parseExpr();
          if (expr == null) {
            return null;
          }
          if (isConditionTailStart()) {
            Condition inner = parseConditionTail(expr);
            if (inner == null) {
              return null;
            }
            lastCondHeight++;
            return new NotCondition(inner, span(notTok.span(), inner.span()));
          }
          // Abbreviated object with NOT, e.g. IF A = 1 OR NOT 2 (or IF A = 1 AND NOT FLAG-OK)
          lastCondHeight = lastExprHeight;
          return new ComparisonCondition(
              abbrevContext.subject(),
              abbrevContext.op(),
              !abbrevContext.negated(),
              expr,
              span(notTok.span(), expr.span()),
              true,
              true);
        }
        Condition inner = parseNotCondition();
        if (inner == null) {
          return null;
        }
        lastCondHeight++;
        return new NotCondition(inner, span(notTok.span(), inner.span()));
      } finally {
        nestingDepth--;
      }
    }
    return parsePrimaryCondition();
  }

  private Condition parsePrimaryCondition() {
    if (abbrevContext != null && isAbbrevExplicitRelOpStart()) {
      return parseComparisonTail(abbrevContext.subject());
    }
    if (at(TokenType.LPAREN)) {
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
      if (abbrevContext != null) {
        lastCondHeight = lastExprHeight;
        return new ComparisonCondition(
            abbrevContext.subject(),
            abbrevContext.op(),
            abbrevContext.negated(),
            fullExpr,
            fullExpr.span(),
            true,
            false);
      }
      if (fullExpr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
        lastCondHeight = 0;
        abbrevContext = null;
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
    if (abbrevContext != null) {
      lastCondHeight = lastExprHeight;
      return new ComparisonCondition(
          abbrevContext.subject(),
          abbrevContext.op(),
          abbrevContext.negated(),
          left,
          left.span(),
          true,
          false);
    }
    if (left instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
      lastCondHeight = 0;
      abbrevContext = null;
      return new ConditionNameCondition(ref, s);
    }
    return parseConditionTail(left);
  }

  private ExprOrCondition parseParenExprOrCondition() {
    Token lparen = advance();
    if (!enterNesting(lparen)) {
      synchronizeCondition();
      return null;
    }
    AbbrevContext savedAbbrev = abbrevContext;
    abbrevContext = null;
    try {
      ExprOrCondition inner;
      if (at(TokenType.NOT)) {
        // Arithmetic expressions can never start with NOT, so this is deterministically a
        // condition.
        Condition cond = parseOrCondition();
        inner = cond == null ? null : new JustCondition(cond);
      } else if (at(TokenType.LPAREN)) {
        ExprOrCondition sub = parseParenExprOrCondition();
        if (sub == null) {
          inner = null;
        } else if (sub instanceof JustCondition(Condition subCond)) {
          Condition full = parseOrTail(parseAndTail(subCond));
          inner = full == null ? null : new JustCondition(full);
        } else {
          Expr fullExpr = parseExprTail(((JustExpr) sub).expr());
          if (fullExpr == null) {
            inner = null;
          } else if (isConditionTailStart()) {
            Condition cmp = parseConditionTail(fullExpr);
            Condition full = cmp == null ? null : parseOrTail(parseAndTail(cmp));
            inner = full == null ? null : new JustCondition(full);
          } else if ((at(TokenType.AND) || at(TokenType.OR))
              && fullExpr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
            lastCondHeight = 0;
            Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
            inner = full == null ? null : new JustCondition(full);
          } else {
            inner = new JustExpr(fullExpr);
          }
        }
      } else {
        Expr expr = parseExpr();
        if (expr == null) {
          inner = null;
        } else if (isConditionTailStart()) {
          Condition cmp = parseConditionTail(expr);
          Condition full = cmp == null ? null : parseOrTail(parseAndTail(cmp));
          inner = full == null ? null : new JustCondition(full);
        } else if ((at(TokenType.AND) || at(TokenType.OR))
            && expr instanceof OperandExpr(IdentifierRef ref, SourceSpan s)) {
          lastCondHeight = 0;
          Condition full = parseOrTail(parseAndTail(new ConditionNameCondition(ref, s)));
          inner = full == null ? null : new JustCondition(full);
        } else {
          inner = new JustExpr(expr);
        }
      }

      if (inner == null) {
        match(TokenType.RPAREN);
        return null;
      }
      if (!match(TokenType.RPAREN)) {
        diagnostics.error(
            peek().span(), "Expected ')' to close parenthesized expression or condition");
      }
      return inner;
    } finally {
      abbrevContext = savedAbbrev;
      nestingDepth--;
    }
  }

  private Condition parseConditionTail(Expr left) {
    int leftExprHeight = lastExprHeight;
    boolean seenIs = match(TokenType.IS);
    boolean negated = match(TokenType.NOT);

    ClassCondition.ClassKind classKind = matchClassKind();
    if (classKind != null) {
      abbrevContext = null;
      lastCondHeight = leftExprHeight;
      if (left instanceof OperandExpr(Operand op, SourceSpan s)) {
        return new ClassCondition(op, classKind, negated, span(s, lastConsumed().span()));
      }
      diagnostics.error(
          left.span(), "Class condition requires an identifier or operand, not an expression");
      return null;
    }

    SignCondition.SignKind signKind = matchSignKind();
    if (signKind != null) {
      abbrevContext = null;
      lastCondHeight = leftExprHeight;
      return new SignCondition(left, signKind, negated, span(left.span(), lastConsumed().span()));
    }

    return parseComparisonOpAndRight(left, leftExprHeight, seenIs, negated);
  }

  private ClassCondition.ClassKind matchClassKind() {
    if (isIdentAt(0, "NUMERIC")) {
      advance();
      return ClassCondition.ClassKind.NUMERIC;
    }
    if (isIdentAt(0, "ALPHABETIC")) {
      advance();
      return ClassCondition.ClassKind.ALPHABETIC;
    }
    if (isIdentAt(0, "ALPHABETIC-LOWER")) {
      advance();
      return ClassCondition.ClassKind.ALPHABETIC_LOWER;
    }
    if (isIdentAt(0, "ALPHABETIC-UPPER")) {
      advance();
      return ClassCondition.ClassKind.ALPHABETIC_UPPER;
    }
    return null;
  }

  private SignCondition.SignKind matchSignKind() {
    if (isIdentAt(0, "POSITIVE")) {
      advance();
      return SignCondition.SignKind.POSITIVE;
    }
    if (isIdentAt(0, "NEGATIVE")) {
      advance();
      return SignCondition.SignKind.NEGATIVE;
    }
    if (at(TokenType.ZERO) || at(TokenType.ZEROS) || at(TokenType.ZEROES)) {
      advance();
      return SignCondition.SignKind.ZERO;
    }
    return null;
  }

  private ComparisonCondition parseComparisonTail(Expr left) {
    int leftExprHeight = lastExprHeight;
    boolean seenIs = match(TokenType.IS);
    boolean negated = match(TokenType.NOT);
    return parseComparisonOpAndRight(left, leftExprHeight, seenIs, negated);
  }

  private ComparisonCondition parseComparisonOpAndRight(
      Expr left, int leftExprHeight, boolean seenIs, boolean negated) {
    ComparisonOp op;
    switch (peek().type()) {
      case EQ -> {
        advance();
        op = ComparisonOp.EQ;
      }
      case GT -> {
        advance();
        op = ComparisonOp.GT;
      }
      case LT -> {
        advance();
        op = ComparisonOp.LT;
      }
      case GE -> {
        advance();
        op = ComparisonOp.GE;
      }
      case LE -> {
        advance();
        op = ComparisonOp.LE;
      }
      case EQUAL -> {
        advance();
        match(TokenType.TO);
        op = ComparisonOp.EQ;
      }
      case GREATER -> {
        advance();
        match(TokenType.THAN);
        // Only consume OR as part of GREATER [THAN] OR EQUAL [TO] when followed by EQUAL.
        if (at(TokenType.OR) && atOffset(1, TokenType.EQUAL)) {
          advance();
          advance();
          match(TokenType.TO);
          op = ComparisonOp.GE;
        } else {
          op = ComparisonOp.GT;
        }
      }
      case LESS -> {
        advance();
        match(TokenType.THAN);
        if (at(TokenType.OR) && atOffset(1, TokenType.EQUAL)) {
          advance();
          advance();
          match(TokenType.TO);
          op = ComparisonOp.LE;
        } else {
          op = ComparisonOp.LT;
        }
      }
      default -> {
        if (negated) {
          diagnostics.error(
              peek().span(),
              "Expected relational operator after 'NOT', found " + describeFound(peek()));
        } else if (seenIs) {
          diagnostics.error(
              peek().span(),
              "Expected relational operator after 'IS', found " + describeFound(peek()));
        } else {
          diagnostics.error(
              peek().span(), "Expected relational operator, found " + describeFound(peek()));
        }
        return null;
      }
    }

    Expr right = parseExpr();
    if (right == null) {
      return null;
    }
    lastCondHeight = Math.max(leftExprHeight, lastExprHeight);
    abbrevContext = new AbbrevContext(left, op, negated);
    return new ComparisonCondition(left, op, negated, right, span(left.span(), right.span()));
  }

  private boolean isClassOrSignKeywordAt(int offset) {
    TokenType t = peekAt(offset).type();
    if (t == TokenType.ZERO || t == TokenType.ZEROS || t == TokenType.ZEROES) {
      return true;
    }
    if (t != TokenType.IDENT) {
      return false;
    }
    String u = peekAt(offset).lexeme().toUpperCase(Locale.ROOT);
    return u.equals("NUMERIC")
        || u.equals("ALPHABETIC")
        || u.equals("ALPHABETIC-LOWER")
        || u.equals("ALPHABETIC-UPPER")
        || u.equals("POSITIVE")
        || u.equals("NEGATIVE");
  }

  private boolean isConditionTailStart() {
    if (isRelOpStart()) {
      return true;
    }
    return isClassOrSignKeywordAt(0);
  }

  private boolean isRelOpStart() {
    return switch (peek().type()) {
      case EQ, GT, LT, GE, LE, IS, NOT, EQUAL, GREATER, LESS -> true;
      default -> false;
    };
  }

  // -------------------------------------------------------------------------
  // Phase 2 detection, Area A/B warnings & recovery helpers
  // -------------------------------------------------------------------------

  private boolean isDeferredKeywordAtCurrentPos(boolean stopOnGoTo, boolean stopOnSizeError) {
    if (!at(TokenType.IDENT)) {
      return false;
    }
    String upper = peek().lexeme().toUpperCase(Locale.ROOT);
    if (stopOnGoTo && upper.equals("GO") && atOffset(1, TokenType.TO)) {
      return true;
    }
    if (stopOnGoTo && upper.equals("STRING") && isStringStatementStart()) {
      return true;
    }
    if (stopOnGoTo && upper.equals("START") && isStartStatementStart()) {
      return true;
    }
    if (stopOnGoTo && upper.equals("DELETE") && isDeleteStatementStart()) {
      return true;
    }
    if (stopOnSizeError && isIdentSizeErrorAtCurrentPos(upper)) {
      return true;
    }
    if (activeOverflowDepth > 0 && isOnOverflowStart()) {
      return true;
    }
    if (activeExceptionDepth > 0 && isOnExceptionStart()) {
      return true;
    }
    if (activeInvalidKeyDepth > 0 && isOnInvalidKeyStart()) {
      return true;
    }
    return upper.equals("NEXT") && isIdentAt(1, "SENTENCE");
  }

  private boolean isInvalidKeyStartAt(int offset) {
    if (isIdentAt(offset, "INVALID") && isIdentAt(offset + 1, "KEY")) {
      return true;
    }
    return atOffset(offset, TokenType.NOT)
        && isIdentAt(offset + 1, "INVALID")
        && isIdentAt(offset + 2, "KEY");
  }

  private boolean isStartStatementStart() {
    if (!atOffset(1, TokenType.IDENT)) {
      return false;
    }
    String targetUpper = tokens.get(pos + 1).lexeme().toUpperCase(Locale.ROOT);
    if (declaredFileNames.contains(targetUpper)
        || isInvalidKeyStartAt(2)
        || atOffset(2, TokenType.END_START)) {
      return true;
    }
    if (!isIdentAt(2, "KEY")) {
      return false;
    }
    int opOff = 3;
    if (atOffset(opOff, TokenType.IS)) {
      opOff++;
    }
    if (atOffset(opOff, TokenType.NOT)) {
      opOff++;
    }
    return atOffset(opOff, TokenType.EQ)
        || atOffset(opOff, TokenType.EQUAL)
        || atOffset(opOff, TokenType.GT)
        || atOffset(opOff, TokenType.GREATER)
        || atOffset(opOff, TokenType.GE)
        || atOffset(opOff, TokenType.LT)
        || atOffset(opOff, TokenType.LESS)
        || atOffset(opOff, TokenType.LE);
  }

  private boolean isDeleteStatementStart() {
    if (!atOffset(1, TokenType.IDENT)) {
      return false;
    }
    String targetUpper = tokens.get(pos + 1).lexeme().toUpperCase(Locale.ROOT);
    return declaredFileNames.contains(targetUpper)
        || isIdentAt(2, "RECORD")
        || isInvalidKeyStartAt(2)
        || atOffset(2, TokenType.END_DELETE);
  }

  private boolean isOnInvalidKeyStart() {
    return isIdentAt(0, "INVALID") && isIdentAt(1, "KEY");
  }

  private boolean isNotInvalidKeyStart() {
    return at(TokenType.NOT) && isIdentAt(1, "INVALID") && isIdentAt(2, "KEY");
  }

  private boolean isInvalidKeyStart() {
    return isOnInvalidKeyStart() || isNotInvalidKeyStart();
  }

  private Token consumeInvalidKeyHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      advance(); // INVALID
      advance(); // KEY
    } else {
      advance(); // KEY (INVALID was consumed as startTok)
    }
    return startTok;
  }

  private boolean isIdentSizeErrorAtCurrentPos(String upper) {
    if (upper.equals("ON") && isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR")) {
      return true;
    }
    return upper.equals("SIZE") && isIdentAt(1, "ERROR");
  }

  private boolean isOnSizeErrorStart() {
    return (isIdentAt(0, "ON") && isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR"))
        || (isIdentAt(0, "SIZE") && isIdentAt(1, "ERROR"));
  }

  private boolean isNotOnSizeErrorStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "ON") && isIdentAt(2, "SIZE") && isIdentAt(3, "ERROR"))
        || (isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR"));
  }

  private boolean isSizeErrorStart() {
    return isOnSizeErrorStart() || isNotOnSizeErrorStart();
  }

  private Token consumeSizeErrorHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      if (isIdentAt(0, "ON")) {
        advance();
      }
      advance(); // SIZE
      advance(); // ERROR
    } else if (startTok.lexeme().equalsIgnoreCase("ON")) {
      advance(); // SIZE
      advance(); // ERROR
    } else {
      advance(); // ERROR (SIZE was consumed as startTok)
    }
    return startTok;
  }

  private boolean isOnOverflowStart() {
    return (isIdentAt(0, "ON") && isIdentAt(1, "OVERFLOW")) || isIdentAt(0, "OVERFLOW");
  }

  private boolean isNotOnOverflowStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "ON") && isIdentAt(2, "OVERFLOW")) || isIdentAt(1, "OVERFLOW");
  }

  private boolean isOverflowStart() {
    return isOnOverflowStart() || isNotOnOverflowStart();
  }

  private Token consumeOverflowHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      if (isIdentAt(0, "ON")) {
        advance();
      }
      advance(); // OVERFLOW
    } else if (startTok.lexeme().equalsIgnoreCase("ON")) {
      advance(); // OVERFLOW
    }
    return startTok;
  }

  private boolean isOnExceptionStart() {
    return (isIdentAt(0, "ON") && isIdentAt(1, "EXCEPTION")) || isIdentAt(0, "EXCEPTION");
  }

  private boolean isNotOnExceptionStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "ON") && isIdentAt(2, "EXCEPTION")) || isIdentAt(1, "EXCEPTION");
  }

  private boolean isExceptionStart() {
    return isOnExceptionStart() || isNotOnExceptionStart();
  }

  private Token consumeExceptionHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      if (isIdentAt(0, "ON")) {
        advance();
      }
      advance(); // EXCEPTION
    } else if (startTok.lexeme().equalsIgnoreCase("ON")) {
      advance(); // EXCEPTION
    }
    return startTok;
  }

  private boolean isEndProgramStart() {
    return isIdentAt(0, "END") && isIdentAt(1, "PROGRAM");
  }

  private boolean isOnAtEndStart() {
    return (isIdentAt(0, "AT") && isIdentAt(1, "END"))
        || (isIdentAt(0, "END") && !isEndProgramStart());
  }

  private boolean isNotAtEndStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "AT") && isIdentAt(2, "END")) || isIdentAt(1, "END");
  }

  private boolean isAtEndStart() {
    return isOnAtEndStart() || isNotAtEndStart();
  }

  private Token consumeAtEndHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      if (isIdentAt(0, "AT")) {
        advance();
      }
      advance(); // END
    } else if (startTok.lexeme().equalsIgnoreCase("AT")) {
      advance(); // END
    }
    return startTok;
  }

  private static String matchingVerbForTerminator(TokenType type) {
    return switch (type) {
      case END_IF -> "IF";
      case END_ADD -> "ADD";
      case END_SUBTRACT -> "SUBTRACT";
      case END_MULTIPLY -> "MULTIPLY";
      case END_DIVIDE -> "DIVIDE";
      case END_COMPUTE -> "COMPUTE";
      case END_DISPLAY -> "DISPLAY";
      case END_PERFORM -> "PERFORM";
      case END_EVALUATE -> "EVALUATE";
      case END_READ -> "READ";
      case END_WRITE -> "WRITE";
      case END_REWRITE -> "REWRITE";
      case END_START -> "START";
      case END_DELETE -> "DELETE";
      case END_STRING -> "STRING";
      case END_UNSTRING -> "UNSTRING";
      case END_SEARCH -> "SEARCH";
      case END_INVOKE -> "INVOKE";
      default -> null;
    };
  }

  private static String endTokenName(TokenType type) {
    return switch (type) {
      case END_IF -> "END-IF";
      case END_ADD -> "END-ADD";
      case END_SUBTRACT -> "END-SUBTRACT";
      case END_MULTIPLY -> "END-MULTIPLY";
      case END_DIVIDE -> "END-DIVIDE";
      case END_COMPUTE -> "END-COMPUTE";
      case END_DISPLAY -> "END-DISPLAY";
      case END_PERFORM -> "END-PERFORM";
      case END_EVALUATE -> "END-EVALUATE";
      case END_READ -> "END-READ";
      case END_WRITE -> "END-WRITE";
      case END_REWRITE -> "END-REWRITE";
      case END_START -> "END-START";
      case END_DELETE -> "END-DELETE";
      case END_STRING -> "END-STRING";
      case END_UNSTRING -> "END-UNSTRING";
      case END_SEARCH -> "END-SEARCH";
      case END_INVOKE -> "END-INVOKE";
      default -> type.name();
    };
  }

  private boolean isDeferredStatementOrTerminatorStart() {
    if (isSizeErrorStart() || isOverflowStart() || isExceptionStart() || isInvalidKeyStart()) {
      return true;
    }
    return isDeferredKeywordAtCurrentPos(true, true);
  }

  private boolean isStatementStart() {
    return switch (peek().type()) {
      case DISPLAY,
          MOVE,
          ADD,
          SUBTRACT,
          MULTIPLY,
          DIVIDE,
          COMPUTE,
          IF,
          STOP,
          GOBACK,
          CONTINUE,
          ACCEPT,
          SET,
          INITIALIZE,
          PERFORM,
          EVALUATE,
          EXIT,
          OPEN,
          CLOSE,
          READ,
          WRITE,
          REWRITE,
          UNSTRING,
          INSPECT,
          SEARCH,
          INVOKE ->
          true;
      default ->
          (isIdentAt(0, "GO") && atOffset(1, TokenType.TO))
              || (isIdentAt(0, "STRING") && isStringStatementStart())
              || (isIdentAt(0, "START") && isStartStatementStart())
              || (isIdentAt(0, "DELETE") && isDeleteStatementStart());
    };
  }

  private boolean isStringStatementStart() {
    // Look ahead on the same sentence for DELIMITED (bounded scan) so a variable named STRING
    // is never misclassified as a STRING statement. Stop at another STRING token or any
    // statement-starting verb / scope terminator so e.g. DISPLAY STRING followed by STRING ...
    // does not misclassify the operand STRING.
    for (int i = pos + 1; i < tokens.size() && i < pos + 64; i++) {
      Token t = tokens.get(i);
      TokenType tt = t.type();
      if (tt == TokenType.PERIOD || tt == TokenType.EOF) {
        return false;
      }
      if (tt == TokenType.IDENT) {
        if (t.lexeme().equalsIgnoreCase("DELIMITED")) {
          return true;
        }
        if (t.lexeme().equalsIgnoreCase("STRING")) {
          return false;
        }
        continue;
      }
      switch (tt) {
        case DISPLAY,
            MOVE,
            ADD,
            SUBTRACT,
            MULTIPLY,
            DIVIDE,
            COMPUTE,
            IF,
            ELSE,
            END_IF,
            EVALUATE,
            WHEN,
            END_EVALUATE,
            PERFORM,
            END_PERFORM,
            STOP,
            GOBACK,
            EXIT,
            ACCEPT,
            SET,
            INITIALIZE,
            CONTINUE,
            OPEN,
            CLOSE,
            READ,
            WRITE,
            REWRITE,
            UNSTRING,
            INSPECT,
            SEARCH,
            INVOKE,
            END_STRING,
            END_UNSTRING,
            END_SEARCH,
            END_INVOKE,
            END_DISPLAY,
            END_ADD,
            END_SUBTRACT,
            END_MULTIPLY,
            END_DIVIDE,
            END_COMPUTE,
            END_READ,
            END_WRITE,
            END_REWRITE,
            END_START,
            END_DELETE,
            IDENTIFICATION,
            ENVIRONMENT,
            DATA,
            PROCEDURE -> {
          return false;
        }
        default -> {}
      }
    }
    return false;
  }

  private boolean isDivisionStart() {
    return switch (peek().type()) {
      case IDENTIFICATION, ENVIRONMENT, DATA, PROCEDURE -> true;
      default -> false;
    };
  }

  private boolean isDataSectionStart() {
    if (at(TokenType.WORKING_STORAGE)) {
      return true;
    }
    if (at(TokenType.IDENT) && atOffset(1, TokenType.SECTION)) {
      return true;
    }
    return (at(TokenType.CONFIGURATION) || at(TokenType.INPUT_OUTPUT))
        && atOffset(1, TokenType.SECTION);
  }

  private boolean isAtProcedureEnd() {
    return at(TokenType.EOF) || isDivisionStart() || isEndProgramStart();
  }

  private void synchronizeToStatementOrPeriod() {
    while (!isAtProcedureEnd()
        && !at(TokenType.PERIOD)
        && !at(TokenType.ELSE)
        && !at(TokenType.WHEN)
        && matchingVerbForTerminator(peek().type()) == null
        && !isStatementStart()
        && !isDeferredStatementOrTerminatorStart()) {
      advance();
    }
  }

  private void synchronizeCondition() {
    while (!isAtProcedureEnd()
        && !at(TokenType.THEN)
        && !at(TokenType.ELSE)
        && !at(TokenType.WHEN)
        && matchingVerbForTerminator(peek().type()) == null
        && !at(TokenType.PERIOD)
        && !isStatementStart()
        && !isDeferredStatementOrTerminatorStart()) {
      advance();
    }
  }

  private void synchronizeToPeriod() {
    while (!isAtProcedureEnd() && !at(TokenType.PERIOD)) {
      advance();
    }
  }

  private boolean enterNesting(Token token) {
    if (nestingDepth >= MAX_NESTING_DEPTH) {
      diagnostics.error(token.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
      return false;
    }
    nestingDepth++;
    return true;
  }

  private void checkAreaA(Token token) {
    if (token.freeFormat()) {
      return;
    }
    int col = token.span().startColumn();
    if (col < SourcePreprocessor.AREA_A_START || col > SourcePreprocessor.AREA_A_END) {
      diagnostics.warning(
          token.span(), "'" + token.lexeme() + "' should start in Area A (columns 8-11)");
    }
  }

  private void checkAreaB(Token token) {
    if (token.freeFormat()) {
      return;
    }
    int col = token.span().startColumn();
    if (col < SourcePreprocessor.AREA_B_START) {
      diagnostics.warning(
          token.span(), "'" + token.lexeme() + "' should start in Area B (column 12 or later)");
    }
  }

  private boolean startsNewLine(int tokenIndex) {
    if (tokenIndex <= 0) {
      return true;
    }
    SourceSpan prev = tokens.get(tokenIndex - 1).span();
    SourceSpan curr = tokens.get(tokenIndex).span();
    if (!curr.sourceName().equals(prev.sourceName())
        || !Objects.equals(curr.includedFrom(), prev.includedFrom())) {
      return true;
    }
    return curr.startLine() > prev.endLine();
  }

  private Token consumeAreaB() {
    Token tok = peek();
    checkAreaB(tok);
    return advance();
  }

  private boolean matchAreaBClause(TokenType type) {
    if (at(type)) {
      checkAreaB(peek());
      advance();
      return true;
    }
    return false;
  }

  // -------------------------------------------------------------------------
  // Token navigation & span utilities
  // -------------------------------------------------------------------------

  private Token peek() {
    return tokens.get(pos);
  }

  private Token previous() {
    return tokens.get(Math.max(0, pos - 1));
  }

  private Token peekAt(int offset) {
    int idx = pos + offset;
    return idx < tokens.size() ? tokens.get(idx) : tokens.get(tokens.size() - 1);
  }

  private boolean at(TokenType type) {
    return peek().type() == type;
  }

  private boolean atOffset(int offset, TokenType type) {
    return peekAt(offset).type() == type;
  }

  private boolean isIdentAt(int offset, String upperName) {
    Token tok = peekAt(offset);
    return tok.type() == TokenType.IDENT && tok.lexeme().toUpperCase(Locale.ROOT).equals(upperName);
  }

  private boolean match(TokenType type) {
    if (at(type)) {
      advance();
      return true;
    }
    return false;
  }

  private Token advance() {
    Token current = tokens.get(pos);
    if (current.type() != TokenType.EOF && pos < tokens.size() - 1) {
      pos++;
    }
    return current;
  }

  private Token lastConsumed() {
    return tokens.get(Math.max(0, pos - 1));
  }

  private static SourceSpan span(Token start, Token end) {
    return span(start.span(), end.span());
  }

  private static SourceSpan span(SourceSpan start, SourceSpan end) {
    if (!start.sourceName().equals(end.sourceName())
        || !Objects.equals(start.includedFrom(), end.includedFrom())) {
      return start;
    }
    if (end.endLine() < start.startLine()
        || (end.endLine() == start.startLine() && end.endColumn() < start.startColumn())) {
      return start;
    }
    return new SourceSpan(
        start.sourceName(),
        start.startLine(),
        start.startColumn(),
        end.endLine(),
        end.endColumn(),
        start.includedFrom());
  }

  private static boolean isIntegerLexeme(String raw) {
    if (raw.isEmpty()) {
      return false;
    }
    for (int i = 0; i < raw.length(); i++) {
      char ch = raw.charAt(i);
      if (ch < '0' || ch > '9') {
        return false;
      }
    }
    return true;
  }

  private static String describeFound(Token tok) {
    if (tok.type() == TokenType.EOF) {
      return "end of file";
    }
    if (tok.type() == TokenType.STRING) {
      return "string literal";
    }
    return "'" + tok.lexeme() + "'";
  }
}
