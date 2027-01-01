package io.viki.jsonm;

import java.util.List;
import java.util.Map;

/** Callable confined to one expansion. A reference retains its defining scope. */
/** Callable confined to one expansion. A reference retains its defining scope. */
record Macro(int arity, Call call) {
  static Macro of(Object value) {
    if (value instanceof Macro macro) {
      return macro;
    }
    throw new IllegalArgumentException("Expected a macro reference or anonymous @define");
  }

  /** Invokes the callback with positional values and no named arguments. */
  Object apply(Object... values) {
    return call.invoke(List.of(values), Map.of());
  }

  /** Adapts a collection row to the macro's supported zero-, one-, or two-argument form. */
  Object row(Object key, Object value) {
    return switch (arity) {
      case 0 -> apply();
      case 1 -> apply(value);
      case 2 -> apply(key, value);
      default -> throw new IllegalArgumentException("Expected a macro taking (), (value) or (key, value)");
    };
  }

  @FunctionalInterface
  interface Call {
    Object invoke(List<Object> args, Map<String, Object> named);
  }
}
