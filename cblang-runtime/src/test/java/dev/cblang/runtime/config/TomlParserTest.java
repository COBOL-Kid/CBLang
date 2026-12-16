package dev.cblang.runtime.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TomlParserTest {

  @Test
  @SuppressWarnings("unchecked")
  void parsesTablesDottedKeysStringsNumbersBooleansArraysAndComments() {
    String toml =
        """
        \uFEFF# Leading comment
        title = "CBLang \\"Phase 3\\"\\nLine2"
        literal = 'C:\\raw\\path'
        count = 42_000
        negative = -7
        enabled = true
        disabled = false
        nested.key = "dotted"

        [project]
        name = "payroll"
        sources = [
          "src/A.cbl", # inline comment
          "src/B.cbl",
        ]

        [profile.zos.runtime]
        file-backend = "jzos"
        """;

    Map<String, Object> doc = TomlParser.parse(toml);
    assertEquals("CBLang \"Phase 3\"\nLine2", doc.get("title"));
    assertEquals("C:\\raw\\path", doc.get("literal"));
    assertEquals(42_000L, doc.get("count"));
    assertEquals(-7L, doc.get("negative"));
    assertEquals(Boolean.TRUE, doc.get("enabled"));
    assertEquals(Boolean.FALSE, doc.get("disabled"));
    assertEquals("dotted", ((Map<String, Object>) doc.get("nested")).get("key"));

    Map<String, Object> project = (Map<String, Object>) doc.get("project");
    assertEquals("payroll", project.get("name"));
    assertEquals(List.of("src/A.cbl", "src/B.cbl"), project.get("sources"));

    Map<String, Object> profile = (Map<String, Object>) doc.get("profile");
    Map<String, Object> zos = (Map<String, Object>) profile.get("zos");
    Map<String, Object> runtime = (Map<String, Object>) zos.get("runtime");
    assertEquals("jzos", runtime.get("file-backend"));
  }

  @Test
  void rejectsMalformedTomlWithLineNumbers() {
    TomlParseException dupKey =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = 1\na = 2\n"));
    assertEquals(2, dupKey.line());

    TomlParseException dupTable =
        assertThrows(
            TomlParseException.class,
            () -> TomlParser.parse("[runtime]\na = \"x\"\n[runtime]\nb = \"y\"\n"));
    assertEquals(3, dupTable.line());

    TomlParseException badStr =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = \"unterminated\n"));
    assertEquals(1, badStr.line());

    TomlParseException badArr =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = [\"x\", \"y\""));
    assertEquals(1, badArr.line());

    TomlParseException scalarAsTable =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = 1\n[a]\nb = 2\n"));
    assertEquals(2, scalarAsTable.line());

    TomlParseException trailing =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = \"ok\" garbage\n"));
    assertTrue(trailing.getMessage().contains("Line 1:"));

    TomlParseException multiLineArrTrailing =
        assertThrows(
            TomlParseException.class,
            () ->
                TomlParser.parse(
                    """
                    sources = [
                      "a.cbl",
                      "b.cbl"
                    ] garbage
                    """));
    assertEquals(4, multiLineArrTrailing.line());
    assertTrue(multiLineArrTrailing.getMessage().contains("Line 4:"));

    assertEquals("A", TomlParser.parse("a = \"\\u0041\"\n").get("a"));
    TomlParseException plusEscape =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = \"\\u+041\"\n"));
    assertEquals(1, plusEscape.line());
    TomlParseException minusEscape =
        assertThrows(TomlParseException.class, () -> TomlParser.parse("a = \"\\u-041\"\n"));
    assertEquals(1, minusEscape.line());
  }
}
