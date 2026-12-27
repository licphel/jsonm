package io.viki.jsonm;

import java.io.Serial;

/** Missing lookup distinct from a type error when evaluating a fallback. */
final class MissingValue extends IllegalArgumentException {
  @Serial
  private static final long serialVersionUID = 2026122700L;

  MissingValue(String message) {
    super(message);
  }
}
