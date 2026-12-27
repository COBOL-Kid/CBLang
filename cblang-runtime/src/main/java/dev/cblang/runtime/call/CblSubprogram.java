package dev.cblang.runtime.call;

/** Common runtime interface implemented by compiled COBOL subprograms. */
public interface CblSubprogram {
  /** Canonical {@code PROGRAM-ID} name. */
  String programId();

  /**
   * Invokes the subprogram with the given arguments and returning flag.
   *
   * <p>{@code args} contains the {@code USING} arguments at indices {@code 0..usingCount-1}, plus
   * optionally one trailing {@link CblArg.Reference} slot at {@code args[usingCount]} when {@code
   * hasReturning == true} for a COBOL caller's non-object-reference {@code RETURNING} receiver
   * buffer.
   *
   * <p>Implementations that return a value ({@code hasReturning == true}) must catch {@link
   * CblExitProgram} internally and return the value; an uncaught {@link CblExitProgram} unwinding
   * into {@link CblProgramRegistry} yields {@code null}.
   */
  Object invoke(CblArg[] args, boolean hasReturning);

  /**
   * Returns {@code true} when declared {@code IS INITIAL}.
   *
   * <p>Mutually exclusive with {@link #isRecursive()}: a subprogram must not return {@code true}
   * for both {@code isInitial()} and {@code isRecursive()}.
   */
  default boolean isInitial() {
    return false;
  }

  /**
   * Returns {@code true} when declared {@code IS RECURSIVE}.
   *
   * <p>Mutually exclusive with {@link #isInitial()}: a subprogram must not return {@code true} for
   * both {@code isInitial()} and {@code isRecursive()}.
   */
  default boolean isRecursive() {
    return false;
  }

  /** Closes all open internal files owned by this subprogram instance. */
  default void closeFiles() {}
}
