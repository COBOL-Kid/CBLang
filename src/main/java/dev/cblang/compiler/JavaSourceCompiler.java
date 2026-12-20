package dev.cblang.compiler;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.diagnostic.Diagnostic;
import dev.cblang.diagnostic.Severity;
import dev.cblang.diagnostic.SourcePosition;
import java.io.IOException;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

public final class JavaSourceCompiler {
  public static final int TARGET_RELEASE = 21;

  // JLS 21 reserved keywords (51 incl. '_') plus boolean/null literals.
  private static final Set<String> JAVA_KEYWORDS =
      Set.of(
          "abstract",
          "assert",
          "boolean",
          "break",
          "byte",
          "case",
          "catch",
          "char",
          "class",
          "const",
          "continue",
          "default",
          "do",
          "double",
          "else",
          "enum",
          "extends",
          "final",
          "finally",
          "float",
          "for",
          "goto",
          "if",
          "implements",
          "import",
          "instanceof",
          "int",
          "interface",
          "long",
          "native",
          "new",
          "package",
          "private",
          "protected",
          "public",
          "return",
          "short",
          "static",
          "strictfp",
          "super",
          "switch",
          "synchronized",
          "this",
          "throw",
          "throws",
          "transient",
          "try",
          "void",
          "volatile",
          "while",
          "_",
          "true",
          "false",
          "null");

  // JLS 21 §3.8 restricted type identifiers (disallowed as type names, legal as package segments).
  static final Set<String> RESTRICTED_TYPE_NAMES =
      Set.of("var", "yield", "record", "sealed", "permits");

  // Custom non-standard location avoids javac auto-expanding manifest Class-Path entries and
  // deduplicating symlinked JAR aliases when the caller already expanded the classpath in order.
  private static final JavaFileManager.Location ORDERED_CLASS_PATH =
      new JavaFileManager.Location() {
        @Override
        public String getName() {
          return "CBLANG_ORDERED_CLASS_PATH";
        }

        @Override
        public boolean isOutputLocation() {
          return false;
        }
      };

  private JavaSourceCompiler() {}

  public static CompileResult compile(GeneratedJava source, Path outputDir) {
    Objects.requireNonNull(source, "source");
    return compile(List.of(source), outputDir, List.of());
  }

  public static CompileResult compile(
      List<GeneratedJava> sources, Path outputDir, List<Path> extraClasspath) {
    return compile(sources, outputDir, extraClasspath, ToolProvider.getSystemJavaCompiler(), true);
  }

  public static CompileResult compileOrdered(
      List<GeneratedJava> sources, Path outputDir, List<Path> orderedClasspath) {
    return compile(
        sources, outputDir, orderedClasspath, ToolProvider.getSystemJavaCompiler(), false);
  }

  // Package-private overload enables deterministic unit testing of compiler == null and synthetic
  // tasks.
  static CompileResult compile(GeneratedJava source, Path outputDir, JavaCompiler compiler) {
    Objects.requireNonNull(source, "source");
    return compile(List.of(source), outputDir, List.of(), compiler, true);
  }

  static CompileResult compile(
      List<GeneratedJava> sources,
      Path outputDir,
      List<Path> extraClasspath,
      JavaCompiler compiler) {
    return compile(sources, outputDir, extraClasspath, compiler, true);
  }

  private static CompileResult compile(
      List<GeneratedJava> sources,
      Path outputDir,
      List<Path> extraClasspath,
      JavaCompiler compiler,
      boolean expandManifestClassPath) {
    Objects.requireNonNull(sources, "sources");
    Objects.requireNonNull(outputDir, "outputDir");
    Objects.requireNonNull(extraClasspath, "extraClasspath");
    if (sources.isEmpty()) {
      return failedResult(outputDir, "unknown.java", "No Java sources provided for compilation");
    }

    for (GeneratedJava source : sources) {
      Objects.requireNonNull(source, "source");
      String packageName = source.packageName();
      if (!packageName.isEmpty() && !isValidPackageName(packageName)) {
        return failedResult(
            outputDir,
            source.relativeJavaPath(),
            "Invalid Java package name: '" + packageName + "'");
      }
      String className = source.className();
      if (!isValidSimpleClassName(className)) {
        return failedResult(
            outputDir, source.relativeJavaPath(), "Invalid Java class name: '" + className + "'");
      }
    }

    String fallbackFileName = sources.get(0).relativeJavaPath();
    if (compiler == null) {
      return failedResult(
          outputDir,
          fallbackFileName,
          "No system Java compiler is available (a JDK is required to run COBOL programs)");
    }

    List<Path> classPath = new ArrayList<>(1 + extraClasspath.size());
    classPath.add(RuntimeClasspath.runtimeEntry());
    for (Path cp : extraClasspath) {
      if (cp != null) {
        classPath.add(cp.toAbsolutePath().normalize());
      }
    }

    DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
    StringWriter compilerOutput = new StringWriter();
    boolean ok;
    try {
      Files.createDirectories(outputDir);
      try (StandardJavaFileManager fileManager =
          compiler.getStandardFileManager(collector, Locale.ROOT, StandardCharsets.UTF_8)) {
        // Bind CLASS_PATH strictly to :cblang-runtime + explicit user entries (never host
        // java.class.path and never outputDir) so transpiler internals stay isolated.
        fileManager.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(outputDir));
        fileManager.setLocationFromPaths(StandardLocation.SOURCE_PATH, List.of());
        JavaFileManager taskFileManager;
        if (expandManifestClassPath) {
          fileManager.setLocationFromPaths(StandardLocation.CLASS_PATH, classPath);
          taskFileManager = fileManager;
        } else {
          fileManager.setLocationFromPaths(StandardLocation.CLASS_PATH, List.of());
          fileManager.setLocationFromPaths(ORDERED_CLASS_PATH, classPath);
          taskFileManager = new OrderedClassPathFileManager(fileManager);
        }

        List<String> options =
            List.of(
                "--release",
                Integer.toString(TARGET_RELEASE),
                "-encoding",
                "UTF-8",
                "-proc:none",
                "-implicit:none");
        List<JavaFileObject> units = new ArrayList<>(sources.size());
        for (GeneratedJava source : sources) {
          units.add(new InMemoryJavaSource(source.relativeJavaPath(), source.sourceCode()));
        }
        JavaCompiler.CompilationTask task =
            compiler.getTask(compilerOutput, taskFileManager, collector, options, null, units);
        ok = Boolean.TRUE.equals(task.call());
      }
    } catch (IOException | IllegalArgumentException e) {
      String detail = e.getMessage();
      String message =
          (detail != null && !detail.isBlank()) ? detail : e.getClass().getSimpleName();
      return failedResult(outputDir, fallbackFileName, "Failed to compile Java source: " + message);
    }

    List<Diagnostic> translated = new ArrayList<>();
    for (javax.tools.Diagnostic<? extends JavaFileObject> diagnostic : collector.getDiagnostics()) {
      translated.add(toDiagnostic(diagnostic, fallbackFileName));
    }

    boolean hasError = translated.stream().anyMatch(d -> d.severity() == Severity.ERROR);
    if (!ok && !hasError) {
      String rawOutput = compilerOutput.toString().trim();
      String message =
          rawOutput.isEmpty()
              ? "Java compilation failed for '" + sources.get(0).fqcn() + "'"
              : rawOutput;
      translated.add(
          new Diagnostic(Severity.ERROR, new SourcePosition(fallbackFileName, 1, 1), message));
      hasError = true;
    }

    boolean success = ok && !hasError;
    return new CompileResult(success, outputDir, translated);
  }

  static boolean isValidSimpleClassName(String name) {
    return name != null
        && isValidIdentifierSegment(name, 0, name.length())
        && !RESTRICTED_TYPE_NAMES.contains(name);
  }

  public static boolean isValidPackageName(String packageName) {
    if (packageName == null || packageName.isEmpty()) {
      return false;
    }
    int start = 0;
    while (true) {
      int dot = packageName.indexOf('.', start);
      int end = (dot == -1) ? packageName.length() : dot;
      if (!isValidIdentifierSegment(packageName, start, end)) {
        return false;
      }
      if (dot == -1) {
        return true;
      }
      start = dot + 1;
    }
  }

  static boolean isValidIdentifierSegment(String s, int start, int end) {
    if (s == null || start < 0 || end > s.length() || start >= end) {
      return false;
    }
    int i = start;
    int firstCp = s.codePointAt(i);
    // Reject ISO control and identifier-ignorable chars (e.g. NUL passes isJavaIdentifierPart).
    if (!Character.isJavaIdentifierStart(firstCp)
        || Character.isISOControl(firstCp)
        || Character.isIdentifierIgnorable(firstCp)) {
      return false;
    }
    i += Character.charCount(firstCp);
    while (i < end) {
      int cp = s.codePointAt(i);
      if (!Character.isJavaIdentifierPart(cp)
          || Character.isISOControl(cp)
          || Character.isIdentifierIgnorable(cp)) {
        return false;
      }
      i += Character.charCount(cp);
    }
    return !JAVA_KEYWORDS.contains(s.substring(start, end));
  }

  static Diagnostic toDiagnostic(
      javax.tools.Diagnostic<? extends JavaFileObject> diagnostic, String fallbackFileName) {
    Severity severity = mapSeverity(diagnostic.getKind());
    String sourceName = extractSourceName(diagnostic, fallbackFileName);
    int line = clampPosition(diagnostic.getLineNumber());
    int column = clampPosition(diagnostic.getColumnNumber());
    String message = diagnostic.getMessage(Locale.ROOT);
    if (message == null || message.isBlank()) {
      String code = diagnostic.getCode();
      message =
          (code != null && !code.isBlank())
              ? code
              : "Java compilation diagnostic (" + diagnostic.getKind() + ")";
    }
    return new Diagnostic(severity, new SourcePosition(sourceName, line, column), message);
  }

  static Severity mapSeverity(javax.tools.Diagnostic.Kind kind) {
    return kind == javax.tools.Diagnostic.Kind.ERROR ? Severity.ERROR : Severity.WARNING;
  }

  static String extractSourceName(
      javax.tools.Diagnostic<? extends JavaFileObject> diagnostic, String fallbackFileName) {
    JavaFileObject source = diagnostic.getSource();
    if (source != null) {
      String name = source.getName();
      if (name != null) {
        if (name.startsWith("/") && name.indexOf('/', 1) == -1) {
          name = name.substring(1);
        }
        if (!name.isBlank()) {
          return name;
        }
      }
    }
    return fallbackFileName;
  }

  static int clampPosition(long value) {
    if (value <= 0L) {
      return 1;
    }
    if (value > Integer.MAX_VALUE) {
      return Integer.MAX_VALUE;
    }
    return (int) value;
  }

  private static CompileResult failedResult(Path outputDir, String fileName, String message) {
    return new CompileResult(
        false,
        outputDir,
        List.of(new Diagnostic(Severity.ERROR, new SourcePosition(fileName, 1, 1), message)));
  }

  private static final class OrderedClassPathFileManager
      extends ForwardingJavaFileManager<StandardJavaFileManager> {
    OrderedClassPathFileManager(StandardJavaFileManager fileManager) {
      super(fileManager);
    }

    private static Location redirect(Location location) {
      return location == StandardLocation.CLASS_PATH ? ORDERED_CLASS_PATH : location;
    }

    @Override
    public ClassLoader getClassLoader(Location location) {
      return super.getClassLoader(redirect(location));
    }

    @Override
    public Iterable<JavaFileObject> list(
        Location location, String packageName, Set<JavaFileObject.Kind> kinds, boolean recurse)
        throws IOException {
      return super.list(redirect(location), packageName, kinds, recurse);
    }

    @Override
    public String inferBinaryName(Location location, JavaFileObject file) {
      return super.inferBinaryName(redirect(location), file);
    }

    @Override
    public boolean hasLocation(Location location) {
      return super.hasLocation(redirect(location));
    }

    @Override
    public JavaFileObject getJavaFileForInput(
        Location location, String className, JavaFileObject.Kind kind) throws IOException {
      return super.getJavaFileForInput(redirect(location), className, kind);
    }

    @Override
    public FileObject getFileForInput(Location location, String packageName, String relativeName)
        throws IOException {
      return super.getFileForInput(redirect(location), packageName, relativeName);
    }

    @Override
    public boolean contains(Location location, FileObject fo) throws IOException {
      return super.contains(redirect(location), fo);
    }
  }

  private static final class InMemoryJavaSource extends SimpleJavaFileObject {
    private final String displayName;
    private final String sourceCode;

    InMemoryJavaSource(String relativeJavaPath, String sourceCode) {
      super(URI.create("string:///" + relativeJavaPath), Kind.SOURCE);
      this.displayName = relativeJavaPath;
      this.sourceCode = sourceCode;
    }

    @Override
    public String getName() {
      return displayName;
    }

    @Override
    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
      return sourceCode;
    }
  }
}
