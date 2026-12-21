package dev.cblang.runtime.data;

import java.io.Serial;

/**
 * Stackless runtime signal hierarchy used for COBOL non-local control flow ({@code STOP RUN},
 * {@code EXIT SECTION}, and future {@code EXIT PROGRAM}).
 */
public abstract class CblControlFlowSignal extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  protected CblControlFlowSignal() {
    super(null, null, false, false);
  }
}
