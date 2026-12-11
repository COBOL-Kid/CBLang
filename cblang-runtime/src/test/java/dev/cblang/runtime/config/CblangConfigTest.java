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
}
