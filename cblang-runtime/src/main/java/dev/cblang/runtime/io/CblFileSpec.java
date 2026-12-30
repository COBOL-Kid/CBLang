package dev.cblang.runtime.io;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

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
      if (name.isBlank()) {
        throw new IllegalArgumentException("Key name must not be blank");
      }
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
    boolean fixed = minRecordLength == 0 && maxRecordLength == 0;
    boolean validVar =
        minRecordLength >= 0 && maxRecordLength > 0 && minRecordLength <= maxRecordLength;
    if (!fixed && !validVar) {
      throw new IllegalArgumentException(
          "Invalid variable-length bounds: minRecordLength="
              + minRecordLength
              + ", maxRecordLength="
              + maxRecordLength);
    }
    alternateKeys = alternateKeys != null ? List.copyOf(alternateKeys) : List.of();
    Set<String> seenKeys = new HashSet<>();
    if (primaryKey != null) {
      seenKeys.add(primaryKey.name().trim().toUpperCase(Locale.ROOT));
    }
    for (KeySpec alt : alternateKeys) {
      String norm = alt.name().trim().toUpperCase(Locale.ROOT);
      if (!seenKeys.add(norm)) {
        throw new IllegalArgumentException("Duplicate key name: " + alt.name());
      }
    }
  }

  public boolean isLineSequential() {
    return organization == Organization.LINE_SEQUENTIAL;
  }

  public boolean isVariableLength() {
    return maxRecordLength > 0 && minRecordLength >= 0 && maxRecordLength >= minRecordLength;
  }

  /**
   * Resolves an indexed key descriptor by trimmed, case-insensitive name, defaulting to {@link
   * #primaryKey()} when {@code keyName} is {@code null} or blank.
   */
  public KeySpec resolveKey(String keyName) {
    if (keyName == null || keyName.isBlank()) {
      return primaryKey;
    }
    String upper = keyName.trim().toUpperCase(Locale.ROOT);
    if (primaryKey != null && upper.equals(primaryKey.name().trim().toUpperCase(Locale.ROOT))) {
      return primaryKey;
    }
    for (KeySpec alt : alternateKeys) {
      if (upper.equals(alt.name().trim().toUpperCase(Locale.ROOT))) {
        return alt;
      }
    }
    return null;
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
