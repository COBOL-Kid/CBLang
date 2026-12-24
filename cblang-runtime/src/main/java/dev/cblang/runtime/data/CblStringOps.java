package dev.cblang.runtime.data;

/**
 * Runtime helpers for COBOL reference modification, {@code STRING}, {@code UNSTRING}, and {@code
 * INSPECT} statements.
 */
public final class CblStringOps {
  public static final int MODE_CHARACTERS = 0;
  public static final int MODE_ALL = 1;
  public static final int MODE_LEADING = 2;
  public static final int MODE_FIRST = 3;

  private CblStringOps() {}

  public record StringResult(String value, int pointer, boolean overflow) {}

  public record UnstringResult(
      String[] values,
      String[] delimiters,
      int[] counts,
      int receivingCount,
      int pointer,
      boolean overflow) {}

  // --- Reference Modification (1-based, bounds-checked) ---

  public static String refModGet(String s, long start) {
    int totalLen = s.length();
    int startIdx = checkRefModStart(start, totalLen);
    return s.substring(startIdx);
  }

  public static String refModGet(String s, long start, long len) {
    int totalLen = s.length();
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    return s.substring(startIdx, startIdx + sliceLen);
  }

  public static String refModSet(String target, long start, String value) {
    int totalLen = target.length();
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = totalLen - startIdx;
    return applyRefModSet(target, startIdx, sliceLen, value);
  }

  public static String refModSet(String target, long start, long len, String value) {
    int totalLen = target.length();
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    return applyRefModSet(target, startIdx, sliceLen, value);
  }

  public static String refModGet(byte[] buf, int off, int totalLen, long start) {
    int startIdx = checkRefModStart(start, totalLen);
    return CblCodec.getAlpha(buf, off + startIdx, totalLen - startIdx);
  }

  public static String refModGet(
      byte[] buf, int off, int totalLen, long start, CblEncoding encoding) {
    int startIdx = checkRefModStart(start, totalLen);
    return CblCodec.getAlpha(buf, off + startIdx, totalLen - startIdx, encoding);
  }

  public static String refModGet(byte[] buf, int off, int totalLen, long start, long len) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    return CblCodec.getAlpha(buf, off + startIdx, sliceLen);
  }

  public static String refModGet(
      byte[] buf, int off, int totalLen, long start, long len, CblEncoding encoding) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    return CblCodec.getAlpha(buf, off + startIdx, sliceLen, encoding);
  }

  public static void refModSet(byte[] buf, int off, int totalLen, long start, String value) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = totalLen - startIdx;
    CblCodec.putAlpha(buf, off + startIdx, sliceLen, value == null ? "" : value);
  }

  public static void refModSet(
      byte[] buf, int off, int totalLen, long start, String value, CblEncoding encoding) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = totalLen - startIdx;
    CblCodec.putAlpha(buf, off + startIdx, sliceLen, value == null ? "" : value, encoding);
  }

  public static void refModSet(
      byte[] buf, int off, int totalLen, long start, long len, String value) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    CblCodec.putAlpha(buf, off + startIdx, sliceLen, value == null ? "" : value);
  }

  public static void refModSet(
      byte[] buf, int off, int totalLen, long start, long len, String value, CblEncoding encoding) {
    int startIdx = checkRefModStart(start, totalLen);
    int sliceLen = checkRefModLength(start, len, totalLen);
    CblCodec.putAlpha(buf, off + startIdx, sliceLen, value == null ? "" : value, encoding);
  }

  private static int checkRefModStart(long start, int totalLen) {
    if (start < 1L || start > totalLen) {
      throw new IndexOutOfBoundsException(
          "COBOL reference modification start out of bounds: "
              + start
              + " (valid: 1.."
              + totalLen
              + ")");
    }
    return (int) (start - 1L);
  }

  private static int checkRefModLength(long start, long len, int totalLen) {
    long maxLen = totalLen - start + 1L;
    if (len < 1L || len > maxLen) {
      throw new IndexOutOfBoundsException(
          "COBOL reference modification length out of bounds: "
              + len
              + " at start "
              + start
              + " (valid: 1.."
              + maxLen
              + ")");
    }
    return (int) len;
  }

  private static String applyRefModSet(String target, int startIdx, int sliceLen, String value) {
    String fitted = CblData.fixAlpha(value == null ? "" : value, sliceLen);
    return target.substring(0, startIdx) + fitted + target.substring(startIdx + sliceLen);
  }

  // --- STRING ---

  public static StringResult string(
      String target, int pointer, String[] sources, String[] delimiters) {
    int targetLen = target.length();
    if (pointer < 1 || pointer > targetLen) {
      return new StringResult(target, pointer, true);
    }
    char[] out = target.toCharArray();
    int p = pointer - 1;
    boolean overflow = false;

    for (int i = 0; i < sources.length; i++) {
      String src = sources[i] == null ? "" : sources[i];
      String delim = delimiters[i];
      int end = src.length();
      if (delim != null && !delim.isEmpty()) {
        int idx = src.indexOf(delim);
        if (idx >= 0) {
          end = idx;
        }
      }
      for (int c = 0; c < end; c++) {
        if (p >= targetLen) {
          overflow = true;
          break;
        }
        out[p++] = src.charAt(c);
      }
      if (overflow) {
        break;
      }
    }
    return new StringResult(new String(out), p + 1, overflow);
  }

  // --- UNSTRING ---

  public static UnstringResult unstring(
      String source, int pointer, String[] delimiters, boolean[] allFlags, int[] targetLengths) {
    int srcLen = source.length();
    int numTargets = targetLengths.length;
    String[] values = new String[numTargets];
    String[] delimsFound = new String[numTargets];
    int[] counts = new int[numTargets];

    if (pointer < 1 || pointer > srcLen) {
      return new UnstringResult(values, delimsFound, counts, 0, pointer, true);
    }

    int p = pointer - 1;
    int receivingCount = 0;
    boolean hasDelims = delimiters != null && delimiters.length > 0;

    for (int t = 0; t < numTargets && p < srcLen; t++) {
      if (!hasDelims) {
        int take = Math.min(targetLengths[t], srcLen - p);
        values[t] = source.substring(p, p + take);
        delimsFound[t] = "";
        counts[t] = take;
        p += take;
        receivingCount++;
      } else {
        int bestPos = -1;
        int bestIdx = -1;
        for (int k = 0; k < delimiters.length; k++) {
          String d = delimiters[k];
          if (d == null || d.isEmpty()) {
            continue;
          }
          int idx = source.indexOf(d, p);
          if (idx >= 0 && (bestPos < 0 || idx < bestPos)) {
            bestPos = idx;
            bestIdx = k;
          }
        }
        if (bestPos < 0) {
          values[t] = source.substring(p);
          delimsFound[t] = "";
          counts[t] = srcLen - p;
          p = srcLen;
        } else {
          values[t] = source.substring(p, bestPos);
          String matchedDelim = delimiters[bestIdx];
          delimsFound[t] = matchedDelim;
          counts[t] = bestPos - p;
          p = bestPos + matchedDelim.length();
          if (allFlags != null && bestIdx < allFlags.length && allFlags[bestIdx]) {
            while (source.startsWith(matchedDelim, p)) {
              p += matchedDelim.length();
            }
          }
        }
        receivingCount++;
      }
    }

    boolean overflow = p < srcLen;
    return new UnstringResult(values, delimsFound, counts, receivingCount, p + 1, overflow);
  }

  // --- INSPECT ---

  public static long inspectTally(
      String target, int mode, String pattern, String beforeDelim, String afterDelim) {
    return inspectTally(
        target,
        new int[] {mode},
        new String[] {pattern},
        new String[] {beforeDelim},
        new String[] {afterDelim})[0];
  }

  public static long[] inspectTally(
      String target, int[] modes, String[] patterns, String[] beforeDelims, String[] afterDelims) {
    int n = modes.length;
    long[] counts = new long[n];
    int[] winStart = new int[n];
    int[] winEnd = new int[n];
    boolean[] leadingActive = new boolean[n];
    boolean[] firstUsed = new boolean[n];
    for (int r = 0; r < n; r++) {
      if (modes[r] != MODE_CHARACTERS) {
        String pat = patterns[r];
        if (pat == null || pat.isEmpty()) {
          throw new IllegalArgumentException("INSPECT TALLYING pattern must not be empty");
        }
      }
      int[] bounds = resolveInspectWindow(target, beforeDelims[r], afterDelims[r]);
      winStart[r] = bounds[0];
      winEnd[r] = bounds[1];
      leadingActive[r] = (modes[r] == MODE_LEADING);
    }

    int len = target.length();
    int pos = 0;
    while (pos < len) {
      int matchedRule = -1;
      int matchLen = 0;
      for (int r = 0; r < n; r++) {
        if (pos < winStart[r] || pos >= winEnd[r]) {
          continue;
        }
        int mode = modes[r];
        if (mode == MODE_CHARACTERS) {
          matchedRule = r;
          matchLen = 1;
          break;
        }
        String pat = patterns[r];
        int patLen = pat.length();
        if (pos + patLen > winEnd[r]) {
          continue;
        }
        if (mode == MODE_LEADING && !leadingActive[r]) {
          continue;
        }
        if (mode == MODE_FIRST && firstUsed[r]) {
          continue;
        }
        if ((mode == MODE_ALL || mode == MODE_LEADING || mode == MODE_FIRST)
            && target.regionMatches(pos, pat, 0, patLen)) {
          if (mode == MODE_FIRST) {
            firstUsed[r] = true;
          }
          matchedRule = r;
          matchLen = patLen;
          break;
        }
      }
      if (matchedRule >= 0) {
        counts[matchedRule]++;
        for (int k = 0; k < n; k++) {
          if (k != matchedRule && leadingActive[k] && pos + matchLen > winStart[k]) {
            leadingActive[k] = false;
          }
        }
        pos += matchLen;
      } else {
        for (int k = 0; k < n; k++) {
          if (leadingActive[k] && pos >= winStart[k]) {
            leadingActive[k] = false;
          }
        }
        pos++;
      }
    }
    return counts;
  }

  public static String inspectReplace(
      String target,
      int mode,
      String pattern,
      String replacement,
      String beforeDelim,
      String afterDelim) {
    return inspectReplace(
        target,
        new int[] {mode},
        new String[] {pattern},
        new String[] {replacement},
        new String[] {beforeDelim},
        new String[] {afterDelim});
  }

  public static String inspectReplace(
      String target,
      int[] modes,
      String[] patterns,
      String[] replacements,
      String[] beforeDelims,
      String[] afterDelims) {
    int n = modes.length;
    int[] winStart = new int[n];
    int[] winEnd = new int[n];
    boolean[] leadingActive = new boolean[n];
    boolean[] firstUsed = new boolean[n];
    for (int r = 0; r < n; r++) {
      int mode = modes[r];
      if (mode == MODE_CHARACTERS) {
        if (replacements[r] == null || replacements[r].length() != 1) {
          throw new IllegalArgumentException("INSPECT REPLACING CHARACTERS requires 1-char value");
        }
      } else {
        String pat = patterns[r];
        String repl = replacements[r];
        if (pat == null || repl == null || pat.isEmpty() || pat.length() != repl.length()) {
          throw new IllegalArgumentException(
              "INSPECT REPLACING pattern and replacement must have equal non-zero length");
        }
      }
      int[] bounds = resolveInspectWindow(target, beforeDelims[r], afterDelims[r]);
      winStart[r] = bounds[0];
      winEnd[r] = bounds[1];
      leadingActive[r] = (mode == MODE_LEADING);
    }

    char[] chars = target.toCharArray();
    int len = target.length();
    int pos = 0;
    while (pos < len) {
      int matchedRule = -1;
      int matchLen = 0;
      for (int r = 0; r < n; r++) {
        if (pos < winStart[r] || pos >= winEnd[r]) {
          continue;
        }
        int mode = modes[r];
        if (mode == MODE_CHARACTERS) {
          chars[pos] = replacements[r].charAt(0);
          matchedRule = r;
          matchLen = 1;
          break;
        }
        String pat = patterns[r];
        int patLen = pat.length();
        if (pos + patLen > winEnd[r]) {
          continue;
        }
        if (mode == MODE_LEADING && !leadingActive[r]) {
          continue;
        }
        if (mode == MODE_FIRST && firstUsed[r]) {
          continue;
        }
        if (target.regionMatches(pos, pat, 0, patLen)) {
          String repl = replacements[r];
          for (int j = 0; j < patLen; j++) {
            chars[pos + j] = repl.charAt(j);
          }
          if (mode == MODE_FIRST) {
            firstUsed[r] = true;
          }
          matchedRule = r;
          matchLen = patLen;
          break;
        }
      }
      if (matchedRule >= 0) {
        for (int k = 0; k < n; k++) {
          if (k != matchedRule && leadingActive[k] && pos + matchLen > winStart[k]) {
            leadingActive[k] = false;
          }
        }
        pos += matchLen;
      } else {
        for (int k = 0; k < n; k++) {
          if (leadingActive[k] && pos >= winStart[k]) {
            leadingActive[k] = false;
          }
        }
        pos++;
      }
    }
    return new String(chars);
  }

  public static String inspectConvert(
      String target, String from, String to, String beforeDelim, String afterDelim) {
    return inspectConvert(target, from, to, true, beforeDelim, afterDelim);
  }

  public static String inspectConvert(
      String target,
      String from,
      String to,
      boolean figurativeTo,
      String beforeDelim,
      String afterDelim) {
    if (from == null || to == null) {
      return target;
    }
    if (from.isEmpty() || to.isEmpty()) {
      throw new IllegalArgumentException("INSPECT CONVERTING FROM and TO must not be empty");
    }
    boolean singleTo = figurativeTo && to.length() == 1;
    if (!singleTo && from.length() != to.length()) {
      throw new IllegalArgumentException(
          "INSPECT CONVERTING FROM and TO must have equal length (or 1-char figurative TO)");
    }
    int[] bounds = resolveInspectWindow(target, beforeDelim, afterDelim);
    int start = bounds[0];
    int end = bounds[1];
    if (start >= end) {
      return target;
    }
    char[] chars = target.toCharArray();
    char singleChar = to.charAt(0);
    for (int i = start; i < end; i++) {
      int idx = from.indexOf(chars[i]);
      if (idx >= 0) {
        chars[i] = singleTo ? singleChar : to.charAt(idx);
      }
    }
    return new String(chars);
  }

  private static int[] resolveInspectWindow(String target, String beforeDelim, String afterDelim) {
    if ((beforeDelim != null && beforeDelim.isEmpty())
        || (afterDelim != null && afterDelim.isEmpty())) {
      throw new IllegalArgumentException(
          "INSPECT BEFORE/AFTER INITIAL delimiter must not be empty");
    }
    int start = 0;
    int end = target.length();
    if (afterDelim != null) {
      int afterIdx = target.indexOf(afterDelim);
      if (afterIdx < 0) {
        return new int[] {end, end};
      }
      start = afterIdx + afterDelim.length();
    }
    if (beforeDelim != null) {
      int beforeIdx = target.indexOf(beforeDelim);
      if (beforeIdx >= 0) {
        end = beforeIdx;
      }
    }
    return new int[] {start, end};
  }
}
