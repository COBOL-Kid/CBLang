package dev.cblang.semantic;

import static org.junit.jupiter.api.Assertions.*;

import dev.cblang.codegen.GeneratedJava;
import dev.cblang.compiler.CompileResult;
import dev.cblang.compiler.JavaSourceCompiler;
import java.lang.reflect.Method;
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
      assertEquals(1, pathFound.fixedParamCount());

      Class<?> filesCls = resolver.resolveClass("java.nio.file.Files").orElseThrow();
      ClasspathResolver.ResolveResult exists =
          resolver.resolveMethod(
              filesCls, "exists", true, List.of(ClasspathResolver.CobolArg.objectRef(pathCls)));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, exists);
      Method existsMethod = (Method) ((ClasspathResolver.ResolveResult.Found) exists).executable();
      assertEquals(boolean.class, existsMethod.getReturnType());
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
      assertEquals(0, makeVar0Found.fixedParamCount());
      assertEquals(pubItem, ((Method) makeVar0Found.executable()).getReturnType());

      ClasspathResolver.ResolveResult makeVar2 =
          resolver.resolveMethod(subMaker, "makeVar", false, List.of(alphaArg, alphaArg));
      assertInstanceOf(ClasspathResolver.ResolveResult.Found.class, makeVar2);
      ClasspathResolver.ResolveResult.Found makeVar2Found =
          (ClasspathResolver.ResolveResult.Found) makeVar2;
      assertTrue(makeVar2Found.usedVarArgs());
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
}
