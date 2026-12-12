package dev.cblang.runtime.io;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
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
  }
}
