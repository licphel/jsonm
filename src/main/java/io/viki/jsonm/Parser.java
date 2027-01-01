package io.viki.jsonm;

import io.viki.jsonm.Jsonm.Expression;
import io.viki.jsonm.Jsonm.Scope;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Single-use parser. Branches compile to expressions independent of the source text. */
final class Parser {
  private static final Pattern NAME = Pattern.compile("[a-zA-Z_]\\w*");
  private static final Pattern SIMPLE_PATH = Pattern.compile("[a-zA-Z_]\\w*(?:[.]\\w+)*");
  private static final Pattern PATH = Pattern.compile("(?:[$][{]\\w+[}]|[a-zA-Z0-9_./:+-])+");
  private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");
  private static final Pattern ENV_NUMBER = Pattern.compile("(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?[fFdD]?");
  private static final Pattern OPERATOR = Pattern.compile("&&|\\|\\||==|!=|<=|>=|[<>+*/%-]");
  private static final Pattern SPACE = Pattern.compile("(?:\\s+|//[^\\n]*|/\\*(?s:.*?)\\*/)*");
  private final boolean standalone;
  private final boolean library;
  private final String text;
  private boolean legacyFilter = true;
  private int pos;
  private Map<Integer, ConditionalLines.Directive> directives = Map.of();

  Parser(String text) {
    this(text, false);
  }

  Parser(String text, boolean standalone) {
    this(text, standalone, false);
  }

  Parser(String text, boolean standalone, boolean library) {
    this.library = library;
    this.standalone = standalone;
    this.text = text;
  }

  /**
   * Evaluates arguments in source order. List spreads contribute individual positional values.
   *
   * @param scope the caller's bindings
   * @param args  the argument expressions
   * @param named receives values supplied by name
   * @return the expanded positional values
   * @throws IllegalArgumentException if an expression fails or a spread value is not a list
   */
  private static List<Object> evaluate(Scope scope, List<Argument> args, Map<String, Object> named) {
    var values = new ArrayList<Object>();
    for (Argument arg : args) {
      Object value = arg.value.eval(scope);
      if (arg.spread) {
        Builtins.list(value).forEach(values::add);
      } else if (arg.name != null) {
        named.put(arg.name, value);
      } else {
        values.add(value);
      }
    }
    return values;
  }

  /**
   * Reads a complete document. Required parameters must precede those with defaults.
   *
   * @return the source ready for deferred evaluation
   * @throws IllegalArgumentException if declarations, the body, or trailing input are invalid
   */
  Jsonm.Source parse() {
    directives = ConditionalLines.compile(text);
    var hidden = new HashSet<String>();
    var aliases = new HashMap<String, String>();
    var includes = new ArrayList<String>();
    var definitions = new LinkedHashMap<String, Jsonm.Source>();
    var exports = new HashSet<String>();
    while (directive("@include")) {
      if (!quoted()) {
        throw error("Expected quoted resource identifier after @include");
      }
      includes.add(string());
    }
    while (true) {
      if (directive("@undef")) {
        String removed = token(NAME);
        if (removed.equals("filter") || removed.equals("std")) {
          legacyFilter = false;
        }
        definitions.remove(removed);
        exports.remove(removed);
        aliases.remove(removed);
        hidden.add(removed);
        continue;
      }
      boolean local = directive("@definelocal");
      if (!local && !directive("@define")) {
        break;
      }
      String name = token(NAME);
      if (Primitives.names().contains(name) || Set.of("expand", "import", "match", "mapi", "params", "include", "define", "definelocal", "undef").contains(name)
          || !library && !hidden.contains("std") && !hidden.contains(name) && Standard.SOURCE.exportsName(name)) {
        throw error("Reserved macro name @" + name);
      }
      if (definitions.containsKey(name)) {
        throw error("Duplicate macro @" + name);
      }
      skip();
      boolean function = text.startsWith("(", pos);
      var parameters = function ? parameters() : Map.<String, Expression>of();
      Expression body = value();
      if (!function && body instanceof Import literal) {
        aliases.put(name, literal.path);
      }
      definitions.put(name, new Jsonm.Source(parameters, body, function));
      if (!local) {
        exports.add(name);
      }
    }
    skip();
    if (!definitions.isEmpty() && pos == text.length()) {
      return new Jsonm.Source(Map.of(), scope -> {
        throw new IllegalArgumentException("Macro library requires @include");
      }, includes, definitions, exports, aliases, hidden, false);
    }
    boolean function = false;
    int start = pos;
    Map<String, @Nullable Expression> params = Map.of();
    if ((take("@params") || take("@define")) && take("(")) {
      pos--;
      function = true;
      params = parameters();
    } else {
      pos = start;
    }
    return new Jsonm.Source(params, body(), includes, definitions, exports, aliases, hidden, function);
  }

  private boolean atIf() {
    skip();
    var directive = directives.get(pos);
    return directive != null && directive.kind().equals("if");
  }

  private boolean atBoundary() {
    skip();
    return directives.containsKey(pos) && !atIf();
  }

  /**
   * Parses a complete conditional group using the grammar of its surrounding value slot.
   *
   * @param parseBranch parser for one selected branch body
   * @param absent      expression returned when no branch is selected
   * @return an expression that evaluates only the selected branch
   * @throws IllegalArgumentException if the directive group is incomplete or has trailing branch input
   */
  private Expression conditional(Supplier<Expression> parseBranch, Expression absent) {
    var branches = new ArrayList<Branch>();
    var directive = directives.get(pos);
    while (!directive.kind().equals("endif")) {
      pos = directive.end();
      Expression body;
      try {
        body = parseBranch.get();
        skip();
        if (pos != directive.next()) {
          throw error("Unexpected input in conditional branch");
        }
      } catch (IllegalArgumentException invalid) {
        // Historically disabled lines could contain non-JSON text. Report it only if selected.
        String message = invalid.getMessage();
        body = scope -> {
          throw new IllegalArgumentException(message);
        };
      }
      branches.add(new Branch(directive.condition(), body));
      directive = directives.get(directive.next());
    }
    pos = directive.end();
    return scope -> {
      var context = new EnvExpression.Context(scope);
      for (var branch : branches) {
        if (branch.condition.test(context)) {
          return branch.body.eval(scope);
        }
      }
      return absent.eval(scope);
    };
  }

  // Parse complete values, field groups or argument groups using the enclosing grammar.

  private boolean directive(String keyword) {
    skip();
    int end = pos + keyword.length();
    if (!text.startsWith(keyword, pos) || end >= text.length() || !Character.isWhitespace(text.charAt(end))) {
      return false;
    }
    pos = end;
    return true;
  }

  /**
   * Parses a parameter list and its optional default expressions.
   *
   * @return parameters in declaration order, with {@code null} defaults marking required values
   * @throws IllegalArgumentException if a parameter is repeated, reserved, or follows a default
   */
  private Map<String, @Nullable Expression> parameters() {
    expect("(");
    var params = new LinkedHashMap<String, @Nullable Expression>();
    boolean optional = false;
    while (!take(")")) {
      String name = token(NAME);
      if (params.containsKey(name) || Set.of("source", "namespace", "self").contains(name)) {
        throw error("Duplicate or reserved parameter " + name);
      }
      boolean hasDefault = take("=");
      if (optional && !hasDefault) {
        throw error("Required parameter after default");
      }
      optional = hasDefault;
      params.put(name, hasDefault ? value() : null);
      if (!take(",")) {
        expect(")");
        break;
      }
    }
    return params;
  }

  /**
   * Parses the document root and verifies that no input remains after its value.
   *
   * @return an expression producing the root value
   * @throws IllegalArgumentException if the document has no active root or contains extra input
   */
  private Expression body() {
    if (atIf()) {
      var roots = new ArrayList<Expression>();
      Object absent = new Object();
      while (atIf()) {
        roots.add(conditional(this::value, scope -> absent));
      }
      if (pos < text.length()) {
        roots.add(body());
      }
      return scope -> {
        Object result = absent;
        for (var root : roots) {
          Object selected = root.eval(scope);
          if (selected == absent) {
            continue;
          }
          if (result != absent) {
            throw new IllegalArgumentException("Multiple active root values");
          }
          result = selected;
        }
        if (result == absent) {
          throw new IllegalArgumentException("No active root value");
        }
        return result;
      };
    }
    Expression body = value();
    skip();
    if (pos != text.length()) {
      throw error("Unexpected input");
    }
    return body;
  }

  /**
   * Reads one value expression. Variable references preserve their value type while
   * interpolated text produces a string.
   *
   * @return the expression to evaluate in the caller's scope
   * @throws IllegalArgumentException if a value cannot be parsed
   */
  private Expression value() {
    Expression first = primary();
    int end = pos;
    skip();
    // A separated '[' starts a new array, e.g. after a declaration.
    if (text.startsWith("[", pos) && (pos != end || pos > 0 && Character.isWhitespace(text.charAt(pos - 1)))) {
      return first;
    }
    if (pos >= text.length()) {
      return first;
    }
    if ("[.?!+-*/%<>=&|".indexOf(text.charAt(pos)) < 0) {
      return first;
    }
    EnvExpression node = first instanceof Literal literal ? new EnvExpression.Literal(literal.value)
        : env -> first.eval(env.documentScope());
    var result = tail(postfix(node), 0).fold(Map.of());
    return scope -> result.value(new EnvExpression.Context(scope));
  }

  /**
   * Parses one atomic value, reference, call, container, or parenthesized expression.
   *
   * @return an expression for the next primary value
   * @throws IllegalArgumentException if the primary value is malformed
   */
  private Expression primary() {
    if (atIf()) {
      return conditional(this::value, scope -> {
        throw new IllegalArgumentException("No active branch for required value");
      });
    }
    if (text.startsWith("(", pos) || text.startsWith("!", pos)
        || text.startsWith("-$", pos) || text.startsWith("-@", pos) || text.startsWith("-(", pos)) {
      var node = operand();
      return scope -> node.value(new EnvExpression.Context(scope));
    }
    if (take("{")) {
      return object(false);
    }
    if (take("[")) {
      var declarations = declarations();
      var entries = arguments("]", false);
      return declarations.wrap(scope -> evaluate(scope, entries, new HashMap<>()));
    }
    if (take("@")) {
      String name = macroName();
      if (name.equals("expand")) {
        throw error("@expand requires an array, object or argument slot");
      }
      if (name.equals("define")) {
        var function = new Jsonm.Source(parameters(), value(), true);
        return scope -> scope.closure(function);
      }
      if (name.equals("import")) {
        expect("(");
        if (quoted()) {
          String path = string();
          expect(")");
          return path.contains("$") ? scope -> scope.require(scope.interpolate(path)) : new Import(path);
        }
        Expression path = value();
        expect(")");
        return scope -> scope.require(Builtins.key(path.eval(scope)));
      }
      if (name.equals("mapi")) {
        expect("(");
        Expression source = value();
        expect(",");
        Expression body = value();
        expect(")");
        return scope -> scope.mapIndexed(source.eval(scope), body);
      }
      if (name.equals("match")) {
        return match();
      }
      skip();
      if (legacyFilter && name.equals("filter") && text.startsWith("(", pos)) {
        expect("(");
        Expression source = value();
        expect(",");
        skip();
        if (!text.startsWith("@define", pos) && !text.startsWith("$", pos)
            && !text.startsWith("@import", pos) && (!text.startsWith("@", pos) || text.startsWith("@contains(", pos))) {
          var predicate = expression(0).fold(Map.of());
          expect(")");
          return scope -> predicate.filter(scope, source.eval(scope));
        }
        Expression callback = value();
        expect(")");
        return scope -> scope.call(name, List.of(source.eval(scope), callback.eval(scope)), Map.of());
      }
      if (!take("(")) {
        return new Reference(name);
      }
      List<Argument> args = arguments(")", true);
      return scope -> {
        var named = new LinkedHashMap<String, Object>();
        return scope.call(name, evaluate(scope, args, named), named);
      };
    }
    if (text.startsWith("...", pos)) {
      throw error("Use @expand(value)");
    }
    if (!text.startsWith("${", pos) && take("$")) {
      String name = token(NAME);
      if (take("(")) {
        var args = arguments(")", true);
        return scope -> {
          var named = new LinkedHashMap<String, Object>();
          return Macro.of(scope.variable(name)).call().invoke(evaluate(scope, args, named), named);
        };
      }
      return scope -> scope.variable(name);
    }
    boolean quoted = quoted();
    int start = pos;
    String raw = quoted ? string() : token(PATH);
    if (!quoted && !NUMBER.matcher(raw).matches() && NUMBER.matcher(raw).lookingAt()
        && !raw.contains(":") && !raw.contains("_")) {
      pos = start;
      raw = token(NUMBER);
    }
    if (!quoted && (raw.equals("true") || raw.equals("false") || raw.equals("null")
        || NUMBER.matcher(raw).matches())) {
      Object literal = Values.literal(raw);
      return new Literal(literal);
    }
    return interpolated(raw);
  }

  /**
   * Parses interpolation markers once and resolves their expressions in the caller's scope.
   *
   * @param value source text containing zero or more interpolation markers
   * @return an expression that combines literal text and evaluated marker values
   */
  private Expression interpolated(String value) {
    int marker = value.indexOf("${");
    if (marker < 0) return new Literal(value);
    var parts = new ArrayList<Expression>();
    var parser = new Parser(value);
    while (marker >= 0) {
      if (marker > parser.pos) parts.add(new Literal(value.substring(parser.pos, marker)));
      parser.pos = marker + 2;
      var simple = SIMPLE_PATH.matcher(value).region(parser.pos, value.length());
      if (simple.lookingAt() && simple.end() < value.length() && value.charAt(simple.end()) == '}') {
        String name = simple.group();
        parts.add(scope -> scope.lookup(name));
        parser.pos = simple.end();
      } else {
        var expression = parser.expression(0).fold(Map.of());
        parts.add(scope -> expression.value(new EnvExpression.Context(scope)));
      }
      parser.expect("}");
      marker = value.indexOf("${", parser.pos);
    }
    if (parser.pos < value.length()) parts.add(new Literal(value.substring(parser.pos)));
    return scope -> {
      Object result = parts.get(0).eval(scope);
      if (parts.size() == 1) return scope.singlePart(result);
      for (int i = 1; i < parts.size(); i++) {
        result = scope.merge(result, parts.get(i).eval(scope));
      }
      return result;
    };
  }

  /**
   * Parses a keyed match expression with a required fallback.
   *
   * @return an expression that evaluates the matching value or fallback
   * @throws IllegalArgumentException if a key is duplicated or the expression is malformed
   */
  private Expression match() {
    expect("(");
    Expression input = value();
    expect(",");
    expect("{");
    var choices = new LinkedHashMap<String, Expression>();
    while (!take("}")) {
      String key = quoted() ? string() : token(NAME);
      expect(":");
      if (choices.putIfAbsent(key, value()) != null) {
        throw error("Duplicate match key " + key);
      }
      if (!take(",")) {
        expect("}");
        break;
      }
    }
    expect(",");
    Expression fallback = value();
    expect(")");
    return scope -> choices.getOrDefault(String.valueOf(input.eval(scope)), fallback).eval(scope);
  }

  /**
   * Parses declarations local to the immediately enclosing collection.
   *
   * @return the local declarations and names hidden from outer scopes
   * @throws IllegalArgumentException if a declaration name is duplicated
   */
  private Declarations declarations() {
    var macros = new LinkedHashMap<String, Jsonm.Source>();
    var hidden = new HashSet<String>();
    while (true) {
      if (directive("@undef")) {
        String key = token(NAME);
        macros.remove(key);
        hidden.add(key);
        continue;
      }
      if (!directive("@define")) {
        return new Declarations(macros, hidden);
      }
      String key = token(NAME);
      skip();
      boolean function = text.startsWith("(", pos);
      var params = function ? parameters() : Map.<String, Expression>of();
      if (macros.putIfAbsent(key, new Jsonm.Source(params, value(), function)) != null) {
        throw error("Duplicate macro " + key);
      }
    }
  }

  /**
   * Reads fields and object spreads after an opening brace. Later fields replace earlier
   * values with the same expanded key.
   *
   * @return an expression producing a new object on each evaluation
   * @throws IllegalArgumentException if the object syntax is invalid
   */
  private Expression object(boolean group) {
    var declarations = declarations();
    var fields = new ArrayList<Field>();
    while (group ? !atBoundary() : !take("}")) {
      if (atIf()) {
        fields.add(new Field(null, conditional(() -> object(true), scope -> Map.of())));
        take(",");
        continue;
      }
      if (!quoted() && !NAME.matcher(text).region(pos, text.length()).lookingAt()) {
        var field = entry(null);
        if (!field.spread) {
          throw error("Expected @expand for an object entry");
        }
        fields.add(new Field(null, field.value));
      } else {
        String key = quoted() ? string() : token(NAME);
        expect(":");
        Expression field = value();
        fields.add(new Field(key, field));
      }
      if (!take(",")) {
        if (!group) {
          expect("}");
        }
        break;
      }
    }
    return new ObjectBody(declarations, List.copyOf(fields));
  }

  /** Evaluates object fields in declaration scope and preserves source field order. */
  record ObjectBody(Declarations declarations, List<Field> fields) implements Expression {
    @Override public Object eval(Scope scope) {
      if (!declarations.macros.isEmpty() || !declarations.hidden.isEmpty()) {
        scope = scope.nested(declarations.macros, declarations.hidden);
      }
      var result = new LinkedHashMap<String, Object>();
      boolean deferred = false;
      for (var field : fields) {
        try {
          field.write(scope, result);
        } catch (DeferredInput pending) {
          if (!scope.rootFields()) {
            throw pending;
          }
          deferred = true;
        }
      }
      if (deferred) {
        throw new DeferredInput();
      }
      return result;
    }
  }

  /**
   * Reads list elements or call arguments through the closing delimiter. Named arguments
   * must be unique and follow all positional arguments and spreads.
   *
   * @param end        the closing delimiter to consume
   * @param allowNames whether arguments may have names
   * @return the arguments in source order
   * @throws IllegalArgumentException if the argument list is malformed
   */
  private List<Argument> arguments(String end, boolean allowNames) {
    var args = new ArrayList<Argument>();
    var names = new HashSet<String>();
    while (end.isEmpty() ? !atBoundary() : !take(end)) {
      if (atIf()) {
        if (!names.isEmpty()) {
          throw error("Conditional group after named argument");
        }
        var group = conditional(() -> {
          var items = arguments("", false);
          return scope -> evaluate(scope, items, new HashMap<>());
        }, scope -> List.of());
        args.add(new Argument(null, true, group));
        take(",");
        continue;
      }
      String name = null;
      int start = pos;
      if (allowNames && NAME.matcher(text).region(pos, text.length()).lookingAt()) {
        String candidate = token(NAME);
        skip();
        if (!text.startsWith("==", pos) && take("=")) {
          name = candidate;
        } else {
          pos = start;
        }
      }
      if (name == null && !names.isEmpty()) {
        throw error("Positional argument after named argument");
      }
      if (name != null && !names.add(name)) {
        throw error("Duplicate argument " + name);
      }
      args.add(entry(name));
      if (!take(",")) {
        if (!end.isEmpty()) {
          expect(end);
        }
        break;
      }
    }
    return args;
  }

  /**
   * Parses a standalone scalar condition and requires the input to end afterward.
   *
   * @return the parsed condition expression
   * @throws IllegalArgumentException if the condition is malformed or followed by extra input
   */
  EnvExpression condition() {
    var result = expression(0);
    skip();
    if (pos != text.length()) {
      throw error("Unexpected condition input");
    }
    return result;
  }

  /**
   * Parses the expression tail using left-associative operator precedence.
   *
   * @param minimum minimum precedence accepted by this recursive level
   * @return the fully consumed expression at this level
   * @throws IllegalArgumentException if an operator or conditional form is malformed
   */
  private EnvExpression expression(int minimum) {
    return tail(postfix(operand()), minimum);
  }

  /**
   * Extends an expression with adjacent list-index or object-field accessors.
   *
   * @param left the expression receiving accessors
   * @return the expression after consuming all adjacent accessors
   */
  private EnvExpression postfix(EnvExpression left) {
    while (true) {
      if (pos > 0 && Character.isWhitespace(text.charAt(pos - 1))) {
        return left;
      }
      EnvExpression base = left;
      if (text.startsWith("[", pos) && take("[")) {
        var index = expression(0);
        expect("]");
        left = env -> Builtins.accessChild(base.value(env), index.value(env));
      } else if (take(".")) {
        String key = token(NAME);
        left = env -> Builtins.accessChild(base.value(env), key);
      } else {
        return left;
      }
    }
  }

  // Expansion belongs to the surrounding slot, never to an intermediate value.
  private boolean expansionPipe() {
    int start = pos;
    if (!take("|")) {
      return false;
    }
    boolean expand = take("@expand") && take("(");
    pos = start;
    return expand;
  }

  /**
   * Parses one argument or collection entry, including an optional spread.
   *
   * @param name the named-argument key, or {@code null} for a positional entry
   * @return the unevaluated entry expression and its spread status
   * @throws IllegalArgumentException if a named entry is combined with expansion
   */
  private Argument entry(@Nullable String name) {
    skip();
    int start = pos;
    if (take("@expand") && take("(")) {
      if (name != null) {
        throw error("Cannot expand a named argument");
      }
      Expression value = value();
      expect(")");
      return new Argument(null, true, value);
    }
    pos = start;
    Expression value = value();
    if (!expansionPipe()) {
      return new Argument(name, false, value);
    }
    if (name != null) {
      throw error("Cannot expand a named argument");
    }
    expect("|");
    expect("@expand");
    expect("(");
    expect(")");
    return new Argument(null, true, value);
  }

  /**
   * Continues parsing operators and conditional forms at or above the requested precedence.
   *
   * @param left    the expression parsed before this continuation
   * @param minimum the lowest precedence accepted at this level
   * @return the completed expression at this precedence level
   * @throws IllegalArgumentException if an operator or conditional form is malformed
   */
  private EnvExpression tail(EnvExpression left, int minimum) {
    while (true) {
      skip();
      var match = OPERATOR.matcher(text).region(pos, text.length());
      if (!match.lookingAt()) {
        if (minimum == 0 && take("??")) {
          left = new EnvExpression.Coalesce(left, expression(0));
          continue;
        }
        if (!standalone && minimum == 0 && expansionPipe()) {
          return left;
        }
        if (!standalone && minimum == 0 && take("|")) {
          expect("@");
          String name = macroName();
          List<Argument> args = take("(") ? arguments(")", true) : List.of();
          EnvExpression input = left;
          left = env -> {
            var scope = env.documentScope();
            var named = new LinkedHashMap<String, Object>();
            var values = new ArrayList<Object>();
            values.add(input.value(env));
            values.addAll(evaluate(scope, args, named));
            return scope.call(name, values, named);
          };
          continue;
        }
        if (minimum == 0 && take("?")) {
          var yes = expression(0);
          expect(":");
          return new EnvExpression.Branch(left, yes, expression(0));
        }
        return left;
      }
      String op = match.group();
      int precedence = switch (op) {
        case "||" -> 1;
        case "&&" -> 2;
        case "==", "!=" -> 3;
        case "<", "<=", ">", ">=" -> 4;
        case "+", "-" -> 5;
        case "*", "/", "%" -> 6;
        default -> throw error("Unknown operator " + op);
      };
      if (precedence < minimum) {
        return left;
      }
      pos = match.end();
      left = new EnvExpression.Binary(op, left, expression(precedence + 1));
    }
  }

  /**
   * Parses a condition operand, including variables, literals, calls, and unary operators.
   *
   * @return the parsed operand
   * @throws IllegalArgumentException if the next token cannot begin an operand
   */
  private EnvExpression operand() {
    skip();
    if (!standalone && (text.startsWith("{", pos) || text.startsWith("[", pos)
        || text.startsWith("@", pos) && !text.startsWith("@contains(", pos))) {
      Expression node = primary();
      return env -> node.eval(env.documentScope());
    }
    if (take("$")) {
      String name = token(NAME);
      while (standalone && take(".")) {
        name += "." + token(NAME);
      }
      if (!standalone && take("(")) {
        var args = arguments(")", true);
        String parameter = name;
        return env -> {
          var scope = env.documentScope();
          var named = new LinkedHashMap<String, Object>();
          return Macro.of(scope.variable(parameter)).call().invoke(evaluate(scope, args, named), named);
        };
      }
      return new EnvExpression.Variable(name, true, false);
    }
    if (!standalone && text.startsWith("@contains(", pos) && take("@contains")) {
      expect("(");
      Expression source = value();
      expect(",");
      var candidate = expression(0);
      expect(")");
      return env -> env.contains(source, candidate.value(env));
    }
    if (take("!")) {
      var inner = postfix(operand());
      return new EnvExpression.Negation(inner);
    }
    if (take("-")) {
      return new EnvExpression.Binary("*", new EnvExpression.Literal(-1), postfix(operand()));
    }
    if (take("(")) {
      var inner = expression(0);
      expect(")");
      return inner;
    }
    if (quoted()) {
      String literal = string();
      if (!standalone && literal.contains("${")) {
        var interpolated = interpolated(literal);
        return env -> interpolated.eval(env.documentScope());
      }
      return new EnvExpression.Literal(literal);
    }
    if (ENV_NUMBER.matcher(text).region(pos, text.length()).lookingAt()) {
      String raw = token(ENV_NUMBER);
      Number literal;
      if (raw.endsWith("f") || raw.endsWith("F")) {
        literal = Float.valueOf(raw);
      } else if (raw.contains(".") || raw.contains("e") || raw.contains("E")
          || raw.endsWith("d") || raw.endsWith("D")) {
        literal = Double.valueOf(raw);
      } else {
        literal = Integer.valueOf(raw);
      }
      return new EnvExpression.Literal(literal);
    }
    String name = token(NAME);
    if (name.equals("null")) {
      return new EnvExpression.Literal(JsonNull.INSTANCE);
    }
    if (name.equals("true") || name.equals("false")) {
      boolean value = Boolean.parseBoolean(name);
      return new EnvExpression.Literal(value);
    }
    if (name.equals("defined") && take("(")) {
      String variable = token(NAME);
      expect(")");
      return new EnvExpression.Variable(variable, false, true);
    }
    return new EnvExpression.Variable(name, false, false);
  }

  private boolean quoted() {
    skip();
    return text.startsWith("\"", pos) || text.startsWith("'", pos);
  }

  /**
   * Decodes a single- or double-quoted string. Interpolation remains deferred until evaluation.
   *
   * @return the decoded text without its delimiters
   * @throws IllegalArgumentException if the string is unterminated or invalid
   */
  private String string() {
    char delimiter = text.charAt(pos++);
    var result = new StringBuilder();
    while (pos < text.length()) {
      char c = text.charAt(pos++);
      if (c == delimiter) {
        return result.toString();
      }
      if (c < ' ') {
        throw error("Unescaped control character");
      }
      if (c != '\\') {
        result.append(c);
        continue;
      }
      if (pos >= text.length()) {
        break;
      }
      char escape = text.charAt(pos++);
      switch (escape) {
        case '"', '\'', '/', '\\' -> result.append(escape);
        case 'n' -> result.append('\n');
        case 'r' -> result.append('\r');
        case 'b' -> result.append('\b');
        case 'f' -> result.append('\f');
        case 't' -> result.append('\t');
        case 'u' -> {
          int code = 0;
          for (int i = 0; i < 4; i++) {
            if (pos == text.length()) {
              throw error("Incomplete unicode escape");
            }
            int digit = Character.digit(text.charAt(pos++), 16);
            if (digit < 0) {
              throw error("Invalid unicode escape");
            }
            code = code * 16 + digit;
          }
          result.append((char) code);
        }
        default -> throw error("Invalid escape");
      }
    }
    throw error("Unterminated string");
  }

  private String macroName() {
    String path = token(PATH);
    for (int i = 1; i < path.length(); i++) {
      char c = path.charAt(i);
      if (c == '+' || (c == '-' || c == '/') && i + 1 < path.length()
          && Character.isDigit(path.charAt(i + 1)) && !path.contains(":")) {
        pos -= path.length() - i;
        return path.substring(0, i);
      }
    }
    return path;
  }

  private String token(Pattern pattern) {
    skip();
    var match = pattern.matcher(text).region(pos, text.length());
    if (!match.lookingAt()) {
      throw error("Expected name or value");
    }
    pos = match.end();
    return match.group();
  }

  private void skip() {
    var match = SPACE.matcher(text).region(pos, text.length());
    match.lookingAt();
    pos = match.end();
  }

  private boolean take(String part) {
    skip();
    if (!text.startsWith(part, pos)) {
      return false;
    }
    pos += part.length();
    return true;
  }

  private void expect(String part) {
    if (!take(part)) {
      throw error("Expected " + part);
    }
  }

  private IllegalArgumentException error(String reason) {
    long line = text.substring(0, pos).chars().filter(c -> c == '\n').count() + 1;
    return new IllegalArgumentException(reason + " at " + line + ":" + (pos - text.lastIndexOf('\n', pos - 1)));
  }

  private record Branch(EnvExpression condition, Expression body) {
  }

  private record Import(String path) implements Expression {
    @Override
    public Object eval(Scope scope) {
      return scope.require(path);
    }
  }

  record Reference(String name) implements Expression {
    @Override
    public Object eval(Scope scope) {
      return scope.reference(name);
    }
  }

  private record Literal(Object value) implements Expression {
    @Override
    public Object eval(Scope scope) {
      return value;
    }
  }

  /** Local macro bindings and names hidden from enclosing declaration scopes. */
  record Declarations(Map<String, Jsonm.Source> macros, Set<String> hidden) {
    /** Wraps a body in the declaration scope belonging to its enclosing collection. */
    Expression wrap(Expression body) {
      if (macros.isEmpty() && hidden.isEmpty()) {
        return body;
      }
      return scope -> body.eval(scope.nested(macros, hidden));
    }
  }

  /** One named field or object spread retained as an unevaluated expression. */
  record Field(@Nullable String key, Expression value) {
    /** Evaluates the field and merges its result into the destination object. */
    void write(Scope scope, Map<String, Object> output) {
      Object item = scope.rootFields() ? scope.field(value) : value.eval(scope);
      if (key == null) {
        output.putAll(Builtins.object(item));
      } else {
        output.put(scope.interpolate(key), item);
      }
    }
  }

  /**
   * Describes one unevaluated argument or list element. Its values belong to the enclosing expression.
   *
   * @param name   the parameter name, or {@code null} for a positional value
   * @param spread whether to expand a list into positional values
   * @param value  the expression supplying the argument
   */
  private record Argument(@Nullable String name, boolean spread, Expression value) {
  }
}
