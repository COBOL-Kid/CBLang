package dev.cblang.semantic;

import dev.cblang.ast.IdentifierRef;
import java.util.List;
import java.util.Objects;

public final class OccursDimension {
  public record ResolvedOccursKey(boolean ascending, ResolvedDataItem keyItem) {
    public ResolvedOccursKey {
      Objects.requireNonNull(keyItem, "keyItem");
    }
  }

  private final int elementStride;
  private final int minTimes;
  private final int maxTimes;
  private final IdentifierRef dependingOnRef;
  private ResolvedDataItem dependingOnItem;
  private List<ResolvedOccursKey> keys = List.of();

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

  public List<ResolvedOccursKey> keys() {
    return keys;
  }

  void setKeys(List<ResolvedOccursKey> keys) {
    this.keys = List.copyOf(keys);
  }
}
