package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblCodec;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFileBackendTest {

  @TempDir Path tempDir;

  @Test
  void serviceLoaderDiscoversLocalBackendAndRejectsUnknown() {
    CblFileBackend backend = CblFile.resolveBackend("local");
    assertEquals("local", backend.name());
    assertThrows(IllegalStateException.class, () -> CblFile.resolveBackend("nonexistent-backend"));
  }

  @Test
  void fileSpecVariableLengthHandlesZeroMin() {
    CblFileSpec fixed = CblFileSpec.sequential(20);
    assertFalse(fixed.isVariableLength());
    CblFileSpec zeroMin =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            20,
            0,
            20,
            null,
            List.of());
    assertTrue(zeroMin.isVariableLength());
  }

  @Test
  void lineSequentialAndFixedSequentialFileStatusParity() {
    Path lineFile = tempDir.resolve("lines.txt");
    CblRuntimeContext ctx =
        CblRuntimeContext.builder().bindFile("LINESDD", lineFile.toString()).build();

    byte[] buf = new byte[10];
    CblFile f = new CblFile(ctx, true, buf, 10);

    // Closed operations return 47/48/49/42.
    assertEquals("47", f.read());
    assertEquals("48", f.write(10, 0, 1));
    assertEquals("49", f.rewrite());
    assertEquals("42", f.close());

    // Missing INPUT returns 35.
    assertEquals("35", f.open(CblOpenMode.INPUT, "LINESDD", true));

    // Write via DD binding, double-open returns 41.
    assertEquals("00", f.open(CblOpenMode.OUTPUT, "LINESDD", true));
    assertEquals("41", f.open(CblOpenMode.OUTPUT, "LINESDD", true));
    CblCodec.putAlpha(buf, 0, 10, "HELLO");
    assertEquals("00", f.write(10, 0, 1));
    assertEquals("00", f.close());

    // Read back + EOF (10) + read past EOF (46).
    assertEquals("00", f.open(CblOpenMode.INPUT, "LINESDD", true));
    assertEquals("00", f.read());
    assertEquals("HELLO     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("10", f.read());
    assertEquals("46", f.read());
    assertEquals("00", f.close());

    // Fixed sequential with I-O + REWRITE (and status 43 before read).
    Path binFile = tempDir.resolve("fixed.dat");
    byte[] rec = new byte[6];
    CblFile seq = new CblFile(ctx, false, rec, 6);
    assertEquals("00", seq.open(CblOpenMode.OUTPUT, binFile.toString(), false));
    CblCodec.putAlpha(rec, 0, 6, "REC001");
    assertEquals("00", seq.write(6, 0, 0));
    assertEquals("00", seq.close());

    assertEquals("00", seq.open(CblOpenMode.IO, binFile.toString(), false));
    assertEquals("43", seq.rewrite());
    assertEquals("00", seq.read());
    assertEquals("REC001", CblCodec.getAlpha(rec, 0, 6));
    CblCodec.putAlpha(rec, 0, 6, "UPD001");
    assertEquals("00", seq.rewrite());
    assertEquals("00", seq.close());

    assertEquals("00", seq.open(CblOpenMode.INPUT, binFile.toString(), false));
    assertEquals("00", seq.read());
    assertEquals("UPD001", CblCodec.getAlpha(rec, 0, 6));
    assertEquals("00", seq.close());
  }

  @Test
  void selectOptionalStatus05AcrossModes() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path missingInput = tempDir.resolve("opt-in.dat");
    byte[] buf = new byte[8];
    CblFileSpec optSpec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            true,
            8,
            0,
            0,
            null,
            List.of());

    CblFile fIn = new CblFile(ctx, optSpec, buf);
    assertEquals("05", fIn.open(CblOpenMode.INPUT, missingInput.toString(), false));
    assertFalse(Files.exists(missingInput));
    assertEquals("10", fIn.read());
    assertEquals("46", fIn.read());
    assertEquals("48", fIn.write(8));
    assertEquals("49", fIn.rewrite());
    assertEquals("00", fIn.close());

    Path missingIo = tempDir.resolve("opt-io.dat");
    CblFile fIo = new CblFile(ctx, optSpec, buf);
    assertEquals("05", fIo.open(CblOpenMode.IO, missingIo.toString(), false));
    assertTrue(Files.exists(missingIo));
    assertEquals("00", fIo.close());

    Path missingExt = tempDir.resolve("opt-ext.dat");
    CblFile fExt = new CblFile(ctx, optSpec, buf);
    assertEquals("05", fExt.open(CblOpenMode.EXTEND, missingExt.toString(), false));
    assertTrue(Files.exists(missingExt));
    assertEquals("00", fExt.close());
  }

  @Test
  void variableLengthSequentialRecordsAndBounds() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path varFile = tempDir.resolve("varying.dat");
    byte[] buf = new byte[20];
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            20,
            4,
            16,
            null,
            List.of());

    CblFile f = new CblFile(ctx, spec, buf);
    assertEquals("00", f.open(CblOpenMode.OUTPUT, varFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 20, "AB");
    assertEquals("44", f.write(2));
    assertEquals("44", f.write(18));
    CblCodec.putAlpha(buf, 0, 20, "FOUR");
    assertEquals("00", f.write(4));
    CblCodec.putAlpha(buf, 0, 20, "TENCHARS01");
    assertEquals("00", f.write(10));
    assertEquals("00", f.close());

    assertEquals("00", f.open(CblOpenMode.IO, varFile.toString(), false));
    assertEquals("00", f.read());
    assertEquals(4, f.lastReadLength());
    assertEquals("FOUR", CblCodec.getAlpha(buf, 0, 4));
    CblCodec.putAlpha(buf, 0, 20, "NEW4");
    assertEquals("44", f.rewrite(6));
    assertEquals("43", f.rewrite(4));
    assertEquals("00", f.read());
    assertEquals(10, f.lastReadLength());
    assertEquals("TENCHARS01", CblCodec.getAlpha(buf, 0, 10));
    CblCodec.putAlpha(buf, 0, 20, "NEW10CHARS");
    assertEquals("00", f.rewrite(10));
    assertEquals("10", f.read());
    assertEquals("00", f.close());

    assertEquals("00", f.open(CblOpenMode.INPUT, varFile.toString(), false));
    assertEquals("00", f.read());
    assertEquals(4, f.lastReadLength());
    assertEquals("FOUR", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", f.read());
    assertEquals(10, f.lastReadLength());
    assertEquals("NEW10CHARS", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("10", f.read());
    assertEquals("00", f.close());
  }

  @Test
  void relativeFileRrdsDynamicOperationsAndStatusCodes() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path relFile = tempDir.resolve("rrds.dat");
    byte[] buf = new byte[10];
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            null,
            List.of());

    CblFile f = new CblFile(ctx, spec, buf);
    assertEquals("00", f.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 10, "SLOT1");
    assertEquals("24", f.writeRelative(10, 0));
    assertEquals("00", f.writeRelative(10, 1));
    CblCodec.putAlpha(buf, 0, 10, "SLOT3");
    assertEquals("00", f.writeRelative(10, 3));
    assertEquals("22", f.writeRelative(10, 3));
    CblCodec.putAlpha(buf, 0, 10, "SLOT5");
    assertEquals("00", f.writeRelative(10, 5));
    assertEquals("00", f.close());

    try (var in = new DataInputStream(Files.newInputStream(relFile))) {
      assertEquals(0x43424C52, in.readInt()); // CBLR
      assertEquals(1, in.readInt());
      assertEquals(10, in.readInt());
      assertEquals(0, in.readInt());
    }

    assertEquals("00", f.open(CblOpenMode.IO, relFile.toString(), false));
    assertEquals("23", f.readRelative(2));
    assertEquals("00", f.readRelative(3));
    assertEquals("SLOT3     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals(3L, f.lastRelativeKey());

    assertEquals("00", f.startRelative(2, CblStartOp.GREATER_EQUAL));
    assertEquals("00", f.read());
    assertEquals("SLOT3     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals(3L, f.lastRelativeKey());
    assertEquals("00", f.read());
    assertEquals("SLOT5     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals(5L, f.lastRelativeKey());
    assertEquals("10", f.read());

    assertEquals("00", f.startRelative(5, CblStartOp.LESS_EQUAL));
    assertEquals("00", f.readPrevious());
    assertEquals("SLOT5     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("00", f.readPrevious());
    assertEquals("SLOT3     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("00", f.readPrevious());
    assertEquals("SLOT1     ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("10", f.readPrevious());

    CblCodec.putAlpha(buf, 0, 10, "UPD3");
    assertEquals("00", f.rewriteRelative(10, 3));
    assertEquals("23", f.rewriteRelative(10, 2));
    assertEquals("00", f.deleteRelative(3));
    assertEquals("23", f.deleteRelative(3));
    assertEquals("23", f.readRelative(3));
    assertEquals("00", f.close());
  }

  @Test
  void fixedRelativeZeroWidthWriteAndRewritePadOccupiedSlots() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path path = tempDir.resolve("fixed-zero.rrds");
    byte[] buf = "ABZZ".getBytes(StandardCharsets.ISO_8859_1);
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            0,
            0,
            null,
            List.of());
    CblFile file = new CblFile(ctx, spec, buf);

    assertEquals("00", file.open(CblOpenMode.OUTPUT, path.toString(), false));
    assertEquals("00", file.writeSequentialRelative(0, 9));
    assertEquals(1L, file.lastRelativeKey());
    assertEquals("00", file.writeSequentialRelative(2, 9));
    assertEquals(2L, file.lastRelativeKey());
    CblCodec.putAlpha(buf, 0, 4, "NEXT");
    assertEquals("00", file.writeSequentialRelative(4, 9));
    assertEquals("00", file.close());

    assertEquals("00", file.open(CblOpenMode.IO, path.toString(), false));
    assertEquals("00", file.read());
    assertEquals(1L, file.lastRelativeKey());
    assertEquals(4, file.lastReadLength());
    assertEquals("    ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", file.read());
    assertEquals(2L, file.lastRelativeKey());
    assertEquals("AB  ", CblCodec.getAlpha(buf, 0, 4));
    Arrays.fill(buf, (byte) 'Z');
    assertEquals("00", file.rewrite(0));
    assertEquals("00", file.close());

    assertEquals("00", file.open(CblOpenMode.INPUT, path.toString(), false));
    assertEquals("00", file.startRelative(2, CblStartOp.EQUAL));
    assertEquals("00", file.read());
    assertEquals(2L, file.lastRelativeKey());
    assertEquals(4, file.lastReadLength());
    assertEquals("    ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", file.read());
    assertEquals(3L, file.lastRelativeKey());
    assertEquals("NEXT", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("10", file.read());
    assertEquals("00", file.close());
  }

  @Test
  void legacyFixedRelativeShortSlotFromMainReadsSpacePaddedFollowedByFullWidth()
      throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path path = tempDir.resolve("legacy-fixed-short.rrds");
    // Exact CBLR v1 bytes produced by main for a 3-byte record ("ABC") in an 8-byte slot
    // followed by a full-width 8-byte record ("DEFGHIJK").
    try (var out = new DataOutputStream(Files.newOutputStream(path))) {
      out.writeBytes("CBLR");
      out.writeInt(1);
      out.writeInt(8);
      out.writeInt(0);
      out.writeByte(1);
      out.writeInt(3);
      out.writeBytes("ABC");
      out.write(new byte[5]);
      out.writeByte(1);
      out.writeInt(8);
      out.writeBytes("DEFGHIJK");
    }
    byte[] original = Files.readAllBytes(path);
    byte[] buf = new byte[8];
    CblFile file = new CblFile(ctx, relativeSpec(0, 0), buf);

    assertEquals("00", file.open(CblOpenMode.INPUT, path.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "XXXXXXXX");
    assertEquals("00", file.readRelative(1L));
    assertEquals(1L, file.lastRelativeKey());
    assertEquals(3, file.lastReadLength());
    assertEquals("ABC     ", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", file.readRelative(2L));
    assertEquals(2L, file.lastRelativeKey());
    assertEquals(8, file.lastReadLength());
    assertEquals("DEFGHIJK", CblCodec.getAlpha(buf, 0, 8));

    assertEquals("00", file.startRelative(1L, CblStartOp.EQUAL));
    CblCodec.putAlpha(buf, 0, 8, "YYYYYYYY");
    assertEquals("00", file.read());
    assertEquals(1L, file.lastRelativeKey());
    assertEquals(3, file.lastReadLength());
    assertEquals("ABC     ", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", file.read());
    assertEquals(2L, file.lastRelativeKey());
    assertEquals(8, file.lastReadLength());
    assertEquals("DEFGHIJK", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("10", file.read());
    assertEquals("00", file.close());
    assertArrayEquals(original, Files.readAllBytes(path));

    // Rewriting a short record still writes a full-width space-padded slot on disk.
    assertEquals("00", file.open(CblOpenMode.IO, path.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "XYZ     ");
    assertEquals("00", file.rewriteRelative(3, 1L));
    assertEquals("00", file.close());
    try (var in = new DataInputStream(Files.newInputStream(path))) {
      in.skipNBytes(16);
      assertEquals(1, in.readByte());
      assertEquals(8, in.readInt());
      byte[] slot1 = in.readNBytes(8);
      assertEquals("XYZ     ", new String(slot1, StandardCharsets.ISO_8859_1));
      assertEquals(1, in.readByte());
      assertEquals(8, in.readInt());
      byte[] slot2 = in.readNBytes(8);
      assertEquals("DEFGHIJK", new String(slot2, StandardCharsets.ISO_8859_1));
    }
  }

  @Test
  void legacyRelativeHeaderAllowsNonzeroMinimumWithoutRewriting() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path legacy = tempDir.resolve("legacy.rrds");
    writeV1VariableRelativeFile(legacy, 1);
    byte[] original = Files.readAllBytes(legacy);
    Path truncated =
        Files.write(
            tempDir.resolve("truncated.rrds"), Arrays.copyOf(original, original.length - 1));
    byte[] buf = new byte[8];
    CblFile reader = new CblFile(ctx, relativeSpec(4, 8), buf);
    for (CblOpenMode mode : List.of(CblOpenMode.INPUT, CblOpenMode.IO)) {
      assertEquals("00", reader.open(mode, legacy.toString(), false));
      assertEquals("00", reader.readRelative(1L));
      assertEquals(4, reader.lastReadLength());
      assertEquals("DATA", CblCodec.getAlpha(buf, 0, 4));
      assertEquals("00", reader.close());
      assertArrayEquals(original, Files.readAllBytes(legacy));

      assertEquals("39", reader.open(mode, truncated.toString(), false));
      assertEquals(
          "39", new CblFile(ctx, relativeSpec(0, 0), buf).open(mode, legacy.toString(), false));
      assertEquals(
          "39", new CblFile(ctx, relativeSpec(4, 7), buf).open(mode, legacy.toString(), false));
    }
  }

  @Test
  void v1RelativeHeaderWithEncodedMinimumRequiresExactMatch() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path path = tempDir.resolve("encoded-v1.rrds");
    writeV1VariableRelativeFile(path, 9); // Encoded minimum of 4 and variable flag.
    byte[] original = Files.readAllBytes(path);
    byte[] buf = new byte[8];
    CblFile reader = new CblFile(ctx, relativeSpec(4, 8), buf);
    for (CblOpenMode mode : List.of(CblOpenMode.INPUT, CblOpenMode.IO)) {
      assertEquals("00", reader.open(mode, path.toString(), false));
      assertEquals("00", reader.close());
      assertEquals(
          "39", new CblFile(ctx, relativeSpec(0, 8), buf).open(mode, path.toString(), false));
      assertArrayEquals(original, Files.readAllBytes(path));
    }
  }

  @Test
  void newVariableRelativeHeaderRequiresDeclaredZeroMinimum() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path path = tempDir.resolve("zero-min.rrds");
    byte[] buf = new byte[8];
    CblFile file = new CblFile(ctx, relativeSpec(0, 8), buf);
    assertEquals("00", file.open(CblOpenMode.OUTPUT, path.toString(), false));
    assertEquals("00", file.close());

    try (var in = new DataInputStream(Files.newInputStream(path))) {
      assertEquals(0x43424C52, in.readInt()); // CBLR
      assertEquals(2, in.readInt());
      assertEquals(8, in.readInt());
      assertEquals(1, in.readInt());
    }
    for (CblOpenMode mode : List.of(CblOpenMode.INPUT, CblOpenMode.IO)) {
      assertEquals("00", file.open(mode, path.toString(), false));
      assertEquals("00", file.close());
      assertEquals(
          "39", new CblFile(ctx, relativeSpec(4, 8), buf).open(mode, path.toString(), false));
    }
  }

  @Test
  void relativeV2EnforcesEncodedMinimumWhileLegacyV1KeepsStatus04() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            4,
            8,
            null,
            List.of());

    // 1. CBLR v2: slot length below encoded minimum returns 30 without mutating buffer/state.
    Path v2Path = tempDir.resolve("v2-min-corrupt.rrds");
    byte[] buf = new byte[8];
    CblFile v2 = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", v2.open(CblOpenMode.OUTPUT, v2Path.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "DATA");
    assertEquals("00", v2.write(4));
    assertEquals("00", v2.close());

    try (RandomAccessFile raf = new RandomAccessFile(v2Path.toFile(), "rw")) {
      raf.seek(17L);
      raf.writeInt(3);
    }
    assertEquals("00", v2.open(CblOpenMode.IO, v2Path.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SENTINEL");
    assertEquals("30", v2.read());
    assertEquals("SENTINEL", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("43", v2.delete());
    assertEquals("43", v2.rewrite(4));
    assertEquals("30", v2.readRelative(1L));
    assertEquals("SENTINEL", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", v2.close());

    // Length above max also returns 30 without mutating buffer/state; valid 4 succeeds.
    try (RandomAccessFile raf = new RandomAccessFile(v2Path.toFile(), "rw")) {
      raf.seek(17L);
      raf.writeInt(9);
    }
    assertEquals("00", v2.open(CblOpenMode.IO, v2Path.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SENTINEL");
    assertEquals("30", v2.read());
    assertEquals("SENTINEL", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("43", v2.delete());
    assertEquals("00", v2.close());

    try (RandomAccessFile raf = new RandomAccessFile(v2Path.toFile(), "rw")) {
      raf.seek(17L);
      raf.writeInt(4);
    }
    assertEquals("00", v2.open(CblOpenMode.IO, v2Path.toString(), false));
    assertEquals("00", v2.read());
    assertEquals(4, v2.lastReadLength());
    assertEquals("DATA    ", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", v2.delete());
    assertEquals("00", v2.close());

    // 2. Legacy CBLR v1 (flags=1, no encoded minimum) retains 04 compatibility for short slots.
    Path legacyV1 = tempDir.resolve("legacy-v1-short.rrds");
    writeV1VariableRelativeFile(legacyV1, 1);
    try (RandomAccessFile raf = new RandomAccessFile(legacyV1.toFile(), "rw")) {
      raf.seek(17L);
      raf.writeInt(3);
    }
    CblFile legacyFile = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", legacyFile.open(CblOpenMode.IO, legacyV1.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SENTINEL");
    assertEquals("04", legacyFile.read());
    assertEquals(3, legacyFile.lastReadLength());
    assertEquals("DAT     ", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", legacyFile.delete());
    assertEquals("00", legacyFile.close());

    // 3. CBLR v1 with encoded minimum (flags=9) rejects slot length below minimum with 30.
    Path encodedV1 = tempDir.resolve("encoded-v1-short.rrds");
    writeV1VariableRelativeFile(encodedV1, 9);
    try (RandomAccessFile raf = new RandomAccessFile(encodedV1.toFile(), "rw")) {
      raf.seek(17L);
      raf.writeInt(3);
    }
    CblFile encodedFile = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", encodedFile.open(CblOpenMode.IO, encodedV1.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SENTINEL");
    assertEquals("30", encodedFile.read());
    assertEquals("SENTINEL", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("43", encodedFile.delete());
    assertEquals("00", encodedFile.close());
  }

  @Test
  void variableSequentialOversizedReadCapsEffectiveLengthAndPreservesPhysicalFrameForRewrite()
      throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path path = tempDir.resolve("seq-over.dat");
    try (var out = new DataOutputStream(Files.newOutputStream(path))) {
      out.writeInt(10);
      out.writeBytes("ABCDEFGHIJ");
      out.writeInt(0);
      out.writeInt(2);
      out.writeBytes("ZZ");
    }
    byte[] originalBytes = Files.readAllBytes(path);

    // Wider record buffer (10) than declared maxRecordLength (4).
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            10,
            1,
            4,
            null,
            List.of());
    byte[] buf = new byte[10];
    CblFile file = new CblFile(ctx, spec, buf);
    assertEquals("00", file.open(CblOpenMode.IO, path.toString(), false));

    // Oversized frame: status 04, capped copy & lastReadLength=4, full 10-byte frame skipped,
    // first REWRITE rejects with 44 and consumes prior-read eligibility (retries return 43).
    CblCodec.putAlpha(buf, 0, 10, "XXXXXXXXXX");
    assertEquals("04", file.read());
    assertEquals(4, file.lastReadLength());
    assertEquals("ABCD      ", CblCodec.getAlpha(buf, 0, 10));
    CblCodec.putAlpha(buf, 0, 10, "WXYZ      ");
    assertEquals("44", file.rewrite(4));
    assertEquals("43", file.rewrite(10));
    assertEquals("43", file.rewrite());

    // Short frame (0 < min 1): status 04, lastReadLength=0, buffer spaces, REWRITE rejected.
    CblCodec.putAlpha(buf, 0, 10, "YYYYYYYYYY");
    assertEquals("04", file.read());
    assertEquals(0, file.lastReadLength());
    assertEquals("          ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("44", file.rewrite(0));
    assertEquals("43", file.rewrite());

    // Next normal frame after skipping full oversized frame: status 00, len=2, "ZZ".
    assertEquals("00", file.read());
    assertEquals(2, file.lastReadLength());
    assertEquals("ZZ        ", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("10", file.read());
    assertEquals("00", file.close());

    // Fresh 04 reads also reject oversized (10) and 0-arg REWRITE with 44 before consuming
    // eligibility.
    assertEquals("00", file.open(CblOpenMode.IO, path.toString(), false));
    assertEquals("04", file.read());
    assertEquals("44", file.rewrite(10));
    assertEquals("43", file.rewrite(4));
    assertEquals("04", file.read());
    assertEquals("44", file.rewrite());
    assertEquals("43", file.rewrite(0));
    assertEquals("00", file.close());

    assertEquals("00", file.open(CblOpenMode.IO, path.toString(), false));
    assertEquals("04", file.read());
    assertEquals("44", file.rewrite());
    assertEquals("43", file.rewrite(4));
    assertEquals("00", file.close());
    assertArrayEquals(originalBytes, Files.readAllBytes(path));
  }

  private static CblFileSpec relativeSpec(int minRecordLength, int maxRecordLength) {
    return new CblFileSpec(
        CblFileSpec.Organization.RELATIVE,
        CblFileSpec.AccessMode.DYNAMIC,
        false,
        8,
        minRecordLength,
        maxRecordLength,
        null,
        List.of());
  }

  private static void writeV1VariableRelativeFile(Path path, int flags) throws IOException {
    try (var out = new DataOutputStream(Files.newOutputStream(path))) {
      out.writeBytes("CBLR");
      out.writeInt(1);
      out.writeInt(8);
      out.writeInt(flags);
      out.writeByte(1);
      out.writeInt(4);
      out.writeBytes("DATA");
      out.writeInt(0); // Pad to the declared maximum slot record length.
    }
  }

  @Test
  void indexedFileKsdsPrimaryAlternateKeysDuplicatesAndPersistence() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path idxFile = tempDir.resolve("ksds.idx");
    // Layout: [0..4] REC-ID (primary), [4..6] REC-DEPT (alt dup), [6..10] REC-CODE (alt unique),
    // [10..16] REC-DATA
    byte[] buf = new byte[16];
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    CblFileSpec.KeySpec deptKey = new CblFileSpec.KeySpec("REC-DEPT", 4, 2, true);
    CblFileSpec.KeySpec codeKey = new CblFileSpec.KeySpec("REC-CODE", 6, 4, false);
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            16,
            0,
            0,
            pk,
            List.of(deptKey, codeKey));

    CblFile f = new CblFile(ctx, spec, buf);
    assertEquals("00", f.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0100D1C001ALPHA ");
    assertEquals("44", f.write(0));
    assertEquals("00", f.write(16));
    CblCodec.putAlpha(buf, 0, 16, "0200D2C002BETA  ");
    assertEquals("00", f.write(16));
    // Duplicate primary key -> 22.
    assertEquals("22", f.write(16));
    // Duplicate unique alt key C002 -> 22.
    CblCodec.putAlpha(buf, 0, 16, "0250D3C002DUPCD ");
    assertEquals("22", f.write(16));
    // Duplicate WITH DUPLICATES alt key D2 -> 02.
    CblCodec.putAlpha(buf, 0, 16, "0300D2C003GAMMA ");
    assertEquals("02", f.write(16));
    assertEquals("00", f.close());

    // Reopen I-O from disk to verify persistence and index rebuild.
    assertEquals("00", f.open(CblOpenMode.IO, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 4, 2, "D2");
    assertEquals("02", f.readByKey("REC-DEPT"));
    assertEquals("0200D2C002BETA  ", CblCodec.getAlpha(buf, 0, 16));
    assertEquals("00", f.read());
    assertEquals("0300D2C003GAMMA ", CblCodec.getAlpha(buf, 0, 16));
    assertEquals("10", f.read());

    // START on primary key + DELETE + READ NEXT.
    CblCodec.putAlpha(buf, 0, 4, "0100");
    assertEquals("00", f.startIndexed(null, CblStartOp.GREATER_EQUAL));
    assertEquals("00", f.read());
    assertEquals("0100", CblCodec.getAlpha(buf, 0, 4));
    // Delete 0200 and confirm READ NEXT skips cleanly to 0300.
    CblCodec.putAlpha(buf, 0, 4, "0200");
    assertEquals("00", f.delete());
    assertEquals("00", f.read());
    assertEquals("0300", CblCodec.getAlpha(buf, 0, 4));

    // REWRITE 0300 changing dept to D9.
    CblCodec.putAlpha(buf, 0, 16, "0300D9C003GAMMA2");
    assertEquals("44", f.rewrite(0));
    assertEquals("00", f.rewrite());
    CblCodec.putAlpha(buf, 4, 2, "D2");
    assertEquals("23", f.readByKey("REC-DEPT"));
    CblCodec.putAlpha(buf, 4, 2, "D9");
    assertEquals("00", f.readByKey("REC-DEPT"));
    assertEquals("0300D9C003GAMMA2", CblCodec.getAlpha(buf, 0, 16));

    // WRITE changes the record area, not the position selected by START.
    CblCodec.putAlpha(buf, 0, 4, "0300");
    assertEquals("00", f.startIndexed(null, CblStartOp.GREATER_EQUAL));
    CblCodec.putAlpha(buf, 0, 16, "0400D4C004DELTA ");
    assertEquals("00", f.write(16));
    assertEquals("00", f.read());
    assertEquals("0300D9C003GAMMA2", CblCodec.getAlpha(buf, 0, 16));

    assertEquals("00", f.startIndexed("REC-CODE", CblStartOp.EQUAL));
    CblCodec.putAlpha(buf, 0, 16, "0400D4C004DELTA ");
    assertEquals("22", f.write(16));
    assertEquals("00", f.readPrevious());
    assertEquals("0300D9C003GAMMA2", CblCodec.getAlpha(buf, 0, 16));
    assertEquals("00", f.readPrevious());
    assertEquals("0100", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", f.close());
  }

  @Test
  void minimalM31CblFileHandleRemainsCompatible() {
    CblFileHandle legacyHandle =
        new CblFileHandle() {
          @Override
          public String read(byte[] buf) {
            return "10";
          }

          @Override
          public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
            return "00";
          }

          @Override
          public String rewrite(byte[] buf) {
            return "00";
          }

          @Override
          public String close() {
            return "00";
          }

          @Override
          public void closeQuietly() {}
        };
    assertEquals("30", legacyHandle.readPrevious(new byte[4]));
    assertEquals("30", legacyHandle.readRelative(new byte[4], 1));
    assertEquals("30", legacyHandle.readByKey(new byte[4], "K"));
    assertEquals("30", legacyHandle.startRelative(1, CblStartOp.EQUAL));
    assertEquals("30", legacyHandle.delete(new byte[4]));
    assertEquals("00", legacyHandle.rewrite(new byte[4], 4));
    assertEquals(-1, legacyHandle.lastReadLength());
    assertEquals(-1L, legacyHandle.lastRelativeKey());
    assertEquals(-1L, legacyHandle.nextSequentialWriteSlot());
  }

  @Test
  void failedRandomReadInvalidatesSequentialPositionWithoutNpe() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path idxFile = tempDir.resolve("ksds_miss.idx");
    byte[] buf = new byte[12];
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    CblFileSpec.KeySpec deptKey = new CblFileSpec.KeySpec("REC-DEPT", 4, 2, true);
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            12,
            0,
            0,
            pk,
            List.of(deptKey));

    CblFile idx = new CblFile(ctx, idxSpec, buf);
    assertEquals("00", idx.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 12, "0100D1ALPHA ");
    assertEquals("00", idx.write(12));
    assertEquals("00", idx.close());

    // Primary-key miss on freshly opened INDEXED DYNAMIC file -> READ NEXT / READ PREVIOUS return
    // "46" without NPE.
    assertEquals("00", idx.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "9999");
    assertEquals("23", idx.readByKey(null));
    assertEquals("46", idx.read());
    assertEquals("46", idx.readPrevious());
    assertEquals("00", idx.close());

    // Alternate-key miss on freshly opened INDEXED DYNAMIC file -> READ NEXT / READ PREVIOUS return
    // "46" without NPE.
    assertEquals("00", idx.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 4, 2, "ZZ");
    assertEquals("23", idx.readByKey("REC-DEPT"));
    assertEquals("46", idx.read());
    assertEquals("46", idx.readPrevious());
    assertEquals("00", idx.close());

    // Failed START (primary and alternate) also invalidates sequential position -> "46".
    assertEquals("00", idx.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "9999");
    assertEquals("23", idx.startIndexed(null, CblStartOp.GREATER_EQUAL));
    assertEquals("46", idx.read());
    assertEquals("46", idx.readPrevious());
    assertEquals("00", idx.close());

    assertEquals("00", idx.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 4, 2, "ZZ");
    assertEquals("23", idx.startIndexed("REC-DEPT", CblStartOp.EQUAL));
    assertEquals("46", idx.read());
    assertEquals("46", idx.readPrevious());
    assertEquals("00", idx.close());

    // RELATIVE failed readRelative and startRelative -> READ NEXT / READ PREVIOUS return "46".
    Path relFile = tempDir.resolve("rrds_miss.rel");
    byte[] relBuf = new byte[8];
    CblFileSpec relSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            null,
            List.of());
    CblFile rel = new CblFile(ctx, relSpec, relBuf);
    assertEquals("00", rel.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 8, "SLOT1   ");
    assertEquals("00", rel.writeRelative(8, 1));
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.INPUT, relFile.toString(), false));
    assertEquals("23", rel.readRelative(9));
    assertEquals("46", rel.read());
    assertEquals("46", rel.readPrevious());
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.INPUT, relFile.toString(), false));
    assertEquals("23", rel.startRelative(9, CblStartOp.GREATER_EQUAL));
    assertEquals("46", rel.read());
    assertEquals("46", rel.readPrevious());
    assertEquals("00", rel.close());
  }

  @Test
  void ksdsJournalReplayCompactionAndDuplicateAltFifoAcrossRewrite() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path idxFile = tempDir.resolve("ksds-journal.idx");
    byte[] buf = new byte[16];
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    CblFileSpec.KeySpec deptKey = new CblFileSpec.KeySpec("REC-DEPT", 4, 2, true);
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            16,
            0,
            0,
            pk,
            List.of(deptKey));

    CblFile seed = new CblFile(ctx, spec, buf);
    assertEquals("00", seed.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0100D1ALPHA     ");
    assertEquals("00", seed.write(16));
    CblCodec.putAlpha(buf, 0, 16, "0200D1BETA      ");
    assertEquals("02", seed.write(16));
    CblCodec.putAlpha(buf, 0, 16, "0300D2GAMMA     ");
    assertEquals("00", seed.write(16));
    assertEquals("00", seed.close());

    // Mutate in IO without closing first so uncompacted journal frames are on disk.
    CblFile live = new CblFile(ctx, spec, buf);
    assertEquals("00", live.open(CblOpenMode.IO, idxFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0400D1DELTA     ");
    assertEquals("02", live.write(16));
    CblCodec.putAlpha(buf, 0, 16, "0300D1GAMMA2    ");
    assertEquals("02", live.rewrite(16));
    // Rewriting 0200 with unchanged alt key D1 must keep its earlier FIFO sequence before
    // 0400/0300.
    CblCodec.putAlpha(buf, 0, 16, "0200D1BETA2     ");
    assertEquals("02", live.rewrite(16));
    CblCodec.putAlpha(buf, 0, 16, "0100            ");
    assertEquals("00", live.delete());
    long journaledSize = Files.size(idxFile);

    // Simulate crash recovery before close by opening a fresh handle in INPUT and replaying
    // journal.
    byte[] replayBuf = new byte[16];
    CblFile replay = new CblFile(ctx, spec, replayBuf);
    assertEquals("00", replay.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(replayBuf, 0, 4, "0100");
    assertEquals("23", replay.readByKey(null));
    CblCodec.putAlpha(replayBuf, 4, 2, "D1");
    assertEquals("02", replay.readByKey("REC-DEPT"));
    assertEquals("0200D1BETA2     ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("02", replay.read());
    assertEquals("0400D1DELTA     ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("00", replay.read());
    assertEquals("0300D1GAMMA2    ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("10", replay.read());
    assertEquals("00", replay.close());

    // Clean close compacts the v2 journal while preserving compacted order across subsequent open.
    assertEquals("00", live.close());
    long compactedSize = Files.size(idxFile);
    assertTrue(
        compactedSize < journaledSize,
        () ->
            "Expected compacted size < journaled size: " + compactedSize + " vs " + journaledSize);

    CblFile reopened = new CblFile(ctx, spec, replayBuf);
    assertEquals("00", reopened.open(CblOpenMode.INPUT, idxFile.toString(), false));
    CblCodec.putAlpha(replayBuf, 4, 2, "D1");
    assertEquals("02", reopened.readByKey("REC-DEPT"));
    assertEquals("0200D1BETA2     ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("02", reopened.read());
    assertEquals("0400D1DELTA     ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("00", reopened.read());
    assertEquals("0300D1GAMMA2    ", CblCodec.getAlpha(replayBuf, 0, 16));
    assertEquals("00", reopened.close());
  }

  @Test
  void layoutConflict39ShorterRecordPaddingExtend35AndLineSeqAdvancingZero() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // KSDS & RRDS status "39" on conflicting fixed record length / key layout.
    Path idxFile = tempDir.resolve("layout-check.idx");
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    CblFileSpec origIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.RANDOM,
            false,
            12,
            0,
            0,
            pk,
            List.of());
    CblFile fIdx = new CblFile(ctx, origIdxSpec, new byte[12]);
    assertEquals("00", fIdx.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    assertEquals("00", fIdx.close());

    CblFileSpec mismatchIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.RANDOM,
            false,
            20,
            0,
            0,
            pk,
            List.of());
    assertEquals(
        "39",
        new CblFile(ctx, mismatchIdxSpec, new byte[20])
            .open(CblOpenMode.INPUT, idxFile.toString(), false));

    Path relFile = tempDir.resolve("layout-check.rrds");
    CblFileSpec origRel =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            null,
            List.of());
    CblFile fRel = new CblFile(ctx, origRel, new byte[8]);
    assertEquals("00", fRel.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    assertEquals("00", fRel.close());
    CblFileSpec mismatchRel =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            12,
            0,
            0,
            null,
            List.of());
    assertEquals(
        "39",
        new CblFile(ctx, mismatchRel, new byte[12])
            .open(CblOpenMode.IO, relFile.toString(), false));

    // Multi-01 shorter fixed SEQUENTIAL write pads remaining bytes with 0x20 spaces.
    Path seqFile = tempDir.resolve("short-write.dat");
    byte[] seqBuf = "ABCDZZZZZZ".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    CblFile fSeq = new CblFile(ctx, CblFileSpec.sequential(10), seqBuf);
    assertEquals("00", fSeq.open(CblOpenMode.OUTPUT, seqFile.toString(), false));
    assertEquals("00", fSeq.write(4));
    assertEquals("00", fSeq.close());
    assertEquals(
        "ABCD      ", Files.readString(seqFile, java.nio.charset.StandardCharsets.ISO_8859_1));

    // OPEN EXTEND returns "35" on missing non-OPTIONAL file and does not create it.
    Path missingExtend = tempDir.resolve("missing-extend.dat");
    assertEquals(
        "35",
        new CblFile(ctx, CblFileSpec.sequential(8), new byte[8])
            .open(CblOpenMode.EXTEND, missingExtend.toString(), false));
    assertFalse(Files.exists(missingExtend));

    // LINE SEQUENTIAL AFTER ADVANCING 0 LINES emits '\r' overprint marker.
    Path lsFile = tempDir.resolve("overprint.txt");
    byte[] lsBuf = new byte[10];
    CblFile fLs = new CblFile(ctx, CblFileSpec.lineSequential(10), lsBuf);
    assertEquals("00", fLs.open(CblOpenMode.OUTPUT, lsFile.toString(), false));
    CblCodec.putAlpha(lsBuf, 0, 10, "FIRST");
    assertEquals("00", fLs.write(10, CblAdvancing.NONE, 1));
    CblCodec.putAlpha(lsBuf, 0, 10, "OVER");
    assertEquals("00", fLs.write(10, CblAdvancing.AFTER_LINES, 0));
    assertEquals("00", fLs.close());
    assertEquals(
        "FIRST\rOVER\n", Files.readString(lsFile, java.nio.charset.StandardCharsets.ISO_8859_1));
  }

  @Test
  void beforeZeroFollowedByAfterPageIndexedV1UpgradeAndEmptyIoInit() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. BEFORE ADVANCING 0 LINES followed by AFTER ADVANCING PAGE avoids blank line before '\f'.
    Path pageFile = tempDir.resolve("overprint-page.txt");
    byte[] lsBuf = new byte[10];
    CblFile fPage = new CblFile(ctx, CblFileSpec.lineSequential(10), lsBuf);
    assertEquals("00", fPage.open(CblOpenMode.OUTPUT, pageFile.toString(), false));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC1");
    assertEquals("00", fPage.write(10, CblAdvancing.BEFORE_LINES, 0));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC2");
    assertEquals("00", fPage.write(10, CblAdvancing.AFTER_PAGE, 1));
    assertEquals("00", fPage.close());
    assertEquals(
        "REC1\r\fREC2\n", Files.readString(pageFile, java.nio.charset.StandardCharsets.ISO_8859_1));

    Path legacyAdvFile = tempDir.resolve("legacy-adv.txt");
    CblFile fLegacy = new CblFile(ctx, CblFileSpec.lineSequential(10), lsBuf);
    assertEquals("00", fLegacy.open(CblOpenMode.OUTPUT, legacyAdvFile.toString(), false));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC1");
    assertEquals("00", fLegacy.write(10, CblAdvancing.BEFORE_LINES, 0));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC2");
    assertEquals("00", fLegacy.write(10, 1, 0));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC3");
    assertEquals("00", fLegacy.write(10, CblAdvancing.NONE, 1));
    assertEquals("00", fLegacy.close());
    assertEquals(
        "REC1\r\n\nREC2\nREC3\n",
        Files.readString(legacyAdvFile, java.nio.charset.StandardCharsets.ISO_8859_1));

    // 2. Legacy CBLI v1 indexed file opens INPUT and upgrades to v2 on OPEN I-O.
    Path v1File = tempDir.resolve("legacy-v1.idx");
    try (var out = new java.io.DataOutputStream(Files.newOutputStream(v1File))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(1);
      out.writeInt(2);
      out.writeInt(10);
      out.write("0001ALPHA ".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
      out.writeInt(10);
      out.write("0002BETA  ".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
    }
    byte[] idxBuf = new byte[10];
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of());
    CblFile v1 = new CblFile(ctx, idxSpec, idxBuf);
    assertEquals("00", v1.open(CblOpenMode.INPUT, v1File.toString(), false));
    assertEquals("00", v1.read());
    assertEquals("0001ALPHA ", CblCodec.getAlpha(idxBuf, 0, 10));
    assertEquals("00", v1.read());
    assertEquals("0002BETA  ", CblCodec.getAlpha(idxBuf, 0, 10));
    assertEquals("00", v1.close());

    assertEquals("00", v1.open(CblOpenMode.IO, v1File.toString(), false));
    try (var in = new java.io.DataInputStream(Files.newInputStream(v1File))) {
      assertEquals(LocalFileBackend.INDEXED_MAGIC, in.readInt());
      assertEquals(LocalFileBackend.INDEXED_FORMAT_VERSION, in.readInt());
    }
    assertEquals("00", v1.close());

    // 3. Pre-existing 0-byte RELATIVE and INDEXED files open cleanly in OPEN I-O mode.
    Path emptyRel = Files.createFile(tempDir.resolve("empty.rel"));
    byte[] relBuf = new byte[8];
    CblFile rel =
        new CblFile(
            ctx,
            new CblFileSpec(
                CblFileSpec.Organization.RELATIVE,
                CblFileSpec.AccessMode.DYNAMIC,
                false,
                8,
                0,
                0,
                null,
                List.of()),
            relBuf);
    assertEquals("00", rel.open(CblOpenMode.IO, emptyRel.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 8, "SLOT1   ");
    assertEquals("00", rel.writeRelative(8, 1));
    assertEquals("00", rel.close());

    Path emptyIdx = Files.createFile(tempDir.resolve("empty.idx"));
    CblFile idx = new CblFile(ctx, idxSpec, idxBuf);
    assertEquals("00", idx.open(CblOpenMode.IO, emptyIdx.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 10, "0010GAMMA ");
    assertEquals("00", idx.write(10));
    assertEquals("00", idx.close());
  }

  @Test
  void relativeKeyOverflowAndBoundarySafety() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path relFile = tempDir.resolve("overflow.rel");
    byte[] buf = new byte[15];
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            15,
            0,
            0,
            null,
            List.of());

    CblFile f = new CblFile(ctx, spec, buf);
    assertEquals("00", f.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 15, "SLOT-0000000001");
    assertEquals("00", f.writeRelative(15, 1L));
    assertEquals("00", f.close());

    long expectedSize = 16L + (1L + 4L + 15L); // header + 1 slot (slotStride = 20)
    assertEquals(expectedSize, Files.size(relFile));

    // Keys covering exact mod-2^64 header wrap (16 + (k - 1)*20 == 0 mod 2^64), slot-end
    // Long.MAX_VALUE crossing (offset = Long.MAX_VALUE - 11), max PIC 9(18), Long.MAX_VALUE, and
    // non-positive values including Long.MIN_VALUE.
    long[] badKeys = {
      922_337_203_685_477_581L,
      461_168_601_842_738_790L,
      999_999_999_999_999_999L,
      Long.MAX_VALUE,
      0L,
      -1L,
      Long.MIN_VALUE
    };

    assertEquals("00", f.open(CblOpenMode.IO, relFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 15, "CORRUPT-ATTEMPT");
    for (long key : badKeys) {
      assertEquals("24", f.writeRelative(15, key));
      assertEquals("24", f.writeRelative(0, key));
      assertEquals("23", f.rewriteRelative(15, key));
      assertEquals("23", f.rewriteRelative(0, key));
      assertEquals("44", f.rewriteRelative(-1, key));
      assertEquals("23", f.deleteRelative(key));
      assertEquals("23", f.readRelative(key));
      assertEquals("46", f.read());
      assertEquals("46", f.readPrevious());
    }
    assertEquals(expectedSize, Files.size(relFile));

    assertEquals("23", f.startRelative(Long.MAX_VALUE, CblStartOp.EQUAL));
    assertEquals("23", f.startRelative(Long.MAX_VALUE, CblStartOp.GREATER));
    assertEquals("23", f.startRelative(Long.MAX_VALUE, CblStartOp.GREATER_EQUAL));
    assertEquals("00", f.startRelative(Long.MAX_VALUE, CblStartOp.LESS));
    assertEquals("00", f.readPrevious());
    assertEquals("SLOT-0000000001", CblCodec.getAlpha(buf, 0, 15));
    assertEquals("00", f.startRelative(Long.MAX_VALUE, CblStartOp.LESS_EQUAL));
    assertEquals("00", f.readPrevious());
    assertEquals("SLOT-0000000001", CblCodec.getAlpha(buf, 0, 15));

    assertEquals("23", f.startRelative(Long.MIN_VALUE, CblStartOp.EQUAL));
    assertEquals("23", f.startRelative(Long.MIN_VALUE, CblStartOp.LESS));
    assertEquals("23", f.startRelative(Long.MIN_VALUE, CblStartOp.LESS_EQUAL));
    assertEquals("00", f.startRelative(Long.MIN_VALUE, CblStartOp.GREATER));
    assertEquals("00", f.read());
    assertEquals("SLOT-0000000001", CblCodec.getAlpha(buf, 0, 15));
    assertEquals("00", f.startRelative(Long.MIN_VALUE, CblStartOp.GREATER_EQUAL));
    assertEquals("00", f.read());
    assertEquals("SLOT-0000000001", CblCodec.getAlpha(buf, 0, 15));
    assertEquals("00", f.close());

    // Reopening confirms CBLR header and slot 1 remained completely uncorrupted.
    assertEquals("00", f.open(CblOpenMode.IO, relFile.toString(), false));
    assertEquals("00", f.readRelative(1L));
    assertEquals("SLOT-0000000001", CblCodec.getAlpha(buf, 0, 15));
    assertEquals("00", f.close());
    assertEquals(expectedSize, Files.size(relFile));
  }

  @Test
  void variableLengthZeroArgRewritePreservesReadLength() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. Variable-length RELATIVE 0-arg rewrite preserves lastReadLength without leaking tail
    // bytes.
    Path relFile = tempDir.resolve("var-rel.dat");
    byte[] relBuf = new byte[20];
    CblFileSpec relSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            20,
            4,
            16,
            null,
            List.of());
    CblFile rel = new CblFile(ctx, relSpec, relBuf);
    assertEquals("00", rel.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 20, "SHORT1");
    assertEquals("44", rel.writeRelative(0, 1L));
    assertEquals("44", rel.writeRelative(17, 1L));
    assertEquals("00", rel.writeRelative(6, 1L));
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.IO, relFile.toString(), false));
    assertEquals("00", rel.read());
    assertEquals(6, rel.lastReadLength());
    Arrays.fill(relBuf, (byte) 'Z');
    CblCodec.putAlpha(relBuf, 0, 6, "UPD001");
    assertEquals("44", rel.rewrite(0));
    assertEquals("00", rel.rewrite());
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.INPUT, relFile.toString(), false));
    Arrays.fill(relBuf, (byte) 'X');
    assertEquals("00", rel.read());
    assertEquals(6, rel.lastReadLength());
    assertEquals("UPD001", CblCodec.getAlpha(relBuf, 0, 6));
    assertEquals("              ", CblCodec.getAlpha(relBuf, 6, 14));
    assertEquals("00", rel.close());

    // Short buffer passed to 1-arg handle.rewrite(byte[]) must fail with "44".
    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult relOpen =
        backend.open(relSpec, CblOpenMode.IO, relFile.toString(), ctx);
    assertEquals("00", relOpen.status());
    try {
      assertEquals("00", relOpen.handle().read(relBuf));
      assertEquals("44", relOpen.handle().rewrite(new byte[4]));
    } finally {
      relOpen.handle().closeQuietly();
    }

    // 2. Variable-length INDEXED (SEQUENTIAL and DYNAMIC) 0-arg rewrite preserves lastReadLength.
    Path idxFile = tempDir.resolve("var-idx.dat");
    byte[] idxBuf = new byte[20];
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec.KeySpec dept = new CblFileSpec.KeySpec("DEPT", 4, 2, true);
    CblFileSpec seqIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            20,
            6,
            16,
            pk,
            List.of(dept));
    CblFileSpec dynIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            20,
            6,
            16,
            pk,
            List.of(dept));

    CblFile idxInit = new CblFile(ctx, seqIdxSpec, idxBuf);
    assertEquals("00", idxInit.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 8, "0100D1AB");
    assertEquals("00", idxInit.write(8));
    CblCodec.putAlpha(idxBuf, 0, 12, "0200D2EFGHIJ");
    assertEquals("00", idxInit.write(12));
    assertEquals("00", idxInit.close());

    // SEQUENTIAL read() -> 0-arg rewrite() preserves 8-byte length.
    CblFile idxSeq = new CblFile(ctx, seqIdxSpec, idxBuf);
    assertEquals("00", idxSeq.open(CblOpenMode.IO, idxFile.toString(), false));
    assertEquals("00", idxSeq.read());
    assertEquals(8, idxSeq.lastReadLength());
    Arrays.fill(idxBuf, (byte) 'Z');
    CblCodec.putAlpha(idxBuf, 0, 8, "0100D1XY");
    assertEquals("00", idxSeq.rewrite());
    assertEquals("00", idxSeq.close());

    // DYNAMIC readByKey() -> 0-arg rewrite() preserves 12-byte length; verify 0100 stayed 8 bytes.
    CblFile idxDyn = new CblFile(ctx, dynIdxSpec, idxBuf);
    assertEquals("00", idxDyn.open(CblOpenMode.IO, idxFile.toString(), false));
    Arrays.fill(idxBuf, (byte) 'X');
    assertEquals("00", idxDyn.read());
    assertEquals(8, idxDyn.lastReadLength());
    assertEquals("0100D1XY", CblCodec.getAlpha(idxBuf, 0, 8));
    assertEquals("            ", CblCodec.getAlpha(idxBuf, 8, 12));

    CblCodec.putAlpha(idxBuf, 0, 4, "0200");
    assertEquals("00", idxDyn.readByKey(null));
    assertEquals(12, idxDyn.lastReadLength());
    Arrays.fill(idxBuf, (byte) 'Q');
    CblCodec.putAlpha(idxBuf, 0, 12, "0200D2UVWXYZ");
    assertEquals("00", idxDyn.rewrite());
    assertEquals("00", idxDyn.close());

    assertEquals("00", idxDyn.open(CblOpenMode.INPUT, idxFile.toString(), false));
    Arrays.fill(idxBuf, (byte) 'X');
    CblCodec.putAlpha(idxBuf, 0, 4, "0200");
    assertEquals("00", idxDyn.readByKey(null));
    assertEquals(12, idxDyn.lastReadLength());
    assertEquals("0200D2UVWXYZ", CblCodec.getAlpha(idxBuf, 0, 12));
    assertEquals("        ", CblCodec.getAlpha(idxBuf, 12, 8));
    assertEquals("00", idxDyn.close());

    CblFileBackend.OpenResult idxOpen =
        backend.open(seqIdxSpec, CblOpenMode.IO, idxFile.toString(), ctx);
    assertEquals("00", idxOpen.status());
    try {
      assertEquals("00", idxOpen.handle().read(idxBuf));
      assertEquals("44", idxOpen.handle().rewrite(new byte[6]));
    } finally {
      idxOpen.handle().closeQuietly();
    }
  }

  @Test
  void indexedOneArgRewritePrecedenceAndLengthIsolation() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    LocalFileBackend backend = new LocalFileBackend();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec.KeySpec dept = new CblFileSpec.KeySpec("DEPT", 4, 2, true);

    // 1. Fixed-length INDEXED SEQUENTIAL enforces "43" before "44" and preserves lastReadLength().
    Path fixedPath = tempDir.resolve("idx-seq-fixed-43.dat");
    byte[] fixedBuf = new byte[10];
    CblFileSpec fixedSeqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            10,
            0,
            0,
            pk,
            List.of(dept));
    CblFile fixedSeed = new CblFile(ctx, fixedSeqSpec, fixedBuf);
    assertEquals("00", fixedSeed.open(CblOpenMode.OUTPUT, fixedPath.toString(), false));
    CblCodec.putAlpha(fixedBuf, 0, 10, "0100D1FIXD");
    assertEquals("00", fixedSeed.write(10));
    assertEquals("00", fixedSeed.close());

    CblFileBackend.OpenResult fixedIo =
        backend.open(fixedSeqSpec, CblOpenMode.IO, fixedPath.toString(), ctx);
    assertEquals("00", fixedIo.status());
    try {
      CblFileHandle h = fixedIo.handle();
      assertEquals("43", h.rewrite(new byte[4]));
      assertEquals("43", h.rewrite(null));
      assertEquals("00", h.read(fixedBuf));
      assertEquals(10, h.lastReadLength());
      assertEquals("44", h.rewrite(new byte[4]));
      assertEquals("44", h.rewrite(null));
      CblCodec.putAlpha(fixedBuf, 0, 10, "0100D1FIX2");
      assertEquals("00", h.rewrite(fixedBuf));
      assertEquals(10, h.lastReadLength());
      assertEquals("43", h.rewrite(fixedBuf));
    } finally {
      fixedIo.handle().closeQuietly();
    }

    // 2. Variable-length INDEXED across both maxRecordLength < recordLength (20) and == (16).
    for (int recLen : new int[] {20, 16}) {
      CblFileSpec seqSpec =
          new CblFileSpec(
              CblFileSpec.Organization.INDEXED,
              CblFileSpec.AccessMode.SEQUENTIAL,
              false,
              recLen,
              6,
              16,
              pk,
              List.of(dept));
      CblFileSpec dynSpec =
          new CblFileSpec(
              CblFileSpec.Organization.INDEXED,
              CblFileSpec.AccessMode.DYNAMIC,
              false,
              recLen,
              6,
              16,
              pk,
              List.of(dept));
      CblFileSpec rndSpec =
          new CblFileSpec(
              CblFileSpec.Organization.INDEXED,
              CblFileSpec.AccessMode.RANDOM,
              false,
              recLen,
              6,
              16,
              pk,
              List.of(dept));

      // A. SEQUENTIAL: "43" before "44", retry after "44", post-EOF "43", and lastReadLength
      // parity.
      Path seqPath = tempDir.resolve("idx-seq-var-" + recLen + ".dat");
      byte[] buf = new byte[recLen];
      CblFile seed = new CblFile(ctx, seqSpec, buf);
      assertEquals("00", seed.open(CblOpenMode.OUTPUT, seqPath.toString(), false));
      CblCodec.putAlpha(buf, 0, 8, "0100D1AB");
      assertEquals("00", seed.write(8));
      CblCodec.putAlpha(buf, 0, 12, "0200D2EFGHIJ");
      assertEquals("00", seed.write(12));
      CblCodec.putAlpha(buf, 0, 14, "0300D3KLMNOPQR");
      assertEquals("00", seed.write(14));
      assertEquals("00", seed.close());

      CblFile seqFile = new CblFile(ctx, seqSpec, buf);
      assertEquals("00", seqFile.open(CblOpenMode.IO, seqPath.toString(), false));
      assertEquals("43", seqFile.rewrite());
      assertEquals("00", seqFile.read());
      assertEquals(8, seqFile.lastReadLength());
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 8, "0100D1XY");
      assertEquals("00", seqFile.rewrite());
      assertEquals(8, seqFile.lastReadLength());
      assertEquals("43", seqFile.rewrite());
      assertEquals("00", seqFile.read());
      assertEquals(12, seqFile.lastReadLength());
      assertEquals("00", seqFile.delete());
      assertEquals(12, seqFile.lastReadLength());
      assertEquals("43", seqFile.rewrite());
      assertEquals("00", seqFile.close());
      assertIndexedRecord(ctx, dynSpec, seqPath, "0100", "0100D1XY");

      // Direct CblFileHandle SEQUENTIAL checks (short buffer, null, retry, post-EOF).
      Path seqHandlePath = tempDir.resolve("idx-seq-handle-" + recLen + ".dat");
      seed = new CblFile(ctx, seqSpec, buf);
      assertEquals("00", seed.open(CblOpenMode.OUTPUT, seqHandlePath.toString(), false));
      CblCodec.putAlpha(buf, 0, 8, "0100D1AB");
      assertEquals("00", seed.write(8));
      CblCodec.putAlpha(buf, 0, 12, "0200D2EFGHIJ");
      assertEquals("00", seed.write(12));
      assertEquals("00", seed.close());

      CblFileBackend.OpenResult seqOpen =
          backend.open(seqSpec, CblOpenMode.IO, seqHandlePath.toString(), ctx);
      assertEquals("00", seqOpen.status());
      try {
        CblFileHandle h = seqOpen.handle();
        assertEquals("43", h.rewrite(new byte[4]));
        assertEquals("43", h.rewrite(new byte[4], 4));
        assertEquals("43", h.rewrite(null));
        assertEquals("00", h.read(buf));
        assertEquals(8, h.lastReadLength());
        assertEquals("44", h.rewrite(new byte[4]));
        assertEquals("44", h.rewrite(null));
        assertEquals(8, h.lastReadLength());
        Arrays.fill(buf, (byte) 'Z');
        CblCodec.putAlpha(buf, 0, 8, "0100D1UV");
        assertEquals("00", h.rewrite(buf));
        assertEquals(8, h.lastReadLength());
        assertEquals("43", h.rewrite(buf));
        assertEquals("00", h.read(buf));
        assertEquals("10", h.read(buf));
        assertEquals("43", h.rewrite(new byte[8]));
        assertEquals("43", h.rewrite(null));
      } finally {
        assertEquals("00", seqOpen.handle().close());
      }
      assertIndexedRecord(ctx, dynSpec, seqHandlePath, "0100", "0100D1UV");

      // B. DYNAMIC and RANDOM with no prior read().
      for (CblFileSpec modeSpec : List.of(dynSpec, rndSpec)) {
        String tag = modeSpec.accessMode().name().toLowerCase(java.util.Locale.ROOT);
        Path noReadPath = tempDir.resolve("idx-" + tag + "-noread-" + recLen + ".dat");
        seed = new CblFile(ctx, seqSpec, buf);
        assertEquals("00", seed.open(CblOpenMode.OUTPUT, noReadPath.toString(), false));
        CblCodec.putAlpha(buf, 0, 8, "0100D1AB");
        assertEquals("00", seed.write(8));
        CblCodec.putAlpha(buf, 0, 12, "0200D2EFGHIJ");
        assertEquals("00", seed.write(12));
        assertEquals("00", seed.close());

        CblFileBackend.OpenResult inOpen =
            backend.open(modeSpec, CblOpenMode.INPUT, noReadPath.toString(), ctx);
        assertEquals("00", inOpen.status());
        try {
          assertEquals("49", inOpen.handle().rewrite(new byte[4]));
          assertEquals("49", inOpen.handle().rewrite(null));
        } finally {
          inOpen.handle().closeQuietly();
        }

        // CblFile no-prior-read existing 8-byte key & missing 9999 in full-width buffer.
        CblFile cf = new CblFile(ctx, modeSpec, buf);
        assertEquals("00", cf.open(CblOpenMode.IO, noReadPath.toString(), false));
        Arrays.fill(buf, (byte) 'Z');
        CblCodec.putAlpha(buf, 0, 8, "0100D1AA");
        assertEquals("00", cf.rewrite());
        Arrays.fill(buf, (byte) 'Z');
        CblCodec.putAlpha(buf, 0, 8, "9999D9MM");
        assertEquals("23", cf.rewrite());
        assertEquals("00", cf.close());
        assertIndexedRecord(ctx, dynSpec, noReadPath, "0100", "0100D1AA");

        // Direct handle no-prior-read checks with 10-byte, 4-byte, and null buffers.
        CblFileBackend.OpenResult ioOpen =
            backend.open(modeSpec, CblOpenMode.IO, noReadPath.toString(), ctx);
        assertEquals("00", ioOpen.status());
        try {
          CblFileHandle h = ioOpen.handle();
          byte[] midBuf = new byte[10];
          CblCodec.putAlpha(midBuf, 0, 10, "9999D9MM00");
          assertEquals("23", h.rewrite(midBuf));
          CblCodec.putAlpha(midBuf, 0, 10, "0200D21234");
          assertEquals("44", h.rewrite(midBuf));
          CblCodec.putAlpha(midBuf, 0, 10, "0100D1BB00");
          assertEquals("00", h.rewrite(midBuf));
          byte[] shortExisting = "0100".getBytes(StandardCharsets.ISO_8859_1);
          assertEquals("44", h.rewrite(shortExisting));
          byte[] shortMissing = "9999".getBytes(StandardCharsets.ISO_8859_1);
          assertEquals("44", h.rewrite(shortMissing));
          assertEquals("44", h.rewrite(null));
        } finally {
          assertEquals("00", ioOpen.handle().close());
        }
        assertIndexedRecord(ctx, dynSpec, noReadPath, "0100", "0100D1BB");
      }

      // C. DYNAMIC stale-lastReadLength transitions.
      Path stalePath = tempDir.resolve("idx-dyn-stale-" + recLen + ".dat");
      seed = new CblFile(ctx, seqSpec, buf);
      assertEquals("00", seed.open(CblOpenMode.OUTPUT, stalePath.toString(), false));
      CblCodec.putAlpha(buf, 0, 8, "0100D1AB");
      assertEquals("00", seed.write(8));
      CblCodec.putAlpha(buf, 0, 12, "0200D2EFGHIJ");
      assertEquals("00", seed.write(12));
      CblCodec.putAlpha(buf, 0, 14, "0300D3KLMNOPQR");
      assertEquals("00", seed.write(14));
      CblCodec.putAlpha(buf, 0, 12, "0500D5TWELVE");
      assertEquals("00", seed.write(12));
      assertEquals("00", seed.close());

      CblFile dyn = new CblFile(ctx, dynSpec, buf);
      assertEquals("00", dyn.open(CblOpenMode.IO, stalePath.toString(), false));

      // 1) readByKey(0100, len 8) -> rewrite 0200 (len 12) stays 12.
      CblCodec.putAlpha(buf, 0, 4, "0100");
      assertEquals("00", dyn.readByKey(null));
      assertEquals(8, dyn.lastReadLength());
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 12, "0200D2TRANS1");
      assertEquals("00", dyn.rewrite());
      assertIndexedRecord(ctx, dynSpec, stalePath, "0200", "0200D2TRANS1");

      // 2) readByKey(0300, len 14) -> failed readByKey(9999) -> rewrite 0100 (len 8) stays 8.
      CblCodec.putAlpha(buf, 0, 4, "0300");
      assertEquals("00", dyn.readByKey(null));
      assertEquals(14, dyn.lastReadLength());
      CblCodec.putAlpha(buf, 0, 4, "9999");
      assertEquals("23", dyn.readByKey(null));
      assertEquals(14, dyn.lastReadLength());
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 8, "0100D1N1");
      assertEquals("00", dyn.rewrite());
      assertIndexedRecord(ctx, dynSpec, stalePath, "0100", "0100D1N1");

      // 3) readByKey(0100, len 8) -> write(14) 0400 -> rewrite 0400 stays 14.
      CblCodec.putAlpha(buf, 0, 4, "0100");
      assertEquals("00", dyn.readByKey(null));
      CblCodec.putAlpha(buf, 0, 14, "0400D4NEW14REC");
      assertEquals("00", dyn.write(14));
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 14, "0400D4UPD14REC");
      assertEquals("00", dyn.rewrite());

      // 4) readByKey(0100, len 8) -> startIndexed(0300, EQUAL) -> rewrite 0300 stays 14.
      CblCodec.putAlpha(buf, 0, 4, "0100");
      assertEquals("00", dyn.readByKey(null));
      CblCodec.putAlpha(buf, 0, 4, "0300");
      assertEquals("00", dyn.startIndexed(null, CblStartOp.EQUAL));
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 14, "0300D3UPD14REC");
      assertEquals("00", dyn.rewrite());

      // 5) readByKey(0100, len 8) -> delete 0100 -> rewrite 0500 (len 12) stays 12.
      CblCodec.putAlpha(buf, 0, 4, "0100");
      assertEquals("00", dyn.readByKey(null));
      assertEquals("00", dyn.delete());
      assertEquals(8, dyn.lastReadLength());
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 12, "0500D5DEL12B");
      assertEquals("00", dyn.rewrite());

      // 6) readByKey(0100, len 8) -> 2-arg rewrite(12) -> 1-arg rewrite() 0100 stays 12.
      CblCodec.putAlpha(buf, 0, 8, "0100D1AB");
      assertEquals("00", dyn.write(8));
      CblCodec.putAlpha(buf, 0, 4, "0100");
      assertEquals("00", dyn.readByKey(null));
      assertEquals(8, dyn.lastReadLength());
      CblCodec.putAlpha(buf, 0, 12, "0100D1GROW01");
      assertEquals("00", dyn.rewrite(12));
      Arrays.fill(buf, (byte) 'Z');
      CblCodec.putAlpha(buf, 0, 12, "0100D1GROW02");
      assertEquals("00", dyn.rewrite());
      assertEquals("00", dyn.close());

      assertIndexedRecord(ctx, dynSpec, stalePath, "0100", "0100D1GROW02");
      assertIndexedRecord(ctx, dynSpec, stalePath, "0200", "0200D2TRANS1");
      assertIndexedRecord(ctx, dynSpec, stalePath, "0300", "0300D3UPD14REC");
      assertIndexedRecord(ctx, dynSpec, stalePath, "0400", "0400D4UPD14REC");
      assertIndexedRecord(ctx, dynSpec, stalePath, "0500", "0500D5DEL12B");
    }
  }

  private static void assertIndexedRecord(
      CblRuntimeContext ctx, CblFileSpec spec, Path file, String key, String expected) {
    byte[] readBuf = new byte[spec.recordLength()];
    Arrays.fill(readBuf, (byte) 'X');
    CblFile reader = new CblFile(ctx, spec, readBuf);
    assertEquals("00", reader.open(CblOpenMode.INPUT, file.toString(), false));
    CblCodec.putAlpha(readBuf, 0, spec.primaryKey().byteLength(), key);
    assertEquals("00", reader.readByKey(null));
    assertEquals(expected.length(), reader.lastReadLength());
    assertEquals(expected, CblCodec.getAlpha(readBuf, 0, expected.length()));
    int trailing = spec.recordLength() - expected.length();
    if (trailing > 0) {
      assertEquals(" ".repeat(trailing), CblCodec.getAlpha(readBuf, expected.length(), trailing));
    }
    assertEquals("00", reader.close());
  }

  @Test
  void readOnlyIndexedOpenIoAndPrecedence() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of());
    byte[] buf = new byte[10];

    // 1. Valid compacted v2 read-only file succeeds on INPUT and fails immediately with "30" on IO.
    Path v2Compacted = tempDir.resolve("ro-v2-compacted.idx");
    CblFile writer = new CblFile(ctx, spec, buf);
    assertEquals("00", writer.open(CblOpenMode.OUTPUT, v2Compacted.toString(), false));
    CblCodec.putAlpha(buf, 0, 10, "0001ALPHA ");
    assertEquals("00", writer.write(10));
    assertEquals("00", writer.close());

    makeReadOnly(v2Compacted);
    try {
      CblFile reader = new CblFile(ctx, spec, buf);
      assertEquals("00", reader.open(CblOpenMode.INPUT, v2Compacted.toString(), false));
      assertEquals("00", reader.read());
      assertEquals("0001ALPHA ", CblCodec.getAlpha(buf, 0, 10));
      assertEquals("00", reader.close());

      CblFile ioAttempt = new CblFile(ctx, spec, buf);
      assertEquals("30", ioAttempt.open(CblOpenMode.IO, v2Compacted.toString(), false));
    } finally {
      restoreWritable(v2Compacted);
    }

    // 2. Uncompacted v2 read-only file fails immediately with "30" and is not rewritten on disk.
    Path v2Uncompacted = tempDir.resolve("ro-v2-journal.idx");
    writeV2File(
        v2Uncompacted,
        spec,
        out -> {
          writeInsertFrame(out, 1, 1L, "0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1));
        });
    byte[] uncompactedBefore = Files.readAllBytes(v2Uncompacted);
    makeReadOnly(v2Uncompacted);
    try {
      CblFile ioAttempt = new CblFile(ctx, spec, buf);
      assertEquals("30", ioAttempt.open(CblOpenMode.IO, v2Uncompacted.toString(), false));
      assertArrayEquals(uncompactedBefore, Files.readAllBytes(v2Uncompacted));
    } finally {
      restoreWritable(v2Uncompacted);
    }

    // 3. Valid CBLI v1 read-only file fails immediately with "30" and remains v1 on disk.
    Path v1ReadOnly = tempDir.resolve("ro-v1.idx");
    try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(v1ReadOnly))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(1);
      out.writeInt(1);
      out.writeInt(10);
      out.write("0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1));
    }
    byte[] v1Before = Files.readAllBytes(v1ReadOnly);
    makeReadOnly(v1ReadOnly);
    try {
      CblFile ioAttempt = new CblFile(ctx, spec, buf);
      assertEquals("30", ioAttempt.open(CblOpenMode.IO, v1ReadOnly.toString(), false));
      assertArrayEquals(v1Before, Files.readAllBytes(v1ReadOnly));
      try (DataInputStream in = new DataInputStream(Files.newInputStream(v1ReadOnly))) {
        assertEquals(LocalFileBackend.INDEXED_MAGIC, in.readInt());
        assertEquals(1, in.readInt());
      }
    } finally {
      restoreWritable(v1ReadOnly);
    }

    // 4. Layout-mismatched / corrupt read-only v2 and v1 files return "39" (precedence over "30").
    CblFileSpec mismatchSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            16,
            0,
            0,
            pk,
            List.of());
    makeReadOnly(v2Compacted);
    try {
      assertEquals(
          "39",
          new CblFile(ctx, mismatchSpec, new byte[16])
              .open(CblOpenMode.IO, v2Compacted.toString(), false));
    } finally {
      restoreWritable(v2Compacted);
    }

    Path v2CorruptRo = tempDir.resolve("ro-v2-corrupt.idx");
    writeV2File(
        v2CorruptRo,
        spec,
        out -> writeInsertFrame(out, 0, 1L, "0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1)));
    makeReadOnly(v2CorruptRo);
    try {
      assertEquals(
          "39", new CblFile(ctx, spec, buf).open(CblOpenMode.IO, v2CorruptRo.toString(), false));
    } finally {
      restoreWritable(v2CorruptRo);
    }

    Path v1CorruptRo = tempDir.resolve("ro-v1-corrupt.idx");
    try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(v1CorruptRo))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(1);
      out.writeInt(1);
      out.writeInt(10);
      out.write("SHORT".getBytes(StandardCharsets.ISO_8859_1));
    }
    makeReadOnly(v1CorruptRo);
    try {
      assertEquals(
          "39", new CblFile(ctx, spec, buf).open(CblOpenMode.IO, v1CorruptRo.toString(), false));
    } finally {
      restoreWritable(v1CorruptRo);
    }
  }

  @Test
  void corruptedIndexedV2JournalValidationAndOverflowGuards() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec.KeySpec dept = new CblFileSpec.KeySpec("DEPT", 4, 2, true);
    CblFileSpec.KeySpec code = new CblFileSpec.KeySpec("CODE", 6, 4, false);

    CblFileSpec fixedSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            16,
            0,
            0,
            pk,
            List.of(dept, code));
    CblFileSpec varSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            20,
            6,
            16,
            pk,
            List.of(dept, code));

    byte[] rec1 = "0100D1C001ALPHA ".getBytes(StandardCharsets.ISO_8859_1);
    byte[] rec2 = "0200D2C002BETA  ".getBytes(StandardCharsets.ISO_8859_1);
    byte[] recDupPk = "0100D3C003GAMMA ".getBytes(StandardCharsets.ISO_8859_1);
    byte[] recDupUniqueAlt = "0300D3C001DELTA ".getBytes(StandardCharsets.ISO_8859_1);

    // Unknown opcode and truncated frame -> "39".
    assertCorruptV2(fixedSpec, "unknown-op.idx", out -> out.writeByte(99));
    assertCorruptV2(
        fixedSpec,
        "truncated.idx",
        out -> {
          out.writeByte(2); // OP_INSERT
          out.writeInt(1);
          out.writeLong(1L);
          out.writeInt(16);
          out.write(rec1, 0, 8);
        });

    // OP_SNAPSHOT validation: len bounds, id, seq, dup id, dup PK, unique alt collision.
    assertCorruptV2(
        fixedSpec,
        "snap-neg-len.idx",
        out -> writeSnapshotFrameRaw(out, 1, new long[] {1L, 1L}, -1, new byte[0]));
    assertCorruptV2(
        fixedSpec,
        "snap-zero-len-fixed.idx",
        out -> writeSnapshotFrameRaw(out, 1, new long[] {1L, 1L}, 0, new byte[0]));
    assertCorruptV2(
        fixedSpec,
        "snap-short-fixed.idx",
        out ->
            writeSnapshotFrameRaw(
                out,
                1,
                new long[] {1L, 1L},
                12,
                "0100D1C001AB".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        varSpec,
        "snap-var-under-min.idx",
        out ->
            writeSnapshotFrameRaw(
                out, 1, new long[] {1L, 1L}, 4, "0100".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        varSpec,
        "snap-var-over-max.idx",
        out ->
            writeSnapshotFrameRaw(
                out,
                1,
                new long[] {1L, 1L},
                17,
                "0100D1C001ALPHAAA".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        fixedSpec,
        "snap-id-zero.idx",
        out -> writeSnapshotFrame(out, 0, new long[] {1L, 1L}, rec1));
    assertCorruptV2(
        fixedSpec,
        "snap-id-neg.idx",
        out -> writeSnapshotFrame(out, -1, new long[] {1L, 1L}, rec1));
    assertCorruptV2(
        fixedSpec,
        "snap-id-max.idx",
        out -> writeSnapshotFrame(out, Integer.MAX_VALUE, new long[] {1L, 1L}, rec1));
    assertCorruptV2(
        fixedSpec,
        "snap-seq-neg.idx",
        out -> writeSnapshotFrame(out, 1, new long[] {1L, -1L}, rec1));
    assertCorruptV2(
        fixedSpec,
        "snap-seq-max.idx",
        out -> writeSnapshotFrame(out, 1, new long[] {Long.MAX_VALUE, 1L}, rec1));
    assertCorruptV2(
        fixedSpec,
        "snap-dup-id.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeSnapshotFrame(out, 1, new long[] {2L, 2L}, rec2);
        });
    assertCorruptV2(
        fixedSpec,
        "snap-dup-pk.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeSnapshotFrame(out, 2, new long[] {2L, 2L}, recDupPk);
        });
    assertCorruptV2(
        fixedSpec,
        "snap-dup-unique-alt.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeSnapshotFrame(out, 2, new long[] {2L, 2L}, recDupUniqueAlt);
        });

    // OP_INSERT validation.
    assertCorruptV2(
        fixedSpec,
        "ins-short-fixed.idx",
        out ->
            writeInsertFrameRaw(
                out, 1, 1L, 12, "0100D1C001AB".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        varSpec,
        "ins-var-under-min.idx",
        out -> writeInsertFrameRaw(out, 1, 1L, 4, "0100".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        varSpec,
        "ins-var-over-max.idx",
        out ->
            writeInsertFrameRaw(
                out, 1, 1L, 17, "0100D1C001ALPHAAA".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(fixedSpec, "ins-id-zero.idx", out -> writeInsertFrame(out, 0, 1L, rec1));
    assertCorruptV2(fixedSpec, "ins-id-neg.idx", out -> writeInsertFrame(out, -1, 1L, rec1));
    assertCorruptV2(
        fixedSpec, "ins-id-max.idx", out -> writeInsertFrame(out, Integer.MAX_VALUE, 1L, rec1));
    assertCorruptV2(fixedSpec, "ins-seq-neg.idx", out -> writeInsertFrame(out, 1, -1L, rec1));
    assertCorruptV2(
        fixedSpec, "ins-seq-max.idx", out -> writeInsertFrame(out, 1, Long.MAX_VALUE, rec1));
    assertCorruptV2(
        fixedSpec,
        "ins-dup-id.idx",
        out -> {
          writeInsertFrame(out, 1, 1L, rec1);
          writeInsertFrame(out, 1, 2L, rec2);
        });
    assertCorruptV2(
        fixedSpec,
        "ins-dup-pk.idx",
        out -> {
          writeInsertFrame(out, 1, 1L, rec1);
          writeInsertFrame(out, 2, 2L, recDupPk);
        });
    assertCorruptV2(
        fixedSpec,
        "ins-dup-unique-alt.idx",
        out -> {
          writeInsertFrame(out, 1, 1L, rec1);
          writeInsertFrame(out, 2, 2L, recDupUniqueAlt);
        });

    // OP_REWRITE validation.
    assertCorruptV2(
        fixedSpec,
        "rew-short-fixed.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeRewriteFrameRaw(
              out, 1, 0L, 12, "0100D1C001AB".getBytes(StandardCharsets.ISO_8859_1));
        });
    assertCorruptV2(
        varSpec,
        "rew-var-over-max.idx",
        out -> {
          writeSnapshotFrame(
              out, 1, new long[] {1L, 1L}, "0100D1C001AB".getBytes(StandardCharsets.ISO_8859_1));
          writeRewriteFrameRaw(
              out, 1, 0L, 17, "0100D1C001ALPHAAA".getBytes(StandardCharsets.ISO_8859_1));
        });
    assertCorruptV2(fixedSpec, "rew-id-zero.idx", out -> writeRewriteFrame(out, 0, 0L, rec1));
    assertCorruptV2(
        fixedSpec, "rew-id-max.idx", out -> writeRewriteFrame(out, Integer.MAX_VALUE, 0L, rec1));
    assertCorruptV2(
        fixedSpec,
        "rew-seq-neg.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeRewriteFrame(out, 1, -1L, rec1);
        });
    assertCorruptV2(
        fixedSpec,
        "rew-seq-max.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeRewriteFrame(out, 1, Long.MAX_VALUE, rec1);
        });
    assertCorruptV2(fixedSpec, "rew-missing-id.idx", out -> writeRewriteFrame(out, 99, 0L, rec1));
    assertCorruptV2(
        fixedSpec,
        "rew-dup-pk.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeSnapshotFrame(out, 2, new long[] {2L, 2L}, rec2);
          writeRewriteFrame(out, 2, 3L, "0100D9C009COLLID".getBytes(StandardCharsets.ISO_8859_1));
        });
    assertCorruptV2(
        fixedSpec,
        "rew-dup-unique-alt.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeSnapshotFrame(out, 2, new long[] {2L, 2L}, rec2);
          writeRewriteFrame(out, 2, 3L, "0200D2C001COLLID".getBytes(StandardCharsets.ISO_8859_1));
        });

    // OP_DELETE validation.
    assertCorruptV2(fixedSpec, "del-id-zero.idx", out -> writeDeleteFrame(out, 0));
    assertCorruptV2(fixedSpec, "del-id-neg.idx", out -> writeDeleteFrame(out, -1));
    assertCorruptV2(fixedSpec, "del-id-max.idx", out -> writeDeleteFrame(out, Integer.MAX_VALUE));
    assertCorruptV2(fixedSpec, "del-missing-id.idx", out -> writeDeleteFrame(out, 1));
    assertCorruptV2(
        fixedSpec,
        "del-twice.idx",
        out -> {
          writeSnapshotFrame(out, 1, new long[] {1L, 1L}, rec1);
          writeDeleteFrame(out, 1);
          writeDeleteFrame(out, 1);
        });

    // seq == 0L MUST remain valid in both OP_SNAPSHOT and !anyAltChanged OP_REWRITE.
    Path validZeroSeq = tempDir.resolve("valid-zero-seq.idx");
    byte[] rec1UpdatedSameAlt = "0100D1C001ALPH2 ".getBytes(StandardCharsets.ISO_8859_1);
    writeV2File(
        validZeroSeq,
        fixedSpec,
        out -> {
          writeSnapshotFrame(out, 1, new long[] {0L, 0L}, rec1);
          writeRewriteFrame(out, 1, 0L, rec1UpdatedSameAlt);
        });
    byte[] buf = new byte[16];
    CblFile zeroSeqFile = new CblFile(ctx, fixedSpec, buf);
    assertEquals("00", zeroSeqFile.open(CblOpenMode.IO, validZeroSeq.toString(), false));
    assertEquals("00", zeroSeqFile.read());
    assertEquals("0100D1C001ALPH2 ", CblCodec.getAlpha(buf, 0, 16));
    assertEquals("00", zeroSeqFile.close());

    // Overflow guard on write() / alt-changing rewrite() at Integer.MAX_VALUE - 1 / Long.MAX_VALUE
    // - 1.
    Path maxIdFile = tempDir.resolve("max-id-boundary.idx");
    writeV2File(
        maxIdFile,
        fixedSpec,
        out -> writeSnapshotFrame(out, Integer.MAX_VALUE - 1, new long[] {1L, 1L}, rec1));
    CblFile maxIdHandle = new CblFile(ctx, fixedSpec, buf);
    assertEquals("00", maxIdHandle.open(CblOpenMode.IO, maxIdFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0200D2C002BETA  ");
    assertEquals("30", maxIdHandle.write(16));
    assertEquals("00", maxIdHandle.close());

    Path maxSeqFile = tempDir.resolve("max-seq-boundary.idx");
    writeV2File(
        maxSeqFile,
        fixedSpec,
        out -> writeSnapshotFrame(out, 1, new long[] {Long.MAX_VALUE - 1L, 1L}, rec1));
    CblFile maxSeqHandle = new CblFile(ctx, fixedSpec, buf);
    assertEquals("00", maxSeqHandle.open(CblOpenMode.IO, maxSeqFile.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0200D2C002BETA  ");
    assertEquals("30", maxSeqHandle.write(16));
    CblCodec.putAlpha(buf, 0, 16, "0100D9C001ALPHA ");
    assertEquals("30", maxSeqHandle.rewrite(16));
    CblCodec.putAlpha(buf, 0, 16, "0100D1C001ALPH3 ");
    assertEquals("00", maxSeqHandle.rewrite(16));
    assertEquals("00", maxSeqHandle.close());
  }

  @Test
  void indexedUnreadableFileReturns30WhileTruncatedReturns39() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec spec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of());
    byte[] buf = new byte[10];

    Path unreadable = tempDir.resolve("unreadable-v2.idx");
    CblFile writer = new CblFile(ctx, spec, buf);
    assertEquals("00", writer.open(CblOpenMode.OUTPUT, unreadable.toString(), false));
    CblCodec.putAlpha(buf, 0, 10, "0001ALPHA ");
    assertEquals("00", writer.write(10));
    assertEquals("00", writer.close());

    try {
      try {
        Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"));
      } catch (UnsupportedOperationException ignored) {
        assertTrue(unreadable.toFile().setReadable(false, false));
      }
      Assumptions.assumeFalse(Files.isReadable(unreadable));
      assertEquals(
          "30", new CblFile(ctx, spec, buf).open(CblOpenMode.INPUT, unreadable.toString(), false));
      assertEquals(
          "30", new CblFile(ctx, spec, buf).open(CblOpenMode.IO, unreadable.toString(), false));
    } finally {
      unreadable.toFile().setReadable(true, false);
      restoreWritable(unreadable);
    }

    Path truncatedHeader = tempDir.resolve("truncated-header.idx");
    Files.write(truncatedHeader, new byte[] {0x43, 0x42, 0x4C, 0x49});
    assertEquals(
        "39",
        new CblFile(ctx, spec, buf).open(CblOpenMode.INPUT, truncatedHeader.toString(), false));
    assertEquals(
        "39", new CblFile(ctx, spec, buf).open(CblOpenMode.IO, truncatedHeader.toString(), false));

    Path truncatedJournal = tempDir.resolve("truncated-v2-frame.idx");
    writeV2File(
        truncatedJournal,
        spec,
        out -> {
          writeInsertFrame(out, 1, 1L, "0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1));
          out.writeByte(2); // OP_INSERT
          out.writeInt(2);
        });
    byte[] before = Files.readAllBytes(truncatedJournal);
    for (CblOpenMode mode : List.of(CblOpenMode.INPUT, CblOpenMode.IO)) {
      assertEquals(
          "39", new CblFile(ctx, spec, buf).open(mode, truncatedJournal.toString(), false));
      assertArrayEquals(before, Files.readAllBytes(truncatedJournal));
    }
  }

  @Test
  void requiredIndexedIoMissingTargetDoesNotCreateSidecar() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec spec = indexedProcessSpec();
    LocalFileBackend backend = new LocalFileBackend();
    Path missingParent = tempDir.resolve("missing-parent");
    assertEquals(
        "35",
        backend
            .open(spec, CblOpenMode.IO, missingParent.resolve("new.idx").toString(), ctx)
            .status());
    assertFalse(Files.exists(missingParent));
    assertEquals(
        "35",
        backend.open(spec, CblOpenMode.IO, tempDir.resolve("new.idx").toString(), ctx).status());
    try (var entries = Files.list(tempDir)) {
      assertEquals(0, entries.count());
    }
  }

  @Test
  void indexedInputWorksWithoutJavaManagement() throws Exception {
    Path path = tempDir.resolve("base-only.idx");
    try (var out = new DataOutputStream(Files.newOutputStream(path))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(1);
      out.writeInt(1);
      out.writeInt(10);
      out.writeBytes("0001ALPHA ");
    }
    byte[] original = Files.readAllBytes(path);
    assertEquals(
        "00\n00\n0001ALPHA \n00\n30\n30",
        runIndexedProcess(path, IndexedBaseOnlyProcess.class, "--limit-modules", "java.base"));
    assertArrayEquals(original, Files.readAllBytes(path));
    assertFalse(Files.exists(tempDir.resolve("base-only.idx.cbli.lock")));
  }

  @Test
  void indexedReaderCloseDoesNotReleaseWriterLockAcrossProcesses() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec spec = indexedProcessSpec();
    Path path = tempDir.resolve("process.idx");
    byte[] buf = "0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1);
    CblFile writer = new CblFile(ctx, spec, buf);
    assertEquals("00", writer.open(CblOpenMode.OUTPUT, path.toString(), false));
    try {
      assertEquals("00", writer.write(10));
      assertIndexedRecord(ctx, spec, path, "0001", "0001ALPHA ");
      Path lock = tempDir.resolve("process.idx.cbli.lock");
      CblFile reader = new CblFile(ctx, spec, new byte[10]);
      assertEquals("30", reader.open(CblOpenMode.INPUT, lock.toString(), false));
      Path alias = tempDir.resolve("lock-alias.idx");
      try {
        Files.createSymbolicLink(alias, lock.getFileName());
      } catch (IOException | UnsupportedOperationException ignored) {
        // Symlinks may not be available on the test filesystem.
      }
      if (Files.isSymbolicLink(alias)) {
        assertEquals("30", reader.open(CblOpenMode.INPUT, alias.toString(), false));
      }
      assertEquals("30", runIndexedWriterProcess(path));
    } finally {
      assertEquals("00", writer.close());
    }

    assertEquals("00\n00", runIndexedWriterProcess(path));
    // The child exits without CLOSE; its successful write must be in the uncompacted journal.
    assertIndexedRecord(ctx, spec, path, "0001", "0001ALPHA ");
    assertIndexedRecord(ctx, spec, path, "0002", "0002BRAVO ");
  }

  @Test
  void indexedWriterRejectionInIsolatedLoaderDoesNotReleaseProcessLock() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec spec = indexedProcessSpec();
    Path path = tempDir.resolve("isolated-writer.idx");
    byte[] buf = "0001ALPHA ".getBytes(StandardCharsets.ISO_8859_1);
    URL[] classpath = {
      IndexedWriterProcess.class.getProtectionDomain().getCodeSource().getLocation(),
      LocalFileBackend.class.getProtectionDomain().getCodeSource().getLocation()
    };
    try (var loader = new URLClassLoader(classpath, ClassLoader.getPlatformClassLoader())) {
      assertSame(loader, loader.loadClass(LocalFileBackend.class.getName()).getClassLoader());
      var openAndClose =
          loader
              .loadClass(IndexedWriterProcess.class.getName())
              .getMethod("openAndClose", String.class);
      CblFile writer = new CblFile(ctx, spec, buf);
      assertEquals("00", writer.open(CblOpenMode.OUTPUT, path.toString(), false));
      try {
        assertEquals("00", writer.write(10));
        assertEquals("30", openAndClose.invoke(null, path.toString()));
        assertEquals("30", runIndexedWriterProcess(path));
      } finally {
        assertEquals("00", writer.close());
      }
      assertEquals("00", openAndClose.invoke(null, path.toString()));
      assertEquals("00\n00", runIndexedWriterProcess(path));
    }
  }

  private static CblFileSpec indexedProcessSpec() {
    return new CblFileSpec(
        CblFileSpec.Organization.INDEXED,
        CblFileSpec.AccessMode.DYNAMIC,
        false,
        10,
        0,
        0,
        new CblFileSpec.KeySpec("ID", 0, 4, false),
        List.of());
  }

  private static String runIndexedWriterProcess(Path path) throws Exception {
    return runIndexedProcess(path, IndexedWriterProcess.class);
  }

  private static String runIndexedProcess(Path path, Class<?> probe, String... javaOptions)
      throws Exception {
    String classpath =
        Path.of(probe.getProtectionDomain().getCodeSource().getLocation().toURI())
            + File.pathSeparator
            + Path.of(
                LocalFileBackend.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.addAll(List.of(javaOptions));
    command.addAll(List.of("-cp", classpath, probe.getName(), path.toString()));
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    try {
      assertTrue(process.waitFor(15, TimeUnit.SECONDS), "Indexed child JVM timed out");
      String output =
          new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
              .strip()
              .replace(System.lineSeparator(), "\n");
      assertEquals(0, process.exitValue(), output);
      return output;
    } finally {
      process.destroyForcibly();
    }
  }

  public static class IndexedBaseOnlyProcess {
    public static void main(String[] args) {
      LocalFileBackend backend = new LocalFileBackend();
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblFileSpec spec = indexedProcessSpec();
      byte[] buf = new byte[spec.recordLength()];
      CblFileBackend.OpenResult result = backend.open(spec, CblOpenMode.INPUT, args[0], ctx);
      System.out.println(result.status());
      if (result.handle() != null) {
        System.out.println(result.handle().read(buf));
        System.out.println(new String(buf, StandardCharsets.ISO_8859_1));
        System.out.println(result.handle().close());
      }
      System.out.println(backend.open(spec, CblOpenMode.IO, args[0], ctx).status());
      System.out.println(backend.open(spec, CblOpenMode.OUTPUT, args[0], ctx).status());
    }
  }

  public static class IndexedWriterProcess {
    public static void main(String[] args) {
      byte[] buf = "0002BRAVO ".getBytes(StandardCharsets.ISO_8859_1);
      CblFileBackend.OpenResult result = open(args[0]);
      System.out.println(result.status());
      if ("00".equals(result.status())) {
        System.out.println(result.handle().write(buf, buf.length, -1, -1));
      }
    }

    public static String openAndClose(String path) {
      CblFileBackend.OpenResult result = open(path);
      return result.handle() == null ? result.status() : result.handle().close();
    }

    private static CblFileBackend.OpenResult open(String path) {
      return new LocalFileBackend()
          .open(indexedProcessSpec(), CblOpenMode.IO, path, CblRuntimeContext.builder().build());
    }
  }

  @Test
  void variableLengthIndexedMaxGreaterThanRecordLengthReopensAndRejectsOutOfRange()
      throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec varSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            6,
            16,
            pk,
            List.of());

    Path file = tempDir.resolve("var-max-gt-reclen.idx");
    byte[] ioBuf = new byte[16];
    CblFile writer = new CblFile(ctx, varSpec, ioBuf);
    assertEquals("00", writer.open(CblOpenMode.OUTPUT, file.toString(), false));
    CblCodec.putAlpha(ioBuf, 0, 14, "0001LONGREC14X");
    assertEquals("00", writer.write(14));
    assertEquals("00", writer.close());

    byte[] readBuf = new byte[16];
    CblFile inputReader = new CblFile(ctx, varSpec, readBuf);
    assertEquals("00", inputReader.open(CblOpenMode.INPUT, file.toString(), false));
    assertEquals("00", inputReader.read());
    assertEquals(14, inputReader.lastReadLength());
    assertEquals("0001LONGREC14X  ", CblCodec.getAlpha(readBuf, 0, 16));
    assertEquals("00", inputReader.close());

    CblFile ioReader = new CblFile(ctx, varSpec, readBuf);
    assertEquals("00", ioReader.open(CblOpenMode.IO, file.toString(), false));
    assertEquals("00", ioReader.read());
    assertEquals(14, ioReader.lastReadLength());
    assertEquals("00", ioReader.close());

    assertCorruptV2(
        varSpec,
        "var-max-gt-reclen-over-max.idx",
        out ->
            writeInsertFrameRaw(
                out, 1, 1L, 17, "0001TOOLONG17BYTE".getBytes(StandardCharsets.ISO_8859_1)));
    assertCorruptV2(
        varSpec,
        "var-max-gt-reclen-under-min.idx",
        out -> writeInsertFrameRaw(out, 1, 1L, 5, "0001A".getBytes(StandardCharsets.ISO_8859_1)));
  }

  private interface FrameWriter {
    void write(DataOutputStream out) throws IOException;
  }

  private void assertCorruptV2(CblFileSpec spec, String fileName, FrameWriter frameWriter)
      throws IOException {
    Path file = tempDir.resolve(fileName);
    writeV2File(file, spec, frameWriter);
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    byte[] buf = new byte[spec.recordLength()];
    assertEquals("39", new CblFile(ctx, spec, buf).open(CblOpenMode.INPUT, file.toString(), false));
    assertEquals("39", new CblFile(ctx, spec, buf).open(CblOpenMode.IO, file.toString(), false));
  }

  private static void writeV2File(Path path, CblFileSpec spec, FrameWriter frameWriter)
      throws IOException {
    try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(path))) {
      out.writeInt(LocalFileBackend.INDEXED_MAGIC);
      out.writeInt(LocalFileBackend.INDEXED_FORMAT_VERSION);
      out.writeInt(spec.recordLength());
      out.writeBoolean(spec.isVariableLength());
      out.writeInt(spec.minRecordLength());
      out.writeInt(spec.maxRecordLength());
      out.writeInt(spec.primaryKey().byteOffset());
      out.writeInt(spec.primaryKey().byteLength());
      out.writeInt(spec.alternateKeys().size());
      for (CblFileSpec.KeySpec alt : spec.alternateKeys()) {
        out.writeInt(alt.byteOffset());
        out.writeInt(alt.byteLength());
        out.writeBoolean(alt.withDuplicates());
      }
      frameWriter.write(out);
    }
  }

  private static void writeSnapshotFrame(DataOutputStream out, int id, long[] seqs, byte[] rec)
      throws IOException {
    writeSnapshotFrameRaw(out, id, seqs, rec.length, rec);
  }

  private static void writeSnapshotFrameRaw(
      DataOutputStream out, int id, long[] seqs, int len, byte[] rec) throws IOException {
    out.writeByte(1);
    out.writeInt(id);
    for (long seq : seqs) {
      out.writeLong(seq);
    }
    out.writeInt(len);
    out.write(rec);
  }

  private static void writeInsertFrame(DataOutputStream out, int id, long seq, byte[] rec)
      throws IOException {
    writeInsertFrameRaw(out, id, seq, rec.length, rec);
  }

  private static void writeInsertFrameRaw(
      DataOutputStream out, int id, long seq, int len, byte[] rec) throws IOException {
    out.writeByte(2);
    out.writeInt(id);
    out.writeLong(seq);
    out.writeInt(len);
    out.write(rec);
  }

  private static void writeRewriteFrame(DataOutputStream out, int id, long seq, byte[] rec)
      throws IOException {
    writeRewriteFrameRaw(out, id, seq, rec.length, rec);
  }

  private static void writeRewriteFrameRaw(
      DataOutputStream out, int id, long seq, int len, byte[] rec) throws IOException {
    out.writeByte(3);
    out.writeInt(id);
    out.writeLong(seq);
    out.writeInt(len);
    out.write(rec);
  }

  private static void writeDeleteFrame(DataOutputStream out, int id) throws IOException {
    out.writeByte(4);
    out.writeInt(id);
  }

  private static void makeReadOnly(Path path) throws IOException {
    try {
      Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("r--r--r--"));
    } catch (UnsupportedOperationException ignored) {
      assertTrue(path.toFile().setReadOnly());
    }
    Assumptions.assumeFalse(Files.isWritable(path));
  }

  private static void restoreWritable(Path path) {
    try {
      Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r--r--"));
    } catch (UnsupportedOperationException | IOException ignored) {
      path.toFile().setWritable(true, false);
    }
  }

  @Test
  void phase3ReviewIoRegressionsLineSeqPageSeqPartialRelCorruptAndIndexedLock() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. LINE SEQUENTIAL: reads \f-delimited page records and enforces record length bounds ("44").
    Path lsFile = tempDir.resolve("page-delim.txt");
    Files.writeString(lsFile, "PAGE1\fPAGE2\n\fPAGE3\n", StandardCharsets.ISO_8859_1);
    CblFileSpec lsSpec = CblFileSpec.lineSequential(6);
    byte[] lsBuf = new byte[6];
    CblFile ls = new CblFile(ctx, lsSpec, lsBuf);
    assertEquals("00", ls.open(CblOpenMode.INPUT, lsFile.toString(), false));
    assertEquals("00", ls.read());
    assertEquals("PAGE1 ", CblCodec.getAlpha(lsBuf, 0, 6));
    assertEquals("00", ls.read());
    assertEquals("PAGE2 ", CblCodec.getAlpha(lsBuf, 0, 6));
    assertEquals("00", ls.read());
    assertEquals("PAGE3 ", CblCodec.getAlpha(lsBuf, 0, 6));
    assertEquals("10", ls.read());
    assertEquals("00", ls.close());

    Path lsOut = tempDir.resolve("ls-bounds.txt");
    CblFile lsWriter = new CblFile(ctx, lsSpec, lsBuf);
    assertEquals("00", lsWriter.open(CblOpenMode.OUTPUT, lsOut.toString(), false));
    assertEquals("44", lsWriter.write(7));
    assertEquals("44", lsWriter.write(-1));
    assertEquals("00", lsWriter.close());

    // 2. SEQUENTIAL fixed-length truncated trailing partial record returns "04" then EOF "10".
    Path seqPartial = tempDir.resolve("partial.seq");
    Files.writeString(seqPartial, "123456AB", StandardCharsets.ISO_8859_1);
    byte[] seqBuf = new byte[6];
    CblFile seq = new CblFile(ctx, CblFileSpec.sequential(6), seqBuf);
    assertEquals("00", seq.open(CblOpenMode.INPUT, seqPartial.toString(), false));
    assertEquals("00", seq.read());
    assertEquals("123456", CblCodec.getAlpha(seqBuf, 0, 6));
    assertEquals("04", seq.read());
    assertEquals("AB    ", CblCodec.getAlpha(seqBuf, 0, 6));
    assertEquals("10", seq.read());
    assertEquals("00", seq.close());

    // 3. RELATIVE corrupt slot actualLen > slotLen after OPEN is a permanent I/O error.
    Path relCorrupt = tempDir.resolve("corrupt-slot.rel");
    CblFileSpec relSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            4,
            0,
            0,
            null,
            List.of());
    byte[] relBuf = new byte[4];
    CblFile relWriter = new CblFile(ctx, relSpec, relBuf);
    assertEquals("00", relWriter.open(CblOpenMode.OUTPUT, relCorrupt.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 4, "ABCD");
    assertEquals("00", relWriter.writeRelative(4, 1L));
    assertEquals("00", relWriter.close());
    byte[] rawRel = Files.readAllBytes(relCorrupt);
    // Corrupt slot 1 actualLen (bytes 17..20 after 16-byte header + 1-byte occupied flag) to 99.
    rawRel[17] = 0;
    rawRel[18] = 0;
    rawRel[19] = 0;
    rawRel[20] = 99;
    Files.write(relCorrupt, rawRel);
    CblFile relReader = new CblFile(ctx, relSpec, relBuf);
    assertEquals("00", relReader.open(CblOpenMode.INPUT, relCorrupt.toString(), false));
    assertEquals("30", relReader.readRelative(1L));
    Files.write(relCorrupt, java.util.Arrays.copyOf(rawRel, rawRel.length - 1));
    assertEquals("30", relReader.read());
    assertEquals("00", relReader.close());

    // 4. INDEXED concurrent writer lock returns "30", and alt-changing OP_REWRITE with seq==0 is
    //    rejected as "39".
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec.KeySpec alt = new CblFileSpec.KeySpec("GRP", 4, 2, true);
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            pk,
            List.of(alt));
    Path idxLocked = tempDir.resolve("locked.idx");
    byte[] idxBuf1 = new byte[8];
    byte[] idxBuf2 = new byte[8];
    CblFile w1 = new CblFile(ctx, idxSpec, idxBuf1);
    CblFile w2 = new CblFile(ctx, idxSpec, idxBuf2);
    assertEquals("00", w1.open(CblOpenMode.OUTPUT, idxLocked.toString(), false));
    assertEquals("30", w2.open(CblOpenMode.IO, idxLocked.toString(), false));
    assertEquals("00", w1.close());
    assertEquals("00", w2.open(CblOpenMode.IO, idxLocked.toString(), false));
    assertEquals("00", w2.close());

    assertCorruptV2(
        idxSpec,
        "alt-rewrite-zero-seq.idx",
        out -> {
          writeSnapshotFrame(
              out, 1, new long[] {1L}, "0001AA  ".getBytes(StandardCharsets.ISO_8859_1));
          writeRewriteFrame(out, 1, 0L, "0001BB  ".getBytes(StandardCharsets.ISO_8859_1));
        });
  }

  @Test
  void lineSequentialAdvancingTransitionMatrixAndOptionalEmptyReadPrevious() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    record AdvOp(String name, CblAdvancing adv, int lines) {}
    List<AdvOp> ops =
        List.of(
            new AdvOp("NONE", CblAdvancing.NONE, 1),
            new AdvOp("BEFORE_0", CblAdvancing.BEFORE_LINES, 0),
            new AdvOp("BEFORE_1", CblAdvancing.BEFORE_LINES, 1),
            new AdvOp("BEFORE_2", CblAdvancing.BEFORE_LINES, 2),
            new AdvOp("BEFORE_PAGE", CblAdvancing.BEFORE_PAGE, 1),
            new AdvOp("AFTER_0", CblAdvancing.AFTER_LINES, 0),
            new AdvOp("AFTER_1", CblAdvancing.AFTER_LINES, 1),
            new AdvOp("AFTER_2", CblAdvancing.AFTER_LINES, 2),
            new AdvOp("AFTER_PAGE", CblAdvancing.AFTER_PAGE, 1));

    // Exhaustive 9x9 matrix of (op1 -> op2) LINE SEQUENTIAL advancing transitions.
    int caseIdx = 0;
    for (AdvOp op1 : ops) {
      for (AdvOp op2 : ops) {
        Path outPath = tempDir.resolve("adv-matrix-" + (caseIdx++) + ".txt");
        byte[] buf = new byte[10];
        CblFile f = new CblFile(ctx, CblFileSpec.lineSequential(10), buf);
        assertEquals("00", f.open(CblOpenMode.OUTPUT, outPath.toString(), false));
        CblCodec.putAlpha(buf, 0, 10, "R1");
        assertEquals("00", f.write(10, op1.adv(), op1.lines()));
        CblCodec.putAlpha(buf, 0, 10, "R2");
        assertEquals("00", f.write(10, op2.adv(), op2.lines()));
        assertEquals("00", f.close());

        String actual = Files.readString(outPath, StandardCharsets.ISO_8859_1);
        String expected =
            simulateLineSeqModel(List.of(op1.adv(), op2.adv()), List.of(op1.lines(), op2.lines()));
        assertEquals(
            expected, actual, () -> "Mismatch for transition " + op1.name() + " -> " + op2.name());
      }
    }

    // Legacy 4-arg CblFileHandle bridge preserves AFTER_LINES(0) via beforeAdv == -2.
    Path bridgePath = tempDir.resolve("adv-bridge-after0.txt");
    byte[] bBuf = new byte[8];
    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult openRes =
        backend.open(CblFileSpec.lineSequential(8), CblOpenMode.OUTPUT, bridgePath.toString(), ctx);
    assertEquals("00", openRes.status());
    CblFileHandle h = openRes.handle();
    CblCodec.putAlpha(bBuf, 0, 8, "LINE1");
    assertEquals("00", h.write(bBuf, 8, 0, 1));
    CblCodec.putAlpha(bBuf, 0, 8, "OVER");
    assertEquals("00", h.write(bBuf, 8, -2, 1));
    assertEquals("00", h.close());
    assertEquals("LINE1\rOVER\n", Files.readString(bridgePath, StandardCharsets.ISO_8859_1));

    // CblFileHandle default adapter passes (-2, 1) for AFTER_LINES(0) vs (0, 1) for AFTER_LINES(1).
    List<String> seenCalls = new java.util.ArrayList<>();
    CblFileHandle spyHandle =
        new CblFileHandle() {
          @Override
          public String read(byte[] buf) {
            return "10";
          }

          @Override
          public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
            seenCalls.add(beforeAdv + "," + afterAdv);
            return "00";
          }

          @Override
          public String rewrite(byte[] buf) {
            return "00";
          }

          @Override
          public String close() {
            return "00";
          }

          @Override
          public void closeQuietly() {}
        };
    spyHandle.write(bBuf, 8, CblAdvancing.AFTER_LINES, 0);
    spyHandle.write(bBuf, 8, CblAdvancing.AFTER_LINES, 1);
    spyHandle.write(bBuf, 8, CblAdvancing.AFTER_LINES, 2);
    assertEquals(List.of("-2,1", "0,1", "1,1"), seenCalls);

    // OptionalEmptyHandle.readPrevious returns "30" on SEQUENTIAL/LINE_SEQUENTIAL and "10"/"46" on
    // RELATIVE/INDEXED.
    Path missingSeq = tempDir.resolve("missing-opt-seq.dat");
    CblFile optSeq =
        new CblFile(
            ctx,
            new CblFileSpec(
                CblFileSpec.Organization.SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                true,
                8,
                0,
                0,
                null,
                List.of()),
            new byte[8]);
    assertEquals("05", optSeq.open(CblOpenMode.INPUT, missingSeq.toString(), false));
    assertEquals("30", optSeq.readPrevious());
    assertEquals("00", optSeq.close());

    Path missingLs = tempDir.resolve("missing-opt-ls.txt");
    CblFile optLs =
        new CblFile(
            ctx,
            new CblFileSpec(
                CblFileSpec.Organization.LINE_SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                true,
                8,
                0,
                0,
                null,
                List.of()),
            new byte[8]);
    assertEquals("05", optLs.open(CblOpenMode.INPUT, missingLs.toString(), false));
    assertEquals("30", optLs.readPrevious());
    assertEquals("00", optLs.close());

    Path missingRel = tempDir.resolve("missing-opt-rel.dat");
    CblFileSpec optRelSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            true,
            8,
            0,
            0,
            null,
            List.of());
    CblFile optRel = new CblFile(ctx, optRelSpec, new byte[8]);
    assertEquals("05", optRel.open(CblOpenMode.INPUT, missingRel.toString(), false));
    assertEquals("10", optRel.readPrevious());
    assertEquals("46", optRel.readPrevious());
    assertEquals("00", optRel.close());
  }

  private static String simulateLineSeqModel(List<CblAdvancing> advs, List<Integer> counts) {
    StringBuilder sb = new StringBuilder();
    // 0=START_OF_FILE, 1=AFTER_RECORD, 2=AT_NEW_LINE, 3=AFTER_CR
    int state = 0;
    for (int i = 0; i < advs.size(); i++) {
      String rec = "R" + (i + 1);
      CblAdvancing adv = advs.get(i);
      int n = Math.max(0, counts.get(i));
      switch (adv) {
        case NONE -> {
          if (state == 1) {
            sb.append('\n');
          }
          sb.append(rec);
          state = 1;
        }
        case BEFORE_PAGE -> {
          if (state == 1) {
            sb.append('\n');
          }
          sb.append(rec).append('\f');
          state = 2;
        }
        case BEFORE_LINES -> {
          if (state == 1) {
            sb.append('\n');
          }
          sb.append(rec);
          if (n == 0) {
            sb.append('\r');
            state = 3;
          } else {
            sb.append("\n".repeat(n));
            state = 2;
          }
        }
        case AFTER_PAGE -> {
          if (state == 1) {
            sb.append('\n');
          }
          sb.append('\f').append(rec);
          state = 1;
        }
        case AFTER_LINES -> {
          if (n == 0) {
            if (state == 1) {
              sb.append('\r');
            }
          } else {
            sb.append("\n".repeat(state == 0 ? n - 1 : n));
          }
          sb.append(rec);
          state = 1;
        }
      }
    }
    if (state == 1 || state == 3) {
      sb.append('\n');
    }
    return sb.toString();
  }

  @Test
  void indexedWriterLockPreventsTruncationAcrossSymlinksAndDirectNullGuardsWork() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of());

    Path realDir = Files.createDirectory(tempDir.resolve("real-idx"));
    Path targetPath = realDir.resolve("ksds.idx");
    Path accessPath = targetPath;
    try {
      Path symDir = Files.createSymbolicLink(tempDir.resolve("sym-idx"), realDir);
      accessPath = Files.createSymbolicLink(symDir.resolve("link.idx"), targetPath.getFileName());
    } catch (UnsupportedOperationException | IOException ignored) {
      // Fall back to direct path on platforms disallowing symlinks.
    }

    byte[] buf1 = new byte[10];
    CblFile w1 = new CblFile(ctx, idxSpec, buf1);
    assertEquals("00", w1.open(CblOpenMode.OUTPUT, accessPath.toString(), false));
    CblCodec.putAlpha(buf1, 0, 10, "0001ALPHA");
    assertEquals("00", w1.write(10));

    // Concurrent OPEN OUTPUT and OPEN I-O via both symlink and real path must fail "30" without
    // truncating w1's live file on disk.
    CblFile w2Sym = new CblFile(ctx, idxSpec, new byte[10]);
    assertEquals("30", w2Sym.open(CblOpenMode.OUTPUT, accessPath.toString(), false));
    CblFile w2Real = new CblFile(ctx, idxSpec, new byte[10]);
    assertEquals("30", w2Real.open(CblOpenMode.OUTPUT, targetPath.toString(), false));
    CblFile w2Io = new CblFile(ctx, idxSpec, new byte[10]);
    assertEquals("30", w2Io.open(CblOpenMode.IO, accessPath.toString(), false));

    // Verify w1's persisted journaled record is still intact on disk while w1 remains open.
    byte[] readBuf = new byte[10];
    CblFile reader = new CblFile(ctx, idxSpec, readBuf);
    assertEquals("00", reader.open(CblOpenMode.INPUT, targetPath.toString(), false));
    assertEquals("00", reader.read());
    assertEquals("0001ALPHA ", CblCodec.getAlpha(readBuf, 0, 10));
    assertEquals("00", reader.close());
    assertEquals("00", w1.close());

    // Direct CblFileHandle null-buffer guards return "30" instead of throwing NPE.
    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult directIo =
        backend.open(idxSpec, CblOpenMode.IO, targetPath.toString(), ctx);
    assertEquals("00", directIo.status());
    CblFileHandle directHandle = directIo.handle();
    try {
      assertEquals("30", directHandle.readByKey(null, null));
      assertEquals("30", directHandle.delete(null));
      assertEquals("30", directHandle.startIndexed(null, null, CblStartOp.EQUAL));
    } finally {
      assertEquals("00", directHandle.close());
    }
  }

  @Test
  void customTcclFileBackendClassLoaderIsNotRetainedByBackendCache() throws Exception {
    Path spiDir = Files.createDirectory(tempDir.resolve("tccl-spi"));
    Path srcFile = spiDir.resolve("EphemeralTestBackend.java");
    Files.writeString(
        srcFile,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class EphemeralTestBackend implements CblFileBackend {
          @Override
          public String name() {
            return "ephemeral-gc";
          }
          @Override
          public OpenResult open(
              CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblRuntimeContext ctx) {
            return OpenResult.error("30");
          }
        }
        """,
        StandardCharsets.UTF_8);
    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    org.junit.jupiter.api.Assertions.assertNotNull(compiler);
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            System.getProperty("java.class.path"),
            "-d",
            spiDir.toString(),
            srcFile.toString());
    assertEquals(0, rc);
    Path svcFile = spiDir.resolve("META-INF/services/dev.cblang.runtime.io.CblFileBackend");
    Files.createDirectories(svcFile.getParent());
    Files.writeString(svcFile, "EphemeralTestBackend\n", StandardCharsets.UTF_8);

    java.lang.ref.WeakReference<ClassLoader> loaderRef = loadAndResolveEphemeralBackend(spiDir);
    for (int i = 0; i < 20 && loaderRef.get() != null; i++) {
      System.gc();
      Thread.sleep(25L);
    }
    org.junit.jupiter.api.Assertions.assertNull(
        loaderRef.get(), "CblFile backend cache must not strongly retain custom TCCL");
  }

  @Test
  void auditRegressionsKeyBoundsAtomicV1UpgradeLineSeqPageAndNullGuards() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. KeySpec overflow guard and INDEXED key-within-record bounds ("44" on short write, "30" on
    // short buf).
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new CblFileSpec.KeySpec("K", Integer.MAX_VALUE, 4, false));

    Path idxPath = tempDir.resolve("key-bounds.idx");
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("ID", 0, 4, false);
    CblFileSpec.KeySpec alt = new CblFileSpec.KeySpec("ALT", 6, 4, false);
    CblFileSpec varIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            16,
            4,
            16,
            pk,
            List.of(alt));
    byte[] buf = new byte[16];
    CblFile idx = new CblFile(ctx, varIdxSpec, buf);
    assertEquals("00", idx.open(CblOpenMode.OUTPUT, idxPath.toString(), false));
    CblCodec.putAlpha(buf, 0, 16, "0001AB");
    assertEquals("44", idx.write(6));
    CblCodec.putAlpha(buf, 0, 16, "AB  XX1234      ");
    assertEquals("00", idx.write(12));
    assertEquals("00", idx.close());

    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult ioOpen =
        backend.open(varIdxSpec, CblOpenMode.IO, idxPath.toString(), ctx);
    assertEquals("00", ioOpen.status());
    CblFileHandle direct = ioOpen.handle();
    assertEquals("30", direct.delete(new byte[] {'A', 'B'}));
    assertEquals("30", direct.readByKey(new byte[] {'A', 'B'}, null));
    assertEquals("30", direct.startIndexed(new byte[] {'A', 'B'}, null, CblStartOp.EQUAL));
    assertEquals("30", direct.startIndexed(buf, null, null));
    CblCodec.putAlpha(buf, 0, 16, "AB  ");
    assertEquals("00", direct.readByKey(buf, null));
    assertEquals("00", direct.close());

    // 2. LINE SEQUENTIAL: empty AFTER ADVANCING PAGE record does not duplicate on READ; overlong
    // var-len -> "04".
    Path pageBlank = tempDir.resolve("blank-after-page.txt");
    byte[] lsBuf = new byte[10];
    CblFile lsOut = new CblFile(ctx, CblFileSpec.lineSequential(10), lsBuf);
    assertEquals("00", lsOut.open(CblOpenMode.OUTPUT, pageBlank.toString(), false));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC1");
    assertEquals("00", lsOut.write(10, CblAdvancing.NONE, 1));
    CblCodec.putAlpha(lsBuf, 0, 10, "          ");
    assertEquals("00", lsOut.write(10, CblAdvancing.AFTER_PAGE, 1));
    CblCodec.putAlpha(lsBuf, 0, 10, "REC3");
    assertEquals("00", lsOut.write(10, CblAdvancing.NONE, 1));
    assertEquals("00", lsOut.close());

    CblFile lsIn = new CblFile(ctx, CblFileSpec.lineSequential(10), lsBuf);
    assertEquals("00", lsIn.open(CblOpenMode.INPUT, pageBlank.toString(), false));
    assertEquals("00", lsIn.read());
    assertEquals("REC1      ", CblCodec.getAlpha(lsBuf, 0, 10));
    assertEquals("00", lsIn.read());
    assertEquals("          ", CblCodec.getAlpha(lsBuf, 0, 10));
    assertEquals("00", lsIn.read());
    assertEquals("REC3      ", CblCodec.getAlpha(lsBuf, 0, 10));
    assertEquals("10", lsIn.read());
    assertEquals("00", lsIn.close());

    Path overlongLs = tempDir.resolve("overlong-ls.txt");
    Files.writeString(overlongLs, "0123456789ABCDEF_EXTRA\n", StandardCharsets.ISO_8859_1);
    CblFileSpec varLsSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            16,
            4,
            16,
            null,
            List.of());
    CblFile lsVarIn = new CblFile(ctx, varLsSpec, new byte[16]);
    assertEquals("00", lsVarIn.open(CblOpenMode.INPUT, overlongLs.toString(), false));
    assertEquals("04", lsVarIn.read());
    assertEquals("00", lsVarIn.close());

    // 3. OptionalEmptyHandle & LocalRelativeHandle null guards without premature atEof mutation.
    CblFileSpec optRelSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            true,
            8,
            0,
            0,
            null,
            List.of());
    CblFileBackend.OpenResult optOpen =
        backend.open(optRelSpec, CblOpenMode.INPUT, tempDir.resolve("no-such.rel").toString(), ctx);
    assertEquals("05", optOpen.status());
    assertEquals("30", optOpen.handle().read(null));
    assertEquals("30", optOpen.handle().readRelative(null, 1L));
    assertEquals("30", optOpen.handle().startRelative(1L, null));
    assertEquals("10", optOpen.handle().read(new byte[8]));
    assertEquals("00", optOpen.handle().close());
  }

  private static java.lang.ref.WeakReference<ClassLoader> loadAndResolveEphemeralBackend(
      Path spiDir) throws Exception {
    ClassLoader prev = Thread.currentThread().getContextClassLoader();
    java.net.URLClassLoader child =
        new java.net.URLClassLoader(
            new java.net.URL[] {spiDir.toUri().toURL()}, CblFile.class.getClassLoader());
    try {
      Thread.currentThread().setContextClassLoader(child);
      CblFileBackend first = CblFile.resolveBackend("ephemeral-gc");
      assertEquals("ephemeral-gc", first.name());
      // Second lookup exercises cached ClassValue singleton without creating strong loader
      // retention.
      assertSame(first, CblFile.resolveBackend("ephemeral-gc"));
    } finally {
      Thread.currentThread().setContextClassLoader(prev);
      child.close();
    }
    return new java.lang.ref.WeakReference<>(child);
  }

  @Test
  void stabilizationIoRegressionsFileSpecStateHygieneSymlinkAndMalformedOpen() throws Exception {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. CblFileSpec bounds and case-insensitive key uniqueness validation.
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                false,
                0,
                0,
                0,
                null,
                List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                false,
                10,
                -1,
                10,
                null,
                List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                false,
                10,
                8,
                4,
                null,
                List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.SEQUENTIAL,
                CblFileSpec.AccessMode.SEQUENTIAL,
                false,
                10,
                4,
                0,
                null,
                List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.INDEXED,
                CblFileSpec.AccessMode.DYNAMIC,
                false,
                10,
                0,
                0,
                pk,
                List.of(new CblFileSpec.KeySpec("rec-id", 4, 2, false))));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CblFileSpec(
                CblFileSpec.Organization.INDEXED,
                CblFileSpec.AccessMode.DYNAMIC,
                false,
                10,
                0,
                0,
                pk,
                List.of(
                    new CblFileSpec.KeySpec("ALT-A", 4, 2, false),
                    new CblFileSpec.KeySpec(" alt-a ", 6, 2, false))));

    // 2. LocalFileBackend.openIndexed releases the writer reservation if open fails mid-open.
    Path failedIdx = tempDir.resolve("mid-open-fail.idx");
    Files.writeString(failedIdx, "NOT-A-VALID-INDEXED-FILE", StandardCharsets.ISO_8859_1);
    CblFileSpec dynIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of());
    byte[] idxBuf = new byte[10];
    assertEquals(
        "39",
        new CblFile(ctx, dynIdxSpec, idxBuf).open(CblOpenMode.IO, failedIdx.toString(), false));
    CblFile recoveredOut = new CblFile(ctx, dynIdxSpec, idxBuf);
    assertEquals("00", recoveredOut.open(CblOpenMode.OUTPUT, failedIdx.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 10, "0001ALPHA ");
    assertEquals("00", recoveredOut.write(10));
    assertEquals("00", recoveredOut.close());

    // 3. LocalLineSequentialHandle: read() caps width by maxAllowed, close() closes FD on error.
    Path lsCapPath = tempDir.resolve("ls-cap.txt");
    Files.writeString(lsCapPath, "ABCDEFGH\n", StandardCharsets.ISO_8859_1);
    byte[] wideBuf = new byte[10];
    Arrays.fill(wideBuf, (byte) 'Z');
    CblFileSpec varLsSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            2,
            6,
            null,
            List.of());
    CblFile varLs = new CblFile(ctx, varLsSpec, wideBuf);
    assertEquals("00", varLs.open(CblOpenMode.INPUT, lsCapPath.toString(), false));
    assertEquals("04", varLs.read());
    assertEquals(6, varLs.lastReadLength());
    assertEquals("ABCDEFZZZZ", CblCodec.getAlpha(wideBuf, 0, 10));
    assertEquals("00", varLs.close());

    Arrays.fill(wideBuf, (byte) 'Z');
    CblFile fixedLs = new CblFile(ctx, CblFileSpec.lineSequential(6), wideBuf);
    assertEquals("00", fixedLs.open(CblOpenMode.INPUT, lsCapPath.toString(), false));
    assertEquals("00", fixedLs.read());
    assertEquals(6, fixedLs.lastReadLength());
    assertEquals("ABCDEFZZZZ", CblCodec.getAlpha(wideBuf, 0, 10));
    assertEquals("00", fixedLs.close());

    AtomicBoolean underlyingClosed = new AtomicBoolean(false);
    Writer failingWriter =
        new Writer() {
          @Override
          public void write(char[] cbuf, int off, int len) throws IOException {
            throw new IOException("simulated write failure");
          }

          @Override
          public void flush() throws IOException {
            throw new IOException("simulated flush failure");
          }

          @Override
          public void close() {
            underlyingClosed.set(true);
          }
        };
    LocalLineSequentialHandle lsErrHandle =
        new LocalLineSequentialHandle(
            CblFileSpec.lineSequential(8),
            CblOpenMode.OUTPUT,
            null,
            new BufferedWriter(failingWriter),
            LocalLineSequentialHandle.CarriageState.AFTER_RECORD);
    assertEquals("30", lsErrHandle.close());
    assertTrue(
        underlyingClosed.get(), "Underlying writer must be closed even on flush/write error");

    // 4. LocalIndexedHandle symlink compact() via toRealPath() and read-only parent close().
    Path realIdxDir = Files.createDirectory(tempDir.resolve("sym-comp-real"));
    Path realIdxFile = realIdxDir.resolve("real.idx");
    Path symIdxFile = tempDir.resolve("link.idx");
    boolean symlinkCreated = false;
    try {
      Files.createSymbolicLink(symIdxFile, realIdxFile);
      symlinkCreated = Files.isSymbolicLink(symIdxFile);
    } catch (UnsupportedOperationException | IOException ignored) {
    }
    if (symlinkCreated) {
      CblFile symSeed = new CblFile(ctx, dynIdxSpec, idxBuf);
      assertEquals("00", symSeed.open(CblOpenMode.OUTPUT, realIdxFile.toString(), false));
      CblCodec.putAlpha(idxBuf, 0, 10, "0001FIRST ");
      assertEquals("00", symSeed.write(10));
      CblCodec.putAlpha(idxBuf, 0, 10, "0002SECOND");
      assertEquals("00", symSeed.write(10));
      assertEquals("00", symSeed.close());

      CblFile symIo = new CblFile(ctx, dynIdxSpec, idxBuf);
      assertEquals("00", symIo.open(CblOpenMode.IO, symIdxFile.toString(), false));
      CblCodec.putAlpha(idxBuf, 0, 4, "0001");
      assertEquals("00", symIo.delete());
      assertEquals("00", symIo.close());
      assertTrue(Files.isSymbolicLink(symIdxFile), "compact() must follow symlink, not unlink it");
      assertIndexedRecord(ctx, dynIdxSpec, realIdxFile, "0002", "0002SECOND");
    }

    Path roParent = Files.createDirectory(tempDir.resolve("ro-parent-idx"));
    Path v2InRoParent = roParent.resolve("v2.idx");
    CblFile v2Init = new CblFile(ctx, dynIdxSpec, idxBuf);
    assertEquals("00", v2Init.open(CblOpenMode.OUTPUT, v2InRoParent.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 10, "0001ONE   ");
    assertEquals("00", v2Init.write(10));
    assertEquals("00", v2Init.close());

    CblFile v2Journal = new CblFile(ctx, dynIdxSpec, idxBuf);
    assertEquals("00", v2Journal.open(CblOpenMode.IO, v2InRoParent.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 10, "0002TWO   ");
    assertEquals("00", v2Journal.write(10));
    try {
      try {
        Files.setPosixFilePermissions(roParent, PosixFilePermissions.fromString("r-xr-xr-x"));
      } catch (UnsupportedOperationException ignored) {
        roParent.toFile().setWritable(false, false);
      }
      Assumptions.assumeFalse(Files.isWritable(roParent));
      assertEquals("00", v2Journal.close());
      assertEquals("00", v2Journal.open(CblOpenMode.IO, v2InRoParent.toString(), false));
      assertEquals("00", v2Journal.close());
    } finally {
      try {
        Files.setPosixFilePermissions(roParent, PosixFilePermissions.fromString("rwxr-xr-x"));
      } catch (UnsupportedOperationException | IOException ignored) {
        roParent.toFile().setWritable(true, false);
      }
    }
    assertIndexedRecord(ctx, dynIdxSpec, v2InRoParent, "0002", "0002TWO   ");

    // 5. "43"/"46"/"39"/"30" state hygiene and OptionalEmptyHandle short key buffer.
    Path seqStatePath = tempDir.resolve("seq-state.dat");
    byte[] seqBuf = new byte[6];
    CblFile seqSeed = new CblFile(ctx, CblFileSpec.sequential(6), seqBuf);
    assertEquals("00", seqSeed.open(CblOpenMode.OUTPUT, seqStatePath.toString(), false));
    CblCodec.putAlpha(seqBuf, 0, 6, "SEQ001");
    assertEquals("00", seqSeed.write(6));
    assertEquals("00", seqSeed.close());

    CblFile seqIo = new CblFile(ctx, CblFileSpec.sequential(6), seqBuf);
    assertEquals("00", seqIo.open(CblOpenMode.IO, seqStatePath.toString(), false));
    assertEquals("00", seqIo.read());
    assertEquals("48", seqIo.write(6));
    assertEquals("43", seqIo.rewrite());
    assertEquals("00", seqIo.close());

    Path relStatePath = tempDir.resolve("rel-state.dat");
    CblFileSpec relFixedSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            4,
            0,
            0,
            null,
            List.of());
    byte[] relBuf = new byte[4];
    CblFile relSeed = new CblFile(ctx, relFixedSpec, relBuf);
    assertEquals("00", relSeed.open(CblOpenMode.OUTPUT, relStatePath.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 4, "R001");
    assertEquals("00", relSeed.writeRelative(4, 1L));
    assertEquals("00", relSeed.close());

    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult relOpen =
        backend.open(relFixedSpec, CblOpenMode.IO, relStatePath.toString(), ctx);
    assertEquals("00", relOpen.status());
    CblFileHandle relHandle = relOpen.handle();
    try {
      assertEquals("00", relHandle.read(relBuf));
      assertEquals("48", relHandle.write(relBuf, 4, 0, 1));
      assertEquals("43", relHandle.rewrite(relBuf));
      assertEquals("00", relHandle.readRelative(relBuf, 1L));
      assertEquals("44", relHandle.writeRelative(relBuf, 5, 1L));
      assertEquals("43", relHandle.delete(relBuf));
      assertEquals("00", relHandle.readRelative(relBuf, 1L));
      assertEquals("30", relHandle.read(null));
      assertEquals("43", relHandle.rewrite(relBuf));
    } finally {
      assertEquals("00", relHandle.close());
    }

    // Bad slot occupancy (2) and negative fixed-width actualLen both return "30".
    byte[] relBytes = Files.readAllBytes(relStatePath);
    byte[] badOcc = relBytes.clone();
    badOcc[16] = 2;
    Path badOccPath = tempDir.resolve("rel-bad-occ.dat");
    Files.write(badOccPath, badOcc);
    CblFile badOccFile = new CblFile(ctx, relFixedSpec, relBuf);
    assertEquals("00", badOccFile.open(CblOpenMode.IO, badOccPath.toString(), false));
    assertEquals("30", badOccFile.readRelative(1L));
    assertEquals("30", badOccFile.read());
    assertEquals("30", badOccFile.startRelative(1L, CblStartOp.EQUAL));
    assertEquals("30", badOccFile.deleteRelative(1L));
    assertEquals("00", badOccFile.close());

    byte[] badWidth = relBytes.clone();
    badWidth[17] = (byte) 0xFF;
    badWidth[18] = (byte) 0xFF;
    badWidth[19] = (byte) 0xFF;
    badWidth[20] = (byte) 0xFF; // actualLen = -1 < 0
    Path badWidthPath = tempDir.resolve("rel-bad-width.dat");
    Files.write(badWidthPath, badWidth);
    CblFile badWidthFile = new CblFile(ctx, relFixedSpec, relBuf);
    assertEquals("00", badWidthFile.open(CblOpenMode.INPUT, badWidthPath.toString(), false));
    assertEquals("30", badWidthFile.readRelative(1L));
    assertEquals("00", badWidthFile.close());

    // LocalIndexedHandle SEQUENTIAL read(null) and write() clear lastReadRecordId ("43");
    // failed startIndexed invalidates scan cursor ("46").
    CblFileSpec seqIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            10,
            0,
            0,
            pk,
            List.of());
    CblFile seqIdxFile = new CblFile(ctx, seqIdxSpec, idxBuf);
    assertEquals("00", seqIdxFile.open(CblOpenMode.IO, failedIdx.toString(), false));
    assertEquals("00", seqIdxFile.read());
    assertEquals("48", seqIdxFile.write(10));
    assertEquals("43", seqIdxFile.rewrite());
    assertEquals("00", seqIdxFile.close());

    CblFileBackend.OpenResult seqIdxOpen =
        backend.open(seqIdxSpec, CblOpenMode.IO, failedIdx.toString(), ctx);
    assertEquals("00", seqIdxOpen.status());
    try {
      assertEquals("00", seqIdxOpen.handle().read(idxBuf));
      assertEquals("30", seqIdxOpen.handle().read(null));
      assertEquals("43", seqIdxOpen.handle().rewrite(idxBuf));
      assertEquals("43", seqIdxOpen.handle().delete(idxBuf));
    } finally {
      assertEquals("00", seqIdxOpen.handle().close());
    }

    CblFile dynIdxState = new CblFile(ctx, dynIdxSpec, idxBuf);
    assertEquals("00", dynIdxState.open(CblOpenMode.INPUT, failedIdx.toString(), false));
    assertEquals("00", dynIdxState.read());
    CblCodec.putAlpha(idxBuf, 0, 4, "9999");
    assertEquals("23", dynIdxState.startIndexed(null, CblStartOp.EQUAL));
    assertEquals("46", dynIdxState.read());
    assertEquals("46", dynIdxState.readPrevious());
    assertEquals("00", dynIdxState.close());

    // OptionalEmptyHandle short key buffer returns "30" without mutating atEof.
    CblFileSpec optIdxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            true,
            10,
            0,
            0,
            pk,
            List.of());
    CblFileBackend.OpenResult optIdxOpen =
        backend.open(optIdxSpec, CblOpenMode.INPUT, tempDir.resolve("no-such.idx").toString(), ctx);
    assertEquals("05", optIdxOpen.status());
    assertEquals("30", optIdxOpen.handle().readByKey(new byte[1], null));
    assertEquals("30", optIdxOpen.handle().startIndexed(new byte[1], null, CblStartOp.EQUAL));
    assertEquals("10", optIdxOpen.handle().read(new byte[10]));
    assertEquals("00", optIdxOpen.handle().close());

    // 6. CblFile.open() rejects malformed OpenResult and closes leaked handles.
    Path malDir = Files.createDirectory(tempDir.resolve("malformed-spi"));
    Path malSrc = malDir.resolve("MalformedResultBackend.java");
    Files.writeString(
        malSrc,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileHandle;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class MalformedResultBackend implements CblFileBackend {
          public static int closedCount = 0;
          @Override
          public String name() { return "malformed-spi"; }
          @Override
          public OpenResult open(
              CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblRuntimeContext ctx) {
            CblFileHandle spy = new CblFileHandle() {
              @Override public String read(byte[] buf) { return "10"; }
              @Override public String write(byte[] buf, int len, int b, int a) { return "00"; }
              @Override public String rewrite(byte[] buf) { return "00"; }
              @Override public String close() { return "00"; }
              @Override public void closeQuietly() { closedCount++; }
            };
            if ("NULL_RES".equals(resolvedTarget)) return null;
            if ("NULL_STATUS".equals(resolvedTarget)) return new OpenResult(null, spy);
            if ("NULL_HANDLE".equals(resolvedTarget)) return new OpenResult("00", null);
            return new OpenResult("35", spy);
          }
        }
        """,
        StandardCharsets.UTF_8);
    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    assertEquals(
        0,
        compiler.run(
            null,
            null,
            null,
            "-cp",
            System.getProperty("java.class.path"),
            "-d",
            malDir.toString(),
            malSrc.toString()));
    Path svcFile = malDir.resolve("META-INF/services/dev.cblang.runtime.io.CblFileBackend");
    Files.createDirectories(svcFile.getParent());
    Files.writeString(svcFile, "MalformedResultBackend\n", StandardCharsets.UTF_8);

    ClassLoader prevLoader = Thread.currentThread().getContextClassLoader();
    try (java.net.URLClassLoader cl =
        new java.net.URLClassLoader(
            new java.net.URL[] {malDir.toUri().toURL()}, CblFile.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(cl);
      CblRuntimeContext malCtx = CblRuntimeContext.builder().fileBackend("malformed-spi").build();
      CblFile mf = new CblFile(malCtx, false, new byte[8], 8);
      assertEquals("30", mf.open(CblOpenMode.INPUT, "NULL_RES", false));
      assertEquals("47", mf.read());
      assertEquals("30", mf.open(CblOpenMode.INPUT, "NULL_STATUS", false));
      assertEquals("30", mf.open(CblOpenMode.INPUT, "NULL_HANDLE", false));
      assertEquals("35", mf.open(CblOpenMode.INPUT, "ERR_WITH_HANDLE", false));
      assertEquals("42", mf.close());
      Class<?> malCls = Class.forName("MalformedResultBackend", false, cl);
      assertEquals(2, malCls.getField("closedCount").getInt(null));
    } finally {
      Thread.currentThread().setContextClassLoader(prevLoader);
    }

    // 7. Indexed key lookup accepts canonical trimmed name matching whitespace-padded KeySpec.
    CblFileSpec paddedSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            new CblFileSpec.KeySpec(" REC-ID ", 0, 4, false),
            List.of(new CblFileSpec.KeySpec(" ALT-ID ", 4, 4, true)));
    Path paddedFile = tempDir.resolve("padded-key-spec.idx");
    byte[] padBuf = new byte[10];
    CblFile padWriter = new CblFile(ctx, paddedSpec, padBuf);
    assertEquals("00", padWriter.open(CblOpenMode.OUTPUT, paddedFile.toString(), false));
    CblCodec.putAlpha(padBuf, 0, 10, "0001ALT1XX");
    assertEquals("00", padWriter.write(10));
    assertEquals("00", padWriter.close());

    CblFile padReader = new CblFile(ctx, paddedSpec, padBuf);
    assertEquals("00", padReader.open(CblOpenMode.INPUT, paddedFile.toString(), false));
    CblCodec.putAlpha(padBuf, 0, 10, "0000ALT1  ");
    assertEquals("00", padReader.readByKey("ALT-ID"));
    assertEquals("0001ALT1XX", CblCodec.getAlpha(padBuf, 0, 10));
    CblCodec.putAlpha(padBuf, 0, 10, "0000ALT1  ");
    assertEquals("00", padReader.startIndexed("ALT-ID", CblStartOp.EQUAL));
    CblCodec.putAlpha(padBuf, 0, 10, "00010000  ");
    assertEquals("00", padReader.readByKey(" REC-ID "));
    assertEquals("0001ALT1XX", CblCodec.getAlpha(padBuf, 0, 10));
    assertEquals("00", padReader.close());
  }

  @Test
  void sequentialIoMutationRequiresImmediatelyPrecedingSuccessfulRead() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. INDEXED SEQUENTIAL I-O: failed REWRITE (21, 22, 44), WRITE (48), and START (00/23)
    // consume prior-read eligibility; sequential position is preserved and new READ reauthorizes.
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("KY", 0, 1, false);
    CblFileSpec.KeySpec alt = new CblFileSpec.KeySpec("ALT", 1, 1, false);
    CblFileSpec idxSeqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            2,
            4,
            pk,
            List.of(alt));
    Path idxPath = tempDir.resolve("idx-seq-eligibility.dat");
    byte[] idxBuf = new byte[4];
    CblFile idx = new CblFile(ctx, idxSeqSpec, idxBuf);
    assertEquals("00", idx.open(CblOpenMode.OUTPUT, idxPath.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 4, "ABCD");
    assertEquals("00", idx.write(4));
    CblCodec.putAlpha(idxBuf, 0, 4, "EFGH");
    assertEquals("00", idx.write(4));
    CblCodec.putAlpha(idxBuf, 0, 4, "IJKL");
    assertEquals("00", idx.write(4));
    CblCodec.putAlpha(idxBuf, 0, 4, "MNOP");
    assertEquals("00", idx.write(4));
    assertEquals("00", idx.close());

    // Mode errors remain 49 in INPUT mode.
    assertEquals("00", idx.open(CblOpenMode.INPUT, idxPath.toString(), false));
    assertEquals("49", idx.rewrite());
    assertEquals("49", idx.delete());
    assertEquals("00", idx.close());

    // idxretry scenario: 21 on key mismatch -> 43 on DELETE and retry REWRITE; ABCD preserved.
    assertEquals("00", idx.open(CblOpenMode.IO, idxPath.toString(), false));
    assertEquals("00", idx.read());
    assertEquals("ABCD", CblCodec.getAlpha(idxBuf, 0, 4));
    CblCodec.putAlpha(idxBuf, 0, 1, "B");
    assertEquals("21", idx.rewrite(4));
    assertEquals("43", idx.delete());
    CblCodec.putAlpha(idxBuf, 0, 4, "AXXX");
    assertEquals("43", idx.rewrite(4));

    // Sequential position preserved: next READ returns EFGH and reauthorizes.
    assertEquals("00", idx.read());
    assertEquals("EFGH", CblCodec.getAlpha(idxBuf, 0, 4));
    // Duplicate unique alternate key ("B" from ABCD) -> 22 consumes eligibility.
    CblCodec.putAlpha(idxBuf, 0, 4, "EBGH");
    assertEquals("22", idx.rewrite(4));
    assertEquals("43", idx.delete());

    // Invalid record length -> 44 consumes eligibility.
    assertEquals("00", idx.read());
    assertEquals("IJKL", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("44", idx.rewrite(1));
    assertEquals("43", idx.rewrite(4));
    assertEquals("43", idx.delete());

    // Failed WRITE (48) and START (00/23) consume eligibility; new READ reauthorizes.
    assertEquals("00", idx.read());
    assertEquals("MNOP", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("48", idx.write(4));
    assertEquals("43", idx.rewrite(4));
    assertEquals("43", idx.delete());

    CblCodec.putAlpha(idxBuf, 0, 1, "I");
    assertEquals("00", idx.startIndexed(null, CblStartOp.EQUAL));
    assertEquals("43", idx.delete());
    assertEquals("00", idx.read());
    assertEquals("IJKL", CblCodec.getAlpha(idxBuf, 0, 4));
    CblCodec.putAlpha(idxBuf, 0, 1, "Z");
    assertEquals("23", idx.startIndexed(null, CblStartOp.EQUAL));
    assertEquals("43", idx.delete());

    CblCodec.putAlpha(idxBuf, 0, 1, "M");
    assertEquals("00", idx.startIndexed(null, CblStartOp.EQUAL));
    assertEquals("00", idx.read());
    assertEquals("MNOP", CblCodec.getAlpha(idxBuf, 0, 4));
    CblCodec.putAlpha(idxBuf, 0, 4, "MN99");
    assertEquals("00", idx.rewrite(4));
    assertEquals("43", idx.delete());
    assertEquals("00", idx.close());

    assertEquals("00", idx.open(CblOpenMode.INPUT, idxPath.toString(), false));
    assertEquals("00", idx.read());
    assertEquals("ABCD", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("00", idx.read());
    assertEquals("EFGH", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("00", idx.read());
    assertEquals("IJKL", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("00", idx.read());
    assertEquals("MN99", CblCodec.getAlpha(idxBuf, 0, 4));
    assertEquals("10", idx.read());
    assertEquals("00", idx.close());

    // 2. RELATIVE SEQUENTIAL I-O: failed REWRITE (44), WRITE (48), START, and READ overflow (14)
    // consume eligibility; mode errors remain 49; subsequent READ reauthorizes.
    CblFileSpec relSeqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            2,
            6,
            null,
            List.of());
    Path relPath = tempDir.resolve("rel-seq-eligibility.dat");
    byte[] relBuf = new byte[8];
    CblFile rel = new CblFile(ctx, relSeqSpec, relBuf);
    assertEquals("00", rel.open(CblOpenMode.OUTPUT, relPath.toString(), false));
    CblCodec.putAlpha(relBuf, 0, 8, "REC1");
    assertEquals("00", rel.write(4));
    CblCodec.putAlpha(relBuf, 0, 8, "REC2");
    assertEquals("00", rel.write(4));
    CblCodec.putAlpha(relBuf, 0, 8, "REC3");
    assertEquals("00", rel.write(4));
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.INPUT, relPath.toString(), false));
    assertEquals("49", rel.rewrite(4));
    assertEquals("49", rel.delete());
    assertEquals("00", rel.close());

    assertEquals("00", rel.open(CblOpenMode.IO, relPath.toString(), false));
    assertEquals("00", rel.read());
    assertEquals("REC1", CblCodec.getAlpha(relBuf, 0, 4));
    assertEquals("44", rel.rewrite(1));
    assertEquals("43", rel.rewrite(4));
    assertEquals("43", rel.delete());

    // Next READ advances to slot 2 and reauthorizes; failed WRITE (48) consumes eligibility.
    assertEquals("00", rel.read());
    assertEquals("REC2", CblCodec.getAlpha(relBuf, 0, 4));
    assertEquals("48", rel.write(4));
    assertEquals("43", rel.delete());

    // Sequential READ key overflow (14) consumes eligibility even after a prior successful READ.
    assertEquals("00", rel.startRelative(2L, CblStartOp.EQUAL));
    assertEquals("00", rel.read(2L));
    assertEquals("14", rel.read(2L));
    assertEquals("43", rel.rewrite(4));
    assertEquals("43", rel.delete());

    // New START + READ within limit reauthorizes DELETE.
    assertEquals("00", rel.startRelative(2L, CblStartOp.EQUAL));
    assertEquals("43", rel.delete());
    assertEquals("00", rel.read(2L));
    assertEquals("00", rel.delete());
    assertEquals("43", rel.rewrite(4));
    assertEquals("00", rel.close());

    // 3. SEQUENTIAL I-O: WRITE (48) and unsupported DELETE (30) consume eligibility; mode errors
    // remain 49.
    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            1,
            4,
            null,
            List.of());
    Path seqPath = tempDir.resolve("seq-eligibility.dat");
    byte[] seqBuf = new byte[4];
    CblFile seq = new CblFile(ctx, seqSpec, seqBuf);
    assertEquals("00", seq.open(CblOpenMode.OUTPUT, seqPath.toString(), false));
    CblCodec.putAlpha(seqBuf, 0, 4, "ABCD");
    assertEquals("00", seq.write(4));
    CblCodec.putAlpha(seqBuf, 0, 4, "EFGH");
    assertEquals("00", seq.write(4));
    assertEquals("00", seq.close());

    assertEquals("00", seq.open(CblOpenMode.INPUT, seqPath.toString(), false));
    assertEquals("49", seq.rewrite(4));
    assertEquals("00", seq.close());

    assertEquals("00", seq.open(CblOpenMode.IO, seqPath.toString(), false));
    assertEquals("00", seq.read());
    assertEquals("48", seq.write(4));
    assertEquals("43", seq.rewrite(4));
    assertEquals("00", seq.read());
    assertEquals("30", seq.delete());
    assertEquals("43", seq.rewrite(4));
    assertEquals("00", seq.close());

    // 4. DYNAMIC INDEXED keyed REWRITE/DELETE do not require a prior READ even after failures.
    CblFileSpec idxDynSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            4,
            2,
            4,
            pk,
            List.of(alt));
    CblFile dyn = new CblFile(ctx, idxDynSpec, idxBuf);
    assertEquals("00", dyn.open(CblOpenMode.IO, idxPath.toString(), false));
    CblCodec.putAlpha(idxBuf, 0, 4, "Z123");
    assertEquals("23", dyn.rewrite(4));
    CblCodec.putAlpha(idxBuf, 0, 4, "AB99");
    assertEquals("44", dyn.rewrite(1));
    assertEquals("00", dyn.rewrite(4));
    CblCodec.putAlpha(idxBuf, 0, 1, "E");
    assertEquals("00", dyn.delete());
    assertEquals("00", dyn.close());
  }

  @Test
  void fixedSequentialRewriteRejectsTruncatedRecordAndPreservesPaddedShortSender()
      throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec fixedSpec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            0,
            0,
            null,
            List.of());
    Path shortFile = tempDir.resolve("fixed-short-tail.dat");
    Files.writeString(shortFile, "AB", StandardCharsets.ISO_8859_1);

    // High-level CblFile: 04 read -> 44 rewrite leaving file untouched -> 43 on immediate retry.
    byte[] buf = new byte[4];
    CblFile file = new CblFile(ctx, fixedSpec, buf);
    assertEquals("00", file.open(CblOpenMode.IO, shortFile.toString(), false));
    assertEquals("04", file.read());
    assertEquals("AB  ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(2, file.lastReadLength());
    CblCodec.putAlpha(buf, 0, 4, "WXYZ");
    assertEquals("44", file.rewrite(4));
    assertEquals("AB", Files.readString(shortFile, StandardCharsets.ISO_8859_1));
    assertEquals("43", file.rewrite(4));
    assertEquals("AB", Files.readString(shortFile, StandardCharsets.ISO_8859_1));
    assertEquals("00", file.close());

    // Low-level CblFileHandle retains retry semantics (44 stays 44 without clearing lastReadPos).
    LocalFileBackend backend = new LocalFileBackend();
    CblFileBackend.OpenResult open =
        backend.open(fixedSpec, CblOpenMode.IO, shortFile.toString(), ctx);
    assertEquals("00", open.status());
    try {
      assertEquals("04", open.handle().read(buf));
      CblCodec.putAlpha(buf, 0, 4, "WXYZ");
      assertEquals("44", open.handle().rewrite(buf, 4));
      assertEquals("44", open.handle().rewrite(buf, 4));
      assertEquals("AB", Files.readString(shortFile, StandardCharsets.ISO_8859_1));
    } finally {
      assertEquals("00", open.handle().close());
    }

    // Normal full-width fixed record still accepts short ODO sender and pads to recLen.
    Path fullFile = tempDir.resolve("fixed-full-odo.dat");
    Files.writeString(fullFile, "ABCD", StandardCharsets.ISO_8859_1);
    assertEquals("00", file.open(CblOpenMode.IO, fullFile.toString(), false));
    assertEquals("00", file.read());
    assertEquals("ABCD", CblCodec.getAlpha(buf, 0, 4));
    CblCodec.putAlpha(buf, 0, 4, "XYZZ");
    assertEquals("00", file.rewrite(2));
    assertEquals("00", file.close());
    assertEquals("XY  ", Files.readString(fullFile, StandardCharsets.ISO_8859_1));
  }

  @Test
  void lineSequentialReadBoundsPrefixAndDrainsOversizeLines() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();

    // 1. Fixed LINE SEQUENTIAL: oversized line + CRLF, FF, CR, LF, and trailing EOF record.
    Path fixedPath = tempDir.resolve("line-oversize-fixed.dat");
    try (var out = Files.newOutputStream(fixedPath)) {
      out.write("ABCD".getBytes(StandardCharsets.ISO_8859_1));
      byte[] chunk = new byte[8192];
      Arrays.fill(chunk, (byte) 'X');
      for (int i = 0; i < 32; i++) {
        out.write(chunk);
      }
      out.write("\r\nEF\fGH\rIJ\nKL".getBytes(StandardCharsets.ISO_8859_1));
    }
    CblFileSpec fixedSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            0,
            0,
            null,
            List.of());
    byte[] buf = new byte[4];
    CblFile fixedFile = new CblFile(ctx, fixedSpec, buf);
    assertEquals("00", fixedFile.open(CblOpenMode.INPUT, fixedPath.toString(), false));
    assertEquals("00", fixedFile.read());
    assertEquals("ABCD", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(4, fixedFile.lastReadLength());
    assertEquals("00", fixedFile.read());
    assertEquals("EF  ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(2, fixedFile.lastReadLength());
    assertEquals("00", fixedFile.read());
    assertEquals("GH  ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(2, fixedFile.lastReadLength());
    assertEquals("00", fixedFile.read());
    assertEquals("IJ  ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(2, fixedFile.lastReadLength());
    assertEquals("00", fixedFile.read());
    assertEquals("KL  ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(2, fixedFile.lastReadLength());
    assertEquals("10", fixedFile.read());
    assertEquals("46", fixedFile.read());
    assertEquals("00", fixedFile.close());

    // 2. Variable LINE SEQUENTIAL: short (< min), exact, oversized (> max), and leading FF empty.
    Path varPath = tempDir.resolve("line-oversize-var.dat");
    try (var out = Files.newOutputStream(varPath)) {
      out.write("A\nABCD\nWXYZ".getBytes(StandardCharsets.ISO_8859_1));
      byte[] chunk = new byte[8192];
      Arrays.fill(chunk, (byte) 'Z');
      for (int i = 0; i < 16; i++) {
        out.write(chunk);
      }
      out.write("\n\f\n".getBytes(StandardCharsets.ISO_8859_1));
    }
    CblFileSpec varSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            4,
            2,
            4,
            null,
            List.of());
    CblFile varFile = new CblFile(ctx, varSpec, buf);
    assertEquals("00", varFile.open(CblOpenMode.INPUT, varPath.toString(), false));
    assertEquals("04", varFile.read());
    assertEquals("A   ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(1, varFile.lastReadLength());
    assertEquals("00", varFile.read());
    assertEquals("ABCD", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(4, varFile.lastReadLength());
    assertEquals("04", varFile.read());
    assertEquals("WXYZ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(4, varFile.lastReadLength());
    assertEquals("04", varFile.read());
    assertEquals("    ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals(0, varFile.lastReadLength());
    assertEquals("10", varFile.read());
    assertEquals("00", varFile.close());

    // 3. Short caller buffer preserves lastReadLength up to maxAllowed.
    Path shortBufPath = tempDir.resolve("line-short-buf.dat");
    Files.writeString(shortBufPath, "ABCDEFGH\nABCD\n", StandardCharsets.ISO_8859_1);
    CblFileSpec wideSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            5,
            0,
            0,
            null,
            List.of());
    byte[] shortBuf = new byte[3];
    CblFile shortBufFile = new CblFile(ctx, wideSpec, shortBuf);
    assertEquals("00", shortBufFile.open(CblOpenMode.INPUT, shortBufPath.toString(), false));
    assertEquals("00", shortBufFile.read());
    assertEquals("ABC", CblCodec.getAlpha(shortBuf, 0, 3));
    assertEquals(5, shortBufFile.lastReadLength());
    assertEquals("00", shortBufFile.read());
    assertEquals("ABC", CblCodec.getAlpha(shortBuf, 0, 3));
    assertEquals(4, shortBufFile.lastReadLength());
    assertEquals("10", shortBufFile.read());
    assertEquals("00", shortBufFile.close());
  }

  @Test
  void legacyDynamicOpenTrimsPaddedPathsAndOpenLiteralRejectsBlankOrReopen() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path dynFile = tempDir.resolve("legacy-dyn.dat");
    Files.writeString(dynFile, "orig", StandardCharsets.ISO_8859_1);
    byte[] buf = new byte[4];
    CblFile file = new CblFile(ctx, false, buf, 4);
    assertEquals("30", file.open(CblOpenMode.OUTPUT, "   ", false));
    assertEquals("30", file.openLiteral(CblOpenMode.OUTPUT, "   "));
    assertEquals("30", file.openLiteral(CblOpenMode.OUTPUT, null));
    assertEquals("00", file.open(CblOpenMode.OUTPUT, "  " + dynFile + "  ", false));
    assertEquals("41", file.openLiteral(CblOpenMode.OUTPUT, " other.dat"));
    CblCodec.putAlpha(buf, 0, 4, "DYN2");
    assertEquals("00", file.write(4));
    assertEquals("00", file.close());
    assertEquals("DYN2", Files.readString(dynFile, StandardCharsets.ISO_8859_1));
  }

  @Test
  void binarySequentialOpenExtendValidatesFramingBeforeAppend() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    byte[] buf = new byte[4];

    // Fixed-length: reject unaligned files with 30 leaving bytes unchanged; accept
    // aligned/OPTIONAL.
    CblFileSpec fixedSpec = CblFileSpec.sequential(4);
    Path badFixed = tempDir.resolve("extend-bad-fixed.dat");
    Files.writeString(badFixed, "AB", StandardCharsets.ISO_8859_1);
    CblFile fixedFile = new CblFile(ctx, fixedSpec, buf);
    assertEquals("30", fixedFile.open(CblOpenMode.EXTEND, badFixed.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "WXYZ");
    assertEquals("48", fixedFile.write(4));
    assertEquals("42", fixedFile.close());
    assertEquals("AB", Files.readString(badFixed, StandardCharsets.ISO_8859_1));
    Files.delete(badFixed);

    Path goodFixed = tempDir.resolve("extend-good-fixed.dat");
    Files.writeString(goodFixed, "ABCD", StandardCharsets.ISO_8859_1);
    assertEquals("00", fixedFile.open(CblOpenMode.EXTEND, goodFixed.toString(), false));
    assertEquals("00", fixedFile.write(4));
    assertEquals("00", fixedFile.close());
    assertEquals("ABCDWXYZ", Files.readString(goodFixed, StandardCharsets.ISO_8859_1));

    CblFileSpec optFixedSpec = seqExtendSpec(true, 0, 0);
    Path optFixedMissing = tempDir.resolve("extend-opt-fixed-missing.dat");
    CblFile optFixed = new CblFile(ctx, optFixedSpec, buf);
    assertEquals("05", optFixed.open(CblOpenMode.EXTEND, optFixedMissing.toString(), false));
    assertEquals("00", optFixed.write(4));
    assertEquals("00", optFixed.close());
    assertEquals("WXYZ", Files.readString(optFixedMissing, StandardCharsets.ISO_8859_1));

    Path optFixedBad = tempDir.resolve("extend-opt-fixed-bad.dat");
    Files.writeString(optFixedBad, "ABCDEF", StandardCharsets.ISO_8859_1);
    assertEquals("30", optFixed.open(CblOpenMode.EXTEND, optFixedBad.toString(), false));
    assertEquals("ABCDEF", Files.readString(optFixedBad, StandardCharsets.ISO_8859_1));

    // Variable-length: reject truncated headers/payloads and negative/overflow lengths with 30.
    CblFileSpec varSpec = seqExtendSpec(false, 0, 4);
    List<byte[]> malformedVarCases =
        List.of(
            new byte[] {0, 0, 0, 4, 'A', 'B'},
            new byte[] {0, 0},
            new byte[] {0, 0, 0, 2, 'A', 'B', 0, 1},
            new byte[] {0, 0, 0, 2, 'A', 'B', 0, 0, 0, 4, 'C', 'D'},
            new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF},
            new byte[] {0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
    for (int i = 0; i < malformedVarCases.size(); i++) {
      Path badVar = tempDir.resolve("extend-bad-var-" + i + ".dat");
      byte[] seed = malformedVarCases.get(i);
      Files.write(badVar, seed);
      CblFile file = new CblFile(ctx, varSpec, buf);
      assertEquals("30", file.open(CblOpenMode.EXTEND, badVar.toString(), false));
      assertEquals("48", file.write(4));
      assertEquals("42", file.close());
      assertArrayEquals(seed, Files.readAllBytes(badVar));
      Files.delete(badVar);
    }

    // Variable-length allows zero-length frames, complete out-of-range frames, and OPTIONAL.
    Path validVar = tempDir.resolve("extend-valid-var-mixed.dat");
    try (var out = new DataOutputStream(Files.newOutputStream(validVar))) {
      out.writeInt(0);
      out.writeInt(0);
      out.writeInt(6);
      out.writeBytes("ABCDEF");
      out.writeInt(4);
      out.writeBytes("1234");
    }
    CblFile strictVar = new CblFile(ctx, seqExtendSpec(false, 2, 4), buf);
    assertEquals("00", strictVar.open(CblOpenMode.EXTEND, validVar.toString(), false));
    assertEquals("00", strictVar.write(4));
    assertEquals("00", strictVar.close());

    assertEquals("00", strictVar.open(CblOpenMode.INPUT, validVar.toString(), false));
    assertEquals("04", strictVar.read());
    assertEquals(0, strictVar.lastReadLength());
    assertEquals("04", strictVar.read());
    assertEquals(0, strictVar.lastReadLength());
    assertEquals("04", strictVar.read());
    assertEquals("ABCD", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", strictVar.read());
    assertEquals("1234", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("00", strictVar.read());
    assertEquals("WXYZ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("10", strictVar.read());
    assertEquals("00", strictVar.close());

    Path optVarMissing = tempDir.resolve("extend-opt-var-missing.dat");
    CblFile optVar = new CblFile(ctx, seqExtendSpec(true, 0, 4), buf);
    assertEquals("05", optVar.open(CblOpenMode.EXTEND, optVarMissing.toString(), false));
    assertEquals("00", optVar.write(0));
    assertEquals("00", optVar.write(4));
    assertEquals("00", optVar.close());
    assertEquals("00", optVar.open(CblOpenMode.INPUT, optVarMissing.toString(), false));
    assertEquals("00", optVar.read());
    assertEquals(0, optVar.lastReadLength());
    assertEquals("00", optVar.read());
    assertEquals("WXYZ", CblCodec.getAlpha(buf, 0, 4));
    assertEquals("10", optVar.read());
    assertEquals("00", optVar.close());
  }

  private static CblFileSpec seqExtendSpec(boolean optional, int min, int max) {
    return new CblFileSpec(
        CblFileSpec.Organization.SEQUENTIAL,
        CblFileSpec.AccessMode.SEQUENTIAL,
        optional,
        4,
        min,
        max,
        null,
        List.of());
  }

  @Test
  void lineSequentialExtendPreservesInheritedCrBlankRecordsAndNoWriteClose() throws IOException {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblFileSpec lsSpec = CblFileSpec.lineSequential(4);
    byte[] buf = new byte[4];

    // No-write close / closeQuietly / failed write must never mutate existing data.
    for (String seed : List.of("ABCD", "ABCD\r")) {
      Path p = tempDir.resolve("noop-" + Math.abs(seed.hashCode()) + ".txt");
      Files.writeString(p, seed, StandardCharsets.ISO_8859_1);
      CblFile f = new CblFile(ctx, lsSpec, buf);
      assertEquals("00", f.open(CblOpenMode.EXTEND, p.toString(), false));
      assertEquals("44", f.write(5));
      assertEquals("00", f.close());
      assertEquals(seed, Files.readString(p, StandardCharsets.ISO_8859_1));
      assertEquals("00", f.open(CblOpenMode.EXTEND, p.toString(), false));
      f.closeQuietly();
      assertEquals(seed, Files.readString(p, StandardCharsets.ISO_8859_1));
    }

    // Ordinary blank append after inherited bare CR (spaces or 0-width ODO) preserves blank
    // alongside unterminated/CRLF controls; single blank after bare CR is also preserved.
    for (String seed : List.of("ABCD\r", "ABCD", "ABCD\r\n")) {
      for (int blankLen : new int[] {4, 0}) {
        Path p = tempDir.resolve("blank-" + Math.abs(seed.hashCode()) + "-" + blankLen + ".txt");
        Files.writeString(p, seed, StandardCharsets.ISO_8859_1);
        CblFile f = new CblFile(ctx, lsSpec, buf);
        assertEquals("00", f.open(CblOpenMode.EXTEND, p.toString(), false));
        CblCodec.putAlpha(buf, 0, 4, "    ");
        assertEquals("00", f.write(blankLen));
        CblCodec.putAlpha(buf, 0, 4, "NEXT");
        assertEquals("00", f.write(4));
        assertEquals("00", f.close());

        assertEquals("00", f.open(CblOpenMode.INPUT, p.toString(), false));
        assertEquals("00", f.read());
        assertEquals("ABCD", CblCodec.getAlpha(buf, 0, 4));
        assertEquals("00", f.read());
        assertEquals("    ", CblCodec.getAlpha(buf, 0, 4));
        assertEquals("00", f.read());
        assertEquals("NEXT", CblCodec.getAlpha(buf, 0, 4));
        assertEquals("10", f.read());
        assertEquals("00", f.close());
      }
    }

    Path singleBlankCr = tempDir.resolve("single-blank-cr.txt");
    Files.writeString(singleBlankCr, "ABCD\r", StandardCharsets.ISO_8859_1);
    CblFile singleBlank = new CblFile(ctx, lsSpec, buf);
    assertEquals("00", singleBlank.open(CblOpenMode.EXTEND, singleBlankCr.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "    ");
    assertEquals("00", singleBlank.write(4));
    assertEquals("00", singleBlank.close());
    assertEquals("ABCD\r\n\n", Files.readString(singleBlankCr, StandardCharsets.ISO_8859_1));

    // Nonempty plain append after bare CR and real append + closeQuietly on unterminated file.
    Path nonEmptyCr = tempDir.resolve("nonempty-cr.txt");
    Files.writeString(nonEmptyCr, "ABCD\r", StandardCharsets.ISO_8859_1);
    CblFile nec = new CblFile(ctx, lsSpec, buf);
    assertEquals("00", nec.open(CblOpenMode.EXTEND, nonEmptyCr.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "NEXT");
    assertEquals("00", nec.write(4));
    assertEquals("00", nec.close());
    assertEquals("ABCD\rNEXT\n", Files.readString(nonEmptyCr, StandardCharsets.ISO_8859_1));

    Path quietAfterWrite = tempDir.resolve("quiet-after-write.txt");
    Files.writeString(quietAfterWrite, "ABCD", StandardCharsets.ISO_8859_1);
    CblFile qaw = new CblFile(ctx, lsSpec, buf);
    assertEquals("00", qaw.open(CblOpenMode.EXTEND, quietAfterWrite.toString(), false));
    assertEquals("00", qaw.write(4));
    qaw.closeQuietly();
    assertEquals("ABCD\nNEXT\n", Files.readString(quietAfterWrite, StandardCharsets.ISO_8859_1));

    // Prior ADVANCING print-stream semantics remain unchanged (both OPEN OUTPUT and EXTEND after
    // CR).
    Path outputCr = tempDir.resolve("output-before-zero.txt");
    CblFile outCr = new CblFile(ctx, lsSpec, buf);
    assertEquals("00", outCr.open(CblOpenMode.OUTPUT, outputCr.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "ABCD");
    assertEquals("00", outCr.write(4, CblAdvancing.BEFORE_LINES, 0));
    CblCodec.putAlpha(buf, 0, 4, "    ");
    assertEquals("00", outCr.write(4));
    CblCodec.putAlpha(buf, 0, 4, "NEXT");
    assertEquals("00", outCr.write(4));
    assertEquals("00", outCr.close());
    assertEquals("ABCD\r\nNEXT\n", Files.readString(outputCr, StandardCharsets.ISO_8859_1));

    Path extendOwnCr = tempDir.resolve("extend-own-before-zero.txt");
    Files.writeString(extendOwnCr, "ABCD\r", StandardCharsets.ISO_8859_1);
    CblFile extOwn = new CblFile(ctx, lsSpec, buf);
    assertEquals("00", extOwn.open(CblOpenMode.EXTEND, extendOwnCr.toString(), false));
    CblCodec.putAlpha(buf, 0, 4, "REC1");
    assertEquals("00", extOwn.write(4, CblAdvancing.BEFORE_LINES, 0));
    CblCodec.putAlpha(buf, 0, 4, "    ");
    assertEquals("00", extOwn.write(4));
    CblCodec.putAlpha(buf, 0, 4, "NEXT");
    assertEquals("00", extOwn.write(4));
    assertEquals("00", extOwn.close());
    assertEquals(
        "ABCD\rREC1\r\nNEXT\n", Files.readString(extendOwnCr, StandardCharsets.ISO_8859_1));
  }

  @Test
  void transcodesLineSequentialAndUsesEbcdicSpaceByteAcrossAllOrganizations() throws IOException {
    CblRuntimeContext ebcdicCtx =
        CblRuntimeContext.builder().encoding(dev.cblang.runtime.data.CblEncoding.IBM_1047).build();

    // LINE SEQUENTIAL: host text lines stay ASCII/ISO-8859-1 with '\n', COBOL buffer is EBCDIC.
    Path lsFile = tempDir.resolve("ebcdic-ls.txt");
    CblFileSpec lsSpec =
        new CblFileSpec(
            CblFileSpec.Organization.LINE_SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            6,
            0,
            0,
            null,
            List.of());
    byte[] lsBuf = new byte[6];
    CblFile lsOut = new CblFile(ebcdicCtx, lsSpec, lsBuf);
    assertEquals("00", lsOut.open(CblOpenMode.OUTPUT, lsFile.toString(), false));
    CblCodec.putAlpha(lsBuf, 0, 6, "HI", dev.cblang.runtime.data.CblEncoding.IBM_1047);
    assertEquals((byte) 0x40, lsBuf[5]);
    assertEquals("00", lsOut.write(6));
    assertEquals("00", lsOut.close());
    // Trailing EBCDIC 0x40 spaces trimmed; host bytes are 'H', 'I', '\n'.
    assertEquals("HI\n", Files.readString(lsFile, StandardCharsets.ISO_8859_1));

    Arrays.fill(lsBuf, (byte) 0);
    CblFile lsIn = new CblFile(ebcdicCtx, lsSpec, lsBuf);
    assertEquals("00", lsIn.open(CblOpenMode.INPUT, lsFile.toString(), false));
    assertEquals("00", lsIn.read());
    assertEquals((byte) 0xC8, lsBuf[0]); // EBCDIC 'H'
    assertEquals((byte) 0xC9, lsBuf[1]); // EBCDIC 'I'
    assertEquals((byte) 0x40, lsBuf[2]); // EBCDIC space pad
    assertEquals((byte) 0x40, lsBuf[5]);
    assertEquals("00", lsIn.close());

    // Fixed binary SEQUENTIAL pads short write with EBCDIC 0x40.
    Path seqFile = tempDir.resolve("ebcdic-seq.dat");
    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.SEQUENTIAL,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            6,
            0,
            0,
            null,
            List.of());
    byte[] seqBuf = new byte[6];
    CblFile seqOut = new CblFile(ebcdicCtx, seqSpec, seqBuf);
    assertEquals("00", seqOut.open(CblOpenMode.OUTPUT, seqFile.toString(), false));
    seqBuf[0] = (byte) 0xC1;
    assertEquals("00", seqOut.write(1));
    assertEquals("00", seqOut.close());
    assertArrayEquals(
        new byte[] {(byte) 0xC1, 0x40, 0x40, 0x40, 0x40, 0x40}, Files.readAllBytes(seqFile));

    // RELATIVE fixed slot pads with EBCDIC 0x40.
    Path relFile = tempDir.resolve("ebcdic-rel.dat");
    CblFileSpec relSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.RANDOM,
            false,
            5,
            0,
            0,
            null,
            List.of());
    byte[] relBuf = new byte[5];
    CblFile relOut = new CblFile(ebcdicCtx, relSpec, relBuf);
    assertEquals("00", relOut.open(CblOpenMode.OUTPUT, relFile.toString(), false));
    relBuf[0] = (byte) 0xC2;
    assertEquals("00", relOut.writeRelative(1, 1L));
    assertEquals("00", relOut.close());
    Arrays.fill(relBuf, (byte) 0);
    CblFile relIn = new CblFile(ebcdicCtx, relSpec, relBuf);
    assertEquals("00", relIn.open(CblOpenMode.INPUT, relFile.toString(), false));
    assertEquals("00", relIn.readRelative(1L));
    assertArrayEquals(new byte[] {(byte) 0xC2, 0x40, 0x40, 0x40, 0x40}, relBuf);
    assertEquals("00", relIn.close());

    // INDEXED pads short write with EBCDIC 0x40 and collates keys in raw unsigned byte order.
    Path idxFile = tempDir.resolve("ebcdic-idx.dat");
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            6,
            0,
            0,
            new CblFileSpec.KeySpec("PK", 0, 2, false),
            List.of());
    byte[] idxBuf = new byte[6];
    CblFile idxOut = new CblFile(ebcdicCtx, idxSpec, idxBuf);
    assertEquals("00", idxOut.open(CblOpenMode.OUTPUT, idxFile.toString(), false));
    // EBCDIC '1' (0xF1) > EBCDIC 'A' (0xC1) in raw unsigned byte order.
    CblCodec.putAlpha(idxBuf, 0, 2, "1 ", dev.cblang.runtime.data.CblEncoding.IBM_1047);
    assertEquals("00", idxOut.write(2));
    CblCodec.putAlpha(idxBuf, 0, 2, "A ", dev.cblang.runtime.data.CblEncoding.IBM_1047);
    assertEquals("00", idxOut.write(2));
    assertEquals("00", idxOut.close());

    CblFile idxIn = new CblFile(ebcdicCtx, idxSpec, idxBuf);
    assertEquals("00", idxIn.open(CblOpenMode.INPUT, idxFile.toString(), false));
    assertEquals("00", idxIn.read());
    assertArrayEquals(new byte[] {(byte) 0xC1, 0x40, 0x40, 0x40, 0x40, 0x40}, idxBuf);
    assertEquals("00", idxIn.read());
    assertArrayEquals(new byte[] {(byte) 0xF1, 0x40, 0x40, 0x40, 0x40, 0x40}, idxBuf);
    assertEquals("00", idxIn.close());
  }

  @Test
  void resolveKeyAndResilientSpiDiscoverySkipBrokenProviders() throws Exception {
    // 1. CblFileSpec.resolveKey trimmed case-insensitive lookup.
    CblFileSpec.KeySpec pk = new CblFileSpec.KeySpec("REC-ID", 0, 4, false);
    CblFileSpec.KeySpec alt = new CblFileSpec.KeySpec("REC-DEPT", 4, 2, true);
    CblFileSpec idxSpec =
        new CblFileSpec(
            CblFileSpec.Organization.INDEXED,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            10,
            0,
            0,
            pk,
            List.of(alt));
    assertSame(pk, idxSpec.resolveKey(null));
    assertSame(pk, idxSpec.resolveKey("   "));
    assertSame(pk, idxSpec.resolveKey(" rec-id "));
    assertSame(alt, idxSpec.resolveKey("  Rec-Dept\t"));
    org.junit.jupiter.api.Assertions.assertNull(idxSpec.resolveKey("NO-SUCH-KEY"));
    org.junit.jupiter.api.Assertions.assertNull(CblFileSpec.sequential(10).resolveKey(null));
    org.junit.jupiter.api.Assertions.assertNull(CblFileSpec.sequential(10).resolveKey("REC-ID"));

    // 2. Broken ServiceLoader entries (missing class and throwing ctor) do not break "local" or
    // subsequent valid providers in either TCCL or own-loader discovery.
    Path spiDir = Files.createDirectory(tempDir.resolve("resilient-spi"));
    Path brokenSrc = spiDir.resolve("ThrowingCtorBackend.java");
    Path goodSrc = spiDir.resolve("GoodAfterBrokenBackend.java");
    Files.writeString(
        brokenSrc,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class ThrowingCtorBackend implements CblFileBackend {
          public ThrowingCtorBackend() {
            throw new IllegalStateException("broken-backend-ctor");
          }
          @Override public String name() { return "broken"; }
          @Override public OpenResult open(
              CblFileSpec s, CblOpenMode m, String t, CblRuntimeContext c) {
            return OpenResult.error("30");
          }
        }
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        goodSrc,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class GoodAfterBrokenBackend implements CblFileBackend {
          @Override public String name() { return "good-after-broken"; }
          @Override public OpenResult open(
              CblFileSpec s, CblOpenMode m, String t, CblRuntimeContext c) {
            return OpenResult.error("30");
          }
        }
        """,
        StandardCharsets.UTF_8);
    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    org.junit.jupiter.api.Assertions.assertNotNull(compiler);
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            System.getProperty("java.class.path"),
            "-d",
            spiDir.toString(),
            brokenSrc.toString(),
            goodSrc.toString());
    assertEquals(0, rc);
    Path svcFile = spiDir.resolve("META-INF/services/dev.cblang.runtime.io.CblFileBackend");
    Files.createDirectories(svcFile.getParent());
    Files.writeString(
        svcFile,
        "no.such.MissingBackend\nThrowingCtorBackend\nGoodAfterBrokenBackend\n",
        StandardCharsets.UTF_8);

    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {spiDir.toUri().toURL()}, CblFile.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);
      assertEquals("local", CblFile.resolveBackend("local").name());
      CblFileBackend good = CblFile.resolveBackend("good-after-broken");
      assertEquals("good-after-broken", good.name());
      assertSame(good, CblFile.resolveBackend("good-after-broken"));

      List<String> discovered = new ArrayList<>();
      assertFalse(CblFile.discoverBackends(loader, b -> discovered.add(b.name())));
      assertTrue(discovered.contains("local"));
      assertTrue(discovered.contains("good-after-broken"));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // 3. ClassLoader.getResources throwing IOException terminates cleanly without breaking "local".
    ClassLoader failingLoader =
        new ClassLoader(CblFile.class.getClassLoader()) {
          @Override
          public java.util.Enumeration<URL> getResources(String name) throws IOException {
            if (("META-INF/services/" + CblFileBackend.class.getName()).equals(name)) {
              throw new IOException("corrupt-spi-jar");
            }
            return super.getResources(name);
          }
        };
    Thread.currentThread().setContextClassLoader(failingLoader);
    try {
      assertEquals("local", CblFile.resolveBackend("local").name());
      assertFalse(CblFile.discoverBackends(failingLoader, b -> {}));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void relativeOpenExtendAppendsAfterHighestOccupiedSlotPerIbm64() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    Path relPath = tempDir.resolve("rel-extend.rrds");

    CblFileSpec seqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            8,
            0,
            0,
            null,
            List.of());
    CblFileSpec optSeqSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            true,
            8,
            0,
            0,
            null,
            List.of());
    CblFileSpec dynSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.DYNAMIC,
            false,
            8,
            0,
            0,
            null,
            List.of());
    CblFileSpec randSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.RANDOM,
            false,
            8,
            0,
            0,
            null,
            List.of());

    byte[] buf = new byte[8];
    // Missing non-OPTIONAL returns "35" without creating file.
    assertEquals(
        "35", new CblFile(ctx, seqSpec, buf).open(CblOpenMode.EXTEND, relPath.toString(), false));
    assertFalse(Files.exists(relPath));

    // RANDOM and DYNAMIC reject OPEN EXTEND with "30".
    assertEquals(
        "30", new CblFile(ctx, dynSpec, buf).open(CblOpenMode.EXTEND, relPath.toString(), false));
    assertEquals(
        "30", new CblFile(ctx, randSpec, buf).open(CblOpenMode.EXTEND, relPath.toString(), false));

    // OPTIONAL missing creates file, returns "05", and appends at slot 1.
    CblFile opt = new CblFile(ctx, optSeqSpec, buf);
    assertEquals("05", opt.open(CblOpenMode.EXTEND, relPath.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SLOT0001");
    assertEquals("00", opt.write(8));
    assertEquals(1L, opt.lastRelativeKey());
    assertEquals("00", opt.close());

    // Populate slots 2 and 3, then delete slot 3 so highest occupied slot is 2.
    CblFile io = new CblFile(ctx, dynSpec, buf);
    assertEquals("00", io.open(CblOpenMode.IO, relPath.toString(), false));
    CblCodec.putAlpha(buf, 0, 8, "SLOT0002");
    assertEquals("00", io.writeRelative(8, 2L));
    CblCodec.putAlpha(buf, 0, 8, "TEMP0003");
    assertEquals("00", io.writeRelative(8, 3L));
    assertEquals("00", io.deleteRelative(3L));
    assertEquals("00", io.close());

    // Reopen EXTEND: appends at slot 3 (highest occupied 2 + 1), checks maxKey, blocks non-write.
    CblFile ext = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", ext.open(CblOpenMode.EXTEND, relPath.toString(), false));
    assertEquals("47", ext.read());
    assertEquals("48", ext.writeRelative(8, 10L));
    assertEquals("49", ext.rewrite());
    assertEquals("49", ext.delete());
    // Next slot is 3 -> maxKey=2 must return "24" without writing.
    CblCodec.putAlpha(buf, 0, 8, "OVERFLOW");
    assertEquals("24", ext.writeSequentialRelative(8, 2L));
    CblCodec.putAlpha(buf, 0, 8, "EXT00003");
    assertEquals("00", ext.writeSequentialRelative(8, 4L));
    assertEquals(3L, ext.lastRelativeKey());
    CblCodec.putAlpha(buf, 0, 8, "EXT00004");
    assertEquals("00", ext.writeSequentialRelative(8, 4L));
    assertEquals(4L, ext.lastRelativeKey());
    // Next slot is 5 > maxKey=4 -> "24".
    assertEquals("24", ext.writeSequentialRelative(8, 4L));
    assertEquals("00", ext.close());

    // Layout mismatch returns "39".
    CblFileSpec mismatchSpec =
        new CblFileSpec(
            CblFileSpec.Organization.RELATIVE,
            CblFileSpec.AccessMode.SEQUENTIAL,
            false,
            12,
            0,
            0,
            null,
            List.of());
    assertEquals(
        "39",
        new CblFile(ctx, mismatchSpec, new byte[12])
            .open(CblOpenMode.EXTEND, relPath.toString(), false));

    // Verify all 4 slots sequentially.
    CblFile reader = new CblFile(ctx, seqSpec, buf);
    assertEquals("00", reader.open(CblOpenMode.INPUT, relPath.toString(), false));
    assertEquals("00", reader.read());
    assertEquals(1L, reader.lastRelativeKey());
    assertEquals("SLOT0001", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", reader.read());
    assertEquals(2L, reader.lastRelativeKey());
    assertEquals("SLOT0002", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", reader.read());
    assertEquals(3L, reader.lastRelativeKey());
    assertEquals("EXT00003", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("00", reader.read());
    assertEquals(4L, reader.lastRelativeKey());
    assertEquals("EXT00004", CblCodec.getAlpha(buf, 0, 8));
    assertEquals("10", reader.read());
    assertEquals("00", reader.close());
  }

  @Test
  void pass7CustomRelativeSpiMaxKeyDuplicateLinkageErrorDiscoveryAndBlankKeySpec()
      throws Exception {
    // F-18: KeySpec rejects blank names with IllegalArgumentException (and null with NPE).
    assertThrows(IllegalArgumentException.class, () -> new CblFileSpec.KeySpec("", 0, 4, false));
    assertThrows(
        IllegalArgumentException.class, () -> new CblFileSpec.KeySpec("   \t ", 0, 4, false));
    assertThrows(NullPointerException.class, () -> new CblFileSpec.KeySpec(null, 0, 4, false));

    // F-05: CblFile.writeSequentialRelative queries CblFileHandle.nextSequentialWriteSlot() on
    // custom SPI handles (and falls back to lastRelativeKey() >= maxKey when default -1L).
    Path spiDir = Files.createDirectory(tempDir.resolve("pass7-spi"));
    Path depSrc = spiDir.resolve("MissingLinkageDep.java");
    Path broken1Src = spiDir.resolve("DupLinkageBackendOne.java");
    Path broken2Src = spiDir.resolve("DupLinkageBackendTwo.java");
    Path goodSrc = spiDir.resolve("GoodAfterDupLinkageBackend.java");
    Files.writeString(depSrc, "public final class MissingLinkageDep {}\n", StandardCharsets.UTF_8);
    Files.writeString(
        broken1Src,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class DupLinkageBackendOne implements CblFileBackend {
          public DupLinkageBackendOne() { new MissingLinkageDep(); }
          @Override public String name() { return "dup-link-1"; }
          @Override public OpenResult open(
              CblFileSpec s, CblOpenMode m, String t, CblRuntimeContext c) {
            return OpenResult.error("30");
          }
        }
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        broken2Src,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class DupLinkageBackendTwo implements CblFileBackend {
          public DupLinkageBackendTwo() { new MissingLinkageDep(); }
          @Override public String name() { return "dup-link-2"; }
          @Override public OpenResult open(
              CblFileSpec s, CblOpenMode m, String t, CblRuntimeContext c) {
            return OpenResult.error("30");
          }
        }
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        goodSrc,
        """
        import dev.cblang.runtime.config.CblRuntimeContext;
        import dev.cblang.runtime.io.CblFileBackend;
        import dev.cblang.runtime.io.CblFileHandle;
        import dev.cblang.runtime.io.CblFileSpec;
        import dev.cblang.runtime.io.CblOpenMode;
        public final class GoodAfterDupLinkageBackend implements CblFileBackend {
          @Override public String name() { return "good-after-dup-linkage"; }
          @Override public OpenResult open(
              CblFileSpec s, CblOpenMode m, String target, CblRuntimeContext c) {
            if ("custom-slot".equals(target)) {
              return OpenResult.ok("00", new CblFileHandle() {
                private long nextSlot = 3L;
                private long lastKey = -1L;
                @Override public String read(byte[] buf) { return "10"; }
                @Override public String write(byte[] buf, int len, int ba, int aa) {
                  lastKey = nextSlot++;
                  return "00";
                }
                @Override public String rewrite(byte[] buf) { return "00"; }
                @Override public String close() { return "00"; }
                @Override public void closeQuietly() {}
                @Override public long lastRelativeKey() { return lastKey; }
                @Override public long nextSequentialWriteSlot() { return nextSlot; }
              });
            }
            return OpenResult.ok("00", new CblFileHandle() {
              private long lastKey = 0L;
              @Override public String read(byte[] buf) { return "10"; }
              @Override public String write(byte[] buf, int len, int ba, int aa) {
                lastKey++;
                return "00";
              }
              @Override public String rewrite(byte[] buf) { return "00"; }
              @Override public String close() { return "00"; }
              @Override public void closeQuietly() {}
              @Override public long lastRelativeKey() { return lastKey; }
            });
          }
        }
        """,
        StandardCharsets.UTF_8);

    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    org.junit.jupiter.api.Assertions.assertNotNull(compiler);
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            System.getProperty("java.class.path"),
            "-d",
            spiDir.toString(),
            depSrc.toString(),
            broken1Src.toString(),
            broken2Src.toString(),
            goodSrc.toString());
    assertEquals(0, rc);
    // Remove MissingLinkageDep.class so both broken providers fail with identical
    // NoClassDefFoundError.
    Files.delete(spiDir.resolve("MissingLinkageDep.class"));

    Path svcFile = spiDir.resolve("META-INF/services/dev.cblang.runtime.io.CblFileBackend");
    Files.createDirectories(svcFile.getParent());
    Files.writeString(
        svcFile,
        "DupLinkageBackendOne\nDupLinkageBackendTwo\nGoodAfterDupLinkageBackend\n",
        StandardCharsets.UTF_8);

    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {spiDir.toUri().toURL()}, CblFile.class.getClassLoader())) {
      Thread.currentThread().setContextClassLoader(loader);

      // F-06: Two consecutive providers with identical NoClassDefFoundError do not abort discovery.
      List<String> discovered = new ArrayList<>();
      assertFalse(CblFile.discoverBackends(loader, b -> discovered.add(b.name())));
      assertTrue(discovered.contains("good-after-dup-linkage"));
      assertEquals(
          "good-after-dup-linkage", CblFile.resolveBackend("good-after-dup-linkage").name());

      // F-05: Custom SPI handle overriding nextSequentialWriteSlot() enforces maxKey before write.
      CblRuntimeContext customCtx =
          CblRuntimeContext.builder().fileBackend("good-after-dup-linkage").build();
      CblFileSpec relSpec =
          new CblFileSpec(
              CblFileSpec.Organization.RELATIVE,
              CblFileSpec.AccessMode.SEQUENTIAL,
              false,
              4,
              0,
              0,
              null,
              List.of());
      CblFile customFile = new CblFile(customCtx, relSpec, new byte[4]);
      assertEquals("00", customFile.open(CblOpenMode.EXTEND, "custom-slot", false));
      // nextSlot is 3 -> maxKey=2 rejects with "24" without advancing.
      assertEquals("24", customFile.writeSequentialRelative(4, 2L));
      assertEquals("00", customFile.writeSequentialRelative(4, 3L));
      assertEquals(3L, customFile.lastRelativeKey());
      // nextSlot is now 4 -> maxKey=3 rejects with "24".
      assertEquals("24", customFile.writeSequentialRelative(4, 3L));
      assertEquals("00", customFile.close());

      // Fallback SPI handle (nextSequentialWriteSlot() == -1L) still checks lastRelativeKey().
      CblFile fallbackFile = new CblFile(customCtx, relSpec, new byte[4]);
      assertEquals("00", fallbackFile.open(CblOpenMode.OUTPUT, "fallback-slot", false));
      assertEquals("00", fallbackFile.writeSequentialRelative(4, 1L));
      assertEquals(1L, fallbackFile.lastRelativeKey());
      assertEquals("24", fallbackFile.writeSequentialRelative(4, 1L));
      assertEquals("00", fallbackFile.close());
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }
}
