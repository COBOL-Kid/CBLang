package dev.cblang.semantic;

import dev.cblang.ast.FileOrganization;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ResolvedFile(
    String cobolName,
    String javaFieldName,
    FileOrganization organization,
    ResolvedAssign assign,
    RecordBuffer recordBuffer,
    List<ResolvedDataItem> records,
    ResolvedDataItem fileStatus,
    SourceSpan span) {
  public ResolvedFile {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(javaFieldName, "javaFieldName");
    Objects.requireNonNull(organization, "organization");
    Objects.requireNonNull(assign, "assign");
    Objects.requireNonNull(recordBuffer, "recordBuffer");
    Objects.requireNonNull(records, "records");
    Objects.requireNonNull(span, "span");
    records = List.copyOf(records);
  }

  public int recordLength() {
    return recordBuffer.byteLength();
  }
}
