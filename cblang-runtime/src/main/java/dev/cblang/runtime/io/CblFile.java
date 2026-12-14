package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.WeakHashMap;

/**
 * High-level COBOL file handle used by generated programs. Resolves DD-name/path targets via {@link
 * CblRuntimeContext} and dispatches I/O through the active {@link CblFileBackend} SPI provider.
 */
public final class CblFile {
  private static final Map<ClassLoader, Map<String, CblFileBackend>> BACKEND_CACHE =
      new WeakHashMap<>();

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
    String key = name.toLowerCase(Locale.ROOT);
    ClassLoader ownLoader = CblFile.class.getClassLoader();
    CblFileBackend ownBackend = lookupCachedBackend(ownLoader, key, false);
    if (ownBackend != null) {
      return ownBackend;
    }
    ClassLoader tccl = Thread.currentThread().getContextClassLoader();
    if (tccl != null && tccl != ownLoader) {
      CblFileBackend tcclBackend = lookupCachedBackend(tccl, key, true);
      if (tcclBackend != null) {
        return tcclBackend;
      }
    }
    throw new IllegalStateException("No CblFileBackend registered for name: '" + name + "'");
  }

  private static CblFileBackend lookupCachedBackend(
      ClassLoader loader, String lowerName, boolean ignoreConfigError) {
    synchronized (BACKEND_CACHE) {
      Map<String, CblFileBackend> map = BACKEND_CACHE.get(loader);
      if (map == null) {
        map = new LinkedHashMap<>();
        try {
          for (CblFileBackend candidate : ServiceLoader.load(CblFileBackend.class, loader)) {
            String cname = candidate.name();
            if (cname != null) {
              map.putIfAbsent(cname.toLowerCase(Locale.ROOT), candidate);
            }
          }
        } catch (java.util.ServiceConfigurationError e) {
          if (!ignoreConfigError) {
            throw e;
          }
        }
        BACKEND_CACHE.put(loader, map);
      }
      return map.get(lowerName);
    }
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
    CblFileBackend.OpenResult result =
        backend.open(spec, openMode, resolvedTarget, target, ddName, context);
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

  public String readPrevious() {
    if (handle == null) {
      return "47";
    }
    return handle.readPrevious(buf);
  }

  public String readRelative(long relKey) {
    if (handle == null) {
      return "47";
    }
    return handle.readRelative(buf, relKey);
  }

  public String readByKey(String keyName) {
    if (handle == null) {
      return "47";
    }
    return handle.readByKey(buf, keyName);
  }

  public String write(int writeLen) {
    return write(writeLen, CblAdvancing.NONE, 1);
  }

  public String write(int writeLen, CblAdvancing advancing, int lines) {
    if (handle == null) {
      return "48";
    }
    return handle.write(buf, writeLen, advancing, lines);
  }

  public String write(int writeLen, int beforeAdv, int afterAdv) {
    if (handle == null) {
      return "48";
    }
    return handle.write(buf, writeLen, beforeAdv, afterAdv);
  }

  public String writeRelative(int writeLen, long relKey) {
    if (handle == null) {
      return "48";
    }
    return handle.writeRelative(buf, writeLen, relKey);
  }

  public String rewrite() {
    if (handle == null) {
      return "49";
    }
    return handle.rewrite(buf);
  }

  public String rewrite(int writeLen) {
    if (handle == null) {
      return "49";
    }
    return handle.rewrite(buf, writeLen);
  }

  public String rewriteRelative(int writeLen, long relKey) {
    if (handle == null) {
      return "49";
    }
    return handle.rewriteRelative(buf, writeLen, relKey);
  }

  public String delete() {
    if (handle == null) {
      return "49";
    }
    return handle.delete(buf);
  }

  public String deleteRelative(long relKey) {
    if (handle == null) {
      return "49";
    }
    return handle.deleteRelative(relKey);
  }

  public String startRelative(long relKey, CblStartOp op) {
    if (handle == null) {
      return "47";
    }
    return handle.startRelative(relKey, op);
  }

  public String startIndexed(String keyName, CblStartOp op) {
    if (handle == null) {
      return "47";
    }
    return handle.startIndexed(buf, keyName, op);
  }

  public int lastReadLength() {
    if (handle == null) {
      return 0;
    }
    int len = handle.lastReadLength();
    return len >= 0 ? len : spec.recordLength();
  }

  public long lastRelativeKey() {
    if (handle == null || handle instanceof OptionalEmptyHandle) {
      return 0L;
    }
    long key = handle.lastRelativeKey();
    if (key <= 0L && spec.organization() == CblFileSpec.Organization.RELATIVE) {
      if (handle instanceof LocalRelativeHandle) {
        return 0L;
      }
      throw new IllegalStateException(
          "CblFileHandle for RELATIVE file did not report a valid lastRelativeKey()");
    }
    return Math.max(0L, key);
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
