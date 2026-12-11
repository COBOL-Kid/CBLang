package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblCodec;
import java.nio.file.Path;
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
}
