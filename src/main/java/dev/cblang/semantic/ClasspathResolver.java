package dev.cblang.semantic;

import dev.cblang.compiler.RuntimeClasspath;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Isolated compile-time classpath resolver for OO COBOL {@code REPOSITORY} and {@code INVOKE}.
 *
 * <p>Uses {@link ClassLoader#getPlatformClassLoader()} as parent plus {@code :cblang-runtime} and
 * explicit user classpath entries so transpiler internals never leak into user programs.
 */
public final class ClasspathResolver implements AutoCloseable {

  public enum CobolArgKind {
    ALPHA,
    GROUP,
    INT_32,
    INT_64,
    DECIMAL_UNSCALED,
    DECIMAL_SCALED,
    FLOAT,
    DOUBLE,
    OBJECT_REF,
    NULL_LITERAL
  }

  public record CobolArg(CobolArgKind kind, Class<?> objectClass) {
    public CobolArg {
      Objects.requireNonNull(kind, "kind");
    }

    public static CobolArg of(CobolArgKind kind) {
      return new CobolArg(kind, null);
    }

    public static CobolArg objectRef(Class<?> cls) {
      return new CobolArg(CobolArgKind.OBJECT_REF, Objects.requireNonNull(cls, "cls"));
    }
  }

  public sealed interface ResolveResult
      permits ResolveResult.Found, ResolveResult.NotFound, ResolveResult.Ambiguous {
    record Found(
        Executable executable,
        boolean usedVarArgs,
        int fixedParamCount,
        Class<?>[] resolvedParamTypes,
        Class<?> resolvedReturnType,
        boolean directVarArgs)
        implements ResolveResult {
      public Found(Executable executable, boolean usedVarArgs, int fixedParamCount) {
        this(
            executable,
            usedVarArgs,
            fixedParamCount,
            executable.getParameterTypes(),
            executable instanceof Method m ? m.getReturnType() : executable.getDeclaringClass(),
            executable.isVarArgs());
      }

      public Found(
          Executable executable,
          boolean usedVarArgs,
          int fixedParamCount,
          Class<?>[] resolvedParamTypes,
          Class<?> resolvedReturnType) {
        this(
            executable,
            usedVarArgs,
            fixedParamCount,
            resolvedParamTypes,
            resolvedReturnType,
            executable.isVarArgs());
      }

      public Found {
        Objects.requireNonNull(executable, "executable");
        resolvedParamTypes =
            resolvedParamTypes != null
                ? resolvedParamTypes.clone()
                : executable.getParameterTypes();
        if (resolvedReturnType == null) {
          resolvedReturnType =
              executable instanceof Method m ? m.getReturnType() : executable.getDeclaringClass();
        }
      }
    }

    record NotFound(String reason) implements ResolveResult {
      public NotFound {
        Objects.requireNonNull(reason, "reason");
      }
    }

    record Ambiguous(List<String> candidateSignatures) implements ResolveResult {
      public Ambiguous {
        candidateSignatures = List.copyOf(candidateSignatures);
      }
    }
  }

  private final List<Path> extraClasspath;
  private final Set<Path> loadedDependencyPaths;
  private URLClassLoader classLoader;
  private boolean closed;

  private ClasspathResolver(URLClassLoader classLoader, Set<Path> loadedDependencyPaths) {
    this.extraClasspath = null;
    this.loadedDependencyPaths = loadedDependencyPaths;
    this.classLoader = classLoader;
  }

  private ClasspathResolver(List<Path> extraClasspath) {
    this.extraClasspath = List.copyOf(extraClasspath);
    this.loadedDependencyPaths = new LinkedHashSet<>();
  }

  public static ClasspathResolver create(List<Path> extraClasspath) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    Set<Path> loaded = new LinkedHashSet<>();
    return new ClasspathResolver(buildClassLoader(extraClasspath, loaded), loaded);
  }

  public static ClasspathResolver createLazy(List<Path> extraClasspath) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    List<Path> filtered = new ArrayList<>(extraClasspath.size());
    for (Path p : extraClasspath) {
      if (p != null) {
        filtered.add(p);
      }
    }
    return new ClasspathResolver(filtered);
  }

  public Set<Path> loadedDependencyPaths() {
    synchronized (loadedDependencyPaths) {
      return Set.copyOf(loadedDependencyPaths);
    }
  }

  private void ensureOpen() {
    if (closed) {
      throw new IllegalStateException("ClasspathResolver has been closed");
    }
  }

  private URLClassLoader ensureClassLoader() {
    ensureOpen();
    if (classLoader == null) {
      classLoader = buildClassLoader(extraClasspath, loadedDependencyPaths);
    }
    return classLoader;
  }

  private static URLClassLoader buildClassLoader(
      List<Path> extraClasspath, Set<Path> loadedDependencyPaths) {
    List<URL> urls = new ArrayList<>(1 + extraClasspath.size());
    try {
      urls.add(RuntimeClasspath.runtimeEntry().toUri().toURL());
      for (Path p : extraClasspath) {
        if (p != null) {
          urls.add(p.toAbsolutePath().normalize().toUri().toURL());
        }
      }
    } catch (MalformedURLException e) {
      throw new IllegalArgumentException("Invalid classpath entry URL: " + e.getMessage(), e);
    }
    return new TrackingURLClassLoader(
        urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader(), loadedDependencyPaths);
  }

  private static final class TrackingURLClassLoader extends URLClassLoader {
    private final Set<Path> loadedDependencyPaths;

    TrackingURLClassLoader(URL[] urls, ClassLoader parent, Set<Path> loadedDependencyPaths) {
      super(urls, parent);
      this.loadedDependencyPaths = loadedDependencyPaths;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
      Class<?> cls = super.findClass(name);
      recordOrigin(cls, name);
      return cls;
    }

    private void recordOrigin(Class<?> cls, String binaryName) {
      ProtectionDomain pd = cls.getProtectionDomain();
      CodeSource cs = pd != null ? pd.getCodeSource() : null;
      URL location = cs != null ? cs.getLocation() : null;
      if (location == null || !"file".equalsIgnoreCase(location.getProtocol())) {
        return;
      }
      Path root;
      try {
        root = Path.of(location.toURI());
      } catch (URISyntaxException | IllegalArgumentException e) {
        return;
      }
      Path origin = null;
      if (Files.isRegularFile(root)) {
        origin = root;
      } else if (Files.isDirectory(root)) {
        Path classFile = root.resolve(binaryName.replace('.', '/') + ".class");
        if (Files.isRegularFile(classFile)) {
          origin = classFile;
        }
      }
      if (origin != null) {
        synchronized (loadedDependencyPaths) {
          loadedDependencyPaths.add(origin);
        }
      }
    }
  }

  @Override
  public void close() {
    closed = true;
    if (classLoader == null) {
      return;
    }
    try {
      classLoader.close();
    } catch (IOException ignored) {
      // Best-effort close of compile-time URLClassLoader.
    } finally {
      classLoader = null;
    }
  }

  public Optional<Class<?>> resolveClass(String name) {
    ensureOpen();
    if (name == null || name.isBlank()) {
      return Optional.empty();
    }
    if (name.startsWith(".") || name.endsWith(".")) {
      return Optional.empty();
    }
    for (int i = 0; i < name.length(); i++) {
      if (Character.isWhitespace(name.charAt(i))) {
        return Optional.empty();
      }
    }
    Optional<Class<?>> direct = tryLoad(name);
    if (direct.isPresent()) {
      return direct;
    }
    // Support nested classes referenced with '.' (e.g. com.acme.Outer.Inner ->
    // com.acme.Outer$Inner)
    String candidate = name;
    while (true) {
      int lastDot = candidate.lastIndexOf('.');
      if (lastDot <= 0) {
        return Optional.empty();
      }
      candidate = candidate.substring(0, lastDot) + '$' + candidate.substring(lastDot + 1);
      Optional<Class<?>> nested = tryLoad(candidate);
      if (nested.isPresent()) {
        return nested;
      }
    }
  }

  private Optional<Class<?>> tryLoad(String binaryName) {
    try {
      return Optional.of(Class.forName(binaryName, false, ensureClassLoader()));
    } catch (ClassNotFoundException | LinkageError e) {
      return Optional.empty();
    }
  }

  public static boolean isPubliclyAccessible(Class<?> cls) {
    if (cls == null || cls.getCanonicalName() == null) {
      return false;
    }
    for (Class<?> c = cls; c != null; c = c.getEnclosingClass()) {
      if (!Modifier.isPublic(c.getModifiers())) {
        return false;
      }
    }
    return true;
  }

  public ResolveResult resolveConstructor(Class<?> targetClass, List<CobolArg> args) {
    ensureOpen();
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(args, "args");
    try {
      if (targetClass.isInterface()) {
        return new ResolveResult.NotFound(
            "Cannot instantiate interface '" + targetClass.getCanonicalName() + "'");
      }
      if (Modifier.isAbstract(targetClass.getModifiers())) {
        return new ResolveResult.NotFound(
            "Cannot instantiate abstract class '" + targetClass.getCanonicalName() + "'");
      }
      if (targetClass.getEnclosingClass() != null
          && !Modifier.isStatic(targetClass.getModifiers())) {
        return new ResolveResult.NotFound(
            "Cannot instantiate non-static inner class '" + targetClass.getCanonicalName() + "'");
      }
      Constructor<?>[] ctors = targetClass.getConstructors();
      List<CandidateExecutable> candidates = new ArrayList<>(ctors.length);
      for (Constructor<?> c : ctors) {
        if (!c.isSynthetic()) {
          candidates.add(
              new CandidateExecutable(c, c, c.isVarArgs(), c.getParameterTypes(), targetClass));
        }
      }
      if (candidates.isEmpty()) {
        return new ResolveResult.NotFound(
            "Class '" + targetClass.getCanonicalName() + "' has no public constructors");
      }
      return selectBestOverload(
          candidates, Map.of(), args, "constructor", targetClass.getCanonicalName());
    } catch (LinkageError | TypeNotPresentException e) {
      return new ResolveResult.NotFound(
          "Cannot inspect constructors of '"
              + safeTypeName(targetClass)
              + "': missing dependency ("
              + e.getMessage()
              + ")");
    }
  }

  public ResolveResult resolveMethod(
      Class<?> targetClass, String methodName, boolean staticCall, List<CobolArg> args) {
    ensureOpen();
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(args, "args");

    try {
      Method[] allMethods = targetClass.getMethods();
      Map<TypeVariable<?>, Type> superTypeMap =
          !staticCall && !hasRawTypeParameters(targetClass)
              ? collectSupertypeTypeArgs(targetClass)
              : Map.of();
      List<Method> matchingNameMethods = new ArrayList<>();
      boolean existsOppositeStaticness = false;
      for (Method m : allMethods) {
        if (!m.getName().equals(methodName)) {
          continue;
        }
        boolean isStatic = Modifier.isStatic(m.getModifiers());
        if (isStatic != staticCall) {
          existsOppositeStaticness = true;
          continue;
        }
        matchingNameMethods.add(m);
      }

      // Step 1: Filter generic override parameter bridges and collapse overrides / visibility
      // bridges by erased parameter signature.
      Map<List<Class<?>>, ErasedCandidate> byErasedParams = new LinkedHashMap<>();
      for (Method m : matchingNameMethods) {
        Method declaration = m;
        if (!staticCall && m.isBridge()) {
          Method visibilityTarget = findVisibilityBridgeTarget(m);
          if (isGenericOverrideParameterBridge(m, visibilityTarget, targetClass, allMethods)) {
            continue;
          }
          if (visibilityTarget != null) {
            declaration = visibilityTarget;
          }
        }
        List<Class<?>> erasedKey = List.of(m.getParameterTypes());
        ErasedCandidate existingEntry = byErasedParams.get(erasedKey);
        if (existingEntry == null) {
          byErasedParams.put(erasedKey, new ErasedCandidate(m, declaration, m.isVarArgs()));
        } else {
          Method existing = existingEntry.method();
          Method chosen = existing;
          boolean chosenVarArgs = existingEntry.varArgs();
          if (staticCall) {
            Class<?> existingDecl = existing.getDeclaringClass();
            Class<?> currentDecl = m.getDeclaringClass();
            if (!existingDecl.equals(currentDecl) && existingDecl.isAssignableFrom(currentDecl)) {
              chosen = m;
              chosenVarArgs = m.isVarArgs();
            }
          } else {
            // Prefer publicly accessible return types regardless of reflection order so accessible
            // bridge methods are retained when a covariant override returns an inaccessible
            // subtype.
            boolean existingAccessible = isAccessibleReturnType(existing.getReturnType());
            boolean currentAccessible = isAccessibleReturnType(m.getReturnType());
            if (!existingAccessible && currentAccessible) {
              chosen = m;
            } else if (existingAccessible == currentAccessible) {
              boolean existingBridge = existing.isBridge() || existing.isSynthetic();
              boolean currentBridge = m.isBridge() || m.isSynthetic();
              if (existingBridge && !currentBridge) {
                chosen = m;
              } else if (existingBridge == currentBridge
                  && existing.getReturnType().isAssignableFrom(m.getReturnType())
                  && !m.getReturnType().equals(existing.getReturnType())) {
                chosen = m;
              }
            }
            // javac omits ACC_VARARGS on synthetic bridge methods; preserve varargs across bridges
            // while letting a non-bridge override/hiding method control its own varargs bit.
            boolean anyBridge =
                existing.isBridge() || existing.isSynthetic() || m.isBridge() || m.isSynthetic();
            chosenVarArgs =
                anyBridge ? (existingEntry.varArgs() || m.isVarArgs()) : chosen.isVarArgs();
          }
          byErasedParams.put(
              erasedKey,
              new ErasedCandidate(
                  chosen, chosen == m ? declaration : existingEntry.declaration(), chosenVarArgs));
        }
      }
      if (targetClass.isInterface() && !staticCall) {
        for (Method m : Object.class.getMethods()) {
          if (!m.getName().equals(methodName) || Modifier.isStatic(m.getModifiers())) {
            continue;
          }
          byErasedParams.putIfAbsent(
              List.of(m.getParameterTypes()), new ErasedCandidate(m, m, m.isVarArgs()));
        }
      }

      // Step 2: Substitute generic supertypes on every surviving erased candidate and score all
      // surviving candidates together so erased-distinct generic collisions are detected.
      List<CandidateExecutable> matching = new ArrayList<>(byErasedParams.size());
      for (ErasedCandidate erased : byErasedParams.values()) {
        Method chosen = erased.method();
        Method declaration = erased.declaration();
        Class<?>[] resolvedParams = resolveExecutableParamTypes(declaration, superTypeMap);
        Class<?> resolvedReturn = resolveMethodReturnType(declaration, superTypeMap);
        matching.add(
            new CandidateExecutable(
                chosen,
                declaration,
                erased.varArgs() || declaration.isVarArgs(),
                resolvedParams,
                resolvedReturn));
      }
      if (matching.isEmpty()) {
        if (existsOppositeStaticness) {
          String expected = staticCall ? "static" : "instance";
          String actual = staticCall ? "instance" : "static";
          return new ResolveResult.NotFound(
              "Method '"
                  + methodName
                  + "' on '"
                  + targetClass.getCanonicalName()
                  + "' is an "
                  + actual
                  + " method, not a "
                  + expected
                  + " method");
        }
        return new ResolveResult.NotFound(
            "No public "
                + (staticCall ? "static " : "instance ")
                + "method '"
                + methodName
                + "' found on '"
                + targetClass.getCanonicalName()
                + "'");
      }
      return selectBestOverload(
          matching,
          superTypeMap,
          args,
          "method '" + methodName + "'",
          targetClass.getCanonicalName());
    } catch (LinkageError | TypeNotPresentException e) {
      return new ResolveResult.NotFound(
          "Cannot inspect methods of '"
              + safeTypeName(targetClass)
              + "': missing dependency ("
              + e.getMessage()
              + ")");
    }
  }

  private static String safeTypeName(Class<?> type) {
    try {
      return javaSourceTypeName(type);
    } catch (LinkageError | TypeNotPresentException e) {
      return type.getName();
    }
  }

  private static boolean hasRawTypeParameters(Class<?> type) {
    return hasUnmappedTypeParameters(type, Map.of());
  }

  private static boolean hasUnmappedTypeParameters(Class<?> type, Map<TypeVariable<?>, Type> map) {
    for (Class<?> cur = type; cur != null; ) {
      for (TypeVariable<?> param : cur.getTypeParameters()) {
        if (!map.containsKey(param)) {
          return true;
        }
      }
      cur = Modifier.isStatic(cur.getModifiers()) ? null : cur.getEnclosingClass();
    }
    return false;
  }

  private static Map<TypeVariable<?>, Type> collectSupertypeTypeArgs(Class<?> root) {
    Map<TypeVariable<?>, Type> map = new HashMap<>();
    Set<Class<?>> visited = new HashSet<>();
    collectSupertypeTypeArgsRecursive(root, map, visited);
    return map;
  }

  private static void collectSupertypeTypeArgsRecursive(
      Class<?> current, Map<TypeVariable<?>, Type> map, Set<Class<?>> visited) {
    if (current == null || current == Object.class || !visited.add(current)) {
      return;
    }
    Type superCls = current.getGenericSuperclass();
    if (superCls != null) {
      recordSupertype(superCls, map, visited);
    }
    for (Type iface : current.getGenericInterfaces()) {
      recordSupertype(iface, map, visited);
    }
  }

  private static void recordSupertype(
      Type superType, Map<TypeVariable<?>, Type> map, Set<Class<?>> visited) {
    if (superType instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
      TypeVariable<?>[] tvars = raw.getTypeParameters();
      Type[] targs = pt.getActualTypeArguments();
      int count = Math.min(tvars.length, targs.length);
      for (int i = 0; i < count; i++) {
        map.putIfAbsent(tvars[i], substituteType(targs[i], map, new HashSet<>()));
      }
      collectSupertypeTypeArgsRecursive(raw, map, visited);
    } else if (superType instanceof Class<?> raw) {
      if (raw.getTypeParameters().length == 0) {
        collectSupertypeTypeArgsRecursive(raw, map, visited);
      }
    }
  }

  private static Type substituteType(
      Type type, Map<TypeVariable<?>, Type> map, Set<TypeVariable<?>> seen) {
    if (map.isEmpty() || type == null) {
      return type;
    }
    if (type instanceof TypeVariable<?> tv) {
      Type mapped = map.get(tv);
      if (mapped == null || !seen.add(tv)) {
        return tv;
      }
      return substituteType(mapped, map, seen);
    }
    return type;
  }

  private static Class<?> eraseType(
      Type type, Map<TypeVariable<?>, Type> map, Class<?> fallback, Set<TypeVariable<?>> seen) {
    if (type == null) {
      return fallback;
    }
    if (type instanceof Class<?> cls) {
      return cls;
    }
    if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
      return raw;
    }
    if (type instanceof TypeVariable<?> tv) {
      if (!seen.add(tv)) {
        return fallback;
      }
      Type mapped = map.get(tv);
      if (mapped != null) {
        return eraseType(mapped, map, fallback, seen);
      }
      Type[] bounds = tv.getBounds();
      return bounds.length > 0 ? eraseType(bounds[0], map, fallback, seen) : Object.class;
    }
    if (type instanceof WildcardType wt) {
      Type[] upper = wt.getUpperBounds();
      return upper.length > 0 ? eraseType(upper[0], map, fallback, seen) : Object.class;
    }
    if (type instanceof GenericArrayType gat) {
      Class<?> comp = eraseType(gat.getGenericComponentType(), map, Object.class, seen);
      try {
        return Array.newInstance(comp, 0).getClass();
      } catch (IllegalArgumentException e) {
        return fallback;
      }
    }
    return fallback;
  }

  private static Class<?>[] resolveExecutableParamTypes(
      Executable exec, Map<TypeVariable<?>, Type> superTypeMap) {
    Class<?>[] raw = exec.getParameterTypes();
    if (superTypeMap.isEmpty()) {
      return raw;
    }
    Type[] generic = exec.getGenericParameterTypes();
    if (generic.length != raw.length) {
      return raw;
    }
    Class<?>[] resolved = new Class<?>[raw.length];
    for (int i = 0; i < raw.length; i++) {
      resolved[i] = eraseType(generic[i], superTypeMap, raw[i], new HashSet<>());
    }
    return resolved;
  }

  private static Class<?> resolveMethodReturnType(
      Method method, Map<TypeVariable<?>, Type> superTypeMap) {
    Class<?> raw = method.getReturnType();
    if (superTypeMap.isEmpty()) {
      return raw;
    }
    return eraseType(method.getGenericReturnType(), superTypeMap, raw, new HashSet<>());
  }

  private static boolean isGenericOverrideParameterBridge(
      Method candidate, Method visibilityTarget, Class<?> targetClass, Method[] allMethods) {
    Class<?>[] candParams = candidate.getParameterTypes();
    // Only the bridge owner's public API matters: implementations may be inherited,
    // but overloads added by subclasses cannot be the target of this bridge.
    Class<?> owner = candidate.getDeclaringClass();
    for (Method other : owner == targetClass ? allMethods : owner.getMethods()) {
      if (!other.getName().equals(candidate.getName())
          || other.isBridge()
          || other.isSynthetic()
          || Modifier.isStatic(other.getModifiers())) {
        continue;
      }
      Class<?>[] otherParams = other.getParameterTypes();
      if (otherParams.length != candParams.length) {
        continue;
      }
      boolean allWiderOrEqual = true;
      boolean anyStrictlyWider = false;
      for (int i = 0; i < candParams.length; i++) {
        if (!candParams[i].isAssignableFrom(otherParams[i])) {
          allWiderOrEqual = false;
          break;
        }
        if (!candParams[i].equals(otherParams[i])) {
          anyStrictlyWider = true;
        }
      }
      if (allWiderOrEqual && anyStrictlyWider) {
        if (visibilityTarget == null) {
          return true;
        }
        Map<TypeVariable<?>, Type> typeArgs =
            hasRawTypeParameters(owner) ? Map.of() : collectSupertypeTypeArgs(owner);
        // A narrower overload doesn't replace a hidden declaration unless it actually overrides
        // its substituted signature.
        if (Arrays.equals(resolveExecutableParamTypes(visibilityTarget, typeArgs), otherParams)) {
          return true;
        }
      }
    }
    return false;
  }

  private static Method findVisibilityBridgeTarget(Method bridge) {
    Class<?> superclass = bridge.getDeclaringClass().getSuperclass();
    if (superclass == null) {
      return null;
    }
    // A public inherited declaration hidden by its declaring class needs a visibility bridge
    // even if the bridge owner also declares a narrower, unrelated overload.
    for (Method inherited : superclass.getMethods()) {
      if (inherited.getName().equals(bridge.getName())
          && !inherited.isSynthetic()
          && !Modifier.isStatic(inherited.getModifiers())
          && !Modifier.isPublic(inherited.getDeclaringClass().getModifiers())
          && inherited.getReturnType() == bridge.getReturnType()
          && Arrays.equals(inherited.getParameterTypes(), bridge.getParameterTypes())) {
        return inherited;
      }
    }
    return null;
  }

  private static boolean satisfiesGenericParameters(
      Executable exec,
      Map<TypeVariable<?>, Type> superTypeMap,
      List<CobolArg> args,
      Class<?>[] effectiveParamTypes,
      boolean usedVarArgs,
      int fixedParamCount) {
    return satisfiesGenericParameters(
        exec,
        superTypeMap,
        emittedJavaArgTypes(args, effectiveParamTypes),
        args,
        usedVarArgs,
        fixedParamCount,
        false);
  }

  private static boolean satisfiesGenericParameters(
      Executable exec,
      Map<TypeVariable<?>, Type> superTypeMap,
      Class<?>[] emittedArgTypes,
      List<CobolArg> sourceArgs,
      boolean usedVarArgs,
      int fixedParamCount,
      boolean allowUnchecked) {
    Type[] genericParams = exec.getGenericParameterTypes();
    if (Arrays.equals(genericParams, exec.getParameterTypes())) {
      return true;
    }

    // Rechecks have no sourceArgs: they use the actual types, including any NULL casts or packing.
    Type varArgCompType = null;
    if (usedVarArgs && fixedParamCount < genericParams.length) {
      varArgCompType = arrayComponent(genericParams[fixedParamCount]);
      if (sourceArgs != null
          && varArgCompType instanceof TypeVariable<?> tv
          && exec.equals(tv.getGenericDeclaration())
          && tv.getBounds().length > 1) {
        if (sourceArgs.size() == fixedParamCount) {
          return false;
        }
        if (sourceArgs.size() == fixedParamCount + 1
            && sourceArgs.get(fixedParamCount).kind() == CobolArgKind.NULL_LITERAL) {
          return false;
        }
      }
    }

    Map<TypeVariable<?>, List<Class<?>>> tvArgs = new HashMap<>();
    Map<TypeVariable<?>, List<Class<?>>> tvNullCastArgs = new HashMap<>();
    Map<TypeVariable<?>, Class<?>> unifiedTypeMap = new HashMap<>();
    Map<TypeVariable<?>, TypeProjection> inferredTypeArgs = new HashMap<>();
    var typeArgs =
        new TypeArguments(
            exec,
            superTypeMap,
            tvArgs,
            unifiedTypeMap,
            inferredTypeArgs,
            new HashMap<>(),
            new HashMap<>(),
            new ArrayList<>(),
            allowUnchecked);
    boolean rawMember =
        !Modifier.isStatic(exec.getModifiers())
            && hasUnmappedTypeParameters(exec.getDeclaringClass(), superTypeMap);

    for (int i = 0; i < emittedArgTypes.length; i++) {
      Type genParam;
      if (usedVarArgs && i >= fixedParamCount) {
        if (varArgCompType == null) {
          continue;
        }
        genParam = varArgCompType;
      } else {
        if (i >= genericParams.length) {
          continue;
        }
        genParam = genericParams[i];
      }
      Class<?> emitted = emittedArgTypes[i];
      genParam = substituteType(genParam, superTypeMap, new HashSet<>());
      while (genParam instanceof GenericArrayType array && emitted.isArray()) {
        genParam = substituteType(array.getGenericComponentType(), superTypeMap, new HashSet<>());
        emitted = emitted.getComponentType();
      }
      if (genParam instanceof ParameterizedType pt && !rawMember) {
        // Explicit parameterized formals already supported unchecked raw inputs.
        Class<?> refType = emitted.isPrimitive() ? boxedType(emitted) : emitted;
        if (!matchesProjection(
            new TypeProjection(refType, Map.of()), pt, null, null, typeArgs, true)) {
          return false;
        }
      }
      if (!(genParam instanceof TypeVariable<?> tv) || !exec.equals(tv.getGenericDeclaration())) {
        continue;
      }
      Type[] bounds = tv.getBounds();
      if (sourceArgs != null && sourceArgs.get(i).kind() == CobolArgKind.NULL_LITERAL) {
        Class<?> firstBound =
            bounds.length > 0
                ? eraseType(bounds[0], superTypeMap, Object.class, new HashSet<>())
                : Object.class;
        if (bounds.length > 1) {
          // Codegen emits `((firstBound) null)`; javac rejects this if firstBound does not satisfy
          // every secondary bound of the intersection type parameter.
          for (int b = 1; b < bounds.length; b++) {
            Class<?> boundCls = eraseType(bounds[b], superTypeMap, Object.class, new HashSet<>());
            if (!boundCls.isAssignableFrom(firstBound)) {
              return false;
            }
          }
        }
        tvNullCastArgs.computeIfAbsent(tv, k -> new ArrayList<>()).add(emitted);
      } else {
        Class<?> refType = emitted.isPrimitive() ? boxedType(emitted) : emitted;
        if (refType == null) {
          return false;
        }
        for (Type bound : bounds) {
          Class<?> boundCls = eraseType(bound, superTypeMap, Object.class, new HashSet<>());
          if (!boundCls.isAssignableFrom(refType)) {
            return false;
          }
        }
        tvArgs.computeIfAbsent(tv, k -> new ArrayList<>()).add(refType);
      }
    }

    for (Map.Entry<TypeVariable<?>, List<Class<?>>> entry : tvArgs.entrySet()) {
      TypeVariable<?> tv = entry.getKey();
      List<Class<?>> combined = new ArrayList<>(entry.getValue());
      List<Class<?>> nullCasts = tvNullCastArgs.get(tv);
      if (nullCasts != null) {
        combined.addAll(nullCasts);
      }
      for (Class<?> input : combined) {
        typeArgs.addLowerBound(tv, new TypeProjection(input, Map.of()));
      }
      Set<Class<?>> common = computeCommonSupertypes(combined);
      Class<?> representative = pickMostSpecificCommonSupertype(combined, common);
      if (representative != null) {
        unifiedTypeMap.put(tv, representative);
      }
    }

    if (!resolveTypeConstraints(typeArgs)) {
      return false;
    }

    for (TypeVariable<?> tv : exec.getTypeParameters()) {
      if (inferredTypeArgs.containsKey(tv)) {
        continue;
      }
      Type[] bounds = tv.getBounds();
      if (Arrays.stream(bounds).anyMatch(bound -> mentionsTypeVariable(bound, tv))
          && !satisfiesSelfReferentialBounds(tv, bounds, typeArgs)) {
        return false;
      }
    }
    return true;
  }

  private static boolean mentionsTypeVariable(Type type, TypeVariable<?> tv) {
    return tv.equals(type)
        || (type instanceof ParameterizedType pt
            && (mentionsTypeVariable(pt.getOwnerType(), tv)
                || Arrays.stream(pt.getActualTypeArguments())
                    .anyMatch(arg -> mentionsTypeVariable(arg, tv))))
        || (type instanceof WildcardType wt
            && (Arrays.stream(wt.getUpperBounds())
                    .anyMatch(bound -> mentionsTypeVariable(bound, tv))
                || Arrays.stream(wt.getLowerBounds())
                    .anyMatch(bound -> mentionsTypeVariable(bound, tv))))
        || (type instanceof GenericArrayType array
            && mentionsTypeVariable(array.getGenericComponentType(), tv));
  }

  private static Set<Class<?>> computeCommonSupertypes(List<Class<?>> types) {
    Set<Class<?>> common = supertypesOf(types.get(0));
    for (int i = 1; i < types.size(); i++) {
      common.retainAll(supertypesOf(types.get(i)));
    }
    return common;
  }

  private static Set<Class<?>> supertypesOf(Class<?> type) {
    Set<Class<?>> result = new LinkedHashSet<>();
    Deque<Class<?>> queue = new ArrayDeque<>();
    queue.add(type);
    result.add(type);
    while (!queue.isEmpty()) {
      Class<?> cur = queue.remove();
      Class<?> superCls = cur.getSuperclass();
      if (superCls != null && result.add(superCls)) {
        queue.add(superCls);
      }
      for (Class<?> iface : cur.getInterfaces()) {
        if (result.add(iface)) {
          queue.add(iface);
        }
      }
    }
    result.add(Object.class);
    return result;
  }

  private static Class<?> pickMostSpecificCommonSupertype(
      List<Class<?>> combined, Set<Class<?>> common) {
    Class<?> first = combined.get(0);
    boolean allSame = true;
    for (int i = 1; i < combined.size(); i++) {
      if (!combined.get(i).equals(first)) {
        allSame = false;
        break;
      }
    }
    if (allSame) {
      return first;
    }
    Class<?> best = null;
    for (Class<?> cand : common) {
      boolean hasStrictSubtype = false;
      for (Class<?> other : common) {
        if (!cand.equals(other) && cand.isAssignableFrom(other)) {
          hasStrictSubtype = true;
          break;
        }
      }
      if (!hasStrictSubtype) {
        if (best == null || (!cand.isInterface() && best.isInterface())) {
          best = cand;
        }
      }
    }
    return best;
  }

  private static boolean matchesProjection(
      TypeProjection input,
      ParameterizedType expected,
      TypeVariable<?> selfTv,
      TypeProjection selfActual,
      TypeArguments typeArgs,
      boolean allowUnchecked) {
    if (input.type() == null || !(expected.getRawType() instanceof Class<?> raw)) {
      return false;
    }
    Class<?> inputType = input.erasedType();
    if (!raw.isAssignableFrom(inputType)) {
      return false;
    }
    Map<TypeVariable<?>, Type> inputSuperMap;
    if (input.type() instanceof ParameterizedType pt) {
      if (raw == inputType
          && !sameProjectedType(
              pt.getOwnerType(), input.substitutions(),
              expected.getOwnerType(), typeArgs.substitutions())) {
        return false;
      }
      inputSuperMap = new HashMap<>();
      recordSupertype(pt, inputSuperMap, new HashSet<>());
    } else {
      inputSuperMap =
          hasRawTypeParameters(inputType) ? Map.of() : collectSupertypeTypeArgs(inputType);
    }
    Type[] expectedArgs = expected.getActualTypeArguments();
    TypeVariable<?>[] rawTvars = raw.getTypeParameters();
    // A non-generic input can also inherit the bound through a raw supertype.
    if (allowUnchecked && rawTvars.length > 0 && !inputSuperMap.containsKey(rawTvars[0])) {
      return true;
    }
    Map<TypeVariable<?>, Type> substitutions = inputSuperMap;
    if (!input.substitutions().isEmpty()) {
      substitutions = new HashMap<>(input.substitutions());
      substitutions.putAll(inputSuperMap);
    }
    for (int i = 0; i < rawTvars.length; i++) {
      if (!matchesTypeArg(
          inputSuperMap.get(rawTvars[i]),
          expectedArgs[i],
          substitutions,
          selfTv,
          selfActual,
          typeArgs,
          true)) {
        return false;
      }
    }
    return true;
  }

  private static boolean matchesTypeArg(
      Type actualArg,
      Type expectedArg,
      Map<TypeVariable<?>, Type> candSuperMap,
      TypeVariable<?> selfTv,
      TypeProjection selfActual,
      TypeArguments typeArgs,
      boolean allowWildcard) {
    actualArg = substituteType(actualArg, candSuperMap, new HashSet<>());
    expectedArg = substituteType(expectedArg, typeArgs.substitutions(), new HashSet<>());
    // When projecting a lower wildcard bound, its already-bound variables are the input.
    if (actualArg instanceof TypeVariable<?> tv) {
      TypeProjection inferred = typeArgs.inferred().get(tv);
      if (inferred != null) {
        actualArg = inferred.type();
        candSuperMap = inferred.substitutions();
      }
    }
    if (allowWildcard && expectedArg instanceof WildcardType wt) {
      Type[] lower = wt.getLowerBounds();
      Type[] upper = wt.getUpperBounds();
      boolean hasNonObjectUpper = false;
      for (Type ub : upper) {
        if (ub != Object.class) {
          hasNonObjectUpper = true;
          break;
        }
      }
      if (lower.length == 0 && !hasNonObjectUpper) {
        return true;
      }
      if (actualArg == null
          || (actualArg instanceof TypeVariable<?> tv && !typeArgs.isInferrable(tv, selfTv))) {
        return false;
      }
      // Other arguments or bounds may still fix variables used by this wildcard.
      typeArgs
          .wildcards()
          .add(
              new WildcardConstraint(
                  new TypeProjection(actualArg, candSuperMap), wt, selfTv, selfActual));
      return true;
    }
    if (actualArg == null) {
      return false;
    }
    if (actualArg instanceof TypeVariable<?> tv) {
      // Contravariant lower-bound projections swap formal/actual roles; only infer method/ctor
      // type variables from concrete non-wildcard counterparts, never unresolved raw inputs.
      if (!typeArgs.isInferrable(tv, selfTv)) {
        return false;
      }
      if (tv.equals(expectedArg)) {
        return true;
      }
      return bindInferredTypeVar(tv, expectedArg, typeArgs.substitutions(), typeArgs);
    }
    if (expectedArg instanceof TypeVariable<?> tv) {
      if (tv.equals(selfTv)) {
        return selfActual != null
            && sameProjectedType(
                actualArg, candSuperMap, selfActual.type(), selfActual.substitutions());
      }
      if (!typeArgs.isInferrable(tv, selfTv)) {
        return false;
      }
      // An invariant projection such as List<E> fixes E, not just its erased upper bound.
      return bindInferredTypeVar(tv, actualArg, candSuperMap, typeArgs);
    }
    if (expectedArg instanceof ParameterizedType ePt
        && actualArg instanceof ParameterizedType aPt
        && ePt.getRawType().equals(aPt.getRawType())) {
      if (!sameProjectedType(
          aPt.getOwnerType(), candSuperMap, ePt.getOwnerType(), typeArgs.substitutions())) {
        return false;
      }
      Type[] eArgs = ePt.getActualTypeArguments();
      Type[] aArgs = aPt.getActualTypeArguments();
      if (eArgs.length != aArgs.length) {
        return false;
      }
      for (int i = 0; i < eArgs.length; i++) {
        if (!matchesTypeArg(
            aArgs[i], eArgs[i], candSuperMap, selfTv, selfActual, typeArgs, false)) {
          return false;
        }
      }
      return true;
    }
    if (expectedArg instanceof GenericArrayType eArray) {
      Type component = arrayComponent(actualArg);
      return component != null
          && !(component instanceof Class<?> cls && cls.isPrimitive())
          && matchesTypeArg(
              component,
              eArray.getGenericComponentType(),
              candSuperMap,
              selfTv,
              selfActual,
              typeArgs,
              false);
    }
    if (expectedArg instanceof WildcardType eWt && actualArg instanceof WildcardType aWt) {
      // Under an invariant enclosing type, nested wildcards must match rather than vary.
      Type[] eLower = eWt.getLowerBounds();
      Type[] aLower = aWt.getLowerBounds();
      Type[] eUpper = eWt.getUpperBounds();
      Type[] aUpper = aWt.getUpperBounds();
      if (eLower.length != aLower.length || eUpper.length != aUpper.length) {
        return false;
      }
      for (int i = 0; i < eLower.length; i++) {
        if (!matchesTypeArg(
            aLower[i], eLower[i], candSuperMap, selfTv, selfActual, typeArgs, false)) {
          return false;
        }
      }
      for (int i = 0; i < eUpper.length; i++) {
        if (!matchesTypeArg(
            aUpper[i], eUpper[i], candSuperMap, selfTv, selfActual, typeArgs, false)) {
          return false;
        }
      }
      return true;
    }
    return sameProjectedType(actualArg, candSuperMap, expectedArg, typeArgs.substitutions());
  }

  private static boolean bindInferredTypeVar(
      TypeVariable<?> tv,
      Type boundType,
      Map<TypeVariable<?>, Type> boundSubs,
      TypeArguments typeArgs) {
    if (boundType == null
        || boundType instanceof WildcardType
        || hasUnresolvedTypeVariable(boundType, boundSubs)) {
      return false;
    }
    TypeProjection projected = new TypeProjection(boundType, boundSubs);
    TypeProjection previous = typeArgs.inferred().putIfAbsent(tv, projected);
    return previous == null
        || sameProjectedType(
            projected.type(), projected.substitutions(), previous.type(), previous.substitutions());
  }

  private static boolean hasUnresolvedTypeVariable(Type type, Map<TypeVariable<?>, Type> map) {
    type = substituteType(type, map, new HashSet<>());
    if (type instanceof TypeVariable<?>) {
      return true;
    }
    if (type instanceof ParameterizedType pt) {
      if (pt.getOwnerType() != null && hasUnresolvedTypeVariable(pt.getOwnerType(), map)) {
        return true;
      }
      for (Type arg : pt.getActualTypeArguments()) {
        if (hasUnresolvedTypeVariable(arg, map)) {
          return true;
        }
      }
    } else if (type instanceof WildcardType wt) {
      for (Type bound : wt.getUpperBounds()) {
        if (hasUnresolvedTypeVariable(bound, map)) {
          return true;
        }
      }
      for (Type bound : wt.getLowerBounds()) {
        if (hasUnresolvedTypeVariable(bound, map)) {
          return true;
        }
      }
    } else if (type instanceof GenericArrayType array) {
      return hasUnresolvedTypeVariable(array.getGenericComponentType(), map);
    }
    return false;
  }

  private record TypeArguments(
      Executable declaration,
      Map<TypeVariable<?>, Type> substitutions,
      Map<TypeVariable<?>, List<Class<?>>> directArgs,
      Map<TypeVariable<?>, Class<?>> unified,
      Map<TypeVariable<?>, TypeProjection> inferred,
      Map<TypeVariable<?>, List<TypeProjection>> lowerBounds,
      Map<TypeVariable<?>, List<TypeProjection>> upperBounds,
      List<WildcardConstraint> wildcards,
      boolean allowUnchecked) {
    boolean isInferrable(TypeVariable<?> tv, TypeVariable<?> selfTv) {
      return tv != null && !tv.equals(selfTv) && declaration.equals(tv.getGenericDeclaration());
    }

    TypeArguments fork(Map<TypeVariable<?>, Type> newSubstitutions) {
      return new TypeArguments(
          declaration,
          newSubstitutions,
          directArgs,
          unified,
          new HashMap<>(inferred),
          copyBoundMap(lowerBounds),
          copyBoundMap(upperBounds),
          new ArrayList<>(),
          allowUnchecked);
    }

    void mergeFrom(TypeArguments other) {
      inferred.putAll(other.inferred);
      for (var entry : other.lowerBounds.entrySet()) {
        for (TypeProjection bound : entry.getValue()) {
          addLowerBound(entry.getKey(), bound);
        }
      }
      for (var entry : other.upperBounds.entrySet()) {
        for (TypeProjection bound : entry.getValue()) {
          addUpperBound(entry.getKey(), bound);
        }
      }
    }

    boolean addLowerBound(TypeVariable<?> tv, TypeProjection bound) {
      return addBound(lowerBounds, tv, bound);
    }

    boolean addUpperBound(TypeVariable<?> tv, TypeProjection bound) {
      return addBound(upperBounds, tv, bound);
    }

    int constraintCount() {
      int count = inferred.size();
      for (List<TypeProjection> list : lowerBounds.values()) {
        count += list.size();
      }
      for (List<TypeProjection> list : upperBounds.values()) {
        count += list.size();
      }
      return count;
    }

    boolean isConstrained(TypeVariable<?> tv) {
      return inferred.containsKey(tv)
          || !lowerBounds.getOrDefault(tv, List.of()).isEmpty()
          || !upperBounds.getOrDefault(tv, List.of()).isEmpty()
          || !directArgs.getOrDefault(tv, List.of()).isEmpty();
    }

    private static boolean addBound(
        Map<TypeVariable<?>, List<TypeProjection>> map, TypeVariable<?> tv, TypeProjection bound) {
      if (tv == null || bound == null || bound.type() == null || tv.equals(bound.type())) {
        return false;
      }
      List<TypeProjection> list = map.computeIfAbsent(tv, k -> new ArrayList<>());
      for (TypeProjection existing : list) {
        if (sameProjectedType(
            existing.type(), existing.substitutions(), bound.type(), bound.substitutions())) {
          return false;
        }
      }
      list.add(bound);
      return true;
    }

    private static Map<TypeVariable<?>, List<TypeProjection>> copyBoundMap(
        Map<TypeVariable<?>, List<TypeProjection>> source) {
      Map<TypeVariable<?>, List<TypeProjection>> copy = new HashMap<>(source.size());
      for (var entry : source.entrySet()) {
        copy.put(entry.getKey(), new ArrayList<>(entry.getValue()));
      }
      return copy;
    }
  }

  private record WildcardConstraint(
      TypeProjection actual,
      WildcardType expected,
      TypeVariable<?> selfTv,
      TypeProjection selfActual) {}

  private record TypeProjection(Type type, Map<TypeVariable<?>, Type> substitutions) {
    Class<?> erasedType() {
      return eraseType(type, substitutions, Object.class, new HashSet<>());
    }
  }

  private static boolean sameProjectedType(
      Type a, Map<TypeVariable<?>, Type> aMap, Type b, Map<TypeVariable<?>, Type> bMap) {
    a = substituteType(a, aMap, new HashSet<>());
    b = substituteType(b, bMap, new HashSet<>());
    if (a instanceof ParameterizedType aPt && b instanceof ParameterizedType bPt) {
      return aPt.getRawType().equals(bPt.getRawType())
          && sameProjectedType(aPt.getOwnerType(), aMap, bPt.getOwnerType(), bMap)
          && sameProjectedTypes(
              aPt.getActualTypeArguments(), aMap, bPt.getActualTypeArguments(), bMap);
    }
    if (a instanceof WildcardType aWt && b instanceof WildcardType bWt) {
      return sameProjectedTypes(aWt.getLowerBounds(), aMap, bWt.getLowerBounds(), bMap)
          && sameProjectedTypes(aWt.getUpperBounds(), aMap, bWt.getUpperBounds(), bMap);
    }
    if (a instanceof GenericArrayType || b instanceof GenericArrayType) {
      Type aComponent = arrayComponent(a);
      Type bComponent = arrayComponent(b);
      return aComponent != null
          && bComponent != null
          && sameProjectedType(aComponent, aMap, bComponent, bMap);
    }
    return Objects.equals(a, b);
  }

  private static boolean sameProjectedTypes(
      Type[] a, Map<TypeVariable<?>, Type> aMap, Type[] b, Map<TypeVariable<?>, Type> bMap) {
    if (a.length != b.length) {
      return false;
    }
    for (int i = 0; i < a.length; i++) {
      if (!sameProjectedType(a[i], aMap, b[i], bMap)) {
        return false;
      }
    }
    return true;
  }

  private static Type arrayComponent(Type type) {
    if (type instanceof GenericArrayType array) {
      return array.getGenericComponentType();
    }
    return type instanceof Class<?> cls ? cls.getComponentType() : null;
  }

  private static boolean resolveTypeConstraints(TypeArguments typeArgs) {
    // Terminates because inferred bindings are write-once, addBound deduplicates via
    // sameProjectedType, and every projection comes from the finite signature/hierarchy Type graph.
    while (true) {
      int before = typeArgs.constraintCount();
      if (!processWildcards(typeArgs) || !reconcileConstraints(typeArgs)) {
        return false;
      }
      if (typeArgs.constraintCount() == before) {
        return true;
      }
    }
  }

  private static boolean processWildcards(TypeArguments typeArgs) {
    while (true) {
      int before = typeArgs.inferred().size();
      for (WildcardConstraint check : typeArgs.wildcards()) {
        if (!matchesWildcardBounds(
            check.actual(),
            check.expected().getLowerBounds(),
            check.expected().getUpperBounds(),
            check.selfTv(),
            check.selfActual(),
            typeArgs)) {
          return false;
        }
      }
      if (typeArgs.inferred().size() == before) {
        return true;
      }
    }
  }

  private static boolean matchesWildcardBounds(
      TypeProjection actual,
      Type[] lowers,
      Type[] uppers,
      TypeVariable<?> selfTv,
      TypeProjection selfActual,
      TypeArguments typeArgs) {
    for (Type lower : lowers) {
      TypeProjection bound =
          resolveBoundTypeArg(lower, typeArgs.substitutions(), selfTv, selfActual, typeArgs);
      if (bound == null || !isProjectedSubtype(bound, actual, typeArgs)) {
        return false;
      }
    }
    for (Type upper : uppers) {
      if (upper == Object.class) {
        continue;
      }
      TypeProjection bound =
          resolveBoundTypeArg(upper, typeArgs.substitutions(), selfTv, selfActual, typeArgs);
      if (bound == null || !isProjectedSubtype(actual, bound, typeArgs)) {
        return false;
      }
    }
    return true;
  }

  private static boolean reconcileConstraints(TypeArguments typeArgs) {
    for (TypeVariable<?> tv : typeArgs.declaration().getTypeParameters()) {
      if (!typeArgs.isConstrained(tv)) {
        continue;
      }
      TypeProjection exact = typeArgs.inferred().get(tv);
      List<TypeProjection> lowers =
          new ArrayList<>(typeArgs.lowerBounds().getOrDefault(tv, List.of()));
      List<TypeProjection> uppers =
          new ArrayList<>(typeArgs.upperBounds().getOrDefault(tv, List.of()));
      List<Class<?>> direct = typeArgs.directArgs().getOrDefault(tv, List.of());
      Type[] declaredBounds = tv.getBounds();

      if (exact != null) {
        Class<?> exactClass = exact.erasedType();
        for (Class<?> input : direct) {
          if (!exactClass.isAssignableFrom(input)) {
            return false;
          }
          if (exact.type() instanceof ParameterizedType pt) {
            var directCheck = typeArgs.fork(exact.substitutions());
            if (!matchesProjection(
                    new TypeProjection(input, Map.of()),
                    pt,
                    null,
                    null,
                    directCheck,
                    typeArgs.allowUnchecked())
                || !processWildcards(directCheck)) {
              return false;
            }
            typeArgs.mergeFrom(directCheck);
          }
        }
        for (TypeProjection lower : lowers) {
          if (lower.type() instanceof Class<?> cls && direct.contains(cls)) {
            continue;
          }
          if (!isProjectedSubtype(lower, exact, typeArgs)) {
            return false;
          }
        }
        for (TypeProjection upper : uppers) {
          if (!isProjectedSubtype(exact, upper, typeArgs)) {
            return false;
          }
        }
        for (Type bound : declaredBounds) {
          if (bound == Object.class) {
            continue;
          }
          Type subBound = substituteType(bound, typeArgs.substitutions(), new HashSet<>());
          if (mentionsTypeVariable(subBound, tv)) {
            if (!eraseType(subBound, typeArgs.substitutions(), Object.class, new HashSet<>())
                .isAssignableFrom(exactClass)) {
              return false;
            }
            if (subBound instanceof ParameterizedType pt) {
              var boundCheck = typeArgs.fork(typeArgs.substitutions());
              if (!matchesProjection(exact, pt, tv, exact, boundCheck, typeArgs.allowUnchecked())
                  || !processWildcards(boundCheck)) {
                return false;
              }
              typeArgs.mergeFrom(boundCheck);
            }
          } else if (subBound instanceof ParameterizedType pt && typeArgs.allowUnchecked()) {
            if (!eraseType(subBound, typeArgs.substitutions(), Object.class, new HashSet<>())
                .isAssignableFrom(exactClass)) {
              return false;
            }
            var boundCheck = typeArgs.fork(typeArgs.substitutions());
            if (!matchesProjection(exact, pt, tv, exact, boundCheck, true)
                || !processWildcards(boundCheck)) {
              return false;
            }
            typeArgs.mergeFrom(boundCheck);
          } else if (!isProjectedSubtype(
              exact, new TypeProjection(subBound, typeArgs.substitutions()), typeArgs)) {
            return false;
          }
        }
      } else {
        for (TypeProjection lower : lowers) {
          for (TypeProjection upper : uppers) {
            if (!isProjectedSubtype(lower, upper, typeArgs)) {
              return false;
            }
          }
        }
        List<TypeProjection> allUppers = new ArrayList<>(uppers);
        for (TypeProjection upper : uppers) {
          TypeProjection resolvedUpper = resolveProjection(upper, typeArgs);
          if (resolvedUpper.type() instanceof TypeVariable<?> uTv
              && typeArgs.isInferrable(uTv, null)) {
            propagateUpperBounds(tv, uTv, allUppers, typeArgs);
          }
        }
        List<TypeProjection> selfBounds = new ArrayList<>();
        for (Type bound : declaredBounds) {
          if (bound == Object.class) {
            continue;
          }
          Type subBound = substituteType(bound, typeArgs.substitutions(), new HashSet<>());
          TypeProjection boundProj = new TypeProjection(subBound, typeArgs.substitutions());
          if (mentionsTypeVariable(subBound, tv)) {
            selfBounds.add(boundProj);
            continue;
          }
          allUppers.add(boundProj);
          if (subBound instanceof TypeVariable<?> boundTv && typeArgs.isInferrable(boundTv, null)) {
            propagateUpperBounds(tv, boundTv, allUppers, typeArgs);
          }
          for (TypeProjection lower : lowers) {
            if (subBound instanceof ParameterizedType pt
                && typeArgs.allowUnchecked()
                && lower.type() instanceof Class<?> cls
                && direct.contains(cls)) {
              var boundCheck = typeArgs.fork(typeArgs.substitutions());
              if (!matchesProjection(lower, pt, tv, null, boundCheck, true)
                  || !processWildcards(boundCheck)) {
                return false;
              }
              typeArgs.mergeFrom(boundCheck);
            } else if (!isProjectedSubtype(lower, boundProj, typeArgs)) {
              return false;
            }
          }
        }
        for (int i = 0; i < allUppers.size(); i++) {
          for (int j = i + 1; j < allUppers.size(); j++) {
            if (!areUpperBoundsCompatible(allUppers.get(i), allUppers.get(j), typeArgs)) {
              return false;
            }
          }
        }
        for (TypeProjection selfBound : selfBounds) {
          if (!isErasedUpperBoundCompatibleWithAll(selfBound, allUppers, typeArgs)) {
            return false;
          }
        }
      }
    }
    return true;
  }

  private static void propagateUpperBounds(
      TypeVariable<?> tv,
      TypeVariable<?> targetTv,
      List<TypeProjection> allUppers,
      TypeArguments typeArgs) {
    Deque<TypeVariable<?>> queue = new ArrayDeque<>();
    Set<TypeVariable<?>> visited = new HashSet<>();
    visited.add(tv);
    if (visited.add(targetTv)) {
      queue.add(targetTv);
    }
    while (!queue.isEmpty()) {
      TypeVariable<?> cur = queue.remove();
      TypeProjection curExact = typeArgs.inferred().get(cur);
      if (curExact != null) {
        if (typeArgs.addUpperBound(tv, curExact)) {
          allUppers.add(curExact);
        }
        continue;
      }
      for (TypeProjection transitive : typeArgs.upperBounds().getOrDefault(cur, List.of())) {
        if (typeArgs.addUpperBound(tv, transitive)) {
          allUppers.add(transitive);
        }
        TypeProjection resolved = resolveProjection(transitive, typeArgs);
        if (resolved.type() instanceof TypeVariable<?> nextTv
            && typeArgs.isInferrable(nextTv, null)
            && visited.add(nextTv)) {
          queue.add(nextTv);
        }
      }
      for (Type bound : cur.getBounds()) {
        if (bound == Object.class) {
          continue;
        }
        Type subBound = substituteType(bound, typeArgs.substitutions(), new HashSet<>());
        if (mentionsTypeVariable(subBound, cur)) {
          continue;
        }
        TypeProjection boundProj = new TypeProjection(subBound, typeArgs.substitutions());
        if (typeArgs.addUpperBound(tv, boundProj)) {
          allUppers.add(boundProj);
        }
        if (subBound instanceof TypeVariable<?> nextTv
            && typeArgs.isInferrable(nextTv, null)
            && visited.add(nextTv)) {
          queue.add(nextTv);
        }
      }
    }
  }

  private static boolean isErasedUpperBoundCompatibleWithAll(
      TypeProjection bound, List<TypeProjection> allUppers, TypeArguments typeArgs) {
    Class<?> c1 = bound.erasedType();
    for (TypeProjection upper : allUppers) {
      TypeProjection resolved = resolveProjection(upper, typeArgs);
      if (resolved.type() instanceof TypeVariable<?> || resolved.type() instanceof WildcardType) {
        continue;
      }
      Class<?> c2 = resolved.erasedType();
      if (c1.isArray() || c2.isArray()) {
        if (!c1.isAssignableFrom(c2) && !c2.isAssignableFrom(c1)) {
          return false;
        }
      } else if (!c1.isInterface()
          && !c2.isInterface()
          && !c1.isAssignableFrom(c2)
          && !c2.isAssignableFrom(c1)) {
        return false;
      }
    }
    return true;
  }

  private static boolean areUpperBoundsCompatible(
      TypeProjection a, TypeProjection b, TypeArguments typeArgs) {
    a = resolveProjection(a, typeArgs);
    b = resolveProjection(b, typeArgs);
    if (a.type() instanceof TypeVariable<?>
        || b.type() instanceof TypeVariable<?>
        || a.type() instanceof WildcardType
        || b.type() instanceof WildcardType) {
      return true;
    }
    Class<?> c1 = a.erasedType();
    Class<?> c2 = b.erasedType();
    if (c1.isArray() || c2.isArray() || c1.isAssignableFrom(c2) || c2.isAssignableFrom(c1)) {
      return isUpperBoundSubtypeCompatible(a, b, c1, c2, typeArgs);
    }
    if (!c1.isInterface() && !c2.isInterface()) {
      return false;
    }
    return areCommonParameterizedSupertypesCompatible(a, b, typeArgs);
  }

  private static boolean isUpperBoundSubtypeCompatible(
      TypeProjection a, TypeProjection b, Class<?> c1, Class<?> c2, TypeArguments typeArgs) {
    boolean aCanSubB = c2.isAssignableFrom(c1);
    boolean bCanSubA = c1.isAssignableFrom(c2);
    if (!aCanSubB && !bCanSubA) {
      return false;
    }
    if (hasUnresolvedProjection(a, typeArgs) && hasUnresolvedProjection(b, typeArgs)) {
      return true;
    }
    if (aCanSubB && !bCanSubA) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      if (!isProjectedSubtype(a, b, trial) || !processWildcards(trial)) {
        return false;
      }
      typeArgs.mergeFrom(trial);
      return true;
    }
    if (bCanSubA && !aCanSubB) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      if (!isProjectedSubtype(b, a, trial) || !processWildcards(trial)) {
        return false;
      }
      typeArgs.mergeFrom(trial);
      return true;
    }
    var abTrial = typeArgs.fork(typeArgs.substitutions());
    boolean ab = isProjectedSubtype(a, b, abTrial) && processWildcards(abTrial);
    var baTrial = typeArgs.fork(typeArgs.substitutions());
    boolean ba = isProjectedSubtype(b, a, baTrial) && processWildcards(baTrial);
    if (!ab && !ba) {
      return false;
    }
    if (ab && !ba) {
      typeArgs.mergeFrom(abTrial);
    } else if (ba && !ab) {
      typeArgs.mergeFrom(baTrial);
    } else if (abTrial.inferred().size() > typeArgs.inferred().size()
        && abTrial.inferred().keySet().equals(baTrial.inferred().keySet())) {
      boolean sameInferred = true;
      for (var entry : abTrial.inferred().entrySet()) {
        if (typeArgs.inferred().containsKey(entry.getKey())) {
          continue;
        }
        TypeProjection other = baTrial.inferred().get(entry.getKey());
        if (other == null
            || !sameProjectedType(
                entry.getValue().type(),
                entry.getValue().substitutions(),
                other.type(),
                other.substitutions())) {
          sameInferred = false;
          break;
        }
      }
      if (sameInferred) {
        for (var entry : abTrial.inferred().entrySet()) {
          typeArgs.inferred().putIfAbsent(entry.getKey(), entry.getValue());
        }
      }
    }
    return true;
  }

  private static boolean areCommonParameterizedSupertypesCompatible(
      TypeProjection a, TypeProjection b, TypeArguments typeArgs) {
    Map<Class<?>, TypeProjection> aParamSupers = new HashMap<>();
    for (TypeProjection sup : collectSupertypes(a)) {
      if (sup.type() instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
        aParamSupers.putIfAbsent(raw, sup);
      }
    }
    if (aParamSupers.isEmpty()) {
      return true;
    }
    for (TypeProjection bSup : collectSupertypes(b)) {
      if (!(bSup.type() instanceof ParameterizedType bPt)
          || !(bPt.getRawType() instanceof Class<?> raw)) {
        continue;
      }
      TypeProjection aSup = aParamSupers.get(raw);
      if (aSup == null) {
        continue;
      }
      ParameterizedType aPt = (ParameterizedType) aSup.type();
      if (!sameProjectedType(
          aPt.getOwnerType(), aSup.substitutions(), bPt.getOwnerType(), bSup.substitutions())) {
        return false;
      }
      Type[] aArgs = aPt.getActualTypeArguments();
      Type[] bArgs = bPt.getActualTypeArguments();
      if (aArgs.length != bArgs.length) {
        return false;
      }
      for (int i = 0; i < aArgs.length; i++) {
        TypeProjection aArg =
            resolveProjection(new TypeProjection(aArgs[i], aSup.substitutions()), typeArgs);
        TypeProjection bArg =
            resolveProjection(new TypeProjection(bArgs[i], bSup.substitutions()), typeArgs);
        if (aArg.type() instanceof WildcardType || bArg.type() instanceof WildcardType) {
          continue;
        }
        if (hasUnresolvedProjection(aArg, typeArgs) && hasUnresolvedProjection(bArg, typeArgs)) {
          continue;
        }
        var trial = typeArgs.fork(bArg.substitutions());
        if (!matchesTypeArg(
            aArg.type(), bArg.type(), aArg.substitutions(), null, null, trial, false)) {
          return false;
        }
        typeArgs.mergeFrom(trial);
      }
    }
    return true;
  }

  private static boolean hasUnresolvedProjection(
      TypeProjection projection, TypeArguments typeArgs) {
    return hasUnresolvedProjection(
        projection.type(), projection.substitutions(), typeArgs, new HashSet<>());
  }

  private static boolean hasUnresolvedProjection(
      Type type,
      Map<TypeVariable<?>, Type> map,
      TypeArguments typeArgs,
      Set<TypeVariable<?>> seen) {
    if (type == null) {
      return false;
    }
    if (type instanceof TypeVariable<?> tv) {
      if (!seen.add(tv)) {
        return false;
      }
      Type mapped = map.get(tv);
      if (mapped != null) {
        return hasUnresolvedProjection(mapped, map, typeArgs, seen);
      }
      TypeProjection inferred = typeArgs.inferred().get(tv);
      if (inferred != null) {
        return hasUnresolvedProjection(inferred.type(), inferred.substitutions(), typeArgs, seen);
      }
      return true;
    }
    if (type instanceof ParameterizedType pt) {
      if (pt.getOwnerType() != null
          && hasUnresolvedProjection(pt.getOwnerType(), map, typeArgs, seen)) {
        return true;
      }
      for (Type arg : pt.getActualTypeArguments()) {
        if (hasUnresolvedProjection(arg, map, typeArgs, seen)) {
          return true;
        }
      }
    } else if (type instanceof WildcardType wt) {
      for (Type bound : wt.getUpperBounds()) {
        if (hasUnresolvedProjection(bound, map, typeArgs, seen)) {
          return true;
        }
      }
      for (Type bound : wt.getLowerBounds()) {
        if (hasUnresolvedProjection(bound, map, typeArgs, seen)) {
          return true;
        }
      }
    } else if (type instanceof GenericArrayType array) {
      return hasUnresolvedProjection(array.getGenericComponentType(), map, typeArgs, seen);
    }
    return false;
  }

  private static TypeProjection resolveProjection(
      TypeProjection projection, TypeArguments typeArgs) {
    Type resolved = substituteType(projection.type(), projection.substitutions(), new HashSet<>());
    if (resolved instanceof TypeVariable<?> tv) {
      TypeProjection inferred = typeArgs.inferred().get(tv);
      if (inferred != null) {
        return inferred;
      }
    }
    return resolved == projection.type()
        ? projection
        : new TypeProjection(resolved, projection.substitutions());
  }

  private static boolean isProjectedSubtype(
      TypeProjection subtype, TypeProjection supertype, TypeArguments typeArgs) {
    subtype = resolveProjection(subtype, typeArgs);
    supertype = resolveProjection(supertype, typeArgs);
    if (subtype.type() instanceof WildcardType) {
      Set<WildcardType> seen = new HashSet<>();
      while (subtype.type() instanceof WildcardType wt) {
        if (!seen.add(wt)) {
          return false;
        }
        subtype =
            resolveProjection(
                new TypeProjection(wt.getUpperBounds()[0], subtype.substitutions()), typeArgs);
      }
    }
    if (supertype.type() instanceof WildcardType wt) {
      Type[] lower = wt.getLowerBounds();
      return lower.length > 0
          && isProjectedSubtype(
              subtype, new TypeProjection(lower[0], supertype.substitutions()), typeArgs);
    }
    if (subtype.type() instanceof TypeVariable<?> subTv) {
      if (!typeArgs.isInferrable(subTv, null)) {
        return false;
      }
      if (subTv.equals(supertype.type())) {
        return true;
      }
      if (supertype.type() instanceof TypeVariable<?> supTv) {
        if (!typeArgs.isInferrable(supTv, null)) {
          return false;
        }
        typeArgs.addUpperBound(subTv, supertype);
        typeArgs.addLowerBound(supTv, subtype);
        return true;
      }
      typeArgs.addUpperBound(subTv, supertype);
      return true;
    }
    if (supertype.type() instanceof TypeVariable<?> supTv) {
      if (!typeArgs.isInferrable(supTv, null)) {
        return false;
      }
      typeArgs.addLowerBound(supTv, subtype);
      return true;
    }
    Type superComp = arrayComponent(supertype.type());
    if (superComp != null) {
      Type subComp = arrayComponent(subtype.type());
      if (subComp == null) {
        return false;
      }
      boolean subPrim = subComp instanceof Class<?> cls && cls.isPrimitive();
      boolean superPrim = superComp instanceof Class<?> cls && cls.isPrimitive();
      if (subPrim || superPrim) {
        return subComp.equals(superComp);
      }
      TypeProjection resolvedSub =
          resolveBoundTypeArg(subComp, subtype.substitutions(), null, null, typeArgs);
      TypeProjection resolvedSuper =
          resolveBoundTypeArg(superComp, supertype.substitutions(), null, null, typeArgs);
      return resolvedSub != null
          && resolvedSuper != null
          && isProjectedSubtype(resolvedSub, resolvedSuper, typeArgs);
    }
    if (!supertype.erasedType().isAssignableFrom(subtype.erasedType())) {
      return false;
    }
    if (supertype.type() instanceof ParameterizedType pt) {
      var nested = typeArgs.fork(supertype.substitutions());
      if (!matchesProjection(subtype, pt, null, null, nested, false) || !processWildcards(nested)) {
        return false;
      }
      typeArgs.mergeFrom(nested);
      return true;
    }
    return true;
  }

  private static boolean satisfiesSelfReferentialBounds(
      TypeVariable<?> tv, Type[] bounds, TypeArguments typeArgs) {
    List<TypeProjection> lowers = typeArgs.lowerBounds().getOrDefault(tv, List.of());
    TypeProjection seed = null;
    for (TypeProjection lower : lowers) {
      TypeProjection resolved = resolveProjection(lower, typeArgs);
      if (!(resolved.type() instanceof TypeVariable<?>)) {
        seed = resolved;
        break;
      }
    }
    List<TypeProjection> uppers = typeArgs.upperBounds().getOrDefault(tv, List.of());
    if (seed == null) {
      return satisfiesUpperOnlySelfReferentialBounds(tv, uppers, bounds, typeArgs);
    }
    for (TypeProjection candidate : collectSupertypes(seed)) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      if (matchesSelfReferentialCandidate(tv, candidate, lowers, uppers, bounds, trial)
          && resolveTypeConstraints(trial)) {
        typeArgs.mergeFrom(trial);
        return true;
      }
    }
    return false;
  }

  private static boolean matchesSelfReferentialCandidate(
      TypeVariable<?> tv,
      TypeProjection candidate,
      List<TypeProjection> lowers,
      List<TypeProjection> uppers,
      Type[] bounds,
      TypeArguments trial) {
    for (TypeProjection lower : lowers) {
      if (!isProjectedSubtype(lower, candidate, trial)) {
        return false;
      }
    }
    for (TypeProjection upper : uppers) {
      if (!isProjectedSubtype(candidate, upper, trial)) {
        return false;
      }
    }
    for (Type bound : bounds) {
      if (bound == Object.class) {
        continue;
      }
      Type subBound = substituteType(bound, trial.substitutions(), new HashSet<>());
      if (mentionsTypeVariable(subBound, tv)) {
        if (!eraseType(subBound, trial.substitutions(), Object.class, new HashSet<>())
            .isAssignableFrom(candidate.erasedType())) {
          return false;
        }
        if (subBound instanceof ParameterizedType pt
            && !matchesProjection(candidate, pt, tv, candidate, trial, trial.allowUnchecked())) {
          return false;
        }
      } else if (!isProjectedSubtype(
          candidate, new TypeProjection(subBound, trial.substitutions()), trial)) {
        return false;
      }
    }
    return true;
  }

  private static boolean satisfiesUpperOnlySelfReferentialBounds(
      TypeVariable<?> tv, List<TypeProjection> rawUppers, Type[] bounds, TypeArguments typeArgs) {
    List<TypeProjection> concreteUppers = collectConcreteUppers(tv, rawUppers, bounds, typeArgs);
    if (concreteUppers.isEmpty()) {
      return true;
    }
    for (Type bound : bounds) {
      if (bound == Object.class) {
        continue;
      }
      Type subBound = substituteType(bound, typeArgs.substitutions(), new HashSet<>());
      if (!mentionsTypeVariable(subBound, tv)
          || !(subBound instanceof ParameterizedType pt)
          || !(pt.getRawType() instanceof Class<?> raw)) {
        continue;
      }
      for (TypeProjection u : concreteUppers) {
        if (!raw.isAssignableFrom(u.erasedType()) || isUnboundedParameterized(u, raw)) {
          continue;
        }
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (!matchesProjection(u, pt, null, null, trial, typeArgs.allowUnchecked())) {
          return false;
        }
        TypeProjection witness = trial.inferred().get(tv);
        if (witness != null) {
          // An invariant self-referential bound (e.g. Comparable<E>) uniquely determines tv.
          if (matchesSelfReferentialCandidate(tv, witness, List.of(), rawUppers, bounds, trial)
              && resolveTypeConstraints(trial)) {
            typeArgs.mergeFrom(trial);
            return true;
          }
          return false;
        }
        for (WildcardConstraint check : trial.wildcards()) {
          if (!satisfiesUpperOnlyWildcard(tv, check, concreteUppers, trial)) {
            return false;
          }
        }
      }
    }
    return true;
  }

  private static List<TypeProjection> collectConcreteUppers(
      TypeVariable<?> tv, List<TypeProjection> rawUppers, Type[] bounds, TypeArguments typeArgs) {
    List<TypeProjection> concrete = new ArrayList<>();
    for (TypeProjection upper : rawUppers) {
      addConcreteUpper(resolveProjection(upper, typeArgs), concrete);
    }
    for (Type bound : bounds) {
      if (bound == Object.class) {
        continue;
      }
      Type subBound = substituteType(bound, typeArgs.substitutions(), new HashSet<>());
      if (!mentionsTypeVariable(subBound, tv)) {
        addConcreteUpper(
            resolveProjection(new TypeProjection(subBound, typeArgs.substitutions()), typeArgs),
            concrete);
      }
    }
    return concrete;
  }

  private static void addConcreteUpper(TypeProjection resolved, List<TypeProjection> target) {
    if (resolved.type() != null
        && resolved.type() != Object.class
        && !(resolved.type() instanceof TypeVariable<?>)
        && !(resolved.type() instanceof WildcardType)) {
      target.add(resolved);
    }
  }

  private static boolean satisfiesUpperOnlyWildcard(
      TypeVariable<?> tv,
      WildcardConstraint check,
      List<TypeProjection> concreteUppers,
      TypeArguments typeArgs) {
    Type[] lowers = check.expected().getLowerBounds();
    Type[] uppers = check.expected().getUpperBounds();
    if (!mentionsTypeVariable(check.expected(), tv)) {
      var fork = typeArgs.fork(typeArgs.substitutions());
      return matchesWildcardBounds(check.actual(), lowers, uppers, null, null, fork)
          && processWildcards(fork);
    }
    if (lowers.length > 0) {
      // For Comparable<? super E>, the intersection witness bounded by concreteUppers satisfies
      // Y <: actual iff at least one upper bound u2 satisfies u2 <: actual.
      for (TypeProjection u2 : concreteUppers) {
        var fork = typeArgs.fork(typeArgs.substitutions());
        fork.inferred().put(tv, u2);
        if (matchesWildcardBounds(check.actual(), lowers, new Type[0], tv, u2, fork)
            && processWildcards(fork)) {
          return true;
        }
      }
      return false;
    }
    // For covariant self-bounds (e.g. Prod<? extends E>), actual <: Y requires actual <: u2 for
    // every upper bound u2.
    for (TypeProjection u2 : concreteUppers) {
      var fork = typeArgs.fork(typeArgs.substitutions());
      fork.inferred().put(tv, u2);
      if (!matchesWildcardBounds(check.actual(), new Type[0], uppers, tv, u2, fork)
          || !processWildcards(fork)) {
        return false;
      }
    }
    return true;
  }

  private static boolean isUnboundedParameterized(TypeProjection u, Class<?> raw) {
    if (!(u.type() instanceof ParameterizedType uPt) || !raw.equals(uPt.getRawType())) {
      return false;
    }
    for (Type arg : uPt.getActualTypeArguments()) {
      Type sub = substituteType(arg, u.substitutions(), new HashSet<>());
      if (!(sub instanceof WildcardType wt) || wt.getLowerBounds().length > 0) {
        return false;
      }
      for (Type ub : wt.getUpperBounds()) {
        if (ub != Object.class) {
          return false;
        }
      }
    }
    return true;
  }

  private static List<TypeProjection> collectSupertypes(TypeProjection root) {
    List<TypeProjection> result = new ArrayList<>();
    Set<Class<?>> visited = new HashSet<>();
    Deque<TypeProjection> queue = new ArrayDeque<>();
    queue.add(root);
    while (!queue.isEmpty()) {
      TypeProjection cur = queue.remove();
      Class<?> raw = cur.erasedType();
      if (!visited.add(raw)) {
        continue;
      }
      result.add(cur);
      if (raw == Object.class) {
        continue;
      }
      Map<TypeVariable<?>, Type> nextSubs = cur.substitutions();
      if (cur.type() instanceof ParameterizedType pt) {
        Map<TypeVariable<?>, Type> merged = new HashMap<>(cur.substitutions());
        TypeVariable<?>[] tvars = raw.getTypeParameters();
        Type[] targs = pt.getActualTypeArguments();
        int count = Math.min(tvars.length, targs.length);
        for (int i = 0; i < count; i++) {
          merged.put(tvars[i], substituteType(targs[i], cur.substitutions(), new HashSet<>()));
        }
        nextSubs = merged;
      } else if (hasRawTypeParameters(raw)) {
        continue;
      }
      Type superCls = raw.getGenericSuperclass();
      if (superCls != null) {
        queue.add(new TypeProjection(superCls, nextSubs));
      }
      for (Type iface : raw.getGenericInterfaces()) {
        queue.add(new TypeProjection(iface, nextSubs));
      }
    }
    return result;
  }

  private static TypeProjection resolveBoundTypeArg(
      Type type,
      Map<TypeVariable<?>, Type> subs,
      TypeVariable<?> selfTv,
      TypeProjection selfActual,
      TypeArguments typeArgs) {
    type = substituteType(type, subs, new HashSet<>());
    if (type == null) {
      return null;
    }
    if (type.equals(selfTv)) {
      return selfActual;
    }
    if (type instanceof TypeVariable<?> tv) {
      TypeProjection inferred = typeArgs.inferred().get(tv);
      if (inferred != null) {
        return inferred;
      }
      // Direct parameters of type T only constrain T from below. Unlike an invariant argument
      // such as List<T>, their common supertype need not be the one javac infers for this call.
      Class<?> unified = selfTv == null ? null : typeArgs.unified().get(tv);
      if (unified != null) {
        return new TypeProjection(unified, Map.of());
      }
      return new TypeProjection(tv, subs);
    }
    return new TypeProjection(type, subs);
  }

  private record ErasedCandidate(Method method, Method declaration, boolean varArgs) {}

  private record CandidateExecutable(
      Executable executable,
      Executable declaration,
      boolean varArgs,
      Class<?>[] resolvedParamTypes,
      Class<?> resolvedReturnType) {}

  private record ScoredCandidate(
      CandidateExecutable candidate,
      Executable executable,
      boolean usedVarArgs,
      int fixedParamCount,
      int totalScore,
      Class<?>[] effectiveParamTypes) {}

  private ResolveResult selectBestOverload(
      List<CandidateExecutable> candidates,
      Map<TypeVariable<?>, Type> superTypeMap,
      List<CobolArg> args,
      String memberLabel,
      String ownerName) {
    // Phase 1: Fixed-arity match
    List<ScoredCandidate> phase1 = new ArrayList<>();
    boolean anyArityMatched = false;
    boolean trailingNull =
        !args.isEmpty() && args.get(args.size() - 1).kind() == CobolArgKind.NULL_LITERAL;
    for (CandidateExecutable cand : candidates) {
      Executable exec = cand.executable();
      Class<?>[] params = cand.resolvedParamTypes();
      if (params.length != args.size()) {
        continue;
      }
      if (cand.varArgs() && trailingNull) {
        // Route single-NULL varargs through Phase 2 so it emits `new T[] { (T) null }` rather
        // than `(T[]) null` and competes cleanly against fixed-arity overloads.
        continue;
      }
      anyArityMatched = true;
      int total = scoreFixed(args, params);
      if (total >= 0
          && satisfiesGenericParameters(
              cand.declaration(), superTypeMap, args, params, false, params.length)) {
        phase1.add(new ScoredCandidate(cand, exec, false, params.length, total, params));
      }
    }
    if (!phase1.isEmpty()) {
      return resolvePhase1(candidates, phase1, superTypeMap, args, memberLabel, ownerName);
    }

    // Phase 2: Varargs match (only if Phase 1 yielded 0 compatible candidates)
    List<CandidateExecutable> allVarArgs = new ArrayList<>();
    List<ScoredCandidate> phase2 = new ArrayList<>();
    for (CandidateExecutable cand : candidates) {
      if (!cand.varArgs()) {
        continue;
      }
      Executable exec = cand.executable();
      Class<?>[] params = cand.resolvedParamTypes();
      int fixed = params.length - 1;
      if (args.size() < fixed) {
        continue;
      }
      anyArityMatched = true;
      allVarArgs.add(cand);
      Class<?> varArgComponent = params[fixed].getComponentType();
      Class<?>[] effective = new Class<?>[args.size()];
      int total = 0;
      boolean ok = true;
      for (int i = 0; i < args.size(); i++) {
        Class<?> targetType = i < fixed ? params[i] : varArgComponent;
        effective[i] = targetType;
        // Keep inaccessible non-NULL varargs candidates in Phase 2 so JLS §15.12.2.5 specificity
        // and post-selection accessibility checks match javac.
        int s = scoreArg(args.get(i), targetType, true);
        if (s < 0) {
          ok = false;
          break;
        }
        total += s;
      }
      if (ok
          && satisfiesGenericParameters(
              cand.declaration(), superTypeMap, args, effective, true, fixed)) {
        phase2.add(new ScoredCandidate(cand, exec, true, fixed, total, effective));
      }
    }
    if (!phase2.isEmpty()) {
      return resolvePhase2VarArgs(
          candidates, allVarArgs, phase2, superTypeMap, args, memberLabel, ownerName);
    }

    if (!anyArityMatched) {
      return new ResolveResult.NotFound(
          "No overload of "
              + memberLabel
              + " on '"
              + ownerName
              + "' accepts "
              + args.size()
              + " argument(s)");
    }
    return new ResolveResult.NotFound(
        "No compatible overload of "
            + memberLabel
            + " on '"
            + ownerName
            + "' matches the provided argument types");
  }

  private ResolveResult resolvePhase2VarArgs(
      List<CandidateExecutable> candidates,
      List<CandidateExecutable> allVarArgs,
      List<ScoredCandidate> phase2,
      Map<TypeVariable<?>, Type> superTypeMap,
      List<CobolArg> args,
      String memberLabel,
      String ownerName) {
    List<ScoredCandidate> tied = bestScoredCandidates(phase2);
    ScoredCandidate initialWinner = pickMostSpecific(tied);
    if (initialWinner == null) {
      return new ResolveResult.Ambiguous(formatSignatures(tied));
    }

    // Re-check JLS §15.12.2.5 specificity across every varargs overload applicable in javac to
    // the actual Java argument types emitted for initialWinner.
    Class<?>[] emittedArgTypes = emittedJavaArgTypes(args, initialWinner.effectiveParamTypes);
    List<ScoredCandidate> javaApplicable = new ArrayList<>();
    for (CandidateExecutable cand : allVarArgs) {
      Executable exec = cand.executable();
      Class<?>[] params = cand.resolvedParamTypes();
      int fixed = params.length - 1;
      Class<?> varArgComp = params[fixed].getComponentType();
      Class<?>[] effective = new Class<?>[args.size()];
      boolean applicable = true;
      for (int i = 0; i < emittedArgTypes.length; i++) {
        Class<?> targetType = i < fixed ? params[i] : varArgComp;
        effective[i] = targetType;
        if (!isJavaVarArgsArgApplicable(emittedArgTypes[i], targetType)) {
          applicable = false;
          break;
        }
      }
      if (applicable) {
        if (exec == initialWinner.executable) {
          javaApplicable.add(initialWinner);
        } else if (satisfiesGenericParameters(
            cand.declaration(), superTypeMap, emittedArgTypes, null, true, fixed, true)) {
          javaApplicable.add(new ScoredCandidate(cand, exec, true, fixed, 0, effective));
        }
      }
    }

    ScoredCandidate finalWinner = pickMostSpecific(javaApplicable);
    if (finalWinner == null) {
      return new ResolveResult.Ambiguous(formatSignatures(javaApplicable));
    }
    // An unchecked overload can shadow the scored varargs call, but cannot replace it.
    if (finalWinner != initialWinner
        && !satisfiesGenericParameters(
            finalWinner.candidate.declaration(),
            superTypeMap,
            emittedArgTypes,
            null,
            true,
            finalWinner.fixedParamCount,
            false)) {
      return shadowedOverload(
          initialWinner.executable, finalWinner.executable, memberLabel, ownerName);
    }
    Class<?>[] finalEmittedArgTypes = emittedJavaArgTypes(args, finalWinner.effectiveParamTypes);
    int fixed = finalWinner.fixedParamCount;
    Class<?>[] winnerParams = finalWinner.candidate.resolvedParamTypes();
    // A single NULL or array must be passed as one element, not as the varargs array.
    boolean direct =
        finalWinner.candidate.declaration().isVarArgs()
            && !(args.size() == fixed + 1
                && (args.get(fixed).kind() == CobolArgKind.NULL_LITERAL
                    || finalEmittedArgTypes[fixed].isArray()));
    Class<?>[] emittedCallTypes = finalEmittedArgTypes;
    boolean winnerStrict = true;
    if (!direct) {
      emittedCallTypes = Arrays.copyOf(finalEmittedArgTypes, fixed + 1);
      emittedCallTypes[fixed] = varArgComponentType(winnerParams, fixed, args).arrayType();
      for (int i = 0; i < fixed; i++) {
        if (!isSubtype(emittedCallTypes[i], winnerParams[i])) {
          winnerStrict = false;
        }
      }
    }

    for (CandidateExecutable cand : candidates) {
      if (cand.varArgs()) {
        continue;
      }
      Executable exec = cand.executable();
      Class<?>[] params = cand.resolvedParamTypes();
      if (params.length != emittedCallTypes.length) {
        continue;
      }
      boolean strict = true;
      boolean applicable = true;
      for (int i = 0; i < params.length; i++) {
        boolean nullLiteral =
            (direct || i < fixed) && args.get(i).kind() == CobolArgKind.NULL_LITERAL;
        if ((nullLiteral && params[i].isPrimitive())
            || !isJavaVarArgsArgApplicable(emittedCallTypes[i], params[i])) {
          applicable = false;
          break;
        }
        strict &= isSubtype(emittedCallTypes[i], params[i]);
      }
      // A direct call loses to any applicable fixed overload. A packed call competes
      // as fixed arity itself, first by strict/loose applicability and then specificity.
      if (!applicable
          || (!direct && winnerStrict && !strict)
          || !satisfiesGenericParameters(
              cand.declaration(),
              superTypeMap,
              emittedCallTypes,
              null,
              false,
              params.length,
              true)) {
        continue;
      }
      if (direct || (strict && !winnerStrict) || !isStrictlyMoreSpecific(winnerParams, params)) {
        return new ResolveResult.NotFound(
            "Varargs overload of "
                + memberLabel
                + " on '"
                + ownerName
                + "' is shadowed in Java by fixed-arity overload '"
                + formatSignature(exec)
                + "'");
      }
    }
    Class<?> varArgComponent =
        finalWinner.candidate.resolvedParamTypes()[finalWinner.fixedParamCount].getComponentType();
    if (!isAccessibleReturnType(varArgComponent)) {
      return new ResolveResult.NotFound(
          "Varargs element type '"
              + javaSourceTypeName(varArgComponent)
              + "' of "
              + memberLabel
              + " on '"
              + ownerName
              + "' is not publicly accessible");
    }
    return new ResolveResult.Found(
        finalWinner.executable,
        true,
        finalWinner.fixedParamCount,
        finalWinner.candidate.resolvedParamTypes(),
        finalWinner.candidate.resolvedReturnType(),
        direct);
  }

  static Class<?> varArgComponentType(Class<?>[] params, int fixed, List<CobolArg> args) {
    Class<?> component = params[fixed].getComponentType();
    if (args.size() == fixed + 1) {
      Class<?> emitted = emittedJavaArgType(args.get(fixed), component);
      if (emitted.isArray()) {
        return emitted;
      }
    }
    return component;
  }

  private ResolveResult resolvePhase1(
      List<CandidateExecutable> allCandidates,
      List<ScoredCandidate> phase1,
      Map<TypeVariable<?>, Type> superTypeMap,
      List<CobolArg> args,
      String memberLabel,
      String ownerName) {
    List<ScoredCandidate> tied = bestScoredCandidates(phase1);
    ScoredCandidate initialWinner = pickMostSpecific(tied);
    if (initialWinner == null) {
      return new ResolveResult.Ambiguous(formatSignatures(tied));
    }

    // Re-check JLS §15.12.2.2 (strict) / §15.12.2.3 (loose) + §15.12.2.5 specificity across all
    // fixed-arity overloads applicable in javac to the actual emitted Java argument types.
    Class<?>[] emittedArgTypes = emittedJavaArgTypes(args, initialWinner.effectiveParamTypes);
    List<ScoredCandidate> strictApplicable = new ArrayList<>();
    List<ScoredCandidate> looseApplicable = new ArrayList<>();
    for (CandidateExecutable cand : allCandidates) {
      Executable exec = cand.executable();
      Class<?>[] params = cand.resolvedParamTypes();
      if (params.length != args.size()) {
        continue;
      }
      boolean strictOk = true;
      boolean looseOk = true;
      for (int i = 0; i < args.size(); i++) {
        boolean isNull = args.get(i).kind() == CobolArgKind.NULL_LITERAL;
        boolean sOk =
            isNull
                ? !params[i].isPrimitive() && params[i].isAssignableFrom(emittedArgTypes[i])
                : isSubtype(emittedArgTypes[i], params[i]);
        if (!sOk) {
          strictOk = false;
        }
        boolean lOk =
            isNull
                ? !params[i].isPrimitive() && params[i].isAssignableFrom(emittedArgTypes[i])
                : isJavaVarArgsArgApplicable(emittedArgTypes[i], params[i]);
        if (!lOk) {
          looseOk = false;
          break;
        }
      }
      if (looseOk
          && exec != initialWinner.executable
          && !satisfiesGenericParameters(
              cand.declaration(),
              superTypeMap,
              emittedArgTypes,
              null,
              false,
              params.length,
              true)) {
        continue;
      }
      if (strictOk) {
        strictApplicable.add(
            exec == initialWinner.executable
                ? initialWinner
                : new ScoredCandidate(cand, exec, false, params.length, 0, params));
      }
      if (looseOk) {
        looseApplicable.add(
            exec == initialWinner.executable
                ? initialWinner
                : new ScoredCandidate(cand, exec, false, params.length, 0, params));
      }
    }

    List<ScoredCandidate> javaApplicable =
        !strictApplicable.isEmpty() ? strictApplicable : looseApplicable;
    if (javaApplicable.size() > 1) {
      ScoredCandidate finalWinner = pickMostSpecific(javaApplicable);
      if (finalWinner == null) {
        return new ResolveResult.Ambiguous(formatSignatures(javaApplicable));
      }
      if (finalWinner.executable != initialWinner.executable) {
        return shadowedOverload(
            initialWinner.executable, finalWinner.executable, memberLabel, ownerName);
      }
    }
    return new ResolveResult.Found(
        initialWinner.executable,
        initialWinner.usedVarArgs,
        initialWinner.fixedParamCount,
        initialWinner.candidate.resolvedParamTypes(),
        initialWinner.candidate.resolvedReturnType(),
        initialWinner.candidate.declaration().isVarArgs());
  }

  private static ResolveResult.NotFound shadowedOverload(
      Executable initialWinner, Executable finalWinner, String memberLabel, String ownerName) {
    return new ResolveResult.NotFound(
        "Overload '"
            + formatSignature(initialWinner)
            + "' of "
            + memberLabel
            + " on '"
            + ownerName
            + "' is shadowed in Java by '"
            + formatSignature(finalWinner)
            + "'");
  }

  private static List<ScoredCandidate> bestScoredCandidates(List<ScoredCandidate> scored) {
    int bestScore = Integer.MAX_VALUE;
    for (ScoredCandidate sc : scored) {
      if (sc.totalScore < bestScore) {
        bestScore = sc.totalScore;
      }
    }
    List<ScoredCandidate> tied = new ArrayList<>();
    for (ScoredCandidate sc : scored) {
      if (sc.totalScore == bestScore) {
        tied.add(sc);
      }
    }
    return tied;
  }

  private static ScoredCandidate pickMostSpecific(List<ScoredCandidate> candidates) {
    if (candidates.size() == 1) {
      return candidates.get(0);
    }
    for (ScoredCandidate candidate : candidates) {
      boolean strictlyBetterThanAll = true;
      for (ScoredCandidate other : candidates) {
        if (candidate == other) {
          continue;
        }
        if (!isStrictlyMoreSpecific(candidate, other)) {
          strictlyBetterThanAll = false;
          break;
        }
      }
      if (strictlyBetterThanAll) {
        return candidate;
      }
    }
    return null;
  }

  private static List<String> formatSignatures(List<ScoredCandidate> candidates) {
    List<String> sigs = new ArrayList<>(candidates.size());
    for (ScoredCandidate sc : candidates) {
      sigs.add(formatSignature(sc.executable));
    }
    return sigs;
  }

  private static boolean isStrictlyMoreSpecific(ScoredCandidate a, ScoredCandidate b) {
    if (!a.usedVarArgs && !b.usedVarArgs) {
      return isStrictlyMoreSpecific(a.effectiveParamTypes, b.effectiveParamTypes);
    }
    Class<?>[] aParams = a.candidate.resolvedParamTypes();
    Class<?>[] bParams = b.candidate.resolvedParamTypes();
    int len =
        Math.max(a.effectiveParamTypes.length, Math.max(a.fixedParamCount, b.fixedParamCount) + 1);
    boolean strictlyBetterInAtLeastOne = false;
    for (int i = 0; i < len; i++) {
      Class<?> ta =
          i < a.fixedParamCount ? aParams[i] : aParams[a.fixedParamCount].getComponentType();
      Class<?> tb =
          i < b.fixedParamCount ? bParams[i] : bParams[b.fixedParamCount].getComponentType();
      if (ta.equals(tb)) {
        continue;
      }
      if (isSubtype(ta, tb) && !isSubtype(tb, ta)) {
        strictlyBetterInAtLeastOne = true;
      } else {
        return false;
      }
    }
    return strictlyBetterInAtLeastOne;
  }

  private static boolean isStrictlyMoreSpecific(Class<?>[] a, Class<?>[] b) {
    if (a.length != b.length) {
      return false;
    }
    boolean strictlyBetterInAtLeastOne = false;
    for (int i = 0; i < a.length; i++) {
      if (a[i].equals(b[i])) {
        continue;
      }
      if (isSubtype(a[i], b[i]) && !isSubtype(b[i], a[i])) {
        strictlyBetterInAtLeastOne = true;
      } else {
        return false;
      }
    }
    return strictlyBetterInAtLeastOne;
  }

  private static Class<?>[] emittedJavaArgTypes(List<CobolArg> args, Class<?>[] targetParamTypes) {
    Class<?>[] emitted = new Class<?>[args.size()];
    for (int i = 0; i < emitted.length; i++) {
      emitted[i] = emittedJavaArgType(args.get(i), targetParamTypes[i]);
    }
    return emitted;
  }

  static Class<?> emittedJavaArgType(CobolArg arg, Class<?> targetParamType) {
    if (arg.kind() == CobolArgKind.NULL_LITERAL) {
      return targetParamType;
    }
    if (arg.kind() == CobolArgKind.OBJECT_REF) {
      return arg.objectClass() != null ? arg.objectClass() : Object.class;
    }
    if (targetParamType == byte[].class) {
      return byte[].class;
    }
    if (targetParamType == String.class || targetParamType == CharSequence.class) {
      return String.class;
    }
    if (targetParamType == byte.class) {
      return byte.class;
    }
    if (targetParamType == Byte.class) {
      return Byte.class;
    }
    if (targetParamType == short.class) {
      return short.class;
    }
    if (targetParamType == Short.class) {
      return Short.class;
    }
    if (targetParamType == int.class) {
      return int.class;
    }
    if (targetParamType == Integer.class) {
      return Integer.class;
    }
    if (targetParamType == long.class) {
      return long.class;
    }
    if (targetParamType == Long.class) {
      return Long.class;
    }
    if (targetParamType == boolean.class) {
      return boolean.class;
    }
    if (targetParamType == Boolean.class) {
      return Boolean.class;
    }
    if (targetParamType == float.class) {
      return float.class;
    }
    if (targetParamType == Float.class) {
      return Float.class;
    }
    if (targetParamType == double.class) {
      return double.class;
    }
    if (targetParamType == Double.class) {
      return Double.class;
    }
    if (targetParamType == BigDecimal.class) {
      return BigDecimal.class;
    }
    return switch (arg.kind()) {
      case ALPHA, GROUP -> String.class;
      case INT_32 -> int.class;
      case INT_64 -> long.class;
      case DECIMAL_UNSCALED, DECIMAL_SCALED -> BigDecimal.class;
      case FLOAT -> float.class;
      case DOUBLE -> double.class;
      default -> targetParamType;
    };
  }

  private static boolean isJavaVarArgsArgApplicable(Class<?> argType, Class<?> paramType) {
    if (isSubtype(argType, paramType)) {
      return true;
    }
    if (argType.isPrimitive() && !paramType.isPrimitive()) {
      Class<?> boxed = boxedType(argType);
      return boxed != null && paramType.isAssignableFrom(boxed);
    }
    if (!argType.isPrimitive() && paramType.isPrimitive()) {
      Class<?> unboxed = unboxedType(argType);
      return unboxed != null && isSubtype(unboxed, paramType);
    }
    return false;
  }

  private static boolean isSubtype(Class<?> sub, Class<?> sup) {
    if (sub.equals(sup)) {
      return true;
    }
    if (!sub.isPrimitive() && !sup.isPrimitive()) {
      return sup.isAssignableFrom(sub);
    }
    if (sub.isPrimitive() && sup.isPrimitive()) {
      return isPrimitiveWidening(sub, sup);
    }
    return false;
  }

  private static boolean isPrimitiveWidening(Class<?> from, Class<?> to) {
    if (from == byte.class) {
      return to == short.class
          || to == int.class
          || to == long.class
          || to == float.class
          || to == double.class;
    }
    if (from == short.class || from == char.class) {
      return to == int.class || to == long.class || to == float.class || to == double.class;
    }
    if (from == int.class) {
      return to == long.class || to == float.class || to == double.class;
    }
    if (from == long.class) {
      return to == float.class || to == double.class;
    }
    if (from == float.class) {
      return to == double.class;
    }
    return false;
  }

  private static Class<?> boxedType(Class<?> primitive) {
    if (primitive == boolean.class) return Boolean.class;
    if (primitive == byte.class) return Byte.class;
    if (primitive == short.class) return Short.class;
    if (primitive == char.class) return Character.class;
    if (primitive == int.class) return Integer.class;
    if (primitive == long.class) return Long.class;
    if (primitive == float.class) return Float.class;
    if (primitive == double.class) return Double.class;
    return null;
  }

  private static Class<?> unboxedType(Class<?> refType) {
    if (refType == Boolean.class) return boolean.class;
    if (refType == Byte.class) return byte.class;
    if (refType == Short.class) return short.class;
    if (refType == Character.class) return char.class;
    if (refType == Integer.class) return int.class;
    if (refType == Long.class) return long.class;
    if (refType == Float.class) return float.class;
    if (refType == Double.class) return double.class;
    return null;
  }

  private static int scoreFixed(List<CobolArg> args, Class<?>[] params) {
    int total = 0;
    for (int i = 0; i < args.size(); i++) {
      int s = scoreArg(args.get(i), params[i], true);
      if (s < 0) {
        return -1;
      }
      total += s;
    }
    return total;
  }

  public static int scoreArg(CobolArg arg, Class<?> paramType) {
    return scoreArg(arg, paramType, false);
  }

  private static int scoreArg(CobolArg arg, Class<?> paramType, boolean allowInaccessibleParam) {
    if (!isAccessibleReturnType(paramType)
        && (!allowInaccessibleParam || arg.kind() == CobolArgKind.NULL_LITERAL)) {
      return -1;
    }
    return switch (arg.kind()) {
      case ALPHA -> {
        if (paramType == String.class) yield 0;
        if (paramType == byte[].class) yield 1;
        if (paramType == CharSequence.class) yield 1;
        if (paramType == Object.class) yield 2;
        yield -1;
      }
      case GROUP -> {
        if (paramType == byte[].class) yield 0;
        if (paramType == String.class) yield 1;
        if (paramType == CharSequence.class) yield 2;
        if (paramType == Object.class) yield 3;
        yield -1;
      }
      case INT_32 -> {
        if (paramType == int.class) yield 0;
        if (paramType == long.class) yield 1;
        if (paramType == short.class) yield 2;
        if (paramType == byte.class) yield 3;
        if (paramType == Integer.class) yield 4;
        if (paramType == Long.class) yield 5;
        if (paramType == Short.class) yield 6;
        if (paramType == Byte.class) yield 7;
        if (paramType == double.class) yield 8;
        if (paramType == float.class) yield 9;
        if (paramType == BigDecimal.class) yield 10;
        if (paramType == boolean.class) yield 11;
        if (paramType == Boolean.class) yield 12;
        if (paramType == Number.class) yield 13;
        if (paramType == Object.class) yield 14;
        yield -1;
      }
      case INT_64 -> {
        if (paramType == long.class) yield 0;
        if (paramType == int.class) yield 1;
        if (paramType == short.class) yield 2;
        if (paramType == byte.class) yield 3;
        if (paramType == Long.class) yield 4;
        if (paramType == Integer.class) yield 5;
        if (paramType == Short.class) yield 6;
        if (paramType == Byte.class) yield 7;
        if (paramType == double.class) yield 8;
        if (paramType == float.class) yield 9;
        if (paramType == BigDecimal.class) yield 10;
        if (paramType == boolean.class) yield 11;
        if (paramType == Boolean.class) yield 12;
        if (paramType == Number.class) yield 13;
        if (paramType == Object.class) yield 14;
        yield -1;
      }
      case DECIMAL_UNSCALED -> {
        if (paramType == BigDecimal.class) yield 0;
        if (paramType == long.class) yield 1;
        if (paramType == int.class) yield 2;
        if (paramType == short.class) yield 3;
        if (paramType == byte.class) yield 4;
        if (paramType == double.class) yield 5;
        if (paramType == float.class) yield 6;
        if (paramType == Long.class) yield 7;
        if (paramType == Integer.class) yield 8;
        if (paramType == Double.class) yield 9;
        if (paramType == Float.class) yield 10;
        if (paramType == boolean.class) yield 11;
        if (paramType == Boolean.class) yield 12;
        if (paramType == Number.class) yield 13;
        if (paramType == Object.class) yield 14;
        yield -1;
      }
      case DECIMAL_SCALED -> {
        if (paramType == BigDecimal.class) yield 0;
        if (paramType == double.class) yield 1;
        if (paramType == float.class) yield 2;
        if (paramType == Double.class) yield 3;
        if (paramType == Float.class) yield 4;
        if (paramType == Number.class) yield 5;
        if (paramType == Object.class) yield 6;
        yield -1;
      }
      case FLOAT -> {
        if (paramType == float.class) yield 0;
        if (paramType == double.class) yield 1;
        if (paramType == Float.class) yield 2;
        if (paramType == Double.class) yield 3;
        if (paramType == BigDecimal.class) yield 4;
        if (paramType == Number.class) yield 5;
        if (paramType == Object.class) yield 6;
        yield -1;
      }
      case DOUBLE -> {
        if (paramType == double.class) yield 0;
        if (paramType == float.class) yield 1;
        if (paramType == Double.class) yield 2;
        if (paramType == Float.class) yield 3;
        if (paramType == BigDecimal.class) yield 4;
        if (paramType == Number.class) yield 5;
        if (paramType == Object.class) yield 6;
        yield -1;
      }
      case OBJECT_REF -> {
        if (paramType.isPrimitive()) yield -1;
        Class<?> argCls = arg.objectClass();
        if (argCls == null || !paramType.isAssignableFrom(argCls)) yield -1;
        if (paramType.equals(argCls)) yield 0;
        yield 1 + inheritanceDistance(argCls, paramType);
      }
      case NULL_LITERAL -> paramType.isPrimitive() ? -1 : 0;
    };
  }

  private static int inheritanceDistance(Class<?> sub, Class<?> sup) {
    if (sub.equals(sup)) {
      return 0;
    }
    if (sup.isInterface()) {
      Deque<Class<?>> queue = new ArrayDeque<>();
      Set<Class<?>> visited = new HashSet<>();
      queue.add(sub);
      visited.add(sub);
      int dist = 0;
      while (!queue.isEmpty()) {
        int levelSize = queue.size();
        dist++;
        for (int i = 0; i < levelSize; i++) {
          Class<?> cur = queue.remove();
          for (Class<?> iface : cur.getInterfaces()) {
            if (iface.equals(sup)) {
              return dist;
            }
            if (visited.add(iface)) {
              queue.add(iface);
            }
          }
          Class<?> superCls = cur.getSuperclass();
          if (superCls != null && visited.add(superCls)) {
            queue.add(superCls);
          }
        }
      }
      return dist + 1;
    }
    if (sub.isInterface() && sup == Object.class) {
      return maxInterfaceDepth(sub) + 1;
    }
    int dist = 0;
    Class<?> c = sub;
    while (c != null && !c.equals(sup)) {
      c = c.getSuperclass();
      dist++;
    }
    return dist;
  }

  private static int maxInterfaceDepth(Class<?> iface) {
    Deque<Class<?>> queue = new ArrayDeque<>();
    Set<Class<?>> visited = new HashSet<>();
    queue.add(iface);
    visited.add(iface);
    int depth = 0;
    while (!queue.isEmpty()) {
      int levelSize = queue.size();
      boolean pushed = false;
      for (int i = 0; i < levelSize; i++) {
        Class<?> cur = queue.remove();
        for (Class<?> superIface : cur.getInterfaces()) {
          if (visited.add(superIface)) {
            queue.add(superIface);
            pushed = true;
          }
        }
      }
      if (pushed) {
        depth++;
      }
    }
    return depth;
  }

  private static String formatSignature(Executable exec) {
    StringBuilder sb = new StringBuilder();
    sb.append(exec instanceof Constructor<?> ? "NEW" : exec.getName());
    sb.append('(');
    Class<?>[] params = exec.getParameterTypes();
    for (int i = 0; i < params.length; i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(javaSourceTypeName(params[i]));
    }
    sb.append(')');
    return sb.toString();
  }

  public static boolean isAccessibleReturnType(Class<?> cls) {
    if (cls == null) {
      return false;
    }
    if (cls == void.class || cls.isPrimitive()) {
      return true;
    }
    Class<?> current = cls;
    while (current.isArray()) {
      current = current.getComponentType();
    }
    return current.isPrimitive() || isPubliclyAccessible(current);
  }

  public static String javaSourceTypeName(Class<?> type) {
    String canonical = type.getCanonicalName();
    return canonical != null ? canonical : type.getName();
  }
}
