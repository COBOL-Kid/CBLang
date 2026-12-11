# CBLang

**A modern approach to COBOL — transpiled to Java.**

> **Status:** Phase 1 & Phase 2 implemented — fixed-format and free-format COBOL-to-Java transpiler and runner with hierarchical `byte[]` records, procedure control flow, and sequential file I/O. See [docs/phase-1-design.md](docs/phase-1-design.md) and [docs/phase-2-design.md](docs/phase-2-design.md) for the implemented specifications, and [docs/phase-3-design.md](docs/phase-3-design.md) for the Phase 3 design specification.

## Overview

CBLang is a transpiler (written in Java) that takes COBOL-based source code, translates it into Java, and runs it on the JVM. The long-term goal is a **hybrid language**: preserving classic COBOL compatibility while gradually introducing modern language extensions and developer ergonomics.

At a high level, the target developer experience is straightforward: write COBOL/CBLang code, run a CLI command to transpile and execute it, and let the Java toolchain handle compilation and execution.

## Why Transpile to Java?

Rather than building a full standalone compiler and runtime from scratch, CBLang targets Java source code for two main reasons:

- **Leverage the Java/JVM ecosystem:** Reusing `javac`, the JVM, and standard Java tooling avoids building a low-level compiler backend while gaining portability, performance, and access to existing libraries.
- **Future z/OS considerations:** Targeting Java and the JVM keeps a practical path open for interoperability, workload integration, and modernization scenarios in z/OS environments down the road.

## High-Level Pipeline

```text
COBOL Source (.cbl, 80-column fixed-format or free-format)
        │
        ▼
Source Preprocessor & Lexer (>>SOURCE FORMAT, *> comments, continuations)
        │
        ▼
Recursive Descent Parser ──▶ Typed AST
        │
        ▼
Semantic Analyzer (Hierarchical Symbol Table, Byte Layout, File & Type Checks)
        │
        ▼
Java Code Generator (Hybrid Storage, 3-Mode Control Flow, On-Demand Helpers)
        │
        ▼
javac (in-process or standalone) ──▶ JVM Execution
```

## Build, Usage & Testing

**Prerequisites:** JDK 21 (the bundled Gradle wrapper `./gradlew` handles the build tool).

### Build the CLI

```bash
./gradlew installDist
```

This installs the executable CLI distribution at `build/install/cblang/bin/cblang`.

### CLI Commands

```bash
# Transpile a COBOL file and emit standalone <ClassName>.java
# Writes into the current directory by default, or <output-dir> (created if needed)
./build/install/cblang/bin/cblang build <file.cbl> [-o <output-dir>] [--free | --fixed | --format <fixed|free>]

# Transpile in memory, compile via javac to a temp directory, execute, and clean up
./build/install/cblang/bin/cblang run <file.cbl> [--free | --fixed | --format <fixed|free>]
```

Source format defaults to classic 80-column fixed-format COBOL. Pass `--free` / `--format free` (or use `>>SOURCE FORMAT FREE` / `>>SOURCE FORMAT FIXED` directives inside a `.cbl` file) to enable free-format mode with `*>` inline comments and `&` string literal concatenation. See [docs/phase-2-design.md](docs/phase-2-design.md) for the Phase 2 design specification.

Generated `.java` files have no `package` declaration and use standard JDK 21 classes only, so they can be compiled and executed directly with no CBLang runtime jar on the classpath:

```bash
javac HelloWorld.java && java HelloWorld
# or when emitted into an output directory:
javac out/HelloWorld.java && java -cp out HelloWorld
```

**Diagnostics:** Area A/B placement warnings print to `stderr` (`<file>:<line>:<col>: warning: ...`) without aborting execution. Lex, parse, semantic, and Java compilation errors print to `stderr` and exit with a non-zero status code without emitting broken `.java` files.

### Running Tests

```bash
# Unit tests and focused fixture E2E tests
./gradlew test

# Full opaque-box CLI E2E test suite (runs installDist automatically)
./gradlew e2eTest
```

### Formatting & Static Analysis

```bash
# Format Java sources (Google Java Format: 2-space indent, 100-char line length)
./gradlew spotlessApply

# Verify Java formatting (also runs automatically via ./gradlew check)
./gradlew spotlessCheck

# Run JetBrains Qodana Community for JVM using qodana.yaml (requires Docker; outputs to build/qodana/results)
./gradlew qodanaScan
```

## High-Level Roadmap

- **Phase 1 — MVP Transpiler & Runner *(Implemented)***
  - Classic 80-column fixed-format preprocessor (columns `1–6` & `73+` stripped, column `7` indicators/continuations, Area A/B warnings)
  - Program divisions (`IDENTIFICATION`, optional `ENVIRONMENT`, optional `DATA` / `WORKING-STORAGE`, `PROCEDURE`)
  - Elementary `01`/`77` data items with `PIC`/`PICTURE`, `USAGE` (`DISPLAY`, `COMP`, `COMP-1`, `COMP-2`, `COMP-3`, `COMP-4`, `BINARY`, `PACKED-DECIMAL`), and `VALUE` (literals & `SPACE`/`ZERO` figuratives)
  - `DISPLAY` (including `WITH NO ADVANCING`), fixed-width `MOVE`, `ADD`/`SUBTRACT`/`MULTIPLY`/`DIVIDE` (`GIVING`/`REMAINDER`), `COMPUTE`, `IF`/`ELSE` (`END-IF` and period-terminated), and `STOP RUN`
  - Standalone unnamed-package Java 21 output and `cblang build` / `cblang run` CLI
- **Phase 2 — Core COBOL Features & Free-Format Mode *(Implemented)***
  - Free-format source mode (`--free`/`--fixed`/`--format`, mid-file `>>SOURCE FORMAT` toggling, `*>` inline comments in both modes, free-format continuations, and `&` literal concatenation)
  - Per-target `ROUNDED`, `[NOT] [ON] SIZE ERROR`, explicit `END-*` scope terminators, `CONTINUE`, and `ACCEPT` (`stdin`, `DATE`, `DAY`, `DAY-OF-WEEK`, `TIME`)
  - Hierarchical `01`–`49`/`77`/`88` records, `FILLER`, hybrid plain/`byte[]` storage with `COMP-3` BCD / IBM-zoned + `SIGN` / big-endian binary / IEEE-754 codecs, `REDEFINES`, `OCCURS` (multi-dimensional, `DEPENDING ON`, `INDEXED BY`), `OF`/`IN` qualification, level-88 + `SET`, and `INITIALIZE`
  - Paragraphs, sections, inline and out-of-line `PERFORM` (`THRU`, `TIMES`, `UNTIL`, `VARYING`/`AFTER`), `GO TO` (+ `DEPENDING ON`), `EXIT` (`PERFORM [CYCLE]`, `PARAGRAPH`, `SECTION`), full `EVALUATE`, and adaptive 3-mode code generation
  - Sequential File I/O (`FILE-CONTROL`/`SELECT`/`ASSIGN TO`, `FILE SECTION`/`FD`, `LINE SEQUENTIAL` & fixed-length `SEQUENTIAL`, `OPEN`/`READ`/`WRITE`/`REWRITE`/`CLOSE`, 2-char `FILE STATUS`, and on-demand `_CblFile` with `try/finally` close hygiene)
- **Phase 3 — Enterprise COBOL, Configuration & Runtime Interoperability *(Planned — [design spec](docs/phase-3-design.md))***
  - First-class zero-dependency `cblang-runtime` module (migrating Phase 1–2 inline helpers and unifying all File I/O behind `CblFileBackend` SPI) plus standardized `cblang.toml` project/runtime configuration with profiles (`local`/`zos`), optional `--compile`/`--jar`, and `cblang classpath`
  - Copybooks & multi-file builds (`COPY`/`REPLACE`, `-I`/`--copybook-path`, `cblang.toml` library mappings, JAR-bundled copybooks under `META-INF/cblang/copybooks/`, include-stack diagnostics)
  - Enterprise COBOL completion & batch ergonomics (edited `PIC` masks, `STRING`/`UNSTRING`/`INSPECT`, reference modification, `CORRESPONDING`, `SEARCH`/`SEARCH ALL`, core intrinsic `FUNCTION`s, remaining figuratives/conditions/clauses, `RETURN-CODE`, `STOP RUN [RETURNING]`, single-program `GOBACK`, `DISPLAY UPON SYSERR`, `ACCEPT FROM COMMAND-LINE`/`ENVIRONMENT-VALUE`)
  - Java library interoperability & unified File I/O (`--package`, `-cp`/`--classpath`, standard OO COBOL `REPOSITORY`/`INVOKE`, compile-time classpath type checking, `CblRuntimeContext`, standard JAR package convention with `ServiceLoader` SPI, and `RELATIVE`/`INDEXED` VSAM-style File I/O)
- **Phase 4 — Subprograms, Modern Hybrid Syntax & z/OS Integration *(Planned)***
  - Subprograms & modular linkage (`CALL`, `CANCEL`, `EXIT PROGRAM`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING`/`RETURNING`, plain-field `BY REFERENCE` bridging, and typed Java record views)
  - Modern hybrid CBLang syntax extensions layered alongside classic fixed-format and free-format COBOL compatibility (including ergonomic shorthand over Phase 3's `REPOSITORY`/`INVOKE` interop backend)
  - Runtime EBCDIC codepages (`IBM-037`/`IBM-1047`), EBCDIC zoned decimal encoding, and `SPECIAL-NAMES` collating sequences
  - Concrete IBM z/OS modules (`cblang-zos-jzos` implementing `CblFileBackend` over JZOS `ZFile`/QSAM/PDS/VSAM + JZOS facades, `cblang-zos-cics` JCICS adapter package + copybooks, HFP considerations)
  - Additional mainframe subsystems as needed (`SORT`/`MERGE`, `DECLARATIVES`, level `66` `RENAMES`, `SYNCHRONIZED`/`GLOBAL`/`EXTERNAL`, `POINTER`, `NEXT SENTENCE`, and `EXEC SQL`/`CICS` preprocessors)

## Key Design Hurdles Ahead

Core challenges to address in Phases 3 and 4:

- **First-class runtime & configuration resolution:** Migrating Phase 1–2 inline helpers into a pure JDK 21 `cblang-runtime` module and resolving `cblang.toml` / profiles / `DD_*` mappings cleanly at runtime ("build once, run anywhere") without baking local paths into generated Java.
- **OO COBOL Java interop & JAR package model:** Supporting opt-in `--package` and `-cp`/`--classpath`, compile-time classpath overload/type checking for `REPOSITORY`/`INVOKE`, COBOL ↔ Java `byte[]`/type marshaling, and JAR-bundled copybooks + `ServiceLoader` backends.
- **Multi-program linkage & `BY REFERENCE` aliasing (Phase 4):** Binding `LINKAGE SECTION` buffer slices cleanly across `CALL` boundaries, including promoting or bridging Phase 2's plain-field `01`/`77` items when passed `BY REFERENCE` and generating typed Java record views.
- **Modern hybrid syntax (Phase 4):** Layering ergonomic modern extensions cleanly alongside classic fixed-format and free-format COBOL compatibility.
- **z/OS & EBCDIC integration (Phase 4):** Supporting runtime EBCDIC codepages, EBCDIC zoned decimal/collating semantics, and concrete JZOS/JCICS modules atop Phase 2's `byte[]` buffers and Phase 3's `CblFileBackend` SPI and JAR package convention.

## Tech Stack

- **Transpiler Language:** Java 21 (`record` types, `sealed interface`s, pattern-matching `switch`)
- **Build Tool:** Gradle 9.9.3 with Kotlin DSL (`build.gradle.kts`) and bundled wrapper (`./gradlew`)
- **Frontend & Parser:** Hand-written fixed/free-format preprocessor, lexer, and recursive descent parser
- **Runtime Dependencies:** Zero external dependencies (standard JDK 21 only, including `javax.tools.JavaCompiler` and a hand-written CLI argument parser)
- **Testing:** JUnit Jupiter (`6.1.3`) across unit/fixture tests (`src/test/`) and an isolated opaque-box CLI E2E suite (`src/e2eTest/`)
- **Target Output:** Standalone Java 21 source (`<ClassName>.java`) running directly on the JVM with no runtime jar

## License

CBLang is licensed under the [MIT License](LICENSE).
