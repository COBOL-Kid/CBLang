package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * High-level COBOL file handle used by generated programs. Resolves DD-name/path targets via {@link
 * CblRuntimeContext} and dispatches I/O through the active {@link CblFileBackend} SPI provider.
 */
public final class CblFile {
  private static final int MAX_SERVICE_ERRORS = 1_000;
  private static final CblFileBackend DEFAULT_LOCAL_BACKEND = new LocalFileBackend();
  private static final Object CACHE_LOCK = new Object();
  private static Map<String, CblFileBackend> ownLoaderBackends;
  // Store WeakReference<Class<...>> so values never hold a strong reference back to the ClassLoader
  // key (preventing WeakHashMap ClassLoader leaks for custom TCCLs).
  private static final Map<ClassLoader, Map<String, WeakReference<Class<? extends CblFileBackend>>>>
      TCCL_BACKEND_CLASSES = new WeakHashMap<>();
  private static final ThreadLocal<CblFileBackend> PENDING_BACKEND = new ThreadLocal<>();
  private static final ClassValue<CblFileBackend> TCCL_BACKEND_INSTANCES =
      new ClassValue<>() {
        @Override
        protected CblFileBackend computeValue(Class<?> type) {
          CblFileBackend pending = PENDING_BACKEND.get();
          if (type.isInstance(pending)) {
            return pending;
          }
          try {
            return (CblFileBackend) type.getDeclaredConstructor().newInstance();
          } catch (ReflectiveOperationException e) {
            return null;
          }
        }
      };

  private final CblRuntimeContext context;
  private final CblFileSpec spec;
  private final byte[] buf;
  private CblFileHandle handle;
  private CblOpenMode openMode;
  private boolean hasCompletedRelativeIo;
  private boolean sequentialReadAuthorized;
  private byte[] boundedReadBuffer;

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
    CblFileBackend ownBackend = lookupOwnLoaderBackend(ownLoader, key);
    if (ownBackend != null) {
      return ownBackend;
    }
    ClassLoader tccl = Thread.currentThread().getContextClassLoader();
    if (tccl != null && tccl != ownLoader) {
      CblFileBackend tcclBackend = lookupTcclBackend(tccl, key);
      if (tcclBackend != null) {
        return tcclBackend;
      }
    }
    throw new IllegalStateException("No CblFileBackend registered for name: '" + name + "'");
  }

  private static CblFileBackend lookupOwnLoaderBackend(ClassLoader ownLoader, String lowerName) {
    synchronized (CACHE_LOCK) {
      if (ownLoaderBackends != null) {
        return ownLoaderBackends.get(lowerName);
      }
    }
    Map<String, CblFileBackend> map = new LinkedHashMap<>();
    boolean complete =
        discoverBackends(
            ownLoader,
            candidate -> {
              String cname = candidate.name();
              if (cname != null) {
                map.putIfAbsent(cname.toLowerCase(Locale.ROOT), candidate);
              }
            });
    map.putIfAbsent(LocalFileBackend.NAME, DEFAULT_LOCAL_BACKEND);
    if (complete) {
      synchronized (CACHE_LOCK) {
        if (ownLoaderBackends == null) {
          ownLoaderBackends = map;
        }
        return ownLoaderBackends.get(lowerName);
      }
    }
    return map.get(lowerName);
  }

  private static CblFileBackend lookupTcclBackend(ClassLoader loader, String lowerName) {
    Class<? extends CblFileBackend> cachedClass = null;
    synchronized (CACHE_LOCK) {
      Map<String, WeakReference<Class<? extends CblFileBackend>>> map =
          TCCL_BACKEND_CLASSES.get(loader);
      if (map != null) {
        WeakReference<Class<? extends CblFileBackend>> ref = map.get(lowerName);
        if (ref == null) {
          return null;
        }
        cachedClass = ref.get();
      }
    }
    if (cachedClass != null) {
      CblFileBackend cached = TCCL_BACKEND_INSTANCES.get(cachedClass);
      if (cached != null) {
        return cached;
      }
      TCCL_BACKEND_INSTANCES.remove(cachedClass);
    }

    Map<String, WeakReference<Class<? extends CblFileBackend>>> discovered = new LinkedHashMap<>();
    CblFileBackend[] matched = new CblFileBackend[1];
    boolean complete =
        discoverBackends(
            loader,
            candidate -> {
              String cname = candidate.name();
              if (cname != null) {
                String norm = cname.toLowerCase(Locale.ROOT);
                if (!discovered.containsKey(norm)) {
                  CblFileBackend singleton = cacheBackendInstance(candidate);
                  discovered.put(norm, new WeakReference<>(candidate.getClass()));
                  if (matched[0] == null && norm.equals(lowerName)) {
                    matched[0] = singleton;
                  }
                }
              }
            });
    if (complete) {
      synchronized (CACHE_LOCK) {
        TCCL_BACKEND_CLASSES.put(loader, discovered);
      }
    }
    return matched[0];
  }

  static boolean discoverBackends(ClassLoader loader, Consumer<CblFileBackend> consumer) {
    boolean complete = true;
    Iterator<CblFileBackend> it;
    try {
      it = ServiceLoader.load(CblFileBackend.class, loader).iterator();
    } catch (ServiceConfigurationError | LinkageError | RuntimeException ignored) {
      return false;
    }
    int consecutiveErrors = 0;
    String lastError = null;
    while (true) {
      boolean hasNext;
      try {
        hasNext = it.hasNext();
      } catch (ServiceConfigurationError | LinkageError | RuntimeException e) {
        complete = false;
        String msg = e.getClass().getName() + ":" + e.getMessage();
        if (++consecutiveErrors > MAX_SERVICE_ERRORS || msg.equals(lastError)) {
          break;
        }
        lastError = msg;
        continue;
      }
      if (!hasNext) {
        break;
      }
      CblFileBackend candidate;
      try {
        candidate = it.next();
      } catch (ServiceConfigurationError | LinkageError | RuntimeException e) {
        complete = false;
        String msg = e.getClass().getName() + ":" + e.getMessage();
        if (++consecutiveErrors > MAX_SERVICE_ERRORS || msg.equals(lastError)) {
          break;
        }
        lastError = msg;
        continue;
      }
      consecutiveErrors = 0;
      lastError = null;
      if (candidate != null) {
        try {
          consumer.accept(candidate);
        } catch (ServiceConfigurationError | LinkageError | RuntimeException ignored) {
          complete = false;
        }
      }
    }
    return complete;
  }

  private static CblFileBackend cacheBackendInstance(CblFileBackend candidate) {
    PENDING_BACKEND.set(candidate);
    try {
      CblFileBackend instance = TCCL_BACKEND_INSTANCES.get(candidate.getClass());
      return instance != null ? instance : candidate;
    } finally {
      PENDING_BACKEND.remove();
    }
  }

  public String open(CblOpenMode openMode, String target, boolean ddName) {
    return openTarget(openMode, target, ddName, false);
  }

  /**
   * Opens a file using a COBOL literal {@code ASSIGN TO} path, preserving surrounding spaces on
   * nonblank paths while rejecting blank targets and bypassing DD-name resolution.
   */
  public String openLiteral(CblOpenMode openMode, String target) {
    return openTarget(openMode, target, false, true);
  }

  private String openTarget(
      CblOpenMode openMode, String target, boolean ddName, boolean preserveLiteralSpaces) {
    if (handle != null) {
      sequentialReadAuthorized = false;
      return "41";
    }
    if (openMode == null || target == null || target.trim().isEmpty()) {
      return "30";
    }
    String resolvedTarget =
        preserveLiteralSpaces ? target : context.resolveFileTarget(target, ddName);
    if (resolvedTarget == null || resolvedTarget.trim().isEmpty()) {
      return "30";
    }
    CblFileBackend backend = resolveBackend(context.fileBackend());
    CblFileBackend.OpenResult result =
        backend.open(spec, openMode, resolvedTarget, target, ddName, context);
    if (result == null || result.status() == null) {
      if (result != null && result.handle() != null) {
        result.handle().closeQuietly();
      }
      return "30";
    }
    String status = result.status();
    if (!status.startsWith("0")) {
      if (result.handle() != null) {
        result.handle().closeQuietly();
      }
      return status;
    }
    if (result.handle() == null) {
      return "30";
    }
    this.handle = result.handle();
    this.openMode = openMode;
    this.hasCompletedRelativeIo = false;
    this.sequentialReadAuthorized = false;
    return status;
  }

  private String recordRelativeIo(String status) {
    if (spec.organization() == CblFileSpec.Organization.RELATIVE
        && status != null
        && status.startsWith("0")) {
      hasCompletedRelativeIo = true;
    }
    return status;
  }

  public String read() {
    return read(Long.MAX_VALUE);
  }

  /** Reads the next relative record, returning status 14 if its key exceeds the declared limit. */
  public String read(long maxRelativeKey) {
    return readSequential(false, maxRelativeKey);
  }

  public String readPrevious() {
    return readPrevious(Long.MAX_VALUE);
  }

  /** Reads the previous relative record, returning status 14 if its key exceeds the limit. */
  public String readPrevious(long maxRelativeKey) {
    return readSequential(true, maxRelativeKey);
  }

  private String readSequential(boolean previous, long maxRelativeKey) {
    if (handle == null) {
      return "47";
    }
    sequentialReadAuthorized = false;
    byte[] readBuffer = buf;
    if (maxRelativeKey != Long.MAX_VALUE) {
      if (boundedReadBuffer == null) {
        boundedReadBuffer = new byte[buf.length];
      }
      readBuffer = boundedReadBuffer;
      System.arraycopy(buf, 0, readBuffer, 0, buf.length);
    }
    String status = previous ? handle.readPrevious(readBuffer) : handle.read(readBuffer);
    if (status != null && status.startsWith("0")) {
      if (readBuffer != buf && checkedRelativeKey() > maxRelativeKey) {
        // The backend advanced its cursor, but this was not a successful COBOL read.
        return "14";
      }
      if (readBuffer != buf) {
        System.arraycopy(readBuffer, 0, buf, 0, buf.length);
      }
      sequentialReadAuthorized = true;
    }
    return recordRelativeIo(status);
  }

  public String readRelative(long relKey) {
    if (handle == null) {
      return "47";
    }
    sequentialReadAuthorized = false;
    return recordRelativeIo(handle.readRelative(buf, relKey));
  }

  public String readByKey(String keyName) {
    if (handle == null) {
      return "47";
    }
    sequentialReadAuthorized = false;
    return handle.readByKey(buf, keyName);
  }

  public String write(int writeLen) {
    return write(writeLen, CblAdvancing.NONE, 1);
  }

  public String writeSequentialRelative(int writeLen, long maxKey) {
    // Only OUTPUT and EXTEND advance a sequential write key. Otherwise let the handle report the
    // mode error.
    if (openMode == CblOpenMode.OUTPUT || openMode == CblOpenMode.EXTEND) {
      boolean exceedsMaxKey =
          handle instanceof LocalRelativeHandle rel
              ? rel.nextSequentialWriteSlot() > maxKey
              : lastRelativeKey() >= maxKey;
      if (exceedsMaxKey) {
        sequentialReadAuthorized = false;
        return "24";
      }
    }
    return write(writeLen);
  }

  public String write(int writeLen, CblAdvancing advancing, int lines) {
    if (handle == null) {
      return "48";
    }
    sequentialReadAuthorized = false;
    return recordRelativeIo(handle.write(buf, writeLen, advancing, lines));
  }

  public String write(int writeLen, int beforeAdv, int afterAdv) {
    if (handle == null) {
      return "48";
    }
    sequentialReadAuthorized = false;
    return recordRelativeIo(handle.write(buf, writeLen, beforeAdv, afterAdv));
  }

  public String writeRelative(int writeLen, long relKey) {
    if (handle == null) {
      return "48";
    }
    sequentialReadAuthorized = false;
    return recordRelativeIo(handle.writeRelative(buf, writeLen, relKey));
  }

  public String rewrite() {
    if (handle == null) {
      return "49";
    }
    if (requiresSequentialReadBeforeRewrite()) {
      if (!sequentialReadAuthorized) {
        return "43";
      }
      sequentialReadAuthorized = false;
    }
    return handle.rewrite(buf);
  }

  public String rewrite(int writeLen) {
    if (handle == null) {
      return "49";
    }
    if (requiresSequentialReadBeforeRewrite()) {
      if (!sequentialReadAuthorized) {
        return "43";
      }
      sequentialReadAuthorized = false;
    }
    return handle.rewrite(buf, writeLen);
  }

  public String rewriteRelative(int writeLen, long relKey) {
    if (handle == null) {
      return "49";
    }
    sequentialReadAuthorized = false;
    return handle.rewriteRelative(buf, writeLen, relKey);
  }

  public String delete() {
    if (handle == null) {
      return "49";
    }
    if (requiresSequentialReadBeforeDelete()) {
      if (!sequentialReadAuthorized) {
        return "43";
      }
      sequentialReadAuthorized = false;
    } else {
      sequentialReadAuthorized = false;
    }
    return handle.delete(buf);
  }

  private boolean requiresSequentialReadBeforeRewrite() {
    return openMode == CblOpenMode.IO && spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL;
  }

  private boolean requiresSequentialReadBeforeDelete() {
    return requiresSequentialReadBeforeRewrite()
        && (spec.organization() == CblFileSpec.Organization.RELATIVE
            || spec.organization() == CblFileSpec.Organization.INDEXED);
  }

  public String deleteRelative(long relKey) {
    if (handle == null) {
      return "49";
    }
    sequentialReadAuthorized = false;
    return handle.deleteRelative(relKey);
  }

  public String startRelative(long relKey, CblStartOp op) {
    if (handle == null) {
      return "47";
    }
    sequentialReadAuthorized = false;
    return handle.startRelative(relKey, op);
  }

  public String startIndexed(String keyName, CblStartOp op) {
    if (handle == null) {
      return "47";
    }
    sequentialReadAuthorized = false;
    return handle.startIndexed(buf, keyName, op);
  }

  public String startIndexed(String keyName, int keyPrefixLength, CblStartOp op) {
    if (handle == null) {
      return "47";
    }
    CblFileSpec.KeySpec ks = spec.resolveKey(keyName);
    String status =
        (ks != null && keyPrefixLength == ks.byteLength())
            ? handle.startIndexed(buf, keyName, op)
            : handle.startIndexed(buf, keyName, keyPrefixLength, op);
    sequentialReadAuthorized = false;
    return status;
  }

  public int lastReadLength() {
    if (handle == null) {
      return 0;
    }
    int len = handle.lastReadLength();
    int effective = len >= 0 ? len : spec.recordLength();
    return spec.isVariableLength() ? Math.min(effective, spec.maxRecordLength()) : effective;
  }

  public long lastRelativeKey() {
    if (handle == null || handle instanceof OptionalEmptyHandle || !hasCompletedRelativeIo) {
      return 0L;
    }
    return checkedRelativeKey();
  }

  private long checkedRelativeKey() {
    long key = handle.lastRelativeKey();
    if (key <= 0L && spec.organization() == CblFileSpec.Organization.RELATIVE) {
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
    openMode = null;
    hasCompletedRelativeIo = false;
    sequentialReadAuthorized = false;
    return active.close();
  }

  public void closeQuietly() {
    if (handle == null) {
      return;
    }
    CblFileHandle active = handle;
    handle = null;
    openMode = null;
    hasCompletedRelativeIo = false;
    sequentialReadAuthorized = false;
    active.closeQuietly();
  }
}
