package io.viki.jsonm;

/** Converts a host value to a JSON tree. Shared encoders must support concurrent calls. */
@FunctionalInterface
public interface Encoder<T> {
  Object encode(T value);
}
