package dev.cblang.semantic;

import dev.cblang.ast.IdentifierRef;
import java.util.Objects;

public final class OccursDimension {
  private final int elementStride;
  private final int minTimes;
  private final int maxTimes;
  private final IdentifierRef dependingOnRef;
  private ResolvedDataItem dependingOnItem;

  public OccursDimension(
      int elementStride, int minTimes, int maxTimes, IdentifierRef dependingOnRef) {
    if (elementStride < 0) {
      throw new IllegalArgumentException("elementStride must be >= 0");
    }
    if (minTimes < 0 || maxTimes < 1 || minTimes > maxTimes) {
      throw new IllegalArgumentException(
          "Invalid OCCURS bounds: min=" + minTimes + ", max=" + maxTimes);
    }
    this.elementStride = elementStride;
    this.minTimes = minTimes;
    this.maxTimes = maxTimes;
    this.dependingOnRef = dependingOnRef;
  }

  public int elementStride() {
    return elementStride;
  }

  public int minTimes() {
    return minTimes;
  }

  public int maxTimes() {
    return maxTimes;
  }

  public IdentifierRef dependingOnRef() {
    return dependingOnRef;
  }

  public boolean isVariable() {
    return dependingOnRef != null;
  }

  public ResolvedDataItem dependingOnItem() {
    return dependingOnItem;
  }

  void setDependingOnItem(ResolvedDataItem dependingOnItem) {
    this.dependingOnItem = Objects.requireNonNull(dependingOnItem, "dependingOnItem");
  }
}
