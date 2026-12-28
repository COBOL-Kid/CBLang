package dev.cblang.runtime.io;

/** Stub handle returned for {@code OPEN INPUT} of a missing {@code SELECT OPTIONAL} file. */
final class OptionalEmptyHandle implements CblFileHandle {
  private final CblFileSpec spec;
  private boolean atEof;

  OptionalEmptyHandle(CblFileSpec spec) {
    this.spec = spec;
  }

  @Override
  public String read(byte[] buf) {
    if (buf == null) {
      return "30";
    }
    if (atEof) {
      return "46";
    }
    atEof = true;
    return "10";
  }

  @Override
  public String readPrevious(byte[] buf) {
    if (spec.organization() == CblFileSpec.Organization.SEQUENTIAL
        || spec.organization() == CblFileSpec.Organization.LINE_SEQUENTIAL) {
      return "30";
    }
    return read(buf);
  }

  @Override
  public String readRelative(byte[] buf, long relKey) {
    if (spec.organization() != CblFileSpec.Organization.RELATIVE || buf == null) {
      return "30";
    }
    atEof = true;
    return "23";
  }

  @Override
  public String readByKey(byte[] buf, String keyName) {
    CblFileSpec.KeySpec ks = spec.resolveKey(keyName);
    if (spec.organization() != CblFileSpec.Organization.INDEXED
        || buf == null
        || ks == null
        || buf.length < ks.endOffset()) {
      return "30";
    }
    atEof = true;
    return "23";
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    return "48";
  }

  @Override
  public String write(byte[] buf, int writeLen, CblAdvancing advancing, int lines) {
    return "48";
  }

  @Override
  public String writeRelative(byte[] buf, int writeLen, long relKey) {
    return "48";
  }

  @Override
  public String rewrite(byte[] buf) {
    return "49";
  }

  @Override
  public String rewrite(byte[] buf, int writeLen) {
    return "49";
  }

  @Override
  public String rewriteRelative(byte[] buf, int writeLen, long relKey) {
    return "49";
  }

  @Override
  public String delete(byte[] buf) {
    return "49";
  }

  @Override
  public String deleteRelative(long relKey) {
    return "49";
  }

  @Override
  public String startRelative(long relKey, CblStartOp op) {
    if (spec.organization() != CblFileSpec.Organization.RELATIVE
        || spec.accessMode() == CblFileSpec.AccessMode.RANDOM
        || op == null) {
      return "30";
    }
    atEof = true;
    return "23";
  }

  @Override
  public String startIndexed(byte[] buf, String keyName, CblStartOp op) {
    CblFileSpec.KeySpec ks = spec.resolveKey(keyName);
    if (spec.organization() != CblFileSpec.Organization.INDEXED
        || spec.accessMode() == CblFileSpec.AccessMode.RANDOM
        || buf == null
        || op == null
        || ks == null
        || buf.length < ks.endOffset()) {
      return "30";
    }
    atEof = true;
    return "23";
  }

  @Override
  public String startIndexed(byte[] buf, String keyName, int keyPrefixLength, CblStartOp op) {
    CblFileSpec.KeySpec ks = spec.resolveKey(keyName);
    if (spec.organization() != CblFileSpec.Organization.INDEXED
        || spec.accessMode() == CblFileSpec.AccessMode.RANDOM
        || buf == null
        || op == null
        || ks == null
        || buf.length < ks.endOffset()) {
      return "30";
    }
    if (keyPrefixLength < 1 || keyPrefixLength > ks.byteLength()) {
      throw new IllegalArgumentException(
          "Invalid key prefix length " + keyPrefixLength + " for key length " + ks.byteLength());
    }
    atEof = true;
    return "23";
  }

  @Override
  public String close() {
    atEof = false;
    return "00";
  }

  @Override
  public void closeQuietly() {
    atEof = false;
  }
}
