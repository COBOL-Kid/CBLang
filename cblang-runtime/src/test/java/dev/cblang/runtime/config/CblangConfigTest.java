package dev.cblang.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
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
}
