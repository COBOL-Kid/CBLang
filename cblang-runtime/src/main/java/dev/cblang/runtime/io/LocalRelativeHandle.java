package dev.cblang.runtime.io;

import dev.cblang.runtime.data.CblEncoding;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/** Package-private {@link CblFileHandle} for local {@code RELATIVE} (RRDS) files. */
final class LocalRelativeHandle implements CblFileHandle {
  private final CblFileSpec spec;
  private final CblOpenMode mode;
  private final int slotRecLen;
  private final long slotStride;
  private final boolean enforceMinLength;
  private final CblEncoding encoding;
  private RandomAccessFile raf;

  private long cursorSlot = 0L;
  private long pendingStartSlot = -1L;
  private long lastReadSlot = -1L;
  private long lastRelativeKey = -1L;
  private int lastReadLength = -1;
  private long nextWriteSlot = 1L;
  private boolean atEof;

  LocalRelativeHandle(
      CblFileSpec spec,
      CblOpenMode mode,
      RandomAccessFile raf,
      int slotRecLen,
      boolean enforceMinLength) {
    this(spec, mode, raf, slotRecLen, enforceMinLength, CblEncoding.ASCII);
  }

  LocalRelativeHandle(
      CblFileSpec spec,
      CblOpenMode mode,
      RandomAccessFile raf,
      int slotRecLen,
      boolean enforceMinLength,
      CblEncoding encoding) {
    this.spec = spec;
    this.mode = mode;
    this.raf = raf;
    this.slotRecLen = slotRecLen;
    this.slotStride = 1L + 4L + slotRecLen;
    this.enforceMinLength = enforceMinLength;
    this.encoding = encoding == null ? CblEncoding.ASCII : encoding;
  }

  private long slotOffset(long slot) {
    if (slot <= 0L) {
      throw new ArithmeticException("Relative slot must be positive: " + slot);
    }
    // Compute end offset first to ensure it does not overflow Long.MAX_VALUE /
    // RandomAccessFile.length().
    long endOffset =
        Math.addExact(LocalFileBackend.RELATIVE_HEADER_BYTES, Math.multiplyExact(slot, slotStride));
    return endOffset - slotStride;
  }

  private long slotCount() throws IOException {
    long dataLen = raf.length() - LocalFileBackend.RELATIVE_HEADER_BYTES;
    if (dataLen < 0 || dataLen % slotStride != 0) {
      throw new IOException("Truncated relative file");
    }
    return dataLen / slotStride;
  }

  void initExtendNextSlot() throws IOException {
    long highestOccupied = 0L;
    for (long s = slotCount(); s >= 1L; s--) {
      if (isSlotOccupied(s)) {
        highestOccupied = s;
        break;
      }
    }
    nextWriteSlot = highestOccupied + 1L;
  }

  @Override
  public long nextSequentialWriteSlot() {
    return nextWriteSlot;
  }

  private boolean isSlotOccupied(long slot) throws IOException {
    if (slot <= 0L || slot > slotCount()) {
      return false;
    }
    raf.seek(slotOffset(slot));
    return switch (raf.read()) {
      case 0 -> false;
      case 1 -> true;
      default -> throw new IOException("Invalid relative slot occupancy at " + slot);
    };
  }

  private String loadSlot(long slot, byte[] buf) throws IOException {
    if (buf == null) {
      return "30";
    }
    long offset = slotOffset(slot);
    raf.seek(offset + 1L);
    int actualLen = raf.readInt();
    // Fixed-length CBLR v1 files from earlier versions may store bounded shorter payload lengths;
    // keep reading them space-padded while still rejecting negative, oversized, or truncated slots.
    if (actualLen < 0
        || actualLen > slotRecLen
        || (enforceMinLength && actualLen < spec.minRecordLength())
        || offset + 5L + actualLen > raf.length()) {
      return "30";
    }
    int total = Math.min(actualLen, buf.length);
    raf.readFully(buf, 0, total);
    if (total < buf.length) {
      Arrays.fill(buf, total, buf.length, encoding.spaceByte());
    }
    cursorSlot = slot;
    lastReadSlot = slot;
    lastRelativeKey = slot;
    lastReadLength = actualLen;
    pendingStartSlot = -1L;
    atEof = false;
    if (spec.isVariableLength()
        && (actualLen < spec.minRecordLength() || actualLen > spec.maxRecordLength())) {
      return "04";
    }
    return "00";
  }

  private void storeSlot(long slot, byte[] buf, int writeLen) throws IOException {
    int copyLen = Math.min(Math.max(0, writeLen), slotRecLen);
    int storedLen = spec.isVariableLength() ? copyLen : slotRecLen;
    byte[] slotBuf = new byte[(int) slotStride];
    slotBuf[0] = 1;
    slotBuf[1] = (byte) (storedLen >>> 24);
    slotBuf[2] = (byte) (storedLen >>> 16);
    slotBuf[3] = (byte) (storedLen >>> 8);
    slotBuf[4] = (byte) storedLen;
    if (!spec.isVariableLength()) {
      Arrays.fill(slotBuf, 5, slotBuf.length, encoding.spaceByte());
    }
    if (copyLen > 0) {
      System.arraycopy(buf, 0, slotBuf, 5, Math.min(copyLen, buf.length));
    }
    raf.seek(slotOffset(slot));
    raf.write(slotBuf);
  }

  @Override
  public String read(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      lastReadSlot = -1L;
      return "47";
    }
    if (atEof) {
      lastReadSlot = -1L;
      return "46";
    }
    lastReadSlot = -1L;
    if (buf == null) {
      return "30";
    }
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
      lastReadSlot = -1L;
      return "47";
    }
    if (atEof) {
      lastReadSlot = -1L;
      return "46";
    }
    lastReadSlot = -1L;
    if (buf == null) {
      return "30";
    }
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
      lastReadSlot = -1L;
      return "47";
    }
    lastReadSlot = -1L;
    if (buf == null) {
      return "30";
    }
    pendingStartSlot = -1L;
    try {
      slotOffset(relKey);
      if (!isSlotOccupied(relKey)) {
        atEof = true;
        return "23";
      }
      return loadSlot(relKey, buf);
    } catch (ArithmeticException e) {
      atEof = true;
      return "23";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    lastReadSlot = -1L;
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
      return "48";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      long slot = nextWriteSlot;
      storeSlot(slot, buf, writeLen);
      nextWriteSlot = slot + 1L;
      lastRelativeKey = slot;
      return "00";
    } catch (ArithmeticException e) {
      return "24";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String writeRelative(byte[] buf, int writeLen, long relKey) {
    lastReadSlot = -1L;
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.IO) {
      return "48";
    }
    try {
      slotOffset(relKey);
    } catch (ArithmeticException e) {
      return "24";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      if (isSlotOccupied(relKey)) {
        return "22";
      }
      storeSlot(relKey, buf, writeLen);
      lastRelativeKey = relKey;
      return "00";
    } catch (ArithmeticException e) {
      return "24";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String rewrite(byte[] buf) {
    return rewrite(
        buf, spec.isVariableLength() && lastReadLength >= 0 ? lastReadLength : slotRecLen);
  }

  @Override
  public String rewrite(byte[] buf, int writeLen) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    if (lastReadSlot <= 0L) {
      return "43";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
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
    lastReadSlot = -1L;
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      slotOffset(relKey);
      if (!isSlotOccupied(relKey)) {
        return "23";
      }
      storeSlot(relKey, buf, writeLen);
      return "00";
    } catch (ArithmeticException e) {
      return "23";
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
    lastReadSlot = -1L;
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    try {
      slotOffset(relKey);
      if (!isSlotOccupied(relKey)) {
        return "23";
      }
      raf.seek(slotOffset(relKey));
      raf.writeByte(0);
      return "00";
    } catch (ArithmeticException e) {
      return "23";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String startRelative(long relKey, CblStartOp op) {
    lastReadSlot = -1L;
    pendingStartSlot = -1L;
    atEof = true;
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      return "47";
    }
    if (spec.accessMode() == CblFileSpec.AccessMode.RANDOM || op == null) {
      return "30";
    }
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
          if (relKey < count) {
            long start = relKey < 1L ? 1L : relKey + 1L;
            for (long s = start; s <= count; s++) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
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
          if (relKey > 1L) {
            long start = Math.min(count, relKey - 1L);
            for (long s = start; s >= 1L; s--) {
              if (isSlotOccupied(s)) {
                found = s;
                break;
              }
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
    LocalFileBackend.closeSilently(null, null, f);
  }
}
