package dev.cblang.runtime.call;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblStopRun;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * Per-run-unit resolver, cache, and lifecycle manager for dynamic COBOL {@code CALL} and {@code
 * CANCEL} operations.
 *
 * <p>Resolution order for external subprograms (tiers 2–6; tier 1 lexical nested scope is resolved
 * at compile time):
 *
 * <ol>
 *   <li>Programmatic registry ({@link CblRuntimeContext.Builder#registerProgram})
 *   <li>Configuration mapping ({@code cblang.toml} {@code [runtime.programs]})
 *   <li>Classpath index ({@code META-INF/cblang/programs})
 *   <li>{@link ServiceLoader} discovery of {@link CblSubprogramProvider}
 *   <li>Same-package PascalCase class-name fallback in the caller's package
 * </ol>
 */
public final class CblProgramRegistry {
  public static final String PROGRAMS_INDEX_RESOURCE = "META-INF/cblang/programs";

  private final CblRuntimeContext context;
  private final Map<String, String> configuredPrograms;
  private final Map<String, Function<CblRuntimeContext, CblSubprogram>> registeredFactories;

  // Tracks active ReflectiveSubprogramAdapter targets on the current thread within this run unit
  // so minimal programs preserve Phase 3's minimal generated surface while unwinding STOP RUN and
  // keeping files open across CALLs without leaking across separate CblRuntimeContext instances.
  private final ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective =
      new ThreadLocal<>();

  private final Object monitor = new Object();
  private final ThreadLocal<Integer> callDepth = new ThreadLocal<>();
  private final Map<String, CblSubprogram> cached = new HashMap<>();
  private final Map<String, Integer> activeCounts = new HashMap<>();
  private final Set<CblSubprogram> activeInstances =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final Map<ClassLoader, Map<String, String>> indexCache = new WeakHashMap<>();
  // Per-registry provider caches avoid touching JVM-global ClassValueMap and prevent strong cycles
  // back to CblRuntimeContext when a provider retains the context passed to resolve(...).
  private final Map<ClassLoader, ProviderLoaderCursor> providerCursors = new IdentityHashMap<>();
  private final Map<Class<?>, CblSubprogramProvider> providerInstances = new HashMap<>();

  public CblProgramRegistry(
      CblRuntimeContext context,
      Map<String, String> configuredPrograms,
      Map<String, Function<CblRuntimeContext, CblSubprogram>> registeredFactories) {
    this.context = Objects.requireNonNull(context, "context must not be null");
    Map<String, String> cfgCopy = new HashMap<>();
    if (configuredPrograms != null) {
      for (Map.Entry<String, String> e : configuredPrograms.entrySet()) {
        if (e.getKey() != null
            && !e.getKey().isBlank()
            && e.getValue() != null
            && !e.getValue().isBlank()) {
          cfgCopy.put(canonicalize(e.getKey()), e.getValue().trim());
        }
      }
    }
    this.configuredPrograms = Collections.unmodifiableMap(cfgCopy);

    Map<String, Function<CblRuntimeContext, CblSubprogram>> regCopy = new HashMap<>();
    if (registeredFactories != null) {
      for (Map.Entry<String, Function<CblRuntimeContext, CblSubprogram>> e :
          registeredFactories.entrySet()) {
        if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null) {
          regCopy.put(canonicalize(e.getKey()), e.getValue());
        }
      }
    }
    this.registeredFactories = Collections.unmodifiableMap(regCopy);
  }

  public static String canonicalize(String programId) {
    if (programId == null) {
      throw new CblCallException("Program name must not be null");
    }
    String trimmed = programId.trim();
    if (trimmed.isEmpty()) {
      throw new CblCallException("Program name must not be blank");
    }
    return trimmed.toUpperCase(Locale.ROOT);
  }

  public Object call(String programId, CblArg[] args, boolean hasReturning) {
    return call(programId, args, hasReturning, null);
  }

  public Object call(String programId, CblArg[] args, boolean hasReturning, Class<?> callerClass) {
    String key = canonicalize(programId);
    CblArg[] safeArgs = args == null ? new CblArg[0] : args;

    CblSubprogram target;
    boolean initialActivation = false;
    boolean needResolve = false;
    synchronized (monitor) {
      CblSubprogram existing = cached.get(key);
      int active = activeCounts.getOrDefault(key, 0);
      if (existing != null) {
        if (!existing.isRecursive() && active > 0) {
          throw new CblCallException("Recursive call to non-RECURSIVE program '" + key + "'");
        }
        target = existing;
        activeCounts.put(key, active + 1);
        activeInstances.add(target);
      } else {
        if (active > 0) {
          throw new CblCallException("Recursive call to non-RECURSIVE program '" + key + "'");
        }
        target = null;
        needResolve = true;
      }
    }

    if (needResolve) {
      CblSubprogram resolved = resolve(key, callerClass);
      CblSubprogram unused = null;
      boolean recursiveError = false;
      synchronized (monitor) {
        CblSubprogram existing = cached.get(key);
        int active = activeCounts.getOrDefault(key, 0);
        if (existing != null) {
          if (!existing.isRecursive() && active > 0) {
            if (resolved != existing && !activeInstances.contains(resolved)) {
              unused = resolved;
            }
            recursiveError = true;
          } else {
            target = existing;
            if (resolved != existing && !activeInstances.contains(resolved)) {
              unused = resolved;
            }
          }
        } else {
          if (active > 0) {
            if (!activeInstances.contains(resolved)) {
              unused = resolved;
            }
            recursiveError = true;
          } else {
            target = resolved;
            if (target.isInitial()) {
              initialActivation = true;
            } else {
              cached.put(key, target);
            }
          }
        }
        if (!recursiveError) {
          activeCounts.put(key, active + 1);
          activeInstances.add(target);
        }
      }
      if (unused != null) {
        closeQuietly(unused);
      }
      if (recursiveError) {
        throw new CblCallException("Recursive call to non-RECURSIVE program '" + key + "'");
      }
    }

    incrementCallDepth();
    try {
      return target.invoke(safeArgs, hasReturning);
    } catch (CblExitProgram ignored) {
      return null;
    } finally {
      decrementCallDepth();
      releaseActivation(key, target, initialActivation, false);
    }
  }

  /**
   * Invokes a pre-instantiated subprogram directly (from generated typed/raw Java {@code call(...)}
   * overloads), enforcing non-{@code RECURSIVE} guards, run-unit caching, {@code IS INITIAL}
   * cleanup, and top-level {@code STOP RUN} handling. Returns {@code null} when a top-level call
   * terminates via {@code STOP RUN} or an uncaught {@code EXIT PROGRAM}.
   */
  public Object callDirect(CblSubprogram instance, CblArg[] args, boolean hasReturning) {
    Objects.requireNonNull(instance, "instance must not be null");
    String key = canonicalize(instance.programId());
    CblArg[] safeArgs = args == null ? new CblArg[0] : args;
    boolean initialActivation = instance.isInitial();
    synchronized (monitor) {
      acquireDirectLocked(key, instance);
    }
    int prevDepth = incrementCallDepth();
    try {
      return instance.invoke(safeArgs, hasReturning);
    } catch (CblExitProgram ignored) {
      return null;
    } catch (CblStopRun stop) {
      if (prevDepth == 0) {
        closeAll();
        return null;
      }
      throw stop;
    } finally {
      decrementCallDepth();
      releaseActivation(key, instance, initialActivation, false);
    }
  }

  // Must be called while holding monitor. Returns true if this call inserted instance into cached.
  private boolean acquireDirectLocked(String key, CblSubprogram instance) {
    int active = activeCounts.getOrDefault(key, 0);
    if (!instance.isRecursive() && active > 0) {
      throw new CblCallException("Recursive call to non-RECURSIVE program '" + key + "'");
    }
    boolean registeredInCache = false;
    if (!instance.isInitial()) {
      CblSubprogram existing = cached.get(key);
      if (existing != null && existing != instance) {
        throw new CblCallException(
            "Program '"
                + key
                + "' already has a different cached instance in this run unit; reuse the"
                + " existing instance or CANCEL it first");
      }
      if (existing == null) {
        cached.put(key, instance);
        registeredInCache = true;
      }
    }
    activeCounts.put(key, active + 1);
    activeInstances.add(instance);
    return registeredInCache;
  }

  private void releaseActivation(
      String key, CblSubprogram target, boolean closeIfInitial, boolean evictIfRegistered) {
    boolean shouldCloseInitial = false;
    synchronized (monitor) {
      int remaining = activeCounts.getOrDefault(key, 1) - 1;
      if (remaining <= 0) {
        activeCounts.remove(key);
      } else {
        activeCounts.put(key, remaining);
      }
      if (closeIfInitial) {
        // If closeAll() already ran (e.g., STOP RUN), it removed target from activeInstances.
        shouldCloseInitial = activeInstances.remove(target);
      } else if (evictIfRegistered && remaining <= 0 && cached.get(key) == target) {
        cached.remove(key);
        activeInstances.remove(target);
      } else if (!cached.containsKey(key) && remaining <= 0) {
        activeInstances.remove(target);
      }
    }
    if (shouldCloseInitial) {
      closeQuietly(target);
    }
  }

  private int incrementCallDepth() {
    Integer cur = callDepth.get();
    int prev = cur == null ? 0 : cur;
    callDepth.set(prev + 1);
    return prev;
  }

  private void decrementCallDepth() {
    Integer cur = callDepth.get();
    if (cur == null || cur <= 1) {
      callDepth.remove();
    } else {
      callDepth.set(cur - 1);
    }
  }

  /**
   * Registers a top-level {@code run()} invocation so self-calls share state or guard recursion.
   */
  public boolean enterMain(CblSubprogram main) {
    if (main == null) {
      return false;
    }
    String key = canonicalize(main.programId());
    boolean registeredInCache;
    synchronized (monitor) {
      registeredInCache = acquireDirectLocked(key, main);
    }
    incrementCallDepth();
    return registeredInCache;
  }

  /** Unregisters a top-level {@code run()} invocation started with {@link #enterMain}. */
  public void exitMain(CblSubprogram main, boolean registeredInCache) {
    if (main == null) {
      return;
    }
    decrementCallDepth();
    String key = canonicalize(main.programId());
    releaseActivation(key, main, false, registeredInCache);
  }

  /** Returns whether {@code instance} is currently executing inside a reflective {@code CALL}. */
  public boolean isSubprogramInvocation(Object instance) {
    if (instance == null) {
      return false;
    }
    IdentityHashMap<Object, Integer> activeMap = activeReflective.get();
    if (activeMap == null) {
      return false;
    }
    Integer depth = activeMap.get(instance);
    return depth != null && depth > 0;
  }

  /**
   * Unwinds via {@link CblStopRun} when a minimal program runs {@code STOP RUN} inside a {@code
   * CALL}.
   */
  public void stopRunIfSubprogram(Object instance) {
    if (isSubprogramInvocation(instance)) {
      throw CblStopRun.INSTANCE;
    }
  }

  /**
   * Cancels the named subprogram, closing its open files and evicting it from the run-unit cache so
   * the next {@code CALL} starts with fresh {@code WORKING-STORAGE}.
   */
  public void cancel(String programId) {
    String key = canonicalize(programId);
    CblSubprogram toClose;
    synchronized (monitor) {
      if (activeCounts.getOrDefault(key, 0) > 0) {
        throw new CblCallException("Cannot CANCEL active program '" + key + "'");
      }
      toClose = cached.remove(key);
      if (toClose != null) {
        activeInstances.remove(toClose);
      }
    }
    if (toClose != null) {
      closeQuietly(toClose);
    }
  }

  /**
   * Closes open files across every cached and active subprogram in this run unit and evicts closed
   * cached instances so subsequent invocations on the same context start cleanly.
   */
  public void closeAll() {
    List<CblSubprogram> toClose;
    synchronized (monitor) {
      Set<CblSubprogram> unique = Collections.newSetFromMap(new IdentityHashMap<>());
      unique.addAll(cached.values());
      unique.addAll(activeInstances);
      cached.clear();
      activeInstances.clear();
      toClose = new ArrayList<>(unique);
    }
    for (CblSubprogram sub : toClose) {
      closeQuietly(sub);
    }
  }

  public boolean isCached(String programId) {
    if (programId == null || programId.isBlank()) {
      return false;
    }
    String key = canonicalize(programId);
    synchronized (monitor) {
      return cached.containsKey(key);
    }
  }

  private CblSubprogram resolve(String canonicalKey, Class<?> callerClass) {
    // Tier 2: Programmatic registry
    Function<CblRuntimeContext, CblSubprogram> factory = registeredFactories.get(canonicalKey);
    if (factory != null) {
      try {
        CblSubprogram sub = factory.apply(context);
        if (sub == null) {
          throw new CblCallException(
              "Registered factory for program '" + canonicalKey + "' returned null");
        }
        return sub;
      } catch (CblCallException e) {
        throw e;
      } catch (RuntimeException | LinkageError e) {
        throw new CblCallException(
            "Failed to instantiate registered program '" + canonicalKey + "': " + e.getMessage(),
            e);
      }
    }

    List<ClassLoader> loaders = candidateClassLoaders(callerClass);

    // Tier 3: cblang.toml [runtime.programs]
    String configuredFqcn = configuredPrograms.get(canonicalKey);
    if (configuredFqcn != null) {
      return instantiateByClassName(canonicalKey, configuredFqcn, loaders);
    }

    // Tier 4: META-INF/cblang/programs index across candidate classloaders
    for (ClassLoader loader : loaders) {
      Map<String, String> index = loadProgramIndex(loader);
      String indexedFqcn = index.get(canonicalKey);
      if (indexedFqcn != null) {
        return instantiateByClassName(canonicalKey, indexedFqcn, loaders);
      }
    }

    // Tier 5: Lazy ServiceLoader<CblSubprogramProvider>
    Set<String> seenProviderTypes = new HashSet<>();
    CblCallException firstProviderLoadError = null;
    for (ClassLoader loader : loaders) {
      ProviderLoaderCursor cursor = getOrCreateProviderCursor(loader);
      for (int idx = 0; ; idx++) {
        ProviderEntry entry = cursor.getOrAdvance(idx);
        if (entry == null) {
          break;
        }
        if (entry.error() != null) {
          if (firstProviderLoadError == null) {
            firstProviderLoadError = entry.error();
          }
          continue;
        }
        Class<? extends CblSubprogramProvider> type = entry.type();
        if (!seenProviderTypes.add(type.getName())) {
          continue;
        }
        CblSubprogramProvider provider;
        try {
          provider = getOrCreateProviderInstance(type);
        } catch (CblCallException e) {
          if (firstProviderLoadError == null) {
            firstProviderLoadError = e;
          }
          continue;
        }
        Optional<CblSubprogram> resolved;
        try {
          resolved = provider.resolve(canonicalKey, context);
        } catch (CblCallException e) {
          throw e;
        } catch (RuntimeException | LinkageError e) {
          throw new CblCallException(
              "CblSubprogramProvider '"
                  + type.getName()
                  + "' failed while resolving '"
                  + canonicalKey
                  + "': "
                  + e.getMessage(),
              e);
        }
        if (resolved != null && resolved.isPresent()) {
          return resolved.get();
        }
      }
    }

    // Tier 6: Same-package PascalCase class-name fallback
    String simpleName = toPascalCaseClassName(canonicalKey);
    String pkg = callerClass != null ? callerClass.getPackageName() : "";
    String fallbackFqcn = pkg.isEmpty() ? simpleName : pkg + "." + simpleName;
    Class<?> fallbackClass = tryLoadClass(fallbackFqcn, loaders, false);
    if (fallbackClass != null) {
      if (!isCallableProgramClass(fallbackClass)) {
        throw new CblCallException(
            "Program class '"
                + fallbackClass.getName()
                + "' does not implement CblSubprogram or public run()");
      }
      return instantiateFromClass(canonicalKey, fallbackClass);
    }

    if (firstProviderLoadError != null) {
      throw firstProviderLoadError;
    }
    throw new CblCallException("Program '" + canonicalKey + "' not found");
  }

  private record ProviderEntry(
      Class<? extends CblSubprogramProvider> type, CblCallException error) {}

  private static final class ProviderLoaderCursor {
    private final List<ProviderEntry> entries = new ArrayList<>();
    private final Set<String> seenNames = new HashSet<>();
    private Iterator<ServiceLoader.Provider<CblSubprogramProvider>> iterator;
    private boolean exhausted;

    ProviderLoaderCursor(ClassLoader loader) {
      this.iterator = ServiceLoader.load(CblSubprogramProvider.class, loader).stream().iterator();
    }

    synchronized ProviderEntry getOrAdvance(int index) {
      while (entries.size() <= index && !exhausted) {
        try {
          if (!iterator.hasNext()) {
            exhausted = true;
            iterator = null;
            break;
          }
          Class<? extends CblSubprogramProvider> type = iterator.next().type();
          if (seenNames.add(type.getName())) {
            entries.add(new ProviderEntry(type, null));
          }
        } catch (ServiceConfigurationError | LinkageError e) {
          entries.add(
              new ProviderEntry(
                  null, new CblCallException("Failed to load CblSubprogramProvider", e)));
        }
      }
      return index < entries.size() ? entries.get(index) : null;
    }
  }

  private ProviderLoaderCursor getOrCreateProviderCursor(ClassLoader loader) {
    synchronized (monitor) {
      return providerCursors.computeIfAbsent(loader, ProviderLoaderCursor::new);
    }
  }

  private CblSubprogramProvider getOrCreateProviderInstance(Class<?> type) {
    synchronized (monitor) {
      CblSubprogramProvider existing = providerInstances.get(type);
      if (existing != null) {
        return existing;
      }
    }
    CblSubprogramProvider created = instantiateProvider(type);
    synchronized (monitor) {
      CblSubprogramProvider existing = providerInstances.putIfAbsent(type, created);
      return existing != null ? existing : created;
    }
  }

  private static CblSubprogramProvider instantiateProvider(Class<?> type) {
    try {
      try {
        Method factory = type.getMethod("provider");
        if (Modifier.isStatic(factory.getModifiers())
            && CblSubprogramProvider.class.isAssignableFrom(factory.getReturnType())) {
          CblSubprogramProvider instance = (CblSubprogramProvider) factory.invoke(null);
          if (instance == null) {
            throw new CblCallException(
                "CblSubprogramProvider " + type.getName() + ".provider() returned null");
          }
          return instance;
        }
      } catch (NoSuchMethodException ignored) {
        // Fall back to public no-arg constructor below.
      }
      Constructor<?> ctor = type.getConstructor();
      return (CblSubprogramProvider) ctor.newInstance();
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause();
      if (cause instanceof CblCallException ce) {
        throw ce;
      }
      if (cause instanceof Error err
          && !(cause instanceof LinkageError)
          && !(cause instanceof ServiceConfigurationError)) {
        throw err;
      }
      throw new CblCallException(
          "Failed to instantiate CblSubprogramProvider '" + type.getName() + "'", cause);
    } catch (ReflectiveOperationException | LinkageError | ServiceConfigurationError e) {
      throw new CblCallException(
          "Failed to instantiate CblSubprogramProvider '" + type.getName() + "'", e);
    }
  }

  private List<ClassLoader> candidateClassLoaders(Class<?> callerClass) {
    Set<ClassLoader> loaders = new LinkedHashSet<>();
    if (callerClass != null && callerClass.getClassLoader() != null) {
      loaders.add(callerClass.getClassLoader());
    }
    ClassLoader tccl = Thread.currentThread().getContextClassLoader();
    if (tccl != null) {
      loaders.add(tccl);
    }
    ClassLoader self = CblProgramRegistry.class.getClassLoader();
    if (self != null) {
      loaders.add(self);
    }
    return List.copyOf(loaders);
  }

  private Map<String, String> loadProgramIndex(ClassLoader loader) {
    synchronized (monitor) {
      Map<String, String> cachedIndex = indexCache.get(loader);
      if (cachedIndex != null) {
        return cachedIndex;
      }
    }
    Map<String, String> map = new HashMap<>();
    boolean ioFailed = false;
    Enumeration<URL> urls;
    try {
      urls = loader.getResources(PROGRAMS_INDEX_RESOURCE);
    } catch (IOException ignored) {
      ioFailed = true;
      urls = Collections.emptyEnumeration();
    }
    while (urls.hasMoreElements()) {
      URL url = urls.nextElement();
      try {
        URLConnection conn = url.openConnection();
        conn.setUseCaches(false);
        try (InputStream in = conn.getInputStream();
            BufferedReader reader =
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
          boolean firstLine = true;
          String line;
          while ((line = reader.readLine()) != null) {
            if (firstLine) {
              firstLine = false;
              int bomEnd = 0;
              while (bomEnd < line.length() && line.charAt(bomEnd) == '\uFEFF') {
                bomEnd++;
              }
              if (bomEnd > 0) {
                line = line.substring(bomEnd);
              }
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
              continue;
            }
            // Use lastIndexOf('=') so quoted PROGRAM-IDs containing '=' split cleanly before FQCN.
            int eq = trimmed.lastIndexOf('=');
            if (eq <= 0 || eq == trimmed.length() - 1) {
              continue;
            }
            String key = trimmed.substring(0, eq).trim().toUpperCase(Locale.ROOT);
            if (key.startsWith("\\#") || key.startsWith("\\\\")) {
              key = key.substring(1);
            }
            String fqcn = trimmed.substring(eq + 1).trim();
            if (!key.isEmpty() && !fqcn.isEmpty()) {
              map.putIfAbsent(key, fqcn);
            }
          }
        }
      } catch (IOException ignored) {
        ioFailed = true;
        // Skip unreadable resource URL and avoid permanently caching a partial index.
      }
    }
    Map<String, String> immutable = Collections.unmodifiableMap(map);
    if (!ioFailed) {
      synchronized (monitor) {
        indexCache.put(loader, immutable);
      }
    }
    return immutable;
  }

  private CblSubprogram instantiateByClassName(
      String canonicalKey, String fqcn, List<ClassLoader> loaders) {
    Class<?> cls = tryLoadClass(fqcn, loaders);
    if (cls == null) {
      throw new CblCallException(
          "Program '" + canonicalKey + "' mapped to class '" + fqcn + "', which was not found");
    }
    return instantiateFromClass(canonicalKey, cls);
  }

  private Class<?> tryLoadClass(String fqcn, List<ClassLoader> loaders) {
    return tryLoadClass(fqcn, loaders, true);
  }

  private Class<?> tryLoadClass(String fqcn, List<ClassLoader> loaders, boolean initialize) {
    for (ClassLoader loader : loaders) {
      try {
        return Class.forName(fqcn, initialize, loader);
      } catch (ClassNotFoundException ignored) {
        // Try next loader.
      } catch (LinkageError e) {
        throw new CblCallException("Failed to load program class '" + fqcn + "'", e);
      }
    }
    return null;
  }

  private static boolean isCallableProgramClass(Class<?> cls) {
    if (CblSubprogram.class.isAssignableFrom(cls)) {
      return true;
    }
    try {
      Method runMethod = cls.getMethod("run");
      return !Modifier.isStatic(runMethod.getModifiers());
    } catch (NoSuchMethodException e) {
      return false;
    }
  }

  private CblSubprogram instantiateFromClass(String canonicalKey, Class<?> cls) {
    Object instance;
    Constructor<?> ctxCtor = null;
    try {
      ctxCtor = cls.getConstructor(CblRuntimeContext.class);
    } catch (NoSuchMethodException ignored) {
      // Fall back to public no-arg constructor below.
    }
    if (ctxCtor != null) {
      try {
        instance = ctxCtor.newInstance(context);
      } catch (InvocationTargetException e) {
        throw unwrapConstructorException(canonicalKey, cls, e);
      } catch (ReflectiveOperationException | LinkageError e) {
        throw new CblCallException(
            "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", e);
      }
    } else {
      Constructor<?> noArg;
      try {
        noArg = cls.getConstructor();
      } catch (NoSuchMethodException e) {
        throw new CblCallException(
            "Program class '"
                + cls.getName()
                + "' has no public (CblRuntimeContext) or no-arg constructor",
            e);
      }
      try {
        instance = noArg.newInstance();
      } catch (InvocationTargetException e) {
        throw unwrapConstructorException(canonicalKey, cls, e);
      } catch (ReflectiveOperationException | LinkageError e) {
        throw new CblCallException(
            "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", e);
      }
    }

    if (instance instanceof CblSubprogram sub) {
      return sub;
    }
    return new ReflectiveSubprogramAdapter(canonicalKey, instance, activeReflective);
  }

  private static CblCallException unwrapConstructorException(
      String canonicalKey, Class<?> cls, InvocationTargetException e) {
    Throwable cause = e.getCause();
    if (cause instanceof CblCallException ce) {
      return ce;
    }
    if (cause instanceof Error err && !(cause instanceof LinkageError)) {
      throw err;
    }
    return new CblCallException(
        "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", cause);
  }

  private static void closeQuietly(CblSubprogram sub) {
    try {
      sub.closeFiles();
    } catch (RuntimeException ignored) {
      // Best-effort cleanup across run unit.
    }
  }

  static String toPascalCaseClassName(String programId) {
    return CblProgramNames.toPascalCaseClassName(programId);
  }

  /**
   * Adapter wrapping a compiled minimal COBOL program (without {@code CblSubprogram}) so dynamic
   * {@code CALL}, {@code CANCEL}, and {@code STOP RUN} file cleanup work seamlessly while keeping
   * minimal programs' generated Java surface clean.
   */
  private static final class ReflectiveSubprogramAdapter implements CblSubprogram {
    private final String programId;
    private final Object target;
    private final ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective;
    private final Method runMethod;
    private final Method getReturnCodeMethod;
    private final Method closeAllMethod;

    ReflectiveSubprogramAdapter(
        String programId,
        Object target,
        ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective) {
      this.programId = programId;
      this.target = target;
      this.activeReflective = activeReflective;
      Class<?> cls = target.getClass();
      try {
        Method m = cls.getMethod("run");
        if (Modifier.isStatic(m.getModifiers())) {
          throw new CblCallException(
              "Program class '"
                  + cls.getName()
                  + "' does not implement CblSubprogram or public instance run()");
        }
        this.runMethod = m;
      } catch (NoSuchMethodException e) {
        throw new CblCallException(
            "Program class '"
                + cls.getName()
                + "' does not implement CblSubprogram or public run()",
            e);
      }
      Method rc = null;
      try {
        rc = cls.getMethod("getReturnCode");
      } catch (NoSuchMethodException ignored) {
        // Optional on hand-written classes.
      }
      this.getReturnCodeMethod = rc;

      Method closeAll = null;
      if (!(target instanceof AutoCloseable)) {
        try {
          Method m = cls.getDeclaredMethod("_cblCloseAll");
          if (m.getParameterCount() == 0 && m.trySetAccessible()) {
            closeAll = m;
          }
        } catch (NoSuchMethodException ignored) {
          // Minimal programs without files have no _cblCloseAll().
        }
      }
      this.closeAllMethod = closeAll;
    }

    @Override
    public String programId() {
      return programId;
    }

    @Override
    public Object invoke(CblArg[] args, boolean hasReturning) {
      boolean hasValidTrailingReturnSlot =
          hasReturning
              && args != null
              && args.length == 1
              && args[0] instanceof CblArg.Reference;
      if (args != null && args.length > 0 && !hasValidTrailingReturnSlot) {
        throw new CblLinkageException(
            "Program '" + programId + "' does not declare PROCEDURE DIVISION USING parameters");
      }
      IdentityHashMap<Object, Integer> activeMap = activeReflective.get();
      if (activeMap == null) {
        activeMap = new IdentityHashMap<>();
        activeReflective.set(activeMap);
      }
      activeMap.merge(target, 1, Integer::sum);
      try {
        runMethod.invoke(target);
      } catch (InvocationTargetException e) {
        Throwable cause = e.getCause();
        if (cause instanceof CblExitProgram) {
          return hasReturning ? readReturnCode() : null;
        }
        if (cause instanceof RuntimeException re) {
          throw re;
        }
        if (cause instanceof Error err) {
          throw err;
        }
        throw new CblCallException("Subprogram '" + programId + "' threw checked exception", cause);
      } catch (IllegalAccessException e) {
        throw new CblCallException("Cannot invoke run() on '" + programId + "'", e);
      } finally {
        int remaining = activeMap.getOrDefault(target, 1) - 1;
        if (remaining <= 0) {
          activeMap.remove(target);
          if (activeMap.isEmpty()) {
            activeReflective.remove();
          }
        } else {
          activeMap.put(target, remaining);
        }
      }
      return hasReturning ? readReturnCode() : null;
    }

    private Object readReturnCode() {
      if (getReturnCodeMethod == null) {
        return 0L;
      }
      try {
        Object res = getReturnCodeMethod.invoke(target);
        if (res instanceof Number n) {
          return n.longValue();
        }
        return res;
      } catch (ReflectiveOperationException e) {
        return 0L;
      }
    }

    @Override
    public void closeFiles() {
      if (target instanceof AutoCloseable ac) {
        try {
          ac.close();
        } catch (Exception ignored) {
          // Best-effort cleanup.
        }
        return;
      }
      if (closeAllMethod == null) {
        return;
      }
      try {
        closeAllMethod.invoke(target);
      } catch (ReflectiveOperationException ignored) {
        // Best-effort cleanup.
      }
    }
  }
}
