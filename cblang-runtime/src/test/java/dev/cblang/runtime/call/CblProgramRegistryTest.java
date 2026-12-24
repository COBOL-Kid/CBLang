package dev.cblang.runtime.call;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblStopRun;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

    assertThrows(
        CblStopRun.class, () -> ctx.programRegistry().call("STOP-PROG", new CblArg[0], false));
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

    // No-arg constructor InvocationTargetException propagates instead of misleading message.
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
    IllegalStateException rtEx =
        assertThrows(
            IllegalStateException.class,
            () -> ctorCtx.programRegistry().call("NOARG-RUNTIME", new CblArg[0], false));
    assertEquals("real no-arg boom", rtEx.getMessage());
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

    // ServiceLoader deduplicates provider class across parent and child classloaders.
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
    assertThrows(
        CblStopRun.class, () -> initCtx.programRegistry().call("INIT-STOP", new CblArg[0], false));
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
        Thread.sleep(50);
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
