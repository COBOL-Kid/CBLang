package dev.cblang.codegen;

import dev.cblang.ast.Alphabet;
import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.Literal;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.UsingParam;
import dev.cblang.runtime.data.CblEdit;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.LengthExpr;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.OffsetExpr;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Emits nested {@code public static final} typed record view classes for {@code LINKAGE SECTION}
 * level {@code 01} groups and dual typed/raw {@code call(...)} overloads (Phase 4 §4).
 */
final class RecordViewEmitter {
  private final JavaCodeGenerator.Emitter em;

  RecordViewEmitter(JavaCodeGenerator.Emitter em) {
    this.em = em;
  }

  Map<ResolvedDataItem, String> allocateRootViewNames(Set<String> reservedTypeNames) {
    Map<ResolvedDataItem, String> names = new IdentityHashMap<>();
    Set<String> used = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    used.addAll(reservedTypeNames);
    for (ResolvedDataItem root : em.program.linkageRootGroups()) {
      String viewName = NamingUtil.resolveUniqueViewClassName(root.cobolName(), used);
      used.add(viewName);
      names.put(root, viewName);
    }
    return names;
  }

  private record DynamicSubViewSpec(
      ResolvedDataItem parentGroup,
      String parentViewName,
      boolean parentIsRoot,
      boolean parentIsDynamic,
      List<OccursDimension> localDims) {}

  void emitRootViewClasses(StringBuilder out, Map<ResolvedDataItem, String> rootViewNames) {
    List<ResolvedDataItem> roots = em.program.linkageRootGroups();
    if (roots.isEmpty()) {
      return;
    }
    em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ENCODING);
    em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);

    String prevEnc = em.encodingOverride;
    em.encodingOverride = "this._encoding";
    try {
      for (ResolvedDataItem root : roots) {
        String viewName = rootViewNames.get(root);
        Set<String> enclosingTypes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        enclosingTypes.add(em.program.javaClassName());
        enclosingTypes.add(viewName);
        boolean trackRootOffset = JavaCodeGenerator.Emitter.containsOwnOdoObject(root, root);
        emitViewClass(
            out, root, root, viewName, true, trackRootOffset, null, "    ", 0, enclosingTypes);
      }
    } finally {
      em.encodingOverride = prevEnc;
    }
  }

  private void emitViewClass(
      StringBuilder out,
      ResolvedDataItem rootGroup,
      ResolvedDataItem group,
      String viewName,
      boolean isRoot,
      boolean trackRootOffset,
      DynamicSubViewSpec dynamicSpec,
      String indent,
      int parentDimCount,
      Set<String> enclosingTypeNames) {
    boolean isDynamic = dynamicSpec != null;
    String selfOffExpr = isDynamic ? "this._offset()" : "this._offset";
    int maxBytes = group.byteLength();
    int allocBytes =
        isRoot && group.recordBuffer() != null
            ? Math.max(maxBytes, group.recordBuffer().byteLength())
            : maxBytes;
    out.append('\n');
    out.append(indent).append("public static final class ").append(viewName).append(" {\n");
    String i1 = indent + "    ";
    String i2 = i1 + "    ";
    String i3 = i2 + "    ";

    out.append(i1).append("private final byte[] _buf;\n");
    if (!isDynamic) {
      out.append(i1).append("private final int _offset;\n");
    } else if (dynamicSpec.parentIsDynamic()) {
      out.append(i1)
          .append("private final ")
          .append(dynamicSpec.parentViewName())
          .append(" _parent;\n");
    } else if (!dynamicSpec.parentIsRoot()) {
      out.append(i1).append("private final int _parentOffset;\n");
    }
    if (trackRootOffset) {
      out.append(i1).append("private final int _rootOffset;\n");
    }
    out.append(i1).append("private final CblEncoding _encoding;\n");
    if (isDynamic) {
      for (int i = 0; i < dynamicSpec.localDims().size(); i++) {
        out.append(i1).append("private final int _idx").append(i).append(";\n");
      }
    }
    out.append('\n');

    if (isRoot) {
      out.append(i1).append("public ").append(viewName).append("() {\n");
      out.append(i2).append("this(CblEncoding.ASCII);\n");
      out.append(i1).append("}\n\n");

      out.append(i1).append("public ").append(viewName).append("(CblEncoding encoding) {\n");
      out.append(i2).append("this._encoding = encoding != null ? encoding : CblEncoding.ASCII;\n");
      out.append(i2).append("this._buf = new byte[").append(allocBytes).append("];\n");
      out.append(i2).append("this._offset = 0;\n");
      if (trackRootOffset) {
        out.append(i2).append("this._rootOffset = 0;\n");
      }
      out.append(i2).append("Arrays.fill(this._buf, this._encoding.spaceByte());\n");
      emitRootViewNumericInit(out, i2, rootGroup, trackRootOffset);
      out.append(i1).append("}\n\n");
    }

    if (isDynamic) {
      StringBuilder ctorParams = new StringBuilder("byte[] buf");
      if (dynamicSpec.parentIsDynamic()) {
        ctorParams.append(", ").append(dynamicSpec.parentViewName()).append(" parent");
      } else if (!dynamicSpec.parentIsRoot()) {
        ctorParams.append(", int parentOffset");
      }
      ctorParams.append(", int rootOffset, CblEncoding encoding");
      for (int i = 0; i < dynamicSpec.localDims().size(); i++) {
        ctorParams.append(", int idx").append(i);
      }
      out.append(i1)
          .append("private ")
          .append(viewName)
          .append('(')
          .append(ctorParams)
          .append(") {\n");
      out.append(i2).append("this._buf = buf;\n");
      if (dynamicSpec.parentIsDynamic()) {
        out.append(i2).append("this._parent = parent;\n");
      } else if (!dynamicSpec.parentIsRoot()) {
        out.append(i2).append("this._parentOffset = parentOffset;\n");
      }
      out.append(i2).append("this._rootOffset = rootOffset;\n");
      out.append(i2).append("this._encoding = encoding;\n");
      for (int i = 0; i < dynamicSpec.localDims().size(); i++) {
        out.append(i2).append("this._idx").append(i).append(" = idx").append(i).append(";\n");
      }
      out.append(i1).append("}\n\n");

      String baseExpr =
          dynamicSpec.parentIsDynamic()
              ? "this._parent._offset()"
              : (dynamicSpec.parentIsRoot() ? "this._rootOffset" : "this._parentOffset");
      String liveOffExpr =
          buildDynamicSubViewOffsetExpr(
              group, dynamicSpec.parentGroup(), dynamicSpec.localDims(), rootGroup, baseExpr);
      out.append(i1).append("private int _offset() {\n");
      out.append(i2).append("return ").append(liveOffExpr).append(";\n");
      out.append(i1).append("}\n\n");
    } else {
      out.append(i1)
          .append("private ")
          .append(viewName)
          .append(
              trackRootOffset
                  ? "(byte[] buf, int offset, int rootOffset, CblEncoding encoding) {\n"
                  : "(byte[] buf, int offset, CblEncoding encoding) {\n");
      out.append(i2).append("this._buf = buf;\n");
      out.append(i2).append("this._offset = offset;\n");
      if (trackRootOffset) {
        out.append(i2).append("this._rootOffset = rootOffset;\n");
      }
      out.append(i2).append("this._encoding = encoding;\n");
      out.append(i1).append("}\n\n");
    }

    if (isRoot) {
      out.append(i1).append("public static ").append(viewName).append(" wrap(byte[] buf) {\n");
      out.append(i2).append("return wrap(buf, 0, CblEncoding.ASCII);\n");
      out.append(i1).append("}\n\n");

      out.append(i1)
          .append("public static ")
          .append(viewName)
          .append(" wrap(byte[] buf, int offset, CblEncoding encoding) {\n");
      out.append(i2).append("if (buf == null) {\n");
      out.append(i3)
          .append("throw new java.lang.IllegalArgumentException(\"buf must not be null\");\n");
      out.append(i2).append("}\n");
      out.append(i2)
          .append("if (offset < 0 || ")
          .append(allocBytes)
          .append(" > buf.length - offset) {\n");
      out.append(i3)
          .append("throw new java.lang.IndexOutOfBoundsException(\"Buffer slice too small for ")
          .append(viewName)
          .append(": need ")
          .append(allocBytes)
          .append(" bytes at offset \" + offset + \", buffer length \" + buf.length);\n");
      out.append(i2).append("}\n");
      out.append(i2)
          .append("return new ")
          .append(viewName)
          .append(
              trackRootOffset
                  ? "(buf, offset, offset, encoding != null ? encoding : CblEncoding.ASCII);\n"
                  : "(buf, offset, encoding != null ? encoding : CblEncoding.ASCII);\n");
      out.append(i1).append("}\n\n");
    }

    out.append(i1).append("public byte[] bytes() {\n");
    out.append(i2).append("return this._buf;\n");
    out.append(i1).append("}\n\n");

    OccursDimension sliceExtOdo =
        (!isRoot && group.hasVariableElementLength())
            ? findExternalOdo(group.elementLengthExpr(), rootGroup)
            : null;
    out.append(i1).append("public CblSlice slice() {\n");
    if (sliceExtOdo != null) {
      String extName =
          sliceExtOdo.dependingOnItem() != null
              ? sliceExtOdo.dependingOnItem().cobolName()
              : sliceExtOdo.dependingOnRef().name();
      out.append(i2)
          .append("throw new java.lang.UnsupportedOperationException(")
          .append(
              CodegenHelpers.escapeJavaString(
                  "Dynamic length for '"
                      + group.cobolName()
                      + "' requires external DEPENDING ON item '"
                      + extName
                      + "' unavailable in standalone view "
                      + viewName))
          .append(");\n");
    } else {
      String sliceLenExpr =
          (!isRoot && group.hasVariableElementLength())
              ? emitViewLengthExpr(group.elementLengthExpr(), rootGroup)
              : String.valueOf(allocBytes);
      out.append(i2)
          .append("return new CblSlice(this._buf, ")
          .append(selfOffExpr)
          .append(", ")
          .append(sliceLenExpr)
          .append(");\n");
    }
    out.append(i1).append("}\n");

    Set<String> usedMembers =
        new HashSet<>(Set.of("wrap", "bytes", "slice", "checkIndex", "_offset", "_collation"));
    Set<String> usedNestedTypes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    usedNestedTypes.addAll(enclosingTypeNames);
    boolean[] needsCheckIndex = {false};
    boolean[] needsCollation = {false};

    List<ResolvedDataItem> subGroupsToEmit = new ArrayList<>();
    List<String> subGroupNames = new ArrayList<>();
    List<DynamicSubViewSpec> subGroupDynamicSpecs = new ArrayList<>();
    List<String> stubSubGroupNames = new ArrayList<>();

    List<ResolvedDataItem> visibleChildren = new ArrayList<>();
    List<ResolvedDataItem> fillerWithConditions = new ArrayList<>();
    collectVisibleChildren(group, visibleChildren, fillerWithConditions);
    for (ResolvedDataItem child : visibleChildren) {
      int localDims = child.dimensions().size() - parentDimCount;
      List<OccursDimension> dims =
          localDims > 0
              ? child.dimensions().subList(parentDimCount, child.dimensions().size())
              : List.of();
      String paramList = buildIndexParams(dims);
      String argList = buildIndexArgs(dims);
      OccursDimension extOdo = findExternalOdo(child, group, dims, rootGroup);
      if (extOdo != null) {
        String extName =
            extOdo.dependingOnItem() != null
                ? extOdo.dependingOnItem().cobolName()
                : extOdo.dependingOnRef().name();
        String throwStmt =
            "throw new java.lang.UnsupportedOperationException("
                + CodegenHelpers.escapeJavaString(
                    "Dynamic offset for '"
                        + child.cobolName()
                        + "' requires external DEPENDING ON item '"
                        + extName
                        + "' unavailable in standalone view "
                        + viewName)
                + ");";
        if (child.isGroup()) {
          String subViewName =
              NamingUtil.resolveUniqueViewClassName(child.cobolName(), usedNestedTypes);
          usedNestedTypes.add(subViewName);
          stubSubGroupNames.add(subViewName);
          String getter =
              NamingUtil.resolveUniqueViewMethodName("get", child.cobolName(), usedMembers);
          usedMembers.add(getter);
          out.append('\n');
          out.append(i1)
              .append("public ")
              .append(subViewName)
              .append(' ')
              .append(getter)
              .append('(')
              .append(paramList)
              .append(") {\n");
          out.append(i2).append(throwStmt).append('\n');
          out.append(i1).append("}\n");
        } else {
          String javaType = elementaryJavaType(child);
          String getter =
              NamingUtil.resolveUniqueViewMethodName("get", child.cobolName(), usedMembers);
          usedMembers.add(getter);
          String setter =
              NamingUtil.resolveUniqueViewMethodName("set", child.cobolName(), usedMembers);
          usedMembers.add(setter);
          out.append('\n');
          out.append(i1)
              .append("public ")
              .append(javaType)
              .append(' ')
              .append(getter)
              .append('(')
              .append(paramList)
              .append(") {\n");
          out.append(i2).append(throwStmt).append('\n');
          out.append(i1).append("}\n");
          String setterParams =
              paramList.isEmpty() ? javaType + " value" : paramList + ", " + javaType + " value";
          out.append('\n');
          out.append(i1)
              .append("public void ")
              .append(setter)
              .append('(')
              .append(setterParams)
              .append(") {\n");
          out.append(i2).append(throwStmt).append('\n');
          out.append(i1).append("}\n");
          emitUnsupportedConditionStubs(
              out, i1, i2, child.conditionNames(), paramList, throwStmt, usedMembers);
        }
        continue;
      }
      if (!dims.isEmpty()) {
        needsCheckIndex[0] = true;
      }

      if (child.isGroup()) {
        String subViewName =
            NamingUtil.resolveUniqueViewClassName(child.cobolName(), usedNestedTypes);
        usedNestedTypes.add(subViewName);
        subGroupsToEmit.add(child);
        subGroupNames.add(subViewName);
        boolean childIsDynamic = !OffsetExpr.relative(rootGroup, child).isConstant();
        subGroupDynamicSpecs.add(
            childIsDynamic
                ? new DynamicSubViewSpec(group, viewName, isRoot, isDynamic, dims)
                : null);

        String getter =
            NamingUtil.resolveUniqueViewMethodName("get", child.cobolName(), usedMembers);
        usedMembers.add(getter);
        out.append('\n');
        out.append(i1)
            .append("public ")
            .append(subViewName)
            .append(' ')
            .append(getter)
            .append('(')
            .append(paramList)
            .append(") {\n");
        if (childIsDynamic) {
          StringBuilder ctorArgs = new StringBuilder("this._buf");
          if (isDynamic) {
            ctorArgs.append(", this");
          } else if (!isRoot) {
            ctorArgs.append(", this._offset");
          }
          ctorArgs.append(", this._rootOffset, this._encoding");
          for (int i = 0; i < dims.size(); i++) {
            OccursDimension dim = dims.get(i);
            String maxExpr = emitViewOccursLimitExpr(dim, rootGroup);
            ctorArgs
                .append(", checkIndex(idx")
                .append(i + 1)
                .append(", ")
                .append(maxExpr)
                .append(", ")
                .append(CodegenHelpers.escapeJavaString(child.cobolName()))
                .append(')');
          }
          out.append(i2)
              .append("return new ")
              .append(subViewName)
              .append('(')
              .append(ctorArgs)
              .append(");\n");
        } else {
          String offExpr = buildRelativeOffsetExpr(child, group, dims, rootGroup, selfOffExpr);
          out.append(i2)
              .append("return new ")
              .append(subViewName)
              .append("(this._buf, ")
              .append(offExpr)
              .append(
                  trackRootOffset
                      ? ", this._rootOffset, this._encoding);\n"
                      : ", this._encoding);\n");
        }
        out.append(i1).append("}\n");
      } else {
        String offExpr = buildRelativeOffsetExpr(child, group, dims, rootGroup, selfOffExpr);
        String javaType = elementaryJavaType(child);
        String getter =
            NamingUtil.resolveUniqueViewMethodName("get", child.cobolName(), usedMembers);
        usedMembers.add(getter);
        String setter =
            NamingUtil.resolveUniqueViewMethodName("set", child.cobolName(), usedMembers);
        usedMembers.add(setter);

        String readExpr = readFieldFromViewBuf(child, offExpr);
        out.append('\n');
        out.append(i1)
            .append("public ")
            .append(javaType)
            .append(' ')
            .append(getter)
            .append('(')
            .append(paramList)
            .append(") {\n");
        out.append(i2).append("return ").append(readExpr).append(";\n");
        out.append(i1).append("}\n");

        String setterParams =
            paramList.isEmpty() ? javaType + " value" : paramList + ", " + javaType + " value";
        out.append('\n');
        out.append(i1)
            .append("public void ")
            .append(setter)
            .append('(')
            .append(setterParams)
            .append(") {\n");
        out.append(i2).append(writeFieldToViewBuf(child, offExpr, "value", false)).append('\n');
        out.append(i1).append("}\n");

        for (ResolvedConditionName cond : child.conditionNames()) {
          emitConditionHelpers(
              out,
              i1,
              i2,
              child,
              cond,
              javaType,
              getter,
              setter,
              null,
              paramList,
              argList,
              usedMembers,
              needsCollation);
        }
      }
    }

    for (ResolvedDataItem filler : fillerWithConditions) {
      int localDims = filler.dimensions().size() - parentDimCount;
      List<OccursDimension> dims =
          localDims > 0
              ? filler.dimensions().subList(parentDimCount, filler.dimensions().size())
              : List.of();
      String paramList = buildIndexParams(dims);
      OccursDimension extOdo = findExternalOdo(filler, group, dims, rootGroup);
      if (extOdo != null) {
        String extName =
            extOdo.dependingOnItem() != null
                ? extOdo.dependingOnItem().cobolName()
                : extOdo.dependingOnRef().name();
        String throwStmt =
            "throw new java.lang.UnsupportedOperationException("
                + CodegenHelpers.escapeJavaString(
                    "Dynamic offset for '"
                        + filler.cobolName()
                        + "' requires external DEPENDING ON item '"
                        + extName
                        + "' unavailable in standalone view "
                        + viewName)
                + ");";
        emitUnsupportedConditionStubs(
            out, i1, i2, filler.conditionNames(), paramList, throwStmt, usedMembers);
        continue;
      }
      if (!dims.isEmpty()) {
        needsCheckIndex[0] = true;
      }
      String offExpr = buildRelativeOffsetExpr(filler, group, dims, rootGroup, selfOffExpr);
      if (filler.isGroup()) {
        for (ResolvedConditionName cond : filler.conditionNames()) {
          emitGroupConditionHelpers(
              out,
              i1,
              i2,
              rootGroup,
              filler,
              viewName,
              cond,
              offExpr,
              paramList,
              usedMembers,
              needsCollation);
        }
      } else {
        String javaType = elementaryJavaType(filler);
        for (ResolvedConditionName cond : filler.conditionNames()) {
          emitConditionHelpers(
              out,
              i1,
              i2,
              filler,
              cond,
              javaType,
              null,
              null,
              offExpr,
              paramList,
              "",
              usedMembers,
              needsCollation);
        }
      }
    }

    for (ResolvedConditionName cond : group.conditionNames()) {
      emitGroupConditionHelpers(
          out,
          i1,
          i2,
          rootGroup,
          group,
          viewName,
          cond,
          selfOffExpr,
          "",
          usedMembers,
          needsCollation);
    }

    for (int i = 0; i < subGroupsToEmit.size(); i++) {
      ResolvedDataItem subGroup = subGroupsToEmit.get(i);
      String subViewName = subGroupNames.get(i);
      Set<String> childEnclosing = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
      childEnclosing.addAll(enclosingTypeNames);
      childEnclosing.add(subViewName);
      // Fixed sub-views receive a slice shifted by their static base offset; variably located
      // sub-views resolve their live offset lazily from the root buffer.
      emitViewClass(
          out,
          rootGroup,
          subGroup,
          subViewName,
          false,
          trackRootOffset,
          subGroupDynamicSpecs.get(i),
          i1,
          subGroup.dimensions().size(),
          childEnclosing);
    }
    for (String stubName : stubSubGroupNames) {
      out.append('\n');
      out.append(i1)
          .append("public static final class ")
          .append(stubName)
          .append(" {\n")
          .append(i2)
          .append("private ")
          .append(stubName)
          .append("() {}\n")
          .append(i1)
          .append("}\n");
    }

    if (needsCollation[0]) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
      out.append('\n');
      out.append(i1).append("private CblCollation _collation;\n\n");
      out.append(i1).append("private CblCollation _collation() {\n");
      out.append(i2).append("CblCollation c = this._collation;\n");
      out.append(i2).append("if (c == null) {\n");
      out.append(i3)
          .append("c = ")
          .append(em.emitCollationInitExpr("this._encoding"))
          .append(";\n");
      out.append(i3).append("this._collation = c;\n");
      out.append(i2).append("}\n");
      out.append(i2).append("return c;\n");
      out.append(i1).append("}\n");
    }

    if (needsCheckIndex[0]) {
      out.append('\n');
      out.append(i1).append("private static int checkIndex(int idx, int max, String name) {\n");
      out.append(i2).append("if (idx < 1 || idx > max) {\n");
      out.append(i3)
          .append(
              "throw new java.lang.IndexOutOfBoundsException(\"Index \" + idx + \" out of bounds"
                  + " [1..\" + max + \"] for \" + name);\n");
      out.append(i2).append("}\n");
      out.append(i2).append("return idx - 1;\n");
      out.append(i1).append("}\n");
    }

    out.append(indent).append("}\n");
  }

  private void emitRootViewNumericInit(
      StringBuilder out, String indent, ResolvedDataItem rootGroup, boolean trackRootOffset) {
    if (!subtreeNeedsNumericInit(rootGroup, rootGroup)) {
      return;
    }
    if (trackRootOffset) {
      // Initialize internal ODO objects before any dynamic offset or loop reads them.
      Set<ResolvedDataItem> odoObjs = Collections.newSetFromMap(new IdentityHashMap<>());
      JavaCodeGenerator.Emitter.collectOdoObjects(rootGroup, odoObjs);
      for (ResolvedDataItem dep : odoObjs) {
        if (JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dep)
            && !dep.isString()
            && !dep.isObjectRef()
            && dep.relativeOffsetExpr().isConstant()
            && dep.dimensions().isEmpty()) {
          int relOff = dep.byteOffset() - rootGroup.byteOffset();
          out.append(indent)
              .append(
                  em.emitWriteNumericToBufStmt(
                      dep, "this._buf", String.valueOf(relOff), defaultZeroExpr(dep)))
              .append('\n');
        }
      }
    }
    emitViewInitNode(out, indent, rootGroup, rootGroup, "0", 0, false);
  }

  private void emitViewInitNode(
      StringBuilder out,
      String indent,
      ResolvedDataItem rootGroup,
      ResolvedDataItem item,
      String offExpr,
      int loopDepth,
      boolean insideVariableElementTable) {
    if (item.isRedefines()
        || (!item.isGroup() && item.isString())
        || item.isObjectRef()
        || !subtreeNeedsNumericInit(item, rootGroup)) {
      return;
    }
    if (item.ast().occurs() != null) {
      OccursDimension dim = item.dimensions().getLast();
      if (dim.hasVariableElementLength()
          && findExternalOdo(dim.elementLengthExpr(), rootGroup) != null) {
        return;
      }
      boolean boundToActive =
          dim.isVariable()
              && (JavaCodeGenerator.Emitter.hasVariablyLocatedSiblingAfter(item)
                  || insideVariableElementTable);
      String limitExpr;
      if (boundToActive) {
        if (dim.dependingOnItem() != null
            && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
          limitExpr = emitViewOccursLimitExpr(dim, rootGroup);
        } else {
          return;
        }
      } else {
        limitExpr = String.valueOf(dim.maxTimes());
      }
      String strideExpr =
          dim.hasVariableElementLength()
              ? emitViewLengthExpr(dim.elementLengthExpr(), rootGroup)
              : String.valueOf(dim.elementStride());
      String idxVar = "_i" + loopDepth;
      out.append(indent)
          .append("for (int ")
          .append(idxVar)
          .append(" = 0; ")
          .append(idxVar)
          .append(" < ")
          .append(limitExpr)
          .append("; ")
          .append(idxVar)
          .append("++) {\n");
      String elemOff =
          JavaCodeGenerator.Emitter.addOffsetExpr(
              offExpr, strideExpr.equals("1") ? idxVar : "(" + idxVar + " * " + strideExpr + ")");
      emitViewInitBody(
          out,
          indent + "    ",
          rootGroup,
          item,
          elemOff,
          loopDepth + 1,
          insideVariableElementTable || dim.hasVariableElementLength());
      out.append(indent).append("}\n");
    } else {
      emitViewInitBody(
          out, indent, rootGroup, item, offExpr, loopDepth, insideVariableElementTable);
    }
  }

  private void emitViewInitBody(
      StringBuilder out,
      String indent,
      ResolvedDataItem rootGroup,
      ResolvedDataItem item,
      String offExpr,
      int loopDepth,
      boolean insideVariableElementTable) {
    if (item.isGroup()) {
      for (ResolvedDataItem child : item.children()) {
        if (child.isRedefines() || findExternalOdo(child.relativeOffsetExpr(), rootGroup) != null) {
          continue;
        }
        String childOff =
            child.relativeOffsetExpr().isConstant()
                ? JavaCodeGenerator.Emitter.addOffset(
                    offExpr, child.byteOffset() - item.byteOffset())
                : JavaCodeGenerator.Emitter.addOffsetExpr(
                    offExpr, emitViewLengthExpr(child.relativeOffsetExpr(), rootGroup));
        emitViewInitNode(
            out, indent, rootGroup, child, childOff, loopDepth, insideVariableElementTable);
      }
      return;
    }
    out.append(indent)
        .append(em.emitWriteNumericToBufStmt(item, "this._buf", offExpr, defaultZeroExpr(item)))
        .append('\n');
  }

  private boolean subtreeNeedsNumericInit(ResolvedDataItem node, ResolvedDataItem rootGroup) {
    if (node.isRedefines() || (!node.isGroup() && node.isString()) || node.isObjectRef()) {
      return false;
    }
    if (!node.isGroup()) {
      return true;
    }
    for (ResolvedDataItem child : node.children()) {
      if (child.isRedefines() || findExternalOdo(child.relativeOffsetExpr(), rootGroup) != null) {
        continue;
      }
      if (child.ast().occurs() != null) {
        OccursDimension dim = child.dimensions().getLast();
        if (dim.hasVariableElementLength()
            && findExternalOdo(dim.elementLengthExpr(), rootGroup) != null) {
          continue;
        }
      }
      if (subtreeNeedsNumericInit(child, rootGroup)) {
        return true;
      }
    }
    return false;
  }

  private String defaultZeroExpr(ResolvedDataItem item) {
    return switch (item.javaType()) {
      case LONG -> "0L";
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield CodegenHelpers.zeroBigDecimalExpr(item.fractionalDigits());
      }
      case FLOAT -> "0.0f";
      case DOUBLE -> "0.0d";
      case INT -> "1";
      default -> "0L";
    };
  }

  private static void emitUnsupportedConditionStubs(
      StringBuilder out,
      String i1,
      String i2,
      List<ResolvedConditionName> conditions,
      String paramList,
      String throwStmt,
      Set<String> usedMembers) {
    for (ResolvedConditionName cond : conditions) {
      String isName = NamingUtil.resolveUniqueViewMethodName("is", cond.cobolName(), usedMembers);
      usedMembers.add(isName);
      out.append('\n');
      out.append(i1)
          .append("public boolean ")
          .append(isName)
          .append('(')
          .append(paramList)
          .append(") {\n");
      out.append(i2).append(throwStmt).append('\n');
      out.append(i1).append("}\n");
      if (cond.values().getFirst().high() == null) {
        String setName =
            NamingUtil.resolveUniqueViewMethodName("set", cond.cobolName(), usedMembers);
        usedMembers.add(setName);
        out.append('\n');
        out.append(i1)
            .append("public void ")
            .append(setName)
            .append('(')
            .append(paramList)
            .append(") {\n");
        out.append(i2).append(throwStmt).append('\n');
        out.append(i1).append("}\n");
      }
    }
  }

  private void emitConditionHelpers(
      StringBuilder out,
      String i1,
      String i2,
      ResolvedDataItem item,
      ResolvedConditionName cond,
      String javaType,
      String getter,
      String setter,
      String directOffExpr,
      String paramList,
      String argList,
      Set<String> usedMembers,
      boolean[] needsCollationFlag) {
    Alphabet alpha = em.program.resolvedCollatingAlphabet();
    boolean hasNonNative = alpha != null && alpha.kind() != Alphabet.Kind.NATIVE;
    boolean hasCustom = alpha != null && alpha.kind() == Alphabet.Kind.CUSTOM;
    boolean needsCollation = false;
    if ("String".equals(javaType)) {
      for (ConditionValue cv : cond.values()) {
        boolean numericEditedRange =
            cv.high() != null
                && item.isNumericEdited()
                && isNumericOrZeroLiteral(cv.low())
                && isNumericOrZeroLiteral(cv.high());
        if ((cv.high() != null && !numericEditedRange)
            || hasCustom
            || (hasNonNative
                && (isHighOrLow(cv.low()) || (cv.high() != null && isHighOrLow(cv.high()))))) {
          needsCollation = true;
          break;
        }
      }
    }

    String isName = NamingUtil.resolveUniqueViewMethodName("is", cond.cobolName(), usedMembers);
    usedMembers.add(isName);
    out.append('\n');
    out.append(i1)
        .append("public boolean ")
        .append(isName)
        .append('(')
        .append(paramList)
        .append(") {\n");
    String readExpr =
        getter != null ? getter + "(" + argList + ")" : readFieldFromViewBuf(item, directOffExpr);
    out.append(i2).append(javaType).append(" _v = ").append(readExpr).append(";\n");
    String colExpr = null;
    if (needsCollation) {
      needsCollationFlag[0] = true;
      em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
      out.append(i2).append("CblCollation _col = this._collation();\n");
      colExpr = "_col";
    }
    List<String> checks = new ArrayList<>(cond.values().size());
    for (ConditionValue cv : cond.values()) {
      checks.add(
          emitConditionValueCheck(item, javaType, "_v", cv, colExpr, hasNonNative, hasCustom));
    }
    out.append(i2).append("return ").append(String.join(" || ", checks)).append(";\n");
    out.append(i1).append("}\n");

    ConditionValue first = cond.values().getFirst();
    if (first.high() == null) {
      String setColExpr = null;
      if ("String".equals(javaType) && hasNonNative && isHighOrLow(first.low())) {
        needsCollationFlag[0] = true;
        em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
        setColExpr = "this._collation()";
      }
      String litExpr = literalToJavaExpr(item, javaType, first.low(), setColExpr, hasNonNative);
      if (litExpr != null) {
        String setName =
            NamingUtil.resolveUniqueViewMethodName("set", cond.cobolName(), usedMembers);
        usedMembers.add(setName);
        out.append('\n');
        out.append(i1)
            .append("public void ")
            .append(setName)
            .append('(')
            .append(paramList)
            .append(") {\n");
        if (setter != null) {
          String callArgs = argList.isEmpty() ? litExpr : argList + ", " + litExpr;
          out.append(i2).append(setter).append('(').append(callArgs).append(");\n");
        } else {
          out.append(i2)
              .append(writeFieldToViewBuf(item, directOffExpr, litExpr, true))
              .append('\n');
        }
        out.append(i1).append("}\n");
      }
    }
  }

  private static void collectVisibleChildren(
      ResolvedDataItem group,
      List<ResolvedDataItem> out,
      List<ResolvedDataItem> fillerWithConditions) {
    for (ResolvedDataItem child : group.children()) {
      if (child.isFiller()) {
        if (!child.conditionNames().isEmpty()) {
          fillerWithConditions.add(child);
        }
        if (child.isGroup()) {
          collectVisibleChildren(child, out, fillerWithConditions);
        }
        continue;
      }
      out.add(child);
    }
  }

  private void emitGroupConditionHelpers(
      StringBuilder out,
      String i1,
      String i2,
      ResolvedDataItem rootGroup,
      ResolvedDataItem group,
      String viewName,
      ResolvedConditionName cond,
      String offExpr,
      String paramList,
      Set<String> usedMembers,
      boolean[] needsCollationFlag) {
    boolean dynamicGroup = group.hasVariableElementLength();
    OccursDimension extOdo =
        dynamicGroup ? findExternalOdo(group.elementLengthExpr(), rootGroup) : null;
    if (extOdo != null) {
      String extName =
          extOdo.dependingOnItem() != null
              ? extOdo.dependingOnItem().cobolName()
              : extOdo.dependingOnRef().name();
      String throwStmt =
          "throw new java.lang.UnsupportedOperationException("
              + CodegenHelpers.escapeJavaString(
                  "Dynamic length for condition '"
                      + cond.cobolName()
                      + "' on '"
                      + group.cobolName()
                      + "' requires external DEPENDING ON item '"
                      + extName
                      + "' unavailable in standalone view "
                      + viewName)
              + ");";
      emitUnsupportedConditionStubs(out, i1, i2, List.of(cond), paramList, throwStmt, usedMembers);
      return;
    }

    em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
    String readLenExpr =
        dynamicGroup
            ? emitViewLengthExpr(group.elementLengthExpr(), rootGroup)
            : String.valueOf(group.byteLength());
    String writeLenExpr =
        dynamicGroup && !JavaCodeGenerator.Emitter.hasFollowingNonsubordinateSibling(group)
            ? emitViewLengthExpr(group.elementLengthExpr(), rootGroup, group)
            : readLenExpr;

    Alphabet alpha = em.program.resolvedCollatingAlphabet();
    boolean hasNonNative = alpha != null && alpha.kind() != Alphabet.Kind.NATIVE;
    boolean hasCustom = alpha != null && alpha.kind() == Alphabet.Kind.CUSTOM;
    boolean needsCollation = dynamicGroup || hasCustom;
    if (!needsCollation) {
      for (ConditionValue cv : cond.values()) {
        if (cv.high() != null || (hasNonNative && isHighOrLow(cv.low()))) {
          needsCollation = true;
          break;
        }
      }
    }

    String isName = NamingUtil.resolveUniqueViewMethodName("is", cond.cobolName(), usedMembers);
    usedMembers.add(isName);
    out.append('\n');
    out.append(i1)
        .append("public boolean ")
        .append(isName)
        .append('(')
        .append(paramList)
        .append(") {\n");
    out.append(i2)
        .append("String _v = CblCodec.getAlpha(this._buf, ")
        .append(offExpr)
        .append(", ")
        .append(readLenExpr)
        .append(", this._encoding);\n");
    String colExpr = null;
    if (needsCollation) {
      needsCollationFlag[0] = true;
      em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
      out.append(i2).append("CblCollation _col = this._collation();\n");
      colExpr = "_col";
    }
    List<String> checks = new ArrayList<>(cond.values().size());
    for (ConditionValue cv : cond.values()) {
      if (dynamicGroup) {
        checks.add(emitDynamicGroupConditionValueCheck("_v", cv, colExpr));
      } else {
        checks.add(
            emitConditionValueCheck(group, "String", "_v", cv, colExpr, hasNonNative, hasCustom));
      }
    }
    out.append(i2).append("return ").append(String.join(" || ", checks)).append(";\n");
    out.append(i1).append("}\n");

    ConditionValue first = cond.values().getFirst();
    if (first.high() == null) {
      String setColExpr = null;
      if (hasNonNative && isHighOrLow(first.low())) {
        needsCollationFlag[0] = true;
        em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
        setColExpr = "this._collation()";
      }
      String litExpr = literalToJavaExpr(group, "String", first.low(), setColExpr, hasNonNative);
      if (litExpr != null) {
        String setName =
            NamingUtil.resolveUniqueViewMethodName("set", cond.cobolName(), usedMembers);
        usedMembers.add(setName);
        out.append('\n');
        out.append(i1)
            .append("public void ")
            .append(setName)
            .append('(')
            .append(paramList)
            .append(") {\n");
        out.append(i2)
            .append("CblCodec.putAlpha(this._buf, ")
            .append(offExpr)
            .append(", ")
            .append(writeLenExpr)
            .append(", ")
            .append(litExpr)
            .append(", this._encoding);\n");
        out.append(i1).append("}\n");
      }
    }
  }

  private String emitDynamicGroupConditionValueCheck(
      String varName, ConditionValue cv, String colExpr) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
    if (cv.high() == null) {
      return "(" + emitDynamicGroupAlphaCmp(varName, cv.low(), colExpr) + " == 0)";
    }
    return "("
        + emitDynamicGroupAlphaCmp(varName, cv.low(), colExpr)
        + " >= 0 && "
        + emitDynamicGroupAlphaCmp(varName, cv.high(), colExpr)
        + " <= 0)";
  }

  private String emitDynamicGroupAlphaCmp(String varName, Literal lit, String colExpr) {
    if (lit instanceof FigurativeLiteral fig) {
      if (fig.kind() == FigurativeKind.SPACE) {
        return "CblData.cmpAlpha(" + varName + ", \"\", " + colExpr + ")";
      }
      String pat =
          switch (fig.kind()) {
            case ZERO -> "\"0\"";
            case QUOTE -> "\"\\\"\"";
            case HIGH_VALUE -> "String.valueOf(" + colExpr + ".highValue())";
            case LOW_VALUE -> "String.valueOf(" + colExpr + ".lowValue())";
            case ALL ->
                CodegenHelpers.escapeJavaString(
                    fig.allLiteral() == null || fig.allLiteral().isEmpty()
                        ? " "
                        : fig.allLiteral());
            default -> "\" \"";
          };
      return "CblData.cmpAlphaToFigurative(" + varName + ", " + pat + ", " + colExpr + ")";
    }
    String litStr =
        lit instanceof StringLiteral s
            ? CodegenHelpers.escapeJavaString(s.value())
            : CodegenHelpers.escapeJavaString(((NumericLiteral) lit).value().toPlainString());
    return "CblData.cmpAlpha(" + varName + ", " + litStr + ", " + colExpr + ")";
  }

  private String emitConditionValueCheck(
      ResolvedDataItem item,
      String javaType,
      String varName,
      ConditionValue cv,
      String colExpr,
      boolean hasNonNative,
      boolean hasCustom) {
    if ("String".equals(javaType)
        && item.isNumericEdited()
        && isNumericOrZeroLiteral(cv.low())
        && (cv.high() == null || isNumericOrZeroLiteral(cv.high()))) {
      if (cv.high() == null) {
        String mask = item.effectiveEditMask();
        BigDecimal targetVal =
            cv.low() instanceof NumericLiteral num ? num.value() : BigDecimal.ZERO;
        String formatted = CblEdit.formatNumericEdited(targetVal, mask, item.isBlankWhenZero());
        BigDecimal roundTripped = CblEdit.deeditNumeric(formatted, mask);
        if (roundTripped.compareTo(targetVal) != 0) {
          return "false";
        }
        String escaped = CodegenHelpers.escapeJavaString(formatted);
        if (hasCustom && colExpr != null) {
          return "(" + colExpr + ".compare(" + varName + ", " + escaped + ") == 0)";
        }
        return "java.util.Objects.equals(" + varName + ", " + escaped + ")";
      }
      em.useImport(JavaCodeGenerator.IMPORT_CBL_EDIT);
      em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
      return "CblEdit.isNumericEditedInRange("
          + varName
          + ", "
          + CodegenHelpers.escapeJavaString(item.effectiveEditMask())
          + ", "
          + item.isBlankWhenZero()
          + ", "
          + toBigDecimalExpr(cv.low())
          + ", "
          + toBigDecimalExpr(cv.high())
          + ")";
    }

    String lowExpr = literalToJavaExpr(item, javaType, cv.low(), colExpr, hasNonNative);
    if (lowExpr == null) {
      return "false";
    }
    if (cv.high() == null) {
      return switch (javaType) {
        case "String" -> {
          String target = padOrTrimForAlphaCond(item, cv.low(), lowExpr);
          if (hasCustom && colExpr != null) {
            yield "(" + colExpr + ".compare(" + varName + ", " + target + ") == 0)";
          }
          yield "java.util.Objects.equals(" + varName + ", " + target + ")";
        }
        case "BigDecimal" -> varName + ".compareTo(" + lowExpr + ") == 0";
        default -> varName + " == " + lowExpr;
      };
    }
    String highExpr = literalToJavaExpr(item, javaType, cv.high(), colExpr, hasNonNative);
    if (highExpr == null) {
      return "false";
    }
    return switch (javaType) {
      case "String" -> {
        String lo = padOrTrimForAlphaCond(item, cv.low(), lowExpr);
        String hi = padOrTrimForAlphaCond(item, cv.high(), highExpr);
        yield "("
            + colExpr
            + ".compare("
            + varName
            + ", "
            + lo
            + ") >= 0 && "
            + colExpr
            + ".compare("
            + varName
            + ", "
            + hi
            + ") <= 0)";
      }
      case "BigDecimal" ->
          "("
              + varName
              + ".compareTo("
              + lowExpr
              + ") >= 0 && "
              + varName
              + ".compareTo("
              + highExpr
              + ") <= 0)";
      default -> "(" + varName + " >= " + lowExpr + " && " + varName + " <= " + highExpr + ")";
    };
  }

  private static boolean isNumericOrZeroLiteral(Literal lit) {
    return lit instanceof NumericLiteral
        || (lit instanceof FigurativeLiteral fig && fig.kind() == FigurativeKind.ZERO);
  }

  private static boolean isHighOrLow(Literal lit) {
    return lit instanceof FigurativeLiteral fig
        && (fig.kind() == FigurativeKind.HIGH_VALUE || fig.kind() == FigurativeKind.LOW_VALUE);
  }

  private static String toBigDecimalExpr(Literal lit) {
    if (lit instanceof NumericLiteral num) {
      return "new BigDecimal(" + CodegenHelpers.escapeJavaString(num.value().toPlainString()) + ")";
    }
    return "BigDecimal.ZERO";
  }

  private static int alphaConditionWidth(ResolvedDataItem item) {
    return item.isGroup() ? item.byteLength() : item.length();
  }

  private String padOrTrimForAlphaCond(ResolvedDataItem item, Literal lit, String rawExpr) {
    if (lit instanceof StringLiteral sLit) {
      String val = sLit.value();
      int width = alphaConditionWidth(item);
      if (val.length() != width) {
        return item.isJustifiedRight()
            ? CodegenHelpers.fitStringLiteralRightExpr(val, width)
            : CodegenHelpers.fitStringLiteralExpr(val, width);
      }
      return rawExpr;
    }
    return rawExpr;
  }

  private String literalToJavaExpr(
      ResolvedDataItem item, String javaType, Literal lit, String colExpr, boolean hasNonNative) {
    return switch (javaType) {
      case "String" -> {
        int width = alphaConditionWidth(item);
        if (item.isNumericEdited() && isNumericOrZeroLiteral(lit)) {
          BigDecimal bd = lit instanceof NumericLiteral n ? n.value() : BigDecimal.ZERO;
          yield CodegenHelpers.escapeJavaString(
              CblEdit.formatNumericEdited(bd, item.effectiveEditMask(), item.isBlankWhenZero()));
        }
        yield switch (lit) {
          case StringLiteral s -> CodegenHelpers.escapeJavaString(s.value());
          case NumericLiteral n -> CodegenHelpers.escapeJavaString(n.value().toPlainString());
          case FigurativeLiteral fig ->
              switch (fig.kind()) {
                case SPACE -> CodegenHelpers.repeatedCharExpr(' ', width);
                case ZERO -> CodegenHelpers.repeatedCharExpr('0', width);
                case QUOTE -> CodegenHelpers.repeatedCharExpr('"', width);
                case HIGH_VALUE -> {
                  if (hasNonNative && colExpr != null) {
                    yield width == 1
                        ? "String.valueOf(" + colExpr + ".highValue())"
                        : colExpr + ".highValueString(" + width + ")";
                  }
                  String chExpr = "String.valueOf(this._encoding.decodeByte((byte) 0xFF))";
                  yield width == 1 ? chExpr : chExpr + ".repeat(" + width + ")";
                }
                case LOW_VALUE -> {
                  if (hasNonNative && colExpr != null) {
                    yield width == 1
                        ? "String.valueOf(" + colExpr + ".lowValue())"
                        : colExpr + ".lowValueString(" + width + ")";
                  }
                  String chExpr = "String.valueOf(this._encoding.decodeByte((byte) 0x00))";
                  yield width == 1 ? chExpr : chExpr + ".repeat(" + width + ")";
                }
                case ALL -> {
                  String pat = fig.allLiteral();
                  if (pat == null || pat.isEmpty()) {
                    yield CodegenHelpers.repeatedCharExpr(' ', width);
                  }
                  yield CodegenHelpers.repeatedStringExpr(pat, width);
                }
                case NULL -> null;
              };
        };
      }
      case "long" ->
          switch (lit) {
            case NumericLiteral n -> {
              long lv = n.value().toBigIntegerExact().longValueExact();
              yield lv == Long.MIN_VALUE ? "Long.MIN_VALUE" : lv + "L";
            }
            case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> "0L";
            default -> null;
          };
      case "BigDecimal" -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield switch (lit) {
          case NumericLiteral n ->
              "new BigDecimal(" + CodegenHelpers.escapeJavaString(n.value().toPlainString()) + ")";
          case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> "BigDecimal.ZERO";
          default -> null;
        };
      }
      case "float" ->
          switch (lit) {
            case NumericLiteral n -> CodegenHelpers.safeFloatLiteralExpr(n.value());
            case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> "0.0f";
            default -> null;
          };
      case "double" ->
          switch (lit) {
            case NumericLiteral n -> CodegenHelpers.safeDoubleLiteralExpr(n.value());
            case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> "0.0d";
            default -> null;
          };
      default -> null;
    };
  }

  private String readFieldFromViewBuf(ResolvedDataItem item, String offExpr) {
    if (item.isString()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      return "CblCodec.getAlpha(this._buf, "
          + offExpr
          + ", "
          + item.byteLength()
          + ", this._encoding)";
    }
    return em.emitBufferReadExpr(item, "this._buf", offExpr);
  }

  private String writeFieldToViewBuf(
      ResolvedDataItem item, String offExpr, String valExpr, boolean knownNonNull) {
    if (item.isString()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      String nonNullVal = knownNonNull ? valExpr : valExpr + " == null ? \"\" : " + valExpr;
      String fitted;
      if (item.isJustifiedRight()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        fitted = "CblData.fixAlphaRight(" + nonNullVal + ", " + item.length() + ")";
      } else {
        fitted = nonNullVal;
      }
      return "CblCodec.putAlpha(this._buf, "
          + offExpr
          + ", "
          + item.byteLength()
          + ", "
          + fitted
          + ", this._encoding);";
    }
    String rawExpr =
        !knownNonNull && item.javaType() == JavaTypeKind.BIG_DECIMAL
            ? valExpr + " == null ? BigDecimal.ZERO : " + valExpr
            : valExpr;
    String kind = numericKindName(item.javaType());
    String fittedVal = em.subprogramEmitter.fitNumericExpr(item, rawExpr, kind);
    return em.emitWriteNumericToBufStmt(item, "this._buf", offExpr, fittedVal);
  }

  private static String numericKindName(JavaTypeKind javaType) {
    return switch (javaType) {
      case LONG -> "long";
      case BIG_DECIMAL -> "BigDecimal";
      case FLOAT -> "float";
      case DOUBLE -> "double";
      case INT -> "int";
      default -> "long";
    };
  }

  private String elementaryJavaType(ResolvedDataItem item) {
    if (item.isString()) {
      return "String";
    }
    return switch (item.javaType()) {
      case LONG -> "long";
      case BIG_DECIMAL -> {
        em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
        yield "BigDecimal";
      }
      case FLOAT -> "float";
      case DOUBLE -> "double";
      case INT -> "int";
      default -> "String";
    };
  }

  private static String buildIndexParams(List<OccursDimension> dims) {
    if (dims.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < dims.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append("int idx").append(i + 1);
    }
    return sb.toString();
  }

  private static String buildIndexArgs(List<OccursDimension> dims) {
    if (dims.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < dims.size(); i++) {
      if (i > 0) {
        sb.append(", ");
      }
      sb.append("idx").append(i + 1);
    }
    return sb.toString();
  }

  private void appendPathOffsetTerms(
      StringBuilder sb,
      ResolvedDataItem parentGroup,
      ResolvedDataItem child,
      ResolvedDataItem rootGroup) {
    OffsetExpr pathOff = OffsetExpr.relative(parentGroup, child);
    if (pathOff instanceof OffsetExpr.Constant(int relOff)) {
      if (relOff != 0) {
        sb.append(" + ").append(relOff);
      }
    } else {
      for (OffsetExpr.Step step : ((OffsetExpr.Dynamic) pathOff).steps()) {
        if (!(step.relativeOffset() instanceof LengthExpr.Constant c && c.bytes() == 0)) {
          sb.append(" + ").append(emitViewLengthExpr(step.relativeOffset(), rootGroup));
        }
      }
    }
  }

  private String buildDynamicSubViewOffsetExpr(
      ResolvedDataItem child,
      ResolvedDataItem parentGroup,
      List<OccursDimension> localDims,
      ResolvedDataItem rootGroup,
      String baseExpr) {
    StringBuilder sb = new StringBuilder(baseExpr);
    appendPathOffsetTerms(sb, parentGroup, child, rootGroup);
    for (int i = 0; i < localDims.size(); i++) {
      OccursDimension dim = localDims.get(i);
      String strideExpr =
          dim.hasVariableElementLength()
              ? emitViewLengthExpr(dim.elementLengthExpr(), rootGroup)
              : String.valueOf(dim.elementStride());
      sb.append(" + ");
      if ("1".equals(strideExpr)) {
        sb.append("this._idx").append(i);
      } else {
        sb.append("(this._idx").append(i).append(" * ").append(strideExpr).append(')');
      }
    }
    return sb.toString();
  }

  private String buildRelativeOffsetExpr(
      ResolvedDataItem child,
      ResolvedDataItem parentGroup,
      List<OccursDimension> localDims,
      ResolvedDataItem rootGroup,
      String baseExpr) {
    StringBuilder sb = new StringBuilder(baseExpr);
    appendPathOffsetTerms(sb, parentGroup, child, rootGroup);
    for (int i = 0; i < localDims.size(); i++) {
      OccursDimension dim = localDims.get(i);
      String maxExpr = emitViewOccursLimitExpr(dim, rootGroup);
      String strideExpr =
          dim.hasVariableElementLength()
              ? emitViewLengthExpr(dim.elementLengthExpr(), rootGroup)
              : String.valueOf(dim.elementStride());
      sb.append(" + checkIndex(idx")
          .append(i + 1)
          .append(", ")
          .append(maxExpr)
          .append(", ")
          .append(CodegenHelpers.escapeJavaString(child.cobolName()))
          .append(") * ")
          .append(strideExpr);
    }
    return sb.toString();
  }

  private String emitViewLengthExpr(LengthExpr expr, ResolvedDataItem rootGroup) {
    return emitViewLengthExpr(expr, rootGroup, null);
  }

  private String emitViewLengthExpr(
      LengthExpr expr, ResolvedDataItem rootGroup, ResolvedDataItem maxTarget) {
    return JavaCodeGenerator.Emitter.formatLengthExpr(
        expr, null, maxTarget, dim -> emitViewOccursLimitExpr(dim, rootGroup));
  }

  private String emitViewOccursLimitExpr(OccursDimension dim, ResolvedDataItem rootGroup) {
    if (dim.isVariable()
        && dim.dependingOnItem() != null
        && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
      ResolvedDataItem dep = dim.dependingOnItem();
      int depRelOff = dep.byteOffset() - rootGroup.byteOffset();
      String depOff = JavaCodeGenerator.Emitter.addOffset("this._rootOffset", depRelOff);
      String read = em.emitBufferReadExpr(dep, "this._buf", depOff);
      String asLong = em.coerceNumericReadToLong(dep, read);
      return JavaCodeGenerator.Emitter.clampOccursLimitExpr(asLong, dim.maxTimes());
    }
    return String.valueOf(dim.maxTimes());
  }

  private static OccursDimension findExternalOdo(
      ResolvedDataItem child,
      ResolvedDataItem parentGroup,
      List<OccursDimension> localDims,
      ResolvedDataItem rootGroup) {
    OffsetExpr pathOff = OffsetExpr.relative(parentGroup, child);
    if (pathOff instanceof OffsetExpr.Dynamic dyn) {
      for (OffsetExpr.Step step : dyn.steps()) {
        OccursDimension ext = findExternalOdo(step.relativeOffset(), rootGroup);
        if (ext != null) {
          return ext;
        }
      }
    }
    for (OccursDimension dim : localDims) {
      if (dim.hasVariableElementLength()) {
        OccursDimension ext = findExternalOdo(dim.elementLengthExpr(), rootGroup);
        if (ext != null) {
          return ext;
        }
      }
    }
    return null;
  }

  private static OccursDimension findExternalOdo(LengthExpr expr, ResolvedDataItem rootGroup) {
    return switch (expr) {
      case LengthExpr.Constant ignored -> null;
      case LengthExpr.Add(LengthExpr left, LengthExpr right) -> {
        OccursDimension l = findExternalOdo(left, rootGroup);
        yield l != null ? l : findExternalOdo(right, rootGroup);
      }
      case LengthExpr.Max(LengthExpr left, LengthExpr right) -> {
        OccursDimension l = findExternalOdo(left, rootGroup);
        yield l != null ? l : findExternalOdo(right, rootGroup);
      }
      case LengthExpr.Occurs(OccursDimension dim, LengthExpr elemLen) -> {
        if (dim.isVariable()
            && (dim.dependingOnItem() == null
                || !JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dim.dependingOnItem()))) {
          yield dim;
        }
        yield findExternalOdo(elemLen, rootGroup);
      }
    };
  }

  void emitDualCallOverloads(
      StringBuilder out, Map<ResolvedDataItem, String> rootViewNames, boolean isInitial) {
    List<AnalyzedProgram.ResolvedUsingParam> usingParams = em.program.resolvedUsingParams();
    ResolvedDataItem retItem = em.program.resolvedReturningItem();
    if (usingParams.isEmpty() && retItem == null) {
      return;
    }

    List<String> typedParamTypes = new ArrayList<>(usingParams.size());
    List<String> rawParamTypes = new ArrayList<>(usingParams.size());
    for (AnalyzedProgram.ResolvedUsingParam p : usingParams) {
      typedParamTypes.add(erasedJavaType(typedJavaType(p.item(), rootViewNames)));
      rawParamTypes.add(erasedJavaType(rawJavaType(p)));
    }
    boolean sameSignature = typedParamTypes.equals(rawParamTypes);

    emitCallOverload(out, usingParams, retItem, rootViewNames, true, isInitial);
    if (!sameSignature) {
      emitCallOverload(out, usingParams, retItem, rootViewNames, false, isInitial);
    }
  }

  private static String erasedJavaType(String type) {
    int lt = type.indexOf('<');
    String base = lt >= 0 ? type.substring(0, lt) : type;
    if ("dev.cblang.runtime.call.CblObjectRef".equals(base)) {
      return "CblObjectRef";
    }
    return base;
  }

  private void emitCallOverload(
      StringBuilder out,
      List<AnalyzedProgram.ResolvedUsingParam> usingParams,
      ResolvedDataItem retItem,
      Map<ResolvedDataItem, String> rootViewNames,
      boolean typed,
      boolean isInitial) {
    em.useImport(JavaCodeGenerator.IMPORT_CBL_ARG);
    String retType = retItem == null ? "void" : typedJavaType(retItem, rootViewNames);
    if (!typed && retItem != null && !retItem.isObjectRef()) {
      retType = "CblSlice";
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
    }
    out.append('\n');
    out.append("    public ").append(retType).append(" call(");
    for (int i = 0; i < usingParams.size(); i++) {
      if (i > 0) {
        out.append(", ");
      }
      AnalyzedProgram.ResolvedUsingParam p = usingParams.get(i);
      String pType = typed ? typedJavaType(p.item(), rootViewNames) : rawJavaType(p);
      out.append(pType).append(" p").append(i);
    }
    out.append(") {\n");

    StringBuilder argArray = new StringBuilder();
    List<String> prepLines = new ArrayList<>();
    for (int i = 0; i < usingParams.size(); i++) {
      AnalyzedProgram.ResolvedUsingParam p = usingParams.get(i);
      ResolvedDataItem item = p.item();
      String pVar = "p" + i;
      boolean byRef = p.mode() == UsingParam.ParamMode.REFERENCE;
      String argExpr;
      if (item.isObjectRef()) {
        if (byRef) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_OBJECT_REF);
          if (typed) {
            String objType = em.resolvePlainType(item);
            argExpr =
                pVar
                    + " == null ? CblArg.OMITTED : CblArg.objectRef(new CblObjectRef<"
                    + objType
                    + ">("
                    + objType
                    + ".class, "
                    + pVar
                    + "))";
          } else {
            argExpr = pVar + " == null ? CblArg.OMITTED : CblArg.objectRef(" + pVar + ")";
          }
        } else {
          argExpr = "CblArg.byValue(" + pVar + ")";
        }
      } else if (typed && item.isGroup() && rootViewNames.containsKey(item)) {
        argExpr =
            byRef
                ? pVar + " == null ? CblArg.OMITTED : CblArg.byReference(" + pVar + ".slice())"
                : pVar + " == null ? CblArg.OMITTED : CblArg.byContent(" + pVar + ".slice())";
      } else if (!typed) {
        if (byRef) {
          em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
          argExpr = pVar + " == null ? CblArg.OMITTED : CblArg.byReference(" + pVar + ")";
        } else {
          argExpr = rawByValueArgExpr(item, pVar);
        }
      } else {
        argExpr = typedElementaryArgExpr(item, pVar, byRef, i, prepLines);
      }
      if (i > 0) {
        argArray.append(", ");
      }
      argArray.append(argExpr);
    }

    for (String line : prepLines) {
      out.append("        ").append(line).append('\n');
    }
    String argsExpr = usingParams.isEmpty() ? "new CblArg[0]" : "new CblArg[] { " + argArray + " }";
    String target = isInitial ? "new " + em.program.javaClassName() + "(this._cblCtx)" : "this";
    String invokeExpr =
        "this._cblCtx.programRegistry().callDirect("
            + target
            + ", "
            + argsExpr
            + ", "
            + (retItem != null)
            + ")";

    if (retItem == null) {
      out.append("        ").append(invokeExpr).append(";\n");
    } else {
      out.append("        Object _ret = ").append(invokeExpr).append(";\n");
      if (retItem.isObjectRef()) {
        String rt = em.resolvePlainType(retItem);
        String cast = "java.lang.Object".equals(rt) ? "" : "(" + rt + ") ";
        out.append("        return ").append(cast).append("_ret;\n");
      } else if (!typed) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
        out.append("        return (CblSlice) _ret;\n");
      } else if (retItem.isGroup() && rootViewNames.containsKey(retItem)) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
        String vName = rootViewNames.get(retItem);
        out.append("        if (_ret == null) {\n");
        out.append("            return null;\n");
        out.append("        }\n");
        out.append("        CblSlice _rs = (CblSlice) _ret;\n");
        out.append("        return ")
            .append(vName)
            .append(".wrap(_rs.buf(), _rs.offset(), this._cblCtx.encoding());\n");
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
        out.append("        if (_ret == null) {\n");
        out.append("            return ").append(defaultReturnExpr(retItem)).append(";\n");
        out.append("        }\n");
        out.append("        CblSlice _rs = (CblSlice) _ret;\n");
        String prevEnc = em.encodingOverride;
        em.encodingOverride = "this._cblCtx.encoding()";
        try {
          String readExpr;
          if (retItem.isString()) {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
            readExpr =
                "CblCodec.getAlpha(_rs.buf(), _rs.offset(), "
                    + retItem.byteLength()
                    + ", this._cblCtx.encoding())";
          } else {
            readExpr = em.emitBufferReadExpr(retItem, "_rs.buf()", "_rs.offset()");
          }
          out.append("        return ").append(readExpr).append(";\n");
        } finally {
          em.encodingOverride = prevEnc;
        }
      }
    }
    out.append("    }\n");
  }

  private static String defaultReturnExpr(ResolvedDataItem item) {
    if (item.isString() || item.javaType() == JavaTypeKind.BIG_DECIMAL) {
      return "null";
    }
    return switch (item.javaType()) {
      case LONG -> "0L";
      case FLOAT -> "0.0f";
      case DOUBLE -> "0.0d";
      case INT -> "0";
      default -> "null";
    };
  }

  private String typedElementaryArgExpr(
      ResolvedDataItem item, String pVar, boolean byRef, int index, List<String> prepLines) {
    if (!byRef) {
      return rawByValueArgExpr(item, pVar);
    }
    String bufVar = "_ab" + index;
    int len = item.byteLength();
    int bufCap =
        item.recordBuffer() != null ? Math.max(len, item.recordBuffer().byteLength()) : len;
    em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
    if (item.isString()) {
      String argVar = "_arg" + index;
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      String valExpr = pVar;
      if (item.isJustifiedRight()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        valExpr = "CblData.fixAlphaRight(" + pVar + ", " + item.length() + ")";
      }
      prepLines.add("CblArg " + argVar + " = CblArg.OMITTED;");
      prepLines.add("if (" + pVar + " != null) {");
      prepLines.add("    byte[] " + bufVar + " = new byte[" + bufCap + "];");
      prepLines.add("    Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
      prepLines.add(
          "    CblCodec.putAlpha("
              + bufVar
              + ", 0, "
              + len
              + ", "
              + valExpr
              + ", this._cblCtx.encoding());");
      prepLines.add("    " + argVar + " = CblArg.byReference(" + bufVar + ", 0, " + bufCap + ");");
      prepLines.add("}");
      return argVar;
    }
    String prevEnc = em.encodingOverride;
    em.encodingOverride = "this._cblCtx.encoding()";
    try {
      String fitted =
          em.subprogramEmitter.fitNumericExpr(item, pVar, numericKindName(item.javaType()));
      String writeStmt = em.emitWriteNumericToBufStmt(item, bufVar, "0", fitted);
      if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
        String argVar = "_arg" + index;
        prepLines.add("CblArg " + argVar + " = CblArg.OMITTED;");
        prepLines.add("if (" + pVar + " != null) {");
        prepLines.add("    byte[] " + bufVar + " = new byte[" + bufCap + "];");
        prepLines.add("    Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
        prepLines.add("    " + writeStmt);
        prepLines.add(
            "    " + argVar + " = CblArg.byReference(" + bufVar + ", 0, " + bufCap + ");");
        prepLines.add("}");
        return argVar;
      }
      prepLines.add("byte[] " + bufVar + " = new byte[" + bufCap + "];");
      prepLines.add("Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
      prepLines.add(writeStmt);
    } finally {
      em.encodingOverride = prevEnc;
    }
    return "CblArg.byReference(" + bufVar + ", 0, " + bufCap + ")";
  }

  private String rawByValueArgExpr(ResolvedDataItem item, String pVar) {
    if (item.isGroup()) {
      return pVar + " == null ? CblArg.OMITTED : CblArg.byContent(" + pVar + ")";
    }
    return "CblArg.byValue(" + pVar + ")";
  }

  private String typedJavaType(ResolvedDataItem item, Map<ResolvedDataItem, String> rootViewNames) {
    if (item.isObjectRef()) {
      return em.resolvePlainType(item);
    }
    if (item.isGroup()) {
      String view = rootViewNames.get(item);
      if (view != null) {
        return view;
      }
      em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
      return "CblSlice";
    }
    return elementaryJavaType(item);
  }

  private String rawJavaType(AnalyzedProgram.ResolvedUsingParam p) {
    ResolvedDataItem item = p.item();
    if (item.isObjectRef()) {
      if (p.mode() == UsingParam.ParamMode.REFERENCE) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_OBJECT_REF);
        return "CblObjectRef<" + em.resolvePlainType(item) + ">";
      }
      return em.resolvePlainType(item);
    }
    if (p.mode() == UsingParam.ParamMode.VALUE && !item.isGroup()) {
      return elementaryJavaType(item);
    }
    em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
    return "CblSlice";
  }
}
