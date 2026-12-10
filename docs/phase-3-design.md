# CBLang — Phase 3 Design Specification

> **Status:** Planning draft (pre-implementation).

This document records the planned architecture, scope, and design decisions for **Phase 3 (Enterprise COBOL & Java Interoperability)**, building on [docs/phase-1-design.md](phase-1-design.md) and [docs/phase-2-design.md](phase-2-design.md) while preserving 100% Phase 1 and Phase 2 backward compatibility.

## 1. Scope & Explicitly Deferred to Phase 4

### In Scope (Phase 3)
1. **Copybooks & Multi-File Builds:** `COPY` and `REPLACE` preprocessing (`OF`/`IN` library qualifiers, `REPLACING`), `-I` / `--copybook-path` search paths, multi-file include-stack spans, and multi-file builds via `cblang build` / `cblang run`.
2. **Subprograms & Modular Linkage:** `CALL`, `CANCEL`, `EXIT PROGRAM` / `GOBACK`, `PROCEDURE DIVISION USING` / `RETURNING`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `RETURN-CODE`, and `BY REFERENCE` / `BY CONTENT` / `BY VALUE` parameter semantics.
3. **Enterprise COBOL Language Completion:**
   - Numeric-edited and alphanumeric-edited `PIC` masks (`Z`, `$`, `,`, `.`, `+`, `-`, `*`, `B`, `0`, `/`, `CR`, `DB`, etc.)
   - `STRING`, `UNSTRING`, `INSPECT`, reference modification (`item(start:length)`), and core intrinsic `FUNCTION` calls
   - `MOVE CORRESPONDING` / `ADD CORRESPONDING` / `SUBTRACT CORRESPONDING`
   - `SEARCH` and `SEARCH ALL` with `OCCURS ... ASCENDING|DESCENDING KEY IS`
   - Remaining classic figurative constants (`HIGH-VALUE(S)`, `LOW-VALUE(S)`, `QUOTE(S)`, `ALL`), class/sign conditions (`IS NUMERIC`, `IS ALPHABETIC`, `IS POSITIVE`/`NEGATIVE`/`ZERO`), abbreviated combined conditions, `JUSTIFIED RIGHT`, `BLANK WHEN ZERO`, `COMP-5`, `USAGE INDEX`, and `IDENTIFICATION DIVISION` metadata paragraphs / `END PROGRAM`
4. **Bidirectional Java Library Interoperability & Packaging:** Opt-in `--package` and `-cp` / `--classpath`, calling Java APIs from CBLang with compile-time classpath type checking, and typed public Java entrypoints / record views for calling CBLang programs from Java.
5. **Extended File I/O & Pluggable Runtime:** `ORGANIZATION IS RELATIVE` (RRDS) and `ORGANIZATION IS INDEXED` (KSDS) VSAM-style file organizations, `ACCESS MODE SEQUENTIAL | RANDOM | DYNAMIC`, `START`, `DELETE`, `READ NEXT|PREVIOUS`, `[NOT] INVALID KEY`, variable-length sequential records (`RECORD IS VARYING`), and `SELECT OPTIONAL` (status `05`), backed by an optional lightweight `cblang-runtime` module.

### Explicitly Deferred to Phase 4 (Modern Hybrid Syntax & z/OS Integration)
- **Modern Hybrid Syntax:** Ergonomic CBLang syntax extensions layered cleanly alongside classic fixed-format and free-format COBOL compatibility.
- **Runtime EBCDIC & Collating Semantics:** Runtime EBCDIC character encoding (`IBM-037` / `IBM-1047`), EBCDIC zoned decimal representation (`0xF0`–`0xF9` digits with `0xC`/`0xD` sign zones), and `SPECIAL-NAMES` (`ALPHABET`, `PROGRAM COLLATING SEQUENCE`).
- **z/OS Dataset & Platform Integration:** JZOS (`ZFile`, QSAM, PDS, VSAM) dataset adapters implementing `cblang-runtime`'s `CblFileBackend` SPI, HFP `COMP-1`/`COMP-2` binary interchange considerations, and z/OS execution ergonomics.
- **Additional Mainframe Subsystems:** `SORT` / `MERGE` (`SD`), `DECLARATIVES` / `USE`, level `66` `RENAMES`, `SYNCHRONIZED` / `GLOBAL` / `EXTERNAL`, `POINTER` / `ADDRESS OF`, `NEXT SENTENCE`, `REPORT WRITER` / `SCREEN SECTION`, and `EXEC SQL` / `EXEC CICS` preprocessors.

## 2. Standalone-by-Default + Optional `cblang-runtime` Architecture

Phases 1 and 2 guarantee 100% standalone, unnamed-package Java 21 source output with zero external runtime dependencies. Phase 3 preserves that guarantee for simple programs while isolating heavyweight stateful subsystems into an optional, zero-third-party-dependency runtime library:

- **Standalone Mode (Default):** Phase 1, Phase 2, and lightweight Phase 3 programs (`COPY`/`REPLACE`, edited `PIC` masks, `STRING`/`UNSTRING`/`INSPECT`, reference modification, `CORRESPONDING`, `SEARCH`, intrinsic `FUNCTION`s, and static co-compiled `CALL`) continue to emit **100% standalone** Java 21 source using on-demand `private static` helpers and zero runtime jar dependencies (unnamed package by default).
- **Runtime-Backed Mode (Opt-In / Heavy Features):** Introduce a lightweight Gradle subproject/module `cblang-runtime` (`dev.cblang.runtime`, pure JDK 21, zero third-party dependencies). Codegen imports `dev.cblang.runtime.*` automatically only when a program uses heavy stateful subsystems:
  - `RELATIVE` or `INDEXED` (VSAM-style) file organizations
  - Dynamic `CALL` program resolution and `CANCEL` lifecycle registry
  - Phase 4 EBCDIC / z/OS JZOS dataset backends
- **CLI & Build Behavior:**
  - `cblang run` automatically includes `cblang-runtime` on the `javac` and child `java` classpath whenever the emitted program requires it.
  - `cblang build` emits clean imports against `dev.cblang.runtime.*` and reports the runtime requirement when needed. Passing `--standalone` enforces strict zero-runtime output by failing fast with a clear diagnostic if the program relies on `cblang-runtime` features.
- **Identifier-Shadowing Safety:** Extend `NamingUtil` type-shadowing guards to protect imported `dev.cblang.runtime.*` simple class names alongside `JDK_SHADOWED_TYPES`, ensuring user `PROGRAM-ID`s and data items never shadow runtime types.

## 3. Updated Compiler Pipeline

```text
.cbl Source(s) + Copybooks + CLI Options (--format, -I, --package, -cp, --standalone)
   │
   ▼
Copybook Expander & Source Preprocessor  (COPY/REPLACE, -I search, include-stack spans, FIXED/FREE)
   │
   ▼
Hand-Written Lexer & Parser              (typed AST, LINKAGE/LOCAL-STORAGE, Area A/B warnings on fixed lines)
   │
   ▼
Semantic Analyzer & Classpath Resolver   (hierarchical symbols, LINKAGE bindings, CALL & Java type checks)
   │
   ▼
Java Code Generator                      (standalone on-demand helpers by default; cblang-runtime when needed; --package)
   │
   ▼
Multi-Unit JavaSourceCompiler & Runner   (multi-file javac, optional -cp + cblang-runtime, -- <program-args>)
```

## 4. Copybook Preprocessing (`COPY` / `REPLACE`)

- **Search Order:** Resolve `COPY <name> [OF|IN <lib>]` deterministically in the following order:
  1. Explicit `-I <dir>` / `--copybook-path <dir>` paths in CLI order (plus `<dir>/<lib>` when `OF`/`IN` is specified)
  2. Environment fallback (e.g., `CBLANG_COPYBOOK_PATH` or `SYSLIB`)
  3. Directory of the including source file
  - Candidate extension probe order per directory: `<name>`, `<name>.cpy`, `<name>.cbl`, `<name>.cob` (case-insensitive fallback on case-sensitive filesystems when needed).
- **`REPLACING` & Top-Level `REPLACE`:** Support `COPY ... REPLACING ==pseudo-text== BY ==pseudo-text==` as well as identifier/literal/word replacements, and standalone `REPLACE ==old== BY ==new==` / `REPLACE OFF`.
- **Source Format Compatibility:** Preserve `SourceFormat` (`FIXED` / `FREE`) across copybook boundaries cleanly, honoring `>>SOURCE FORMAT` toggles inside copybooks without leaking unintended format changes back into the parent stream unless explicit.
- **Diagnostics & Cycle Detection:** Detect circular `COPY` graphs immediately with a clear include-chain error. Source positions retain a full include stack (`<copybook>:<line>:<col> (included from <parent>:<line>:<col>)`) so Area A/B warnings and semantic errors remain actionable.

## 5. Subprograms, `LINKAGE SECTION`, `LOCAL-STORAGE`, and `CALL`

- **Storage Lifetimes:**
  - `WORKING-STORAGE SECTION`: Instance-scoped state initialized once per program instance and preserved across repeated `CALL`s until `CANCEL`.
  - `LOCAL-STORAGE SECTION`: Re-initialized fresh on every subprogram invocation.
  - `LINKAGE SECTION`: Parameter view items not allocated in `_cblInitBuffers()`; bound at call time to caller-provided buffer slices or value wrappers.
- **Parameter Passing & Phase 2 Plain-Field Bridging:**
  - Support `BY REFERENCE` (default), `BY CONTENT` (callee receives an isolated copy), and `BY VALUE`.
  - **Phase 2 Plain-Field Edge Case:** In Phase 2, standalone elementary `01`/`77` items are emitted as plain Java fields (`long`, `BigDecimal`, `String`, `float`, `double`) rather than `byte[]`-backed items. When such an item is passed `BY REFERENCE` in Phase 3, the compiler either promotes that item to `byte[]` buffer storage (when statically known as a `BY REFERENCE` argument) or emits a clean slice/write-back wrapper so callee mutations propagate accurately back to the caller.
- **Static vs. Dynamic `CALL`:**
  - **Static (`CALL "SUBPROG"` with co-compiled or classpath-known target):** Direct typed invocation on a cached subprogram instance (`call(byte[] arg, ...)`), remaining 100% standalone when `cblang-runtime` is not otherwise required.
  - **Dynamic (`CALL WS-PROG-NAME`):** Resolved and cached through `cblang-runtime`'s subprogram registry, respecting `CANCEL` to reset `WORKING-STORAGE` state, and routing resolution failures to `[NOT] ON EXCEPTION` / `[NOT] ON OVERFLOW`.
- **Subprogram Exit & Control Flow Integration:**
  - `EXIT PROGRAM` returns from a called subprogram (and acts as a no-op when executed in the main run unit, per COBOL rules), while `GOBACK` returns from a subprogram or terminates the main run unit.
  - Maintain the special `RETURN-CODE` register across `CALL` / `RETURNING` boundaries.
  - Integrate cleanly with Phase 2's adaptive 3-mode code generation (`FLAT`, `STRUCTURED`, `DISPATCHER`) so `EXIT PROGRAM` / `GOBACK` unwind cleanly in all modes.

## 6. Enterprise COBOL Language Completion

- **Numeric-Edited & Alphanumeric-Edited `PIC` Masks:**
  - Extend `PicClause` and `DataCategory` with `NUMERIC_EDITED` and `ALPHANUMERIC_EDITED` descriptors covering `Z`, `*`, `$` (fixed and floating), `,`, `.`, `+`, `-`, `CR`, `DB`, `B`, `0`, `/`, and `P`.
  - Support formatted `MOVE`/`DISPLAY` output and numeric-edited de-editing when moving edited items back into numeric targets.
- **String Manipulation & Reference Modification:**
  - `STRING ... DELIMITED BY [SIZE | <delim>] INTO <target> [WITH POINTER <ptr>] [ON OVERFLOW / NOT ON OVERFLOW] [END-STRING]`.
  - `UNSTRING ... [DELIMITED BY [ALL] <delim> [OR ...]] INTO <target> [DELIMITER IN ...] [COUNT IN ...] [WITH POINTER ...] [TALLYING IN ...] [ON OVERFLOW / NOT ON OVERFLOW] [END-UNSTRING]`.
  - `INSPECT` (`TALLYING`, `REPLACING`, `TALLYING ... REPLACING`, `CONVERTING`, with `LEADING`/`FIRST`/`ALL`/`CHARACTERS` and `BEFORE`/`AFTER INITIAL`).
  - 1-based COBOL reference modification `item(start[:length])` for both reads and writes with runtime bounds validation.
- **`CORRESPONDING` & Table Search:**
  - Compile-time matching of identically named subordinate elementary items for `MOVE CORRESPONDING`, `ADD CORRESPONDING`, and `SUBTRACT CORRESPONDING`.
  - `OCCURS ... ASCENDING|DESCENDING KEY IS <key>...` metadata plus linear `SEARCH` (with `AT END` and `WHEN` branches) and binary `SEARCH ALL`.
- **Intrinsic Functions, Conditions & Data Clauses:**
  - Core intrinsic `FUNCTION`s (e.g., `LENGTH`, `TRIM`, `UPPER-CASE`, `LOWER-CASE`, `NUMVAL`, `NUMVAL-C`, `CURRENT-DATE`, `INTEGER`, `MOD`, `MAX`, `MIN`, `REVERSE`).
  - Remaining figurative constants (`HIGH-VALUE`/`HIGH-VALUES`, `LOW-VALUE`/`LOW-VALUES`, `QUOTE`/`QUOTES`, `ALL <literal>`), class conditions (`IS [NOT] NUMERIC`, `IS [NOT] ALPHABETIC[-LOWER|-UPPER]`), sign conditions (`IS [NOT] POSITIVE|NEGATIVE|ZERO`), and abbreviated combined relation conditions (`IF A = 1 OR 2`).
  - `JUSTIFIED RIGHT`, `BLANK WHEN ZERO`, native/two's-complement `COMP-5`, `USAGE INDEX`, and `IDENTIFICATION DIVISION` metadata paragraphs (`AUTHOR`, `DATE-WRITTEN`, etc.) plus `END PROGRAM <id>.`.

## 7. Java Library Interoperability & Packaging

- **Opt-In Java Packaging & Classpath:**
  - Keep unnamed-package output as the default for standalone CLI compatibility.
  - Add `--package <java.pkg>` so generated classes can be placed in a named package and cleanly imported by standard Java code (resolving the Java constraint that named-package code cannot import unnamed-package classes).
  - Add `-cp` / `--classpath <paths>` to both `cblang build` and `cblang run`, lifting `JavaSourceCompiler`'s empty `CLASS_PATH` and `ProgramRunner`'s `CLASSPATH`-stripping behavior only when `-cp` or `cblang-runtime` is active.
- **Calling CBLang from Java:**
  - Generate typed `public` invocation methods on the transpiled class alongside `run()` / `main()`, plus clean Java record/view accessors for `LINKAGE SECTION` and `WORKING-STORAGE` `01` structures so Java callers do not have to manipulate raw `byte[]` offsets manually.
- **Calling Java from CBLang:**
  - Perform compile-time signature resolution and type checking against `-cp` and JDK classes during semantic analysis, mapping checked/runtime Java exceptions cleanly to `ON EXCEPTION` when requested.
  - Marshal types predictably between COBOL data items and Java types (`String`, `long`, `double`, `BigDecimal`, `byte[]`).
  - *Open design choice to lock down at the start of Milestone 3.4:* choose the exact COBOL surface syntax for Java calls (standard OO COBOL `REPOSITORY` + `INVOKE`, an extended `CALL "java:..."` bridge, or a modern CBLang interop syntax form).

## 8. Extended File I/O (`RELATIVE` & `INDEXED`) & Pluggable Backend SPI

- **File Organizations & Access Modes:**
  - Extend `SELECT` / `FILE-CONTROL` to support `ORGANIZATION IS RELATIVE` (RRDS) and `ORGANIZATION IS INDEXED` (KSDS), with `ACCESS MODE IS SEQUENTIAL | RANDOM | DYNAMIC`.
  - Support `RELATIVE KEY IS <ws-int>`, `RECORD KEY IS <rec-key>`, and `ALTERNATE RECORD KEY IS <alt-key> [WITH DUPLICATES]`.
  - Support `START` (`EQUAL`, `GREATER`, `NOT LESS`, `GREATER OR EQUAL`), `DELETE`, `READ ... NEXT|PREVIOUS RECORD`, `WRITE` / `REWRITE` with `[NOT] INVALID KEY`, variable-length sequential records (`RECORD IS VARYING IN SIZE ... DEPENDING ON`), and `SELECT OPTIONAL` (status `05` on `OPEN INPUT` when missing).
  - Support the full standard 2-character `FILE STATUS` table (`00`, `02`, `05`, `10`, `21`, `22`, `23`, `24`, `30`, `35`, `41`–`49`).
- **Pluggable `CblFileBackend` SPI:**
  - Isolate heavy `RELATIVE` / `INDEXED` storage mechanics behind `dev.cblang.runtime.io.CblFileBackend` in `cblang-runtime`, keeping simple sequential programs on the standalone Phase 2 `_CblFile` path.
  - Ship a pure-JDK 21 local filesystem backend (key-indexed record store with zero external dependencies) while keeping the SPI clean for Phase 4's z/OS JZOS (`ZFile`) dataset backend.

## 9. CLI Evolution & Milestone Delivery Plan

### CLI Evolution (Additive)

```bash
# Transpile one or more COBOL programs (and copybooks) to Java source
cblang build <file.cbl>... [-o <output-dir>] [--free | --fixed | --format <fixed|free>]
                           [-I <copybook-dir>]... [--package <java.pkg>]
                           [-cp <classpath>] [--standalone]

# Transpile, compile, and run the entrypoint program (with optional runtime args)
cblang run <file.cbl>... [--free | --fixed | --format <fixed|free>]
                         [-I <copybook-dir>]... [--package <java.pkg>]
                         [-cp <classpath>] [--standalone] [-- <program-args>...]
```

All Phase 1 and Phase 2 flags and defaults (`fixed` format, unnamed package, standalone single-file output) remain unchanged.

### Milestone Delivery Plan

| Milestone | Scope |
| :--- | :--- |
| **3.1** | `COPY` / `REPLACE` copybook preprocessor, `-I` / `--copybook-path`, include-stack source spans/diagnostics, and multi-file `build` / `run` compilation |
| **3.2** | `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING` / `RETURNING`, `CALL` / `CANCEL` / `EXIT PROGRAM` / `GOBACK`, `RETURN-CODE`, `BY REFERENCE` / `CONTENT` / `VALUE` (including plain-field bridging) |
| **3.3** | Numeric/alphanumeric-edited `PIC` masks, `STRING` / `UNSTRING` / `INSPECT`, reference modification, `CORRESPONDING`, `SEARCH` / `SEARCH ALL` (`KEY IS`), core intrinsic `FUNCTION`s, remaining figuratives, class/sign/abbreviated conditions, `JUSTIFIED`, `BLANK WHEN ZERO`, `COMP-5`, `USAGE INDEX`, `END PROGRAM` |
| **3.4** | Java library interop & packaging: `--package`, `-cp` / `--classpath`, calling Java from CBLang with compile-time classpath checking, and typed public Java entrypoints / record views |
| **3.5** | Optional `cblang-runtime` Gradle module (`CblFileBackend` SPI), `RELATIVE` & `INDEXED` (VSAM-style) file I/O (`START`/`DELETE`/`INVALID KEY`), variable-length sequential records, `SELECT OPTIONAL`, multi-program enterprise Tier-4 E2E fixtures, and docs updates |

## 10. Bridge to Phase 4 (Modern Hybrid Syntax & z/OS Integration)

Phase 3 completes CBLang's classic enterprise COBOL core and JVM interoperability story so **Phase 4** can build directly on clean foundations without major rewrites:

- **Modern Hybrid Syntax:** Built atop Phase 2's free-format frontend and Phase 3's `--package`, copybook, and Java interop machinery.
- **z/OS & EBCDIC Integration:** Built atop Phase 2's `byte[]` record buffer codecs (for EBCDIC `IBM-037` / `IBM-1047` zoned/display representations) and Phase 3's `dev.cblang.runtime.io.CblFileBackend` SPI (for JZOS `ZFile` / QSAM / PDS / VSAM dataset adapters).
