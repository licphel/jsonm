package io.viki.jsonm;

import java.util.Map;
import java.util.function.Function;

/** Immutable partial expansion. Concurrent evaluation requires thread-safe loaders, functions and borrowed host values. */
public final class JsonmTemplate {
  private final boolean constant;
  private final Function<Map<String, ?>, Object> evaluator;

  JsonmTemplate(boolean constant, Function<Map<String, ?>, Object> evaluator) {
    this.constant = constant;
    this.evaluator = evaluator;
  }

  /**
   * Reports whether preparation resolved every input needed by the document.
   *
   * @return {@code true} when evaluation no longer needs runtime bindings
   */
  public boolean isConstant() {
    return constant;
  }

  /**
   * Evaluates the prepared document and returns a tree owned by this call. Names fixed during
   * preparation take precedence over runtime bindings.
   *
   * @param environment values available to unresolved expressions
   * @return the owned result tree, with borrowed opaque leaves when host values are enabled
   */
  public Object evaluate(Map<String, ?> environment) {
    return evaluator.apply(environment);
  }

  /**
   * Evaluates the prepared document and converts its result to a host value.
   *
   * @param environment values available to unresolved expressions
   * @param decoder     conversion from the evaluated JSON value to the requested host type
   * @param <T>         the decoded host type
   * @return the decoded host value
   */
  public <T> T decode(Map<String, ?> environment, Decoder<T> decoder) {
    return decoder.decode(evaluate(environment));
  }
}
