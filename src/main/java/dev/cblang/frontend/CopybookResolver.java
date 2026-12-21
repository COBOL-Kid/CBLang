package dev.cblang.frontend;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Resolves COBOL {@code COPY <name> [OF|IN <lib>]} targets across the 5-tier Phase 3 search order:
 *
 * <ol>
 *   <li>Explicit CLI {@code -I} / {@code --copybook-path} directories (checking {@code <dir>/<lib>}
 *       when {@code OF}/{@code IN} is specified)
 *   <li>{@code cblang.toml} {@code [copybooks.libraries].<lib>} mapping, then {@code
 *       [copybooks].paths}
 *   <li>Environment variables {@code CBLANG_COPYBOOK_PATH}, then {@code SYSLIB}
 *   <li>Directory of the immediately including source file
 *   <li>Explicit classpath JARs and directories under {@code META-INF/cblang/copybooks/[<lib>/]}
 * </ol>
 */
public final class CopybookResolver {
  public static final String CLASSPATH_PREFIX = "META-INF/cblang/copybooks/";
  private static final List<String> CANDIDATE_EXTENSIONS = List.of("", ".cpy", ".cbl", ".cob");

  sealed interface IncludeContext permits FilesystemInclude, JarInclude {}

  record FilesystemInclude(Path dir) implements IncludeContext {
    FilesystemInclude {
      Objects.requireNonNull(dir, "dir");
    }
  }

  record JarInclude(Path jarPath, String entryDirPrefix) implements IncludeContext {
    JarInclude {
      Objects.requireNonNull(jarPath, "jarPath");
      Objects.requireNonNull(entryDirPrefix, "entryDirPrefix");
    }
  }

  public record ResolvedCopybook(
      String canonicalKey, String sourceName, String content, Path parentDirectory) {
    public ResolvedCopybook {
      Objects.requireNonNull(canonicalKey, "canonicalKey");
      Objects.requireNonNull(sourceName, "sourceName");
      Objects.requireNonNull(content, "content");
    }
  }

  record ResolvedWithContext(
      ResolveResult result, IncludeContext childContext, Path resolvedFile) {}

  public sealed interface ResolveResult permits Found, NotFound, ReadError {}

  public record Found(ResolvedCopybook copybook) implements ResolveResult {
    public Found {
      Objects.requireNonNull(copybook, "copybook");
    }
  }

  public record NotFound(String copybookName, String libraryName) implements ResolveResult {
    public NotFound {
      Objects.requireNonNull(copybookName, "copybookName");
    }
  }

  public record ReadError(String path, String reason) implements ResolveResult {
    public ReadError {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(reason, "reason");
    }
  }

  private final List<Path> cliPaths;
  private final Map<String, Path> configLibraries;
  private final List<Path> configPaths;
  private final Function<String, String> envLookup;
  private final List<Path> classpathEntries;

  public CopybookResolver(
      List<Path> cliPaths,
      Map<String, Path> configLibraries,
      List<Path> configPaths,
      Function<String, String> envLookup,
      List<Path> classpathEntries) {
    this.cliPaths = cliPaths != null ? List.copyOf(cliPaths) : List.of();
    this.configLibraries =
        configLibraries != null
            ? Collections.unmodifiableMap(new LinkedHashMap<>(configLibraries))
            : Map.of();
    this.configPaths = configPaths != null ? List.copyOf(configPaths) : List.of();
    this.envLookup = envLookup != null ? envLookup : System::getenv;
    this.classpathEntries = classpathEntries != null ? List.copyOf(classpathEntries) : List.of();
  }

  public static CopybookResolver empty() {
    return new CopybookResolver(List.of(), Map.of(), List.of(), name -> null, List.of());
  }

  public ResolveResult resolve(String copybookName, String libraryName, Path includingFileDir) {
    return resolveWithContext(
            copybookName,
            libraryName,
            includingFileDir != null ? new FilesystemInclude(includingFileDir) : null)
        .result();
  }

  ResolvedWithContext resolveWithContext(
      String copybookName, String libraryName, IncludeContext includingContext) {
    Objects.requireNonNull(copybookName, "copybookName");
    String normalizedCopybook = normalizeRelativeCopybookPath(copybookName);
    if (normalizedCopybook == null) {
      return new ResolvedWithContext(new NotFound(copybookName, libraryName), null, null);
    }
    String normalizedLib = normalizeLibraryName(libraryName);
    if (libraryName != null && normalizedLib.isEmpty()) {
      return new ResolvedWithContext(new NotFound(copybookName, libraryName), null, null);
    }

    // Tier 1: CLI -I / --copybook-path directories.
    for (Path dir : cliPaths) {
      ResolvedWithContext res = probeDirectoryWithLibrary(dir, normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    }

    // Tier 2: cblang.toml [copybooks.libraries].<lib> then [copybooks].paths.
    if (normalizedLib != null) {
      Path mappedDir = lookupConfigLibrary(normalizedLib);
      if (mappedDir == null && !normalizedLib.equals(libraryName)) {
        mappedDir = lookupConfigLibrary(libraryName);
      }
      if (mappedDir != null) {
        ResolvedWithContext res = probeDirectory(mappedDir, normalizedCopybook);
        if (res != null) {
          return res;
        }
      }
    }
    for (Path dir : configPaths) {
      ResolvedWithContext res = probeDirectoryWithLibrary(dir, normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    }

    // Tier 3: Environment CBLANG_COPYBOOK_PATH, then SYSLIB.
    for (Path dir : parseEnvPaths("CBLANG_COPYBOOK_PATH")) {
      ResolvedWithContext res = probeDirectoryWithLibrary(dir, normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    }
    for (Path dir : parseEnvPaths("SYSLIB")) {
      ResolvedWithContext res = probeDirectoryWithLibrary(dir, normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    }

    // Tier 4: Immediately including file's directory (filesystem or JAR entry directory).
    if (includingContext instanceof FilesystemInclude fs) {
      ResolvedWithContext res =
          probeDirectoryWithLibrary(fs.dir(), normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    } else if (includingContext instanceof JarInclude ji) {
      ResolvedWithContext res =
          probeJarPrefix(ji.jarPath(), ji.entryDirPrefix(), normalizedCopybook, normalizedLib);
      if (res != null) {
        return res;
      }
    }

    // Tier 5: Classpath JARs and directories under META-INF/cblang/copybooks/[<lib>/].
    for (Path entry : classpathEntries) {
      if (Files.isDirectory(entry)) {
        Path baseDir = entry.resolve("META-INF").resolve("cblang").resolve("copybooks");
        ResolvedWithContext res =
            probeDirectoryWithLibrary(baseDir, normalizedCopybook, normalizedLib);
        if (res != null) {
          return res;
        }
      } else if (Files.isRegularFile(entry)) {
        ResolvedWithContext res =
            probeJarPrefix(entry, CLASSPATH_PREFIX, normalizedCopybook, normalizedLib);
        if (res != null) {
          return res;
        }
      }
    }

    return new ResolvedWithContext(new NotFound(copybookName, libraryName), null, null);
  }

  private static String normalizeRelativeCopybookPath(String rawName) {
    if (rawName == null || rawName.isBlank()) {
      return null;
    }
    String slash = rawName.replace('\\', '/');
    if (slash.startsWith("/")
        || slash.endsWith("/")
        || slash.equals(".")
        || slash.endsWith("/.")
        || hasDrivePrefix(slash)) {
      return null;
    }
    List<String> segments = new ArrayList<>();
    for (String seg : slash.split("/", -1)) {
      if (seg.isEmpty() || seg.equals(".")) {
        continue;
      }
      if (seg.equals("..")) {
        return null;
      }
      segments.add(seg);
    }
    return segments.isEmpty() ? null : String.join("/", segments);
  }

  private static String normalizeLibraryName(String libraryName) {
    if (libraryName == null) {
      return null;
    }
    if (libraryName.isBlank()) {
      return "";
    }
    String slash = libraryName.replace('\\', '/');
    if (hasDrivePrefix(slash)) {
      return "";
    }
    int start = 0;
    int end = slash.length();
    while (start < end && slash.charAt(start) == '/') {
      start++;
    }
    while (end > start && slash.charAt(end - 1) == '/') {
      end--;
    }
    String stripped = slash.substring(start, end);
    if (hasDrivePrefix(stripped)) {
      return "";
    }
    List<String> segments = new ArrayList<>();
    for (String seg : stripped.split("/", -1)) {
      if (seg.isEmpty() || seg.equals(".")) {
        continue;
      }
      if (seg.equals("..")) {
        return "";
      }
      segments.add(seg);
    }
    return segments.isEmpty() ? "" : String.join("/", segments);
  }

  private static boolean hasDrivePrefix(String path) {
    return path.length() >= 2 && isAsciiLetter(path.charAt(0)) && path.charAt(1) == ':';
  }

  private static boolean isAsciiLetter(char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
  }

  private static boolean isContainedPath(Path normalizedBase, Path candidate) {
    return candidate.toAbsolutePath().normalize().startsWith(normalizedBase);
  }

  private Path lookupConfigLibrary(String libraryName) {
    Path exact = configLibraries.get(libraryName);
    if (exact != null) {
      return exact;
    }
    for (Map.Entry<String, Path> entry : configLibraries.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(libraryName)) {
        return entry.getValue();
      }
    }
    return null;
  }

  private List<Path> parseEnvPaths(String envVar) {
    String raw = envLookup.apply(envVar);
    if (raw == null || raw.isBlank()) {
      return List.of();
    }
    String[] parts = raw.split(java.util.regex.Pattern.quote(File.pathSeparator));
    List<Path> result = new ArrayList<>();
    for (String part : parts) {
      String trimmed = part.trim();
      if (trimmed.isEmpty()) {
        continue;
      }
      try {
        result.add(Path.of(trimmed));
      } catch (InvalidPathException ignored) {
        // Skip invalid environment path entries.
      }
    }
    return result;
  }

  private ResolvedWithContext probeDirectoryWithLibrary(
      Path baseDir, String normalizedCopybook, String normalizedLib) {
    Path effectiveBaseDir = resolveBaseDir(baseDir);
    if (effectiveBaseDir == null || !Files.isDirectory(effectiveBaseDir)) {
      return null;
    }
    if (normalizedLib != null) {
      Path libDir = resolveLibraryDir(effectiveBaseDir, normalizedLib);
      return libDir != null ? probeDirectory(libDir, normalizedCopybook) : null;
    }
    return probeDirectory(effectiveBaseDir, normalizedCopybook);
  }

  private static Path resolveLibraryDir(Path baseDir, String normalizedLib) {
    Path normalizedBase = baseDir.toAbsolutePath().normalize();
    Path target = baseDir;
    for (String seg : normalizedLib.split("/")) {
      if (seg.isEmpty() || seg.equals(".")) {
        continue;
      }
      if (seg.equals("..")) {
        return null;
      }
      target = resolveSubdir(target, seg);
      if (target == null || !isContainedPath(normalizedBase, target)) {
        return null;
      }
    }
    return target;
  }

  private ResolvedWithContext probeDirectory(Path dir, String normalizedCopybook) {
    Path effectiveDir = resolveBaseDir(dir);
    if (effectiveDir == null || !Files.isDirectory(effectiveDir)) {
      return null;
    }

    Path normalizedBase = effectiveDir.toAbsolutePath().normalize();
    Path targetDir = effectiveDir;
    String leafName = normalizedCopybook;
    int lastSlash = normalizedCopybook.lastIndexOf('/');
    if (lastSlash >= 0) {
      String[] segments = normalizedCopybook.substring(0, lastSlash).split("/");
      for (String seg : segments) {
        if (seg.isEmpty() || seg.equals(".")) {
          continue;
        }
        if (seg.equals("..")) {
          return null;
        }
        targetDir = resolveSubdir(targetDir, seg);
        if (targetDir == null || !isContainedPath(normalizedBase, targetDir)) {
          return null;
        }
      }
      leafName = normalizedCopybook.substring(lastSlash + 1);
      if (leafName.isEmpty() || leafName.equals(".") || leafName.equals("..")) {
        return null;
      }
    }

    if (!Files.isDirectory(targetDir) || !isContainedPath(normalizedBase, targetDir)) {
      return null;
    }

    List<String> candidates = candidateNames(leafName);

    // Pass A: Exact filename match in strict candidate extension priority order.
    for (String candidate : candidates) {
      try {
        Path p = targetDir.resolve(candidate);
        if (isContainedPath(normalizedBase, p) && Files.isRegularFile(p)) {
          return readFilesystemCopybook(p);
        }
      } catch (InvalidPathException ignored) {
        // Skip invalid candidate name.
      }
    }

    // Pass B: Case-insensitive fallback on case-sensitive filesystems.
    List<Path> regularFiles;
    try (Stream<Path> stream = Files.list(targetDir)) {
      regularFiles =
          stream
              .filter(Files::isRegularFile)
              .filter(p -> isContainedPath(normalizedBase, p))
              .sorted(Comparator.comparing(p -> p.getFileName().toString()))
              .toList();
    } catch (IOException ignored) {
      return null;
    }

    for (String candidate : candidates) {
      for (Path file : regularFiles) {
        if (file.getFileName().toString().equalsIgnoreCase(candidate)) {
          return readFilesystemCopybook(file);
        }
      }
    }

    return null;
  }

  private static Path resolveSubdir(Path parent, String segment) {
    try {
      Path exact = parent.resolve(segment);
      if (Files.isDirectory(exact)) {
        return exact;
      }
    } catch (InvalidPathException ignored) {
      return null;
    }
    try (Stream<Path> stream = Files.list(parent)) {
      return stream
          .filter(Files::isDirectory)
          .filter(p -> p.getFileName().toString().equalsIgnoreCase(segment))
          .sorted(Comparator.comparing(p -> p.getFileName().toString()))
          .findFirst()
          .orElse(null);
    } catch (IOException ignored) {
      return null;
    }
  }

  private ResolvedWithContext readFilesystemCopybook(Path file) {
    String displayPath = file.normalize().toString();
    try {
      Path real = file.toRealPath();
      String content = Files.readString(file, StandardCharsets.UTF_8);
      content = stripBom(content);
      // Preserve lexical parent directory for Tier-4 nested COPY resolution in symlinked trees,
      // while resolving '..' traversal before simplifying and retaining real path URI for cycles.
      Path absParent = file.toAbsolutePath().getParent();
      Path resolvedParent = resolveBaseDir(absParent);
      Path parentDir = resolvedParent != null ? resolvedParent : real.getParent();
      return new ResolvedWithContext(
          new Found(new ResolvedCopybook(real.toUri().toString(), displayPath, content, parentDir)),
          parentDir != null ? new FilesystemInclude(parentDir) : null,
          real);
    } catch (CharacterCodingException e) {
      return new ResolvedWithContext(
          new ReadError(displayPath, "copybook is not valid UTF-8"), null, null);
    } catch (IOException e) {
      String msg = e.getMessage();
      return new ResolvedWithContext(
          new ReadError(
              displayPath, (msg != null && !msg.isBlank()) ? msg : e.getClass().getSimpleName()),
          null,
          null);
    }
  }

  static Path resolveBaseDir(Path dir) {
    if (dir == null || !containsParentTraversal(dir)) {
      return dir;
    }
    try {
      return dir.toRealPath();
    } catch (IOException ignored) {
      return dir;
    }
  }

  private static boolean containsParentTraversal(Path path) {
    for (Path part : path) {
      if ("..".equals(part.toString())) {
        return true;
      }
    }
    return false;
  }

  private ResolvedWithContext probeJarPrefix(
      Path jarPath, String basePrefix, String normalizedCopybook, String normalizedLib) {
    if (normalizedCopybook.isEmpty()) {
      return null;
    }
    List<String> candidates = candidateNames(normalizedCopybook);

    try (JarFile jar = new JarFile(jarPath.toFile())) {
      if (normalizedLib != null) {
        String libPrefix = basePrefix + normalizedLib + "/";
        JarEntry matched = findJarEntry(jar, libPrefix, candidates);
        return matched != null ? readJarCopybook(jarPath, jar, matched) : null;
      }
      JarEntry matched = findJarEntry(jar, basePrefix, candidates);
      if (matched != null) {
        return readJarCopybook(jarPath, jar, matched);
      }
    } catch (IOException
        | UnsupportedOperationException
        | IllegalArgumentException
        | SecurityException ignored) {
      // Non-JAR, non-default filesystem, or unreadable classpath entry: skip cleanly.
      return null;
    }
    return null;
  }

  private static JarEntry findJarEntry(JarFile jar, String prefix, List<String> candidates) {
    // Pass A: Exact entry name lookup in candidate extension priority order.
    for (String candidate : candidates) {
      JarEntry entry = jar.getJarEntry(prefix + candidate);
      if (entry != null && !entry.isDirectory()) {
        return entry;
      }
    }

    // Pass B: Case-insensitive entry match in strict candidate priority order.
    List<JarEntry> matchingEntries = new ArrayList<>();
    Enumeration<JarEntry> entries = jar.entries();
    while (entries.hasMoreElements()) {
      JarEntry entry = entries.nextElement();
      if (!entry.isDirectory()
          && entry.getName().regionMatches(true, 0, prefix, 0, prefix.length())) {
        matchingEntries.add(entry);
      }
    }
    if (matchingEntries.isEmpty()) {
      return null;
    }
    matchingEntries.sort(Comparator.comparing(JarEntry::getName));
    for (String candidate : candidates) {
      String target = prefix + candidate;
      for (JarEntry entry : matchingEntries) {
        if (entry.getName().equalsIgnoreCase(target)) {
          return entry;
        }
      }
    }
    return null;
  }

  private static ResolvedWithContext readJarCopybook(Path jarPath, JarFile jar, JarEntry entry) {
    String displayName = jarPath.getFileName() + "!/" + entry.getName();
    try (InputStream in = jar.getInputStream(entry)) {
      byte[] bytes = in.readAllBytes();
      CharsetDecoder decoder =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT);
      String content = decoder.decode(ByteBuffer.wrap(bytes)).toString();
      content = stripBom(content);
      String entryName = entry.getName();
      int slash = entryName.lastIndexOf('/');
      String entryDirPrefix = slash >= 0 ? entryName.substring(0, slash + 1) : "";
      Path realJar = jarPath.toRealPath();
      String canonicalKey = "jar:" + realJar.toUri() + "!/" + entryName;
      ResolvedCopybook copybook = new ResolvedCopybook(canonicalKey, displayName, content, null);
      return new ResolvedWithContext(
          new Found(copybook), new JarInclude(jarPath, entryDirPrefix), realJar);
    } catch (CharacterCodingException e) {
      return new ResolvedWithContext(
          new ReadError(displayName, "copybook is not valid UTF-8"), null, null);
    } catch (IOException e) {
      String msg = e.getMessage();
      return new ResolvedWithContext(
          new ReadError(
              displayName, (msg != null && !msg.isBlank()) ? msg : e.getClass().getSimpleName()),
          null,
          null);
    }
  }

  private static List<String> candidateNames(String baseName) {
    List<String> list = new ArrayList<>(CANDIDATE_EXTENSIONS.size());
    for (String ext : CANDIDATE_EXTENSIONS) {
      list.add(baseName + ext);
    }
    return list;
  }

  private static String stripBom(String content) {
    if (!content.isEmpty() && content.charAt(0) == '\uFEFF') {
      return content.substring(1);
    }
    return content;
  }
}
