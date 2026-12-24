package dev.cblang.runtime.call;

import dev.cblang.runtime.config.CblRuntimeContext;
import java.util.Optional;

/** {@link java.util.ServiceLoader} SPI for exposing COBOL-callable subprograms programmatically. */
public interface CblSubprogramProvider {
  /**
   * Attempts to resolve a subprogram by canonical uppercase {@code PROGRAM-ID}.
   *
   * @param canonicalProgramId uppercase, trimmed {@code PROGRAM-ID}
   * @param context active run-unit context
   * @return resolved subprogram instance, or empty if this provider does not supply it
   */
  Optional<CblSubprogram> resolve(String canonicalProgramId, CblRuntimeContext context);
}
