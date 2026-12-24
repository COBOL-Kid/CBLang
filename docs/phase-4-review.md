# CBLang — Phase 4 Implementation Review

> **Scope Reviewed:** Branch `phase-4` (`8d7dd34..f46276d`, [Phase 4 Design Spec](phase-4-design.md) — runtime EBCDIC/collation, `CALL`/`CANCEL`/`LINKAGE` subprograms, nested programs & typed Java API, Complex ODO, and extended `INDEXED` key operations) across `cblang-runtime/`, frontend/semantic analysis, codegen/CLI, docs, and test suites.
> **Status:** Verified review snapshot on `phase-4` (originally baselined against `f46276d`; line-range links below point to that `f46276d` baseline). All **P0** and **P1** findings (`#5.1`–`#5.4`, `#5.6`, `#6.1`–`#6.4`, `#6.6`, `#7.1`–`#7.6`) have been **resolved** with regression tests on `phase-4`, and an independent re-verification corrected 3 false-positive / dead-code items (`#6.10`, `#6.17`, `#7.8`), 1 overstated severity (`#7.6`), and citation/test-metric inaccuracies. P2–P4 items remain open.

---

## Executive Summary

Phase 4 adds a substantial, well-integrated capability set — EBCDIC (`IBM_037` / `IBM_1047`) and custom `ALPHABET` collation, `CALL` / `CANCEL` / `LINKAGE` subprograms with run-unit lifecycle management, nested programs with `COMMON`/`GLOBAL` scoping and typed `RecordView` Java APIs, bounded Complex ODO with dynamic `OffsetExpr`/`LengthExpr`, and `CBLI` v2 prefix `START` keys — with zero P1–P3 binary/source API breaks and a clean CI baseline.

### Baseline Verification
- `./gradlew check e2eTest`: **`BUILD SUCCESSFUL in 5m 37s`** (cold Gradle `9.9.4` download + daemon start; 18 actionable tasks executed; **0 compiler/deprecation warnings**)
- Spotless (`:cblang-runtime:spotlessCheck`, `:spotlessCheck`): **PASS**
- `./gradlew :cblang-runtime:test`: **15 suites, 148 / 148 passing** (0 failed, 0 errors, 0 skipped; sum suite time `17.52s`)
- `./gradlew test`: **33 suites, 525 / 525 passing** (0 failed, 0 errors, 0 skipped; sum suite time `303.51s`)
- `./gradlew e2eTest`: **6 suites, 70 / 70 passing** (0 failed, 0 errors, 0 skipped; sum suite time `399.52s`)
- **Total:** **54 suites, 743 / 743 tests passing**
- JDK 25 interop check: **Skipped** — only OpenJDK `21.0.13.0.3` is installed in `/usr/lib/jvm/` (`~/.local/bin/ensure-jdk25` is available for lazy install if requested)
- Qodana: **Not run** in this review (Docker available; `~/.local/bin/qodana-scan` present)

### Verification Summary (Reproduced Findings)
Independent reproduction of 15 candidate bugs across runtime, frontend/semantic, and codegen/CLI yielded: **14 `CONFIRMED`, 1 `PARTIAL` (`#7.2`), 0 `REFUTED`** (all 15 now **`RESOLVED`** alongside `#7.6`). A subsequent code-level audit of the remaining un-reproduced findings reclassified `#6.10` and `#7.8` as unreachable dead code, corrected `#6.17`'s cited line numbers, and downgraded `#7.6` to a defensive edge case.
- **Critical findings:** **0** (no Critical security/data-loss issues beyond the High uncaught compiler crash in `#6.1` and High runtime crashes in `#7.1` and `#5.2`).
- **High findings:** **5** (all 5 `CONFIRMED` and **`RESOLVED`**).

### Verified Architectural Strengths
- **EBCDIC `IBM_037` / `IBM_1047` Tables:** All 256 table entries verified — `IBM_037` has 0 diffs vs Python `cp037` (bijective `0x15=U+0085` / `0x25=U+000A` vs JDK `IBM037`); `IBM_1047` has 0 diffs vs JDK `IBM1047`.
- **`CBLI` v2 & Prefix `START` Math:** `CBLI` v2 header (`LocalFileBackend.java:28`) reads both v1 and v2; prefix `START` bounds handle `0x00`/`0xFF` unsigned math cleanly.
- **Complete Encoding & Collation Emitter Coverage:** All 7 emitters pass `em.encodingExpr()` / `em.collationExpr()` to `putAlpha`, `getAlpha`, `refModGet`, `refModSet`, `isZonedNumeric`, `cmpAlpha`, `RefSliceTracker`, `copyBackBytes`, `stringToBytes`, and `bytesToString`. Plain `DISPLAY` numeric-to-group `MOVE` maps ASCII overpunch/separate signs cleanly into EBCDIC `037`/`1047`; binary/packed/float paths use `putRawAlpha`.
- **Clean `f46276d` Extractions & Targeted Fixes:** [`CblProgramNames`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramNames.java) deduplication (delegated by [`NamingUtil`](../src/main/java/dev/cblang/semantic/NamingUtil.java)), [`EnvironmentDivisionParser`](../src/main/java/dev/cblang/parser/EnvironmentDivisionParser.java) extraction, [`OffsetExpr`](../src/main/java/dev/cblang/semantic/OffsetExpr.java#L85) dynamic-element fix, inherited `GLOBAL` FD `rawSendFileKeys`, `IS OMITTED` / `RETURN-CODE` guards, [`ClassFileInspector`](../src/main/java/dev/cblang/compiler/ClassFileInspector.java#L167-L172), and [`RecordViewEmitter`](../src/main/java/dev/cblang/codegen/RecordViewEmitter.java) qualification/sub-view length fixes all landed cleanly.
- **Collision Protection & Scoping Integrity:** [`JavaCodeGenerator`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L533-L548) reserves `className` and all `child.javaClassName()` entries before allocating `RecordView` names; [`NamingUtil`](../src/main/java/dev/cblang/semantic/NamingUtil.java#L28-L38) prevents `getClass()` collisions on `05 CLASS` fields; multi-level `COMMON` visibility excludes self/ancestors properly; [`SemanticAnalyzer`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L1477) rejects `EXCEPTION-OBJECT` passed `BY REFERENCE`.
- **Runtime Guards on `RefMod` & `START KEY`:** [`SubprogramEmitter`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L1055-L1071) (`emitBufferRefModSlice` at `1402-1451`) slices and bounds-checks `CALL BY REFERENCE WS-STR(1:4)`, and [`FileIoInteropEmitter`](../src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java#L1241-L1252) enforces `start == 1` at runtime for dynamic `START KEY` reference modification.
- **Sound Complex ODO & Packaging Foundations:** [`DataLayoutCalculator`](../src/main/java/dev/cblang/semantic/DataLayoutCalculator.java) `REDEFINES` checks (`633-638`) and `variablyLocated` propagation (`411-416,508,554`), [`DataDivisionValidator.minElementByteLength`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L1832-L1858), [`CliOptions`](../src/main/java/dev/cblang/cli/CliOptions.java#L210-L235) (`421-436`), [`JarPackager`](../src/main/java/dev/cblang/compiler/JarPackager.java#L97-L155) (deterministic sorted JAR entry paths), and [`Main.writeProgramsIndex`](../src/main/java/dev/cblang/cli/Main.java#L2052-L2076) (`TreeMap`-sorted `META-INF/cblang/programs` entries) are clean.

---

## 1. Critical & High-Severity Bugs

> **Note:** **0 Critical** findings were identified. All **5 High** findings below were independently reproduced, **`CONFIRMED`**, and **`RESOLVED`** on `phase-4`.

### 1.1 Runtime (`cblang-runtime/`)

1. **`[HIGH]` `RESOLVED` — [`CblProgramRegistry.callDirect`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L221-L268) orphans open files and diverges `WORKING-STORAGE` on duplicate instances (`#5.1`)**
   - **Where:** [`CblProgramRegistry.java:221-268`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L221-L268) (specifically lines `232` and `260`)
   - **Details:** `ctx.programRegistry().call("SUB", ...)` caches `instance1`. Calling `new Sub(ctx).call(...)` runs `callDirect(instance2, ...)`: `cached.putIfAbsent(key, instance2)` keeps `instance1`, executes `instance2` (divergent `WORKING-STORAGE`), and on return `cached.get(key) != instance2 && remaining <= 0` removes `instance2` from `activeInstances`. Any file left open on `instance2` is never closed by `closeAll()` or `cancel("SUB")`.
   - **Repro:** Confirmed via direct reproducer: `callDirect` returned `r2=1` with divergent state (`s1.ws=1 s2.ws=1`), and after `closeAll()`, `s1Closed=1 s2Closed=0 s2StillOpen=true` (orphaned open file on `s2`).
   - **Resolution:** `callDirect` now rejects a second distinct non-`INITIAL` instance with `CblCallException` when a different instance is already cached in the run unit (allowing reuse of the cached instance or a fresh instance after `cancel(...)`).

2. **`[HIGH]` `RESOLVED` — [`CblProgramRegistry`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L455-L458) Tier 5 (`ServiceLoader`) does not wrap `RuntimeException` in `CblCallException` (`#5.2`)**
   - **Where:** [`CblProgramRegistry.java:455-458`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L455-L458)
   - **Details:** A `CblSubprogramProvider.resolve(...)` throwing `IllegalStateException` or another `RuntimeException` escapes uncaught instead of triggering `CALL ... ON EXCEPTION` (unlike Tier 2 at lines `417-421`, which wraps `RuntimeException` in `CblCallException`).
   - **Repro:** `call("BOOM", ...)` with a throwing `CblSubprogramProvider` threw raw `java.lang.IllegalStateException: provider-boom` (not `CblCallException`).
   - **Resolution:** Wrapped provider instantiation and `provider.resolve(...)` in `try/catch (RuntimeException)` (rethrowing `CblCallException` and wrapping other runtime exceptions in `CblCallException`).

### 1.2 Frontend & Semantic Analysis

3. **`[HIGH]` `RESOLVED` — Compiler crash (`StringIndexOutOfBoundsException`) on invalid empty `ALPHABET ... THRU` literal with level-88 `THRU` (`#6.1`)**
   - **Where:** [`DataDivisionValidator.java:2230-2241,2264-2288`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L2230-L2241) and [`SemanticAnalyzer.java:1120-1123,1138`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L1120-L1123)
   - **Details:** `validateCustomAlphabet` reports an error on `ALPHABET BAD-ALPHA IS "" THRU "Z".` (or `"A" THRU ""`), but still registers `BAD-ALPHA` in `alphabetsByKey` and returns it as `resolvedCollatingAlphabet`. When `validateAllConditionValues` subsequently checks a level-88 `THRU` range (e.g., `88 OK VALUE "A" THRU "Z".`), `buildCollation` calls `range.start().value().charAt(0)` / `range.end().value().charAt(0)` and throws `StringIndexOutOfBoundsException`, which is not caught by `catch (IllegalArgumentException ignored)` at `DataDivisionValidator.java:2237`.
   - **Repro:** `cblang build --free p61.cbl` crashed with `java.lang.StringIndexOutOfBoundsException: Index 0 out of bounds for length 0` at `DataDivisionValidator.buildCollation(DataDivisionValidator.java:2277)`.
   - **Resolution:** `SemanticAnalyzer.resolveSpecialNames` tracks invalid custom alphabets and returns `null` for `resolvedCollatingAlphabet` (without emitting a spurious unknown-alphabet error), and `DataDivisionValidator.buildCollation` validates `startVal.length() == 1 && endVal.length() == 1`.

4. **`[HIGH]` `RESOLVED` — Nested `CALL` steals outer `STRING ... NOT ON OVERFLOW` or `INVOKE ... NOT ON EXCEPTION` (`#6.2`)**
   - **Where:** [`Parser.java:2345-2360`](../src/main/java/dev/cblang/parser/Parser.java#L2345-L2360) and [`ControlFlowFileIoParser.java:2033-2075`](../src/main/java/dev/cblang/parser/ControlFlowFileIoParser.java#L2033-L2075)
   - **Details:** `isEnclosingScopeBoundary(TokenType.END_CALL)` explicitly exempts `END_CALL` from both `openOverflowAwaitingNot` and `openExceptionAwaitingNot`. The inner `CALL`'s `onClause` breaks on `NOT ON OVERFLOW`, then line `2075` enters `if (p.isNotOnExceptionStart() || p.isNotOnOverflowStart())` and consumes the outer `STRING`'s `NOT ON OVERFLOW`, emitting a spurious error (and identically in reverse for `INVOKE ... ON EXCEPTION CALL 'SUB' ON OVERFLOW ... NOT ON EXCEPTION ... END-INVOKE`). Related cross-kind gaps existed at `startsException`/`startsOverflow` (`1997-1998`), `notOnClause` (`2097-2098`), and the unterminated-`CALL` guard (`2163-2164`).
   - **Repro:**
     ```cobol
     STRING A INTO B
       ON OVERFLOW
         CALL 'SUB' ON EXCEPTION DISPLAY 'ERR'
       NOT ON OVERFLOW
         DISPLAY 'OK'
     END-STRING
     ```
     Both forward and reverse cases failed (`EXIT=1`) with `error: Cannot mix ON EXCEPTION and ON OVERFLOW in the same CALL statement`.
   - **Resolution:** Guarded `startsException`/`startsOverflow`, the `NOT` entry branch (`2075`), the `notOnClause` loop (`2097-2098`), and the unterminated-`CALL` check (`2163-2164`) against outer `openOverflowAwaitingNot`/`openExceptionAwaitingNot`.

### 1.3 Codegen

5. **`[HIGH]` `RESOLVED` — Heap pollution / delayed `ClassCastException` on `CALL BY REFERENCE` `USAGE OBJECT REFERENCE` widening (`#7.1`)**
   - **Where:** [`SubprogramEmitter.java:548-555,1033-1046`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L548-L555)
   - **Details:** When the callee declares `OBJECT REFERENCE java.lang.Object` (`isObject == true`), line `549` skips the runtime type check entirely; even when `!isObject`, it only checks the entry value and performs an unchecked cast `(CblObjectRef<T>) _or{i}.ref()`. Meanwhile lines `1036-1045` wrap the caller's field in `new CblObjectRef<CallerType>(field)` and write back `field = holder.get()` in `finally`. Raw `call(CblObjectRef<String>)` callers also have their holder silently polluted (same issue if callee declares `CharSequence` and assigns `StringBuilder`).
   - **Repro:** Caller holds `01 WS-STR USAGE OBJECT REFERENCE java.lang.String.` (`"hi"`), calls `SUB` declaring `01 LK-OBJ USAGE OBJECT REFERENCE java.lang.Object.` (`BY REFERENCE`), and `SUB` assigns `Integer.valueOf(42)`. `cblang run --free p71.cbl` crashed with `java.lang.ClassCastException: class java.lang.Integer cannot be cast to class java.lang.String` at `P71._cblExecProgramBody(P71.java:49)` (`EXIT=1`).
   - **Resolution:** Added a runtime `Class<T> elementType` guard on `CblObjectRef<T>` checked in `set(...)` (throwing `CblLinkageException` on incompatible assignment), and updated `SubprogramEmitter` and `RecordViewEmitter` to construct `CblObjectRef` with `objType.class`.

---

## 2. Medium & Low-Severity Bugs

### 2.1 Medium-Severity Bugs

- **`[MEDIUM]` `RESOLVED` — Static `ACTIVE_REFLECTIVE` leaks across `CblRuntimeContext` run units on the same thread (`#5.3`)**
  - **Where:** [`CblProgramRegistry.java:59-60,331-351`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L59-L60)
  - **Details:** Unlike `callDepth` (line `63`, an instance `ThreadLocal`), `ACTIVE_REFLECTIVE` was static. Calling a reflective target `p` via `ctx1` caused `ctx2.programRegistry().isSubprogramInvocation(p)` and `stopRunIfSubprogram(p)` to return `true`. Verified: `leakedDuringCall=true`, cleared `afterReturn=false`.
  - **Resolution:** Scoped `activeReflective` as an instance `ThreadLocal` on `CblProgramRegistry` and wired it into `ReflectiveSubprogramAdapter`.

- **`[MEDIUM]` `RESOLVED` — Tier 6 fallback eagerly runs `<clinit>` on unrelated same-package classes (`#5.4`)**
  - **Where:** [`CblProgramRegistry.java:467-474,562-571`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L467-L474)
  - **Details:** Dynamic `CALL "ORDER"` in package `com.acme` loaded `com.acme.Order` via `Class.forName(fqcn, true, loader)` before checking whether it implemented `CblSubprogram` or had a public instance `run()`. Verified: `call("UNRELATED", ..., Repro5.class)` printed `UNRELATED_CLINIT_RAN` before throwing `CblCallException` (`initialized=true`).
  - **Resolution:** Loaded Tier 6 candidates with `initialize = false` and verified `CblSubprogram.class.isAssignableFrom(cls)` or a public non-static `run()` before initializing/constructing (also rejecting static `run()` in `ReflectiveSubprogramAdapter`).

- **`[MEDIUM]` — `loadProgramIndex` permanently caches empty/partial maps on `IOException` and silently drops conflicts/malformed entries (`#5.5`)**
  - **Where:** [`CblProgramRegistry.java:495-550`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L495-L550) (lines `506`, `532-549`)
  - **Details:** A transient `IOException` during `getResources()` or `readLine()` permanently poisons `indexCache` for that `ClassLoader`. Duplicate `PROGRAM-ID` entries across JARs silently keep the first URL (`putIfAbsent`), parent-first `getResources()` lets a parent loader silently shadow a child loader's entry, and malformed lines without `=` are dropped silently.
  - **Fix:** Skip caching when an `IOException` occurred; add conflict detection or documented child-first ordering/diagnostics.

- **`[MEDIUM]` `RESOLVED` — `enterMain` skips the non-`RECURSIVE` active-stack guard (`#5.6`)**
  - **Where:** [`CblProgramRegistry.java:289-305`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L289-L305)
  - **Details:** Unlike `call()` (lines `126`/`134`) and `callDirect()` (line `228`), `enterMain` did not check `!main.isRecursive() && activeCounts.getOrDefault(key, 0) > 0` inside `synchronized (monitor)`, and also incremented `callDepth` before `canonicalize(main.programId())`. Verified: re-entrant `enterMain(this)` on a non-`RECURSIVE` program succeeded with `REENTERED entries=2 (NO CblCallException!)`.
  - **Resolution:** Added the non-`RECURSIVE` active-stack guard inside `synchronized (monitor)` and moved `incrementCallDepth()` after canonicalization and guard checks.

- **`[MEDIUM]` — `activeCounts` blocks concurrent calls to `IS INITIAL` programs on a shared context (`#5.7`)**
  - **Where:** [`CblProgramRegistry.java:124-135,147-166,227-230`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L124-L135)
  - **Details:** Two threads calling the same `IS INITIAL` program on a shared `CblRuntimeContext` fail with `"Recursive call to non-RECURSIVE program"`, even though `IS INITIAL` creates a fresh instance per call (currently matching the concurrency race assertions in [`CblProgramRegistryTest.java:519-599`](../cblang-runtime/src/test/java/dev/cblang/runtime/call/CblProgramRegistryTest.java#L519-L599), which assert `recErrors == 1` for both `isInit = false` and `true`). Clarify single-thread-per-run-unit in Javadoc or track non-`RECURSIVE` recursion per thread.

- **`[MEDIUM]` — `LocalFileBackend` decodes `LINE SEQUENTIAL` as `ISO_8859_1`, not UTF-8 (`#5.8`)**
  - **Where:** [`LocalFileBackend.java:78,91,130`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L78-L91) and [`LocalLineSequentialHandle.java:99,166`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalLineSequentialHandle.java#L99)
  - **Details:** [phase-4-design.md](phase-4-design.md#L233) claims transcoding between "host UTF-8/ISO-8859-1 text lines" and `CblEncoding`, but multi-byte UTF-8 input is read byte-by-byte as Latin-1 chars instead of decoded as UTF-8. Also, `IBM_037` `0x25` / `IBM_1047` `0x15` decode to `\n`, splitting records if raw binary fields appear in `LINE SEQUENTIAL`. Align docs to ISO-8859-1 or implement UTF-8 decoding with unmappable error handling.

- **`[MEDIUM]` `RESOLVED` — Static `CALL` signature validation misses `BY REFERENCE` → `BY VALUE` mode mismatch (`#6.3`)**
  - **Where:** [`SemanticAnalyzer.java:435-446`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L435-L446)
  - **Details:** `validateStaticCallSignature` rejected `arg.mode() == VALUE && param.mode() == REFERENCE`, but allowed `BY REFERENCE` into a callee parameter declared `PROCEDURE DIVISION USING BY VALUE` (a mismatch where caller expects aliasing/write-back while callee copies by value). Note: `BY CONTENT` → `BY VALUE` is intentionally supported by CBLang (`SubprogramEmitter` handles `CblArg.Content`/`ContentValue` and existing `CobolSubprogramSpecTest` / `SubprogramE2eTest` suites rely on it).
  - **Resolution:** Added the `arg.mode() == CallArgMode.REFERENCE && param.mode() == UsingParam.ParamMode.VALUE` diagnostic in `validateStaticCallSignature` while preserving intentional `BY CONTENT` → `BY VALUE` calls.

- **`[MEDIUM]` `RESOLVED` — Spurious signature mismatch diagnostic when calling a non-visible nested program sharing a name with a top-level program (`#6.4`)**
  - **Where:** [`SemanticAnalyzer.java:380-392`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L380-L392) vs [`ProcedureStatementAnalyzer.java:3362-3371`](../src/main/java/dev/cblang/semantic/ProcedureStatementAnalyzer.java#L3362-L3371)
  - **Details:** When `MAIN` called non-visible grandchild `GRAND`, `resolvedNestedCall(call)` was `null`, so `validateStaticCallsRecursive` fell through to `topByIdKey.get("GRAND")` (the same fallthrough also applied to enclosing-ancestor calls at `3354-3361`). Verified: `cblang build --free p64.cbl` reported non-visible nested `'GRAND'` AND spuriously emitted `error: CALL 'GRAND' passed 1 argument(s), but program 'GRAND' declares 2 USING parameter(s)`.
  - **Resolution:** Skipped the `topByIdKey` fallback whenever `targetKey` is in `nestedByKey` or `enclosingKeys` and was not resolved as a visible nested call.

- **`[MEDIUM]` — Compile-time validation gap / policy note on `CALL BY REFERENCE` reference modification (`#6.5`, runtime-safe)**
  - **Where:** [`ProcedureStatementAnalyzer.java:3381-3399,3419-3425`](../src/main/java/dev/cblang/semantic/ProcedureStatementAnalyzer.java#L3381-L3399); [`DataDivisionValidator.java:342-348`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L342-L348)
  - **Details:** `CALL 'SUB' USING BY REFERENCE WS-STR(1:4)` passes semantic analysis (unlike `CALL RETURNING`, which rejects `hasRefMod()`). **Codegen & spec cross-check:** no silent corruption occurs — [`SubprogramEmitter.java:1055-1071`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L1055-L1071) (`emitBufferRefModSlice` at `1402-1451`) slices and bounds-checks the ref-mod range properly, and IBM Enterprise COBOL 6.4 permits reference-modified identifiers in `CALL ... USING BY REFERENCE`. Document this explicitly alongside `CALL RETURNING` restrictions.

- **`[MEDIUM]` `RESOLVED` — `resolveOdoDimensions` does not reject `P`-scaled ODO objects (`#6.6`)**
  - **Where:** [`DataDivisionValidator.java:2382-2389`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L2382-L2389) (compare `RECORD VARYING DEPENDING ON` at lines `1699-1704`)
  - **Details:** `PIC 99P` / `PIC PP9` has `isNumeric() == true`, `isFloatingPoint() == false`, `fractionalDigits() == 0`. Verified: `cblang run --free p66.cbl` accepted `OCCURS 0 TO 10 DEPENDING ON WS-CNT` (`WS-CNT PIC 99P`) and printed `100`.
  - **Resolution:** Added `depItem.scalingPositions() != 0` check in `resolveOdoDimensions`, matching `RECORD VARYING DEPENDING ON`.

- **`[MEDIUM]` — Compile-time validation note on dynamic `START KEY` reference modification (`#6.7`, runtime-safe)**
  - **Where:** [`FileInteropAnalyzer.java:1013-1028`](../src/main/java/dev/cblang/semantic/FileInteropAnalyzer.java#L1013-L1028)
  - **Details:** Static non-1 start positions are rejected, while `START F KEY >= REC-KEY(WS-START:3)` passes semantic analysis (since `WS-START` is runtime-valued and may equal `1`). **Codegen cross-check:** [`FileIoInteropEmitter.java:1241-1252`](../src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java#L1241-L1252) enforces `start == 1` at runtime.

- **`[MEDIUM]` — `validateIndexedKey` allows a `GROUP` containing a subordinate `USAGE INDEX` item (`#6.8`)**
  - **Where:** [`DataDivisionValidator.java:1927-1935`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L1927-L1935)
  - **Details:** Elementary `USAGE INDEX` keys are rejected, while a group containing a `USAGE INDEX` child passes (raw comparison works mechanically on buffer bytes, but diverges from IBM 6.4 key rules).

- **`[MEDIUM]` `RESOLVED` (`PARTIAL`) — `CALL ... RETURNING` from a `String` skips `JUSTIFIED RIGHT` (`#7.2`)**
  - **Where:** [`SubprogramEmitter.java:1392-1395`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L1392-L1395)
  - **Details:** `emitCallResultAssign` emitted `em.emitWriteStmtAtOffset(retItem, retOffVar, "_rst" + retVar)` directly when `retVar instanceof String`.
  - **Verification nuance (`PARTIAL`):**
    - **`JUSTIFIED RIGHT` was broken:** `RIGHT-SHORT=[AB   ]`, `RIGHT-LONG=[ABCDE]` instead of `[   AB]` / `[DEFGH]`.
    - **Plain standalone `01 WS-PLAIN PIC X(5)` was NOT broken:** `DataDivisionValidator.java:359-364` promotes all valid `CALL RETURNING` targets to `StorageKind.BUFFER` (and `CALL RETURNING` rejects `hasRefMod()`), so `CblCodec.putAlpha` padded/truncated it (`PLAIN-SHORT=[AB   ] LEN=5`, `PLAIN-LONG=[ABCDE] LEN=5`).
  - **Resolution:** Applied `CblData.fixAlphaRight(strVar, retItem.length())` for `isJustifiedRight()` (and defensively `CblData.fixAlpha(strVar, retItem.length())` if `!retItem.isBufferBacked()`) before `emitWriteStmtAtOffset`.

- **`[MEDIUM]` `RESOLVED` — `BY VALUE` non-numeric parameter turns `null` `CblArg.ByObject` into `"null"` (`#7.3`)**
  - **Where:** [`SubprogramEmitter.java:748-764`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L748-L764) (compare `OMITTED` rejection at lines `673-678`)
  - **Details:** `String.valueOf(_bo{i}.value())` wrote `"null    "` when a Java caller passed `CblArg.byValue((Object) null)` for a `BY VALUE` `PIC X(n)` parameter. Verified: `P73.invoke(new CblArg[] { CblArg.byValue((Object) null) }, false)` printed `GOT=[null  ]` (no `CblLinkageException`).
  - **Resolution:** Guarded the branch with `_bo{i}.value() != null` so `null` throws `CblLinkageException`.

- **`[MEDIUM]` `RESOLVED` — `CORRESPONDING` (`MOVE`/`ADD`/`SUBTRACT`) recomputes variably located target offsets mid-statement (`#7.4`)**
  - **Where:** [`MoveArithmeticEmitter.java:184-191,1293-1300,1508-1515`](../src/main/java/dev/cblang/codegen/MoveArithmeticEmitter.java#L184-L191)
  - **Details:** When `pair.target()` was variably located after an ODO table inside `dstGroup`, `emitPathOffsetExpr` / `emitOffsetExpr` ran at emission time of each pair instead of using a pre-statement snapshot.
  - **Repro:** `MOVE CORR SRC TO DST` (`SRC`: `CNT=2, TAIL="NEW "`; `DST`: `CNT=4, TBL OCCURS 0 TO 5 DEPENDING ON CNT PIC X(2), TAIL="OLD "`) wrote `CNT=2` then wrote `TAIL` at post-mutation offset `5` (`1 + 2*2`), printing `DST-RAW=[21122NEW ]`; restoring `CNT=4` confirmed `AT-4-TBL34=[NEW ] TAIL=[OLD ]` (`TBL(3..4)` clobbered while `"OLD "` stayed untouched at offset `9`).
  - **Resolution:** Added `snapshotCorrespondingOffsets` to snapshot variably located source/target offsets before mutating any pair in each receiver group across `MOVE CORR`, `ADD CORR`, and `SUBTRACT CORR`.

- **`[MEDIUM]` `RESOLVED` — `cblang build --compile` overwrites existing `META-INF/cblang/programs` instead of merging (`#7.5`)**
  - **Where:** [`Main.java:1808-1827`](../src/main/java/dev/cblang/cli/Main.java#L1808-L1827)
  - **Details:** `writeProgramsIndex` emitted only the current build's units and line `1826` copied with `REPLACE_EXISTING`. Verified: sequential `cblang build --compile` of `a75.cbl` then `b75.cbl` into `-o out75` left `CLASSES: Proga.class Progb.class` but `INDEX: PROGB=Progb` (`PROGA` dropped).
  - **Resolution:** Merged existing `outputDir/META-INF/cblang/programs` entries into the new index on `build --compile` (after output-collision checks pass), letting current build units update matching keys while retaining previously compiled entries.

- **`[LOW / DEFENSIVE]` `RESOLVED` — `writeProgramsIndex` lacked a defensive check for intra-build uppercase `PROGRAM-ID` collisions (`#7.6`)**
  - **Where:** [`Main.java:2052-2076`](../src/main/java/dev/cblang/cli/Main.java#L2052-L2076)
  - **Details:** Re-verification noted that [`SemanticAnalyzer.analyzePrograms`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L252-L264) already rejects duplicate top-level `PROGRAM-ID`s via `NamingUtil.canonicalCobolKey(...)` before codegen; only a Unicode case-expansion mismatch (e.g., `"ß"` vs `"SS"`) could reach `entries.put(id, fqcn)`.
  - **Resolution:** Added a defensive duplicate-key check in `writeProgramsIndex` rejecting conflicting FQCNs for the same uppercase key within a single build.

### 2.2 Low-Severity Bugs

**Runtime (`cblang-runtime/`)**
- **`ReflectiveSubprogramAdapter` ignores `trySetAccessible()` return value and static `run()` (`#5.9` — `RESOLVED` alongside `#5.4`):** [`CblProgramRegistry.java:659,678-681`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L659) — now rejects static `run()` and checks `m.trySetAccessible()`.
- **`closeAll()` leaves closed non-`INITIAL` instances in `cached` (`#5.10`):** [`CblProgramRegistry.java:375-392`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L375-L392) — reusing a `CblRuntimeContext` after a top-level `callDirect` hits `STOP RUN` reuses stale `WORKING-STORAGE` with closed files.
- **`CblArg.Content` aliases caller bytes; `snapshotNumber` loses precision on custom `Number` subclasses (`#5.11`):** [`CblArg.java:60-83,111-115`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblArg.java#L60-L83) — `new CblArg.Content(slice)` does not defensively copy (unlike `CblArg.byContent`), and unknown `Number` subclasses fall back to `value.doubleValue()`.
- **`CblangConfig.RuntimeConfig` skips blank/case-duplicate `programs` checks (`#5.12`):** [`CblangConfig.java:113-119`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java#L113-L119); [`CblProgramRegistry.java:78-84`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java#L78-L84) — direct Java construction allows blank keys or case-only duplicates (TOML `getStringMap` also does not reject quoted blank keys `""`), and `CblProgramRegistry` silently skips blanks and overwrites duplicates in map iteration order (`LinkedHashMap` via `copyNonNullStringMap`).
- **`CblRuntimeContext.Builder.config()` mixes overwrite and merge semantics (`#5.13`):** [`CblRuntimeContext.java:882-895`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java#L882-L895) — `.config(c1).config(c2)` overwrites `configFileBackend`/`configEncoding` (even to `null`) while merging `configFiles`/`configPrograms`.
- **`CblProgramNames.RUNTIME_SHADOWED_TYPES` omits `CblProgramNames` itself (`#5.14`):** [`CblProgramNames.java:119-150`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramNames.java#L119-L150) — harmless unless generated code imports `CblProgramNames` unqualified.
- **`CblCodec.zonedLongToAlpha` / `zonedDecToAlpha` lack `CblEncoding` overloads (`#5.15`):** [`CblCodec.java:579-591`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCodec.java#L579-L591) — safe today because [`MoveArithmeticEmitter`](../src/main/java/dev/cblang/codegen/MoveArithmeticEmitter.java#L212-L215) (call sites `212-215`/`333-336`; `emitPlainNumericRawAlpha` at `374`) leaves `rawBytes = false`, so `putAlpha(..., encoding)` transcodes ASCII zoned characters into EBCDIC `037`/`1047`; latent risk if a future caller pairs `zoned*ToAlpha` with `putRawAlpha`.
- **Minor Javadoc / `equals` drift (`#5.16`):** [`CblRuntimeContext.java:40-49`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java#L40-L49) Javadoc omits `-Dcblang.encoding`, `CBLANG_ENCODING`, `[runtime.programs]`, and default `"ascii"`; `CblProgramRegistry.callDirect` Javadoc omits returning `null` on top-level `CblStopRun`/`CblExitProgram`; [`CblCollation`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCollation.java) lacks `equals`/`hashCode` (`CblCollationTest:19` passes only via singleton identity).

**Frontend & Semantic**
- **Cascading error on `ALSO` after `THRU` in `ALPHABET` (`#6.9`):** [`EnvironmentDivisionParser.java:418-422`](../src/main/java/dev/cblang/parser/EnvironmentDivisionParser.java#L418-L422) leaves `ALSO` unconsumed, producing a second `"Expected literal or ordinal..."` diagnostic.
- **Unreachable dead-code guard for `Missing required END PROGRAM` (`#6.10` — reclassified from duplicate diagnostic):** [`Parser.java:141-149`](../src/main/java/dev/cblang/parser/Parser.java#L141-L149) cannot fire alongside [`Parser.java:439-445`](../src/main/java/dev/cblang/parser/Parser.java#L439-L445) because top-level `parseProgram(true, false, ...)` only breaks before `EOF` immediately after setting `seenEndProgram = true` (`266`/`281`); any subsequent `IDENTIFICATION DIVISION` without `END PROGRAM` is absorbed as a nested child (`285-303`). Dead code only.
- **Missing `LOW-VALUE`/`HIGH-VALUE` figurative constants in `ALPHABET` (`#6.11`):** [`EnvironmentDivisionParser.java:471-493`](../src/main/java/dev/cblang/parser/EnvironmentDivisionParser.java#L471-L493) handles `SPACE`, `ZERO`, `QUOTE`, strings, and ordinals, but not `LOW-VALUE(S)`/`HIGH-VALUE(S)`.
- **`isInvertedConditionRange` inconsistent for `STANDARD_1`/`STANDARD_2` (`#6.12`):** [`DataDivisionValidator.java:2224-2226`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L2224-L2226) calls `.compare(lowStr, highStr)` directly instead of `isInvertedWithCollation(...)` (harmless while `STANDARD_1`/`STANDARD_2` alias `NATIVE_ASCII` at `CblCollation.java:14-16`).
- **Outdated `RECORD VARYING DEPENDING ON` diagnostic wording (`#6.13`):** [`DataDivisionValidator.java:1687-1692`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L1687-L1692) says `"must be defined in WORKING-STORAGE SECTION, not FILE SECTION"` even though `LOCAL-STORAGE` and `LINKAGE` are accepted.
- **Intentional Phase 4 scope restrictions vs IBM 6.4 (`#6.14`, `#6.15`):** Single-target `CANCEL` ([`ControlFlowFileIoParser.java:1785-1801`](../src/main/java/dev/cblang/parser/ControlFlowFileIoParser.java#L1785-L1801); matches `docs/phase-4-design.md:128`) and rejecting `IS GLOBAL` on level `77` `WORKING-STORAGE` ([`DataDivisionValidator.java:900-909`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L900-L909); matches `docs/phase-4-design.md:142`).
- **`SymbolTable.ownerHops` / `equals` (`#6.16`):** [`SymbolTable.java:194-240,404-415`](../src/main/java/dev/cblang/semantic/SymbolTable.java#L194-L240) performs a linear scan per lookup and `equals`/`hashCode` ignores `parent`.
- **`EnvironmentDivisionParser` recovery guards (`#6.17` — corrected line targets):** [`EnvironmentDivisionParser.java:668`](../src/main/java/dev/cblang/parser/EnvironmentDivisionParser.java#L668) (`parseSelectEntry`) and [`916`](../src/main/java/dev/cblang/parser/EnvironmentDivisionParser.java#L916) (`recoverSelectEntry`) check `TokenType.WORKING_STORAGE` without `!(p.at(TokenType.IDENT) && p.atOffset(1, TokenType.SECTION))` (the earlier-cited lines `193,227,289,317,391,512` already include that check and are equivalent to `!p.isDataSectionStart()`).

**Codegen & CLI**
- **Single batched `.cbl` file silently picks first program as `Main-Class` in `--jar` (`#7.7`):** [`Main.java:433`](../src/main/java/dev/cblang/cli/Main.java#L433) picks `generatedUnits.get(0)` with no warning (unlike multi-file `build --jar A.cbl B.cbl` at lines `1862-1869`, which omits `Main-Class` and warns).
- **Unreachable dead code in `emitAlphaCompareOperand` (`#7.8` — reclassified from double-evaluation bug):** [`ControlFlowExprEmitter.java:2094-2102,2110-2116`](../src/main/java/dev/cblang/codegen/ControlFlowExprEmitter.java#L2094-L2102) are unreachable because [`emitComparison`](../src/main/java/dev/cblang/codegen/ControlFlowExprEmitter.java#L1909-L1938) intercepts every non-space, non-null `FigurativeLiteral` paired with `isDynamicAlphaOperand` before calling `emitAlphaCompareOperand`, evaluating dynamic alpha operands once. Dead code only.
- **Extra wrapper allocation on `new MyInitialProg(ctx).call(...)` (`#7.9`):** [`RecordViewEmitter.java:1202`](../src/main/java/dev/cblang/codegen/RecordViewEmitter.java#L1202) allocates buffers/`CblFile` instances on the wrapper, then allocates a fresh inner instance per `.call(...)` (safe since `invoke()` closes inner files).
- **Typed `call(...)` overloads cannot write back elementary `BY REFERENCE` params (`#7.10`):** [`RecordViewEmitter.java:1274-1330`](../src/main/java/dev/cblang/codegen/RecordViewEmitter.java#L1274-L1330) — expected due to Java immutability (`long`/`String`/`BigDecimal`/`Object`); raw `CblSlice`/`CblObjectRef` overloads support write-back (see §4 doc note).
- **Duplicated `escapeJavaString` quote-stripping boilerplate (`#7.11`):** [`SubprogramEmitter.java:537-538,921-922,1306-1307`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L537-L538).
- **Over-broad `catch (CblStopRun)` in `emitSubprogramRunBody` (`#7.12`):** [`SubprogramEmitter.java:362-366`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java#L362-L366) catches `CblStopRun` when `em.emittedExitProgram` is true even without `CALL`/`STOP RUN` (harmless dead catch).
- **`INVOKE` return `copyBackBytes` recomputes offset/length post-call (`#7.13`):** [`FileIoInteropEmitter.java:434-446`](../src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java#L434-L446) (unlike `BY REFERENCE` params at `183-215`, which snapshot pre-call).

---

## 3. Architectural Findings & Maintainability

1. **Monolithic File Growth Across All Layers**
   - **Runtime:** [`CblangConfig.java`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java) (`1,090` lines), [`CblRuntimeContext.java`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java) (`933`), [`CblProgramRegistry.java`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java) (`773`).
   - **Frontend & Semantic:** [`ProcedureStatementAnalyzer.java`](../src/main/java/dev/cblang/semantic/ProcedureStatementAnalyzer.java) (`3,489`), [`Parser.java`](../src/main/java/dev/cblang/parser/Parser.java) (`3,132`, even after extracting `EnvironmentDivisionParser` at `925`), [`DataDivisionValidator.java`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java) (`2,662`), [`SemanticAnalyzer.java`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java) (`1,959`). Extracting `CallCancelAnalyzer` and `AlphabetValidator` would reduce coupling cleanly.
   - **Codegen & CLI:** [`MoveArithmeticEmitter.java`](../src/main/java/dev/cblang/codegen/MoveArithmeticEmitter.java) (`3,571`), [`Main.java`](../src/main/java/dev/cblang/cli/Main.java) (`2,467`), [`JavaCodeGenerator.java`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java) (`2,439`), [`ControlFlowExprEmitter.java`](../src/main/java/dev/cblang/codegen/ControlFlowExprEmitter.java) (`2,149`), [`SubprogramEmitter.java`](../src/main/java/dev/cblang/codegen/SubprogramEmitter.java) (`1,511`), [`RecordViewEmitter.java`](../src/main/java/dev/cblang/codegen/RecordViewEmitter.java) (`1,370`), [`FileIoInteropEmitter.java`](../src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java) (`1,334`), [`StringTableEmitter.java`](../src/main/java/dev/cblang/codegen/StringTableEmitter.java) (`1,138`).

2. **[`CblProgramRegistry`](../cblang-runtime/src/main/java/dev/cblang/runtime/call/CblProgramRegistry.java) Multi-Responsibility & Duplicated Lifecycle Logic**
   - Bundles 6 responsibilities: canonicalization/naming bridge, run-unit cache & lifecycle, 5-tier classloader/SPI resolution, `META-INF/cblang/programs` parsing/`WeakHashMap` caching, `ReflectiveSubprogramAdapter`, and `ACTIVE_REFLECTIVE` tracking. Splitting index loading/caching and `ReflectiveSubprogramAdapter` into package-private collaborators would reduce coupling.
   - Activation/cleanup logic is duplicated across `call()` (`188-213`), `callDirect()` (`237-267`), and `enterMain()`/`exitMain()` (`289-328`).

3. **Duplicated Helpers & Tight Mutable Emitter State**
   - [`CblCollation.custom()`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCollation.java#L109-L257) duplicates the `assigned/weights/minRank/maxRank/lowChar/highChar` block 6 times.
   - [`RecordViewEmitter`](../src/main/java/dev/cblang/codegen/RecordViewEmitter.java#L406-L501) (`997-1024`: `emitViewInitNode`/`emitViewInitBody`/`emitViewLengthExpr`) mirrors [`JavaCodeGenerator`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2039-L2126) (`1154-1193`: `emitInitBufferNode`/`emitInitBufferNodeBody`/`emitLengthExpr`); `emitOffsetExpr` (`JavaCodeGenerator.java:1030-1071`) duplicates `emitOffsetExprForZeroBased` (`1073-1107`); `CblArg[]` marshaling is split across `RecordViewEmitter.java:1160-1196` and `SubprogramEmitter.java:1007-1195`.
   - Emitters mutate shared `Emitter` fields (`encodingOverride`, `currentBuf`, `initContext`, `usesCollation`, `usesRawTypes`) across sibling emitters via `try/finally` save/restore; an immutable emit context or scoping helper would reduce fragility.

4. **AST Traversal Duplication & Subprogram Flag Notes**
   - [`Program.containsExitProgram`](../src/main/java/dev/cblang/ast/Program.java#L223-L275) manually switches over compound `Statement` variants, duplicating traversal patterns in [`DataDivisionValidator.collectBufferPromotionTargets`](../src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L329-L596) (which uses reflection over record components at `576-594`) and statement analyzers.
   - Verified safe: `Program.hasSubprogramFeatures()` ([`Program.java:207-221`](../src/main/java/dev/cblang/ast/Program.java#L207-L221)) omits `GOBACK`, but [`ControlFlowExprEmitter.java:92-103`](../src/main/java/dev/cblang/codegen/ControlFlowExprEmitter.java#L92-L103) checks `isSubprogramInvocation(this)` for reflective subprograms. `hasCalls` not being propagated from nested programs is also safe because nested programs are only reachable via `CALL` from their parent.

5. **Emitted Java Verbosity**
   - `SubprogramEmitter.emitBindUsingParam` generates large per-parameter `if/else if` ladders; runtime helpers on `CblArg` / `CblSlice` would shrink emitted classes.

### Assessment of `f46276d`
- **Landed cleanly:** `CblProgramNames` extraction (parity-tested), `CblSubprogram.invoke` Javadoc on `CblExitProgram`, `CblCodec.putAlpha` / `CblInterop.stringToBytes` simplification via `CblEncoding.ASCII` (intentional strictness change: now rejects chars `> U+00FF` instead of `(byte)` / ISO-8859-1 truncation), `ReflectiveSubprogramAdapter` `!(target instanceof AutoCloseable)` guard, `OffsetExpr.java:85`, `DataDivisionValidator.java:241-258`, `ProcedureStatementAnalyzer.java:3031-3043` / `3393-3397`, `EnvironmentDivisionParser.java` extraction (+ `Parser.java:555` lookahead fix), `ClassFileInspector.java:167-172`, `ControlFlowExprEmitter.java:1612`, and `RecordViewEmitter.java` fixes.
- **Partial / unaddressed at `f46276d`:** `DataDivisionValidator.java:2227-2244` fixed `HIGH-VALUE`/`LOW-VALUE` under `EBCDIC`/`CUSTOM` but left `STANDARD_1`/`STANDARD_2` bypassing the helper (`#6.12`) and empty `THRU` literals crashing (`#6.1`, now resolved). `callDirect` + `callDepth` fixed top-level `CblStopRun` and double-close on `IS INITIAL` but left duplicate-instance orphan files (`#5.1`, now resolved), static `ACTIVE_REFLECTIVE` (`#5.3`, now resolved), unchecked `trySetAccessible()` (`#5.9`, now resolved), and stale `cached` entries after `closeAll()` (`#5.10`).

---

## 4. Documentation, Build & Test Hygiene

### 4.1 Documentation Drift

- **[phase-4-design.md](phase-4-design.md)**
  - Line `77`: States `_Frame` holds `RETURN-CODE` and dispatcher state; actually `RETURN-CODE` lives on `_cblCtx` and dispatcher state is local in `_cblExec` (`SubprogramEmitter.java:223-265`) (`#7.14`).
  - Line `153`: `CblArg` summary omits `ContentValue(Number)` and `ByObject(Object)` (`CblArg.java:12-21`).
  - Line `161`: Credits `NamingUtil.toPascalCaseClassName(programId)` for Tier 6 fallback; runtime delegates to `CblProgramNames.toPascalCaseClassName(programId)` (`CblProgramRegistry.java:638-639`; `NamingUtil.java:42-43` delegates there too).
  - Lines `170`, `173-174`: Says `01 PAY-REQUEST` → `PayRequestView` or `<PascalName>`; `NamingUtil.resolveUniqueViewClassName` (`NamingUtil.java:63-79`) always appends `View` (plus numeric suffix on collision). Also omits that `new <ViewClass>()` runs `emitRootViewNumericInit` (`RecordViewEmitter.java:112`) after space-filling.
  - Lines `189-190`: Worth explicitly stating typed `call(...)` overloads cannot write back immutable elementary `BY REFERENCE` params (use raw `CblSlice`/`CblObjectRef` overloads) (`#7.10`).
  - Line `203`: Mentions substitution-byte replacement, but `CblEncoding.java:106-113,139-146` strictly throws `IllegalArgumentException` for chars `> U+00FF`.
  - Line `233`: Claims `LINE SEQUENTIAL` transcodes "host UTF-8/ISO-8859-1 text lines"; implementation uses `ISO_8859_1` only (`#5.8`).
  - Lines `246-247`: Says `CblCollation` maps "each single-byte code point in the active `CblEncoding`" to rank `0..255`; `weights` is indexed by ISO-8859-1/Latin-1 `char` code (`0..255`) (`CblCollation.java:6,260,309`), and `EBCDIC` specifically uses `IBM_037` (`CblCollation.java:96-98`).
  - Line `273`: States ODO counts clamp to `[minTimes, maxTimes]`; codegen intentionally clamps to `[0, maxTimes]` for Decision #10 (`JavaCodeGenerator.java:1203`, `RecordViewEmitter.java:1045`) (`#7.14`).
  - Line `350`: Says "multi-unit `cblang run`" emits `META-INF/cblang/programs`; `Main.java:2020` emits it on *all* `cblang run` invocations (including single-unit).
  - *(Verified accurate: `CBLI` v2, `CblFileHandle.startIndexed(..., keyPrefixLength, op)`, `CompilationUnit` 1-arg ctor, `MAX_RECORD_BUFFER_BYTES = 16_000_000`, `private static final class` nested programs, `--encoding` rejected on `build`, 4-tier `CblRuntimeContext` precedence, `CblEncoding` aliases.)*

- **[README.md](../README.md)**
  - Line `95`: Heading still reads `### Phase 3 compatibility boundaries`, though line `98` documents Phase 4 Complex ODO and `CALL BY REFERENCE`/`RETURNING`/`BY CONTENT`.
  - Line `91`: Packaging paragraph documents `META-INF/cblang/cblang.toml` and `default-profile` / `CBLang-Default-Profile`, omitting `META-INF/cblang/programs` (which appears only at lines `38` & `171`).
  - Line `111`: Case-only duplicate rejection list mentions `[runtime.files]` and `[copybooks.libraries]`, omitting `[runtime.programs]` (`CblangConfig.java:850-856`).
  - Line `107`: Zero-width ODO `WRITE` says "space-filled" without noting active `encoding.spaceByte()` under EBCDIC.
  - Line `68` (and [`CliOptions.java:519`](../src/main/java/dev/cblang/cli/CliOptions.java#L519)): `--encoding <ascii|ibm-037|ibm-1047>` omits accepted aliases (`iso-8859-1`, `latin1`, `8859_1`, `cp037`, `ibm037`, `cp1047`, `ibm1047`).
  - *(Verified accurate: `Gradle 9.9.4` matches `gradle/wrapper/gradle-wrapper.properties:3`; CLI flags match `CliOptions.java`.)*

- **[AGENTS.md](../AGENTS.md) & `cblang-qodana` Skill**
  - [`AGENTS.md:19`](../AGENTS.md#L19): `src/e2eTest/` list omits `CblangCliHarness` (all other enumerated packages match disk). Line `15` (`semantic/`) is a representative subset; line `29` tags match (`SubprogramE2eTest` shares `@Tag("scenarios")`).
  - `cblang-qodana` skill still cites `Milestone34Test` and `Phase3Milestone4E2eTest` (renamed in `38a7081` to `JavaInteropCodegenTest` / `JavaInteropE2eTest`).

### 4.2 Test Hygiene & Coverage Gaps

- **Status:** No `@Disabled`/`@Ignore` tests in Phase 4 suites (existing `@DisabledOnOs(OS.WINDOWS)` only in `CliTest.java` ×18 and `JavaCodeGeneratorTest.java:5107`). All 14 spec suites carry `@Tag("spec")` and all 6 E2E suites carry domain tags.
- **Oversized "kitchen-sink" test methods** (baseline `f46276d` counts; hard to localize failures):
  - [`CobolSubprogramSpecTest.java`](../src/test/java/dev/cblang/spec/CobolSubprogramSpecTest.java) (`3,003` LOC, 26 tests): `longBackedReturningAndByContentValueApplyCobolMoveSemantics` (`306` lines, `:1102`), `phase4CallReturnCodeNullShadowingAndAutoCloseable` (`296`, `:2645`), `duplicateByReferenceObjectRefSharesHolderAndPreservesMutations` (`276`, `:2367`), `aliasedObjectRefByRefAndReturningPrefersReturningValue` (`244`, `:2121`), `atomicAndAdderNumbersPreserveExactPrecisionOnReturningAndByValue` (`201`, `:1410`), `linkageObjectRefSubprogramsCompileWithXlintAllWerror` (`196`, `:1706`).
  - [`NestedAndTypedApiSpecTest.java`](../src/test/java/dev/cblang/spec/NestedAndTypedApiSpecTest.java) (`1,214` LOC, 12 tests): `phase4RecordViewAndDirectCallRegressions` (`197` lines, `:963`).
  - [`CblProgramRegistryTest.java`](../cblang-runtime/src/test/java/dev/cblang/runtime/call/CblProgramRegistryTest.java) (`789` LOC, 10 tests): `tier6NamingParityNoArgCtorErrorsBomServiceDedupInitialSingleCloseAndEnterMain` (`144` body / `145` incl. `@Test`, `:370`), `concurrentNonRecursiveResolutionClosesDuplicateAndCleansThreadLocalAndBomAndMutableNumber` (`133` body / `134` incl. `@Test`, `:516`).
  - [`LocalIndexedHandlePrefixAndKeysTest.java`](../cblang-runtime/src/test/java/dev/cblang/runtime/io/LocalIndexedHandlePrefixAndKeysTest.java) packs prefix/raw-key/gate/optional-empty/default-method checks into 2 tests.
- **Duplicated compilation boilerplate:** `CobolSubprogramSpecTest`, `NestedAndTypedApiSpecTest`, `ComplexOdoSpecTest`, and `CobolEncodingCollationSpecTest` each hand-roll `DiagnosticBag` and `URLClassLoader` (with `CobolSubprogramSpecTest` and `CobolEncodingCollationSpecTest` calling `JavaSourceCompiler.compile(...)`, and `CobolSubprogramSpecTest`, `NestedAndTypedApiSpecTest`, and `ComplexOdoSpecTest` each duplicating `ToolProvider.getSystemJavaCompiler()` `compileWithXlintAllWerror`) instead of sharing a multi-program helper alongside `CobolTestHarness`.
- **Key remaining coverage gaps** *(P0/P1 regression tests for `#5.1`–`#5.4`, `#5.6`, `#6.1`–`#6.4`, `#6.6`, `#7.1`–`#7.5` now added)*:
  - *Runtime:* `CblProgramRegistry` (`META-INF/cblang/programs` duplicate/malformed/shadowing/poisoned `IOException`, static `run()`); `CblRuntimeContext` (`cblang.profile` overriding base `encoding`, `cblang.noConfig=true` with env/prop encoding, blank `cblang.encoding=""`, `Builder.config` chaining); `CblangConfig` (`RuntimeConfig` invalid encoding/blank/duplicate `programs`, profile invalid-encoding line number); `CblCodec` (EBCDIC `Long.MIN_VALUE`, negative-zero truncation for sign modes 2–4, invalid separate/low-nibble/alt-zone `isZonedNumeric`, `null` encoding on zoned/`getAlpha`); `CblCollation`/`CblData` (`ALSO` at edges/`SingleOrdinal`, chars `> 0xFF`, empty/null custom list, `cmpFigurativeToFigurative` non-ASCII); `CblInterop` (`RefSliceTracker` `IBM_1047` `0x40` pad, 2-arg `bytesToString(null, encoding)` and `IBM_037` `[]`); `LocalFileBackend` (`LINE SEQUENTIAL` `IBM_037`/`IBM_1047` `[]^¬` & `\n`, UTF-8 multi-byte, variable-length prefix `START`, `CBLI` v1→v2 under EBCDIC); `CblArg` (`Content` aliasing, custom `Number`).
  - *Frontend / Semantic:* `CALL BY REFERENCE` ref-mod (`#6.5`), dynamic `START KEY` ref-mod (`#6.7`), `ALSO` after `THRU` and `LOW-VALUE`/`HIGH-VALUE` in `ALPHABET` (`#6.9`, `#6.11`).
  - *Codegen / CLI:* Single batched `.cbl` `--jar` `Main-Class` (`#7.7`), `05 CLASS` `getClass2()`, `INVOKE` returning into dynamic ODO buffer (`#7.13`).
  - *E2E (`src/e2eTest/`):* `ibm-037` is never exercised (`ascii` and `ibm-1047` only, `RealWorldScenariosE2eTest.java:990`); `CBLANG_ENCODING` and `cblang.toml` `[runtime].encoding` / `[profile.<name>.runtime].encoding` precedence lack CLI E2E tests; `ServiceLoader<CblSubprogramProvider>`, `CANCEL`, `IS INITIAL`, and `IS RECURSIVE` lack `SubprogramE2eTest` scenarios.

---

## 5. Suggested Follow-Up Fix Order

| Priority | Status | Action | Findings |
| :--- | :--- | :--- | :--- |
| **P0 — Crashes & State/Heap Safety** | **Done** | Guard empty `ALPHABET THRU` literals in `DataDivisionValidator` / `SemanticAnalyzer`; add runtime `elementType` guard on `CblObjectRef` widening; wrap Tier 5 `ServiceLoader` `RuntimeException` in `CblCallException`; reject duplicate non-`INITIAL` instances in `callDirect`; stop nested `CALL` from stealing outer `NOT ON OVERFLOW` / `NOT ON EXCEPTION`. | `#6.1`, `#7.1`, `#5.2`, `#5.1`, `#6.2` |
| **P1 — Correctness & Data Integrity** | **Done** | Snapshot dynamic offsets before `CORRESPONDING` loops; fix `JUSTIFIED RIGHT` (and defensive non-buffer string width) on `CALL RETURNING`; reject `null` `CblArg.ByObject` on non-object `BY VALUE`; make `activeReflective` instance-scoped; load Tier 6 with `initialize = false`; add `enterMain` non-`RECURSIVE` guard; reject `BY REF` → `BY VALUE` (preserving intentional `BY CONTENT` → `BY VALUE`), `P`-scaled ODO objects, and skip `topByIdKey` fallback on non-visible nested/ancestor calls; merge `build --compile` `META-INF/cblang/programs` and guard intra-build duplicate keys. | `#7.4`, `#7.2`, `#7.3`, `#5.3`, `#5.4`, `#5.6`, `#6.3`, `#6.6`, `#6.4`, `#7.5`, `#7.6` |
| **P2 — Spec Alignment & Hardening** | Open | Avoid poisoning `indexCache` on `IOException`; decide `IS INITIAL` concurrency contract; align `LINE SEQUENTIAL` encoding behavior with docs; fix `closeAll()` cache clearing, `CblArg.Content` defensive copy, and `CblangConfig`/`Builder.config()` validation; clean up remaining Low parser/codegen/runtime items (`#5.14`–`#5.16`, `#6.8`–`#6.17`, `#7.7`–`#7.13`). *(Note: `#5.9` resolved alongside `#5.4`; `#6.10` and `#7.8` are dead-code cleanups only.)* | `#5.5`, `#5.7`–`#5.8`, `#5.10`–`#5.16`, `#6.5`, `#6.7`–`#6.17`, `#7.7`–`#7.13` |
| **P3 — Docs & Test Hygiene** | Open | Sync `docs/phase-4-design.md`, `README.md`, `AGENTS.md`, and `cblang-qodana` skill; add remaining `ibm-037` / config-precedence / `SubprogramE2eTest` E2E coverage; split oversized spec/runtime tests and extract a shared multi-program compilation helper. | §4 |
| **P4 — Decomposition (Post-Stabilization)** | Open | Split `CblProgramRegistry` collaborators, extract `CallCancelAnalyzer` / `AlphabetValidator`, deduplicate `CblCollation.custom()` and `RecordViewEmitter`/`JavaCodeGenerator` init/offset helpers, and narrow mutable `Emitter` state. | §3 |
