# CBLang — Phase 3 Design Specification

> **Status:** Implemented (PR #11, Milestones 3.1–3.5; hardened and decomposed in PRs #16, #17, and #19).

This document records the agreed architecture, scope, and design decisions for **Phase 3 (Enterprise COBOL, Standardized Configuration & Runtime Interoperability)**, building on [docs/phase-1-design.md](phase-1-design.md) and [docs/phase-2-design.md](phase-2-design.md) while preserving 100% Phase 1 and Phase 2 COBOL source compatibility.

## 1. Scope & Explicitly Deferred to Phase 4

### In Scope (Phase 3)
1. **First-Class `cblang-runtime` Module:** Introduce a pure JDK 21 `:cblang-runtime` Gradle subproject (`dev.cblang.runtime.*`, zero external third-party dependencies), retiring the Phase 1–2 standalone zero-jar output constraint and migrating all Phase 1–2 inline helpers (`CodegenHelpers.java` codecs, math/alpha coercion, `ACCEPT`, and `SEQUENTIAL`/`LINE SEQUENTIAL` File I/O) into directly unit-tested runtime classes.
2. **Standardized `cblang.toml` Configuration:** Introduce a zero-dependency TOML parser shared in `cblang-runtime` supporting named profiles (e.g., `local`, `zos`), working-directory auto-discovery (`--config` / `--no-config` / `--profile`), optional zero-argument project `build`/`run`, and "build once, run anywhere" runtime config resolution.
3. **Copybooks & Multi-File Builds:** `COPY` and `REPLACE` preprocessing (`OF`/`IN` library qualifiers mapped via `cblang.toml` `[copybooks.libraries]`, `REPLACING`, standalone `REPLACE`/`REPLACE OFF`), `-I` / `--copybook-path` search paths, JAR-bundled copybooks under `META-INF/cblang/copybooks/`, include-stack spans, cycle detection, and multi-file `build` / `run [-- <program-args>...]`.
4. **Enterprise COBOL Language Completion & Batch Ergonomics:**
   - Numeric-edited and alphanumeric-edited `PIC` masks (`Z`, `*`, `$`, `,`, `.`, `+`, `-`, `CR`, `DB`, `B`, `0`, `/`) plus de-editing, alongside numeric `PIC` scaling (`P`)
   - `STRING`, `UNSTRING`, `INSPECT`, 1-based reference modification (`item(start:length)`), and core intrinsic `FUNCTION` calls (`LENGTH`, `TRIM`, `UPPER-CASE`, `LOWER-CASE`, `NUMVAL`, `NUMVAL-C`, `CURRENT-DATE`, `INTEGER`, `MOD`, `MAX`, `MIN`, `REVERSE`)
   - `MOVE CORRESPONDING` / `ADD CORRESPONDING` / `SUBTRACT CORRESPONDING`, `SEARCH` / `SEARCH ALL` with `OCCURS ... ASCENDING|DESCENDING KEY IS`
   - Remaining classic figurative constants (`HIGH-VALUE(S)`, `LOW-VALUE(S)`, `QUOTE(S)`, `ALL`), class/sign conditions (`IS [NOT] NUMERIC`, `IS [NOT] ALPHABETIC[-LOWER|-UPPER]`, `IS [NOT] POSITIVE|NEGATIVE|ZERO`), abbreviated combined relation conditions, `JUSTIFIED RIGHT`, `BLANK WHEN ZERO`, `COMP-5`, `USAGE INDEX`, and `IDENTIFICATION DIVISION` metadata paragraphs / `END PROGRAM`
   - z/OS Batch Launcher & CLI ergonomics: `RETURN-CODE` special register (mapped to JVM exit code in `main(String[])` and exposed via `getReturnCode()`), `STOP RUN [RETURNING ...]`, single-program `GOBACK`, `DISPLAY ... UPON SYSERR|SYSOUT`, and `ACCEPT ... FROM COMMAND-LINE | ENVIRONMENT-VALUE`
5. **Bidirectional Java Library Interoperability & Standard JAR Package Convention:** Opt-in `--package` and `-cp` / `--classpath` (plus `cblang.toml` `classpath` / `lib-dirs`), standard OO COBOL (`CONFIGURATION SECTION` → `REPOSITORY`, `USAGE OBJECT REFERENCE`, `INVOKE`, `"NEW"`, `[NOT] ON EXCEPTION`, `EXCEPTION-OBJECT`), compile-time classpath type/overload checking, full COBOL ↔ Java marshaling (primitives, `BigDecimal`, `String`, `boolean`, `OBJECT REFERENCE`, `01` group `byte[]`), a clean minimal Java-calls-CBLang surface (`--package`, `run()`, `main(String[])`, `getReturnCode()`, `CblRuntimeContext` constructor), and a standard `.jar` package convention (`META-INF/cblang/copybooks/` + JDK `ServiceLoader` SPI discovery).
6. **Unified File I/O & Pluggable `CblFileBackend` SPI:** Route **all** file organizations (`SEQUENTIAL`, `LINE SEQUENTIAL`, `RELATIVE` RRDS, and `INDEXED` KSDS with `RECORD KEY` and `ALTERNATE RECORD KEY [WITH DUPLICATES]`) uniformly through `dev.cblang.runtime.io.CblFileBackend` (`ServiceLoader`-discoverable), with `ACCESS MODE SEQUENTIAL | RANDOM | DYNAMIC`, `START`, `DELETE`, `READ NEXT|PREVIOUS`, `[NOT] INVALID KEY`, variable-length sequential records (`RECORD IS VARYING`), `SELECT OPTIONAL` (status `05`), full 2-char `FILE STATUS` codes (`00`, `02`, `04`, `05`, `10`, `14`, `21`–`24`, `30`, `35`, `39`, `41`–`49`), a pure-JDK `"local"` backend, and profile/environment DD resolution.

### Explicitly Deferred to Phase 4 (Subprograms, Modern Hybrid Syntax & Concrete z/OS Modules)
- **Subprograms & Modular Linkage:** `CALL`, `CANCEL`, `EXIT PROGRAM`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING` / `RETURNING`, `BY REFERENCE` / `BY CONTENT` / `BY VALUE` (including Phase 2 plain-field `BY REFERENCE` bridging), dynamic `CALL` registry, and generated typed Java record views / parameterized `call(...)` entrypoints for `LINKAGE SECTION`.
- **Runtime EBCDIC & Collating Semantics:** Runtime EBCDIC character encoding (`IBM-037` / `IBM-1047`), EBCDIC zoned decimal representation (`0xF0`–`0xF9` digits with `0xC`/`0xD` sign zones), and `SPECIAL-NAMES` (`ALPHABET`, `PROGRAM COLLATING SEQUENCE`).
- **Concrete IBM z/OS Modules (Hybrid SPI + Package Foundation):** Concrete z/OS libraries built atop Phase 3's SPI and JAR package model—`cblang-zos-jzos` (`CblFileBackend` implementation over JZOS `ZFile`/QSAM/PDS/VSAM plus JZOS utility facades) and `cblang-zos-cics` (pre-built JCICS adapter package + bundled copybooks)—alongside HFP `COMP-1`/`COMP-2` binary interchange considerations.
- **Modern Hybrid Syntax:** Ergonomic CBLang syntax extensions layered cleanly alongside classic fixed-format and free-format COBOL compatibility, including modern shorthand layered over Phase 3's `REPOSITORY`/`INVOKE` interop backend.
- **Additional Mainframe Subsystems:** `SORT` / `MERGE` (`SD`), `DECLARATIVES` / `USE`, level `66` `RENAMES`, `SYNCHRONIZED` / `GLOBAL` / `EXTERNAL`, `POINTER` / `ADDRESS OF`, `NEXT SENTENCE`, `REPORT WRITER` / `SCREEN SECTION`, and `EXEC SQL` / `EXEC CICS` preprocessors.
- **Complex ODO & Extended `INDEXED` Keys:** Complex `OCCURS ... DEPENDING ON` layouts (variable-length table elements or items following an ODO sibling) and non-`DISPLAY`, signed, binary (`COMP`/`COMP-4`/`COMP-5`), packed-decimal (`COMP-3`), scaled (`P`/fractional `V`), or floating-point (`COMP-1`/`COMP-2`) `INDEXED` file keys are rejected at compile time in Phase 3 and deferred to Phase 4.

## 2. `cblang-runtime` Architecture & Retirement of Standalone Zero-Jar Mode

Phases 1 and 2 embedded runtime helpers directly inside every generated `<ClassName>.java` file as inline `private static` text blocks (`CodegenHelpers.java`) so programs required zero runtime jars. In Phase 3, CBLang promotes `cblang-runtime` to a first-class runtime library and retires the standalone zero-jar output constraint:

- **Gradle Multi-Project Structure:** Add `:cblang-runtime` as a sibling subproject (`cblang-runtime/src/main/java/dev/cblang/runtime/...`), compiled with JDK 21 and **zero external third-party dependencies**. `:cblang` (the CLI/transpiler) depends on `:cblang-runtime` and packages `cblang-runtime.jar` into the `installDist` distribution `lib/`.
- **Single Clean Codegen Path:** Drop the earlier draft's standalone-mode toggle and dual inline/runtime helper paths. Every generated `<ClassName>.java` file may import `dev.cblang.runtime.*` as needed (still omitting unused imports on trivial programs so emitted Java stays concise and readable).
- **Full Migration of Inline Helpers:** Migrate all Phase 1–2 inline helpers out of `CodegenHelpers.java` (which now retains compile-time literal/escaping helpers) into real, directly unit-tested classes in `cblang-runtime`:
  - `dev.cblang.runtime.data.*` — fixed-width alpha helpers, decimal/long truncation & rounding, size-error helpers, stackless control-flow signals (`CblControlFlowSignal`, `CblStopRun`, `CblExitSection`) so `INVOKE ... ON EXCEPTION` never swallows COBOL control-flow unwinds, and `byte[]` record buffer codecs (IBM zoned + `SIGN`, `COMP-3` BCD, big-endian `BINARY`, IEEE-754 `COMP-1`/`COMP-2`, plus Phase 3 edited `PIC`, `STRING`/`UNSTRING`/`INSPECT`, reference modification, `SEARCH`, and intrinsic functions)
  - `dev.cblang.runtime.io.*` — `CblFileBackend` SPI (including the `open(..., rawTarget, ddName, context)` metadata overload for native DD backends), `CblAdvancing` carriage-control enum on `CblFileHandle`, `CblFile` handle/status dispatcher, pure-JDK `"local"` backend (`SEQUENTIAL`, `LINE SEQUENTIAL`, `RELATIVE`, `INDEXED`), and injectable `CblConsole` (`InputStream`, stdout/stderr `PrintStream`s) for `ACCEPT` and `DISPLAY`
  - `dev.cblang.runtime.config.*` — zero-dependency TOML parser, `CblRuntimeContext` (owning shared run-unit `returnCode()` and `console()`), and environment/property/DD resolution
  - `dev.cblang.runtime.interop.*` — `CblInteropException`, marshaling helpers, and `OBJECT REFERENCE` support
- **Identifier-Shadowing Safety:** Extend `NamingUtil` type-shadowing guards to protect imported `dev.cblang.runtime.*` simple class names alongside `JDK_SHADOWED_TYPES`, ensuring user `PROGRAM-ID`s and data items never shadow runtime types.
- **Test Harness Alignment:** Both `CblangCliHarness` (`src/e2eTest/`) and `CobolTestHarness` (`src/test/`)—alongside `cblang run` / `--compile` / `--jar`—automatically link `cblang-runtime.jar` when invoking `javac` and `java` on generated `.java` files.

## 3. Standardized Configuration (`cblang.toml`) & Runtime Resolution

As copybook libraries, Java classpaths, packages, and runtime backends grow, CLI flags alone become unwieldy. Phase 3 introduces **`cblang.toml`** as CBLang's standardized project and runtime manifest, parsed by a lightweight, zero-dependency TOML subset parser in `dev.cblang.runtime.config` (supporting tables, dotted keys, strings, integers, booleans, string arrays, and `#` comments) with strict schema validation (rejecting unknown sections and keys with accurate source line numbers) and full `[profile.<name>.*]` overlay support across `project`, `compiler`, `copybooks`, `libraries`, and `runtime`.

### Example `cblang.toml`

```toml
[project]
name = "payroll-batch"
entrypoint = "src/PAYROLL.cbl"
sources = ["src/PAYROLL.cbl", "src/AUDIT.cbl"]

[compiler]
format = "fixed"
package = "com.acme.payroll"
output-dir = "build/generated-java"

[copybooks]
paths = ["copybooks/common"]

[copybooks.libraries]
PAYLIB = "copybooks/payroll"
CICSLIB = "copybooks/cics-stubs"

[libraries]
classpath = ["libs/custom-utils.jar"]
lib-dirs = ["libs"]

[runtime]
file-backend = "local"

[runtime.files]
INFILE = "data/payroll-in.dat"
OUTFILE = "data/payroll-out.dat"

[profile.zos.runtime]
file-backend = "jzos"

[profile.zos.runtime.files]
INFILE = "//DD:INFILE"
OUTFILE = "//DD:OUTFILE"
```

### Discovery & Compile-Time Precedence
- **Discovery:** If neither `--config <path>` nor `--no-config` is passed, `cblang` checks **only the current working directory** for `./cblang.toml` (no surprise upward directory traversal). Passing `--config <path>` fails cleanly if the file does not exist or cannot be parsed.
- **Zero-Arg Project Commands:** `cblang build` or `cblang run` with no `.cbl` positional arguments reads `project.sources` (for `build`) or `project.entrypoint` (for `run`) from `cblang.toml`. Explicit `.cbl` CLI arguments always work identically to Phases 1–2.
- **Precedence:** `CLI flags` > `active --profile <name>` (`[profile.<name>.*]`) > `base cblang.toml` > `built-in defaults`.
- **Names and paths:** Profile names in TOML, `--profile`, and packaged defaults exclude ISO control characters (U+0000–001F and U+007F–009F). Filesystem paths in TOML preserve surrounding spaces during rebasing and `[runtime.files]` lookup. A leading space before `/` is part of a relative path. DD and URI targets are not rebased. Rebasing `--config` / `-Dcblang.config` paths (including embedded JAR config) and resolving sibling/nested `COPY` include directories preserve symlink/`..` traversal rather than lexically collapsing `..` across potential symlinks.
- **Case-insensitive mappings:** Names that differ only by case are rejected within a single `[runtime.files]` or `[copybooks.libraries]` table, including their profile counterparts. Profile entries may still override base entries regardless of case.

### "Build Once, Run Anywhere" Runtime Resolution
Generated `.java` files do **not** hardcode `[runtime]` `file-backend` or `[runtime.files]` paths from `cblang.toml`. Instead, `cblang-runtime` resolves runtime settings dynamically on startup so the same compiled `.jar` can run locally in development and move to z/OS JCL (`STDENV`) without recompilation:
1. Programmatic `CblRuntimeContext` passed to the generated program constructor (highest precedence)
2. JVM system properties (`-Dcblang.file.backend=...`, `-Dcblang.profile=...`, `-Dcblang.config=...`, `-Dcblang.noConfig=true`) and environment variables (`CBLANG_FILE_BACKEND`, `CBLANG_PROFILE`, `DD_<NAME>`, `<NAME>`)
3. Active `[runtime]` / `[profile.<name>.runtime]` section from `cblang.toml`, located in order: `-Dcblang.config` > `./cblang.toml` > the program class's own `ProtectionDomain` `CodeSource` (JAR or directory) `META-INF/cblang/cblang.toml` > general `ClassLoader` fallback (preventing multi-JAR collisions when multiple CBLang JARs share `-cp`). Explicit `-Dcblang.config` filenames preserve leading and trailing spaces.
4. Built-in default (`file-backend = "local"`)

When `cblang build --jar <out.jar>` loads a `cblang.toml`, it embeds the unmerged config as `META-INF/cblang/cblang.toml` (rebasing relative paths from `--config <subdir>/cblang.toml` against the build working directory without baking absolute build paths). If `--profile <name>` is also passed, it writes `CBLang-Default-Profile: <name>` to `META-INF/MANIFEST.MF` and UTF-8 `<name>` to `META-INF/cblang/default-profile`. At runtime, that embedded default profile is applied **only** when the embedded config was loaded and neither `-Dcblang.profile` nor `CBLANG_PROFILE` was set (so `-Dcblang.config`, `./cblang.toml`, `-Dcblang.noConfig=true`, and explicit profile overrides are unaffected).

When invoked via `cblang run`, the CLI forwards active `--config`, `--no-config`, and `--profile` settings to the child JVM automatically.

## 4. Updated Compiler Pipeline

```text
.cbl Source(s) + Copybooks + cblang.toml + CLI Options (--format, -I, --package, -cp, --profile)
   │
   ▼
Copybook Expander & Source Preprocessor  (COPY/REPLACE, search paths + JAR copybooks, FIXED/FREE)
   │
   ▼
Hand-Written Lexer & Parser              (typed AST, REPOSITORY/INVOKE, Area A/B warnings on fixed lines)
   │
   ▼
Semantic Analyzer & Classpath Resolver   (symbols, layout, OO COBOL & classpath overload/type checks)
   │
   ▼
Java Code Generator                      (cblang-runtime imports, --package, CblRuntimeContext constructor)
   │
   ▼
Multi-Unit JavaSourceCompiler & Runner   (javac --release 21 + cblang-runtime.jar + -cp, optional --compile/--jar, -- <args>)
```

## 5. Copybook Preprocessing (`COPY` / `REPLACE`) & Multi-File Builds

- **Search Order:** Resolve `COPY <name> [OF|IN <lib>]` deterministically across five tiers:
  1. Explicit `-I <dir>` / `--copybook-path <dir>` CLI paths in order (checking `<dir>/<lib>` first when `OF`/`IN` is specified)
  2. `cblang.toml` `[copybooks.libraries]` mapping for `<lib>` (when `OF`/`IN` is used), followed by `[copybooks].paths`
  3. Environment fallback (`CBLANG_COPYBOOK_PATH`, then `SYSLIB`)
  4. Directory of the including source file
  5. Classpath JAR packages under `META-INF/cblang/copybooks/` (checking `META-INF/cblang/copybooks/<lib>/` when `OF`/`IN` is specified)
  - Candidate extension probe order per location: `<name>`, `<name>.cpy`, `<name>.cbl`, `<name>.cob` (with case-insensitive filename fallback on case-sensitive filesystems).
- **`REPLACING` & Top-Level `REPLACE`:** Support `COPY ... REPLACING ==pseudo-text== BY ==pseudo-text==` as well as identifier/literal/word replacements, and standalone `REPLACE ==old== BY ==new==` / `REPLACE OFF`.
  - A complete contiguous `PIC` mask can match on its own (`==X(4)== BY ==X(8)==`) or as part of a clause (`==PIC X(4)== BY ==PIC X(8)==`). A bare `X` or `4` cannot match part of `X(4)`. Colon placeholders such as `:LEN:` remain replaceable.
- **Source Format Compatibility:** Preserve `SourceFormat` (`FIXED` / `FREE`) across copybook boundaries cleanly, honoring `>>SOURCE FORMAT` toggles inside copybooks without leaking unintended format changes back into the parent stream.
- **Diagnostics & Cycle Detection:** Detect circular `COPY` graphs immediately with a clear include-chain error. Source positions retain a full include stack (`<copybook>:<line>:<col> (included from <parent>:<line>:<col>)`) so Area A/B warnings and semantic errors remain actionable.
- **Multi-File `build` & `run`:** `cblang build` accepts multiple `.cbl` files (via CLI arguments or `cblang.toml` `project.sources`), validates against duplicate generated FQCN collisions, and emits all `.java` (or compiled `.class`/`.jar`) units together. `cblang run` compiles and launches the entrypoint program, forwarding everything after `--` as `args` to `main(String[] args)`.

## 6. Enterprise COBOL Language Completion & Batch Ergonomics

- **Numeric-Edited & Alphanumeric-Edited `PIC` Masks:**
  - Extend `PicClause` and `DataCategory` with `NUMERIC_EDITED` and `ALPHANUMERIC_EDITED` descriptors covering `Z`, `*`, `$` (fixed and floating), `,`, `.`, `+`, `-`, `CR`, `DB`, `B`, `0`, and `/` (with `P` handled as numeric scaling on non-edited `PIC` items).
  - Support formatted `MOVE`/`DISPLAY` output and numeric-edited de-editing when moving edited items back into numeric targets.
  - Simple-insertion symbols (`B`, `0`, `/`, `,`) within or immediately to the right of a zero-suppression (`Z`, `*`) or floating-insertion (`$`, `+`, `-`) string participate in it; simple-insertion symbols preceding the string do not (IBM Enterprise COBOL 6.4 Language Reference, pp. 222–225).
- **String Manipulation & Reference Modification:**
  - `STRING ... DELIMITED BY [SIZE | <delim>] INTO <target> [WITH POINTER <ptr>] [ON OVERFLOW / NOT ON OVERFLOW] [END-STRING]`. Integer `USAGE DISPLAY` numeric senders and delimiters are treated as their alphanumeric storage representations (original buffer bytes when buffer-backed, including non-canonical data, and matching zoned encoding with overpunch or separate signs when standalone), and `P`-scaled numeric senders and delimiters are rejected (IBM Enterprise COBOL 6.4, pp. 464–466). `WITH POINTER` items must be unscaled integer numeric items (no `P` scaling) able to hold the receiver length plus 1 (accounting for native `COMP-5` capacity, statically known reference-modification widths, and the declared maximum when slice bounds are dynamic).
  - `UNSTRING ... [DELIMITED BY [ALL] <delim> [OR ...]] INTO <target> [DELIMITER IN ...] [COUNT IN ...] [WITH POINTER ...] [TALLYING IN ...] [ON OVERFLOW / NOT ON OVERFLOW] [END-UNSTRING]`. Receiver locations and variable widths are determined at statement entry, including applicable subscripts, ODO bounds, and reference modification for `INTO`, `DELIMITER IN`, `COUNT IN`, pointer, and tally items. Without `DELIMITED BY`, a numeric receiver consumes one character per integer digit position, excluding a separate sign and fractional digits. A zero-width receiver consumes no input. `WITH POINTER` enforces the same unscaled integer and source-length-plus-1 capacity rules as `STRING`, and `COUNT IN` and `TALLYING` reject `P`-scaled items.
  - `INSPECT` (`TALLYING`, `REPLACING`, `TALLYING ... REPLACING`, `CONVERTING`, with `LEADING`/`FIRST`/`ALL`/`CHARACTERS` and `BEFORE`/`AFTER INITIAL`). `TALLYING` counters reject `P`-scaled `PIC` items (while preserving CBLang's fractional and floating-point counter extension). As a CBLang extension, patterns and other sending operands can be ODO groups and use their effective lengths, not their maximum capacities. `TALLYING`, `REPLACING`, `CONVERTING`, and `BEFORE`/`AFTER INITIAL` delimiters check nonempty and length requirements at runtime when an operand's length is dynamic (before mutating counters or the target); known mismatches are diagnosed at compile time. If nothing matches, the target bytes remain unchanged.
  - 1-based COBOL reference modification `item(start[:length])` for both reads and writes with runtime bounds validation.
- **`CORRESPONDING` & Table Search:**
  - Compile-time matching of identically named subordinate items for `MOVE CORRESPONDING` (at least one item elementary, routing mixed group/elementary pairs through ordinary group `MOVE` raw transfer rules), and numeric elementary items only for `ADD CORRESPONDING` and `SUBTRACT CORRESPONDING`.
  - In a multi-receiver `MOVE CORRESPONDING`, the source subscript is evaluated once. Each receiver's subscript is evaluated once immediately before its transfers, so it sees earlier receivers' updates.
  - `OCCURS ... ASCENDING|DESCENDING KEY IS <key>...` metadata plus linear `SEARCH` (with `AT END` and `WHEN` branches) and binary `SEARCH ALL`.
- **Simple ODO vs. Phase 4 Complex ODO Boundary:**
  - Groups containing a trailing `OCCURS ... DEPENDING ON` (`ODO`) table retain static maximum capacity (`byteLength()`) in their backing buffer while computing dynamic effective byte lengths (`fixedPrefix + clampedOdoCount * stride`, applied recursively across nested Simple ODOs) for sending reads, `FUNCTION LENGTH`, `WRITE` (when `RECORD IS VARYING` is absent), and `INVOKE BY VALUE byte[]`. Level-88 figurative comparisons use `max(1, parent effective length)`. Receiving operations (including `STRING INTO` and `INVOKE BY REFERENCE byte[]`) use effective length when the ODO object is external to the receiving group and maximum capacity when the group contains its own ODO object.
  - **Complex ODO** is rejected at layout time and deferred to Phase 4. This covers any sibling item, `REDEFINES`, or `DEPENDING ON` object following an ODO sibling, and any ODO table beneath a fixed or variable `OCCURS` ancestor. Rows must have a fixed stride. A trailing ODO nested through nonrepeating groups remains supported.
- **Intrinsic Functions, Conditions & Data Clauses:**
  - Core intrinsic `FUNCTION`s: `LENGTH`, `TRIM`, `UPPER-CASE`, `LOWER-CASE`, `NUMVAL`, `NUMVAL-C`, `CURRENT-DATE`, `INTEGER`, `MOD`, `MAX`, `MIN`, and `REVERSE`.
  - `NUMVAL-C` defaults to `$` when the currency argument is omitted. An explicit zero-length currency means no currency symbol, while a nonempty string can contain internal spaces but not leading or trailing spaces, digits `0`–`9`, or `+`, `-`, `.`, `,`. Currency prefixes match case-sensitively. A specified `CR` or `DB` can match a currency prefix; trailing `CR` or `DB` still denotes a negative value.
  - Remaining figurative constants (`HIGH-VALUE`/`HIGH-VALUES`, `LOW-VALUE`/`LOW-VALUES`, `QUOTE`/`QUOTES`, `ALL <literal>`), class conditions (`IS [NOT] NUMERIC`, `IS [NOT] ALPHABETIC[-LOWER|-UPPER]`), sign conditions (`IS [NOT] POSITIVE|NEGATIVE|ZERO`), and abbreviated combined relation conditions (`IF A = 1 OR 2`). Figurative constants associated with a data item or literal (comparisons in either orientation, `EVALUATE`, `SEARCH ALL`, and Level-88 `VALUE`/`THRU` validation and tests) use `max(1, associated item effective length)` per IBM Enterprise COBOL 6.4 (p. 17); unassociated figurative-to-figurative comparisons preserve periodic pattern comparison.
  - Ordinary Level-88 literals and `THRU` endpoints are validated at compile time against the parent item's actual storage and scale: ordinary text literals must not exceed the item's length (preserving `ALL`/figurative rules and deliberate overlong `JUSTIFIED RIGHT` and numeric-edited extensions), and non-floating numeric literals must fit without lossy truncation (exact decimal `PIC` capacity including `P` scaling, or native unscaled binary capacity for `COMP-5` including signed minima and unsigned eight-byte `Long.MAX_VALUE`; insignificant trailing zeros are allowed). Floating-point Level-88 items, ordinary `VALUE`, and `MOVE` remain unchanged.
  - `JUSTIFIED RIGHT`, `BLANK WHEN ZERO`, native/two's-complement `COMP-5`, `USAGE INDEX`, and `IDENTIFICATION DIVISION` metadata paragraphs (`AUTHOR`, `DATE-WRITTEN`, etc.) plus `END PROGRAM <id>.`.
  - `INITIALIZE` traverses `FILLER` groups (including fixed and ODO `OCCURS` tables) while preserving elementary `FILLER` and `REDEFINES` exclusions (IBM Enterprise COBOL 6.4 Language Reference, p. 352). When `REPLACING` is present, only matching elementary categories are updated and unmatched categories remain untouched; snapshotted dynamic ODO sender values (including zero-length values) are fitted to each receiver's fixed width.
  - `COMP-5` applies native binary capacity to the unscaled integer for `VALUE`, numeric `MOVE`, and unchecked arithmetic. For example, the signed halfword in `PIC S99V99 COMP-5` holds −327.68 through 327.67. With size-error handling, arithmetic instead checks the receiver's decimal `PIC` after rounding or truncation and leaves the receiver unchanged on error (IBM Enterprise COBOL 6.4 Language Reference, pp. 239–240, 297).
  - `MOVE` from `COMP-5` to an ordinary numeric receiver applies the receiver's `PIC`; `MOVE` to a nonnumeric receiver first truncates to the sender's `PIC` digits. For example, `PIC 9(4) COMP-5` holding `65535` moves to `PIC X(5)` as `5535` followed by a space.
  - Unsigned eight-byte binary data uses a nonnegative Java `long` (0–9,223,372,036,854,775,807). Decoding a high-bit-set field, including external or redefined bytes, raises `ArithmeticException`. Unsigned eight-byte `COMP-5` literals and conversions apply that limit to the magnitude of the unscaled integer after rounding or truncation. Two- and four-byte fields retain their full unsigned ranges. Buffer-backed `COMP`/`COMP-4`/`BINARY` items whose native byte width combined with trailing-`P` scaling can exceed Java `long` range use `BigDecimal` so reads, `DISPLAY`, and wide `MOVE` transfers do not wrap before receiver fitting.
- **Batch Exit & Environment Ergonomics:**
  - `RETURN-CODE` special register (`PIC S9(9) COMP-5`-compatible semantics, initialized to `0`), settable directly (`MOVE 4 TO RETURN-CODE`) or via `STOP RUN [RETURNING <val>]` / single-program `GOBACK [RETURNING <val>]`.
  - Generated `main(String[] args)` executes `run()` and exits the JVM with `System.exit(program.getReturnCode())` when non-zero (preserving clean JZOS Batch Launcher / JCL `COND` return-code semantics).
  - `DISPLAY ... UPON SYSERR | SYSOUT` and `ACCEPT <target> FROM COMMAND-LINE | ENVIRONMENT-VALUE` (after `DISPLAY ... UPON ENVIRONMENT-NAME` or `ACCEPT <target> FROM ENVIRONMENT <name>`).

## 7. Java Library Interoperability, Packaging & z/OS Hybrid Package Model

### Opt-In Java Packaging & Classpath
- Keep unnamed-package output as the default when `--package` / `compiler.package` is unset.
- Support `--package <java.pkg>` (and `compiler.package` in `cblang.toml`) so generated classes live in a named package and can be cleanly imported by Java applications and frameworks.
- Support `-cp` / `--classpath <paths>` alongside `cblang.toml` `[libraries]` (`classpath` entries and `lib-dirs` directory jar scanning) in both `cblang build` and `cblang run`. Lookup paths preserve original symlink URL contexts and order (resolving `..` prefixes physically without collapsing across symlinks) across semantic resolution, compilation, `run`, preflight manifest expansion, and `--jar` packaging—rebasing manifest `Class-Path` entries past any directory alias shared with the `--jar` output only when nested manifest `Class-Path` URL resolution stays equivalent (otherwise preserving the original lookup path), while preserving independent aliases and symlinked suffixes—separately from the physical filesystem identities used for input/output collision checks.
- Manifest `Class-Path` entries follow JVM `URLClassPath` rules: directories use a raw trailing `/` (`getFile().endsWith("/")` before decoding, e.g., `lib/`) and archives omit it (e.g., `lib.jar`); mismatched entries are skipped for compiler lookup and not expanded, and compilation uses ordered classpath mode so `javac` does not auto-reexpand them. Explicit `-cp` / `--classpath` entries do not require a trailing slash.
- For all `cblang build` modes (`.java`, `--compile`, and `--jar`), generated source/class destinations, `--jar` outputs, and `--copy-runtime` destinations are validated across all units before the first write. Collisions with active build inputs—source files, consumed copybooks (including nested `COPY`), the loaded `cblang.toml`, classpath dependencies (including transitive manifest `Class-Path` archives and directory roots with exact Unicode and encoded-traversal preservation, plus existing unrelated `.class` files under explicit or manifest directory roots—including runtime-only classes—without banning unrelated outputs or legitimate in-place generated rebuilds under `-cp .`), or the bundled runtime JAR—are rejected, including through package directories, symbolic links, or hard links. Source selection, deduplication, and `project.entrypoint` lookup (for both `build --jar` and `run`) use filesystem-aware identity so genuine aliases deduplicate without collapsing distinct symlink-traversed paths or dropping missing inputs, preferring the configured `project.entrypoint` spelling for sibling `COPY` resolution when an alias is deduplicated.
- For `build --jar`, explicit `-cp`/`--classpath` or `[libraries].classpath` entries pointing to the output JAR (including aliases) are rejected. `[libraries].lib-dirs` scans skip the output JAR when it has the same filename in the same parent directory (including through parent-directory aliases such as `/var` vs `/private/var` or symlinked parent directories) to allow rebuilds, but reject separate symlink or hard-link names that refer to the same file before writing output.
- `--copy-runtime` copies the bundled runtime into the build output directory, or next to the `--jar` output when `-o` is not given. The copy destination must be distinct from the output JAR and generated outputs. A collision with an input classpath entry or active build input (source file, consumed copybook, or loaded `cblang.toml`), including an alias of the copy destination, is rejected before output is written. A `[libraries].lib-dirs` scan skips an existing copy at that destination if it is byte-for-byte identical to the bundled runtime, so the build can be repeated.

### Standard JAR Package Convention
External CBLang packages (including future z/OS adapter packages in Phase 4 and third-party libraries) are distributed as standard `.jar` files with no custom package manager or Maven downloader inside `cblang`:
1. **Java Facade / Utility Classes:** Compiled JVM classes callable from CBLang via `REPOSITORY` + `INVOKE`.
2. **Bundled Copybooks (`META-INF/cblang/copybooks/`):** Optional `.cpy` copybooks automatically visible to `COPY` when the `.jar` is on the classpath, shipping `REPOSITORY` declarations, status constants, or `01` record definitions.
3. **`ServiceLoader` SPI Providers (`META-INF/services/`):** Standard JDK `ServiceLoader` registrations (e.g., `dev.cblang.runtime.io.CblFileBackend`) so placing a backend `.jar` on the classpath makes its named backend selectable via `cblang.toml`, `-Dcblang.file.backend`, or `CBLANG_FILE_BACKEND`.

### Calling Java from CBLang (Standard OO COBOL)
Phase 3 uses standard IBM/ISO OO COBOL surface syntax so programs remain familiar and z/OS-aligned (with modern syntactic shorthand layered over the same semantic/codegen machinery in Phase 4):
- **`CONFIGURATION SECTION` → `REPOSITORY.`:** Declare external Java classes with `CLASS <alias> IS "<fully.qualified.JavaClass>"` (and nested/static classes).
- **Object References:** `USAGE OBJECT REFERENCE [<alias>]` data items, `NULL` / `NULLS` figurative assignment/comparison, and `SET <obj> TO NULL`.
- **`INVOKE` Statement:**
  - Static methods: `INVOKE <ClassAlias> "<methodName>" [USING ...] [RETURNING <target>] [[NOT] ON EXCEPTION ...] [END-INVOKE]`
  - Constructors: `INVOKE <ClassAlias> "NEW" [USING ...] RETURNING <objRef> ...`
  - Instance methods: `INVOKE <objRef> "<methodName>" [USING ...] [RETURNING <target>] ...`
- **Compile-Time Classpath Validation:** `SemanticAnalyzer` reflects on the host JDK and configured classpath (`-cp` / `cblang.toml`), enforcing static/instance arity and parameter/return compatibility. For `build --compile`, `build --jar`, and `run`, external multi-release JARs are resolved against the Java 21 view to match `javac --release 21` even on newer JDKs. Source-only builds continue to validate against the host JDK and do not run `javac` to check availability under Java 21.
  - Generic overload checks can use a common supertype or a shared intersection of bounds; they do not implement full `javac` type inference. Incompatible typed collection arguments disqualify an overload. Raw inputs that cannot establish a required type argument (for example, raw `ArrayList` for `T extends List<? extends Number>`) are rejected; a concrete `ArrayList<Integer>` subclass supplies that information.
  - With concrete typed subclasses, the checks account for generic array components (such as `E` in `List<E[]>`) and reconcile type arguments across invariant parameters, nested and cross-argument wildcard lower/upper bounds (including compatible intersection bounds), common witnesses for self-referential bounds across direct and wildcard inputs, and dependent method bounds (such as `<E, F extends E>`) regardless of argument order.
  - Public inherited implementations participate in bridge filtering, and public visibility bridges are retained when needed for access. Overload checks use the emitted Java call shape: ordinary varargs are passed directly; a single `NULL` or array passed as one vararg element is explicitly packed. Opposite-staticness overloads and Java-accessible package-private/protected methods and constructors in the generated caller's package (`--package`) also participate in this Java call-shape check (while COBOL selection itself remains limited to public methods and constructors) so calls that `javac` would resolve to another overload or treat as ambiguous are rejected rather than silently switching or failing during Java compilation.
  - Generated fully qualified class names must be unique ignoring case across a build. Collisions are reported before creating output files for portability to case-insensitive filesystems.
- **COBOL ↔ Java Type Marshaling:**
  - `PIC X` / `PIC A` ↔ `String` (and `byte[]` when target parameter expects `byte[]`)
  - Integer `PIC 9`/`COMP`/`COMP-5` ↔ `byte` / `short` / `int` / `long` (and `boolean` ↔ numeric `0`/`1` for predicates such as `Files.exists()` or `String.contains()`). Unsigned four-byte `COMP-5` and buffer-backed `COMP`/`COMP-4`/`BINARY` items whose native width and trailing-`P` scaling exceed Java `int` range prefer a `long` overload over `int` when both are available, while standalone `COMP`/`COMP-4`/`BINARY` items preserve ordinary `PIC`-based overload choices.
  - Scaled numeric / `COMP-3` ↔ `BigDecimal`
  - `COMP-1` / `COMP-2` ↔ `float` / `double`
  - `USAGE OBJECT REFERENCE` ↔ Java object reference (`NULL` ↔ `null`)
  - `01` / group records ↔ `byte[]` (copying buffer slices for `BY VALUE`, and syncing/writing back buffer slices for `BY REFERENCE` so future JZOS/JCICS `COMMAREA` APIs operate directly on COBOL record layouts). Within one `INVOKE`, identical writable `BY REFERENCE` `byte[]` slices (same group, same-extent child, `REDEFINES`, matching `OCCURS` element, or repeated standalone item) share one Java array and copy back once, disjoint slices and `BY VALUE` copies stay independent, and partially overlapping `BY REFERENCE` slices throw `IllegalArgumentException` before invocation (catchable via `ON EXCEPTION`).
- **Exceptions:** Provide the `EXCEPTION-OBJECT` special register (`USAGE OBJECT REFERENCE`, typed to `Throwable` when inside `ON EXCEPTION`). When `[NOT] ON EXCEPTION` is present, any caught Java exception binds `EXCEPTION-OBJECT` and runs the `ON EXCEPTION` block; when omitted, checked exceptions are wrapped in `dev.cblang.runtime.interop.CblInteropException` (unchecked) so generated paragraph methods stay clean.

### Calling CBLang from Java (Minimal Phase 3 Surface)
With `LINKAGE SECTION` deferred to Phase 4, Phase 3 keeps the Java-calls-CBLang API intentionally minimal and clean:
- Named package support via `--package`
- No-arg constructor `new MyProgram()` (resolving `CblRuntimeContext.resolveDefault(MyProgram.class)` automatically) plus `new MyProgram(CblRuntimeContext ctx)` for programmatic embedding and test injection
- `public void run()`, `public int getReturnCode()`, and `public static void main(String[] args)` (initializing via `CblRuntimeContext.fromMainArgs(args, MyProgram.class)`; `CblRuntimeContext` holds the shared run-unit `returnCode()` and injectable `CblConsole`)
- Typed `01` record views and parameterized `call(...)` methods are deferred to Phase 4 alongside `LINKAGE SECTION` and `PROCEDURE DIVISION USING`.

## 8. Unified File I/O (`SEQUENTIAL`, `RELATIVE`, `INDEXED`) & `CblFileBackend` SPI

- **Unified Routing:** All `SELECT` / `FD` file I/O (`LINE SEQUENTIAL`, `SEQUENTIAL`, `RELATIVE`, `INDEXED`) routes through `dev.cblang.runtime.io.CblFileBackend` discovered via `ServiceLoader`.
- **File Organizations & Access Modes:**
  - `ORGANIZATION IS [LINE] SEQUENTIAL`, `ORGANIZATION IS RELATIVE` (RRDS, `RELATIVE KEY IS <ws-int>`), and `ORGANIZATION IS INDEXED` (KSDS, `RECORD KEY IS <rec-key>`, `ALTERNATE RECORD KEY IS <alt-key> [WITH DUPLICATES]`).
  - `ACCESS MODE IS SEQUENTIAL | RANDOM | DYNAMIC`.
  - Statements: `OPEN`, `READ [NEXT | PREVIOUS] [RECORD] [INTO] [AT END / INVALID KEY]`, `WRITE [FROM] [INVALID KEY]`, `REWRITE [FROM] [INVALID KEY]`, `START <file> KEY [IS EQUAL TO | GREATER THAN | NOT LESS THAN | GREATER THAN OR EQUAL TO | LESS THAN | LESS THAN OR EQUAL TO] <key> [INVALID KEY]`, `DELETE <file> [RECORD] [INVALID KEY]`, and `CLOSE`.
  - Variable-length sequential records (`RECORD IS VARYING IN SIZE [FROM min] [TO max] [CHARACTERS] [DEPENDING ON <ws-len>]`) and `SELECT OPTIONAL` (returning `FILE STATUS` `"05"` on `OPEN INPUT` when absent). When `FROM` is omitted, subtract only the unused extent of a trailing ODO at its declared minimum count from each `01` record's allocated length, including when the ODO is nested in nonrepeating groups. Use the shortest resulting length, capped at the maximum record length. Overlapping `REDEFINES` bytes count once, but any extension past the base item counts as allocated storage. The `DEPENDING ON` item, when present, must be an unscaled integer that can hold the maximum record length. Without that item, writes use the record's effective length.
  - `READ INTO` from a single-`01` ODO group without `RECORD VARYING` uses its effective sending extent. With `RECORD VARYING`, `READ INTO` is always a raw group move using the actual read length capped at the declared maximum on oversized reads—even for a single elementary `01` record, including numeric, edited, and reference-modified targets (IBM Enterprise COBOL 6.4 Language Reference, pp. 188, 304, 430). Standalone elementary numeric receivers of raw group transfers (`MOVE` from a group or raw `READ INTO`) are buffer-backed so raw bytes are preserved for `IS NUMERIC` and group round-trips. On variable-length `SEQUENTIAL` reads, an oversized physical frame returns `04`, skips the entire frame, caps copied bytes, `lastReadLength`, `DEPENDING ON`, and `READ INTO` at the declared maximum, and retains the physical length so `REWRITE` rejects mismatched lengths with `44`. On fixed-length `SEQUENTIAL` reads, a truncated final record also returns `04` and retains its physical byte length so `REWRITE` rejects the full-width replacement with `44` without growing the file (and an immediate COBOL retry returns `43`), while normal full-width records still accept space-padded short ODO senders. For fixed-length files, the local backend writes a zero-width ODO record as a space-padded record for `SEQUENTIAL` or a blank line for `LINE SEQUENTIAL`.
  - Two-character `FILE STATUS` support includes `00`, `02`, `04`, `05`, `10`, `14`, `21`, `22`, `23`, `24`, `30`, `35`, `39`, and `41`–`49`.
  - `RELATIVE KEY` must be an unsigned unscaled integer. If a sequential `READ` finds a record number that does not fit the key, it returns `14` and prevents sequential `DELETE` or `REWRITE` until a successful read. Sequential `WRITE` requires `OUTPUT` (`48` otherwise); exceeding the declared relative key in `OUTPUT` returns `24` without appending a record.
  - In `ACCESS MODE IS SEQUENTIAL` `OPEN I-O`, `CblFile` enforces IBM COBOL's immediately-preceding-successful-`READ` requirement for `REWRITE` (and `DELETE` on `RELATIVE`/`INDEXED`): any intervening I/O operation—including failed `REWRITE` (`21`, `22`, `44`, `30`), `WRITE`, `START`, or relative key overflow (`14`)—consumes prior-read eligibility so subsequent `REWRITE`/`DELETE` calls return `43` until a new successful `READ` reauthorizes them, without disturbing sequential position, mode errors (`49`), `04` physical-length checks, or `RANDOM`/`DYNAMIC` keyed operations. Low-level `CblFileHandle` implementations retain direct retry behavior for SPI callers.
  - An indexed `WRITE` does not consume the position established by `START`. The next sequential read returns the selected record, even though the write ended prior-read eligibility for sequential `REWRITE`.
- **`INDEXED` Key Categories & Slice Uniqueness (Phase 3 vs. Phase 4):**
  - `RECORD KEY` and `ALTERNATE RECORD KEY` items are restricted in Phase 3 to `ALPHANUMERIC`, `ALPHABETIC`, `GROUP`, or unsigned unscaled `USAGE DISPLAY` numeric items (aligning with raw unsigned byte collation and z/OS VSAM KSDS), with unique `(byteOffset, byteLength)` slices enforced across all `01` records and `REDEFINES` aliases in the `FD`.
  - Non-`DISPLAY`, signed, binary (`COMP`/`COMP-4`/`COMP-5`), packed-decimal (`COMP-3`), scaled (`P`/fractional `V`), and floating-point (`COMP-1`/`COMP-2`) extended keys are rejected at compile time and deferred to Phase 4.
- **One-Way `LINE SEQUENTIAL` `ADVANCING` Print-Stream Semantics:**
  - `WRITE ... ADVANCING` (`BEFORE`/`AFTER` `PAGE`, `<n> LINES`, `0 LINES`) operates as a one-way print/report stream preserving carriage-return (`\r`), newline (`\n`), and form-feed (`\f`) formatting rather than a format bijective with text-line `READ` (since distinct `ADVANCING` write histories can emit identical carriage-control sequences).
  - On `INPUT` / `I-O`, `LINE SEQUENTIAL` `READ` buffers only the required prefix up to `min(maxRecordLength, buf.length)` and drains oversized lines with bounded length tracking (capping copied bytes and `lastReadLength` at `maxRecordLength`, or `recordLength` for fixed-length specs), and `close()` guarantees OS file-descriptor cleanup even if flushing a trailing newline fails. On `OPEN EXTEND`, inherited trailing state (unterminated records and bare `\r` line terminators) is distinguished from records written by the handle: closing (explicitly or quietly) after no successful writes leaves existing bytes unmodified, real appends still separate from unterminated records, and an ordinary blank record (trimmed spaces or zero-width ODO) appended after an inherited bare `\r` emits an extra `\n` so the blank line is not swallowed into CRLF while keeping nonempty appends and `ADVANCING` print-stream semantics unchanged.
- **Pure-JDK `"local"` Backend:** Ships inside `cblang-runtime` with zero external dependencies—OS files for `SEQUENTIAL`/`LINE SEQUENTIAL`, slot-addressed binary file for `RELATIVE`, and a self-contained pure-JDK binary key-indexed store (primary + alternate keys) for `INDEXED`.
  - Binary `SEQUENTIAL` `OPEN EXTEND` validates existing framing before appending—requiring record-length alignment on fixed-length files and a bounded header scan of complete non-negative length-prefixed frames on variable-length files (allowing empty/`OPTIONAL` files, zero-length frames, and complete out-of-range frames)—and rejects malformed or truncated files with status `30` without modifying them.
  - `RELATIVE`: Fixed-length files remain CBLR v1. A fixed-length `WRITE` or `REWRITE` with an effective length of zero stores an occupied slot filled with spaces, while existing fixed-length v1 slots storing bounded shorter payload lengths remain readable and are space-padded to the record buffer. Legacy variable-length v1 files with flags `1` remain readable without an encoded minimum (returning `04` for records shorter than the declared minimum) and are not rewritten on open. New variable-length files use v2 to enforce the minimum record length; older runtimes reject them. Incompatible headers or layouts return `39` at `OPEN`; invalid occupancy flags, corrupt slot lengths (including lengths below an encoded minimum), or truncated slots detected after `OPEN` return `30` without modifying the buffer or read state.
  - `INDEXED`: `OPEN INPUT` needs only `java.base`; writers also need `java.management` to coordinate across class loaders via the platform MBean server. A writable `OPEN` takes an exclusive advisory interprocess lock on the persistent sibling file `<file>.cbli.lock` and holds it through close-time compaction. Writers need directory permission to create the sidecar. The `.cbli.lock` suffix is reserved: leave lock files in place and do not use them as data. These locks do not coordinate hard-link aliases or older runtimes. Successful header and journal writes are forced to storage, and the compaction snapshot is forced before replacement. A truncated journal returns `39` at `OPEN`; there is no automatic recovery and no transactional or power-loss guarantee.
- **DD-Name / `ASSIGN TO` Resolution Order:**
  - Quoted literal filenames (`CblFile.openLiteral`, preserving surrounding spaces verbatim) and trimmed runtime `WORKING-STORAGE` data items (`ddName == false`) bypass DD resolution directly.
  - For unquoted DD-names (`ddName == true`), `CblRuntimeContext.resolveFileTarget` checks:
    1. Explicit programmatic binding in `CblRuntimeContext`
    2. Environment variables (`DD_<NAME>`, then `<NAME>`, including `-`-to-`_` fallbacks such as `DD_PAY_IN` / `PAY_IN` for hyphenated DD-names)
    3. Active `cblang.toml` `[runtime.files]` mapping for the active profile
    4. Unresolved DD-name fallback (or verbatim quoted literal / trimmed dynamic `WORKING-STORAGE` path when not a DD-name)

## 9. CLI Evolution & 5-Milestone Delivery Plan

### CLI Evolution (Additive)

```bash
# Transpile (and optionally compile/package) COBOL program(s)
cblang build [<file.cbl>...] [-o <output-dir>] [--free | --fixed | --format <fixed|free>]
                             [-I <copybook-dir> | --copybook-path <copybook-dir>]...
                             [--package <java.pkg>]
                             [-cp <classpath> | --classpath <classpath>]...
                             [--config <file> | --no-config] [--profile <name>]
                             [--compile | --jar <out.jar>] [--copy-runtime]

# Transpile, compile, and run the entrypoint program (with optional runtime args)
cblang run [<file.cbl>] [--free | --fixed | --format <fixed|free>]
                        [-I <copybook-dir> | --copybook-path <copybook-dir>]...
                        [--package <java.pkg>]
                        [-cp <classpath> | --classpath <classpath>]...
                        [--config <file> | --no-config] [--profile <name>]
                        [-- <program-args>...]

# Print the classpath string for the bundled cblang-runtime.jar (for external javac/java)
cblang classpath

# Print CLI usage
cblang --help | -h
```

All Phase 1 and Phase 2 flags and defaults (`fixed` format, unnamed package, `.java` output from `build`) remain unchanged. `cblang build --compile` emits `.class` files into `-o <output-dir>`, and `--jar <out.jar>` packages a `.jar` (embedding any loaded `cblang.toml` plus `--profile <name>` default-profile metadata) alongside `--copy-runtime` when bundling `cblang-runtime.jar` for deployment.

`build --compile`, `build --jar`, and `run` invoke `javac --release 21` and resolve external multi-release JARs against the Java 21 view even on newer JDKs. The JDK 25 CI job checks that emitted class files have major version 65 (Java 21) and verifies multi-release JAR overload validation matches Java 21.

### Milestone Delivery Plan

| Milestone | Scope |
| :--- | :--- |
| **3.1** | `:cblang-runtime` Gradle module (pure JDK 21, zero external deps), migration of all Phase 1–2 inline helpers (`CodegenHelpers.java` codecs, math/alpha, `ACCEPT`, `SEQUENTIAL` File I/O on `CblFileBackend` SPI + `ServiceLoader` + `CblRuntimeContext`), shared zero-dep `cblang.toml` parser & profiles (`--config`/`--no-config`/`--profile`, runtime-resolved `[runtime]`), `--compile`/`--jar`/`--copy-runtime`/`cblang classpath`, `NamingUtil` runtime-type guards, and E2E harness update for `cblang-runtime.jar` |
| **3.2** | `COPY` / `REPLACE` copybook preprocessor (`OF`/`IN` libraries, `cblang.toml` `[copybooks.libraries]`, JAR `META-INF/cblang/copybooks/`), `-I` / `--copybook-path`, include-stack source spans/diagnostics, cycle detection, and multi-file `build` / `run [-- <program-args>...]` |
| **3.3** | Enterprise COBOL completion & batch ergonomics: numeric/alphanumeric-edited `PIC` masks + de-editing, `STRING`/`UNSTRING`/`INSPECT`, reference modification, `CORRESPONDING`, `SEARCH`/`SEARCH ALL` (`KEY IS`), core intrinsic `FUNCTION`s, remaining figuratives, class/sign/abbreviated conditions, `JUSTIFIED`, `BLANK WHEN ZERO`, `COMP-5`, `USAGE INDEX`, `END PROGRAM`, plus `RETURN-CODE`, `STOP RUN [RETURNING]`, single-program `GOBACK`, `DISPLAY UPON SYSERR`, and `ACCEPT FROM COMMAND-LINE` / `ENVIRONMENT-VALUE` |
| **3.4** | Java interop & JAR package model: `--package`, `-cp`/`--classpath`, `cblang.toml` `[libraries]`, standard OO COBOL (`REPOSITORY`, `USAGE OBJECT REFERENCE`, `INVOKE`/`"NEW"`, `[NOT] ON EXCEPTION`, `EXCEPTION-OBJECT`), compile-time classpath type/overload checking, full marshaling (incl. `boolean` & `01` group `byte[]`), and minimal Java-calls-CBLang API (`run()`, `getReturnCode()`, `CblRuntimeContext` constructor) |
| **3.5** | Extended File I/O (`RELATIVE`, `INDEXED` incl. `ALTERNATE RECORD KEY [WITH DUPLICATES]`, `ACCESS MODE`, `START`/`DELETE`/`READ NEXT|PREVIOUS`/`INVALID KEY`, `RECORD IS VARYING`, `SELECT OPTIONAL`, full 2-char `FILE STATUS`, pure-JDK local `CblFileBackend`), enterprise E2E fixtures (including a sample external JAR package exercising bundled copybooks + `INVOKE` + `ServiceLoader` backend — later organized into domain E2E suites such as `RealWorldScenariosE2eTest`, `FileIoE2eTest`, `JavaInteropE2eTest`, and the `@Tag("spec")` COBOL spec conformance suite), and docs/README sync |

## 10. Bridge to Phase 4 (Subprograms, Modern Hybrid Syntax & z/OS Integration)

Phase 3 establishes the runtime, configuration, copybook, enterprise COBOL, and JVM package foundations so **Phase 4** can build directly on top without architectural rewrites:

- **Subprograms & Modular Linkage:** `CALL`, `CANCEL`, `EXIT PROGRAM`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING`/`RETURNING`, plain-field `BY REFERENCE` bridging, dynamic `CALL` registry in `cblang-runtime`, and typed Java record views / `call(...)` methods generated for `LINKAGE SECTION` structures.
- **EBCDIC & Concrete IBM z/OS Modules:** Runtime `IBM-037`/`IBM-1047` codepages and EBCDIC zoned decimal codecs plug cleanly into `cblang-runtime`'s buffer/I/O layers, paired with pre-built `cblang-zos-jzos` (implementing `CblFileBackend` over JZOS `ZFile`/QSAM/PDS/VSAM + JZOS utility facades) and `cblang-zos-cics` (JCICS adapter classes + bundled `META-INF/cblang/copybooks/`) distributed via Phase 3's standard JAR package convention and selected via `cblang.toml` `[profile.zos]`.
- **Modern Hybrid Syntax:** Built atop Phase 2's free-format frontend and Phase 3's `REPOSITORY`/`INVOKE`, `cblang.toml`, and copybook machinery—adding concise modern syntax sugar directly over the Phase 3 interop and runtime AST.
- **Complex ODO & Extended `INDEXED` Keys:** Phase 4 extends Phase 3's Simple ODO and standard `DISPLAY`/alphanumeric `INDEXED` key boundaries to support variable-offset Complex ODO layouts and typed/binary/signed/scaled `INDEXED` key collation.

## 11. Actual Delivery & Post-Implementation Hardening

- **Milestone Delivery (PR #11):** All Milestones 3.1–3.5 were delivered as specified: `:cblang-runtime`, `cblang.toml` configuration and profiles, `COPY`/`REPLACE` copybooks and multi-file builds, enterprise COBOL language completion and batch ergonomics, Java interoperability (`REPOSITORY`/`INVOKE`, `--package`, `-cp`, standard JAR package model), and unified `SEQUENTIAL`/`RELATIVE`/`INDEXED` File I/O behind `CblFileBackend`.
- **Post-Phase Review Hardening & Decomposition (PRs #16, #17):**
  - Resolved all confirmed bugs and architectural findings cataloged in [docs/phase-3-review.md](phase-3-review.md).
  - Decomposed compiler and runtime monoliths into focused helpers: `Parser` (`ExpressionConditionParser`, `ControlFlowFileIoParser`, `StatementParser`), `SemanticAnalyzer` (`DataDivisionValidator`, `FileInteropAnalyzer`, `ProcedureStatementAnalyzer`), `JavaCodeGenerator` (`ControlFlowExprEmitter`, `MoveArithmeticEmitter`, `FileIoInteropEmitter`, `StringTableEmitter`), and `LocalFileBackend` (`LocalSequentialHandle`, `LocalLineSequentialHandle`, `LocalRelativeHandle`, `LocalIndexedHandle`, `OptionalEmptyHandle`), plus `ClassFileInspector` for lazy class-header rebuild checks.
  - Hardened runtime and Phase 4 readiness seams: journaled and interprocess-locked `LocalIndexedHandle`, CBLR v2 `LocalRelativeHandle`, exact fixed-point `COMPUTE` division and integral exponentiation (up to 2,048 significant digits and `0 ** 0` `ON SIZE ERROR` handling), shared run-unit `returnCode()` and `console()` on `CblRuntimeContext`, stackless `CblControlFlowSignal` hierarchy, `CblFileBackend.open(..., rawTarget, ddName, context)`, and `CblAdvancing` carriage-control support.
- **Testbed Reorganization & Spec Conformance Suite (PR #19):** Reorganized opaque-box CLI E2E suites by domain (`CliWorkflowE2eTest`, `CopybookE2eTest`, `FileIoE2eTest`, `JavaInteropE2eTest`, `RealWorldScenariosE2eTest`), added `CobolTestHarness`, `CodegenHardeningTest`, and a 9-suite `@Tag("spec")` COBOL Language Specification conformance suite (`./gradlew cobolSpecTest`), and resolved Qodana warnings.
- **Companion Showcase (`COBOL-Kid/CBLang-site`):** Synced through Phase 3 with updated examples, generated Java excerpts, and real terminal outputs.
