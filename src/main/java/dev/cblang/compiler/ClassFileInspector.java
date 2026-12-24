package dev.cblang.compiler;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Bounded JVMS §4.1 class-file inspector used by build preflight to identify existing {@code
 * .class} files (including hard-link aliases) and distinguish prior CBLang-generated program
 * classes from unrelated Java binaries, and by interop resolution as a linkage-failure fallback.
 */
public final class ClassFileInspector {
  private static final int CLASS_FILE_MAGIC = 0xCAFEBABE;
  private static final long MAX_INSPECTED_CLASS_BYTES = 16L * 1024 * 1024;
  private static final int MAX_UTF8_ENTRY_BYTES = 4096;
  private static final int MAX_TOTAL_UTF8_BYTES = 512 * 1024;

  private static final int ACC_PUBLIC = 0x0001;
  private static final int ACC_PRIVATE = 0x0002;
  private static final int ACC_PROTECTED = 0x0004;
  private static final int ACC_STATIC = 0x0008;
  private static final int ACC_FINAL = 0x0010;
  private static final int ACC_BRIDGE = 0x0040;
  private static final int ACC_VARARGS = 0x0080;
  private static final int ACC_INTERFACE = 0x0200;
  private static final int ACC_ABSTRACT = 0x0400;
  private static final int ACC_SYNTHETIC = 0x1000;
  private static final int ACC_ANNOTATION = 0x2000;
  private static final int ACC_ENUM = 0x4000;
  private static final int ACC_MODULE = 0x8000;
  private static final String CBL_CTX_DESC = "Ldev/cblang/runtime/config/CblRuntimeContext;";
  private static final String CBL_CTX_INIT_DESC = "(" + CBL_CTX_DESC + ")V";

  public sealed interface Inspection permits NotClassFile, Parsed, Uninspectable {}

  public enum NotClassFile implements Inspection {
    INSTANCE
  }

  public record Parsed(String internalName, boolean cblangGenerated) implements Inspection {}

  public enum Uninspectable implements Inspection {
    INSTANCE
  }

  public enum MemberMatch {
    ABSENT,
    PRESENT,
    UNINSPECTABLE
  }

  @FunctionalInterface
  public interface MemberCandidateMatcher {
    boolean couldBeApplicable(MethodTypeDesc descriptor, boolean varArgs);
  }

  private record ClassHeader(
      String[] utf8,
      int[] utf8Offsets,
      int[] classNameIndices,
      FileChannel channel,
      int[] retainedUtf8Bytes,
      int accessFlags,
      String internalName,
      String superName,
      int interfacesCount,
      String soleInterfaceName) {
    // Only ASCII names/descriptors are passed here, so UTF-8 byte length equals expected.length().
    boolean matches(int index, String expected) throws IOException {
      return expected.equals(
          resolveUtf8(index, expected.length(), utf8, utf8Offsets, channel, retainedUtf8Bytes));
    }

    String resolveClassName(int index) throws IOException {
      return resolveClassConstant(
          index, classNameIndices, utf8, utf8Offsets, channel, retainedUtf8Bytes);
    }
  }

  private ClassFileInspector() {}

  public static Inspection inspect(Path path) {
    try (FileChannel channel = FileChannel.open(path)) {
      // Bound above BufferedInputStream so remaining tracks the logical file offset while
      // positional FileChannel reads leave the stream position untouched.
      BoundedInputStream bounded =
          new BoundedInputStream(
              new BufferedInputStream(Channels.newInputStream(channel)), MAX_INSPECTED_CLASS_BYTES);
      byte[] header = bounded.readNBytes(4);
      if (!hasClassFileMagic(header)) {
        return NotClassFile.INSTANCE;
      }
      if (channel.size() > MAX_INSPECTED_CLASS_BYTES) {
        return Uninspectable.INSTANCE;
      }
      DataInputStream in = new DataInputStream(bounded);
      ClassHeader classHeader = readClassHeader(in, channel, bounded);
      if (classHeader == null) {
        return Uninspectable.INSTANCE;
      }

      boolean hasCtxField = false;
      int fieldsCount = in.readUnsignedShort();
      for (int i = 0; i < fieldsCount; i++) {
        int flags = in.readUnsignedShort();
        int nameIndex = in.readUnsignedShort();
        int descIndex = in.readUnsignedShort();
        if (!hasCtxField
            && (flags & (ACC_PRIVATE | ACC_FINAL | ACC_STATIC)) == (ACC_PRIVATE | ACC_FINAL)
            && classHeader.matches(nameIndex, "_cblCtx")
            && classHeader.matches(descIndex, CBL_CTX_DESC)) {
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
        int nameIndex = in.readUnsignedShort();
        int descIndex = in.readUnsignedShort();
        boolean isPublicInstance = (flags & (ACC_PUBLIC | ACC_STATIC)) == ACC_PUBLIC;
        boolean isPublicStatic = (flags & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC);
        if (isPublicInstance
            && !hasCtxCtor
            && classHeader.matches(nameIndex, "<init>")
            && classHeader.matches(descIndex, CBL_CTX_INIT_DESC)) {
          hasCtxCtor = true;
        } else if (isPublicInstance
            && !hasRunMethod
            && classHeader.matches(nameIndex, "run")
            && classHeader.matches(descIndex, "()V")) {
          hasRunMethod = true;
        } else if (isPublicInstance
            && !hasReturnCodeMethod
            && classHeader.matches(nameIndex, "getReturnCode")
            && classHeader.matches(descIndex, "()I")) {
          hasReturnCodeMethod = true;
        } else if (isPublicStatic
            && !hasMainMethod
            && classHeader.matches(nameIndex, "main")
            && classHeader.matches(descIndex, "([Ljava/lang/String;)V")) {
          hasMainMethod = true;
        }
        skipAttributes(in);
      }

      int accessFlags = classHeader.accessFlags();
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
      boolean hasValidInterfaces =
          classHeader.interfacesCount() == 0
              || (classHeader.interfacesCount() == 1
                  && ("dev/cblang/runtime/call/CblSubprogram"
                          .equals(classHeader.soleInterfaceName())
                      || "java/lang/AutoCloseable".equals(classHeader.soleInterfaceName())));
      boolean cblangGenerated =
          isPlainPublicClass
              && "java/lang/Object".equals(classHeader.superName())
              && hasValidInterfaces
              && hasCtxField
              && hasCtxCtor
              && hasRunMethod
              && hasReturnCodeMethod
              && hasMainMethod;
      return new Parsed(classHeader.internalName(), cblangGenerated);
    } catch (IOException e) {
      return Uninspectable.INSTANCE;
    }
  }

  /**
   * Reads the JVMS §4.7.28 {@code NestHost} internal class name from a class file, or returns
   * {@code null} when the file has no {@code NestHost} attribute or cannot be inspected.
   */
  public static String inspectNestHost(Path path) {
    try (FileChannel channel = FileChannel.open(path)) {
      BoundedInputStream bounded =
          new BoundedInputStream(
              new BufferedInputStream(Channels.newInputStream(channel)), MAX_INSPECTED_CLASS_BYTES);
      byte[] header = bounded.readNBytes(4);
      if (!hasClassFileMagic(header) || channel.size() > MAX_INSPECTED_CLASS_BYTES) {
        return null;
      }
      DataInputStream in = new DataInputStream(bounded);
      ClassHeader classHeader = readClassHeader(in, channel, bounded);
      if (classHeader == null) {
        return null;
      }
      int fieldsCount = in.readUnsignedShort();
      for (int i = 0; i < fieldsCount; i++) {
        in.skipNBytes(6);
        skipAttributes(in);
      }
      int methodsCount = in.readUnsignedShort();
      for (int i = 0; i < methodsCount; i++) {
        in.skipNBytes(6);
        skipAttributes(in);
      }
      int attrCount = in.readUnsignedShort();
      for (int i = 0; i < attrCount; i++) {
        int attrNameIndex = in.readUnsignedShort();
        long attrLen = Integer.toUnsignedLong(in.readInt());
        if (attrLen == 2L && classHeader.matches(attrNameIndex, "NestHost")) {
          return classHeader.resolveClassName(in.readUnsignedShort());
        }
        in.skipNBytes(attrLen);
      }
      return null;
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * Checks whether a class declares any non-synthetic, non-bridge accessible non-public method (or
   * {@code <init>} constructor) with the given name without loading referenced signature types.
   */
  public static MemberMatch inspectAccessibleNonPublicMember(
      InputStream raw,
      String expectedInternalName,
      String memberName,
      boolean includePackagePrivate) {
    return inspectAccessibleNonPublicMember(
        raw, expectedInternalName, memberName, includePackagePrivate, null);
  }

  /**
   * Checks whether a class declares any non-synthetic, non-bridge accessible non-public method (or
   * {@code <init>} constructor) with the given name that satisfies {@code matcher} (or any matching
   * name when {@code matcher} is {@code null}) without loading referenced signature types.
   */
  public static MemberMatch inspectAccessibleNonPublicMember(
      InputStream raw,
      String expectedInternalName,
      String memberName,
      boolean includePackagePrivate,
      MemberCandidateMatcher matcher) {
    if (raw == null || expectedInternalName == null || memberName == null) {
      return MemberMatch.UNINSPECTABLE;
    }
    try (BufferedInputStream buffered =
        new BufferedInputStream(new BoundedInputStream(raw, MAX_INSPECTED_CLASS_BYTES))) {
      byte[] magic = buffered.readNBytes(4);
      if (!hasClassFileMagic(magic)) {
        return MemberMatch.UNINSPECTABLE;
      }
      DataInputStream in = new DataInputStream(buffered);
      ClassHeader classHeader = readClassHeader(in, null, null);
      if (classHeader == null || !expectedInternalName.equals(classHeader.internalName())) {
        return MemberMatch.UNINSPECTABLE;
      }
      String[] utf8 = classHeader.utf8();

      int fieldsCount = in.readUnsignedShort();
      for (int i = 0; i < fieldsCount; i++) {
        in.readUnsignedShort(); // access_flags
        in.readUnsignedShort(); // name_index
        in.readUnsignedShort(); // descriptor_index
        skipAttributes(in);
      }

      int methodsCount = in.readUnsignedShort();
      for (int i = 0; i < methodsCount; i++) {
        int flags = in.readUnsignedShort();
        int nameIndex = in.readUnsignedShort();
        int descIndex = in.readUnsignedShort();
        boolean relevant =
            (flags & (ACC_PUBLIC | ACC_PRIVATE | ACC_SYNTHETIC | ACC_BRIDGE)) == 0
                && ((flags & ACC_PROTECTED) != 0 || includePackagePrivate);
        if (relevant) {
          String name = resolveUtf8Constant(nameIndex, utf8);
          if (name == null || descIndex <= 0 || descIndex >= utf8.length) {
            return MemberMatch.UNINSPECTABLE;
          }
          if (memberName.equals(name)) {
            if (matcher == null) {
              return MemberMatch.PRESENT;
            }
            String desc = resolveUtf8Constant(descIndex, utf8);
            if (desc == null) {
              return MemberMatch.UNINSPECTABLE;
            }
            MethodTypeDesc methodDesc;
            try {
              methodDesc = MethodTypeDesc.ofDescriptor(desc);
            } catch (IllegalArgumentException e) {
              return MemberMatch.UNINSPECTABLE;
            }
            if ("<init>".equals(memberName)
                && !methodDesc.returnType().descriptorString().equals("V")) {
              return MemberMatch.UNINSPECTABLE;
            }
            boolean varArgs = (flags & ACC_VARARGS) != 0;
            if (varArgs) {
              int paramCount = methodDesc.parameterCount();
              if (paramCount == 0 || !methodDesc.parameterType(paramCount - 1).isArray()) {
                return MemberMatch.UNINSPECTABLE;
              }
            }
            if (matcher.couldBeApplicable(methodDesc, varArgs)) {
              return MemberMatch.PRESENT;
            }
          }
        }
        skipAttributes(in);
      }
      return MemberMatch.ABSENT;
    } catch (IOException e) {
      return MemberMatch.UNINSPECTABLE;
    }
  }

  public static Path resolveInternalClassPath(Path cpDir, String internalName) {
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

  public static String internalNameFromRelativeClassPath(Path relativeClassPath) {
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

  private static boolean hasClassFileMagic(byte[] header) {
    return header.length == 4
        && ((header[0] & 0xFF) << 24
                | (header[1] & 0xFF) << 16
                | (header[2] & 0xFF) << 8
                | (header[3] & 0xFF))
            == CLASS_FILE_MAGIC;
  }

  private static ClassHeader readClassHeader(
      DataInputStream in, FileChannel channel, BoundedInputStream bounded) throws IOException {
    in.readUnsignedShort(); // minor_version
    in.readUnsignedShort(); // major_version
    int cpCount = in.readUnsignedShort();
    if (cpCount < 1) {
      return null;
    }
    String[] utf8 = new String[cpCount];
    int[] utf8Offsets = channel == null ? null : new int[cpCount];
    int[] classNameIndices = new int[cpCount];
    int[] retained = new int[1];
    for (int i = 1; i < cpCount; i++) {
      int tag = in.readUnsignedByte();
      switch (tag) {
        case 1 -> { // CONSTANT_Utf8
          if (channel != null) {
            utf8Offsets[i] = (int) (MAX_INSPECTED_CLASS_BYTES - bounded.remaining);
            in.skipNBytes(in.readUnsignedShort());
            continue;
          }
          int len = in.readUnsignedShort();
          if (len > MAX_UTF8_ENTRY_BYTES) {
            in.skipNBytes(len);
          } else {
            retained[0] += len;
            if (retained[0] > MAX_TOTAL_UTF8_BYTES) {
              return null;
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
            return null;
          }
          in.skipNBytes(8);
          i++;
        }
        default -> {
          return null;
        }
      }
    }
    int accessFlags = in.readUnsignedShort();
    int thisClass = in.readUnsignedShort();
    int superClass = in.readUnsignedShort();
    String internalName =
        resolveClassConstant(thisClass, classNameIndices, utf8, utf8Offsets, channel, retained);
    if (internalName == null) {
      return null;
    }
    String superName =
        superClass == 0
            ? null
            : resolveClassConstant(
                superClass, classNameIndices, utf8, utf8Offsets, channel, retained);
    int interfacesCount = in.readUnsignedShort();
    String soleInterfaceName = null;
    if (interfacesCount == 1) {
      int ifaceClass = in.readUnsignedShort();
      soleInterfaceName =
          resolveClassConstant(ifaceClass, classNameIndices, utf8, utf8Offsets, channel, retained);
    } else if (interfacesCount > 1) {
      in.skipNBytes((long) interfacesCount * 2L);
    }
    return new ClassHeader(
        utf8,
        utf8Offsets,
        classNameIndices,
        channel,
        retained,
        accessFlags,
        internalName,
        superName,
        interfacesCount,
        soleInterfaceName);
  }

  private static String resolveUtf8(
      int index,
      int expectedLen,
      String[] utf8,
      int[] utf8Offsets,
      FileChannel channel,
      int[] retained)
      throws IOException {
    if (index <= 0 || index >= utf8.length) {
      return null;
    }
    if (utf8[index] != null || channel == null || utf8Offsets[index] == 0) {
      return utf8[index];
    }
    long offset = utf8Offsets[index];
    ByteBuffer lenBuf = ByteBuffer.allocate(2);
    readFullyAt(channel, lenBuf, offset);
    int len = Short.toUnsignedInt(lenBuf.flip().getShort());
    if ((expectedLen >= 0 && len != expectedLen) || len > MAX_UTF8_ENTRY_BYTES) {
      return null;
    }
    if (retained[0] + len > MAX_TOTAL_UTF8_BYTES) {
      throw new IOException("Class file UTF-8 budget exceeded");
    }
    retained[0] += len;
    byte[] framed = new byte[len + 2];
    framed[0] = (byte) (len >>> 8);
    framed[1] = (byte) len;
    readFullyAt(channel, ByteBuffer.wrap(framed, 2, len), offset + 2);
    return utf8[index] = new DataInputStream(new ByteArrayInputStream(framed)).readUTF();
  }

  private static void readFullyAt(FileChannel channel, ByteBuffer dst, long position)
      throws IOException {
    for (long pos = position; dst.hasRemaining(); ) {
      int n = channel.read(dst, pos);
      if (n < 0) {
        throw new EOFException("Unexpected end of class file");
      }
      pos += n;
    }
  }

  private static void skipAttributes(DataInputStream in) throws IOException {
    int attrCount = in.readUnsignedShort();
    for (int i = 0; i < attrCount; i++) {
      in.readUnsignedShort(); // attribute_name_index
      in.skipNBytes(Integer.toUnsignedLong(in.readInt()));
    }
  }

  private static String resolveClassConstant(
      int index,
      int[] classNameIndices,
      String[] utf8,
      int[] utf8Offsets,
      FileChannel channel,
      int[] retained)
      throws IOException {
    if (index <= 0 || index >= classNameIndices.length) {
      return null;
    }
    return resolveUtf8(classNameIndices[index], -1, utf8, utf8Offsets, channel, retained);
  }

  private static String resolveUtf8Constant(int index, String[] utf8) {
    if (index <= 0 || index >= utf8.length) {
      return null;
    }
    return utf8[index];
  }

  private static final class BoundedInputStream extends FilterInputStream {
    private long remaining;

    BoundedInputStream(InputStream in, long limit) {
      super(in);
      this.remaining = limit;
    }

    private void consume(long count) throws IOException {
      if (count > remaining) {
        throw new IOException("Class file exceeds maximum inspected size");
      }
      remaining -= count;
    }

    @Override
    public int read() throws IOException {
      if (remaining <= 0) {
        if (super.read() == -1) {
          return -1;
        }
        throw new IOException("Class file exceeds maximum inspected size");
      }
      int b = super.read();
      if (b != -1) {
        remaining--;
      }
      return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      if (len == 0) {
        return 0;
      }
      if (remaining <= 0) {
        if (super.read(b, off, 1) == -1) {
          return -1;
        }
        throw new IOException("Class file exceeds maximum inspected size");
      }
      int toRead = (int) Math.min(len, remaining);
      int n = super.read(b, off, toRead);
      if (n > 0) {
        remaining -= n;
      }
      return n;
    }

    @Override
    public long skip(long n) throws IOException {
      if (n <= 0) {
        return 0;
      }
      long skipped = super.skip(Math.min(n, remaining + 1));
      if (skipped > 0) {
        consume(skipped);
      }
      return skipped;
    }
  }
}
