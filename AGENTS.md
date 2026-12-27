# CBLang — Agent Notes

## Project

CBLang is a Java 21 transpiler for a hybrid COBOL language (classic COBOL compatibility with modern extensions) that emits Java 21 source, compiled classes, or executable JARs linked against `:cblang-runtime` and executes on the JVM, with future z/OS considerations in mind. Built as a multi-project Gradle Kotlin DSL build (`settings.gradle.kts`, `build.gradle.kts`, `cblang-runtime/build.gradle.kts`) and `./gradlew` with zero external runtime dependencies. See [README.md](README.md) for usage and roadmap, [docs/phase-1-design.md](docs/phase-1-design.md), [docs/phase-2-design.md](docs/phase-2-design.md), [docs/phase-3-design.md](docs/phase-3-design.md), and [docs/phase-4-design.md](docs/phase-4-design.md) for the implemented specifications, and [docs/bug-tracker.md](docs/bug-tracker.md) for cross-run bug and hotspot tracking. For classic COBOL / Enterprise COBOL language semantics, refer to the [IBM Enterprise COBOL for z/OS 6.4 Language Reference](https://www.ibm.com/docs/en/SS6SG3_6.4.0/pdf/lrmvs.pdf).

Module and package layout:
- `cblang-runtime/src/main/java/dev/cblang/runtime/` — pure-JDK 21 runtime library (`cblang-runtime.jar`): `config/` (`TomlParser`, `TomlParseException`, `CblangConfig`, `CblRuntimeContext`), `data/` (`CblData`, `CblCodec`, `CblEncoding`, `CblCollation`, `CblEdit`, `CblStringOps`, `CblFunctions`, `CblControlFlowSignal`, `CblStopRun`, `CblExitSection`), `io/` (`CblAdvancing`, `CblConsole`, `CblFile`, `CblFileSpec`, `CblOpenMode`, `CblStartOp`, `CblFileBackend`, `CblFileHandle`, `LocalFileBackend`, `OptionalEmptyHandle`, `LocalLineSequentialHandle`, `LocalSequentialHandle`, `LocalRelativeHandle`, `LocalIndexedHandle`), `interop/` (`CblInterop`, `CblInteropException`), `call/` (`CblSubprogram`, `CblSubprogramProvider`, `CblProgramNames`, `CblProgramsIndex`, `CblProgramRegistry`, `ProviderDiscovery`, `ReflectiveSubprogramAdapter`, `CblArg`, `CblSlice`, `CblObjectRef`, `CblExitProgram`, `CblCallException`, `CblLinkageException`)
- `cblang-runtime/src/test/` — runtime unit tests (`./gradlew :cblang-runtime:test`, included in `./gradlew check`)
- `src/main/java/dev/cblang/cli/` — entrypoint (`Main`), CLI argument parsing (`CliOptions`), `cblang.toml`/profile/packaging/encoding/interop flags, and `build`/`run`/`classpath` and `--help`/`-h` dispatch
- `src/main/java/dev/cblang/diagnostic/` — diagnostic model (`SourcePosition`, `SourceSpan` with include stack, `Severity`, `Diagnostic`, `DiagnosticBag`)
- `src/main/java/dev/cblang/frontend/` — fixed/free-format preprocessor (`PreprocessedSource`, `SourceFormat`, `SourcePreprocessor`, `FixedFormatPreprocessor`), copybooks (`CopybookResolver`, `CopybookExpander`), and lexer (`Lexer`, `Token`, `TokenType`)
- `src/main/java/dev/cblang/ast/` — immutable Java 21 `record`/`sealed interface` AST nodes (incl. `CompilationUnit`, `SpecialNames`, `Alphabet`, `CallStmt`, `CancelStmt`, `ProgramAttributes`)
- `src/main/java/dev/cblang/parser/` — `PicParser` and hand-written recursive descent `Parser` with package-private helpers (`EnvironmentDivisionParser`, `ExpressionConditionParser`, `ControlFlowFileIoParser`, `StatementParser`) including Area A/B warnings
- `src/main/java/dev/cblang/semantic/` — symbol table, `DataLayoutCalculator` (`OffsetExpr`/`LengthExpr`), `NamingUtil`, `ClasspathResolver`, `PIC`/`USAGE`/`VALUE`, OO COBOL `REPOSITORY`/`INVOKE`, subprogram/nested scoping (`COMMON`, `IS GLOBAL`), bounded Complex ODO, and extended File I/O validation (`SemanticAnalyzer`, `AlphabetValidator`, `CallSignatureValidator`, `NestedScopeContext`, `DataDivisionValidator`, `FileInteropAnalyzer`, `ProcedureStatementAnalyzer`)
- `src/main/java/dev/cblang/codegen/` — Java 21 source emitter (`JavaCodeGenerator`, `ControlFlowExprEmitter`, `MoveArithmeticEmitter`, `FileIoInteropEmitter`, `StringTableEmitter`, `SubprogramEmitter`, `RecordViewEmitter`, `CodegenHelpers`, `GeneratedJava`) with opt-in `--package` and on-demand `dev.cblang.runtime.*` imports
- `src/main/java/dev/cblang/compiler/` — in-process `javax.tools.JavaCompiler` wrapper (`JavaSourceCompiler`, `CompileResult`), child JVM runner (`ProgramRunner`, `RunResult`), `ClassFileInspector`, `JarPackager`, `TempDirectories`, and `RuntimeClasspath`
- `src/test/` — JUnit Jupiter 6.1.3 unit tests per package, shared `support/CobolTestHarness`, COBOL specification conformance suite under `dev.cblang.spec` (`@Tag("spec")`), and codegen hardening tests (`./gradlew test` / `./gradlew cobolSpecTest` / `./gradlew check`)
- `src/e2eTest/` — isolated opaque-box domain CLI E2E test suite (`CblangCliHarness`, `CliWorkflowE2eTest`, `CopybookE2eTest`, `JavaInteropE2eTest`, `FileIoE2eTest`, `SubprogramE2eTest`, `RealWorldScenariosE2eTest`; `./gradlew e2eTest`, runs `installDist` automatically)

## Commands & Tooling

All build, test, formatting, and analysis tasks run through the bundled Gradle wrapper (`./gradlew`, JDK 21 toolchain):

- **Full CI verification:** `./gradlew check e2eTest` — matches `.github/workflows/ci.yml` (Spotless formatting check, all unit/spec tests across root and `:cblang-runtime`, and the opaque-box CLI E2E suite). CI also runs the JDK 25 host interop and Java 21 bytecode-version check when JDK 25 is installed alongside JDK 21: `./gradlew -PtestJdk=25 :test --tests '*ClasspathResolverTest' --tests '*JavaInteropCodegenTest' --tests '*CompilerRunnerTest' e2eTest --tests '*JavaInteropE2eTest'`.
- **Format check + unit/spec tests:** `./gradlew check` — runs `spotlessCheck` and unit/spec tests for both modules (does not run `e2eTest`).
- **COBOL spec conformance suite:** `./gradlew cobolSpecTest` — runs the `@Tag("spec")` conformance suite under `src/test/java/dev/cblang/spec/`.
- **Unit & spec tests:** `./gradlew test` (or `./gradlew :cblang-runtime:test` for runtime only; filter with `--tests <pattern>`).
- **E2E CLI tests:** `./gradlew e2eTest` — runs `installDist` automatically and tests `build/install/cblang/bin/cblang` as an opaque box (supports `-De2e.tags=cli,copybooks,interop,file-io,scenarios` and `-Dcblang.bin=<path>`).
- **Build CLI distribution:** `./gradlew installDist` — builds the executable CLI at `build/install/cblang/bin/cblang` alongside `cblang-runtime.jar`.
- **Code formatting (Spotless):** `./gradlew spotlessApply` formats all Java sources with Google Java Format (`2.0.0`, 2-space indent, 100-char line length); `./gradlew spotlessCheck` verifies formatting without modifying files.
- **Static analysis (Qodana):** `./gradlew qodanaScan` — runs JetBrains Qodana JVM Community per `qodana.yaml` (requires Docker; writes results to `build/qodana/results`).

## Implementation style

Prefer the simplest change that is correct and maintainable. Extend existing types, flows, and helpers before inventing parallel abstractions or new layers.

Stay inside the requested scope. Do not expand into nearby cleanups, refactors, or “while we’re here” features unless asked. A few focused files beats a new subsystem.

If a fix or feature seems to need a large redesign, many new types, or a lot of branching, stop and ask instead of shipping a sprawling solution. Asking for a preference, a smaller scope, or help is encouraged.

Comments: use sparingly, prefer inline `//`, and only where behavior is non-obvious or easy to break (quirks, order dependencies, COBOL-to-Java semantic edges). Do not narrate what the code already says.

## Existing behavior

Before extending functionality, consider what existing behavior or classic COBOL compatibility your change might break. New features and modern extensions are cool, but not if they break existing transpilation or runtime semantics along the way.

## Testing

Add or update tests for behavior that matters, especially regressions across parsing, Java code generation, and end-to-end execution. Prefer a few focused, high-signal tests over many thin or overlapping ones. Extend an existing test when that covers the change; do not add suites, fixtures, or permutations that mostly restate the same path.

## Working conventions

Inspect `git status --short` first and preserve unrelated work. Do not use branch prefixes (e.g., `feat/`, `fix/`) when naming branches. Never print or commit credentials, tokens, or user state. Keep changes focused. If you alter a documented command, CLI flag, or language/architecture guarantee, update [README.md](README.md) (and any corresponding docs) in the same change.
