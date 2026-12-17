package dev.cblang.cli;

import dev.cblang.ast.Program;
import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JarPackager;
import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.compiler.ProgramRunner;
import dev.cblang.compiler.RuntimeClasspath;
import dev.cblang.compiler.TempDirectories;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.frontend.CopybookExpander;
import dev.cblang.frontend.CopybookResolver;
import dev.cblang.frontend.Lexer;
import dev.cblang.frontend.PreprocessedSource;
import dev.cblang.frontend.SourceFormat;
import dev.cblang.frontend.SourcePreprocessor;
import dev.cblang.frontend.Token;
import dev.cblang.parser.Parser;
import dev.cblang.runtime.config.CblangConfig;
import dev.cblang.runtime.config.TomlParseException;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.PrintStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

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

  private static int execute(
      String[] args, PrintStream out, PrintStream err, boolean inheritStdIo) {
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

    if (options.command() == CliOptions.Command.HELP) {
      out.println(CliOptions.usage());
      return EXIT_OK;
    }

    if (options.command() == CliOptions.Command.CLASSPATH) {
      try {
        out.println(RuntimeClasspath.runtimeJar().toAbsolutePath().normalize());
        return EXIT_OK;
      } catch (IllegalStateException e) {
        err.println("error: " + e.getMessage());
        return EXIT_ERROR;
      }
    }

    // Discover and load cblang.toml (CWD only unless --config / --no-config is set).
    CblangConfig config;
    CblangConfig unmergedConfig = null;
    boolean configLoaded = false;
    Path loadedConfigPath = null;
    if (options.noConfig()) {
      config = CblangConfig.defaults();
    } else if (options.configFile() != null) {
      Path cfgPath = options.configFile();
      if (!Files.exists(cfgPath)) {
        err.println("error: config file not found: " + cfgPath);
        return EXIT_ERROR;
      }
      if (!Files.isRegularFile(cfgPath)) {
        err.println("error: config path is not a regular file: " + cfgPath);
        return EXIT_ERROR;
      }
      try {
        unmergedConfig = CblangConfig.load(cfgPath);
        config = unmergedConfig;
        loadedConfigPath = cfgPath;
        configLoaded = true;
        Path cfgParent = cfgPath.normalize().getParent();
        if (cfgParent != null) {
          config = config.resolveRelativePaths(cfgParent);
        }
      } catch (TomlParseException e) {
        err.println("error: failed to parse config file '" + cfgPath + "': " + e.getMessage());
        return EXIT_ERROR;
      } catch (IOException e) {
        err.println("error: failed to read config file '" + cfgPath + "': " + describeIoError(e));
        return EXIT_ERROR;
      }
    } else {
      Path cwdConfig = Path.of("cblang.toml");
      if (Files.isRegularFile(cwdConfig)) {
        try {
          unmergedConfig = CblangConfig.load(cwdConfig);
          config = unmergedConfig;
          loadedConfigPath = cwdConfig;
          configLoaded = true;
        } catch (TomlParseException e) {
          err.println("error: failed to parse './cblang.toml': " + e.getMessage());
          return EXIT_ERROR;
        } catch (IOException e) {
          err.println("error: failed to read './cblang.toml': " + describeIoError(e));
          return EXIT_ERROR;
        }
      } else {
        config = CblangConfig.defaults();
      }
    }

    if (options.profile() != null) {
      if (!configLoaded) {
        err.println(
            "error: profile '" + options.profile() + "' specified but no cblang.toml was loaded");
        return EXIT_ERROR;
      }
      try {
        config = config.withProfile(options.profile());
      } catch (IllegalArgumentException e) {
        err.println("error: " + e.getMessage());
        return EXIT_ERROR;
      }
    }

    // Resolve effective SourceFormat: CLI > active config > FIXED.
    SourceFormat effectiveFormat;
    if (options.explicitFormat()) {
      effectiveFormat = options.sourceFormat();
    } else if (config.compiler().format() != null && !config.compiler().format().isBlank()) {
      String rawFmt = config.compiler().format().trim().toLowerCase(Locale.ROOT);
      switch (rawFmt) {
        case "fixed" -> effectiveFormat = SourceFormat.FIXED;
        case "free" -> effectiveFormat = SourceFormat.FREE;
        default -> {
          err.println(
              "error: invalid compiler.format '"
                  + config.compiler().format()
                  + "' in cblang.toml (expected 'fixed' or 'free')");
          return EXIT_ERROR;
        }
      }
    } else {
      effectiveFormat = SourceFormat.FIXED;
    }

    // Resolve effective Java package (CLI > profile > base > "").
    String effectivePackage;
    if (options.packageName() != null) {
      effectivePackage = options.packageName();
    } else if (config.compiler().packageName() != null
        && !config.compiler().packageName().isEmpty()) {
      String cfgPkg = config.compiler().packageName();
      if (!JavaSourceCompiler.isValidPackageName(cfgPkg)) {
        err.println("error: invalid compiler.package '" + cfgPkg + "' in cblang.toml");
        return EXIT_ERROR;
      }
      effectivePackage = cfgPkg;
    } else {
      effectivePackage = "";
    }

    Path outputJar =
        options.jarFile() != null ? options.jarFile().toAbsolutePath().normalize() : null;
    Path effectiveOutputDir = Path.of(".");
    if (options.command() == CliOptions.Command.BUILD) {
      if (options.explicitOutputDir()) {
        effectiveOutputDir = options.outputDir();
      } else if (config.compiler().outputDir() != null
          && !config.compiler().outputDir().isBlank()) {
        try {
          effectiveOutputDir = Path.of(config.compiler().outputDir());
        } catch (InvalidPathException e) {
          err.println(
              "error: invalid compiler.output-dir '"
                  + config.compiler().outputDir()
                  + "': "
                  + e.getMessage());
          return EXIT_ERROR;
        }
      }
    }

    RuntimeCopy runtimeCopy = null;
    if (options.copyRuntime()) {
      Path targetDir = effectiveOutputDir.toAbsolutePath();
      if (outputJar != null) {
        targetDir = options.explicitOutputDir() ? targetDir.normalize() : outputJar.getParent();
      }
      if (targetDir == null) {
        err.println("error: --jar output '" + options.jarFile() + "' must name a file");
        return EXIT_ERROR;
      }
      try {
        Path runtimeJar = RuntimeClasspath.runtimeJar();
        runtimeCopy = new RuntimeCopy(runtimeJar, targetDir.resolve(runtimeJar.getFileName()));
      } catch (IllegalStateException e) {
        err.println("error: " + e.getMessage());
        return EXIT_ERROR;
      }
    }

    List<Path> extraClasspath =
        resolveExtraClasspath(config, options.classpathEntries(), outputJar, runtimeCopy, err);
    if (extraClasspath == null) {
      return EXIT_ERROR;
    }

    // Build 5-tier CopybookResolver.
    CopybookResolver copybookResolver =
        buildCopybookResolver(options.copybookPaths(), config, extraClasspath, err);
    if (copybookResolver == null) {
      return EXIT_ERROR;
    }

    // Resolve effective source file(s) and entrypoint.
    List<String> sourceFiles;
    String runEntrySource = null;
    if (options.command() == CliOptions.Command.BUILD) {
      if (!options.sourceFiles().isEmpty()) {
        sourceFiles = deduplicateSources(options.sourceFiles(), null);
      } else if (!config.project().sources().isEmpty()) {
        sourceFiles = deduplicateSources(config.project().sources(), config.project().entrypoint());
      } else if (config.project().entrypoint() != null
          && !config.project().entrypoint().isBlank()) {
        sourceFiles = List.of(config.project().entrypoint());
      } else {
        err.println("error: Missing required COBOL source file.");
        err.println(CliOptions.usage());
        return EXIT_ERROR;
      }
    } else {
      if (!options.sourceFiles().isEmpty()) {
        runEntrySource = options.sourceFiles().get(0);
        sourceFiles = List.of(runEntrySource);
      } else {
        List<String> dedupedConfigSources = deduplicateSources(config.project().sources(), null);
        if (config.project().entrypoint() != null && !config.project().entrypoint().isBlank()) {
          runEntrySource = config.project().entrypoint();
        } else if (dedupedConfigSources.size() == 1) {
          runEntrySource = dedupedConfigSources.get(0);
        } else if (dedupedConfigSources.size() > 1) {
          err.println(
              "error: project.entrypoint must be set in cblang.toml when project.sources contains"
                  + " multiple files");
          return EXIT_ERROR;
        } else {
          err.println("error: Missing required COBOL source file.");
          err.println(CliOptions.usage());
          return EXIT_ERROR;
        }
        if (!dedupedConfigSources.isEmpty()) {
          sourceFiles = deduplicateSources(dedupedConfigSources, runEntrySource);
        } else {
          sourceFiles = List.of(runEntrySource);
        }
      }
    }

    // Transpile all resolved source files before creating output dirs or writing any files.
    List<TranspiledUnit> transpiledUnits = new ArrayList<>(sourceFiles.size());
    List<GeneratedJava> generatedUnits = new ArrayList<>(sourceFiles.size());
    Map<Path, String> sourceToClass = new LinkedHashMap<>();
    Set<Path> consumedCopybooks = new LinkedHashSet<>();
    Map<String, TranspiledUnit> seenClasses = new LinkedHashMap<>();
    for (String sourceFile : sourceFiles) {
      TranspiledUnit unit =
          transpileSource(
              sourceFile,
              effectiveFormat,
              copybookResolver,
              extraClasspath,
              effectivePackage,
              consumedCopybooks,
              err);
      if (unit == null) {
        return EXIT_ERROR;
      }
      GeneratedJava generated = unit.generated();
      TranspiledUnit previous =
          seenClasses.putIfAbsent(generated.fqcn().toLowerCase(Locale.ROOT), unit);
      if (previous != null) {
        err.println(
            "error: duplicate generated Java class '"
                + generated.fqcn()
                + "' produced by '"
                + sourceFile
                + "' conflicts with '"
                + previous.generated().fqcn()
                + "' produced by '"
                + previous.sourceFile()
                + "'");
        return EXIT_ERROR;
      }
      transpiledUnits.add(unit);
      generatedUnits.add(generated);
      sourceToClass.put(Path.of(sourceFile).toAbsolutePath().normalize(), generated.fqcn());
    }
    if (transpiledUnits.size() > 1) {
      for (TranspiledUnit unit : transpiledUnits) {
        for (AnalyzedProgram.ReferencedInteropType rt : unit.analyzed().referencedInteropTypes()) {
          for (TranspiledUnit other : transpiledUnits) {
            if (other == unit) {
              continue;
            }
            String reason =
                SemanticAnalyzer.describeProgramIdShadowing(
                    rt.javaSourceTypeName(),
                    rt.binaryName(),
                    other.generated().className(),
                    other.generated().fqcn());
            if (reason != null) {
              err.println(
                  "error: "
                      + unit.sourceFile()
                      + ": referenced Java class '"
                      + rt.javaSourceTypeName()
                      + "' "
                      + reason
                      + " from '"
                      + other.sourceFile()
                      + "'");
              return EXIT_ERROR;
            }
          }
        }
      }
    }

    if (options.command() == CliOptions.Command.BUILD) {
      String mainClass = null;
      if (generatedUnits.size() == 1) {
        mainClass = generatedUnits.get(0).fqcn();
      } else if (options.sourceFiles().isEmpty()
          && config.project().entrypoint() != null
          && !config.project().entrypoint().isBlank()) {
        try {
          mainClass =
              sourceToClass.get(
                  Path.of(config.project().entrypoint()).toAbsolutePath().normalize());
        } catch (InvalidPathException ignored) {
          // Invalid entrypoint path; mainClass remains null.
        }
      }

      List<BuildInput> buildInputs =
          collectBuildInputs(transpiledUnits, consumedCopybooks, loadedConfigPath);

      return executeBuild(
          options,
          generatedUnits,
          effectiveOutputDir,
          runtimeCopy,
          mainClass,
          extraClasspath,
          loadedConfigPath,
          unmergedConfig,
          buildInputs,
          err);
    }

    String entryClassName;
    try {
      entryClassName =
          sourceToClass.getOrDefault(
              Path.of(runEntrySource).toAbsolutePath().normalize(), generatedUnits.get(0).fqcn());
    } catch (InvalidPathException ignored) {
      entryClassName = generatedUnits.get(0).fqcn();
    }

    Map<String, String> forwardedProps = new LinkedHashMap<>();
    if (options.noConfig()) {
      forwardedProps.put("cblang.noConfig", "true");
    } else if (options.configFile() != null) {
      forwardedProps.put(
          "cblang.config", options.configFile().toAbsolutePath().normalize().toString());
    }
    if (options.profile() != null) {
      forwardedProps.put("cblang.profile", options.profile());
    }
    ProgramRunner.RunOptions runOptions =
        new ProgramRunner.RunOptions(extraClasspath, forwardedProps, options.programArgs());

    return executeRun(generatedUnits, entryClassName, runOptions, out, err, inheritStdIo);
  }

  private static List<String> deduplicateSources(List<String> sources, String entrySource) {
    List<String> combined = new ArrayList<>(sources.size() + 1);
    Set<Path> seenNormalized = new LinkedHashSet<>();
    for (String src : sources) {
      addUniqueSource(src, combined, seenNormalized);
    }
    if (entrySource != null && !entrySource.isBlank()) {
      addUniqueSource(entrySource, combined, seenNormalized);
    }
    return combined;
  }

  private static void addUniqueSource(String source, List<String> out, Set<Path> seenNormalized) {
    try {
      Path norm = Path.of(source).toAbsolutePath().normalize();
      if (seenNormalized.add(norm)) {
        out.add(source);
      }
    } catch (InvalidPathException e) {
      out.add(source);
    }
  }

  private record RuntimeCopy(Path source, Path target) {}

  private static List<Path> resolveExtraClasspath(
      CblangConfig config,
      List<Path> cliClasspath,
      Path outputJar,
      RuntimeCopy runtimeCopy,
      PrintStream err) {
    Set<Path> entries = new LinkedHashSet<>();
    for (Path entry : cliClasspath) {
      if (!addExplicitClasspathEntry(
          entries, entry, outputJar, runtimeCopy, "-cp/--classpath", err)) {
        return null;
      }
    }
    for (String raw : config.libraries().classpath()) {
      try {
        if (!addExplicitClasspathEntry(
            entries, Path.of(raw), outputJar, runtimeCopy, "libraries.classpath", err)) {
          return null;
        }
      } catch (InvalidPathException e) {
        err.println("error: invalid libraries.classpath entry '" + raw + "': " + e.getMessage());
        return null;
      }
    }
    for (String rawDir : config.libraries().libDirs()) {
      Path dir;
      try {
        dir = Path.of(rawDir);
      } catch (InvalidPathException e) {
        err.println("error: invalid libraries.lib-dirs entry '" + rawDir + "': " + e.getMessage());
        return null;
      }
      if (!Files.isDirectory(dir)) {
        continue;
      }
      try (Stream<Path> stream = Files.list(dir)) {
        List<Path> jars =
            stream
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                .toList();
        for (Path jar : jars) {
          Path normalizedJar = jar.toAbsolutePath().normalize();
          if (normalizedJar.equals(outputJar)) {
            continue;
          }
          if (isSamePath(normalizedJar, outputJar)) {
            reportJarClasspathCollision(outputJar, jar, "libraries.lib-dirs", err);
            return null;
          }
          if (runtimeCopy != null && isRuntimeCopyTarget(runtimeCopy.target(), normalizedJar)) {
            // A rebuild can rediscover its own runtime copy, but not an unrelated input JAR.
            if (Files.mismatch(runtimeCopy.source(), normalizedJar) == -1) {
              continue;
            }
            reportRuntimeClasspathCollision(runtimeCopy, normalizedJar, "libraries.lib-dirs", err);
            return null;
          }
          entries.add(normalizedJar);
        }
      } catch (IOException e) {
        err.println(
            "error: failed to scan libraries.lib-dirs '" + rawDir + "': " + describeIoError(e));
        return null;
      }
    }
    return new ArrayList<>(entries);
  }

  private static boolean addExplicitClasspathEntry(
      Set<Path> entries,
      Path entry,
      Path outputJar,
      RuntimeCopy runtimeCopy,
      String source,
      PrintStream err) {
    Path normalized = entry.toAbsolutePath().normalize();
    if (isSamePath(normalized, outputJar)) {
      reportJarClasspathCollision(outputJar, entry, source, err);
      return false;
    }
    if (runtimeCopy != null && isRuntimeCopyTarget(runtimeCopy.target(), normalized)) {
      reportRuntimeClasspathCollision(runtimeCopy, entry, source, err);
      return false;
    }
    entries.add(normalized);
    return true;
  }

  private static void reportJarClasspathCollision(
      Path outputJar, Path entry, String source, PrintStream err) {
    err.println(
        "error: "
            + source
            + " entry '"
            + entry
            + "' refers to the --jar output '"
            + outputJar
            + "'");
  }

  private static void reportRuntimeClasspathCollision(
      RuntimeCopy runtimeCopy, Path entry, String source, PrintStream err) {
    err.println(
        "error: --copy-runtime destination '"
            + runtimeCopy.target()
            + "' conflicts with "
            + source
            + " entry '"
            + entry
            + "'");
  }

  private static boolean isSamePath(Path entry, Path other) {
    if (other == null) {
      return false;
    }
    if (entry.equals(other)) {
      return true;
    }
    try {
      return Files.isSameFile(entry, other);
    } catch (IOException ignored) {
      // One of the paths may not exist yet; aliases are only checked when they can be resolved.
      return false;
    }
  }

  private static boolean isRuntimeCopyTarget(Path target, Path other) {
    if (isSamePath(target, other)) {
      return true;
    }
    try {
      // Classpath reads and JAR creation follow symlinks; the copy replaces the destination entry.
      Path copyPath = resolveJarPath(target.getParent()).resolve(target.getFileName()).normalize();
      return (other.getParent() != null
              && copyPath.equals(resolveJarPath(other.getParent()).resolve(other.getFileName())))
          || isSamePath(copyPath, resolveJarPath(other));
    } catch (IOException ignored) {
      return false;
    }
  }

  private static Path resolveJarPath(Path path) throws IOException {
    try {
      return path.toRealPath();
    } catch (NoSuchFileException e) {
      if (path.getParent() == null) {
        throw e;
      }
      // Resolve existing ancestors even when the destination does not exist yet.
      Path parent = resolveJarPath(path.getParent());
      Path resolved = parent.resolve(path.getFileName()).normalize();
      return Files.isSymbolicLink(resolved)
          ? resolveJarPath(parent.resolve(Files.readSymbolicLink(resolved)))
          : resolved;
    }
  }

  private static CopybookResolver buildCopybookResolver(
      List<Path> cliCopybookPaths,
      CblangConfig config,
      List<Path> extraClasspath,
      PrintStream err) {
    Map<String, Path> configLibraries = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : config.copybooks().libraries().entrySet()) {
      try {
        configLibraries.put(entry.getKey(), Path.of(entry.getValue()));
      } catch (InvalidPathException e) {
        err.println(
            "error: invalid copybooks.libraries path '"
                + entry.getValue()
                + "' for '"
                + entry.getKey()
                + "': "
                + e.getMessage());
        return null;
      }
    }
    List<Path> configPaths = new ArrayList<>(config.copybooks().paths().size());
    for (String raw : config.copybooks().paths()) {
      try {
        configPaths.add(Path.of(raw));
      } catch (InvalidPathException e) {
        err.println("error: invalid copybooks.paths entry '" + raw + "': " + e.getMessage());
        return null;
      }
    }
    return new CopybookResolver(
        cliCopybookPaths, configLibraries, configPaths, System::getenv, extraClasspath);
  }

  private record BuildInput(String kind, Path path) {}

  private static List<BuildInput> collectBuildInputs(
      List<TranspiledUnit> transpiledUnits, Set<Path> consumedCopybooks, Path loadedConfigPath) {
    List<BuildInput> inputs =
        new ArrayList<>(
            transpiledUnits.size() + consumedCopybooks.size() + (loadedConfigPath != null ? 1 : 0));
    for (TranspiledUnit unit : transpiledUnits) {
      inputs.add(new BuildInput("source file", unit.resolvedSourcePath()));
    }
    for (Path copybook : consumedCopybooks) {
      inputs.add(new BuildInput("copybook", toIdentityPath(copybook)));
    }
    if (loadedConfigPath != null) {
      inputs.add(new BuildInput("config file", toIdentityPath(loadedConfigPath)));
    }
    return inputs;
  }

  private static Path toIdentityPath(Path path) {
    try {
      return path.toRealPath();
    } catch (IOException ignored) {
      return path.toAbsolutePath();
    }
  }

  private static boolean checkBuildInputCollisions(
      Path outputJar,
      Path rawJarOption,
      RuntimeCopy runtimeCopy,
      List<BuildInput> buildInputs,
      PrintStream err) {
    if (outputJar != null) {
      for (BuildInput input : buildInputs) {
        if (isSamePath(input.path(), outputJar)) {
          err.println(
              "error: --jar output '"
                  + rawJarOption
                  + "' refers to "
                  + input.kind()
                  + " '"
                  + input.path()
                  + "'");
          return false;
        }
      }
    }
    if (runtimeCopy != null) {
      for (BuildInput input : buildInputs) {
        if (isRuntimeCopyTarget(runtimeCopy.target(), input.path())) {
          err.println(
              "error: --copy-runtime destination '"
                  + runtimeCopy.target()
                  + "' conflicts with "
                  + input.kind()
                  + " '"
                  + input.path()
                  + "'");
          return false;
        }
      }
    }
    return true;
  }

  private record TranspiledUnit(
      String sourceFile,
      Path resolvedSourcePath,
      AnalyzedProgram analyzed,
      GeneratedJava generated) {}

  private static TranspiledUnit transpileSource(
      String sourceFile,
      SourceFormat format,
      CopybookResolver copybookResolver,
      List<Path> extraClasspath,
      String packageName,
      Set<Path> consumedCopybooks,
      PrintStream err) {
    Path sourcePath;
    try {
      sourcePath = Path.of(sourceFile);
    } catch (InvalidPathException e) {
      err.println("error: invalid source file path '" + sourceFile + "': " + e.getMessage());
      return null;
    }

    if (!Files.exists(sourcePath)) {
      err.println("error: source file not found: " + sourceFile);
      return null;
    }
    if (Files.isDirectory(sourcePath)) {
      err.println("error: source path is a directory, not a file: " + sourceFile);
      return null;
    }
    if (!Files.isRegularFile(sourcePath)) {
      err.println("error: source path is not a regular file: " + sourceFile);
      return null;
    }
    if (!Files.isReadable(sourcePath)) {
      err.println("error: source file is not readable: " + sourceFile);
      return null;
    }

    String rawSource;
    try {
      rawSource = Files.readString(sourcePath, StandardCharsets.UTF_8);
    } catch (CharacterCodingException e) {
      err.println("error: source file is not valid UTF-8: " + sourceFile);
      return null;
    } catch (IOException e) {
      err.println("error: failed to read source file '" + sourceFile + "': " + describeIoError(e));
      return null;
    }
    // Strip a leading UTF-8 BOM so Line 1 fixed-format column alignment is preserved.
    if (!rawSource.isEmpty() && rawSource.charAt(0) == '\uFEFF') {
      rawSource = rawSource.substring(1);
    }

    DiagnosticBag diagnostics = new DiagnosticBag();
    PreprocessedSource preprocessed =
        SourcePreprocessor.preprocess(sourceFile, rawSource, format, diagnostics);
    preprocessed =
        CopybookExpander.expand(
            preprocessed,
            sourcePath.toAbsolutePath().normalize(),
            copybookResolver,
            diagnostics,
            consumedCopybooks::add);
    List<Token> tokens = Lexer.tokenize(preprocessed, diagnostics);
    Program ast = Parser.parse(tokens, diagnostics);

    AnalyzedProgram analyzed = null;
    if (!diagnostics.hasErrors()) {
      analyzed = SemanticAnalyzer.analyze(ast, diagnostics, extraClasspath, packageName);
    }

    diagnostics.printTo(err);
    if (diagnostics.hasErrors()) {
      return null;
    }

    return new TranspiledUnit(
        sourceFile,
        toIdentityPath(sourcePath),
        analyzed,
        JavaCodeGenerator.generate(analyzed, packageName));
  }

  private static int executeBuild(
      CliOptions options,
      List<GeneratedJava> generatedUnits,
      Path outputDir,
      RuntimeCopy runtimeCopy,
      String mainClass,
      List<Path> extraClasspath,
      Path loadedConfigPath,
      CblangConfig unmergedConfig,
      List<BuildInput> buildInputs,
      PrintStream err) {
    if (options.compile()) {
      if (!checkBuildInputCollisions(null, null, runtimeCopy, buildInputs, err)) {
        return EXIT_ERROR;
      }
      CompileResult compileResult =
          JavaSourceCompiler.compile(generatedUnits, outputDir, extraClasspath);
      for (Diagnostic diagnostic : compileResult.diagnostics()) {
        err.println(diagnostic.format());
      }
      if (!compileResult.success()) {
        if (compileResult.diagnostics().isEmpty()) {
          err.println("error: Java compilation failed");
        }
        return EXIT_ERROR;
      }
      return runtimeCopy != null ? copyRuntimeJar(runtimeCopy, err) : EXIT_OK;
    }

    if (options.jarFile() != null) {
      Path normalizedJar = options.jarFile().toAbsolutePath().normalize();
      Path runtimeJar;
      if (runtimeCopy != null) {
        runtimeJar = runtimeCopy.source();
      } else {
        try {
          runtimeJar = RuntimeClasspath.runtimeJar();
        } catch (IllegalStateException e) {
          // A no-copy build can use the runtime classes from an exploded classpath.
          runtimeJar = null;
        }
      }
      if (runtimeJar != null && isSamePath(runtimeJar, normalizedJar)) {
        err.println(
            "error: --jar output '" + options.jarFile() + "' refers to the bundled runtime JAR");
        return EXIT_ERROR;
      }
      Path jarParent = normalizedJar.getParent();
      Path runtimeJarTarget = runtimeCopy != null ? runtimeCopy.target() : null;
      if (runtimeJarTarget != null && isRuntimeCopyTarget(runtimeJarTarget, normalizedJar)) {
        err.println(
            "error: --copy-runtime destination '"
                + runtimeJarTarget
                + "' refers to the --jar output '"
                + options.jarFile()
                + "'");
        return EXIT_ERROR;
      }
      if (!checkBuildInputCollisions(
          normalizedJar, options.jarFile(), runtimeCopy, buildInputs, err)) {
        return EXIT_ERROR;
      }
      if (generatedUnits.size() > 1 && mainClass == null) {
        if (!options.sourceFiles().isEmpty()) {
          err.println(
              "warning: multiple source files packaged into JAR; omitting Main-Class from MANIFEST.MF");
        } else {
          err.println(
              "warning: multiple source files packaged into JAR without project.entrypoint; omitting Main-Class from MANIFEST.MF");
        }
      }
      String runtimeCpEntry = computeRuntimeClassPath(jarParent, runtimeJarTarget);
      List<String> jarClassPathEntries = new ArrayList<>();
      jarClassPathEntries.add(runtimeCpEntry);
      for (Path absEntry : extraClasspath) {
        String formatted;
        if (jarParent != null) {
          try {
            formatted = encodeRelativeClassPathUri(jarParent.relativize(absEntry));
          } catch (IllegalArgumentException ignored) {
            formatted = absEntry.toUri().toASCIIString();
          }
        } else {
          formatted = absEntry.toUri().toASCIIString();
        }
        if (formatted.isEmpty()) {
          formatted = "./";
        } else if (Files.isDirectory(absEntry) && !formatted.endsWith("/")) {
          formatted = formatted + "/";
        }
        if (!jarClassPathEntries.contains(formatted)) {
          jarClassPathEntries.add(formatted);
        }
      }
      String jarClassPath = String.join(" ", jarClassPathEntries);

      Path tempDir = null;
      try {
        tempDir = Files.createTempDirectory("cblang-jar-");
        CompileResult compileResult =
            JavaSourceCompiler.compile(generatedUnits, tempDir, extraClasspath);
        for (Diagnostic diagnostic : compileResult.diagnostics()) {
          err.println(diagnostic.format());
        }
        if (!compileResult.success()) {
          if (compileResult.diagnostics().isEmpty()) {
            err.println("error: Java compilation failed");
          }
          return EXIT_ERROR;
        }
        byte[] embeddedConfigBytes =
            prepareEmbeddedConfig(loadedConfigPath, unmergedConfig, Path.of(""));
        JarPackager.packageJar(
            tempDir,
            options.jarFile(),
            mainClass,
            jarClassPath,
            embeddedConfigBytes,
            options.profile());
      } catch (IOException e) {
        err.println(
            "error: failed to create JAR '" + options.jarFile() + "': " + describeIoError(e));
        return EXIT_ERROR;
      } finally {
        TempDirectories.deleteRecursively(tempDir);
      }
      return runtimeCopy != null ? copyRuntimeJar(runtimeCopy, err) : EXIT_OK;
    }

    if (!checkBuildInputCollisions(null, null, runtimeCopy, buildInputs, err)) {
      return EXIT_ERROR;
    }

    try {
      Files.createDirectories(outputDir);
    } catch (IOException e) {
      err.println(
          "error: failed to create output directory '" + outputDir + "': " + describeIoError(e));
      return EXIT_ERROR;
    }

    for (GeneratedJava generated : generatedUnits) {
      Path outputFile = outputDir.resolve(generated.relativeJavaPath());
      if (Files.isDirectory(outputFile)) {
        err.println("error: output target is a directory: " + outputFile);
        return EXIT_ERROR;
      }
      try {
        Path parent = outputFile.getParent();
        if (parent != null) {
          Files.createDirectories(parent);
        }
        Files.writeString(outputFile, generated.sourceCode(), StandardCharsets.UTF_8);
      } catch (IOException e) {
        err.println(
            "error: failed to write generated Java file '"
                + outputFile
                + "': "
                + describeIoError(e));
        return EXIT_ERROR;
      }
    }

    return runtimeCopy != null ? copyRuntimeJar(runtimeCopy, err) : EXIT_OK;
  }

  private static int copyRuntimeJar(RuntimeCopy runtimeCopy, PrintStream err) {
    try {
      Files.createDirectories(runtimeCopy.target().getParent());
      Files.copy(runtimeCopy.source(), runtimeCopy.target(), StandardCopyOption.REPLACE_EXISTING);
      return EXIT_OK;
    } catch (IOException e) {
      err.println("error: failed to copy cblang-runtime.jar: " + describeIoError(e));
      return EXIT_ERROR;
    }
  }

  private static int executeRun(
      List<GeneratedJava> generatedUnits,
      String entryClassName,
      ProgramRunner.RunOptions runOptions,
      PrintStream out,
      PrintStream err,
      boolean inheritStdIo) {
    Path tempDir = null;
    try {
      tempDir = Files.createTempDirectory("cblang-run-");
      CompileResult compileResult =
          JavaSourceCompiler.compile(generatedUnits, tempDir, runOptions.extraClasspath());
      for (Diagnostic diagnostic : compileResult.diagnostics()) {
        err.println(diagnostic.format());
      }
      if (!compileResult.success()) {
        if (compileResult.diagnostics().isEmpty()) {
          err.println("error: Java compilation failed for " + entryClassName);
        }
        return EXIT_ERROR;
      }

      // Flush before child JVM launch so COBOL warnings on stderr precede child output.
      err.flush();
      out.flush();

      if (inheritStdIo) {
        return ProgramRunner.run(tempDir, entryClassName, runOptions);
      }
      return ProgramRunner.run(tempDir, entryClassName, runOptions, out, err);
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

  private static String encodeRelativeClassPathUri(Path relPath) {
    StringBuilder sb = new StringBuilder();
    int count = relPath.getNameCount();
    for (int i = 0; i < count; i++) {
      if (i > 0) {
        sb.append('/');
      }
      String seg = relPath.getName(i).toString();
      if (seg.equals(".") || seg.equals("..")) {
        sb.append(seg);
      } else {
        appendPercentEncodedSegment(sb, seg);
      }
    }
    return sb.toString();
  }

  private static void appendPercentEncodedSegment(StringBuilder sb, String segment) {
    byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
    for (byte b : bytes) {
      int c = b & 0xFF;
      if ((c >= 'A' && c <= 'Z')
          || (c >= 'a' && c <= 'z')
          || (c >= '0' && c <= '9')
          || c == '-'
          || c == '.'
          || c == '_'
          || c == '~') {
        sb.append((char) c);
      } else {
        sb.append('%');
        sb.append(Character.toUpperCase(Character.forDigit((c >>> 4) & 0xF, 16)));
        sb.append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
      }
    }
  }

  static byte[] prepareEmbeddedConfig(
      Path loadedConfigPath, CblangConfig unmergedConfig, Path buildCwd) throws IOException {
    if (loadedConfigPath == null) {
      return null;
    }
    Path cwdAbs = buildCwd.toAbsolutePath().normalize();
    Path cfgParentAbs = loadedConfigPath.toAbsolutePath().normalize().getParent();
    if (unmergedConfig != null
        && cfgParentAbs != null
        && cfgParentAbs.startsWith(cwdAbs)
        && !cfgParentAbs.equals(cwdAbs)) {
      Path relPrefix = cwdAbs.relativize(cfgParentAbs);
      return unmergedConfig
          .resolveRelativePaths(relPrefix)
          .toToml()
          .getBytes(StandardCharsets.UTF_8);
    }
    return Files.readAllBytes(loadedConfigPath);
  }

  static String computeRuntimeClassPath(Path jarParent, Path runtimeJarTarget) {
    if (runtimeJarTarget == null) {
      return JarPackager.DEFAULT_RUNTIME_CLASS_PATH;
    }
    if (jarParent != null) {
      try {
        return encodeRelativeClassPathUri(jarParent.relativize(runtimeJarTarget));
      } catch (IllegalArgumentException ignored) {
        // Cross-root or cross-filesystem target; fall back to absolute URI below.
      }
    }
    return runtimeJarTarget.toUri().toASCIIString();
  }

  private static String describeIoError(IOException e) {
    String msg = e.getMessage();
    return (msg != null && !msg.isBlank()) ? msg : e.getClass().getSimpleName();
  }
}
