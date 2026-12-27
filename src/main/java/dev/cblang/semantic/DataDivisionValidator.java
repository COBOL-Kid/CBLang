package dev.cblang.semantic;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.AlphabetEntry;
import dev.cblang.ast.AlternateKeySpec;
import dev.cblang.ast.CallArg;
import dev.cblang.ast.CallArgMode;
import dev.cblang.ast.CallStmt;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.FileAccessMode;
import dev.cblang.ast.FileControlEntry;
import dev.cblang.ast.FileDescription;
import dev.cblang.ast.FileOrganization;
import dev.cblang.ast.IdentifierRef;
import dev.cblang.ast.InitializeStmt;
import dev.cblang.ast.Literal;
import dev.cblang.ast.MoveStmt;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.OccursKey;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Program;
import dev.cblang.ast.ReadStmt;
import dev.cblang.ast.RecordVaryingClause;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.DiagnosticBag;
import dev.cblang.diagnostic.SourceSpan;
import dev.cblang.runtime.data.CblCollation;
import dev.cblang.runtime.data.CblEncoding;
import dev.cblang.semantic.DataLayoutCalculator.BuildNode;
import dev.cblang.semantic.DataLayoutCalculator.FdBuildGroup;
import dev.cblang.semantic.DataLayoutCalculator.FdLayoutResult;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DataDivisionValidator {
  private record KeySlice(int byteOffset, int byteLength) {}

  private final SemanticAnalyzer sem;

  DataDivisionValidator(SemanticAnalyzer sem) {
    this.sem = sem;
  }

  static Set<String> collectReservedPackageRoots(
      String targetPackage, Collection<Class<?>> loadedClasses) {
    Set<String> roots = new HashSet<>();
    addPackageRoot(roots, targetPackage);
    for (Class<?> cls : loadedClasses) {
      addTypePackageRoot(roots, cls);
      try {
        for (Constructor<?> ctor : cls.getConstructors()) {
          for (Class<?> paramType : ctor.getParameterTypes()) {
            addTypePackageRoot(roots, paramType);
          }
        }
      } catch (LinkageError ignored) {
        // Ignore missing optional dependency classes when scanning unused constructor signatures.
      }
      try {
        for (Method method : cls.getMethods()) {
          addTypePackageRoot(roots, method.getReturnType());
          for (Class<?> paramType : method.getParameterTypes()) {
            addTypePackageRoot(roots, paramType);
          }
        }
      } catch (LinkageError ignored) {
        // Ignore missing optional dependency classes when scanning unused method signatures.
      }
    }
    return roots;
  }

  private static void addTypePackageRoot(Set<String> roots, Class<?> type) {
    Class<?> c = type;
    while (c != null && c.isArray()) {
      c = c.getComponentType();
    }
    if (c != null && !c.isPrimitive()) {
      String pkg = c.getPackageName();
      if (!pkg.isEmpty()) {
        addPackageRoot(roots, pkg);
      } else {
        Class<?> top = c;
        try {
          while (top.getEnclosingClass() != null) {
            top = top.getEnclosingClass();
          }
        } catch (LinkageError | TypeNotPresentException ignored) {
          // Best-effort enclosing class lookup.
        }
        String simple = top.getSimpleName();
        if (!simple.isEmpty()) {
          roots.add(simple);
        }
      }
    }
  }

  private static void addPackageRoot(Set<String> roots, String pkg) {
    if (pkg == null || pkg.isEmpty()) {
      return;
    }
    int dot = pkg.indexOf('.');
    roots.add(dot >= 0 ? pkg.substring(0, dot) : pkg);
  }

  record BufferPromotionKeys(
      Set<String> refModTargetKeys,
      Set<BuildNode> rawTransferTargets,
      Set<BuildNode> byRefPromotionTargets) {}

  private record BuildNodeLookup(
      Map<String, List<BuildNode>> dataNodesByName,
      Map<String, List<BuildNode>> conditionOwnersByName,
      Set<String> indexNames) {
    BuildNode resolveUniqueDataNode(IdentifierRef ref) {
      if (ref == null || ref.name() == null) {
        return null;
      }
      String key = NamingUtil.canonicalCobolKey(ref.name());
      List<String> canonQuals = SymbolTable.canonicalQualifiers(ref.qualifiers());
      List<BuildNode> dataMatches = new ArrayList<>();
      List<BuildNode> exactDataMatches = new ArrayList<>();
      int totalMatches = 0;
      int totalExactMatches = 0;

      List<BuildNode> dataCandidates = dataNodesByName.get(key);
      if (dataCandidates != null) {
        for (BuildNode node : dataCandidates) {
          List<String> chain = nonFillerAncestorChain(node.parent);
          if (SymbolTable.isSubsequence(canonQuals, chain)) {
            totalMatches++;
            dataMatches.add(node);
            if (chain.equals(canonQuals)) {
              totalExactMatches++;
              exactDataMatches.add(node);
            }
          }
        }
      }

      List<BuildNode> condOwners = conditionOwnersByName.get(key);
      if (condOwners != null) {
        for (BuildNode owner : condOwners) {
          List<String> chain = nonFillerAncestorChain(owner);
          if (SymbolTable.isSubsequence(canonQuals, chain)) {
            totalMatches++;
            if (chain.equals(canonQuals)) {
              totalExactMatches++;
            }
          }
        }
      }

      if (canonQuals.isEmpty() && indexNames.contains(key)) {
        totalMatches++;
        totalExactMatches++;
      }

      if (totalMatches == 1) {
        return dataMatches.size() == 1 ? dataMatches.getFirst() : null;
      }
      if (totalExactMatches == 1) {
        return exactDataMatches.size() == 1 ? exactDataMatches.getFirst() : null;
      }
      return null;
    }

    private static List<String> nonFillerAncestorChain(BuildNode start) {
      List<String> chain = new ArrayList<>();
      BuildNode curr = start;
      while (curr != null) {
        if (!curr.ast.filler() && curr.ast.name() != null) {
          chain.add(NamingUtil.canonicalCobolKey(curr.ast.name()));
        }
        curr = curr.parent;
      }
      return chain;
    }
  }

  static BufferPromotionKeys collectBufferPromotionKeys(
      Program program,
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Map<String, FileDescription> fdsByKey) {
    return collectBufferPromotionKeys(program, roots, fdGroups, fdsByKey, null, null);
  }

  static BufferPromotionKeys collectBufferPromotionKeys(
      Program program,
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Map<String, FileDescription> fdsByKey,
      SymbolTable parentSymbols) {
    return collectBufferPromotionKeys(program, roots, fdGroups, fdsByKey, parentSymbols, null);
  }

  static BufferPromotionKeys collectBufferPromotionKeys(
      Program program,
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Map<String, FileDescription> fdsByKey,
      SymbolTable parentSymbols,
      FileTable parentFiles) {
    Map<String, List<BuildNode>> dataNodesByName = new HashMap<>();
    Map<String, List<BuildNode>> conditionOwnersByName = new HashMap<>();
    Set<String> indexNames = new HashSet<>();
    indexBuildNodes(roots, dataNodesByName, conditionOwnersByName, indexNames);
    Set<String> rawSendFileKeys = new HashSet<>();
    for (FdBuildGroup fdGroup : fdGroups) {
      indexBuildNodes(fdGroup.roots(), dataNodesByName, conditionOwnersByName, indexNames);
      String fileKey = NamingUtil.canonicalCobolKey(fdGroup.fileName());
      FileDescription fd = fdsByKey.get(fileKey);
      boolean isVariableLength = fd != null && fd.recordVarying() != null;
      boolean multiOrGroupRecord =
          fdGroup.roots().size() != 1 || fdGroup.roots().getFirst().isGroup();
      if (isVariableLength || multiOrGroupRecord) {
        rawSendFileKeys.add(fileKey);
      }
    }
    if (parentFiles != null) {
      Set<String> seenInherited = new HashSet<>();
      for (FileTable ft = parentFiles; ft != null; ft = ft.parent()) {
        for (ResolvedFile pf : ft.files()) {
          if (!pf.global()) {
            continue;
          }
          String fileKey = NamingUtil.canonicalCobolKey(pf.cobolName());
          if (fdsByKey.containsKey(fileKey) || !seenInherited.add(fileKey)) {
            continue;
          }
          if (pf.isVariableLength()
              || pf.records().size() != 1
              || pf.records().getFirst().isGroup()) {
            rawSendFileKeys.add(fileKey);
          }
        }
      }
    }
    BuildNodeLookup lookup =
        new BuildNodeLookup(dataNodesByName, conditionOwnersByName, indexNames);
    Set<String> refModKeys = new HashSet<>();
    Set<BuildNode> rawTransferTargets = Collections.newSetFromMap(new IdentityHashMap<>());
    Set<BuildNode> byRefPromotionTargets = Collections.newSetFromMap(new IdentityHashMap<>());
    for (BuildNode root : roots) {
      // Decision #7: promote standalone 01 WORKING-STORAGE IS GLOBAL items to BUFFER.
      if (root.valid
          && root.section == DataSection.WORKING_STORAGE
          && root.ast.level() == 1
          && root.ast.global()) {
        byRefPromotionTargets.add(root);
      }
    }
    collectBufferPromotionTargets(
        program.statements(),
        lookup,
        parentSymbols,
        rawSendFileKeys,
        refModKeys,
        rawTransferTargets,
        byRefPromotionTargets);
    collectBufferPromotionTargets(
        program.paragraphs(),
        lookup,
        parentSymbols,
        rawSendFileKeys,
        refModKeys,
        rawTransferTargets,
        byRefPromotionTargets);
    collectBufferPromotionTargets(
        program.sections(),
        lookup,
        parentSymbols,
        rawSendFileKeys,
        refModKeys,
        rawTransferTargets,
        byRefPromotionTargets);
    return new BufferPromotionKeys(refModKeys, rawTransferTargets, byRefPromotionTargets);
  }

  private static void indexBuildNodes(
      List<BuildNode> nodes,
      Map<String, List<BuildNode>> dataNodesByName,
      Map<String, List<BuildNode>> conditionOwnersByName,
      Set<String> indexNames) {
    for (BuildNode node : nodes) {
      if (!node.valid) {
        continue;
      }
      if (!node.ast.filler() && node.ast.name() != null) {
        String key = NamingUtil.canonicalCobolKey(node.ast.name());
        dataNodesByName.computeIfAbsent(key, k -> new ArrayList<>()).add(node);
      }
      for (DataItem cond : node.conditionItems) {
        if (cond.name() != null) {
          String condKey = NamingUtil.canonicalCobolKey(cond.name());
          conditionOwnersByName.computeIfAbsent(condKey, k -> new ArrayList<>()).add(node);
        }
      }
      if (node.ast.occurs() != null) {
        for (String idxName : node.ast.occurs().indexedBy()) {
          indexNames.add(NamingUtil.canonicalCobolKey(idxName));
        }
      }
      indexBuildNodes(node.children, dataNodesByName, conditionOwnersByName, indexNames);
    }
  }

  private static void collectBufferPromotionTargets(
      Object node,
      BuildNodeLookup lookup,
      SymbolTable parentSymbols,
      Set<String> rawSendFileKeys,
      Set<String> refModKeys,
      Set<BuildNode> rawTransferTargets,
      Set<BuildNode> byRefPromotionTargets) {
    switch (node) {
      case null -> {}
      case SourceSpan ignored -> {}
      case CallStmt call -> {
        for (CallArg arg : call.usingArgs()) {
          if (!arg.omitted()
              && arg.mode() == CallArgMode.REFERENCE
              && arg.value() instanceof IdentifierRef ref) {
            BuildNode targetNode = lookup.resolveUniqueDataNode(ref);
            if (targetNode != null) {
              byRefPromotionTargets.add(targetNode);
            }
          }
          collectBufferPromotionTargets(
              arg.valueExpr(),
              lookup,
              parentSymbols,
              rawSendFileKeys,
              refModKeys,
              rawTransferTargets,
              byRefPromotionTargets);
        }
        if (call.returningTarget() != null && !call.returningTarget().hasRefMod()) {
          BuildNode retNode = lookup.resolveUniqueDataNode(call.returningTarget());
          if (retNode != null) {
            byRefPromotionTargets.add(retNode);
          }
        }
        collectBufferPromotionTargets(
            call.target(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            call.returningTarget(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            call.onException(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            call.notOnException(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
      }
      case MoveStmt move -> {
        if (!move.corresponding()
            && move.source() instanceof IdentifierRef srcRef
            && !srcRef.hasRefMod()) {
          BuildNode srcNode = lookup.resolveUniqueDataNode(srcRef);
          boolean srcIsGroup =
              srcNode != null ? srcNode.isGroup() : isGlobalAncestorGroup(srcRef, parentSymbols);
          if (srcIsGroup) {
            for (IdentifierRef target : move.targets()) {
              if (!target.hasRefMod()) {
                BuildNode targetNode = lookup.resolveUniqueDataNode(target);
                if (targetNode != null) {
                  rawTransferTargets.add(targetNode);
                }
              }
            }
          }
        }
        collectBufferPromotionTargets(
            move.source(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            move.targets(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
      }
      case InitializeStmt init -> {
        boolean hasGroupNumericReplacement = false;
        for (InitializeStmt.ReplacingClause clause : init.replacing()) {
          if (clause.category() == DataCategory.NUMERIC
              && clause.value() instanceof IdentifierRef srcRef
              && !srcRef.hasRefMod()) {
            BuildNode srcNode = lookup.resolveUniqueDataNode(srcRef);
            if (srcNode != null
                ? srcNode.isGroup()
                : isGlobalAncestorGroup(srcRef, parentSymbols)) {
              hasGroupNumericReplacement = true;
              break;
            }
          }
        }
        if (hasGroupNumericReplacement) {
          for (IdentifierRef target : init.targets()) {
            if (!target.hasRefMod()) {
              BuildNode targetNode = lookup.resolveUniqueDataNode(target);
              if (targetNode != null && !targetNode.isGroup()) {
                rawTransferTargets.add(targetNode);
              }
            }
          }
        }
        collectBufferPromotionTargets(
            init.targets(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            init.replacing(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
      }
      case ReadStmt read -> {
        if (read.intoTarget() != null
            && !read.intoTarget().hasRefMod()
            && rawSendFileKeys.contains(NamingUtil.canonicalCobolKey(read.fileName()))) {
          BuildNode targetNode = lookup.resolveUniqueDataNode(read.intoTarget());
          if (targetNode != null) {
            rawTransferTargets.add(targetNode);
          }
        }
        collectBufferPromotionTargets(
            read.intoTarget(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            read.keyRef(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            read.atEnd(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            read.notAtEnd(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            read.invalidKey(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        collectBufferPromotionTargets(
            read.notInvalidKey(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
      }
      case IdentifierRef ref -> {
        if (ref.hasRefMod()) {
          refModKeys.add(NamingUtil.canonicalCobolKey(ref.name()));
        }
        collectBufferPromotionTargets(
            ref.subscripts(),
            lookup,
            parentSymbols,
            rawSendFileKeys,
            refModKeys,
            rawTransferTargets,
            byRefPromotionTargets);
        if (ref.refMod() != null) {
          collectBufferPromotionTargets(
              ref.refMod().start(),
              lookup,
              parentSymbols,
              rawSendFileKeys,
              refModKeys,
              rawTransferTargets,
              byRefPromotionTargets);
          collectBufferPromotionTargets(
              ref.refMod().length(),
              lookup,
              parentSymbols,
              rawSendFileKeys,
              refModKeys,
              rawTransferTargets,
              byRefPromotionTargets);
        }
      }
      case Iterable<?> list -> {
        for (Object elem : list) {
          collectBufferPromotionTargets(
              elem,
              lookup,
              parentSymbols,
              rawSendFileKeys,
              refModKeys,
              rawTransferTargets,
              byRefPromotionTargets);
        }
      }
      default -> {
        Class<?> cls = node.getClass();
        if (cls.isRecord() && "dev.cblang.ast".equals(cls.getPackageName())) {
          for (RecordComponent comp : cls.getRecordComponents()) {
            try {
              collectBufferPromotionTargets(
                  comp.getAccessor().invoke(node),
                  lookup,
                  parentSymbols,
                  rawSendFileKeys,
                  refModKeys,
                  rawTransferTargets,
                  byRefPromotionTargets);
            } catch (ReflectiveOperationException e) {
              throw new IllegalStateException("Failed to traverse AST node " + cls.getName(), e);
            }
          }
        }
      }
    }
  }

  static void markSection(List<BuildNode> nodes, DataSection section) {
    for (BuildNode node : nodes) {
      node.section = section;
      markSection(node.children, section);
    }
  }

  static void recordInvalidIndexedBy(DataItem item, Set<String> invalidSymbols) {
    if (item.occurs() != null) {
      for (String idxName : item.occurs().indexedBy()) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(idxName));
      }
    }
  }

  static void recordItemNamesAsInvalid(List<DataItem> items, Set<String> invalidSymbols) {
    for (DataItem item : items) {
      if (!item.filler() && item.name() != null) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
      }
      recordInvalidIndexedBy(item, invalidSymbols);
    }
  }

  static List<BuildNode> buildHierarchy(
      List<DataItem> items,
      boolean fileSection,
      Set<String> rootSiblingKeys,
      Set<String> invalidSymbols,
      DiagnosticBag diagnostics) {
    List<BuildNode> roots = new ArrayList<>();
    Deque<BuildNode> stack = new ArrayDeque<>();
    BuildNode lastDataNode = null;
    Map<BuildNode, Set<String>> childSiblingKeys = new IdentityHashMap<>();
    Map<BuildNode, Set<String>> condNameKeys = new IdentityHashMap<>();

    for (DataItem item : items) {
      int level = item.level();
      boolean validLevel = (level >= 1 && level <= 49) || level == 77 || level == 88;
      if (!validLevel) {
        diagnostics.error(
            item.span(),
            "Unsupported level number "
                + level
                + " for data item '"
                + item.displayName()
                + "': expected 01-49, 77, or 88");
        if (!item.filler() && item.name() != null) {
          invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
        }
        continue;
      }

      if (fileSection && level == 77) {
        diagnostics.error(
            item.span(),
            "Level 77 data item '" + item.displayName() + "' is not allowed in FILE SECTION");
        if (!item.filler() && item.name() != null) {
          invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
        }
        stack.clear();
        lastDataNode = null;
        continue;
      }

      if (level == 88) {
        if (lastDataNode == null) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '"
                  + item.displayName()
                  + "' requires a preceding data item");
          if (item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        if (item.filler() || item.name() == null) {
          diagnostics.error(item.span(), "Level 88 condition item requires a condition name");
          continue;
        }
        String condKey = NamingUtil.canonicalCobolKey(item.name());
        if (!lastDataNode.valid) {
          invalidSymbols.add(condKey);
          continue;
        }
        if (!lastDataNode.ast.filler()
            && lastDataNode.ast.name() != null
            && NamingUtil.canonicalCobolKey(lastDataNode.ast.name()).equals(condKey)) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '"
                  + item.name()
                  + "' cannot have the same name as its parent data item '"
                  + lastDataNode.ast.name()
                  + "'");
          invalidSymbols.add(condKey);
          continue;
        }
        Set<String> siblingConds = condNameKeys.computeIfAbsent(lastDataNode, k -> new HashSet<>());
        if (!siblingConds.add(condKey)) {
          diagnostics.error(item.span(), "Duplicate condition name '" + item.name() + "'");
          continue;
        }
        boolean condOk = true;
        if (lastDataNode.ast.usage() == Usage.OBJECT_REFERENCE
            || lastDataNode.ast.usage() == Usage.INDEX) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '"
                  + item.name()
                  + "' is not allowed on "
                  + SemanticAnalyzer.formatUsage(lastDataNode.ast.usage())
                  + " data item '"
                  + lastDataNode.ast.displayName()
                  + "'");
          condOk = false;
        }
        if (item.pic() != null) {
          diagnostics.error(
              item.pic().span(),
              "Level 88 condition name '" + item.name() + "' must not have a PIC clause");
          condOk = false;
        }
        if (item.usageExplicit()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a USAGE clause");
          condOk = false;
        }
        if (item.sign() != null) {
          diagnostics.error(
              item.sign().span(),
              "Level 88 condition name '" + item.name() + "' must not have a SIGN clause");
          condOk = false;
        }
        if (item.justifiedRight()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a JUSTIFIED clause");
          condOk = false;
        }
        if (item.blankWhenZero()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '"
                  + item.name()
                  + "' must not have a BLANK WHEN ZERO clause");
          condOk = false;
        }
        if (item.redefinesTarget() != null) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a REDEFINES clause");
          condOk = false;
        }
        if (item.occurs() != null) {
          diagnostics.error(
              item.occurs().span(),
              "Level 88 condition name '" + item.name() + "' must not have an OCCURS clause");
          condOk = false;
        }
        if (item.global()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' must not have a GLOBAL clause");
          condOk = false;
        }
        if (item.conditionValues().isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level 88 condition name '" + item.name() + "' requires at least one VALUE");
          condOk = false;
        }
        if (condOk) {
          lastDataNode.conditionItems.add(item);
        } else {
          invalidSymbols.add(condKey);
        }
        continue;
      }

      if (level == 1 || level == 77) {
        stack.clear();
        if (!item.filler() && item.name() != null) {
          String key = NamingUtil.canonicalCobolKey(item.name());
          if (!rootSiblingKeys.add(key)) {
            diagnostics.error(item.span(), "Duplicate data item '" + item.name() + "'");
            BuildNode placeholder = new BuildNode(item, null);
            placeholder.valid = false;
            stack.push(placeholder);
            lastDataNode = placeholder;
            continue;
          }
        }
        BuildNode node = new BuildNode(item, null);
        roots.add(node);
        stack.push(node);
        lastDataNode = node;
      } else {
        // Subordinate level 02-49
        if (stack.isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level "
                  + String.format("%02d", level)
                  + " data item '"
                  + item.displayName()
                  + "' must be subordinate to a level 01-48 item");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        if (stack.peek().ast.level() == 77) {
          diagnostics.error(
              item.span(),
              "Level 77 data item '"
                  + stack.peek().ast.displayName()
                  + "' cannot have subordinate item '"
                  + item.displayName()
                  + "'");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        while (!stack.isEmpty() && stack.peek().ast.level() >= level) {
          stack.pop();
        }
        if (stack.isEmpty()) {
          diagnostics.error(
              item.span(),
              "Level "
                  + String.format("%02d", level)
                  + " data item '"
                  + item.displayName()
                  + "' must be subordinate to a level 01-48 item");
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          continue;
        }
        BuildNode parent = stack.peek();
        if (!parent.valid) {
          BuildNode placeholder = new BuildNode(item, parent);
          placeholder.valid = false;
          if (!item.filler() && item.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(item.name()));
          }
          stack.push(placeholder);
          lastDataNode = placeholder;
          continue;
        }
        if (!item.filler() && item.name() != null) {
          String key = NamingUtil.canonicalCobolKey(item.name());
          Set<String> siblings = childSiblingKeys.computeIfAbsent(parent, k -> new HashSet<>());
          if (!siblings.add(key)) {
            diagnostics.error(item.span(), "Duplicate data item '" + item.name() + "'");
            BuildNode placeholder = new BuildNode(item, parent);
            placeholder.valid = false;
            stack.push(placeholder);
            lastDataNode = placeholder;
            continue;
          }
        }
        BuildNode node = new BuildNode(item, parent);
        parent.children.add(node);
        stack.push(node);
        lastDataNode = node;
      }
    }
    return roots;
  }

  static void validateTreeNodes(
      List<BuildNode> nodes,
      Usage inheritedUsage,
      boolean inFileSection,
      Map<String, ResolvedClass> resolvedClasses,
      Set<String> invalidRepositoryAliases,
      Set<String> invalidSymbols,
      DiagnosticBag diagnostics) {
    for (BuildNode node : nodes) {
      DataItem item = node.ast;
      Usage effective = item.usageExplicit() ? item.usage() : inheritedUsage;
      node.effectiveUsage = effective;
      if (item.global()) {
        if (inFileSection) {
          diagnostics.error(
              item.span(),
              "IS GLOBAL is not allowed on FILE SECTION data item '"
                  + item.displayName()
                  + "'; declare IS GLOBAL on the FD entry instead");
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        if (node.section != DataSection.WORKING_STORAGE) {
          diagnostics.error(
              item.span(),
              "IS GLOBAL is only allowed on level 01 WORKING-STORAGE items, not in "
                  + node.section
                  + " ('"
                  + item.displayName()
                  + "')");
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        if (item.level() != 1) {
          diagnostics.error(
              item.span(),
              "IS GLOBAL is only allowed on level 01 WORKING-STORAGE items, not level "
                  + String.format("%02d", item.level())
                  + " ('"
                  + item.displayName()
                  + "')");
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        if (item.filler() || item.name() == null) {
          diagnostics.error(
              item.span(),
              "IS GLOBAL cannot be specified on FILLER; an explicit data-name is required");
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        if (item.redefinesTarget() != null) {
          diagnostics.error(
              item.span(),
              "IS GLOBAL cannot be specified on a REDEFINES entry ('" + item.displayName() + "')");
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
      }
      if ((effective == Usage.OBJECT_REFERENCE || effective == Usage.INDEX)
          && !node.conditionItems.isEmpty()) {
        for (DataItem cond : node.conditionItems) {
          diagnostics.error(
              cond.span(),
              "Level 88 condition name '"
                  + cond.name()
                  + "' is not allowed on "
                  + SemanticAnalyzer.formatUsage(effective)
                  + " data item '"
                  + item.displayName()
                  + "'");
          if (cond.name() != null) {
            invalidSymbols.add(NamingUtil.canonicalCobolKey(cond.name()));
          }
        }
        node.conditionItems.clear();
      }

      if (item.occurs() != null && (item.level() == 1 || item.level() == 77)) {
        diagnostics.error(
            item.occurs().span(),
            "OCCURS clause is not allowed on level "
                + String.format("%02d", item.level())
                + " data item '"
                + item.displayName()
                + "'");
        markNodeInvalid(node, invalidSymbols);
        continue;
      }

      if (node.isGroup()) {
        boolean groupOk = true;
        if (effective == Usage.OBJECT_REFERENCE) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' cannot have USAGE OBJECT REFERENCE");
          groupOk = false;
        }
        if (item.pic() != null) {
          diagnostics.error(
              item.pic().span(),
              "Group item '" + item.displayName() + "' must not have a PIC clause");
          groupOk = false;
        }
        if (item.sign() != null) {
          diagnostics.error(
              item.sign().span(),
              "Group item '" + item.displayName() + "' must not have a SIGN clause");
          groupOk = false;
        }
        if (item.justifiedRight()) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' must not have a JUSTIFIED clause");
          groupOk = false;
        }
        if (item.blankWhenZero()) {
          diagnostics.error(
              item.span(),
              "Group item '" + item.displayName() + "' must not have a BLANK WHEN ZERO clause");
          groupOk = false;
        }
        if (!groupOk) {
          markNodeInvalid(node, invalidSymbols);
          continue;
        }
        validateTreeNodes(
            node.children,
            effective,
            inFileSection,
            resolvedClasses,
            invalidRepositoryAliases,
            invalidSymbols,
            diagnostics);
      } else {
        PicClause pic = item.pic();
        if (effective == Usage.OBJECT_REFERENCE) {
          if (inFileSection || node.parent != null) {
            diagnostics.error(
                item.span(),
                "USAGE OBJECT REFERENCE item '"
                    + item.displayName()
                    + "' must be a level 01 or 77 item in WORKING-STORAGE, LOCAL-STORAGE, or"
                    + " LINKAGE SECTION");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE OBJECT REFERENCE must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null
              || item.justifiedRight()
              || item.blankWhenZero()
              || item.occurs() != null
              || item.redefinesTarget() != null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE OBJECT REFERENCE cannot have SIGN, JUSTIFIED, BLANK WHEN ZERO,"
                    + " OCCURS, or REDEFINES");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.objectClassAlias() != null) {
            String aliasKey = NamingUtil.canonicalCobolKey(item.objectClassAlias());
            if (!resolvedClasses.containsKey(aliasKey)
                && !invalidRepositoryAliases.contains(aliasKey)) {
              diagnostics.error(
                  item.objectClassAliasSpan() != null ? item.objectClassAliasSpan() : item.span(),
                  "Unknown REPOSITORY class alias '"
                      + item.objectClassAlias()
                      + "' on USAGE OBJECT REFERENCE item '"
                      + item.displayName()
                      + "'");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (invalidRepositoryAliases.contains(aliasKey)) {
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
        } else if (effective == Usage.INDEX) {
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE INDEX must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null
              || item.justifiedRight()
              || item.blankWhenZero()
              || item.initialValue() != null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE INDEX cannot have SIGN, JUSTIFIED, BLANK WHEN ZERO, or VALUE");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
        } else if (effective == Usage.COMP_1 || effective == Usage.COMP_2) {
          if (pic != null) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + SemanticAnalyzer.formatUsage(effective)
                    + " must not have a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null || item.justifiedRight() || item.blankWhenZero()) {
            diagnostics.error(
                item.span(),
                "SIGN, JUSTIFIED, and BLANK WHEN ZERO are not allowed on floating-point item '"
                    + item.displayName()
                    + "'");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
        } else {
          if (pic == null) {
            diagnostics.error(
                item.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + SemanticAnalyzer.formatUsage(effective)
                    + " requires a PIC clause");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (effective != Usage.DISPLAY && pic.category() != DataCategory.NUMERIC) {
            diagnostics.error(
                pic.span(),
                "Data item '"
                    + item.displayName()
                    + "' with USAGE "
                    + SemanticAnalyzer.formatUsage(effective)
                    + " requires a numeric PIC clause, found PIC "
                    + pic.raw());
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (effective == Usage.COMP_5 && pic.storageDigits() > 18) {
            diagnostics.error(
                pic.span(),
                "COMP-5 data item '" + item.displayName() + "' cannot exceed 18 digits");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (effective == Usage.COMP_5 && pic.scalingPositions() != 0) {
            diagnostics.error(
                pic.span(), "COMP-5 data item '" + item.displayName() + "' cannot use 'P' scaling");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.justifiedRight()) {
            if (effective != Usage.DISPLAY
                || (pic.category() != DataCategory.ALPHANUMERIC
                    && pic.category() != DataCategory.ALPHABETIC)) {
              diagnostics.error(
                  item.span(),
                  "JUSTIFIED RIGHT on '"
                      + item.displayName()
                      + "' is only allowed on elementary alphabetic or alphanumeric items");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
          if (item.blankWhenZero()) {
            if (effective != Usage.DISPLAY
                || (pic.category() != DataCategory.NUMERIC
                    && pic.category() != DataCategory.NUMERIC_EDITED)) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' is only allowed on numeric or numeric-edited USAGE DISPLAY items");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (pic.normalizedMask() != null && pic.normalizedMask().indexOf('*') >= 0) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' cannot be combined with '*' check protection");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (pic.category() == DataCategory.NUMERIC && (pic.signed() || item.sign() != null)) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' cannot be combined with signed PIC or SIGN clause");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
            if (pic.category() == DataCategory.NUMERIC && pic.scalingPositions() != 0) {
              diagnostics.error(
                  item.span(),
                  "BLANK WHEN ZERO on '"
                      + item.displayName()
                      + "' cannot be combined with 'P' scaling");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
          if (pic.category() == DataCategory.NUMERIC
              && pic.totalDigits() > SemanticAnalyzer.MAX_NUMERIC_PIC_DIGITS) {
            diagnostics.error(
                pic.span(),
                "Numeric PIC '"
                    + pic.raw()
                    + "' exceeds maximum supported digits ("
                    + SemanticAnalyzer.MAX_NUMERIC_PIC_DIGITS
                    + ")");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (pic.category() != DataCategory.NUMERIC
              && pic.length() > SemanticAnalyzer.MAX_ALPHA_PIC_LENGTH) {
            diagnostics.error(
                pic.span(),
                "Alphanumeric/alphabetic PIC '"
                    + pic.raw()
                    + "' exceeds maximum supported length ("
                    + SemanticAnalyzer.MAX_ALPHA_PIC_LENGTH
                    + ")");
            markNodeInvalid(node, invalidSymbols);
            continue;
          }
          if (item.sign() != null) {
            if (effective != Usage.DISPLAY
                || pic.category() != DataCategory.NUMERIC
                || !pic.signed()) {
              diagnostics.error(
                  item.sign().span(),
                  "SIGN clause on '"
                      + item.displayName()
                      + "' requires a signed numeric USAGE DISPLAY item");
              markNodeInvalid(node, invalidSymbols);
              continue;
            }
          }
        }
      }
    }
  }

  static void markNodeInvalid(BuildNode node, Set<String> invalidSymbols) {
    node.valid = false;
    if (!node.ast.filler() && node.ast.name() != null) {
      invalidSymbols.add(NamingUtil.canonicalCobolKey(node.ast.name()));
    }
    recordInvalidIndexedBy(node.ast, invalidSymbols);
    for (DataItem cond : node.conditionItems) {
      if (cond.name() != null) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(cond.name()));
      }
    }
    for (BuildNode child : node.children) {
      markNodeInvalid(child, invalidSymbols);
    }
  }

  static void validateIndexNameCollisions(
      DataLayoutCalculator.LayoutResult layout, DiagnosticBag diagnostics) {
    Set<String> dataAndCondKeys = new HashSet<>();
    for (ResolvedDataItem item : layout.allItems()) {
      if (!item.isFiller()) {
        dataAndCondKeys.add(NamingUtil.canonicalCobolKey(item.ast().name()));
      }
    }
    for (ResolvedConditionName cond : layout.conditionNames()) {
      dataAndCondKeys.add(NamingUtil.canonicalCobolKey(cond.cobolName()));
    }
    for (ResolvedIndexName idx : layout.indexNames()) {
      String key = NamingUtil.canonicalCobolKey(idx.cobolName());
      if (dataAndCondKeys.contains(key)) {
        diagnostics.error(
            idx.span(),
            "Index name '"
                + idx.cobolName()
                + "' conflicts with an existing data or condition name");
      }
    }
  }

  static void validateAllInitialValues(
      List<ResolvedDataItem> items, Set<RecordBuffer> fdBuffers, DiagnosticBag diagnostics) {
    for (ResolvedDataItem item : items) {
      Literal init = item.ast().initialValue();
      if (init == null) {
        continue;
      }
      if (isFileSectionItem(item, fdBuffers)) {
        diagnostics.error(
            init.span(),
            "VALUE clause is not allowed on FILE SECTION data item '"
                + item.cobolName()
                + "' (only allowed on level 88 condition names)");
        continue;
      }
      if (item.isLinkage()) {
        diagnostics.warning(
            init.span(),
            "VALUE clause on LINKAGE SECTION item '"
                + item.cobolName()
                + "' is ignored (only allowed on level 88 condition names)");
        continue;
      }
      if (isInsideRedefines(item)) {
        diagnostics.error(
            init.span(),
            "VALUE clause is not allowed on REDEFINES item or subordinate '"
                + item.cobolName()
                + "'");
        continue;
      }
      boolean hasVariableDim =
          item.dimensions().stream().anyMatch(d -> d.isVariable() || d.hasVariableElementLength());
      if (item.isVariablyLocated() || hasVariableDim) {
        String kind =
            item.isVariablyLocated()
                ? "variably located item"
                : "OCCURS DEPENDING ON item/subordinate";
        diagnostics.warning(
            init.span(),
            "VALUE clause on "
                + kind
                + " '"
                + item.cobolName()
                + "' is a CBLang extension (disallowed in IBM Enterprise COBOL 6.4)");
      }
      if (item.isGroup()) {
        if (hasSubordinateValueOrOccursOrRedefines(item)) {
          diagnostics.error(
              init.span(),
              "Group item '"
                  + item.cobolName()
                  + "' with VALUE clause cannot contain subordinate VALUE, OCCURS, or REDEFINES");
          continue;
        }
        if (hasSubordinateNonDisplayOrJustified(item)) {
          diagnostics.error(
              init.span(),
              "Group item '"
                  + item.cobolName()
                  + "' with VALUE clause cannot contain subordinate non-DISPLAY or JUSTIFIED"
                  + " items");
          continue;
        }
      }
      validateInitialValue(item, init, diagnostics);
    }
  }

  private static boolean isFileSectionItem(ResolvedDataItem item, Set<RecordBuffer> fdBuffers) {
    return item.section() == DataSection.FILE
        || (item.recordBuffer() != null && fdBuffers.contains(item.recordBuffer()));
  }

  private static boolean isValidFileStatusItem(ResolvedDataItem item) {
    if (item.isAlphanumeric() && item.length() == 2) {
      return true;
    }
    return item.isNumeric()
        && !item.isGroup()
        && item.effectiveUsage() == Usage.DISPLAY
        && !item.signed()
        && item.integerDigits() == 2
        && item.fractionalDigits() == 0
        && item.scalingPositions() == 0;
  }

  FileTable buildFileTable(
      Map<String, FileControlEntry> selectsByKey,
      Map<String, FileDescription> fdsByKey,
      DataLayoutCalculator.LayoutResult layout,
      FileTable parentFiles,
      Set<String> usedJavaFieldNames,
      Set<String> reservedPackageRoots) {
    if (selectsByKey.isEmpty()) {
      return parentFiles != null ? new FileTable(List.of(), parentFiles) : FileTable.empty();
    }
    List<ResolvedFile> resolvedFiles = new ArrayList<>();
    for (Map.Entry<String, FileControlEntry> e : selectsByKey.entrySet()) {
      String key = e.getKey();
      FileControlEntry select = e.getValue();
      FdLayoutResult fdLayout = layout.fdLayouts().get(key);
      if (fdLayout == null) {
        sem.invalidFiles.add(key);
        continue;
      }
      FileDescription fd = fdsByKey.get(key);

      ResolvedAssign assign;
      if (select.assignIsLiteral()) {
        if (select.assignTarget().isBlank()) {
          sem.diagnostics.error(select.assignSpan(), "ASSIGN TO path literal must not be blank");
          sem.invalidFiles.add(key);
          sem.invalidFdBuffers.add(fdLayout.buffer());
          continue;
        }
        assign = new ResolvedAssign.LiteralPath(select.assignTarget());
      } else {
        SymbolTable.ResolutionResult res = sem.symbols.resolve(select.assignTarget(), List.of());
        switch (res) {
          case SymbolTable.ResolutionResult.NotFound ignored ->
              assign = new ResolvedAssign.DdName(select.assignTarget());
          case SymbolTable.ResolutionResult.Ambiguous ignored -> {
            sem.diagnostics.error(
                select.assignSpan(),
                "Ambiguous ASSIGN TO data item '" + select.assignTarget() + "'");
            sem.invalidFiles.add(key);
            sem.invalidFdBuffers.add(fdLayout.buffer());
            continue;
          }
          case SymbolTable.ResolutionResult.Found(ResolvedRef found) -> {
            if (found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
              if (isFileSectionItem(item, layout.fdBuffers())) {
                sem.diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '"
                        + item.cobolName()
                        + "' must be defined in WORKING-STORAGE, LOCAL-STORAGE, or LINKAGE"
                        + " SECTION, not FILE SECTION");
                sem.invalidFiles.add(key);
                sem.invalidFdBuffers.add(fdLayout.buffer());
                continue;
              }
              if (!item.isString()) {
                sem.diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '"
                        + item.cobolName()
                        + "' must be an alphanumeric or group item");
                sem.invalidFiles.add(key);
                sem.invalidFdBuffers.add(fdLayout.buffer());
                continue;
              }
              if (!item.dimensions().isEmpty()) {
                sem.diagnostics.error(
                    select.assignSpan(),
                    "ASSIGN TO data item '" + item.cobolName() + "' cannot be an OCCURS item");
                sem.invalidFiles.add(key);
                sem.invalidFdBuffers.add(fdLayout.buffer());
                continue;
              }
              assign = new ResolvedAssign.DynamicItem(item);
            } else {
              sem.diagnostics.error(
                  select.assignSpan(),
                  "ASSIGN TO '"
                      + select.assignTarget()
                      + "' cannot reference a condition name or index name");
              sem.invalidFiles.add(key);
              sem.invalidFdBuffers.add(fdLayout.buffer());
              continue;
            }
          }
        }
      }

      // Access mode vs organization validation.
      FileOrganization org = select.organization();
      FileAccessMode accessMode = select.accessMode();
      if ((org == FileOrganization.SEQUENTIAL || org == FileOrganization.LINE_SEQUENTIAL)
          && accessMode != FileAccessMode.SEQUENTIAL) {
        sem.diagnostics.error(
            select.span(),
            "ACCESS MODE "
                + accessMode.name()
                + " is not valid for "
                + org.name().replace('_', ' ')
                + " file '"
                + select.fileName()
                + "'; only SEQUENTIAL is allowed");
      }

      // FILE STATUS validation.
      ResolvedDataItem statusItem = null;
      if (select.fileStatus() != null) {
        IdentifierRef statusRef = select.fileStatus();
        if (statusRef.isSubscripted() || statusRef.refMod() != null) {
          sem.diagnostics.error(
              statusRef.span(),
              "FILE STATUS item '"
                  + statusRef.name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundStatus = sem.resolveRefInternal(statusRef, false);
          if (foundStatus instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (isFileSectionItem(item, layout.fdBuffers())) {
              sem.diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '"
                      + item.cobolName()
                      + "' must be defined in WORKING-STORAGE, LOCAL-STORAGE, or LINKAGE SECTION,"
                      + " not FILE SECTION");
            } else if (!item.dimensions().isEmpty()) {
              sem.diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '" + item.cobolName() + "' cannot be an OCCURS item");
            } else if (!isValidFileStatusItem(item)) {
              sem.diagnostics.error(
                  statusRef.span(),
                  "FILE STATUS item '"
                      + item.cobolName()
                      + "' must be a 2-character alphanumeric (PIC X(2)) or 2-digit unsigned"
                      + " DISPLAY numeric (PIC 9(2)) item");
            } else {
              statusItem = item;
            }
          } else if (foundStatus != null) {
            sem.diagnostics.error(
                statusRef.span(),
                "FILE STATUS item '"
                    + statusRef.name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      }

      // RELATIVE KEY validation.
      ResolvedDataItem relativeKeyItem = null;
      if (select.relativeKey() != null) {
        IdentifierRef relRef = select.relativeKey();
        if (org != FileOrganization.RELATIVE) {
          sem.diagnostics.error(
              relRef.span(),
              "RELATIVE KEY clause is only valid for ORGANIZATION IS RELATIVE files");
        } else if (relRef.isSubscripted() || relRef.refMod() != null) {
          sem.diagnostics.error(
              relRef.span(),
              "RELATIVE KEY item '"
                  + relRef.name()
                  + "' cannot be subscripted or reference-modified");
        } else {
          ResolvedRef foundRel = sem.resolveRefInternal(relRef, false);
          if (foundRel instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
            if (isFileSectionItem(item, layout.fdBuffers())) {
              sem.diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '"
                      + item.cobolName()
                      + "' must be defined in WORKING-STORAGE, LOCAL-STORAGE, or LINKAGE SECTION,"
                      + " not FILE SECTION");
            } else if (!item.dimensions().isEmpty()) {
              sem.diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '" + item.cobolName() + "' cannot be an OCCURS item");
            } else if (item.scalingPositions() != 0) {
              sem.diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '" + item.cobolName() + "' cannot use 'P' scaling");
            } else if (!item.isNumeric()
                || item.isFloatingPoint()
                || item.fractionalDigits() != 0
                || item.signed()) {
              sem.diagnostics.error(
                  relRef.span(),
                  "RELATIVE KEY item '"
                      + item.cobolName()
                      + "' must be an unsigned integer numeric item");
            } else {
              relativeKeyItem = item;
            }
          } else if (foundRel != null) {
            sem.diagnostics.error(
                relRef.span(),
                "RELATIVE KEY item '"
                    + relRef.name()
                    + "' must be a data item, not a condition or index name");
          }
        }
      } else if (org == FileOrganization.RELATIVE
          && (accessMode == FileAccessMode.RANDOM || accessMode == FileAccessMode.DYNAMIC)) {
        sem.diagnostics.error(
            select.span(),
            "RELATIVE KEY clause is required for ORGANIZATION IS RELATIVE file '"
                + select.fileName()
                + "' with ACCESS MODE "
                + accessMode.name());
      }

      int min01LenForKeys = fdLayout.buffer().byteLength();
      for (ResolvedDataItem rec : fdLayout.records()) {
        min01LenForKeys = Math.min(min01LenForKeys, minElementByteLength(rec));
      }

      // RECORD KEY validation.
      ResolvedFile.ResolvedFileKey primaryKey = null;
      Set<ResolvedDataItem> seenKeyItems = Collections.newSetFromMap(new IdentityHashMap<>());
      Set<KeySlice> seenKeySlices = new HashSet<>();
      Set<Integer> seenKeyOffsets = new HashSet<>();
      Set<String> seenKeyNames = new HashSet<>();
      if (select.recordKey() != null) {
        IdentifierRef recKeyRef = select.recordKey();
        if (org != FileOrganization.INDEXED) {
          sem.diagnostics.error(
              recKeyRef.span(),
              "RECORD KEY clause is only valid for ORGANIZATION IS INDEXED files");
        } else {
          primaryKey =
              validateIndexedKey(
                  recKeyRef,
                  "RECORD KEY",
                  false,
                  fdLayout.buffer(),
                  min01LenForKeys,
                  select.fileName());
          if (primaryKey != null) {
            seenKeyItems.add(primaryKey.item());
            seenKeySlices.add(new KeySlice(primaryKey.byteOffset(), primaryKey.byteLength()));
            seenKeyOffsets.add(primaryKey.byteOffset());
            seenKeyNames.add(primaryKey.canonicalName());
          }
        }
      } else if (org == FileOrganization.INDEXED) {
        sem.diagnostics.error(
            select.span(),
            "RECORD KEY clause is required for ORGANIZATION IS INDEXED file '"
                + select.fileName()
                + "'");
      }

      // ALTERNATE RECORD KEY validation.
      List<ResolvedFile.ResolvedFileKey> alternateKeys = new ArrayList<>();
      for (AlternateKeySpec altSpec : select.alternateKeys()) {
        if (org != FileOrganization.INDEXED) {
          sem.diagnostics.error(
              altSpec.span(),
              "ALTERNATE RECORD KEY clause is only valid for ORGANIZATION IS INDEXED files");
          continue;
        }
        ResolvedFile.ResolvedFileKey resolvedAlt =
            validateIndexedKey(
                altSpec.keyRef(),
                "ALTERNATE RECORD KEY",
                altSpec.withDuplicates(),
                fdLayout.buffer(),
                min01LenForKeys,
                select.fileName());
        if (resolvedAlt != null) {
          if (!seenKeyItems.add(resolvedAlt.item())) {
            sem.diagnostics.error(
                altSpec.span(),
                "Duplicate key '"
                    + resolvedAlt.item().cobolName()
                    + "' in SELECT for file '"
                    + select.fileName()
                    + "'");
          } else if (!seenKeySlices.add(
              new KeySlice(resolvedAlt.byteOffset(), resolvedAlt.byteLength()))) {
            sem.diagnostics.error(
                altSpec.span(),
                "Duplicate key slice (offset="
                    + resolvedAlt.byteOffset()
                    + ", length="
                    + resolvedAlt.byteLength()
                    + ") for ALTERNATE RECORD KEY '"
                    + resolvedAlt.item().cobolName()
                    + "' in SELECT for file '"
                    + select.fileName()
                    + "'");
          } else if (!seenKeyOffsets.add(resolvedAlt.byteOffset())) {
            sem.diagnostics.error(
                altSpec.span(),
                "ALTERNATE RECORD KEY '"
                    + resolvedAlt.item().cobolName()
                    + "' cannot share leftmost byte offset "
                    + resolvedAlt.byteOffset()
                    + " with another key in SELECT for file '"
                    + select.fileName()
                    + "'");
          } else {
            String keyName = resolvedAlt.canonicalName();
            if (!seenKeyNames.add(keyName)) {
              keyName = uniqueQualifiedKeyName(resolvedAlt.item(), seenKeyNames);
              seenKeyNames.add(keyName);
              resolvedAlt =
                  new ResolvedFile.ResolvedFileKey(
                      resolvedAlt.item(),
                      keyName,
                      resolvedAlt.byteOffset(),
                      resolvedAlt.byteLength(),
                      resolvedAlt.withDuplicates());
            }
            alternateKeys.add(resolvedAlt);
          }
        }
      }

      // RECORD IS VARYING validation.
      int minRecordLength = 0;
      int maxRecordLength = 0;
      ResolvedDataItem varyingDependingOn = null;
      if (fd != null && fd.recordVarying() != null) {
        RecordVaryingClause varying = fd.recordVarying();
        if (org != FileOrganization.SEQUENTIAL && org != FileOrganization.INDEXED) {
          sem.diagnostics.error(
              varying.span(),
              "RECORD IS VARYING is only supported for ORGANIZATION IS SEQUENTIAL or INDEXED"
                  + " files");
        } else {
          int recordLen = fdLayout.buffer().byteLength();
          int maxLen = varying.maxLength() != null ? varying.maxLength() : recordLen;
          int minLen = maxLen;
          if (varying.minLength() != null) {
            minLen = varying.minLength();
          } else {
            for (ResolvedDataItem rec : fdLayout.records()) {
              minLen = Math.min(minLen, rec.byteLength() - unusedOdoByteLength(rec));
            }
          }
          int maxKeyEnd = 0;
          if (org == FileOrganization.INDEXED) {
            if (primaryKey != null) {
              maxKeyEnd = Math.max(maxKeyEnd, primaryKey.byteOffset() + primaryKey.byteLength());
            }
            for (ResolvedFile.ResolvedFileKey altKey : alternateKeys) {
              maxKeyEnd = Math.max(maxKeyEnd, altKey.byteOffset() + altKey.byteLength());
            }
          }
          boolean boundsValid = false;
          if (minLen < 0 || maxLen <= 0 || minLen > maxLen || maxLen > recordLen) {
            sem.diagnostics.error(
                varying.span(),
                "Invalid RECORD IS VARYING bounds (min="
                    + minLen
                    + ", max="
                    + maxLen
                    + ") for FD '"
                    + select.fileName()
                    + "' with record length "
                    + recordLen);
          } else if (org == FileOrganization.INDEXED && maxKeyEnd > 0 && minLen < maxKeyEnd) {
            sem.diagnostics.error(
                varying.span(),
                "RECORD IS VARYING minimum length ("
                    + minLen
                    + ") for INDEXED file '"
                    + select.fileName()
                    + "' must be at least "
                    + maxKeyEnd
                    + " to cover all declared keys");
          } else {
            minRecordLength = minLen;
            maxRecordLength = maxLen;
            boundsValid = true;
          }
          if (varying.dependingOn() != null) {
            IdentifierRef depRef = varying.dependingOn();
            if (depRef.isSubscripted() || depRef.refMod() != null) {
              sem.diagnostics.error(
                  depRef.span(),
                  "RECORD VARYING DEPENDING ON item '"
                      + depRef.name()
                      + "' cannot be subscripted or reference-modified");
            } else {
              ResolvedRef foundDep = sem.resolveRefInternal(depRef, false);
              if (foundDep instanceof ResolvedRef.DataItemRef(ResolvedDataItem item)) {
                if (item == SymbolTable.RETURN_CODE_ITEM) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item cannot be special register RETURN-CODE");
                } else if (isFileSectionItem(item, layout.fdBuffers())) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' must be defined in WORKING-STORAGE, LOCAL-STORAGE, or LINKAGE"
                          + " SECTION, not FILE SECTION");
                } else if (!item.dimensions().isEmpty()) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' cannot be an OCCURS item");
                } else if (item.scalingPositions() != 0) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' cannot use 'P' scaling");
                } else if (!item.isNumeric()
                    || item.isFloatingPoint()
                    || item.fractionalDigits() != 0) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' must be an integer numeric item");
                } else if (boundsValid && !canHoldRecordLength(item, maxLen)) {
                  sem.diagnostics.error(
                      depRef.span(),
                      "RECORD VARYING DEPENDING ON item '"
                          + item.cobolName()
                          + "' cannot hold maximum record length "
                          + maxLen);
                } else {
                  varyingDependingOn = item;
                }
              } else if (foundDep != null) {
                sem.diagnostics.error(
                    depRef.span(),
                    "RECORD VARYING DEPENDING ON item '"
                        + depRef.name()
                        + "' must be a data item, not a condition or index name");
              }
            }
          } else if (boundsValid) {
            for (ResolvedDataItem rec : fdLayout.records()) {
              int recLen = rec.byteLength();
              if (recLen < minLen || recLen > maxLen) {
                sem.diagnostics.error(
                    rec.ast().span(),
                    "Level 01 record '"
                        + rec.cobolName()
                        + "' length ("
                        + recLen
                        + ") falls outside RECORD IS VARYING bounds ["
                        + minLen
                        + ", "
                        + maxLen
                        + "] for FD '"
                        + select.fileName()
                        + "'");
              }
            }
          }
        }
      }

      int fileIdx = resolvedFiles.size();
      String javaFieldName = "_cblFile" + fileIdx;
      while (usedJavaFieldNames.contains(javaFieldName)
          || reservedPackageRoots.contains(javaFieldName)) {
        fileIdx++;
        javaFieldName = "_cblFile" + fileIdx;
      }
      usedJavaFieldNames.add(javaFieldName);
      resolvedFiles.add(
          new ResolvedFile(
              select.fileName(),
              javaFieldName,
              org,
              accessMode,
              select.optional(),
              assign,
              fdLayout.buffer(),
              fdLayout.records(),
              statusItem,
              relativeKeyItem,
              primaryKey,
              alternateKeys,
              minRecordLength,
              maxRecordLength,
              varyingDependingOn,
              fd != null && fd.global(),
              select.span()));
    }
    if (resolvedFiles.isEmpty()) {
      return parentFiles != null ? new FileTable(List.of(), parentFiles) : FileTable.empty();
    }
    return new FileTable(resolvedFiles, parentFiles);
  }

  static void propagateGlobalFlags(
      List<ResolvedDataItem> rootItems,
      Map<String, FileDescription> fdsByKey,
      DataLayoutCalculator.LayoutResult layout) {
    for (ResolvedDataItem root : rootItems) {
      if (root.section() == DataSection.WORKING_STORAGE
          && root.ast().level() == 1
          && root.ast().global()
          && root.redefinesTarget() == null) {
        markSubtreeGlobal(root);
      }
    }
    for (Map.Entry<String, FdLayoutResult> entry : layout.fdLayouts().entrySet()) {
      FileDescription fd = fdsByKey.get(entry.getKey());
      if (fd != null && fd.global()) {
        for (ResolvedDataItem rec : entry.getValue().records()) {
          markSubtreeGlobal(rec);
        }
      }
    }
  }

  private static void markSubtreeGlobal(ResolvedDataItem item) {
    item.setGlobal(true);
    for (ResolvedDataItem child : item.children()) {
      markSubtreeGlobal(child);
    }
  }

  private static boolean isGlobalAncestorGroup(IdentifierRef ref, SymbolTable parentSymbols) {
    if (parentSymbols == null) {
      return false;
    }
    SymbolTable.ResolutionResult res =
        parentSymbols.resolveGlobalOnly(ref.name(), ref.qualifiers());
    return res
            instanceof
            SymbolTable.ResolutionResult.Found(ResolvedRef.DataItemRef(ResolvedDataItem item))
        && item.isGroup();
  }

  private static int unusedOdoByteLength(ResolvedDataItem item) {
    return Math.max(0, item.byteLength() - minElementByteLength(item));
  }

  private static int minElementByteLength(ResolvedDataItem item) {
    if (!item.isGroup()) {
      return item.byteLength();
    }
    int total = 0;
    int clusterMin = 0;
    boolean hasBase = false;
    for (ResolvedDataItem child : item.children()) {
      if (child.isRedefines()) {
        // REDEFINES targets cannot contain ODOs; preserve the widest fixed overlay in the cluster.
        clusterMin = Math.max(clusterMin, minTotalByteLength(child));
      } else {
        if (hasBase) {
          total += clusterMin;
        }
        clusterMin = minTotalByteLength(child);
        hasBase = true;
      }
    }
    return hasBase ? total + clusterMin : 0;
  }

  private static int minTotalByteLength(ResolvedDataItem item) {
    int elemMin = minElementByteLength(item);
    OccursDimension dim = item.ownDimension();
    return dim != null ? elemMin * dim.minTimes() : elemMin;
  }

  static boolean canHoldRecordLength(ResolvedDataItem item, long maxLength) {
    if (item.isComp5()) {
      int valueBits = Byte.SIZE * item.comp5ByteWidth() - (item.signed() ? 1 : 0);
      return Long.SIZE - Long.numberOfLeadingZeros(maxLength) <= valueBits;
    }
    return Long.toString(maxLength).length() <= item.integerDigits();
  }

  private ResolvedFile.ResolvedFileKey validateIndexedKey(
      IdentifierRef keyRef,
      String clauseName,
      boolean withDuplicates,
      RecordBuffer fdBuffer,
      int min01Len,
      String fileName) {
    if (keyRef.isSubscripted() || keyRef.refMod() != null) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName + " item '" + keyRef.name() + "' cannot be subscripted or reference-modified");
      return null;
    }
    ResolvedRef found = sem.resolveRefInternal(keyRef, false);
    if (!(found instanceof ResolvedRef.DataItemRef(ResolvedDataItem item))) {
      if (found != null) {
        sem.diagnostics.error(
            keyRef.span(),
            clauseName
                + " item '"
                + keyRef.name()
                + "' must be a data item, not a condition or index name");
      }
      return null;
    }
    if (item.recordBuffer() != fdBuffer) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' must be defined within FD '"
              + fileName
              + "'");
      return null;
    }
    if (!item.dimensions().isEmpty()) {
      sem.diagnostics.error(
          keyRef.span(), clauseName + " item '" + item.cobolName() + "' cannot be an OCCURS item");
      return null;
    }
    if (item.isVariablyLocated()) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' cannot be variably located (following an OCCURS DEPENDING ON item)");
      return null;
    }
    if (item.isGroup() && containsOdoDescendant(item)) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName
              + " group item '"
              + item.cobolName()
              + "' cannot contain an OCCURS DEPENDING ON item");
      return null;
    }
    if (item.isObjectRef() || item.isUsageIndex()) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' cannot be USAGE OBJECT REFERENCE or USAGE INDEX");
      return null;
    }
    if (item.isGroup() && containsUsageIndexDescendant(item)) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName + " group item '" + item.cobolName() + "' cannot contain a USAGE INDEX item");
      return null;
    }
    if (item.byteLength() <= 0 || item.byteOffset() + item.byteLength() > fdBuffer.byteLength()) {
      sem.diagnostics.error(
          keyRef.span(), clauseName + " item '" + item.cobolName() + "' exceeds FD record bounds");
      return null;
    }
    if (item.byteOffset() + item.byteLength() > min01Len) {
      sem.diagnostics.error(
          keyRef.span(),
          clauseName
              + " item '"
              + item.cobolName()
              + "' extends beyond shortest 01 record length ("
              + min01Len
              + ") in FD '"
              + fileName
              + "'");
      return null;
    }
    return new ResolvedFile.ResolvedFileKey(
        item,
        NamingUtil.canonicalCobolKey(item.cobolName()),
        item.byteOffset(),
        item.byteLength(),
        withDuplicates);
  }

  private static boolean containsOdoDescendant(ResolvedDataItem item) {
    for (ResolvedDataItem child : item.children()) {
      if ((child.ast().occurs() != null && child.ast().occurs().isVariable())
          || containsOdoDescendant(child)) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsOccursDescendant(ResolvedDataItem item) {
    for (ResolvedDataItem child : item.children()) {
      if (child.ast().occurs() != null || containsOccursDescendant(child)) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsUsageIndexDescendant(ResolvedDataItem item) {
    for (ResolvedDataItem child : item.children()) {
      if (child.isUsageIndex() || containsUsageIndexDescendant(child)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isInsideRedefines(ResolvedDataItem item) {
    ResolvedDataItem curr = item;
    while (curr != null) {
      if (curr.isRedefines()) {
        return true;
      }
      curr = curr.parent();
    }
    return false;
  }

  private static String uniqueQualifiedKeyName(ResolvedDataItem item, Set<String> usedNames) {
    StringBuilder sb = new StringBuilder(NamingUtil.canonicalCobolKey(item.cobolName()));
    for (ResolvedDataItem p = item.parent(); p != null; p = p.parent()) {
      if (!p.isFiller() && p.ast().name() != null) {
        sb.append(" OF ").append(NamingUtil.canonicalCobolKey(p.ast().name()));
        if (!usedNames.contains(sb.toString())) {
          return sb.toString();
        }
      }
    }
    String base = sb.toString();
    String candidate = base + "@" + item.byteOffset();
    int suffix = 2;
    while (usedNames.contains(candidate)) {
      candidate = base + "@" + item.byteOffset() + "#" + suffix++;
    }
    return candidate;
  }

  private static boolean hasSubordinateValueOrOccursOrRedefines(ResolvedDataItem group) {
    for (ResolvedDataItem child : group.children()) {
      if (child.ast().initialValue() != null
          || child.ast().occurs() != null
          || child.isRedefines()
          || hasSubordinateValueOrOccursOrRedefines(child)) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasSubordinateNonDisplayOrJustified(ResolvedDataItem group) {
    for (ResolvedDataItem child : group.children()) {
      if (child.isGroup()) {
        if (hasSubordinateNonDisplayOrJustified(child)) {
          return true;
        }
      } else if (child.effectiveUsage() != Usage.DISPLAY || child.ast().justifiedRight()) {
        return true;
      }
    }
    return false;
  }

  static void validateAllConditionValues(
      List<ResolvedConditionName> conditionNames, DiagnosticBag diagnostics) {
    validateAllConditionValues(conditionNames, null, diagnostics);
  }

  static void validateAllConditionValues(
      List<ResolvedConditionName> conditionNames,
      Alphabet collatingAlphabet,
      DiagnosticBag diagnostics) {
    for (ResolvedConditionName cond : conditionNames) {
      if (cond.parent().isObjectRef() || cond.parent().isUsageIndex()) {
        diagnostics.error(
            cond.ast().span(),
            "Level 88 condition name '"
                + cond.cobolName()
                + "' is not allowed on "
                + SemanticAnalyzer.formatUsage(cond.parent().effectiveUsage())
                + " data item '"
                + cond.parent().cobolName()
                + "'");
        continue;
      }
      for (ConditionValue cv : cond.values()) {
        int errorsBefore = diagnostics.errors().size();
        validateConditionValue(cond, cv.low(), diagnostics);
        if (cv.isRange()) {
          validateConditionValue(cond, cv.high(), diagnostics);
          boolean rangeLiteralsValid = diagnostics.errors().size() == errorsBefore;
          if (cond.parent().isNumericEdited()
              && isValidNumericEditedLiteral(cv.low())
              && isValidNumericEditedLiteral(cv.high())
              && isNumericEditedNumericLiteral(cv.low())
                  != isNumericEditedNumericLiteral(cv.high())) {
            diagnostics.error(
                cv.low().span(),
                "Level 88 THRU range on numeric-edited item '"
                    + cond.parent().cobolName()
                    + "' cannot mix numeric and alphanumeric literals");
            rangeLiteralsValid = false;
          }
          if (rangeLiteralsValid
              && isInvertedConditionRange(cond.parent(), cv.low(), cv.high(), collatingAlphabet)) {
            diagnostics.error(
                cv.low().span(),
                "Level 88 THRU range low value must not exceed high value on '"
                    + cond.parent().cobolName()
                    + "'");
          }
        }
      }
    }
  }

  private static void validateConditionValue(
      ResolvedConditionName cond, Literal lit, DiagnosticBag diagnostics) {
    int errorsBefore = diagnostics.errors().size();
    validateInitialValue(cond.parent(), lit, diagnostics);
    if (diagnostics.errors().size() == errorsBefore) {
      validateConditionValueCapacity(cond, lit, diagnostics);
    }
  }

  private static void validateConditionValueCapacity(
      ResolvedConditionName cond, Literal lit, DiagnosticBag diagnostics) {
    ResolvedDataItem parent = cond.parent();
    if (parent.isNumeric()) {
      if (parent.isFloatingPoint() || !(lit instanceof NumericLiteral num)) {
        return;
      }
      BigDecimal val = num.value();
      if (val.signum() == 0) {
        return;
      }
      BigDecimal norm = val.stripTrailingZeros();
      if (parent.isComp5()) {
        int fracDigits = parent.fractionalDigits();
        if (norm.scale() > fracDigits) {
          diagnostics.error(
              num.span(),
              "Level 88 condition '"
                  + cond.cobolName()
                  + "' value "
                  + num.raw()
                  + " exceeds fractional precision of '"
                  + parent.cobolName()
                  + "'");
          return;
        }
        BigInteger unscaled = norm.scaleByPowerOfTen(fracDigits).toBigIntegerExact();
        int bytes = parent.comp5ByteWidth();
        BigInteger min =
            parent.signed()
                ? switch (bytes) {
                  case 2 -> BigInteger.valueOf(Short.MIN_VALUE);
                  case 4 -> BigInteger.valueOf(Integer.MIN_VALUE);
                  default -> BigInteger.valueOf(Long.MIN_VALUE);
                }
                : BigInteger.ZERO;
        BigInteger max =
            parent.signed()
                ? switch (bytes) {
                  case 2 -> BigInteger.valueOf(Short.MAX_VALUE);
                  case 4 -> BigInteger.valueOf(Integer.MAX_VALUE);
                  default -> BigInteger.valueOf(Long.MAX_VALUE);
                }
                : switch (bytes) {
                  case 2 -> BigInteger.valueOf(0xFFFFL);
                  case 4 -> BigInteger.valueOf(0xFFFFFFFFL);
                  default -> BigInteger.valueOf(Long.MAX_VALUE);
                };
        if (unscaled.compareTo(min) < 0 || unscaled.compareTo(max) > 0) {
          diagnostics.error(
              num.span(),
              "Level 88 condition '"
                  + cond.cobolName()
                  + "' value "
                  + num.raw()
                  + " exceeds capacity of '"
                  + parent.cobolName()
                  + "'");
        }
        return;
      }
      int pScale = parent.scalingPositions();
      int maxScale = pScale > 0 ? -pScale : parent.fractionalDigits();
      if (norm.scale() > maxScale) {
        diagnostics.error(
            num.span(),
            "Level 88 condition '"
                + cond.cobolName()
                + "' value "
                + num.raw()
                + " cannot be represented without truncation in '"
                + parent.cobolName()
                + "'");
        return;
      }
      long valIntDigits = (long) norm.precision() - norm.scale();
      long maxIntDigits = pScale < 0 ? pScale : parent.integerDigits();
      if (valIntDigits > maxIntDigits) {
        diagnostics.error(
            num.span(),
            "Level 88 condition '"
                + cond.cobolName()
                + "' value "
                + num.raw()
                + " exceeds capacity of '"
                + parent.cobolName()
                + "'");
      }
      return;
    }
    if (parent.isNumericEdited()) {
      return;
    }
    if (lit instanceof StringLiteral str && !parent.isJustifiedRight()) {
      int width = parent.isGroup() ? parent.byteLength() : parent.length();
      if (width > 0 && str.value().length() > width) {
        diagnostics.error(
            str.span(),
            "Level 88 condition '"
                + cond.cobolName()
                + "' value exceeds length "
                + width
                + " of '"
                + parent.cobolName()
                + "'");
      }
    }
  }

  private static boolean isInvertedConditionRange(
      ResolvedDataItem parent, Literal low, Literal high, Alphabet collatingAlphabet) {
    if (parent.isNumeric()
        || (parent.isNumericEdited()
            && isNumericEditedNumericLiteral(low)
            && isNumericEditedNumericLiteral(high))) {
      BigDecimal lowNum = numericLiteralValue(low);
      BigDecimal highNum = numericLiteralValue(high);
      return lowNum != null && highNum != null && lowNum.compareTo(highNum) > 0;
    }
    int baseWidth = Math.max(1, parent.isGroup() ? parent.byteLength() : parent.length());
    boolean justifiedRight = !parent.isGroup() && parent.isJustifiedRight();
    String lowStr = stringLiteralValue(low, baseWidth, justifiedRight);
    String highStr = stringLiteralValue(high, baseWidth, justifiedRight);
    if (lowStr == null || highStr == null) {
      return false;
    }
    if (collatingAlphabet == null) {
      // Build-once semantics: only reject when inverted under every built-in runtime encoding.
      return isInvertedWithCollation(
              low, high, baseWidth, justifiedRight, CblCollation.nativeFor(CblEncoding.ASCII))
          && isInvertedWithCollation(
              low, high, baseWidth, justifiedRight, CblCollation.nativeFor(CblEncoding.IBM_037))
          && isInvertedWithCollation(
              low, high, baseWidth, justifiedRight, CblCollation.nativeFor(CblEncoding.IBM_1047));
    }
    return switch (collatingAlphabet.kind()) {
      case NATIVE ->
          isInvertedWithCollation(
                  low, high, baseWidth, justifiedRight, CblCollation.nativeFor(CblEncoding.ASCII))
              && isInvertedWithCollation(
                  low, high, baseWidth, justifiedRight, CblCollation.nativeFor(CblEncoding.IBM_037))
              && isInvertedWithCollation(
                  low,
                  high,
                  baseWidth,
                  justifiedRight,
                  CblCollation.nativeFor(CblEncoding.IBM_1047));
      case STANDARD_1 -> CblCollation.standard1().compare(lowStr, highStr) > 0;
      case STANDARD_2 -> CblCollation.standard2().compare(lowStr, highStr) > 0;
      case EBCDIC ->
          isInvertedWithCollation(low, high, baseWidth, justifiedRight, CblCollation.ebcdic());
      case CUSTOM -> {
        int validEncodings = 0;
        for (CblEncoding enc :
            new CblEncoding[] {CblEncoding.ASCII, CblEncoding.IBM_037, CblEncoding.IBM_1047}) {
          CblCollation col;
          try {
            col = buildCollation(collatingAlphabet, enc);
          } catch (IllegalArgumentException ignored) {
            // Invalid custom alphabet diagnostics are reported in
            // SemanticAnalyzer.validateCustomAlphabet; check remaining valid encodings.
            continue;
          }
          validEncodings++;
          if (!isInvertedWithCollation(low, high, baseWidth, justifiedRight, col)) {
            yield false;
          }
        }
        yield validEncodings > 0;
      }
    };
  }

  private static boolean isInvertedWithCollation(
      Literal low, Literal high, int baseWidth, boolean justifiedRight, CblCollation collation) {
    String lowStr =
        low instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.HIGH_VALUE
            ? collation.highValueString(baseWidth)
            : (low instanceof FigurativeLiteral fig2 && fig2.kind() == FigurativeKind.LOW_VALUE
                ? collation.lowValueString(baseWidth)
                : stringLiteralValue(low, baseWidth, justifiedRight));
    String highStr =
        high instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.HIGH_VALUE
            ? collation.highValueString(baseWidth)
            : (high instanceof FigurativeLiteral fig2 && fig2.kind() == FigurativeKind.LOW_VALUE
                ? collation.lowValueString(baseWidth)
                : stringLiteralValue(high, baseWidth, justifiedRight));
    return lowStr != null && highStr != null && collation.compare(lowStr, highStr) > 0;
  }

  static CblCollation buildCollation(Alphabet alpha, CblEncoding encoding) {
    List<CblCollation.Entry> entries = new ArrayList<>();
    for (AlphabetEntry entry : alpha.entries()) {
      if (entry instanceof AlphabetEntry.LiteralItem lit) {
        appendCollationLiteral(lit, entries);
      } else if (entry instanceof AlphabetEntry.RangeItem range) {
        if (range.start().numericOrdinal()) {
          entries.add(
              new CblCollation.OrdinalRange(
                  Integer.parseInt(range.start().value()), Integer.parseInt(range.end().value())));
        } else {
          String startVal = range.start().value();
          String endVal = range.end().value();
          if (startVal.length() != 1 || endVal.length() != 1) {
            throw new IllegalArgumentException(
                "ALPHABET THRU range endpoints must be single-character literals");
          }
          entries.add(new CblCollation.CharRange(startVal.charAt(0), endVal.charAt(0)));
        }
      } else if (entry instanceof AlphabetEntry.AlsoItem also) {
        List<CblCollation.Entry> members = new ArrayList<>();
        for (AlphabetEntry.LiteralItem m : also.items()) {
          appendCollationLiteral(m, members);
        }
        entries.add(new CblCollation.Also(members));
      }
    }
    return CblCollation.custom(encoding, entries);
  }

  private static void appendCollationLiteral(
      AlphabetEntry.LiteralItem lit, List<CblCollation.Entry> out) {
    if (lit.numericOrdinal()) {
      out.add(new CblCollation.SingleOrdinal(Integer.parseInt(lit.value())));
      return;
    }
    String val = lit.value();
    for (int i = 0; i < val.length(); i++) {
      out.add(new CblCollation.SingleChar(val.charAt(i)));
    }
  }

  private static BigDecimal numericLiteralValue(Literal lit) {
    if (lit instanceof NumericLiteral num) {
      return num.value();
    }
    if (lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO) {
      return BigDecimal.ZERO;
    }
    return null;
  }

  private static String stringLiteralValue(Literal lit, int width, boolean justifiedRight) {
    if (lit instanceof StringLiteral str) {
      String val = str.value();
      if (justifiedRight) {
        if (val.length() > width) {
          return val.substring(val.length() - width);
        }
        return " ".repeat(width - val.length()) + val;
      }
      return val;
    }
    if (lit instanceof FigurativeLiteral fig) {
      return switch (fig.kind()) {
        case SPACE -> " ".repeat(width);
        case ZERO -> "0".repeat(width);
        case HIGH_VALUE -> "\u00FF".repeat(width);
        case LOW_VALUE -> "\u0000".repeat(width);
        case QUOTE -> "\"".repeat(width);
        case ALL -> {
          String pattern = fig.allLiteral();
          if (pattern == null || pattern.isEmpty()) {
            yield "";
          }
          StringBuilder sb = new StringBuilder(width);
          while (sb.length() < width) {
            sb.append(pattern);
          }
          yield sb.substring(0, width);
        }
        case NULL -> null;
      };
    }
    return null;
  }

  private static boolean isValidNumericEditedLiteral(Literal lit) {
    return lit instanceof NumericLiteral
        || lit instanceof StringLiteral
        || (lit instanceof FigurativeLiteral fig
            && (fig.kind() == FigurativeKind.ZERO || fig.kind() == FigurativeKind.SPACE));
  }

  private static boolean isNumericEditedNumericLiteral(Literal lit) {
    return lit instanceof NumericLiteral
        || (lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO);
  }

  void resolveOdoDimensions(List<ResolvedDataItem> allItems) {
    Set<ResolvedDataItem> localItems = Collections.newSetFromMap(new IdentityHashMap<>());
    localItems.addAll(allItems);
    for (ResolvedDataItem item : allItems) {
      if (item.ast().occurs() == null || !item.ast().occurs().isVariable()) {
        continue;
      }
      OccursDimension dim = item.dimensions().getLast();
      IdentifierRef depRef = dim.dependingOnRef();
      if (depRef.isSubscripted()) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '" + depRef.name() + "' cannot be subscripted");
        continue;
      }
      ResolvedRef resolved = sem.resolveRefInternal(depRef, false);
      if (resolved == null) {
        continue;
      }
      if (!(resolved instanceof ResolvedRef.DataItemRef(ResolvedDataItem depItem))) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '" + depRef.name() + "' must be a data item");
        continue;
      }
      if (depItem == SymbolTable.RETURN_CODE_ITEM) {
        sem.diagnostics.error(
            depRef.span(), "OCCURS DEPENDING ON object cannot be special register RETURN-CODE");
        continue;
      }
      if (!localItems.contains(depItem)) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' must be declared in the same DATA DIVISION as '"
                + item.cobolName()
                + "'");
        continue;
      }
      if (item.isGlobal() && !depItem.isGlobal()) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' must be GLOBAL when referenced by GLOBAL item '"
                + item.cobolName()
                + "'");
        continue;
      }
      if (!depItem.isNumeric()
          || depItem.isFloatingPoint()
          || depItem.fractionalDigits() != 0
          || depItem.scalingPositions() != 0) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' must be an unscaled integer numeric data item");
        continue;
      }
      if (!depItem.dimensions().isEmpty()) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' cannot be subordinate to an OCCURS clause");
        continue;
      }
      if (isAncestorOrSelf(item, depItem)) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' cannot be subordinate to the OCCURS item '"
                + item.cobolName()
                + "'");
        continue;
      }
      if (depItem.isVariablyLocated()) {
        sem.diagnostics.error(
            depRef.span(),
            "OCCURS DEPENDING ON object '"
                + depItem.cobolName()
                + "' cannot be variably located (following an OCCURS DEPENDING ON item)");
        continue;
      }
      if (depItem.recordBuffer() != null && depItem.recordBuffer() == item.recordBuffer()) {
        ResolvedDataItem outermost = item;
        for (ResolvedDataItem curr = item.parent(); curr != null; curr = curr.parent()) {
          if (curr.ownDimension() != null) {
            outermost = curr;
          }
        }
        int minStartOffset = minStartByteOffset(outermost);
        long maxEndOffset = (long) outermost.byteOffset() + outermost.totalLengthExpr().maxBytes();
        int depStart = depItem.byteOffset();
        long depEnd = (long) depStart + depItem.byteLength();
        if (depStart < maxEndOffset && depEnd > minStartOffset) {
          sem.diagnostics.error(
              depRef.span(),
              "OCCURS DEPENDING ON object '"
                  + depItem.cobolName()
                  + "' cannot overlap storage of OCCURS item '"
                  + item.cobolName()
                  + "'");
          continue;
        }
      }
      dim.setDependingOnItem(depItem);
    }
  }

  private static int minStartByteOffset(ResolvedDataItem item) {
    int minOffset = 0;
    for (ResolvedDataItem curr = item; curr != null; curr = curr.parent()) {
      minOffset += minLengthBytes(curr.relativeOffsetExpr());
    }
    return minOffset;
  }

  private static int minLengthBytes(LengthExpr expr) {
    return switch (expr) {
      case LengthExpr.Constant(int bytes) -> bytes;
      case LengthExpr.Add(LengthExpr left, LengthExpr right) ->
          minLengthBytes(left) + minLengthBytes(right);
      case LengthExpr.Max(LengthExpr left, LengthExpr right) ->
          Math.max(minLengthBytes(left), minLengthBytes(right));
      case LengthExpr.Occurs(OccursDimension dim, LengthExpr elem) ->
          dim.minTimes() * minLengthBytes(elem);
    };
  }

  void resolveOccursKeys(List<ResolvedDataItem> allItems) {
    for (ResolvedDataItem item : allItems) {
      if (item.ast().occurs() == null || item.ast().occurs().keys().isEmpty()) {
        continue;
      }
      OccursDimension dim = item.dimensions().getLast();
      List<OccursDimension.ResolvedOccursKey> resolvedKeys = new ArrayList<>();
      Set<ResolvedDataItem> seenKeys = Collections.newSetFromMap(new IdentityHashMap<>());
      for (OccursKey keySpec : item.ast().occurs().keys()) {
        for (String keyName : keySpec.keyNames()) {
          List<ResolvedDataItem> matches = new ArrayList<>();
          collectOccursKeyMatches(item, NamingUtil.canonicalCobolKey(keyName), matches);
          if (matches.isEmpty()) {
            sem.diagnostics.error(
                keySpec.span(),
                "OCCURS KEY '"
                    + keyName
                    + "' must be the table item '"
                    + item.cobolName()
                    + "' or a subordinate item");
            continue;
          }
          List<ResolvedDataItem> directMatches =
              matches.stream()
                  .filter(m -> m.dimensions().size() == item.dimensions().size())
                  .toList();
          List<ResolvedDataItem> effectiveMatches =
              directMatches.isEmpty() ? matches : directMatches;
          if (effectiveMatches.size() > 1) {
            sem.diagnostics.error(
                keySpec.span(),
                "OCCURS KEY '"
                    + keyName
                    + "' is ambiguous within table '"
                    + item.cobolName()
                    + "'");
            continue;
          }
          ResolvedDataItem found = effectiveMatches.getFirst();
          if (found.dimensions().size() > item.dimensions().size()) {
            sem.diagnostics.error(
                keySpec.span(),
                "OCCURS KEY '"
                    + keyName
                    + "' cannot be subordinate to a nested OCCURS within table '"
                    + item.cobolName()
                    + "'");
            continue;
          }
          if (found.isGroup() && containsOccursDescendant(found)) {
            sem.diagnostics.error(
                keySpec.span(),
                "OCCURS KEY '"
                    + found.cobolName()
                    + "' cannot contain a subordinate OCCURS clause");
            continue;
          }
          if (found.isObjectRef()) {
            sem.diagnostics.error(
                keySpec.span(),
                "OBJECT REFERENCE item '"
                    + found.cobolName()
                    + "' cannot be used as an OCCURS KEY");
            continue;
          }
          if (found.isUsageIndex()) {
            sem.diagnostics.error(
                keySpec.span(),
                "USAGE INDEX item '" + found.cobolName() + "' cannot be used as an OCCURS KEY");
            continue;
          }
          if (found.isGroup() && containsUsageIndexDescendant(found)) {
            sem.diagnostics.error(
                keySpec.span(),
                "OCCURS KEY group item '"
                    + found.cobolName()
                    + "' cannot contain a USAGE INDEX item");
            continue;
          }
          if (!seenKeys.add(found)) {
            sem.diagnostics.error(
                keySpec.span(),
                "Duplicate OCCURS KEY '"
                    + found.cobolName()
                    + "' in table '"
                    + item.cobolName()
                    + "'");
            continue;
          }
          resolvedKeys.add(new OccursDimension.ResolvedOccursKey(keySpec.ascending(), found));
        }
      }
      dim.setKeys(resolvedKeys);
    }
  }

  private static void collectOccursKeyMatches(
      ResolvedDataItem tableItem, String key, List<ResolvedDataItem> out) {
    if (!tableItem.isFiller()
        && tableItem.ast().name() != null
        && NamingUtil.canonicalCobolKey(tableItem.ast().name()).equals(key)) {
      out.add(tableItem);
    }
    collectSubordinatesByKey(tableItem, key, out);
  }

  private static void collectSubordinatesByKey(
      ResolvedDataItem parent, String key, List<ResolvedDataItem> out) {
    for (ResolvedDataItem child : parent.children()) {
      if (!child.isFiller()
          && child.ast().name() != null
          && NamingUtil.canonicalCobolKey(child.ast().name()).equals(key)) {
        out.add(child);
      }
      if (child.isGroup()) {
        collectSubordinatesByKey(child, key, out);
      }
    }
  }

  static boolean isAncestorOrSelf(ResolvedDataItem ancestor, ResolvedDataItem node) {
    ResolvedDataItem curr = node;
    while (curr != null) {
      if (curr == ancestor) {
        return true;
      }
      curr = curr.parent();
    }
    return false;
  }

  private static void validateInitialValue(
      ResolvedDataItem resolved, Literal initialValue, DiagnosticBag diagnostics) {
    if (resolved.isUsageIndex()) {
      diagnostics.error(
          initialValue.span(),
          "USAGE INDEX item '" + resolved.cobolName() + "' cannot have a VALUE clause");
      return;
    }
    if (resolved.isObjectRef()) {
      if (!(initialValue instanceof FigurativeLiteral fig) || fig.kind() != FigurativeKind.NULL) {
        diagnostics.error(
            initialValue.span(),
            "USAGE OBJECT REFERENCE item '"
                + resolved.cobolName()
                + "' can only be initialized with VALUE NULL");
      }
      return;
    }
    if (resolved.isNumeric()) {
      switch (initialValue) {
        case NumericLiteral num -> {
          if (!resolved.signed() && num.isNegative()) {
            diagnostics.error(
                num.span(),
                "Unsigned numeric data item '"
                    + resolved.cobolName()
                    + "' cannot have negative VALUE "
                    + num.raw());
          }
        }
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize numeric data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case StringLiteral str ->
            diagnostics.error(
                str.span(),
                "String literal cannot initialize numeric data item '"
                    + resolved.cobolName()
                    + "'");
      }
    } else if (resolved.isNumericEdited()) {
      switch (initialValue) {
        case StringLiteral ignored -> {}
        case NumericLiteral num -> {
          if (num.isNegative()
              && (resolved.ast().pic() == null || !resolved.ast().pic().signed())) {
            diagnostics.error(
                num.span(),
                "Unsigned numeric-edited data item '"
                    + resolved.cobolName()
                    + "' cannot have negative VALUE "
                    + num.raw());
          }
        }
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE && fig.kind() != FigurativeKind.ZERO) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize numeric-edited data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
      }
    } else if (resolved.isAlphanumeric() || resolved.isAlphanumericEdited()) {
      switch (initialValue) {
        case StringLiteral str -> {}
        case FigurativeLiteral fig -> {
          if (fig.kind() == FigurativeKind.NULL) {
            diagnostics.error(
                fig.span(),
                "Figurative constant NULL cannot initialize alphanumeric data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            diagnostics.error(
                num.span(),
                "Numeric literal cannot initialize alphanumeric data item '"
                    + resolved.cobolName()
                    + "'");
      }
    } else {
      switch (initialValue) {
        case StringLiteral str -> {
          if (!SemanticAnalyzer.isAlphabeticString(str.value())) {
            diagnostics.error(
                str.span(),
                "Alphabetic data item '"
                    + resolved.cobolName()
                    + "' VALUE must contain only ASCII letters and spaces");
          }
        }
        case FigurativeLiteral fig -> {
          if (fig.kind() != FigurativeKind.SPACE
              && !(fig.kind() == FigurativeKind.ALL
                  && SemanticAnalyzer.isAlphabeticString(fig.allLiteral()))) {
            diagnostics.error(
                fig.span(),
                "Figurative constant "
                    + fig.kind()
                    + " cannot initialize alphabetic data item '"
                    + resolved.cobolName()
                    + "'");
          }
        }
        case NumericLiteral num ->
            diagnostics.error(
                num.span(),
                "Numeric literal cannot initialize alphabetic data item '"
                    + resolved.cobolName()
                    + "'");
      }
    }
  }
}
