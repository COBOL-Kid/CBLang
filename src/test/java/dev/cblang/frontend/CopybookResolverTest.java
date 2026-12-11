package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CopybookResolverTest {

  @TempDir Path tempDir;

  @Test
  void resolvesAcrossFiveTiersInStrictPrecedenceOrder() throws Exception {
    Path cliDir = Files.createDirectories(tempDir.resolve("cli"));
    Path cfgLibDir = Files.createDirectories(tempDir.resolve("cfg-lib"));
    Path cfgPathDir = Files.createDirectories(tempDir.resolve("cfg-path"));
    Path envCblDir = Files.createDirectories(tempDir.resolve("env-cbl"));
    Path envSyslibDir = Files.createDirectories(tempDir.resolve("env-syslib"));
    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    Path jarFile = tempDir.resolve("bundle.jar");

    writeFile(cliDir.resolve("T1.cpy"), "CLI");
    writeFile(cfgPathDir.resolve("T1.cpy"), "CFG");
    writeFile(cfgPathDir.resolve("T2.cpy"), "CFG-PATH");
    writeFile(cfgLibDir.resolve("T2LIB.cpy"), "CFG-LIB");
    writeFile(envCblDir.resolve("T3A.cpy"), "ENV-CBL");
    writeFile(envSyslibDir.resolve("T3A.cpy"), "ENV-SYSLIB-SHADOWED");
    writeFile(envSyslibDir.resolve("T3B.cpy"), "ENV-SYSLIB");
    writeFile(incDir.resolve("T4.cpy"), "INC-DIR");
    writeJar(
        jarFile,
        Map.of(
            "META-INF/cblang/copybooks/T5.cpy", "JAR-ROOT",
            "META-INF/cblang/copybooks/MYLIB/T5LIB.cpy", "JAR-LIB"));

    Map<String, String> env =
        Map.of(
            "CBLANG_COPYBOOK_PATH",
            envCblDir.toString() + File.pathSeparator + "   ",
            "SYSLIB",
            envSyslibDir.toString());
    Map<String, Path> cfgLibs = new LinkedHashMap<>();
    cfgLibs.put("PAYLIB", cfgLibDir);

    CopybookResolver resolver =
        new CopybookResolver(
            List.of(cliDir), cfgLibs, List.of(cfgPathDir), env::get, List.of(jarFile));

    assertFoundContent("CLI", resolver.resolve("T1", null, incDir));
    assertFoundContent("CFG-PATH", resolver.resolve("T2", null, incDir));
    // Case-insensitive library key lookup in cblang.toml [copybooks.libraries].
    assertFoundContent("CFG-LIB", resolver.resolve("T2LIB", "paylib", incDir));
    assertFoundContent("ENV-CBL", resolver.resolve("T3A", null, incDir));
    assertFoundContent("ENV-SYSLIB", resolver.resolve("T3B", null, incDir));
    assertFoundContent("INC-DIR", resolver.resolve("T4", null, incDir));

    CopybookResolver.ResolveResult jarRoot = resolver.resolve("T5", null, incDir);
    CopybookResolver.Found jarRootFound = assertInstanceOf(CopybookResolver.Found.class, jarRoot);
    assertEquals("JAR-ROOT", jarRootFound.copybook().content());
    assertNull(jarRootFound.copybook().parentDirectory());
    assertTrue(jarRootFound.copybook().canonicalKey().startsWith("jar:"));
    assertTrue(jarRootFound.copybook().sourceName().endsWith("!/META-INF/cblang/copybooks/T5.cpy"));

    assertFoundContent("JAR-LIB", resolver.resolve("T5LIB", "mylib", incDir));
    assertFoundContent("JAR-LIB", resolver.resolve("T5LIB", "MYLIB/", incDir));
    assertFoundContent("JAR-LIB", resolver.resolve("T5LIB", "/MYLIB/", incDir));
    assertInstanceOf(CopybookResolver.NotFound.class, resolver.resolve("MISSING", null, incDir));
  }

  @Test
  void checksLibrarySubdirBeforeRootDirInCliAndClasspathDirs() throws Exception {
    Path cliDir = Files.createDirectories(tempDir.resolve("cli"));
    Path cliLibDir = Files.createDirectories(cliDir.resolve("PAYLIB"));
    writeFile(cliDir.resolve("REC.cpy"), "CLI-ROOT");
    writeFile(cliLibDir.resolve("REC.cpy"), "CLI-PAYLIB");

    Path cpDir = Files.createDirectories(tempDir.resolve("cp-dir"));
    Path cpLibDir = Files.createDirectories(cpDir.resolve("META-INF/cblang/copybooks/EXTLIB"));
    writeFile(cpDir.resolve("META-INF/cblang/copybooks/CPREC.cpy"), "CP-ROOT");
    writeFile(cpLibDir.resolve("CPREC.cpy"), "CP-EXTLIB");

    CopybookResolver resolver =
        new CopybookResolver(List.of(cliDir), Map.of(), List.of(), k -> null, List.of(cpDir));

    assertFoundContent("CLI-PAYLIB", resolver.resolve("REC", "PAYLIB", null));
    assertFoundContent("CLI-ROOT", resolver.resolve("REC", null, null));
    assertFoundContent("CP-EXTLIB", resolver.resolve("CPREC", "extlib", null));
    assertFoundContent("CP-ROOT", resolver.resolve("CPREC", null, null));
  }

  @Test
  void probesExtensionsInOrderWithCaseInsensitiveFallback() throws Exception {
    Path dir = Files.createDirectories(tempDir.resolve("ext"));
    writeFile(dir.resolve("ITEM.cob"), "COB");
    writeFile(dir.resolve("ITEM.cbl"), "CBL");
    writeFile(dir.resolve("ITEM.cpy"), "CPY");

    CopybookResolver resolver =
        new CopybookResolver(List.of(dir), Map.of(), List.of(), k -> null, List.of());

    // .cpy beats .cbl and .cob
    assertFoundContent("CPY", resolver.resolve("ITEM", null, null));
    // Exact name (no extension) beats .cpy
    writeFile(dir.resolve("ITEM"), "EXACT");
    assertFoundContent("EXACT", resolver.resolve("ITEM", null, null));

    // Case-insensitive fallback on filesystem
    writeFile(dir.resolve("LowerCase.CPY"), "MIXED");
    assertFoundContent("MIXED", resolver.resolve("lowercase", null, null));
  }

  @Test
  void stripsUtf8BomAndReportsInvalidUtf8Cleanly() throws Exception {
    Path dir = Files.createDirectories(tempDir.resolve("enc"));
    Path bomFile = dir.resolve("BOM.cpy");
    byte[] bomBytes = "\uFEFF01 WS-X PIC 9.\n".getBytes(StandardCharsets.UTF_8);
    Files.write(bomFile, bomBytes);

    Path badUtf8 = dir.resolve("BAD.cpy");
    Files.write(badUtf8, new byte[] {(byte) 0xFF, (byte) 0xFE, 0x00});

    CopybookResolver resolver =
        new CopybookResolver(List.of(dir), Map.of(), List.of(), k -> null, List.of());

    assertFoundContent("01 WS-X PIC 9.\n", resolver.resolve("BOM", null, null));
    CopybookResolver.ResolveResult badRes = resolver.resolve("BAD", null, null);
    CopybookResolver.ReadError err = assertInstanceOf(CopybookResolver.ReadError.class, badRes);
    assertTrue(err.reason().contains("UTF-8"));
  }

  private static void assertFoundContent(String expected, CopybookResolver.ResolveResult result) {
    CopybookResolver.Found found = assertInstanceOf(CopybookResolver.Found.class, result);
    assertEquals(expected, found.copybook().content());
  }

  private static void writeFile(Path path, String content) throws IOException {
    Files.writeString(path, content, StandardCharsets.UTF_8);
  }

  private static void writeJar(Path jarPath, Map<String, String> entries) throws IOException {
    try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath))) {
      for (Map.Entry<String, String> e : entries.entrySet()) {
        jos.putNextEntry(new JarEntry(e.getKey()));
        jos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        jos.closeEntry();
      }
    }
  }
}
