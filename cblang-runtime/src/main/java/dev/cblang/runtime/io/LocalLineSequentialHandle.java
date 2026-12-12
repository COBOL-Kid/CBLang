package dev.cblang.runtime.io;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Arrays;

/** Package-private {@link CblFileHandle} for {@code LINE SEQUENTIAL} local text files. */
final class LocalLineSequentialHandle implements CblFileHandle {
  private final int recLen;
  private final CblOpenMode mode;
  private boolean atEof;
  private boolean atFreshLine;
  private boolean afterCarriageReturn;
  private boolean needCloseNewline;
  private int lastReadLength = -1;
  private BufferedReader reader;
  private BufferedWriter writer;

  LocalLineSequentialHandle(
      CblFileSpec spec,
      CblOpenMode mode,
      BufferedReader reader,
      BufferedWriter writer,
      boolean atFreshLine) {
    this.recLen = spec.recordLength();
    this.mode = mode;
    this.reader = reader;
    this.writer = writer;
    this.atFreshLine = atFreshLine;
  }

  @Override
  public String read(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      return "47";
    }
    if (atEof) {
      return "46";
    }
    try {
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
    } catch (IOException e) {
      return "30";
    }
  }

  private void writeLineBytes(byte[] buf, int end) throws IOException {
    for (int i = 0; i < end; i++) {
      writer.write(buf[i] & 0xFF);
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, CblAdvancing advancing, int lines) {
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
      return "48";
    }
    try {
      int end = Math.min(Math.max(0, writeLen), Math.min(recLen, buf.length));
      while (end > 0 && buf[end - 1] == (byte) 0x20) {
        end--;
      }
      CblAdvancing adv = advancing == null ? CblAdvancing.NONE : advancing;
      switch (adv) {
        case NONE -> {
          if (!atFreshLine && !afterCarriageReturn) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          atFreshLine = false;
          afterCarriageReturn = false;
          needCloseNewline = true;
        }
        case BEFORE_PAGE -> {
          if (!atFreshLine && !afterCarriageReturn) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          writer.write('\f');
          atFreshLine = true;
          afterCarriageReturn = false;
          needCloseNewline = false;
        }
        case BEFORE_LINES -> {
          if (!atFreshLine && !afterCarriageReturn) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          int n = Math.max(0, lines);
          if (n == 0) {
            writer.write('\r');
            atFreshLine = false;
            afterCarriageReturn = true;
            needCloseNewline = true;
          } else {
            for (int i = 0; i < n; i++) {
              writer.write('\n');
            }
            atFreshLine = true;
            afterCarriageReturn = false;
            needCloseNewline = false;
          }
        }
        case AFTER_PAGE -> {
          if (!atFreshLine && !afterCarriageReturn) {
            writer.write('\n');
          }
          writer.write('\f');
          writeLineBytes(buf, end);
          atFreshLine = false;
          afterCarriageReturn = false;
          needCloseNewline = true;
        }
        case AFTER_LINES -> {
          int n = Math.max(0, lines);
          if (n == 0) {
            if (!atFreshLine && !afterCarriageReturn) {
              writer.write('\r');
            }
          } else {
            int nl = atFreshLine ? (n - 1) : n;
            for (int i = 0; i < nl; i++) {
              writer.write('\n');
            }
          }
          writeLineBytes(buf, end);
          atFreshLine = false;
          afterCarriageReturn = false;
          needCloseNewline = true;
        }
      }
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    if (beforeAdv < 0) {
      return write(buf, writeLen, CblAdvancing.AFTER_PAGE, 1);
    }
    if (afterAdv < 0) {
      return write(buf, writeLen, CblAdvancing.BEFORE_PAGE, 1);
    }
    if (beforeAdv == 0 && afterAdv == 1) {
      return write(buf, writeLen, CblAdvancing.NONE, 1);
    }
    if (beforeAdv > 0 && afterAdv == 1) {
      return write(buf, writeLen, CblAdvancing.AFTER_LINES, beforeAdv + 1);
    }
    if (beforeAdv == 0) {
      return write(buf, writeLen, CblAdvancing.BEFORE_LINES, afterAdv);
    }
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
      return "48";
    }
    try {
      if (!atFreshLine) {
        writer.write('\n');
      }
      for (int i = 0; i < beforeAdv; i++) {
        writer.write('\n');
      }
      int end = Math.min(Math.max(0, writeLen), Math.min(recLen, buf.length));
      while (end > 0 && buf[end - 1] == (byte) 0x20) {
        end--;
      }
      writeLineBytes(buf, end);
      for (int i = 0; i < afterAdv; i++) {
        writer.write('\n');
      }
      atFreshLine = afterAdv > 0;
      afterCarriageReturn = false;
      needCloseNewline = !atFreshLine;
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String rewrite(byte[] buf) {
    return rewrite(buf, recLen);
  }

  @Override
  public String rewrite(byte[] buf, int writeLen) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    return "43";
  }

  @Override
  public int lastReadLength() {
    return lastReadLength;
  }

  @Override
  public String close() {
    atEof = false;
    try {
      if (reader != null) {
        BufferedReader r = reader;
        reader = null;
        r.close();
      }
      if (writer != null) {
        BufferedWriter w = writer;
        writer = null;
        if (needCloseNewline) {
          needCloseNewline = false;
          w.write('\n');
        }
        w.close();
      }
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public void closeQuietly() {
    atEof = false;
    BufferedReader r = reader;
    BufferedWriter w = writer;
    reader = null;
    writer = null;
    if (w != null && needCloseNewline) {
      needCloseNewline = false;
      try {
        w.write('\n');
      } catch (IOException ignored) {
      }
    }
    LocalFileBackend.closeSilently(r, w, null);
  }
}
