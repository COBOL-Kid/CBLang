package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/** Immutable entry inside a custom {@code SPECIAL-NAMES ALPHABET} definition. */
public sealed interface AlphabetEntry {
  SourceSpan span();

  /** Figurative constant marker for {@code LOW-VALUE(S)} / {@code HIGH-VALUE(S)} entries. */
  enum FigurativeKind {
    NONE,
    LOW_VALUE,
    HIGH_VALUE
  }

  /**
   * Single string literal (may be multi-char standalone), 1-based numeric ordinal literal, or
   * {@code LOW-VALUE(S)} / {@code HIGH-VALUE(S)} figurative literal.
   */
  record LiteralItem(
      String value, boolean numericOrdinal, FigurativeKind figurativeKind, SourceSpan span)
      implements AlphabetEntry {
    public LiteralItem {
      Objects.requireNonNull(value, "value");
      Objects.requireNonNull(figurativeKind, "figurativeKind");
      Objects.requireNonNull(span, "span");
    }

    public LiteralItem(String value, boolean numericOrdinal, SourceSpan span) {
      this(value, numericOrdinal, FigurativeKind.NONE, span);
    }

    public boolean isLowValue() {
      return figurativeKind == FigurativeKind.LOW_VALUE;
    }

    public boolean isHighValue() {
      return figurativeKind == FigurativeKind.HIGH_VALUE;
    }
  }

  /** Ascending or descending {@code THRU}/{@code THROUGH} range between two single items. */
  record RangeItem(LiteralItem start, LiteralItem end, SourceSpan span) implements AlphabetEntry {
    public RangeItem {
      Objects.requireNonNull(start, "start");
      Objects.requireNonNull(end, "end");
      Objects.requireNonNull(span, "span");
    }
  }

  /** {@code ALSO} equivalence group sharing a single collating weight. */
  record AlsoItem(List<LiteralItem> items, SourceSpan span) implements AlphabetEntry {
    public AlsoItem {
      Objects.requireNonNull(items, "items");
      Objects.requireNonNull(span, "span");
      items = List.copyOf(items);
    }
  }
}
