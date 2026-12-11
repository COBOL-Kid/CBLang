package dev.cblang.diagnostic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class DiagnosticBagTest {

  @Test
  void formatsErrorsAndWarningsWithOneBasedLocation() {
    Diagnostic error =
        new Diagnostic(Severity.ERROR, new SourcePosition("hello.cbl", 12, 8), "Unexpected token");
    Diagnostic warning =
        new Diagnostic(Severity.WARNING, new SourcePosition("hello.cbl", 3, 12), "Expected Area A");

    assertEquals("hello.cbl:12:8: error: Unexpected token", error.format());
    assertEquals("hello.cbl:3:12: warning: Expected Area A", warning.format());
  }

  @Test
  void sourceSpanFactoriesAndBoundsHandleSingleAndMultiLineSpans() {
    SourcePosition pos = new SourcePosition("prog.cbl", 7, 12);
    SourceSpan point = SourceSpan.point(pos);
    assertEquals(pos, point.start());
    assertEquals(pos, point.end());

    SourcePosition sameStart = new SourcePosition("prog.cbl", 5, 12);
    SourcePosition sameEnd = new SourcePosition("prog.cbl", 5, 20);
    SourceSpan sameLine = SourceSpan.of(sameStart, sameEnd);
    assertEquals(sameStart, sameLine.start());
    assertEquals(sameEnd, sameLine.end());

    // COBOL '-' continuation spanning across lines with endColumn < startColumn.
    SourcePosition contStart = new SourcePosition("prog.cbl", 10, 60);
    SourcePosition contEnd = new SourcePosition("prog.cbl", 11, 18);
    SourceSpan multiLine = SourceSpan.of(contStart, contEnd);
    assertEquals(contStart, multiLine.start());
    assertEquals(contEnd, multiLine.end());
  }

  @Test
  void formatsNestedIncludeStacksAndPreservesIncludedFromInSourceSpan() {
    SourcePosition root = new SourcePosition("main.cbl", 10, 8);
    SourcePosition outer = new SourcePosition("outer.cpy", 7, 12, root);
    SourcePosition inner = new SourcePosition("inner.cpy", 3, 8).withIncludedFrom(outer);

    Diagnostic singleInclude = new Diagnostic(Severity.ERROR, outer, "Undefined symbol");
    assertEquals(
        "outer.cpy:7:12 (included from main.cbl:10:8): error: Undefined symbol",
        singleInclude.format());

    Diagnostic nestedInclude = new Diagnostic(Severity.WARNING, inner, "Area B expected");
    assertEquals(
        "inner.cpy:3:8 (included from outer.cpy:7:12, included from main.cbl:10:8): warning: Area B expected",
        nestedInclude.format());

    SourceSpan point = SourceSpan.point(inner);
    assertEquals(inner, point.start());
    assertEquals(inner, point.end());

    SourcePosition innerEnd = new SourcePosition("inner.cpy", 3, 20, outer);
    SourceSpan span = SourceSpan.of(inner, innerEnd);
    assertEquals(outer, span.includedFrom());
    assertEquals(inner, span.start());
    assertEquals(innerEnd, span.end());

    // Diamond include: same copybook name but different include origin must not merge.
    SourcePosition otherOrigin = new SourcePosition("main.cbl", 30, 8);
    SourcePosition innerOther = new SourcePosition("inner.cpy", 3, 20, otherOrigin);
    assertThrows(IllegalArgumentException.class, () -> SourceSpan.of(inner, innerOther));
  }

  @Test
  void separatesWarningsAndErrorsWhilePreservingInsertionOrder() {
    DiagnosticBag bag = new DiagnosticBag();
    assertFalse(bag.hasErrors());
    assertFalse(bag.hasWarnings());
    assertTrue(bag.all().isEmpty());
    assertTrue(bag.errors().isEmpty());
    assertTrue(bag.warnings().isEmpty());

    SourcePosition w1Pos = new SourcePosition("calc.cbl", 2, 12);
    bag.warning(w1Pos, "Area A expected");
    assertTrue(bag.hasWarnings());
    assertFalse(bag.hasErrors());

    SourceSpan e1Span = new SourceSpan("calc.cbl", 4, 12, 4, 25);
    bag.error(e1Span, "Undefined symbol");
    assertTrue(bag.hasErrors());
    assertTrue(bag.hasWarnings());

    SourceSpan w2Span = new SourceSpan("calc.cbl", 6, 8, 6, 15);
    bag.warning(w2Span, "Area B expected");

    SourcePosition e2Pos = new SourcePosition("calc.cbl", 9, 7);
    bag.error(e2Pos, "Invalid indicator");

    Diagnostic w1 = new Diagnostic(Severity.WARNING, w1Pos, "Area A expected");
    Diagnostic e1 = new Diagnostic(Severity.ERROR, e1Span.start(), "Undefined symbol");
    Diagnostic w2 = new Diagnostic(Severity.WARNING, w2Span.start(), "Area B expected");
    Diagnostic e2 = new Diagnostic(Severity.ERROR, e2Pos, "Invalid indicator");

    assertEquals(List.of(w1, e1, w2, e2), bag.all());
    assertEquals(List.of(w1, w2), bag.warnings());
    assertEquals(List.of(e1, e2), bag.errors());
  }

  @Test
  void addAndAddAllPreserveOrderAndFailAtomicallyOnNullElement() {
    DiagnosticBag bag = new DiagnosticBag();
    Diagnostic d1 = new Diagnostic(Severity.WARNING, new SourcePosition("a.cbl", 1, 8), "w1");
    Diagnostic d2 = new Diagnostic(Severity.ERROR, new SourcePosition("a.cbl", 2, 12), "e1");
    Diagnostic d3 = new Diagnostic(Severity.WARNING, new SourcePosition("a.cbl", 3, 12), "w2");

    bag.add(d1);
    bag.addAll(List.of(d2, d3));
    assertEquals(List.of(d1, d2, d3), bag.all());
    assertTrue(bag.hasWarnings());
    assertTrue(bag.hasErrors());

    Diagnostic extra = new Diagnostic(Severity.ERROR, new SourcePosition("a.cbl", 4, 12), "e2");
    List<Diagnostic> withNull = Arrays.asList(extra, null);
    assertThrows(NullPointerException.class, () -> bag.addAll(withNull));
    assertEquals(List.of(d1, d2, d3), bag.all());

    DiagnosticBag fresh = new DiagnosticBag();
    assertThrows(NullPointerException.class, () -> fresh.addAll(withNull));
    assertFalse(fresh.hasErrors());
    assertTrue(fresh.all().isEmpty());
  }

  @Test
  void returnedListsAreUnmodifiableSnapshots() {
    DiagnosticBag bag = new DiagnosticBag();
    bag.warning(new SourcePosition("a.cbl", 1, 8), "w1");
    bag.error(new SourcePosition("a.cbl", 2, 12), "e1");

    List<Diagnostic> allSnapshot = bag.all();
    List<Diagnostic> errorSnapshot = bag.errors();
    List<Diagnostic> warningSnapshot = bag.warnings();

    Diagnostic extra = new Diagnostic(Severity.ERROR, new SourcePosition("a.cbl", 3, 12), "e2");
    assertThrows(UnsupportedOperationException.class, () -> allSnapshot.add(extra));
    assertThrows(UnsupportedOperationException.class, allSnapshot::clear);
    assertThrows(UnsupportedOperationException.class, () -> errorSnapshot.add(extra));
    assertThrows(UnsupportedOperationException.class, errorSnapshot::clear);
    assertThrows(UnsupportedOperationException.class, () -> warningSnapshot.add(extra));
    assertThrows(UnsupportedOperationException.class, warningSnapshot::clear);

    bag.add(extra);
    assertEquals(2, allSnapshot.size());
    assertEquals(1, errorSnapshot.size());
    assertEquals(1, warningSnapshot.size());
    assertEquals(3, bag.all().size());
    assertEquals(2, bag.errors().size());
  }

  @Test
  void printToEmitsExactLinesAndWritesNothingWhenEmpty() {
    DiagnosticBag bag = new DiagnosticBag();
    assertThrows(NullPointerException.class, () -> bag.printTo(null));

    ByteArrayOutputStream emptyOut = new ByteArrayOutputStream();
    try (PrintStream ps = new PrintStream(emptyOut, true, StandardCharsets.UTF_8)) {
      bag.printTo(ps);
    }
    assertEquals("", emptyOut.toString(StandardCharsets.UTF_8));

    Diagnostic w =
        new Diagnostic(Severity.WARNING, new SourcePosition("test.cbl", 3, 12), "Area A");
    Diagnostic e =
        new Diagnostic(Severity.ERROR, new SourcePosition("test.cbl", 8, 7), "Bad indicator");
    bag.add(w);
    bag.add(e);

    ByteArrayOutputStream populatedOut = new ByteArrayOutputStream();
    try (PrintStream ps = new PrintStream(populatedOut, true, StandardCharsets.UTF_8)) {
      bag.printTo(ps);
    }
    String expected = w.format() + System.lineSeparator() + e.format() + System.lineSeparator();
    assertEquals(expected, populatedOut.toString(StandardCharsets.UTF_8));
  }

  @Test
  void rejectsNullAndOutOfBoundsArguments() {
    assertThrows(NullPointerException.class, () -> new SourcePosition(null, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourcePosition("a.cbl", 0, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourcePosition("a.cbl", -1, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourcePosition("a.cbl", 1, 0));
    assertThrows(IllegalArgumentException.class, () -> new SourcePosition("a.cbl", 1, -1));

    assertThrows(NullPointerException.class, () -> new SourceSpan(null, 1, 1, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 0, 1, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 1, 0, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 1, 1, 0, 1));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 1, 8, 2, 0));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 2, 1, 1, 10));
    assertThrows(IllegalArgumentException.class, () -> new SourceSpan("a.cbl", 2, 10, 2, 9));

    SourcePosition p1 = new SourcePosition("a.cbl", 1, 1);
    SourcePosition pOther = new SourcePosition("b.cbl", 1, 5);
    assertThrows(NullPointerException.class, () -> SourceSpan.point(null));
    assertThrows(NullPointerException.class, () -> SourceSpan.of(null, p1));
    assertThrows(NullPointerException.class, () -> SourceSpan.of(p1, null));
    assertThrows(IllegalArgumentException.class, () -> SourceSpan.of(p1, pOther));

    assertThrows(NullPointerException.class, () -> new Diagnostic(null, p1, "msg"));
    assertThrows(NullPointerException.class, () -> new Diagnostic(Severity.ERROR, null, "msg"));
    assertThrows(NullPointerException.class, () -> new Diagnostic(Severity.ERROR, p1, null));

    DiagnosticBag bag = new DiagnosticBag();
    SourceSpan span = SourceSpan.point(p1);
    assertThrows(NullPointerException.class, () -> bag.error((SourcePosition) null, "msg"));
    assertThrows(NullPointerException.class, () -> bag.error((SourceSpan) null, "msg"));
    assertThrows(NullPointerException.class, () -> bag.error(p1, null));
    assertThrows(NullPointerException.class, () -> bag.error(span, null));
    assertThrows(NullPointerException.class, () -> bag.warning((SourcePosition) null, "msg"));
    assertThrows(NullPointerException.class, () -> bag.warning((SourceSpan) null, "msg"));
    assertThrows(NullPointerException.class, () -> bag.warning(p1, null));
    assertThrows(NullPointerException.class, () -> bag.warning(span, null));
    assertThrows(NullPointerException.class, () -> bag.add(null));
    assertThrows(NullPointerException.class, () -> bag.addAll(null));
  }
}
