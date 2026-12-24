package dev.cblang.semantic;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FileTable {
  private static final FileTable EMPTY = new FileTable(List.of(), null);

  private final List<ResolvedFile> files;
  private final Map<String, ResolvedFile> filesByKey;
  private final Map<ResolvedDataItem, ResolvedFile> recordToFile;
  private final FileTable parent;

  public FileTable(List<ResolvedFile> files) {
    this(files, null);
  }

  public FileTable(List<ResolvedFile> files, FileTable parent) {
    Objects.requireNonNull(files, "files");
    this.files = List.copyOf(files);
    this.parent = parent;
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

  public FileTable parent() {
    return parent;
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
    String key = NamingUtil.canonicalCobolKey(cobolName);
    ResolvedFile local = filesByKey.get(key);
    if (local != null) {
      return local;
    }
    for (FileTable cur = parent; cur != null; cur = cur.parent) {
      ResolvedFile anc = cur.filesByKey.get(key);
      if (anc != null && anc.global()) {
        return anc;
      }
    }
    return null;
  }

  public ResolvedFile fileForRecord(ResolvedDataItem recordItem) {
    if (recordItem == null) {
      return null;
    }
    ResolvedFile local = recordToFile.get(recordItem);
    if (local != null) {
      return local;
    }
    for (FileTable cur = parent; cur != null; cur = cur.parent) {
      ResolvedFile anc = cur.recordToFile.get(recordItem);
      if (anc != null && anc.global()) {
        return anc;
      }
    }
    return null;
  }

  public boolean isFileRecord(ResolvedDataItem item) {
    return fileForRecord(item) != null;
  }

  public int ownerHops(ResolvedFile file) {
    int hops = 0;
    for (FileTable cur = this; cur != null; cur = cur.parent) {
      for (ResolvedFile f : cur.files) {
        if (f == file) {
          return hops;
        }
      }
      hops++;
    }
    return 0;
  }
}
