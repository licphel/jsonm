package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;

/**
 * Pure, reusable expression over one immutable expansion environment.
 */
@FunctionalInterface
interface EnvExpression {
  /**
   * Converts a supported scalar into the condition value used by JSONM expressions.
   *
   * @param result the evaluated scalar
   * @return whether the scalar is truthy
   * @throws IllegalArgumentException if the value is not a supported scalar
   */
  static boolean truth(Object result) {
    if (result instanceof Undefined || result == JsonNull.INSTANCE) {
      return false;
    }
    if (result instanceof Boolean flag) {
      return flag;
    }
    if (result instanceof Number number) {
      return number.doubleValue() != 0;
    }
    if (result instanceof String string) {
      return !string.isEmpty();
    }
    throw new IllegalArgumentException("Expected a scalar condition, got " + result);
  }

  /** Applies one binary operator while retaining integer and floating-point result types. */
  private static Object apply(String op, Object a, Object b) {
    if (op.equals("+") && (a instanceof String || b instanceof String)) {
      return a.toString() + b;
    }
    if (a instanceof Number x && b instanceof Number y) {
      if (x instanceof Double || y instanceof Double) {
        return decimal(op, x.doubleValue(), y.doubleValue());
      }
      if (x instanceof Float || y instanceof Float) {
        Object result = decimal(op, x.floatValue(), y.floatValue());
        if (result instanceof Double value) {
          return value.floatValue();
        }
        return result;
      }
      int first = x.intValue();
      int second = y.intValue();
      return switch (op) {
        case "+" -> first + second;
        case "-" -> first - second;
        case "*" -> first * second;
        case "/" -> first / second;
        case "%" -> first % second;
        default -> decimal(op, first, second);
      };
    }
    return switch (op) {
      case "==" -> a.equals(b);
      case "!=" -> !a.equals(b);
      default -> throw new IllegalArgumentException("Expected numbers for " + op + ", got " + a + " and " + b);
    };
  }

  /** Applies numeric comparison or arithmetic after operands have been promoted. */
  private static Object decimal(String op, double a, double b) {
    return switch (op) {
      case "+" -> a + b;
      case "-" -> a - b;
      case "*" -> a * b;
      case "/" -> a / b;
      case "%" -> a % b;
      case "<" -> a < b;
      case "<=" -> a <= b;
      case ">" -> a > b;
      case ">=" -> a >= b;
      case "==" -> a == b;
      case "!=" -> a != b;
      default -> throw new IllegalArgumentException("Unknown operator " + op);
    };
  }

  /**
   * Selects entries whose predicate matches while exposing their index, key, and value bindings.
   *
   * @param scope  the document scope used by expressions in the predicate
   * @param source the list or object whose entries are tested
   * @return a new collection with the same shape containing only matching entries
   * @throws IllegalArgumentException if the source is not a list or object or a condition is invalid
   */
  /**
   * Evaluates this predicate for each collection entry with per-entry bindings.
   *
   * @param scope document scope supplying macros and environment bindings
   * @param source list or object whose values are tested
   * @return a new collection retaining entries whose predicate evaluates to true
   * @throws IllegalArgumentException if the source type or a predicate result is unsupported
   */
  default Object filter(Jsonm.Scope scope, Object source) {
    var bindings = new HashMap<String, Object>(scope.environment());
    var context = new Context(scope, bindings, new IdentityHashMap<>());
    int index = 0;
    if (source instanceof List<?> list) {
      var output = new ArrayList<Object>();
      for (Object item : list) {
        bindings.put("index", index++);
        bindings.put("value", item);
        if (test(context)) {
          output.add(item);
        }
      }
      return output;
    }
    var output = new LinkedHashMap<String, Object>();
    for (var entry : Builtins.object(source).entrySet()) {
      bindings.put("index", index++);
      bindings.put("key", entry.getKey());
      bindings.put("value", entry.getValue());
      if (test(context)) {
        output.put(entry.getKey(), entry.getValue());
      }
    }
    return output;
  }

  /** Evaluates this expression while preserving an unresolved variable marker when present. */
  Object eval(Context env);

  /** Resolves an expression and converts a missing variable into an evaluation error. */
  default Object value(Context env) {
    Object result = eval(env);
    if (result instanceof Undefined missing) {
      throw new IllegalArgumentException("Undefined environment variable " + missing.name);
    }
    return result;
  }

  /** Evaluates this expression as a JSONM condition. */
  default boolean test(Context env) {
    return truth(eval(env));
  }

  /** Opaque document callbacks are never speculatively executed. */
  /** Opaque document callbacks are never speculatively executed. */
  default EnvExpression fold(Map<String, ?> known) {
    return this;
  }

  /** Local to one evaluation. A filter reuses its own bindings and tag indexes across rows. */
  record Context(Jsonm.@Nullable Scope document, Map<String, ?> variables,
                 Map<Jsonm.Expression, Predicate<Object>> indexes) {
    Context(Jsonm.Scope scope) {
      this(scope, scope.environment(), new IdentityHashMap<>());
    }

    Jsonm.Scope documentScope() {
      if (document == null) {
        throw new IllegalArgumentException("Expected a JSONM document scope");
      }
      return document;
    }

    /** Tests a value using a membership index retained for this evaluation context. */
    boolean contains(Jsonm.Expression source, Object item) {
      return indexes.computeIfAbsent(source, expression -> Builtins.membership(expression.eval(documentScope())))
          .test(item);
    }
  }

  record Literal(Object scalar) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      return scalar;
    }
  }

  record Variable(String name, boolean local, boolean presence) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      if (env.document != null && env.document.preparing() && !env.variables.containsKey(name)
          && !(local && env.document.locals().containsKey(name))) {
        throw new DeferredInput();
      }
      if (presence) {
        return env.variables.containsKey(name);
      }
      if (local && env.document != null) {
        return env.document.variable(name);
      }
      Object value = env.variables.get(name);
      if (value != null) {
        return value;
      }
      if (local) {
        throw new IllegalArgumentException("Unknown parameter $" + name);
      }
      return new Undefined(name);
    }

    @Override
    public EnvExpression fold(Map<String, ?> known) {
      Object value = known.get(name);
      if (value == null) {
        return this;
      }
      return new Literal(presence ? Boolean.TRUE : value);
    }
  }

  record Negation(EnvExpression operand) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      return !operand.test(env);
    }

    @Override
    public EnvExpression fold(Map<String, ?> known) {
      var inner = operand.fold(known);
      if (inner instanceof Literal literal) {
        return new Literal(!truth(literal.scalar));
      }
      return new Negation(inner);
    }
  }

  record Coalesce(EnvExpression left, EnvExpression fallback) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      Object value;
      try {
        value = left.eval(env);
      } catch (MissingValue missing) {
        return fallback.eval(env);
      }
      return value == JsonNull.INSTANCE || value instanceof Undefined ? fallback.eval(env) : value;
    }

    @Override
    public EnvExpression fold(Map<String, ?> known) {
      var value = left.fold(known);
      if (value instanceof Literal literal) {
        return literal.scalar == JsonNull.INSTANCE ? fallback.fold(known) : value;
      }
      return new Coalesce(value, fallback.fold(known));
    }
  }

  record Branch(EnvExpression condition, EnvExpression yes, EnvExpression no) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      return (condition.test(env) ? yes : no).eval(env);
    }

    @Override
    public EnvExpression fold(Map<String, ?> known) {
      var predicate = condition.fold(known);
      if (predicate instanceof Literal literal) {
        return (truth(literal.scalar) ? yes : no).fold(known);
      }
      return new Branch(predicate, yes.fold(known), no.fold(known));
    }
  }

  record Binary(String op, EnvExpression left, EnvExpression right) implements EnvExpression {
    @Override
    public Object eval(Context env) {
      return switch (op) {
        case "&&" -> left.test(env) && right.test(env);
        case "||" -> left.test(env) || right.test(env);
        case "+" -> {
          Object a = left.value(env);
          Object b = right.value(env);
          if (env.document != null && (Values.isOpaque(a) || Values.isOpaque(b))) {
            yield env.document.merge(a, b);
          }
          yield apply(op, a, b);
        }
        default -> apply(op, left.value(env), right.value(env));
      };
    }

    @Override
    public EnvExpression fold(Map<String, ?> known) {
      var a = left.fold(known);
      if (a instanceof Literal l) {
        if (op.equals("&&") && !truth(l.scalar)) {
          return new Literal(false);
        }
        if (op.equals("||") && truth(l.scalar)) {
          return new Literal(true);
        }
      }
      var b = right.fold(known);
      if (a instanceof Literal l && b instanceof Literal r) {
        if (op.equals("&&") || op.equals("||")) {
          return new Literal(truth(r.scalar));
        }
        try {
          return new Literal(apply(op, l.scalar, r.scalar));
        } catch (ArithmeticException | IllegalArgumentException ignored) {
          // A surrounding macro or dynamic branch may never evaluate this operation.
        }
      }
      return new Binary(op, a, b);
    }
  }

  /**
   * Distinguishes absent flags from variables explicitly bound to false.
   *
   * @param name a code-referred name
   */
  record Undefined(String name) {
  }
}
