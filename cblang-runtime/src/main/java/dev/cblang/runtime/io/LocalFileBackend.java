package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Pure-JDK {@code "local"} {@link CblFileBackend} implementation supporting {@code LINE
 * SEQUENTIAL}, fixed and variable-length {@code SEQUENTIAL}, {@code RELATIVE} (RRDS), and {@code
 * INDEXED} (KSDS with primary and alternate keys) files with standard 2-character {@code FILE
 * STATUS} semantics.
 */
public final class LocalFileBackend implements CblFileBackend {
  public static final String NAME = "local";

  static final int RELATIVE_MAGIC = 0x43424C52; // "CBLR"
  static final int INDEXED_MAGIC = 0x43424C49; // "CBLI"
  static final int RELATIVE_FORMAT_VERSION = 1;
  static final int INDEXED_FORMAT_VERSION = 2;
  static final int RELATIVE_HEADER_BYTES = 16;

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public OpenResult open(
      CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblRuntimeContext context) {
    if (spec == null || openMode == null || resolvedTarget == null || resolvedTarget.isEmpty()) {
      return OpenResult.error("30");
    }
    return switch (spec.organization()) {
      case LINE_SEQUENTIAL, SEQUENTIAL -> openSequential(spec, openMode, resolvedTarget);
      case RELATIVE -> openRelative(spec, openMode, resolvedTarget);
      case INDEXED -> openIndexed(spec, openMode, resolvedTarget);
    };
  }

  private OpenResult openSequential(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    boolean lineSeq = spec.isLineSequential();
    if (lineSeq && openMode == CblOpenMode.IO) {
      return OpenResult.error("30");
    }

    BufferedReader reader = null;
    BufferedWriter writer = null;
    RandomAccessFile raf = null;
    LocalLineSequentialHandle.CarriageState initialCarriage =
        LocalLineSequentialHandle.CarriageState.START_OF_FILE;
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle(spec));
            }
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            reader = Files.newBufferedReader(p, StandardCharsets.ISO_8859_1);
          } else {
            raf = new RandomAccessFile(p.toFile(), "r");
          }
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            writer =
                Files.newBufferedWriter(
                    p,
                    StandardCharsets.ISO_8859_1,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
          } else {
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.setLength(0L);
          }
        }
        case EXTEND -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          if (lineSeq) {
            if (existed && Files.size(p) > 0L) {
              try (RandomAccessFile tail = new RandomAccessFile(p.toFile(), "r")) {
                tail.seek(tail.length() - 1L);
                int last = tail.read();
                if (last == '\n' || last == '\f') {
                  initialCarriage = LocalLineSequentialHandle.CarriageState.AT_NEW_LINE;
                } else if (last == '\r') {
                  initialCarriage = LocalLineSequentialHandle.CarriageState.AFTER_CR;
                } else {
                  initialCarriage = LocalLineSequentialHandle.CarriageState.AFTER_RECORD;
                }
              }
            }
            writer =
                Files.newBufferedWriter(
                    p,
                    StandardCharsets.ISO_8859_1,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.WRITE);
          } else {
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.seek(raf.length());
          }
        }
        case IO -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
        }
      }
      CblFileHandle handle =
          lineSeq
              ? new LocalLineSequentialHandle(spec, openMode, reader, writer, initialCarriage)
              : new LocalSequentialHandle(spec, openMode, raf);
      return OpenResult.ok(okStatus, handle);
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(reader, writer, raf);
      return OpenResult.error("30");
    }
  }

  private OpenResult openRelative(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    if (openMode == CblOpenMode.EXTEND) {
      return OpenResult.error("30");
    }
    RandomAccessFile raf = null;
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      int slotRecLen = spec.isVariableLength() ? spec.maxRecordLength() : spec.recordLength();
      int flags = spec.isVariableLength() ? ((spec.minRecordLength() << 1) | 1) : 0;

      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle(spec));
            }
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "r");
          if (!validateRelativeHeader(raf, slotRecLen, flags)) {
            closeSilently(null, null, raf);
            return OpenResult.error("39");
          }
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
          raf.setLength(0L);
          writeRelativeHeader(raf, slotRecLen, flags);
        }
        case IO -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            okStatus = "05";
            raf = new RandomAccessFile(p.toFile(), "rw");
            raf.setLength(0L);
            writeRelativeHeader(raf, slotRecLen, flags);
          } else {
            if (Files.isDirectory(p)) {
              return OpenResult.error("30");
            }
            raf = new RandomAccessFile(p.toFile(), "rw");
            if (raf.length() == 0L) {
              writeRelativeHeader(raf, slotRecLen, flags);
            } else if (!validateRelativeHeader(raf, slotRecLen, flags)) {
              closeSilently(null, null, raf);
              return OpenResult.error("39");
            }
          }
        }
        default -> {
          return OpenResult.error("30");
        }
      }
      return OpenResult.ok(okStatus, new LocalRelativeHandle(spec, openMode, raf, slotRecLen));
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(null, null, raf);
      return OpenResult.error("30");
    }
  }

  private static void writeRelativeHeader(RandomAccessFile raf, int slotRecLen, int flags)
      throws IOException {
    raf.seek(0L);
    raf.writeInt(RELATIVE_MAGIC);
    raf.writeInt(RELATIVE_FORMAT_VERSION);
    raf.writeInt(slotRecLen);
    raf.writeInt(flags);
  }

  private static boolean validateRelativeHeader(
      RandomAccessFile raf, int expectedSlotRecLen, int expectedFlags) throws IOException {
    if (raf.length() < RELATIVE_HEADER_BYTES) {
      return false;
    }
    raf.seek(0L);
    int magic = raf.readInt();
    int version = raf.readInt();
    int slotRecLen = raf.readInt();
    int flags = raf.readInt();
    long slotStride = 5L + expectedSlotRecLen;
    return magic == RELATIVE_MAGIC
        && version == RELATIVE_FORMAT_VERSION
        && slotRecLen == expectedSlotRecLen
        && flags == expectedFlags
        && (raf.length() - RELATIVE_HEADER_BYTES) % slotStride == 0L;
  }

  private OpenResult openIndexed(CblFileSpec spec, CblOpenMode openMode, String resolvedTarget) {
    if (openMode == CblOpenMode.EXTEND || spec.primaryKey() == null) {
      return OpenResult.error("30");
    }
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      switch (openMode) {
        case INPUT -> {
          if (!existed) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle(spec));
            }
            return OpenResult.error("35");
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          try {
            if (!handle.hasValidKeyBounds()) {
              handle.closeQuietly();
              return OpenResult.error("30");
            }
            String loadStatus = handle.loadFromDisk();
            if (!"00".equals(loadStatus)) {
              handle.closeQuietly();
              return OpenResult.error(loadStatus);
            }
            return OpenResult.ok("00", handle);
          } catch (Throwable t) {
            handle.closeQuietly();
            throw t;
          }
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          try {
            if (!handle.hasValidKeyBounds()
                || !handle.acquireWriterLock()
                || !handle.initEmptyOnLockedChannel()) {
              handle.closeQuietly();
              return OpenResult.error("30");
            }
            return OpenResult.ok("00", handle);
          } catch (Throwable t) {
            handle.closeQuietly();
            throw t;
          }
        }
        case IO -> {
          if (!existed) {
            if (!spec.optional()) {
              return OpenResult.error("35");
            }
            LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
            try {
              if (!handle.hasValidKeyBounds()
                  || !handle.acquireWriterLock()
                  || !handle.initEmptyOnLockedChannel()) {
                handle.closeQuietly();
                return OpenResult.error("30");
              }
              return OpenResult.ok("05", handle);
            } catch (Throwable t) {
              handle.closeQuietly();
              throw t;
            }
          }
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, p);
          try {
            if (!handle.hasValidKeyBounds() || !handle.acquireWriterLock()) {
              handle.closeQuietly();
              return OpenResult.error("30");
            }
            if (Files.size(p) == 0L) {
              if (!handle.initEmptyOnLockedChannel()) {
                handle.closeQuietly();
                return OpenResult.error("30");
              }
              return OpenResult.ok("00", handle);
            }
            String loadStatus = handle.loadFromDisk();
            if (!"00".equals(loadStatus)) {
              handle.closeQuietly();
              return OpenResult.error(loadStatus);
            }
            if (!handle.ensureWritableChannel()
                || (handle.hasPendingV1Upgrade()
                    && !handle.flushPendingV1UpgradeOnLockedChannel())) {
              handle.closeQuietly();
              return OpenResult.error("30");
            }
            return OpenResult.ok("00", handle);
          } catch (Throwable t) {
            handle.closeQuietly();
            throw t;
          }
        }
        default -> {
          return OpenResult.error("30");
        }
      }
    } catch (IOException | IllegalArgumentException e) {
      return OpenResult.error("30");
    }
  }

  static void closeSilently(BufferedReader reader, BufferedWriter writer, RandomAccessFile raf) {
    if (reader != null) {
      try {
        reader.close();
      } catch (IOException ignored) {
      }
    }
    if (writer != null) {
      try {
        writer.close();
      } catch (IOException ignored) {
      }
    }
    if (raf != null) {
      try {
        raf.close();
      } catch (IOException ignored) {
      }
    }
  }

  static boolean isValidRecordLength(CblFileSpec spec, int len, int bufLen) {
    if (len < 0 || len > bufLen) {
      return false;
    }
    if (spec.isVariableLength()) {
      return len >= spec.minRecordLength() && len <= spec.maxRecordLength();
    }
    return len > 0 && len <= spec.recordLength();
  }
}
