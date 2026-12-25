package dev.cblang.runtime.call;

import java.util.Objects;

/**
 * Mutable single-slot holder for {@code USAGE OBJECT REFERENCE} items passed {@code BY REFERENCE}.
 */
public final class CblObjectRef<T> {
  private final Class<T> elementType;
  private final CblObjectRef<?> delegate;
  private T value;

  public CblObjectRef() {
    this.elementType = null;
    this.delegate = null;
  }

  public CblObjectRef(T value) {
    this.elementType = null;
    this.delegate = null;
    this.value = value;
  }

  public CblObjectRef(Class<T> elementType, T value) {
    this.elementType = Objects.requireNonNull(elementType, "elementType must not be null");
    this.delegate = null;
    set(value);
  }

  private CblObjectRef(Class<T> elementType, CblObjectRef<?> delegate) {
    this.elementType = elementType;
    this.delegate = delegate;
  }

  public Class<T> elementType() {
    return elementType;
  }

  public T get() {
    if (delegate != null) {
      Object v = delegate.get();
      if (v != null && !elementType.isInstance(v)) {
        throw new CblLinkageException(
            "Incompatible OBJECT REFERENCE value "
                + v.getClass().getName()
                + " for "
                + elementType.getName());
      }
      return elementType.cast(v);
    }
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
    if (delegate != null) {
      setDelegateUnchecked(delegate, value);
      return;
    }
    this.value = value;
  }

  /**
   * Returns a view of this holder narrowed to {@code targetType}, validating the current value and
   * enforcing {@code targetType} on subsequent reads and writes while preserving live aliasing.
   */
  @SuppressWarnings("unchecked")
  public <U> CblObjectRef<U> narrow(Class<U> targetType) {
    Objects.requireNonNull(targetType, "targetType must not be null");
    Object cur = get();
    if (cur != null && !targetType.isInstance(cur)) {
      throw new CblLinkageException(
          "Incompatible OBJECT REFERENCE value "
              + cur.getClass().getName()
              + " for "
              + targetType.getName());
    }
    if (elementType != null && targetType.isAssignableFrom(elementType)) {
      return (CblObjectRef<U>) this;
    }
    return new CblObjectRef<>(targetType, this);
  }

  @SuppressWarnings("unchecked")
  private static <D> void setDelegateUnchecked(CblObjectRef<D> target, Object value) {
    target.set((D) value);
  }

  private Object rawValue() {
    return delegate != null ? delegate.rawValue() : value;
  }

  @Override
  public String toString() {
    return "CblObjectRef[" + rawValue() + "]";
  }
}
