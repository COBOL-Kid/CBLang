package dev.cblang.runtime.io;

import java.util.List;
import java.util.Objects;

/**
 * Immutable descriptor for a COBOL {@code SELECT} / {@code FD} file, pre-shaped for {@code LINE
 * SEQUENTIAL}, {@code SEQUENTIAL}, {@code RELATIVE}, and {@code INDEXED} organizations.
 */
public record CblFileSpec(
    Organization organization,
    AccessMode accessMode,
    boolean optional,
    int recordLength,
    int minRecordLength,
    int maxRecordLength,
    KeySpec primaryKey,
    List<KeySpec> alternateKeys) {

  public enum Organization {
    LINE_SEQUENTIAL,
    SEQUENTIAL,
    RELATIVE,
    INDEXED
  }

  public enum AccessMode {
    SEQUENTIAL,
    RANDOM,
    DYNAMIC
  }

  public record KeySpec(String name, int byteOffset, int byteLength, boolean withDuplicates) {
    public KeySpec {
      Objects.requireNonNull(name, "name");
      if (byteOffset < 0 || byteLength <= 0 || byteOffset > Integer.MAX_VALUE - byteLength) {
        throw new IllegalArgumentException(
            "Invalid key bounds: offset=" + byteOffset + ", length=" + byteLength);
      }
    }

    public int endOffset() {
      return byteOffset + byteLength;
    }
  }

  public CblFileSpec {
    Objects.requireNonNull(organization, "organization");
    accessMode = accessMode != null ? accessMode : AccessMode.SEQUENTIAL;
    if (recordLength <= 0) {
      throw new IllegalArgumentException("recordLength must be positive: " + recordLength);
    }
    alternateKeys = alternateKeys != null ? List.copyOf(alternateKeys) : List.of();
  }

  public boolean isLineSequential() {
    return organization == Organization.LINE_SEQUENTIAL;
  }

  public boolean isVariableLength() {
    return maxRecordLength > 0 && minRecordLength >= 0 && maxRecordLength >= minRecordLength;
  }

  public static CblFileSpec of(boolean lineSequential, int recordLength) {
    return lineSequential ? lineSequential(recordLength) : sequential(recordLength);
  }

  public static CblFileSpec lineSequential(int recordLength) {
    return new CblFileSpec(
        Organization.LINE_SEQUENTIAL,
        AccessMode.SEQUENTIAL,
        false,
        recordLength,
        0,
        0,
        null,
        List.of());
  }

  public static CblFileSpec sequential(int recordLength) {
    return new CblFileSpec(
        Organization.SEQUENTIAL, AccessMode.SEQUENTIAL, false, recordLength, 0, 0, null, List.of());
  }

  public static List<KeySpec> keys(KeySpec... keys) {
    return List.of(keys);
  }
}
