package dev.cblang.semantic;

import java.util.Objects;

public record RecordBuffer(String javaFieldName, int byteLength, String rootCobolName) {
  public RecordBuffer {
    Objects.requireNonNull(javaFieldName, "javaFieldName");
    if (javaFieldName.isBlank()) {
      throw new IllegalArgumentException("javaFieldName must not be blank");
    }
    if (byteLength < 0) {
      throw new IllegalArgumentException("byteLength must be >= 0");
    }
    Objects.requireNonNull(rootCobolName, "rootCobolName");
  }
}
