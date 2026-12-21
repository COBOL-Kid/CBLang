package dev.cblang.runtime.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Per-context console I/O helper for COBOL {@code ACCEPT} / {@code DISPLAY} and static {@code
 * ACCEPT FROM} date/time helpers.
 */
public final class CblConsole {
  private static final Object STREAM_STATES_LOCK = new Object();
  private static final List<StreamStateEntry> STREAM_STATES = new ArrayList<>();

  private final InputStream inOverride;
  private final PrintStream outOverride;
  private final PrintStream errOverride;
  private String environmentName = "";

  public CblConsole() {
    this(null, null, null);
  }

  public CblConsole(InputStream in) {
    this(in, null, null);
  }

  public CblConsole(InputStream in, PrintStream out, PrintStream err) {
    this.inOverride = in;
    this.outOverride = out;
    this.errOverride = err;
  }

  public void setEnvironmentName(String name) {
    this.environmentName = name == null ? "" : name.trim();
  }

  public String environmentName() {
    return environmentName;
  }

  public PrintStream out() {
    return outOverride != null ? outOverride : System.out;
  }

  public PrintStream err() {
    return errOverride != null ? errOverride : System.err;
  }

  public void printOut(String text) {
    (outOverride != null ? outOverride : System.out).print(text);
  }

  public void printlnOut(String text) {
    (outOverride != null ? outOverride : System.out).println(text);
  }

  public void printlnOut() {
    (outOverride != null ? outOverride : System.out).println();
  }

  public void printErr(String text) {
    (errOverride != null ? errOverride : System.err).print(text);
  }

  public void printlnErr(String text) {
    (errOverride != null ? errOverride : System.err).println(text);
  }

  public void printlnErr() {
    (errOverride != null ? errOverride : System.err).println();
  }

  /**
   * Reads a single UTF-8 line from stdin or the injected {@link InputStream} without buffering past
   * the line terminator, preventing read-ahead contention on shared {@code System.in}. Recognizes
   * CR, LF, and CRLF endings without blocking after CR. Returns {@code ""} on EOF or {@link
   * IOException}.
   */
  public String readLine() {
    try {
      InputStream stream = inOverride != null ? inOverride : System.in;
      if (stream == null) {
        return "";
      }
      return stateFor(stream).readLine(stream);
    } catch (IOException e) {
      return "";
    }
  }

  private static StreamState stateFor(InputStream stream) {
    synchronized (STREAM_STATES_LOCK) {
      StreamState found = null;
      for (int i = STREAM_STATES.size() - 1; i >= 0; i--) {
        StreamStateEntry entry = STREAM_STATES.get(i);
        InputStream ref = entry.get();
        if (ref == null) {
          STREAM_STATES.remove(i);
        } else if (ref == stream) {
          found = entry.state;
        }
      }
      if (found == null) {
        StreamStateEntry created = new StreamStateEntry(stream);
        STREAM_STATES.add(created);
        found = created.state;
      }
      return found;
    }
  }

  private static final class StreamState {
    private boolean pendingLf;

    synchronized String readLine(InputStream stream) throws IOException {
      boolean skipPendingLf = pendingLf;
      pendingLf = false;
      int b = stream.read();
      if (skipPendingLf && b == '\n') {
        b = stream.read();
      }
      if (b < 0) {
        return "";
      }
      ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
      while (b >= 0 && b != '\n' && b != '\r') {
        baos.write(b);
        b = stream.read();
      }
      if (b == '\r') {
        if (stream.markSupported() && stream.available() > 0) {
          stream.mark(1);
          int next = stream.read();
          if (next >= 0 && next != '\n') {
            stream.reset();
          }
        } else {
          // Defer optional LF so non-markable or currently-empty streams never block after CR.
          pendingLf = true;
        }
      }
      return baos.size() == 0 ? "" : new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static final class StreamStateEntry extends WeakReference<InputStream> {
    final StreamState state = new StreamState();

    StreamStateEntry(InputStream stream) {
      super(stream);
    }
  }

  public static long acceptDate() {
    LocalDate d = LocalDate.now();
    return ((long) (d.getYear() % 100)) * 10000L + d.getMonthValue() * 100L + d.getDayOfMonth();
  }

  public static long acceptDateYyyymmdd() {
    LocalDate d = LocalDate.now();
    return ((long) d.getYear()) * 10000L + d.getMonthValue() * 100L + d.getDayOfMonth();
  }

  public static long acceptDay() {
    LocalDate d = LocalDate.now();
    return ((long) (d.getYear() % 100)) * 1000L + d.getDayOfYear();
  }

  public static long acceptDayYyyyddd() {
    LocalDate d = LocalDate.now();
    return ((long) d.getYear()) * 1000L + d.getDayOfYear();
  }

  public static long acceptDayOfWeek() {
    return LocalDate.now().getDayOfWeek().getValue();
  }

  public static long acceptTime() {
    LocalTime t = LocalTime.now();
    return ((long) t.getHour()) * 1000000L
        + t.getMinute() * 10000L
        + t.getSecond() * 100L
        + (t.getNano() / 10_000_000L);
  }
}
