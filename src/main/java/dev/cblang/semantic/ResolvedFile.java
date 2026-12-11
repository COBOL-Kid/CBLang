package dev.cblang.semantic;

import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileOrganization;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ResolvedFile(
    String cobolName,
    String javaFieldName,
    FileOrganization organization,
    FileAccessMode accessMode,
    boolean optional,
    ResolvedAssign assign,
    RecordBuffer recordBuffer,
    List<ResolvedDataItem> records,
    ResolvedDataItem fileStatus,
    ResolvedDataItem relativeKey,
    ResolvedFileKey primaryKey,
    List<ResolvedFileKey> alternateKeys,
    int minRecordLength,
    int maxRecordLength,
    ResolvedDataItem varyingDependingOn,
    SourceSpan span) {

  public record ResolvedFileKey(
      ResolvedDataItem item,
      String canonicalName,
      int byteOffset,
      int byteLength,
      boolean withDuplicates) {
    public ResolvedFileKey {
      Objects.requireNonNull(item, "item");
      Objects.requireNonNull(canonicalName, "canonicalName");
      if (byteOffset < 0 || byteLength <= 0) {
        throw new IllegalArgumentException(
            "Invalid key bounds: offset=" + byteOffset + ", length=" + byteLength);
      }
    }
  }

  public ResolvedFile {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(javaFieldName, "javaFieldName");
    Objects.requireNonNull(organization, "organization");
    accessMode = accessMode != null ? accessMode : FileAccessMode.SEQUENTIAL;
    Objects.requireNonNull(assign, "assign");
    Objects.requireNonNull(recordBuffer, "recordBuffer");
    Objects.requireNonNull(records, "records");
    alternateKeys = alternateKeys != null ? List.copyOf(alternateKeys) : List.of();
    Objects.requireNonNull(span, "span");
    records = List.copyOf(records);
  }

  public ResolvedFile(
      String cobolName,
      String javaFieldName,
      FileOrganization organization,
      ResolvedAssign assign,
      RecordBuffer recordBuffer,
      List<ResolvedDataItem> records,
      ResolvedDataItem fileStatus,
      SourceSpan span) {
    this(
        cobolName,
        javaFieldName,
        organization,
        FileAccessMode.SEQUENTIAL,
        false,
        assign,
        recordBuffer,
        records,
        fileStatus,
        null,
        null,
        List.of(),
        0,
        0,
        null,
        span);
  }

  public int recordLength() {
    return recordBuffer.byteLength();
  }

  public boolean isVariableLength() {
    return maxRecordLength > 0;
  }

  public ResolvedFileKey findKey(ResolvedDataItem item) {
    if (item == null) {
      return null;
    }
    if (primaryKey != null && primaryKey.item() == item) {
      return primaryKey;
    }
    for (ResolvedFileKey alt : alternateKeys) {
      if (alt.item() == item) {
        return alt;
      }
    }
    return null;
  }
}
