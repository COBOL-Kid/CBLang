package dev.cblang.semantic;

import dev.cblang.ast.DataCategory;
import dev.cblang.ast.DataItem;
import dev.cblang.ast.OccursClause;
import dev.cblang.ast.PicClause;
import dev.cblang.ast.Usage;
import dev.cblang.diagnostic.DiagnosticBag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DataLayoutCalculator {
  static final int MAX_RECORD_BUFFER_BYTES = 16_000_000;

  static final class BuildNode {
    final DataItem ast;
    final BuildNode parent;
    final List<BuildNode> children = new ArrayList<>();
    final List<DataItem> conditionItems = new ArrayList<>();
    Usage effectiveUsage = Usage.DISPLAY;
    DataSection section = DataSection.WORKING_STORAGE;
    boolean valid = true;
    boolean insideRedefines = false;
    BuildNode redefinesTarget;
    int elementByteSize;
    int totalByteSize;
    int byteOffset;
    OccursDimension ownDimension;
    LengthExpr relativeOffsetExpr = LengthExpr.constant(0);
    LengthExpr elementLengthExpr = LengthExpr.constant(0);
    LengthExpr totalLengthExpr = LengthExpr.constant(0);
    boolean variablyLocated;

    BuildNode(DataItem ast, BuildNode parent) {
      this.ast = ast;
      this.parent = parent;
    }

    boolean isGroup() {
      return !children.isEmpty();
    }
  }

  record FdBuildGroup(String fileName, List<BuildNode> roots) {}

  record FdLayoutResult(RecordBuffer buffer, List<ResolvedDataItem> records) {}

  record LayoutResult(
      List<ResolvedDataItem> allItems,
      List<ResolvedDataItem> rootItems,
      List<RecordBuffer> recordBuffers,
      List<ResolvedConditionName> conditionNames,
      List<ResolvedIndexName> indexNames,
      List<OccursDimension> odoDimensions,
      Map<String, FdLayoutResult> fdLayouts,
      Set<RecordBuffer> fdBuffers) {}

  private final Set<String> usedJavaFieldNames;
  private final Set<String> invalidSymbols;
  private final Map<String, ResolvedClass> resolvedClasses;
  private final Set<String> refModTargetKeys;
  private final Set<BuildNode> rawTransferTargets;
  private final Set<BuildNode> byRefPromotionTargets;
  private final Set<String> reservedPackageRoots;
  private final DiagnosticBag diagnostics;

  private final List<ResolvedDataItem> allItems = new ArrayList<>();
  private final List<ResolvedDataItem> rootItems = new ArrayList<>();
  private final List<RecordBuffer> recordBuffers = new ArrayList<>();
  private final List<ResolvedConditionName> conditionNames = new ArrayList<>();
  private final List<ResolvedIndexName> indexNames = new ArrayList<>();
  private final List<OccursDimension> odoDimensions = new ArrayList<>();
  private final Set<String> seenIndexKeys = new HashSet<>();
  private final Map<String, FdLayoutResult> fdLayouts = new HashMap<>();
  private final Set<RecordBuffer> fdBuffers = new HashSet<>();

  private DataLayoutCalculator(
      Set<String> usedJavaFieldNames,
      Set<String> invalidSymbols,
      Map<String, ResolvedClass> resolvedClasses,
      Set<String> refModTargetKeys,
      Set<BuildNode> rawTransferTargets,
      Set<BuildNode> byRefPromotionTargets,
      Set<String> reservedPackageRoots,
      DiagnosticBag diagnostics) {
    this.usedJavaFieldNames = usedJavaFieldNames;
    this.invalidSymbols = invalidSymbols;
    this.resolvedClasses = resolvedClasses;
    this.refModTargetKeys = refModTargetKeys;
    this.rawTransferTargets = rawTransferTargets;
    this.byRefPromotionTargets = byRefPromotionTargets;
    this.reservedPackageRoots = reservedPackageRoots;
    this.diagnostics = diagnostics;
  }

  static LayoutResult compute(
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Set<String> usedJavaFieldNames,
      Set<String> invalidSymbols,
      Map<String, ResolvedClass> resolvedClasses,
      DiagnosticBag diagnostics) {
    return compute(
        roots,
        fdGroups,
        usedJavaFieldNames,
        invalidSymbols,
        resolvedClasses,
        Set.of(),
        Set.of(),
        Set.of(),
        Set.of(),
        diagnostics);
  }

  static LayoutResult compute(
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Set<String> usedJavaFieldNames,
      Set<String> invalidSymbols,
      Map<String, ResolvedClass> resolvedClasses,
      Set<String> refModTargetKeys,
      Set<BuildNode> rawTransferTargets,
      Set<String> reservedPackageRoots,
      DiagnosticBag diagnostics) {
    return compute(
        roots,
        fdGroups,
        usedJavaFieldNames,
        invalidSymbols,
        resolvedClasses,
        refModTargetKeys,
        rawTransferTargets,
        Set.of(),
        reservedPackageRoots,
        diagnostics);
  }

  static LayoutResult compute(
      List<BuildNode> roots,
      List<FdBuildGroup> fdGroups,
      Set<String> usedJavaFieldNames,
      Set<String> invalidSymbols,
      Map<String, ResolvedClass> resolvedClasses,
      Set<String> refModTargetKeys,
      Set<BuildNode> rawTransferTargets,
      Set<BuildNode> byRefPromotionTargets,
      Set<String> reservedPackageRoots,
      DiagnosticBag diagnostics) {
    return new DataLayoutCalculator(
            usedJavaFieldNames,
            invalidSymbols,
            resolvedClasses,
            refModTargetKeys,
            rawTransferTargets,
            byRefPromotionTargets,
            reservedPackageRoots,
            diagnostics)
        .computeAll(roots, fdGroups);
  }

  private LayoutResult computeAll(List<BuildNode> roots, List<FdBuildGroup> fdGroups) {
    // Group top-level roots into clusters: each non-REDEFINES root starts a cluster;
    // immediately following REDEFINES roots join that cluster.
    List<List<BuildNode>> clusters = new ArrayList<>();
    List<BuildNode> currentCluster = null;
    BuildNode currentBase = null;
    Set<String> currentRedefKeys = new HashSet<>();

    for (BuildNode root : roots) {
      if (root.ast.redefinesTarget() != null) {
        if (!root.valid) {
          markInvalidSubtree(root);
        } else if (validateRedefinesTarget(
            root,
            (currentBase != null && currentBase.section == root.section) ? currentBase : null,
            currentRedefKeys)) {
          root.redefinesTarget = currentBase;
          markInsideRedefines(root);
          currentCluster.add(root);
          if (!root.ast.filler() && root.ast.name() != null) {
            currentRedefKeys.add(NamingUtil.canonicalCobolKey(root.ast.name()));
          }
        } else {
          root.valid = false;
          markInvalidSubtree(root);
        }
      } else {
        currentCluster = new ArrayList<>();
        currentCluster.add(root);
        clusters.add(currentCluster);
        currentBase = root;
        currentRedefKeys = new HashSet<>();
      }
    }

    for (List<BuildNode> cluster : clusters) {
      BuildNode base = cluster.getFirst();
      if (!base.valid) {
        for (int i = 1; i < cluster.size(); i++) {
          BuildNode redef = cluster.get(i);
          redef.valid = false;
          markInvalidSubtree(redef);
        }
        continue;
      }
      boolean isPlain =
          cluster.size() == 1
              && !base.isGroup()
              && base.ast.occurs() == null
              && base.ast.redefinesTarget() == null
              && !(base.section == DataSection.LINKAGE
                  && base.effectiveUsage != Usage.OBJECT_REFERENCE)
              && !isRefModDisplayNumeric(base)
              && !isRawTransferNumeric(base)
              && !isByRefPromoted(base);
      if (isPlain) {
        ResolvedDataItem plainItem = buildPlainItem(base);
        rootItems.add(plainItem);
        allItems.add(plainItem);
        attachConditionNames(base, plainItem);
      } else {
        layoutAndBuildCluster(cluster);
      }
    }

    for (FdBuildGroup fdGroup : fdGroups) {
      layoutAndBuildFdGroup(fdGroup);
    }

    return new LayoutResult(
        allItems,
        rootItems,
        recordBuffers,
        conditionNames,
        indexNames,
        odoDimensions,
        fdLayouts,
        fdBuffers);
  }

  private boolean isRefModDisplayNumeric(BuildNode base) {
    return base.effectiveUsage == Usage.DISPLAY
        && base.ast.pic() != null
        && base.ast.pic().category() == DataCategory.NUMERIC
        && !base.ast.filler()
        && base.ast.name() != null
        && refModTargetKeys.contains(NamingUtil.canonicalCobolKey(base.ast.name()));
  }

  private boolean isRawTransferNumeric(BuildNode base) {
    if (!rawTransferTargets.contains(base)) {
      return false;
    }
    JavaTypeKind javaType =
        resolveJavaType(base.effectiveUsage, base.ast.pic(), base.ast.blankWhenZero());
    return javaType.isNumeric() && base.effectiveUsage != Usage.INDEX;
  }

  private boolean isByRefPromoted(BuildNode base) {
    // Decision #7: promote BOTH numeric and non-numeric standalone items passed BY REFERENCE.
    return byRefPromotionTargets.contains(base)
        && base.effectiveUsage != Usage.OBJECT_REFERENCE
        && base.effectiveUsage != Usage.INDEX;
  }

  private void layoutAndBuildFdGroup(FdBuildGroup fdGroup) {
    int maxBytes = 0;
    boolean hasValidRoot = false;
    for (BuildNode root : fdGroup.roots()) {
      if (!root.valid) {
        continue;
      }
      layoutNode(root, 0);
      if (root.valid) {
        hasValidRoot = true;
        maxBytes = Math.max(maxBytes, root.totalByteSize);
      }
    }
    if (!hasValidRoot || maxBytes <= 0) {
      for (BuildNode root : fdGroup.roots()) {
        markInvalidSubtree(root);
      }
      return;
    }

    String bufFieldName = allocateBufferFieldName(fdGroup.fileName());
    RecordBuffer buffer = new RecordBuffer(bufFieldName, maxBytes, fdGroup.fileName());
    recordBuffers.add(buffer);
    fdBuffers.add(buffer);

    Map<BuildNode, ResolvedDataItem> builtMap = new HashMap<>();
    List<ResolvedDataItem> fdRecords = new ArrayList<>();
    for (BuildNode root : fdGroup.roots()) {
      if (!root.valid) {
        continue;
      }
      // FD 01 records are always BUFFER-backed and excluded from rootItems so _cblInitBuffers()
      // space-fills the shared buffer without overlapping 01 records clobbering each other.
      ResolvedDataItem resolvedRoot =
          buildBufferTree(root, buffer, null, null, List.of(), builtMap);
      fdRecords.add(resolvedRoot);
    }
    fdLayouts.put(
        NamingUtil.canonicalCobolKey(fdGroup.fileName()), new FdLayoutResult(buffer, fdRecords));
  }

  private ResolvedDataItem buildPlainItem(BuildNode node) {
    DataItem ast = node.ast;
    Usage usage = node.effectiveUsage;
    PicClause pic = ast.pic();
    JavaTypeKind javaType = resolveJavaType(usage, pic, ast.blankWhenZero());
    String baseName = ast.filler() || ast.name() == null ? "filler" : ast.name();
    String javaFieldName =
        NamingUtil.resolveUniqueFieldName(baseName, usedJavaFieldNames, reservedPackageRoots);
    usedJavaFieldNames.add(javaFieldName);

    int intDigits = 0;
    int fracDigits = 0;
    boolean signed = false;
    int length = 0;
    String objectClassTypeName = null;
    switch (javaType) {
      case STRING -> length = pic.length();
      case INT -> signed = true;
      case LONG, BIG_DECIMAL -> {
        intDigits = pic.integerDigits();
        fracDigits = pic.fractionalDigits();
        signed = pic.signed();
        length = pic.totalDigits();
      }
      case FLOAT, DOUBLE -> signed = true;
      case OBJECT_REF -> {
        String alias = ast.objectClassAlias();
        if (alias != null) {
          ResolvedClass rc = resolvedClasses.get(NamingUtil.canonicalCobolKey(alias));
          objectClassTypeName = rc != null ? rc.javaSourceTypeName() : "java.lang.Object";
        } else {
          objectClassTypeName = "java.lang.Object";
        }
      }
    }

    ResolvedDataItem item =
        new ResolvedDataItem(
            ast,
            javaType,
            javaFieldName,
            intDigits,
            fracDigits,
            signed,
            length,
            usage,
            StorageKind.PLAIN,
            false,
            null,
            0,
            0,
            List.of(),
            null,
            null,
            objectClassTypeName);
    item.setSection(node.section);
    return item;
  }

  private void layoutAndBuildCluster(List<BuildNode> cluster) {
    BuildNode base = cluster.getFirst();
    int clusterMaxEnd = 0;
    for (BuildNode root : cluster) {
      if (!root.valid) {
        continue;
      }
      layoutNode(root, 0);
      if (root.valid) {
        clusterMaxEnd = Math.max(clusterMaxEnd, root.totalByteSize);
      }
    }
    if (!base.valid) {
      for (int i = 1; i < cluster.size(); i++) {
        BuildNode redef = cluster.get(i);
        redef.valid = false;
        markInvalidSubtree(redef);
      }
      return;
    }

    String bufFieldName = allocateBufferFieldName(base.ast.displayName());
    RecordBuffer buffer = new RecordBuffer(bufFieldName, clusterMaxEnd, base.ast.displayName());
    recordBuffers.add(buffer);

    Map<BuildNode, ResolvedDataItem> builtMap = new HashMap<>();
    for (BuildNode root : cluster) {
      if (!root.valid) {
        continue;
      }
      ResolvedDataItem redefTarget =
          root.redefinesTarget != null ? builtMap.get(root.redefinesTarget) : null;
      ResolvedDataItem resolvedRoot =
          buildBufferTree(root, buffer, null, redefTarget, List.of(), builtMap);
      rootItems.add(resolvedRoot);
    }
  }

  private record SiblingLayout(int maxByteSize, LengthExpr lengthExpr) {}

  private void layoutNode(BuildNode node, int offset) {
    node.byteOffset = offset;
    if (node.isGroup()) {
      SiblingLayout sl = layoutSiblings(node.children, offset, node.variablyLocated);
      node.elementByteSize = sl.maxByteSize();
      node.elementLengthExpr = sl.lengthExpr();
    } else {
      node.elementByteSize = computeElementaryByteSize(node);
      node.elementLengthExpr = LengthExpr.constant(node.elementByteSize);
    }
    if (!node.valid) {
      return;
    }
    OccursClause occurs = node.ast.occurs();
    if (occurs != null) {
      int min = occurs.minTimes();
      int max = occurs.maxTimes();
      boolean validBounds = true;
      if (occurs.isVariable()) {
        if (min < 0 || max < 1 || min > max) {
          diagnostics.error(
              occurs.span(),
              "Invalid OCCURS DEPENDING ON range "
                  + min
                  + " TO "
                  + max
                  + " on '"
                  + node.ast.displayName()
                  + "'");
          validBounds = false;
        }
      } else {
        if (min < 1) {
          diagnostics.error(
              occurs.span(), "OCCURS count must be at least 1 on '" + node.ast.displayName() + "'");
          validBounds = false;
        }
      }
      if (!validBounds) {
        node.valid = false;
        markInvalidSubtree(node);
        return;
      }
      long totalLong = (long) node.elementByteSize * (long) max;
      if (totalLong > MAX_RECORD_BUFFER_BYTES) {
        diagnostics.error(
            occurs.span(),
            "Total record size for OCCURS item '"
                + node.ast.displayName()
                + "' ("
                + totalLong
                + " bytes) exceeds maximum supported buffer size ("
                + MAX_RECORD_BUFFER_BYTES
                + " bytes)");
        node.valid = false;
        markInvalidSubtree(node);
        return;
      }
      node.totalByteSize = (int) totalLong;
      node.ownDimension =
          new OccursDimension(
              node.elementByteSize, min, max, occurs.dependingOn(), node.elementLengthExpr);
      node.totalLengthExpr = LengthExpr.occurs(node.ownDimension, node.elementLengthExpr);
    } else {
      node.totalByteSize = node.elementByteSize;
      node.totalLengthExpr = node.elementLengthExpr;
    }
  }

  private SiblingLayout layoutSiblings(
      List<BuildNode> siblings, int startOffset, boolean ancestorVariablyLocated) {
    BuildNode lastBase = null;
    Set<String> clusterRedefKeys = new HashSet<>();
    int clusterStart = startOffset;
    int clusterMaxEnd = startOffset;
    LengthExpr runningRelExpr = LengthExpr.constant(0);
    LengthExpr clusterStartRelExpr = LengthExpr.constant(0);
    LengthExpr currentClusterMaxLenExpr = LengthExpr.constant(0);

    for (BuildNode child : siblings) {
      if (!child.valid) {
        if (child.ast.redefinesTarget() == null) {
          lastBase = child;
          clusterRedefKeys = new HashSet<>();
        }
        continue;
      }
      if (child.ast.redefinesTarget() != null) {
        if (validateRedefinesTarget(child, lastBase, clusterRedefKeys) && lastBase != null) {
          if (!lastBase.valid) {
            child.valid = false;
            markInvalidSubtree(child);
            continue;
          }
          child.redefinesTarget = lastBase;
          markInsideRedefines(child);
          child.relativeOffsetExpr = clusterStartRelExpr;
          child.variablyLocated = ancestorVariablyLocated || !clusterStartRelExpr.isConstant();
          layoutNode(child, clusterStart);
          if (child.valid) {
            if (child.variablyLocated && child.totalByteSize > lastBase.totalByteSize) {
              diagnostics.error(
                  child.ast.span(),
                  "REDEFINES item '"
                      + child.ast.displayName()
                      + "' ("
                      + child.totalByteSize
                      + " bytes) cannot exceed length of variably located target '"
                      + lastBase.ast.displayName()
                      + "' ("
                      + lastBase.totalByteSize
                      + " bytes)");
              child.valid = false;
              markInvalidSubtree(child);
              continue;
            }
            long end = (long) clusterStart + child.totalByteSize;
            if (end > MAX_RECORD_BUFFER_BYTES) {
              diagnostics.error(
                  child.ast.span(),
                  "Record size exceeds maximum supported buffer size ("
                      + MAX_RECORD_BUFFER_BYTES
                      + " bytes)");
              child.valid = false;
              markInvalidSubtree(child);
            } else {
              clusterMaxEnd = Math.max(clusterMaxEnd, (int) end);
              currentClusterMaxLenExpr =
                  LengthExpr.max(currentClusterMaxLenExpr, child.totalLengthExpr);
            }
          }
          if (!child.ast.filler() && child.ast.name() != null) {
            clusterRedefKeys.add(NamingUtil.canonicalCobolKey(child.ast.name()));
          }
        } else {
          child.valid = false;
          markInvalidSubtree(child);
        }
      } else {
        runningRelExpr = LengthExpr.add(runningRelExpr, currentClusterMaxLenExpr);
        clusterStart = clusterMaxEnd;
        clusterStartRelExpr = runningRelExpr;
        child.relativeOffsetExpr = clusterStartRelExpr;
        child.variablyLocated = ancestorVariablyLocated || !clusterStartRelExpr.isConstant();
        layoutNode(child, clusterStart);
        lastBase = child;
        clusterRedefKeys = new HashSet<>();
        currentClusterMaxLenExpr = LengthExpr.constant(0);
        if (child.valid) {
          long end = (long) clusterStart + child.totalByteSize;
          if (end > MAX_RECORD_BUFFER_BYTES) {
            diagnostics.error(
                child.ast.span(),
                "Record size exceeds maximum supported buffer size ("
                    + MAX_RECORD_BUFFER_BYTES
                    + " bytes)");
            child.valid = false;
            markInvalidSubtree(child);
          } else {
            clusterMaxEnd = (int) end;
            currentClusterMaxLenExpr = child.totalLengthExpr;
          }
        }
      }
    }
    LengthExpr totalLengthExpr = LengthExpr.add(runningRelExpr, currentClusterMaxLenExpr);
    return new SiblingLayout(clusterMaxEnd - startOffset, totalLengthExpr);
  }

  private boolean validateRedefinesTarget(
      BuildNode node, BuildNode lastBase, Set<String> clusterRedefKeys) {
    String target = node.ast.redefinesTarget();
    String targetKey = NamingUtil.canonicalCobolKey(target);
    if (lastBase == null) {
      diagnostics.error(
          node.ast.redefinesTargetSpan() != null ? node.ast.redefinesTargetSpan() : node.ast.span(),
          "REDEFINES target '"
              + target
              + "' must immediately precede '"
              + node.ast.displayName()
              + "' at level "
              + String.format("%02d", node.ast.level()));
      return false;
    }
    if (clusterRedefKeys.contains(targetKey)) {
      diagnostics.error(
          node.ast.redefinesTargetSpan() != null ? node.ast.redefinesTargetSpan() : node.ast.span(),
          "REDEFINES must target the original base item '"
              + lastBase.ast.displayName()
              + "', not '"
              + target
              + "'");
      return false;
    }
    if (lastBase.ast.level() != node.ast.level()
        || lastBase.ast.filler()
        || lastBase.ast.name() == null
        || !NamingUtil.canonicalCobolKey(lastBase.ast.name()).equals(targetKey)) {
      diagnostics.error(
          node.ast.redefinesTargetSpan() != null ? node.ast.redefinesTargetSpan() : node.ast.span(),
          "REDEFINES target '"
              + target
              + "' must immediately precede '"
              + node.ast.displayName()
              + "' at level "
              + String.format("%02d", node.ast.level()));
      return false;
    }
    if (lastBase.effectiveUsage == Usage.OBJECT_REFERENCE) {
      diagnostics.error(
          node.ast.span(),
          "Cannot REDEFINES USAGE OBJECT REFERENCE data item '" + lastBase.ast.displayName() + "'");
      return false;
    }
    if (lastBase.ast.occurs() != null) {
      diagnostics.error(
          node.ast.span(),
          "Cannot REDEFINES data item '"
              + lastBase.ast.displayName()
              + "' which has an OCCURS clause");
      return false;
    }
    if (containsOdo(lastBase) || containsOdo(node)) {
      diagnostics.error(
          node.ast.span(),
          "REDEFINES cannot be used on or contain a variable-length OCCURS DEPENDING ON item");
      return false;
    }
    return true;
  }

  private static boolean containsOdo(BuildNode node) {
    if (node.ast.occurs() != null && node.ast.occurs().isVariable()) {
      return true;
    }
    for (BuildNode child : node.children) {
      if (containsOdo(child)) {
        return true;
      }
    }
    return false;
  }

  private static void markInsideRedefines(BuildNode node) {
    node.insideRedefines = true;
    for (BuildNode child : node.children) {
      markInsideRedefines(child);
    }
  }

  private void markInvalidSubtree(BuildNode node) {
    if (!node.ast.filler() && node.ast.name() != null) {
      invalidSymbols.add(NamingUtil.canonicalCobolKey(node.ast.name()));
    }
    DataDivisionValidator.recordInvalidIndexedBy(node.ast, invalidSymbols);
    for (DataItem cond : node.conditionItems) {
      if (cond.name() != null) {
        invalidSymbols.add(NamingUtil.canonicalCobolKey(cond.name()));
      }
    }
    for (BuildNode child : node.children) {
      child.valid = false;
      markInvalidSubtree(child);
    }
  }

  private int computeElementaryByteSize(BuildNode node) {
    Usage usage = node.effectiveUsage;
    PicClause pic = node.ast.pic();
    return switch (usage) {
      case DISPLAY -> {
        if (pic.category() != DataCategory.NUMERIC) {
          yield pic.length();
        }
        boolean separateSign = node.ast.sign() != null && node.ast.sign().separate();
        yield pic.storageDigits() + (separateSign ? 1 : 0);
      }
      case COMP_3, PACKED_DECIMAL -> (pic.storageDigits() / 2) + 1;
      case COMP, COMP_4, COMP_5, BINARY -> {
        int digits = pic.storageDigits();
        if (digits <= 18) {
          yield binaryByteWidth(digits);
        }
        diagnostics.error(
            pic.span(),
            "Binary (COMP/COMP-4/COMP-5/BINARY) item '"
                + node.ast.displayName()
                + "' in record buffer cannot exceed 18 digits");
        node.valid = false;
        markInvalidSubtree(node);
        yield 0;
      }
      case COMP_1 -> 4;
      case COMP_2 -> 8;
      case INDEX -> 4;
      case OBJECT_REFERENCE -> 0;
    };
  }

  private ResolvedDataItem buildBufferTree(
      BuildNode node,
      RecordBuffer buffer,
      ResolvedDataItem parent,
      ResolvedDataItem redefTarget,
      List<OccursDimension> parentDimensions,
      Map<BuildNode, ResolvedDataItem> builtMap) {
    List<OccursDimension> dims = new ArrayList<>(parentDimensions);
    if (node.ownDimension != null) {
      dims.add(node.ownDimension);
      if (node.ownDimension.isVariable()) {
        odoDimensions.add(node.ownDimension);
      }
    }

    boolean isGroup = node.isGroup();
    Usage usage = node.effectiveUsage;
    PicClause pic = node.ast.pic();
    JavaTypeKind javaType =
        isGroup ? JavaTypeKind.STRING : resolveJavaType(usage, pic, node.ast.blankWhenZero(), true);
    String fieldName =
        node.ast.filler() || node.ast.name() == null
            ? "_filler"
            : NamingUtil.toCamelCaseFieldName(node.ast.name());

    int intDigits = 0;
    int fracDigits = 0;
    boolean signed = false;
    int length = 0;
    if (isGroup) {
      length = node.elementByteSize;
    } else {
      switch (javaType) {
        case STRING -> length = pic.length();
        case INT -> signed = true;
        case LONG, BIG_DECIMAL -> {
          intDigits = pic.integerDigits();
          fracDigits = pic.fractionalDigits();
          signed = pic.signed();
          length = pic.totalDigits();
        }
        case FLOAT, DOUBLE -> signed = true;
        case OBJECT_REF -> {}
      }
    }

    ResolvedDataItem item =
        new ResolvedDataItem(
            node.ast,
            javaType,
            fieldName,
            intDigits,
            fracDigits,
            signed,
            length,
            usage,
            StorageKind.BUFFER,
            isGroup,
            buffer,
            node.byteOffset,
            node.elementByteSize,
            dims,
            parent,
            redefTarget);
    item.setSection(node.section);
    item.setLayoutMetadata(
        node.relativeOffsetExpr,
        node.elementLengthExpr,
        node.totalLengthExpr,
        node.variablyLocated);

    builtMap.put(node, item);
    allItems.add(item);

    if (node.ast.occurs() != null && !node.ast.occurs().indexedBy().isEmpty()) {
      for (String idxName : node.ast.occurs().indexedBy()) {
        String idxKey = NamingUtil.canonicalCobolKey(idxName);
        if (!seenIndexKeys.add(idxKey)) {
          diagnostics.error(
              node.ast.occurs().span(), "Duplicate INDEXED BY index name '" + idxName + "'");
          continue;
        }
        String idxFieldName =
            NamingUtil.resolveUniqueFieldName(idxName, usedJavaFieldNames, reservedPackageRoots);
        usedJavaFieldNames.add(idxFieldName);
        indexNames.add(
            new ResolvedIndexName(
                idxName,
                idxFieldName,
                item,
                node.elementByteSize,
                node.ast.occurs().maxTimes(),
                node.ast.occurs().span()));
      }
    }

    attachConditionNames(node, item);

    if (isGroup) {
      List<ResolvedDataItem> resolvedChildren = new ArrayList<>();
      for (BuildNode child : node.children) {
        if (!child.valid) {
          continue;
        }
        ResolvedDataItem childRedef =
            child.redefinesTarget != null ? builtMap.get(child.redefinesTarget) : null;
        ResolvedDataItem builtChild =
            buildBufferTree(child, buffer, item, childRedef, dims, builtMap);
        resolvedChildren.add(builtChild);
      }
      item.setChildren(resolvedChildren);
    }

    return item;
  }

  private void attachConditionNames(BuildNode node, ResolvedDataItem item) {
    if (node.conditionItems.isEmpty()) {
      return;
    }
    List<ResolvedConditionName> attached = new ArrayList<>(node.conditionItems.size());
    for (DataItem condAst : node.conditionItems) {
      ResolvedConditionName rcn =
          new ResolvedConditionName(condAst, item, condAst.conditionValues());
      attached.add(rcn);
      conditionNames.add(rcn);
    }
    item.setConditionNames(attached);
  }

  private String allocateBufferFieldName(String cobolName) {
    String base = "_buf_" + NamingUtil.toCamelCaseFieldName(cobolName);
    if (!reservedPackageRoots.contains(base) && usedJavaFieldNames.add(base)) {
      return base;
    }
    int suffix = 2;
    while (true) {
      String candidate = base + suffix;
      if (!reservedPackageRoots.contains(candidate) && usedJavaFieldNames.add(candidate)) {
        return candidate;
      }
      suffix++;
    }
  }

  static boolean isBinaryUsage(Usage usage) {
    return usage == Usage.COMP
        || usage == Usage.COMP_4
        || usage == Usage.COMP_5
        || usage == Usage.BINARY;
  }

  static int binaryByteWidth(int storageDigits) {
    if (storageDigits <= 4) {
      return 2;
    }
    if (storageDigits <= 9) {
      return 4;
    }
    return 8;
  }

  private static boolean binaryFitsSignedRange(
      int byteWidth, boolean signed, int trailingPScale, long minBound, long maxBound) {
    if (trailingPScale < 0 || trailingPScale > 18) {
      return false;
    }
    long minRaw =
        switch (byteWidth) {
          case 2 -> signed ? Short.MIN_VALUE : 0L;
          case 4 -> signed ? Integer.MIN_VALUE : 0L;
          default -> signed ? Long.MIN_VALUE : 0L;
        };
    long maxRaw =
        switch (byteWidth) {
          case 2 -> signed ? Short.MAX_VALUE : 0xFFFFL;
          case 4 -> signed ? Integer.MAX_VALUE : 0xFFFFFFFFL;
          default -> Long.MAX_VALUE;
        };
    if (trailingPScale == 0) {
      return minRaw >= minBound && maxRaw <= maxBound;
    }
    long factor = 1L;
    for (int i = 0; i < trailingPScale; i++) {
      factor *= 10L;
    }
    return minRaw >= minBound / factor && maxRaw <= maxBound / factor;
  }

  static boolean bufferedBinaryFitsLong(PicClause pic) {
    return binaryFitsSignedRange(
        binaryByteWidth(pic.storageDigits()),
        pic.signed(),
        pic.scalingPositions(),
        Long.MIN_VALUE,
        Long.MAX_VALUE);
  }

  static boolean binaryFitsInt(int byteWidth, boolean signed, int trailingPScale) {
    return binaryFitsSignedRange(
        byteWidth, signed, trailingPScale, Integer.MIN_VALUE, Integer.MAX_VALUE);
  }

  static JavaTypeKind resolveJavaType(Usage usage, PicClause pic, boolean blankWhenZero) {
    return resolveJavaType(usage, pic, blankWhenZero, false);
  }

  private static JavaTypeKind resolveJavaType(
      Usage usage, PicClause pic, boolean blankWhenZero, boolean bufferBacked) {
    return switch (usage) {
      case COMP_1 -> JavaTypeKind.FLOAT;
      case COMP_2 -> JavaTypeKind.DOUBLE;
      case INDEX -> JavaTypeKind.INT;
      case OBJECT_REFERENCE -> JavaTypeKind.OBJECT_REF;
      case COMP_3, PACKED_DECIMAL -> JavaTypeKind.BIG_DECIMAL;
      case DISPLAY, COMP, COMP_4, COMP_5, BINARY -> {
        if (pic.category() != DataCategory.NUMERIC) {
          yield JavaTypeKind.STRING;
        }
        if (usage == Usage.DISPLAY && blankWhenZero) {
          yield JavaTypeKind.STRING;
        }
        if (pic.fractionalDigits() > 0
            || pic.totalDigits() > 18
            || (bufferBacked
                && isBinaryUsage(usage)
                && pic.scalingPositions() > 0
                && !bufferedBinaryFitsLong(pic))) {
          yield JavaTypeKind.BIG_DECIMAL;
        }
        yield JavaTypeKind.LONG;
      }
    };
  }
}
