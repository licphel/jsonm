package io.viki.jsonm;

import java.util.Map;

/**
 * Immutable, thread-safe scalar expression. Bindings are flat names (including dotted names)
 * with Integer, Float, Double, Boolean or String values. No document or resource access.
 */
public final class JsonmExpression {
  private final EnvExpression root;

  private JsonmExpression(EnvExpression root) {
    this.root = root;
  }

  /** Parse without specializing, so the same expression can serve multiple environments. */
  public static JsonmExpression compile(String text) {
    return new JsonmExpression(new Parser(text, true).condition());
  }

  /** Substitute known variables in O(nodes). Bound names cannot be overridden later. */
  public JsonmExpression bind(Map<String, ?> known) {
    known.forEach(Jsonm::validateBinding);
    return new JsonmExpression(root.fold(known));
  }

  public boolean isConstant() {
    return root instanceof EnvExpression.Literal;
  }

  /** Evaluate the remaining expression. Invalid operations fail only on an executed path. */
  public Object evaluate(Map<String, ?> variables) {
    if (root instanceof EnvExpression.Literal literal) return literal.scalar();
    variables.forEach(Jsonm::validateBinding);
    return root.value(new EnvExpression.Context(null, variables, Map.of()));
  }
}
