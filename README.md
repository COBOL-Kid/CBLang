# CBLang

**A modern approach to COBOL — transpiled to Java.**

> **Status:** Phase 1 MVP implemented — classic 80-column fixed-format COBOL-to-Java transpiler and runner. See [docs/phase-1-design.md](docs/phase-1-design.md) for the full Phase 1 design specification.

## Overview

CBLang is a transpiler (written in Java) that takes COBOL-based source code, translates it into Java, and runs it on the JVM. The long-term goal is a **hybrid language**: preserving classic COBOL compatibility while gradually introducing modern language extensions and developer ergonomics.

At a high level, the target developer experience is straightforward: write COBOL/CBLang code, run a CLI command to transpile and execute it, and let the Java toolchain handle compilation and execution.

## Why Transpile to Java?

Rather than building a full standalone compiler and runtime from scratch, CBLang targets Java source code for two main reasons:

- **Leverage the Java/JVM ecosystem:** Reusing `javac`, the JVM, and standard Java tooling avoids building a low-level compiler backend while gaining portability, performance, and access to existing libraries.
- **Future z/OS considerations:** Targeting Java and the JVM keeps a practical path open for interoperability, workload integration, and modernization scenarios in z/OS environments down the road.

## High-Level Pipeline

```text
COBOL Source (.cbl, 80-column fixed-format)
        │
        ▼
Fixed-Format Preprocessor & Lexer
        │
        ▼
Recursive Descent Parser ──▶ Typed AST
        │
        ▼
Semantic Analyzer (Symbol Table, PIC/USAGE/Type Checks)
        │
        ▼
Java Code Generator (Standalone <ClassName>.java)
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
- **Phase 2 — Core COBOL Features *(Planned)***
  - Group items / hierarchical records, `REDEFINES`, `OCCURS` tables, and level-88 condition names
  - `PERFORM` loops, paragraphs, sections, and `GO TO`
  - `ROUNDED` and `ON SIZE ERROR` arithmetic clauses
  - File I/O (`FILE SECTION`, `OPEN`/`READ`/`WRITE`/`CLOSE`)
  - Free-format COBOL mode and raw `COMP-3` packed-decimal byte layout groundwork
- **Phase 3 — Modern Extensions & Platform Integration *(Planned)***
  - Modern hybrid syntax extensions layered alongside classic COBOL compatibility
  - Interoperability with Java libraries
  - Exploration of z/OS-specific considerations (EBCDIC, packed-decimal serialization, record-oriented datasets)

## Key Design Hurdles Ahead

Core challenges to address in Phases 2 and 3:

- **Data representation:** Extending elementary `PIC`/`USAGE` items to hierarchical/redefined records and raw packed-decimal byte layouts without compromising clean Java ergonomics.
- **Control flow:** Translating COBOL paragraphs, `PERFORM` ranges, and unstructured jumps into readable, valid Java.
- **Syntax compatibility:** Layering free-format mode and modern hybrid extensions cleanly alongside classic 80-column fixed-format COBOL.
- **z/OS considerations:** Accounting for mainframe-oriented concerns such as character encoding (EBCDIC/UTF-8), record-oriented datasets, and execution environments.

## Tech Stack

- **Transpiler Language:** Java 21 (`record` types, `sealed interface`s, pattern-matching `switch`)
- **Build Tool:** Gradle 8.8 with Kotlin DSL (`build.gradle.kts`) and bundled wrapper (`./gradlew`)
- **Frontend & Parser:** Hand-written fixed-format preprocessor, lexer, and recursive descent parser
- **Runtime Dependencies:** Zero external dependencies (standard JDK 21 only, including `javax.tools.JavaCompiler` and a hand-written CLI argument parser)
- **Testing:** JUnit 5 (`5.14.5`) across unit/fixture tests (`src/test/`) and an isolated opaque-box CLI E2E suite (`src/e2eTest/`)
- **Target Output:** Standalone Java 21 source (`<ClassName>.java`) running directly on the JVM with no runtime jar

## License

CBLang is licensed under the [MIT License](LICENSE).
