package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Pure-JDK {@code "local"} {@link CblFileBackend} implementation supporting {@code LINE
 * SEQUENTIAL}, fixed and variable-length {@code SEQUENTIAL}, {@code RELATIVE} (RRDS), and {@code
 * INDEXED} (KSDS with primary and alternate keys) files with standard 2-character {@code FILE
 * STATUS} semantics.
 */
public final class LocalFileBackend implements CblFileBackend {
  public static final String NAME = "local";

  private static final int RELATIVE_MAGIC = 0x43424C52; // "CBLR"
  private static final int INDEXED_MAGIC = 0x43424C49; // "CBLI"
  private static final int FORMAT_VERSION = 1;
  private static final int RELATIVE_HEADER_BYTES = 16;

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
    return switch (spec.organization()) {
      case LINE_SEQUENTIAL, SEQUENTIAL -> openSequential(spec, openMode, resolvedTarget);
      case RELATIVE -> openRelative(spec, openMode, resolvedTarget);
      case INDEXED -> openIndexed(spec, openMode, resolvedTarget);
    };
  }

  private OpenResult openSequential(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    boolean lineSeq = spec.isLineSequential();
    if (lineSeq && openMode == CblOpenMode.IO) {
      return OpenResult.error("30");
    }

    BufferedReader reader = null;
    BufferedWriter writer = null;
    RandomAccessFile raf = null;
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle());
            }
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
          if (!existed && spec.optional()) {
            okStatus = "05";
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
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
        }
      }
      return OpenResult.ok(
          okStatus, new LocalSequentialHandle(spec, openMode, reader, writer, raf));
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(reader, writer, raf);
      return OpenResult.error("30");
    }
  }

  private OpenResult openRelative(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    if (openMode == CblOpenMode.EXTEND) {
      return OpenResult.error("30");
    }
    RandomAccessFile raf = null;
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      int slotRecLen = spec.isVariableLength() ? spec.maxRecordLength() : spec.recordLength();
      int flags = spec.isVariableLength() ? 1 : 0;

      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle());
            }
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "r");
          if (!validateRelativeHeader(raf, slotRecLen)) {
            closeSilently(null, null, raf);
            return OpenResult.error("39");
          }
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
          raf.setLength(0L);
          writeRelativeHeader(raf, slotRecLen, flags);
        }
        case IO -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.setLength(0L);
            writeRelativeHeader(raf, slotRecLen, flags);
          } else {
            if (Files.isDirectory(p)) {
              return OpenResult.error("30");
            }
            raf = new RandomAccessFile(p.toFile(), "rw");
            if (raf.length() == 0L) {
              writeRelativeHeader(raf, slotRecLen, flags);
            } else if (!validateRelativeHeader(raf, slotRecLen)) {
              closeSilently(null, null, raf);
              return OpenResult.error("39");
            }
          }
        }
        default -> {
          return OpenResult.error("30");
        }
      }
      return OpenResult.ok(okStatus, new LocalRelativeHandle(spec, openMode, raf, slotRecLen));
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(null, null, raf);
      return OpenResult.error("30");
    }
  }

  private static void writeRelativeHeader(RandomAccessFile raf, int slotRecLen, int flags)
      throws IOException {
    raf.seek(0L);
    raf.writeInt(RELATIVE_MAGIC);
    raf.writeInt(FORMAT_VERSION);
    raf.writeInt(slotRecLen);
    raf.writeInt(flags);
  }

  private static boolean validateRelativeHeader(RandomAccessFile raf, int expectedSlotRecLen)
      throws IOException {
    if (raf.length() < RELATIVE_HEADER_BYTES) {
      return false;
    }
    raf.seek(0L);
    int magic = raf.readInt();
    int version = raf.readInt();
    int slotRecLen = raf.readInt();
    raf.readInt(); // flags
    return magic == RELATIVE_MAGIC && version == FORMAT_VERSION && slotRecLen == expectedSlotRecLen;
  }

  private OpenResult openIndexed(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    if (openMode == CblOpenMode.EXTEND || spec.primaryKey() == null) {
      return OpenResult.error("30");
    }
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle());
            }
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          String loadStatus = handle.loadFromDisk();
          if (!"00".equals(loadStatus)) {
            return OpenResult.error(loadStatus);
          }
          return OpenResult.ok("00", handle);
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          if (!handle.persist()) {
            return OpenResult.error("30");
          }
          return OpenResult.ok("00", handle);
        }
        case IO -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
            LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
            if (!handle.persist()) {
              return OpenResult.error("30");
            }
            return OpenResult.ok(okStatus, handle);
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          if (Files.size(p) > 0L) {
            String loadStatus = handle.loadFromDisk();
            if (!"00".equals(loadStatus)) {
              return OpenResult.error(loadStatus);
            }
          } else {
            if (!handle.persist()) {
              return OpenResult.error("30");
            }
          }
          return OpenResult.ok("00", handle);
        }
        default -> {
          return OpenResult.error("30");
        }
      }
    } catch (IOException | IllegalArgumentException e) {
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

  private static boolean isValidRecordLength(CblFileSpec spec, int len, int bufLen) {
    if (len < 0 || len > bufLen) {
      return false;
    }
    if (spec.isVariableLength()) {
      return len >= spec.minRecordLength() && len <= spec.maxRecordLength();
    }
    return true;
  }

  private static final class OptionalEmptyHandle implements CblFileHandle {
    private boolean atEof;

    @Override
    public String read(byte[] buf) {
      if (atEof) {
        return "46";
      }
      atEof = true;
      return "10";
    }

    @Override
    public String readPrevious(byte[] buf) {
      return read(buf);
    }

    @Override
    public String readRelative(byte[] buf, long relKey) {
      return "23";
    }

    @Override
    public String readByKey(byte[] buf, String keyName) {
      return "23";
    }

    @Override
    public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
      return "48";
    }

    @Override
    public String writeRelative(byte[] buf, int writeLen, long relKey) {
      return "48";
    }

    @Override
    public String rewrite(byte[] buf) {
      return "49";
    }

    @Override
    public String rewrite(byte[] buf, int writeLen) {
      return "49";
    }

    @Override
    public String rewriteRelative(byte[] buf, int writeLen, long relKey) {
      return "49";
    }

    @Override
    public String delete(byte[] buf) {
      return "49";
    }

    @Override
    public String deleteRelative(long relKey) {
      return "49";
    }

    @Override
    public String startRelative(long relKey, CblStartOp op) {
      return "23";
    }

    @Override
    public String startIndexed(byte[] buf, String keyName, CblStartOp op) {
      return "23";
    }

    @Override
    public String close() {
      atEof = false;
      return "00";
    }

    @Override
    public void closeQuietly() {
      atEof = false;
    }
  }

  private static final class LocalSequentialHandle implements CblFileHandle {
    private final CblFileSpec spec;
    private final boolean lineSeq;
    private final boolean variableLength;
    private final int recLen;
    private final CblOpenMode mode;
    private boolean atEof;
    private long lastReadPos = -1L;
    private int lastReadLength = -1;
    private BufferedReader reader;
    private BufferedWriter writer;
    private RandomAccessFile raf;

    LocalSequentialHandle(
        CblFileSpec spec,
        CblOpenMode mode,
        BufferedReader reader,
        BufferedWriter writer,
        RandomAccessFile raf) {
      this.spec = spec;
      this.lineSeq = spec.isLineSequential();
      this.variableLength = !lineSeq && spec.isVariableLength();
      this.recLen = spec.recordLength();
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
          lastReadLength = n;
          return "00";
        }
        long pos = raf.getFilePointer();
        if (variableLength) {
          long fileLen = raf.length();
          if (pos >= fileLen) {
            atEof = true;
            return "10";
          }
          if (fileLen - pos < 4L) {
            return "30";
          }
          int len = raf.readInt();
          if (len < 0 || pos + 4L + len > fileLen) {
            return "30";
          }
          int toCopy = Math.min(len, buf.length);
          int total = 0;
          while (total < toCopy) {
            int r = raf.read(buf, total, toCopy - total);
            if (r < 0) {
              break;
            }
            total += r;
          }
          if (len > toCopy) {
            raf.seek(pos + 4L + len);
          }
          if (toCopy < buf.length) {
            Arrays.fill(buf, toCopy, buf.length, (byte) 0x20);
          }
          lastReadPos = pos;
          lastReadLength = len;
          return (len < spec.minRecordLength() || len > spec.maxRecordLength()) ? "04" : "00";
        }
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
        lastReadLength = total;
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
        if (variableLength) {
          if (!isValidRecordLength(spec, writeLen, buf.length)) {
            return "44";
          }
          raf.writeInt(writeLen);
          if (writeLen > 0) {
            raf.write(buf, 0, writeLen);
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
      if (variableLength) {
        return rewrite(buf, lastReadLength >= 0 ? lastReadLength : recLen);
      }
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
    public String rewrite(byte[] buf, int writeLen) {
      if (!variableLength) {
        return rewrite(buf);
      }
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (lastReadPos < 0L) {
        return "43";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length) || writeLen != lastReadLength) {
        return "44";
      }
      try {
        raf.seek(lastReadPos + 4L);
        if (writeLen > 0) {
          raf.write(buf, 0, writeLen);
        }
        lastReadPos = -1L;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public int lastReadLength() {
      return lastReadLength;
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

  private static final class LocalRelativeHandle implements CblFileHandle {
    private final CblFileSpec spec;
    private final CblOpenMode mode;
    private final int slotRecLen;
    private final long slotStride;
    private RandomAccessFile raf;

    private long cursorSlot = 0L;
    private long pendingStartSlot = -1L;
    private long lastReadSlot = -1L;
    private long lastRelativeKey = -1L;
    private int lastReadLength = -1;
    private long nextWriteSlot = 1L;
    private boolean atEof;

    LocalRelativeHandle(CblFileSpec spec, CblOpenMode mode, RandomAccessFile raf, int slotRecLen) {
      this.spec = spec;
      this.mode = mode;
      this.raf = raf;
      this.slotRecLen = slotRecLen;
      this.slotStride = 1L + 4L + slotRecLen;
    }

    private long slotOffset(long slot) {
      return RELATIVE_HEADER_BYTES + (slot - 1L) * slotStride;
    }

    private long slotCount() throws IOException {
      long len = raf.length();
      if (len <= RELATIVE_HEADER_BYTES) {
        return 0L;
      }
      return (len - RELATIVE_HEADER_BYTES) / slotStride;
    }

    private boolean isSlotOccupied(long slot) throws IOException {
      if (slot <= 0L || slot > slotCount()) {
        return false;
      }
      raf.seek(slotOffset(slot));
      return raf.readByte() == 1;
    }

    private String loadSlot(long slot, byte[] buf) throws IOException {
      raf.seek(slotOffset(slot) + 1L);
      int actualLen = raf.readInt();
      int toRead = Math.min(Math.max(actualLen, 0), Math.min(slotRecLen, buf.length));
      int total = 0;
      while (total < toRead) {
        int r = raf.read(buf, total, toRead - total);
        if (r < 0) {
          break;
        }
        total += r;
      }
      if (total < buf.length) {
        Arrays.fill(buf, total, buf.length, (byte) 0x20);
      }
      cursorSlot = slot;
      lastReadSlot = slot;
      lastRelativeKey = slot;
      lastReadLength = actualLen;
      pendingStartSlot = -1L;
      if (spec.isVariableLength()
          && (actualLen < spec.minRecordLength() || actualLen > spec.maxRecordLength())) {
        return "04";
      }
      return "00";
    }

    private void storeSlot(long slot, byte[] buf, int writeLen) throws IOException {
      int actualLen = Math.min(writeLen, slotRecLen);
      byte[] slotBuf = new byte[(int) slotStride];
      slotBuf[0] = 1;
      slotBuf[1] = (byte) (actualLen >>> 24);
      slotBuf[2] = (byte) (actualLen >>> 16);
      slotBuf[3] = (byte) (actualLen >>> 8);
      slotBuf[4] = (byte) actualLen;
      if (actualLen > 0) {
        System.arraycopy(buf, 0, slotBuf, 5, Math.min(actualLen, buf.length));
      }
      raf.seek(slotOffset(slot));
      raf.write(slotBuf);
    }

    @Override
    public String read(byte[] buf) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (atEof) {
        return "46";
      }
      lastReadSlot = -1L;
      try {
        long count = slotCount();
        long start = pendingStartSlot > 0L ? pendingStartSlot : cursorSlot + 1L;
        for (long s = Math.max(1L, start); s <= count; s++) {
          if (isSlotOccupied(s)) {
            return loadSlot(s, buf);
          }
        }
        atEof = true;
        pendingStartSlot = -1L;
        return "10";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String readPrevious(byte[] buf) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (atEof) {
        return "46";
      }
      lastReadSlot = -1L;
      try {
        long count = slotCount();
        long start =
            pendingStartSlot > 0L
                ? Math.min(pendingStartSlot, count)
                : Math.min(cursorSlot - 1L, count);
        for (long s = start; s >= 1L; s--) {
          if (isSlotOccupied(s)) {
            return loadSlot(s, buf);
          }
        }
        atEof = true;
        pendingStartSlot = -1L;
        return "10";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String readRelative(byte[] buf, long relKey) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      pendingStartSlot = -1L;
      lastReadSlot = -1L;
      try {
        if (!isSlotOccupied(relKey)) {
          atEof = true;
          return "23";
        }
        atEof = false;
        return loadSlot(relKey, buf);
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
      if (mode != CblOpenMode.OUTPUT) {
        return "48";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }
      lastReadSlot = -1L;
      try {
        long slot = nextWriteSlot++;
        storeSlot(slot, buf, writeLen);
        lastRelativeKey = slot;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String writeRelative(byte[] buf, int writeLen, long relKey) {
      if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.IO) {
        return "48";
      }
      if (relKey <= 0L) {
        return "24";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }
      lastReadSlot = -1L;
      try {
        if (isSlotOccupied(relKey)) {
          return "22";
        }
        storeSlot(relKey, buf, writeLen);
        lastRelativeKey = relKey;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String rewrite(byte[] buf) {
      return rewrite(buf, slotRecLen);
    }

    @Override
    public String rewrite(byte[] buf, int writeLen) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (lastReadSlot <= 0L) {
        return "43";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }
      try {
        storeSlot(lastReadSlot, buf, writeLen);
        lastReadSlot = -1L;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String rewriteRelative(byte[] buf, int writeLen, long relKey) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }
      lastReadSlot = -1L;
      try {
        if (!isSlotOccupied(relKey)) {
          return "23";
        }
        storeSlot(relKey, buf, writeLen);
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String delete(byte[] buf) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (lastReadSlot <= 0L) {
        return "43";
      }
      try {
        raf.seek(slotOffset(lastReadSlot));
        raf.writeByte(0);
        lastReadSlot = -1L;
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String deleteRelative(long relKey) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      lastReadSlot = -1L;
      try {
        if (!isSlotOccupied(relKey)) {
          return "23";
        }
        raf.seek(slotOffset(relKey));
        raf.writeByte(0);
        return "00";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public String startRelative(long relKey, CblStartOp op) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (spec.accessMode() == CblFileSpec.AccessMode.RANDOM) {
        return "30";
      }
      lastReadSlot = -1L;
      try {
        long count = slotCount();
        long found = -1L;
        switch (op) {
          case EQUAL -> {
            if (isSlotOccupied(relKey)) {
              found = relKey;
            }
          }
          case GREATER -> {
            for (long s = Math.max(1L, relKey + 1L); s <= count; s++) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
            }
          }
          case GREATER_EQUAL -> {
            for (long s = Math.max(1L, relKey); s <= count; s++) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
            }
          }
          case LESS -> {
            for (long s = Math.min(count, relKey - 1L); s >= 1L; s--) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
            }
          }
          case LESS_EQUAL -> {
            for (long s = Math.min(count, relKey); s >= 1L; s--) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
            }
          }
        }
        if (found > 0L) {
          pendingStartSlot = found;
          atEof = false;
          return "00";
        }
        pendingStartSlot = -1L;
        atEof = true;
        return "23";
      } catch (IOException e) {
        return "30";
      }
    }

    @Override
    public int lastReadLength() {
      return lastReadLength;
    }

    @Override
    public long lastRelativeKey() {
      return lastRelativeKey;
    }

    @Override
    public String close() {
      atEof = false;
      lastReadSlot = -1L;
      pendingStartSlot = -1L;
      try {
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
      lastReadSlot = -1L;
      pendingStartSlot = -1L;
      RandomAccessFile f = raf;
      raf = null;
      closeSilently(null, null, f);
    }
  }

  private static final class ByteKey implements Comparable<ByteKey> {
    private final byte[] bytes;

    ByteKey(byte[] bytes) {
      this.bytes = bytes;
    }

    @Override
    public int compareTo(ByteKey other) {
      return Arrays.compareUnsigned(this.bytes, other.bytes);
    }

    @Override
    public boolean equals(Object obj) {
      return obj instanceof ByteKey other && Arrays.equals(this.bytes, other.bytes);
    }

    @Override
    public int hashCode() {
      return Arrays.hashCode(bytes);
    }
  }

  private static final class LocalIndexedHandle implements CblFileHandle {
    private final CblFileSpec spec;
    private final CblOpenMode mode;
    private final Path path;
    private final CblFileSpec.KeySpec primarySpec;
    private final String primaryNameUpper;
    private final Map<String, CblFileSpec.KeySpec> altKeySpecs = new LinkedHashMap<>();
    private final Map<String, TreeMap<ByteKey, List<Integer>>> altIndexes = new LinkedHashMap<>();
    private final TreeMap<ByteKey, Integer> primaryIndex = new TreeMap<>();
    private final Map<Integer, byte[]> records = new HashMap<>();

    private int nextRecordId = 1;
    private String activeKeyName = null; // null == primary key
    private ByteKey currentKey = null;
    private int currentRecordId = -1;
    private boolean positionedBeforeStart = true;
    private boolean pendingCurrent = false;
    private boolean atEof = false;
    private int lastReadRecordId = -1;
    private int lastReadLength = -1;
    private ByteKey lastWrittenPrimaryKey = null;
    private boolean dirty = false;

    LocalIndexedHandle(CblFileSpec spec, CblOpenMode mode, Path path) {
      this.spec = spec;
      this.mode = mode;
      this.path = path;
      this.primarySpec = spec.primaryKey();
      this.primaryNameUpper = primarySpec.name().toUpperCase(Locale.ROOT);
      for (CblFileSpec.KeySpec alt : spec.alternateKeys()) {
        String key = alt.name().toUpperCase(Locale.ROOT);
        altKeySpecs.put(key, alt);
        altIndexes.put(key, new TreeMap<>());
      }
    }

    private static ByteKey extractKey(byte[] buf, CblFileSpec.KeySpec ks) {
      byte[] out = new byte[ks.byteLength()];
      Arrays.fill(out, (byte) 0x20);
      if (ks.byteOffset() < buf.length) {
        int available = Math.min(ks.byteLength(), buf.length - ks.byteOffset());
        System.arraycopy(buf, ks.byteOffset(), out, 0, available);
      }
      return new ByteKey(out);
    }

    String loadFromDisk() {
      try (DataInputStream in =
          new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
        int magic = in.readInt();
        int version = in.readInt();
        int count = in.readInt();
        if (magic != INDEXED_MAGIC || version != FORMAT_VERSION || count < 0) {
          return "39";
        }
        for (int i = 0; i < count; i++) {
          int len = in.readInt();
          if (len < 0) {
            return "39";
          }
          byte[] rec = in.readNBytes(len);
          if (rec.length != len) {
            return "39";
          }
          int id = nextRecordId++;
          records.put(id, rec);
          ByteKey pk = extractKey(rec, primarySpec);
          primaryIndex.put(pk, id);
          for (Map.Entry<String, CblFileSpec.KeySpec> e : altKeySpecs.entrySet()) {
            ByteKey ak = extractKey(rec, e.getValue());
            altIndexes.get(e.getKey()).computeIfAbsent(ak, k -> new ArrayList<>()).add(id);
          }
        }
        return "00";
      } catch (IOException e) {
        return "39";
      }
    }

    boolean persist() {
      Path abs = path.toAbsolutePath();
      Path parent = abs.getParent();
      String fileName = abs.getFileName().toString();
      Path tmp =
          parent != null ? parent.resolve(fileName + ".cbli.tmp") : Path.of(fileName + ".cbli.tmp");
      try {
        try (DataOutputStream out =
            new DataOutputStream(
                new BufferedOutputStream(
                    Files.newOutputStream(
                        tmp,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE)))) {
          out.writeInt(INDEXED_MAGIC);
          out.writeInt(FORMAT_VERSION);
          out.writeInt(primaryIndex.size());
          for (Integer id : primaryIndex.values()) {
            byte[] rec = records.get(id);
            out.writeInt(rec.length);
            out.write(rec);
          }
        }
        try {
          Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
          Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING);
        }
        dirty = false;
        return true;
      } catch (IOException e) {
        try {
          Files.deleteIfExists(tmp);
        } catch (IOException ignored) {
        }
        return false;
      }
    }

    private String normalizeKeyName(String keyName) {
      if (keyName == null || keyName.isBlank()) {
        return null;
      }
      String upper = keyName.trim().toUpperCase(Locale.ROOT);
      if (upper.equals(primaryNameUpper)) {
        return null;
      }
      return upper;
    }

    private String copyRecordToBuf(int id, byte[] buf, boolean hasDuplicateAhead) {
      byte[] rec = records.get(id);
      int toCopy = Math.min(rec.length, buf.length);
      System.arraycopy(rec, 0, buf, 0, toCopy);
      if (toCopy < buf.length) {
        Arrays.fill(buf, toCopy, buf.length, (byte) 0x20);
      }
      lastReadRecordId = id;
      lastReadLength = rec.length;
      if (spec.isVariableLength()
          && (rec.length < spec.minRecordLength() || rec.length > spec.maxRecordLength())) {
        return "04";
      }
      return hasDuplicateAhead ? "02" : "00";
    }

    private boolean hasMoreAltDuplicates(String keyName, ByteKey key, int id, boolean forward) {
      if (keyName == null) {
        return false;
      }
      List<Integer> ids = altIndexes.get(keyName).get(key);
      if (ids == null || ids.size() <= 1) {
        return false;
      }
      for (int candidate : ids) {
        if (forward ? candidate > id : candidate < id) {
          return true;
        }
      }
      return false;
    }

    @Override
    public String read(byte[] buf) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (atEof) {
        return "46";
      }
      lastReadRecordId = -1;

      if (pendingCurrent) {
        pendingCurrent = false;
        if (records.containsKey(currentRecordId)) {
          boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, true);
          return copyRecordToBuf(currentRecordId, buf, dup);
        }
      }

      if (activeKeyName == null) {
        if (!positionedBeforeStart && currentKey == null) {
          return "46";
        }
        Map.Entry<ByteKey, Integer> entry =
            positionedBeforeStart
                ? primaryIndex.firstEntry()
                : primaryIndex.higherEntry(currentKey);
        positionedBeforeStart = false;
        if (entry == null) {
          atEof = true;
          return "10";
        }
        currentKey = entry.getKey();
        currentRecordId = entry.getValue();
        return copyRecordToBuf(currentRecordId, buf, false);
      }

      TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(activeKeyName);
      if (idx == null) {
        return "30";
      }
      if (positionedBeforeStart) {
        positionedBeforeStart = false;
        Map.Entry<ByteKey, List<Integer>> first = idx.firstEntry();
        if (first == null || first.getValue().isEmpty()) {
          atEof = true;
          return "10";
        }
        currentKey = first.getKey();
        currentRecordId = first.getValue().get(0);
        boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, true);
        return copyRecordToBuf(currentRecordId, buf, dup);
      }

      if (currentKey == null) {
        return "46";
      }
      List<Integer> sameKeyIds = idx.get(currentKey);
      if (sameKeyIds != null) {
        for (int id : sameKeyIds) {
          if (id > currentRecordId) {
            currentRecordId = id;
            boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, true);
            return copyRecordToBuf(currentRecordId, buf, dup);
          }
        }
      }
      Map.Entry<ByteKey, List<Integer>> next = idx.higherEntry(currentKey);
      if (next == null || next.getValue().isEmpty()) {
        atEof = true;
        return "10";
      }
      currentKey = next.getKey();
      currentRecordId = next.getValue().get(0);
      boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, true);
      return copyRecordToBuf(currentRecordId, buf, dup);
    }

    @Override
    public String readPrevious(byte[] buf) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (atEof) {
        return "46";
      }
      lastReadRecordId = -1;

      if (pendingCurrent) {
        pendingCurrent = false;
        if (records.containsKey(currentRecordId)) {
          boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, false);
          return copyRecordToBuf(currentRecordId, buf, dup);
        }
      }

      if (positionedBeforeStart) {
        positionedBeforeStart = false;
        atEof = true;
        return "10";
      }

      if (currentKey == null) {
        return "46";
      }

      if (activeKeyName == null) {
        Map.Entry<ByteKey, Integer> entry = primaryIndex.lowerEntry(currentKey);
        if (entry == null) {
          atEof = true;
          return "10";
        }
        currentKey = entry.getKey();
        currentRecordId = entry.getValue();
        return copyRecordToBuf(currentRecordId, buf, false);
      }

      TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(activeKeyName);
      if (idx == null) {
        return "30";
      }
      List<Integer> sameKeyIds = idx.get(currentKey);
      if (sameKeyIds != null) {
        for (int i = sameKeyIds.size() - 1; i >= 0; i--) {
          int id = sameKeyIds.get(i);
          if (id < currentRecordId) {
            currentRecordId = id;
            boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, false);
            return copyRecordToBuf(currentRecordId, buf, dup);
          }
        }
      }
      Map.Entry<ByteKey, List<Integer>> prev = idx.lowerEntry(currentKey);
      if (prev == null || prev.getValue().isEmpty()) {
        atEof = true;
        return "10";
      }
      currentKey = prev.getKey();
      currentRecordId = prev.getValue().get(prev.getValue().size() - 1);
      boolean dup = hasMoreAltDuplicates(activeKeyName, currentKey, currentRecordId, false);
      return copyRecordToBuf(currentRecordId, buf, dup);
    }

    @Override
    public String readByKey(byte[] buf, String keyName) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      pendingCurrent = false;
      positionedBeforeStart = false;
      lastReadRecordId = -1;

      String normalized = normalizeKeyName(keyName);
      if (normalized == null) {
        ByteKey pk = extractKey(buf, primarySpec);
        Integer id = primaryIndex.get(pk);
        if (id == null) {
          atEof = true;
          currentKey = null;
          return "23";
        }
        atEof = false;
        activeKeyName = null;
        currentKey = pk;
        currentRecordId = id;
        return copyRecordToBuf(id, buf, false);
      }

      CblFileSpec.KeySpec ks = altKeySpecs.get(normalized);
      TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(normalized);
      if (ks == null || idx == null) {
        atEof = true;
        currentKey = null;
        return "30";
      }
      ByteKey ak = extractKey(buf, ks);
      List<Integer> ids = idx.get(ak);
      if (ids == null || ids.isEmpty()) {
        atEof = true;
        currentKey = null;
        return "23";
      }
      atEof = false;
      activeKeyName = normalized;
      currentKey = ak;
      currentRecordId = ids.get(0);
      boolean dup = ids.size() > 1;
      return copyRecordToBuf(currentRecordId, buf, dup);
    }

    @Override
    public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
      if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
        if (mode != CblOpenMode.OUTPUT) {
          return "48";
        }
      } else {
        if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.IO) {
          return "48";
        }
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }
      lastReadRecordId = -1;

      int actualLen = spec.isVariableLength() ? writeLen : spec.recordLength();
      byte[] rec = new byte[actualLen];
      Arrays.fill(rec, (byte) 0x20);
      System.arraycopy(buf, 0, rec, 0, Math.min(actualLen, buf.length));

      ByteKey pk = extractKey(rec, primarySpec);
      if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL
          && lastWrittenPrimaryKey != null
          && pk.compareTo(lastWrittenPrimaryKey) < 0) {
        return "21";
      }
      if (primaryIndex.containsKey(pk)) {
        return "22";
      }

      // Check non-duplicate alternate keys before mutating state.
      Map<String, ByteKey> altKeys = new LinkedHashMap<>();
      for (Map.Entry<String, CblFileSpec.KeySpec> e : altKeySpecs.entrySet()) {
        ByteKey ak = extractKey(rec, e.getValue());
        altKeys.put(e.getKey(), ak);
        if (!e.getValue().withDuplicates()) {
          List<Integer> existing = altIndexes.get(e.getKey()).get(ak);
          if (existing != null && !existing.isEmpty()) {
            return "22";
          }
        }
      }

      int id = nextRecordId++;
      records.put(id, rec);
      primaryIndex.put(pk, id);
      boolean dupAltCreated = false;
      for (Map.Entry<String, ByteKey> e : altKeys.entrySet()) {
        List<Integer> list =
            altIndexes.get(e.getKey()).computeIfAbsent(e.getValue(), k -> new ArrayList<>());
        list.add(id);
        if (altKeySpecs.get(e.getKey()).withDuplicates() && list.size() > 1) {
          dupAltCreated = true;
        }
      }
      lastWrittenPrimaryKey = pk;
      dirty = true;
      if (!persist()) {
        return "30";
      }
      return dupAltCreated ? "02" : "00";
    }

    @Override
    public String rewrite(byte[] buf) {
      return rewrite(buf, spec.recordLength());
    }

    @Override
    public String rewrite(byte[] buf, int writeLen) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      if (!isValidRecordLength(spec, writeLen, buf.length)) {
        return "44";
      }

      int actualLen = spec.isVariableLength() ? writeLen : spec.recordLength();
      byte[] newRec = new byte[actualLen];
      Arrays.fill(newRec, (byte) 0x20);
      System.arraycopy(buf, 0, newRec, 0, Math.min(actualLen, buf.length));
      ByteKey newPk = extractKey(newRec, primarySpec);

      Integer targetId;
      if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
        if (lastReadRecordId < 0 || !records.containsKey(lastReadRecordId)) {
          return "43";
        }
        ByteKey oldPk = extractKey(records.get(lastReadRecordId), primarySpec);
        if (!oldPk.equals(newPk)) {
          return "21";
        }
        targetId = lastReadRecordId;
      } else {
        targetId = primaryIndex.get(newPk);
        if (targetId == null) {
          return "23";
        }
      }

      // Check non-duplicate alternate keys against other records before mutating.
      Map<String, ByteKey> newAltKeys = new LinkedHashMap<>();
      for (Map.Entry<String, CblFileSpec.KeySpec> e : altKeySpecs.entrySet()) {
        ByteKey ak = extractKey(newRec, e.getValue());
        newAltKeys.put(e.getKey(), ak);
        if (!e.getValue().withDuplicates()) {
          List<Integer> existing = altIndexes.get(e.getKey()).get(ak);
          if (existing != null) {
            for (int otherId : existing) {
              if (otherId != targetId) {
                return "22";
              }
            }
          }
        }
      }

      byte[] oldRec = records.get(targetId);
      for (Map.Entry<String, CblFileSpec.KeySpec> e : altKeySpecs.entrySet()) {
        ByteKey oldAk = extractKey(oldRec, e.getValue());
        TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(e.getKey());
        List<Integer> list = idx.get(oldAk);
        if (list != null) {
          list.remove(targetId);
          if (list.isEmpty()) {
            idx.remove(oldAk);
          }
        }
      }

      records.put(targetId, newRec);
      boolean dupAltExists = false;
      for (Map.Entry<String, ByteKey> e : newAltKeys.entrySet()) {
        List<Integer> list =
            altIndexes.get(e.getKey()).computeIfAbsent(e.getValue(), k -> new ArrayList<>());
        list.add(targetId);
        list.sort(Integer::compareTo);
        if (altKeySpecs.get(e.getKey()).withDuplicates() && list.size() > 1) {
          dupAltExists = true;
        }
      }

      lastReadRecordId = -1;
      dirty = true;
      if (!persist()) {
        return "30";
      }
      return dupAltExists ? "02" : "00";
    }

    @Override
    public String delete(byte[] buf) {
      if (mode != CblOpenMode.IO) {
        return "49";
      }
      Integer targetId;
      if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
        if (lastReadRecordId < 0 || !records.containsKey(lastReadRecordId)) {
          return "43";
        }
        targetId = lastReadRecordId;
      } else {
        ByteKey pk = extractKey(buf, primarySpec);
        targetId = primaryIndex.get(pk);
        if (targetId == null) {
          return "23";
        }
      }

      byte[] oldRec = records.remove(targetId);
      if (oldRec != null) {
        primaryIndex.remove(extractKey(oldRec, primarySpec));
        for (Map.Entry<String, CblFileSpec.KeySpec> e : altKeySpecs.entrySet()) {
          ByteKey oldAk = extractKey(oldRec, e.getValue());
          TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(e.getKey());
          List<Integer> list = idx.get(oldAk);
          if (list != null) {
            list.remove(targetId);
            if (list.isEmpty()) {
              idx.remove(oldAk);
            }
          }
        }
      }
      if (currentRecordId == targetId) {
        pendingCurrent = false;
      }
      lastReadRecordId = -1;
      dirty = true;
      if (!persist()) {
        return "30";
      }
      return "00";
    }

    @Override
    public String startIndexed(byte[] buf, String keyName, CblStartOp op) {
      if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
        return "47";
      }
      if (spec.accessMode() == CblFileSpec.AccessMode.RANDOM) {
        return "30";
      }
      lastReadRecordId = -1;
      String normalized = normalizeKeyName(keyName);

      if (normalized == null) {
        ByteKey target = extractKey(buf, primarySpec);
        Map.Entry<ByteKey, Integer> found =
            switch (op) {
              case EQUAL -> {
                Integer id = primaryIndex.get(target);
                yield id != null ? Map.entry(target, id) : null;
              }
              case GREATER -> primaryIndex.higherEntry(target);
              case GREATER_EQUAL -> primaryIndex.ceilingEntry(target);
              case LESS -> primaryIndex.lowerEntry(target);
              case LESS_EQUAL -> primaryIndex.floorEntry(target);
            };
        if (found == null) {
          pendingCurrent = false;
          positionedBeforeStart = false;
          atEof = true;
          currentKey = null;
          return "23";
        }
        activeKeyName = null;
        currentKey = found.getKey();
        currentRecordId = found.getValue();
        positionedBeforeStart = false;
        pendingCurrent = true;
        atEof = false;
        return "00";
      }

      CblFileSpec.KeySpec ks = altKeySpecs.get(normalized);
      TreeMap<ByteKey, List<Integer>> idx = altIndexes.get(normalized);
      if (ks == null || idx == null) {
        return "30";
      }
      ByteKey target = extractKey(buf, ks);
      Map.Entry<ByteKey, List<Integer>> found =
          switch (op) {
            case EQUAL -> {
              List<Integer> ids = idx.get(target);
              yield (ids != null && !ids.isEmpty()) ? Map.entry(target, ids) : null;
            }
            case GREATER -> idx.higherEntry(target);
            case GREATER_EQUAL -> idx.ceilingEntry(target);
            case LESS -> idx.lowerEntry(target);
            case LESS_EQUAL -> idx.floorEntry(target);
          };
      if (found == null || found.getValue().isEmpty()) {
        pendingCurrent = false;
        positionedBeforeStart = false;
        atEof = true;
        currentKey = null;
        return "23";
      }
      activeKeyName = normalized;
      currentKey = found.getKey();
      boolean pickLast = (op == CblStartOp.LESS || op == CblStartOp.LESS_EQUAL);
      List<Integer> ids = found.getValue();
      currentRecordId = pickLast ? ids.get(ids.size() - 1) : ids.get(0);
      positionedBeforeStart = false;
      pendingCurrent = true;
      atEof = false;
      return "00";
    }

    @Override
    public int lastReadLength() {
      return lastReadLength;
    }

    @Override
    public String close() {
      lastReadRecordId = -1;
      if (dirty && !persist()) {
        return "30";
      }
      return "00";
    }

    @Override
    public void closeQuietly() {
      lastReadRecordId = -1;
      if (dirty) {
        persist();
      }
    }
  }
}
