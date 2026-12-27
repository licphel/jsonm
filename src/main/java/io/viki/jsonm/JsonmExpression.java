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

  /**
   * Parses a scalar expression without fixing any environment variables.
   *
   * @param text the expression text
   * @return an immutable expression reusable with different environments
   * @throws IllegalArgumentException if the expression is malformed
   */
  public static JsonmExpression compile(String text) {
    return new JsonmExpression(new Parser(text, true).condition());
  }

  /**
   * Binds known variables while leaving other variables available for evaluation.
   *
   * @param known values to fix in the expression
   * @return a new expression with the known values substituted
   * @throws IllegalArgumentException if a binding uses an unsupported value type
   */
  public JsonmExpression bind(Map<String, ?> known) {
    known.forEach(Jsonm::validateBinding);
    return new JsonmExpression(root.fold(known));
  }

  /**
   * Reports whether all variables were resolved during compilation or binding.
   *
   * @return {@code true} when evaluation requires no environment values
   */
  public boolean isConstant() {
    return root instanceof EnvExpression.Literal;
  }

  /**
   * Evaluates the expression using the supplied bindings. Invalid operations in unselected
   * branches do not fail evaluation.
   *
   * @param variables values for variables that remain unbound
   * @return the evaluated scalar value
   * @throws IllegalArgumentException if a binding has an unsupported value type or an evaluated
   *                                  operation has invalid operands
   */
  public Object evaluate(Map<String, ?> variables) {
    if (root instanceof EnvExpression.Literal literal) {
      return literal.scalar();
    }
    variables.forEach(Jsonm::validateBinding);
    return root.value(new EnvExpression.Context(null, variables, Map.of()));
  }
}
