package dev.cblang.ast;

/** Passing mode for an argument in a COBOL {@code CALL ... USING} statement. */
public enum CallArgMode {
  REFERENCE,
  CONTENT,
  VALUE
}
