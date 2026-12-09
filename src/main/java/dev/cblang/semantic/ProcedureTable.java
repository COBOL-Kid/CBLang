package dev.cblang.semantic;

import dev.cblang.ast.Statement;
import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record ProcedureTable(
    List<ProcedureUnit> units,
    List<ResolvedSection> sections,
    ControlFlowMode controlFlowMode,
    boolean hasStopRun,
    boolean hasExitSection) {

  public ProcedureTable {
    Objects.requireNonNull(units, "units");
    Objects.requireNonNull(sections, "sections");
    Objects.requireNonNull(controlFlowMode, "controlFlowMode");
    units = List.copyOf(units);
    sections = List.copyOf(sections);
  }

  public static ProcedureTable empty() {
    return new ProcedureTable(List.of(), List.of(), ControlFlowMode.FLAT, false, false);
  }

  public enum UnitKind {
    PROGRAM_LEADING,
    PARAGRAPH,
    SECTION_LEADING
  }

  public enum TargetKind {
    PARAGRAPH,
    SECTION
  }

  public record ProcedureUnit(
      int pc,
      UnitKind kind,
      String cobolName,
      String javaMethodName,
      int sectionIndex,
      List<Statement> statements,
      SourceSpan span) {
    public ProcedureUnit {
      if (pc < 0) {
        throw new IllegalArgumentException("pc must be >= 0");
      }
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(javaMethodName, "javaMethodName");
      Objects.requireNonNull(statements, "statements");
      Objects.requireNonNull(span, "span");
      statements = List.copyOf(statements);
    }
  }

  public record ResolvedSection(
      int sectionIndex, String cobolName, int startPc, int endPc, SourceSpan span) {
    public ResolvedSection {
      if (sectionIndex < 0) {
        throw new IllegalArgumentException("sectionIndex must be >= 0");
      }
      Objects.requireNonNull(cobolName, "cobolName");
      if (startPc < 0 || endPc < startPc) {
        throw new IllegalArgumentException("Invalid section pc range: " + startPc + ".." + endPc);
      }
      Objects.requireNonNull(span, "span");
    }
  }

  public record ResolvedProcedure(
      TargetKind kind,
      String cobolName,
      String sectionName,
      int sectionIndex,
      int startPc,
      int endPc) {
    public ResolvedProcedure {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(cobolName, "cobolName");
      if (startPc < 0 || endPc < startPc) {
        throw new IllegalArgumentException("Invalid procedure pc range: " + startPc + ".." + endPc);
      }
    }
  }
}
