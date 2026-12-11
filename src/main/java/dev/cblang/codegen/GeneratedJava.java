package dev.cblang.codegen;

import java.util.Objects;

public record GeneratedJava(String packageName, String className, String sourceCode) {
  public GeneratedJava(String className, String sourceCode) {
    this("", className, sourceCode);
  }

  public GeneratedJava {
    Objects.requireNonNull(packageName, "packageName");
    Objects.requireNonNull(className, "className");
    if (className.isBlank()) {
      throw new IllegalArgumentException("className must not be blank");
    }
    Objects.requireNonNull(sourceCode, "sourceCode");
  }

  public String fqcn() {
    return packageName.isEmpty() ? className : packageName + "." + className;
  }

  public String relativeJavaPath() {
    return packageName.isEmpty()
        ? className + ".java"
        : packageName.replace('.', '/') + "/" + className + ".java";
  }
}
