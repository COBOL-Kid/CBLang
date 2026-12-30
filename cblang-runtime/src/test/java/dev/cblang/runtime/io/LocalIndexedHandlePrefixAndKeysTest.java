package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblCodec;
import dev.cblang.runtime.data.CblEncoding;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class LocalIndexedHandlePrefixAndKeysTest {
  @TempDir Path tempDir;

  @Test
  void prefixStartUsesRawZeroAndFfBoundsAcrossEncodingsAndOperators() {
    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
      Path filePath = tempDir.resolve("pfx-" + enc.name() + ".cbli");
      CblFileSpec spec =
          new CblFileSpec(
              CblFileSpec.Organization.INDEXED,
              CblFileSpec.AccessMode.DYNAMIC,
              false,
              6,
              0,
              0,
              new CblFileSpec.KeySpec("PK", 0, 4, false),
              List.of(new CblFileSpec.KeySpec("AK", 4, 2, true)));
      CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
      byte[] buf = new byte[6];
      CblFile file = new CblFile(ctx, spec, buf);

      assertEquals("00", file.open(CblOpenMode.OUTPUT, filePath.toString(), false));
      byte[][] recs = {
        {0x41, 0x41, (byte) 0xFF, (byte) 0xFF, 0x01, 0x00},
        {0x41, 0x42, 0x00, 0x00, 0x10, 0x01},
        {0x41, 0x42, 0x20, 0x20, 0x10, 0x02},
        {0x41, 0x42, 0x40, 0x40, 0x10, 0x03},
        {0x41, 0x42, (byte) 0xFF, (byte) 0xFF, 0x10, 0x04},
        {0x41, 0x43, 0x00, 0x00, 0x20, 0x00},
      };
      for (byte[] rec : recs) {
        System.arraycopy(rec, 0, buf, 0, 6);
        assertEquals("00", file.write(6));
      }
      assertEquals("00", file.close());

      assertEquals("00", file.open(CblOpenMode.IO, filePath.toString(), false));
      // Prefix = {0x41, 0x42} (len 2)
      buf[0] = 0x41;
      buf[1] = 0x42;
      buf[2] = 0x55;
      buf[3] = 0x55;

      // EQUAL -> 0x41420000
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[1], buf);

      // GREATER_EQUAL -> 0x41420000
      buf[0] = 0x41;
      buf[1] = 0x42;
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.GREATER_EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[1], buf);

      // GREATER -> must skip 0x41422020, 0x41424040, AND 0x4142FFFF -> 0x41430000
      buf[0] = 0x41;
      buf[1] = 0x42;
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.GREATER));
      assertEquals("00", file.read());
      assertArrayEquals(recs[5], buf);

      // LESS -> 0x4141FFFF (strictly < 0x41420000)
      buf[0] = 0x41;
      buf[1] = 0x42;
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.LESS));
      assertEquals("00", file.read());
      assertArrayEquals(recs[0], buf);

      // LESS_EQUAL -> 0x4142FFFF (greatest <= 0x4142FFFF)
      buf[0] = 0x41;
      buf[1] = 0x42;
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.LESS_EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[4], buf);

      // EQUAL on missing prefix -> 23
      buf[0] = 0x41;
      buf[1] = 0x44;
      assertEquals("23", file.startIndexed(null, 2, CblStartOp.EQUAL));

      // Single-byte prefix (keyPrefixLength == 1)
      buf[0] = 0x41;
      assertEquals("00", file.startIndexed(null, 1, CblStartOp.EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[0], buf);

      // Full-key prefix delegates identically to exact startIndexed
      System.arraycopy(recs[3], 0, buf, 0, 6);
      assertEquals("00", file.startIndexed(null, 4, CblStartOp.EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[3], buf);

      // Invalid prefix lengths throw IllegalArgumentException
      assertThrows(
          IllegalArgumentException.class, () -> file.startIndexed(null, 0, CblStartOp.EQUAL));
      assertThrows(
          IllegalArgumentException.class, () -> file.startIndexed(null, -1, CblStartOp.EQUAL));
      assertThrows(
          IllegalArgumentException.class, () -> file.startIndexed(null, 5, CblStartOp.EQUAL));

      // Alternate key prefix with duplicates (prefix = {0x10}, len 1)
      buf[4] = 0x10;
      buf[5] = (byte) 0x99;
      assertEquals("00", file.startIndexed("AK", 1, CblStartOp.EQUAL));
      assertEquals("00", file.read());
      assertArrayEquals(recs[1], buf);
      assertEquals("00", file.read());
      assertArrayEquals(recs[2], buf);

      buf[4] = 0x10;
      assertEquals("00", file.startIndexed("AK", 1, CblStartOp.LESS_EQUAL));
      assertEquals("00", file.readPrevious());
      assertArrayEquals(recs[4], buf);
      assertEquals("00", file.readPrevious());
      assertArrayEquals(recs[3], buf);

      buf[4] = 0x10;
      assertEquals("00", file.startIndexed("AK", 1, CblStartOp.GREATER));
      assertEquals("00", file.read());
      assertArrayEquals(recs[5], buf);

      buf[4] = 0x10;
      assertEquals("00", file.startIndexed("AK", 1, CblStartOp.LESS));
      assertEquals("00", file.readPrevious());
      assertArrayEquals(recs[0], buf);

      // Delete & Rewrite after prefix START work cleanly in DYNAMIC mode
      buf[0] = 0x41;
      buf[1] = 0x43;
      assertEquals("00", file.startIndexed(null, 2, CblStartOp.EQUAL));
      assertEquals("00", file.read());
      buf[4] = 0x77;
      assertEquals("00", file.rewrite());
      assertEquals("00", file.readByKey(null));
      assertEquals(0x77, buf[4]);
      assertEquals("00", file.delete());
      assertEquals("23", file.readByKey(null));

      assertEquals("00", file.close());
    }
  }

  @Test
  void rawUnsignedBinaryKeyOrderAndSequentialReadGateAndOptionalEmptyAndDefaultMethod()
      throws IOException {
    Path filePath = tempDir.resolve("signed-bin.cbli");
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            true,
            4,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 2, false),
            List.of());
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    byte[] buf = new byte[4];

    // Optional missing file returns 23 on valid prefix and throws on invalid prefix
    CblFile opt = new CblFile(ctx, spec, buf);
    assertEquals("05", opt.open(CblOpenMode.INPUT, filePath.toString(), false));
    assertEquals("23", opt.startIndexed(null, 1, CblStartOp.GREATER_EQUAL));
    assertThrows(IllegalArgumentException.class, () -> opt.startIndexed(null, 0, CblStartOp.EQUAL));
    assertThrows(IllegalArgumentException.class, () -> opt.startIndexed(null, 3, CblStartOp.EQUAL));
    assertEquals("00", opt.close());

    // Raw unsigned order: 0x0001 (+1) < 0x7FFF (+32767) < 0x8000 (-32768) < 0xFFFF (-1)
    CblFile out = new CblFile(ctx, spec, buf);
    assertEquals("00", out.open(CblOpenMode.OUTPUT, filePath.toString(), false));
    byte[][] ordered = {
      {0x00, 0x01, 'A', '1'},
      {0x7F, (byte) 0xFF, 'A', '2'},
      {(byte) 0x80, 0x00, 'A', '3'},
      {(byte) 0xFF, (byte) 0xFF, 'A', '4'},
    };
    for (byte[] rec : ordered) {
      System.arraycopy(rec, 0, buf, 0, 4);
      assertEquals("00", out.write(4));
    }
    assertEquals("00", out.close());

    // Reopen I-O SEQUENTIAL: prefix START clears prior READ eligibility (43 until READ)
    assertEquals("00", out.open(CblOpenMode.IO, filePath.toString(), false));
    buf[0] = (byte) 0x80;
    assertEquals("00", out.startIndexed(null, 1, CblStartOp.GREATER_EQUAL));
    assertEquals("43", out.rewrite());
    assertEquals("43", out.delete());
    assertEquals("00", out.read());
    assertArrayEquals(ordered[2], buf);
    buf[3] = 'Z';
    assertEquals("00", out.rewrite());
    assertEquals("00", out.read());
    assertArrayEquals(ordered[3], buf);
    assertEquals("00", out.delete());
    assertEquals("00", out.close());

    // Default 4-arg CblFileHandle.startIndexed returns "30" instead of silently ignoring prefix.
    CblFileHandle legacyOnly3Arg = new LegacyOnly3ArgHandle();
    assertEquals("30", legacyOnly3Arg.startIndexed(new byte[4], "ALT", 2, CblStartOp.GREATER));

    // CblFile dispatches full-length prefix START to 3-arg startIndexed and strict prefix to 4-arg.
    Path spiDir = tempDir.resolve("legacy-start-spi");
    Files.createDirectories(spiDir.resolve("META-INF/services"));
    Files.writeString(
        spiDir.resolve("META-INF/services/" + CblFileBackend.class.getName()),
        LegacyStartBackend.class.getName() + "\n",
        StandardCharsets.UTF_8);
    LegacyOnly3ArgHandle.fullKeyCalls.set(0);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {spiDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext legacyCtx =
            CblRuntimeContext.builder().fileBackend(LegacyStartBackend.NAME).build();
        CblFile legacyFile = new CblFile(legacyCtx, spec, new byte[4]);
        assertEquals("00", legacyFile.open(CblOpenMode.INPUT, "ignored.cbli", false));
        // Full key length (2 == PK byteLength) delegates to 3-arg startIndexed.
        assertEquals("00", legacyFile.startIndexed(null, 2, CblStartOp.GREATER));
        assertEquals(1, LegacyOnly3ArgHandle.fullKeyCalls.get());
        // Strict prefix (1 < PK byteLength) hits 4-arg default ("30"), not 3-arg full-key.
        assertEquals("30", legacyFile.startIndexed(null, 1, CblStartOp.GREATER));
        assertEquals(1, LegacyOnly3ArgHandle.fullKeyCalls.get());
        assertEquals("00", legacyFile.close());
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  @Test
  void openExtendAppendsAscendingPrimaryKeysAndRejectsOutOfOrderWithStatus21() throws Exception {
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());
    CblFileSpec optSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            true,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());

    for (CblEncoding enc : List.of(CblEncoding.ASCII, CblEncoding.IBM_1047)) {
      Path file = tempDir.resolve("idx-extend-" + enc.name() + ".cbli");
      CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(enc).build();
      byte[] rec = new byte[8];

      // Non-optional missing file returns status 35.
      CblFile missing = new CblFile(ctx, spec, rec);
      assertEquals("35", missing.open(CblOpenMode.EXTEND, file.toString(), false));

      // Optional missing file returns status 05, creates file, and appends cleanly.
      CblFile opt = new CblFile(ctx, optSpec, rec);
      assertEquals("05", opt.open(CblOpenMode.EXTEND, file.toString(), false));
      CblCodec.putAlpha(rec, 0, 8, "0010REC1", enc);
      assertEquals("00", opt.write(8, 0, 0));
      assertEquals("00", opt.close());

      // Reopen EXTEND on existing file: <= last key yields "21", strictly greater key succeeds.
      CblFile ext = new CblFile(ctx, spec, rec);
      assertEquals("00", ext.open(CblOpenMode.EXTEND, file.toString(), false));
      CblCodec.putAlpha(rec, 0, 8, "0010DUP!", enc);
      assertEquals("21", ext.write(8, 0, 0));
      CblCodec.putAlpha(rec, 0, 8, "0005LOW!", enc);
      assertEquals("21", ext.write(8, 0, 0));
      CblCodec.putAlpha(rec, 0, 8, "0020REC2", enc);
      assertEquals("00", ext.write(8, 0, 0));
      assertEquals("00", ext.close());

      // Verify both records are readable sequentially in key order.
      CblFile reader = new CblFile(ctx, spec, rec);
      assertEquals("00", reader.open(CblOpenMode.INPUT, file.toString(), false));
      assertEquals("00", reader.read());
      assertEquals("0010REC1", CblCodec.getAlpha(rec, 0, 8, enc));
      assertEquals("00", reader.read());
      assertEquals("0020REC2", CblCodec.getAlpha(rec, 0, 8, enc));
      assertEquals("10", reader.read());
      assertEquals("00", reader.close());
    }
  }

  @Test
  void openExtendUpgradesLegacyV1IndexedFileAndReopensCleanly() throws IOException {
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    Path v1File = tempDir.resolve("legacy-v1-extend.cbli");

    try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(v1File))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(1);
      out.writeInt(2);
      out.writeInt(8);
      out.write("0010REC1".getBytes(StandardCharsets.ISO_8859_1));
      out.writeInt(8);
      out.write("0020REC2".getBytes(StandardCharsets.ISO_8859_1));
    }

    byte[] rec = new byte[8];
    CblFile ext = new CblFile(ctx, spec, rec);
    assertEquals("00", ext.open(CblOpenMode.EXTEND, v1File.toString(), false));
    try (DataInputStream in = new DataInputStream(Files.newInputStream(v1File))) {
      assertEquals(LocalFileBackend.INDEXED_MAGIC, in.readInt());
      assertEquals(LocalFileBackend.INDEXED_FORMAT_VERSION, in.readInt());
    }

    // Keys <= existing max ("0020") fail with status 21; strictly greater key appends cleanly.
    CblCodec.putAlpha(rec, 0, 8, "0020DUP!");
    assertEquals("21", ext.write(8, 0, 0));
    CblCodec.putAlpha(rec, 0, 8, "0030REC3");
    assertEquals("00", ext.write(8, 0, 0));
    assertEquals("00", ext.close());

    // Reopen INPUT must succeed with status "00" (not "39") and read all three records in order.
    CblFile reader = new CblFile(ctx, spec, rec);
    assertEquals("00", reader.open(CblOpenMode.INPUT, v1File.toString(), false));
    assertEquals("00", reader.read());
    assertEquals("0010REC1", CblCodec.getAlpha(rec, 0, 8));
    assertEquals("00", reader.read());
    assertEquals("0020REC2", CblCodec.getAlpha(rec, 0, 8));
    assertEquals("00", reader.read());
    assertEquals("0030REC3", CblCodec.getAlpha(rec, 0, 8));
    assertEquals("10", reader.read());
    assertEquals("00", reader.close());
  }

  @Test
  void invalidKeyPrefixLengthPreservesCursorAndSequentialReadEligibility() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    Path filePath = tempDir.resolve("cursor-preserve.cbli");
    CblFileSpec dynamicSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());
    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());
    byte[] buf = new byte[8];

    CblFile writer = new CblFile(ctx, dynamicSpec, buf);
    assertEquals("00", writer.open(CblOpenMode.OUTPUT, filePath.toString(), false));
    for (String r : List.of("0010REC1", "0020REC2", "0030REC3")) {
      CblCodec.putAlpha(buf, 0, 8, r);
      assertEquals("00", writer.write(8));
    }
    assertEquals("00", writer.close());

    // DYNAMIC: invalid keyPrefixLength must not invalidate active scan cursor or pending START.
    CblFile dyn = new CblFile(ctx, dynamicSpec, buf);
    assertEquals("00", dyn.open(CblOpenMode.INPUT, filePath.toString(), false));
    assertEquals("00", dyn.read());
    assertEquals("0010REC1", CblCodec.getAlpha(buf, 0, 8));
    assertThrows(IllegalArgumentException.class, () -> dyn.startIndexed(null, 0, CblStartOp.EQUAL));
    assertThrows(
        IllegalArgumentException.class, () -> dyn.startIndexed(null, -1, CblStartOp.EQUAL));
    assertThrows(IllegalArgumentException.class, () -> dyn.startIndexed(null, 5, CblStartOp.EQUAL));
    assertEquals("00", dyn.read());
    assertEquals("0020REC2", CblCodec.getAlpha(buf, 0, 8));

    CblCodec.putAlpha(buf, 0, 4, "0030");
    assertEquals("00", dyn.startIndexed(null, 3, CblStartOp.EQUAL));
    assertThrows(IllegalArgumentException.class, () -> dyn.startIndexed(null, 0, CblStartOp.EQUAL));
    assertEquals("00", dyn.read());
    assertEquals("0030REC3", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", dyn.close());

    // SEQUENTIAL I-O: invalid keyPrefixLength preserves prior READ eligibility for REWRITE.
    CblFile seq = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", seq.open(CblOpenMode.IO, filePath.toString(), false));
    assertEquals("00", seq.read());
    assertEquals("0010REC1", CblCodec.getAlpha(buf, 0, 8));
    assertThrows(IllegalArgumentException.class, () -> seq.startIndexed(null, 0, CblStartOp.EQUAL));
    CblCodec.putAlpha(buf, 4, 4, "UPD1");
    assertEquals("00", seq.rewrite());
    assertEquals("00", seq.read());
    assertEquals("0020REC2", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", seq.close());
  }

  @Test
  void sequentialOutputEqualPrimaryKeyReturnsStatus21PerIbm64() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());
    CblFileSpec dynSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of());

    Path seqPath = tempDir.resolve("seq-out-21.cbli");
    byte[] rec = new byte[8];
    CblFile seqOut = new CblFile(ctx, seqSpec, rec);
    assertEquals("00", seqOut.open(CblOpenMode.OUTPUT, seqPath.toString(), false));
    CblCodec.putAlpha(rec, 0, 8, "0010REC1");
    assertEquals("00", seqOut.write(8));
    // Equal or lower prime key in ACCESS MODE IS SEQUENTIAL returns "21" (sequence error).
    CblCodec.putAlpha(rec, 0, 8, "0010DUP!");
    assertEquals("21", seqOut.write(8));
    CblCodec.putAlpha(rec, 0, 8, "0005LOW!");
    assertEquals("21", seqOut.write(8));
    CblCodec.putAlpha(rec, 0, 8, "0020REC2");
    assertEquals("00", seqOut.write(8));
    assertEquals("00", seqOut.close());

    // DYNAMIC OPEN OUTPUT still returns "22" (duplicate key) for an equal prime key.
    Path dynPath = tempDir.resolve("dyn-out-22.cbli");
    CblFile dynOut = new CblFile(ctx, dynSpec, rec);
    assertEquals("00", dynOut.open(CblOpenMode.OUTPUT, dynPath.toString(), false));
    CblCodec.putAlpha(rec, 0, 8, "0010REC1");
    assertEquals("00", dynOut.write(8));
    CblCodec.putAlpha(rec, 0, 8, "0010DUP!");
    assertEquals("22", dynOut.write(8));
    assertEquals("00", dynOut.close());
  }

  @Test
  void prefixStartWithTrueDuplicateAlternateKeysExercisesPickLastAndStatus02() {
    Path filePath = tempDir.resolve("pfx-dup-alt.cbli");
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of(new CblFileSpec.KeySpec("AK", 4, 2, true)));
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(CblEncoding.ASCII).build();
    byte[] buf = new byte[8];
    CblFile file = new CblFile(ctx, spec, buf);

    assertEquals("00", file.open(CblOpenMode.OUTPUT, filePath.toString(), false));
    byte[][] recs = {
      {'0', '0', '0', '1', 0x0F, (byte) 0xFF, 'P', '0'},
      {'0', '0', '1', '0', 0x10, 0x05, 'A', '1'},
      {'0', '0', '2', '0', 0x10, 0x05, 'A', '2'},
      {'0', '0', '3', '0', 0x10, 0x05, 'A', '3'},
      {'0', '0', '4', '0', 0x10, (byte) 0xFF, 'B', '1'},
      {'0', '0', '5', '0', 0x10, (byte) 0xFF, 'B', '2'},
      {'0', '0', '6', '0', 0x10, (byte) 0xFF, 'B', '3'},
      {'0', '0', '7', '0', 0x11, 0x00, 'N', '0'},
    };
    String[] expectedWriteStatus = {"00", "00", "02", "02", "00", "02", "02", "00"};
    for (int i = 0; i < recs.length; i++) {
      System.arraycopy(recs[i], 0, buf, 0, 8);
      assertEquals(expectedWriteStatus[i], file.write(8));
    }
    assertEquals("00", file.close());

    assertEquals("00", file.open(CblOpenMode.INPUT, filePath.toString(), false));
    // Prefix EQUAL on {0x10} lands on FIRST duplicate of {0x10, 0x05} -> status "02" on reads
    // while additional duplicates follow, then "00" on last duplicate in that group.
    buf[4] = 0x10;
    buf[5] = 0x77;
    assertEquals("00", file.startIndexed("AK", 1, CblStartOp.EQUAL));
    assertEquals("02", file.read());
    assertArrayEquals(recs[1], buf);
    assertEquals("02", file.read());
    assertArrayEquals(recs[2], buf);
    assertEquals("00", file.read());
    assertArrayEquals(recs[3], buf);
    assertEquals("02", file.read());
    assertArrayEquals(recs[4], buf);

    // Prefix LESS_EQUAL on {0x10} exercises pickLast=true on {0x10, 0xFF}: lands on LAST
    // duplicate (0060), so readPrevious() returns "02", "02", then "00" on first duplicate (0040).
    buf[4] = 0x10;
    buf[5] = 0x00;
    assertEquals("00", file.startIndexed("AK", 1, CblStartOp.LESS_EQUAL));
    assertEquals("02", file.readPrevious());
    assertArrayEquals(recs[6], buf);
    assertEquals("02", file.readPrevious());
    assertArrayEquals(recs[5], buf);
    assertEquals("00", file.readPrevious());
    assertArrayEquals(recs[4], buf);
    assertEquals("02", file.readPrevious());
    assertArrayEquals(recs[3], buf);

    // Prefix LESS on {0x11} also exercises pickLast=true on {0x10, 0xFF} -> 0060 with "02".
    buf[4] = 0x11;
    buf[5] = (byte) 0x99;
    assertEquals("00", file.startIndexed("AK", 1, CblStartOp.LESS));
    assertEquals("02", file.readPrevious());
    assertArrayEquals(recs[6], buf);
    assertEquals("00", file.close());
  }

  @Test
  void indexedVariableLengthOpenExtendAndLengthChangingRewriteUnderEbcdic() {
    CblEncoding ebcdic = CblEncoding.IBM_1047;
    CblRuntimeContext ctx = CblRuntimeContext.builder().encoding(ebcdic).build();
    Path path = tempDir.resolve("var-idx-ebcdic.cbli");

    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            true,
            20,
            6,
            20,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of(new CblFileSpec.KeySpec("AK", 4, 2, true)));
    CblFileSpec dynSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            20,
            6,
            20,
            new CblFileSpec.KeySpec("PK", 0, 4, false),
            List.of(new CblFileSpec.KeySpec("AK", 4, 2, true)));

    byte[] buf = new byte[20];
    // OPTIONAL OPEN EXTEND creates the file (status "05") and writes initial variable records.
    CblFile initExt = new CblFile(ctx, seqSpec, buf);
    assertEquals("05", initExt.open(CblOpenMode.EXTEND, path.toString(), false));
    CblCodec.putAlpha(buf, 0, 20, "0010D1AB", ebcdic);
    assertEquals("00", initExt.write(8));
    CblCodec.putAlpha(buf, 0, 20, "0020D2PAYLOAD!", ebcdic);
    assertEquals("00", initExt.write(14));
    assertEquals("00", initExt.close());

    // Reopen EXTEND: enforce ascending PK ("21"), bounds ("44"), and append a longer record.
    CblFile ext = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", ext.open(CblOpenMode.EXTEND, path.toString(), false));
    CblCodec.putAlpha(buf, 0, 20, "0020D1SHORT", ebcdic);
    assertEquals("21", ext.write(8));
    CblCodec.putAlpha(buf, 0, 20, "0030D1", ebcdic);
    assertEquals("44", ext.write(5));
    assertEquals("44", ext.write(21));
    CblCodec.putAlpha(buf, 0, 20, "0030D1LONGER-EBCDIC!", ebcdic);
    assertEquals("02", ext.write(20));
    assertEquals("00", ext.close());

    // Reopen IO (DYNAMIC): verify EBCDIC 0x40 tail padding and perform length-changing REWRITEs.
    CblFile io = new CblFile(ctx, dynSpec, buf);
    assertEquals("00", io.open(CblOpenMode.IO, path.toString(), false));
    java.util.Arrays.fill(buf, (byte) 0x00);
    CblCodec.putAlpha(buf, 0, 4, "0010", ebcdic);
    assertEquals("00", io.readByKey(null));
    assertEquals(8, io.lastReadLength());
    assertEquals("0010D1AB", CblCodec.getAlpha(buf, 0, 8, ebcdic));
    for (int i = 8; i < 20; i++) {
      assertEquals((byte) 0x40, buf[i]);
    }

    // Grow 0010 from 8 bytes to 16 bytes; reject out-of-bounds rewrite lengths with "44".
    CblCodec.putAlpha(buf, 0, 20, "0010D1GROWN-DATA", ebcdic);
    assertEquals("44", io.rewrite(5));
    assertEquals("44", io.rewrite(21));
    assertEquals("02", io.rewrite(16));

    // Shrink 0030 from 20 bytes to 7 bytes and change alternate key to unique "D9".
    CblCodec.putAlpha(buf, 0, 20, "0030D9X", ebcdic);
    assertEquals("00", io.rewrite(7));
    assertEquals("00", io.close());

    // Reopen INPUT and verify persisted variable lengths, EBCDIC bytes, and 0x40 tail padding.
    CblFile reader = new CblFile(ctx, dynSpec, buf);
    assertEquals("00", reader.open(CblOpenMode.INPUT, path.toString(), false));
    assertEquals("00", reader.read());
    assertEquals(16, reader.lastReadLength());
    assertEquals("0010D1GROWN-DATA", CblCodec.getAlpha(buf, 0, 16, ebcdic));
    assertEquals((byte) 0x40, buf[16]);

    assertEquals("00", reader.read());
    assertEquals(14, reader.lastReadLength());
    assertEquals("0020D2PAYLOAD!", CblCodec.getAlpha(buf, 0, 14, ebcdic));
    assertEquals((byte) 0x40, buf[14]);

    assertEquals("00", reader.read());
    assertEquals(7, reader.lastReadLength());
    assertEquals("0030D9X", CblCodec.getAlpha(buf, 0, 7, ebcdic));
    for (int i = 7; i < 20; i++) {
      assertEquals((byte) 0x40, buf[i]);
    }
    assertEquals("10", reader.read());
    assertEquals("00", reader.close());
  }

  public static final class LegacyStartBackend implements CblFileBackend {
    static final String NAME = "legacy-start-test";

    @Override
    public String name() {
      return NAME;
    }

    @Override
    public OpenResult open(
        CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblRuntimeContext context) {
      return OpenResult.ok("00", new LegacyOnly3ArgHandle());
    }
  }

  private static final class LegacyOnly3ArgHandle implements CblFileHandle {
    static final AtomicInteger fullKeyCalls = new AtomicInteger();

    @Override
    public String read(byte[] b) {
      return "00";
    }

    @Override
    public String write(byte[] b, int len, int ba, int aa) {
      return "00";
    }

    @Override
    public String rewrite(byte[] b) {
      return "00";
    }

    @Override
    public String close() {
      return "00";
    }

    @Override
    public void closeQuietly() {}

    @Override
    public String startIndexed(byte[] b, String keyName, CblStartOp op) {
      fullKeyCalls.incrementAndGet();
      return "00";
    }
  }
}
