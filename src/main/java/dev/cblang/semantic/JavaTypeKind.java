package dev.cblang.semantic;

public enum JavaTypeKind {
  STRING,
  INT,
  LONG,
  BIG_DECIMAL,
  FLOAT,
  DOUBLE,
  OBJECT_REF;

  public boolean isNumeric() {
    return this != STRING && this != INT && this != OBJECT_REF;
  }

  public boolean isFloatingPoint() {
    return this == FLOAT || this == DOUBLE;
  }
}
