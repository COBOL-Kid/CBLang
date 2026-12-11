package dev.cblang.runtime.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Per-context console reader for COBOL {@code ACCEPT} from stdin and static {@code ACCEPT FROM}
 * date/time helpers.
 */
public final class CblConsole {
  private final InputStream inOverride;
  private BufferedReader stdinReader;
  private String environmentName = "";

  public CblConsole() {
    this(null);
  }

  public CblConsole(InputStream in) {
    this.inOverride = in;
  }

  public void setEnvironmentName(String name) {
    this.environmentName = name == null ? "" : name.trim();
  }

  public String environmentName() {
    return environmentName;
  }

  /**
   * Reads a single UTF-8 line from stdin (lazily wrapping {@code System.in} or the injected stream
   * in a per-context {@link BufferedReader}). Returns {@code ""} on EOF or {@link IOException}.
   */
  public String readLine() {
    try {
      if (stdinReader == null) {
        InputStream stream = inOverride != null ? inOverride : System.in;
        stdinReader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
      }
      String line = stdinReader.readLine();
      return line == null ? "" : line;
    } catch (IOException e) {
      return "";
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
