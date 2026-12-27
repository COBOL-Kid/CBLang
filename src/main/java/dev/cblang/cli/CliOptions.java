package dev.cblang.cli;

import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.runtime.config.CblangConfig;
import dev.cblang.runtime.data.CblEncoding;
import java.io.File;
import java.io.Serial;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

public record CliOptions(
    Command command,
    List<String> sourceFiles,
    Path outputDir,
    SourceFormat sourceFormat,
    boolean explicitOutputDir,
    boolean explicitFormat,
    Path configFile,
    boolean noConfig,
    String profile,
    boolean compile,
    Path jarFile,
    boolean copyRuntime,
    List<Path> copybookPaths,
    List<String> programArgs,
    String packageName,
    List<Path> classpathEntries,
    String encoding) {
  public enum Command {
    BUILD,
    RUN,
    CLASSPATH,
    HELP
  }

  public static final class ParseException extends Exception {
    @Serial private static final long serialVersionUID = 1L;

    public ParseException(String message) {
      super(message);
    }
  }

  public CliOptions(Command command, String sourceFile, Path outputDir) {
    this(command, sourceFile, outputDir, SourceFormat.FIXED);
  }

  public CliOptions(Command command, String sourceFile, Path outputDir, SourceFormat sourceFormat) {
    this(
        command,
        List.of(Objects.requireNonNull(sourceFile, "sourceFile")),
        outputDir,
        Objects.requireNonNull(sourceFormat, "sourceFormat"),
        outputDir != null,
        false,
        null,
        false,
        null,
        false,
        null,
        false,
        List.of(),
        List.of(),
        null,
        List.of(),
        null);
  }

  public CliOptions(
      Command command,
      List<String> sourceFiles,
      Path outputDir,
      SourceFormat sourceFormat,
      boolean explicitOutputDir,
      boolean explicitFormat,
      Path configFile,
      boolean noConfig,
      String profile,
      boolean compile,
      Path jarFile,
      boolean copyRuntime,
      List<Path> copybookPaths,
      List<String> programArgs,
      String packageName,
      List<Path> classpathEntries) {
    this(
        command,
        sourceFiles,
        outputDir,
        sourceFormat,
        explicitOutputDir,
        explicitFormat,
        configFile,
        noConfig,
        profile,
        compile,
        jarFile,
        copyRuntime,
        copybookPaths,
        programArgs,
        packageName,
        classpathEntries,
        null);
  }

  public CliOptions {
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(sourceFormat, "sourceFormat");
    sourceFiles = sourceFiles != null ? List.copyOf(sourceFiles) : List.of();
    for (String file : sourceFiles) {
      if (file.isEmpty()) {
        throw new IllegalArgumentException("sourceFile must not be empty");
      }
    }
    copybookPaths = copybookPaths != null ? List.copyOf(copybookPaths) : List.of();
    programArgs = programArgs != null ? List.copyOf(programArgs) : List.of();
    classpathEntries = classpathEntries != null ? List.copyOf(classpathEntries) : List.of();
    if (packageName != null && !JavaSourceCompiler.isValidPackageName(packageName)) {
      throw new IllegalArgumentException("Invalid Java package name: '" + packageName + "'");
    }
    if (encoding != null) {
      encoding = CblEncoding.of(encoding).name();
    }
    if (command == Command.BUILD) {
      Objects.requireNonNull(outputDir, "outputDir");
    } else if (outputDir != null) {
      throw new IllegalArgumentException("outputDir must be null for " + command + " command");
    }
    if (command != Command.RUN && !programArgs.isEmpty()) {
      throw new IllegalArgumentException("programArgs are only supported for RUN command");
    }
    if (command != Command.RUN && encoding != null) {
      throw new IllegalArgumentException("encoding is only supported for RUN command");
    }
    if ((command == Command.CLASSPATH || command == Command.HELP)
        && (!sourceFiles.isEmpty()
            || !copybookPaths.isEmpty()
            || !classpathEntries.isEmpty()
            || packageName != null)) {
      throw new IllegalArgumentException(
          command + " command does not accept source, copybook, package, or classpath options");
    }
  }

  public String sourceFile() {
    return sourceFiles.isEmpty() ? null : sourceFiles.get(0);
  }

  private static CliOptions helpOptions() {
    return new CliOptions(
        Command.HELP,
        List.of(),
        null,
        SourceFormat.FIXED,
        false,
        false,
        null,
        false,
        null,
        false,
        null,
        false,
        List.of(),
        List.of(),
        null,
        List.of(),
        null);
  }

  public static CliOptions parse(String[] args) throws ParseException {
    if (args == null || args.length == 0) {
      throw new ParseException("Missing command. Expected 'build', 'run', or 'classpath'.");
    }
    for (String arg : args) {
      if (arg == null) {
        throw new ParseException("Command-line arguments must not contain null values.");
      }
    }

    if (args[0].equals("-h") || args[0].equals("--help")) {
      return helpOptions();
    }

    Command command =
        switch (args[0]) {
          case "build" -> Command.BUILD;
          case "run" -> Command.RUN;
          case "classpath" -> Command.CLASSPATH;
          case "" ->
              throw new ParseException("Missing command. Expected 'build', 'run', or 'classpath'.");
          default -> {
            if (args[0].startsWith("-")) {
              throw new ParseException(
                  "Unknown option '"
                      + args[0]
                      + "'. Expected command 'build', 'run', or 'classpath'.");
            }
            throw new ParseException(
                "Unknown command '" + args[0] + "'. Expected 'build', 'run', or 'classpath'.");
          }
        };

    if (command == Command.CLASSPATH) {
      if (args.length > 1) {
        if (args[1].equals("-h") || args[1].equals("--help")) {
          return helpOptions();
        }
        throw new ParseException("Unexpected argument '" + args[1] + "' for 'classpath' command.");
      }
      return new CliOptions(
          Command.CLASSPATH,
          List.of(),
          null,
          SourceFormat.FIXED,
          false,
          false,
          null,
          false,
          null,
          false,
          null,
          false,
          List.of(),
          List.of(),
          null,
          List.of(),
          null);
    }

    List<String> sourceFiles = new ArrayList<>();
    Path outputDir = null;
    boolean seenOutputDir = false;
    SourceFormat sourceFormat = SourceFormat.FIXED;
    boolean seenFormat = false;
    Path configFile = null;
    boolean noConfig = false;
    String profile = null;
    boolean compile = false;
    Path jarFile = null;
    boolean copyRuntime = false;
    List<Path> copybookPaths = new ArrayList<>();
    List<String> programArgs = new ArrayList<>();
    String packageName = null;
    List<Path> classpathEntries = new ArrayList<>();
    String encoding = null;

    for (int i = 1; i < args.length; i++) {
      String arg = args[i];
      if (arg.equals("--")) {
        if (command != Command.RUN) {
          throw new ParseException(
              "Option '--' (program arguments) is only supported for the 'run' command.");
        }
        programArgs.addAll(Arrays.asList(args).subList(i + 1, args.length));
        break;
      } else if (arg.equals("-o")) {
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
        outputDir = parsePathArg(dirArg, "output directory");
        seenOutputDir = true;
      } else if (arg.equals("-I")
          || arg.equals("--copybook-path")
          || arg.startsWith("--copybook-path=")) {
        String flag = arg.equals("-I") ? "-I" : "--copybook-path";
        String val = extractFlagValue(arg, flag, args, i);
        if (arg.equals(flag)) {
          i++;
        }
        copybookPaths.add(parsePathArg(val, "copybook path"));
      } else if (arg.equals("--package") || arg.startsWith("--package=")) {
        if (packageName != null) {
          throw new ParseException("Duplicate option '--package'.");
        }
        String val = extractFlagValue(arg, "--package", args, i);
        if (arg.equals("--package")) {
          i++;
        }
        if (!JavaSourceCompiler.isValidPackageName(val)) {
          throw new ParseException("Invalid Java package name '" + val + "'.");
        }
        packageName = val;
      } else if (arg.equals("-cp") || arg.equals("--classpath") || arg.startsWith("--classpath=")) {
        String flag = arg.equals("-cp") ? "-cp" : "--classpath";
        String val = extractFlagValue(arg, flag, args, i);
        if (arg.equals(flag)) {
          i++;
        }
        String[] segments = val.split(Pattern.quote(File.pathSeparator), -1);
        int added = 0;
        for (String seg : segments) {
          if (!seg.isEmpty()) {
            classpathEntries.add(parsePathArg(seg, "classpath entry"));
            added++;
          }
        }
        if (added == 0) {
          throw new ParseException(
              "Value for '" + flag + "' must contain at least one classpath entry.");
        }
      } else if (arg.equals("--free")) {
        if (seenFormat) {
          throw new ParseException("Duplicate or conflicting source format option '" + arg + "'.");
        }
        sourceFormat = SourceFormat.FREE;
        seenFormat = true;
      } else if (arg.equals("--fixed")) {
        if (seenFormat) {
          throw new ParseException("Duplicate or conflicting source format option '" + arg + "'.");
        }
        sourceFormat = SourceFormat.FIXED;
        seenFormat = true;
      } else if (arg.equals("--format")) {
        if (seenFormat) {
          throw new ParseException("Duplicate or conflicting source format option '" + arg + "'.");
        }
        if (i + 1 >= args.length) {
          throw new ParseException(
              "Missing source format after '--format'. Expected 'fixed' or 'free'.");
        }
        sourceFormat = parseFormatValue(args[++i], "'--format'");
        seenFormat = true;
      } else if (arg.startsWith("--format=")) {
        if (seenFormat) {
          throw new ParseException("Duplicate or conflicting source format option '" + arg + "'.");
        }
        sourceFormat = parseFormatValue(arg.substring("--format=".length()), "'--format='");
        seenFormat = true;
      } else if (arg.equals("--config") || arg.startsWith("--config=")) {
        if (configFile != null) {
          throw new ParseException("Duplicate option '--config'.");
        }
        if (noConfig) {
          throw new ParseException("Options '--config' and '--no-config' are mutually exclusive.");
        }
        String val = extractFlagValue(arg, "--config", args, i);
        if (arg.equals("--config")) {
          i++;
        }
        configFile = parsePathArg(val, "config file");
      } else if (arg.equals("--no-config")) {
        if (noConfig) {
          throw new ParseException("Duplicate option '--no-config'.");
        }
        if (configFile != null) {
          throw new ParseException("Options '--config' and '--no-config' are mutually exclusive.");
        }
        noConfig = true;
      } else if (arg.equals("--profile") || arg.startsWith("--profile=")) {
        if (profile != null) {
          throw new ParseException("Duplicate option '--profile'.");
        }
        String val = extractFlagValue(arg, "--profile", args, i);
        if (arg.equals("--profile")) {
          i++;
        }
        if (val.isBlank() || !val.equals(val.trim()) || CblangConfig.containsProfileControl(val)) {
          throw new ParseException(
              "Profile name must not be blank, have leading/trailing whitespace, or contain control"
                  + " characters.");
        }
        profile = val;
      } else if (arg.equals("--compile")) {
        if (command == Command.RUN) {
          throw new ParseException("Option '--compile' is only supported for the 'build' command.");
        }
        if (compile) {
          throw new ParseException("Duplicate option '--compile'.");
        }
        if (jarFile != null) {
          throw new ParseException("Options '--compile' and '--jar' are mutually exclusive.");
        }
        compile = true;
      } else if (arg.equals("--jar") || arg.startsWith("--jar=")) {
        if (command == Command.RUN) {
          throw new ParseException("Option '--jar' is only supported for the 'build' command.");
        }
        if (jarFile != null) {
          throw new ParseException("Duplicate option '--jar'.");
        }
        if (compile) {
          throw new ParseException("Options '--compile' and '--jar' are mutually exclusive.");
        }
        String val = extractFlagValue(arg, "--jar", args, i);
        if (arg.equals("--jar")) {
          i++;
        }
        jarFile = parsePathArg(val, "JAR file");
      } else if (arg.equals("--copy-runtime")) {
        if (command == Command.RUN) {
          throw new ParseException(
              "Option '--copy-runtime' is only supported for the 'build' command.");
        }
        if (copyRuntime) {
          throw new ParseException("Duplicate option '--copy-runtime'.");
        }
        copyRuntime = true;
      } else if (arg.equals("--encoding") || arg.startsWith("--encoding=")) {
        if (command == Command.BUILD) {
          throw new ParseException("Option '--encoding' is only supported for the 'run' command.");
        }
        if (encoding != null) {
          throw new ParseException("Duplicate option '--encoding'.");
        }
        String val = extractFlagValue(arg, "--encoding", args, i);
        if (arg.equals("--encoding")) {
          i++;
        }
        try {
          encoding = CblEncoding.of(val).name();
        } catch (IllegalArgumentException e) {
          throw new ParseException(e.getMessage());
        }
      } else if (arg.equals("-h") || arg.equals("--help")) {
        return helpOptions();
      } else if (arg.startsWith("-")) {
        throw new ParseException("Unknown option '" + arg + "' for '" + args[0] + "' command.");
      } else {
        if (arg.isEmpty()) {
          throw new ParseException("Source file path must not be empty.");
        }
        sourceFiles.add(arg);
      }
    }

    if (command == Command.BUILD && outputDir == null) {
      outputDir = Path.of(".");
    }
    return new CliOptions(
        command,
        sourceFiles,
        outputDir,
        sourceFormat,
        seenOutputDir,
        seenFormat,
        configFile,
        noConfig,
        profile,
        compile,
        jarFile,
        copyRuntime,
        copybookPaths,
        programArgs,
        packageName,
        classpathEntries,
        encoding);
  }

  private static String extractFlagValue(String arg, String flag, String[] args, int index)
      throws ParseException {
    String val;
    if (arg.equals(flag)) {
      if (index + 1 >= args.length) {
        throw new ParseException("Missing value after '" + flag + "'.");
      }
      val = args[index + 1];
      if (val.startsWith("-")) {
        throw new ParseException("Missing value after '" + flag + "' (found '" + val + "').");
      }
    } else {
      val = arg.substring(flag.length() + 1);
    }
    if (val.isEmpty()) {
      throw new ParseException("Value for '" + flag + "' must not be empty.");
    }
    return val;
  }

  private static Path parsePathArg(String raw, String label) throws ParseException {
    try {
      return Path.of(raw);
    } catch (InvalidPathException e) {
      throw new ParseException("Invalid " + label + " path '" + raw + "': " + e.getMessage());
    }
  }

  private static SourceFormat parseFormatValue(String value, String flagLabel)
      throws ParseException {
    if (value.isEmpty()) {
      throw new ParseException(
          "Missing source format after " + flagLabel + ". Expected 'fixed' or 'free'.");
    }
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "fixed" -> SourceFormat.FIXED;
      case "free" -> SourceFormat.FREE;
      default ->
          throw new ParseException(
              "Invalid source format '" + value + "'. Expected 'fixed' or 'free'.");
    };
  }

  public static String usage() {
    return """
    Usage:
      cblang build [<file.cbl>...] [-o <output-dir>] [--free | --fixed | --format <fixed|free>] [-I <dir> | --copybook-path <dir>]... [--package <java.pkg>] [-cp <classpath> | --classpath <classpath>]... [--config <file> | --no-config] [--profile <name>] [--compile | --jar <out.jar>] [--copy-runtime]
      cblang run [<file.cbl>...] [--free | --fixed | --format <fixed|free>] [-I <dir> | --copybook-path <dir>]... [--package <java.pkg>] [-cp <classpath> | --classpath <classpath>]... [--config <file> | --no-config] [--profile <name>] [--encoding <ascii|ibm-037|ibm-1047>] [-- <program-args>...]
      cblang classpath
      cblang --help | -h\
    """;
  }
}
