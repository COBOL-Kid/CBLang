package dev.cblang.diagnostic;

import java.util.Objects;

public record Diagnostic(Severity severity, SourcePosition position, String message) {
  public Diagnostic {
    Objects.requireNonNull(severity, "severity");
    Objects.requireNonNull(position, "position");
    Objects.requireNonNull(message, "message");
  }

  public String format() {
    String level =
        switch (severity) {
          case ERROR -> "error";
          case WARNING -> "warning";
        };
    return position.sourceName()
        + ":"
        + position.line()
        + ":"
        + position.column()
        + ": "
        + level
        + ": "
        + message;
  }
}
