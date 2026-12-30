package dev.cblang.runtime.call;

import java.io.Serial;

/**
 * Unrecoverable runtime error raised during COBOL {@code CALL} resolution, lifecycle, or {@code
 * CANCEL}.
 */
public final class CblCallException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private volatile boolean postEntry;

  public CblCallException(String message) {
    super(message);
  }

  public CblCallException(String message, Throwable cause) {
    super(message, cause);
  }

  public boolean isPostEntry() {
    return postEntry;
  }

  public CblCallException markPostEntry() {
    this.postEntry = true;
    return this;
  }
}
