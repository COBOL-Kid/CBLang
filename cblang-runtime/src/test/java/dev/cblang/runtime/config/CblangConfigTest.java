package dev.cblang.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CblangConfigTest {

  @Test
  void parsesFullConfigAndAppliesProfileOverlay() {
    String toml =
        """
        [project]
        name = "payroll-batch"
        entrypoint = "src/PAYROLL.cbl"
        sources = ["src/PAYROLL.cbl", "src/AUDIT.cbl"]

        [compiler]
        format = "fixed"
        package = "com.acme.payroll"
        output-dir = "build/gen"

        [copybooks]
        paths = ["copybooks/common"]

        [copybooks.libraries]
        PAYLIB = "copybooks/payroll"

        [libraries]
        classpath = ["libs/custom.jar"]
        lib-dirs = ["libs"]

        [runtime]
        file-backend = "local"

        [runtime.files]
        INFILE = "data/in.dat"
        OUTFILE = "data/out.dat"

        [profile.zos.compiler]
        format = "free"

        [profile.zos.runtime]
        file-backend = "jzos"

        [profile.zos.runtime.files]
        INFILE = "//DD:INFILE"
        """;

    CblangConfig base = CblangConfig.parse(toml);
    assertEquals("payroll-batch", base.project().name());
    assertEquals("src/PAYROLL.cbl", base.project().entrypoint());
    assertEquals(List.of("src/PAYROLL.cbl", "src/AUDIT.cbl"), base.project().sources());
    assertEquals("fixed", base.compiler().format());
    assertEquals("com.acme.payroll", base.compiler().packageName());
    assertEquals("build/gen", base.compiler().outputDir());
    assertEquals(List.of("copybooks/common"), base.copybooks().paths());
    assertEquals(Map.of("PAYLIB", "copybooks/payroll"), base.copybooks().libraries());
    assertEquals(List.of("libs/custom.jar"), base.libraries().classpath());
    assertEquals(List.of("libs"), base.libraries().libDirs());
    assertEquals("local", base.runtime().fileBackend());
    assertEquals("data/in.dat", base.runtime().files().get("INFILE"));
    assertEquals("data/out.dat", base.runtime().files().get("OUTFILE"));

    CblangConfig zos = base.withProfile("zos");
    assertEquals("free", zos.compiler().format());
    assertEquals("com.acme.payroll", zos.compiler().packageName());
    assertEquals("jzos", zos.runtime().fileBackend());
    assertEquals("//DD:INFILE", zos.runtime().files().get("INFILE"));
    assertEquals("data/out.dat", zos.runtime().files().get("OUTFILE"));
  }

  @Test
  void rejectsUnknownProfileAndInvalidTypes() {
    CblangConfig cfg = CblangConfig.parse("[runtime]\nfile-backend = \"local\"\n");
    assertThrows(IllegalArgumentException.class, () -> cfg.withProfile("missing"));

    assertThrows(TomlParseException.class, () -> CblangConfig.parse("[compiler]\nformat = 123\n"));
    assertThrows(
        TomlParseException.class,
        () -> CblangConfig.parse("[project]\nsources = [\"a.cbl\", 42]\n"));
  }

  @Test
  void rejectsUnknownSectionsAndKeysWithExactLineNumbers() {
    TomlParseException badSection =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    # leading comment
                    [project]
                    name = "ok"

                    [unknown_sec]
                    foo = "bar"
                    """));
    assertEquals(5, badSection.line());

    TomlParseException badKey =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [project]
                    name = "ok"
                    bogus-key = "oops"
                    """));
    assertEquals(3, badKey.line());

    TomlParseException badArrayElem =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [project]
                    sources = [
                      "a.cbl",
                      99
                    ]
                    """));
    assertEquals(4, badArrayElem.line());
  }

  @Test
  void supportsProfileProjectOverlays() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [project]
            name = "base"
            entrypoint = "src/main.cbl"
            sources = ["src/main.cbl"]

            [profile.batch.project]
            name = "batch-job"
            entrypoint = "src/batch.cbl"
            sources = ["src/batch.cbl", "src/helper.cbl"]
            """);
    CblangConfig prod = cfg.withProfile("batch");
    assertEquals("batch-job", prod.project().name());
    assertEquals("src/batch.cbl", prod.project().entrypoint());
    assertEquals(java.util.List.of("src/batch.cbl", "src/helper.cbl"), prod.project().sources());
  }

  @Test
  void resolveRelativePathsPreservesCurrentDirectoryDot() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [project]
            entrypoint = "main.cbl"

            [compiler]
            output-dir = "."

            [copybooks]
            paths = ["."]
            """);
    CblangConfig resolvedEmptyBase = cfg.resolveRelativePaths(java.nio.file.Path.of(""));
    assertEquals("main.cbl", resolvedEmptyBase.project().entrypoint());
    assertEquals(".", resolvedEmptyBase.compiler().outputDir());
    assertEquals(List.of("."), resolvedEmptyBase.copybooks().paths());

    CblangConfig resolvedDotBase = cfg.resolveRelativePaths(java.nio.file.Path.of("."));
    assertEquals("main.cbl", resolvedDotBase.project().entrypoint());
    assertEquals(".", resolvedDotBase.compiler().outputDir());
    assertEquals(List.of("."), resolvedDotBase.copybooks().paths());
  }

  @Test
  void rejectsCaseInsensitiveDuplicateMapKeysInBaseAndProfileTables() {
    for (String section :
        List.of(
            "runtime.files",
            "copybooks.libraries",
            "profile.test.runtime.files",
            "profile.test.copybooks.libraries")) {
      String toml =
          """
          [%s]
          myfile = "first"
          # A differently cased key in the same table is not an override.
          MYFILE = "second"
          """
              .formatted(section);
      TomlParseException error =
          assertThrows(TomlParseException.class, () -> CblangConfig.parse(toml), section);
      assertEquals(4, error.line(), section);
      assertTrue(error.getMessage().contains("'" + section + "'"));
      assertTrue(error.getMessage().contains("'myfile'"));
      assertTrue(error.getMessage().contains("'MYFILE'"));
    }
  }

  @Test
  void withProfileMergesCopybookLibrariesAndRuntimeFilesCaseInsensitively() {
    CblangConfig base =
        CblangConfig.parse(
            """
            [copybooks.libraries]
            PAYLIB = "copybooks/base-pay"
            COMMON = "copybooks/common"

            [runtime]
            file-backend = "local"

            [runtime.files]
            INFILE = "data/base-in.dat"
            OUTFILE = "data/base-out.dat"

            [profile.zos.copybooks.libraries]
            paylib = "copybooks/zos-pay"

            [profile.zos.runtime]
            file-backend = "jzos"

            [profile.zos.runtime.files]
            infile = "//DD:INFILE"
            """);

    assertThrows(IllegalArgumentException.class, () -> base.withProfile("ZOS"));

    CblangConfig zos = base.withProfile("zos");
    assertEquals(zos, CblangConfig.parse(base.toToml()).withProfile("zos"));
    assertEquals(2, zos.copybooks().libraries().size());
    assertFalse(zos.copybooks().libraries().containsKey("PAYLIB"));
    assertEquals("copybooks/zos-pay", zos.copybooks().libraries().get("paylib"));
    assertEquals("copybooks/common", zos.copybooks().libraries().get("COMMON"));

    assertEquals(2, zos.runtime().files().size());
    assertFalse(zos.runtime().files().containsKey("INFILE"));
    assertEquals("//DD:INFILE", zos.runtime().files().get("infile"));
    assertEquals("data/base-out.dat", zos.runtime().files().get("OUTFILE"));

    CblRuntimeContext ctx = CblRuntimeContext.builder().config(zos).build();
    assertEquals("//DD:INFILE", ctx.resolveFileTarget("INFILE", true));
    assertEquals("data/base-out.dat", ctx.resolveFileTarget("outfile", true));
  }

  @Test
  void toTomlRoundTripsFullAndDefaultConfigsDeterministically() {
    assertEquals("", CblangConfig.defaults().toToml());
    assertEquals(CblangConfig.defaults(), CblangConfig.parse(CblangConfig.defaults().toToml()));

    CblangConfig full =
        CblangConfig.parse(
            """
            [project]
            name = "payroll"
            entrypoint = "src/MAIN.cbl"
            sources = ["src/MAIN.cbl", "src/UTIL.cbl"]

            [compiler]
            format = "fixed"
            package = "com.acme.payroll"
            output-dir = "build/gen"

            [copybooks]
            paths = ["copybooks/z", "copybooks/a"]

            [copybooks.libraries]
            ZLIB = "libs/z"
            ALIB = "libs/a"

            [libraries]
            classpath = ["jars/b.jar", "jars/a.jar"]
            lib-dirs = ["lib2", "lib1"]

            [runtime]
            file-backend = "local"

            [runtime.files]
            ZOUT = "out.dat"
            AIN = "in.dat"

            [profile.prod.project]
            name = "payroll-prod"

            [profile.prod.runtime]
            file-backend = "jzos"

            [profile.prod.runtime.files]
            ZOUT = "//DD:ZOUT"
            AIN = "//DD:AIN"

            [profile.alpha.compiler]
            format = "free"
            """);

    String serialized = full.toToml();
    assertEquals(full, CblangConfig.parse(serialized));

    Map<String, String> reversedCbLibs = new LinkedHashMap<>();
    reversedCbLibs.put("ALIB", "libs/a");
    reversedCbLibs.put("ZLIB", "libs/z");
    Map<String, String> reversedFiles = new LinkedHashMap<>();
    reversedFiles.put("AIN", "in.dat");
    reversedFiles.put("ZOUT", "out.dat");
    Map<String, String> reversedProdFiles = new LinkedHashMap<>();
    reversedProdFiles.put("AIN", "//DD:AIN");
    reversedProdFiles.put("ZOUT", "//DD:ZOUT");
    Map<String, CblangConfig.ProfileConfig> reversedProfiles = new LinkedHashMap<>();
    reversedProfiles.put(
        "alpha",
        new CblangConfig.ProfileConfig(
            new CblangConfig.CompilerConfig("free", null, null), null, Map.of(), null, null, null));
    reversedProfiles.put(
        "prod",
        new CblangConfig.ProfileConfig(
            "payroll-prod",
            null,
            null,
            null,
            null,
            Map.of(),
            null,
            null,
            new CblangConfig.RuntimeConfig("jzos", reversedProdFiles)));

    CblangConfig reordered =
        new CblangConfig(
            full.project(),
            full.compiler(),
            new CblangConfig.CopybooksConfig(List.of("copybooks/z", "copybooks/a"), reversedCbLibs),
            new CblangConfig.LibrariesConfig(
                List.of("jars/b.jar", "jars/a.jar"), List.of("lib2", "lib1")),
            new CblangConfig.RuntimeConfig("local", reversedFiles),
            reversedProfiles);

    Locale previous = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      assertEquals(serialized, reordered.toToml());
    } finally {
      Locale.setDefault(previous);
    }

    CblangConfig roundTripped = CblangConfig.parse(serialized);
    assertEquals(List.of("src/MAIN.cbl", "src/UTIL.cbl"), roundTripped.project().sources());
    assertEquals(List.of("copybooks/z", "copybooks/a"), roundTripped.copybooks().paths());
    assertEquals(List.of("jars/b.jar", "jars/a.jar"), roundTripped.libraries().classpath());
    assertEquals(List.of("lib2", "lib1"), roundTripped.libraries().libDirs());
  }

  @Test
  void toTomlPreservesProfileNullVsEmptySemantics() {
    Map<String, CblangConfig.ProfileConfig> profiles = new LinkedHashMap<>();
    profiles.put(
        "clear",
        new CblangConfig.ProfileConfig(
            null,
            null,
            List.of(),
            CblangConfig.CompilerConfig.EMPTY,
            List.of(),
            Map.of(),
            List.of(),
            List.of(),
            CblangConfig.RuntimeConfig.EMPTY));
    profiles.put(
        "empty",
        new CblangConfig.ProfileConfig(null, null, null, null, null, Map.of(), null, null, null));
    profiles.put(
        "files-only",
        new CblangConfig.ProfileConfig(
            null,
            null,
            null,
            null,
            null,
            Map.of("LIB", "copy/lib"),
            null,
            null,
            new CblangConfig.RuntimeConfig(null, Map.of("LOG", "out.log"))));

    CblangConfig cfg =
        new CblangConfig(
            new CblangConfig.ProjectConfig("app", "MAIN.cbl", List.of("MAIN.cbl")),
            new CblangConfig.CompilerConfig("fixed", "pkg", "out"),
            new CblangConfig.CopybooksConfig(List.of("copy"), Map.of()),
            new CblangConfig.LibrariesConfig(List.of("a.jar"), List.of("libs")),
            new CblangConfig.RuntimeConfig("local", Map.of()),
            profiles);

    String toml = cfg.toToml();
    CblangConfig parsed = CblangConfig.parse(toml);
    assertEquals(cfg, parsed);

    CblangConfig cleared = parsed.withProfile("clear");
    assertTrue(cleared.project().sources().isEmpty());
    assertTrue(cleared.copybooks().paths().isEmpty());
    assertTrue(cleared.libraries().classpath().isEmpty());
    assertTrue(cleared.libraries().libDirs().isEmpty());
    assertEquals("fixed", cleared.compiler().format());
    assertEquals("local", cleared.runtime().fileBackend());

    CblangConfig emptyApplied = parsed.withProfile("empty");
    assertEquals(List.of("MAIN.cbl"), emptyApplied.project().sources());
    assertNull(parsed.profiles().get("empty").compiler());
    assertNull(parsed.profiles().get("empty").runtime());

    CblangConfig filesOnly = parsed.withProfile("files-only");
    assertEquals("local", filesOnly.runtime().fileBackend());
    assertEquals("out.log", filesOnly.runtime().files().get("LOG"));
    assertEquals("copy/lib", filesOnly.copybooks().libraries().get("LIB"));
    assertEquals(List.of("copy"), filesOnly.copybooks().paths());
  }

  @Test
  void toTomlQuotesSpecialKeysEscapesCharactersAndPreservesRebasedPaths() {
    String specialValue = "C:\\work\\in\"q\"\b\t\n\f\r\u0001\u007Fcaf\u00e9-\ud83d\ude00";
    Map<String, CblangConfig.ProfileConfig> profiles = new LinkedHashMap<>();
    profiles.put(
        "foo.bar",
        new CblangConfig.ProfileConfig(
            null,
            null,
            null,
            new CblangConfig.CompilerConfig(null, null, "gen/foo.bar"),
            null,
            Map.of("MY KEY", "copy/my"),
            null,
            null,
            new CblangConfig.RuntimeConfig("jzos", Map.of("DD.1", "//DD:INFILE", "", "empty"))));
    profiles.put(
        "qa env",
        new CblangConfig.ProfileConfig(null, null, null, null, null, Map.of(), null, null, null));

    CblangConfig cfg =
        new CblangConfig(
            new CblangConfig.ProjectConfig(specialValue, "src/MAIN.cbl", List.of("src/MAIN.cbl")),
            CblangConfig.CompilerConfig.EMPTY,
            new CblangConfig.CopybooksConfig(
                List.of("copy"), Map.of("a.b", "copy/ab", "", "copy/blank")),
            CblangConfig.LibrariesConfig.EMPTY,
            new CblangConfig.RuntimeConfig(
                "local",
                Map.of(
                    "DDFILE", "//DD:BASE",
                    "URIFILE", "file:///tmp/data.bin",
                    "RELFILE", "data/in.dat")),
            profiles);

    CblangConfig parsed = CblangConfig.parse(cfg.toToml());
    assertEquals(cfg, parsed);
    assertEquals(specialValue, parsed.project().name());

    CblangConfig rebased = cfg.resolveRelativePaths(Path.of("sub"));
    CblangConfig rebasedRoundTrip = CblangConfig.parse(rebased.toToml());
    assertEquals(rebased, rebasedRoundTrip);
    assertEquals("sub/src/MAIN.cbl", rebasedRoundTrip.project().entrypoint());
    assertEquals("//DD:BASE", rebasedRoundTrip.runtime().files().get("DDFILE"));
    assertEquals("file:///tmp/data.bin", rebasedRoundTrip.runtime().files().get("URIFILE"));
    assertEquals("sub/data/in.dat", rebasedRoundTrip.runtime().files().get("RELFILE"));
    assertEquals(
        "sub/gen/foo.bar", rebasedRoundTrip.profiles().get("foo.bar").compiler().outputDir());
  }

  @Test
  void rejectsBlankOrWhitespacePaddedProfileNamesWithLineNumbers() {
    CblangConfig valid =
        CblangConfig.parse(
            """
            [runtime]
            file-backend = "local"

            [profile."qa env".runtime]
            file-backend = "jzos"
            """);
    assertEquals("jzos", valid.withProfile("qa env").runtime().fileBackend());
    assertEquals(valid, CblangConfig.parse(valid.toToml()));

    TomlParseException emptyProfile =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime]
                    file-backend = "local"

                    [profile.""]
                    """));
    assertEquals(4, emptyProfile.line());

    TomlParseException blankProfile =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [profile."   ".runtime]
                    file-backend = "jzos"
                    """));
    assertEquals(1, blankProfile.line());

    TomlParseException paddedProfile =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime]
                    file-backend = "local"
                    [profile." qa ".compiler]
                    format = "free"
                    """));
    assertEquals(3, paddedProfile.line());

    TomlParseException trailingSpaceProfile =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [profile."qa ".project]
                    name = "x"
                    """));
    assertEquals(1, trailingSpaceProfile.line());
  }

  @Test
  void preservesUriSchemesInResolvePathsAndRejectsInvalidDirectProfileNames() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [runtime.files]
            FILEURI = "file:/tmp/data.dat"
            JARURI = "jar:file:/opt/app.jar!/data.dat"
            RELFILE = "data/in.dat"
            """);
    CblangConfig resolved = cfg.resolveRelativePaths(Path.of("/work/base"));
    assertEquals("file:/tmp/data.dat", resolved.runtime().files().get("FILEURI"));
    assertEquals("jar:file:/opt/app.jar!/data.dat", resolved.runtime().files().get("JARURI"));
    assertEquals(
        Path.of("/work/base/data/in.dat").toAbsolutePath().normalize().toString(),
        resolved.runtime().files().get("RELFILE"));

    Map<String, CblangConfig.ProfileConfig> badProfiles = new LinkedHashMap<>();
    badProfiles.put(
        " qa ",
        new CblangConfig.ProfileConfig(null, null, null, null, null, Map.of(), null, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblangConfig(
                CblangConfig.ProjectConfig.EMPTY,
                CblangConfig.CompilerConfig.EMPTY,
                CblangConfig.CopybooksConfig.EMPTY,
                CblangConfig.LibrariesConfig.EMPTY,
                CblangConfig.RuntimeConfig.EMPTY,
                badProfiles));

    // Bare \r comment/newline handling in TomlParser and cross-OS absolute paths in
    // resolveRelativePaths.
    CblangConfig crCfg =
        CblangConfig.parse(
            "[runtime]\r"
                + "# comment with bare CR\r"
                + "file-backend = \"local\"\r"
                + "[profile.win.runtime.files]\r"
                + "WIN = \"C:\\\\prod\\\\in.dat\"\r"
                + "POSIX = \"/var/app/in.dat\"\r"
                + "REL = \"data/in.dat\"\r");
    CblangConfig rebasedCrossOs = crCfg.resolveRelativePaths(Path.of("sub"));
    assertEquals(
        "C:\\prod\\in.dat", rebasedCrossOs.withProfile("win").runtime().files().get("WIN"));
    assertEquals(
        "/var/app/in.dat", rebasedCrossOs.withProfile("win").runtime().files().get("POSIX"));
    assertEquals("sub/data/in.dat", rebasedCrossOs.withProfile("win").runtime().files().get("REL"));

    Map<String, String> nullKeyMap = new LinkedHashMap<>();
    nullKeyMap.put(null, "v");
    assertThrows(
        NullPointerException.class, () -> new CblangConfig.RuntimeConfig("local", nullKeyMap));

    // Quoted filesystem paths keep their spaces through rebasing and DD lookup.
    CblangConfig paddedPathCfg =
        CblangConfig.parse(
            """
            [copybooks]
            paths = ["  copy/sub  "]

            [runtime.files]
            PADDED = "  data/padded.dat  "
            ABS = "/data/padded.dat  "
            REL = " /data/file"
            DD = "dd:IN"
            URI = "s3://bucket/key"
            """);
    CblangConfig rebasedPadded = paddedPathCfg.resolveRelativePaths(Path.of("sub"));
    assertEquals(List.of("sub/  copy/sub  "), rebasedPadded.copybooks().paths());
    var context = CblRuntimeContext.builder().env(Map.of()).config(rebasedPadded).build();
    assertEquals("sub/  data/padded.dat  ", context.resolveFileTarget("PADDED", true));
    assertEquals("/data/padded.dat  ", context.resolveFileTarget("ABS", true));
    assertEquals("sub/ /data/file", context.resolveFileTarget("REL", true));
    assertEquals("dd:IN", context.resolveFileTarget("DD", true));
    assertEquals("s3://bucket/key", context.resolveFileTarget("URI", true));

    // C0, DEL and C1 control characters are rejected in profile names.
    for (String ctrlToml :
        List.of(
            "[profile.\"qa\\u0000bad\".runtime]\nfile-backend = \"local\"\n",
            "[profile.\"qa\\u0007bad\".runtime]\nfile-backend = \"local\"\n",
            "[profile.\"qa\\u007Fbad\".runtime]\nfile-backend = \"local\"\n",
            "[profile.\"qa\\u0085bad\".runtime]\nfile-backend = \"local\"\n",
            "[profile.\"qa\\u001Fbad\".runtime]\nfile-backend = \"local\"\n")) {
      TomlParseException ctrlEx =
          assertThrows(TomlParseException.class, () -> CblangConfig.parse(ctrlToml));
      assertEquals(1, ctrlEx.line());
    }
    for (String badName :
        List.of("qa\0bad", "qa\u0007bad", "qa\u001Fbad", "qa\u007Fbad", "qa\u0085bad")) {
      Map<String, CblangConfig.ProfileConfig> ctrlProfiles = new LinkedHashMap<>();
      ctrlProfiles.put(
          badName,
          new CblangConfig.ProfileConfig(null, null, null, null, null, Map.of(), null, null, null));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              new CblangConfig(
                  CblangConfig.ProjectConfig.EMPTY,
                  CblangConfig.CompilerConfig.EMPTY,
                  CblangConfig.CopybooksConfig.EMPTY,
                  CblangConfig.LibrariesConfig.EMPTY,
                  CblangConfig.RuntimeConfig.EMPTY,
                  ctrlProfiles));
    }
  }

  @Test
  void resolveRelativePathsPreservesSymlinkParentTraversalWithoutCollapsingValueSegments() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [project]
            entrypoint = "link/../main.cbl"
            sources = ["link/../main.cbl", "./sub/helper.cbl"]

            [runtime.files]
            RESULTFILE = "link/../report.txt"
            SHARED = "../shared/common.txt"
            LEADING = "../link/../other.txt"
            DDREF = "//DD:OUT"
            URIREF = "file:///tmp/out.txt"

            [profile.qa.runtime.files]
            RESULTFILE = "link/../qa-report.txt"
            """);

    CblangConfig rel = cfg.resolveRelativePaths(Path.of("cfg"));
    assertEquals("cfg/link/../main.cbl", rel.project().entrypoint());
    assertEquals(List.of("cfg/link/../main.cbl", "cfg/sub/helper.cbl"), rel.project().sources());
    assertEquals("cfg/link/../report.txt", rel.runtime().files().get("RESULTFILE"));
    assertEquals("shared/common.txt", rel.runtime().files().get("SHARED"));
    assertEquals("link/../other.txt", rel.runtime().files().get("LEADING"));
    assertEquals("//DD:OUT", rel.runtime().files().get("DDREF"));
    assertEquals("file:///tmp/out.txt", rel.runtime().files().get("URIREF"));
    assertEquals(
        "cfg/link/../qa-report.txt", rel.withProfile("qa").runtime().files().get("RESULTFILE"));

    // Symlinked relative base directory must not collapse leading '..' over itself.
    CblangConfig symRel = cfg.resolveRelativePaths(Path.of("cfg"), false);
    assertEquals("cfg/../shared/common.txt", symRel.runtime().files().get("SHARED"));
    assertEquals("cfg/../link/../other.txt", symRel.runtime().files().get("LEADING"));
    assertEquals("cfg/link/../report.txt", symRel.runtime().files().get("RESULTFILE"));

    CblangConfig abs = cfg.resolveRelativePaths(Path.of("/work/cfg"));
    assertEquals(
        Path.of("/work/cfg").resolve("link/../report.txt").toString(),
        abs.runtime().files().get("RESULTFILE"));
    assertEquals(
        Path.of("/work/cfg").resolve("../shared/common.txt").toString(),
        abs.runtime().files().get("SHARED"));
  }

  @Test
  void parsesRoundTripsOverridesAndValidatesRuntimeEncoding() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [runtime]
            file-backend = "local"
            encoding = "ibm-037"

            [profile.zos.runtime]
            encoding = "ibm-1047"
            """);

    assertEquals("ibm-037", cfg.runtime().encoding());
    assertEquals("ibm-1047", cfg.withProfile("zos").runtime().encoding());
    assertEquals("local", cfg.withProfile("zos").runtime().fileBackend());

    CblangConfig roundTripped = CblangConfig.parse(cfg.toToml());
    assertEquals("ibm-037", roundTripped.runtime().encoding());
    assertEquals("ibm-1047", roundTripped.withProfile("zos").runtime().encoding());

    CblangConfig rebased = cfg.resolveRelativePaths(Path.of("/work"));
    assertEquals("ibm-037", rebased.runtime().encoding());
    assertEquals("ibm-1047", rebased.withProfile("zos").runtime().encoding());

    // Profile with only encoding (and non-empty files) still emits [profile.only.runtime].
    CblangConfig onlyEnc =
        CblangConfig.parse(
            """
            [profile.only.runtime]
            encoding = "cp1047"
            [profile.only.runtime.files]
            F = "data.bin"
            """);
    CblangConfig onlyEncRt = CblangConfig.parse(onlyEnc.toToml());
    assertEquals("cp1047", onlyEncRt.withProfile("only").runtime().encoding());
    assertEquals("data.bin", onlyEncRt.withProfile("only").runtime().files().get("F"));

    TomlParseException ex =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime]
                    file-backend = "local"
                    encoding = "ebcdic-bogus"
                    """));
    assertEquals(3, ex.line());
    assertTrue(ex.getMessage().contains("Unsupported encoding"));
  }

  @Test
  void parsesMergesRoundTripsAndPreservesRuntimePrograms() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [runtime.programs]
            TAX-CALC = "com.acme.TaxCalc"

            [profile.prod.runtime.programs]
            tax-calc = "com.acme.prod.TaxCalc"
            AUDIT = "com.acme.Audit"
            """);

    assertEquals("com.acme.TaxCalc", cfg.runtime().programs().get("TAX-CALC"));
    CblangConfig prod = cfg.withProfile("prod");
    assertEquals("com.acme.prod.TaxCalc", prod.runtime().programs().get("tax-calc"));
    assertEquals("com.acme.Audit", prod.runtime().programs().get("AUDIT"));

    // FQCN values must NOT be rebased as relative filesystem paths!
    CblangConfig rebased = cfg.resolveRelativePaths(Path.of("/some/project/dir"));
    assertEquals("com.acme.TaxCalc", rebased.runtime().programs().get("TAX-CALC"));
    assertEquals(
        "com.acme.prod.TaxCalc", rebased.withProfile("prod").runtime().programs().get("tax-calc"));

    // Round-trip through toToml()
    CblangConfig roundTrip = CblangConfig.parse(cfg.toToml());
    assertEquals("com.acme.TaxCalc", roundTrip.runtime().programs().get("TAX-CALC"));
    assertEquals("com.acme.Audit", roundTrip.withProfile("prod").runtime().programs().get("AUDIT"));

    // Case-insensitive duplicate key within same table fails with line number
    TomlParseException dupEx =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime.programs]
                    SUB-A = "com.acme.SubA"
                    sub-a = "com.acme.SubA2"
                    """));
    assertEquals(3, dupEx.line());

    // Whitespace-padded duplicate key in [runtime.programs] also fails
    TomlParseException wsDupEx =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime.programs]
                    " SUB-A " = "com.acme.SubA"
                    SUB-A = "com.acme.SubA2"
                    """));
    assertEquals(3, wsDupEx.line());

    // Whitespace-padded profile override deduplicates and round-trips through toToml().
    CblangConfig wsOverlay =
        CblangConfig.parse(
            """
            [runtime.programs]
            SUB = "com.acme.BaseSub"

            [profile.prod.runtime.programs]
            " SUB " = "com.acme.ProdSub"
            """);
    CblangConfig mergedWs = wsOverlay.withProfile("prod");
    assertEquals(1, mergedWs.runtime().programs().size());
    assertEquals("com.acme.ProdSub", mergedWs.runtime().programs().get("SUB"));
    CblangConfig reparsedWs = CblangConfig.parse(mergedWs.toToml());
    assertEquals("com.acme.ProdSub", reparsedWs.runtime().programs().get("SUB"));

    // Invalid encoding inside [profile.<name>.runtime] reports the exact line number.
    TomlParseException profEncEx =
        assertThrows(
            TomlParseException.class,
            () ->
                CblangConfig.parse(
                    """
                    [runtime]
                    encoding = "ascii"

                    [profile.zos.runtime]
                    file-backend = "local"
                    encoding = "ebcdic-invalid"
                    """));
    assertEquals(6, profEncEx.line());
    assertTrue(profEncEx.getMessage().contains("Unsupported encoding"));

    // Blank key in [runtime.programs] is rejected in TOML and in RuntimeConfig constructor.
    assertThrows(
        TomlParseException.class,
        () ->
            CblangConfig.parse(
                """
                [runtime.programs]
                "   " = "com.acme.Blank"
                """));
    assertThrows(
        IllegalArgumentException.class,
        () -> new CblangConfig.RuntimeConfig(null, null, Map.of(), Map.of(" ", "com.acme.Blank")));
    Map<String, String> dupFiles = new LinkedHashMap<>();
    dupFiles.put("INFILE", "a.dat");
    dupFiles.put("infile", "b.dat");
    assertThrows(
        IllegalArgumentException.class,
        () -> new CblangConfig.RuntimeConfig(null, null, dupFiles, Map.of()));
  }

  @Test
  void javaConstructedConfigsTrimMapKeysAndRoundTripThroughToml() {
    Map<String, String> copyLibs = new LinkedHashMap<>();
    copyLibs.put(" PAYLIB ", "copy/pay");
    copyLibs.put("   ", "copy/blank");

    Map<String, String> files = new LinkedHashMap<>();
    files.put(" INFILE ", "data/in.dat");
    files.put("  ", "data/blank.dat");

    Map<String, String> programs = new LinkedHashMap<>();
    programs.put(" SUB-A ", "com.acme.SubA");

    Map<String, String> profCopyLibs = new LinkedHashMap<>();
    profCopyLibs.put(" ZLIB ", "copy/z");

    Map<String, String> profFiles = new LinkedHashMap<>();
    profFiles.put(" OUTFILE ", "//DD:OUT");

    Map<String, String> profPrograms = new LinkedHashMap<>();
    profPrograms.put(" SUB-B ", "com.acme.SubB");

    CblangConfig cfg =
        new CblangConfig(
            CblangConfig.ProjectConfig.EMPTY,
            CblangConfig.CompilerConfig.EMPTY,
            new CblangConfig.CopybooksConfig(List.of("copy"), copyLibs),
            CblangConfig.LibrariesConfig.EMPTY,
            new CblangConfig.RuntimeConfig("local", "ascii", files, programs),
            Map.of(
                "zos",
                new CblangConfig.ProfileConfig(
                    null,
                    null,
                    null,
                    null,
                    null,
                    profCopyLibs,
                    null,
                    null,
                    new CblangConfig.RuntimeConfig("jzos", "ibm-1047", profFiles, profPrograms))));

    assertEquals(Map.of("PAYLIB", "copy/pay", "", "copy/blank"), cfg.copybooks().libraries());
    assertEquals(Map.of("INFILE", "data/in.dat", "", "data/blank.dat"), cfg.runtime().files());
    assertEquals(Map.of("SUB-A", "com.acme.SubA"), cfg.runtime().programs());
    assertEquals(Map.of("ZLIB", "copy/z"), cfg.profiles().get("zos").copybookLibraries());
    assertEquals(Map.of("OUTFILE", "//DD:OUT"), cfg.profiles().get("zos").runtime().files());
    assertEquals(Map.of("SUB-B", "com.acme.SubB"), cfg.profiles().get("zos").runtime().programs());
    assertEquals(cfg, CblangConfig.parse(cfg.toToml()));
  }
}
