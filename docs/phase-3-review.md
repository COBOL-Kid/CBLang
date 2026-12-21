# CBLang — Phase 3 Implementation Review

> **Scope Reviewed:** Branch `phase-3` (`8f35ba4..c4279b6`, [Phase 3 Design Spec](phase-3-design.md) and Milestones 3.1–3.5) and companion showcase repository metadata (`COBOL-Kid/CBLang-site`).
> **Status (Historical Snapshot — Resolved):** All confirmed bugs, architectural/Phase 4 readiness items (including monolith decomposition of `LocalFileBackend`, `Parser`, `SemanticAnalyzer`, and `JavaCodeGenerator`), and documentation/build/test hygiene items cataloged below were resolved on `phase-3-review-fixes` (merged into `main` in PR #16), PR #19 subsequently completed the domain-organized E2E testbed, `@Tag("spec")` COBOL spec conformance suite, and Qodana cleanup, and the companion showcase is synced in `COBOL-Kid/CBLang-site`. Line-range links below point to the pre-decomposition `phase-3` baseline.

---

## Executive Summary

Phase 3 delivers a well-structured expansion across `:cblang-runtime`, `cblang.toml` configuration/profiles, `COPY`/`REPLACE` copybooks, Enterprise COBOL constructs, Java interoperability (`REPOSITORY`/`INVOKE`), and unified `SEQUENTIAL`/`RELATIVE`/`INDEXED` File I/O.

### Baseline Verification
- `./gradlew spotlessCheck :cblang-runtime:spotlessCheck`: **PASS**
- `./gradlew :cblang-runtime:test`: **38 / 38 tests passing** across 10 suites
- `./gradlew test`: **166 / 166 tests passing** across 18 suites
- Phase 3 `:e2eTest` suites (`Phase3Milestone1E2eTest`, `Phase3Milestone2E2eTest`, `Milestone33E2eTest`, `Phase3Milestone4E2eTest`, `Phase3Milestone5E2eTest`, `Tier4RealWorldScenariosTest.s9*`/`s10*`): **21 / 21 scenarios passing**

### Verified Architectural Strengths
- **Clean Runtime Extraction:** Zero inline `_cbl*` runtime helpers remain in generated `.java` classes; only compile-time literal formatters and string-escaping helpers remain in package-private [`CodegenHelpers.java`](../src/main/java/dev/cblang/codegen/CodegenHelpers.java#L7-L238).
- **Lossless Binary & `HIGH-VALUES` (`0xFF`) / `LOW-VALUES` (`0x00`) Semantics:** [`CblCodec`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCodec.java#L10-L26), [`CblInterop`](../cblang-runtime/src/main/java/dev/cblang/runtime/interop/CblInterop.java#L27-L33), and [`LocalFileBackend`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L84-L117) preserve 1-to-1 unsigned Latin-1 byte semantics without UTF-8 `C3 BF` expansion, matching unsigned key collation in [`CblData.cmpAlpha`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblData.java#L77-L89) and `ByteKey`.
- **Three-Mode `INVOKE` Control-Flow Unwinding:** Checked exceptions and `STOP RUN` / `EXIT SECTION` unwind cleanly inside `INVOKE ... [NOT] ON EXCEPTION` across `FLAT`, `STRUCTURED`, and `DISPATCHER` control-flow modes, and all generated file programs close handles inside `try / finally`.
- **Dynamic ODO Bounds in Table Search:** Both `SEARCH` and `SEARCH ALL` evaluate `OCCURS DEPENDING ON` limits dynamically via `emitOccursLimitExpr` and handle `0`-count tables cleanly.

---

## 1. Critical & High-Severity Bugs

### 1.1 Compiler Crashes & Emitted-Java `javac` Compilation Failures

1. **`[CRITICAL]` Compiler crash (`IllegalArgumentException`) on `MOVE <ref-mod> TO <numeric-edited>`**
   - **Where:** [`SemanticAnalyzer.validateMoveCompatibility`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L3312-L3335) → [`JavaCodeGenerator.emitMoveFromItem`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L4105-L4149)
   - **Details:** When `srcRefMod` is `true` and the target is `NUMERIC_EDITED`, `validateMoveCompatibility` enters the group/ref-mod branch, checks `if (target.isNumeric() && !dstRefMod)` (which is `false` because `isNumeric()` excludes `NUMERIC_EDITED`), and emits zero errors. `emitMoveFromItem` then hits `if (dst.isNumericEdited())` → `switch (src.javaType())` → `case STRING` and throws an unhandled `IllegalArgumentException`.
   - **Repro:** `MOVE WS-SRC(2:5) TO WS-ED.` where `01 WS-SRC PIC X(6).` and `01 WS-ED PIC ZZ,ZZ9.`

2. **`[CRITICAL]` Compiler crash & inverted truth value on Level-88 conditions over `NUMERIC_EDITED` / `BLANK WHEN ZERO`**
   - **Where:** [`SemanticAnalyzer.validateAllConditionValues`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L1422-L1431) → [`SemanticAnalyzer.validateInitialValue`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L1600-L1615) → [`JavaCodeGenerator.emitParentLiteralCompare`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6845-L6888)
   - **Details:** `PIC 9(4) BLANK WHEN ZERO` has category `NUMERIC_EDITED` (`isNumeric() == false`, `javaType == STRING`), yet `validateInitialValue` permits `NumericLiteral` (`VALUE 0`) and `FigurativeLiteral.ZERO` (`VALUE ZERO`). In `emitParentLiteralCompare`:
     - `88 IS-ZERO VALUE 0.` reaches the `else` at line 6883 and throws `IllegalArgumentException("Incompatible level-88 literal for non-numeric parent")`.
     - `88 IS-ZERO VALUE ZERO.` emits `CblData.cmpAlpha(wsBwz, "0000") == 0` at line 6880, whereas `SET IS-ZERO TO TRUE` formats `0` via `CblEdit.formatNumericEdited(..., true)` into `"    "` (spaces)—causing `IF IS-ZERO` immediately after `SET IS-ZERO TO TRUE` to evaluate to `FALSE`.

3. **`[HIGH]` Emitted Java fails `javac` compilation on `PROGRAM-ID` / field / return-type / unnamed-package collisions**
   - **`PROGRAM-ID` shadowing unqualified exception/annotation names:** [`JavaCodeGenerator`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L229) emits unqualified `@SuppressWarnings(...)` (line 229) and unqualified `catch (Throwable ...)` / `catch (RuntimeException ...)` / `catch (Error ...)` / `catch (Exception ...)` in [`emitInvoke`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1344-L1398), while [`NamingUtil.JDK_SHADOWED_TYPES`](../src/main/java/dev/cblang/semantic/NamingUtil.java#L89-L118) omits `Throwable`, `Exception`, `RuntimeException`, `Error`, and `SuppressWarnings`. A program such as `PROGRAM-ID. EXCEPTION.` or `PROGRAM-ID. ERROR.` using `INVOKE` generates `public class Exception` + `catch (Exception _tmp1)` and fails `javac`.
   - **Field names shadowing root package names (JLS §6.5.2):** Static [`emitInvokeBody`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1463-L1464) emits inline FQCNs (`java.lang.Integer.parseInt(...)`, `com.acme.Helper.run()`). Declaring `01 JAVA PIC X(4).` or `01 COM PIC X(4).` generates `private String java;` / `private String com;`, which shadows the package root under JLS §6.5.2 and fails `javac` (`cannot find symbol: variable lang`).
   - **Inaccessible non-public return type in `INVOKE ... RETURNING`:** [`SemanticAnalyzer.analyzeInvoke`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L2042-L2090) checks `ClasspathResolver.isPubliclyAccessible(cls)` for `REPOSITORY` entries but never checks `exec.getReturnType()`. [`JavaCodeGenerator.emitInvokeBody`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1471) declares `resolved.returnJavaTypeName() + " " + retVar = ...;`, failing `javac` if a public factory method returns a package-private implementation class assigned to `OBJECT REFERENCE`.
   - **`--package <pkg>` with unnamed-package `REPOSITORY` class:** [`SemanticAnalyzer.analyzeProgram`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L200-L245) allows resolving an unnamed-package class from `-cp` even when `--package` is non-empty, which violates JLS §7.5 and fails in `javac`.

### 1.2 Config (`cblang.toml`), Packaging & Copybook Preprocessor

4. **`[CRITICAL]` `--config <subdir>/cblang.toml` resolves relative paths against CWD instead of the manifest directory (and `--config` has zero test coverage)**
   - **Where:** [`Main`](../src/main/java/dev/cblang/cli/Main.java#L267-L430) & [`CblRuntimeContext.fromEnvironment`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java#L80-L88)
   - **Details:** `CblangConfig.load(cfgPath)` discards `cfgPath.getParent()`. Every relative path in `cblang.toml` (`project.sources`, `project.entrypoint`, `compiler.output-dir`, `copybooks.paths`, `copybooks.libraries`, `libraries.classpath`, `libraries.lib-dirs`, and filesystem `[runtime.files]`) is resolved via `Path.of(...)` against CWD instead of `cfgPath.getParent()`. Running `cblang build --config sub/cblang.toml` from a parent directory immediately fails with `error: source file not found`. (When resolving `[runtime.files]`, z/OS DD strings like `"//DD:INFILE"` must remain untouched.)

5. **`[HIGH]` `cblang build --jar` never embeds `META-INF/cblang/cblang.toml`, silently dropping `-Dcblang.profile` / `CBLANG_PROFILE` on deployment**
   - **Where:** [`Main.executeBuild`](../src/main/java/dev/cblang/cli/Main.java#L515-L588), [`JarPackager.packageJar`](../src/main/java/dev/cblang/compiler/JarPackager.java#L29-L65), & [`CblRuntimeContext.fromEnvironment`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java#L99-L121)
   - **Details:** [phase-3-design.md](phase-3-design.md#L95) and `CblRuntimeContext` expect `META-INF/cblang/cblang.toml` on the classpath when running a packaged `.jar` outside the source directory, **but** `cblang build --jar` never bundles `cblang.toml` into `META-INF/cblang/cblang.toml` (and `CblRuntimeContext` line 99 also skips `Thread.currentThread().getContextClassLoader()`). Worse, at line 119 (`if (profile != null && configLoaded)`), launching `java -Dcblang.profile=zos -jar dist/app.jar` away from `./cblang.toml` silently ignores the requested profile and falls back to `file-backend = "local"` without error.

6. **`[HIGH]` [`CopybookResolver`](../src/main/java/dev/cblang/frontend/CopybookResolver.java#L206-L221) drops `OF`/`IN <lib>` per directory and JAR, letting unqualified copybooks shadow explicit libraries**
   - **Where:** [`CopybookResolver.probeDirectoryWithLibrary`](../src/main/java/dev/cblang/frontend/CopybookResolver.java#L206-L221), [`probeJar`](../src/main/java/dev/cblang/frontend/CopybookResolver.java#L340-L360), & [`readJarCopybook`](../src/main/java/dev/cblang/frontend/CopybookResolver.java#L414)
   - **Details:** When `libraryName != null` and `<baseDir>/<lib>/<name>` is missing, `probeDirectoryWithLibrary` (line 220) and `probeJar` (line 357) immediately fall back to unqualified `<baseDir>/<name>` inside the same directory/JAR before checking later directories or lower tiers:
     - `COPY STATUS OF PAYLIB.` with `-I copybooks/common` (containing an unrelated `STATUS.cpy`) shadows Tier 2 `[copybooks.libraries].PAYLIB`.
     - `COPY FOO OF NONEXISTENT-LIB.` silently succeeds whenever any unqualified `FOO.cpy` exists in Tiers 1–5 instead of reporting missing copybook in library.
     - `readJarCopybook` sets `parentDirectory = null`, so a copybook in `META-INF/cblang/copybooks/CICSLIB/OUTER.cpy` cannot `COPY INNER.` from the same JAR library directory.

7. **`[HIGH]` [`CopybookExpander`](../src/main/java/dev/cblang/frontend/CopybookExpander.java#L158-L222) corrupts mid-word substrings and fails to tokenize ref-mod `:` / unary `-`**
   - **Mid-word corruption ([`tryMatchRule`](../src/main/java/dev/cblang/frontend/CopybookExpander.java#L1181-L1233)):** For 1-word pseudo-text containing `:` or starting/ending with `-`, `replaceAllIgnoreCase` replaces *every* substring occurrence inside any word (`REPLACING ==-IN== BY ==-OUT==.` corrupts `END-INVOKE` to `END-OUTVOKE` and `WS-INPUT` to `WS-OUTPUT`; `==IN-==` corrupts `MAIN-PARA` to `MAOUT-PARA`).
   - **Ref-mod `:` & unary `-` ([`isSinglePunctChar`](../src/main/java/dev/cblang/frontend/CopybookExpander.java#L219-L222)):** `':'` and `'-'` are omitted, scanning `SRC-BUF(POS:LEN)` as `WORD("POS:LEN")` and `-WS-X` as `WORD("-WS-X")`, so `REPLACING ==POS==` / `==WS-X==` fails to match.
   - **Closing `==` after `>`/`<`/`=` ([`scanString`](../src/main/java/dev/cblang/frontend/CopybookExpander.java#L158-L170)):** Line 167 greedily consumes `>=` / `<=` across the closing `==` delimiter (`REPLACE ==>== BY ==<==.` fails with unterminated pseudo-text), and line 158 splits `===` as `==` + `=`.

### 1.3 Runtime Semantics & File I/O

8. **`[HIGH]` `INDEXED` `ALTERNATE RECORD KEY WITH DUPLICATES` loses FIFO order across reopen and corrupts active scans on `REWRITE`**
   - **Where:** [`LocalFileBackend.LocalIndexedHandle`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L1149-L1186) & [`rewrite`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L1555-L1577)
   - **Details:**
     - `persist()` (lines 1182–1186) serializes records ordered by `primaryIndex.values()` and discards creation IDs. After `CLOSE` + `OPEN`, `loadFromDisk()` (lines 1149–1156) reassigns `nextRecordId++` in primary-key order, altering duplicate alternate-key retrieval from insertion FIFO order to primary-key order (violating COBOL 85 §14.10.34.3).
     - `rewrite()` (lines 1555–1577) keeps the old `targetId` and sorts `altIndexes` lists via `list.sort(Integer::compareTo)` instead of placing a newly changed alternate key at the end of its duplicate chain; if a sequential scan on an alternate key is past `targetId`, `read()` (`if (id > currentRecordId)` at line 1306) also skips the rewritten record.

9. **`[HIGH]` `OPEN EXTEND` on a missing non-`OPTIONAL` `SEQUENTIAL` / `LINE SEQUENTIAL` file returns `"00"` instead of `"35"`**
   - **Where:** [`LocalFileBackend.openSequential`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L106-L125)
   - **Details:** `case EXTEND:` checks `if (!existed && spec.optional()) okStatus = "05";` (lines 110–112) without `if (!existed && !spec.optional()) return OpenResult.error("35");`, silently creating missing files with status `"00"`.

10. **`[HIGH]` Multiple `01` record descriptions of differing lengths under one `FD` leak stale trailing bytes on `WRITE` / `REWRITE`**
    - **Where:** [`DataLayoutCalculator.layoutAndBuildFdGroup`](../src/main/java/dev/cblang/semantic/DataLayoutCalculator.java#L162-L200), [`LocalFileBackend`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L580), & [`JavaCodeGenerator.emitRewrite`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2193)
    - **Details:** Multiple `01` FD records share `_buf` sized to `maxBytes`. Writing `01 SHORT-REC PIC X(10).` after `01 LONG-REC PIC X(30).` leaves bytes `10..29` populated in `_buf`; fixed `SEQUENTIAL` (`line 580`), `INDEXED` ([`LocalIndexedHandle.write`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L1452-L1455)), and non-VARYING `REWRITE` (`line 2193`) write all `maxBytes`, persisting stale bytes from `LONG-REC`.

11. **`[HIGH]` [`CblEdit.formatNumericEdited`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblEdit.java#L137-L183) corrupts simple insertion symbols (`0`, `B`, `/`, `,`) adjacent to suppression or floating strings**
    - **Details:** `inSuppress` turns `true` at the first `Z`, `*`, or floating `$`/`+`/`-` and never turns off before the decimal point. Formatting `5` against `` `$$$099` `` yields `` `"   $05"` `` instead of `` `"  $005"` ``; `5` against `ZZZ/99` yields `"    05"` instead of `"   /05"`; and `5` against `0***` (preceding `*`) yields `"0**5"` instead of `"***5"`.

12. **`[HIGH]` [`CblFunctions.numvalC`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblFunctions.java#L67-L95) fails on space-padded COBOL currency items**
    - **Details:** `parseNumval` checks `s.startsWith(currency)` without trimming `currency` first. Any `WORKING-STORAGE` currency field wider than its value (e.g., `` `01 WS-CURR PIC X(3) VALUE "$".` `` → `` `"$  "` ``) throws `ArithmeticException: Invalid NUMVAL input`.

13. **`[HIGH]` Edited (`NUMERIC_EDITED` / `ALPHANUMERIC_EDITED`) and `JUSTIFIED RIGHT` targets bypass formatting across `INVOKE RETURNING`, `UNSTRING INTO`, `STRING INTO`, `ACCEPT`, and `READ INTO`**
    - **Where:** [`ResolvedDataItem.isString`](../src/main/java/dev/cblang/semantic/ResolvedDataItem.java#L443-L445), [`SemanticAnalyzer.validateAndClassifyReturn`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L2272-L2292), [`JavaCodeGenerator.emitInvokeReturnAssign`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1578-L1616), [`emitReadIntoTransfer`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2038-L2086), [`emitString`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2352), [`emitUnstring`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2413-L2430), & [`emitAccept`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6004-L6097)
    - **Details:** Because `ResolvedDataItem.isString()` returns `true` for edited items:
      - `INVOKE RETURNING` rejects `int`/`long`/`double`/`BigDecimal` returns for `NUMERIC_EDITED` targets while overwriting edited items raw when returning `String`/`byte[]`.
      - `UNSTRING INTO`, `ACCEPT` (stdin/env/date), and `READ INTO` overwrite `ALPHANUMERIC_EDITED` (and `NUMERIC_EDITED` in `UNSTRING`/`READ INTO`) raw without invoking [`CblEdit`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblEdit.java#L13-L39); `STRING INTO` also accepts edited/`JUSTIFIED RIGHT` targets and bypasses both.
      - `emitReadIntoTransfer` reads `file.recordLength()` (maximum buffer width) rather than `lastReadLength()` for `RECORD IS VARYING`, causing `READ ... INTO WS-RIGHT` (`JUSTIFIED RIGHT`) on short records to shift trailing buffer spaces into `WS-RIGHT`.

---

## 2. Medium & Low-Severity Bugs

- **`INITIALIZE ... REPLACING` parser/codegen mismatches:**
  - [`Parser.parseInitializeCategory`](../src/main/java/dev/cblang/parser/Parser.java#L5351-L5365) rejects `NUMERIC-EDITED` and `ALPHANUMERIC-EDITED`, even though [`SemanticAnalyzer.validateInitializeReplacingOperand`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L3986-L4038) and [`JavaCodeGenerator.emitInitializeNode`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6312) support both.
  - [`SemanticAnalyzer.analyzeInitialize`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L3960-L3963) accepts `BY FUNCTION ...` without type checking, while [`JavaCodeGenerator.emitInitialize`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6282-L6293) omits `FunctionCall` handling and silently drops the replacement.
  - `INITIALIZE ... REPLACING ALPHANUMERIC DATA BY WS-SRC(2:3)` passes `srcRefMod = false` into `emitMoveFromItem` ([`JavaCodeGenerator`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6315)), skipping `fixAlpha` when declared item widths match ([line 4188](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L4188-L4190)).
- **`EVALUATE` width inference on `ref-mod` / `FUNCTION` subjects:** [`JavaCodeGenerator.inferAlphaSubjectWidth`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L3504-L3514) returns `resolve(ref).length()` (ignoring ref-mod slice length) and `1` for `FunctionCall`, comparing `WHEN HIGH-VALUES` / `ZEROS` at the wrong width instead of runtime `varName.length()`.
- **`VALUE` ignores `JUSTIFIED RIGHT`:** [`JavaCodeGenerator.emitStringInitialValue`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1242-L1244) calls `fitStringLiteralExpr` instead of `fitStringLiteralRightExpr`.
- **`INSPECT` edge cases:**
  - `INSPECT S CONVERTING "abcd" TO ALL "XY"` bypasses length validation in [`SemanticAnalyzer.analyzeInspect`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L4225-L4238) and throws `IllegalArgumentException` at runtime in [`CblStringOps.inspectConvert`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblStringOps.java#L404-L407).
  - [`CblStringOps.inspectTally`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblStringOps.java#L273-L278) and [`inspectReplace`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblStringOps.java#L381-L386) check `pos >= winStart[k]` instead of `pos + matchLen > winStart[k]`, failing to deactivate `LEADING` when an earlier rule's multi-char match jumps across another rule's `AFTER INITIAL` window boundary (and `MODE_FIRST` in `inspectTally` silently returns `0`).
- **`SEARCH ALL` & `OCCURS KEY` gaps:** [`SemanticAnalyzer.extractSearchKeyItem`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L4481-L4491) silently ignores ref-mod and wrong subscripts on `WHEN` keys; [`findSubordinateByKey`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L1524-L1539) does not reject ambiguous duplicate subordinate names or keys inside nested `OCCURS`; [`emitSearchAll`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2835-L2836) uses `Double.compare` (`-0.0 != +0.0`).
- **`P`-scaling (`PIC 99PPP`) bypassed in secondary `long` paths:** [`assignNumericFromLong`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1685-L1706), [`emitWriteLongToDataItem`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1841-L1864), [`emitWriteLongToItem`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2510-L2531), [`fitFromDouble`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L5862-L5958), [`emitAccept`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6112-L6122), and [`emitSet`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L6208-L6215) call `CblData.fixLong` / `decToLong` instead of `CblData.fixScaledLong` / `fixScaledDec` when `scalingPositions() != 0`; literal emission for scaled `LONG`s ([`lines 1124–1135`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L1124-L1135), [`4637–4648`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L4637-L4648)) also calls `BigDecimal.longValue()` before base-10 truncation.
- **Reference modification compatibility:** [`SemanticAnalyzer.validateMoveCompatibility`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L3312-L3335) permits fractional/float sources into `dst(start:len)`, [`analyzeMove`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L3239-L3249) falsely rejects alphanumeric `FUNCTION` moves into `WS-ED(1:2)`, `CORRESPONDING` ignores group ref-mod, and [`resolveRefInternal`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L4985-L4993) rejects ref-mod on `USAGE DISPLAY` numeric items (`PIC 9(8)`).
- **Numeric `FUNCTION` args in `INVOKE`:** [`SemanticAnalyzer.classifyOperandArg`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java#L2150-L2159) classifies integer functions (`LENGTH`, `INTEGER`, `MOD`) as `DECIMAL_SCALED`, causing [`ClasspathResolver.scoreArg`](../src/main/java/dev/cblang/semantic/ClasspathResolver.java#L478-L487) to reject `int`/`long` Java overloads.
- **Runtime / File I/O edge cases:**
  - [`CblRuntimeContext.resolveFileTarget`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java#L202-L256) lacks an underscore-normalized fallback (`DD_PAY_IN`) for hyphenated DD-names (`ASSIGN TO PAY-IN`, invalid in POSIX `sh`/JCL `STDENV`) and applies `fileBindings`/`[runtime.files]` even when `ddName == false`.
  - [`CblFile.write(int)`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblFile.java#L100-L102) defaults `afterAdv` to `0` instead of `1` (corrupting `LINE SEQUENTIAL` line endings for direct Java callers).
  - [`LocalFileBackend.LocalRelativeHandle.startRelative`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L978-L1001) overflows `relKey + 1L` (`Long.MAX_VALUE` on `GREATER`) and `relKey - 1L` (`Long.MIN_VALUE` on `LESS`); [`OptionalEmptyHandle`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L344-L426) returns `"23"` without setting `atEof = true` or rejecting `START` under `RANDOM`.
- **Parser, CLI & Test Harness minor bugs:**
  - [`Parser.parseUnstringStmt`](../src/main/java/dev/cblang/parser/Parser.java#L4607-L4636) rejects `TALLYING IN` before `WITH POINTER`.
  - [`CopybookExpander`](../src/main/java/dev/cblang/frontend/CopybookExpander.java#L1247-L1263) stamps multi-token synthesized text with `anchorPiece.startPosition()` (triggering false Fixed-Format Area A/B warnings in [`Parser`](../src/main/java/dev/cblang/parser/Parser.java#L7205-L7225)), can glue tokens when stripping `REPLACE` or expanding replacements, and treats `COPY`/`REPLACE` words inside `IDENTIFICATION DIVISION` comment paragraphs as directives.
  - [`Main.executeBuild`](../src/main/java/dev/cblang/cli/Main.java#L527-L545) only percent-encodes spaces (`%20`) in `MANIFEST.MF` `Class-Path` (`#`, `%`, `?` break `URLClassPath`), and multi-file `cblang build a.cbl b.cbl --jar app.jar` without `project.entrypoint` omits `Main-Class` silently ([lines 280–292](../src/main/java/dev/cblang/cli/Main.java#L280-L292)).
  - [`JavaSourceCompiler.isValidPackageName`](../src/main/java/dev/cblang/compiler/JavaSourceCompiler.java#L85-L87) rejects `var`/`yield`/`record`/`sealed`/`permits` ([line 217](../src/main/java/dev/cblang/compiler/JavaSourceCompiler.java#L208-L225)) despite its JLS §3.8 comment.
  - [`Main`](../src/main/java/dev/cblang/cli/Main.java#L79) (`cblang classpath`) calls [`RuntimeClasspath.runtimeEntry()`](../src/main/java/dev/cblang/compiler/RuntimeClasspath.java#L19-L30) instead of [`RuntimeClasspath.runtimeJar()`](../src/main/java/dev/cblang/compiler/RuntimeClasspath.java#L36-L52).
  - [`CblangCliHarness.resolveCblangBin`](../src/e2eTest/java/dev/cblang/e2e/CblangCliHarness.java#L137-L156) checks `!Files.isRegularFile(bin)` before appending `.bat`, which fails on Windows because `installDist` emits both `bin/cblang` and `bin/cblang.bat` (and `isWindows()` uses `.contains("win")` instead of `.startsWith("win")`).

---

## 3. Architectural Findings & Phase 4 Readiness

1. **[`LocalIndexedHandle`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L1093-L1202) $O(N^2)$ Full-File Rewrite & Mutation-Before-Persist Divergence**
   - Every `WRITE`, `REWRITE`, and `DELETE` serializes the entire KSDS file to `<file>.cbli.tmp` and renames it. Beyond quadratic I/O cost and fixed temp-file contention, `write()` / `rewrite()` / `delete()` mutate in-memory maps *before* calling `persist()`—if `persist()` fails (`"30"`), in-memory state diverges from disk. Also lacks header metadata validation (`"39"`) for mismatched record/key definitions.

2. **`CblFileBackend` / `CblFileHandle` SPI Gaps for Phase 4 `cblang-zos-jzos`**
   - **Dropped `ddName` signal:** [`CblFile.open`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblFile.java#L53-L70) resolves `target` and drops `ddName` before calling [`CblFileBackend.open`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblFileBackend.java#L14-L15). Under JZOS on z/OS (where JCL `//INFILE DD ...` lives in the TIOT rather than POSIX env vars), a backend cannot tell `ASSIGN TO INFILE` (`//DD:INFILE`) apart from `ASSIGN TO "INFILE"` (USS file).
   - **Lossy `ADVANCING` lowering:** [`JavaCodeGenerator.emitWrite`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2111-L2133) lowers plain `WRITE`, `AFTER ADVANCING 1 LINE`, and `AFTER ADVANCING 0 LINES` to the identical `(0, 1)` call on [`CblFileHandle`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblFileHandle.java#L7), preventing ASA `'+'` overprint locally and losing carriage-control fidelity for QSAM FBA/ASA.
   - **Negative side-channel defaults:** [`CblFileHandle.lastReadLength()`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblFileHandle.java#L55-L61) and `lastRelativeKey()` default to `-1` / `-1L`; if a third-party backend omits overriding them, `emitReadSuccessActions` passes `-1L` into `CblData.fixLong(-1L, ...)`, silently storing `+1` in COBOL `DEPENDING ON` / `RELATIVE KEY` items.

3. **Phase 4 Subprograms (`CALL` / `LINKAGE`), EBCDIC & Console Embedding Seams**
   - **Run-unit `RETURN-CODE` & control-flow hierarchy:** `_cblReturnCode` is per-program-instance and [`CblStopRun`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblStopRun.java#L4-L11) carries no shared run-unit state. Moving `returnCode` onto [`CblRuntimeContext`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblRuntimeContext.java) and grouping `CblStopRun` / `CblExitSection` / future `CblExitProgram` under a shared base type will prevent `INVOKE ... ON EXCEPTION` (`catch (Throwable)`) from intercepting subprogram unwinds.
   - **Hardcoded ASCII / `ISO_8859_1`:** Space byte `0x20`, ASCII zoned-decimal overpunch (`{`/`A..I`/`}`/`J..R`), `StandardCharsets.ISO_8859_1`, and ASCII code-point collation are hardcoded across [`CblCodec`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCodec.java#L10-L45), [`CblData.cmpAlpha`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblData.java#L77-L89), [`CblInterop`](../cblang-runtime/src/main/java/dev/cblang/runtime/interop/CblInterop.java#L15-L33), and [`LocalFileBackend`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java#L84-L1516).
   - **Embedded `DISPLAY` output & stdin contention:** [`CblConsole`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblConsole.java#L15-L51) captures `InputStream` for `ACCEPT`, while `DISPLAY` still emits directly to `System.out` / `System.err` (plus unguarded per-context `BufferedReader` wrapping on `System.in`).

4. **[`CblangConfig`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java#L113-L316) Strictness & Line Reporting**
   - Unknown keys/sections (e.g., `file_backend`, `[profiles.zos]`) and `[profile.<name>.project]` ([`parseProfiles`](../cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java#L222-L255)) are silently ignored despite `[profile.<name>.*]` in [phase-3-design.md](phase-3-design.md#L89), and all schema errors hardcode line `1`.

5. **Monolithic Compiler Files & Sequential E2E Execution**
   - [`Parser.java`](../src/main/java/dev/cblang/parser/Parser.java) (~7,350 LOC), [`JavaCodeGenerator.java`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java) (~7,106 LOC), [`SemanticAnalyzer.java`](../src/main/java/dev/cblang/semantic/SemanticAnalyzer.java) (~5,110 LOC), and [`LocalFileBackend.java`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalFileBackend.java) (~1,730 LOC) grew substantially in Phase 3; decomposing cohesive subsystems prior to Phase 4 will reduce regression and merge friction.
   - `:e2eTest` in [build.gradle.kts](../build.gradle.kts#L65-L98) runs with default `maxParallelForks = 1`, taking ~9+ minutes sequentially despite isolated `@TempDir` workspaces.

---

## 4. Documentation, Build & Test Hygiene

1. **[phase-3-design.md](phase-3-design.md) vs Implementation Drift**
   - [phase-3-design.md](phase-3-design.md#L14) (lines 14 & 138) includes `P` in `NUMERIC_EDITED` `PIC` masks, whereas [`PicParser.parseNumericEdited`](../src/main/java/dev/cblang/parser/PicParser.java#L442-L446) explicitly rejects `'P'` and [`CblEdit`](../cblang-runtime/src/main/java/dev/cblang/runtime/data/CblEdit.java) has no `10^p` scaling support.
   - Minor spec differences: `START ... KEY` also supports `<` and `<=` ([`JavaCodeGenerator`](../src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L2223-L2224)); `LocalFileBackend` also emits `FILE STATUS` `"04"` / `"39"` while `"24"` is not emitted; and [phase-3-design.md](phase-3-design.md#L10) says inline helpers were moved out of `CodegenHelpers.java`, whereas [`CodegenHelpers`](../src/main/java/dev/cblang/codegen/CodegenHelpers.java) remains as compile-time literal/escaping helpers.

2. **[AGENTS.md](../AGENTS.md) Inventory, Parser Messages & `CliOptions`**
   - [AGENTS.md](../AGENTS.md#L8-L17) omits `CodegenHelpers` (`codegen/`), `TomlParseException` (`runtime/config/`), `PreprocessedSource` & `SourceFormat` (`frontend/`), and `CompileResult`, `RunResult`, & `TempDirectories` (`compiler/`).
   - [`Parser`](../src/main/java/dev/cblang/parser/Parser.java#L1011-L1014) still contains stale phase strings (`"in Phase 2"` at line 1014, `"in Phase 1"` at [line 1732](../src/main/java/dev/cblang/parser/Parser.java#L1729-L1732)).
   - [`CliOptions`](../src/main/java/dev/cblang/cli/CliOptions.java#L127-L135) rejects `cblang --help` / `-h` with exit code `1`, and [`CliOptions.usage()`](../src/main/java/dev/cblang/cli/CliOptions.java#L419-L426) omits `--copybook-path` and `--classpath` documented in [README.md](../README.md#L58-L66).

3. **Companion Showcase (`COBOL-Kid/CBLang-site`) Out of Sync**
   - `COBOL-Kid/CBLang-site` (`src/lib/site.ts` and `src/lib/phases.ts`) still advertises `Phase 2 Complete`, describes output as standalone zero-dependency Java (`_cbl*` inline helpers), and has no Phase 3 showcase entry.

4. **Gradle Deprecations & Test Tagging / Coverage Gaps**
   - [build.gradle.kts](../build.gradle.kts#L27-L30) uses deprecated Kotlin DSL `by creating` / `by getting` delegates, emitting 9 Gradle 9.6/10 deprecation warnings per build.
   - `./gradlew e2eTest -De2e.tags=phase3` skips 4 of 5 Phase 3 milestone suites because `Phase3Milestone1E2eTest`, `Phase3Milestone2E2eTest`, `Milestone33E2eTest` (also missing the `Phase3` prefix), and `Phase3Milestone4E2eTest` lack `@Tag("phase3")` / `@Tag("tier1")`.
   - `Milestone34Test` resides in root package `dev.cblang` (`src/test/java/dev/cblang/Milestone34Test.java`); `:cblang-runtime` has no unit test class for [`CblConsole`](../cblang-runtime/src/main/java/dev/cblang/runtime/io/CblConsole.java) and partial direct coverage in [`CblDataTest`](../cblang-runtime/src/test/java/dev/cblang/runtime/data/CblDataTest.java).
