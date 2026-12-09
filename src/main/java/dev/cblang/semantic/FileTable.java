package dev.cblang.semantic;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FileTable {
  private static final FileTable EMPTY = new FileTable(List.of());

  private final List<ResolvedFile> files;
  private final Map<String, ResolvedFile> filesByKey;
  private final Map<ResolvedDataItem, ResolvedFile> recordToFile;

  public FileTable(List<ResolvedFile> files) {
    Objects.requireNonNull(files, "files");
    this.files = List.copyOf(files);
    Map<String, ResolvedFile> byKey = new HashMap<>();
    IdentityHashMap<ResolvedDataItem, ResolvedFile> byRecord = new IdentityHashMap<>();
    for (ResolvedFile file : this.files) {
      byKey.put(NamingUtil.canonicalCobolKey(file.cobolName()), file);
      for (ResolvedDataItem rec : file.records()) {
        byRecord.put(rec, file);
      }
    }
    this.filesByKey = Collections.unmodifiableMap(byKey);
    this.recordToFile = Collections.unmodifiableMap(byRecord);
  }

  public static FileTable empty() {
    return EMPTY;
  }

  public boolean isEmpty() {
    return files.isEmpty();
  }

  public List<ResolvedFile> files() {
    return files;
  }

  public ResolvedFile lookupFile(String cobolName) {
    if (cobolName == null) {
      return null;
    }
    return filesByKey.get(NamingUtil.canonicalCobolKey(cobolName));
  }

  public ResolvedFile fileForRecord(ResolvedDataItem recordItem) {
    if (recordItem == null) {
      return null;
    }
    return recordToFile.get(recordItem);
  }

  public boolean isFileRecord(ResolvedDataItem item) {
    return item != null && recordToFile.containsKey(item);
  }
}
