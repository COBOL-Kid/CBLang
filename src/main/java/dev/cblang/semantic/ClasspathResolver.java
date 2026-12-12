package dev.cblang.semantic;

import dev.cblang.compiler.RuntimeClasspath;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
    record Found(Executable executable, boolean usedVarArgs, int fixedParamCount)
        implements ResolveResult {
      public Found {
        Objects.requireNonNull(executable, "executable");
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
  private URLClassLoader classLoader;

  private ClasspathResolver(URLClassLoader classLoader) {
    this.extraClasspath = null;
    this.classLoader = classLoader;
  }

  private ClasspathResolver(List<Path> extraClasspath) {
    this.extraClasspath = List.copyOf(extraClasspath);
  }

  public static ClasspathResolver create(List<Path> extraClasspath) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    return new ClasspathResolver(buildClassLoader(extraClasspath));
  }

  public static ClasspathResolver createLazy(List<Path> extraClasspath) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    return new ClasspathResolver(extraClasspath);
  }

  private URLClassLoader ensureClassLoader() {
    if (classLoader == null) {
      classLoader = buildClassLoader(extraClasspath);
    }
    return classLoader;
  }

  private static URLClassLoader buildClassLoader(List<Path> extraClasspath) {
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
    return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
  }

  @Override
  public void close() {
    if (classLoader == null) {
      return;
    }
    try {
      classLoader.close();
    } catch (IOException ignored) {
      // Best-effort close of compile-time URLClassLoader.
    }
  }

  public Optional<Class<?>> resolveClass(String name) {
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
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(args, "args");
    if (targetClass.isInterface()) {
      return new ResolveResult.NotFound(
          "Cannot instantiate interface '" + targetClass.getCanonicalName() + "'");
    }
    if (Modifier.isAbstract(targetClass.getModifiers())) {
      return new ResolveResult.NotFound(
          "Cannot instantiate abstract class '" + targetClass.getCanonicalName() + "'");
    }
    if (targetClass.getEnclosingClass() != null && !Modifier.isStatic(targetClass.getModifiers())) {
      return new ResolveResult.NotFound(
          "Cannot instantiate non-static inner class '" + targetClass.getCanonicalName() + "'");
    }
    Constructor<?>[] ctors = targetClass.getConstructors();
    List<Executable> candidates = new ArrayList<>(ctors.length);
    for (Constructor<?> c : ctors) {
      if (!c.isSynthetic()) {
        candidates.add(c);
      }
    }
    if (candidates.isEmpty()) {
      return new ResolveResult.NotFound(
          "Class '" + targetClass.getCanonicalName() + "' has no public constructors");
    }
    return selectBestOverload(candidates, args, "constructor", targetClass.getCanonicalName());
  }

  public ResolveResult resolveMethod(
      Class<?> targetClass, String methodName, boolean staticCall, List<CobolArg> args) {
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(args, "args");

    Method[] allMethods = targetClass.getMethods();
    java.util.Map<List<Class<?>>, Method> byParamTypes = new java.util.LinkedHashMap<>();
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
      List<Class<?>> key = List.of(m.getParameterTypes());
      Method existing = byParamTypes.get(key);
      if (existing == null) {
        byParamTypes.put(key, m);
      } else {
        boolean existingBridge = existing.isBridge() || existing.isSynthetic();
        boolean currentBridge = m.isBridge() || m.isSynthetic();
        if (existingBridge && !currentBridge) {
          byParamTypes.put(key, m);
        } else if (existingBridge == currentBridge
            && existing.getReturnType().isAssignableFrom(m.getReturnType())
            && !m.getReturnType().equals(existing.getReturnType())) {
          byParamTypes.put(key, m);
        }
      }
    }
    List<Executable> matching = new ArrayList<>(byParamTypes.values());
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
        matching, args, "method '" + methodName + "'", targetClass.getCanonicalName());
  }

  private record ScoredCandidate(
      Executable executable,
      boolean usedVarArgs,
      int fixedParamCount,
      int totalScore,
      Class<?>[] effectiveParamTypes) {}

  private ResolveResult selectBestOverload(
      List<Executable> candidates, List<CobolArg> args, String memberLabel, String ownerName) {
    // Phase 1: Fixed-arity match
    List<ScoredCandidate> phase1 = new ArrayList<>();
    boolean anyArityMatched = false;
    for (Executable exec : candidates) {
      Class<?>[] params = exec.getParameterTypes();
      if (params.length != args.size()) {
        continue;
      }
      anyArityMatched = true;
      int total = scoreFixed(args, params);
      if (total >= 0) {
        phase1.add(new ScoredCandidate(exec, false, params.length, total, params));
      }
    }
    if (!phase1.isEmpty()) {
      return resolveBestFromScored(phase1);
    }

    // Phase 2: Varargs match (only if Phase 1 yielded 0 compatible candidates)
    List<ScoredCandidate> phase2 = new ArrayList<>();
    for (Executable exec : candidates) {
      if (!exec.isVarArgs()) {
        continue;
      }
      Class<?>[] params = exec.getParameterTypes();
      int fixed = params.length - 1;
      if (args.size() < fixed) {
        continue;
      }
      anyArityMatched = true;
      Class<?> varArgComponent = params[fixed].getComponentType();
      Class<?>[] effective = new Class<?>[args.size()];
      int total = 0;
      boolean ok = true;
      for (int i = 0; i < args.size(); i++) {
        Class<?> targetType = i < fixed ? params[i] : varArgComponent;
        effective[i] = targetType;
        int s = scoreArg(args.get(i), targetType);
        if (s < 0) {
          ok = false;
          break;
        }
        total += s;
      }
      if (ok) {
        phase2.add(new ScoredCandidate(exec, true, fixed, total, effective));
      }
    }
    if (!phase2.isEmpty()) {
      return resolveBestFromScored(phase2);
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

  private ResolveResult resolveBestFromScored(List<ScoredCandidate> scored) {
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
    if (tied.size() == 1) {
      ScoredCandidate winner = tied.get(0);
      return new ResolveResult.Found(winner.executable, winner.usedVarArgs, winner.fixedParamCount);
    }
    // Tie-break by unique strictly-more-specific parameter list
    ScoredCandidate mostSpecific = null;
    for (ScoredCandidate candidate : tied) {
      boolean strictlyBetterThanAll = true;
      for (ScoredCandidate other : tied) {
        if (candidate == other) {
          continue;
        }
        if (!isStrictlyMoreSpecific(candidate.effectiveParamTypes, other.effectiveParamTypes)) {
          strictlyBetterThanAll = false;
          break;
        }
      }
      if (strictlyBetterThanAll) {
        mostSpecific = candidate;
        break;
      }
    }
    if (mostSpecific != null) {
      return new ResolveResult.Found(
          mostSpecific.executable, mostSpecific.usedVarArgs, mostSpecific.fixedParamCount);
    }
    List<String> sigs = new ArrayList<>(tied.size());
    for (ScoredCandidate sc : tied) {
      sigs.add(formatSignature(sc.executable));
    }
    return new ResolveResult.Ambiguous(sigs);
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
      if (b[i].isAssignableFrom(a[i]) && !a[i].isAssignableFrom(b[i])) {
        strictlyBetterInAtLeastOne = true;
      } else {
        return false;
      }
    }
    return strictlyBetterInAtLeastOne;
  }

  private static int scoreFixed(List<CobolArg> args, Class<?>[] params) {
    int total = 0;
    for (int i = 0; i < args.size(); i++) {
      int s = scoreArg(args.get(i), params[i]);
      if (s < 0) {
        return -1;
      }
      total += s;
    }
    return total;
  }

  public static int scoreArg(CobolArg arg, Class<?> paramType) {
    if (!isAccessibleReturnType(paramType)) {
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
      int dist = 1;
      Class<?> c = sub;
      while (c != null) {
        for (Class<?> iface : c.getInterfaces()) {
          if (sup.isAssignableFrom(iface)) {
            return dist;
          }
        }
        c = c.getSuperclass();
        dist++;
      }
      return dist;
    }
    int dist = 0;
    Class<?> c = sub;
    while (c != null && !c.equals(sup)) {
      c = c.getSuperclass();
      dist++;
    }
    return dist;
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
