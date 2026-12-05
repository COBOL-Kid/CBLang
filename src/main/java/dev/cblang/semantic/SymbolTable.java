package dev.cblang.semantic;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class SymbolTable {
    private static final SymbolTable EMPTY = new SymbolTable(List.of());

    private final Map<String, ResolvedDataItem> byName;
    private final List<ResolvedDataItem> items;

    public SymbolTable(List<ResolvedDataItem> items) {
        Objects.requireNonNull(items, "items");
        List<ResolvedDataItem> copy = List.copyOf(items);
        Map<String, ResolvedDataItem> map = HashMap.newHashMap(copy.size());
        Set<String> javaNames = HashSet.newHashSet(copy.size());
        for (ResolvedDataItem item : copy) {
            String key = NamingUtil.canonicalCobolKey(item.ast().name());
            if (map.put(key, item) != null) {
                throw new IllegalArgumentException(
                        "Duplicate COBOL data item name: '" + item.ast().name() + "'");
            }
            if (!javaNames.add(item.javaFieldName())) {
                throw new IllegalArgumentException(
                        "Duplicate Java field name: '" + item.javaFieldName() + "'");
            }
        }
        this.byName = Map.copyOf(map);
        this.items = copy;
    }

    public static SymbolTable empty() {
        return EMPTY;
    }

    public Optional<ResolvedDataItem> lookup(String cobolName) {
        if (cobolName == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(byName.get(NamingUtil.canonicalCobolKey(cobolName)));
    }

    public boolean contains(String cobolName) {
        return cobolName != null && byName.containsKey(NamingUtil.canonicalCobolKey(cobolName));
    }

    public List<ResolvedDataItem> items() {
        return items;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SymbolTable other)) {
            return false;
        }
        return items.equals(other.items);
    }

    @Override
    public int hashCode() {
        return items.hashCode();
    }

    @Override
    public String toString() {
        return "SymbolTable" + items;
    }
}
