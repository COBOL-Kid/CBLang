package dev.cblang.semantic;

public enum JavaTypeKind {
  STRING,
  INT,
  LONG,
  BIG_DECIMAL,
  FLOAT,
  DOUBLE;

  public boolean isNumeric() {
    return this != STRING && this != INT;
  }

  public boolean isFloatingPoint() {
    return this == FLOAT || this == DOUBLE;
  }
}
