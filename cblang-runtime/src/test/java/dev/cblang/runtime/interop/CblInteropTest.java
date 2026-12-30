package dev.cblang.runtime.interop;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CblInteropTest {

  @Test
  void sliceBytesCopiesSubrangeIndependently() {
    byte[] buf = "ABCDEFGH".getBytes(StandardCharsets.ISO_8859_1);
    byte[] slice = CblInterop.sliceBytes(buf, 2, 4);
    assertEquals("CDEF", new String(slice, StandardCharsets.ISO_8859_1));
    slice[0] = 'Z';
    assertEquals('C', (char) buf[2]);
  }

  @Test
  void copyBackBytesHandlesExactShorterLongerAndNull() {
    byte[] dst = "0123456789".getBytes(StandardCharsets.ISO_8859_1);

    CblInterop.copyBackBytes("ABCD".getBytes(StandardCharsets.ISO_8859_1), dst, 2, 4);
    assertEquals("01ABCD6789", new String(dst, StandardCharsets.ISO_8859_1));

    CblInterop.copyBackBytes("XY".getBytes(StandardCharsets.ISO_8859_1), dst, 2, 4);
    assertEquals("01XY  6789", new String(dst, StandardCharsets.ISO_8859_1));

    CblInterop.copyBackBytes("TOOLONG".getBytes(StandardCharsets.ISO_8859_1), dst, 2, 4);
    assertEquals("01TOOL6789", new String(dst, StandardCharsets.ISO_8859_1));

    CblInterop.copyBackBytes(null, dst, 2, 4);
    assertEquals("01    6789", new String(dst, StandardCharsets.ISO_8859_1));
  }

  @Test
  void stringAndBytesRoundTripIso88591() {
    byte[] raw = new byte[] {0x00, 0x41, (byte) 0xA9, (byte) 0xFF};
    String s = CblInterop.bytesToString(raw);
    assertArrayEquals(raw, CblInterop.stringToBytes(s));
    assertArrayEquals(new byte[0], CblInterop.stringToBytes(null));
    assertEquals("", CblInterop.bytesToString(null));
  }

  @Test
  void toStringOrEmptyHandlesNullAndCharSequence() {
    assertEquals("", CblInterop.toStringOrEmpty(null));
    assertEquals("hello", CblInterop.toStringOrEmpty(new StringBuilder("hello")));
  }

  @Test
  void booleanConversions() {
    assertFalse(CblInterop.toBoolean(0L));
    assertTrue(CblInterop.toBoolean(1L));
    assertTrue(CblInterop.toBoolean(-5L));

    assertFalse(CblInterop.toBoolean((BigDecimal) null));
    assertFalse(CblInterop.toBoolean(BigDecimal.ZERO));
    assertFalse(CblInterop.toBoolean(new BigDecimal("0.00")));
    assertTrue(CblInterop.toBoolean(new BigDecimal("1.5")));

    assertEquals(1L, CblInterop.fromBoolean(true));
    assertEquals(0L, CblInterop.fromBoolean(false));
    assertEquals(1L, CblInterop.fromBoolean(Boolean.TRUE));
    assertEquals(0L, CblInterop.fromBoolean(Boolean.FALSE));
    assertEquals(0L, CblInterop.fromBoolean((Boolean) null));
  }

  @Test
  void nullSafeUnboxingHelpers() {
    assertEquals(0L, CblInterop.unboxLong(null));
    assertEquals(42L, CblInterop.unboxLong(42));
    assertEquals(0.0d, CblInterop.unboxDouble(null));
    assertEquals(3.25d, CblInterop.unboxDouble(3.25d));
    assertEquals(0.0f, CblInterop.unboxFloat(null));
    assertEquals(1.5f, CblInterop.unboxFloat(1.5f));
    assertEquals(BigDecimal.ZERO, CblInterop.nonNullDec(null));
    assertEquals(new BigDecimal("12.34"), CblInterop.nonNullDec(new BigDecimal("12.34")));
  }

  @Test
  void refSliceTrackerSharesIdenticalAllowsDisjointAndRejectsPartialOverlap() {
    byte[] buf1 = "ABCDEF".getBytes(StandardCharsets.ISO_8859_1);
    byte[] buf2 = "1234".getBytes(StandardCharsets.ISO_8859_1);
    CblInterop.RefSliceTracker tracker = new CblInterop.RefSliceTracker(2);

    byte[] a1 = tracker.slice(buf1, 0, 2);
    byte[] a2 = tracker.slice(buf1, 0, 2);
    byte[] adj = tracker.slice(buf1, 2, 2);
    byte[] other = tracker.slice(buf2, 0, 2);
    byte[] empty1 = tracker.slice(buf1, 1, 0);
    byte[] empty2 = tracker.slice(buf1, 1, 0);

    assertSame(a1, a2);
    assertSame(empty1, empty2);
    assertNotSame(a1, adj);
    assertNotSame(a1, other);

    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> tracker.slice(buf1, 1, 2));
    assertTrue(ex.getMessage().contains("Partially overlapping"), ex.getMessage());

    a1[0] = 'Q';
    assertEquals('Q', (char) a2[0]);
    adj[0] = 'R';
    other[0] = '9';

    tracker.copyBackAll();
    assertEquals("QBRDEF", new String(buf1, StandardCharsets.ISO_8859_1));
    assertEquals("9234", new String(buf2, StandardCharsets.ISO_8859_1));
  }

  @Test
  void supportsEbcdicStringByteConversionAndSpacePadding() {
    byte[] ebcdic = dev.cblang.runtime.data.CblEncoding.IBM_1047.encode("ABCD");
    assertArrayEquals(
        ebcdic, CblInterop.stringToBytes("ABCD", dev.cblang.runtime.data.CblEncoding.IBM_1047));
    assertEquals(
        "ABCD", CblInterop.bytesToString(ebcdic, dev.cblang.runtime.data.CblEncoding.IBM_1047));

    byte[] dst = new byte[] {1, 2, 3, 4, 5, 6};
    CblInterop.copyBackBytes(
        new byte[] {(byte) 0xC1, (byte) 0xC2},
        dst,
        1,
        4,
        dev.cblang.runtime.data.CblEncoding.IBM_1047);
    assertArrayEquals(new byte[] {1, (byte) 0xC1, (byte) 0xC2, 0x40, 0x40, 6}, dst);

    CblInterop.copyBackBytes(null, dst, 1, 4, dev.cblang.runtime.data.CblEncoding.IBM_037);
    assertArrayEquals(new byte[] {1, 0x40, 0x40, 0x40, 0x40, 6}, dst);
  }

  @Test
  void stringToBytesRejectsNonLatin1CharactersAcrossEncodings() {
    assertThrows(IllegalArgumentException.class, () -> CblInterop.stringToBytes("A\u20AC"));
    assertThrows(IllegalArgumentException.class, () -> CblInterop.stringToBytes("A\u0100", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblInterop.stringToBytes("A\u20AC", dev.cblang.runtime.data.CblEncoding.ASCII));
    assertThrows(
        IllegalArgumentException.class,
        () -> CblInterop.stringToBytes("A\u0100", dev.cblang.runtime.data.CblEncoding.IBM_1047));
    assertArrayEquals(
        new byte[] {0x00, 'A', (byte) 0xFF},
        CblInterop.stringToBytes("\u0000A\u00FF", dev.cblang.runtime.data.CblEncoding.ASCII));
  }

  @Test
  void refSliceTrackerEbcdicAndNullEncodingFallback() {
    dev.cblang.runtime.data.CblEncoding ebcdic = dev.cblang.runtime.data.CblEncoding.IBM_1047;
    byte[] buf = ebcdic.encode("ABCDEFGH");
    CblInterop.RefSliceTracker tracker = new CblInterop.RefSliceTracker(2, ebcdic);

    byte[] s1 = tracker.slice(buf, 0, 2);
    byte[] s1Alias = tracker.slice(buf, 0, 2);
    byte[] s2 = tracker.slice(buf, 2, 2);
    byte[] s3 = tracker.slice(buf, 4, 4); // Exceeds initialCapacity=2 to exercise growth.
    assertSame(s1, s1Alias);
    assertNotSame(s1, s2);
    assertThrows(IllegalArgumentException.class, () -> tracker.slice(buf, 1, 2));

    byte[] xy = ebcdic.encode("XY");
    System.arraycopy(xy, 0, s1, 0, 2);
    s2[0] = ebcdic.encodeChar('1');
    s2[1] = ebcdic.spaceByte();
    byte[] zzz = ebcdic.encode("ZZ  ");
    System.arraycopy(zzz, 0, s3, 0, 4);

    tracker.copyBackAll();
    assertEquals("XY1 ZZ  ", ebcdic.decode(buf));
    assertEquals((byte) 0x40, buf[3]);
    assertEquals((byte) 0x40, buf[6]);
    assertEquals((byte) 0x40, buf[7]);

    // Null encoding falls back to ASCII cleanly.
    byte[] asciiBuf = "ABCD".getBytes(StandardCharsets.ISO_8859_1);
    CblInterop.RefSliceTracker nullEncTracker = new CblInterop.RefSliceTracker(2, null);
    byte[] aSlice = nullEncTracker.slice(asciiBuf, 1, 2);
    aSlice[0] = 'Q';
    aSlice[1] = ' ';
    nullEncTracker.copyBackAll();
    assertEquals("AQ D", new String(asciiBuf, StandardCharsets.ISO_8859_1));
  }
}
