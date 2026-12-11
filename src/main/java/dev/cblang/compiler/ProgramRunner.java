package dev.cblang.compiler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class ProgramRunner {
  private static final int STREAM_BUFFER_SIZE = 8192;
  private static final long TERMINATION_WAIT_SECONDS = 5L;
  private static final long READER_JOIN_TIMEOUT_MILLIS = 1_000L;

  public record RunOptions(
      List<Path> extraClasspath, Map<String, String> systemProperties, List<String> programArgs) {
    public static final RunOptions DEFAULT = new RunOptions(List.of(), Map.of(), List.of());

    public RunOptions {
      extraClasspath = extraClasspath != null ? List.copyOf(extraClasspath) : List.of();
      systemProperties =
          systemProperties != null
              ? Collections.unmodifiableMap(new LinkedHashMap<>(systemProperties))
              : Map.of();
      programArgs = programArgs != null ? List.copyOf(programArgs) : List.of();
    }
  }

  private ProgramRunner() {}

  public static int run(Path classesDir, String className) throws IOException {
    return run(classesDir, className, RunOptions.DEFAULT);
  }

  public static int run(Path classesDir, String className, RunOptions options) throws IOException {
    ProcessBuilder pb = createProcessBuilder(classesDir, className, options);
    pb.inheritIO();
    Process process = pb.start();
    try {
      return process.waitFor();
    } catch (InterruptedException e) {
      terminateProcess(process);
      Thread.currentThread().interrupt();
      throw interruptedIo(className, e);
    } catch (Throwable t) {
      terminateProcess(process);
      throw t;
    }
  }

  public static int run(Path classesDir, String className, PrintStream out, PrintStream err)
      throws IOException {
    return run(classesDir, className, RunOptions.DEFAULT, out, err);
  }

  public static int run(
      Path classesDir, String className, RunOptions options, PrintStream out, PrintStream err)
      throws IOException {
    Objects.requireNonNull(out, "out");
    Objects.requireNonNull(err, "err");
    return runStreaming(classesDir, className, options, null, out, err);
  }

  public static int run(
      Path classesDir, String className, String stdin, OutputStream out, OutputStream err)
      throws IOException {
    return run(classesDir, className, RunOptions.DEFAULT, stdin, out, err);
  }

  public static int run(
      Path classesDir,
      String className,
      RunOptions options,
      String stdin,
      OutputStream out,
      OutputStream err)
      throws IOException {
    Objects.requireNonNull(stdin, "stdin");
    Objects.requireNonNull(out, "out");
    Objects.requireNonNull(err, "err");
    return runStreaming(classesDir, className, options, stdin, out, err);
  }

  public static RunResult runCapturing(Path classesDir, String className) throws IOException {
    return runCapturing(classesDir, className, RunOptions.DEFAULT);
  }

  public static RunResult runCapturing(Path classesDir, String className, RunOptions options)
      throws IOException {
    ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
    int exitCode = runStreaming(classesDir, className, options, null, stdoutBuf, stderrBuf);
    return new RunResult(
        exitCode,
        stdoutBuf.toString(StandardCharsets.UTF_8),
        stderrBuf.toString(StandardCharsets.UTF_8));
  }

  public static RunResult runCapturing(Path classesDir, String className, String stdin)
      throws IOException {
    return runCapturing(classesDir, className, RunOptions.DEFAULT, stdin);
  }

  public static RunResult runCapturing(
      Path classesDir, String className, RunOptions options, String stdin) throws IOException {
    Objects.requireNonNull(stdin, "stdin");
    ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
    ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
    int exitCode = runStreaming(classesDir, className, options, stdin, stdoutBuf, stderrBuf);
    return new RunResult(
        exitCode,
        stdoutBuf.toString(StandardCharsets.UTF_8),
        stderrBuf.toString(StandardCharsets.UTF_8));
  }

  static Path resolveJavaExecutable(String javaHome, String osName) {
    if (javaHome == null || javaHome.isBlank()) {
      throw new IllegalStateException("System property 'java.home' is not set");
    }
    // Use startsWith("win") with Locale.ROOT; "Darwin" contains "win" and Turkish locale breaks
    // "I".
    boolean isWindows = osName != null && osName.toLowerCase(Locale.ROOT).startsWith("win");
    return Path.of(javaHome, "bin", isWindows ? "java.exe" : "java");
  }

  static void validateClassName(String className) {
    Objects.requireNonNull(className, "className");
    if (className.isBlank()) {
      throw new IllegalArgumentException("className must not be blank");
    }
    int start = 0;
    while (true) {
      int dot = className.indexOf('.', start);
      int end = (dot == -1) ? className.length() : dot;
      if (!JavaSourceCompiler.isValidIdentifierSegment(className, start, end)) {
        throw new IllegalArgumentException("Invalid Java class name: '" + className + "'");
      }
      if (dot == -1) {
        if (JavaSourceCompiler.RESTRICTED_TYPE_NAMES.contains(className.substring(start, end))) {
          throw new IllegalArgumentException("Invalid Java class name: '" + className + "'");
        }
        break;
      }
      start = dot + 1;
    }
  }

  private static ProcessBuilder createProcessBuilder(
      Path classesDir, String className, RunOptions options) {
    Objects.requireNonNull(classesDir, "classesDir");
    validateClassName(className);
    RunOptions opts = options != null ? options : RunOptions.DEFAULT;

    Path normalizedDir = classesDir.toAbsolutePath().normalize();
    if (!Files.isDirectory(normalizedDir)) {
      throw new IllegalArgumentException(
          "classesDir does not exist or is not a directory: " + classesDir);
    }

    StringBuilder cp = new StringBuilder();
    cp.append(normalizedDir);
    cp.append(File.pathSeparator).append(RuntimeClasspath.runtimeEntry());
    for (Path extra : opts.extraClasspath()) {
      if (extra != null) {
        cp.append(File.pathSeparator).append(extra.toAbsolutePath().normalize());
      }
    }

    Path javaBin =
        resolveJavaExecutable(System.getProperty("java.home"), System.getProperty("os.name", ""));
    List<String> cmd = new ArrayList<>();
    cmd.add(javaBin.toString());
    cmd.add("-Dstdout.encoding=UTF-8");
    cmd.add("-Dstderr.encoding=UTF-8");
    for (Map.Entry<String, String> prop : opts.systemProperties().entrySet()) {
      cmd.add("-D" + prop.getKey() + "=" + prop.getValue());
    }
    cmd.add("-cp");
    cmd.add(cp.toString());
    cmd.add(className);
    cmd.addAll(opts.programArgs());

    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.environment().remove("CLASSPATH");
    return pb;
  }

  private static int runStreaming(
      Path classesDir,
      String className,
      RunOptions options,
      String stdin,
      OutputStream stdoutTarget,
      OutputStream stderrTarget)
      throws IOException {
    ProcessBuilder pb = createProcessBuilder(classesDir, className, options);
    Process process = pb.start();
    Thread stdoutThread = null;
    Thread stderrThread = null;
    Thread stdinThread = null;
    try {
      AtomicReference<Throwable> streamFailure = new AtomicReference<>();
      stdoutThread =
          startPumpThread(
              "cblang-stdout-reader", process.getInputStream(), stdoutTarget, streamFailure);
      stderrThread =
          startPumpThread(
              "cblang-stderr-reader", process.getErrorStream(), stderrTarget, streamFailure);

      if (stdin == null) {
        // Close child stdin immediately so a child reading System.in sees EOF instead of hanging.
        try {
          process.getOutputStream().close();
        } catch (IOException ignored) {
          // Child may have already exited.
        }
      } else {
        byte[] stdinBytes = stdin.getBytes(StandardCharsets.UTF_8);
        stdinThread =
            Thread.ofPlatform()
                .daemon(true)
                .name("cblang-stdin-writer")
                .start(() -> {
                  try (OutputStream childIn = process.getOutputStream()) {
                    if (stdinBytes.length > 0) {
                      childIn.write(stdinBytes);
                      childIn.flush();
                    }
                  } catch (IOException ignored) {
                    // Child may exit early without consuming all stdin (broken pipe).
                  }
                });
      }

      int exitCode = process.waitFor();
      if (stdinThread != null) {
        stdinThread.join();
      }
      stdoutThread.join();
      stderrThread.join();

      Throwable failure = streamFailure.get();
      if (failure != null) {
        if (failure instanceof IOException ioe) {
          throw ioe;
        }
        if (failure instanceof RuntimeException re) {
          throw re;
        }
        if (failure instanceof Error error) {
          throw error;
        }
        throw new RuntimeException(failure);
      }

      stdoutTarget.flush();
      stderrTarget.flush();
      return exitCode;
    } catch (InterruptedException e) {
      cleanupChildAndReaders(process, stdinThread, stdoutThread, stderrThread);
      Thread.currentThread().interrupt();
      throw interruptedIo(className, e);
    } catch (Throwable t) {
      if (process.isAlive()) {
        cleanupChildAndReaders(process, stdinThread, stdoutThread, stderrThread);
      } else {
        stopReader(stdinThread);
        stopReader(stdoutThread);
        stopReader(stderrThread);
      }
      throw t;
    }
  }

  private static Thread startPumpThread(
      String name, InputStream in, OutputStream out, AtomicReference<Throwable> streamFailure) {
    return Thread.ofPlatform()
        .daemon(true)
        .name(name)
        .start(() -> {
          byte[] buffer = new byte[STREAM_BUFFER_SIZE];
          try (InputStream source = in) {
            int read;
            while ((read = source.read(buffer)) != -1) {
              out.write(buffer, 0, read);
            }
          } catch (Throwable t) {
            streamFailure.compareAndSet(null, t);
          }
        });
  }

  private static void cleanupChildAndReaders(
      Process process, Thread stdinThread, Thread stdoutThread, Thread stderrThread) {
    terminateProcess(process);
    stopReader(stdinThread);
    stopReader(stdoutThread);
    stopReader(stderrThread);
  }

  private static void terminateProcess(Process process) {
    process.destroyForcibly();
    boolean interrupted = false;
    try {
      process.waitFor(TERMINATION_WAIT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException ignored) {
      interrupted = true;
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static void stopReader(Thread reader) {
    if (reader == null || !reader.isAlive()) {
      return;
    }
    reader.interrupt();
    boolean interrupted = false;
    try {
      reader.join(READER_JOIN_TIMEOUT_MILLIS);
    } catch (InterruptedException ignored) {
      interrupted = true;
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static InterruptedIOException interruptedIo(
      String className, InterruptedException cause) {
    InterruptedIOException ioException =
        new InterruptedIOException("Interrupted while running Java class '" + className + "'");
    ioException.initCause(cause);
    return ioException;
  }
}
