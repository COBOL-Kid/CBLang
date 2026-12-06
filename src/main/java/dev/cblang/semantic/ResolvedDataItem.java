package dev.cblang.semantic;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.Usage;
import java.util.Objects;

public record ResolvedDataItem(
        DataItem ast,
        JavaTypeKind javaType,
        String javaFieldName,
        int integerDigits,
        int fractionalDigits,
        boolean signed,
        int length) {
    public ResolvedDataItem {
        Objects.requireNonNull(ast, "ast");
        Objects.requireNonNull(javaType, "javaType");
        Objects.requireNonNull(javaFieldName, "javaFieldName");
        if (javaFieldName.isBlank()) {
            throw new IllegalArgumentException("javaFieldName must not be blank");
        }
        if (integerDigits < 0 || fractionalDigits < 0 || length < 0) {
            throw new IllegalArgumentException(
                    "Digit counts and length must be >= 0: integerDigits=" + integerDigits
                            + ", fractionalDigits=" + fractionalDigits + ", length=" + length);
        }
        switch (javaType) {
            case STRING -> {
                if (ast.usage() != Usage.DISPLAY
                        || ast.pic() == null
                        || ast.pic().category() == DataCategory.NUMERIC) {
                    throw new IllegalArgumentException(
                            "STRING item requires USAGE DISPLAY and an ALPHANUMERIC or ALPHABETIC PIC");
                }
                if (integerDigits != 0 || fractionalDigits != 0 || signed || length <= 0
                        || length != ast.pic().length()) {
                    throw new IllegalArgumentException(
                            "STRING item must have integerDigits=0, fractionalDigits=0, signed=false, "
                                    + "and length equal to ast.pic().length()");
                }
            }
            case LONG -> {
                if (ast.usage() != Usage.DISPLAY
                        && ast.usage() != Usage.COMP
                        && ast.usage() != Usage.COMP_4
                        && ast.usage() != Usage.BINARY) {
                    throw new IllegalArgumentException("LONG item requires USAGE DISPLAY, COMP, COMP-4, or BINARY");
                }
                if (ast.pic() == null || ast.pic().category() != DataCategory.NUMERIC) {
                    throw new IllegalArgumentException("LONG item requires a NUMERIC PIC");
                }
                if (integerDigits < 1 || integerDigits > 18 || fractionalDigits != 0 || length != integerDigits) {
                    throw new IllegalArgumentException(
                            "LONG item must have 1 <= integerDigits <= 18, fractionalDigits=0, length==integerDigits");
                }
                if (integerDigits != ast.pic().integerDigits()
                        || ast.pic().fractionalDigits() != 0
                        || signed != ast.pic().signed()) {
                    throw new IllegalArgumentException(
                            "LONG item metadata must match ast.pic() integer digits, zero scale, and signedness");
                }
            }
            case BIG_DECIMAL -> {
                if (ast.usage() == Usage.COMP_1 || ast.usage() == Usage.COMP_2) {
                    throw new IllegalArgumentException("BIG_DECIMAL item cannot have USAGE COMP-1 or COMP-2");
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
                if (ast.usage() != Usage.COMP_3
                        && ast.usage() != Usage.PACKED_DECIMAL
                        && fractionalDigits == 0
                        && length <= 18) {
                    throw new IllegalArgumentException(
                            "BIG_DECIMAL item requires COMP-3/PACKED-DECIMAL, fractional digits, or > 18 digits");
                }
            }
            case FLOAT -> {
                if (ast.usage() != Usage.COMP_1 || ast.pic() != null) {
                    throw new IllegalArgumentException("FLOAT item requires USAGE COMP-1 and no PIC clause");
                }
                if (integerDigits != 0 || fractionalDigits != 0 || !signed || length != 0) {
                    throw new IllegalArgumentException(
                            "FLOAT item must have integerDigits=0, fractionalDigits=0, signed=true, length=0");
                }
            }
            case DOUBLE -> {
                if (ast.usage() != Usage.COMP_2 || ast.pic() != null) {
                    throw new IllegalArgumentException("DOUBLE item requires USAGE COMP-2 and no PIC clause");
                }
                if (integerDigits != 0 || fractionalDigits != 0 || !signed || length != 0) {
                    throw new IllegalArgumentException(
                            "DOUBLE item must have integerDigits=0, fractionalDigits=0, signed=true, length=0");
                }
            }
        }
    }

    public String cobolName() {
        return ast.name();
    }

    public DataCategory category() {
        return javaType.isNumeric() ? DataCategory.NUMERIC : ast.pic().category();
    }

    public boolean isNumeric() {
        return javaType.isNumeric();
    }

    public boolean isFloatingPoint() {
        return javaType.isFloatingPoint();
    }

    public boolean isString() {
        return javaType == JavaTypeKind.STRING;
    }

    public boolean isAlphanumeric() {
        return javaType == JavaTypeKind.STRING && ast.pic().category() == DataCategory.ALPHANUMERIC;
    }

    public boolean isAlphabetic() {
        return javaType == JavaTypeKind.STRING && ast.pic().category() == DataCategory.ALPHABETIC;
    }
}
