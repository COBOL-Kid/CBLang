package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.Objects;

public record PicClause(
    String raw,
    DataCategory category,
    boolean signed,
    int integerDigits,
    int fractionalDigits,
    int displayLength,
    int scalingPositions,
    String normalizedMask,
    SourceSpan span) {
  public PicClause {
    Objects.requireNonNull(raw, "raw");
    if (raw.isBlank()) {
      throw new IllegalArgumentException("raw must not be blank");
    }
    Objects.requireNonNull(category, "category");
    Objects.requireNonNull(span, "span");
    if (integerDigits < 0) {
      throw new IllegalArgumentException("integerDigits must be >= 0: " + integerDigits);
    }
    if (fractionalDigits < 0) {
      throw new IllegalArgumentException("fractionalDigits must be >= 0: " + fractionalDigits);
    }
    if (displayLength <= 0) {
      throw new IllegalArgumentException("displayLength must be > 0: " + displayLength);
    }
    long total = (long) integerDigits + fractionalDigits;
    if (total <= 0 || total > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("totalDigits must be positive and fit in int: " + total);
    }
    if ((category == DataCategory.ALPHABETIC
            || category == DataCategory.ALPHANUMERIC
            || category == DataCategory.ALPHANUMERIC_EDITED)
        && (signed || fractionalDigits != 0 || scalingPositions != 0)) {
      throw new IllegalArgumentException(
          "Non-numeric PIC (" + category + ") cannot be signed, fractional, or scaled");
    }
    if ((category == DataCategory.NUMERIC_EDITED || category == DataCategory.ALPHANUMERIC_EDITED)
        && (normalizedMask == null || normalizedMask.isEmpty())) {
      throw new IllegalArgumentException("Edited PIC (" + category + ") requires normalizedMask");
    }
    if (category == DataCategory.NUMERIC) {
      int storage = (int) total - Math.abs(scalingPositions);
      if (storage <= 0 || storage != displayLength) {
        throw new IllegalArgumentException(
            "Numeric PIC storageDigits ("
                + storage
                + ") must be > 0 and equal displayLength ("
                + displayLength
                + ")");
      }
    }
  }

  public PicClause(
      String raw,
      DataCategory category,
      boolean signed,
      int integerDigits,
      int fractionalDigits,
      SourceSpan span) {
    this(
        raw,
        category,
        signed,
        integerDigits,
        fractionalDigits,
        integerDigits + fractionalDigits,
        0,
        null,
        span);
  }

  public int totalDigits() {
    return integerDigits + fractionalDigits;
  }

  public int storageDigits() {
    return category == DataCategory.NUMERIC
        ? totalDigits() - Math.abs(scalingPositions)
        : totalDigits();
  }

  public int length() {
    return displayLength;
  }
}
