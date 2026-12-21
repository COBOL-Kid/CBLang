package dev.cblang.support;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.cblang.ast.Program;
import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.CopybookExpander;
import dev.cblang.frontend.CopybookResolver;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.io.CblConsole;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Shared thread-safe, in-process compile-and-run harness for COBOL specification conformance and
 * codegen tests. Enforces standalone Java invariants, compiles under {@code -Xlint:all -Werror},
 * and isolates console streams via {@link CblRuntimeContext} without mutating global {@code
 * System.out}/{@code System.err}.
 */
public final class CobolTestHarness {

  private static final Pattern INTERNAL_REF_PATTERN =
      Pattern.compile("(?s).*\\bdev\\.cblang\\.(?!runtime\\.).*");

  private CobolTestHarness() {}

  public record RunResult(
      String stdout, String stderr, int returnCode, String javaSource, List<Diagnostic> warnings) {
    public String normalizedStdout() {
      return stdout.replace("\r\n", "\n");
    }

    public String normalizedStderr() {
      return stderr.replace("\r\n", "\n");
    }
  }

  public record RunOptions(
      String sourceName,
      SourceFormat format,
      String stdin,
      Map<String, String> env,
      Map<String, String> fileBindings,
      List<String> args,
      List<Path> copybookDirs,
      Map<String, Path> copybookLibraries,
      boolean allowWarnings,
      boolean checkUnusedImports) {

    public static RunOptions defaults() {
      return new RunOptions(
          "spec.cbl",
          SourceFormat.FIXED,
          "",
          Map.of(),
          Map.of(),
          List.of(),
          List.of(),
          Map.of(),
          false,
          true);
    }

    public RunOptions withSourceName(String name) {
      return new RunOptions(
          name,
          format,
          stdin,
          env,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withFormat(SourceFormat fmt) {
      return new RunOptions(
          sourceName,
          fmt,
          stdin,
          env,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withStdin(String input) {
      return new RunOptions(
          sourceName,
          format,
          input,
          env,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withEnv(Map<String, String> envMap) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          envMap,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withFileBindings(Map<String, String> bindings) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          bindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withArgs(List<String> programArgs) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          fileBindings,
          programArgs,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withCopybookDirs(List<Path> dirs) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          fileBindings,
          args,
          dirs,
          copybookLibraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withCopybookLibraries(Map<String, Path> libraries) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          fileBindings,
          args,
          copybookDirs,
          libraries,
          allowWarnings,
          checkUnusedImports);
    }

    public RunOptions withAllowWarnings(boolean allow) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allow,
          checkUnusedImports);
    }

    public RunOptions withCheckUnusedImports(boolean check) {
      return new RunOptions(
          sourceName,
          format,
          stdin,
          env,
          fileBindings,
          args,
          copybookDirs,
          copybookLibraries,
          allowWarnings,
          check);
    }
  }

  public static RunResult run(String cobol, Path tempDir) throws Exception {
    return run(cobol, tempDir, RunOptions.defaults());
  }

  public static RunResult run(String cobol, Path tempDir, RunOptions options) throws Exception {
    DiagnosticBag bag = new DiagnosticBag();
    GeneratedJava generated = transpile(cobol, options, bag);
    if (!options.allowWarnings() && bag.hasWarnings()) {
      fail("Unexpected COBOL warnings:\n" + formatDiagnostics(bag.warnings()));
    }
    Path outDir = compileStrict(generated, tempDir);
    return executeIsolated(generated, outDir, options, bag.warnings());
  }

  public static RunResult runFree(String cobol, Path tempDir) throws Exception {
    return run(cobol, tempDir, RunOptions.defaults().withFormat(SourceFormat.FREE));
  }

  public static RunResult runFree(String cobol, Path tempDir, RunOptions options) throws Exception {
    return run(cobol, tempDir, options.withFormat(SourceFormat.FREE));
  }

  public static Throwable runExpectingThrowable(String cobol, Path tempDir) throws Exception {
    return runExpectingThrowable(cobol, tempDir, RunOptions.defaults());
  }

  public static Throwable runExpectingThrowable(String cobol, Path tempDir, RunOptions options)
      throws Exception {
    DiagnosticBag bag = new DiagnosticBag();
    GeneratedJava generated = transpile(cobol, options, bag);
    if (!options.allowWarnings() && bag.hasWarnings()) {
      fail("Unexpected COBOL warnings:\n" + formatDiagnostics(bag.warnings()));
    }
    Path outDir = compileStrict(generated, tempDir);
    InvocationTargetException thrown =
        assertThrows(
            InvocationTargetException.class,
            () -> executeIsolated(generated, outDir, options, bag.warnings()));
    return thrown.getCause();
  }

  public static DiagnosticBag analyze(String cobol) {
    return analyze(cobol, RunOptions.defaults());
  }

  public static DiagnosticBag analyze(String cobol, SourceFormat format) {
    return analyze(cobol, RunOptions.defaults().withFormat(format));
  }

  public static DiagnosticBag analyze(String cobol, RunOptions options) {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre = preprocess(cobol, options, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    Program program = Parser.parse(tokens, bag);
    SemanticAnalyzer.analyze(program, bag);
    return bag;
  }

  public static GeneratedJava transpile(String cobol, RunOptions options, DiagnosticBag bag) {
    PreprocessedSource pre = preprocess(cobol, options, bag);
    List<Token> tokens = Lexer.tokenize(pre, bag);
    Program program = Parser.parse(tokens, bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(program, bag);
    if (bag.hasErrors()) {
      fail("Unexpected COBOL errors:\n" + formatDiagnostics(bag.errors()));
    }
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(generated, options.checkUnusedImports());
    return generated;
  }

  private static PreprocessedSource preprocess(
      String cobol, RunOptions options, DiagnosticBag bag) {
    CopybookResolver resolver =
        (!options.copybookDirs().isEmpty() || !options.copybookLibraries().isEmpty())
            ? new CopybookResolver(
                options.copybookDirs(),
                options.copybookLibraries(),
                List.of(),
                name -> null,
                List.of())
            : null;
    return CopybookExpander.expand(
        options.sourceName(), cobol, options.format(), null, resolver, bag);
  }

  public static void assertStandaloneInvariants(
      GeneratedJava generated, boolean checkUnusedImports) {
    String src = generated.sourceCode();
    String stripped = stripJavaLiteralsAndComments(src);
    assertFalse(
        stripped.contains("package "), "Generated Java must be in unnamed package:\n" + src);
    assertFalse(
        INTERNAL_REF_PATTERN.matcher(stripped).matches(),
        "Generated Java must not reference dev.cblang compiler internals:\n" + src);
    assertFalse(src.contains("\r"), "Generated Java must use LF line endings");
    assertTrue(src.endsWith("\n"), "Generated Java must end with LF");
    for (int i = 0; i < src.length(); i++) {
      char ch = src.charAt(i);
      assertTrue(
          ch <= 0x7F,
          "Generated Java must be pure 7-bit ASCII, found U+" + Integer.toHexString(ch));
    }
    if (checkUnusedImports) {
      assertNoUnusedImports(src, stripped);
    }
  }

  public static void assertNoUnusedImports(String javaSource) {
    assertNoUnusedImports(javaSource, stripJavaLiteralsAndComments(javaSource));
  }

  private static void assertNoUnusedImports(String javaSource, String stripped) {
    int classIdx = stripped.indexOf("public class ");
    assertTrue(classIdx >= 0, "Missing public class declaration");
    String header = stripped.substring(0, classIdx);
    String body = stripped.substring(classIdx);
    for (String line : header.split("\n")) {
      String trimmed = line.trim();
      if (trimmed.startsWith("import ") && trimmed.endsWith(";")) {
        String fqn = trimmed.substring("import ".length(), trimmed.length() - 1).trim();
        String simple = fqn.substring(fqn.lastIndexOf('.') + 1);
        Pattern word = Pattern.compile("\\b" + Pattern.quote(simple) + "\\b");
        assertTrue(
            word.matcher(body).find(), () -> "Unused import '" + fqn + "' in:\n" + javaSource);
      }
    }
  }

  // O(N) linear scanner strips comments and string/char literals without regex backtracking.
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

  private static Path compileStrict(GeneratedJava generated, Path tempDir) throws Exception {
    Path outDir = Files.createTempDirectory(tempDir, "gen-" + generated.className() + "-");
    Path javaFile = outDir.resolve(generated.className() + ".java");
    Files.writeString(javaFile, generated.sourceCode(), StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "System JavaCompiler must be available");
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    boolean success;
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units =
          fileManager.getJavaFileObjectsFromPaths(List.of(javaFile));
      List<String> options =
          List.of(
              "-d",
              outDir.toString(),
              "-classpath",
              outDir + File.pathSeparator + RuntimeClasspath.runtimeEntry(),
              "-encoding",
              "UTF-8",
              "-Xlint:all",
              "-Werror");
      success =
          Boolean.TRUE.equals(
              compiler.getTask(null, fileManager, diagnostics, options, null, units).call());
    }
    if (!success) {
      StringBuilder msg =
          new StringBuilder("javac -Xlint:all -Werror failed for ")
              .append(generated.className())
              .append(":\n");
      for (javax.tools.Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
        msg.append("  ")
            .append(d.getKind())
            .append(" line ")
            .append(d.getLineNumber())
            .append(": ")
            .append(d.getMessage(Locale.ROOT))
            .append('\n');
      }
      msg.append("--- Generated Source ---\n");
      String[] lines = generated.sourceCode().split("\n", -1);
      for (int i = 0; i < lines.length; i++) {
        msg.append(String.format(Locale.ROOT, "%4d: %s%n", i + 1, lines[i]));
      }
      fail(msg.toString());
    }
    return outDir;
  }

  private static RunResult executeIsolated(
      GeneratedJava generated, Path outDir, RunOptions options, List<Diagnostic> warnings)
      throws Exception {
    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    byte[] inBytes = options.stdin().getBytes(StandardCharsets.UTF_8);

    // Use the test classloader as parent so CblRuntimeContext shares exact class identity while
    // compileStrict already verified zero compile-time visibility of compiler internals.
    try (URLClassLoader loader =
            new URLClassLoader(
                new URL[] {outDir.toUri().toURL()}, CobolTestHarness.class.getClassLoader());
        PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(inBytes)) {
      CblConsole console = new CblConsole(in, out, err);
      CblRuntimeContext.Builder ctxBuilder =
          CblRuntimeContext.builder()
              .console(console)
              .env(options.env())
              .fileBindings(options.fileBindings())
              .commandLineArgs(options.args());
      CblRuntimeContext ctx = ctxBuilder.build();

      Class<?> cls = loader.loadClass(generated.className());
      Object instance = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      Method run = cls.getMethod("run");
      run.invoke(instance);
      int rc = (int) cls.getMethod("getReturnCode").invoke(instance);
      return new RunResult(
          outBuf.toString(StandardCharsets.UTF_8),
          errBuf.toString(StandardCharsets.UTF_8),
          rc,
          generated.sourceCode(),
          warnings);
    }
  }

  private static String formatDiagnostics(List<Diagnostic> diagnostics) {
    StringBuilder sb = new StringBuilder();
    for (Diagnostic d : diagnostics) {
      sb.append("  ").append(d.format()).append('\n');
    }
    return sb.toString();
  }

  // -------------------------------------------------------------------------
  // Fixed-Format COBOL Line Helpers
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

  public static String comment(String text) {
    return "      * " + text;
  }

  public static String cont(String text) {
    if (text.length() > 61) {
      throw new IllegalArgumentException(
          "Continuation line exceeds column 72 (length=" + (11 + text.length()) + "): " + text);
    }
    return "      -    " + text;
  }

  public static String padTo71(String line) {
    if (line.length() > 71) {
      throw new IllegalArgumentException("Line exceeds 71 chars: " + line.length());
    }
    return line + " ".repeat(71 - line.length());
  }

  public static String padTo72(String line) {
    if (line.length() > 72) {
      throw new IllegalArgumentException("Line exceeds 72 chars: " + line.length());
    }
    return line + " ".repeat(72 - line.length());
  }

  public static String lines(String... lines) {
    return String.join("\n", lines) + "\n";
  }

  public static String lines(List<String> lines) {
    return String.join("\n", lines) + "\n";
  }

  public static String minimalProgram(String programId, String... procLines) {
    StringBuilder sb = new StringBuilder();
    sb.append(areaA("IDENTIFICATION DIVISION.")).append('\n');
    sb.append(areaA("PROGRAM-ID. ")).append(programId).append(".\n");
    sb.append(areaA("PROCEDURE DIVISION.")).append('\n');
    for (String line : procLines) {
      sb.append(line).append('\n');
    }
    return sb.toString();
  }

  public static String programWithWs(String programId, String wsLines, String procLines) {
    return lines(
        areaA("IDENTIFICATION DIVISION."),
        areaA("PROGRAM-ID. " + programId + "."),
        areaA("DATA DIVISION."),
        areaA("WORKING-STORAGE SECTION."),
        wsLines,
        areaA("PROCEDURE DIVISION."),
        procLines);
  }

  public static String programWithWs(
      String programId, List<String> wsLines, List<String> procLines) {
    StringBuilder sb = new StringBuilder();
    sb.append(areaA("IDENTIFICATION DIVISION.")).append('\n');
    sb.append(areaA("PROGRAM-ID. ")).append(programId).append(".\n");
    sb.append(areaA("DATA DIVISION.")).append('\n');
    sb.append(areaA("WORKING-STORAGE SECTION.")).append('\n');
    for (String ws : wsLines) {
      sb.append(ws).append('\n');
    }
    sb.append(areaA("PROCEDURE DIVISION.")).append('\n');
    for (String p : procLines) {
      sb.append(p).append('\n');
    }
    return sb.toString();
  }
}
