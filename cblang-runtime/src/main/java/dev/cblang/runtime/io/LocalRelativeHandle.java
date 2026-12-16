package dev.cblang.runtime.io;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/** Package-private {@link CblFileHandle} for local {@code RELATIVE} (RRDS) files. */
final class LocalRelativeHandle implements CblFileHandle {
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
    long len = raf.length();
    if (len <= LocalFileBackend.RELATIVE_HEADER_BYTES) {
      return 0L;
    }
    return (len - LocalFileBackend.RELATIVE_HEADER_BYTES) / slotStride;
  }

  private int readSlotOccupancy(long slot) throws IOException {
    if (slot <= 0L || slot > slotCount()) {
      return 0;
    }
    raf.seek(slotOffset(slot));
    int occ = raf.read();
    if (occ == 0 || occ == 1) {
      return occ;
    }
    return -1;
  }

  private String loadSlot(long slot, byte[] buf) throws IOException {
    if (buf == null) {
      return "30";
    }
    long offset = slotOffset(slot);
    raf.seek(offset + 1L);
    int actualLen = raf.readInt();
    if (actualLen < 0 || actualLen > slotRecLen) {
      return "39";
    }
    if (!spec.isVariableLength() && actualLen != slotRecLen) {
      return "39";
    }
    if (offset + 5L + actualLen > raf.length()) {
      return "39";
    }
    int toRead = Math.min(actualLen, buf.length);
    int total = 0;
    while (total < toRead) {
      int r = raf.read(buf, total, toRead - total);
      if (r < 0) {
        return "39";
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
      Arrays.fill(slotBuf, 5, slotBuf.length, (byte) 0x20);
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
        int occ = readSlotOccupancy(s);
        if (occ < 0) {
          return "39";
        }
        if (occ == 1) {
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
        int occ = readSlotOccupancy(s);
        if (occ < 0) {
          return "39";
        }
        if (occ == 1) {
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
      int occ = readSlotOccupancy(relKey);
      if (occ < 0) {
        return "39";
      }
      if (occ == 0) {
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
    if (mode != CblOpenMode.OUTPUT) {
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
      int occ = readSlotOccupancy(relKey);
      if (occ < 0) {
        return "39";
      }
      if (occ == 1) {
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
      int occ = readSlotOccupancy(relKey);
      if (occ < 0) {
        return "39";
      }
      if (occ == 0) {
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
      int occ = readSlotOccupancy(relKey);
      if (occ < 0) {
        return "39";
      }
      if (occ == 0) {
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
          int occ = readSlotOccupancy(relKey);
          if (occ < 0) {
            return "39";
          }
          if (occ == 1) {
            found = relKey;
          }
        }
        case GREATER -> {
          if (relKey < count) {
            long start = relKey < 1L ? 1L : relKey + 1L;
            for (long s = start; s <= count; s++) {
              int occ = readSlotOccupancy(s);
              if (occ < 0) {
                return "39";
              }
              if (occ == 1) {
                found = s;
                break;
              }
            }
          }
        }
        case GREATER_EQUAL -> {
          for (long s = Math.max(1L, relKey); s <= count; s++) {
            int occ = readSlotOccupancy(s);
            if (occ < 0) {
              return "39";
            }
            if (occ == 1) {
              found = s;
              break;
            }
          }
        }
        case LESS -> {
          if (relKey > 1L) {
            long start = Math.min(count, relKey - 1L);
            for (long s = start; s >= 1L; s--) {
              int occ = readSlotOccupancy(s);
              if (occ < 0) {
                return "39";
              }
              if (occ == 1) {
                found = s;
                break;
              }
            }
          }
        }
        case LESS_EQUAL -> {
          for (long s = Math.min(count, relKey); s >= 1L; s--) {
            int occ = readSlotOccupancy(s);
            if (occ < 0) {
              return "39";
            }
            if (occ == 1) {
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
