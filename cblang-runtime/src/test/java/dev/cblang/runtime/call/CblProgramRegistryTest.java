package dev.cblang.runtime.call;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblStopRun;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.lang.ref.SoftReference;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CblProgramRegistryTest {

  @Test
  void sliceValidationCopyAndMinLength() {
    byte[] data = "ABCDEF".getBytes(StandardCharsets.US_ASCII);
    CblSlice s = new CblSlice(data, 1, 4);
    assertArrayEquals("BCDE".getBytes(StandardCharsets.US_ASCII), s.toByteArray());
    assertArrayEquals("CD".getBytes(StandardCharsets.US_ASCII), s.slice(1, 2).toByteArray());

    CblSlice copy = s.copy();
    copy.buf()[0] = 'Z';
    assertEquals('B', data[1]);

    s.requireMinLength(4, "P-REC");
    assertThrows(CblLinkageException.class, () -> s.requireMinLength(5, "P-REC"));
    assertThrows(IndexOutOfBoundsException.class, () -> new CblSlice(data, -1, 1));
    assertThrows(IndexOutOfBoundsException.class, () -> new CblSlice(data, 4, 3));
    assertThrows(IndexOutOfBoundsException.class, () -> new CblSlice(data, Integer.MAX_VALUE, 1));
    assertThrows(IndexOutOfBoundsException.class, () -> s.slice(3, 2));
  }

  @Test
  void argAndObjectRefSemantics() {
    CblObjectRef<String> ref = new CblObjectRef<>("init");
    assertEquals("init", ref.get());
    ref.set("updated");
    assertEquals("updated", ref.get());

    byte[] src = "HI".getBytes(StandardCharsets.US_ASCII);
    CblArg.Content content = (CblArg.Content) CblArg.byContent(src);
    src[0] = 'X';
    assertEquals('H', content.slice().buf()[0]);

    assertTrue(CblArg.OMITTED.isOmitted());
    assertFalse(CblArg.byValue(42L).isOmitted());
    assertEquals(42L, ((CblArg.ByLong) CblArg.byValue(42L)).value());
    assertEquals(3.5d, ((CblArg.ByDouble) CblArg.byValue(3.5d)).value());
    assertEquals(1.5f, ((CblArg.ByFloat) CblArg.byValue(1.5f)).value());
  }

  @Test
  void defaultLifecycleCachesGuardsRecursionAndCancels() {
    AtomicInteger created = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .registerProgram(
                "MY-SUB",
                c -> {
                  int id = created.incrementAndGet();
                  return new CblSubprogram() {
                    int counter = 0;

                    @Override
                    public String programId() {
                      return "MY-SUB";
                    }

                    @Override
                    public Object invoke(CblArg[] args, boolean hasReturning) {
                      if (args.length == 1
                          && args[0] instanceof CblArg.ByObject bo
                          && "REC".equals(bo.value())) {
                        return c.programRegistry().call("my-sub   ", new CblArg[0], false);
                      }
                      counter++;
                      return id * 100 + counter;
                    }

                    @Override
                    public void closeFiles() {
                      closed.incrementAndGet();
                    }
                  };
                })
            .build();

    CblProgramRegistry reg = ctx.programRegistry();
    // Trailing spaces and lowercase normalize to canonical uppercase key.
    assertEquals(101, reg.call("my-sub   ", new CblArg[0], true));
    assertEquals(102, reg.call("MY-SUB", new CblArg[0], true));
    assertTrue(reg.isCached("MY-SUB"));

    // Active-stack recursion guard throws CblCallException on default program.
    assertThrows(
        CblCallException.class,
        () -> reg.call("MY-SUB", new CblArg[] {CblArg.byValue("REC")}, true));

    // CANCEL closes files and evicts cached instance so next call starts fresh.
    reg.cancel("MY-SUB");
    assertEquals(1, closed.get());
    assertFalse(reg.isCached("MY-SUB"));
    // Second cancel is a no-op.
    reg.cancel("MY-SUB");
    assertEquals(1, closed.get());

    assertEquals(201, reg.call("MY-SUB", new CblArg[0], true));
    reg.closeAll();
    assertEquals(2, closed.get());
  }

  @Test
  void initialLifecycleFreshInstanceAutoCloseAndRecursionGuard() {
    AtomicInteger created = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .registerProgram(
                "INIT-SUB",
                c -> {
                  int id = created.incrementAndGet();
                  return new CblSubprogram() {
                    @Override
                    public String programId() {
                      return "INIT-SUB";
                    }

                    @Override
                    public boolean isInitial() {
                      return true;
                    }

                    @Override
                    public Object invoke(CblArg[] args, boolean hasReturning) {
                      if (args.length == 1 && args[0] instanceof CblArg.ByObject bo) {
                        if ("THROW".equals(bo.value())) {
                          throw new IllegalStateException("boom");
                        }
                        if ("REC".equals(bo.value())) {
                          return c.programRegistry().call("INIT-SUB", new CblArg[0], false);
                        }
                      }
                      return id;
                    }

                    @Override
                    public void closeFiles() {
                      closed.incrementAndGet();
                    }
                  };
                })
            .build();

    CblProgramRegistry reg = ctx.programRegistry();
    assertEquals(1, reg.call("INIT-SUB", new CblArg[0], true));
    assertEquals(1, closed.get());
    assertFalse(reg.isCached("INIT-SUB"));
    // Auto-close runs even on exception unwind.
    assertThrows(
        IllegalStateException.class,
        () -> reg.call("INIT-SUB", new CblArg[] {CblArg.byValue("THROW")}, true));
    assertEquals(2, closed.get());
    // Active-stack recursion guard still applies to IS INITIAL.
    assertThrows(
        CblCallException.class,
        () -> reg.call("INIT-SUB", new CblArg[] {CblArg.byValue("REC")}, true));
    assertEquals(3, closed.get());
    // CANCEL once exited is a no-op.
    reg.cancel("INIT-SUB");
    assertEquals(3, closed.get());
  }

  @Test
  void recursiveLifecyclePermitsReentryAndBlocksCancelWhileActive() {
    AtomicInteger created = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .registerProgram(
                "FACT",
                c -> {
                  created.incrementAndGet();
                  return new CblSubprogram() {
                    @Override
                    public String programId() {
                      return "FACT";
                    }

                    @Override
                    public boolean isRecursive() {
                      return true;
                    }

                    @Override
                    public Object invoke(CblArg[] args, boolean hasReturning) {
                      long n = ((CblArg.ByLong) args[0]).value();
                      if (n == -1) {
                        c.programRegistry().cancel("FACT");
                      }
                      if (n <= 1) {
                        return 1L;
                      }
                      long sub =
                          (Long)
                              c.programRegistry()
                                  .call("FACT", new CblArg[] {CblArg.byValue(n - 1)}, true);
                      return n * sub;
                    }

                    @Override
                    public void closeFiles() {
                      closed.incrementAndGet();
                    }
                  };
                })
            .build();

    assertEquals(120L, ctx.programRegistry().call("FACT", new CblArg[] {CblArg.byValue(5L)}, true));
    assertEquals(1, created.get());
    assertThrows(
        CblCallException.class,
        () -> ctx.programRegistry().call("FACT", new CblArg[] {CblArg.byValue(-1L)}, true));
    ctx.programRegistry().cancel("FACT");
    assertEquals(1, closed.get());
  }

  @Test
  void reflectiveAdapterWrapsMinimalProgramAndPreservesStopRun() {
    dev.cblang.runtime.config.CblangConfig cfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            """
            [runtime.programs]
            MINIMAL-PROG = "%s"
            STOP-PROG = "%s"
            """
                .formatted(MinimalProg.class.getName(), StopProg.class.getName()));
    CblRuntimeContext ctx = CblRuntimeContext.builder().config(cfg).build();
    Object rc = ctx.programRegistry().call("MINIMAL-PROG", new CblArg[0], true);
    assertEquals(7L, rc);
    assertThrows(
        CblLinkageException.class,
        () -> ctx.programRegistry().call("MINIMAL-PROG", new CblArg[] {CblArg.byValue(1L)}, false));
    ctx.programRegistry().closeAll();
    assertEquals(1, MinimalProg.closedCount);

    // Top-level call() catches CblStopRun cleanly (closing run unit and returning null),
    // while nested call() inside enterMain propagates CblStopRun to the enclosing main program.
    assertNull(ctx.programRegistry().call("STOP-PROG", new CblArg[0], false));
    CblSubprogram outer =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "OUTER-MAIN";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return null;
          }
        };
    boolean reg = ctx.programRegistry().enterMain(outer);
    try {
      assertThrows(
          CblStopRun.class, () -> ctx.programRegistry().call("STOP-PROG", new CblArg[0], false));
    } finally {
      ctx.programRegistry().exitMain(outer, reg);
    }
  }

  @Test
  void resolvesFromProgramsIndexServiceLoaderAndConfigMapping(@TempDir Path tempDir)
      throws IOException {
    // Tier 4: META-INF/cblang/programs index with comments and blank lines
    Path indexDir = tempDir.resolve("META-INF/cblang");
    Files.createDirectories(indexDir);
    Files.writeString(
        indexDir.resolve("programs"),
        "# comment line\n\n  idx-prog = " + MinimalProg.class.getName() + "\n",
        StandardCharsets.UTF_8);
    // Tier 5: ServiceLoader<CblSubprogramProvider>
    Path svcDir = tempDir.resolve("META-INF/services");
    Files.createDirectories(svcDir);
    Files.writeString(
        svcDir.resolve(CblSubprogramProvider.class.getName()),
        TestProvider.class.getName() + "\n",
        StandardCharsets.UTF_8);

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        assertEquals(7L, ctx.programRegistry().call("IDX-PROG", new CblArg[0], true));
        assertEquals("FROM-PROVIDER", ctx.programRegistry().call("SVC-SUB", new CblArg[0], true));
      } finally {
        Thread.currentThread().setContextClassLoader(prevTccl);
      }
    }

    // Tier 3: config mapping ([runtime.programs])
    dev.cblang.runtime.config.CblangConfig cfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            """
            [runtime.programs]
            CFG-SUB = "%s"
            """
                .formatted(MinimalProg.class.getName()));
    CblRuntimeContext cfgCtx = CblRuntimeContext.builder().config(cfg).build();
    assertEquals(7L, cfgCtx.programRegistry().call("cfg-sub", new CblArg[0], true));

    // Not found throws CblCallException
    assertThrows(
        CblCallException.class,
        () -> cfgCtx.programRegistry().call("DOES-NOT-EXIST", new CblArg[0], false));
  }

  public static class MinimalProg {
    static int closedCount;
    private final CblRuntimeContext ctx;

    public MinimalProg(CblRuntimeContext ctx) {
      this.ctx = ctx;
      closedCount = 0;
    }

    public void run() {
      ctx.setReturnCode(7);
    }

    public int getReturnCode() {
      return ctx.returnCode();
    }

    void _cblCloseAll() {
      closedCount++;
    }
  }

  public static class StopProg {
    public StopProg(CblRuntimeContext ctx) {}

    public void run() {
      throw CblStopRun.INSTANCE;
    }

    public int getReturnCode() {
      return 0;
    }
  }

  public static class TestProvider implements CblSubprogramProvider {
    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      if ("SVC-SUB".equals(canonicalProgramId)) {
        return Optional.of(
            new CblSubprogram() {
              @Override
              public String programId() {
                return "SVC-SUB";
              }

              @Override
              public Object invoke(CblArg[] args, boolean hasReturning) {
                return "FROM-PROVIDER";
              }
            });
      }
      return Optional.empty();
    }
  }

  @Test
  void tier6NamingParityNoArgCtorErrorsBomServiceDedupInitialSingleCloseAndEnterMain(
      @TempDir Path tempDir) throws Exception {
    // Tier 6 toPascalCaseClassName matches NamingUtil exactly.
    assertEquals("P123Sub", CblProgramRegistry.toPascalCaseClassName("123-SUB"));
    assertEquals("ObjectProgram", CblProgramRegistry.toPascalCaseClassName("OBJECT"));
    assertEquals("ClassProgram", CblProgramRegistry.toPascalCaseClassName("CLASS"));
    assertEquals("StringProgram", CblProgramRegistry.toPascalCaseClassName("STRING"));
    assertEquals("CblSliceProgram", CblProgramRegistry.toPascalCaseClassName("CBL-SLICE"));
    assertEquals("CobolProgram", CblProgramRegistry.toPascalCaseClassName("---"));
    assertEquals("NormalSub", CblProgramRegistry.toPascalCaseClassName("NORMAL-SUB"));

    // Constructor exceptions wrap in CblCallException consistently with Tiers 2 and 5.
    dev.cblang.runtime.config.CblangConfig ctorCfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            """
            [runtime.programs]
            NOARG-RUNTIME = "%s"
            NOARG-CHECKED = "%s"
            """
                .formatted(
                    NoArgRuntimeThrowProg.class.getName(), NoArgCheckedThrowProg.class.getName()));
    CblRuntimeContext ctorCtx = CblRuntimeContext.builder().config(ctorCfg).build();
    CblCallException rtEx =
        assertThrows(
            CblCallException.class,
            () -> ctorCtx.programRegistry().call("NOARG-RUNTIME", new CblArg[0], false));
    assertTrue(
        rtEx.getMessage().contains("Failed to construct program 'NOARG-RUNTIME'"),
        rtEx.getMessage());
    assertInstanceOf(IllegalStateException.class, rtEx.getCause());
    assertEquals("real no-arg boom", rtEx.getCause().getMessage());
    CblCallException chkEx =
        assertThrows(
            CblCallException.class,
            () -> ctorCtx.programRegistry().call("NOARG-CHECKED", new CblArg[0], false));
    assertTrue(
        chkEx.getMessage().contains("Failed to construct program 'NOARG-CHECKED'"),
        chkEx.getMessage());
    assertInstanceOf(IOException.class, chkEx.getCause());

    // UTF-8 BOM in META-INF/cblang/programs is stripped cleanly.
    Path bomDir = tempDir.resolve("bom");
    Files.createDirectories(bomDir.resolve("META-INF/cblang"));
    Files.writeString(
        bomDir.resolve("META-INF/cblang/programs"),
        "\uFEFFBOM-SUB=" + MinimalProg.class.getName() + "\n",
        StandardCharsets.UTF_8);
    try (URLClassLoader bomLoader =
        new URLClassLoader(new URL[] {bomDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(bomLoader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        assertEquals(7L, ctx.programRegistry().call("BOM-SUB", new CblArg[0], true));
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }

    // ServiceLoader deduplicates across parent/child loaders and caches provider per context.
    CountingProvider.instantiated.set(0);
    CountingProvider.resolveCalls.set(0);
    Path svcParent = tempDir.resolve("svc-parent");
    Path svcChild = tempDir.resolve("svc-child");
    Files.createDirectories(svcParent.resolve("META-INF/services"));
    Files.createDirectories(svcChild.resolve("META-INF/services"));
    Files.writeString(
        svcParent.resolve("META-INF/services/" + CblSubprogramProvider.class.getName()),
        CountingProvider.class.getName() + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        svcChild.resolve("META-INF/services/" + CblSubprogramProvider.class.getName()),
        CountingProvider.class.getName() + "\n",
        StandardCharsets.UTF_8);
    try (URLClassLoader parentLoader =
            new URLClassLoader(new URL[] {svcParent.toUri().toURL()}, getClass().getClassLoader());
        URLClassLoader childLoader =
            new URLClassLoader(new URL[] {svcChild.toUri().toURL()}, parentLoader)) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(childLoader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        assertThrows(
            CblCallException.class,
            () -> ctx.programRegistry().call("MISSING-DEDUP", new CblArg[0], false));
        assertEquals(1, CountingProvider.instantiated.get());
        assertEquals(1, CountingProvider.resolveCalls.get());
        assertThrows(
            CblCallException.class,
            () -> ctx.programRegistry().call("MISSING-DEDUP-2", new CblArg[0], false));
        assertEquals(1, CountingProvider.instantiated.get());
        assertEquals(2, CountingProvider.resolveCalls.get());
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }

    // IS INITIAL closeFiles() is called only once when closeAll() runs during an active call.
    AtomicInteger initCloses = new AtomicInteger();
    CblRuntimeContext initCtx =
        CblRuntimeContext.builder()
            .registerProgram(
                "INIT-STOP",
                c ->
                    new CblSubprogram() {
                      @Override
                      public String programId() {
                        return "INIT-STOP";
                      }

                      @Override
                      public boolean isInitial() {
                        return true;
                      }

                      @Override
                      public Object invoke(CblArg[] args, boolean hasReturning) {
                        c.programRegistry().closeAll();
                        throw CblStopRun.INSTANCE;
                      }

                      @Override
                      public void closeFiles() {
                        initCloses.incrementAndGet();
                      }
                    })
            .build();
    assertNull(initCtx.programRegistry().call("INIT-STOP", new CblArg[0], false));
    assertEquals(1, initCloses.get());

    // enterMain/exitMain guards recursion for top-level DEFAULT main and releases on exit.
    CblRuntimeContext mainCtx = CblRuntimeContext.builder().build();
    CblSubprogram mainSub =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "MAIN-SELF";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "OK";
          }
        };
    boolean reg = mainCtx.programRegistry().enterMain(mainSub);
    assertTrue(reg);
    assertThrows(
        CblCallException.class,
        () -> mainCtx.programRegistry().call("MAIN-SELF", new CblArg[0], false));
    mainCtx.programRegistry().exitMain(mainSub, reg);
    assertFalse(mainCtx.programRegistry().isCached("MAIN-SELF"));
  }

  @Test
  void concurrentNonRecursiveResolutionClosesDuplicateAndCleansThreadLocalAndBomAndMutableNumber(
      @TempDir Path tempDir) throws Exception {
    // 1. Concurrent non-RECURSIVE DEFAULT and IS INITIAL resolution closes rejected duplicate.
    for (boolean isInit : new boolean[] {false, true}) {
      AtomicInteger created = new AtomicInteger();
      AtomicInteger closed = new AtomicInteger();
      CountDownLatch bothCreated = new CountDownLatch(2);
      CountDownLatch winnerEntered = new CountDownLatch(1);
      CountDownLatch duplicateClosed = new CountDownLatch(1);
      CountDownLatch releaseWinner = new CountDownLatch(1);
      CblRuntimeContext ctx =
          CblRuntimeContext.builder()
              .registerProgram(
                  "RACE-PROG",
                  c -> {
                    int id = created.incrementAndGet();
                    bothCreated.countDown();
                    try {
                      assertTrue(bothCreated.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                      throw new AssertionError(e);
                    }
                    if (id == 2) {
                      try {
                        assertTrue(winnerEntered.await(5, TimeUnit.SECONDS));
                      } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                      }
                    }
                    return new CblSubprogram() {
                      @Override
                      public String programId() {
                        return "RACE-PROG";
                      }

                      @Override
                      public boolean isInitial() {
                        return isInit;
                      }

                      @Override
                      public Object invoke(CblArg[] args, boolean hasReturning) {
                        if (id == 1) {
                          winnerEntered.countDown();
                          try {
                            assertTrue(releaseWinner.await(5, TimeUnit.SECONDS));
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(e);
                          }
                        }
                        return id;
                      }

                      @Override
                      public void closeFiles() {
                        closed.incrementAndGet();
                        if (id == 2) {
                          duplicateClosed.countDown();
                        }
                      }
                    };
                  })
              .build();
      try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
        Future<Object> f1 =
            pool.submit(() -> ctx.programRegistry().call("RACE-PROG", new CblArg[0], false));
        Future<Object> f2 =
            pool.submit(() -> ctx.programRegistry().call("RACE-PROG", new CblArg[0], false));
        assertTrue(winnerEntered.await(5, TimeUnit.SECONDS));
        assertTrue(duplicateClosed.await(5, TimeUnit.SECONDS));
        releaseWinner.countDown();
        int recErrors = 0;
        for (Future<Object> f : List.of(f1, f2)) {
          try {
            f.get(5, TimeUnit.SECONDS);
          } catch (Exception e) {
            assertInstanceOf(CblCallException.class, e.getCause());
            recErrors++;
          }
        }
        assertEquals(1, recErrors);
        assertEquals(2, created.get());
        assertEquals(isInit ? 2 : 1, closed.get());
      }
    }

    // 2. activeReflective is not initialized on read-only checks and removed after invoke().
    Field tlField = CblProgramRegistry.class.getDeclaredField("activeReflective");
    tlField.setAccessible(true);
    dev.cblang.runtime.config.CblangConfig reflCfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            "[runtime.programs]\nREFL-CLEAN = \"" + SimpleRunnableProg.class.getName() + "\"\n");
    CblRuntimeContext tlCtx = CblRuntimeContext.builder().config(reflCfg).build();
    ThreadLocal<?> activeTl = (ThreadLocal<?>) tlField.get(tlCtx.programRegistry());
    assertFalse(tlCtx.programRegistry().isSubprogramInvocation(new Object()));
    assertNull(activeTl.get());
    assertNull(tlCtx.programRegistry().call("REFL-CLEAN", new CblArg[0], false));
    assertNull(activeTl.get());

    // 3. Repeated leading UTF-8 BOMs in META-INF/cblang/programs are stripped.
    Path resDir = tempDir.resolve("bom-res");
    Path metaDir = resDir.resolve("META-INF/cblang");
    Files.createDirectories(metaDir);
    Files.writeString(
        metaDir.resolve("programs"),
        "\uFEFF\uFEFFDBOM-PROG=" + SimpleRunnableProg.class.getName() + "\n",
        StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {resDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext bomCtx = CblRuntimeContext.builder().build();
        assertNull(bomCtx.programRegistry().call("DBOM-PROG", new CblArg[0], false));
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }

    // 4. CblArg.byContentValue snapshots mutable Number subclasses.
    AtomicInteger ai = new AtomicInteger(42);
    CblArg.ContentValue cvInt = (CblArg.ContentValue) CblArg.byContentValue(ai);
    ai.set(99);
    assertEquals(42, cvInt.value().intValue());

    AtomicLong al = new AtomicLong(1234567890123L);
    CblArg.ContentValue cvLong = (CblArg.ContentValue) CblArg.byContentValue(al);
    al.set(0L);
    assertEquals(1234567890123L, cvLong.value().longValue());

    BigInteger bi = new BigInteger("123456789012345678");
    CblArg.ContentValue cvBi = (CblArg.ContentValue) CblArg.byContentValue(bi);
    assertEquals(bi, cvBi.value());
  }

  @Test
  void callDirectEnforcesRecursionStopRunCloseOnceAndAutoCloseable() {
    // 1. Top-level callDirect catches CblStopRun, closes files once, and returns null.
    AtomicInteger initCloses = new AtomicInteger();
    CblRuntimeContext topCtx = CblRuntimeContext.builder().build();
    CblSubprogram initStopSub =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "DIRECT-INIT-STOP";
          }

          @Override
          public boolean isInitial() {
            return true;
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            throw CblStopRun.INSTANCE;
          }

          @Override
          public void closeFiles() {
            initCloses.incrementAndGet();
          }
        };
    assertNull(topCtx.programRegistry().callDirect(initStopSub, new CblArg[0], true));
    assertEquals(1, initCloses.get());

    // 2. Nested callDirect inside enterMain/call rethrows CblStopRun.
    CblRuntimeContext nestedCtx = CblRuntimeContext.builder().build();
    CblSubprogram outer =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "OUTER-MAIN";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return null;
          }
        };
    boolean reg = nestedCtx.programRegistry().enterMain(outer);
    try {
      assertThrows(
          CblStopRun.class,
          () -> nestedCtx.programRegistry().callDirect(initStopSub, new CblArg[0], false));
    } finally {
      nestedCtx.programRegistry().exitMain(outer, reg);
    }

    // 3. Non-RECURSIVE direct call blocks re-entrant call() back into the same program.
    CblRuntimeContext recCtx = CblRuntimeContext.builder().build();
    CblSubprogram nonRec =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "NON-REC-DIRECT";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return recCtx.programRegistry().call("NON-REC-DIRECT", new CblArg[0], false);
          }
        };
    assertThrows(
        CblCallException.class,
        () -> recCtx.programRegistry().callDirect(nonRec, new CblArg[0], false));

    // 4. ReflectiveSubprogramAdapter closes AutoCloseable targets without reflecting _cblCloseAll.
    AutoCloseableProg.closed.set(0);
    dev.cblang.runtime.config.CblangConfig acCfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            """
            [runtime.programs]
            AUTO-CLOSE-PROG = "%s"
            """
                .formatted(AutoCloseableProg.class.getName()));
    CblRuntimeContext acCtx = CblRuntimeContext.builder().config(acCfg).build();
    acCtx.programRegistry().call("AUTO-CLOSE-PROG", new CblArg[0], false);
    acCtx.programRegistry().cancel("AUTO-CLOSE-PROG");
    assertEquals(1, AutoCloseableProg.closed.get());

    // 5. CblProgramNames parity with CblProgramRegistry.toPascalCaseClassName.
    for (String id : List.of("CLASS", "String", "CblArg", "99-INIT", "MY-SUB-PROG")) {
      assertEquals(
          CblProgramRegistry.toPascalCaseClassName(id),
          CblProgramNames.toPascalCaseClassName(id),
          id);
    }
  }

  public static class AutoCloseableProg implements AutoCloseable {
    static final AtomicInteger closed = new AtomicInteger();

    public void run() {}

    @Override
    public void close() {
      closed.incrementAndGet();
    }
  }

  public static class SimpleRunnableProg {
    public void run() {}
  }

  public static class NoArgRuntimeThrowProg {
    public NoArgRuntimeThrowProg() {
      throw new IllegalStateException("real no-arg boom");
    }

    public void run() {}
  }

  public static class NoArgCheckedThrowProg {
    public NoArgCheckedThrowProg() throws IOException {
      throw new IOException("checked no-arg boom");
    }

    public void run() {}
  }

  public static class CountingProvider implements CblSubprogramProvider {
    static final AtomicInteger instantiated = new AtomicInteger();
    static final AtomicInteger resolveCalls = new AtomicInteger();

    public CountingProvider() {
      instantiated.incrementAndGet();
    }

    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      resolveCalls.incrementAndGet();
      return Optional.empty();
    }
  }

  public static class ThrowingProvider implements CblSubprogramProvider {
    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      throw new IllegalStateException("provider-boom");
    }
  }

  public static class ContextIsolationProbeProg {
    static CblRuntimeContext otherCtx;
    static boolean sawOwnActive;
    static boolean sawOtherActive;

    private final CblRuntimeContext ownCtx;

    public ContextIsolationProbeProg(CblRuntimeContext ownCtx) {
      this.ownCtx = ownCtx;
    }

    public void run() {
      sawOwnActive = ownCtx.programRegistry().isSubprogramInvocation(this);
      sawOtherActive = otherCtx.programRegistry().isSubprogramInvocation(this);
    }
  }

  @Test
  void callDirectRejectsDuplicateNonInitialInstanceAndAllowsReuseAfterCancel() {
    AtomicInteger closes1 = new AtomicInteger();
    AtomicInteger closes2 = new AtomicInteger();
    AtomicInteger runs1 = new AtomicInteger();
    AtomicInteger runs2 = new AtomicInteger();
    CblSubprogram s1 =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "DUP-DIRECT";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return runs1.incrementAndGet();
          }

          @Override
          public void closeFiles() {
            closes1.incrementAndGet();
          }
        };
    CblSubprogram s2 =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "DUP-DIRECT";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return runs2.incrementAndGet();
          }

          @Override
          public void closeFiles() {
            closes2.incrementAndGet();
          }
        };
    CblRuntimeContext ctx =
        CblRuntimeContext.builder().registerProgram("DUP-DIRECT", c -> s1).build();
    assertEquals(1, ctx.programRegistry().call("DUP-DIRECT", new CblArg[0], true));
    // Reusing the cached instance via callDirect succeeds.
    assertEquals(2, ctx.programRegistry().callDirect(s1, new CblArg[0], true));
    // A second distinct non-INITIAL instance is rejected before executing or opening files.
    assertThrows(
        CblCallException.class, () -> ctx.programRegistry().callDirect(s2, new CblArg[0], true));
    assertEquals(0, runs2.get());
    // After CANCEL evicts s1, s2 can become the cached instance and is closed by closeAll().
    ctx.programRegistry().cancel("DUP-DIRECT");
    assertEquals(1, closes1.get());
    assertEquals(1, ctx.programRegistry().callDirect(s2, new CblArg[0], true));
    ctx.programRegistry().closeAll();
    assertEquals(1, closes2.get());
  }

  @Test
  void tier5ServiceLoaderWrapsProviderRuntimeExceptionInCblCallException(@TempDir Path tempDir)
      throws Exception {
    Path svcDir = tempDir.resolve("svc-throw");
    Files.createDirectories(svcDir.resolve("META-INF/services"));
    Files.writeString(
        svcDir.resolve("META-INF/services/" + CblSubprogramProvider.class.getName()),
        ThrowingProvider.class.getName() + "\n",
        StandardCharsets.UTF_8);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {svcDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        CblCallException ex =
            assertThrows(
                CblCallException.class,
                () -> ctx.programRegistry().call("BOOM-SUB", new CblArg[0], false));
        assertInstanceOf(IllegalStateException.class, ex.getCause());
        assertEquals("provider-boom", ex.getCause().getMessage());
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  @Test
  void activeReflectiveDoesNotLeakAcrossContexts() {
    dev.cblang.runtime.config.CblangConfig cfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            "[runtime.programs]\nISO-PROG = \""
                + ContextIsolationProbeProg.class.getName()
                + "\"\n");
    CblRuntimeContext ctx1 = CblRuntimeContext.builder().config(cfg).build();
    CblRuntimeContext ctx2 = CblRuntimeContext.builder().build();
    ContextIsolationProbeProg.otherCtx = ctx2;
    ContextIsolationProbeProg.sawOwnActive = false;
    ContextIsolationProbeProg.sawOtherActive = true;

    ctx1.programRegistry().call("ISO-PROG", new CblArg[0], false);
    assertTrue(ContextIsolationProbeProg.sawOwnActive);
    assertFalse(ContextIsolationProbeProg.sawOtherActive);
  }

  @Test
  void tier6FallbackDoesNotInitializeUnrelatedSamePackageClass() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    assertThrows(
        CblCallException.class,
        () ->
            ctx.programRegistry()
                .call("UNRELATED-TIER6-PROBE", new CblArg[0], false, CblProgramRegistryTest.class));
    assertFalse(UnrelatedTier6ProbeState.initialized);
  }

  @Test
  void enterMainRejectsReentrantNonRecursiveEntryAndBlankProgramIdDoesNotLeakDepth() {
    CblRuntimeContext ctx = CblRuntimeContext.builder().build();
    CblSubprogram main =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "MAIN-NONREC";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return null;
          }
        };
    boolean reg = ctx.programRegistry().enterMain(main);
    try {
      assertThrows(CblCallException.class, () -> ctx.programRegistry().enterMain(main));
    } finally {
      ctx.programRegistry().exitMain(main, reg);
    }

    // Blank programId throws before incrementing callDepth.
    CblSubprogram blank =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "   ";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return null;
          }
        };
    assertThrows(CblCallException.class, () -> ctx.programRegistry().enterMain(blank));
    // Verify callDepth remained 0 by confirming top-level callDirect catches CblStopRun.
    CblSubprogram stopSub =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "STOP-AFTER-BLANK";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            throw CblStopRun.INSTANCE;
          }
        };
    assertNull(ctx.programRegistry().callDirect(stopSub, new CblArg[0], false));
  }

  @Test
  @SuppressWarnings({"rawtypes", "unchecked"})
  void cblObjectRefWithElementTypeRejectsIncompatibleSet() {
    CblObjectRef<String> guarded = new CblObjectRef<>(String.class, "hi");
    assertEquals(String.class, guarded.elementType());
    assertEquals("hi", guarded.get());
    guarded.set("updated");
    assertEquals("updated", guarded.get());
    guarded.set(null);
    assertNull(guarded.get());

    CblObjectRef raw = guarded;
    assertThrows(CblLinkageException.class, () -> raw.set(Integer.valueOf(42)));
    assertNull(guarded.get());

    // narrow() returns same instance when elementType already satisfies targetType.
    assertSame(guarded, guarded.narrow(CharSequence.class));
    assertThrows(NullPointerException.class, () -> guarded.narrow(null));

    // narrow() wraps wider holder with live aliasing and enforces targetType on reads and writes.
    CblObjectRef<Object> wide = new CblObjectRef<>(Object.class, "orig");
    CblObjectRef<String> narrowed = wide.narrow(String.class);
    assertEquals(String.class, narrowed.elementType());
    assertEquals("orig", narrowed.get());
    narrowed.set("updated");
    assertEquals("updated", wide.get());
    CblObjectRef rawNarrowed = narrowed;
    assertThrows(CblLinkageException.class, () -> rawNarrowed.set(Integer.valueOf(7)));
    assertEquals("updated", wide.get());
    // Mutating wider alias to incompatible type raises CblLinkageException on narrowed.get().
    wide.set(Integer.valueOf(99));
    assertThrows(CblLinkageException.class, narrowed::get);
    // Rejects incompatible current value at narrow() entry.
    assertThrows(CblLinkageException.class, () -> wide.narrow(String.class));
  }

  @Test
  void enterMainExitMainCloseAllIndexHardeningStaticRunLinkageErrorAndArgCopy(@TempDir Path tempDir)
      throws Exception {
    // 1. enterMain rejects duplicate non-INITIAL instance and does not leak activeInstances.
    CblRuntimeContext dupCtx = CblRuntimeContext.builder().build();
    CblSubprogram s1 =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "DUP-MAIN";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "s1";
          }
        };
    CblSubprogram s2 =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "DUP-MAIN";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "s2";
          }
        };
    assertEquals("s1", dupCtx.programRegistry().callDirect(s1, new CblArg[0], true));
    assertThrows(CblCallException.class, () -> dupCtx.programRegistry().enterMain(s2));
    Field activeInstancesField = CblProgramRegistry.class.getDeclaredField("activeInstances");
    activeInstancesField.setAccessible(true);
    Set<?> activeSet = (Set<?>) activeInstancesField.get(dupCtx.programRegistry());
    assertEquals(1, activeSet.size());
    assertTrue(activeSet.contains(s1));

    // 2. exitMain on IS RECURSIVE keeps cached instance while another activation is active.
    CblRuntimeContext recCtx = CblRuntimeContext.builder().build();
    CountDownLatch enteredSecond = new CountDownLatch(1);
    CountDownLatch releaseSecond = new CountDownLatch(1);
    CblSubprogram rec =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "REC-MAIN";
          }

          @Override
          public boolean isRecursive() {
            return true;
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            if (args.length == 1
                && args[0] instanceof CblArg.ByObject bo
                && "WAIT".equals(bo.value())) {
              enteredSecond.countDown();
              try {
                assertTrue(releaseSecond.await(5, TimeUnit.SECONDS));
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
              }
            }
            return "ok";
          }
        };
    boolean reg = recCtx.programRegistry().enterMain(rec);
    assertTrue(reg);
    try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
      Future<Object> second =
          pool.submit(() ->
              recCtx
                  .programRegistry()
                  .call("REC-MAIN", new CblArg[] {CblArg.byValue("WAIT")}, true));
      assertTrue(enteredSecond.await(5, TimeUnit.SECONDS));
      recCtx.programRegistry().exitMain(rec, reg);
      assertTrue(recCtx.programRegistry().isCached("REC-MAIN"));
      // Third recursive call succeeds while second is still active.
      assertEquals("ok", recCtx.programRegistry().call("REC-MAIN", new CblArg[0], true));
      releaseSecond.countDown();
      assertEquals("ok", second.get(5, TimeUnit.SECONDS));
    }

    // 3. closeAll() evicts closed non-INITIAL instances so next call starts fresh without
    // double-close.
    AtomicInteger created = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    CblRuntimeContext reuseCtx =
        CblRuntimeContext.builder()
            .registerProgram(
                "REUSE-SUB",
                c -> {
                  int id = created.incrementAndGet();
                  return new CblSubprogram() {
                    @Override
                    public String programId() {
                      return "REUSE-SUB";
                    }

                    @Override
                    public Object invoke(CblArg[] args, boolean hasReturning) {
                      return id;
                    }

                    @Override
                    public void closeFiles() {
                      closed.incrementAndGet();
                    }
                  };
                })
            .build();
    assertEquals(1, reuseCtx.programRegistry().call("REUSE-SUB", new CblArg[0], true));
    assertTrue(reuseCtx.programRegistry().isCached("REUSE-SUB"));
    reuseCtx.programRegistry().closeAll();
    assertFalse(reuseCtx.programRegistry().isCached("REUSE-SUB"));
    assertEquals(1, closed.get());
    reuseCtx.programRegistry().closeAll();
    assertEquals(1, closed.get());
    assertEquals(2, reuseCtx.programRegistry().call("REUSE-SUB", new CblArg[0], true));

    // 4. loadProgramIndex splits on lastIndexOf('=') and does not cache transient IOException.
    Path eqDir = tempDir.resolve("eq-idx");
    Files.createDirectories(eqDir.resolve("META-INF/cblang"));
    Path indexFile = eqDir.resolve("META-INF/cblang/programs");
    Files.writeString(
        indexFile, "A=B=" + MinimalProg.class.getName() + "\n", StandardCharsets.UTF_8);
    AtomicInteger ioAttempts = new AtomicInteger();
    ClassLoader flakyLoader =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Enumeration<URL> getResources(String name) throws IOException {
            if (CblProgramRegistry.PROGRAMS_INDEX_RESOURCE.equals(name)) {
              if (ioAttempts.incrementAndGet() == 1) {
                throw new IOException("transient index read failure");
              }
              return Collections.enumeration(List.of(indexFile.toUri().toURL()));
            }
            return super.getResources(name);
          }
        };
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(flakyLoader);
    try {
      CblRuntimeContext idxCtx = CblRuntimeContext.builder().build();
      assertThrows(
          CblCallException.class, () -> idxCtx.programRegistry().call("A=B", new CblArg[0], true));
      // Second call succeeds because the failed IOException attempt was not cached.
      assertEquals(7L, idxCtx.programRegistry().call("A=B", new CblArg[0], true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // 5. Static run() is rejected in both Tier 6 and Tier 3 (#5.9).
    CblRuntimeContext staticCtx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    "[runtime.programs]\nSTATIC-RUN = \""
                        + StaticRunOnlyProg.class.getName()
                        + "\"\n"))
            .build();
    assertThrows(
        CblCallException.class,
        () -> staticCtx.programRegistry().call("STATIC-RUN", new CblArg[0], false));
    assertThrows(
        CblCallException.class,
        () ->
            staticCtx
                .programRegistry()
                .call("STATIC-RUN-ONLY-PROG", new CblArg[0], false, CblProgramRegistryTest.class));

    // 6. LinkageError / ExceptionInInitializerError during class load wraps in CblCallException.
    CblRuntimeContext clinitCtx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    "[runtime.programs]\nBAD-CLINIT = \""
                        + FailingClinitProg.class.getName()
                        + "\"\n"))
            .build();
    CblCallException clinitEx =
        assertThrows(
            CblCallException.class,
            () -> clinitCtx.programRegistry().call("BAD-CLINIT", new CblArg[0], false));
    assertInstanceOf(LinkageError.class, clinitEx.getCause());

    // 7. CblArg.Content compact constructor defensively copies slice bytes (#5.11).
    byte[] rawBytes = "AB".getBytes(StandardCharsets.US_ASCII);
    CblArg.Content directContent = new CblArg.Content(CblSlice.of(rawBytes));
    rawBytes[0] = 'Z';
    assertEquals('A', directContent.slice().buf()[0]);

    // 8. CblProgramNames shadows itself (#5.14).
    assertEquals(
        "CblProgramNamesProgram", CblProgramNames.toPascalCaseClassName("CBL-PROGRAM-NAMES"));
  }

  @Test
  void reflectiveAdapterAcceptsTrailingReturningReferenceSlotOnly() {
    dev.cblang.runtime.config.CblangConfig cfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            "[runtime.programs]\nMINIMAL-PROG = \"" + MinimalProg.class.getName() + "\"\n");
    CblRuntimeContext ctx = CblRuntimeContext.builder().config(cfg).build();
    CblArg retSlot = CblArg.byReference(new byte[4]);

    // COBOL CALL 'MINIMAL-PROG' RETURNING WS-RC passes trailing CblArg.Reference + hasReturning.
    assertEquals(7L, ctx.programRegistry().call("MINIMAL-PROG", new CblArg[] {retSlot}, true));

    // Without hasReturning, a Reference arg is a USING arg and must still fail.
    assertThrows(
        CblLinkageException.class,
        () -> ctx.programRegistry().call("MINIMAL-PROG", new CblArg[] {retSlot}, false));
    // Non-Reference arg with hasReturning or >1 args must still fail.
    assertThrows(
        CblLinkageException.class,
        () -> ctx.programRegistry().call("MINIMAL-PROG", new CblArg[] {CblArg.byValue(1L)}, true));
    assertThrows(
        CblLinkageException.class,
        () -> ctx.programRegistry().call("MINIMAL-PROG", new CblArg[] {retSlot, retSlot}, true));
  }

  @Test
  void programIndexUnescapesHashAndBackslashPrefixedKeys(@TempDir Path tempDir) throws IOException {
    Path indexDir = tempDir.resolve("META-INF/cblang");
    Files.createDirectories(indexDir);
    Files.writeString(
        indexDir.resolve("programs"),
        "# real comment = ignored\n"
            + "\\#PAYROLL="
            + MinimalProg.class.getName()
            + "\n"
            + "\\\\SLASH="
            + MinimalProg.class.getName()
            + "\n"
            + "\\\\#ESC="
            + MinimalProg.class.getName()
            + "\n",
        StandardCharsets.UTF_8);

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        assertEquals(7L, ctx.programRegistry().call("#PAYROLL", new CblArg[0], true));
        assertEquals(7L, ctx.programRegistry().call("\\SLASH", new CblArg[0], true));
        assertEquals(7L, ctx.programRegistry().call("\\#ESC", new CblArg[0], true));
        assertThrows(
            CblCallException.class,
            () -> ctx.programRegistry().call("# real comment", new CblArg[0], false));
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  @Test
  void tier2WrapsLinkageErrorAndTier5IsLazyAcrossBrokenProviders(@TempDir Path tempDir)
      throws IOException {
    // Tier 2 programmatic factory LinkageError wraps in CblCallException.
    CblRuntimeContext tier2Ctx =
        CblRuntimeContext.builder()
            .registerProgram(
                "LINK-ERR",
                c -> {
                  throw new NoClassDefFoundError("missing/Dep");
                })
            .build();
    CblCallException tier2Ex =
        assertThrows(
            CblCallException.class,
            () -> tier2Ctx.programRegistry().call("LINK-ERR", new CblArg[0], false));
    assertInstanceOf(NoClassDefFoundError.class, tier2Ex.getCause());

    // Tier 5: [TestProvider, broken missing provider, SecondGoodProvider]
    Path svcDir = tempDir.resolve("svc-lazy");
    Files.createDirectories(svcDir.resolve("META-INF/services"));
    Files.writeString(
        svcDir.resolve("META-INF/services/" + CblSubprogramProvider.class.getName()),
        TestProvider.class.getName()
            + "\nno.such.MissingProvider\n"
            + SecondGoodProvider.class.getName()
            + "\n",
        StandardCharsets.UTF_8);

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {svcDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        // 1. Earlier valid provider resolves without tripping on the broken entry.
        assertEquals("FROM-PROVIDER", ctx.programRegistry().call("SVC-SUB", new CblArg[0], true));
        // 2. Later valid provider after the broken entry still resolves.
        assertEquals("FROM-SECOND", ctx.programRegistry().call("SECOND-SUB", new CblArg[0], true));
        // 3. Tier 6 fallback still works despite the broken Tier 5 entry.
        assertEquals(
            "TIER6-OK",
            ctx.programRegistry()
                .call("TIER6-FALLBACK-PROBE", new CblArg[0], true, CblProgramRegistryTest.class));
        // 4. Unresolved program names the missing program and attaches the broken provider error as
        // suppressed.
        CblCallException missingEx =
            assertThrows(
                CblCallException.class,
                () -> ctx.programRegistry().call("NOWHERE-PROG", new CblArg[0], false));
        assertTrue(missingEx.getMessage().contains("NOWHERE-PROG"), missingEx.getMessage());
        assertEquals(1, missingEx.getSuppressed().length);
        assertInstanceOf(CblCallException.class, missingEx.getSuppressed()[0]);
        assertInstanceOf(ClassNotFoundException.class, missingEx.getSuppressed()[0].getCause());
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  @Test
  void tier5TerminatesOnGetResourcesIoExceptionAndSkipsUnreadableServiceUrl(@TempDir Path tempDir)
      throws IOException {
    String serviceResource = "META-INF/services/" + CblSubprogramProvider.class.getName();

    // 1. ClassLoader.getResources throwing IOException must terminate in one attempt (no OOM loop).
    AtomicInteger getResourcesCalls = new AtomicInteger();
    ClassLoader failingLocatorLoader =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Enumeration<URL> getResources(String name) throws IOException {
            if (serviceResource.equals(name)) {
              getResourcesCalls.incrementAndGet();
              throw new IOException("corrupt classpath resource locator");
            }
            return super.getResources(name);
          }
        };
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(failingLocatorLoader);
    try {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblCallException ex =
          assertThrows(
              CblCallException.class,
              () -> ctx.programRegistry().call("NOWHERE-PROG", new CblArg[0], false));
      assertTrue(ex.getMessage().contains("NOWHERE-PROG"), ex.getMessage());
      assertEquals(1, ex.getSuppressed().length);
      assertInstanceOf(CblCallException.class, ex.getSuppressed()[0]);
      assertTrue(
          ex.getSuppressed()[0].getMessage().contains("corrupt classpath resource locator"),
          ex.getSuppressed()[0].getMessage());
      assertEquals(1, getResourcesCalls.get());

      // Repeated lookup reuses the exhausted cursor without re-entering the broken locator.
      assertThrows(
          CblCallException.class,
          () -> ctx.programRegistry().call("STILL-NOWHERE", new CblArg[0], false));
      assertEquals(1, getResourcesCalls.get());

      // Tier 6 fallback still resolves despite the Tier 5 locator error.
      assertEquals(
          "TIER6-OK",
          ctx.programRegistry()
              .call("TIER6-FALLBACK-PROBE", new CblArg[0], true, CblProgramRegistryTest.class));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // 2. An unreadable first service URL (parse IOException) still advances to a later valid URL.
    Path goodDir = tempDir.resolve("good-svc");
    Files.createDirectories(goodDir.resolve("META-INF/services"));
    Path goodServiceFile = goodDir.resolve(serviceResource);
    Files.writeString(
        goodServiceFile, SecondGoodProvider.class.getName() + "\n", StandardCharsets.UTF_8);
    URL missingServiceUrl = tempDir.resolve("does-not-exist-service-file").toUri().toURL();
    URL goodServiceUrl = goodServiceFile.toUri().toURL();
    ClassLoader partialIoLoader =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Enumeration<URL> getResources(String name) throws IOException {
            if (serviceResource.equals(name)) {
              return Collections.enumeration(List.of(missingServiceUrl, goodServiceUrl));
            }
            return super.getResources(name);
          }
        };
    Thread.currentThread().setContextClassLoader(partialIoLoader);
    try {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      assertEquals("FROM-SECOND", ctx.programRegistry().call("SECOND-SUB", new CblArg[0], true));
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void cblArgFigurativeAndChainedNarrowObjectRefToString() {
    CblArg.Figurative fig = (CblArg.Figurative) CblArg.byFigurative("AB", false);
    assertEquals("AB", fig.pattern());
    assertFalse(fig.numericZero());
    CblArg.Figurative zero = (CblArg.Figurative) CblArg.byFigurative("0", true);
    assertEquals("0", zero.pattern());
    assertTrue(zero.numericZero());
    assertThrows(NullPointerException.class, () -> CblArg.byFigurative(null, false));
    assertThrows(IllegalArgumentException.class, () -> CblArg.byFigurative("", false));

    // Chained narrow view toString() must not throw CblLinkageException after root mutation.
    CblObjectRef<Object> root = new CblObjectRef<>(Object.class, "hi");
    CblObjectRef<CharSequence> mid = root.narrow(CharSequence.class);
    CblObjectRef<String> leaf = mid.narrow(String.class);
    root.set(42);
    assertEquals("CblObjectRef[42]", leaf.toString());
    assertThrows(CblLinkageException.class, leaf::get);
  }

  @Test
  void aliasedInstanceBlocksReentrantCallAndCancelAndIsolatesReturnCodePerIbm64() {
    AtomicInteger observedEntryRc = new AtomicInteger(-1);
    java.util.concurrent.atomic.AtomicBoolean checkCancelAlias =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    java.util.concurrent.atomic.AtomicReference<CblRuntimeContext> ctxRef =
        new java.util.concurrent.atomic.AtomicReference<>();
    CblSubprogram shared =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "ALIAS-A";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            CblRuntimeContext c = ctxRef.get();
            observedEntryRc.set(c.returnCode());
            // Alias re-entry must be rejected while this instance is active.
            assertThrows(
                CblCallException.class,
                () -> c.programRegistry().call("ALIAS-B", new CblArg[0], false));
            if (checkCancelAlias.get()) {
              assertThrows(CblCallException.class, () -> c.programRegistry().cancel("ALIAS-B"));
            }
            c.setReturnCode(42);
            return "RET";
          }
        };
    CblSubprogram failing =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "FAIL-RC";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            ctxRef.get().setReturnCode(55);
            throw new IllegalStateException("boom");
          }
        };
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .registerProgram("ALIAS-A", shared)
            .registerProgram("ALIAS-B", shared)
            .registerProgram("FAIL-RC", failing)
            .build();
    ctxRef.set(ctx);
    CblProgramRegistry reg = ctx.programRegistry();

    // Prime ALIAS-B in the cache; CALL ... RETURNING preserves caller RETURN-CODE (99).
    ctx.setReturnCode(99);
    assertEquals("RET", reg.call("ALIAS-B", new CblArg[0], true));
    assertEquals(0, observedEntryRc.get());
    assertEquals(99, ctx.returnCode());

    // Now both ALIAS-A and ALIAS-B alias the same instance: calling ALIAS-A blocks both re-entry
    // and CANCEL via ALIAS-B, resets callee RETURN-CODE to 0, and propagates 42 to caller.
    checkCancelAlias.set(true);
    ctx.setReturnCode(7);
    reg.call("ALIAS-A", new CblArg[0], false);
    assertEquals(0, observedEntryRc.get());
    assertEquals(42, ctx.returnCode());

    // Non-CblStopRun exception restores caller RETURN-CODE.
    ctx.setReturnCode(13);
    assertThrows(IllegalStateException.class, () -> reg.call("FAIL-RC", new CblArg[0], false));
    assertEquals(13, ctx.returnCode());
  }

  @Test
  void brokenProviderInstantiationIsCachedAndSuppressedOnTier6Failure(@TempDir Path tempDir)
      throws Exception {
    BrokenOnceProvider.ctorCalls.set(0);
    Path svcDir = tempDir.resolve("broken-provider-spi");
    Files.createDirectories(svcDir.resolve("META-INF/services"));
    Files.writeString(
        svcDir.resolve("META-INF/services/" + CblSubprogramProvider.class.getName()),
        BrokenOnceProvider.class.getName() + "\n",
        StandardCharsets.UTF_8);

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {svcDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader prev = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(loader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        // Calling a non-callable Tier 6 class attaches the Tier 5 provider failure as suppressed.
        CblCallException ex1 =
            assertThrows(
                CblCallException.class,
                () ->
                    ctx.programRegistry()
                        .call(
                            "UNRELATED-TIER6-PROBE",
                            new CblArg[0],
                            false,
                            CblProgramRegistryTest.class));
        assertTrue(ex1.getSuppressed().length >= 1);
        assertEquals(1, BrokenOnceProvider.ctorCalls.get());

        // Second lookup reuses cached provider failure without re-invoking broken constructor.
        assertThrows(
            CblCallException.class,
            () -> ctx.programRegistry().call("NO-SUCH-PROGRAM-XYZ", new CblArg[0], false));
        assertEquals(1, BrokenOnceProvider.ctorCalls.get());
      } finally {
        Thread.currentThread().setContextClassLoader(prev);
      }
    }
  }

  public static class BrokenOnceProvider implements CblSubprogramProvider {
    static final AtomicInteger ctorCalls = new AtomicInteger();

    public BrokenOnceProvider() {
      ctorCalls.incrementAndGet();
      throw new IllegalStateException("provider-ctor-failed");
    }

    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      return Optional.empty();
    }
  }

  public static class SecondGoodProvider implements CblSubprogramProvider {
    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      if ("SECOND-SUB".equals(canonicalProgramId)) {
        return Optional.of(
            new CblSubprogram() {
              @Override
              public String programId() {
                return "SECOND-SUB";
              }

              @Override
              public Object invoke(CblArg[] args, boolean hasReturning) {
                return "FROM-SECOND";
              }
            });
      }
      return Optional.empty();
    }
  }

  public static class FlakyReinitProvider implements CblSubprogramProvider {
    static final AtomicInteger ctorCalls = new AtomicInteger();
    static final AtomicBoolean shouldFail = new AtomicBoolean(false);

    public FlakyReinitProvider() {
      ctorCalls.incrementAndGet();
      if (shouldFail.get()) {
        throw new IllegalStateException("reinit-boom");
      }
    }

    @Override
    public Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context) {
      return Optional.empty();
    }
  }

  @Test
  void multiAliasCancelAndExitMainEvictAllAliasesAndIsCachedMatchesCanonicalize() {
    AtomicInteger closed = new AtomicInteger();
    CblSubprogram shared =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "ALIAS-1";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "OK";
          }

          @Override
          public void closeFiles() {
            closed.incrementAndGet();
          }
        };
    CblRuntimeContext ctx =
        CblRuntimeContext.builder()
            .registerProgram("ALIAS-1", shared)
            .registerProgram("ALIAS-2", shared)
            .registerProgram("\u2000", shared)
            .build();
    CblProgramRegistry reg = ctx.programRegistry();

    assertEquals("OK", reg.call("ALIAS-1", new CblArg[0], true));
    assertEquals("OK", reg.call("ALIAS-2", new CblArg[0], true));
    assertTrue(reg.isCached("ALIAS-1"));
    assertTrue(reg.isCached("ALIAS-2"));

    // Canceling ALIAS-1 evicts ALIAS-2 too so no alias points at the closed subprogram.
    reg.cancel("ALIAS-1");
    assertEquals(1, closed.get());
    assertFalse(reg.isCached("ALIAS-1"));
    assertFalse(reg.isCached("ALIAS-2"));
    // Second cancel via former alias is a no-op and does not double-close.
    reg.cancel("ALIAS-2");
    assertEquals(1, closed.get());

    // Calling via ALIAS-2 deduplicates under canonical ALIAS-1 so enterMain sees it already cached;
    // canceling via ALIAS-2 evicts both canonical and alias entries.
    assertEquals("OK", reg.call("ALIAS-2", new CblArg[0], true));
    assertTrue(reg.isCached("ALIAS-2"));
    assertTrue(reg.isCached("ALIAS-1"));
    boolean registered = reg.enterMain(shared);
    assertFalse(registered);
    reg.exitMain(shared, registered);
    assertTrue(reg.isCached("ALIAS-1"));
    assertTrue(reg.isCached("ALIAS-2"));
    reg.cancel("ALIAS-2");
    assertFalse(reg.isCached("ALIAS-1"));
    assertFalse(reg.isCached("ALIAS-2"));

    // Fresh enterMain on a recursive program + alias call -> exitMain evicts canonical & alias.
    CblSubprogram recShared =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "REC-ALIAS-1";
          }

          @Override
          public boolean isRecursive() {
            return true;
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "REC-OK";
          }
        };
    CblRuntimeContext recAliasCtx =
        CblRuntimeContext.builder()
            .registerProgram("REC-ALIAS-1", recShared)
            .registerProgram("REC-ALIAS-2", recShared)
            .build();
    CblProgramRegistry recReg = recAliasCtx.programRegistry();
    boolean recRegInserted = recReg.enterMain(recShared);
    assertTrue(recRegInserted);
    assertEquals("REC-OK", recReg.call("REC-ALIAS-2", new CblArg[0], true));
    assertTrue(recReg.isCached("REC-ALIAS-1"));
    assertTrue(recReg.isCached("REC-ALIAS-2"));
    recReg.exitMain(recShared, recRegInserted);
    assertFalse(recReg.isCached("REC-ALIAS-1"));
    assertFalse(recReg.isCached("REC-ALIAS-2"));

    // isCached matches canonicalize() trim rules (control chars <= ' ' are blank; U+2000 is not).
    assertFalse(reg.isCached("\u0001"));
    assertFalse(reg.isCached("\u2000"));
    assertEquals("OK", reg.call("\u2000", new CblArg[0], true));
    assertTrue(reg.isCached("\u2000"));
    reg.cancel("\u2000");
    assertFalse(reg.isCached("\u2000"));
  }

  @Test
  void tier5RuntimeExceptionDirectServiceParsingAndClearedSoftRefReplacement(@TempDir Path tempDir)
      throws Exception {
    // 1. RuntimeException from ClassLoader.getResources wraps into CblCallException (suppressed on
    // missing program) instead of escaping uncaught.
    ClassLoader runtimeThrowingLoader =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Enumeration<URL> getResources(String name) throws IOException {
            if (ProviderDiscovery.SERVICE_RESOURCE.equals(name)) {
              throw new IllegalStateException("locator-runtime-boom");
            }
            return super.getResources(name);
          }
        };
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(runtimeThrowingLoader);
    try {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      CblCallException ex =
          assertThrows(
              CblCallException.class,
              () -> ctx.programRegistry().call("MISSING-RT-PROG", new CblArg[0], false));
      assertTrue(ex.getMessage().contains("MISSING-RT-PROG"), ex.getMessage());
      assertEquals(1, ex.getSuppressed().length);
      assertInstanceOf(CblCallException.class, ex.getSuppressed()[0]);
      assertTrue(
          ex.getSuppressed()[0].getMessage().contains("locator-runtime-boom"),
          ex.getSuppressed()[0].getMessage());
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // 2. Direct META-INF/services parsing handles BOM, full/inline # comments, whitespace, and
    // deduplication, storing only List<String> + String in WeakHashMap values (no ClassLoader pin).
    Path svcDir = tempDir.resolve("direct-svc");
    Files.createDirectories(svcDir.resolve("META-INF/services"));
    Files.writeString(
        svcDir.resolve(ProviderDiscovery.SERVICE_RESOURCE),
        "\uFEFF# leading comment\n"
            + "   "
            + TestProvider.class.getName()
            + " # inline comment\n\n"
            + TestProvider.class.getName()
            + "\n"
            + "  "
            + SecondGoodProvider.class.getName()
            + "   \n",
        StandardCharsets.UTF_8);
    try (URLClassLoader svcLoader =
        new URLClassLoader(new URL[] {svcDir.toUri().toURL()}, getClass().getClassLoader())) {
      ProviderDiscovery discovery = new ProviderDiscovery();
      ProviderDiscovery.CachedDescriptors desc = discovery.getOrDiscoverDescriptors(svcLoader);
      assertNull(desc.discoveryErrorMessage());
      assertEquals(
          List.of(TestProvider.class.getName(), SecondGoodProvider.class.getName()),
          desc.providerClassNames());
      for (Object item : desc.providerClassNames()) {
        assertInstanceOf(String.class, item);
      }
    }

    // 3. When a cached SoftReference is GC-cleared and re-instantiation fails, the stale entry is
    // replaced with a sanitized errorMessage String (never retaining foreign Throwable objects).
    FlakyReinitProvider.ctorCalls.set(0);
    FlakyReinitProvider.shouldFail.set(true);
    ProviderDiscovery discovery = new ProviderDiscovery();
    discovery.putCachedInstanceEntry(
        FlakyReinitProvider.class,
        new ProviderDiscovery.ProviderInstanceCacheEntry(new SoftReference<>(null), null));
    assertThrows(
        CblCallException.class,
        () -> discovery.getOrCreateProviderInstance(FlakyReinitProvider.class));
    assertEquals(1, FlakyReinitProvider.ctorCalls.get());
    ProviderDiscovery.ProviderInstanceCacheEntry updated =
        discovery.getCachedInstanceEntry(FlakyReinitProvider.class);
    assertNotNull(updated);
    assertNull(updated.instanceRef());
    assertNotNull(updated.errorMessage());
    assertTrue(updated.errorMessage().contains("reinit-boom"), updated.errorMessage());
    // Subsequent call hits the cached errorMessage without re-invoking constructor.
    assertThrows(
        CblCallException.class,
        () -> discovery.getOrCreateProviderInstance(FlakyReinitProvider.class));
    assertEquals(1, FlakyReinitProvider.ctorCalls.get());
  }

  @Test
  void programsIndexEscapingRoundTripChildPrecedenceAndTier4DeclaringLoader(@TempDir Path tempDir)
      throws Exception {
    // 1. CblProgramsIndex escaping, formatting, and parsing round-trip.
    Map<String, String> original = new LinkedHashMap<>();
    original.put("#PAYROLL", "com.example.Payroll");
    original.put("A=B", "com.example.AB");
    original.put("NORMAL-SUB", "com.example.NormalSub");
    original.put("\\BACK", "com.example.Back");
    original.put("\\#BOTH", "com.example.Both");
    String formatted = CblProgramsIndex.format(original);
    Map<String, String> reparsed =
        CblProgramsIndex.parse(new BufferedReader(new StringReader(formatted)));
    assertEquals(original, reparsed);
    assertThrows(
        IllegalArgumentException.class, () -> CblProgramsIndex.formatEntry("BAD\nID", "Foo"));

    // 2. Child ClassLoader entries override parent entries while preserving JAR order within child.
    Path parentDir = tempDir.resolve("idx-parent");
    Path childDir1 = tempDir.resolve("idx-child-1");
    Path childDir2 = tempDir.resolve("idx-child-2");
    Files.createDirectories(parentDir.resolve("META-INF/cblang"));
    Files.createDirectories(childDir1.resolve("META-INF/cblang"));
    Files.createDirectories(childDir2.resolve("META-INF/cblang"));
    Files.writeString(
        parentDir.resolve(CblProgramsIndex.RESOURCE_PATH),
        "SHARED=com.parent.Shared\nPARENT-ONLY=com.parent.Only\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        childDir1.resolve(CblProgramsIndex.RESOURCE_PATH),
        "SHARED=com.child.First\nORDER=com.child.FirstOrder\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        childDir2.resolve(CblProgramsIndex.RESOURCE_PATH),
        "SHARED=com.child.Second\nORDER=com.child.SecondOrder\n",
        StandardCharsets.UTF_8);

    try (URLClassLoader parentLoader =
            new URLClassLoader(new URL[] {parentDir.toUri().toURL()}, null);
        URLClassLoader childLoader =
            new URLClassLoader(
                new URL[] {childDir1.toUri().toURL(), childDir2.toUri().toURL()}, parentLoader)) {
      Map<String, String> merged = CblProgramsIndex.loadFromClassLoader(childLoader);
      assertEquals("com.child.First", merged.get("SHARED"));
      assertEquals("com.child.FirstOrder", merged.get("ORDER"));
      assertEquals("com.parent.Only", merged.get("PARENT-ONLY"));
    }

    // 3. Tier 4 prioritizes the ClassLoader that declared the matching index entry ahead of
    // earlier candidate loaders (e.g., callerClass's loader).
    Path declDir = tempDir.resolve("idx-declaring");
    Files.createDirectories(declDir.resolve("META-INF/cblang"));
    Path declIndex = declDir.resolve(CblProgramsIndex.RESOURCE_PATH);
    String targetFqcn = MinimalProg.class.getName();
    Files.writeString(declIndex, "DECL-PREF=" + targetFqcn + "\n", StandardCharsets.UTF_8);
    AtomicBoolean declaringLoaderQueried = new AtomicBoolean(false);
    ClassLoader declaringTccl =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Enumeration<URL> getResources(String name) throws IOException {
            if (CblProgramsIndex.RESOURCE_PATH.equals(name)) {
              return Collections.enumeration(List.of(declIndex.toUri().toURL()));
            }
            return super.getResources(name);
          }

          @Override
          protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (targetFqcn.equals(name)) {
              declaringLoaderQueried.set(true);
            }
            return super.loadClass(name, resolve);
          }
        };
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader(declaringTccl);
    try {
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      assertEquals(
          7L,
          ctx.programRegistry()
              .call("DECL-PREF", new CblArg[0], true, CblProgramRegistryTest.class));
      assertTrue(declaringLoaderQueried.get());
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }
  }

  @Test
  void abstractAndInterfaceClassesRejectedWithoutClinitAndBigNumberSubclassPrecision() {
    // 1. Abstract class and interface are rejected in Tier 3 and Tier 6 without running <clinit>.
    dev.cblang.runtime.config.CblangConfig cfg =
        dev.cblang.runtime.config.CblangConfig.parse(
            """
            [runtime.programs]
            ABS-PROG = "%s"
            IFACE-PROG = "%s"
            """
                .formatted(
                    AbstractClinitProg.class.getName(), InterfaceClinitProg.class.getName()));
    CblRuntimeContext ctx = CblRuntimeContext.builder().config(cfg).build();
    assertThrows(
        CblCallException.class, () -> ctx.programRegistry().call("ABS-PROG", new CblArg[0], false));
    assertThrows(
        CblCallException.class,
        () -> ctx.programRegistry().call("IFACE-PROG", new CblArg[0], false));
    assertThrows(
        CblCallException.class,
        () ->
            ctx.programRegistry()
                .call("ABSTRACT-CLINIT-PROG", new CblArg[0], false, CblProgramRegistryTest.class));
    assertThrows(
        CblCallException.class,
        () ->
            ctx.programRegistry()
                .call("INTERFACE-CLINIT-PROG", new CblArg[0], false, CblProgramRegistryTest.class));
    assertFalse(AbstractClinitState.initialized);
    assertFalse(InterfaceClinitState.initialized);

    // 2. CblArg.snapshotNumber preserves full precision for BigDecimal and BigInteger subclasses.
    String preciseDecimal = "123456789012345678901234567890.123456789";
    String preciseInt = "987654321098765432109876543210987654321";
    CustomBigDecimal bdSub = new CustomBigDecimal(preciseDecimal);
    CustomBigInteger biSub = new CustomBigInteger(preciseInt);

    Number snappedBd = CblArg.snapshotNumber(bdSub);
    assertEquals(BigDecimal.class, snappedBd.getClass());
    assertEquals(new BigDecimal(preciseDecimal), snappedBd);

    Number snappedBi = CblArg.snapshotNumber(biSub);
    assertEquals(BigInteger.class, snappedBi.getClass());
    assertEquals(new BigInteger(preciseInt), snappedBi);

    CblArg.ContentValue cvBd = (CblArg.ContentValue) CblArg.byContentValue(bdSub);
    assertEquals(new BigDecimal(preciseDecimal), cvBd.value());
    CblArg.ContentValue cvBi = (CblArg.ContentValue) CblArg.byContentValue(biSub);
    assertEquals(new BigInteger(preciseInt), cvBi.value());
  }

  @Test
  void pass6CallHardeningIndexErrorsSiblingProvidersNoCtorClinitAndSingleReturnCode(
      @TempDir Path tempDir) throws Exception {
    // 1. CblProgramsIndex catches RuntimeException & LinkageError so Tier 4 failures do not escape
    // resolve() or abort Tier 6 fallback.
    for (Throwable failure :
        new Throwable[] {
          new IllegalStateException("index-rt-boom"), new LinkageError("index-link-boom")
        }) {
      ClassLoader brokenIndexLoader =
          new ClassLoader(getClass().getClassLoader()) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
              if (CblProgramsIndex.RESOURCE_PATH.equals(name)) {
                if (failure instanceof RuntimeException re) {
                  throw re;
                }
                throw (LinkageError) failure;
              }
              return super.getResources(name);
            }
          };
      CblProgramsIndex.LoadResult status =
          CblProgramsIndex.loadFromClassLoaderWithStatus(brokenIndexLoader);
      assertFalse(status.complete());
      assertTrue(status.entries().isEmpty());

      ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(brokenIndexLoader);
      try {
        CblRuntimeContext ctx = CblRuntimeContext.builder().build();
        assertEquals(
            "TIER6-OK",
            ctx.programRegistry()
                .call("TIER6-FALLBACK-PROBE", new CblArg[0], true, CblProgramRegistryTest.class));
      } finally {
        Thread.currentThread().setContextClassLoader(prevTccl);
      }
    }

    // 2. ProviderDiscovery deduplicates by Class<?> identity so distinct sibling/child-first
    // providers with the same binary class name are both queried.
    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler);
    Path sib1 = Files.createDirectory(tempDir.resolve("sib1"));
    Path sib2 = Files.createDirectory(tempDir.resolve("sib2"));
    compileSiblingProvider(compiler, sib1, false);
    compileSiblingProvider(compiler, sib2, true);
    try (URLClassLoader loader1 = childFirstProviderLoader(sib1, getClass().getClassLoader());
        URLClassLoader loader2 = childFirstProviderLoader(sib2, getClass().getClassLoader())) {
      ProviderDiscovery discovery = new ProviderDiscovery();
      CblRuntimeContext ctx = CblRuntimeContext.builder().build();
      ProviderDiscovery.Resolution res =
          discovery.resolve("SIBLING-SUB", ctx, List.of(loader1, loader2));
      assertNotNull(res.subprogram());
      assertEquals("FROM-SECOND-SIBLING", res.subprogram().invoke(new CblArg[0], true));
    }

    // 3. ReflectiveSubprogramAdapter verifies public constructor before <clinit>, wraps
    // RuntimeException in tryLoadClass, attaches firstProviderLoadError on Tier 6 failures,
    // and invokes getReturnCode() only once per invoke() when hasReturning == true.
    NoPublicCtorClinitState.initialized = false;
    CblRuntimeContext noCtorCtx = CblRuntimeContext.builder().build();
    assertThrows(
        CblCallException.class,
        () ->
            noCtorCtx
                .programRegistry()
                .call(
                    "NO-PUBLIC-CTOR-CLINIT-PROG",
                    new CblArg[0],
                    false,
                    CblProgramRegistryTest.class));
    assertFalse(NoPublicCtorClinitState.initialized);

    // Tier 5 broken provider error is attached via addSuppressed on Tier 6 tryLoadClass AND
    // instantiateFromClass CblCallException failures.
    Path brokenSvcDir = tempDir.resolve("tier6-suppressed-svc");
    Files.createDirectories(brokenSvcDir.resolve("META-INF/services"));
    Files.writeString(
        brokenSvcDir.resolve(ProviderDiscovery.SERVICE_RESOURCE),
        "no.such.MissingTier5Provider\n",
        StandardCharsets.UTF_8);
    String rtBoomFqcn = CblProgramRegistryTest.class.getPackageName() + ".Tier6RuntimeLoadBoom";
    ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
    try (URLClassLoader svcBase =
        new URLClassLoader(new URL[] {brokenSvcDir.toUri().toURL()}, getClass().getClassLoader())) {
      ClassLoader rtThrowingLoader =
          new ClassLoader(svcBase) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
              if (rtBoomFqcn.equals(name)) {
                throw new IllegalStateException("loadClass-rt-boom");
              }
              return super.loadClass(name, resolve);
            }
          };
      Thread.currentThread().setContextClassLoader(rtThrowingLoader);
      CblRuntimeContext suppCtx = CblRuntimeContext.builder().build();

      // Tier 6 instantiateFromClass failure attaches Tier 5 suppressed error.
      CblCallException instEx =
          assertThrows(
              CblCallException.class,
              () ->
                  suppCtx
                      .programRegistry()
                      .call(
                          "NO-PUBLIC-CTOR-CLINIT-PROG",
                          new CblArg[0],
                          false,
                          CblProgramRegistryTest.class));
      assertEquals(1, instEx.getSuppressed().length);
      assertInstanceOf(CblCallException.class, instEx.getSuppressed()[0]);

      // Tier 6 tryLoadClass RuntimeException wraps into CblCallException + attaches suppressed.
      CblCallException loadEx =
          assertThrows(
              CblCallException.class,
              () ->
                  suppCtx
                      .programRegistry()
                      .call(
                          "TIER6-RUNTIME-LOAD-BOOM",
                          new CblArg[0],
                          false,
                          CblProgramRegistryTest.class));
      assertInstanceOf(IllegalStateException.class, loadEx.getCause());
      assertEquals(1, loadEx.getSuppressed().length);
      assertInstanceOf(CblCallException.class, loadEx.getSuppressed()[0]);
    } finally {
      Thread.currentThread().setContextClassLoader(prevTccl);
    }

    // Single getReturnCode() invocation when hasReturning == true (normal return and EXIT PROGRAM).
    SingleReadReturnCodeProg.rcCalls.set(0);
    SingleReadReturnCodeProg.throwExit = false;
    CblRuntimeContext rcCtx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    "[runtime.programs]\nSINGLE-RC = \""
                        + SingleReadReturnCodeProg.class.getName()
                        + "\"\n"))
            .build();
    assertEquals(11L, rcCtx.programRegistry().call("SINGLE-RC", new CblArg[0], true));
    assertEquals(1, SingleReadReturnCodeProg.rcCalls.get());

    SingleReadReturnCodeProg.throwExit = true;
    assertEquals(12L, rcCtx.programRegistry().call("SINGLE-RC", new CblArg[0], true));
    assertEquals(2, SingleReadReturnCodeProg.rcCalls.get());
  }

  @Test
  void pass7AliasDeduplicationPostEntryNonPublicClinitReturnCodeAndInitialRecursive(
      @TempDir Path tempDir) throws Exception {
    // 1. F-03: Alias deduplication by canonical programId() across factories, config, callDirect,
    // non-RECURSIVE recursion guard, and CANCEL.
    AtomicInteger created = new AtomicInteger();
    AtomicInteger closed = new AtomicInteger();
    java.util.concurrent.atomic.AtomicReference<CblRuntimeContext> aliasCtxRef =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.function.Function<CblRuntimeContext, CblSubprogram> subFactory =
        c -> {
          int instId = created.incrementAndGet();
          return new CblSubprogram() {
            int counter = 0;

            @Override
            public String programId() {
              return "SUB";
            }

            @Override
            public Object invoke(CblArg[] args, boolean hasReturning) {
              if (args.length == 1 && args[0] instanceof CblArg.ByObject bo) {
                return aliasCtxRef
                    .get()
                    .programRegistry()
                    .call((String) bo.value(), new CblArg[0], true);
              }
              counter++;
              return instId * 100 + counter;
            }

            @Override
            public void closeFiles() {
              closed.incrementAndGet();
            }
          };
        };
    CblRuntimeContext aliasCtx =
        CblRuntimeContext.builder()
            .registerProgram("LEGACY8", subFactory)
            .registerProgram("SUB", subFactory)
            .build();
    aliasCtxRef.set(aliasCtx);
    CblProgramRegistry aliasReg = aliasCtx.programRegistry();

    // (b) Sequential CALL "LEGACY8" then CALL "SUB" share the single WORKING-STORAGE instance.
    assertEquals(101, aliasReg.call("LEGACY8", new CblArg[0], true));
    assertEquals(102, aliasReg.call("SUB", new CblArg[0], true));
    assertEquals(103, aliasReg.call("LEGACY8", new CblArg[0], true));
    assertEquals(1, created.get());

    // (a) Active CALL "LEGACY8" -> nested CALL "SUB" hits non-RECURSIVE guard.
    assertThrows(
        CblCallException.class,
        () -> aliasReg.call("LEGACY8", new CblArg[] {CblArg.byValue("SUB")}, true));

    // (d) callDirect rejects a distinct instance with the same canonical programId() "SUB".
    CblSubprogram distinctSub = subFactory.apply(aliasCtx);
    assertThrows(
        CblCallException.class, () -> aliasReg.callDirect(distinctSub, new CblArg[0], true));

    // (c) CANCEL "SUB" cancels shared instance and clears alias "LEGACY8".
    aliasReg.cancel("SUB");
    assertEquals(1, closed.get());
    assertFalse(aliasReg.isCached("SUB"));
    assertFalse(aliasReg.isCached("LEGACY8"));

    // Reverse order: CALL "SUB" first, active nested CALL "LEGACY8" (unseen alias) closes unused
    // candidate and rejects recursion; sequential CALL "LEGACY8" then reuses cached "SUB" instance.
    int beforeActiveReverse = closed.get();
    assertThrows(
        CblCallException.class,
        () -> aliasReg.call("SUB", new CblArg[] {CblArg.byValue("LEGACY8")}, true));
    assertEquals(beforeActiveReverse + 1, closed.get());
    int beforeSeqReverse = closed.get();
    assertEquals(301, aliasReg.call("SUB", new CblArg[0], true));
    assertEquals(302, aliasReg.call("LEGACY8", new CblArg[0], true));
    assertEquals(beforeSeqReverse + 1, closed.get());
    // CANCEL via alias "LEGACY8" cancels canonical "SUB" too.
    aliasReg.cancel("LEGACY8");
    assertFalse(aliasReg.isCached("SUB"));
    assertFalse(aliasReg.isCached("LEGACY8"));

    // 2. F-04: postEntry flag on CblCallException / CblLinkageException, CANCEL, and reflective
    // callees.
    CblCallException callEx = new CblCallException("pre");
    assertFalse(callEx.isPostEntry());
    assertSame(callEx, callEx.markPostEntry());
    assertTrue(callEx.isPostEntry());

    CblLinkageException linkEx = new CblLinkageException("pre");
    assertFalse(linkEx.isPostEntry());
    assertSame(linkEx, linkEx.markPostEntry());
    assertTrue(linkEx.isPostEntry());

    // CblProgramRegistry.cancel on active program marks CblCallException as postEntry.
    CblRuntimeContext f04Ctx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    """
                    [runtime.programs]
                    REFL-THROW-CALL = "%s"
                    REFL-THROW-LINK = "%s"
                    REFL-THROW-CHECKED = "%s"
                    """
                        .formatted(
                            ThrowCallProg.class.getName(),
                            ThrowLinkageProg.class.getName(),
                            ThrowCheckedProg.class.getName())))
            .build();
    CblSubprogram cancelSelf =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "CANCEL-SELF";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            f04Ctx.programRegistry().cancel("CANCEL-SELF");
            return null;
          }
        };
    CblCallException activeCancelEx =
        assertThrows(
            CblCallException.class,
            () -> f04Ctx.programRegistry().callDirect(cancelSelf, new CblArg[0], false));
    assertTrue(activeCancelEx.isPostEntry());
    CblCallException blankCancelEx =
        assertThrows(CblCallException.class, () -> f04Ctx.programRegistry().cancel("   "));
    assertTrue(blankCancelEx.isPostEntry());

    // Reflective callee post-entry faults are marked postEntry; pre-entry USING mismatch is not.
    CblCallException reflCallEx =
        assertThrows(
            CblCallException.class,
            () -> f04Ctx.programRegistry().call("REFL-THROW-CALL", new CblArg[0], false));
    assertTrue(reflCallEx.isPostEntry());
    CblLinkageException reflLinkEx =
        assertThrows(
            CblLinkageException.class,
            () -> f04Ctx.programRegistry().call("REFL-THROW-LINK", new CblArg[0], false));
    assertTrue(reflLinkEx.isPostEntry());
    CblCallException reflCheckedEx =
        assertThrows(
            CblCallException.class,
            () -> f04Ctx.programRegistry().call("REFL-THROW-CHECKED", new CblArg[0], false));
    assertTrue(reflCheckedEx.isPostEntry());
    assertInstanceOf(IOException.class, reflCheckedEx.getCause());
    CblLinkageException preEntryLinkEx =
        assertThrows(
            CblLinkageException.class,
            () ->
                f04Ctx
                    .programRegistry()
                    .call("REFL-THROW-CALL", new CblArg[] {CblArg.byValue(1L)}, false));
    assertFalse(preEntryLinkEx.isPostEntry());

    // 3. F-14: Non-public classes (and public nested classes inside non-public outer classes)
    // outside dev.cblang.runtime.call, plus private inner classes, are rejected without <clinit>.
    PrivateInnerClinitState.initialized = false;
    CblRuntimeContext privCtx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    "[runtime.programs]\nPRIV-INNER = \""
                        + PrivateInnerClinitProg.class.getName()
                        + "\"\n"))
            .build();
    assertThrows(
        CblCallException.class,
        () -> privCtx.programRegistry().call("PRIV-INNER", new CblArg[0], false));
    assertFalse(PrivateInnerClinitState.initialized);

    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    assertNotNull(compiler);
    Path extDir = Files.createDirectory(tempDir.resolve("f14-ext"));
    Path pkgDir = Files.createDirectories(extDir.resolve("otherpkg"));
    Path probeSrc = pkgDir.resolve("ClinitProbe.java");
    Path pkgPrivSrc = pkgDir.resolve("PkgPrivateClinitProg.java");
    Path outerSrc = pkgDir.resolve("PkgPrivateOuter.java");
    Files.writeString(
        probeSrc,
        """
        package otherpkg;
        public final class ClinitProbe {
          public static volatile boolean pkgPrivInit;
          public static volatile boolean outerInit;
          public static volatile boolean innerInit;
        }
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        pkgPrivSrc,
        """
        package otherpkg;
        class PkgPrivateClinitProg {
          static { ClinitProbe.pkgPrivInit = true; }
          public PkgPrivateClinitProg() {}
          public void run() {}
        }
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        outerSrc,
        """
        package otherpkg;
        class PkgPrivateOuter {
          static { ClinitProbe.outerInit = true; }
          public static class PublicInnerClinitProg {
            static { ClinitProbe.innerInit = true; }
            public PublicInnerClinitProg() {}
            public void run() {}
          }
        }
        """,
        StandardCharsets.UTF_8);
    assertEquals(
        0,
        compiler.run(
            null,
            null,
            null,
            "-d",
            extDir.toString(),
            probeSrc.toString(),
            pkgPrivSrc.toString(),
            outerSrc.toString()));
    try (URLClassLoader extLoader =
        new URLClassLoader(new URL[] {extDir.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> probeClass = Class.forName("otherpkg.ClinitProbe", true, extLoader);
      ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
      Thread.currentThread().setContextClassLoader(extLoader);
      try {
        CblRuntimeContext extCtx =
            CblRuntimeContext.builder()
                .config(
                    dev.cblang.runtime.config.CblangConfig.parse(
                        """
                        [runtime.programs]
                        EXT-PKG-PRIV = "otherpkg.PkgPrivateClinitProg"
                        EXT-INNER = "otherpkg.PkgPrivateOuter$PublicInnerClinitProg"
                        """))
                .build();
        assertThrows(
            CblCallException.class,
            () -> extCtx.programRegistry().call("EXT-PKG-PRIV", new CblArg[0], false));
        assertThrows(
            CblCallException.class,
            () -> extCtx.programRegistry().call("EXT-INNER", new CblArg[0], false));
        assertThrows(
            CblCallException.class,
            () ->
                extCtx
                    .programRegistry()
                    .call("PKG-PRIVATE-CLINIT-PROG", new CblArg[0], false, probeClass));
        assertFalse(probeClass.getField("pkgPrivInit").getBoolean(null));
        assertFalse(probeClass.getField("outerInit").getBoolean(null));
        assertFalse(probeClass.getField("innerInit").getBoolean(null));
      } finally {
        Thread.currentThread().setContextClassLoader(prevTccl);
      }
    }

    // 4. F-15: ReflectiveSubprogramAdapter.readReturnCode() propagates InvocationTargetException
    // causes instead of swallowing them as 0L.
    CblRuntimeContext f15Ctx =
        CblRuntimeContext.builder()
            .config(
                dev.cblang.runtime.config.CblangConfig.parse(
                    """
                    [runtime.programs]
                    RC-RUNTIME = "%s"
                    RC-ERROR = "%s"
                    RC-CHECKED = "%s"
                    """
                        .formatted(
                            ReturnCodeRuntimeThrowProg.class.getName(),
                            ReturnCodeErrorThrowProg.class.getName(),
                            ReturnCodeCheckedThrowProg.class.getName())))
            .build();
    IllegalStateException rcRt =
        assertThrows(
            IllegalStateException.class,
            () -> f15Ctx.programRegistry().call("RC-RUNTIME", new CblArg[0], true));
    assertEquals("rc-runtime-boom", rcRt.getMessage());
    AssertionError rcErr =
        assertThrows(
            AssertionError.class,
            () -> f15Ctx.programRegistry().call("RC-ERROR", new CblArg[0], true));
    assertEquals("rc-error-boom", rcErr.getMessage());
    CblCallException rcChk =
        assertThrows(
            CblCallException.class,
            () -> f15Ctx.programRegistry().call("RC-CHECKED", new CblArg[0], true));
    assertTrue(rcChk.isPostEntry());
    assertInstanceOf(IOException.class, rcChk.getCause());

    // 5. F-16: isInitial() && isRecursive() fails fast with CblCallException in call(),
    // callDirect(), and enterMain() without leaking callDepth.
    CblSubprogram invalidBoth =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "INIT-AND-REC";
          }

          @Override
          public boolean isInitial() {
            return true;
          }

          @Override
          public boolean isRecursive() {
            return true;
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            return "NEVER";
          }
        };
    CblRuntimeContext f16Ctx =
        CblRuntimeContext.builder().registerProgram("INIT-AND-REC", invalidBoth).build();
    assertThrows(
        CblCallException.class,
        () -> f16Ctx.programRegistry().call("INIT-AND-REC", new CblArg[0], true));
    assertThrows(
        CblCallException.class,
        () -> f16Ctx.programRegistry().callDirect(invalidBoth, new CblArg[0], true));
    assertThrows(CblCallException.class, () -> f16Ctx.programRegistry().enterMain(invalidBoth));
    assertFalse(f16Ctx.programRegistry().isCached("INIT-AND-REC"));
    // Confirm enterMain did not leak callDepth by checking top-level STOP RUN returns null.
    CblSubprogram stopProbe =
        new CblSubprogram() {
          @Override
          public String programId() {
            return "STOP-AFTER-F16";
          }

          @Override
          public Object invoke(CblArg[] args, boolean hasReturning) {
            throw CblStopRun.INSTANCE;
          }
        };
    assertNull(f16Ctx.programRegistry().callDirect(stopProbe, new CblArg[0], false));
  }

  private static final class PrivateInnerClinitState {
    static volatile boolean initialized;
  }

  private static class PrivateInnerClinitProg {
    static {
      PrivateInnerClinitState.initialized = true;
    }

    public PrivateInnerClinitProg() {}

    public void run() {}
  }

  public static class ThrowCallProg {
    public void run() {
      throw new CblCallException("callee-call-ex");
    }
  }

  public static class ThrowLinkageProg {
    public void run() {
      throw new CblLinkageException("callee-link-ex");
    }
  }

  public static class ThrowCheckedProg {
    public void run() throws IOException {
      throw new IOException("callee-checked-ex");
    }
  }

  public static class ReturnCodeRuntimeThrowProg {
    public void run() {}

    public int getReturnCode() {
      throw new IllegalStateException("rc-runtime-boom");
    }
  }

  public static class ReturnCodeErrorThrowProg {
    public void run() {}

    public int getReturnCode() {
      throw new AssertionError("rc-error-boom");
    }
  }

  public static class ReturnCodeCheckedThrowProg {
    public void run() {}

    public int getReturnCode() throws IOException {
      throw new IOException("rc-checked-boom");
    }
  }

  private static void compileSiblingProvider(
      javax.tools.JavaCompiler compiler, Path dir, boolean resolvesTarget) throws IOException {
    String body =
        resolvesTarget
            ? """
            if ("SIBLING-SUB".equals(id)) {
              return Optional.of(new CblSubprogram() {
                @Override public String programId() { return "SIBLING-SUB"; }
                @Override public Object invoke(CblArg[] args, boolean hasReturning) {
                  return "FROM-SECOND-SIBLING";
                }
              });
            }
            return Optional.empty();
            """
            : "return Optional.empty();";
    Path src = dir.resolve("SiblingSameNameProvider.java");
    Files.writeString(
        src,
        """
        import dev.cblang.runtime.call.CblArg;
        import dev.cblang.runtime.call.CblSubprogram;
        import dev.cblang.runtime.call.CblSubprogramProvider;
        import dev.cblang.runtime.config.CblRuntimeContext;
        import java.util.Optional;
        public final class SiblingSameNameProvider implements CblSubprogramProvider {
          @Override
          public Optional<CblSubprogram> resolve(String id, CblRuntimeContext ctx) {
            %s
          }
        }
        """
            .formatted(body),
        StandardCharsets.UTF_8);
    int rc =
        compiler.run(
            null,
            null,
            null,
            "-cp",
            System.getProperty("java.class.path"),
            "-d",
            dir.toString(),
            src.toString());
    assertEquals(0, rc);
    Path svc = dir.resolve(ProviderDiscovery.SERVICE_RESOURCE);
    Files.createDirectories(svc.getParent());
    Files.writeString(svc, "SiblingSameNameProvider\n", StandardCharsets.UTF_8);
  }

  private static URLClassLoader childFirstProviderLoader(Path dir, ClassLoader parent)
      throws IOException {
    return new URLClassLoader(new URL[] {dir.toUri().toURL()}, parent) {
      @Override
      protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if ("SiblingSameNameProvider".equals(name)) {
          Class<?> c = findLoadedClass(name);
          if (c == null) {
            c = findClass(name);
          }
          if (resolve) {
            resolveClass(c);
          }
          return c;
        }
        return super.loadClass(name, resolve);
      }
    };
  }
}

final class NoPublicCtorClinitState {
  static volatile boolean initialized;
}

class NoPublicCtorClinitProg {
  static {
    NoPublicCtorClinitState.initialized = true;
  }

  private NoPublicCtorClinitProg() {}

  public void run() {}
}

class SingleReadReturnCodeProg {
  static final AtomicInteger rcCalls = new AtomicInteger();
  static volatile boolean throwExit;

  public SingleReadReturnCodeProg() {}

  public void run() {
    if (throwExit) {
      throw CblExitProgram.INSTANCE;
    }
  }

  public int getReturnCode() {
    return 10 + rcCalls.incrementAndGet();
  }
}

final class UnrelatedTier6ProbeState {
  static volatile boolean initialized;
}

class UnrelatedTier6Probe {
  static {
    UnrelatedTier6ProbeState.initialized = true;
  }
}

final class AbstractClinitState {
  static volatile boolean initialized;
}

abstract class AbstractClinitProg implements CblSubprogram {
  static {
    AbstractClinitState.initialized = true;
  }
}

final class InterfaceClinitState {
  static volatile boolean initialized;

  static boolean mark() {
    initialized = true;
    return true;
  }
}

interface InterfaceClinitProg extends CblSubprogram {
  boolean TRIGGER = InterfaceClinitState.mark();
}

final class CustomBigDecimal extends BigDecimal {
  CustomBigDecimal(String val) {
    super(val);
  }
}

final class CustomBigInteger extends BigInteger {
  CustomBigInteger(String val) {
    super(val);
  }
}

class StaticRunOnlyProg {
  public StaticRunOnlyProg() {}

  public static void run() {}
}

class FailingClinitProg {
  static {
    if (true) {
      throw new RuntimeException("clinit-boom");
    }
  }

  public FailingClinitProg() {}

  public void run() {}
}

class Tier6FallbackProbe implements CblSubprogram {
  public Tier6FallbackProbe() {}

  @Override
  public String programId() {
    return "TIER6-FALLBACK-PROBE";
  }

  @Override
  public Object invoke(CblArg[] args, boolean hasReturning) {
    return "TIER6-OK";
  }
}
