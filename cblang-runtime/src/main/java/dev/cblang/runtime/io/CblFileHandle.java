package dev.cblang.runtime.io;

/** Open file handle returned by a {@link CblFileBackend}. */
public interface CblFileHandle {
  String read(byte[] buf);

  String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv);

  String rewrite(byte[] buf);

  String close();

  void closeQuietly();
}
