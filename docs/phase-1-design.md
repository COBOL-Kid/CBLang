# CBLang — Phase 1 Design Specification

> **Status:** Implemented (PR #2) — Historical Phase 1 baseline.

This document records the agreed architectural and language decisions for **Phase 1 (MVP Transpiler & Runner)** before implementation begins.

## 1. Tech Stack & Build Configuration

- **Language:** Java 21 (using `record` types, `sealed interface`s, and pattern-matching `switch` for AST nodes and code generation).
- **Build Tool:** Gradle with Kotlin DSL (`build.gradle.kts`) and Gradle wrapper (`./gradlew`).
- **Dependencies:**
  - **Runtime:** Zero external dependencies (standard JDK 21 only, hand-written CLI argument parser).
  - **Test:** JUnit 5.
- **Root Package:** `dev.cblang`

### Planned Package Layout

```text
src/main/java/dev/cblang/
├── cli/          # Entrypoint and command dispatch (`build`, `run`)
├── diagnostic/   # Diagnostic model (ERROR/WARNING, file, line, column)
├── frontend/     # Fixed-format preprocessor, lexer, and tokens
├── ast/          # Typed AST nodes (divisions, data items, statements, expressions)
├── parser/       # Hand-written recursive descent parser
├── semantic/     # Symbol resolution, type checking, PIC/USAGE validation
├── codegen/      # Standalone Java source emitter
└── compiler/     # In-process javax.tools.JavaCompiler + child JVM runner
```

## 2. Source Format (Classic Fixed-Format)

Phase 1 implements **classic 80-column fixed-format COBOL** from day one via a dedicated preprocessing pass prior to lexing (keeping a clean boundary so free-format support can be added later without modifying the parser):

| Columns | Area | Phase 1 Behavior |
| :--- | :--- | :--- |
| `1–6` | Sequence Number | Ignored |
| `7` | Indicator | `*` or `/` comment line (ignored); `-` continuation line; `D` debug line (ignored); space normal |
| `8–11` | Area A | Expected start column for divisions, sections, paragraphs, and `01`/`77` level numbers |
| `12–72` | Area B | Expected start column for statements and subordinate clauses |
| `73+` | Identification | Ignored |

- **Area A / Area B enforcement:** Violations emit **warnings** (to `stderr` with file, line, and 1-based source column) rather than hard errors.
- **Column preservation:** Tokens retain their original source line and column numbers so diagnostics point accurately to the user's `.cbl` file.

## 3. Compiler Pipeline

```text
.cbl Source
   │
   ▼
Fixed-Format Preprocessor   (strips cols 1–6 & 73+, handles col 7, preserves source positions)
   │
   ▼
Hand-Written Lexer          (case-insensitive keywords, hyphenated identifiers, literals, periods)
   │
   ▼
Recursive Descent Parser    (produces typed AST + collects syntax/Area A/B diagnostics)
   │
   ▼
Semantic Analyzer           (symbol table, PIC/USAGE validation, type/reference checks)
   │
   ▼
Java Code Generator         (emits 100% standalone <ClassName>.java)
   │
   ▼
Compiler & Runner           (javax.tools.JavaCompiler -> temp dir -> child `java` process)
```

## 4. Data Model, `PIC`, and `USAGE` Mapping

Every data item node in the AST records full COBOL metadata:
- Level number (`01`, `77`)
- Original COBOL name
- `PIC` / `PICTURE` metadata: category (alphanumeric `X`, alphabetic `A`, numeric `9`), signedness (`S`), integer digit count, fractional digit count (`V`)
- `USAGE` clause: `DISPLAY` (default), `COMP` / `COMP-4` / `BINARY`, `COMP-3` / `PACKED-DECIMAL`, `COMP-1`, `COMP-2`
- Optional initial `VALUE` (literal or figurative constant)

Preserving `USAGE` as first-class metadata in Phase 1 keeps the AST ready for packed-decimal byte layouts, `REDEFINES`, and z/OS dataset serialization in later phases without redesign.

### Standalone Java Type Mapping

| COBOL Data Definition | Generated Java Type | Notes |
| :--- | :--- | :--- |
| `PIC X(...)`, `PIC A(...)` | `String` | Fixed-width right-padded with spaces / truncated on the right |
| `PIC [S]9(...)` (`DISPLAY`, `COMP`, `COMP-4`, `BINARY`), ≤ 18 digits, no `V` | `long` | Idiomatic Java integers; left-truncated to `PIC` width |
| `PIC [S]9(...)` with `V` (fractional digits) or > 18 digits | `BigDecimal` | Exact fixed-point scale enforcement |
| `USAGE COMP-3` / `PACKED-DECIMAL` | `BigDecimal` | Exact decimal arithmetic; raw packed-decimal byte encoding deferred to Phase 2/3 |
| `USAGE COMP-1` | `float` | Single-precision floating point |
| `USAGE COMP-2` | `double` | Double-precision floating point |

## 5. Generated Java Structure & Semantics

Generated `.java` files must be **100% standalone** using standard JDK classes only — anyone can compile and run the emitted file directly with `javac HelloWorld.java && java HelloWorld` without a CBLang runtime jar on the classpath.

- **Class naming:** `PROGRAM-ID` converted to PascalCase (e.g., `HELLO-WORLD` → `HelloWorld`).
- **Field naming:** `WORKING-STORAGE` items converted to camelCase instance fields (e.g., `WS-TOTAL-AMT` → `wsTotalAmt`).
- **Entrypoint structure:** Business logic lives in an instance `run()` method called from `public static void main(String[] args)` (avoids static state leaks and makes generated classes easy to instantiate from Java or tests).
- **COBOL fixed-width semantics:** Small `private static` helper methods are emitted inside the generated class only when needed to enforce:
  - `PIC X(n)` / `PIC A(n)` right space-padding and right truncation on `MOVE` / initialization
  - Numeric `PIC 9(n)` left truncation and `BigDecimal` scale enforcement
  - Zero-padded numeric formatting for `DISPLAY`

## 6. Phase 1 COBOL Language Subset

### Program Structure
- `IDENTIFICATION DIVISION.` + `PROGRAM-ID. <name>.`
- Optional `ENVIRONMENT DIVISION.` (accepted cleanly if present)
- Optional `DATA DIVISION.` + `WORKING-STORAGE SECTION.`
- `PROCEDURE DIVISION.`

### Data Definitions (`WORKING-STORAGE SECTION`)
- `01` and `77` elementary items
- `PIC` / `PICTURE` (optional `IS`) supporting both repeated (`999`, `XXX`, `S999V99`) and parenthesized (`9(3)`, `X(20)`, `S9(5)V9(2)`) notation
- `USAGE` (optional `IS`): `DISPLAY`, `COMP`, `COMP-1`, `COMP-2`, `COMP-3`, `COMP-4`, `BINARY`, `PACKED-DECIMAL`
- `VALUE` (optional `IS`) with numeric/string literals and figurative constants (`SPACE`/`SPACES`, `ZERO`/`ZEROS`/`ZEROES`)

### Procedure Statements
- `DISPLAY <operand>... [WITH NO ADVANCING]` (concatenates operands directly without extra spaces, matching classic COBOL)
- `MOVE <source> TO <target>...`
- Arithmetic:
  - `ADD <a...> TO <b...>` and `ADD <a...> [TO <b>] GIVING <c...>`
  - `SUBTRACT <a...> FROM <b...>` and `SUBTRACT <a...> FROM <b> GIVING <c...>`
  - `MULTIPLY <a> BY <b...>` and `MULTIPLY <a> BY <b> GIVING <c...>`
  - `DIVIDE <a> INTO <b...>` and `DIVIDE <a> INTO|BY <b> GIVING <c...> [REMAINDER <d>]`
  - `COMPUTE <target...> = <expr>` supporting `+`, `-`, `*`, `/`, `**`, unary `+`/`-`, and parentheses
- Conditionals:
  - `IF <condition> [THEN] <stmts> [ELSE <stmts>] END-IF`
  - Classic period-terminated `IF` (a `.` closes open `IF` blocks in the sentence)
  - Symbolic (`=`, `>`, `<`, `>=`, `<=`) and English (`EQUAL [TO]`, `GREATER [THAN]`, `LESS [THAN]`, `GREATER [THAN] OR EQUAL [TO]`, `LESS [THAN] OR EQUAL [TO]`) relational operators, plus `NOT`, `AND`, `OR`, and parenthesized conditions
- `STOP RUN`

## 7. CLI Specification

```bash
# Transpile a COBOL file and emit <ClassName>.java
cblang build <file.cbl> [-o <output-dir>]

# Transpile, compile into a temporary directory, and execute
cblang run <file.cbl>
```

- **`build`:** Writes `<ClassName>.java` into the current directory by default (or `<output-dir>` if `-o` is provided).
- **`run`:** Transpiles in memory, compiles using `javax.tools.JavaCompiler` into a temporary directory, executes in a child `java` process (so `STOP RUN` and `stdin`/`stdout`/`stderr` behave cleanly), and cleans up temporary files on exit.
- **Diagnostics:** Warnings (e.g., Area A/B placement) print to `stderr` without aborting execution. Lex, parse, semantic, or Java compilation errors print to `stderr` and exit with a non-zero status code.

## 8. Testing Strategy

- **Unit tests:** Fixed-format preprocessor (columns, indicators, continuations, Area A/B warnings), lexer, parser/AST, semantic validation, and Java code generation.
- **End-to-end tests:** Transpile `.cbl` fixtures → compile generated `.java` → execute and assert exact stdout and exit code, covering `DISPLAY`, `MOVE`, fixed-width truncation/padding, `COMP`/`COMP-3`/decimal arithmetic, `COMPUTE`, and `IF`/`ELSE` (both `END-IF` and period-terminated).

## 9. Explicitly Deferred Beyond Phase 1

- Group items / hierarchical records, `REDEFINES`, `OCCURS` tables, and level-88 condition names (Phase 2)
- Raw `COMP-3` packed-decimal binary byte serialization and z/OS EBCDIC/dataset concerns (Phase 2/3)
- `PERFORM`, paragraphs, sections, and `GO TO` (Phase 2)
- `ROUNDED` and `ON SIZE ERROR` arithmetic clauses (Phase 2)
- File I/O (`FILE SECTION`, `OPEN`/`READ`/`WRITE`/`CLOSE`) (Phase 2)
- Free-format COBOL mode and modern hybrid syntax extensions (Phase 2/3)

## 10. Actual Delivery & Post-Phase Evolution

- **Delivered Scope (PR #2):** All Phase 1 scoped features—the classic 80-column fixed-format preprocessor, Area A/B warnings, lexer, recursive descent parser, semantic analyzer, Java 21 code generator, in-process `javax.tools.JavaCompiler` + child JVM runner, `build`/`run` CLI, and the full Phase 1 data and procedure subset—were implemented as specified.
- **Build & Tooling Evolution:** JUnit 5 was upgraded to JUnit Jupiter 6.1.3 and Gradle to 9.9.4. Spotless (Google Java Format 2.0.0), JetBrains Qodana JVM (`qodana.yaml`), and public-release docs/CI (`LICENSE`, `SECURITY.md`, `CONTRIBUTING.md`, GitHub Actions) were added in PRs #3–#6 and #15.
- **Architectural Evolution:** The standalone zero-jar output constraint in Sections 3 and 5 was maintained through Phase 2 and intentionally retired in Phase 3 in favor of the pure-JDK `:cblang-runtime` module (`cblang-runtime.jar`).
- **Testing Evolution:** Early fixtures and opaque-box CLI E2E suites were later reorganized by domain (`src/e2eTest/`) alongside a 9-suite `@Tag("spec")` COBOL specification conformance suite (`./gradlew cobolSpecTest`) in PR #19.
