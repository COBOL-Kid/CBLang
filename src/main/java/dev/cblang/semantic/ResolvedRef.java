package dev.cblang.semantic;

import java.util.Objects;

public sealed interface ResolvedRef
    permits ResolvedRef.DataItemRef, ResolvedRef.ConditionNameRef, ResolvedRef.IndexNameRef {

  record DataItemRef(ResolvedDataItem item) implements ResolvedRef {
    public DataItemRef {
      Objects.requireNonNull(item, "item");
    }
  }

  record ConditionNameRef(ResolvedConditionName conditionName) implements ResolvedRef {
    public ConditionNameRef {
      Objects.requireNonNull(conditionName, "conditionName");
    }
  }

  record IndexNameRef(ResolvedIndexName indexName) implements ResolvedRef {
    public IndexNameRef {
      Objects.requireNonNull(indexName, "indexName");
    }
  }
}
