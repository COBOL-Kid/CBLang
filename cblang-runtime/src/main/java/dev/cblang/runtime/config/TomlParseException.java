package dev.cblang.runtime.config;

import java.io.Serial;

/** Thrown when a {@code cblang.toml} document contains invalid syntax or invalid value types. */
public class TomlParseException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  private final int line;

  public TomlParseException(int line, String message) {
    super("Line " + line + ": " + message);
    this.line = line;
  }

  public int line() {
    return line;
  }
}
