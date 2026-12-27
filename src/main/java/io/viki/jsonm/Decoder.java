package io.viki.jsonm;

/**
 * Decodes an owned JSON tree. Shared decoders must support concurrent calls.
 *
 * @param <T> decoded object type
 */
@FunctionalInterface
public interface Decoder<T> {
  /**
   * Converts one JSON value into the decoder's host representation.
   *
   * @param value the owned JSON value to convert
   * @return the decoded host value
   */
  T decode(Object value);
}
