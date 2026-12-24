package dev.cblang.runtime.call;

/** Common runtime interface implemented by compiled COBOL subprograms. */
public interface CblSubprogram {
  /** Canonical {@code PROGRAM-ID} name. */
  String programId();

  /**
   * Invokes the subprogram with the given arguments and returning flag.
   *
   * <p>Implementations that return a value ({@code hasReturning == true}) must catch {@link
   * CblExitProgram} internally and return the value; an uncaught {@link CblExitProgram} unwinding
   * into {@link CblProgramRegistry} yields {@code null}.
   */
  Object invoke(CblArg[] args, boolean hasReturning);

  /** Returns {@code true} when declared {@code IS INITIAL}. */
  default boolean isInitial() {
    return false;
  }

  /** Returns {@code true} when declared {@code IS RECURSIVE}. */
  default boolean isRecursive() {
    return false;
  }

  /** Closes all open internal files owned by this subprogram instance. */
  default void closeFiles() {}
}
