package io.viki.jsonm;

/** JSON null, distinct from a missing key or a loader miss. */
public enum JsonNull {
  INSTANCE;

  @Override public String toString() {
    return "null";
  }
}
