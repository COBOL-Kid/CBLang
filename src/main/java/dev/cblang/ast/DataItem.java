package dev.cblang.ast;

import dev.cblang.diagnostic.SourceSpan;
import java.util.List;
import java.util.Objects;

public record DataItem(
    int level,
    String name,
    boolean filler,
    PicClause pic,
    Usage usage,
    boolean usageExplicit,
    Literal initialValue,
    SignClause sign,
    String redefinesTarget,
    SourceSpan redefinesTargetSpan,
    OccursClause occurs,
    List<ConditionValue> conditionValues,
    boolean justifiedRight,
    boolean blankWhenZero,
    String objectClassAlias,
    SourceSpan objectClassAliasSpan,
    boolean global,
    SourceSpan span) {
  public DataItem {
    if (!filler) {
      Objects.requireNonNull(name, "name");
      if (name.isBlank()) {
        throw new IllegalArgumentException("name must not be blank");
      }
    } else if (name != null && name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    // pic may be null (group items, COMP-1/COMP-2, USAGE INDEX, OBJECT REFERENCE, level 88, or
    // omitted/invalid PIC)
    Objects.requireNonNull(usage, "usage");
    // initialValue, sign, redefinesTarget, redefinesTargetSpan, occurs, objectClassAlias,
    // objectClassAliasSpan may be null
    Objects.requireNonNull(conditionValues, "conditionValues");
    conditionValues = List.copyOf(conditionValues);
    Objects.requireNonNull(span, "span");
  }

  public DataItem(
      int level,
      String name,
      boolean filler,
      PicClause pic,
      Usage usage,
      boolean usageExplicit,
      Literal initialValue,
      SignClause sign,
      String redefinesTarget,
      SourceSpan redefinesTargetSpan,
      OccursClause occurs,
      List<ConditionValue> conditionValues,
      boolean justifiedRight,
      boolean blankWhenZero,
      String objectClassAlias,
      SourceSpan objectClassAliasSpan,
      SourceSpan span) {
    this(
        level,
        name,
        filler,
        pic,
        usage,
        usageExplicit,
        initialValue,
        sign,
        redefinesTarget,
        redefinesTargetSpan,
        occurs,
        conditionValues,
        justifiedRight,
        blankWhenZero,
        objectClassAlias,
        objectClassAliasSpan,
        false,
        span);
  }

  public DataItem(
      int level,
      String name,
      boolean filler,
      PicClause pic,
      Usage usage,
      boolean usageExplicit,
      Literal initialValue,
      SignClause sign,
      String redefinesTarget,
      SourceSpan redefinesTargetSpan,
      OccursClause occurs,
      List<ConditionValue> conditionValues,
      boolean justifiedRight,
      boolean blankWhenZero,
      SourceSpan span) {
    this(
        level,
        name,
        filler,
        pic,
        usage,
        usageExplicit,
        initialValue,
        sign,
        redefinesTarget,
        redefinesTargetSpan,
        occurs,
        conditionValues,
        justifiedRight,
        blankWhenZero,
        null,
        null,
        false,
        span);
  }

  public DataItem(
      int level,
      String name,
      boolean filler,
      PicClause pic,
      Usage usage,
      boolean usageExplicit,
      Literal initialValue,
      SignClause sign,
      String redefinesTarget,
      SourceSpan redefinesTargetSpan,
      OccursClause occurs,
      List<ConditionValue> conditionValues,
      SourceSpan span) {
    this(
        level,
        name,
        filler,
        pic,
        usage,
        usageExplicit,
        initialValue,
        sign,
        redefinesTarget,
        redefinesTargetSpan,
        occurs,
        conditionValues,
        false,
        false,
        null,
        null,
        span);
  }

  public DataItem(
      int level, String name, PicClause pic, Usage usage, Literal initialValue, SourceSpan span) {
    this(
        level,
        name,
        false,
        pic,
        usage,
        usage != null && usage != Usage.DISPLAY,
        initialValue,
        null,
        null,
        null,
        null,
        List.of(),
        false,
        false,
        null,
        null,
        span);
  }

  public String displayName() {
    return filler || name == null ? "FILLER" : name;
  }
}
