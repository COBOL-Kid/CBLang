package dev.cblang.codegen;

import dev.cblang.ast.ConditionValue;
import dev.cblang.ast.FigurativeKind;
import dev.cblang.ast.FigurativeLiteral;
import dev.cblang.ast.Literal;
import dev.cblang.ast.NumericLiteral;
import dev.cblang.ast.StringLiteral;
import dev.cblang.ast.UsingParam;
import dev.cblang.semantic.AnalyzedProgram;
import dev.cblang.semantic.JavaTypeKind;
import dev.cblang.semantic.LengthExpr;
import dev.cblang.semantic.NamingUtil;
import dev.cblang.semantic.OccursDimension;
import dev.cblang.semantic.ResolvedConditionName;
import dev.cblang.semantic.ResolvedDataItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    Set<String> used = new HashSet<>(reservedTypeNames);
    for (ResolvedDataItem root : em.program.linkageRootGroups()) {
      String viewName = NamingUtil.resolveUniqueViewClassName(root.cobolName(), used);
      used.add(viewName);
      names.put(root, viewName);
    }
    return names;
  }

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
        Set<String> enclosingTypes = new HashSet<>();
        enclosingTypes.add(em.program.javaClassName());
        enclosingTypes.add(viewName);
        boolean trackRootOffset = hasInternalOdo(root, root);
        emitViewClass(out, root, root, viewName, true, trackRootOffset, "    ", 0, enclosingTypes);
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
      String indent,
      int parentDimCount,
      Set<String> enclosingTypeNames) {
    int maxBytes = group.byteLength();
    out.append('\n');
    out.append(indent).append("public static final class ").append(viewName).append(" {\n");
    String i1 = indent + "    ";
    String i2 = i1 + "    ";
    String i3 = i2 + "    ";

    out.append(i1).append("private final byte[] _buf;\n");
    out.append(i1).append("private final int _offset;\n");
    if (trackRootOffset) {
      out.append(i1).append("private final int _rootOffset;\n");
    }
    out.append(i1).append("private final CblEncoding _encoding;\n\n");

    if (isRoot) {
      out.append(i1).append("public ").append(viewName).append("() {\n");
      out.append(i2).append("this(CblEncoding.ASCII);\n");
      out.append(i1).append("}\n\n");

      out.append(i1).append("public ").append(viewName).append("(CblEncoding encoding) {\n");
      out.append(i2).append("this._encoding = encoding != null ? encoding : CblEncoding.ASCII;\n");
      out.append(i2).append("this._buf = new byte[").append(maxBytes).append("];\n");
      out.append(i2).append("this._offset = 0;\n");
      if (trackRootOffset) {
        out.append(i2).append("this._rootOffset = 0;\n");
      }
      out.append(i2).append("Arrays.fill(this._buf, this._encoding.spaceByte());\n");
      out.append(i1).append("}\n\n");
    }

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

    if (isRoot) {
      out.append(i1).append("public static ").append(viewName).append(" wrap(byte[] buf) {\n");
      out.append(i2).append("return wrap(buf, 0, CblEncoding.ASCII);\n");
      out.append(i1).append("}\n\n");

      out.append(i1)
          .append("public static ")
          .append(viewName)
          .append(" wrap(byte[] buf, int offset, CblEncoding encoding) {\n");
      out.append(i2).append("if (buf == null) {\n");
      out.append(i3).append("throw new IllegalArgumentException(\"buf must not be null\");\n");
      out.append(i2).append("}\n");
      out.append(i2)
          .append("if (offset < 0 || ")
          .append(maxBytes)
          .append(" > buf.length - offset) {\n");
      out.append(i3)
          .append("throw new IndexOutOfBoundsException(\"Buffer slice too small for ")
          .append(viewName)
          .append(": need ")
          .append(maxBytes)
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

    out.append(i1).append("public CblSlice slice() {\n");
    out.append(i2)
        .append("return new CblSlice(this._buf, this._offset, ")
        .append(maxBytes)
        .append(");\n");
    out.append(i1).append("}\n");

    Set<String> usedMembers = new HashSet<>(Set.of("wrap", "bytes", "slice", "checkIndex"));
    Set<String> usedNestedTypes = new HashSet<>(enclosingTypeNames);
    boolean[] needsCheckIndex = {false};

    List<ResolvedDataItem> subGroupsToEmit = new ArrayList<>();
    List<String> subGroupNames = new ArrayList<>();

    for (ResolvedDataItem child : group.children()) {
      if (child.isFiller()) {
        continue;
      }
      int localDims = child.dimensions().size() - parentDimCount;
      List<OccursDimension> dims =
          localDims > 0
              ? child.dimensions().subList(parentDimCount, child.dimensions().size())
              : List.of();
      if (!dims.isEmpty()) {
        needsCheckIndex[0] = true;
      }
      String paramList = buildIndexParams(dims);
      String argList = buildIndexArgs(dims);
      OccursDimension extOdo = findExternalOdo(child, dims, rootGroup);
      if (extOdo != null) {
        String extName =
            extOdo.dependingOnItem() != null
                ? extOdo.dependingOnItem().cobolName()
                : extOdo.dependingOnRef().name();
        String throwStmt =
            "throw new UnsupportedOperationException("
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
          subGroupsToEmit.add(child);
          subGroupNames.add(subViewName);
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
        }
        continue;
      }

      String offExpr = buildRelativeOffsetExpr(child, group, dims, rootGroup);

      if (child.isGroup()) {
        String subViewName =
            NamingUtil.resolveUniqueViewClassName(child.cobolName(), usedNestedTypes);
        usedNestedTypes.add(subViewName);
        subGroupsToEmit.add(child);
        subGroupNames.add(subViewName);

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
        out.append(i2)
            .append("return new ")
            .append(subViewName)
            .append("(this._buf, ")
            .append(offExpr)
            .append(
                trackRootOffset
                    ? ", this._rootOffset, this._encoding);\n"
                    : ", this._encoding);\n");
        out.append(i1).append("}\n");
      } else {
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
        out.append(i2).append(writeFieldToViewBuf(child, offExpr, "value")).append('\n');
        out.append(i1).append("}\n");

        for (ResolvedConditionName cond : child.conditionNames()) {
          emitConditionHelpers(
              out, i1, i2, child, cond, javaType, getter, setter, paramList, argList, usedMembers);
        }
      }
    }

    for (int i = 0; i < subGroupsToEmit.size(); i++) {
      ResolvedDataItem subGroup = subGroupsToEmit.get(i);
      String subViewName = subGroupNames.get(i);
      Set<String> childEnclosing = new HashSet<>(enclosingTypeNames);
      childEnclosing.add(subViewName);
      // Sub-view receives a slice shifted by the sub-group's own base offset, including any
      // parent-relative OCCURS dimensions already applied when constructing the sub-view.
      emitViewClass(
          out,
          rootGroup,
          subGroup,
          subViewName,
          false,
          trackRootOffset,
          i1,
          subGroup.dimensions().size(),
          childEnclosing);
    }

    if (needsCheckIndex[0]) {
      out.append('\n');
      out.append(i1).append("private static int checkIndex(int idx, int max, String name) {\n");
      out.append(i2).append("if (idx < 1 || idx > max) {\n");
      out.append(i3)
          .append(
              "throw new IndexOutOfBoundsException(\"Index \" + idx + \" out of bounds [1..\" + max"
                  + " + \"] for \" + name);\n");
      out.append(i2).append("}\n");
      out.append(i2).append("return idx - 1;\n");
      out.append(i1).append("}\n");
    }

    out.append(indent).append("}\n");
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
      String paramList,
      String argList,
      Set<String> usedMembers) {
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
        .append(javaType)
        .append(" _v = ")
        .append(getter)
        .append('(')
        .append(argList)
        .append(");\n");
    List<String> checks = new ArrayList<>(cond.values().size());
    for (ConditionValue cv : cond.values()) {
      checks.add(emitConditionValueCheck(item, javaType, "_v", cv));
    }
    out.append(i2).append("return ").append(String.join(" || ", checks)).append(";\n");
    out.append(i1).append("}\n");

    ConditionValue first = cond.values().getFirst();
    if (first.high() == null) {
      String litExpr = literalToJavaExpr(item, javaType, first.low());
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
        String callArgs = argList.isEmpty() ? litExpr : argList + ", " + litExpr;
        out.append(i2).append(setter).append('(').append(callArgs).append(");\n");
        out.append(i1).append("}\n");
      }
    }
  }

  private String emitConditionValueCheck(
      ResolvedDataItem item, String javaType, String varName, ConditionValue cv) {
    String lowExpr = literalToJavaExpr(item, javaType, cv.low());
    if (lowExpr == null) {
      return "false";
    }
    if (cv.high() == null) {
      return switch (javaType) {
        case "String" ->
            "java.util.Objects.equals("
                + varName
                + ", "
                + padOrTrimForAlphaCond(item, cv.low(), lowExpr)
                + ")";
        case "BigDecimal" -> varName + ".compareTo(" + lowExpr + ") == 0";
        default -> varName + " == " + lowExpr;
      };
    }
    String highExpr = literalToJavaExpr(item, javaType, cv.high());
    if (highExpr == null) {
      return "false";
    }
    return switch (javaType) {
      case "String" -> {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_COLLATION);
        String lo = padOrTrimForAlphaCond(item, cv.low(), lowExpr);
        String hi = padOrTrimForAlphaCond(item, cv.high(), highExpr);
        String colExpr = "CblCollation.nativeFor(this._encoding)";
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

  private String padOrTrimForAlphaCond(ResolvedDataItem item, Literal lit, String rawExpr) {
    if (lit instanceof StringLiteral sLit) {
      String val = sLit.value();
      int width = item.length();
      if (val.length() < width) {
        String pad = " ".repeat(width - val.length());
        return CodegenHelpers.escapeJavaString(item.isJustifiedRight() ? pad + val : val + pad);
      }
      if (val.length() > width) {
        return CodegenHelpers.escapeJavaString(
            item.isJustifiedRight()
                ? val.substring(val.length() - width)
                : val.substring(0, width));
      }
      return rawExpr;
    }
    return rawExpr;
  }

  private String literalToJavaExpr(ResolvedDataItem item, String javaType, Literal lit) {
    return switch (javaType) {
      case "String" ->
          switch (lit) {
            case StringLiteral s -> CodegenHelpers.escapeJavaString(s.value());
            case NumericLiteral n -> CodegenHelpers.escapeJavaString(n.value().toPlainString());
            case FigurativeLiteral fig ->
                switch (fig.kind()) {
                  case SPACE -> CodegenHelpers.escapeJavaString(" ".repeat(item.length()));
                  case ZERO -> CodegenHelpers.escapeJavaString("0".repeat(item.length()));
                  case QUOTE -> CodegenHelpers.escapeJavaString("\"".repeat(item.length()));
                  case HIGH_VALUE -> {
                    String chExpr = "String.valueOf(this._encoding.decodeByte((byte) 0xFF))";
                    yield item.length() == 1 ? chExpr : chExpr + ".repeat(" + item.length() + ")";
                  }
                  case LOW_VALUE -> {
                    String chExpr = "String.valueOf(this._encoding.decodeByte((byte) 0x00))";
                    yield item.length() == 1 ? chExpr : chExpr + ".repeat(" + item.length() + ")";
                  }
                  case ALL -> {
                    String pat = fig.allLiteral();
                    if (pat == null || pat.isEmpty()) {
                      yield CodegenHelpers.escapeJavaString(" ".repeat(item.length()));
                    }
                    StringBuilder sb = new StringBuilder(item.length());
                    while (sb.length() < item.length()) {
                      sb.append(pat);
                    }
                    yield CodegenHelpers.escapeJavaString(sb.substring(0, item.length()));
                  }
                  case NULL -> null;
                };
          };
      case "long" ->
          switch (lit) {
            case NumericLiteral n -> n.value().toBigInteger().longValue() + "L";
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
            case NumericLiteral n -> n.value().floatValue() + "f";
            case FigurativeLiteral fig when fig.kind() == FigurativeKind.ZERO -> "0.0f";
            default -> null;
          };
      case "double" ->
          switch (lit) {
            case NumericLiteral n -> n.value().doubleValue() + "d";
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

  private String writeFieldToViewBuf(ResolvedDataItem item, String offExpr, String valExpr) {
    if (item.isString()) {
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      String fitted;
      if (item.isJustifiedRight()) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
        fitted =
            "CblData.fixAlphaRight("
                + valExpr
                + " == null ? \"\" : "
                + valExpr
                + ", "
                + item.length()
                + ")";
      } else {
        fitted = valExpr + " == null ? \"\" : " + valExpr;
      }
      return "CblCodec.putAlpha(this._buf, "
          + offExpr
          + ", "
          + item.byteLength()
          + ", "
          + fitted
          + ", this._encoding);";
    }
    String fittedVal =
        switch (item.javaType()) {
          case LONG -> {
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            if (item.isComp5()) {
              yield "CblData.fixComp5Long("
                  + valExpr
                  + ", "
                  + item.comp5ByteWidth()
                  + ", "
                  + item.signed()
                  + ")";
            }
            if (item.scalingPositions() > 0) {
              yield "CblData.fixScaledLong("
                  + valExpr
                  + ", "
                  + item.storageDigits()
                  + ", "
                  + item.scalingPositions()
                  + ", "
                  + item.signed()
                  + ")";
            }
            yield "CblData.fixLong("
                + valExpr
                + ", "
                + CodegenHelpers.pow10Long(item.integerDigits())
                + "L, "
                + item.signed()
                + ")";
          }
          case BIG_DECIMAL -> {
            em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
            em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
            yield em.moveArithEmitter.fitFromBigDecimal(
                item, valExpr + " == null ? BigDecimal.ZERO : " + valExpr, false, false);
          }
          default -> valExpr;
        };
    return em.emitWriteNumericToBufStmt(item, "this._buf", offExpr, fittedVal);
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

  private String buildRelativeOffsetExpr(
      ResolvedDataItem child,
      ResolvedDataItem parentGroup,
      List<OccursDimension> localDims,
      ResolvedDataItem rootGroup) {
    StringBuilder sb = new StringBuilder("this._offset");
    if (child.relativeOffsetExpr().isConstant()) {
      int relOff = child.byteOffset() - parentGroup.byteOffset();
      if (relOff != 0) {
        sb.append(" + ").append(relOff);
      }
    } else {
      sb.append(" + ").append(emitViewLengthExpr(child.relativeOffsetExpr(), rootGroup));
    }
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
    return switch (expr) {
      case LengthExpr.Constant(int bytes) -> String.valueOf(bytes);
      case LengthExpr.Add(LengthExpr left, LengthExpr right) ->
          "("
              + emitViewLengthExpr(left, rootGroup)
              + " + "
              + emitViewLengthExpr(right, rootGroup)
              + ")";
      case LengthExpr.Max(LengthExpr left, LengthExpr right) ->
          "Math.max("
              + emitViewLengthExpr(left, rootGroup)
              + ", "
              + emitViewLengthExpr(right, rootGroup)
              + ")";
      case LengthExpr.Occurs(OccursDimension dim, LengthExpr elemLen) -> {
        String countExpr = emitViewOccursLimitExpr(dim, rootGroup);
        String elemExpr = emitViewLengthExpr(elemLen, rootGroup);
        if (elemExpr.equals("1")) {
          yield countExpr;
        }
        if (elemExpr.equals("0")) {
          yield "0";
        }
        yield "(" + countExpr + " * " + elemExpr + ")";
      }
    };
  }

  private String emitViewOccursLimitExpr(OccursDimension dim, ResolvedDataItem rootGroup) {
    if (dim.isVariable()
        && dim.dependingOnItem() != null
        && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
      ResolvedDataItem dep = dim.dependingOnItem();
      int depRelOff = dep.byteOffset() - rootGroup.byteOffset();
      String depOff = JavaCodeGenerator.Emitter.addOffset("this._rootOffset", depRelOff);
      String read = em.emitBufferReadExpr(dep, "this._buf", depOff);
      String asLong =
          switch (dep.javaType()) {
            case LONG -> read;
            case INT -> "((long) " + read + ")";
            case BIG_DECIMAL -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              yield "CblData.clampToLong(" + read + ")";
            }
            case FLOAT, DOUBLE -> "((long) " + read + ")";
            default -> "0L";
          };
      return "(int) Math.min(Math.max(" + asLong + ", 0L), " + dim.maxTimes() + "L)";
    }
    return String.valueOf(dim.maxTimes());
  }

  private static boolean hasInternalOdo(ResolvedDataItem rootGroup, ResolvedDataItem node) {
    OccursDimension dim = node.ownDimension();
    if (dim != null
        && dim.isVariable()
        && dim.dependingOnItem() != null
        && JavaCodeGenerator.Emitter.isAncestorOrSelf(rootGroup, dim.dependingOnItem())) {
      return true;
    }
    for (ResolvedDataItem child : node.children()) {
      if (!child.isRedefines() && hasInternalOdo(rootGroup, child)) {
        return true;
      }
    }
    return false;
  }

  private static OccursDimension findExternalOdo(
      ResolvedDataItem child, List<OccursDimension> localDims, ResolvedDataItem rootGroup) {
    OccursDimension ext = findExternalOdo(child.relativeOffsetExpr(), rootGroup);
    if (ext != null) {
      return ext;
    }
    for (OccursDimension dim : localDims) {
      if (dim.hasVariableElementLength()) {
        ext = findExternalOdo(dim.elementLengthExpr(), rootGroup);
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
      typedParamTypes.add(typedJavaType(p.item(), rootViewNames));
      rawParamTypes.add(rawJavaType(p));
    }
    boolean sameSignature = typedParamTypes.equals(rawParamTypes);

    emitCallOverload(out, usingParams, retItem, rootViewNames, true, isInitial);
    if (!sameSignature) {
      emitCallOverload(out, usingParams, retItem, rootViewNames, false, isInitial);
    }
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
            argExpr =
                pVar
                    + " == null ? CblArg.OMITTED : CblArg.objectRef(new CblObjectRef<"
                    + item.objectClassTypeName()
                    + ">("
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
    String invokeExpr = target + ".invoke(" + argsExpr + ", " + (retItem != null) + ")";

    if (retItem == null) {
      out.append("        ").append(invokeExpr).append(";\n");
    } else {
      out.append("        Object _ret = ").append(invokeExpr).append(";\n");
      if (retItem.isObjectRef()) {
        String rt = retItem.objectClassTypeName();
        String cast = "java.lang.Object".equals(rt) ? "" : "(" + rt + ") ";
        out.append("        return ").append(cast).append("_ret;\n");
      } else if (!typed) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
        out.append("        return (CblSlice) _ret;\n");
      } else if (retItem.isGroup() && rootViewNames.containsKey(retItem)) {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
        String vName = rootViewNames.get(retItem);
        out.append("        CblSlice _rs = (CblSlice) _ret;\n");
        out.append("        return ")
            .append(vName)
            .append(".wrap(_rs.buf(), _rs.offset(), this._cblCtx.encoding());\n");
      } else {
        em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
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

  private String typedElementaryArgExpr(
      ResolvedDataItem item, String pVar, boolean byRef, int index, List<String> prepLines) {
    if (!byRef) {
      return rawByValueArgExpr(item, pVar);
    }
    String bufVar = "_ab" + index;
    int len = item.byteLength();
    em.useImport(JavaCodeGenerator.IMPORT_ARRAYS);
    if (item.isString()) {
      String argVar = "_arg" + index;
      em.useImport(JavaCodeGenerator.IMPORT_CBL_CODEC);
      prepLines.add("CblArg " + argVar + " = CblArg.OMITTED;");
      prepLines.add("if (" + pVar + " != null) {");
      prepLines.add("    byte[] " + bufVar + " = new byte[" + len + "];");
      prepLines.add("    Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
      prepLines.add(
          "    CblCodec.putAlpha("
              + bufVar
              + ", 0, "
              + len
              + ", "
              + pVar
              + ", this._cblCtx.encoding());");
      prepLines.add("    " + argVar + " = CblArg.byReference(" + bufVar + ", 0, " + len + ");");
      prepLines.add("}");
      return argVar;
    }
    String prevEnc = em.encodingOverride;
    em.encodingOverride = "this._cblCtx.encoding()";
    try {
      String fitted =
          switch (item.javaType()) {
            case LONG -> {
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              if (item.isComp5()) {
                yield "CblData.fixComp5Long("
                    + pVar
                    + ", "
                    + item.comp5ByteWidth()
                    + ", "
                    + item.signed()
                    + ")";
              }
              if (item.scalingPositions() > 0) {
                yield "CblData.fixScaledLong("
                    + pVar
                    + ", "
                    + item.storageDigits()
                    + ", "
                    + item.scalingPositions()
                    + ", "
                    + item.signed()
                    + ")";
              }
              yield "CblData.fixLong("
                  + pVar
                  + ", "
                  + CodegenHelpers.pow10Long(item.integerDigits())
                  + "L, "
                  + item.signed()
                  + ")";
            }
            case BIG_DECIMAL -> {
              em.useImport(JavaCodeGenerator.IMPORT_BIG_DECIMAL);
              em.useImport(JavaCodeGenerator.IMPORT_CBL_DATA);
              yield em.moveArithEmitter.fitFromBigDecimal(item, pVar, false, false);
            }
            default -> pVar;
          };
      String writeStmt = em.emitWriteNumericToBufStmt(item, bufVar, "0", fitted);
      if (item.javaType() == JavaTypeKind.BIG_DECIMAL) {
        String argVar = "_arg" + index;
        prepLines.add("CblArg " + argVar + " = CblArg.OMITTED;");
        prepLines.add("if (" + pVar + " != null) {");
        prepLines.add("    byte[] " + bufVar + " = new byte[" + len + "];");
        prepLines.add("    Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
        prepLines.add("    " + writeStmt);
        prepLines.add("    " + argVar + " = CblArg.byReference(" + bufVar + ", 0, " + len + ");");
        prepLines.add("}");
        return argVar;
      }
      prepLines.add("byte[] " + bufVar + " = new byte[" + len + "];");
      prepLines.add("Arrays.fill(" + bufVar + ", this._cblCtx.encoding().spaceByte());");
      prepLines.add(writeStmt);
    } finally {
      em.encodingOverride = prevEnc;
    }
    return "CblArg.byReference(" + bufVar + ", 0, " + len + ")";
  }

  private String rawByValueArgExpr(ResolvedDataItem item, String pVar) {
    if (item.isGroup()) {
      return pVar + " == null ? CblArg.OMITTED : CblArg.byContent(" + pVar + ")";
    }
    return "CblArg.byValue(" + pVar + ")";
  }

  private String typedJavaType(ResolvedDataItem item, Map<ResolvedDataItem, String> rootViewNames) {
    if (item.isObjectRef()) {
      return item.objectClassTypeName();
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
        return "CblObjectRef<" + item.objectClassTypeName() + ">";
      }
      return item.objectClassTypeName();
    }
    if (p.mode() == UsingParam.ParamMode.VALUE && !item.isGroup()) {
      return elementaryJavaType(item);
    }
    em.useImport(JavaCodeGenerator.IMPORT_CBL_SLICE);
    return "CblSlice";
  }
}
