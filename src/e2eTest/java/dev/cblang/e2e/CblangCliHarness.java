package dev.cblang.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 100% opaque-box CLI and standalone JDK execution harness for CBLang E2E tests. Interacts
 * exclusively with the packaged {@code cblang} executable and standard JDK {@code javac}/{@code
 * java}.
 */
public final class CblangCliHarness {

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

  private static final Pattern PACKAGE_DECL_PATTERN = Pattern.compile("\\bpackage\\s+");
  private static final Pattern IMPORT_DECL_PATTERN =
      Pattern.compile("\\bimport\\s+(?:static\\s+)?([^;]++);");
  private static final Pattern RUN_METHOD_PATTERN =
      Pattern.compile("\\bpublic\\s+void\\s+run\\s*\\(\\s*\\)");
  private static final Pattern MAIN_METHOD_PATTERN =
      Pattern.compile(
          "\\bpublic\\s+static\\s+void\\s+main\\s*\\(\\s*(?:final\\s+)?String(?:\\s*\\[\\s*\\]|\\s*\\.\\.\\.)\\s+\\w+\\s*\\)"
              + "|\\bpublic\\s+static\\s+void\\s+main\\s*\\(\\s*(?:final\\s+)?String\\s+\\w+\\s*\\[\\s*\\]\\s*\\)");
  private static final Pattern METHOD_DECL_PATTERN =
      Pattern.compile(
          "(?:^|[{};])\\s*+"
              + "(?:(?:public|private|protected|static|final|synchronized|strictfp)(?:\\s++|(?=@))"
              + "|@[\\w$.]++(?:\\s*+\\([^();]*+(?:\\([^();]*+\\)[^();]*+)*+\\))?\\s*+)*+"
              + "(?:<(?:[^<>{};]++|<[^<>{};]*+>)++>\\s*+)?"
              + "(?!new\\b|else\\b|return\\b|throw\\b|case\\b|do\\b|try\\b)"
              + "[\\w$.]++"
              + "(?:\\s*+<(?:[^<>{};]++|<[^<>{};]*+>)++>(?:\\s*+\\[\\s*+\\])*+\\s*+"
              + "|(?:\\s*+\\[\\s*+\\])++\\s*+"
              + "|\\s++)"
              + "([A-Za-z_$][\\w$]*+)\\s*+"
              + "\\(([^;{}()]*+(?:\\([^;()]*+(?:\\([^;()]*+\\)[^;()]*+)*+\\)[^;{}()]*+)*+)\\)\\s*+"
              + "(?:\\[\\s*+\\]\\s*+)*+"
              + "(?:throws\\s++[\\w$,.\\s]++)?\\{");
  private static final Pattern ALLOWED_MAIN_PARAMS_PATTERN =
      Pattern.compile(
          "^(?:final\\s+)?String(?:\\s*\\[\\s*\\]|\\s*\\.\\.\\.)\\s+\\w+$"
              + "|^(?:final\\s+)?String\\s+\\w+\\s*\\[\\s*\\]$");
  private static final Set<String> JAVA_CONTROL_KEYWORDS =
      Set.of("if", "for", "while", "switch", "catch", "synchronized");
  private static final Pattern RUNTIME_DIV_ZERO_PATTERN =
      Pattern.compile(
          "(?i)(/\\s*by\\s+zero|division\\s+by\\s+zero|division\\s+undefined|divide\\s+by\\s+zero)");
  private static final Pattern NON_ARITHMETIC_THREAD_CRASH_PATTERN =
      Pattern.compile(
          "(?m)^\\s*Exception in thread \"[^\"]+\"\\s+(?!(?:java\\.lang\\.)?ArithmeticException\\b)");

  private static final String OPTIONAL_INCLUDE_STACK =
      "(?: \\(included from .+?:\\d+:\\d+(?:, included from .+?:\\d+:\\d+)*\\))?";

  private static final Pattern FORMATTED_ERROR_PATTERN =
      Pattern.compile("(?m)^.*:\\d+:\\d+" + OPTIONAL_INCLUDE_STACK + ":\\s+error:\\s+.+$");
  private static final Pattern FORMATTED_WARNING_PATTERN =
      Pattern.compile("(?m)^.*:\\d+:\\d+" + OPTIONAL_INCLUDE_STACK + ":\\s+warning:\\s+.+$");

  private static final String EXCEPTION_IN_THREAD_MARKER = "Exception in thread \"";

  // ArithmeticException is excluded because runtime divide-by-zero legitimately raises it in the
  // child JVM.
  private static final List<String> UNHANDLED_JAVA_CRASH_MARKERS =
      List.of(
          "NullPointerException",
          "ArrayIndexOutOfBoundsException",
          "StringIndexOutOfBoundsException",
          "IndexOutOfBoundsException",
          "ClassCastException",
          "StackOverflowError",
          "AssertionError",
          EXCEPTION_IN_THREAD_MARKER,
          "\tat dev.cblang.",
          "ClassNotFoundException",
          "NoClassDefFoundError",
          "Could not find or load main class",
          "NoSuchMethodError",
          "NoSuchFileException",
          "IllegalStateException",
          "IllegalArgumentException",
          "NumberFormatException",
          "NoSuchElementException",
          "UncheckedIOException");

  private CblangCliHarness() {}

  public record ProcessResult(int exitCode, String stdout, String stderr) {
    public boolean isSuccess() {
      return exitCode == 0;
    }

    public String normalizedStdout() {
      return stdout.replace("\r\n", "\n");
    }

    public String normalizedStderr() {
      return stderr.replace("\r\n", "\n");
    }
  }

  public record StandaloneResult(
      ProcessResult buildResult,
      Path javaFile,
      String javaSource,
      ProcessResult javacResult,
      ProcessResult javaResult) {}

  // -------------------------------------------------------------------------
  // Binary & JDK Tool Resolution
  // -------------------------------------------------------------------------

  private static boolean isWindows() {
    return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");
  }

  public static Path resolveCblangBin() {
    String configured = System.getProperty("cblang.bin", "build/install/cblang/bin/cblang");
    Path bin = Path.of(configured);
    if (!bin.isAbsolute()) {
      Path base = Path.of(System.getProperty("cblang.projectDir", System.getProperty("user.dir")));
      bin = base.resolve(bin);
    }
    bin = bin.toAbsolutePath().normalize();
    if (isWindows() && !bin.toString().toLowerCase(Locale.ROOT).endsWith(".bat")) {
      Path bat = Path.of(bin + ".bat");
      if (Files.isRegularFile(bat)) {
        bin = bat;
      }
    }
    Path resolvedBin = bin;
    assertTrue(
        Files.isRegularFile(resolvedBin),
        () ->
            "cblang CLI binary not found at: "
                + resolvedBin
                + " (run ./gradlew installDist or pass -Dcblang.bin=<path>)");
    return resolvedBin;
  }

  public static Path resolveJdkTool(String toolName) {
    String fileName = isWindows() ? toolName + ".exe" : toolName;
    Path tool =
        Path.of(System.getProperty("java.home"), "bin", fileName).toAbsolutePath().normalize();
    assertTrue(Files.isRegularFile(tool), () -> "JDK tool not found at: " + tool);
    return tool;
  }

  // -------------------------------------------------------------------------
  // Deadlock-Free Process Execution
  // -------------------------------------------------------------------------

  public static ProcessResult exec(
      List<String> command,
      Path workingDir,
      Map<String, String> extraEnv,
      boolean stripClasspath,
      Duration timeout) {
    return exec(command, workingDir, extraEnv, stripClasspath, timeout, null);
  }

  public static ProcessResult exec(
      List<String> command,
      Path workingDir,
      Map<String, String> extraEnv,
      boolean stripClasspath,
      Duration timeout,
      String stdin) {
    ProcessBuilder pb = new ProcessBuilder(command);
    pb.directory(workingDir.toFile());
    Map<String, String> env = pb.environment();
    if (stripClasspath) {
      env.remove("CLASSPATH");
    }
    if (extraEnv != null) {
      env.putAll(extraEnv);
    }

    Process process;
    try {
      process = pb.start();
    } catch (IOException e) {
      return fail(
          "Failed to start process " + command + " in " + workingDir + ": " + e.getMessage(), e);
    }

    AtomicReference<String> stdoutRef = new AtomicReference<>("");
    AtomicReference<String> stderrRef = new AtomicReference<>("");

    Thread stdoutDrainer =
        Thread.ofVirtual().start(() -> stdoutRef.set(readAllUtf8(process.getInputStream())));
    Thread stderrDrainer =
        Thread.ofVirtual().start(() -> stderrRef.set(readAllUtf8(process.getErrorStream())));

    Thread stdinWriter = null;
    if (stdin == null) {
      try {
        process.getOutputStream().close();
      } catch (IOException ignored) {
        // Child process may already have exited before stdin was closed.
      }
    } else {
      byte[] stdinBytes = stdin.getBytes(StandardCharsets.UTF_8);
      stdinWriter =
          Thread.ofVirtual()
              .start(() -> {
                try (OutputStream childIn = process.getOutputStream()) {
                  if (stdinBytes.length > 0) {
                    childIn.write(stdinBytes);
                    childIn.flush();
                  }
                } catch (IOException ignored) {
                  // Child may exit early without consuming all stdin (broken pipe).
                }
              });
    }

    try {
      boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
      if (!finished) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        if (stdinWriter != null) {
          stdinWriter.join(2000);
        }
        stdoutDrainer.join(2000);
        stderrDrainer.join(2000);
        fail(
            "Process timed out after "
                + timeout.toSeconds()
                + "s: "
                + command
                + "\nstdout:\n"
                + stdoutRef.get()
                + "\nstderr:\n"
                + stderrRef.get());
      }
      if (stdinWriter != null) {
        stdinWriter.join(5000);
      }
      stdoutDrainer.join(5000);
      stderrDrainer.join(5000);
      return new ProcessResult(process.exitValue(), stdoutRef.get(), stderrRef.get());
    } catch (InterruptedException e) {
      process.descendants().forEach(ProcessHandle::destroyForcibly);
      process.destroyForcibly();
      Thread.currentThread().interrupt();
      return fail("Interrupted while waiting for process " + command, e);
    }
  }

  public static ProcessResult exec(List<String> command, Path workingDir) {
    return exec(command, workingDir, Map.of(), false, DEFAULT_TIMEOUT, null);
  }

  private static String readAllUtf8(InputStream in) {
    try (InputStream stream = in) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      return "<stream read error: " + e.getMessage() + ">";
    }
  }

  // -------------------------------------------------------------------------
  // CLI Invocation Wrappers & Temp/CWD Hygiene
  // -------------------------------------------------------------------------

  public static ProcessResult runRawCli(Path workingDir, String... args) {
    return runRawCliWithEnv(workingDir, Map.of(), args);
  }

  public static ProcessResult runRawCliWithEnv(
      Path workingDir, Map<String, String> extraEnv, String... args) {
    List<String> command = new ArrayList<>(args.length + 1);
    command.add(resolveCblangBin().toString());
    command.addAll(List.of(args));
    return exec(command, workingDir, withDefaultJavaHome(extraEnv), false, DEFAULT_TIMEOUT);
  }

  public static ProcessResult runRawCliWithStdin(Path workingDir, String stdin, String... args) {
    List<String> command = new ArrayList<>(args.length + 1);
    command.add(resolveCblangBin().toString());
    command.addAll(List.of(args));
    return exec(command, workingDir, withDefaultJavaHome(Map.of()), false, DEFAULT_TIMEOUT, stdin);
  }

  private static Map<String, String> withDefaultJavaHome(Map<String, String> extraEnv) {
    if (extraEnv != null && extraEnv.containsKey("JAVA_HOME")) {
      return extraEnv;
    }
    Map<String, String> env = new HashMap<>();
    String javaHome = System.getProperty("java.home");
    if (javaHome != null && !javaHome.isBlank()) {
      env.put("JAVA_HOME", javaHome);
    }
    if (extraEnv != null) {
      env.putAll(extraEnv);
    }
    return env;
  }

  public static ProcessResult buildInCwd(Path cobolFile, Path workingDir) {
    return runRawCli(workingDir, "build", cobolFile.toString());
  }

  public static ProcessResult buildWithOutAfter(Path cobolFile, Path outDir, Path workingDir) {
    return runRawCli(workingDir, "build", cobolFile.toString(), "-o", outDir.toString());
  }

  public static ProcessResult buildWithOutBefore(Path cobolFile, Path outDir, Path workingDir) {
    return runRawCli(workingDir, "build", "-o", outDir.toString(), cobolFile.toString());
  }

  public static ProcessResult build(Path cobolFile, Path outDir, Path workingDir) {
    return buildWithOutAfter(cobolFile, outDir, workingDir);
  }

  public static ProcessResult runWithIsolatedTmp(
      Path cobolFile, Path workingDir, Path isolatedTmp) {
    return runWithIsolatedTmp(cobolFile, workingDir, isolatedTmp, null, Map.of());
  }

  public static ProcessResult runWithIsolatedTmp(
      Path cobolFile, Path workingDir, Path isolatedTmp, String stdin) {
    return runWithIsolatedTmp(cobolFile, workingDir, isolatedTmp, stdin, Map.of());
  }

  public static ProcessResult runWithIsolatedTmp(
      Path cobolFile,
      Path workingDir,
      Path isolatedTmp,
      String stdin,
      Map<String, String> extraEnv) {
    try {
      Files.createDirectories(isolatedTmp);
    } catch (IOException e) {
      return fail("Failed to create isolated temp dir " + isolatedTmp, e);
    }
    String tmpPath = isolatedTmp.toAbsolutePath().normalize().toString();
    String tmpProp = "-Djava.io.tmpdir=" + tmpPath;
    String tmpArg = tmpProp.contains(" ") ? "\"" + tmpProp + "\"" : tmpProp;

    Map<String, String> env = new HashMap<>();
    if (extraEnv != null) {
      env.putAll(extraEnv);
    }
    String baseJavaOpts =
        env.containsKey("JAVA_OPTS") ? env.get("JAVA_OPTS") : System.getenv("JAVA_OPTS");
    String baseCblangOpts =
        env.containsKey("CBLANG_OPTS") ? env.get("CBLANG_OPTS") : System.getenv("CBLANG_OPTS");
    env.put("JAVA_OPTS", appendJvmOption(baseJavaOpts, tmpArg));
    env.put("CBLANG_OPTS", appendJvmOption(baseCblangOpts, tmpArg));
    env.put("CBLANG_TMPDIR", tmpPath);

    List<String> command = List.of(resolveCblangBin().toString(), "run", cobolFile.toString());
    return exec(command, workingDir, withDefaultJavaHome(env), false, DEFAULT_TIMEOUT, stdin);
  }

  private static String appendJvmOption(String existing, String option) {
    if (existing == null || existing.isBlank()) {
      return option;
    }
    return existing.trim() + " " + option;
  }

  /**
   * Executes {@code cblang run <cobolFile>} and enforces that neither {@code workingDir} nor an
   * isolated {@code java.io.tmpdir} contains leftover artifacts after exit (success or error).
   */
  public static ProcessResult runClean(Path cobolFile, Path workingDir) {
    return runCleanInternal(cobolFile, workingDir, null, Map.of());
  }

  public static ProcessResult runCleanWithStdin(Path cobolFile, Path workingDir, String stdin) {
    return runCleanInternal(cobolFile, workingDir, stdin, Map.of());
  }

  public static ProcessResult runCleanWithEnv(
      Path cobolFile, Path workingDir, Map<String, String> extraEnv) {
    return runCleanInternal(cobolFile, workingDir, null, extraEnv);
  }

  private static ProcessResult runCleanInternal(
      Path cobolFile, Path workingDir, String stdin, Map<String, String> extraEnv) {
    Set<String> cwdBefore = snapshotTree(workingDir);
    Path isolatedTmp;
    try {
      isolatedTmp = Files.createTempDirectory("cblang-e2e-tmp-");
    } catch (IOException e) {
      return fail("Failed to create isolated temporary directory", e);
    }
    try {
      ProcessResult result =
          runWithIsolatedTmp(cobolFile, workingDir, isolatedTmp, stdin, extraEnv);
      Set<String> cwdAfter = snapshotTree(workingDir);
      assertEquals(
          cwdBefore,
          cwdAfter,
          () ->
              "cblang run modified working directory "
                  + workingDir
                  + "\nstdout:\n"
                  + result.stdout()
                  + "\nstderr:\n"
                  + result.stderr());
      Set<String> tmpAfter = snapshotTree(isolatedTmp);
      assertTrue(
          tmpAfter.isEmpty(),
          () ->
              "cblang run leaked temporary artifacts in "
                  + isolatedTmp
                  + ": "
                  + tmpAfter
                  + "\nexitCode="
                  + result.exitCode()
                  + "\nstderr:\n"
                  + result.stderr());
      return result;
    } finally {
      deleteQuietly(isolatedTmp);
    }
  }

  public static ProcessResult runAndAssertExactStdout(
      Path cobolFile, Path workingDir, String expectedStdout) {
    return assertExactStdout(cobolFile, runClean(cobolFile, workingDir), expectedStdout);
  }

  public static ProcessResult runAndAssertExactStdoutWithStdin(
      Path cobolFile, Path workingDir, String stdin, String expectedStdout) {
    return assertExactStdout(
        cobolFile, runCleanWithStdin(cobolFile, workingDir, stdin), expectedStdout);
  }

  private static ProcessResult assertExactStdout(
      Path cobolFile, ProcessResult result, String expectedStdout) {
    assertEquals(
        0,
        result.exitCode(),
        () ->
            "Expected exit code 0 for "
                + cobolFile.getFileName()
                + " but got "
                + result.exitCode()
                + "\nstdout:\n"
                + result.stdout()
                + "\nstderr:\n"
                + result.stderr());
    assertEquals(
        "",
        result.normalizedStderr(),
        () ->
            "Expected empty stderr for "
                + cobolFile.getFileName()
                + " but got:\n"
                + result.stderr());
    assertEquals(
        expectedStdout,
        result.normalizedStdout(),
        () -> "Unexpected stdout for " + cobolFile.getFileName());
    return result;
  }

  // -------------------------------------------------------------------------
  // Standalone javac / java & Emitted Java Contract Assertions
  // -------------------------------------------------------------------------

  private static volatile String cachedRuntimeClasspath;

  public static String resolveRuntimeClasspath() {
    String cached = cachedRuntimeClasspath;
    if (cached != null) {
      return cached;
    }
    ProcessResult res = runRawCli(Path.of("."), "classpath");
    assertEquals(0, res.exitCode(), () -> "cblang classpath failed: " + res.stderr());
    String cp = res.normalizedStdout().trim();
    assertFalse(cp.isEmpty(), "cblang classpath returned empty path");
    cachedRuntimeClasspath = cp;
    return cp;
  }

  public static ProcessResult javacStandalone(Path javaFile, Path outDir) {
    return javacStandalone(javaFile, outDir, null);
  }

  public static ProcessResult javacStandalone(Path javaFile, Path outDir, String extraCp) {
    Path normOut = outDir.toAbsolutePath().normalize();
    Path normJava = javaFile.toAbsolutePath().normalize();
    String sourceArg =
        normJava.startsWith(normOut)
            ? normOut.relativize(normJava).toString()
            : normJava.toString();
    String cp =
        (extraCp == null || extraCp.isEmpty())
            ? resolveRuntimeClasspath()
            : resolveRuntimeClasspath() + java.io.File.pathSeparator + extraCp;
    List<String> command =
        List.of(
            resolveJdkTool("javac").toString(),
            "-encoding",
            "UTF-8",
            "-cp",
            cp,
            "-d",
            normOut.toString(),
            sourceArg);
    return exec(command, outDir, Map.of(), true, DEFAULT_TIMEOUT);
  }

  public static ProcessResult javaStandalone(String className, Path classesDir) {
    return javaStandaloneWithStdin(className, classesDir, null);
  }

  public static ProcessResult javaStandalone(String className, Path classesDir, String extraCp) {
    String cp =
        classesDir.toAbsolutePath().normalize()
            + java.io.File.pathSeparator
            + resolveRuntimeClasspath()
            + ((extraCp == null || extraCp.isEmpty()) ? "" : java.io.File.pathSeparator + extraCp);
    List<String> command = List.of(resolveJdkTool("java").toString(), "-cp", cp, className);
    return exec(command, classesDir, Map.of(), true, DEFAULT_TIMEOUT, null);
  }

  public static ProcessResult javaStandaloneWithStdin(
      String className, Path classesDir, String stdin) {
    String cp =
        classesDir.toAbsolutePath().normalize()
            + java.io.File.pathSeparator
            + resolveRuntimeClasspath();
    List<String> command = List.of(resolveJdkTool("java").toString(), "-cp", cp, className);
    return exec(command, classesDir, Map.of(), true, DEFAULT_TIMEOUT, stdin);
  }

  public static ProcessResult javaStandaloneWithEnv(
      String className, Path classesDir, Path workingDir, Map<String, String> extraEnv) {
    String cp =
        classesDir.toAbsolutePath().normalize()
            + java.io.File.pathSeparator
            + resolveRuntimeClasspath();
    List<String> command = List.of(resolveJdkTool("java").toString(), "-cp", cp, className);
    return exec(
        command, workingDir, extraEnv != null ? extraEnv : Map.of(), true, DEFAULT_TIMEOUT, null);
  }

  // O(N)-time, O(1)-stack linear scanner avoids regex recursion StackOverflowError on long
  // literals.
  private static String stripJavaLiteralsAndComments(String javaSource) {
    String s = javaSource.replace("\r\n", "\n");
    int n = s.length();
    StringBuilder out = new StringBuilder(n);
    int i = 0;
    while (i < n) {
      char c = s.charAt(i);
      if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
        out.append(' ');
        i += 2;
        while (i < n && s.charAt(i) != '\n') {
          i++;
        }
      } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
        out.append(' ');
        i += 2;
        while (i + 1 < n && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) {
          i++;
        }
        i = (i + 1 < n) ? i + 2 : n;
      } else if (c == '"' && i + 2 < n && s.charAt(i + 1) == '"' && s.charAt(i + 2) == '"') {
        out.append(' ');
        i += 3;
        while (i < n) {
          if (s.charAt(i) == '\\' && i + 1 < n) {
            i += 2;
          } else if (i + 2 < n
              && s.charAt(i) == '"'
              && s.charAt(i + 1) == '"'
              && s.charAt(i + 2) == '"') {
            while (i + 3 < n && s.charAt(i + 3) == '"') {
              i++;
            }
            i += 3;
            break;
          } else {
            i++;
          }
        }
      } else if (c == '"' || c == '\'') {
        char quote = c;
        out.append(' ');
        i++;
        while (i < n) {
          char ch = s.charAt(i);
          if (ch == '\\' && i + 1 < n) {
            i += 2;
          } else if (ch == quote) {
            i++;
            break;
          } else if (ch == '\n') {
            break;
          } else {
            i++;
          }
        }
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  private static final Pattern COMPILER_INTERNAL_REF_PATTERN =
      Pattern.compile("\\bdev\\s*\\.\\s*cblang\\s*\\.\\s*(?!runtime\\b)");

  private static final Pattern INLINE_HELPER_METHOD_PATTERN =
      Pattern.compile(
          "(?m)^\\s*private\\s+static\\s+[^;\\n]*\\b_cbl(?!SecEnd\\b)[A-Za-z0-9_]*\\s*\\(");

  public static void assertStandaloneJavaContract(
      String javaSource, String expectedClassName, boolean requireZeroHelpersAndImports) {
    assertStandaloneJavaContract(javaSource, null, expectedClassName, requireZeroHelpersAndImports);
  }

  public static void assertStandaloneJavaContract(
      String javaSource,
      String expectedPackage,
      String expectedClassName,
      boolean requireZeroHelpersAndImports) {
    String stripped = stripJavaLiteralsAndComments(javaSource);

    assertFalse(
        COMPILER_INTERNAL_REF_PATTERN.matcher(stripped).find(),
        () -> "Generated Java must not reference compiler internals:\n" + javaSource);

    assertFalse(
        INLINE_HELPER_METHOD_PATTERN.matcher(stripped).find(),
        () -> "Generated Java must not emit migrated inline _cbl* helper methods:\n" + javaSource);

    if (expectedPackage == null || expectedPackage.isEmpty()) {
      assertFalse(
          PACKAGE_DECL_PATTERN.matcher(stripped).find(),
          () ->
              "Generated Java must be in the unnamed package (no package declaration):\n"
                  + javaSource);
    } else {
      Pattern expectedPkgPattern =
          Pattern.compile("(?m)^\\s*package\\s+" + Pattern.quote(expectedPackage) + "\\s*;");
      assertTrue(
          expectedPkgPattern.matcher(stripped).find(),
          () ->
              "Expected package declaration 'package " + expectedPackage + ";' in:\n" + javaSource);
    }

    Matcher importMatcher = IMPORT_DECL_PATTERN.matcher(stripped);
    List<String> imports = new ArrayList<>();
    while (importMatcher.find()) {
      String target = importMatcher.group(1).replaceAll("\\s+", "");
      imports.add(target);
      assertTrue(
          target.startsWith("java.") || target.startsWith("dev.cblang.runtime."),
          () ->
              "Generated Java may only import java.* or dev.cblang.runtime.* classes, found: "
                  + target);
    }

    Pattern classDecl =
        Pattern.compile(
            "(?m)\\bpublic\\s+(?:final\\s+)?class\\s+" + Pattern.quote(expectedClassName) + "\\b");
    assertTrue(
        classDecl.matcher(stripped).find(),
        () -> "Generated Java missing public class " + expectedClassName + ":\n" + javaSource);
    assertTrue(
        RUN_METHOD_PATTERN.matcher(stripped).find(),
        () -> "Generated Java missing public void run():\n" + javaSource);
    assertTrue(
        MAIN_METHOD_PATTERN.matcher(stripped).find(),
        () -> "Generated Java missing public static void main(String[] args):\n" + javaSource);

    if (requireZeroHelpersAndImports) {
      assertEquals(
          List.of("dev.cblang.runtime.config.CblRuntimeContext"),
          imports,
          () ->
              "Minimal generated Java must only import CblRuntimeContext, found: "
                  + imports
                  + "\n"
                  + javaSource);
      Matcher methodMatcher = METHOD_DECL_PATTERN.matcher(stripped);
      List<String> unexpectedMethods = new ArrayList<>();
      while (methodMatcher.find()) {
        String methodName = methodMatcher.group(1);
        if (JAVA_CONTROL_KEYWORDS.contains(methodName) || methodName.equals(expectedClassName)) {
          continue;
        }
        String params = methodMatcher.group(2).trim();
        boolean allowed =
            ("run".equals(methodName) && params.isEmpty())
                || ("getReturnCode".equals(methodName) && params.isEmpty())
                || ("main".equals(methodName)
                    && ALLOWED_MAIN_PARAMS_PATTERN.matcher(params).matches());
        if (!allowed) {
          unexpectedMethods.add(methodName + "(" + params + ")");
        }
      }
      assertTrue(
          unexpectedMethods.isEmpty(),
          () ->
              "Minimal generated Java must only declare constructors, run(), and main(), found unexpected methods "
                  + unexpectedMethods
                  + ":\n"
                  + javaSource);
    }
  }

  public static StandaloneResult buildCompileAndRunStandalone(
      Path cobolFile,
      Path outDir,
      Path workingDir,
      String expectedClassName,
      boolean requireZeroHelpersAndImports,
      boolean allowWarnings) {
    ProcessResult buildResult = build(cobolFile, outDir, workingDir);
    assertEquals(
        0,
        buildResult.exitCode(),
        () ->
            "cblang build failed for "
                + cobolFile
                + "\nstdout:\n"
                + buildResult.stdout()
                + "\nstderr:\n"
                + buildResult.stderr());
    if (!allowWarnings) {
      assertEquals(
          "",
          buildResult.normalizedStderr(),
          () -> "Expected empty stderr from cblang build, got:\n" + buildResult.stderr());
    }

    Path javaFile = outDir.resolve(expectedClassName + ".java");
    assertTrue(Files.isRegularFile(javaFile), () -> "Expected generated Java file at " + javaFile);

    String javaSource;
    try {
      javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return fail("Failed to read generated Java file " + javaFile, e);
    }

    assertStandaloneJavaContract(javaSource, expectedClassName, requireZeroHelpersAndImports);

    ProcessResult javacResult = javacStandalone(javaFile, outDir);
    assertEquals(
        0,
        javacResult.exitCode(),
        () ->
            "Standalone javac failed for "
                + javaFile
                + "\nstderr:\n"
                + javacResult.stderr()
                + "\nsource:\n"
                + javaSource);

    ProcessResult javaResult = javaStandalone(expectedClassName, outDir);
    return new StandaloneResult(buildResult, javaFile, javaSource, javacResult, javaResult);
  }

  public static StandaloneResult buildCompileAndRunStandalone(
      Path cobolFile, Path outDir, Path workingDir, String expectedClassName) {
    return buildCompileAndRunStandalone(
        cobolFile, outDir, workingDir, expectedClassName, false, false);
  }

  public static StandaloneResult buildCompileAndRunStandaloneWithStdin(
      Path cobolFile, Path outDir, Path workingDir, String expectedClassName, String stdin) {
    ProcessResult buildResult = build(cobolFile, outDir, workingDir);
    assertEquals(
        0,
        buildResult.exitCode(),
        () ->
            "cblang build failed for "
                + cobolFile
                + "\nstdout:\n"
                + buildResult.stdout()
                + "\nstderr:\n"
                + buildResult.stderr());
    assertEquals(
        "",
        buildResult.normalizedStderr(),
        () -> "Expected empty stderr from cblang build, got:\n" + buildResult.stderr());

    Path javaFile = outDir.resolve(expectedClassName + ".java");
    assertTrue(Files.isRegularFile(javaFile), () -> "Expected generated Java file at " + javaFile);

    String javaSource;
    try {
      javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return fail("Failed to read generated Java file " + javaFile, e);
    }

    assertStandaloneJavaContract(javaSource, expectedClassName, false);

    ProcessResult javacResult = javacStandalone(javaFile, outDir);
    assertEquals(
        0,
        javacResult.exitCode(),
        () ->
            "Standalone javac failed for "
                + javaFile
                + "\nstderr:\n"
                + javacResult.stderr()
                + "\nsource:\n"
                + javaSource);

    ProcessResult javaResult = javaStandaloneWithStdin(expectedClassName, outDir, stdin);
    return new StandaloneResult(buildResult, javaFile, javaSource, javacResult, javaResult);
  }

  public static StandaloneResult buildCompileAndRunStandaloneWithEnv(
      Path cobolFile,
      Path outDir,
      Path workingDir,
      String expectedClassName,
      Map<String, String> extraEnv) {
    ProcessResult buildResult = build(cobolFile, outDir, workingDir);
    assertEquals(
        0,
        buildResult.exitCode(),
        () ->
            "cblang build failed for "
                + cobolFile
                + "\nstdout:\n"
                + buildResult.stdout()
                + "\nstderr:\n"
                + buildResult.stderr());
    assertEquals(
        "",
        buildResult.normalizedStderr(),
        () -> "Expected empty stderr from cblang build, got:\n" + buildResult.stderr());

    Path javaFile = outDir.resolve(expectedClassName + ".java");
    assertTrue(Files.isRegularFile(javaFile), () -> "Expected generated Java file at " + javaFile);

    String javaSource;
    try {
      javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
    } catch (IOException e) {
      return fail("Failed to read generated Java file " + javaFile, e);
    }

    assertStandaloneJavaContract(javaSource, expectedClassName, false);

    ProcessResult javacResult = javacStandalone(javaFile, outDir);
    assertEquals(
        0,
        javacResult.exitCode(),
        () ->
            "Standalone javac failed for "
                + javaFile
                + "\nstderr:\n"
                + javacResult.stderr()
                + "\nsource:\n"
                + javaSource);

    ProcessResult javaResult =
        javaStandaloneWithEnv(expectedClassName, outDir, workingDir, extraEnv);
    return new StandaloneResult(buildResult, javaFile, javaSource, javacResult, javaResult);
  }

  // -------------------------------------------------------------------------
  // Diagnostic, Field-Type & Filesystem Hygiene Assertions
  // -------------------------------------------------------------------------

  public static void assertDiagnosticAt(
      String stderr, String fileName, int line, int col, String severity) {
    String normalized = stderr.replace("\r\n", "\n");
    Pattern pattern =
        Pattern.compile(
            "(?m)^.*"
                + Pattern.quote(fileName)
                + ":"
                + line
                + ":"
                + col
                + OPTIONAL_INCLUDE_STACK
                + ":\\s+"
                + Pattern.quote(severity)
                + ":\\s+.+$");
    assertTrue(
        pattern.matcher(normalized).find(),
        () ->
            "Expected "
                + severity
                + " diagnostic at "
                + fileName
                + ":"
                + line
                + ":"
                + col
                + " in stderr, but got:\n"
                + stderr);
  }

  public static void assertHasFormattedError(String stderr) {
    String normalized = stderr.replace("\r\n", "\n");
    assertTrue(
        FORMATTED_ERROR_PATTERN.matcher(normalized).find(),
        () -> "Expected formatted '<file>:<line>:<col>: error: <msg>' on stderr, got:\n" + stderr);
  }

  public static void assertHasFormattedWarning(String stderr) {
    String normalized = stderr.replace("\r\n", "\n");
    assertTrue(
        FORMATTED_WARNING_PATTERN.matcher(normalized).find(),
        () ->
            "Expected formatted '<file>:<line>:<col>: warning: <msg>' on stderr, got:\n" + stderr);
  }

  public static void assertNoFormattedError(String stderr) {
    String normalized = stderr.replace("\r\n", "\n");
    assertFalse(
        FORMATTED_ERROR_PATTERN.matcher(normalized).find(),
        () -> "Expected no ': error:' diagnostic on stderr, got:\n" + stderr);
  }

  public static void assertNoUnhandledJavaCrash(String stderr) {
    for (String marker : UNHANDLED_JAVA_CRASH_MARKERS) {
      assertFalse(
          stderr.contains(marker),
          () -> "Unexpected unhandled Java crash (" + marker + ") in stderr:\n" + stderr);
    }
  }

  private static final Pattern COMPILER_INTERNAL_STACK_FRAME_PATTERN =
      Pattern.compile("(?m)^\\s*at\\s+dev\\.cblang\\.(?!runtime\\.)");

  public static void assertRuntimeDivideByZeroStderr(String stderr, String context) {
    assertFalse(
        stderr.isBlank(),
        () -> "Expected runtime divide-by-zero error on stderr (" + context + ")");
    for (String marker : UNHANDLED_JAVA_CRASH_MARKERS) {
      if (EXCEPTION_IN_THREAD_MARKER.equals(marker) || "\tat dev.cblang.".equals(marker)) {
        continue;
      }
      assertFalse(
          stderr.contains(marker),
          () ->
              "Unexpected unhandled Java crash ("
                  + marker
                  + ") instead of runtime divide-by-zero ("
                  + context
                  + "):\n"
                  + stderr);
    }
    String normalized = stderr.replace("\r\n", "\n");
    assertFalse(
        COMPILER_INTERNAL_STACK_FRAME_PATTERN.matcher(normalized).find(),
        () ->
            "Unexpected compiler-internal stack frame instead of runtime divide-by-zero ("
                + context
                + "):\n"
                + stderr);
    assertFalse(
        NON_ARITHMETIC_THREAD_CRASH_PATTERN.matcher(normalized).find(),
        () ->
            "Unexpected unhandled non-ArithmeticException JVM crash instead of runtime divide-by-zero ("
                + context
                + "):\n"
                + stderr);
    assertFalse(
        FORMATTED_ERROR_PATTERN.matcher(normalized).find(),
        () ->
            "Unexpected compile/source error instead of runtime divide-by-zero ("
                + context
                + "):\n"
                + stderr);
    assertTrue(
        RUNTIME_DIV_ZERO_PATTERN.matcher(normalized).find(),
        () -> "Expected divide-by-zero diagnostic on stderr (" + context + "), got:\n" + stderr);
  }

  public static void assertNoJavaFiles(Path dir) {
    if (!Files.exists(dir)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(dir)) {
      List<Path> found =
          walk.filter(Files::isRegularFile)
              .filter(p -> p.getFileName().toString().endsWith(".java"))
              .toList();
      assertTrue(
          found.isEmpty(), () -> "Expected zero .java files in " + dir + ", found: " + found);
    } catch (IOException e) {
      fail("Failed to inspect directory " + dir, e);
    }
  }

  public static void assertSourceErrorOnBuildAndRun(Path cobolFile, Path workDir) {
    try {
      Files.createDirectories(workDir);
    } catch (IOException e) {
      fail("Failed to create working directory " + workDir, e);
    }
    Path outDir = workDir.resolve("out");
    ProcessResult buildRes = build(cobolFile, outDir, workDir);
    assertNotEquals(
        0,
        buildRes.exitCode(),
        () ->
            "Expected non-zero exit from cblang build for invalid source "
                + cobolFile.getFileName()
                + "\nstdout:\n"
                + buildRes.stdout()
                + "\nstderr:\n"
                + buildRes.stderr());
    assertHasFormattedError(buildRes.stderr());
    assertNoUnhandledJavaCrash(buildRes.stderr());
    assertNoJavaFiles(outDir);

    ProcessResult runRes = runClean(cobolFile, workDir);
    assertNotEquals(
        0,
        runRes.exitCode(),
        () ->
            "Expected non-zero exit from cblang run for invalid source "
                + cobolFile.getFileName()
                + "\nstdout:\n"
                + runRes.stdout()
                + "\nstderr:\n"
                + runRes.stderr());
    assertHasFormattedError(runRes.stderr());
    assertNoUnhandledJavaCrash(runRes.stderr());
  }

  public static void assertFieldType(String javaSource, String camelFieldName, String typeRegex) {
    Pattern pattern =
        Pattern.compile(
            "(?m)^\\s*(?:(?:private|protected|public)\\s+)?"
                + typeRegex
                + "\\s+"
                + Pattern.quote(camelFieldName)
                + "\\b");
    assertTrue(
        pattern.matcher(javaSource).find(),
        () ->
            "Expected field '"
                + camelFieldName
                + "' with type matching /"
                + typeRegex
                + "/ in generated Java:\n"
                + javaSource);
  }

  // -------------------------------------------------------------------------
  // Resource & File Helpers
  // -------------------------------------------------------------------------

  public static Path copyResource(String resourcePath, Path targetDir) {
    String normalized = resourcePath.startsWith("/") ? resourcePath : "/" + resourcePath;
    String fileName = Path.of(normalized).getFileName().toString();
    Path target = targetDir.resolve(fileName);
    try (InputStream in = CblangCliHarness.class.getResourceAsStream(normalized)) {
      assertNotNull(in, () -> "Missing test resource on classpath: " + normalized);
      Files.createDirectories(targetDir);
      Files.write(target, in.readAllBytes());
      return target;
    } catch (IOException e) {
      return fail("Failed to copy resource " + normalized + " to " + target, e);
    }
  }

  public static Path writeCobol(Path dir, String fileName, String content) {
    Path file = dir.resolve(fileName);
    try {
      Files.createDirectories(file.getParent());
      Files.writeString(file, content, StandardCharsets.UTF_8);
      return file;
    } catch (IOException e) {
      return fail("Failed to write COBOL file " + file, e);
    }
  }

  // -------------------------------------------------------------------------
  // Fixed-Format COBOL Line Builders (1-based columns: 1-6 seq, 7 ind, 8-11 A, 12-72 B, 73+ ID)
  // -------------------------------------------------------------------------

  public static String areaA(String text) {
    if (text.length() > 65) {
      throw new IllegalArgumentException(
          "Area A line exceeds column 72 (length=" + (7 + text.length()) + "): " + text);
    }
    return "       " + text;
  }

  public static String areaB(String text) {
    if (text.length() > 61) {
      throw new IllegalArgumentException(
          "Area B line exceeds column 72 (length=" + (11 + text.length()) + "): " + text);
    }
    return "           " + text;
  }

  public static String atCol(int col1Based, String text) {
    if (col1Based < 1) {
      throw new IllegalArgumentException("Column must be >= 1, got: " + col1Based);
    }
    return " ".repeat(col1Based - 1) + text;
  }

  public static String comment(String text) {
    return text.isEmpty() ? "      *" : "      * " + text;
  }

  public static String pageComment(String text) {
    return text.isEmpty() ? "      /" : "      / " + text;
  }

  public static String debugLine(String text) {
    return text.isEmpty() ? "      D" : "      D " + text;
  }

  public static String debugLineLower(String text) {
    return text.isEmpty() ? "      d" : "      d " + text;
  }

  public static String cont(String text) {
    if (text.length() > 61) {
      throw new IllegalArgumentException(
          "Continuation Area B line exceeds column 72 (length="
              + (11 + text.length())
              + "): "
              + text);
    }
    return "      -    " + text;
  }

  public static String withSeqAndId(String seq6, char indicator, String codeCols8To72, String id8) {
    if (seq6.length() != 6) {
      throw new IllegalArgumentException("Sequence area must be 6 chars, got: '" + seq6 + "'");
    }
    if (codeCols8To72.length() > 65) {
      throw new IllegalArgumentException(
          "Code area (cols 8-72) exceeds 65 chars (len="
              + codeCols8To72.length()
              + "): "
              + codeCols8To72);
    }
    String paddedCode = codeCols8To72 + " ".repeat(65 - codeCols8To72.length());
    return seq6 + indicator + paddedCode + id8;
  }

  public static String withSeqAndIdAreaA(String seq6, String textAreaA, String id8) {
    return withSeqAndId(seq6, ' ', textAreaA, id8);
  }

  public static String withSeqAndIdAreaB(String seq6, String textAreaB, String id8) {
    if (textAreaB.length() > 61) {
      throw new IllegalArgumentException(
          "Area B text exceeds 61 chars (len=" + textAreaB.length() + "): " + textAreaB);
    }
    return withSeqAndId(seq6, ' ', "    " + textAreaB, id8);
  }

  public static String lines(String... ls) {
    return String.join("\n", ls) + "\n";
  }

  public static String minimalProgram(String programId, String... procLines) {
    List<String> all = new ArrayList<>();
    all.add(areaA("IDENTIFICATION DIVISION."));
    all.add(areaA("PROGRAM-ID. " + programId + "."));
    all.add(areaA("PROCEDURE DIVISION."));
    all.addAll(List.of(procLines));
    return String.join("\n", all) + "\n";
  }

  public static String programWithData(
      String programId, List<String> dataLines, List<String> procLines) {
    List<String> all = new ArrayList<>();
    all.add(areaA("IDENTIFICATION DIVISION."));
    all.add(areaA("PROGRAM-ID. " + programId + "."));
    all.add(areaA("DATA DIVISION."));
    all.add(areaA("WORKING-STORAGE SECTION."));
    all.addAll(dataLines);
    all.add(areaA("PROCEDURE DIVISION."));
    all.addAll(procLines);
    return String.join("\n", all) + "\n";
  }

  // -------------------------------------------------------------------------
  // Internal Filesystem Utilities
  // -------------------------------------------------------------------------

  private static Set<String> snapshotTree(Path root) {
    Set<String> entries = new TreeSet<>();
    if (!Files.exists(root)) {
      return entries;
    }
    try (Stream<Path> walk = Files.walk(root)) {
      walk.forEach(p -> {
        String rel = root.relativize(p).toString();
        if (!rel.isEmpty()) {
          entries.add(rel);
        }
      });
    } catch (IOException e) {
      fail("Failed to snapshot directory " + root, e);
    }
    return entries;
  }

  public static void deleteQuietly(Path root) {
    if (!Files.exists(root)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder())
          .forEach(p -> {
            try {
              Files.deleteIfExists(p);
            } catch (IOException ignored) {
              // Best-effort cleanup of test-created isolated temp directory.
            }
          });
    } catch (IOException ignored) {
      // Best-effort cleanup.
    }
  }
}
