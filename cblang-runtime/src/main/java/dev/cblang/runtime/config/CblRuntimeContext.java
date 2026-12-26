package dev.cblang.runtime.config;

import dev.cblang.runtime.call.CblProgramRegistry;
import dev.cblang.runtime.call.CblSubprogram;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.runtime.io.CblConsole;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Runtime execution context for generated CBLang programs.
 *
 * <p>Implements the 4-tier runtime resolution order:
 *
 * <ol>
 *   <li>Programmatic {@link Builder} overrides
 *   <li>JVM system properties ({@code -Dcblang.file.backend}, {@code -Dcblang.encoding}, {@code
 *       -Dcblang.profile}, {@code -Dcblang.config}, {@code -Dcblang.noConfig}) and environment
 *       variables ({@code CBLANG_FILE_BACKEND}, {@code CBLANG_ENCODING}, {@code CBLANG_PROFILE},
 *       {@code DD_<NAME>}, {@code <NAME>})
 *   <li>Active {@code [runtime]} / {@code [runtime.files]} / {@code [runtime.programs]} and {@code
 *       [profile.<name>.runtime]} from {@code cblang.toml}
 *   <li>Built-in defaults ({@code file-backend = "local"}, {@code encoding = "ascii"})
 * </ol>
 */
public final class CblRuntimeContext {
  public static final String DEFAULT_FILE_BACKEND = "local";
  public static final String CLASSPATH_CONFIG_RESOURCE = "META-INF/cblang/cblang.toml";
  public static final String CLASSPATH_DEFAULT_PROFILE_RESOURCE = "META-INF/cblang/default-profile";
  public static final String MANIFEST_DEFAULT_PROFILE_ATTRIBUTE = "CBLang-Default-Profile";

  private static final String MANIFEST_RESOURCE = "META-INF/MANIFEST.MF";
  private static final boolean IS_WINDOWS =
      System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");

  private record EmbeddedConfig(CblangConfig config, String defaultProfile) {}

  private sealed interface CodeSourceLookup
      permits CodeSourceFound, CodeSourceAuthoritativeEmpty, CodeSourceUnavailable {}

  private record CodeSourceFound(EmbeddedConfig embedded) implements CodeSourceLookup {}

  private record CodeSourceAuthoritativeEmpty() implements CodeSourceLookup {
    static final CodeSourceAuthoritativeEmpty INSTANCE = new CodeSourceAuthoritativeEmpty();
  }

  private record CodeSourceUnavailable() implements CodeSourceLookup {
    static final CodeSourceUnavailable INSTANCE = new CodeSourceUnavailable();
  }

  private final String fileBackend;
  private final CblEncoding encoding;
  private final Map<String, String> fileBindings;
  private final Map<String, String> configFiles;
  private final Map<String, String> configPrograms;
  private final CblProgramRegistry programRegistry;
  private final List<String> commandLineArgs;
  private final Map<String, String> envOverrides;
  private final CblConsole console;
  private volatile int returnCode;

  private CblRuntimeContext(
      String fileBackend,
      CblEncoding encoding,
      Map<String, String> fileBindings,
      Map<String, String> configFiles,
      Map<String, String> configPrograms,
      Map<String, Function<CblRuntimeContext, CblSubprogram>> registeredPrograms,
      List<String> commandLineArgs,
      Map<String, String> envOverrides,
      CblConsole console) {
    String trimmedBackend = trimToNull(fileBackend);
    this.fileBackend = trimmedBackend == null ? DEFAULT_FILE_BACKEND : trimmedBackend;
    this.encoding = encoding != null ? encoding : CblEncoding.ASCII;
    this.fileBindings = Collections.unmodifiableMap(new LinkedHashMap<>(fileBindings));
    this.configFiles = Collections.unmodifiableMap(new LinkedHashMap<>(configFiles));
    this.configPrograms =
        configPrograms == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(configPrograms));
    this.programRegistry = new CblProgramRegistry(this, this.configPrograms, registeredPrograms);
    this.commandLineArgs = List.copyOf(commandLineArgs);
    this.envOverrides =
        envOverrides == null
            ? null
            : Collections.unmodifiableMap(new LinkedHashMap<>(envOverrides));
    this.console = console != null ? console : new CblConsole();
  }

  public CblProgramRegistry programRegistry() {
    return programRegistry;
  }

  public Map<String, String> configuredPrograms() {
    return configPrograms;
  }

  public static CblRuntimeContext resolveDefault() {
    return resolveDefault(null);
  }

  public static CblRuntimeContext resolveDefault(Class<?> ownerClass) {
    return fromMainArgs(new String[0], ownerClass);
  }

  public static CblRuntimeContext fromMainArgs(String[] args) {
    return fromMainArgs(args, null);
  }

  public static CblRuntimeContext fromMainArgs(String[] args, Class<?> ownerClass) {
    List<String> argList = args == null ? List.of() : List.of(args);
    return resolveFromEnvironment(
        argList, System.getProperties(), null, Path.of("."), null, ownerClass);
  }

  static CblRuntimeContext resolveFromEnvironment(
      List<String> args,
      java.util.Properties sysProps,
      Map<String, String> env,
      Path workingDir,
      CblConsole console) {
    return resolveFromEnvironment(args, sysProps, env, workingDir, console, null);
  }

  static CblRuntimeContext resolveFromEnvironment(
      List<String> args,
      java.util.Properties sysProps,
      Map<String, String> env,
      Path workingDir,
      CblConsole console,
      Class<?> ownerClass) {
    boolean noConfig = "true".equalsIgnoreCase(trimToNull(sysProps.getProperty("cblang.noConfig")));
    CblangConfig config = CblangConfig.defaults();
    boolean configLoaded = false;
    String embeddedDefaultProfile = null;
    Path rebaseDir = null;
    Path effectiveWorkDir = workingDir != null ? workingDir : Path.of(".");

    if (!noConfig) {
      String explicitConfig = sysProps.getProperty("cblang.config");
      if (explicitConfig != null && !explicitConfig.trim().isEmpty()) {
        Path rawPath = Path.of(explicitConfig);
        Path path = rawPath.isAbsolute() ? rawPath : effectiveWorkDir.resolve(rawPath);
        try {
          config = CblangConfig.load(path);
          configLoaded = true;
          Path cfgDir = resolveConfigDir(path.toAbsolutePath().getParent());
          if (cfgDir != null && !isSameDirectory(cfgDir, effectiveWorkDir)) {
            rebaseDir = cfgDir;
          }
        } catch (IOException e) {
          throw new UncheckedIOException("Failed to load cblang.toml from " + path, e);
        }
      } else {
        Path cwdConfig = effectiveWorkDir.resolve("cblang.toml");
        if (Files.isRegularFile(cwdConfig)) {
          try {
            config = CblangConfig.load(cwdConfig);
            configLoaded = true;
          } catch (IOException e) {
            throw new UncheckedIOException("Failed to load cblang.toml from " + cwdConfig, e);
          }
        } else {
          EmbeddedConfig embedded = loadClasspathConfig(ownerClass);
          if (embedded != null) {
            config = embedded.config();
            configLoaded = true;
            embeddedDefaultProfile = trimToNull(embedded.defaultProfile());
          }
        }
      }
    }

    String propProfile = trimToNull(sysProps.getProperty("cblang.profile"));
    String profile = propProfile;
    if (profile == null && !noConfig) {
      profile = trimToNull(lookupEnv(env, "CBLANG_PROFILE"));
    }
    if (profile == null && !noConfig) {
      profile = embeddedDefaultProfile;
    }
    if (profile != null) {
      if (!configLoaded) {
        throw new IllegalArgumentException(
            "Profile '" + profile + "' requested, but no cblang.toml was loaded");
      }
      config = config.withProfile(profile);
    }
    if (rebaseDir != null) {
      config = config.resolveRelativePaths(rebaseDir);
    }

    String backend = trimToNull(sysProps.getProperty("cblang.file.backend"));
    if (backend == null) {
      backend = trimToNull(lookupEnv(env, "CBLANG_FILE_BACKEND"));
    }
    if (backend == null) {
      backend = trimToNull(config.runtime().fileBackend());
    }
    if (backend == null) {
      backend = DEFAULT_FILE_BACKEND;
    }

    String encodingName = trimToNull(sysProps.getProperty("cblang.encoding"));
    if (encodingName == null) {
      encodingName = trimToNull(lookupEnv(env, "CBLANG_ENCODING"));
    }
    if (encodingName == null) {
      encodingName = trimToNull(config.runtime().encoding());
    }
    CblEncoding encoding = encodingName == null ? CblEncoding.ASCII : CblEncoding.of(encodingName);

    return new CblRuntimeContext(
        backend,
        encoding,
        Map.of(),
        config.runtime().files(),
        config.runtime().programs(),
        Map.of(),
        args,
        env,
        console);
  }

  private static Path resolveConfigDir(Path dir) {
    if (dir == null) {
      return null;
    }
    if (containsParentTraversal(dir)) {
      try {
        return dir.toRealPath();
      } catch (IOException ignored) {
        return dir;
      }
    }
    return dir.normalize();
  }

  private static boolean containsParentTraversal(Path path) {
    for (Path part : path) {
      if ("..".equals(part.toString())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isSameDirectory(Path a, Path b) {
    if (a == null || b == null) {
      return false;
    }
    try {
      return Files.isSameFile(a, b);
    } catch (IOException ignored) {
      return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }
  }

  private static String lookupEnv(Map<String, String> env, String name) {
    if (env == null) {
      return System.getenv(name);
    }
    String exact = env.get(name);
    if (exact != null || !IS_WINDOWS) {
      return exact;
    }
    for (Map.Entry<String, String> entry : env.entrySet()) {
      if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
        return entry.getValue();
      }
    }
    return null;
  }

  private static EmbeddedConfig loadClasspathConfig(Class<?> ownerClass) {
    if (ownerClass != null) {
      CodeSourceLookup csLookup = loadFromCodeSource(ownerClass);
      if (csLookup instanceof CodeSourceFound(EmbeddedConfig embedded)) {
        return embedded;
      }
      if (csLookup instanceof CodeSourceAuthoritativeEmpty) {
        return null;
      }
    }

    List<ClassLoader> loaders = new ArrayList<>(4);
    if (ownerClass != null) {
      addUniqueLoader(loaders, ownerClass.getClassLoader());
      addUniqueLoader(loaders, Thread.currentThread().getContextClassLoader());
    } else {
      addUniqueLoader(loaders, Thread.currentThread().getContextClassLoader());
    }
    addUniqueLoader(loaders, CblRuntimeContext.class.getClassLoader());
    ClassLoader systemLoader = ClassLoader.getSystemClassLoader();
    addUniqueLoader(loaders, systemLoader);

    for (ClassLoader cl : loaders) {
      URL url = cl.getResource(CLASSPATH_CONFIG_RESOURCE);
      if (url != null) {
        return loadFromResourceUrl(url);
      }
    }
    if (systemLoader == null) {
      URL sysUrl = ClassLoader.getSystemResource(CLASSPATH_CONFIG_RESOURCE);
      if (sysUrl != null) {
        return loadFromResourceUrl(sysUrl);
      }
    }
    return null;
  }

  private static void addUniqueLoader(List<ClassLoader> loaders, ClassLoader candidate) {
    if (candidate != null && !loaders.contains(candidate)) {
      loaders.add(candidate);
    }
  }

  private static CodeSourceLookup loadFromCodeSource(Class<?> ownerClass) {
    ProtectionDomain pd;
    try {
      pd = ownerClass.getProtectionDomain();
    } catch (SecurityException ignored) {
      return CodeSourceUnavailable.INSTANCE;
    }
    if (pd == null) {
      return CodeSourceUnavailable.INSTANCE;
    }
    CodeSource cs = pd.getCodeSource();
    if (cs == null) {
      return CodeSourceUnavailable.INSTANCE;
    }
    URL location = cs.getLocation();
    if (location == null || !"file".equalsIgnoreCase(location.getProtocol())) {
      return CodeSourceUnavailable.INSTANCE;
    }
    if (!isLocalFileUrl(location)) {
      return CodeSourceAuthoritativeEmpty.INSTANCE;
    }
    Path path = toFilePath(location);
    if (path == null) {
      return CodeSourceUnavailable.INSTANCE;
    }
    if (Files.isDirectory(path)) {
      EmbeddedConfig dirConfig = loadFromDirectory(path);
      return dirConfig != null ? new CodeSourceFound(dirConfig) : CodeSourceUnavailable.INSTANCE;
    }
    if (Files.isRegularFile(path)) {
      return loadFromJarCodeSource(path);
    }
    return CodeSourceUnavailable.INSTANCE;
  }

  private static boolean isLocalFileUrl(URL url) {
    String host = url.getHost();
    return (host == null || host.isEmpty() || "localhost".equalsIgnoreCase(host))
        && url.getPort() == -1
        && url.getUserInfo() == null;
  }

  private static CodeSourceLookup loadFromJarCodeSource(Path jarPath) {
    JarFile openedJar;
    try {
      openedJar = new JarFile(jarPath.toFile());
    } catch (IOException e) {
      return CodeSourceUnavailable.INSTANCE;
    }
    try (JarFile jar = openedJar) {
      EmbeddedConfig cfg = loadFromOpenedJar(jar);
      return cfg != null ? new CodeSourceFound(cfg) : CodeSourceAuthoritativeEmpty.INSTANCE;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
    }
  }

  private static EmbeddedConfig loadFromDirectory(Path rootDir) {
    Path tomlPath = rootDir.resolve(CLASSPATH_CONFIG_RESOURCE);
    if (!Files.isRegularFile(tomlPath)) {
      return null;
    }
    CblangConfig cfg;
    try {
      cfg = CblangConfig.load(tomlPath);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
    }
    String defaultProfile = null;
    Path profilePath = rootDir.resolve(CLASSPATH_DEFAULT_PROFILE_RESOURCE);
    if (Files.isRegularFile(profilePath)) {
      try {
        defaultProfile = trimToNull(Files.readString(profilePath, StandardCharsets.UTF_8));
      } catch (IOException e) {
        throw new UncheckedIOException(
            "Failed to load classpath " + CLASSPATH_DEFAULT_PROFILE_RESOURCE, e);
      }
    }
    if (defaultProfile == null) {
      Path manifestPath = rootDir.resolve(MANIFEST_RESOURCE);
      if (Files.isRegularFile(manifestPath)) {
        try (InputStream in = Files.newInputStream(manifestPath)) {
          Manifest manifest = new Manifest(in);
          defaultProfile =
              trimToNull(manifest.getMainAttributes().getValue(MANIFEST_DEFAULT_PROFILE_ATTRIBUTE));
        } catch (IOException e) {
          throw new UncheckedIOException("Failed to load classpath " + MANIFEST_RESOURCE, e);
        }
      }
    }
    return new EmbeddedConfig(cfg, defaultProfile);
  }

  private static EmbeddedConfig loadFromJar(Path jarPath, boolean ignoreOpenFailure) {
    JarFile openedJar;
    try {
      openedJar = new JarFile(jarPath.toFile());
    } catch (IOException e) {
      if (ignoreOpenFailure) {
        return null;
      }
      throw new UncheckedIOException("Failed to open JAR " + jarPath, e);
    }
    try (JarFile jar = openedJar) {
      return loadFromOpenedJar(jar);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
    }
  }

  private static EmbeddedConfig loadFromOpenedJar(JarFile jar) throws IOException {
    JarEntry tomlEntry = jar.getJarEntry(CLASSPATH_CONFIG_RESOURCE);
    if (tomlEntry == null || tomlEntry.isDirectory()) {
      return null;
    }
    CblangConfig cfg;
    try (InputStream in = jar.getInputStream(tomlEntry)) {
      cfg = CblangConfig.load(in);
    }
    String defaultProfile = null;
    JarEntry profileEntry = jar.getJarEntry(CLASSPATH_DEFAULT_PROFILE_RESOURCE);
    if (profileEntry != null && !profileEntry.isDirectory()) {
      try (InputStream in = jar.getInputStream(profileEntry)) {
        defaultProfile = trimToNull(new String(in.readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    if (defaultProfile == null) {
      Manifest manifest = jar.getManifest();
      if (manifest != null) {
        defaultProfile =
            trimToNull(manifest.getMainAttributes().getValue(MANIFEST_DEFAULT_PROFILE_ATTRIBUTE));
      }
    }
    return new EmbeddedConfig(cfg, defaultProfile);
  }

  private static EmbeddedConfig loadFromResourceUrl(URL tomlUrl) {
    String protocol = tomlUrl.getProtocol();
    if ("file".equalsIgnoreCase(protocol)) {
      Path tomlPath = toFilePath(tomlUrl);
      if (tomlPath != null) {
        Path cblangDir = tomlPath.getParent();
        Path metaInfDir = cblangDir != null ? cblangDir.getParent() : null;
        Path rootDir = metaInfDir != null ? metaInfDir.getParent() : null;
        if (rootDir != null
            && rootDir
                .resolve(CLASSPATH_CONFIG_RESOURCE)
                .normalize()
                .equals(tomlPath.normalize())) {
          return loadFromDirectory(rootDir);
        }
      }
    } else if ("jar".equalsIgnoreCase(protocol)) {
      try {
        URLConnection rawConn = tomlUrl.openConnection();
        if (rawConn instanceof JarURLConnection jarConn
            && "file".equalsIgnoreCase(jarConn.getJarFileURL().getProtocol())
            && CLASSPATH_CONFIG_RESOURCE.equals(jarConn.getEntryName())) {
          Path jarPath = toFilePath(jarConn.getJarFileURL());
          if (jarPath != null && Files.isRegularFile(jarPath)) {
            return loadFromJar(jarPath, false);
          }
        }
      } catch (IOException e) {
        throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
      }
    }

    // Fallback for non-file/custom URL protocols: read default-profile/MANIFEST from the same root.
    CblangConfig cfg;
    try {
      URLConnection conn = tomlUrl.openConnection();
      conn.setUseCaches(false);
      try (InputStream in = conn.getInputStream()) {
        cfg = CblangConfig.load(in);
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
    }

    String defaultProfile = null;
    String path = tomlUrl.getPath();
    String suffix = "/" + CLASSPATH_CONFIG_RESOURCE;
    if ((path != null && path.endsWith(suffix)) || tomlUrl.toExternalForm().endsWith(suffix)) {
      defaultProfile = readOptionalProfileUrl(tomlUrl);
      if (defaultProfile == null) {
        defaultProfile = readOptionalManifestProfileUrl(tomlUrl);
      }
    }
    return new EmbeddedConfig(cfg, defaultProfile);
  }

  static String readOptionalProfileUrl(URL tomlUrl) {
    try {
      URL profileUrl = resolveSiblingUrl(tomlUrl, "default-profile");
      if (!isOptionalSiblingReadable(profileUrl)) {
        return null;
      }
      URLConnection conn = profileUrl.openConnection();
      conn.setUseCaches(false);
      try (InputStream in = conn.getInputStream()) {
        return trimToNull(new String(in.readAllBytes(), StandardCharsets.UTF_8));
      }
    } catch (FileNotFoundException
        | NoSuchFileException
        | MalformedURLException
        | IllegalArgumentException ignored) {
      return null;
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Failed to load classpath " + CLASSPATH_DEFAULT_PROFILE_RESOURCE, e);
    }
  }

  static String readOptionalManifestProfileUrl(URL tomlUrl) {
    try {
      URL manifestUrl = resolveSiblingUrl(tomlUrl, "../MANIFEST.MF");
      if (!isOptionalSiblingReadable(manifestUrl)) {
        return null;
      }
      URLConnection conn = manifestUrl.openConnection();
      conn.setUseCaches(false);
      try (InputStream in = conn.getInputStream()) {
        Manifest manifest = new Manifest(in);
        return trimToNull(
            manifest.getMainAttributes().getValue(MANIFEST_DEFAULT_PROFILE_ATTRIBUTE));
      }
    } catch (FileNotFoundException
        | NoSuchFileException
        | MalformedURLException
        | IllegalArgumentException ignored) {
      return null;
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + MANIFEST_RESOURCE, e);
    }
  }

  @SuppressWarnings("deprecation")
  private static URL resolveSiblingUrl(URL baseUrl, String relativeSpec)
      throws MalformedURLException {
    return new URL(baseUrl, relativeSpec);
  }

  private static boolean isOptionalSiblingReadable(URL siblingUrl) {
    if (!"jrt".equalsIgnoreCase(siblingUrl.getProtocol())) {
      return true;
    }
    try {
      return Files.isRegularFile(Path.of(siblingUrl.toURI()));
    } catch (URISyntaxException | IllegalArgumentException | FileSystemNotFoundException ignored) {
      return false;
    }
  }

  private static Path toFilePath(URL url) {
    boolean isFile = "file".equalsIgnoreCase(url.getProtocol());
    String host = isFile ? url.getHost() : null;
    boolean localHost =
        (host == null || host.isEmpty() || "localhost".equalsIgnoreCase(host))
            && url.getPort() == -1
            && url.getUserInfo() == null;
    try {
      URI uri = url.toURI();
      if (isFile
          && localHost
          && uri.getRawAuthority() != null
          && uri.getRawQuery() == null
          && uri.getRawFragment() == null) {
        uri = new URI("file", null, uri.getPath(), null);
      }
      return Path.of(uri);
    } catch (URISyntaxException e) {
      // Fallback for legacy unencoded file: URLs (e.g. File.toURL() with raw spaces) without
      // double-decoding valid percent-encoded URLs handled by url.toURI() above.
      if (isFile && url.getQuery() == null && url.getRef() == null) {
        try {
          String authority = localHost ? null : url.getAuthority();
          return Path.of(new URI("file", authority, url.getPath(), null));
        } catch (URISyntaxException
            | IllegalArgumentException
            | FileSystemNotFoundException ignored) {
          return null;
        }
      }
      return null;
    } catch (IllegalArgumentException | FileSystemNotFoundException ignored) {
      return null;
    }
  }

  public static Builder builder() {
    return new Builder();
  }

  public String fileBackend() {
    return fileBackend;
  }

  public CblEncoding encoding() {
    return encoding;
  }

  public Map<String, String> fileBindings() {
    return fileBindings;
  }

  public Map<String, String> configFiles() {
    return configFiles;
  }

  public List<String> commandLineArgs() {
    return commandLineArgs;
  }

  public String commandLine() {
    return String.join(" ", commandLineArgs);
  }

  public CblConsole console() {
    return console;
  }

  public int returnCode() {
    return returnCode;
  }

  public void setReturnCode(int returnCode) {
    this.returnCode = returnCode;
  }

  public String getEnv(String name) {
    if (name == null) {
      return null;
    }
    return lookupEnv(envOverrides, name);
  }

  public String getEnvironmentValue() {
    return getEnvironmentValue(console.environmentName());
  }

  public String getEnvironmentValue(String name) {
    if (name == null) {
      return "";
    }
    String key = name.trim();
    if (key.isEmpty()) {
      return "";
    }
    String val = getEnv(key);
    return val == null ? "" : val;
  }

  /**
   * Resolves a COBOL {@code ASSIGN TO} target following the 4-tier DD-name resolution order:
   *
   * <ol>
   *   <li>Explicit programmatic binding in {@link CblRuntimeContext}
   *   <li>Environment variables {@code DD_<NAME>}, then {@code <NAME>} (including {@code
   *       '-'}-to-{@code '_'} fallbacks when {@code ddName} is true)
   *   <li>Active {@code cblang.toml} {@code [runtime.files]} mapping
   *   <li>Raw literal/dynamic target value
   * </ol>
   */
  public String resolveFileTarget(String target, boolean ddName) {
    if (target == null) {
      return null;
    }
    String key = target.trim();
    if (key.isEmpty()) {
      return "";
    }
    if (!ddName) {
      return key;
    }

    String programmatic = trimToNull(lookupBinding(fileBindings, key));
    if (programmatic != null) {
      return programmatic;
    }

    String envResolved = resolveDdFromEnv(key);
    if (envResolved != null) {
      return envResolved;
    }

    String configured = lookupBinding(configFiles, key);
    if (configured != null && !configured.isBlank()) {
      return CblangConfig.isExternalFileTarget(configured) ? configured.trim() : configured;
    }

    return key;
  }

  private String resolveDdFromEnv(String key) {
    String upper = key.toUpperCase(Locale.ROOT);
    String val = getEnvNonEmpty("DD_" + key);
    if (val != null) {
      return val;
    }
    if (!upper.equals(key)) {
      val = getEnvNonEmpty("DD_" + upper);
      if (val != null) {
        return val;
      }
    }
    if (key.indexOf('-') >= 0) {
      val = getEnvNonEmpty("DD_" + key.replace('-', '_'));
      if (val != null) {
        return val;
      }
      if (!upper.equals(key)) {
        val = getEnvNonEmpty("DD_" + upper.replace('-', '_'));
        if (val != null) {
          return val;
        }
      }
    }
    val = getEnvNonEmpty(key);
    if (val != null) {
      return val;
    }
    if (!upper.equals(key)) {
      val = getEnvNonEmpty(upper);
      if (val != null) {
        return val;
      }
    }
    if (key.indexOf('-') >= 0) {
      val = getEnvNonEmpty(key.replace('-', '_'));
      if (val != null) {
        return val;
      }
      if (!upper.equals(key)) {
        val = getEnvNonEmpty(upper.replace('-', '_'));
        if (val != null) {
          return val;
        }
      }
    }
    return null;
  }

  private String getEnvNonEmpty(String name) {
    return trimToNull(getEnv(name));
  }

  private static String lookupBinding(Map<String, String> map, String key) {
    if (map.isEmpty()) {
      return null;
    }
    String exact = map.get(key);
    if (exact != null) {
      return exact;
    }
    String upper = key.toUpperCase(Locale.ROOT);
    String byUpper = map.get(upper);
    if (byUpper != null) {
      return byUpper;
    }
    for (Map.Entry<String, String> entry : map.entrySet()) {
      if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
        return entry.getValue();
      }
    }
    return null;
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  public static final class Builder {
    private String fileBackend;
    private String configFileBackend;
    private CblEncoding encoding;
    private CblEncoding configEncoding;
    private final Map<String, String> fileBindings = new LinkedHashMap<>();
    private final Map<String, String> configFiles = new LinkedHashMap<>();
    private final Map<String, String> configPrograms = new LinkedHashMap<>();
    private final Map<String, Function<CblRuntimeContext, CblSubprogram>> registeredPrograms =
        new LinkedHashMap<>();
    private List<String> commandLineArgs = List.of();
    private Map<String, String> envOverrides;
    private CblConsole console;

    private Builder() {}

    public Builder fileBackend(String fileBackend) {
      this.fileBackend = fileBackend;
      return this;
    }

    public Builder encoding(CblEncoding encoding) {
      this.encoding = Objects.requireNonNull(encoding, "encoding");
      return this;
    }

    public Builder bindFile(String name, String target) {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(target, "target");
      putCaseInsensitive(this.fileBindings, name, target);
      return this;
    }

    public Builder fileBindings(Map<String, String> bindings) {
      if (bindings != null) {
        for (Map.Entry<String, String> entry : bindings.entrySet()) {
          bindFile(entry.getKey(), entry.getValue());
        }
      }
      return this;
    }

    /**
     * Registers a singleton subprogram instance for {@code programId}. The same instance is reused
     * across {@code CALL} invocations, including {@code IS INITIAL} and post-{@code CANCEL} calls;
     * use a {@link Supplier} or {@link Function} factory overload when fresh instances are needed.
     */
    public Builder registerProgram(String programId, CblSubprogram instance) {
      Objects.requireNonNull(programId, "programId");
      Objects.requireNonNull(instance, "instance");
      return registerProgram(programId, ctx -> instance);
    }

    public Builder registerProgram(String programId, Supplier<CblSubprogram> factory) {
      Objects.requireNonNull(programId, "programId");
      Objects.requireNonNull(factory, "factory");
      return registerProgram(programId, ctx -> factory.get());
    }

    public Builder registerProgram(
        String programId, Function<CblRuntimeContext, CblSubprogram> factory) {
      Objects.requireNonNull(programId, "programId");
      Objects.requireNonNull(factory, "factory");
      String key = CblProgramRegistry.canonicalize(programId);
      this.registeredPrograms.put(key, factory);
      return this;
    }

    public Builder config(CblangConfig config) {
      if (config != null) {
        String backend = trimToNull(config.runtime().fileBackend());
        if (backend != null) {
          this.configFileBackend = backend;
        }
        String enc = trimToNull(config.runtime().encoding());
        if (enc != null) {
          this.configEncoding = CblEncoding.of(enc);
        }
        for (Map.Entry<String, String> entry : config.runtime().files().entrySet()) {
          putCaseInsensitive(this.configFiles, entry.getKey(), entry.getValue());
        }
        for (Map.Entry<String, String> entry : config.runtime().programs().entrySet()) {
          putCaseInsensitive(this.configPrograms, entry.getKey(), entry.getValue());
        }
      }
      return this;
    }

    private static void putCaseInsensitive(Map<String, String> map, String key, String value) {
      String norm = key == null ? null : key.trim();
      map.keySet()
          .removeIf(existing ->
              norm == null
                  ? existing == null
                  : (existing != null && existing.trim().equalsIgnoreCase(norm)));
      map.put(norm, value);
    }

    public Builder commandLineArgs(List<String> args) {
      this.commandLineArgs = args == null ? List.of() : List.copyOf(args);
      return this;
    }

    public Builder env(Map<String, String> envOverrides) {
      this.envOverrides = envOverrides;
      return this;
    }

    public Builder console(CblConsole console) {
      this.console = console;
      return this;
    }

    public CblRuntimeContext build() {
      String effectiveBackend = fileBackend != null ? fileBackend : configFileBackend;
      CblEncoding effectiveEncoding = encoding != null ? encoding : configEncoding;
      return new CblRuntimeContext(
          effectiveBackend,
          effectiveEncoding,
          fileBindings,
          configFiles,
          configPrograms,
          registeredPrograms,
          commandLineArgs,
          envOverrides,
          console);
    }
  }
}
