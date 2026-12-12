package dev.cblang.runtime.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable typed model for {@code cblang.toml} with named profile overlay resolution. */
public record CblangConfig(
    ProjectConfig project,
    CompilerConfig compiler,
    CopybooksConfig copybooks,
    LibrariesConfig libraries,
    RuntimeConfig runtime,
    Map<String, ProfileConfig> profiles) {

  private static final Set<String> ROOT_KEYS =
      Set.of("project", "compiler", "copybooks", "libraries", "runtime", "profile");
  private static final Set<String> PROJECT_KEYS = Set.of("name", "entrypoint", "sources");
  private static final Set<String> COMPILER_KEYS = Set.of("format", "package", "output-dir");
  private static final Set<String> COPYBOOKS_KEYS = Set.of("paths", "libraries");
  private static final Set<String> LIBRARIES_KEYS = Set.of("classpath", "lib-dirs");
  private static final Set<String> RUNTIME_KEYS = Set.of("file-backend", "files");
  private static final Set<String> PROFILE_SUBSECTIONS =
      Set.of("project", "compiler", "copybooks", "libraries", "runtime");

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
      String projectName,
      String projectEntrypoint,
      List<String> projectSources,
      CompilerConfig compiler,
      List<String> copybookPaths,
      Map<String, String> copybookLibraries,
      List<String> librariesClasspath,
      List<String> librariesLibDirs,
      RuntimeConfig runtime) {
    public ProfileConfig(
        CompilerConfig compiler,
        List<String> copybookPaths,
        Map<String, String> copybookLibraries,
        List<String> librariesClasspath,
        List<String> librariesLibDirs,
        RuntimeConfig runtime) {
      this(
          null,
          null,
          null,
          compiler,
          copybookPaths,
          copybookLibraries,
          librariesClasspath,
          librariesLibDirs,
          runtime);
    }

    public ProfileConfig {
      projectSources = projectSources != null ? List.copyOf(projectSources) : null;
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
    TomlParser.ParsedToml parsed = TomlParser.parseWithLines(tomlContent);
    Map<String, Object> root = parsed.root();
    Map<List<String>, Integer> lines = parsed.lines();
    validateAllowedKeys(root, ROOT_KEYS, List.of(), lines, "section/key");
    ProjectConfig project =
        parseProject(getTable(root, "project", List.of("project"), lines), lines);
    CompilerConfig compiler =
        parseCompiler(
            getTable(root, "compiler", List.of("compiler"), lines), List.of("compiler"), lines);
    CopybooksConfig copybooks =
        parseCopybooks(getTable(root, "copybooks", List.of("copybooks"), lines), lines);
    LibrariesConfig libraries =
        parseLibraries(getTable(root, "libraries", List.of("libraries"), lines), lines);
    RuntimeConfig runtime =
        parseRuntime(
            getTable(root, "runtime", List.of("runtime"), lines), List.of("runtime"), lines);
    Map<String, ProfileConfig> profiles =
        parseProfiles(getTable(root, "profile", List.of("profile"), lines), lines);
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
    ProjectConfig mergedProject =
        new ProjectConfig(
            firstNonNull(prof.projectName(), project.name()),
            firstNonNull(prof.projectEntrypoint(), project.entrypoint()),
            prof.projectSources() != null ? prof.projectSources() : project.sources());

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
        mergedProject, mergedCompiler, mergedCopybooks, mergedLibraries, mergedRuntime, profiles);
  }

  /**
   * Returns a copy of this configuration with all relative filesystem paths resolved against {@code
   * baseDir}, leaving z/OS DD/dataset strings and URI targets untouched.
   */
  public CblangConfig resolveRelativePaths(Path baseDir) {
    if (baseDir == null) {
      return this;
    }
    ProjectConfig resolvedProject =
        new ProjectConfig(
            project.name(),
            resolveFsPath(baseDir, project.entrypoint()),
            resolveFsPaths(baseDir, project.sources()));
    CompilerConfig resolvedCompiler =
        new CompilerConfig(
            compiler.format(),
            compiler.packageName(),
            resolveFsPath(baseDir, compiler.outputDir()));
    CopybooksConfig resolvedCopybooks =
        new CopybooksConfig(
            resolveFsPaths(baseDir, copybooks.paths()),
            resolveFsMapValues(baseDir, copybooks.libraries()));
    LibrariesConfig resolvedLibraries =
        new LibrariesConfig(
            resolveFsPaths(baseDir, libraries.classpath()),
            resolveFsPaths(baseDir, libraries.libDirs()));
    RuntimeConfig resolvedRuntime =
        new RuntimeConfig(runtime.fileBackend(), resolveFileMapValues(baseDir, runtime.files()));

    Map<String, ProfileConfig> resolvedProfiles = new LinkedHashMap<>(profiles.size());
    for (Map.Entry<String, ProfileConfig> entry : profiles.entrySet()) {
      ProfileConfig p = entry.getValue();
      CompilerConfig pc =
          p.compiler() == null
              ? null
              : new CompilerConfig(
                  p.compiler().format(),
                  p.compiler().packageName(),
                  resolveFsPath(baseDir, p.compiler().outputDir()));
      RuntimeConfig pr =
          p.runtime() == null
              ? null
              : new RuntimeConfig(
                  p.runtime().fileBackend(), resolveFileMapValues(baseDir, p.runtime().files()));
      resolvedProfiles.put(
          entry.getKey(),
          new ProfileConfig(
              p.projectName(),
              resolveFsPath(baseDir, p.projectEntrypoint()),
              resolveFsPaths(baseDir, p.projectSources()),
              pc,
              resolveFsPaths(baseDir, p.copybookPaths()),
              resolveFsMapValues(baseDir, p.copybookLibraries()),
              resolveFsPaths(baseDir, p.librariesClasspath()),
              resolveFsPaths(baseDir, p.librariesLibDirs()),
              pr));
    }
    return new CblangConfig(
        resolvedProject,
        resolvedCompiler,
        resolvedCopybooks,
        resolvedLibraries,
        resolvedRuntime,
        resolvedProfiles);
  }

  private static List<String> resolveFsPaths(Path baseDir, List<String> raw) {
    if (raw == null) {
      return null;
    }
    List<String> out = new ArrayList<>(raw.size());
    for (String item : raw) {
      out.add(resolveFsPath(baseDir, item));
    }
    return out;
  }

  private static Map<String, String> resolveFsMapValues(Path baseDir, Map<String, String> map) {
    if (map == null || map.isEmpty()) {
      return map;
    }
    Map<String, String> out = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, String> entry : map.entrySet()) {
      out.put(entry.getKey(), resolveFsPath(baseDir, entry.getValue()));
    }
    return out;
  }

  private static Map<String, String> resolveFileMapValues(Path baseDir, Map<String, String> map) {
    if (map == null || map.isEmpty()) {
      return map;
    }
    Map<String, String> out = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, String> entry : map.entrySet()) {
      out.put(entry.getKey(), resolveFileTargetValue(baseDir, entry.getValue()));
    }
    return out;
  }

  private static String resolveFileTargetValue(Path baseDir, String raw) {
    if (raw == null || raw.isBlank()) {
      return raw;
    }
    String trimmed = raw.trim();
    if (trimmed.startsWith("//")
        || (trimmed.length() >= 3 && trimmed.substring(0, 3).equalsIgnoreCase("dd:"))
        || hasUriScheme(trimmed)) {
      return raw;
    }
    return resolveFsPath(baseDir, raw);
  }

  private static String resolveFsPath(Path baseDir, String raw) {
    if (raw == null || raw.isBlank()) {
      return raw;
    }
    try {
      Path p = Path.of(raw);
      if (p.isAbsolute()) {
        return raw;
      }
      String normalized = baseDir.resolve(p).normalize().toString();
      return normalized.isEmpty() ? "." : normalized;
    } catch (InvalidPathException e) {
      return raw;
    }
  }

  private static boolean hasUriScheme(String s) {
    int idx = s.indexOf("://");
    if (idx < 2) {
      return false;
    }
    char first = s.charAt(0);
    if (!((first >= 'a' && first <= 'z') || (first >= 'A' && first <= 'Z'))) {
      return false;
    }
    for (int i = 1; i < idx; i++) {
      char c = s.charAt(i);
      if (!((c >= 'a' && c <= 'z')
          || (c >= 'A' && c <= 'Z')
          || (c >= '0' && c <= '9')
          || c == '+'
          || c == '-'
          || c == '.')) {
        return false;
      }
    }
    return true;
  }

  private static String firstNonNull(String a, String b) {
    return a != null ? a : b;
  }

  private static ProjectConfig parseProject(
      Map<String, Object> table, Map<List<String>, Integer> lines) {
    if (table == null) {
      return ProjectConfig.EMPTY;
    }
    List<String> path = List.of("project");
    validateAllowedKeys(table, PROJECT_KEYS, path, lines, "key");
    String name = getString(table, "name", "project", path, lines);
    String entrypoint = getString(table, "entrypoint", "project", path, lines);
    List<String> sources = getStringList(table, "sources", "project", path, lines);
    return new ProjectConfig(name, entrypoint, sources == null ? List.of() : sources);
  }

  private static CompilerConfig parseCompiler(
      Map<String, Object> table, List<String> path, Map<List<String>, Integer> lines) {
    if (table == null) {
      return CompilerConfig.EMPTY;
    }
    String section = String.join(".", path);
    validateAllowedKeys(table, COMPILER_KEYS, path, lines, "key");
    String format = getString(table, "format", section, path, lines);
    String pkg = getString(table, "package", section, path, lines);
    String outputDir = getString(table, "output-dir", section, path, lines);
    return new CompilerConfig(format, pkg, outputDir);
  }

  private static CopybooksConfig parseCopybooks(
      Map<String, Object> table, Map<List<String>, Integer> lines) {
    if (table == null) {
      return CopybooksConfig.EMPTY;
    }
    List<String> path = List.of("copybooks");
    validateAllowedKeys(table, COPYBOOKS_KEYS, path, lines, "key");
    List<String> paths = getStringList(table, "paths", "copybooks", path, lines);
    List<String> libsPath = List.of("copybooks", "libraries");
    Map<String, String> libs =
        getStringMap(
            getTable(table, "libraries", libsPath, lines), "copybooks.libraries", libsPath, lines);
    return new CopybooksConfig(paths == null ? List.of() : paths, libs);
  }

  private static LibrariesConfig parseLibraries(
      Map<String, Object> table, Map<List<String>, Integer> lines) {
    if (table == null) {
      return LibrariesConfig.EMPTY;
    }
    List<String> path = List.of("libraries");
    validateAllowedKeys(table, LIBRARIES_KEYS, path, lines, "key");
    List<String> cp = getStringList(table, "classpath", "libraries", path, lines);
    List<String> libDirs = getStringList(table, "lib-dirs", "libraries", path, lines);
    return new LibrariesConfig(cp == null ? List.of() : cp, libDirs == null ? List.of() : libDirs);
  }

  private static RuntimeConfig parseRuntime(
      Map<String, Object> table, List<String> path, Map<List<String>, Integer> lines) {
    if (table == null) {
      return RuntimeConfig.EMPTY;
    }
    String section = String.join(".", path);
    validateAllowedKeys(table, RUNTIME_KEYS, path, lines, "key");
    String backend = getString(table, "file-backend", section, path, lines);
    List<String> filesPath = appendPath(path, "files");
    Map<String, String> files =
        getStringMap(
            getTable(table, "files", filesPath, lines), section + ".files", filesPath, lines);
    return new RuntimeConfig(backend, files);
  }

  private static Map<String, ProfileConfig> parseProfiles(
      Map<String, Object> profileRoot, Map<List<String>, Integer> lines) {
    if (profileRoot == null) {
      return Map.of();
    }
    Map<String, ProfileConfig> result = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : profileRoot.entrySet()) {
      String profileName = entry.getKey();
      List<String> profPath = List.of("profile", profileName);
      String profSection = "profile." + profileName;
      Map<String, Object> pt = asTable(entry.getValue(), profSection, profPath, lines);
      validateAllowedKeys(pt, PROFILE_SUBSECTIONS, profPath, lines, "profile section");

      String projName = null;
      String projEntry = null;
      List<String> projSources = null;
      List<String> projPath = appendPath(profPath, "project");
      Map<String, Object> projTable = getTable(pt, "project", projPath, lines);
      if (projTable != null) {
        validateAllowedKeys(projTable, PROJECT_KEYS, projPath, lines, "key");
        String sec = profSection + ".project";
        projName = getString(projTable, "name", sec, projPath, lines);
        projEntry = getString(projTable, "entrypoint", sec, projPath, lines);
        projSources = getStringList(projTable, "sources", sec, projPath, lines);
      }

      List<String> compPath = appendPath(profPath, "compiler");
      CompilerConfig comp =
          pt.containsKey("compiler")
              ? parseCompiler(getTable(pt, "compiler", compPath, lines), compPath, lines)
              : null;

      List<String> cbPath = appendPath(profPath, "copybooks");
      Map<String, Object> cbTable = getTable(pt, "copybooks", cbPath, lines);
      if (cbTable != null) {
        validateAllowedKeys(cbTable, COPYBOOKS_KEYS, cbPath, lines, "key");
      }
      List<String> cbPaths =
          cbTable != null
              ? getStringList(cbTable, "paths", profSection + ".copybooks", cbPath, lines)
              : null;
      List<String> cbLibsPath = appendPath(cbPath, "libraries");
      Map<String, String> cbLibs =
          cbTable != null
              ? getStringMap(
                  getTable(cbTable, "libraries", cbLibsPath, lines),
                  profSection + ".copybooks.libraries",
                  cbLibsPath,
                  lines)
              : Map.of();

      List<String> libPath = appendPath(profPath, "libraries");
      Map<String, Object> libTable = getTable(pt, "libraries", libPath, lines);
      if (libTable != null) {
        validateAllowedKeys(libTable, LIBRARIES_KEYS, libPath, lines, "key");
      }
      List<String> libCp =
          libTable != null
              ? getStringList(libTable, "classpath", profSection + ".libraries", libPath, lines)
              : null;
      List<String> libDirs =
          libTable != null
              ? getStringList(libTable, "lib-dirs", profSection + ".libraries", libPath, lines)
              : null;

      List<String> rtPath = appendPath(profPath, "runtime");
      RuntimeConfig rt =
          pt.containsKey("runtime")
              ? parseRuntime(getTable(pt, "runtime", rtPath, lines), rtPath, lines)
              : null;
      result.put(
          profileName,
          new ProfileConfig(
              projName, projEntry, projSources, comp, cbPaths, cbLibs, libCp, libDirs, rt));
    }
    return result;
  }

  private static void validateAllowedKeys(
      Map<String, Object> table,
      Set<String> allowed,
      List<String> tablePath,
      Map<List<String>, Integer> lines,
      String kindLabel) {
    for (String key : table.keySet()) {
      if (!allowed.contains(key)) {
        List<String> keyPath = appendPath(tablePath, key);
        String full = String.join(".", keyPath);
        throw new TomlParseException(
            lineOf(lines, keyPath), "Unknown " + kindLabel + " '" + full + "' in cblang.toml");
      }
    }
  }

  private static Map<String, Object> getTable(
      Map<String, Object> parent, String key, List<String> path, Map<List<String>, Integer> lines) {
    Object val = parent.get(key);
    if (val == null) {
      return null;
    }
    return asTable(val, String.join(".", path), path, lines);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asTable(
      Object val, String name, List<String> path, Map<List<String>, Integer> lines) {
    if (val instanceof Map<?, ?> m) {
      return (Map<String, Object>) m;
    }
    throw new TomlParseException(lineOf(lines, path), "Expected table for '" + name + "'");
  }

  private static String getString(
      Map<String, Object> table,
      String key,
      String section,
      List<String> tablePath,
      Map<List<String>, Integer> lines) {
    Object val = table.get(key);
    if (val == null) {
      return null;
    }
    if (val instanceof String s) {
      return s;
    }
    throw new TomlParseException(
        lineOf(lines, appendPath(tablePath, key)),
        "Expected string for '" + section + "." + key + "'");
  }

  private static List<String> getStringList(
      Map<String, Object> table,
      String key,
      String section,
      List<String> tablePath,
      Map<List<String>, Integer> lines) {
    Object val = table.get(key);
    if (val == null) {
      return null;
    }
    List<String> keyPath = appendPath(tablePath, key);
    if (!(val instanceof List<?> raw)) {
      throw new TomlParseException(
          lineOf(lines, keyPath), "Expected string array for '" + section + "." + key + "'");
    }
    List<String> out = new ArrayList<>(raw.size());
    for (int i = 0; i < raw.size(); i++) {
      Object item = raw.get(i);
      if (!(item instanceof String s)) {
        List<String> elemPath = appendPath(keyPath, "[" + i + "]");
        int ln = lines.containsKey(elemPath) ? lines.get(elemPath) : lineOf(lines, keyPath);
        throw new TomlParseException(
            ln, "Expected string element in '" + section + "." + key + "'");
      }
      out.add(s);
    }
    return out;
  }

  private static Map<String, String> getStringMap(
      Map<String, Object> table,
      String section,
      List<String> tablePath,
      Map<List<String>, Integer> lines) {
    if (table == null) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : table.entrySet()) {
      if (!(entry.getValue() instanceof String s)) {
        throw new TomlParseException(
            lineOf(lines, appendPath(tablePath, entry.getKey())),
            "Expected string value for '" + section + "." + entry.getKey() + "'");
      }
      out.put(entry.getKey(), s);
    }
    return out;
  }

  private static List<String> appendPath(List<String> prefix, String key) {
    List<String> out = new ArrayList<>(prefix.size() + 1);
    out.addAll(prefix);
    out.add(key);
    return List.copyOf(out);
  }

  private static int lineOf(Map<List<String>, Integer> lines, List<String> path) {
    Integer exact = lines.get(path);
    if (exact != null) {
      return exact;
    }
    for (int i = path.size() - 1; i >= 1; i--) {
      Integer parent = lines.get(path.subList(0, i));
      if (parent != null) {
        return parent;
      }
    }
    return 1;
  }
}
