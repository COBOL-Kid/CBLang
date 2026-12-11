package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/**
 * Pure-JDK {@code "local"} {@link CblFileBackend} implementation supporting {@code LINE SEQUENTIAL}
 * and fixed-length {@code SEQUENTIAL} files with exact Phase 2 {@code FILE STATUS} semantics.
 */
public final class LocalFileBackend implements CblFileBackend {
  public static final String NAME = "local";

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public OpenResult open(
      CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblRuntimeContext context) {
    if (spec == null || openMode == null || resolvedTarget == null || resolvedTarget.isEmpty()) {
      return OpenResult.error("30");
    }
    boolean lineSeq = spec.isLineSequential();
    if (lineSeq && openMode == CblOpenMode.IO) {
      return OpenResult.error("30");
    }
    if (spec.organization() != CblFileSpec.Organization.LINE_SEQUENTIAL
        && spec.organization() != CblFileSpec.Organization.SEQUENTIAL) {
      return OpenResult.error("30");
    }

    BufferedReader reader = null;
    BufferedWriter writer = null;
    RandomAccessFile raf = null;
    try {
      Path p = Path.of(resolvedTarget);
      switch (openMode) {
        case INPUT -> {
          if (!Files.exists(p)) {
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            reader = Files.newBufferedReader(p, StandardCharsets.ISO_8859_1);
          } else {
            raf = new RandomAccessFile(p.toFile(), "r");
          }
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            writer =
                Files.newBufferedWriter(
                    p,
                    StandardCharsets.ISO_8859_1,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
          } else {
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.setLength(0L);
          }
        }
        case EXTEND -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            writer =
                Files.newBufferedWriter(
                    p,
                    StandardCharsets.ISO_8859_1,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.WRITE);
          } else {
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.seek(raf.length());
          }
        }
        case IO -> {
          if (!Files.exists(p)) {
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
        }
      }
      return OpenResult.ok(
          new LocalSequentialHandle(lineSeq, spec.recordLength(), openMode, reader, writer, raf));
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(reader, writer, raf);
      return OpenResult.error("30");
    }
  }

  private static void closeSilently(
      BufferedReader reader, BufferedWriter writer, RandomAccessFile raf) {
    if (reader != null) {
      try {
        reader.close();
      } catch (IOException ignored) {
      }
    }
    if (writer != null) {
      try {
        writer.close();
      } catch (IOException ignored) {
      }
    }
    if (raf != null) {
      try {
        raf.close();
      } catch (IOException ignored) {
      }
    }
  }

  private static final class LocalSequentialHandle implements CblFileHandle {
    private final boolean lineSeq;
    private final int recLen;
    private final CblOpenMode mode;
    private boolean atEof;
    private long lastReadPos = -1L;
    private BufferedReader reader;
    private BufferedWriter writer;
    private RandomAccessFile raf;

    LocalSequentialHandle(
        boolean lineSeq,
        int recLen,
        CblOpenMode mode,
        BufferedReader reader,
        BufferedWriter writer,
        RandomAccessFile raf) {
      this.lineSeq = lineSeq;
      this.recLen = recLen;
      this.mode = mode;
      this.reader = reader;
      this.writer = writer;
      this.raf = raf;
    }

    @Override
    public String read(byte[] buf) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (atEof) {
        return "46";
      }
      lastReadPos = -1L;
      try {
        if (lineSeq) {
          String line = reader.readLine();
          if (line == null) {
            atEof = true;
            return "10";
          }
          int n = Math.min(line.length(), recLen);
          for (int i = 0; i < n; i++) {
            buf[i] = (byte) line.charAt(i);
          }
          if (n < recLen) {
            Arrays.fill(buf, n, recLen, (byte) 0x20);
          }
          return "00";
        }
        long pos = raf.getFilePointer();
        int total = 0;
        while (total < recLen) {
          int r = raf.read(buf, total, recLen - total);
          if (r < 0) {
            break;
          }
          total += r;
        }
        if (total == 0) {
          atEof = true;
          return "10";
        }
        if (total < recLen) {
          Arrays.fill(buf, total, recLen, (byte) 0x20);
        }
        lastReadPos = pos;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
      if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
        return "48";
      }
      lastReadPos = -1L;
      try {
        if (lineSeq) {
          if (beforeAdv < 0) {
            writer.write('\f');
          } else {
            for (int i = 0; i < beforeAdv; i++) {
              writer.write('\n');
            }
          }
          int end = Math.min(writeLen, recLen);
          while (end > 0 && buf[end - 1] == (byte) 0x20) {
            end--;
          }
          for (int i = 0; i < end; i++) {
            writer.write(buf[i] & 0xFF);
          }
          if (afterAdv < 0) {
            writer.write('\f');
          } else {
            for (int i = 0; i < afterAdv; i++) {
              writer.write('\n');
            }
          }
          return "00";
        }
        raf.write(buf, 0, recLen);
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String rewrite(byte[] buf) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (lineSeq || lastReadPos < 0L) {
        return "43";
      }
      try {
        raf.seek(lastReadPos);
        raf.write(buf, 0, recLen);
        lastReadPos = -1L;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String close() {
      atEof = false;
      lastReadPos = -1L;
      try {
        if (reader != null) {
          BufferedReader r = reader;
          reader = null;
          r.close();
        }
        if (writer != null) {
          BufferedWriter w = writer;
          writer = null;
          w.close();
        }
        if (raf != null) {
          RandomAccessFile f = raf;
          raf = null;
          f.close();
        }
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public void closeQuietly() {
      atEof = false;
      lastReadPos = -1L;
      BufferedReader r = reader;
      BufferedWriter w = writer;
      RandomAccessFile f = raf;
      reader = null;
      writer = null;
      raf = null;
      closeSilently(r, w, f);
    }
  }
}
