# CBLang — Phase 2 Design Specification

> **Status:** Implemented (PR #9, Milestones 2.1–2.5).

This document records the agreed architectural and language decisions for **Phase 2 (Core COBOL Features & Free-Format Mode)**, building on [docs/phase-1-design.md](phase-1-design.md) while preserving 100% Phase 1 backward compatibility and standalone Java 21 output.

## 1. Scope & Explicitly Deferred Beyond Phase 2

### In Scope (Phase 2)
- **Free-Format Source Mode & Directives:** CLI `--free`/`--fixed`/`--format <fixed|free>`, mid-file `>>SOURCE FORMAT [IS] FREE|FIXED` toggling, `*>` inline comments in both modes, free-format `"-`/`'-` continuations, `&` compile-time string literal concatenation, and Area A/B warning suppression on free-format lines.
- **Arithmetic Clauses, Scope Terminators, `CONTINUE`, and `ACCEPT`:** Per-target `ROUNDED`, `[NOT] [ON] SIZE ERROR`, `END-ADD`/`END-SUBTRACT`/`END-MULTIPLY`/`END-DIVIDE`/`END-COMPUTE`/`END-DISPLAY`, `CONTINUE`, and `ACCEPT` (`stdin` plus `DATE`/`DAY`/`DAY-OF-WEEK`/`TIME`).
- **Hierarchical Data & Record Storage:** Levels `01`–`49`/`77`/`88`, `FILLER` and omitted names, hybrid `byte[]` record buffers with typed codecs (`COMP-3` BCD, IBM-style zoned overpunch + `SIGN`, big-endian binary, IEEE-754 `COMP-1`/`COMP-2`), `REDEFINES`, `OCCURS` (fixed, multi-dimensional, `DEPENDING ON`, `INDEXED BY`), `OF`/`IN` qualification, level-88 condition names + `SET`, and `INITIALIZE`.
- **Procedure Control Flow:** Paragraphs and sections, inline and out-of-line `PERFORM` (`THRU`, `TIMES`, `TEST BEFORE|AFTER UNTIL`, `VARYING` + `AFTER`), `GO TO` (+ `DEPENDING ON`), `EXIT` (`EXIT`, `EXIT PERFORM [CYCLE]`, `EXIT PARAGRAPH`, `EXIT SECTION`), full `EVALUATE` (`ALSO`, `TRUE`/`FALSE`, `ANY`, `THRU`, `WHEN OTHER`, `END-EVALUATE`), and adaptive 3-mode code generation.
- **Sequential File I/O:** `FILE-CONTROL` / `SELECT` / `ASSIGN TO`, `FILE SECTION` / `FD`, `LINE SEQUENTIAL` and fixed-length `SEQUENTIAL` files, `OPEN`/`READ`/`WRITE`/`REWRITE`/`CLOSE`, and standard 2-character `FILE STATUS`.

### Explicitly Deferred Beyond Phase 2
- Numeric-edited and alphanumeric-edited `PIC` masks (`Z`, `$`, `,`, `.`, `+`, `-`, `*`, `B`, `0`, `/`, `CR`, `DB`, etc.) *(Phase 3)*
- `COPY` / `REPLACE` copybook preprocessing and multi-file compilation *(Phase 3)*
- `RETURN-CODE` and single-program `GOBACK` *(Phase 3)*; subprograms and modular linkage (`CALL`, `CANCEL`, `EXIT PROGRAM`, `PROCEDURE DIVISION USING` / `RETURNING`, `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`) *(Phase 4)*
- `STRING`, `UNSTRING`, `INSPECT`, reference modification (`item(start:length)`), and intrinsic `FUNCTION` calls *(Phase 3)*
- `MOVE CORRESPONDING` / `ADD CORRESPONDING` / `SUBTRACT CORRESPONDING` and `SEARCH` / `SEARCH ALL` (with `OCCURS ... KEY IS`) *(Phase 3)*
- `RELATIVE` and `INDEXED` (VSAM) file organizations, `ACCESS MODE RANDOM` / `DYNAMIC`, `START` / `DELETE`, variable-length sequential records (`RECORD IS VARYING`), and `SELECT OPTIONAL` runtime semantics *(Phase 3)*
- Additional classic COBOL clauses and constructs: figurative constants (`HIGH-VALUE(S)`, `LOW-VALUE(S)`, `QUOTE(S)`, `ALL`), class/sign conditions (`IS NUMERIC`, `IS ALPHABETIC`, `IS POSITIVE`/`NEGATIVE`/`ZERO`), abbreviated combined conditions, `JUSTIFIED`, `BLANK WHEN ZERO`, `COMP-5`, `USAGE INDEX`, `IDENTIFICATION DIVISION` metadata paragraphs / `END PROGRAM` *(Phase 3)*; level `66` `RENAMES`, `SYNCHRONIZED`/`GLOBAL`/`EXTERNAL`, `POINTER`, `NEXT SENTENCE`, `SORT`/`MERGE`, `DECLARATIVES`, and `SPECIAL-NAMES` (`CONFIGURATION SECTION` is currently accepted only when empty) *(Phase 4+)*
- Runtime EBCDIC character encoding, EBCDIC collating sequence, and z/OS dataset / JZOS integration *(Phase 4)*

See [docs/phase-3-design.md](phase-3-design.md) for the Phase 3 design specification.

## 2. Source Formats (Fixed & Free Modes)

The default source format remains **classic 80-column fixed-format COBOL** for 100% Phase 1 compatibility. Free-format mode can be activated per file via CLI flags or compiler directives and toggled mid-file.

| Feature | Fixed-Format (`FIXED`, default) | Free-Format (`FREE`) |
| :--- | :--- | :--- |
| Column margins | Cols `1–6` & `73+` ignored; col `7` indicator; cols `8–72` code | Full line from column 1 with no 72/80-column limit |
| Comments | Col `7` `*`/`/`/`D`/`d` AND `*>` inline comments (within cols `8–72`) | `*>` inline comments (full-line or trailing) |
| Area A / Area B warnings | Emitted for tokens on fixed-format lines | Suppressed for tokens on free-format lines |
| String continuations | Col `7` `-` with ANSI COBOL-85 col-72 space padding | Trailing `"-` / `'-` joined to next non-comment line's opening quote (no col-72 padding) |
| `&` string concatenation | Rejected (`Unexpected character '&'`) | Compile-time literal concatenation (`"A" & "B"`, multi-line, mixed quotes) |

### Compiler Directives
- `>>SOURCE FORMAT [IS] FREE` / `>>SOURCE FREE` (case-insensitive) switches subsequent lines to `FREE` mode.
- `>>SOURCE FORMAT [IS] FIXED` / `>>SOURCE FIXED` (case-insensitive) switches subsequent lines to `FIXED` mode.
- In `FIXED` mode, `>>SOURCE ...` is recognized both in columns `1–7` (allowing a file to start at column 1 with `>>SOURCE FORMAT FREE` under the default CLI mode, without misclassifying col-7 `*` comments such as `      *>>SOURCE` or `000100*>>SOURCE`) and in columns `8–72` when column 7 is a space.
- Every preprocessed character carries its `boolean freeFormat` provenance into `Token.freeFormat`, allowing mid-file `FIXED ↔ FREE` toggling with exact per-line Area A/B warning behavior.

## 3. Updated Compiler Pipeline

```text
.cbl Source + CLI SourceFormat (default FIXED)
   │
   ▼
Source Preprocessor        (fixed/free modes, >>SOURCE FORMAT toggling, *> comments, continuations)
   │
   ▼
Hand-Written Lexer         (tokens + freeFormat provenance, free-format & literal concatenation)
   │
   ▼
Recursive Descent Parser   (typed AST, Area A/B warnings on fixed lines only)
   │
   ▼
Semantic Analyzer          (hierarchical symbol table, DataLayoutCalculator, type/clause checks)
   │
   ▼
Java Code Generator        (hybrid plain/byte[] storage, adaptive 3-mode control flow, on-demand helpers)
   │
   ▼
Compiler & Runner          (javax.tools.JavaCompiler -> temp dir -> child `java` process)
```

## 4. Hybrid Data Storage, Hierarchy & Codecs (Milestone 2.3)

### Hybrid Storage Strategy
- **Standalone elementary `01`/`77` items** (no subordinate children, no `OCCURS`, not participating in `REDEFINES`, not under an `FD`) remain plain Java instance fields (`long`, `BigDecimal`, `String`, `float`, `double`), preserving Phase 1 ergonomics and zero-helper minimal output.
- **Record-backed structures** (group hierarchies `01`–`49`, `REDEFINES` clusters, `OCCURS` items, and `FD` records) are backed by flat `byte[]` record buffers sized by `DataLayoutCalculator`, initialized via `_cblInitBuffers()`, and accessed through typed encode/decode helpers.

### Byte-Buffer Codecs
- **Unsigned `USAGE DISPLAY`:** ASCII digits `'0'..'9'`, right-aligned and zero-padded.
- **Signed `USAGE DISPLAY`:** IBM-style zoned decimal overpunch on the trailing byte by default (`'{'`, `'A'..'I'` for `+0..+9`; `'}'`, `'J'..'R'` for `-0..-9`; decoding also accepts unsigned `'0'..'9'` as positive), plus optional `SIGN IS LEADING|TRAILING [SEPARATE [CHARACTER]]`.
- **`COMP-3` / `PACKED-DECIMAL`:** Packed BCD (`floor(digits/2) + 1` bytes, high nibble first, sign nibble `0xC` positive, `0xD` negative, `0xF` unsigned).
- **`COMP` / `COMP-4` / `BINARY`:** Big-endian two's-complement 2 / 4 / 8-byte integers (`1–4` digits → 2 bytes, `5–9` → 4 bytes, `10–18` → 8 bytes).
- **`COMP-1` / `COMP-2`:** Big-endian 4-byte / 8-byte IEEE-754 floating point.

### Additional Data Features
- `FILLER` and omitted data-item names.
- `REDEFINES` overlapping storage within the shared `byte[]` record buffer.
- `OCCURS` fixed tables, multi-dimensional tables, `OCCURS ... DEPENDING ON` (ODO), and `INDEXED BY` index names.
- Qualified references (`item OF group` / `item IN group`) with ambiguity diagnostics.
- Level-88 condition names (single values and `THRU` ranges) with `SET cond-name TO TRUE`, `SET idx TO/UP BY/DOWN BY`, and `INITIALIZE`.

## 5. Arithmetic Clauses, Scope Terminators, `CONTINUE`, and `ACCEPT` (Milestone 2.2)

- **Per-target `ROUNDED`:** Uses `RoundingMode.HALF_UP` across `ADD`, `SUBTRACT`, `MULTIPLY`, `DIVIDE`, and `COMPUTE`. For `DIVIDE ... GIVING Q ROUNDED REMAINDER R`, `R` is computed from the **truncated** quotient before rounding `Q`.
- **`[NOT] [ON] SIZE ERROR`:** Overflow pre-check against target `PIC` capacity plus `ArithmeticException` catch (e.g., division by zero) across all five arithmetic statements; on size error, the target value is preserved and the `ON SIZE ERROR` statements execute.
- **Explicit Scope Terminators:** `END-ADD`, `END-SUBTRACT`, `END-MULTIPLY`, `END-DIVIDE`, `END-COMPUTE`, and `END-DISPLAY`.
- **`CONTINUE`:** No-op statement valid inside conditionals, loops, and error handlers.
- **`ACCEPT`:** Reads a line from `stdin` (via an on-demand `BufferedReader` helper) or populates system date/time values (`DATE [YYYYMMDD]`, `DAY [YYYYDDD]`, `DAY-OF-WEEK`, `TIME`).

## 6. Procedure Control Flow & Adaptive 3-Mode Codegen (Milestone 2.4)

### Language Constructs
- Paragraphs and `SECTION`s in `PROCEDURE DIVISION`.
- Inline and out-of-line `PERFORM` (`THRU`/`THROUGH`, `TIMES`, `WITH TEST BEFORE|AFTER UNTIL`, `VARYING ... FROM ... BY ... UNTIL` + `AFTER`).
- Unconditional `GO TO <para>` and computed `GO TO <p1> ... DEPENDING ON <id>`.
- `EXIT`, `EXIT PERFORM [CYCLE]`, `EXIT PARAGRAPH`, and `EXIT SECTION`.
- Full `EVALUATE` with `ALSO`, `TRUE`/`FALSE`, `ANY`, `THRU`/`THROUGH`, `WHEN OTHER`, and `END-EVALUATE`.

### Adaptive Dual/Tri-Mode Emission
To keep generated Java idiomatic when unstructured jumps are absent while supporting full COBOL `GO TO` semantics when present, `JavaCodeGenerator` selects one of three emission modes per program:

| Mode | Condition | Generated Java Structure |
| :--- | :--- | :--- |
| **Mode 0 (Flat)** | No paragraphs or sections | Straight-line `run()` body (identical to Phase 1) |
| **Mode 1 (Structured)** | Paragraphs/sections present, no `GO TO` | Direct `private void <paraName>()` methods with clean `STOP RUN` unwinding |
| **Mode 2 (Dispatcher)** | `GO TO` present | `private int <paraName>()` methods returning `_NEXT`/`_STOP`/`_EXIT_SEC`/target `pc`, orchestrated by `_cblExec(startPc, endPc)` |

## 7. Sequential File I/O (Milestone 2.5)

- **`ENVIRONMENT DIVISION`:** `INPUT-OUTPUT SECTION.` → `FILE-CONTROL.` → `SELECT <file> ASSIGN TO <target> [ORGANIZATION IS [LINE] SEQUENTIAL] [FILE STATUS IS <ws-status>].`
- **`ASSIGN TO` resolution:**
  1. String literal → file path directly.
  2. `WORKING-STORAGE` data item → runtime string value (trimmed).
  3. Unquoted DD-name `<NAME>` → checks environment variable `DD_<NAME>`, then `<NAME>`, then falls back to literal filename `<NAME>`.
- **`DATA DIVISION`:** `FILE SECTION.` → `FD <file>.` followed by one or more `01` record descriptions sharing the file's `byte[]` record buffer.
- **Statements:** `OPEN INPUT|OUTPUT|EXTEND|I-O`, `READ [INTO] [AT END / NOT AT END] [END-READ]`, `WRITE [FROM] [BEFORE|AFTER ADVANCING] [END-WRITE]`, `REWRITE [FROM] [END-REWRITE]`, and `CLOSE`.
- **Runtime:** Standalone on-demand `private static final class _CblFile`, standard 2-character `FILE STATUS` codes (`00`, `10`, `30`, `35`, `41`, `42`, `43`, `46`, `47`, `48`, `49`), and `try { ... } finally { _cblCloseAll(); }` close hygiene emitted only when files are declared.
- **Syntax Compatibility:** Classic `FD` metadata clauses (`LABEL RECORDS`, `RECORDING MODE`, `BLOCK CONTAINS`, `RECORD CONTAINS`, `RECORD IS VARYING`, `DATA RECORDS`) and `SELECT OPTIONAL` are accepted syntactically for source compatibility, while Phase 2 runtime I/O implements fixed-length `SEQUENTIAL` and `ISO-8859-1` `LINE SEQUENTIAL` files (`ACCESS MODE SEQUENTIAL` only).

## 8. Standalone Java Output Invariant

Generated `<ClassName>.java` files remain **100% standalone**, unnamed-package Java 21 source files with **zero runtime jar** dependencies:
- All Phase 2 runtime helpers (byte codecs, `COMP-3` BCD, IBM zoned decimal, `_CblFile`, `ACCEPT` reader, `_cblExec` dispatcher) are emitted **on demand** as `private static` helpers or nested classes inside `<ClassName>.java`.
- Minimal Phase 1 programs continue to emit **zero extra helpers and zero imports**.

## 9. CLI Specification & Milestone Delivery Plan

### CLI Commands

```bash
# Transpile a COBOL file and emit standalone <ClassName>.java
cblang build <file.cbl> [-o <output-dir>] [--free | --fixed | --format <fixed|free>]

# Transpile in memory, compile into a temporary directory, and execute
cblang run <file.cbl> [--free | --fixed | --format <fixed|free>]
```

- `--free`, `--fixed`, `--format <fixed|free>`, and `--format=<fixed|free>` are supported on both `build` and `run` (default: `fixed`).
- Duplicate or conflicting format flags (e.g., `--free --fixed`) and invalid format values fail cleanly with a usage message on `stderr` and non-zero exit status.

### Milestone Delivery Plan

| Milestone | Scope |
| :--- | :--- |
| **2.1** | `docs/phase-2-design.md`, `SourceFormat`, CLI format flags, `SourcePreprocessor` (`>>SOURCE FORMAT`, `*>` comments, free-format `"-`/`'-` continuations), `Token.freeFormat`, Area A/B suppression on free lines, `&` string concatenation |
| **2.2** | `ROUNDED`, `[NOT] [ON] SIZE ERROR`, `END-*` scope terminators, `CONTINUE`, `ACCEPT`, and stdin runner support |
| **2.3** | Hierarchical data (`01`–`49`/`77`/`88`), `FILLER`, hybrid `byte[]` buffers & codecs, `REDEFINES`, `OCCURS` (+ ODO & `INDEXED BY`), `OF`/`IN` qualification, level-88 + `SET`, `INITIALIZE` |
| **2.4** | Paragraphs/sections, `PERFORM`, `GO TO`, `EXIT`, `EVALUATE`, and adaptive 3-mode codegen |
| **2.5** | `FILE-CONTROL`/`FD`, `LINE SEQUENTIAL` & `SEQUENTIAL` I/O, `_CblFile`, `FILE STATUS`, Phase 2 Tier-4 real-world batch fixture, and `README.md` updates |

## 10. Actual Delivery & Post-Phase Evolution

- **Delivered Scope (PR #9, Milestones 2.1–2.5):** All five milestones were delivered as specified: free-format mode and `>>SOURCE FORMAT` toggling, `ROUNDED`/`SIZE ERROR`/`END-*`/`CONTINUE`/`ACCEPT`, hierarchical `byte[]` record buffers/codecs/`REDEFINES`/`OCCURS`/ODO/level-88/`SET`/`INITIALIZE`, paragraphs/sections/`PERFORM`/`GO TO`/`EXIT`/`EVALUATE` with adaptive 3-mode codegen, and sequential File I/O with `FILE STATUS`.
- **Previously Deferred Items Completed:** All items listed in Section 1 as *(Phase 3)* were subsequently completed in Phase 3 (PR #11) and hardened in PR #16.
- **Architectural Evolution:** Phase 2's standalone zero-jar inline helpers and `_CblFile` (Sections 7 and 8) were migrated into `:cblang-runtime` (`dev.cblang.runtime.*` and the `CblFileBackend` SPI) in Phase 3 Milestone 3.1.
- **Testing Evolution:** The Milestone 2.5 Tier-4 batch fixture and phase-numbered E2E suites were consolidated into domain-organized E2E suites (`RealWorldScenariosE2eTest`, `FileIoE2eTest`, etc. in `src/e2eTest/`) and the `@Tag("spec")` COBOL specification conformance suite in PR #19.
