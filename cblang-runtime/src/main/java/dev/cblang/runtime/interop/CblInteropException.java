package dev.cblang.runtime.interop;

/** Unchecked exception wrapping checked Java exceptions thrown during COBOL {@code INVOKE}. */
public class CblInteropException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public CblInteropException(String message) {
    super(message);
  }

  public CblInteropException(Throwable cause) {
    super(cause);
  }

  public CblInteropException(String message, Throwable cause) {
    super(message, cause);
  }
}
