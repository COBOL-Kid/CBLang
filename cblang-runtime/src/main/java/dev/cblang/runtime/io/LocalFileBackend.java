package dev.cblang.runtime.io;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblEncoding;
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
  private static final int RELATIVE_FORMAT_V1 = 1;
  private static final int RELATIVE_FORMAT_V2 = 2;
  private static final int RELATIVE_VARIABLE_FLAG = 1;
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
    CblEncoding encoding = context == null ? CblEncoding.ASCII : context.encoding();
    return switch (spec.organization()) {
      case LINE_SEQUENTIAL, SEQUENTIAL -> openSequential(spec, openMode, resolvedTarget, encoding);
      case RELATIVE -> openRelative(spec, openMode, resolvedTarget, encoding);
      case INDEXED -> openIndexed(spec, openMode, resolvedTarget, encoding);
    };
  }

  private OpenResult openSequential(
      CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblEncoding encoding) {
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
                long len = tail.length();
                if (len > 0L) {
                  tail.seek(len - 1L);
                  int last = tail.read();
                  if (last == '\n' || last == '\f') {
                    initialCarriage = LocalLineSequentialHandle.CarriageState.AT_NEW_LINE;
                  } else if (last == '\r') {
                    initialCarriage = LocalLineSequentialHandle.CarriageState.INHERITED_CR;
                  } else {
                    initialCarriage = LocalLineSequentialHandle.CarriageState.INHERITED_RECORD;
                  }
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
            if (!validateBinarySequentialExtend(spec, raf)) {
              closeSilently(null, null, raf);
              return OpenResult.error("30");
            }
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
              ? new LocalLineSequentialHandle(
                  spec, openMode, reader, writer, initialCarriage, encoding)
              : new LocalSequentialHandle(spec, openMode, raf, encoding);
      return OpenResult.ok(okStatus, handle);
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(reader, writer, raf);
      return OpenResult.error("30");
    }
  }

  private static boolean validateBinarySequentialExtend(CblFileSpec spec, RandomAccessFile raf)
      throws IOException {
    long fileLen = raf.length();
    if (fileLen == 0L) {
      return true;
    }
    if (!spec.isVariableLength()) {
      return fileLen % spec.recordLength() == 0L;
    }
    long pos = 0L;
    raf.seek(0L);
    while (pos < fileLen) {
      if (fileLen - pos < 4L) {
        return false;
      }
      int recLen = raf.readInt();
      if (recLen < 0 || recLen > fileLen - pos - 4L) {
        return false;
      }
      pos += 4L + recLen;
      if (recLen > 0) {
        raf.seek(pos);
      }
    }
    return true;
  }

  private OpenResult openRelative(
      CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblEncoding encoding) {
    if (openMode == CblOpenMode.EXTEND && spec.accessMode() != CblFileSpec.AccessMode.SEQUENTIAL) {
      return OpenResult.error("30");
    }
    RandomAccessFile raf = null;
    try {
      Path p = Path.of(resolvedTarget);
      boolean existed = Files.exists(p);
      String okStatus = "00";
      int slotRecLen = spec.isVariableLength() ? spec.maxRecordLength() : spec.recordLength();
      int flags =
          spec.isVariableLength() ? (spec.minRecordLength() << 1) | RELATIVE_VARIABLE_FLAG : 0;
      boolean enforceMinLength = spec.isVariableLength();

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
          RelativeHeaderValidation header = validateRelativeHeader(raf, slotRecLen, flags);
          if (header == RelativeHeaderValidation.INVALID) {
            closeSilently(null, null, raf);
            return OpenResult.error("39");
          }
          enforceMinLength = header == RelativeHeaderValidation.COMPATIBLE_ENFORCE_MIN;
        }
        case OUTPUT -> {
          if (Files.isDirectory(p)) {
            return OpenResult.error("30");
          }
          raf = new RandomAccessFile(p.toFile(), "rw");
          raf.setLength(0L);
          writeRelativeHeader(raf, slotRecLen, flags);
        }
        case IO, EXTEND -> {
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
            } else {
              RelativeHeaderValidation header = validateRelativeHeader(raf, slotRecLen, flags);
              if (header == RelativeHeaderValidation.INVALID) {
                closeSilently(null, null, raf);
                return OpenResult.error("39");
              }
              enforceMinLength = header == RelativeHeaderValidation.COMPATIBLE_ENFORCE_MIN;
            }
          }
        }
        default -> {
          return OpenResult.error("30");
        }
      }
      LocalRelativeHandle handle =
          new LocalRelativeHandle(spec, openMode, raf, slotRecLen, enforceMinLength, encoding);
      if (openMode == CblOpenMode.EXTEND) {
        handle.initExtendNextSlot();
      }
      return OpenResult.ok(okStatus, handle);
    } catch (IOException | IllegalArgumentException e) {
      closeSilently(null, null, raf);
      return OpenResult.error("30");
    }
  }

  private enum RelativeHeaderValidation {
    INVALID,
    COMPATIBLE_NO_MIN,
    COMPATIBLE_ENFORCE_MIN
  }

  private static void writeRelativeHeader(RandomAccessFile raf, int slotRecLen, int flags)
      throws IOException {
    raf.seek(0L);
    raf.writeInt(RELATIVE_MAGIC);
    raf.writeInt(flags == 0 ? RELATIVE_FORMAT_V1 : RELATIVE_FORMAT_V2);
    raf.writeInt(slotRecLen);
    raf.writeInt(flags);
  }

  private static RelativeHeaderValidation validateRelativeHeader(
      RandomAccessFile raf, int expectedSlotRecLen, int expectedFlags) throws IOException {
    if (raf.length() < RELATIVE_HEADER_BYTES) {
      return RelativeHeaderValidation.INVALID;
    }
    raf.seek(0L);
    int magic = raf.readInt();
    int version = raf.readInt();
    int slotRecLen = raf.readInt();
    int flags = raf.readInt();
    long slotStride = 5L + expectedSlotRecLen;
    if (magic != RELATIVE_MAGIC
        || slotRecLen != expectedSlotRecLen
        || (raf.length() - RELATIVE_HEADER_BYTES) % slotStride != 0L) {
      return RelativeHeaderValidation.INVALID;
    }
    // Legacy v1 flags=1 means the minimum was not recorded; v2 encodes even a zero minimum.
    return switch (version) {
      case RELATIVE_FORMAT_V1 -> {
        if (flags == RELATIVE_VARIABLE_FLAG && expectedFlags != 0) {
          yield RelativeHeaderValidation.COMPATIBLE_NO_MIN;
        }
        if (flags == expectedFlags) {
          yield expectedFlags != 0
              ? RelativeHeaderValidation.COMPATIBLE_ENFORCE_MIN
              : RelativeHeaderValidation.COMPATIBLE_NO_MIN;
        }
        yield RelativeHeaderValidation.INVALID;
      }
      case RELATIVE_FORMAT_V2 ->
          expectedFlags != 0 && flags == expectedFlags
              ? RelativeHeaderValidation.COMPATIBLE_ENFORCE_MIN
              : RelativeHeaderValidation.INVALID;
      default -> RelativeHeaderValidation.INVALID;
    };
  }

  private OpenResult openIndexed(
      CblFileSpec spec, CblOpenMode openMode, String resolvedTarget, CblEncoding encoding) {
    if (spec.primaryKey() == null
        || (openMode == CblOpenMode.EXTEND
            && spec.accessMode() != CblFileSpec.AccessMode.SEQUENTIAL)) {
      return OpenResult.error("30");
    }
    try {
      Path p = Path.of(resolvedTarget);
      switch (openMode) {
        case INPUT -> {
          if (!Files.exists(p)) {
            if (spec.optional()) {
              return OpenResult.ok("05", new OptionalEmptyHandle(spec));
            }
            return OpenResult.error("35");
          }
          Path target = p.toRealPath();
          // Opening and closing the actual sidecar inode can release this JVM's POSIX lock.
          if (LocalIndexedHandle.isWriterLockPath(target) || Files.isDirectory(target)) {
            return OpenResult.error("30");
          }
          LocalIndexedHandle handle = new LocalIndexedHandle(spec, openMode, target, encoding);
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
        case OUTPUT, IO, EXTEND -> {
          return openWritableIndexed(spec, openMode, p, encoding);
        }
        default -> {
          return OpenResult.error("30");
        }
      }
    } catch (IOException | IllegalArgumentException e) {
      return OpenResult.error("30");
    }
  }

  private OpenResult openWritableIndexed(
      CblFileSpec spec, CblOpenMode mode, Path path, CblEncoding encoding) throws IOException {
    // Reject-only: a missing required file needs no sidecar, even if its parent is absent.
    boolean requiredExisting =
        (mode == CblOpenMode.IO || mode == CblOpenMode.EXTEND) && !spec.optional();
    if (requiredExisting && !Files.exists(path)) {
      return OpenResult.error("35");
    }
    LocalIndexedHandle handle = new LocalIndexedHandle(spec, mode, path, encoding);
    boolean opened = false;
    try {
      if (!handle.hasValidKeyBounds()) {
        return OpenResult.error("30");
      }
      Path target = handle.acquireWriterLock();
      boolean existed = Files.exists(target);
      if (Files.isDirectory(target)) {
        return OpenResult.error("30");
      }
      if (requiredExisting && !existed) {
        return OpenResult.error("35");
      }
      if (mode == CblOpenMode.OUTPUT || !existed || Files.size(target) == 0L) {
        if (!handle.initEmptyOnLockedChannel()) {
          return OpenResult.error("30");
        }
      } else {
        String loadStatus = handle.loadFromDisk();
        if (!"00".equals(loadStatus)) {
          return OpenResult.error(loadStatus);
        }
        if (!handle.openWritableChannel() || !handle.flushPendingV1UpgradeOnLockedChannel()) {
          return OpenResult.error("30");
        }
        if (mode == CblOpenMode.EXTEND) {
          handle.initExtendSequenceBound();
        }
      }
      opened = true;
      return OpenResult.ok(
          (mode == CblOpenMode.IO || mode == CblOpenMode.EXTEND) && !existed ? "05" : "00", handle);
    } finally {
      if (!opened) {
        handle.closeResources();
      }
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
    return len <= spec.recordLength()
        && (len > 0 || spec.organization() != CblFileSpec.Organization.INDEXED);
  }
}
