package dev.cblang.runtime.call;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblStopRun;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
 *   <li>{@code META-INF/services} discovery of {@link CblSubprogramProvider}
 *   <li>Same-package PascalCase class-name fallback in the caller's package
 * </ol>
 */
public final class CblProgramRegistry {
  public static final String PROGRAMS_INDEX_RESOURCE = CblProgramsIndex.RESOURCE_PATH;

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
  private final Map<String, String> aliasToCanonical = new HashMap<>();
  private final Map<String, Integer> activeCounts = new HashMap<>();
  private final IdentityHashMap<CblSubprogram, Integer> activeInstanceCounts =
      new IdentityHashMap<>();
  private final Set<CblSubprogram> activeInstances =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final Map<ClassLoader, Map<String, String>> indexCache = new WeakHashMap<>();
  private final ProviderDiscovery providerDiscovery = new ProviderDiscovery();

  public CblProgramRegistry(
      CblRuntimeContext context,
      Map<String, String> configuredPrograms,
      Map<String, Function<CblRuntimeContext, CblSubprogram>> registeredFactories) {
    this.context = Objects.requireNonNull(context, "context must not be null");
    Map<String, String> cfgCopy = new HashMap<>();
    if (configuredPrograms != null) {
      for (Map.Entry<String, String> e : configuredPrograms.entrySet()) {
        if (e.getKey() != null
            && !e.getKey().trim().isEmpty()
            && e.getValue() != null
            && !e.getValue().trim().isEmpty()) {
          cfgCopy.put(canonicalize(e.getKey()), e.getValue().trim());
        }
      }
    }
    this.configuredPrograms = Collections.unmodifiableMap(cfgCopy);

    Map<String, Function<CblRuntimeContext, CblSubprogram>> regCopy = new HashMap<>();
    if (registeredFactories != null) {
      for (Map.Entry<String, Function<CblRuntimeContext, CblSubprogram>> e :
          registeredFactories.entrySet()) {
        if (e.getKey() != null && !e.getKey().trim().isEmpty() && e.getValue() != null) {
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

  private static void validateProgramAttributes(CblSubprogram sub) {
    if (sub.isInitial() && sub.isRecursive()) {
      throw new CblCallException(
          "Program '" + sub.programId() + "' cannot be both IS INITIAL and IS RECURSIVE");
    }
  }

  public Object call(String programId, CblArg[] args, boolean hasReturning) {
    return call(programId, args, hasReturning, null);
  }

  public Object call(String programId, CblArg[] args, boolean hasReturning, Class<?> callerClass) {
    String requestedKey = canonicalize(programId);
    CblArg[] safeArgs = args == null ? new CblArg[0] : args;

    CblSubprogram target;
    String activeKey;
    boolean initialActivation = false;
    boolean needResolve = false;
    synchronized (monitor) {
      String lookupKey = aliasToCanonical.getOrDefault(requestedKey, requestedKey);
      CblSubprogram existing = cached.get(lookupKey);
      int active = activeCounts.getOrDefault(lookupKey, 0);
      if (existing != null) {
        int instActive = activeInstanceCounts.getOrDefault(existing, 0);
        if (!existing.isRecursive() && (active > 0 || instActive > 0)) {
          throw new CblCallException(
              "Recursive call to non-RECURSIVE program '" + requestedKey + "'");
        }
        target = existing;
        activeKey = lookupKey;
        activeCounts.put(activeKey, active + 1);
        activeInstanceCounts.put(target, instActive + 1);
        activeInstances.add(target);
      } else {
        if (active > 0) {
          throw new CblCallException(
              "Recursive call to non-RECURSIVE program '" + requestedKey + "'");
        }
        target = null;
        activeKey = null;
        needResolve = true;
      }
    }

    if (needResolve) {
      CblSubprogram resolved = resolve(requestedKey, callerClass);
      String canonKey;
      try {
        validateProgramAttributes(resolved);
        canonKey = canonicalize(resolved.programId());
      } catch (CblCallException e) {
        closeQuietly(resolved);
        throw e;
      }
      CblSubprogram unused = null;
      boolean recursiveError = false;
      synchronized (monitor) {
        CblSubprogram existing = cached.get(canonKey);
        int active = activeCounts.getOrDefault(canonKey, 0);
        if (existing != null) {
          int instActive = activeInstanceCounts.getOrDefault(existing, 0);
          if (!existing.isRecursive() && (active > 0 || instActive > 0)) {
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
          int instActive = activeInstanceCounts.getOrDefault(resolved, 0);
          if (active > 0 || (!resolved.isRecursive() && instActive > 0)) {
            if (!activeInstances.contains(resolved)) {
              unused = resolved;
            }
            recursiveError = true;
          } else {
            target = resolved;
            if (target.isInitial()) {
              initialActivation = true;
            } else {
              cached.put(canonKey, target);
            }
          }
        }
        if (!recursiveError) {
          activeKey = canonKey;
          if (!requestedKey.equals(canonKey)) {
            aliasToCanonical.put(requestedKey, canonKey);
          }
          activeCounts.put(canonKey, active + 1);
          activeInstanceCounts.merge(target, 1, Integer::sum);
          activeInstances.add(target);
        }
      }
      if (unused != null) {
        closeQuietly(unused);
      }
      if (recursiveError) {
        throw new CblCallException(
            "Recursive call to non-RECURSIVE program '" + requestedKey + "'");
      }
    }

    return invokeActivated(activeKey, target, safeArgs, hasReturning, initialActivation);
  }

  /**
   * Invokes a pre-instantiated subprogram directly (from generated typed/raw Java {@code call(...)}
   * overloads), enforcing non-{@code RECURSIVE} guards, run-unit caching, {@code IS INITIAL}
   * cleanup, and top-level {@code STOP RUN} handling. Returns {@code null} when a top-level call
   * terminates via {@code STOP RUN} or an uncaught {@code EXIT PROGRAM}.
   */
  public Object callDirect(CblSubprogram instance, CblArg[] args, boolean hasReturning) {
    Objects.requireNonNull(instance, "instance must not be null");
    validateProgramAttributes(instance);
    String key = canonicalize(instance.programId());
    CblArg[] safeArgs = args == null ? new CblArg[0] : args;
    boolean initialActivation = instance.isInitial();
    synchronized (monitor) {
      acquireDirectLocked(key, instance);
    }
    return invokeActivated(key, instance, safeArgs, hasReturning, initialActivation);
  }

  private Object invokeActivated(
      String key,
      CblSubprogram target,
      CblArg[] safeArgs,
      boolean hasReturning,
      boolean initialActivation) {
    int prevDepth = incrementCallDepth();
    int savedReturnCode = context.returnCode();
    // IBM Enterprise COBOL 6.4: each separately compiled program has its own RETURN-CODE
    // (initialized to 0); CALL ... RETURNING preserves the caller's RETURN-CODE.
    context.setReturnCode(0);
    boolean restoreReturnCode = hasReturning;
    try {
      return target.invoke(safeArgs, hasReturning);
    } catch (CblExitProgram ignored) {
      return null;
    } catch (CblStopRun stop) {
      restoreReturnCode = false;
      if (prevDepth == 0) {
        closeAll();
        return null;
      }
      throw stop;
    } catch (RuntimeException | Error ex) {
      restoreReturnCode = true;
      throw ex;
    } finally {
      if (restoreReturnCode) {
        context.setReturnCode(savedReturnCode);
      }
      decrementCallDepth();
      releaseActivation(key, target, initialActivation, false);
    }
  }

  // Must be called while holding monitor. Returns true if this call inserted instance into cached.
  private boolean acquireDirectLocked(String key, CblSubprogram instance) {
    int active = activeCounts.getOrDefault(key, 0);
    int instActive = activeInstanceCounts.getOrDefault(instance, 0);
    if (!instance.isRecursive() && (active > 0 || instActive > 0)) {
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
    activeInstanceCounts.put(instance, instActive + 1);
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
      int instRemaining = activeInstanceCounts.getOrDefault(target, 1) - 1;
      if (instRemaining <= 0) {
        activeInstanceCounts.remove(target);
      } else {
        activeInstanceCounts.put(target, instRemaining);
      }
      if (closeIfInitial) {
        // If closeAll() already ran (e.g., STOP RUN), it removed target from activeInstances.
        shouldCloseInitial = activeInstances.remove(target);
        if (remaining <= 0 && !cached.containsKey(key)) {
          removeAliasesForLocked(key);
        }
      } else if (evictIfRegistered
          && remaining <= 0
          && instRemaining <= 0
          && cached.get(key) == target) {
        evictInstanceLocked(key, target);
        activeInstances.remove(target);
      } else if (remaining <= 0 && instRemaining <= 0 && !isInstanceCachedLocked(target)) {
        activeInstances.remove(target);
      }
    }
    if (shouldCloseInitial) {
      closeQuietly(target);
    }
  }

  private void removeAliasesForLocked(String canonKey) {
    aliasToCanonical.values().removeIf(v -> v.equals(canonKey));
  }

  private void evictInstanceLocked(String canonKey, CblSubprogram target) {
    Set<String> removedKeys = new LinkedHashSet<>();
    removedKeys.add(canonKey);
    cached
        .entrySet()
        .removeIf(
            e -> {
              if (e.getValue() == target) {
                removedKeys.add(e.getKey());
                return true;
              }
              return false;
            });
    aliasToCanonical.values().removeIf(removedKeys::contains);
  }

  private boolean isInstanceCachedLocked(CblSubprogram target) {
    for (CblSubprogram value : cached.values()) {
      if (value == target) {
        return true;
      }
    }
    return false;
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
    validateProgramAttributes(main);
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
    String requestedKey;
    try {
      requestedKey = canonicalize(programId);
    } catch (CblCallException e) {
      throw e.markPostEntry();
    }
    CblSubprogram toClose;
    synchronized (monitor) {
      String canonKey = aliasToCanonical.getOrDefault(requestedKey, requestedKey);
      CblSubprogram cachedSub = cached.get(canonKey);
      if (activeCounts.getOrDefault(canonKey, 0) > 0
          || activeCounts.getOrDefault(requestedKey, 0) > 0
          || (cachedSub != null && activeInstanceCounts.getOrDefault(cachedSub, 0) > 0)) {
        throw new CblCallException("Cannot CANCEL active program '" + requestedKey + "'")
            .markPostEntry();
      }
      toClose = cached.remove(canonKey);
      if (toClose == null && !requestedKey.equals(canonKey)) {
        toClose = cached.remove(requestedKey);
      }
      if (toClose != null) {
        evictInstanceLocked(canonKey, toClose);
        activeInstances.remove(toClose);
      } else {
        removeAliasesForLocked(canonKey);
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
      aliasToCanonical.clear();
      activeInstances.clear();
      providerDiscovery.clear();
      toClose = new ArrayList<>(unique);
    }
    for (CblSubprogram sub : toClose) {
      closeQuietly(sub);
    }
  }

  public boolean isCached(String programId) {
    if (programId == null || programId.trim().isEmpty()) {
      return false;
    }
    String key = canonicalize(programId);
    synchronized (monitor) {
      String canonKey = aliasToCanonical.getOrDefault(key, key);
      return cached.containsKey(canonKey);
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
      return ReflectiveSubprogramAdapter.instantiateByClassName(
          canonicalKey, configuredFqcn, loaders, context, activeReflective);
    }

    // Tier 4: META-INF/cblang/programs index across candidate classloaders
    for (ClassLoader loader : loaders) {
      Map<String, String> index = loadProgramIndex(loader);
      String indexedFqcn = index.get(canonicalKey);
      if (indexedFqcn != null) {
        return ReflectiveSubprogramAdapter.instantiateByClassName(
            canonicalKey,
            indexedFqcn,
            prioritizeLoader(loader, loaders),
            context,
            activeReflective);
      }
    }

    // Tier 5: Lazy META-INF/services discovery of CblSubprogramProvider
    ProviderDiscovery.Resolution providerResolution =
        providerDiscovery.resolve(canonicalKey, context, loaders);
    if (providerResolution.subprogram() != null) {
      return providerResolution.subprogram();
    }
    CblCallException firstProviderLoadError = providerResolution.firstLoadError();

    // Tier 6: Same-package PascalCase class-name fallback
    String simpleName = toPascalCaseClassName(canonicalKey);
    String pkg = callerClass != null ? callerClass.getPackageName() : "";
    String fallbackFqcn = pkg.isEmpty() ? simpleName : pkg + "." + simpleName;
    try {
      Class<?> fallbackClass =
          ReflectiveSubprogramAdapter.tryLoadClass(fallbackFqcn, loaders, false);
      if (fallbackClass != null) {
        if (!ReflectiveSubprogramAdapter.isCallableProgramClass(fallbackClass)) {
          throw new CblCallException(
              "Program class '"
                  + fallbackClass.getName()
                  + "' does not implement CblSubprogram or public run()");
        }
        return ReflectiveSubprogramAdapter.instantiateFromClass(
            canonicalKey, fallbackClass, context, activeReflective);
      }
    } catch (CblCallException e) {
      if (firstProviderLoadError != null && firstProviderLoadError != e) {
        e.addSuppressed(firstProviderLoadError);
      }
      throw e;
    }

    CblCallException notFound = new CblCallException("Program '" + canonicalKey + "' not found");
    if (firstProviderLoadError != null) {
      notFound.addSuppressed(firstProviderLoadError);
    }
    throw notFound;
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

  private static List<ClassLoader> prioritizeLoader(
      ClassLoader preferred, List<ClassLoader> loaders) {
    if (loaders.isEmpty() || loaders.get(0) == preferred) {
      return loaders;
    }
    List<ClassLoader> ordered = new ArrayList<>(loaders.size());
    ordered.add(preferred);
    for (ClassLoader loader : loaders) {
      if (loader != preferred) {
        ordered.add(loader);
      }
    }
    return ordered;
  }

  private Map<String, String> loadProgramIndex(ClassLoader loader) {
    synchronized (monitor) {
      Map<String, String> cachedIndex = indexCache.get(loader);
      if (cachedIndex != null) {
        return cachedIndex;
      }
    }
    CblProgramsIndex.LoadResult result = CblProgramsIndex.loadFromClassLoaderWithStatus(loader);
    if (result.complete()) {
      synchronized (monitor) {
        indexCache.put(loader, result.entries());
      }
    }
    return result.entries();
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
}
