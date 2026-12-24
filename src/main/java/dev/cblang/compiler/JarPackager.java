package dev.cblang.compiler;

import dev.cblang.runtime.config.CblangConfig;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Packages compiled classes into a deterministic JAR file with optional {@code Main-Class}, {@code
 * Class-Path}, embedded {@code cblang.toml}, and default profile metadata.
 */
public final class JarPackager {
  public static final String DEFAULT_RUNTIME_CLASS_PATH = "cblang-runtime.jar";
  public static final String EMBEDDED_CONFIG_ENTRY = "META-INF/cblang/cblang.toml";
  public static final String EMBEDDED_DEFAULT_PROFILE_ENTRY = "META-INF/cblang/default-profile";
  public static final String EMBEDDED_PROGRAMS_ENTRY = "META-INF/cblang/programs";
  public static final String MANIFEST_DEFAULT_PROFILE_ATTR = "CBLang-Default-Profile";

  private JarPackager() {}

  public static void packageJar(Path classesDir, Path jarPath, String mainClass)
      throws IOException {
    packageJar(classesDir, jarPath, mainClass, DEFAULT_RUNTIME_CLASS_PATH);
  }

  public static void packageJar(Path classesDir, Path jarPath, String mainClass, String classPath)
      throws IOException {
    packageJar(classesDir, jarPath, mainClass, classPath, (Path) null);
  }

  public static void packageJar(
      Path classesDir, Path jarPath, String mainClass, String classPath, Path configToml)
      throws IOException {
    Objects.requireNonNull(classesDir, "classesDir");
    Objects.requireNonNull(jarPath, "jarPath");
    if (configToml != null && isSameConfigTarget(configToml, jarPath)) {
      throw new IOException(
          "JAR output '" + jarPath + "' refers to config file '" + configToml + "'");
    }
    byte[] embeddedConfig =
        (configToml != null && Files.isRegularFile(configToml))
            ? Files.readAllBytes(configToml)
            : null;
    packageJar(classesDir, jarPath, mainClass, classPath, embeddedConfig, null);
  }

  private static boolean isSameConfigTarget(Path configToml, Path jarPath) {
    Path configPath = configToml.toAbsolutePath();
    Path normalizedJar = jarPath.toAbsolutePath().normalize();
    if (configPath.equals(normalizedJar)) {
      return true;
    }
    try {
      return Files.isSameFile(configPath, normalizedJar);
    } catch (IOException ignored) {
      return false;
    }
  }

  public static void packageJar(
      Path classesDir,
      Path jarPath,
      String mainClass,
      String classPath,
      byte[] embeddedConfigToml,
      String defaultProfile)
      throws IOException {
    Objects.requireNonNull(classesDir, "classesDir");
    Objects.requireNonNull(jarPath, "jarPath");
    if (embeddedConfigToml != null
        && defaultProfile != null
        && CblangConfig.containsProfileControl(defaultProfile)) {
      throw new IllegalArgumentException("Default profile must not contain control characters");
    }

    Path normalizedClasses = classesDir.toAbsolutePath().normalize();
    Path normalizedJar = jarPath.toAbsolutePath().normalize();
    if (normalizedJar.getParent() != null) {
      Files.createDirectories(normalizedJar.getParent());
    }

    String normalizedProfile =
        (embeddedConfigToml != null && defaultProfile != null && !defaultProfile.isBlank())
            ? defaultProfile.trim()
            : null;

    List<Path> files;
    try (Stream<Path> walk = Files.walk(normalizedClasses)) {
      files =
          walk.filter(Files::isRegularFile)
              .filter(p -> !p.toAbsolutePath().normalize().equals(normalizedJar))
              .sorted(
                  Comparator.comparing(
                      p -> normalizedClasses.relativize(p).toString().replace('\\', '/')))
              .toList();
    }
    boolean hasExistingConfig = false;
    boolean hasExistingDefaultProfile = false;
    for (Path file : files) {
      String entryName = normalizedClasses.relativize(file).toString().replace('\\', '/');
      if (entryName.equals(EMBEDDED_CONFIG_ENTRY)) {
        hasExistingConfig = true;
      } else if (entryName.equals(EMBEDDED_DEFAULT_PROFILE_ENTRY)) {
        hasExistingDefaultProfile = true;
      }
    }
    boolean writeDefaultProfile =
        normalizedProfile != null && !hasExistingConfig && !hasExistingDefaultProfile;

    Manifest manifest = new Manifest();
    Attributes attrs = manifest.getMainAttributes();
    attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (mainClass != null && !mainClass.isBlank()) {
      attrs.put(Attributes.Name.MAIN_CLASS, mainClass);
    }
    if (classPath != null && !classPath.isBlank()) {
      attrs.put(Attributes.Name.CLASS_PATH, classPath);
    }
    if (writeDefaultProfile) {
      attrs.putValue(MANIFEST_DEFAULT_PROFILE_ATTR, normalizedProfile);
    }

    try (OutputStream fileOut = Files.newOutputStream(normalizedJar);
        JarOutputStream jarOut = new JarOutputStream(fileOut, manifest)) {
      for (Path file : files) {
        String entryName = normalizedClasses.relativize(file).toString().replace('\\', '/');
        if (entryName.equalsIgnoreCase("META-INF/MANIFEST.MF")) {
          continue;
        }
        JarEntry entry = new JarEntry(entryName);
        jarOut.putNextEntry(entry);
        Files.copy(file, jarOut);
        jarOut.closeEntry();
      }
      if (embeddedConfigToml != null && !hasExistingConfig) {
        jarOut.putNextEntry(new JarEntry(EMBEDDED_CONFIG_ENTRY));
        jarOut.write(embeddedConfigToml);
        jarOut.closeEntry();
      }
      if (writeDefaultProfile) {
        jarOut.putNextEntry(new JarEntry(EMBEDDED_DEFAULT_PROFILE_ENTRY));
        jarOut.write(normalizedProfile.getBytes(StandardCharsets.UTF_8));
        jarOut.closeEntry();
      }
    }
  }
}
