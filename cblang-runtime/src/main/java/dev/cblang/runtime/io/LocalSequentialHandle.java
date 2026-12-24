package dev.cblang.runtime.io;

import dev.cblang.runtime.data.CblEncoding;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/**
 * Package-private {@link CblFileHandle} for fixed and variable-length binary {@code SEQUENTIAL}.
 */
final class LocalSequentialHandle implements CblFileHandle {
  private final CblFileSpec spec;
  private final boolean variableLength;
  private final int recLen;
  private final CblOpenMode mode;
  private final CblEncoding encoding;
  private boolean atEof;
  private long lastReadPos = -1L;
  private int lastReadLength = -1;
  private int lastPhysicalReadLength = -1;
  private RandomAccessFile raf;

  LocalSequentialHandle(CblFileSpec spec, CblOpenMode mode, RandomAccessFile raf) {
    this(spec, mode, raf, CblEncoding.ASCII);
  }

  LocalSequentialHandle(
      CblFileSpec spec, CblOpenMode mode, RandomAccessFile raf, CblEncoding encoding) {
    this.spec = spec;
    this.variableLength = spec.isVariableLength();
    this.recLen = spec.recordLength();
    this.mode = mode;
    this.encoding = encoding == null ? CblEncoding.ASCII : encoding;
    this.raf = raf;
  }

  @Override
  public String read(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      lastReadPos = -1L;
      return "47";
    }
    if (atEof) {
      lastReadPos = -1L;
      return "46";
    }
    lastReadPos = -1L;
    if (buf == null) {
      return "30";
    }
    try {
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
          raf.seek(pos);
          return "30";
        }
        int effectiveLen = Math.min(len, spec.maxRecordLength());
        int toCopy = Math.min(effectiveLen, buf.length);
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
          Arrays.fill(buf, toCopy, buf.length, encoding.spaceByte());
        }
        lastReadPos = pos;
        lastReadLength = effectiveLen;
        lastPhysicalReadLength = len;
        return (len < spec.minRecordLength() || len > spec.maxRecordLength()) ? "04" : "00";
      }
      int targetWidth = Math.min(recLen, buf.length);
      int total = 0;
      while (total < targetWidth) {
        int r = raf.read(buf, total, targetWidth - total);
        if (r < 0) {
          break;
        }
        total += r;
      }
      int skipped = 0;
      if (targetWidth < recLen && total == targetWidth) {
        long remaining = recLen - targetWidth;
        long available = Math.max(0L, raf.length() - raf.getFilePointer());
        skipped = (int) Math.min(remaining, available);
        if (skipped > 0) {
          raf.seek(raf.getFilePointer() + skipped);
        }
      }
      int recordBytesRead = total + skipped;
      if (recordBytesRead == 0) {
        atEof = true;
        return "10";
      }
      if (total < targetWidth) {
        Arrays.fill(buf, total, targetWidth, encoding.spaceByte());
      }
      lastReadPos = pos;
      lastReadLength = recordBytesRead;
      lastPhysicalReadLength = recordBytesRead;
      if (recordBytesRead < recLen) {
        return "04";
      }
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String readPrevious(byte[] buf) {
    lastReadPos = -1L;
    return "30";
  }

  private void writeFixedPadded(byte[] buf, int writeLen) throws IOException {
    int copyLen = Math.min(Math.max(0, writeLen), Math.min(recLen, buf.length));
    if (copyLen > 0) {
      raf.write(buf, 0, copyLen);
    }
    if (copyLen < recLen) {
      byte[] pad = new byte[recLen - copyLen];
      Arrays.fill(pad, encoding.spaceByte());
      raf.write(pad);
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, CblAdvancing advancing, int lines) {
    return writeBinary(buf, writeLen);
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    return writeBinary(buf, writeLen);
  }

  private String writeBinary(byte[] buf, int writeLen) {
    lastReadPos = -1L;
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
      return "48";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    long posBefore = -1L;
    long lenBefore = -1L;
    try {
      posBefore = raf.getFilePointer();
      lenBefore = raf.length();
      if (variableLength) {
        raf.writeInt(writeLen);
        if (writeLen > 0) {
          raf.write(buf, 0, writeLen);
        }
        return "00";
      }
      writeFixedPadded(buf, writeLen);
      return "00";
    } catch (IOException e) {
      if (posBefore >= 0L && lenBefore >= 0L) {
        try {
          raf.setLength(lenBefore);
          raf.seek(posBefore);
        } catch (IOException ignored) {
        }
      }
      return "30";
    }
  }

  @Override
  public String rewrite(byte[] buf) {
    return rewrite(
        buf,
        variableLength ? (lastPhysicalReadLength >= 0 ? lastPhysicalReadLength : recLen) : recLen);
  }

  @Override
  public String rewrite(byte[] buf, int writeLen) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    if (lastReadPos < 0L) {
      return "43";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      if (variableLength) {
        if (writeLen != lastPhysicalReadLength) {
          return "44";
        }
        raf.seek(lastReadPos + 4L);
        if (writeLen > 0) {
          raf.write(buf, 0, writeLen);
        }
      } else {
        if (recLen != lastPhysicalReadLength) {
          return "44";
        }
        raf.seek(lastReadPos);
        writeFixedPadded(buf, writeLen);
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
    RandomAccessFile f = raf;
    raf = null;
    LocalFileBackend.closeSilently(null, null, f);
  }
}
