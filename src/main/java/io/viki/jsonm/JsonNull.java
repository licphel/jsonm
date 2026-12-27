package io.viki.jsonm;

/** JSON null, distinct from a missing key or a loader miss. */
public enum JsonNull {
  /** Represents JSON {@code null} without conflating it with a missing value. */
  INSTANCE;

  @Override
  public String toString() {
    return "null";
  }
}
