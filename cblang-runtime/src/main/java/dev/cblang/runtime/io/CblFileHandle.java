package dev.cblang.runtime.io;

/** Open file handle returned by a {@link CblFileBackend}. */
public interface CblFileHandle {
  String read(byte[] buf);

  String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv);

  default String write(byte[] buf, int writeLen, CblAdvancing advancing, int lines) {
    if (advancing == null) {
      return write(buf, writeLen, 0, 1);
    }
    return switch (advancing) {
      case NONE -> write(buf, writeLen, 0, 1);
      case BEFORE_PAGE -> write(buf, writeLen, 0, -1);
      case AFTER_PAGE -> write(buf, writeLen, -1, 1);
      case BEFORE_LINES -> write(buf, writeLen, 0, Math.max(0, lines));
      case AFTER_LINES ->
          lines <= 0 ? write(buf, writeLen, -2, 1) : write(buf, writeLen, lines - 1, 1);
    };
  }

  String rewrite(byte[] buf);

  String close();

  void closeQuietly();

  default String readPrevious(byte[] buf) {
    return "30";
  }

  default String readRelative(byte[] buf, long relKey) {
    return "30";
  }

  default String readByKey(byte[] buf, String keyName) {
    return "30";
  }

  default String writeRelative(byte[] buf, int writeLen, long relKey) {
    return "30";
  }

  default String rewrite(byte[] buf, int writeLen) {
    return rewrite(buf);
  }

  default String rewriteRelative(byte[] buf, int writeLen, long relKey) {
    return "30";
  }

  default String delete(byte[] buf) {
    return "30";
  }

  default String deleteRelative(long relKey) {
    return "30";
  }

  default String startRelative(long relKey, CblStartOp op) {
    return "30";
  }

  default String startIndexed(byte[] buf, String keyName, CblStartOp op) {
    return "30";
  }

  default String startIndexed(byte[] buf, String keyName, int keyPrefixLength, CblStartOp op) {
    return "30";
  }

  default int lastReadLength() {
    return -1;
  }

  default long lastRelativeKey() {
    return -1L;
  }

  default long nextSequentialWriteSlot() {
    return -1L;
  }
}
