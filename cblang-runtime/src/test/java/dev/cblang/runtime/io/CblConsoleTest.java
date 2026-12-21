package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CblConsoleTest {

  @Test
  void injectableOutAndErrCaptureDisplayWithoutMutatingSystemStreams() {
    ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
    PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
    PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8);

    CblConsole console = new CblConsole(null, out, err);
    console.printOut("A");
    console.printlnOut("B");
    console.printlnOut();
    console.printErr("X");
    console.printlnErr("Y");
    console.printlnErr();

    assertEquals("AB\n\n", outBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    assertEquals("XY\n\n", errBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  @Test
  void nullStreamOverridesDynamicallyTrackSystemOutAndErr() {
    PrintStream origOut = System.out;
    PrintStream origErr = System.err;
    ByteArrayOutputStream firstOut = new ByteArrayOutputStream();
    ByteArrayOutputStream secondOut = new ByteArrayOutputStream();
    ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

    CblConsole console = new CblConsole();
    try {
      System.setOut(new PrintStream(firstOut, true, StandardCharsets.UTF_8));
      System.setErr(new PrintStream(errBuf, true, StandardCharsets.UTF_8));
      console.printlnOut("ONE");
      console.printlnErr("E1");

      System.setOut(new PrintStream(secondOut, true, StandardCharsets.UTF_8));
      console.printlnOut("TWO");
    } finally {
      System.setOut(origOut);
      System.setErr(origErr);
    }

    assertEquals("ONE\n", firstOut.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    assertEquals("TWO\n", secondOut.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    assertEquals("E1\n", errBuf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
  }

  @Test
  void readLineDecodesUtf8WithoutReadAheadContention() throws IOException {
    byte[] payload = "héllo\r\nWORLD\n".getBytes(StandardCharsets.UTF_8);
    ByteArrayInputStream sharedIn = new ByteArrayInputStream(payload);
    CblConsole console = new CblConsole(sharedIn);

    assertEquals("héllo", console.readLine());
    String remaining = new String(sharedIn.readAllBytes(), StandardCharsets.UTF_8);
    assertEquals("WORLD\n", remaining);

    ByteArrayInputStream bareCrIn =
        new ByteArrayInputStream("ABC\rDEF\r".getBytes(StandardCharsets.UTF_8));
    CblConsole bareCrConsole = new CblConsole(bareCrIn);
    assertEquals("ABC", bareCrConsole.readLine());
    assertEquals("DEF\r", new String(bareCrIn.readAllBytes(), StandardCharsets.UTF_8));

    byte[] mixed = "café\r\n\r\nABC\rDEF\r\r\n\n日本語\n€".getBytes(StandardCharsets.UTF_8);
    CblConsole mixedMarkable = new CblConsole(new ByteArrayInputStream(mixed));
    assertEquals("café", mixedMarkable.readLine());
    assertEquals("", mixedMarkable.readLine());
    assertEquals("ABC", mixedMarkable.readLine());
    assertEquals("DEF", mixedMarkable.readLine());
    assertEquals("", mixedMarkable.readLine());
    assertEquals("", mixedMarkable.readLine());
    assertEquals("日本語", mixedMarkable.readLine());
    assertEquals("€", mixedMarkable.readLine());
    assertEquals("", mixedMarkable.readLine());
  }

  @Test
  void readLineHandlesNonMarkableMixedEndingsWithoutReadAhead() throws IOException {
    AtomicInteger reads = new AtomicInteger();
    byte[] mixed = "héllo\r\nABC\r\rDEF\r\n\nG".getBytes(StandardCharsets.UTF_8);
    InputStream nonMarkable =
        new FilterInputStream(new ByteArrayInputStream(mixed)) {
          @Override
          public boolean markSupported() {
            return false;
          }

          @Override
          public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
              reads.incrementAndGet();
            }
            return b;
          }
        };
    CblConsole console = new CblConsole(nonMarkable);

    assertEquals("héllo", console.readLine());
    assertEquals("héllo\r".getBytes(StandardCharsets.UTF_8).length, reads.get());
    assertEquals("ABC", console.readLine());
    assertEquals("héllo\r\nABC\r".getBytes(StandardCharsets.UTF_8).length, reads.get());
    assertEquals("", console.readLine());
    assertEquals("DEF", console.readLine());
    assertEquals("", console.readLine());
    assertEquals("G", console.readLine());
    assertEquals("", console.readLine());
  }

  @Test
  void readLineAfterBareCrDoesNotBlockOnOpenStreams() {
    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () -> {
          try (PipedOutputStream rawOut = new PipedOutputStream();
              PipedInputStream rawIn = new PipedInputStream(rawOut)) {
            CblConsole console = new CblConsole(rawIn);
            rawOut.write("ABC\r".getBytes(StandardCharsets.UTF_8));
            rawOut.flush();
            assertEquals("ABC", console.readLine());

            rawOut.write("\nDEF\r".getBytes(StandardCharsets.UTF_8));
            rawOut.flush();
            assertEquals("DEF", console.readLine());

            rawOut.write("GHI\n".getBytes(StandardCharsets.UTF_8));
            rawOut.flush();
            assertEquals("GHI", console.readLine());
          }

          try (PipedOutputStream bufOut = new PipedOutputStream();
              BufferedInputStream bufIn = new BufferedInputStream(new PipedInputStream(bufOut))) {
            CblConsole console = new CblConsole(bufIn);
            bufOut.write("ONE\r".getBytes(StandardCharsets.UTF_8));
            bufOut.flush();
            assertEquals("ONE", console.readLine());

            bufOut.write("\nTWO\n".getBytes(StandardCharsets.UTF_8));
            bufOut.flush();
            assertEquals("TWO", console.readLine());
          }
        });
  }

  @Test
  void readLineTracksDeferredLfAcrossSharedAndReplacedSystemIn() {
    InputStream origIn = System.in;
    InputStream sharedSysIn = nonMarkable("ONE\r\nTWO\rTHREE\n");
    InputStream otherSysIn = nonMarkable("\nFIRST\n");
    CblConsole c1 = new CblConsole();
    CblConsole c2 = new CblConsole();
    try {
      System.setIn(sharedSysIn);
      assertEquals("ONE", c1.readLine());
      assertEquals("TWO", c2.readLine());
      assertEquals("THREE", c1.readLine());

      InputStream first = nonMarkable("A\r\nB\n");
      System.setIn(first);
      assertEquals("A", c1.readLine());

      System.setIn(otherSysIn);
      assertEquals("", c2.readLine());
      assertEquals("FIRST", c1.readLine());

      System.setIn(first);
      assertEquals("B", c2.readLine());
    } finally {
      System.setIn(origIn);
    }

    InputStream sharedOverride = nonMarkable("X\r\nY\n");
    CblConsole o1 = new CblConsole(sharedOverride);
    CblConsole o2 = new CblConsole(sharedOverride);
    assertEquals("X", o1.readLine());
    assertEquals("Y", o2.readLine());
  }

  private static InputStream nonMarkable(String text) {
    return new FilterInputStream(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))) {
      @Override
      public boolean markSupported() {
        return false;
      }
    };
  }
}
