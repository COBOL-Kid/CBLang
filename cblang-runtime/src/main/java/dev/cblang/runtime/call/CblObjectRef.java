package dev.cblang.runtime.call;

/**
 * Mutable single-slot holder for {@code USAGE OBJECT REFERENCE} items passed {@code BY REFERENCE}.
 */
public final class CblObjectRef<T> {
  private T value;

  public CblObjectRef() {}

  public CblObjectRef(T value) {
    this.value = value;
  }

  public T get() {
    return value;
  }

  public void set(T value) {
    this.value = value;
  }

  @Override
  public String toString() {
    return "CblObjectRef[" + value + "]";
  }
}
