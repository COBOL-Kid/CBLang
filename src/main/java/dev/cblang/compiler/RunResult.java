package dev.cblang.compiler;

import java.util.Objects;

public record RunResult(int exitCode, String stdout, String stderr) {
    public RunResult {
        Objects.requireNonNull(stdout, "stdout");
        Objects.requireNonNull(stderr, "stderr");
    }
}
