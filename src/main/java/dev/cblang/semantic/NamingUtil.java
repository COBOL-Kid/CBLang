package dev.cblang.semantic;

import dev.cblang.runtime.call.CblProgramNames;
import java.util.Objects;
import java.util.Set;

public final class NamingUtil {
  // Generated class member/parameter names that instance fields must not shadow.
  private static final Set<String> RESERVED_CLASS_MEMBERS =
      Set.of(
          "run",
          "main",
          "args",
          "getReturnCode",
          "invoke",
          "programId",
          "call",
          "isInitial",
          "isRecursive",
          "closeFiles",
          "close");

  // Package root identifiers imported or qualified in generated classes that fields must not
  // shadow.
  private static final Set<String> RESERVED_ROOT_PACKAGES = Set.of("java", "javax", "dev");

  // java.lang.Object methods that generated private procedure methods must not clash with.
  private static final Set<String> OBJECT_METHODS =
      Set.of(
          "toString",
          "hashCode",
          "equals",
          "getClass",
          "notify",
          "notifyAll",
          "wait",
          "clone",
          "finalize");

  private NamingUtil() {}

  public static String toPascalCaseClassName(String programId) {
    return CblProgramNames.toPascalCaseClassName(programId);
  }

  public static String resolveUniqueNestedClassName(String programId, Set<String> usedTypeNames) {
    Objects.requireNonNull(programId, "programId");
    Objects.requireNonNull(usedTypeNames, "usedTypeNames");
    String base = toPascalCaseClassName(programId);
    if (!containsIgnoreCase(usedTypeNames, base)) {
      return base;
    }
    int suffix = 2;
    while (true) {
      String candidate = base + suffix;
      if (!containsIgnoreCase(usedTypeNames, candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  public static String resolveUniqueViewClassName(String cobolName, Set<String> usedTypeNames) {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(usedTypeNames, "usedTypeNames");
    String pascal = toPascalCaseIdentifier(cobolName, "Record", true);
    String base = pascal + "View";
    if (!containsIgnoreCase(usedTypeNames, base) && !CblProgramNames.isShadowedTypeName(base)) {
      return base;
    }
    int suffix = 2;
    while (true) {
      String candidate = base + suffix;
      if (!containsIgnoreCase(usedTypeNames, candidate)
          && !CblProgramNames.isShadowedTypeName(candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  private static boolean containsIgnoreCase(Set<String> names, String candidate) {
    if (names.contains(candidate)) {
      return true;
    }
    for (String existing : names) {
      if (existing != null && existing.equalsIgnoreCase(candidate)) {
        return true;
      }
    }
    return false;
  }

  public static String resolveUniqueViewMethodName(
      String prefix, String cobolName, Set<String> usedNames) {
    Objects.requireNonNull(prefix, "prefix");
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(usedNames, "usedNames");
    String pascal = toPascalCaseIdentifier(cobolName, "Field", false);
    String base = prefix + pascal;
    if (!usedNames.contains(base) && !OBJECT_METHODS.contains(base)) {
      return base;
    }
    int suffix = 2;
    while (true) {
      String candidate = base + suffix;
      if (!usedNames.contains(candidate) && !OBJECT_METHODS.contains(candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  public static String toPascalCaseIdentifier(
      String cobolName, String fallback, boolean prefixDigitWithP) {
    return CblProgramNames.toPascalCaseIdentifier(cobolName, fallback, prefixDigitWithP);
  }

  public static String toCamelCaseFieldName(String cobolName) {
    Objects.requireNonNull(cobolName, "cobolName");
    String base = toRawCamelCase(cobolName, "field");
    if (isReservedFieldName(base)) {
      return base + "_";
    }
    return base;
  }

  public static String resolveUniqueFieldName(String cobolName, Set<String> usedFieldNames) {
    return resolveUniqueFieldName(cobolName, usedFieldNames, Set.of());
  }

  public static String resolveUniqueFieldName(
      String cobolName, Set<String> usedFieldNames, Set<String> extraReservedNames) {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(usedFieldNames, "usedFieldNames");
    Objects.requireNonNull(extraReservedNames, "extraReservedNames");
    String base = toCamelCaseFieldName(cobolName);
    if (extraReservedNames.contains(base)) {
      base = base + "_";
    }
    if (!usedFieldNames.contains(base)
        && !isReservedFieldName(base)
        && !extraReservedNames.contains(base)) {
      return base;
    }
    // Avoid double underscores when base already ends with '_' (e.g., class_ -> class_2).
    String prefix = base.endsWith("_") ? base : base + "_";
    int suffix = 2;
    while (true) {
      String candidate = prefix + suffix;
      if (!usedFieldNames.contains(candidate)
          && !isReservedFieldName(candidate)
          && !extraReservedNames.contains(candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  public static String resolveUniqueMethodName(String cobolName, Set<String> usedNames) {
    Objects.requireNonNull(cobolName, "cobolName");
    Objects.requireNonNull(usedNames, "usedNames");
    String raw = toRawCamelCase(cobolName, "proc");
    String base;
    if (raw.startsWith("_cbl") || raw.startsWith("_buf_")) {
      base = "p" + raw;
    } else if (isReservedMethodName(raw)) {
      base = raw + "_";
    } else {
      base = raw;
    }
    if (!usedNames.contains(base) && !isReservedMethodName(base)) {
      return base;
    }
    String prefix = base.endsWith("_") ? base : base + "_";
    int suffix = 2;
    while (true) {
      String candidate = prefix + suffix;
      if (!usedNames.contains(candidate) && !isReservedMethodName(candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  private static String toRawCamelCase(String cobolName, String fallback) {
    StringBuilder sb = new StringBuilder(cobolName.length());
    boolean inFirstSegment = true;
    boolean startOfSegment = true;
    for (int i = 0; i < cobolName.length(); i++) {
      char ch = cobolName.charAt(i);
      if (isAsciiAlnum(ch)) {
        if (inFirstSegment) {
          sb.append(toAsciiLower(ch));
        } else {
          sb.append(startOfSegment ? toAsciiUpper(ch) : toAsciiLower(ch));
        }
        startOfSegment = false;
      } else if (!startOfSegment) {
        // Only advance past the first segment after seeing at least one alphanumeric char.
        inFirstSegment = false;
        startOfSegment = true;
      }
    }
    if (sb.isEmpty()) {
      return fallback;
    }
    if (isAsciiDigit(sb.charAt(0))) {
      sb.insert(0, '_');
    }
    return sb.toString();
  }

  // Pure-ASCII uppercasing avoids Turkish tr-TR locale bugs and Unicode expansions ('ß' -> "SS").
  public static String canonicalCobolKey(String cobolName) {
    Objects.requireNonNull(cobolName, "cobolName");
    int len = cobolName.length();
    StringBuilder sb = null;
    for (int i = 0; i < len; i++) {
      char ch = cobolName.charAt(i);
      if (ch >= 'a' && ch <= 'z') {
        if (sb == null) {
          sb = new StringBuilder(len);
          sb.append(cobolName, 0, i);
        }
        sb.append((char) (ch - ('a' - 'A')));
      } else if (sb != null) {
        sb.append(ch);
      }
    }
    return sb == null ? cobolName : sb.toString();
  }

  static boolean isShadowedTypeName(String simpleName) {
    return CblProgramNames.isShadowedTypeName(simpleName);
  }

  private static boolean isReservedFieldName(String candidate) {
    return CblProgramNames.isJavaKeywordOrRestricted(candidate)
        || RESERVED_CLASS_MEMBERS.contains(candidate)
        || RESERVED_ROOT_PACKAGES.contains(candidate)
        || candidate.startsWith("_cbl")
        || candidate.startsWith("_buf_");
  }

  private static boolean isReservedMethodName(String candidate) {
    return CblProgramNames.isJavaKeywordOrRestricted(candidate)
        || RESERVED_CLASS_MEMBERS.contains(candidate)
        || OBJECT_METHODS.contains(candidate)
        || candidate.startsWith("_cbl")
        || candidate.startsWith("_buf_");
  }

  private static boolean isAsciiLetter(char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
  }

  private static boolean isAsciiDigit(char ch) {
    return ch >= '0' && ch <= '9';
  }

  private static boolean isAsciiAlnum(char ch) {
    return isAsciiLetter(ch) || isAsciiDigit(ch);
  }

  private static char toAsciiUpper(char ch) {
    return (ch >= 'a' && ch <= 'z') ? (char) (ch - ('a' - 'A')) : ch;
  }

  private static char toAsciiLower(char ch) {
    return (ch >= 'A' && ch <= 'Z') ? (char) (ch + ('a' - 'A')) : ch;
  }
}
