package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record Program(
    String programId,
    SourceSpan programIdSpan,
    ProgramAttributes attributes,
    SpecialNames specialNames,
    List<RepositoryEntry> repositoryEntries,
    List<FileControlEntry> fileControls,
    List<FileDescription> fileDescriptions,
    List<DataItem> workingStorage,
    List<DataItem> localStorage,
    List<DataItem> linkageSection,
    List<UsingParam> usingParams,
    IdentifierRef returningItem,
    List<Statement> statements,
    List<Paragraph> paragraphs,
    List<ProcedureSection> sections,
    List<Program> nestedPrograms,
    SourceSpan span) {
  public Program {
    Objects.requireNonNull(programId, "programId");
    Objects.requireNonNull(programIdSpan, "programIdSpan");
    attributes = attributes != null ? attributes : ProgramAttributes.DEFAULT;
    specialNames = specialNames != null ? specialNames : SpecialNames.EMPTY;
    Objects.requireNonNull(repositoryEntries, "repositoryEntries");
    Objects.requireNonNull(fileControls, "fileControls");
    Objects.requireNonNull(fileDescriptions, "fileDescriptions");
    Objects.requireNonNull(workingStorage, "workingStorage");
    localStorage = localStorage != null ? List.copyOf(localStorage) : List.of();
    linkageSection = linkageSection != null ? List.copyOf(linkageSection) : List.of();
    usingParams = usingParams != null ? List.copyOf(usingParams) : List.of();
    Objects.requireNonNull(statements, "statements");
    Objects.requireNonNull(paragraphs, "paragraphs");
    Objects.requireNonNull(sections, "sections");
    nestedPrograms = nestedPrograms != null ? List.copyOf(nestedPrograms) : List.of();
    Objects.requireNonNull(span, "span");
    repositoryEntries = List.copyOf(repositoryEntries);
    fileControls = List.copyOf(fileControls);
    fileDescriptions = List.copyOf(fileDescriptions);
    workingStorage = List.copyOf(workingStorage);
    statements = List.copyOf(statements);
    paragraphs = List.copyOf(paragraphs);
    sections = List.copyOf(sections);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      ProgramAttributes attributes,
      SpecialNames specialNames,
      List<RepositoryEntry> repositoryEntries,
      List<FileControlEntry> fileControls,
      List<FileDescription> fileDescriptions,
      List<DataItem> workingStorage,
      List<DataItem> localStorage,
      List<DataItem> linkageSection,
      List<UsingParam> usingParams,
      IdentifierRef returningItem,
      List<Statement> statements,
      List<Paragraph> paragraphs,
      List<ProcedureSection> sections,
      SourceSpan span) {
    this(
        programId,
        programIdSpan,
        attributes,
        specialNames,
        repositoryEntries,
        fileControls,
        fileDescriptions,
        workingStorage,
        localStorage,
        linkageSection,
        usingParams,
        returningItem,
        statements,
        paragraphs,
        sections,
        List.of(),
        span);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      SpecialNames specialNames,
      List<RepositoryEntry> repositoryEntries,
      List<FileControlEntry> fileControls,
      List<FileDescription> fileDescriptions,
      List<DataItem> workingStorage,
      List<Statement> statements,
      List<Paragraph> paragraphs,
      List<ProcedureSection> sections,
      SourceSpan span) {
    this(
        programId,
        programIdSpan,
        ProgramAttributes.DEFAULT,
        specialNames,
        repositoryEntries,
        fileControls,
        fileDescriptions,
        workingStorage,
        List.of(),
        List.of(),
        List.of(),
        null,
        statements,
        paragraphs,
        sections,
        List.of(),
        span);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      List<RepositoryEntry> repositoryEntries,
      List<FileControlEntry> fileControls,
      List<FileDescription> fileDescriptions,
      List<DataItem> workingStorage,
      List<Statement> statements,
      List<Paragraph> paragraphs,
      List<ProcedureSection> sections,
      SourceSpan span) {
    this(
        programId,
        programIdSpan,
        SpecialNames.EMPTY,
        repositoryEntries,
        fileControls,
        fileDescriptions,
        workingStorage,
        statements,
        paragraphs,
        sections,
        span);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      List<FileControlEntry> fileControls,
      List<FileDescription> fileDescriptions,
      List<DataItem> workingStorage,
      List<Statement> statements,
      List<Paragraph> paragraphs,
      List<ProcedureSection> sections,
      SourceSpan span) {
    this(
        programId,
        programIdSpan,
        SpecialNames.EMPTY,
        List.of(),
        fileControls,
        fileDescriptions,
        workingStorage,
        statements,
        paragraphs,
        sections,
        span);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      List<DataItem> workingStorage,
      List<Statement> statements,
      List<Paragraph> paragraphs,
      List<ProcedureSection> sections,
      SourceSpan span) {
    this(
        programId,
        programIdSpan,
        List.of(),
        List.of(),
        List.of(),
        workingStorage,
        statements,
        paragraphs,
        sections,
        span);
  }

  public Program(
      String programId,
      SourceSpan programIdSpan,
      List<DataItem> workingStorage,
      List<Statement> statements,
      SourceSpan span) {
    this(programId, programIdSpan, workingStorage, statements, List.of(), List.of(), span);
  }

  public boolean hasProcedures() {
    return !paragraphs.isEmpty() || !sections.isEmpty();
  }

  public boolean hasFiles() {
    return !fileControls.isEmpty() || !fileDescriptions.isEmpty();
  }

  public boolean hasSubprogramFeatures() {
    return attributes.initial()
        || attributes.recursive()
        || !localStorage.isEmpty()
        || !linkageSection.isEmpty()
        || !usingParams.isEmpty()
        || returningItem != null
        || containsExitProgram(statements)
        || paragraphs.stream().anyMatch(p -> containsExitProgram(p.statements()))
        || sections.stream()
            .anyMatch(sec ->
                containsExitProgram(sec.leadingStatements())
                    || sec.paragraphs().stream()
                        .anyMatch(p -> containsExitProgram(p.statements())));
  }

  private static boolean containsExitProgram(List<Statement> stmts) {
    for (Statement s : stmts) {
      if (switch (s) {
        case ExitStmt exit -> exit.kind() == ExitKind.PROGRAM;
        case IfStmt ifStmt ->
            containsExitProgram(ifStmt.thenBranch()) || containsExitProgram(ifStmt.elseBranch());
        case PerformStmt perf -> perf.isInline() && containsExitProgram(perf.inlineBody());
        case EvaluateStmt evalStmt ->
            evalStmt.whenBranches().stream().anyMatch(b -> containsExitProgram(b.body()))
                || containsExitProgram(evalStmt.whenOther());
        case AddStmt add ->
            containsExitProgram(add.onSizeError()) || containsExitProgram(add.notOnSizeError());
        case SubtractStmt sub ->
            containsExitProgram(sub.onSizeError()) || containsExitProgram(sub.notOnSizeError());
        case MultiplyStmt mul ->
            containsExitProgram(mul.onSizeError()) || containsExitProgram(mul.notOnSizeError());
        case DivideStmt div ->
            containsExitProgram(div.onSizeError()) || containsExitProgram(div.notOnSizeError());
        case ComputeStmt comp ->
            containsExitProgram(comp.onSizeError()) || containsExitProgram(comp.notOnSizeError());
        case ReadStmt read ->
            containsExitProgram(read.atEnd())
                || containsExitProgram(read.notAtEnd())
                || containsExitProgram(read.invalidKey())
                || containsExitProgram(read.notInvalidKey());
        case WriteStmt write ->
            containsExitProgram(write.invalidKey()) || containsExitProgram(write.notInvalidKey());
        case RewriteStmt rewrite ->
            containsExitProgram(rewrite.invalidKey())
                || containsExitProgram(rewrite.notInvalidKey());
        case StartStmt start ->
            containsExitProgram(start.invalidKey()) || containsExitProgram(start.notInvalidKey());
        case DeleteStmt del ->
            containsExitProgram(del.invalidKey()) || containsExitProgram(del.notInvalidKey());
        case SearchStmt search ->
            containsExitProgram(search.atEnd())
                || search.whenClauses().stream()
                    .anyMatch(wc -> containsExitProgram(wc.statements()));
        case StringStmt str ->
            containsExitProgram(str.onOverflow()) || containsExitProgram(str.notOnOverflow());
        case UnstringStmt unstr ->
            containsExitProgram(unstr.onOverflow()) || containsExitProgram(unstr.notOnOverflow());
        case InvokeStmt inv ->
            containsExitProgram(inv.onException()) || containsExitProgram(inv.notOnException());
        case CallStmt call ->
            containsExitProgram(call.onException()) || containsExitProgram(call.notOnException());
        default -> false;
      }) {
        return true;
      }
    }
    return false;
  }
}
