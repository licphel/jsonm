package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

/** Return null on a miss. Throw on malformed content. Shared loaders must support concurrent reads. */
@FunctionalInterface
public interface ModuleLoader {
  Jsonm.@Nullable Source load(String name);
}
