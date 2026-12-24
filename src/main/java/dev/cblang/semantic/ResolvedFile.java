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
    boolean global,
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
    this(
        cobolName,
        javaFieldName,
        organization,
        accessMode,
        optional,
        assign,
        recordBuffer,
        records,
        fileStatus,
        relativeKey,
        primaryKey,
        alternateKeys,
        minRecordLength,
        maxRecordLength,
        varyingDependingOn,
        false,
        span);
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

  public ResolvedFileKey findPrefixKey(ResolvedDataItem item) {
    if (item == null
        || item.recordBuffer() != recordBuffer
        || item.byteLength() <= 0
        || !item.dimensions().isEmpty()
        || item.isVariablyLocated()
        || item.hasVariableElementLength()
        || item.isObjectRef()
        || item.isUsageIndex()
        || (item.isGroup() && containsUsageIndexDescendant(item))) {
      return null;
    }
    // Prefer the closest enclosing declared key when multiple keys share the starting offset.
    for (ResolvedDataItem anc = item.parent(); anc != null; anc = anc.parent()) {
      if (primaryKey != null
          && primaryKey.item() == anc
          && item.byteOffset() == primaryKey.byteOffset()
          && item.byteLength() <= primaryKey.byteLength()) {
        return primaryKey;
      }
      for (ResolvedFileKey alt : alternateKeys) {
        if (alt.item() == anc
            && item.byteOffset() == alt.byteOffset()
            && item.byteLength() <= alt.byteLength()) {
          return alt;
        }
      }
    }
    if (primaryKey != null
        && item.byteOffset() == primaryKey.byteOffset()
        && item.byteLength() <= primaryKey.byteLength()) {
      return primaryKey;
    }
    for (ResolvedFileKey alt : alternateKeys) {
      if (item.byteOffset() == alt.byteOffset() && item.byteLength() <= alt.byteLength()) {
        return alt;
      }
    }
    return null;
  }

  private static boolean containsUsageIndexDescendant(ResolvedDataItem item) {
    for (ResolvedDataItem child : item.children()) {
      if (child.isUsageIndex() || containsUsageIndexDescendant(child)) {
        return true;
      }
    }
    return false;
  }
}
