package dev.cblang.runtime.call;

import dev.cblang.runtime.data.CblControlFlowSignal;
import java.io.Serial;

/**
 * Stackless singleton control-flow exception raised by COBOL {@code EXIT PROGRAM} and subprogram
 * {@code GOBACK}.
 */
public final class CblExitProgram extends CblControlFlowSignal {
  @Serial private static final long serialVersionUID = 1L;
  public static final CblExitProgram INSTANCE = new CblExitProgram();

  private CblExitProgram() {}
}
