package dev.cblang.runtime.data;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CblEncodingTest {

  @Test
  void resolvesAliasesAndRejectsUnknownOrBlankNames() {
    assertSame(CblEncoding.ASCII, CblEncoding.of("ascii"));
    assertSame(CblEncoding.ASCII, CblEncoding.of(" ISO-8859-1 "));
    assertSame(CblEncoding.ASCII, CblEncoding.of("latin1"));
    assertSame(CblEncoding.ASCII, CblEncoding.of("8859_1"));

    assertSame(CblEncoding.IBM_037, CblEncoding.of("ibm-037"));
    assertSame(CblEncoding.IBM_037, CblEncoding.of("CP037"));
    assertSame(CblEncoding.IBM_037, CblEncoding.of("ibm037"));

    assertSame(CblEncoding.IBM_1047, CblEncoding.of("ibm-1047"));
    assertSame(CblEncoding.IBM_1047, CblEncoding.of("CP1047"));
    assertSame(CblEncoding.IBM_1047, CblEncoding.of("ibm1047"));

    assertEquals("ascii", CblEncoding.ASCII.name());
    assertEquals("ibm-037", CblEncoding.IBM_037.name());
    assertEquals("ibm-1047", CblEncoding.IBM_1047.name());

    assertEquals((byte) 0x20, CblEncoding.ASCII.spaceByte());
    assertFalse(CblEncoding.ASCII.isEbcdic());
    assertEquals((byte) 0x40, CblEncoding.IBM_037.spaceByte());
    assertTrue(CblEncoding.IBM_037.isEbcdic());
    assertEquals((byte) 0x40, CblEncoding.IBM_1047.spaceByte());
    assertTrue(CblEncoding.IBM_1047.isEbcdic());

    assertThrows(IllegalArgumentException.class, () -> CblEncoding.of(null));
    assertThrows(IllegalArgumentException.class, () -> CblEncoding.of("   "));
    assertThrows(IllegalArgumentException.class, () -> CblEncoding.of("ibm-500"));
    assertThrows(IllegalArgumentException.class, () -> CblEncoding.of("utf-8"));
  }

  @Test
  void allThreeTablesAreStrictlyBijectiveOverAll256CodePoints() {
    for (CblEncoding enc :
        new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
      boolean[] seenChars = new boolean[256];
      for (int b = 0; b < 256; b++) {
        char decoded = enc.decodeByte((byte) b);
        assertTrue(decoded <= 0xFF, enc.name() + " byte " + b + " decoded out of Latin-1");
        assertFalse(seenChars[decoded], enc.name() + " duplicate char U+" + (int) decoded);
        seenChars[decoded] = true;
        assertEquals((byte) b, enc.encodeChar(decoded), enc.name() + " round-trip failed at " + b);
        assertEquals(b, enc.nativeWeight(decoded), enc.name() + " nativeWeight mismatch at " + b);
      }
    }
  }

  @Test
  void capturesExactIbm037VsIbm1047DifferencesAndCoreEbcdicPositions() {
    // Classic EBCDIC space, digits, letters, separate signs.
    assertEquals((byte) 0x40, CblEncoding.IBM_037.encodeChar(' '));
    assertEquals((byte) 0xC1, CblEncoding.IBM_037.encodeChar('A'));
    assertEquals((byte) 0xE9, CblEncoding.IBM_037.encodeChar('Z'));
    assertEquals((byte) 0x81, CblEncoding.IBM_037.encodeChar('a'));
    assertEquals((byte) 0xF0, CblEncoding.IBM_037.encodeChar('0'));
    assertEquals((byte) 0x4E, CblEncoding.IBM_037.encodeChar('+'));
    assertEquals((byte) 0x60, CblEncoding.IBM_037.encodeChar('-'));

    // Exact codepoint differences between IBM-037 and IBM-1047.
    assertEquals((byte) 0xBA, CblEncoding.IBM_037.encodeChar('['));
    assertEquals((byte) 0xAD, CblEncoding.IBM_1047.encodeChar('['));
    assertEquals((byte) 0xBB, CblEncoding.IBM_037.encodeChar(']'));
    assertEquals((byte) 0xBD, CblEncoding.IBM_1047.encodeChar(']'));
    assertEquals((byte) 0xB0, CblEncoding.IBM_037.encodeChar('^'));
    assertEquals((byte) 0x5F, CblEncoding.IBM_1047.encodeChar('^'));
    assertEquals((byte) 0x5F, CblEncoding.IBM_037.encodeChar('\u00AC')); // not-sign
    assertEquals((byte) 0xB0, CblEncoding.IBM_1047.encodeChar('\u00AC'));
    assertEquals((byte) 0xAD, CblEncoding.IBM_037.encodeChar('\u00DD')); // Y acute
    assertEquals((byte) 0xBA, CblEncoding.IBM_1047.encodeChar('\u00DD'));
    assertEquals((byte) 0xBD, CblEncoding.IBM_037.encodeChar('\u00A8')); // diaeresis
    assertEquals((byte) 0xBB, CblEncoding.IBM_1047.encodeChar('\u00A8'));
    assertEquals((byte) 0x25, CblEncoding.IBM_037.encodeChar('\n'));
    assertEquals((byte) 0x15, CblEncoding.IBM_1047.encodeChar('\n'));
    assertEquals((byte) 0x15, CblEncoding.IBM_037.encodeChar('\u0085')); // NEL
    assertEquals((byte) 0x25, CblEncoding.IBM_1047.encodeChar('\u0085'));
  }

  @Test
  void encodesDecodesPadsAndRejectsNonLatin1Characters() {
    byte[] buf = new byte[6];
    CblEncoding.IBM_1047.encodeAlpha("A1", buf, 0, 6);
    assertArrayEquals(new byte[] {(byte) 0xC1, (byte) 0xF1, 0x40, 0x40, 0x40, 0x40}, buf);
    assertEquals("A1    ", CblEncoding.IBM_1047.decodeAlpha(buf, 0, 6));
    assertEquals("[]", CblEncoding.IBM_037.decode(CblEncoding.IBM_037.encode("[]")));
    assertEquals("[]", CblEncoding.IBM_1047.decode(CblEncoding.IBM_1047.encode("[]")));

    assertThrows(IllegalArgumentException.class, () -> CblEncoding.ASCII.encodeChar('\u20AC'));
    assertThrows(IllegalArgumentException.class, () -> CblEncoding.IBM_1047.encodeChar('\u0100'));
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_1047}) {
      byte[] untouched = new byte[] {1, 2, 3, 4};
      assertThrows(
          IllegalArgumentException.class, () -> enc.encodeAlpha("A\u20AC", untouched, 0, 4));
      assertArrayEquals(new byte[] {1, 2, 3, 4}, untouched);
    }
  }

  @Test
  void encodeAlphaValidatesBoundsAtomicallyWithoutMutatingBuffer() {
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_1047}) {
      byte[] sentinel = new byte[] {11, 22, 33, 44};
      byte[] buf = sentinel.clone();

      assertThrows(NullPointerException.class, () -> enc.encodeAlpha(null, buf, 0, 0));
      assertArrayEquals(sentinel, buf);

      assertThrows(NullPointerException.class, () -> enc.encodeAlpha("AB", null, 0, 2));

      assertThrows(IndexOutOfBoundsException.class, () -> enc.encodeAlpha("AB", buf, -1, 2));
      assertArrayEquals(sentinel, buf);

      assertThrows(IndexOutOfBoundsException.class, () -> enc.encodeAlpha("AB", buf, 0, -1));
      assertArrayEquals(sentinel, buf);

      assertThrows(IndexOutOfBoundsException.class, () -> enc.encodeAlpha("ABCD", buf, 2, 3));
      assertArrayEquals(sentinel, buf);

      assertThrows(
          IndexOutOfBoundsException.class, () -> enc.encodeAlpha("A", buf, Integer.MAX_VALUE, 1));
      assertArrayEquals(sentinel, buf);

      // Empty slice at end of buffer is valid and leaves buffer unchanged.
      enc.encodeAlpha("AB", buf, buf.length, 0);
      assertArrayEquals(sentinel, buf);
    }
  }

  @Test
  void decodeAlphaValidatesBoundsEvenWhenLengthIsZero() {
    for (CblEncoding enc : new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_1047}) {
      byte[] buf = new byte[] {0x40, 0x40, 0x40, 0x40};
      assertThrows(NullPointerException.class, () -> enc.decodeAlpha(null, 0, 0));
      assertThrows(NullPointerException.class, () -> enc.decodeAlpha(null, 0, 2));
      assertThrows(IndexOutOfBoundsException.class, () -> enc.decodeAlpha(buf, -1, 0));
      assertThrows(IndexOutOfBoundsException.class, () -> enc.decodeAlpha(buf, buf.length + 1, 0));
      assertThrows(IndexOutOfBoundsException.class, () -> enc.decodeAlpha(buf, 0, -1));
      assertThrows(IndexOutOfBoundsException.class, () -> enc.decodeAlpha(buf, 2, 3));
      assertThrows(
          IndexOutOfBoundsException.class, () -> enc.decodeAlpha(buf, Integer.MAX_VALUE, 1));
      assertEquals("", enc.decodeAlpha(buf, 0, 0));
      assertEquals("", enc.decodeAlpha(buf, buf.length, 0));
    }
  }
}
