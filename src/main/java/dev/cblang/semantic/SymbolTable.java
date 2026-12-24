package dev.cblang.semantic;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.SourcePosition;
import dev.cblang.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SymbolTable {
  private static final SymbolTable EMPTY = new SymbolTable(List.of());
  private static final SourceSpan SYNTHETIC_SPAN =
      SourceSpan.point(new SourcePosition("<special-register>", 1, 1));

  public static final ResolvedDataItem RETURN_CODE_ITEM =
      new ResolvedDataItem(
          new DataItem(
              77,
              "RETURN-CODE",
              new PicClause("S9(9)", DataCategory.NUMERIC, true, 9, 0, SYNTHETIC_SPAN),
              Usage.COMP_5,
              null,
              SYNTHETIC_SPAN),
          JavaTypeKind.LONG,
          "_cblReturnCode",
          9,
          0,
          true,
          9,
          Usage.COMP_5,
          StorageKind.PLAIN,
          false,
          null,
          0,
          4,
          List.of(),
          null,
          null);

  public static final ResolvedDataItem EXCEPTION_OBJECT_ITEM =
      new ResolvedDataItem(
          new DataItem(77, "EXCEPTION-OBJECT", null, Usage.OBJECT_REFERENCE, null, SYNTHETIC_SPAN),
          JavaTypeKind.OBJECT_REF,
          "_cblExceptionObject",
          0,
          0,
          false,
          0,
          Usage.OBJECT_REFERENCE,
          StorageKind.PLAIN,
          false,
          null,
          0,
          0,
          List.of(),
          null,
          null,
          "java.lang.Throwable");

  public sealed interface ResolutionResult
      permits ResolutionResult.Found, ResolutionResult.NotFound, ResolutionResult.Ambiguous {
    record Found(ResolvedRef ref) implements ResolutionResult {
      public Found {
        Objects.requireNonNull(ref, "ref");
      }
    }

    record NotFound() implements ResolutionResult {}

    record Ambiguous(int matchCount) implements ResolutionResult {}
  }

  private final List<ResolvedDataItem> items;
  private final List<ResolvedDataItem> rootItems;
  private final List<RecordBuffer> recordBuffers;
  private final List<ResolvedConditionName> conditionNames;
  private final List<ResolvedIndexName> indexNames;
  private final Map<String, List<ResolvedDataItem>> dataItemsByName;
  private final Map<String, List<ResolvedConditionName>> conditionNamesByName;
  private final Map<String, ResolvedIndexName> indexNamesByName;
  private final SymbolTable parent;

  public SymbolTable(List<ResolvedDataItem> items) {
    Objects.requireNonNull(items, "items");
    List<ResolvedDataItem> copy = List.copyOf(items);
    Map<String, List<ResolvedDataItem>> map = HashMap.newHashMap(copy.size());
    Set<String> javaNames = HashSet.newHashSet(copy.size());
    for (ResolvedDataItem item : copy) {
      String key = NamingUtil.canonicalCobolKey(item.ast().name());
      if (map.put(key, List.of(item)) != null) {
        throw new IllegalArgumentException(
            "Duplicate COBOL data item name: '" + item.ast().name() + "'");
      }
      if (!javaNames.add(item.javaFieldName())) {
        throw new IllegalArgumentException(
            "Duplicate Java field name: '" + item.javaFieldName() + "'");
      }
    }
    this.items = copy;
    this.rootItems = copy;
    this.recordBuffers = List.of();
    this.conditionNames = List.of();
    this.indexNames = List.of();
    this.dataItemsByName = Map.copyOf(map);
    this.conditionNamesByName = Map.of();
    this.indexNamesByName = Map.of();
    this.parent = null;
  }

  public SymbolTable(
      List<ResolvedDataItem> items,
      List<ResolvedDataItem> rootItems,
      List<RecordBuffer> recordBuffers,
      List<ResolvedConditionName> conditionNames,
      List<ResolvedIndexName> indexNames) {
    this(items, rootItems, recordBuffers, conditionNames, indexNames, null);
  }

  public SymbolTable(
      List<ResolvedDataItem> items,
      List<ResolvedDataItem> rootItems,
      List<RecordBuffer> recordBuffers,
      List<ResolvedConditionName> conditionNames,
      List<ResolvedIndexName> indexNames,
      SymbolTable parent) {
    this.parent = parent;
    Objects.requireNonNull(items, "items");
    Objects.requireNonNull(rootItems, "rootItems");
    Objects.requireNonNull(recordBuffers, "recordBuffers");
    Objects.requireNonNull(conditionNames, "conditionNames");
    Objects.requireNonNull(indexNames, "indexNames");

    this.items = List.copyOf(items);
    this.rootItems = List.copyOf(rootItems);
    this.recordBuffers = List.copyOf(recordBuffers);
    this.conditionNames = List.copyOf(conditionNames);
    this.indexNames = List.copyOf(indexNames);

    Map<String, List<ResolvedDataItem>> dataMap = new HashMap<>();
    for (ResolvedDataItem item : this.items) {
      if (!item.isFiller()) {
        String key = NamingUtil.canonicalCobolKey(item.ast().name());
        dataMap.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
      }
    }
    Map<String, List<ResolvedDataItem>> frozenData = HashMap.newHashMap(dataMap.size());
    for (var entry : dataMap.entrySet()) {
      frozenData.put(entry.getKey(), List.copyOf(entry.getValue()));
    }
    this.dataItemsByName = Map.copyOf(frozenData);

    Map<String, List<ResolvedConditionName>> condMap = new HashMap<>();
    for (ResolvedConditionName cond : this.conditionNames) {
      String key = NamingUtil.canonicalCobolKey(cond.cobolName());
      condMap.computeIfAbsent(key, k -> new ArrayList<>()).add(cond);
    }
    Map<String, List<ResolvedConditionName>> frozenCond = HashMap.newHashMap(condMap.size());
    for (var entry : condMap.entrySet()) {
      frozenCond.put(entry.getKey(), List.copyOf(entry.getValue()));
    }
    this.conditionNamesByName = Map.copyOf(frozenCond);

    Map<String, ResolvedIndexName> idxMap = HashMap.newHashMap(this.indexNames.size());
    for (ResolvedIndexName idx : this.indexNames) {
      String key = NamingUtil.canonicalCobolKey(idx.cobolName());
      idxMap.put(key, idx);
    }
    this.indexNamesByName = Map.copyOf(idxMap);
  }

  public static SymbolTable empty() {
    return EMPTY;
  }

  public SymbolTable parent() {
    return parent;
  }

  public SymbolTable withParent(SymbolTable newParent) {
    if (newParent == this.parent) {
      return this;
    }
    return new SymbolTable(items, rootItems, recordBuffers, conditionNames, indexNames, newParent);
  }

  public int ownerHops(ResolvedDataItem item) {
    if (item == null || item == RETURN_CODE_ITEM || item == EXCEPTION_OBJECT_ITEM) {
      return 0;
    }
    int hops = 0;
    for (SymbolTable cur = this; cur != null; cur = cur.parent) {
      for (ResolvedDataItem candidate : cur.items) {
        if (candidate == item) {
          return hops;
        }
      }
      hops++;
    }
    return 0;
  }

  public int ownerHops(RecordBuffer buf) {
    if (buf == null) {
      return 0;
    }
    int hops = 0;
    for (SymbolTable cur = this; cur != null; cur = cur.parent) {
      for (RecordBuffer candidate : cur.recordBuffers) {
        if (candidate == buf) {
          return hops;
        }
      }
      hops++;
    }
    return 0;
  }

  public int ownerHops(ResolvedIndexName idx) {
    if (idx == null) {
      return 0;
    }
    int hops = 0;
    for (SymbolTable cur = this; cur != null; cur = cur.parent) {
      for (ResolvedIndexName candidate : cur.indexNames) {
        if (candidate == idx) {
          return hops;
        }
      }
      hops++;
    }
    return 0;
  }

  public Optional<ResolvedDataItem> lookup(String cobolName) {
    if (cobolName == null) {
      return Optional.empty();
    }
    ResolutionResult res = resolve(cobolName, List.of());
    if (res instanceof ResolutionResult.Found(ResolvedRef.DataItemRef(ResolvedDataItem item))) {
      return Optional.of(item);
    }
    return Optional.empty();
  }

  public boolean contains(String cobolName) {
    if (cobolName == null) {
      return false;
    }
    String key = NamingUtil.canonicalCobolKey(cobolName);
    return dataItemsByName.containsKey(key)
        || conditionNamesByName.containsKey(key)
        || indexNamesByName.containsKey(key);
  }

  public ResolutionResult resolve(String name, List<String> qualifiers) {
    if (name == null) {
      return new ResolutionResult.NotFound();
    }
    String key = NamingUtil.canonicalCobolKey(name);
    List<String> canonQuals = canonicalQualifiers(qualifiers);

    ResolutionResult local = resolveInScope(key, canonQuals, false);
    if (!(local instanceof ResolutionResult.NotFound)) {
      return local;
    }

    for (SymbolTable cur = parent; cur != null; cur = cur.parent) {
      ResolutionResult anc = cur.resolveInScope(key, canonQuals, true);
      if (!(anc instanceof ResolutionResult.NotFound)) {
        return anc;
      }
    }

    if (canonQuals.isEmpty() && key.equals("RETURN-CODE")) {
      return new ResolutionResult.Found(new ResolvedRef.DataItemRef(RETURN_CODE_ITEM));
    }
    if (canonQuals.isEmpty() && key.equals("EXCEPTION-OBJECT")) {
      return new ResolutionResult.Found(new ResolvedRef.DataItemRef(EXCEPTION_OBJECT_ITEM));
    }
    return new ResolutionResult.NotFound();
  }

  ResolutionResult resolveGlobalOnly(String name, List<String> qualifiers) {
    if (name == null) {
      return new ResolutionResult.NotFound();
    }
    String key = NamingUtil.canonicalCobolKey(name);
    List<String> canonQuals = canonicalQualifiers(qualifiers);
    for (SymbolTable cur = this; cur != null; cur = cur.parent) {
      ResolutionResult anc = cur.resolveInScope(key, canonQuals, true);
      if (!(anc instanceof ResolutionResult.NotFound)) {
        return anc;
      }
    }
    return new ResolutionResult.NotFound();
  }

  ResolvedIndexName findIndexForTable(ResolvedDataItem tableItem, String indexName) {
    if (tableItem == null || indexName == null) {
      return null;
    }
    String key = NamingUtil.canonicalCobolKey(indexName);
    for (SymbolTable cur = this; cur != null; cur = cur.parent) {
      ResolvedIndexName idx = cur.indexNamesByName.get(key);
      if (idx != null && idx.tableItem() == tableItem) {
        return idx;
      }
    }
    return null;
  }

  private ResolutionResult resolveInScope(String key, List<String> canonQuals, boolean globalOnly) {
    List<ResolvedRef> matches = new ArrayList<>();
    List<ResolvedRef> exactMatches = new ArrayList<>();

    List<ResolvedDataItem> dataCandidates = dataItemsByName.get(key);
    if (dataCandidates != null) {
      for (ResolvedDataItem item : dataCandidates) {
        if (globalOnly && !item.isGlobal()) {
          continue;
        }
        List<String> chain = nonFillerAncestorChain(item.parent());
        if (isSubsequence(canonQuals, chain)) {
          ResolvedRef ref = new ResolvedRef.DataItemRef(item);
          matches.add(ref);
          if (chain.equals(canonQuals)) {
            exactMatches.add(ref);
          }
        }
      }
    }

    List<ResolvedConditionName> condCandidates = conditionNamesByName.get(key);
    if (condCandidates != null) {
      for (ResolvedConditionName cond : condCandidates) {
        if (globalOnly && !cond.parent().isGlobal()) {
          continue;
        }
        List<String> chain = nonFillerAncestorChain(cond.parent());
        if (isSubsequence(canonQuals, chain)) {
          ResolvedRef ref = new ResolvedRef.ConditionNameRef(cond);
          matches.add(ref);
          if (chain.equals(canonQuals)) {
            exactMatches.add(ref);
          }
        }
      }
    }

    if (canonQuals.isEmpty()) {
      ResolvedIndexName idx = indexNamesByName.get(key);
      if (idx != null && (!globalOnly || idx.tableItem().isGlobal())) {
        ResolvedRef ref = new ResolvedRef.IndexNameRef(idx);
        matches.add(ref);
        exactMatches.add(ref);
      }
    }

    if (matches.isEmpty()) {
      return new ResolutionResult.NotFound();
    }
    if (matches.size() == 1) {
      return new ResolutionResult.Found(matches.getFirst());
    }
    if (exactMatches.size() == 1) {
      return new ResolutionResult.Found(exactMatches.getFirst());
    }
    return new ResolutionResult.Ambiguous(matches.size());
  }

  private static List<String> nonFillerAncestorChain(ResolvedDataItem start) {
    List<String> chain = new ArrayList<>();
    ResolvedDataItem curr = start;
    while (curr != null) {
      if (!curr.isFiller()) {
        chain.add(NamingUtil.canonicalCobolKey(curr.ast().name()));
      }
      curr = curr.parent();
    }
    return chain;
  }

  static List<String> canonicalQualifiers(List<String> qualifiers) {
    List<String> canonQuals = new ArrayList<>(qualifiers.size());
    for (String q : qualifiers) {
      canonQuals.add(NamingUtil.canonicalCobolKey(q));
    }
    return canonQuals;
  }

  static boolean isSubsequence(List<String> needle, List<String> haystack) {
    if (needle.isEmpty()) {
      return true;
    }
    int ni = 0;
    for (int hi = 0; hi < haystack.size() && ni < needle.size(); hi++) {
      if (haystack.get(hi).equals(needle.get(ni))) {
        ni++;
      }
    }
    return ni == needle.size();
  }

  public List<ResolvedDataItem> items() {
    return items;
  }

  public List<ResolvedDataItem> rootItems() {
    return rootItems;
  }

  public List<RecordBuffer> recordBuffers() {
    return recordBuffers;
  }

  public List<ResolvedConditionName> conditionNames() {
    return conditionNames;
  }

  public List<ResolvedIndexName> indexNames() {
    return indexNames;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof SymbolTable other)) {
      return false;
    }
    return items.equals(other.items)
        && recordBuffers.equals(other.recordBuffers)
        && conditionNames.equals(other.conditionNames)
        && indexNames.equals(other.indexNames);
  }

  @Override
  public int hashCode() {
    return Objects.hash(items, recordBuffers, conditionNames, indexNames);
  }

  @Override
  public String toString() {
    return "SymbolTable" + items;
  }
}
