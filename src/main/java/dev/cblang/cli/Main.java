package dev.cblang.cli;

import dev.cblang.ast.CompilationUnit;
import dev.cblang.ast.Program;
import dev.cblang.codegen.GeneratedJava;
import dev.cblang.codegen.JavaCodeGenerator;
import dev.cblang.compiler.ClassFileInspector;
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
import dev.cblang.runtime.call.CblProgramsIndex;
import dev.cblang.runtime.config.CblangConfig;
import dev.cblang.runtime.config.TomlParseException;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.ClasspathResolver;
import dev.cblang.semantic.SemanticAnalyzer;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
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
        loadedConfigPath = resolveConfigPath(cfgPath);
        configLoaded = true;
        Path cwd = Path.of("");
        RebasePrefix inProject = findInProjectConfigPrefix(loadedConfigPath, cwd);
        if (inProject != null) {
          config =
              config.resolveRelativePaths(inProject.prefix(), inProject.allowLeadingCollapse());
        } else {
          Path cfgParent = loadedConfigPath.getParent();
          if (cfgParent != null && !isSamePath(cfgParent, cwd.toAbsolutePath())) {
            config = config.resolveRelativePaths(cfgParent, false);
          }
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

    Path rawOutputJar = options.jarFile() != null ? options.jarFile().toAbsolutePath() : null;
    Path outputJar = null;
    if (rawOutputJar != null) {
      try {
        outputJar = resolveJarPath(rawOutputJar);
      } catch (IOException e) {
        err.println(
            "error: invalid --jar output '" + options.jarFile() + "': " + describeIoError(e));
        return EXIT_ERROR;
      }
    }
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
      Path targetDir;
      if (outputJar != null && !options.explicitOutputDir()) {
        targetDir = outputJar.getParent();
      } else {
        try {
          targetDir = resolveJarPath(effectiveOutputDir);
        } catch (IOException e) {
          err.println(
              "error: invalid output directory '"
                  + effectiveOutputDir
                  + "': "
                  + describeIoError(e));
          return EXIT_ERROR;
        }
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

    ResolvedClasspath extraClasspath =
        resolveExtraClasspath(
            config, options.classpathEntries(), rawOutputJar, outputJar, runtimeCopy, err);
    if (extraClasspath == null) {
      return EXIT_ERROR;
    }

    // Build 5-tier CopybookResolver.
    CopybookResolver copybookResolver =
        buildCopybookResolver(options.copybookPaths(), config, extraClasspath.lookupPaths(), err);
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
        sourceFiles = deduplicateSources(options.sourceFiles(), runEntrySource);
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

    // Parse all source files into CompilationUnits before semantic analysis so batched and
    // multi-file builds share FQCN collision checks and cross-program static CALL validation.
    List<ParsedSourceProgram> parsedPrograms = new ArrayList<>();
    Set<Path> consumedCopybooks = new LinkedHashSet<>();
    Set<Path> consumedDependencies = new LinkedHashSet<>();
    int targetRelease =
        (options.command() == CliOptions.Command.RUN
                || options.compile()
                || options.jarFile() != null)
            ? JavaSourceCompiler.TARGET_RELEASE
            : 0;
    for (String sourceFile : sourceFiles) {
      List<ParsedSourceProgram> fromFile =
          parseSourceFile(sourceFile, effectiveFormat, copybookResolver, consumedCopybooks, err);
      if (fromFile == null) {
        return EXIT_ERROR;
      }
      parsedPrograms.addAll(fromFile);
    }

    DiagnosticBag batchDiagnostics = new DiagnosticBag();
    List<Program> allTopPrograms = new ArrayList<>(parsedPrograms.size());
    for (ParsedSourceProgram p : parsedPrograms) {
      allTopPrograms.add(p.program());
    }
    List<AnalyzedProgram> analyzedPrograms =
        SemanticAnalyzer.analyzePrograms(
            allTopPrograms,
            batchDiagnostics,
            extraClasspath.lookupPaths(),
            effectivePackage,
            consumedDependencies::add,
            targetRelease);
    batchDiagnostics.printTo(err);
    if (batchDiagnostics.hasErrors()) {
      return EXIT_ERROR;
    }

    List<TranspiledUnit> transpiledUnits = new ArrayList<>(analyzedPrograms.size());
    List<GeneratedJava> generatedUnits = new ArrayList<>(analyzedPrograms.size());
    Map<String, TranspiledUnit> seenClasses = new LinkedHashMap<>();
    for (int i = 0; i < analyzedPrograms.size(); i++) {
      ParsedSourceProgram parsed = parsedPrograms.get(i);
      AnalyzedProgram analyzed = analyzedPrograms.get(i);
      GeneratedJava generated = JavaCodeGenerator.generate(analyzed, effectivePackage);
      TranspiledUnit unit =
          new TranspiledUnit(parsed.sourceFile(), parsed.resolvedSourcePath(), analyzed, generated);
      TranspiledUnit previous =
          seenClasses.putIfAbsent(generated.fqcn().toLowerCase(Locale.ROOT), unit);
      if (previous != null) {
        err.println(
            "error: duplicate generated Java class '"
                + generated.fqcn()
                + "' produced by '"
                + parsed.sourceFile()
                + "' conflicts with '"
                + previous.generated().fqcn()
                + "' produced by '"
                + previous.sourceFile()
                + "'");
        return EXIT_ERROR;
      }
      transpiledUnits.add(unit);
      generatedUnits.add(generated);
    }
    if (transpiledUnits.size() > 1) {
      for (TranspiledUnit unit : transpiledUnits) {
        List<AnalyzedProgram.ReferencedInteropType> allInteropTypes = new ArrayList<>();
        collectReferencedInteropTypes(unit.analyzed(), allInteropTypes);
        for (AnalyzedProgram.ReferencedInteropType rt : allInteropTypes) {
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
      if (generatedUnits.size() == 1 || sourceFiles.size() == 1) {
        mainClass = generatedUnits.get(0).fqcn();
      } else if (options.sourceFiles().isEmpty()
          && config.project().entrypoint() != null
          && !config.project().entrypoint().isBlank()) {
        mainClass = findEntryClassName(transpiledUnits, config.project().entrypoint());
      }

      BuildPreflightInputs buildInputs =
          collectBuildInputs(
              transpiledUnits,
              consumedCopybooks,
              consumedDependencies,
              loadedConfigPath,
              extraClasspath.entries(),
              runtimeCopy,
              err);
      if (buildInputs == null) {
        return EXIT_ERROR;
      }

      return executeBuild(
          options,
          transpiledUnits,
          generatedUnits,
          effectiveOutputDir,
          outputJar,
          runtimeCopy,
          mainClass,
          extraClasspath.lookupPaths(),
          loadedConfigPath,
          unmergedConfig,
          buildInputs,
          err);
    }

    String entryClassName = findEntryClassName(transpiledUnits, runEntrySource);
    if (entryClassName == null) {
      entryClassName = generatedUnits.get(0).fqcn();
    }

    Map<String, String> forwardedProps = new LinkedHashMap<>();
    if (options.noConfig()) {
      forwardedProps.put("cblang.noConfig", "true");
    } else if (options.configFile() != null) {
      forwardedProps.put("cblang.config", loadedConfigPath.toString());
    }
    if (options.profile() != null) {
      forwardedProps.put("cblang.profile", options.profile());
    }
    if (options.encoding() != null) {
      forwardedProps.put("cblang.encoding", options.encoding());
    }
    ProgramRunner.RunOptions runOptions =
        new ProgramRunner.RunOptions(
            extraClasspath.lookupPaths(), forwardedProps, options.programArgs());

    return executeRun(
        transpiledUnits,
        generatedUnits,
        entryClassName,
        extraClasspath.entries(),
        runOptions,
        out,
        err,
        inheritStdIo);
  }

  private record ExistingSource(Path realPath, int outIndex) {}

  private static List<String> deduplicateSources(List<String> sources, String entrySource) {
    List<String> combined = new ArrayList<>(sources.size() + 1);
    List<ExistingSource> seenExisting = new ArrayList<>(sources.size() + 1);
    Set<String> seenMissing = new LinkedHashSet<>();
    for (String src : sources) {
      addUniqueSource(src, false, combined, seenExisting, seenMissing);
    }
    if (entrySource != null && !entrySource.isBlank()) {
      // Prefer the configured entrypoint spelling so sibling COPY resolution uses its parent dir.
      addUniqueSource(entrySource, true, combined, seenExisting, seenMissing);
    }
    return combined;
  }

  private static void addUniqueSource(
      String source,
      boolean preferRepresentative,
      List<String> out,
      List<ExistingSource> seenExisting,
      Set<String> seenMissing) {
    Path path;
    try {
      path = Path.of(source);
    } catch (InvalidPathException e) {
      out.add(source);
      return;
    }
    Path real;
    try {
      real = path.toRealPath();
    } catch (IOException e) {
      // Do not lexically normalize missing paths; collapsing '..' can hide a missing input behind
      // an existing file.
      if (seenMissing.add(source)) {
        out.add(source);
      }
      return;
    }
    for (ExistingSource existing : seenExisting) {
      if (isSamePath(existing.realPath(), real)) {
        if (preferRepresentative) {
          out.set(existing.outIndex(), source);
        }
        return;
      }
    }
    seenExisting.add(new ExistingSource(real, out.size()));
    out.add(source);
  }

  private static String findEntryClassName(List<TranspiledUnit> units, String entrySource) {
    if (entrySource == null || entrySource.isBlank()) {
      return null;
    }
    Path entryPath;
    try {
      entryPath = Path.of(entrySource);
    } catch (InvalidPathException e) {
      return null;
    }
    Path entryIdentity = toIdentityPath(entryPath);
    for (TranspiledUnit unit : units) {
      if (isSamePath(unit.resolvedSourcePath(), entryIdentity)) {
        return unit.generated().fqcn();
      }
    }
    return null;
  }

  private record RuntimeCopy(Path source, Path target) {}

  private record ClasspathEntry(Path lookupPath, Path identityPath) {}

  private record ResolvedClasspath(List<ClasspathEntry> entries, List<Path> lookupPaths) {}

  private static ResolvedClasspath resolveExtraClasspath(
      CblangConfig config,
      List<Path> cliClasspath,
      Path rawOutputJar,
      Path outputJar,
      RuntimeCopy runtimeCopy,
      PrintStream err) {
    List<ClasspathEntry> entries = new ArrayList<>();
    Set<Path> seenLookupPaths = new LinkedHashSet<>();
    for (Path entry : cliClasspath) {
      if (!addExplicitClasspathEntry(
          entries,
          seenLookupPaths,
          entry,
          rawOutputJar,
          outputJar,
          runtimeCopy,
          "-cp/--classpath",
          err)) {
        return null;
      }
    }
    for (String raw : config.libraries().classpath()) {
      try {
        if (!addExplicitClasspathEntry(
            entries,
            seenLookupPaths,
            Path.of(raw),
            rawOutputJar,
            outputJar,
            runtimeCopy,
            "libraries.classpath",
            err)) {
          return null;
        }
      } catch (InvalidPathException e) {
        err.println("error: invalid libraries.classpath entry '" + raw + "': " + e.getMessage());
        return null;
      }
    }
    Path resolvedOutputParent = resolveOutputParent(rawOutputJar);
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
          if (isSamePath(jar, outputJar)) {
            if (isSameScannedOutputJar(jar, rawOutputJar, resolvedOutputParent)) {
              continue;
            }
            reportJarClasspathCollision(rawOutputJar, jar, "libraries.lib-dirs", err);
            return null;
          }
          Path resolvedJar = toIdentityPath(jar);
          if (runtimeCopy != null && isRuntimeCopyTarget(runtimeCopy.target(), resolvedJar)) {
            // A rebuild can rediscover its own runtime copy, but not an unrelated input JAR.
            if (Files.mismatch(runtimeCopy.source(), resolvedJar) == -1) {
              continue;
            }
            reportRuntimeClasspathCollision(runtimeCopy, jar, "libraries.lib-dirs", err);
            return null;
          }
          Path lookupPath = resolveClasspathLookupPath(jar, resolvedJar);
          if (seenLookupPaths.add(lookupPath)) {
            entries.add(new ClasspathEntry(lookupPath, resolvedJar));
          }
        }
      } catch (IOException e) {
        err.println(
            "error: failed to scan libraries.lib-dirs '" + rawDir + "': " + describeIoError(e));
        return null;
      }
    }
    List<Path> lookupPaths = new ArrayList<>(entries.size());
    for (ClasspathEntry entry : entries) {
      lookupPaths.add(entry.lookupPath());
    }
    return new ResolvedClasspath(entries, lookupPaths);
  }

  private static boolean addExplicitClasspathEntry(
      List<ClasspathEntry> entries,
      Set<Path> seenLookupPaths,
      Path entry,
      Path rawOutputJar,
      Path outputJar,
      RuntimeCopy runtimeCopy,
      String source,
      PrintStream err) {
    Path resolved;
    try {
      resolved = resolveJarPath(entry);
    } catch (IOException e) {
      err.println("error: invalid " + source + " entry '" + entry + "': " + describeIoError(e));
      return false;
    }
    if (isSamePlannedPath(resolved, outputJar)) {
      reportJarClasspathCollision(rawOutputJar, entry, source, err);
      return false;
    }
    if (runtimeCopy != null && isRuntimeCopyTarget(runtimeCopy.target(), resolved)) {
      reportRuntimeClasspathCollision(runtimeCopy, entry, source, err);
      return false;
    }
    Path lookupPath = resolveClasspathLookupPath(entry, resolved);
    if (seenLookupPaths.add(lookupPath)) {
      entries.add(new ClasspathEntry(lookupPath, resolved));
    }
    return true;
  }

  private static Path resolveOutputParent(Path rawOutputJar) {
    if (rawOutputJar == null || rawOutputJar.getParent() == null) {
      return null;
    }
    try {
      return resolveJarPath(rawOutputJar.getParent());
    } catch (IOException ignored) {
      return rawOutputJar.getParent();
    }
  }

  private static boolean isSameScannedOutputJar(
      Path jar, Path rawOutputJar, Path resolvedOutputParent) {
    if (rawOutputJar == null || resolvedOutputParent == null) {
      return false;
    }
    Path jarParent = jar.toAbsolutePath().getParent();
    return jarParent != null
        && Objects.equals(jar.getFileName(), rawOutputJar.getFileName())
        && isSamePath(jarParent, resolvedOutputParent);
  }

  private static Path resolveClasspathLookupPath(Path entry, Path identity) {
    Path abs = entry.toAbsolutePath();
    int nameCount = abs.getNameCount();
    int lastParentTraversal = -1;
    for (int i = nameCount - 1; i >= 0; i--) {
      if ("..".equals(abs.getName(i).toString())) {
        lastParentTraversal = i;
        break;
      }
    }
    if (lastParentTraversal < 0) {
      return abs.normalize();
    }
    Path root = abs.getRoot();
    if (root == null) {
      return identity;
    }
    // Resolve up to the last '..' physically so downstream normalize() cannot collapse across
    // symlinks, while preserving any symlinked suffix for relative manifest Class-Path resolution.
    Path resolvedPrefix;
    try {
      resolvedPrefix = resolveJarPath(root.resolve(abs.subpath(0, lastParentTraversal + 1)));
    } catch (IOException ignored) {
      return identity;
    }
    return lastParentTraversal + 1 < nameCount
        ? resolvedPrefix.resolve(abs.subpath(lastParentTraversal + 1, nameCount)).normalize()
        : resolvedPrefix;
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

  private static boolean isSamePlannedPath(Path first, Path second) {
    return isSamePlannedPath(first, second, true);
  }

  private static boolean isSamePlannedPath(Path first, Path second, boolean checkFileIdentity) {
    if (first == null || second == null) {
      return false;
    }
    if (first.equals(second)) {
      return true;
    }
    if (checkFileIdentity && isSamePath(first, second)) {
      return true;
    }
    return isCaseOnlyAliasOnInsensitiveVolume(first, second);
  }

  private static boolean isCaseOnlyAliasOnInsensitiveVolume(Path first, Path second) {
    Path commonPrefix =
        commonPrefixForCaseOnlyDifference(
            first.toAbsolutePath().normalize(), second.toAbsolutePath().normalize());
    if (commonPrefix == null) {
      return false;
    }
    return isCaseInsensitiveDirectory(findNearestExistingDirectory(commonPrefix));
  }

  private static boolean outputReachesRuntimeCopyTarget(
      Path runtimeTarget, Path requestedOutput, Path resolvedOutput) {
    if (isRuntimeCopyTarget(runtimeTarget, resolvedOutput)) {
      return true;
    }
    Path copyPath = resolveCopyEntryPath(runtimeTarget);
    if (copyPath == null || requestedOutput == null) {
      return false;
    }
    List<Path> traversed = new ArrayList<>();
    try {
      Path resolved = resolvePathFollowingAncestors(requestedOutput.toAbsolutePath(), 0, traversed);
      if (isSamePlannedPath(copyPath, resolved)) {
        return true;
      }
    } catch (IOException ignored) {
      // Destination errors are reported by caller validation.
    }
    for (Path step : traversed) {
      if (isSamePlannedPath(copyPath, step)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isRuntimeCopyTarget(Path target, Path other) {
    if (isSamePath(target, other)) {
      return true;
    }
    // Classpath reads and output writes follow symlinks; the copy replaces the destination entry.
    Path copyPath = resolveCopyEntryPath(target);
    if (copyPath == null) {
      return false;
    }
    Path otherEntryPath = resolveCopyEntryPath(other);
    if (otherEntryPath != null && isSamePlannedPath(copyPath, otherEntryPath)) {
      return true;
    }
    try {
      return isSamePlannedPath(copyPath, resolveJarPath(other));
    } catch (IOException ignored) {
      return false;
    }
  }

  private static Path resolveCopyEntryPath(Path path) {
    if (path == null) {
      return null;
    }
    Path abs = path.toAbsolutePath();
    if (abs.getParent() == null || abs.getFileName() == null) {
      return null;
    }
    try {
      return resolveJarPath(abs.getParent()).resolve(abs.getFileName()).normalize();
    } catch (IOException ignored) {
      return abs.normalize();
    }
  }

  private static Path commonPrefixForCaseOnlyDifference(Path first, Path second) {
    String firstStr = first.toString();
    String secondStr = second.toString();
    if (!firstStr.equalsIgnoreCase(secondStr) || firstStr.equals(secondStr)) {
      return null;
    }
    Path firstRoot = first.getRoot();
    Path secondRoot = second.getRoot();
    if (firstRoot == null
        || secondRoot == null
        || !firstRoot.toString().equalsIgnoreCase(secondRoot.toString())) {
      return null;
    }
    int count = first.getNameCount();
    if (count != second.getNameCount()) {
      return null;
    }
    int firstDiffIndex = -1;
    for (int i = 0; i < count; i++) {
      String firstName = first.getName(i).toString();
      String secondName = second.getName(i).toString();
      if (!firstName.equalsIgnoreCase(secondName)) {
        return null;
      }
      if (firstDiffIndex < 0 && !firstName.equals(secondName)) {
        firstDiffIndex = i;
      }
    }
    if (firstDiffIndex < 0) {
      return firstRoot.equals(secondRoot) ? null : firstRoot;
    }
    return firstDiffIndex == 0 ? firstRoot : firstRoot.resolve(first.subpath(0, firstDiffIndex));
  }

  private static Path findNearestExistingDirectory(Path path) {
    Path cur = path;
    while (cur != null) {
      if (Files.isDirectory(cur)) {
        return cur;
      }
      cur = cur.getParent();
    }
    return null;
  }

  private static boolean isCaseInsensitiveDirectory(Path directory) {
    if (directory == null) {
      return true;
    }
    Path probe = null;
    try {
      probe = Files.createTempFile(directory, ".cblang-case-probe-", ".tmp");
      String probeName = probe.getFileName().toString();
      String altName = probeName.toUpperCase(Locale.ROOT);
      if (altName.equals(probeName)) {
        return true;
      }
      Path altPath = directory.resolve(altName);
      return Files.exists(altPath, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(probe, altPath);
    } catch (IOException | SecurityException ignored) {
      // Fail safely if the target volume cannot be probed (e.g., read-only ancestor).
      return true;
    } finally {
      if (probe != null) {
        try {
          Files.deleteIfExists(probe);
        } catch (IOException ignored) {
          // Best-effort cleanup of the temporary probe file.
        }
      }
    }
  }

  private static Path resolveJarPath(Path path) throws IOException {
    return resolvePathFollowingAncestors(path.toAbsolutePath(), 0, null);
  }

  private static Path resolvePathFollowingAncestors(
      Path path, int symlinkDepth, List<Path> traversedSymlinks) throws IOException {
    if (symlinkDepth > 40) {
      throw new IOException("Too many levels of symbolic links: " + path);
    }
    Path fileName = path.getFileName();
    if (traversedSymlinks != null
        && path.getParent() != null
        && fileName != null
        && !".".equals(fileName.toString())
        && !"..".equals(fileName.toString())) {
      // Walk symlink steps explicitly even when the final target exists so intermediate entries
      // that --copy-runtime would replace are captured.
      Path parent = resolvePathFollowingAncestors(path.getParent(), symlinkDepth, null);
      Path resolved = parent.resolve(fileName);
      if (Files.isSymbolicLink(resolved)) {
        traversedSymlinks.add(resolved);
        return resolvePathFollowingAncestors(
            parent.resolve(Files.readSymbolicLink(resolved)), symlinkDepth + 1, traversedSymlinks);
      }
      return resolved;
    }
    try {
      return path.toRealPath();
    } catch (NoSuchFileException e) {
      if (path.getParent() == null) {
        throw e;
      }
      // Resolve existing ancestors even when the destination does not exist yet.
      Path parent =
          resolvePathFollowingAncestors(path.getParent(), symlinkDepth, traversedSymlinks);
      Path resolved = parent.resolve(path.getFileName()).normalize();
      if (Files.isSymbolicLink(resolved)) {
        if (traversedSymlinks != null) {
          traversedSymlinks.add(resolved);
        }
        return resolvePathFollowingAncestors(
            parent.resolve(Files.readSymbolicLink(resolved)), symlinkDepth + 1, traversedSymlinks);
      }
      return resolved;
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

  private record BuildPreflightInputs(
      List<BuildInput> inputs,
      Set<Path> classpathDirectories,
      List<Path> compileClasspath,
      boolean useOrderedCompileClasspath) {}

  private static BuildPreflightInputs collectBuildInputs(
      List<TranspiledUnit> transpiledUnits,
      Set<Path> consumedCopybooks,
      Set<Path> consumedDependencies,
      Path loadedConfigPath,
      List<ClasspathEntry> extraClasspath,
      RuntimeCopy runtimeCopy,
      PrintStream err) {
    ManifestClasspath manifestClasspath =
        collectManifestClasspathEntries(extraClasspath, runtimeCopy, err);
    if (manifestClasspath == null) {
      return null;
    }
    List<Path> manifestArchives = manifestClasspath.archives();
    Path runtimeJar = resolveBundledRuntimeJar(runtimeCopy);
    List<BuildInput> inputs =
        new ArrayList<>(
            transpiledUnits.size()
                + consumedCopybooks.size()
                + (loadedConfigPath != null ? 1 : 0)
                + extraClasspath.size()
                + manifestArchives.size()
                + consumedDependencies.size());
    for (TranspiledUnit unit : transpiledUnits) {
      inputs.add(new BuildInput("source file", unit.resolvedSourcePath()));
    }
    for (Path copybook : consumedCopybooks) {
      inputs.add(new BuildInput("copybook", toIdentityPath(copybook)));
    }
    if (loadedConfigPath != null) {
      inputs.add(new BuildInput("config file", toIdentityPath(loadedConfigPath)));
    }
    Set<Path> classpathDirectories = new LinkedHashSet<>(manifestClasspath.directories());
    for (ClasspathEntry entry : extraClasspath) {
      Path entryId = entry.identityPath();
      inputs.add(new BuildInput("classpath entry", entryId));
      if (Files.isDirectory(entryId)) {
        classpathDirectories.add(entryId);
      }
    }
    for (Path archive : manifestArchives) {
      if (isSamePath(archive, runtimeJar)) {
        continue;
      }
      inputs.add(new BuildInput("classpath dependency", archive));
    }
    for (Path dependency : consumedDependencies) {
      Path depIdentity = toIdentityPath(dependency);
      if (isSamePath(depIdentity, runtimeJar)) {
        continue;
      }
      inputs.add(new BuildInput("classpath dependency", depIdentity));
    }
    return new BuildPreflightInputs(
        inputs,
        classpathDirectories,
        manifestClasspath.orderedLookupPaths(),
        manifestClasspath.useOrderedCompileClasspath());
  }

  private static final int MAX_MANIFEST_EXPANSIONS = 1024;

  private record ManifestStackEntry(URL jarUrl, List<String> tokens, int nextIndex) {}

  private record ManifestClasspath(
      List<Path> orderedLookupPaths,
      List<Path> archives,
      Set<Path> directories,
      boolean useOrderedCompileClasspath) {}

  private static ManifestClasspath collectManifestClasspathEntries(
      List<ClasspathEntry> extraClasspath, RuntimeCopy runtimeCopy, PrintStream err) {
    Set<Path> orderedLookupPaths = new LinkedHashSet<>();
    Set<Path> discoveredArchives = new LinkedHashSet<>();
    Set<Path> discoveredDirectories = new LinkedHashSet<>();
    Set<String> visitedUrls = new LinkedHashSet<>();
    // javac deduplicates JAR manifest expansions by real file identity; when the same physical
    // archive is expanded under multiple URL contexts, pass the DFS-flattened list directly.
    Set<Path> expandedManifestIdentities = new LinkedHashSet<>();
    boolean useOrderedCompileClasspath = false;
    Map<Path, List<String>> manifestTokensCache = new LinkedHashMap<>();
    int totalExpansions = 0;
    Deque<ManifestStackEntry> stack = new ArrayDeque<>();
    for (ClasspathEntry entry : extraClasspath) {
      Path lookup = entry.lookupPath();
      orderedLookupPaths.add(lookup);
      if (!Files.isRegularFile(lookup)) {
        continue;
      }
      URL rootUrl;
      try {
        rootUrl = lookup.toAbsolutePath().toUri().toURL();
      } catch (MalformedURLException ignored) {
        // Ignore entries that cannot be represented as a URL.
        continue;
      }
      if (!visitedUrls.add(manifestUrlKey(rootUrl))) {
        continue;
      }
      Path rootId = entry.identityPath();
      List<String> rootTokens =
          manifestTokensCache.computeIfAbsent(rootId, Main::readManifestClassPathTokens);
      if (rootTokens.isEmpty()) {
        continue;
      }
      if (!expandedManifestIdentities.add(rootId)) {
        useOrderedCompileClasspath = true;
      }
      // Expand depth-first per root to match URLClassLoader / executable JAR manifest order.
      stack.addFirst(new ManifestStackEntry(rootUrl, rootTokens, 0));
      while (!stack.isEmpty()) {
        ManifestStackEntry current = stack.removeFirst();
        int i = current.nextIndex();
        if (i >= current.tokens().size()) {
          continue;
        }
        if (i + 1 < current.tokens().size()) {
          stack.addFirst(new ManifestStackEntry(current.jarUrl(), current.tokens(), i + 1));
        }
        String token = current.tokens().get(i);
        URL entryUrl;
        try {
          entryUrl = resolveManifestUrl(current.jarUrl(), token);
        } catch (MalformedURLException ignored) {
          // Ignore malformed Class-Path URL tokens, matching URLClassLoader behavior.
          continue;
        }
        if (!"file".equalsIgnoreCase(entryUrl.getProtocol())) {
          continue;
        }
        Path ref = ClasspathResolver.toLocalFilePath(entryUrl);
        if (ref == null) {
          continue;
        }
        // URLClassPath checks raw getFile().endsWith("/") before decoding to pick dir vs JAR.
        boolean expectsDirectory = entryUrl.getFile().endsWith("/");
        if (Files.isDirectory(ref)) {
          Path dirId = toIdentityPath(ref);
          discoveredDirectories.add(dirId);
          if (expectsDirectory) {
            orderedLookupPaths.add(resolveClasspathLookupPath(ref, dirId));
          } else {
            useOrderedCompileClasspath = true;
          }
          continue;
        }
        if (!Files.isRegularFile(ref)) {
          continue;
        }
        // Resolve physical identity directly so encoded parent traversals over symlinks match the
        // file the OS opens instead of collapsing lexically.
        Path id = toIdentityPath(ref);
        if (runtimeCopy != null && isRuntimeCopyTarget(runtimeCopy.target(), id)) {
          // Allow rebuilding when another JAR's manifest points at a genuine runtime copy.
          try {
            if (Files.mismatch(runtimeCopy.source(), id) == -1) {
              if (expectsDirectory) {
                useOrderedCompileClasspath = true;
              }
              continue;
            }
          } catch (IOException ignored) {
            // Treat unreadable targets conservatively as protected dependencies.
          }
        }
        discoveredArchives.add(id);
        if (expectsDirectory) {
          useOrderedCompileClasspath = true;
          continue;
        }
        orderedLookupPaths.add(resolveClasspathLookupPath(ref, id));
        List<String> childTokens =
            manifestTokensCache.computeIfAbsent(id, Main::readManifestClassPathTokens);
        if (childTokens.isEmpty()) {
          continue;
        }
        // Deduplicate by URL context (not physical archive) so the same archive referenced under a
        // new relative URL context is still expanded; fail closed if a symlink loop exhausts the
        // expansion budget rather than silently skipping reachable dependencies.
        if (visitedUrls.add(manifestUrlKey(entryUrl))) {
          if (totalExpansions >= MAX_MANIFEST_EXPANSIONS) {
            err.println(
                "error: manifest Class-Path dependency traversal exceeded "
                    + MAX_MANIFEST_EXPANSIONS
                    + " expansions; refusing to publish outputs");
            return null;
          }
          totalExpansions++;
          if (!expandedManifestIdentities.add(id)) {
            useOrderedCompileClasspath = true;
          }
          stack.addFirst(new ManifestStackEntry(entryUrl, childTokens, 0));
        }
      }
    }
    return new ManifestClasspath(
        new ArrayList<>(orderedLookupPaths),
        new ArrayList<>(discoveredArchives),
        discoveredDirectories,
        useOrderedCompileClasspath);
  }

  private static String manifestUrlKey(URL url) {
    String host = url.getHost();
    String normalizedHost =
        (host == null || host.isEmpty() || host.equalsIgnoreCase("localhost"))
            ? ""
            : host.toLowerCase(Locale.ROOT);
    return url.getProtocol().toLowerCase(Locale.ROOT) + "://" + normalizedHost + url.getFile();
  }

  private static List<String> readManifestClassPathTokens(Path jarPath) {
    List<String> tokens = readManifestClassPathTokensOrNull(jarPath);
    return tokens != null ? tokens : List.of();
  }

  private static List<String> readManifestClassPathTokensOrNull(Path jarPath) {
    try (JarFile jarFile = new JarFile(jarPath.toFile())) {
      Manifest manifest = jarFile.getManifest();
      if (manifest == null) {
        return List.of();
      }
      String classPath = manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
      if (classPath == null || classPath.isBlank()) {
        return List.of();
      }
      List<String> tokens = new ArrayList<>();
      for (String token : classPath.trim().split("\\s+")) {
        if (!token.isEmpty()) {
          tokens.add(token);
        }
      }
      return tokens;
    } catch (IOException ignored) {
      return null;
    }
  }

  @SuppressWarnings("deprecation")
  private static URL resolveManifestUrl(URL baseUrl, String token) throws MalformedURLException {
    // Mirror JDK URLClassPath resolution, including relative same-protocol tokens like file:dep.jar
    // and preserving percent-encoded path segments such as %2e%2e.
    return new URL(baseUrl, token);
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
      BuildPreflightInputs buildInputs,
      PrintStream err) {
    if (outputJar != null) {
      for (BuildInput input : buildInputs.inputs()) {
        if (isSamePlannedPath(input.path(), outputJar)) {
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
      Path conflictingClass =
          findConflictingClasspathDirectoryClass(
              rawJarOption, outputJar, null, Set.of(), buildInputs.classpathDirectories());
      if (conflictingClass != null) {
        err.println(
            "error: --jar output '"
                + rawJarOption
                + "' refers to classpath dependency '"
                + conflictingClass
                + "'");
        return false;
      }
    }
    if (runtimeCopy != null) {
      for (BuildInput input : buildInputs.inputs()) {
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
      Path conflictingClass =
          findConflictingClasspathDirectoryClass(
              runtimeCopy.target(),
              toIdentityPath(runtimeCopy.target()),
              null,
              Set.of(),
              buildInputs.classpathDirectories());
      if (conflictingClass != null) {
        err.println(
            "error: --copy-runtime destination '"
                + runtimeCopy.target()
                + "' conflicts with classpath dependency '"
                + conflictingClass
                + "'");
        return false;
      }
    }
    return true;
  }

  private static boolean checkGeneratedOutputCollisions(
      List<Path> outputFiles,
      boolean compiledClasses,
      Path outputDir,
      RuntimeCopy runtimeCopy,
      Path runtimeJar,
      BuildPreflightInputs buildInputs,
      PrintStream err) {
    Set<Path> requiredDirs = new LinkedHashSet<>();
    if (!validateRequiredDirectory(outputDir, null, err)) {
      return false;
    }
    try {
      if (!validateRequiredDirectory(resolveJarPath(outputDir), requiredDirs, err)) {
        return false;
      }
    } catch (IOException e) {
      err.println("error: invalid output directory '" + outputDir + "': " + describeIoError(e));
      return false;
    }

    Set<String> emittedInternalNames = Set.of();
    if (compiledClasses) {
      emittedInternalNames = new HashSet<>(outputFiles.size());
      for (Path outputFile : outputFiles) {
        String internalName =
            ClassFileInspector.internalNameFromRelativeClassPath(outputDir.relativize(outputFile));
        if (internalName != null) {
          emittedInternalNames.add(internalName);
        }
      }
    }

    List<Path> resolvedOutputs = new ArrayList<>(outputFiles.size());
    for (int i = 0; i < outputFiles.size(); i++) {
      Path outputFile = outputFiles.get(i);
      if (Files.isDirectory(outputFile)) {
        err.println("error: output target is a directory: " + outputFile);
        return false;
      }
      if (!validateRequiredDirectory(outputFile.toAbsolutePath().getParent(), null, err)) {
        return false;
      }
      Path resolvedOutput;
      try {
        resolvedOutput = resolveJarPath(outputFile);
      } catch (IOException e) {
        err.println("error: invalid generated output '" + outputFile + "': " + describeIoError(e));
        return false;
      }
      if (Files.isDirectory(resolvedOutput)) {
        err.println("error: output target is a directory: " + outputFile);
        return false;
      }
      if (!validateRequiredDirectory(resolvedOutput.getParent(), requiredDirs, err)) {
        return false;
      }
      boolean outputExists = Files.exists(resolvedOutput);
      for (int prev = 0; prev < resolvedOutputs.size(); prev++) {
        if (isSamePlannedPath(resolvedOutput, resolvedOutputs.get(prev), outputExists)) {
          err.println(
              "error: generated output '"
                  + outputFile
                  + "' conflicts with generated output '"
                  + outputFiles.get(prev)
                  + "'");
          return false;
        }
      }
      resolvedOutputs.add(resolvedOutput);
      for (BuildInput input : buildInputs.inputs()) {
        if (isSamePlannedPath(resolvedOutput, input.path(), outputExists)) {
          err.println(
              "error: generated output '"
                  + outputFile
                  + "' conflicts with "
                  + input.kind()
                  + " '"
                  + input.path()
                  + "'");
          return false;
        }
      }
      String emittedInternalName =
          compiledClasses
              ? ClassFileInspector.internalNameFromRelativeClassPath(
                  outputDir.relativize(outputFile))
              : null;
      Path conflictingClass =
          findConflictingClasspathDirectoryClass(
              outputFile,
              resolvedOutput,
              emittedInternalName,
              emittedInternalNames,
              buildInputs.classpathDirectories());
      if (conflictingClass != null) {
        err.println(
            "error: generated output '"
                + outputFile
                + "' conflicts with classpath dependency '"
                + conflictingClass
                + "'");
        return false;
      }
      if (isSamePlannedPath(resolvedOutput, runtimeJar, outputExists)) {
        err.println(
            "error: generated output '" + outputFile + "' refers to the bundled runtime JAR");
        return false;
      }
      if (runtimeCopy != null
          && outputReachesRuntimeCopyTarget(runtimeCopy.target(), outputFile, resolvedOutput)) {
        err.println(
            "error: generated output '"
                + outputFile
                + "' conflicts with --copy-runtime destination '"
                + runtimeCopy.target()
                + "'");
        return false;
      }
    }

    Path resolvedRuntime = null;
    if (runtimeCopy != null) {
      resolvedRuntime = validateRuntimeCopyDestination(runtimeCopy, null, requiredDirs, err);
      if (resolvedRuntime == null) {
        return false;
      }
    }
    for (int i = 0; i < resolvedOutputs.size(); i++) {
      if (!checkFileAgainstRequiredDirs(
          "generated output",
          outputFiles.get(i),
          resolvedOutputs.get(i),
          null,
          requiredDirs,
          err)) {
        return false;
      }
    }
    return runtimeCopy == null
        || checkFileAgainstRequiredDirs(
            "--copy-runtime destination",
            runtimeCopy.target(),
            resolvedRuntime,
            runtimeCopy.target(),
            requiredDirs,
            err);
  }

  private static Path findConflictingClasspathDirectoryClass(
      Path outputFile,
      Path resolvedOutput,
      String emittedInternalName,
      Set<String> emittedInternalNames,
      Set<Path> classpathDirectories) {
    if (classpathDirectories.isEmpty() || !Files.isRegularFile(resolvedOutput)) {
      return null;
    }
    ClassFileInspector.Inspection inspection = ClassFileInspector.inspect(resolvedOutput);
    if (inspection instanceof ClassFileInspector.Uninspectable) {
      // Fail closed when an existing class-like or unreadable output cannot be ruled out as an
      // alias of a protected classpath-root class.
      return resolvedOutput;
    }
    ClassFileInspector.Parsed classInfo =
        inspection instanceof ClassFileInspector.Parsed parsed ? parsed : null;
    boolean resolvedHasClassExt = hasClassExtension(resolvedOutput);
    boolean outputHasClassExt = outputFile != null && hasClassExtension(outputFile);
    boolean isDirectSymlink = outputFile != null && Files.isSymbolicLink(outputFile);

    for (Path cpDir : classpathDirectories) {
      Path matchedClassPath = null;
      if (classInfo != null) {
        Path candidate =
            ClassFileInspector.resolveInternalClassPath(cpDir, classInfo.internalName());
        if (candidate != null
            && Files.isRegularFile(candidate)
            && isSamePath(resolvedOutput, candidate)) {
          matchedClassPath = candidate;
        }
      }
      if (matchedClassPath == null && resolvedHasClassExt && resolvedOutput.startsWith(cpDir)) {
        matchedClassPath = resolvedOutput;
      }
      if (matchedClassPath == null && outputHasClassExt) {
        Path absOutput = outputFile.toAbsolutePath();
        if (!containsParentTraversal(absOutput) && absOutput.normalize().startsWith(cpDir)) {
          matchedClassPath = absOutput.normalize();
        }
      }
      if (matchedClassPath == null) {
        continue;
      }
      Path matchedIdentity = toIdentityPath(matchedClassPath);
      // Allow in-place --compile rebuilds of a prior CBLang-generated class (or one of its nested
      // classes verified via NestHost) at the same path, while rejecting aliases and unrelated
      // existing .class binaries.
      boolean isCblangOwnedClass =
          classInfo != null
              && (classInfo.cblangGenerated()
                  || isCblangGeneratedNestedClass(
                      resolvedOutput, emittedInternalName, emittedInternalNames, cpDir));
      boolean allowedRebuild =
          emittedInternalName != null
              && !isDirectSymlink
              && isCblangOwnedClass
              && emittedInternalName.equals(classInfo.internalName())
              && resolvedOutput.equals(matchedIdentity);
      if (!allowedRebuild) {
        return matchedIdentity;
      }
    }
    return null;
  }

  private static boolean isCblangGeneratedNestedClass(
      Path resolvedOutput,
      String emittedInternalName,
      Set<String> emittedInternalNames,
      Path cpDir) {
    if (emittedInternalName == null || emittedInternalName.indexOf('$') <= 0) {
      return false;
    }
    String nestHost = ClassFileInspector.inspectNestHost(resolvedOutput);
    if (nestHost == null
        || !emittedInternalName.startsWith(nestHost + "$")
        || !emittedInternalNames.contains(nestHost)) {
      return false;
    }
    Path hostPath = ClassFileInspector.resolveInternalClassPath(cpDir, nestHost);
    if (hostPath == null || !Files.isRegularFile(hostPath) || Files.isSymbolicLink(hostPath)) {
      return false;
    }
    return ClassFileInspector.inspect(hostPath) instanceof ClassFileInspector.Parsed hostInfo
        && hostInfo.cblangGenerated()
        && nestHost.equals(hostInfo.internalName());
  }

  private static boolean hasClassExtension(Path path) {
    Path name = path.getFileName();
    return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".class");
  }

  private static boolean validateJarDestinations(
      CliOptions options,
      Path outputJar,
      Path outputDir,
      RuntimeCopy runtimeCopy,
      PrintStream err) {
    Path rawJar = options.jarFile();
    if (Files.isDirectory(rawJar) || Files.isDirectory(outputJar)) {
      err.println("error: --jar output '" + rawJar + "' is a directory");
      return false;
    }
    Set<Path> requiredDirs = new LinkedHashSet<>();
    if (!validateRequiredDirectory(rawJar.toAbsolutePath().getParent(), null, err)
        || !validateRequiredDirectory(outputJar.getParent(), requiredDirs, err)) {
      return false;
    }
    Path resolvedRuntime = null;
    if (runtimeCopy != null) {
      Path rawRuntimeDir = options.explicitOutputDir() ? outputDir : null;
      resolvedRuntime =
          validateRuntimeCopyDestination(runtimeCopy, rawRuntimeDir, requiredDirs, err);
      if (resolvedRuntime == null) {
        return false;
      }
    }
    if (!checkFileAgainstRequiredDirs("--jar output", rawJar, outputJar, null, requiredDirs, err)) {
      return false;
    }
    return runtimeCopy == null
        || checkFileAgainstRequiredDirs(
            "--copy-runtime destination",
            runtimeCopy.target(),
            resolvedRuntime,
            runtimeCopy.target(),
            requiredDirs,
            err);
  }

  private static Path validateRuntimeCopyDestination(
      RuntimeCopy runtimeCopy, Path rawOutputDir, Set<Path> requiredDirs, PrintStream err) {
    Path target = runtimeCopy.target();
    if (!validateRequiredDirectory(rawOutputDir, null, err)
        || !validateRequiredDirectory(target.getParent(), requiredDirs, err)) {
      return null;
    }
    if (Files.isDirectory(target)) {
      err.println("error: --copy-runtime destination '" + target + "' is a directory");
      return null;
    }
    try {
      return resolveJarPath(target);
    } catch (IOException e) {
      if (Files.isSymbolicLink(target)) {
        return target;
      }
      err.println(
          "error: invalid --copy-runtime destination '" + target + "': " + describeIoError(e));
      return null;
    }
  }

  private static boolean validateRequiredDirectory(
      Path dir, Set<Path> requiredDirs, PrintStream err) {
    if (dir == null) {
      return true;
    }
    Path cur = dir.toAbsolutePath();
    while (cur != null) {
      if (Files.exists(cur, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(cur)) {
        err.println("error: required output directory '" + cur + "' is not a directory");
        return false;
      }
      if (requiredDirs != null) {
        requiredDirs.add(cur);
      }
      cur = cur.getParent();
    }
    return true;
  }

  private static boolean checkFileAgainstRequiredDirs(
      String label,
      Path displayPath,
      Path resolvedPath,
      Path linkPath,
      Set<Path> requiredDirs,
      PrintStream err) {
    if (matchesAnyPlannedPath(resolvedPath, requiredDirs)
        || matchesAnyPlannedPath(linkPath, requiredDirs)) {
      err.println(
          "error: " + label + " '" + displayPath + "' conflicts with a required output directory");
      return false;
    }
    return true;
  }

  private static boolean matchesAnyPlannedPath(Path candidate, Set<Path> plannedPaths) {
    if (candidate == null || plannedPaths.isEmpty()) {
      return false;
    }
    if (plannedPaths.contains(candidate)) {
      return true;
    }
    for (Path planned : plannedPaths) {
      if (isSamePlannedPath(candidate, planned, false)) {
        return true;
      }
    }
    return false;
  }

  private static Path resolveBundledRuntimeJar(RuntimeCopy runtimeCopy) {
    if (runtimeCopy != null) {
      return runtimeCopy.source();
    }
    try {
      return RuntimeClasspath.runtimeJar();
    } catch (IllegalStateException e) {
      // A no-copy build can use the runtime classes from an exploded classpath.
      return null;
    }
  }

  private static List<Path> collectEmittedClassFiles(Path rootDir) throws IOException {
    try (Stream<Path> walk = Files.walk(rootDir)) {
      return walk.filter(Files::isRegularFile)
          .map(rootDir::relativize)
          .sorted(Comparator.comparing(Path::toString))
          .toList();
    }
  }

  private record ParsedSourceProgram(String sourceFile, Path resolvedSourcePath, Program program) {}

  private record TranspiledUnit(
      String sourceFile,
      Path resolvedSourcePath,
      AnalyzedProgram analyzed,
      GeneratedJava generated) {}

  private static List<ParsedSourceProgram> parseSourceFile(
      String sourceFile,
      SourceFormat format,
      CopybookResolver copybookResolver,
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
            sourcePath.toAbsolutePath(),
            copybookResolver,
            diagnostics,
            consumedCopybooks::add);
    List<Token> tokens = Lexer.tokenize(preprocessed, diagnostics);
    CompilationUnit unit = Parser.parseCompilationUnit(tokens, diagnostics);

    diagnostics.printTo(err);
    if (diagnostics.hasErrors()) {
      return null;
    }

    Path resolvedPath = toIdentityPath(sourcePath);
    List<ParsedSourceProgram> result = new ArrayList<>(unit.programs().size());
    for (Program prog : unit.programs()) {
      result.add(new ParsedSourceProgram(sourceFile, resolvedPath, prog));
    }
    return result;
  }

  private static int executeBuild(
      CliOptions options,
      List<TranspiledUnit> transpiledUnits,
      List<GeneratedJava> generatedUnits,
      Path outputDir,
      Path outputJar,
      RuntimeCopy runtimeCopy,
      String mainClass,
      List<Path> extraClasspath,
      Path loadedConfigPath,
      CblangConfig unmergedConfig,
      BuildPreflightInputs buildInputs,
      PrintStream err) {
    Path runtimeJar = resolveBundledRuntimeJar(runtimeCopy);
    if (options.compile()) {
      if (!checkBuildInputCollisions(null, null, runtimeCopy, buildInputs, err)) {
        return EXIT_ERROR;
      }
      Path tempDir = null;
      try {
        tempDir = Files.createTempDirectory("cblang-compile-");
        CompileResult compileResult =
            buildInputs.useOrderedCompileClasspath()
                ? JavaSourceCompiler.compileOrdered(
                    generatedUnits, tempDir, buildInputs.compileClasspath())
                : JavaSourceCompiler.compile(
                    generatedUnits, tempDir, buildInputs.compileClasspath());
        for (Diagnostic diagnostic : compileResult.diagnostics()) {
          err.println(diagnostic.format());
        }
        if (!compileResult.success()) {
          if (compileResult.diagnostics().isEmpty()) {
            err.println("error: Java compilation failed");
          }
          return EXIT_ERROR;
        }
        writeProgramsIndex(tempDir, transpiledUnits);
        List<Path> emittedRelativePaths = collectEmittedClassFiles(tempDir);
        List<Path> actualClassOutputs = new ArrayList<>(emittedRelativePaths.size());
        for (Path rel : emittedRelativePaths) {
          actualClassOutputs.add(outputDir.resolve(rel));
        }
        if (!checkGeneratedOutputCollisions(
            actualClassOutputs, true, outputDir, runtimeCopy, runtimeJar, buildInputs, err)) {
          return EXIT_ERROR;
        }
        Path existingProgramsIndex = outputDir.resolve(JarPackager.EMBEDDED_PROGRAMS_ENTRY);
        if (Files.isRegularFile(existingProgramsIndex)) {
          writeProgramsIndex(tempDir, transpiledUnits, existingProgramsIndex);
        }
        Files.createDirectories(outputDir);
        for (int i = 0; i < emittedRelativePaths.size(); i++) {
          Path src = tempDir.resolve(emittedRelativePaths.get(i));
          Path dst = actualClassOutputs.get(i);
          Path parent = dst.getParent();
          if (parent != null) {
            Files.createDirectories(parent);
          }
          Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }
      } catch (IOException e) {
        err.println("error: failed to write compiled class files: " + describeIoError(e));
        return EXIT_ERROR;
      } finally {
        TempDirectories.deleteRecursively(tempDir);
      }
      return runtimeCopy != null ? copyRuntimeJar(runtimeCopy, err) : EXIT_OK;
    }

    if (options.jarFile() != null) {
      if (isSamePlannedPath(runtimeJar, outputJar)) {
        err.println(
            "error: --jar output '" + options.jarFile() + "' refers to the bundled runtime JAR");
        return EXIT_ERROR;
      }
      Path jarParent = outputJar.getParent();
      Path runtimeJarTarget = runtimeCopy != null ? runtimeCopy.target() : null;
      if (runtimeJarTarget != null
          && outputReachesRuntimeCopyTarget(
              runtimeJarTarget, options.jarFile().toAbsolutePath(), outputJar)) {
        err.println(
            "error: --copy-runtime destination '"
                + runtimeJarTarget
                + "' refers to the --jar output '"
                + options.jarFile()
                + "'");
        return EXIT_ERROR;
      }
      if (!checkBuildInputCollisions(outputJar, options.jarFile(), runtimeCopy, buildInputs, err)) {
        return EXIT_ERROR;
      }
      if (!validateJarDestinations(options, outputJar, outputDir, runtimeCopy, err)) {
        return EXIT_ERROR;
      }
      if (generatedUnits.size() > 1 && mainClass == null) {
        if (!options.sourceFiles().isEmpty()) {
          err.println(
              "warning: multiple source files packaged into JAR; omitting Main-Class from"
                  + " MANIFEST.MF");
        } else {
          err.println(
              "warning: multiple source files packaged into JAR without project.entrypoint;"
                  + " omitting Main-Class from MANIFEST.MF");
        }
      } else if (generatedUnits.size() > 1 && mainClass != null) {
        TranspiledUnit entryUnit = findUnitByFqcn(transpiledUnits, mainClass);
        int entrySourceProgramCount = countUnitsFromSameSource(transpiledUnits, entryUnit);
        if (entrySourceProgramCount > 1) {
          err.println(
              "warning: source file '"
                  + entryUnit.sourceFile()
                  + "' defines "
                  + entrySourceProgramCount
                  + " programs; selecting first program '"
                  + mainClass
                  + "' as Main-Class");
        }
      }
      String runtimeCpEntry = computeRuntimeClassPath(jarParent, runtimeJarTarget);
      Path rawJarParent = resolveJarLookupParent(options.jarFile().toAbsolutePath(), jarParent);
      List<String> jarClassPathEntries = new ArrayList<>();
      jarClassPathEntries.add(runtimeCpEntry);
      for (Path absEntry : extraClasspath) {
        Path manifestEntry =
            rebaseManifestEntryForSharedOutputAlias(rawJarParent, jarParent, absEntry);
        String formatted;
        if (jarParent != null) {
          try {
            formatted = encodeRelativeClassPathUri(jarParent.relativize(manifestEntry));
          } catch (IllegalArgumentException ignored) {
            formatted = manifestEntry.toUri().toASCIIString();
          }
        } else {
          formatted = manifestEntry.toUri().toASCIIString();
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
            buildInputs.useOrderedCompileClasspath()
                ? JavaSourceCompiler.compileOrdered(
                    generatedUnits, tempDir, buildInputs.compileClasspath())
                : JavaSourceCompiler.compile(
                    generatedUnits, tempDir, buildInputs.compileClasspath());
        for (Diagnostic diagnostic : compileResult.diagnostics()) {
          err.println(diagnostic.format());
        }
        if (!compileResult.success()) {
          if (compileResult.diagnostics().isEmpty()) {
            err.println("error: Java compilation failed");
          }
          return EXIT_ERROR;
        }
        writeProgramsIndex(tempDir, transpiledUnits);
        byte[] embeddedConfigBytes =
            prepareEmbeddedConfig(loadedConfigPath, unmergedConfig, Path.of(""));
        JarPackager.packageJar(
            tempDir, outputJar, mainClass, jarClassPath, embeddedConfigBytes, options.profile());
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
    List<Path> plannedJavaOutputs = new ArrayList<>(generatedUnits.size());
    for (GeneratedJava generated : generatedUnits) {
      plannedJavaOutputs.add(outputDir.resolve(generated.relativeJavaPath()));
    }
    if (!checkGeneratedOutputCollisions(
        plannedJavaOutputs, false, outputDir, runtimeCopy, runtimeJar, buildInputs, err)) {
      return EXIT_ERROR;
    }

    try {
      Files.createDirectories(outputDir);
    } catch (IOException e) {
      err.println(
          "error: failed to create output directory '" + outputDir + "': " + describeIoError(e));
      return EXIT_ERROR;
    }

    for (int i = 0; i < generatedUnits.size(); i++) {
      GeneratedJava generated = generatedUnits.get(i);
      Path outputFile = plannedJavaOutputs.get(i);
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
      List<TranspiledUnit> transpiledUnits,
      List<GeneratedJava> generatedUnits,
      String entryClassName,
      List<ClasspathEntry> extraClasspathEntries,
      ProgramRunner.RunOptions runOptions,
      PrintStream out,
      PrintStream err,
      boolean inheritStdIo) {
    Path tempDir = null;
    try {
      ManifestClasspath manifestClasspath =
          collectManifestClasspathEntries(extraClasspathEntries, null, err);
      if (manifestClasspath == null) {
        return EXIT_ERROR;
      }
      tempDir = Files.createTempDirectory("cblang-run-");
      boolean useClasspathJar = hasAliasJar(extraClasspathEntries);
      Path classesDir =
          useClasspathJar ? Files.createDirectory(tempDir.resolve("classes")) : tempDir;
      CompileResult compileResult =
          manifestClasspath.useOrderedCompileClasspath()
              ? JavaSourceCompiler.compileOrdered(
                  generatedUnits, classesDir, manifestClasspath.orderedLookupPaths())
              : JavaSourceCompiler.compile(
                  generatedUnits, classesDir, manifestClasspath.orderedLookupPaths());
      for (Diagnostic diagnostic : compileResult.diagnostics()) {
        err.println(diagnostic.format());
      }
      if (!compileResult.success()) {
        if (compileResult.diagnostics().isEmpty()) {
          err.println("error: Java compilation failed for " + entryClassName);
        }
        return EXIT_ERROR;
      }
      writeProgramsIndex(classesDir, transpiledUnits);

      ProgramRunner.RunOptions effectiveRunOptions = runOptions;
      if (useClasspathJar) {
        // The java launcher canonicalizes -cp entries, which loses symlink URL contexts for
        // relative manifest Class-Path resolution; route extras through a manifest-only JAR
        // instead.
        Path classpathJar = writeRunClasspathJar(tempDir, extraClasspathEntries);
        effectiveRunOptions =
            new ProgramRunner.RunOptions(
                List.of(classpathJar), runOptions.systemProperties(), runOptions.programArgs());
      }

      // Flush before child JVM launch so COBOL warnings on stderr precede child output.
      err.flush();
      out.flush();

      if (inheritStdIo) {
        return ProgramRunner.run(classesDir, entryClassName, effectiveRunOptions);
      }
      return ProgramRunner.run(classesDir, entryClassName, effectiveRunOptions, out, err);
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

  private static void collectReferencedInteropTypes(
      AnalyzedProgram prog, List<AnalyzedProgram.ReferencedInteropType> out) {
    out.addAll(prog.referencedInteropTypes());
    for (AnalyzedProgram nested : prog.nestedPrograms()) {
      collectReferencedInteropTypes(nested, out);
    }
  }

  private static TranspiledUnit findUnitByFqcn(List<TranspiledUnit> units, String fqcn) {
    for (TranspiledUnit unit : units) {
      if (unit.generated().fqcn().equals(fqcn)) {
        return unit;
      }
    }
    return null;
  }

  private static int countUnitsFromSameSource(
      List<TranspiledUnit> units, TranspiledUnit entryUnit) {
    if (entryUnit == null) {
      return 0;
    }
    int count = 0;
    for (TranspiledUnit unit : units) {
      if (isSamePath(unit.resolvedSourcePath(), entryUnit.resolvedSourcePath())) {
        count++;
      }
    }
    return count;
  }

  private static void writeProgramsIndex(Path classesDir, List<TranspiledUnit> transpiledUnits)
      throws IOException {
    writeProgramsIndex(classesDir, transpiledUnits, null);
  }

  private static void writeProgramsIndex(
      Path classesDir, List<TranspiledUnit> transpiledUnits, Path existingIndex)
      throws IOException {
    if (transpiledUnits == null || transpiledUnits.isEmpty()) {
      return;
    }
    java.util.TreeMap<String, String> entries = new java.util.TreeMap<>();
    if (existingIndex != null && Files.isRegularFile(existingIndex)) {
      entries.putAll(CblProgramsIndex.parse(existingIndex));
    }
    Map<String, String> currentBuildEntries = new LinkedHashMap<>();
    for (TranspiledUnit unit : transpiledUnits) {
      String id = unit.analyzed().ast().programId().trim().toUpperCase(Locale.ROOT);
      if (id.indexOf('\n') >= 0 || id.indexOf('\r') >= 0) {
        throw new IOException("PROGRAM-ID must not contain line breaks: " + id);
      }
      String fqcn = unit.generated().fqcn();
      String prev = currentBuildEntries.putIfAbsent(id, fqcn);
      if (prev != null && !prev.equals(fqcn)) {
        throw new IOException(
            "duplicate PROGRAM-ID index key '"
                + id
                + "' maps to both '"
                + prev
                + "' and '"
                + fqcn
                + "'");
      }
      entries.put(id, fqcn);
    }
    if (entries.isEmpty()) {
      return;
    }
    Path indexPath = classesDir.resolve(CblProgramsIndex.RESOURCE_PATH);
    Path parent = indexPath.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Files.writeString(indexPath, CblProgramsIndex.format(entries), StandardCharsets.UTF_8);
  }

  private static boolean hasAliasJar(List<ClasspathEntry> entries) {
    for (ClasspathEntry entry : entries) {
      if (Files.isRegularFile(entry.lookupPath())
          && !entry.lookupPath().equals(entry.identityPath())) {
        return true;
      }
    }
    return false;
  }

  private static Path writeRunClasspathJar(Path tempDir, List<ClasspathEntry> entries)
      throws IOException {
    List<String> classPathTokens = new ArrayList<>(entries.size());
    for (ClasspathEntry entry : entries) {
      Path lookup = entry.lookupPath();
      String token = lookup.toUri().toASCIIString();
      if (Files.isDirectory(lookup) && !token.endsWith("/")) {
        token = token + "/";
      }
      if (!classPathTokens.contains(token)) {
        classPathTokens.add(token);
      }
    }
    Manifest manifest = new Manifest();
    Attributes attrs = manifest.getMainAttributes();
    attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
    attrs.put(Attributes.Name.CLASS_PATH, String.join(" ", classPathTokens));

    Path classpathJar = tempDir.resolve("cblang-run-classpath.jar");
    try (OutputStream out = Files.newOutputStream(classpathJar);
        JarOutputStream jarOut = new JarOutputStream(out, manifest)) {
      // Manifest-only JAR; JarOutputStream emits META-INF/MANIFEST.MF on construction.
      jarOut.finish();
    }
    return classpathJar;
  }

  private static Path resolveJarLookupParent(Path rawOutputJar, Path jarParent) {
    if (rawOutputJar == null || jarParent == null) {
      return null;
    }
    Path rawParent = rawOutputJar.getParent();
    return rawParent != null ? resolveClasspathLookupPath(rawParent, jarParent) : null;
  }

  private static Path rebaseManifestEntryForSharedOutputAlias(
      Path rawJarParent, Path jarParent, Path absEntry) {
    if (rawJarParent == null || jarParent == null) {
      return absEntry;
    }
    Path commonPrefix = commonPathPrefix(rawJarParent, absEntry);
    if (commonPrefix == null || commonPrefix.getNameCount() == 0) {
      return absEntry;
    }
    Path commonReal;
    try {
      commonReal = resolveJarPath(commonPrefix);
    } catch (IOException ignored) {
      return absEntry;
    }
    if (commonReal.equals(commonPrefix)) {
      return absEntry;
    }
    // Only strip a shared alias when the remaining output-parent suffix stays physically aligned
    // with jarParent; output file symlinks and symlinked subdirs keep absEntry intact.
    if (commonPrefix.equals(rawJarParent)) {
      if (!commonReal.equals(jarParent)) {
        return absEntry;
      }
    } else {
      Path jarSuffix = commonPrefix.relativize(rawJarParent);
      if (hasSymlinkSegment(commonReal, jarSuffix)) {
        return absEntry;
      }
      Path candidateParent = commonReal.resolve(jarSuffix);
      if (!candidateParent.equals(jarParent) && !isSamePath(candidateParent, jarParent)) {
        return absEntry;
      }
    }
    Path rebased =
        commonPrefix.equals(absEntry)
            ? commonReal
            : commonReal.resolve(commonPrefix.relativize(absEntry));
    if (Files.isDirectory(absEntry)) {
      return rebased;
    }
    if (!Files.isRegularFile(absEntry)
        || !manifestClassPathPreservesResolution(absEntry, rebased)) {
      return absEntry;
    }
    return rebased;
  }

  private record ManifestUrlPair(String originalKey, String rebasedKey) {}

  private record ManifestPairQueueEntry(URL originalUrl, URL rebasedUrl, List<String> tokens) {}

  private static boolean manifestClassPathPreservesResolution(
      Path originalEntry, Path rebasedEntry) {
    Path rootId;
    try {
      rootId = resolveJarPath(originalEntry);
      if (!rootId.equals(resolveJarPath(rebasedEntry))) {
        return false;
      }
    } catch (IOException ignored) {
      return false;
    }
    Map<Path, List<String>> manifestTokensCache = new LinkedHashMap<>();
    List<String> rootTokens =
        manifestTokensCache.computeIfAbsent(rootId, Main::readManifestClassPathTokensOrNull);
    if (rootTokens == null) {
      return false;
    }
    if (rootTokens.isEmpty()) {
      return true;
    }
    URL origRootUrl;
    URL rebasedRootUrl;
    try {
      origRootUrl = originalEntry.toAbsolutePath().toUri().toURL();
      rebasedRootUrl = rebasedEntry.toAbsolutePath().toUri().toURL();
    } catch (MalformedURLException ignored) {
      return false;
    }
    Set<ManifestUrlPair> visitedPairs = new LinkedHashSet<>();
    Deque<ManifestPairQueueEntry> queue = new ArrayDeque<>();
    visitedPairs.add(
        new ManifestUrlPair(manifestUrlKey(origRootUrl), manifestUrlKey(rebasedRootUrl)));
    queue.add(new ManifestPairQueueEntry(origRootUrl, rebasedRootUrl, rootTokens));
    int totalExpansions = 0;
    while (!queue.isEmpty()) {
      ManifestPairQueueEntry current = queue.removeFirst();
      for (String token : current.tokens()) {
        URL origChildUrl;
        URL rebasedChildUrl;
        boolean origMalformed = false;
        boolean rebasedMalformed = false;
        try {
          origChildUrl = resolveManifestUrl(current.originalUrl(), token);
        } catch (MalformedURLException ignored) {
          origChildUrl = null;
          origMalformed = true;
        }
        try {
          rebasedChildUrl = resolveManifestUrl(current.rebasedUrl(), token);
        } catch (MalformedURLException ignored) {
          rebasedChildUrl = null;
          rebasedMalformed = true;
        }
        if (origMalformed || rebasedMalformed) {
          if (origMalformed && rebasedMalformed) {
            continue;
          }
          return false;
        }
        boolean origFile = "file".equalsIgnoreCase(origChildUrl.getProtocol());
        boolean rebasedFile = "file".equalsIgnoreCase(rebasedChildUrl.getProtocol());
        if (!origFile || !rebasedFile) {
          if (!origFile
              && !rebasedFile
              && origChildUrl.toExternalForm().equals(rebasedChildUrl.toExternalForm())) {
            continue;
          }
          return false;
        }
        Path origRef = ClasspathResolver.toLocalFilePath(origChildUrl);
        Path rebasedRef = ClasspathResolver.toLocalFilePath(rebasedChildUrl);
        if (origRef == null || rebasedRef == null) {
          return false;
        }
        // Resolve existing ancestors too so diverging nonexisting targets (e.g. ../dep.jar or
        // ../cblang-runtime.jar) keep the original lookup path.
        Path origId;
        Path rebasedId;
        try {
          origId = resolveJarPath(origRef);
          rebasedId = resolveJarPath(rebasedRef);
        } catch (IOException ignored) {
          return false;
        }
        if (!origId.equals(rebasedId)) {
          return false;
        }
        boolean origIsFile = Files.isRegularFile(origRef);
        if (origIsFile != Files.isRegularFile(rebasedRef)
            || Files.isDirectory(origRef) != Files.isDirectory(rebasedRef)) {
          return false;
        }
        if (!origIsFile) {
          continue;
        }
        List<String> childTokens =
            manifestTokensCache.computeIfAbsent(origId, Main::readManifestClassPathTokensOrNull);
        if (childTokens == null) {
          return false;
        }
        if (childTokens.isEmpty()) {
          continue;
        }
        ManifestUrlPair pair =
            new ManifestUrlPair(manifestUrlKey(origChildUrl), manifestUrlKey(rebasedChildUrl));
        if (visitedPairs.add(pair)) {
          if (totalExpansions >= MAX_MANIFEST_EXPANSIONS) {
            return false;
          }
          totalExpansions++;
          queue.add(new ManifestPairQueueEntry(origChildUrl, rebasedChildUrl, childTokens));
        }
      }
    }
    return true;
  }

  private static Path commonPathPrefix(Path first, Path second) {
    Path firstRoot = first.getRoot();
    Path secondRoot = second.getRoot();
    if (firstRoot == null || !firstRoot.equals(secondRoot)) {
      return null;
    }
    int limit = Math.min(first.getNameCount(), second.getNameCount());
    int matched = 0;
    while (matched < limit && first.getName(matched).equals(second.getName(matched))) {
      matched++;
    }
    return matched == 0 ? firstRoot : firstRoot.resolve(first.subpath(0, matched));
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
    Path effectiveCfg =
        loadedConfigPath.isAbsolute() ? loadedConfigPath : buildCwd.resolve(loadedConfigPath);
    if (unmergedConfig != null) {
      RebasePrefix inProject = findInProjectConfigPrefix(effectiveCfg, buildCwd);
      if (inProject != null) {
        return unmergedConfig
            .resolveRelativePaths(inProject.prefix(), inProject.allowLeadingCollapse())
            .toToml()
            .getBytes(StandardCharsets.UTF_8);
      }
    }
    return Files.readAllBytes(effectiveCfg);
  }

  private record RebasePrefix(Path prefix, boolean allowLeadingCollapse) {}

  private static RebasePrefix findInProjectConfigPrefix(Path configPath, Path buildCwd) {
    Path rawParent = configPath.toAbsolutePath().getParent();
    if (rawParent == null) {
      return null;
    }
    if (containsParentTraversal(rawParent)) {
      Path cwdReal = resolveExistingDir(buildCwd);
      Path cfgParentReal = resolveExistingDir(rawParent);
      if (cwdReal != null
          && cfgParentReal != null
          && cfgParentReal.startsWith(cwdReal)
          && !cfgParentReal.equals(cwdReal)) {
        return new RebasePrefix(cwdReal.relativize(cfgParentReal), true);
      }
      return null;
    }
    Path cwdAbs = buildCwd.toAbsolutePath().normalize();
    Path parentAbs = rawParent.normalize();
    if (parentAbs.startsWith(cwdAbs)) {
      if (parentAbs.equals(cwdAbs)) {
        return null;
      }
      Path relPrefix = cwdAbs.relativize(parentAbs);
      return new RebasePrefix(relPrefix, !hasSymlinkSegment(cwdAbs, relPrefix));
    }
    if (isSamePath(parentAbs, cwdAbs)) {
      return null;
    }
    // On lexical miss (e.g. external symlink to project root or /var vs /private/var), rebase only
    // the suffix below the ancestor identifying buildCwd.
    for (Path ancestor = parentAbs.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
      if (isSamePath(ancestor, cwdAbs)) {
        Path relPrefix = ancestor.relativize(parentAbs);
        return new RebasePrefix(relPrefix, !hasSymlinkSegment(ancestor, relPrefix));
      }
    }
    return null;
  }

  private static boolean hasSymlinkSegment(Path baseDir, Path relPrefix) {
    Path current = baseDir;
    for (Path part : relPrefix) {
      current = current.resolve(part);
      if (Files.isSymbolicLink(current)) {
        return true;
      }
    }
    return false;
  }

  private static Path resolveConfigPath(Path cfgPath) {
    Path abs = cfgPath.toAbsolutePath();
    Path parent = abs.getParent();
    Path fileName = abs.getFileName();
    if (parent == null || fileName == null) {
      return abs;
    }
    if (containsParentTraversal(parent)) {
      Path resolvedParent = resolveExistingDir(parent);
      return resolvedParent != null ? resolvedParent.resolve(fileName) : abs;
    }
    return parent.normalize().resolve(fileName);
  }

  private static boolean containsParentTraversal(Path path) {
    for (Path part : path) {
      if ("..".equals(part.toString())) {
        return true;
      }
    }
    return false;
  }

  private static Path resolveExistingDir(Path dir) {
    if (dir == null) {
      return null;
    }
    try {
      return dir.toRealPath();
    } catch (IOException ignored) {
      return null;
    }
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
