package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/**
 * Immutable {@code CONFIGURATION SECTION} collating metadata ({@code OBJECT-COMPUTER ... PROGRAM
 * COLLATING SEQUENCE} and {@code SPECIAL-NAMES ALPHABET} declarations).
 */
public record SpecialNames(
    String collatingSequence,
    SourceSpan collatingSequenceSpan,
    List<Alphabet> alphabets,
    SourceSpan span) {
  public static final SpecialNames EMPTY = new SpecialNames(null, null, List.of(), null);

  public SpecialNames {
    Objects.requireNonNull(alphabets, "alphabets");
    alphabets = List.copyOf(alphabets);
  }

  public boolean isEmpty() {
    return collatingSequence == null && alphabets.isEmpty();
  }
}
