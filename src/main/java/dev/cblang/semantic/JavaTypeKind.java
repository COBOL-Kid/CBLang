package dev.cblang.semantic;

public enum JavaTypeKind {
    STRING,
    LONG,
    BIG_DECIMAL,
    FLOAT,
    DOUBLE;

    public boolean isNumeric() {
        return this != STRING;
    }

    public boolean isFloatingPoint() {
        return this == FLOAT || this == DOUBLE;
    }
}
