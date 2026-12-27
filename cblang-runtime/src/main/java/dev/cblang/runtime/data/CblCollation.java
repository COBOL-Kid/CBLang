package dev.cblang.runtime.data;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Immutable single-byte COBOL collating sequence mapping Latin-1 character codes ({@code 0..255})
 * to collating ranks ({@code 0..255}), with pre-resolved {@link #lowValue()} and {@link
 * #highValue()} characters for {@code PROCEDURE DIVISION} figurative constants.
 */
public final class CblCollation {
  private static final CblCollation NATIVE_ASCII = buildFromEncoding(CblEncoding.ASCII);
  private static final CblCollation NATIVE_IBM_037 = buildFromEncoding(CblEncoding.IBM_037);
  private static final CblCollation NATIVE_IBM_1047 = buildFromEncoding(CblEncoding.IBM_1047);
  private static final CblCollation STANDARD_1 = NATIVE_ASCII;
  // ISO 646 IRV shares exact 0x00..0x7F ordering with ASCII; 0x80..0xFF follow ISO-8859-1 order.
  private static final CblCollation STANDARD_2 = NATIVE_ASCII;

  private final int[] weights;
  private final char lowValue;
  private final char highValue;
  private final boolean identityAscii;

  private CblCollation(int[] weights, char lowValue, char highValue, boolean identityAscii) {
    this.weights = weights;
    this.lowValue = lowValue;
    this.highValue = highValue;
    this.identityAscii = identityAscii;
  }

  /** Entry inside a custom {@code SPECIAL-NAMES ALPHABET} sequence. */
  public sealed interface Entry permits SingleChar, SingleOrdinal, CharRange, OrdinalRange, Also {}

  /** Single literal character entry. */
  public record SingleChar(char ch) implements Entry {}

  /** 1-based ordinal entry ({@code 1..256}) referring to the active native character set. */
  public record SingleOrdinal(int ordinal) implements Entry {
    public SingleOrdinal {
      if (ordinal < 1 || ordinal > 256) {
        throw new IllegalArgumentException(
            "Alphabet ordinal must be in range 1..256, got: " + ordinal);
      }
    }
  }

  /** Ascending or descending character literal range ({@code THRU}). */
  public record CharRange(char from, char to) implements Entry {}

  /** Ascending or descending 1-based ordinal range ({@code THRU}). */
  public record OrdinalRange(int from, int to) implements Entry {
    public OrdinalRange {
      if (from < 1 || from > 256 || to < 1 || to > 256) {
        throw new IllegalArgumentException(
            "Alphabet ordinal range must be in 1..256, got: " + from + " THRU " + to);
      }
    }
  }

  /** Equivalence group ({@code ALSO}) whose members share the same collating weight. */
  public record Also(List<Entry> members) implements Entry {
    public Also {
      if (members == null || members.size() < 2) {
        throw new IllegalArgumentException("ALSO equivalence group must contain at least 2 items");
      }
      for (Entry member : members) {
        if (!(member instanceof SingleChar || member instanceof SingleOrdinal)) {
          throw new IllegalArgumentException(
              "ALSO members must be single characters or ordinals, got: " + member);
        }
      }
      members = List.copyOf(members);
    }
  }

  public static CblCollation nativeFor(CblEncoding encoding) {
    if (encoding == null || encoding == CblEncoding.ASCII) {
      return NATIVE_ASCII;
    }
    if (encoding == CblEncoding.IBM_037) {
      return NATIVE_IBM_037;
    }
    if (encoding == CblEncoding.IBM_1047) {
      return NATIVE_IBM_1047;
    }
    return buildFromEncoding(encoding);
  }

  public static CblCollation standard1() {
    return STANDARD_1;
  }

  public static CblCollation standard2() {
    return STANDARD_2;
  }

  public static CblCollation ebcdic() {
    return NATIVE_IBM_037;
  }

  /**
   * Returns the fixed {@code IBM-037} EBCDIC collating sequence regardless of the supplied runtime
   * encoding, intentionally per Phase 4 design for {@code SPECIAL-NAMES ALPHABET ... IS EBCDIC}.
   * Use {@link #nativeFor(CblEncoding)} for {@code NATIVE} encoding-dependent order.
   */
  public static CblCollation ebcdic(CblEncoding encoding) {
    return NATIVE_IBM_037;
  }

  public static CblCollation custom(CblEncoding encoding, List<Entry> entries) {
    Objects.requireNonNull(entries, "entries must not be null");
    CblEncoding enc = encoding == null ? CblEncoding.ASCII : encoding;
    RankBuilder rb = new RankBuilder();

    for (Entry entry : entries) {
      Objects.requireNonNull(entry, "Alphabet entry must not be null");
      if (entry instanceof SingleChar sc) {
        char c = validateSingleByte(enc, sc.ch());
        if (rb.assigned[c]) {
          throw new IllegalArgumentException(
              "Duplicate character U+" + Integer.toHexString(c) + " in alphabet");
        }
        rb.put(c, rb.nextRank++);
      } else if (entry instanceof SingleOrdinal so) {
        char c = enc.decodeByte((byte) (so.ordinal() - 1));
        if (rb.assigned[c]) {
          throw new IllegalArgumentException("Duplicate ordinal " + so.ordinal() + " in alphabet");
        }
        rb.put(c, rb.nextRank++);
      } else if (entry instanceof CharRange cr) {
        int startOrd = enc.nativeWeight(cr.from());
        int endOrd = enc.nativeWeight(cr.to());
        int step = startOrd <= endOrd ? 1 : -1;
        for (int ord = startOrd; ; ord += step) {
          char c = enc.decodeByte((byte) ord);
          if (rb.assigned[c]) {
            throw new IllegalArgumentException(
                "Duplicate character U+" + Integer.toHexString(c) + " in alphabet THRU range");
          }
          rb.put(c, rb.nextRank++);
          if (ord == endOrd) {
            break;
          }
        }
      } else if (entry instanceof OrdinalRange or) {
        int startOrd = or.from() - 1;
        int endOrd = or.to() - 1;
        int step = startOrd <= endOrd ? 1 : -1;
        for (int ord = startOrd; ; ord += step) {
          char c = enc.decodeByte((byte) ord);
          if (rb.assigned[c]) {
            throw new IllegalArgumentException(
                "Duplicate ordinal " + (ord + 1) + " in alphabet THRU range");
          }
          rb.put(c, rb.nextRank++);
          if (ord == endOrd) {
            break;
          }
        }
      } else if (entry instanceof Also also) {
        int r = rb.nextRank++;
        for (Entry member : also.members()) {
          char c =
              switch (member) {
                case SingleChar sc -> validateSingleByte(enc, sc.ch());
                case SingleOrdinal so -> enc.decodeByte((byte) (so.ordinal() - 1));
                default -> throw new IllegalStateException("Unexpected ALSO member: " + member);
              };
          if (rb.assigned[c]) {
            throw new IllegalArgumentException(
                "Duplicate character U+" + Integer.toHexString(c) + " in alphabet ALSO group");
          }
          rb.put(c, r);
        }
      }
    }

    // Unlisted characters follow in native encoding order.
    char[] b2c = enc.byteToCharTable();
    for (int ord = 0; ord < 256; ord++) {
      char c = b2c[ord];
      if (!rb.assigned[c]) {
        rb.put(c, rb.nextRank++);
      }
    }

    boolean isIdentity = true;
    for (int i = 0; i < 256; i++) {
      if (rb.weights[i] != i) {
        isIdentity = false;
        break;
      }
    }
    return new CblCollation(rb.weights, rb.lowChar, rb.highChar, isIdentity);
  }

  private static final class RankBuilder {
    final int[] weights = new int[256];
    final boolean[] assigned = new boolean[256];
    int nextRank = 0;
    int minRank = Integer.MAX_VALUE;
    int maxRank = Integer.MIN_VALUE;
    char lowChar = 0;
    char highChar = 0;

    void put(char c, int rank) {
      assigned[c] = true;
      weights[c] = rank;
      if (rank < minRank) {
        minRank = rank;
        lowChar = c;
      }
      if (rank >= maxRank) {
        maxRank = rank;
        highChar = c;
      }
    }
  }

  public int weight(char ch) {
    return ch <= 0xFF ? weights[ch] : ch;
  }

  public int compareChar(char a, char b) {
    if (identityAscii) {
      return a - b;
    }
    return weight(a) - weight(b);
  }

  public int compare(String a, String b) {
    int lenA = a.length();
    int lenB = b.length();
    int max = Math.max(lenA, lenB);
    for (int i = 0; i < max; i++) {
      char ca = i < lenA ? a.charAt(i) : ' ';
      char cb = i < lenB ? b.charAt(i) : ' ';
      int cmp = compareChar(ca, cb);
      if (cmp != 0) {
        return cmp;
      }
    }
    return 0;
  }

  public char lowValue() {
    return lowValue;
  }

  public char highValue() {
    return highValue;
  }

  public String lowValueString(int len) {
    return len <= 0 ? "" : String.valueOf(lowValue).repeat(len);
  }

  public String highValueString(int len) {
    return len <= 0 ? "" : String.valueOf(highValue).repeat(len);
  }

  public boolean isNativeAscii() {
    return identityAscii;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    return obj instanceof CblCollation other
        && lowValue == other.lowValue
        && highValue == other.highValue
        && Arrays.equals(weights, other.weights);
  }

  @Override
  public int hashCode() {
    int result = Arrays.hashCode(weights);
    result = 31 * result + lowValue;
    result = 31 * result + highValue;
    return result;
  }

  private static CblCollation buildFromEncoding(CblEncoding encoding) {
    int[] weights = new int[256];
    char[] b2c = encoding.byteToCharTable();
    for (int ord = 0; ord < 256; ord++) {
      weights[b2c[ord]] = ord;
    }
    return new CblCollation(weights, b2c[0], b2c[255], encoding == CblEncoding.ASCII);
  }

  private static char validateSingleByte(CblEncoding encoding, char c) {
    encoding.encodeChar(c);
    return c;
  }
}
