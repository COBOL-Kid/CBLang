package dev.cblang.cli;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Bounded JVMS §4.1 class-file inspector used by build preflight to identify existing {@code
 * .class} files (including hard-link aliases) and distinguish prior CBLang-generated program
 * classes from unrelated Java binaries.
 */
final class ClassFileInspector {
  private static final int CLASS_FILE_MAGIC = 0xCAFEBABE;
  private static final long MAX_INSPECTED_CLASS_BYTES = 16L * 1024 * 1024;
  private static final int MAX_UTF8_ENTRY_BYTES = 4096;
  private static final int MAX_TOTAL_UTF8_BYTES = 512 * 1024;

  private static final int ACC_PUBLIC = 0x0001;
  private static final int ACC_PRIVATE = 0x0002;
  private static final int ACC_STATIC = 0x0008;
  private static final int ACC_FINAL = 0x0010;
  private static final int ACC_INTERFACE = 0x0200;
  private static final int ACC_ABSTRACT = 0x0400;
  private static final int ACC_SYNTHETIC = 0x1000;
  private static final int ACC_ANNOTATION = 0x2000;
  private static final int ACC_ENUM = 0x4000;
  private static final int ACC_MODULE = 0x8000;
  private static final String CBL_CTX_DESC = "Ldev/cblang/runtime/config/CblRuntimeContext;";
  private static final String CBL_CTX_INIT_DESC = "(" + CBL_CTX_DESC + ")V";

  sealed interface Inspection permits NotClassFile, Parsed, Uninspectable {}

  enum NotClassFile implements Inspection {
    INSTANCE
  }

  record Parsed(String internalName, boolean cblangGenerated) implements Inspection {}

  enum Uninspectable implements Inspection {
    INSTANCE
  }

  private ClassFileInspector() {}

  static Inspection inspect(Path path) {
    try (InputStream raw = Files.newInputStream(path);
        BufferedInputStream buffered = new BufferedInputStream(raw)) {
      byte[] header = buffered.readNBytes(4);
      if (header.length < 4
          || ((header[0] & 0xFF) << 24
                  | (header[1] & 0xFF) << 16
                  | (header[2] & 0xFF) << 8
                  | (header[3] & 0xFF))
              != CLASS_FILE_MAGIC) {
        return NotClassFile.INSTANCE;
      }
      if (Files.size(path) > MAX_INSPECTED_CLASS_BYTES) {
        return Uninspectable.INSTANCE;
      }
      DataInputStream in = new DataInputStream(buffered);
      in.readUnsignedShort(); // minor_version
      in.readUnsignedShort(); // major_version
      int cpCount = in.readUnsignedShort();
      if (cpCount < 1) {
        return Uninspectable.INSTANCE;
      }
      String[] utf8 = new String[cpCount];
      int[] classNameIndices = new int[cpCount];
      int retainedUtf8Bytes = 0;
      for (int i = 1; i < cpCount; i++) {
        int tag = in.readUnsignedByte();
        switch (tag) {
          case 1 -> { // CONSTANT_Utf8
            int len = in.readUnsignedShort();
            if (len > MAX_UTF8_ENTRY_BYTES) {
              in.skipNBytes(len);
            } else {
              retainedUtf8Bytes += len;
              if (retainedUtf8Bytes > MAX_TOTAL_UTF8_BYTES) {
                return Uninspectable.INSTANCE;
              }
              byte[] framed = new byte[len + 2];
              framed[0] = (byte) (len >>> 8);
              framed[1] = (byte) len;
              in.readFully(framed, 2, len);
              utf8[i] = new DataInputStream(new ByteArrayInputStream(framed)).readUTF();
            }
          }
          case 7 -> classNameIndices[i] = in.readUnsignedShort(); // CONSTANT_Class
          case 8, 16, 19, 20 -> in.skipNBytes(2); // String, MethodType, Module, Package
          case 15 -> in.skipNBytes(3); // MethodHandle
          case 3, 4, 9, 10, 11, 12, 17, 18 ->
              in.skipNBytes(4); // Int, Float, Refs, NameAndType, Dynamic, InvokeDynamic
          case 5, 6 -> { // Long, Double occupy two constant pool slots
            if (i + 1 >= cpCount) {
              return Uninspectable.INSTANCE;
            }
            in.skipNBytes(8);
            i++;
          }
          default -> {
            return Uninspectable.INSTANCE;
          }
        }
      }
      int accessFlags = in.readUnsignedShort();
      int thisClass = in.readUnsignedShort();
      int superClass = in.readUnsignedShort();
      String internalName = resolveClassConstant(thisClass, classNameIndices, utf8);
      if (internalName == null) {
        return Uninspectable.INSTANCE;
      }
      String superName =
          superClass == 0 ? null : resolveClassConstant(superClass, classNameIndices, utf8);
      int interfacesCount = in.readUnsignedShort();
      in.skipNBytes((long) interfacesCount * 2L);

      boolean hasCtxField = false;
      int fieldsCount = in.readUnsignedShort();
      for (int i = 0; i < fieldsCount; i++) {
        int flags = in.readUnsignedShort();
        String name = resolveUtf8Constant(in.readUnsignedShort(), utf8);
        String desc = resolveUtf8Constant(in.readUnsignedShort(), utf8);
        if ((flags & (ACC_PRIVATE | ACC_FINAL | ACC_STATIC)) == (ACC_PRIVATE | ACC_FINAL)
            && "_cblCtx".equals(name)
            && CBL_CTX_DESC.equals(desc)) {
          hasCtxField = true;
        }
        skipAttributes(in);
      }

      boolean hasCtxCtor = false;
      boolean hasRunMethod = false;
      boolean hasReturnCodeMethod = false;
      boolean hasMainMethod = false;
      int methodsCount = in.readUnsignedShort();
      for (int i = 0; i < methodsCount; i++) {
        int flags = in.readUnsignedShort();
        String name = resolveUtf8Constant(in.readUnsignedShort(), utf8);
        String desc = resolveUtf8Constant(in.readUnsignedShort(), utf8);
        boolean isPublicInstance = (flags & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC;
        boolean isPublicStatic = (flags & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC);
        if (isPublicInstance && "<init>".equals(name) && CBL_CTX_INIT_DESC.equals(desc)) {
          hasCtxCtor = true;
        } else if (isPublicInstance && "run".equals(name) && "()V".equals(desc)) {
          hasRunMethod = true;
        } else if (isPublicInstance && "getReturnCode".equals(name) && "()I".equals(desc)) {
          hasReturnCodeMethod = true;
        } else if (isPublicStatic && "main".equals(name) && "([Ljava/lang/String;)V".equals(desc)) {
          hasMainMethod = true;
        }
        skipAttributes(in);
      }

      boolean isPlainPublicClass =
          (accessFlags & ACC_PUBLIC) != 0
              && (accessFlags
                      & (ACC_INTERFACE
                          | ACC_ABSTRACT
                          | ACC_SYNTHETIC
                          | ACC_ANNOTATION
                          | ACC_ENUM
                          | ACC_MODULE))
                  == 0;
      boolean cblangGenerated =
          isPlainPublicClass
              && "java/lang/Object".equals(superName)
              && interfacesCount == 0
              && hasCtxField
              && hasCtxCtor
              && hasRunMethod
              && hasReturnCodeMethod
              && hasMainMethod;
      return new Parsed(internalName, cblangGenerated);
    } catch (IOException e) {
      return Uninspectable.INSTANCE;
    }
  }

  static Path resolveInternalClassPath(Path cpDir, String internalName) {
    if (internalName == null
        || internalName.isEmpty()
        || internalName.startsWith("/")
        || internalName.endsWith("/")) {
      return null;
    }
    String[] parts = internalName.split("/", -1);
    Path cur = cpDir;
    try {
      for (int i = 0; i < parts.length; i++) {
        String seg = parts[i];
        if (seg.isEmpty()
            || seg.equals(".")
            || seg.equals("..")
            || seg.indexOf('\\') >= 0
            || seg.indexOf('\0') >= 0
            || seg.indexOf(':') >= 0) {
          return null;
        }
        cur = cur.resolve(i == parts.length - 1 ? seg + ".class" : seg);
      }
      return cur;
    } catch (InvalidPathException e) {
      return null;
    }
  }

  static String internalNameFromRelativeClassPath(Path relativeClassPath) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < relativeClassPath.getNameCount(); i++) {
      if (i > 0) {
        sb.append('/');
      }
      sb.append(relativeClassPath.getName(i));
    }
    String path = sb.toString();
    return path.endsWith(".class") ? path.substring(0, path.length() - ".class".length()) : null;
  }

  private static void skipAttributes(DataInputStream in) throws IOException {
    int attrCount = in.readUnsignedShort();
    for (int i = 0; i < attrCount; i++) {
      in.readUnsignedShort(); // attribute_name_index
      in.skipNBytes(Integer.toUnsignedLong(in.readInt()));
    }
  }

  private static String resolveClassConstant(int index, int[] classNameIndices, String[] utf8) {
    if (index <= 0 || index >= classNameIndices.length) {
      return null;
    }
    return resolveUtf8Constant(classNameIndices[index], utf8);
  }

  private static String resolveUtf8Constant(int index, String[] utf8) {
    if (index <= 0 || index >= utf8.length) {
      return null;
    }
    return utf8[index];
  }
}
