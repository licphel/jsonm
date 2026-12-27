package io.viki.jsonm;

import java.io.Serial;

/** Internal signal only during preparation. Other errors must still reach the caller. */
final class DeferredInput extends RuntimeException {
  @Serial
  private static final long serialVersionUID = 2026122700L;

  DeferredInput() {
    super(null, null, false, false);
  }
}
