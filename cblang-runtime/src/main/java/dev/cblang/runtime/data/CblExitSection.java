package dev.cblang.runtime.data;

/** Stackless singleton control-flow exception raised by COBOL {@code EXIT SECTION}. */
public final class CblExitSection extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public static final CblExitSection INSTANCE = new CblExitSection();

  private CblExitSection() {
    super(null, null, false, false);
  }
}
