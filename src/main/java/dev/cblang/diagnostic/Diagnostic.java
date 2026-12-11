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
    StringBuilder sb = new StringBuilder();
    sb.append(position.sourceName())
        .append(':')
        .append(position.line())
        .append(':')
        .append(position.column());
    SourcePosition parent = position.includedFrom();
    if (parent != null) {
      sb.append(" (included from ")
          .append(parent.sourceName())
          .append(':')
          .append(parent.line())
          .append(':')
          .append(parent.column());
      parent = parent.includedFrom();
      while (parent != null) {
        sb.append(", included from ")
            .append(parent.sourceName())
            .append(':')
            .append(parent.line())
            .append(':')
            .append(parent.column());
        parent = parent.includedFrom();
      }
      sb.append(')');
    }
    sb.append(": ").append(level).append(": ").append(message);
    return sb.toString();
  }
}
