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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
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
  private boolean closed;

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
    List<Path> filtered = new ArrayList<>(extraClasspath.size());
    for (Path p : extraClasspath) {
      if (p != null) {
        filtered.add(p);
      }
    }
    return new ClasspathResolver(filtered);
  }

  private void ensureOpen() {
    if (closed) {
      throw new IllegalStateException("ClasspathResolver has been closed");
    }
  }

  private URLClassLoader ensureClassLoader() {
    ensureOpen();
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
    Constructor<?>[] ctors;
    try {
      ctors = targetClass.getConstructors();
    } catch (LinkageError e) {
      return new ResolveResult.NotFound(
          "Cannot inspect constructors of '"
              + javaSourceTypeName(targetClass)
              + "': missing dependency ("
              + e.getMessage()
              + ")");
    }
    List<CandidateExecutable> candidates = new ArrayList<>(ctors.length);
    for (Constructor<?> c : ctors) {
      if (!c.isSynthetic()) {
        candidates.add(new CandidateExecutable(c, c.isVarArgs()));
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
    ensureOpen();
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(args, "args");

    Method[] allMethods;
    try {
      allMethods = targetClass.getMethods();
    } catch (LinkageError e) {
      return new ResolveResult.NotFound(
          "Cannot inspect methods of '"
              + javaSourceTypeName(targetClass)
              + "': missing dependency ("
              + e.getMessage()
              + ")");
    }
    java.util.Map<List<Class<?>>, CandidateExecutable> byParamTypes =
        new java.util.LinkedHashMap<>();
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
      CandidateExecutable existingEntry = byParamTypes.get(key);
      if (existingEntry == null) {
        byParamTypes.put(key, new CandidateExecutable(m, m.isVarArgs()));
      } else {
        Method existing = (Method) existingEntry.executable();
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
          // bridge methods are retained when a covariant override returns an inaccessible subtype.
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
        byParamTypes.put(key, new CandidateExecutable(chosen, chosenVarArgs));
      }
    }
    if (targetClass.isInterface() && !staticCall) {
      for (Method m : Object.class.getMethods()) {
        if (!m.getName().equals(methodName) || Modifier.isStatic(m.getModifiers())) {
          continue;
        }
        byParamTypes.putIfAbsent(
            List.of(m.getParameterTypes()), new CandidateExecutable(m, m.isVarArgs()));
      }
    }
    List<CandidateExecutable> matching = new ArrayList<>(byParamTypes.values());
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

  private record CandidateExecutable(Executable executable, boolean varArgs) {}

  private record ScoredCandidate(
      Executable executable,
      boolean usedVarArgs,
      int fixedParamCount,
      int totalScore,
      Class<?>[] effectiveParamTypes) {}

  private ResolveResult selectBestOverload(
      List<CandidateExecutable> candidates,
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
      Class<?>[] params = exec.getParameterTypes();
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
      if (total >= 0) {
        phase1.add(new ScoredCandidate(exec, false, params.length, total, params));
      }
    }
    if (!phase1.isEmpty()) {
      return resolvePhase1(candidates, phase1, args, memberLabel, ownerName);
    }

    // Phase 2: Varargs match (only if Phase 1 yielded 0 compatible candidates)
    List<CandidateExecutable> allVarArgs = new ArrayList<>();
    List<ScoredCandidate> phase2 = new ArrayList<>();
    for (CandidateExecutable cand : candidates) {
      if (!cand.varArgs()) {
        continue;
      }
      Executable exec = cand.executable();
      Class<?>[] params = exec.getParameterTypes();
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
      if (ok) {
        phase2.add(new ScoredCandidate(exec, true, fixed, total, effective));
      }
    }
    if (!phase2.isEmpty()) {
      return resolvePhase2VarArgs(candidates, allVarArgs, phase2, args, memberLabel, ownerName);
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
    Class<?>[] emittedArgTypes = new Class<?>[args.size()];
    for (int i = 0; i < args.size(); i++) {
      emittedArgTypes[i] = emittedJavaArgType(args.get(i), initialWinner.effectiveParamTypes[i]);
    }
    List<ScoredCandidate> javaApplicable = new ArrayList<>();
    for (CandidateExecutable cand : allVarArgs) {
      Executable exec = cand.executable();
      Class<?>[] params = exec.getParameterTypes();
      int fixed = params.length - 1;
      Class<?> varArgComp = params[fixed].getComponentType();
      boolean applicable = true;
      for (int i = 0; i < emittedArgTypes.length; i++) {
        Class<?> targetType = i < fixed ? params[i] : varArgComp;
        if (!isJavaVarArgsArgApplicable(emittedArgTypes[i], targetType)) {
          applicable = false;
          break;
        }
      }
      if (applicable) {
        if (exec == initialWinner.executable) {
          javaApplicable.add(initialWinner);
        } else {
          Class<?>[] effective = new Class<?>[args.size()];
          for (int i = 0; i < args.size(); i++) {
            effective[i] = i < fixed ? params[i] : varArgComp;
          }
          javaApplicable.add(new ScoredCandidate(exec, true, fixed, 0, effective));
        }
      }
    }

    ScoredCandidate finalWinner = pickMostSpecific(javaApplicable);
    if (finalWinner == null) {
      return new ResolveResult.Ambiguous(formatSignatures(javaApplicable));
    }
    Class<?>[] finalEmittedArgTypes = new Class<?>[args.size()];
    for (int i = 0; i < args.size(); i++) {
      finalEmittedArgTypes[i] = emittedJavaArgType(args.get(i), finalWinner.effectiveParamTypes[i]);
    }
    int fixed = finalWinner.fixedParamCount;
    Class<?>[] winnerParams = finalWinner.executable.getParameterTypes();
    Class<?>[] emittedCallTypes = new Class<?>[fixed + 1];
    boolean winnerStrict = true;
    for (int i = 0; i < fixed; i++) {
      emittedCallTypes[i] = finalEmittedArgTypes[i];
      if (args.get(i).kind() != CobolArgKind.NULL_LITERAL
          && !isSubtype(emittedCallTypes[i], winnerParams[i])) {
        winnerStrict = false;
      }
    }
    emittedCallTypes[fixed] = winnerParams[fixed];

    for (CandidateExecutable cand : candidates) {
      if (cand.varArgs()) {
        continue;
      }
      Executable exec = cand.executable();
      Class<?>[] params = exec.getParameterTypes();
      if (params.length == args.size()) {
        boolean shadowedByArity = true;
        for (int i = 0; i < args.size(); i++) {
          boolean argApplicable =
              args.get(i).kind() == CobolArgKind.NULL_LITERAL
                  ? !params[i].isPrimitive() && params[i].isAssignableFrom(finalEmittedArgTypes[i])
                  : isJavaVarArgsArgApplicable(finalEmittedArgTypes[i], params[i]);
          if (!argApplicable) {
            shadowedByArity = false;
            break;
          }
        }
        if (shadowedByArity) {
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
      // Codegen lowers every varargs call to fixed-arity (fixed + 1): m(fixedArgs..., new T[]{}).
      // Reject whenever a non-varargs (fixed + 1) overload wins or collides with finalWinner in
      // javac Phase 1 (strict) or Phase 2 (loose).
      if (params.length == fixed + 1) {
        boolean strictOk = true;
        boolean looseOk = true;
        for (int i = 0; i <= fixed; i++) {
          boolean isNull = i < fixed && args.get(i).kind() == CobolArgKind.NULL_LITERAL;
          boolean sOk =
              isNull
                  ? !params[i].isPrimitive() && params[i].isAssignableFrom(emittedCallTypes[i])
                  : isSubtype(emittedCallTypes[i], params[i]);
          if (!sOk) {
            strictOk = false;
          }
          boolean lOk =
              isNull
                  ? !params[i].isPrimitive() && params[i].isAssignableFrom(emittedCallTypes[i])
                  : isJavaVarArgsArgApplicable(emittedCallTypes[i], params[i]);
          if (!lOk) {
            looseOk = false;
            break;
          }
        }
        boolean shadowedByEmittedCall;
        if (winnerStrict) {
          shadowedByEmittedCall = strictOk && !isStrictlyMoreSpecific(winnerParams, params);
        } else {
          shadowedByEmittedCall =
              strictOk || (looseOk && !isStrictlyMoreSpecific(winnerParams, params));
        }
        if (shadowedByEmittedCall) {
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
    }
    Class<?> varArgComponent =
        finalWinner.executable.getParameterTypes()[finalWinner.fixedParamCount].getComponentType();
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
    return new ResolveResult.Found(finalWinner.executable, true, finalWinner.fixedParamCount);
  }

  private ResolveResult resolvePhase1(
      List<CandidateExecutable> allCandidates,
      List<ScoredCandidate> phase1,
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
    Class<?>[] emittedArgTypes = new Class<?>[args.size()];
    for (int i = 0; i < args.size(); i++) {
      emittedArgTypes[i] = emittedJavaArgType(args.get(i), initialWinner.effectiveParamTypes[i]);
    }
    List<ScoredCandidate> strictApplicable = new ArrayList<>();
    List<ScoredCandidate> looseApplicable = new ArrayList<>();
    for (CandidateExecutable cand : allCandidates) {
      Executable exec = cand.executable();
      Class<?>[] params = exec.getParameterTypes();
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
      if (strictOk) {
        strictApplicable.add(
            exec == initialWinner.executable
                ? initialWinner
                : new ScoredCandidate(exec, false, params.length, 0, params));
      }
      if (looseOk) {
        looseApplicable.add(
            exec == initialWinner.executable
                ? initialWinner
                : new ScoredCandidate(exec, false, params.length, 0, params));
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
        return new ResolveResult.NotFound(
            "Overload '"
                + formatSignature(initialWinner.executable)
                + "' of "
                + memberLabel
                + " on '"
                + ownerName
                + "' is shadowed in Java by '"
                + formatSignature(finalWinner.executable)
                + "'");
      }
    }
    return new ResolveResult.Found(
        initialWinner.executable, initialWinner.usedVarArgs, initialWinner.fixedParamCount);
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
    Class<?>[] aParams = a.executable.getParameterTypes();
    Class<?>[] bParams = b.executable.getParameterTypes();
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
