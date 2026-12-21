package dev.cblang.runtime.io;

/** Carriage-control positioning mode for COBOL {@code WRITE ... ADVANCING} statements. */
public enum CblAdvancing {
  NONE,
  BEFORE_LINES,
  AFTER_LINES,
  BEFORE_PAGE,
  AFTER_PAGE
}
