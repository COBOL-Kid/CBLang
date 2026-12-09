# CBLang

**A modern approach to COBOL — transpiled to Java.**

> **Status:** Phase 1 & Phase 2 implemented — fixed-format and free-format COBOL-to-Java transpiler and runner with hierarchical `byte[]` records, procedure control flow, and sequential file I/O. See [docs/phase-1-design.md](docs/phase-1-design.md) and [docs/phase-2-design.md](docs/phase-2-design.md) for the full design specifications.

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
- **Phase 3 — Modern Extensions & Platform Integration *(Planned)***
  - Modern hybrid syntax extensions layered alongside classic COBOL compatibility
  - Interoperability with Java libraries
  - Mainframe & enterprise COBOL extensions (`COPY`, `CALL`/`LINKAGE SECTION`, numeric-edited `PIC`s, `STRING`/`UNSTRING`/`INSPECT`, VSAM `RELATIVE`/`INDEXED` files, and z/OS EBCDIC considerations)

## Key Design Hurdles Ahead

Core challenges to address in Phase 3:

- **Modern hybrid syntax:** Layering ergonomic modern extensions cleanly alongside classic fixed-format and free-format COBOL compatibility.
- **Java library interoperability:** Calling Java APIs and exchanging COBOL record structures seamlessly without breaking standalone output ergonomics.
- **Mainframe & enterprise COBOL:** Supporting `COPY`/`REPLACE`, `CALL`/`LINKAGE SECTION`, numeric-edited `PIC` masks, and `RELATIVE`/`INDEXED` (VSAM) datasets.
- **z/OS considerations:** Accounting for mainframe-oriented concerns such as runtime EBCDIC character encoding, record-oriented datasets, and z/OS execution environments.

## Tech Stack

- **Transpiler Language:** Java 21 (`record` types, `sealed interface`s, pattern-matching `switch`)
- **Build Tool:** Gradle 8.8 with Kotlin DSL (`build.gradle.kts`) and bundled wrapper (`./gradlew`)
- **Frontend & Parser:** Hand-written fixed/free-format preprocessor, lexer, and recursive descent parser
- **Runtime Dependencies:** Zero external dependencies (standard JDK 21 only, including `javax.tools.JavaCompiler` and a hand-written CLI argument parser)
- **Testing:** JUnit 5 (`5.14.5`) across unit/fixture tests (`src/test/`) and an isolated opaque-box CLI E2E suite (`src/e2eTest/`)
- **Target Output:** Standalone Java 21 source (`<ClassName>.java`) running directly on the JVM with no runtime jar

## License

CBLang is licensed under the [MIT License](LICENSE).
