package io.viki.jsonm;

import java.util.Map;
import java.util.function.Function;

/** Immutable partial expansion. Concurrent evaluation requires thread-safe loaders. */
public final class JsonmTemplate {
  private final boolean constant;
  private final Function<Map<String, ?>, Object> evaluator;

  JsonmTemplate(boolean constant, Function<Map<String, ?>, Object> evaluator) {
    this.constant = constant;
    this.evaluator = evaluator;
  }

  public boolean isConstant() {
    return constant;
  }

  /** Return an owned tree. Names bound during preparation take precedence. */
  public Object evaluate(Map<String, ?> environment) {
    return evaluator.apply(environment);
  }

  public <T> T decode(Map<String, ?> environment, Decoder<T> decoder) {
    return decoder.decode(evaluate(environment));
  }
}
