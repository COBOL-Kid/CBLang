package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import java.util.Map;
import java.util.Set;

record NestedScopeContext(
    String enclosingClassName,
    int nestingDepth,
    SymbolTable parentSymbols,
    FileTable parentFiles,
    Map<String, AnalyzedProgram.ResolvedNestedCall> inheritedVisibleCommon,
    AnalyzedProgram.ResolvedNestedCall selfSlot,
    Set<String> enclosingAncestorKeys,
    Set<String> enclosingTypeNames,
    Set<String> enclosingMemberTypeNames,
    Map<String, Alphabet> inheritedAlphabets,
    Alphabet inheritedCollatingAlphabet,
    Map<String, ResolvedClass> inheritedResolvedClasses,
    Map<String, Class<?>> inheritedLoadedClasses,
    String topLevelFqcn,
    Set<String> unitNestedKeys) {
  static NestedScopeContext root(Set<String> unitNestedKeys) {
    return new NestedScopeContext(
        null,
        0,
        null,
        null,
        Map.of(),
        null,
        Set.of(),
        Set.of(),
        Set.of(),
        Map.of(),
        null,
        Map.of(),
        Map.of(),
        null,
        unitNestedKeys);
  }
}
