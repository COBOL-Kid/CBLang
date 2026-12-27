package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.SpecialNames;
import dev.cblang.diagnostic.DiagnosticBag;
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
          if (start.value().length() != 1) {
            diagnostics.error(
                start.span(),
                "THRU start literal in ALPHABET '" + alpha.name() + "' must be a single character");
          } else if (end.value().length() != 1) {
            diagnostics.error(
                end.span(),
                "THRU end literal in ALPHABET '" + alpha.name() + "' must be a single character");
          } else {
            char sc = start.value().charAt(0);
            char ec = end.value().charAt(0);
            if (sc > 0xFF || ec > 0xFF) {
              diagnostics.error(
                  range.span(),
                  "THRU literals in ALPHABET '"
                      + alpha.name()
                      + "' must be single-byte Latin-1 characters");
            } else {
              if (!seenChars.add(sc)) {
                diagnostics.error(
                    start.span(),
                    "Duplicate character '" + sc + "' in ALPHABET '" + alpha.name() + "'");
              }
              if (ec != sc && !seenChars.add(ec)) {
                diagnostics.error(
                    end.span(),
                    "Duplicate character '" + ec + "' in ALPHABET '" + alpha.name() + "'");
              }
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
          DataDivisionValidator.buildCollation(alpha, encoding);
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

  private static void validateAlphabetLiteral(
      String alphaName,
      AlphabetEntry.LiteralItem lit,
      boolean requireSingleChar,
      Set<Character> seenChars,
      Set<Integer> seenOrdinals,
      DiagnosticBag diagnostics) {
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
}
