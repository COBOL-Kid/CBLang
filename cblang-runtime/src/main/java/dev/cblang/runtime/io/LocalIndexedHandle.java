package dev.cblang.runtime.io;

import dev.cblang.runtime.data.CblEncoding;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotLinkException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.management.InstanceAlreadyExistsException;
import javax.management.JMException;
import javax.management.ObjectName;
import javax.management.modelmbean.RequiredModelMBean;

/** Package-private {@link CblFileHandle} for local {@code INDEXED} (KSDS v2 journal) files. */
final class LocalIndexedHandle implements CblFileHandle {
  private static final byte OP_SNAPSHOT = 1;
  private static final byte OP_INSERT = 2;
  private static final byte OP_REWRITE = 3;
  private static final byte OP_DELETE = 4;
  private static final Comparator<AltEntry> ALT_ENTRY_COMPARATOR =
      Comparator.comparingLong(AltEntry::seq).thenComparingInt(AltEntry::recordId);
  private static final String LOCK_SUFFIX = ".cbli.lock";

  private static final class ByteKey implements Comparable<ByteKey> {
    private final byte[] bytes;

    ByteKey(byte[] bytes) {
      this.bytes = bytes;
    }

    @Override
    public int compareTo(ByteKey other) {
      return Arrays.compareUnsigned(this.bytes, other.bytes);
    }

    @Override
    public boolean equals(Object obj) {
      return obj instanceof ByteKey other && Arrays.equals(this.bytes, other.bytes);
    }

    @Override
    public int hashCode() {
      return Arrays.hashCode(bytes);
    }
  }

  private record AltEntry(long seq, int recordId) {}

  private final CblFileSpec spec;
  private final CblOpenMode mode;
  private final CblEncoding encoding;
  private Path path;
  private final CblFileSpec.KeySpec primarySpec;
  private final String primaryNameUpper;
  private final List<CblFileSpec.KeySpec> altSpecsOrdered;
  private final List<String> altNamesOrdered;
  private final int maxKeyEnd;
  private final Map<String, CblFileSpec.KeySpec> altKeySpecs = new LinkedHashMap<>();
  private final Map<String, TreeMap<ByteKey, List<AltEntry>>> altIndexes = new LinkedHashMap<>();
  private final TreeMap<ByteKey, Integer> primaryIndex = new TreeMap<>();
  private final Map<Integer, byte[]> records = new HashMap<>();
  private final Map<Integer, long[]> altSeqsByRecord = new HashMap<>();

  private int nextRecordId = 1;
  private long nextAltSeq = 1L;
  private String activeKeyName = null; // null == primary key
  private ByteKey currentKey = null;
  private int currentRecordId = -1;
  private long currentAltSeq = -1L;
  private boolean positionedBeforeStart = true;
  private boolean pendingCurrent = false;
  private boolean atEof = false;
  private int lastReadRecordId = -1;
  private int lastReadLength = -1;
  private ByteKey lastWrittenPrimaryKey = null;
  private boolean needsCompaction = false;
  private boolean pendingV1Upgrade = false;
  private boolean journalFailed = false;
  private FileChannel channel = null;
  private FileChannel lockChannel = null;
  private WriterReservation writerReservation = null;

  LocalIndexedHandle(CblFileSpec spec, CblOpenMode mode, Path path) {
    this(spec, mode, path, CblEncoding.ASCII);
  }

  LocalIndexedHandle(CblFileSpec spec, CblOpenMode mode, Path path, CblEncoding encoding) {
    this.spec = spec;
    this.mode = mode;
    this.encoding = encoding == null ? CblEncoding.ASCII : encoding;
    this.path = path;
    this.primarySpec = spec.primaryKey();
    this.primaryNameUpper = primarySpec.name().trim().toUpperCase(Locale.ROOT);
    List<CblFileSpec.KeySpec> orderedSpecs = new ArrayList<>();
    List<String> orderedNames = new ArrayList<>();
    int computedMaxKeyEnd = primarySpec.endOffset();
    for (CblFileSpec.KeySpec alt : spec.alternateKeys()) {
      String key = alt.name().trim().toUpperCase(Locale.ROOT);
      orderedSpecs.add(alt);
      orderedNames.add(key);
      altKeySpecs.put(key, alt);
      altIndexes.put(key, new TreeMap<>());
      computedMaxKeyEnd = Math.max(computedMaxKeyEnd, alt.endOffset());
    }
    this.altSpecsOrdered = List.copyOf(orderedSpecs);
    this.altNamesOrdered = List.copyOf(orderedNames);
    this.maxKeyEnd = computedMaxKeyEnd;
  }

  boolean hasValidKeyBounds() {
    int maxAllowed = spec.isVariableLength() ? spec.maxRecordLength() : spec.recordLength();
    return primarySpec != null && maxKeyEnd <= maxAllowed;
  }

  private ByteKey extractKey(byte[] buf, CblFileSpec.KeySpec ks) {
    byte[] out = new byte[ks.byteLength()];
    Arrays.fill(out, encoding.spaceByte());
    if (ks.byteOffset() < buf.length) {
      int available = Math.min(ks.byteLength(), buf.length - ks.byteOffset());
      System.arraycopy(buf, ks.byteOffset(), out, 0, available);
    }
    return new ByteKey(out);
  }

  private void writeHeader(DataOutputStream out) throws IOException {
    out.writeInt(LocalFileBackend.INDEXED_MAGIC);
    out.writeInt(LocalFileBackend.INDEXED_FORMAT_VERSION);
    out.writeInt(spec.recordLength());
    out.writeBoolean(spec.isVariableLength());
    out.writeInt(spec.minRecordLength());
    out.writeInt(spec.maxRecordLength());
    out.writeInt(primarySpec.byteOffset());
    out.writeInt(primarySpec.byteLength());
    out.writeInt(altSpecsOrdered.size());
    for (CblFileSpec.KeySpec alt : altSpecsOrdered) {
      out.writeInt(alt.byteOffset());
      out.writeInt(alt.byteLength());
      out.writeBoolean(alt.withDuplicates());
    }
  }

  private boolean isValidV2Layout(DataInputStream in) throws IOException {
    int recLen = in.readInt();
    boolean varLen = in.readBoolean();
    int minLen = in.readInt();
    int maxLen = in.readInt();
    int pkOffset = in.readInt();
    int pkLength = in.readInt();
    int altCount = in.readInt();
    if (recLen != spec.recordLength()
        || varLen != spec.isVariableLength()
        || minLen != spec.minRecordLength()
        || maxLen != spec.maxRecordLength()
        || pkOffset != primarySpec.byteOffset()
        || pkLength != primarySpec.byteLength()
        || altCount != altSpecsOrdered.size()) {
      return false;
    }
    for (CblFileSpec.KeySpec alt : altSpecsOrdered) {
      int altOffset = in.readInt();
      int altLength = in.readInt();
      boolean withDuplicates = in.readBoolean();
      if (altOffset != alt.byteOffset()
          || altLength != alt.byteLength()
          || withDuplicates != alt.withDuplicates()) {
        return false;
      }
    }
    return true;
  }

  boolean initEmptyOnLockedChannel() {
    if (!openWritableChannel()) {
      return false;
    }
    try {
      ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
      try (DataOutputStream out = new DataOutputStream(baos)) {
        writeHeader(out);
      }
      byte[] headerBytes = baos.toByteArray();
      channel.truncate(0L);
      channel.position(0L);
      ByteBuffer buf = ByteBuffer.wrap(headerBytes);
      while (buf.hasRemaining()) {
        if (channel.write(buf) <= 0) {
          throw new IOException("Failed to write indexed header");
        }
      }
      channel.force(true);
      needsCompaction = false;
      pendingV1Upgrade = false;
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  boolean flushPendingV1UpgradeOnLockedChannel() {
    if (!pendingV1Upgrade) {
      return true;
    }
    if (!compact() || !openWritableChannel()) {
      return false;
    }
    pendingV1Upgrade = false;
    return true;
  }

  private static boolean isMutatingExisting(CblOpenMode mode) {
    return mode == CblOpenMode.IO || mode == CblOpenMode.EXTEND;
  }

  String loadFromDisk() {
    pendingV1Upgrade = false;
    try (DataInputStream in =
        new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
      int magic = in.readInt();
      int version = in.readInt();
      if (magic != LocalFileBackend.INDEXED_MAGIC) {
        return "39";
      }
      if (version == 1) {
        String v1Status = loadV1FromDisk(in);
        if (!"00".equals(v1Status)) {
          return v1Status;
        }
        pendingV1Upgrade = isMutatingExisting(mode);
      } else if (version == LocalFileBackend.INDEXED_FORMAT_VERSION) {
        String v2Status = loadV2FromDisk(in);
        if (!"00".equals(v2Status)) {
          return v2Status;
        }
      } else {
        return "39";
      }
      for (TreeMap<ByteKey, List<AltEntry>> idx : altIndexes.values()) {
        for (List<AltEntry> list : idx.values()) {
          if (list.size() > 1) {
            list.sort(ALT_ENTRY_COMPARATOR);
          }
        }
      }
    } catch (EOFException e) {
      return "39";
    } catch (IOException e) {
      return "30";
    }
    return "00";
  }

  private boolean isValidStoredRecordLength(int len) {
    int maxLen = spec.isVariableLength() ? spec.maxRecordLength() : spec.recordLength();
    return len >= maxKeyEnd
        && LocalFileBackend.isValidRecordLength(spec, len, maxLen)
        && (spec.isVariableLength() || len == spec.recordLength());
  }

  private String loadV1FromDisk(DataInputStream in) throws IOException {
    int count = in.readInt();
    if (count < 0) {
      return "39";
    }
    int altCount = altSpecsOrdered.size();
    for (int i = 0; i < count; i++) {
      int len = in.readInt();
      if (!isValidStoredRecordLength(len)) {
        return "39";
      }
      byte[] rec = in.readNBytes(len);
      if (rec.length != len) {
        return "39";
      }
      ByteKey pk = extractKey(rec, primarySpec);
      if (primaryIndex.containsKey(pk)) {
        return "39";
      }
      for (int k = 0; k < altCount; k++) {
        CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
        if (!ks.withDuplicates()) {
          ByteKey ak = extractKey(rec, ks);
          List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(ak);
          if (existing != null && !existing.isEmpty()) {
            return "39";
          }
        }
      }
      int id = nextRecordId++;
      long seq = nextAltSeq++;
      long[] seqs = new long[altCount];
      Arrays.fill(seqs, seq);
      records.put(id, rec);
      primaryIndex.put(pk, id);
      altSeqsByRecord.put(id, seqs);
      for (int k = 0; k < altCount; k++) {
        ByteKey ak = extractKey(rec, altSpecsOrdered.get(k));
        altIndexes
            .get(altNamesOrdered.get(k))
            .computeIfAbsent(ak, x -> new ArrayList<>())
            .add(new AltEntry(seq, id));
      }
    }
    return in.read() == -1 ? "00" : "39";
  }

  private String loadV2FromDisk(DataInputStream in) throws IOException {
    if (!isValidV2Layout(in)) {
      return "39";
    }
    int altCount = altSpecsOrdered.size();
    boolean hasJournalOps = false;
    while (true) {
      int op = in.read();
      if (op == -1) {
        break;
      }
      switch (op) {
        case OP_SNAPSHOT -> {
          int id = in.readInt();
          if (id <= 0 || id == Integer.MAX_VALUE || records.containsKey(id)) {
            return "39";
          }
          long[] seqs = new long[altCount];
          long maxSeq = 0L;
          for (int k = 0; k < altCount; k++) {
            long seq = in.readLong();
            if (seq < 0L || seq == Long.MAX_VALUE) {
              return "39";
            }
            seqs[k] = seq;
            if (seq > maxSeq) {
              maxSeq = seq;
            }
          }
          int len = in.readInt();
          if (!isValidStoredRecordLength(len)) {
            return "39";
          }
          byte[] rec = in.readNBytes(len);
          if (rec.length != len) {
            return "39";
          }
          ByteKey pk = extractKey(rec, primarySpec);
          if (primaryIndex.containsKey(pk)) {
            return "39";
          }
          List<ByteKey> altKeys = new ArrayList<>(altCount);
          for (int k = 0; k < altCount; k++) {
            CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
            ByteKey ak = extractKey(rec, ks);
            altKeys.add(ak);
            if (!ks.withDuplicates()) {
              List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(ak);
              if (existing != null && !existing.isEmpty()) {
                return "39";
              }
            }
          }
          records.put(id, rec);
          primaryIndex.put(pk, id);
          altSeqsByRecord.put(id, seqs);
          for (int k = 0; k < altCount; k++) {
            altIndexes
                .get(altNamesOrdered.get(k))
                .computeIfAbsent(altKeys.get(k), x -> new ArrayList<>())
                .add(new AltEntry(seqs[k], id));
          }
          if (id >= nextRecordId) {
            nextRecordId = id + 1;
          }
          if (maxSeq >= nextAltSeq) {
            nextAltSeq = maxSeq + 1L;
          }
        }
        case OP_INSERT -> {
          int id = in.readInt();
          if (id <= 0 || id == Integer.MAX_VALUE || records.containsKey(id)) {
            return "39";
          }
          long seq = in.readLong();
          if (seq < 0L || seq == Long.MAX_VALUE) {
            return "39";
          }
          int len = in.readInt();
          if (!isValidStoredRecordLength(len)) {
            return "39";
          }
          byte[] rec = in.readNBytes(len);
          if (rec.length != len) {
            return "39";
          }
          ByteKey pk = extractKey(rec, primarySpec);
          if (primaryIndex.containsKey(pk)) {
            return "39";
          }
          List<ByteKey> altKeys = new ArrayList<>(altCount);
          for (int k = 0; k < altCount; k++) {
            CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
            ByteKey ak = extractKey(rec, ks);
            altKeys.add(ak);
            if (!ks.withDuplicates()) {
              List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(ak);
              if (existing != null && !existing.isEmpty()) {
                return "39";
              }
            }
          }
          long[] seqs = new long[altCount];
          Arrays.fill(seqs, seq);
          records.put(id, rec);
          primaryIndex.put(pk, id);
          altSeqsByRecord.put(id, seqs);
          for (int k = 0; k < altCount; k++) {
            altIndexes
                .get(altNamesOrdered.get(k))
                .computeIfAbsent(altKeys.get(k), x -> new ArrayList<>())
                .add(new AltEntry(seq, id));
          }
          if (id >= nextRecordId) {
            nextRecordId = id + 1;
          }
          if (seq >= nextAltSeq) {
            nextAltSeq = seq + 1L;
          }
          hasJournalOps = true;
        }
        case OP_REWRITE -> {
          int id = in.readInt();
          if (id <= 0 || id == Integer.MAX_VALUE) {
            return "39";
          }
          long rewriteSeq = in.readLong();
          if (rewriteSeq < 0L || rewriteSeq == Long.MAX_VALUE) {
            return "39";
          }
          int len = in.readInt();
          if (!isValidStoredRecordLength(len)) {
            return "39";
          }
          byte[] newRec = in.readNBytes(len);
          if (newRec.length != len) {
            return "39";
          }
          byte[] oldRec = records.get(id);
          long[] seqs = altSeqsByRecord.get(id);
          if (oldRec == null || seqs == null || seqs.length != altCount) {
            return "39";
          }
          ByteKey oldPk = extractKey(oldRec, primarySpec);
          ByteKey newPk = extractKey(newRec, primarySpec);
          if (!oldPk.equals(newPk) && primaryIndex.containsKey(newPk)) {
            return "39";
          }
          List<ByteKey> oldAltKeys = new ArrayList<>(altCount);
          List<ByteKey> newAltKeys = new ArrayList<>(altCount);
          for (int k = 0; k < altCount; k++) {
            CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
            ByteKey oldAk = extractKey(oldRec, ks);
            ByteKey newAk = extractKey(newRec, ks);
            oldAltKeys.add(oldAk);
            newAltKeys.add(newAk);
            if (!ks.withDuplicates()) {
              List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(newAk);
              if (existing != null) {
                for (AltEntry entry : existing) {
                  if (entry.recordId() != id) {
                    return "39";
                  }
                }
              }
            }
          }
          if (!oldPk.equals(newPk)) {
            primaryIndex.remove(oldPk);
            primaryIndex.put(newPk, id);
          }
          for (int k = 0; k < altCount; k++) {
            ByteKey oldAk = oldAltKeys.get(k);
            ByteKey newAk = newAltKeys.get(k);
            if (!oldAk.equals(newAk)) {
              if (rewriteSeq <= 0L) {
                return "39";
              }
              TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(altNamesOrdered.get(k));
              removeAltEntry(idx, oldAk, id);
              idx.computeIfAbsent(newAk, x -> new ArrayList<>()).add(new AltEntry(rewriteSeq, id));
              seqs[k] = rewriteSeq;
            }
          }
          records.put(id, newRec);
          if (rewriteSeq >= nextAltSeq) {
            nextAltSeq = rewriteSeq + 1L;
          }
          hasJournalOps = true;
        }
        case OP_DELETE -> {
          int id = in.readInt();
          if (id <= 0 || id == Integer.MAX_VALUE) {
            return "39";
          }
          byte[] oldRec = records.get(id);
          if (oldRec == null) {
            return "39";
          }
          records.remove(id);
          altSeqsByRecord.remove(id);
          primaryIndex.remove(extractKey(oldRec, primarySpec));
          for (int k = 0; k < altCount; k++) {
            ByteKey oldAk = extractKey(oldRec, altSpecsOrdered.get(k));
            removeAltEntry(altIndexes.get(altNamesOrdered.get(k)), oldAk, id);
          }
          hasJournalOps = true;
        }
        default -> {
          return "39";
        }
      }
    }
    if (hasJournalOps && isMutatingExisting(mode)) {
      needsCompaction = true;
    }
    return "00";
  }

  private static void removeAltEntry(
      TreeMap<ByteKey, List<AltEntry>> idx, ByteKey key, int recordId) {
    List<AltEntry> list = idx.get(key);
    if (list == null) {
      return;
    }
    for (int i = 0; i < list.size(); i++) {
      if (list.get(i).recordId() == recordId) {
        list.remove(i);
        break;
      }
    }
    if (list.isEmpty()) {
      idx.remove(key);
    }
  }

  private boolean appendRecordFrame(byte op, int id, long seq, byte[] rec) {
    try {
      ByteArrayOutputStream baos = new ByteArrayOutputStream(1 + 4 + 8 + 4 + rec.length);
      DataOutputStream dos = new DataOutputStream(baos);
      dos.writeByte(op);
      dos.writeInt(id);
      dos.writeLong(seq);
      dos.writeInt(rec.length);
      dos.write(rec);
      dos.flush();
      return appendJournalFrame(baos.toByteArray());
    } catch (IOException e) {
      return false;
    }
  }

  private boolean appendDeleteFrame(int id) {
    ByteBuffer buf = ByteBuffer.allocate(5);
    buf.put(OP_DELETE);
    buf.putInt(id);
    return appendJournalFrame(buf.array());
  }

  private static Path canonicalWriterTarget(Path target) throws IOException {
    Path candidate = target.toAbsolutePath();
    for (int links = 0; links < 40; links++) {
      try {
        return candidate.toRealPath();
      } catch (NoSuchFileException missing) {
        // A new file (including a dangling symlink target) still needs a stable lock name.
        Path parent = candidate.getParent().toRealPath();
        candidate = parent.resolve(candidate.getFileName());
        try {
          candidate = parent.resolve(Files.readSymbolicLink(candidate));
        } catch (NoSuchFileException | NotLinkException ignored) {
          return candidate;
        }
      }
    }
    throw new IOException("Too many symbolic links: " + target);
  }

  static boolean isWriterLockPath(Path path) {
    Path name = path.getFileName();
    return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(LOCK_SUFFIX);
  }

  Path acquireWriterLock() throws IOException {
    Path target = canonicalWriterTarget(path);
    Path name = target.getFileName();
    if (name == null || isWriterLockPath(target)) {
      throw new IOException("Invalid indexed data path: " + target);
    }
    Path sibling = target.resolveSibling(name + LOCK_SUFFIX);
    // On POSIX, closing any descriptor for the lock inode can drop this JVM's lock.
    // Reserve the path across runtime class loaders before opening it, using a JDK-only marker.
    try {
      writerReservation = new WriterReservation(sibling);
    } catch (NoClassDefFoundError e) {
      throw new IOException("Indexed writers require java.management", e);
    }
    // Unlike the data file, this inode is never opened by INPUT or replaced during compaction.
    lockChannel =
        FileChannel.open(
            sibling,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS);
    try {
      if (lockChannel.tryLock() == null) {
        throw new IOException("Indexed file is locked by another process");
      }
    } catch (OverlappingFileLockException e) {
      throw new IOException("Indexed file is already open for writing", e);
    }
    path = target;
    return target;
  }

  private boolean releaseWriterLock() {
    boolean released = true;
    try {
      // Closing the dedicated channel releases the lock, but its file must remain in place.
      if (lockChannel != null) {
        lockChannel.close();
      }
    } catch (IOException e) {
      released = false;
    } finally {
      lockChannel = null;
      if (writerReservation != null) {
        try {
          released = writerReservation.release() && released;
        } finally {
          writerReservation = null;
        }
      }
    }
    return released;
  }

  // Keep JMX types out of the reader's class so INPUT works without java.management.
  private static final class WriterReservation {
    private final ObjectName registration;

    WriterReservation(Path sibling) throws IOException {
      try {
        UUID lockId = UUID.nameUUIDFromBytes(sibling.toString().getBytes(StandardCharsets.UTF_8));
        registration = new ObjectName("dev.cblang.runtime.io:type=IndexedWriterLock,id=" + lockId);
        ManagementFactory.getPlatformMBeanServer()
            .registerMBean(new RequiredModelMBean(), registration);
      } catch (InstanceAlreadyExistsException e) {
        throw new IOException("Indexed file is already open for writing", e);
      } catch (JMException | SecurityException e) {
        throw new IOException("Failed to reserve indexed writer lock", e);
      }
    }

    boolean release() {
      try {
        ManagementFactory.getPlatformMBeanServer().unregisterMBean(registration);
        return true;
      } catch (JMException | SecurityException e) {
        return false;
      }
    }
  }

  boolean openWritableChannel() {
    if (channel != null) {
      return true;
    }
    FileChannel opened = null;
    try {
      // Avoid APPEND so appendJournalFrame can roll back failed writes via truncate/position.
      opened = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
      opened.position(opened.size());
      this.channel = opened;
      return true;
    } catch (IOException e) {
      if (opened != null) {
        try {
          opened.close();
        } catch (IOException ignored) {
        }
      }
      return false;
    }
  }

  private boolean appendJournalFrame(byte[] frame) {
    FileChannel ch = channel;
    if (journalFailed || ch == null) {
      return false;
    }
    long posBefore;
    try {
      posBefore = ch.position();
    } catch (IOException e) {
      journalFailed = true;
      return false;
    }
    try {
      ByteBuffer buf = ByteBuffer.wrap(frame);
      while (buf.hasRemaining()) {
        if (ch.write(buf) <= 0) {
          throw new IOException("Failed to write indexed journal frame");
        }
      }
      ch.force(true);
      needsCompaction = true;
      return true;
    } catch (IOException e) {
      try {
        ch.truncate(posBefore);
        ch.position(posBefore);
        ch.force(true);
      } catch (IOException ignored) {
        // The on-disk tail is uncertain. Don't append to it or replace it with a snapshot.
        journalFailed = true;
      }
      return false;
    }
  }

  private boolean closeChannel() {
    FileChannel ch = channel;
    channel = null;
    try {
      if (ch != null) {
        ch.close();
      }
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  private boolean compact() {
    Path tmp = null;
    try {
      Path tmpDir = path.getParent();
      String prefix = path.getFileName().toString() + ".";
      try {
        tmp = Files.createTempFile(tmpDir, prefix, ".cbli.tmp");
      } catch (IOException e) {
        if (!pendingV1Upgrade && !Files.isWritable(tmpDir)) {
          // A v2 journal already holds the forced writes; compaction is optional here.
          return true;
        }
        throw e;
      }
      try (FileChannel snapshot = FileChannel.open(tmp, StandardOpenOption.WRITE);
          DataOutputStream out =
              new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(snapshot)))) {
        writeHeader(out);
        for (Integer id : primaryIndex.values()) {
          byte[] rec = records.get(id);
          long[] seqs = altSeqsByRecord.get(id);
          out.writeByte(OP_SNAPSHOT);
          out.writeInt(id);
          for (int k = 0; k < altSpecsOrdered.size(); k++) {
            out.writeLong(seqs != null ? seqs[k] : 0L);
          }
          out.writeInt(rec.length);
          out.write(rec);
        }
        out.flush();
        try {
          Files.setPosixFilePermissions(tmp, Files.getPosixFilePermissions(path));
        } catch (UnsupportedOperationException | IOException ignored) {
        }
        snapshot.force(true);
      }
      if (!closeChannel()) {
        Files.deleteIfExists(tmp);
        return false;
      }
      try {
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException ignored) {
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
      }
      needsCompaction = false;
      return true;
    } catch (IOException e) {
      if (tmp != null) {
        try {
          Files.deleteIfExists(tmp);
        } catch (IOException ignored) {
        }
      }
      return false;
    }
  }

  private String normalizeKeyName(String keyName) {
    if (keyName == null || keyName.isBlank()) {
      return null;
    }
    String upper = keyName.trim().toUpperCase(Locale.ROOT);
    if (upper.equals(primaryNameUpper)) {
      return null;
    }
    return upper;
  }

  private String copyRecordToBuf(int id, byte[] buf, boolean hasDuplicateAhead) {
    byte[] rec = records.get(id);
    int toCopy = Math.min(rec.length, buf.length);
    System.arraycopy(rec, 0, buf, 0, toCopy);
    if (toCopy < buf.length) {
      Arrays.fill(buf, toCopy, buf.length, encoding.spaceByte());
    }
    lastReadRecordId = id;
    lastReadLength = rec.length;
    if (spec.isVariableLength()
        && (rec.length < spec.minRecordLength() || rec.length > spec.maxRecordLength())) {
      return "04";
    }
    return hasDuplicateAhead ? "02" : "00";
  }

  private static int compareAltPos(long seqA, int idA, long seqB, int idB) {
    int cmp = Long.compare(seqA, seqB);
    return cmp != 0 ? cmp : Integer.compare(idA, idB);
  }

  private boolean hasMoreAltDuplicates(
      String keyName, ByteKey key, long altSeq, int recordId, boolean forward) {
    if (keyName == null) {
      return false;
    }
    List<AltEntry> entries = altIndexes.get(keyName).get(key);
    if (entries == null || entries.size() <= 1) {
      return false;
    }
    if (forward) {
      AltEntry last = entries.get(entries.size() - 1);
      return compareAltPos(last.seq(), last.recordId(), altSeq, recordId) > 0;
    }
    AltEntry first = entries.get(0);
    return compareAltPos(first.seq(), first.recordId(), altSeq, recordId) < 0;
  }

  @Override
  public String read(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      lastReadRecordId = -1;
      return "47";
    }
    if (atEof) {
      lastReadRecordId = -1;
      return "46";
    }
    lastReadRecordId = -1;
    if (buf == null) {
      return "30";
    }

    if (pendingCurrent) {
      pendingCurrent = false;
      if (records.containsKey(currentRecordId)) {
        boolean dup =
            hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, true);
        return copyRecordToBuf(currentRecordId, buf, dup);
      }
    }

    if (activeKeyName == null) {
      if (!positionedBeforeStart && currentKey == null) {
        return "46";
      }
      Map.Entry<ByteKey, Integer> entry =
          positionedBeforeStart ? primaryIndex.firstEntry() : primaryIndex.higherEntry(currentKey);
      positionedBeforeStart = false;
      if (entry == null) {
        atEof = true;
        return "10";
      }
      currentKey = entry.getKey();
      currentRecordId = entry.getValue();
      currentAltSeq = -1L;
      return copyRecordToBuf(currentRecordId, buf, false);
    }

    TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(activeKeyName);
    if (idx == null) {
      return "30";
    }
    if (positionedBeforeStart) {
      positionedBeforeStart = false;
      Map.Entry<ByteKey, List<AltEntry>> first = idx.firstEntry();
      if (first == null || first.getValue().isEmpty()) {
        atEof = true;
        return "10";
      }
      currentKey = first.getKey();
      AltEntry firstEntry = first.getValue().get(0);
      currentRecordId = firstEntry.recordId();
      currentAltSeq = firstEntry.seq();
      boolean dup =
          hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, true);
      return copyRecordToBuf(currentRecordId, buf, dup);
    }

    if (currentKey == null) {
      return "46";
    }
    List<AltEntry> sameKeyEntries = idx.get(currentKey);
    if (sameKeyEntries != null) {
      for (AltEntry entry : sameKeyEntries) {
        if (compareAltPos(entry.seq(), entry.recordId(), currentAltSeq, currentRecordId) > 0) {
          currentRecordId = entry.recordId();
          currentAltSeq = entry.seq();
          boolean dup =
              hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, true);
          return copyRecordToBuf(currentRecordId, buf, dup);
        }
      }
    }
    Map.Entry<ByteKey, List<AltEntry>> next = idx.higherEntry(currentKey);
    if (next == null || next.getValue().isEmpty()) {
      atEof = true;
      return "10";
    }
    currentKey = next.getKey();
    AltEntry nextEntry = next.getValue().get(0);
    currentRecordId = nextEntry.recordId();
    currentAltSeq = nextEntry.seq();
    boolean dup =
        hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, true);
    return copyRecordToBuf(currentRecordId, buf, dup);
  }

  @Override
  public String readPrevious(byte[] buf) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      lastReadRecordId = -1;
      return "47";
    }
    if (atEof) {
      lastReadRecordId = -1;
      return "46";
    }
    lastReadRecordId = -1;
    if (buf == null) {
      return "30";
    }

    if (pendingCurrent) {
      pendingCurrent = false;
      if (records.containsKey(currentRecordId)) {
        boolean dup =
            hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, false);
        return copyRecordToBuf(currentRecordId, buf, dup);
      }
    }

    if (positionedBeforeStart) {
      positionedBeforeStart = false;
      atEof = true;
      return "10";
    }

    if (currentKey == null) {
      return "46";
    }

    if (activeKeyName == null) {
      Map.Entry<ByteKey, Integer> entry = primaryIndex.lowerEntry(currentKey);
      if (entry == null) {
        atEof = true;
        return "10";
      }
      currentKey = entry.getKey();
      currentRecordId = entry.getValue();
      currentAltSeq = -1L;
      return copyRecordToBuf(currentRecordId, buf, false);
    }

    TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(activeKeyName);
    if (idx == null) {
      return "30";
    }
    List<AltEntry> sameKeyEntries = idx.get(currentKey);
    if (sameKeyEntries != null) {
      for (int i = sameKeyEntries.size() - 1; i >= 0; i--) {
        AltEntry entry = sameKeyEntries.get(i);
        if (compareAltPos(entry.seq(), entry.recordId(), currentAltSeq, currentRecordId) < 0) {
          currentRecordId = entry.recordId();
          currentAltSeq = entry.seq();
          boolean dup =
              hasMoreAltDuplicates(
                  activeKeyName, currentKey, currentAltSeq, currentRecordId, false);
          return copyRecordToBuf(currentRecordId, buf, dup);
        }
      }
    }
    Map.Entry<ByteKey, List<AltEntry>> prev = idx.lowerEntry(currentKey);
    if (prev == null || prev.getValue().isEmpty()) {
      atEof = true;
      return "10";
    }
    currentKey = prev.getKey();
    List<AltEntry> prevEntries = prev.getValue();
    AltEntry prevEntry = prevEntries.get(prevEntries.size() - 1);
    currentRecordId = prevEntry.recordId();
    currentAltSeq = prevEntry.seq();
    boolean dup =
        hasMoreAltDuplicates(activeKeyName, currentKey, currentAltSeq, currentRecordId, false);
    return copyRecordToBuf(currentRecordId, buf, dup);
  }

  @Override
  public String readByKey(byte[] buf, String keyName) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      lastReadRecordId = -1;
      return "47";
    }
    if (buf == null) {
      lastReadRecordId = -1;
      return "30";
    }

    String normalized = normalizeKeyName(keyName);
    if (normalized == null) {
      if (buf.length < primarySpec.endOffset()) {
        lastReadRecordId = -1;
        return "30";
      }
      pendingCurrent = false;
      positionedBeforeStart = false;
      lastReadRecordId = -1;
      ByteKey pk = extractKey(buf, primarySpec);
      Integer id = primaryIndex.get(pk);
      if (id == null) {
        atEof = true;
        currentKey = null;
        return "23";
      }
      atEof = false;
      activeKeyName = null;
      currentKey = pk;
      currentRecordId = id;
      currentAltSeq = -1L;
      return copyRecordToBuf(id, buf, false);
    }

    CblFileSpec.KeySpec ks = altKeySpecs.get(normalized);
    TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(normalized);
    if (ks == null || idx == null) {
      pendingCurrent = false;
      positionedBeforeStart = false;
      lastReadRecordId = -1;
      atEof = true;
      currentKey = null;
      return "30";
    }
    if (buf.length < ks.endOffset()) {
      lastReadRecordId = -1;
      return "30";
    }
    pendingCurrent = false;
    positionedBeforeStart = false;
    lastReadRecordId = -1;
    ByteKey ak = extractKey(buf, ks);
    List<AltEntry> entries = idx.get(ak);
    if (entries == null || entries.isEmpty()) {
      atEof = true;
      currentKey = null;
      return "23";
    }
    atEof = false;
    activeKeyName = normalized;
    currentKey = ak;
    AltEntry first = entries.get(0);
    currentRecordId = first.recordId();
    currentAltSeq = first.seq();
    boolean dup = entries.size() > 1;
    return copyRecordToBuf(currentRecordId, buf, dup);
  }

  void initExtendSequenceBound() {
    lastWrittenPrimaryKey = primaryIndex.isEmpty() ? null : primaryIndex.lastKey();
  }

  @Override
  public String write(byte[] buf, int writeLen, int beforeAdv, int afterAdv) {
    // WRITE ends prior-read eligibility but does not consume a pending START.
    lastReadRecordId = -1;
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
      if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.EXTEND) {
        return "48";
      }
    } else {
      if (mode != CblOpenMode.OUTPUT && mode != CblOpenMode.IO) {
        return "48";
      }
    }
    if (buf == null
        || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)
        || writeLen < maxKeyEnd) {
      return "44";
    }

    int actualLen = spec.isVariableLength() ? writeLen : spec.recordLength();
    int copyLen = Math.min(Math.max(0, writeLen), actualLen);
    byte[] rec = new byte[actualLen];
    Arrays.fill(rec, encoding.spaceByte());
    if (copyLen > 0) {
      System.arraycopy(buf, 0, rec, 0, Math.min(copyLen, buf.length));
    }

    ByteKey pk = extractKey(rec, primarySpec);
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL
        && lastWrittenPrimaryKey != null
        && (mode == CblOpenMode.EXTEND
            ? pk.compareTo(lastWrittenPrimaryKey) <= 0
            : pk.compareTo(lastWrittenPrimaryKey) < 0)) {
      return "21";
    }
    if (primaryIndex.containsKey(pk)) {
      return "22";
    }

    int altCount = altSpecsOrdered.size();
    List<ByteKey> altKeys = new ArrayList<>(altCount);
    for (int k = 0; k < altCount; k++) {
      CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
      ByteKey ak = extractKey(rec, ks);
      altKeys.add(ak);
      if (!ks.withDuplicates()) {
        List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(ak);
        if (existing != null && !existing.isEmpty()) {
          return "22";
        }
      }
    }

    int id = nextRecordId;
    long opSeq = nextAltSeq;
    if (id <= 0 || id == Integer.MAX_VALUE || opSeq < 0L || opSeq == Long.MAX_VALUE) {
      return "30";
    }
    if (!appendRecordFrame(OP_INSERT, id, opSeq, rec)) {
      return "30";
    }
    nextRecordId = id + 1;
    nextAltSeq = opSeq + 1L;
    long[] seqs = new long[altCount];
    Arrays.fill(seqs, opSeq);
    records.put(id, rec);
    primaryIndex.put(pk, id);
    altSeqsByRecord.put(id, seqs);

    boolean dupAltCreated = false;
    for (int k = 0; k < altCount; k++) {
      List<AltEntry> list =
          altIndexes
              .get(altNamesOrdered.get(k))
              .computeIfAbsent(altKeys.get(k), x -> new ArrayList<>());
      list.add(new AltEntry(opSeq, id));
      if (altSpecsOrdered.get(k).withDuplicates() && list.size() > 1) {
        dupAltCreated = true;
      }
    }
    lastWrittenPrimaryKey = pk;
    return dupAltCreated ? "02" : "00";
  }

  @Override
  public String rewrite(byte[] buf) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    if (!spec.isVariableLength()) {
      return rewrite(buf, spec.recordLength());
    }
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
      int writeLen =
          lastReadRecordId >= 0 && records.containsKey(lastReadRecordId)
              ? records.get(lastReadRecordId).length
              : spec.maxRecordLength();
      return rewrite(buf, writeLen);
    }
    if (buf == null) {
      return "44";
    }
    // Preserve target record length in DYNAMIC/RANDOM mode regardless of prior reads.
    Integer targetId = primaryIndex.get(extractKey(buf, primarySpec));
    int writeLen =
        targetId != null && records.containsKey(targetId)
            ? records.get(targetId).length
            : Math.min(buf.length, spec.maxRecordLength());
    return rewrite(buf, writeLen);
  }

  @Override
  public String rewrite(byte[] buf, int writeLen) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    // Check missing prior read ("43") before record length validation ("44") in SEQUENTIAL mode.
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL
        && (lastReadRecordId < 0 || !records.containsKey(lastReadRecordId))) {
      return "43";
    }
    if (buf == null
        || !LocalFileBackend.isValidRecordLength(spec, writeLen, buf.length)
        || writeLen < maxKeyEnd) {
      return "44";
    }

    int actualLen = spec.isVariableLength() ? writeLen : spec.recordLength();
    int copyLen = Math.min(Math.max(0, writeLen), actualLen);
    byte[] newRec = new byte[actualLen];
    Arrays.fill(newRec, encoding.spaceByte());
    if (copyLen > 0) {
      System.arraycopy(buf, 0, newRec, 0, Math.min(copyLen, buf.length));
    }
    ByteKey newPk = extractKey(newRec, primarySpec);

    Integer targetId;
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
      ByteKey oldPk = extractKey(records.get(lastReadRecordId), primarySpec);
      if (!oldPk.equals(newPk)) {
        return "21";
      }
      targetId = lastReadRecordId;
    } else {
      targetId = primaryIndex.get(newPk);
      if (targetId == null) {
        return "23";
      }
    }

    int altCount = altSpecsOrdered.size();
    List<ByteKey> newAltKeys = new ArrayList<>(altCount);
    for (int k = 0; k < altCount; k++) {
      CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
      ByteKey ak = extractKey(newRec, ks);
      newAltKeys.add(ak);
      if (!ks.withDuplicates()) {
        List<AltEntry> existing = altIndexes.get(altNamesOrdered.get(k)).get(ak);
        if (existing != null) {
          for (AltEntry entry : existing) {
            if (entry.recordId() != targetId) {
              return "22";
            }
          }
        }
      }
    }

    byte[] oldRec = records.get(targetId);
    boolean anyAltChanged = false;
    for (int k = 0; k < altCount; k++) {
      ByteKey oldAk = extractKey(oldRec, altSpecsOrdered.get(k));
      if (!oldAk.equals(newAltKeys.get(k))) {
        anyAltChanged = true;
        break;
      }
    }
    if (anyAltChanged && (nextAltSeq < 0L || nextAltSeq == Long.MAX_VALUE)) {
      return "30";
    }
    long rewriteSeq = anyAltChanged ? nextAltSeq : 0L;
    if (!appendRecordFrame(OP_REWRITE, targetId, rewriteSeq, newRec)) {
      return "30";
    }
    if (anyAltChanged) {
      nextAltSeq = rewriteSeq + 1L;
    }

    long[] seqs = altSeqsByRecord.get(targetId);
    if (seqs == null || seqs.length != altCount) {
      seqs = new long[altCount];
      altSeqsByRecord.put(targetId, seqs);
    }
    boolean dupAltExists = false;
    for (int k = 0; k < altCount; k++) {
      CblFileSpec.KeySpec ks = altSpecsOrdered.get(k);
      TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(altNamesOrdered.get(k));
      ByteKey oldAk = extractKey(oldRec, ks);
      ByteKey newAk = newAltKeys.get(k);
      if (!oldAk.equals(newAk)) {
        removeAltEntry(idx, oldAk, targetId);
        List<AltEntry> list = idx.computeIfAbsent(newAk, x -> new ArrayList<>());
        list.add(new AltEntry(rewriteSeq, targetId));
        seqs[k] = rewriteSeq;
        if (targetId == currentRecordId && altNamesOrdered.get(k).equals(activeKeyName)) {
          pendingCurrent = false;
        }
      }
      List<AltEntry> activeList = idx.get(newAk);
      if (ks.withDuplicates() && activeList != null && activeList.size() > 1) {
        dupAltExists = true;
      }
    }

    records.put(targetId, newRec);
    lastReadRecordId = -1;
    return dupAltExists ? "02" : "00";
  }

  @Override
  public String delete(byte[] buf) {
    if (mode != CblOpenMode.IO) {
      return "49";
    }
    Integer targetId;
    if (spec.accessMode() == CblFileSpec.AccessMode.SEQUENTIAL) {
      if (lastReadRecordId < 0 || !records.containsKey(lastReadRecordId)) {
        return "43";
      }
      targetId = lastReadRecordId;
    } else {
      if (buf == null || buf.length < primarySpec.endOffset()) {
        lastReadRecordId = -1;
        return "30";
      }
      ByteKey pk = extractKey(buf, primarySpec);
      targetId = primaryIndex.get(pk);
      if (targetId == null) {
        return "23";
      }
    }

    if (!appendDeleteFrame(targetId)) {
      return "30";
    }

    byte[] oldRec = records.remove(targetId);
    altSeqsByRecord.remove(targetId);
    if (oldRec != null) {
      primaryIndex.remove(extractKey(oldRec, primarySpec));
      for (int k = 0; k < altSpecsOrdered.size(); k++) {
        ByteKey oldAk = extractKey(oldRec, altSpecsOrdered.get(k));
        removeAltEntry(altIndexes.get(altNamesOrdered.get(k)), oldAk, targetId);
      }
    }
    if (currentRecordId == targetId) {
      pendingCurrent = false;
    }
    lastReadRecordId = -1;
    return "00";
  }

  private void invalidateScanCursor() {
    lastReadRecordId = -1;
    pendingCurrent = false;
    positionedBeforeStart = false;
    atEof = true;
    currentKey = null;
    currentRecordId = -1;
    currentAltSeq = -1L;
  }

  @Override
  public String startIndexed(byte[] buf, String keyName, CblStartOp op) {
    invalidateScanCursor();
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      return "47";
    }
    if (spec.accessMode() == CblFileSpec.AccessMode.RANDOM) {
      return "30";
    }
    if (buf == null || op == null) {
      return "30";
    }
    String normalized = normalizeKeyName(keyName);

    if (normalized == null) {
      if (buf.length < primarySpec.endOffset()) {
        return "30";
      }
      ByteKey target = extractKey(buf, primarySpec);
      Map.Entry<ByteKey, Integer> found =
          switch (op) {
            case EQUAL -> {
              Integer id = primaryIndex.get(target);
              yield id != null ? Map.entry(target, id) : null;
            }
            case GREATER -> primaryIndex.higherEntry(target);
            case GREATER_EQUAL -> primaryIndex.ceilingEntry(target);
            case LESS -> primaryIndex.lowerEntry(target);
            case LESS_EQUAL -> primaryIndex.floorEntry(target);
          };
      if (found == null) {
        return "23";
      }
      activeKeyName = null;
      currentKey = found.getKey();
      currentRecordId = found.getValue();
      currentAltSeq = -1L;
      positionedBeforeStart = false;
      pendingCurrent = true;
      atEof = false;
      return "00";
    }

    CblFileSpec.KeySpec ks = altKeySpecs.get(normalized);
    TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(normalized);
    if (ks == null || idx == null || buf.length < ks.endOffset()) {
      return "30";
    }
    ByteKey target = extractKey(buf, ks);
    Map.Entry<ByteKey, List<AltEntry>> found =
        switch (op) {
          case EQUAL -> {
            List<AltEntry> entries = idx.get(target);
            yield (entries != null && !entries.isEmpty()) ? Map.entry(target, entries) : null;
          }
          case GREATER -> idx.higherEntry(target);
          case GREATER_EQUAL -> idx.ceilingEntry(target);
          case LESS -> idx.lowerEntry(target);
          case LESS_EQUAL -> idx.floorEntry(target);
        };
    if (found == null || found.getValue().isEmpty()) {
      return "23";
    }
    activeKeyName = normalized;
    currentKey = found.getKey();
    boolean pickLast = (op == CblStartOp.LESS || op == CblStartOp.LESS_EQUAL);
    List<AltEntry> entries = found.getValue();
    AltEntry chosen = pickLast ? entries.get(entries.size() - 1) : entries.get(0);
    currentRecordId = chosen.recordId();
    currentAltSeq = chosen.seq();
    positionedBeforeStart = false;
    pendingCurrent = true;
    atEof = false;
    return "00";
  }

  private static <V> Map.Entry<ByteKey, V> findPrefixEntry(
      TreeMap<ByteKey, V> index, byte[] buf, CblFileSpec.KeySpec ks, int prefixLen, CblStartOp op) {
    // Generic/prefix START bounds use raw 0x00/0xFF padding, not encoding.spaceByte().
    byte[] lowBytes = new byte[ks.byteLength()];
    System.arraycopy(buf, ks.byteOffset(), lowBytes, 0, prefixLen);
    return switch (op) {
      case EQUAL -> {
        Map.Entry<ByteKey, V> entry = index.ceilingEntry(new ByteKey(lowBytes));
        yield (entry != null
                && Arrays.equals(entry.getKey().bytes, 0, prefixLen, lowBytes, 0, prefixLen))
            ? entry
            : null;
      }
      case GREATER_EQUAL -> index.ceilingEntry(new ByteKey(lowBytes));
      case LESS -> index.lowerEntry(new ByteKey(lowBytes));
      case GREATER -> {
        byte[] highBytes = Arrays.copyOf(lowBytes, ks.byteLength());
        Arrays.fill(highBytes, prefixLen, ks.byteLength(), (byte) 0xFF);
        yield index.higherEntry(new ByteKey(highBytes));
      }
      case LESS_EQUAL -> {
        byte[] highBytes = Arrays.copyOf(lowBytes, ks.byteLength());
        Arrays.fill(highBytes, prefixLen, ks.byteLength(), (byte) 0xFF);
        yield index.floorEntry(new ByteKey(highBytes));
      }
    };
  }

  @Override
  public String startIndexed(byte[] buf, String keyName, int keyPrefixLength, CblStartOp op) {
    if (mode != CblOpenMode.INPUT && mode != CblOpenMode.IO) {
      invalidateScanCursor();
      return "47";
    }
    if (spec.accessMode() == CblFileSpec.AccessMode.RANDOM || buf == null || op == null) {
      invalidateScanCursor();
      return "30";
    }
    String normalized = normalizeKeyName(keyName);
    CblFileSpec.KeySpec ks = normalized == null ? primarySpec : altKeySpecs.get(normalized);
    if (ks == null || buf.length < ks.endOffset()) {
      invalidateScanCursor();
      return "30";
    }
    if (keyPrefixLength < 1 || keyPrefixLength > ks.byteLength()) {
      throw new IllegalArgumentException(
          "Invalid key prefix length " + keyPrefixLength + " for key length " + ks.byteLength());
    }
    if (keyPrefixLength == ks.byteLength()) {
      return startIndexed(buf, keyName, op);
    }
    invalidateScanCursor();

    if (normalized == null) {
      Map.Entry<ByteKey, Integer> found =
          findPrefixEntry(primaryIndex, buf, primarySpec, keyPrefixLength, op);
      if (found == null) {
        return "23";
      }
      activeKeyName = null;
      currentKey = found.getKey();
      currentRecordId = found.getValue();
      currentAltSeq = -1L;
      positionedBeforeStart = false;
      pendingCurrent = true;
      atEof = false;
      return "00";
    }

    TreeMap<ByteKey, List<AltEntry>> idx = altIndexes.get(normalized);
    if (idx == null) {
      return "30";
    }
    Map.Entry<ByteKey, List<AltEntry>> found = findPrefixEntry(idx, buf, ks, keyPrefixLength, op);
    if (found == null || found.getValue().isEmpty()) {
      return "23";
    }
    activeKeyName = normalized;
    currentKey = found.getKey();
    boolean pickLast = (op == CblStartOp.LESS || op == CblStartOp.LESS_EQUAL);
    List<AltEntry> entries = found.getValue();
    AltEntry chosen = pickLast ? entries.get(entries.size() - 1) : entries.get(0);
    currentRecordId = chosen.recordId();
    currentAltSeq = chosen.seq();
    positionedBeforeStart = false;
    pendingCurrent = true;
    atEof = false;
    return "00";
  }

  @Override
  public int lastReadLength() {
    return lastReadLength;
  }

  @Override
  public String close() {
    lastReadRecordId = -1;
    boolean ok = !journalFailed;
    try {
      if (ok && needsCompaction) {
        ok = compact();
      }
    } finally {
      ok = closeResources() && ok;
    }
    return ok ? "00" : "30";
  }

  @Override
  public void closeQuietly() {
    close();
  }

  boolean closeResources() {
    needsCompaction = false;
    boolean dataClosed;
    boolean lockClosed;
    try {
      dataClosed = closeChannel();
    } finally {
      lockClosed = releaseWriterLock();
    }
    return dataClosed && lockClosed;
  }
}
