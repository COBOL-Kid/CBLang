package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record FileControlEntry(
    String fileName,
    SourceSpan fileNameSpan,
    boolean optional,
    String assignTarget,
    boolean assignIsLiteral,
    SourceSpan assignSpan,
    FileOrganization organization,
    FileAccessMode accessMode,
    IdentifierRef relativeKey,
    IdentifierRef recordKey,
    List<AlternateKeySpec> alternateKeys,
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
    accessMode = accessMode != null ? accessMode : FileAccessMode.SEQUENTIAL;
    alternateKeys = alternateKeys != null ? List.copyOf(alternateKeys) : List.of();
    Objects.requireNonNull(span, "span");
  }

  public FileControlEntry(
      String fileName,
      SourceSpan fileNameSpan,
      String assignTarget,
      boolean assignIsLiteral,
      SourceSpan assignSpan,
      FileOrganization organization,
      IdentifierRef fileStatus,
      SourceSpan span) {
    this(
        fileName,
        fileNameSpan,
        false,
        assignTarget,
        assignIsLiteral,
        assignSpan,
        organization,
        FileAccessMode.SEQUENTIAL,
        null,
        null,
        List.of(),
        fileStatus,
        span);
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
