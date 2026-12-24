package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

/** Immutable {@code SPECIAL-NAMES ALPHABET <name> IS ...} declaration. */
public record Alphabet(
    String name, SourceSpan nameSpan, Kind kind, List<AlphabetEntry> entries, SourceSpan span) {
  public enum Kind {
    STANDARD_1,
    STANDARD_2,
    NATIVE,
    EBCDIC,
    CUSTOM
  }

  public Alphabet {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(nameSpan, "nameSpan");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(entries, "entries");
    Objects.requireNonNull(span, "span");
    entries = List.copyOf(entries);
  }
}
