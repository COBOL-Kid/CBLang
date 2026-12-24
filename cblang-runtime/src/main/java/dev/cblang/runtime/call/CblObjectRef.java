package dev.cblang.runtime.call;

import java.util.Objects;

/**
 * Mutable single-slot holder for {@code USAGE OBJECT REFERENCE} items passed {@code BY REFERENCE}.
 */
public final class CblObjectRef<T> {
  private final Class<T> elementType;
  private T value;

  public CblObjectRef() {
    this.elementType = null;
  }

  public CblObjectRef(T value) {
    this.elementType = null;
    this.value = value;
  }

  public CblObjectRef(Class<T> elementType, T value) {
    this.elementType = Objects.requireNonNull(elementType, "elementType must not be null");
    set(value);
  }

  public Class<T> elementType() {
    return elementType;
  }

  public T get() {
    return value;
  }

  public void set(T value) {
    if (value != null && elementType != null && !elementType.isInstance(value)) {
      throw new CblLinkageException(
          "Cannot assign "
              + value.getClass().getName()
              + " to OBJECT REFERENCE "
              + elementType.getName());
    }
    this.value = value;
  }

  @Override
  public String toString() {
    return "CblObjectRef[" + value + "]";
  }
}
