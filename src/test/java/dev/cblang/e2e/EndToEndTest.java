package dev.cblang.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.cli.Main;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EndToEndTest {

    @TempDir
    Path tempDir;

    private record ExecResult(int exitCode, String stdout, String stderr) {}

    @Test
    void helloWorldFixture() throws Exception {
        String expected = """
                Hello, World!
                CBLang Phase 1
                NoAdv-Joined
                """;
        Path generatedJava = verifyFixture("hello_world.cbl", "HelloWorld", expected);
        String source = Files.readString(generatedJava, StandardCharsets.UTF_8);
        assertFalse(source.contains("import "), () -> "Minimal HelloWorld must emit zero imports:\n" + source);
        assertFalse(source.contains("private static"), () -> "Minimal HelloWorld must emit zero helpers:\n" + source);
    }

    @Test
    void moveAndWidthFixture() throws Exception {
        String expected = """
                [HI      ][ABCD][    ]|000
                [ABC][OK      ]
                2345|345
                -0042|0042|042
                23.45
                [000]|0000|[        ]
                FIXED-FORMAT-COBOL-CONTINUATION-UP-TO-COLUMN-72-END:JOINED!
                WORD
                """;
        verifyFixture("move_and_width.cbl", "MoveAndWidth", expected);
    }

    @Test
    void numericArithmeticFixture() throws Exception {
        String expected = """
                00140|00013.00
                -00060|00007.25
                0075|00024.70
                0015|0003|0002|03.3|00.10
                1.5|2.25|6.0
                00034.0000
                00064.0000
                00004.0000
                00000.1250
                -00007.2500
                """;
        verifyFixture("numeric_arithmetic.cbl", "NumericArithmetic", expected);
    }

    @Test
    void conditionalsFixture() throws Exception {
        String expected = """
                SYM-TRUE
                ENG-TRUE
                OR-ELSE
                DEC-EQ
                ALPHA-EQ
                PERIOD-INNER-THEN
                AFTER-PERIOD-1
                PERIOD-ELSE-HIT
                AFTER-PERIOD-2
                AFTER-PERIOD-3
                """;
        verifyFixture("conditionals.cbl", "ConditionalsDemo", expected);
    }

    private Path verifyFixture(String fixtureName, String expectedClassName, String expectedStdout)
            throws Exception {
        Path cobolFile = copyFixture(fixtureName);

        // Path A: `cblang build` + standalone external `javac` (empty cp) + standalone external `java`.
        Path buildDir = tempDir.resolve("build-" + expectedClassName);
        ExecResult buildRes = runCli("build", cobolFile.toString(), "-o", buildDir.toString());
        assertEquals(0, buildRes.exitCode(), () -> "build failed: " + buildRes.stderr());
        assertEquals("", buildRes.stdout());
        assertEquals("", buildRes.stderr(), () -> "Fixture must emit zero Area A/B warnings: " + buildRes.stderr());

        Path javaFile = buildDir.resolve(expectedClassName + ".java");
        assertTrue(Files.isRegularFile(javaFile), () -> "Missing generated Java file: " + javaFile);
        String javaSource = Files.readString(javaFile, StandardCharsets.UTF_8);
        assertFalse(javaSource.contains("package "), "Generated Java must be in the unnamed package");
        assertFalse(javaSource.contains("dev.cblang"), "Generated Java must not depend on CBLang classes");

        Path emptyCpDir = Files.createDirectory(tempDir.resolve("empty-cp-" + expectedClassName));
        Path classesDir = Files.createDirectory(tempDir.resolve("classes-" + expectedClassName));

        ExecResult javacRes = runExternalTool(
                jdkTool("javac"),
                List.of(
                        "-cp", emptyCpDir.toAbsolutePath().toString(),
                        "-encoding", "UTF-8",
                        "-d", classesDir.toAbsolutePath().toString(),
                        javaFile.toAbsolutePath().toString()));
        assertEquals(0, javacRes.exitCode(), () -> "External javac failed:\n" + javacRes.stderr());
        assertEquals("", javacRes.stderr(), () -> "Unexpected javac stderr:\n" + javacRes.stderr());

        ExecResult javaRes = runExternalTool(
                jdkTool("java"),
                List.of(
                        "-Dstdout.encoding=UTF-8",
                        "-Dstderr.encoding=UTF-8",
                        "-cp", classesDir.toAbsolutePath().toString(),
                        expectedClassName));
        assertEquals(0, javaRes.exitCode(), () -> "External java failed:\n" + javaRes.stderr());
        assertEquals("", javaRes.stderr(), () -> "Unexpected runtime stderr:\n" + javaRes.stderr());
        assertEquals(expectedStdout, javaRes.stdout());

        // Path B: `cblang run` end-to-end.
        ExecResult runRes = runCli("run", cobolFile.toString());
        assertEquals(0, runRes.exitCode(), () -> "cblang run failed:\n" + runRes.stderr());
        assertEquals("", runRes.stderr(), () -> "Unexpected cblang run stderr:\n" + runRes.stderr());
        assertEquals(expectedStdout, runRes.stdout());

        return javaFile;
    }

    private Path copyFixture(String fixtureName) throws IOException {
        String resourcePath = "/fixtures/" + fixtureName;
        try (InputStream in = EndToEndTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing fixture resource: " + resourcePath);
            Path target = tempDir.resolve(fixtureName);
            Files.copy(in, target);
            return target;
        }
    }

    private static ExecResult runCli(String... args) {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        int code = Main.execute(args, out, err);
        return new ExecResult(
                code,
                outBytes.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
                errBytes.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    private static Path jdkTool(String toolName) {
        boolean isWindows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("win");
        return Path.of(System.getProperty("java.home"), "bin", isWindows ? toolName + ".exe" : toolName);
    }

    private static ExecResult runExternalTool(Path tool, List<String> args)
            throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(tool.toString());
        cmd.addAll(args);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().remove("CLASSPATH");
        Process process = pb.start();
        process.getOutputStream().close();

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        Thread tOut = drainAsync(process.getInputStream(), outBuf);
        Thread tErr = drainAsync(process.getErrorStream(), errBuf);

        assertTrue(process.waitFor(30, TimeUnit.SECONDS), () -> "Timed out running " + tool);
        tOut.join(5_000L);
        tErr.join(5_000L);
        return new ExecResult(
                process.exitValue(),
                outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"),
                errBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    private static Thread drainAsync(InputStream in, ByteArrayOutputStream out) {
        return Thread.ofPlatform().daemon(true).start(() -> {
            try (InputStream src = in) {
                src.transferTo(out);
            } catch (IOException ignored) {
                // Handled by test assertions on output/exit code.
            }
        });
    }
}
