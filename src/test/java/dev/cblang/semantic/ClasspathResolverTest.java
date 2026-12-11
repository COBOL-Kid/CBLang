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
}
