package dev.cblang.semantic;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record ResolvedIndexName(
    String cobolName,
    String javaFieldName,
    ResolvedDataItem tableItem,
    int elementStride,
    int maxTimes,
    SourceSpan span) {
  public ResolvedIndexName {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(javaFieldName, "javaFieldName");
    Objects.requireNonNull(tableItem, "tableItem");
    Objects.requireNonNull(span, "span");
  }
}
