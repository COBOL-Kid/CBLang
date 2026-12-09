package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record FileControlEntry(
    String fileName,
    SourceSpan fileNameSpan,
    String assignTarget,
    boolean assignIsLiteral,
    SourceSpan assignSpan,
    FileOrganization organization,
    IdentifierRef fileStatus,
    SourceSpan span) {
  public FileControlEntry {
    Objects.requireNonNull(fileName, "fileName");
    if (fileName.isBlank()) {
      throw new IllegalArgumentException("fileName must not be blank");
    }
    Objects.requireNonNull(fileNameSpan, "fileNameSpan");
    Objects.requireNonNull(assignTarget, "assignTarget");
    if (!assignIsLiteral && assignTarget.isBlank()) {
      throw new IllegalArgumentException("assignTarget must not be blank when not literal");
    }
    Objects.requireNonNull(assignSpan, "assignSpan");
    Objects.requireNonNull(organization, "organization");
    Objects.requireNonNull(span, "span");
  }

  public FileControlEntry(
      String fileName,
      String assignTarget,
      boolean assignIsLiteral,
      FileOrganization organization,
      IdentifierRef fileStatus,
      SourceSpan span) {
    this(fileName, span, assignTarget, assignIsLiteral, span, organization, fileStatus, span);
  }
}
