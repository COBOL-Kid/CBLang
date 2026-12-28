package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.SpecialNames;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.runtime.data.CblCollation;
import dev.cblang.runtime.data.CblEncoding;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class AlphabetValidator {
  private AlphabetValidator() {}

  static Alphabet resolveSpecialNames(
      SpecialNames specialNames,
      Map<String, Alphabet> effectiveAlphabets,
      Alphabet inheritedCollatingAlphabet,
      DiagnosticBag diagnostics) {
    if (specialNames == null || specialNames.isEmpty()) {
      return inheritedCollatingAlphabet;
    }
    Set<String> localAlphabetKeys = new HashSet<>();
    Set<String> invalidCustomAlphabets = new HashSet<>();
    for (Alphabet alpha : specialNames.alphabets()) {
      String key = NamingUtil.canonicalCobolKey(alpha.name());
      if (!localAlphabetKeys.add(key)) {
        diagnostics.error(
            alpha.nameSpan(), "Duplicate ALPHABET name '" + alpha.name() + "' in SPECIAL-NAMES");
        continue;
      }
      if (alpha.kind() == Alphabet.Kind.CUSTOM) {
        int errorsBefore = diagnostics.errors().size();
        validateCustomAlphabet(alpha, diagnostics);
        if (diagnostics.errors().size() > errorsBefore) {
          invalidCustomAlphabets.add(key);
          effectiveAlphabets.remove(key);
          continue;
        }
      }
      effectiveAlphabets.put(key, alpha);
    }
    if (specialNames.collatingSequence() == null) {
      return inheritedCollatingAlphabet;
    }
    String seqName = specialNames.collatingSequence();
    String seqKey = NamingUtil.canonicalCobolKey(seqName);
    if (invalidCustomAlphabets.contains(seqKey)) {
      return null;
    }
    Alphabet resolved = effectiveAlphabets.get(seqKey);
    if (resolved == null) {
      diagnostics.error(
          specialNames.collatingSequenceSpan(),
          "PROGRAM COLLATING SEQUENCE '"
              + seqName
              + "' does not match any ALPHABET declared in SPECIAL-NAMES");
      return null;
    }
    return resolved;
  }

  private static void validateCustomAlphabet(Alphabet alpha, DiagnosticBag diagnostics) {
    int errorsBefore = diagnostics.errors().size();
    Set<Character> seenChars = new HashSet<>();
    Set<Integer> seenOrdinals = new HashSet<>();
    for (AlphabetEntry entry : alpha.entries()) {
      if (entry instanceof AlphabetEntry.LiteralItem lit) {
        validateAlphabetLiteral(alpha.name(), lit, false, seenChars, seenOrdinals, diagnostics);
      } else if (entry instanceof AlphabetEntry.RangeItem range) {
        AlphabetEntry.LiteralItem start = range.start();
        AlphabetEntry.LiteralItem end = range.end();
        if (start.numericOrdinal() != end.numericOrdinal()) {
          diagnostics.error(
              range.span(),
              "THRU endpoints in ALPHABET '"
                  + alpha.name()
                  + "' must both be literals or both be ordinals");
          continue;
        }
        if (start.numericOrdinal()) {
          int s = parseAlphabetOrdinal(alpha.name(), start, diagnostics);
          int e = parseAlphabetOrdinal(alpha.name(), end, diagnostics);
          if (s >= 1 && e >= 1) {
            int step = s <= e ? 1 : -1;
            for (int ord = s; ; ord += step) {
              if (!seenOrdinals.add(ord)) {
                diagnostics.error(
                    range.span(),
                    "Duplicate ordinal " + ord + " in ALPHABET '" + alpha.name() + "'");
                break;
              }
              if (ord == e) {
                break;
              }
            }
          }
        } else {
          boolean startValid = validateRangeLiteralEndpoint(alpha.name(), start, true, diagnostics);
          boolean endValid = validateRangeLiteralEndpoint(alpha.name(), end, false, diagnostics);
          if (startValid && endValid) {
            recordRangeEndpoint(alpha.name(), start, seenChars, seenOrdinals, diagnostics);
            if (!sameRangeEndpoint(start, end)) {
              recordRangeEndpoint(alpha.name(), end, seenChars, seenOrdinals, diagnostics);
            }
          }
        }
      } else if (entry instanceof AlphabetEntry.AlsoItem also) {
        Boolean expectNumeric = null;
        for (AlphabetEntry.LiteralItem item : also.items()) {
          if (expectNumeric == null) {
            expectNumeric = item.numericOrdinal();
          } else if (expectNumeric != item.numericOrdinal()) {
            diagnostics.error(
                item.span(),
                "ALSO entries in ALPHABET '"
                    + alpha.name()
                    + "' cannot mix numeric ordinals and alphanumeric literals");
            continue;
          }
          validateAlphabetLiteral(alpha.name(), item, true, seenChars, seenOrdinals, diagnostics);
        }
      }
    }
    if (diagnostics.errors().size() == errorsBefore) {
      CblEncoding[] encodings = {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047};
      List<String> failedEncodings = new ArrayList<>();
      String firstFailure = null;
      for (CblEncoding encoding : encodings) {
        try {
          buildCollation(alpha, encoding);
        } catch (IllegalArgumentException ex) {
          failedEncodings.add(encoding.name());
          if (firstFailure == null) {
            firstFailure = ex.getMessage();
          }
        }
      }
      if (failedEncodings.size() == encodings.length) {
        diagnostics.error(
            alpha.nameSpan(), "Invalid ALPHABET '" + alpha.name() + "': " + firstFailure);
      } else if (!failedEncodings.isEmpty()) {
        diagnostics.warning(
            alpha.nameSpan(),
            "ALPHABET '"
                + alpha.name()
                + "' is invalid under "
                + String.join(", ", failedEncodings)
                + ": "
                + firstFailure);
      }
    }
  }

  private static boolean validateRangeLiteralEndpoint(
      String alphaName,
      AlphabetEntry.LiteralItem item,
      boolean isStart,
      DiagnosticBag diagnostics) {
    if (item.isLowValue() || item.isHighValue()) {
      return true;
    }
    if (item.value().length() != 1) {
      diagnostics.error(
          item.span(),
          "THRU "
              + (isStart ? "start" : "end")
              + " literal in ALPHABET '"
              + alphaName
              + "' must be a single character");
      return false;
    }
    if (item.value().charAt(0) > 0xFF) {
      diagnostics.error(
          item.span(),
          "THRU literals in ALPHABET '" + alphaName + "' must be single-byte Latin-1 characters");
      return false;
    }
    return true;
  }

  private static boolean sameRangeEndpoint(
      AlphabetEntry.LiteralItem a, AlphabetEntry.LiteralItem b) {
    if (a.figurativeKind() != AlphabetEntry.FigurativeKind.NONE
        || b.figurativeKind() != AlphabetEntry.FigurativeKind.NONE) {
      return a.figurativeKind() == b.figurativeKind();
    }
    return a.value().charAt(0) == b.value().charAt(0);
  }

  private static void recordRangeEndpoint(
      String alphaName,
      AlphabetEntry.LiteralItem item,
      Set<Character> seenChars,
      Set<Integer> seenOrdinals,
      DiagnosticBag diagnostics) {
    if (item.isLowValue()) {
      if (!seenOrdinals.add(1)) {
        diagnostics.error(item.span(), "Duplicate LOW-VALUE in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    if (item.isHighValue()) {
      if (!seenOrdinals.add(256)) {
        diagnostics.error(item.span(), "Duplicate HIGH-VALUE in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    char c = item.value().charAt(0);
    if (!seenChars.add(c)) {
      diagnostics.error(
          item.span(), "Duplicate character '" + c + "' in ALPHABET '" + alphaName + "'");
    }
  }

  private static void validateAlphabetLiteral(
      String alphaName,
      AlphabetEntry.LiteralItem lit,
      boolean requireSingleChar,
      Set<Character> seenChars,
      Set<Integer> seenOrdinals,
      DiagnosticBag diagnostics) {
    if (lit.isLowValue()) {
      if (!seenOrdinals.add(1)) {
        diagnostics.error(lit.span(), "Duplicate LOW-VALUE in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    if (lit.isHighValue()) {
      if (!seenOrdinals.add(256)) {
        diagnostics.error(lit.span(), "Duplicate HIGH-VALUE in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    if (lit.numericOrdinal()) {
      int ord = parseAlphabetOrdinal(alphaName, lit, diagnostics);
      if (ord >= 1 && !seenOrdinals.add(ord)) {
        diagnostics.error(
            lit.span(), "Duplicate ordinal " + ord + " in ALPHABET '" + alphaName + "'");
      }
      return;
    }
    String val = lit.value();
    if (requireSingleChar && val.length() != 1) {
      diagnostics.error(
          lit.span(), "ALSO literal in ALPHABET '" + alphaName + "' must be a single character");
      return;
    }
    if (val.isEmpty()) {
      diagnostics.error(lit.span(), "Literal in ALPHABET '" + alphaName + "' must not be empty");
      return;
    }
    for (int i = 0; i < val.length(); i++) {
      char c = val.charAt(i);
      if (c > 0xFF) {
        diagnostics.error(
            lit.span(),
            "Character U+"
                + Integer.toHexString(c)
                + " in ALPHABET '"
                + alphaName
                + "' is not representable in a single-byte encoding");
        return;
      }
      if (!seenChars.add(c)) {
        diagnostics.error(
            lit.span(), "Duplicate character '" + c + "' in ALPHABET '" + alphaName + "'");
        return;
      }
    }
  }

  private static int parseAlphabetOrdinal(
      String alphaName, AlphabetEntry.LiteralItem lit, DiagnosticBag diagnostics) {
    try {
      int ord = Integer.parseInt(lit.value());
      if (ord < 1 || ord > 256) {
        diagnostics.error(
            lit.span(),
            "Ordinal " + ord + " in ALPHABET '" + alphaName + "' must be between 1 and 256");
        return -1;
      }
      return ord;
    } catch (NumberFormatException e) {
      diagnostics.error(
          lit.span(),
          "Ordinal '"
              + lit.value()
              + "' in ALPHABET '"
              + alphaName
              + "' must be an integer between 1 and 256");
      return -1;
    }
  }

  static CblCollation buildCollation(Alphabet alpha, CblEncoding encoding) {
    List<CblCollation.Entry> entries = new ArrayList<>();
    for (AlphabetEntry entry : alpha.entries()) {
      if (entry instanceof AlphabetEntry.LiteralItem lit) {
        appendCollationLiteral(lit, entries);
      } else if (entry instanceof AlphabetEntry.RangeItem range) {
        if (range.start().numericOrdinal()) {
          entries.add(
              new CblCollation.OrdinalRange(
                  Integer.parseInt(range.start().value()), Integer.parseInt(range.end().value())));
        } else {
          char startChar = resolveCollationChar(range.start(), encoding);
          char endChar = resolveCollationChar(range.end(), encoding);
          entries.add(new CblCollation.CharRange(startChar, endChar));
        }
      } else if (entry instanceof AlphabetEntry.AlsoItem also) {
        List<CblCollation.Entry> members = new ArrayList<>();
        for (AlphabetEntry.LiteralItem m : also.items()) {
          appendCollationLiteral(m, members);
        }
        entries.add(new CblCollation.Also(members));
      }
    }
    return CblCollation.custom(encoding, entries);
  }

  private static char resolveCollationChar(AlphabetEntry.LiteralItem lit, CblEncoding encoding) {
    if (lit.isLowValue()) {
      return encoding.decodeByte((byte) 0);
    }
    if (lit.isHighValue()) {
      return encoding.decodeByte((byte) 0xFF);
    }
    if (lit.value().length() != 1) {
      throw new IllegalArgumentException(
          "ALPHABET THRU range endpoints must be single-character literals");
    }
    return lit.value().charAt(0);
  }

  private static void appendCollationLiteral(
      AlphabetEntry.LiteralItem lit, List<CblCollation.Entry> out) {
    if (lit.isLowValue()) {
      out.add(new CblCollation.SingleOrdinal(1));
      return;
    }
    if (lit.isHighValue()) {
      out.add(new CblCollation.SingleOrdinal(256));
      return;
    }
    if (lit.numericOrdinal()) {
      out.add(new CblCollation.SingleOrdinal(Integer.parseInt(lit.value())));
      return;
    }
    String val = lit.value();
    for (int i = 0; i < val.length(); i++) {
      out.add(new CblCollation.SingleChar(val.charAt(i)));
    }
  }
}
