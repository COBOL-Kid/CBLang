package dev.cblang.frontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

  @Test
  void enforcesStrictLibraryScopingAndResolvesNestedJarCopybooksInTier4(@TempDir Path tempDir)
      throws IOException {
    Path cliDir = Files.createDirectories(tempDir.resolve("cli"));
    Files.createDirectories(cliDir.resolve("MYLIB"));
    writeFile(cliDir.resolve("ITEM.cpy"), "01 UNQUAL-ITEM PIC X.");
    writeFile(cliDir.resolve("MYLIB").resolve("ITEM.cpy"), "01 LIB-ITEM PIC X.");

    CopybookResolver strictResolver =
        new CopybookResolver(List.of(cliDir), Map.of(), List.of(), k -> null, List.of());
    CopybookResolver.ResolveResult slashLib = strictResolver.resolve("ITEM", "/MYLIB/", null);
    assertInstanceOf(CopybookResolver.Found.class, slashLib);
    assertEquals("01 LIB-ITEM PIC X.", ((CopybookResolver.Found) slashLib).copybook().content());

    CopybookResolver.ResolveResult missingLib = strictResolver.resolve("ITEM", "OTHERLIB", null);
    assertInstanceOf(CopybookResolver.NotFound.class, missingLib);

    Path jarPath = tempDir.resolve("copybooks.jar");
    writeJar(
        jarPath,
        Map.of(
            "META-INF/cblang/copybooks/SUBLIB/OUTER.cpy",
            "       COPY INNER.\n",
            "META-INF/cblang/copybooks/SUBLIB/INNER.cpy",
            "       01 FROM-JAR-SUBDIR PIC X VALUE \"J\".\n"));

    CopybookResolver jarResolver =
        new CopybookResolver(List.of(), Map.of(), List.of(), k -> null, List.of(jarPath));
    // Tier 5 cannot resolve SUBLIB/INNER unqualified, so nested resolution succeeds only via Tier 4
    // JarInclude.
    assertInstanceOf(CopybookResolver.NotFound.class, jarResolver.resolve("INNER", null, null));
    dev.cblang.diagnostic.DiagnosticBag diag = new dev.cblang.diagnostic.DiagnosticBag();
    String rootSrc =
        """
               IDENTIFICATION DIVISION.
               PROGRAM-ID. JAR-NEST.
               DATA DIVISION.
               WORKING-STORAGE SECTION.
               COPY OUTER OF SUBLIB.
               PROCEDURE DIVISION.
                   DISPLAY FROM-JAR-SUBDIR.
                   STOP RUN.
        """;
    dev.cblang.frontend.PreprocessedSource expanded =
        CopybookExpander.expand(
            "prog.cbl", rootSrc, dev.cblang.frontend.SourceFormat.FIXED, null, jarResolver, diag);
    org.junit.jupiter.api.Assertions.assertFalse(
        diag.hasErrors(), () -> "Unexpected errors: " + diag.errors());
    assertTrue(expanded.text().contains("FROM-JAR-SUBDIR"), expanded.text());

    java.lang.reflect.RecordComponent[] components =
        CopybookResolver.ResolvedCopybook.class.getRecordComponents();
    assertEquals(4, components.length);
    for (java.lang.reflect.RecordComponent component : components) {
      assertTrue(
          java.lang.reflect.Modifier.isPublic(component.getType().getModifiers()),
          () -> "Expected public type for " + component.getName() + ": " + component.getType());
    }
  }

  @Test
  void rejectsPathTraversalAbsoluteAndDrivePathsWhileNormalizingRelativePaths() throws Exception {
    Path outsideSecret = tempDir.resolve("secret.cpy");
    writeFile(outsideSecret, "OUTSIDE-SECRET");
    writeFile(tempDir.resolve("SECRET.cpy"), "OUTSIDE-UPPER-SECRET");

    Path incDir = Files.createDirectories(tempDir.resolve("inc"));
    Path subDir = Files.createDirectories(incDir.resolve("sub"));
    Path libDir = Files.createDirectories(incDir.resolve("LIB"));
    writeFile(subDir.resolve("leaf1.cpy"), "FS-LEAF-1");
    writeFile(subDir.resolve("leaf2.cpy"), "FS-LEAF-2");
    writeFile(libDir.resolve("item.cpy"), "FS-LIB-ITEM");

    Path jarPath = tempDir.resolve("norm.jar");
    writeJar(
        jarPath,
        Map.of(
            "META-INF/cblang/secret.cpy", "JAR-OUTSIDE-SECRET",
            "META-INF/cblang/copybooks/SUB/JARLEAF.cpy", "JAR-LEAF",
            "META-INF/cblang/copybooks/LIB/JITEM.cpy", "JAR-LIB-ITEM"));

    CopybookResolver resolver =
        new CopybookResolver(List.of(incDir), Map.of(), List.of(), k -> null, List.of(jarPath));

    String absSecretForward = outsideSecret.toAbsolutePath().toString().replace('\\', '/');
    List<String> rejectedNames =
        List.of(
            "",
            "   ",
            ".",
            "./.",
            "..",
            "sub/..",
            "sub/.",
            "sub/",
            "sub\\",
            "../secret.cpy",
            "sub/../../secret.cpy",
            "..\\secret.cpy",
            "/secret.cpy",
            "\\secret.cpy",
            "/sub/leaf1.cpy",
            "\\sub\\leaf1.cpy",
            absSecretForward,
            "C:secret.cpy",
            "C:\\secret.cpy",
            "c:/sub/leaf1.cpy",
            "/SUB/JARLEAF.cpy");
    for (String badName : rejectedNames) {
      CopybookResolver.NotFound nf =
          assertInstanceOf(
              CopybookResolver.NotFound.class,
              resolver.resolve(badName, null, incDir),
              "Expected NotFound for copybookName='" + badName + "'");
      assertEquals(badName, nf.copybookName());
    }

    // Traversal / drive / empty library names must also fail across filesystem and JAR tiers.
    for (String badLib : List.of("", "   ", ".", "/", "..", "../inc", "LIB/..", "C:\\lib")) {
      CopybookResolver.NotFound nf =
          assertInstanceOf(
              CopybookResolver.NotFound.class,
              resolver.resolve("secret", badLib, incDir),
              "Expected NotFound for libraryName='" + badLib + "'");
      assertEquals(badLib, nf.libraryName());
    }
    assertInstanceOf(CopybookResolver.NotFound.class, resolver.resolve("JARLEAF", "..", null));

    // Tier 4 JarInclude must not allow escaping META-INF/cblang/copybooks/.
    CopybookResolver.ResolvedWithContext jarEsc =
        resolver.resolveWithContext(
            "../secret.cpy",
            null,
            new CopybookResolver.JarInclude(jarPath, "META-INF/cblang/copybooks/SUB/"));
    assertInstanceOf(CopybookResolver.NotFound.class, jarEsc.result());

    // Positive safe relative normalization (./ and \) on filesystem and JAR + /LIB/ normalization.
    assertFoundContent("FS-LEAF-1", resolver.resolve("./sub/leaf1.cpy", null, null));
    assertFoundContent("FS-LEAF-2", resolver.resolve("sub\\leaf2.cpy", null, null));
    assertFoundContent("FS-LEAF-1", resolver.resolve("sub/./leaf1.cpy", null, null));
    assertFoundContent("FS-LIB-ITEM", resolver.resolve("item", "/LIB/", null));
    assertFoundContent("JAR-LEAF", resolver.resolve("./SUB/JARLEAF.cpy", null, null));
    assertFoundContent("JAR-LEAF", resolver.resolve("SUB\\JARLEAF.cpy", null, null));
    assertFoundContent("JAR-LIB-ITEM", resolver.resolve("jitem", "/LIB/", null));

    // Relative base directory (e.g. cwd-relativized or '.') still enforces containment cleanly.
    Path relInc = Path.of("").toAbsolutePath().normalize().relativize(incDir.toAbsolutePath());
    CopybookResolver relResolver =
        new CopybookResolver(List.of(relInc), Map.of(), List.of(), k -> null, List.of());
    assertFoundContent("FS-LEAF-1", relResolver.resolve("./sub/leaf1.cpy", null, null));
    assertInstanceOf(
        CopybookResolver.NotFound.class, relResolver.resolve("../secret.cpy", null, null));
    assertInstanceOf(
        CopybookResolver.NotFound.class, resolver.resolve("MISSING_REL", null, Path.of(".")));
  }

  @Test
  void skipsMalformedAndNonDefaultFilesystemClasspathJarsGracefully() throws Exception {
    Path badBytesJar = tempDir.resolve("bad-name.jar");
    writeJar(badBytesJar, Map.of("META-INF/cblang/copybooks/BADX.cpy", "BAD"));
    byte[] raw = Files.readAllBytes(badBytesJar);
    for (int i = 0; i <= raw.length - 4; i++) {
      if (raw[i] == 'B' && raw[i + 1] == 'A' && raw[i + 2] == 'D' && raw[i + 3] == 'X') {
        raw[i + 3] = (byte) 0xFF; // Invalid UTF-8 triggers IllegalArgumentException in JarFile
      }
    }
    Files.write(badBytesJar, raw);

    Path goodJar = tempDir.resolve("good.jar");
    writeJar(goodJar, Map.of("META-INF/cblang/copybooks/GOOD.cpy", "GOOD-CONTENT"));

    Path zipContainer = tempDir.resolve("foreign.zip");
    java.net.URI zipUri = java.net.URI.create("jar:" + zipContainer.toUri());
    try (java.nio.file.FileSystem zipFs =
        java.nio.file.FileSystems.newFileSystem(zipUri, Map.of("create", "true"))) {
      Path nonDefaultFsJar = zipFs.getPath("/nested.jar");
      Files.write(nonDefaultFsJar, Files.readAllBytes(goodJar));

      CopybookResolver resolver =
          new CopybookResolver(
              List.of(),
              Map.of(),
              List.of(),
              k -> null,
              List.of(nonDefaultFsJar, badBytesJar, goodJar));
      assertFoundContent("GOOD-CONTENT", resolver.resolve("GOOD", null, null));
      assertInstanceOf(CopybookResolver.NotFound.class, resolver.resolve("MISSING", null, null));
    }
  }

  @Test
  void resolvesSiblingAndNestedCopybooksAcrossSymlinkParentTraversalWithoutRedirecting(
      @TempDir Path workDir) throws Exception {
    Path projDir = Files.createDirectories(workDir.resolve("proj/inc")).getParent();
    Path altInc = Files.createDirectories(workDir.resolve("proj/alt-inc"));
    Path cwdInc = Files.createDirectories(workDir.resolve("alt-inc"));
    try {
      Files.createSymbolicLink(workDir.resolve("link"), Path.of("proj/inc"));
    } catch (UnsupportedOperationException | IOException | SecurityException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Symlinks unavailable: " + e.getMessage());
    }

    Files.writeString(workDir.resolve("fields.cpy"), "01 R PIC X(8) VALUE \"unwanted\".\n");
    Files.writeString(workDir.resolve("inner.cpy"), "01 N PIC X(8) VALUE \"bad-in\".\n");
    Files.writeString(
        projDir.resolve("fields.cpy"), "01 R PIC X(8) VALUE \"wanted\".\nCOPY inner.\n");
    Files.writeString(projDir.resolve("inner.cpy"), "01 N PIC X(8) VALUE \"good-in\".\n");

    Files.writeString(
        cwdInc.resolve("outer.cpy"), "01 O PIC X(8) VALUE \"bad-out\".\nCOPY leaf.\n");
    Files.writeString(cwdInc.resolve("leaf.cpy"), "01 L PIC X(8) VALUE \"bad-lf\".\n");
    Files.writeString(
        altInc.resolve("outer.cpy"), "01 O PIC X(8) VALUE \"good-out\".\nCOPY leaf.\n");
    Files.writeString(altInc.resolve("leaf.cpy"), "01 L PIC X(8) VALUE \"good-lf\".\n");

    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SYM-COPY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        COPY fields.
        COPY outer.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    Path projProg = projDir.resolve("prog.cbl");
    Files.writeString(projProg, src);

    // Both Tier-4 source path (link/../prog.cbl) and Tier-1 -I path (link/../alt-inc) traverse
    // symlink/.. without lexically collapsing onto workDir.
    CopybookResolver resolver =
        new CopybookResolver(
            List.of(workDir.resolve("link/../alt-inc")), Map.of(), List.of(), k -> null, List.of());
    dev.cblang.diagnostic.DiagnosticBag diag = new dev.cblang.diagnostic.DiagnosticBag();
    PreprocessedSource expanded =
        CopybookExpander.expand(
            "link/../prog.cbl",
            src,
            SourceFormat.FREE,
            workDir.resolve("link/../prog.cbl"),
            resolver,
            diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    String text = expanded.text();
    assertTrue(text.contains("\"wanted\""), text);
    assertTrue(text.contains("\"good-in\""), text);
    assertTrue(text.contains("\"good-out\""), text);
    assertTrue(text.contains("\"good-lf\""), text);
    assertFalse(text.contains("\"unwanted\""), text);
    assertFalse(text.contains("\"bad-in\""), text);
    assertFalse(text.contains("\"bad-out\""), text);
    assertFalse(text.contains("\"bad-lf\""), text);

    // Containment still rejects COPY ../escape even through a symlink/.. base directory.
    assertInstanceOf(
        CopybookResolver.NotFound.class,
        resolver.resolve("../fields.cpy", null, workDir.resolve("link/../alt-inc")));
  }
}
