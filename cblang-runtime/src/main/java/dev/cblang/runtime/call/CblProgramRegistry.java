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
import java.net.URL;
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
import java.util.stream.Stream;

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

  // Tracks active ReflectiveSubprogramAdapter targets on the current thread so minimal programs
  // preserve Phase 3's minimal generated surface while still unwinding STOP RUN and keeping files
  // open across CALLs.
  private static final ThreadLocal<IdentityHashMap<Object, Integer>> ACTIVE_REFLECTIVE =
      new ThreadLocal<>();

  private static final Set<String> JAVA_KEYWORDS_AND_RESTRICTED =
      Set.of(
          "abstract",
          "assert",
          "boolean",
          "break",
          "byte",
          "case",
          "catch",
          "char",
          "class",
          "const",
          "continue",
          "default",
          "do",
          "double",
          "else",
          "enum",
          "extends",
          "final",
          "finally",
          "float",
          "for",
          "goto",
          "if",
          "implements",
          "import",
          "instanceof",
          "int",
          "interface",
          "long",
          "native",
          "new",
          "package",
          "private",
          "protected",
          "public",
          "return",
          "short",
          "static",
          "strictfp",
          "super",
          "switch",
          "synchronized",
          "this",
          "throw",
          "throws",
          "transient",
          "try",
          "void",
          "volatile",
          "while",
          "_",
          "true",
          "false",
          "null",
          "var",
          "yield",
          "record",
          "sealed",
          "permits");

  private static final Set<String> JDK_SHADOWED_TYPES =
      Set.of(
          "BigDecimal",
          "BigInteger",
          "MathContext",
          "RoundingMode",
          "String",
          "StringBuilder",
          "StringBuffer",
          "System",
          "Math",
          "StrictMath",
          "Object",
          "Integer",
          "Character",
          "BufferedReader",
          "InputStreamReader",
          "IOException",
          "StandardCharsets",
          "LocalDate",
          "LocalTime",
          "Arrays",
          "Float",
          "Double",
          "Long",
          "BufferedWriter",
          "Files",
          "Path",
          "RandomAccessFile",
          "StandardOpenOption",
          "Throwable",
          "Exception",
          "RuntimeException",
          "Error",
          "SuppressWarnings",
          "Override",
          "Boolean",
          "Byte",
          "Short",
          "CharSequence",
          "Class");

  private static final Set<String> RUNTIME_SHADOWED_TYPES =
      Set.of(
          "CblRuntimeContext",
          "CblData",
          "CblCodec",
          "CblConsole",
          "CblControlFlowSignal",
          "CblStopRun",
          "CblExitSection",
          "CblAdvancing",
          "CblFile",
          "CblFileSpec",
          "CblOpenMode",
          "CblStartOp",
          "CblFileBackend",
          "CblFileHandle",
          "CblInteropException",
          "CblEdit",
          "CblStringOps",
          "CblFunctions",
          "CblInterop",
          "CblEncoding",
          "CblCollation",
          "CblSubprogram",
          "CblSubprogramProvider",
          "CblProgramRegistry",
          "CblArg",
          "CblSlice",
          "CblObjectRef",
          "CblExitProgram",
          "CblCallException",
          "CblLinkageException");

  private final Object monitor = new Object();
  private final Map<String, CblSubprogram> cached = new HashMap<>();
  private final Map<String, Integer> activeCounts = new HashMap<>();
  private final Set<CblSubprogram> activeInstances =
      Collections.newSetFromMap(new IdentityHashMap<>());
  private final Map<ClassLoader, Map<String, String>> indexCache = new WeakHashMap<>();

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
            if (resolved != existing) {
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

    try {
      return target.invoke(safeArgs, hasReturning);
    } catch (CblExitProgram ignored) {
      return null;
    } finally {
      boolean shouldCloseInitial = false;
      synchronized (monitor) {
        int remaining = activeCounts.getOrDefault(key, 1) - 1;
        if (remaining <= 0) {
          activeCounts.remove(key);
        } else {
          activeCounts.put(key, remaining);
        }
        if (initialActivation) {
          // If closeAll() already ran (e.g., STOP RUN), it removed target from activeInstances.
          shouldCloseInitial = activeInstances.remove(target);
        } else if (!cached.containsKey(key) && remaining <= 0) {
          activeInstances.remove(target);
        }
      }
      if (shouldCloseInitial) {
        closeQuietly(target);
      }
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
    boolean registeredInCache = false;
    synchronized (monitor) {
      if (!main.isInitial() && !cached.containsKey(key)) {
        cached.put(key, main);
        registeredInCache = true;
      }
      activeCounts.put(key, activeCounts.getOrDefault(key, 0) + 1);
      activeInstances.add(main);
    }
    return registeredInCache;
  }

  /** Unregisters a top-level {@code run()} invocation started with {@link #enterMain}. */
  public void exitMain(CblSubprogram main, boolean registeredInCache) {
    if (main == null) {
      return;
    }
    String key = canonicalize(main.programId());
    synchronized (monitor) {
      int remaining = activeCounts.getOrDefault(key, 1) - 1;
      if (remaining <= 0) {
        activeCounts.remove(key);
      } else {
        activeCounts.put(key, remaining);
      }
      if (registeredInCache && cached.get(key) == main) {
        cached.remove(key);
        activeInstances.remove(main);
      } else if (!cached.containsKey(key) && remaining <= 0) {
        activeInstances.remove(main);
      }
    }
  }

  /** Returns whether {@code instance} is currently executing inside a reflective {@code CALL}. */
  public boolean isSubprogramInvocation(Object instance) {
    if (instance == null) {
      return false;
    }
    IdentityHashMap<Object, Integer> activeMap = ACTIVE_REFLECTIVE.get();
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

  /** Closes open files across every cached and active subprogram in this run unit. */
  public void closeAll() {
    List<CblSubprogram> toClose;
    synchronized (monitor) {
      Set<CblSubprogram> unique = Collections.newSetFromMap(new IdentityHashMap<>());
      unique.addAll(cached.values());
      unique.addAll(activeInstances);
      for (CblSubprogram sub : unique) {
        if (sub.isInitial()) {
          // Mark closed so call()'s finally block does not close IS INITIAL instances twice.
          activeInstances.remove(sub);
        }
      }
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
      } catch (RuntimeException e) {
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

    // Tier 5: ServiceLoader<CblSubprogramProvider>
    Set<String> seenProviderTypes = new HashSet<>();
    for (ClassLoader loader : loaders) {
      try {
        ServiceLoader<CblSubprogramProvider> sl =
            ServiceLoader.load(CblSubprogramProvider.class, loader);
        try (Stream<ServiceLoader.Provider<CblSubprogramProvider>> stream = sl.stream()) {
          Iterator<ServiceLoader.Provider<CblSubprogramProvider>> it = stream.iterator();
          while (it.hasNext()) {
            ServiceLoader.Provider<CblSubprogramProvider> p = it.next();
            if (!seenProviderTypes.add(p.type().getName())) {
              continue;
            }
            CblSubprogramProvider provider = p.get();
            Optional<CblSubprogram> resolved = provider.resolve(canonicalKey, context);
            if (resolved != null && resolved.isPresent()) {
              return resolved.get();
            }
          }
        }
      } catch (ServiceConfigurationError e) {
        throw new CblCallException(
            "Failed to load CblSubprogramProvider while resolving '" + canonicalKey + "'", e);
      }
    }

    // Tier 6: Same-package PascalCase class-name fallback
    String simpleName = toPascalCaseClassName(canonicalKey);
    String pkg = callerClass != null ? callerClass.getPackageName() : "";
    String fallbackFqcn = pkg.isEmpty() ? simpleName : pkg + "." + simpleName;
    Class<?> fallbackClass = tryLoadClass(fallbackFqcn, loaders);
    if (fallbackClass != null) {
      return instantiateFromClass(canonicalKey, fallbackClass);
    }

    throw new CblCallException("Program '" + canonicalKey + "' not found");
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
    Enumeration<URL> urls;
    try {
      urls = loader.getResources(PROGRAMS_INDEX_RESOURCE);
    } catch (IOException ignored) {
      urls = Collections.emptyEnumeration();
    }
    while (urls.hasMoreElements()) {
      URL url = urls.nextElement();
      try (InputStream in = url.openStream();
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
          int eq = trimmed.indexOf('=');
          if (eq <= 0 || eq == trimmed.length() - 1) {
            continue;
          }
          String key = trimmed.substring(0, eq).trim().toUpperCase(Locale.ROOT);
          String fqcn = trimmed.substring(eq + 1).trim();
          if (!key.isEmpty() && !fqcn.isEmpty()) {
            map.putIfAbsent(key, fqcn);
          }
        }
      } catch (IOException ignored) {
        // Skip unreadable resource URL and continue reading remaining URLs.
      }
    }
    Map<String, String> immutable = Collections.unmodifiableMap(map);
    synchronized (monitor) {
      indexCache.put(loader, immutable);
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
    for (ClassLoader loader : loaders) {
      try {
        return Class.forName(fqcn, true, loader);
      } catch (ClassNotFoundException ignored) {
        // Try next loader.
      }
    }
    return null;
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
      } catch (ReflectiveOperationException e) {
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
      } catch (ReflectiveOperationException e) {
        throw new CblCallException(
            "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", e);
      }
    }

    if (instance instanceof CblSubprogram sub) {
      return sub;
    }
    return new ReflectiveSubprogramAdapter(canonicalKey, instance);
  }

  private static RuntimeException unwrapConstructorException(
      String canonicalKey, Class<?> cls, InvocationTargetException e) {
    Throwable cause = e.getCause();
    if (cause instanceof CblCallException ce) {
      return ce;
    }
    if (cause instanceof RuntimeException re) {
      return re;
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
    Objects.requireNonNull(programId, "programId");
    StringBuilder sb = new StringBuilder(programId.length());
    boolean startOfSegment = true;
    for (int i = 0; i < programId.length(); i++) {
      char ch = programId.charAt(i);
      if (isAsciiAlnum(ch)) {
        sb.append(startOfSegment ? toAsciiUpper(ch) : toAsciiLower(ch));
        startOfSegment = false;
      } else {
        startOfSegment = true;
      }
    }
    if (sb.isEmpty()) {
      return "CobolProgram";
    }
    if (isAsciiDigit(sb.charAt(0))) {
      sb.insert(0, 'P');
    }
    String candidate = sb.toString();
    if (JAVA_KEYWORDS_AND_RESTRICTED.contains(toAsciiLowerString(candidate))
        || JDK_SHADOWED_TYPES.contains(candidate)
        || RUNTIME_SHADOWED_TYPES.contains(candidate)) {
      return candidate + "Program";
    }
    return candidate;
  }

  private static boolean isAsciiAlnum(char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
  }

  private static boolean isAsciiDigit(char ch) {
    return ch >= '0' && ch <= '9';
  }

  private static char toAsciiUpper(char ch) {
    return (ch >= 'a' && ch <= 'z') ? (char) (ch - ('a' - 'A')) : ch;
  }

  private static char toAsciiLower(char ch) {
    return (ch >= 'A' && ch <= 'Z') ? (char) (ch + ('a' - 'A')) : ch;
  }

  private static String toAsciiLowerString(String s) {
    StringBuilder sb = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      sb.append(toAsciiLower(s.charAt(i)));
    }
    return sb.toString();
  }

  /**
   * Adapter wrapping a compiled minimal COBOL program (without {@code CblSubprogram}) so dynamic
   * {@code CALL}, {@code CANCEL}, and {@code STOP RUN} file cleanup work seamlessly while keeping
   * minimal programs' generated Java surface clean.
   */
  private static final class ReflectiveSubprogramAdapter implements CblSubprogram {
    private final String programId;
    private final Object target;
    private final Method runMethod;
    private final Method getReturnCodeMethod;
    private final Method closeAllMethod;

    ReflectiveSubprogramAdapter(String programId, Object target) {
      this.programId = programId;
      this.target = target;
      Class<?> cls = target.getClass();
      try {
        this.runMethod = cls.getMethod("run");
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
      try {
        Method m = cls.getDeclaredMethod("_cblCloseAll");
        if (m.getParameterCount() == 0) {
          m.trySetAccessible();
          closeAll = m;
        }
      } catch (NoSuchMethodException ignored) {
        // Minimal programs without files have no _cblCloseAll().
      }
      this.closeAllMethod = closeAll;
    }

    @Override
    public String programId() {
      return programId;
    }

    @Override
    public Object invoke(CblArg[] args, boolean hasReturning) {
      if (args != null && args.length > 0) {
        throw new CblLinkageException(
            "Program '" + programId + "' does not declare PROCEDURE DIVISION USING parameters");
      }
      IdentityHashMap<Object, Integer> activeMap = ACTIVE_REFLECTIVE.get();
      if (activeMap == null) {
        activeMap = new IdentityHashMap<>();
        ACTIVE_REFLECTIVE.set(activeMap);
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
            ACTIVE_REFLECTIVE.remove();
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
