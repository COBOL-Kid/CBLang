package dev.cblang.runtime.data;

import java.io.Serial;

/** Stackless singleton control-flow exception raised by COBOL {@code EXIT SECTION}. */
public final class CblExitSection extends CblControlFlowSignal {
  @Serial private static final long serialVersionUID = 1L;
  public static final CblExitSection INSTANCE = new CblExitSection();

  private CblExitSection() {}
}
