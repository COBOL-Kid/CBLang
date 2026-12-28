package dev.cblang.runtime.config;

import dev.cblang.runtime.data.CblEncoding;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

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
  private static final Set<String> RUNTIME_KEYS =
      Set.of("file-backend", "encoding", "files", "programs");
  private static final Set<String> PROFILE_SUBSECTIONS =
      Set.of("project", "compiler", "copybooks", "libraries", "runtime");

  public CblangConfig {
    project = project != null ? project : ProjectConfig.EMPTY;
    compiler = compiler != null ? compiler : CompilerConfig.EMPTY;
    copybooks = copybooks != null ? copybooks : CopybooksConfig.EMPTY;
    libraries = libraries != null ? libraries : LibrariesConfig.EMPTY;
    runtime = runtime != null ? runtime : RuntimeConfig.EMPTY;
    if (profiles != null) {
      for (Map.Entry<String, ProfileConfig> entry : profiles.entrySet()) {
        String key = entry.getKey();
        if (key == null || key.isBlank() || !key.equals(key.trim())) {
          throw new IllegalArgumentException(
              "Profile name in cblang.toml must not be blank or have leading/trailing whitespace: '"
                  + key
                  + "'");
        }
        if (containsProfileControl(key)) {
          throw new IllegalArgumentException(
              "Profile name in cblang.toml must not contain control characters");
        }
        Objects.requireNonNull(
            entry.getValue(), "Profile value for '" + key + "' must not be null");
      }
      profiles = Collections.unmodifiableMap(new LinkedHashMap<>(profiles));
    } else {
      profiles = Map.of();
    }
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
      libraries = copyNonNullStringMap(libraries);
    }
  }

  public record LibrariesConfig(List<String> classpath, List<String> libDirs) {
    public static final LibrariesConfig EMPTY = new LibrariesConfig(List.of(), List.of());

    public LibrariesConfig {
      classpath = classpath != null ? List.copyOf(classpath) : List.of();
      libDirs = libDirs != null ? List.copyOf(libDirs) : List.of();
    }
  }

  public record RuntimeConfig(
      String fileBackend,
      String encoding,
      Map<String, String> files,
      Map<String, String> programs) {
    public static final RuntimeConfig EMPTY = new RuntimeConfig(null, null, Map.of(), Map.of());

    public RuntimeConfig(String fileBackend, Map<String, String> files) {
      this(fileBackend, null, files, Map.of());
    }

    public RuntimeConfig(String fileBackend, String encoding, Map<String, String> files) {
      this(fileBackend, encoding, files, Map.of());
    }

    public RuntimeConfig {
      if (encoding != null) {
        CblEncoding.of(encoding);
      }
      files = copyNonNullStringMap(files, true);
      programs = copyNonNullStringMap(programs, false);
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
      copybookLibraries = copyNonNullStringMap(copybookLibraries);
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
    Map<String, String> mergedCopybookLibs =
        mergeMapCaseInsensitive(copybooks.libraries(), prof.copybookLibraries());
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
      Map<String, String> mergedFiles =
          mergeMapCaseInsensitive(runtime.files(), prof.runtime().files());
      Map<String, String> mergedPrograms =
          mergeMapCaseInsensitive(runtime.programs(), prof.runtime().programs());
      mergedRuntime =
          new RuntimeConfig(
              firstNonNull(prof.runtime().fileBackend(), runtime.fileBackend()),
              firstNonNull(prof.runtime().encoding(), runtime.encoding()),
              mergedFiles,
              mergedPrograms);
    }

    return new CblangConfig(
        mergedProject, mergedCompiler, mergedCopybooks, mergedLibraries, mergedRuntime, profiles);
  }

  /**
   * Serializes this configuration deterministically to valid TOML round-trippable via {@link
   * #parse(String)}.
   */
  public String toToml() {
    StringBuilder sb = new StringBuilder();

    if (project.name() != null || project.entrypoint() != null || !project.sources().isEmpty()) {
      appendSectionHeader(sb, "project");
      if (project.name() != null) {
        appendStringEntry(sb, "name", project.name());
      }
      if (project.entrypoint() != null) {
        appendStringEntry(sb, "entrypoint", project.entrypoint());
      }
      if (!project.sources().isEmpty()) {
        appendStringArrayEntry(sb, "sources", project.sources());
      }
    }

    if (compiler.format() != null
        || compiler.packageName() != null
        || compiler.outputDir() != null) {
      appendSectionHeader(sb, "compiler");
      appendCompilerEntries(sb, compiler);
    }

    if (!copybooks.paths().isEmpty()) {
      appendSectionHeader(sb, "copybooks");
      appendStringArrayEntry(sb, "paths", copybooks.paths());
    }
    if (!copybooks.libraries().isEmpty()) {
      appendSectionHeader(sb, "copybooks.libraries");
      appendSortedStringEntries(sb, copybooks.libraries());
    }

    if (!libraries.classpath().isEmpty() || !libraries.libDirs().isEmpty()) {
      appendSectionHeader(sb, "libraries");
      if (!libraries.classpath().isEmpty()) {
        appendStringArrayEntry(sb, "classpath", libraries.classpath());
      }
      if (!libraries.libDirs().isEmpty()) {
        appendStringArrayEntry(sb, "lib-dirs", libraries.libDirs());
      }
    }

    if (runtime.fileBackend() != null || runtime.encoding() != null) {
      appendSectionHeader(sb, "runtime");
      if (runtime.fileBackend() != null) {
        appendStringEntry(sb, "file-backend", runtime.fileBackend());
      }
      if (runtime.encoding() != null) {
        appendStringEntry(sb, "encoding", runtime.encoding());
      }
    }
    if (!runtime.files().isEmpty()) {
      appendSectionHeader(sb, "runtime.files");
      appendSortedStringEntries(sb, runtime.files());
    }
    if (!runtime.programs().isEmpty()) {
      appendSectionHeader(sb, "runtime.programs");
      appendSortedStringEntries(sb, runtime.programs());
    }

    if (!profiles.isEmpty()) {
      List<Map.Entry<String, ProfileConfig>> sortedProfiles =
          profiles.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
      for (Map.Entry<String, ProfileConfig> entry : sortedProfiles) {
        String profileName = entry.getKey();
        ProfileConfig p = entry.getValue();
        String profPrefix = "profile." + formatKeySegment(profileName);
        boolean emittedSubsection = false;

        if (p.projectName() != null
            || p.projectEntrypoint() != null
            || p.projectSources() != null) {
          emittedSubsection = true;
          appendSectionHeader(sb, profPrefix + ".project");
          if (p.projectName() != null) {
            appendStringEntry(sb, "name", p.projectName());
          }
          if (p.projectEntrypoint() != null) {
            appendStringEntry(sb, "entrypoint", p.projectEntrypoint());
          }
          if (p.projectSources() != null) {
            appendStringArrayEntry(sb, "sources", p.projectSources());
          }
        }

        if (p.compiler() != null) {
          emittedSubsection = true;
          appendSectionHeader(sb, profPrefix + ".compiler");
          appendCompilerEntries(sb, p.compiler());
        }

        if (p.copybookPaths() != null) {
          emittedSubsection = true;
          appendSectionHeader(sb, profPrefix + ".copybooks");
          appendStringArrayEntry(sb, "paths", p.copybookPaths());
        }
        if (!p.copybookLibraries().isEmpty()) {
          emittedSubsection = true;
          appendSectionHeader(sb, profPrefix + ".copybooks.libraries");
          appendSortedStringEntries(sb, p.copybookLibraries());
        }

        if (p.librariesClasspath() != null || p.librariesLibDirs() != null) {
          emittedSubsection = true;
          appendSectionHeader(sb, profPrefix + ".libraries");
          if (p.librariesClasspath() != null) {
            appendStringArrayEntry(sb, "classpath", p.librariesClasspath());
          }
          if (p.librariesLibDirs() != null) {
            appendStringArrayEntry(sb, "lib-dirs", p.librariesLibDirs());
          }
        }

        if (p.runtime() != null) {
          emittedSubsection = true;
          RuntimeConfig rt = p.runtime();
          if (rt.fileBackend() != null
              || rt.encoding() != null
              || (rt.files().isEmpty() && rt.programs().isEmpty())) {
            appendSectionHeader(sb, profPrefix + ".runtime");
            if (rt.fileBackend() != null) {
              appendStringEntry(sb, "file-backend", rt.fileBackend());
            }
            if (rt.encoding() != null) {
              appendStringEntry(sb, "encoding", rt.encoding());
            }
          }
          if (!rt.files().isEmpty()) {
            appendSectionHeader(sb, profPrefix + ".runtime.files");
            appendSortedStringEntries(sb, rt.files());
          }
          if (!rt.programs().isEmpty()) {
            appendSectionHeader(sb, profPrefix + ".runtime.programs");
            appendSortedStringEntries(sb, rt.programs());
          }
        }

        if (!emittedSubsection) {
          appendSectionHeader(sb, profPrefix);
        }
      }
    }

    return sb.toString();
  }

  /**
   * Returns a copy of this configuration with all relative filesystem paths resolved against {@code
   * baseDir}, leaving z/OS DD/dataset strings and URI targets untouched.
   */
  public CblangConfig resolveRelativePaths(Path baseDir) {
    return resolveRelativePaths(baseDir, true);
  }

  /**
   * Returns a copy of this configuration with all relative filesystem paths resolved against {@code
   * baseDir}. When {@code allowLeadingParentCollapse} is {@code false}, leading {@code ..} segments
   * are never collapsed against {@code baseDir} (for example, when {@code baseDir} traverses a
   * symbolic link).
   */
  public CblangConfig resolveRelativePaths(Path baseDir, boolean allowLeadingParentCollapse) {
    if (baseDir == null) {
      return this;
    }
    ProjectConfig resolvedProject =
        new ProjectConfig(
            project.name(),
            resolveFsPath(baseDir, project.entrypoint(), allowLeadingParentCollapse),
            resolveFsPaths(baseDir, project.sources(), allowLeadingParentCollapse));
    CompilerConfig resolvedCompiler =
        new CompilerConfig(
            compiler.format(),
            compiler.packageName(),
            resolveFsPath(baseDir, compiler.outputDir(), allowLeadingParentCollapse));
    CopybooksConfig resolvedCopybooks =
        new CopybooksConfig(
            resolveFsPaths(baseDir, copybooks.paths(), allowLeadingParentCollapse),
            resolveFsMapValues(baseDir, copybooks.libraries(), allowLeadingParentCollapse));
    LibrariesConfig resolvedLibraries =
        new LibrariesConfig(
            resolveFsPaths(baseDir, libraries.classpath(), allowLeadingParentCollapse),
            resolveFsPaths(baseDir, libraries.libDirs(), allowLeadingParentCollapse));
    RuntimeConfig resolvedRuntime =
        new RuntimeConfig(
            runtime.fileBackend(),
            runtime.encoding(),
            resolveFileMapValues(baseDir, runtime.files(), allowLeadingParentCollapse),
            runtime.programs());

    Map<String, ProfileConfig> resolvedProfiles = new LinkedHashMap<>(profiles.size());
    for (Map.Entry<String, ProfileConfig> entry : profiles.entrySet()) {
      ProfileConfig p = entry.getValue();
      CompilerConfig pc =
          p.compiler() == null
              ? null
              : new CompilerConfig(
                  p.compiler().format(),
                  p.compiler().packageName(),
                  resolveFsPath(baseDir, p.compiler().outputDir(), allowLeadingParentCollapse));
      RuntimeConfig pr =
          p.runtime() == null
              ? null
              : new RuntimeConfig(
                  p.runtime().fileBackend(),
                  p.runtime().encoding(),
                  resolveFileMapValues(baseDir, p.runtime().files(), allowLeadingParentCollapse),
                  p.runtime().programs());
      resolvedProfiles.put(
          entry.getKey(),
          new ProfileConfig(
              p.projectName(),
              resolveFsPath(baseDir, p.projectEntrypoint(), allowLeadingParentCollapse),
              resolveFsPaths(baseDir, p.projectSources(), allowLeadingParentCollapse),
              pc,
              resolveFsPaths(baseDir, p.copybookPaths(), allowLeadingParentCollapse),
              resolveFsMapValues(baseDir, p.copybookLibraries(), allowLeadingParentCollapse),
              resolveFsPaths(baseDir, p.librariesClasspath(), allowLeadingParentCollapse),
              resolveFsPaths(baseDir, p.librariesLibDirs(), allowLeadingParentCollapse),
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

  private static List<String> resolveFsPaths(
      Path baseDir, List<String> raw, boolean allowLeadingParentCollapse) {
    if (raw == null) {
      return null;
    }
    List<String> out = new ArrayList<>(raw.size());
    for (String item : raw) {
      out.add(resolveFsPath(baseDir, item, allowLeadingParentCollapse));
    }
    return out;
  }

  private static Map<String, String> resolveFsMapValues(
      Path baseDir, Map<String, String> map, boolean allowLeadingParentCollapse) {
    if (map == null || map.isEmpty()) {
      return map;
    }
    Map<String, String> out = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, String> entry : map.entrySet()) {
      out.put(entry.getKey(), resolveFsPath(baseDir, entry.getValue(), allowLeadingParentCollapse));
    }
    return out;
  }

  private static Map<String, String> resolveFileMapValues(
      Path baseDir, Map<String, String> map, boolean allowLeadingParentCollapse) {
    if (map == null || map.isEmpty()) {
      return map;
    }
    Map<String, String> out = new LinkedHashMap<>(map.size());
    for (Map.Entry<String, String> entry : map.entrySet()) {
      out.put(
          entry.getKey(),
          resolveFileTargetValue(baseDir, entry.getValue(), allowLeadingParentCollapse));
    }
    return out;
  }

  private static String resolveFileTargetValue(
      Path baseDir, String raw, boolean allowLeadingParentCollapse) {
    if (raw == null || raw.isBlank()) {
      return raw;
    }
    if (isExternalFileTarget(raw)) {
      return raw;
    }
    return resolveFsPath(baseDir, raw, allowLeadingParentCollapse);
  }

  static boolean isExternalFileTarget(String raw) {
    String trimmed = raw.trim();
    return trimmed.startsWith("//")
        || trimmed.regionMatches(true, 0, "dd:", 0, 3)
        || hasUriScheme(trimmed);
  }

  private static Map<String, String> copyNonNullStringMap(Map<String, String> source) {
    return copyNonNullStringMap(source, true);
  }

  private static Map<String, String> copyNonNullStringMap(
      Map<String, String> source, boolean allowBlankKeys) {
    if (source == null || source.isEmpty()) {
      return Map.of();
    }
    Map<String, String> copy = new LinkedHashMap<>(source.size());
    Map<String, String> seen = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (Map.Entry<String, String> entry : source.entrySet()) {
      String rawKey = Objects.requireNonNull(entry.getKey(), "Map key must not be null");
      String k = rawKey.trim();
      if (!allowBlankKeys && k.isEmpty()) {
        throw new IllegalArgumentException("Map key must not be blank");
      }
      String previous = seen.putIfAbsent(k, rawKey);
      if (previous != null) {
        throw new IllegalArgumentException(
            "Duplicate case-insensitive key '" + rawKey + "' conflicts with '" + previous + "'");
      }
      String v =
          Objects.requireNonNull(entry.getValue(), "Map value for '" + k + "' must not be null");
      copy.put(k, v);
    }
    return Collections.unmodifiableMap(copy);
  }

  private static String resolveFsPath(
      Path baseDir, String raw, boolean allowLeadingParentCollapse) {
    if (raw == null || raw.isBlank() || isCrossPlatformAbsolutePath(raw)) {
      return raw;
    }
    try {
      Path p = Path.of(raw);
      if (p.isAbsolute()) {
        return raw;
      }
      // Do not lexically collapse '..' across path segments that may traverse symlinks.
      String resolved = combineRelativePath(baseDir, p, allowLeadingParentCollapse).toString();
      if (!baseDir.isAbsolute() && java.io.File.separatorChar != '/') {
        resolved = resolved.replace(java.io.File.separatorChar, '/');
      }
      return resolved.isEmpty() ? "." : resolved;
    } catch (InvalidPathException e) {
      return raw;
    }
  }

  private static Path combineRelativePath(
      Path baseDir, Path relative, boolean allowLeadingParentCollapse) {
    Path root = baseDir.getRoot();
    List<String> baseSegments = new ArrayList<>();
    for (Path part : baseDir) {
      String seg = part.toString();
      if (!seg.isEmpty() && !seg.equals(".")) {
        baseSegments.add(seg);
      }
    }
    List<String> relSegments = new ArrayList<>();
    for (Path part : relative) {
      String seg = part.toString();
      if (!seg.isEmpty() && !seg.equals(".")) {
        relSegments.add(seg);
      }
    }
    int relStart = 0;
    // Collapse leading '..' only against symlink-free relative prefixes, never across segments
    // coming from the config value itself or across symlinked base directories.
    if (allowLeadingParentCollapse && root == null) {
      while (relStart < relSegments.size()
          && relSegments.get(relStart).equals("..")
          && !baseSegments.isEmpty()
          && !baseSegments.get(baseSegments.size() - 1).equals("..")) {
        baseSegments.remove(baseSegments.size() - 1);
        relStart++;
      }
    }
    Path combined = root;
    for (String seg : baseSegments) {
      combined = combined == null ? Path.of(seg) : combined.resolve(seg);
    }
    for (int i = relStart; i < relSegments.size(); i++) {
      String seg = relSegments.get(i);
      combined = combined == null ? Path.of(seg) : combined.resolve(seg);
    }
    return combined == null ? Path.of(".") : combined;
  }

  private static boolean isCrossPlatformAbsolutePath(String s) {
    if (s.isEmpty()) {
      return false;
    }
    if (s.charAt(0) == '/' || s.charAt(0) == '\\') {
      return true;
    }
    if (s.length() >= 3 && s.charAt(1) == ':') {
      char drive = s.charAt(0);
      char sep = s.charAt(2);
      return ((drive >= 'A' && drive <= 'Z') || (drive >= 'a' && drive <= 'z'))
          && (sep == '\\' || sep == '/');
    }
    return false;
  }

  private static boolean hasUriScheme(String s) {
    int idx = s.indexOf(':');
    // Require >= 2 chars so 1-letter Windows drive paths (e.g. C:\...) are not treated as URIs.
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

  static void putTrimmedCaseInsensitive(Map<String, String> map, String key, String value) {
    String norm = key == null ? null : key.trim();
    // Evict prior case-variants so exact-first lookups in CopybookResolver and CblRuntimeContext
    // always see the latest binding/override rather than a shadowed base key.
    map.keySet()
        .removeIf(existing ->
            norm == null
                ? existing == null
                : (existing != null && existing.trim().equalsIgnoreCase(norm)));
    map.put(norm, value);
  }

  private static Map<String, String> mergeMapCaseInsensitive(
      Map<String, String> base, Map<String, String> overlay) {
    Map<String, String> merged = new LinkedHashMap<>(base);
    for (Map.Entry<String, String> entry : overlay.entrySet()) {
      putTrimmedCaseInsensitive(merged, entry.getKey(), entry.getValue());
    }
    return merged;
  }

  private static void appendSectionHeader(StringBuilder sb, String header) {
    if (!sb.isEmpty()) {
      sb.append('\n');
    }
    sb.append('[').append(header).append("]\n");
  }

  private static void appendCompilerEntries(StringBuilder sb, CompilerConfig comp) {
    if (comp.format() != null) {
      appendStringEntry(sb, "format", comp.format());
    }
    if (comp.packageName() != null) {
      appendStringEntry(sb, "package", comp.packageName());
    }
    if (comp.outputDir() != null) {
      appendStringEntry(sb, "output-dir", comp.outputDir());
    }
  }

  private static void appendSortedStringEntries(StringBuilder sb, Map<String, String> entries) {
    entries.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(entry -> appendStringEntry(sb, entry.getKey(), entry.getValue()));
  }

  private static void appendStringEntry(StringBuilder sb, String key, String value) {
    sb.append(formatKeySegment(key)).append(" = ").append(quoteString(value)).append('\n');
  }

  private static void appendStringArrayEntry(StringBuilder sb, String key, List<String> values) {
    sb.append(formatKeySegment(key)).append(" = [");
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append(quoteString(values.get(i)));
    }
    sb.append("]\n");
  }

  private static String formatKeySegment(String key) {
    if (!key.isEmpty()) {
      boolean bare = true;
      for (int i = 0; i < key.length(); i++) {
        if (!isBareKeyChar(key.charAt(i))) {
          bare = false;
          break;
        }
      }
      if (bare) {
        return key;
      }
    }
    return quoteString(key);
  }

  private static boolean isBareKeyChar(char c) {
    return (c >= 'A' && c <= 'Z')
        || (c >= 'a' && c <= 'z')
        || (c >= '0' && c <= '9')
        || c == '_'
        || c == '-';
  }

  private static String quoteString(String value) {
    StringBuilder sb = new StringBuilder(value.length() + 2);
    sb.append('"');
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\b' -> sb.append("\\b");
        case '\t' -> sb.append("\\t");
        case '\n' -> sb.append("\\n");
        case '\f' -> sb.append("\\f");
        case '\r' -> sb.append("\\r");
        default -> {
          if (c < 0x20 || c == 0x7F) {
            sb.append(String.format(Locale.ROOT, "\\u%04X", (int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    sb.append('"');
    return sb.toString();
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
    String encoding = getString(table, "encoding", section, path, lines);
    if (encoding != null) {
      try {
        CblEncoding.of(encoding);
      } catch (IllegalArgumentException e) {
        throw new TomlParseException(lineOf(lines, appendPath(path, "encoding")), e.getMessage());
      }
    }
    List<String> filesPath = appendPath(path, "files");
    Map<String, String> files =
        getStringMap(
            getTable(table, "files", filesPath, lines), section + ".files", filesPath, lines);
    List<String> programsPath = appendPath(path, "programs");
    Map<String, String> programs =
        getStringMap(
            getTable(table, "programs", programsPath, lines),
            section + ".programs",
            programsPath,
            lines,
            false);
    return new RuntimeConfig(backend, encoding, files, programs);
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
      if (profileName.isBlank() || !profileName.equals(profileName.trim())) {
        throw new TomlParseException(
            lineOf(lines, profPath),
            "Profile name in cblang.toml must not be blank or have leading/trailing whitespace: '"
                + profileName
                + "'");
      }
      if (containsProfileControl(profileName)) {
        throw new TomlParseException(
            lineOf(lines, profPath),
            "Profile name in cblang.toml must not contain control characters");
      }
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

  public static boolean containsProfileControl(String name) {
    return name.chars().anyMatch(Character::isISOControl);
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
    return getStringMap(table, section, tablePath, lines, true);
  }

  private static Map<String, String> getStringMap(
      Map<String, Object> table,
      String section,
      List<String> tablePath,
      Map<List<String>, Integer> lines,
      boolean allowBlankKeys) {
    if (table == null) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>();
    Map<String, String> spellings = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (Map.Entry<String, Object> entry : table.entrySet()) {
      String rawKey = entry.getKey();
      String key = rawKey.trim();
      List<String> keyPath = appendPath(tablePath, rawKey);
      if (!allowBlankKeys && key.isEmpty()) {
        throw new TomlParseException(
            lineOf(lines, keyPath), "Key in '" + section + "' must not be blank");
      }
      String previous = spellings.putIfAbsent(key, rawKey);
      if (previous != null) {
        throw new TomlParseException(
            lineOf(lines, keyPath),
            "Duplicate case-insensitive key '"
                + rawKey
                + "' in '"
                + section
                + "' conflicts with '"
                + previous
                + "'");
      }
      if (!(entry.getValue() instanceof String s)) {
        throw new TomlParseException(
            lineOf(lines, keyPath), "Expected string value for '" + section + "." + rawKey + "'");
      }
      out.put(key, s);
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
