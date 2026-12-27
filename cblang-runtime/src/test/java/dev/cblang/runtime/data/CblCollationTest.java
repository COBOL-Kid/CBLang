package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class CblCollationTest {

  @Test
  void nativeStandardAndEbcdicOrdersFollowSpec() {
    CblCollation asciiCol = CblCollation.nativeFor(CblEncoding.ASCII);
    CblCollation std1 = CblCollation.standard1();
    CblCollation std2 = CblCollation.standard2();
    CblCollation ebcdicCol = CblCollation.ebcdic();
    CblCollation native1047 = CblCollation.nativeFor(CblEncoding.IBM_1047);
    assertEquals(ebcdicCol, CblCollation.ebcdic(CblEncoding.ASCII));
    assertEquals(ebcdicCol, CblCollation.ebcdic(CblEncoding.IBM_037));
    assertEquals(ebcdicCol, CblCollation.ebcdic(CblEncoding.IBM_1047));

    // ASCII / STANDARD-1 / STANDARD-2: ' ' < '0' < 'A' < 'a'
    for (CblCollation col : new CblCollation[] {asciiCol, std1, std2}) {
      assertTrue(col.compare(" ", "0") < 0);
      assertTrue(col.compare("0", "A") < 0);
      assertTrue(col.compare("A", "a") < 0);
      assertEquals('\u0000', col.lowValue());
      assertEquals('\u00FF', col.highValue());
    }

    // EBCDIC / NATIVE under IBM-1047: ' ' < 'a' < 'A' < '0'
    for (CblCollation col : new CblCollation[] {ebcdicCol, native1047}) {
      assertTrue(col.compare(" ", "a") < 0);
      assertTrue(col.compare("a", "A") < 0);
      assertTrue(col.compare("A", "0") < 0);
      assertEquals('\u0000', col.lowValue());
      assertEquals('\u009F', col.highValue());
      assertEquals((byte) 0xFF, CblEncoding.IBM_1047.encodeChar(col.highValue()));
    }

    // CblData and CblFunctions collation-aware overloads honor EBCDIC order.
    assertTrue(CblData.cmpAlpha("A1", "1A", ebcdicCol) < 0);
    assertTrue(CblData.cmpAlpha("A1", "1A", std1) > 0);
    assertEquals("9", CblFunctions.maxAlpha(ebcdicCol, "a", "Z", "9"));
    assertEquals("a", CblFunctions.minAlpha(ebcdicCol, "a", "Z", "9"));
    assertEquals("a", CblFunctions.maxAlpha(std1, "a", "Z", "9"));
    assertEquals("9", CblFunctions.minAlpha(std1, "a", "Z", "9"));
  }

  @Test
  void customSequenceSupportsDescendingThruAlsoOrdinalsAndUnlistedFallback() {
    CblCollation reverseAlpha =
        CblCollation.custom(
            CblEncoding.ASCII,
            List.of(
                new CblCollation.CharRange('Z', 'A'),
                new CblCollation.Also(
                    List.of(new CblCollation.SingleChar('0'), new CblCollation.SingleChar('1'))),
                new CblCollation.SingleOrdinal(33))); // ASCII 0x20 (' ')

    assertTrue(reverseAlpha.compare("Z", "A") < 0);
    assertTrue(reverseAlpha.compare("M", "B") < 0);
    assertEquals(0, reverseAlpha.compare("0", "1"));
    assertTrue(reverseAlpha.compare("A", "0") < 0);
    assertTrue(reverseAlpha.compare("0", " ") < 0);
    assertTrue(reverseAlpha.compare(" ", "a") < 0); // unlisted 'a' follows in native order
    assertEquals('Z', reverseAlpha.lowValue());
    assertEquals('\u00FF', reverseAlpha.highValue());
    assertEquals("ZZZ", reverseAlpha.lowValueString(3));

    // Ordinal range 1-based in EBCDIC (194 = 0xC1 = 'A', 196 = 0xC3 = 'C').
    CblCollation ebcdicOrd =
        CblCollation.custom(
            CblEncoding.IBM_037, List.of(new CblCollation.OrdinalRange(196, 194))); // 'C', 'B', 'A'
    assertTrue(ebcdicOrd.compare("C", "B") < 0);
    assertTrue(ebcdicOrd.compare("B", "A") < 0);
    assertEquals('C', ebcdicOrd.lowValue());
  }

  @Test
  void customSequenceRejectsDuplicatesNullsAndOutOfBoundsOrdinals() {
    assertThrows(IllegalArgumentException.class, () -> new CblCollation.SingleOrdinal(0));
    assertThrows(IllegalArgumentException.class, () -> new CblCollation.SingleOrdinal(257));
    assertThrows(IllegalArgumentException.class, () -> new CblCollation.OrdinalRange(1, 257));
    assertThrows(NullPointerException.class, () -> CblCollation.custom(CblEncoding.ASCII, null));
    assertThrows(
        NullPointerException.class,
        () -> CblCollation.custom(CblEncoding.ASCII, Collections.singletonList(null)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CblCollation.custom(
                CblEncoding.ASCII,
                List.of(new CblCollation.SingleChar('A'), new CblCollation.SingleChar('A'))));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CblCollation.custom(
                CblEncoding.ASCII,
                List.of(new CblCollation.Also(List.of(new CblCollation.SingleChar('A'))))));
  }

  @Test
  void alsoAtMinAndMaxRankFollowsCobolLowAndHighValueRules() {
    // When all 256 characters are explicitly listed:
    // LOW-VALUE = first character of min-rank ALSO group; HIGH-VALUE = last of max-rank ALSO group.
    CblCollation col =
        CblCollation.custom(
            CblEncoding.ASCII,
            List.of(
                new CblCollation.Also(
                    List.of(new CblCollation.SingleOrdinal(1), new CblCollation.SingleOrdinal(2))),
                new CblCollation.OrdinalRange(3, 254),
                new CblCollation.Also(
                    List.of(
                        new CblCollation.SingleOrdinal(255),
                        new CblCollation.SingleOrdinal(256)))));
    assertEquals('\u0000', col.lowValue());
    assertEquals('\u00FF', col.highValue());
    assertEquals(0, col.compare("\u0000", "\u0001"));
    assertEquals(0, col.compare("\u00FE", "\u00FF"));
  }

  @Test
  void equalsAndHashCodeCompareWeightTableAndLowHighValues() {
    CblCollation customA =
        CblCollation.custom(CblEncoding.ASCII, List.of(new CblCollation.CharRange('Z', 'A')));
    CblCollation customB =
        CblCollation.custom(CblEncoding.ASCII, List.of(new CblCollation.CharRange('Z', 'A')));
    assertEquals(customA, customB);
    assertEquals(customA.hashCode(), customB.hashCode());

    CblCollation emptyAscii = CblCollation.custom(CblEncoding.ASCII, List.of());
    assertEquals(CblCollation.nativeFor(CblEncoding.ASCII), emptyAscii);
    assertEquals(CblCollation.nativeFor(CblEncoding.ASCII).hashCode(), emptyAscii.hashCode());

    CblCollation emptyEbcdic = CblCollation.custom(CblEncoding.IBM_037, List.of());
    assertEquals(CblCollation.ebcdic(), emptyEbcdic);
    assertEquals(CblCollation.ebcdic().hashCode(), emptyEbcdic.hashCode());

    assertNotEquals(
        CblCollation.nativeFor(CblEncoding.IBM_037), CblCollation.nativeFor(CblEncoding.IBM_1047));
    assertNotEquals(CblCollation.nativeFor(CblEncoding.ASCII), customA);

    // Same weights with different min-rank ALSO ordering differ in lowValue() and are not equal.
    CblCollation alsoAb =
        CblCollation.custom(
            CblEncoding.ASCII,
            List.of(
                new CblCollation.Also(
                    List.of(new CblCollation.SingleChar('A'), new CblCollation.SingleChar('B')))));
    CblCollation alsoBa =
        CblCollation.custom(
            CblEncoding.ASCII,
            List.of(
                new CblCollation.Also(
                    List.of(new CblCollation.SingleChar('B'), new CblCollation.SingleChar('A')))));
    assertNotEquals(alsoAb, alsoBa);
  }
}
