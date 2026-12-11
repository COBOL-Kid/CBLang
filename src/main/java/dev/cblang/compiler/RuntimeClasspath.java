package dev.cblang.compiler;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;

/**
 * Resolves the {@code :cblang-runtime} classpath location exclusively from {@link
 * CblRuntimeContext}'s code source so transpiler internals never leak onto generated program
 * classpaths.
 */
public final class RuntimeClasspath {
  private RuntimeClasspath() {}

  /** Returns the normalized path (JAR or classes directory) providing {@code cblang-runtime}. */
  public static Path runtimeEntry() {
    CodeSource cs = CblRuntimeContext.class.getProtectionDomain().getCodeSource();
    if (cs == null || cs.getLocation() == null) {
      throw new IllegalStateException("Unable to locate cblang-runtime code source");
    }
    URL location = cs.getLocation();
    try {
      return Path.of(location.toURI()).toAbsolutePath().normalize();
    } catch (URISyntaxException e) {
      throw new IllegalStateException("Invalid cblang-runtime code source URI: " + location, e);
    }
  }

  /**
   * Returns the {@code cblang-runtime.jar} file path for {@code --copy-runtime} and {@code cblang
   * classpath}.
   */
  public static Path runtimeJar() {
    Path entry = runtimeEntry();
    if (Files.isRegularFile(entry) && entry.getFileName().toString().endsWith(".jar")) {
      return entry;
    }
    // Fallback when running from exploded Gradle build/classes/java/main during dev/tests.
    Path cur = entry;
    for (int i = 0; i < 4 && cur != null; i++) {
      Path candidate = cur.resolve("libs").resolve("cblang-runtime.jar");
      if (Files.isRegularFile(candidate)) {
        return candidate.toAbsolutePath().normalize();
      }
      cur = cur.getParent();
    }
    throw new IllegalStateException(
        "cblang-runtime.jar is not available as a JAR file (resolved entry: " + entry + ")");
  }
}
