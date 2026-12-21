package dev.cblang.runtime.data;

import java.io.Serial;

/** Stackless singleton control-flow exception raised by COBOL {@code STOP RUN}. */
public final class CblStopRun extends CblControlFlowSignal {
  @Serial private static final long serialVersionUID = 1L;
  public static final CblStopRun INSTANCE = new CblStopRun();

  private CblStopRun() {}
}
