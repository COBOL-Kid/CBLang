package dev.cblang.semantic;

import java.util.Objects;

public sealed interface ResolvedAssign
    permits ResolvedAssign.LiteralPath, ResolvedAssign.DynamicItem, ResolvedAssign.DdName {

  record LiteralPath(String path) implements ResolvedAssign {
    public LiteralPath {
      Objects.requireNonNull(path, "path");
    }
  }

  record DynamicItem(ResolvedDataItem item) implements ResolvedAssign {
    public DynamicItem {
      Objects.requireNonNull(item, "item");
    }
  }

  record DdName(String ddName) implements ResolvedAssign {
    public DdName {
      Objects.requireNonNull(ddName, "ddName");
    }
  }
}
