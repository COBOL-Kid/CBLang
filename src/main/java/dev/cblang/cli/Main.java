package dev.cblang.cli;

import dev.cblang.ast.Program;
import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.compiler.TempDirectories;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.FixedFormatPreprocessor;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.PrintStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public final class Main {
    private static final int EXIT_OK = 0;
    private static final int EXIT_ERROR = 1;

    private Main() {}

    public static void main(String[] args) {
        int code = execute(args, System.out, System.err, true);
        if (code != EXIT_OK) {
            System.exit(code);
        }
    }

    public static int execute(String[] args, PrintStream out, PrintStream err) {
        return execute(args, out, err, false);
    }

    private static int execute(String[] args, PrintStream out, PrintStream err, boolean inheritStdIo) {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");

        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (CliOptions.ParseException e) {
            err.println("error: " + e.getMessage());
            err.println(CliOptions.usage());
            return EXIT_ERROR;
        }

        Path sourcePath;
        try {
            sourcePath = Path.of(options.sourceFile());
        } catch (InvalidPathException e) {
            err.println("error: invalid source file path '" + options.sourceFile() + "': " + e.getMessage());
            return EXIT_ERROR;
        }

        if (!Files.exists(sourcePath)) {
            err.println("error: source file not found: " + options.sourceFile());
            return EXIT_ERROR;
        }
        if (Files.isDirectory(sourcePath)) {
            err.println("error: source path is a directory, not a file: " + options.sourceFile());
            return EXIT_ERROR;
        }
        if (!Files.isRegularFile(sourcePath)) {
            err.println("error: source path is not a regular file: " + options.sourceFile());
            return EXIT_ERROR;
        }
        if (!Files.isReadable(sourcePath)) {
            err.println("error: source file is not readable: " + options.sourceFile());
            return EXIT_ERROR;
        }

        String rawSource;
        try {
            rawSource = Files.readString(sourcePath, StandardCharsets.UTF_8);
        } catch (CharacterCodingException e) {
            err.println("error: source file is not valid UTF-8: " + options.sourceFile());
            return EXIT_ERROR;
        } catch (IOException e) {
            err.println("error: failed to read source file '" + options.sourceFile() + "': " + describeIoError(e));
            return EXIT_ERROR;
        }
        // Strip a leading UTF-8 BOM so Line 1 fixed-format column alignment is preserved.
        if (!rawSource.isEmpty() && rawSource.charAt(0) == '\uFEFF') {
            rawSource = rawSource.substring(1);
        }

        String sourceName = options.sourceFile();
        DiagnosticBag diagnostics = new DiagnosticBag();
        PreprocessedSource preprocessed = FixedFormatPreprocessor.preprocess(sourceName, rawSource, diagnostics);
        List<Token> tokens = Lexer.tokenize(preprocessed, diagnostics);
        Program ast = Parser.parse(tokens, diagnostics);

        AnalyzedProgram analyzed = null;
        if (!diagnostics.hasErrors()) {
            analyzed = SemanticAnalyzer.analyze(ast, diagnostics);
        }

        diagnostics.printTo(err);
        if (diagnostics.hasErrors()) {
            return EXIT_ERROR;
        }

        GeneratedJava generated = JavaCodeGenerator.generate(analyzed);
        return switch (options.command()) {
            case BUILD -> executeBuild(generated, options.outputDir(), err);
            case RUN -> executeRun(generated, out, err, inheritStdIo);
        };
    }

    private static int executeBuild(GeneratedJava generated, Path outputDir, PrintStream err) {
        try {
            Files.createDirectories(outputDir);
        } catch (IOException e) {
            err.println("error: failed to create output directory '" + outputDir + "': " + describeIoError(e));
            return EXIT_ERROR;
        }

        Path outputFile = outputDir.resolve(generated.className() + ".java");
        if (Files.isDirectory(outputFile)) {
            err.println("error: output target is a directory: " + outputFile);
            return EXIT_ERROR;
        }

        try {
            Files.writeString(outputFile, generated.sourceCode(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            err.println("error: failed to write generated Java file '" + outputFile + "': " + describeIoError(e));
            return EXIT_ERROR;
        }

        return EXIT_OK;
    }

    private static int executeRun(
            GeneratedJava generated, PrintStream out, PrintStream err, boolean inheritStdIo) {
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("cblang-run-");
            CompileResult compileResult = JavaSourceCompiler.compile(generated, tempDir);
            for (Diagnostic diagnostic : compileResult.diagnostics()) {
                err.println(diagnostic.format());
            }
            if (!compileResult.success()) {
                if (compileResult.diagnostics().isEmpty()) {
                    err.println("error: Java compilation failed for " + generated.className());
                }
                return EXIT_ERROR;
            }

            // Flush before child JVM launch so COBOL warnings on stderr precede child output.
            err.flush();
            out.flush();

            if (inheritStdIo) {
                return ProgramRunner.run(tempDir, generated.className());
            }
            return ProgramRunner.run(tempDir, generated.className(), out, err);
        } catch (InterruptedIOException e) {
            err.println("error: program execution interrupted");
            return EXIT_ERROR;
        } catch (IOException e) {
            err.println("error: failed to run program: " + describeIoError(e));
            return EXIT_ERROR;
        } finally {
            TempDirectories.deleteRecursively(tempDir);
        }
    }

    private static String describeIoError(IOException e) {
        String msg = e.getMessage();
        return (msg != null && !msg.isBlank()) ? msg : e.getClass().getSimpleName();
    }
}
