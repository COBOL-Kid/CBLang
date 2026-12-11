package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record Program(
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
  public Program {
    Objects.requireNonNull(programId, "programId");
    Objects.requireNonNull(programIdSpan, "programIdSpan");
    Objects.requireNonNull(repositoryEntries, "repositoryEntries");
    Objects.requireNonNull(fileControls, "fileControls");
    Objects.requireNonNull(fileDescriptions, "fileDescriptions");
    Objects.requireNonNull(workingStorage, "workingStorage");
    Objects.requireNonNull(statements, "statements");
    Objects.requireNonNull(paragraphs, "paragraphs");
    Objects.requireNonNull(sections, "sections");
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
}
