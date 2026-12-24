package dev.cblang.runtime.call;

import java.util.Objects;
import java.util.Set;

/**
 * Shared program class naming rules and shadowed-type tables used by both the compiler and {@link
 * CblProgramRegistry}.
 */
public final class CblProgramNames {
  // 51 JLS 21 reserved keywords (including '_'), 3 reserved literals, and 5 restricted type
  // identifiers.
  private static final Set<String> JAVA_KEYWORDS_AND_RESTRICTED =
      Set.of(
          "abstract",
          "assert",
          "boolean",
          "break",
          "byte",
          "case",
          "catch",
          "char",
          "class",
          "const",
          "continue",
          "default",
          "do",
          "double",
          "else",
          "enum",
          "extends",
          "final",
          "finally",
          "float",
          "for",
          "goto",
          "if",
          "implements",
          "import",
          "instanceof",
          "int",
          "interface",
          "long",
          "native",
          "new",
          "package",
          "private",
          "protected",
          "public",
          "return",
          "short",
          "static",
          "strictfp",
          "super",
          "switch",
          "synchronized",
          "this",
          "throw",
          "throws",
          "transient",
          "try",
          "void",
          "volatile",
          "while",
          "_",
          "true",
          "false",
          "null",
          "var",
          "yield",
          "record",
          "sealed",
          "permits");

  // Core JDK types referenced unqualified in generated classes that PROGRAM-ID must not shadow.
  private static final Set<String> JDK_SHADOWED_TYPES =
      Set.of(
          "BigDecimal",
          "BigInteger",
          "MathContext",
          "RoundingMode",
          "String",
          "StringBuilder",
          "StringBuffer",
          "System",
          "Math",
          "StrictMath",
          "Object",
          "Integer",
          "Character",
          "BufferedReader",
          "InputStreamReader",
          "IOException",
          "StandardCharsets",
          "LocalDate",
          "LocalTime",
          "Arrays",
          "Float",
          "Double",
          "Long",
          "BufferedWriter",
          "Files",
          "Path",
          "RandomAccessFile",
          "StandardOpenOption",
          "Throwable",
          "Exception",
          "RuntimeException",
          "Error",
          "SuppressWarnings",
          "Override",
          "Boolean",
          "Byte",
          "Short",
          "CharSequence",
          "Class");

  // cblang-runtime types imported unqualified in generated classes that PROGRAM-ID must not shadow.
  private static final Set<String> RUNTIME_SHADOWED_TYPES =
      Set.of(
          "CblRuntimeContext",
          "CblData",
          "CblCodec",
          "CblConsole",
          "CblControlFlowSignal",
          "CblStopRun",
          "CblExitSection",
          "CblAdvancing",
          "CblFile",
          "CblFileSpec",
          "CblOpenMode",
          "CblStartOp",
          "CblFileBackend",
          "CblFileHandle",
          "CblInteropException",
          "CblEdit",
          "CblStringOps",
          "CblFunctions",
          "CblInterop",
          "CblEncoding",
          "CblCollation",
          "CblSubprogram",
          "CblSubprogramProvider",
          "CblProgramNames",
          "CblProgramRegistry",
          "CblArg",
          "CblSlice",
          "CblObjectRef",
          "CblExitProgram",
          "CblCallException",
          "CblLinkageException");

  private CblProgramNames() {}

  public static String toPascalCaseClassName(String programId) {
    Objects.requireNonNull(programId, "programId");
    String base = toPascalCaseIdentifier(programId, "CobolProgram", true);
    if (isJavaKeywordOrRestricted(toAsciiLowerString(base)) || isShadowedTypeName(base)) {
      return base + "Program";
    }
    return base;
  }

  public static String toPascalCaseIdentifier(
      String cobolName, String fallback, boolean prefixDigitWithP) {
    StringBuilder sb = new StringBuilder(cobolName.length());
    boolean startOfSegment = true;
    for (int i = 0; i < cobolName.length(); i++) {
      char ch = cobolName.charAt(i);
      if (isAsciiAlnum(ch)) {
        sb.append(startOfSegment ? toAsciiUpper(ch) : toAsciiLower(ch));
        startOfSegment = false;
      } else {
        startOfSegment = true;
      }
    }
    if (sb.isEmpty()) {
      return fallback;
    }
    if (prefixDigitWithP && isAsciiDigit(sb.charAt(0))) {
      sb.insert(0, 'P');
    }
    return sb.toString();
  }

  public static boolean isJavaKeywordOrRestricted(String lowerAsciiCandidate) {
    return JAVA_KEYWORDS_AND_RESTRICTED.contains(lowerAsciiCandidate);
  }

  public static boolean isShadowedTypeName(String simpleName) {
    return JDK_SHADOWED_TYPES.contains(simpleName) || RUNTIME_SHADOWED_TYPES.contains(simpleName);
  }

  private static String toAsciiLowerString(String value) {
    int len = value.length();
    StringBuilder sb = null;
    for (int i = 0; i < len; i++) {
      char ch = value.charAt(i);
      if (ch >= 'A' && ch <= 'Z') {
        if (sb == null) {
          sb = new StringBuilder(len);
          sb.append(value, 0, i);
        }
        sb.append((char) (ch + ('a' - 'A')));
      } else if (sb != null) {
        sb.append(ch);
      }
    }
    return sb == null ? value : sb.toString();
  }

  private static boolean isAsciiAlnum(char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
  }

  private static boolean isAsciiDigit(char ch) {
    return ch >= '0' && ch <= '9';
  }

  private static char toAsciiUpper(char ch) {
    return (ch >= 'a' && ch <= 'z') ? (char) (ch - ('a' - 'A')) : ch;
  }

  private static char toAsciiLower(char ch) {
    return (ch >= 'A' && ch <= 'Z') ? (char) (ch + ('a' - 'A')) : ch;
  }
}
