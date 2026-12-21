package dev.cblang.semantic;

import dev.cblang.compiler.ClassFileInspector;
import dev.cblang.compiler.RuntimeClasspath;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodType;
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
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;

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
  private final int targetRelease;
  private final Set<Path> loadedDependencyPaths;
  private URLClassLoader classLoader;
  private boolean closed;

  private ClasspathResolver(URLClassLoader classLoader, Set<Path> loadedDependencyPaths) {
    this.extraClasspath = null;
    this.targetRelease = 0;
    this.loadedDependencyPaths = loadedDependencyPaths;
    this.classLoader = classLoader;
  }

  private ClasspathResolver(List<Path> extraClasspath, int targetRelease) {
    this.extraClasspath = List.copyOf(extraClasspath);
    this.targetRelease = targetRelease;
    this.loadedDependencyPaths = new LinkedHashSet<>();
  }

  public static ClasspathResolver create(List<Path> extraClasspath) {
    return create(extraClasspath, 0);
  }

  public static ClasspathResolver create(List<Path> extraClasspath, int targetRelease) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    Set<Path> loaded = new LinkedHashSet<>();
    return new ClasspathResolver(buildClassLoader(extraClasspath, loaded, targetRelease), loaded);
  }

  public static ClasspathResolver createLazy(List<Path> extraClasspath) {
    return createLazy(extraClasspath, 0);
  }

  public static ClasspathResolver createLazy(List<Path> extraClasspath, int targetRelease) {
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    List<Path> filtered = new ArrayList<>(extraClasspath.size());
    for (Path p : extraClasspath) {
      if (p != null) {
        filtered.add(p);
      }
    }
    return new ClasspathResolver(filtered, targetRelease);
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
      classLoader = buildClassLoader(extraClasspath, loadedDependencyPaths, targetRelease);
    }
    return classLoader;
  }

  private static URLClassLoader buildClassLoader(
      List<Path> extraClasspath, Set<Path> loadedDependencyPaths, int targetRelease) {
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
    Runtime.Version targetVersion =
        targetRelease > 0 && targetRelease < Runtime.version().feature()
            ? Runtime.Version.parse(Integer.toString(targetRelease))
            : null;
    return new TrackingURLClassLoader(
        urls.toArray(URL[]::new),
        ClassLoader.getPlatformClassLoader(),
        loadedDependencyPaths,
        targetVersion);
  }

  public static Path toLocalFilePath(URL url) {
    if (url == null || !"file".equalsIgnoreCase(url.getProtocol())) {
      return null;
    }
    String host = url.getHost();
    String effectiveHost =
        (host == null || host.isEmpty() || host.equalsIgnoreCase("localhost")) ? "" : host;
    // JDK FileURLMapper opens getFile() for empty/localhost hosts even with a port or userinfo.
    if (!effectiveHost.isEmpty() && (url.getPort() != -1 || url.getUserInfo() != null)) {
      return null;
    }
    String rawFile = url.getFile();
    if (rawFile == null || rawFile.isEmpty()) {
      return null;
    }
    String decoded;
    try {
      decoded = decodePercentEncoded(rawFile);
    } catch (IllegalArgumentException e) {
      return null;
    }
    if (!decoded.startsWith("/")) {
      return null;
    }
    try {
      // On POSIX local paths, construct Path directly to preserve exact NFD/NFC spelling and
      // unnormalized '..' segments without URI.toASCIIString() NFC normalization. On Windows or
      // UNC hosts, delegate drive/host parsing to Path.of(new URI(...)) without NFC normalization.
      if (File.separatorChar == '/' && effectiveHost.isEmpty()) {
        return Path.of(decoded);
      }
      return Path.of(new URI("file", effectiveHost, decoded, null));
    } catch (URISyntaxException | IllegalArgumentException e) {
      return null;
    }
  }

  private static String decodePercentEncoded(String raw) {
    int len = raw.length();
    if (raw.indexOf('%') < 0) {
      return raw;
    }
    StringBuilder out = new StringBuilder(len);
    byte[] buf = new byte[len / 3];
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    int i = 0;
    while (i < len) {
      char c = raw.charAt(i);
      if (c != '%') {
        out.append(c);
        i++;
        continue;
      }
      int byteCount = 0;
      while (i < len && raw.charAt(i) == '%') {
        if (i + 2 >= len) {
          throw new IllegalArgumentException("Incomplete percent escape in URL path");
        }
        int hi = Character.digit(raw.charAt(i + 1), 16);
        int lo = Character.digit(raw.charAt(i + 2), 16);
        if (hi < 0 || lo < 0) {
          throw new IllegalArgumentException("Invalid percent escape in URL path");
        }
        buf[byteCount++] = (byte) ((hi << 4) | lo);
        i += 3;
      }
      try {
        out.append(decoder.decode(ByteBuffer.wrap(buf, 0, byteCount)));
      } catch (CharacterCodingException e) {
        throw new IllegalArgumentException("Invalid UTF-8 percent escape in URL path", e);
      }
      decoder.reset();
    }
    return out.toString();
  }

  private static final class TrackingURLClassLoader extends URLClassLoader {
    private static final String META_INF_VERSIONS_PREFIX = "META-INF/versions/";
    private static final TargetEntry MISSING = new TargetEntry(null, null, null, null);

    private final Set<Path> loadedDependencyPaths;
    private final Runtime.Version targetVersion;
    private final Map<Path, JarFile> targetJars = new HashMap<>();

    TrackingURLClassLoader(
        URL[] urls,
        ClassLoader parent,
        Set<Path> loadedDependencyPaths,
        Runtime.Version targetVersion) {
      super(urls, parent);
      this.loadedDependencyPaths = loadedDependencyPaths;
      this.targetVersion = targetVersion;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
      Class<?> cls = targetVersion == null ? super.findClass(name) : findClassForTarget(name);
      recordOrigin(cls, name);
      return cls;
    }

    private Class<?> findClassForTarget(String name) throws ClassNotFoundException {
      String resourcePath = name.replace('.', '/').concat(".class");
      TargetEntry target;
      try {
        target = resolveTarget(resourcePath);
      } catch (IOException e) {
        throw new ClassNotFoundException(name, e);
      }
      if (target == null) {
        return super.findClass(name);
      }
      if (target == MISSING) {
        throw new ClassNotFoundException(name);
      }
      try {
        byte[] bytes;
        try (InputStream in = target.openStream()) {
          bytes = in.readAllBytes();
        }
        boolean fromJar = target.isJarEntry();
        CodeSigner[] signers = fromJar ? target.entry().getCodeSigners() : null;
        Manifest manifest = target.manifest();
        URL codeSourceUrl =
            fromJar
                ? target.baseUrl()
                : directoryCodeSourceUrl(target.candidateUrl(), resourcePath);
        defineAndVerifyPackage(name, manifest, codeSourceUrl);
        return defineClass(name, bytes, 0, bytes.length, new CodeSource(codeSourceUrl, signers));
      } catch (IOException e) {
        throw new ClassNotFoundException(name, e);
      }
    }

    @Override
    public InputStream getResourceAsStream(String name) {
      if (targetVersion == null) {
        return super.getResourceAsStream(name);
      }
      Objects.requireNonNull(name, "name");
      ClassLoader parent = getParent();
      if (parent != null) {
        InputStream parentStream = parent.getResourceAsStream(name);
        if (parentStream != null) {
          return parentStream;
        }
      }
      try {
        TargetEntry target = resolveTarget(name);
        if (target == null) {
          return super.getResourceAsStream(name);
        }
        return target == MISSING ? null : target.openStream();
      } catch (IOException e) {
        return null;
      }
    }

    private TargetEntry resolveTarget(String name) throws IOException {
      Enumeration<URL> candidates = super.findResources(name);
      boolean skipped = false;
      while (candidates.hasMoreElements()) {
        URL candidate = candidates.nextElement();
        JarURLConnection conn =
            "jar".equalsIgnoreCase(candidate.getProtocol())
                    && candidate.openConnection() instanceof JarURLConnection jc
                ? jc
                : null;
        if (conn != null && isNewerMultiReleaseEntry(conn.getEntryName(), name)) {
          TargetEntry target = openTargetJarEntry(conn, name);
          if (target != null) {
            return target;
          }
          skipped = true;
        } else if (!skipped) {
          return null;
        } else if (conn != null) {
          TargetEntry target = openTargetJarEntry(conn, name);
          if (target != null) {
            return target;
          }
        } else {
          return new TargetEntry(null, candidate, null, null);
        }
      }
      return skipped ? MISSING : null;
    }

    private TargetEntry openTargetJarEntry(JarURLConnection conn, String name) throws IOException {
      URL jarUrl = conn.getJarFileURL();
      Path jarPath = toLocalFilePath(jarUrl);
      if (jarPath == null || !Files.isRegularFile(jarPath)) {
        return null;
      }
      JarFile jar;
      synchronized (targetJars) {
        jar = targetJars.get(jarPath);
        if (jar == null) {
          jar = new JarFile(jarPath.toFile(), true, ZipFile.OPEN_READ, targetVersion);
          targetJars.put(jarPath, jar);
        }
      }
      JarEntry entry = jar.getJarEntry(name);
      return entry == null ? null : new TargetEntry(jarUrl, null, jar, entry);
    }

    private void defineAndVerifyPackage(String binaryName, Manifest manifest, URL url) {
      int dot = binaryName.lastIndexOf('.');
      if (dot <= 0) {
        return;
      }
      String pkgName = binaryName.substring(0, dot);
      Package pkg = getDefinedPackage(pkgName);
      if (pkg == null) {
        try {
          if (manifest != null) {
            definePackage(pkgName, manifest, url);
          } else {
            definePackage(pkgName, null, null, null, null, null, null, null);
          }
          return;
        } catch (IllegalArgumentException e) {
          pkg = getDefinedPackage(pkgName);
        }
      }
      if (pkg.isSealed() ? !pkg.isSealed(url) : manifest != null && isSealed(pkgName, manifest)) {
        throw new SecurityException("sealing violation: package " + pkgName);
      }
    }

    private static boolean isSealed(String pkgName, Manifest manifest) {
      Attributes attr = manifest.getAttributes(pkgName.replace('.', '/') + "/");
      String sealed = attr != null ? attr.getValue(Attributes.Name.SEALED) : null;
      if (sealed == null && manifest.getMainAttributes() != null) {
        sealed = manifest.getMainAttributes().getValue(Attributes.Name.SEALED);
      }
      return "true".equalsIgnoreCase(sealed);
    }

    private boolean isNewerMultiReleaseEntry(String entryName, String resourcePath) {
      if (entryName == null || !entryName.startsWith(META_INF_VERSIONS_PREFIX)) {
        return false;
      }
      int slash = entryName.indexOf('/', META_INF_VERSIONS_PREFIX.length());
      if (slash < 0
          || slash + 1 + resourcePath.length() != entryName.length()
          || !entryName.regionMatches(slash + 1, resourcePath, 0, resourcePath.length())) {
        return false;
      }
      try {
        return Integer.parseInt(entryName, META_INF_VERSIONS_PREFIX.length(), slash, 10)
            > targetVersion.feature();
      } catch (NumberFormatException e) {
        return false;
      }
    }

    private static URL directoryCodeSourceUrl(URL classResourceUrl, String resourcePath) {
      Path root = toLocalFilePath(classResourceUrl);
      for (int i = 0; i >= 0 && root != null; i = resourcePath.indexOf('/', i + 1)) {
        root = root.getParent();
      }
      if (root == null) {
        return classResourceUrl;
      }
      try {
        return root.toUri().toURL();
      } catch (MalformedURLException e) {
        return classResourceUrl;
      }
    }

    @Override
    public void close() throws IOException {
      IOException firstError = null;
      try {
        super.close();
      } catch (IOException e) {
        firstError = e;
      }
      synchronized (targetJars) {
        for (JarFile jar : targetJars.values()) {
          try {
            jar.close();
          } catch (IOException e) {
            if (firstError == null) {
              firstError = e;
            }
          }
        }
        targetJars.clear();
      }
      if (firstError != null) {
        throw firstError;
      }
    }

    private record TargetEntry(URL baseUrl, URL candidateUrl, JarFile jar, JarEntry entry) {
      InputStream openStream() throws IOException {
        return jar != null ? jar.getInputStream(entry) : candidateUrl.openStream();
      }

      boolean isJarEntry() {
        return jar != null;
      }

      Manifest manifest() throws IOException {
        return jar != null ? jar.getManifest() : null;
      }
    }

    private void recordOrigin(Class<?> cls, String binaryName) {
      ProtectionDomain pd = cls.getProtectionDomain();
      CodeSource cs = pd != null ? pd.getCodeSource() : null;
      URL location = cs != null ? cs.getLocation() : null;
      Path root = toLocalFilePath(location);
      if (root == null) {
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
    return resolveConstructor(targetClass, args, "");
  }

  public ResolveResult resolveConstructor(
      Class<?> targetClass, List<CobolArg> args, String callerPackage) {
    ensureOpen();
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(args, "args");
    String effectiveCallerPackage = callerPackage == null ? "" : callerPackage;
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
      // Determine the emitted Java call shape from public constructors before inspecting
      // non-public declarations so the linkage-failure fallback can dismiss provably inapplicable
      // overloads.
      ResolveResult publicResult =
          selectBestOverload(
              candidates,
              candidates,
              Map.of(),
              args,
              "constructor",
              targetClass.getCanonicalName());
      if (!(publicResult instanceof ResolveResult.Found publicFound)) {
        return publicResult;
      }
      // Include Java-accessible same-package non-public constructors in javac call-shape checks
      // while keeping COBOL selection restricted to public constructors.
      List<Constructor<?>> nonPublicCtors =
          collectAccessibleNonPublicConstructors(
              targetClass, effectiveCallerPackage, CallShape.from(publicFound, args));
      if (nonPublicCtors.isEmpty()) {
        return publicResult;
      }
      List<CandidateExecutable> nonPublicCandidates =
          buildNonPublicShadowCandidates(nonPublicCtors, candidates, Map.of());
      if (nonPublicCandidates.isEmpty()) {
        return publicResult;
      }
      List<CandidateExecutable> javaCandidates =
          new ArrayList<>(candidates.size() + nonPublicCandidates.size());
      javaCandidates.addAll(candidates);
      javaCandidates.addAll(nonPublicCandidates);
      return selectBestOverload(
          candidates,
          javaCandidates,
          Map.of(),
          args,
          "constructor",
          targetClass.getCanonicalName());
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
    return resolveMethod(targetClass, methodName, staticCall, args, "");
  }

  public ResolveResult resolveMethod(
      Class<?> targetClass,
      String methodName,
      boolean staticCall,
      List<CobolArg> args,
      String callerPackage) {
    ensureOpen();
    Objects.requireNonNull(targetClass, "targetClass");
    Objects.requireNonNull(methodName, "methodName");
    Objects.requireNonNull(args, "args");
    String effectiveCallerPackage = callerPackage == null ? "" : callerPackage;

    try {
      Method[] allMethods = targetClass.getMethods();
      List<Method> matchingNameMethods = new ArrayList<>();
      List<Method> oppositeNameMethods = new ArrayList<>();
      for (Method m : allMethods) {
        if (!m.getName().equals(methodName)) {
          continue;
        }
        if (Modifier.isStatic(m.getModifiers()) == staticCall) {
          matchingNameMethods.add(m);
        } else {
          oppositeNameMethods.add(m);
        }
      }
      boolean existsOppositeStaticness = !oppositeNameMethods.isEmpty();
      Map<TypeVariable<?>, Type> superTypeMap =
          (!staticCall || existsOppositeStaticness) && !hasRawTypeParameters(targetClass)
              ? collectSupertypeTypeArgs(targetClass)
              : Map.of();

      List<CandidateExecutable> matching =
          buildMethodCandidates(
              targetClass,
              methodName,
              staticCall,
              allMethods,
              matchingNameMethods,
              staticCall ? Map.of() : superTypeMap);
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
      // Include opposite-staticness overloads and Java-accessible same-package non-public
      // overloads in javac call-shape checks because JLS §15.12.2 considers all accessible
      // declarations before checking static/instance context.
      List<CandidateExecutable> javaCandidates = matching;
      if (existsOppositeStaticness || (targetClass.isInterface() && staticCall)) {
        List<CandidateExecutable> opposite =
            buildMethodCandidates(
                targetClass,
                methodName,
                !staticCall,
                allMethods,
                oppositeNameMethods,
                !staticCall ? Map.of() : superTypeMap);
        if (!opposite.isEmpty()) {
          javaCandidates = new ArrayList<>(matching.size() + opposite.size());
          javaCandidates.addAll(matching);
          javaCandidates.addAll(opposite);
        }
      }
      // Determine the emitted Java call shape from public candidates before inspecting non-public
      // declarations so the linkage-failure fallback can dismiss provably inapplicable overloads.
      ResolveResult publicResult =
          selectBestOverload(
              matching,
              javaCandidates,
              superTypeMap,
              args,
              "method '" + methodName + "'",
              targetClass.getCanonicalName());
      if (!(publicResult instanceof ResolveResult.Found publicFound)) {
        return publicResult;
      }
      List<Method> nonPublicMethods =
          collectAccessibleNonPublicMethods(
              targetClass, methodName, effectiveCallerPackage, CallShape.from(publicFound, args));
      if (nonPublicMethods.isEmpty()) {
        return publicResult;
      }
      if (superTypeMap.isEmpty() && !hasRawTypeParameters(targetClass)) {
        for (Method m : nonPublicMethods) {
          if (!Modifier.isStatic(m.getModifiers())) {
            superTypeMap = collectSupertypeTypeArgs(targetClass);
            break;
          }
        }
      }
      List<CandidateExecutable> nonPublicCandidates =
          buildNonPublicShadowCandidates(nonPublicMethods, javaCandidates, superTypeMap);
      if (nonPublicCandidates.isEmpty()) {
        return publicResult;
      }
      if (javaCandidates == matching) {
        javaCandidates = new ArrayList<>(matching.size() + nonPublicCandidates.size());
        javaCandidates.addAll(matching);
      }
      javaCandidates.addAll(nonPublicCandidates);
      return selectBestOverload(
          matching,
          javaCandidates,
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

  private static List<Constructor<?>> collectAccessibleNonPublicConstructors(
      Class<?> targetClass, String callerPackage, CallShape callShape) {
    if (!targetClass.getPackageName().equals(callerPackage)) {
      return List.of();
    }
    Constructor<?>[] declared;
    try {
      declared = targetClass.getDeclaredConstructors();
    } catch (LinkageError | TypeNotPresentException e) {
      if (hasNoAccessibleNonPublicMember(targetClass, "<init>", true, callShape)) {
        return List.of();
      }
      throw e;
    }
    List<Constructor<?>> discovered = null;
    for (Constructor<?> c : declared) {
      if (c.isSynthetic()) {
        continue;
      }
      int mod = c.getModifiers();
      if (Modifier.isPublic(mod) || Modifier.isPrivate(mod)) {
        continue;
      }
      if (discovered == null) {
        discovered = new ArrayList<>();
      }
      discovered.add(c);
    }
    return discovered == null ? List.of() : discovered;
  }

  private static List<Method> collectAccessibleNonPublicMethods(
      Class<?> targetClass, String methodName, String callerPackage, CallShape callShape) {
    if (targetClass.isInterface() || targetClass.isArray() || targetClass.isPrimitive()) {
      return List.of();
    }
    List<Method> discovered = null;
    boolean packagePrivateInherited = true;
    String targetPackage = targetClass.getPackageName();
    for (Class<?> cur = targetClass; cur != null; cur = cur.getSuperclass()) {
      if (cur != targetClass && !cur.getPackageName().equals(targetPackage)) {
        packagePrivateInherited = false;
      }
      // Only inspect classes in the generated caller's package so unrelated packages never trigger
      // unnecessary reflection or linkage of non-public signatures.
      if (!cur.getPackageName().equals(callerPackage)) {
        continue;
      }
      Method[] declared;
      try {
        declared = cur.getDeclaredMethods();
      } catch (LinkageError | TypeNotPresentException e) {
        if (hasNoAccessibleNonPublicMember(cur, methodName, packagePrivateInherited, callShape)) {
          continue;
        }
        throw e;
      }
      for (Method m : declared) {
        if (!m.getName().equals(methodName) || m.isBridge() || m.isSynthetic()) {
          continue;
        }
        int mod = m.getModifiers();
        if (Modifier.isPublic(mod) || Modifier.isPrivate(mod)) {
          continue;
        }
        if (!Modifier.isProtected(mod) && !packagePrivateInherited) {
          continue;
        }
        if (discovered == null) {
          discovered = new ArrayList<>();
        }
        discovered.add(m);
      }
    }
    return discovered == null ? List.of() : discovered;
  }

  // Reusable bytecode check for both methods and constructors (<init>) when reflection hits a
  // missing signature type; fails closed unless the class file cleanly proves no potentially
  // applicable match exists for the emitted Java call shape.
  private static boolean hasNoAccessibleNonPublicMember(
      Class<?> declaringClass,
      String memberName,
      boolean includePackagePrivate,
      CallShape callShape) {
    String internalName = declaringClass.getName().replace('.', '/');
    ClassLoader loader = declaringClass.getClassLoader();
    try (InputStream in = declaringClass.getResourceAsStream("/" + internalName + ".class")) {
      return ClassFileInspector.inspectAccessibleNonPublicMember(
              in,
              internalName,
              memberName,
              includePackagePrivate,
              (desc, varArgs) -> callShape.couldBeApplicable(desc, varArgs, loader))
          == ClassFileInspector.MemberMatch.ABSENT;
    } catch (IOException e) {
      return false;
    }
  }

  private record CallShape(Class<?>[] emittedCallTypes, boolean[] nullMask, boolean directVarArgs) {
    static CallShape from(ResolveResult.Found found, List<CobolArg> args) {
      Class<?>[] params = found.resolvedParamTypes();
      if (!found.usedVarArgs()) {
        Class<?>[] emitted = emittedJavaArgTypes(args, params);
        boolean strict = emittedCallApplicability(emitted, params) == EmittedApplicability.STRICT;
        boolean[] nulls = new boolean[args.size()];
        if (strict) {
          for (int i = 0; i < args.size(); i++) {
            nulls[i] = args.get(i).kind() == CobolArgKind.NULL_LITERAL;
          }
        }
        return new CallShape(emitted, nulls, false);
      }
      int fixed = found.fixedParamCount();
      Class<?> varArgComp = params[fixed].getComponentType();
      Class<?>[] effective = new Class<?>[args.size()];
      for (int i = 0; i < args.size(); i++) {
        effective[i] = i < fixed ? params[i] : varArgComp;
      }
      Class<?>[] emitted = emittedJavaArgTypes(args, effective);
      boolean direct = found.directVarArgs();
      Class<?>[] callTypes;
      if (direct) {
        callTypes = emitted;
      } else {
        callTypes = Arrays.copyOf(emitted, fixed + 1);
        callTypes[fixed] = varArgComponentType(params, fixed, args).arrayType();
      }
      // Do not dismiss primitive competitors via nullMask for varargs calls: emitted casts like
      // ((Integer) null) are unboxable in Phase 2 ahead of Phase 3 varargs resolution.
      return new CallShape(callTypes, new boolean[callTypes.length], direct);
    }

    boolean couldBeApplicable(MethodTypeDesc descriptor, boolean varArgs, ClassLoader loader) {
      int paramCount = descriptor.parameterCount();
      int argCount = emittedCallTypes.length;
      if (paramCount == argCount && fixedParamsCompatible(descriptor, paramCount, loader)) {
        return true;
      }
      if (directVarArgs && varArgs && paramCount >= 1 && argCount >= paramCount - 1) {
        int fixedCount = paramCount - 1;
        ClassDesc varArgComp = descriptor.parameterType(fixedCount).componentType();
        if (varArgComp == null || !fixedParamsCompatible(descriptor, fixedCount, loader)) {
          return false;
        }
        for (int i = fixedCount; i < argCount; i++) {
          if (!isDescriptorParamPotentiallyCompatible(
              emittedCallTypes[i], nullMask[i], varArgComp, loader)) {
            return false;
          }
        }
        return true;
      }
      return false;
    }

    private boolean fixedParamsCompatible(
        MethodTypeDesc descriptor, int count, ClassLoader loader) {
      for (int i = 0; i < count; i++) {
        if (!isDescriptorParamPotentiallyCompatible(
            emittedCallTypes[i], nullMask[i], descriptor.parameterType(i), loader)) {
          return false;
        }
      }
      return true;
    }
  }

  private static boolean isDescriptorParamPotentiallyCompatible(
      Class<?> argType, boolean nullLiteral, ClassDesc paramDesc, ClassLoader loader) {
    if (paramDesc.isArray() && !argType.isArray()) {
      return false;
    }
    Class<?> paramClass = tryResolveDescriptorType(paramDesc, loader);
    if (paramClass == null) {
      if (!paramDesc.isArray()) {
        // Be conservative on unresolvable non-array class/interface descriptors.
        return true;
      }
      ClassDesc elem = paramDesc;
      Class<?> argElem = argType;
      while (elem.isArray() && argElem.isArray()) {
        elem = elem.componentType();
        argElem = argElem.getComponentType();
      }
      return !elem.isArray() && !elem.isPrimitive() && !argElem.isPrimitive();
    }
    return nullLiteral
        ? !paramClass.isPrimitive() && paramClass.isAssignableFrom(argType)
        : isJavaVarArgsArgApplicable(argType, paramClass);
  }

  private static Class<?> tryResolveDescriptorType(ClassDesc desc, ClassLoader loader) {
    try {
      // Avoid defaulting null (bootstrap class loader) to the system class loader.
      ClassLoader effectiveLoader = loader != null ? loader : ClassLoader.getPlatformClassLoader();
      return MethodType.fromMethodDescriptorString(
              "(" + desc.descriptorString() + ")V", effectiveLoader)
          .parameterType(0);
    } catch (TypeNotPresentException | LinkageError | IllegalArgumentException e) {
      return null;
    }
  }

  private static List<CandidateExecutable> buildNonPublicShadowCandidates(
      List<? extends Executable> nonPublicMembers,
      List<CandidateExecutable> publicCandidates,
      Map<TypeVariable<?>, Type> superTypeMap) {
    Set<List<Class<?>>> seenInstanceErased = new HashSet<>();
    Set<List<Class<?>>> seenInstanceResolved = new HashSet<>();
    Set<List<Class<?>>> seenStaticErased = new HashSet<>();
    for (CandidateExecutable pub : publicCandidates) {
      Executable exec = pub.executable();
      List<Class<?>> erased = List.of(exec.getParameterTypes());
      if (Modifier.isStatic(exec.getModifiers())) {
        seenStaticErased.add(erased);
      } else {
        seenInstanceErased.add(erased);
        seenInstanceResolved.add(List.of(pub.resolvedParamTypes()));
      }
    }
    List<CandidateExecutable> result = new ArrayList<>(nonPublicMembers.size());
    for (Executable exec : nonPublicMembers) {
      List<Class<?>> erased = List.of(exec.getParameterTypes());
      Class<?> returnType = exec instanceof Method m ? m.getReturnType() : exec.getDeclaringClass();
      if (Modifier.isStatic(exec.getModifiers())) {
        if (!seenStaticErased.add(erased)) {
          continue;
        }
        result.add(
            new CandidateExecutable(
                exec, exec, exec.isVarArgs(), exec.getParameterTypes(), returnType));
      } else {
        Class<?>[] resolvedParams = resolveExecutableParamTypes(exec, superTypeMap);
        List<Class<?>> resolved = List.of(resolvedParams);
        if (seenInstanceErased.contains(erased) || seenInstanceResolved.contains(resolved)) {
          continue;
        }
        seenInstanceErased.add(erased);
        seenInstanceResolved.add(resolved);
        result.add(
            new CandidateExecutable(exec, exec, exec.isVarArgs(), resolvedParams, returnType));
      }
    }
    return result;
  }

  private static List<CandidateExecutable> buildMethodCandidates(
      Class<?> targetClass,
      String methodName,
      boolean staticMethods,
      Method[] allMethods,
      List<Method> matchingNameMethods,
      Map<TypeVariable<?>, Type> superTypeMap) {
    // Step 1: Filter generic override parameter bridges and collapse overrides / visibility
    // bridges by erased parameter signature.
    Map<List<Class<?>>, ErasedCandidate> byErasedParams = new LinkedHashMap<>();
    for (Method m : matchingNameMethods) {
      Method declaration = m;
      if (!staticMethods && m.isBridge()) {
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
        if (staticMethods) {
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
    if (targetClass.isInterface() && !staticMethods) {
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
    return matching;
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

  private record SubstitutedParameterizedType(Type rawType, Type ownerType, List<Type> typeArgs)
      implements ParameterizedType {
    @Override
    public Type[] getActualTypeArguments() {
      return typeArgs.toArray(Type[]::new);
    }

    @Override
    public Type getRawType() {
      return rawType;
    }

    @Override
    public Type getOwnerType() {
      return ownerType;
    }
  }

  private record SubstitutedWildcardType(List<Type> upperBounds, List<Type> lowerBounds)
      implements WildcardType {
    @Override
    public Type[] getUpperBounds() {
      return upperBounds.toArray(Type[]::new);
    }

    @Override
    public Type[] getLowerBounds() {
      return lowerBounds.toArray(Type[]::new);
    }
  }

  private record SubstitutedGenericArrayType(Type genericComponentType)
      implements GenericArrayType {
    @Override
    public Type getGenericComponentType() {
      return genericComponentType;
    }
  }

  private record IntersectionType(List<TypeProjection> components) implements Type {}

  private record FreshTypeVar(
      TypeVariable<?> source,
      Set<TypeVariable<?>> varUppers,
      List<TypeProjection> properUppers,
      List<TypeProjection> nonProperUppers)
      implements Type {}

  private static final class CaptureType implements Type {
    private final WildcardType wildcard;

    CaptureType(WildcardType wildcard) {
      this.wildcard = wildcard;
    }

    WildcardType wildcard() {
      return wildcard;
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
      try {
        return substituteType(mapped, map, seen);
      } finally {
        seen.remove(tv);
      }
    }
    if (type instanceof ParameterizedType pt) {
      Type owner = pt.getOwnerType();
      Type newOwner = owner != null ? substituteType(owner, map, seen) : null;
      Type[] args = pt.getActualTypeArguments();
      boolean changed = newOwner != owner;
      List<Type> newArgs = new ArrayList<>(args.length);
      for (Type arg : args) {
        Type sub = substituteType(arg, map, seen);
        if (sub != arg) {
          changed = true;
        }
        newArgs.add(sub);
      }
      return changed ? new SubstitutedParameterizedType(pt.getRawType(), newOwner, newArgs) : pt;
    }
    if (type instanceof WildcardType wt) {
      Type[] uppers = wt.getUpperBounds();
      Type[] lowers = wt.getLowerBounds();
      boolean changed = false;
      List<Type> newUppers = new ArrayList<>(uppers.length);
      for (Type ub : uppers) {
        Type sub = substituteType(ub, map, seen);
        if (sub != ub) {
          changed = true;
        }
        newUppers.add(sub);
      }
      List<Type> newLowers = new ArrayList<>(lowers.length);
      for (Type lb : lowers) {
        Type sub = substituteType(lb, map, seen);
        if (sub != lb) {
          changed = true;
        }
        newLowers.add(sub);
      }
      return changed ? new SubstitutedWildcardType(newUppers, newLowers) : wt;
    }
    if (type instanceof GenericArrayType gat) {
      Type comp = gat.getGenericComponentType();
      Type newComp = substituteType(comp, map, seen);
      return newComp != comp ? new SubstitutedGenericArrayType(newComp) : gat;
    }
    if (type instanceof IntersectionType it) {
      boolean changed = false;
      List<TypeProjection> newComps = new ArrayList<>(it.components().size());
      for (TypeProjection comp : it.components()) {
        Type base = substituteType(comp.type(), comp.substitutions(), new HashSet<>());
        Type sub = substituteType(base, map, seen);
        if (sub != comp.type() || !comp.substitutions().isEmpty()) {
          changed = true;
        }
        newComps.add(new TypeProjection(sub, Map.of()));
      }
      return changed ? new IntersectionType(newComps) : it;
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
    if (type instanceof IntersectionType it) {
      Class<?> first = null;
      for (TypeProjection comp : it.components()) {
        Class<?> erased = comp.erasedType();
        if (first == null) {
          first = erased;
        }
        if (!erased.isInterface() && erased != Object.class) {
          return erased;
        }
      }
      return first != null ? first : Object.class;
    }
    if (type instanceof FreshTypeVar ftv) {
      Class<?> first = null;
      for (TypeProjection comp : ftv.properUppers()) {
        Class<?> erased = comp.erasedType();
        if (first == null) {
          first = erased;
        }
        if (!erased.isInterface() && erased != Object.class) {
          return erased;
        }
      }
      for (TypeProjection comp : ftv.nonProperUppers()) {
        Class<?> erased = comp.erasedType();
        if (first == null) {
          first = erased;
        }
        if (!erased.isInterface() && erased != Object.class) {
          return erased;
        }
      }
      return first != null ? first : Object.class;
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
    if (type instanceof CaptureType ct) {
      Type[] upper = ct.wildcard().getUpperBounds();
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
    TypeVariable<?> multiBoundEmptyVarArgTv = null;
    if (usedVarArgs && fixedParamCount < genericParams.length) {
      varArgCompType = arrayComponent(genericParams[fixedParamCount]);
      if (sourceArgs != null
          && varArgCompType instanceof TypeVariable<?> tv
          && exec.equals(tv.getGenericDeclaration())
          && tv.getBounds().length > 1) {
        if (sourceArgs.size() == fixedParamCount) {
          multiBoundEmptyVarArgTv = tv;
        } else if (sourceArgs.size() == fixedParamCount + 1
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

    // Check after propagation so dependent bounds like <T extends ..., U extends T> constrain T.
    if (multiBoundEmptyVarArgTv != null
        && !tvArgs.containsKey(multiBoundEmptyVarArgTv)
        && !typeArgs.inferred().containsKey(multiBoundEmptyVarArgTv)
        && typeArgs.lowerBounds().getOrDefault(multiBoundEmptyVarArgTv, List.of()).isEmpty()) {
      return false;
    }

    return resolveRemainingTypeVariables(typeArgs);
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
            && mentionsTypeVariable(array.getGenericComponentType(), tv))
        || (type instanceof IntersectionType it
            && it.components().stream()
                .anyMatch(c ->
                    mentionsTypeVariable(
                        substituteType(c.type(), c.substitutions(), new HashSet<>()), tv)));
  }

  private static boolean mentionsAnyTypeVariable(Type type, Set<TypeVariable<?>> vars) {
    if (type == null || vars.isEmpty()) {
      return false;
    }
    if (type instanceof TypeVariable<?> tv) {
      return vars.contains(tv);
    }
    if (type instanceof ParameterizedType pt) {
      if (mentionsAnyTypeVariable(pt.getOwnerType(), vars)) {
        return true;
      }
      for (Type arg : pt.getActualTypeArguments()) {
        if (mentionsAnyTypeVariable(arg, vars)) {
          return true;
        }
      }
      return false;
    }
    if (type instanceof WildcardType wt) {
      for (Type bound : wt.getUpperBounds()) {
        if (mentionsAnyTypeVariable(bound, vars)) {
          return true;
        }
      }
      for (Type bound : wt.getLowerBounds()) {
        if (mentionsAnyTypeVariable(bound, vars)) {
          return true;
        }
      }
      return false;
    }
    if (type instanceof GenericArrayType array) {
      return mentionsAnyTypeVariable(array.getGenericComponentType(), vars);
    }
    if (type instanceof IntersectionType it) {
      for (TypeProjection comp : it.components()) {
        if (mentionsAnyTypeVariable(
            substituteType(comp.type(), comp.substitutions(), new HashSet<>()), vars)) {
          return true;
        }
      }
    }
    return false;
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
    if (input.type() instanceof IntersectionType it) {
      for (TypeProjection comp : it.components()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (matchesProjection(comp, expected, selfTv, selfActual, trial, allowUnchecked)
            && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      return false;
    }
    if (input.type() instanceof FreshTypeVar ftv) {
      for (TypeProjection comp : ftv.properUppers()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (matchesProjection(comp, expected, selfTv, selfActual, trial, allowUnchecked)
            && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      for (TypeProjection comp : ftv.nonProperUppers()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (matchesProjection(comp, expected, selfTv, selfActual, trial, allowUnchecked)
            && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      return false;
    }
    Class<?> inputType = input.erasedType();
    if (!raw.isAssignableFrom(inputType)) {
      return false;
    }
    Map<TypeVariable<?>, Type> inputSuperMap;
    if (input.type() instanceof ParameterizedType pt) {
      Type resolved = substituteType(pt, input.substitutions(), new HashSet<>());
      ParameterizedType resolvedPt = resolved instanceof ParameterizedType rpt ? rpt : pt;
      if (raw == inputType
          && !sameProjectedType(
              resolvedPt.getOwnerType(), input.substitutions(),
              expected.getOwnerType(), typeArgs.substitutions())) {
        return false;
      }
      if (raw != inputType) {
        resolvedPt = captureWildcards(resolvedPt);
      }
      inputSuperMap = new HashMap<>();
      recordSupertype(resolvedPt, inputSuperMap, new HashSet<>());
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
    if (a instanceof IntersectionType aIt && b instanceof IntersectionType bIt) {
      if (aIt.components().size() != bIt.components().size()) {
        return false;
      }
      for (int i = 0; i < aIt.components().size(); i++) {
        TypeProjection ac = aIt.components().get(i);
        TypeProjection bc = bIt.components().get(i);
        if (!sameProjectedType(ac.type(), ac.substitutions(), bc.type(), bc.substitutions())) {
          return false;
        }
      }
      return true;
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
    // sameProjectedType, and the iteration bound guards against expansive recursive hierarchies.
    for (int iterations = 0; iterations < 64; iterations++) {
      int before = typeArgs.constraintCount();
      if (!processWildcards(typeArgs) || !reconcileConstraints(typeArgs)) {
        return false;
      }
      if (typeArgs.constraintCount() == before) {
        return true;
      }
    }
    return false;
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
        if (exact.type() instanceof FreshTypeVar) {
          continue;
        }
        for (Class<?> input : direct) {
          if (!isProjectedSubtype(new TypeProjection(input, Map.of()), exact, typeArgs)) {
            if (exact.type() instanceof ParameterizedType pt && typeArgs.allowUnchecked()) {
              var directCheck = typeArgs.fork(exact.substitutions());
              if (!matchesProjection(
                      new TypeProjection(input, Map.of()), pt, null, null, directCheck, true)
                  || !processWildcards(directCheck)) {
                return false;
              }
              typeArgs.mergeFrom(directCheck);
            } else {
              return false;
            }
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
            Class<?> boundClass =
                eraseType(subBound, typeArgs.substitutions(), Object.class, new HashSet<>());
            if (!isErasedAssignable(exact, boundClass)) {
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
            Class<?> boundClass =
                eraseType(subBound, typeArgs.substitutions(), Object.class, new HashSet<>());
            if (!isErasedAssignable(exact, boundClass)) {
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
          boolean isSelfBound = mentionsTypeVariable(subBound, tv);
          if (isSelfBound) {
            selfBounds.add(boundProj);
          } else {
            allUppers.add(boundProj);
            if (subBound instanceof TypeVariable<?> boundTv
                && typeArgs.isInferrable(boundTv, null)) {
              propagateUpperBounds(tv, boundTv, allUppers, typeArgs);
            }
          }
          // JLS §18.3.1: incorporate L <: B for every lower bound L, including self-recursive B.
          for (TypeProjection lower : lowers) {
            boolean allowRawMatch =
                subBound instanceof ParameterizedType
                    && typeArgs.allowUnchecked()
                    && (isSelfBound
                        || (lower.type() instanceof Class<?> cls && direct.contains(cls)))
                    && !(lower.type() instanceof TypeVariable<?>)
                    && !(lower.type() instanceof WildcardType)
                    && !(lower.type() instanceof CaptureType);
            if (allowRawMatch) {
              ParameterizedType pt = (ParameterizedType) subBound;
              var boundCheck = typeArgs.fork(typeArgs.substitutions());
              if (!matchesProjection(lower, pt, null, null, boundCheck, true)
                  || !processWildcards(boundCheck)) {
                return false;
              }
              typeArgs.mergeFrom(boundCheck);
            } else if (!isProjectedSubtype(lower, boundProj, typeArgs)) {
              return false;
            }
          }
          if (typeArgs.inferred().containsKey(tv)) {
            break;
          }
        }
        if (typeArgs.inferred().containsKey(tv)) {
          continue;
        }
        for (int i = 0; i < allUppers.size(); i++) {
          for (int j = i + 1; j < allUppers.size(); j++) {
            if (!areUpperBoundsCompatible(allUppers.get(i), allUppers.get(j), typeArgs, false)) {
              return false;
            }
          }
        }
        for (TypeProjection selfBound : selfBounds) {
          if (!isErasedUpperBoundCompatibleWithAll(selfBound, allUppers, typeArgs)) {
            return false;
          }
          for (TypeProjection upper : allUppers) {
            if (!incorporateInvariantUpperBounds(selfBound, upper, typeArgs)) {
              return false;
            }
          }
        }
      }
    }
    return true;
  }

  private static boolean isErasedAssignable(TypeProjection proj, Class<?> target) {
    if (proj.type() instanceof IntersectionType it) {
      for (TypeProjection comp : it.components()) {
        if (isErasedAssignable(comp, target)) {
          return true;
        }
      }
      return false;
    }
    if (proj.type() instanceof FreshTypeVar ftv) {
      for (TypeProjection comp : ftv.properUppers()) {
        if (isErasedAssignable(comp, target)) {
          return true;
        }
      }
      for (TypeProjection comp : ftv.nonProperUppers()) {
        if (isErasedAssignable(comp, target)) {
          return true;
        }
      }
      return target == Object.class;
    }
    return target.isAssignableFrom(proj.erasedType());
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
        // Propagate cur's recursive bounds (e.g. Comparable<E>) onto dependent variables F <: E
        // unless the bound recursively mentions tv itself.
        if (mentionsTypeVariable(subBound, tv)) {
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
      if (resolved.type() instanceof TypeVariable<?>
          || resolved.type() instanceof WildcardType
          || resolved.type() instanceof FreshTypeVar) {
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
      TypeProjection a, TypeProjection b, TypeArguments typeArgs, boolean checkWildcardSubtyping) {
    a = resolveProjection(a, typeArgs);
    b = resolveProjection(b, typeArgs);
    if (a.type() instanceof TypeVariable<?>
        || b.type() instanceof TypeVariable<?>
        || a.type() instanceof WildcardType
        || b.type() instanceof WildcardType
        || a.type() instanceof FreshTypeVar
        || b.type() instanceof FreshTypeVar) {
      return true;
    }
    Class<?> c1 = a.erasedType();
    Class<?> c2 = b.erasedType();
    boolean aUnresolved = hasUnresolvedProjection(a, typeArgs);
    boolean bUnresolved = hasUnresolvedProjection(b, typeArgs);
    if (!checkWildcardSubtyping || aUnresolved || bUnresolved) {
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
      // JLS §18.3.1: pairs of upper bounds only incorporate equality constraints on non-wildcard
      // arguments of common generic supertypes; wildcard constraints wait for JLS §18.4 resolution.
      return incorporateInvariantUpperBounds(a, b, typeArgs);
    }
    if (c1.isArray() || c2.isArray() || c1.isAssignableFrom(c2) || c2.isAssignableFrom(c1)) {
      return isUpperBoundSubtypeCompatible(a, b, c1, c2, typeArgs);
    }
    if (!c1.isInterface() && !c2.isInterface()) {
      return false;
    }
    return areCommonParameterizedSupertypesCompatible(a, b, typeArgs);
  }

  private static boolean areProperUpperBoundsCompatible(
      List<TypeProjection> properUppers, TypeArguments typeArgs) {
    for (int i = 0; i < properUppers.size(); i++) {
      for (int j = i + 1; j < properUppers.size(); j++) {
        if (!areUpperBoundsCompatible(properUppers.get(i), properUppers.get(j), typeArgs, true)) {
          return false;
        }
      }
    }
    return true;
  }

  private static boolean incorporateInvariantUpperBounds(
      TypeProjection a, TypeProjection b, TypeArguments typeArgs) {
    a = resolveProjection(a, typeArgs);
    b = resolveProjection(b, typeArgs);
    if (a.type() instanceof TypeVariable<?>
        || b.type() instanceof TypeVariable<?>
        || a.type() instanceof WildcardType
        || b.type() instanceof WildcardType
        || a.type() instanceof FreshTypeVar
        || b.type() instanceof FreshTypeVar) {
      return true;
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
    if (aCanSubB && !bCanSubA) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      if (!isProjectedSubtype(a, b, trial) || !processWildcards(trial)) {
        return false;
      }
      typeArgs.mergeFrom(trial);
      return true;
    }
    if (!aCanSubB) {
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
    } else if (!ab) {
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
      if (!hasUnresolvedProjection(
              new TypeProjection(aPt.getOwnerType(), aSup.substitutions()), typeArgs)
          && !hasUnresolvedProjection(
              new TypeProjection(bPt.getOwnerType(), bSup.substitutions()), typeArgs)
          && !sameProjectedType(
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
    if (type == null || type instanceof FreshTypeVar) {
      return false;
    }
    if (type instanceof TypeVariable<?> tv) {
      if (!seen.add(tv)) {
        return false;
      }
      try {
        Type mapped = map.get(tv);
        if (mapped != null) {
          return hasUnresolvedProjection(mapped, map, typeArgs, seen);
        }
        TypeProjection inferred = typeArgs.inferred().get(tv);
        if (inferred != null) {
          return hasUnresolvedProjection(inferred.type(), inferred.substitutions(), typeArgs, seen);
        }
        return true;
      } finally {
        seen.remove(tv);
      }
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
    } else if (type instanceof IntersectionType it) {
      for (TypeProjection comp : it.components()) {
        if (hasUnresolvedProjection(comp.type(), comp.substitutions(), typeArgs, seen)) {
          return true;
        }
      }
    }
    return false;
  }

  private static TypeProjection resolveProjection(
      TypeProjection projection, TypeArguments typeArgs) {
    Type resolved = substituteType(projection.type(), projection.substitutions(), new HashSet<>());
    if (resolved instanceof TypeVariable<?> tv) {
      TypeProjection inferred = typeArgs.inferred().get(tv);
      if (inferred != null) {
        return resolveProjection(inferred, typeArgs);
      }
    }
    if (!typeArgs.inferred().isEmpty()
        && mentionsAnyTypeVariable(resolved, typeArgs.inferred().keySet())) {
      Map<TypeVariable<?>, Type> inferredMap = new HashMap<>(typeArgs.inferred().size());
      for (var entry : typeArgs.inferred().entrySet()) {
        TypeProjection val = entry.getValue();
        inferredMap.put(
            entry.getKey(), substituteType(val.type(), val.substitutions(), new HashSet<>()));
      }
      Type applied = substituteType(resolved, inferredMap, new HashSet<>());
      if (applied != resolved) {
        return new TypeProjection(applied, Map.of());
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
    if (subtype.type() instanceof CaptureType ct) {
      if (supertype.type() == ct) {
        return true;
      }
      Type[] upper = ct.wildcard().getUpperBounds();
      return isProjectedSubtype(
          new TypeProjection(upper.length > 0 ? upper[0] : Object.class, subtype.substitutions()),
          supertype,
          typeArgs);
    }
    if (supertype.type() instanceof CaptureType ct) {
      Type[] lower = ct.wildcard().getLowerBounds();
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
    if (supertype.type() == Object.class) {
      return true;
    }
    if (supertype.type() instanceof IntersectionType supIt) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      for (TypeProjection comp : supIt.components()) {
        if (!isProjectedSubtype(subtype, comp, trial) || !processWildcards(trial)) {
          return false;
        }
      }
      typeArgs.mergeFrom(trial);
      return true;
    }
    if (subtype.type() instanceof IntersectionType subIt) {
      for (TypeProjection comp : subIt.components()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (isProjectedSubtype(comp, supertype, trial) && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      return false;
    }
    if (supertype.type() instanceof FreshTypeVar supFtv) {
      return subtype.type() instanceof FreshTypeVar subFtv
          && (subFtv.source().equals(supFtv.source())
              || subFtv.varUppers().contains(supFtv.source()));
    }
    if (subtype.type() instanceof FreshTypeVar subFtv) {
      for (TypeProjection comp : subFtv.properUppers()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (isProjectedSubtype(comp, supertype, trial) && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      for (TypeProjection comp : subFtv.nonProperUppers()) {
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (isProjectedSubtype(comp, supertype, trial) && processWildcards(trial)) {
          typeArgs.mergeFrom(trial);
          return true;
        }
      }
      return false;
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

  private static boolean resolveRemainingTypeVariables(TypeArguments typeArgs) {
    return resolveTypeVariables(
        Arrays.asList(typeArgs.declaration().getTypeParameters()), typeArgs);
  }

  private static boolean resolveTypeVariables(List<TypeVariable<?>> scope, TypeArguments typeArgs) {
    while (true) {
      List<TypeVariable<?>> unresolved = new ArrayList<>();
      for (TypeVariable<?> tv : scope) {
        if (!typeArgs.inferred().containsKey(tv)) {
          unresolved.add(tv);
        }
      }
      if (unresolved.isEmpty()) {
        return true;
      }
      List<TypeVariable<?>> scc = findMinimalDependencyScc(unresolved, typeArgs);
      if (!resolveScc(scc, typeArgs)) {
        return false;
      }
    }
  }

  private static List<TypeVariable<?>> findMinimalDependencyScc(
      List<TypeVariable<?>> unresolved, TypeArguments typeArgs) {
    Set<TypeVariable<?>> unresolvedSet = new LinkedHashSet<>(unresolved);
    Map<TypeVariable<?>, Set<TypeVariable<?>>> deps = new LinkedHashMap<>();
    for (TypeVariable<?> tv : unresolved) {
      deps.put(tv, new LinkedHashSet<>());
    }
    for (TypeVariable<?> tv : unresolved) {
      for (TypeProjection lower : typeArgs.lowerBounds().getOrDefault(tv, List.of())) {
        TypeProjection resolved = resolveProjection(lower, typeArgs);
        collectMentionedVars(resolved.type(), unresolvedSet, deps.get(tv));
      }
      for (TypeProjection upper : typeArgs.upperBounds().getOrDefault(tv, List.of())) {
        TypeProjection resolved = resolveProjection(upper, typeArgs);
        collectMentionedVars(resolved.type(), unresolvedSet, deps.get(tv));
        if (resolved.type() instanceof TypeVariable<?> uTv && unresolvedSet.contains(uTv)) {
          deps.get(uTv).add(tv);
        }
      }
      for (Type bound : tv.getBounds()) {
        if (bound == Object.class) {
          continue;
        }
        TypeProjection resolved =
            resolveProjection(new TypeProjection(bound, typeArgs.substitutions()), typeArgs);
        collectMentionedVars(resolved.type(), unresolvedSet, deps.get(tv));
        if (resolved.type() instanceof TypeVariable<?> bTv && unresolvedSet.contains(bTv)) {
          deps.get(bTv).add(tv);
        }
      }
      deps.get(tv).remove(tv);
    }

    // Find a minimal strongly connected component with no outgoing dependency outside itself.
    for (TypeVariable<?> start : unresolved) {
      Set<TypeVariable<?>> reachable = computeReachable(start, deps);
      boolean closed = true;
      for (TypeVariable<?> node : reachable) {
        if (!computeReachable(node, deps).equals(reachable)) {
          closed = false;
          break;
        }
      }
      if (closed) {
        List<TypeVariable<?>> scc = new ArrayList<>();
        for (TypeVariable<?> tv : unresolved) {
          if (reachable.contains(tv)) {
            scc.add(tv);
          }
        }
        return scc;
      }
    }
    return unresolved;
  }

  private static Set<TypeVariable<?>> computeReachable(
      TypeVariable<?> start, Map<TypeVariable<?>, Set<TypeVariable<?>>> deps) {
    Set<TypeVariable<?>> visited = new LinkedHashSet<>();
    Deque<TypeVariable<?>> queue = new ArrayDeque<>();
    visited.add(start);
    queue.add(start);
    while (!queue.isEmpty()) {
      TypeVariable<?> cur = queue.remove();
      for (TypeVariable<?> next : deps.getOrDefault(cur, Set.of())) {
        if (visited.add(next)) {
          queue.add(next);
        }
      }
    }
    return visited;
  }

  private static void collectMentionedVars(
      Type type, Set<TypeVariable<?>> candidates, Set<TypeVariable<?>> out) {
    if (type == null) {
      return;
    }
    if (type instanceof TypeVariable<?> tv) {
      if (candidates.contains(tv)) {
        out.add(tv);
      }
      return;
    }
    if (type instanceof ParameterizedType pt) {
      collectMentionedVars(pt.getOwnerType(), candidates, out);
      for (Type arg : pt.getActualTypeArguments()) {
        collectMentionedVars(arg, candidates, out);
      }
    } else if (type instanceof WildcardType wt) {
      for (Type ub : wt.getUpperBounds()) {
        collectMentionedVars(ub, candidates, out);
      }
      for (Type lb : wt.getLowerBounds()) {
        collectMentionedVars(lb, candidates, out);
      }
    } else if (type instanceof GenericArrayType gat) {
      collectMentionedVars(gat.getGenericComponentType(), candidates, out);
    } else if (type instanceof IntersectionType it) {
      for (TypeProjection comp : it.components()) {
        collectMentionedVars(
            substituteType(comp.type(), comp.substitutions(), new HashSet<>()), candidates, out);
      }
    }
  }

  private static boolean resolveScc(List<TypeVariable<?>> scc, TypeArguments typeArgs) {
    Set<TypeVariable<?>> sccSet = new LinkedHashSet<>(scc);

    // 1. If any variable in the SCC has concrete lower bounds, attempt JLS §18.4 lower-bound
    // resolution first; if that fails, fall back to upper-bound resolution for SCC variables
    // without non-proper upper bounds.
    List<TypeVariable<?>> withConcreteLowers = new ArrayList<>();
    for (TypeVariable<?> tv : scc) {
      if (!collectConcreteLowers(tv, typeArgs).isEmpty()) {
        withConcreteLowers.add(tv);
      }
    }
    if (!withConcreteLowers.isEmpty()) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      boolean allLubbed = true;
      for (TypeVariable<?> tv : withConcreteLowers) {
        TypeProjection lub = computeLub(collectConcreteLowers(tv, trial), List.of(), 0, trial);
        if (lub == null) {
          allLubbed = false;
          break;
        }
        trial.inferred().put(tv, lub);
      }
      if (allLubbed && resolveTypeConstraints(trial) && resolveTypeVariables(scc, trial)) {
        typeArgs.mergeFrom(trial);
        return true;
      }

      List<TypeVariable<?>> properUpperOnly = new ArrayList<>();
      for (TypeVariable<?> tv : scc) {
        if (collectVarUppersInScc(tv, sccSet, typeArgs).isEmpty()
            && collectNonProperParamUppers(tv, sccSet, typeArgs).isEmpty()) {
          properUpperOnly.add(tv);
        }
      }
      if (!properUpperOnly.isEmpty()) {
        var upperTrial = typeArgs.fork(typeArgs.substitutions());
        boolean compatible = true;
        for (TypeVariable<?> tv : properUpperOnly) {
          List<TypeProjection> proper = collectProperUppers(tv, sccSet, upperTrial);
          if (!areProperUpperBoundsCompatible(proper, upperTrial)) {
            compatible = false;
            break;
          }
          List<TypeProjection> minimal = minimizeUpperBounds(proper, upperTrial);
          upperTrial.inferred().put(tv, makeGlb(minimal));
        }
        if (compatible
            && resolveTypeConstraints(upperTrial)
            && resolveTypeVariables(scc, upperTrial)) {
          typeArgs.mergeFrom(upperTrial);
          return true;
        }
      }
      return false;
    }

    // 2. Single non-recursive variable with upper bounds only: resolve to glb(proper uppers).
    if (scc.size() == 1 && !hasSelfBound(scc.get(0), typeArgs)) {
      TypeVariable<?> tv = scc.get(0);
      List<TypeProjection> proper = collectProperUppers(tv, sccSet, typeArgs);
      if (!areProperUpperBoundsCompatible(proper, typeArgs)) {
        return false;
      }
      List<TypeProjection> minimal = minimizeUpperBounds(proper, typeArgs);
      TypeProjection glb = makeGlb(minimal);
      typeArgs.inferred().put(tv, glb);
      return resolveTypeConstraints(typeArgs);
    }

    // 3. Recursive or mutually dependent upper-only SCC (JLS §18.4):
    // First attempt proper upper-bound instantiation for variables that have explicit upper bounds.
    List<TypeVariable<?>> withExplicitUppers = new ArrayList<>();
    for (TypeVariable<?> tv : scc) {
      if (hasExplicitProperUpperBound(tv, sccSet, typeArgs)) {
        withExplicitUppers.add(tv);
      }
    }
    if (!withExplicitUppers.isEmpty()) {
      var trial = typeArgs.fork(typeArgs.substitutions());
      boolean compatible = true;
      for (TypeVariable<?> tv : withExplicitUppers) {
        List<TypeProjection> proper = collectProperUppers(tv, sccSet, trial);
        if (!areProperUpperBoundsCompatible(proper, trial)) {
          compatible = false;
          break;
        }
        List<TypeProjection> minimal = minimizeUpperBounds(proper, trial);
        trial.inferred().put(tv, makeGlb(minimal));
      }
      if (compatible && resolveTypeConstraints(trial) && resolveTypeVariables(scc, trial)) {
        typeArgs.mergeFrom(trial);
        return true;
      }
    }

    // Fallback: fresh capture type variables Z_i (JLS §18.4) with intersection well-formedness.
    Map<TypeVariable<?>, FreshTypeVar> freshVars = new LinkedHashMap<>();
    Map<TypeVariable<?>, Type> freshTypeMap = new LinkedHashMap<>();
    for (TypeVariable<?> tv : scc) {
      List<TypeProjection> proper = collectProperUppers(tv, sccSet, typeArgs);
      if (!areProperUpperBoundsCompatible(proper, typeArgs)) {
        return false;
      }
      List<TypeProjection> minimal = minimizeUpperBounds(proper, typeArgs);
      List<TypeVariable<?>> varUppers = collectVarUppersInScc(tv, sccSet, typeArgs);
      List<TypeProjection> nonProperParamUppers = collectNonProperParamUppers(tv, sccSet, typeArgs);
      FreshTypeVar ftv = new FreshTypeVar(tv, Set.copyOf(varUppers), minimal, nonProperParamUppers);
      freshVars.put(tv, ftv);
      freshTypeMap.put(tv, ftv);
    }

    for (TypeVariable<?> tv : scc) {
      FreshTypeVar ftv = freshVars.get(tv);
      List<TypeProjection> minimal = ftv.properUppers();
      Set<TypeVariable<?>> varUppers = ftv.varUppers();
      List<TypeProjection> nonProperParamUppers = ftv.nonProperUppers();

      // JLS §4.9: an intersection type cannot combine a type-variable bound with a class bound
      // unless the class bound is already subsumed by one of the type-variable upper bounds.
      if (!varUppers.isEmpty()) {
        for (TypeProjection u : minimal) {
          Class<?> erased = u.erasedType();
          if (!erased.isInterface()
              && erased != Object.class
              && !isSubsumedByFreshVarUppers(u, varUppers, freshVars, typeArgs)) {
            return false;
          }
        }
      }

      // Check compatibility of each proper upper bound against every recursive/dependent
      // parameterized upper bound (e.g. Comparable<E>, Comparable<? super E>).
      for (TypeProjection paramUpper : nonProperParamUppers) {
        if (!(paramUpper.type() instanceof ParameterizedType pt)
            || !(pt.getRawType() instanceof Class<?> raw)) {
          continue;
        }
        boolean selfRecursive = mentionsTypeVariable(paramUpper.type(), tv);
        Type subParamUpper =
            substituteType(
                substituteType(paramUpper.type(), paramUpper.substitutions(), new HashSet<>()),
                freshTypeMap,
                new HashSet<>());
        TypeProjection freshParamUpper = new TypeProjection(subParamUpper, Map.of());
        for (TypeProjection u : minimal) {
          var subsumedTrial = typeArgs.fork(typeArgs.substitutions());
          if (isProjectedSubtype(u, freshParamUpper, subsumedTrial)
              && processWildcards(subsumedTrial)
              && subsumedTrial.constraintCount() == typeArgs.constraintCount()) {
            continue;
          }
          if (raw.isAssignableFrom(u.erasedType())) {
            TypeProjection rawSuper = findParameterizedSupertype(u, raw);
            if (rawSuper == null) {
              // Raw supertype inheritance (e.g. RawComp implements Comparable) is unchecked only.
              if (!typeArgs.allowUnchecked()) {
                return false;
              }
            } else if (isUnboundedParameterized(rawSuper, raw)) {
              // javac rejects glb(A, G<?>, G<...Z...>) when G<?> is in a multi-bound intersection
              // of proper bounds on a self-recursive variable (e.g. Number & Comparable<?>).
              if (selfRecursive && minimal.size() > 1) {
                return false;
              }
            } else {
              return false;
            }
          } else if (sharesNonUnboundedParameterizedSupertype(u, paramUpper)) {
            return false;
          }
        }
      }
    }

    for (var entry : freshVars.entrySet()) {
      typeArgs.inferred().put(entry.getKey(), new TypeProjection(entry.getValue(), Map.of()));
    }
    return resolveTypeConstraints(typeArgs);
  }

  private static boolean isSubsumedByFreshVarUppers(
      TypeProjection bound,
      Set<TypeVariable<?>> varUppers,
      Map<TypeVariable<?>, FreshTypeVar> freshVars,
      TypeArguments typeArgs) {
    for (TypeVariable<?> uTv : varUppers) {
      FreshTypeVar ftv = freshVars.get(uTv);
      if (ftv == null) {
        continue;
      }
      var trial = typeArgs.fork(typeArgs.substitutions());
      if (isProjectedSubtype(new TypeProjection(ftv, Map.of()), bound, trial)
          && processWildcards(trial)
          && trial.constraintCount() == typeArgs.constraintCount()) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasSelfBound(TypeVariable<?> tv, TypeArguments typeArgs) {
    for (Type bound : tv.getBounds()) {
      if (bound != Object.class
          && mentionsTypeVariable(
              substituteType(bound, typeArgs.substitutions(), new HashSet<>()), tv)) {
        return true;
      }
    }
    return false;
  }

  private static List<TypeProjection> collectConcreteLowers(
      TypeVariable<?> tv, TypeArguments typeArgs) {
    List<TypeProjection> lowers = new ArrayList<>();
    for (TypeProjection lower : typeArgs.lowerBounds().getOrDefault(tv, List.of())) {
      TypeProjection resolved = resolveProjection(lower, typeArgs);
      if (resolved.type() != null && !hasUnresolvedProjection(resolved, typeArgs)) {
        lowers.add(resolved);
      }
    }
    return lowers;
  }

  private static boolean hasExplicitProperUpperBound(
      TypeVariable<?> tv, Set<TypeVariable<?>> sccSet, TypeArguments typeArgs) {
    for (TypeProjection upper : typeArgs.upperBounds().getOrDefault(tv, List.of())) {
      TypeProjection resolved = resolveProjection(upper, typeArgs);
      if (resolved.type() != null && !mentionsAnyTypeVariable(resolved.type(), sccSet)) {
        return true;
      }
    }
    for (Type bound : tv.getBounds()) {
      if (bound == Object.class) {
        continue;
      }
      TypeProjection resolved =
          resolveProjection(new TypeProjection(bound, typeArgs.substitutions()), typeArgs);
      if (resolved.type() != null
          && resolved.type() != Object.class
          && !mentionsAnyTypeVariable(resolved.type(), sccSet)) {
        return true;
      }
    }
    return false;
  }

  private static List<TypeProjection> collectProperUppers(
      TypeVariable<?> tv, Set<TypeVariable<?>> sccSet, TypeArguments typeArgs) {
    List<TypeProjection> proper = new ArrayList<>();
    for (TypeProjection upper : typeArgs.upperBounds().getOrDefault(tv, List.of())) {
      TypeProjection resolved = resolveProjection(upper, typeArgs);
      if (isProperUpperCandidate(resolved, sccSet, typeArgs)) {
        proper.add(resolved);
      }
    }
    for (Type bound : tv.getBounds()) {
      if (bound == Object.class) {
        continue;
      }
      TypeProjection resolved =
          resolveProjection(new TypeProjection(bound, typeArgs.substitutions()), typeArgs);
      if (isProperUpperCandidate(resolved, sccSet, typeArgs)) {
        proper.add(resolved);
      }
    }
    return proper;
  }

  private static boolean isProperUpperCandidate(
      TypeProjection resolved, Set<TypeVariable<?>> sccSet, TypeArguments typeArgs) {
    return resolved.type() != null
        && resolved.type() != Object.class
        && !(resolved.type() instanceof TypeVariable<?>)
        && !(resolved.type() instanceof WildcardType)
        && !mentionsAnyTypeVariable(resolved.type(), sccSet)
        && !hasUnresolvedProjection(resolved, typeArgs);
  }

  private static List<TypeVariable<?>> collectVarUppersInScc(
      TypeVariable<?> tv, Set<TypeVariable<?>> sccSet, TypeArguments typeArgs) {
    List<TypeVariable<?>> vars = new ArrayList<>();
    for (TypeProjection upper : typeArgs.upperBounds().getOrDefault(tv, List.of())) {
      TypeProjection resolved = resolveProjection(upper, typeArgs);
      if (resolved.type() instanceof TypeVariable<?> uTv
          && !uTv.equals(tv)
          && sccSet.contains(uTv)
          && !vars.contains(uTv)) {
        vars.add(uTv);
      }
    }
    for (Type bound : tv.getBounds()) {
      TypeProjection resolved =
          resolveProjection(new TypeProjection(bound, typeArgs.substitutions()), typeArgs);
      if (resolved.type() instanceof TypeVariable<?> bTv
          && !bTv.equals(tv)
          && sccSet.contains(bTv)
          && !vars.contains(bTv)) {
        vars.add(bTv);
      }
    }
    return vars;
  }

  private static List<TypeProjection> collectNonProperParamUppers(
      TypeVariable<?> tv, Set<TypeVariable<?>> sccSet, TypeArguments typeArgs) {
    List<TypeProjection> result = new ArrayList<>();
    for (TypeProjection upper : typeArgs.upperBounds().getOrDefault(tv, List.of())) {
      TypeProjection resolved = resolveProjection(upper, typeArgs);
      if (resolved.type() instanceof ParameterizedType
          && mentionsAnyTypeVariable(resolved.type(), sccSet)) {
        result.add(resolved);
      }
    }
    for (Type bound : tv.getBounds()) {
      if (bound == Object.class) {
        continue;
      }
      TypeProjection resolved =
          resolveProjection(new TypeProjection(bound, typeArgs.substitutions()), typeArgs);
      if (resolved.type() instanceof ParameterizedType
          && mentionsAnyTypeVariable(resolved.type(), sccSet)) {
        result.add(resolved);
      }
    }
    return result;
  }

  private static List<TypeProjection> minimizeUpperBounds(
      List<TypeProjection> uppers, TypeArguments typeArgs) {
    List<TypeProjection> unique = new ArrayList<>();
    for (TypeProjection u : uppers) {
      if (u.type() == null || u.type() == Object.class) {
        continue;
      }
      boolean dup = false;
      for (TypeProjection existing : unique) {
        if (sameProjectedType(
            u.type(), u.substitutions(), existing.type(), existing.substitutions())) {
          dup = true;
          break;
        }
      }
      if (!dup) {
        unique.add(u);
      }
    }
    List<TypeProjection> minimal = new ArrayList<>();
    for (int i = 0; i < unique.size(); i++) {
      TypeProjection cand = unique.get(i);
      boolean subsumed = false;
      for (int j = 0; j < unique.size(); j++) {
        if (i == j) {
          continue;
        }
        TypeProjection other = unique.get(j);
        var trial = typeArgs.fork(typeArgs.substitutions());
        if (isProjectedSubtype(other, cand, trial) && processWildcards(trial)) {
          subsumed = true;
          break;
        }
      }
      if (!subsumed) {
        minimal.add(cand);
      }
    }
    return minimal;
  }

  private static TypeProjection makeGlb(List<TypeProjection> minimal) {
    if (minimal.isEmpty()) {
      return new TypeProjection(Object.class, Map.of());
    }
    if (minimal.size() == 1) {
      return minimal.get(0);
    }
    return new TypeProjection(new IntersectionType(List.copyOf(minimal)), Map.of());
  }

  private static TypeProjection findParameterizedSupertype(TypeProjection proj, Class<?> raw) {
    for (TypeProjection sup : collectSupertypes(proj)) {
      if (sup.type() instanceof ParameterizedType pt && raw.equals(pt.getRawType())) {
        return sup;
      }
    }
    return null;
  }

  private static boolean sharesNonUnboundedParameterizedSupertype(
      TypeProjection u, TypeProjection paramUpper) {
    Map<Class<?>, TypeProjection> pSupers = new HashMap<>();
    for (TypeProjection sup : collectSupertypes(paramUpper)) {
      if (sup.type() instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw) {
        pSupers.putIfAbsent(raw, sup);
      }
    }
    for (TypeProjection uSup : collectSupertypes(u)) {
      if (uSup.type() instanceof ParameterizedType uPt
          && uPt.getRawType() instanceof Class<?> raw
          && pSupers.containsKey(raw)
          && !isUnboundedParameterized(uSup, raw)) {
        return true;
      }
    }
    return false;
  }

  private static TypeProjection computeLub(
      List<TypeProjection> types,
      List<List<TypeProjection>> activeLubs,
      int depth,
      TypeArguments typeArgs) {
    if (types.isEmpty()) {
      return null;
    }
    List<TypeProjection> unique = new ArrayList<>(types.size());
    for (TypeProjection tp : types) {
      boolean dup = false;
      for (TypeProjection existing : unique) {
        if (sameProjectedType(
            tp.type(), tp.substitutions(), existing.type(), existing.substitutions())) {
          dup = true;
          break;
        }
      }
      if (!dup) {
        unique.add(tp);
      }
    }
    if (unique.size() == 1) {
      return unique.get(0);
    }
    if (depth > 8 || hasActiveLub(activeLubs, unique)) {
      return new TypeProjection(Object.class, Map.of());
    }
    List<List<TypeProjection>> nextActive = new ArrayList<>(activeLubs.size() + 1);
    nextActive.addAll(activeLubs);
    nextActive.add(unique);

    List<Map<Class<?>, TypeProjection>> superMaps = new ArrayList<>(unique.size());
    Set<Class<?>> commonErased = null;
    for (TypeProjection tp : unique) {
      Map<Class<?>, TypeProjection> supMap = new LinkedHashMap<>();
      for (TypeProjection sup : collectSupertypes(tp)) {
        supMap.putIfAbsent(sup.erasedType(), sup);
      }
      superMaps.add(supMap);
      if (commonErased == null) {
        commonErased = new LinkedHashSet<>(supMap.keySet());
      } else {
        commonErased.retainAll(supMap.keySet());
      }
    }
    if (commonErased == null || commonErased.isEmpty()) {
      return new TypeProjection(Object.class, Map.of());
    }
    List<Class<?>> mec = new ArrayList<>();
    for (Class<?> cand : commonErased) {
      boolean hasStrictSub = false;
      for (Class<?> other : commonErased) {
        if (!cand.equals(other) && cand.isAssignableFrom(other)) {
          hasStrictSub = true;
          break;
        }
      }
      if (!hasStrictSub) {
        mec.add(cand);
      }
    }
    List<TypeProjection> mecProjections = new ArrayList<>(mec.size());
    for (Class<?> raw : mec) {
      mecProjections.add(mergeCommonSupertype(raw, superMaps, nextActive, depth, typeArgs));
    }
    return makeGlb(mecProjections);
  }

  private static boolean hasActiveLub(
      List<List<TypeProjection>> activeLubs, List<TypeProjection> current) {
    for (List<TypeProjection> prev : activeLubs) {
      if (prev.size() != current.size()) {
        continue;
      }
      boolean allMatch = true;
      for (TypeProjection c : current) {
        boolean found = false;
        for (TypeProjection p : prev) {
          if (sameProjectedType(c.type(), c.substitutions(), p.type(), p.substitutions())) {
            found = true;
            break;
          }
        }
        if (!found) {
          allMatch = false;
          break;
        }
      }
      if (allMatch) {
        return true;
      }
    }
    return false;
  }

  private static TypeProjection mergeCommonSupertype(
      Class<?> raw,
      List<Map<Class<?>, TypeProjection>> superMaps,
      List<List<TypeProjection>> activeLubs,
      int depth,
      TypeArguments typeArgs) {
    TypeVariable<?>[] tvars = raw.getTypeParameters();
    if (tvars.length == 0) {
      return new TypeProjection(raw, Map.of());
    }
    List<Type[]> argLists = new ArrayList<>(superMaps.size());
    List<Map<TypeVariable<?>, Type>> subMaps = new ArrayList<>(superMaps.size());
    Type owner = null;
    for (Map<Class<?>, TypeProjection> supMap : superMaps) {
      TypeProjection sup = supMap.get(raw);
      if (sup == null || !(sup.type() instanceof ParameterizedType pt)) {
        return new TypeProjection(raw, Map.of());
      }
      Type[] args = pt.getActualTypeArguments();
      if (args.length != tvars.length) {
        return new TypeProjection(raw, Map.of());
      }
      argLists.add(args);
      subMaps.add(sup.substitutions());
      owner = pt.getOwnerType();
    }
    List<Type> mergedArgs = new ArrayList<>(tvars.length);
    for (int i = 0; i < tvars.length; i++) {
      mergedArgs.add(mergeTypeArgs(argLists, subMaps, i, activeLubs, depth, typeArgs));
    }
    return new TypeProjection(new SubstitutedParameterizedType(raw, owner, mergedArgs), Map.of());
  }

  private static Type mergeTypeArgs(
      List<Type[]> argLists,
      List<Map<TypeVariable<?>, Type>> subMaps,
      int index,
      List<List<TypeProjection>> activeLubs,
      int depth,
      TypeArguments typeArgs) {
    List<Type> resolvedArgs = new ArrayList<>(argLists.size());
    for (int j = 0; j < argLists.size(); j++) {
      resolvedArgs.add(substituteType(argLists.get(j)[index], subMaps.get(j), new HashSet<>()));
    }
    boolean allSame = true;
    Type first = resolvedArgs.get(0);
    for (int j = 1; j < resolvedArgs.size(); j++) {
      if (!sameProjectedType(first, Map.of(), resolvedArgs.get(j), Map.of())) {
        allSame = false;
        break;
      }
    }
    if (allSame) {
      return first;
    }
    boolean hasExtends = false;
    boolean hasSuper = false;
    for (Type arg : resolvedArgs) {
      if (arg instanceof WildcardType wt) {
        if (wt.getLowerBounds().length > 0) {
          hasSuper = true;
        } else {
          Type[] ubs = wt.getUpperBounds();
          Type ub = ubs.length > 0 ? ubs[0] : Object.class;
          if (ub == Object.class) {
            return new SubstitutedWildcardType(List.of(Object.class), List.of());
          }
          hasExtends = true;
        }
      }
    }
    if (hasSuper) {
      if (hasExtends) {
        return new SubstitutedWildcardType(List.of(Object.class), List.of());
      }
      // JLS §4.10.4 lcta: ? super U with V or ? super V merges to ? super glb(U, V).
      List<TypeProjection> lowerInputs = new ArrayList<>(resolvedArgs.size());
      for (Type arg : resolvedArgs) {
        Type bound = arg instanceof WildcardType wt ? wt.getLowerBounds()[0] : arg;
        lowerInputs.add(new TypeProjection(bound, Map.of()));
      }
      for (int i = 0; i < lowerInputs.size(); i++) {
        for (int j = i + 1; j < lowerInputs.size(); j++) {
          var checkTrial = typeArgs.fork(typeArgs.substitutions());
          if (!areUpperBoundsCompatible(lowerInputs.get(i), lowerInputs.get(j), checkTrial, true)) {
            return new SubstitutedWildcardType(List.of(Object.class), List.of());
          }
        }
      }
      List<TypeProjection> minimal = minimizeUpperBounds(lowerInputs, typeArgs);
      TypeProjection glb = makeGlb(minimal);
      Type glbType = substituteType(glb.type(), glb.substitutions(), new HashSet<>());
      return new SubstitutedWildcardType(List.of(Object.class), List.of(glbType));
    }
    // JLS §4.10.4 lcta: distinct invariant or upper-bounded wildcard args merge to ? extends lub.
    List<TypeProjection> upperInputs = new ArrayList<>(resolvedArgs.size());
    for (Type arg : resolvedArgs) {
      if (arg instanceof WildcardType wt) {
        Type[] ubs = wt.getUpperBounds();
        Type ub = ubs.length > 0 ? ubs[0] : Object.class;
        upperInputs.add(new TypeProjection(ub, Map.of()));
      } else {
        upperInputs.add(new TypeProjection(arg, Map.of()));
      }
    }
    TypeProjection lub = computeLub(upperInputs, activeLubs, depth + 1, typeArgs);
    if (lub == null || lub.type() == Object.class) {
      return new SubstitutedWildcardType(List.of(Object.class), List.of());
    }
    Type lubType = substituteType(lub.type(), lub.substitutions(), new HashSet<>());
    return new SubstitutedWildcardType(List.of(lubType), List.of());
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
    if (root.type() instanceof IntersectionType it) {
      queue.addAll(it.components());
    } else if (root.type() instanceof FreshTypeVar ftv) {
      queue.addAll(ftv.properUppers());
      queue.addAll(ftv.nonProperUppers());
    } else {
      queue.add(root);
    }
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
        Type resolved = substituteType(pt, cur.substitutions(), new HashSet<>());
        ParameterizedType resolvedPt = resolved instanceof ParameterizedType rpt ? rpt : pt;
        Map<TypeVariable<?>, Type> merged = new HashMap<>(cur.substitutions());
        TypeVariable<?>[] tvars = raw.getTypeParameters();
        Type[] targs = resolvedPt.getActualTypeArguments();
        int count = Math.min(tvars.length, targs.length);
        for (int i = 0; i < count; i++) {
          merged.put(tvars[i], substituteType(targs[i], cur.substitutions(), new HashSet<>()));
        }
        nextSubs = merged;
      } else if (hasRawTypeParameters(raw)) {
        Class<?> superCls = raw.getSuperclass();
        if (superCls != null) {
          queue.add(new TypeProjection(superCls, Map.of()));
        }
        for (Class<?> iface : raw.getInterfaces()) {
          queue.add(new TypeProjection(iface, Map.of()));
        }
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

  private static ParameterizedType captureWildcards(ParameterizedType pt) {
    Type[] args = pt.getActualTypeArguments();
    boolean hasWildcard = false;
    for (Type arg : args) {
      if (arg instanceof WildcardType) {
        hasWildcard = true;
        break;
      }
    }
    if (!hasWildcard) {
      return pt;
    }
    List<Type> captured = new ArrayList<>(args.length);
    for (Type arg : args) {
      captured.add(arg instanceof WildcardType wt ? new CaptureType(wt) : arg);
    }
    return new SubstitutedParameterizedType(pt.getRawType(), pt.getOwnerType(), captured);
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
      List<CandidateExecutable> javaCandidates,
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
      return resolvePhase1(javaCandidates, phase1, superTypeMap, args, memberLabel, ownerName);
    }

    // Phase 2: Varargs match (only if Phase 1 yielded 0 compatible candidates)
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
          javaCandidates, phase2, superTypeMap, args, memberLabel, ownerName);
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
      List<CandidateExecutable> javaCandidates,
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

    Class<?>[] emittedArgTypes = emittedJavaArgTypes(args, initialWinner.effectiveParamTypes);
    boolean initialDirect = isDirectVarArgsCall(initialWinner, args, emittedArgTypes);

    ScoredCandidate finalWinner = initialWinner;
    if (initialDirect) {
      // Re-check JLS §15.12.2.5 specificity across every varargs overload applicable in javac to
      // the actual Java argument types emitted for initialWinner.
      List<ScoredCandidate> javaApplicable = new ArrayList<>();
      for (CandidateExecutable cand : javaCandidates) {
        if (!cand.varArgs()) {
          continue;
        }
        Executable exec = cand.executable();
        Class<?>[] params = cand.resolvedParamTypes();
        int fixed = params.length - 1;
        if (args.size() < fixed) {
          continue;
        }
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

      finalWinner = pickMostSpecific(javaApplicable);
      if (finalWinner == null) {
        return new ResolveResult.Ambiguous(formatSignatures(javaApplicable));
      }
      // A non-public, opposite-staticness, or unchecked overload can shadow the scored varargs
      // call, but cannot replace it.
      if (finalWinner != initialWinner
          && (!Modifier.isPublic(finalWinner.executable.getModifiers())
              || Modifier.isStatic(finalWinner.executable.getModifiers())
                  != Modifier.isStatic(initialWinner.executable.getModifiers())
              || !satisfiesGenericParameters(
                  finalWinner.candidate.declaration(),
                  superTypeMap,
                  emittedArgTypes,
                  null,
                  true,
                  finalWinner.fixedParamCount,
                  false))) {
        return shadowedOverload(
            initialWinner.executable, finalWinner.executable, memberLabel, ownerName);
      }
    }
    Class<?>[] finalEmittedArgTypes = emittedJavaArgTypes(args, finalWinner.effectiveParamTypes);
    int fixed = finalWinner.fixedParamCount;
    Class<?>[] winnerParams = finalWinner.candidate.resolvedParamTypes();
    boolean direct = isDirectVarArgsCall(finalWinner, args, finalEmittedArgTypes);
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

    // JLS §15.12.2.2–§15.12.2.3 consider every declaration (including varargs) at its declared
    // fixed arity before variable arity.
    for (CandidateExecutable cand : javaCandidates) {
      Executable exec = cand.executable();
      if (exec == finalWinner.executable) {
        continue;
      }
      Class<?>[] params = cand.resolvedParamTypes();
      if (params.length != emittedCallTypes.length) {
        continue;
      }
      EmittedApplicability applicability = emittedCallApplicability(emittedCallTypes, params);
      boolean strict = applicability == EmittedApplicability.STRICT;
      // A direct call loses to any applicable fixed overload. A packed call competes
      // as fixed arity itself, first by strict/loose applicability and then specificity.
      if (applicability == EmittedApplicability.NONE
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

  private static boolean isDirectVarArgsCall(
      ScoredCandidate winner, List<CobolArg> args, Class<?>[] emittedArgTypes) {
    int fixed = winner.fixedParamCount;
    // A single NULL or array must be passed as one element, not as the varargs array.
    return winner.candidate.declaration().isVarArgs()
        && !(args.size() == fixed + 1
            && (args.get(fixed).kind() == CobolArgKind.NULL_LITERAL
                || emittedArgTypes[fixed].isArray()));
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
      EmittedApplicability applicability = emittedCallApplicability(emittedArgTypes, params);
      if (applicability == EmittedApplicability.NONE) {
        continue;
      }
      if (exec != initialWinner.executable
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
      ScoredCandidate scored =
          exec == initialWinner.executable
              ? initialWinner
              : new ScoredCandidate(cand, exec, false, params.length, 0, params);
      if (applicability == EmittedApplicability.STRICT) {
        strictApplicable.add(scored);
      }
      looseApplicable.add(scored);
    }

    List<ScoredCandidate> javaApplicable =
        !strictApplicable.isEmpty() ? strictApplicable : looseApplicable;
    if (!javaApplicable.isEmpty()) {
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

  private enum EmittedApplicability {
    NONE,
    LOOSE,
    STRICT
  }

  private static EmittedApplicability emittedCallApplicability(
      Class<?>[] emittedTypes, Class<?>[] paramTypes) {
    boolean strict = true;
    for (int i = 0; i < paramTypes.length; i++) {
      if (!isJavaVarArgsArgApplicable(emittedTypes[i], paramTypes[i])) {
        return EmittedApplicability.NONE;
      }
      if (strict && !isSubtype(emittedTypes[i], paramTypes[i])) {
        strict = false;
      }
    }
    return strict ? EmittedApplicability.STRICT : EmittedApplicability.LOOSE;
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
