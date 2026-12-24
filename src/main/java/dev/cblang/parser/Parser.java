package dev.cblang.parser;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.AlternateKeySpec;
import dev.cblang.ast.ComparisonOp;
import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.Expr;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.Literal;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OccursClause;
import dev.cblang.ast.OccursKey;
import dev.cblang.ast.Paragraph;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.ProcedureSection;
import dev.cblang.ast.Program;
import dev.cblang.ast.ProgramAttributes;
import dev.cblang.ast.RecordVaryingClause;
import dev.cblang.ast.RepositoryEntry;
import dev.cblang.ast.SignClause;
import dev.cblang.ast.SignPosition;
import dev.cblang.ast.SpecialNames;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.Usage;
import dev.cblang.ast.UsingParam;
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
  static final int MAX_NESTING_DEPTH = 128;

  private static final Set<String> UNSUPPORTED_DATA_CLAUSES =
      Set.of("SYNCHRONIZED", "SYNC", "EXTERNAL");

  private static final Set<String> ID_METADATA_PARAGRAPHS =
      Set.of("AUTHOR", "INSTALLATION", "DATE-WRITTEN", "DATE-COMPILED", "SECURITY", "REMARKS");

  static final Set<String> KNOWN_INTRINSIC_FUNCTIONS =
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

  record AbbrevContext(Expr subject, ComparisonOp op, boolean negated) {}

  final List<Token> tokens;
  final DiagnosticBag diagnostics;

  int pos;
  int nestingDepth;
  int lastExprHeight;
  int lastCondHeight;
  boolean inFunctionArgList;
  final ArrayDeque<TokenType> activeTerminators = new ArrayDeque<>();
  int openIfsWithoutElse;
  int openSizeErrorAwaitingNot;
  int activeSizeErrorDepth;
  int openAtEndAwaitingNot;
  int activeAtEndDepth;
  int openInvalidKeyAwaitingNot;
  int activeInvalidKeyDepth;
  int openOverflowAwaitingNot;
  int activeOverflowDepth;
  int openExceptionAwaitingNot;
  int activeExceptionDepth;
  final Set<String> declaredFileNames = new HashSet<>();
  AbbrevContext abbrevContext;
  boolean inFileSection;
  boolean inLinkageSection;
  String dataSectionLabel = "WORKING-STORAGE SECTION";
  boolean inStringOperandList;
  boolean unterminatedBlockAtProcedureEnd;

  private boolean seenProgramId;
  private String programId = "";
  private SourceSpan programIdSpan;
  private ProgramAttributes programAttributes = ProgramAttributes.DEFAULT;

  final ExpressionConditionParser exprParser = new ExpressionConditionParser(this);
  final ControlFlowFileIoParser controlFlowParser = new ControlFlowFileIoParser(this);
  final StatementParser stmtParser = new StatementParser(this);

  private Parser(List<Token> tokens, DiagnosticBag diagnostics) {
    this.tokens = tokens;
    this.diagnostics = diagnostics;
  }

  public static Program parse(List<Token> tokens, DiagnosticBag diagnostics) {
    Objects.requireNonNull(tokens, "tokens");
    Objects.requireNonNull(diagnostics, "diagnostics");
    List<Token> normalized = normalizeTokens(tokens);
    return new Parser(normalized, diagnostics).parseProgram(false, false, Set.of()).program();
  }

  public static CompilationUnit parseCompilationUnit(
      List<Token> tokens, DiagnosticBag diagnostics) {
    Objects.requireNonNull(tokens, "tokens");
    Objects.requireNonNull(diagnostics, "diagnostics");
    List<Token> normalized = normalizeTokens(tokens);
    return new Parser(normalized, diagnostics).parseCompilationUnitInternal();
  }

  private record ParsedProgramResult(Program program, boolean hadEndProgram) {}

  private CompilationUnit parseCompilationUnitInternal() {
    List<Program> programs = new ArrayList<>();
    if (tokens.get(0).type() == TokenType.EOF) {
      diagnostics.error(tokens.get(0).span(), "Expected IDENTIFICATION DIVISION");
      return new CompilationUnit(List.of(), tokens.get(0).span());
    }
    ParsedProgramResult prev = null;
    while (!at(TokenType.EOF)) {
      int before = pos;
      ParsedProgramResult cur = parseProgram(true, false, Set.of());
      if (prev != null && !prev.hadEndProgram()) {
        diagnostics.error(
            prev.program().programIdSpan(),
            "Missing required END PROGRAM for program '"
                + prev.program().programId()
                + "' before next program '"
                + cur.program().programId()
                + "'");
      }
      programs.add(cur.program());
      prev = cur;
      if (pos == before && !at(TokenType.EOF)) {
        advance();
      }
    }
    return new CompilationUnit(programs);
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

  private ParsedProgramResult parseProgram(
      boolean allowMultiAndNested, boolean isNested, Set<String> enclosingIds) {
    boolean prevSeenProgramId = this.seenProgramId;
    String prevProgramId = this.programId;
    SourceSpan prevProgramIdSpan = this.programIdSpan;
    ProgramAttributes prevProgramAttributes = this.programAttributes;
    Set<String> prevDeclaredFileNames = new HashSet<>(this.declaredFileNames);
    boolean prevInFileSection = this.inFileSection;
    boolean prevInLinkageSection = this.inLinkageSection;
    String prevDataSectionLabel = this.dataSectionLabel;
    this.seenProgramId = false;
    this.programId = "";
    this.programIdSpan = null;
    this.programAttributes = ProgramAttributes.DEFAULT;
    this.declaredFileNames.clear();
    this.inFileSection = false;
    this.inLinkageSection = false;
    this.dataSectionLabel = "WORKING-STORAGE SECTION";

    try {
      int startPos = pos;
      SpecialNames[] specialNamesHolder = {SpecialNames.EMPTY};
      List<RepositoryEntry> repositoryEntries = new ArrayList<>();
      List<FileControlEntry> fileControls = new ArrayList<>();
      List<FileDescription> fileDescriptions = new ArrayList<>();
      List<DataItem> workingStorage = new ArrayList<>();
      List<DataItem> localStorage = new ArrayList<>();
      List<DataItem> linkageSection = new ArrayList<>();
      List<UsingParam> usingParams = new ArrayList<>();
      IdentifierRef[] returningItemHolder = {null};
      List<Statement> statements = new ArrayList<>();
      List<Paragraph> paragraphs = new ArrayList<>();
      List<ProcedureSection> sections = new ArrayList<>();
      List<Program> nestedPrograms = new ArrayList<>();

      boolean seenIdentification = false;
      boolean seenEnvironment = false;
      boolean seenData = false;
      boolean seenProcedure = false;
      boolean seenEndProgram = false;
      boolean reportedMissingIdentification = false;
      int maxDivisionOrder = 0;
      String firstEndProgramId = null;
      SourceSpan firstEndProgramSpan = null;

      while (!at(TokenType.EOF)) {
        if (isEndProgramStart()) {
          int endProgStartPos = pos;
          Token endTok = peek();
          checkAreaA(endTok);
          advance(); // END
          advance(); // PROGRAM
          if (seenEndProgram) {
            diagnostics.error(endTok.span(), "Duplicate END PROGRAM header");
          } else if (!seenIdentification || !seenProcedure) {
            diagnostics.error(
                endTok.span(),
                "END PROGRAM must appear after IDENTIFICATION and PROCEDURE divisions");
          }
          String endId = null;
          SourceSpan endIdSpan = peek().span();
          if (at(TokenType.IDENT) && !isDivisionOrEndProgramStart()) {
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
            // Skip a single unexpected keyword token so a trailing '.' matches cleanly.
            if (!at(TokenType.PERIOD) && !at(TokenType.EOF) && !isDivisionOrEndProgramStart()) {
              advance();
            }
          }
          // If this nested program forgot its END PROGRAM and we hit an enclosing program's END
          // PROGRAM, rewind so the enclosing program consumes it.
          if (isNested
              && endId != null
              && (!seenProgramId || !endId.equalsIgnoreCase(programId))
              && enclosingIds.contains(endId.toUpperCase(Locale.ROOT))) {
            pos = endProgStartPos;
            break;
          }
          seenEndProgram = true;
          if (endId != null) {
            if (seenProgramId && !programId.isEmpty() && !endId.equalsIgnoreCase(programId)) {
              diagnostics.error(
                  endIdSpan,
                  "END PROGRAM name '" + endId + "' does not match PROGRAM-ID '" + programId + "'");
            } else if (!seenProgramId && firstEndProgramId == null) {
              firstEndProgramId = endId;
              firstEndProgramSpan = endIdSpan;
            }
          }
          if (!match(TokenType.PERIOD)) {
            diagnostics.error(peek().span(), "Expected '.' after END PROGRAM");
          }
          if (allowMultiAndNested && seenIdentification && seenProcedure) {
            break;
          }
          continue;
        }
        if (at(TokenType.IDENTIFICATION) || isIdDivisionStart()) {
          if (allowMultiAndNested && seenIdentification && seenProcedure) {
            if (!enterNesting(peek())) {
              while (!at(TokenType.EOF)) {
                advance();
              }
              break;
            }
            Set<String> childEnclosing = new HashSet<>(enclosingIds);
            if (!programId.isEmpty()) {
              childEnclosing.add(programId.toUpperCase(Locale.ROOT));
            }
            try {
              ParsedProgramResult child = parseProgram(true, true, childEnclosing);
              nestedPrograms.add(child.program());
            } finally {
              nestingDepth--;
            }
            continue;
          }
          if (seenEndProgram) {
            diagnostics.error(
                peek().span(), "IDENTIFICATION DIVISION cannot appear after END PROGRAM");
          }
          if (seenIdentification) {
            diagnostics.error(peek().span(), "Duplicate IDENTIFICATION DIVISION");
          } else if (maxDivisionOrder > 1) {
            diagnostics.error(
                peek().span(),
                "IDENTIFICATION DIVISION is out of order (must be the first division)");
          }
          seenIdentification = true;
          maxDivisionOrder = Math.max(maxDivisionOrder, 1);
          parseDivisionHeader(at(TokenType.IDENTIFICATION) ? "IDENTIFICATION" : "ID");
          parseIdentificationDivisionBody(isNested);
          continue;
        }
        switch (peek().type()) {
          case ENVIRONMENT -> {
            if (seenEndProgram) {
              diagnostics.error(
                  peek().span(), "ENVIRONMENT DIVISION cannot appear after END PROGRAM");
            }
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
                duplicate ? new SpecialNames[] {SpecialNames.EMPTY} : specialNamesHolder,
                duplicate ? new ArrayList<>() : repositoryEntries,
                duplicate ? new ArrayList<>() : fileControls);
          }
          case DATA -> {
            if (seenEndProgram) {
              diagnostics.error(peek().span(), "DATA DIVISION cannot appear after END PROGRAM");
            }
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
                duplicate ? new ArrayList<>() : workingStorage,
                duplicate ? new ArrayList<>() : localStorage,
                duplicate ? new ArrayList<>() : linkageSection);
          }
          case PROCEDURE -> {
            if (seenEndProgram) {
              diagnostics.error(
                  peek().span(), "PROCEDURE DIVISION cannot appear after END PROGRAM");
            }
            boolean duplicate = seenProcedure;
            if (duplicate) {
              diagnostics.error(peek().span(), "Duplicate PROCEDURE DIVISION");
            }
            seenProcedure = true;
            maxDivisionOrder = 4;
            parseProcedureDivisionHeader(
                duplicate ? new ArrayList<>() : usingParams,
                duplicate ? new IdentifierRef[] {null} : returningItemHolder);
            parseProcedureDivisionBody(
                duplicate ? new ArrayList<>() : statements,
                duplicate ? new ArrayList<>() : paragraphs,
                duplicate ? new ArrayList<>() : sections);
          }
          case PROGRAM_ID -> {
            if (seenEndProgram) {
              diagnostics.error(peek().span(), "PROGRAM-ID cannot appear after END PROGRAM");
            }
            if (!seenIdentification && !reportedMissingIdentification) {
              diagnostics.error(
                  peek().span(), "PROGRAM-ID must appear inside IDENTIFICATION DIVISION");
              reportedMissingIdentification = true;
            }
            parseProgramIdClause(isNested);
          }
          default -> {
            diagnostics.error(
                peek().span(),
                "Unexpected " + describeFound(peek()) + "; expected a division header");
            do {
              advance();
            } while (!at(TokenType.EOF)
                && !isDivisionStart()
                && !at(TokenType.PROGRAM_ID)
                && !isEndProgramStart());
          }
        }
      }

      if (seenProgramId
          && !programId.isEmpty()
          && firstEndProgramId != null
          && !firstEndProgramId.equalsIgnoreCase(programId)) {
        diagnostics.error(
            firstEndProgramSpan,
            "END PROGRAM name '"
                + firstEndProgramId
                + "' does not match PROGRAM-ID '"
                + programId
                + "'");
      }

      if (tokens.get(startPos).type() == TokenType.EOF) {
        diagnostics.error(tokens.get(startPos).span(), "Expected IDENTIFICATION DIVISION");
      } else {
        if (!seenIdentification && !reportedMissingIdentification) {
          diagnostics.error(
              tokens.get(startPos).span(), "Missing required IDENTIFICATION DIVISION");
        }
        if (!seenProcedure) {
          diagnostics.error(peek().span(), "Missing required PROCEDURE DIVISION");
        }
      }

      SourceSpan resolvedProgramIdSpan =
          programIdSpan != null ? programIdSpan : tokens.get(startPos).span();
      if (isNested && !seenEndProgram) {
        diagnostics.error(
            resolvedProgramIdSpan,
            "Missing required END PROGRAM for nested program '" + programId + "'");
      } else if (!isNested && !nestedPrograms.isEmpty() && !seenEndProgram) {
        diagnostics.error(
            resolvedProgramIdSpan,
            "Missing required END PROGRAM for program '"
                + programId
                + "' containing nested programs");
      }

      SourceSpan programSpan = computeProgramSpan(startPos, Math.max(startPos, pos - 1));
      Program parsed =
          new Program(
              programId,
              resolvedProgramIdSpan,
              programAttributes,
              specialNamesHolder[0],
              repositoryEntries,
              fileControls,
              fileDescriptions,
              workingStorage,
              localStorage,
              linkageSection,
              usingParams,
              returningItemHolder[0],
              statements,
              paragraphs,
              sections,
              nestedPrograms,
              programSpan);
      return new ParsedProgramResult(parsed, seenEndProgram);
    } finally {
      this.seenProgramId = prevSeenProgramId;
      this.programId = prevProgramId;
      this.programIdSpan = prevProgramIdSpan;
      this.programAttributes = prevProgramAttributes;
      this.declaredFileNames.clear();
      this.declaredFileNames.addAll(prevDeclaredFileNames);
      this.inFileSection = prevInFileSection;
      this.inLinkageSection = prevInLinkageSection;
      this.dataSectionLabel = prevDataSectionLabel;
    }
  }

  private SourceSpan computeProgramSpan(int startPos, int endPos) {
    Token first = tokens.get(startPos);
    if (first.type() == TokenType.EOF) {
      return first.span();
    }
    SourceSpan firstSpan = first.span();
    Token lastMatching = first;
    for (int i = Math.min(endPos, tokens.size() - 1); i >= startPos; i--) {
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

  private void parseProcedureDivisionHeader(
      List<UsingParam> usingParams, IdentifierRef[] returningItemHolder) {
    Token divKw = peek();
    checkAreaA(divKw);
    advance();
    if (at(TokenType.DIVISION)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(), "Expected 'DIVISION' after 'PROCEDURE', found " + describeFound(peek()));
    }

    if (isIdentAt(0, "USING")) {
      advance();
      UsingParam.ParamMode mode = UsingParam.ParamMode.REFERENCE;
      while (!at(TokenType.EOF)
          && !at(TokenType.PERIOD)
          && !isIdentAt(0, "RETURNING")
          && !isDivisionOrEndProgramStart()) {
        Token paramStart = peek();
        if (match(TokenType.BY)) {
          if (match(TokenType.VALUE)) {
            mode = UsingParam.ParamMode.VALUE;
          } else if (isIdentAt(0, "REFERENCE")) {
            advance();
            mode = UsingParam.ParamMode.REFERENCE;
          } else {
            diagnostics.error(
                peek().span(),
                "Expected REFERENCE or VALUE after BY in PROCEDURE DIVISION USING, found "
                    + describeFound(peek()));
            break;
          }
        } else if (match(TokenType.VALUE)) {
          mode = UsingParam.ParamMode.VALUE;
        } else if (isIdentAt(0, "REFERENCE") && atOffset(1, TokenType.IDENT)) {
          advance();
          mode = UsingParam.ParamMode.REFERENCE;
        }
        if (!at(TokenType.IDENT)) {
          diagnostics.error(
              peek().span(),
              "Expected LINKAGE parameter name in PROCEDURE DIVISION USING, found "
                  + describeFound(peek()));
          break;
        }
        IdentifierRef ref = exprParser.parseIdentifierRef();
        if (ref == null) {
          break;
        }
        usingParams.add(new UsingParam(ref, mode, span(paramStart.span(), ref.span())));
      }
      if (usingParams.isEmpty()) {
        diagnostics.error(
            peek().span(), "Expected at least one parameter name after PROCEDURE DIVISION USING");
      }
    }

    if (isIdentAt(0, "RETURNING")) {
      advance();
      if (!at(TokenType.IDENT)) {
        diagnostics.error(
            peek().span(),
            "Expected LINKAGE item name after PROCEDURE DIVISION RETURNING, found "
                + describeFound(peek()));
      } else {
        returningItemHolder[0] = exprParser.parseIdentifierRef();
      }
    }

    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(),
          "Expected '.' after PROCEDURE DIVISION header, found " + describeFound(peek()));
    }
  }

  private boolean isIdMetadataParagraphStart() {
    return at(TokenType.IDENT)
        && ID_METADATA_PARAGRAPHS.contains(peek().lexeme().toUpperCase(Locale.ROOT));
  }

  private void parseIdentificationDivisionBody(boolean isNested) {
    while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart()) {
      if (at(TokenType.PROGRAM_ID)) {
        parseProgramIdClause(isNested);
      } else if (isIdMetadataParagraphStart()) {
        Token paraTok = peek();
        checkAreaA(paraTok);
        advance(); // paragraph name
        if (!match(TokenType.PERIOD)) {
          diagnostics.error(peek().span(), "Expected '.' after '" + paraTok.lexeme() + "'");
        }
      } else {
        diagnostics.error(
            peek().span(), "Unexpected " + describeFound(peek()) + " in IDENTIFICATION DIVISION");
        advance();
        while (!at(TokenType.EOF)
            && !isDivisionOrEndProgramStart()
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

  private void parseProgramIdClause(boolean isNested) {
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
    if ((at(TokenType.IDENT) && !isDivisionOrEndProgramStart()) || at(TokenType.STRING)) {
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
      // Avoid swallowing the next division header or END PROGRAM when the program name was omitted.
      if (!at(TokenType.PERIOD)
          && !at(TokenType.EOF)
          && !isDivisionOrEndProgramStart()
          && !at(TokenType.PROGRAM_ID)) {
        advance();
      }
    }

    boolean isInitial = false;
    boolean isRecursive = false;
    boolean isCommon = false;
    if (parsedName
        && (at(TokenType.IS)
            || isIdentAt(0, "INITIAL")
            || isIdentAt(0, "RECURSIVE")
            || isIdentAt(0, "COMMON"))) {
      match(TokenType.IS);
      while (!at(TokenType.EOF) && !at(TokenType.PERIOD) && !isDivisionOrEndProgramStart()) {
        if (isIdentAt(0, "INITIAL")) {
          Token t = advance();
          if (isInitial) {
            diagnostics.error(t.span(), "Duplicate INITIAL attribute in PROGRAM-ID");
          }
          isInitial = true;
        } else if (isIdentAt(0, "RECURSIVE")) {
          Token t = advance();
          if (isRecursive) {
            diagnostics.error(t.span(), "Duplicate RECURSIVE attribute in PROGRAM-ID");
          }
          isRecursive = true;
        } else if (isIdentAt(0, "COMMON")) {
          Token t = advance();
          if (!isNested) {
            diagnostics.error(
                t.span(),
                "COMMON attribute is only allowed on nested programs, not top-level programs");
          } else if (isCommon) {
            diagnostics.error(t.span(), "Duplicate COMMON attribute in PROGRAM-ID");
          }
          isCommon = true;
        } else if (isIdentAt(0, "PROGRAM")) {
          advance();
          break;
        } else {
          break;
        }
      }
      if (isInitial && isRecursive) {
        diagnostics.error(
            progIdTok.span(),
            "INITIAL and RECURSIVE cannot both be specified on the same PROGRAM-ID");
      }
      if (!duplicate) {
        programAttributes = new ProgramAttributes(isInitial, isRecursive, isCommon);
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
      SpecialNames[] specialNamesHolder,
      List<RepositoryEntry> repositoryEntries,
      List<FileControlEntry> fileControls) {
    boolean seenConfig = false;
    boolean seenInputOutput = false;

    while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart()) {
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
        parseConfigurationSectionBody(
            duplicateConfig ? new SpecialNames[] {SpecialNames.EMPTY} : specialNamesHolder,
            duplicateConfig ? new ArrayList<>() : repositoryEntries);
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
        do {
          advance();
        } while (!at(TokenType.EOF)
            && !isDivisionOrEndProgramStart()
            && !at(TokenType.CONFIGURATION)
            && !at(TokenType.INPUT_OUTPUT));
      }
    }
  }

  private boolean isConfigParagraphStart() {
    return isIdentAt(0, "SOURCE-COMPUTER")
        || isIdentAt(0, "OBJECT-COMPUTER")
        || isIdentAt(0, "SPECIAL-NAMES")
        || isIdentAt(0, "REPOSITORY");
  }

  private void parseConfigurationSectionBody(
      SpecialNames[] specialNamesHolder, List<RepositoryEntry> repositoryEntries) {
    boolean seenSourceComputer = false;
    boolean seenObjectComputer = false;
    boolean seenSpecialNames = false;
    boolean seenRepository = false;
    String collatingSequence = null;
    SourceSpan collatingSequenceSpan = null;
    List<Alphabet> alphabets = new ArrayList<>();
    SourceSpan specialNamesSpan = null;

    while (!at(TokenType.EOF)
        && !isDivisionOrEndProgramStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      if (isIdentAt(0, "SOURCE-COMPUTER")) {
        if (seenSourceComputer) {
          diagnostics.error(peek().span(), "Duplicate SOURCE-COMPUTER paragraph");
        }
        seenSourceComputer = true;
        parseSourceComputerParagraph();
      } else if (isIdentAt(0, "OBJECT-COMPUTER")) {
        boolean duplicate = seenObjectComputer;
        if (duplicate) {
          diagnostics.error(peek().span(), "Duplicate OBJECT-COMPUTER paragraph");
        }
        seenObjectComputer = true;
        ObjectComputerResult result = parseObjectComputerParagraph();
        if (!duplicate && result.collatingSequence() != null) {
          collatingSequence = result.collatingSequence();
          collatingSequenceSpan = result.collatingSequenceSpan();
        }
      } else if (isIdentAt(0, "SPECIAL-NAMES")) {
        boolean duplicate = seenSpecialNames;
        if (duplicate) {
          diagnostics.error(peek().span(), "Duplicate SPECIAL-NAMES paragraph");
        }
        seenSpecialNames = true;
        SourceSpan startSpan = peek().span();
        List<Alphabet> parsed = parseSpecialNamesParagraph();
        if (!duplicate) {
          specialNamesSpan = startSpan;
          alphabets.addAll(parsed);
        }
      } else if (isIdentAt(0, "REPOSITORY")) {
        boolean duplicate = seenRepository;
        if (duplicate) {
          diagnostics.error(peek().span(), "Duplicate REPOSITORY paragraph");
        }
        seenRepository = true;
        parseRepositoryParagraph(duplicate ? new ArrayList<>() : repositoryEntries);
      } else {
        break;
      }
    }

    if (collatingSequence != null || !alphabets.isEmpty()) {
      SourceSpan span =
          specialNamesSpan != null
              ? specialNamesSpan
              : (collatingSequenceSpan != null ? collatingSequenceSpan : peek().span());
      specialNamesHolder[0] =
          new SpecialNames(collatingSequence, collatingSequenceSpan, alphabets, span);
    }
  }

  private record ObjectComputerResult(String collatingSequence, SourceSpan collatingSequenceSpan) {}

  private void parseSourceComputerParagraph() {
    Token tok = peek();
    checkAreaA(tok);
    advance(); // SOURCE-COMPUTER
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(), "Expected '.' after 'SOURCE-COMPUTER', found " + describeFound(peek()));
    }
    // Optional computer-name [WITH DEBUGGING MODE]. (metadata ignored)
    boolean sawToken = false;
    while (!at(TokenType.EOF)
        && !isDivisionOrEndProgramStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !isConfigParagraphStart()
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      sawToken = true;
      if (at(TokenType.PERIOD)) {
        advance();
        return;
      }
      advance();
    }
    if (sawToken) {
      diagnostics.error(peek().span(), "Expected '.' terminating SOURCE-COMPUTER paragraph");
    }
  }

  private ObjectComputerResult parseObjectComputerParagraph() {
    Token tok = peek();
    checkAreaA(tok);
    advance(); // OBJECT-COMPUTER
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(), "Expected '.' after 'OBJECT-COMPUTER', found " + describeFound(peek()));
    }
    String collatingSequence = null;
    SourceSpan collatingSequenceSpan = null;
    boolean sawToken = false;
    boolean terminated = false;
    while (!at(TokenType.EOF)
        && !isDivisionOrEndProgramStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !isConfigParagraphStart()
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      sawToken = true;
      if (at(TokenType.PERIOD)) {
        advance();
        terminated = true;
        break;
      }
      if (isIdentAt(0, "COLLATING") && isIdentAt(1, "SEQUENCE")) {
        advance(); // COLLATING
        advance(); // SEQUENCE
        if (at(TokenType.IS)) {
          advance();
        }
        if (!at(TokenType.IDENT)
            || isConfigParagraphStart()
            || isDivisionOrEndProgramStart()
            || isDataSectionStart()) {
          diagnostics.error(
              peek().span(),
              "Expected alphabet name after 'COLLATING SEQUENCE', found " + describeFound(peek()));
        } else {
          Token nameTok = advance();
          if (collatingSequence != null) {
            diagnostics.error(
                nameTok.span(), "Duplicate PROGRAM COLLATING SEQUENCE clause in OBJECT-COMPUTER");
          } else {
            collatingSequence = nameTok.lexeme();
            collatingSequenceSpan = nameTok.span();
          }
        }
      } else {
        // Skip optional computer-name, PROGRAM keyword, MEMORY, SEGMENT-LIMIT metadata.
        advance();
      }
    }
    if (sawToken && !terminated) {
      diagnostics.error(peek().span(), "Expected '.' terminating OBJECT-COMPUTER paragraph");
    }
    return new ObjectComputerResult(collatingSequence, collatingSequenceSpan);
  }

  private List<Alphabet> parseSpecialNamesParagraph() {
    Token snTok = peek();
    checkAreaA(snTok);
    advance(); // SPECIAL-NAMES
    if (at(TokenType.PERIOD)) {
      advance();
    } else {
      diagnostics.error(
          peek().span(), "Expected '.' after 'SPECIAL-NAMES', found " + describeFound(peek()));
    }
    List<Alphabet> alphabets = new ArrayList<>();
    boolean sawClause = false;
    boolean terminated = false;
    while (!at(TokenType.EOF)
        && !isDivisionOrEndProgramStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !isConfigParagraphStart()
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      if (at(TokenType.PERIOD)) {
        advance();
        terminated = true;
        break;
      }
      if (isIdentAt(0, "ALPHABET")) {
        sawClause = true;
        Alphabet alpha = parseAlphabetClause();
        if (alpha != null) {
          alphabets.add(alpha);
        }
      } else {
        sawClause = true;
        diagnostics.error(
            peek().span(),
            "Unsupported or unexpected clause "
                + describeFound(peek())
                + " in SPECIAL-NAMES (only ALPHABET is supported)");
        while (!at(TokenType.EOF)
            && !at(TokenType.PERIOD)
            && !isIdentAt(0, "ALPHABET")
            && !isConfigParagraphStart()
            && !isDivisionOrEndProgramStart()
            && !at(TokenType.CONFIGURATION)
            && !at(TokenType.INPUT_OUTPUT)
            && !at(TokenType.WORKING_STORAGE)
            && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
          advance();
        }
      }
    }
    if (sawClause && !terminated) {
      diagnostics.error(peek().span(), "Expected '.' terminating SPECIAL-NAMES paragraph");
    }
    return alphabets;
  }

  private Alphabet parseAlphabetClause() {
    Token kwTok = consumeAreaB(); // ALPHABET
    if (!at(TokenType.IDENT)
        || isConfigParagraphStart()
        || isDivisionOrEndProgramStart()
        || isDataSectionStart()) {
      diagnostics.error(
          peek().span(),
          "Expected alphabet name after 'ALPHABET' in SPECIAL-NAMES, found "
              + describeFound(peek()));
      return null;
    }
    Token nameTok = advance();
    if (at(TokenType.IS)) {
      advance();
    }
    if (isIdentAt(0, "STANDARD-1")) {
      Token endTok = advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.STANDARD_1,
          List.of(),
          SourceSpan.of(kwTok.span().start(), endTok.span().end()));
    }
    if (isIdentAt(0, "STANDARD-2")) {
      Token endTok = advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.STANDARD_2,
          List.of(),
          SourceSpan.of(kwTok.span().start(), endTok.span().end()));
    }
    if (isIdentAt(0, "NATIVE")) {
      Token endTok = advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.NATIVE,
          List.of(),
          SourceSpan.of(kwTok.span().start(), endTok.span().end()));
    }
    if (isIdentAt(0, "EBCDIC")) {
      Token endTok = advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.EBCDIC,
          List.of(),
          SourceSpan.of(kwTok.span().start(), endTok.span().end()));
    }

    List<AlphabetEntry> entries = new ArrayList<>();
    SourceSpan lastSpan = nameTok.span();
    while (!at(TokenType.EOF)
        && !at(TokenType.PERIOD)
        && !isIdentAt(0, "ALPHABET")
        && !isConfigParagraphStart()
        && !isDivisionOrEndProgramStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      AlphabetEntry.LiteralItem first = parseAlphabetLiteral();
      if (first == null) {
        diagnostics.error(
            peek().span(),
            "Expected literal or ordinal in ALPHABET '"
                + nameTok.lexeme()
                + "', found "
                + describeFound(peek()));
        advance();
        continue;
      }
      lastSpan = first.span();
      if (at(TokenType.THROUGH) || at(TokenType.THRU)) {
        advance();
        AlphabetEntry.LiteralItem end = parseAlphabetLiteral();
        if (end == null) {
          diagnostics.error(
              peek().span(),
              "Expected literal or ordinal after 'THRU' in ALPHABET '"
                  + nameTok.lexeme()
                  + "', found "
                  + describeFound(peek()));
          continue;
        }
        lastSpan = end.span();
        if (at(TokenType.ALSO)) {
          diagnostics.error(
              peek().span(),
              "ALSO cannot be combined with THRU in ALPHABET '" + nameTok.lexeme() + "'");
        }
        entries.add(
            new AlphabetEntry.RangeItem(
                first, end, SourceSpan.of(first.span().start(), end.span().end())));
      } else if (at(TokenType.ALSO)) {
        List<AlphabetEntry.LiteralItem> items = new ArrayList<>();
        items.add(first);
        while (at(TokenType.ALSO)) {
          advance();
          AlphabetEntry.LiteralItem next = parseAlphabetLiteral();
          if (next == null) {
            diagnostics.error(
                peek().span(),
                "Expected literal or ordinal after 'ALSO' in ALPHABET '"
                    + nameTok.lexeme()
                    + "', found "
                    + describeFound(peek()));
            break;
          }
          items.add(next);
          lastSpan = next.span();
        }
        if (items.size() >= 2) {
          entries.add(
              new AlphabetEntry.AlsoItem(
                  items, SourceSpan.of(first.span().start(), lastSpan.end())));
        } else {
          entries.add(first);
        }
      } else {
        entries.add(first);
      }
    }
    if (entries.isEmpty()) {
      diagnostics.error(
          nameTok.span(),
          "Expected STANDARD-1, STANDARD-2, NATIVE, EBCDIC, or literal sequence in ALPHABET '"
              + nameTok.lexeme()
              + "'");
      return null;
    }
    return new Alphabet(
        nameTok.lexeme(),
        nameTok.span(),
        Alphabet.Kind.CUSTOM,
        entries,
        SourceSpan.of(kwTok.span().start(), lastSpan.end()));
  }

  private AlphabetEntry.LiteralItem parseAlphabetLiteral() {
    if (at(TokenType.STRING)) {
      Token tok = advance();
      return new AlphabetEntry.LiteralItem(tok.lexeme(), false, tok.span());
    }
    if (at(TokenType.NUMBER)) {
      Token tok = advance();
      return new AlphabetEntry.LiteralItem(tok.lexeme(), true, tok.span());
    }
    if (at(TokenType.SPACE) || at(TokenType.SPACES)) {
      Token tok = advance();
      return new AlphabetEntry.LiteralItem(" ", false, tok.span());
    }
    if (at(TokenType.ZERO) || at(TokenType.ZEROS) || at(TokenType.ZEROES)) {
      Token tok = advance();
      return new AlphabetEntry.LiteralItem("0", false, tok.span());
    }
    if (at(TokenType.QUOTE) || at(TokenType.QUOTES)) {
      Token tok = advance();
      return new AlphabetEntry.LiteralItem("\"", false, tok.span());
    }
    return null;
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
        && !isDivisionOrEndProgramStart()
        && !isConfigParagraphStart()
        && !at(TokenType.CONFIGURATION)
        && !at(TokenType.INPUT_OUTPUT)
        && !at(TokenType.WORKING_STORAGE)
        && !(at(TokenType.IDENT) && atOffset(1, TokenType.SECTION))) {
      if (isIdentAt(0, "CLASS")) {
        hadPeriod = false;
        Token classTok = consumeAreaB();
        if (!at(TokenType.IDENT)
            || isDivisionOrEndProgramStart()
            || isDataSectionStart()
            || isConfigParagraphStart()) {
          diagnostics.error(
              peek().span(),
              "Expected class alias identifier after 'CLASS' in REPOSITORY, found "
                  + describeFound(peek()));
          while (!at(TokenType.EOF)
              && !at(TokenType.PERIOD)
              && !isDivisionOrEndProgramStart()
              && !isConfigParagraphStart()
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
        do {
          advance();
        } while (!at(TokenType.EOF)
            && !at(TokenType.PERIOD)
            && !isDivisionOrEndProgramStart()
            && !isConfigParagraphStart()
            && !at(TokenType.CONFIGURATION)
            && !at(TokenType.INPUT_OUTPUT)
            && !isIdentAt(0, "CLASS"));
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
        && !isDivisionOrEndProgramStart()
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
    if (!at(TokenType.IDENT) || isDivisionOrEndProgramStart() || isDataSectionStart()) {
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
        && !isDivisionOrEndProgramStart()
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
        } else if (at(TokenType.IDENT) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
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
        if (at(TokenType.IDENT)
            && !isDivisionStart()
            && !isDataSectionStart()
            && !isEndProgramStart()) {
          relativeKey = exprParser.parseIdentifierRef();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected data item name after 'RELATIVE KEY', found " + describeFound(peek()));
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
        if (at(TokenType.IDENT)
            && !isDivisionStart()
            && !isDataSectionStart()
            && !isEndProgramStart()) {
          recordKey = exprParser.parseIdentifierRef();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected data item name after 'RECORD KEY', found " + describeFound(peek()));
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
        if (!at(TokenType.IDENT)
            || isDivisionStart()
            || isDataSectionStart()
            || isEndProgramStart()) {
          diagnostics.error(
              peek().span(),
              "Expected data item name after 'ALTERNATE RECORD KEY', found "
                  + describeFound(peek()));
          valid = false;
          continue;
        }
        IdentifierRef ref = exprParser.parseIdentifierRef();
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
        if (at(TokenType.IDENT)
            && !isDivisionStart()
            && !isDataSectionStart()
            && !isEndProgramStart()) {
          fileStatus = exprParser.parseIdentifierRef();
        } else {
          diagnostics.error(
              peek().span(),
              "Expected data item name after 'FILE STATUS', found " + describeFound(peek()));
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
        && !isDivisionOrEndProgramStart()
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
      List<FileDescription> fileDescriptions,
      List<DataItem> workingStorage,
      List<DataItem> localStorage,
      List<DataItem> linkageSection) {
    boolean seenFileSection = false;
    boolean seenWorkingStorage = false;
    boolean seenLocalStorage = false;
    boolean seenLinkageSection = false;

    while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart()) {
      if (at(TokenType.WORKING_STORAGE)) {
        Token wsTok = peek();
        checkAreaA(wsTok);
        advance();
        boolean duplicate = seenWorkingStorage;
        if (duplicate) {
          diagnostics.error(wsTok.span(), "Duplicate WORKING-STORAGE SECTION");
        } else if (seenLocalStorage || seenLinkageSection) {
          diagnostics.error(
              wsTok.span(),
              "WORKING-STORAGE SECTION must precede LOCAL-STORAGE and LINKAGE SECTION");
        }
        seenWorkingStorage = true;
        parseSectionHeaderTail("WORKING-STORAGE");
        String prevLabel = dataSectionLabel;
        dataSectionLabel = "WORKING-STORAGE SECTION";
        try {
          while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
            int before = pos;
            DataItem item = parseDataItem();
            if (item != null && !duplicate) {
              workingStorage.add(item);
            }
            if (pos == before && !at(TokenType.EOF)) {
              advance();
            }
          }
        } finally {
          dataSectionLabel = prevLabel;
        }
      } else if (isIdentAt(0, "LOCAL-STORAGE") && atOffset(1, TokenType.SECTION)) {
        Token lsTok = peek();
        checkAreaA(lsTok);
        advance();
        boolean duplicate = seenLocalStorage;
        if (duplicate) {
          diagnostics.error(lsTok.span(), "Duplicate LOCAL-STORAGE SECTION");
        } else if (seenLinkageSection) {
          diagnostics.error(lsTok.span(), "LOCAL-STORAGE SECTION must precede LINKAGE SECTION");
        }
        seenLocalStorage = true;
        parseSectionHeaderTail("LOCAL-STORAGE");
        String prevLabel = dataSectionLabel;
        dataSectionLabel = "LOCAL-STORAGE SECTION";
        try {
          while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
            int before = pos;
            DataItem item = parseDataItem();
            if (item != null && !duplicate) {
              localStorage.add(item);
            }
            if (pos == before && !at(TokenType.EOF)) {
              advance();
            }
          }
        } finally {
          dataSectionLabel = prevLabel;
        }
      } else if (isIdentAt(0, "LINKAGE") && atOffset(1, TokenType.SECTION)) {
        Token lkTok = peek();
        checkAreaA(lkTok);
        advance();
        boolean duplicate = seenLinkageSection;
        if (duplicate) {
          diagnostics.error(lkTok.span(), "Duplicate LINKAGE SECTION");
        }
        seenLinkageSection = true;
        parseSectionHeaderTail("LINKAGE");
        String prevLabel = dataSectionLabel;
        boolean prevInLinkage = inLinkageSection;
        dataSectionLabel = "LINKAGE SECTION";
        inLinkageSection = true;
        try {
          while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
            int before = pos;
            DataItem item = parseDataItem();
            if (item != null && !duplicate) {
              linkageSection.add(item);
            }
            if (pos == before && !at(TokenType.EOF)) {
              advance();
            }
          }
        } finally {
          dataSectionLabel = prevLabel;
          inLinkageSection = prevInLinkage;
        }
      } else if (isIdentAt(0, "FILE") && atOffset(1, TokenType.SECTION)) {
        Token fileTok = peek();
        checkAreaA(fileTok);
        advance();
        boolean duplicate = seenFileSection;
        if (duplicate) {
          diagnostics.error(fileTok.span(), "Duplicate FILE SECTION");
        } else if (seenWorkingStorage || seenLocalStorage || seenLinkageSection) {
          diagnostics.error(fileTok.span(), "FILE SECTION must precede WORKING-STORAGE SECTION");
        }
        seenFileSection = true;
        parseSectionHeaderTail("FILE");
        while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
          int before = pos;
          if (isIdentAt(0, "FD")) {
            FileDescription fd = parseFileDescription();
            if (fd != null && !duplicate) {
              fileDescriptions.add(fd);
            }
          } else {
            diagnostics.error(
                peek().span(), "Expected 'FD' in FILE SECTION, found " + describeFound(peek()));
            do {
              advance();
            } while (!at(TokenType.EOF)
                && !isDivisionOrEndProgramStart()
                && !isDataSectionStart()
                && !isIdentAt(0, "FD"));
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
            "Unsupported section '" + secTok.lexeme().toUpperCase(Locale.ROOT) + " SECTION'");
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
              "Data items in DATA DIVISION must appear inside FILE, WORKING-STORAGE,"
                  + " LOCAL-STORAGE, or LINKAGE SECTION");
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

    if (!at(TokenType.IDENT) || isDivisionOrEndProgramStart() || isDataSectionStart()) {
      diagnostics.error(
          peek().span(), "Expected file name after 'FD', found " + describeFound(peek()));
      while (!at(TokenType.EOF)
          && !isDivisionOrEndProgramStart()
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
    declaredFileNames.add(fileNameTok.lexeme().toUpperCase(Locale.ROOT));
    RecordVaryingClause recordVarying = null;
    boolean global = false;
    boolean seenGlobal = false;

    // Parse optional FD clauses until period.
    while (!at(TokenType.EOF)
        && !at(TokenType.PERIOD)
        && !isDivisionOrEndProgramStart()
        && !isDataSectionStart()
        && !isIdentAt(0, "FD")
        && !(at(TokenType.NUMBER) && startsNewLine(pos) && isCobolLevelLexeme(peek().lexeme()))) {
      int before = pos;
      if (isIdentAt(0, "GLOBAL") || (at(TokenType.IS) && isIdentAt(1, "GLOBAL"))) {
        if (at(TokenType.IS)) {
          advance();
        }
        Token globTok = advance();
        if (seenGlobal) {
          diagnostics.error(
              globTok.span(), "Duplicate GLOBAL clause in FD '" + fileNameTok.lexeme() + "'");
        }
        global = true;
        seenGlobal = true;
      } else if (isIdentAt(0, "LABEL")) {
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
        if (at(TokenType.IDENT) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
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
        // Singular RECORD can also introduce the next FD clause after a unitless BLOCK.
        if ((isIdentAt(0, "RECORD")
                && !isIdentAt(1, "CONTAINS")
                && !atOffset(1, TokenType.NUMBER)
                && !atOffset(1, TokenType.VARYING)
                && !(atOffset(1, TokenType.IS) && atOffset(2, TokenType.VARYING)))
            || isIdentAt(0, "RECORDS")
            || isIdentAt(0, "CHARACTER")
            || isIdentAt(0, "CHARACTERS")) {
          advance();
        }
      } else if (isIdentAt(0, "RECORD")) {
        Token recTok = advance();
        if (isIdentAt(0, "CONTAINS") || at(TokenType.NUMBER)) {
          if (isIdentAt(0, "CONTAINS")) {
            advance();
          }
          Integer firstLen = null;
          Integer secondLen = null;
          if (at(TokenType.NUMBER)) {
            firstLen = parseNonNegativeIntToken(advance(), "RECORD CONTAINS length");
          } else {
            diagnostics.error(
                peek().span(),
                "Expected integer after 'CONTAINS' in RECORD CONTAINS clause, found "
                    + describeFound(peek()));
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
          if (isIdentAt(0, "CHARACTERS") || isIdentAt(0, "CHARACTER")) {
            advance();
          }
          if (firstLen != null && secondLen != null) {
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
          } else if (at(TokenType.NUMBER)
              && !(startsNewLine(pos)
                  && isCobolLevelLexeme(peek().lexeme())
                  && canFollowDataLevelAt(1))) {
            minLen = parseNonNegativeIntToken(advance(), "RECORD VARYING FROM length");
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
          if (isIdentAt(0, "CHARACTERS") || isIdentAt(0, "CHARACTER")) {
            advance();
          }
          if (isIdentAt(0, "DEPENDING")) {
            advance();
            if (isIdentAt(0, "ON")) {
              advance();
            }
            if (at(TokenType.IDENT)
                && !isDivisionStart()
                && !isDataSectionStart()
                && !isEndProgramStart()) {
              dependingOn = exprParser.parseIdentifierRef();
            } else {
              diagnostics.error(
                  peek().span(),
                  "Expected data item name after 'DEPENDING ON' in RECORD VARYING clause, found "
                      + describeFound(peek()));
            }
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
            && !isDivisionStart()
            && !isDataSectionStart()
            && !isEndProgramStart()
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
          && !isDivisionOrEndProgramStart()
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
        global,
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
    while (!at(TokenType.EOF) && !isDivisionOrEndProgramStart() && !isDataSectionStart()) {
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
              + (inFileSection ? "FILE SECTION" : dataSectionLabel)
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
    if (level == 66) {
      diagnostics.error(
          levelTok.span(), "Unsupported level number '66': RENAMES (level 66) is not supported");
      recoverDataItem();
      return null;
    }
    if (level != 1 && level != 77 && !(level >= 2 && level <= 49) && level != 88) {
      diagnostics.error(
          levelTok.span(), "Invalid level number '" + rawLevel + "': expected 01-49, 77, or 88");
      recoverDataItem();
      return null;
    }
    if (level == 1 || level == 77) {
      checkAreaA(levelTok);
    }

    String name;
    boolean filler;
    if (at(TokenType.FILLER)) {
      advance();
      name = null;
      filler = true;
    } else if (at(TokenType.IDENT)
        && !isDivisionStart()
        && !isDataSectionStart()
        && !isEndProgramStart()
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
      if (at(TokenType.EOF) || isDivisionStart() || isDataSectionStart() || isEndProgramStart()) {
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
    boolean global = false;
    boolean seenGlobal = false;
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
        if (at(TokenType.IDENT)
            && !isDataSectionStart()
            && !isDivisionStart()
            && !isEndProgramStart()) {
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
            if (at(TokenType.IDENT)
                && !isDataSectionStart()
                && !isDivisionStart()
                && !isEndProgramStart()) {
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
        SignClause parsed = parseSignClause(displayName, seenSign);
        if (!seenSign && parsed != null) {
          sign = parsed;
        }
        seenSign = true;
      } else if (at(TokenType.OCCURS)) {
        OccursClause parsed = parseOccursClause(displayName, seenOccurs);
        if (!seenOccurs) {
          occurs = parsed;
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
      } else if (isIdentAt(0, "GLOBAL") || (at(TokenType.IS) && isIdentAt(1, "GLOBAL"))) {
        checkAreaB(peek());
        if (at(TokenType.IS)) {
          advance();
        }
        Token globTok = advance();
        if (seenGlobal) {
          diagnostics.error(
              globTok.span(), "Duplicate GLOBAL clause in data item '" + displayName + "'");
        }
        global = true;
        seenGlobal = true;
      } else if (at(TokenType.VALUE) || (level == 88 && isIdentAt(0, "VALUES"))) {
        checkAreaB(peek());
        Token valueKw = advance();
        if (seenValue) {
          diagnostics.error(
              valueKw.span(), "Duplicate VALUE clause in data item '" + displayName + "'");
        }
        if (level == 88) {
          parseLevel88Values(seenValue, conditionValues);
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
              "Unsupported data clause '" + bad.lexeme().toUpperCase(Locale.ROOT) + "'");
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
        global,
        span(levelTok.span(), lastConsumed().span()));
  }

  private SignClause parseSignClause(String displayName, boolean seenSign) {
    checkAreaB(peek());
    Token signKw = advance();
    if (seenSign) {
      diagnostics.error(signKw.span(), "Duplicate SIGN clause in data item '" + displayName + "'");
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
          peek().span(), "Expected LEADING or TRAILING after SIGN, found " + describeFound(peek()));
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
      return new SignClause(signPos, separate, span(signKw.span(), lastConsumed().span()));
    }
    return null;
  }

  private void parseLevel88Values(boolean seenValue, List<ConditionValue> conditionValues) {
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
  }

  private OccursClause parseOccursClause(String displayName, boolean seenOccurs) {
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
      if (!hasToRange) {
        minTimes = 1;
      }
      advance();
      if (isIdentAt(0, "ON")) {
        advance();
      }
      if (at(TokenType.IDENT)
          && !isDataSectionStart()
          && !isDivisionStart()
          && !isEndProgramStart()) {
        dependingOn = exprParser.parseIdentifierRef();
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
        if (!match(TokenType.IS) && isIdentAt(0, "ARE")) {
          advance();
        }
        List<String> keyNames = new ArrayList<>();
        while (at(TokenType.IDENT)
            && !isDataSectionStart()
            && !isIdentAt(0, "VALUES")
            && !isIdentAt(0, "ASCENDING")
            && !isIdentAt(0, "DESCENDING")
            && !isIdentAt(0, "INDEXED")
            && !isIdentAt(0, "JUSTIFIED")
            && !isIdentAt(0, "JUST")
            && !isIdentAt(0, "BLANK")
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
            && !isIdentAt(0, "INDEX")
            && !isIdentAt(0, "JUSTIFIED")
            && !isIdentAt(0, "JUST")
            && !isIdentAt(0, "BLANK")
            && !isContextualDataClauseStart()
            && !isMissingDataItemPeriodBoundary()) {
          indexedBy.add(advance().lexeme());
        }
        if (indexedBy.size() == beforeCount) {
          diagnostics.error(
              peek().span(),
              "Expected at least one index name after INDEXED BY, found " + describeFound(peek()));
        }
      } else {
        break;
      }
    }
    if (!seenOccurs && firstCount != null) {
      return new OccursClause(
          minTimes,
          maxTimes,
          dependingOn,
          indexedBy,
          occursKeys,
          span(occursKw.span(), lastConsumed().span()));
    }
    return null;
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

  private boolean canFollowDataLevelAt(int offset) {
    Token next = peekAt(offset);
    TokenType nextType = next.type();
    if (nextType == TokenType.FILLER
        || isDataClauseStart(nextType)
        || isContextualDataClauseStartAt(offset)) {
      return true;
    }
    return nextType == TokenType.IDENT
        && !next.lexeme().equalsIgnoreCase("THRU")
        && !next.lexeme().equalsIgnoreCase("THROUGH");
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
      if (startsNewLine(pos) && isCobolLevelLexeme(lex) && canFollowDataLevelAt(1)) {
        return true;
      }
      if ((lex.equals("01") || lex.equals("77")) && canFollowDataLevelAt(1)) {
        return true;
      }
    }
    return false;
  }

  private Literal parseValueLiteral() {
    Token tok = peek();
    return switch (tok.type()) {
      case NUMBER -> {
        String lex = tok.lexeme();
        // Do not swallow the next line's data item level number after a truncated VALUE clause,
        // while allowing a newline VALUE literal followed by another clause of the same item.
        if (startsNewLine(pos)
            && isCobolLevelLexeme(lex)
            && canFollowDataLevelAt(1)
            && (lex.equals("01")
                || lex.equals("77")
                || lex.equals("66")
                || lex.equals("88")
                || (atOffset(1, TokenType.IDENT) && !isContextualDataClauseStartAt(1))
                || atOffset(1, TokenType.FILLER)
                || atOffset(1, TokenType.PIC)
                || atOffset(1, TokenType.PICTURE)
                || atOffset(1, TokenType.REDEFINES))) {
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
        boolean sameLineWhitespace = peek().precededByWhitespace() && !startsNewLine(pos);
        if (at(TokenType.NUMBER) && !sameLineWhitespace && !nextIsNewLineLevel) {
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
        if (at(TokenType.IDENT)
            && !isDataSectionStart()
            && !isDivisionStart()
            && !isEndProgramStart()) {
          advance();
        }
        yield null;
      }
    };
  }

  FigurativeLiteral parseAllFigurative() {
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
    if (!at(TokenType.IDENT)) {
      return null;
    }
    return switch (peek().lexeme().toUpperCase(Locale.ROOT)) {
      case "COMPUTATIONAL" -> Usage.COMP;
      case "COMPUTATIONAL-1" -> Usage.COMP_1;
      case "COMPUTATIONAL-2" -> Usage.COMP_2;
      case "COMPUTATIONAL-3" -> Usage.COMP_3;
      case "COMPUTATIONAL-4" -> Usage.COMP_4;
      case "COMP-5", "COMPUTATIONAL-5" -> Usage.COMP_5;
      case "INDEX" -> Usage.INDEX;
      default -> null;
    };
  }

  private boolean isContextualDataClauseStart() {
    return isContextualDataClauseStartAt(0);
  }

  private boolean isContextualDataClauseStartAt(int offset) {
    if (peekAt(offset).type() == TokenType.IS && isIdentAt(offset + 1, "GLOBAL")) {
      return true;
    }
    if (!atOffset(offset, TokenType.IDENT)) {
      return false;
    }
    String u = peekAt(offset).lexeme().toUpperCase(Locale.ROOT);
    if (u.equals("OBJECT")) {
      return isIdentAt(offset + 1, "REFERENCE");
    }
    if (u.equals("JUSTIFIED") || u.equals("JUST")) {
      return isIdentAt(offset + 1, "RIGHT");
    }
    if (u.equals("BLANK")) {
      return atOffset(offset + 1, TokenType.WHEN)
          || atOffset(offset + 1, TokenType.ZERO)
          || atOffset(offset + 1, TokenType.ZEROS)
          || atOffset(offset + 1, TokenType.ZEROES);
    }
    return switch (u) {
      case "GLOBAL",
          "COMPUTATIONAL",
          "COMPUTATIONAL-1",
          "COMPUTATIONAL-2",
          "COMPUTATIONAL-3",
          "COMPUTATIONAL-4",
          "COMP-5",
          "COMPUTATIONAL-5" ->
          true;
      default -> UNSUPPORTED_DATA_CLAUSES.contains(u);
    };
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
        Statement stmt = stmtParser.parseStatement();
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

  boolean isProcedureNameToken(Token tok) {
    return tok.type() == TokenType.IDENT
        || (tok.type() == TokenType.NUMBER && isIntegerLexeme(tok.lexeme()));
  }

  boolean isProcedureHeaderStart() {
    return !isDeferredStatementOrTerminatorStart()
        && isProcedureNameToken(peek())
        && (atOffset(1, TokenType.SECTION) || atOffset(1, TokenType.PERIOD));
  }

  boolean isEnclosingScopeBoundary(TokenType ownEndToken) {
    return isEnclosingScopeBoundary(ownEndToken, false, false);
  }

  boolean isEnclosingScopeBoundary(
      TokenType ownEndToken, boolean ownIsAtEnd, boolean ownIsInvalidKey) {
    TokenType nextType = peek().type();
    if (nextType != ownEndToken && activeTerminators.contains(nextType)) {
      return true;
    }
    if (ownEndToken != TokenType.END_IF && at(TokenType.ELSE) && openIfsWithoutElse > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_EVALUATE
        && at(TokenType.WHEN)
        && (ownEndToken != TokenType.END_SEARCH
            ? (activeTerminators.contains(TokenType.END_EVALUATE)
                || activeTerminators.contains(TokenType.END_SEARCH))
            : (atOffset(1, TokenType.OTHER)
                && activeTerminators.contains(TokenType.END_EVALUATE)))) {
      return true;
    }
    if (!ownIsAtEnd && isNotAtEndStart() && openAtEndAwaitingNot > 0) {
      return true;
    }
    if (!ownIsInvalidKey && isNotInvalidKeyStart() && openInvalidKeyAwaitingNot > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_STRING
        && ownEndToken != TokenType.END_UNSTRING
        && ownEndToken != TokenType.END_CALL
        && isNotOnOverflowStart()
        && openOverflowAwaitingNot > 0) {
      return true;
    }
    if (ownEndToken != TokenType.END_INVOKE
        && ownEndToken != TokenType.END_CALL
        && isNotOnExceptionStart()
        && openExceptionAwaitingNot > 0) {
      return true;
    }
    return ownEndToken != TokenType.END_ADD
        && ownEndToken != TokenType.END_SUBTRACT
        && ownEndToken != TokenType.END_MULTIPLY
        && ownEndToken != TokenType.END_DIVIDE
        && ownEndToken != TokenType.END_COMPUTE
        && isNotOnSizeErrorStart()
        && openSizeErrorAwaitingNot > 0;
  }

  // -------------------------------------------------------------------------
  // Phase 2 detection, Area A/B warnings & recovery helpers
  // -------------------------------------------------------------------------

  boolean isDeferredKeywordAtCurrentPos(boolean stopOnGoTo, boolean stopOnSizeError) {
    return isDeferredKeywordAtCurrentPos(stopOnGoTo, stopOnSizeError, false);
  }

  boolean isDeferredKeywordAtCurrentPos(
      boolean stopOnGoTo, boolean stopOnSizeError, boolean allowBareHandlerIdent) {
    if (!at(TokenType.IDENT)) {
      return false;
    }
    if (isIdDivisionStart() || isEndProgramStart()) {
      return true;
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
    if (activeOverflowDepth > 0
        && (allowBareHandlerIdent
            ? (isIdentAt(0, "ON") && isIdentAt(1, "OVERFLOW"))
            : isOnOverflowStart())) {
      return true;
    }
    if (activeExceptionDepth > 0
        && (allowBareHandlerIdent
            ? (isIdentAt(0, "ON") && isIdentAt(1, "EXCEPTION"))
            : isOnExceptionStart())) {
      return true;
    }
    if (activeInvalidKeyDepth > 0 && isOnInvalidKeyStart()) {
      return true;
    }
    if (activeAtEndDepth > 0
        && (allowBareHandlerIdent
            ? (isIdentAt(0, "AT") && isIdentAt(1, "END"))
            : isOnAtEndStart())) {
      return true;
    }
    return upper.equals("NEXT") && isIdentAt(1, "SENTENCE");
  }

  boolean isInvalidKeyStartAt(int offset) {
    if (isIdentAt(offset, "INVALID") && isIdentAt(offset + 1, "KEY")) {
      return true;
    }
    return atOffset(offset, TokenType.NOT)
        && isIdentAt(offset + 1, "INVALID")
        && isIdentAt(offset + 2, "KEY");
  }

  boolean isStartStatementStart() {
    return isStartStatementStartAt(0);
  }

  private boolean isStartStatementStartAt(int offset) {
    if (!atOffset(offset + 1, TokenType.IDENT)
        || isIdDivisionStartAt(offset + 1)
        || isEndProgramStartAt(offset + 1)) {
      return false;
    }
    String targetUpper = peekAt(offset + 1).lexeme().toUpperCase(Locale.ROOT);
    if (declaredFileNames.contains(targetUpper)
        || isInvalidKeyStartAt(offset + 2)
        || atOffset(offset + 2, TokenType.END_START)) {
      return true;
    }
    if (!isIdentAt(offset + 2, "KEY")) {
      return false;
    }
    int opOff = offset + 3;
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

  boolean isDeleteStatementStart() {
    return isDeleteStatementStartAt(0);
  }

  private boolean isDeleteStatementStartAt(int offset) {
    if (!atOffset(offset + 1, TokenType.IDENT)
        || isIdDivisionStartAt(offset + 1)
        || isEndProgramStartAt(offset + 1)) {
      return false;
    }
    String targetUpper = peekAt(offset + 1).lexeme().toUpperCase(Locale.ROOT);
    return declaredFileNames.contains(targetUpper)
        || isIdentAt(offset + 2, "RECORD")
        || isInvalidKeyStartAt(offset + 2)
        || atOffset(offset + 2, TokenType.END_DELETE);
  }

  boolean isOnInvalidKeyStart() {
    return isIdentAt(0, "INVALID") && isIdentAt(1, "KEY");
  }

  boolean isNotInvalidKeyStart() {
    return at(TokenType.NOT) && isIdentAt(1, "INVALID") && isIdentAt(2, "KEY");
  }

  boolean isInvalidKeyStart() {
    return isOnInvalidKeyStart() || isNotInvalidKeyStart();
  }

  Token consumeInvalidKeyHeader() {
    Token startTok = consumeAreaB();
    if (startTok.type() == TokenType.NOT) {
      advance(); // INVALID
      advance(); // KEY
    } else {
      advance(); // KEY (INVALID was consumed as startTok)
    }
    return startTok;
  }

  boolean isIdentSizeErrorAtCurrentPos(String upper) {
    int afterOffset;
    if (upper.equals("ON") && isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR")) {
      afterOffset = 3;
    } else if (upper.equals("SIZE") && isIdentAt(1, "ERROR")) {
      afterOffset = 2;
    } else {
      return false;
    }
    TokenType afterType = peekAt(afterOffset).type();
    if (afterType == TokenType.EQ
        || afterType == TokenType.EQUAL
        || afterType == TokenType.ROUNDED
        || afterType == TokenType.TO
        || afterType == TokenType.FROM
        || afterType == TokenType.BY
        || afterType == TokenType.INTO
        || afterType == TokenType.GIVING
        || afterType == TokenType.REMAINDER
        || afterType == TokenType.PLUS
        || afterType == TokenType.MINUS
        || afterType == TokenType.STAR
        || afterType == TokenType.SLASH
        || afterType == TokenType.STAR_STAR
        || afterType == TokenType.RPAREN
        || afterType == TokenType.COLON) {
      return false;
    }
    // Preserve variable pairs named `SIZE ERROR.` at the end of a sentence (e.g. GIVING SIZE
    // ERROR.).
    return !(upper.equals("SIZE") && afterType == TokenType.PERIOD);
  }

  boolean isOnSizeErrorStart() {
    return (isIdentAt(0, "ON") && isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR"))
        || (isIdentAt(0, "SIZE") && isIdentAt(1, "ERROR"));
  }

  boolean isNotOnSizeErrorStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "ON") && isIdentAt(2, "SIZE") && isIdentAt(3, "ERROR"))
        || (isIdentAt(1, "SIZE") && isIdentAt(2, "ERROR"));
  }

  boolean isSizeErrorStart() {
    return isOnSizeErrorStart() || isNotOnSizeErrorStart();
  }

  Token consumeSizeErrorHeader() {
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

  // Bare unprefixed handler keywords (OVERFLOW, EXCEPTION, END) are contextual IDENTs: treat them
  // as handler headers only when followed by a valid handler body or paired NOT clause, never at
  // paragraph/section headers (OVERFLOW., EXCEPTION SECTION.) or operand/target boundaries.
  private boolean isUnprefixedHandlerBodyStartAt(int offset) {
    if (isStatementStartAt(offset)) {
      return true;
    }
    if (isIdentAt(offset, "NEXT") && isIdentAt(offset + 1, "SENTENCE")) {
      return true;
    }
    if (atOffset(offset, TokenType.NOT)) {
      return (isIdentAt(offset + 1, "ON")
              && (isIdentAt(offset + 2, "OVERFLOW")
                  || isIdentAt(offset + 2, "EXCEPTION")
                  || (isIdentAt(offset + 2, "SIZE") && isIdentAt(offset + 3, "ERROR"))))
          || isIdentAt(offset + 1, "OVERFLOW")
          || isIdentAt(offset + 1, "EXCEPTION")
          || (isIdentAt(offset + 1, "AT") && isIdentAt(offset + 2, "END"))
          || (isIdentAt(offset + 1, "END") && !isEndProgramStartAt(offset + 1))
          || (isIdentAt(offset + 1, "INVALID") && isIdentAt(offset + 2, "KEY"))
          || (isIdentAt(offset + 1, "SIZE") && isIdentAt(offset + 2, "ERROR"));
    }
    return false;
  }

  boolean isOnOverflowStartAt(int offset) {
    return (isIdentAt(offset, "ON") && isIdentAt(offset + 1, "OVERFLOW"))
        || (isIdentAt(offset, "OVERFLOW") && isUnprefixedHandlerBodyStartAt(offset + 1));
  }

  boolean isOnOverflowStart() {
    return isOnOverflowStartAt(0);
  }

  boolean isNotOnOverflowStartAt(int offset) {
    if (!atOffset(offset, TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(offset + 1, "ON") && isIdentAt(offset + 2, "OVERFLOW"))
        || isIdentAt(offset + 1, "OVERFLOW");
  }

  boolean isNotOnOverflowStart() {
    return isNotOnOverflowStartAt(0);
  }

  boolean isOverflowStartAt(int offset) {
    return isOnOverflowStartAt(offset) || isNotOnOverflowStartAt(offset);
  }

  boolean isOverflowStart() {
    return isOverflowStartAt(0);
  }

  Token consumeOverflowHeader() {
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

  boolean isOnExceptionStartAt(int offset) {
    return (isIdentAt(offset, "ON") && isIdentAt(offset + 1, "EXCEPTION"))
        || (isIdentAt(offset, "EXCEPTION") && isUnprefixedHandlerBodyStartAt(offset + 1));
  }

  boolean isOnExceptionStart() {
    return isOnExceptionStartAt(0);
  }

  boolean isNotOnExceptionStartAt(int offset) {
    if (!atOffset(offset, TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(offset + 1, "ON") && isIdentAt(offset + 2, "EXCEPTION"))
        || isIdentAt(offset + 1, "EXCEPTION");
  }

  boolean isNotOnExceptionStart() {
    return isNotOnExceptionStartAt(0);
  }

  boolean isExceptionStartAt(int offset) {
    return isOnExceptionStartAt(offset) || isNotOnExceptionStartAt(offset);
  }

  boolean isExceptionStart() {
    return isExceptionStartAt(0);
  }

  Token consumeExceptionHeader() {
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

  boolean isEndProgramStart() {
    return isEndProgramStartAt(0);
  }

  private boolean isEndProgramStartAt(int offset) {
    return isIdentAt(offset, "END") && isIdentAt(offset + 1, "PROGRAM");
  }

  boolean isOnAtEndStart() {
    return (isIdentAt(0, "AT") && isIdentAt(1, "END"))
        || (isIdentAt(0, "END") && !isEndProgramStart() && isUnprefixedHandlerBodyStartAt(1));
  }

  boolean isNotAtEndStart() {
    if (!at(TokenType.NOT)) {
      return false;
    }
    return (isIdentAt(1, "AT") && isIdentAt(2, "END"))
        || (isIdentAt(1, "END") && !isEndProgramStartAt(1));
  }

  boolean isAtEndStart() {
    return isOnAtEndStart() || isNotAtEndStart();
  }

  Token consumeAtEndHeader() {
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

  static String matchingVerbForTerminator(TokenType type) {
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
      case END_CALL -> "CALL";
      default -> null;
    };
  }

  static String endTokenName(TokenType type) {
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
      case END_CALL -> "END-CALL";
      default -> type.name();
    };
  }

  boolean isDeferredStatementOrTerminatorStart() {
    if (isSizeErrorStart()
        || isOverflowStart()
        || isExceptionStart()
        || isInvalidKeyStart()
        || (isIdentAt(0, "AT") && isIdentAt(1, "END"))
        || isNotAtEndStart()) {
      return true;
    }
    return isDeferredKeywordAtCurrentPos(true, true);
  }

  boolean isStatementStart() {
    return isStatementStartAt(0);
  }

  boolean isStatementStartAt(int offset) {
    return switch (peekAt(offset).type()) {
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
          INVOKE,
          CALL,
          CANCEL ->
          true;
      default ->
          (isIdentAt(offset, "GO") && atOffset(offset + 1, TokenType.TO))
              || (isIdentAt(offset, "STRING") && isStringStatementStartAt(offset))
              || (isIdentAt(offset, "START") && isStartStatementStartAt(offset))
              || (isIdentAt(offset, "DELETE") && isDeleteStatementStartAt(offset));
    };
  }

  boolean isStringStatementStart() {
    return isStringStatementStartAt(0);
  }

  private boolean isStringStatementStartAt(int offset) {
    if (inStringOperandList) {
      return false;
    }
    // Look ahead on the same sentence for DELIMITED (bounded scan) so a variable named STRING
    // is never misclassified as a STRING statement. Stop at another STRING token or any
    // statement-starting verb / scope terminator so e.g. DISPLAY STRING followed by STRING ...
    // does not misclassify the operand STRING.
    for (int i = pos + offset + 1; i < tokens.size(); i++) {
      Token t = tokens.get(i);
      TokenType tt = t.type();
      if (tt == TokenType.PERIOD || tt == TokenType.EOF) {
        return false;
      }
      if (tt == TokenType.IDENT) {
        if (t.lexeme().equalsIgnoreCase("DELIMITED")) {
          return true;
        }
        if (t.lexeme().equalsIgnoreCase("STRING")
            || isIdDivisionStartAt(i - pos)
            || isEndProgramStartAt(i - pos)) {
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
            CALL,
            CANCEL,
            END_STRING,
            END_UNSTRING,
            END_SEARCH,
            END_INVOKE,
            END_CALL,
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

  boolean isIdDivisionStart() {
    return isIdDivisionStartAt(0);
  }

  private boolean isIdDivisionStartAt(int offset) {
    return isIdentAt(offset, "ID") && atOffset(offset + 1, TokenType.DIVISION);
  }

  boolean isDivisionStart() {
    return switch (peek().type()) {
      case IDENTIFICATION, ENVIRONMENT, DATA, PROCEDURE -> atOffset(1, TokenType.DIVISION);
      default -> isIdDivisionStart();
    };
  }

  boolean isDivisionOrEndProgramStart() {
    return isDivisionStart() || isEndProgramStart();
  }

  boolean isDataSectionStart() {
    if (at(TokenType.WORKING_STORAGE)) {
      return true;
    }
    if (at(TokenType.IDENT) && atOffset(1, TokenType.SECTION)) {
      return true;
    }
    return (at(TokenType.CONFIGURATION) || at(TokenType.INPUT_OUTPUT))
        && atOffset(1, TokenType.SECTION);
  }

  boolean isAtProcedureEnd() {
    return at(TokenType.EOF) || isDivisionStart() || isEndProgramStart();
  }

  void synchronizeToStatementOrPeriod() {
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

  void synchronizeCondition() {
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

  void synchronizeToPeriod() {
    while (!isAtProcedureEnd() && !at(TokenType.PERIOD)) {
      advance();
    }
  }

  boolean enterNesting(Token token) {
    if (nestingDepth >= MAX_NESTING_DEPTH) {
      diagnostics.error(token.span(), "Maximum nesting depth (" + MAX_NESTING_DEPTH + ") exceeded");
      return false;
    }
    nestingDepth++;
    return true;
  }

  void checkAreaA(Token token) {
    if (token.freeFormat()) {
      return;
    }
    int col = token.span().startColumn();
    if (col < SourcePreprocessor.AREA_A_START || col > SourcePreprocessor.AREA_A_END) {
      diagnostics.warning(
          token.span(), "'" + token.lexeme() + "' should start in Area A (columns 8-11)");
    }
  }

  void checkAreaB(Token token) {
    if (token.freeFormat()) {
      return;
    }
    int col = token.span().startColumn();
    if (col < SourcePreprocessor.AREA_B_START) {
      diagnostics.warning(
          token.span(), "'" + token.lexeme() + "' should start in Area B (column 12 or later)");
    }
  }

  boolean startsNewLine(int tokenIndex) {
    if (tokenIndex <= 0) {
      return true;
    }
    return tokens.get(tokenIndex).precededByNewline();
  }

  Token consumeAreaB() {
    Token tok = peek();
    checkAreaB(tok);
    return advance();
  }

  boolean matchAreaBClause(TokenType type) {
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

  Token peek() {
    return tokens.get(pos);
  }

  Token previous() {
    return tokens.get(Math.max(0, pos - 1));
  }

  Token peekAt(int offset) {
    int idx = pos + offset;
    return idx < tokens.size() ? tokens.get(idx) : tokens.get(tokens.size() - 1);
  }

  boolean at(TokenType type) {
    return peek().type() == type;
  }

  boolean atOffset(int offset, TokenType type) {
    return peekAt(offset).type() == type;
  }

  boolean isIdentAt(int offset, String upperName) {
    Token tok = peekAt(offset);
    return tok.type() == TokenType.IDENT && tok.lexeme().toUpperCase(Locale.ROOT).equals(upperName);
  }

  boolean match(TokenType type) {
    if (at(type)) {
      advance();
      return true;
    }
    return false;
  }

  Token advance() {
    Token current = tokens.get(pos);
    if (current.type() != TokenType.EOF && pos < tokens.size() - 1) {
      pos++;
    }
    return current;
  }

  Token lastConsumed() {
    return tokens.get(Math.max(0, pos - 1));
  }

  static SourceSpan span(Token start, Token end) {
    return span(start.span(), end.span());
  }

  static SourceSpan span(SourceSpan start, SourceSpan end) {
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

  static String describeFound(Token tok) {
    if (tok.type() == TokenType.EOF) {
      return "end of file";
    }
    if (tok.type() == TokenType.STRING) {
      return "string literal";
    }
    return "'" + tok.lexeme() + "'";
  }
}
