package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record FileDescription(
    String fileName,
    SourceSpan fileNameSpan,
    List<DataItem> records,
    RecordVaryingClause recordVarying,
    boolean global,
    SourceSpan span) {
  public FileDescription {
    Objects.requireNonNull(fileName, "fileName");
    if (fileName.isBlank()) {
      throw new IllegalArgumentException("fileName must not be blank");
    }
    Objects.requireNonNull(fileNameSpan, "fileNameSpan");
    Objects.requireNonNull(records, "records");
    Objects.requireNonNull(span, "span");
    records = List.copyOf(records);
  }

  public FileDescription(
      String fileName,
      SourceSpan fileNameSpan,
      List<DataItem> records,
      RecordVaryingClause recordVarying,
      SourceSpan span) {
    this(fileName, fileNameSpan, records, recordVarying, false, span);
  }

  public FileDescription(
      String fileName, SourceSpan fileNameSpan, List<DataItem> records, SourceSpan span) {
    this(fileName, fileNameSpan, records, null, false, span);
  }

  public FileDescription(String fileName, List<DataItem> records, SourceSpan span) {
    this(fileName, span, records, null, false, span);
  }
}
