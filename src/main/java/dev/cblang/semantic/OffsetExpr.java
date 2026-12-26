package dev.cblang.semantic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable descriptor of a data item's starting byte offset within its record buffer or enclosing
 * ancestor. Fixed items keep {@link Constant} for zero runtime overhead and Phase 3 codegen parity.
 */
public sealed interface OffsetExpr {
  boolean isConstant();

  /** Maximum static byte offset. */
  int maxOffset();

  record Constant(int byteOffset) implements OffsetExpr {
    public Constant {
      if (byteOffset < 0) {
        throw new IllegalArgumentException("byteOffset must be >= 0: " + byteOffset);
      }
    }

    @Override
    public boolean isConstant() {
      return true;
    }

    @Override
    public int maxOffset() {
      return byteOffset;
    }
  }

  /** One step along the path from record root (or ancestor) to a buffer-backed item. */
  record Step(LengthExpr relativeOffset, OccursDimension dimension) {
    public Step {
      Objects.requireNonNull(relativeOffset, "relativeOffset");
    }
  }

  /**
   * Dynamic offset composed of ancestor-to-descendant relative offsets and optional OCCURS
   * dimension strides.
   */
  record Dynamic(List<Step> steps, int maxOffset) implements OffsetExpr {
    public Dynamic {
      steps = List.copyOf(steps);
    }

    @Override
    public boolean isConstant() {
      return false;
    }
  }

  static OffsetExpr of(ResolvedDataItem item) {
    return relative(null, item);
  }

  /**
   * Builds an offset expression from {@code ancestor} (exclusive; {@code null} for the record root)
   * down to {@code target} (inclusive). When {@code ancestor == null}, the root item's own
   * dimension (if any) is included; when {@code ancestor != null}, {@code ancestor}'s own dimension
   * is excluded because the caller has already indexed into an element of {@code ancestor}.
   */
  static OffsetExpr relative(ResolvedDataItem ancestor, ResolvedDataItem target) {
    List<ResolvedDataItem> path = new ArrayList<>();
    ResolvedDataItem curr = target;
    while (curr != null && curr != ancestor) {
      path.add(curr);
      curr = curr.parent();
    }
    Collections.reverse(path);

    List<Step> steps = new ArrayList<>(path.size());
    boolean allConstant = true;
    for (ResolvedDataItem node : path) {
      LengthExpr rel = node.relativeOffsetExpr();
      OccursDimension ownDim = node.ownDimension();
      if (!rel.isConstant()) {
        allConstant = false;
      }
      if (ownDim != null && ownDim.hasVariableElementLength()) {
        allConstant = false;
      }
      steps.add(new Step(rel, ownDim));
    }
    int maxOff =
        ancestor == null
            ? Objects.requireNonNull(target, "target").byteOffset()
            : Objects.requireNonNull(target, "target").byteOffset() - ancestor.byteOffset();
    if (allConstant) {
      return new Constant(maxOff);
    }
    return new Dynamic(steps, maxOff);
  }
}
