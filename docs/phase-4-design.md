# CBLang — Phase 4 Design Specification

> **Status:** Implemented.

This document records the agreed architecture, scope, and design decisions for **Phase 4 (Subprograms, Runtime EBCDIC & Advanced Data/Key Semantics)**, building on [docs/phase-1-design.md](phase-1-design.md), [docs/phase-2-design.md](phase-2-design.md), and [docs/phase-3-design.md](phase-3-design.md) while guaranteeing 100% Phase 1–3 COBOL source, CLI, and binary file backward compatibility.

## 1. Scope & Explicitly Deferred to Phase 5+

### In Scope (Phase 4)
1. **Full Subprogram Model & Modular Linkage:**
   - Separate compilation units, batched top-level programs in a single `.cbl` file, and nested programs (`COMMON`, `INITIAL`, `RECURSIVE`, and balanced `END PROGRAM <name>.`).
   - `IS GLOBAL` on containing-program `WORKING-STORAGE` `01` items (recursively global subordinates) and `FD` entries shared across nested descendants.
   - `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, and `PROCEDURE DIVISION [USING ...] [RETURNING ...]`.
   - `CALL` (static literal and dynamic identifier, `BY REFERENCE` / `BY CONTENT` / `BY VALUE`, `OMITTED`, `IF <param> IS [NOT] OMITTED`, `RETURNING` / `GIVING`, `[NOT] ON EXCEPTION` / `ON OVERFLOW`), `CANCEL`, `EXIT PROGRAM`, and full multi-program `GOBACK` vs `STOP RUN` semantics.
   - Selective promotion of standalone `WORKING-STORAGE` `01`/`77` items passed `BY REFERENCE` (or declared `IS GLOBAL`) from `StorageKind.PLAIN` to `StorageKind.BUFFER`, plus a runtime dynamic `CALL` registry (`dev.cblang.runtime.call`) with `META-INF/cblang/programs`, direct `META-INF/services/dev.cblang.runtime.call.CblSubprogramProvider` discovery (`ProviderDiscovery`), and `cblang.toml` `[runtime.programs]`.
2. **Typed Java-Calls-CBLang API:**
   - Whenever a program declares `LINKAGE SECTION` records or `PROCEDURE DIVISION USING` parameters, emit nested `public static final` typed record view classes wrapping `byte[]` slices (with `CblEncoding`-aware getters/setters, nested group views, 1-based indexed accessors, and level-88 boolean helpers).
   - Emit both typed-view/Java-type and raw `CblSlice`/`CblObjectRef`/primitive `call(...)` overloads while preserving Phase 3's `run()`, `getReturnCode()`, `main(String[])`, and `CblRuntimeContext` constructors.
3. **Runtime EBCDIC, Codepages & `SPECIAL-NAMES` Collating Semantics:**
   - Runtime-configurable ("build once, run anywhere") single-byte encoding via `CblRuntimeContext`, `cblang.toml` `[runtime].encoding` (`"ascii"` default, `"ibm-037"`, `"ibm-1047"`), `-Dcblang.encoding` / `CBLANG_ENCODING`, and `cblang run --encoding`.
   - Pure-`java.base` 256-entry bijective `CblEncoding` lookup tables with zero `jdk.charsets` dependency, EBCDIC zoned decimal encoding (`0xF0`–`0xF9`, `0xC0`–`0xC9`/`0xD0`–`0xD9` overpunch, EBCDIC `+` `0x4E` / `-` `0x60` separate signs), and encoding-aware padding/transcoding across runtime codecs, interop, and file I/O.
   - `SOURCE-COMPUTER`, `OBJECT-COMPUTER ... PROGRAM COLLATING SEQUENCE IS <alphabet>`, and `SPECIAL-NAMES` `ALPHABET` (`STANDARD-1`, `STANDARD-2`, `NATIVE`, `EBCDIC`, and custom literal/`THRU`/`ALSO`/ordinal tables).
4. **Full IBM Enterprise COBOL 6.4 Bounded Complex ODO & Extended `INDEXED` File Keys:**
   - Bounded Complex `OCCURS ... DEPENDING ON` covering variably located items/groups, variably located tables, multiple ODO tables within one `01` record, tables (`OCCURS` fixed or ODO) containing a subordinate ODO item, and `INDEXED BY` on variable-length-element tables.
   - Lifting Phase 3's `INDEXED` key-category restrictions to accept all fixed-offset non-repeating non-ODO categories (`GROUP`, `ALPHANUMERIC`, `ALPHABETIC`, edited, `DISPLAY` signed/unsigned/scaled, `COMP`/`COMP-4`/`COMP-5`/`BINARY`, `COMP-3`/`PACKED-DECIMAL`, and `COMP-1`/`COMP-2`), collated strictly by raw unsigned byte order (`Arrays.compareUnsigned`) for 1:1 z/OS VSAM KSDS parity and `CBLI` v2 format compatibility, plus generic/prefix `START` keys via a backward-compatible `CblFileHandle` default overload.

### Explicitly Deferred to Phase 5+
- **Concrete IBM z/OS Modules:** `cblang-zos-jzos` (`CblFileBackend` over JZOS `ZFile`/QSAM/PDS/VSAM plus JZOS utility facades), `cblang-zos-cics` (JCICS adapter package + bundled copybooks), and HFP `COMP-1`/`COMP-2` binary interchange.
- **Modern Hybrid CBLang Syntax:** Concise modern syntax extensions layered alongside classic fixed-format and free-format COBOL compatibility, including ergonomic shorthand lowered over Phase 3's `REPOSITORY`/`INVOKE` interop backend.
- **Additional Mainframe Subsystems:** `SORT` / `MERGE` (`SD`), `DECLARATIVES` / `USE`, level `66` `RENAMES`, `SYNCHRONIZED` / `SYNC`, `EXTERNAL` (data and files), `POINTER` / `ADDRESS OF` / `PROCEDURE-POINTER` / `FUNCTION-POINTER`, `NEXT SENTENCE`, `OCCURS ... TO UNBOUNDED`, `DECIMAL-POINT IS COMMA` / `CURRENCY SIGN` / `CODE-SET` / `SYMBOLIC CHARACTERS`, `REPORT WRITER` / `SCREEN SECTION`, `ENTRY`, and `EXEC SQL` / `EXEC CICS` preprocessors.

## 2. Updated Compiler Pipeline & Multi-Program Compilation Units

Phase 4 generalizes the single-`Program` frontend AST into a multi-program `CompilationUnit` while keeping single-program compilation outputs identical for Phase 1–3 sources:

```text
.cbl Source(s) + Copybooks + cblang.toml + CLI Options (--format, -I, --package, -cp, --profile, --encoding on run)
   │
   ▼
Copybook Expander & Source Preprocessor  (COPY/REPLACE, search paths + JAR copybooks, FIXED/FREE)
   │
   ▼
Hand-Written Lexer & Parser              (CompilationUnit: List<Program> with recursive nestedPrograms,
   │                                      SPECIAL-NAMES/ALPHABET, LINKAGE/LOCAL-STORAGE, CALL/CANCEL/EXIT PROGRAM)
   ▼
Multi-Program Semantic Analyzer          (lexical nesting + COMMON/GLOBAL visibility, Complex ODO OffsetExpr/LengthExpr,
   │                                      BY REFERENCE buffer promotion, extended INDEXED keys, classpath interop)
   ▼
Java Code Generator                      (1 top-level .java per top-level Program; nested static classes;
   │                                      typed LINKAGE view classes + call(...) overloads; CblEncoding/CblCollation)
   ▼
Multi-Unit JavaSourceCompiler & Runner   (javac --release 21 + cblang-runtime.jar + -cp, auto META-INF/cblang/programs,
                                          optional --compile/--jar, --encoding pass-through on run, -- <args>)
```

### Multi-Program Parsing & Output Layout
- **`CompilationUnit`:** Parser returns a `CompilationUnit(List<Program> programs)` where each `Program` carries `programAttributes` (`INITIAL`, `RECURSIVE`, `COMMON`), `specialNames`, `localStorage`, `linkageSection`, `usingClause`, `returningItem`, and recursive `List<Program> nestedPrograms`. Existing single-program `Parser.parse(...)` callers continue to work via a convenience wrapper that enforces a single top-level program.
- **`END PROGRAM <name>.` Balancing Rules:**
  - Optional on a single standalone program with no nested children (preserving Phase 1–3 compatibility).
  - Required to close every nested program and every program preceding another top-level program in a batched `.cbl` file. Mismatched or missing `END PROGRAM` headers fail cleanly with diagnostics pointing to the opening `PROGRAM-ID`.
- **Emitted Java Structure:**
  - Each **top-level** `Program` in a batched `.cbl` file emits its own `<TopLevelClass>.java` (with FQCN collision checking across all top-level programs in the build, case-insensitive).
  - Each **nested** `Program` emits as a `private static final class` inside its enclosing program's Java class, holding a reference to its enclosing parent instance to access `IS GLOBAL` items and `FD`s directly without polluting the external `CALL` registry.
- **Automatic Program Index (`META-INF/cblang/programs`):**
  - `cblang build --compile`, `cblang build --jar`, and `cblang run` (both single-unit and multi-unit) automatically emit `META-INF/cblang/programs` mapping canonical uppercase `PROGRAM-ID` → FQCN for all compiled top-level programs (omitting nested programs, which are scoped lexically to their enclosing compilation unit; sequential `build --compile` runs into the same `-o` directory merge into an existing index).
  - Format: UTF-8 line-oriented `PROGRAM-ID=fully.qualified.ClassName` entries sorted deterministically, ignoring blank lines and unescaped `#` comments (quoted `PROGRAM-ID` keys starting with `#` or `\` are escaped with a leading `\`).

## 3. Subprograms, Modular Linkage & Nested Program Scoping

### 3.1 Program Attributes & Storage Lifecycles
Each compiled subprogram instance lives within a run unit owned by `CblRuntimeContext`:

| Program Attribute | `WORKING-STORAGE` & Open Files | `LOCAL-STORAGE` & `LINKAGE` Bindings | Re-entry / Recursion |
| :--- | :--- | :--- | :--- |
| **Default (neither)** | Allocated once per run unit, cached in `CblRuntimeContext` across calls; open internal files stay open until explicit `CLOSE`, `CANCEL`, or run-unit `STOP RUN`. | Re-initialized (from `VALUE` / defaults) on every invocation; `LINKAGE` bound per call and cleared on exit. | Non-reentrant. Active-stack guard (keyed by both canonical name and instance identity) throws `CblCallException` if called recursively before returning. |
| **`IS INITIAL`** | Fresh instance and `WORKING-STORAGE` initialized on every entry; all internal non-`GLOBAL` open files are closed automatically on exit (normal return, `EXIT PROGRAM`, `GOBACK`, or exception unwind). | Re-initialized on every invocation. | Allowed only after previous activation exits; active-stack recursion throws `CblCallException` (`CANCEL` is a no-op for `INITIAL` programs once exited). |
| **`IS RECURSIVE`** | Shared across concurrent activations of the program within the run unit (cached once in `CblRuntimeContext`). | Allocated in a dedicated per-invocation activation frame (`_Frame` holding `LOCAL-STORAGE` and `LINKAGE` slice/object bindings; `RETURN-CODE` is saved/isolated across separately compiled `CALL`s on `CblRuntimeContext` and dispatcher state is local to `_cblExec`). | Permitted up to JVM stack depth. `CANCEL` while any activation is active on the call stack throws `CblCallException`. |

- **Mutual Exclusion & Syntax:** `IS INITIAL` and `IS RECURSIVE` cannot be specified together on the same `PROGRAM-ID` (compile-time error per IBM Enterprise COBOL 6.4). `PROGRAM-ID. <name>[.] IS {INITIAL|COMMON|RECURSIVE} [PROGRAM].` accepts an optional separator period before `IS`/attributes, and `PROCEDURE DIVISION` may be omitted on nested or data-only programs before `END PROGRAM`, a nested `IDENTIFICATION DIVISION`, or EOF.
- **`COMMON` & Intentional Supersets vs. IBM Enterprise COBOL 6.4:** `COMMON` is permitted only on nested programs immediately contained in another program and rejected on top-level programs. As intentional supersets beyond IBM Enterprise COBOL 6.4, CBLang permits `RECURSIVE` on nested programs, `RECURSIVE` programs containing nested programs, `COMMON RECURSIVE`, `CONFIGURATION SECTION` in nested programs, `BY CONTENT OMITTED` (COBOL 2002/2014), and `START` `<` / `<=` (COBOL 2002/2014).
- **File Cleanup on `STOP RUN`:** `CblRuntimeContext` tracks all cached/active subprogram instances in the run unit so `STOP RUN` closes every open file across the entire call stack and cached registry before exiting.
- **Single-Thread Run-Unit Ownership:** Each `CblRuntimeContext` represents a single-threaded COBOL run unit (`CblProgramRegistry.activeCounts` guards active activations across the context and `returnCode` is shared per context). Batch single-thread workloads share one context naturally, while multi-threaded JVM server / CICS hosts (`cblang-zos-cics`, Liberty) should create one `CblRuntimeContext` per task/thread.

### 3.2 `LINKAGE SECTION`, `PROCEDURE DIVISION USING`/`RETURNING`, and Argument Passing
- **`LINKAGE SECTION` Items:**
  - Accepts `01` and `77` root entries (with subordinate `02`–`49`, `88`, `REDEFINES`, `OCCURS`, and `INDEXED BY`), always backed by a `CblSlice` (`byte[]` + `offset` + `length`) rather than owning storage.
  - `VALUE` clauses on non-level-88 items inside `LINKAGE SECTION` emit a compile-time warning and are ignored (level-88 `VALUE` condition definitions remain fully supported).
- **Zero-Copy `BY REFERENCE` & `CblSlice`:**
  - `CblSlice(byte[] buf, int offset, int length)` binds a `LINKAGE SECTION` `01`/`77` item directly onto the caller's backing buffer slice with zero copying and live aliasing across updates.
  - Standalone `WORKING-STORAGE` `01`/`77` items passed `BY REFERENCE` are selectively promoted from `StorageKind.PLAIN` to `StorageKind.BUFFER` in `DataLayoutCalculator`—extending the pattern used in Phase 3 for `refModTargetKeys` and `rawTransferTargets`—and `IS GLOBAL` level `01` non-object-reference `WORKING-STORAGE` items are promoted to `StorageKind.BUFFER` so nested programs alias them directly; unreferenced standalone non-global items keep clean plain Java fields.
  - `USAGE OBJECT REFERENCE` items passed `BY REFERENCE` use a mutable single-slot holder `CblObjectRef<T>` (with optional runtime `elementType` checking and `narrow(Class<U>)` live-aliasing views; `IS GLOBAL` and `IS RECURSIVE` `WORKING-STORAGE` object references are stored directly in `CblObjectRef<T>` boxes) so callees can reassign the caller's object reference safely without heap pollution.
  - Passing an item whose backing slice is shorter than the callee's fixed `LINKAGE` minimum (`Math.max(item.byteLength(), recordBuffer().byteLength())` to cover wider `01 REDEFINES`) throws `CblLinkageException` on entry (catchable by `CALL ... ON EXCEPTION`).
  - **Bound Slice Enforcement on ODO Expansion:** When a callee expands an ODO counter past a bound `LINKAGE` slice (`<buf>_len`), both alphanumeric and numeric writes and reads clamp or ignore out-of-slice accesses consistently rather than reading or overwriting caller sibling bytes (dynamic `LINKAGE` offset expressions are snapshotted to avoid double evaluation, while fixed non-ODO `LINKAGE` items remain branch-free).
  - **`USAGE INDEX` Restriction (vs. IBM Enterprise COBOL 6.4):** `USAGE INDEX` items are rejected at compile time in `CALL ... USING BY REFERENCE` (unlike IBM Enterprise COBOL 6.4, which permits `USAGE INDEX` `BY REFERENCE`); pass `USAGE INDEX` parameters `BY CONTENT` or `BY VALUE` instead.
- **`BY CONTENT` & `BY VALUE`:**
  - `BY CONTENT` allocates a fresh copy of the sender's bytes (effective length for ODO senders) into a `CblSlice` so mutations inside the callee never affect the caller; figurative constants (`SPACES`, `ZERO`, `HIGH-VALUES`, `LOW-VALUES`, `QUOTES`, `ALL literal`) are passed via `CblArg.Figurative` and expanded to the callee parameter's length, and `BY CONTENT OMITTED` is accepted as an intentional COBOL 2002/2014 superset (IBM Enterprise COBOL 6.4 restricts `OMITTED` to `BY REFERENCE`).
  - `BY VALUE` passes a value copy (matching primitive Java types `long`/`int`/`float`/`double`/`Object` in typed overloads, or copied bytes in raw/record calls) and accepts literals and arithmetic expressions directly where compatible; dynamic `BY REFERENCE` slices are rejected when bound to a `BY VALUE` parameter. As intentional Phase 4 policy extensions vs. IBM Enterprise COBOL 6.4, `PROCEDURE DIVISION USING BY VALUE` accepts non-elementary and ODO groups as copied-byte slices, and non-numeric `BY VALUE` arguments passed to numeric parameters are checked at runtime via `CblLinkageException` (preserving `CALL ... ON EXCEPTION` handling) rather than rejected at compile time.
- **`OMITTED` & Presence Tests:**
  - Callers may pass `OMITTED` for `BY REFERENCE` parameters (and, as a COBOL 2002/2014 superset, `BY CONTENT` parameters; IBM Enterprise COBOL 6.4 allows `OMITTED` only under `BY REFERENCE`), lowered to the singleton `CblArg.OMITTED`.
  - Callees check presence with `IF <param> IS OMITTED` / `IF <param> IS NOT OMITTED` (referencing the `01`/`77` `LINKAGE` parameter name). Reading, testing class (`IS NUMERIC`), or writing an omitted `LINKAGE` item throws `CblLinkageException`.
  - **`BY REFERENCE` Forwarding of `OMITTED` Parameters:** Per IBM Enterprise COBOL 6.4, passing an unsubscripted, non-reference-modified level `01`/`77` omitted `LINKAGE` parameter `BY REFERENCE` (buffer-backed or `OBJECT REFERENCE`) to a downstream `CALL` forwards `CblArg.OMITTED` without dereferencing storage so the downstream callee observes `IS OMITTED`. Passing it `BY CONTENT`, `BY VALUE`, reference-modified, subscripted, or through a subordinate item dereferences it and throws `CblLinkageException`.
  - **`FUNCTION LENGTH` on `OMITTED` ODO `LINKAGE` Groups:** Evaluating `FUNCTION LENGTH` on an `OMITTED` dynamic ODO `LINKAGE` group (whether driven by an internal or external ODO object) fails fast with `CblLinkageException` rather than returning `0`.
  - `BY VALUE` arguments cannot be `OMITTED` (compile-time error).
- **`PROCEDURE DIVISION USING ... [RETURNING <ret>]`:**
  - Every `USING` name must reference a `01` or `77` entry in `LINKAGE SECTION` (no duplicate parameters, no `REDEFINES` root entries).
  - The `RETURNING` item must be a `01` or `77` entry in `LINKAGE SECTION` (non-`REDEFINES`, and must not also appear in `USING`). When the caller omits `RETURNING` / `GIVING`, the runtime allocates a scratch return buffer so the callee executes uniformly without branching on null.
  - `CALL` accepts `RETURNING` and `GIVING` as synonyms, staging buffer-backed return values into a temporary buffer before writing back so `ON EXCEPTION` never mutates caller storage.

### 3.3 `CALL`, `CANCEL`, `EXIT PROGRAM`, `GOBACK`, and `STOP RUN`
- **`CALL` Syntax:**
  ```cobol
  CALL {literal | identifier}
      [USING {[[BY] REFERENCE | [BY] CONTENT | [BY] VALUE] {arg | OMITTED}}...]
      [{RETURNING | GIVING} target]
      [[ON] {EXCEPTION | OVERFLOW} imperative-statement-1]
      [NOT [ON] {EXCEPTION | OVERFLOW} imperative-statement-2]
      [END-CALL]
  ```
  - `ON OVERFLOW` is accepted as the classic synonym for `ON EXCEPTION` (mutual exclusion with `ON EXCEPTION` on the same `CALL`).
  - Dynamic `CALL identifier` (alphanumeric, alphabetic, group, or `USAGE DISPLAY` numeric identifier) trims leading and trailing spaces (and normalizes uppercase when matching the registry key) before resolving at runtime.
  - **Strict `ON EXCEPTION` / `ON OVERFLOW` Isolation (IBM Enterprise COBOL 6.4):** `[NOT] ON EXCEPTION` / `[NOT] ON OVERFLOW` catches **only** call-setup, target-availability, and entry-binding failures (`CblCallException` or `CblLinkageException` with `!isPostEntry()`, e.g., target not found, load/provider/constructor error, non-`RECURSIVE` re-entry guard, invalid `isInitial() && isRecursive()`, arity/type/`OMITTED` mismatch, or short `LINKAGE` slice on entry). Post-entry faults thrown inside an entered callee body—including unguarded inner `CALL` failures, illegal active `CANCEL`, or mid-body omitted-item dereferences—are marked `postEntry` via `markPostEntry()` and propagate past outer `ON EXCEPTION` handlers. Without `ON EXCEPTION`, setup/binding failures also propagate to terminate the caller cleanly.
  - `CblControlFlowSignal` subclasses (`CblStopRun`, `CblExitSection`, `CblExitProgram`) are never swallowed by `CALL ... ON EXCEPTION` or `INVOKE ... ON EXCEPTION`.
- **`EXIT PROGRAM`:**
  - Emits `throw CblExitProgram.INSTANCE` (a stackless subclass of `CblControlFlowSignal`, matching Phase 3's `CblStopRun` and `CblExitSection` design).
  - Caught at the subprogram's invocation boundary to perform a clean return (and close files if `IS INITIAL`).
  - In the top-level main program (when not invoked as a subprogram), `EXIT PROGRAM` is a no-op per IBM Enterprise COBOL 6.4.
- **`GOBACK`:**
  - In a subprogram (called via `CALL` or Java `call(...)`), returns control to the caller (equivalent to `EXIT PROGRAM`, leaving the run unit alive).
  - In the main program (`run()` / `main(String[])`), terminates the run unit with `RETURN-CODE` (equivalent to `STOP RUN`).
  - A program tracks `boolean _cblIsSubprogram` so the same compiled class behaves accurately whether launched via `main()`/`run()` or `CALL`ed as a subprogram.
- **`RETURN-CODE` & `STOP RUN [RETURNING <val>]`:**
  - Per IBM Enterprise COBOL 6.4, `RETURN-CODE` is isolated across separately compiled programs (`CblProgramRegistry` saves the caller's `RETURN-CODE` and resets it to `0` on callee entry; normal `CALL` propagates the callee's `RETURN-CODE` back to the caller, whereas `CALL ... RETURNING` and non-`STOP RUN` exceptions restore the caller's `RETURN-CODE`). Nested programs share their enclosing compilation unit's `RETURN-CODE`.
  - `STOP RUN [RETURNING <val>]` updates `returnCode` on `CblRuntimeContext` (when `RETURNING` is given), closes all open files across all cached and active subprograms in the run unit, and unwinds the entire call stack via `CblStopRun`.
- **`CANCEL {literal | identifier}...`:**
  - Supports multi-target `CANCEL target-1 [target-2 ...]` per IBM Enterprise COBOL 6.4 (each target may be a literal or an alphanumeric, alphabetic, group, or `USAGE DISPLAY` numeric identifier), validating and canceling each target in order.
  - Closes all open files owned by the target cached subprogram instance and removes it from `CblRuntimeContext`'s program cache so the next `CALL` starts with fresh `WORKING-STORAGE`.
  - No-op if the target program has never been called or was already canceled.
  - Throws a `postEntry`-marked `CblCallException` if the target program (or any alias pointing to the same active instance) is currently active on the call stack (never swallowed by an outer `CALL ... ON EXCEPTION`).
  - `CANCEL` targeting a nested program is rejected if it names an enclosing or active ancestor; otherwise resets that nested instance's cached state within the enclosing program.

### 3.4 Nested Programs (`COMMON`, `IS GLOBAL`) & Batched Files
Phase 4 enforces IBM Enterprise COBOL 6.4 lexical containment rules:
- **Scoped `PROGRAM-ID` Uniqueness:** Direct children of the same parent must have distinct names, a nested program cannot share a name with any enclosing ancestor, and a `COMMON` program cannot collide with another visible `COMMON` or sibling in the same scope—while non-overlapping duplicate nested `PROGRAM-ID`s under distinct parent subtrees (e.g., `OUTER -> A -> HELPER` and `OUTER -> B -> HELPER`) are permitted and emit distinct nested classes (`Outer.A.Helper`, `Outer.B.Helper`).
- **Call Visibility:**
  - A program may `CALL` any **direct child** nested program.
  - A program may `CALL` any sibling nested program marked `IS COMMON` that is **not** itself an ancestor of the caller, and any `IS COMMON` program directly contained in an enclosing ancestor (again excluding the caller's own ancestors).
  - Lexical scope always takes precedence over the external `CblProgramRegistry` when resolving a `CALL` literal whose name matches a visible nested program.
  - Calling a name matching a non-`COMMON` sibling or grandchild nested program emits a compile-time warning and resolves externally (matching IBM Enterprise COBOL 6.4, where non-visible nested program names do not block external resolution).
- **`IS GLOBAL` Data & Files:**
  - `IS GLOBAL` is permitted on level `01` `WORKING-STORAGE` items (recursively making all subordinate items and level-88 condition names global) and on `FD` entries within a containing program.
  - `IS GLOBAL` is rejected at compile time on `LINKAGE SECTION` items, `LOCAL-STORAGE SECTION` items, and non-`01` data description entries.
  - Name resolution inside a nested program searches local declarations first, then walks outward through enclosing ancestors checking only `IS GLOBAL` items and `FD`s (preserving local shadowing rules).
  - Nested programs access ancestor `GLOBAL` fields and `CblFile` instances directly through an injected reference to the enclosing program instance.
  - Note: Phase 4 covers `IS GLOBAL` within a nested program hierarchy; cross-compilation-unit `EXTERNAL` data and files remain deferred to Phase 5+.

### 3.5 Dynamic `CALL` Registry & Runtime Discovery (`dev.cblang.runtime.call`)
Phase 4 adds a focused runtime package `dev.cblang.runtime.call` inside pure-JDK `:cblang-runtime`:
- **`CblSubprogram`:** Common runtime interface implemented by every compiled subprogram (`String programId()`, `Object invoke(CblArg[] args, boolean hasReturning)`, plus `default` lifecycle/cleanup methods `isInitial()`, `isRecursive()`, and `closeFiles()`).
- **`CblSubprogramProvider`:** Provider SPI interface discovered via `META-INF/services/dev.cblang.runtime.call.CblSubprogramProvider` (`ProviderDiscovery`), allowing external JAR packages (including future Phase 5+ z/OS adapters) to expose COBOL-callable subprograms programmatically.
- **`CblProgramRegistry`:** Per-`CblRuntimeContext` cache and resolver managing instance lifecycle (`DEFAULT`, `INITIAL`, `RECURSIVE`), canonical `PROGRAM-ID` alias deduplication (sharing run-unit instances, non-`RECURSIVE` active-stack guards, `callDirect`, and `CANCEL` across `[runtime.programs]`/factory/provider aliases), fail-fast `CblCallException` rejection when a `CblSubprogram` reports both `isInitial() && isRecursive()`, `CANCEL` eviction, and run-unit close-all on `STOP RUN`.
- **Value/Signal Types:** `CblArg` (sealed union carrying `Reference(CblSlice)`, `Content(CblSlice)`, `ContentValue(Number)`, `ObjectRef(CblObjectRef<?>)`, primitive `ByLong`/`ByDouble`/`ByFloat`, `ByObject(Object)` (also carrying `BigDecimal`), `Figurative(String, boolean)`, or `OMITTED`), `CblSlice(byte[] buf, int offset, int length)`, `CblObjectRef<T>`, `CblExitProgram extends CblControlFlowSignal`, `CblCallException`, and `CblLinkageException` (both `CblCallException` and `CblLinkageException` expose `isPostEntry()` and fluent `markPostEntry()` so `CALL ... ON EXCEPTION` catches only pre-entry call-setup/binding failures).

**6-Tier `CALL` Resolution Order:**
1. **Lexical nested scope** (direct children and visible `COMMON` siblings/ancestors, checked at compile time for static literals)
2. **Programmatic registry** (`CblRuntimeContext.Builder.registerProgram(name, factory)` / instance)
3. **Config mapping** (`cblang.toml` `[runtime.programs]` / `[profile.<name>.runtime.programs]`, mapping `PROGRAM-ID` → FQCN)
4. **Classpath index** (`META-INF/cblang/programs` resources across the program's class loader and TCCL, parsed by `CblProgramsIndex`)
5. **Direct `META-INF/services/dev.cblang.runtime.call.CblSubprogramProvider` discovery (`ProviderDiscovery`)** — parsed directly with `URLConnection.setUseCaches(false)` into plain class-name lists and deduplicated by `Class<?>` identity so dynamic classloaders are never pinned (note: JPMS `module-info` `provides` declarations without a `META-INF/services` descriptor are not scanned)
6. **Same-package fallback** using `CblProgramNames.toPascalCaseClassName(programId)` in the caller's Java package (also delegated by `NamingUtil.toPascalCaseClassName`)

Static `CALL` literals that match another program in the same batched `.cbl` file or multi-file `cblang build` invocation are also type- and arity-checked at compile time (validating `USING` count, `OMITTED` compatibility, `BY VALUE`/`BY REFERENCE` matching, and `RETURNING` presence).

## 4. Java-Calls-CBLang API: Typed Record Views & `call(...)` Entrypoints

Whenever a program declares `LINKAGE SECTION` records or `PROCEDURE DIVISION USING` parameters, `JavaCodeGenerator` emits **both** ergonomic typed record views and raw slice/primitive entrypoints on the generated class—while keeping Phase 3's minimal surface (`new MyProgram()`, `new MyProgram(CblRuntimeContext)`, `run()`, `getReturnCode()`, `main(String[])`) unchanged on programs without `LINKAGE`/`USING`.

### Nested Typed Record View Classes
For each `01` group in `LINKAGE SECTION`, emit a nested `public static final class <ViewClass>` (always appending `View`, e.g., `01 PAY-REQUEST` → `PayRequestView`, disambiguated with a numeric suffix via `NamingUtil.resolveUniqueViewClassName` on collision):
- **Backing State:** Holds `(byte[] buf, int offset, CblEncoding encoding)`—zero copying on wrap and 100% live aliasing with COBOL `byte[]` buffers.
- **Factories & Buffer Access:**
  - `public <ViewClass>()` — allocates a `byte[allocBytes]` buffer (`allocBytes = Math.max(maxBytes, group.recordBuffer().byteLength())` to cover wider `01 REDEFINES`), space-filled using `CblEncoding.ASCII` and initializing numeric and `USAGE INDEX` fields to valid default values (`0` / `1`)
  - `public <ViewClass>(CblEncoding encoding)` — allocates `byte[allocBytes]`, space-fills, and initializes numeric / `USAGE INDEX` fields using `encoding`
  - `public static <ViewClass> wrap(byte[] buf)` — wraps from offset `0` with `CblEncoding.ASCII`
  - `public static <ViewClass> wrap(byte[] buf, int offset, CblEncoding encoding)` — validates bounds (`offset >= 0 && allocBytes <= buf.length - offset`) and wraps
  - `public byte[] bytes()` and `public CblSlice slice()` — expose the underlying backing buffer / slice (`slice()` on a subordinate dynamic ODO sub-view driven by an external ODO object throws `UnsupportedOperationException` rather than returning static `allocBytes`)
- **Typed Accessors:**
  - `PIC X` / `PIC A` / edited / group items: `get<Field>()` / `set<Field>(String)` (or subordinate nested `<SubView>` getter for child groups; sub-views of variably located groups compute their dynamic offset lazily from the root buffer's live ODO counters rather than eagerly capturing a stale offset, while fixed sub-views remain zero-overhead)
  - Integer `DISPLAY` / `COMP` / `COMP-4` / `COMP-5` / `BINARY`: `get<Field>()` / `set<Field>(long)` (and `BigDecimal` when trailing-`P` or >18 digits exceeds `long`)
  - Scaled / `COMP-3` / `PACKED-DECIMAL`: `get<Field>()` / `set<Field>(BigDecimal)`
  - `COMP-1` / `COMP-2`: `get<Field>()` / `set<Field>(float)` / `set<Field>(double)`
  - `USAGE INDEX`: `get<Field>()` / `set<Field>(int)` *(standalone level `01`/`77` `USAGE OBJECT REFERENCE` parameters appear directly in `call(...)` signatures rather than inside record views)*
  - `OCCURS` tables (fixed, Simple ODO, and Complex ODO): 1-based indexed accessors `get<Elem>(int idx1, ...)` / `set<Elem>(int idx1, ..., value)` computing dynamic offsets/strides for Complex ODO items automatically
  - Level-88 condition names: `is<Cond>()` returning `boolean` and `set<Cond>()` (for non-`THRU` first-value entries, setting the first value on single- or multi-value `VALUE` lists; emitted for named items, groups, elementary `FILLER` items, and flattened `FILLER` groups without colliding with sibling methods)

### Dual `call(...)` Overloads
For a program with `PROCEDURE DIVISION USING ... [RETURNING ...]`, emit two matching `public` overloads (de-duplicating into one when all parameters are already identical Java types):
1. **Typed overload:** Uses generated `<ViewClass>` types for `LINKAGE` `01` groups and Java primitives/`BigDecimal`/`String`/object types for elementary parameters, returning the typed view or Java value for `RETURNING` (or `void` if omitted). Because Java primitives/`String`/`BigDecimal`/object references are passed by value, elementary `BY REFERENCE` mutations are not written back through the typed overload; use the raw overload for elementary write-back.
2. **Raw overload:** Uses `CblSlice` (plus primitives for `BY VALUE` elementary items and `CblObjectRef<?>` for `BY REFERENCE OBJECT REFERENCE`), enabling direct zero-allocation integration with external frameworks or future z/OS `COMMAREA` adapters.

- **Name-Collision Guards:** Extend `NamingUtil` shadowing checks so nested view class names never collide with the enclosing program class, nested subprograms, JDK `java.lang.*` classes, or imported `dev.cblang.runtime.*` types (disambiguating deterministically when needed).

## 5. Runtime EBCDIC, Codepages & `SPECIAL-NAMES` Collating Semantics

Phase 4 replaces the runtime's hardcoded ASCII/`ISO_8859_1`, space byte `0x20`, and ASCII zoned-decimal assumptions with a clean, zero-dependency encoding and collation layer in `dev.cblang.runtime.data`.

### 5.1 Pure-`java.base` `CblEncoding` (`dev.cblang.runtime.data.CblEncoding`)
- Built-in single-byte codepages (no `jdk.charsets` module dependency):
  - **`ASCII`** (default): config aliases `"ascii"`, `"iso-8859-1"`, `"latin1"`, `"8859_1"` — `spaceByte() = 0x20`, `isEbcdic() = false`
  - **`IBM_037`**: config aliases `"ibm-037"`, `"cp037"`, `"ibm037"` — `spaceByte() = 0x40`, `isEbcdic() = true`
  - **`IBM_1047`**: config aliases `"ibm-1047"`, `"cp1047"`, `"ibm1047"` — `spaceByte() = 0x40`, `isEbcdic() = true`
- **Implementation:** Static 256-entry bijective `char[256]` (byte→char) and `byte[256]` (char→byte) lookup tables inside `CblEncoding`, giving O(1) allocation-free translation and rejecting unmappable non-Latin-1 codepoints (`> U+00FF`) with `IllegalArgumentException`.
- **Helper API:** `of(String name)`, `name()`, `spaceByte()`, `isEbcdic()`, `decodeByte(byte)`, `encodeChar(char)`, `decodeAlpha(byte[], int, int)`, `encodeAlpha(String, byte[], int, int)`, `decode(byte[])`, `encode(String)`, and `nativeWeight(char)` (returning the byte value `0..255` in the active encoding).
- **Backward Compatibility:** With default `ASCII`, every byte sequence, pad byte, and comparison order is bit-for-bit identical to Phases 1–3.

### 5.2 EBCDIC Zoned Decimal & Runtime Component Updates
`CblCodec` adds `CblEncoding`-parameterized overloads alongside every existing static ASCII method (preserving binary and source compatibility for existing callers and tests):

| Encoding Element | `ASCII` (`0x20` space) | `IBM_037` / `IBM_1047` (`0x40` space) |
| :--- | :--- | :--- |
| Unsigned digits `0`–`9` | `0x30`–`0x39` (`'0'`–`'9'`) | `0xF0`–`0xF9` |
| Positive overpunch `+0`–`+9` | `'{'`, `'A'`–`'I'` | `0xC0`–`0xC9` |
| Negative overpunch `-0`–`-9` | `'}'`, `'J'`–`'R'` | `0xD0`–`0xD9` |
| Alternate valid decode zones | Unsigned `'0'`–`'9'` | `0xA` / `0xE` / `0xF` positive; `0xB` negative (per IBM z/OS zoned rules) |
| Separate sign `'+'` / `'-'` | `0x2B` / `0x2D` | `0x4E` / `0x60` |
| `COMP-3` / `COMP` / `COMP-4` / `COMP-5` / `BINARY` / `COMP-1` / `COMP-2` | Unchanged (encoding-independent) | Unchanged (encoding-independent; HFP remains Phase 5+) |

- **`isZonedNumeric`:** Encoding-aware validation for `IS NUMERIC` across both ASCII and EBCDIC zoned decimal layouts (including alternate decode sign zones).
- **Raw Buffer Initialization & Group Moves:** Generated `_cblInitBuffers()` and runtime helpers (`CblCodec`, `CblData`, `CblInterop.copyBackBytes`, `LocalSequentialHandle`, `LocalLineSequentialHandle`, `LocalRelativeHandle`, `LocalIndexedHandle`) replace literal `(byte) 0x20` fills/trims with `encoding.spaceByte()`.
- **String/Edit Helpers:** `CblEdit`, `CblStringOps`, and `CblFunctions` continue operating on decoded Unicode `String` values internally and encode/decode through `CblEncoding` at the buffer boundary.
- **`CblInterop`:** Adds `CblEncoding`-accepting overloads for `stringToBytes`, `bytesToString`, and `copyBackBytes` (preserving default ASCII overloads).

### 5.3 "Build Once, Run Anywhere" Configuration & I/O Boundaries
Generated `.java` files do **not** hardcode `[runtime].encoding`. A single compiled JAR runs under ASCII locally and `IBM-1047` for EBCDIC workloads via `CblRuntimeContext`'s 4-tier resolution:
1. Programmatic `CblRuntimeContext.Builder.encoding(CblEncoding)` (highest precedence)
2. JVM system property `-Dcblang.encoding=<name>` or environment variable `CBLANG_ENCODING=<name>` (with `cblang run --encoding <name>` forwarding `-Dcblang.encoding=<name>` to the child JVM)
3. Active `[runtime].encoding` / `[profile.<name>.runtime].encoding` from `cblang.toml` (using Phase 3's `-Dcblang.config` > `./cblang.toml` > `CodeSource` `META-INF/cblang/cblang.toml` > fallback order)
4. Built-in default: `CblEncoding.ASCII` (`"ascii"`)

**I/O & Console Boundaries:**
- **Binary `SEQUENTIAL`, `RELATIVE`, and `INDEXED` files:** Store raw bytes in the active `CblEncoding`, padding short records, trailing spaces, and zero-width ODO records with `encoding.spaceByte()`.
- **`LINE SEQUENTIAL` files:** Transcode between host `ISO-8859-1` text lines and the COBOL record buffer using `CblEncoding` (trimming and padding with `encoding.spaceByte()` inside the COBOL record buffer while keeping host line delimiters `\n`/`\r\n` intact).
- **`CblConsole` (`DISPLAY` / `ACCEPT`):** Continues operating in Unicode `String` characters for human-readable terminal I/O.

### 5.4 `SPECIAL-NAMES` (`ALPHABET`) & `PROGRAM COLLATING SEQUENCE`
Phase 4 expands `CONFIGURATION SECTION` parsing beyond Phase 3's `REPOSITORY` support to accept:
- **`SOURCE-COMPUTER.`** (optional computer name and ignored documentation metadata, matching IBM Enterprise COBOL 6.4).
- **`OBJECT-COMPUTER.`** (optional computer name + optional `[PROGRAM] [COLLATING] SEQUENCE [IS] <alphabet-name>`, where `PROGRAM`, `COLLATING`, and `IS` are all optional per IBM Enterprise COBOL 6.4, and unrecognized clauses emit diagnostics).
- **`SPECIAL-NAMES.`**
  - `ALPHABET <alphabet-name> IS STANDARD-1 | STANDARD-2 | NATIVE | EBCDIC`
  - Custom alphabet sequences: literal / ordinal lists (including `HIGH-VALUE(S)` and `LOW-VALUE(S)` mapped to native ordinals `256` and `1`) with `THROUGH`/`THRU` (ascending or descending) and `ALSO` (equivalent collating weight), with characters not listed appended in native order.
  - Note: Other `SPECIAL-NAMES` clauses (`DECIMAL-POINT IS COMMA`, `CURRENCY SIGN`, `SYMBOLIC CHARACTERS`, `CLASS`) remain deferred to Phase 5+.

**Runtime Representation (`CblCollation`):**
- `dev.cblang.runtime.data.CblCollation` holds an immutable `int[256]` weight table (indexed by Latin-1 character code `0..255` to its collating rank `0..255`), plus `char lowValue()` and `char highValue()` for the sequence's minimum and maximum ranks.
- `NATIVE` dynamically follows the active `CblRuntimeContext.encoding()` (`ASCII` byte order under ASCII; `EBCDIC` byte order under `IBM-037`/`IBM-1047`). `STANDARD-1` (ASCII) and `STANDARD-2` (ISO 646) follow ISO-8859-1 order for `0x80..0xFF` (intentional Phase 4 behavior), and `EBCDIC` (`CblCollation.ebcdic(...)`) intentionally returns fixed `IBM-037` order independent of the active runtime codepage.
- **Where `CblCollation` Applies (per IBM Enterprise COBOL 6.4):**
  - Nonnumeric relation conditions (`<`, `<=`, `>`, `>=`, `=`, `NOT =`), `EVALUATE`, Level-88 `THRU` checks, `SEARCH ALL` binary search comparisons, `FUNCTION MAX` / `FUNCTION MIN` on alphanumeric items.
  - `PROCEDURE DIVISION` `HIGH-VALUE(S)` and `LOW-VALUE(S)` resolve to the highest and lowest characters of the program's collating sequence.
- **Where `CblCollation` Does NOT Apply (per IBM Enterprise COBOL 6.4):**
  - `DATA DIVISION` `VALUE` clauses containing `HIGH-VALUE(S)` / `LOW-VALUE(S)` retain raw native `0xFF` / `0x00` bytes.
  - `INDEXED` file keys (`RECORD KEY` / `ALTERNATE RECORD KEY`) always collate strictly in raw unsigned byte order (see Section 7).

## 6. Complex `OCCURS ... DEPENDING ON` (Bounded)

Phase 4 removes Phase 3's Simple-ODO layout gate in `DataLayoutCalculator` and implements all four **bounded** Complex ODO forms defined by IBM Enterprise COBOL 6.4 (while keeping `OCCURS ... TO UNBOUNDED` deferred to Phase 5+):

1. **Variably located item or group:** An elementary item or group following (and not subordinate to) an ODO table within the same `01` record.
2. **Variably located table:** A fixed `OCCURS` or ODO table following a preceding ODO table within the same `01` record.
3. **Multiple ODO tables in one record:** Two or more ODO tables inside the same `01` hierarchy (sibling or nested across nonrepeating groups).
4. **Table with variable-length elements (plus `INDEXED BY`):** An `OCCURS` (fixed or ODO) table containing a subordinate ODO table. Because IBM Enterprise COBOL 6.4 forbids subscripted ODO objects, every row of the outer table shares the same runtime ODO count, giving a uniform runtime element stride `sum(childEffectiveBytes)` across occurrences of the outer table. `INDEXED BY` on such tables tracks logical 1-based occurrence numbers (or computes byte offsets dynamically via the runtime stride rather than assuming a compile-time constant stride).

### Semantic Restrictions (Compile-Time Validated)
- An ODO object (`DEPENDING ON <obj>`) must reside in the same `DATA DIVISION`, must be `GLOBAL` whenever its ODO subject is `GLOBAL`, cannot be variably located, cannot be subscripted, cannot reside inside a table element with variable length, and cannot overlap the subject's full runtime storage envelope (from minimum start offset to maximum end offset of the outermost `OCCURS` ancestor, including across implicit `FD` `01` redefinitions).
- `REDEFINES` cannot directly redefine an item containing an ODO table (except implicit `01` redefinitions under an `FD`), and cannot follow an ODO sibling if its offset would overlap variably located storage ambiguously.
- `VALUE` clauses on ODO subjects, ODO subordinates, items inside variable-length-element tables, and variably located items emit a compile-time warning (supported as a Phase 4 extension, with `REDEFINES`-aliased cross-root ODO objects pre-initialized before variably located `VALUE` clauses).
- `RECORD KEY` and `ALTERNATE RECORD KEY` cannot be variably located or contain an ODO descendant (per IBM Enterprise COBOL 6.4 / VSAM rules); likewise `ASSIGN TO <data-name>`, `FILE STATUS`, `RELATIVE KEY`, and `RECORD VARYING DEPENDING ON` reject variably located items (and `ASSIGN TO` / `FILE STATUS` reject variable-length-element items), and `OCCURS ASCENDING/DESCENDING KEY IS` rejects key items variably located within a variable-length-element table (`!isFixedOffsetFrom(table)`).
- Bounds remain mandatory: `min >= 0`, `max >= 1`, `min <= max`, and total maximum allocated buffer size cannot exceed `DataLayoutCalculator.MAX_RECORD_BUFFER_BYTES`.

### Dynamic Offset & Length Model
- **`OffsetExpr` and `LengthExpr`:** Added to `DataLayoutCalculator` and `ResolvedDataItem` as compact immutable descriptors:
  - Fixed items keep `OffsetExpr.Constant(int byteOffset)` and `LengthExpr.Constant(int byteLength)`—zero runtime overhead and identical generated code to Phase 3.
  - Complex ODO items record `OffsetExpr` (sum of fixed base + preceding clamped ODO counts × dynamic strides) and `LengthExpr` (fixed prefix + clamped ODO count × element `LengthExpr`), evaluated recursively at runtime with each ODO count clamped to `[0, maxTimes]`.
- **Buffer Allocation & Access:**
  - The backing `byte[]` record buffer is always allocated at the static **maximum** capacity (`byteLength()`).
  - Effective vs. maximum length rules match IBM Enterprise COBOL 6.4 across every statement (centralized in `JavaCodeGenerator.Emitter.EffectiveLengthMode` / `emitEffectiveByteLengthExpr`):
    - **Sending items, `INSPECT`, and receiving reference modifications** (`MOVE` source, `DISPLAY`, `STRING` sender, `INSPECT` target/pattern/source, `FUNCTION LENGTH`, `WRITE` without `RECORD VARYING`, `INVOKE BY VALUE byte[]`, `CALL BY CONTENT`, and all receiving ref-mod sites on ODO groups) always use the **effective** dynamic byte length (`EffectiveLengthMode.ACTUAL`).
    - **Receiving groups containing their own ODO object** (`MOVE`, `ACCEPT`, `READ INTO`, `STRING INTO`, `UNSTRING INTO`, `INVOKE BY REFERENCE byte[]`, `CALL BY REFERENCE`, `CALL RETURNING`) use the **maximum** allocated capacity **unless** the receiving group is followed by a nonsubordinate sibling in the same record, in which case the **effective** length is used so the sibling is not overwritten. For any `LINKAGE` buffer-backed ODO item, all non-`UNCLAMPED_ACTUAL` lengths (including receiving writes and forwarded `CALL BY REFERENCE`/`CALL RETURNING` slices) are clamped to the remaining bound `CblSlice` capacity `Math.max(0, (<buf>_off + <buf>_len) - off)`, and ODO/subscripted/variably-located numeric reads and writes enforce the same bound slice capacity (clamping/ignoring out-of-slice accesses consistently rather than reading or overwriting caller sibling bytes). ODO `LINKAGE` `USING` parameters validate `minPossibleElementByteLength()` pre-bind and active effective length post-bind, while `RETURNING` out-parameters validate `minPossibleElementByteLength()` pre-bind without running pre-call active-length checks on stale counter bytes. Groups mixing internal and external ODO tables use max for internal ODO terms and active runtime counts for external ODO terms.
    - **Receiving groups whose ODO object is external** use the **effective** length computed at statement entry (`CALL BY REFERENCE` and `CALL RETURNING` pass allocated capacity `item.byteLength()` for non-sibling-constrained targets and active effective length when sibling-followed, clamped to bound `LINKAGE` slice capacity when forwarding, while `CALL BY CONTENT` always passes the effective length).
  - `INITIALIZE` follows strict IBM Enterprise COBOL 6.4 semantics: initializes fixed non-ODO items (including ODO objects) and skips variable-length ODO tables, tables with variable-length elements, and variably located items.
  - `SEARCH` / `SEARCH ALL` compute element offsets dynamically using the uniform runtime element stride for tables with variable-length elements.
  - Generated typed Java record views (Section 4) delegate `get`/`set` offset calculation to the same runtime `OffsetExpr` helpers so Java callers read and write variably located fields transparently (including live lazy offset computation on variably located sub-views, `UnsupportedOperationException` on `slice()` for external-ODO subordinate sub-views, named fields inside `FILLER OCCURS`, level-88 helpers on elementary `FILLER` items and flattened `FILLER` groups, and full `allocBytes = Math.max(maxBytes, group.recordBuffer().byteLength())` sizing for wider `01 REDEFINES`).

## 7. Extended `INDEXED` File Keys (IBM Enterprise COBOL 6.4 / VSAM KSDS)

Phase 4 removes the key-category restriction in `DataDivisionValidator` while keeping 100% binary compatibility with Phase 3's `CBLI` v2 format and aligning directly with z/OS VSAM KSDS behavior:

- **Accepted Key Categories (`RECORD KEY` & `ALTERNATE RECORD KEY`):**
  - `GROUP`, `ALPHANUMERIC`, `ALPHABETIC`, `ALPHANUMERIC_EDITED`, `NUMERIC_EDITED`
  - `NUMERIC` across all usages: `USAGE DISPLAY` (unsigned, signed overpunch, signed separate, fractional `V`, and `P`-scaled), `COMP` / `COMP-4` / `COMP-5` / `BINARY`, `COMP-3` / `PACKED-DECIMAL`, `COMP-1`, and `COMP-2`
- **Still Rejected at Compile Time:**
  - `USAGE OBJECT REFERENCE` and `USAGE INDEX`
  - Items with `OCCURS` or subordinate to `OCCURS`
  - Groups containing an ODO descendant
  - Variably located Complex ODO items
  - Keys exceeding the shortest `01` record length, FD buffer bounds, or `RECORD IS VARYING` minimum record length (`minLen >= maxKeyEnd` is enforced for variable-length `INDEXED` files)
  - `ALTERNATE RECORD KEY` sharing the same leftmost byte offset (`byteOffset`) with `RECORD KEY` or another `ALTERNATE RECORD KEY` (per IBM Enterprise COBOL 6.4)
- **Sequential `OPEN OUTPUT` / `OPEN EXTEND` on `INDEXED` & `RELATIVE` Files:**
  - In `ACCESS MODE IS SEQUENTIAL`, both `OPEN OUTPUT` and `OPEN EXTEND` on `ORGANIZATION IS INDEXED` require strictly ascending primary keys (returning file status `"21"` on equal or descending primary keys per IBM Enterprise COBOL 6.4; missing `OPTIONAL` files on `OPEN EXTEND` return `"05"` and create the file).
  - `OPEN EXTEND` is also supported for `ORGANIZATION IS RELATIVE` with `ACCESS MODE IS SEQUENTIAL`, appending after the highest occupied slot (returning `"05"` for missing `OPTIONAL` files, `"35"` for missing non-optional files, `"30"` for `RANDOM`/`DYNAMIC`, and `"39"` on layout mismatch). `CblFileHandle` exposes `default long nextSequentialWriteSlot() { return -1L; }` (overridden publicly in `LocalRelativeHandle`) so custom `CblFileBackend` SPI handles enforce `RELATIVE KEY` `maxKey` (`"24"`) on `OPEN EXTEND` cleanly without downcasting.
- **Collation Order — Raw Unsigned Byte Order (`Arrays.compareUnsigned`):**
  - Every `INDEXED` key compares strictly as raw unsigned bytes (`Arrays.compareUnsigned`) regardless of COBOL category (`DISPLAY`, `COMP-3`, signed `COMP`, `COMP-1`/`COMP-2`) and regardless of `PROGRAM COLLATING SEQUENCE`, matching IBM Enterprise COBOL 6.4 Language Reference and z/OS VSAM KSDS 1:1.
  - `CblFileSpec.KeySpec` rejects blank key names (`name.isBlank()`) with `IllegalArgumentException`, while the local `CBLI` v2 file header/journal format remains completely unchanged and backward compatible with Phase 3 files (record padding in `LocalIndexedHandle` uses `encoding.spaceByte()` under EBCDIC).
  - *Note:* Algebraic signed numeric collation (where e.g. `-10 < 0 < 5` in `COMP`/`COMP-3` instead of raw two's-complement/BCD byte order) is intentionally **not** used in Phase 4 so Phase 5's `cblang-zos-jzos` VSAM backend produces identical key ordering to the local backend without semantic drift.
- **Generic / Prefix `START` Key Support:**
  - `START <file> KEY <op> <subkey>` accepts a subordinate non-repeating item whose `byteOffset` equals the start offset of a declared `RECORD KEY` or `ALTERNATE RECORD KEY` and whose `byteLength <= keySpec.byteLength()`, as well as a leading reference-modified key starting at position `1` (`key(1:<len>)`, integer literal or dynamic length, while `READ KEY IS` remains strictly exact-match).
  - Adds a backward-compatible default method to `CblFileHandle` (while `CblFile.startIndexed` dispatches exact full-key calls directly to the 3-arg overload so legacy Phase 3 backends stay compatible without silently ignoring strict prefixes):
    ```java
    default String startIndexed(
        byte[] buf, String keyName, int keyPrefixLength, CblStartOp op) {
      return "30";
    }
    ```
  - `LocalIndexedHandle` implements prefix comparison using `Arrays.compareUnsigned` over `0x00`-padded `lowKey` and `0xFF`-padded `highKey` bounds across `=`, `>`, `>=`, `NOT <`, and (as an intentional COBOL 2002/2014 superset beyond IBM Enterprise COBOL 6.4) `<` and `<=`.

## 8. Configuration, CLI Evolution & 5-Milestone Delivery Plan

### `cblang.toml` Additions (Additive)
All Phase 3 keys remain valid and unchanged. Phase 4 adds `[runtime].encoding` and `[runtime.programs]` (also valid under `[profile.<name>.runtime]` and `[profile.<name>.runtime.programs]`):

```toml
[project]
name = "payroll-batch"
entrypoint = "src/PAYROLL.cbl"
sources = ["src/PAYROLL.cbl", "src/TAXCALC.cbl"]

[runtime]
file-backend = "local"
encoding = "ascii"

[runtime.programs]
TAXCALC = "com.acme.payroll.Taxcalc"

[profile.zos.runtime]
encoding = "ibm-1047"
```

- Schema validation enforces strict key checking and rejects unknown encoding names (with accurate source line numbers) and case-only duplicates within a single `[runtime.programs]` table (matching `[runtime.files]` rules; profile overrides remain allowed).

### CLI Additions (Additive)
```bash
# Run with an explicit runtime encoding override (forwarded as -Dcblang.encoding=<name>)
cblang run [<file.cbl>...] [--free | --fixed | --format <fixed|free>]
                           [-I <copybook-dir> | --copybook-path <copybook-dir>]...
                           [--package <java.pkg>]
                           [-cp <classpath> | --classpath <classpath>]...
                           [--config <file> | --no-config] [--profile <name>]
                           [--encoding <ascii|ibm-037|ibm-1047>]
                           [-- <program-args>...]
```

- `cblang build` stays encoding-agnostic ("build once, run anywhere"); compiled `.class` / `.jar` artifacts resolve encoding dynamically at runtime.
- `cblang build --compile`, `cblang build --jar`, and `cblang run` (both single-unit and multi-unit) automatically emit `META-INF/cblang/programs` covering all compiled top-level programs (sequential `build --compile` runs into the same `-o` directory merge into an existing index).
- Passing multiple `.cbl` files to `cblang run` compiles all units together (making their `META-INF/cblang/programs` entries available for dynamic `CALL`) and launches the entrypoint (`project.entrypoint` or the first positional `.cbl`).

### Milestone Delivery Plan

| Milestone | Scope |
| :--- | :--- |
| **4.1** | Runtime EBCDIC & `SPECIAL-NAMES`: pure-`java.base` `CblEncoding` (`ASCII`, `IBM_037`, `IBM_1047`), encoding-aware `CblCodec` (EBCDIC zoned + alternate sign zones), `CblInterop`, `Local*Handle` space-byte/line-sequential transcoding, `CblRuntimeContext` encoding resolution + `cblang.toml` `[runtime].encoding` + `cblang run --encoding`, `SOURCE-COMPUTER` / `OBJECT-COMPUTER` / `SPECIAL-NAMES ALPHABET` / `PROGRAM COLLATING SEQUENCE`, and `CblCollation` |
| **4.2** | Core subprograms & dynamic `CALL` registry: `dev.cblang.runtime.call` (`CblSubprogram`, `CblSubprogramProvider`, `CblProgramRegistry`, `CblArg`, `CblSlice`, `CblObjectRef`, `CblExitProgram`, `CblCallException`, `CblLinkageException`), `LINKAGE SECTION`, `LOCAL-STORAGE SECTION`, `PROCEDURE DIVISION USING`/`RETURNING`, `CALL` (`BY REFERENCE`/`CONTENT`/`VALUE`, `OMITTED`, `ON EXCEPTION`/`OVERFLOW`), `CANCEL`, `EXIT PROGRAM`, full `GOBACK` vs `STOP RUN`, `INITIAL`/`RECURSIVE`, selective `PLAIN`→`BUFFER` promotion, `[runtime.programs]`, and automatic `META-INF/cblang/programs` |
| **4.3** | Nested programs, batched files, `IS GLOBAL` & typed Java API: `CompilationUnit` AST, balanced `END PROGRAM`, batched multi-program `.cbl` files, nested static classes, `COMMON` visibility & `IS GLOBAL` data/`FD` sharing, generated nested static typed record views + dual typed/raw `call(...)` overloads, and `NamingUtil` collision guards |
| **4.4** | Bounded Complex ODO: `OffsetExpr`/`LengthExpr` in `DataLayoutCalculator` and `ResolvedDataItem`, all 4 bounded Complex ODO forms (variably located items/groups/tables, multiple ODOs, variable-length table elements + `INDEXED BY`), semantic validation, dynamic emission across statements (`MOVE`, `INITIALIZE`, `SEARCH`, `STRING`/`UNSTRING`/`INSPECT`, File I/O, `INVOKE`, `CALL`), and typed Java view integration |
| **4.5** | Extended `INDEXED` keys, prefix `START` & hardening: lifting `DataDivisionValidator` key-category restrictions (raw unsigned byte collation, `CBLI` v2 compatibility), `CblFileHandle.startIndexed(..., keyPrefixLength, op)` + `LocalIndexedHandle` prefix positioning, cross-feature spec/E2E test suites (EBCDIC + subprograms + Complex ODO + extended keys), and README/docs sync |

## 9. Bridge to Phase 5+ (Concrete z/OS Modules, Modern Hybrid Syntax & Mainframe Subsystems)

Phase 4 completes CBLang's core COBOL runtime, linkage, EBCDIC, Complex ODO, and VSAM-aligned key semantics so **Phase 5+** can focus cleanly on platform adapters and language extensions without revisiting core compiler or runtime abstractions:

- **Concrete IBM z/OS Modules:** `cblang-zos-jzos` plugs directly into Phase 3's `CblFileBackend` SPI (`open(..., rawTarget, ddName, context)`, `CblAdvancing`), Phase 4's `CblEncoding` (`IBM-037`/`IBM-1047`), and Phase 4's raw unsigned `INDEXED` key semantics (1:1 VSAM KSDS parity). `cblang-zos-cics` leverages Phase 4's `CblSlice` / typed `LINKAGE` views (`COMMAREA` buffers) and `CblSubprogramProvider` SPI for CICS program links, creating one `CblRuntimeContext` per CICS task/thread (single-thread run-unit ownership).
- **Modern Hybrid CBLang Syntax:** Layers ergonomically atop Phase 2's free-format lexer, Phase 3's `REPOSITORY`/`INVOKE` interop backend, and Phase 4's `CALL` / typed view model without altering classic fixed-format or free-format compatibility.
- **Additional Mainframe Subsystems:** `SORT`/`MERGE`, `DECLARATIVES`/`USE`, level `66` `RENAMES`, `SYNCHRONIZED`, `EXTERNAL`, `POINTER`/`ADDRESS OF`, `NEXT SENTENCE`, `OCCURS ... TO UNBOUNDED`, additional `SPECIAL-NAMES` clauses, `ENTRY`, and `EXEC SQL`/`CICS` preprocessors extend the multi-program `CompilationUnit`, `OffsetExpr`/`LengthExpr`, and `CblRuntimeContext` foundations established in Phase 4.
