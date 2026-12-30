package dev.cblang.codegen;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.cblang.ast.AddStmt;
import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.DisplayStmt;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.Operand;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Program;
import dev.cblang.ast.Statement;
import dev.cblang.ast.StopRunStmt;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.SubtractStmt;
import dev.cblang.ast.Usage;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.compiler.RunResult;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.frontend.FixedFormatPreprocessor;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.runtime.call.CblArg;
import dev.cblang.runtime.call.CblLinkageException;
import dev.cblang.runtime.call.CblSlice;
import dev.cblang.runtime.call.CblSubprogram;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.io.CblConsole;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.ResolvedDataItem;
import dev.cblang.semantic.SemanticAnalyzer;
import dev.cblang.semantic.StorageKind;
import dev.cblang.semantic.SymbolTable;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class JavaCodeGeneratorTest {

  private static final SourceSpan SPAN = new SourceSpan("direct.cbl", 1, 8, 1, 20);

  @TempDir Path tempDir;

  private static String areaA(String text) {
    return "       " + text;
  }

  private static String areaB(String text) {
    return "           " + text;
  }

  private static String fixedLines(String... lines) {
    return String.join("\n", lines);
  }

  private static String programWithWs(String programId, String wsLines, String procLines) {
    return fixedLines(
        areaA("IDENTIFICATION DIVISION."),
        areaA("PROGRAM-ID. " + programId + "."),
        areaA("DATA DIVISION."),
        areaA("WORKING-STORAGE SECTION."),
        wsLines,
        areaA("PROCEDURE DIVISION."),
        procLines);
  }

  private static GeneratedJava transpile(String cobolSource) {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource preprocessed =
        FixedFormatPreprocessor.preprocess("test.cbl", cobolSource, bag);
    List<Token> tokens = Lexer.tokenize(preprocessed, bag);
    Program program = Parser.parse(tokens, bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(program, bag);
    if (bag.hasErrors()) {
      StringBuilder sb = new StringBuilder("Unexpected COBOL errors:\n");
      for (Diagnostic d : bag.errors()) {
        sb.append("  ").append(d.format()).append('\n');
      }
      fail(sb.toString());
    }
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(generated);
    return generated;
  }

  private static void assertStandaloneInvariants(GeneratedJava generated) {
    String src = generated.sourceCode();
    assertFalse(src.contains("package "), "Generated Java must be in unnamed package:\n" + src);
    assertFalse(
        src.matches("(?s).*\\bdev\\.cblang\\.(?!runtime\\.).*"),
        "Generated Java must have zero compiler-internal dev.cblang references:\n" + src);
    assertFalse(src.contains("\r"), "Generated Java must use LF line endings");
    assertTrue(src.endsWith("\n"), "Generated Java must end with LF");
    for (int i = 0; i < src.length(); i++) {
      char ch = src.charAt(i);
      assertTrue(
          ch <= 0x7F,
          "Generated Java must be pure 7-bit ASCII, found U+" + Integer.toHexString(ch));
    }
  }

  private Path compileIsolated(GeneratedJava generated) throws Exception {
    Path dir = Files.createTempDirectory(tempDir, "gen-");
    Path javaFile = dir.resolve(generated.className() + ".java");
    Files.writeString(javaFile, generated.sourceCode(), StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertTrue(compiler != null, "System JavaCompiler must be available");
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    boolean success;
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units =
          fileManager.getJavaFileObjectsFromPaths(List.of(javaFile));
      List<String> options =
          List.of(
              "-d",
              dir.toString(),
              "-classpath",
              dir + File.pathSeparator + RuntimeClasspath.runtimeEntry(),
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
          new StringBuilder("javac compilation failed for ")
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
    return dir;
  }

  private String compileAndRun(GeneratedJava generated) throws Exception {
    Path dir = compileIsolated(generated);
    return runIsolated(dir, generated.className());
  }

  private String runIsolated(Path dir, String className) throws Exception {
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> cls = Class.forName(className, true, loader);
      Method main = cls.getMethod("main", String[].class);
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      synchronized (System.out) {
        PrintStream prev = System.out;
        try (PrintStream capture = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          System.setOut(capture);
          main.invoke(null, (Object) new String[0]);
        } finally {
          System.setOut(prev);
        }
      }
      return baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
  }

  private Throwable compileAndExpectRuntimeFailure(GeneratedJava generated) throws Exception {
    Path dir = compileIsolated(generated);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> cls = Class.forName(generated.className(), true, loader);
      Method main = cls.getMethod("main", String[].class);
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      synchronized (System.out) {
        PrintStream prev = System.out;
        try (PrintStream capture = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          System.setOut(capture);
          InvocationTargetException ex =
              assertThrows(
                  InvocationTargetException.class, () -> main.invoke(null, (Object) new String[0]));
          return ex.getCause();
        } finally {
          System.setOut(prev);
        }
      }
    }
  }

  @Test
  void emitsCleanStandaloneHelloWorldWithZeroImportsAndZeroHelpers() throws Exception {
    String cobol =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. HELLO-WORLD."),
            areaA("PROCEDURE DIVISION."),
            areaB("DISPLAY \"Hello, World!\"."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(cobol);
    assertEquals("HelloWorld", gen.className());
    assertTrue(
        gen.sourceCode().contains("import dev.cblang.runtime.config.CblRuntimeContext;"),
        "Hello World should import CblRuntimeContext");
    assertFalse(
        gen.sourceCode().contains("import java."), "Hello World must have zero JDK imports");
    assertFalse(
        gen.sourceCode().contains("import dev.cblang.runtime.data."),
        "Hello World must not import unused data helpers");
    assertFalse(
        gen.sourceCode().contains("private static"), "Hello World must have zero helper methods");
    assertNoUnusedImports(gen);
    assertEquals(gen, transpile(cobol), "Code generation must be deterministic");
    assertEquals("Hello, World!\n", compileAndRun(gen));

    // Empty PROCEDURE DIVISION also compiles and runs cleanly.
    String emptyProc =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. EMPTY-PROG."),
            areaA("PROCEDURE DIVISION."));
    GeneratedJava emptyGen = transpile(emptyProc);
    assertTrue(
        emptyGen.sourceCode().contains("import dev.cblang.runtime.config.CblRuntimeContext;"));
    assertFalse(emptyGen.sourceCode().contains("import java."));
    assertNoUnusedImports(emptyGen);
    assertEquals("", compileAndRun(emptyGen));

    // Null and defensive contract checks.
    assertThrows(NullPointerException.class, () -> JavaCodeGenerator.generate(null));
    assertThrows(NullPointerException.class, () -> new GeneratedJava(null, ""));
    assertThrows(IllegalArgumentException.class, () -> new GeneratedJava("   ", ""));
    assertThrows(NullPointerException.class, () -> new GeneratedJava("Foo", null));

    // Direct AST with unresolved identifier fails cleanly with IllegalArgumentException.
    Program broken =
        new Program(
            "BROKEN",
            SPAN,
            List.of(),
            List.of(new DisplayStmt(List.of(new IdentifierRef("MISSING", SPAN)), false, SPAN)),
            SPAN);
    AnalyzedProgram brokenAnalyzed = new AnalyzedProgram(broken, "Broken", SymbolTable.empty());
    assertThrows(IllegalArgumentException.class, () -> JavaCodeGenerator.generate(brokenAnalyzed));
  }

  @Test
  void generatesDisplayFormattingAcrossAllTypesLiteralsAndNoAdvancing() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-X PIC X(5) VALUE \"HI\"."),
            areaA("01 WS-A PIC A(4) VALUE \"AB\"."),
            areaA("01 WS-U4 PIC 9(4) VALUE 42."),
            areaA("01 WS-U0 PIC 9(4)."),
            areaA("01 WS-S4 PIC S9(4) VALUE -42."),
            areaA("01 WS-S4P PIC S9(4) VALUE 42."),
            areaA("01 WS-D32 PIC 9(3)V99 VALUE 12.34."),
            areaA("01 WS-SD32 PIC S9(3)V99 VALUE -12.34."),
            areaA("01 WS-V2 PIC V9(2) VALUE .25."),
            areaA("01 WS-SV2 PIC SV9(2) VALUE -.25."),
            areaA("01 WS-SV0 PIC SV9(2) VALUE -0.00."),
            areaA("01 WS-TINY PIC 9(1)V9(7) VALUE 0.0000001."),
            areaA("01 WS-TINY0 PIC 9(1)V9(7)."),
            areaA("01 WS-C3 PIC S9(4) COMP-3 VALUE -7."),
            areaA("01 WS-W19 PIC 9(19) VALUE 1234567890123456789."),
            areaA("01 WS-F COMP-1 VALUE 1.5."),
            areaA("01 WS-D COMP-2 VALUE 2.5."));
    String proc =
        fixedLines(
            areaB("DISPLAY \"[\" WS-X \"][\" WS-A \"]\"."),
            areaB("DISPLAY WS-U4 \"|\" WS-U0 \"|\" WS-S4 \"|\" WS-S4P."),
            areaB("DISPLAY WS-D32 \"|\" WS-SD32 \"|\" WS-V2 \"|\" WS-SV2 \"|\" WS-SV0."),
            areaB("DISPLAY WS-TINY \"|\" WS-TINY0 \"|\" WS-C3 \"|\" WS-W19."),
            areaB("DISPLAY WS-F WS-D."),
            areaB("DISPLAY +42 \"|\" -42 \"|\" 0042 \"|\" .5 \"|\" -.5"),
            areaB("    \"|\" 3.140 \"|\" -0 \"|\" -0.00."),
            areaB("DISPLAY \"A\" SPACE \"B\" ZERO \"C\"."),
            areaB("DISPLAY \"PART1-\" WITH NO ADVANCING."),
            areaB("DISPLAY \"PART2\"."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("DISP-MATRIX", ws, proc));
    String expected =
        String.join(
                "\n",
                "[HI   ][AB  ]",
                "0042|0000|-0042|0042",
                "012.34|-012.34|.25|-.25|.00",
                "0.0000001|0.0000000|-0007|1234567890123456789",
                "1.52.5",
                "42|-42|42|0.5|-0.5|3.140|0|0.00",
                "A B0C",
                "PART1-PART2")
            + "\n";
    assertEquals(expected, compileAndRun(gen));
  }

  @Test
  void generatesInitialValuesAndMoveSemanticsWithTruncationPaddingAndAliasing() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-WIDE-INIT PIC 9(2) VALUE 9999."),
            areaA("01 WS-FRAC-INIT PIC 9(3) VALUE 1.99."),
            areaA("01 WS-NEGZ-INIT PIC 9(3)V99 VALUE -0.00."),
            areaA("01 WS-X6 PIC X(6)."),
            areaA("01 WS-X2 PIC X(2)."),
            areaA("01 WS-A4 PIC A(4) VALUE \"ABCDEF\"."),
            areaA("01 WS-S4 PIC S9(4) VALUE -42."),
            areaA("01 WS-U3 PIC 9(3)."),
            areaA("01 WS-C3 PIC S9(4) COMP-3 VALUE -15."),
            areaA("01 WS-DEC PIC 9(2)V99."),
            areaA("01 WS-SDEC PIC S9(2)V99 VALUE -12.34."),
            areaA("01 WS-F COMP-1 VALUE 0.29."),
            areaA("01 WS-D COMP-2 VALUE 100000000000000000000."),
            areaA("01 WS-L4 PIC 9(4)."),
            areaA("01 WS-B4 PIC 9(4) VALUE 77."));
    String proc =
        fixedLines(
            areaB("DISPLAY WS-WIDE-INIT \"|\" WS-FRAC-INIT"),
            areaB("    \"|\" WS-NEGZ-INIT \"|\" WS-A4."),
            // Integer numeric (signed LONG, COMP-3, integer NumericLiteral) -> PIC X(n)
            areaB("MOVE WS-S4 TO WS-X6 WS-X2."),
            areaB("DISPLAY \"[\" WS-X6 \"][\" WS-X2 \"]\"."),
            areaB("MOVE WS-C3 TO WS-X6."),
            areaB("DISPLAY \"[\" WS-X6 \"]\"."),
            areaB("MOVE -42 TO WS-X6."),
            areaB("DISPLAY \"[\" WS-X6 \"]\"."),
            areaB("MOVE 007 TO WS-X6."),
            areaB("DISPLAY \"[\" WS-X6 \"]\"."),
            // Float 0.29f -> PIC 9(2)V99 must preserve 00.29 (not 00.28!)
            areaB("MOVE WS-F TO WS-DEC."),
            areaB("DISPLAY WS-DEC."),
            // Double 1e20 -> PIC 9(4) must left-truncate to 0000 (not Long.MAX_VALUE!)
            areaB("MOVE WS-D TO WS-L4."),
            areaB("DISPLAY WS-L4."),
            // Signed negative -> unsigned strips sign & left-truncates
            areaB("MOVE WS-SDEC TO WS-DEC WS-U3."),
            areaB("DISPLAY WS-DEC \"|\" WS-U3."),
            // Heterogeneous multi-target aliasing: MOVE WS-B4 TO WS-B4 WS-X6 WS-DEC WS-F
            areaB("MOVE 1234 TO WS-B4."),
            areaB("MOVE WS-B4 TO WS-B4 WS-U3 WS-X6 WS-DEC WS-F."),
            areaB("DISPLAY WS-B4 \"|\" WS-U3 \"|[\" WS-X6 \"]|\" WS-DEC \"|\" WS-F."),
            // Figurative moves
            areaB("MOVE ZERO TO WS-X6 WS-U3 WS-DEC WS-F WS-D."),
            areaB("DISPLAY \"[\" WS-X6 \"]|\" WS-U3 \"|\" WS-DEC \"|\" WS-F \"|\" WS-D."),
            areaB("MOVE SPACE TO WS-X6 WS-A4."),
            areaB("DISPLAY \"[\" WS-X6 \"][\" WS-A4 \"]\"."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("MOVE-MATRIX", ws, proc));
    String expected =
        String.join(
                "\n",
                "99|001|000.00|ABCD",
                "[0042  ][00]",
                "[0015  ]",
                "[42    ]",
                "[007   ]",
                "00.29",
                "0000",
                "12.34|012",
                "1234|234|[1234  ]|34.00|1234.0",
                "[000000]|000|00.00|0.0|0.0",
                "[      ][    ]")
            + "\n";
    assertEquals(expected, compileAndRun(gen));
  }

  @Test
  void generatesAddSubtractMultiplyWithAliasingAndPrecision() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-A PIC 9(4) VALUE 10."),
            areaA("01 WS-B PIC 9(4) VALUE 5."),
            areaA("01 WS-C PIC S9(4)."),
            areaA("01 WS-D PIC S9(4)."),
            areaA("01 WS-L18 PIC 9(18) VALUE 500000000000000000."),
            areaA("01 WS-W40 PIC 9(40)"),
            areaB("VALUE 1000000000000000000000000000000000000001."),
            areaA("01 WS-C3 PIC S9(5)V99 COMP-3 VALUE 12.35."),
            areaA("01 WS-F1 COMP-2 VALUE 10.0."),
            areaA("01 WS-F2 COMP-2 VALUE 3.0."),
            areaA("01 WS-F3 COMP-2 VALUE 2.0."),
            areaA("01 WS-FR COMP-2."));
    String proc =
        fixedLines(
            // ADD aliasing: ADD A TO A B -> A=20, B=15
            areaB("ADD WS-A TO WS-A WS-B."),
            areaB("DISPLAY WS-A \"|\" WS-B."),
            // ADD A TO A A -> initial A=20 added twice -> 60
            areaB("ADD WS-A TO WS-A WS-A."),
            areaB("DISPLAY WS-A."),
            // ADD Form 3: ADD a1 a2 TO b GIVING c d
            areaB("ADD 1 2 TO WS-B GIVING WS-C WS-D."),
            areaB("DISPLAY WS-C \"|\" WS-D."),
            // SUBTRACT aliasing: SUBTRACT B FROM B A (B=15, A=60 -> B=0, A=45)
            areaB("SUBTRACT WS-B FROM WS-B WS-A."),
            areaB("DISPLAY WS-B \"|\" WS-A."),
            // SUBTRACT multi-subtrahend in double mode must parenthesize: 10 - (3 + 2) = 5.0
            areaB("SUBTRACT WS-F2 WS-F3 FROM WS-F1 GIVING WS-FR."),
            areaB("DISPLAY WS-FR."),
            // MULTIPLY aliasing: MULTIPLY A BY A B (A=45, B=0 -> move 3 to B first; A=4 -> A=16,
            // B=12)
            areaB("MOVE 4 TO WS-A."),
            areaB("MOVE 3 TO WS-B."),
            areaB("MULTIPLY WS-A BY WS-A WS-B."),
            areaB("DISPLAY WS-A \"|\" WS-B."),
            // PIC 9(18) non-wraparound: 5e17 * 20 = 1e19 -> left-truncated mod 10^18 = 0
            areaB("MULTIPLY 20 BY WS-L18."),
            areaB("DISPLAY WS-L18."),
            // PIC 9(40) exact addition
            areaB("ADD 9 TO WS-W40."),
            areaB("DISPLAY WS-W40."),
            // COMP-3 exact arithmetic
            areaB("ADD 0.65 TO WS-C3."),
            areaB("DISPLAY WS-C3."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("ARITH-OPS", ws, proc));
    String expected =
        String.join(
                "\n",
                "0020|0015",
                "0060",
                "0018|0018",
                "0000|0045",
                "5.0",
                "0016|0012",
                "000000000000000000",
                "1000000000000000000000000000000000000010",
                "00013.00")
            + "\n";
    assertEquals(expected, compileAndRun(gen));
  }

  @Test
  void generatesDivideAllFormsRemainderAliasingAndZeroDivision() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-A PIC S9(3) VALUE 10."),
            areaA("01 WS-B PIC S9(3) VALUE 3."),
            areaA("01 WS-Q PIC S9(3)."),
            areaA("01 WS-R PIC S9(3)."),
            areaA("01 WS-UQ2 PIC 9(2)."),
            areaA("01 WS-UR2 PIC 9(2)."),
            areaA("01 WS-SR2 PIC S9(2)."),
            areaA("01 WS-SR4 PIC S9(4)."),
            areaA("01 WS-QD PIC 9(2)V9."),
            areaA("01 WS-RD PIC 9(2)V99."),
            areaA("01 WS-SRD PIC S9(2)V99."),
            areaA("01 WS-UQC3 PIC 9(2)V9 COMP-3."),
            areaA("01 WS-SRC3 PIC S9(2)V99 COMP-3."),
            areaA("01 WS-QV2 PIC V9(2)."),
            areaA("01 WS-F1 COMP-1."),
            areaA("01 WS-DFQ COMP-2."),
            areaA("01 WS-DFR COMP-2."),
            areaA("01 WS-D1 COMP-2 VALUE 1.0."),
            areaA("01 WS-D2 COMP-2 VALUE 2.0."),
            areaA("01 WS-D3 COMP-2 VALUE 3.0."),
            areaA("01 WS-D10 COMP-2 VALUE 10.0."),
            areaA("01 WS-DN10 COMP-2 VALUE -10.0."),
            areaA("01 WS-D1000 COMP-2 VALUE 1000.0."),
            areaA("01 WS-W40 PIC 9(40)"),
            areaB("VALUE 1234567890123456789012345678901234567899."),
            areaA("01 WS-Q40 PIC 9(40)."),
            areaA("01 WS-R40 PIC 9(40)."),
            areaA("01 WS-X PIC 9(3) VALUE 12."),
            areaA("01 WS-Y PIC 9(3) VALUE 3."));
    String proc =
        fixedLines(
            // Form 1: DIVIDE INTO with aliasing (DIVIDE Y INTO Y X -> Y=1, X=4)
            areaB("DIVIDE WS-Y INTO WS-Y WS-X."),
            areaB("DISPLAY WS-Y \"|\" WS-X."),
            // Form 2/3: DIVIDE BY GIVING REMAINDER with aliasing (A=10, B=3 -> A=3, B=1)
            areaB("DIVIDE WS-A BY WS-B GIVING WS-A REMAINDER WS-B."),
            areaB("DISPLAY WS-A \"|\" WS-B."),
            // Extreme aliasing: DIVIDE 10 BY 3 GIVING Q REMAINDER Q -> Q ends up with remainder 1
            areaB("DIVIDE 10 BY 3 GIVING WS-Q REMAINDER WS-Q."),
            areaB("DISPLAY WS-Q."),
            // Negative dividend & decimal quotient/remainder
            areaB("DIVIDE 3 INTO -10 GIVING WS-Q REMAINDER WS-R."),
            areaB("DISPLAY WS-Q \"|\" WS-R."),
            areaB("DIVIDE 3 INTO 10 GIVING WS-QD REMAINDER WS-RD."),
            areaB("DISPLAY WS-QD \"|\" WS-RD."),
            // Unsigned & narrow/left-truncated Q must compute REMAINDER from signed scale-truncated
            // quotient
            areaB("DIVIDE 3 INTO -10 GIVING WS-UQ2 REMAINDER WS-SR2."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SR2."),
            areaB("DIVIDE -3 INTO 10 GIVING WS-UQ2 REMAINDER WS-SR2."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SR2."),
            areaB("DIVIDE 3 INTO -10 GIVING WS-UQ2 REMAINDER WS-UR2."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-UR2."),
            areaB("DIVIDE 3 INTO -10 GIVING WS-QD REMAINDER WS-SRD."),
            areaB("DISPLAY WS-QD \"|\" WS-SRD."),
            areaB("DIVIDE 3.2 INTO -10.5 GIVING WS-UQC3 REMAINDER WS-SRC3."),
            areaB("DISPLAY WS-UQC3 \"|\" WS-SRC3."),
            areaB("DIVIDE 0.3 INTO -1 GIVING WS-UQ2 REMAINDER WS-SRD."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SRD."),
            areaB("DIVIDE 3 INTO 1000 GIVING WS-UQ2 REMAINDER WS-SR4."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SR4."),
            areaB("DIVIDE 3 INTO 10 GIVING WS-QV2 REMAINDER WS-SRD."),
            areaB("DISPLAY WS-QV2 \"|\" WS-SRD."),
            // Same intermediate-quotient REMAINDER rules in COMP-2 (useDouble) mode
            areaB("DIVIDE WS-D3 INTO WS-DN10 GIVING WS-UQ2 REMAINDER WS-SR2."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SR2."),
            areaB("DIVIDE WS-D3 INTO WS-DN10 GIVING WS-QD REMAINDER WS-SRD."),
            areaB("DISPLAY WS-QD \"|\" WS-SRD."),
            areaB("DIVIDE WS-D3 INTO WS-D1000 GIVING WS-UQ2 REMAINDER WS-SR4."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-SR4."),
            areaB("DIVIDE WS-D3 INTO WS-D10 GIVING WS-QV2 REMAINDER WS-SRD."),
            areaB("DISPLAY WS-QV2 \"|\" WS-SRD."),
            areaB("DIVIDE WS-D3 INTO WS-DN10 GIVING WS-UQ2 REMAINDER WS-DFR."),
            areaB("DISPLAY WS-UQ2 \"|\" WS-DFR."),
            // Floating-point GIVING & REMAINDER pairs (verifies zero -Xlint:cast warnings too)
            areaB("DIVIDE 2 INTO 1 GIVING WS-F1 REMAINDER WS-DFR."),
            areaB("DISPLAY WS-F1 \"|\" WS-DFR."),
            areaB("DIVIDE 2 INTO 1 GIVING WS-DFQ REMAINDER WS-F1."),
            areaB("DISPLAY WS-DFQ \"|\" WS-F1."),
            areaB("DIVIDE WS-D2 INTO WS-D1 GIVING WS-F1 REMAINDER WS-DFR."),
            areaB("DISPLAY WS-F1 \"|\" WS-DFR."),
            areaB("DIVIDE WS-D2 INTO WS-D1 GIVING WS-DFQ REMAINDER WS-F1."),
            areaB("DISPLAY WS-DFQ \"|\" WS-F1."),
            // DIVIDE 2 INTO 1 GIVING COMP-1 must yield 0.5 (not 0.0!)
            areaB("DIVIDE 2 INTO 1 GIVING WS-F1."),
            areaB("DISPLAY WS-F1."),
            // Exact 40-digit DIVIDE ... REMAINDER (no DECIMAL128 34-digit corruption)
            areaB("DIVIDE 1 INTO WS-W40 GIVING WS-Q40 REMAINDER WS-R40."),
            areaB("DISPLAY WS-Q40 \"|\" WS-R40."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("DIV-OPS", ws, proc));
    String expected =
        String.join(
                "\n",
                "001|004",
                "003|001",
                "001",
                "-003|-001",
                "03.3|00.10",
                "03|-01",
                "03|01",
                "03|01",
                "03.3|-00.10",
                "03.2|-00.26",
                "03|-00.10",
                "33|0001",
                ".33|00.01",
                "03|-01",
                "03.3|-00.10",
                "33|0001",
                ".33|00.01",
                "03|-1.0",
                "0.5|0.0",
                "0.5|0.0",
                "0.5|0.0",
                "0.5|0.0",
                "0.5",
                "1234567890123456789012345678901234567899|0000000000000000000000000000000000000000")
            + "\n";
    assertEquals(expected, compileAndRun(gen));

    // Atomic failure: COMP-1 / COMP-2 quotient overflow with fixed-point REMAINDER must throw
    // ArithmeticException WITHOUT mutating Q or R.
    GeneratedJava atomicFloat =
        transpile(
            programWithWs(
                "DIV-OVF-FLT",
                fixedLines(
                    areaA("01 H40 PIC 9(40)"),
                    areaB("VALUE 1000000000000000000000000000000000000000."),
                    areaA("01 Q COMP-1 VALUE 7.5."),
                    areaA("01 R PIC 9(4) VALUE 88.")),
                fixedLines(areaB("DIVIDE 1 INTO H40 GIVING Q REMAINDER R."), areaB("STOP RUN."))));
    assertDivideRemainderAtomicFailure(atomicFloat, "q", 7.5f, "r", 88L);

    GeneratedJava atomicDouble =
        transpile(
            programWithWs(
                "DIV-OVF-DBL",
                fixedLines(
                    areaA("01 D1 COMP-2 VALUE 10.0."),
                    areaA("01 D2 COMP-2 VALUE 10.0."),
                    areaA("01 Q COMP-2 VALUE 7.5."),
                    areaA("01 R PIC 9(4) VALUE 88.")),
                fixedLines(
                    areaB("COMPUTE D1 = D1 ** 300."),
                    areaB("COMPUTE D2 = D2 ** -300."),
                    areaB("DIVIDE D2 INTO D1 GIVING Q REMAINDER R."),
                    areaB("STOP RUN."))));
    assertDivideRemainderAtomicFailure(atomicDouble, "q", 7.5d, "r", 88L);

    // Division by zero must throw java.lang.ArithmeticException across LONG, BIG_DECIMAL, COMP-1,
    // COMP-2.
    String[][] divZeroCases = {
      {
        "01 WS-Z PIC 9(2) VALUE 0.\n" + areaA("01 WS-N PIC 9(2) VALUE 10."),
        "DIVIDE WS-Z INTO WS-N."
      },
      {
        "01 WS-Z PIC 9(2)V9 VALUE 0.\n" + areaA("01 WS-N PIC 9(2)V9 VALUE 10."),
        "DIVIDE WS-Z INTO WS-N."
      },
      {"01 WS-Z COMP-1 VALUE 0.\n" + areaA("01 WS-N COMP-1 VALUE 10."), "DIVIDE WS-Z INTO WS-N."},
      {"01 WS-Z COMP-2 VALUE 0.\n" + areaA("01 WS-N COMP-2 VALUE 10."), "DIVIDE WS-Z INTO WS-N."}
    };
    for (int i = 0; i < divZeroCases.length; i++) {
      GeneratedJava dz =
          transpile(
              programWithWs("DIV-ZERO-" + i, areaA(divZeroCases[i][0]), areaB(divZeroCases[i][1])));
      Throwable cause = compileAndExpectRuntimeFailure(dz);
      assertInstanceOf(
          ArithmeticException.class, cause, "Case " + i + " must throw ArithmeticException");
    }
  }

  private void assertDivideRemainderAtomicFailure(
      GeneratedJava generated,
      String qFieldName,
      Object expectedQ,
      String rFieldName,
      Object expectedR)
      throws Exception {
    Path dir = compileIsolated(generated);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL(), RuntimeClasspath.runtimeEntry().toUri().toURL()},
            ClassLoader.getPlatformClassLoader())) {
      Class<?> cls = Class.forName(generated.className(), true, loader);
      Object instance = cls.getDeclaredConstructor().newInstance();
      Method run = cls.getMethod("run");
      InvocationTargetException ex =
          assertThrows(InvocationTargetException.class, () -> run.invoke(instance));
      assertInstanceOf(ArithmeticException.class, ex.getCause());
      Field qField = cls.getDeclaredField(qFieldName);
      Field rField = cls.getDeclaredField(rFieldName);
      qField.setAccessible(true);
      rField.setAccessible(true);
      assertEquals(
          expectedQ, qField.get(instance), "qTarget must not be mutated on overflow failure");
      assertEquals(
          expectedR, rField.get(instance), "rTarget must not be mutated on overflow failure");
    }
  }

  @Test
  void generatesComputePrecedenceAssociativityDecimalAndPowEdgeCases() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-R1 PIC S9(6)V9(4)."),
            areaA("01 WS-R2 PIC S9(6)V9(4)."),
            areaA("01 WS-BIG PIC 9(35)."),
            areaA("01 WS-SIGN PIC S9(2)."),
            areaA("01 WS-L4 PIC 9(4)."),
            areaA("01 WS-D42 PIC 9(4)V9(2)."),
            areaA("01 WS-D22 PIC 9(2)V9(2)."),
            areaA("01 WS-N PIC S9(4) VALUE 5."),
            areaA("01 WS-F COMP-2 VALUE 5.0."),
            areaA("01 WS-FR COMP-2."));
    String proc =
        fixedLines(
            // Left-associative **: 2 ** 3 ** 2 = 64; unary tighter than **: -2 ** 2 = 4; 2 ** -3 =
            // 0.125
            areaB("COMPUTE WS-R1 = 2 ** 3 ** 2."),
            areaB("DISPLAY WS-R1."),
            areaB("COMPUTE WS-R1 = -2 ** 2."),
            areaB("DISPLAY WS-R1."),
            areaB("COMPUTE WS-R1 = 2 ** -3."),
            areaB("DISPLAY WS-R1."),
            // Double unary -- in both BigDecimal and double modes
            areaB("COMPUTE WS-R1 = - - WS-N."),
            areaB("COMPUTE WS-FR = - - WS-F."),
            areaB("DISPLAY WS-R1 \"|\" WS-FR."),
            // Exact intermediate division: (1 / 2) * 10 = 5
            areaB("COMPUTE WS-R1 WS-R2 = (1 / 2) * 10."),
            areaB("DISPLAY WS-R1 \"|\" WS-R2."),
            // Valid ** edge cases: 0**0=1, 0**5=0, (-2)**3=-8, 4**0.5=2, 2**100, 1**2e9=1,
            // (-1)**2000000001=-1
            areaB("COMPUTE WS-R1 = 0 ** 0."),
            areaB("COMPUTE WS-R2 = 0 ** 5."),
            areaB("DISPLAY WS-R1 \"|\" WS-R2."),
            areaB("COMPUTE WS-R1 = (-2) ** 3."),
            areaB("COMPUTE WS-R2 = 4 ** 0.5."),
            areaB("DISPLAY WS-R1 \"|\" WS-R2."),
            areaB("COMPUTE WS-BIG = 2 ** 100."),
            areaB("DISPLAY WS-BIG."),
            areaB("COMPUTE WS-SIGN = 1 ** 2000000000."),
            areaB("DISPLAY WS-SIGN."),
            areaB("COMPUTE WS-SIGN = (-1) ** 2000000001."),
            areaB("DISPLAY WS-SIGN."),
            // O(1) large-scale BigDecimal fitting & (-1) ** large-power parity (no
            // hang/OOM/overflow)
            areaB("COMPUTE WS-L4 = 10 ** 999999999."),
            areaB("COMPUTE WS-D42 = 10 ** 999999999."),
            areaB("DISPLAY WS-L4 \"|\" WS-D42."),
            areaB("COMPUTE WS-D22 = 10 ** -999999999."),
            areaB("DISPLAY WS-D22."),
            areaB("COMPUTE WS-D22 = 0.0001 ** 1000000."),
            areaB("DISPLAY WS-D22."),
            areaB("COMPUTE WS-SIGN = (-1) ** (10 ** 10000000)."),
            areaB("DISPLAY WS-SIGN."),
            // Negative zero normalization on float compute: -0.0 -> 0.0
            areaB("COMPUTE WS-FR = -(WS-F - WS-F)."),
            areaB("DISPLAY WS-FR."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("COMPUTE-OPS", ws, proc));
    String expected =
        String.join(
                "\n",
                "000064.0000",
                "000004.0000",
                "000000.1250",
                "000005.0000|5.0",
                "000005.0000|000005.0000",
                "000001.0000|000000.0000",
                "-000008.0000|000002.0000",
                "00001267650600228229401496703205376",
                "01",
                "-01",
                "0000|0000.00",
                "00.00",
                "00.00",
                "01",
                "0.0")
            + "\n";
    assertEquals(expected, compileAndRun(gen));

    // Failing COMPUTE edge cases must throw ArithmeticException (no silent NaN on infinite
    // exponents).
    String[] badExprs = {
      "COMPUTE WS-R = 0 ** -1.",
      "COMPUTE WS-R = (-2) ** 0.5.",
      "COMPUTE WS-R = 2 ** 2000000000.",
      "COMPUTE WS-F = 1.0 / (WS-F - WS-F).",
      "COMPUTE WS-F = (WS-F - WS-F) ** -1.",
      "COMPUTE WS-F = (-WS-F) ** 0.5.",
      "COMPUTE WS-F = (-1.0) ** (WS-F10 ** 309).",
      "COMPUTE WS-F = 1.0 ** (WS-F10 ** 309)."
    };
    for (int i = 0; i < badExprs.length; i++) {
      String badWs =
          fixedLines(
              areaA("01 WS-R PIC S9(6)V99."),
              areaA("01 WS-F COMP-2 VALUE 2.0."),
              areaA("01 WS-F10 COMP-2 VALUE 10.0."));
      GeneratedJava bad = transpile(programWithWs("COMPUTE-ERR-" + i, badWs, areaB(badExprs[i])));
      Throwable cause = compileAndExpectRuntimeFailure(bad);
      assertInstanceOf(
          ArithmeticException.class,
          cause,
          "Expr " + badExprs[i] + " must throw ArithmeticException");
    }
  }

  @Test
  void generatesIfElsePeriodTerminationAndAllComparisonMatrices() throws Exception {
    String ws =
        fixedLines(
            areaA("01 WS-N1 PIC 9(3) VALUE 10."),
            areaA("01 WS-D1 PIC 9(2)V99 VALUE 1.50."),
            areaA("01 WS-D2 PIC 9(2)V9 VALUE 1.5."),
            areaA("01 WS-F COMP-2 VALUE 0.1."),
            areaA("01 WS-Z COMP-2 VALUE -0.0."),
            areaA("01 WS-X5 PIC X(5) VALUE \"HI\"."),
            areaA("01 WS-XS PIC X(4) VALUE SPACE."),
            areaA("01 WS-XZ PIC X(4) VALUE ZERO."));
    String proc =
        fixedLines(
            // BigDecimal compareTo across scales (1.50 == 1.5)
            areaB("IF WS-D1 = WS-D2 DISPLAY \"BD-EQ\" ELSE DISPLAY \"BD-NE\" END-IF."),
            // Float/double comparisons: 0.1 == 0.1, -0.0 == 0
            areaB("IF WS-F = 0.1 AND WS-Z = 0 DISPLAY \"FP-EQ\" END-IF."),
            // Right-space-padded alpha + SPACE + symmetric ZERO vs PIC X & StringLiteral
            areaB("IF WS-X5 = \"HI\" AND WS-XS = SPACE DISPLAY \"ALPHA-EQ\" END-IF."),
            areaB("IF WS-XZ = ZERO AND ZERO = WS-XZ AND \"000\" = ZERO"),
            areaB("    DISPLAY \"ZERO-EQ\" END-IF."),
            areaB("IF \"\" = ZERO DISPLAY \"EMPTY-ZERO-BAD\""),
            areaB("ELSE DISPLAY \"EMPTY-ZERO-OK\" END-IF."),
            // English ops, NOT, OR, parens, double negation
            areaB("IF NOT (WS-N1 IS NOT GREATER THAN OR EQUAL TO 10)"),
            areaB("    OR WS-N1 < 0"),
            areaB("    DISPLAY \"ENG-OK\""),
            areaB("END-IF."),
            // Period-terminated nested IF/ELSE
            areaB("IF WS-N1 > 5"),
            areaB("    IF WS-N1 = 10"),
            areaB("        DISPLAY \"NESTED-TRUE\""),
            areaB("    ELSE"),
            areaB("        DISPLAY \"NESTED-FALSE\"."),
            areaB("DISPLAY \"AFTER-PERIOD\"."),
            areaB("STOP RUN."));

    GeneratedJava gen = transpile(programWithWs("IF-MATRIX", ws, proc));
    String expected =
        String.join(
                "\n",
                "BD-EQ",
                "FP-EQ",
                "ALPHA-EQ",
                "ZERO-EQ",
                "EMPTY-ZERO-OK",
                "ENG-OK",
                "NESTED-TRUE",
                "AFTER-PERIOD")
            + "\n";
    assertEquals(expected, compileAndRun(gen));
  }

  @Test
  void generatesStopRunCleanlyAndEliminatesUnreachableCode() throws Exception {
    // 1. Straight-line STOP RUN omits dead statements and pulls ZERO helpers/imports from dead
    // code.
    String straight =
        programWithWs(
            "STOP-STRAIGHT",
            areaA("01 WS-D PIC 9(3)V99 VALUE 1.00."),
            fixedLines(
                areaB("DISPLAY \"ALIVE\"."),
                areaB("STOP RUN."),
                areaB("COMPUTE WS-D = WS-D ** 2."),
                areaB("DISPLAY WS-D.")));
    GeneratedJava straightGen = transpile(straight);
    assertFalse(
        straightGen.sourceCode().contains("CblData.pow"),
        "Dead code after STOP RUN must not emit CblData.pow");
    assertFalse(
        straightGen.sourceCode().contains("CblData.fmtDec"),
        "Dead code after STOP RUN must not emit CblData.fmtDec");
    assertFalse(
        straightGen.sourceCode().contains("import dev.cblang.runtime.data.CblData;"),
        "Dead code after STOP RUN must not import CblData");
    assertEquals("ALIVE\n", compileAndRun(straightGen));

    // 2. Both branches of IF/ELSE (and nested IF/ELSE) terminating + dead code after IF/ELSE + temp
    // scoping.
    String branched =
        programWithWs(
            "STOP-BRANCH",
            fixedLines(areaA("01 WS-A PIC 9(2) VALUE 1."), areaA("01 WS-B PIC 9(2) VALUE 2.")),
            fixedLines(
                areaB("IF WS-A = 1"),
                areaB("    ADD WS-A TO WS-A WS-B"),
                areaB("    IF WS-B = 3"),
                areaB("        DISPLAY \"INNER-THEN\""),
                areaB("        STOP RUN"),
                areaB("    ELSE"),
                areaB("        STOP RUN"),
                areaB("    END-IF"),
                areaB("    DISPLAY \"DEAD-INNER\""),
                areaB("ELSE"),
                areaB("    ADD WS-A TO WS-A WS-B"),
                areaB("    STOP RUN"),
                areaB("END-IF."),
                areaB("DISPLAY \"DEAD-OUTER\".")));
    GeneratedJava branchedGen = transpile(branched);
    assertFalse(branchedGen.sourceCode().contains("DEAD-INNER"));
    assertFalse(branchedGen.sourceCode().contains("DEAD-OUTER"));
    assertEquals("INNER-THEN\n", compileAndRun(branchedGen));

    // 3. Single-branch IF with STOP RUN (no ELSE) must still execute following statements.
    String partial =
        programWithWs(
            "STOP-PARTIAL",
            areaA("01 WS-A PIC 9(2) VALUE 2."),
            fixedLines(
                areaB("IF WS-A = 1 STOP RUN END-IF."),
                areaB("DISPLAY \"STILL-RUNNING\"."),
                areaB("STOP RUN.")));
    assertEquals("STILL-RUNNING\n", compileAndRun(transpile(partial)));
  }

  @Test
  void handlesJavaCompilationHazardsEscapingHugeWidthsAndExtremeLiterals() throws Exception {
    // 1. Huge PIC X(70000) VALUE / MOVE / IF = SPACE / IF = ZERO + extreme COMP-1/COMP-2 literals
    String huge40 = "9".repeat(40);
    String huge310 = "9".repeat(310);
    String tiny50 = "0." + "0".repeat(49) + "1";
    String tiny330 = "0." + "0".repeat(329) + "1";
    String cobolWs =
        fixedLines(
            areaA("01 WS-HUGE PIC X(70000) VALUE \"HI\"."),
            areaA("01 WS-HUGE-Z PIC X(70000) VALUE ZERO."),
            areaA("01 WS-F-INF COMP-1"),
            areaB("VALUE " + huge40 + "."),
            areaA("01 WS-F-TINY COMP-1"),
            areaB("VALUE " + tiny50 + "."),
            areaA("01 WS-F-NEGZ COMP-1 VALUE -0.0."),
            areaA("01 WS-D-NEGZ COMP-2 VALUE -0.0."));
    String cobolProc =
        fixedLines(
            areaB("IF WS-HUGE = \"HI\" DISPLAY \"HUGE-HI\" END-IF."),
            areaB("IF WS-HUGE-Z = ZERO DISPLAY \"HUGE-ZERO\" END-IF."),
            areaB("MOVE SPACE TO WS-HUGE."),
            areaB("IF WS-HUGE = SPACE DISPLAY \"HUGE-SPACE\" END-IF."),
            areaB("DISPLAY WS-F-INF \"|\" WS-F-TINY \"|\" WS-F-NEGZ \"|\" WS-D-NEGZ."),
            areaB("DISPLAY \"Q:\"\" B:\\u000a\"."),
            areaB("STOP RUN."));
    GeneratedJava gen1 = transpile(programWithWs("HAZARD-ONE", cobolWs, cobolProc));
    String expected1 =
        String.join(
                "\n",
                "HUGE-HI",
                "HUGE-ZERO",
                "HUGE-SPACE",
                "Infinity|0.0|0.0|0.0",
                "Q:\" B:\\u000a")
            + "\n";
    assertEquals(expected1, compileAndRun(gen1));

    // 2. Direct AST: control chars (\n, \r, \t, \b, \f, \0+'1', \u001f, \u007f, non-ASCII, emoji),
    //    70,000-char StringLiteral chunking, >32 DISPLAY operands, and 310/330-digit COMP-2
    // overflow/underflow.
    String tricky = "a\"b\\c\nd\re\tf\bg\fh\0001\u001f\u007f\u00e9\ud83d\ude00\\u000a";
    String long70k = "X".repeat(70_000);
    List<Operand> manyOps = new ArrayList<>(40);
    for (int i = 0; i < 40; i++) {
      manyOps.add(new StringLiteral("O", SPAN));
    }
    DataItem dInf =
        new DataItem(1, "WS-D-INF", null, Usage.COMP_2, NumericLiteral.of(huge310, SPAN), SPAN);
    DataItem dTiny =
        new DataItem(1, "WS-D-TINY", null, Usage.COMP_2, NumericLiteral.of(tiny330, SPAN), SPAN);
    Program directProgram =
        new Program(
            "HAZARD-TWO",
            SPAN,
            List.of(dInf, dTiny),
            List.of(
                new DisplayStmt(List.of(new StringLiteral(tricky, SPAN)), false, SPAN),
                new DisplayStmt(List.of(new StringLiteral(long70k, SPAN)), false, SPAN),
                new DisplayStmt(manyOps, false, SPAN),
                new DisplayStmt(
                    List.of(
                        new IdentifierRef("WS-D-INF", SPAN),
                        new StringLiteral("|", SPAN),
                        new IdentifierRef("WS-D-TINY", SPAN)),
                    false,
                    SPAN),
                new StopRunStmt(SPAN)),
            SPAN);
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzedDirect = SemanticAnalyzer.analyze(directProgram, bag);
    assertFalse(bag.hasErrors());
    GeneratedJava gen2 = JavaCodeGenerator.generate(analyzedDirect);
    assertStandaloneInvariants(gen2);
    String out2 = compileAndRun(gen2);
    String expected2 =
        tricky.replace("\r\n", "\n")
            + "\n"
            + long70k
            + "\n"
            + "O".repeat(40)
            + "\n"
            + "Infinity|0.0\n";
    assertEquals(expected2, out2);

    // 3. Surrogate-pair boundary across MAX_STRING_CHUNK (16,000): high surrogate at index 15,999
    // must not split.
    String surrogateBoundary = "A".repeat(15_999) + "\uD83D\uDE00" + "B".repeat(50);
    String escapedSurrogate = CodegenHelpers.escapeJavaString(surrogateBoundary);
    assertTrue(escapedSurrogate.startsWith("String.join(\"\", "), escapedSurrogate);
    assertTrue(
        escapedSurrogate.contains("\\ud83d\\ude00"),
        "Surrogate pair must stay intact inside one chunk");
    Program surrogateProg =
        new Program(
            "SURROGATE-CHUNK",
            SPAN,
            List.of(),
            List.of(
                new DisplayStmt(List.of(new StringLiteral(surrogateBoundary, SPAN)), false, SPAN),
                new StopRunStmt(SPAN)),
            SPAN);
    DiagnosticBag surBag = new DiagnosticBag();
    GeneratedJava surGen =
        JavaCodeGenerator.generate(SemanticAnalyzer.analyze(surrogateProg, surBag));
    assertFalse(surBag.hasErrors());
    assertStandaloneInvariants(surGen);
    assertEquals(surrogateBoundary + "\n", compileAndRun(surGen));

    // 4. BUG-2b: Multi-operand ADD/SUBTRACT <=32 stays inline, >32 & 3,000 operands use flat
    // accumulators
    //    (O(1) javac AST depth) across BigDecimal & double modes and aliasing multi-target
    // statements.
    List<Operand> ops32 = new ArrayList<>(32);
    List<Operand> ops33 = new ArrayList<>(33);
    List<Operand> ops500 = new ArrayList<>(500);
    List<Operand> ops3000 = new ArrayList<>(3000);
    for (int i = 0; i < 3000; i++) {
      NumericLiteral one = NumericLiteral.of("1", SPAN);
      if (i < 32) {
        ops32.add(one);
      }
      if (i < 33) {
        ops33.add(one);
      }
      if (i < 500) {
        ops500.add(one);
      }
      ops3000.add(one);
    }
    PicClause pic9_6 = new PicClause("9(6)", DataCategory.NUMERIC, false, 6, 0, SPAN);
    DataItem sum32Item = new DataItem(1, "WS-S32", pic9_6, Usage.DISPLAY, null, SPAN);
    DataItem sum33Item = new DataItem(1, "WS-S33", pic9_6, Usage.DISPLAY, null, SPAN);
    DataItem sumA =
        new DataItem(1, "WS-A", pic9_6, Usage.DISPLAY, NumericLiteral.of("10", SPAN), SPAN);
    DataItem sumAlias = new DataItem(1, "WS-ALIAS", pic9_6, Usage.DISPLAY, null, SPAN);
    DataItem sumB =
        new DataItem(1, "WS-B", pic9_6, Usage.DISPLAY, NumericLiteral.of("5000", SPAN), SPAN);
    DataItem sumF =
        new DataItem(1, "WS-F", null, Usage.COMP_2, NumericLiteral.of("0.5", SPAN), SPAN);
    DataItem sumF2 = new DataItem(1, "WS-F2", null, Usage.COMP_2, null, SPAN);

    // Verify <= 32 stays inline (no accumulator _tmp) on single target, while >32 uses _tmp.
    Program inline32Prog =
        new Program(
            "INLINE-ADD-32",
            SPAN,
            List.of(sum32Item),
            List.of(
                new AddStmt(ops32, List.of(new IdentifierRef("WS-S32", SPAN)), List.of(), SPAN),
                new DisplayStmt(List.of(new IdentifierRef("WS-S32", SPAN)), false, SPAN),
                new StopRunStmt(SPAN)),
            SPAN);
    DiagnosticBag b32 = new DiagnosticBag();
    GeneratedJava gen32 = JavaCodeGenerator.generate(SemanticAnalyzer.analyze(inline32Prog, b32));
    assertFalse(b32.hasErrors());
    assertFalse(
        gen32.sourceCode().contains("_tmp"), "32-operand single-target ADD must remain inline");
    assertEquals("000032\n", compileAndRun(gen32));

    // 3,000-operand single ADD compiles & runs cleanly with O(1) javac AST depth (no
    // StackOverflowError).
    Program add3000Prog =
        new Program(
            "FLAT-ADD-3000",
            SPAN,
            List.of(sum32Item),
            List.of(
                new AddStmt(ops3000, List.of(), List.of(new IdentifierRef("WS-S32", SPAN)), SPAN),
                new DisplayStmt(List.of(new IdentifierRef("WS-S32", SPAN)), false, SPAN),
                new StopRunStmt(SPAN)),
            SPAN);
    DiagnosticBag b3000 = new DiagnosticBag();
    GeneratedJava gen3000 =
        JavaCodeGenerator.generate(SemanticAnalyzer.analyze(add3000Prog, b3000));
    assertFalse(b3000.hasErrors());
    assertStandaloneInvariants(gen3000);
    assertTrue(gen3000.sourceCode().contains("_tmp"), ">32-operand ADD must use flat accumulator");
    assertEquals("003000\n", compileAndRun(gen3000));

    // All 6 flat-accumulator ADD/SUBTRACT forms (BigDecimal & double, TO/FROM/GIVING, aliasing
    // multi-target).
    List<Operand> aliasingOps33 = new ArrayList<>(ops33);
    aliasingOps33.set(
        0, new IdentifierRef("WS-A", SPAN)); // snapshot 10 + 32*1 = 42 -> WS-A=52, WS-ALIAS=42
    List<Statement> flatStmts =
        List.of(
            new AddStmt(ops33, List.of(new IdentifierRef("WS-S33", SPAN)), List.of(), SPAN),
            new AddStmt(
                aliasingOps33,
                List.of(new IdentifierRef("WS-A", SPAN), new IdentifierRef("WS-ALIAS", SPAN)),
                List.of(),
                SPAN),
            new AddStmt(ops500, List.of(), List.of(new IdentifierRef("WS-S32", SPAN)), SPAN),
            new SubtractStmt(ops500, List.of(new IdentifierRef("WS-B", SPAN)), List.of(), SPAN),
            new AddStmt(ops500, List.of(new IdentifierRef("WS-F", SPAN)), List.of(), SPAN),
            new SubtractStmt(
                ops500,
                List.of(NumericLiteral.of("1500.5", SPAN)),
                List.of(new IdentifierRef("WS-F2", SPAN)),
                SPAN),
            new DisplayStmt(
                List.of(
                    new IdentifierRef("WS-S33", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-A", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-ALIAS", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-S32", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-B", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-F", SPAN),
                    new StringLiteral("|", SPAN),
                    new IdentifierRef("WS-F2", SPAN)),
                false,
                SPAN),
            new StopRunStmt(SPAN));
    Program flat500Prog =
        new Program(
            "FLAT-ARITH-500",
            SPAN,
            List.of(sum32Item, sum33Item, sumA, sumAlias, sumB, sumF, sumF2),
            flatStmts,
            SPAN);
    DiagnosticBag b500 = new DiagnosticBag();
    GeneratedJava gen500 = JavaCodeGenerator.generate(SemanticAnalyzer.analyze(flat500Prog, b500));
    assertFalse(b500.hasErrors());
    assertStandaloneInvariants(gen500);
    assertTrue(
        gen500.sourceCode().contains("_tmp"), ">32-operand ADD/SUBTRACT must use flat accumulator");
    assertEquals("000033|000052|000042|000500|004500|500.5|1000.5\n", compileAndRun(gen500));
  }

  @Test
  void preventsProgramIdAndFieldNameShadowingCollisions() throws Exception {
    // 1. PROGRAM-ID. ARITHMETIC-EXCEPTION. + 01 JAVA PIC X(5). + division-by-zero!
    //    Verifies JLS 6.5.1 TypeName `java.lang.ArithmeticException` compiles under -Xlint:all
    // -Werror
    //    even when BOTH class `ArithmeticException` and field `java` exist!
    String shadowDivZero =
        programWithWs(
            "ARITHMETIC-EXCEPTION",
            fixedLines(
                areaA("01 JAVA PIC X(5) VALUE \"JDK21\"."),
                areaA("01 WS-A COMP-2 VALUE 10.0."),
                areaA("01 WS-Z COMP-2 VALUE 0.0.")),
            fixedLines(
                areaB("DISPLAY JAVA."), areaB("DIVIDE WS-Z INTO WS-A."), areaB("STOP RUN.")));
    GeneratedJava aeGen = transpile(shadowDivZero);
    assertEquals("ArithmeticException", aeGen.className());
    Throwable cause = compileAndExpectRuntimeFailure(aeGen);
    assertInstanceOf(ArithmeticException.class, cause);

    // 2. PROGRAM-ID. JAVA. + fields JAVA / LANG / MATH / SYSTEM / CLASS / SWITCH / MAIN / ARGS /
    // 1ST-VAL / A-1 / A1
    String javaShadow =
        programWithWs(
            "JAVA",
            fixedLines(
                areaA("01 JAVA PIC X(3) VALUE \"ABC\"."),
                areaA("01 LANG PIC 9(3)V99 VALUE 1.25."),
                areaA("01 MATH COMP-2 VALUE 4.0."),
                areaA("01 SYSTEM PIC 9(4) VALUE 42."),
                areaA("01 CLASS PIC X(2) VALUE \"OK\"."),
                areaA("01 SWITCH PIC 9(2) VALUE 1."),
                areaA("01 MAIN PIC 9(2) VALUE 2."),
                areaA("01 ARGS PIC 9(2) VALUE 3."),
                areaA("01 1ST-VAL PIC 9(2) VALUE 4."),
                areaA("01 A-1 PIC 9(2) VALUE 5."),
                areaA("01 A1 PIC 9(2) VALUE 6.")),
            fixedLines(
                areaB("COMPUTE LANG = LANG ** 2."),
                areaB("COMPUTE MATH = MATH ** 0.5."),
                areaB("DISPLAY JAVA \"|\" LANG \"|\" MATH \"|\" SYSTEM \"|\" CLASS."),
                areaB("DISPLAY SWITCH MAIN ARGS 1ST-VAL A-1 A1."),
                areaB("STOP RUN.")));
    GeneratedJava javaGen = transpile(javaShadow);
    assertEquals("Java", javaGen.className());
    assertEquals("ABC|001.56|2.0|0042|OK\n010203040506\n", compileAndRun(javaGen));

    // 3. Guarded & ordinary PROGRAM-IDs: STRING, BIG-DECIMAL, DOUBLE, MAIN, PROCESS, ERROR,
    // EXCEPTION, RECORD
    String[] progIds = {
      "STRING", "BIG-DECIMAL", "DOUBLE", "MAIN", "PROCESS", "ERROR", "EXCEPTION", "RECORD"
    };
    for (String pid : progIds) {
      String src =
          programWithWs(
              pid,
              fixedLines(
                  areaA("01 WS-X PIC 9(2)V9 VALUE 1.5."), areaA("01 WS-S PIC X(2) VALUE \"OK\".")),
              fixedLines(areaB("DISPLAY WS-S \"-\" WS-X."), areaB("STOP RUN.")));
      assertEquals("OK-01.5\n", compileAndRun(transpile(src)));
    }
  }

  @Test
  void handlesHelperOnDemandEmissionAndTurkishLocaleInvariance() throws Exception {
    // Pure-long MOVE + IF + DISPLAY emits zero java.math imports and only _cblFmtLong.
    String pureLong =
        programWithWs(
            "PURE-LONG",
            fixedLines(areaA("01 WS-A PIC 9(4) VALUE 12."), areaA("01 WS-B PIC 9(4).")),
            fixedLines(
                areaB("MOVE WS-A TO WS-B."),
                areaB("IF WS-B = 12 DISPLAY WS-B END-IF."),
                areaB("STOP RUN.")));
    GeneratedJava longGen = transpile(pureLong);
    assertFalse(
        longGen.sourceCode().contains("import java."),
        "Pure-long MOVE/IF/DISPLAY must have zero JDK imports");
    assertFalse(longGen.sourceCode().contains("CblCodec"));
    assertTrue(longGen.sourceCode().contains("CblData.fmtLong"));
    assertFalse(longGen.sourceCode().contains("CblData.fixDec"));
    assertFalse(longGen.sourceCode().contains("CblData.cmpAlpha"));
    assertEquals("0012\n", compileAndRun(longGen));
    assertNoUnusedImports(longGen);

    // Pure-PIC X program emits zero java.math imports and only CblData.fixAlpha / CblData.cmpAlpha.
    String pureAlpha =
        programWithWs(
            "PURE-ALPHA",
            fixedLines(areaA("01 WS-A PIC X(4) VALUE \"HI\"."), areaA("01 WS-B PIC X(6).")),
            fixedLines(
                areaB("MOVE WS-A TO WS-B."),
                areaB("IF WS-B = \"HI\" DISPLAY WS-B END-IF."),
                areaB("STOP RUN.")));
    GeneratedJava alphaGen = transpile(pureAlpha);
    assertFalse(
        alphaGen.sourceCode().contains("import java."),
        "Pure-PIC X program must have zero JDK imports");
    assertFalse(alphaGen.sourceCode().contains("CblCodec"));
    assertTrue(alphaGen.sourceCode().contains("CblData.fixAlpha"));
    assertTrue(alphaGen.sourceCode().contains("CblData.cmpAlpha"));
    assertFalse(alphaGen.sourceCode().contains("CblData.fmtLong"));
    assertEquals("HI    \n", compileAndRun(alphaGen));
    assertNoUnusedImports(alphaGen);

    // Non-** BigDecimal program must not emit CblData.pow or MathContext.
    String decNoPow =
        programWithWs(
            "DEC-NO-POW",
            areaA("01 WS-D PIC 9(3)V99 VALUE 1.25."),
            fixedLines(areaB("ADD 2.50 TO WS-D."), areaB("DISPLAY WS-D."), areaB("STOP RUN.")));
    GeneratedJava decGen = transpile(decNoPow);
    assertFalse(decGen.sourceCode().contains("CblData.pow"));
    assertFalse(decGen.sourceCode().contains("MathContext"));
    assertEquals("003.75\n", compileAndRun(decGen));
    assertNoUnusedImports(decGen);

    // Turkish locale (tr-TR) byte-for-byte invariance.
    String richProgram =
        programWithWs(
            "INIT-ITEM-ID",
            fixedLines(
                areaA("01 ITEM-ID PIC X(6) VALUE \"hi\"."),
                areaA("01 WS-IDX PIC S9(4)V99 VALUE -12.34."),
                areaA("01 WS-INT PIC 9(4) VALUE 7."),
                areaA("01 WS-FLT COMP-1 VALUE 1.5.")),
            fixedLines(
                areaB("COMPUTE WS-IDX = WS-IDX ** 2 / 3."),
                areaB("IF ITEM-ID = \"hi\""),
                areaB("    DISPLAY ITEM-ID WS-IDX WS-INT WS-FLT END-IF."),
                areaB("STOP RUN.")));
    Locale prev = Locale.getDefault();
    try {
      Locale.setDefault(Locale.US);
      GeneratedJava usGen = transpile(richProgram);
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      GeneratedJava trGen = transpile(richProgram);
      assertEquals(
          usGen, trGen, "Generated Java must be byte-for-byte identical under tr-TR locale");
      assertEquals("hi    0050.7500071.5\n", compileAndRun(trGen));
      assertNoUnusedImports(trGen);
    } finally {
      Locale.setDefault(prev);
    }
  }

  private static void assertNoUnusedImports(GeneratedJava generated) {
    String src = generated.sourceCode();
    int classIdx = src.indexOf("public class ");
    assertTrue(classIdx >= 0, "Missing public class declaration");
    String header = src.substring(0, classIdx);
    String body = src.substring(classIdx);
    for (String line : header.split("\n")) {
      String trimmed = line.trim();
      if (trimmed.startsWith("import ") && trimmed.endsWith(";")) {
        String fqn = trimmed.substring("import ".length(), trimmed.length() - 1).trim();
        String simpleName = fqn.substring(fqn.lastIndexOf('.') + 1);
        assertTrue(
            body.contains(simpleName),
            () -> "Unused import '" + fqn + "' in " + generated.className() + ":\n" + src);
      }
    }
  }

  @Test
  void generatesAndExecutesMilestone22RoundedSizeErrorContinueAndAccept() throws Exception {
    // 1. ROUNDED HALF_UP ties (including fast-zero boundary 0.5 and 0.005) & DIVIDE REMAINDER
    String roundedSrc =
        programWithWs(
            "M22-ROUND",
            fixedLines(
                areaA("01 R1 PIC 9 VALUE 0."),
                areaA("01 R2 PIC S9 VALUE 0."),
                areaA("01 R3 PIC 9V99 VALUE 0."),
                areaA("01 C1 PIC 9V99 VALUE 0."),
                areaA("01 C2 PIC 9V99 VALUE 0."),
                areaA("01 Q PIC 9 VALUE 0."),
                areaA("01 REM PIC 9 VALUE 0.")),
            fixedLines(
                areaB("ADD 0.5 TO R1 ROUNDED."),
                areaB("COMPUTE R2 ROUNDED = -2.5."),
                areaB("COMPUTE R3 ROUNDED = 0.005."),
                areaB("DIVIDE 2 BY 3 GIVING C1 ROUNDED C2."),
                areaB("DIVIDE 11 BY 3 GIVING Q ROUNDED REMAINDER REM."),
                areaB("DISPLAY R1 \"|\" R2 \"|\" R3 \"|\" C1 \"|\" C2 \"|\" Q \"|\" REM."),
                areaB("STOP RUN.")));
    GeneratedJava roundedGen = transpile(roundedSrc);
    assertStandaloneInvariants(roundedGen);
    assertNoUnusedImports(roundedGen);
    assertEquals("1|-3|0.01|0.67|0.66|4|2\n", compileAndRun(roundedGen));

    // 2. ON SIZE ERROR: rounding overflow, unsigned negative (not size error), div-by-zero,
    //    multi-target partial overflow, COMP-1 overflow, and JLS 14.22 both-branch STOP RUN.
    String sizeErrSrc =
        programWithWs(
            "M22-SERR",
            fixedLines(
                areaA("01 T1 PIC 9(2) VALUE 42."),
                areaA("01 T2 PIC 9(2) VALUE 77."),
                areaA("01 T3 PIC 9(4) VALUE 0."),
                areaA("01 F1 COMP-1 VALUE 1."),
                areaA("01 Z PIC 9 VALUE 0.")),
            fixedLines(
                areaB("COMPUTE T1 ROUNDED = 99.6"),
                areaB("    ON SIZE ERROR DISPLAY \"R-OVF:\" T1"),
                areaB("    NOT ON SIZE ERROR DISPLAY \"BAD\""),
                areaB("END-COMPUTE."),
                areaB("COMPUTE T2 = -50"),
                areaB("    ON SIZE ERROR DISPLAY \"BAD\""),
                areaB("    NOT ON SIZE ERROR DISPLAY \"UNSG:\" T2"),
                areaB("END-COMPUTE."),
                areaB("ADD 100 50 GIVING T1 T3"),
                areaB("    ON SIZE ERROR DISPLAY \"MULTI:\" T1 \"/\" T3"),
                areaB("END-ADD."),
                areaB("DIVIDE 10 BY Z GIVING T1"),
                areaB("    ON SIZE ERROR DISPLAY \"DIV0:\" T1"),
                areaB("END-DIVIDE."),
                areaB("COMPUTE F1 = 10 ** 50"),
                areaB("    ON SIZE ERROR DISPLAY \"FLT-OVF\""),
                areaB("END-COMPUTE."),
                areaB("CONTINUE."),
                areaB("ADD 1 TO T3"),
                areaB("    ON SIZE ERROR STOP RUN"),
                areaB("    NOT ON SIZE ERROR DISPLAY \"DONE\" STOP RUN"),
                areaB("END-ADD."),
                areaB("DISPLAY \"UNREACHABLE\".")));
    GeneratedJava sizeErrGen = transpile(sizeErrSrc);
    assertStandaloneInvariants(sizeErrGen);
    assertNoUnusedImports(sizeErrGen);
    assertEquals(
        "R-OVF:42\nUNSG:50\nMULTI:42/0150\nDIV0:42\nFLT-OVF\nDONE\n", compileAndRun(sizeErrGen));

    // 3. ACCEPT stdin + temporal with 01 JAVA PIC X(5). (JLS 6.5.2 shadowing safety!)
    String acceptSrc =
        programWithWs(
            "M22-ACCEPT",
            fixedLines(
                areaA("01 JAVA PIC X(5)."),
                areaA("01 WS-NUM PIC S9(4)V99."),
                areaA("01 WS-EOF PIC X(3)."),
                areaA("01 WS-D PIC 9(8)."),
                areaA("01 WS-T PIC 9(8).")),
            fixedLines(
                areaB("ACCEPT JAVA."),
                areaB("ACCEPT WS-NUM."),
                areaB("ACCEPT WS-EOF."),
                areaB("ACCEPT WS-D FROM DATE YYYYMMDD."),
                areaB("ACCEPT WS-T FROM TIME."),
                areaB("DISPLAY JAVA \"|\" WS-NUM \"|\" WS-EOF \"|\" WS-D \"|\" WS-T."),
                areaB("STOP RUN.")));
    GeneratedJava acceptGen = transpile(acceptSrc);
    assertStandaloneInvariants(acceptGen);
    assertNoUnusedImports(acceptGen);
    Path classesDir = tempDir.resolve("m22-accept-classes");
    CompileResult cr = JavaSourceCompiler.compile(acceptGen, classesDir);
    assertTrue(
        cr.success(), () -> "Compile failed:\n" + cr.diagnostics() + "\n" + acceptGen.sourceCode());
    RunResult rr = ProgramRunner.runCapturing(classesDir, acceptGen.className(), "Hi\n-12.34\n");
    assertEquals(0, rr.exitCode(), () -> "stderr: " + rr.stderr());
    String[] parts = rr.stdout().replace("\r\n", "\n").trim().split("\\|");
    assertEquals(5, parts.length, () -> "Unexpected output: " + rr.stdout());
    assertEquals("Hi   ", parts[0]);
    assertEquals("-0012.34", parts[1]);
    assertEquals("   ", parts[2]);
    assertTrue(parts[3].matches("\\d{8}"), () -> "Bad DATE YYYYMMDD: " + parts[3]);
    assertTrue(parts[4].matches("\\d{8}"), () -> "Bad TIME: " + parts[4]);
  }

  @Test
  void generatesAndExecutesMilestone23HybridStorageCodecsRedefinesOccursAndStatements()
      throws Exception {
    // 1. Minimal standalone Phase 1 program must emit ZERO _buf_, _cblInitBuffers, or Arrays
    // import.
    String minimal =
        programWithWs(
            "PHASE1-MIN",
            areaA("01 WS-X PIC 9(4) VALUE 42."),
            fixedLines(areaB("DISPLAY WS-X."), areaB("STOP RUN.")));
    GeneratedJava minGen = transpile(minimal);
    assertFalse(minGen.sourceCode().contains("_buf_"));
    assertFalse(minGen.sourceCode().contains("_cblInitBuffers"));
    assertFalse(minGen.sourceCode().contains("java.util.Arrays"));

    // 2. Byte-level codecs + REDEFINES overlay + PROGRAM-ID. ARRAYS + 01 JAVA shadowing.
    String codecSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. ARRAYS.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 JAVA PIC 9(2) VALUE 7.",
            "01 REC.",
            "   05 Z-POS PIC S9(3) VALUE +125.",
            "   05 Z-NEG PIC S9(3) VALUE -123.",
            "   05 Z-Z0  PIC S9(2) VALUE 0.",
            "   05 Z-LS  PIC S9(2) SIGN LEADING SEPARATE VALUE -42.",
            "   05 Z-TS  PIC S9(2) SIGN TRAILING SEPARATE VALUE +9.",
            "   05 P-VAL PIC S9(3)V99 COMP-3 VALUE -12.34.",
            "   05 B-VAL PIC S9(4) COMP VALUE -2.",
            "   05 F-VAL USAGE COMP-1 VALUE 1.5.",
            "   05 D-VAL USAGE COMP-2 VALUE -2.25.",
            "01 REC-RAW REDEFINES REC.",
            "   05 RAW-Z-POS PIC X(3).",
            "   05 RAW-Z-NEG PIC X(3).",
            "   05 RAW-Z-Z0  PIC X(2).",
            "   05 RAW-Z-LS  PIC X(3).",
            "   05 RAW-Z-TS  PIC X(3).",
            "PROCEDURE DIVISION.",
            "DISPLAY RAW-Z-POS \"|\" RAW-Z-NEG \"|\" RAW-Z-Z0 \"|\" RAW-Z-LS \"|\" RAW-Z-TS.",
            "DISPLAY Z-POS \"|\" Z-NEG \"|\" Z-LS \"|\" Z-TS \"|\" P-VAL \"|\" B-VAL \"|\" F-VAL"
                + " \"|\" D-VAL \"|\" JAVA.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    Program prog =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess(
                    "arrays_codec.cbl", codecSrc, SourceFormat.FIXED, bag),
                bag),
            bag);
    AnalyzedProgram analyzed = SemanticAnalyzer.analyze(prog, bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava codecGen = JavaCodeGenerator.generate(analyzed);
    assertEquals("ArraysProgram", codecGen.className());
    assertStandaloneInvariants(codecGen);
    assertNoUnusedImports(codecGen);
    String codecOut = compileAndRun(codecGen);
    assertEquals(
        "12E|12L|0{|-42|09+\n125|-123|-42|09|-012.34|-0002|1.5|-2.25|07\n",
        codecOut.replace("\r\n", "\n"));

    // 3. Runtime subscript out-of-bounds throws IndexOutOfBoundsException (non-zero exit).
    String oobSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M23-OOB.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 I PIC 9(2) VALUE 5.",
            "01 TBL.",
            "   05 ITEM PIC 9(2) OCCURS 3 TIMES.",
            "PROCEDURE DIVISION.",
            "DISPLAY ITEM(I).",
            "STOP RUN.");
    DiagnosticBag oobBag = new DiagnosticBag();
    Program oobProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("oob.cbl", oobSrc, SourceFormat.FIXED, oobBag),
                oobBag),
            oobBag);
    GeneratedJava oobGen = JavaCodeGenerator.generate(SemanticAnalyzer.analyze(oobProg, oobBag));
    Path oobDir = tempDir.resolve("m23-oob-classes");
    CompileResult cr = JavaSourceCompiler.compile(oobGen, oobDir);
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    RunResult rr = ProgramRunner.runCapturing(oobDir, oobGen.className());
    assertNotEquals(0, rr.exitCode());
    assertTrue(rr.stderr().contains("IndexOutOfBoundsException"), () -> rr.stderr());
  }

  @Test
  void generatesNonZeroOffsetOdoAndMixedGroupMoves() throws Exception {
    // 1. Buffer-backed ODO object at non-zero byte offset (subscript access + INITIALIZE).
    String odoSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. ODO-OFFSET.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-REC.",
            "   05 WS-HDR PIC X(4) VALUE \"HDR:\".",
            "   05 WS-CNT PIC 9(2) VALUE 3.",
            "   05 WS-EL  PIC 9(2) OCCURS 0 TO 5 TIMES DEPENDING ON WS-CNT.",
            "01 WS-TBL.",
            "   05 WS-T   PIC 9(2) OCCURS 0 TO 5 TIMES DEPENDING ON WS-CNT.",
            "PROCEDURE DIVISION.",
            "MOVE 11 TO WS-EL(1).",
            "MOVE 22 TO WS-EL(2).",
            "MOVE 33 TO WS-EL(3).",
            "INITIALIZE WS-TBL REPLACING NUMERIC BY 77.",
            "MOVE 5 TO WS-CNT.",
            "DISPLAY WS-EL(1) \"|\" WS-EL(2) \"|\" WS-EL(3) \"|\" WS-T(1) \"|\" WS-T(3) \"|\""
                + " WS-T(4).",
            "STOP RUN.");
    DiagnosticBag odoBag = new DiagnosticBag();
    Program odoProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("odo_off.cbl", odoSrc, SourceFormat.FIXED, odoBag),
                odoBag),
            odoBag);
    AnalyzedProgram odoAnalyzed = SemanticAnalyzer.analyze(odoProg, odoBag);
    assertFalse(odoBag.hasErrors(), () -> "Errors: " + odoBag.errors());
    GeneratedJava odoGen = JavaCodeGenerator.generate(odoAnalyzed);
    assertStandaloneInvariants(odoGen);
    assertNoUnusedImports(odoGen);
    // IBM Enterprise COBOL 6.4: INITIALIZE skips variable-length ODO tables.
    assertEquals("11|22|33|00|00|00\n", compileAndRun(odoGen).replace("\r\n", "\n"));

    // 2. Mixed multi-target MOVE (group + buffer COMP-3, group + plain LONG) and MOVE group TO
    //    plain LONG / BIG_DECIMAL.
    String moveSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. MIX-MOVE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-SRC PIC 9(4) VALUE 1234.",
            "01 WS-GRP.",
            "   05 WS-G-X PIC X(4) VALUE SPACES.",
            "01 WS-REC.",
            "   05 WS-C3  PIC S9(5) COMP-3 VALUE 0.",
            "01 WS-NUM2 PIC 9(4) VALUE 0.",
            "01 WS-GRP-INT.",
            "   05 WS-GI PIC X(4) VALUE \"5678\".",
            "01 WS-GRP-DEC.",
            "   05 WS-GD PIC X(5) VALUE \"12345\".",
            "01 WS-PLAIN-LONG PIC 9(4) VALUE 0.",
            "01 WS-PLAIN-DEC  PIC 9(3)V99 VALUE 0.",
            "PROCEDURE DIVISION.",
            "MOVE WS-SRC TO WS-GRP WS-C3.",
            "MOVE WS-SRC TO WS-GRP WS-NUM2.",
            "MOVE WS-GRP-INT TO WS-PLAIN-LONG.",
            "MOVE WS-GRP-DEC TO WS-PLAIN-DEC.",
            "DISPLAY WS-GRP \"|\" WS-C3 \"|\" WS-NUM2 \"|\" WS-PLAIN-LONG \"|\" WS-PLAIN-DEC.",
            "STOP RUN.");
    DiagnosticBag moveBag = new DiagnosticBag();
    Program moveProg =
        Parser.parse(
            Lexer.tokenize(
                SourcePreprocessor.preprocess("mix_move.cbl", moveSrc, SourceFormat.FIXED, moveBag),
                moveBag),
            moveBag);
    AnalyzedProgram moveAnalyzed = SemanticAnalyzer.analyze(moveProg, moveBag);
    assertFalse(moveBag.hasErrors(), () -> "Errors: " + moveBag.errors());
    GeneratedJava moveGen = JavaCodeGenerator.generate(moveAnalyzed);
    assertStandaloneInvariants(moveGen);
    assertNoUnusedImports(moveGen);
    assertEquals("1234|01234|1234|5678|123.45\n", compileAndRun(moveGen).replace("\r\n", "\n"));
  }

  @Test
  void generatesAndRunsAdaptiveThreeModeControlFlowUnderStrictLint() throws Exception {
    // 1. Mode 0 FLAT: inline PERFORM + EVALUATE + EXIT PERFORM [CYCLE] -> zero _cblExec
    String flatSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-MODE0.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-I PIC 9(2) VALUE 0.",
            "01 WS-SUM PIC 9(3) VALUE 0.",
            "PROCEDURE DIVISION.",
            "PERFORM WITH TEST AFTER VARYING WS-I FROM 1 BY 1 UNTIL WS-I = 5",
            "   IF WS-I = 3 EXIT PERFORM CYCLE END-IF",
            "   ADD WS-I TO WS-SUM",
            "END-PERFORM.",
            "DISPLAY WS-I \"|\" WS-SUM.",
            "STOP RUN.");
    DiagnosticBag flatBag = new DiagnosticBag();
    AnalyzedProgram flatAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_m0.cbl", flatSrc, SourceFormat.FIXED, flatBag),
                    flatBag),
                flatBag),
            flatBag);
    assertFalse(flatBag.hasErrors(), () -> "Errors: " + flatBag.errors());
    GeneratedJava flatGen = JavaCodeGenerator.generate(flatAnalyzed);
    assertStandaloneInvariants(flatGen);
    assertNoUnusedImports(flatGen);
    assertFalse(flatGen.sourceCode().contains("_cblExec"));
    assertFalse(flatGen.sourceCode().contains("CblStopRun"));
    assertEquals("05|012\n", compileAndRun(flatGen).replace("\r\n", "\n"));

    // 2. Mode 1 STRUCTURED with PROGRAM-ID. RUNTIME-EXCEPTION + STOP RUN + EXIT SECTION + JLS 14.22
    String structSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. RUNTIME-EXCEPTION.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-X PIC 9(2) VALUE 1.",
            "PROCEDURE DIVISION.",
            "MAIN-SEC SECTION.",
            "MAIN-P.",
            "PERFORM WORK-SEC.",
            "DISPLAY \"AFTER-WORK\".",
            "PERFORM STOP-P.",
            "DISPLAY \"UNREACHABLE\".",
            "WORK-SEC SECTION.",
            "W1.",
            "DISPLAY \"W1\".",
            "EXIT SECTION.",
            "W2.",
            "DISPLAY \"SKIPPED\".",
            "STOP-SEC SECTION.",
            "STOP-P.",
            "PERFORM WITH TEST AFTER UNTIL WS-X = 9",
            "   DISPLAY \"STOPPING\"",
            "   STOP RUN",
            "END-PERFORM.",
            "DISPLAY \"DEAD\".");
    DiagnosticBag structBag = new DiagnosticBag();
    AnalyzedProgram structAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_m1.cbl", structSrc, SourceFormat.FIXED, structBag),
                    structBag),
                structBag),
            structBag);
    assertFalse(structBag.hasErrors(), () -> "Errors: " + structBag.errors());
    GeneratedJava structGen = JavaCodeGenerator.generate(structAnalyzed);
    assertStandaloneInvariants(structGen);
    assertNoUnusedImports(structGen);
    assertFalse(structGen.sourceCode().contains("_cblExec"));
    assertTrue(structGen.sourceCode().contains("CblStopRun"));
    assertTrue(structGen.sourceCode().contains("CblExitSection"));
    assertEquals("W1\nAFTER-WORK\nSTOPPING\n", compileAndRun(structGen).replace("\r\n", "\n"));

    // 3. Mode 2 DISPATCHER with GO TO DEPENDING ON (including PIC 9(12) > Integer.MAX_VALUE)
    String dispSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. M24-MODE2.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-BIG PIC 9(12) VALUE 4294967297.",
            "PROCEDURE DIVISION.",
            "P1.",
            "GO TO P2 P3 DEPENDING ON WS-BIG.",
            "DISPLAY \"FALLTHROUGH\".",
            "MOVE 2 TO WS-BIG.",
            "GO TO P2 P3 DEPENDING ON WS-BIG.",
            "P2.",
            "DISPLAY \"P2\".",
            "P3.",
            "DISPLAY \"P3\".",
            "STOP RUN.");
    DiagnosticBag dispBag = new DiagnosticBag();
    AnalyzedProgram dispAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "m24_m2.cbl", dispSrc, SourceFormat.FIXED, dispBag),
                    dispBag),
                dispBag),
            dispBag);
    assertFalse(dispBag.hasErrors(), () -> "Errors: " + dispBag.errors());
    GeneratedJava dispGen = JavaCodeGenerator.generate(dispAnalyzed);
    assertStandaloneInvariants(dispGen);
    assertNoUnusedImports(dispGen);
    assertTrue(dispGen.sourceCode().contains("_cblExec"));
    assertEquals("FALLTHROUGH\nP3\n", compileAndRun(dispGen).replace("\r\n", "\n"));
  }

  @Test
  void mode1CrossSectionPerformThruCatchesExitSection() throws Exception {
    // 1. PROGRAM_LEADING -> PERFORM P-LEAD THRU S1-P1 (S1-P1 executes EXIT SECTION)
    String leadToSecSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. THRU-PL-S1.",
            "PROCEDURE DIVISION.",
            "PERFORM P-LEAD THRU S1-P1.",
            "DISPLAY \"BACK-TO-LEAD\".",
            "STOP RUN.",
            "P-LEAD.",
            "DISPLAY \"P-LEAD\".",
            "S1 SECTION.",
            "S1-P1.",
            "DISPLAY \"S1-P1\".",
            "EXIT SECTION.");
    DiagnosticBag bag1 = new DiagnosticBag();
    AnalyzedProgram analyzed1 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "thru_pl_s1.cbl", leadToSecSrc, SourceFormat.FIXED, bag1),
                    bag1),
                bag1),
            bag1);
    assertFalse(bag1.hasErrors(), () -> "Errors: " + bag1.errors());
    GeneratedJava gen1 = JavaCodeGenerator.generate(analyzed1);
    assertStandaloneInvariants(gen1);
    assertNoUnusedImports(gen1);
    assertFalse(gen1.sourceCode().contains("_cblExec"));
    assertEquals("P-LEAD\nS1-P1\nBACK-TO-LEAD\n", compileAndRun(gen1).replace("\r\n", "\n"));

    // 2. S1 -> PERFORM S1-WORK THRU S2-WORK (S2-WORK executes EXIT SECTION)
    String s1ToS2Src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. THRU-S1-S2.",
            "PROCEDURE DIVISION.",
            "S1 SECTION.",
            "MAIN-P.",
            "DISPLAY \"START\".",
            "PERFORM S1-WORK THRU S2-WORK.",
            "DISPLAY \"BACK-IN-MAIN\".",
            "STOP RUN.",
            "S1-WORK.",
            "DISPLAY \"S1-WORK\".",
            "S2 SECTION.",
            "S2-WORK.",
            "DISPLAY \"S2-WORK\".",
            "EXIT SECTION.");
    DiagnosticBag bag2 = new DiagnosticBag();
    AnalyzedProgram analyzed2 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "thru_s1_s2.cbl", s1ToS2Src, SourceFormat.FIXED, bag2),
                    bag2),
                bag2),
            bag2);
    assertFalse(bag2.hasErrors(), () -> "Errors: " + bag2.errors());
    GeneratedJava gen2 = JavaCodeGenerator.generate(analyzed2);
    assertStandaloneInvariants(gen2);
    assertNoUnusedImports(gen2);
    assertFalse(gen2.sourceCode().contains("_cblExec"));
    assertEquals(
        "START\nS1-WORK\nS2-WORK\nBACK-IN-MAIN\n", compileAndRun(gen2).replace("\r\n", "\n"));
  }

  @Test
  void evaluateZeroMatchesAlphanumericAndNumericWhenObjects() throws Exception {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. EVAL-ZERO-ALL.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-S PIC X(3) VALUE \"000\".",
            "01 WS-N PIC 9(3) VALUE 0.",
            "PROCEDURE DIVISION.",
            "EVALUATE ZERO",
            "   WHEN \"0\"",
            "      DISPLAY \"LIT-OK\"",
            "   WHEN OTHER",
            "      DISPLAY \"LIT-BAD\"",
            "END-EVALUATE.",
            "EVALUATE ZERO",
            "   WHEN WS-S",
            "      DISPLAY \"VAR-OK\"",
            "   WHEN OTHER",
            "      DISPLAY \"VAR-BAD\"",
            "END-EVALUATE.",
            "EVALUATE ZERO",
            "   WHEN \"000\" THRU \"999\"",
            "      DISPLAY \"THRU-OK\"",
            "   WHEN OTHER",
            "      DISPLAY \"THRU-BAD\"",
            "END-EVALUATE.",
            "EVALUATE ZERO",
            "   WHEN 0",
            "      DISPLAY \"NUM-OK\"",
            "   WHEN OTHER",
            "      DISPLAY \"NUM-BAD\"",
            "END-EVALUATE.",
            "EVALUATE ZERO",
            "   WHEN WS-N",
            "      DISPLAY \"NUMVAR-OK\"",
            "END-EVALUATE.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("eval_zero.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        "LIT-OK\nVAR-OK\nTHRU-OK\nNUM-OK\nNUMVAR-OK\n", compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void multiLevelTestBeforePerformVaryingMatchesAnsiCobol85() throws Exception {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. VAR-TB-ANSI.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 I PIC 9(2) VALUE 99.",
            "01 J PIC 9(2) VALUE 99.",
            "01 K PIC 9(2) VALUE 99.",
            "01 CNT PIC 9(3) VALUE 0.",
            "PROCEDURE DIVISION.",
            "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 2",
            "          AFTER J FROM 1 BY 1 UNTIL J > 3",
            "   ADD 1 TO CNT",
            "END-PERFORM.",
            "DISPLAY \"FINAL: I=\" I \" J=\" J \" CNT=\" CNT.",
            "MOVE 77 TO J.",
            "PERFORM VARYING I FROM 5 BY 1 UNTIL I > 2",
            "          AFTER J FROM 1 BY 1 UNTIL J > 3",
            "   CONTINUE",
            "END-PERFORM.",
            "DISPLAY \"INIT-TRUE: I=\" I \" J=\" J.",
            "MOVE 0 TO CNT.",
            "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 2",
            "          AFTER J FROM 1 BY 1 UNTIL J > 2",
            "          AFTER K FROM 1 BY 1 UNTIL K > 2",
            "   ADD 1 TO CNT",
            "END-PERFORM.",
            "DISPLAY \"TB3: I=\" I \" J=\" J \" K=\" K \" CNT=\" CNT.",
            "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 3",
            "          AFTER J FROM I BY 1 UNTIL J > 3",
            "   DISPLAY \"DEP2:\" I \",\" J",
            "END-PERFORM.",
            "DISPLAY \"DEP2-FINAL: I=\" I \" J=\" J.",
            "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 2",
            "          AFTER J FROM I BY 1 UNTIL J > 2",
            "          AFTER K FROM J BY 1 UNTIL K > 2",
            "   DISPLAY \"DEP3:\" I \",\" J \",\" K",
            "END-PERFORM.",
            "DISPLAY \"DEP3-FINAL: I=\" I \" J=\" J \" K=\" K.",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("var_tb_ansi.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        String.join(
                "\n",
                "FINAL: I=03 J=01 CNT=006",
                "INIT-TRUE: I=05 J=01",
                "TB3: I=03 J=01 K=01 CNT=008",
                "DEP2:01,01",
                "DEP2:01,02",
                "DEP2:01,03",
                "DEP2:02,02",
                "DEP2:02,03",
                "DEP2:03,03",
                "DEP2-FINAL: I=04 J=04",
                "DEP3:01,01,01",
                "DEP3:01,01,02",
                "DEP3:01,02,02",
                "DEP3:02,02,02",
                "DEP3-FINAL: I=03 J=03 K=03")
            + "\n",
        compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void testBeforeConstantFalseUntilWithStopRunCompilesUnderStrictJavac() throws Exception {
    String untilSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. UNTIL-CONST-FALSE.",
            "PROCEDURE DIVISION.",
            "PERFORM UNTIL 1 = 2",
            "   DISPLAY \"IN-UNTIL\"",
            "   STOP RUN",
            "END-PERFORM.",
            "DISPLAY \"AFTER\".",
            "STOP RUN.");
    DiagnosticBag bag1 = new DiagnosticBag();
    AnalyzedProgram analyzed1 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "until_const_false.cbl", untilSrc, SourceFormat.FIXED, bag1),
                    bag1),
                bag1),
            bag1);
    assertFalse(bag1.hasErrors(), () -> "Errors: " + bag1.errors());
    GeneratedJava gen1 = JavaCodeGenerator.generate(analyzed1);
    assertStandaloneInvariants(gen1);
    assertNoUnusedImports(gen1);
    assertEquals("IN-UNTIL\n", compileAndRun(gen1).replace("\r\n", "\n"));

    String varyingSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. VAR-CONST-FALSE.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 I PIC 9(2) VALUE 0.",
            "01 J PIC 9(2) VALUE 0.",
            "PROCEDURE DIVISION.",
            "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 2",
            "          AFTER J FROM 1 BY 1 UNTIL 1 = 2",
            "   DISPLAY I \",\" J",
            "   STOP RUN",
            "END-PERFORM.",
            "STOP RUN.");
    DiagnosticBag bag2 = new DiagnosticBag();
    AnalyzedProgram analyzed2 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "var_const_false.cbl", varyingSrc, SourceFormat.FIXED, bag2),
                    bag2),
                bag2),
            bag2);
    assertFalse(bag2.hasErrors(), () -> "Errors: " + bag2.errors());
    GeneratedJava gen2 = JavaCodeGenerator.generate(analyzed2);
    assertStandaloneInvariants(gen2);
    assertNoUnusedImports(gen2);
    assertEquals("01,01\n", compileAndRun(gen2).replace("\r\n", "\n"));
  }

  @Test
  void deadExitPerformAfterStopRunCompilesUnderStrictJavac() throws Exception {
    List<String[]> cases =
        List.of(
            new String[] {
              "dead_exit_varying_before.cbl",
              String.join(
                  "\n",
                  ">>SOURCE FORMAT FREE",
                  "IDENTIFICATION DIVISION.",
                  "PROGRAM-ID. DEAD-EXIT-VAR-BEFORE.",
                  "DATA DIVISION.",
                  "WORKING-STORAGE SECTION.",
                  "01 I PIC 9(2) VALUE 0.",
                  "01 J PIC 9(2) VALUE 0.",
                  "PROCEDURE DIVISION.",
                  "PERFORM VARYING I FROM 1 BY 1 UNTIL I > 2",
                  "          AFTER J FROM 1 BY 1 UNTIL 1 = 2",
                  "   DISPLAY I \",\" J",
                  "   STOP RUN",
                  "   EXIT PERFORM CYCLE",
                  "   EXIT PERFORM",
                  "END-PERFORM.",
                  "STOP RUN."),
              "01,01\n"
            },
            new String[] {
              "dead_exit_test_after_until.cbl",
              String.join(
                  "\n",
                  ">>SOURCE FORMAT FREE",
                  "IDENTIFICATION DIVISION.",
                  "PROGRAM-ID. DEAD-EXIT-AFTER-UNTIL.",
                  "PROCEDURE DIVISION.",
                  "PERFORM WITH TEST AFTER UNTIL 1 = 2",
                  "   DISPLAY \"BODY\"",
                  "   STOP RUN",
                  "   EXIT PERFORM",
                  "END-PERFORM.",
                  "DISPLAY \"AFTER\".",
                  "STOP RUN."),
              "BODY\n"
            },
            new String[] {
              "dead_cycle_test_after_until.cbl",
              String.join(
                  "\n",
                  ">>SOURCE FORMAT FREE",
                  "IDENTIFICATION DIVISION.",
                  "PROGRAM-ID. DEAD-CYC-AFTER-UNTIL.",
                  "PROCEDURE DIVISION.",
                  "PERFORM WITH TEST AFTER UNTIL 1 = 2",
                  "   DISPLAY \"BODY\"",
                  "   STOP RUN",
                  "   EXIT PERFORM CYCLE",
                  "END-PERFORM.",
                  "DISPLAY \"AFTER\".",
                  "STOP RUN."),
              "BODY\n"
            },
            new String[] {
              "dead_exit_inline_once.cbl",
              String.join(
                  "\n",
                  ">>SOURCE FORMAT FREE",
                  "IDENTIFICATION DIVISION.",
                  "PROGRAM-ID. DEAD-EXIT-ONCE.",
                  "PROCEDURE DIVISION.",
                  "PERFORM",
                  "   DISPLAY \"BODY\"",
                  "   STOP RUN",
                  "   EXIT PERFORM",
                  "END-PERFORM.",
                  "DISPLAY \"AFTER\".",
                  "STOP RUN."),
              "BODY\n"
            },
            new String[] {
              "dead_cycle_varying_after.cbl",
              String.join(
                  "\n",
                  ">>SOURCE FORMAT FREE",
                  "IDENTIFICATION DIVISION.",
                  "PROGRAM-ID. DEAD-CYC-VAR-AFTER.",
                  "DATA DIVISION.",
                  "WORKING-STORAGE SECTION.",
                  "01 I PIC 9(2) VALUE 0.",
                  "01 J PIC 9(2) VALUE 0.",
                  "PROCEDURE DIVISION.",
                  "PERFORM WITH TEST AFTER",
                  "          VARYING I FROM 1 BY 1 UNTIL I > 2",
                  "          AFTER J FROM 1 BY 1 UNTIL 1 = 2",
                  "   DISPLAY I \",\" J",
                  "   STOP RUN",
                  "   EXIT PERFORM CYCLE",
                  "END-PERFORM.",
                  "DISPLAY \"AFTER\".",
                  "STOP RUN."),
              "01,01\n"
            });

    for (String[] tc : cases) {
      DiagnosticBag bag = new DiagnosticBag();
      AnalyzedProgram analyzed =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess(tc[0], tc[1], SourceFormat.FIXED, bag), bag),
                  bag),
              bag);
      assertFalse(bag.hasErrors(), () -> tc[0] + " errors: " + bag.errors());
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      assertStandaloneInvariants(gen);
      assertNoUnusedImports(gen);
      assertEquals(tc[2], compileAndRun(gen).replace("\r\n", "\n"), tc[0]);
    }
  }

  @Test
  void goToDependingOnBigDecimalDoesNotWrapModulo2To64() throws Exception {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. GOTO-DEP-BD.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-HUGE PIC 9(20) VALUE 18446744073709551617.",
            "PROCEDURE DIVISION.",
            "P1.",
            "GO TO P2 P3 DEPENDING ON WS-HUGE.",
            "DISPLAY \"FALLTHROUGH\".",
            "MOVE 2 TO WS-HUGE.",
            "GO TO P2 P3 DEPENDING ON WS-HUGE.",
            "P2.",
            "DISPLAY \"P2\".",
            "P3.",
            "DISPLAY \"P3\".",
            "STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("goto_dep_bd.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals("FALLTHROUGH\nP3\n", compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void fileIoCodegenIsShadowingSafeAndZeroOverheadForNonFilePrograms() throws Exception {
    // 1. Minimal Phase 1 program emits zero _CblFile / _cblCloseAll / try-finally overhead.
    String minSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. HELLO-MIN.",
            "PROCEDURE DIVISION.",
            "    DISPLAY \"HI\".",
            "    STOP RUN.");
    DiagnosticBag minBag = new DiagnosticBag();
    AnalyzedProgram minAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("min.cbl", minSrc, SourceFormat.FIXED, minBag),
                    minBag),
                minBag),
            minBag);
    assertFalse(minBag.hasErrors(), () -> "Errors: " + minBag.errors());
    GeneratedJava minGen = JavaCodeGenerator.generate(minAnalyzed);
    assertFalse(minGen.sourceCode().contains("CblFile"));
    assertFalse(minGen.sourceCode().contains("_cblCloseAll"));
    assertFalse(minGen.sourceCode().contains("finally"));
    assertTrue(minGen.sourceCode().contains("import dev.cblang.runtime.config.CblRuntimeContext;"));
    assertFalse(minGen.sourceCode().contains("import java."));

    // 2. Shadowing stress: PROGRAM-ID. FILES. + 01 JAVA PIC X(4). compiles with -Xlint:all -Werror.
    String shadowSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FILES.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F1 ASSIGN TO \"dummy_never_opened.txt\"",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F1.",
            "01 R1 PIC X(10).",
            "WORKING-STORAGE SECTION.",
            "01 JAVA PIC X(4) VALUE \"SAFE\".",
            "01 WS-ST PIC X(2) VALUE \"00\".",
            "PROCEDURE DIVISION.",
            "    DISPLAY JAVA \"-\" WS-ST.",
            "    STOP RUN.");
    DiagnosticBag shadowBag = new DiagnosticBag();
    AnalyzedProgram shadowAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "shadow_files.cbl", shadowSrc, SourceFormat.FIXED, shadowBag),
                    shadowBag),
                shadowBag),
            shadowBag);
    assertFalse(shadowBag.hasErrors(), () -> "Errors: " + shadowBag.errors());
    GeneratedJava shadowGen = JavaCodeGenerator.generate(shadowAnalyzed);
    assertEquals("FilesProgram", shadowGen.className());
    assertStandaloneInvariants(shadowGen);
    assertNoUnusedImports(shadowGen);
    assertTrue(shadowGen.sourceCode().contains("import dev.cblang.runtime.io.CblFile;"));
    assertTrue(shadowGen.sourceCode().contains("private final CblFile "));
    assertTrue(shadowGen.sourceCode().contains("_cblCloseAll()"));
    assertEquals("SAFE-00\n", compileAndRun(shadowGen).replace("\r\n", "\n"));

    // 3. Shadowing stress: PROGRAM-ID. ILLEGAL-ARGUMENT-EXCEPTION. + 01 JAVA PIC X(4). compiles
    // cleanly with -Xlint:all -Werror (java.lang.IllegalArgumentException is not shadowed).
    String iaeShadowSrc =
        shadowSrc.replace("PROGRAM-ID. FILES.", "PROGRAM-ID. ILLEGAL-ARGUMENT-EXCEPTION.");
    DiagnosticBag iaeBag = new DiagnosticBag();
    AnalyzedProgram iaeAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "shadow_iae.cbl", iaeShadowSrc, SourceFormat.FIXED, iaeBag),
                    iaeBag),
                iaeBag),
            iaeBag);
    assertFalse(iaeBag.hasErrors(), () -> "Errors: " + iaeBag.errors());
    GeneratedJava iaeGen = JavaCodeGenerator.generate(iaeAnalyzed);
    assertEquals("IllegalArgumentException", iaeGen.className());
    assertStandaloneInvariants(iaeGen);
    assertNoUnusedImports(iaeGen);
    assertEquals("SAFE-00\n", compileAndRun(iaeGen).replace("\r\n", "\n"));
  }

  @Test
  void fileIoReadNotAtEndIntoNumericAndInvalidPathRegressions() throws Exception {
    Path alphaFile = tempDir.resolve("alpha_in.txt");
    Files.writeString(alphaFile, "12.5\n-34.75\n1234\n-98.76\n", StandardCharsets.ISO_8859_1);
    Path numFile = tempDir.resolve("num_seq.dat");

    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. FILE-IO-REGR.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F-ALPHA ASSIGN TO \"" + alphaFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST1.",
            "    SELECT F-NUM ASSIGN TO \"" + numFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL",
            "        FILE STATUS IS WS-ST2.",
            "    SELECT F-BAD ASSIGN TO WS-BAD-PATH",
            "        ORGANIZATION IS LINE SEQUENTIAL",
            "        FILE STATUS IS WS-ST3.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F-ALPHA.",
            "01 R-ALPHA PIC X(10).",
            "FD F-NUM.",
            "01 R-NUM PIC S9(4).",
            "FD F-BAD.",
            "01 R-BAD PIC X(10).",
            "WORKING-STORAGE SECTION.",
            "01 WS-ST1 PIC X(2).",
            "01 WS-ST2 PIC X(2).",
            "01 WS-ST3 PIC X(2).",
            "01 WS-KEEP PIC X(4) VALUE \"KEEP\".",
            "01 WS-F1 USAGE COMP-1.",
            "01 WS-F2 USAGE COMP-2.",
            "01 WS-L PIC 9(2).",
            "01 WS-D PIC 9(2)V9(1).",
            "01 WS-NARROW PIC 9(2).",
            "01 WS-BAD-PATH.",
            "   05 FILLER PIC X(4) VALUE \"bad_\".",
            "   05 WS-NUL PIC 9(2) USAGE COMP VALUE 0.",
            "   05 FILLER PIC X(4) VALUE \".txt\".",
            "PROCEDURE DIVISION.",
            "    READ F-ALPHA INTO WS-KEEP",
            "        AT END DISPLAY \"ERR-AE-47\"",
            "        NOT AT END DISPLAY \"ERR-NAE-47\"",
            "    END-READ.",
            "    DISPLAY \"C1=\" WS-ST1 \"-\" WS-KEEP.",
            "    READ F-ALPHA",
            "        NOT AT END DISPLAY \"ERR-NAE2-47\"",
            "    END-READ.",
            "    DISPLAY \"C2=\" WS-ST1.",
            "    OPEN INPUT F-ALPHA.",
            "    READ F-ALPHA INTO WS-F1",
            "        AT END DISPLAY \"ERR-AE-1\"",
            "        NOT AT END DISPLAY \"F1=\" WS-F1",
            "    END-READ.",
            "    READ F-ALPHA INTO WS-F2",
            "        NOT AT END DISPLAY \"F2=\" WS-F2",
            "    END-READ.",
            "    READ F-ALPHA INTO WS-L END-READ.",
            "    DISPLAY \"L=\" WS-L.",
            "    READ F-ALPHA INTO WS-D END-READ.",
            "    DISPLAY \"D=\" WS-D.",
            "    READ F-ALPHA",
            "        AT END DISPLAY \"EOF=\" WS-ST1",
            "        NOT AT END DISPLAY \"ERR-NAE-EOF\"",
            "    END-READ.",
            "    READ F-ALPHA",
            "        AT END DISPLAY \"ERR-AE-46\"",
            "        NOT AT END DISPLAY \"ERR-NAE-46\"",
            "    END-READ.",
            "    DISPLAY \"C3=\" WS-ST1.",
            "    READ F-ALPHA",
            "        NOT AT END DISPLAY \"ERR-NAE2-46\"",
            "    END-READ.",
            "    DISPLAY \"C4=\" WS-ST1.",
            "    CLOSE F-ALPHA.",
            "    OPEN OUTPUT F-NUM.",
            "    MOVE -1234 TO R-NUM.",
            "    WRITE R-NUM.",
            "    CLOSE F-NUM.",
            "    OPEN INPUT F-NUM.",
            "    READ F-NUM INTO WS-NARROW END-READ.",
            "    DISPLAY \"N=\" WS-NARROW.",
            "    CLOSE F-NUM.",
            "    OPEN OUTPUT F-BAD.",
            "    DISPLAY \"BAD=\" WS-ST3.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("file_io_regr.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
            "\n",
            "C1=47-KEEP",
            "C2=47",
            "F1=12.5",
            "F2=-34.75",
            "L=34",
            "D=98.7",
            "EOF=10",
            "C3=46",
            "C4=46",
            "N=34",
            "BAD=30",
            "");
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void editedArithmeticReceiversAndDivideScaleRegressions() throws Exception {
    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. EDITED-ARITH-REGR.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-ED        PIC $$$9.99.",
            "01 WS-ED-S      PIC ---9.99.",
            "01 WS-REM-ED    PIC $$$9.99.",
            "01 WS-BWZ       PIC 99V99 BLANK WHEN ZERO.",
            "01 WS-FRAC      PIC .$$$.",
            "01 WS-GRP.",
            "   05 WS-G-ED   PIC $$$9.99 OCCURS 2 TIMES.",
            "01 WS-Q-P       PIC 99PPP VALUE 5000.",
            "01 WS-R-P       PIC 9(5) VALUE 0.",
            "01 WS-Q-LP      PIC PPP99 VALUE 0.",
            "01 WS-R-LP      PIC 9V99 VALUE 0.",
            "01 WS-D2        USAGE COMP-2 VALUE 10000.",
            "01 WS-SE-FLAG   PIC X(2) VALUE \"NO\".",
            "PROCEDURE DIVISION.",
            "    ADD 10 2.50 GIVING WS-ED.",
            "    DISPLAY \"ADD=\" WS-ED.",
            "    SUBTRACT 0.25 FROM 1.00 GIVING WS-BWZ.",
            "    DISPLAY \"SUB=\" WS-BWZ.",
            "    SUBTRACT 1 FROM 1 GIVING WS-BWZ.",
            "    DISPLAY \"BWZ0=[\" WS-BWZ \"]\".",
            "    MULTIPLY 0.12 BY 2 GIVING WS-FRAC.",
            "    DISPLAY \"MUL=\" WS-FRAC.",
            "    COMPUTE WS-ED-S ROUNDED = -12.346.",
            "    DISPLAY \"CMP=\" WS-ED-S.",
            "    COMPUTE WS-G-ED(2) = 1.5 + 2.25.",
            "    DISPLAY \"GRP=\" WS-G-ED(2).",
            "    DIVIDE 1 BY 4 GIVING WS-ED WS-BWZ WS-FRAC.",
            "    DISPLAY \"DIV1=\" WS-ED \"|\" WS-BWZ \"|\" WS-FRAC.",
            "    DIVIDE 2 BY 3 GIVING WS-ED ROUNDED.",
            "    DISPLAY \"DIVR=\" WS-ED.",
            "    DIVIDE 10 BY 3 GIVING WS-ED REMAINDER WS-REM-ED.",
            "    DISPLAY \"REM1=\" WS-ED \"|\" WS-REM-ED.",
            "    DIVIDE 2 BY 3 GIVING WS-ED ROUNDED REMAINDER WS-REM-ED.",
            "    DISPLAY \"REM2=\" WS-ED \"|\" WS-REM-ED.",
            "    DIVIDE 10000 BY 3 GIVING WS-Q-P REMAINDER WS-R-P.",
            "    DISPLAY \"P1=\" WS-Q-P \"|\" WS-R-P.",
            "    DIVIDE 11000 BY 3 GIVING WS-Q-P ROUNDED REMAINDER WS-R-P.",
            "    DISPLAY \"P2=\" WS-Q-P \"|\" WS-R-P.",
            "    MOVE 5000 TO WS-Q-P.",
            "    DIVIDE 1.1112 INTO WS-Q-P ROUNDED.",
            "    DISPLAY \"P3=\" WS-Q-P.",
            "    DIVIDE WS-D2 BY 3 GIVING WS-Q-P REMAINDER WS-R-P.",
            "    DISPLAY \"P4=\" WS-Q-P \"|\" WS-R-P.",
            "    DIVIDE 1 BY 3000 GIVING WS-Q-LP REMAINDER WS-R-LP.",
            "    DISPLAY \"LP=\" WS-Q-LP \"|\" WS-R-LP.",
            "    MOVE 7.50 TO WS-ED.",
            "    DIVIDE 99999 BY 1 GIVING WS-ED",
            "        ON SIZE ERROR MOVE \"SE\" TO WS-SE-FLAG",
            "    END-DIVIDE.",
            "    DISPLAY \"SE1=\" WS-SE-FLAG \"|\" WS-ED.",
            "    MOVE \"NO\" TO WS-SE-FLAG.",
            "    DIVIDE 1 BY 0 GIVING WS-ED",
            "        ON SIZE ERROR MOVE \"Z0\" TO WS-SE-FLAG",
            "    END-DIVIDE.",
            "    DISPLAY \"SE2=\" WS-SE-FLAG \"|\" WS-ED.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("edited_arith.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
            "\n",
            "ADD= $12.50",
            "SUB=0075",
            "BWZ0=[    ]",
            "MUL=.$24",
            "CMP= -12.35",
            "GRP=  $3.75",
            "DIV1=  $0.25|0025|.$25",
            "DIVR=  $0.67",
            "REM1=  $3.33|  $0.01",
            "REM2=  $0.67|  $0.02",
            "P1=03000|01000",
            "P2=04000|02000",
            "P3=04000",
            "P4=03000|01000",
            "LP=.00033|0.01",
            "SE1=SE|  $7.50",
            "SE2=Z0|  $7.50",
            "");
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));

    // Verify unrounded COMPUTE into NUMERIC_EDITED does not emit an unused RoundingMode import.
    String noRoundSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. EDITED-NO-ROUND.",
            "DATA DIVISION.",
            "WORKING-STORAGE SECTION.",
            "01 WS-ED PIC $$$9.99.",
            "PROCEDURE DIVISION.",
            "    COMPUTE WS-ED = 1 + 2.",
            "    DISPLAY WS-ED.",
            "    STOP RUN.");
    DiagnosticBag bag2 = new DiagnosticBag();
    AnalyzedProgram analyzed2 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "edited_no_round.cbl", noRoundSrc, SourceFormat.FIXED, bag2),
                    bag2),
                bag2),
            bag2);
    assertFalse(bag2.hasErrors(), () -> "Errors: " + bag2.errors());
    GeneratedJava gen2 = JavaCodeGenerator.generate(analyzed2);
    assertStandaloneInvariants(gen2);
    assertNoUnusedImports(gen2);
    assertEquals("  $3.00\n", compileAndRun(gen2).replace("\r\n", "\n"));
  }

  @Test
  void readIntoGroupMoveAndVaryingNumericRegressions() throws Exception {
    Path grpFile = tempDir.resolve("grp_seq.dat");
    Path multiFile = tempDir.resolve("multi_seq.dat");
    Path varIntFile = tempDir.resolve("var_int.dat");
    Path varSignLeadFile = tempDir.resolve("var_slead.dat");
    Path varSignTrailFile = tempDir.resolve("var_strail.dat");
    Path varDecFile = tempDir.resolve("var_dec.dat");
    Path varPFile = tempDir.resolve("var_p.dat");
    Path varComp3File = tempDir.resolve("var_c3.dat");

    String src =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. READ-INTO-REGR.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F-GRP ASSIGN TO \"" + grpFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-MULTI ASSIGN TO \"" + multiFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VINT ASSIGN TO \"" + varIntFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VSLEAD ASSIGN TO \"" + varSignLeadFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VSTRAIL ASSIGN TO \"" + varSignTrailFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VDEC ASSIGN TO \"" + varDecFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VP ASSIGN TO \"" + varPFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "    SELECT F-VC3 ASSIGN TO \"" + varComp3File.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F-GRP.",
            "01 R-GRP.",
            "   05 R-G1 PIC X(2).",
            "   05 R-G2 PIC X(5).",
            "FD F-MULTI.",
            "01 R-M1 PIC 9(5).",
            "01 R-M2 PIC X(5).",
            "FD F-VINT RECORD IS VARYING FROM 0 TO 5 DEPENDING ON WS-VLEN.",
            "01 R-VINT PIC 9(5).",
            "FD F-VSLEAD RECORD IS VARYING FROM 0 TO 6 DEPENDING ON WS-VLEN.",
            "01 R-VSLEAD PIC S9(5) SIGN LEADING SEPARATE.",
            "FD F-VSTRAIL RECORD IS VARYING FROM 0 TO 6 DEPENDING ON WS-VLEN.",
            "01 R-VSTRAIL PIC S9(5) SIGN TRAILING SEPARATE.",
            "FD F-VDEC RECORD IS VARYING FROM 0 TO 5 DEPENDING ON WS-VLEN.",
            "01 R-VDEC PIC 9(3)V99.",
            "FD F-VP RECORD IS VARYING FROM 0 TO 2 DEPENDING ON WS-VLEN.",
            "01 R-VP PIC 99PPP.",
            "FD F-VC3 RECORD IS VARYING FROM 0 TO 3 DEPENDING ON WS-VLEN.",
            "01 R-VC3 PIC S9(5) COMP-3.",
            "WORKING-STORAGE SECTION.",
            "01 WS-VLEN   PIC 9(4) VALUE 0.",
            "01 WS-AE     PIC XX/XX.",
            "01 WS-NE     PIC $$$9.99.",
            "01 WS-BWZ    PIC 9(4) BLANK WHEN ZERO.",
            "01 WS-JR     PIC X(7) JUSTIFIED RIGHT.",
            "01 WS-BUF-G.",
            "   05 WS-BUF-N PIC 9(5).",
            "01 WS-N5     PIC 9(5).",
            "01 WS-S5     PIC S9(5).",
            "01 WS-DEC    PIC 9(3)V99.",
            "01 WS-P      PIC 99PPP.",
            "01 WS-C3     PIC S9(5) COMP-3.",
            "01 WS-P5.    05 WS-P5-X PIC X(5).",
            "01 WS-P2.    05 WS-P2-X PIC X(2).",
            "01 WS-P3.    05 WS-P3-X PIC X(3).",
            "01 WS-NUM-FLG PIC X.",
            "PROCEDURE DIVISION.",
            "    OPEN OUTPUT F-GRP.",
            "    MOVE \"AB\" TO R-G1. MOVE \"12345\" TO R-G2. WRITE R-GRP.",
            "    MOVE \"00\" TO R-G1. MOVE \"00   \" TO R-G2. WRITE R-GRP.",
            "    MOVE \"00\" TO R-G1. MOVE \"123  \" TO R-G2. WRITE R-GRP.",
            "    CLOSE F-GRP.",
            "    OPEN INPUT F-GRP.",
            "    READ F-GRP INTO WS-AE END-READ.",
            "    DISPLAY \"GAE=[\" WS-AE \"]\".",
            "    READ F-GRP INTO WS-BWZ END-READ.",
            "    DISPLAY \"GBWZ=[\" WS-BWZ \"]\".",
            "    READ F-GRP INTO WS-NE END-READ.",
            "    DISPLAY \"GNE=[\" WS-NE \"]\".",
            "    CLOSE F-GRP.",
            "    OPEN INPUT F-GRP.",
            "    READ F-GRP INTO WS-JR END-READ.",
            "    READ F-GRP INTO WS-BUF-N END-READ.",
            "    READ F-GRP INTO WS-N5 END-READ.",
            "    DISPLAY \"GJR=[\" WS-JR \"]|GBN=\" WS-BUF-N \"|GN=\" WS-N5.",
            "    CLOSE F-GRP.",
            "    OPEN OUTPUT F-MULTI.",
            "    MOVE \"AB123\" TO R-M2. WRITE R-M2.",
            "    MOVE \"00000\" TO R-M2. WRITE R-M2.",
            "    CLOSE F-MULTI.",
            "    OPEN INPUT F-MULTI.",
            "    READ F-MULTI INTO WS-AE END-READ.",
            "    READ F-MULTI INTO WS-NE END-READ.",
            "    DISPLAY \"M=[\" WS-AE \"][\" WS-NE \"]\".",
            "    CLOSE F-MULTI.",
            "    OPEN OUTPUT F-VINT.",
            "    MOVE \"42\" TO R-VINT(1:2). MOVE 2 TO WS-VLEN. WRITE R-VINT.",
            "    MOVE 0 TO WS-VLEN. WRITE R-VINT.",
            "    MOVE 12345 TO R-VINT. MOVE 5 TO WS-VLEN. WRITE R-VINT.",
            "    CLOSE F-VINT.",
            "    OPEN INPUT F-VINT.",
            "    READ F-VINT INTO WS-N5 END-READ.",
            "    IF WS-N5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-N5 TO WS-P5. DISPLAY \"VI1=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    READ F-VINT INTO WS-N5 END-READ.",
            "    IF WS-N5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-N5 TO WS-P5. DISPLAY \"VI2=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    READ F-VINT INTO WS-N5 END-READ.",
            "    IF WS-N5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-N5 TO WS-P5. DISPLAY \"VI3=[\" WS-P5 \"]\" WS-NUM-FLG \"=\" WS-N5.",
            "    CLOSE F-VINT.",
            "    OPEN OUTPUT F-VSLEAD.",
            "    MOVE \"-42\" TO R-VSLEAD(1:3). MOVE 3 TO WS-VLEN. WRITE R-VSLEAD.",
            "    MOVE \"-\" TO R-VSLEAD(1:1). MOVE 1 TO WS-VLEN. WRITE R-VSLEAD.",
            "    CLOSE F-VSLEAD.",
            "    OPEN INPUT F-VSLEAD.",
            "    READ F-VSLEAD INTO WS-S5 END-READ.",
            "    IF WS-S5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-S5 TO WS-P5. DISPLAY \"VSL1=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    READ F-VSLEAD INTO WS-S5 END-READ.",
            "    IF WS-S5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-S5 TO WS-P5. DISPLAY \"VSL2=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    CLOSE F-VSLEAD.",
            "    OPEN OUTPUT F-VSTRAIL.",
            "    MOVE \"42-\" TO R-VSTRAIL(1:3). MOVE 3 TO WS-VLEN. WRITE R-VSTRAIL.",
            "    CLOSE F-VSTRAIL.",
            "    OPEN INPUT F-VSTRAIL.",
            "    READ F-VSTRAIL INTO WS-S5 END-READ.",
            "    IF WS-S5 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-S5 TO WS-P5. DISPLAY \"VST1=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    CLOSE F-VSTRAIL.",
            "    OPEN OUTPUT F-VDEC.",
            "    MOVE \"42\" TO R-VDEC(1:2). MOVE 2 TO WS-VLEN. WRITE R-VDEC.",
            "    MOVE \"1234\" TO R-VDEC(1:4). MOVE 4 TO WS-VLEN. WRITE R-VDEC.",
            "    MOVE 0 TO WS-VLEN. WRITE R-VDEC.",
            "    CLOSE F-VDEC.",
            "    OPEN INPUT F-VDEC.",
            "    READ F-VDEC INTO WS-DEC END-READ.",
            "    IF WS-DEC IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-DEC TO WS-P5. DISPLAY \"VD1=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    READ F-VDEC INTO WS-DEC END-READ.",
            "    IF WS-DEC IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-DEC TO WS-P5. DISPLAY \"VD2=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    READ F-VDEC INTO WS-DEC END-READ.",
            "    IF WS-DEC IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-DEC TO WS-P5. DISPLAY \"VD3=[\" WS-P5 \"]\" WS-NUM-FLG.",
            "    CLOSE F-VDEC.",
            "    OPEN INPUT F-VDEC.",
            "    READ F-VDEC INTO WS-NE END-READ. DISPLAY \"VDE=[\" WS-NE \"]\".",
            "    CLOSE F-VDEC.",
            "    OPEN OUTPUT F-VP.",
            "    MOVE \"5\" TO R-VP(1:1). MOVE 1 TO WS-VLEN. WRITE R-VP.",
            "    CLOSE F-VP.",
            "    OPEN INPUT F-VP.",
            "    READ F-VP INTO WS-P END-READ.",
            "    IF WS-P IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG END-IF.",
            "    MOVE WS-P TO WS-P2. DISPLAY \"VP=[\" WS-P2 \"]\" WS-NUM-FLG.",
            "    CLOSE F-VP.",
            "    OPEN OUTPUT F-VC3.",
            "    MOVE 0 TO WS-VLEN. WRITE R-VC3.",
            "    MOVE -42 TO R-VC3. MOVE 3 TO WS-VLEN. WRITE R-VC3.",
            "    CLOSE F-VC3.",
            "    OPEN INPUT F-VC3.",
            "    READ F-VC3 INTO WS-C3 END-READ.",
            "    IF WS-C3 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    MOVE WS-C3 TO WS-P3. DISPLAY \"VC1=[\" WS-P3 \"]\" WS-NUM-FLG.",
            "    READ F-VC3 INTO WS-C3 END-READ.",
            "    IF WS-C3 IS NUMERIC MOVE \"Y\" TO WS-NUM-FLG ELSE MOVE \"N\" TO WS-NUM-FLG"
                + " END-IF.",
            "    DISPLAY \"VC2=\" WS-NUM-FLG \"=\" WS-C3.",
            "    CLOSE F-VC3.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "read_into_regr.cbl", src, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
            "\n",
            "GAE=[AB123]",
            "GBWZ=[0000]",
            "GNE=[00123  ]",
            "GJR=[AB12345]|GBN=00000|GN=00123",
            "M=[AB123][00000  ]",
            "VI1=[42   ]N",
            "VI2=[     ]N",
            "VI3=[12345]Y=12345",
            "VSL1=[-42  ]N",
            "VSL2=[-    ]N",
            "VST1=[42-  ]N",
            "VD1=[42   ]N",
            "VD2=[1234 ]N",
            "VD3=[     ]N",
            "VDE=[42     ]",
            "VP=[5 ]N",
            "VC1=[   ]N",
            "VC2=Y=-00042",
            "");
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void readIntoUsesEffectiveWidthForSingleFixedOdoRecordsOnly() throws Exception {
    Path fixedFile = tempDir.resolve("fixed-odo.dat");
    Path varyingFile = tempDir.resolve("varying-odo.dat");
    Files.writeString(fixedFile, "1ABCD");
    Files.write(
        varyingFile, new byte[] {0, 0, 0, 5, '1', 'A', 'B', 'C', 'D', 0, 0, 0, 2, '4', 'Q'});

    String src =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. READ-ODO.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT FIXED-FILE ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL.
            SELECT VARYING-FILE ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL.
            SELECT MULTI-FILE ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD FIXED-FILE.
        01 FIXED-REC.
           05 FIXED-COUNT PIC 9.
           05 FIXED-ITEM PIC X OCCURS 1 TO 4 DEPENDING ON FIXED-COUNT.
        FD VARYING-FILE RECORD IS VARYING FROM 1 TO 5.
        01 VARYING-REC.
           05 VARYING-COUNT PIC 9.
           05 VARYING-ITEM PIC X OCCURS 1 TO 4 DEPENDING ON VARYING-COUNT.
        FD MULTI-FILE.
        01 MULTI-REC.
           05 MULTI-COUNT PIC 9.
           05 MULTI-ITEM PIC X OCCURS 1 TO 4 DEPENDING ON MULTI-COUNT.
        01 MULTI-ALT PIC X(5).
        WORKING-STORAGE SECTION.
        01 INTO-TARGET PIC X(5).
        01 MOVE-TARGET PIC X(5).
        01 RIGHT-TARGET PIC X(5) JUSTIFIED RIGHT.
        PROCEDURE DIVISION.
            OPEN INPUT FIXED-FILE VARYING-FILE MULTI-FILE.
            READ FIXED-FILE INTO INTO-TARGET.
            MOVE FIXED-REC TO MOVE-TARGET.
            DISPLAY "[" INTO-TARGET "] [" MOVE-TARGET "]".
            READ VARYING-FILE INTO RIGHT-TARGET.
            DISPLAY "[" RIGHT-TARGET "]".
            READ VARYING-FILE INTO RIGHT-TARGET.
            DISPLAY "[" RIGHT-TARGET "]".
            READ MULTI-FILE INTO INTO-TARGET.
            DISPLAY "[" INTO-TARGET "]".
            CLOSE FIXED-FILE VARYING-FILE MULTI-FILE.
        """
            .formatted(fixedFile, varyingFile, fixedFile);

    assertEquals("[1A   ] [1A   ]\n[1ABCD]\n[   4Q]\n[1ABCD]\n", compileAndRun(transpile(src)));
  }

  @Test
  void variableSequentialOversizedReadCapsDependingOnBufferAndReadInto() throws Exception {
    Path overFile = tempDir.resolve("over.dat");
    try (var out = new java.io.DataOutputStream(Files.newOutputStream(overFile))) {
      out.writeInt(10);
      out.writeBytes("ABCDEFGHIJ");
      out.writeInt(2);
      out.writeBytes("ZZ");
    }
    byte[] originalBytes = Files.readAllBytes(overFile);
    String pathStr = overFile.toAbsolutePath().toString().replace("\\", "/");
    String src =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OVER-VARYING.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-NARROW ASSIGN TO "%s"
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS ST-1.
            SELECT F-WIDE-CNT ASSIGN TO "%s"
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS ST-2.
            SELECT F-WIDE-REC ASSIGN TO "%s"
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS ST-3.
        DATA DIVISION.
        FILE SECTION.
        FD F-NARROW RECORD VARYING FROM 1 TO 4 DEPENDING ON LEN-1.
        01 REC-1 PIC X(4).
        FD F-WIDE-CNT RECORD VARYING FROM 1 TO 4 DEPENDING ON LEN-2.
        01 REC-2 PIC X(4).
        FD F-WIDE-REC RECORD VARYING FROM 1 TO 4 DEPENDING ON LEN-3.
        01 REC-3 PIC X(10).
        WORKING-STORAGE SECTION.
        01 ST-1 PIC XX.
        01 ST-2 PIC XX.
        01 ST-3 PIC XX.
        01 LEN-1 PIC 9.
        01 LEN-2 PIC 99.
        01 LEN-3 PIC 9.
        01 WS-OUT PIC X(10).
        PROCEDURE DIVISION.
            OPEN INPUT F-NARROW F-WIDE-CNT.
            MOVE ALL "Q" TO WS-OUT.
            READ F-NARROW INTO WS-OUT.
            DISPLAY ST-1 ":" LEN-1 ":[" WS-OUT "]".
            READ F-NARROW INTO WS-OUT.
            DISPLAY ST-1 ":" LEN-1 ":[" WS-OUT "]".
            MOVE ALL "Q" TO WS-OUT.
            READ F-WIDE-CNT INTO WS-OUT.
            DISPLAY ST-2 ":" LEN-2 ":[" WS-OUT "]".
            READ F-WIDE-CNT INTO WS-OUT.
            DISPLAY ST-2 ":" LEN-2 ":[" WS-OUT "]".
            CLOSE F-NARROW F-WIDE-CNT.

            OPEN I-O F-WIDE-REC.
            MOVE ALL "X" TO REC-3.
            READ F-WIDE-REC.
            DISPLAY ST-3 ":" LEN-3 ":[" REC-3 "]".
            MOVE "WXYZ" TO REC-3.
            REWRITE REC-3.
            DISPLAY "RW:" ST-3.
            MOVE ALL "Q" TO WS-OUT.
            READ F-WIDE-REC INTO WS-OUT.
            DISPLAY ST-3 ":" LEN-3 ":[" WS-OUT "]".
            CLOSE F-WIDE-REC.
        """
            .formatted(pathStr, pathStr, pathStr);

    assertEquals(
        "04:4:[ABCD      ]\n"
            + "00:2:[ZZ        ]\n"
            + "04:04:[ABCD      ]\n"
            + "00:02:[ZZ        ]\n"
            + "04:4:[ABCD      ]\n"
            + "RW:44\n"
            + "00:2:[ZZ        ]\n",
        compileAndRun(transpile(src)).replace("\r\n", "\n"));
    assertArrayEquals(originalBytes, Files.readAllBytes(overFile));
  }

  @Test
  void writesAndRewritesZeroWidthOdoRecordsWithoutStaleBytes() throws Exception {
    Path lineFile = tempDir.resolve("line-odo.dat");
    Path seqFile = tempDir.resolve("seq-odo.dat");
    String src =
        """
        >>SOURCE FORMAT FREE
        IDENTIFICATION DIVISION.
        PROGRAM-ID. WRITE-ODO.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT LINE-FILE ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL FILE STATUS IS WS-STATUS.
            SELECT SEQ-FILE ASSIGN TO "%s"
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-STATUS.
        DATA DIVISION.
        FILE SECTION.
        FD LINE-FILE.
        01 LINE-REC.
           05 LINE-ITEM PIC X OCCURS 0 TO 4 DEPENDING ON WS-COUNT.
        FD SEQ-FILE.
        01 SEQ-REC.
           05 SEQ-ITEM PIC X OCCURS 0 TO 4 DEPENDING ON WS-COUNT.
        WORKING-STORAGE SECTION.
        01 WS-COUNT PIC 9 VALUE 4.
        01 WS-STATUS PIC XX.
        PROCEDURE DIVISION.
            OPEN OUTPUT LINE-FILE SEQ-FILE.
            MOVE "ABCD" TO LINE-REC SEQ-REC.
            MOVE 0 TO WS-COUNT.
            WRITE LINE-REC. DISPLAY "LINE ZERO=" WS-STATUS.
            WRITE SEQ-REC. DISPLAY "SEQ ZERO=" WS-STATUS.
            MOVE 2 TO WS-COUNT.
            WRITE LINE-REC. DISPLAY "LINE TWO=" WS-STATUS.
            WRITE SEQ-REC. DISPLAY "SEQ TWO=" WS-STATUS.
            CLOSE LINE-FILE SEQ-FILE.
            OPEN I-O SEQ-FILE.
            MOVE 4 TO WS-COUNT.
            READ SEQ-FILE. DISPLAY "[" SEQ-REC "]".
            READ SEQ-FILE. DISPLAY "[" SEQ-REC "]".
            MOVE 0 TO WS-COUNT.
            REWRITE SEQ-REC. DISPLAY "REWRITE ZERO=" WS-STATUS.
            CLOSE SEQ-FILE.
        """
            .formatted(lineFile, seqFile);

    assertEquals(
        "LINE ZERO=00\nSEQ ZERO=00\nLINE TWO=00\nSEQ TWO=00\n[    ]\n[AB  ]\nREWRITE ZERO=00\n",
        compileAndRun(transpile(src)));
    assertEquals("\nAB\n", Files.readString(lineFile));
    assertEquals("        ", Files.readString(seqFile));
  }

  @Test
  void multiTargetBigDecimalTempImportRegressions() throws Exception {
    // 1. Multi-target MOVE from BigDecimal-returning FUNCTION into LONG targets (no BigDecimal
    //    fields).
    String moveSrc =
        programWithWs(
            "MT-MOVE-FN",
            fixedLines(areaA("01 WS-A PIC 9(10)."), areaA("01 WS-B PIC 9(10).")),
            fixedLines(
                areaB("MOVE FUNCTION INTEGER(FUNCTION NUMVAL(\"12345.9\"))"),
                areaB("    TO WS-A WS-B."),
                areaB("DISPLAY WS-A \"|\" WS-B."),
                areaB("STOP RUN.")));
    GeneratedJava moveGen = transpile(moveSrc);
    assertNoUnusedImports(moveGen);
    assertEquals("0000012345|0000012345\n", compileAndRun(moveGen));

    // 2. Multi-target in-place ADD/SUBTRACT/MULTIPLY/DIVIDE from FUNCTION NUMVAL into COMP-1/COMP-2
    //    targets (each tested independently so none can mask a missing BigDecimal import).
    String[][] arithCases = {
      {"MT-ADD-FN", "ADD FUNCTION NUMVAL(\"2.5\") TO WS-F1 WS-F2.", "12.5|22.5\n"},
      {"MT-SUB-FN", "SUBTRACT FUNCTION NUMVAL(\"2.5\") FROM WS-F1 WS-F2.", "7.5|17.5\n"},
      {"MT-MUL-FN", "MULTIPLY FUNCTION NUMVAL(\"2.5\") BY WS-F1 WS-F2.", "25.0|50.0\n"},
      {"MT-DIV-FN", "DIVIDE FUNCTION NUMVAL(\"2.5\") INTO WS-F1 WS-F2.", "4.0|8.0\n"}
    };
    for (String[] tc : arithCases) {
      String src =
          programWithWs(
              tc[0],
              fixedLines(
                  areaA("01 WS-F1 COMP-1 VALUE 10.0."), areaA("01 WS-F2 COMP-2 VALUE 20.0.")),
              fixedLines(areaB(tc[1]), areaB("DISPLAY WS-F1 \"|\" WS-F2."), areaB("STOP RUN.")));
      GeneratedJava gen = transpile(src);
      assertNoUnusedImports(gen);
      assertEquals(tc[2], compileAndRun(gen));
    }

    // 3. Multi-target in-place ADD/SUBTRACT/MULTIPLY/DIVIDE from a FILE SECTION buffer-backed
    //    PIC 9(3)V99 item (no standalone BigDecimal field) into COMP-1/COMP-2 targets.
    Path decFile = tempDir.resolve("mt_fd_dec.dat");
    Files.writeString(decFile, "00250", StandardCharsets.ISO_8859_1);
    String fdSrc =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. MT-FD-ARITH.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT F-DEC ASSIGN TO \"" + decFile.toAbsolutePath() + "\"",
            "        ORGANIZATION IS SEQUENTIAL.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD F-DEC.",
            "01 R-DEC PIC 9(3)V99.",
            "WORKING-STORAGE SECTION.",
            "01 WS-F1 COMP-1 VALUE 10.0.",
            "01 WS-F2 COMP-2 VALUE 20.0.",
            "PROCEDURE DIVISION.",
            "    OPEN INPUT F-DEC.",
            "    READ F-DEC END-READ.",
            "    ADD R-DEC TO WS-F1 WS-F2.",
            "    DISPLAY \"A=\" WS-F1 \"|\" WS-F2.",
            "    SUBTRACT R-DEC FROM WS-F1 WS-F2.",
            "    DISPLAY \"S=\" WS-F1 \"|\" WS-F2.",
            "    MULTIPLY R-DEC BY WS-F1 WS-F2.",
            "    DISPLAY \"M=\" WS-F1 \"|\" WS-F2.",
            "    DIVIDE R-DEC INTO WS-F1 WS-F2.",
            "    DISPLAY \"D=\" WS-F1 \"|\" WS-F2.",
            "    CLOSE F-DEC.",
            "    STOP RUN.");
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram fdAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "mt_fd_arith.cbl", fdSrc, SourceFormat.FIXED, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava fdGen = JavaCodeGenerator.generate(fdAnalyzed);
    assertStandaloneInvariants(fdGen);
    assertNoUnusedImports(fdGen);
    assertEquals("A=12.5|22.5\nS=10.0|20.0\nM=25.0|50.0\nD=10.0|20.0\n", compileAndRun(fdGen));
  }

  @Test
  void figurativeZeroVsAlphanumericFigurativeComparisonsCompileAndRunStrict() throws Exception {
    String src =
        programWithWs(
            "FIG-ZERO-CMP",
            fixedLines(areaA("01 WS-X PIC X(3) VALUE \"050\".")),
            fixedLines(
                areaB("IF ZEROS = ALL \"00\" DISPLAY \"1:T\" ELSE DISPLAY \"1:F\" END-IF."),
                areaB("IF ZEROS = ALL \"01\" DISPLAY \"2:T\" ELSE DISPLAY \"2:F\" END-IF."),
                areaB("IF ALL \"00\" = ZEROS DISPLAY \"3:T\" ELSE DISPLAY \"3:F\" END-IF."),
                areaB("IF ZEROS < ALL \"01\" DISPLAY \"4:T\" ELSE DISPLAY \"4:F\" END-IF."),
                areaB("IF ZEROS > ALL \"00\" DISPLAY \"5:T\" ELSE DISPLAY \"5:F\" END-IF."),
                areaB("IF ZEROS NOT = ALL \"01\" DISPLAY \"6:T\" ELSE DISPLAY \"6:F\""),
                areaB("END-IF."),
                areaB("IF ZEROS > QUOTES DISPLAY \"7:T\" ELSE DISPLAY \"7:F\" END-IF."),
                areaB("IF ZEROS < HIGH-VALUES DISPLAY \"8:T\" ELSE DISPLAY \"8:F\""),
                areaB("END-IF."),
                areaB("IF LOW-VALUES < ZEROS DISPLAY \"9:T\" ELSE DISPLAY \"9:F\""),
                areaB("END-IF."),
                areaB("IF SPACES = ALL \"  \" DISPLAY \"10:T\" ELSE DISPLAY \"10:F\""),
                areaB("END-IF."),
                areaB("IF NOT (ZEROS = ALL \"01\") DISPLAY \"11:T\" ELSE DISPLAY \"11:F\""),
                areaB("END-IF."),
                areaB("IF ZEROS = ALL \"01\" OR ALL \"00\""),
                areaB("    DISPLAY \"12:T\" ELSE DISPLAY \"12:F\" END-IF."),
                areaB("EVALUATE ZEROS"),
                areaB("    WHEN 1 DISPLAY \"E1:1\""),
                areaB("    WHEN ALL \"01\" DISPLAY \"E1:ALL01\""),
                areaB("    WHEN ALL \"00\" DISPLAY \"E1:ALL00\""),
                areaB("    WHEN 0 DISPLAY \"E1:0\""),
                areaB("    WHEN OTHER DISPLAY \"E1:OTHER\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ZEROS"),
                areaB("    WHEN ALL \"0\" THRU ALL \"9\" DISPLAY \"E2:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E2:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ZEROS"),
                areaB("    WHEN ZERO THRU ALL \"9\" DISPLAY \"E3:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E3:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ZEROS"),
                areaB("    WHEN \"0\" THRU ALL \"9\" DISPLAY \"E4:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E4:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ZEROS"),
                areaB("    WHEN NOT ALL \"01\" DISPLAY \"E5:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E5:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ALL \"00\""),
                areaB("    WHEN ZEROS DISPLAY \"E6:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E6:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ALL \"00\""),
                areaB("    WHEN ZEROS THRU \"99\" DISPLAY \"E7:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E7:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE ALL \"00\""),
                areaB("    WHEN LOW-VALUES THRU HIGH-VALUES DISPLAY \"E8:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E8:BAD\""),
                areaB("END-EVALUATE."),
                areaB("EVALUATE WS-X"),
                areaB("    WHEN ZEROS THRU ALL \"9\" DISPLAY \"E9:OK\""),
                areaB("    WHEN OTHER DISPLAY \"E9:BAD\""),
                areaB("END-EVALUATE."),
                areaB("STOP RUN.")));
    GeneratedJava gen = transpile(src);
    assertNoUnusedImports(gen);
    assertTrue(
        gen.sourceCode()
            .contains("CblData.cmpFigurativeToFigurative(\"0\", \"00\", _cblCollation)"),
        () ->
            "Expected cmpFigurativeToFigurative(\"0\", \"00\", _cblCollation):\n"
                + gen.sourceCode());
    assertTrue(
        gen.sourceCode()
            .contains("CblData.cmpFigurativeToFigurative(\"00\", \"0\", _cblCollation)"),
        () ->
            "Expected cmpFigurativeToFigurative(\"00\", \"0\", _cblCollation):\n"
                + gen.sourceCode());
    assertEquals(
        String.join(
                "\n",
                "1:T",
                "2:F",
                "3:T",
                "4:T",
                "5:F",
                "6:T",
                "7:T",
                "8:T",
                "9:T",
                "10:T",
                "11:T",
                "12:T",
                "E1:ALL00",
                "E2:OK",
                "E3:OK",
                "E4:OK",
                "E5:OK",
                "E6:OK",
                "E7:OK",
                "E8:OK",
                "E9:OK")
            + "\n",
        compileAndRun(gen).replace("\r\n", "\n"));

    String zeroOnlySrc =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. FIG-ZERO-ONLY."),
            areaA("PROCEDURE DIVISION."),
            areaB("IF ZEROS = ZEROS DISPLAY \"Z=Z\" END-IF."),
            areaB("STOP RUN."));
    GeneratedJava zeroOnly = transpile(zeroOnlySrc);
    assertFalse(
        zeroOnly.sourceCode().contains("CblData"),
        () -> "ZEROS = ZEROS should not import or reference CblData:\n" + zeroOnly.sourceCode());
    assertNoUnusedImports(zeroOnly);
    assertEquals("Z=Z\n", compileAndRun(zeroOnly).replace("\r\n", "\n"));
  }

  @Test
  void emitsOwnerClassLiteralInRuntimeContextConstructorsAndMain() throws Exception {
    String src =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. OWNER-CTX."),
            areaA("PROCEDURE DIVISION."),
            areaB("DISPLAY \"CTX-OK\"."),
            areaB("STOP RUN."));

    DiagnosticBag bag1 = new DiagnosticBag();
    AnalyzedProgram analyzed1 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("owner_ctx.cbl", src, SourceFormat.FIXED, bag1),
                    bag1),
                bag1),
            bag1);
    assertFalse(bag1.hasErrors(), () -> "Errors: " + bag1.errors());
    GeneratedJava unnamed = JavaCodeGenerator.generate(analyzed1);
    assertTrue(
        unnamed.sourceCode().contains("this(CblRuntimeContext.resolveDefault(OwnerCtx.class));"));
    assertTrue(
        unnamed
            .sourceCode()
            .contains(
                "this._cblCtx = context != null ? context :"
                    + " CblRuntimeContext.resolveDefault(OwnerCtx.class);"));
    assertTrue(
        unnamed
            .sourceCode()
            .contains(
                "OwnerCtx program = new OwnerCtx(CblRuntimeContext.fromMainArgs(args,"
                    + " OwnerCtx.class));"));
    assertFalse(unnamed.sourceCode().contains("import java."));
    assertStandaloneInvariants(unnamed);
    assertNoUnusedImports(unnamed);
    assertEquals("CTX-OK\n", compileAndRun(unnamed).replace("\r\n", "\n"));

    DiagnosticBag bag2 = new DiagnosticBag();
    AnalyzedProgram analyzed2 =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "owner_ctx_pkg.cbl", src, SourceFormat.FIXED, bag2),
                    bag2),
                bag2),
            bag2,
            List.of(),
            "com.example.cobol");
    assertFalse(bag2.hasErrors(), () -> "Errors: " + bag2.errors());
    GeneratedJava packaged = JavaCodeGenerator.generate(analyzed2, "com.example.cobol");
    assertTrue(packaged.sourceCode().contains("package com.example.cobol;"));
    assertTrue(
        packaged.sourceCode().contains("this(CblRuntimeContext.resolveDefault(OwnerCtx.class));"));
    assertTrue(
        packaged
            .sourceCode()
            .contains(
                "this._cblCtx = context != null ? context :"
                    + " CblRuntimeContext.resolveDefault(OwnerCtx.class);"));
    assertTrue(
        packaged
            .sourceCode()
            .contains(
                "OwnerCtx program = new OwnerCtx(CblRuntimeContext.fromMainArgs(args,"
                    + " OwnerCtx.class));"));
    assertFalse(packaged.sourceCode().contains("import java."));
    assertFalse(
        packaged.sourceCode().matches("(?s).*\\bdev\\.cblang\\.(?!runtime\\.).*"),
        () -> "Unexpected compiler-internal reference:\n" + packaged.sourceCode());
    assertNoUnusedImports(packaged);
    Path pkgDir = compileIsolated(packaged);
    assertEquals("CTX-OK\n", runIsolated(pkgDir, packaged.fqcn()).replace("\r\n", "\n"));
  }

  @Test
  void refModGroupMoveAndObjectRefLiteralMoveGuard() throws Exception {
    // G1: MOVE buffer-backed LONG, COMP-3, and BIG_DECIMAL to ref-mod group target.
    String g1Cobol =
        fixedLines(
            areaA("IDENTIFICATION DIVISION."),
            areaA("PROGRAM-ID. G1-REFMOD-GRP."),
            areaA("DATA DIVISION."),
            areaA("WORKING-STORAGE SECTION."),
            areaA("01 WS-NUM-L PIC S9(4) COMP VALUE -42."),
            areaA("01 WS-NUM-P PIC S9(4) COMP-3 VALUE -123."),
            areaA("01 WS-NUM-B PIC 9(19) COMP-3 VALUE 1234567890123456789."),
            areaA("01 WS-NUM-Z PIC 9(4) VALUE 77."),
            areaA("01 WS-GRP."),
            areaB("05 WS-GA PIC X(4)."),
            areaB("05 WS-GB PIC X(4)."),
            areaA("01 WS-BIG-GRP."),
            areaB("05 WS-BGA PIC X(20)."),
            areaA("01 WS-GRP2."),
            areaB("05 WS-G2A PIC X(4)."),
            areaB("05 WS-G2B PIC X(4)."),
            areaA("01 WS-GRP3."),
            areaB("05 WS-G3A PIC X(4)."),
            areaA("01 WS-GRP4."),
            areaB("05 WS-G4A PIC X(8)."),
            areaA("PROCEDURE DIVISION."),
            areaB("MOVE WS-NUM-L TO WS-GRP(1:4)."),
            areaB("MOVE WS-NUM-P TO WS-GRP(5:4)."),
            areaB("MOVE WS-NUM-B TO WS-BIG-GRP(1:19)."),
            areaB("MOVE WS-NUM-Z TO WS-GRP2."),
            areaB("MOVE WS-NUM-L TO WS-GRP3 WS-GRP4(1:4)."),
            areaB("DISPLAY \"[\" WS-GRP \"][\" WS-BIG-GRP \"][\""),
            areaB("    WS-GRP2 \"][\" WS-GRP4 \"]\"."),
            areaB("STOP RUN."));
    GeneratedJava g1Gen = transpile(g1Cobol);
    assertNoUnusedImports(g1Gen);
    assertEquals(
        "[00420123][1234567890123456789 ][0077    ][0042    ]\n",
        compileAndRun(g1Gen).replace("\r\n", "\n"));

    // SC1: defensive codegen guard rejects direct AST MOVE literal -> OBJECT_REF.
    ResolvedDataItem objItem =
        new ResolvedDataItem(
            new DataItem(77, "WS-OBJ", null, Usage.OBJECT_REFERENCE, null, SPAN),
            JavaTypeKind.OBJECT_REF,
            "wsObj",
            0,
            0,
            false,
            0,
            Usage.OBJECT_REFERENCE,
            StorageKind.PLAIN,
            false,
            null,
            0,
            0,
            List.of(),
            null,
            null,
            "java.lang.Object");
    Program objProg =
        new Program(
            "OBJ-LIT",
            SPAN,
            List.of(),
            List.of(
                new MoveStmt(
                    new StringLiteral("X", SPAN),
                    List.of(new IdentifierRef("WS-OBJ", SPAN)),
                    SPAN)),
            SPAN);
    AnalyzedProgram objAnalyzed =
        new AnalyzedProgram(objProg, "ObjLit", new SymbolTable(List.of(objItem)));
    assertThrows(IllegalArgumentException.class, () -> JavaCodeGenerator.generate(objAnalyzed));
  }

  @Test
  void readIntoFormatsNumericFdRecordsForAlphaAndRefModTargets() throws Exception {
    Path fcPath = tempDir.resolve("fc.dat");
    Path fpPath = tempDir.resolve("fp.dat");
    Path fdPath = tempDir.resolve("fd.dat");
    Path fvlPath = tempDir.resolve("fvl.dat");
    Path fvbPath = tempDir.resolve("fvb.dat");
    Path fvpPath = tempDir.resolve("fvp.dat");

    String cobol =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. G3-READ-INTO.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT FC-FILE ASSIGN TO WS-FC-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT FP-FILE ASSIGN TO WS-FP-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT FD-FILE ASSIGN TO WS-FD-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT FVL-FILE ASSIGN TO WS-FVL-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT FVB-FILE ASSIGN TO WS-FVB-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT FVP-FILE ASSIGN TO WS-FVP-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD FC-FILE.",
            "01 FC-REC PIC S9(4) COMP.",
            "FD FP-FILE.",
            "01 FP-REC PIC S9(4) COMP-3.",
            "FD FD-FILE.",
            "01 FD-REC PIC S9(4).",
            "FD FVL-FILE RECORD IS VARYING IN SIZE FROM 1 TO 6 CHARACTERS DEPENDING ON WS-VLEN.",
            "01 FVL-REC PIC S9(6).",
            "FD FVB-FILE RECORD IS VARYING IN SIZE FROM 1 TO 20 CHARACTERS DEPENDING ON WS-VLEN.",
            "01 FVB-REC PIC 9(20).",
            "FD FVP-FILE RECORD IS VARYING IN SIZE FROM 1 TO 3 CHARACTERS DEPENDING ON WS-VLEN.",
            "01 FVP-REC PIC S9(5) COMP-3.",
            "WORKING-STORAGE SECTION.",
            "01 WS-FC-PATH  PIC X(256) VALUE \"" + fcPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FP-PATH  PIC X(256) VALUE \"" + fpPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FD-PATH  PIC X(256) VALUE \"" + fdPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FVL-PATH PIC X(256) VALUE \"" + fvlPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FVB-PATH PIC X(256) VALUE \"" + fvbPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FVP-PATH PIC X(256) VALUE \"" + fvpPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FS  PIC XX.",
            "01 WS-VLEN PIC 9(4) VALUE 0.",
            "01 WS-A4  PIC X(4) VALUE SPACES.",
            "01 WS-A6  PIC X(6) VALUE SPACES.",
            "01 WS-A20 PIC X(20) VALUE SPACES.",
            "01 WS-R8  PIC X(8) VALUE \"XXXXXXXX\".",
            "01 WS-R22 PIC X(22) VALUE ALL \"X\".",
            "01 WS-C3  PIC S9(5) COMP-3 VALUE 0.",
            "PROCEDURE DIVISION.",
            "    OPEN OUTPUT FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    MOVE -42 TO FC-REC. WRITE FC-REC.",
            "    MOVE -123 TO FP-REC. WRITE FP-REC.",
            "    MOVE -56 TO FD-REC. WRITE FD-REC.",
            "    MOVE 6 TO WS-VLEN. MOVE -78 TO FVL-REC. WRITE FVL-REC.",
            "    MOVE 20 TO WS-VLEN. MOVE 12345678901234567890 TO FVB-REC. WRITE FVB-REC.",
            "    MOVE 3 TO WS-VLEN. MOVE -12345 TO FVP-REC. WRITE FVP-REC.",
            "    CLOSE FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    OPEN INPUT FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    READ FC-FILE INTO WS-A4.",
            "    DISPLAY \"FC=\" WS-A4.",
            "    READ FP-FILE INTO WS-A4.",
            "    DISPLAY \"FP=\" WS-A4.",
            "    READ FD-FILE INTO WS-A4.",
            "    DISPLAY \"FD=\" WS-A4.",
            "    READ FVL-FILE INTO WS-A6.",
            "    DISPLAY \"FVL=\" WS-A6.",
            "    READ FVB-FILE INTO WS-A20.",
            "    DISPLAY \"FVB=\" WS-A20.",
            "    READ FVP-FILE INTO WS-C3.",
            "    DISPLAY \"FVP=\" WS-C3.",
            "    CLOSE FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    OPEN INPUT FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    MOVE \"XXXXXXXX\" TO WS-R8. READ FC-FILE INTO WS-R8(3:4). DISPLAY \"RFC=\" WS-R8.",
            "    MOVE \"XXXXXXXX\" TO WS-R8. READ FP-FILE INTO WS-R8(2:4). DISPLAY \"RFP=\" WS-R8.",
            "    MOVE \"XXXXXXXX\" TO WS-R8. READ FD-FILE INTO WS-R8(5:4). DISPLAY \"RFD=\" WS-R8.",
            "    MOVE \"XXXXXXXX\" TO WS-R8.",
            "    READ FVL-FILE INTO WS-R8(2:6). DISPLAY \"RFVL=\" WS-R8.",
            "    MOVE ALL \"X\" TO WS-R22.",
            "    READ FVB-FILE INTO WS-R22(2:20). DISPLAY \"RFVB=\" WS-R22.",
            "    MOVE \"XXXXXXXX\" TO WS-R8.",
            "    READ FVP-FILE INTO WS-R8(2:5). DISPLAY \"RFVP=\" WS-R8.",
            "    CLOSE FC-FILE FP-FILE FD-FILE FVL-FILE FVB-FILE FVP-FILE.",
            "    STOP RUN.");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("g3_read_into.cbl", cobol, SourceFormat.FREE, bag);
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(pre, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        String.join(
                "\n",
                "FC=0042",
                "FP=0123",
                "FD=0056",
                "FVL=00007Q",
                "FVB=12345678901234567890",
                "FVP=-12345",
                "RFC=XX0042XX",
                "RFP=X0123XXX",
                "RFD=XXXX0056",
                "RFVL=X00007QX",
                "RFVB=X12345678901234567890X",
                "RFVP=X\u00124]  XX")
            + "\n",
        compileAndRun(gen));
  }

  @Test
  void clampsWriteRewriteDependingOnAndAdvancingLinesWithoutWraparound() throws Exception {
    Path vlPath = tempDir.resolve("vl.dat");
    Path vbPath = tempDir.resolve("vb.dat");
    Path advPath = tempDir.resolve("adv.txt");

    String cobol =
        String.join(
            "\n",
            ">>SOURCE FORMAT FREE",
            "IDENTIFICATION DIVISION.",
            "PROGRAM-ID. G6-CLAMP.",
            "ENVIRONMENT DIVISION.",
            "INPUT-OUTPUT SECTION.",
            "FILE-CONTROL.",
            "    SELECT VL-FILE ASSIGN TO WS-VL-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT VB-FILE ASSIGN TO WS-VB-PATH",
            "        ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.",
            "    SELECT ADV-FILE ASSIGN TO WS-ADV-PATH",
            "        ORGANIZATION IS LINE SEQUENTIAL FILE STATUS IS WS-FS.",
            "DATA DIVISION.",
            "FILE SECTION.",
            "FD VL-FILE RECORD IS VARYING IN SIZE FROM 2 TO 10 CHARACTERS DEPENDING ON WS-VLEN-L.",
            "01 VL-REC PIC X(10).",
            "FD VB-FILE RECORD IS VARYING IN SIZE FROM 2 TO 10 CHARACTERS DEPENDING ON WS-VLEN-B.",
            "01 VB-REC PIC X(10).",
            "FD ADV-FILE.",
            "01 ADV-REC PIC X(4).",
            "WORKING-STORAGE SECTION.",
            "01 WS-VL-PATH  PIC X(256) VALUE \"" + vlPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-VB-PATH  PIC X(256) VALUE \"" + vbPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-ADV-PATH PIC X(256) VALUE \"" + advPath.toString().replace("\"", "\"\"") + "\".",
            "01 WS-FS       PIC XX.",
            "01 WS-VLEN-L   PIC S9(10) VALUE 0.",
            "01 WS-VLEN-B   PIC S9(20) VALUE 0.",
            "01 WS-ADV-NL   PIC S9(10) VALUE -4294967295.",
            "01 WS-ADV-NB   PIC S9(20) VALUE -18446744073709551615.",
            "01 WS-ADV-PL   PIC 9(10)  VALUE 4294967297.",
            "01 WS-ADV-PB   PIC 9(20)  VALUE 18446744073709551617.",
            "PROCEDURE DIVISION.",
            "    OPEN OUTPUT VL-FILE.",
            "    MOVE 4294967300 TO WS-VLEN-L. MOVE \"ABCDEFGHIJ\" TO VL-REC. WRITE VL-REC.",
            "    DISPLAY \"WVL-OVR=\" WS-FS.",
            "    MOVE 4 TO WS-VLEN-L. MOVE \"ABCD\" TO VL-REC. WRITE VL-REC.",
            "    DISPLAY \"WVL-OK=\" WS-FS.",
            "    CLOSE VL-FILE.",
            "    OPEN I-O VL-FILE.",
            "    READ VL-FILE.",
            "    MOVE 4294967300 TO WS-VLEN-L. REWRITE VL-REC.",
            "    DISPLAY \"RWVL-OVR=\" WS-FS.",
            "    CLOSE VL-FILE.",
            "    OPEN OUTPUT VB-FILE.",
            "    MOVE 18446744073709551620 TO WS-VLEN-B.",
            "    MOVE \"ABCDEFGHIJ\" TO VB-REC. WRITE VB-REC.",
            "    DISPLAY \"WVB-OVR=\" WS-FS.",
            "    MOVE 4 TO WS-VLEN-B. MOVE \"WXYZ\" TO VB-REC. WRITE VB-REC.",
            "    DISPLAY \"WVB-OK=\" WS-FS.",
            "    CLOSE VB-FILE.",
            "    OPEN I-O VB-FILE.",
            "    READ VB-FILE.",
            "    MOVE 18446744073709551620 TO WS-VLEN-B. REWRITE VB-REC.",
            "    DISPLAY \"RWVB-OVR=\" WS-FS.",
            "    CLOSE VB-FILE.",
            "    OPEN OUTPUT ADV-FILE.",
            "    MOVE \"LINE\" TO ADV-REC.",
            "    WRITE ADV-REC AFTER ADVANCING WS-ADV-NL LINES.",
            "    WRITE ADV-REC AFTER ADVANCING WS-ADV-NB LINES.",
            "    IF WS-FS = \"99\"",
            "        WRITE ADV-REC AFTER ADVANCING WS-ADV-PL LINES",
            "        WRITE ADV-REC AFTER ADVANCING WS-ADV-PB LINES",
            "        WRITE ADV-REC AFTER ADVANCING 99999999999999999999 LINES",
            "        WRITE ADV-REC AFTER ADVANCING FUNCTION INTEGER("
                + "FUNCTION NUMVAL(\"99999999999999999999\")) LINES",
            "    END-IF.",
            "    CLOSE ADV-FILE.",
            "    DISPLAY \"ADV=\" WS-FS.",
            "    STOP RUN.");

    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("g6_clamp.cbl", cobol, SourceFormat.FREE, bag);
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(Parser.parse(Lexer.tokenize(pre, bag), bag), bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertTrue(
        gen.sourceCode().contains("Math.clamp(") && gen.sourceCode().contains("Integer.MAX_VALUE)"),
        () -> "Expected Math.clamp(..., Integer.MAX_VALUE) in:\n" + gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("2147483647"),
        () -> "Expected clamped literal Integer.MAX_VALUE in:\n" + gen.sourceCode());
    assertEquals(
        String.join(
                "\n",
                "WVL-OVR=44",
                "WVL-OK=00",
                "RWVL-OVR=44",
                "WVB-OVR=44",
                "WVB-OK=00",
                "RWVB-OVR=44",
                "ADV=00")
            + "\n",
        compileAndRun(gen));
    assertEquals("LINE\rLINE\n", Files.readString(advPath, StandardCharsets.UTF_8));
  }

  @Test
  void phase3ReviewCodegenRegressionsComp1PrecisionComp3NumericOdoInitPlainGroupMoveAndRepeatedRun()
      throws Exception {
    // 1. COMP-1 0.1 arithmetic precision, COMP-3 IS NUMERIC, INITIALIZE with subordinate ODO,
    //    PLAIN vs BUFFER numeric-to-group MOVE parity, and >18-digit clamping.
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CG-REV-1.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-F1 USAGE COMP-1 VALUE 0.1.
        01 WS-DEC PIC 9V9(4) VALUE 0.
        01 WS-PLAIN-P PIC S9(4) COMP-3 VALUE -123.
        01 WS-BUF-WRAP.
           05 WS-BUF-P PIC S9(4) COMP-3 VALUE -123.
        01 WS-GRP1.
           05 WS-G1-X PIC X(3).
        01 WS-GRP2.
           05 WS-G2-X PIC X(3).
        01 WS-BAD-PACK.
           05 WS-PACK-ITEM PIC S9(3) COMP-3 VALUE 123.
        01 WS-BAD-RAW REDEFINES WS-BAD-PACK PIC X(2).
        01 WS-ODO-REC.
           05 WS-CNT PIC 9 VALUE 2.
           05 WS-ELEM PIC X(2) OCCURS 1 TO 3 TIMES DEPENDING ON WS-CNT.
        PROCEDURE DIVISION.
            COMPUTE WS-DEC = WS-F1 + 0.2.
            DISPLAY "C1=" WS-DEC.
            MOVE WS-PLAIN-P TO WS-GRP1.
            MOVE WS-BUF-P TO WS-GRP2.
            IF WS-GRP1 = WS-GRP2
                DISPLAY "GRP-EQ=YES"
            ELSE
                DISPLAY "GRP-EQ=NO"
            END-IF.
            IF WS-PACK-ITEM IS NUMERIC
                DISPLAY "P1=NUM"
            END-IF.
            MOVE "AB" TO WS-BAD-RAW.
            IF WS-PACK-ITEM IS NUMERIC
                DISPLAY "P2=BAD"
            ELSE
                DISPLAY "P2=NONNUM"
            END-IF.
            MOVE 3 TO WS-CNT.
            MOVE "AA" TO WS-ELEM(1).
            MOVE "BB" TO WS-ELEM(2).
            MOVE "CC" TO WS-ELEM(3).
            MOVE 2 TO WS-CNT.
            INITIALIZE WS-ODO-REC.
            MOVE 3 TO WS-CNT.
            DISPLAY "ODO=[" WS-ELEM(1) WS-ELEM(2) WS-ELEM(3) "]".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("cg_rev1.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        "C1=0.3000\nGRP-EQ=YES\nP1=NUM\nP2=NONNUM\nODO=[AABBCC]\n",
        compileAndRun(gen).replace("\r\n", "\n"));

    // 2. Repeated run() calls on one instance retain both PLAIN and BUFFER WORKING-STORAGE state.
    String stateCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STATE-RETAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-PLAIN PIC 9(2) VALUE 1.
        01 WS-BUF-GRP.
           05 WS-BUF PIC 9(2) VALUE 10.
        PROCEDURE DIVISION.
            ADD 1 TO WS-PLAIN.
            ADD 1 TO WS-BUF.
            DISPLAY WS-PLAIN "|" WS-BUF.
            STOP RUN.
        """;
    DiagnosticBag stateBag = new DiagnosticBag();
    AnalyzedProgram stateAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "state_retain.cbl", stateCobol, SourceFormat.FREE, stateBag),
                    stateBag),
                stateBag),
            stateBag);
    assertFalse(stateBag.hasErrors(), () -> "Errors: " + stateBag.errors());
    GeneratedJava stateGen = JavaCodeGenerator.generate(stateAnalyzed);
    assertTrue(stateGen.sourceCode().contains("_cblInitBuffers();"), stateGen.sourceCode());
    Path outDir = Files.createDirectory(tempDir.resolve("state-retain-classes"));
    CompileResult cr = JavaSourceCompiler.compile(stateGen, outDir);
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    java.io.ByteArrayOutputStream cap = new java.io.ByteArrayOutputStream();
    try (java.net.URLClassLoader loader =
        new java.net.URLClassLoader(
            new java.net.URL[] {outDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> progCls = Class.forName(stateGen.fqcn(), true, loader);
      java.io.PrintStream capPs = new java.io.PrintStream(cap, true, StandardCharsets.UTF_8);
      Object ctx =
          dev.cblang.runtime.config.CblRuntimeContext.builder()
              .console(new dev.cblang.runtime.io.CblConsole(null, capPs, capPs))
              .build();
      Object instance =
          progCls
              .getConstructor(dev.cblang.runtime.config.CblRuntimeContext.class)
              .newInstance(ctx);
      java.lang.reflect.Method runMethod = progCls.getMethod("run");
      runMethod.invoke(instance);
      runMethod.invoke(instance);
    }
    assertEquals("02|11\n03|12\n", cap.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  @Test
  void plainAndBufferStorageEquivalenceMatrixAcrossUsagesAndPicPScaling(@TempDir Path tempDir)
      throws Exception {
    // Cross-product of PIC shapes (int, signed int, V-decimal, trailing-P, leading-P) x USAGEs
    // (DISPLAY, SIGN LEADING SEPARATE, COMP-3, COMP, COMP-5) plus COMP-1/COMP-2 verifying
    // identical DISPLAY, MOVE-to-group raw bytes, and arithmetic across 01 PLAIN vs 05 BUFFER.
    record CaseSpec(String id, String clause, String val) {}
    List<CaseSpec> cases =
        List.of(
            new CaseSpec("U4-DSP", "PIC 9(4)", "42"),
            new CaseSpec("S4-DSP", "PIC S9(4)", "-42"),
            new CaseSpec("S4-SEP", "PIC S9(4) SIGN IS LEADING SEPARATE", "-42"),
            new CaseSpec("DEC-DSP", "PIC S9(3)V99", "-12.34"),
            new CaseSpec("TP-DSP", "PIC 99PPP", "42000"),
            new CaseSpec("STP-DSP", "PIC S99PPP", "-42000"),
            new CaseSpec("LP-DSP", "PIC VPPP99", "0.00075"),
            new CaseSpec("SLP-DSP", "PIC SVPPP99", "-0.00075"),
            new CaseSpec("DEC-C3", "PIC S9(3)V99 COMP-3", "-12.34"),
            new CaseSpec("TP-C3", "PIC 99PPP COMP-3", "42000"),
            new CaseSpec("LP-C3", "PIC SVPPP99 COMP-3", "-0.00075"),
            new CaseSpec("S4-CMP", "PIC S9(4) COMP", "-42"),
            new CaseSpec("DEC-CMP", "PIC S9(3)V99 COMP", "-12.34"),
            new CaseSpec("TP-CMP", "PIC S99PPP COMP", "-42000"),
            new CaseSpec("LP-CMP", "PIC SVPPP99 COMP", "-0.00075"),
            new CaseSpec("S4-C5", "PIC S9(4) COMP-5", "-42"),
            new CaseSpec("DEC-C5", "PIC S9(3)V99 COMP-5", "-12.34"),
            new CaseSpec("F1-C1", "USAGE COMP-1", "1.5"),
            new CaseSpec("F2-C2", "USAGE COMP-2", "-2.25"));

    StringBuilder ws = new StringBuilder();
    StringBuilder proc = new StringBuilder();
    ws.append("01 WS-PG.\n   05 WS-PX PIC X(10) VALUE SPACES.\n");
    ws.append("01 WS-BG.\n   05 WS-BX PIC X(10) VALUE SPACES.\n");
    ws.append("01 WS-BUF-HOST.\n");
    for (CaseSpec cs : cases) {
      ws.append("   05 B-")
          .append(cs.id())
          .append(' ')
          .append(cs.clause())
          .append(" VALUE ")
          .append(cs.val())
          .append(".\n");
    }
    for (CaseSpec cs : cases) {
      ws.append("01 P-")
          .append(cs.id())
          .append(' ')
          .append(cs.clause())
          .append(" VALUE ")
          .append(cs.val())
          .append(".\n");
    }
    for (CaseSpec cs : cases) {
      proc.append("    MOVE SPACES TO WS-PG WS-BG.\n");
      proc.append("    MOVE P-").append(cs.id()).append(" TO WS-PG.\n");
      proc.append("    MOVE B-").append(cs.id()).append(" TO WS-BG.\n");
      proc.append("    IF WS-PG NOT = WS-BG\n");
      proc.append("        DISPLAY \"MISMATCH-RAW:").append(cs.id()).append("\"\n");
      proc.append("    END-IF.\n");
      proc.append("    IF P-").append(cs.id()).append(" NOT = B-").append(cs.id()).append("\n");
      proc.append("        DISPLAY \"MISMATCH-VAL:").append(cs.id()).append("\"\n");
      proc.append("    END-IF.\n");
      proc.append("    MOVE 0 TO P-").append(cs.id()).append(" B-").append(cs.id()).append(".\n");
      proc.append("    MOVE WS-BG TO P-").append(cs.id()).append(".\n");
      proc.append("    MOVE WS-BG TO B-").append(cs.id()).append(".\n");
      proc.append("    IF P-").append(cs.id()).append(" NOT = B-").append(cs.id()).append("\n");
      proc.append("        DISPLAY \"MISMATCH-REV:").append(cs.id()).append("\"\n");
      proc.append("    END-IF.\n");
    }
    proc.append(
        "    DISPLAY \"MATRIX-OK|\" P-LP-DSP \"|\" B-LP-DSP \"|\" P-TP-C3 \"|\" B-TP-C3.\n");
    proc.append("    STOP RUN.\n");

    String cobol =
        "IDENTIFICATION DIVISION.\n"
            + "PROGRAM-ID. PLAIN-BUF-MATRIX.\n"
            + "DATA DIVISION.\n"
            + "WORKING-STORAGE SECTION.\n"
            + ws
            + "PROCEDURE DIVISION.\n"
            + proc;

    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("pb_matrix.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag,
            List.of(),
            "com.acme.matrix");
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());

    // 1-arg JavaCodeGenerator.generate(analyzed) preserves analyzed.targetPackage().
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertEquals("com.acme.matrix", gen.packageName());
    assertTrue(gen.sourceCode().startsWith("package com.acme.matrix;\n"));
    Path clsDir = Files.createDirectories(tempDir.resolve("matrix-cls"));
    CompileResult cr = JavaSourceCompiler.compile(gen, clsDir);
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    RunResult rr = ProgramRunner.runCapturing(clsDir, gen.fqcn());
    assertEquals(0, rr.exitCode(), rr.stderr());
    assertEquals("MATRIX-OK|.00075|.00075|42000|42000\n", rr.stdout().replace("\r\n", "\n"));

    // Invalid package name in 2-arg generate(program, packageName) throws IllegalArgumentException.
    assertThrows(
        IllegalArgumentException.class, () -> JavaCodeGenerator.generate(analyzed, "123.bad"));
  }

  @Test
  void
      handlesSignSeparateStringUnstringInspectConvertingSearchAllFloatAndOverriddenPackageShadowing(
          @TempDir Path tempDir) throws Exception {
    // 1. SIGN IS LEADING/TRAILING SEPARATE in STRING & delimited UNSTRING, INSPECT
    //    CONVERTING figurative ALL vs dynamic non-figurative mismatch, and SEARCH ALL with float.
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CG-FIXES.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-SL  PIC S9(3) SIGN IS LEADING SEPARATE VALUE 42.
        01 WS-ST  PIC S9(3) SIGN IS TRAILING SEPARATE VALUE -42.
        01 WS-OUT PIC X(12) VALUE SPACES.
        01 WS-IN  PIC X(12) VALUE "+042,042-,OK".
        01 WS-U1  PIC S9(3) SIGN IS LEADING SEPARATE VALUE 0.
        01 WS-U2  PIC S9(3) SIGN IS TRAILING SEPARATE VALUE 0.
        01 WS-U3  PIC X(2) VALUE SPACES.
        01 WS-CV  PIC X(5) VALUE "ABABA".
        01 WS-F1  PIC X(2) VALUE "AB".
        01 WS-T1  PIC X(1) VALUE "*".
        01 WS-TBL.
           05 WS-ROW OCCURS 3 TIMES ASCENDING KEY IS K-INT INDEXED BY TI.
              10 K-INT PIC 9(3).
              10 V-INT PIC X(2).
        01 WS-FLT USAGE COMP-1 VALUE 20.
        01 WS-DBL USAGE COMP-2 VALUE 30.
        01 WS-RES PIC X(6) VALUE SPACES.
        PROCEDURE DIVISION.
            STRING WS-SL "|" WS-ST DELIMITED BY SIZE INTO WS-OUT.
            UNSTRING WS-IN DELIMITED BY "," INTO WS-U1 WS-U2 WS-U3.
            INSPECT WS-CV CONVERTING WS-F1 TO ALL "*".
            MOVE 10 TO K-INT(1). MOVE "A1" TO V-INT(1).
            MOVE 20 TO K-INT(2). MOVE "B2" TO V-INT(2).
            MOVE 30 TO K-INT(3). MOVE "C3" TO V-INT(3).
            SEARCH ALL WS-ROW
                WHEN K-INT(TI) = WS-FLT
                    MOVE V-INT(TI) TO WS-RES(1:2)
            END-SEARCH.
            SEARCH ALL WS-ROW
                WHEN K-INT(TI) = WS-DBL
                    MOVE V-INT(TI) TO WS-RES(3:2)
            END-SEARCH.
            DISPLAY "[" WS-OUT "]|" WS-U1 "|" WS-U2 "|" WS-U3 "|" WS-CV "|" WS-RES.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("cg_fixes.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        "[+042|042-   ]|042|-042|OK|*****|B2C3  \n", compileAndRun(gen).replace("\r\n", "\n"));

    // 2. Non-figurative 1-char dynamic TO in INSPECT CONVERTING rejects length mismatch at runtime.
    String badConv =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-CONV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CV  PIC X(4) VALUE "ABAB".
        01 WS-F   PIC X(2) VALUE "AB".
        01 WS-T   PIC X(1) VALUE "*".
        01 WS-LEN PIC 9(1) VALUE 2.
        PROCEDURE DIVISION.
            INSPECT WS-CV CONVERTING WS-F(1:WS-LEN) TO WS-T.
            STOP RUN.
        """;
    DiagnosticBag badConvBag = new DiagnosticBag();
    GeneratedJava badConvGen =
        JavaCodeGenerator.generate(
            SemanticAnalyzer.analyze(
                Parser.parse(
                    Lexer.tokenize(
                        SourcePreprocessor.preprocess(
                            "bad_conv.cbl", badConv, SourceFormat.FREE, badConvBag),
                        badConvBag),
                    badConvBag),
                badConvBag));
    assertFalse(badConvBag.hasErrors(), () -> "Errors: " + badConvBag.errors());
    Path badConvDir = Files.createDirectories(tempDir.resolve("bad-conv-cls"));
    CompileResult badConvCr = JavaSourceCompiler.compile(badConvGen, badConvDir);
    assertTrue(badConvCr.success(), () -> "Compile failed: " + badConvCr.diagnostics());
    RunResult badConvRr = ProgramRunner.runCapturing(badConvDir, badConvGen.fqcn());
    assertNotEquals(0, badConvRr.exitCode());
    assertTrue(badConvRr.stderr().contains("IllegalArgumentException"), badConvRr.stderr());

    // 3. Overridden package validation rejects shadowing of INVOKE return types not in REPOSITORY.
    Path cpDir = Files.createDirectories(tempDir.resolve("ret-shadow-cp"));
    String retSrc = "package com.ret;\npublic class Token {}\n";
    String facSrc =
        """
        package com.fac;
        import com.ret.Token;
        public class Factory {
          public static Token make() { return new Token(); }
        }
        """;
    CompileResult facCr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.ret", "Token", retSrc),
                new GeneratedJava("com.fac", "Factory", facSrc)),
            cpDir,
            List.of());
    assertTrue(facCr.success(), () -> "Compile failed: " + facCr.diagnostics());
    String invCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TOKEN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FAC IS "com.fac.Factory".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ OBJECT REFERENCE.
        PROCEDURE DIVISION.
            INVOKE FAC "make" RETURNING WS-OBJ.
            STOP RUN.
        """;
    DiagnosticBag invBag = new DiagnosticBag();
    AnalyzedProgram invAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "inv_ret.cbl", invCobol, SourceFormat.FREE, invBag),
                    invBag),
                invBag),
            invBag,
            List.of(cpDir),
            "");
    assertFalse(invBag.hasErrors(), () -> "Errors: " + invBag.errors());
    assertThrows(
        IllegalArgumentException.class, () -> JavaCodeGenerator.generate(invAnalyzed, "com.ret"));
  }

  @Test
  void moveToReturnCodeInitializeAndCorrespondingSnapshotAliasedOdoAndSubscripts()
      throws Exception {
    String retSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RET-GRP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RC-GRP.
           05 WS-RC-VAL PIC S9(9) COMP-5 VALUE 7.
        PROCEDURE DIVISION.
            MOVE WS-RC-GRP TO RETURN-CODE.
            STOP RUN.
        """;
    DiagnosticBag retBag = new DiagnosticBag();
    AnalyzedProgram retAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("ret_grp.cbl", retSrc, SourceFormat.FREE, retBag),
                    retBag),
                retBag),
            retBag);
    assertFalse(retBag.hasErrors(), () -> "Errors: " + retBag.errors());
    GeneratedJava retGen = JavaCodeGenerator.generate(retAnalyzed);
    assertTrue(retGen.sourceCode().contains("_cblCtx.setReturnCode("), retGen.sourceCode());
    Path retOut = Files.createTempDirectory(tempDir, "ret-out-");
    CompileResult retCompiled = JavaSourceCompiler.compile(retGen, retOut);
    assertTrue(retCompiled.success(), () -> "Compile failed: " + retCompiled.diagnostics());
    RunResult retRun = ProgramRunner.runCapturing(retOut, retGen.className());
    assertEquals(7, retRun.exitCode());

    String snapSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SNAP-ALIASES.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-EXT-CNT PIC 9 VALUE 3.
        01 WS-EXT-ALIAS REDEFINES WS-EXT-CNT PIC 9.
        01 WS-EXT-ARR.
           05 WS-EXT-EL PIC X(2) OCCURS 1 TO 4 TIMES
              DEPENDING ON WS-EXT-ALIAS.
        01 WS-INIT-BLK.
           05 WS-INIT-CNT PIC 9 VALUE 3.
           05 WS-INIT-ALIAS REDEFINES WS-INIT-CNT PIC 9.
           05 WS-INIT-ARR.
              10 WS-INIT-EL PIC X(2) OCCURS 1 TO 4 TIMES
                 DEPENDING ON WS-INIT-ALIAS.
        01 WS-SUB-BLK.
           05 WS-SUB PIC 9 VALUE 2.
        01 WS-CELL-TBL.
           05 WS-CELL OCCURS 3 TIMES.
              10 WS-CELL-A PIC X(2).
              10 WS-CELL-B PIC 9 VALUE 9.
        01 WS-CORR-SRC-TBL.
           05 WS-SRC-ROW OCCURS 2 TIMES.
              10 WS-SUB PIC 9.
              10 WS-VAL PIC 9.
        01 WS-CORR-DST-TBL.
           05 WS-DST-ROW OCCURS 2 TIMES.
              10 WS-SUB PIC 9.
              10 WS-VAL PIC 9.
        PROCEDURE DIVISION.
            MOVE 4 TO WS-EXT-CNT.
            MOVE "AABBCCDD" TO WS-EXT-ARR.
            MOVE 3 TO WS-EXT-CNT.
            INITIALIZE WS-EXT-ARR.
            MOVE 4 TO WS-EXT-CNT.
            MOVE 4 TO WS-INIT-CNT.
            MOVE "AABBCCDD" TO WS-INIT-ARR.
            MOVE 3 TO WS-INIT-CNT.
            INITIALIZE WS-INIT-BLK.
            DISPLAY "IC:" WS-INIT-CNT.
            MOVE 4 TO WS-INIT-CNT.
            DISPLAY "E:" WS-EXT-ARR ":I:" WS-INIT-ARR.
            MOVE "AA" TO WS-CELL-A(2).
            MOVE 9 TO WS-CELL-B(2).
            MOVE "XX" TO WS-CELL-A(1).
            MOVE 4 TO WS-CELL-B(1).
            INITIALIZE WS-CELL(WS-SUB OF WS-SUB-BLK) REPLACING NUMERIC DATA BY 1.
            DISPLAY "IS:" WS-CELL-A(1) WS-CELL-B(1) ":" WS-CELL-A(2) WS-CELL-B(2).
            MOVE 2 TO WS-SUB OF WS-SUB-BLK.
            MOVE 1 TO WS-SUB OF WS-SRC-ROW(1) WS-SUB OF WS-SRC-ROW(2).
            MOVE 1 TO WS-VAL OF WS-SRC-ROW(1).
            MOVE 8 TO WS-VAL OF WS-SRC-ROW(2).
            MOVE 9 TO WS-SUB OF WS-DST-ROW(1) WS-SUB OF WS-DST-ROW(2).
            MOVE 0 TO WS-VAL OF WS-DST-ROW(1) WS-VAL OF WS-DST-ROW(2).
            MOVE CORRESPONDING WS-SRC-ROW(WS-SUB OF WS-SUB-BLK)
              TO WS-DST-ROW(WS-SUB OF WS-SUB-BLK).
            ADD CORRESPONDING WS-SRC-ROW(1) TO WS-DST-ROW(2).
            SUBTRACT CORRESPONDING WS-SRC-ROW(1) FROM WS-DST-ROW(2).
            DISPLAY "C:" WS-SUB OF WS-DST-ROW(2) ":" WS-VAL OF WS-DST-ROW(2).
            STOP RUN.
        """;
    DiagnosticBag snapBag = new DiagnosticBag();
    AnalyzedProgram snapAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "snap_aliases.cbl", snapSrc, SourceFormat.FREE, snapBag),
                    snapBag),
                snapBag),
            snapBag);
    assertFalse(snapBag.hasErrors(), () -> "Errors: " + snapBag.errors());
    GeneratedJava snapGen = JavaCodeGenerator.generate(snapAnalyzed);
    String snapOut = compileAndRun(snapGen);
    assertEquals("IC:0\nE:AABBCCDD:I:AABBCCDD\nIS:XX4:AA1\nC:1:8\n", snapOut.replace("\r\n", "\n"));
  }

  @Test
  void exitSectionResumesInsideCrossSectionPerformRange() throws Exception {
    for (String jump : List.of("", areaA("M-J. GO TO M-1."))) {
      String src =
          programWithWs(
              "EXIT-RANGE",
              "",
              fixedLines(
                  areaA("MAIN-SEC SECTION."),
                  areaA("M-1. PERFORM A-2 THRU B-1"),
                  areaB("DISPLAY \"DONE\" STOP RUN."),
                  jump,
                  areaA("A-SEC SECTION."),
                  areaA("A-1. DISPLAY \"A1\"."),
                  areaA("A-2. DISPLAY \"A2\" EXIT SECTION."),
                  areaA("A-3. DISPLAY \"SKIP\"."),
                  areaA("B-SEC SECTION."),
                  areaA("B-1. DISPLAY \"B1\"."),
                  areaA("B-2. DISPLAY \"OUTSIDE\".")));
      GeneratedJava generated = transpile(src);
      assertEquals(!jump.isEmpty(), generated.sourceCode().contains("_cblExec("));
      assertEquals("A2\nB1\nDONE\n", compileAndRun(generated).replace("\r\n", "\n"));
      assertEquals(
          "A2\nB1\nDONE\n",
          compileAndRun(transpile(src.replace(areaA("A-SEC SECTION."), ""))).replace("\r\n", "\n"));
    }
  }

  @Test
  void correspondingEvaluatesEachReceiverAfterPreviousTransfers() throws Exception {
    String src =
        programWithWs(
            "MOVE-ORDER",
            fixedLines(
                areaA("01 SRC. 05 J PIC 9 VALUE 2. 05 V PIC X VALUE \"Z\"."),
                areaA("01 HDR. 05 J PIC 9 VALUE 1."),
                areaA("01 TB. 05 TR OCCURS 3. 10 V PIC X VALUE \".\".")),
            fixedLines(
                areaB("MOVE CORRESPONDING SRC TO HDR TR(J OF HDR)"),
                areaB("DISPLAY \"[\" TB \"]\" STOP RUN.")));
    assertEquals("[.Z.]", compileAndRun(transpile(src)).strip());
  }

  @Test
  void moveCorrespondingHandlesMixedGroupAndElementaryPairs() throws Exception {
    String src =
        programWithWs(
            "CORR-MIXED",
            fixedLines(
                areaA("01 GRP-SIDE."),
                areaA("   05 UNIT-A. 10 TXT PIC XX VALUE \"AB\"."),
                areaA("   05 ED-A. 10 D1 PIC XX VALUE \"00\". 10 D2 PIC X VALUE \"7\"."),
                areaA("   05 NUM-A. 10 P1 PIC XX VALUE \"11\". 10 P2 PIC XX VALUE \"22\"."),
                areaA("   05 NEST. 10 SUB PIC X VALUE \"N\"."),
                areaA("   05 AMT PIC 99 VALUE 10."),
                areaA("01 ELEM-SIDE."),
                areaA("   05 UNIT-A PIC XX VALUE \"XY\"."),
                areaA("   05 ED-A PIC ZZ9 VALUE 9."),
                areaA("   05 NUM-A PIC 9(4) VALUE 42."),
                areaA("   05 NEST. 10 SUB PIC X VALUE \"M\"."),
                areaA("   05 AMT PIC 99 VALUE 5."),
                areaA("01 TBL-G."),
                areaA("   05 ROW-G OCCURS 2."),
                areaA("      10 U-MIX. 15 C1 PIC XX."),
                areaA("      10 N-MIX. 15 N1 PIC XX. 15 N2 PIC XX."),
                areaA("01 TBL-E."),
                areaA("   05 ROW-E OCCURS 2."),
                areaA("      10 U-MIX PIC XX."),
                areaA("      10 N-MIX PIC 9(4).")),
            fixedLines(
                areaB("ADD CORRESPONDING GRP-SIDE TO ELEM-SIDE."),
                areaB("DISPLAY \"ADD:\" NUM-A OF ELEM-SIDE \"|\" AMT OF ELEM-SIDE."),
                areaB("SUBTRACT CORRESPONDING ELEM-SIDE FROM GRP-SIDE."),
                areaB("MOVE CORRESPONDING GRP-SIDE TO ELEM-SIDE."),
                areaB("DISPLAY \"GE:\" UNIT-A OF ELEM-SIDE \"|\""),
                areaB("    ED-A OF ELEM-SIDE \"|\" SUB OF NEST OF ELEM-SIDE."),
                areaB("MOVE \"PQ\" TO UNIT-A OF ELEM-SIDE."),
                areaB("MOVE 0089 TO NUM-A OF ELEM-SIDE."),
                areaB("MOVE CORRESPONDING ELEM-SIDE TO GRP-SIDE."),
                areaB("DISPLAY \"EG:\" TXT OF GRP-SIDE \"|\""),
                areaB("    P1 OF GRP-SIDE P2 OF GRP-SIDE."),
                areaB("MOVE \"11\" TO C1 OF ROW-G(1)."),
                areaB("MOVE \"22\" TO C1 OF ROW-G(2)."),
                areaB("MOVE \"AA\" TO U-MIX OF ROW-E(1)."),
                areaB("MOVE \"BB\" TO U-MIX OF ROW-E(2)."),
                areaB("MOVE 1001 TO N-MIX OF ROW-E(1)."),
                areaB("MOVE 2002 TO N-MIX OF ROW-E(2)."),
                areaB("MOVE CORRESPONDING ROW-G(2) TO ROW-E(1)."),
                areaB("MOVE CORRESPONDING ROW-E(2) TO ROW-G(1)."),
                areaB("DISPLAY \"SUB:\" U-MIX OF ROW-E(1) \"|\" U-MIX OF ROW-E(2)"),
                areaB("    \"|\" C1 OF ROW-G(1) \"|\""),
                areaB("    N1 OF ROW-G(1) N2 OF ROW-G(1)."),
                areaB("STOP RUN.")));
    assertEquals(
        "ADD:0042|15\nGE:AB|007|N\nEG:PQ|0089\nSUB:22|BB|BB|2002\n",
        compileAndRun(transpile(src)).replace("\r\n", "\n"));
  }

  @Test
  void stringUsesFullReceiverLengthForGroupContainingItsOdoObject() throws Exception {
    String src =
        programWithWs(
            "STRING-SELF-ODO",
            fixedLines(
                areaA("01 GR."),
                areaA("   05 CNT PIC 9 VALUE 1."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("STRING \"4ABCD\" DELIMITED BY SIZE INTO GR"),
                areaB("    ON OVERFLOW DISPLAY \"overflow\""),
                areaB("END-STRING"),
                areaB("DISPLAY \"[\" GR \"]\""),
                areaB("STOP RUN.")));
    assertEquals("[4ABCD]\n", compileAndRun(transpile(src)));
  }

  @Test
  void stringUsesReceiverLengthForRefmodButEffectiveLengthForSender() throws Exception {
    // IBM Enterprise COBOL 6.4: receiving reference modification on an ODO group evaluates bounds
    // against current actual length (not max length). With CNT=2 (actual length 3: "2AB"),
    // GR(2:) covers positions 2..3 (length 2) and leaves hidden bytes 4..5 ("CD") untouched.
    String okSrc =
        programWithWs(
            "STRING-ODO-REFMOD-OK",
            fixedLines(
                areaA("01 GR."),
                areaA("   05 CNT PIC 9 VALUE 1."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("MOVE \"2ABCD\" TO GR"),
                areaB("STRING \"XY\" DELIMITED BY SIZE INTO GR(2:)"),
                areaB("    ON OVERFLOW DISPLAY \"overflow\""),
                areaB("END-STRING"),
                areaB("MOVE 4 TO CNT"),
                areaB("DISPLAY \"[\" GR \"]\""),
                areaB("STOP RUN.")));
    assertEquals("[4XYCD]\n", compileAndRun(transpile(okSrc)));

    // With CNT=1 (actual length 2), GR(3:3) exceeds current actual length and must throw OOB.
    String oobSrc =
        programWithWs(
            "STRING-ODO-REFMOD-OOB",
            fixedLines(
                areaA("01 GR."),
                areaA("   05 CNT PIC 9 VALUE 1."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("MOVE \"1ABCD\" TO GR"),
                areaB("STRING GR DELIMITED BY SIZE INTO GR(3:3)"),
                areaB("    ON OVERFLOW DISPLAY \"overflow\""),
                areaB("END-STRING"),
                areaB("STOP RUN.")));
    GeneratedJava oobGen = transpile(oobSrc);
    InvocationTargetException ex =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(oobGen));
    assertInstanceOf(IndexOutOfBoundsException.class, ex.getCause());
  }

  @Test
  void stringUsesEffectiveReceiverLengthForExternalOdoObject() throws Exception {
    String src =
        programWithWs(
            "STRING-EXTERNAL-ODO",
            fixedLines(
                areaA("01 CNT PIC 9 VALUE 4."),
                areaA("01 GR."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("MOVE \"ABCD\" TO GR"),
                areaB("MOVE 2 TO CNT"),
                areaB("STRING \"WXYZ\" DELIMITED BY SIZE INTO GR"),
                areaB("    ON OVERFLOW DISPLAY \"overflow\""),
                areaB("END-STRING"),
                areaB("MOVE 4 TO CNT"),
                areaB("DISPLAY \"[\" GR \"]\""),
                areaB("STOP RUN.")));
    assertEquals("overflow\n[WXCD]\n", compileAndRun(transpile(src)));
  }

  @Test
  void inspectUsesEffectiveWidthForOwnCounterAcrossTallyReplaceAndConvert() throws Exception {
    // IBM Enterprise COBOL 6.4: INSPECT is not in the ODO maximum-length rule list, so it always
    // uses the actual/effective length of identifier-1 (for TALLYING, REPLACING, and CONVERTING).
    String src =
        programWithWs(
            "INSPECT-SELF-ODO",
            fixedLines(
                areaA("01 GR."),
                areaA("   05 CNT PIC 9 VALUE 1."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT."),
                areaA("01 SIB-REC."),
                areaA("   05 SUB-GR."),
                areaA("      10 S-CNT PIC 9 VALUE 1."),
                areaA("      10 S-IT PIC X OCCURS 1 TO 3 DEPENDING ON S-CNT."),
                areaA("   05 S-TAIL PIC X(4) VALUE \"DDDD\"."),
                areaA("01 TALLY-COUNT PIC 9 VALUE 0.")),
            fixedLines(
                areaB("MOVE \"1ABCD\" TO GR"),
                areaB("INSPECT GR TALLYING TALLY-COUNT FOR CHARACTERS"),
                areaB("INSPECT GR REPLACING ALL \"D\" BY \"K\""),
                areaB("INSPECT GR(2:1) CONVERTING \"A\" TO \"X\""),
                areaB("MOVE 4 TO CNT"),
                areaB("DISPLAY TALLY-COUNT \":[\" GR \"]\""),
                areaB("INSPECT GR REPLACING ALL \"D\" BY \"K\""),
                areaB("INSPECT GR(3:) CONVERTING \"BC\" TO \"YZ\""),
                areaB("DISPLAY \"[\" GR \"]\""),
                areaB("MOVE \"A\" TO S-IT(1)"),
                areaB("INSPECT SUB-GR REPLACING ALL \"D\" BY \"!\""),
                areaB("DISPLAY \"T:[\" S-TAIL \"]\""),
                areaB("STOP RUN.")));
    assertEquals("2:[4XBCD]\n[4XYZK]\nT:[DDDD]\n", compileAndRun(transpile(src)));
  }

  @Test
  void inspectWritesOnlyTheOriginalExtentWhenTallyingChangesExternalOdoCounter() throws Exception {
    String src =
        programWithWs(
            "INSPECT-EXTERNAL-ODO",
            fixedLines(
                areaA("01 CNT PIC 9 VALUE 4."),
                areaA("01 GR."),
                areaA("   05 ITEMS PIC X OCCURS 1 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("MOVE \"ABCD\" TO GR"),
                areaB("MOVE 1 TO CNT"),
                areaB("INSPECT GR TALLYING CNT FOR CHARACTERS"),
                areaB("    REPLACING ALL \"A\" BY \"Z\""),
                areaB("DISPLAY CNT \":[\" GR \"]\""),
                areaB("INSPECT GR(2:) TALLYING CNT FOR CHARACTERS"),
                areaB("    REPLACING ALL \"B\" BY \"Y\""),
                areaB("DISPLAY CNT \":[\" GR \"]\""),
                areaB("STOP RUN.")));
    assertEquals("2:[ZB]\n3:[ZYC]\n", compileAndRun(transpile(src)));
  }

  @Test
  void odoGroupConditionNamesCompareFigurativesAtEffectiveLength() throws Exception {
    String src =
        programWithWs(
            "CONDITION-ODO",
            fixedLines(
                areaA("01 CNT PIC 9 VALUE 1."),
                areaA("01 GR."),
                areaA("   88 HI-GR VALUE HIGH-VALUES."),
                areaA("   88 PATTERN-GR VALUE ALL \"AB\"."),
                areaA("   88 PATTERN-RNG VALUE ALL \"AA\" THRU ALL \"AZ\"."),
                areaA("   05 ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT.")),
            fixedLines(
                areaB("MOVE HIGH-VALUES TO GR"),
                areaB("IF GR = HIGH-VALUES DISPLAY \"direct\" END-IF"),
                areaB("IF HI-GR DISPLAY \"88\" ELSE DISPLAY \"not-88\" END-IF"),
                areaB("MOVE 3 TO CNT"),
                areaB("MOVE ALL \"AB\" TO GR"),
                areaB("IF GR = ALL \"AB\" DISPLAY \"direct pattern\" END-IF"),
                areaB("IF PATTERN-GR DISPLAY \"88 pattern\" END-IF"),
                areaB("MOVE 1 TO CNT"),
                areaB("IF GR = ALL \"AB\" AND ALL \"AB\" = GR"),
                areaB("   AND PATTERN-GR AND PATTERN-RNG"),
                areaB("    DISPLAY \"short pattern\" END-IF"),
                areaB("MOVE \"Z\" TO GR"),
                areaB("SET PATTERN-GR TO TRUE"),
                areaB("IF PATTERN-GR AND GR = ALL \"AB\""),
                areaB("    DISPLAY \"set short\" END-IF"),
                areaB("MOVE 0 TO CNT"),
                areaB("IF GR NOT = ALL \"AB\" AND ALL \"AB\" NOT = GR"),
                areaB("   AND NOT PATTERN-GR"),
                areaB("    DISPLAY \"empty pattern\" END-IF"),
                areaB("STOP RUN.")));
    assertEquals(
        "direct\n88\ndirect pattern\n88 pattern\nshort pattern\nset short\nempty pattern\n",
        compileAndRun(transpile(src)));
  }

  @Test
  void nonDelimitedUnstringConsumesOnlyIntegerDigitPositions() throws Exception {
    String src =
        programWithWs(
            "UNSTRING-INTEGER-WIDTH",
            fixedLines(
                areaA("01 SRC PIC X(6) VALUE '123456'."),
                areaA("01 SEP-NUM PIC S99 SIGN IS LEADING SEPARATE."),
                areaA("01 DEC-NUM PIC 99V99."),
                areaA("01 FRAC-ONLY PIC V99 VALUE 0.12."),
                areaA("01 REST-ARG PIC XX VALUE 'ZZ'.")),
            fixedLines(
                areaB("UNSTRING SRC INTO SEP-NUM DEC-NUM FRAC-ONLY REST-ARG"),
                areaB("    ON OVERFLOW DISPLAY 'overflow'"),
                areaB("END-UNSTRING"),
                areaB("DISPLAY SEP-NUM '|' DEC-NUM '|' FRAC-ONLY '[' REST-ARG ']'"),
                areaB("STOP RUN.")));
    assertEquals("12|34.00|.00[56]\n", compileAndRun(transpile(src)));
  }

  @Test
  void nonDelimitedUnstringDoesNotConsumeCharactersForZeroWidthOdoReceiver() throws Exception {
    String src =
        programWithWs(
            "UNSTRING-ZERO-ODO",
            fixedLines(
                areaA("01 CNT PIC 9 VALUE 0."),
                areaA("01 GR."),
                areaA("   05 ITEMS PIC X OCCURS 0 TO 4 DEPENDING ON CNT."),
                areaA("01 SRC PIC XX VALUE \"AB\"."),
                areaA("01 REST-ARG PIC XX VALUE \"ZZ\"."),
                areaA("01 POSN PIC 9 VALUE 1."),
                areaA("01 FIRST-COUNT PIC 9 VALUE 9."),
                areaA("01 REST-COUNT PIC 9 VALUE 9.")),
            fixedLines(
                areaB("UNSTRING SRC INTO GR COUNT IN FIRST-COUNT"),
                areaB("    REST-ARG COUNT IN REST-COUNT WITH POINTER POSN"),
                areaB("    ON OVERFLOW DISPLAY \"overflow\""),
                areaB("END-UNSTRING"),
                areaB("DISPLAY \"[\" REST-ARG \"]:\" FIRST-COUNT REST-COUNT POSN"),
                areaB("STOP RUN.")));
    assertEquals("[AB]:023\n", compileAndRun(transpile(src)));
  }

  @Test
  void exitSectionStructuredAndDispatcherSimpleOdoLengthsAndEvaluateWhenAnySideEffects()
      throws Exception {
    // 1. STRUCTURED vs DISPATCHER EXIT SECTION across inner PERFORM paragraph/section.
    String structExitSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXIT-STRUCT.
        PROCEDURE DIVISION.
        MAIN-SEC SECTION.
            PERFORM WORK-SEC
            PERFORM IN-LAST
            DISPLAY "AFTER-WORK"
            STOP RUN.
        WORK-SEC SECTION.
        W-1.
            DISPLAY "W1"
            PERFORM INNER-SEC
            DISPLAY "BACK-W1"
            PERFORM SUB-PARA
            DISPLAY "SHOULD-NOT-RUN-W1".
        W-2.
            DISPLAY "SHOULD-NOT-RUN-W2".
        SUB-PARA.
            DISPLAY "SUB"
            EXIT SECTION.
        INNER-SEC SECTION.
        IN-1.
            DISPLAY "IN"
            EXIT SECTION
            DISPLAY "SHOULD-NOT-RUN-IN".
        IN-LAST.
            DISPLAY "IN-LAST"
            EXIT SECTION
            DISPLAY "SHOULD-NOT-RUN-IN-LAST".
        SEC-AFTER SECTION.
        SA-1.
            DISPLAY "SHOULD-NOT-ENTER-SEC-AFTER".
        """;
    DiagnosticBag structBag = new DiagnosticBag();
    AnalyzedProgram structAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "exit_struct.cbl", structExitSrc, SourceFormat.FREE, structBag),
                    structBag),
                structBag),
            structBag);
    assertFalse(structBag.hasErrors(), () -> "Errors: " + structBag.errors());
    GeneratedJava structGen = JavaCodeGenerator.generate(structAnalyzed);
    assertFalse(structGen.sourceCode().contains("_cblExec("), structGen.sourceCode());
    assertTrue(
        structGen.sourceCode().contains("CblExitSection.forSection("), structGen.sourceCode());
    assertEquals(
        "W1\nIN\nBACK-W1\nSUB\nIN-LAST\nAFTER-WORK\n",
        compileAndRun(structGen).replace("\r\n", "\n"));

    String dispExitSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXIT-DISP.
        PROCEDURE DIVISION.
        MAIN-SEC SECTION.
            PERFORM WORK-SEC
            PERFORM IN-LAST
            DISPLAY "AFTER-WORK"
            STOP RUN.
        WORK-SEC SECTION.
        W-1.
            DISPLAY "W1"
            PERFORM INNER-SEC
            DISPLAY "BACK-W1"
            PERFORM SUB-PARA
            DISPLAY "SHOULD-NOT-RUN-W1".
        W-JUMP.
            GO TO W-2.
        W-2.
            DISPLAY "SHOULD-NOT-RUN-W2".
        SUB-PARA.
            DISPLAY "SUB"
            EXIT SECTION.
        INNER-SEC SECTION.
        IN-1.
            DISPLAY "IN"
            EXIT SECTION
            DISPLAY "SHOULD-NOT-RUN-IN".
        IN-LAST.
            DISPLAY "IN-LAST"
            EXIT SECTION
            DISPLAY "SHOULD-NOT-RUN-IN-LAST".
        SEC-AFTER SECTION.
        SA-1.
            DISPLAY "SHOULD-NOT-ENTER-SEC-AFTER".
        """;
    DiagnosticBag dispBag = new DiagnosticBag();
    AnalyzedProgram dispAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "exit_disp.cbl", dispExitSrc, SourceFormat.FREE, dispBag),
                    dispBag),
                dispBag),
            dispBag);
    assertFalse(dispBag.hasErrors(), () -> "Errors: " + dispBag.errors());
    GeneratedJava dispGen = JavaCodeGenerator.generate(dispAnalyzed);
    assertTrue(dispGen.sourceCode().contains("_cblExec("), dispGen.sourceCode());
    assertTrue(dispGen.sourceCode().contains("res <= -10"), dispGen.sourceCode());
    assertEquals(
        "W1\nIN\nBACK-W1\nSUB\nIN-LAST\nAFTER-WORK\n",
        compileAndRun(dispGen).replace("\r\n", "\n"));

    // 2. Simple ODO dynamic byte lengths (FUNCTION LENGTH, sending read, external-ODO vs self-ODO,
    // WRITE).
    Path odoOutFile = tempDir.resolve("odo-out.dat");
    String odoSrc =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. ODO-LEN.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-ODO ASSIGN TO "%s"
                    ORGANIZATION IS LINE SEQUENTIAL.
            DATA DIVISION.
            FILE SECTION.
            FD F-ODO.
            01 F-REC.
               05 F-HDR PIC X(2).
               05 F-ITEM PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-EXT-N.
            WORKING-STORAGE SECTION.
            01 WS-EXT-N PIC 9 VALUE 2.
            01 WS-EXT-GRP.
               05 WS-EG-HDR PIC X(2) VALUE "HH".
               05 WS-EG-IT PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-EXT-N.
            01 WS-SELF-GRP.
               05 WS-SG-N PIC 9 VALUE 1.
               05 WS-SG-IT PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-SG-N.
            01 WS-DEST PIC X(14) VALUE ALL ".".
            01 WS-L1 PIC 9(3).
            01 WS-L2 PIC 9(3).
            PROCEDURE DIVISION.
                MOVE 4 TO WS-EXT-N.
                MOVE "HHAAABBBCCCDDD" TO WS-EXT-GRP.
                MOVE "1111222333444" TO WS-SELF-GRP.
                MOVE 2 TO WS-EXT-N.
                MOVE 2 TO WS-SG-N.
                MOVE FUNCTION LENGTH(WS-EXT-GRP) TO WS-L1.
                MOVE WS-EXT-GRP TO WS-DEST.
                MOVE "ZZ" TO WS-EXT-GRP.
                MOVE 4 TO WS-EXT-N.
                MOVE FUNCTION LENGTH(WS-EXT-GRP) TO WS-L2.
                DISPLAY "L:" WS-L1 ":" WS-L2 ":" WS-DEST ":" WS-EXT-GRP.
                MOVE "1222333444555" TO WS-SELF-GRP.
                MOVE 1 TO WS-SG-N.
                MOVE "2AAAABBBBCCCC" TO WS-SELF-GRP.
                DISPLAY "S:" WS-SG-N ":" WS-SELF-GRP.
                OPEN OUTPUT F-ODO.
                MOVE 2 TO WS-EXT-N.
                MOVE "PQ" TO F-HDR.
                MOVE "XYZ" TO F-ITEM(1).
                MOVE "123" TO F-ITEM(2).
                WRITE F-REC.
                CLOSE F-ODO.
                STOP RUN.
            """,
            odoOutFile.toAbsolutePath().toString().replace("\\", "/"));
    DiagnosticBag odoBag = new DiagnosticBag();
    AnalyzedProgram odoAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("odo_len.cbl", odoSrc, SourceFormat.FREE, odoBag),
                    odoBag),
                odoBag),
            odoBag);
    assertFalse(odoBag.hasErrors(), () -> "Errors: " + odoBag.errors());
    String odoOut = compileAndRun(JavaCodeGenerator.generate(odoAnalyzed)).replace("\r\n", "\n");
    // WS-EXT-N=2 -> ext-grp length = 2 + 2*3 = 8 bytes.
    // Moving "ZZ" to WS-EXT-GRP (receiving, external ODO=2) pads 8 bytes and leaves bytes 8..13
    // untouched!
    assertTrue(odoOut.startsWith("L:008:014:HHAAABBB      :ZZ      CCCDDD\n"), odoOut);
    // Moving "2AAAABBBBCCCC" to self-ODO group updates WS-SG-N to 2!
    assertTrue(odoOut.contains("S:2:2AAAABB\n"), odoOut);
    assertEquals("PQXYZ123\n", Files.readString(odoOutFile).replace("\r\n", "\n"));

    // 3. EVALUATE ... WHEN ANY / WHEN OTHER still evaluate potentially failing subjects once.
    String evalAnySrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EVAL-ANY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-IDX PIC 99 VALUE 99.
        01 WS-TBL.
           05 WS-E PIC X OCCURS 3 TIMES VALUE "A".
        PROCEDURE DIVISION.
            EVALUATE WS-E(WS-IDX)
                WHEN ANY
                    DISPLAY "UNREACHABLE"
            END-EVALUATE.
            STOP RUN.
        """;
    DiagnosticBag evalBag = new DiagnosticBag();
    AnalyzedProgram evalAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "eval_any.cbl", evalAnySrc, SourceFormat.FREE, evalBag),
                    evalBag),
                evalBag),
            evalBag);
    assertFalse(evalBag.hasErrors(), () -> "Errors: " + evalBag.errors());
    GeneratedJava evalGen = JavaCodeGenerator.generate(evalAnalyzed);
    InvocationTargetException ex =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(evalGen));
    assertInstanceOf(IndexOutOfBoundsException.class, ex.getCause());

    for (String evalStmt :
        List.of(
            "EVALUATE WIDE-NUM WHEN ANY DISPLAY \"RAN\" END-EVALUATE.",
            "EVALUATE WIDE-NUM = 0 WHEN ANY DISPLAY \"RAN\" END-EVALUATE.",
            "EVALUATE IS-OK WHEN ANY DISPLAY \"RAN\" END-EVALUATE.",
            "EVALUATE WIDE-NUM WHEN OTHER DISPLAY \"RAN\" END-EVALUATE.")) {
      String wideEvalSrc =
          """
          IDENTIFICATION DIVISION.
          PROGRAM-ID. EVAL-WIDE.
          DATA DIVISION.
          WORKING-STORAGE SECTION.
          01 RAW-VAL PIC X(8).
          01 WIDE-NUM REDEFINES RAW-VAL PIC 9(18) COMP-5.
             88 IS-OK VALUE 1.
          PROCEDURE DIVISION.
              MOVE HIGH-VALUES TO RAW-VAL.
              %s
              STOP RUN.
          """
              .formatted(evalStmt);
      DiagnosticBag wideBag = new DiagnosticBag();
      AnalyzedProgram wideAnalyzed =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess(
                          "eval_wide.cbl", wideEvalSrc, SourceFormat.FREE, wideBag),
                      wideBag),
                  wideBag),
              wideBag);
      assertFalse(wideBag.hasErrors(), () -> "Errors: " + wideBag.errors());
      GeneratedJava wideGen = JavaCodeGenerator.generate(wideAnalyzed);
      InvocationTargetException wideEx =
          assertThrows(
              InvocationTargetException.class, () -> compileAndRun(wideGen), () -> evalStmt);
      assertInstanceOf(ArithmeticException.class, wideEx.getCause(), () -> evalStmt);
    }
  }

  @Test
  void level77RedefinesSharesBytesInBothDirections() throws Exception {
    String src =
        programWithWs(
            "OVERLAY",
            fixedLines(
                areaA("77 WS-NUM PIC 9(4) VALUE 1234."),
                areaA("77 WS-TXT REDEFINES WS-NUM PIC X(4).")),
            fixedLines(
                areaB("DISPLAY WS-TXT"),
                areaB("MOVE \"5678\" TO WS-TXT"),
                areaB("DISPLAY WS-NUM STOP RUN.")));
    assertEquals("1234\n5678\n", compileAndRun(transpile(src)).replace("\r\n", "\n"));
  }

  @Test
  void relativeOverflowStatusesReadIntoPScaleAndInspectUnstringSearchSnapshots() throws Exception {
    Path relPath = tempDir.resolve("rel-overflow.dat");
    String seedRelSrc =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. REL-SEED.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-REL ASSIGN TO "%s"
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS SEQUENTIAL
                    RELATIVE KEY IS WS-KEY2
                    FILE STATUS IS WS-ST.
            DATA DIVISION.
            FILE SECTION.
            FD F-REL.
            01 F-REC PIC X(4).
            WORKING-STORAGE SECTION.
            01 WS-KEY2 PIC 99 VALUE 0.
            01 WS-ST PIC XX.
            01 WS-I PIC 99.
            PROCEDURE DIVISION.
                OPEN OUTPUT F-REL.
                PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 10
                    MOVE "R000" TO F-REC
                    WRITE F-REC
                END-PERFORM.
                CLOSE F-REL.
                STOP RUN.
            """,
            relPath.toAbsolutePath().toString().replace("\\", "/"));
    DiagnosticBag seedBag = new DiagnosticBag();
    AnalyzedProgram seedAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "rel_seed.cbl", seedRelSrc, SourceFormat.FREE, seedBag),
                    seedBag),
                seedBag),
            seedBag);
    assertFalse(seedBag.hasErrors(), () -> "Errors: " + seedBag.errors());
    compileAndRun(JavaCodeGenerator.generate(seedAnalyzed));

    Path relWritePath = tempDir.resolve("rel-write-over.dat");
    String relFlowSrc =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. REL-FLOW.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-W ASSIGN TO "%s"
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS SEQUENTIAL
                    RELATIVE KEY IS WS-WKEY
                    FILE STATUS IS WS-WST.
                SELECT F-R ASSIGN TO "%s"
                    ORGANIZATION IS RELATIVE
                    ACCESS MODE IS SEQUENTIAL
                    RELATIVE KEY IS WS-RKEY
                    FILE STATUS IS WS-RST.
            DATA DIVISION.
            FILE SECTION.
            FD F-W.
            01 F-WREC PIC X(4).
            FD F-R.
            01 F-RREC PIC X(4).
            WORKING-STORAGE SECTION.
            01 WS-WKEY PIC 9 VALUE 0.
            01 WS-WST PIC XX.
            01 WS-WST-CAP PIC XX VALUE "??".
            01 WS-RKEY PIC 9 VALUE 0.
            01 WS-RST PIC XX.
            01 WS-RST-CAP PIC XX VALUE "??".
            01 WS-I PIC 99.
            01 WS-W-IK PIC X VALUE "N".
            01 WS-R-AE PIC X VALUE "N".
            PROCEDURE DIVISION.
                OPEN OUTPUT F-W.
                PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 10
                    MOVE "ABCD" TO F-WREC
                    WRITE F-WREC
                        INVALID KEY
                            MOVE "Y" TO WS-W-IK
                            MOVE WS-WST TO WS-WST-CAP
                    END-WRITE
                END-PERFORM.
                CLOSE F-W.
                WRITE F-WREC INVALID KEY DISPLAY "INVALID" END-WRITE.
                DISPLAY "CLOSED:" WS-WST.
                OPEN INPUT F-W.
                PERFORM 9 TIMES READ F-W END-PERFORM.
                WRITE F-WREC INVALID KEY DISPLAY "INVALID" END-WRITE.
                DISPLAY "INPUT:" WS-WST.
                READ F-W.
                DISPLAY "EOF:" WS-WST.
                CLOSE F-W.
                OPEN I-O F-W.
                PERFORM 9 TIMES READ F-W END-PERFORM.
                WRITE F-WREC INVALID KEY DISPLAY "INVALID" END-WRITE.
                DISPLAY "IO:" WS-WST.
                CLOSE F-W.
                OPEN INPUT F-R.
                PERFORM VARYING WS-I FROM 1 BY 1 UNTIL WS-I > 10
                    READ F-R
                        AT END
                            MOVE "Y" TO WS-R-AE
                            MOVE WS-RST TO WS-RST-CAP
                    END-READ
                END-PERFORM.
                CLOSE F-R.
                DISPLAY "W:" WS-WST-CAP ":" WS-W-IK ":R:" WS-RST-CAP ":" WS-R-AE.
                STOP RUN.
            """,
            relWritePath.toAbsolutePath().toString().replace("\\", "/"),
            relPath.toAbsolutePath().toString().replace("\\", "/"));
    DiagnosticBag relBag = new DiagnosticBag();
    AnalyzedProgram relAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "rel_flow.cbl", relFlowSrc, SourceFormat.FREE, relBag),
                    relBag),
                relBag),
            relBag);
    assertFalse(relBag.hasErrors(), () -> "Errors: " + relBag.errors());
    assertEquals(
        "CLOSED:48\nINPUT:48\nEOF:10\nIO:48\nW:24:Y:R:14:Y\n",
        compileAndRun(JavaCodeGenerator.generate(relAnalyzed)).replace("\r\n", "\n"));

    // READ ... INTO trailing-P RoundingMode.UNNECESSARY + UNSTRING SEPARATE + INSPECT snapshot +
    // SEARCH idxCheck
    Path pReadPath = tempDir.resolve("p-read.dat");
    String pAndStrSrc =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. READ-STR.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-P ASSIGN TO "%s"
                    ORGANIZATION IS SEQUENTIAL.
            DATA DIVISION.
            FILE SECTION.
            FD F-P.
            01 F-P-NUM PIC 9(19)PP.
            WORKING-STORAGE SECTION.
            01 WS-POUT PIC 9(21) VALUE 0.
            01 WS-UN-SRC PIC X(10) VALUE "-1234,ABCD".
            01 WS-SEP-NUM PIC S9(4) SIGN IS LEADING SEPARATE VALUE 0.
            01 WS-INSP-STR PIC X(6) VALUE "ABAAAB".
            01 WS-INSP-CNT PIC 9 VALUE 2.
            01 WS-UN-ODO-N PIC 9 VALUE 1.
            01 WS-UN-ODO-GRP.
               05 WS-UO-HDR PIC X(2) VALUE SPACES.
               05 WS-UO-EL PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-UN-ODO-N.
            01 WS-UN-CNT1 PIC 9(2) VALUE 0.
            01 WS-UN-REST PIC X(6) VALUE SPACES.
            01 WS-UN-RM-GRP.
               05 WS-UR-HDR PIC X(2) VALUE "XY".
               05 WS-UR-EL PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-UN-ODO-N.
            01 WS-UN-DIGITS PIC X(10) VALUE "1234567890".
            01 WS-UN-ALPHA PIC X(8) VALUE "ABCDEFGH".
            PROCEDURE DIVISION.
                OPEN OUTPUT F-P.
                MOVE 1200 TO F-P-NUM.
                WRITE F-P-NUM.
                CLOSE F-P.
                OPEN INPUT F-P.
                READ F-P INTO WS-POUT.
                CLOSE F-P.
                UNSTRING WS-UN-SRC DELIMITED BY "," INTO WS-SEP-NUM.
                UNSTRING WS-UN-DIGITS INTO WS-UN-ODO-GRP COUNT IN WS-UN-CNT1 WS-UN-REST.
                UNSTRING WS-UN-ALPHA INTO WS-UN-RM-GRP(3:).
                INSPECT WS-INSP-STR(WS-INSP-CNT:4)
                    TALLYING WS-INSP-CNT FOR ALL "A"
                    REPLACING ALL "A" BY "Z".
                DISPLAY "P:" WS-POUT ":U:" WS-SEP-NUM ":UO:" WS-UN-CNT1 ":" WS-UN-ODO-GRP ":"
                    WS-UN-REST ":URM:" WS-UN-RM-GRP ":I:" WS-INSP-CNT ":" WS-INSP-STR.
                STOP RUN.
            """,
            pReadPath.toAbsolutePath().toString().replace("\\", "/"));
    DiagnosticBag pBag = new DiagnosticBag();
    AnalyzedProgram pAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "read_str.cbl", pAndStrSrc, SourceFormat.FREE, pBag),
                    pBag),
                pBag),
            pBag);
    assertFalse(pBag.hasErrors(), () -> "Errors: " + pBag.errors());
    GeneratedJava pGen = JavaCodeGenerator.generate(pAnalyzed);
    assertTrue(
        pGen.sourceCode().contains("RoundingMode.UNNECESSARY"),
        "Expected trailing-P setScale(0, RoundingMode.UNNECESSARY):\n" + pGen.sourceCode());
    assertTrue(
        pGen.sourceCode().contains("CblData.parseSeparateSignDec("),
        "Expected parseSeparateSignDec for UNSTRING:\n" + pGen.sourceCode());
    assertEquals(
        "P:000000000000000001200:U:-1234:UO:05:12345:67890 :URM:XYABC:I:5:ABZZZB\n",
        compileAndRun(pGen).replace("\r\n", "\n"));

    String searchOuterSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-OUTER.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TBL.
           05 WS-ROW OCCURS 2 TIMES.
              10 WS-EL PIC 9 OCCURS 2 TIMES INDEXED BY IX.
        01 WS-BAD-ROW PIC 99 VALUE 5.
        PROCEDURE DIVISION.
            SET IX TO 1.
            SEARCH WS-EL(WS-BAD-ROW)
                WHEN WS-EL(WS-BAD-ROW, IX) = 1 CONTINUE
            END-SEARCH.
            STOP RUN.
        """;
    DiagnosticBag searchBag = new DiagnosticBag();
    AnalyzedProgram searchAnalyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "search_outer.cbl", searchOuterSrc, SourceFormat.FREE, searchBag),
                    searchBag),
                searchBag),
            searchBag);
    assertFalse(searchBag.hasErrors(), () -> "Errors: " + searchBag.errors());
    GeneratedJava searchGen = JavaCodeGenerator.generate(searchAnalyzed);
    assertTrue(
        searchGen.sourceCode().contains("CblData.idxCheck("),
        "Expected idxCheck on linear SEARCH outer dimension:\n" + searchGen.sourceCode());
    InvocationTargetException searchEx =
        assertThrows(InvocationTargetException.class, () -> compileAndRun(searchGen));
    assertInstanceOf(IndexOutOfBoundsException.class, searchEx.getCause());
  }

  @Test
  void initializeSelectiveReplacingOdoSenderAndFillerGroups() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-SEMANTICS.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP.
           05 TXT PIC X(3) VALUE "ABC".
           05 CNT PIC 99 VALUE 42.
           05 AMT PIC ZZ9 VALUE 7.
        01 SOLO PIC X(3) VALUE "ABC".
        01 CT PIC 9 VALUE 2.
        01 ODO-GRP.
           05 LETTERS PIC X OCCURS 0 TO 4 DEPENDING ON CT.
        01 DST PIC X(4) VALUE "XXXX".
        01 CTRL PIC X(4) VALUE "XXXX".
        01 FGRP.
           05 FILLER.
              10 FTXT PIC X(4) VALUE "TEST".
              10 FILLER PIC X VALUE "X".
           05 FEND PIC X VALUE "E".
        01 FTBL.
           05 FILLER OCCURS 2 TIMES.
              10 TTXT PIC X(4) VALUE "TEST".
              10 FILLER PIC X VALUE "X".
           05 TEND PIC X VALUE "E".
        01 FODOCNT PIC 9 VALUE 2.
        01 FODO.
           05 FILLER OCCURS 0 TO 2 DEPENDING ON FODOCNT.
              10 OTXT PIC X(2) VALUE "ZZ".
              10 FILLER PIC X VALUE "K".
        PROCEDURE DIVISION.
            INITIALIZE GRP REPLACING NUMERIC DATA BY 11.
            DISPLAY "R1:[" GRP "]".
            INITIALIZE GRP REPLACING ALPHANUMERIC DATA BY "XYZ".
            DISPLAY "R2:[" GRP "]".
            INITIALIZE GRP.
            DISPLAY "R3:[" GRP "]".
            INITIALIZE SOLO REPLACING NUMERIC DATA BY 11.
            DISPLAY "S:[" SOLO "]".
            MOVE "ABCD" TO ODO-GRP.
            MOVE ODO-GRP TO CTRL.
            INITIALIZE DST REPLACING ALPHANUMERIC DATA BY ODO-GRP.
            DISPLAY "O2:[" DST "][" CTRL "][" DST(3:2) "]:" FUNCTION LENGTH(DST).
            MOVE 0 TO CT.
            INITIALIZE DST REPLACING ALPHANUMERIC DATA BY ODO-GRP.
            DISPLAY "O0:[" DST "][" DST(3:2) "]".
            INITIALIZE FGRP.
            DISPLAY "FG:[" FGRP "]".
            INITIALIZE FTBL REPLACING ALPHANUMERIC DATA BY "ABCD".
            DISPLAY "FT:[" FTBL "]".
            MOVE "AAKBBK" TO FODO.
            MOVE 1 TO FODOCNT.
            INITIALIZE FODO.
            MOVE 2 TO FODOCNT.
            DISPLAY "FO:[" FODO "]".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "init_semantics.cbl", src, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertEquals(
        "R1:[ABC11  7]\n"
            + "R2:[XYZ11  7]\n"
            + "R3:[   00  0]\n"
            + "S:[ABC]\n"
            + "O2:[AB  ][AB  ][  ]:4\n"
            + "O0:[    ][  ]\n"
            + "FG:[    X ]\n"
            + "FT:[ABCDXABCDXA]\n"
            + "FO:[AAKBBK]\n",
        compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void standaloneElementaryNumericReceiversPreserveRawBytesInGroupMoves() throws Exception {
    String baseBody =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. RAW-NUM-RECV.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC-BAD.
           05 SRC-BAD-X PIC X(3) VALUE "ABC".
        01 SRC-BIN.
           05 SRC-BIN-X PIC X(2) VALUE "AB".
        01 SRC-VALID.
           05 SRC-VALID-X PIC X(3) VALUE "12A".
        01 PLAIN-U PIC 999.
        01 PLAIN-S PIC S999.
        01 PLAIN-D PIC 9V99.
        01 PLAIN-P PIC 9(5) COMP-3.
        01 PLAIN-B PIC 9(4) COMP-5.
        01 UNRELATED-C5 PIC 9(4) COMP-5 VALUE 40000.
        01 BUF-GRP.
           05 BUF-U PIC 999.
           05 BUF-S PIC S999.
           05 BUF-D PIC 9V99.
           05 BUF-P PIC 9(5) COMP-3.
        01 PROBE3.
           05 PROBE3-X PIC X(3).
        01 PROBE2.
           05 PROBE2-X PIC X(2).
        PROCEDURE DIVISION.
            MOVE SRC-BAD TO PLAIN-U PLAIN-S PLAIN-D PLAIN-P BUF-U BUF-S BUF-D BUF-P.
            MOVE SRC-BIN TO PLAIN-B.
            IF PLAIN-U IS NUMERIC DISPLAY "U:Y" ELSE DISPLAY "U:N" END-IF.
            IF BUF-U IS NUMERIC DISPLAY "BU:Y" ELSE DISPLAY "BU:N" END-IF.
            IF PLAIN-S IS NUMERIC DISPLAY "S:Y" ELSE DISPLAY "S:N" END-IF.
            IF BUF-S IS NUMERIC DISPLAY "BS:Y" ELSE DISPLAY "BS:N" END-IF.
            IF PLAIN-D IS NUMERIC DISPLAY "D:Y" ELSE DISPLAY "D:N" END-IF.
            IF BUF-D IS NUMERIC DISPLAY "BD:Y" ELSE DISPLAY "BD:N" END-IF.
            IF PLAIN-P IS NUMERIC DISPLAY "P:Y" ELSE DISPLAY "P:N" END-IF.
            IF BUF-P IS NUMERIC DISPLAY "BP:Y" ELSE DISPLAY "BP:N" END-IF.
            MOVE PLAIN-U TO PROBE3. DISPLAY "RU:[" PROBE3 "]".
            MOVE PLAIN-S TO PROBE3. DISPLAY "RS:[" PROBE3 "]".
            MOVE PLAIN-D TO PROBE3. DISPLAY "RD:[" PROBE3 "]".
            MOVE PLAIN-P TO PROBE3. DISPLAY "RP:[" PROBE3 "]".
            MOVE PLAIN-B TO PROBE2. DISPLAY "RB:[" PROBE2 "]".
            MOVE SRC-VALID TO PLAIN-S.
            IF PLAIN-S IS NUMERIC DISPLAY "SV:Y" ELSE DISPLAY "SV:N" END-IF.
            MOVE PLAIN-S TO PROBE3. DISPLAY "RSV:[" PROBE3 "]".
            DISPLAY "C5:" UNRELATED-C5.
        """;
    String withoutDeadRefMod = baseBody + "    STOP RUN.\n";
    String withDeadRefMod = baseBody + "    IF 1 = 2 DISPLAY PLAIN-U(1:1) END-IF.\n    STOP RUN.\n";

    String expected =
        String.join(
                "\n",
                "U:N",
                "BU:N",
                "S:N",
                "BS:N",
                "D:N",
                "BD:N",
                "P:N",
                "BP:N",
                "RU:[ABC]",
                "RS:[ABC]",
                "RD:[ABC]",
                "RP:[ABC]",
                "RB:[AB]",
                "SV:Y",
                "RSV:[12A]",
                "C5:40000")
            + "\n";

    for (String cobol : List.of(withoutDeadRefMod, withDeadRefMod)) {
      DiagnosticBag bag = new DiagnosticBag();
      AnalyzedProgram analyzed =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess("raw_num.cbl", cobol, SourceFormat.FREE, bag),
                      bag),
                  bag),
              bag);
      assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      assertStandaloneInvariants(gen);
      assertNoUnusedImports(gen);
      assertTrue(
          gen.sourceCode().contains("private long unrelatedC5 = 40000L;"),
          "Unrelated COMP-5 scalar should remain plain long:\n" + gen.sourceCode());
      assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
    }
  }

  @Test
  void varyingSingleElementaryReadIntoUsesRawGroupTransfer() throws Exception {
    Path signPath = tempDir.resolve("var_sign.dat");
    Path intPath = tempDir.resolve("var_int2.dat");
    Path txtPath = tempDir.resolve("var_txt.dat");
    Path fracPath = tempDir.resolve("var_frac.dat");
    String src =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. VAR-RAW-READ.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-SIGN ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
                SELECT F-INT ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
                SELECT F-TXT ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
                SELECT F-FRAC ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
            DATA DIVISION.
            FILE SECTION.
            FD F-SIGN RECORD IS VARYING FROM 0 TO 4 DEPENDING ON WS-LEN.
            01 R-SIGN PIC S999 SIGN LEADING SEPARATE.
            FD F-INT RECORD IS VARYING FROM 0 TO 4 DEPENDING ON WS-LEN.
            01 R-INT PIC 9(4).
            FD F-TXT RECORD IS VARYING FROM 0 TO 4 DEPENDING ON WS-LEN.
            01 R-TXT PIC X(4).
            FD F-FRAC RECORD IS VARYING FROM 0 TO 4 DEPENDING ON WS-LEN.
            01 R-FRAC PIC 99V99.
            WORKING-STORAGE SECTION.
            01 WS-LEN PIC 9 VALUE 0.
            01 WS-FS PIC XX.
            01 WS-DST5 PIC X(5).
            01 WS-ED PIC XX/XX.
            01 WS-RM PIC X(6) VALUE "ZZZZZZ".
            PROCEDURE DIVISION.
                OPEN OUTPUT F-SIGN F-INT F-TXT F-FRAC.
                MOVE -123 TO R-SIGN. MOVE 4 TO WS-LEN. WRITE R-SIGN.
                MOVE "42" TO R-INT(1:2). MOVE 2 TO WS-LEN. WRITE R-INT.
                MOVE 0 TO WS-LEN. WRITE R-INT.
                MOVE "ABCD" TO R-TXT. MOVE 4 TO WS-LEN. WRITE R-TXT.
                MOVE 12.34 TO R-FRAC. MOVE 4 TO WS-LEN. WRITE R-FRAC.
                CLOSE F-SIGN F-INT F-TXT F-FRAC.
                OPEN INPUT F-SIGN F-INT F-TXT F-FRAC.
                READ F-SIGN INTO WS-DST5 END-READ.
                DISPLAY "SIGN=" WS-FS ":" WS-LEN ":[" WS-DST5 "]".
                READ F-INT INTO WS-DST5 END-READ.
                DISPLAY "SHORT=" WS-FS ":" WS-LEN ":[" WS-DST5 "]".
                READ F-INT INTO WS-DST5 END-READ.
                DISPLAY "EMPTY=" WS-FS ":" WS-LEN ":[" WS-DST5 "]".
                READ F-TXT INTO WS-ED END-READ.
                DISPLAY "ED=" WS-FS ":" WS-LEN ":[" WS-ED "]".
                READ F-FRAC INTO WS-DST5 END-READ.
                DISPLAY "FRAC=" WS-FS ":" WS-LEN ":[" WS-DST5 "]".
                CLOSE F-SIGN F-INT F-TXT F-FRAC.
                OPEN INPUT F-SIGN F-INT.
                MOVE "ZZZZZZ" TO WS-RM.
                READ F-SIGN INTO WS-RM(2:4) END-READ.
                DISPLAY "RMS=" WS-RM.
                MOVE "ZZZZZZ" TO WS-RM.
                READ F-INT INTO WS-RM(2:3) END-READ.
                DISPLAY "RMI=" WS-RM.
                CLOSE F-SIGN F-INT.
                STOP RUN.
            """,
            signPath.toAbsolutePath().toString().replace("\\", "/"),
            intPath.toAbsolutePath().toString().replace("\\", "/"),
            txtPath.toAbsolutePath().toString().replace("\\", "/"),
            fracPath.toAbsolutePath().toString().replace("\\", "/"));

    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("var_raw_read.cbl", src, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    assertEquals(
        String.join(
                "\n",
                "SIGN=00:4:[-123 ]",
                "SHORT=00:2:[42   ]",
                "EMPTY=00:0:[     ]",
                "ED=00:4:[ABCD ]",
                "FRAC=00:4:[1234 ]",
                "RMS=Z-123Z",
                "RMI=Z42 ZZ")
            + "\n",
        compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void literalAssignPreservesSurroundingSpacesWhileDynamicItemTrims() throws Exception {
    Path leadSpaced = tempDir.resolve(" report.dat");
    Path leadPlain = tempDir.resolve("report.dat");
    Path trailSpaced = tempDir.resolve("trail.dat ");
    Path trailPlain = tempDir.resolve("trail.dat");
    Path dynFile = tempDir.resolve("dyn.dat");
    Files.writeString(leadSpaced, "original", StandardCharsets.ISO_8859_1);
    Files.writeString(leadPlain, "original", StandardCharsets.ISO_8859_1);
    Files.writeString(trailSpaced, "original", StandardCharsets.ISO_8859_1);
    Files.writeString(trailPlain, "original", StandardCharsets.ISO_8859_1);
    Files.writeString(dynFile, "orig-dyn", StandardCharsets.ISO_8859_1);

    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ASSIGN-SPACES.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F-LEAD ASSIGN TO " report.dat"
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
            SELECT F-TRAIL ASSIGN TO "trail.dat "
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
            SELECT F-DYN ASSIGN TO WS-DYN-PATH
                ORGANIZATION IS SEQUENTIAL FILE STATUS IS WS-FS.
        DATA DIVISION.
        FILE SECTION.
        FD F-LEAD.
        01 R-LEAD PIC X(4).
        FD F-TRAIL.
        01 R-TRAIL PIC X(4).
        FD F-DYN.
        01 R-DYN PIC X(4).
        WORKING-STORAGE SECTION.
        01 WS-FS PIC XX.
        01 WS-DYN-PATH PIC X(32) VALUE "  dyn.dat  ".
        PROCEDURE DIVISION.
            OPEN OUTPUT F-LEAD.
            DISPLAY "LEAD:" WS-FS.
            WRITE R-LEAD FROM "DATA".
            CLOSE F-LEAD.
            OPEN OUTPUT F-TRAIL.
            DISPLAY "TRAIL:" WS-FS.
            WRITE R-TRAIL FROM "TRL1".
            CLOSE F-TRAIL.
            OPEN OUTPUT F-DYN.
            DISPLAY "DYN:" WS-FS.
            WRITE R-DYN FROM "DYN1".
            CLOSE F-DYN.
            MOVE SPACES TO WS-DYN-PATH.
            OPEN OUTPUT F-DYN.
            DISPLAY "BLK:" WS-FS.
            STOP RUN.
        """;

    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess("assign_spaces.cbl", src, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertTrue(
        gen.sourceCode().contains(".openLiteral(CblOpenMode.OUTPUT, \" report.dat\")"),
        "Expected openLiteral for literal path:\n" + gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains(".open(CblOpenMode.OUTPUT, wsDynPath, false)"),
        "Expected legacy open(..., false) for dynamic item:\n" + gen.sourceCode());
    Path compiledDir = compileIsolated(gen);
    String cp =
        compiledDir.toAbsolutePath()
            + java.io.File.pathSeparator
            + RuntimeClasspath.runtimeEntry().toAbsolutePath();
    String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
    Process proc =
        new ProcessBuilder(javaBin, "-cp", cp, gen.className())
            .directory(tempDir.toFile())
            .redirectErrorStream(true)
            .start();
    String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, proc.waitFor(), "Process failed:\n" + output);
    assertEquals("LEAD:00\nTRAIL:00\nDYN:00\nBLK:30\n", output.replace("\r\n", "\n"));
    assertEquals("DATA", Files.readString(leadSpaced, StandardCharsets.ISO_8859_1));
    assertEquals("original", Files.readString(leadPlain, StandardCharsets.ISO_8859_1));
    assertEquals("TRL1", Files.readString(trailSpaced, StandardCharsets.ISO_8859_1));
    assertEquals("original", Files.readString(trailPlain, StandardCharsets.ISO_8859_1));
    assertEquals("DYN1", Files.readString(dynFile, StandardCharsets.ISO_8859_1));
  }

  @Test
  void bufferedBinaryMoveFitsElementaryReceiversWithoutDeadCodeDrift() throws Exception {
    Path binFile = tempDir.resolve("bin_src.dat");
    Files.write(binFile, new byte[] {0x04, (byte) 0xD2});
    String base =
        String.format(
            Locale.ROOT,
            """
            IDENTIFICATION DIVISION.
            PROGRAM-ID. BIN-FIT.
            ENVIRONMENT DIVISION.
            INPUT-OUTPUT SECTION.
            FILE-CONTROL.
                SELECT F-BIN ASSIGN TO "%s" ORGANIZATION IS SEQUENTIAL.
            DATA DIVISION.
            FILE SECTION.
            FD F-BIN.
            01 F-NUM PIC 99 COMP.
            WORKING-STORAGE SECTION.
            01 GRP.
               02 RAWNUM PIC 9(4) COMP VALUE 1234.
            01 OVR-NUM REDEFINES GRP PIC 99 COMP.
            01 FRAC-NUM PIC 9V9 BINARY.
            01 C5-NUM PIC 99 COMP-5.
            01 RES PIC 99.
            01 RES-P3 PIC 99 COMP-3.
            01 RES-GRP.
               02 RESBUF PIC 99.
               02 RES-BIN PIC 99 COMP.
               02 FRAC-BUF PIC 9V9.
            01 FRAC-RES PIC 9V9.
            01 WIDE PIC 9999.
            01 WIDE-FRAC PIC 999V9.
            01 C5-DST PIC 99 COMP-5.
            01 TXT PIC X(4).
            01 FILE-RES PIC 99.
            PROCEDURE DIVISION.
                MOVE OVR-NUM TO RES RES-P3 RESBUF RES-BIN WIDE C5-DST TXT.
                DISPLAY "OVR:" OVR-NUM ":" RES ":" RES-P3 ":" RESBUF ":" RES-BIN ":" WIDE ":" C5-DST ":[" TXT "]".
                IF RES = RESBUF DISPLAY "OVR-EQ" ELSE DISPLAY "OVR-NE" END-IF.
                MOVE GRP TO FRAC-NUM.
                MOVE FRAC-NUM TO FRAC-RES FRAC-BUF WIDE WIDE-FRAC.
                DISPLAY "FRAC:" FRAC-NUM ":" FRAC-RES ":" FRAC-BUF ":" WIDE ":" WIDE-FRAC.
                IF FRAC-RES = FRAC-BUF DISPLAY "FRAC-EQ" ELSE DISPLAY "FRAC-NE" END-IF.
                MOVE GRP TO C5-NUM.
                MOVE C5-NUM TO RES RESBUF WIDE TXT.
                DISPLAY "C5:" C5-NUM ":" RES ":" RESBUF ":" WIDE ":[" TXT "]".
                OPEN INPUT F-BIN.
                READ F-BIN INTO FILE-RES.
                MOVE F-NUM TO WIDE.
                CLOSE F-BIN.
                DISPLAY "FILE:" FILE-RES ":" WIDE.
            """,
            binFile.toAbsolutePath());
    String withoutDead = base + "    STOP RUN.\n";
    String withDead = base + "    IF 1 = 2 MOVE GRP TO RES FRAC-RES END-IF.\n    STOP RUN.\n";
    String expected =
        String.join(
                "\n",
                "OVR:1234:34:34:34:34:1234:1234:[34  ]",
                "OVR-EQ",
                "FRAC:123.4:3.4:3.4:0123:123.4",
                "FRAC-EQ",
                "C5:1234:34:34:1234:[34  ]",
                "FILE:34:1234")
            + "\n";
    for (String cobol : List.of(withoutDead, withDead)) {
      DiagnosticBag bag = new DiagnosticBag();
      AnalyzedProgram analyzed =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess("bin_fit.cbl", cobol, SourceFormat.FREE, bag),
                      bag),
                  bag),
              bag);
      assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      assertStandaloneInvariants(gen);
      assertNoUnusedImports(gen);
      assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
    }
  }

  @Test
  void preservesExactBufferedBinaryTrailingPScalingWithoutLongOverflow() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BUF-BIN-P-SCALE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP-LARGE.
           02 ORIG-LARGE PIC 9(18) COMP VALUE 999999999999999999.
        01 NUM-LARGE REDEFINES GRP-LARGE PIC 9(17)P BINARY.
        01 GRP-SMALL.
           02 ORIG-SMALL PIC 9(4) COMP VALUE 9999.
        01 NUM-SMALL REDEFINES GRP-SMALL PIC 9P(16) BINARY.
        01 GRP-MED.
           02 ORIG-MED PIC 9(9) COMP VALUE 999999999.
        01 NUM-MED REDEFINES GRP-MED PIC 9(5)P(13) BINARY.
        01 RES-LARGE PIC 9(25).
        01 RES-SMALL PIC 9(25).
        01 RES-MED PIC 9(25).
        01 INT-LARGE PIC 9(25).
        01 INT-SMALL PIC 9(25).
        01 INT-MED PIC 9(25).
        PROCEDURE DIVISION.
            MOVE NUM-LARGE TO RES-LARGE.
            MOVE NUM-SMALL TO RES-SMALL.
            MOVE NUM-MED TO RES-MED.
            DISPLAY "L:" ORIG-LARGE ":" NUM-LARGE ":" RES-LARGE.
            DISPLAY "S:" ORIG-SMALL ":" NUM-SMALL ":" RES-SMALL.
            DISPLAY "M:" ORIG-MED ":" NUM-MED ":" RES-MED.
            MOVE FUNCTION INTEGER(NUM-LARGE) TO INT-LARGE.
            MOVE FUNCTION INTEGER(NUM-SMALL) TO INT-SMALL.
            MOVE FUNCTION INTEGER(NUM-MED) TO INT-MED.
            DISPLAY "IL:" INT-LARGE ":" FUNCTION INTEGER(NUM-LARGE).
            DISPLAY "IS:" INT-SMALL ":" FUNCTION INTEGER(NUM-SMALL).
            DISPLAY "IM:" INT-MED ":" FUNCTION INTEGER(NUM-MED).
            IF FUNCTION INTEGER(NUM-LARGE) = 9999999999999999990
                DISPLAY "IFL:EQ"
            ELSE
                DISPLAY "IFL:BAD"
            END-IF.
            IF FUNCTION INTEGER(NUM-SMALL) = 99990000000000000000
                DISPLAY "IFS:EQ"
            ELSE
                DISPLAY "IFS:BAD"
            END-IF.
            IF FUNCTION INTEGER(NUM-MED) = 9999999990000000000000
                DISPLAY "IFM:EQ"
            ELSE
                DISPLAY "IFM:BAD"
            END-IF.
            MOVE 1234567890123456789 TO NUM-LARGE.
            DISPLAY "W:" ORIG-LARGE ":" NUM-LARGE.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "buf_bin_p_scale.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
                "\n",
                "L:999999999999999999:9999999999999999990:0000009999999999999999990",
                "S:9999:99990000000000000000:0000099990000000000000000",
                "M:999999999:9999999990000000000000:0009999999990000000000000",
                "IL:0000009999999999999999990:9999999999999999990",
                "IS:0000099990000000000000000:99990000000000000000",
                "IM:0009999999990000000000000:9999999990000000000000",
                "IFL:EQ",
                "IFS:EQ",
                "IFM:EQ",
                "W:023456789012345678:234567890123456780")
            + "\n";
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void preservesExactWideFixedPointComputeAndChecksZeroPowZeroSizeError() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMPUTE-EXACT-POW.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 N18 PIC 9(18) VALUE 999999999999999999.
        01 D2 PIC S99 VALUE 7.
        01 D18 PIC S9(18) VALUE 7.
        01 N40 PIC 9(40) VALUE 1234567890123456789012345678901234567890.
        01 D40 PIC 9(40) VALUE 7.
        01 N35 PIC 9(35) VALUE 99999999999999999999999999999999999.
        01 D35 PIC 9(35) VALUE 7.
        01 F40 PIC 9V9(39) VALUE 1.23456789012345678901234567890123456789.
        01 DF40 PIC 9V9(39) VALUE 7.
        01 ZFIX PIC S99V99 VALUE 0.
        01 ZFLT COMP-1 VALUE 0.
        01 ZDBL COMP-2 VALUE 0.
        01 R1 PIC 9 VALUE 7.
        01 R2 PIC 9 VALUE 8.
        01 R3 PIC S999V99 VALUE 12.
        01 R4 COMP-1 VALUE 5.5.
        PROCEDURE DIVISION.
            COMPUTE D2 = (N18 * N18 / 1) - (N18 * N18)
                ON SIZE ERROR DISPLAY "ERR-C1" END-COMPUTE.
            DISPLAY "C1:" D2.
            COMPUTE D2 = N18 ** 2 - (N18 * N18)
                ON SIZE ERROR DISPLAY "ERR-P1" END-COMPUTE.
            DISPLAY "P1:" D2.
            COMPUTE D2 = 2 ** 3400 - (2 ** 1700 * 2 ** 1700)
                ON SIZE ERROR DISPLAY "ERR-P3400" END-COMPUTE.
            DISPLAY "P3400:" D2.
            COMPUTE D18 = (N18 * N18 / 1) - ((N18 - 1) * N18)
                ON SIZE ERROR DISPLAY "ERR-C2" END-COMPUTE.
            DISPLAY "C2:" D18.
            COMPUTE D18 = N18 ** 2 - ((N18 - 1) * N18)
                ON SIZE ERROR DISPLAY "ERR-P2" END-COMPUTE.
            DISPLAY "P2:" D18.
            COMPUTE D40 = N40 / 1 ON SIZE ERROR DISPLAY "ERR-40D" END-COMPUTE.
            DISPLAY "40D:" D40.
            COMPUTE D40 = N40 ** 1 ON SIZE ERROR DISPLAY "ERR-40P" END-COMPUTE.
            DISPLAY "40P:" D40.
            COMPUTE D40 = (N40 + 1) / 3 ON SIZE ERROR DISPLAY "ERR-40NT" END-COMPUTE.
            DISPLAY "40NT:" D40.
            COMPUTE D35 = N35 / 1 ON SIZE ERROR DISPLAY "ERR-35D" END-COMPUTE.
            DISPLAY "35D:" D35.
            COMPUTE D35 = N35 ** 1 ON SIZE ERROR DISPLAY "ERR-35P" END-COMPUTE.
            DISPLAY "35P:" D35.
            COMPUTE DF40 = F40 / 1 ON SIZE ERROR DISPLAY "ERR-FD" END-COMPUTE.
            DISPLAY "FD:" DF40.
            COMPUTE DF40 = F40 ** 1 ON SIZE ERROR DISPLAY "ERR-FP" END-COMPUTE.
            DISPLAY "FP:" DF40.
            COMPUTE D2 = 2 ** 999999999
                ON SIZE ERROR DISPLAY "HUGE-ERR:" D2
                NOT ON SIZE ERROR DISPLAY "HUGE-OK" END-COMPUTE.
            COMPUTE R1 R2 = 0 ** 0
                ON SIZE ERROR DISPLAY "Z0-ERR:" R1 ":" R2
                NOT ON SIZE ERROR DISPLAY "Z0-OK" END-COMPUTE.
            COMPUTE R3 = ZFIX ** 0
                ON SIZE ERROR DISPLAY "ZF-ERR:" R3
                NOT ON SIZE ERROR DISPLAY "ZF-OK" END-COMPUTE.
            COMPUTE R3 = ZFLT ** 0
                ON SIZE ERROR DISPLAY "Z1-ERR:" R3
                NOT ON SIZE ERROR DISPLAY "Z1-OK" END-COMPUTE.
            COMPUTE R3 = ZDBL ** 0
                ON SIZE ERROR DISPLAY "Z2-ERR:" R3
                NOT ON SIZE ERROR DISPLAY "Z2-OK" END-COMPUTE.
            COMPUTE R1 = 1 + (0 ** 0)
                ON SIZE ERROR DISPLAY "ZN-ERR:" R1
                NOT ON SIZE ERROR DISPLAY "ZN-OK" END-COMPUTE.
            COMPUTE R1 = FUNCTION MAX(5, 0 ** 0)
                ON SIZE ERROR DISPLAY "ZFN-ERR:" R1
                NOT ON SIZE ERROR DISPLAY "ZFN-OK" END-COMPUTE.
            COMPUTE R4 = 1.0 + (ZFLT ** 0)
                ON SIZE ERROR DISPLAY "ZFP-ERR:" R4
                NOT ON SIZE ERROR DISPLAY "ZFP-OK" END-COMPUTE.
            COMPUTE R1 = 0 ** 0
                NOT ON SIZE ERROR DISPLAY "NOTONLY-OK" END-COMPUTE.
            DISPLAY "NOTONLY:" R1.
            COMPUTE R1 = 0 ** 0
                ON SIZE ERROR
                    COMPUTE R2 = 0 ** 0 END-COMPUTE
                    DISPLAY "INNER-UNCHK:" R1 ":" R2
                END-COMPUTE.
            COMPUTE R1 = 0 ** 0 END-COMPUTE.
            DISPLAY "UNCHK:" R1.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "compute_exact.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
                "\n",
                "C1:00",
                "P1:00",
                "P3400:00",
                "C2:999999999999999999",
                "P2:999999999999999999",
                "40D:1234567890123456789012345678901234567890",
                "40P:1234567890123456789012345678901234567890",
                "40NT:0411522630041152263004115226300411522630",
                "35D:99999999999999999999999999999999999",
                "35P:99999999999999999999999999999999999",
                "FD:1.234567890123456789012345678901234567890",
                "FP:1.234567890123456789012345678901234567890",
                "HUGE-ERR:00",
                "Z0-ERR:7:8",
                "ZF-ERR:012.00",
                "Z1-ERR:012.00",
                "Z2-ERR:012.00",
                "ZN-ERR:7",
                "ZFN-ERR:7",
                "ZFP-ERR:5.5",
                "NOTONLY:7",
                "INNER-UNCHK:7:1",
                "UNCHK:1")
            + "\n";
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void stringUsesAlphanumericStorageRepresentationForDisplayNumericSendersAndDelimiters()
      throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STR-DISPLAY-REP.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP-TRAIL.
           02 B-NEG PIC S999 VALUE -123.
           02 B-POS PIC S999 VALUE 123.
           02 B-ZRO PIC S999 VALUE 0.
           02 B-LEAD PIC S999 SIGN LEADING VALUE -123.
           02 B-LSEP PIC S999 SIGN LEADING SEPARATE VALUE -123.
           02 B-TSEP PIC S999 SIGN TRAILING SEPARATE VALUE -123.
           02 B-UNS PIC 999 VALUE 42.
        01 GRP-RAW.
           02 R-OVR PIC S999.
        01 GRP-RSEP.
           02 R-SEP PIC S999 SIGN LEADING SEPARATE.
        01 GRP-TBL.
           02 T-NUM PIC S999 OCCURS 2 TIMES.
        01 S-NEG PIC S999 VALUE -123.
        01 S-POS PIC S999 VALUE 123.
        01 S-ZRO PIC S999 VALUE 0.
        01 S-LEAD PIC S999 SIGN LEADING VALUE -123.
        01 S-LSEP PIC S999 SIGN LEADING SEPARATE VALUE -123.
        01 S-TSEP PIC S999 SIGN TRAILING SEPARATE VALUE -123.
        01 S-UNS PIC 999 VALUE 42.
        01 S-WIDE PIC S9(20) VALUE -123.
        01 N-ED PIC ZZZ9 VALUE 42.
        01 N-BWZ PIC 999 BLANK WHEN ZERO VALUE 0.
        01 C-EXT PIC 999 COMP VALUE 7.
        01 MV-DST PIC X(4) VALUE SPACES.
        01 OUT1 PIC X(40) VALUE SPACES.
        01 OUT2 PIC X(40) VALUE SPACES.
        01 OUT3 PIC X(40) VALUE SPACES.
        01 D1 PIC X(9) VALUE SPACES.
        01 D2 PIC X(9) VALUE SPACES.
        01 D3 PIC X(9) VALUE SPACES.
        PROCEDURE DIVISION.
            STRING B-NEG "|" B-POS "|" B-ZRO "|" B-LEAD "|" B-LSEP "|" B-TSEP "|" B-UNS
                DELIMITED BY SIZE INTO OUT1 END-STRING.
            STRING S-NEG "|" S-POS "|" S-ZRO "|" S-LEAD "|" S-LSEP "|" S-TSEP "|" S-UNS
                DELIMITED BY SIZE INTO OUT2 END-STRING.
            MOVE "ABC" TO GRP-RAW.
            MOVE "ABCD" TO GRP-RSEP.
            MOVE -12 TO T-NUM(1).
            MOVE 34 TO T-NUM(2).
            STRING R-OVR "|" R-SEP "|" T-NUM(1) "|" T-NUM(2) "|" N-ED "|" N-BWZ "|" C-EXT
                DELIMITED BY SIZE INTO OUT3 END-STRING.
            STRING "AB12LXYZ" DELIMITED BY B-NEG INTO D1 END-STRING.
            STRING "PQJ23RST" DELIMITED BY S-LEAD INTO D2 END-STRING.
            STRING "HIABCJKL" DELIMITED BY R-OVR INTO D3 END-STRING.
            MOVE S-NEG TO MV-DST.
            DISPLAY "BUF:[" OUT1 "]".
            DISPLAY "STD:[" OUT2 "]".
            DISPLAY "RAW:[" OUT3 "]".
            DISPLAY "DEL:[" D1 "][" D2 "][" D3 "]".
            MOVE SPACES TO OUT1.
            STRING S-WIDE DELIMITED BY SIZE INTO OUT1 END-STRING.
            DISPLAY "WIDE:[" OUT1(1:20) "]|MV:[" MV-DST "]".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "str_display_rep.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
                "\n",
                "BUF:[12L|12C|00{|J23|-123|123-|042           ]",
                "STD:[12L|12C|00{|J23|-123|123-|042           ]",
                "RAW:[ABC|ABCD|01K|03D|  42|   |007           ]",
                "DEL:[AB       ][PQ       ][HI       ]",
                "WIDE:[0000000000000000012L]|MV:[123 ]")
            + "\n";
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void initializeReplacingGroupSendersAndBoundedRoundedNumericEdited() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INIT-GRP-ROUND-ED.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 SRC.
           05 PARTX PIC X(5) VALUE "12345".
        01 DEST-AE.
           05 RES-AE PIC XX/XX.
        01 DEST-N.
           05 RES-N PIC 9(5).
        01 DEST-NE.
           05 RES-NE PIC ZZZZ9.
        01 SOLO-N PIC 9(5) VALUE 0.
        01 SOLO-AE PIC XX/XX VALUE SPACES.
        01 ODO-CT PIC 9 VALUE 2.
        01 ODO-SRC.
           05 ODO-CH PIC X OCCURS 0 TO 5 DEPENDING ON ODO-CT.
        01 ED-U PIC ZZ9 VALUE 7.
        01 ED-S PIC -ZZ9 VALUE 7.
        01 ED-F PIC .99 VALUE 0.
        PROCEDURE DIVISION.
            INITIALIZE DEST-AE REPLACING ALPHANUMERIC-EDITED BY SRC.
            DISPLAY "AE-GRP:[" DEST-AE "]".
            INITIALIZE DEST-AE REPLACING ALPHANUMERIC-EDITED BY SRC(1:4).
            DISPLAY "AE-RM:[" DEST-AE "]".
            INITIALIZE DEST-N REPLACING NUMERIC BY SRC.
            DISPLAY "N-GRP:[" DEST-N "]".
            INITIALIZE DEST-NE REPLACING NUMERIC-EDITED BY SRC.
            DISPLAY "NE-GRP:[" DEST-NE "]".
            INITIALIZE SOLO-N REPLACING NUMERIC BY SRC.
            INITIALIZE SOLO-AE REPLACING ALPHANUMERIC-EDITED BY SRC.
            DISPLAY "SOLO:[" SOLO-N "][" SOLO-AE "]".
            MOVE "AB" TO ODO-SRC.
            INITIALIZE DEST-AE REPLACING ALPHANUMERIC-EDITED BY ODO-SRC.
            DISPLAY "ODO2:[" DEST-AE "]".
            MOVE 0 TO ODO-CT.
            INITIALIZE DEST-AE REPLACING ALPHANUMERIC-EDITED BY ODO-SRC.
            DISPLAY "ODO0:[" DEST-AE "]".
            COMPUTE ED-U ROUNDED = 10 ** (999999999) END-COMPUTE.
            DISPLAY "ERP:[" ED-U "]".
            COMPUTE ED-U ROUNDED = 10 ** (-999999999) END-COMPUTE.
            DISPLAY "ERM:[" ED-U "]".
            COMPUTE ED-U ROUNDED = 0.5 END-COMPUTE.
            COMPUTE ED-S ROUNDED = -0.5 END-COMPUTE.
            DISPLAY "TIE:[" ED-U "][" ED-S "]".
            COMPUTE ED-U ROUNDED = -0.5 END-COMPUTE.
            COMPUTE ED-S ROUNDED = -1001.5 END-COMPUTE.
            DISPLAY "NEG:[" ED-U "][" ED-S "]".
            COMPUTE ED-U ROUNDED = 999.5 END-COMPUTE.
            COMPUTE ED-F ROUNDED = 0.995 END-COMPUTE.
            DISPLAY "CARRY:[" ED-U "][" ED-F "]".
            MOVE 7 TO ED-U.
            COMPUTE ED-U ROUNDED = 10 ** (999999999)
                ON SIZE ERROR DISPLAY "CRP-ERR"
            END-COMPUTE.
            DISPLAY "CRP:[" ED-U "]".
            COMPUTE ED-U ROUNDED = 10 ** (-999999999)
                ON SIZE ERROR DISPLAY "CRM-ERR"
            END-COMPUTE.
            DISPLAY "CRM:[" ED-U "]".
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "init_grp_round_ed.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
                "\n",
                "AE-GRP:[12345]",
                "AE-RM:[12/34]",
                "N-GRP:[12345]",
                "NE-GRP:[12345]",
                "SOLO:[12345][12345]",
                "ODO2:[AB   ]",
                "ODO0:[     ]",
                "ERP:[  0]",
                "ERM:[  0]",
                "TIE:[  1][-  1]",
                "NEG:[  1][-  2]",
                "CARRY:[  0][.00]",
                "CRP-ERR",
                "CRP:[  7]",
                "CRM:[  0]")
            + "\n";
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  @Test
  void initializeReplacingNumericGroupPromotesStandaloneBinaryLikeMove() throws Exception {
    String template =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. %s.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP.
           02 ORIG PIC 9(18) COMP VALUE 999999999999999999.
        01 NUM PIC 9(17)P BINARY.
        01 RES PIC 9(25).
        PROCEDURE DIVISION.
            %s
            MOVE NUM TO RES.
            DISPLAY NUM ":" RES.
            STOP RUN.
        """;
    String initSrc =
        template.formatted("INIT-BIN-PROMO", "INITIALIZE NUM REPLACING NUMERIC BY GRP.");
    String moveSrc = template.formatted("MOVE-BIN-PROMO", "MOVE GRP TO NUM.");
    String expected = "9999999999999999990:0000009999999999999999990\n";
    for (String[] pair :
        new String[][] {
          {"init_bin_promo.cbl", initSrc},
          {"move_bin_promo.cbl", moveSrc}
        }) {
      DiagnosticBag bag = new DiagnosticBag();
      AnalyzedProgram analyzed =
          SemanticAnalyzer.analyze(
              Parser.parse(
                  Lexer.tokenize(
                      SourcePreprocessor.preprocess(pair[0], pair[1], SourceFormat.FREE, bag), bag),
                  bag),
              bag);
      assertFalse(bag.hasErrors(), () -> pair[0] + " errors: " + bag.errors());
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      assertStandaloneInvariants(gen);
      assertNoUnusedImports(gen);
      assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"), pair[0]);
    }
  }

  @Test
  void bufferedSignedBinaryTallyMatchesAddWithoutLongOverflow() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BIN-TALLY-OVR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP.
           02 RAW-N PIC S9(18) COMP-5 VALUE 9223372036854775807.
        01 CNT REDEFINES GRP PIC S9(18) BINARY.
        01 SRC PIC X(3) VALUE "ABC".
        01 A PIC X.
        01 B PIC X.
        01 C PIC X.
        PROCEDURE DIVISION.
            ADD 3 TO CNT.
            DISPLAY "ADD:" CNT.
            MOVE 9223372036854775807 TO RAW-N.
            INSPECT SRC TALLYING CNT FOR CHARACTERS.
            DISPLAY "INSPECT:" CNT.
            MOVE 9223372036854775807 TO RAW-N.
            UNSTRING SRC INTO A B C TALLYING IN CNT.
            DISPLAY "UNSTRING:" CNT.
            STOP RUN.
        """;
    DiagnosticBag bag = new DiagnosticBag();
    AnalyzedProgram analyzed =
        SemanticAnalyzer.analyze(
            Parser.parse(
                Lexer.tokenize(
                    SourcePreprocessor.preprocess(
                        "bin_tally_ovr.cbl", cobol, SourceFormat.FREE, bag),
                    bag),
                bag),
            bag);
    assertFalse(bag.hasErrors(), () -> "Errors: " + bag.errors());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertStandaloneInvariants(gen);
    assertNoUnusedImports(gen);
    String expected =
        String.join(
                "\n",
                "ADD:223372036854775810",
                "INSPECT:223372036854775810",
                "UNSTRING:223372036854775810")
            + "\n";
    assertEquals(expected, compileAndRun(gen).replace("\r\n", "\n"));
  }

  private Path compileUnitIsolated(
      String fileName, String cobol, List<Path> extraClasspath, List<GeneratedJava> outGenerated)
      throws Exception {
    DiagnosticBag bag = new DiagnosticBag();
    PreprocessedSource pp = SourcePreprocessor.preprocess(fileName, cobol, SourceFormat.FREE, bag);
    List<Token> tokens = Lexer.tokenize(pp, bag);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, bag);
    assertFalse(bag.hasErrors(), () -> fileName + " parse errors: " + bag.errors());
    List<AnalyzedProgram> analyzed =
        SemanticAnalyzer.analyzePrograms(
            unit.programs(), bag, extraClasspath, "", ignored -> {}, 0);
    assertFalse(bag.hasErrors(), () -> fileName + " semantic errors: " + bag.errors());
    List<GeneratedJava> generated = new ArrayList<>(analyzed.size());
    for (AnalyzedProgram ap : analyzed) {
      GeneratedJava g = JavaCodeGenerator.generate(ap);
      assertNoUnusedImports(g);
      generated.add(g);
    }
    if (outGenerated != null) {
      outGenerated.addAll(generated);
    }
    Path dir = Files.createTempDirectory(tempDir, "unit-");
    List<Path> javaFiles = new ArrayList<>(generated.size());
    StringBuilder index = new StringBuilder();
    for (int i = 0; i < generated.size(); i++) {
      GeneratedJava g = generated.get(i);
      Path jf = dir.resolve(g.className() + ".java");
      Files.writeString(jf, g.sourceCode(), StandardCharsets.UTF_8);
      javaFiles.add(jf);
      String id = analyzed.get(i).ast().programId().trim().toUpperCase(Locale.ROOT);
      index.append(id).append('=').append(g.fqcn()).append('\n');
    }
    Path idxFile = dir.resolve("META-INF/cblang/programs");
    Files.createDirectories(idxFile.getParent());
    Files.writeString(idxFile, index.toString(), StandardCharsets.UTF_8);

    List<String> cpParts = new ArrayList<>();
    cpParts.add(dir.toString());
    cpParts.add(RuntimeClasspath.runtimeEntry().toString());
    for (Path p : extraClasspath) {
      cpParts.add(p.toString());
    }
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertTrue(compiler != null, "System JavaCompiler must be available");
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    boolean success;
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> cu = fileManager.getJavaFileObjectsFromPaths(javaFiles);
      List<String> options =
          List.of(
              "-d",
              dir.toString(),
              "-classpath",
              String.join(File.pathSeparator, cpParts),
              "-encoding",
              "UTF-8",
              "-Xlint:all",
              "-Werror");
      success =
          Boolean.TRUE.equals(
              compiler.getTask(null, fileManager, diagnostics, options, null, cu).call());
    }
    if (!success) {
      StringBuilder msg = new StringBuilder("javac failed for ").append(fileName).append(":\n");
      for (javax.tools.Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
        msg.append("  ")
            .append(d.getKind())
            .append(" ")
            .append(d.getMessage(Locale.ROOT))
            .append('\n');
      }
      fail(msg.toString());
    }
    return dir;
  }

  private String runCompiledUnit(Path dir, String mainClass, List<Path> extraClasspath)
      throws Exception {
    List<URL> urls = new ArrayList<>();
    urls.add(dir.toUri().toURL());
    urls.add(RuntimeClasspath.runtimeEntry().toUri().toURL());
    for (Path p : extraClasspath) {
      urls.add(p.toUri().toURL());
    }
    try (URLClassLoader loader =
        new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
      Class<?> cls = Class.forName(mainClass, true, loader);
      Method main = cls.getMethod("main", String[].class);
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      synchronized (System.out) {
        PrintStream prev = System.out;
        try (PrintStream capture = new PrintStream(baos, true, StandardCharsets.UTF_8)) {
          System.setOut(capture);
          main.invoke(null, (Object) new String[0]);
        } finally {
          System.setOut(prev);
        }
      }
      return baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
  }

  @Test
  void callByContentObjectRefAndUsageIndexBindCleanly() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALL-FIX-MAIN.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S USAGE OBJECT REFERENCE J-STR.
        01 WS-I USAGE INDEX.
        01 WS-TBL.
           05 WS-E PIC X(2) OCCURS 5 INDEXED BY IDX-1.
        PROCEDURE DIVISION.
            INVOKE J-STR "valueOf" USING BY VALUE 42 RETURNING WS-S.
            CALL "OBJ-SUB" USING BY CONTENT WS-S.
            DISPLAY "AFTER=" WS-S.
            CALL "OBJ-SUB" USING BY CONTENT NULL.
            SET WS-I TO 7.
            CALL "IDX-VAL-SUB" USING BY VALUE WS-I.
            SET IDX-1 TO 3.
            CALL "IDX-REF-SUB" USING BY CONTENT IDX-1.
            STOP RUN.
        END PROGRAM CALL-FIX-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OBJ-SUB.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-S USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING LK-S.
            IF LK-S IS OMITTED
                DISPLAY "OMITTED"
            ELSE
                DISPLAY "GOT=" LK-S
                SET LK-S TO NULL
            END-IF.
            GOBACK.
        END PROGRAM OBJ-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-VAL-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-I USAGE INDEX.
        PROCEDURE DIVISION USING BY VALUE LK-I.
            DISPLAY "VAL=" LK-I.
            GOBACK.
        END PROGRAM IDX-VAL-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. IDX-REF-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-I USAGE INDEX.
        PROCEDURE DIVISION USING LK-I.
            DISPLAY "REF=" LK-I.
            GOBACK.
        END PROGRAM IDX-REF-SUB.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("call_fix.cbl", cobol, List.of(), units);
    String out = runCompiledUnit(dir, units.getFirst().className(), List.of());
    assertEquals("GOT=42\nAFTER=42\nGOT=null\nVAL=7\nREF=3\n", out);
  }

  @Test
  void nestedProgramAccessesRecursiveParentLocalStorageFileStatusAndEscapesQuotedId()
      throws Exception {
    Path dataFile = tempDir.resolve("rec_global.dat");
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-PARENT IS RECURSIVE.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT F ASSIGN TO "%s"
                ORGANIZATION IS LINE SEQUENTIAL
                FILE STATUS IS LS-ST.
        DATA DIVISION.
        FILE SECTION.
        FD F IS GLOBAL.
        01 F-REC PIC X(8).
        LOCAL-STORAGE SECTION.
        01 LS-ST PIC X(2).
        PROCEDURE DIVISION.
            CALL 'IN"NER'.
            DISPLAY "ST=" LS-ST.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. 'IN"NER'.
        PROCEDURE DIVISION.
            OPEN OUTPUT F.
            MOVE "HELLO" TO F-REC.
            WRITE F-REC.
            CLOSE F.
            GOBACK.
        END PROGRAM 'IN"NER'.
        END PROGRAM REC-PARENT.
        """
            .formatted(dataFile.toString().replace("\\", "\\\\"));
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("rec_global.cbl", cobol, List.of(), units);
    String out = runCompiledUnit(dir, units.getFirst().className(), List.of());
    assertEquals("ST=00\n", out);
    assertEquals("HELLO", Files.readString(dataFile, StandardCharsets.UTF_8).trim());
  }

  @Test
  void invokeByReferenceAliasesTwoLinkageBuffersViaRefSliceTracker() throws Exception {
    Path helperDir = Files.createTempDirectory(tempDir, "mutator-");
    CompileResult helperRes =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "",
                    "AliasedMutator",
                    """
                    public class AliasedMutator {
                      public static void mutateBoth(byte[] a, byte[] b) {
                        a[0] = (byte) 'X';
                        b[1] = (byte) 'Y';
                      }
                    }
                    """)),
            helperDir,
            List.of());
    assertTrue(helperRes.success());

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-BUF PIC X(4) VALUE "ABCD".
        PROCEDURE DIVISION.
            CALL "ALIAS-SUB" USING WS-BUF WS-BUF.
            DISPLAY WS-BUF.
            STOP RUN.
        END PROGRAM ALIAS-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-SUB.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-MUT IS "AliasedMutator".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        01 LK-B PIC X(4).
        PROCEDURE DIVISION USING LK-A LK-B.
            INVOKE J-MUT "mutateBoth" USING BY REFERENCE LK-A BY REFERENCE LK-B.
            GOBACK.
        END PROGRAM ALIAS-SUB.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("alias_invoke.cbl", cobol, List.of(helperDir), units);
    String out = runCompiledUnit(dir, units.getFirst().className(), List.of(helperDir));
    assertEquals("XYCD\n", out);
  }

  @Test
  void objectRefNarrowingCastAndIncompatibleCallReturningThrowLinkageException() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. STRICT-CALL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJ IS "java.lang.Object"
            CLASS J-STR IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-O USAGE OBJECT REFERENCE J-OBJ.
        01 WS-X PIC X(4) VALUE "INIT".
        PROCEDURE DIVISION.
            CALL "RET-SLICE" RETURNING WS-O
                ON EXCEPTION DISPLAY "SLICE-TO-OBJ-EX"
            END-CALL.
            CALL "RET-OBJ" RETURNING WS-X
                ON EXCEPTION DISPLAY "OBJ-TO-ALPHA-EX"
            END-CALL.
            SET WS-O TO NULL.
            CALL "NARROW-SUB" USING WS-O WS-O
                ON EXCEPTION DISPLAY "NARROW-EX-BAD"
            END-CALL.
            STOP RUN.
        END PROGRAM STRICT-CALL.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NARROW-SUB.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS J-OBJ IS "java.lang.Object"
            CLASS J-STR IS "java.lang.String"
            CLASS J-INT IS "java.lang.Integer".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I USAGE OBJECT REFERENCE J-INT.
        01 WS-LEN PIC S9(9) COMP-5.
        LINKAGE SECTION.
        01 LK-O USAGE OBJECT REFERENCE J-OBJ.
        01 LK-S USAGE OBJECT REFERENCE J-STR.
        PROCEDURE DIVISION USING LK-O LK-S.
            INVOKE J-INT "valueOf" USING BY VALUE 42 RETURNING WS-I.
            SET LK-O TO WS-I.
            INVOKE LK-S "length" RETURNING WS-LEN.
            GOBACK.
        END PROGRAM NARROW-SUB.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("strict_call.cbl", cobol, List.of(), units);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      CblSubprogram retSlice =
          new CblSubprogram() {
            @Override
            public String programId() {
              return "RET-SLICE";
            }

            @Override
            public Object invoke(CblArg[] args, boolean hasReturning) {
              return CblSlice.of(new byte[] {'A', 'B', 'C', 'D'});
            }
          };
      CblSubprogram retObj =
          new CblSubprogram() {
            @Override
            public String programId() {
              return "RET-OBJ";
            }

            @Override
            public Object invoke(CblArg[] args, boolean hasReturning) {
              return Integer.valueOf(99);
            }
          };
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .console(
                  new CblConsole(null, new PrintStream(baos, true, StandardCharsets.UTF_8), null))
              .registerProgram("RET-SLICE", retSlice)
              .registerProgram("RET-OBJ", retObj)
              .build();
      Class<?> mainCls = Class.forName(units.getFirst().className(), true, loader);
      Object inst = mainCls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      InvocationTargetException ite =
          assertThrows(
              InvocationTargetException.class, () -> mainCls.getMethod("run").invoke(inst));
      CblLinkageException ex = assertInstanceOf(CblLinkageException.class, ite.getCause());
      assertTrue(ex.isPostEntry());
      assertEquals(
          "SLICE-TO-OBJ-EX\nOBJ-TO-ALPHA-EX\n",
          baos.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    // Verify direct invoke rejects incompatible non-null return without ON EXCEPTION.
    String directCaller =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DIRECT-RET-ERR.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X PIC X(4).
        PROCEDURE DIVISION.
            CALL "RET-OBJ" RETURNING WS-X.
            STOP RUN.
        """;
    List<GeneratedJava> directUnits = new ArrayList<>();
    Path directDir =
        compileUnitIsolated("direct_ret_err.cbl", directCaller, List.of(), directUnits);
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {directDir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      CblSubprogram retObj =
          new CblSubprogram() {
            @Override
            public String programId() {
              return "RET-OBJ";
            }

            @Override
            public Object invoke(CblArg[] args, boolean hasReturning) {
              return Integer.valueOf(99);
            }
          };
      CblRuntimeContext ctx =
          CblRuntimeContext.builder().registerProgram("RET-OBJ", retObj).build();
      Class<?> cls = Class.forName(directUnits.getFirst().className(), true, loader);
      Object inst = cls.getConstructor(CblRuntimeContext.class).newInstance(ctx);
      InvocationTargetException ite =
          assertThrows(InvocationTargetException.class, () -> cls.getMethod("run").invoke(inst));
      assertInstanceOf(CblLinkageException.class, ite.getCause());
    }
  }

  @Test
  void crossDynamicRootOdoInitializesAncestorGroupValueFirst() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CROSS-ODO-INIT.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REC1.
           05 TBL1 OCCURS 0 TO 5 DEPENDING ON CNT2 PIC X(2) VALUE "AB".
           05 TAIL1 PIC X(4) VALUE "TAIL".
        01 REC2.
           05 HDR VALUE "02".
              10 CNT2 PIC 99.
           05 TBL2 OCCURS 0 TO 5 DEPENDING ON CNT2 PIC X(2).
        PROCEDURE DIVISION.
            DISPLAY CNT2 "|" TBL1(1) "|" TBL1(2) "|[" TAIL1 "]".
            STOP RUN.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("cross_odo_init.cbl", cobol, List.of(), units);
    assertEquals(
        "02|AB|AB|[TAIL]\n", runCompiledUnit(dir, units.getFirst().className(), List.of()));
  }

  @Test
  void recordViewFlattensFillerGroupsEmitsGroupConditionsAndOmitsDeadCheckIndex() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIEW-FIX-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-CNT PIC 9.
        01 LK-REC.
           88 REC-READY VALUE "02AABBOKAY".
           05 CNT PIC 9(2).
           05 ITEMS PIC X(2) OCCURS 0 TO 5 DEPENDING ON CNT.
           05 FILLER.
              10 STATUS-GRP.
                 88 STATUS-OK VALUE "OKAY".
                 15 ST-A PIC X(2).
                 15 ST-B PIC X(2).
        01 LK-EXT-REC.
           05 EXT-ROW OCCURS 2 TIMES.
              10 EXT-CELL PIC X(2) OCCURS 0 TO 3 DEPENDING ON LK-EXT-CNT.
        PROCEDURE DIVISION USING LK-EXT-CNT LK-REC LK-EXT-REC.
            GOBACK.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("view_fix_sub.cbl", cobol, List.of(), units);
    String src = units.getFirst().sourceCode();
    // LkExtRecView only has an external-ODO indexed child, so it must not emit dead checkIndex.
    int extIdx = src.indexOf("public static final class LkExtRecView");
    assertTrue(extIdx >= 0);
    String extViewSection =
        src.substring(extIdx, src.indexOf("public static final class ExtRowView", extIdx));
    assertFalse(extViewSection.contains("private static int checkIndex("));

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      Class<?> viewCls = Class.forName("ViewFixSub$LkRecView", true, loader);
      Object view = viewCls.getConstructor().newInstance();
      viewCls.getMethod("setCnt", long.class).invoke(view, 2L);
      viewCls.getMethod("setItems", int.class, String.class).invoke(view, 1, "AA");
      viewCls.getMethod("setItems", int.class, String.class).invoke(view, 2, "BB");
      Object statusGrp = viewCls.getMethod("getStatusGrp").invoke(view);
      Class<?> statusCls = statusGrp.getClass();
      assertFalse((boolean) statusCls.getMethod("isStatusOk").invoke(statusGrp));
      statusCls.getMethod("setStatusOk").invoke(statusGrp);
      assertTrue((boolean) statusCls.getMethod("isStatusOk").invoke(statusGrp));
      assertEquals("OK", statusCls.getMethod("getStA").invoke(statusGrp));
      assertEquals("AY", statusCls.getMethod("getStB").invoke(statusGrp));
      assertTrue((boolean) viewCls.getMethod("isRecReady").invoke(view));
    }
  }

  @Test
  void callReturningMinimalSubprogramInvokeArityAndWiderLinkageRedefines() throws Exception {
    String separateSubs =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIN-SUB.
        PROCEDURE DIVISION.
            MOVE 42 TO RETURN-CODE.
            GOBACK.
        END PROGRAM MIN-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-NORET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-IN PIC S9(9) COMP-5.
        PROCEDURE DIVISION USING BY VALUE LK-IN.
            COMPUTE RETURN-CODE = LK-IN + 72.
            GOBACK.
        END PROGRAM SUB-NORET.
        """;
    List<GeneratedJava> subUnits = new ArrayList<>();
    Path subDir = compileUnitIsolated("separate_subs.cbl", separateSubs, List.of(), subUnits);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CALL-RET-ARITY.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RC      PIC S9(9) COMP-5 VALUE 0.
        01 WS-A       PIC X(4) VALUE "AAAA".
        01 WS-B       PIC X(4) VALUE "BBBB".
        01 WS-DYN     PIC X(16).
        PROCEDURE DIVISION.
            CALL "MIN-SUB" RETURNING WS-RC.
            DISPLAY "MIN=" WS-RC.
            CALL "SUB-NORET" USING BY VALUE 5 RETURNING WS-RC.
            DISPLAY "NORET=" WS-RC.
            MOVE "SUB-WITH-RET" TO WS-DYN.
            CALL WS-DYN USING WS-A WS-B
                ON EXCEPTION DISPLAY "EXTRA-NO-RET-EX"
                NOT ON EXCEPTION DISPLAY "EXTRA-NO-RET-OK"
            END-CALL.
            MOVE "SUB-OBJ-RET" TO WS-DYN.
            CALL WS-DYN USING WS-A WS-B
                ON EXCEPTION DISPLAY "OBJ-EXTRA-EX"
                NOT ON EXCEPTION DISPLAY "OBJ-EXTRA-OK"
            END-CALL.
            MOVE "SUB-WIDE-REDEF" TO WS-DYN.
            CALL WS-DYN USING WS-A
                ON EXCEPTION DISPLAY "WIDE-REDEF-EX"
                NOT ON EXCEPTION DISPLAY "WIDE-REDEF-OK"
            END-CALL.
            MOVE 0 TO RETURN-CODE.
            STOP RUN.
        END PROGRAM CALL-RET-ARITY.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-WITH-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        01 LK-R PIC X(4).
        PROCEDURE DIVISION USING LK-A RETURNING LK-R.
            MOVE LK-A TO LK-R.
            GOBACK.
        END PROGRAM SUB-WITH-RET.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-OBJ-RET.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-A PIC X(4).
        01 LK-O USAGE OBJECT REFERENCE.
        PROCEDURE DIVISION USING LK-A RETURNING LK-O.
            SET LK-O TO NULL.
            GOBACK.
        END PROGRAM SUB-OBJ-RET.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SUB-WIDE-REDEF.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-SHORT PIC X(4).
        01 LK-WIDE REDEFINES LK-SHORT PIC X(10).
        PROCEDURE DIVISION USING LK-SHORT.
            DISPLAY LK-WIDE.
            GOBACK.
        END PROGRAM SUB-WIDE-REDEF.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("call_ret_arity.cbl", cobol, List.of(subDir), units);
    assertEquals(
        String.join(
                "\n",
                "MIN=000000042",
                "NORET=000000077",
                "EXTRA-NO-RET-EX",
                "OBJ-EXTRA-EX",
                "WIDE-REDEF-EX")
            + "\n",
        runCompiledUnit(dir, units.getFirst().className(), List.of(subDir)));
  }

  @Test
  void recursiveGenericLocalStorageAndReturningCompileUnderXlintAllWerror() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-RAW-MAIN IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JList IS "java.util.List".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-LIST USAGE OBJECT REFERENCE JList.
        LINKAGE SECTION.
        01 LK-RET USAGE OBJECT REFERENCE JList.
        PROCEDURE DIVISION RETURNING LK-RET.
            SET LS-LIST TO NULL.
            SET LK-RET TO LS-LIST.
            CALL "REC-RAW-CHILD".
            GOBACK.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-RAW-CHILD IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JList IS "java.util.List".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-NESTED-LIST USAGE OBJECT REFERENCE JList.
        PROCEDURE DIVISION.
            SET LS-NESTED-LIST TO NULL.
            GOBACK.
        END PROGRAM REC-RAW-CHILD.
        END PROGRAM REC-RAW-MAIN.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("rec_raw.cbl", cobol, List.of(), units);
    assertTrue(units.getFirst().sourceCode().contains("@SuppressWarnings({\"rawtypes\""));
    assertEquals("", runCompiledUnit(dir, units.getFirst().className(), List.of()));
  }

  @Test
  void recordViewAvoidsUnnamedPackageInteropShadowingAndCaseInsensitiveCollisions()
      throws Exception {
    Path helperDir = Files.createTempDirectory(tempDir, "unnamed-helper-");
    Path helperFile = helperDir.resolve("HelperView.java");
    Files.writeString(
        helperFile,
        """
        public class HelperView {
          public static String tag() {
            return "EXT-HELPER";
          }
        }
        """,
        StandardCharsets.UTF_8);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertEquals(
        0, compiler.run(null, null, null, "-d", helperDir.toString(), helperFile.toString()));

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. UNNAMED-VIEW-HOST.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HelperView IS "HelperView".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-H USAGE OBJECT REFERENCE HelperView.
        01 WS-OUT PIC X(10).
        LINKAGE SECTION.
        01 HELPER.
           05 H-VAL PIC X(4).
        01 PAY-REQ.
           05 PR-A PIC X(2).
        01 PAYREQ.
           05 PR-B PIC X(2).
        PROCEDURE DIVISION USING HELPER PAY-REQ PAYREQ.
            INVOKE HelperView "tag" RETURNING WS-OUT.
            DISPLAY WS-OUT.
            GOBACK.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("unnamed_view.cbl", cobol, List.of(helperDir), units);
    String src = units.getFirst().sourceCode();
    assertTrue(src.contains("public static final class HelperView2"));
    assertTrue(src.contains("public static final class PayReqView"));
    assertTrue(src.contains("public static final class PayreqView2"));
    assertEquals(
        "EXT-HELPER\n", runCompiledUnit(dir, units.getFirst().className(), List.of(helperDir)));
  }

  @Test
  void globalAndRecursiveWsObjectRefPreserveLiveAliasingAcrossByReferenceCalls() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. GLOBAL-OBJ-ALIAS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JStr IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 G-OBJ IS GLOBAL USAGE OBJECT REFERENCE JStr.
        01 WS-TXT PIC X(16).
        PROCEDURE DIVISION.
            INVOKE JStr "valueOf" USING BY VALUE "init" RETURNING G-OBJ.
            CALL "NEST-ALIAS" USING BY REFERENCE G-OBJ.
            INVOKE G-OBJ "toString" RETURNING WS-TXT.
            DISPLAY "AFTER-GLOBAL=" WS-TXT.
            CALL "REC-OBJ-ALIAS" USING BY VALUE 1 BY REFERENCE OMITTED.
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NEST-ALIAS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JStr IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-TMP PIC X(16).
        LINKAGE SECTION.
        01 LK-OBJ USAGE OBJECT REFERENCE JStr.
        PROCEDURE DIVISION USING BY REFERENCE LK-OBJ.
            INVOKE JStr "valueOf" USING BY VALUE "from-global" RETURNING G-OBJ.
            INVOKE LK-OBJ "toString" RETURNING WS-TMP.
            DISPLAY "IN-NEST=" WS-TMP.
            GOBACK.
        END PROGRAM NEST-ALIAS.
        END PROGRAM GLOBAL-OBJ-ALIAS.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-OBJ-ALIAS IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JStr IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE JStr.
        01 WS-OUT PIC X(16).
        LINKAGE SECTION.
        01 LK-DEPTH PIC 9.
        01 LK-OBJ USAGE OBJECT REFERENCE JStr.
        PROCEDURE DIVISION USING BY VALUE LK-DEPTH BY REFERENCE LK-OBJ.
            IF LK-DEPTH = 1
                INVOKE JStr "valueOf" USING BY VALUE "outer" RETURNING WS-OBJ
                CALL "REC-OBJ-ALIAS" USING BY VALUE 2 BY REFERENCE WS-OBJ
                INVOKE WS-OBJ "toString" RETURNING WS-OUT
                DISPLAY "AFTER-REC=" WS-OUT
            ELSE
                INVOKE JStr "valueOf" USING BY VALUE "inner" RETURNING WS-OBJ
                INVOKE LK-OBJ "toString" RETURNING WS-OUT
                DISPLAY "IN-REC=" WS-OUT
            END-IF.
            GOBACK.
        END PROGRAM REC-OBJ-ALIAS.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("obj_alias.cbl", cobol, List.of(), units);
    assertEquals(
        String.join(
                "\n",
                "IN-NEST=from-global     ",
                "AFTER-GLOBAL=from-global     ",
                "IN-REC=inner           ",
                "AFTER-REC=inner           ")
            + "\n",
        runCompiledUnit(dir, units.getFirst().className(), List.of()));
  }

  @Test
  void callByValueFigurativesAndNestedOdoRecordViewConditionHelpers() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-AND-VIEW.
        DATA DIVISION.
        PROCEDURE DIVISION.
            CALL "FIG-SUB" USING BY VALUE HIGH-VALUES
                                 BY VALUE ALL "AB"
                                 BY VALUE ZEROS
                                 BY VALUE ZEROS.
            CALL "FIG-NUM-ONLY" USING BY VALUE SPACES
                ON EXCEPTION DISPLAY "SPACES-NUM-EX"
                NOT ON EXCEPTION DISPLAY "SPACES-NUM-OK"
            END-CALL.
            STOP RUN.
        END PROGRAM FIG-AND-VIEW.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-HI   PIC X(4).
        01 LK-ALL  PIC X(5).
        01 LK-ZSTR PIC X(4).
        01 LK-ZNUM PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-HI
                                 BY VALUE LK-ALL
                                 BY VALUE LK-ZSTR
                                 BY VALUE LK-ZNUM.
            IF LK-HI = HIGH-VALUES
                DISPLAY "HI=OK"
            ELSE
                DISPLAY "HI=BAD"
            END-IF.
            DISPLAY "ALL=[" LK-ALL "] ZSTR=[" LK-ZSTR "] ZNUM=" LK-ZNUM.
            GOBACK.
        END PROGRAM FIG-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIG-NUM-ONLY.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-N PIC 9(4).
        PROCEDURE DIVISION USING BY VALUE LK-N.
            GOBACK.
        END PROGRAM FIG-NUM-ONLY.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NESTED-ODO-VIEW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS REV-A.
        SPECIAL-NAMES.
            ALPHABET REV-A IS "Z" THRU "A".
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-EXT-CNT PIC 9.
        01 LK-REQ.
           05 LK-HDR PIC X(2).
           05 LK-SUB.
              88 SUB-BLANK VALUE SPACES.
              10 LK-N PIC 9.
              10 LK-T OCCURS 0 TO 3 DEPENDING ON LK-N PIC X(2).
           05 LK-WIDE PIC X(200).
              88 WIDE-BLANK VALUE SPACES.
              88 WIDE-RANGE VALUE "Z" THRU "A".
        01 LK-EXT-REC.
           05 LK-EXT-TBL PIC X(2) OCCURS 0 TO 2 DEPENDING ON LK-EXT-CNT.
           05 LK-EXT-TAIL PIC X(2).
              88 TAIL-OK VALUE "OK".
        01 LK-TRAIL-REQ.
           05 LK-HDR2 PIC X(2).
           05 LK-TAIL-SUB.
              88 TAIL-SUB-BLANK VALUE SPACES.
              10 LK-N2 PIC 9.
              10 LK-T2 OCCURS 0 TO 3 DEPENDING ON LK-N2 PIC X(2).
        PROCEDURE DIVISION USING LK-EXT-CNT LK-REQ LK-EXT-REC LK-TRAIL-REQ.
            GOBACK.
        END PROGRAM NESTED-ODO-VIEW.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("fig_and_view.cbl", cobol, List.of(), units);
    assertEquals(
        String.join("\n", "HI=OK", "ALL=[ABABA] ZSTR=[0000] ZNUM=0000", "SPACES-NUM-EX") + "\n",
        runCompiledUnit(dir, units.getFirst().className(), List.of()));

    String viewSrc = units.get(3).sourceCode();
    assertTrue(viewSrc.contains("\" \".repeat(200)"));
    assertTrue(viewSrc.contains("private CblCollation _collation()"));

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      Class<?> reqCls = Class.forName("NestedOdoView$LkReqView", true, loader);
      Object req = reqCls.getConstructor().newInstance();
      Object sub = reqCls.getMethod("getLkSub").invoke(req);
      Class<?> subCls = sub.getClass();
      subCls.getMethod("setLkN", long.class).invoke(sub, 3L);
      subCls.getMethod("setLkT", int.class, String.class).invoke(sub, 1, "XX");
      subCls.getMethod("setLkT", int.class, String.class).invoke(sub, 2, "YY");
      subCls.getMethod("setLkT", int.class, String.class).invoke(sub, 3, "ZZ");
      subCls.getMethod("setLkN", long.class).invoke(sub, 0L);
      // LK-SUB is followed by nonsubordinate sibling LK-WIDE, so IBM 6.4 uses actual length (1)
      // when LK-N = 0 and must not overwrite LK-WIDE starting at byte 3.
      subCls.getMethod("setSubBlank").invoke(sub);
      byte[] raw = (byte[]) reqCls.getMethod("bytes").invoke(req);
      assertEquals(" XXYYZZ", new String(raw, 2, 7, StandardCharsets.ISO_8859_1));

      Class<?> trailCls = Class.forName("NestedOdoView$LkTrailReqView", true, loader);
      Object trail = trailCls.getConstructor().newInstance();
      Object tailSub = trailCls.getMethod("getLkTailSub").invoke(trail);
      Class<?> tailSubCls = tailSub.getClass();
      tailSubCls.getMethod("setLkN2", long.class).invoke(tailSub, 3L);
      tailSubCls.getMethod("setLkT2", int.class, String.class).invoke(tailSub, 1, "XX");
      tailSubCls.getMethod("setLkT2", int.class, String.class).invoke(tailSub, 2, "YY");
      tailSubCls.getMethod("setLkT2", int.class, String.class).invoke(tailSub, 3, "ZZ");
      tailSubCls.getMethod("setLkN2", long.class).invoke(tailSub, 0L);
      // LK-TAIL-SUB has no following nonsubordinate sibling, so setTailSubBlank() clears full 7B.
      tailSubCls.getMethod("setTailSubBlank").invoke(tailSub);
      byte[] trailRaw = (byte[]) trailCls.getMethod("bytes").invoke(trail);
      assertEquals("       ", new String(trailRaw, 2, 7, StandardCharsets.ISO_8859_1));

      Class<?> extCls = Class.forName("NestedOdoView$LkExtRecView", true, loader);
      Object ext = extCls.getConstructor().newInstance();
      InvocationTargetException isEx =
          assertThrows(
              InvocationTargetException.class, () -> extCls.getMethod("isTailOk").invoke(ext));
      assertInstanceOf(UnsupportedOperationException.class, isEx.getCause());
      InvocationTargetException setEx =
          assertThrows(
              InvocationTargetException.class, () -> extCls.getMethod("setTailOk").invoke(ext));
      assertInstanceOf(UnsupportedOperationException.class, setEx.getCause());
    }
  }

  @Test
  void siblingFollowedComplexOdoCallByRefReturningAndViewSlice() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-CALL-MAIN.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-HDR PIC X(2) VALUE "HD".
           05 WS-SUB.
              10 WS-N PIC 9 VALUE 2.
              10 WS-T OCCURS 0 TO 4 DEPENDING ON WS-N PIC X(2).
           05 WS-SIB PIC X(4).
        01 WS-RET-REC.
           05 WS-RHDR PIC X(2) VALUE "RH".
           05 WS-RSUB.
              10 WS-RN PIC 9 VALUE 2.
              10 WS-RT OCCURS 0 TO 4 DEPENDING ON WS-RN PIC X(2).
           05 WS-RSIB PIC X(4).
        PROCEDURE DIVISION.
            MOVE "AA" TO WS-T(1).
            MOVE "BB" TO WS-T(2).
            MOVE "KEEP" TO WS-SIB.
            CALL "ODO-REF-SUB" USING BY REFERENCE WS-SUB.
            DISPLAY "REF=" WS-N ":" WS-T(1) ":" WS-T(2) ":" WS-SIB.
            MOVE "11" TO WS-RT(1).
            MOVE "22" TO WS-RT(2).
            MOVE "SAFE" TO WS-RSIB.
            CALL "ODO-RET-SUB" RETURNING WS-RSUB.
            DISPLAY "RET=" WS-RN ":" WS-RT(1) ":" WS-RT(2) ":" WS-RSIB.
            STOP RUN.
        END PROGRAM ODO-CALL-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-REF-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-SUB.
           05 LK-N PIC 9.
           05 LK-T OCCURS 0 TO 4 DEPENDING ON LK-N PIC X(2).
        PROCEDURE DIVISION USING BY REFERENCE LK-SUB.
            MOVE "XX" TO LK-T(1).
            MOVE "YY" TO LK-T(2).
            GOBACK.
        END PROGRAM ODO-REF-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-RET-SUB.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-OUT.
           05 LK-ON PIC 9.
           05 LK-OT OCCURS 0 TO 4 DEPENDING ON LK-ON PIC X(2).
        PROCEDURE DIVISION RETURNING LK-OUT.
            MOVE "P1" TO LK-OT(1).
            MOVE "Q2" TO LK-OT(2).
            GOBACK.
        END PROGRAM ODO-RET-SUB.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-VIEW-HOST.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-HOST.
           05 LK-HH PIC X(2).
           05 LK-HSUB.
              10 LK-HN PIC 9.
              10 LK-HT OCCURS 0 TO 4 DEPENDING ON LK-HN PIC X(2).
           05 LK-HSIB PIC X(4).
        PROCEDURE DIVISION USING LK-HOST.
            GOBACK.
        END PROGRAM ODO-VIEW-HOST.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("odo_call_ref_ret.cbl", cobol, List.of(), units);
    assertEquals(
        "REF=2:XX:YY:KEEP\nRET=2:P1:Q2:SAFE\n",
        runCompiledUnit(dir, units.getFirst().className(), List.of()));

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      Class<?> hostCls = Class.forName("OdoViewHost$LkHostView", true, loader);
      Object host = hostCls.getConstructor().newInstance();
      Object hsub = hostCls.getMethod("getLkHsub").invoke(host);
      Class<?> hsubCls = hsub.getClass();
      hsubCls.getMethod("setLkHn", long.class).invoke(hsub, 2L);
      hsubCls.getMethod("setLkHt", int.class, String.class).invoke(hsub, 1, "M1");
      hsubCls.getMethod("setLkHt", int.class, String.class).invoke(hsub, 2, "M2");
      hostCls.getMethod("setLkHsib", String.class).invoke(host, "TAIL");

      CblSlice subSlice = (CblSlice) hsubCls.getMethod("slice").invoke(hsub);
      assertEquals(5, subSlice.length());

      CblSubprogram refSub =
          (CblSubprogram) Class.forName("OdoRefSub", true, loader).getConstructor().newInstance();
      refSub.invoke(new CblArg[] {CblArg.byReference(subSlice)}, false);
      assertEquals("XX", hsubCls.getMethod("getLkHt", int.class).invoke(hsub, 1));
      assertEquals("YY", hsubCls.getMethod("getLkHt", int.class).invoke(hsub, 2));
      assertEquals("TAIL", hostCls.getMethod("getLkHsib").invoke(host));

      // Undersized active slice (count=3 needs 7 bytes, passed 3) must throw CblLinkageException.
      byte[] undersized = "312".getBytes(StandardCharsets.ISO_8859_1);
      assertThrows(
          CblLinkageException.class,
          () ->
              refSub.invoke(
                  new CblArg[] {CblArg.byReference(new CblSlice(undersized, 0, 3))}, false));
      CblSubprogram retSub =
          (CblSubprogram) Class.forName("OdoRetSub", true, loader).getConstructor().newInstance();
      assertThrows(
          CblLinkageException.class,
          () ->
              retSub.invoke(
                  new CblArg[] {CblArg.byReference(new CblSlice(new byte[0], 0, 0))}, true));
    }
  }

  @Test
  void recursiveProgramKeepsExceptionObjectActivationLocalInFrame() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-EX-MAIN.
        PROCEDURE DIVISION.
            CALL "REC-EX-SUB" USING BY VALUE 2.
            STOP RUN.
        END PROGRAM REC-EX-MAIN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REC-EX-SUB IS RECURSIVE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JInt IS "java.lang.Integer".
        DATA DIVISION.
        LOCAL-STORAGE SECTION.
        01 LS-NEXT PIC 9(2) VALUE 0.
        01 LS-MSG PIC X(40) VALUE SPACES.
        LINKAGE SECTION.
        01 LK-DEPTH PIC 9(2).
        PROCEDURE DIVISION USING BY VALUE LK-DEPTH.
            IF LK-DEPTH = 2
                INVOKE JInt "parseInt" USING BY VALUE "outer-bad"
                    ON EXCEPTION
                        CONTINUE
                END-INVOKE
                COMPUTE LS-NEXT = LK-DEPTH - 1
                CALL "REC-EX-SUB" USING BY VALUE LS-NEXT
                INVOKE EXCEPTION-OBJECT "getMessage" RETURNING LS-MSG
                DISPLAY "D2=" LS-MSG
            ELSE
                INVOKE JInt "parseInt" USING BY VALUE "inner-bad"
                    ON EXCEPTION
                        CONTINUE
                END-INVOKE
                INVOKE EXCEPTION-OBJECT "getMessage" RETURNING LS-MSG
                DISPLAY "D1=" LS-MSG
            END-IF.
            GOBACK.
        END PROGRAM REC-EX-SUB.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("rec_ex_frame.cbl", cobol, List.of(), units);
    String subSrc = units.get(1).sourceCode();
    assertFalse(subSrc.contains("private java.lang.Throwable _cblExceptionObject"));
    assertTrue(subSrc.contains("java.lang.Throwable _cblExceptionObject = null;"));
    assertTrue(subSrc.contains("_cblFrame.get()._cblExceptionObject"));

    String out = runCompiledUnit(dir, units.getFirst().className(), List.of());
    String[] lines = out.split("\n");
    assertEquals(2, lines.length);
    assertTrue(lines[0].startsWith("D1=") && lines[0].contains("inner-bad"), out);
    assertTrue(lines[1].startsWith("D2=") && lines[1].contains("outer-bad"), out);
  }

  @Test
  void validateOverriddenPackageRecursesIntoNestedPrograms() throws Exception {
    Path helperDir = Files.createTempDirectory(tempDir, "nested-pkg-");
    CompileResult helperRes =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "",
                    "NestedUnnamedHelper",
                    """
                    public class NestedUnnamedHelper {
                      public static String hi() {
                        return "HI";
                      }
                    }
                    """),
                new GeneratedJava(
                    "com.example",
                    "OuterHost",
                    """
                    package com.example;
                    public class OuterHost {
                      public static String ping() {
                        return "OK";
                      }
                    }
                    """)),
            helperDir,
            List.of());
    assertTrue(helperRes.success());

    String unnamedCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-UNNAMED.
        PROCEDURE DIVISION.
            CALL "INNER-USE".
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER-USE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JHelp IS "NestedUnnamedHelper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-R PIC X(4).
        PROCEDURE DIVISION.
            INVOKE JHelp "hi" RETURNING WS-R.
            GOBACK.
        END PROGRAM INNER-USE.
        END PROGRAM OUTER-UNNAMED.
        """;
    DiagnosticBag bag1 = new DiagnosticBag();
    PreprocessedSource pp1 =
        SourcePreprocessor.preprocess("nested_unnamed.cbl", unnamedCobol, SourceFormat.FREE, bag1);
    CompilationUnit cu1 = Parser.parseCompilationUnit(Lexer.tokenize(pp1, bag1), bag1);
    List<AnalyzedProgram> ap1 =
        SemanticAnalyzer.analyzePrograms(
            cu1.programs(), bag1, List.of(helperDir), "", ignored -> {}, 0);
    assertFalse(bag1.hasErrors(), () -> bag1.errors().toString());
    IllegalArgumentException unnamedEx =
        assertThrows(
            IllegalArgumentException.class,
            () -> JavaCodeGenerator.generate(ap1.getFirst(), "com.example"));
    assertTrue(unnamedEx.getMessage().contains("NestedUnnamedHelper"), unnamedEx.getMessage());

    String shadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OUTER-HOST.
        PROCEDURE DIVISION.
            CALL "INNER-SHADOW".
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INNER-SHADOW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JOuter IS "com.example.OuterHost".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-R PIC X(4).
        PROCEDURE DIVISION.
            INVOKE JOuter "ping" RETURNING WS-R.
            GOBACK.
        END PROGRAM INNER-SHADOW.
        END PROGRAM OUTER-HOST.
        """;
    DiagnosticBag bag2 = new DiagnosticBag();
    PreprocessedSource pp2 =
        SourcePreprocessor.preprocess("nested_shadow.cbl", shadowCobol, SourceFormat.FREE, bag2);
    CompilationUnit cu2 = Parser.parseCompilationUnit(Lexer.tokenize(pp2, bag2), bag2);
    List<AnalyzedProgram> ap2 =
        SemanticAnalyzer.analyzePrograms(
            cu2.programs(), bag2, List.of(helperDir), "", ignored -> {}, 0);
    assertFalse(bag2.hasErrors(), () -> bag2.errors().toString());
    IllegalArgumentException shadowEx =
        assertThrows(
            IllegalArgumentException.class,
            () -> JavaCodeGenerator.generate(ap2.getFirst(), "com.example"));
    assertTrue(
        shadowEx.getMessage().contains("collides with generated program class"),
        shadowEx.getMessage());
  }

  @Test
  void nestedDispatcherSubprogramWithInvokeEmitsNoUnusedControlFlowSignalImport() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DISP-HOST.
        PROCEDURE DIVISION.
            CALL "NEST-DISP".
            STOP RUN.
        IDENTIFICATION DIVISION.
        PROGRAM-ID. NEST-DISP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JStr IS "java.lang.String".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RES PIC X(4).
        PROCEDURE DIVISION.
        MAIN-P.
            GO TO STEP-2.
        STEP-1.
            MOVE "BAD " TO WS-RES.
        STEP-2.
            INVOKE JStr "valueOf" USING BY VALUE 42 RETURNING WS-RES.
            DISPLAY "RES=" WS-RES.
            GOBACK.
        END PROGRAM NEST-DISP.
        END PROGRAM DISP-HOST.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("nested_disp_invoke.cbl", cobol, List.of(), units);
    String src = units.getFirst().sourceCode();
    assertFalse(src.contains("import dev.cblang.runtime.data.CblControlFlowSignal;"), src);
    assertEquals("RES=42  \n", runCompiledUnit(dir, units.getFirst().className(), List.of()));
  }

  @Test
  void invokeReturningSnapshotsDynamicOdoTargetOffsetAndLengthBeforeCall() throws Exception {
    Path helperDir = Files.createTempDirectory(tempDir, "odo-inv-");
    CompileResult helperRes =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava(
                    "",
                    "OdoInvokeMutator",
                    """
                    import java.nio.charset.StandardCharsets;
                    public class OdoInvokeMutator {
                      public static byte[] resizeAndReturnGroup(byte[] rec) {
                        rec[0] = (byte) '3';
                        return "1XX".getBytes(StandardCharsets.ISO_8859_1);
                      }
                      public static String resizeAndReturnTail(byte[] rec) {
                        rec[0] = (byte) '3';
                        return "TAIL";
                      }
                    }
                    """)),
            helperDir,
            List.of());
    assertTrue(helperRes.success());

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ODO-INV-SNAP.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JMut IS "OdoInvokeMutator".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC1.
           05 WS-SUB1.
              10 WS-N1 PIC 9 VALUE 1.
              10 WS-T1 OCCURS 0 TO 3 DEPENDING ON WS-N1 PIC X(2).
           05 WS-SIB1 PIC X(4).
        01 WS-REC2.
           05 WS-N2 PIC 9 VALUE 1.
           05 WS-T2 OCCURS 0 TO 3 DEPENDING ON WS-N2 PIC X(2).
           05 WS-TAIL2 PIC X(4).
        PROCEDURE DIVISION.
            MOVE "AA" TO WS-T1(1).
            MOVE "KEEP" TO WS-SIB1.
            INVOKE JMut "resizeAndReturnGroup" USING BY REFERENCE WS-REC1 RETURNING WS-SUB1.
            DISPLAY "R1=" WS-N1 ":" WS-T1(1) ":" WS-SIB1.
            MOVE "11" TO WS-T2(1).
            MOVE "ORIG" TO WS-TAIL2.
            INVOKE JMut "resizeAndReturnTail" USING BY REFERENCE WS-REC2 RETURNING WS-TAIL2.
            MOVE 1 TO WS-N2.
            DISPLAY "R2=" WS-TAIL2.
            STOP RUN.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("odo_inv_snap.cbl", cobol, List.of(helperDir), units);
    assertEquals(
        "R1=1:XX:KEEP\nR2=TAIL\n",
        runCompiledUnit(dir, units.getFirst().className(), List.of(helperDir)));
  }

  @Test
  void recordViewFillerConditionHelpersAndLiveVariablyLocatedSubViews() throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VIEW-FILLER-LIVE.
        DATA DIVISION.
        LINKAGE SECTION.
        01 LK-REC.
           05 LK-N PIC 9.
           05 CODE-1 PIC X(1).
           05 FILLER PIC X(2).
              88 HDR-OK VALUE "OK".
              88 HDR-HI VALUE "HI" THRU "ZZ".
           05 FILLER PIC X(1).
              88 CODE1 VALUE "Y".
           05 FILLER.
              88 PAIR-BLANK VALUE SPACES.
              10 LK-P1 PIC X(2).
              10 LK-P2 PIC X(2).
           05 LK-FIXED.
              10 LK-FX PIC X(2).
           05 LK-ITEMS PIC X(2) OCCURS 0 TO 4 DEPENDING ON LK-N.
           05 LK-TAIL.
              88 TAIL-EMPTY VALUE SPACES.
              10 LK-TAIL-CODE PIC X(4).
              10 LK-INNER.
                 15 LK-IN-VAL PIC X(2).
           05 LK-ROW-TBL OCCURS 2 TIMES.
              10 LK-R-HDR PIC X(2).
              10 LK-R-CELLS PIC X(2) OCCURS 0 TO 3 DEPENDING ON LK-N.
        PROCEDURE DIVISION USING LK-REC.
            GOBACK.
        END PROGRAM VIEW-FILLER-LIVE.
        """;
    List<GeneratedJava> units = new ArrayList<>();
    Path dir = compileUnitIsolated("view_filler_live.cbl", cobol, List.of(), units);
    String src = units.getFirst().sourceCode();
    // Fixed sub-view stays zero-overhead; variably located sub-views compute _offset() lazily.
    int fixedIdx = src.indexOf("public static final class LkFixedView");
    int tailIdx = src.indexOf("public static final class LkTailView");
    assertTrue(fixedIdx > 0 && tailIdx > fixedIdx);
    String fixedBody = src.substring(fixedIdx, tailIdx);
    assertTrue(fixedBody.contains("private final int _offset;"));
    assertFalse(fixedBody.contains("private int _offset()"));
    assertTrue(src.substring(tailIdx).contains("private int _offset()"));

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {dir.toUri().toURL()}, JavaCodeGeneratorTest.class.getClassLoader())) {
      Class<?> recCls = Class.forName("ViewFillerLive$LkRecView", true, loader);
      Object rec = recCls.getConstructor().newInstance();

      // Elementary FILLER level-88s (single value + range THRU)
      assertEquals(Boolean.FALSE, recCls.getMethod("isHdrOk").invoke(rec));
      assertEquals(Boolean.FALSE, recCls.getMethod("isHdrHi").invoke(rec));
      recCls.getMethod("setHdrOk").invoke(rec);
      assertEquals(Boolean.TRUE, recCls.getMethod("isHdrOk").invoke(rec));
      assertEquals(Boolean.TRUE, recCls.getMethod("isHdrHi").invoke(rec));
      assertThrows(NoSuchMethodException.class, () -> recCls.getMethod("setHdrHi"));

      // Elementary FILLER level-88 collision disambiguated against sibling CODE-1 setter
      recCls.getMethod("setCode1", String.class).invoke(rec, "A");
      assertEquals(Boolean.FALSE, recCls.getMethod("isCode1").invoke(rec));
      recCls.getMethod("setCode12").invoke(rec);
      assertEquals(Boolean.TRUE, recCls.getMethod("isCode1").invoke(rec));
      assertEquals("A", recCls.getMethod("getCode1").invoke(rec));

      // Flattened FILLER group level-88
      assertEquals(Boolean.TRUE, recCls.getMethod("isPairBlank").invoke(rec));
      recCls.getMethod("setLkP1", String.class).invoke(rec, "AB");
      assertEquals(Boolean.FALSE, recCls.getMethod("isPairBlank").invoke(rec));
      recCls.getMethod("setPairBlank").invoke(rec);
      assertEquals(Boolean.TRUE, recCls.getMethod("isPairBlank").invoke(rec));
      assertEquals("  ", recCls.getMethod("getLkP1").invoke(rec));

      // Live variably located sub-view + nested sub-view + slice() across ODO resizes
      recCls.getMethod("setLkN", long.class).invoke(rec, 0L);
      Object tail = recCls.getMethod("getLkTail").invoke(rec);
      Class<?> tailCls = tail.getClass();
      Object inner = tailCls.getMethod("getLkInner").invoke(tail);
      Class<?> innerCls = inner.getClass();

      tailCls.getMethod("setLkTailCode", String.class).invoke(tail, "ZERO");
      innerCls.getMethod("setLkInVal", String.class).invoke(inner, "Z0");
      assertEquals(11, ((CblSlice) tailCls.getMethod("slice").invoke(tail)).offset());
      assertEquals(15, ((CblSlice) innerCls.getMethod("slice").invoke(inner)).offset());

      recCls.getMethod("setLkN", long.class).invoke(rec, 3L);
      tailCls.getMethod("setLkTailCode", String.class).invoke(tail, "THR3");
      innerCls.getMethod("setLkInVal", String.class).invoke(inner, "I3");
      assertEquals(17, ((CblSlice) tailCls.getMethod("slice").invoke(tail)).offset());
      assertEquals(21, ((CblSlice) innerCls.getMethod("slice").invoke(inner)).offset());
      assertEquals("THR3", tailCls.getMethod("getLkTailCode").invoke(tail));
      assertEquals("I3", innerCls.getMethod("getLkInVal").invoke(inner));
      assertEquals(Boolean.FALSE, tailCls.getMethod("isTailEmpty").invoke(tail));
      tailCls.getMethod("setTailEmpty").invoke(tail);
      assertEquals(Boolean.TRUE, tailCls.getMethod("isTailEmpty").invoke(tail));

      // Switching LK-N back to 0 proves held sub-views wrote to live offsets without corrupting old
      // bytes.
      recCls.getMethod("setLkN", long.class).invoke(rec, 0L);
      assertEquals("ZERO", tailCls.getMethod("getLkTailCode").invoke(tail));
      assertEquals("Z0", innerCls.getMethod("getLkInVal").invoke(inner));

      // Variable-stride OCCURS sub-view updates offset live when root ODO counter changes.
      recCls.getMethod("setLkN", long.class).invoke(rec, 1L);
      Object row2 = recCls.getMethod("getLkRowTbl", int.class).invoke(rec, 2);
      Class<?> rowCls = row2.getClass();
      assertEquals(23, ((CblSlice) rowCls.getMethod("slice").invoke(row2)).offset());
      rowCls.getMethod("setLkRHdr", String.class).invoke(row2, "R1");

      recCls.getMethod("setLkN", long.class).invoke(rec, 3L);
      assertEquals(31, ((CblSlice) rowCls.getMethod("slice").invoke(row2)).offset());
      rowCls.getMethod("setLkRHdr", String.class).invoke(row2, "R3");
      assertEquals("R3", rowCls.getMethod("getLkRHdr").invoke(row2));

      recCls.getMethod("setLkN", long.class).invoke(rec, 1L);
      assertEquals("R1", rowCls.getMethod("getLkRHdr").invoke(row2));
    }
  }
}
