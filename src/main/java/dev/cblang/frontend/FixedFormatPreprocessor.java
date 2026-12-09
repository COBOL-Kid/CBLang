package dev.cblang.frontend;

import dev.cblang.diagnostic.DiagnosticBag;

public final class FixedFormatPreprocessor {
  public static final int INDICATOR_COLUMN = SourcePreprocessor.INDICATOR_COLUMN;
  public static final int AREA_A_START = SourcePreprocessor.AREA_A_START;
  public static final int AREA_A_END = SourcePreprocessor.AREA_A_END;
  public static final int AREA_B_START = SourcePreprocessor.AREA_B_START;
  public static final int AREA_B_END = SourcePreprocessor.AREA_B_END;

  private FixedFormatPreprocessor() {}

  public static PreprocessedSource preprocess(
      String sourceName, String rawSource, DiagnosticBag diagnostics) {
    return SourcePreprocessor.preprocess(sourceName, rawSource, SourceFormat.FIXED, diagnostics);
  }

  static String formatChar(char ch) {
    return SourcePreprocessor.formatChar(ch);
  }
}
