package dev.cblang.codegen;

import java.util.Objects;

public record GeneratedJava(String className, String sourceCode) {
    public GeneratedJava {
        Objects.requireNonNull(className, "className");
        if (className.isBlank()) {
            throw new IllegalArgumentException("className must not be blank");
        }
        Objects.requireNonNull(sourceCode, "sourceCode");
    }
}
