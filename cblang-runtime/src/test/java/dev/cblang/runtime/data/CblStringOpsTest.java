package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CblStringOpsTest {

  @Test
  void refModStringAndBufferGetSet() {
    assertEquals("CDE", CblStringOps.refModGet("ABCDEF", 3, 3));
    assertEquals("CDEF", CblStringOps.refModGet("ABCDEF", 3));
    assertEquals("ABXYEF", CblStringOps.refModSet("ABCDEF", 3, 2, "XYZ"));
    assertEquals("ABX EF", CblStringOps.refModSet("ABCDEF", 3, 2, "X"));
    assertEquals("AB12  ", CblStringOps.refModSet("ABCDEF", 3, "12"));

    byte[] buf = new byte[10];
    CblCodec.putAlpha(buf, 2, 6, "ABCDEF");
    assertEquals("CDE", CblStringOps.refModGet(buf, 2, 6, 3, 3));
    assertEquals("DEF", CblStringOps.refModGet(buf, 2, 6, 4));
    CblStringOps.refModSet(buf, 2, 6, 2, 3, "99");
    assertEquals("A99 EF", CblCodec.getAlpha(buf, 2, 6));

    assertThrows(IndexOutOfBoundsException.class, () -> CblStringOps.refModGet("ABC", 0, 1));
    assertThrows(IndexOutOfBoundsException.class, () -> CblStringOps.refModGet("ABC", 4, 1));
    assertThrows(IndexOutOfBoundsException.class, () -> CblStringOps.refModGet("ABC", 2, 3));
    assertThrows(IndexOutOfBoundsException.class, () -> CblStringOps.refModGet("ABC", 2, -1));
  }

  @Test
  void refModBufferEncodingOverloadsHandleEbcdicAndNullFallback() {
    CblEncoding ebcdic = CblEncoding.IBM_1047;
    byte[] buf = new byte[10];
    java.util.Arrays.fill(buf, (byte) 0x7F);
    CblCodec.putAlpha(buf, 2, 6, "ABCDEF", ebcdic);

    assertEquals("CDE", CblStringOps.refModGet(buf, 2, 6, 3, 3, ebcdic));
    assertEquals("DEF", CblStringOps.refModGet(buf, 2, 6, 4, ebcdic));

    // Bounded refModSet pads short values with EBCDIC space (0x40), not ASCII (0x20).
    CblStringOps.refModSet(buf, 2, 6, 2, 3, "9", ebcdic);
    assertEquals("A9  EF", CblCodec.getAlpha(buf, 2, 6, ebcdic));
    assertEquals((byte) 0xF9, buf[3]);
    assertEquals((byte) 0x40, buf[4]);
    assertEquals((byte) 0x40, buf[5]);
    assertEquals((byte) 0x7F, buf[1]);
    assertEquals((byte) 0x7F, buf[8]);

    // Unbounded refModSet from start to end of field pads tail with EBCDIC space (0x40).
    CblStringOps.refModSet(buf, 2, 6, 4, "Z", ebcdic);
    assertEquals("A9 Z  ", CblCodec.getAlpha(buf, 2, 6, ebcdic));
    assertEquals((byte) 0x40, buf[6]);
    assertEquals((byte) 0x40, buf[7]);

    // Null values fill target slice with EBCDIC spaces.
    CblStringOps.refModSet(buf, 2, 6, 1, 2, null, ebcdic);
    assertEquals((byte) 0x40, buf[2]);
    assertEquals((byte) 0x40, buf[3]);
    CblStringOps.refModSet(buf, 2, 6, 4, null, ebcdic);
    assertEquals("      ", CblCodec.getAlpha(buf, 2, 6, ebcdic));
    for (int i = 2; i < 8; i++) {
      assertEquals((byte) 0x40, buf[i]);
    }

    // Null CblEncoding falls back to ASCII (0x20 space padding).
    byte[] asciiBuf = new byte[8];
    CblCodec.putAlpha(asciiBuf, 1, 6, "ABCDEF");
    assertEquals("BCD", CblStringOps.refModGet(asciiBuf, 1, 6, 2, 3, null));
    assertEquals("EF", CblStringOps.refModGet(asciiBuf, 1, 6, 5, null));
    CblStringOps.refModSet(asciiBuf, 1, 6, 2, 3, "X", null);
    assertEquals("AX  EF", CblCodec.getAlpha(asciiBuf, 1, 6));
    assertEquals((byte) 0x20, asciiBuf[3]);
    assertEquals((byte) 0x20, asciiBuf[4]);
    CblStringOps.refModSet(asciiBuf, 1, 6, 5, "Q", null);
    assertEquals("AX  Q ", CblCodec.getAlpha(asciiBuf, 1, 6));
    assertEquals((byte) 0x20, asciiBuf[6]);
  }

  @Test
  void stringAndOverflow() {
    CblStringOps.StringResult res =
        CblStringOps.string(
            "          ",
            1,
            new String[] {"HELLO   ", "-", "WORLD   "},
            new String[] {" ", null, " "});
    assertEquals("HELLO-WORL", res.value());
    assertEquals(11, res.pointer());
    assertTrue(res.overflow());

    CblStringOps.StringResult ok =
        CblStringOps.string("..........", 3, new String[] {"AB ", "CD"}, new String[] {" ", null});
    assertEquals("..ABCD....", ok.value());
    assertEquals(7, ok.pointer());
    assertFalse(ok.overflow());
  }

  @Test
  void unstringWithDelimitersAndAll() {
    CblStringOps.UnstringResult res =
        CblStringOps.unstring(
            "ALPHA,,BETA;GAMMA",
            1,
            new String[] {",", ";"},
            new boolean[] {true, false},
            new int[] {10, 10, 10});
    assertFalse(res.overflow());
    assertEquals(3, res.receivingCount());
    assertEquals("ALPHA", res.values()[0]);
    assertEquals(",", res.delimiters()[0]);
    assertEquals(5, res.counts()[0]);
    assertEquals("BETA", res.values()[1]);
    assertEquals(";", res.delimiters()[1]);
    assertEquals("GAMMA", res.values()[2]);
    assertEquals("", res.delimiters()[2]);
  }

  @Test
  void inspectTallyReplaceConvert() {
    assertEquals(
        3L, CblStringOps.inspectTally("AABAABAA", CblStringOps.MODE_ALL, "AA", null, null));
    assertEquals(
        3L, CblStringOps.inspectTally("0001200", CblStringOps.MODE_LEADING, "0", null, null));
    assertEquals(
        2L, CblStringOps.inspectTally("XX(AB)YY", CblStringOps.MODE_CHARACTERS, null, ")", "("));

    assertEquals(
        "XXBXXBXX",
        CblStringOps.inspectReplace("AABAABAA", CblStringOps.MODE_ALL, "AA", "XX", null, null));
    assertEquals(
        "XXBAABAA",
        CblStringOps.inspectReplace("AABAABAA", CblStringOps.MODE_FIRST, "AA", "XX", null, null));
    assertEquals(
        "   1200",
        CblStringOps.inspectReplace("0001200", CblStringOps.MODE_LEADING, "0", " ", null, null));
    assertEquals(
        "HELLO_WORLD",
        CblStringOps.inspectConvert("hello-world", "abcdehlorw-", "ABCDEHLORW_", null, null));
  }

  @Test
  void multiPhraseInspectSinglePassAndWindowEdgeCases() {
    assertEquals(
        "BABA",
        CblStringOps.inspectReplace(
            "ABAB",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_ALL},
            new String[] {"A", "B"},
            new String[] {"B", "A"},
            new String[] {null, null},
            new String[] {null, null}));
    assertEquals(
        "BCBCBC",
        CblStringOps.inspectReplace(
            "ABABAB",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_ALL},
            new String[] {"A", "B"},
            new String[] {"B", "C"},
            new String[] {null, null},
            new String[] {null, null}));
    long[] counts =
        CblStringOps.inspectTally(
            "AAA",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_ALL},
            new String[] {"AA", "A"},
            new String[] {null, null},
            new String[] {null, null});
    assertEquals(1L, counts[0]);
    assertEquals(1L, counts[1]);
    // BEFORE delimiter appearing prior to AFTER delimiter yields an empty window.
    assertEquals(
        0L, CblStringOps.inspectTally("XABYX", CblStringOps.MODE_CHARACTERS, null, "X", "Y"));
    assertEquals(
        "XABYX", CblStringOps.inspectReplace("XABYX", CblStringOps.MODE_ALL, "A", "Z", "X", "Y"));
  }

  @Test
  void inspectWindowCrossingLeadingDeactivationAndFirstMode() {
    long[] tally =
        CblStringOps.inspectTally(
            "XAAZAA",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_LEADING, CblStringOps.MODE_FIRST},
            new String[] {"YA", "A", "A"},
            new String[] {null, null, null},
            new String[] {null, "X", null});
    assertEquals(0L, tally[0]);
    assertEquals(2L, tally[1]);
    assertEquals(1L, tally[2]);

    // Multi-char match spanning into another rule's AFTER window deactivates LEADING across that
    // boundary.
    long[] crossWindow =
        CblStringOps.inspectTally(
            "XXAAA",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_LEADING},
            new String[] {"XX", "A"},
            new String[] {null, null},
            new String[] {null, "X"});
    assertEquals(1L, crossWindow[0]);
    assertEquals(0L, crossWindow[1]);

    // Control case: match ending right before the AFTER window starts does NOT deactivate LEADING.
    long[] stayActive =
        CblStringOps.inspectTally(
            "XAAA",
            new int[] {CblStringOps.MODE_ALL, CblStringOps.MODE_LEADING},
            new String[] {"X", "A"},
            new String[] {null, null},
            new String[] {null, "X"});
    assertEquals(1L, stayActive[0]);
    assertEquals(3L, stayActive[1]);

    assertEquals(1L, CblStringOps.inspectTally("BAAAB", CblStringOps.MODE_FIRST, "A", null, null));
    assertEquals(
        "BZAA", CblStringOps.inspectReplace("BAAA", CblStringOps.MODE_FIRST, "A", "Z", null, null));
    assertEquals("****", CblStringOps.inspectConvert("ABCD", "ABCD", "*", true, null, null));
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABCD", "ABCD", "*", false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABCD", "", "ABC", false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABCD", "", "A", false, null, null));
    assertEquals("ABCD", CblStringOps.inspectConvert("ABCD", null, "ABC", false, null, null));
    assertEquals("ABCD", CblStringOps.inspectConvert("ABCD", "ABC", null, false, null, null));
    assertEquals("ABCD", CblStringOps.inspectConvert("ABCD", null, null, false, null, null));

    // Supplied empty BEFORE/AFTER delimiters fail even when the other delimiter misses.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CblStringOps.inspectReplace("ABC", CblStringOps.MODE_CHARACTERS, null, "Z", null, ""));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CblStringOps.inspectReplace("ABC", CblStringOps.MODE_CHARACTERS, null, "Z", "", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectReplace("ABC", CblStringOps.MODE_CHARACTERS, null, "Z", "", "Q"));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectReplace("ABC", CblStringOps.MODE_CHARACTERS, null, "Z", "Q", ""));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectTally("ABC", CblStringOps.MODE_CHARACTERS, null, "", "Q"));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABC", "A", "Z", false, "", "Q"));

    // Non-CHARACTERS TALLYING patterns and CONVERTING FROM/TO must not be empty.
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectTally("ABC", CblStringOps.MODE_ALL, "", null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectTally("ABC", CblStringOps.MODE_LEADING, null, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABC", "", " ", true, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABC", "", "", false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblStringOps.inspectConvert("ABC", "A", "", true, null, null));
  }
}
