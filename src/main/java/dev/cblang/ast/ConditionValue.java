package dev.cblang.ast;

import java.util.Objects;

public record ConditionValue(Literal low, Literal high) {
  public ConditionValue {
    Objects.requireNonNull(low, "low");
    // high may be null for single-value entries (non-THRU)
  }

  public ConditionValue(Literal single) {
    this(single, null);
  }

  public boolean isRange() {
    return high != null;
  }
}
