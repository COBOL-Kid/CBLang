package dev.cblang.semantic;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JavaSourceCompiler;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClasspathResolverTest {

  @Test
  void isolatesTranspilerInternalsWhileExposingJdkAndRuntime() {
    try (ClasspathResolver resolver = ClasspathResolver.create(List.of())) {
      assertTrue(
          resolver.resolveClass("dev.cblang.diagnostic.Severity").isEmpty(),
          "Compiler internals must never resolve on ClasspathResolver");
      assertTrue(resolver.resolveClass("java.lang.String").isPresent());
      assertTrue(resolver.resolveClass("java.nio.file.Files").isPresent());
      assertTrue(resolver.resolveClass("dev.cblang.runtime.config.CblRuntimeContext").isPresent());
    }
  }

  @Test
  void resolvesUserClassesAndNestedClassesWithDotAndDollar(@TempDir Path tempDir) {
    String helperSrc =
        """
        package com.acme.test;
        public class Outer {
          public static class Inner {
            public static String ping() { return "pong"; }
          }
          public static String pick(String s) { return "str"; }
          public static String pick(byte[] b) { return "bytes"; }
          public static String ambig(String s) { return "s"; }
          public static String ambig(Integer i) { return "i"; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(new GeneratedJava("com.acme.test", "Outer", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Optional<Class<?>> dollar = resolver.resolveClass("com.acme.test.Outer$Inner");
      Optional<Class<?>> dot = resolver.resolveClass("com.acme.test.Outer.Inner");
      assertTrue(dollar.isPresent());
      assertTrue(dot.isPresent());
      assertSame(dollar.get(), dot.get());
      assertEquals("com.acme.test.Outer.Inner", ClasspathResolver.javaSourceTypeName(dot.get()));

      Class<?> outer = resolver.resolveClass("com.acme.test.Outer").orElseThrow();
      // ALPHA prefers String over byte[]
      ClasspathResolver.ResolveResult alphaRes =
          resolver.resolveMethod(
              outer,
              "pick",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, alphaRes);
      assertEquals(
          String.class,
          ((ClasspathResolver.ResolveResult.Found) alphaRes).executable().getParameterTypes()[0]);

      // GROUP prefers byte[] over String
      ClasspathResolver.ResolveResult groupRes =
          resolver.resolveMethod(
              outer,
              "pick",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.GROUP)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, groupRes);
      assertEquals(
          byte[].class,
          ((ClasspathResolver.ResolveResult.Found) groupRes).executable().getParameterTypes()[0]);

      // NULL on ambig(String) vs ambig(Integer) is ambiguous
      ClasspathResolver.ResolveResult ambigRes =
          resolver.resolveMethod(
              outer,
              "ambig",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Ambiguous.class, ambigRes);
    }
  }

  @Test
  void resolvesJdkVarargsMethodsLikePathOfAndFilesExists() {
    try (ClasspathResolver resolver = ClasspathResolver.create(List.of())) {
      Class<?> pathCls = resolver.resolveClass("java.nio.file.Path").orElseThrow();
      ClasspathResolver.ResolveResult pathOf =
          resolver.resolveMethod(
              pathCls,
              "of",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, pathOf);
      ClasspathResolver.ResolveResult.Found pathFound =
          (ClasspathResolver.ResolveResult.Found) pathOf;
      assertTrue(pathFound.usedVarArgs());
      assertTrue(pathFound.directVarArgs());
      assertEquals(1, pathFound.fixedParamCount());

      Class<?> filesCls = resolver.resolveClass("java.nio.file.Files").orElseThrow();
      ClasspathResolver.ResolveResult exists =
          resolver.resolveMethod(
              filesCls, "exists", true, List.of(ClasspathResolver.CobolArg.objectRef(pathCls)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, exists);
      ClasspathResolver.ResolveResult.Found existsFound =
          (ClasspathResolver.ResolveResult.Found) exists;
      assertTrue(existsFound.directVarArgs());
      Method existsMethod = (Method) existsFound.executable();
      assertEquals(boolean.class, existsMethod.getReturnType());

      ClasspathResolver.ResolveResult fileSize =
          resolver.resolveMethod(
              filesCls, "size", true, List.of(ClasspathResolver.CobolArg.objectRef(pathCls)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, fileSize);
      assertFalse(((ClasspathResolver.ResolveResult.Found) fileSize).directVarArgs());
    }
  }

  @Test
  void rejectsNonStaticMemberInnerClassConstructor(@TempDir Path tempDir) {
    String helperSrc =
        """
        package com.acme.inner;
        public class Outer {
          public class NonStaticInner {
            public NonStaticInner() {}
          }
          public static class StaticInner {
            public StaticInner() {}
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.inner", "Outer", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> nonStaticInner =
          resolver.resolveClass("com.acme.inner.Outer.NonStaticInner").orElseThrow();
      ClasspathResolver.ResolveResult res = resolver.resolveConstructor(nonStaticInner, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, res);
      assertEquals(
          "Cannot instantiate non-static inner class 'com.acme.inner.Outer.NonStaticInner'",
          ((ClasspathResolver.ResolveResult.NotFound) res).reason());

      Class<?> staticInner =
          resolver.resolveClass("com.acme.inner.Outer.StaticInner").orElseThrow();
      ClasspathResolver.ResolveResult okRes = resolver.resolveConstructor(staticInner, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, okRes);
    }
  }

  @Test
  void rejectsInaccessibleVarargsComponentForZeroVarargsArguments(@TempDir Path tempDir) {
    String helperSrc =
        """
        package com.acme.varargs;
        class HiddenArg {}
        class PrivBase {}
        public class GuardApi {
          public interface PubIface {}
          public static class PubSub extends PrivBase implements PubIface {}
          public static class CtorSubVar {
            public CtorSubVar(PrivBase... xs) {}
            public CtorSubVar(Object... xs) {}
          }
          public GuardApi(HiddenArg... xs) {}
          public static int varOnly(HiddenArg... xs) { return 1; }
          public static int varWithFixed(String prefix, HiddenArg... xs) { return 2; }
          public static int varArray(HiddenArg[]... xs) { return 3; }
          public static int competing(HiddenArg... xs) { return 4; }
          public static int competing(String... xs) { return 5; }
          public static int competingObj(HiddenArg... xs) { return 6; }
          public static int competingObj(Object... xs) { return 7; }
          public static int competingFixed(String prefix, HiddenArg... xs) { return 8; }
          public static int competingFixed(String prefix, Integer... xs) { return 9; }
          public static int pubSub(PubSub... xs) { return 10; }
          public static int pubSub(PrivBase... xs) { return 11; }
          public static int strObj(String... xs) { return 12; }
          public static int strObj(Object... xs) { return 13; }
          public static int subVar(PrivBase... xs) { return 14; }
          public static int subVar(Object... xs) { return 15; }
          public static int subVarIface(PrivBase... xs) { return 16; }
          public static int subVarIface(PubIface... xs) { return 17; }
          public static int subVarFixed(PubSub a, PrivBase... xs) { return 18; }
          public static int subVarFixed(Object... xs) { return 19; }
          public static int scoreTrap(CharSequence a, HiddenArg... xs) { return 20; }
          public static int scoreTrap(String a, String... xs) { return 21; }
          public static int scoreTrapPub(CharSequence a, Integer... xs) { return 22; }
          public static int scoreTrapPub(String a, String... xs) { return 23; }
          public static int rev(CharSequence a, String... xs) { return 24; }
          public static int rev(String a, Object... xs) { return 25; }
          public static int clearWinner(CharSequence a, Object... xs) { return 26; }
          public static int clearWinner(String a, String... xs) { return 27; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.varargs", "GuardApi", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.varargs.GuardApi").orElseThrow();
      Class<?> pubSubCls = resolver.resolveClass("com.acme.varargs.GuardApi.PubSub").orElseThrow();
      Class<?> ctorSubVarCls =
          resolver.resolveClass("com.acme.varargs.GuardApi.CtorSubVar").orElseThrow();
      ClasspathResolver.CobolArg alphaArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      ClasspathResolver.CobolArg intArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      ClasspathResolver.CobolArg pubSubArg = ClasspathResolver.CobolArg.objectRef(pubSubCls);

      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveConstructor(api, List.of()));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "varOnly", true, List.of()));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "varWithFixed", true, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "varArray", true, List.of()));

      // HiddenArg... vs String... with 0 args is ambiguous in javac; with 1 String arg it picks
      // String...
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "competing", true, List.of()));
      ClasspathResolver.ResolveResult competingOneArg =
          resolver.resolveMethod(api, "competing", true, List.of(alphaArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, competingOneArg);
      assertEquals(
          String[].class,
          ((ClasspathResolver.ResolveResult.Found) competingOneArg)
              .executable()
              .getParameterTypes()[0]);

      // HiddenArg... is more specific than Object... with 0 args, then rejected as inaccessible
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "competingObj", true, List.of()));

      // (String, HiddenArg...) vs (String, Integer...) with 1 String arg (0 varargs) is ambiguous
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "competingFixed", true, List.of(alphaArg)));

      // Accessible subtype PubSub... beats inaccessible supertype PrivBase... with 0 args
      ClasspathResolver.ResolveResult pubSubRes =
          resolver.resolveMethod(api, "pubSub", true, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, pubSubRes);
      assertEquals(
          pubSubCls.arrayType(),
          ((ClasspathResolver.ResolveResult.Found) pubSubRes).executable().getParameterTypes()[0]);

      // String... beats Object... with 0 args per JLS §15.12.2.5
      ClasspathResolver.ResolveResult strObjRes =
          resolver.resolveMethod(api, "strObj", true, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, strObjRes);
      assertEquals(
          String[].class,
          ((ClasspathResolver.ResolveResult.Found) strObjRes).executable().getParameterTypes()[0]);

      // 1+ varargs args with accessible subclass PubSub competing against inaccessible PrivBase...
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "subVar", true, List.of(pubSubArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "subVarIface", true, List.of(pubSubArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "subVarFixed", true, List.of(pubSubArg, pubSubArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveConstructor(ctorSubVarCls, List.of(pubSubArg)));

      // Phase 2 specificity across all Java-applicable varargs overloads (JLS §15.12.2.5)
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "scoreTrap", true, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "scoreTrapPub", true, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(api, "rev", true, List.of(alphaArg)));
      ClasspathResolver.ResolveResult clearWinnerRes =
          resolver.resolveMethod(api, "clearWinner", true, List.of(alphaArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, clearWinnerRes);
      ClasspathResolver.ResolveResult.Found clearFound =
          (ClasspathResolver.ResolveResult.Found) clearWinnerRes;
      assertArrayEquals(
          new Class<?>[] {String.class, String[].class},
          clearFound.executable().getParameterTypes());
    }
  }

  @Test
  void retainsAccessibleBridgeMethodOverInaccessibleCovariantOverride(@TempDir Path tempDir) {
    String pubItemSrc =
        """
        package com.acme.bridge;
        public class PubItem {
          public String label() { return "BRIDGE-OK"; }
        }
        """;
    String baseMakerSrc =
        """
        package com.acme.bridge;
        public class BaseMaker {
          public PubItem make() { return new PubItem(); }
          public PubItem makeVar(String... xs) { return new PubItem(); }
          public Object normal() { return "base"; }
        }
        """;
    String subMakerSrc =
        """
        package com.acme.bridge;
        class PrivItem extends PubItem {
          @Override
          public String label() { return "BRIDGE-OK"; }
        }
        public class SubMaker extends BaseMaker {
          @Override
          public PrivItem make() { return new PrivItem(); }
          @Override
          public PrivItem makeVar(String... xs) { return new PrivItem(); }
          @Override
          public String normal() { return "sub"; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.acme.bridge", "PubItem", pubItemSrc),
                new GeneratedJava("com.acme.bridge", "BaseMaker", baseMakerSrc),
                new GeneratedJava("com.acme.bridge", "SubMaker", subMakerSrc)),
            tempDir,
            List.of());
    assertTrue(cr.success(), () -> "Bridge helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> pubItem = resolver.resolveClass("com.acme.bridge.PubItem").orElseThrow();
      Class<?> subMaker = resolver.resolveClass("com.acme.bridge.SubMaker").orElseThrow();
      ClasspathResolver.CobolArg alphaArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      ClasspathResolver.CobolArg intArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);

      ClasspathResolver.ResolveResult makeRes =
          resolver.resolveMethod(subMaker, "make", false, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, makeRes);
      Method makeMethod = (Method) ((ClasspathResolver.ResolveResult.Found) makeRes).executable();
      assertEquals(pubItem, makeMethod.getReturnType());

      // Covariant varargs bridge omits ACC_VARARGS in bytecode; varargs must remain usable for 0
      // and 2+ arguments while keeping accessible bridge return type PubItem.
      ClasspathResolver.ResolveResult makeVar0 =
          resolver.resolveMethod(subMaker, "makeVar", false, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, makeVar0);
      ClasspathResolver.ResolveResult.Found makeVar0Found =
          (ClasspathResolver.ResolveResult.Found) makeVar0;
      assertTrue(makeVar0Found.usedVarArgs());
      assertFalse(makeVar0Found.directVarArgs());
      assertEquals(0, makeVar0Found.fixedParamCount());
      assertEquals(pubItem, ((Method) makeVar0Found.executable()).getReturnType());

      ClasspathResolver.ResolveResult makeVar2 =
          resolver.resolveMethod(subMaker, "makeVar", false, List.of(alphaArg, alphaArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, makeVar2);
      ClasspathResolver.ResolveResult.Found makeVar2Found =
          (ClasspathResolver.ResolveResult.Found) makeVar2;
      assertTrue(makeVar2Found.usedVarArgs());
      assertFalse(makeVar2Found.directVarArgs());
      assertEquals(0, makeVar2Found.fixedParamCount());
      assertEquals(pubItem, ((Method) makeVar2Found.executable()).getReturnType());

      ClasspathResolver.ResolveResult normalRes =
          resolver.resolveMethod(subMaker, "normal", false, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, normalRes);
      Method normalMethod =
          (Method) ((ClasspathResolver.ResolveResult.Found) normalRes).executable();
      assertEquals(String.class, normalMethod.getReturnType());
    }
  }

  @Test
  void distinguishesBoxedWrappersFromPrimitivesForS1(@TempDir Path tempDir) {
    String helperSrc =
        """
        package com.acme.boxed;
        public class BoxedApi {
          public static int pick(Integer x) { return 1; }
          public static int pick(double x) { return 2; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.boxed", "BoxedApi", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.boxed.BoxedApi").orElseThrow();
      ClasspathResolver.CobolArg intArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      ClasspathResolver.ResolveResult res =
          resolver.resolveMethod(api, "pick", true, List.of(intArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, res);
      assertEquals(
          Integer.class,
          ((ClasspathResolver.ResolveResult.Found) res).executable().getParameterTypes()[0]);

      assertEquals(Integer.class, ClasspathResolver.emittedJavaArgType(intArg, Integer.class));
      assertEquals(int.class, ClasspathResolver.emittedJavaArgType(intArg, int.class));
      assertEquals(Byte.class, ClasspathResolver.emittedJavaArgType(intArg, Byte.class));
      assertEquals(Short.class, ClasspathResolver.emittedJavaArgType(intArg, Short.class));
      assertEquals(Long.class, ClasspathResolver.emittedJavaArgType(intArg, Long.class));
      assertEquals(Boolean.class, ClasspathResolver.emittedJavaArgType(intArg, Boolean.class));
      assertEquals(Float.class, ClasspathResolver.emittedJavaArgType(intArg, Float.class));
      assertEquals(Double.class, ClasspathResolver.emittedJavaArgType(intArg, Double.class));
    }
  }

  @Test
  void handlesInaccessibleFixedParamsAndFixedArityShadowingForS2(@TempDir Path tempDir) {
    String helperSrc =
        """
        package com.acme.s2;
        class Hidden {}
        public class S2Api {
          public static class PubSub extends Hidden {}
          public static int hiddenVsObj(Hidden h) { return 1; }
          public static int hiddenVsObj(Object o) { return 2; }
          public static int compVsVar(Comparable<?> c) { return 3; }
          public static int compVsVar(String... xs) { return 4; }
          public static int compNullRef(Comparable<?> c, String s, String t) { return 5; }
          public static int compNullRef(String a, String... xs) { return 6; }
          public static int compNullPrim(Comparable<?> c, int n, int u) { return 7; }
          public static int compNullPrim(String a, Integer... xs) { return 8; }
          public static int hiddenNull(Hidden h) { return 9; }
          public static int hiddenNull(String... xs) { return 10; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(new GeneratedJava("com.acme.s2", "S2Api", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.s2.S2Api").orElseThrow();
      Class<?> pubSub = resolver.resolveClass("com.acme.s2.S2Api.PubSub").orElseThrow();
      ClasspathResolver.CobolArg pubSubArg = ClasspathResolver.CobolArg.objectRef(pubSub);
      ClasspathResolver.CobolArg nullArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);
      ClasspathResolver.CobolArg alphaArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      ClasspathResolver.CobolArg intArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);

      // Non-NULL PubSub selects m(Hidden) over m(Object) in Phase 1
      ClasspathResolver.ResolveResult hiddenRes =
          resolver.resolveMethod(api, "hiddenVsObj", true, List.of(pubSubArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, hiddenRes);
      assertEquals(
          "Hidden",
          ((ClasspathResolver.ResolveResult.Found) hiddenRes)
              .executable()
              .getParameterTypes()[0]
              .getSimpleName());

      // NULL selects m(Object) because Hidden is inaccessible for null cast
      ClasspathResolver.ResolveResult nullRes =
          resolver.resolveMethod(api, "hiddenVsObj", true, List.of(nullArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, nullRes);
      assertEquals(
          Object.class,
          ((ClasspathResolver.ResolveResult.Found) nullRes).executable().getParameterTypes()[0]);

      // m(Comparable<?>) shadows m(String...) for 1 ALPHA arg, but 2 ALPHA args resolves varargs
      ClasspathResolver.ResolveResult shadowed =
          resolver.resolveMethod(api, "compVsVar", true, List.of(alphaArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, shadowed);
      assertTrue(
          ((ClasspathResolver.ResolveResult.NotFound) shadowed).reason().contains("shadowed"));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(api, "compVsVar", true, List.of(alphaArg, alphaArg)));

      // Fixed-arity shadowing with typed NULL follows Java's emitted argument types:
      // ((String) null) matches String, while ((Integer) null) unboxes to int ahead of varargs.
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "compNullRef", true, List.of(alphaArg, nullArg, alphaArg)));
      var compNullPrimShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(
                  api, "compNullPrim", true, List.of(alphaArg, nullArg, intArg)));
      assertTrue(
          compNullPrimShadow.reason().contains("shadowed in Java"), compNullPrimShadow.reason());
      // Packed single NULL does not match the 3-arg fixed overload.
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(api, "compNullPrim", true, List.of(alphaArg, nullArg)));
      ClasspathResolver.ResolveResult hiddenNullRes =
          resolver.resolveMethod(api, "hiddenNull", true, List.of(nullArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, hiddenNullRes);
      assertEquals(
          String[].class,
          ((ClasspathResolver.ResolveResult.Found) hiddenNullRes)
              .executable()
              .getParameterTypes()[0]);
    }
  }

  @Test
  void resolvesObjectInstanceMethodsOnInterfacesForS6() {
    try (ClasspathResolver resolver = ClasspathResolver.create(List.of())) {
      Class<?> listCls = resolver.resolveClass("java.util.List").orElseThrow();
      Class<?> runnableCls = resolver.resolveClass("java.lang.Runnable").orElseThrow();

      ClasspathResolver.ResolveResult listToString =
          resolver.resolveMethod(listCls, "toString", false, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, listToString);
      assertEquals(
          String.class,
          ((Method) ((ClasspathResolver.ResolveResult.Found) listToString).executable())
              .getReturnType());

      ClasspathResolver.ResolveResult runHashCode =
          resolver.resolveMethod(runnableCls, "hashCode", false, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, runHashCode);

      // Static calls on interfaces must not resolve Object instance methods
      ClasspathResolver.ResolveResult staticToString =
          resolver.resolveMethod(listCls, "toString", true, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, staticToString);
    }
  }

  @Test
  void handlesLinkageErrorWhenInspectingMethodsAndConstructorsForS8(@TempDir Path tempDir)
      throws Exception {
    String depSrc =
        """
        package com.acme.s8;
        public class OptDep {}
        """;
    String apiSrc =
        """
        package com.acme.s8;
        public class BrokenApi {
          public BrokenApi(OptDep dep) {}
          public static void ping(OptDep dep) {}
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.acme.s8", "OptDep", depSrc),
                new GeneratedJava("com.acme.s8", "BrokenApi", apiSrc)),
            tempDir,
            List.of());
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());
    Files.delete(tempDir.resolve("com/acme/s8/OptDep.class"));

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> brokenApi = resolver.resolveClass("com.acme.s8.BrokenApi").orElseThrow();
      ClasspathResolver.ResolveResult ctorRes = resolver.resolveConstructor(brokenApi, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, ctorRes);
      assertTrue(((ClasspathResolver.ResolveResult.NotFound) ctorRes).reason().contains("missing"));

      ClasspathResolver.ResolveResult methodRes =
          resolver.resolveMethod(brokenApi, "ping", true, List.of());
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, methodRes);
      assertTrue(
          ((ClasspathResolver.ResolveResult.NotFound) methodRes).reason().contains("missing"));
    }
  }

  @Test
  void enforcesClosedGuardStaticHidingInterfaceObjectDistanceAndPhase1Specificity(
      @TempDir Path tempDir) throws Exception {
    String helperSrc =
        """
        package com.acme.rev;
        import java.io.Serializable;
        public class RevApi {
          public static class Base {
            public static String hide(String... xs) { return "base"; }
          }
          public static class Sub extends Base {
            public static String hide(String[] xs) { return "sub"; }
          }
          public interface IBase {}
          public interface ISub extends IBase {}
          public static int ifaceDist(IBase x) { return 1; }
          public static int ifaceDist(Object x) { return 2; }
          public static int phase1Amb(Comparable<?> c) { return 1; }
          public static int phase1Amb(Serializable s) { return 2; }
          public static int phase1Amb(Object o) { return 3; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(new GeneratedJava("com.acme.rev", "RevApi", helperSrc), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    ClasspathResolver closedResolver = ClasspathResolver.createLazy(List.of(tempDir));
    try {
      Class<?> sub = closedResolver.resolveClass("com.acme.rev.RevApi.Sub").orElseThrow();
      Class<?> api = closedResolver.resolveClass("com.acme.rev.RevApi").orElseThrow();
      Class<?> iSub = closedResolver.resolveClass("com.acme.rev.RevApi.ISub").orElseThrow();
      Class<?> iBase = closedResolver.resolveClass("com.acme.rev.RevApi.IBase").orElseThrow();

      // Static hiding: Sub.hide(String[]) does NOT inherit varargs from Base.hide(String...).
      ClasspathResolver.ResolveResult hideRes =
          closedResolver.resolveMethod(
              sub,
              "hide",
              true,
              List.of(
                  ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA),
                  ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA)));
      assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, hideRes);

      // Interface -> Object distance ranks strictly behind superinterfaces.
      ClasspathResolver.ResolveResult ifaceRes =
          closedResolver.resolveMethod(
              api, "ifaceDist", true, List.of(ClasspathResolver.CobolArg.objectRef(iSub)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, ifaceRes);
      assertEquals(
          iBase,
          ((ClasspathResolver.ResolveResult.Found) ifaceRes).executable().getParameterTypes()[0]);

      // Phase 1 JLS specificity catches ambiguity against Comparable<?> / Serializable in javac.
      ClasspathResolver.ResolveResult p1Res =
          closedResolver.resolveMethod(
              api,
              "phase1Amb",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Ambiguous.class, p1Res);
    } finally {
      closedResolver.close();
    }
    assertThrows(
        IllegalStateException.class, () -> closedResolver.resolveClass("java.lang.String"));
  }

  @Test
  void substitutesGenericSupertypeParamsChecksMultiBoundMethodsAndCatchesMissingOuterDeps(
      @TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("gen-cp"));
    String boxSrc =
        """
        package com.acme.gen;
        public class Box<T> {
          private T val;
          public void set(T v) { this.val = v; }
          public T get() { return val; }
        }
        """;
    String strBoxSrc =
        """
        package com.acme.gen;
        public class StrBox extends Box<String> {}
        """;
    String multiBoundSrc =
        """
        package com.acme.gen;
        public class MultiBound {
          public static <U extends Number & Comparable<U>> String acceptVal(U val) {
            return String.valueOf(val);
          }
        }
        """;
    String missingOuterSrc =
        """
        package com.acme.missing;
        public class Outer {
          public static class Inner {
            public Inner() {}
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.acme.gen", "Box", boxSrc),
                new GeneratedJava("com.acme.gen", "StrBox", strBoxSrc),
                new GeneratedJava("com.acme.gen", "MultiBound", multiBoundSrc),
                new GeneratedJava("com.acme.missing", "Outer", missingOuterSrc)),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());
    // Delete Outer.class so Outer$Inner fails getEnclosingClass() with NoClassDefFoundError.
    Files.delete(cpDir.resolve("com/acme/missing/Outer.class"));

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(cpDir))) {
      Class<?> box = resolver.resolveClass("com.acme.gen.Box").orElseThrow();
      Class<?> strBox = resolver.resolveClass("com.acme.gen.StrBox").orElseThrow();
      Class<?> multi = resolver.resolveClass("com.acme.gen.MultiBound").orElseThrow();

      // StrBox extends Box<String>: set(INT_32) rejected, set(ALPHA) -> String, get() -> String.
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              strBox,
              "set",
              false,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32))));
      ClasspathResolver.ResolveResult strSet =
          resolver.resolveMethod(
              strBox,
              "set",
              false,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA)));
      ClasspathResolver.ResolveResult.Found strSetFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, strSet);
      assertEquals(String.class, strSetFound.resolvedParamTypes()[0]);

      ClasspathResolver.ResolveResult strGet =
          resolver.resolveMethod(strBox, "get", false, List.of());
      ClasspathResolver.ResolveResult.Found strGetFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, strGet);
      assertEquals(String.class, strGetFound.resolvedReturnType());

      // Raw Box retains erased Object.class.
      ClasspathResolver.ResolveResult rawGet = resolver.resolveMethod(box, "get", false, List.of());
      ClasspathResolver.ResolveResult.Found rawGetFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, rawGet);
      assertEquals(Object.class, rawGetFound.resolvedReturnType());

      // Multi-bound <U extends Number & Comparable<U>> accepts INT_32, rejects AtomicInteger/NULL.
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(
              multi,
              "acceptVal",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32))));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              multi,
              "acceptVal",
              true,
              List.of(
                  ClasspathResolver.CobolArg.objectRef(
                      java.util.concurrent.atomic.AtomicInteger.class))));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              multi,
              "acceptVal",
              true,
              List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL))));

      // Missing enclosing Outer.class turns into NotFound rather than throwing LinkageError.
      Class<?> inner = resolver.resolveClass("com.acme.missing.Outer$Inner").orElseThrow();
      ClasspathResolver.ResolveResult ctorRes = resolver.resolveConstructor(inner, List.of());
      ClasspathResolver.ResolveResult.NotFound nf =
          assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, ctorRes);
      assertTrue(nf.reason().contains("missing dependency"), nf.reason());
    }
  }

  @Test
  void resolvesTwoStepGenericBridgesErasedAmbiguityVarargsAndSelfReferentialBounds(
      @TempDir Path tempDir) throws Exception {
    Path cpDir = Files.createDirectories(tempDir.resolve("step2-cp"));
    String pkgBaseSrc =
        """
        package com.acme.step2;
        class PkgBase {
          public String accept(Object x) { return "pkg:" + x; }
          private void unused(UnusedSignature value) {}
        }
        class UnusedSignature {}
        """;
    String pubSubSrc =
        """
        package com.acme.step2;
        public class PubSub extends PkgBase {
          public static class OwnOverload extends PkgBase {
            public String accept(String s) { return s; }
          }
        }
        """;
    String apiSrc =
        """
        package com.acme.step2;
        public class Step2Api {
          public static class Overloaded extends PubSub {
            public String accept(String s) { return s; }
          }
          public static class Dual<T> {
            public String pick(T a, String b) { return "TS"; }
            public String pick(String a, T b) { return "ST"; }
          }
          public static class CharSeqDual extends Dual<CharSequence> {}
          public static <U extends CharSequence & Comparable<U>> U firstMulti(U... xs) {
            return xs[0];
          }
          public static <T extends Number & Comparable<T>> int countMulti(T first, T... rest) {
            return first.intValue() + rest.length;
          }
          public static <T extends CharSequence & java.io.Serializable> int takeMulti(
              T first, T... rest) {
            return first.length() + rest.length;
          }
          public static <T extends CharSequence & java.io.Serializable> int unrelatedMulti(
              String prefix, T... rest) {
            return prefix.length() + rest.length;
          }
          public static <T extends CharSequence & java.io.Serializable> int sizeMulti(T... rest) {
            return 42 + rest.length;
          }
          public static <T extends Number & Comparable<T>, U extends T> int countDependent(
              U first, T... rest) {
            return first.intValue() + rest.length;
          }
          public static <T extends Comparable<T>> T pickMax(T a, T b) {
            return a.compareTo(b) >= 0 ? a : b;
          }
          public static <T extends java.util.List<? extends Number>> int size(T x) {
            return x.size();
          }
          public static class Numbers extends java.util.ArrayList<Integer> {}
          public static <T> T pairSame(T a, T b) {
            return a;
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("com.acme.step2", "PkgBase", pkgBaseSrc),
                new GeneratedJava("com.acme.step2", "PubSub", pubSubSrc),
                new GeneratedJava("com.acme.step2", "Step2Api", apiSrc)),
            cpDir,
            List.of());
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());
    Files.delete(cpDir.resolve("com/acme/step2/UnusedSignature.class"));

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(cpDir))) {
      ClasspathResolver.CobolArg alphaArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      ClasspathResolver.CobolArg intArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      ClasspathResolver.CobolArg nullArg =
          ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);

      // 1. Inherited superclass parameter bridge filtered (MappedByteBuffer.compareTo(Object)),
      //    while ByteBuffer.compareTo(ByteBuffer) resolves cleanly.
      Class<?> mbbCls = resolver.resolveClass("java.nio.MappedByteBuffer").orElseThrow();
      Class<?> bbCls = resolver.resolveClass("java.nio.ByteBuffer").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(mbbCls, "compareTo", false, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              mbbCls,
              "compareTo",
              false,
              List.of(ClasspathResolver.CobolArg.objectRef(Object.class))));
      ClasspathResolver.ResolveResult mbbOk =
          resolver.resolveMethod(
              mbbCls, "compareTo", false, List.of(ClasspathResolver.CobolArg.objectRef(bbCls)));
      ClasspathResolver.ResolveResult.Found mbbFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, mbbOk);
      assertEquals(bbCls, mbbFound.resolvedParamTypes()[0]);

      // 2. Visibility bridge preserved (PubSub.accept(Object)).
      Class<?> pubSub = resolver.resolveClass("com.acme.step2.PubSub").orElseThrow();
      assertTrue(pubSub.getMethod("accept", Object.class).isBridge());
      ClasspathResolver.ResolveResult acceptRes =
          resolver.resolveMethod(pubSub, "accept", false, List.of(alphaArg));
      ClasspathResolver.ResolveResult.Found acceptFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, acceptRes);
      assertEquals(Object.class, acceptFound.resolvedParamTypes()[0]);
      Class<?> ownOverload =
          resolver.resolveClass("com.acme.step2.PubSub.OwnOverload").orElseThrow();
      Method visibilityBridge = ownOverload.getMethod("accept", Object.class);
      assertTrue(visibilityBridge.isBridge());
      assertEquals(ownOverload, visibilityBridge.getDeclaringClass());
      var broadAccept =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(
                  ownOverload,
                  "accept",
                  false,
                  List.of(ClasspathResolver.CobolArg.objectRef(Object.class))));
      assertEquals(visibilityBridge, broadAccept.executable());
      var narrowAccept =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(ownOverload, "accept", false, List.of(alphaArg)));
      assertEquals(ownOverload.getMethod("accept", String.class), narrowAccept.executable());
      // A subclass overload does not make the inherited accept(Object) a generic bridge.
      Class<?> overloaded =
          resolver.resolveClass("com.acme.step2.Step2Api.Overloaded").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(
              overloaded,
              "accept",
              false,
              List.of(ClasspathResolver.CobolArg.objectRef(Integer.class))));

      // 3. Erased-overload ambiguity detected after Step 2 substitution
      //    (CharSeqDual.pick("hi", "lo")).
      Class<?> charSeqDual =
          resolver.resolveClass("com.acme.step2.Step2Api.CharSeqDual").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(charSeqDual, "pick", false, List.of(alphaArg, alphaArg)));

      // 4. Multi-bound <U extends CharSequence & Comparable<U>> U... rejects 0 args & single NULL,
      //    accepts non-empty args with directVarArgs = true, and accepts an empty tail when fixed
      //    non-null arguments establish the type variable within its bounds.
      Class<?> api = resolver.resolveClass("com.acme.step2.Step2Api").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "firstMulti", true, List.of()));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "firstMulti", true, List.of(nullArg)));
      ClasspathResolver.ResolveResult multiOk =
          resolver.resolveMethod(api, "firstMulti", true, List.of(alphaArg, alphaArg));
      ClasspathResolver.ResolveResult.Found multiFound =
          assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, multiOk);
      assertTrue(multiFound.usedVarArgs());
      assertTrue(multiFound.directVarArgs());

      var countFound =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "countMulti", true, List.of(intArg)));
      assertTrue(countFound.usedVarArgs());
      assertTrue(countFound.directVarArgs());
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "countMulti", true, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "countMulti", true, List.of(intArg, nullArg)));

      var takeFound =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "takeMulti", true, List.of(alphaArg)));
      assertTrue(takeFound.usedVarArgs());
      assertTrue(takeFound.directVarArgs());
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "takeMulti", true, List.of(intArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "takeMulti", true, List.of(nullArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "takeMulti", true, List.of(alphaArg, nullArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "unrelatedMulti", true, List.of(alphaArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "sizeMulti", true, List.of()));

      var depCountFound =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "countDependent", true, List.of(intArg)));
      assertTrue(depCountFound.usedVarArgs());
      assertTrue(depCountFound.directVarArgs());
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              api,
              "countDependent",
              true,
              List.of(ClasspathResolver.CobolArg.objectRef(Number.class))));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "countDependent", true, List.of(nullArg)));

      // 5. Repeated <T> unification & self-referential <T extends Comparable<T>> checks.
      ClasspathResolver.CobolArg strObjArg = ClasspathResolver.CobolArg.objectRef(String.class);
      ClasspathResolver.CobolArg intObjArg = ClasspathResolver.CobolArg.objectRef(Integer.class);
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(api, "pickMax", true, List.of(strObjArg, strObjArg)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "pickMax", true, List.of(strObjArg, intObjArg)));
      // The inferred T can be Date or ChronoLocalDate, even for identical argument types.
      for (Class<?> type :
          List.of(java.sql.Timestamp.class, java.time.LocalDate.class, java.util.Date.class)) {
        var arg = ClasspathResolver.CobolArg.objectRef(type);
        assertInstanceOf(
            ClasspathResolver.ResolveResult.Found.class,
            resolver.resolveMethod(api, "pickMax", true, List.of(arg, arg)));
      }
      Class<?> numbers = resolver.resolveClass("com.acme.step2.Step2Api.Numbers").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(
              api,
              "size",
              true,
              List.of(ClasspathResolver.CobolArg.objectRef(java.util.ArrayList.class))));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(
              api, "size", true, List.of(ClasspathResolver.CobolArg.objectRef(numbers))));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          resolver.resolveMethod(api, "pairSame", true, List.of(alphaArg, intArg)));
    }
  }

  @Test
  void resolvesGenericVisibilityBridgeUsingItsInheritedDeclaration(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bridge;
        class Hidden<T> {
          public int apply(T value) { return 1; }
        }
        public class Bridge extends Hidden<String> {
          public static class WithOverload extends Hidden<String> {
            public int apply(CharSequence value) { return 2; }
          }
          public static class WithOverride extends Hidden<String> {
            @Override
            public int apply(String value) { return 3; }
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(new GeneratedJava("com.acme.bridge", "Bridge", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      var integer = ClasspathResolver.CobolArg.objectRef(Integer.class);
      for (String name : List.of("Bridge", "Bridge.WithOverload", "Bridge.WithOverride")) {
        Class<?> type = resolver.resolveClass("com.acme.bridge." + name).orElseThrow();
        Method bridge = type.getMethod("apply", Object.class);
        assertTrue(bridge.isBridge());
        var found =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(type, "apply", false, List.of(alpha)));
        assertEquals(String.class, found.resolvedParamTypes()[0]);
        assertEquals(
            name.endsWith("WithOverride") ? type.getMethod("apply", String.class) : bridge,
            found.executable());
        assertInstanceOf(
            ClasspathResolver.ResolveResult.NotFound.class,
            resolver.resolveMethod(type, "apply", false, List.of(integer)));
      }
    }
  }

  @Test
  void checksGenericBoundsAgainstEmittedTypesDuringOverloadRechecks(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        public class Overloads {
          public static String pick(Object a, Object b) { return "fixed"; }
          public static <T extends Comparable<T>> int pick(T a, T b) { return 1; }
          public static String spread(Object... xs) { return "varargs"; }
          public static <T extends Comparable<T>> int spread(T... xs) { return 2; }
          public static String mixed(Object... xs) { return "varargs"; }
          public static <T extends Comparable<T>> int mixed(T a, T b) { return 3; }
          public static String[] javacPicks(String s, Integer n) {
            return new String[] { pick(s, n), spread(s, n), mixed(s, n) };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "Overloads", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.Overloads").orElseThrow();
      var str = ClasspathResolver.CobolArg.objectRef(String.class);
      var integer = ClasspathResolver.CobolArg.objectRef(Integer.class);
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      var number = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);

      var fixed =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "pick", true, List.of(str, integer)));
      assertEquals(api.getMethod("pick", Object.class, Object.class), fixed.executable());
      for (String name : List.of("spread", "mixed")) {
        var varargs =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(api, name, true, List.of(alpha, number)));
        assertEquals(api.getMethod(name, Object[].class), varargs.executable());
        assertTrue(varargs.directVarArgs());
      }

      // ALPHA cannot score against Comparable, but two emitted Strings satisfy the bound.
      for (String name : List.of("pick", "mixed")) {
        var shadowed =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, name, true, List.of(alpha, alpha)));
        assertTrue(shadowed.reason().contains("shadowed in Java"), shadowed.reason());
      }
      var raw = ClasspathResolver.CobolArg.objectRef(Comparable.class);
      var uncheckedShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(api, "pick", true, List.of(raw, raw)));
      assertTrue(uncheckedShadow.reason().contains("shadowed in Java"), uncheckedShadow.reason());
    }
  }

  @Test
  void rejectsUncheckedShadowFromRawBoundSubtypeButKeepsTypedFallback(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.LinkedList;
        import java.util.List;
        public class RawBounds {
          public interface Marker {}
          public static class RawSubclass extends ArrayList {}
          public static class Strings extends ArrayList<String> {}
          public static class A extends ArrayList<Integer> implements Marker {}
          public static class B extends LinkedList<Integer> implements Marker {}
          public static class NonMarker extends LinkedList<Integer> {}
          public static <T extends List<? extends Number>> int only(T value) { return 1; }
          public static <T extends List<? extends Number>> int pick(T value) { return 1; }
          public static String pick(Object value) { return "fallback"; }
          public static <T extends List<? extends Number>> int spread(T... values) { return 1; }
          public static String spread(Object... values) { return "fallback"; }
          public static <T extends List<? extends Number>> long wide(T a, T b) { return 7L; }
          public static int wide(Object a, Object b) { return 42; }
          public static <T extends List<? extends Number> & Marker> long intersect(T a, T b) {
            return 7L;
          }
          public static int intersect(Object a, Object b) { return 42; }
          public static <T extends List<? extends Number> & Marker> long intersectShadow(
              T a, T b, Comparable<?> tag) { return 7L; }
          public static int intersectShadow(Object a, Object b, Object tag) { return 42; }
          public static <T extends List<? extends Number>> long mixed(T a, T b) { return 7L; }
          public static int mixed(Object... values) { return 42; }
          public static int javacPicksRaw(ArrayList value) { return pick(value); }
          public static int javacSpreadsRaw(ArrayList value) { return spread(value, value); }
          public static String javacPicksTyped(Strings value) { return pick(value); }
          public static Long javacPicksIntersection(A a, B b) { return intersect(a, b); }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "RawBounds", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.RawBounds").orElseThrow();
      var raw = ClasspathResolver.CobolArg.objectRef(java.util.ArrayList.class);
      var rawSubclass =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.RawBounds.RawSubclass").orElseThrow());
      var strings =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.RawBounds.Strings").orElseThrow());
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "only", true, List.of(raw)));
      for (var arg : List.of(raw, rawSubclass)) {
        var shadow =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, "pick", true, List.of(arg)));
        assertTrue(shadow.reason().contains("shadowed in Java"), shadow.reason());
      }
      var varargsShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(api, "spread", true, List.of(raw, raw)));
      assertTrue(varargsShadow.reason().contains("shadowed in Java"), varargsShadow.reason());
      var fallback =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "pick", true, List.of(strings)));
      assertEquals(api.getMethod("pick", Object.class), fallback.executable());

      var a =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.RawBounds.A").orElseThrow());
      var b =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.RawBounds.B").orElseThrow());
      for (String name : List.of("wide", "intersect")) {
        var wide =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(api, name, true, List.of(a, b)));
        assertEquals(api.getMethod(name, List.class, List.class), wide.executable());
        assertEquals(long.class, wide.resolvedReturnType());
      }
      var nonMarker =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.RawBounds.NonMarker").orElseThrow());
      var intersectionFallback =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "intersect", true, List.of(a, nonMarker)));
      assertEquals(int.class, intersectionFallback.resolvedReturnType());
      // ALPHA cannot score against Comparable<?>, but the emitted String is applicable.
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      var intersectionShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(api, "intersectShadow", true, List.of(a, b, alpha)));
      assertTrue(
          intersectionShadow.reason().contains("shadowed in Java"), intersectionShadow.reason());
      var spread =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "spread", true, List.of(a, b)));
      assertEquals(api.getMethod("spread", List[].class), spread.executable());
      assertTrue(spread.directVarArgs());

      var rawLinked = ClasspathResolver.CobolArg.objectRef(java.util.LinkedList.class);
      for (String name : List.of("wide", "spread", "mixed")) {
        var shadow =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, name, true, List.of(raw, rawLinked)));
        assertTrue(shadow.reason().contains("shadowed in Java"), shadow.reason());
        var typedFallback =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(api, name, true, List.of(a, strings)));
        assertEquals(
            name.equals("wide")
                ? api.getMethod(name, Object.class, Object.class)
                : api.getMethod(name, Object[].class),
            typedFallback.executable());
      }
    }
  }

  @Test
  void checksConcreteGenericProjectionsBeforeScoringAndDuringRechecks(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.LinkedList;
        import java.util.List;
        public class Projections {
          public static class Ints extends ArrayList<Integer> {}
          public static class OtherInts extends LinkedList<Integer> {}
          public static class Strings extends LinkedList<String> {}
          public static int direct(List<String> a, List<String> b) { return 1; }
          public static String direct(Object a, Object b) { return "fallback"; }
          public static <E, T extends List<E>> int pair(T a, T b) { return 2; }
          public static String pair(Object a, Object b) { return "fallback"; }
          public static <E, T extends List<E>> int only(T a, T b) { return 3; }
          public static <E, T extends List<E>> int spread(T... values) { return 4; }
          public static String spread(Object... values) { return "fallback"; }
          public static String[] javacPicks(Ints a, Strings b) {
            return new String[] { direct(a, b), pair(a, b), spread(a, b) };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "Projections", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.Projections").orElseThrow();
      var ints =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Projections.Ints").orElseThrow());
      var otherInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Projections.OtherInts").orElseThrow());
      var strings =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Projections.Strings").orElseThrow());
      for (String name : List.of("direct", "pair", "spread")) {
        var fallback =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(api, name, true, List.of(ints, strings)));
        assertEquals(String.class, fallback.resolvedReturnType(), name);
        assertEquals(
            name.equals("spread")
                ? api.getMethod(name, Object[].class)
                : api.getMethod(name, Object.class, Object.class),
            fallback.executable());
      }
      assertInstanceOf(
          ClasspathResolver.ResolveResult.NotFound.class,
          resolver.resolveMethod(api, "only", true, List.of(ints, strings)));

      for (var arg :
          List.of(strings, ClasspathResolver.CobolArg.objectRef(java.util.ArrayList.class))) {
        var direct =
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(api, "direct", true, List.of(arg, strings)));
        assertEquals(api.getMethod("direct", List.class, List.class), direct.executable());
      }
      var pair =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(api, "pair", true, List.of(ints, otherInts)));
      assertEquals(api.getMethod("pair", List.class, List.class), pair.executable());
    }
  }

  @Test
  void checksGenericArrayComponentsAndWildcardProjections(@TempDir Path tempDir) throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.LinkedList;
        import java.util.List;
        public class Wildcards {
          public static class Ints extends ArrayList<Integer> {}
          public static class Numbers extends ArrayList<Number> {}
          public static class Strings extends LinkedList<String> {}
          public static class StringArrays extends ArrayList<String[]> {}
          public static class IntArrays extends ArrayList<Integer[]> {}
          public static class NumArrays extends ArrayList<Number[]> {}
          public static class PrimIntArrays extends ArrayList<int[]> {}
          public static class ListIntArrays extends ArrayList<List<Integer>[]> {}
          public static class ArrayListIntArrays extends ArrayList<ArrayList<Integer>[]> {}
          public static class ListStrArrays extends ArrayList<List<String>[]> {}
          public static class NestedInts extends ArrayList<List<Integer>> {}
          public static class NestedListStrings extends ArrayList<List<String>> {}
          public static class NestedStrings extends ArrayList<ArrayList<String>> {}
          public static class NumNested extends ArrayList<List<? extends Number>> {}
          public static class WildInt extends ArrayList<List<? extends Integer>> {}
          public static class WildBase<T> extends ArrayList<List<? extends T>> {}
          public static class WildInts extends WildBase<Integer> {}
          public static class WildStrs extends WildBase<String> {}
          public static <E> int arrays(List<E[]> a, List<E> b) { return 7; }
          public static <E> int forward(List<? extends E> a, List<E> b) { return 7; }
          public static String forward(Object a, Object b) { return "abc"; }
          public static <E> int reverse(List<E> b, List<? extends E> a) { return 7; }
          public static String reverse(Object b, Object a) { return "abc"; }
          public static <E> int lower(List<? super E> a, List<E> b) { return 7; }
          public static String lower(Object a, Object b) { return "abc"; }
          public static <E> int withDirect(List<? extends E> a, E b) { return 7; }
          public static int nested(List<? extends List<String>> a) { return 7; }
          public static String nested(Object a) { return "abc"; }
          public static int nestedLower(List<? super ArrayList<String>> a) { return 7; }
          public static String nestedLower(Object a) { return "abc"; }
          public static <E> int nestedVariable(List<? super ArrayList<E>> a, List<E> b) { return 7; }
          public static String nestedVariable(Object a, Object b) { return "abc"; }
          public static <E> int lowerOnly(List<? super List<E>> a) { return 7; }
          public static <E, T extends List<? super List<E>>> int lowerRawBound(T a) { return 7; }
          public static <E extends Number> int lowerBound(List<? super List<E>> a) { return 7; }
          public static String lowerBound(Object a) { return "abc"; }
          public static <E> int lowerDirect(List<? super List<E>> a, E b) { return 7; }
          public static String lowerDirect(Object a, Object b) { return "abc"; }
          public static <E> int share(List<? extends List<E>> a, List<? extends List<E>> b) {
            return 7;
          }
          public static String share(Object a, Object b) { return "abc"; }
          public static <E> int shareWild(List<? extends E> a, List<? extends List<E>> b) {
            return 7;
          }
          public static String shareWild(Object a, Object b) { return "abc"; }
          public static <E> int shareDirect(List<? extends List<E>> a, E b) { return 7; }
          public static String shareDirect(Object a, Object b) { return "abc"; }
          public static <E extends Number> int shareBound(List<? extends List<E>> a) { return 7; }
          public static String shareBound(Object a) { return "abc"; }
          public static int fixed(List<? extends List<Integer>[]> a) { return 7; }
          public static String fixed(Object a) { return "abc"; }
          public static <E> int arr(List<? extends E[]> a, List<E> b) { return 7; }
          public static String arr(Object a, Object b) { return "abc"; }
          public static <E> int arrSuper(List<? super E[]> a, List<E> b) { return 7; }
          public static String arrSuper(Object a, Object b) { return "abc"; }
          public static <E extends Number> int num(List<? extends E> a) { return 7; }
          public static String num(Object a) { return "abc"; }
          public static <E> int plain(List<? super E> a, E b) { return 7; }
          public static String plain(Object a, Object b) { return "abc"; }
          public static <E> int plainWide(List<? super E> a, E b, E c) { return 7; }
          public static String plainWide(Object a, Object b, Object c) { return "abc"; }
          public static <E extends Number> int arrNum(List<? extends E[]> a) { return 7; }
          public static String arrNum(Object a) { return "abc"; }
          public static <E> int arrPlain(List<? super E[]> a, E b) { return 7; }
          public static String arrPlain(Object a, Object b) { return "abc"; }
          public static <E extends Number> int lowerNum(List<? super E> a) { return 7; }
          public static String lowerNum(Object a) { return "abc"; }
          public static <E> int wild(List<? extends List<? extends E>> a, List<E> b) { return 7; }
          public static String wild(Object a, Object b) { return "abc"; }
          public static <E> int lowerOrder(List<? super List<E>> a, List<? extends List<E>> b) {
            return 7;
          }
          public static String lowerOrder(Object a, Object b) { return "abc"; }
          public static <E> int lowerReverse(List<? extends List<E>> b, List<? super List<E>> a) {
            return 7;
          }
          public static String lowerReverse(Object b, Object a) { return "abc"; }
          public static <E> int wildExact(List<List<? extends E>> a, List<E> b) { return 7; }
          public static String wildExact(Object a, Object b) { return "abc"; }
          public static int wildExactFixed(List<List<? extends Integer>> a) { return 7; }
          public static String wildExactFixed(Object a) { return "abc"; }
          public static int[] javacPicksTyped(
              StringArrays a,
              Strings b,
              NestedStrings c,
              Ints d,
              NestedInts e,
              Integer n,
              Double dbl,
              Numbers nums,
              IntArrays intArr,
              NumArrays numArr,
              ListIntArrays listIntArr,
              ArrayListIntArrays arrListIntArr,
              NumNested numNested,
              WildInt wildInt,
              WildInts wildInts) {
            return new int[] {
              arrays(a, b),
              forward(b, b),
              reverse(b, b),
              lower(b, b),
              withDirect(d, "s"),
              nested(c),
              nestedLower(c),
              nestedVariable(c, b),
              lowerOnly(e),
              lowerOnly(numNested),
              lowerBound(e),
              lowerBound(numNested),
              lowerDirect(e, n),
              lowerDirect(numNested, n),
              share(e, e),
              shareWild(d, e),
              shareDirect(e, n),
              shareBound(e),
              fixed(listIntArr),
              fixed(arrListIntArr),
              arr(a, b),
              arr(intArr, nums),
              arrSuper(numArr, d),
              num(d),
              plain(nums, n),
              plainWide(nums, n, dbl),
              arrNum(intArr),
              arrPlain(numArr, n),
              lowerNum(d),
              wild(wildInts, d),
              wild(wildInt, d),
              lowerOrder(numNested, e),
              lowerReverse(e, numNested),
              wildExact(wildInt, d),
              wildExact(wildInts, d),
              wildExactFixed(wildInt)
            };
          }
          public static String[] javacPicksFallback(
              Ints a,
              Strings b,
              NestedInts c,
              NestedListStrings d,
              StringArrays strArr,
              IntArrays intArr,
              NumArrays numArr,
              PrimIntArrays primArr,
              ListStrArrays listStrArr,
              Numbers nums,
              Number numVal,
              Integer n,
              Double dbl,
              NumNested numNested,
              WildStrs wildStrs) {
            return new String[] {
              forward(a, b),
              reverse(b, a),
              lower(a, b),
              nested(c),
              nestedLower(c),
              nestedVariable(c, b),
              lowerBound(d),
              lowerBound(wildStrs),
              lowerDirect(c, "s"),
              lowerDirect(numNested, "s"),
              share(c, d),
              share(d, c),
              shareWild(b, c),
              shareDirect(c, "s"),
              shareBound(d),
              fixed(listStrArr),
              arr(strArr, a),
              arr(numArr, a),
              arr(primArr, a),
              arrSuper(intArr, nums),
              arrSuper(primArr, a),
              num(b),
              plain(a, b),
              plain(a, numVal),
              plainWide(a, n, dbl),
              arrNum(strArr),
              arrPlain(intArr, "s"),
              lowerNum(b),
              wild(wildStrs, a),
              lowerOrder(numNested, d),
              lowerReverse(d, numNested),
              wildExact(numNested, a),
              wildExact(c, a),
              wildExact(wildStrs, a),
              wildExactFixed(numNested)
            };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "Wildcards", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.Wildcards").orElseThrow();
      var ints =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.Ints").orElseThrow());
      var numbers =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.Numbers").orElseThrow());
      var strings =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.Strings").orElseThrow());
      var arrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.StringArrays").orElseThrow());
      var intArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.IntArrays").orElseThrow());
      var numArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.NumArrays").orElseThrow());
      var primArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.PrimIntArrays").orElseThrow());
      var listIntArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.ListIntArrays").orElseThrow());
      var arrListIntArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.ArrayListIntArrays").orElseThrow());
      var listStrArrays =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.ListStrArrays").orElseThrow());
      var nestedInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.NestedInts").orElseThrow());
      var nestedListStrings =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.NestedListStrings").orElseThrow());
      var nestedStrings =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.NestedStrings").orElseThrow());
      var numNested =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.NumNested").orElseThrow());
      var wildInt =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.WildInt").orElseThrow());
      var wildInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.WildInts").orElseThrow());
      var wildStrs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Wildcards.WildStrs").orElseThrow());
      var intObj = ClasspathResolver.CobolArg.objectRef(Integer.class);
      var dblObj = ClasspathResolver.CobolArg.objectRef(Double.class);
      var numObj = ClasspathResolver.CobolArg.objectRef(Number.class);
      var strObj = ClasspathResolver.CobolArg.objectRef(String.class);
      var rawList = ClasspathResolver.CobolArg.objectRef(java.util.ArrayList.class);
      assertAll(
          "generic applicability",
          () -> {
            var arrayOverload =
                assertInstanceOf(
                    ClasspathResolver.ResolveResult.Found.class,
                    resolver.resolveMethod(api, "arrays", true, List.of(arrays, strings)));
            assertEquals(
                api.getMethod("arrays", List.class, List.class), arrayOverload.executable());
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, "arrays", true, List.of(arrays, ints)));
          },
          () -> {
            for (String name : List.of("forward", "reverse", "lower")) {
              var mismatch =
                  name.equals("reverse") ? List.of(strings, ints) : List.of(ints, strings);
              var fallback =
                  assertInstanceOf(
                      ClasspathResolver.ResolveResult.Found.class,
                      resolver.resolveMethod(api, name, true, mismatch));
              assertEquals(api.getMethod(name, Object.class, Object.class), fallback.executable());
              var typed =
                  assertInstanceOf(
                      ClasspathResolver.ResolveResult.Found.class,
                      resolver.resolveMethod(api, name, true, List.of(strings, strings)));
              assertEquals(api.getMethod(name, List.class, List.class), typed.executable());
            }
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(
                    api,
                    "withDirect",
                    true,
                    List.of(ints, ClasspathResolver.CobolArg.objectRef(String.class))));
          },
          () -> {
            for (String name : List.of("nested", "nestedLower")) {
              var fallback =
                  assertInstanceOf(
                      ClasspathResolver.ResolveResult.Found.class,
                      resolver.resolveMethod(api, name, true, List.of(nestedInts)));
              assertEquals(api.getMethod(name, Object.class), fallback.executable());
              var typed =
                  assertInstanceOf(
                      ClasspathResolver.ResolveResult.Found.class,
                      resolver.resolveMethod(api, name, true, List.of(nestedStrings)));
              assertEquals(api.getMethod(name, List.class), typed.executable());
            }
            var fallback =
                assertInstanceOf(
                    ClasspathResolver.ResolveResult.Found.class,
                    resolver.resolveMethod(
                        api, "nestedVariable", true, List.of(nestedInts, strings)));
            assertEquals(
                api.getMethod("nestedVariable", Object.class, Object.class), fallback.executable());
            var typed =
                assertInstanceOf(
                    ClasspathResolver.ResolveResult.Found.class,
                    resolver.resolveMethod(
                        api, "nestedVariable", true, List.of(nestedStrings, strings)));
            assertEquals(
                api.getMethod("nestedVariable", List.class, List.class), typed.executable());
          },
          () -> {
            assertStaticMethod(resolver, api, "lowerOnly", List.of(nestedInts), List.class);
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, "lowerOnly", true, List.of(nestedStrings)));
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(api, "lowerRawBound", true, List.of(rawList)));
            assertStaticMethod(resolver, api, "lowerBound", List.of(nestedInts), List.class);
            assertStaticMethod(
                resolver, api, "lowerBound", List.of(nestedListStrings), Object.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerDirect",
                List.of(nestedInts, intObj),
                List.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerDirect",
                List.of(nestedInts, strObj),
                Object.class,
                Object.class);
          },
          () -> {
            assertStaticMethod(
                resolver, api, "share", List.of(nestedInts, nestedInts), List.class, List.class);
            for (var mismatch :
                List.of(
                    List.of(nestedInts, nestedListStrings),
                    List.of(nestedListStrings, nestedInts))) {
              assertStaticMethod(resolver, api, "share", mismatch, Object.class, Object.class);
            }
            assertStaticMethod(
                resolver, api, "shareWild", List.of(ints, nestedInts), List.class, List.class);
            assertStaticMethod(
                resolver,
                api,
                "shareWild",
                List.of(strings, nestedInts),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "shareDirect",
                List.of(nestedInts, intObj),
                List.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "shareDirect",
                List.of(nestedInts, strObj),
                Object.class,
                Object.class);
            assertStaticMethod(resolver, api, "shareBound", List.of(nestedInts), List.class);
            assertStaticMethod(
                resolver, api, "shareBound", List.of(nestedListStrings), Object.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "fixed", List.of(listIntArrays), List.class);
            assertStaticMethod(resolver, api, "fixed", List.of(arrListIntArrays), List.class);
            assertStaticMethod(resolver, api, "fixed", List.of(listStrArrays), Object.class);
            assertStaticMethod(
                resolver, api, "arr", List.of(arrays, strings), List.class, List.class);
            assertStaticMethod(
                resolver, api, "arr", List.of(intArrays, numbers), List.class, List.class);
            assertStaticMethod(
                resolver, api, "arr", List.of(arrays, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "arr", List.of(numArrays, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "arr", List.of(primArrays, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "arrSuper", List.of(numArrays, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "arrSuper", List.of(intArrays, numbers), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "arrSuper", List.of(primArrays, ints), Object.class, Object.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "num", List.of(ints), List.class);
            assertStaticMethod(resolver, api, "num", List.of(strings), Object.class);
            assertStaticMethod(
                resolver, api, "plain", List.of(numbers, intObj), List.class, Object.class);
            assertStaticMethod(
                resolver, api, "plain", List.of(ints, strings), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "plain", List.of(ints, numObj), Object.class, Object.class);
            assertStaticMethod(
                resolver,
                api,
                "plainWide",
                List.of(numbers, intObj, dblObj),
                List.class,
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "plainWide",
                List.of(ints, intObj, dblObj),
                Object.class,
                Object.class,
                Object.class);
            assertStaticMethod(resolver, api, "arrNum", List.of(intArrays), List.class);
            assertStaticMethod(resolver, api, "arrNum", List.of(arrays), Object.class);
            assertStaticMethod(
                resolver, api, "arrPlain", List.of(numArrays, intObj), List.class, Object.class);
            assertStaticMethod(
                resolver, api, "arrPlain", List.of(intArrays, strObj), Object.class, Object.class);
            assertStaticMethod(resolver, api, "lowerNum", List.of(ints), List.class);
            assertStaticMethod(resolver, api, "lowerNum", List.of(strings), Object.class);
          },
          () -> {
            assertStaticMethod(
                resolver, api, "wild", List.of(wildInts, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "wild", List.of(wildInt, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "wild", List.of(wildStrs, ints), Object.class, Object.class);
            assertStaticMethod(resolver, api, "lowerOnly", List.of(numNested), List.class);
            assertStaticMethod(resolver, api, "lowerBound", List.of(numNested), List.class);
            assertStaticMethod(resolver, api, "lowerBound", List.of(wildStrs), Object.class);
            assertStaticMethod(
                resolver, api, "lowerDirect", List.of(numNested, intObj), List.class, Object.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerDirect",
                List.of(numNested, strObj),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerOrder",
                List.of(numNested, nestedInts),
                List.class,
                List.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerReverse",
                List.of(nestedInts, numNested),
                List.class,
                List.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerOrder",
                List.of(numNested, nestedListStrings),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "lowerReverse",
                List.of(nestedListStrings, numNested),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver, api, "wildExact", List.of(wildInt, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "wildExact", List.of(wildInts, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "wildExact", List.of(numNested, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "wildExact", List.of(nestedInts, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "wildExact", List.of(wildStrs, ints), Object.class, Object.class);
            assertStaticMethod(resolver, api, "wildExactFixed", List.of(wildInt), List.class);
            assertStaticMethod(resolver, api, "wildExactFixed", List.of(numNested), Object.class);
          });
    }
  }

  @Test
  void checksSelfReferentialBoundsForConcreteProjections(@TempDir Path tempDir) throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.List;
        public class SelfBounds {
          public interface Marker {}
          public static class Ints extends ArrayList<Integer> {}
          public static class Base implements Comparable<Base> {
            public int compareTo(Base o) { return 0; }
          }
          public static class Sub extends Base implements Marker {}
          public static class Subs extends ArrayList<Sub> {}
          public static class MarkedGood implements Marker, Comparable<MarkedGood> {
            public int compareTo(MarkedGood o) { return 0; }
          }
          public static class MarkedGoods extends ArrayList<MarkedGood> {}
          public static class Bad implements Comparable<String> {
            public int compareTo(String o) { return 0; }
          }
          public static class Bads extends ArrayList<Bad> {}
          public static class GoodGen<T> implements Comparable<GoodGen<T>> {
            public int compareTo(GoodGen<T> o) { return 0; }
          }
          public static class GoodGens extends ArrayList<GoodGen<Integer>> {}
          public static class GoodGenSub extends GoodGen<Integer> {}
          public static class GoodGenSubs extends ArrayList<GoodGenSub> {}
          public static class BadGen<T> implements Comparable<BadGen<String>> {
            public int compareTo(BadGen<String> o) { return 0; }
          }
          public static class BadGens extends ArrayList<BadGen<Integer>> {}
          public static class BadGenStrs extends ArrayList<BadGen<String>> {}
          public static class BadGenSub extends BadGen<Integer> {}
          public static class BadGenSubs extends ArrayList<BadGenSub> {}
          @SuppressWarnings("rawtypes")
          public static class RawComp implements Comparable {
            public int compareTo(Object o) { return 0; }
          }
          public static class RawComps extends ArrayList<RawComp> {}

          public static <E extends Comparable<E>> int comp(List<? extends E> a) { return 7; }
          public static String comp(Object a) { return "abc"; }
          public static <E extends Comparable<E>> int compgen(List<E> a) { return 7; }
          public static String compgen(Object a) { return "abc"; }
          public static <E extends Comparable<? super E>> int compSuper(List<E> a) { return 7; }
          public static String compSuper(Object a) { return "abc"; }
          public static <E extends Marker & Comparable<E>> int compInter(List<? extends E> a) {
            return 7;
          }
          public static String compInter(Object a) { return "abc"; }
          public static <E extends Comparable<E>> int directComp(E a) { return 7; }
          public static String directComp(Object a) { return "abc"; }

          public static int[] javacPicksTyped(
              Ints ints,
              Subs subs,
              MarkedGoods markedGoods,
              GoodGens goodGens,
              GoodGenSub goodGenSub,
              GoodGenSubs goodGenSubs,
              BadGenStrs badGenStrs) {
            return new int[] {
              comp(ints),
              compgen(ints),
              comp(subs),
              compSuper(subs),
              compInter(markedGoods),
              comp(goodGens),
              compgen(goodGens),
              comp(goodGenSubs),
              directComp(goodGenSub),
              comp(badGenStrs),
              compgen(badGenStrs)
            };
          }

          public static String[] javacPicksFallback(
              Subs subs,
              Bads bads,
              GoodGenSubs goodGenSubs,
              BadGens badGens,
              BadGenSub badGenSub,
              BadGenSubs badGenSubs) {
            return new String[] {
              comp(bads),
              compgen(bads),
              compgen(subs),
              compInter(subs),
              compgen(goodGenSubs),
              comp(badGens),
              compgen(badGens),
              compSuper(badGens),
              comp(badGenSubs),
              directComp(badGenSub)
            };
          }

          @SuppressWarnings("unchecked")
          public static int[] javacPicksUnchecked(RawComps rawComps) {
            return new int[] {comp(rawComps), compgen(rawComps)};
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "SelfBounds", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.SelfBounds").orElseThrow();
      var ints =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.Ints").orElseThrow());
      var subs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.Subs").orElseThrow());
      var markedGoods =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.MarkedGoods").orElseThrow());
      var bads =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.Bads").orElseThrow());
      var goodGens =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.GoodGens").orElseThrow());
      var goodGenSub =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.GoodGenSub").orElseThrow());
      var goodGenSubs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.GoodGenSubs").orElseThrow());
      var badGens =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.BadGens").orElseThrow());
      var badGenStrs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.BadGenStrs").orElseThrow());
      var badGenSub =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.BadGenSub").orElseThrow());
      var badGenSubs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.BadGenSubs").orElseThrow());
      var rawComps =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.SelfBounds.RawComps").orElseThrow());

      assertAll(
          () -> {
            assertStaticMethod(resolver, api, "comp", List.of(ints), List.class);
            assertStaticMethod(resolver, api, "compgen", List.of(ints), List.class);
            assertStaticMethod(resolver, api, "comp", List.of(subs), List.class);
            assertStaticMethod(resolver, api, "compgen", List.of(subs), Object.class);
            assertStaticMethod(resolver, api, "compSuper", List.of(subs), List.class);
            assertStaticMethod(resolver, api, "compInter", List.of(markedGoods), List.class);
            assertStaticMethod(resolver, api, "compInter", List.of(subs), Object.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "comp", List.of(bads), Object.class);
            assertStaticMethod(resolver, api, "compgen", List.of(bads), Object.class);
            assertStaticMethod(resolver, api, "comp", List.of(goodGens), List.class);
            assertStaticMethod(resolver, api, "compgen", List.of(goodGens), List.class);
            assertStaticMethod(resolver, api, "comp", List.of(goodGenSubs), List.class);
            assertStaticMethod(resolver, api, "compgen", List.of(goodGenSubs), Object.class);
            assertStaticMethod(resolver, api, "directComp", List.of(goodGenSub), Comparable.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "comp", List.of(badGens), Object.class);
            assertStaticMethod(resolver, api, "compgen", List.of(badGens), Object.class);
            assertStaticMethod(resolver, api, "compSuper", List.of(badGens), Object.class);
            assertStaticMethod(resolver, api, "comp", List.of(badGenStrs), List.class);
            assertStaticMethod(resolver, api, "compgen", List.of(badGenStrs), List.class);
            assertStaticMethod(resolver, api, "comp", List.of(badGenSubs), Object.class);
            assertStaticMethod(resolver, api, "directComp", List.of(badGenSub), Object.class);
          },
          () -> {
            var compShadow =
                assertInstanceOf(
                    ClasspathResolver.ResolveResult.NotFound.class,
                    resolver.resolveMethod(api, "comp", true, List.of(rawComps)));
            assertTrue(compShadow.reason().contains("shadowed in Java"), compShadow.reason());
            var compgenShadow =
                assertInstanceOf(
                    ClasspathResolver.ResolveResult.NotFound.class,
                    resolver.resolveMethod(api, "compgen", true, List.of(rawComps)));
            assertTrue(compgenShadow.reason().contains("shadowed in Java"), compgenShadow.reason());
          });
    }
  }

  @Test
  void reconcilesCrossArgumentWildcardSelfReferentialAndDependentBounds(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.Collections;
        import java.util.List;
        public class Reconcile {
          public static class Ints extends ArrayList<Integer> {}
          public static class Strs extends ArrayList<String> {}
          public static class Nums extends ArrayList<Number> {}
          public static class Objs extends ArrayList<Object> {}
          public static class Runnables extends ArrayList<Runnable> {}
          public static class CompInts extends ArrayList<Comparable<Integer>> {}
          public static class NestedInts extends ArrayList<List<Integer>> {}
          public static class NestedStrs extends ArrayList<List<String>> {}
          public static class IntWild extends ArrayList<List<? extends Integer>> {}
          public static class NumsLower extends ArrayList<List<? super Number>> {}
          public static class Wilds<T> extends ArrayList<List<? super T>> {}
          public static class SuperInts extends Wilds<Integer> {}
          public static class Good<T> implements Comparable<Good<T>> {
            public int compareTo(Good<T> o) { return 0; }
          }
          public static class First extends Good<Integer> {}
          public static class Second extends Good<String> {}
          public static class Firsts extends ArrayList<First> {}
          public static class Seconds extends ArrayList<Second> {}

          public static <E> int opposite(List<? extends E> a, List<? super E> b) { return 7; }
          public static String opposite(Object a, Object b) { return "abc"; }
          public static <E> int nestedSuper(List<? super List<E>> a, List<? super List<E>> b) {
            return 7;
          }
          public static String nestedSuper(Object a, Object b) { return "abc"; }
          public static <E> int twoSupers(List<? super E> a, List<? super E> b) { return 7; }
          public static String twoSupers(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfPair(
              List<? extends E> a, List<? extends E> b) {
            return 7;
          }
          public static String selfPair(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfMixed(List<? extends E> a, E b) {
            return 7;
          }
          public static String selfMixed(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfMixedRev(E a, List<? extends E> b) {
            return 7;
          }
          public static String selfMixedRev(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfUpper(
              List<? extends E> a, List<? super E> b) {
            return 7;
          }
          public static String selfUpper(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfUpperRev(
              List<? super E> a, List<? extends E> b) {
            return 7;
          }
          public static String selfUpperRev(Object a, Object b) { return "abc"; }
          public static <E, F extends E> int dep(List<E> a, List<F> b) { return 7; }
          public static String dep(Object a, Object b) { return "abc"; }
          public static <E, F extends E> int depRev(List<F> a, List<E> b) { return 7; }
          public static String depRev(Object a, Object b) { return "abc"; }
          public static <E, F extends E> int depWild(List<? super E> a, List<? extends F> b) {
            return 7;
          }
          public static String depWild(Object a, Object b) { return "abc"; }
          public static <E, F extends E> int depWildRev(List<? extends F> a, List<? super E> b) {
            return 7;
          }
          public static String depWildRev(Object a, Object b) { return "abc"; }

          public static int[] javacPicksTyped(
              Ints ints,
              Strs strs,
              Nums nums,
              Objs objs,
              Runnables runnables,
              CompInts compInts,
              IntWild intWild,
              SuperInts superInts,
              Firsts firsts) {
            Collections.copy(nums, ints);
            return new int[] {
              opposite(ints, nums),
              nestedSuper(intWild, superInts),
              nestedSuper(superInts, intWild),
              twoSupers(nums, compInts),
              twoSupers(strs, runnables),
              selfPair(firsts, firsts),
              selfUpper(firsts, objs),
              selfUpperRev(objs, firsts),
              dep(nums, ints),
              depRev(ints, nums),
              depWild(nums, ints),
              depWildRev(ints, nums)
            };
          }

          public static String[] javacPicksFallback(
              Ints ints,
              Strs strs,
              NestedInts nestedInts,
              NestedStrs nestedStrs,
              IntWild intWild,
              NumsLower numsLower,
              Firsts firsts,
              Seconds seconds) {
            return new String[] {
              opposite(ints, strs),
              nestedSuper(intWild, numsLower),
              nestedSuper(numsLower, intWild),
              twoSupers(ints, strs),
              twoSupers(nestedInts, nestedStrs),
              selfPair(ints, strs),
              selfPair(firsts, seconds),
              selfMixed(ints, "x"),
              selfMixedRev("x", ints),
              selfUpper(firsts, firsts),
              selfUpperRev(firsts, firsts),
              dep(ints, strs),
              depRev(strs, ints),
              depWild(strs, ints),
              depWildRev(ints, strs)
            };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "Reconcile", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.Reconcile").orElseThrow();
      var ints =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Ints").orElseThrow());
      var strs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Strs").orElseThrow());
      var nums =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Nums").orElseThrow());
      var objs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Objs").orElseThrow());
      var runnables =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Runnables").orElseThrow());
      var compInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.CompInts").orElseThrow());
      var nestedInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.NestedInts").orElseThrow());
      var nestedStrs =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.NestedStrs").orElseThrow());
      var intWild =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.IntWild").orElseThrow());
      var numsLower =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.NumsLower").orElseThrow());
      var superInts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.SuperInts").orElseThrow());
      var firsts =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Firsts").orElseThrow());
      var seconds =
          ClasspathResolver.CobolArg.objectRef(
              resolver.resolveClass("com.acme.bounds.Reconcile.Seconds").orElseThrow());
      var strObj = ClasspathResolver.CobolArg.objectRef(String.class);

      assertAll(
          () -> {
            assertStaticMethod(
                resolver, api, "opposite", List.of(ints, nums), List.class, List.class);
            assertStaticMethod(
                resolver, api, "opposite", List.of(ints, strs), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "nestedSuper", List.of(intWild, superInts), List.class, List.class);
            assertStaticMethod(
                resolver, api, "nestedSuper", List.of(superInts, intWild), List.class, List.class);
            assertStaticMethod(
                resolver,
                api,
                "nestedSuper",
                List.of(intWild, numsLower),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver,
                api,
                "nestedSuper",
                List.of(numsLower, intWild),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver, api, "twoSupers", List.of(nums, compInts), List.class, List.class);
            assertStaticMethod(
                resolver, api, "twoSupers", List.of(strs, runnables), List.class, List.class);
            assertStaticMethod(
                resolver, api, "twoSupers", List.of(ints, strs), Object.class, Object.class);
            assertStaticMethod(
                resolver,
                api,
                "twoSupers",
                List.of(nestedInts, nestedStrs),
                Object.class,
                Object.class);
            assertInstanceOf(
                ClasspathResolver.ResolveResult.Found.class,
                resolver.resolveMethod(
                    java.util.Collections.class, "copy", true, List.of(nums, ints)));
            assertInstanceOf(
                ClasspathResolver.ResolveResult.NotFound.class,
                resolver.resolveMethod(
                    java.util.Collections.class, "copy", true, List.of(strs, ints)));
          },
          () -> {
            assertStaticMethod(
                resolver, api, "selfPair", List.of(firsts, firsts), List.class, List.class);
            assertStaticMethod(
                resolver, api, "selfPair", List.of(ints, strs), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "selfPair", List.of(firsts, seconds), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "selfMixed", List.of(ints, strObj), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "selfMixedRev", List.of(strObj, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "selfUpper", List.of(firsts, objs), List.class, List.class);
            assertStaticMethod(
                resolver, api, "selfUpperRev", List.of(objs, firsts), List.class, List.class);
            assertStaticMethod(
                resolver, api, "selfUpper", List.of(firsts, firsts), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "selfUpperRev", List.of(firsts, firsts), Object.class, Object.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "dep", List.of(nums, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depRev", List.of(ints, nums), List.class, List.class);
            assertStaticMethod(
                resolver, api, "dep", List.of(ints, strs), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depRev", List.of(strs, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depWild", List.of(nums, ints), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depWildRev", List.of(ints, nums), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depWild", List.of(strs, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depWildRev", List.of(ints, strs), Object.class, Object.class);
          });
    }
  }

  @Test
  void reconcilesDependentUpperChainsCommonSupertypesArraysAndUpperOnlySelfBounds(
      @TempDir Path tempDir) throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.Collection;
        import java.util.List;
        import java.util.Set;
        public class UpperReconcile {
          public static class Base<T> implements Comparable<Base<T>> {
            public int compareTo(Base<T> o) { return 0; }
          }
          public static class SubInt extends Base<Integer> {}
          @SuppressWarnings("rawtypes")
          public static class RawComp implements Comparable {
            public int compareTo(Object o) { return 0; }
          }
          public static class Ints extends ArrayList<Integer> {}
          public static class Strs extends ArrayList<String> {}
          public static class Nums extends ArrayList<Number> {}
          public static class Objs extends ArrayList<Object> {}
          public static class ArrInts extends ArrayList<ArrayList<Integer>> {}
          public static class ListInts extends ArrayList<List<Integer>> {}
          public static class ListStrs extends ArrayList<List<String>> {}
          public static class CollStrs extends ArrayList<Collection<String>> {}
          public static class SetInts extends ArrayList<Set<Integer>> {}
          public static class ListExtStrs extends ArrayList<List<? extends String>> {}
          public static class ArrExtInts extends ArrayList<ArrayList<? extends Integer>> {}
          public static class CompStrs extends ArrayList<Comparable<String>> {}
          public static class CompObjs extends ArrayList<Comparable<Object>> {}
          public static class CompWild extends ArrayList<Comparable<?>> {}
          public static class SubInts extends ArrayList<SubInt> {}
          public static class RawComps extends ArrayList<RawComp> {}
          public static class IntArrs extends ArrayList<Integer[]> {}
          public static class NumArrs extends ArrayList<Number[]> {}
          public static class ListIntArrs extends ArrayList<List<Integer>[]> {}
          public static class ListStrArrs extends ArrayList<List<String>[]> {}
          @SuppressWarnings("rawtypes")
          public static class RawLists extends ArrayList<List> {}
          @SuppressWarnings("rawtypes")
          public static class RawArrLists extends ArrayList<ArrayList> {}

          public static <E extends Number, F extends E> int depUpper(List<? super F> a) {
            return 7;
          }
          public static String depUpper(Object a) { return "abc"; }
          public static <D extends Number, E extends D, F extends E> int depChain(
              List<? super F> a) {
            return 7;
          }
          public static String depChain(Object a) { return "abc"; }
          public static <E> int twoSupers(List<? super E> a, List<? super E> b) { return 7; }
          public static String twoSupers(Object a, Object b) { return "abc"; }
          public static <E, F extends List<E>> int depListUpper(List<E> a, List<? super F> b) {
            return 7;
          }
          public static String depListUpper(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<E>> int selfUpperOnly(List<? super E> a) {
            return 7;
          }
          public static String selfUpperOnly(Object a) { return "abc"; }
          public static <E extends Comparable<? super E>> int selfSuperUpperOnly(
              List<? super E> a) {
            return 7;
          }
          public static String selfSuperUpperOnly(Object a) { return "abc"; }

          public static int[] javacPicksTyped(
              Ints ints,
              Nums nums,
              Objs objs,
              ArrInts arrInts,
              ListInts listInts,
              SetInts setInts,
              ListExtStrs listExtStrs,
              CompStrs compStrs,
              CompObjs compObjs,
              CompWild compWild,
              SubInts subInts,
              IntArrs intArrs,
              NumArrs numArrs,
              RawLists rawLists) {
            return new int[] {
              depUpper(nums),
              depUpper(objs),
              depChain(ints),
              twoSupers(arrInts, listInts),
              twoSupers(nums, compStrs),
              twoSupers(setInts, listExtStrs),
              twoSupers(numArrs, intArrs),
              twoSupers(arrInts, rawLists),
              depListUpper(ints, arrInts),
              selfUpperOnly(ints),
              selfUpperOnly(compStrs),
              selfUpperOnly(nums),
              selfUpperOnly(objs),
              selfUpperOnly(compWild),
              selfSuperUpperOnly(subInts),
              selfSuperUpperOnly(compObjs),
              selfSuperUpperOnly(nums)
            };
          }

          public static String[] javacPicksFallback(
              Ints ints,
              Strs strs,
              ArrInts arrInts,
              ListInts listInts,
              ListStrs listStrs,
              CollStrs collStrs,
              SetInts setInts,
              ArrExtInts arrExtInts,
              CompStrs compStrs,
              SubInts subInts,
              ListIntArrs listIntArrs,
              ListStrArrs listStrArrs,
              RawArrLists rawArrLists) {
            return new String[] {
              depUpper(strs),
              depChain(strs),
              twoSupers(arrInts, listStrs),
              twoSupers(setInts, listStrs),
              twoSupers(ints, compStrs),
              twoSupers(listInts, arrExtInts),
              twoSupers(listIntArrs, listStrArrs),
              twoSupers(rawArrLists, listStrs),
              depListUpper(ints, collStrs),
              selfUpperOnly(subInts),
              selfSuperUpperOnly(compStrs)
            };
          }

          @SuppressWarnings("unchecked")
          public static int[] javacPicksUnchecked(RawComps rawComps) {
            return new int[] {selfUpperOnly(rawComps), selfSuperUpperOnly(rawComps)};
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "UpperReconcile", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.UpperReconcile").orElseThrow();
      var ints = nestedArg(resolver, "UpperReconcile.Ints");
      var strs = nestedArg(resolver, "UpperReconcile.Strs");
      var nums = nestedArg(resolver, "UpperReconcile.Nums");
      var objs = nestedArg(resolver, "UpperReconcile.Objs");
      var arrInts = nestedArg(resolver, "UpperReconcile.ArrInts");
      var listInts = nestedArg(resolver, "UpperReconcile.ListInts");
      var listStrs = nestedArg(resolver, "UpperReconcile.ListStrs");
      var collStrs = nestedArg(resolver, "UpperReconcile.CollStrs");
      var setInts = nestedArg(resolver, "UpperReconcile.SetInts");
      var listExtStrs = nestedArg(resolver, "UpperReconcile.ListExtStrs");
      var arrExtInts = nestedArg(resolver, "UpperReconcile.ArrExtInts");
      var compStrs = nestedArg(resolver, "UpperReconcile.CompStrs");
      var compObjs = nestedArg(resolver, "UpperReconcile.CompObjs");
      var compWild = nestedArg(resolver, "UpperReconcile.CompWild");
      var subInts = nestedArg(resolver, "UpperReconcile.SubInts");
      var rawComps = nestedArg(resolver, "UpperReconcile.RawComps");
      var intArrs = nestedArg(resolver, "UpperReconcile.IntArrs");
      var numArrs = nestedArg(resolver, "UpperReconcile.NumArrs");
      var listIntArrs = nestedArg(resolver, "UpperReconcile.ListIntArrs");
      var listStrArrs = nestedArg(resolver, "UpperReconcile.ListStrArrs");
      var rawLists = nestedArg(resolver, "UpperReconcile.RawLists");
      var rawArrLists = nestedArg(resolver, "UpperReconcile.RawArrLists");

      assertAll(
          () -> {
            assertStaticMethod(resolver, api, "depUpper", List.of(strs), Object.class);
            assertStaticMethod(resolver, api, "depUpper", List.of(nums), List.class);
            assertStaticMethod(resolver, api, "depUpper", List.of(objs), List.class);
            assertStaticMethod(resolver, api, "depChain", List.of(strs), Object.class);
            assertStaticMethod(resolver, api, "depChain", List.of(ints), List.class);
          },
          () -> {
            for (var bad :
                List.of(
                    List.of(arrInts, listStrs),
                    List.of(setInts, listStrs),
                    List.of(ints, compStrs),
                    List.of(listInts, arrExtInts),
                    List.of(listIntArrs, listStrArrs),
                    List.of(rawArrLists, listStrs))) {
              assertStaticMethod(resolver, api, "twoSupers", bad, Object.class, Object.class);
            }
            for (var ok :
                List.of(
                    List.of(arrInts, listInts),
                    List.of(nums, compStrs),
                    List.of(setInts, listExtStrs),
                    List.of(numArrs, intArrs),
                    List.of(arrInts, rawLists))) {
              assertStaticMethod(resolver, api, "twoSupers", ok, List.class, List.class);
            }
            assertStaticMethod(
                resolver, api, "depListUpper", List.of(ints, collStrs), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depListUpper", List.of(ints, arrInts), List.class, List.class);
          },
          () -> {
            assertStaticMethod(resolver, api, "selfUpperOnly", List.of(subInts), Object.class);
            for (var ok : List.of(ints, compStrs, nums, objs, compWild)) {
              assertStaticMethod(resolver, api, "selfUpperOnly", List.of(ok), List.class);
            }
            assertStaticMethod(
                resolver, api, "selfSuperUpperOnly", List.of(compStrs), Object.class);
            for (var ok : List.of(subInts, compObjs, nums)) {
              assertStaticMethod(resolver, api, "selfSuperUpperOnly", List.of(ok), List.class);
            }
            for (String name : List.of("selfUpperOnly", "selfSuperUpperOnly")) {
              var shadow =
                  assertInstanceOf(
                      ClasspathResolver.ResolveResult.NotFound.class,
                      resolver.resolveMethod(api, name, true, List.of(rawComps)));
              assertTrue(shadow.reason().contains("shadowed in Java"), shadow.reason());
            }
          });
    }
  }

  @Test
  void reconcilesParameterizedSelfBoundsDependentRecursionAndJointWildcards(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.ArrayList;
        import java.util.List;
        public class JointBounds {
          public static class Box<T> implements Comparable<Box<T>> {
            public int compareTo(Box<T> o) { return 0; }
          }
          public static class SubBox extends Box<Integer> {}
          public static class CompNumImpl implements Comparable<Number> {
            public int compareTo(Number o) { return 0; }
          }
          public static class CompSubImpl implements Comparable<SubBox> {
            public int compareTo(SubBox o) { return 0; }
          }
          public static class BoxInts extends ArrayList<Box<Integer>> {}
          public static class SubBoxes extends ArrayList<SubBox> {}
          public static class CompBoxInts extends ArrayList<Comparable<Box<Integer>>> {}
          public static class CompNums extends ArrayList<Comparable<Number>> {}
          public static class CompObjs extends ArrayList<Comparable<Object>> {}
          public static class CompWild extends ArrayList<Comparable<?>> {}
          public static class CompExtStrs extends ArrayList<Comparable<? extends String>> {}
          public static class CompInts extends ArrayList<Comparable<Integer>> {}
          public static class CompNumImpls extends ArrayList<CompNumImpl> {}
          public static class CompSubImpls extends ArrayList<CompSubImpl> {}
          public static class Runnables extends ArrayList<Runnable> {}
          public static class Nums extends ArrayList<Number> {}
          public static class Ints extends ArrayList<Integer> {}
          public static class Strs extends ArrayList<String> {}
          public static class ListInts extends ArrayList<List<Integer>> {}
          public static class ListExtInts extends ArrayList<List<? extends Integer>> {}
          public static class ListExtNums extends ArrayList<List<? extends Number>> {}
          public static class ListSuperInts extends ArrayList<List<? super Integer>> {}

          public static <E extends Comparable<E>> int selfOne(List<? super E> a) { return 7; }
          public static String selfOne(Object a) { return "abc"; }
          public static <E extends Comparable<E>> int selfTwo(
              List<? super E> a, List<? super E> b) {
            return 7;
          }
          public static String selfTwo(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<? super E>> int selfSuperTwo(
              List<? super E> a, List<? super E> b) {
            return 7;
          }
          public static String selfSuperTwo(Object a, Object b) { return "abc"; }
          public static <E extends Comparable<? extends E>> int selfExtOne(List<? super E> a) {
            return 7;
          }
          public static String selfExtOne(Object a) { return "abc"; }
          public static <E extends Comparable<? extends E>> int selfExtTwo(
              List<? super E> a, List<? super E> b) {
            return 7;
          }
          public static String selfExtTwo(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<E>, F extends E> int depSelf(List<? super F> a) {
            return 7;
          }
          public static String depSelf(Object a) { return "abc"; }
          public static <E extends Comparable<? super E>, F extends E> int depSelfSuper(
              List<? super F> a) {
            return 7;
          }
          public static String depSelfSuper(Object a) { return "abc"; }
          public static <E extends Comparable<? extends E>, F extends E> int depSelfExt(
              List<? super F> a) {
            return 7;
          }
          public static String depSelfExt(Object a) { return "abc"; }

          public static <E, F extends Comparable<? super E>> int depCompSuper(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String depCompSuper(Object a, Object b) { return "abc"; }
          public static <E, F extends List<E>> int depList(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String depList(Object a, Object b) { return "abc"; }
          public static <E, F extends List<? super E>> int depListSuper(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String depListSuper(Object a, Object b) { return "abc"; }
          public static <E, F extends List<? extends E>> int depListExt(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String depListExt(Object a, Object b) { return "abc"; }

          public static int[] javacPicksTyped(
              BoxInts boxInts,
              SubBoxes subBoxes,
              CompBoxInts compBoxInts,
              CompObjs compObjs,
              CompWild compWild,
              CompExtStrs compExtStrs,
              CompSubImpls compSubImpls,
              Runnables runnables,
              Nums nums,
              Ints ints,
              ListInts listInts,
              ListSuperInts listSuperInts) {
            return new int[] {
              selfOne(boxInts),
              selfTwo(boxInts, compBoxInts),
              selfExtOne(boxInts),
              selfExtTwo(boxInts, compBoxInts),
              depSelf(boxInts),
              depSelf(subBoxes),
              depSelf(compBoxInts),
              depSelf(compWild),
              depSelf(runnables),
              depSelfSuper(subBoxes),
              depSelfSuper(compObjs),
              depSelfSuper(compWild),
              depSelfSuper(runnables),
              depSelfExt(subBoxes),
              depSelfExt(compBoxInts),
              depSelfExt(compSubImpls),
              depSelfExt(compExtStrs),
              depSelfExt(compWild),
              depSelfExt(runnables),
              depCompSuper(ints, nums),
              depCompSuper(nums, compObjs),
              depList(nums, listInts),
              depListSuper(nums, listSuperInts),
              depListExt(nums, listInts)
            };
          }

          public static String[] javacPicksFallback(
              SubBoxes subBoxes,
              CompBoxInts compBoxInts,
              CompNums compNums,
              CompObjs compObjs,
              CompWild compWild,
              CompInts compInts,
              CompNumImpls compNumImpls,
              CompSubImpls compSubImpls,
              Nums nums,
              Ints ints,
              Strs strs,
              ListInts listInts,
              ListExtInts listExtInts,
              ListExtNums listExtNums,
              ListSuperInts listSuperInts) {
            return new String[] {
              selfOne(subBoxes),
              selfExtOne(subBoxes),
              selfTwo(nums, compWild),
              selfSuperTwo(nums, compWild),
              selfExtTwo(nums, compWild),
              depSelf(nums),
              depSelf(compNums),
              depSelf(compNumImpls),
              depSelf(compSubImpls),
              depSelfSuper(nums),
              depSelfSuper(compNums),
              depSelfSuper(compBoxInts),
              depSelfSuper(compNumImpls),
              depSelfExt(nums),
              depSelfExt(compNums),
              depSelfExt(compObjs),
              depSelfExt(compNumImpls),
              depCompSuper(nums, ints),
              depCompSuper(nums, compInts),
              depList(nums, listExtInts),
              depListSuper(strs, listSuperInts),
              depListSuper(nums, listInts),
              depListExt(strs, listExtNums)
            };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "JointBounds", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.JointBounds").orElseThrow();
      var boxInts = nestedArg(resolver, "JointBounds.BoxInts");
      var subBoxes = nestedArg(resolver, "JointBounds.SubBoxes");
      var compBoxInts = nestedArg(resolver, "JointBounds.CompBoxInts");
      var compNums = nestedArg(resolver, "JointBounds.CompNums");
      var compObjs = nestedArg(resolver, "JointBounds.CompObjs");
      var compWild = nestedArg(resolver, "JointBounds.CompWild");
      var compExtStrs = nestedArg(resolver, "JointBounds.CompExtStrs");
      var compInts = nestedArg(resolver, "JointBounds.CompInts");
      var compNumImpls = nestedArg(resolver, "JointBounds.CompNumImpls");
      var compSubImpls = nestedArg(resolver, "JointBounds.CompSubImpls");
      var runnables = nestedArg(resolver, "JointBounds.Runnables");
      var nums = nestedArg(resolver, "JointBounds.Nums");
      var ints = nestedArg(resolver, "JointBounds.Ints");
      var strs = nestedArg(resolver, "JointBounds.Strs");
      var listInts = nestedArg(resolver, "JointBounds.ListInts");
      var listExtInts = nestedArg(resolver, "JointBounds.ListExtInts");
      var listExtNums = nestedArg(resolver, "JointBounds.ListExtNums");
      var listSuperInts = nestedArg(resolver, "JointBounds.ListSuperInts");

      assertAll(
          () -> {
            // Parameterized self-bounds preserve nested substitutions while rejecting subclasses.
            assertStaticMethod(resolver, api, "selfOne", List.of(boxInts), List.class);
            assertStaticMethod(resolver, api, "selfOne", List.of(subBoxes), Object.class);
            assertStaticMethod(
                resolver, api, "selfTwo", List.of(boxInts, compBoxInts), List.class, List.class);
            assertStaticMethod(resolver, api, "selfExtOne", List.of(boxInts), List.class);
            assertStaticMethod(resolver, api, "selfExtOne", List.of(subBoxes), Object.class);
            assertStaticMethod(
                resolver, api, "selfExtTwo", List.of(boxInts, compBoxInts), List.class, List.class);
          },
          () -> {
            // Dependent recursive bounds propagate through F extends E and enforce JLS §18.4.
            for (var ok : List.of(boxInts, subBoxes, compBoxInts, compWild, runnables)) {
              assertStaticMethod(resolver, api, "depSelf", List.of(ok), List.class);
            }
            for (var bad : List.of(nums, compNums, compNumImpls, compSubImpls)) {
              assertStaticMethod(resolver, api, "depSelf", List.of(bad), Object.class);
            }
            for (var ok : List.of(subBoxes, compObjs, compWild, runnables)) {
              assertStaticMethod(resolver, api, "depSelfSuper", List.of(ok), List.class);
            }
            for (var bad : List.of(nums, compNums, compBoxInts, compNumImpls)) {
              assertStaticMethod(resolver, api, "depSelfSuper", List.of(bad), Object.class);
            }
            for (var ok :
                List.of(subBoxes, compBoxInts, compSubImpls, compExtStrs, compWild, runnables)) {
              assertStaticMethod(resolver, api, "depSelfExt", List.of(ok), List.class);
            }
            for (var bad : List.of(nums, compNums, compObjs, compNumImpls)) {
              assertStaticMethod(resolver, api, "depSelfExt", List.of(bad), Object.class);
            }
          },
          () -> {
            // Joint wildcard upper bounds match javac resolution order and intersection checks.
            for (String name : List.of("selfTwo", "selfSuperTwo", "selfExtTwo")) {
              assertStaticMethod(
                  resolver, api, name, List.of(nums, compWild), Object.class, Object.class);
            }
            assertStaticMethod(
                resolver, api, "depCompSuper", List.of(ints, nums), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depCompSuper", List.of(nums, compObjs), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depCompSuper", List.of(nums, ints), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depCompSuper", List.of(nums, compInts), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depList", List.of(nums, listInts), List.class, List.class);
            assertStaticMethod(
                resolver, api, "depList", List.of(nums, listExtInts), Object.class, Object.class);
            assertStaticMethod(
                resolver,
                api,
                "depListSuper",
                List.of(nums, listSuperInts),
                List.class,
                List.class);
            assertStaticMethod(
                resolver,
                api,
                "depListSuper",
                List.of(strs, listSuperInts),
                Object.class,
                Object.class);
            assertStaticMethod(
                resolver, api, "depListSuper", List.of(nums, listInts), Object.class, Object.class);
            assertStaticMethod(
                resolver, api, "depListExt", List.of(nums, listInts), List.class, List.class);
            assertStaticMethod(
                resolver,
                api,
                "depListExt",
                List.of(strs, listExtNums),
                Object.class,
                Object.class);
          });
    }
  }

  @Test
  void resolvesJointSccRecursiveAndDependentWildcardGenericOverloads(@TempDir Path tempDir)
      throws Exception {
    String source =
        """
        package com.acme.bounds;
        import java.util.*;
        public class SccBounds {
          public static class Box<T> implements Comparable<Box<T>> {
            public int compareTo(Box<T> other) { return 0; }
          }
          public static class SubA extends Box<Integer> {}
          public static class SubB extends Box<Integer> {}
          public static class CompSub implements Comparable<SubA> {
            public int compareTo(SubA other) { return 0; }
          }
          public static class CompNumImpl implements Comparable<Number> {
            public int compareTo(Number other) { return 0; }
          }

          public static class Ints extends ArrayList<Integer> {}
          public static class Strs extends ArrayList<String> {}
          public static class Nums extends ArrayList<Number> {}
          public static class Objs extends ArrayList<Object> {}
          public static class SubAs extends ArrayList<SubA> {}
          public static class SubBs extends ArrayList<SubB> {}
          public static class CompSubs extends ArrayList<CompSub> {}
          public static class CompNumImpls extends ArrayList<CompNumImpl> {}
          public static class ListInts extends ArrayList<List<Integer>> {}
          public static class ListStrs extends ArrayList<List<String>> {}
          public static class ListNums extends ArrayList<List<Number>> {}
          public static class ListSuperInts extends ArrayList<List<? super Integer>> {}
          public static class ListSuperNums extends ArrayList<List<? super Number>> {}

          public static <E, F extends E> int extSup(List<? extends E> a, List<? super F> b) {
            return 7;
          }
          public static String extSup(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<? super E>, F extends E> int recExtSup(
              List<? extends E> a, List<? super F> b) {
            return 7;
          }
          public static String recExtSup(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<? extends E>> int selfExtPair(
              List<? extends E> a, List<? extends E> b) {
            return 7;
          }
          public static String selfExtPair(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<E>, F extends E> int recSupPair(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String recSupPair(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<? super E>, F extends E> int recSuperSupPair(
              List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String recSuperSupPair(Object a, Object b) { return "abc"; }

          public static <E extends Comparable<? super F>, F extends Comparable<? super E>>
              int mutualRecSup(List<? super E> a, List<? super F> b) {
            return 7;
          }
          public static String mutualRecSup(Object a, Object b) { return "abc"; }

          public static <E, F extends List<? extends E>> int depListExtPair(
              List<? extends F> a, List<? extends F> b) {
            return 7;
          }
          public static String depListExtPair(Object a, Object b) { return "abc"; }

          public static <E, F extends List<? super E>> int depListSuperPair(
              List<? extends F> a, List<? extends F> b) {
            return 7;
          }
          public static String depListSuperPair(Object a, Object b) { return "abc"; }

          public static <E, F extends List<? extends E>> int depListExtSup(
              List<? extends E> a, List<? super F> b) {
            return 7;
          }
          public static String depListExtSup(Object a, Object b) { return "abc"; }

          public static int[] javacPicksTyped(
              Ints ints,
              Strs strs,
              Nums nums,
              CompSubs compSubs,
              CompNumImpls compNumImpls,
              ListInts listInts,
              ListStrs listStrs,
              ListNums listNums,
              ListSuperInts listSuperInts,
              ListSuperNums listSuperNums) {
            return new int[] {
              extSup(ints, strs),
              selfExtPair(compSubs, compSubs),
              recSupPair(nums, nums),
              recSuperSupPair(nums, nums),
              mutualRecSup(nums, compNumImpls),
              depListExtPair(listInts, listStrs),
              depListSuperPair(listInts, listNums),
              depListSuperPair(listInts, listSuperNums),
              depListSuperPair(listSuperInts, listSuperNums)
            };
          }

          public static String[] javacPicksFallback(
              Ints ints,
              Nums nums,
              Objs objs,
              SubAs subAs,
              SubBs subBs,
              CompNumImpls compNumImpls,
              ListNums listNums) {
            return new String[] {
              recExtSup(subAs, subBs),
              recSuperSupPair(nums, ints),
              mutualRecSup(objs, compNumImpls),
              depListExtSup(ints, listNums)
            };
          }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            new GeneratedJava("com.acme.bounds", "SccBounds", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> api = resolver.resolveClass("com.acme.bounds.SccBounds").orElseThrow();
      var ints = nestedArg(resolver, "SccBounds.Ints");
      var strs = nestedArg(resolver, "SccBounds.Strs");
      var nums = nestedArg(resolver, "SccBounds.Nums");
      var objs = nestedArg(resolver, "SccBounds.Objs");
      var subAs = nestedArg(resolver, "SccBounds.SubAs");
      var subBs = nestedArg(resolver, "SccBounds.SubBs");
      var compSubs = nestedArg(resolver, "SccBounds.CompSubs");
      var compNumImpls = nestedArg(resolver, "SccBounds.CompNumImpls");
      var listInts = nestedArg(resolver, "SccBounds.ListInts");
      var listStrs = nestedArg(resolver, "SccBounds.ListStrs");
      var listNums = nestedArg(resolver, "SccBounds.ListNums");
      var listSuperInts = nestedArg(resolver, "SccBounds.ListSuperInts");
      var listSuperNums = nestedArg(resolver, "SccBounds.ListSuperNums");

      assertAll(
          () ->
              assertStaticMethod(
                  resolver, api, "extSup", List.of(ints, strs), List.class, List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "selfExtPair",
                  List.of(compSubs, compSubs),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver, api, "recSupPair", List.of(nums, nums), List.class, List.class),
          () ->
              assertStaticMethod(
                  resolver, api, "recSuperSupPair", List.of(nums, nums), List.class, List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "mutualRecSup",
                  List.of(nums, compNumImpls),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "depListExtPair",
                  List.of(listInts, listStrs),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "depListSuperPair",
                  List.of(listInts, listNums),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "depListSuperPair",
                  List.of(listInts, listSuperNums),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "depListSuperPair",
                  List.of(listSuperInts, listSuperNums),
                  List.class,
                  List.class),
          () ->
              assertStaticMethod(
                  resolver, api, "recExtSup", List.of(subAs, subBs), Object.class, Object.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "recSuperSupPair",
                  List.of(nums, ints),
                  Object.class,
                  Object.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "mutualRecSup",
                  List.of(objs, compNumImpls),
                  Object.class,
                  Object.class),
          () ->
              assertStaticMethod(
                  resolver,
                  api,
                  "depListExtSup",
                  List.of(ints, listNums),
                  Object.class,
                  Object.class));
    }
  }

  @Test
  void rejectsOppositeStaticnessJavaShadowingAndAmbiguityWhileAllowingUnshadowedCalls(
      @TempDir Path tempDir) throws Exception {
    String source =
        """
        package q;
        import java.io.Serializable;
        public class Mix {
          public int pick(CharSequence s) { return 1; }
          public static int pick(String s) { return 2; }
          public static int rev(CharSequence s) { return 3; }
          public int rev(String s) { return 4; }
          public int strictVsLoose(Number n) { return 5; }
          public static int strictVsLoose(int n) { return 6; }
          public int ambig(CharSequence s) { return 7; }
          public static int ambig(Serializable s) { return 8; }
          public int varPick(CharSequence... s) { return 9; }
          public static int varPick(String... s) { return 10; }
          public static int varRev(CharSequence... s) { return 11; }
          public int varRev(String... s) { return 12; }
          public int varFixed(String... s) { return 13; }
          public static int varFixed(String s) { return 14; }
          public int varBytes(byte[]... x) { return 15; }
          public static int varBytes(byte[] a, byte... b) { return 16; }
        }
        """;
    CompileResult cr = JavaSourceCompiler.compile(new GeneratedJava("q", "Mix", source), tempDir);
    assertTrue(cr.success(), () -> "Helper compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> mix = resolver.resolveClass("q.Mix").orElseThrow();
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      var int32 = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      var charSeq = ClasspathResolver.CobolArg.objectRef(CharSequence.class);
      var strRef = ClasspathResolver.CobolArg.objectRef(String.class);

      var pickShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "pick", false, List.of(alpha)));
      assertTrue(
          pickShadow.reason().contains("shadowed in Java")
              && pickShadow.reason().contains("pick(java.lang.String)"),
          pickShadow.reason());

      var revShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "rev", true, List.of(alpha)));
      assertTrue(
          revShadow.reason().contains("shadowed in Java")
              && revShadow.reason().contains("rev(java.lang.String)"),
          revShadow.reason());

      var pickStatic =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "pick", true, List.of(alpha)));
      assertEquals(mix.getMethod("pick", String.class), pickStatic.executable());

      var pickInstanceUnshadowed =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "pick", false, List.of(charSeq)));
      assertEquals(mix.getMethod("pick", CharSequence.class), pickInstanceUnshadowed.executable());

      var revInstance =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "rev", false, List.of(alpha)));
      assertEquals(mix.getMethod("rev", String.class), revInstance.executable());

      var revStaticUnshadowed =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "rev", true, List.of(charSeq)));
      assertEquals(mix.getMethod("rev", CharSequence.class), revStaticUnshadowed.executable());

      // Single strict opposite-staticness winner shadows a loose required-staticness winner.
      var strictShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "strictVsLoose", false, List.of(int32)));
      assertTrue(
          strictShadow.reason().contains("shadowed in Java")
              && strictShadow.reason().contains("strictVsLoose(int)"),
          strictShadow.reason());
      var strictStatic =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "strictVsLoose", true, List.of(int32)));
      assertEquals(mix.getMethod("strictVsLoose", int.class), strictStatic.executable());

      // Incomparable opposite-staticness overloads are ambiguous in javac in both directions.
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(mix, "ambig", false, List.of(alpha)));
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(mix, "ambig", true, List.of(strRef)));

      // Varargs opposite-staticness overloads cannot silently switch staticness.
      var varPickShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "varPick", false, List.of(alpha, alpha)));
      assertTrue(varPickShadow.reason().contains("shadowed in Java"), varPickShadow.reason());
      var varPickStatic =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varPick", true, List.of(alpha, alpha)));
      assertEquals(mix.getMethod("varPick", String[].class), varPickStatic.executable());
      var varPickUnshadowed =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varPick", false, List.of(charSeq, charSeq)));
      assertEquals(mix.getMethod("varPick", CharSequence[].class), varPickUnshadowed.executable());

      var varRevShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "varRev", true, List.of(alpha, alpha)));
      assertTrue(varRevShadow.reason().contains("shadowed in Java"), varRevShadow.reason());
      var varRevInstance =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varRev", false, List.of(alpha, alpha)));
      assertEquals(mix.getMethod("varRev", String[].class), varRevInstance.executable());

      // Opposite-staticness fixed-arity overload shadows a direct varargs call.
      var varFixedShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "varFixed", false, List.of(alpha)));
      assertTrue(
          varFixedShadow.reason().contains("shadowed in Java by fixed-arity overload"),
          varFixedShadow.reason());
      var varFixedUnshadowed =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varFixed", false, List.of(alpha, alpha)));
      assertEquals(mix.getMethod("varFixed", String[].class), varFixedUnshadowed.executable());

      // Opposite-staticness varargs overload shadows at its declared fixed arity.
      var group = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.GROUP);
      var varBytesShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "varBytes", false, List.of(group, group)));
      assertTrue(
          varBytesShadow.reason().contains("shadowed in Java by fixed-arity overload")
              && varBytesShadow.reason().contains("varBytes(byte[], byte[])"),
          varBytesShadow.reason());
      var varBytesSingle =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varBytes", false, List.of(group)));
      assertEquals(mix.getMethod("varBytes", byte[][].class), varBytesSingle.executable());
      assertFalse(varBytesSingle.directVarArgs());
      var varBytesThree =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varBytes", false, List.of(group, group, group)));
      assertEquals(mix.getMethod("varBytes", byte[][].class), varBytesThree.executable());
      assertTrue(varBytesThree.directVarArgs());
      var varBytesStatic =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varBytes", true, List.of(group, group)));
      assertEquals(
          mix.getMethod("varBytes", byte[].class, byte[].class), varBytesStatic.executable());
    }
  }

  @Test
  void samePackageNonPublicOverloadsShadowOnlyInSamePackage(@TempDir Path tempDir)
      throws Exception {
    String baseSrc =
        """
        package q;
        public class Base<T> {
          protected int genericOver(T x) { return 10; }
          static int hiddenStatic(String x) { return 11; }
          int pkgOnly(String x) { return 12; }
          protected int protOnly(String x) { return 13; }
        }
        """;
    String mixSrc =
        """
        package q;
        public class Mix extends Base<String> {
          public Mix() {}
          public Mix(CharSequence x) {}
          Mix(String x) {}
          public Mix(Number x) {}
          protected Mix(Integer x) {}
          public Mix(CharSequence a, CharSequence... b) {}
          Mix(String a, String... b) {}
          public Mix(Object x) {}
          private Mix(Boolean x) {}
          public int local(CharSequence x) { return 3; }
          static int local(String x) { return 4; }
          public int instLocal(CharSequence x) { return 5; }
          int instLocal(String x) { return 6; }
          int pkgUnreachable(String x) { return 7; }
          public int varLocal(CharSequence... x) { return 8; }
          int varLocal(String... x) { return 9; }
          public int priv(CharSequence x) { return 20; }
          private static int priv(String x) { return 21; }
          @Override
          public int genericOver(String x) { return 22; }
          public static int hiddenStatic(String x) { return 23; }
          public static int takeWide(Integer i, String... rest) { return 43; }
          static int takeWide(long i) { return 98; }
          public static int takePacked(Integer i, String... rest) { return 45; }
          static int takePacked(int i, String[] rest) { return 96; }
          public static int takeLoosePacked(Integer i, Object o, String... rest) { return 46; }
          static int takeLoosePacked(int i, int o, String[] rest) { return 95; }
          public static int takeFixed(Integer i) { return 47; }
          static int takeFixed(int i) { return 94; }
          public static int takeFixedLoose(Integer i, Object o) { return 48; }
          static int takeFixedLoose(int i, int o) { return 93; }
        }
        """;
    String crossSubSrc =
        """
        package r;
        public class CrossSub extends q.Base<String> {
          public int pkgOnly(CharSequence x) { return 30; }
          public int protOnly(CharSequence x) { return 31; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("q", "Base", baseSrc),
                new GeneratedJava("q", "Mix", mixSrc),
                new GeneratedJava("r", "CrossSub", crossSubSrc)),
            tempDir,
            List.of());
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> mix = resolver.resolveClass("q.Mix").orElseThrow();
      Class<?> crossSub = resolver.resolveClass("r.CrossSub").orElseThrow();
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);

      // Package-private static overload shadows public instance overload in same package only.
      var localShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "local", false, List.of(alpha), "q"));
      assertTrue(
          localShadow.reason().contains("shadowed in Java")
              && localShadow.reason().contains("local(java.lang.String)"),
          localShadow.reason());
      var localOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "local", false, List.of(alpha), "other"));
      assertEquals(mix.getMethod("local", CharSequence.class), localOtherPkg.executable());

      // Same-staticness package-private overload shadows in same package, never becomes selectable.
      var instShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "instLocal", false, List.of(alpha), "q"));
      assertTrue(instShadow.reason().contains("shadowed in Java"), instShadow.reason());
      var pkgOnlyNotFound =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "pkgUnreachable", false, List.of(alpha), "q"));
      assertTrue(
          pkgOnlyNotFound.reason().contains("No public instance method"), pkgOnlyNotFound.reason());

      // Non-public varargs overload shadows rather than replacing the public varargs winner.
      var varShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "varLocal", false, List.of(alpha, alpha), "q"));
      assertTrue(
          varShadow.reason().contains("shadowed in Java")
              && varShadow.reason().contains("varLocal(java.lang.String[])"),
          varShadow.reason());
      var varOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "varLocal", false, List.of(alpha, alpha), "other"));
      assertEquals(mix.getMethod("varLocal", CharSequence[].class), varOtherPkg.executable());

      // Private, overridden generic, and hidden static methods do not shadow in same package.
      var privOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "priv", false, List.of(alpha), "q"));
      assertEquals(mix.getMethod("priv", CharSequence.class), privOk.executable());
      var overOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "genericOver", false, List.of(alpha), "q"));
      assertEquals(mix.getMethod("genericOver", String.class), overOk.executable());
      var hidOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "hiddenStatic", true, List.of(alpha), "q"));
      assertEquals(mix.getMethod("hiddenStatic", String.class), hidOk.executable());

      // Cross-package subclass inherits protected (accessible from Base's package) but not
      // package-private methods from q.Base.
      var crossPkgOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(crossSub, "pkgOnly", false, List.of(alpha), "q"));
      assertEquals(crossSub.getMethod("pkgOnly", CharSequence.class), crossPkgOk.executable());
      var crossProtShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(crossSub, "protOnly", false, List.of(alpha), "q"));
      assertTrue(
          crossProtShadow.reason().contains("shadowed in Java")
              && crossProtShadow.reason().contains("protOnly(java.lang.String)"),
          crossProtShadow.reason());
      var crossProtOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(crossSub, "protOnly", false, List.of(alpha), "r"));
      assertEquals(
          crossSub.getMethod("protOnly", CharSequence.class), crossProtOtherPkg.executable());

      // Same-package package-private, protected, and varargs constructors shadow public ones.
      var int32 = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      var boolRef = ClasspathResolver.CobolArg.objectRef(Boolean.class);
      var ctorPkgShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveConstructor(mix, List.of(alpha), "q"));
      assertTrue(
          ctorPkgShadow.reason().contains("shadowed in Java")
              && ctorPkgShadow.reason().contains("NEW(java.lang.String)"),
          ctorPkgShadow.reason());
      var ctorOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(alpha), "other"));
      assertEquals(mix.getConstructor(CharSequence.class), ctorOtherPkg.executable());
      var ctorDefaultPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(alpha)));
      assertEquals(mix.getConstructor(CharSequence.class), ctorDefaultPkg.executable());
      var ctorProtShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveConstructor(mix, List.of(int32), "q"));
      assertTrue(
          ctorProtShadow.reason().contains("shadowed in Java")
              && ctorProtShadow.reason().contains("NEW(java.lang.Integer)"),
          ctorProtShadow.reason());
      var ctorProtOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(int32), "other"));
      assertEquals(mix.getConstructor(Number.class), ctorProtOtherPkg.executable());
      var ctorVarShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveConstructor(mix, List.of(alpha, alpha, alpha), "q"));
      assertTrue(
          ctorVarShadow.reason().contains("shadowed in Java")
              && ctorVarShadow.reason().contains("NEW(java.lang.String, java.lang.String[])"),
          ctorVarShadow.reason());
      var ctorVarOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(alpha, alpha, alpha), "other"));
      assertEquals(
          mix.getConstructor(CharSequence.class, CharSequence[].class),
          ctorVarOtherPkg.executable());
      var ctorPrivOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(boolRef), "q"));
      assertEquals(mix.getConstructor(Object.class), ctorPrivOk.executable());

      // Typed NULL ((Integer) null) unboxes/widens ahead of direct varargs, while
      // strict-before-loose holds on packed/fixed calls and loose ties fail.
      var nullArg = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);
      var intArg = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      var takeWideShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "takeWide", true, List.of(nullArg), "q"));
      assertTrue(
          takeWideShadow.reason().contains("shadowed in Java")
              && takeWideShadow.reason().contains("takeWide(long)"),
          takeWideShadow.reason());
      var takePackedOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "takePacked", true, List.of(nullArg, nullArg), "q"));
      assertFalse(takePackedOk.directVarArgs());
      var takeLoosePackedShadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(
                  mix, "takeLoosePacked", true, List.of(nullArg, intArg, nullArg), "q"));
      assertTrue(
          takeLoosePackedShadow.reason().contains("shadowed in Java")
              && takeLoosePackedShadow
                  .reason()
                  .contains("takeLoosePacked(int, int, java.lang.String[])"),
          takeLoosePackedShadow.reason());
      var takeFixedOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "takeFixed", true, List.of(nullArg), "q"));
      assertEquals(mix.getMethod("takeFixed", Integer.class), takeFixedOk.executable());
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Ambiguous.class,
          resolver.resolveMethod(mix, "takeFixedLoose", true, List.of(nullArg, intArg), "q"));
    }
  }

  @Test
  void missingDependencyInUnrelatedNonPublicMemberDoesNotBlockPublicCall(@TempDir Path tempDir)
      throws Exception {
    String optSrc =
        """
        package q;
        class Optional {}
        """;
    String mixSrc =
        """
        package q;
        public class Mix {
          private static void unrelated(Optional x) {}
          private Mix(Optional x) {}
          public Mix() {}
          public int pick(String s) { return 5; }
        }
        """;
    String uncheckedPkgSrc =
        """
        package q;
        public class UncheckedPkg {
          void pick(Optional x) {}
          public int pick(String s) { return 5; }
        }
        """;
    String uncheckedCtorSrc =
        """
        package q;
        public class UncheckedCtor {
          UncheckedCtor(Optional x) {}
          public UncheckedCtor(String s) {}
        }
        """;
    String nonInheritedBaseSrc =
        """
        package q;
        public class NonInheritedBase {
          void pkgPick(Optional x) {}
          protected void protPick(Optional x) {}
        }
        """;
    String crossSubSrc =
        """
        package r;
        public class CrossMissingSub extends q.NonInheritedBase {
          public int pkgPick(String s) { return 1; }
          public int protPick(String s) { return 2; }
        }
        """;
    String inapplicableSrc =
        """
        package q;
        public class InapplicableOverloads {
          private void unrelated(Optional x) {}
          private InapplicableOverloads(Optional x) {}
          public InapplicableOverloads() {}
          InapplicableOverloads(int i) {}
          public int pick(String s) { return 5; }
          int pick(int i) { return 7; }
          int pick() { return 8; }
          public int pickStr(String s) { return 5; }
          int pickStr(String... xs) { return 7; }
          public int pickVar(String... xs) { return 5; }
          int pickVar(int... xs) { return 7; }
          public int pickVarArity(String... xs) { return 5; }
          int pickVarArity(int a, int... xs) { return 7; }
          public int pickBoxed(Integer x) { return 5; }
          int pickBoxed(String s) { return 7; }
          public int pickNull(Integer x) { return 5; }
          int pickNull(int x) { return 7; }
          public int take(Integer i, String... s) { return 5; }
          int take(int i) { return 7; }
          public int pickPacked(String... xs) { return 5; }
          int pickPacked(Object[] xs) { return 7; }
          public int pickPackedOnly(String... xs) { return 5; }
          int pickPackedOnly(int... xs) { return 7; }
        }
        """;
    String inapplicableVarCtorSrc =
        """
        package q;
        public class InapplicableVarCtor {
          private InapplicableVarCtor(Optional x) {}
          public InapplicableVarCtor(String... xs) {}
          InapplicableVarCtor(int... xs) {}
        }
        """;
    String shadowWithMissingSrc =
        """
        package q;
        public class ShadowWithMissing {
          private void unrelated(Optional x) {}
          public int pick(CharSequence s) { return 1; }
          int pick(String s) { return 7; }
        }
        """;
    String shadowNoMissingSrc =
        """
        package q;
        public class ShadowNoMissing {
          public int pick(CharSequence s) { return 1; }
          int pick(String s) { return 7; }
        }
        """;
    CompileResult cr =
        JavaSourceCompiler.compile(
            List.of(
                new GeneratedJava("q", "Optional", optSrc),
                new GeneratedJava("q", "Mix", mixSrc),
                new GeneratedJava("q", "UncheckedPkg", uncheckedPkgSrc),
                new GeneratedJava("q", "UncheckedCtor", uncheckedCtorSrc),
                new GeneratedJava("q", "NonInheritedBase", nonInheritedBaseSrc),
                new GeneratedJava("r", "CrossMissingSub", crossSubSrc),
                new GeneratedJava("q", "InapplicableOverloads", inapplicableSrc),
                new GeneratedJava("q", "InapplicableVarCtor", inapplicableVarCtorSrc),
                new GeneratedJava("q", "ShadowWithMissing", shadowWithMissingSrc),
                new GeneratedJava("q", "ShadowNoMissing", shadowNoMissingSrc)),
            tempDir,
            List.of());
    assertTrue(cr.success(), () -> "Compile failed: " + cr.diagnostics());
    Files.delete(tempDir.resolve("q/Optional.class"));

    try (ClasspathResolver resolver = ClasspathResolver.create(List.of(tempDir))) {
      Class<?> mix = resolver.resolveClass("q.Mix").orElseThrow();
      Class<?> uncheckedPkg = resolver.resolveClass("q.UncheckedPkg").orElseThrow();
      Class<?> uncheckedCtor = resolver.resolveClass("q.UncheckedCtor").orElseThrow();
      Class<?> crossSub = resolver.resolveClass("r.CrossMissingSub").orElseThrow();
      Class<?> inapplicable = resolver.resolveClass("q.InapplicableOverloads").orElseThrow();
      Class<?> inapplicableVarCtor = resolver.resolveClass("q.InapplicableVarCtor").orElseThrow();
      Class<?> shadowWithMissing = resolver.resolveClass("q.ShadowWithMissing").orElseThrow();
      Class<?> shadowNoMissing = resolver.resolveClass("q.ShadowNoMissing").orElseThrow();
      var alpha = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA);
      var intArg = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.INT_32);
      var nullArg = ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.NULL_LITERAL);

      // Absent private signature type does not block public pick(String) or public NEW().
      var mixSamePkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "pick", false, List.of(alpha), "q"));
      assertEquals(mix.getMethod("pick", String.class), mixSamePkg.executable());
      var mixOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(mix, "pick", false, List.of(alpha), "other"));
      assertEquals(mix.getMethod("pick", String.class), mixOtherPkg.executable());
      var mixCtorSamePkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(), "q"));
      assertEquals(mix.getConstructor(), mixCtorSamePkg.executable());
      var mixCtorOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(mix, List.of(), "other"));
      assertEquals(mix.getConstructor(), mixCtorOtherPkg.executable());

      // Accessible non-public overload with matching name fails closed with diagnostic.
      var pkgFail =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(uncheckedPkg, "pick", false, List.of(alpha), "q"));
      assertTrue(
          pkgFail.reason().contains("missing dependency")
              && pkgFail.reason().contains("q/Optional"),
          pkgFail.reason());
      var pkgOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(uncheckedPkg, "pick", false, List.of(alpha), "other"));
      assertEquals(uncheckedPkg.getMethod("pick", String.class), pkgOtherPkg.executable());
      var ctorFail =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveConstructor(uncheckedCtor, List.of(alpha), "q"));
      assertTrue(
          ctorFail.reason().contains("missing dependency")
              && ctorFail.reason().contains("q/Optional"),
          ctorFail.reason());
      var ctorOtherPkg =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveConstructor(uncheckedCtor, List.of(alpha), "other"));
      assertEquals(uncheckedCtor.getConstructor(String.class), ctorOtherPkg.executable());

      // Non-inherited package-private overload is excluded; protected overload still fails closed.
      var nonInheritedOk =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.Found.class,
              resolver.resolveMethod(crossSub, "pkgPick", false, List.of(alpha), "q"));
      assertEquals(crossSub.getMethod("pkgPick", String.class), nonInheritedOk.executable());
      var protFail =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(crossSub, "protPick", false, List.of(alpha), "q"));
      assertTrue(
          protFail.reason().contains("missing dependency")
              && protFail.reason().contains("q/Optional"),
          protFail.reason());

      // Provably inapplicable non-public overloads (wrong arity, incompatible types, varargs,
      // boxing, typed null) do not trigger missing-dependency failure.
      assertEquals(
          inapplicable.getConstructor(),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveConstructor(inapplicable, List.of(), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pick", String.class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pick", false, List.of(alpha), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickStr", String.class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pickStr", false, List.of(alpha), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickVar", String[].class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pickVar", false, List.of(alpha), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickVarArity", String[].class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pickVarArity", false, List.of(), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickBoxed", Integer.class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pickBoxed", false, List.of(intArg), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickNull", Integer.class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(inapplicable, "pickNull", false, List.of(nullArg), "q"))
              .executable());
      assertEquals(
          inapplicable.getMethod("pickPackedOnly", String[].class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(
                      inapplicable, "pickPackedOnly", false, List.of(nullArg), "q"))
              .executable());
      assertEquals(
          inapplicableVarCtor.getConstructor(String[].class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveConstructor(inapplicableVarCtor, List.of(alpha), "q"))
              .executable());

      // Potential competitors (0-arg varargs, unboxing, packed String[] vs Object[], ctor varargs,
      // and pick(CharSequence) vs package-private pick(String)) still fail closed.
      for (var fail :
          List.of(
              resolver.resolveMethod(inapplicable, "pickVar", false, List.of(), "q"),
              resolver.resolveMethod(inapplicable, "pickNull", false, List.of(intArg), "q"),
              resolver.resolveMethod(inapplicable, "take", false, List.of(nullArg), "q"),
              resolver.resolveMethod(inapplicable, "pickPacked", false, List.of(nullArg), "q"),
              resolver.resolveConstructor(inapplicableVarCtor, List.of(), "q"),
              resolver.resolveMethod(shadowWithMissing, "pick", false, List.of(alpha), "q"))) {
        var nf = assertInstanceOf(ClasspathResolver.ResolveResult.NotFound.class, fail);
        assertTrue(
            nf.reason().contains("missing dependency") && nf.reason().contains("q/Optional"),
            nf.reason());
      }
      assertEquals(
          shadowWithMissing.getMethod("pick", CharSequence.class),
          assertInstanceOf(
                  ClasspathResolver.ResolveResult.Found.class,
                  resolver.resolveMethod(shadowWithMissing, "pick", false, List.of(alpha), "other"))
              .executable());
      var shadowControl =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(shadowNoMissing, "pick", false, List.of(alpha), "q"));
      assertTrue(shadowControl.reason().contains("shadowed in Java"), shadowControl.reason());

      // Uninspectable class bytes fail closed rather than silently skipping possible shadows.
      Files.delete(tempDir.resolve("q/Mix.class"));
      var missingBytes =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveMethod(mix, "pick", false, List.of(alpha), "q"));
      assertTrue(
          missingBytes.reason().contains("missing dependency")
              && missingBytes.reason().contains("q/Optional"),
          missingBytes.reason());
      var missingCtorBytes =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              resolver.resolveConstructor(mix, List.of(), "q"));
      assertTrue(
          missingCtorBytes.reason().contains("missing dependency")
              && missingCtorBytes.reason().contains("q/Optional"),
          missingCtorBytes.reason());
    }
  }

  @Test
  void resolvesMultiReleaseJarAgainstTargetReleaseWithoutAffectingHostView(@TempDir Path tempDir)
      throws Exception {
    int hostFeature = Runtime.version().feature();
    int targetRelease =
        hostFeature > JavaSourceCompiler.TARGET_RELEASE
            ? JavaSourceCompiler.TARGET_RELEASE
            : hostFeature - 1;
    Path baseCls = tempDir.resolve("mr-base");
    Path newerCls = tempDir.resolve("mr-newer");
    Path fbCls = tempDir.resolve("mr-fb");
    Path realDir = Files.createDirectories(tempDir.resolve("real"));
    Path lookupDir = realDir;
    try {
      lookupDir = Files.createSymbolicLink(tempDir.resolve("sym"), realDir);
    } catch (UnsupportedOperationException | java.io.IOException | SecurityException ignored) {
      // Fall back to realDir when symlinks are unavailable (e.g., restricted Windows runners).
    }

    var javac = javax.tools.ToolProvider.getSystemJavaCompiler();
    assertNotNull(javac);
    compileForRelease(
        javac,
        baseCls,
        21,
        "q/Mix.java",
        "package q; public class Mix { public int pick(CharSequence s) { return 1; } int pick(String s) { return 2; } }");
    compileForRelease(
        javac,
        baseCls,
        21,
        "q/SealedSibling.java",
        "package q; public class SealedSibling { public int value() { return 7; } }");
    compileForRelease(
        javac,
        newerCls,
        hostFeature,
        "q/Mix.java",
        "package q; public class Mix { public int pick(CharSequence s) { return 1; } }");
    compileForRelease(
        javac,
        newerCls,
        hostFeature,
        "r/OnlyNewer.java",
        "package r; public class OnlyNewer { public int value() { return 25; } }");
    compileForRelease(
        javac,
        fbCls,
        21,
        "r/OnlyNewer.java",
        "package r; public class OnlyNewer { public int value() { return 21; } }");
    compileForRelease(
        javac, fbCls, 21, "q/SealedConflict.java", "package q; public class SealedConflict {}");

    Path mixJar = realDir.resolve("mix.jar");
    var mf = new java.util.jar.Manifest();
    mf.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
    mf.getMainAttributes().put(new java.util.jar.Attributes.Name("Multi-Release"), "true");
    var qAttrs = new java.util.jar.Attributes();
    qAttrs.put(java.util.jar.Attributes.Name.SEALED, "true");
    mf.getEntries().put("q/", qAttrs);
    try (var jos = new java.util.jar.JarOutputStream(Files.newOutputStream(mixJar), mf)) {
      writeJarEntry(jos, "q/Mix.class", baseCls.resolve("q/Mix.class"));
      writeJarEntry(jos, "q/SealedSibling.class", baseCls.resolve("q/SealedSibling.class"));
      writeJarEntry(
          jos,
          "META-INF/versions/" + hostFeature + "/q/Mix.class",
          newerCls.resolve("q/Mix.class"));
      writeJarEntry(
          jos,
          "META-INF/versions/" + hostFeature + "/r/OnlyNewer.class",
          newerCls.resolve("r/OnlyNewer.class"));
    }

    Path fbJar = realDir.resolve("fallback.jar");
    try (var jos = new java.util.jar.JarOutputStream(Files.newOutputStream(fbJar))) {
      writeJarEntry(jos, "r/OnlyNewer.class", fbCls.resolve("r/OnlyNewer.class"));
      writeJarEntry(jos, "q/SealedConflict.class", fbCls.resolve("q/SealedConflict.class"));
    }

    Path wrapJar = realDir.resolve("wrap.jar");
    var wrapMf = new java.util.jar.Manifest();
    wrapMf.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
    wrapMf
        .getMainAttributes()
        .put(java.util.jar.Attributes.Name.CLASS_PATH, "mix.jar fallback.jar");
    try (var jos = new java.util.jar.JarOutputStream(Files.newOutputStream(wrapJar), wrapMf)) {}

    Path lookupWrap = lookupDir.resolve("wrap.jar");
    Path lookupMix = lookupDir.resolve("mix.jar");
    Path lookupFallback = lookupDir.resolve("fallback.jar");
    var strArg = List.of(ClasspathResolver.CobolArg.of(ClasspathResolver.CobolArgKind.ALPHA));

    // Host view sees the newer multi-release entry and does not see base shadowing.
    try (ClasspathResolver hostResolver = ClasspathResolver.create(List.of(lookupWrap))) {
      Class<?> mix = hostResolver.resolveClass("q.Mix").orElseThrow();
      assertInstanceOf(
          ClasspathResolver.ResolveResult.Found.class,
          hostResolver.resolveMethod(mix, "pick", false, strArg, "q"));
      Class<?> onlyNewer = hostResolver.resolveClass("r.OnlyNewer").orElseThrow();
      assertEquals(
          25,
          onlyNewer.getMethod("value").invoke(onlyNewer.getDeclaredConstructor().newInstance()));
      assertTrue(hostResolver.loadedDependencyPaths().contains(lookupMix));
      assertFalse(hostResolver.loadedDependencyPaths().contains(lookupFallback));
    }

    // Target view sees base q.Mix, preserves sealed package q/ across MR and ordinary classes,
    // skips newer-only entries to reach fallback.jar, keeps isolation/origin, and returns base
    // bytes from getResourceAsStream.
    byte[] expectedBaseBytes = Files.readAllBytes(baseCls.resolve("q/Mix.class"));
    try (ClasspathResolver targetResolver =
        ClasspathResolver.create(List.of(lookupWrap), targetRelease)) {
      assertTrue(targetResolver.resolveClass("dev.cblang.diagnostic.Severity").isEmpty());
      Class<?> mix = targetResolver.resolveClass("q.Mix").orElseThrow();
      var shadow =
          assertInstanceOf(
              ClasspathResolver.ResolveResult.NotFound.class,
              targetResolver.resolveMethod(mix, "pick", false, strArg, "q"));
      assertTrue(shadow.reason().contains("shadowed in Java"), shadow.reason());

      try (var in = mix.getResourceAsStream("/q/Mix.class")) {
        assertNotNull(in);
        assertArrayEquals(expectedBaseBytes, in.readAllBytes());
      }

      Class<?> sibling = targetResolver.resolveClass("q.SealedSibling").orElseThrow();
      assertEquals(
          7, sibling.getMethod("value").invoke(sibling.getDeclaredConstructor().newInstance()));
      assertThrows(SecurityException.class, () -> targetResolver.resolveClass("q.SealedConflict"));

      Class<?> onlyNewer = targetResolver.resolveClass("r.OnlyNewer").orElseThrow();
      assertEquals(
          21,
          onlyNewer.getMethod("value").invoke(onlyNewer.getDeclaredConstructor().newInstance()));
      assertTrue(targetResolver.loadedDependencyPaths().contains(lookupMix));
      assertTrue(targetResolver.loadedDependencyPaths().contains(lookupFallback));
    }
  }

  private static void compileForRelease(
      javax.tools.JavaCompiler javac, Path outDir, int release, String relPath, String source)
      throws Exception {
    Path srcFile = outDir.resolveSibling(outDir.getFileName() + "-src").resolve(relPath);
    Files.createDirectories(srcFile.getParent());
    Files.createDirectories(outDir);
    Files.writeString(srcFile, source);
    int rc =
        javac.run(
            null,
            null,
            null,
            "--release",
            Integer.toString(release),
            "-d",
            outDir.toString(),
            srcFile.toString());
    assertEquals(0, rc, "javac failed for " + relPath + " release " + release);
  }

  private static void writeJarEntry(java.util.jar.JarOutputStream jos, String name, Path file)
      throws Exception {
    jos.putNextEntry(new java.util.jar.JarEntry(name));
    jos.write(Files.readAllBytes(file));
    jos.closeEntry();
  }

  private static ClasspathResolver.CobolArg nestedArg(
      ClasspathResolver resolver, String nestedName) {
    return ClasspathResolver.CobolArg.objectRef(
        resolver.resolveClass("com.acme.bounds." + nestedName).orElseThrow());
  }

  private static void assertStaticMethod(
      ClasspathResolver resolver,
      Class<?> api,
      String name,
      List<ClasspathResolver.CobolArg> args,
      Class<?>... expectedParams)
      throws NoSuchMethodException {
    var found =
        assertInstanceOf(
            ClasspathResolver.ResolveResult.Found.class,
            resolver.resolveMethod(api, name, true, args));
    assertEquals(api.getMethod(name, expectedParams), found.executable());
  }
}
