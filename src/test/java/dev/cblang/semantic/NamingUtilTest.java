package dev.cblang.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NamingUtilTest {

  private static void assertValidAsciiJavaIdentifier(String name) {
    assertFalse(name.isEmpty(), "Identifier must not be empty");
    assertFalse("_".equals(name), "Identifier must not be '_'");
    assertTrue(Character.isJavaIdentifierStart(name.charAt(0)), "Invalid start char in: " + name);
    for (int i = 0; i < name.length(); i++) {
      char ch = name.charAt(i);
      assertTrue(ch < 128, "Expected pure ASCII in: " + name);
      assertTrue(Character.isJavaIdentifierPart(ch), "Invalid part char in: " + name);
    }
  }

  @Test
  void convertsProgramIdsToPascalCaseClassNames() {
    assertEquals("HelloWorld", NamingUtil.toPascalCaseClassName("HELLO-WORLD"));
    assertEquals("HelloWorld", NamingUtil.toPascalCaseClassName("hello-world"));
    assertEquals("HelloWorld", NamingUtil.toPascalCaseClassName("Hello-World"));
    assertEquals("WsCalc01", NamingUtil.toPascalCaseClassName("WS-CALC-01"));
    assertEquals("Hello", NamingUtil.toPascalCaseClassName("HELLO"));
    assertEquals("ABC", NamingUtil.toPascalCaseClassName("A-B-C"));
    assertEquals("Abc", NamingUtil.toPascalCaseClassName("ABC"));
    assertEquals("X", NamingUtil.toPascalCaseClassName("X"));
    assertEquals("Ws1a", NamingUtil.toPascalCaseClassName("WS-1A"));
    assertEquals("Ws1A", NamingUtil.toPascalCaseClassName("WS-1-A"));
    assertEquals("HelloWorld", NamingUtil.toPascalCaseClassName("--HELLO---WORLD__"));

    // Digit-leading program IDs get 'P' prefix.
    assertEquals("P100Main", NamingUtil.toPascalCaseClassName("100-MAIN"));
    assertEquals("P1stProg", NamingUtil.toPascalCaseClassName("1ST-PROG"));
    assertEquals("P123", NamingUtil.toPascalCaseClassName("123"));

    // Empty, blank, punctuation-only, and non-ASCII-only inputs fall back safely.
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName(""));
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName("   "));
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName("---"));
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName("___"));
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName("_"));
    assertEquals("CobolProgram", NamingUtil.toPascalCaseClassName("日本語"));

    // Java keywords, primitives, reserved literals, and restricted identifiers get "Program"
    // suffix.
    assertEquals("ClassProgram", NamingUtil.toPascalCaseClassName("CLASS"));
    assertEquals("IntProgram", NamingUtil.toPascalCaseClassName("INT"));
    assertEquals("LongProgram", NamingUtil.toPascalCaseClassName("LONG"));
    assertEquals("DoubleProgram", NamingUtil.toPascalCaseClassName("DOUBLE"));
    assertEquals("DefaultProgram", NamingUtil.toPascalCaseClassName("DEFAULT"));
    assertEquals("PackageProgram", NamingUtil.toPascalCaseClassName("PACKAGE"));
    assertEquals("RecordProgram", NamingUtil.toPascalCaseClassName("RECORD"));
    assertEquals("VarProgram", NamingUtil.toPascalCaseClassName("VAR"));
    assertEquals("YieldProgram", NamingUtil.toPascalCaseClassName("YIELD"));
    assertEquals("SealedProgram", NamingUtil.toPascalCaseClassName("SEALED"));
    assertEquals("PermitsProgram", NamingUtil.toPascalCaseClassName("PERMITS"));
    assertEquals("TrueProgram", NamingUtil.toPascalCaseClassName("TRUE"));
    assertEquals("FalseProgram", NamingUtil.toPascalCaseClassName("FALSE"));
    assertEquals("NullProgram", NamingUtil.toPascalCaseClassName("NULL"));

    // Core java.lang and java.math types get "Program" suffix to prevent shadowing.
    assertEquals("StringProgram", NamingUtil.toPascalCaseClassName("STRING"));
    assertEquals("StringBuilderProgram", NamingUtil.toPascalCaseClassName("STRING-BUILDER"));
    assertEquals("StringBufferProgram", NamingUtil.toPascalCaseClassName("STRING-BUFFER"));
    assertEquals("SystemProgram", NamingUtil.toPascalCaseClassName("SYSTEM"));
    assertEquals("MathProgram", NamingUtil.toPascalCaseClassName("MATH"));
    assertEquals("StrictMathProgram", NamingUtil.toPascalCaseClassName("STRICT-MATH"));
    assertEquals("ObjectProgram", NamingUtil.toPascalCaseClassName("OBJECT"));
    assertEquals("IntegerProgram", NamingUtil.toPascalCaseClassName("INTEGER"));
    assertEquals("CharacterProgram", NamingUtil.toPascalCaseClassName("CHARACTER"));
    assertEquals("BigDecimalProgram", NamingUtil.toPascalCaseClassName("BIG-DECIMAL"));
    assertEquals("BigIntegerProgram", NamingUtil.toPascalCaseClassName("BIG-INTEGER"));
    assertEquals("MathContextProgram", NamingUtil.toPascalCaseClassName("MATH-CONTEXT"));
    assertEquals("RoundingModeProgram", NamingUtil.toPascalCaseClassName("ROUNDING-MODE"));
    assertEquals("BufferedReaderProgram", NamingUtil.toPascalCaseClassName("BUFFERED-READER"));
    assertEquals(
        "InputStreamReaderProgram", NamingUtil.toPascalCaseClassName("INPUT-STREAM-READER"));
    assertEquals("IOExceptionProgram", NamingUtil.toPascalCaseClassName("I-O-EXCEPTION"));
    assertEquals("StandardCharsetsProgram", NamingUtil.toPascalCaseClassName("STANDARD-CHARSETS"));
    assertEquals("LocalDateProgram", NamingUtil.toPascalCaseClassName("LOCAL-DATE"));
    assertEquals("LocalTimeProgram", NamingUtil.toPascalCaseClassName("LOCAL-TIME"));

    // Ordinary non-keyword, non-shadowing COBOL PROGRAM-IDs stay clean PascalCase.
    assertEquals("Process", NamingUtil.toPascalCaseClassName("PROCESS"));
    assertEquals("Number", NamingUtil.toPascalCaseClassName("NUMBER"));
    assertEquals("Module", NamingUtil.toPascalCaseClassName("MODULE"));
    assertEquals("ErrorProgram", NamingUtil.toPascalCaseClassName("ERROR"));
    assertEquals("ExceptionProgram", NamingUtil.toPascalCaseClassName("EXCEPTION"));
    assertEquals("Runtime", NamingUtil.toPascalCaseClassName("RUNTIME"));
    assertEquals("Main", NamingUtil.toPascalCaseClassName("MAIN"));
    assertEquals("Run", NamingUtil.toPascalCaseClassName("RUN"));

    for (String input :
        List.of(
            "HELLO-WORLD",
            "100-MAIN",
            "",
            "CLASS",
            "INT",
            "STRING",
            "BIG-DECIMAL",
            "PROCESS",
            "MAIN")) {
      assertValidAsciiJavaIdentifier(NamingUtil.toPascalCaseClassName(input));
    }
  }

  @Test
  void convertsCobolNamesToCamelCaseFieldNames() {
    assertEquals("wsTotalAmt", NamingUtil.toCamelCaseFieldName("WS-TOTAL-AMT"));
    assertEquals("total", NamingUtil.toCamelCaseFieldName("TOTAL"));
    assertEquals("wsA1", NamingUtil.toCamelCaseFieldName("WS-A-1"));
    assertEquals("x", NamingUtil.toCamelCaseFieldName("X"));
    assertEquals("aBC", NamingUtil.toCamelCaseFieldName("A-B-C"));

    // Leading delimiters must not capitalize the first real segment.
    assertEquals("wsTotal", NamingUtil.toCamelCaseFieldName("--WS-TOTAL"));
    assertEquals("_1st", NamingUtil.toCamelCaseFieldName("_1ST"));

    // Digit-leading names get '_' prefix.
    assertEquals("_1stVal", NamingUtil.toCamelCaseFieldName("1ST-VAL"));
    assertEquals("_100", NamingUtil.toCamelCaseFieldName("100"));
    assertEquals("_1A", NamingUtil.toCamelCaseFieldName("1-A"));
    assertEquals("_99a", NamingUtil.toCamelCaseFieldName("99A"));

    // Empty / punctuation / underscore-only fallback.
    assertEquals("field", NamingUtil.toCamelCaseFieldName(""));
    assertEquals("field", NamingUtil.toCamelCaseFieldName("---"));
    assertEquals("field", NamingUtil.toCamelCaseFieldName("___"));
    assertEquals("field", NamingUtil.toCamelCaseFieldName("_"));

    // Java keywords, literals, restricted identifiers, and generated class members get '_'.
    assertEquals("class_", NamingUtil.toCamelCaseFieldName("CLASS"));
    assertEquals("int_", NamingUtil.toCamelCaseFieldName("INT"));
    assertEquals("double_", NamingUtil.toCamelCaseFieldName("DOUBLE"));
    assertEquals("default_", NamingUtil.toCamelCaseFieldName("DEFAULT"));
    assertEquals("const_", NamingUtil.toCamelCaseFieldName("CONST"));
    assertEquals("goto_", NamingUtil.toCamelCaseFieldName("GOTO"));
    assertEquals("true_", NamingUtil.toCamelCaseFieldName("TRUE"));
    assertEquals("false_", NamingUtil.toCamelCaseFieldName("FALSE"));
    assertEquals("null_", NamingUtil.toCamelCaseFieldName("NULL"));
    assertEquals("var_", NamingUtil.toCamelCaseFieldName("VAR"));
    assertEquals("yield_", NamingUtil.toCamelCaseFieldName("YIELD"));
    assertEquals("record_", NamingUtil.toCamelCaseFieldName("RECORD"));
    assertEquals("sealed_", NamingUtil.toCamelCaseFieldName("SEALED"));
    assertEquals("permits_", NamingUtil.toCamelCaseFieldName("PERMITS"));
    assertEquals("run_", NamingUtil.toCamelCaseFieldName("RUN"));
    assertEquals("main_", NamingUtil.toCamelCaseFieldName("MAIN"));
    assertEquals("args_", NamingUtil.toCamelCaseFieldName("ARGS"));

    // Multi-segment names starting with keywords and lowercase JDK type names remain clean.
    assertEquals("className", NamingUtil.toCamelCaseFieldName("CLASS-NAME"));
    assertEquals("ifFlag", NamingUtil.toCamelCaseFieldName("IF-FLAG"));
    assertEquals("runCount", NamingUtil.toCamelCaseFieldName("RUN-COUNT"));
    assertEquals("mainVal", NamingUtil.toCamelCaseFieldName("MAIN-VAL"));
    assertEquals("string", NamingUtil.toCamelCaseFieldName("STRING"));
    assertEquals("bigDecimal", NamingUtil.toCamelCaseFieldName("BIG-DECIMAL"));

    for (String input :
        List.of(
            "WS-TOTAL-AMT",
            "1ST-VAL",
            "_",
            "CLASS",
            "RECORD",
            "RUN",
            "MAIN",
            "ARGS",
            "--WS-TOTAL")) {
      assertValidAsciiJavaIdentifier(NamingUtil.toCamelCaseFieldName(input));
    }
  }

  @Test
  void resolvesFieldNameCollisionsDeterministicallyWithoutMutatingUsedSet() {
    // Pure non-mutating behavior verified by passing immutable Set.of(...).
    assertEquals("a1", NamingUtil.resolveUniqueFieldName("A-1", Set.of()));
    assertEquals("a1_2", NamingUtil.resolveUniqueFieldName("A1", Set.of("a1")));
    assertEquals("a1_3", NamingUtil.resolveUniqueFieldName("A--1", Set.of("a1", "a1_2")));
    assertEquals("aB_2", NamingUtil.resolveUniqueFieldName("A--B", Set.of("aB")));

    // Distinct casing does not collide.
    assertEquals("ws1A", NamingUtil.resolveUniqueFieldName("WS-1-A", Set.of("ws1a")));

    // Base ending with '_' gets single underscore before numeric suffix, disjoint from class2.
    assertEquals("class_2", NamingUtil.resolveUniqueFieldName("CLASS_", Set.of("class_")));
    assertEquals(
        "class2", NamingUtil.resolveUniqueFieldName("CLASS-2", Set.of("class_", "class_2")));

    // Digit-leading and fallback collisions disambiguate cleanly.
    assertEquals("_1st_2", NamingUtil.resolveUniqueFieldName("_1ST", Set.of("_1st")));
    assertEquals("field_2", NamingUtil.resolveUniqueFieldName("___", Set.of("field")));
  }

  @Test
  void handlesTurkishLocaleUnicodeNonExpansionAndNullInputs() {
    Locale original = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr-TR"));
      assertEquals("IfItem", NamingUtil.toPascalCaseClassName("IF-ITEM"));
      assertEquals("IdIndex", NamingUtil.toPascalCaseClassName("id-index"));
      assertEquals("IntProgram", NamingUtil.toPascalCaseClassName("INT"));
      assertEquals("wsItem", NamingUtil.toCamelCaseFieldName("WS-ITEM"));
      assertEquals("iIndex", NamingUtil.toCamelCaseFieldName("I-INDEX"));
      assertEquals("int_", NamingUtil.toCamelCaseFieldName("INT"));
      assertEquals("if_", NamingUtil.toCamelCaseFieldName("IF"));
      assertEquals("WS-ITEM", NamingUtil.canonicalCobolKey("ws-item"));
      assertEquals("I-INDEX", NamingUtil.canonicalCobolKey("i-index"));
    } finally {
      Locale.setDefault(original);
    }

    // Pure ASCII uppercasing does not perform Unicode multi-char expansions like 'ß' -> "SS".
    assertEquals("ß", NamingUtil.canonicalCobolKey("ß"));
    assertEquals("Stanbul01", NamingUtil.toPascalCaseClassName("İSTANBUL-01"));

    assertThrows(NullPointerException.class, () -> NamingUtil.toPascalCaseClassName(null));
    assertThrows(NullPointerException.class, () -> NamingUtil.toCamelCaseFieldName(null));
    assertThrows(NullPointerException.class, () -> NamingUtil.canonicalCobolKey(null));
    assertThrows(
        NullPointerException.class, () -> NamingUtil.resolveUniqueFieldName(null, Set.of()));
    assertThrows(NullPointerException.class, () -> NamingUtil.resolveUniqueFieldName("A", null));
  }

  @Test
  void resolvesProcedureMethodNamesSafelyWithoutMutatingUsedSet() {
    assertEquals("mainPara", NamingUtil.resolveUniqueMethodName("MAIN-PARA", Set.of()));
    assertEquals("mainPara_2", NamingUtil.resolveUniqueMethodName("MAIN-PARA", Set.of("mainPara")));
    assertEquals("_100Init", NamingUtil.resolveUniqueMethodName("100-INIT", Set.of()));
    assertEquals("toString_", NamingUtil.resolveUniqueMethodName("TO-STRING", Set.of()));
    assertEquals("hashCode_", NamingUtil.resolveUniqueMethodName("HASH-CODE", Set.of()));
    assertEquals("equals_", NamingUtil.resolveUniqueMethodName("EQUALS", Set.of()));
    assertEquals("getClass_", NamingUtil.resolveUniqueMethodName("GET-CLASS", Set.of()));
    assertEquals("notify_", NamingUtil.resolveUniqueMethodName("NOTIFY", Set.of()));
    assertEquals("notifyAll_", NamingUtil.resolveUniqueMethodName("NOTIFY-ALL", Set.of()));
    assertEquals("wait_", NamingUtil.resolveUniqueMethodName("WAIT", Set.of()));
    assertEquals("clone_", NamingUtil.resolveUniqueMethodName("CLONE", Set.of()));
    assertEquals("finalize_", NamingUtil.resolveUniqueMethodName("FINALIZE", Set.of()));
    assertEquals("run_", NamingUtil.resolveUniqueMethodName("RUN", Set.of()));
    assertEquals("main_", NamingUtil.resolveUniqueMethodName("MAIN", Set.of()));
    assertEquals("class_", NamingUtil.resolveUniqueMethodName("CLASS", Set.of()));
    assertEquals(
        "toString_2", NamingUtil.resolveUniqueMethodName("TO-STRING", Set.of("toString_")));
    assertThrows(
        NullPointerException.class, () -> NamingUtil.resolveUniqueMethodName(null, Set.of()));
    assertThrows(NullPointerException.class, () -> NamingUtil.resolveUniqueMethodName("A", null));
  }

  @Test
  void protectsFileIoJdkTypesFromProgramIdShadowing() {
    assertEquals("FilesProgram", NamingUtil.toPascalCaseClassName("FILES"));
    assertEquals("PathProgram", NamingUtil.toPascalCaseClassName("PATH"));
    assertEquals("BufferedWriterProgram", NamingUtil.toPascalCaseClassName("BUFFERED-WRITER"));
    assertEquals("RandomAccessFileProgram", NamingUtil.toPascalCaseClassName("RANDOM-ACCESS-FILE"));
    assertEquals(
        "StandardOpenOptionProgram", NamingUtil.toPascalCaseClassName("STANDARD-OPEN-OPTION"));
  }

  @Test
  void protectsRuntimeTypesAndReservedMembersFromShadowing() {
    assertEquals(
        "CblRuntimeContextProgram", NamingUtil.toPascalCaseClassName("CBL-RUNTIME-CONTEXT"));
    assertEquals("CblDataProgram", NamingUtil.toPascalCaseClassName("CBL-DATA"));
    assertEquals("CblCodecProgram", NamingUtil.toPascalCaseClassName("CBL-CODEC"));
    assertEquals("CblConsoleProgram", NamingUtil.toPascalCaseClassName("CBL-CONSOLE"));
    assertEquals("CblFileProgram", NamingUtil.toPascalCaseClassName("CBL-FILE"));
    assertEquals("CblStopRunProgram", NamingUtil.toPascalCaseClassName("CBL-STOP-RUN"));
    assertEquals("CblExitSectionProgram", NamingUtil.toPascalCaseClassName("CBL-EXIT-SECTION"));
    assertEquals("CblInteropProgram", NamingUtil.toPascalCaseClassName("CBL-INTEROP"));
    assertEquals("getReturnCode_", NamingUtil.toCamelCaseFieldName("GET-RETURN-CODE"));
    assertEquals("getReturnCode_", NamingUtil.resolveUniqueMethodName("GET-RETURN-CODE", Set.of()));
  }
}
