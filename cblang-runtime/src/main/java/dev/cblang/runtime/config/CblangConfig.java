package dev.cblang.runtime.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable typed model for {@code cblang.toml} with named profile overlay resolution. */
public record CblangConfig(
    ProjectConfig project,
    CompilerConfig compiler,
    CopybooksConfig copybooks,
    LibrariesConfig libraries,
    RuntimeConfig runtime,
    Map<String, ProfileConfig> profiles) {

  public CblangConfig {
    project = project != null ? project : ProjectConfig.EMPTY;
    compiler = compiler != null ? compiler : CompilerConfig.EMPTY;
    copybooks = copybooks != null ? copybooks : CopybooksConfig.EMPTY;
    libraries = libraries != null ? libraries : LibrariesConfig.EMPTY;
    runtime = runtime != null ? runtime : RuntimeConfig.EMPTY;
    profiles =
        profiles != null ? Collections.unmodifiableMap(new LinkedHashMap<>(profiles)) : Map.of();
  }

  public record ProjectConfig(String name, String entrypoint, List<String> sources) {
    public static final ProjectConfig EMPTY = new ProjectConfig(null, null, List.of());

    public ProjectConfig {
      sources = sources != null ? List.copyOf(sources) : List.of();
    }
  }

  public record CompilerConfig(String format, String packageName, String outputDir) {
    public static final CompilerConfig EMPTY = new CompilerConfig(null, null, null);
  }

  public record CopybooksConfig(List<String> paths, Map<String, String> libraries) {
    public static final CopybooksConfig EMPTY = new CopybooksConfig(List.of(), Map.of());

    public CopybooksConfig {
      paths = paths != null ? List.copyOf(paths) : List.of();
      libraries =
          libraries != null
              ? Collections.unmodifiableMap(new LinkedHashMap<>(libraries))
              : Map.of();
    }
  }

  public record LibrariesConfig(List<String> classpath, List<String> libDirs) {
    public static final LibrariesConfig EMPTY = new LibrariesConfig(List.of(), List.of());

    public LibrariesConfig {
      classpath = classpath != null ? List.copyOf(classpath) : List.of();
      libDirs = libDirs != null ? List.copyOf(libDirs) : List.of();
    }
  }

  public record RuntimeConfig(String fileBackend, Map<String, String> files) {
    public static final RuntimeConfig EMPTY = new RuntimeConfig(null, Map.of());

    public RuntimeConfig {
      files = files != null ? Collections.unmodifiableMap(new LinkedHashMap<>(files)) : Map.of();
    }
  }

  /** Partial overlay declared under {@code [profile.<name>.*]}. Null fields inherit from base. */
  public record ProfileConfig(
      CompilerConfig compiler,
      List<String> copybookPaths,
      Map<String, String> copybookLibraries,
      List<String> librariesClasspath,
      List<String> librariesLibDirs,
      RuntimeConfig runtime) {
    public ProfileConfig {
      copybookPaths = copybookPaths != null ? List.copyOf(copybookPaths) : null;
      copybookLibraries =
          copybookLibraries != null
              ? Collections.unmodifiableMap(new LinkedHashMap<>(copybookLibraries))
              : Map.of();
      librariesClasspath = librariesClasspath != null ? List.copyOf(librariesClasspath) : null;
      librariesLibDirs = librariesLibDirs != null ? List.copyOf(librariesLibDirs) : null;
    }
  }

  public static CblangConfig defaults() {
    return new CblangConfig(
        ProjectConfig.EMPTY,
        CompilerConfig.EMPTY,
        CopybooksConfig.EMPTY,
        LibrariesConfig.EMPTY,
        RuntimeConfig.EMPTY,
        Map.of());
  }

  public static CblangConfig load(Path path) throws IOException {
    String content = Files.readString(path, StandardCharsets.UTF_8);
    return parse(content);
  }

  public static CblangConfig load(InputStream in) throws IOException {
    String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    return parse(content);
  }

  public static CblangConfig parse(String tomlContent) {
    Map<String, Object> root = TomlParser.parse(tomlContent);
    ProjectConfig project = parseProject(getTable(root, "project"));
    CompilerConfig compiler = parseCompiler(getTable(root, "compiler"));
    CopybooksConfig copybooks = parseCopybooks(getTable(root, "copybooks"));
    LibrariesConfig libraries = parseLibraries(getTable(root, "libraries"));
    RuntimeConfig runtime = parseRuntime(getTable(root, "runtime"));
    Map<String, ProfileConfig> profiles = parseProfiles(getTable(root, "profile"));
    return new CblangConfig(project, compiler, copybooks, libraries, runtime, profiles);
  }

  /**
   * Returns a new {@link CblangConfig} with the named profile overlaid onto the base sections.
   * Throws {@link IllegalArgumentException} if the profile is not declared in this config.
   */
  public CblangConfig withProfile(String profileName) {
    if (profileName == null || profileName.isBlank()) {
      return this;
    }
    ProfileConfig prof = profiles.get(profileName);
    if (prof == null) {
      throw new IllegalArgumentException("Unknown profile in cblang.toml: '" + profileName + "'");
    }
    CompilerConfig mergedCompiler =
        prof.compiler() == null
            ? compiler
            : new CompilerConfig(
                firstNonNull(prof.compiler().format(), compiler.format()),
                firstNonNull(prof.compiler().packageName(), compiler.packageName()),
                firstNonNull(prof.compiler().outputDir(), compiler.outputDir()));

    List<String> mergedCopybookPaths =
        prof.copybookPaths() != null ? prof.copybookPaths() : copybooks.paths();
    Map<String, String> mergedCopybookLibs = new LinkedHashMap<>(copybooks.libraries());
    mergedCopybookLibs.putAll(prof.copybookLibraries());
    CopybooksConfig mergedCopybooks = new CopybooksConfig(mergedCopybookPaths, mergedCopybookLibs);

    List<String> mergedClasspath =
        prof.librariesClasspath() != null ? prof.librariesClasspath() : libraries.classpath();
    List<String> mergedLibDirs =
        prof.librariesLibDirs() != null ? prof.librariesLibDirs() : libraries.libDirs();
    LibrariesConfig mergedLibraries = new LibrariesConfig(mergedClasspath, mergedLibDirs);

    RuntimeConfig mergedRuntime;
    if (prof.runtime() == null) {
      mergedRuntime = runtime;
    } else {
      Map<String, String> mergedFiles = new LinkedHashMap<>(runtime.files());
      mergedFiles.putAll(prof.runtime().files());
      mergedRuntime =
          new RuntimeConfig(
              firstNonNull(prof.runtime().fileBackend(), runtime.fileBackend()), mergedFiles);
    }

    return new CblangConfig(
        project, mergedCompiler, mergedCopybooks, mergedLibraries, mergedRuntime, profiles);
  }

  private static String firstNonNull(String a, String b) {
    return a != null ? a : b;
  }

  private static ProjectConfig parseProject(Map<String, Object> table) {
    if (table == null) {
      return ProjectConfig.EMPTY;
    }
    String name = getString(table, "name", "project");
    String entrypoint = getString(table, "entrypoint", "project");
    List<String> sources = getStringList(table, "sources", "project");
    return new ProjectConfig(name, entrypoint, sources == null ? List.of() : sources);
  }

  private static CompilerConfig parseCompiler(Map<String, Object> table) {
    if (table == null) {
      return CompilerConfig.EMPTY;
    }
    String format = getString(table, "format", "compiler");
    String pkg = getString(table, "package", "compiler");
    String outputDir = getString(table, "output-dir", "compiler");
    return new CompilerConfig(format, pkg, outputDir);
  }

  private static CopybooksConfig parseCopybooks(Map<String, Object> table) {
    if (table == null) {
      return CopybooksConfig.EMPTY;
    }
    List<String> paths = getStringList(table, "paths", "copybooks");
    Map<String, String> libs = getStringMap(getTable(table, "libraries"), "copybooks.libraries");
    return new CopybooksConfig(paths == null ? List.of() : paths, libs);
  }

  private static LibrariesConfig parseLibraries(Map<String, Object> table) {
    if (table == null) {
      return LibrariesConfig.EMPTY;
    }
    List<String> cp = getStringList(table, "classpath", "libraries");
    List<String> libDirs = getStringList(table, "lib-dirs", "libraries");
    return new LibrariesConfig(cp == null ? List.of() : cp, libDirs == null ? List.of() : libDirs);
  }

  private static RuntimeConfig parseRuntime(Map<String, Object> table) {
    if (table == null) {
      return RuntimeConfig.EMPTY;
    }
    String backend = getString(table, "file-backend", "runtime");
    Map<String, String> files = getStringMap(getTable(table, "files"), "runtime.files");
    return new RuntimeConfig(backend, files);
  }

  private static Map<String, ProfileConfig> parseProfiles(Map<String, Object> profileRoot) {
    if (profileRoot == null) {
      return Map.of();
    }
    Map<String, ProfileConfig> result = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : profileRoot.entrySet()) {
      String profileName = entry.getKey();
      Map<String, Object> pt = asTable(entry.getValue(), "profile." + profileName);
      CompilerConfig comp =
          pt.containsKey("compiler") ? parseCompiler(getTable(pt, "compiler")) : null;
      Map<String, Object> cbTable = getTable(pt, "copybooks");
      List<String> cbPaths =
          cbTable != null
              ? getStringList(cbTable, "paths", "profile." + profileName + ".copybooks")
              : null;
      Map<String, String> cbLibs =
          cbTable != null
              ? getStringMap(
                  getTable(cbTable, "libraries"), "profile." + profileName + ".copybooks.libraries")
              : Map.of();
      Map<String, Object> libTable = getTable(pt, "libraries");
      List<String> libCp =
          libTable != null
              ? getStringList(libTable, "classpath", "profile." + profileName + ".libraries")
              : null;
      List<String> libDirs =
          libTable != null
              ? getStringList(libTable, "lib-dirs", "profile." + profileName + ".libraries")
              : null;
      RuntimeConfig rt = pt.containsKey("runtime") ? parseRuntime(getTable(pt, "runtime")) : null;
      result.put(profileName, new ProfileConfig(comp, cbPaths, cbLibs, libCp, libDirs, rt));
    }
    return result;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> getTable(Map<String, Object> parent, String key) {
    Object val = parent.get(key);
    if (val == null) {
      return null;
    }
    return asTable(val, key);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asTable(Object val, String name) {
    if (val instanceof Map<?, ?> m) {
      return (Map<String, Object>) m;
    }
    throw new TomlParseException(1, "Expected table for '" + name + "'");
  }

  private static String getString(Map<String, Object> table, String key, String section) {
    Object val = table.get(key);
    if (val == null) {
      return null;
    }
    if (val instanceof String s) {
      return s;
    }
    throw new TomlParseException(1, "Expected string for '" + section + "." + key + "'");
  }

  private static List<String> getStringList(Map<String, Object> table, String key, String section) {
    Object val = table.get(key);
    if (val == null) {
      return null;
    }
    if (!(val instanceof List<?> raw)) {
      throw new TomlParseException(1, "Expected string array for '" + section + "." + key + "'");
    }
    List<String> out = new ArrayList<>(raw.size());
    for (Object item : raw) {
      if (!(item instanceof String s)) {
        throw new TomlParseException(1, "Expected string element in '" + section + "." + key + "'");
      }
      out.add(s);
    }
    return out;
  }

  private static Map<String, String> getStringMap(Map<String, Object> table, String section) {
    if (table == null) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : table.entrySet()) {
      if (!(entry.getValue() instanceof String s)) {
        throw new TomlParseException(
            1, "Expected string value for '" + section + "." + entry.getKey() + "'");
      }
      out.put(entry.getKey(), s);
    }
    return out;
  }
}
