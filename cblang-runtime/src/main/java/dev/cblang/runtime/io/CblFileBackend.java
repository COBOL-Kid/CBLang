package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;

/**
 * Service Provider Interface (SPI) for pluggable COBOL file I/O backends discovered via {@link
 * java.util.ServiceLoader}.
 */
public interface CblFileBackend {
  /** Backend name referenced by {@code cblang.toml} {@code [runtime].file-backend}. */
  String name();

  /** Opens the file and returns a 2-character COBOL {@code FILE STATUS} and optional handle. */
  OpenResult open(
      CblFileSpec spec, CblOpenMode mode, String resolvedTarget, CblRuntimeContext context);

  record OpenResult(String status, CblFileHandle handle) {
    public static OpenResult ok(CblFileHandle handle) {
      return new OpenResult("00", handle);
    }

    public static OpenResult ok(String status, CblFileHandle handle) {
      return new OpenResult(status, handle);
    }

    public static OpenResult error(String status) {
      return new OpenResult(status, null);
    }
  }
}
