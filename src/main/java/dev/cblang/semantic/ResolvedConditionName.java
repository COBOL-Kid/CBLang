package dev.cblang.semantic;

import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.DataItem;
import java.util.List;
import java.util.Objects;

public record ResolvedConditionName(
    DataItem ast, ResolvedDataItem parent, List<ConditionValue> values) {
  public ResolvedConditionName {
    Objects.requireNonNull(ast, "ast");
    Objects.requireNonNull(parent, "parent");
    Objects.requireNonNull(values, "values");
    values = List.copyOf(values);
  }

  public String cobolName() {
    return ast.name();
  }
}
