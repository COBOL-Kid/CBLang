package dev.cblang.runtime.interop;

import java.io.Serial;

/** Unchecked exception wrapping checked Java exceptions thrown during COBOL {@code INVOKE}. */
public class CblInteropException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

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
