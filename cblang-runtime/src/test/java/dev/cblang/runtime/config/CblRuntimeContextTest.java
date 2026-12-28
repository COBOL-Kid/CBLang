package dev.cblang.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;

import dev.cblang.runtime.io.CblConsole;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CblRuntimeContextTest {

  @TempDir Path tempDir;

  static final class DummyOwnerA {}

  static final class DummyOwnerB {}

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

  @ParameterizedTest
  @ValueSource(strings = {" cfg.toml", "cfg.toml "})
  void preservesSpacesInExplicitConfigFilename(String filename) throws IOException {
    Files.writeString(tempDir.resolve("cfg.toml"), "[runtime.files]\nMYFILE = \"wrong.txt\"\n");
    try {
      Files.writeString(
          tempDir.resolve(filename),
          "[runtime.files]\nMYFILE = \"intended.txt\"\n",
          StandardOpenOption.CREATE_NEW,
          StandardOpenOption.WRITE);
    } catch (InvalidPathException | FileSystemException e) {
      if (!filename.endsWith(" ")) {
        throw e;
      }
      abort("Cannot create a distinct config file with a trailing space: " + e);
    }

    Properties props = new Properties();
    props.setProperty("cblang.config", filename);
    CblRuntimeContext ctx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), props, Map.of(), tempDir, null);
    assertEquals("intended.txt", ctx.resolveFileTarget("MYFILE", true));
  }

  @Test
  void blankExplicitConfigFallsBackAndProfileIsStillTrimmed() throws IOException {
    Files.writeString(
        tempDir.resolve("cblang.toml"),
        """
        [runtime.files]
        MYFILE = "base.txt"

        [profile.prod.runtime.files]
        MYFILE = "prod.txt"
        """);
    Properties props = new Properties();
    props.setProperty("cblang.config", " \t ");
    props.setProperty("cblang.profile", " prod ");
    CblRuntimeContext ctx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), props, Map.of(), tempDir, null);
    assertEquals("prod.txt", ctx.resolveFileTarget("MYFILE", true));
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
  void resolvesExplicitConfigAndRelativeTargetsThroughSymlinkParentTraversal(
      @org.junit.jupiter.api.io.TempDir Path workDir) throws IOException {
    Path projDir = Files.createDirectories(workDir.resolve("proj/inc")).getParent();
    Path cfgDir = Files.createDirectory(workDir.resolve("cfg"));
    try {
      Files.createSymbolicLink(workDir.resolve("link"), Path.of("proj/inc"));
      Files.createSymbolicLink(cfgDir.resolve("link"), Path.of("../proj/inc"));
      Files.createSymbolicLink(workDir.resolve("cwd-sym.toml"), Path.of("proj/cfg.toml"));
    } catch (UnsupportedOperationException | IOException | SecurityException e) {
      org.junit.jupiter.api.Assumptions.assumeTrue(
          false, "Symlinks unavailable: " + e.getMessage());
    }

    Files.writeString(
        projDir.resolve("cfg.toml"),
        """
        [runtime.files]
        RESULTFILE = "ok.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        workDir.resolve("cfg.toml"),
        """
        [runtime.files]
        RESULTFILE = "wrong.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        cfgDir.resolve("cfg.toml"),
        """
        [runtime.files]
        RESULTFILE = "link/../report.txt"

        [profile.qa.runtime.files]
        RESULTFILE = "link/../qa-report.txt"
        """,
        StandardCharsets.UTF_8);

    Path projReport = Files.writeString(projDir.resolve("report.txt"), "P", StandardCharsets.UTF_8);
    Path projQa = Files.writeString(projDir.resolve("qa-report.txt"), "Q", StandardCharsets.UTF_8);
    Path projOk = Files.writeString(projDir.resolve("ok.txt"), "O", StandardCharsets.UTF_8);

    // 1. Explicit config traversed through symlink/.. rebases against real config directory.
    Properties linkCfgProps = new Properties();
    linkCfgProps.setProperty("cblang.config", "link/../cfg.toml");
    CblRuntimeContext linkCfgCtx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), linkCfgProps, Map.of(), workDir, null);
    assertTrue(Files.isSameFile(projOk, Path.of(linkCfgCtx.resolveFileTarget("RESULTFILE", true))));

    // 2. Config-relative symlink/.. target (base and profile) is not lexically redirected to cfg/.
    Properties subCfgProps = new Properties();
    subCfgProps.setProperty("cblang.config", "cfg/cfg.toml");
    CblRuntimeContext subCfgCtx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), subCfgProps, Map.of(), workDir, null);
    assertTrue(
        Files.isSameFile(projReport, Path.of(subCfgCtx.resolveFileTarget("RESULTFILE", true))));

    subCfgProps.setProperty("cblang.profile", "qa");
    CblRuntimeContext subQaCtx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), subCfgProps, Map.of(), workDir, null);
    assertTrue(Files.isSameFile(projQa, Path.of(subQaCtx.resolveFileTarget("RESULTFILE", true))));

    // 3. Direct symlink config in CWD preserves CWD location convention.
    Properties symCwdProps = new Properties();
    symCwdProps.setProperty("cblang.config", "cwd-sym.toml");
    CblRuntimeContext symCwdCtx =
        CblRuntimeContext.resolveFromEnvironment(List.of(), symCwdProps, Map.of(), workDir, null);
    assertEquals("ok.txt", symCwdCtx.resolveFileTarget("RESULTFILE", true));
  }

  @Test
  void throwsWhenProfileRequestedWithoutAnyConfig(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
    java.util.Properties props = new java.util.Properties();
    props.setProperty("cblang.profile", "prod");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CblRuntimeContext.resolveFromEnvironment(
                java.util.List.of(), props, java.util.Map.of(), tempDir, null));
  }

  @Test
  void resolvesCodeSourceJarBeforeSharedClassLoaderAndHonorsOverrides() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("empty-work"));
    Path jarA =
        writeOwnerJar(
            tempDir.resolve("progA.jar"),
            DummyOwnerA.class,
            """
            [runtime.files]
            DATAIN = "a-base.txt"

            [profile.pa.runtime.files]
            DATAIN = "a-pa.txt"

            [profile.alt.runtime.files]
            DATAIN = "a-alt.txt"
            """,
            "pa\n",
            "alt");
    Path jarB =
        writeOwnerJar(
            tempDir.resolve("progB.jar"),
            DummyOwnerB.class,
            """
            [runtime.files]
            DATAIN = "b-base.txt"

            [profile.pb.runtime.files]
            DATAIN = "b-pb.txt"
            """,
            null,
            "pb");

    try (URLClassLoader shared =
        new URLClassLoader(
            new URL[] {jarB.toUri().toURL(), jarA.toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> ownerA = Class.forName(DummyOwnerA.class.getName(), false, shared);
      Class<?> ownerB = Class.forName(DummyOwnerB.class.getName(), false, shared);

      // jarB is earlier on the shared URLClassLoader, yet ownerA must load jarA + default-profile
      // 'pa' (taking precedence over jarA's MANIFEST.MF 'alt').
      CblRuntimeContext ctxA =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, ownerA);
      assertEquals("a-pa.txt", ctxA.resolveFileTarget("DATAIN", true));

      // ownerB loads jarB and falls back to MANIFEST.MF CBLang-Default-Profile 'pb'.
      CblRuntimeContext ctxB =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, ownerB);
      assertEquals("b-pb.txt", ctxB.resolveFileTarget("DATAIN", true));

      // -Dcblang.profile overrides embedded default-profile.
      Properties propOverride = new Properties();
      propOverride.setProperty("cblang.profile", "alt");
      CblRuntimeContext ctxProp =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), propOverride, Map.of(), emptyWorkDir, null, ownerA);
      assertEquals("a-alt.txt", ctxProp.resolveFileTarget("DATAIN", true));

      // CBLANG_PROFILE overrides embedded default-profile.
      CblRuntimeContext ctxEnv =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(),
              new Properties(),
              Map.of("CBLANG_PROFILE", "alt"),
              emptyWorkDir,
              null,
              ownerA);
      assertEquals("a-alt.txt", ctxEnv.resolveFileTarget("DATAIN", true));

      // External -Dcblang.config ignores jarA's embedded default-profile 'pa'.
      Path extCfg = tempDir.resolve("ext.toml");
      Files.writeString(
          extCfg,
          """
          [runtime.files]
          DATAIN = "ext-base.txt"
          """,
          StandardCharsets.UTF_8);
      Properties extProps = new Properties();
      extProps.setProperty("cblang.config", extCfg.toString());
      CblRuntimeContext ctxExt =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), extProps, Map.of(), emptyWorkDir, null, ownerA);
      assertEquals(
          tempDir.resolve("ext-base.txt").toString(), ctxExt.resolveFileTarget("DATAIN", true));

      // Local ./cblang.toml ignores jarA's embedded default-profile 'pa'.
      Path cwdDir = Files.createDirectory(tempDir.resolve("cwd-override"));
      Files.writeString(
          cwdDir.resolve("cblang.toml"),
          """
          [runtime.files]
          DATAIN = "cwd-base.txt"
          """,
          StandardCharsets.UTF_8);
      CblRuntimeContext ctxCwd =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), cwdDir, null, ownerA);
      assertEquals("cwd-base.txt", ctxCwd.resolveFileTarget("DATAIN", true));

      // -Dcblang.noConfig=true skips embedded config and default-profile completely.
      Properties noCfgProps = new Properties();
      noCfgProps.setProperty("cblang.noConfig", "true");
      CblRuntimeContext ctxNoCfg =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), noCfgProps, Map.of(), emptyWorkDir, null, ownerA);
      assertEquals("DATAIN", ctxNoCfg.resolveFileTarget("DATAIN", true));
    }

    // Backwards-compatible 0-arg and 1-arg entrypoints remain operational.
    assertEquals("local", CblRuntimeContext.resolveDefault().fileBackend());
    assertEquals(
        List.of("x", "y"),
        CblRuntimeContext.fromMainArgs(new String[] {"x", "y"}).commandLineArgs());
  }

  @Test
  void resolvesExplodedDirectoryCodeSourceWithSpacesAndIsolatesClassLoaderRoots() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("empty-dir-work"));
    Path spacedClasses = Files.createDirectory(tempDir.resolve("spaced classes dir"));
    writeClassFile(spacedClasses, DummyOwnerA.class);
    Path metaCblang = Files.createDirectories(spacedClasses.resolve("META-INF/cblang"));
    Files.writeString(
        metaCblang.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "dir-base.txt"

        [profile.qa.runtime.files]
        DATAIN = "dir-qa.txt"

        [profile.dev.runtime.files]
        DATAIN = "dir-dev.txt"
        """,
        StandardCharsets.UTF_8);
    Manifest mf = new Manifest();
    mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    mf.getMainAttributes().putValue(CblRuntimeContext.MANIFEST_DEFAULT_PROFILE_ATTRIBUTE, "qa");
    try (OutputStream out = Files.newOutputStream(spacedClasses.resolve("META-INF/MANIFEST.MF"))) {
      mf.write(out);
    }

    try (URLClassLoader dirLoader =
        new URLClassLoader(
            new URL[] {spacedClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
      Class<?> dirOwner = Class.forName(DummyOwnerA.class.getName(), false, dirLoader);
      CblRuntimeContext fromManifest =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, dirOwner);
      assertEquals("dir-qa.txt", fromManifest.resolveFileTarget("DATAIN", true));

      // default-profile resource takes precedence over MANIFEST.MF in the same directory root.
      Files.writeString(metaCblang.resolve("default-profile"), "dev\n", StandardCharsets.UTF_8);
      CblRuntimeContext fromResource =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, dirOwner);
      assertEquals("dir-dev.txt", fromResource.resolveFileTarget("DATAIN", true));
    }

    // ClassLoader fallback must read default-profile strictly from the same JAR as cblang.toml.
    Path strayProfileJar =
        writeOwnerJar(tempDir.resolve("stray.jar"), null, null, "stray", "stray");
    Path baseOnlyJar =
        writeOwnerJar(
            tempDir.resolve("base-only.jar"),
            null,
            """
            [runtime.files]
            DATAIN = "fallback-base.txt"
            """,
            null,
            null);
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader tccl =
        new URLClassLoader(
            new URL[] {strayProfileJar.toUri().toURL(), baseOnlyJar.toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(tccl);
      CblRuntimeContext fallbackCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("fallback-base.txt", fallbackCtx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void propagatesErrorsForCorruptEmbeddedTomlAndUnknownEmbeddedDefaultProfile() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("err-work"));
    Path corruptJar =
        writeOwnerJar(
            tempDir.resolve("corrupt.jar"), DummyOwnerA.class, "[runtime\nbroken = ", null, null);
    Path unknownProfileJar =
        writeOwnerJar(
            tempDir.resolve("unknown-prof.jar"),
            DummyOwnerB.class,
            """
            [runtime.files]
            DATAIN = "base.txt"
            """,
            "nonexistent",
            null);

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {corruptJar.toUri().toURL(), unknownProfileJar.toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> corruptOwner = Class.forName(DummyOwnerA.class.getName(), false, loader);
      Class<?> unknownOwner = Class.forName(DummyOwnerB.class.getName(), false, loader);

      assertThrows(
          TomlParseException.class,
          () ->
              CblRuntimeContext.resolveFromEnvironment(
                  List.of(), new Properties(), Map.of(), emptyWorkDir, null, corruptOwner));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              CblRuntimeContext.resolveFromEnvironment(
                  List.of(), new Properties(), Map.of(), emptyWorkDir, null, unknownOwner));
    }
  }

  @Test
  void loadsClasspathConfigFromCustomUrlStreamHandlerWithoutCrashing() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("custom-proto-work"));
    byte[] tomlBytes =
        """
        [runtime.files]
        DATAIN = "custom-mem.txt"
        """
            .getBytes(StandardCharsets.UTF_8);
    URLStreamHandler memHandler =
        new URLStreamHandler() {
          @Override
          protected URLConnection openConnection(URL url) {
            return new URLConnection(url) {
              @Override
              public void connect() {}

              @Override
              public InputStream getInputStream() throws IOException {
                if (("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE).equals(url.getPath())) {
                  return new ByteArrayInputStream(tomlBytes);
                }
                throw new FileNotFoundException(url.toExternalForm());
              }
            };
          }
        };
    URL memTomlUrl =
        URL.of(URI.create("mem://host/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE), memHandler);
    ClassLoader memLoader =
        new ClassLoader(ClassLoader.getPlatformClassLoader()) {
          @Override
          public URL getResource(String name) {
            return CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE.equals(name) ? memTomlUrl : null;
          }
        };

    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try {
      Thread.currentThread().setContextClassLoader(memLoader);
      CblRuntimeContext ctx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("custom-mem.txt", ctx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void loadsCustomProtocolSiblingsAndHandlesMissingJrtSiblingsAndStreamErrors() throws Exception {
    // R1: absent jrt: siblings must return null rather than crashing on JavaRuntimeURLConnection.
    URL jrtTomlUrl =
        URI.create("jrt:/java.base/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE).toURL();
    assertNull(CblRuntimeContext.readOptionalProfileUrl(jrtTomlUrl));
    assertNull(CblRuntimeContext.readOptionalManifestProfileUrl(jrtTomlUrl));

    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("custom-sibling-work"));
    byte[] tomlBytes =
        """
        [runtime.files]
        DATAIN = "mem-base.txt"

        [profile.prof.runtime.files]
        DATAIN = "mem-prof.txt"

        [profile.mf.runtime.files]
        DATAIN = "mem-mf.txt"
        """
            .getBytes(StandardCharsets.UTF_8);

    Manifest mf = new Manifest();
    mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    mf.getMainAttributes().putValue(CblRuntimeContext.MANIFEST_DEFAULT_PROFILE_ATTRIBUTE, "mf");
    ByteArrayOutputStream mfOut = new ByteArrayOutputStream();
    mf.write(mfOut);
    byte[] mfBytes = mfOut.toByteArray();

    // R2 positive: custom URLStreamHandler with unencoded space in base path loads default-profile.
    Map<String, byte[]> profResources = new LinkedHashMap<>();
    profResources.put("/sub dir/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, tomlBytes);
    profResources.put(
        "/sub dir/" + CblRuntimeContext.CLASSPATH_DEFAULT_PROFILE_RESOURCE,
        "prof\n".getBytes(StandardCharsets.UTF_8));
    profResources.put("/sub dir/META-INF/MANIFEST.MF", mfBytes);
    URLStreamHandler profileHandler = memResourceHandler(profResources);
    URL profTomlUrl =
        memUrl("/sub dir/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, profileHandler);
    assertEquals(
        "mem-prof.txt",
        resolveWithCustomConfigUrl(profTomlUrl, emptyWorkDir).resolveFileTarget("DATAIN", true));

    // R2 positive fallback: absent default-profile falls back to MANIFEST.MF on custom handler.
    Map<String, byte[]> mfResources = new LinkedHashMap<>();
    mfResources.put("/sub dir/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, tomlBytes);
    mfResources.put("/sub dir/META-INF/MANIFEST.MF", mfBytes);
    URLStreamHandler manifestHandler = memResourceHandler(mfResources);
    URL mfTomlUrl =
        memUrl("/sub dir/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, manifestHandler);
    assertEquals(
        "mem-mf.txt",
        resolveWithCustomConfigUrl(mfTomlUrl, emptyWorkDir).resolveFileTarget("DATAIN", true));

    // R1 negative: corrupt cblang.toml still throws TomlParseException; genuine I/O errors throw
    // UncheckedIOException.
    byte[] corruptBytes = "[runtime\nbroken = ".getBytes(StandardCharsets.UTF_8);
    URLStreamHandler corruptHandler =
        memResourceHandler(Map.of("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, corruptBytes));
    URL corruptUrl = memUrl("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, corruptHandler);
    assertThrows(
        TomlParseException.class, () -> resolveWithCustomConfigUrl(corruptUrl, emptyWorkDir));

    URLStreamHandler failingTomlHandler =
        new URLStreamHandler() {
          @Override
          protected URLConnection openConnection(URL url) {
            return new URLConnection(url) {
              @Override
              public void connect() {}

              @Override
              public InputStream getInputStream() throws IOException {
                throw new IOException("simulated stream failure");
              }
            };
          }
        };
    URL failingUrl = memUrl("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, failingTomlHandler);
    assertThrows(
        UncheckedIOException.class, () -> resolveWithCustomConfigUrl(failingUrl, emptyWorkDir));

    URLStreamHandler failingProfileHandler =
        new URLStreamHandler() {
          @Override
          protected URLConnection openConnection(URL url) {
            return new URLConnection(url) {
              @Override
              public void connect() {}

              @Override
              public InputStream getInputStream() throws IOException {
                if (("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE).equals(url.getPath())) {
                  return new ByteArrayInputStream(tomlBytes);
                }
                if (("/" + CblRuntimeContext.CLASSPATH_DEFAULT_PROFILE_RESOURCE)
                    .equals(url.getPath())) {
                  throw new IOException("simulated sibling failure");
                }
                throw new FileNotFoundException(url.toExternalForm());
              }
            };
          }
        };
    URL failingProfileUrl =
        memUrl("/" + CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE, failingProfileHandler);
    assertThrows(
        UncheckedIOException.class,
        () -> resolveWithCustomConfigUrl(failingProfileUrl, emptyWorkDir));
  }

  @SuppressWarnings("deprecation")
  private static URL memUrl(String path, URLStreamHandler handler) throws MalformedURLException {
    return new URL("mem", "host", -1, path, handler);
  }

  private static URLStreamHandler memResourceHandler(Map<String, byte[]> resources) {
    return new URLStreamHandler() {
      @Override
      protected URLConnection openConnection(URL url) {
        return new URLConnection(url) {
          @Override
          public void connect() {}

          @Override
          public InputStream getInputStream() throws IOException {
            byte[] data = resources.get(url.getPath());
            if (data == null) {
              throw new FileNotFoundException(url.toExternalForm());
            }
            return new ByteArrayInputStream(data);
          }
        };
      }
    };
  }

  private static CblRuntimeContext resolveWithCustomConfigUrl(URL tomlUrl, Path workDir) {
    ClassLoader loader =
        new ClassLoader(ClassLoader.getPlatformClassLoader()) {
          @Override
          public URL getResource(String name) {
            return CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE.equals(name) ? tomlUrl : null;
          }
        };
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try {
      Thread.currentThread().setContextClassLoader(loader);
      return CblRuntimeContext.resolveFromEnvironment(
          List.of(), new Properties(), Map.of(), workDir, null, null);
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void handlesUnencodedRawSpaceFileUrlsAndPreservesEncodedLiteralPercent20Paths() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("unenc-work"));

    // (a) Two-JAR CodeSource isolation with raw-space file: URLs (UnencB.jar before UnencA.jar).
    Path unencDirA = Files.createDirectory(tempDir.resolve("unenc dir a"));
    Path unencDirB = Files.createDirectory(tempDir.resolve("unenc dir b"));
    Path unencJarA =
        writeOwnerJar(
            unencDirA.resolve("UnencA.jar"),
            DummyOwnerA.class,
            """
            [runtime.files]
            DATAIN = "unenc-a-base.txt"

            [profile.pa.runtime.files]
            DATAIN = "unenc-a-pa.txt"
            """,
            "pa\n",
            null);
    Path unencJarB =
        writeOwnerJar(
            unencDirB.resolve("UnencB.jar"),
            DummyOwnerB.class,
            """
            [runtime.files]
            DATAIN = "unenc-b-base.txt"

            [profile.pb.runtime.files]
            DATAIN = "unenc-b-pb.txt"
            """,
            "pb\n",
            null);
    try (URLClassLoader rawSpaceJars =
        new URLClassLoader(
            new URL[] {unencodedFileUrl(unencJarB), unencodedFileUrl(unencJarA)},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> ownerA = Class.forName(DummyOwnerA.class.getName(), false, rawSpaceJars);
      Class<?> ownerB = Class.forName(DummyOwnerB.class.getName(), false, rawSpaceJars);

      CblRuntimeContext ctxA =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, ownerA);
      assertEquals("unenc-a-pa.txt", ctxA.resolveFileTarget("DATAIN", true));

      CblRuntimeContext ctxB =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, ownerB);
      assertEquals("unenc-b-pb.txt", ctxB.resolveFileTarget("DATAIN", true));
    }

    // (b) Exploded directory with raw-space file: URL + default-profile (both CodeSource & TCCL).
    Path explodedUnenc = Files.createDirectory(tempDir.resolve("exploded unencoded spaces"));
    writeClassFile(explodedUnenc, DummyOwnerA.class);
    Path explodedMeta = Files.createDirectories(explodedUnenc.resolve("META-INF/cblang"));
    Files.writeString(
        explodedMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "unenc-dir-base.txt"

        [profile.fileprof.runtime.files]
        DATAIN = "unenc-dir-fileprof.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        explodedMeta.resolve("default-profile"), "fileprof\n", StandardCharsets.UTF_8);
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader rawSpaceDir =
        new URLClassLoader(
            new URL[] {unencodedFileUrl(explodedUnenc)}, ClassLoader.getPlatformClassLoader())) {
      Class<?> dirOwner = Class.forName(DummyOwnerA.class.getName(), false, rawSpaceDir);
      CblRuntimeContext fromCodeSource =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, dirOwner);
      assertEquals("unenc-dir-fileprof.txt", fromCodeSource.resolveFileTarget("DATAIN", true));

      Thread.currentThread().setContextClassLoader(rawSpaceDir);
      CblRuntimeContext fromTccl =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("unenc-dir-fileprof.txt", fromTccl.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // (c) TCCL JAR with raw-space file: URL + MANIFEST.MF CBLang-Default-Profile.
    Path spaceJarDir = Files.createDirectory(tempDir.resolve("space jar dir"));
    Path spJar =
        writeOwnerJar(
            spaceJarDir.resolve("sp.jar"),
            null,
            """
            [runtime.files]
            DATAIN = "sp-base.txt"

            [profile.qa.runtime.files]
            DATAIN = "sp-qa.txt"
            """,
            null,
            "qa");
    try (URLClassLoader tcclJar =
        new URLClassLoader(
            new URL[] {unencodedFileUrl(spJar)}, ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(tcclJar);
      CblRuntimeContext fromTcclJar =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("sp-qa.txt", fromTcclJar.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // (d) Properly encoded literal %20 directory ("dir%20lit") must NOT be double-decoded.
    Path litDir = Files.createDirectory(tempDir.resolve("dir%20lit"));
    writeClassFile(litDir, DummyOwnerA.class);
    Path litMeta = Files.createDirectories(litDir.resolve("META-INF/cblang"));
    Files.writeString(
        litMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "lit-base.txt"

        [profile.lit.runtime.files]
        DATAIN = "lit-dir.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(litMeta.resolve("default-profile"), "lit\n", StandardCharsets.UTF_8);
    Path litJar =
        writeOwnerJar(
            litDir.resolve("lit.jar"),
            DummyOwnerB.class,
            """
            [runtime.files]
            DATAIN = "lit-jar-base.txt"

            [profile.litjar.runtime.files]
            DATAIN = "lit-jar.txt"
            """,
            "litjar\n",
            null);
    try (URLClassLoader litLoader =
        new URLClassLoader(
            new URL[] {litDir.toUri().toURL(), litJar.toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> litDirOwner = Class.forName(DummyOwnerA.class.getName(), false, litLoader);
      Class<?> litJarOwner = Class.forName(DummyOwnerB.class.getName(), false, litLoader);

      CblRuntimeContext litDirCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, litDirOwner);
      assertEquals("lit-dir.txt", litDirCtx.resolveFileTarget("DATAIN", true));

      CblRuntimeContext litJarCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, litJarOwner);
      assertEquals("lit-jar.txt", litJarCtx.resolveFileTarget("DATAIN", true));
    }
  }

  @Test
  void handlesRfc8089LocalhostFileUrlsWithoutBreakingCodeSourceIsolation() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("lh-work"));
    Path decoyJar =
        writeOwnerJar(
            tempDir.resolve("decoy.jar"),
            null,
            """
            [runtime.files]
            DATAIN = "decoy.txt"
            """,
            null,
            null);

    // (a) Encoded file://localhost/... JAR CodeSource isolation + literal %20 directory with live
    // space-decoded decoy ("jar lit/Lit.jar") proving zero double-decoding.
    Path lhJarDir = Files.createDirectory(tempDir.resolve("lh jar dir"));
    Path lhJar =
        writeOwnerJar(
            lhJarDir.resolve("Lh.jar"),
            DummyOwnerA.class,
            """
            [runtime.files]
            DATAIN = "lh-jar-base.txt"

            [profile.lh.runtime.files]
            DATAIN = "lh-jar-prof.txt"
            """,
            "lh\n",
            null);
    Path litPct20Dir = Files.createDirectory(tempDir.resolve("jar%20lit"));
    Path litPct20Jar =
        writeOwnerJar(
            litPct20Dir.resolve("Lit.jar"),
            DummyOwnerB.class,
            """
            [runtime.files]
            DATAIN = "lit-pct20-base.txt"

            [profile.lit.runtime.files]
            DATAIN = "lit-pct20-jar.txt"
            """,
            "lit\n",
            null);
    Path liveSpaceDecoyDir = Files.createDirectory(tempDir.resolve("jar lit"));
    writeOwnerJar(
        liveSpaceDecoyDir.resolve("Lit.jar"),
        DummyOwnerB.class,
        """
        [runtime.files]
        DATAIN = "wrong-decoded-space-decoy.txt"
        """,
        null,
        null);

    try (URLClassLoader encJarLoader =
        new URLClassLoader(
            new URL[] {
              decoyJar.toUri().toURL(),
              encodedHostFileUrl("localhost", lhJar, false),
              encodedHostFileUrl("localhost", litPct20Jar, false)
            },
            ClassLoader.getPlatformClassLoader())) {
      Class<?> lhOwner = Class.forName(DummyOwnerA.class.getName(), false, encJarLoader);
      Class<?> litOwner = Class.forName(DummyOwnerB.class.getName(), false, encJarLoader);

      CblRuntimeContext lhCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, lhOwner);
      assertEquals("lh-jar-prof.txt", lhCtx.resolveFileTarget("DATAIN", true));

      CblRuntimeContext litCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, litOwner);
      assertEquals("lit-pct20-jar.txt", litCtx.resolveFileTarget("DATAIN", true));
    }

    // (b) Encoded file://LOCALHOST/... (case-insensitive) exploded directory CodeSource isolation.
    Path lhExplodedDir = Files.createDirectory(tempDir.resolve("lh dir"));
    writeClassFile(lhExplodedDir, DummyOwnerA.class);
    Path lhDirMeta = Files.createDirectories(lhExplodedDir.resolve("META-INF/cblang"));
    Files.writeString(
        lhDirMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "lh-dir-base.txt"

        [profile.dirprof.runtime.files]
        DATAIN = "lh-dir-prof.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(lhDirMeta.resolve("default-profile"), "dirprof\n", StandardCharsets.UTF_8);
    try (URLClassLoader upperDirLoader =
        new URLClassLoader(
            new URL[] {
              decoyJar.toUri().toURL(), encodedHostFileUrl("LOCALHOST", lhExplodedDir, true)
            },
            ClassLoader.getPlatformClassLoader())) {
      Class<?> dirOwner = Class.forName(DummyOwnerA.class.getName(), false, upperDirLoader);
      CblRuntimeContext dirCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, dirOwner);
      assertEquals("lh-dir-prof.txt", dirCtx.resolveFileTarget("DATAIN", true));
    }

    // (c) Raw-space file://localhost/... JAR & exploded dir via CodeSource and TCCL.
    Path rawJarDir = Files.createDirectory(tempDir.resolve("lh raw jar dir"));
    Path rawLhJar =
        writeOwnerJar(
            rawJarDir.resolve("RawLh.jar"),
            DummyOwnerA.class,
            """
            [runtime.files]
            DATAIN = "raw-lh-base.txt"

            [profile.rawmf.runtime.files]
            DATAIN = "raw-lh-mf.txt"
            """,
            null,
            "rawmf");
    Path rawExplodedDir = Files.createDirectory(tempDir.resolve("lh raw dir"));
    writeClassFile(rawExplodedDir, DummyOwnerB.class);
    Path rawDirMeta = Files.createDirectories(rawExplodedDir.resolve("META-INF/cblang"));
    Files.writeString(
        rawDirMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "raw-dir-base.txt"

        [profile.rawdir.runtime.files]
        DATAIN = "raw-dir-prof.txt"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(rawDirMeta.resolve("default-profile"), "rawdir\n", StandardCharsets.UTF_8);

    try (URLClassLoader rawCsLoader =
        new URLClassLoader(
            new URL[] {
              decoyJar.toUri().toURL(),
              rawLocalhostFileUrl(rawLhJar, false),
              rawLocalhostFileUrl(rawExplodedDir, true)
            },
            ClassLoader.getPlatformClassLoader())) {
      Class<?> rawJarOwner = Class.forName(DummyOwnerA.class.getName(), false, rawCsLoader);
      Class<?> rawDirOwner = Class.forName(DummyOwnerB.class.getName(), false, rawCsLoader);

      CblRuntimeContext rawJarCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, rawJarOwner);
      assertEquals("raw-lh-mf.txt", rawJarCtx.resolveFileTarget("DATAIN", true));

      CblRuntimeContext rawDirCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, rawDirOwner);
      assertEquals("raw-dir-prof.txt", rawDirCtx.resolveFileTarget("DATAIN", true));
    }

    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader rawTcclJar =
        new URLClassLoader(
            new URL[] {rawLocalhostFileUrl(rawLhJar, false)},
            ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(rawTcclJar);
      CblRuntimeContext tcclJarCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("raw-lh-mf.txt", tcclJarCtx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    try (URLClassLoader rawTcclDir =
        new URLClassLoader(
            new URL[] {rawLocalhostFileUrl(rawExplodedDir, true)},
            ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(rawTcclDir);
      CblRuntimeContext tcclDirCtx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, null);
      assertEquals("raw-dir-prof.txt", tcclDirCtx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // (d) Non-localhost authority (file://otherhost/..., both encoded and raw-space) and
    // port-qualified localhost (file://localhost:8080/...) must NOT be stripped to the local
    // filesystem.
    Path localTargetJar =
        writeOwnerJar(
            tempDir.resolve("remote-authority-guard.jar"),
            DummyOwnerA.class,
            """
            [runtime.files]
            DATAIN = "should-not-load.txt"
            """,
            null,
            null);
    URL otherHostUrl = encodedHostFileUrl("otherhost", localTargetJar, false);
    URL rawOtherHostUrl = rawHostFileUrl("otherhost", rawLhJar, false);
    URL portLocalhostUrl =
        new URI(
                "file",
                null,
                "localhost",
                8080,
                localTargetJar.toAbsolutePath().toUri().getPath(),
                null,
                null)
            .toURL();
    Class<?> otherHostOwner = defineClassWithCodeSource(DummyOwnerA.class, otherHostUrl);
    Class<?> rawOtherHostOwner = defineClassWithCodeSource(DummyOwnerA.class, rawOtherHostUrl);
    Class<?> portLocalhostOwner = defineClassWithCodeSource(DummyOwnerA.class, portLocalhostUrl);

    CblRuntimeContext otherHostCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of(), new Properties(), Map.of(), emptyWorkDir, null, otherHostOwner);
    assertEquals("DATAIN", otherHostCtx.resolveFileTarget("DATAIN", true));

    CblRuntimeContext rawOtherHostCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of(), new Properties(), Map.of(), emptyWorkDir, null, rawOtherHostOwner);
    assertEquals("DATAIN", rawOtherHostCtx.resolveFileTarget("DATAIN", true));

    CblRuntimeContext portLocalhostCtx =
        CblRuntimeContext.resolveFromEnvironment(
            List.of(), new Properties(), Map.of(), emptyWorkDir, null, portLocalhostOwner);
    assertEquals("DATAIN", portLocalhostCtx.resolveFileTarget("DATAIN", true));
  }

  private static URL encodedHostFileUrl(String host, Path path, boolean directory)
      throws Exception {
    String uriPath = path.toAbsolutePath().toUri().getPath();
    if (directory && !uriPath.endsWith("/")) {
      uriPath = uriPath + "/";
    }
    return new URI("file", host, uriPath, null).toURL();
  }

  private static URL rawLocalhostFileUrl(Path path, boolean directory)
      throws MalformedURLException {
    return rawHostFileUrl("localhost", path, directory);
  }

  @SuppressWarnings("deprecation")
  private static URL rawHostFileUrl(String host, Path path, boolean directory)
      throws MalformedURLException {
    String rawPath = path.toAbsolutePath().toString().replace('\\', '/');
    if (!rawPath.startsWith("/")) {
      rawPath = "/" + rawPath;
    }
    if (directory && !rawPath.endsWith("/")) {
      rawPath = rawPath + "/";
    }
    return new URL("file", host, rawPath);
  }

  private static Class<?> defineClassWithCodeSource(Class<?> template, URL codeSourceUrl)
      throws IOException {
    byte[] bytes = readClassBytes(template);
    ProtectionDomain pd =
        new ProtectionDomain(new CodeSource(codeSourceUrl, (Certificate[]) null), null);
    var isolated =
        new ClassLoader(ClassLoader.getPlatformClassLoader()) {
          Class<?> load() {
            return defineClass(template.getName(), bytes, 0, bytes.length, pd);
          }
        };
    return isolated.load();
  }

  @SuppressWarnings("deprecation")
  private static URL unencodedFileUrl(Path path) throws MalformedURLException {
    return path.toFile().toURL();
  }

  private static Path writeOwnerJar(
      Path jarPath,
      Class<?> ownerClass,
      String configToml,
      String defaultProfileResource,
      String manifestDefaultProfile)
      throws IOException {
    Manifest mf = new Manifest();
    mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (manifestDefaultProfile != null) {
      mf.getMainAttributes()
          .putValue(CblRuntimeContext.MANIFEST_DEFAULT_PROFILE_ATTRIBUTE, manifestDefaultProfile);
    }
    try (OutputStream fileOut = Files.newOutputStream(jarPath);
        JarOutputStream jarOut = new JarOutputStream(fileOut, mf)) {
      if (ownerClass != null) {
        String classEntry = ownerClass.getName().replace('.', '/') + ".class";
        jarOut.putNextEntry(new JarEntry(classEntry));
        jarOut.write(readClassBytes(ownerClass));
        jarOut.closeEntry();
      }
      if (configToml != null) {
        jarOut.putNextEntry(new JarEntry(CblRuntimeContext.CLASSPATH_CONFIG_RESOURCE));
        jarOut.write(configToml.getBytes(StandardCharsets.UTF_8));
        jarOut.closeEntry();
      }
      if (defaultProfileResource != null) {
        jarOut.putNextEntry(new JarEntry(CblRuntimeContext.CLASSPATH_DEFAULT_PROFILE_RESOURCE));
        jarOut.write(defaultProfileResource.getBytes(StandardCharsets.UTF_8));
        jarOut.closeEntry();
      }
    }
    return jarPath;
  }

  @Test
  void isolatesPackagedJarWithoutEmbeddedConfigAndPrioritizesOwnerClassLoader() throws Exception {
    Path emptyWorkDir = Files.createDirectory(tempDir.resolve("iso-work"));
    Path ownerJarWithoutConfig =
        writeOwnerJar(tempDir.resolve("owner-no-cfg.jar"), DummyOwnerA.class, null, null, null);
    Path otherJarWithConfig =
        writeOwnerJar(
            tempDir.resolve("other-with-cfg.jar"),
            null,
            """
            [runtime.files]
            DATAIN = "leaked-from-other.txt"
            """,
            null,
            null);

    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {ownerJarWithoutConfig.toUri().toURL(), otherJarWithConfig.toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);
      Class<?> isolatedOwner = Class.forName(DummyOwnerA.class.getName(), false, loader);
      CblRuntimeContext ctx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, isolatedOwner);
      assertEquals("DATAIN", ctx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // Unpacked directory owner class prioritizes ownerClass.getClassLoader() ahead of TCCL.
    Path ownerDir = Files.createDirectory(tempDir.resolve("owner-dir"));
    writeClassFile(ownerDir, DummyOwnerB.class);
    Path ownerMeta = Files.createDirectories(ownerDir.resolve("META-INF/cblang"));
    Files.writeString(
        ownerMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "from-owner-loader.txt"
        """,
        StandardCharsets.UTF_8);
    Path tcclDir = Files.createDirectory(tempDir.resolve("tccl-dir"));
    Path tcclMeta = Files.createDirectories(tcclDir.resolve("META-INF/cblang"));
    Files.writeString(
        tcclMeta.resolve("cblang.toml"),
        """
        [runtime.files]
        DATAIN = "from-tccl.txt"
        """,
        StandardCharsets.UTF_8);
    try (URLClassLoader ownerLoader =
            new URLClassLoader(
                new URL[] {ownerDir.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
        URLClassLoader tcclLoader =
            new URLClassLoader(
                new URL[] {tcclDir.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
      Thread.currentThread().setContextClassLoader(tcclLoader);
      Class<?> dirOwner = Class.forName(DummyOwnerB.class.getName(), false, ownerLoader);
      CblRuntimeContext ctx =
          CblRuntimeContext.resolveFromEnvironment(
              List.of(), new Properties(), Map.of(), emptyWorkDir, null, dirOwner);
      assertEquals("from-owner-loader.txt", ctx.resolveFileTarget("DATAIN", true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // Whitespace-only DD env/config bindings fall through; Builder case-variant & multi-config
    // work.
    CblangConfig cfg1 =
        CblangConfig.parse(
            """
            [runtime]
            file-backend = "first"
            [runtime.files]
            OUTFILE = "   "
            DATA = "from-cfg1.dat"
            """);
    CblangConfig cfg2 =
        CblangConfig.parse(
            """
            [runtime]
            file-backend = "second"
            [runtime.files]
            data = "from-cfg2.dat"
            """);
    CblRuntimeContext built =
        CblRuntimeContext.builder()
            .config(cfg1)
            .config(cfg2)
            .env(Map.of("DD_OUTFILE", "   "))
            .bindFile("INFILE", "old.dat")
            .bindFile("infile", "new.dat")
            .build();
    assertEquals("second", built.fileBackend());
    assertEquals("OUTFILE", built.resolveFileTarget("OUTFILE", true));
    assertEquals("new.dat", built.resolveFileTarget("INFILE", true));
    assertEquals("from-cfg2.dat", built.resolveFileTarget("DATA", true));
    org.junit.jupiter.api.Assertions.assertThrows(
        NullPointerException.class, () -> CblRuntimeContext.builder().bindFile(null, "x"));
  }

  @Test
  void resolveFileTargetTrimsNonDdTargetsAndResolvesDdNames() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().bindFile("INFILE", "bound.dat").build();
    assertEquals("report.dat", ctx.resolveFileTarget(" report.dat", false));
    assertEquals("report.dat", ctx.resolveFileTarget("report.dat ", false));
    assertEquals("report.dat", ctx.resolveFileTarget("  report.dat  ", false));
    assertEquals("", ctx.resolveFileTarget("   ", false));
    assertEquals("", ctx.resolveFileTarget("", false));
    assertNull(ctx.resolveFileTarget(null, false));
    assertEquals("bound.dat", ctx.resolveFileTarget(" INFILE ", true));
    assertEquals("UNBOUND", ctx.resolveFileTarget(" UNBOUND ", true));
    assertEquals("", ctx.resolveFileTarget("   ", true));
  }

  private static void writeClassFile(Path classesRoot, Class<?> ownerClass) throws IOException {
    String rel = ownerClass.getName().replace('.', '/') + ".class";
    Path target = classesRoot.resolve(rel);
    Files.createDirectories(target.getParent());
    Files.write(target, readClassBytes(ownerClass));
  }

  private static byte[] readClassBytes(Class<?> clazz) throws IOException {
    String res = "/" + clazz.getName().replace('.', '/') + ".class";
    try (InputStream in = clazz.getResourceAsStream(res)) {
      if (in == null) {
        throw new IOException("Class resource not found: " + res);
      }
      return in.readAllBytes();
    }
  }

  @Test
  void resolvesEncodingAcrossAllFourTiersAndRejectsInvalidNames() throws IOException {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [runtime]
            encoding = "ibm-037"
            """);

    // Default -> ASCII
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.ASCII,
        CblRuntimeContext.resolveFromEnvironment(
                List.of(), new java.util.Properties(), Map.of(), null, null)
            .encoding());

    // Config -> IBM_037
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_037,
        CblRuntimeContext.builder().config(cfg).build().encoding());

    // Builder override > config
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_1047,
        CblRuntimeContext.builder()
            .config(cfg)
            .encoding(dev.cblang.runtime.data.CblEncoding.IBM_1047)
            .build()
            .encoding());

    // Env overrides default
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_037,
        CblRuntimeContext.resolveFromEnvironment(
                List.of(),
                new java.util.Properties(),
                Map.of("CBLANG_ENCODING", "cp037"),
                null,
                null)
            .encoding());

    // System property overrides env
    java.util.Properties props = new java.util.Properties();
    props.setProperty("cblang.encoding", "cp1047");
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_1047,
        CblRuntimeContext.resolveFromEnvironment(
                List.of(), props, Map.of("CBLANG_ENCODING", "cp037"), null, null)
            .encoding());

    // Config file loaded from working directory resolves to IBM_037.
    Path cfgDir = Files.createTempDirectory(tempDir, "enc-prec-");
    Files.writeString(cfgDir.resolve("cblang.toml"), "[runtime]\nencoding = \"ibm-037\"\n");
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_037,
        CblRuntimeContext.resolveFromEnvironment(
                List.of(), new java.util.Properties(), Map.of(), cfgDir, null)
            .encoding());

    // Env overrides config (IBM_037 -> IBM_1047)
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.IBM_1047,
        CblRuntimeContext.resolveFromEnvironment(
                List.of(),
                new java.util.Properties(),
                Map.of("CBLANG_ENCODING", "cp1047"),
                cfgDir,
                null)
            .encoding());

    // System property overrides config (IBM_037 -> ASCII)
    java.util.Properties asciiProps = new java.util.Properties();
    asciiProps.setProperty("cblang.encoding", "ascii");
    assertEquals(
        dev.cblang.runtime.data.CblEncoding.ASCII,
        CblRuntimeContext.resolveFromEnvironment(List.of(), asciiProps, Map.of(), cfgDir, null)
            .encoding());

    // Invalid encoding rejected cleanly
    java.util.Properties badProps = new java.util.Properties();
    badProps.setProperty("cblang.encoding", "no-such-cp");
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> CblRuntimeContext.resolveFromEnvironment(List.of(), badProps, Map.of(), null, null));
  }

  @Test
  void builderConfigChainingDeduplicatesTrimmedProgramKeys() {
    CblangConfig base =
        new CblangConfig(
            CblangConfig.ProjectConfig.EMPTY,
            CblangConfig.CompilerConfig.EMPTY,
            CblangConfig.CopybooksConfig.EMPTY,
            CblangConfig.LibrariesConfig.EMPTY,
            new CblangConfig.RuntimeConfig(
                "local", "ibm-1047", Map.of(), Map.of("SUB", "com.acme.Base")),
            Map.of());
    CblangConfig override =
        new CblangConfig(
            CblangConfig.ProjectConfig.EMPTY,
            CblangConfig.CompilerConfig.EMPTY,
            CblangConfig.CopybooksConfig.EMPTY,
            CblangConfig.LibrariesConfig.EMPTY,
            new CblangConfig.RuntimeConfig(
                null, null, Map.of(), Map.of(" sub ", "com.acme.Override")),
            Map.of());
    CblRuntimeContext ctx = CblRuntimeContext.builder().config(base).config(override).build();
    assertEquals(1, ctx.configuredPrograms().size());
    assertEquals("com.acme.Override", ctx.configuredPrograms().get("sub"));
    assertEquals("local", ctx.fileBackend());
    assertEquals(dev.cblang.runtime.data.CblEncoding.IBM_1047, ctx.encoding());
  }

  @Test
  void builderBlankFileBackendPreservesConfigBackendAndNormalizesMapKeys() {
    CblangConfig cfg =
        CblangConfig.parse(
            """
            [runtime]
            file-backend = "jzos"
            [runtime.files]
            INFILE = "cfg/in.dat"
            [profile.qa.runtime.files]
            infile = "qa/in.dat"
            """);

    CblRuntimeContext preserved =
        CblRuntimeContext.builder().config(cfg).fileBackend("   ").build();
    assertEquals("jzos", preserved.fileBackend());

    CblRuntimeContext overridden =
        CblRuntimeContext.builder().config(cfg).fileBackend(" custom ").build();
    assertEquals("custom", overridden.fileBackend());

    CblRuntimeContext profileCtx =
        CblRuntimeContext.builder()
            .config(cfg.withProfile("qa"))
            .bindFile("  INFILE ", "first.dat")
            .bindFile("infile", "second.dat")
            .build();
    assertEquals("qa/in.dat", profileCtx.configFiles().get("infile"));
    assertEquals(1, profileCtx.configFiles().size());
    assertEquals("second.dat", profileCtx.resolveFileTarget("INFILE", true));
    assertEquals(1, profileCtx.fileBindings().size());
  }
}
