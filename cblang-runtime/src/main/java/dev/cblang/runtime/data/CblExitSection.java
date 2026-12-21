package dev.cblang.runtime.data;

import java.io.Serial;

/** Stackless control-flow exception raised by COBOL {@code EXIT SECTION}. */
public final class CblExitSection extends CblControlFlowSignal {
  @Serial private static final long serialVersionUID = 1L;
  private static final int CACHE_SIZE = 64;
  private static final CblExitSection[] CACHE = new CblExitSection[CACHE_SIZE];

  static {
    for (int i = 0; i < CACHE_SIZE; i++) {
      CACHE[i] = new CblExitSection(i);
    }
  }

  public static final CblExitSection INSTANCE = forSection(-1);

  private final int sectionIndex;

  private CblExitSection(int sectionIndex) {
    this.sectionIndex = sectionIndex;
  }

  public int sectionIndex() {
    return sectionIndex;
  }

  public static CblExitSection forSection(int sectionIndex) {
    if (sectionIndex >= 0 && sectionIndex < CACHE_SIZE) {
      return CACHE[sectionIndex];
    }
    if (sectionIndex == -1 && INSTANCE != null) {
      return INSTANCE;
    }
    return new CblExitSection(sectionIndex);
  }
}
