package dev.cblang.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.cblang.runtime.io.CblConsole;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CblRuntimeContextTest {

  @TempDir Path tempDir;

  @Test
  void resolvesFourTierConfigPrecedenceAndDdNames() throws Exception {
    Path cfgPath = tempDir.resolve("cblang.toml");
    Files.writeString(
        cfgPath,
        """
        [runtime]
        file-backend = "local"

        [runtime.files]
        INFILE = "config/in.dat"
        OUTFILE = "config/out.dat"

        [profile.prod.runtime]
        file-backend = "prod-backend"

        [profile.prod.runtime.files]
        INFILE = "prod/in.dat"
        """,
        StandardCharsets.UTF_8);

    // 1. Base config from working directory
    CblRuntimeContext baseCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of("arg1"), new Properties(), Map.of(), tempDir, null);
    assertEquals("local", baseCtx.fileBackend());
    assertEquals("config/in.dat", baseCtx.resolveFileTarget("INFILE", true));
    assertEquals(List.of("arg1"), baseCtx.commandLineArgs());

    // 2. Profile via env var
    CblRuntimeContext profCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of(),
            new Properties(),
            Map.of("CBLANG_PROFILE", "prod", "DD_OUTFILE", "env/out.dat"),
            tempDir,
            null);
    assertEquals("prod-backend", profCtx.fileBackend());
    assertEquals("prod/in.dat", profCtx.resolveFileTarget("INFILE", true));
    assertEquals("env/out.dat", profCtx.resolveFileTarget("OUTFILE", true));

    // 3. System property overrides env and config
    Properties props = new Properties();
    props.setProperty("cblang.file.backend", "prop-backend");
    props.setProperty("cblang.noConfig", "true");
    CblRuntimeContext noCfgCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of(), props, Map.of("CBLANG_FILE_BACKEND", "env-backend"), tempDir, null);
    assertEquals("prop-backend", noCfgCtx.fileBackend());
    assertEquals("INFILE", noCfgCtx.resolveFileTarget("INFILE", true));

    // 4. Programmatic builder overrides everything
    CblRuntimeContext custom =
        CblRuntimeContext.builder()
            .fileBackend("custom")
            .bindFile("INFILE", "prog/in.dat")
            .env(Map.of("DD_INFILE", "env/in.dat"))
            .console(
                new CblConsole(
                    new ByteArrayInputStream("hello\nworld\n".getBytes(StandardCharsets.UTF_8))))
            .build();
    assertEquals("custom", custom.fileBackend());
    assertEquals("prog/in.dat", custom.resolveFileTarget("INFILE", true));
    assertEquals("hello", custom.console().readLine());
    assertEquals("world", custom.console().readLine());
    assertEquals("", custom.console().readLine());
  }

  @Test
  void rebasesExplicitConfigRelativePathsPreservesLiteralTargetsAndNormalizesHyphenatedDdNames(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws java.io.IOException {
    java.nio.file.Path subDir = java.nio.file.Files.createDirectory(tempDir.resolve("cfg"));
    java.nio.file.Path cfgFile = subDir.resolve("cblang.toml");
    java.nio.file.Files.writeString(
        cfgFile,
        """
        [runtime.files]
        PAYIN = "data/pay.dat"

        [profile.alt.runtime.files]
        PAYIN = "data/alt-pay.dat"
        """,
        java.nio.charset.StandardCharsets.UTF_8);

    java.util.Properties props = new java.util.Properties();
    props.setProperty("cblang.config", cfgFile.toString());
    props.setProperty("cblang.profile", "alt");
    java.util.Map<String, String> env = java.util.Map.of("DD_PAY_IN", "/env/pay_in.dat");

    CblRuntimeContext ctx =
        CblRuntimeContext.resolveFromEnvironment(
            java.util.List.of(), props, env, tempDir.resolve("runner"), null);

    assertEquals(
        subDir.resolve("data/alt-pay.dat").toString(), ctx.resolveFileTarget("PAYIN", true));
    assertEquals("/env/pay_in.dat", ctx.resolveFileTarget("PAY-IN", true));
    assertEquals("PAY-IN", ctx.resolveFileTarget("PAY-IN", false));
    assertEquals("DD_PAY_IN", ctx.resolveFileTarget("DD_PAY_IN", false));

    ctx.setReturnCode(12);
    assertEquals(12, ctx.returnCode());
  }

  @Test
  void throwsWhenProfileRequestedWithoutAnyConfig(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
    java.util.Properties props = new java.util.Properties();
    props.setProperty("cblang.profile", "prod");
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () ->
            CblRuntimeContext.resolveFromEnvironment(
                java.util.List.of(), props, java.util.Map.of(), tempDir, null));
  }
}
