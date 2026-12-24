package dev.cblang.ast;

/**
 * Optional attributes declared on {@code PROGRAM-ID} ({@code INITIAL}, {@code RECURSIVE}, {@code
 * COMMON}).
 */
public record ProgramAttributes(boolean initial, boolean recursive, boolean common) {
  public static final ProgramAttributes DEFAULT = new ProgramAttributes(false, false, false);
}
