package dev.cblang.codegen;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.ast.InvokeStmt;
import dev.cblang.ast.Program;
import dev.cblang.cli.CliOptions;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.compiler.RunResult;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.parser.Parser;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaInteropCodegenTest {

  private static AnalyzedProgram analyzeFree(
      String cobol, List<Path> extraCp, DiagnosticBag diagnostics) {
    return analyzeFree(cobol, extraCp, "", diagnostics);
  }

  private static AnalyzedProgram analyzeFree(
      String cobol, List<Path> extraCp, String targetPackage, DiagnosticBag diagnostics) {
    PreprocessedSource pre =
        SourcePreprocessor.preprocess("test.cbl", cobol, SourceFormat.FREE, diagnostics);
    Program ast = Parser.parse(Lexer.tokenize(pre, diagnostics), diagnostics);
    if (diagnostics.hasErrors()) {
      return null;
    }
    return SemanticAnalyzer.analyze(ast, diagnostics, extraCp, targetPackage);
  }

  private static void compileStrictXlint(GeneratedJava gen, Path tempDir, List<Path> extraCp)
      throws IOException {
    Path javaFile = tempDir.resolve(gen.relativeJavaPath());
    Files.createDirectories(javaFile.getParent());
    Files.writeString(javaFile, gen.sourceCode(), StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler, "JDK compiler required");
    DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
    StringBuilder cp = new StringBuilder(RuntimeClasspath.runtimeEntry().toString());
    for (Path p : extraCp) {
      cp.append(File.pathSeparator).append(p.toAbsolutePath().normalize());
    }
    try (StandardJavaFileManager fm =
        compiler.getStandardFileManager(collector, null, StandardCharsets.UTF_8)) {
      List<String> opts =
          List.of(
              "-Xlint:all",
              "-Werror",
              "-encoding",
              "UTF-8",
              "-cp",
              cp.toString(),
              "-d",
              tempDir.toString());
      Boolean ok =
          compiler
              .getTask(
                  null,
                  fm,
                  collector,
                  opts,
                  null,
                  fm.getJavaFileObjectsFromPaths(List.of(javaFile)))
              .call();
      assertTrue(
          Boolean.TRUE.equals(ok),
          () ->
              "Strict -Xlint:all -Werror compilation failed:\n"
                  + collector.getDiagnostics()
                  + "\nSource:\n"
                  + gen.sourceCode());
    }
  }

  @Test
  void cliOptionsParsesPackageAndRepeatableClasspath() throws Exception {
    String cpArg = "a.jar" + File.pathSeparator + "b.jar";
    CliOptions build =
        CliOptions.parse(
            new String[] {
              "build", "--package", "com.acme.payroll", "-cp", cpArg, "--classpath=c.jar", "p.cbl"
            });
    assertEquals("com.acme.payroll", build.packageName());
    assertEquals(
        List.of(Path.of("a.jar"), Path.of("b.jar"), Path.of("c.jar")), build.classpathEntries());

    CliOptions run =
        CliOptions.parse(
            new String[] {"run", "--package=org.example.app", "--classpath", "lib.jar", "p.cbl"});
    assertEquals("org.example.app", run.packageName());
    assertEquals(List.of(Path.of("lib.jar")), run.classpathEntries());

    // Invalid package names rejected
    for (String bad : List.of("com..acme", ".com", "com.", "com.class.foo", "com.123", "_")) {
      assertThrows(
          CliOptions.ParseException.class,
          () -> CliOptions.parse(new String[] {"build", "--package", bad, "p.cbl"}),
          "Should reject package: " + bad);
    }
    CliOptions restrictedPkg =
        CliOptions.parse(new String[] {"build", "--package", "com.record.var.yield", "p.cbl"});
    assertEquals("com.record.var.yield", restrictedPkg.packageName());
    // Duplicate --package rejected
    assertThrows(
        CliOptions.ParseException.class,
        () ->
            CliOptions.parse(new String[] {"build", "--package", "a.b", "--package=c.d", "p.cbl"}));
    // Empty -cp rejected
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"build", "-cp", File.pathSeparator, "p.cbl"}));
    // classpath subcommand rejects --package
    assertThrows(
        CliOptions.ParseException.class,
        () -> CliOptions.parse(new String[] {"classpath", "--package", "a.b"}));
  }

  @Test
  void generatedJavaPackageAndInMemoryCompilation(@TempDir Path tempDir) throws Exception {
    GeneratedJava unnamed = new GeneratedJava("Hello", "public class Hello {}");
    assertEquals("", unnamed.packageName());
    assertEquals("Hello", unnamed.fqcn());
    assertEquals("Hello.java", unnamed.relativeJavaPath());

    GeneratedJava packaged =
        new GeneratedJava(
            "com.acme.app",
            "Hello",
            "package com.acme.app;\n"
                + "public class Hello { public static void main(String[] a) {"
                + " System.out.println(\"OK\"); } }\n");
    assertEquals("com.acme.app.Hello", packaged.fqcn());
    assertEquals("com/acme/app/Hello.java", packaged.relativeJavaPath());

    CompileResult cr = JavaSourceCompiler.compile(packaged, tempDir);
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    assertTrue(Files.exists(tempDir.resolve("com/acme/app/Hello.class")));

    RunResult rr = ProgramRunner.runCapturing(tempDir, packaged.fqcn());
    assertEquals(0, rr.exitCode());
    assertEquals("OK", rr.stdout().trim());

    // Invalid package rejected without creating outputDir
    Path badOut = tempDir.resolve("never-created");
    CompileResult bad =
        JavaSourceCompiler.compile(new GeneratedJava("com.class.bad", "Foo", ""), badOut);
    assertFalse(bad.success());
    assertFalse(Files.exists(badOut));
  }

  @Test
  void contextualKeywordsStillWorkAsUserDataItemNames() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CTX-NAMES.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 OBJECT PIC X(4) VALUE "OBJ1".
        01 REFERENCE PIC X(4) VALUE "REF1".
        01 CLASS PIC X(4) VALUE "CLS1".
        01 REPOSITORY PIC X(4) VALUE "REP1".
        01 USING PIC X(4) VALUE "USE1".
        01 RETURNING PIC X(4) VALUE "RET1".
        01 EXCEPTION PIC X(4) VALUE "EXC1".
        01 CONTENT PIC X(4) VALUE "CNT1".
        PROCEDURE DIVISION.
        DISPLAY OBJECT REFERENCE CLASS REPOSITORY USING RETURNING EXCEPTION CONTENT.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    assertNotNull(analyzed);
  }

  @Test
  void semanticValidationEnforcesObjectRefAndInvokeRules() {
    assertFalse(JavaTypeKind.OBJECT_REF.isNumeric());

    // Reject MOVE with OBJECT REFERENCE, ordering comparison <, BY REFERENCE literal, RETURNING on
    // void, and writing to EXCEPTION-OBJECT
    String badCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-OO.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSTR IS "java.lang.String"
            CLASS JSB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE JSB VALUE NULL.
        01 WS-X PIC X(10) VALUE "HELLO".
        01 WS-N PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
        MOVE WS-OBJ TO WS-X.
        IF WS-OBJ < NULL
            DISPLAY "BAD"
        END-IF.
        INVOKE JSB "NEW" RETURNING WS-OBJ.
        INVOKE WS-OBJ "append" USING BY REFERENCE "LIT".
        INVOKE WS-OBJ "setLength" USING 0 RETURNING WS-N.
        SET EXCEPTION-OBJECT TO NULL.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    analyzeFree(badCobol, List.of(), diag);
    assertTrue(diag.hasErrors());
    String allErrors = diag.all().toString();
    assertTrue(allErrors.contains("cannot be used in MOVE"), allErrors);
    assertTrue(allErrors.contains("only supports '=' and 'NOT ='"), allErrors);
    assertTrue(allErrors.contains("BY REFERENCE argument must be a mutable data item"), allErrors);
    assertTrue(allErrors.contains("void method"), allErrors);
    assertTrue(allErrors.contains("EXCEPTION-OBJECT is read-only"), allErrors);
  }

  @Test
  void codegenEmitsPackagedStrictXlintCleanInteropCode(@TempDir Path tempDir) throws IOException {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. INTEROP-UNIT.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JLIST IS "java.util.ArrayList"
            CLASS JINT IS "java.lang.Integer".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LIST USAGE OBJECT REFERENCE JLIST VALUE NULL.
        01 WS-ADDED PIC 9(1) VALUE 0.
        01 WS-PARSED PIC S9(9) VALUE 0.
        01 WS-MSG PIC X(40) VALUE SPACES.
        PROCEDURE DIVISION.
        INVOKE JLIST "NEW" RETURNING WS-LIST.
        IF WS-LIST NOT = NULL
            INVOKE WS-LIST "add" USING "HELLO" RETURNING WS-ADDED
        END-IF.
        INVOKE JINT "parseInt" USING "not-a-number" RETURNING WS-PARSED
            ON EXCEPTION
                INVOKE EXCEPTION-OBJECT "getMessage" RETURNING WS-MSG
                DISPLAY WS-MSG
            NOT ON EXCEPTION
                DISPLAY "OK"
        END-INVOKE.
        SET WS-LIST TO NULL.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed, "com.acme.interop");
    assertEquals("com.acme.interop", gen.packageName());
    assertEquals("com.acme.interop.InteropUnit", gen.fqcn());
    assertEquals("com/acme/interop/InteropUnit.java", gen.relativeJavaPath());
    assertTrue(gen.sourceCode().startsWith("package com.acme.interop;\n\n"));
    assertTrue(gen.sourceCode().contains("@SuppressWarnings({\"rawtypes\", \"unchecked\"})"));
    assertTrue(gen.sourceCode().contains("java.util.ArrayList"));
    assertFalse(gen.sourceCode().contains("import java.util.ArrayList;"));
    assertTrue(gen.sourceCode().contains("instanceof CblControlFlowSignal"));

    compileStrictXlint(gen, tempDir, List.of());
  }

  @Test
  void primitiveLongAndDoubleInvokeReturningCompilesUnderStrictXlint(@TempDir Path tempDir)
      throws IOException {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PRIM-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JLONG IS "java.lang.Long"
            CLASS JMATH IS "java.lang.Math".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-L  PIC S9(18) VALUE 0.
        01 WS-L5 PIC S9(18) COMP-5 VALUE 0.
        01 WS-D  PIC S9(9)V99 VALUE 0.
        01 WS-F1 COMP-1 VALUE 0.
        01 WS-F2 COMP-2 VALUE 0.
        01 WS-IX USAGE INDEX.
        01 WS-I  PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
        INVOKE JLONG "parseLong" USING "1234567890123" RETURNING WS-L.
        INVOKE JLONG "parseLong" USING "1234567890123" RETURNING WS-L5.
        INVOKE JLONG "parseLong" USING "42" RETURNING WS-D.
        INVOKE JLONG "parseLong" USING "42" RETURNING WS-F1.
        INVOKE JLONG "parseLong" USING "42" RETURNING WS-F2.
        INVOKE JLONG "parseLong" USING "7" RETURNING WS-IX.
        INVOKE JMATH "sqrt" USING WS-F2 RETURNING WS-F2.
        INVOKE JMATH "sqrt" USING WS-F2 RETURNING WS-F1.
        INVOKE JMATH "sqrt" USING WS-F2 RETURNING WS-D.
        INVOKE JMATH "sqrt" USING WS-F2 RETURNING WS-I.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed, "");
    compileStrictXlint(gen, tempDir, List.of());
  }

  @Test
  void invokeSelectsIntegerOverloadsByComp5NativeRange(@TempDir Path tempDir) throws IOException {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. COMP5-INVOKE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JMATH IS "java.lang.Math".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-UNSIGNED PIC 9(9) COMP-5 VALUE 4294967295.
        01 WS-SIGNED   PIC S9(9) COMP-5 VALUE -2147483647.
        01 WS-SMALL    PIC 9(4) COMP-5 VALUE 65535.
        01 WS-RESULT   PIC 9(10).
        PROCEDURE DIVISION.
        INVOKE JMATH "abs" USING WS-UNSIGNED RETURNING WS-RESULT.
        DISPLAY WS-RESULT.
        INVOKE JMATH "abs" USING WS-SIGNED RETURNING WS-RESULT.
        DISPLAY WS-RESULT.
        INVOKE JMATH "abs" USING WS-SMALL RETURNING WS-RESULT.
        DISPLAY WS-RESULT.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    compileStrictXlint(gen, tempDir, List.of());
    RunResult run = ProgramRunner.runCapturing(tempDir, gen.fqcn());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("4294967295\n2147483647\n0000065535\n", run.stdout().replace("\r\n", "\n"));

    List<String> parameterTypes =
        analyzed.ast().statements().stream()
            .filter(InvokeStmt.class::isInstance)
            .map(
                stmt -> analyzed.resolvedInvokes().get(stmt).args().getFirst().targetJavaTypeName())
            .toList();
    assertEquals(List.of("long", "int", "int"), parameterTypes);
  }

  @Test
  void invokeSelectsIntegerOverloadsByBufferedBinaryNativeRange(@TempDir Path tempDir)
      throws IOException {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BUF-BIN-INVOKE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JMATH IS "java.lang.Math".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP-U4.
           02 ORIG-U4 PIC 9(9) COMP-5 VALUE 4294967295.
        01 BUF-BIN  REDEFINES GRP-U4 PIC 9(9) BINARY.
        01 BUF-COMP REDEFINES GRP-U4 PIC 9(9) COMP.
        01 BUF-C4   REDEFINES GRP-U4 PIC 9(9) COMP-4.
        01 GRP-S4.
           02 ORIG-S4 PIC S9(9) COMP-5 VALUE -2147483647.
        01 BUF-S4   REDEFINES GRP-S4 PIC S9(9) BINARY.
        01 GRP-U2.
           02 ORIG-U2 PIC 9(4) COMP-5 VALUE 65535.
        01 BUF-U2   REDEFINES GRP-U2 PIC 9(4) BINARY.
        01 BUF-U2P5 REDEFINES GRP-U2 PIC 9(4)P(5) BINARY.
        01 BUF-U2P4 REDEFINES GRP-U2 PIC 9(4)P(4) BINARY.
        01 PLAIN-U4 PIC 9(9) BINARY VALUE 999999999.
        01 WS-RES   PIC 9(10).
        PROCEDURE DIVISION.
        INVOKE JMATH "abs" USING BUF-BIN RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-COMP RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-C4 RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-S4 RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-U2 RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-U2P5 RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING BUF-U2P4 RETURNING WS-RES.
        DISPLAY WS-RES.
        INVOKE JMATH "abs" USING PLAIN-U4 RETURNING WS-RES.
        DISPLAY WS-RES.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    compileStrictXlint(gen, tempDir, List.of());
    RunResult run = ProgramRunner.runCapturing(tempDir, gen.fqcn());
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals(
        String.join(
                "\n",
                "4294967295",
                "4294967295",
                "4294967295",
                "2147483647",
                "0000065535",
                "6553500000",
                "0655350000",
                "0999999999")
            + "\n",
        run.stdout().replace("\r\n", "\n"));

    List<String> parameterTypes =
        analyzed.ast().statements().stream()
            .filter(InvokeStmt.class::isInstance)
            .map(
                stmt -> analyzed.resolvedInvokes().get(stmt).args().getFirst().targetJavaTypeName())
            .toList();
    assertEquals(
        List.of("long", "long", "long", "int", "int", "long", "int", "int"), parameterTypes);
  }

  @Test
  void rejectsFloatingAndBigDecimalReturnIntoUsageIndex() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-IDX-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JFLT IS "java.lang.Float"
            CLASS JMATH IS "java.lang.Math"
            CLASS JDEC IS "java.math.BigDecimal".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-IX USAGE INDEX.
        01 WS-F2 COMP-2 VALUE 9.
        PROCEDURE DIVISION.
        INVOKE JFLT "parseFloat" USING "1.5" RETURNING WS-IX.
        INVOKE JMATH "sqrt" USING WS-F2 RETURNING WS-IX.
        INVOKE JDEC "valueOf" USING WS-F2 RETURNING WS-IX.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    analyzeFree(cobol, List.of(), diag);
    assertTrue(diag.hasErrors());
    assertEquals(3, diag.all().size(), () -> "Expected 3 errors, got: " + diag.all());
    for (var d : diag.all()) {
      assertTrue(d.message().contains("USAGE INDEX"), d.message());
    }
  }

  @Test
  void rejectsObjectRefAndExceptionObjectInWriteStatements() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-WRITES.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSB IS "java.lang.StringBuilder".
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT IN-FILE ASSIGN TO "in.dat"
                ORGANIZATION IS LINE SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD IN-FILE.
        01 IN-REC PIC X(20).
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE JSB VALUE NULL.
        01 WS-STR PIC X(20) VALUE "A,B".
        PROCEDURE DIVISION.
        ACCEPT WS-OBJ.
        ACCEPT EXCEPTION-OBJECT.
        INITIALIZE WS-OBJ.
        INITIALIZE EXCEPTION-OBJECT.
        UNSTRING WS-STR DELIMITED BY "," INTO WS-OBJ.
        UNSTRING WS-STR DELIMITED BY "," INTO EXCEPTION-OBJECT.
        READ IN-FILE INTO WS-OBJ.
        READ IN-FILE INTO EXCEPTION-OBJECT.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    analyzeFree(cobol, List.of(), diag);
    assertTrue(diag.hasErrors());
    String allErrors = diag.all().toString();
    assertTrue(allErrors.contains("cannot be used in ACCEPT"), allErrors);
    assertTrue(allErrors.contains("cannot be used in INITIALIZE"), allErrors);
    assertTrue(allErrors.contains("cannot be used in UNSTRING INTO"), allErrors);
    assertTrue(allErrors.contains("cannot be used in READ INTO"), allErrors);
    long readOnlyCount =
        diag.all().stream()
            .filter(d -> d.message().contains("EXCEPTION-OBJECT is read-only"))
            .count();
    assertEquals(4, readOnlyCount, () -> "Expected 4 read-only diagnostics, got: " + diag.all());
  }

  @Test
  void rejectsNullFigurativeAndObjectRefInDisplayStringUnstringInspectEvaluate() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-NULL-OPS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE JSB VALUE NULL.
        01 WS-IN  PIC X(10) VALUE "ABC".
        01 WS-OUT PIC X(10) VALUE SPACES.
        01 WS-CNT PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
        DISPLAY NULL.
        STRING NULL DELIMITED BY SIZE INTO WS-OUT.
        UNSTRING WS-IN DELIMITED BY NULL INTO WS-OUT.
        INSPECT WS-IN TALLYING WS-CNT FOR ALL NULL.
        INSPECT WS-IN REPLACING ALL "A" BY NULL.
        INSPECT WS-IN CONVERTING "A" TO NULL.
        EVALUATE WS-OBJ
            WHEN NULL
                DISPLAY "X"
        END-EVALUATE.
        EVALUATE WS-IN
            WHEN NULL
                DISPLAY "Y"
        END-EVALUATE.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    analyzeFree(cobol, List.of(), diag);
    assertTrue(diag.hasErrors());
    String allErrors = diag.all().toString();
    assertTrue(allErrors.contains("NULL cannot be used in DISPLAY"), allErrors);
    assertTrue(allErrors.contains("NULL cannot be used in STRING"), allErrors);
    assertTrue(allErrors.contains("NULL cannot be used in UNSTRING"), allErrors);
    assertTrue(allErrors.contains("NULL cannot be used in INSPECT"), allErrors);
    assertTrue(
        allErrors.contains("OBJECT REFERENCE or NULL cannot be used as an EVALUATE subject"),
        allErrors);
    assertTrue(
        allErrors.contains("OBJECT REFERENCE or NULL cannot be used in EVALUATE WHEN"), allErrors);
  }

  @Test
  void rejectsNullAndObjectRefInInitializeReplacingFunctionAndAcceptEnvironment() {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-NULL-GUARDS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OBJ USAGE OBJECT REFERENCE JSB VALUE NULL.
        01 WS-SRC PIC X(10) VALUE "ABC".
        01 WS-OUT PIC X(10) VALUE SPACES.
        01 WS-LEN PIC 9(4) VALUE 0.
        PROCEDURE DIVISION.
        INITIALIZE WS-SRC REPLACING ALPHANUMERIC DATA BY NULL.
        INITIALIZE WS-SRC REPLACING ALPHANUMERIC DATA BY WS-OBJ.
        MOVE FUNCTION TRIM(NULL) TO WS-OUT.
        MOVE FUNCTION LENGTH(NULL) TO WS-LEN.
        MOVE FUNCTION UPPER-CASE(WS-OBJ) TO WS-OUT.
        ACCEPT WS-OUT FROM ENVIRONMENT NULL.
        ACCEPT WS-OUT FROM ENVIRONMENT WS-OBJ.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    analyzeFree(cobol, List.of(), diag);
    assertTrue(diag.hasErrors());
    assertEquals(7, diag.all().size(), () -> "Expected 7 errors, got: " + diag.all());
    String allErrors = diag.all().toString();
    assertTrue(
        allErrors.contains("Figurative constant NULL cannot be used in INITIALIZE REPLACING"),
        allErrors);
    assertTrue(
        allErrors.contains("OBJECT REFERENCE item 'WS-OBJ' cannot be used in INITIALIZE REPLACING"),
        allErrors);
    assertTrue(
        allErrors.contains(
            "Figurative constant NULL cannot be passed as an argument to FUNCTION TRIM"),
        allErrors);
    assertTrue(
        allErrors.contains(
            "Figurative constant NULL cannot be passed as an argument to FUNCTION LENGTH"),
        allErrors);
    assertTrue(
        allErrors.contains(
            "OBJECT REFERENCE cannot be passed as an argument to FUNCTION UPPER-CASE"),
        allErrors);
    long acceptEnvErrors =
        diag.all().stream()
            .filter(d ->
                d.message()
                    .contains(
                        "ACCEPT FROM ENVIRONMENT variable name must be alphanumeric or string"
                            + " literal"))
            .count();
    assertEquals(
        2, acceptEnvErrors, () -> "Expected 2 ACCEPT FROM ENVIRONMENT errors, got: " + diag.all());
  }

  @Test
  void level88OverNumericEditedBlankWhenZeroAndRootPackageShadowing(@TempDir Path tempDir)
      throws Exception {
    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EDITED-SHADOW.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS JSB IS "java.lang.StringBuilder".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 COM PIC X VALUE "C".
        01 JAVA PIC X VALUE "J".
        01 DEV PIC X VALUE "D".
        01 WS-ED PIC $ZZ9.99 VALUE ZERO.
           88 ED-ZERO VALUE 0.
           88 ED-FIVE VALUE 5.
        01 WS-BWZ PIC 9(3) BLANK WHEN ZERO VALUE 0.
           88 BWZ-ZERO VALUE 0.
           88 BWZ-FIVE VALUE 5.
        01 WS-SB USAGE OBJECT REFERENCE JSB VALUE NULL.
        PROCEDURE DIVISION.
        INVOKE JSB "NEW" RETURNING WS-SB.
        MOVE 0 TO WS-ED WS-BWZ.
        IF ED-ZERO AND BWZ-ZERO
            DISPLAY "Z1"
        ELSE
            DISPLAY "NZ1"
        END-IF.
        MOVE 5 TO WS-ED WS-BWZ.
        IF ED-FIVE AND BWZ-FIVE
            DISPLAY "F1"
        ELSE
            DISPLAY "NF1"
        END-IF.
        DISPLAY COM JAVA DEV.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed, "com.example");
    compileStrictXlint(gen, tempDir, List.of());

    RunResult run = ProgramRunner.runCapturing(tempDir, gen.fqcn(), "");
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("Z1\nF1\nCJD\n", run.stdout().replace("\r\n", "\n"));
  }

  @Test
  void functionLengthSelectsIntOverloadAndRejectsInaccessibleReturnType(@TempDir Path tempDir)
      throws Exception {
    Path cpDir = Files.createDirectory(tempDir.resolve("cp"));
    Path pkgDir = Files.createDirectory(cpDir.resolve("pkg"));
    Path hiddenJava = pkgDir.resolve("HiddenRet.java");
    Path apiJava = pkgDir.resolve("OverloadApi.java");
    Files.writeString(hiddenJava, "package pkg;\nclass HiddenRet {}\n", StandardCharsets.UTF_8);
    Files.writeString(
        apiJava,
        """
        package pkg;
        public class OverloadApi {
          public static String pick(int n) { return "int:" + n; }
          public static String pick(long n) { return "long:" + n; }
          public static HiddenRet makeHidden() { return new HiddenRet(); }
        }
        """,
        StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null, null, null, "-d", cpDir.toString(), hiddenJava.toString(), apiJava.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FN-LEN-OVL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS OAPI IS "pkg.OverloadApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-OUT PIC X(10) VALUE SPACES.
        PROCEDURE DIVISION.
        INVOKE OAPI "pick" USING FUNCTION LENGTH("HELLO") RETURNING WS-OUT.
        DISPLAY WS-OUT.
        STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(cpDir), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed, "com.acme.ovl");
    Path classesDir = Files.createDirectory(tempDir.resolve("classes"));
    compileStrictXlint(gen, classesDir, List.of(cpDir));
    RunResult run =
        ProgramRunner.runCapturing(
            classesDir,
            gen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()),
            "");
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("int:5     \n", run.stdout().replace("\r\n", "\n"));

    String badCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS OAPI IS "pkg.OverloadApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RES PIC X(10) VALUE SPACES.
        PROCEDURE DIVISION.
        INVOKE OAPI "makeHidden" RETURNING WS-RES.
        STOP RUN.
        """;
    DiagnosticBag badDiag = new DiagnosticBag();
    analyzeFree(badCobol, List.of(cpDir), badDiag);
    assertTrue(badDiag.hasErrors());
    assertTrue(
        badDiag.all().toString().contains("is not publicly accessible from COBOL program"),
        () -> badDiag.all().toString());
  }

  @Test
  void sharedReturnCodeControlFlowSignalAndConsoleInjection(@TempDir Path tempDir)
      throws Exception {
    Path cpDir = Files.createDirectory(tempDir.resolve("cp"));
    Path pkgDir = Files.createDirectory(cpDir.resolve("pkg"));
    Path helperJava = pkgDir.resolve("SignalHelper.java");
    Files.writeString(
        helperJava,
        """
        package pkg;
        import dev.cblang.runtime.data.CblStopRun;
        public class SignalHelper {
          public static void stopNow() {
            throw CblStopRun.INSTANCE;
          }
        }
        """,
        StandardCharsets.UTF_8);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            RuntimeClasspath.runtimeEntry().toString(),
            "-d",
            cpDir.toString(),
            helperJava.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CTX-HOOKS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS SH IS "pkg.SignalHelper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-FLAG PIC X(4) VALUE "ARG".
        PROCEDURE DIVISION.
        MAIN-PARA.
            ACCEPT WS-FLAG FROM COMMAND-LINE.
            MOVE 12 TO RETURN-CODE.
            DISPLAY "TO-CONSOLE:" WS-FLAG.
            DISPLAY "ERR-LINE" UPON SYSERR.
            INVOKE SH "stopNow"
                ON EXCEPTION
                    DISPLAY "UNEXPECTED-EXCEPTION"
                    MOVE 99 TO RETURN-CODE
            END-INVOKE.
            PERFORM SUB-PARA.
            DISPLAY "AFTER-STOP".
        SUB-PARA.
            STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(cpDir), diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed, "com.acme.hooks");
    Path classesDir = Files.createDirectory(tempDir.resolve("classes"));
    compileStrictXlint(gen, classesDir, List.of(cpDir));

    var outBuf = new java.io.ByteArrayOutputStream();
    var errBuf = new java.io.ByteArrayOutputStream();
    var console =
        new dev.cblang.runtime.io.CblConsole(
            new java.io.ByteArrayInputStream(new byte[0]),
            new java.io.PrintStream(outBuf, true, StandardCharsets.UTF_8),
            new java.io.PrintStream(errBuf, true, StandardCharsets.UTF_8));
    var ctx =
        dev.cblang.runtime.config.CblRuntimeContext.builder()
            .console(console)
            .commandLineArgs(List.of("custom-arg"))
            .build();

    java.net.URL[] urls = {
      classesDir.toUri().toURL(),
      cpDir.toUri().toURL(),
      RuntimeClasspath.runtimeEntry().toUri().toURL()
    };
    try (var loader = new java.net.URLClassLoader(urls, getClass().getClassLoader())) {
      Class<?> progCls = Class.forName(gen.fqcn(), true, loader);
      // CblRuntimeContext loaded by app classloader matches parent-first ClassLoader delegation.
      Object prog =
          progCls
              .getConstructor(dev.cblang.runtime.config.CblRuntimeContext.class)
              .newInstance(ctx);
      progCls.getMethod("run").invoke(prog);
      int actualRc = (int) progCls.getMethod("getReturnCode").invoke(prog);
      assertEquals(12, actualRc);
      assertEquals(12, ctx.returnCode());
    }
    String capturedOut = outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    String capturedErr = errBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    assertEquals("TO-CONSOLE:cust\n", capturedOut);
    assertEquals("ERR-LINE\n", capturedErr);
  }

  @Test
  void invokeStopRunMarshalingAndFloatAbs(@TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("cp"));
    Path helperPkg = Files.createDirectories(cpDir.resolve("reghelper"));
    Path helperSrc = helperPkg.resolve("InvokeEdge.java");
    Files.writeString(
        helperSrc,
        """
        package reghelper;
        import dev.cblang.runtime.data.CblStopRun;
        import java.math.BigDecimal;
        public class InvokeEdge {
          public static void halt() { throw CblStopRun.INSTANCE; }
          public static String acceptBool(boolean b) { return b ? "T" : "F"; }
          public static String acceptDec(BigDecimal d) { return d.toPlainString(); }
        }
        """,
        StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            RuntimeClasspath.runtimeEntry().toString(),
            "-d",
            cpDir.toString(),
            helperSrc.toString());
    assertEquals(0, rc);

    // 1. FLAT program where INVOKE throws CblStopRun terminates cleanly preserving RETURN-CODE.
    String flatStopCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FLAT-STOP-INVOKE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IEDGE IS "reghelper.InvokeEdge".
        PROCEDURE DIVISION.
            MOVE 33 TO RETURN-CODE.
            INVOKE IEDGE "halt".
            DISPLAY "AFTER-FLAT".
        """;

    // 2. DISPATCHER program (with backward GO TO) where INVOKE throws CblStopRun terminates
    // cleanly.
    String dispStopCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. DISP-STOP-INVOKE.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IEDGE IS "reghelper.InvokeEdge".
        PROCEDURE DIVISION.
        P-START.
            MOVE 44 TO RETURN-CODE.
            GO TO P-CALL.
        P-BACK.
            INVOKE IEDGE "halt".
            DISPLAY "AFTER-DISP".
        P-CALL.
            GO TO P-BACK.
        """;

    // 3. Large >18-digit literal/FUNCTION MAX to boolean & BigDecimal + COMP-1/COMP-2 to
    // BigDecimal.
    String marshalCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MARSHAL-FLOAT-TO-DEC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IEDGE IS "reghelper.InvokeEdge".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-F1   USAGE COMP-1 VALUE -3.5.
        01 WS-F2   USAGE COMP-2 VALUE -7.25.
        01 WS-F3   USAGE COMP-1 VALUE 0.1.
        01 WS-M1   PIC 9V9 VALUE 0.
        01 WS-M2   PIC 9V9(4) VALUE 0.
        01 WS-B1   PIC X(2) VALUE SPACES.
        01 WS-B2   PIC X(2) VALUE SPACES.
        01 WS-D1   PIC X(30) VALUE SPACES.
        01 WS-D2   PIC X(30) VALUE SPACES.
        01 WS-D3   PIC X(10) VALUE SPACES.
        01 WS-D4   PIC X(10) VALUE SPACES.
        01 WS-D5   PIC X(30) VALUE SPACES.
        PROCEDURE DIVISION.
            COMPUTE WS-M1 = FUNCTION MOD(WS-F1, 2).
            COMPUTE WS-M2 = FUNCTION MOD(WS-F3, 1).
            INVOKE IEDGE "acceptDec" USING BY VALUE WS-F1 RETURNING WS-D3.
            INVOKE IEDGE "acceptDec" USING BY VALUE WS-F2 RETURNING WS-D4.
            INVOKE IEDGE "acceptDec" USING BY VALUE WS-F3 RETURNING WS-D5.
            INVOKE IEDGE "acceptBool" USING BY VALUE 9223372036854775808 RETURNING WS-B1.
            INVOKE IEDGE "acceptBool" USING BY VALUE FUNCTION MAX(9999999999999999999, 1)
                RETURNING WS-B2.
            INVOKE IEDGE "acceptDec" USING BY VALUE FUNCTION MAX(9999999999999999999, 1)
                RETURNING WS-D1.
            INVOKE IEDGE "acceptDec" USING BY VALUE FUNCTION MOD(9999999999999999999, 10)
                RETURNING WS-D2.
            DISPLAY WS-M1 "|" FUNCTION TRIM(WS-D3) "|" FUNCTION TRIM(WS-D4) "|"
                    WS-B1 "|" WS-B2 "|"
                    FUNCTION TRIM(WS-D1) "|" FUNCTION TRIM(WS-D2) "|"
                    WS-M2 "|" FUNCTION TRIM(WS-D5).
            STOP RUN.
        """;

    List<Path> extraCp = List.of(cpDir);
    for (var spec :
        List.of(
            java.util.Map.entry(flatStopCobol, java.util.Map.entry(33, "")),
            java.util.Map.entry(dispStopCobol, java.util.Map.entry(44, "")),
            java.util.Map.entry(
                marshalCobol,
                java.util.Map.entry(
                    0, "0.5|-3.5|-7.25|T |T |9999999999999999999|9|0.1000|0.1\n")))) {
      DiagnosticBag diag = new DiagnosticBag();
      AnalyzedProgram analyzed = analyzeFree(spec.getKey(), extraCp, diag);
      assertNotNull(analyzed);
      assertFalse(diag.hasErrors(), () -> diag.all().toString());
      if (spec.getKey() == dispStopCobol) {
        assertEquals(dev.cblang.semantic.ControlFlowMode.DISPATCHER, analyzed.controlFlowMode());
      } else if (spec.getKey() == flatStopCobol) {
        assertEquals(dev.cblang.semantic.ControlFlowMode.FLAT, analyzed.controlFlowMode());
      }
      GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
      Path classesDir = tempDir.resolve(gen.className() + "_cls");
      Files.createDirectories(classesDir);
      compileStrictXlint(gen, classesDir, extraCp);

      java.net.URL[] urls = {
        classesDir.toUri().toURL(),
        cpDir.toUri().toURL(),
        RuntimeClasspath.runtimeEntry().toUri().toURL()
      };
      var outBuf = new java.io.ByteArrayOutputStream();
      var prevOut = System.out;
      try (var loader = new java.net.URLClassLoader(urls, getClass().getClassLoader())) {
        Class<?> cls = Class.forName(gen.fqcn(), true, loader);
        var ctx = dev.cblang.runtime.config.CblRuntimeContext.builder().build();
        Object prog =
            cls.getConstructor(dev.cblang.runtime.config.CblRuntimeContext.class).newInstance(ctx);
        System.setOut(new java.io.PrintStream(outBuf, true, StandardCharsets.UTF_8));
        cls.getMethod("run").invoke(prog);
        assertEquals(spec.getValue().getKey(), cls.getMethod("getReturnCode").invoke(prog));
      } finally {
        System.setOut(prevOut);
      }
      assertEquals(spec.getValue().getValue(), outBuf.toString(StandardCharsets.UTF_8));
    }
  }

  @Test
  void invokeFloatAndDoubleReturnPrecision(@TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("cp"));
    Path helperPkg = Files.createDirectories(cpDir.resolve("reghelper"));
    Path helperSrc = helperPkg.resolve("FloatRetHelper.java");
    Files.writeString(
        helperSrc,
        """
        package reghelper;
        import java.math.BigDecimal;
        public class FloatRetHelper {
          public static float fTenth() { return 0.1f; }
          public static float fPrice() { return 19.99f; }
          public static float fNeg() { return -3.5f; }
          public static float fNan() { return Float.NaN; }
          public static Float boxedFloat() { return 0.1f; }
          public static Float boxedFloatNull() { return null; }
          public static double dPrice() { return 19.99d; }
          public static Double boxedDoubleNull() { return null; }
          public static String acceptDec(BigDecimal d) { return d.toPlainString(); }
        }
        """,
        StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            RuntimeClasspath.runtimeEntry().toString(),
            "-d",
            cpDir.toString(),
            helperSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FLOAT-RET-PREC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FHELP IS "reghelper.FloatRetHelper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-DEC9      PIC 9V9(9) VALUE 0.
        01 WS-PRICE     PIC 99V99 VALUE 0.
        01 WS-NEG       PIC S9(3)V9 VALUE 0.
        01 WS-ED        PIC $$$9.99.
        01 WS-BWZ       PIC 9(4) BLANK WHEN ZERO.
        01 WS-F1        USAGE COMP-1 VALUE 0.
        01 WS-D2        USAGE COMP-2 VALUE 0.
        01 WS-GRP.
           05 WS-G-DEC  PIC 99V99 VALUE 0.
           05 WS-G-F1   USAGE COMP-1 VALUE 0.
        01 WS-BIG       PIC S9(20)V99 VALUE -10000000000000000000.25.
        01 WS-BIG-STR   PIC X(30) VALUE SPACES.
        01 WS-EX        PIC X(2) VALUE "NO".
        PROCEDURE DIVISION.
            INVOKE FHELP "fTenth" RETURNING WS-DEC9.
            INVOKE FHELP "fPrice" RETURNING WS-PRICE.
            INVOKE FHELP "fNeg" RETURNING WS-NEG.
            INVOKE FHELP "fPrice" RETURNING WS-ED.
            INVOKE FHELP "boxedFloatNull" RETURNING WS-BWZ.
            INVOKE FHELP "boxedFloat" RETURNING WS-F1.
            INVOKE FHELP "fTenth" RETURNING WS-D2.
            INVOKE FHELP "fPrice" RETURNING WS-G-DEC.
            INVOKE FHELP "boxedFloat" RETURNING WS-G-F1.
            INVOKE FHELP "fNan" RETURNING WS-PRICE
                ON EXCEPTION MOVE "EX" TO WS-EX
            END-INVOKE.
            DISPLAY "F=" WS-DEC9 "|" WS-PRICE "|" WS-NEG "|" WS-ED "|[" WS-BWZ "]|"
                    WS-G-DEC "|" WS-EX.
            IF WS-F1 = 0.1 AND WS-G-F1 = 0.1 AND WS-D2 NOT = 0.1
                DISPLAY "FD-OK"
            END-IF.
            INVOKE FHELP "dPrice" RETURNING WS-PRICE.
            INVOKE FHELP "boxedDoubleNull" RETURNING WS-NEG.
            INVOKE FHELP "acceptDec" USING BY VALUE FUNCTION INTEGER(WS-BIG)
                RETURNING WS-BIG-STR.
            DISPLAY "D=" WS-PRICE "|" WS-NEG "|" FUNCTION TRIM(WS-BIG-STR).
            STOP RUN.
        """;

    List<Path> extraCp = List.of(cpDir);
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, extraCp, diag);
    assertNotNull(analyzed);
    assertFalse(diag.hasErrors(), () -> diag.all().toString());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    Path classesDir = Files.createDirectories(tempDir.resolve("cls"));
    compileStrictXlint(gen, classesDir, extraCp);

    java.net.URL[] urls = {
      classesDir.toUri().toURL(),
      cpDir.toUri().toURL(),
      RuntimeClasspath.runtimeEntry().toUri().toURL()
    };
    var outBuf = new java.io.ByteArrayOutputStream();
    var prevOut = System.out;
    try (var loader = new java.net.URLClassLoader(urls, getClass().getClassLoader())) {
      Class<?> cls = Class.forName(gen.fqcn(), true, loader);
      var ctx = dev.cblang.runtime.config.CblRuntimeContext.builder().build();
      Object prog =
          cls.getConstructor(dev.cblang.runtime.config.CblRuntimeContext.class).newInstance(ctx);
      System.setOut(new java.io.PrintStream(outBuf, true, StandardCharsets.UTF_8));
      cls.getMethod("run").invoke(prog);
    } finally {
      System.setOut(prevOut);
    }
    assertEquals(
        String.join(
            "\n",
            "F=0.100000000|19.99|-003.5| $19.99|[    ]|19.99|EX",
            "FD-OK",
            "D=19.99|000.0|-10000000000000000001",
            ""),
        outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));

    // Verify float return into LONG target does not emit an unused BigDecimal import.
    String minCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FLOAT-RET-NO-BD.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS FHELP IS "reghelper.FloatRetHelper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC S9(5) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE FHELP "fPrice" RETURNING WS-N.
            DISPLAY WS-N.
            STOP RUN.
        """;
    DiagnosticBag diag2 = new DiagnosticBag();
    AnalyzedProgram analyzed2 = analyzeFree(minCobol, extraCp, diag2);
    assertFalse(diag2.hasErrors(), () -> diag2.all().toString());
    GeneratedJava gen2 = JavaCodeGenerator.generate(analyzed2);
    assertFalse(
        gen2.sourceCode().contains("import java.math.BigDecimal;"),
        () -> "Unexpected unused BigDecimal import in:\n" + gen2.sourceCode());
    Path classesDir2 = Files.createDirectories(tempDir.resolve("cls2"));
    compileStrictXlint(gen2, classesDir2, extraCp);
  }

  @Test
  void boxingHiddenOverloadInterfaceObjectMethodsAndIntNegMinInvoke(@TempDir Path tempDir)
      throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("cp"));
    Path helperPkg = Files.createDirectories(cpDir.resolve("reghelper"));
    Path helperSrc = helperPkg.resolve("InvokeReviewHelper.java");
    Files.writeString(
        helperSrc,
        """
        package reghelper;
        import java.math.BigDecimal;
        public class InvokeReviewHelper {
          static class Hidden {}
          public static class PubSub extends Hidden {}
          public static PubSub newPubSub() { return new PubSub(); }
          public static String pickInt(Integer v) { return "Integer:" + v; }
          public static String pickInt(double v) { return "double:" + v; }
          public static String pickByte(Byte v) { return "Byte:" + v; }
          public static String pickByte(double v) { return "double:" + v; }
          public static String pickShort(Short v) { return "Short:" + v; }
          public static String pickShort(double v) { return "double:" + v; }
          public static String pickLong(Long v) { return "Long:" + v; }
          public static String pickLong(double v) { return "double:" + v; }
          public static String pickBool(Boolean v) { return "Boolean:" + v; }
          public static String pickBool(Object v) { return "Object:" + v; }
          public static String pickFloat(Float v) { return "Float:" + v; }
          public static String pickFloat(Number v) { return "Number:" + v; }
          public static String pickDouble(Double v) { return "Double:" + v; }
          public static String hiddenVsObj(Hidden h) { return "Hidden"; }
          public static String hiddenVsObj(Object o) { return "Object:" + o; }
          public static String shadowedVarargs(Comparable<?> c) { return "Cmp"; }
          public static String shadowedVarargs(String... s) { return "Var"; }
          public static String intOrDec(long v) { return "long:" + v; }
          public static String intOrDec(BigDecimal d) { return "dec:" + d.toPlainString(); }
        }
        """,
        StandardCharsets.UTF_8);

    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            RuntimeClasspath.runtimeEntry().toString(),
            "-d",
            cpDir.toString(),
            helperSrc.toString());
    assertEquals(0, rc);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. REVIEW-INVOKE-FIXES.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IHELP IS "reghelper.InvokeReviewHelper".
            CLASS PUB-SUB IS "reghelper.InvokeReviewHelper$PubSub".
            CLASS JLIST IS "java.util.List".
            CLASS ALIST IS "java.util.ArrayList".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I4        PIC S9(4) VALUE 42.
        01 WS-I12       PIC S9(12) VALUE 123456789012.
        01 WS-F1        USAGE COMP-1 VALUE 2.5.
        01 WS-D2        USAGE COMP-2 VALUE 3.25.
        01 WS-MIN       PIC S9(18) COMP-5 VALUE -9223372036854775808.
        01 WS-PUB       USAGE OBJECT REFERENCE PUB-SUB.
        01 WS-LIST      USAGE OBJECT REFERENCE JLIST.
        01 WS-ALIST     USAGE OBJECT REFERENCE ALIST.
        01 WS-HC        PIC S9(12) VALUE 0.
        01 WS-S1        PIC X(30) VALUE SPACES.
        01 WS-S2        PIC X(30) VALUE SPACES.
        01 WS-S3        PIC X(30) VALUE SPACES.
        01 WS-S4        PIC X(30) VALUE SPACES.
        01 WS-S5        PIC X(30) VALUE SPACES.
        01 WS-S6        PIC X(30) VALUE SPACES.
        01 WS-S7        PIC X(30) VALUE SPACES.
        01 WS-S8        PIC X(30) VALUE SPACES.
        01 WS-H1        PIC X(20) VALUE SPACES.
        01 WS-H2        PIC X(20) VALUE SPACES.
        01 WS-LSTR      PIC X(20) VALUE SPACES.
        01 WS-G5A       PIC X(30) VALUE SPACES.
        01 WS-G5B       PIC X(30) VALUE SPACES.
        01 WS-G5C       PIC X(30) VALUE SPACES.
        01 WS-G5D       PIC X(30) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE IHELP "pickInt" USING BY VALUE WS-I4 RETURNING WS-S1.
            INVOKE IHELP "pickByte" USING BY VALUE WS-I4 RETURNING WS-S2.
            INVOKE IHELP "pickShort" USING BY VALUE WS-I4 RETURNING WS-S3.
            INVOKE IHELP "pickLong" USING BY VALUE WS-I12 RETURNING WS-S4.
            INVOKE IHELP "pickBool" USING BY VALUE 1 RETURNING WS-S5.
            INVOKE IHELP "pickFloat" USING BY VALUE WS-F1 RETURNING WS-S6.
            INVOKE IHELP "pickDouble" USING BY VALUE WS-D2 RETURNING WS-S7.
            INVOKE IHELP "pickInt" USING BY VALUE NULL RETURNING WS-S8.
            INVOKE IHELP "newPubSub" RETURNING WS-PUB.
            INVOKE IHELP "hiddenVsObj" USING BY VALUE WS-PUB RETURNING WS-H1.
            INVOKE IHELP "hiddenVsObj" USING BY VALUE NULL RETURNING WS-H2.
            INVOKE ALIST "NEW" RETURNING WS-ALIST.
            SET WS-LIST TO WS-ALIST.
            INVOKE WS-LIST "toString" RETURNING WS-LSTR.
            INVOKE WS-LIST "hashCode" RETURNING WS-HC.
            INVOKE IHELP "intOrDec" USING BY VALUE FUNCTION INTEGER(-WS-MIN)
                RETURNING WS-G5A.
            INVOKE IHELP "intOrDec" USING BY VALUE FUNCTION INTEGER(WS-MIN)
                RETURNING WS-G5B.
            INVOKE IHELP "intOrDec" USING BY VALUE FUNCTION INTEGER(-(FUNCTION MIN(WS-MIN, 0)))
                RETURNING WS-G5C.
            INVOKE IHELP "intOrDec" USING BY VALUE FUNCTION INTEGER(-(FUNCTION MAX(WS-MIN, 0)))
                RETURNING WS-G5D.
            DISPLAY FUNCTION TRIM(WS-S1) "|" FUNCTION TRIM(WS-S2) "|" FUNCTION TRIM(WS-S3)
                    "|" FUNCTION TRIM(WS-S4).
            DISPLAY FUNCTION TRIM(WS-S5) "|" FUNCTION TRIM(WS-S6) "|" FUNCTION TRIM(WS-S7)
                    "|" FUNCTION TRIM(WS-S8).
            DISPLAY FUNCTION TRIM(WS-H1) "|" FUNCTION TRIM(WS-H2) "|" FUNCTION TRIM(WS-LSTR)
                    "|" WS-HC.
            DISPLAY FUNCTION TRIM(WS-G5A) "|" FUNCTION TRIM(WS-G5B)
                    "|" FUNCTION TRIM(WS-G5C) "|" FUNCTION TRIM(WS-G5D).
            STOP RUN.
        """;

    List<Path> extraCp = List.of(cpDir);
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, extraCp, diag);
    assertNotNull(analyzed);
    assertFalse(diag.hasErrors(), () -> diag.all().toString());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    assertTrue(
        gen.sourceCode().contains("java.lang.Integer.valueOf("),
        () -> "Expected boxed Integer.valueOf in:\n" + gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("java.lang.Float.valueOf("),
        () -> "Expected boxed Float.valueOf in:\n" + gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("((java.lang.Integer) null)"),
        () -> "Expected typed null cast for Integer overload in:\n" + gen.sourceCode());

    Path classesDir = Files.createDirectories(tempDir.resolve("cls"));
    compileStrictXlint(gen, classesDir, extraCp);

    java.net.URL[] urls = {
      classesDir.toUri().toURL(),
      cpDir.toUri().toURL(),
      RuntimeClasspath.runtimeEntry().toUri().toURL()
    };
    var outBuf = new java.io.ByteArrayOutputStream();
    var prevOut = System.out;
    try (var loader = new java.net.URLClassLoader(urls, getClass().getClassLoader())) {
      Class<?> cls = Class.forName(gen.fqcn(), true, loader);
      var ctx = dev.cblang.runtime.config.CblRuntimeContext.builder().build();
      Object prog =
          cls.getConstructor(dev.cblang.runtime.config.CblRuntimeContext.class).newInstance(ctx);
      System.setOut(new java.io.PrintStream(outBuf, true, StandardCharsets.UTF_8));
      cls.getMethod("run").invoke(prog);
    } finally {
      System.setOut(prevOut);
    }
    assertEquals(
        String.join(
            "\n",
            "Integer:42|Byte:42|Short:42|Long:123456789012",
            "Boolean:true|Float:2.5|Double:3.25|Integer:null",
            "Hidden|Object:null|[]|000000000001",
            "dec:9223372036854775808|long:-9223372036854775808|dec:9223372036854775808|dec:0",
            ""),
        outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));

    // Negative S2: fixed-arity Comparable<?> shadows String... varargs and is rejected cleanly.
    String shadowedCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SHADOWED-VARARGS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS IHELP IS "reghelper.InvokeReviewHelper".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-X   PIC X(4) VALUE "ABCD".
        01 WS-OUT PIC X(10) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE IHELP "shadowedVarargs" USING BY VALUE WS-X RETURNING WS-OUT.
            STOP RUN.
        """;
    DiagnosticBag negDiag = new DiagnosticBag();
    analyzeFree(shadowedCobol, extraCp, negDiag);
    assertTrue(negDiag.hasErrors(), "Expected fixed-arity varargs shadowing diagnostic");
  }

  @Test
  void invokeOracleCoversEmittedVarargsShadowingGenericArraysProgramIdVarArgAndNonFiniteFloats(
      @TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("oracle-cp"));
    String helperSrc =
        """
        package com.acme.oracle;
        import java.math.BigDecimal;
        import java.util.List;
        public class OracleApi {
          public static int hijacked(CharSequence tag, int... xs) { return xs.length; }
          public static String hijacked(String tag, int[] xs) { return "hijacked"; }
          public static int packed(CharSequence tag, byte[]... xs) { return xs.length; }
          public static String packed(String tag, byte[][] xs) { return "hijacked"; }

          public static String log(Object x) { return "obj"; }
          public static String log(String... xs) { return "var:" + xs.length; }

          @SuppressWarnings("unchecked")
          public static List<?>[] makeGenericArray() { return (List<?>[]) new List<?>[0]; }
          public static int takeGenericVarargs(List<?>... lists) { return lists.length; }

          public static double negZeroDouble() { return -0.0d; }
          public static float negZeroFloat() { return -0.0f; }
          public static double nanDouble() { return Double.NaN; }
          public static float infFloat() { return Float.POSITIVE_INFINITY; }
          public static String decToStr(BigDecimal d) { return d.toString(); }
        }
        """;
    String capTagSrc =
        """
        package Acme.lib;
        public class Tag {}
        """;
    String capRunnerSrc =
        """
        package com.safe;
        public class TagRunner {
          public static int exec(Acme.lib.Tag... tags) { return tags.length; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.acme.oracle", "OracleApi", helperSrc),
                new GeneratedJava("Acme.lib", "Tag", capTagSrc),
                new GeneratedJava("com.safe", "TagRunner", capRunnerSrc)),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Oracle helper compile failed: " + cr.diagnostics());
    List<Path> extraCp = List.of(cpDir);

    // 1. Positive oracle compiled under -Xlint:all -Werror and executed:
    //    - unshadowed log(String...) vs log(Object) for 0 and 2 args
    //    - generic array List<?>[] return and List<?>... varargs (requires @SuppressWarnings)
    //    - COMP-1 / COMP-2 -0.0 normalization and NaN/Infinity ON EXCEPTION handling
    //    - buffer-backed trailing-P BigDecimal normalized to non-scientific scale 0
    String okCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ORACLE-OK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "com.acme.oracle.OracleApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-S1  PIC X(10) VALUE SPACES.
        01 WS-S2  PIC X(10) VALUE SPACES.
        01 WS-OBJ USAGE OBJECT REFERENCE.
        01 WS-N   PIC S9(9) VALUE 0.
        01 WS-F1  USAGE COMP-1 VALUE 1.0.
        01 WS-F2  USAGE COMP-2 VALUE 1.0.
        01 WS-C1  PIC X(4) VALUE "MISS".
        01 WS-C2  PIC X(4) VALUE "MISS".
        01 WS-GRP.
           05 WS-TP PIC 99PPP COMP-3 VALUE 42000.
        01 WS-DS  PIC X(10) VALUE SPACES.
        PROCEDURE DIVISION.
            INVOKE API "log" RETURNING WS-S1.
            INVOKE API "log" USING "A" "B" RETURNING WS-S2.
            INVOKE API "hijacked" USING BY VALUE "hi" RETURNING WS-N.
            DISPLAY WS-N.
            INVOKE API "hijacked" USING BY VALUE "hi" 10 20 RETURNING WS-N.
            DISPLAY WS-N.
            INVOKE API "makeGenericArray" RETURNING WS-OBJ.
            INVOKE API "takeGenericVarargs" RETURNING WS-N.
            INVOKE API "negZeroFloat" RETURNING WS-F1.
            INVOKE API "negZeroDouble" RETURNING WS-F2.
            INVOKE API "nanDouble" RETURNING WS-F2
                ON EXCEPTION MOVE "CAUT" TO WS-C1
            END-INVOKE.
            INVOKE API "infFloat" RETURNING WS-F1
                ON EXCEPTION MOVE "CAUT" TO WS-C2
            END-INVOKE.
            INVOKE API "decToStr" USING WS-TP RETURNING WS-DS.
            DISPLAY FUNCTION TRIM(WS-S1) "|" FUNCTION TRIM(WS-S2) "|" WS-N "|"
                    WS-F1 "|" WS-F2 "|" WS-C1 "|" WS-C2 "|" FUNCTION TRIM(WS-DS).
            STOP RUN.
        """;
    DiagnosticBag okDiag = new DiagnosticBag();
    AnalyzedProgram okAnalyzed = analyzeFree(okCobol, extraCp, okDiag);
    assertFalse(okDiag.hasErrors(), () -> "Unexpected errors: " + okDiag.all());
    GeneratedJava okGen = JavaCodeGenerator.generate(okAnalyzed);
    assertTrue(
        okGen.sourceCode().contains("@SuppressWarnings({\"rawtypes\", \"unchecked\"})"),
        () -> "Expected @SuppressWarnings for generic array List<?>[] in:\n" + okGen.sourceCode());
    Path clsDir = Files.createDirectories(tempDir.resolve("oracle-cls"));
    compileStrictXlint(okGen, clsDir, extraCp);
    RunResult rr =
        ProgramRunner.runCapturing(
            clsDir,
            okGen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, rr.exitCode(), rr.stderr());
    assertEquals(
        "000000000\n000000002\nvar:0|var:2|000000000|0.0|0.0|CAUT|CAUT|42000\n",
        rr.stdout().replace("\r\n", "\n"));

    // 2. A single group is packed as byte[][], so the fixed-arity overload really does win.
    String badVarargs =
        okCobol.replace(
            "INVOKE API \"hijacked\" USING BY VALUE \"hi\" 10 20",
            "INVOKE API \"packed\" USING BY VALUE \"hi\" WS-GRP");
    DiagnosticBag badDiag = new DiagnosticBag();
    analyzeFree(badVarargs, extraCp, badDiag);
    assertTrue(
        badDiag.errors().stream()
            .anyMatch(
                d -> d.message().contains("shadowed in Java") && d.message().contains("packed")),
        () -> "Expected packed varargs shadowing error, got: " + badDiag.all());

    // 3. Negative: PROGRAM-ID ACME shadowing varArgComp Acme.lib.Tag on 0-vararg call.
    String varArgShadow =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ACME.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS RUNNER IS "com.safe.TagRunner".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC S9(9) VALUE 0.
        PROCEDURE DIVISION.
            INVOKE RUNNER "exec" RETURNING WS-N.
            STOP RUN.
        """;
    DiagnosticBag shadowDiag = new DiagnosticBag();
    analyzeFree(varArgShadow, extraCp, shadowDiag);
    assertTrue(
        shadowDiag.errors().stream().anyMatch(d -> d.message().contains("Varargs element type")),
        () -> "Expected varArgComp shadowing diagnostic, got: " + shadowDiag.all());
  }

  @Test
  void invokeMultiBoundVarArgsSingleNullAndSimpleOdoByteArrays(@TempDir Path tempDir)
      throws Exception {
    Path extraCp = Files.createTempDirectory(tempDir, "cp-varargs-odo-");
    Path pkgDir = extraCp.resolve("acme");
    Files.createDirectories(pkgDir);
    Path javaSrc = pkgDir.resolve("VarArgsOdoHelper.java");
    Files.writeString(
        javaSrc,
        """
        package acme;

        public final class VarArgsOdoHelper {
          private VarArgsOdoHelper() {}

          @SafeVarargs
          public static <T extends CharSequence & Comparable<T>> String firstBound(T... items) {
            return items.length == 0 ? "NONE" : items[0].toString() + ":" + items.length;
          }

          @SafeVarargs
          public static <T extends Number & Comparable<T>> int countBound(T first, T... rest) {
            return first.intValue() + rest.length;
          }

          @SafeVarargs
          public static <T extends CharSequence & java.io.Serializable> int takeBound(
              T first, T... rest) {
            return first.length() + rest.length;
          }

          @SafeVarargs
          public static <T extends CharSequence & java.io.Serializable, U extends T>
              int takeDependent(U first, T... rest) {
            return first.length() + rest.length;
          }

          public static String joinTags(String prefix, String... tags) {
            return prefix + ":" + tags.length + ":" + String.join(",", tags);
          }

          public static String countObjs(Object... objs) {
            return objs == null ? "NULL_ARR" : objs.length + ":" + (objs.length > 0 && objs[0] == null);
          }

          public static String[] makePair() {
            return new String[] {"X", "Y"};
          }

          public static String takeGenericArr(String... items) {
            return items == null ? "NULL" : String.join("|", items);
          }

          public static int byteLen(byte[] data) {
            return data.length;
          }

          public static void bumpFirstByte(byte[] data) {
            if (data.length > 0) {
              data[0] = (byte) 'Z';
            }
          }

          @SafeVarargs
          public static <T extends Cloneable & java.io.Serializable> int countMultiArray(T... xs) {
            return xs.length;
          }
        }
        """,
        StandardCharsets.UTF_8);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler);
    try (StandardJavaFileManager fm =
        compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      assertTrue(
          Boolean.TRUE.equals(
              compiler
                  .getTask(
                      null,
                      fm,
                      null,
                      List.of("-d", extraCp.toString()),
                      null,
                      fm.getJavaFileObjectsFromPaths(List.of(javaSrc)))
                  .call()));
    }

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. VARARGS-ODO.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "acme.VarArgsOdoHelper"
            CLASS STR-ARR IS "[Ljava.lang.String;".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RES PIC X(32) VALUE SPACES.
        01 WS-N PIC 9(4) VALUE 0.
        01 WS-ARR OBJECT REFERENCE STR-ARR.
        01 WS-ARR-N PIC 9(4) VALUE 0.
        01 WS-ODO-N PIC 9 VALUE 2.
        01 WS-ODO-GRP.
           05 WS-HDR PIC X(2) VALUE "AB".
           05 WS-EL PIC X(3) OCCURS 1 TO 4 TIMES DEPENDING ON WS-ODO-N.
        PROCEDURE DIVISION.
            INVOKE HELPER "firstBound" USING "ALPHA" "BETA" RETURNING WS-RES.
            DISPLAY "FB:" FUNCTION TRIM(WS-RES).
            INVOKE HELPER "countBound" USING 42 RETURNING WS-N.
            DISPLAY "CT:" WS-N.
            INVOKE HELPER "takeBound" USING "A" RETURNING WS-N.
            DISPLAY "TK:" WS-N.
            INVOKE HELPER "takeDependent" USING "AB" RETURNING WS-N.
            DISPLAY "TD:" WS-N.
            INVOKE HELPER "joinTags" USING "K" RETURNING WS-RES.
            DISPLAY "JT0:" FUNCTION TRIM(WS-RES).
            INVOKE HELPER "countObjs" USING NULL RETURNING WS-RES.
            DISPLAY "CN:" FUNCTION TRIM(WS-RES).
            MOVE "AB111222333444" TO WS-ODO-GRP.
            MOVE 2 TO WS-ODO-N.
            INVOKE HELPER "byteLen" USING BY VALUE WS-ODO-GRP RETURNING WS-N.
            DISPLAY "BL:" WS-N.
            INVOKE HELPER "bumpFirstByte" USING BY REFERENCE WS-ODO-GRP.
            DISPLAY "CB:" WS-ODO-GRP.
            INVOKE HELPER "makePair" RETURNING WS-ARR.
            INVOKE HELPER "countMultiArray" USING WS-ARR RETURNING WS-ARR-N.
            DISPLAY "MA:" WS-ARR-N.
            STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, List.of(extraCp), diag);
    assertNotNull(analyzed, () -> "Errors: " + diag.all());
    assertFalse(diag.hasErrors(), () -> "Errors: " + diag.all());

    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    // Multi-bound <T extends CharSequence & Comparable<T>> emits plain varargs (not new
    // CharSequence[])
    assertTrue(
        gen.sourceCode().contains("acme.VarArgsOdoHelper.firstBound(\"ALPHA\", \"BETA\")"),
        gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("acme.VarArgsOdoHelper.countBound(((int) (42L)))"),
        gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("acme.VarArgsOdoHelper.takeBound(\"A\")"), gen.sourceCode());
    assertTrue(
        gen.sourceCode().contains("acme.VarArgsOdoHelper.takeDependent(\"AB\")"), gen.sourceCode());
    // Single NULL trailing vararg packs into Object[] {(Object) null}
    assertTrue(
        gen.sourceCode()
            .contains(
                "acme.VarArgsOdoHelper.countObjs(new java.lang.Object[] {((java.lang.Object)"
                    + " null)})"),
        gen.sourceCode());
    compileStrictXlint(gen, tempDir, List.of(extraCp));

    Path outDir = Files.createTempDirectory(tempDir, "out-");
    CompileResult compiled = JavaSourceCompiler.compile(List.of(gen), outDir, List.of(extraCp));
    assertTrue(compiled.success(), () -> "Compile failed: " + compiled.diagnostics());
    RunResult run =
        ProgramRunner.runCapturing(
            outDir,
            gen.className(),
            new ProgramRunner.RunOptions(List.of(extraCp), java.util.Map.of(), List.of()));
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals(
        "FB:ALPHA:2\nCT:0042\nTK:0001\nTD:0002\nJT0:K:0:\nCN:1:true\nBL:0008\nCB:ZB111222\nMA:0001\n",
        run.stdout().replace("\r\n", "\n"));
  }

  @Test
  void invokesGenericArrayAndWildcardOverloadsWithTypedArguments(@TempDir Path tempDir)
      throws Exception {
    String helper =
        """
        package acme;
        import java.util.ArrayList;
        import java.util.LinkedList;
        import java.util.List;
        public class ProjectionApi {
          public static class A extends ArrayList<Integer> {}
          public static class B extends LinkedList<String> {}
          public static class C extends ArrayList<String[]> {}
          public static class D extends ArrayList<List<Integer>> {}
          public static <E> int arrays(List<E[]> a) { return 7; }
          public static <E> int forward(List<? extends E> a, List<E> b) { return 7; }
          public static String forward(Object a, Object b) { return "abc"; }
          public static <E> int reverse(List<E> b, List<? extends E> a) { return 7; }
          public static String reverse(Object b, Object a) { return "abc"; }
          public static int nested(List<? extends List<String>> a) { return 7; }
          public static String nested(Object a) { return "abc"; }
        }
        """;
    Path cpDir = Files.createDirectory(tempDir.resolve("helpers"));
    CompileResult helperCompile =
        JavaSourceCompiler.compile(new GeneratedJava("acme", "ProjectionApi", helper), cpDir);
    assertTrue(
        helperCompile.success(), () -> "Helper compile failed: " + helperCompile.diagnostics());
    List<Path> extraCp = List.of(cpDir);

    String prefix =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. TYPED-PROJECTIONS.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "acme.ProjectionApi"
            CLASS AA IS "acme.ProjectionApi.A"
            CLASS BB IS "acme.ProjectionApi.B"
            CLASS CC IS "acme.ProjectionApi.C"
            CLASS DD IS "acme.ProjectionApi.D".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A OBJECT REFERENCE AA.
        01 WS-B OBJECT REFERENCE BB.
        01 WS-C OBJECT REFERENCE CC.
        01 WS-D OBJECT REFERENCE DD.
        01 WS-N PIC 99.
        01 WS-TXT PIC XXX.
        PROCEDURE DIVISION.
            INVOKE AA "NEW" RETURNING WS-A.
            INVOKE BB "NEW" RETURNING WS-B.
            INVOKE CC "NEW" RETURNING WS-C.
            INVOKE DD "NEW" RETURNING WS-D.
        """;
    String good =
        prefix
            + """
                INVOKE API "arrays" USING WS-C RETURNING WS-N.
                DISPLAY WS-N.
                INVOKE API "forward" USING WS-A WS-B RETURNING WS-TXT.
                DISPLAY WS-TXT.
                INVOKE API "reverse" USING WS-B WS-A RETURNING WS-TXT.
                DISPLAY WS-TXT.
                INVOKE API "nested" USING WS-D RETURNING WS-TXT.
                DISPLAY WS-TXT.
                STOP RUN.
            """;
    var diagnostics = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(good, extraCp, diagnostics);
    assertFalse(diagnostics.hasErrors(), () -> diagnostics.all().toString());
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    Path classes = tempDir.resolve("classes");
    CompileResult compiled = JavaSourceCompiler.compile(List.of(generated), classes, extraCp);
    assertTrue(compiled.success(), () -> "Compile failed: " + compiled.diagnostics());
    RunResult run =
        ProgramRunner.runCapturing(
            classes,
            generated.fqcn(),
            new ProgramRunner.RunOptions(extraCp, java.util.Map.of(), List.of()));
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("07\nabc\nabc\nabc\n", run.stdout().replace("\r\n", "\n"));

    for (String call : List.of("\"forward\" USING WS-A WS-B", "\"nested\" USING WS-D")) {
      var badDiagnostics = new DiagnosticBag();
      analyzeFree(
          prefix + "INVOKE API " + call + " RETURNING WS-N.\nSTOP RUN.\n", extraCp, badDiagnostics);
      assertTrue(
          badDiagnostics.errors().stream()
              .anyMatch(d ->
                  d.message()
                      .contains(
                          "Cannot assign Java return type 'java.lang.String' to numeric target 'WS-N'")),
          () -> call + ": " + badDiagnostics.all());
    }
  }

  @Test
  void preservesExactLongReturnForGenericOverloadOverDoubleFallback(@TempDir Path tempDir)
      throws Exception {
    String helper =
        """
        package acme;
        import java.util.ArrayList;
        import java.util.List;
        public class ExactLongApi {
          public static class Ints extends ArrayList<Integer> {}
          public static class Strs extends ArrayList<String> {}
          public static class ListInts extends ArrayList<List<Integer>> {}
          public static class ListNums extends ArrayList<List<Number>> {}

          public static <E, F extends E> long pick(List<? extends E> a, List<? super F> b) {
            return 9007199254740993L;
          }
          public static double pick(Object a, Object b) { return 1.5; }

          public static <E, F extends List<? super E>> long pickDep(
              List<? extends F> a, List<? extends F> b) {
            return 9007199254740995L;
          }
          public static double pickDep(Object a, Object b) { return 2.5; }
        }
        """;
    Path cpDir = Files.createDirectory(tempDir.resolve("helpers-long"));
    CompileResult helperCompile =
        JavaSourceCompiler.compile(new GeneratedJava("acme", "ExactLongApi", helper), cpDir);
    assertTrue(
        helperCompile.success(), () -> "Helper compile failed: " + helperCompile.diagnostics());
    List<Path> extraCp = List.of(cpDir);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. EXACT-LONG.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "acme.ExactLongApi"
            CLASS INTS IS "acme.ExactLongApi.Ints"
            CLASS STRS IS "acme.ExactLongApi.Strs"
            CLASS LIST-INTS IS "acme.ExactLongApi.ListInts"
            CLASS LIST-NUMS IS "acme.ExactLongApi.ListNums".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-I OBJECT REFERENCE INTS.
        01 WS-S OBJECT REFERENCE STRS.
        01 WS-LI OBJECT REFERENCE LIST-INTS.
        01 WS-LN OBJECT REFERENCE LIST-NUMS.
        01 WS-R1 PIC 9(16).
        01 WS-R2 PIC 9(16).
        PROCEDURE DIVISION.
            INVOKE INTS "NEW" RETURNING WS-I.
            INVOKE STRS "NEW" RETURNING WS-S.
            INVOKE LIST-INTS "NEW" RETURNING WS-LI.
            INVOKE LIST-NUMS "NEW" RETURNING WS-LN.
            INVOKE API "pick" USING WS-I WS-S RETURNING WS-R1.
            INVOKE API "pickDep" USING WS-LI WS-LN RETURNING WS-R2.
            DISPLAY WS-R1 "|" WS-R2.
            STOP RUN.
        """;
    var diagnostics = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, extraCp, diagnostics);
    assertFalse(diagnostics.hasErrors(), () -> diagnostics.all().toString());
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    assertTrue(
        generated
            .sourceCode()
            .matches("(?s).*\\blong\\s+\\w+\\s*=\\s*acme\\.ExactLongApi\\.pick\\(.*"),
        generated.sourceCode());
    assertTrue(
        generated
            .sourceCode()
            .matches("(?s).*\\blong\\s+\\w+\\s*=\\s*acme\\.ExactLongApi\\.pickDep\\(.*"),
        generated.sourceCode());
    assertFalse(generated.sourceCode().contains("double "), generated.sourceCode());
    Path classes = tempDir.resolve("classes-long");
    compileStrictXlint(generated, classes, extraCp);
    RunResult run =
        ProgramRunner.runCapturing(
            classes,
            generated.fqcn(),
            new ProgramRunner.RunOptions(extraCp, java.util.Map.of(), List.of()));
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals("9007199254740993|9007199254740995\n", run.stdout().replace("\r\n", "\n"));
  }

  @Test
  void invokeByReferenceByteSlicesShareIdenticalAliasesAndRejectPartialOverlap(
      @TempDir Path tempDir) throws Exception {
    String helper =
        """
        package acme;
        public class AliasApi {
          private static int calls = 0;
          public static int both(byte[] x, byte[] y) {
            calls++;
            x[0] = 'Q';
            return y[0];
          }
          public static int one(byte[] x) {
            x[0] = 'Q';
            return x[0];
          }
          public static int callCount() {
            return calls;
          }
        }
        """;
    Path cpDir = Files.createDirectory(tempDir.resolve("helpers-alias"));
    CompileResult helperCompile =
        JavaSourceCompiler.compile(new GeneratedJava("acme", "AliasApi", helper), cpDir);
    assertTrue(
        helperCompile.success(), () -> "Helper compile failed: " + helperCompile.diagnostics());
    List<Path> extraCp = List.of(cpDir);

    String cobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ALIAS-REF.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "acme.AliasApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP.
           02 TXT PIC XX VALUE "AB".
        01 GRP-R REDEFINES GRP PIC XX.
        01 PAIR.
           02 P1 PIC XX VALUE "AB".
           02 P2 PIC XX VALUE "CD".
        01 TBL.
           02 ELEM PIC XX OCCURS 2 TIMES.
        01 S1 PIC XX VALUE "AB".
        01 S2 PIC XX VALUE "CD".
        01 I PIC 9 VALUE 2.
        01 J PIC 9 VALUE 2.
        01 RES PIC 999.
        01 CNT-BEFORE PIC 99.
        01 CNT-AFTER PIC 99.
        01 CAUGHT PIC X VALUE "N".
        PROCEDURE DIVISION.
            INVOKE API "both" USING BY REFERENCE GRP BY REFERENCE GRP RETURNING RES.
            DISPLAY "1=" RES ":" GRP.
            MOVE "AB" TO GRP.
            INVOKE API "both" USING BY REFERENCE GRP BY REFERENCE TXT RETURNING RES.
            DISPLAY "2=" RES ":" GRP.
            MOVE "AB" TO GRP.
            INVOKE API "both" USING BY REFERENCE GRP BY REFERENCE GRP-R RETURNING RES.
            DISPLAY "3=" RES ":" GRP.
            MOVE "AB" TO ELEM(1).
            MOVE "CD" TO ELEM(2).
            INVOKE API "both" USING BY REFERENCE ELEM(I) BY REFERENCE ELEM(J) RETURNING RES.
            DISPLAY "4=" RES ":" ELEM(1) ":" ELEM(2).
            MOVE "AB" TO ELEM(1).
            MOVE "CD" TO ELEM(2).
            MOVE 1 TO I.
            MOVE 2 TO J.
            INVOKE API "both" USING BY REFERENCE ELEM(I) BY REFERENCE ELEM(J) RETURNING RES.
            DISPLAY "5=" RES ":" ELEM(1) ":" ELEM(2).
            INVOKE API "both" USING BY REFERENCE S1 BY REFERENCE S1 RETURNING RES.
            DISPLAY "6=" RES ":" S1.
            MOVE "AB" TO S1.
            INVOKE API "both" USING BY REFERENCE S1 BY REFERENCE S2 RETURNING RES.
            DISPLAY "7=" RES ":" S1 ":" S2.
            MOVE "AB" TO GRP.
            INVOKE API "both" USING BY REFERENCE GRP BY VALUE GRP RETURNING RES.
            DISPLAY "8=" RES ":" GRP.
            INVOKE API "callCount" RETURNING CNT-BEFORE.
            INVOKE API "both" USING BY REFERENCE PAIR BY REFERENCE P1 RETURNING RES
                ON EXCEPTION
                    MOVE "Y" TO CAUGHT
            END-INVOKE.
            INVOKE API "callCount" RETURNING CNT-AFTER.
            DISPLAY "9=" CAUGHT ":" PAIR ":" CNT-BEFORE ":" CNT-AFTER.
            STOP RUN.
        """;
    var diagnostics = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(cobol, extraCp, diagnostics);
    assertFalse(diagnostics.hasErrors(), () -> diagnostics.all().toString());
    GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
    Path classes = tempDir.resolve("classes-alias");
    compileStrictXlint(generated, classes, extraCp);
    RunResult run =
        ProgramRunner.runCapturing(
            classes,
            generated.fqcn(),
            new ProgramRunner.RunOptions(extraCp, java.util.Map.of(), List.of()));
    assertEquals(0, run.exitCode(), run.stderr());
    assertEquals(
        """
        1=081:QB
        2=081:QB
        3=081:QB
        4=081:AB:QD
        5=067:QB:CD
        6=081:QB
        7=067:QB:CD
        8=065:QB
        9=Y:ABCD:08:08
        """,
        run.stdout().replace("\r\n", "\n"));

    // Single-reference call avoids RefSliceTracker overhead.
    String singleCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SINGLE-REF.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS API IS "acme.AliasApi".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 GRP.
           02 TXT PIC XX VALUE "AB".
        01 RES PIC 999.
        PROCEDURE DIVISION.
            INVOKE API "one" USING BY REFERENCE GRP RETURNING RES.
            DISPLAY RES ":" GRP.
            STOP RUN.
        """;
    var singleDiag = new DiagnosticBag();
    AnalyzedProgram singleAnalyzed = analyzeFree(singleCobol, extraCp, singleDiag);
    assertFalse(singleDiag.hasErrors(), () -> singleDiag.all().toString());
    GeneratedJava singleGen = JavaCodeGenerator.generate(singleAnalyzed);
    assertFalse(singleGen.sourceCode().contains("RefSliceTracker"), singleGen.sourceCode());
  }

  @Test
  void rejectsOppositeStaticnessShadowedInvokesAndRunsUnshadowedMixedCalls(@TempDir Path tempDir)
      throws Exception {
    String helper =
        """
        package q;
        public class Mix {
          private final int value;
          public Mix() { this.value = 0; }
          public Mix(CharSequence s) { this.value = 1; }
          Mix(String s) { this.value = 2; }
          public int getValue() { return value; }
          public int pick(CharSequence s) { return 1; }
          public static int pick(String s) { return 2; }
          public static int rev(CharSequence s) { return 3; }
          public int rev(String s) { return 4; }
          public int pickBytes(byte[]... x) { return 5; }
          public static int pickBytes(byte[] a, byte... b) { return 6; }
          public int local(CharSequence x) { return 3; }
          static int local(String x) { return 4; }
          public static int take(Integer i, String... rest) { return 42; }
          static int take(int i) { return 99; }
          public static CharSequence asCharSeq(String s) { return s; }
        }
        """;
    Path cpDir = Files.createDirectory(tempDir.resolve("helpers-mix"));
    CompileResult helperCompile =
        JavaSourceCompiler.compile(new GeneratedJava("q", "Mix", helper), cpDir);
    assertTrue(
        helperCompile.success(), () -> "Helper compile failed: " + helperCompile.diagnostics());
    List<Path> extraCp = List.of(cpDir);

    String pickShadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-PICK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        01 WS-OBJ USAGE OBJECT REFERENCE HELPER.
        PROCEDURE DIVISION.
            INVOKE HELPER "NEW" RETURNING WS-OBJ.
            INVOKE WS-OBJ "pick" USING "ABC" RETURNING WS-N.
            STOP RUN.
        """;
    var pickDiag = new DiagnosticBag();
    analyzeFree(pickShadowCobol, extraCp, pickDiag);
    assertTrue(
        pickDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("pick(java.lang.String)")),
        () -> "Expected shadowed pick error, got: " + pickDiag.all());

    String revShadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-REV.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        PROCEDURE DIVISION.
            INVOKE HELPER "rev" USING "ABC" RETURNING WS-N.
            STOP RUN.
        """;
    var revDiag = new DiagnosticBag();
    analyzeFree(revShadowCobol, extraCp, revDiag);
    assertTrue(
        revDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("rev(java.lang.String)")),
        () -> "Expected shadowed rev error, got: " + revDiag.all());

    String varBytesShadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-VARBYTES.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        01 WS-G.
           05 WS-A PIC X(2) VALUE "AB".
        01 WS-OBJ USAGE OBJECT REFERENCE HELPER.
        PROCEDURE DIVISION.
            INVOKE HELPER "NEW" RETURNING WS-OBJ.
            INVOKE WS-OBJ "pickBytes" USING BY VALUE WS-G WS-G RETURNING WS-N.
            STOP RUN.
        """;
    var varBytesDiag = new DiagnosticBag();
    analyzeFree(varBytesShadowCobol, extraCp, varBytesDiag);
    assertTrue(
        varBytesDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("pickBytes(byte[], byte[])")
                    && d.position().line() == 15),
        () -> "Expected shadowed varargs pickBytes error on line 15, got: " + varBytesDiag.all());

    String okCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-OK.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix"
            CLASS CS IS "java.lang.CharSequence".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N1 PIC 99.
        01 WS-N2 PIC 99.
        01 WS-N3 PIC 99.
        01 WS-N4 PIC 99.
        01 WS-N5 PIC 99.
        01 WS-N6 PIC 99.
        01 WS-N7 PIC 99.
        01 WS-G.
           05 WS-A PIC X(2) VALUE "AB".
        01 WS-OBJ USAGE OBJECT REFERENCE HELPER.
        01 WS-CS USAGE OBJECT REFERENCE CS.
        PROCEDURE DIVISION.
            INVOKE HELPER "NEW" RETURNING WS-OBJ.
            INVOKE HELPER "asCharSeq" USING "ABC" RETURNING WS-CS.
            INVOKE WS-OBJ "pick" USING WS-CS RETURNING WS-N1.
            INVOKE HELPER "pick" USING "ABC" RETURNING WS-N2.
            INVOKE HELPER "rev" USING WS-CS RETURNING WS-N3.
            INVOKE WS-OBJ "rev" USING "ABC" RETURNING WS-N4.
            INVOKE WS-OBJ "pickBytes" USING BY VALUE WS-G RETURNING WS-N5.
            INVOKE WS-OBJ "pickBytes" USING BY VALUE WS-G WS-G WS-G RETURNING WS-N6.
            INVOKE HELPER "pickBytes" USING BY VALUE WS-G WS-G RETURNING WS-N7.
            DISPLAY WS-N1 "|" WS-N2 "|" WS-N3 "|" WS-N4 "|" WS-N5 "|" WS-N6 "|" WS-N7.
            STOP RUN.
        """;
    var okDiag = new DiagnosticBag();
    AnalyzedProgram okAnalyzed = analyzeFree(okCobol, extraCp, okDiag);
    assertFalse(okDiag.hasErrors(), () -> "Unexpected errors: " + okDiag.all());
    GeneratedJava okGen = JavaCodeGenerator.generate(okAnalyzed);
    Path clsDir = Files.createDirectory(tempDir.resolve("mix-cls"));
    compileStrictXlint(okGen, clsDir, extraCp);
    RunResult rr =
        ProgramRunner.runCapturing(
            clsDir,
            okGen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, rr.exitCode(), rr.stderr());
    assertEquals("01|02|03|04|05|05|06\n", rr.stdout().replace("\r\n", "\n"));

    String localCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-LOCAL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        01 WS-OBJ USAGE OBJECT REFERENCE HELPER.
        PROCEDURE DIVISION.
            INVOKE HELPER "NEW" RETURNING WS-OBJ.
            INVOKE WS-OBJ "local" USING "ABC" RETURNING WS-N.
            DISPLAY WS-N.
            STOP RUN.
        """;
    var samePkgDiag = new DiagnosticBag();
    analyzeFree(localCobol, extraCp, "q", samePkgDiag);
    assertTrue(
        samePkgDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("local(java.lang.String)")
                    && d.position().line() == 13),
        () -> "Expected same-package shadowed local error on line 13, got: " + samePkgDiag.all());

    var otherPkgDiag = new DiagnosticBag();
    AnalyzedProgram otherPkgAnalyzed = analyzeFree(localCobol, extraCp, "other", otherPkgDiag);
    assertFalse(otherPkgDiag.hasErrors(), () -> "Unexpected errors: " + otherPkgDiag.all());
    GeneratedJava otherPkgGen = JavaCodeGenerator.generate(otherPkgAnalyzed, "other");
    Path otherClsDir = Files.createDirectory(tempDir.resolve("mix-other-cls"));
    compileStrictXlint(otherPkgGen, otherClsDir, extraCp);
    RunResult otherRr =
        ProgramRunner.runCapturing(
            otherClsDir,
            otherPkgGen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, otherRr.exitCode(), otherRr.stderr());
    assertEquals("03\n", otherRr.stdout().replace("\r\n", "\n"));

    String ctorShadowCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-CTOR.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        01 WS-OBJ USAGE OBJECT REFERENCE HELPER.
        PROCEDURE DIVISION.
            INVOKE HELPER "NEW" USING "ABC" RETURNING WS-OBJ.
            INVOKE WS-OBJ "getValue" RETURNING WS-N.
            DISPLAY WS-N.
            STOP RUN.
        """;
    var ctorSamePkgDiag = new DiagnosticBag();
    analyzeFree(ctorShadowCobol, extraCp, "q", ctorSamePkgDiag);
    assertTrue(
        ctorSamePkgDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("NEW(java.lang.String)")
                    && d.position().line() == 12),
        () ->
            "Expected same-package shadowed ctor error on line 12, got: " + ctorSamePkgDiag.all());

    var ctorOtherPkgDiag = new DiagnosticBag();
    AnalyzedProgram ctorOtherPkgAnalyzed =
        analyzeFree(ctorShadowCobol, extraCp, "other", ctorOtherPkgDiag);
    assertFalse(ctorOtherPkgDiag.hasErrors(), () -> "Unexpected errors: " + ctorOtherPkgDiag.all());
    GeneratedJava ctorOtherPkgGen = JavaCodeGenerator.generate(ctorOtherPkgAnalyzed, "other");
    Path ctorOtherClsDir = Files.createDirectory(tempDir.resolve("mix-ctor-other-cls"));
    compileStrictXlint(ctorOtherPkgGen, ctorOtherClsDir, extraCp);
    RunResult ctorOtherRr =
        ProgramRunner.runCapturing(
            ctorOtherClsDir,
            ctorOtherPkgGen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, ctorOtherRr.exitCode(), ctorOtherRr.stderr());
    assertEquals("01\n", ctorOtherRr.stdout().replace("\r\n", "\n"));

    String typedNullCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. MIX-TYPED-NULL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS HELPER IS "q.Mix".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-N PIC 99.
        PROCEDURE DIVISION.
            INVOKE HELPER "take" USING NULL RETURNING WS-N.
            DISPLAY WS-N.
            STOP RUN.
        """;
    var typedNullSamePkgDiag = new DiagnosticBag();
    analyzeFree(typedNullCobol, extraCp, "q", typedNullSamePkgDiag);
    assertTrue(
        typedNullSamePkgDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("shadowed in Java")
                    && d.message().contains("take(int)")
                    && d.position().line() == 11),
        () ->
            "Expected same-package typed-null shadow error on line 11, got: "
                + typedNullSamePkgDiag.all());

    var typedNullOtherPkgDiag = new DiagnosticBag();
    AnalyzedProgram typedNullOtherPkgAnalyzed =
        analyzeFree(typedNullCobol, extraCp, "other", typedNullOtherPkgDiag);
    assertFalse(
        typedNullOtherPkgDiag.hasErrors(),
        () -> "Unexpected errors: " + typedNullOtherPkgDiag.all());
    GeneratedJava typedNullOtherPkgGen =
        JavaCodeGenerator.generate(typedNullOtherPkgAnalyzed, "other");
    Path typedNullOtherClsDir = Files.createDirectory(tempDir.resolve("mix-typed-null-other-cls"));
    compileStrictXlint(typedNullOtherPkgGen, typedNullOtherClsDir, extraCp);
    RunResult typedNullOtherRr =
        ProgramRunner.runCapturing(
            typedNullOtherClsDir,
            typedNullOtherPkgGen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, typedNullOtherRr.exitCode(), typedNullOtherRr.stderr());
    assertEquals("42\n", typedNullOtherRr.stdout().replace("\r\n", "\n"));
  }

  @Test
  void invokeReturningRejectsRefModAndSnapshotsDynamicTargetBoundsBeforeByReferenceMutation(
      @TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectory(tempDir.resolve("plain-rm-cp"));
    Path pkgDir = cpDir.resolve("rm");
    Files.createDirectories(pkgDir);
    Path javaFile = pkgDir.resolve("Mutator.java");
    Files.writeString(
        javaFile,
        """
        package rm;

        public final class Mutator {
          public static String mutatePosAndReturn(byte[] ctl) {
            // Mutate WS-POS (1-byte ASCII digit) from '2' to '3' and WS-N from '2' to '1'.
            ctl[0] = (byte) '3';
            ctl[1] = (byte) '1';
            return "XY";
          }

          public static String mutateOdoAndReturn(byte[] ctl) {
            ctl[1] = (byte) '1';
            return "P1Q2R3";
          }
        }
        """,
        StandardCharsets.UTF_8);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler);
    int rc =
        compiler.run(
            null,
            null,
            null,
            "--release",
            Integer.toString(JavaSourceCompiler.TARGET_RELEASE),
            "-d",
            cpDir.toString(),
            javaFile.toString());
    assertEquals(0, rc);

    // 1. IBM Enterprise COBOL 6.4 forbids reference modification on INVOKE RETURNING targets.
    String badRefModCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-RM-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS MUTATOR IS "rm.Mutator".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-PLAIN PIC X(6) VALUE "ABCDEF".
        01 WS-CTL.
           05 WS-POS PIC 9 VALUE 2.
           05 WS-LEN PIC 9 VALUE 2.
        PROCEDURE DIVISION.
            INVOKE MUTATOR "mutatePosAndReturn"
                USING BY REFERENCE WS-CTL
                RETURNING WS-PLAIN(WS-POS:WS-LEN).
            STOP RUN.
        """;
    List<Path> extraCp = List.of(cpDir);
    DiagnosticBag badDiag = new DiagnosticBag();
    analyzeFree(badRefModCobol, extraCp, badDiag);
    assertTrue(
        badDiag.errors().stream()
            .anyMatch(d ->
                d.message().contains("INVOKE RETURNING target cannot use reference modification")),
        () -> "Expected INVOKE RETURNING ref-mod error, got: " + badDiag.all());

    // 2. Dynamic subscripted and ODO INVOKE RETURNING targets snapshot pre-call offset/length
    // before BY REFERENCE copy-back mutates the index or ODO counter.
    String snapCobol =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SNAP-RET.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        REPOSITORY.
            CLASS MUTATOR IS "rm.Mutator".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-CTL.
           05 WS-POS PIC 9 VALUE 2.
           05 WS-N   PIC 9 VALUE 2.
        01 WS-SLOTS.
           05 WS-SLOT PIC X(2) OCCURS 3 TIMES VALUE "--".
        01 WS-ODO-REC.
           05 WS-ODO-GRP.
              10 WS-ITEM PIC X(2) OCCURS 1 TO 3 DEPENDING ON WS-N.
           05 WS-SIB PIC X(4) VALUE "KEEP".
        PROCEDURE DIVISION.
            INVOKE MUTATOR "mutatePosAndReturn"
                USING BY REFERENCE WS-CTL
                RETURNING WS-SLOT(WS-POS).
            DISPLAY "S=" WS-SLOT(1) "|" WS-SLOT(2) "|" WS-SLOT(3) "|CTL=" WS-POS WS-N.
            MOVE 2 TO WS-N.
            MOVE "AA" TO WS-ITEM(1).
            MOVE "BB" TO WS-ITEM(2).
            INVOKE MUTATOR "mutateOdoAndReturn"
                USING BY REFERENCE WS-CTL
                RETURNING WS-ODO-GRP.
            MOVE 2 TO WS-N.
            DISPLAY "O=" WS-ITEM(1) "|" WS-ITEM(2) "|" WS-SIB.
            STOP RUN.
        """;
    DiagnosticBag diag = new DiagnosticBag();
    AnalyzedProgram analyzed = analyzeFree(snapCobol, extraCp, diag);
    assertFalse(diag.hasErrors(), () -> "Unexpected errors: " + diag.all());
    GeneratedJava gen = JavaCodeGenerator.generate(analyzed);
    Path clsDir = Files.createDirectory(tempDir.resolve("plain-rm-cls"));
    compileStrictXlint(gen, clsDir, extraCp);
    RunResult rr =
        ProgramRunner.runCapturing(
            clsDir,
            gen.fqcn(),
            new ProgramRunner.RunOptions(List.of(cpDir), java.util.Map.of(), List.of()));
    assertEquals(0, rr.exitCode(), rr.stderr());
    assertEquals("S=--|XY|--|CTL=31\nO=P1|Q2|KEEP\n", rr.stdout().replace("\r\n", "\n"));
  }
}
