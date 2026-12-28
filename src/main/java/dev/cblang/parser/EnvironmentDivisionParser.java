package dev.cblang.parser;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.AlternateKeySpec;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.RepositoryEntry;
import dev.cblang.ast.SpecialNames;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.Token;
import dev.cblang.frontend.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Parses {@code ENVIRONMENT DIVISION} sections, paragraphs, and {@code SELECT} entries. */
final class EnvironmentDivisionParser {
  private final Parser p;

  EnvironmentDivisionParser(Parser p) {
    this.p = p;
  }

  void parseEnvironmentDivisionBody(
      SpecialNames[] specialNamesHolder,
      List<RepositoryEntry> repositoryEntries,
      List<FileControlEntry> fileControls) {
    boolean seenConfig = false;
    boolean seenInputOutput = false;

    while (!p.at(TokenType.EOF) && !p.isDivisionOrEndProgramStart()) {
      if (p.at(TokenType.CONFIGURATION)) {
        Token tok = p.peek();
        p.checkAreaA(tok);
        p.advance();
        boolean duplicateConfig = seenConfig;
        if (duplicateConfig) {
          p.diagnostics.error(tok.span(), "Duplicate CONFIGURATION SECTION");
        } else if (seenInputOutput) {
          p.diagnostics.error(
              tok.span(), "CONFIGURATION SECTION must precede INPUT-OUTPUT SECTION");
        }
        seenConfig = true;
        p.parseSectionHeaderTail("CONFIGURATION");
        parseConfigurationSectionBody(
            duplicateConfig ? new SpecialNames[] {SpecialNames.EMPTY} : specialNamesHolder,
            duplicateConfig ? new ArrayList<>() : repositoryEntries);
      } else if (p.at(TokenType.INPUT_OUTPUT)) {
        Token tok = p.peek();
        p.checkAreaA(tok);
        p.advance();
        boolean duplicateIo = seenInputOutput;
        if (duplicateIo) {
          p.diagnostics.error(tok.span(), "Duplicate INPUT-OUTPUT SECTION");
        }
        seenInputOutput = true;
        p.parseSectionHeaderTail("INPUT-OUTPUT");
        if (p.isIdentAt(0, "FILE-CONTROL")) {
          Token fcTok = p.peek();
          p.checkAreaA(fcTok);
          p.advance();
          if (p.at(TokenType.PERIOD)) {
            p.advance();
          } else {
            p.diagnostics.error(
                p.peek().span(),
                "Expected '.' after 'FILE-CONTROL', found " + Parser.describeFound(p.peek()));
          }
          parseFileControlEntries(duplicateIo ? new ArrayList<>() : fileControls);
        }
      } else {
        if (p.at(TokenType.WORKING_STORAGE)) {
          p.diagnostics.error(
              p.peek().span(), "WORKING-STORAGE SECTION must appear in DATA DIVISION");
        } else if (p.at(TokenType.IDENT) && p.atOffset(1, TokenType.SECTION)) {
          p.diagnostics.error(
              p.peek().span(),
              "Unsupported section '"
                  + p.peek().lexeme().toUpperCase(Locale.ROOT)
                  + " SECTION' in ENVIRONMENT DIVISION");
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Unexpected " + Parser.describeFound(p.peek()) + " in ENVIRONMENT DIVISION");
        }
        do {
          p.advance();
        } while (!p.at(TokenType.EOF)
            && !p.isDivisionOrEndProgramStart()
            && !p.at(TokenType.CONFIGURATION)
            && !p.at(TokenType.INPUT_OUTPUT));
      }
    }
  }

  private boolean isConfigParagraphStart() {
    return p.isIdentAt(0, "SOURCE-COMPUTER")
        || p.isIdentAt(0, "OBJECT-COMPUTER")
        || p.isIdentAt(0, "SPECIAL-NAMES")
        || p.isIdentAt(0, "REPOSITORY");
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

    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.at(TokenType.WORKING_STORAGE)
        && !(p.at(TokenType.IDENT) && p.atOffset(1, TokenType.SECTION))) {
      if (p.isIdentAt(0, "SOURCE-COMPUTER")) {
        if (seenSourceComputer) {
          p.diagnostics.error(p.peek().span(), "Duplicate SOURCE-COMPUTER paragraph");
        }
        seenSourceComputer = true;
        parseSourceComputerParagraph();
      } else if (p.isIdentAt(0, "OBJECT-COMPUTER")) {
        boolean duplicate = seenObjectComputer;
        if (duplicate) {
          p.diagnostics.error(p.peek().span(), "Duplicate OBJECT-COMPUTER paragraph");
        }
        seenObjectComputer = true;
        ObjectComputerResult result = parseObjectComputerParagraph();
        if (!duplicate && result.collatingSequence() != null) {
          collatingSequence = result.collatingSequence();
          collatingSequenceSpan = result.collatingSequenceSpan();
        }
      } else if (p.isIdentAt(0, "SPECIAL-NAMES")) {
        boolean duplicate = seenSpecialNames;
        if (duplicate) {
          p.diagnostics.error(p.peek().span(), "Duplicate SPECIAL-NAMES paragraph");
        }
        seenSpecialNames = true;
        SourceSpan startSpan = p.peek().span();
        List<Alphabet> parsed = parseSpecialNamesParagraph();
        if (!duplicate) {
          specialNamesSpan = startSpan;
          alphabets.addAll(parsed);
        }
      } else if (p.isIdentAt(0, "REPOSITORY")) {
        boolean duplicate = seenRepository;
        if (duplicate) {
          p.diagnostics.error(p.peek().span(), "Duplicate REPOSITORY paragraph");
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
              : (collatingSequenceSpan != null ? collatingSequenceSpan : p.peek().span());
      specialNamesHolder[0] =
          new SpecialNames(collatingSequence, collatingSequenceSpan, alphabets, span);
    }
  }

  private record ObjectComputerResult(String collatingSequence, SourceSpan collatingSequenceSpan) {}

  private void parseSourceComputerParagraph() {
    Token tok = p.peek();
    p.checkAreaA(tok);
    p.advance(); // SOURCE-COMPUTER
    if (p.at(TokenType.PERIOD)) {
      p.advance();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected '.' after 'SOURCE-COMPUTER', found " + Parser.describeFound(p.peek()));
    }
    // Optional computer-name [WITH DEBUGGING MODE]. (metadata ignored)
    boolean sawToken = false;
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.at(TokenType.WORKING_STORAGE)
        && !isConfigParagraphStart()
        && !(p.at(TokenType.IDENT) && p.atOffset(1, TokenType.SECTION))) {
      sawToken = true;
      if (p.at(TokenType.PERIOD)) {
        p.advance();
        return;
      }
      p.advance();
    }
    if (sawToken) {
      p.diagnostics.error(p.peek().span(), "Expected '.' terminating SOURCE-COMPUTER paragraph");
    }
  }

  private boolean isObjectComputerSequenceStart() {
    if (p.isIdentAt(0, "SEQUENCE")) {
      return true;
    }
    if (p.isIdentAt(0, "COLLATING")) {
      return p.isIdentAt(1, "SEQUENCE");
    }
    if (p.isIdentAt(0, "PROGRAM")) {
      return p.isIdentAt(1, "SEQUENCE")
          || (p.isIdentAt(1, "COLLATING") && p.isIdentAt(2, "SEQUENCE"));
    }
    return false;
  }

  private ObjectComputerResult parseObjectComputerParagraph() {
    Token tok = p.peek();
    p.checkAreaA(tok);
    p.advance(); // OBJECT-COMPUTER
    if (p.at(TokenType.PERIOD)) {
      p.advance();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected '.' after 'OBJECT-COMPUTER', found " + Parser.describeFound(p.peek()));
    }
    String collatingSequence = null;
    SourceSpan collatingSequenceSpan = null;
    boolean sawToken = false;
    boolean seenComputerName = false;
    boolean seenClause = false;
    boolean terminated = false;
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.isDataSectionStart()
        && !isConfigParagraphStart()) {
      sawToken = true;
      if (p.at(TokenType.PERIOD)) {
        p.advance();
        terminated = true;
        break;
      }
      if (isObjectComputerSequenceStart()) {
        seenClause = true;
        if (p.isIdentAt(0, "PROGRAM")) {
          p.advance();
        }
        if (p.isIdentAt(0, "COLLATING")) {
          p.advance();
        }
        p.advance(); // SEQUENCE
        if (p.at(TokenType.IS)) {
          p.advance();
        }
        if (!p.at(TokenType.IDENT)
            || isConfigParagraphStart()
            || p.isDivisionOrEndProgramStart()
            || p.isDataSectionStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected alphabet name after 'SEQUENCE' in OBJECT-COMPUTER, found "
                  + Parser.describeFound(p.peek()));
        } else {
          Token nameTok = p.advance();
          if (collatingSequence != null) {
            p.diagnostics.error(
                nameTok.span(), "Duplicate PROGRAM COLLATING SEQUENCE clause in OBJECT-COMPUTER");
          } else {
            collatingSequence = nameTok.lexeme();
            collatingSequenceSpan = nameTok.span();
          }
        }
      } else if (p.isIdentAt(0, "MEMORY")
          && (p.isIdentAt(1, "SIZE") || p.atOffset(1, TokenType.NUMBER))) {
        seenClause = true;
        p.advance(); // MEMORY
        if (p.isIdentAt(0, "SIZE")) {
          p.advance();
        }
        if (p.at(TokenType.NUMBER)) {
          p.advance();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected integer after 'MEMORY' in OBJECT-COMPUTER, found "
                  + Parser.describeFound(p.peek()));
        }
        if (p.isIdentAt(0, "WORDS") || p.isIdentAt(0, "CHARACTERS") || p.isIdentAt(0, "MODULES")) {
          p.advance();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected WORDS, CHARACTERS, or MODULES in MEMORY clause, found "
                  + Parser.describeFound(p.peek()));
        }
      } else if (p.isIdentAt(0, "SEGMENT-LIMIT")) {
        seenClause = true;
        p.advance(); // SEGMENT-LIMIT
        p.match(TokenType.IS);
        if (p.at(TokenType.NUMBER)) {
          p.advance();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected integer after 'SEGMENT-LIMIT' in OBJECT-COMPUTER, found "
                  + Parser.describeFound(p.peek()));
        }
      } else if (!seenComputerName && !seenClause && p.at(TokenType.IDENT)) {
        // Optional leading computer-name metadata (e.g. IBM-Z, HOST).
        seenComputerName = true;
        p.advance();
      } else {
        Token bad = p.advance();
        p.diagnostics.error(
            bad.span(),
            "Unexpected " + Parser.describeFound(bad) + " in OBJECT-COMPUTER paragraph");
      }
    }
    if (sawToken && !terminated) {
      p.diagnostics.error(p.peek().span(), "Expected '.' terminating OBJECT-COMPUTER paragraph");
    }
    return new ObjectComputerResult(collatingSequence, collatingSequenceSpan);
  }

  private List<Alphabet> parseSpecialNamesParagraph() {
    Token snTok = p.peek();
    p.checkAreaA(snTok);
    p.advance(); // SPECIAL-NAMES
    if (p.at(TokenType.PERIOD)) {
      p.advance();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected '.' after 'SPECIAL-NAMES', found " + Parser.describeFound(p.peek()));
    }
    List<Alphabet> alphabets = new ArrayList<>();
    boolean sawClause = false;
    boolean terminated = false;
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.isDataSectionStart()
        && !isConfigParagraphStart()) {
      if (p.at(TokenType.PERIOD)) {
        p.advance();
        terminated = true;
        break;
      }
      if (p.isIdentAt(0, "ALPHABET")) {
        sawClause = true;
        Alphabet alpha = parseAlphabetClause();
        if (alpha != null) {
          alphabets.add(alpha);
        }
      } else {
        sawClause = true;
        p.diagnostics.error(
            p.peek().span(),
            "Unsupported or unexpected clause "
                + Parser.describeFound(p.peek())
                + " in SPECIAL-NAMES (only ALPHABET is supported)");
        while (!p.at(TokenType.EOF)
            && !p.at(TokenType.PERIOD)
            && !p.isIdentAt(0, "ALPHABET")
            && !isConfigParagraphStart()
            && !p.isDivisionOrEndProgramStart()
            && !p.at(TokenType.CONFIGURATION)
            && !p.at(TokenType.INPUT_OUTPUT)
            && !p.isDataSectionStart()) {
          p.advance();
        }
      }
    }
    if (sawClause && !terminated) {
      p.diagnostics.error(p.peek().span(), "Expected '.' terminating SPECIAL-NAMES paragraph");
    }
    return alphabets;
  }

  private boolean isAlphabetBoundary() {
    return p.at(TokenType.EOF)
        || p.at(TokenType.PERIOD)
        || p.isIdentAt(0, "ALPHABET")
        || isConfigParagraphStart()
        || p.isDivisionOrEndProgramStart()
        || p.at(TokenType.CONFIGURATION)
        || p.at(TokenType.INPUT_OUTPUT)
        || p.isDataSectionStart();
  }

  private void consumeBadAlphabetOperand() {
    if (p.at(TokenType.ALSO) || p.at(TokenType.THROUGH) || p.at(TokenType.THRU)) {
      consumeStrayAlphabetChain();
    } else if (!isAlphabetBoundary()) {
      p.advance();
    }
  }

  private void consumeStrayAlphabetChain() {
    while (p.at(TokenType.ALSO) || p.at(TokenType.THROUGH) || p.at(TokenType.THRU)) {
      p.advance();
      if (parseAlphabetLiteral() == null
          && !isAlphabetBoundary()
          && !p.at(TokenType.ALSO)
          && !p.at(TokenType.THROUGH)
          && !p.at(TokenType.THRU)) {
        p.advance();
      }
    }
  }

  private Alphabet parseAlphabetClause() {
    Token kwTok = p.consumeAreaB(); // ALPHABET
    if (!p.at(TokenType.IDENT)
        || isConfigParagraphStart()
        || p.isDivisionOrEndProgramStart()
        || p.isDataSectionStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected alphabet name after 'ALPHABET' in SPECIAL-NAMES, found "
              + Parser.describeFound(p.peek()));
      return null;
    }
    Token nameTok = p.advance();
    if (p.at(TokenType.IS)) {
      p.advance();
    }
    if (p.isIdentAt(0, "STANDARD-1")) {
      Token endTok = p.advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.STANDARD_1,
          List.of(),
          Parser.span(kwTok.span(), endTok.span()));
    }
    if (p.isIdentAt(0, "STANDARD-2")) {
      Token endTok = p.advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.STANDARD_2,
          List.of(),
          Parser.span(kwTok.span(), endTok.span()));
    }
    if (p.isIdentAt(0, "NATIVE")) {
      Token endTok = p.advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.NATIVE,
          List.of(),
          Parser.span(kwTok.span(), endTok.span()));
    }
    if (p.isIdentAt(0, "EBCDIC")) {
      Token endTok = p.advance();
      return new Alphabet(
          nameTok.lexeme(),
          nameTok.span(),
          Alphabet.Kind.EBCDIC,
          List.of(),
          Parser.span(kwTok.span(), endTok.span()));
    }

    List<AlphabetEntry> entries = new ArrayList<>();
    SourceSpan lastSpan = nameTok.span();
    boolean sawEntryAttempt = false;
    while (!isAlphabetBoundary()) {
      sawEntryAttempt = true;
      AlphabetEntry.LiteralItem first = parseAlphabetLiteral();
      if (first == null) {
        p.diagnostics.error(
            p.peek().span(),
            "Expected literal or ordinal in ALPHABET '"
                + nameTok.lexeme()
                + "', found "
                + Parser.describeFound(p.peek()));
        p.advance();
        continue;
      }
      lastSpan = first.span();
      if (p.at(TokenType.THROUGH) || p.at(TokenType.THRU)) {
        p.advance();
        AlphabetEntry.LiteralItem end = parseAlphabetLiteral();
        if (end == null) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected literal or ordinal after 'THRU' in ALPHABET '"
                  + nameTok.lexeme()
                  + "', found "
                  + Parser.describeFound(p.peek()));
          consumeBadAlphabetOperand();
          continue;
        }
        lastSpan = end.span();
        if (p.at(TokenType.ALSO) || p.at(TokenType.THROUGH) || p.at(TokenType.THRU)) {
          boolean sawAlso = p.at(TokenType.ALSO);
          p.diagnostics.error(
              p.peek().span(),
              sawAlso
                  ? "ALSO cannot be combined with THRU in ALPHABET '" + nameTok.lexeme() + "'"
                  : "Unexpected '"
                      + p.peek().lexeme().toUpperCase(Locale.ROOT)
                      + "' after THRU range in ALPHABET '"
                      + nameTok.lexeme()
                      + "'");
          consumeStrayAlphabetChain();
          continue;
        }
        entries.add(new AlphabetEntry.RangeItem(first, end, Parser.span(first.span(), end.span())));
      } else if (p.at(TokenType.ALSO)) {
        List<AlphabetEntry.LiteralItem> items = new ArrayList<>();
        items.add(first);
        boolean alsoError = false;
        while (p.at(TokenType.ALSO)) {
          p.advance();
          AlphabetEntry.LiteralItem next = parseAlphabetLiteral();
          if (next == null) {
            p.diagnostics.error(
                p.peek().span(),
                "Expected literal or ordinal after 'ALSO' in ALPHABET '"
                    + nameTok.lexeme()
                    + "', found "
                    + Parser.describeFound(p.peek()));
            consumeBadAlphabetOperand();
            alsoError = true;
            break;
          }
          items.add(next);
          lastSpan = next.span();
        }
        if (p.at(TokenType.THROUGH) || p.at(TokenType.THRU)) {
          p.diagnostics.error(
              p.peek().span(),
              "THRU cannot be combined with ALSO in ALPHABET '" + nameTok.lexeme() + "'");
          consumeStrayAlphabetChain();
          alsoError = true;
        }
        if (!alsoError && items.size() >= 2) {
          entries.add(new AlphabetEntry.AlsoItem(items, Parser.span(first.span(), lastSpan)));
        }
      } else {
        entries.add(first);
      }
    }
    if (entries.isEmpty()) {
      if (!sawEntryAttempt) {
        p.diagnostics.error(
            nameTok.span(),
            "Expected STANDARD-1, STANDARD-2, NATIVE, EBCDIC, or literal sequence in ALPHABET '"
                + nameTok.lexeme()
                + "'");
      }
      return null;
    }
    return new Alphabet(
        nameTok.lexeme(),
        nameTok.span(),
        Alphabet.Kind.CUSTOM,
        entries,
        Parser.span(kwTok.span(), lastSpan));
  }

  private AlphabetEntry.LiteralItem parseAlphabetLiteral() {
    if (p.at(TokenType.STRING)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem(tok.lexeme(), false, tok.span());
    }
    if (p.at(TokenType.NUMBER)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem(tok.lexeme(), true, tok.span());
    }
    if (p.at(TokenType.SPACE) || p.at(TokenType.SPACES)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem(" ", false, tok.span());
    }
    if (p.at(TokenType.ZERO) || p.at(TokenType.ZEROS) || p.at(TokenType.ZEROES)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem("0", false, tok.span());
    }
    if (p.at(TokenType.QUOTE) || p.at(TokenType.QUOTES)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem("\"", false, tok.span());
    }
    if (p.at(TokenType.LOW_VALUE) || p.at(TokenType.LOW_VALUES)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem(
          "\u0000", false, AlphabetEntry.FigurativeKind.LOW_VALUE, tok.span());
    }
    if (p.at(TokenType.HIGH_VALUE) || p.at(TokenType.HIGH_VALUES)) {
      Token tok = p.advance();
      return new AlphabetEntry.LiteralItem(
          "\u00FF", false, AlphabetEntry.FigurativeKind.HIGH_VALUE, tok.span());
    }
    return null;
  }

  private void parseRepositoryParagraph(List<RepositoryEntry> entries) {
    Token repoTok = p.peek();
    p.checkAreaA(repoTok);
    p.advance();
    if (p.at(TokenType.PERIOD)) {
      p.advance();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected '.' after 'REPOSITORY', found " + Parser.describeFound(p.peek()));
    }
    boolean hadPeriod = false;
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !isConfigParagraphStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.isDataSectionStart()) {
      if (p.isIdentAt(0, "CLASS")) {
        hadPeriod = false;
        Token classTok = p.consumeAreaB();
        if (!p.at(TokenType.IDENT)
            || p.isDivisionOrEndProgramStart()
            || p.isDataSectionStart()
            || isConfigParagraphStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected class alias identifier after 'CLASS' in REPOSITORY, found "
                  + Parser.describeFound(p.peek()));
          while (!p.at(TokenType.EOF)
              && !p.at(TokenType.PERIOD)
              && !p.isDivisionOrEndProgramStart()
              && !isConfigParagraphStart()
              && !p.at(TokenType.CONFIGURATION)
              && !p.at(TokenType.INPUT_OUTPUT)
              && !p.isDataSectionStart()
              && !p.isIdentAt(0, "CLASS")) {
            p.advance();
          }
          if (p.match(TokenType.PERIOD)) {
            hadPeriod = true;
          }
          continue;
        }
        Token aliasTok = p.advance();
        String alias = aliasTok.lexeme();
        SourceSpan aliasSpan = aliasTok.span();
        String className = alias;
        SourceSpan classNameSpan = aliasSpan;
        boolean sawIs = p.match(TokenType.IS);
        if (p.at(TokenType.STRING)) {
          Token strTok = p.advance();
          if (strTok.lexeme().isBlank()) {
            p.diagnostics.error(
                strTok.span(), "External class name in REPOSITORY must not be empty or blank");
          } else {
            className = strTok.lexeme();
            classNameSpan = strTok.span();
          }
        } else if (sawIs) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected external class name string literal after 'IS' in REPOSITORY CLASS entry,"
                  + " found "
                  + Parser.describeFound(p.peek()));
        }
        entries.add(
            new RepositoryEntry(
                alias,
                className,
                aliasSpan,
                classNameSpan,
                Parser.span(classTok.span(), p.lastConsumed().span())));
        if (p.match(TokenType.PERIOD)) {
          hadPeriod = true;
          if (!p.isIdentAt(0, "CLASS")) {
            break;
          }
        }
      } else if (p.at(TokenType.PERIOD)) {
        p.advance();
        hadPeriod = true;
        break;
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Unexpected "
                + Parser.describeFound(p.peek())
                + " in REPOSITORY paragraph; expected 'CLASS'");
        do {
          p.advance();
        } while (!p.at(TokenType.EOF)
            && !p.at(TokenType.PERIOD)
            && !p.isDivisionOrEndProgramStart()
            && !isConfigParagraphStart()
            && !p.at(TokenType.CONFIGURATION)
            && !p.at(TokenType.INPUT_OUTPUT)
            && !p.isDataSectionStart()
            && !p.isIdentAt(0, "CLASS"));
        if (p.match(TokenType.PERIOD)) {
          hadPeriod = true;
        }
      }
    }
    if (!entries.isEmpty() && !hadPeriod) {
      p.diagnostics.error(p.peek().span(), "Expected '.' at end of REPOSITORY paragraph");
    }
  }

  private void parseFileControlEntries(List<FileControlEntry> fileControls) {
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.at(TokenType.WORKING_STORAGE)
        && !(p.at(TokenType.IDENT) && p.atOffset(1, TokenType.SECTION))) {
      int before = p.pos;
      if (p.isIdentAt(0, "SELECT")) {
        FileControlEntry entry = parseSelectEntry();
        if (entry != null) {
          fileControls.add(entry);
        }
      } else {
        p.diagnostics.error(
            p.peek().span(),
            "Expected 'SELECT' in FILE-CONTROL, found " + Parser.describeFound(p.peek()));
        p.advance();
        recoverSelectEntry();
      }
      if (p.pos == before && !p.at(TokenType.EOF)) {
        p.advance();
      }
    }
  }

  private FileControlEntry parseSelectEntry() {
    Token selectTok = p.consumeAreaB();
    boolean optional = false;
    if (p.isIdentAt(0, "OPTIONAL")) {
      p.advance();
      optional = true;
    }
    if (!p.at(TokenType.IDENT) || p.isDivisionOrEndProgramStart() || p.isDataSectionStart()) {
      p.diagnostics.error(
          p.peek().span(),
          "Expected file name after 'SELECT', found " + Parser.describeFound(p.peek()));
      recoverSelectEntry();
      return null;
    }
    Token fileNameTok = p.advance();
    p.declaredFileNames.add(fileNameTok.lexeme().toUpperCase(Locale.ROOT));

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

    while (!p.at(TokenType.EOF)
        && !p.at(TokenType.PERIOD)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.isDataSectionStart()
        && !p.isIdentAt(0, "SELECT")) {
      int before = p.pos;
      if (p.isIdentAt(0, "ASSIGN")) {
        Token assignTok = p.advance();
        if (seenAssign) {
          p.diagnostics.error(assignTok.span(), "Duplicate ASSIGN clause in SELECT entry");
        }
        seenAssign = true;
        p.match(TokenType.TO);
        if (p.at(TokenType.STRING)) {
          Token strTok = p.advance();
          assignTarget = strTok.lexeme();
          assignIsLiteral = true;
          assignSpan = strTok.span();
        } else if (p.at(TokenType.IDENT)
            && !p.isDivisionOrEndProgramStart()
            && !p.isDataSectionStart()) {
          Token idTok = p.advance();
          assignTarget = idTok.lexeme();
          assignIsLiteral = false;
          assignSpan = idTok.span();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected file path literal or identifier after 'ASSIGN', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else if (p.isIdentAt(0, "ORGANIZATION")) {
        Token orgTok = p.advance();
        if (seenOrganization) {
          p.diagnostics.error(orgTok.span(), "Duplicate ORGANIZATION clause in SELECT entry");
        }
        seenOrganization = true;
        p.match(TokenType.IS);
        if (p.isIdentAt(0, "LINE")) {
          p.advance();
          if (p.isIdentAt(0, "SEQUENTIAL")) {
            p.advance();
            organization = FileOrganization.LINE_SEQUENTIAL;
          } else {
            p.diagnostics.error(
                p.peek().span(),
                "Expected 'SEQUENTIAL' after 'LINE', found " + Parser.describeFound(p.peek()));
            valid = false;
          }
        } else if (p.isIdentAt(0, "SEQUENTIAL")) {
          p.advance();
          organization = FileOrganization.SEQUENTIAL;
        } else if (p.isIdentAt(0, "RELATIVE")) {
          p.advance();
          organization = FileOrganization.RELATIVE;
        } else if (p.isIdentAt(0, "INDEXED")) {
          p.advance();
          organization = FileOrganization.INDEXED;
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected 'SEQUENTIAL', 'LINE SEQUENTIAL', 'RELATIVE', or 'INDEXED' after"
                  + " 'ORGANIZATION', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else if (p.isIdentAt(0, "ACCESS")) {
        Token accTok = p.advance();
        if (seenAccess) {
          p.diagnostics.error(accTok.span(), "Duplicate ACCESS MODE clause in SELECT entry");
        }
        seenAccess = true;
        if (p.isIdentAt(0, "MODE")) {
          p.advance();
        }
        p.match(TokenType.IS);
        if (p.isIdentAt(0, "SEQUENTIAL")) {
          p.advance();
          accessMode = FileAccessMode.SEQUENTIAL;
        } else if (p.isIdentAt(0, "RANDOM")) {
          p.advance();
          accessMode = FileAccessMode.RANDOM;
        } else if (p.isIdentAt(0, "DYNAMIC")) {
          p.advance();
          accessMode = FileAccessMode.DYNAMIC;
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected 'SEQUENTIAL', 'RANDOM', or 'DYNAMIC' in ACCESS MODE clause, found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else if (p.isIdentAt(0, "RELATIVE") && p.isIdentAt(1, "KEY")) {
        Token relTok = p.advance();
        p.advance(); // KEY
        if (seenRelativeKey) {
          p.diagnostics.error(relTok.span(), "Duplicate RELATIVE KEY clause in SELECT entry");
        }
        seenRelativeKey = true;
        p.match(TokenType.IS);
        if (p.at(TokenType.IDENT)
            && !p.isDivisionStart()
            && !p.isDataSectionStart()
            && !p.isEndProgramStart()) {
          relativeKey = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected data item name after 'RELATIVE KEY', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else if (p.isIdentAt(0, "RECORD") && p.isIdentAt(1, "KEY")) {
        Token recTok = p.advance();
        p.advance(); // KEY
        if (seenRecordKey) {
          p.diagnostics.error(recTok.span(), "Duplicate RECORD KEY clause in SELECT entry");
        }
        seenRecordKey = true;
        p.match(TokenType.IS);
        if (p.at(TokenType.IDENT)
            && !p.isDivisionStart()
            && !p.isDataSectionStart()
            && !p.isEndProgramStart()) {
          recordKey = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected data item name after 'RECORD KEY', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else if (p.isIdentAt(0, "ALTERNATE")) {
        Token altTok = p.advance();
        if (p.isIdentAt(0, "RECORD")) {
          p.advance();
        }
        if (p.isIdentAt(0, "KEY")) {
          p.advance();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected 'KEY' in ALTERNATE RECORD KEY clause, found "
                  + Parser.describeFound(p.peek()));
          valid = false;
          continue;
        }
        p.match(TokenType.IS);
        if (!p.at(TokenType.IDENT)
            || p.isDivisionStart()
            || p.isDataSectionStart()
            || p.isEndProgramStart()) {
          p.diagnostics.error(
              p.peek().span(),
              "Expected data item name after 'ALTERNATE RECORD KEY', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
          continue;
        }
        IdentifierRef ref = p.exprParser.parseIdentifierRef();
        SourceSpan altEnd = ref.span();
        boolean withDuplicates = false;
        if (p.at(TokenType.WITH) && p.isIdentAt(1, "DUPLICATES")) {
          p.advance();
          altEnd = p.advance().span();
          withDuplicates = true;
        } else if (p.isIdentAt(0, "DUPLICATES")) {
          altEnd = p.advance().span();
          withDuplicates = true;
        }
        alternateKeys.add(
            new AlternateKeySpec(ref, withDuplicates, Parser.span(altTok.span(), altEnd)));
      } else if ((p.isIdentAt(0, "FILE") && p.isIdentAt(1, "STATUS")) || p.isIdentAt(0, "STATUS")) {
        Token statusTok = p.peek();
        if (p.isIdentAt(0, "FILE")) {
          p.advance();
        }
        p.advance(); // STATUS
        if (seenFileStatus) {
          p.diagnostics.error(statusTok.span(), "Duplicate FILE STATUS clause in SELECT entry");
        }
        seenFileStatus = true;
        p.match(TokenType.IS);
        if (p.at(TokenType.IDENT)
            && !p.isDivisionStart()
            && !p.isDataSectionStart()
            && !p.isEndProgramStart()) {
          fileStatus = p.exprParser.parseIdentifierRef();
        } else {
          p.diagnostics.error(
              p.peek().span(),
              "Expected data item name after 'FILE STATUS', found "
                  + Parser.describeFound(p.peek()));
          valid = false;
        }
      } else {
        Token bad = p.advance();
        p.diagnostics.error(
            bad.span(), "Unexpected " + Parser.describeFound(bad) + " in SELECT entry");
        valid = false;
      }
      if (p.pos == before && !p.at(TokenType.EOF)) {
        p.advance();
      }
    }

    SourceSpan endSpan = p.previous().span();
    if (p.at(TokenType.PERIOD)) {
      endSpan = p.advance().span();
    } else {
      p.diagnostics.error(
          p.peek().span(),
          "Expected '.' after SELECT entry for '"
              + fileNameTok.lexeme()
              + "', found "
              + Parser.describeFound(p.peek()));
    }

    if (!seenAssign || assignTarget == null || assignSpan == null) {
      if (!seenAssign) {
        p.diagnostics.error(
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
        Parser.span(selectTok.span(), endSpan));
  }

  private void recoverSelectEntry() {
    while (!p.at(TokenType.EOF)
        && !p.isDivisionOrEndProgramStart()
        && !p.at(TokenType.CONFIGURATION)
        && !p.at(TokenType.INPUT_OUTPUT)
        && !p.isDataSectionStart()
        && !p.isIdentAt(0, "SELECT")) {
      if (p.at(TokenType.PERIOD)) {
        p.advance();
        return;
      }
      p.advance();
    }
  }
}
