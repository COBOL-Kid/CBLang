package dev.cblang.runtime.data;

/** Stackless singleton control-flow exception raised by COBOL {@code STOP RUN}. */
public final class CblStopRun extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public static final CblStopRun INSTANCE = new CblStopRun();

  private CblStopRun() {
    super(null, null, false, false);
  }
}
