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
  private final LengthExpr elementLengthExpr;
  private ResolvedDataItem dependingOnItem;
  private List<ResolvedOccursKey> keys = List.of();

  public OccursDimension(
      int elementStride, int minTimes, int maxTimes, IdentifierRef dependingOnRef) {
    this(elementStride, minTimes, maxTimes, dependingOnRef, LengthExpr.constant(elementStride));
  }

  public OccursDimension(
      int elementStride,
      int minTimes,
      int maxTimes,
      IdentifierRef dependingOnRef,
      LengthExpr elementLengthExpr) {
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
    this.elementLengthExpr = Objects.requireNonNull(elementLengthExpr, "elementLengthExpr");
  }

  public int elementStride() {
    return elementStride;
  }

  public LengthExpr elementLengthExpr() {
    return elementLengthExpr;
  }

  public boolean hasVariableElementLength() {
    return !elementLengthExpr.isConstant();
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
