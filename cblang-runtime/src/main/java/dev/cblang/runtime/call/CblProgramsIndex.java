package dev.cblang.runtime.call;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Shared parser, formatter, and classpath loader for {@code META-INF/cblang/programs} index files.
 *
 * <p>Each non-empty, non-comment line maps a canonical uppercase {@code PROGRAM-ID} to a Java FQCN
 * using {@code KEY=FQCN}. Keys starting with {@code #} or {@code \} are escaped with a leading
 * {@code \}, and parsing splits on the last {@code =} so quoted {@code PROGRAM-ID}s containing
 * {@code =} round-trip cleanly.
 */
public final class CblProgramsIndex {
  public static final String RESOURCE_PATH = "META-INF/cblang/programs";

  private CblProgramsIndex() {}

  record LoadResult(Map<String, String> entries, boolean complete) {}

  /**
   * Loads and merges all {@value #RESOURCE_PATH} resources visible from {@code loader}.
   *
   * <p>Resources declared directly by a child {@link ClassLoader} take precedence over resources
   * inherited from parent loaders, while preserving classpath/JAR order among resources at the same
   * loader level.
   */
  public static Map<String, String> loadFromClassLoader(ClassLoader loader) {
    return loadFromClassLoaderWithStatus(loader).entries();
  }

  static LoadResult loadFromClassLoaderWithStatus(ClassLoader loader) {
    if (loader == null) {
      return new LoadResult(Map.of(), true);
    }
    boolean loadFailed = false;
    List<URL> orderedUrls = new ArrayList<>();
    Set<String> seenUrlKeys = new HashSet<>();
    try {
      Enumeration<URL> urls = loader.getResources(RESOURCE_PATH);
      if (urls != null) {
        while (urls.hasMoreElements()) {
          URL url = urls.nextElement();
          if (url != null && seenUrlKeys.add(url.toExternalForm())) {
            orderedUrls.add(url);
          }
        }
      }
    } catch (IOException | RuntimeException | LinkageError ignored) {
      loadFailed = true;
    }

    if (orderedUrls.size() > 1) {
      // Count how many ancestor loaders also expose each URL so child-only URLs (count 0) precede
      // parent URLs (count 1), grandparent URLs (count 2), etc., while TimSort preserves original
      // JAR order among URLs from the same loader.
      Map<String, Integer> ancestorCounts = new HashMap<>();
      try {
        ClassLoader ancestor = loader.getParent();
        Set<ClassLoader> visitedLoaders = Collections.newSetFromMap(new IdentityHashMap<>());
        visitedLoaders.add(loader);
        while (ancestor != null && visitedLoaders.add(ancestor)) {
          Enumeration<URL> ancestorUrls = ancestor.getResources(RESOURCE_PATH);
          if (ancestorUrls != null) {
            Set<String> seenInAncestor = new HashSet<>();
            while (ancestorUrls.hasMoreElements()) {
              URL u = ancestorUrls.nextElement();
              if (u != null && seenInAncestor.add(u.toExternalForm())) {
                ancestorCounts.merge(u.toExternalForm(), 1, Integer::sum);
              }
            }
          }
          ancestor = ancestor.getParent();
        }
      } catch (IOException | RuntimeException | LinkageError ignored) {
        loadFailed = true;
      }
      orderedUrls.sort(
          Comparator.comparingInt(u -> ancestorCounts.getOrDefault(u.toExternalForm(), 0)));
    }

    Map<String, String> map = new LinkedHashMap<>();
    for (URL url : orderedUrls) {
      try {
        URLConnection conn = url.openConnection();
        conn.setUseCaches(false);
        try (InputStream in = conn.getInputStream();
            BufferedReader reader =
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
          parseInto(reader, map);
        }
      } catch (IOException | RuntimeException | LinkageError ignored) {
        loadFailed = true;
        // Skip unreadable resource URL and avoid permanently caching a partial index.
      }
    }
    return new LoadResult(Collections.unmodifiableMap(map), !loadFailed);
  }

  /** Parses a {@value #RESOURCE_PATH} file on disk into an unmodifiable map (first entry wins). */
  public static Map<String, String> parse(Path file) throws IOException {
    Objects.requireNonNull(file, "file must not be null");
    try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
      return parse(reader);
    }
  }

  /** Parses a {@value #RESOURCE_PATH} stream into an unmodifiable map (first entry wins). */
  public static Map<String, String> parse(BufferedReader reader) throws IOException {
    Objects.requireNonNull(reader, "reader must not be null");
    Map<String, String> map = new LinkedHashMap<>();
    parseInto(reader, map);
    return Collections.unmodifiableMap(map);
  }

  /** Parses entries from {@code reader} into {@code target} using {@link Map#putIfAbsent}. */
  public static void parseInto(BufferedReader reader, Map<String, String> target)
      throws IOException {
    Objects.requireNonNull(reader, "reader must not be null");
    Objects.requireNonNull(target, "target must not be null");
    boolean firstLine = true;
    String line;
    while ((line = reader.readLine()) != null) {
      if (firstLine) {
        firstLine = false;
        line = stripLeadingBoms(line);
      }
      Map.Entry<String, String> entry = parseLine(line);
      if (entry != null) {
        target.putIfAbsent(entry.getKey(), entry.getValue());
      }
    }
  }

  /**
   * Parses a single index line (without BOM handling) into a canonical {@code (programId, fqcn)}
   * entry, or returns {@code null} for blank, comment, or malformed lines.
   */
  public static Map.Entry<String, String> parseLine(String line) {
    if (line == null) {
      return null;
    }
    String trimmed = line.trim();
    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
      return null;
    }
    // Use lastIndexOf('=') so quoted PROGRAM-IDs containing '=' split cleanly before FQCN.
    int eq = trimmed.lastIndexOf('=');
    if (eq <= 0 || eq == trimmed.length() - 1) {
      return null;
    }
    String key = trimmed.substring(0, eq).trim().toUpperCase(Locale.ROOT);
    if (key.startsWith("\\#") || key.startsWith("\\\\")) {
      key = key.substring(1);
    }
    String fqcn = trimmed.substring(eq + 1).trim();
    if (key.isEmpty() || fqcn.isEmpty()) {
      return null;
    }
    return Map.entry(key, fqcn);
  }

  /** Escapes a leading {@code #} or {@code \} in a canonical index key. */
  public static String escapeKey(String canonicalKey) {
    Objects.requireNonNull(canonicalKey, "canonicalKey must not be null");
    if (canonicalKey.startsWith("#") || canonicalKey.startsWith("\\")) {
      return "\\" + canonicalKey;
    }
    return canonicalKey;
  }

  /** Formats a single {@code KEY=FQCN} index line after validating and escaping the key. */
  public static String formatEntry(String canonicalKey, String fqcn) {
    Objects.requireNonNull(canonicalKey, "canonicalKey must not be null");
    Objects.requireNonNull(fqcn, "fqcn must not be null");
    if (canonicalKey.indexOf('\n') >= 0 || canonicalKey.indexOf('\r') >= 0) {
      throw new IllegalArgumentException(
          "PROGRAM-ID must not contain line breaks: " + canonicalKey);
    }
    String normalizedKey = canonicalKey.trim().toUpperCase(Locale.ROOT);
    if (normalizedKey.isEmpty()) {
      throw new IllegalArgumentException("PROGRAM-ID must not be blank");
    }
    if (fqcn.indexOf('\n') >= 0 || fqcn.indexOf('\r') >= 0) {
      throw new IllegalArgumentException("Class name must not contain line breaks: " + fqcn);
    }
    String trimmedFqcn = fqcn.trim();
    if (trimmedFqcn.isEmpty()) {
      throw new IllegalArgumentException("Class name must not be blank");
    }
    return escapeKey(normalizedKey) + "=" + trimmedFqcn;
  }

  /** Formats all entries in map iteration order, each terminated with {@code '\n'}. */
  public static String format(Map<String, String> entries) {
    Objects.requireNonNull(entries, "entries must not be null");
    StringBuilder sb = new StringBuilder();
    for (Map.Entry<String, String> entry : entries.entrySet()) {
      sb.append(formatEntry(entry.getKey(), entry.getValue())).append('\n');
    }
    return sb.toString();
  }

  static String stripLeadingBoms(String line) {
    int bomEnd = 0;
    while (bomEnd < line.length() && line.charAt(bomEnd) == '\uFEFF') {
      bomEnd++;
    }
    return bomEnd > 0 ? line.substring(bomEnd) : line;
  }
}
