package dev.cblang.compiler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Packages compiled classes into a deterministic JAR file with optional {@code Main-Class} and
 * {@code Class-Path} manifest headers.
 */
public final class JarPackager {
  public static final String DEFAULT_RUNTIME_CLASS_PATH = "cblang-runtime.jar";

  private JarPackager() {}

  public static void packageJar(Path classesDir, Path jarPath, String mainClass)
      throws IOException {
    packageJar(classesDir, jarPath, mainClass, DEFAULT_RUNTIME_CLASS_PATH);
  }

  public static void packageJar(Path classesDir, Path jarPath, String mainClass, String classPath)
      throws IOException {
    packageJar(classesDir, jarPath, mainClass, classPath, null);
  }

  public static void packageJar(
      Path classesDir, Path jarPath, String mainClass, String classPath, Path configToml)
      throws IOException {
    Objects.requireNonNull(classesDir, "classesDir");
    Objects.requireNonNull(jarPath, "jarPath");

    Path normalizedClasses = classesDir.toAbsolutePath().normalize();
    Path normalizedJar = jarPath.toAbsolutePath().normalize();
    if (normalizedJar.getParent() != null) {
      Files.createDirectories(normalizedJar.getParent());
    }

    Manifest manifest = new Manifest();
    Attributes attrs = manifest.getMainAttributes();
    attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (mainClass != null && !mainClass.isBlank()) {
      attrs.put(Attributes.Name.MAIN_CLASS, mainClass);
    }
    if (classPath != null && !classPath.isBlank()) {
      attrs.put(Attributes.Name.CLASS_PATH, classPath);
    }

    List<Path> files;
    try (Stream<Path> walk = Files.walk(normalizedClasses)) {
      files = walk.filter(Files::isRegularFile).sorted().toList();
    }

    boolean wroteConfig = false;
    try (OutputStream fileOut = Files.newOutputStream(normalizedJar);
        JarOutputStream jarOut = new JarOutputStream(fileOut, manifest)) {
      for (Path file : files) {
        String entryName = normalizedClasses.relativize(file).toString().replace('\\', '/');
        if (entryName.equals("META-INF/cblang/cblang.toml")) {
          wroteConfig = true;
        }
        JarEntry entry = new JarEntry(entryName);
        jarOut.putNextEntry(entry);
        Files.copy(file, jarOut);
        jarOut.closeEntry();
      }
      if (configToml != null && !wroteConfig && Files.isRegularFile(configToml)) {
        jarOut.putNextEntry(new JarEntry("META-INF/cblang/cblang.toml"));
        Files.copy(configToml, jarOut);
        jarOut.closeEntry();
      }
    }
  }
}
