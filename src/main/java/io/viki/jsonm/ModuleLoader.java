package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

/**
 * Resolves document identifiers to compiled sources. Return {@code null} when an identifier is not
 * handled, and report malformed resources with an exception. A loader shared between expansions
 * must support concurrent reads.
 */
@FunctionalInterface
public interface ModuleLoader {
  /**
   * Loads a compiled document when this provider recognizes its identifier.
   *
   * @param name the requested document identifier
   * @return the compiled source, or {@code null} when this provider has no matching document
   */
  Jsonm.@Nullable Source load(String name);
}
