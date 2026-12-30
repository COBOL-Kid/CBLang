package dev.cblang.runtime.call;

import java.io.Serial;

/**
 * Runtime error raised when COBOL {@code LINKAGE SECTION} argument binding or access is invalid.
 */
public final class CblLinkageException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private volatile boolean postEntry;

  public CblLinkageException(String message) {
    super(message);
  }

  public CblLinkageException(String message, Throwable cause) {
    super(message, cause);
  }

  public boolean isPostEntry() {
    return postEntry;
  }

  public CblLinkageException markPostEntry() {
    this.postEntry = true;
    return this;
  }
}
