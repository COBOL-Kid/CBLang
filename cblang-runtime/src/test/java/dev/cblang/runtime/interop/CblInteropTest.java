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
}
