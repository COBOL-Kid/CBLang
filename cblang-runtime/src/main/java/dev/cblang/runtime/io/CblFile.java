package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.util.Objects;
import java.util.ServiceLoader;

/**
 * High-level COBOL file handle used by generated programs. Resolves DD-name/path targets via {@link
 * CblRuntimeContext} and dispatches I/O through the active {@link CblFileBackend} SPI provider.
 */
public final class CblFile {
  private final CblRuntimeContext context;
  private final CblFileSpec spec;
  private final byte[] buf;
  private CblFileHandle handle;

  public CblFile(CblRuntimeContext context, CblFileSpec spec, byte[] buf) {
    this.context = Objects.requireNonNull(context, "context");
    this.spec = Objects.requireNonNull(spec, "spec");
    this.buf = Objects.requireNonNull(buf, "buf");
  }

  public CblFile(CblRuntimeContext context, boolean lineSequential, byte[] buf, int recLen) {
    this(context, CblFileSpec.of(lineSequential, recLen), buf);
  }

  public static CblFileBackend resolveBackend(String backendName) {
    String name =
        (backendName == null || backendName.isBlank())
            ? CblRuntimeContext.DEFAULT_FILE_BACKEND
            : backendName.trim();
    ClassLoader ownLoader = CblFile.class.getClassLoader();
    for (CblFileBackend candidate : ServiceLoader.load(CblFileBackend.class, ownLoader)) {
      if (name.equalsIgnoreCase(candidate.name())) {
        return candidate;
      }
    }
    ClassLoader tccl = Thread.currentThread().getContextClassLoader();
    if (tccl != null && tccl != ownLoader) {
      try {
        for (CblFileBackend candidate : ServiceLoader.load(CblFileBackend.class, tccl)) {
          if (name.equalsIgnoreCase(candidate.name())) {
            return candidate;
          }
        }
      } catch (java.util.ServiceConfigurationError ignored) {
        // Ignore mismatched classloader copies when invoked inside isolated test URLClassLoaders.
      }
    }
    throw new IllegalStateException("No CblFileBackend registered for name: '" + name + "'");
  }

  public String open(CblOpenMode openMode, String target, boolean ddName) {
    if (handle != null) {
      return "41";
    }
    if (openMode == null || target == null || target.trim().isEmpty()) {
      return "30";
    }
    String resolvedTarget = context.resolveFileTarget(target, ddName);
    if (resolvedTarget == null || resolvedTarget.isEmpty()) {
      return "30";
    }
    CblFileBackend backend = resolveBackend(context.fileBackend());
    CblFileBackend.OpenResult result = backend.open(spec, openMode, resolvedTarget, context);
    if (result.handle() != null) {
      this.handle = result.handle();
    }
    return result.status();
  }

  public String read() {
    if (handle == null) {
      return "47";
    }
    return handle.read(buf);
  }

  public String write(int writeLen, int beforeAdv, int afterAdv) {
    if (handle == null) {
      return "48";
    }
    return handle.write(buf, writeLen, beforeAdv, afterAdv);
  }

  public String rewrite() {
    if (handle == null) {
      return "49";
    }
    return handle.rewrite(buf);
  }

  public String close() {
    if (handle == null) {
      return "42";
    }
    CblFileHandle active = handle;
    handle = null;
    return active.close();
  }

  public void closeQuietly() {
    if (handle == null) {
      return;
    }
    CblFileHandle active = handle;
    handle = null;
    active.closeQuietly();
  }
}
