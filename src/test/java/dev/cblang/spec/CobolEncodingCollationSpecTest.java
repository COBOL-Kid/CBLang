package dev.cblang.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.compiler.JavaSourceCompiler;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.runtime.io.CblConsole;
import dev.cblang.support.CobolTestHarness;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Conformance tests for Phase 4.1 runtime EBCDIC encodings and SPECIAL-NAMES collating order. */
@Tag("spec")
class CobolEncodingCollationSpecTest {

  @TempDir Path tempDir;

  @Test
  void sameCompiledProgramRunsUnderAsciiIbm037AndIbm1047() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BUILD-ONCE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-REC.
           05 WS-TXT PIC X(4) VALUE "A1".
           05 WS-NUM PIC S9(4) VALUE -123.
           05 WS-SEP PIC S9(2) SIGN LEADING SEPARATE VALUE -5.
        01 WS-LOW PIC X VALUE "a".
        01 WS-UPP PIC X VALUE "A".
           88 IS-HIGH-LET VALUES "A" THRU "Z".
        01 WS-DIG PIC X VALUE "0".
        PROCEDURE DIVISION.
            IF WS-UPP < WS-DIG
                DISPLAY "ORDER=EBCDIC"
            ELSE
                DISPLAY "ORDER=ASCII"
            END-IF.
            IF WS-LOW < WS-UPP
                DISPLAY "CASE=LOWER-FIRST"
            ELSE
                DISPLAY "CASE=UPPER-FIRST"
            END-IF.
            DISPLAY "MAX=" FUNCTION MAX(WS-LOW WS-UPP WS-DIG).
            DISPLAY "MIN=" FUNCTION MIN(WS-LOW WS-UPP WS-DIG).
            DISPLAY "TXT=" WS-TXT.
            IF IS-HIGH-LET
                DISPLAY "L88=Y"
            END-IF.
            DISPLAY "NUM=" WS-NUM.
            DISPLAY "SEP=" WS-SEP.
            EVALUATE WS-UPP
                WHEN "0" THRU "a"
                    DISPLAY "EVAL=ASCII-RANGE"
                WHEN "a" THRU "0"
                    DISPLAY "EVAL=EBCDIC-RANGE"
                WHEN OTHER
                    DISPLAY "EVAL=OTHER"
            END-EVALUATE.
            STOP RUN.
        """;

    var gen =
        CobolTestHarness.transpile(
            src,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path outDir = Files.createTempDirectory(tempDir, "build-once-");
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    // Execute the exact same compiled class under ASCII, IBM-037, and IBM-1047.
    assertEquals(
        List.of(
            "ORDER=ASCII",
            "CASE=UPPER-FIRST",
            "MAX=a",
            "MIN=0",
            "TXT=A1  ",
            "L88=Y",
            "NUM=-0123",
            "SEP=-05",
            "EVAL=ASCII-RANGE"),
        runWithEncoding(outDir, gen.className(), CblEncoding.ASCII));

    for (CblEncoding enc : new CblEncoding[] {CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of(
              "ORDER=EBCDIC",
              "CASE=LOWER-FIRST",
              "MAX=0",
              "MIN=a",
              "TXT=A1  ",
              "L88=Y",
              "NUM=-0123",
              "SEP=-05",
              "EVAL=EBCDIC-RANGE"),
          runWithEncoding(outDir, gen.className(), enc),
          enc.name());
    }
  }

  @Test
  void searchAllHonorsNativeEbcdicAndCustomAlphabetCollation() throws Exception {
    String nativeSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-NATIVE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 ASC-TAB.
           05 ASC-ROW OCCURS 3 TIMES ASCENDING KEY IS ASC-K INDEXED BY IX-A.
              10 ASC-K PIC X(2).
              10 ASC-V PIC X(2).
        01 EBC-TAB.
           05 EBC-ROW OCCURS 3 TIMES ASCENDING KEY IS EBC-K INDEXED BY IX-E.
              10 EBC-K PIC X(2).
              10 EBC-V PIC X(2).
        PROCEDURE DIVISION.
            MOVE "1AV1A1V2a1V3" TO ASC-TAB.
            MOVE "a1V3A1V21AV1" TO EBC-TAB.
            SEARCH ALL ASC-ROW
                AT END DISPLAY "ASC-1A=MISS"
                WHEN ASC-K(IX-A) = "1A"
                    DISPLAY "ASC-1A=" ASC-V(IX-A)
            END-SEARCH.
            SEARCH ALL EBC-ROW
                AT END DISPLAY "EBC-1A=MISS"
                WHEN EBC-K(IX-E) = "1A"
                    DISPLAY "EBC-1A=" EBC-V(IX-E)
            END-SEARCH.
            SEARCH ALL EBC-ROW
                AT END DISPLAY "EBC-a1=MISS"
                WHEN EBC-K(IX-E) = "a1"
                    DISPLAY "EBC-a1=" EBC-V(IX-E)
            END-SEARCH.
            STOP RUN.
        """;
    var natGen =
        CobolTestHarness.transpile(
            nativeSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path natDir = Files.createTempDirectory(tempDir, "search-native-");
    var natCompiled = JavaSourceCompiler.compile(natGen, natDir);
    assertTrue(natCompiled.success(), () -> natCompiled.diagnostics().toString());

    assertEquals(
        List.of("ASC-1A=V1", "EBC-1A=MISS", "EBC-a1=MISS"),
        runWithEncoding(natDir, natGen.className(), CblEncoding.ASCII));
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("ASC-1A=MISS", "EBC-1A=V1", "EBC-a1=V3"),
          runWithEncoding(natDir, natGen.className(), enc),
          enc.name());
    }

    String customSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SEARCH-REV.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS REV-SEQ.
        SPECIAL-NAMES.
            ALPHABET REV-SEQ IS "Z" THRU "A".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 REV-TAB.
           05 REV-ROW OCCURS 4 TIMES ASCENDING KEY IS RK INDEXED BY RIX.
              10 RK PIC X(2).
              10 RV PIC X(2).
        PROCEDURE DIVISION.
            MOVE "ZZR1MMR2DDR3AAR4" TO REV-TAB.
            SEARCH ALL REV-ROW
                AT END DISPLAY "AA=MISS"
                WHEN RK(RIX) = "AA"
                    DISPLAY "AA=" RV(RIX)
            END-SEARCH.
            SEARCH ALL REV-ROW
                AT END DISPLAY "ZZ=MISS"
                WHEN RK(RIX) = "ZZ"
                    DISPLAY "ZZ=" RV(RIX)
            END-SEARCH.
            SEARCH ALL REV-ROW
                AT END DISPLAY "BB=MISS"
                WHEN RK(RIX) = "BB"
                    DISPLAY "BB=" RV(RIX)
            END-SEARCH.
            STOP RUN.
        """;
    var revGen =
        CobolTestHarness.transpile(
            customSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path revDir = Files.createTempDirectory(tempDir, "search-rev-");
    var revCompiled = JavaSourceCompiler.compile(revGen, revDir);
    assertTrue(revCompiled.success(), () -> revCompiled.diagnostics().toString());

    List<String> expectedRev = List.of("AA=R4", "ZZ=R1", "BB=MISS");
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(expectedRev, runWithEncoding(revDir, revGen.className(), enc), enc.name());
    }
  }

  @Test
  void honorsCustomAlphabetAndKeepsDataDivisionHighValueRawUnderStandard1() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. CUSTOM-COL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS REV-SEQ.
        SPECIAL-NAMES.
            ALPHABET REV-SEQ IS "Z" THRU "A", "x" ALSO "y", "0" THRU "9".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X VALUE "A".
        01 WS-Z PIC X VALUE "Z".
        01 WS-LO-X PIC X VALUE "x".
        01 WS-HI-X PIC X VALUE "y".
        01 WS-CODE PIC X VALUE "M".
           88 IN-REV-RANGE VALUES "Z" THRU "A".
        PROCEDURE DIVISION.
            IF WS-Z < WS-A
                DISPLAY "REV=YES"
            ELSE
                DISPLAY "REV=NO"
            END-IF.
            IF WS-LO-X = WS-HI-X
                DISPLAY "ALSO=EQ"
            ELSE
                DISPLAY "ALSO=NE"
            END-IF.
            IF IN-REV-RANGE
                DISPLAY "L88=YES"
            ELSE
                DISPLAY "L88=NO"
            END-IF.
            DISPLAY "MIN=" FUNCTION MIN("A" "Z" "M").
            STOP RUN.
        """;

    var gen =
        CobolTestHarness.transpile(
            src,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path outDir = Files.createTempDirectory(tempDir, "custom-col-");
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    assertEquals(
        List.of("REV=YES", "ALSO=EQ", "L88=YES", "MIN=Z"),
        runWithEncoding(outDir, gen.className(), CblEncoding.IBM_1047));

    // VALUE HIGH-VALUE stays raw 0xFF (decodes to U+009F under IBM-1047), while procedural
    // HIGH-VALUE under STANDARD-1 resolves to U+00FF.
    String splitHighLowSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. SPLIT-HV.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS STD1.
        SPECIAL-NAMES.
            ALPHABET STD1 IS STANDARD-1.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-GRP.
           05 WS-HV PIC X VALUE HIGH-VALUE.
           05 WS-LV PIC X VALUE LOW-VALUE.
        01 WS-PROC-HV PIC X VALUE SPACE.
        PROCEDURE DIVISION.
            MOVE HIGH-VALUE TO WS-PROC-HV.
            IF WS-HV = HIGH-VALUE
                DISPLAY "SAME"
            ELSE
                DISPLAY "SPLIT"
            END-IF.
            IF WS-LV = LOW-VALUE
                DISPLAY "LV-SAME"
            ELSE
                DISPLAY "LV-SPLIT"
            END-IF.
            STOP RUN.
        """;
    var hvGen =
        CobolTestHarness.transpile(
            splitHighLowSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path hvOutDir = Files.createTempDirectory(tempDir, "split-hv-");
    var hvCompiled = JavaSourceCompiler.compile(hvGen, hvOutDir);
    assertTrue(hvCompiled.success(), () -> hvCompiled.diagnostics().toString());
    assertEquals(
        List.of("SPLIT", "LV-SAME"),
        runWithEncoding(hvOutDir, hvGen.className(), CblEncoding.IBM_1047));
  }

  @Test
  void preservesPlainBinaryNumericBytesWhenMovedToGroupAcrossEncodings() throws Exception {
    Path outFile = tempDir.resolve("plain_bin_group.dat");
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. PLAIN-BIN-GRP.
        ENVIRONMENT DIVISION.
        INPUT-OUTPUT SECTION.
        FILE-CONTROL.
            SELECT OUT-FILE ASSIGN TO "%s"
                ORGANIZATION IS SEQUENTIAL.
        DATA DIVISION.
        FILE SECTION.
        FD OUT-FILE.
        01 OUT-REC PIC X(32).
        WORKING-STORAGE SECTION.
        77 PLAIN-C3    PIC S9(5) COMP-3 VALUE -12345.
        77 PLAIN-C3D   PIC S9(3)V9(2) COMP-3 VALUE -12.34.
        77 PLAIN-BIN32 PIC S9(9) COMP VALUE 32.
        77 PLAIN-BIN65 PIC S9(9) COMP-5 VALUE 65.
        77 PLAIN-C1    COMP-1 VALUE 1.5.
        77 PLAIN-C2    COMP-2 VALUE 2.5.
        77 PLAIN-DISP  PIC S9(5) DISPLAY VALUE -12345.
        01 DST-C3-GRP.
           05 DST-C3   PIC S9(5) COMP-3 VALUE 0.
        01 DST-C3-PAD.
           05 DST-C3P  PIC S9(5) COMP-3 VALUE 0.
           05 FILLER   PIC XX VALUE LOW-VALUE.
        01 DST-C3D-GRP.
           05 DST-C3D  PIC S9(3)V9(2) COMP-3 VALUE 0.
        01 DST-B32-GRP.
           05 DST-B32  PIC S9(9) COMP VALUE 0.
        01 DST-B65-GRP.
           05 DST-B65  PIC S9(9) COMP-5 VALUE 0.
        01 DST-C1-GRP.
           05 DST-C1   COMP-1.
        01 DST-C2-GRP.
           05 DST-C2   COMP-2.
        01 DST-DSP-GRP.
           05 DST-DSP  PIC S9(5) DISPLAY VALUE 0.
        01 OUT-BYTES.
           05 O-C3     PIC X(3).
           05 O-C3D    PIC X(3).
           05 O-B32    PIC X(4).
           05 O-B65    PIC X(4).
           05 O-C1     PIC X(4).
           05 O-C2     PIC X(8).
           05 O-DSP    PIC X(5).
           05 O-PAD    PIC X.
        PROCEDURE DIVISION.
            MOVE PLAIN-C3 TO DST-C3-GRP.
            MOVE PLAIN-C3 TO DST-C3-PAD.
            MOVE PLAIN-C3D TO DST-C3D-GRP.
            MOVE PLAIN-BIN32 TO DST-B32-GRP.
            MOVE PLAIN-BIN65 TO DST-B65-GRP.
            MOVE PLAIN-C1 TO DST-C1-GRP.
            MOVE PLAIN-C2 TO DST-C2-GRP.
            MOVE PLAIN-DISP TO DST-DSP-GRP.
            DISPLAY "C3=" DST-C3.
            IF DST-C3 IS NUMERIC
                DISPLAY "C3NUM=Y"
            ELSE
                DISPLAY "C3NUM=N"
            END-IF.
            DISPLAY "C3D=" DST-C3D.
            DISPLAY "BIN32=" DST-B32.
            DISPLAY "BIN65=" DST-B65.
            DISPLAY "C1=" DST-C1.
            DISPLAY "C2=" DST-C2.
            DISPLAY "DISP=" DST-DSP.
            MOVE DST-C3-GRP TO O-C3.
            MOVE DST-C3D-GRP TO O-C3D.
            MOVE DST-B32-GRP TO O-B32.
            MOVE DST-B65-GRP TO O-B65.
            MOVE DST-C1-GRP TO O-C1.
            MOVE DST-C2-GRP TO O-C2.
            MOVE DST-DSP-GRP TO O-DSP.
            MOVE DST-C3-PAD(4:1) TO O-PAD.
            OPEN OUTPUT OUT-FILE.
            MOVE OUT-BYTES TO OUT-REC.
            WRITE OUT-REC.
            CLOSE OUT-FILE.
            STOP RUN.
        """
            .formatted(outFile.toAbsolutePath().toString().replace("\\", "\\\\"));

    var gen =
        CobolTestHarness.transpile(
            src,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path outDir = Files.createTempDirectory(tempDir, "plain-bin-grp-");
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    List<String> expectedDisplay =
        List.of(
            "C3=-12345",
            "C3NUM=Y",
            "C3D=-012.34",
            "BIN32=000000032",
            "BIN65=000000065",
            "C1=1.5",
            "C2=2.5",
            "DISP=-12345");
    byte[] expectedBinaryPrefix =
        new byte[] {
          0x12,
          0x34,
          0x5D, // C3=-12345
          0x01,
          0x23,
          0x4D, // C3D=-012.34
          0x00,
          0x00,
          0x00,
          0x20, // BIN32=32
          0x00,
          0x00,
          0x00,
          0x41, // BIN65=65
          0x3F,
          (byte) 0xC0,
          0x00,
          0x00, // COMP-1=1.5
          0x40,
          0x04,
          0x00,
          0x00,
          0x00,
          0x00,
          0x00,
          0x00 // COMP-2=2.5
        };

    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(expectedDisplay, runWithEncoding(outDir, gen.className(), enc), enc.name());
      byte[] raw = Files.readAllBytes(outFile);
      assertEquals(32, raw.length, enc.name());
      org.junit.jupiter.api.Assertions.assertArrayEquals(
          expectedBinaryPrefix, java.util.Arrays.copyOfRange(raw, 0, 26), enc.name());
      byte[] expectedDisp =
          enc.isEbcdic()
              ? new byte[] {(byte) 0xF1, (byte) 0xF2, (byte) 0xF3, (byte) 0xF4, (byte) 0xD5}
              : new byte[] {0x31, 0x32, 0x33, 0x34, 0x4E};
      org.junit.jupiter.api.Assertions.assertArrayEquals(
          expectedDisp, java.util.Arrays.copyOfRange(raw, 26, 31), enc.name());
      assertEquals(enc.spaceByte(), raw[31], enc.name());
    }
  }

  @Test
  void alphabetIsEbcdicUsesFixedIbm037TableAcrossAllRuntimeEncodings() throws Exception {
    String src =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. FIXED-EBCDIC.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. HOST PROGRAM COLLATING SEQUENCE IS EBC.
        SPECIAL-NAMES.
            ALPHABET EBC IS EBCDIC.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-LB  PIC X VALUE "[".
        01 WS-NOT PIC X VALUE "¬".
        01 WS-RB  PIC X VALUE "]".
        01 WS-UML PIC X VALUE "¨".
        01 WS-CH  PIC X VALUE "¬".
           88 IN-NOT-CARET VALUES "¬" THRU "^".
        PROCEDURE DIVISION.
            IF WS-LB < WS-NOT
                DISPLAY "LB<NOT:T"
            ELSE
                DISPLAY "LB<NOT:F"
            END-IF.
            IF WS-RB < WS-UML
                DISPLAY "RB<UML:T"
            ELSE
                DISPLAY "RB<UML:F"
            END-IF.
            IF IN-NOT-CARET
                DISPLAY "L88=T"
            ELSE
                DISPLAY "L88=F"
            END-IF.
            STOP RUN.
        """;
    var gen =
        CobolTestHarness.transpile(
            src,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            new DiagnosticBag());
    Path outDir = Files.createTempDirectory(tempDir, "fixed-ebcdic-");
    var compiled = JavaSourceCompiler.compile(gen, outDir);
    assertTrue(compiled.success(), () -> compiled.diagnostics().toString());

    List<String> expected = List.of("LB<NOT:F", "RB<UML:T", "L88=T");
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(expected, runWithEncoding(outDir, gen.className(), enc), enc.name());
    }
  }

  @Test
  void pass5ObjectComputerOptionalCollatingAndOrdinalHighLowAlphabet() throws Exception {
    // 1. OBJECT-COMPUTER. IBM-Z PROGRAM SEQUENCE IS <alphabet> (omitting optional COLLATING).
    String optCollatingSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. OPT-COLL.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM SEQUENCE IS REV-SEQ.
        SPECIAL-NAMES.
            ALPHABET REV-SEQ IS "Z" THRU "A".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A PIC X VALUE "A".
        01 WS-Z PIC X VALUE "Z".
        PROCEDURE DIVISION.
            IF WS-Z < WS-A
                DISPLAY "OPT-REV=YES"
            ELSE
                DISPLAY "OPT-REV=NO"
            END-IF.
            DISPLAY "MIN=" FUNCTION MIN(WS-A WS-Z).
            STOP RUN.
        """;
    DiagnosticBag bag1 = new DiagnosticBag();
    var gen1 =
        CobolTestHarness.transpile(
            optCollatingSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            bag1);
    assertTrue(bag1.errors().isEmpty(), () -> bag1.errors().toString());
    Path outDir1 = Files.createTempDirectory(tempDir, "opt-coll-");
    var compiled1 = JavaSourceCompiler.compile(gen1, outDir1);
    assertTrue(compiled1.success(), () -> compiled1.diagnostics().toString());
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("OPT-REV=YES", "MIN=Z"),
          runWithEncoding(outDir1, gen1.className(), enc),
          enc.name());
    }

    // 2. Custom ALPHABET using HIGH-VALUE / LOW-VALUE and 1-based numeric ordinals (65 THRU 90).
    // Ordinal 256 (HIGH-VALUE -> raw 0xFF) gets lowest weight 0, ordinals 65..90 (bytes 0x40..0x59)
    // get weights 1..26, and ordinal 1 (LOW-VALUE -> raw 0x00) gets weight 27 — all ahead of
    // unassigned bytes such as '0' (0x30 in ASCII, 0xF0 in EBCDIC).
    String ordSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. ORD-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM SEQUENCE IS ORD-SEQ.
        SPECIAL-NAMES.
            ALPHABET ORD-SEQ IS HIGH-VALUE, 65 THRU 90, LOW-VALUE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RAW-FF PIC X VALUE HIGH-VALUE.
        01 WS-RAW-00 PIC X VALUE LOW-VALUE.
        01 WS-AT     PIC X VALUE "@".
        01 WS-A      PIC X VALUE "A".
        01 WS-Y      PIC X VALUE "Y".
        01 WS-SP     PIC X VALUE SPACE.
        01 WS-DIG    PIC X VALUE "0".
        01 WS-Z      PIC X VALUE "Z".
        PROCEDURE DIVISION.
            IF WS-RAW-FF = LOW-VALUE
                DISPLAY "FF=LO:Y"
            ELSE
                DISPLAY "FF=LO:N"
            END-IF.
            IF WS-RAW-FF < WS-RAW-00
                DISPLAY "FF<00:Y"
            ELSE
                DISPLAY "FF<00:N"
            END-IF.
            IF WS-RAW-00 < WS-DIG
                DISPLAY "00<DIG:Y"
            ELSE
                DISPLAY "00<DIG:N"
            END-IF.
            IF WS-AT < WS-RAW-00
                DISPLAY "AT<00:Y"
            ELSE
                DISPLAY "AT<00:N"
            END-IF.
            IF WS-A < WS-Y AND WS-Y < WS-RAW-00 AND WS-RAW-00 < WS-Z
                DISPLAY "ASCII-ORD:Y"
            ELSE
                DISPLAY "ASCII-ORD:N"
            END-IF.
            IF WS-SP < WS-RAW-00
                DISPLAY "SP<00:Y"
            ELSE
                DISPLAY "SP<00:N"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag bag2 = new DiagnosticBag();
    var gen2 =
        CobolTestHarness.transpile(
            ordSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            bag2);
    assertTrue(bag2.errors().isEmpty(), () -> bag2.errors().toString());
    Path outDir2 = Files.createTempDirectory(tempDir, "ord-alpha-");
    var compiled2 = JavaSourceCompiler.compile(gen2, outDir2);
    assertTrue(compiled2.success(), () -> compiled2.diagnostics().toString());

    // Under ASCII: 0x40='@', 0x41='A', 0x59='Y' are in 65..90 (< 0x00), while ' '=0x20 and 'Z'=0x5A
    // are unassigned (> 0x00).
    assertEquals(
        List.of("FF=LO:Y", "FF<00:Y", "00<DIG:Y", "AT<00:Y", "ASCII-ORD:Y", "SP<00:N"),
        runWithEncoding(outDir2, gen2.className(), CblEncoding.ASCII));
    // Under EBCDIC (IBM-037 / IBM-1047): 0x40=' ' is ordinal 65 (< 0x00), while '@'=0x7C, 'A'=0xC1,
    // 'Y'=0xE8, '0'=0xF0 are unassigned (> 0x00).
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("FF=LO:Y", "FF<00:Y", "00<DIG:Y", "AT<00:N", "ASCII-ORD:N", "SP<00:Y"),
          runWithEncoding(outDir2, gen2.className(), enc),
          enc.name());
    }
  }

  @Test
  void alphabetLowHighValueThruAndAlsoAndMixedOrdinalRejection() throws Exception {
    // 1. LOW-VALUE THRU "Z": bytes 0x00..native('Z') come before unlisted characters.
    String loThruSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LO-THRU-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM COLLATING SEQUENCE IS LO-SEQ.
        SPECIAL-NAMES.
            ALPHABET LO-SEQ IS LOW-VALUE THRU "Z".
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RAW-00 PIC X VALUE LOW-VALUE.
        01 WS-A      PIC X VALUE "A".
        01 WS-Z      PIC X VALUE "Z".
        01 WS-LOW-A  PIC X VALUE "a".
        01 WS-ZERO   PIC X VALUE "0".
        PROCEDURE DIVISION.
            IF WS-RAW-00 < WS-A AND WS-A < WS-Z
                DISPLAY "LO-A-Z:Y"
            ELSE
                DISPLAY "LO-A-Z:N"
            END-IF.
            IF WS-Z < WS-LOW-A
                DISPLAY "Z<a:Y"
            ELSE
                DISPLAY "Z<a:N"
            END-IF.
            IF WS-Z < WS-ZERO
                DISPLAY "Z<0:Y"
            ELSE
                DISPLAY "Z<0:N"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag loBag = new DiagnosticBag();
    var loGen =
        CobolTestHarness.transpile(
            loThruSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            loBag);
    assertTrue(loBag.errors().isEmpty(), () -> loBag.errors().toString());
    Path loDir = Files.createTempDirectory(tempDir, "lo-thru-");
    var loComp = JavaSourceCompiler.compile(loGen, loDir);
    assertTrue(loComp.success(), () -> loComp.diagnostics().toString());
    // ASCII: '0'(0x30) < 'Z'(0x5A) < 'a'(0x61); EBCDIC: 'a'(0x81) < 'Z'(0xE9) < '0'(0xF0).
    assertEquals(
        List.of("LO-A-Z:Y", "Z<a:Y", "Z<0:N"),
        runWithEncoding(loDir, loGen.className(), CblEncoding.ASCII));
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("LO-A-Z:Y", "Z<a:N", "Z<0:Y"),
          runWithEncoding(loDir, loGen.className(), enc),
          enc.name());
    }

    // 2. "A" THRU HIGH-VALUE: 'A'..0xFF precede SPACE in all 3 encodings, and 'A' is LOW-VALUE.
    String hiThruSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. HI-THRU-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM COLLATING SEQUENCE IS HI-SEQ.
        SPECIAL-NAMES.
            ALPHABET HI-SEQ IS "A" THRU HIGH-VALUE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-A  PIC X VALUE "A".
        01 WS-Z  PIC X VALUE "Z".
        01 WS-SP PIC X VALUE SPACE.
        PROCEDURE DIVISION.
            IF WS-A = LOW-VALUE AND WS-A < WS-Z AND WS-Z < WS-SP
                DISPLAY "HI-THRU:Y"
            ELSE
                DISPLAY "HI-THRU:N"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag hiBag = new DiagnosticBag();
    var hiGen =
        CobolTestHarness.transpile(
            hiThruSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            hiBag);
    assertTrue(hiBag.errors().isEmpty(), () -> hiBag.errors().toString());
    Path hiDir = Files.createTempDirectory(tempDir, "hi-thru-");
    var hiComp = JavaSourceCompiler.compile(hiGen, hiDir);
    assertTrue(hiComp.success(), () -> hiComp.diagnostics().toString());
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("HI-THRU:Y"), runWithEncoding(hiDir, hiGen.className(), enc), enc.name());
    }

    // 3. LOW-VALUE ALSO SPACE and "A" ALSO HIGH-VALUE share equal weights across encodings.
    String alsoSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. LO-ALSO-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM COLLATING SEQUENCE IS ALSO-SEQ.
        SPECIAL-NAMES.
            ALPHABET ALSO-SEQ IS LOW-VALUE ALSO SPACE, "A" ALSO HIGH-VALUE.
        DATA DIVISION.
        WORKING-STORAGE SECTION.
        01 WS-RAW-00 PIC X VALUE LOW-VALUE.
        01 WS-RAW-FF PIC X VALUE HIGH-VALUE.
        01 WS-SP     PIC X VALUE SPACE.
        01 WS-A      PIC X VALUE "A".
        PROCEDURE DIVISION.
            IF WS-RAW-00 = WS-SP AND WS-A = WS-RAW-FF AND WS-SP < WS-A
                DISPLAY "ALSO:Y"
            ELSE
                DISPLAY "ALSO:N"
            END-IF.
            STOP RUN.
        """;
    DiagnosticBag alsoBag = new DiagnosticBag();
    var alsoGen =
        CobolTestHarness.transpile(
            alsoSrc,
            CobolTestHarness.RunOptions.defaults()
                .withFormat(dev.cblang.frontend.SourceFormat.FREE),
            alsoBag);
    assertTrue(alsoBag.errors().isEmpty(), () -> alsoBag.errors().toString());
    Path alsoDir = Files.createTempDirectory(tempDir, "lo-also-");
    var alsoComp = JavaSourceCompiler.compile(alsoGen, alsoDir);
    assertTrue(alsoComp.success(), () -> alsoComp.diagnostics().toString());
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      assertEquals(
          List.of("ALSO:Y"), runWithEncoding(alsoDir, alsoGen.className(), enc), enc.name());
    }

    // 4. Mixing figurative LOW-VALUE with numeric ordinal in THRU must be rejected.
    String badMixSrc =
        """
        IDENTIFICATION DIVISION.
        PROGRAM-ID. BAD-MIX-ALPHA.
        ENVIRONMENT DIVISION.
        CONFIGURATION SECTION.
        OBJECT-COMPUTER. IBM-Z PROGRAM COLLATING SEQUENCE IS BAD-SEQ.
        SPECIAL-NAMES.
            ALPHABET BAD-SEQ IS LOW-VALUE THRU 10.
        PROCEDURE DIVISION.
            STOP RUN.
        """;
    DiagnosticBag badBag = new DiagnosticBag();
    var badPp =
        dev.cblang.frontend.SourcePreprocessor.preprocess(
            "bad-mix.cbl", badMixSrc, dev.cblang.frontend.SourceFormat.FREE, badBag);
    var badProg =
        dev.cblang.parser.Parser.parse(dev.cblang.frontend.Lexer.tokenize(badPp, badBag), badBag);
    dev.cblang.semantic.SemanticAnalyzer.analyze(badProg, badBag);
    assertTrue(
        badBag.errors().stream()
            .anyMatch(d ->
                d.message().contains("THRU endpoints in ALPHABET 'BAD-SEQ' must both be literals")),
        () -> "Expected THRU literal/ordinal mixing error for BAD-SEQ, got: " + badBag.all());
  }

  private static List<String> runWithEncoding(
      Path classesDir, String className, CblEncoding encoding) throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (PrintStream ps = new PrintStream(baos, true, StandardCharsets.UTF_8);
        URLClassLoader cl =
            new URLClassLoader(
                new URL[] {classesDir.toUri().toURL()},
                CobolEncodingCollationSpecTest.class.getClassLoader())) {
      Class<?> cls = cl.loadClass(className);
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .encoding(encoding)
              .console(new CblConsole(new ByteArrayInputStream(new byte[0]), ps, ps))
              .build();
      Constructor<?> ctor = cls.getConstructor(CblRuntimeContext.class);
      Object instance = ctor.newInstance(ctx);
      cls.getMethod("run").invoke(instance);
    }
    String raw = baos.toString(StandardCharsets.UTF_8).stripTrailing();
    return raw.isEmpty() ? List.of() : List.of(raw.split("\\R"));
  }
}
