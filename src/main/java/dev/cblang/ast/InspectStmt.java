package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record InspectStmt(
    IdentifierRef target,
    List<TallyClause> tallies,
    List<ReplaceRule> replacements,
    ConvertingClause converting,
    SourceSpan span)
    implements Statement {
  public enum BoundKind {
    BEFORE,
    AFTER
  }

  public record BoundClause(BoundKind kind, Operand delimiter, SourceSpan span) {
    public BoundClause {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(delimiter, "delimiter");
      Objects.requireNonNull(span, "span");
    }
  }

  public enum TallyMode {
    CHARACTERS,
    ALL,
    LEADING
  }

  public record TallyRule(
      TallyMode mode, Operand pattern, List<BoundClause> bounds, SourceSpan span) {
    public TallyRule {
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(bounds, "bounds");
      bounds = List.copyOf(bounds);
      Objects.requireNonNull(span, "span");
    }
  }

  public record TallyClause(IdentifierRef counter, List<TallyRule> rules, SourceSpan span) {
    public TallyClause {
      Objects.requireNonNull(counter, "counter");
      Objects.requireNonNull(rules, "rules");
      rules = List.copyOf(rules);
      Objects.requireNonNull(span, "span");
    }
  }

  public enum ReplaceMode {
    CHARACTERS,
    ALL,
    LEADING,
    FIRST
  }

  public record ReplaceRule(
      ReplaceMode mode,
      Operand pattern,
      Operand replacement,
      List<BoundClause> bounds,
      SourceSpan span) {
    public ReplaceRule {
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(replacement, "replacement");
      Objects.requireNonNull(bounds, "bounds");
      bounds = List.copyOf(bounds);
      Objects.requireNonNull(span, "span");
    }
  }

  public record ConvertingClause(
      Operand from, Operand to, List<BoundClause> bounds, SourceSpan span) {
    public ConvertingClause {
      Objects.requireNonNull(from, "from");
      Objects.requireNonNull(to, "to");
      Objects.requireNonNull(bounds, "bounds");
      bounds = List.copyOf(bounds);
      Objects.requireNonNull(span, "span");
    }
  }

  public InspectStmt {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(tallies, "tallies");
    tallies = List.copyOf(tallies);
    Objects.requireNonNull(replacements, "replacements");
    replacements = List.copyOf(replacements);
    Objects.requireNonNull(span, "span");
  }
}
