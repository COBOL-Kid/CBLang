package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblCodec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
    assertEquals("00", f.rewrite(4));
    assertEquals("00", f.read());
    assertEquals(10, f.lastReadLength());
    assertEquals("TENCHARS01", CblCodec.getAlpha(buf, 0, 10));
    assertEquals("10", f.read());
    assertEquals("00", f.close());
  }

  @Test
  void relativeFileRrdsDynamicOperationsAndStatusCodes() {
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
    assertEquals("00", f.rewrite());
    CblCodec.putAlpha(buf, 4, 2, "D2");
    assertEquals("23", f.readByKey("REC-DEPT"));
    CblCodec.putAlpha(buf, 4, 2, "D9");
    assertEquals("00", f.readByKey("REC-DEPT"));
    assertEquals("0300D9C003GAMMA2", CblCodec.getAlpha(buf, 0, 16));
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
}
