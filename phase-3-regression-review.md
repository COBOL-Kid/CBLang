# Phase 3 stabilization: regression review

**Reviewed:** `phase-3-review-fixes` at `452ceb7` against its parent `1ddec3b` · 58 files changed · 2026-12-15

**Recommendation: fix the silent execution changes first.** A successful indexed `WRITE` can make the next read skip a record, an unrelated `GO TO` can make a performed paragraph disappear, and `MOVE CORRESPONDING` can write to the wrong table element. All three programs exit successfully.

The comparison reproduced **nine regressions**. A tenth item in the original regression list, case-only class-name collisions, is an intentional portability restriction. The nested-table length change needs a language-boundary decision. Two Java interop defects predate the commit, including a working example behind the reported stale varargs comment.

## Evidence and scope

- Built both revisions with `./gradlew installDist` in separate Git worktrees. Ran matching free-format programs on Linux with `cblang run --free --no-config` or `cblang build --free --no-config`, adding `--compile` to distinguish semantic rejection from a later `javac` failure. Each file test used a fresh directory.
- Used Temurin 21.0.13.1 for the COBOL cases and both Temurin 21.0.13.1 and 25.0.5.1 for interop and runtime probes. Java helpers were compiled on 21 and supplied with `-cp`. The JDK numbers below identify the JVM running the CLI.
- `./gradlew check e2eTest` succeeded at `452ceb7` with all 19 tasks up to date. The comparisons below are fresh runs. No independent Qodana scan or exhaustive audit of the areas previously labeled “verified clean” was performed.
- Compatibility references are to the [IBM Enterprise COBOL for z/OS 6.4 Language Reference][ibm], using printed page numbers. IBM behavior is distinguished from CBLang's documented subset and extensions. No IBM compiler or ISO conformance suite was run.

## Confirmed regressions

High = silent loss of records or control flow, or rejection of a common file declaration. Medium = narrower wrong output, compatibility loss, or broken interop validation. Low = incorrect handling of an already invalid operation.

| ID | Priority | Trigger | `1ddec3b` | `452ceb7` |
|---|---|---|---|---|
| R1 | High | Indexed `START` → unrelated `WRITE` → `READ NEXT` | `B1VALB` | `C1VALC`; all statuses `00` |
| R2 | High | `EXIT SECTION` in a cross-section `PERFORM THRU`, dispatcher mode | `A2 B1 DONE` | `A2 DONE` |
| R3 | High | Unitless `BLOCK CONTAINS 0` followed by a `RECORD` clause | Compiles | Unexpected `CONTAINS` or `IS` |
| R4 | Medium | First `MOVE CORRESPONDING` receiver changes the next receiver's subscript | `[.Z.]` | `[Z..]` |
| R5 | Medium | Adjacent level-77 items sharing storage via `REDEFINES` | `[1234]` | Rejected |
| R6 | Medium | `max2(T,T)` with two `Timestamp` or two `LocalDate` references, JDK 21 | Compiles | No compatible overload |
| R7 | Medium | Inherited `accept(String)` with a synthetic `accept(Object)` bridge | Semantic rejection of `Integer` | Source build passes; `javac` fails |
| R8 | Medium | Unrelated private method references an absent class | `N=0007` | Cannot inspect public methods |
| R9 | Low | Sequential relative `WRITE` after reading the largest representable key in `INPUT` or `I-O` | `48` | `24`; executes `INVALID KEY` |

### R1. Indexed `WRITE` loses the record selected by `START`

Create an indexed file with two-byte primary keys and records `A1VALA`, `B1VALB`, `C1VALC`. Reopen `I-O` with dynamic access:

```cobol
MOVE "B1" TO REC-KEY
START F KEY IS GREATER THAN OR EQUAL TO REC-KEY
MOVE "Z1VALZ" TO F-REC
WRITE F-REC
READ F NEXT RECORD
DISPLAY F-REC
```

[`LocalIndexedHandle.write`](cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalIndexedHandle.java#L1051-L1065) clears `pendingCurrent` before checking mode or length. [The next read](cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalIndexedHandle.java#L827-L847) therefore uses `higherEntry(currentKey)` instead of returning the positioned record. IBM lists only `OPEN`, `CLOSE`, `READ` and `START` as affecting the file position indicator (p. 305).

**Fix and test:** preserve the pending position across `WRITE`, independently of resetting `lastReadRecordId` for `REWRITE` eligibility. Assert the next key **and** the statuses; status-only tests miss this failure.

### R2. Dispatcher drops the rest of a performed range

```cobol
MAIN-SEC SECTION.
M-1. PERFORM A-2 THRU B-1
     DISPLAY "DONE" STOP RUN.
M-J. GO TO M-1.
A-SEC SECTION.
A-1. DISPLAY "A1".
A-2. DISPLAY "A2" EXIT SECTION.
A-3. DISPLAY "A3-SKIP".
B-SEC SECTION.
B-1. DISPLAY "B1".
```

Removing the unreachable `M-J` selects structured code generation and restores `A2 B1 DONE` on both revisions. In dispatcher mode, [`_cblExec`](src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L447-L461) propagates the exit because `secStart < startPc`, although `B-1` is still in range. [The caller](src/main/java/dev/cblang/codegen/ControlFlowExprEmitter.java#L579-L589) ignores an exit for another section. IBM places the transfer immediately after the last paragraph of the section (p. 345).

**Fix and test:** when the performed range continues beyond the exited section, resume at `secEnd + 1` in this case. Test both modes with the same expected output. Preserve [existing nested and same-section cases](src/test/java/dev/cblang/codegen/JavaCodeGeneratorTest.java#L3785-L3841); the example does not settle every case where section and range end together.

### R3. `BLOCK CONTAINS` consumes the next clause's keyword

```cobol
FD F BLOCK CONTAINS 0
     RECORD CONTAINS 80 CHARACTERS.
01 F-REC PIC X(80).
```

Replacing the second line with `RECORD IS VARYING IN SIZE FROM 1 TO 80 CHARACTERS.` also regresses. IBM permits `BLOCK CONTAINS 0` for QSAM and defaults the unit to characters (pp. 185–186). [The parser](src/main/java/dev/cblang/parser/Parser.java#L1112-L1135) now unconditionally accepts singular `RECORD` as a block unit.

**Fix and test:** let a `RECORD` followed by `CONTAINS`, a number, `VARYING`, or `IS VARYING` start the record clause. Retain [the tested singular form](src/test/java/dev/cblang/parser/ParserTest.java#L4237-L4242) `BLOCK CONTAINS 10 RECORD RECORD 80 CHARACTER`. A newline alone should not decide the parse.

### R4. Target subscripts are captured too early

```cobol
01 SRC. 05 J PIC 9 VALUE 2. 05 V PIC X VALUE "Z".
01 HDR. 05 J PIC 9 VALUE 1.
01 TB.  05 TR OCCURS 3. 10 V PIC X VALUE ".".
PROCEDURE DIVISION.
    MOVE CORRESPONDING SRC TO HDR TR(J OF HDR)
    DISPLAY "[" TB "]".
```

[`MoveArithmeticEmitter`](src/main/java/dev/cblang/codegen/MoveArithmeticEmitter.java#L143-L178) evaluates every target offset before moving `SRC.J` into `HDR.J`. CBLang accepts multiple `CORRESPONDING` receivers. IBM's general `MOVE` rule evaluates each receiver just before its transfer, but its format 2 describes two group identifiers (pp. 405–406). The precise multi-target case is a CBLang compatibility regression, not a claim that IBM accepts this syntax.

**Fix and test:** keep the source offset snapshot. Compute each receiver's offset once, immediately before its first corresponding pair. Assert that the second element changes.

### R5. Level-77 overlays are rejected

```cobol
77 WS-NUM PIC 9(4) VALUE 1234.
77 WS-TXT REDEFINES WS-NUM PIC X(4).
```

`DISPLAY "[" WS-TXT "]"` previously read the shared storage. [Two new guards](src/main/java/dev/cblang/semantic/DataLayoutCalculator.java#L490-L543) prohibit a level-77 redefining item or target. IBM excludes levels 66 and 88 and requires the same hierarchical level; it does not exclude this 77/77 pair (pp. 225–226).

**Fix and test:** remove the blanket exclusions, keeping CBLang's level, ordering and storage checks. Split the [current negative test](src/test/java/dev/cblang/semantic/SemanticAnalyzerTest.java#L3621-L3649) into a successful 77/77 overlay and a rejected 01/77 mismatch. Verify the displayed bytes, not just acceptance.

### R6. Equal argument classes do not force the inferred Java type

For `public static <T extends Comparable<T>> T max2(T a, T b)`, pass two object references of the same declared type and return into `java.lang.Object`. [The equal-class branch](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L713-L744) checks only that class. An independent JDK 21 `javac -g` probe with `var` locals and `javap -c -l` confirmed these inferred types:

| Argument class | Inferred `T` |
|---|---|
| `java.sql.Timestamp` | `java.util.Date` |
| `java.time.LocalDate` | `java.time.chrono.ChronoLocalDate` |

**Fix and test:** consider valid common supertypes even when all inputs have the same class. Reverse [the `Timestamp` rejection](src/test/java/dev/cblang/semantic/ClasspathResolverTest.java#L889-L898), keep the mixed `String`/`Integer` rejection, and address I1 below in the same change. JDK 25 currently masks R6.

**Separate raw-type decision:** `<T extends List<? extends Number>> int lst(T x)` with a raw `ArrayList` also changed from accepted to rejected on JDK 21. `javac -Xlint:unchecked` emits an **unchecked invocation warning**. This is not a clean inference example; decide whether CBLang accepts unchecked calls before changing [wildcard validation](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L871-L905).

### R7–R8. Bridge filtering misses inherited methods and loads private signatures

Both results reproduced on both JDKs. [`isGenericOverrideParameterBridge`](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L569-L603) scans `declaringClass.getDeclaredMethods()`, which excludes inherited methods but includes private ones.

- **R7:** compile `public class Impl { public void accept(String s) {} }` and `public class Sub extends Impl implements java.util.function.Consumer<String> {}`. The bridge `Sub.accept(Object)` survives because `accept(String)` lives on `Impl`. `INVOKE` with an `Integer` passes `build` and fails `build --compile` with `Integer cannot be converted to String`.
- **R8:** compile `Holder implements Comparable<Holder>` with a public `compareTo(Holder)` returning `7` and `private void helper(Missing m) {}`. Omit `Missing.class` from the CLI classpath. Calling `compareTo` now fails with `missing dependency (q/Missing)` even though the public API is usable.

**Fix and test:** match bridges against public methods visible on the declaring type, including inherited ones. Reuse the public candidate set where possible. Assert both early rejection of the invalid argument and successful execution with the private dependency absent.

### R9. A key overflow check takes precedence over the open-mode error

Use sequential `RELATIVE` access with `RELATIVE KEY IS RK`, `RK PIC 9`. Write nine records, close, reopen `INPUT` or `I-O`, read all nine, then `WRITE F-REC INVALID KEY DISPLAY "INVALID" END-WRITE`.

The [generated guard](src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java#L1341-L1365) sees the last **read** key of 9 and returns `24` before [the runtime](cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalRelativeHandle.java#L223-L241) can return `48`. The `I-O` operation is invalid for sequential relative access (IBM p. 483); `48` here is CBLang's own mode check. In a control run left open for `OUTPUT`, the tenth write changed from `00` to the intended `24`.

**Fix and test:** enforce open-mode eligibility before the overflow guard. Retain `24` for actual output overflow and ensure the other two modes do not enter `INVALID KEY`.

## Other actionable findings

### I1. Medium — JDK-dependent generic validation, pre-existing

The old resolver already compared generic declarations by identity. The current code uses **positive** identity at [line 629](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L628-L631) and **negative** identity at [line 657](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L657-L659). For `max2` obtained through `Class.getMethods()`, the declaring `Method` was equal on both JDKs but identical only on 21.

| Probe | Parent, 21 and 25 | Reviewed, 21 | Reviewed, 25 |
|---|---|---|---|
| `max2(String, Integer)` | Passes source build, fails `javac` | Rejected by resolver | Passes source build, fails `javac` |
| R6's two same-type calls | Compile | Rejected by resolver | Compile |

Use `exec.equals(tv.getGenericDeclaration())` at the first site and its **negation** at the second. Test R6 and the invalid pair on both JVMs. This evidence establishes a 21/25 difference, not a JDK 22 cutoff or a bypass of all generic checks.

### I2. Medium — a stale varargs assumption rejects a valid direct call

Both revisions reject this call on both JDKs as shadowed by the two-argument overload:

```java
public static int pick(CharSequence prefix, String... args) { return args.length; }
public static int pick(String prefix, Object arg) { return -1; }
```

```cobol
INVOKE JAPI "pick" USING "A" "B" "C" RETURNING WS-N
```

The stale comment is at [line 1164, not 228](src/main/java/dev/cblang/semantic/ClasspathResolver.java#L1164-L1205). The adjacent check models a two-argument call with a packed array, while [codegen can emit three arguments directly](src/main/java/dev/cblang/codegen/FileIoInteropEmitter.java#L178-L209). To isolate this, I generated Java with only the varargs overload visible, then compiled and ran that source against **both** overloads on JDK 21. `q.Api.pick("A", "B", "C")` printed `0002`.

**Fix and test:** check shadowing against the actual emitted argument list. Keep packed-array checks for calls that really are packed, including the single-null and array cases.

### D1. Medium — a repeated group with a variable-length row needs an explicit boundary

```cobol
01 WS-CNT PIC 9 VALUE 2.
01 REC.
   05 T OCCURS 3.
      10 U OCCURS 1 TO 5 DEPENDING ON WS-CNT PIC X.
PROCEDURE DIVISION.
    DISPLAY "LEN=" FUNCTION LENGTH(REC).
```

Both revisions accept this layout. **`FUNCTION LENGTH(REC)` changed from 15 to 12.** The alternative `LENGTH OF REC` in one review fails on both with `Undefined variable 'LENGTH OF REC'`.

[Layout validation](src/main/java/dev/cblang/semantic/DataLayoutCalculator.java#L405-L424) checks later siblings. [Code generation](src/main/java/dev/cblang/codegen/JavaCodeGenerator.java#L749-L793) keeps a stride of five for earlier rows and shortens only the last: `(3 − 1) × 5 + 2 = 12`. This is the span through the last active byte in fixed-stride storage. Full capacity is 15; three contiguous active rows would occupy 6. Neither alternative was measured on IBM.

IBM classifies a table with variable-length elements as complex ODO ([example][odo]; language reference pp. 205–206). [Phase 3](docs/phase-3-design.md#L151-L153) defers complex layouts but defines the rejection rule around following siblings. **Recommendation:** explicitly defer ODO beneath a fixed or variable `OCCURS` ancestor and diagnose it at layout time. Keep trailing ODO inside ordinary, nonrepeating groups. Do not change only the length to 6 while offsets still use five-byte strides.

## Intentional restrictions and lower-priority claims

| Claim | Evidence and disposition |
|---|---|
| Case-only Java class collision | On Linux, `AB-C` and `ABC` compiled together as `AbC` and `Abc` before; [the CLI now folds case](src/main/java/dev/cblang/cli/Main.java#L262-L283). [A test requires atomic rejection](src/test/java/dev/cblang/cli/CliTest.java#L192-L218). Keep the portability policy, name **both** classes in the diagnostic and document it. |
| Padded paths | With `resolveRelativePaths(Path.of("/work"))`, `" out/a.dat"` changed from `"/work/ out/a.dat"` to `"/work/out/a.dat"`. `" /tmp/a.dat"` retains its leading space on both. The absolute early return predates the commit; [relative trimming is new](cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java#L497-L519) and [tested](cblang-runtime/src/test/java/dev/cblang/runtime/config/CblangConfigTest.java#L558-L570). Define one whitespace rule for filesystem paths without altering DD or URI targets. |
| Unsigned eight-byte binary | `getBinLong(..., 8, false)` on `8000000000000000` changed from `Long.MIN_VALUE` to `0`; all `FF` changed from `-1` to `Long.MAX_VALUE`. [Masking](cblang-runtime/src/main/java/dev/cblang/runtime/data/CblCodec.java#L247-L265) loses the high bit. Neither result represents the unsigned value. Specify behavior for out-of-range external or overlaid bytes; exact support requires a wider representation. Saturation is also lossy. |
| Corrupt relative slot | An oversized stored length already returned `39`; [more corrupt cases now do](cblang-runtime/src/main/java/dev/cblang/runtime/io/LocalRelativeHandle.java#L64-L85). [A test expects `39` after successful `OPEN`](cblang-runtime/src/test/java/dev/cblang/runtime/io/LocalFileBackendTest.java#L1902-L1930). IBM table 34 uses `39` for an `OPEN` attribute conflict (p. 301). Decide whether to document this backend convention or reserve `39` for `OPEN` and use `30` for mid-read corruption. |
| Edited indexed keys | `PIC XBX`, `PIC ZZ9`, and `PIC 999 BLANK WHEN ZERO` compiled before and are rejected now. [The validator](src/main/java/dev/cblang/semantic/DataDivisionValidator.java#L1324-L1351) implements the [Phase 3 allowlist](docs/phase-3-design.md#L210-L212). Treat as a documented restriction. |
| Profile controls | The [config](cblang-runtime/src/main/java/dev/cblang/runtime/config/CblangConfig.java#L830-L836), [CLI](src/main/java/dev/cblang/cli/CliOptions.java#L456-L463), and [packager](src/main/java/dev/cblang/compiler/JarPackager.java#L134-L141) check `< 0x20`. Escaped U+001F is newly rejected in TOML; U+007F and U+0085 pass on both revisions. DEL is ASCII; C1 is not. Align the diagnostic and intended range. |
| Mid-line `COPY` | [Newline detection](src/main/java/dev/cblang/parser/Parser.java#L3090-L3095) now uses the expanded token stream, not source-file identity. A valid mid-line copy printed `12` on both; removing the preceding period produced the same missing-period diagnostic on both. No regression demonstrated by these probes. |

## Suggested fix order

1. **R1, R2, R4:** assert record identity, complete output and the changed table element. These failures are invisible to exit-code checks.
2. **R3, R5, R9:** restore accepted declarations and status precedence while preserving the singular-unit and true-overflow controls.
3. **I1 + R6, then R7–R8 and I2:** exercise both semantic resolution and the compiled Java on both tested JDKs. Keep unchecked raw calls a separate policy decision.
4. **D1:** settle and document the repeated-row boundary before relying on these lengths for file or interop buffers. Track the lower-priority policy items separately.

[ibm]: https://www.ibm.com/docs/en/SS6SG3_6.4.0/pdf/lrmvs.pdf
[odo]: https://www.ibm.com/docs/en/cobol-zos/6.4.0?topic=depending-example-complex-odo
