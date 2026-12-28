# CBLang

**A modern approach to COBOL — transpiled to Java.**

> **Status:** Phase 1, Phase 2, Phase 3 & Phase 4 implemented — fixed-format and free-format COBOL-to-Java transpiler and runner with `:cblang-runtime`, `cblang.toml` configuration & profiles, `COPY`/`REPLACE` copybooks, enterprise COBOL, Java interop (`REPOSITORY`/`INVOKE`, `--package`, `-cp`), unified `SEQUENTIAL`/`RELATIVE`/`INDEXED` file I/O (incl. extended raw unsigned keys and prefix `START`), subprograms/nested programs (`IS GLOBAL`/`COMMON`/`INITIAL`/`RECURSIVE` + typed Java record views), runtime EBCDIC (`IBM-037`/`IBM-1047`) & `SPECIAL-NAMES`, and bounded Complex ODO. See [docs/phase-1-design.md](docs/phase-1-design.md), [docs/phase-2-design.md](docs/phase-2-design.md), [docs/phase-3-design.md](docs/phase-3-design.md), and [docs/phase-4-design.md](docs/phase-4-design.md) for the implemented specifications, and [docs/bug-tracker.md](docs/bug-tracker.md) for cross-run bug and hotspot tracking.

## Overview

CBLang is a transpiler (written in Java) that takes COBOL-based source code, translates it into Java, and runs it on the JVM. The long-term goal is a **hybrid language**: preserving classic COBOL compatibility while gradually introducing modern language extensions and developer ergonomics.

At a high level, the target developer experience is straightforward: write COBOL/CBLang code, run a CLI command to transpile and execute it, and let the Java toolchain handle compilation and execution.

## Why Transpile to Java?

Rather than building a full standalone compiler and runtime from scratch, CBLang targets Java source code for two main reasons:

- **Leverage the Java/JVM ecosystem:** Reusing `javac`, the JVM, and standard Java tooling avoids building a low-level compiler backend while gaining portability, performance, and access to existing libraries.
- **Future z/OS considerations:** Targeting Java and the JVM keeps a practical path open for interoperability, workload integration, and modernization scenarios in z/OS environments down the road.

## High-Level Pipeline

```text
COBOL Source (.cbl) + Copybooks (.cpy / JAR) + cblang.toml
        │
        ▼
Source Preprocessor & Copybook Expander (>>SOURCE FORMAT, COPY/REPLACE, include stack)
        │
        ▼
Lexer & Recursive Descent Parser ──▶ CompilationUnit AST (batched & nested programs)
        │
        ▼
Multi-Program Semantic Analyzer & Classpath Resolver (GLOBAL/COMMON, Complex ODO, Extended Keys, Interop)
        │
        ▼
Java Code Generator (Hybrid Storage, Typed Record Views, CblEncoding/CblCollation, --package)
        │
        ▼
Multi-Unit javac / --compile / --jar (+ META-INF/cblang/programs) ──▶ JVM Execution (with cblang-runtime.jar)
```

## Build, Usage & Testing

**Prerequisites:** JDK 21 (the bundled Gradle wrapper `./gradlew` handles the build tool).

### Build the CLI

```bash
./gradlew installDist
```

This installs the executable CLI distribution at `build/install/cblang/bin/cblang` (alongside `cblang-runtime.jar` in `build/install/cblang/lib/`).

### CLI Commands

```bash
# Transpile (and optionally compile or package as a JAR) one or more COBOL programs
./build/install/cblang/bin/cblang build [<file.cbl>...] [-o <output-dir>] [--free | --fixed | --format <fixed|free>] \
    [-I <dir> | --copybook-path <dir>]... [--package <java.pkg>] \
    [-cp <classpath> | --classpath <classpath>]... \
    [--config <file> | --no-config] [--profile <name>] \
    [--compile | --jar <out.jar>] [--copy-runtime]

# Transpile in memory, compile via javac, and execute (one or more .cbl units, optional --encoding and program args)
./build/install/cblang/bin/cblang run [<file.cbl>...] [--free | --fixed | --format <fixed|free>] \
    [-I <dir> | --copybook-path <dir>]... [--package <java.pkg>] \
    [-cp <classpath> | --classpath <classpath>]... \
    [--config <file> | --no-config] [--profile <name>] \
    [--encoding <ascii|ibm-037|ibm-1047>] [-- <program-args>...]

# Print the absolute path to the bundled cblang-runtime.jar (for external javac/java)
./build/install/cblang/bin/cblang classpath

# Print full CLI usage information (or pass --help / -h after any subcommand)
./build/install/cblang/bin/cblang --help
```

Source format defaults to classic 80-column fixed-format COBOL. Pass `--free` / `--format free` (or use `>>SOURCE FORMAT FREE` / `>>SOURCE FORMAT FIXED` directives inside a `.cbl` file) to enable free-format mode with `*>` inline comments and `&` string literal concatenation. When `./cblang.toml` is present in the working directory (unless `--no-config` is passed), `cblang build` and `cblang run` auto-discover project sources, entrypoint, copybook libraries, external JAR dependencies, and `[profile.<name>]` runtime overlays. On `cblang run`, `--encoding` accepts `ascii` (aliases: `iso-8859-1`, `latin1`, `8859_1`), `ibm-037` (`cp037`, `ibm037`), and `ibm-1047` (`cp1047`, `ibm1047`), forwarding `-Dcblang.encoding=<name>` to the child JVM.

Generated `.java` files link against the pure-JDK `cblang-runtime.jar` (unnamed package by default, or opt-in `--package <java.pkg>`). `build --compile`, `build --jar`, and `run` use `javac --release 21` and resolve external multi-release JARs against the Java 21 view even on newer JDKs. Source-only builds still validate Java interop against the host JDK and configured classpath.

```bash
# Compile and run emitted Java directly against cblang-runtime.jar
CP=$(./build/install/cblang/bin/cblang classpath)
javac --release 21 -cp "$CP" out/HelloWorld.java && java -cp "out:$CP" HelloWorld

# Or package a runnable JAR alongside cblang-runtime.jar (embedding cblang.toml when loaded)
./build/install/cblang/bin/cblang build HelloWorld.cbl --jar dist/app.jar --copy-runtime
java -jar dist/app.jar
```

`cblang build --compile`, `cblang build --jar`, and `cblang run` emit a sorted `META-INF/cblang/programs` index mapping canonical uppercase `PROGRAM-ID` to FQCN for all compiled top-level programs (sequential `build --compile` runs into the same `-o` directory merge into an existing index, updating rebuilt keys while preserving other entries). When `cblang.toml` is loaded during `cblang build --jar`, the unmerged config is embedded as `META-INF/cblang/cblang.toml` (rebasing subdirectory `--config` paths relative to the build working directory without baking absolute build paths); if `--profile <name>` is also passed, `<name>` is recorded as the JAR's default profile (`CBLang-Default-Profile` in `META-INF/MANIFEST.MF` and `META-INF/cblang/default-profile`). At runtime, each program resolves config in order `-Dcblang.config` > `./cblang.toml` > its own `CodeSource` JAR/directory `META-INF/cblang/cblang.toml` (before general classpath fallback) > built-in defaults, and the embedded default profile applies only when that embedded config is loaded without `-Dcblang.profile` or `CBLANG_PROFILE`.

**Diagnostics:** Area A/B placement warnings print to `stderr` (`<file>:<line>:<col>: warning: ...`) without aborting execution. Diagnostics originating inside copybooks include the full include chain (`<copybook>:<line>:<col> (included from <parent>:<line>:<col>): <level>: ...`). Lex, parse, semantic, and Java compilation errors print to `stderr` and exit with a non-zero status code without emitting broken `.java` files.

### Compatibility boundaries

- `COPY ... REPLACING` and `REPLACE` can match a complete `PIC` mask (`==X(4)==`), but a bare `==X==` or `==4==` does not match inside it.
- `OCCURS DEPENDING ON` supports all four bounded Complex ODO forms (variably located items/groups, variably located tables, multiple ODOs in one `01`, and tables with variable-length elements plus `INDEXED BY`). Receiving operations, including `STRING`, use maximum capacity for a group with its own ODO count unless it is followed by a nonsubordinate sibling in the same record (in which case effective length is used so the sibling is not overwritten), effective length when the count is external, and mixed max-for-internal / active-for-external lengths for groups combining internal and external ODO tables; receiving writes and forwarded `CALL`s on `LINKAGE` ODO groups are additionally clamped to the remaining bound `CblSlice` length, and receiving reference modifications on ODO groups always use current actual length (`CALL BY REFERENCE` and `CALL RETURNING` pass allocated capacity `item.byteLength()` for non-sibling-constrained targets and active effective length when sibling-followed, while `CALL BY CONTENT` and `INSPECT` always use effective dynamic length). Associated figurative constants (including `ALL`, Level-88 `VALUE`/`THRU`, `EVALUATE`, and `SEARCH ALL`) expand to `max(1, associated item effective length)`, while unassociated figurative-to-figurative comparisons compare periodic patterns directly. `OCCURS ... TO UNBOUNDED` remains deferred to Phase 5+.
- `STRING` treats `USAGE DISPLAY` integer numeric senders and delimiters as their alphanumeric storage representations (original buffer bytes when buffer-backed, including non-canonical data, and matching zoned encoding with overpunch or separate signs when standalone) and rejects `P`-scaled numeric senders and delimiters. `UNSTRING` uses receiver locations and variable widths from statement entry. Without a delimiter, numeric receivers consume only their integer digit positions, and zero-width receivers consume no input. `STRING` and `UNSTRING` `WITH POINTER` items must be unscaled integers able to hold the target or source length plus 1 (using native binary capacity for `COMP-5`, statically known slice widths when constant, and the declared maximum when slice bounds are dynamic). `STRING` senders/delimiters, `STRING`/`UNSTRING` pointers, `UNSTRING COUNT IN` and `TALLYING`, and `INSPECT TALLYING` counters reject `P`-scaled `PIC` items (`INSPECT TALLYING` still allows fractional and floating-point counters).
- As a CBLang extension, `INSPECT` accepts variable-length ODO group patterns and uses their effective lengths at runtime (and `INSPECT` targets always use their effective dynamic length even for internal-ODO groups). A no-match `INSPECT` preserves the target bytes.
- `INITIALIZE ... REPLACING` updates only elementary items whose category matches a specified `REPLACING` phrase, leaving unmatched categories untouched (ordinary `INITIALIZE` without `REPLACING` still initializes all eligible categories to spaces/zeros). `INITIALIZE` traverses fixed `FILLER` groups and fixed `OCCURS` tables (while continuing to skip elementary `FILLER` items and `REDEFINES` items), initializes fixed non-ODO items (including ODO objects), and skips variable-length ODO tables, tables with variable-length elements, and variably located items per IBM Enterprise COBOL 6.4 (while still fitting snapshotted dynamic ODO `REPLACING` sender values, including zero-width values, to each eligible receiver's fixed width).
- `NUMVAL-C` defaults to `$` when the currency is omitted. An explicit currency may be empty. A nonempty currency matches case-sensitively and allows internal spaces, but not leading or trailing spaces, digits, or `+`, `-`, `.`, `,`.
- `COMP-5` uses native binary capacity for `VALUE`, numeric `MOVE`, and unchecked arithmetic, with the `PIC` scale applied to the stored integer (for example, `S99V99 COMP-5` holds −327.68 through 327.67). Arithmetic with size-error handling checks the receiver's decimal `PIC` after rounding or truncation and leaves it unchanged on error. A `MOVE` to a nonnumeric receiver still truncates to the sender's `PIC` digits. Unsigned four-byte `COMP-5`, as well as buffer-backed `COMP`/`COMP-4`/`BINARY` items whose native width and trailing-`P` scaling exceed Java `int` range, prefer a Java `long` overload over `int` when both are available (while standalone `COMP`/`COMP-4`/`BINARY` items keep ordinary `PIC`-based overload selection). Buffer-backed `COMP`/`COMP-4`/`BINARY` items whose native width and trailing-`P` scaling can exceed Java `long` range use `BigDecimal` so reads, `DISPLAY`, and wide `MOVE` transfers stay exact without `long` overflow. For unsigned eight-byte fields, the stored integer for binary reads and `COMP-5` literals and conversions is limited to `Long.MAX_VALUE`.
- Fixed-point `COMPUTE` division and integral exponentiation preserve exact results where feasible: power-of-10 scaling stays exact in O(1) across extreme exponents, and exact terminating quotients and integral powers (including terminating negative powers whose exact reciprocal fits) stay exact up to 2,048 significant digits (covering wide fixed-point `PIC` values and cancellations). Non-terminating divisions, non-terminating negative integral powers, and exact quotients or integral powers above 2,048 digits (up to `|exp| <= 999,999,999`) fall back to `HALF_EVEN` rounding with `min(2048, max(34, maxOperandPrecision + 16))` significant digits (`MathContext.DECIMAL128` for operands up to 18 digits; fallback exponentiation uses bounded `BigDecimal.pow(int, MathContext)`); fractional exponents use IEEE-754 `double`. Raising `0` to `0` (`0 ** 0`, including `COMP-1`/`COMP-2` and nested subexpressions) signals `ON SIZE ERROR` and preserves receivers when size-error handling is present, while unchecked `0 ** 0` remains `1`.
- Ordinary Level-88 condition literals and `THRU` endpoints are validated at compile time against the parent item's actual storage and scale: nonnumeric literals must fit the item's length (except `JUSTIFIED RIGHT` items and figurative constants such as `ALL`), and fixed-point numeric literals must fit without lossy truncation (decimal `PIC` including `P` scaling, or native unscaled binary capacity for `COMP-5`, including signed minima and unsigned eight-byte `Long.MAX_VALUE`; insignificant trailing zeros are allowed). Floating-point (`COMP-1`/`COMP-2`), numeric-edited, ordinary `VALUE`, and `MOVE` semantics are unchanged.
- When `RECORD IS VARYING` omits `FROM`, the minimum is the shortest `01` record length at its declared minimum ODO count, capped at the maximum record length. It includes all allocated fixed storage: shared `REDEFINES` bytes count once, and any extension past the base item counts too. A `RECORD VARYING DEPENDING ON` item must be an unscaled integer that can hold the maximum record length.
- `READ INTO` from a single-`01` ODO group uses its effective sending extent unless `RECORD VARYING` applies, in which case it uses the actual read length capped at the declared maximum on oversized reads (returning `04`, skipping the full physical frame, and preserving the physical length for `REWRITE` validation). Writing a zero-width ODO record stores a fixed `SEQUENTIAL` record or occupied fixed `RELATIVE` slot filled with the active encoding's space byte (`0x20` under ASCII, `0x40` under EBCDIC), or a blank `LINE SEQUENTIAL` line.
- In `ACCESS MODE IS SEQUENTIAL` `OPEN I-O`, `REWRITE` (and `DELETE` for `RELATIVE`/`INDEXED`) enforced by `CblFile` requires an immediately preceding successful `READ` (status `0x`). Any intervening I/O statement—including a failed `REWRITE` (`21`, `22`, `44`), `WRITE`, `START`, or relative key overflow (`14`)—consumes that eligibility so subsequent sequential `REWRITE`/`DELETE` calls return `43` until a new successful `READ` reauthorizes them, while preserving sequential positioning, mode errors (`49`), and `RANDOM`/`DYNAMIC` keyed operations. Low-level `CblFileHandle` implementations retain their direct retry behavior.
- Local `RELATIVE` fixed-length files stay on CBLR v1, and `ORGANIZATION IS RELATIVE` supports `OPEN EXTEND` in `ACCESS MODE IS SEQUENTIAL` (appending after the highest occupied slot; status `05` for missing `OPTIONAL` files, `35` for missing non-optional). Legacy variable-length v1 files remain readable without being rewritten on open. New variable-length files use v2 to enforce the record minimum and are rejected by older runtimes. `OPEN` returns `39` for incompatible layouts, and corrupt slots detected after opening return `30`. Relative keys must be unsigned unscaled integers; sequential `READ` key overflow returns `14` and prevents sequential `DELETE` or `REWRITE` until a successful read.
- Local `INDEXED` `OPEN INPUT` needs only `java.base`; writers also need `java.management` to coordinate across class loaders via the platform MBean server. In `ACCESS MODE IS SEQUENTIAL`, both `OPEN OUTPUT` and `OPEN EXTEND` enforce strictly ascending primary keys (returning status `21` on equal or descending primary keys). Writers hold an exclusive advisory interprocess lock on a persistent sibling file, `<file>.cbli.lock`, through close-time compaction and need directory permission to create it. The `.cbli.lock` suffix is reserved: leave lock files in place and do not use them as data. These locks do not coordinate hard-link aliases or older runtimes. Truncated journals are rejected with status `39` at `OPEN`, without automatic recovery or a transactional or power-loss guarantee.
- Subprograms and nested programs support `PROGRAM-ID. <name>. IS ...`, multi-target `CANCEL target-1 target-2 ...`, optional `PROCEDURE DIVISION` on nested/data-only programs, numeric `USAGE DISPLAY` dynamic `CALL`/`CANCEL` targets, and non-overlapping duplicate nested `PROGRAM-ID`s across distinct parent subtrees. Intentional COBOL 2002/2014 / CBLang supersets beyond IBM Enterprise COBOL 6.4 include `BY CONTENT OMITTED`, `RECURSIVE` on/containing nested programs (`COMMON RECURSIVE`), nested `CONFIGURATION SECTION`, and `START` `<` / `<=`. Each `CblRuntimeContext` represents a single-threaded run unit: multi-threaded JVM server / CICS hosts should create one `CblRuntimeContext` per task/thread.
- Quoted filesystem paths in `cblang.toml` and explicit `-Dcblang.config` filenames preserve leading and trailing spaces. Config paths (`--config` / `-Dcblang.config`), config-relative paths (including embedded JAR rebasing), and sibling/nested `COPY` include directories resolve symlink/`..` traversal without lexically redirecting to a different directory. Profile names cannot contain control characters (C0, DEL, C1). Case-only duplicates within a single `[runtime.files]`, `[runtime.programs]`, or `[copybooks.libraries]` table are rejected, including in profiles; profile overrides of base entries remain allowed.
- Build outputs—generated `.java` files, compiled `.class` files, `--jar` archives, and `--copy-runtime` destinations—are checked across all units before the first write and must not target directories, traverse non-directory ancestors, or conflict with each other, required output directories, an input dependency (including manifest `Class-Path` archives and directory roots transitively across JDK local `file:` URL forms while preserving exact Unicode spelling and encoded traversals, plus existing unrelated `.class` files under explicit or manifest directory classpath roots—including runtime-only classes), the bundled runtime JAR, or an active build input (source file, consumed copybook including nested `COPY`, or loaded `cblang.toml`), including through package directories, symbolic links, or hard links, without blocking unrelated outputs or legitimate in-place generated rebuilds under a directory classpath root (such as `-cp .`). Source selection, deduplication, and `project.entrypoint` lookup use filesystem-aware identity so genuine aliases deduplicate without collapsing distinct symlink-traversed paths or dropping missing inputs, preferring the configured `project.entrypoint` spelling for sibling `COPY` resolution when an alias is deduplicated. Rebuilding with a genuine runtime copy in a scanned library directory is supported. Explicit classpath entries pointing to the `--jar` output are rejected. Classpath entries from `-cp`/`--classpath`, `[libraries].classpath`, and scanned `[libraries].lib-dirs` keep their symlink URL contexts and order (resolving `..` prefixes physically without collapsing across symlinks) across semantic analysis, compilation, `run`, preflight manifest expansion, and `--jar` packaging—rebasing manifest `Class-Path` entries past any directory alias shared with the `--jar` output only when nested manifest `Class-Path` URL resolution stays equivalent (otherwise preserving the original lookup path), while preserving independent aliases and symlinked suffixes—while input/output collision checks use physical filesystem identity. `[libraries].lib-dirs` scans skip the output JAR when it has the same filename in the same parent directory (including through parent-directory aliases such as symlinked parent directories), but reject separate symlink/hard-link names that refer to the same file.
- Manifest `Class-Path` entries follow JVM URL rules: directories use a trailing `/` (e.g., `lib/`) and archives omit it (e.g., `lib.jar`). Mismatched entries are skipped during lookup as on the JVM; explicit `-cp` / `--classpath` entries do not require a trailing slash.
- Generated Java class names must be unique even on case-insensitive filesystems. Batch builds report both conflicting names before writing output.
- `INVOKE` selects only public methods and constructors, honors public visibility bridges, and checks shared intersection bounds, generic array components, cross-argument and nested wildcard lower/upper bounds, common witnesses for self-referential bounds, and dependent method bounds (such as `<E, F extends E>`) for concrete types regardless of argument order. Java call-shape shadowing checks also account for opposite-staticness overloads and Java-accessible package-private/protected methods and constructors in the generated caller's package (`--package`). These checks do not replace full `javac` type inference. Use a concrete typed subclass when a raw Java collection cannot establish the required type argument.
- Identical writable `BY REFERENCE` `byte[]` arguments in a single `INVOKE` (including same-extent children, `REDEFINES`, matching `OCCURS` elements, and repeated standalone items) share one Java array and copy back once; `BY VALUE` and disjoint slices remain independent, while partially overlapping `BY REFERENCE` slices throw `IllegalArgumentException` before invocation (catchable with `ON EXCEPTION`).

### Running Tests

```bash
# Spotless format verification + all unit tests across :cblang and :cblang-runtime
./gradlew check

# Unit tests, COBOL language spec conformance suite, and codegen hardening tests
./gradlew test

# COBOL language specification conformance suite only (@Tag("spec"))
./gradlew cobolSpecTest

# Full opaque-box CLI E2E test suite (runs installDist automatically; filter with -De2e.tags=cli,copybooks,interop,file-io,scenarios)
./gradlew e2eTest

# JDK 25 host CI checks: interop and Java 21 class-file version 65 (requires both JDKs)
./gradlew -PtestJdk=25 :test --tests '*ClasspathResolverTest' --tests '*JavaInteropCodegenTest' \
    --tests '*CompilerRunnerTest' e2eTest --tests '*JavaInteropE2eTest'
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
  - Unnamed-package Java 21 output and `cblang build` / `cblang run` CLI
- **Phase 2 — Core COBOL Features & Free-Format Mode *(Implemented)***
  - Free-format source mode (`--free`/`--fixed`/`--format`, mid-file `>>SOURCE FORMAT` toggling, `*>` inline comments in both modes, free-format continuations, and `&` literal concatenation)
  - Per-target `ROUNDED`, `[NOT] [ON] SIZE ERROR`, explicit `END-*` scope terminators, `CONTINUE`, and `ACCEPT` (`stdin`, `DATE`, `DAY`, `DAY-OF-WEEK`, `TIME`)
  - Hierarchical `01`–`49`/`77`/`88` records, `FILLER`, hybrid plain/`byte[]` storage with `COMP-3` BCD / IBM-zoned + `SIGN` / big-endian binary / IEEE-754 codecs, `REDEFINES`, `OCCURS` (multi-dimensional, `DEPENDING ON`, `INDEXED BY`), `OF`/`IN` qualification, level-88 + `SET`, and `INITIALIZE`
  - Paragraphs, sections, inline and out-of-line `PERFORM` (`THRU`, `TIMES`, `UNTIL`, `VARYING`/`AFTER`), `GO TO` (+ `DEPENDING ON`), `EXIT` (`PERFORM [CYCLE]`, `PARAGRAPH`, `SECTION`), full `EVALUATE`, and adaptive 3-mode code generation
  - Sequential File I/O (`FILE-CONTROL`/`SELECT`/`ASSIGN TO`, `FILE SECTION`/`FD`, `LINE SEQUENTIAL` & fixed-length `SEQUENTIAL`, `OPEN`/`READ`/`WRITE`/`REWRITE`/`CLOSE`, 2-char `FILE STATUS`, and `try/finally` close hygiene)
- **Phase 3 — Enterprise COBOL, Configuration & Runtime Interoperability *(Implemented — [design spec](docs/phase-3-design.md))***
  - First-class zero-dependency `:cblang-runtime` module (migrating Phase 1–2 inline helpers and unifying all File I/O behind `CblFileBackend` SPI) plus standardized `cblang.toml` project/runtime configuration with profiles, optional `--compile`/`--jar`/`--copy-runtime`, and `cblang classpath`
  - Copybooks & multi-file builds (`COPY`/`REPLACE`, `-I`/`--copybook-path`, `cblang.toml` library mappings, JAR-bundled copybooks under `META-INF/cblang/copybooks/`, include-stack diagnostics)
  - Enterprise COBOL completion & batch ergonomics (edited `PIC` masks, `STRING`/`UNSTRING`/`INSPECT`, reference modification, `CORRESPONDING`, `SEARCH`/`SEARCH ALL`, core intrinsic `FUNCTION`s, remaining figuratives/conditions/clauses, `RETURN-CODE`, `STOP RUN [RETURNING]`, single-program `GOBACK`, `DISPLAY UPON SYSERR`, `ACCEPT FROM COMMAND-LINE`/`ENVIRONMENT-VALUE`)
  - Java library interoperability & unified File I/O (`--package`, `-cp`/`--classpath`, standard OO COBOL `REPOSITORY`/`INVOKE`, compile-time classpath type checking, `CblRuntimeContext`, standard JAR package convention with `ServiceLoader` SPI, and `RELATIVE`/`INDEXED`/`VARYING`/`OPTIONAL` File I/O)
- **Phase 4 — Subprograms, Runtime EBCDIC & Advanced Data/Key Semantics *(Implemented — [design spec](docs/phase-4-design.md))***
  - Full subprogram model & modular linkage (separate units, batched top-level programs, nested programs with `COMMON` and `IS GLOBAL`, `IS INITIAL`/`IS RECURSIVE`, `CALL`/`CANCEL`/`EXIT PROGRAM`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING`/`RETURNING`, `OMITTED`, plain-field `BY REFERENCE` promotion, dynamic `CALL` registry in `dev.cblang.runtime.call`, `cblang.toml` `[runtime.programs]`, `META-INF/cblang/programs`, and generated typed Java record views + dual `call(...)` overloads)
  - Runtime-configurable EBCDIC codepages (`IBM-037`/`IBM-1047` via pure-`java.base` `CblEncoding`, `cblang.toml` `[runtime].encoding`, `-Dcblang.encoding`, `CBLANG_ENCODING`, and `cblang run --encoding`), EBCDIC zoned decimal encoding, and `SPECIAL-NAMES` `ALPHABET` / `PROGRAM COLLATING SEQUENCE` (`CblCollation`)
  - Bounded Complex `OCCURS DEPENDING ON` (variably located items/groups/tables, multiple ODOs, and tables with variable-length elements plus `INDEXED BY` via `OffsetExpr`/`LengthExpr`)
  - Extended `INDEXED` file keys (all fixed-offset non-repeating non-ODO categories under IBM Enterprise COBOL 6.4 / VSAM KSDS raw unsigned byte collation, `CBLI` v2 compatible, plus generic/prefix `START` via subordinate prefix items and `key(1:<len>)` reference modification with `0x00`/`0xFF` bounds)
- **Phase 5+ — Modern Hybrid Syntax, Concrete z/OS Modules & Mainframe Subsystems *(Planned)***
  - Modern hybrid CBLang syntax extensions layered alongside classic fixed-format and free-format COBOL compatibility (including ergonomic shorthand over Phase 3's `REPOSITORY`/`INVOKE` interop backend)
  - Concrete IBM z/OS modules (`cblang-zos-jzos` implementing `CblFileBackend` over JZOS `ZFile`/QSAM/PDS/VSAM + JZOS utility facades, `cblang-zos-cics` JCICS adapter package + copybooks, HFP considerations)
  - Additional mainframe subsystems (`SORT`/`MERGE`, `DECLARATIVES`, level `66` `RENAMES`, `SYNCHRONIZED`/`EXTERNAL`, `POINTER`/`ADDRESS OF`, `NEXT SENTENCE`, `OCCURS ... TO UNBOUNDED`, `DECIMAL-POINT IS COMMA`/`CURRENCY SIGN`/`CODE-SET`/`SYMBOLIC CHARACTERS`, `REPORT WRITER`/`SCREEN SECTION`, `ENTRY`, and `EXEC SQL`/`CICS` preprocessors)

## Key Design Hurdles Ahead

Core challenges remaining for Phase 5+:

- **Modern hybrid syntax (Phase 5+):** Layering ergonomic modern extensions cleanly alongside classic fixed-format and free-format COBOL compatibility.
- **Concrete z/OS modules & HFP interchange (Phase 5+):** Implementing JZOS/JCICS modules and HFP `COMP-1`/`COMP-2` interchange atop Phase 3's `CblFileBackend` SPI / JAR package convention and Phase 4's `CblEncoding`, `CblSlice`, and `CblSubprogramProvider` foundations.

## Tech Stack

- **Transpiler Language:** Java 21 (`record` types, `sealed interface`s, pattern-matching `switch`)
- **Build Tool:** Gradle 9.9.4 with Kotlin DSL (`build.gradle.kts`, `cblang-runtime/build.gradle.kts`) and bundled wrapper (`./gradlew`)
- **Frontend & Parser:** Hand-written fixed/free-format preprocessor, `COPY`/`REPLACE` expander, lexer, and recursive descent parser
- **Runtime Dependencies:** Zero external dependencies (standard JDK 21 only, including `javax.tools.JavaCompiler` and a hand-written CLI argument parser)
- **Testing:** JUnit Jupiter (`6.1.3`) across unit/fixture tests (`cblang-runtime/src/test/`, `src/test/`) and an isolated opaque-box CLI E2E suite (`src/e2eTest/`)
- **Target Output:** Java 21 source (`<ClassName>.java`), compiled classes (`--compile`), or executable JARs (`--jar`) linked against the pure-JDK `cblang-runtime.jar` (zero external runtime dependencies)

## License

CBLang is licensed under the [MIT License](LICENSE).
