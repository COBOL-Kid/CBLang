package dev.cblang.semantic;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.SignClause;
import dev.cblang.ast.SignPosition;
import dev.cblang.ast.Usage;
import java.util.List;
import java.util.Objects;

public final class ResolvedDataItem {
  private final DataItem ast;
  private final JavaTypeKind javaType;
  private final String javaFieldName;
  private final int integerDigits;
  private final int fractionalDigits;
  private final boolean signed;
  private final int length;
  private final Usage effectiveUsage;
  private final StorageKind storageKind;
  private final boolean group;
  private final RecordBuffer recordBuffer;
  private final int byteOffset;
  private final int byteLength;
  private final List<OccursDimension> dimensions;
  private final ResolvedDataItem parent;
  private final ResolvedDataItem redefinesTarget;
  private final String objectClassTypeName;
  private Class<?> resolvedObjectClass;
  private DataSection section = DataSection.WORKING_STORAGE;
  private boolean global;
  private List<ResolvedDataItem> children = List.of();
  private List<ResolvedConditionName> conditionNames = List.of();
  private LengthExpr relativeOffsetExpr = LengthExpr.constant(0);
  private LengthExpr elementLengthExpr;
  private LengthExpr totalLengthExpr;
  private boolean variablyLocated;

  public ResolvedDataItem(
      DataItem ast,
      JavaTypeKind javaType,
      String javaFieldName,
      int integerDigits,
      int fractionalDigits,
      boolean signed,
      int length) {
    this(
        ast,
        javaType,
        javaFieldName,
        integerDigits,
        fractionalDigits,
        signed,
        length,
        Objects.requireNonNull(ast, "ast").usage(),
        StorageKind.PLAIN,
        false,
        null,
        0,
        0,
        List.of(),
        null,
        null,
        null);
  }

  public ResolvedDataItem(
      DataItem ast,
      JavaTypeKind javaType,
      String javaFieldName,
      int integerDigits,
      int fractionalDigits,
      boolean signed,
      int length,
      Usage effectiveUsage,
      StorageKind storageKind,
      boolean group,
      RecordBuffer recordBuffer,
      int byteOffset,
      int byteLength,
      List<OccursDimension> dimensions,
      ResolvedDataItem parent,
      ResolvedDataItem redefinesTarget) {
    this(
        ast,
        javaType,
        javaFieldName,
        integerDigits,
        fractionalDigits,
        signed,
        length,
        effectiveUsage,
        storageKind,
        group,
        recordBuffer,
        byteOffset,
        byteLength,
        dimensions,
        parent,
        redefinesTarget,
        null);
  }

  public ResolvedDataItem(
      DataItem ast,
      JavaTypeKind javaType,
      String javaFieldName,
      int integerDigits,
      int fractionalDigits,
      boolean signed,
      int length,
      Usage effectiveUsage,
      StorageKind storageKind,
      boolean group,
      RecordBuffer recordBuffer,
      int byteOffset,
      int byteLength,
      List<OccursDimension> dimensions,
      ResolvedDataItem parent,
      ResolvedDataItem redefinesTarget,
      String objectClassTypeName) {
    Objects.requireNonNull(ast, "ast");
    Objects.requireNonNull(javaType, "javaType");
    Objects.requireNonNull(javaFieldName, "javaFieldName");
    Objects.requireNonNull(effectiveUsage, "effectiveUsage");
    Objects.requireNonNull(storageKind, "storageKind");
    Objects.requireNonNull(dimensions, "dimensions");
    if (javaFieldName.isBlank()) {
      throw new IllegalArgumentException("javaFieldName must not be blank");
    }
    if (integerDigits < 0 || fractionalDigits < 0 || length < 0) {
      throw new IllegalArgumentException(
          "Digit counts and length must be >= 0: integerDigits="
              + integerDigits
              + ", fractionalDigits="
              + fractionalDigits
              + ", length="
              + length);
    }
    if (byteOffset < 0 || byteLength < 0) {
      throw new IllegalArgumentException(
          "Byte offset and length must be >= 0: byteOffset="
              + byteOffset
              + ", byteLength="
              + byteLength);
    }
    validateTypeInvariants(
        ast,
        javaType,
        effectiveUsage,
        storageKind,
        group,
        integerDigits,
        fractionalDigits,
        signed,
        length);

    this.ast = ast;
    this.javaType = javaType;
    this.javaFieldName = javaFieldName;
    this.integerDigits = integerDigits;
    this.fractionalDigits = fractionalDigits;
    this.signed = signed;
    this.length = length;
    this.effectiveUsage = effectiveUsage;
    this.storageKind = storageKind;
    this.group = group;
    this.recordBuffer = recordBuffer;
    this.byteOffset = byteOffset;
    this.byteLength = byteLength;
    this.dimensions = List.copyOf(dimensions);
    this.parent = parent;
    this.redefinesTarget = redefinesTarget;
    this.objectClassTypeName =
        javaType == JavaTypeKind.OBJECT_REF
            ? (objectClassTypeName != null ? objectClassTypeName : "java.lang.Object")
            : objectClassTypeName;
  }

  private static void validateTypeInvariants(
      DataItem ast,
      JavaTypeKind javaType,
      Usage usage,
      StorageKind storageKind,
      boolean group,
      int integerDigits,
      int fractionalDigits,
      boolean signed,
      int length) {
    if (group) {
      if (javaType != JavaTypeKind.STRING) {
        throw new IllegalArgumentException("Group item must have JavaTypeKind.STRING");
      }
      if (integerDigits != 0 || fractionalDigits != 0 || signed) {
        throw new IllegalArgumentException(
            "Group item must have integerDigits=0, fractionalDigits=0, signed=false");
      }
      return;
    }
    switch (javaType) {
      case STRING -> {
        if (usage != Usage.DISPLAY
            || ast.pic() == null
            || (ast.pic().category() == DataCategory.NUMERIC && !ast.blankWhenZero())) {
          throw new IllegalArgumentException(
              "STRING item requires USAGE DISPLAY and an ALPHANUMERIC, ALPHABETIC, or edited PIC");
        }
        if (integerDigits != 0
            || fractionalDigits != 0
            || signed
            || length <= 0
            || length != ast.pic().length()) {
          throw new IllegalArgumentException(
              "STRING item must have integerDigits=0, fractionalDigits=0, signed=false, "
                  + "and length equal to ast.pic().length()");
        }
      }
      case INT -> {
        if (usage != Usage.INDEX || ast.pic() != null) {
          throw new IllegalArgumentException("INT item requires USAGE INDEX and no PIC clause");
        }
        if (integerDigits != 0 || fractionalDigits != 0 || !signed || length != 0) {
          throw new IllegalArgumentException(
              "INT item must have integerDigits=0, fractionalDigits=0, signed=true, length=0");
        }
      }
      case LONG -> {
        if (usage != Usage.DISPLAY
            && usage != Usage.COMP
            && usage != Usage.COMP_4
            && usage != Usage.COMP_5
            && usage != Usage.BINARY) {
          throw new IllegalArgumentException(
              "LONG item requires USAGE DISPLAY, COMP, COMP-4, COMP-5, or BINARY");
        }
        if (ast.pic() == null || ast.pic().category() != DataCategory.NUMERIC) {
          throw new IllegalArgumentException("LONG item requires a NUMERIC PIC");
        }
        if (integerDigits < 1
            || integerDigits > 18
            || fractionalDigits != 0
            || length != integerDigits) {
          throw new IllegalArgumentException(
              "LONG item must have 1 <= integerDigits <= 18, fractionalDigits=0,"
                  + " length==integerDigits");
        }
        if (integerDigits != ast.pic().integerDigits()
            || ast.pic().fractionalDigits() != 0
            || signed != ast.pic().signed()) {
          throw new IllegalArgumentException(
              "LONG item metadata must match ast.pic() integer digits, zero scale, and signedness");
        }
      }
      case BIG_DECIMAL -> {
        if (usage == Usage.COMP_1
            || usage == Usage.COMP_2
            || usage == Usage.INDEX
            || usage == Usage.OBJECT_REFERENCE) {
          throw new IllegalArgumentException(
              "BIG_DECIMAL item cannot have USAGE COMP-1, COMP-2, INDEX, or OBJECT REFERENCE");
        }
        if (ast.pic() == null || ast.pic().category() != DataCategory.NUMERIC) {
          throw new IllegalArgumentException("BIG_DECIMAL item requires a NUMERIC PIC");
        }
        if (length <= 0 || (long) integerDigits + fractionalDigits != length) {
          throw new IllegalArgumentException(
              "BIG_DECIMAL item must have length == integerDigits + fractionalDigits > 0");
        }
        if (integerDigits != ast.pic().integerDigits()
            || fractionalDigits != ast.pic().fractionalDigits()
            || signed != ast.pic().signed()) {
          throw new IllegalArgumentException(
              "BIG_DECIMAL item metadata must match ast.pic() digits and signedness");
        }
        if (usage != Usage.COMP_3
            && usage != Usage.PACKED_DECIMAL
            && fractionalDigits == 0
            && length <= 18
            && !(storageKind == StorageKind.BUFFER
                && DataLayoutCalculator.isBinaryUsage(usage)
                && ast.pic().scalingPositions() > 0
                && !DataLayoutCalculator.bufferedBinaryFitsLong(ast.pic()))) {
          throw new IllegalArgumentException(
              "BIG_DECIMAL item requires COMP-3/PACKED-DECIMAL, fractional digits, > 18 digits, "
                  + "or buffered binary trailing-P scaling exceeding long range");
        }
      }
      case FLOAT -> {
        if (usage != Usage.COMP_1 || ast.pic() != null) {
          throw new IllegalArgumentException("FLOAT item requires USAGE COMP-1 and no PIC clause");
        }
        if (integerDigits != 0 || fractionalDigits != 0 || !signed || length != 0) {
          throw new IllegalArgumentException(
              "FLOAT item must have integerDigits=0, fractionalDigits=0, signed=true, length=0");
        }
      }
      case DOUBLE -> {
        if (usage != Usage.COMP_2 || ast.pic() != null) {
          throw new IllegalArgumentException("DOUBLE item requires USAGE COMP-2 and no PIC clause");
        }
        if (integerDigits != 0 || fractionalDigits != 0 || !signed || length != 0) {
          throw new IllegalArgumentException(
              "DOUBLE item must have integerDigits=0, fractionalDigits=0, signed=true, length=0");
        }
      }
      case OBJECT_REF -> {
        if (usage != Usage.OBJECT_REFERENCE || ast.pic() != null) {
          throw new IllegalArgumentException(
              "OBJECT_REF item requires USAGE OBJECT REFERENCE and no PIC clause");
        }
        if (integerDigits != 0 || fractionalDigits != 0 || signed || length != 0) {
          throw new IllegalArgumentException(
              "OBJECT_REF item must have integerDigits=0, fractionalDigits=0, signed=false,"
                  + " length=0");
        }
      }
    }
  }

  public DataItem ast() {
    return ast;
  }

  public JavaTypeKind javaType() {
    return javaType;
  }

  public String javaFieldName() {
    return javaFieldName;
  }

  public int integerDigits() {
    return integerDigits;
  }

  public int fractionalDigits() {
    return fractionalDigits;
  }

  public boolean signed() {
    return signed;
  }

  public int length() {
    return length;
  }

  public Usage effectiveUsage() {
    return effectiveUsage;
  }

  public StorageKind storageKind() {
    return storageKind;
  }

  public boolean isBufferBacked() {
    return storageKind == StorageKind.BUFFER;
  }

  public boolean isBufferRoot() {
    return storageKind == StorageKind.BUFFER && parent == null && redefinesTarget == null;
  }

  public boolean isGroup() {
    return group;
  }

  public boolean isFiller() {
    return ast.filler() || ast.name() == null;
  }

  public RecordBuffer recordBuffer() {
    return recordBuffer;
  }

  public int byteOffset() {
    return byteOffset;
  }

  public int byteLength() {
    return byteLength;
  }

  public List<OccursDimension> dimensions() {
    return dimensions;
  }

  public OccursDimension ownDimension() {
    return ast.occurs() != null && !dimensions.isEmpty() ? dimensions.getLast() : null;
  }

  public LengthExpr relativeOffsetExpr() {
    return relativeOffsetExpr;
  }

  public LengthExpr elementLengthExpr() {
    return elementLengthExpr != null ? elementLengthExpr : LengthExpr.constant(byteLength);
  }

  public LengthExpr totalLengthExpr() {
    return totalLengthExpr != null ? totalLengthExpr : LengthExpr.constant(byteLength);
  }

  /** Declared COBOL minimum byte length of a single element (uses {@code OCCURS minTimes}). */
  public int minElementByteLength() {
    return elementLengthExpr().minBytes();
  }

  /** Declared COBOL minimum total byte length including this item's own {@code OCCURS}. */
  public int minTotalByteLength() {
    return totalLengthExpr().minBytes();
  }

  /** Minimum possible runtime element byte length under Decision #10's {@code 0L} ODO clamp. */
  public int minPossibleElementByteLength() {
    return elementLengthExpr().minRuntimeBytes();
  }

  public boolean isVariablyLocated() {
    return variablyLocated;
  }

  public boolean hasVariableElementLength() {
    return isBufferBacked() && !elementLengthExpr().isConstant();
  }

  public OffsetExpr offsetExpr() {
    return OffsetExpr.of(this);
  }

  public OffsetExpr offsetExprFrom(ResolvedDataItem ancestor) {
    return OffsetExpr.relative(ancestor, this);
  }

  public boolean isFixedOffsetFrom(ResolvedDataItem ancestor) {
    return OffsetExpr.relative(ancestor, this).isConstant();
  }

  void setLayoutMetadata(
      LengthExpr relativeOffsetExpr,
      LengthExpr elementLengthExpr,
      LengthExpr totalLengthExpr,
      boolean variablyLocated) {
    this.relativeOffsetExpr = Objects.requireNonNull(relativeOffsetExpr, "relativeOffsetExpr");
    this.elementLengthExpr = Objects.requireNonNull(elementLengthExpr, "elementLengthExpr");
    this.totalLengthExpr = Objects.requireNonNull(totalLengthExpr, "totalLengthExpr");
    this.variablyLocated = variablyLocated;
  }

  public ResolvedDataItem parent() {
    return parent;
  }

  public ResolvedDataItem redefinesTarget() {
    return redefinesTarget;
  }

  public boolean isRedefines() {
    return redefinesTarget != null;
  }

  public List<ResolvedDataItem> children() {
    return children;
  }

  void setChildren(List<ResolvedDataItem> children) {
    this.children = List.copyOf(children);
  }

  public List<ResolvedConditionName> conditionNames() {
    return conditionNames;
  }

  void setConditionNames(List<ResolvedConditionName> conditionNames) {
    this.conditionNames = List.copyOf(conditionNames);
  }

  public int signMode() {
    if (!signed) {
      return 0;
    }
    SignClause sign = ast.sign();
    if (sign == null) {
      return 1;
    }
    if (sign.position() == SignPosition.TRAILING) {
      return sign.separate() ? 3 : 1;
    }
    return sign.separate() ? 4 : 2;
  }

  public String cobolName() {
    return ast.displayName();
  }

  public DataCategory category() {
    if (group) {
      return DataCategory.ALPHANUMERIC;
    }
    if (isObjectRef()) {
      return DataCategory.ALPHANUMERIC;
    }
    if (isNumericEdited()) {
      return DataCategory.NUMERIC_EDITED;
    }
    if (isUsageIndex()) {
      return DataCategory.NUMERIC;
    }
    return javaType.isNumeric() ? DataCategory.NUMERIC : ast.pic().category();
  }

  public boolean isObjectRef() {
    return !group && javaType == JavaTypeKind.OBJECT_REF;
  }

  public String objectClassTypeName() {
    return objectClassTypeName;
  }

  Class<?> resolvedObjectClass() {
    return resolvedObjectClass;
  }

  void setResolvedObjectClass(Class<?> resolvedObjectClass) {
    this.resolvedObjectClass = resolvedObjectClass;
  }

  public boolean isNumeric() {
    return !group && javaType.isNumeric() && !isUsageIndex() && !isNumericEdited();
  }

  public boolean isFloatingPoint() {
    return !group && javaType.isFloatingPoint();
  }

  public boolean isString() {
    return group || javaType == JavaTypeKind.STRING;
  }

  public boolean isAlphanumeric() {
    return group
        || (javaType == JavaTypeKind.STRING
            && !isNumericEdited()
            && !isAlphanumericEdited()
            && ast.pic().category() == DataCategory.ALPHANUMERIC);
  }

  public boolean isAlphabetic() {
    return !group
        && javaType == JavaTypeKind.STRING
        && ast.pic().category() == DataCategory.ALPHABETIC;
  }

  public boolean isNumericEdited() {
    return !group
        && ast.pic() != null
        && (ast.pic().category() == DataCategory.NUMERIC_EDITED
            || (ast.blankWhenZero()
                && ast.pic().category() == DataCategory.NUMERIC
                && effectiveUsage == Usage.DISPLAY));
  }

  public boolean isAlphanumericEdited() {
    return !group && ast.pic() != null && ast.pic().category() == DataCategory.ALPHANUMERIC_EDITED;
  }

  public boolean isEdited() {
    return isNumericEdited() || isAlphanumericEdited();
  }

  public String effectiveEditMask() {
    if (ast.pic() == null) {
      throw new IllegalStateException("Data item has no PIC edit mask: " + cobolName());
    }
    String normalized = ast.pic().normalizedMask();
    if (normalized != null) {
      return normalized;
    }
    if (ast.blankWhenZero() && ast.pic().category() == DataCategory.NUMERIC) {
      String intPart = "9".repeat(ast.pic().integerDigits());
      String fracPart =
          ast.pic().fractionalDigits() > 0 ? "V" + "9".repeat(ast.pic().fractionalDigits()) : "";
      return intPart + fracPart;
    }
    throw new IllegalStateException("Data item has no edit mask: " + cobolName());
  }

  public boolean isJustifiedRight() {
    return !group && ast.justifiedRight();
  }

  public boolean isBlankWhenZero() {
    return !group && ast.blankWhenZero();
  }

  public boolean isComp5() {
    return !group && effectiveUsage == Usage.COMP_5;
  }

  public boolean isUsageIndex() {
    return !group && effectiveUsage == Usage.INDEX;
  }

  public int scalingPositions() {
    return (!group && ast.pic() != null) ? ast.pic().scalingPositions() : 0;
  }

  public int storageDigits() {
    return (!group && ast.pic() != null) ? ast.pic().storageDigits() : length;
  }

  public int comp5ByteWidth() {
    return DataLayoutCalculator.binaryByteWidth(storageDigits());
  }

  public int storageByteLength() {
    if (isBufferBacked()) {
      return byteLength;
    }
    if (group || isString()) {
      return length;
    }
    return switch (effectiveUsage) {
      case DISPLAY -> {
        boolean separateSign = ast.sign() != null && ast.sign().separate();
        yield storageDigits() + (separateSign ? 1 : 0);
      }
      case COMP_3, PACKED_DECIMAL -> (storageDigits() / 2) + 1;
      case COMP, COMP_4, COMP_5, BINARY -> comp5ByteWidth();
      case COMP_1 -> 4;
      case COMP_2 -> 8;
      case INDEX -> 4;
      case OBJECT_REFERENCE -> 0;
    };
  }

  public DataSection section() {
    return section;
  }

  void setSection(DataSection section) {
    this.section = Objects.requireNonNull(section, "section");
  }

  public boolean isLinkage() {
    return section == DataSection.LINKAGE;
  }

  public boolean isLocalStorage() {
    return section == DataSection.LOCAL_STORAGE;
  }

  public boolean isGlobal() {
    return global;
  }

  void setGlobal(boolean global) {
    this.global = global;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ResolvedDataItem other)) {
      return false;
    }
    return integerDigits == other.integerDigits
        && fractionalDigits == other.fractionalDigits
        && signed == other.signed
        && length == other.length
        && group == other.group
        && byteOffset == other.byteOffset
        && byteLength == other.byteLength
        && global == other.global
        && variablyLocated == other.variablyLocated
        && section == other.section
        && ast.equals(other.ast)
        && javaType == other.javaType
        && javaFieldName.equals(other.javaFieldName)
        && effectiveUsage == other.effectiveUsage
        && storageKind == other.storageKind
        && Objects.equals(recordBuffer, other.recordBuffer)
        && Objects.equals(relativeOffsetExpr, other.relativeOffsetExpr)
        && Objects.equals(elementLengthExpr(), other.elementLengthExpr())
        && Objects.equals(totalLengthExpr(), other.totalLengthExpr());
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        ast,
        javaType,
        javaFieldName,
        integerDigits,
        fractionalDigits,
        signed,
        length,
        effectiveUsage,
        storageKind,
        group,
        recordBuffer,
        byteOffset,
        byteLength,
        section,
        global,
        relativeOffsetExpr,
        elementLengthExpr(),
        totalLengthExpr(),
        variablyLocated);
  }

  @Override
  public String toString() {
    return "ResolvedDataItem["
        + cobolName()
        + ", type="
        + javaType
        + ", storage="
        + storageKind
        + ", off="
        + byteOffset
        + ", len="
        + byteLength
        + "]";
  }
}
