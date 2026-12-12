package dev.cblang.runtime.config;

import dev.cblang.runtime.io.CblConsole;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runtime execution context for generated CBLang programs.
 *
 * <p>Implements the 4-tier runtime resolution order:
 *
 * <ol>
 *   <li>Programmatic {@link Builder} overrides
 *   <li>JVM system properties ({@code -Dcblang.file.backend}, {@code -Dcblang.profile}, {@code
 *       -Dcblang.config}, {@code -Dcblang.noConfig}) and environment variables ({@code
 *       CBLANG_FILE_BACKEND}, {@code CBLANG_PROFILE}, {@code DD_<NAME>}, {@code <NAME>})
 *   <li>Active {@code [runtime]} / {@code [profile.<name>.runtime]} from {@code cblang.toml}
 *   <li>Built-in default ({@code file-backend = "local"})
 * </ol>
 */
public final class CblRuntimeContext {
  public static final String DEFAULT_FILE_BACKEND = "local";
  public static final String CLASSPATH_CONFIG_RESOURCE = "META-INF/cblang/cblang.toml";

  private final String fileBackend;
  private final Map<String, String> fileBindings;
  private final Map<String, String> configFiles;
  private final List<String> commandLineArgs;
  private final Map<String, String> envOverrides;
  private final CblConsole console;
  private volatile int returnCode;

  private CblRuntimeContext(
      String fileBackend,
      Map<String, String> fileBindings,
      Map<String, String> configFiles,
      List<String> commandLineArgs,
      Map<String, String> envOverrides,
      CblConsole console) {
    this.fileBackend =
        (fileBackend == null || fileBackend.isBlank()) ? DEFAULT_FILE_BACKEND : fileBackend;
    this.fileBindings = Collections.unmodifiableMap(new LinkedHashMap<>(fileBindings));
    this.configFiles = Collections.unmodifiableMap(new LinkedHashMap<>(configFiles));
    this.commandLineArgs = List.copyOf(commandLineArgs);
    this.envOverrides =
        envOverrides == null
            ? null
            : Collections.unmodifiableMap(new LinkedHashMap<>(envOverrides));
    this.console = console != null ? console : new CblConsole();
  }

  public static CblRuntimeContext resolveDefault() {
    return fromMainArgs(new String[0]);
  }

  public static CblRuntimeContext fromMainArgs(String[] args) {
    List<String> argList = args == null ? List.of() : List.of(args);
    return resolveFromEnvironment(
        argList, System.getProperties(), System.getenv(), Path.of("."), null);
  }

  static CblRuntimeContext resolveFromEnvironment(
      List<String> args,
      java.util.Properties sysProps,
      Map<String, String> env,
      Path workingDir,
      CblConsole console) {
    boolean noConfig = "true".equalsIgnoreCase(trimToNull(sysProps.getProperty("cblang.noConfig")));
    CblangConfig config = CblangConfig.defaults();
    boolean configLoaded = false;
    Path rebaseDir = null;
    Path effectiveWorkDir = workingDir != null ? workingDir : Path.of(".");
    Path normWorkDir = effectiveWorkDir.toAbsolutePath().normalize();

    if (!noConfig) {
      String explicitConfig = trimToNull(sysProps.getProperty("cblang.config"));
      if (explicitConfig != null) {
        Path rawPath = Path.of(explicitConfig);
        Path path = rawPath.isAbsolute() ? rawPath : effectiveWorkDir.resolve(rawPath);
        try {
          config = CblangConfig.load(path);
          configLoaded = true;
          Path cfgDir = path.toAbsolutePath().normalize().getParent();
          if (cfgDir != null && !cfgDir.equals(normWorkDir)) {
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
          CblangConfig cpConfig = loadClasspathConfig();
          if (cpConfig != null) {
            config = cpConfig;
            configLoaded = true;
          }
        }
      }
    }

    String propProfile = trimToNull(sysProps.getProperty("cblang.profile"));
    String profile = propProfile;
    if (profile == null && !noConfig && env != null) {
      profile = trimToNull(env.get("CBLANG_PROFILE"));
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
    if (backend == null && env != null) {
      backend = trimToNull(env.get("CBLANG_FILE_BACKEND"));
    }
    if (backend == null) {
      backend = trimToNull(config.runtime().fileBackend());
    }
    if (backend == null) {
      backend = DEFAULT_FILE_BACKEND;
    }

    return new CblRuntimeContext(backend, Map.of(), config.runtime().files(), args, env, console);
  }

  private static CblangConfig loadClasspathConfig() {
    ClassLoader tccl = Thread.currentThread().getContextClassLoader();
    ClassLoader own = CblRuntimeContext.class.getClassLoader();
    ClassLoader[] loaders =
        (tccl != null && tccl != own) ? new ClassLoader[] {tccl, own} : new ClassLoader[] {own};
    for (ClassLoader cl : loaders) {
      if (cl == null) {
        continue;
      }
      try (InputStream in = cl.getResourceAsStream(CLASSPATH_CONFIG_RESOURCE)) {
        if (in != null) {
          return CblangConfig.load(in);
        }
      } catch (IOException e) {
        throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
      }
    }
    try (InputStream sysIn = ClassLoader.getSystemResourceAsStream(CLASSPATH_CONFIG_RESOURCE)) {
      if (sysIn != null) {
        return CblangConfig.load(sysIn);
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to load classpath " + CLASSPATH_CONFIG_RESOURCE, e);
    }
    return null;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String fileBackend() {
    return fileBackend;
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
    if (envOverrides != null) {
      return envOverrides.get(name);
    }
    return System.getenv(name);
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

    String programmatic = lookupBinding(fileBindings, key);
    if (programmatic != null && !programmatic.isEmpty()) {
      return programmatic;
    }

    String envResolved = resolveDdFromEnv(key);
    if (envResolved != null) {
      return envResolved;
    }

    String configured = lookupBinding(configFiles, key);
    if (configured != null && !configured.isEmpty()) {
      return configured;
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
    String val = getEnv(name);
    return (val != null && !val.isEmpty()) ? val : null;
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
      if (entry.getKey().equalsIgnoreCase(key)) {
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
    private final Map<String, String> fileBindings = new LinkedHashMap<>();
    private final Map<String, String> configFiles = new LinkedHashMap<>();
    private List<String> commandLineArgs = List.of();
    private Map<String, String> envOverrides;
    private CblConsole console;

    private Builder() {}

    public Builder fileBackend(String fileBackend) {
      this.fileBackend = fileBackend;
      return this;
    }

    public Builder bindFile(String name, String target) {
      this.fileBindings.put(name, target);
      return this;
    }

    public Builder fileBindings(Map<String, String> bindings) {
      if (bindings != null) {
        this.fileBindings.putAll(bindings);
      }
      return this;
    }

    public Builder config(CblangConfig config) {
      if (config != null) {
        if (this.fileBackend == null && config.runtime().fileBackend() != null) {
          this.fileBackend = config.runtime().fileBackend();
        }
        this.configFiles.putAll(config.runtime().files());
      }
      return this;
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
      return new CblRuntimeContext(
          fileBackend, fileBindings, configFiles, commandLineArgs, envOverrides, console);
    }
  }
}
