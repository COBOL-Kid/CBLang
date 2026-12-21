package dev.cblang.runtime.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight, zero-dependency TOML subset parser for {@code cblang.toml}.
 *
 * <p>Supports tables ({@code [a.b]}), dotted keys, basic and literal strings, integers, booleans,
 * single-line and multi-line arrays, and {@code #} comments.
 */
public final class TomlParser {
  private final String src;
  private final int len;
  private int pos;
  private int line = 1;

  private TomlParser(String src) {
    if (src != null && !src.isEmpty() && src.charAt(0) == '\uFEFF') {
      src = src.substring(1);
    }
    this.src = src == null ? "" : src;
    this.len = this.src.length();
  }

  public static Map<String, Object> parse(String content) {
    return parseWithLines(content).root();
  }

  record ParsedToml(Map<String, Object> root, Map<List<String>, Integer> lines) {}

  static ParsedToml parseWithLines(String content) {
    return new TomlParser(content).parseDocument();
  }

  @SuppressWarnings("unchecked")
  private ParsedToml parseDocument() {
    Map<String, Object> root = new LinkedHashMap<>();
    Map<List<String>, Integer> lines = new LinkedHashMap<>();
    Map<String, Object> currentTable = root;
    List<String> currentTablePath = List.of();
    // Tracks table paths explicitly declared with [header] so duplicate [header] is rejected.
    Map<List<String>, Integer> declaredHeaders = new LinkedHashMap<>();

    while (pos < len) {
      skipWhitespaceAndCommentsAndNewlines();
      if (pos >= len) {
        break;
      }
      int stmtLine = line;
      char c = src.charAt(pos);
      if (c == '[') {
        pos++;
        if (pos < len && src.charAt(pos) == '[') {
          throw new TomlParseException(stmtLine, "Array of tables '[[...]]' is not supported");
        }
        List<String> path = parseKeyPath();
        skipHorizontalWhitespace();
        if (pos >= len || src.charAt(pos) != ']') {
          throw new TomlParseException(stmtLine, "Expected ']' to close table header");
        }
        pos++;
        expectEndOfLine(stmtLine);
        if (declaredHeaders.containsKey(path)) {
          throw new TomlParseException(
              stmtLine, "Duplicate table header '[" + String.join(".", path) + "]'");
        }
        declaredHeaders.put(path, stmtLine);
        currentTable = navigateOrCreateTable(root, path, stmtLine);
        currentTablePath = List.copyOf(path);
        recordPathLines(lines, currentTablePath, stmtLine, true);
      } else {
        List<String> keyPath = parseKeyPath();
        skipHorizontalWhitespace();
        if (pos >= len || src.charAt(pos) != '=') {
          throw new TomlParseException(stmtLine, "Expected '=' after key");
        }
        pos++;
        skipHorizontalWhitespace();
        List<String> fullPath = appendPath(currentTablePath, keyPath);
        Object value = parseValue(stmtLine, fullPath, lines);
        expectEndOfLine(this.line);

        Map<String, Object> target = currentTable;
        if (keyPath.size() > 1) {
          target =
              navigateOrCreateTable(currentTable, keyPath.subList(0, keyPath.size() - 1), stmtLine);
        }
        String leaf = keyPath.get(keyPath.size() - 1);
        if (target.containsKey(leaf)) {
          throw new TomlParseException(stmtLine, "Duplicate key '" + leaf + "'");
        }
        target.put(leaf, value);
        recordPathLines(lines, fullPath, stmtLine, false);
      }
    }
    return new ParsedToml(root, lines);
  }

  private static void recordPathLines(
      Map<List<String>, Integer> lines, List<String> fullPath, int stmtLine, boolean header) {
    for (int i = 1; i < fullPath.size(); i++) {
      lines.putIfAbsent(List.copyOf(fullPath.subList(0, i)), stmtLine);
    }
    if (header) {
      lines.put(fullPath, stmtLine);
    } else {
      lines.putIfAbsent(fullPath, stmtLine);
    }
  }

  private static List<String> appendPath(List<String> prefix, List<String> suffix) {
    List<String> out = new ArrayList<>(prefix.size() + suffix.size());
    out.addAll(prefix);
    out.addAll(suffix);
    return List.copyOf(out);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> navigateOrCreateTable(
      Map<String, Object> base, List<String> path, int stmtLine) {
    Map<String, Object> cur = base;
    for (String segment : path) {
      Object existing = cur.get(segment);
      if (existing == null) {
        Map<String, Object> next = new LinkedHashMap<>();
        cur.put(segment, next);
        cur = next;
      } else if (existing instanceof Map<?, ?> map) {
        cur = (Map<String, Object>) map;
      } else {
        throw new TomlParseException(
            stmtLine, "Cannot redefine scalar key '" + segment + "' as a table");
      }
    }
    return cur;
  }

  private List<String> parseKeyPath() {
    List<String> parts = new ArrayList<>();
    while (true) {
      skipHorizontalWhitespace();
      parts.add(parseKeySegment());
      skipHorizontalWhitespace();
      if (pos < len && src.charAt(pos) == '.') {
        pos++;
      } else {
        break;
      }
    }
    return parts;
  }

  private String parseKeySegment() {
    if (pos >= len) {
      throw new TomlParseException(line, "Expected key");
    }
    char c = src.charAt(pos);
    if (c == '"') {
      return parseBasicString();
    }
    if (c == '\'') {
      return parseLiteralString();
    }
    int start = pos;
    while (pos < len && isBareKeyChar(src.charAt(pos))) {
      pos++;
    }
    if (pos == start) {
      throw new TomlParseException(line, "Unexpected character '" + c + "' in key");
    }
    return src.substring(start, pos);
  }

  private static boolean isBareKeyChar(char c) {
    return (c >= 'A' && c <= 'Z')
        || (c >= 'a' && c <= 'z')
        || (c >= '0' && c <= '9')
        || c == '_'
        || c == '-';
  }

  private Object parseValue(
      int valueLine, List<String> valuePath, Map<List<String>, Integer> lines) {
    if (pos >= len) {
      throw new TomlParseException(valueLine, "Expected value");
    }
    char c = src.charAt(pos);
    if (c == '"') {
      return parseBasicString();
    }
    if (c == '\'') {
      return parseLiteralString();
    }
    if (c == '[') {
      return parseArray(valuePath, lines);
    }
    if (startsWithKeyword("true")) {
      pos += 4;
      return Boolean.TRUE;
    }
    if (startsWithKeyword("false")) {
      pos += 5;
      return Boolean.FALSE;
    }
    if (c == '+' || c == '-' || (c >= '0' && c <= '9')) {
      return parseInteger(valueLine);
    }
    throw new TomlParseException(valueLine, "Unexpected value starting with '" + c + "'");
  }

  private boolean startsWithKeyword(String kw) {
    if (pos + kw.length() > len || !src.regionMatches(pos, kw, 0, kw.length())) {
      return false;
    }
    if (pos + kw.length() == len) {
      return true;
    }
    char next = src.charAt(pos + kw.length());
    return !isBareKeyChar(next);
  }

  private String parseBasicString() {
    int startLine = line;
    pos++; // consume opening '"'
    StringBuilder sb = new StringBuilder();
    while (pos < len) {
      char c = src.charAt(pos++);
      if (c == '"') {
        return sb.toString();
      }
      if (c == '\n' || c == '\r') {
        throw new TomlParseException(startLine, "Unterminated basic string");
      }
      if (c == '\\') {
        if (pos >= len) {
          throw new TomlParseException(startLine, "Unterminated escape sequence");
        }
        char esc = src.charAt(pos++);
        switch (esc) {
          case '"' -> sb.append('"');
          case '\\' -> sb.append('\\');
          case 'n' -> sb.append('\n');
          case 'r' -> sb.append('\r');
          case 't' -> sb.append('\t');
          case 'b' -> sb.append('\b');
          case 'f' -> sb.append('\f');
          case 'u' -> sb.appendCodePoint(parseUnicodeEscape(4, startLine));
          case 'U' -> sb.appendCodePoint(parseUnicodeEscape(8, startLine));
          default ->
              throw new TomlParseException(startLine, "Unknown escape sequence '\\" + esc + "'");
        }
      } else {
        sb.append(c);
      }
    }
    throw new TomlParseException(startLine, "Unterminated basic string");
  }

  private int parseUnicodeEscape(int digits, int startLine) {
    if (pos + digits > len) {
      throw new TomlParseException(startLine, "Incomplete unicode escape");
    }
    String hex = src.substring(pos, pos + digits);
    pos += digits;
    for (int i = 0; i < hex.length(); i++) {
      char c = hex.charAt(i);
      boolean isHex = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
      if (!isHex) {
        throw new TomlParseException(startLine, "Invalid unicode escape: " + hex);
      }
    }
    try {
      int cp = Integer.parseInt(hex, 16);
      if (!Character.isValidCodePoint(cp) || (cp >= 0xD800 && cp <= 0xDFFF)) {
        throw new TomlParseException(startLine, "Invalid unicode scalar value: " + hex);
      }
      return cp;
    } catch (NumberFormatException e) {
      throw new TomlParseException(startLine, "Invalid unicode escape: " + hex);
    }
  }

  private String parseLiteralString() {
    int startLine = line;
    pos++; // consume opening '\''
    StringBuilder sb = new StringBuilder();
    while (pos < len) {
      char c = src.charAt(pos++);
      if (c == '\'') {
        return sb.toString();
      }
      if (c == '\n' || c == '\r') {
        throw new TomlParseException(startLine, "Unterminated literal string");
      }
      sb.append(c);
    }
    throw new TomlParseException(startLine, "Unterminated literal string");
  }

  private Long parseInteger(int valueLine) {
    int start = pos;
    if (src.charAt(pos) == '+' || src.charAt(pos) == '-') {
      pos++;
    }
    int digitStart = pos;
    StringBuilder digits = new StringBuilder();
    if (start < digitStart && src.charAt(start) == '-') {
      digits.append('-');
    }
    boolean prevUnderscore = false;
    while (pos < len) {
      char c = src.charAt(pos);
      if (c >= '0' && c <= '9') {
        digits.append(c);
        prevUnderscore = false;
        pos++;
      } else if (c == '_') {
        if (pos == digitStart || prevUnderscore) {
          throw new TomlParseException(valueLine, "Invalid underscore in integer literal");
        }
        prevUnderscore = true;
        pos++;
      } else {
        break;
      }
    }
    if (pos == digitStart || prevUnderscore) {
      throw new TomlParseException(valueLine, "Invalid integer literal");
    }
    try {
      return Long.parseLong(digits.toString());
    } catch (NumberFormatException e) {
      throw new TomlParseException(valueLine, "Integer out of range: " + src.substring(start, pos));
    }
  }

  private List<Object> parseArray(List<String> arrayPath, Map<List<String>, Integer> lines) {
    int startLine = line;
    pos++; // consume '['
    List<Object> items = new ArrayList<>();
    while (true) {
      skipWhitespaceAndCommentsAndNewlines();
      if (pos >= len) {
        throw new TomlParseException(startLine, "Unterminated array");
      }
      if (src.charAt(pos) == ']') {
        pos++;
        return items;
      }
      int elemLine = line;
      List<String> elemPath = appendPath(arrayPath, List.of("[" + items.size() + "]"));
      lines.put(elemPath, elemLine);
      items.add(parseValue(elemLine, elemPath, lines));
      skipWhitespaceAndCommentsAndNewlines();
      if (pos >= len) {
        throw new TomlParseException(startLine, "Unterminated array");
      }
      char sep = src.charAt(pos);
      if (sep == ',') {
        pos++;
      } else if (sep == ']') {
        pos++;
        return items;
      } else {
        throw new TomlParseException(line, "Expected ',' or ']' in array");
      }
    }
  }

  private void skipHorizontalWhitespace() {
    while (pos < len) {
      char c = src.charAt(pos);
      if (c == ' ' || c == '\t') {
        pos++;
      } else {
        break;
      }
    }
  }

  private void skipWhitespaceAndCommentsAndNewlines() {
    while (pos < len) {
      char c = src.charAt(pos);
      if (c == ' ' || c == '\t') {
        pos++;
      } else if (c == '\r') {
        pos++;
        if (pos < len && src.charAt(pos) == '\n') {
          pos++;
        }
        line++;
      } else if (c == '\n') {
        pos++;
        line++;
      } else if (c == '#') {
        skipCommentToEndOfLine();
      } else {
        break;
      }
    }
  }

  private void skipCommentToEndOfLine() {
    while (pos < len) {
      char c = src.charAt(pos);
      if (c == '\n' || c == '\r') {
        break;
      }
      pos++;
    }
  }

  private void expectEndOfLine(int stmtLine) {
    skipHorizontalWhitespace();
    if (pos < len && src.charAt(pos) == '#') {
      skipCommentToEndOfLine();
    }
    if (pos >= len) {
      return;
    }
    char c = src.charAt(pos);
    if (c == '\r') {
      pos++;
      if (pos < len && src.charAt(pos) == '\n') {
        pos++;
      }
      line++;
    } else if (c == '\n') {
      pos++;
      line++;
    } else {
      throw new TomlParseException(stmtLine, "Unexpected trailing content '" + c + "'");
    }
  }
}
