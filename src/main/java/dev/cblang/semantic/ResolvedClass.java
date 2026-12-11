package dev.cblang.semantic;

import java.util.Objects;

public record ResolvedClass(
    String alias,
    String binaryName,
    String javaSourceTypeName,
    boolean generic,
    boolean isInterface,
    boolean isAbstract) {
  public ResolvedClass {
    Objects.requireNonNull(alias, "alias");
    Objects.requireNonNull(binaryName, "binaryName");
    Objects.requireNonNull(javaSourceTypeName, "javaSourceTypeName");
  }
}
