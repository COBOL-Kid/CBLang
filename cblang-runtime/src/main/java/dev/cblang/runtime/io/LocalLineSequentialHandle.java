package dev.cblang.runtime.io;

import dev.cblang.runtime.data.CblEncoding;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Arrays;

/** Package-private {@link CblFileHandle} for {@code LINE SEQUENTIAL} local text files. */
final class LocalLineSequentialHandle implements CblFileHandle {
  enum CarriageState {
    START_OF_FILE,
    AFTER_RECORD,
    AT_NEW_LINE,
    AFTER_CR,
    INHERITED_RECORD,
    INHERITED_CR
  }

  private final CblFileSpec spec;
  private final int recLen;
  private final CblOpenMode mode;
  private final CblEncoding encoding;
  private boolean atEof;
  private CarriageState carriage;
  private int lastReadLength = -1;
  private int peekedChar = -2;
  private BufferedReader reader;
  private BufferedWriter writer;

  LocalLineSequentialHandle(
      CblFileSpec spec,
      CblOpenMode mode,
      BufferedReader reader,
      BufferedWriter writer,
      CarriageState initialCarriage) {
    this(spec, mode, reader, writer, initialCarriage, CblEncoding.ASCII);
  }

  LocalLineSequentialHandle(
      CblFileSpec spec,
      CblOpenMode mode,
      BufferedReader reader,
      BufferedWriter writer,
      CarriageState initialCarriage,
      CblEncoding encoding) {
    this.spec = spec;
    this.recLen = spec.recordLength();
    this.mode = mode;
    this.encoding = encoding == null ? CblEncoding.ASCII : encoding;
    this.reader = reader;
    this.writer = writer;
    this.carriage = initialCarriage;
  }

  private int nextChar() throws IOException {
    if (peekedChar != -2) {
      int ch = peekedChar;
      peekedChar = -2;
      return ch;
    }
    return reader.read();
  }

  private int peekChar() throws IOException {
    if (peekedChar == -2) {
      peekedChar = reader.read();
    }
    return peekedChar;
  }

  private record ReadLineResult(int cappedLength, boolean exceededMax) {}

  private ReadLineResult readNextRecord(byte[] prefix, int targetWidth, int maxAllowed)
      throws IOException {
    int c = nextChar();
    if (c < 0) {
      return null;
    }
    if (c == '\f') {
      int next = peekChar();
      if (next < 0 || next == '\f') {
        return new ReadLineResult(0, false);
      }
      if (next == '\n' || next == '\r') {
        int term = nextChar();
        if (term == '\r' && peekChar() == '\n') {
          nextChar();
        }
        return new ReadLineResult(0, false);
      }
      // Leading form-feed from AFTER ADVANCING PAGE prefixes the next record.
      c = nextChar();
    }
    int cappedLen = 0;
    boolean exceededMax = false;
    while (c >= 0 && c != '\n' && c != '\r' && c != '\f') {
      if (cappedLen < targetWidth) {
        prefix[cappedLen] = encoding.encodeChar((char) c);
      }
      if (cappedLen < maxAllowed) {
        cappedLen++;
      } else {
        exceededMax = true;
      }
      c = nextChar();
    }
    if (c == '\r' && peekChar() == '\n') {
      nextChar();
    }
    return new ReadLineResult(cappedLen, exceededMax);
  }

  @Override
  public String read(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      return "47";
    }
    if (atEof) {
      return "46";
    }
    if (buf == null) {
      return "30";
    }
    try {
      int maxAllowed = spec.isVariableLength() ? spec.maxRecordLength() : recLen;
      int targetWidth = Math.min(maxAllowed, buf.length);
      byte[] prefix = targetWidth > 0 ? new byte[targetWidth] : null;
      ReadLineResult line = readNextRecord(prefix, targetWidth, maxAllowed);
      if (line == null) {
        atEof = true;
        return "10";
      }
      int n = Math.min(line.cappedLength(), targetWidth);
      if (n > 0) {
        System.arraycopy(prefix, 0, buf, 0, n);
      }
      if (n < targetWidth) {
        Arrays.fill(buf, n, targetWidth, encoding.spaceByte());
      }
      lastReadLength = line.cappedLength();
      if (spec.isVariableLength()
          && (line.cappedLength() < spec.minRecordLength() || line.exceededMax())) {
        return "04";
      }
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  private boolean isAfterRecord() {
    return carriage == CarriageState.AFTER_RECORD || carriage == CarriageState.INHERITED_RECORD;
  }

  private boolean isAfterCr() {
    return carriage == CarriageState.AFTER_CR || carriage == CarriageState.INHERITED_CR;
  }

  private boolean hasPendingOwnLineTerminator() {
    return carriage == CarriageState.AFTER_RECORD || carriage == CarriageState.AFTER_CR;
  }

  private void writeLineBytes(byte[] buf, int end) throws IOException {
    for (int i = 0; i < end; i++) {
      writer.write(encoding.decodeByte(buf[i]));
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, CblAdvancing advancing, int lines) {
    if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
      return "48";
    }
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      int maxAllowed = spec.isVariableLength() ? spec.maxRecordLength() : recLen;
      int end = Math.min(Math.max(0, writeLen), Math.min(maxAllowed, buf.length));
      byte space = encoding.spaceByte();
      while (end > 0 && buf[end - 1] == space) {
        end--;
      }
      CblAdvancing adv = advancing == null ? CblAdvancing.NONE : advancing;
      switch (adv) {
        case NONE -> {
          if (isAfterRecord() || (carriage == CarriageState.INHERITED_CR && end == 0)) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          carriage = CarriageState.AFTER_RECORD;
        }
        case BEFORE_PAGE -> {
          if (isAfterRecord()) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          writer.write('\f');
          carriage = CarriageState.AT_NEW_LINE;
        }
        case BEFORE_LINES -> {
          if (isAfterRecord()) {
            writer.write('\n');
          }
          writeLineBytes(buf, end);
          int n = Math.max(0, lines);
          if (n == 0) {
            writer.write('\r');
            carriage = CarriageState.AFTER_CR;
          } else {
            for (int i = 0; i < n; i++) {
              writer.write('\n');
            }
            carriage = CarriageState.AT_NEW_LINE;
          }
        }
        case AFTER_PAGE -> {
          if (isAfterRecord()) {
            writer.write('\n');
          }
          writer.write('\f');
          writeLineBytes(buf, end);
          carriage = CarriageState.AFTER_RECORD;
        }
        case AFTER_LINES -> {
          int n = Math.max(0, lines);
          if (n == 0) {
            if (isAfterRecord()) {
              writer.write('\r');
            }
          } else {
            int nl = (carriage == CarriageState.START_OF_FILE) ? (n - 1) : n;
            for (int i = 0; i < nl; i++) {
              writer.write('\n');
            }
          }
          writeLineBytes(buf, end);
          carriage = CarriageState.AFTER_RECORD;
        }
      }
      return "00";
    } catch (IOException e) {
      return "30";
    }
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    if (beforeAdv == -2) {
      return write(buf, writeLen, CblAdvancing.AFTER_LINES, 0);
    }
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
    if (buf == null || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)) {
      return "44";
    }
    try {
      if (isAfterRecord() || isAfterCr()) {
        writer.write('\n');
      }
      for (int i = 0; i < beforeAdv; i++) {
        writer.write('\n');
      }
      int maxAllowed = spec.isVariableLength() ? spec.maxRecordLength() : recLen;
      int end = Math.min(Math.max(0, writeLen), Math.min(maxAllowed, buf.length));
      byte space = encoding.spaceByte();
      while (end > 0 && buf[end - 1] == space) {
        end--;
      }
      writeLineBytes(buf, end);
      for (int i = 0; i < afterAdv; i++) {
        writer.write('\n');
      }
      carriage = afterAdv > 0 ? CarriageState.AT_NEW_LINE : CarriageState.AFTER_RECORD;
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
        try {
          if (hasPendingOwnLineTerminator()) {
            carriage = CarriageState.AT_NEW_LINE;
            w.write('\n');
          }
        } finally {
          w.close();
        }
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
    if (w != null && hasPendingOwnLineTerminator()) {
      carriage = CarriageState.AT_NEW_LINE;
      try {
        w.write('\n');
      } catch (IOException ignored) {
      }
    }
    LocalFileBackend.closeSilently(r, w, null);
  }
}
