package dev.cblang.runtime.call;

import dev.cblang.runtime.config.CblRuntimeContext;
import dev.cblang.runtime.data.CblStopRun;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Class-based subprogram inspection, instantiation, and reflective adapter for minimal COBOL
 * programs (without {@link CblSubprogram}) across Tiers 3, 4, and 6.
 */
final class ReflectiveSubprogramAdapter implements CblSubprogram {
  private final String programId;
  private final Object target;
  private final CblRuntimeContext context;
  private final ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective;
  private final Method runMethod;
  private final Method getReturnCodeMethod;
  private final Method closeAllMethod;

  ReflectiveSubprogramAdapter(
      String programId,
      Object target,
      CblRuntimeContext context,
      ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective) {
    this.programId = programId;
    this.target = target;
    this.context = context;
    this.activeReflective = activeReflective;
    Class<?> cls = target.getClass();
    try {
      Method m = cls.getMethod("run");
      if (Modifier.isStatic(m.getModifiers())) {
        throw new CblCallException(
            "Program class '"
                + cls.getName()
                + "' does not implement CblSubprogram or public instance run()");
      }
      this.runMethod = m;
    } catch (NoSuchMethodException e) {
      throw new CblCallException(
          "Program class '" + cls.getName() + "' does not implement CblSubprogram or public run()",
          e);
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException("Failed to inspect program class '" + cls.getName() + "'", e);
    }
    Method rc = null;
    try {
      rc = cls.getMethod("getReturnCode");
    } catch (NoSuchMethodException ignored) {
      // Optional on hand-written classes.
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException("Failed to inspect program class '" + cls.getName() + "'", e);
    }
    this.getReturnCodeMethod = rc;

    Method closeAll = null;
    if (!(target instanceof AutoCloseable)) {
      try {
        Method m = cls.getDeclaredMethod("_cblCloseAll");
        if (m.getParameterCount() == 0 && m.trySetAccessible()) {
          closeAll = m;
        }
      } catch (NoSuchMethodException ignored) {
        // Minimal programs without files have no _cblCloseAll().
      } catch (LinkageError | RuntimeException e) {
        if (e instanceof CblCallException ce) {
          throw ce;
        }
        throw new CblCallException("Failed to inspect program class '" + cls.getName() + "'", e);
      }
    }
    this.closeAllMethod = closeAll;
  }

  static CblSubprogram instantiateByClassName(
      String canonicalKey,
      String fqcn,
      List<ClassLoader> loaders,
      CblRuntimeContext context,
      ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective) {
    Class<?> cls = tryLoadClass(fqcn, loaders, false);
    if (cls == null) {
      throw new CblCallException(
          "Program '" + canonicalKey + "' mapped to class '" + fqcn + "', which was not found");
    }
    if (!isCallableProgramClass(cls)) {
      throw new CblCallException(
          "Program class '" + cls.getName() + "' does not implement CblSubprogram or public run()");
    }
    return instantiateFromClass(canonicalKey, cls, context, activeReflective);
  }

  static Class<?> tryLoadClass(String fqcn, List<ClassLoader> loaders, boolean initialize) {
    for (ClassLoader loader : loaders) {
      try {
        return Class.forName(fqcn, initialize, loader);
      } catch (ClassNotFoundException ignored) {
        // Try next loader.
      } catch (LinkageError | RuntimeException e) {
        if (e instanceof CblCallException ce) {
          throw ce;
        }
        throw new CblCallException("Failed to load program class '" + fqcn + "'", e);
      }
    }
    return null;
  }

  static boolean isCallableProgramClass(Class<?> cls) {
    if (cls.isInterface()
        || Modifier.isAbstract(cls.getModifiers())
        || !isAccessibleProgramClass(cls)) {
      return false;
    }
    if (CblSubprogram.class.isAssignableFrom(cls)) {
      return true;
    }
    try {
      Method runMethod = cls.getMethod("run");
      return !Modifier.isStatic(runMethod.getModifiers());
    } catch (NoSuchMethodException e) {
      return false;
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException("Failed to inspect program class '" + cls.getName() + "'", e);
    }
  }

  private static boolean isAccessibleProgramClass(Class<?> cls) {
    String adapterPackage = ReflectiveSubprogramAdapter.class.getPackageName();
    try {
      for (Class<?> cur = cls; cur != null; cur = cur.getEnclosingClass()) {
        int mods = cur.getModifiers();
        if (Modifier.isPublic(mods)) {
          continue;
        }
        if (Modifier.isPrivate(mods)) {
          return false;
        }
        if (!adapterPackage.equals(cur.getPackageName())) {
          return false;
        }
      }
      return true;
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException("Failed to inspect program class '" + cls.getName() + "'", e);
    }
  }

  static CblSubprogram instantiateFromClass(
      String canonicalKey,
      Class<?> cls,
      CblRuntimeContext context,
      ThreadLocal<IdentityHashMap<Object, Integer>> activeReflective) {
    if (!isAccessibleProgramClass(cls)) {
      throw new CblCallException(
          "Program class '" + cls.getName() + "' is not publicly accessible");
    }
    Constructor<?> ctxCtor = null;
    try {
      ctxCtor = cls.getConstructor(CblRuntimeContext.class);
    } catch (NoSuchMethodException ignored) {
      // Fall back to public no-arg constructor below.
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException(
          "Failed to inspect constructors of program '"
              + canonicalKey
              + "' ("
              + cls.getName()
              + ")",
          e);
    }
    Constructor<?> noArg = null;
    if (ctxCtor == null) {
      try {
        noArg = cls.getConstructor();
      } catch (NoSuchMethodException e) {
        throw new CblCallException(
            "Program class '"
                + cls.getName()
                + "' has no public (CblRuntimeContext) or no-arg constructor",
            e);
      } catch (LinkageError | RuntimeException e) {
        if (e instanceof CblCallException ce) {
          throw ce;
        }
        throw new CblCallException(
            "Failed to inspect constructors of program '"
                + canonicalKey
                + "' ("
                + cls.getName()
                + ")",
            e);
      }
    }

    // Initialize only after verifying a callable constructor exists so unrelated same-package
    // classes/enums never execute <clinit>, while <clinit> failures still surface consistently.
    try {
      Class.forName(cls.getName(), true, cls.getClassLoader());
    } catch (ClassNotFoundException ignored) {
      // Already loaded; constructor invocation below will also initialize if needed.
    } catch (LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException("Failed to load program class '" + cls.getName() + "'", e);
    }

    Object instance;
    try {
      instance = ctxCtor != null ? ctxCtor.newInstance(context) : noArg.newInstance();
    } catch (InvocationTargetException e) {
      throw unwrapConstructorException(canonicalKey, cls, e);
    } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException(
          "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", e);
    }

    if (instance instanceof CblSubprogram sub) {
      return sub;
    }
    return new ReflectiveSubprogramAdapter(canonicalKey, instance, context, activeReflective);
  }

  private static CblCallException unwrapConstructorException(
      String canonicalKey, Class<?> cls, InvocationTargetException e) {
    Throwable cause = e.getCause();
    if (cause instanceof CblCallException ce) {
      return ce;
    }
    if (cause instanceof Error err && !(cause instanceof LinkageError)) {
      throw err;
    }
    return new CblCallException(
        "Failed to construct program '" + canonicalKey + "' (" + cls.getName() + ")", cause);
  }

  @Override
  public String programId() {
    return programId;
  }

  @Override
  public Object invoke(CblArg[] args, boolean hasReturning) {
    boolean hasValidTrailingReturnSlot =
        hasReturning && args != null && args.length == 1 && args[0] instanceof CblArg.Reference;
    if (args != null && args.length > 0 && !hasValidTrailingReturnSlot) {
      throw new CblLinkageException(
          "Program '" + programId + "' does not declare PROCEDURE DIVISION USING parameters");
    }
    IdentityHashMap<Object, Integer> activeMap = activeReflective.get();
    if (activeMap == null) {
      activeMap = new IdentityHashMap<>();
      activeReflective.set(activeMap);
    }
    activeMap.merge(target, 1, Integer::sum);
    try {
      runMethod.invoke(target);
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause();
      if (cause instanceof CblExitProgram) {
        return syncAndReadReturnCode(hasReturning);
      }
      if (cause instanceof CblStopRun stop) {
        syncAndReadReturnCode(false);
        throw stop;
      }
      if (cause instanceof CblCallException ce) {
        throw ce.markPostEntry();
      }
      if (cause instanceof CblLinkageException le) {
        throw le.markPostEntry();
      }
      if (cause instanceof RuntimeException re) {
        throw re;
      }
      if (cause instanceof Error err) {
        throw err;
      }
      throw new CblCallException("Subprogram '" + programId + "' threw checked exception", cause)
          .markPostEntry();
    } catch (IllegalAccessException e) {
      throw new CblCallException("Cannot invoke run() on '" + programId + "'", e);
    } finally {
      int remaining = activeMap.getOrDefault(target, 1) - 1;
      if (remaining <= 0) {
        activeMap.remove(target);
        if (activeMap.isEmpty()) {
          activeReflective.remove();
        }
      } else {
        activeMap.put(target, remaining);
      }
    }
    return syncAndReadReturnCode(hasReturning);
  }

  private Object syncAndReadReturnCode(boolean hasReturning) {
    if (getReturnCodeMethod == null) {
      return hasReturning ? 0L : null;
    }
    Object rc = readReturnCode();
    if (rc instanceof Number n) {
      context.setReturnCode(n.intValue());
    }
    return hasReturning ? rc : null;
  }

  private Object readReturnCode() {
    if (getReturnCodeMethod == null) {
      return 0L;
    }
    try {
      Object res = getReturnCodeMethod.invoke(target);
      if (res instanceof Number n) {
        return n.longValue();
      }
      return res;
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause();
      if (cause instanceof CblCallException ce) {
        throw ce.markPostEntry();
      }
      if (cause instanceof CblLinkageException le) {
        throw le.markPostEntry();
      }
      if (cause instanceof RuntimeException re) {
        throw re;
      }
      if (cause instanceof Error err) {
        throw err;
      }
      throw new CblCallException(
              "Subprogram '" + programId + "' getReturnCode() threw checked exception", cause)
          .markPostEntry();
    } catch (ReflectiveOperationException e) {
      return 0L;
    }
  }

  @Override
  public void closeFiles() {
    if (target instanceof AutoCloseable ac) {
      try {
        ac.close();
      } catch (Exception ignored) {
        // Best-effort cleanup.
      }
      return;
    }
    if (closeAllMethod == null) {
      return;
    }
    try {
      closeAllMethod.invoke(target);
    } catch (ReflectiveOperationException ignored) {
      // Best-effort cleanup.
    }
  }
}
