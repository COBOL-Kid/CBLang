package dev.cblang.runtime.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Per-context console I/O helper for COBOL {@code ACCEPT} / {@code DISPLAY} and static {@code
 * ACCEPT FROM} date/time helpers.
 */
public final class CblConsole {
  private static final Object SYS_IN_LOCK = new Object();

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
   * the newline, preventing read-ahead contention on shared {@code System.in}. Returns {@code ""}
   * on EOF or {@link IOException}.
   */
  public String readLine() {
    try {
      if (inOverride != null) {
        synchronized (this) {
          return readLineFromStream(inOverride);
        }
      }
      synchronized (SYS_IN_LOCK) {
        return readLineFromStream(System.in);
      }
    } catch (IOException e) {
      return "";
    }
  }

  private static String readLineFromStream(InputStream stream) throws IOException {
    int b = stream.read();
    if (b < 0) {
      return "";
    }
    ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
    while (b >= 0 && b != '\n') {
      baos.write(b);
      b = stream.read();
    }
    byte[] bytes = baos.toByteArray();
    int len = bytes.length;
    if (len > 0 && bytes[len - 1] == '\r') {
      len--;
    }
    return len == 0 ? "" : new String(bytes, 0, len, StandardCharsets.UTF_8);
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
