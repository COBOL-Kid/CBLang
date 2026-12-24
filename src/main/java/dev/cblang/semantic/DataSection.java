package dev.cblang.semantic;

/** DATA DIVISION section owning a {@link ResolvedDataItem}. */
public enum DataSection {
  WORKING_STORAGE,
  LOCAL_STORAGE,
  LINKAGE,
  FILE
}
