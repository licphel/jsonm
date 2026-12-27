package io.viki.jsonm;

/** Decodes an owned JSON tree. Shared decoders must support concurrent calls. */
@FunctionalInterface
public interface Decoder<T> {
  T decode(Object value);
}
