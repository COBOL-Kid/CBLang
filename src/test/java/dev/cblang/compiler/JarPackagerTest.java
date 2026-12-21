package dev.cblang.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JarPackagerTest {

  @TempDir Path tempDir;

  @Test
  void delegatesOverloadsAndWritesManifestAndOptionalConfigFile() throws Exception {
    Path classesDir = Files.createDirectory(tempDir.resolve("classes"));
    Files.writeString(classesDir.resolve("Hello.class"), "bytecode", StandardCharsets.UTF_8);

    Path jar3 = tempDir.resolve("out/three.jar");
    JarPackager.packageJar(classesDir, jar3, "Hello");
    try (JarFile jf = new JarFile(jar3.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertEquals("Hello", attrs.getValue(Attributes.Name.MAIN_CLASS));
      assertEquals(
          JarPackager.DEFAULT_RUNTIME_CLASS_PATH, attrs.getValue(Attributes.Name.CLASS_PATH));
      assertNull(attrs.getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertNotNull(jf.getJarEntry("Hello.class"));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
    }

    Path jar4 = tempDir.resolve("out/four.jar");
    JarPackager.packageJar(classesDir, jar4, null, "libs/cblang-runtime.jar extra.jar");
    try (JarFile jf = new JarFile(jar4.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertNull(attrs.getValue(Attributes.Name.MAIN_CLASS));
      assertEquals("libs/cblang-runtime.jar extra.jar", attrs.getValue(Attributes.Name.CLASS_PATH));
    }

    Path cfgFile = tempDir.resolve("cblang.toml");
    String toml = "[runtime]\nfile-backend = \"local\"\n";
    Files.writeString(cfgFile, toml, StandardCharsets.UTF_8);
    Path jar5 = tempDir.resolve("out/five.jar");
    JarPackager.packageJar(classesDir, jar5, "Hello", "cblang-runtime.jar", cfgFile);
    try (JarFile jf = new JarFile(jar5.toFile())) {
      assertEquals(toml, readEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
      assertNull(
          jf.getManifest().getMainAttributes().getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
    }

    Path jar5Missing = tempDir.resolve("out/five-missing.jar");
    JarPackager.packageJar(
        classesDir, jar5Missing, "Hello", "cblang-runtime.jar", tempDir.resolve("nope.toml"));
    try (JarFile jf = new JarFile(jar5Missing.toFile())) {
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_CONFIG_ENTRY));
    }
  }

  @Test
  void embedsConfigBytesAndDefaultProfileInManifestAndResource() throws Exception {
    Path classesDir = Files.createDirectory(tempDir.resolve("classes6"));
    Files.writeString(classesDir.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);
    byte[] cfgBytes = "[runtime]\nfile-backend = \"local\"\n".getBytes(StandardCharsets.UTF_8);

    Path withProfile = tempDir.resolve("with-profile.jar");
    JarPackager.packageJar(classesDir, withProfile, "App", "cblang-runtime.jar", cfgBytes, "  qa ");
    try (JarFile jf = new JarFile(withProfile.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertEquals("qa", attrs.getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertEquals(
          "[runtime]\nfile-backend = \"local\"\n",
          readEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertEquals("qa", readEntry(jf, JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
    }

    Path blankProfile = tempDir.resolve("blank-profile.jar");
    JarPackager.packageJar(classesDir, blankProfile, "App", "cblang-runtime.jar", cfgBytes, "   ");
    try (JarFile jf = new JarFile(blankProfile.toFile())) {
      assertNotNull(jf.getJarEntry(JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
      assertNull(
          jf.getManifest().getMainAttributes().getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
    }

    // Non-blank defaultProfile without embedded config writes neither config nor profile metadata.
    Path nullConfig = tempDir.resolve("null-config.jar");
    JarPackager.packageJar(classesDir, nullConfig, "App", "cblang-runtime.jar", null, "qa");
    try (JarFile jf = new JarFile(nullConfig.toFile())) {
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
      assertNull(
          jf.getManifest().getMainAttributes().getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
    }

    for (String name :
        List.of("qa\r\nInjected: bad", "qa\0bad", "qa\u001Fbad", "qa\u007Fbad", "qa\u0085bad")) {
      Path ctrlJar = tempDir.resolve("ctrl.jar");
      assertThrows(
          IllegalArgumentException.class,
          () ->
              JarPackager.packageJar(
                  classesDir, ctrlJar, "App", "cblang-runtime.jar", cfgBytes, name));
      assertFalse(Files.exists(ctrlJar));
    }
  }

  @Test
  void skipsDuplicateManifestAndEmbeddedConfigEntriesFromClassesDir() throws Exception {
    Path classesDir = Files.createDirectory(tempDir.resolve("dup-classes"));
    Files.createDirectories(classesDir.resolve("META-INF/cblang"));
    Files.writeString(
        classesDir.resolve("META-INF/MANIFEST.MF"),
        "Manifest-Version: 1.0\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        classesDir.resolve("META-INF/cblang/cblang.toml"),
        "[runtime]\nfile-backend = \"preexisting\"\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        classesDir.resolve("META-INF/cblang/default-profile"), "existing", StandardCharsets.UTF_8);
    Files.writeString(classesDir.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);

    Path jarPath = tempDir.resolve("dup-safe.jar");
    JarPackager.packageJar(
        classesDir,
        jarPath,
        "App",
        "cblang-runtime.jar",
        "[runtime]\nfile-backend = \"new\"\n".getBytes(StandardCharsets.UTF_8),
        "qa");
    try (JarFile jf = new JarFile(jarPath.toFile())) {
      Attributes attrs = jf.getManifest().getMainAttributes();
      assertEquals("App", attrs.getValue(Attributes.Name.MAIN_CLASS));
      assertNull(attrs.getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertEquals(
          "[runtime]\nfile-backend = \"preexisting\"\n",
          readEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertEquals("existing", readEntry(jf, JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
    }

    // Preexisting cblang.toml alone (without default-profile) must also suppress
    // CBLang-Default-Profile in MANIFEST.MF and META-INF/cblang/default-profile.
    Path cfgOnlyClasses = Files.createDirectory(tempDir.resolve("cfg-only-classes"));
    Files.createDirectories(cfgOnlyClasses.resolve("META-INF/cblang"));
    Files.writeString(
        cfgOnlyClasses.resolve("META-INF/cblang/cblang.toml"),
        "[runtime]\nfile-backend = \"preexisting\"\n",
        StandardCharsets.UTF_8);
    Files.writeString(cfgOnlyClasses.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);

    Path cfgOnlyJar = tempDir.resolve("cfg-only.jar");
    JarPackager.packageJar(
        cfgOnlyClasses,
        cfgOnlyJar,
        "App",
        "cblang-runtime.jar",
        "[runtime]\nfile-backend = \"new\"\n".getBytes(StandardCharsets.UTF_8),
        "qa");
    try (JarFile jf = new JarFile(cfgOnlyJar.toFile())) {
      assertNull(
          jf.getManifest().getMainAttributes().getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertEquals(
          "[runtime]\nfile-backend = \"preexisting\"\n",
          readEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertNull(jf.getJarEntry(JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
    }

    // Preexisting default-profile alone must suppress CBLang-Default-Profile in MANIFEST.MF
    // and preserve the existing META-INF/cblang/default-profile entry.
    Path profOnlyClasses = Files.createDirectory(tempDir.resolve("prof-only-classes"));
    Files.createDirectories(profOnlyClasses.resolve("META-INF/cblang"));
    Files.writeString(
        profOnlyClasses.resolve("META-INF/cblang/default-profile"),
        "existing",
        StandardCharsets.UTF_8);
    Files.writeString(profOnlyClasses.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);

    Path profOnlyJar = tempDir.resolve("prof-only.jar");
    JarPackager.packageJar(
        profOnlyClasses,
        profOnlyJar,
        "App",
        "cblang-runtime.jar",
        "[runtime]\nfile-backend = \"override\"\n".getBytes(StandardCharsets.UTF_8),
        "qa");
    try (JarFile jf = new JarFile(profOnlyJar.toFile())) {
      assertNull(
          jf.getManifest().getMainAttributes().getValue(JarPackager.MANIFEST_DEFAULT_PROFILE_ATTR));
      assertEquals(
          "[runtime]\nfile-backend = \"override\"\n",
          readEntry(jf, JarPackager.EMBEDDED_CONFIG_ENTRY));
      assertEquals("existing", readEntry(jf, JarPackager.EMBEDDED_DEFAULT_PROFILE_ENTRY));
    }
  }

  @Test
  void excludesOutputJarWhenNestedInsideClassesDir() throws Exception {
    Path classesDir = Files.createDirectory(tempDir.resolve("self-jar-classes"));
    Files.writeString(classesDir.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);
    Path nestedJar = classesDir.resolve("nested.jar");
    Files.writeString(nestedJar, "stale-previous-jar", StandardCharsets.UTF_8);

    JarPackager.packageJar(classesDir, nestedJar, "App");
    try (JarFile jf = new JarFile(nestedJar.toFile())) {
      assertNotNull(jf.getJarEntry("App.class"));
      assertNull(jf.getJarEntry("nested.jar"));
    }
  }

  @Test
  void rejectsConfigPathOverwritingItself() throws Exception {
    Path classesDir = Files.createDirectory(tempDir.resolve("cfg-self-classes"));
    Files.writeString(classesDir.resolve("App.class"), "bytecode", StandardCharsets.UTF_8);
    Path cfgFile = tempDir.resolve("cblang.toml");
    String toml = "[compiler]\nformat = \"free\"\n";
    Files.writeString(cfgFile, toml, StandardCharsets.UTF_8);

    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                JarPackager.packageJar(classesDir, cfgFile, "App", "cblang-runtime.jar", cfgFile));
    assertTrue(ex.getMessage().contains("config file"), ex.getMessage());
    assertEquals(toml, Files.readString(cfgFile, StandardCharsets.UTF_8));
  }

  private static String readEntry(JarFile jf, String name) throws IOException {
    JarEntry entry = jf.getJarEntry(name);
    assertNotNull(entry, () -> "Missing JAR entry: " + name);
    try (InputStream in = jf.getInputStream(entry)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
