package dev.cblang.runtime.data;

/**
 * Stackless runtime signal hierarchy used for COBOL non-local control flow ({@code STOP RUN},
 * {@code EXIT SECTION}, and future {@code EXIT PROGRAM}).
 */
public abstract class CblControlFlowSignal extends RuntimeException {
  private static final long serialVersionUID = 1L;

  protected CblControlFlowSignal() {
    super(null, null, false, false);
  }
}
