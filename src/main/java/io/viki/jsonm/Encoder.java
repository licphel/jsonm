package io.viki.jsonm;

/**
 * Converts a host value to a JSON tree. Shared encoders must support concurrent calls.
 *
 * @param <T> encoded object type
 */
@FunctionalInterface
public interface Encoder<T> {
  /**
   * Converts a host value into a JSON-compatible value tree.
   *
   * @param value the host value to encode
   * @return the JSON-compatible value tree
   */
  Object encode(T value);
}
