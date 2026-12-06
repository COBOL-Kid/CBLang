package dev.cblang.cli;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Objects;

public record CliOptions(Command command, String sourceFile, Path outputDir) {
    public enum Command {
        BUILD,
        RUN
    }

    public static final class ParseException extends Exception {
        private static final long serialVersionUID = 1L;

        public ParseException(String message) {
            super(message);
        }
    }

    public CliOptions {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(sourceFile, "sourceFile");
        if (sourceFile.isEmpty()) {
            throw new IllegalArgumentException("sourceFile must not be empty");
        }
        if (command == Command.BUILD) {
            Objects.requireNonNull(outputDir, "outputDir");
        } else if (outputDir != null) {
            throw new IllegalArgumentException("outputDir must be null for RUN command");
        }
    }

    public static CliOptions parse(String[] args) throws ParseException {
        if (args == null || args.length == 0) {
            throw new ParseException("Missing command. Expected 'build' or 'run'.");
        }
        for (String arg : args) {
            if (arg == null) {
                throw new ParseException("Command-line arguments must not contain null values.");
            }
        }

        Command command = switch (args[0]) {
            case "build" -> Command.BUILD;
            case "run" -> Command.RUN;
            case "" -> throw new ParseException("Missing command. Expected 'build' or 'run'.");
            default -> {
                if (args[0].startsWith("-")) {
                    throw new ParseException(
                            "Unknown option '" + args[0] + "'. Expected command 'build' or 'run'.");
                }
                throw new ParseException(
                        "Unknown command '" + args[0] + "'. Expected 'build' or 'run'.");
            }
        };

        String sourceFile = null;
        Path outputDir = null;
        boolean seenOutputDir = false;

        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("-o")) {
                if (command == Command.RUN) {
                    throw new ParseException("Option '-o' is only supported for the 'build' command.");
                }
                if (seenOutputDir) {
                    throw new ParseException("Duplicate option '-o'.");
                }
                if (i + 1 >= args.length) {
                    throw new ParseException("Missing output directory after '-o'.");
                }
                String dirArg = args[++i];
                if (dirArg.isEmpty()) {
                    throw new ParseException("Output directory after '-o' must not be empty.");
                }
                if (dirArg.startsWith("-")) {
                    throw new ParseException(
                            "Missing output directory after '-o' (found option-like argument '"
                                    + dirArg
                                    + "'; prefix with './' for a directory starting with '-').");
                }
                try {
                    outputDir = Path.of(dirArg);
                } catch (InvalidPathException e) {
                    throw new ParseException(
                            "Invalid output directory path '" + dirArg + "': " + e.getMessage());
                }
                seenOutputDir = true;
            } else if (arg.startsWith("-")) {
                throw new ParseException(
                        "Unknown option '" + arg + "' for '" + args[0] + "' command.");
            } else {
                if (arg.isEmpty()) {
                    throw new ParseException("Source file path must not be empty.");
                }
                if (sourceFile != null) {
                    throw new ParseException("Unexpected extra argument '" + arg + "'.");
                }
                sourceFile = arg;
            }
        }

        if (sourceFile == null) {
            throw new ParseException("Missing required COBOL source file.");
        }
        if (command == Command.BUILD && outputDir == null) {
            outputDir = Path.of(".");
        }
        return new CliOptions(command, sourceFile, outputDir);
    }

    public static String usage() {
        return """
                Usage:
                  cblang build <file.cbl> [-o <output-dir>]
                  cblang run <file.cbl>""";
    }
}
