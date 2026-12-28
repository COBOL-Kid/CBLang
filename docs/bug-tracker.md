# CBLang — Cross-Run Bug & Whack-a-Mole Tracker

> **Purpose:** Persistent cross-run ledger of bugs, regressions, and incomplete fixes across review and testing passes (Phase 3 through Phase 4 Passes 1–6 and onward). When multiple bugs cluster around the same subsystem or invariant, this tracker makes the pattern visible immediately so we step back and fix the underlying abstraction instead of playing whack-a-mole.

---

## 1. "Step Back" Escalation Policy

Point patches are appropriate for isolated typos or single-site oversights. They become harmful when the same subsystem or invariant leaks across multiple passes.

**Escalation trigger (3-Strike Rule):**
- Stop point-patching and trigger an architectural step-back whenever **either**:
  1. Any subsystem, class, or language invariant accumulates **3 or more follow-on / incomplete fixes across review runs**, **or**
  2. A single review pass uncovers **2 or more regressions or incomplete edge cases** originating from a prior fix in the same area.

**Required step-back procedure before adding more features or patches:**
1. **Name the broken invariant:** Identify the single rule being re-implemented inconsistently across call sites (e.g., *effective vs. max ODO length*, *`WeakHashMap` value non-pinning*, *handler-clause scope ownership*, *mutating-existing-file open modes*, or *activation-local vs. instance state in `RECURSIVE` programs*).
2. **Centralize or decompose:** Extract a single authoritative helper or collaborator (and enforce the invariant structurally via types, shared methods, or single-pass validation) rather than layering another `if` guard onto one call site.
3. **Add a matrix/invariant test:** Cover all combinations of the invariant (not just the single bug reproducer) so future edits break loudly when an edge case is missed.
4. **Record the retrospective below:** Update the matching Hotspot Cluster (or open a new one) with the pass trail, root cause, structural guardrail, and watch items for the next phase.

---

## 2. Whack-a-Mole Hotspot Clusters (Root-Cause Retrospectives)

### Cluster A — Complex ODO Effective vs. Max Length & Sibling Boundaries

- **Historical pass trail:**
  - *Pass 1:* `#6.6` (`P`-scaled ODO objects allowed), `#7.4` (`CORRESPONDING` recomputed variably located offsets mid-statement), `#7.13` (`INVOKE ... RETURNING` recomputed dynamic ODO offset/length post-call).
  - *Pass 2:* `#9.6` (`findPrefixKey` accepted groups containing subordinate ODO), `#9.10` (`OCCURS KEY IS` accepted subordinate ODO), `#9.13` (cross-dynamic-root ODO init missed ancestor group `VALUE`), `#9.14` (`RecordView` omitted `FILLER` groups).
  - *Pass 3:* `#12.7` (`RecordViewEmitter` `set<Cond>()` `isRoot &&` gate truncated nested ODO sub-groups).
  - *Pass 4:* `P1-2` (receiving internal-ODO sub-group followed by nonsubordinate sibling overwrote sibling), `P1-3` (`INSPECT` on internal-ODO group used max length instead of effective length), `P1-10` (`INITIALIZE` ODO skip alignment with IBM 6.4), `P1-11` (missing ODO same-`DATA DIVISION`, `GLOBAL` object, and `FD` `01` sibling overlap checks), `P2-9` (mixed internal+external ODO receiving groups), `P2-10` (`REDEFINES`-aliased cross-root ODO pre-init), `P2-11` (`isDynamicOdoGroup` via `hasVariableElementLength()`), `P2-17` (variably located `VALUE` warning).
  - *Pass 5:* `P5-P1-13` (`CALL BY REFERENCE` on sibling-followed ODO group + `RecordView` sub-view `.slice()` crashed with `CblLinkageException` because callee validated static max `minLen`), `P5-P1-14` (`CALL RETURNING` into sibling-followed ODO group used static max length and overwrote sibling), `P5-P1-8` (ODO storage-overlap check used single-element `byteLength()` and static max `byteOffset()`, missing `FD` sibling overlaps), `P5-P1-9` (`buildFileTable` `min01LenForKeys` used max ODO `rec.byteLength()` instead of `minElementByteLength(rec)`), `P5-P2-8` (`VALUE` warning missed ODO subjects/subordinates/variable-element tables), `P5-P2-11` (still-open `#7.13` `INVOKE RETURNING` dynamic offset snapshot), and `RecordView` variably located sub-view eager `_offset` capture.
  - *Pass 6 (3-Strike Escalation):* `P6-P1-1` (caller→callee→statement seam: receiving writes and forwarded `CALL`s on `LINKAGE` ODO groups ignored bound `CblSlice` `<buf>Len`, crashing `CALL RETURNING` / tight `RecordView.slice()` with `IndexOutOfBoundsException`, silently overwriting caller siblings on `CALL BY REFERENCE`, and leaking siblings on 2-hop re-forwarding), `P6-P2-1` (all 5 receiving reference-modification sites on ODO groups used static max length instead of current actual ODO length), `P6-P2-2` (`buildFileTable` checked static max `rec.byteLength()` instead of `rec.minElementByteLength()` against non-`DEPENDING ON` `RECORD IS VARYING` min bound), `P6-P2-3` (defense-in-depth `INVOKE ... RETURNING` `PLAIN` ref-mod snapshot; `FileInteropAnalyzer` already rejects `INVOKE RETURNING` ref-mod per IBM 6.4), `P6-P3-1` (subordinate external-ODO `RecordView.slice()` returned static max `allocBytes`), and `P6-P3-2` (`CALL RETURNING` ODO deferred length check fired on stale pre-call counter bytes before callee initialized out-parameter).
- **Why point fixes kept leaking:**
  - Every emitter (`MOVE`, `INSPECT`, `INITIALIZE`, `CALL BY REFERENCE`, `CALL RETURNING`, `INVOKE RETURNING`, `RecordView`, ref-mod sites) and validator (`resolveOdoDimensions`, `buildFileTable`) independently chose among single-element `byteLength()`, three divergent min-length helpers, static max `totalLengthExpr().maxBytes()`, and runtime `emitGroupEffectiveByteLengthExpr()`.
  - Caller-side fixes (`P1-2` passing active slice length, `P5-P1-13`/`P5-P1-14` staging tight slices) were not closed across callee receiving statements and 2-hop `CALL` forwarding because `LINKAGE` length emission never clamped to the bound `<buf>Len`, and receiving ref-mod sites passed `receiving = true`.
- **Structural fix / guardrail applied in Passes 5–6:**
  - *Pass 5:* Computed the full runtime storage envelope `[minStartOffset, maxEndOffset)` of the outermost `OCCURS` ancestor in `resolveOdoDimensions`, switched `min01LenForKeys` to minimum element length, unified `WORKING-STORAGE`/`LOCAL-STORAGE` buffer initialization in `JavaCodeGenerator`, extended Format-1 `VALUE` warnings across all ODO forms, and switched variably located `RecordView` sub-views to lazy offset computation.
  - *Pass 6 (3-Strike Step-Back):*
    - Replaced ad-hoc `emitGroupEffectiveByteLengthExpr` / `SubprogramEmitter.emitReferenceSliceLengthExpr` with a single authoritative `EffectiveLengthMode` (`ACTUAL`, `RECEIVING`, `REFERENCE_SLICE`, `UNCLAMPED_ACTUAL`) + `JavaCodeGenerator.Emitter.emitEffectiveByteLengthExpr(item, offExpr, mode)`, clamping every non-`UNCLAMPED_ACTUAL` `LINKAGE` buffer-backed length to remaining bound slice capacity `Math.max(0, (<buf>Off + <buf>Len) - off)` and routing all 5 receiving ref-mod sites (`emitRead`, `emitWriteStmt`, `emitBufferRefModSlice`, `INVOKE RETURNING`, `snapshotUnstringReceiver`) through `EffectiveLengthMode.ACTUAL`.
    - Consolidated all ODO minimum-length calculations into `LengthExpr.minBytes()` (declared COBOL min via `dim.minTimes()`) and `LengthExpr.minRuntimeBytes()` (`0`-clamped runtime min), exposed via `ResolvedDataItem.minElementByteLength()`, `minTotalByteLength()`, and `minPossibleElementByteLength()` (removing duplicate private helpers in `DataDivisionValidator` and `JavaCodeGenerator`).
    - Updated `buildFileTable` non-`DEPENDING ON` `RECORD IS VARYING` validation to check `rec.minElementByteLength() < minLen || rec.byteLength() > maxLen` (preserving Phase 3 `DEPENDING ON` wider-buffer compatibility), made external-ODO subordinate `RecordView.slice()` throw `UnsupportedOperationException`, removed pre-call `deferredOdoChecks` on `CALL RETURNING` out-parameters (retaining pre-bind `minPossibleElementByteLength()` and bound `<buf>Len` clamping), and moved `INVOKE RETURNING` ref-mod `start`/`length` pre-call snapshots outside `isBufferBacked()` as defense-in-depth alongside dynamic subscript/ODO regression tests.
    - Added comprehensive matrix test `ComplexOdoSpecTest.clusterAOdoLinkageSiblingRefModAndViewSliceMatrix` across `ASCII`, `IBM_037`, and `IBM_1047`.
- **What to watch next:**
  - Phase 5 `OCCURS ... TO UNBOUNDED`, `SORT`/`MERGE` `SD` variable records, and `POINTER`/`ADDRESS OF` over variably located items. Never read `item.byteLength()` or `item.byteOffset()` in a new statement/validator without routing through `emitEffectiveByteLengthExpr(..., EffectiveLengthMode)` or `ResolvedDataItem.minElementByteLength()` / `minPossibleElementByteLength()`.

---

### Cluster B — `CblProgramRegistry` Discovery, `ClassLoader` Lifetime & Cache Lifecycle

- **Historical pass trail:**
  - *Pass 1:* `#5.1` (`callDirect` orphaned open files & diverged `WORKING-STORAGE` on duplicate instances), `#5.2` (Tier 5 `ServiceLoader` unwrapped `RuntimeException`), `#5.3` (static `ACTIVE_REFLECTIVE` leaked across run units), `#5.4` (Tier 6 ran `<clinit>` on unrelated same-package classes), `#5.5` (`loadProgramIndex` poisoned cache on `IOException` and allowed parent-first shadowing), `#5.6` (`enterMain` skipped non-`RECURSIVE` guard), `#5.9` (static `run()` / unchecked `trySetAccessible()`), `#5.10` (`closeAll()` left closed non-`INITIAL` instances in `cached`).
  - *Pass 2:* `#8.1` (`enterMain`/`exitMain` leaked duplicate instances & prematurely evicted active `RECURSIVE` entries), `#9.2` (Tier 3/4/6 `LinkageError`/ctor exception wrapping parity), `#9.4` (`url.openStream()` leaked `JarFile` handles via default `URLConnection` caching), `#10.1` (introduced Tier 5 `ServiceLoader` + `ClassValue` caching).
  - *Pass 3:* `#12.1` (`#`-prefixed quoted `PROGRAM-ID` dropped in `META-INF/cblang/programs`), `#12.2` (Tier 2 `LinkageError` wrapping), `#12.3` (`#10.1` regression: eager `sl.stream()` drain aborted Tier 5/6 on a single broken provider), `#12.4` (`#10.1` regression: instance-scoped `ClassValue` risked memory leak → replaced with `IdentityHashMap` + `ProviderLoaderCursor`).
  - *Pass 4:* `P0-2` (infinite loop/OOM in `ProviderLoaderCursor.getOrAdvance` on `getResources` `IOException`), `P1-8` (unwrapped `LinkageError` in reflection/ctor lookup), `P1-9` (strong `ClassLoader`/`Class<?>` refs pinned dynamic loaders → switched to `WeakHashMap`), `P2-1` (unified `invokeActivated` for top-level `CblStopRun`), `P2-3` (instance-identity tracking for aliased non-`RECURSIVE` re-entry/`CANCEL`), `P2-5` (Tier 5 suppressed error propagation & broken ctor caching).
  - *Pass 5:* `P5-P1-2` (`ProviderLoaderCursor` inside `WeakHashMap` still strongly pinned `ClassLoader` keys via JDK `ServiceLoader` iterator and foreign exception causes; also contradicted §8.1 `P0-2` docs), `P5-P1-3` (`cancel()` and `releaseActivation()` evicted only one alias key, leaving other aliases pointing to closed subprograms), `P5-P1-4` (Tier 5 discovery didn't catch `RuntimeException` from `getResources`), `P5-P2-2` (Tier 4 loader precedence), `P5-P2-3` (`putIfAbsent` after `SoftReference` clear failed to cache error), `P5-P2-4` (abstract/interface `<clinit>` & dropped `"Program '<name>' not found"` on Tier 5 fallback), `P5-P2-5` (`isCached` trim parity, parent-first index shadowing).
  - *Pass 6 (Residual Closures):* `P6-P2-5` (`CblProgramsIndex.loadFromClassLoaderWithStatus` omitted `RuntimeException | LinkageError` catching; `ReflectiveSubprogramAdapter` omitted `RuntimeException` catching and ran `<clinit>` before verifying a public constructor; `ProviderDiscovery.resolve()` deduplicated by `String` binary name instead of `Class<?>` identity), `P6-P3-3` (`CblProgramRegistry` dropped `firstProviderLoadError` suppressed cause when Tier 6 threw `CblCallException`, and `ReflectiveSubprogramAdapter.invoke()` read `getReturnCode()` twice), plus `CblFile` backend SPI discovery hardening.
- **Why point fixes kept leaking:**
  - `CblProgramRegistry` originally grew to `1,091` LOC bundling 6 responsibilities (run-unit cache/aliases, 5-tier resolution, `META-INF/cblang/programs` parsing also duplicated verbatim in `Main.java`, `ServiceLoader` discovery, reflective instantiation, and adapter).
  - Caching JDK `ServiceLoader` iterators inside `WeakHashMap<ClassLoader, ...>` violated `WeakHashMap`'s core invariant (values must never hold strong references back to the key `ClassLoader`), and exception-wrapping/eviction rules were re-implemented asymmetrically across Tiers 4, 5, 6 and `CblFile` SPI discovery.
- **Structural fix / guardrail applied in Passes 5–6:**
  - *Pass 5:* Decomposed `CblProgramRegistry` into public `CblProgramsIndex` (single source of truth shared with `Main`), package-private `ProviderDiscovery` (direct `META-INF/services/dev.cblang.runtime.call.CblSubprogramProvider` parsing with `URLConnection.setUseCaches(false)` into plain `List<String>` names, zero `ClassLoader` references in `WeakHashMap` values, sanitized string error messages), and package-private `ReflectiveSubprogramAdapter`; switched alias eviction in `cancel()`/`releaseActivation()` to identity-based removal (`cached.values().removeIf(v -> v == toClose)`).
  - *Pass 6:* Closed every residual Tier 4/5/6 and SPI asymmetry:
    - `CblProgramsIndex.loadFromClassLoaderWithStatus` catches `IOException | RuntimeException | LinkageError` across initial `getResources`, ancestor traversal, and URL reads (marking `complete = false` instead of aborting Tier 5/6 or escaping `CALL ... ON EXCEPTION`).
    - `ReflectiveSubprogramAdapter` verifies a public `(CblRuntimeContext)` or no-arg constructor exists *before* `Class.forName(cls.getName(), true, ...)`, catches `RuntimeException` alongside `LinkageError` across load/inspect/instantiate/constructor/method lookup (wrapping in `CblCallException`), and consolidates `syncAndReadReturnCode(boolean)`.
    - `ProviderDiscovery.resolve()` deduplicates via a method-local `IdentityHashMap`-backed `Set<Class<?>>` after `Class.forName(className, false, loader)` so sibling/child-first loaders defining distinct `Class<?>` with the same binary name are both queried.
    - `CblProgramRegistry` attaches `firstProviderLoadError` via `addSuppressed(...)` when Tier 6 throws `CblCallException`.
    - `CblFile.discoverBackends` isolates `ServiceConfigurationError | LinkageError | RuntimeException` per provider around `Iterator.hasNext()`/`next()` (with repeated-error termination guard and `"local"` fallback) across both `ownLoader` and `tccl`.
- **What to watch next:**
  - Phase 5 `cblang-zos-cics` / `cblang-zos-jzos` `CblSubprogramProvider` JAR plugins, dynamic classloader unloading tests, and single-thread `CblRuntimeContext` ownership (see Phase 5 Watch Items below). Audit every new cache entry to ensure `WeakHashMap` values never retain `ClassLoader`, `Class<?>`, or foreign `Throwable` instances.

---

### Cluster C — Parser Clause Nesting, Expression Lists & Error Recovery

- **Historical pass trail:**
  - *Phase 3 review:* `INITIALIZE ... REPLACING` rejected edited categories, `UNSTRING` rejected `TALLYING IN` before `WITH POINTER`, `CopybookExpander` mid-word substring corruption and `:`/`-`/`==` delimiter tokenization bugs.
  - *Pass 1:* `#6.2` (nested `CALL` stole outer `STRING ... NOT ON OVERFLOW` / `INVOKE ... NOT ON EXCEPTION`), `#6.9` (cascading error on `ALSO` after `THRU` in `ALPHABET`), `#6.11` (missing `LOW-VALUE`/`HIGH-VALUE` in `ALPHABET`), `#6.17` (`EnvironmentDivisionParser` recovery guards checked only `WORKING_STORAGE`).
  - *Pass 2:* `#9.9` (`PROGRAM-ID` accepted bare `IS.`/`IS PROGRAM.`), `#10.2` (nested `END PROGRAM` rewind diagnostics).
  - *Pass 3:* `#11.1` (crash when `ALPHABET` crossed a `COPY` boundary via raw `SourceSpan.of`), `#12.9` (`IF <param> OMITTED` without `IS`), `#12.10` (`FD ... DATA RECORD IS <rec> GLOBAL` swallowed `GLOBAL`), `#13.5` (`REDEFINES` clause order omitted `seenGlobal`).
  - *Pass 4:* `P2-14` (`END PROGRAM` without `PROCEDURE DIVISION` in batched units; `USING`/`CALL`/`CANCEL` boundary tokens), `P2-15` (mixed numeric/alpha `ALPHABET ... ALSO`).
  - *Pass 5:* `P5-P1-5` (`CALL ... USING BY VALUE 10 -5` merged signed args into binary subtraction), `P5-P1-6` (incomplete `#6.2` fix broke delimited nested `CALL` while inner `STRING`/`UNSTRING`/`INVOKE` silently stole outer `CALL`'s `NOT ON`), `P5-P1-7` (`OBJECT-COMPUTER` silently ignored `PROGRAM SEQUENCE IS` when optional `COLLATING` was omitted), `P5-P2-6` (free-format `AUTHOR.` swallowed `PROCEDURE DIVISION USING`/`RETURNING`), `P5-P2-7` (`#6.9`/`#6.11`/`#6.17` recovery, `IS EXTERNAL`, `PROCEDURE DIVISION USING` stop-at-statement & `checkAreaB`, `parseCallStmt` boundaries).
- **Why point fixes kept leaking:**
  - `ON`/`NOT ON` handler-clause parsing was duplicated across `CALL`, `INVOKE`, `STRING`, and `UNSTRING` without a shared scope-nesting helper, so Pass 1's `#6.2` counter check inside `CALL` alone both over-rejected delimited nested `CALL` and left the other three verbs asymmetric.
  - Space-separated expression-list disambiguation (`inFunctionArgList`) was wired only for `FUNCTION` calls, not `CALL ... USING BY VALUE`.
  - Recovery loops manually listed `TokenType.WORKING_STORAGE` instead of calling `p.isDataSectionStart()`, and `OBJECT-COMPUTER` silently skipped unrecognized tokens with `p.advance()`.
- **Structural fix / guardrail applied in Pass 5:**
  - Generalized `inFunctionArgList` → `inSpaceSeparatedExprList` across both `FUNCTION` and `CALL BY VALUE` argument lists.
  - Added a uniform bounded lookahead + shared handler-clause loop across `CALL`, `INVOKE`, `STRING`, and `UNSTRING`: leading `NOT ON ...` under an outer `open*AwaitingNot > 0` attaches to the inner statement iff its matching `END-<VERB>` closes it before an enclosing terminator or period.
  - Standardized `EnvironmentDivisionParser` recovery on `!p.isDataSectionStart()`, enforced `[PROGRAM] [COLLATING] SEQUENCE [IS]` (diagnosing unrecognized `OBJECT-COMPUTER` clauses), added `ALPHABET` `HIGH-VALUE(S)`/`LOW-VALUE(S)` + single-diagnostic recovery, and updated free-format comment-entry termination for `PROCEDURE DIVISION USING`/`RETURNING`.
- **What to watch next:**
  - Phase 5 modern hybrid syntax, `SORT`/`MERGE`, `DECLARATIVES`, and `EXEC SQL`/`CICS`. Any new conditional/delimited statement must reuse the shared handler-clause lookahead and `isDataSectionStart()` / `isStatementStart()` boundary helpers rather than introducing a bespoke loop.

---

### Cluster D — Nested Program Scoping, Shadowing & `RECURSIVE` Activation State

- **Historical pass trail:**
  - *Phase 3 review:* `PROGRAM-ID` shadowing `Exception`/`Error`/`SuppressWarnings`; field names shadowing root packages (`JAVA`, `COM`); unnamed-package `REPOSITORY` with `--package`.
  - *Pass 1:* `#6.4` (spurious signature mismatch when calling non-visible nested program sharing top-level name).
  - *Pass 2:* `#8.3` (`SEARCH` on inherited `GLOBAL` table mutated wrong shadowed index), `#8.4` (nested bare `START`/`DELETE` on `GLOBAL` `FD`), `#8.5` (3-level nested class name collision with grandparent), `#8.6` (`isGlobalAncestorGroup` hit non-global intermediate shadow), `#8.10` (nested program accessing enclosing `RECURSIVE` parent's `LOCAL-STORAGE`/`LINKAGE` skipped `_cblFrame.get()`), `#9.5` (`isFileSectionItem` missed inherited `GLOBAL` `FD`).
  - *Pass 3:* `#11.3` (`IS RECURSIVE` generic `LOCAL-STORAGE`/`RETURNING` omitted `@SuppressWarnings`), `#11.4` (`RecordView` shadowed unnamed-package `REPOSITORY` class), `#11.5` (`CALL BY REFERENCE` on `GLOBAL`/`RECURSIVE` `OBJECT REFERENCE` broke live aliasing), `#12.11` (nested programs didn't inherit `CONFIGURATION SECTION`/`REPOSITORY`), `#12.12` (nested interop shadowing missed in multi-unit builds and against enclosing/sibling names), `#12.13` (case-insensitive `.class` collisions for nested programs/`RecordView`).
  - *Pass 4:* `P1-6` (reentrant `run()` mutated `_cblIsSubprogram`/`_cblFrame` before `enterMain`), `P1-7` (non-recursive `call()` leaked stale `LINKAGE` slices/object refs into `run()`), `P2-8` (`CALL` on non-visible nested program switched to warning + external fallback).
  - *Pass 5:* `P5-P1-11` (`analyzeCancel` still hard-errored on non-visible nested program instead of matching `P2-8`), `P5-P1-12` (inherited `GLOBAL` `OBJECT REFERENCE` bypassed nested-program shadowing checks → `javac` failure), `P5-P1-15` (`_cblExceptionObject` remained a shared instance field in `IS RECURSIVE` programs instead of living on `_Frame`), `P5-P2-9` (`JavaCodeGenerator.validateOverriddenPackage` did not recurse into `nestedPrograms()`).
- **Why point fixes kept leaking:**
  - Nested-program scope state was passed across a 17-parameter `analyzeProgramTree` method and checked asymmetrically at individual call sites (`analyzeCall` vs. `analyzeCancel`, local `REPOSITORY` vs. inherited `GLOBAL` items, top-level vs. nested `validateOverriddenPackage`).
  - Per-activation `IS RECURSIVE` state was split ad-hoc between `_Frame` and instance fields, leaving special registers (`_cblExceptionObject`) and non-recursive cleanup hooks (`P1-7`) easy to overlook.
- **Structural fix / guardrail applied in Pass 5:**
  - Decomposed `SemanticAnalyzer` with `NestedScopeContext`, `AlphabetValidator`, and `CallSignatureValidator`; deduplicated `analyze(Program, ...)` into `analyzePrograms(...)`; passed `parentFiles` directly into `buildFileTable`.
  - Aligned `analyzeCancel` with `analyzeCall` for non-visible nested external fallback, enforced `describeProgramIdShadowing` on inherited `GLOBAL` `OBJECT REFERENCE` resolution (`ownerHops > 0`), and recursed `validateOverriddenPackage` through `nestedPrograms()`.
  - Moved `_cblExceptionObject` into `_Frame` for `IS RECURSIVE` programs behind a single `em.exceptionObjectExpr()` accessor.
- **What to watch next:**
  - Any new per-invocation special register (e.g., `SORT-RETURN`, `XML-CODE`, `ADDRESS OF`) must be explicitly classified as run-unit (`CblRuntimeContext`), program-instance (field), or activation-local (`_Frame` under `RECURSIVE`), and every `Program`-level validation/codegen pass must traverse `nestedPrograms()` and inherited `GLOBAL` symbols uniformly.

---

### Cluster E — `INDEXED` File Format Upgrade & Open-Mode Symmetry

- **Historical pass trail:**
  - *Phase 3 review:* `INDEXED` `ALTERNATE RECORD KEY WITH DUPLICATES` lost FIFO order across reopen and corrupted active scans on `REWRITE`; `OPEN EXTEND` on missing non-`OPTIONAL` `SEQUENTIAL`/`LINE SEQUENTIAL` returned `"00"` instead of `"35"`; `LocalIndexedHandle` $O(N^2)$ rewrite and mutation-before-persist divergence (prompting `CBLI` v2 journal/compaction).
  - *Pass 2:* `#9.1` (`CblFileHandle.startIndexed` 4-arg default silently ignored `keyPrefixLength`), `#9.6` (`findPrefixKey` accepted ODO/`USAGE INDEX` groups).
  - *Pass 4:* `P1-12` (`ALTERNATE RECORD KEY` distinct leftmost offset), `P2-17` (added `OPEN EXTEND` for sequential-access `INDEXED` files and `RECORD IS VARYING` on `INDEXED`).
  - *Pass 5:* `P5-P1-1` (`OPEN EXTEND` on legacy `CBLI` v1 `INDEXED` files skipped `pendingV1Upgrade` and `hasJournalOps` because both checked `mode == CblOpenMode.IO` only, silently corrupting the file on disk to permanent status `"39"`), `P5-P2-12` (`LocalIndexedHandle.startIndexed` called `invalidateScanCursor()` before validating `keyPrefixLength`, mutating cursor state on `IllegalArgumentException`), plus `P5-P1-9` (cross-cluster with A: `min01LenForKeys` on `INDEXED` ODO records).
- **Why point fixes kept leaking:**
  - `LocalIndexedHandle` assumed `OPEN I-O` was the sole mode that mutates an existing file (`OUTPUT` truncates; `INPUT` is read-only), so `mode == CblOpenMode.IO` was hardcoded in multiple places. When Pass 4 `P2-17` added `OPEN EXTEND` to `INDEXED` without a v1-file `EXTEND` test or end-to-end COBOL execution test, both `mode == IO` checks silently missed `EXTEND`.
  - Input validation ran after state mutation (`invalidateScanCursor()`) in `startIndexed`.
- **Structural fix / guardrail applied in Pass 5:**
  - Centralized the mutating-existing-file predicate (`mode == CblOpenMode.IO || mode == CblOpenMode.EXTEND`) across `loadFromDisk` (`pendingV1Upgrade`) and `loadV2FromDisk` (`hasJournalOps`).
  - Reordered `startIndexed` to validate `keyPrefixLength` before mutating scan cursor state.
  - Added regression tests covering legacy `CBLI` v1 `OPEN EXTEND` + `WRITE` + reopen `INPUT` and cursor preservation on invalid `keyPrefixLength`.
- **What to watch next:**
  - Phase 5 `cblang-zos-jzos` VSAM/QSAM backends and any future `CBLI`/`CBLR` format version: test every file handle against the matrix `{missing, empty, legacy v1, uncompacted v2, compacted v2} × {INPUT, OUTPUT, IO, EXTEND} × {OPTIONAL, required}` and always validate arguments before mutating cursor/index state.

---

### Phase 5 Readiness Watch Items

Track these architectural boundaries before starting Phase 5 (`cblang-zos-jzos`, `cblang-zos-cics`, modern hybrid syntax, and mainframe subsystems):

- **JZOS / JCICS Single-Thread `CblRuntimeContext` Ownership:** `CblProgramRegistry.activeCounts` blocks concurrent `IS INITIAL` calls on a shared context (`#5.7`) and `CblRuntimeContext.returnCode` is a single shared `volatile int`. Fine for batch JZOS jobs, but multi-threaded JVM servers (CICS Liberty / `cblang-zos-cics`) must allocate one `CblRuntimeContext` per task/thread.
- **`CblEncoding` Extensibility:** `CblEncoding` is `final` with 3 built-in single-byte tables (`ASCII`, `IBM_037`, `IBM_1047`). Global z/OS deployments (`IBM-273`, `IBM-500`, `IBM-1140`, `IBM-1141`) will require an extensible factory/registration hook.
- **`CblFileSpec` Dataset Metadata:** `CblFileSpec` currently lacks `RECORDING MODE` (`F`/`V`/`U`/`S`), `BLOCK CONTAINS`, and `CODE-SET` metadata, and `CblFileHandle.readPrevious` has no COBOL `READ ... PREVIOUS` syntax wired yet; plan additive metadata fields before implementing `cblang-zos-jzos` QSAM/VSAM adapters.
- **`java.management` MBeanServer Dependency (`LocalIndexedHandle`):** `LocalIndexedHandle` `OPEN INPUT` requires only `java.base`, whereas writers use `ManagementFactory.getPlatformMBeanServer()` (`java.management`) for cross-classloader lock coordination. Keep this explicit for minimal `jlink` runtimes and z/OS JZOS runtime profiles.

---

## 3. Cross-Run Bug Ledger

> **Legend:** Cluster `-` indicates a standalone finding outside Clusters A–E. Full reproducers and line-level details live in [docs/phase-3-review.md](phase-3-review.md) and [docs/phase-4-review.md](phase-4-review.md).

| ID | Phase / Pass | Cluster | Area | Severity | Summary | Root Cause | Follow-on / Recurrence Of | Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `P3-1` | Phase 3 | `-` | Semantic / Codegen | P0 | Crash on `MOVE <ref-mod> TO <numeric-edited>` | `isNumeric()` excluded `NUMERIC_EDITED` in ref-mod guard | — | Resolved |
| `P3-2` | Phase 3 | `-` | Semantic / Codegen | P0 | Crash & inverted truth on Level-88 over `NUMERIC_EDITED` / `BLANK WHEN ZERO` | `emitParentLiteralCompare` mismatched `CblEdit` formatting | — | Resolved |
| `P3-3` | Phase 3 | Cluster D | Semantic / Codegen | P1 | `javac` failure on `PROGRAM-ID` / field / unnamed-pkg / non-public return shadowing | Incomplete `JDK_SHADOWED_TYPES` and missing accessibility checks | — | Resolved |
| `P3-4` | Phase 3 | `-` | CLI / Runtime Config | P0 | `--config <subdir>/cblang.toml` resolved relative paths against CWD | `CblangConfig.load` discarded manifest parent directory | — | Resolved |
| `P3-5` | Phase 3 | `-` | CLI / Packaging | P1 | `build --jar` omitted `META-INF/cblang/cblang.toml`, dropping profiles | Missing JAR embed step & TCCL lookup | — | Resolved |
| `P3-6` | Phase 3 | `-` | Frontend (Copybooks) | P1 | `CopybookResolver` dropped `OF`/`IN <lib>` fallback too early | Per-directory/JAR unqualified fallback ran before later tiers | — | Resolved |
| `P3-7` | Phase 3 | Cluster C | Frontend (Copybooks) | P1 | `CopybookExpander` corrupted mid-word substrings & missed `:`/`-`/`==` delimiters | Naive substring replace and incomplete punctuation list | — | Resolved |
| `P3-8` | Phase 3 | Cluster E | Runtime I/O | P1 | `INDEXED` alternate key duplicates lost FIFO order on reopen & corrupted scans on `REWRITE` | `persist()` discarded creation IDs; `rewrite()` re-sorted by old ID | — | Resolved |
| `P3-9` | Phase 3 | Cluster E | Runtime I/O | P1 | `OPEN EXTEND` on missing non-`OPTIONAL` `SEQUENTIAL` returned `"00"` instead of `"35"` | Missing `!existed && !spec.optional()` check | — | Resolved |
| `P3-10` | Phase 3 | `-` | Semantic / Runtime I/O | P1 | Multiple `FD` `01` records of differing lengths leaked stale trailing bytes | Shared `_buf` written at `maxBytes` instead of record length | — | Resolved |
| `P3-11`–`13` | Phase 3 | `-` | Runtime Data / Codegen | P1 | `CblEdit` suppression symbols, `NUMVAL-C` padded currency, edited/`JUSTIFIED RIGHT` bypasses | `isString()` treated edited targets as raw strings | — | Resolved |
| `#5.1` | Phase 4 / P1 | Cluster B | Runtime Call | P1 | `callDirect` orphaned open files & diverged `WORKING-STORAGE` on duplicate instances | Allowed second distinct non-`INITIAL` instance alongside cached one | — | Resolved |
| `#5.2` | Phase 4 / P1 | Cluster B | Runtime Call | P1 | Tier 5 `ServiceLoader` let `RuntimeException` escape `CALL ON EXCEPTION` | Missing `try/catch (RuntimeException)` around provider resolve | — | Resolved |
| `#5.3` | Phase 4 / P1 | Cluster B | Runtime Call | P2 | Static `ACTIVE_REFLECTIVE` leaked across `CblRuntimeContext` run units | Static `ThreadLocal` instead of instance-scoped | — | Resolved |
| `#5.4` | Phase 4 / P1 | Cluster B | Runtime Call | P2 | Tier 6 ran `<clinit>` on unrelated same-package classes | `Class.forName(..., true, loader)` before callable check | — | Resolved |
| `#5.5` | Phase 4 / P1 | Cluster B | Runtime Call | P2 | `loadProgramIndex` poisoned cache on `IOException` & parent-first shadowing | Cached partial/empty map on I/O error; `getResources` parent-first | — | Resolved (P2 / P5) |
| `#5.6` | Phase 4 / P1 | Cluster B | Runtime Call | P2 | `enterMain` skipped non-`RECURSIVE` active-stack guard | Duplicated activation logic omitted active-count check | — | Resolved |
| `#5.9`–`#5.10` | Phase 4 / P1 | Cluster B | Runtime Call | P2 | Unchecked `trySetAccessible()`/static `run()`; `closeAll()` left closed entries in `cached` | Incomplete reflective filter and cleanup | — | Resolved (P1 / P2) |
| `#6.1` | Phase 4 / P1 | `-` | Semantic | P1 | Crash (`StringIndexOutOfBoundsException`) on invalid empty `ALPHABET THRU` + level-88 | Invalid alphabet still registered as active collation | — | Resolved |
| `#6.2` | Phase 4 / P1 | Cluster C | Parser | P1 | Nested `CALL` stole outer `STRING NOT ON OVERFLOW` / `INVOKE NOT ON EXCEPTION` | `END_CALL` exempted from outer `open*AwaitingNot` counters | — | Superseded (`P5-P1-6`) |
| `#6.3` | Phase 4 / P1 | `-` | Semantic | P2 | Static `CALL` missed `BY REFERENCE` → `BY VALUE` mode mismatch | Only checked reverse `VALUE` → `REFERENCE` direction | — | Resolved |
| `#6.4` | Phase 4 / P1 | Cluster D | Semantic | P2 | Spurious signature mismatch when calling non-visible nested program sharing top-level name | Fell through to `topByIdKey` on non-visible nested/ancestor names | — | Resolved |
| `#6.6` | Phase 4 / P1 | Cluster A | Semantic | P2 | `resolveOdoDimensions` allowed `P`-scaled ODO objects | Omitted `scalingPositions() != 0` check | — | Resolved |
| `#6.8` | Phase 4 / P1 | Cluster E | Semantic | P2 | `validateIndexedKey` allowed `GROUP` with subordinate `USAGE INDEX` | Checked elementary `USAGE INDEX` only | — | Resolved (P2) |
| `#6.9`, `#6.11` | Phase 4 / P1 | Cluster C | Parser | P2 | `ALPHABET` cascading error on `ALSO` after `THRU`; missing `LOW-VALUE`/`HIGH-VALUE` | Unconsumed token & incomplete literal switch | — | Resolved (P5 / P6) |
| `#6.17` | Phase 4 / P1 | Cluster C | Parser | P2 | `EnvironmentDivisionParser` recovery checked `WORKING_STORAGE` only | Missed `FILE`/`LOCAL-STORAGE`/`LINKAGE` via `!isDataSectionStart()` | — | Resolved (P5) |
| `#7.1` | Phase 4 / P1 | `-` | Codegen / Runtime | P1 | Heap pollution / `ClassCastException` on `CALL BY REFERENCE` `OBJECT REFERENCE` widening | Unchecked cast without runtime `elementType` check on `CblObjectRef` | — | Resolved |
| `#7.2`–`#7.3` | Phase 4 / P1 | `-` | Codegen | P2 | `CALL RETURNING` skipped `JUSTIFIED RIGHT`; `BY VALUE` turned `null` into `"null"` | Missing `fixAlphaRight` & missing `!= null` guard | — | Resolved |
| `#7.4` | Phase 4 / P1 | Cluster A | Codegen | P2 | `CORRESPONDING` recomputed variably located offsets mid-statement | Evaluated `OffsetExpr` per pair instead of pre-statement snapshot | — | Resolved |
| `#7.5`–`#7.6` | Phase 4 / P1 | `-` | CLI | P2 | `build --compile` overwrote `META-INF/cblang/programs`; missing intra-build dup check | `REPLACE_EXISTING` without merging existing index | — | Resolved |
| `#7.13` | Phase 4 / P1 | Cluster A | Codegen | P2 | `INVOKE RETURNING` `copyBackBytes` recomputed dynamic ODO offset/length post-call | Omitted pre-call snapshot (unlike `BY REFERENCE` params) | — | Resolved (P5 / P6) |
| `#8.1` | Phase 4 / P2 | Cluster B | Runtime Call | P1 | `enterMain`/`exitMain` leaked duplicate instances & prematurely evicted `RECURSIVE` | Separate lifecycle path missed `#5.1` checks & `remaining <= 0` gate | `#5.1`, `#5.6` | Resolved |
| `#8.2` | Phase 4 / P2 | `-` | Semantic | P1 | `PROCEDURE DIVISION USING`/`RETURNING` silently dropped level-88 & index names | Non-`DataItemRef` silently ignored | — | Resolved |
| `#8.3`–`#8.6`, `#8.10` | Phase 4 / P2 | Cluster D | Parser / Semantic / Codegen | P1 | Nested `GLOBAL` table `SEARCH` shadowing, bare `START`/`DELETE`, 3-level class collisions, `isGlobalAncestorGroup` shadowing, `RECURSIVE` parent `_cblFrame` access | Nested scope/frame traversal checked only immediate parent or local table | `P3-3` | Resolved |
| `#8.7` | Phase 4 / P2 | `-` | CLI / Compiler | P1 | In-place `build --compile -cp <out> -o <out>` failed on nested `.class` files | `ClassFileInspector` didn't inspect JVMS `NestHost` attribute | — | Resolved |
| `#8.8`–`#8.9` | Phase 4 / P2 | `-` | Codegen | P1 | `BY CONTENT <object-ref>`/`NULL` and `USING [BY VALUE] <USAGE INDEX>` crashed | Missing `ByObject` branch and `isUsageIndex()` gate in `emitBindUsingParam` | — | Resolved |
| `#8.11` | Phase 4 / P2 | `-` | Codegen | P1 | `INVOKE BY REFERENCE` dropped mutations on runtime-aliased `LINKAGE` buffers | `hasSharedRecordBuffer` compared field names instead of buffer identity | — | Resolved |
| `#9.1`, `#9.6` | Phase 4 / P2 | Cluster E | Runtime I/O / Semantic | P2 | 4-arg `startIndexed` default ignored prefix; `findPrefixKey` allowed ODO/`USAGE INDEX` | Default method forwarded blindly; missing descendant checks | `#6.8` | Resolved |
| `#9.2`, `#9.4` | Phase 4 / P2 | Cluster B | Runtime Call | P2 | Tier 3/4/6 `LinkageError` parity; `url.openStream()` leaked `JarFile` handles | Inconsistent catch blocks; default `URLConnection` caching | `#5.2`, `#5.5` | Resolved |
| `#9.5` | Phase 4 / P2 | Cluster D | Semantic | P2 | `isFileSectionItem` missed inherited `GLOBAL` `FD` items | Checked local file map instead of `DataSection.FILE` | — | Resolved |
| `#9.10`, `#9.13`–`#9.14` | Phase 4 / P2 | Cluster A | Semantic / Codegen | P2 | `OCCURS KEY IS` subordinate ODO; cross-root ODO ancestor `VALUE`; `RecordView` `FILLER` groups | Missing ODO descendant check, ancestor pre-init, and `FILLER` flattening | — | Resolved |
| `#9.11` | Phase 4 / P2 | `-` | Runtime / Codegen | P2 | Incomplete `#7.1` `CblObjectRef` narrowing cast threw `ClassCastException` | Missing live-aliasing `CblObjectRef.narrow(Class<U>)` view | `#7.1` | Resolved |
| `#9.3`, `#9.7`–`#9.9`, `#9.12` | Phase 4 / P2 | `-` | Runtime / Parser / Codegen | P2 | `CblCollation` nulls, `CALL RETURNING` `OBJECT REF` parity, `RETURN-CODE` ODO, bare `PROGRAM-ID IS.`, quoted `=` escaping | Missing validation/escaping edge cases | — | Resolved |
| `#10.1` | Phase 4 / P2 | Cluster B | Runtime Call | P3 | Added Tier 5 `ClassValue` + eager `ServiceLoader` caching | Introduced eager drain (`#12.3`) and `ClassValue` leak (`#12.4`) | — | Superseded (`#12.3`, `#12.4`) |
| `#11.1` | Phase 4 / P3 | Cluster C | Parser | P1 | Crash when `ALPHABET` crossed a `COPY` boundary | Raw `SourceSpan.of` instead of `Parser.span` | — | Resolved |
| `#11.2` | Phase 4 / P3 | `-` | Codegen / Runtime | P1 | `CALL RETURNING` against minimal (non-`CblSubprogram`) programs failed | `ReflectiveSubprogramAdapter` rejected trailing return `CblArg.Reference` | — | Resolved |
| `#11.3`–`#11.5` | Phase 4 / P3 | Cluster D | Codegen | P1 | `RECURSIVE` generic `@SuppressWarnings`; `RecordView` interop shadow; `GLOBAL`/`RECURSIVE` `OBJECT REF` live aliasing | Emission order, incomplete `reservedTypeNames`, copy-in/out vs. boxed ref | `P3-3` | Resolved |
| `#12.1`–`#12.4` | Phase 4 / P3 | Cluster B | Runtime Call / CLI | P2 | `#`-prefixed `PROGRAM-ID` index drop; Tier 2 `LinkageError`; eager `ServiceLoader` drain; `ClassValue` bloat | Unescaped `#` comments; `#10.1` eager drain & `ClassValue` design | `#9.2`, `#10.1` | Resolved (P3 / P4 / P5) |
| `#12.5`–`#12.10` | Phase 4 / P3 | `-` / Cluster C | Config / Codegen / Parser | P2 | `toToml()` `trim()` asymmetry; `invoke()` arity; `RecordView` `isRoot &&`; `BY VALUE` figuratives; bare `OMITTED`; `DATA RECORD GLOBAL` | Localized edge-case omissions | `#10.1` (`#12.5`) | Resolved |
| `#12.11`–`#12.13` | Phase 4 / P3 | Cluster D | Semantic / CLI / Codegen | P2 | Nested `CONFIGURATION` inheritance; nested interop shadowing; case-insensitive nested `.class` collisions | Missing recursion into nested programs & case-insensitive dedup | `P3-3`, `#8.5` | Resolved |
| `P0-1` | Phase 4 / P4 | `-` | Tests | P0 | Broken `:compileTestJava` in `ParserTest` | Pass 3 test used nonexistent `EvaluateStmt` symbol names (cold-cache compile miss) | — | Resolved |
| `P0-2` | Phase 4 / P4 | Cluster B | Runtime Call | P0 | Infinite loop / OOM in `ProviderLoaderCursor.getOrAdvance` on `getResources` `IOException` | JDK `ServiceLoader` iterator never advanced on locator error | `#12.3`, `#12.4` | Superseded (`P5-P1-2`) |
| `P1-1` | Phase 4 / P4 | `-` | Runtime Data | P1 | `UPPER-CASE`/`LOWER-CASE` crashed on `HIGH-VALUES` (`0xFF`) and expanded `'ß'` | Used Unicode `toUpperCase(Locale.ROOT)` instead of ASCII folding | — | Resolved |
| `P1-2`–`P1-3` | Phase 4 / P4 | Cluster A | Codegen | P1 | Sibling-followed internal-ODO receiver overwrote sibling; `INSPECT` used max length | Missing `hasFollowingNonsubordinateSibling` & wrong `receiving = true` flag | — | Incomplete (`P5-P1-13`, `P5-P1-14`) |
| `P1-4`–`P1-5` | Phase 4 / P4 | `-` | Codegen | P1 | `RecordView` wider `01 REDEFINES` under-allocation; `BY CONTENT` figuratives | Used `item.byteLength()` over `recordBuffer().byteLength()`; missing `Figurative` | — | Resolved |
| `P1-6`–`P1-7` | Phase 4 / P4 | Cluster D | Codegen | P1 | Reentrant `run()` mutated state before `enterMain`; non-recursive `call()` leaked `LINKAGE` refs | Ordering bug and missing `try/finally` clearing | — | Resolved |
| `P1-8`–`P1-9` | Phase 4 / P4 | Cluster B | Runtime Call | P1 | Unwrapped `LinkageError` in reflection; strong `ClassLoader`/`Class<?>` cache refs | Missing catch & `IdentityHashMap` pinning → `WeakHashMap` (still pinned via iterator) | `#9.2`, `#12.4` | Incomplete (`P5-P1-2`) |
| `P1-10`–`P1-11` | Phase 4 / P4 | Cluster A | Codegen / Semantic | P1 | `INITIALIZE` ODO skip semantics; ODO same-division/`GLOBAL`/`FD` overlap checks | Overlap check used single-element `byteLength()` & max `byteOffset()` | — | Incomplete (`P5-P1-8`) |
| `P1-12` | Phase 4 / P4 | Cluster E | Semantic | P1 | `ALTERNATE RECORD KEY` allowed sharing leftmost `byteOffset` | Missing distinct-offset check across keys | — | Resolved |
| `P2-1`–`P2-8` | Phase 4 / P4 | B / D / `-` | Runtime / Semantic / Codegen | P2 | `invokeActivated` `STOP RUN`, `BY VALUE` checks, aliased `activeInstanceCounts`, `BY CONTENT`→`VALUE` checks, Tier 5 suppressed errors, `RETURN-CODE` isolation, `RETURNING` staging, non-visible nested `CALL` warning | Incomplete edge cases across call lifecycle (`P2-3`, `P2-4`, `P2-8` had Pass 5 follow-ons) | `#6.3`, `#6.4`, `#8.1` | Partial (`P5-P1-3`, `10`, `11`) |
| `P2-9`–`P2-16` | Phase 4 / P4 | A / C / `-` | Codegen / Parser / Config | P2 | Mixed internal+external ODO, `REDEFINES` ODO pre-init, `isDynamicOdoGroup`, `IS NUMERIC` float guard, `RecordView` `FILLER OCCURS`, parser boundaries, `ALPHABET ALSO`, config chaining | Multi-layer Pass 4 hardening (`P2-16` missed `copyNonNullStringMap` trim) | `#12.5` (`P2-16`) | Partial (`P5-P2-1`) |
| `P2-17` | Phase 4 / P4 | E / A | Runtime I/O / Semantic | P2 | Added `INDEXED` `OPEN EXTEND` & `RECORD IS VARYING`, variably located `VALUE` warning | Hardcoded `mode == IO` in `LocalIndexedHandle`; narrow `isVariablyLocated()` check | — | Incomplete (`P5-P1-1`, `P5-P2-8`) |
| `P5-P1-1` | Phase 4 / P5 | Cluster E | Runtime I/O | P1 | `OPEN EXTEND` on legacy `CBLI` v1 `INDEXED` skips upgrade & corrupts file (`"39"`) | `pendingV1Upgrade` and `hasJournalOps` checked `mode == IO` only | `P2-17` | Resolved |
| `P5-P1-2` | Phase 4 / P5 | Cluster B | Runtime Call | P1 | `ProviderLoaderCursor` strongly pinned `ClassLoader` keys inside `WeakHashMap` | Held JDK `ServiceLoader` iterator & foreign `Throwable` cause in map value | `P0-2`, `P1-9` | Resolved |
| `P5-P1-3` | Phase 4 / P5 | Cluster B | Runtime Call | P1 | `cancel()` / `releaseActivation()` evicted only one alias key, leaving closed subprograms cached | `cached.remove(key)` instead of identity removal across all aliases | `P2-3` | Resolved |
| `P5-P1-4` | Phase 4 / P5 | Cluster B | Runtime Call | P1 | Tier 5 discovery didn't catch `RuntimeException` from `getResources` | Only caught `ServiceConfigurationError | LinkageError` | `#5.2`, `P0-2` | Partial (`P6-P2-5`) |
| `P5-P1-5` | Phase 4 / P5 | Cluster C | Parser | P1 | `CALL ... USING BY VALUE 10 -5` silently merged signed args into subtraction | `inFunctionArgList` not enabled for `CALL BY VALUE` arg list | — | Resolved |
| `P5-P1-6` | Phase 4 / P5 | Cluster C | Parser | P1 | Delimited nested `CALL` broken; inner `STRING`/`UNSTRING`/`INVOKE` stole outer `CALL` `NOT ON` | Unconditional counter gate on `CALL` + missing check on other 3 verbs | `#6.2` | Resolved |
| `P5-P1-7` | Phase 4 / P5 | Cluster C | Parser | P1 | `OBJECT-COMPUTER` silently ignored `PROGRAM SEQUENCE IS` when `COLLATING` omitted | Required `COLLATING` and silently skipped unknown tokens via `p.advance()` | — | Resolved |
| `P5-P1-8` | Phase 4 / P5 | Cluster A | Semantic | P1 | ODO storage-overlap check missed `FD` sibling overlaps on occ `2..max` / variable offsets | Used single-element `byteLength()` and static max `byteOffset()` | `P1-11` | Resolved |
| `P5-P1-9` | Phase 4 / P5 | Cluster A / E | Semantic | P1 | `buildFileTable` `min01LenForKeys` used max ODO `rec.byteLength()` | Allowed `INDEXED` keys past fixed minimum portion of an ODO `01` record | — | Resolved |
| `P5-P1-10` | Phase 4 / P5 | `-` | Semantic | P1 | `BY CONTENT` → `BY VALUE` rejected USAGE synonyms & missed `signMode()` / non-numeric args | Direct enum equality without canonicalization, `signMode()`, or numeric guard | `P2-4` | Incomplete (`P6-P1-3`) |
| `P5-P1-11` | Phase 4 / P5 | Cluster D | Semantic | P1 | `analyzeCancel` hard-errored on non-visible nested program name | Not updated alongside `analyzeCall` in `P2-8` | `P2-8` | Resolved |
| `P5-P1-12` | Phase 4 / P5 | Cluster D | Semantic | P1 | Inherited `GLOBAL` `OBJECT REFERENCE` bypassed nested-program shadowing checks | Only checked local `REPOSITORY` and local `layout.allItems()` | `#12.12` | Resolved |
| `P5-P1-13` | Phase 4 / P5 | Cluster A | Codegen | P1 | `CALL BY REFERENCE` on sibling-followed ODO group + `RecordView` sub-view `.slice()` crashed | Callee enforced static max `minLen` instead of `minPossibleLength` + active length | `P1-2` | Incomplete (`P6-P1-1`) |
| `P5-P1-14` | Phase 4 / P5 | Cluster A | Codegen | P1 | `CALL RETURNING` into sibling-followed ODO group silently overwrote following sibling | `SubprogramEmitter` omitted `hasFollowingNonsubordinateSibling` on `RETURNING` | `P1-2` | Incomplete (`P6-P1-1`) |
| `P5-P1-15` | Phase 4 / P5 | Cluster D | Codegen | P1 | `_cblExceptionObject` shared instance field across `IS RECURSIVE` activations | Omitted from `_Frame` in `emitRecursiveFrameClass` | — | Resolved |
| `P5-P2-1` | Phase 4 / P5 | `-` | Runtime Config | P2 | `copyNonNullStringMap` skipped `.trim()` when `allowBlankKeys == true` | Broke `parse(cfg.toToml()).equals(cfg)` for Java-constructed configs | `#12.5`, `P2-16` | Resolved |
| `P5-P2-2`–`5` | Phase 4 / P5 | Cluster B | Runtime Call / CLI | P2 | Tier 4 loader precedence; `SoftReference` clear `putIfAbsent`; abstract/interface `<clinit>` & Tier 5 error text; `isCached` trim, child-over-parent index, `CblArg` subclass precision, `CliOptions` encoding canonicalization, batched `--jar` warning | Fragmented tier logic in monolithic `CblProgramRegistry` | `#5.4`, `#5.5`, `#5.11`, `#7.7`, `P2-5` | Resolved |
| `P5-P2-6`–`7` | Phase 4 / P5 | Cluster C | Frontend / Parser | P2 | Free-format `AUTHOR.` swallowed `PROCEDURE DIVISION USING`/`RETURNING`; `ALPHABET` recovery & `HIGH`/`LOW-VALUE`; `SELECT`/`REPOSITORY` `!isDataSectionStart()`; `IS EXTERNAL`; `USING`/`CALL` boundaries | Missing boundary checks & deferred Pass 1 items (`HIGH`/`LOW-VALUE` tagged `numericOrdinal = true`; single-line lookahead) | `#6.9`, `#6.11`, `#6.17` | Partial (`P6-P1-2`, `P6-P2-4`) |
| `P5-P2-8` | Phase 4 / P5 | Cluster A | Semantic | P2 | Format-1 `VALUE` warning missed ODO subjects, subordinates & variable-element tables | Checked `isVariablyLocated()` only | `P2-17` | Resolved |
| `P5-P2-9` | Phase 4 / P5 | Cluster D | Codegen | P2 | `validateOverriddenPackage` didn't recurse into `nestedPrograms()` | Top-level-only loop | `#12.12` | Resolved |
| `P5-P2-10` | Phase 4 / P5 | `-` | Codegen | P2 | Unused `CblControlFlowSignal` import on nested `DISPATCHER`+`INVOKE`; 1-level misaligned indent | `emitRunTryWrapper` flag & `P1-7` `try {` block indent | `P1-7` | Resolved |
| `P5-P2-11` | Phase 4 / P5 | Cluster A | Codegen | P2 | `INVOKE RETURNING` recomputed dynamic ODO offset/length post-call | Deferred `#7.13` snapshotted pre-call for buffer-backed targets (`P6-P2-3` added defense-in-depth for `PLAIN` ref-mod) | `#7.13` | Resolved |
| `P5-P2-12` | Phase 4 / P5 | Cluster E | Runtime I/O / Data | P2 | `startIndexed` invalidated cursor before validating `keyPrefixLength`; `encodeAlpha` bounds | State mutation before input validation | — | Resolved |
| `P5-STD-REDEF` | Phase 4 / P5 | `-` | Semantic (`DataLayoutCalculator`) | P2 | Pre-existing Phase 2 relaxed `REDEFINES` rules (fixed `OCCURS` on redefining item; non-variably located level `02`–`49` `REDEFINES` wider than target) | Intentionally preserved for backward compatibility with existing Phase 2/E2E fixtures (`RealWorldScenariosE2eTest`, `SemanticAnalyzerTest`) | — | Deferred (Compat) |
| `P6-P1-1` | Phase 4 / P6 | Cluster A | Codegen | P1 | Receiving writes & forwarded `CALL`s on `LINKAGE` ODO groups ignored bound `<buf>Len` (OOB crash on `CALL RETURNING` / `RecordView.slice()`, sibling overwrite on `BY REFERENCE`, 2-hop leak) | `emitGroupEffectiveByteLengthExpr` / `emitReferenceSliceLengthExpr` never clamped `LINKAGE` length to bound slice capacity | `P1-2`, `P5-P1-13`, `P5-P1-14` | Resolved |
| `P6-P1-2` | Phase 4 / P6 | Cluster C | Parser / Semantic / Codegen | P1 | `ALPHABET` `LOW-VALUE(S)`/`HIGH-VALUE(S)` broke `THRU`/`ALSO` with literals & allowed ordinal mixing | Tagged as `numericOrdinal = true` (`"1"`/`"256"`) instead of `AlphabetEntry.FigurativeKind` | `#6.11`, `P5-P2-7` | Resolved |
| `P6-P1-3` | Phase 4 / P6 | `-` | Semantic | P1 | `CallSignatureValidator` `BY CONTENT` → `BY VALUE` skipped `USAGE INDEX` & non-numeric `FunctionCall` | Checked `isNumeric()` only and omitted `FunctionCall` return-kind classification | `P2-4`, `P5-P1-10` | Resolved |
| `P6-P2-1` | Phase 4 / P6 | Cluster A | Codegen | P2 | All 5 receiving ref-mod sites on ODO groups used static max length instead of current actual length | Passed `receiving = true` instead of `EffectiveLengthMode.ACTUAL` | — | Resolved |
| `P6-P2-2` | Phase 4 / P6 | Cluster A | Semantic | P2 | `buildFileTable` checked static max `rec.byteLength()` instead of `rec.minElementByteLength()` for non-`DEPENDING ON` `RECORD IS VARYING` min bound | Used `rec.byteLength()` instead of consolidated `LengthExpr.minBytes()` | — | Resolved |
| `P6-P2-3` | Phase 4 / P6 | Cluster A | Codegen | P2 | `INVOKE RETURNING` `PLAIN` ref-mod snapshot placed inside `isBufferBacked()` (defense-in-depth; `FileInteropAnalyzer` already rejects `INVOKE RETURNING` ref-mod per IBM 6.4) | Snapshot moved outside `if (retTarget.isBufferBacked())` alongside dynamic subscript/ODO regression tests | `#7.13`, `P5-P2-11` | Resolved (Defense-in-Depth) |
| `P6-P2-4` | Phase 4 / P6 | Cluster C | Frontend (`Lexer`) | P2 | Free-format `AUTHOR.` etc. metadata paragraph swallowed multi-line `PROCEDURE DIVISION\n USING` | `nextFreeWordEndOnLine` skipped only `' '` and `'\t'` | `P5-P2-6` | Resolved |
| `P6-P2-5` | Phase 4 / P6 | Cluster B | Runtime Call | P2 | `CblProgramsIndex` omitted `RuntimeException \| LinkageError`; `ReflectiveSubprogramAdapter` omitted `RuntimeException` & ran `<clinit>` before ctor check; `ProviderDiscovery` deduped by `String` name | Incomplete tier wrapping parity, pre-ctor `Class.forName(..., true, ...)`, and `Set<String>` vs `IdentityHashMap<Class<?>>` | `#5.4`, `P5-P1-4` | Resolved |
| `P6-P2-6` | Phase 4 / P6 | `-` | Runtime Data | P2 | `CblEncoding.decodeAlpha` & `CblCodec.getAlpha` skipped null/bounds checks on `len == 0` and threw `NegativeArraySizeException` on `len < 0` | Early `if (len == 0) return ""` ran before `Objects.requireNonNull` / `checkFromIndexSize` | `P5-P2-12` | Resolved |
| `P6-P3-1`–`6` | Phase 4 / P6 | A / B / `-` | Runtime / Codegen | P3 | External-ODO subordinate `RecordView.slice()`; stale `CALL RETURNING` ODO deferred check; dropped Tier 5 suppressed cause & double `getReturnCode()`; `putRawAlpha` truncation & `isZonedNumeric` OOB; `Builder.fileBackend("   ")`; `CALL RETURNING` `Number` → `NUMERIC_EDITED` | Localized edge-case omissions & missing upfront bounds checks | `P2-5`, `P5-P1-13` | Resolved |
| `P6-STD-1`–`8` | Phase 4 / P6 | `-` | Parser / Semantic / Codegen / Runtime | P3 | IBM 6.4 conformance: `PROGRAM-ID. name. IS ...`, multi-target `CANCEL`, numeric `DISPLAY` `CALL`/`CANCEL` target, optional `PROCEDURE DIVISION`, non-overlapping duplicate nested `PROGRAM-ID`s, sequential `INDEXED` `OPEN OUTPUT` `"21"`, `RELATIVE` `OPEN EXTEND`, `COMP-3` `IS NUMERIC` (`NUMPROC(NOPFD)`) | Phase 4 conformance gaps closed cleanly while preserving Phase 1–3 compatibility | `#6.14` | Resolved |

---

## 4. How to Update This Document

Keep updates lightweight so this tracker stays accurate across future phases:

1. **Log every confirmed bug after each review/test pass:** Append rows to Section 3 with a stable `ID` (`P<pass>-<sev>-<n>` or phase prefix), `Cluster` (or `-`), concise `Root Cause`, and any prior ID in `Follow-on / Recurrence Of`.
2. **Check the 3-Strike Rule before fixing:** If a subsystem or invariant hits 3+ follow-on entries across runs (or 2+ incomplete fixes in one pass), open or update a Section 2 Hotspot Cluster and plan a structural extraction/invariant fix rather than another point patch.
3. **Update `Status` once verified:** Mark items `Resolved`, `Superseded (<new-id>)`, or `Deferred` only after regression tests pass.
4. **Keep details in phase review docs:** Store full reproducers, line numbers, and build metrics in `docs/phase-<N>-review.md`; keep this file focused on cross-run visibility and root-cause patterns.
