package dev.cblang.runtime.call;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.ref.SoftReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Tier 5 {@code META-INF/services/dev.cblang.runtime.call.CblSubprogramProvider} discovery and
 * per-registry weak caching.
 *
 * <p>Service descriptor files are parsed directly into {@code List<String>} provider class names so
 * {@link WeakHashMap} values never strongly retain a {@link ClassLoader}, {@code ServiceLoader}
 * iterator, or foreign exception class.
 */
final class ProviderDiscovery {
  static final String SERVICE_RESOURCE =
      "META-INF/services/" + CblSubprogramProvider.class.getName();
  private static final int MAX_SERVICE_URLS = 10_000;

  private final Object lock = new Object();
  private final Map<ClassLoader, CachedDescriptors> providerDescriptors = new WeakHashMap<>();
  private final Map<Class<?>, ProviderInstanceCacheEntry> providerInstances = new WeakHashMap<>();

  record CachedDescriptors(List<String> providerClassNames, String discoveryErrorMessage) {}

  record ProviderInstanceCacheEntry(
      SoftReference<CblSubprogramProvider> instanceRef, String errorMessage) {}

  record Resolution(CblSubprogram subprogram, CblCallException firstLoadError) {}

  void clear() {
    synchronized (lock) {
      providerDescriptors.clear();
      providerInstances.clear();
    }
  }

  Resolution resolve(String canonicalKey, CblRuntimeContext context, List<ClassLoader> loaders) {
    Set<Class<?>> seenProviderTypes = Collections.newSetFromMap(new IdentityHashMap<>());
    CblCallException firstProviderLoadError = null;
    for (ClassLoader loader : loaders) {
      CachedDescriptors descriptors = getOrDiscoverDescriptors(loader);
      if (descriptors.discoveryErrorMessage() != null && firstProviderLoadError == null) {
        firstProviderLoadError = new CblCallException(descriptors.discoveryErrorMessage());
      }
      for (String className : descriptors.providerClassNames()) {
        Class<?> raw;
        try {
          raw = Class.forName(className, false, loader);
        } catch (ClassNotFoundException
            | RuntimeException
            | ServiceConfigurationError
            | LinkageError e) {
          if (firstProviderLoadError == null) {
            firstProviderLoadError =
                (e instanceof CblCallException ce)
                    ? ce
                    : new CblCallException(
                        "Failed to load CblSubprogramProvider '" + className + "'", e);
          }
          continue;
        }
        if (!seenProviderTypes.add(raw)) {
          continue;
        }
        if (!CblSubprogramProvider.class.isAssignableFrom(raw)
            || raw.isInterface()
            || Modifier.isAbstract(raw.getModifiers())) {
          if (firstProviderLoadError == null) {
            firstProviderLoadError =
                new CblCallException(
                    "Class '" + raw.getName() + "' is not a concrete CblSubprogramProvider");
          }
          continue;
        }
        CblSubprogramProvider provider;
        try {
          provider = getOrCreateProviderInstance(raw);
        } catch (CblCallException e) {
          if (firstProviderLoadError == null) {
            firstProviderLoadError = e;
          }
          continue;
        }
        Optional<CblSubprogram> resolved;
        try {
          resolved = provider.resolve(canonicalKey, context);
        } catch (CblCallException e) {
          throw e;
        } catch (RuntimeException | ServiceConfigurationError | LinkageError e) {
          throw new CblCallException(
              "CblSubprogramProvider '"
                  + raw.getName()
                  + "' failed while resolving '"
                  + canonicalKey
                  + "': "
                  + e.getMessage(),
              e);
        }
        if (resolved != null && resolved.isPresent()) {
          return new Resolution(resolved.get(), firstProviderLoadError);
        }
      }
    }
    return new Resolution(null, firstProviderLoadError);
  }

  CachedDescriptors getOrDiscoverDescriptors(ClassLoader loader) {
    synchronized (lock) {
      CachedDescriptors cached = providerDescriptors.get(loader);
      if (cached != null) {
        return cached;
      }
    }
    CachedDescriptors discovered = discoverDescriptors(loader);
    synchronized (lock) {
      CachedDescriptors existing = providerDescriptors.putIfAbsent(loader, discovered);
      return existing != null ? existing : discovered;
    }
  }

  private static CachedDescriptors discoverDescriptors(ClassLoader loader) {
    Set<String> names = new LinkedHashSet<>();
    String firstError = null;
    Enumeration<URL> urls;
    try {
      urls = loader.getResources(SERVICE_RESOURCE);
    } catch (RuntimeException | ServiceConfigurationError | LinkageError | IOException e) {
      return new CachedDescriptors(
          List.of(), describeError("Failed to locate CblSubprogramProvider resources", e));
    }
    if (urls == null) {
      return new CachedDescriptors(List.of(), null);
    }

    Set<String> seenUrls = new HashSet<>();
    int urlCount = 0;
    try {
      while (urls.hasMoreElements()) {
        if (++urlCount > MAX_SERVICE_URLS) {
          break;
        }
        URL url = urls.nextElement();
        if (url == null || !seenUrls.add(url.toExternalForm())) {
          continue;
        }
        try {
          URLConnection conn = url.openConnection();
          conn.setUseCaches(false);
          try (InputStream in = conn.getInputStream();
              BufferedReader reader =
                  new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String parseError = parseServiceFile(reader, names);
            if (parseError != null && firstError == null) {
              firstError = parseError;
            }
          }
        } catch (RuntimeException | ServiceConfigurationError | LinkageError | IOException e) {
          if (firstError == null) {
            firstError =
                describeError("Failed to read CblSubprogramProvider resource '" + url + "'", e);
          }
        }
      }
    } catch (RuntimeException | ServiceConfigurationError | LinkageError e) {
      if (firstError == null) {
        firstError = describeError("Failed to enumerate CblSubprogramProvider resources", e);
      }
    }
    return new CachedDescriptors(List.copyOf(names), firstError);
  }

  static String parseServiceFile(BufferedReader reader, Set<String> outNames) throws IOException {
    String firstError = null;
    boolean firstLine = true;
    String line;
    while ((line = reader.readLine()) != null) {
      if (firstLine) {
        firstLine = false;
        line = CblProgramsIndex.stripLeadingBoms(line);
      }
      int comment = line.indexOf('#');
      if (comment >= 0) {
        line = line.substring(0, comment);
      }
      line = line.trim();
      if (line.isEmpty()) {
        continue;
      }
      if (!isValidProviderClassName(line)) {
        if (firstError == null) {
          firstError = "Invalid CblSubprogramProvider class name '" + line + "'";
        }
        continue;
      }
      outNames.add(line);
    }
    return firstError;
  }

  private static boolean isValidProviderClassName(String name) {
    int n = name.length();
    if (n == 0) {
      return false;
    }
    int cp = name.codePointAt(0);
    if (!Character.isJavaIdentifierStart(cp)) {
      return false;
    }
    int i = Character.charCount(cp);
    boolean expectSegmentStart = false;
    while (i < n) {
      cp = name.codePointAt(i);
      if (cp == '.') {
        if (expectSegmentStart) {
          return false;
        }
        expectSegmentStart = true;
      } else if (expectSegmentStart) {
        if (!Character.isJavaIdentifierStart(cp)) {
          return false;
        }
        expectSegmentStart = false;
      } else if (!Character.isJavaIdentifierPart(cp)) {
        return false;
      }
      i += Character.charCount(cp);
    }
    return !expectSegmentStart;
  }

  CblSubprogramProvider getOrCreateProviderInstance(Class<?> type) {
    synchronized (lock) {
      ProviderInstanceCacheEntry existing = providerInstances.get(type);
      if (existing != null) {
        if (existing.errorMessage() != null) {
          throw new CblCallException(existing.errorMessage());
        }
        CblSubprogramProvider cachedProvider =
            existing.instanceRef() != null ? existing.instanceRef().get() : null;
        if (cachedProvider != null) {
          return cachedProvider;
        }
      }
    }
    CblSubprogramProvider created;
    try {
      created = instantiateProvider(type);
    } catch (CblCallException e) {
      // Cache only a sanitized error message so WeakHashMap never retains foreign Throwable types.
      String errorMessage = formatErrorMessage(e);
      synchronized (lock) {
        ProviderInstanceCacheEntry existing = providerInstances.get(type);
        boolean hasLiveInstance =
            existing != null
                && existing.instanceRef() != null
                && existing.instanceRef().get() != null;
        if (existing == null || (existing.errorMessage() == null && !hasLiveInstance)) {
          providerInstances.put(type, new ProviderInstanceCacheEntry(null, errorMessage));
        }
      }
      throw e;
    }
    synchronized (lock) {
      ProviderInstanceCacheEntry existing = providerInstances.get(type);
      if (existing != null) {
        if (existing.errorMessage() != null) {
          throw new CblCallException(existing.errorMessage());
        }
        CblSubprogramProvider cachedProvider =
            existing.instanceRef() != null ? existing.instanceRef().get() : null;
        if (cachedProvider != null) {
          return cachedProvider;
        }
      }
      providerInstances.put(
          type, new ProviderInstanceCacheEntry(new SoftReference<>(created), null));
      return created;
    }
  }

  ProviderInstanceCacheEntry getCachedInstanceEntry(Class<?> type) {
    synchronized (lock) {
      return providerInstances.get(type);
    }
  }

  void putCachedInstanceEntry(Class<?> type, ProviderInstanceCacheEntry entry) {
    synchronized (lock) {
      providerInstances.put(type, entry);
    }
  }

  private static CblSubprogramProvider instantiateProvider(Class<?> type) {
    try {
      try {
        Method factory = type.getMethod("provider");
        if (Modifier.isStatic(factory.getModifiers())
            && CblSubprogramProvider.class.isAssignableFrom(factory.getReturnType())) {
          CblSubprogramProvider instance = (CblSubprogramProvider) factory.invoke(null);
          if (instance == null) {
            throw new CblCallException(
                "CblSubprogramProvider " + type.getName() + ".provider() returned null");
          }
          return instance;
        }
      } catch (NoSuchMethodException ignored) {
        // Fall back to public no-arg constructor below.
      }
      Constructor<?> ctor = type.getConstructor();
      return (CblSubprogramProvider) ctor.newInstance();
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause();
      if (cause instanceof CblCallException ce) {
        throw ce;
      }
      if (cause instanceof Error err
          && !(cause instanceof LinkageError)
          && !(cause instanceof ServiceConfigurationError)) {
        throw err;
      }
      throw new CblCallException(
          "Failed to instantiate CblSubprogramProvider '" + type.getName() + "'", cause);
    } catch (ReflectiveOperationException
        | RuntimeException
        | LinkageError
        | ServiceConfigurationError e) {
      if (e instanceof CblCallException ce) {
        throw ce;
      }
      throw new CblCallException(
          "Failed to instantiate CblSubprogramProvider '" + type.getName() + "'", e);
    }
  }

  private static String describeError(String prefix, Throwable e) {
    String detail = e.getMessage();
    String typeName = e.getClass().getName();
    if (detail != null && !detail.isBlank()) {
      return prefix + ": " + typeName + ": " + detail;
    }
    return prefix + ": " + typeName;
  }

  private static String formatErrorMessage(CblCallException e) {
    String base =
        e.getMessage() != null ? e.getMessage() : "Failed to instantiate CblSubprogramProvider";
    Throwable cause = e.getCause();
    return cause == null ? base : describeError(base, cause);
  }
}
