package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands parameterized JSONM documents into JSON values. Compilation leaves resource calls
 * unresolved so a provider can supply the complete set of documents at expansion time.
 *
 * <p>After interpolation, an unqualified document call inherits the namespace of the
 * document containing that call. Its path starts at the namespace root. An explicit
 * namespace takes precedence. Resource names are passed unchanged to the provider.
 * These rules apply only to document calls. Ordinary strings retain their text.
 *
 * <p>Use {@code @include "namespace:macros/file"} to import that document's explicit
 * {@code @define name(parameters) value} declarations. A declaration without a parameter list binds a value.
 * An explicit empty parameter list declares a zero-argument function.
 * A declaration using {@code @definelocal} has the same syntax and is visible only
 * inside its defining document, including the bodies of its exported macros.
 * Imports are lexical and private.
 * Duplicate names are errors. A macro resolves helpers relative to its defining document.
 *
 * <p>Every call receives three reserved string parameters. A document cannot redeclare
 * them in {@code @params}. A direct variable reference reads the value, while
 * {@code ${name}} interpolates it into text.
 * <ul>
 *   <li>{@code $self} is the root document's final path segment.</li>
 *   <li>{@code $namespace} is the root document's namespace. It stays fixed even when a
 *       nested call crosses namespaces.</li>
 *   <li>{@code $source} is the fully qualified identifier of the document currently
 *       being evaluated, including its path and any extension.</li>
 * </ul>
 *
 * <p>Built-in names take precedence over document calls. {@code @get} follows a required
 * path or returns an optional default. {@code @put} writes a path. {@code @map} assigns a copy of a value to each key, and {@code @select} retains
 * requested fields. {@code @discard} silently skips missing fields and missing intermediate
 * keys, then continues with the remaining paths. Empty paths and traversal through an
 * existing non-object still fail. {@code @remove} filters matching list elements and
 * {@code @union} keeps distinct elements in encounter order. {@code @concat} retains duplicates.
 * {@code @keys}, {@code @vals} and {@code @flatten} preserve object iteration order.
 * {@code @mapi(collection, body)} evaluates the collection once and the body once per entry.
 * Lists bind {@code $i} to a zero-based integer, objects to the original string key.
 * The output preserves the collection shape and keys. Use {@code ${i}} in text or pass
 * {@code $i} to a macro. Nested mappings shadow the binding only within their own bodies.
 * {@code @filter} evaluates a predicate per element with value and index bindings, plus key for objects.
 * {@code @contains} tests list membership, object keys or substrings. A filter indexes each referenced
 * list once per evaluation. String operations include {@code @concat}, {@code @join}, {@code @split},
 * {@code @repeat}, {@code @upper}, {@code @lower}, {@code @cap} and {@code @uncap}.
 * A conditional expression evaluates only the branch selected by the expansion flags.
 *
 * <p>Each expansion owns its bindings and recursion stack. Provider access follows provider threading rules.
 */
public final class Jsonm {
  private final List<ModuleLoader> loaders = new ArrayList<>();
  private final Map<String, Macro> functions = new HashMap<>();
  private @Nullable BinaryOperator<Object> merger;

  /**
   * Enables host-owned values and combines interpolation results with a host-defined operation.
   * Configure this before registering sources or sharing the engine.
   *
   * @param merge operation applied when interpolated values are combined from left to right
   * @return this expander for further configuration
   * @throws NullPointerException if {@code merge} is {@code null}
   */
  public Jsonm hostValues(BinaryOperator<Object> merge) {
    merger = Objects.requireNonNull(merge);
    return this;
  }

  /**
   * Registers a positional callback that runs during evaluation and is deferred during preparation.
   *
   * @param name callback name, using a non-reserved identifier
   * @param arity exact number of positional arguments accepted by the callback
   * @param function callback that receives an immutable argument list
   * @return this expander for further configuration
   * @throws IllegalArgumentException if the name is invalid or reserved, the arity is negative,
   *                                  or the name is already registered
   * @throws NullPointerException if {@code function} is {@code null}
   */
  public Jsonm registerFunction(String name, int arity, Function<List<Object>, ?> function) {
    Objects.requireNonNull(function);
    if (arity < 0 || !name.matches("[a-zA-Z_]\\w*") || Primitives.names().contains(name)) {
      throw new IllegalArgumentException("Invalid JSONM host function @" + name);
    }
    var macro = new Macro(arity, (args, named) -> {
      if (args.size() != arity || !named.isEmpty()) {
        throw new IllegalArgumentException("@" + name + " expects " + arity + " positional arguments");
      }
      return Values.copy(function.apply(List.copyOf(args)), merger != null);
    });
    if (functions.putIfAbsent(name, macro) != null) {
      throw new IllegalArgumentException("Duplicate JSONM host function @" + name);
    }
    return this;
  }

  private void validate(Map<String, ?> bindings) {
    if (merger == null) bindings.forEach(Jsonm::validateBinding);
  }


  /**
   * Creates an expander with providers in lookup order.
   *
   * @param loaders providers consulted for document identifiers not handled by earlier providers
   * @throws NullPointerException if the provider array or one of its entries is {@code null}
   */
  public Jsonm(ModuleLoader... loaders) {
    for (var loader : loaders) {
      register(loader);
    }
  }

  private static String namespace(String id) {
    int separator = id.indexOf(':');
    return separator < 0 ? "" : id.substring(0, separator);
  }

  private static String resolve(String current, String path) {
    if (path.contains(":")) {
      return path;
    }
    return current.substring(0, current.indexOf(':') + 1) + path;
  }

  /**
   * Parses one document, including any parameter declarations. Resource references and
   * parameter defaults are evaluated only during expansion.
   *
   * @param text the complete JSONM document
   * @return a reusable source with unresolved calls
   * @throws IllegalArgumentException if the document has invalid JSONM syntax
   */
  public static Source compile(String text) {
    return new Parser(text).parse();
  }

  /**
   * Creates a source that encodes the supplied host value each time it is expanded. The source
   * retains the value and encoder, so the caller coordinates mutations and supplies an encoder
   * safe for concurrent calls when the source is shared.
   *
   * @param value   the host value retained by the source
   * @param encoder conversion from the host value to a JSON-compatible tree
   * @param <T>     the host value type
   * @return a reusable source that produces an owned copy of each encoded value
   * @throws IllegalArgumentException if the encoder produces an unsupported JSON value
   */
  public static <T> Source literal(T value, Encoder<? super T> encoder) {
    return new Source(Map.of(), scope -> Values.copy(encoder.encode(value), false));
  }

  /**
   * Creates a source from a snapshot of a JSON-compatible value. Each expansion receives its own
   * copy, so later mutations to the original value do not affect the source.
   *
   * @param data the JSON-compatible value to snapshot
   * @return a reusable source containing the snapshot
   * @throws IllegalArgumentException if {@code data} contains an unsupported value
   */
  public static Source literal(Object data) {
    Object snapshot = Values.copy(data, false);
    return new Source(Map.of(), scope -> Values.copy(snapshot));
  }

  static void validateBinding(String name, Object value) {
    if (!(value instanceof Integer || value instanceof Float || value instanceof Double
        || value instanceof Boolean || value instanceof String)) {
      throw new IllegalArgumentException("Unsupported JSONM environment value for " + name + ": " + value);
    }
  }

  /**
   * Adds a provider after the providers already registered. Register providers before sharing this
   * expander with other threads.
   *
   * @param loader the provider to add
   * @return this expander for further configuration
   * @throws NullPointerException if {@code loader} is {@code null}
   */
  public Jsonm register(ModuleLoader loader) {
    loaders.add(Objects.requireNonNull(loader));
    return this;
  }

  private Source load(String id) {
    if (id.equals(Standard.ID)) {
      return Standard.SOURCE;
    }
    for (var loader : loaders) {
      var source = loader.load(id);
      if (source != null) {
        return source;
      }
    }
    throw new IllegalArgumentException("Unknown JSONM module " + id);
  }

  /**
   * Expands a document and converts its value to a host representation.
   *
   * @param id      the root document identifier
   * @param decoder conversion from the expanded JSON value to the requested host type
   * @param <T>     the decoded host type
   * @return the decoded host value
   * @throws IllegalArgumentException if document lookup, expansion, or decoding fails
   */
  public <T> T decode(String id, Decoder<T> decoder) {
    return decoder.decode(expand(id));
  }

  /**
   * Expands a document with environment bindings and converts its value to a host representation.
   *
   * @param id          the root document identifier
   * @param environment values available to document expressions
   * @param decoder     conversion from the expanded JSON value to the requested host type
   * @param <T>         the decoded host type
   * @return the decoded host value
   * @throws IllegalArgumentException if a binding is unsupported or document lookup, expansion,
   *                                  or decoding fails
   */
  public <T> T decode(String id, Map<String, ?> environment, Decoder<T> decoder) {
    return decoder.decode(expand(id, environment));
  }

  /**
   * Evaluates a root source without arguments. The root supplies {@code self} and
   * {@code namespace} throughout nested calls, while {@code source} identifies the current document.
   * @param id the root source identifier
   * @return the evaluated document value
   * @throws IllegalArgumentException if lookup, argument binding, or evaluation fails, including recursive calls
   */
  public Object expand(String id) {
    return expand(id, Map.of());
  }

  /**
   * Expands a document with case-sensitive environment variables shared by all nested calls.
   * The variables are snapshotted for this expansion and never stored on the source.
   *
   * @param id          root source
   * @param environment names bound to Integer, Float, Double, String or Boolean values for
   *                    line directives and value expressions
   * @return the evaluated value
   * @throws IllegalArgumentException if a binding is unsupported or lookup or evaluation fails
   */
  public Object expand(String id, Map<String, ?> environment) {
    var snapshot = Map.copyOf(environment);
    validate(snapshot);
    Object result = evaluate(id, snapshot, new Imports(this::load, false));
    Values.checkOutput(result);
    return result;
  }

  /**
   * Prepares a document against bindings that remain fixed for every later evaluation. Static
   * root fields are copied on reuse, while unresolved expressions run against fresh runtime
   * bindings without retaining an expansion scope.
   *
   * @param id    the root document identifier
   * @param known bindings fixed during preparation
   * @return a reusable template that evaluates unresolved expressions on demand
   * @throws IllegalArgumentException if a binding is unsupported, lookup fails, or preparation
   *                                  evaluates an invalid selected expression
   */
  public JsonmTemplate prepare(String id, Map<String, ?> known) {
    var snapshot = Map.copyOf(known);
    validate(snapshot);
    return prepare(id, snapshot, this::load);
  }

  /**
   * Prepares each field of an object as an independent template. Field names and spread objects
   * must be fully known during preparation.
   *
   * @param id root source identifier for the object to prepare
   * @param known values fixed for every returned field template
   * @return immutable templates keyed by their resolved field names
   * @throws IllegalArgumentException if the source is not an object, a field key is dynamic,
   *                                  preparation fails, or a spread remains unresolved
   */
  public Map<String, JsonmTemplate> prepareFields(String id, Map<String, ?> known) {
    var snapshot = Map.copyOf(known);
    validate(snapshot);
    Source document = load(id);
    if (!(document.body instanceof Parser.ObjectBody object)) {
      throw new IllegalArgumentException("Expected an object literal in " + id);
    }
    var templates = new LinkedHashMap<String, JsonmTemplate>();
    for (var field : object.fields()) {
      var key = field.key();
      if (key != null && key.contains("${")) {
        throw new IllegalArgumentException("Dynamic field name in " + id + ": " + key);
      }
      var source = new Source(document.parameters, object.declarations().wrap(field.value()), document.includes,
          document.definitions, document.exports, document.aliases, document.hidden, document.function);
      try {
        var template = prepare(id, snapshot, path -> path.equals(id) ? source : load(path));
        if (key != null) {
          templates.put(key, template);
        } else {
          if (!template.isConstant()) throw new IllegalArgumentException("Dynamic field spread");
          Builtins.object(template.evaluate(Map.of())).forEach((name, value) ->
              templates.put(name, new JsonmTemplate(true, ignored -> Values.copy(value))));
        }
      } catch (IllegalArgumentException error) {
        throw new IllegalArgumentException("Failed preparing " + id + " field " + key, error);
      }
    }
    return Collections.unmodifiableMap(templates);
  }

  private JsonmTemplate prepare(String id, Map<String, ?> snapshot, Function<String, Source> provider) {
    Imports preparation = new Imports(provider, true);
    try {
      Object result = evaluate(id, snapshot, preparation);
      Values.checkOutput(result);
      return new JsonmTemplate(true, ignored -> Values.copy(result));
    } catch (DeferredInput deferred) {
      var sources = Map.copyOf(preparation.sources);
      var constants = Collections.unmodifiableMap(preparation.fields);
      return new JsonmTemplate(false, runtime -> {
        validate(runtime);
        var bindings = new HashMap<String, Object>(runtime);
        bindings.putAll(snapshot);
        Imports imports = new Imports(name -> sources.containsKey(name) ? sources.get(name) : load(name), false);
        imports.fields = constants;
        Object result = evaluate(id, bindings, imports);
        Values.checkOutput(result);
        return result;
      });
    }
  }

  private Object evaluate(String id, Map<String, ?> environment, Imports imports) {
    var scope = new Scope(imports, id, id, new LinkedHashSet<>(), Map.of(), environment, Map.of(), Set.of());
    return scope.invoke(id, List.of(), Map.of());
  }

  interface Expression {
    Object eval(Scope scope);
  }

  /**
   * Represents a document ready for expansion by {@link Jsonm}. A source can be reused
   * across threads when its underlying data is safe for concurrent reads.
   */
  public static final class Source {
    private final Map<String, @Nullable Expression> parameters;
    private final Expression body;
    private final boolean function;
    private final List<String> includes;
    private final Map<String, Source> definitions;
    private final Set<String> exports;
    private final Map<String, String> aliases;
    private final Set<String> hidden;

    Source(Map<String, @Nullable Expression> parameters, Expression body) {
      this(parameters, body, false);
    }

    Source(Map<String, @Nullable Expression> parameters, Expression body, boolean function) {
      this(parameters, body, List.of(), Map.of(), Set.of(), Map.of(), Set.of(), function);
    }

    Source(Map<String, @Nullable Expression> parameters, Expression body, List<String> includes,
           Map<String, Source> definitions, Set<String> exports, Map<String, String> aliases, Set<String> hidden, boolean function) {
      this.function = function;
      this.hidden = Set.copyOf(hidden);
      this.aliases = Map.copyOf(aliases);
      this.exports = Set.copyOf(exports);
      this.includes = List.copyOf(includes);
      this.definitions = Map.copyOf(definitions);
      this.parameters = parameters;
      this.body = body;
    }

    /**
     * Checks whether any declared parameter lacks a default. Nested calls are not checked.
     *
     * @return {@code true} if the caller must supply at least one argument
     */
    public boolean requiresArguments() {
      return parameters.values().stream().anyMatch(Objects::isNull);
    }

    boolean exportsName(String name) {
      return exports.contains(name);
    }
  }

  private record Target(String id, String name) {
    @Override
    public String toString() {
      return name.isEmpty() ? id : id + "@" + name;
    }
  }

  /** Linked once per expansion. Only explicit declarations are exported to the importer. */
  private final class Imports {
    @Nullable Macro function(String name) {
      Macro function = functions.get(name);
      if (function != null && preparing) throw new DeferredInput();
      return function;
    }

    Object merge(Object left, Object right) {
      if (merger == null) return String.valueOf(left) + right;
      return Objects.requireNonNull(merger.apply(left, right), "JSONM merge returned null");
    }

    boolean acceptsHostValues() {
      return merger != null;
    }

    private final Function<String, Source> provider;
    private final Map<String, Source> sources = new HashMap<>();
    private final Map<String, Map<String, Target>> visible = new HashMap<>();
    private final Set<Source> active = new HashSet<>();
    private final Map<Target, Object> constants = new HashMap<>();
    private final Map<String, Object> loaded = new HashMap<>();
    private final Set<String> linking = new LinkedHashSet<>();

    private final boolean preparing;
    private Map<Expression, Object> fields = Map.of();
    private @Nullable Scope entry;

    Imports(Function<String, Source> provider, boolean preparing) {
      this.preparing = preparing;
      if (preparing) {
        fields = new IdentityHashMap<>();
      }
      this.provider = provider;
    }

    Source link(String id) {
      Source existing = sources.get(id);
      if (existing != null) {
        return existing;
      }
      if (!linking.add(id)) {
        throw new IllegalArgumentException("Recursive @include " + linking + " -> " + id);
      }
      var source = provider.apply(id);
      var names = new HashMap<String, Target>();
      for (String name : source.definitions.keySet()) {
        names.put(name, new Target(id, name));
      }
      for (String path : source.includes) {
        String other = resolve(id, path);
        var library = link(other);
        if (library.exports.isEmpty()) {
          throw new IllegalArgumentException("No @define in " + other);
        }
        for (String name : library.exports) {
          var previous = names.putIfAbsent(name, new Target(other, name));
          if (previous != null) {
            throw new IllegalArgumentException("Conflicting @" + name + " in " + previous.id + " and " + other);
          }
        }
      }
      linking.remove(id);
      sources.put(id, source);
      visible.put(id, names);
      return source;
    }
  }

  /**
   * Provides bindings for one call within a thread-confined expansion.
   *
   * @param imports     links declarations in this expansion
   * @param root        the document that establishes the expansion identity
   * @param current     the source used for relative names
   * @param chain       the active calls in this expansion
   * @param locals      the values visible to expressions in this call
   * @param environment immutable definitions shared within the expansion
   */
  record Scope(Imports imports, String root, String current, Set<Target> chain,
               Map<String, Object> locals, Map<String, ?> environment,
               Map<String, Expression> nested, Set<String> hidden) {
    private static final Pattern VARIABLE = Pattern.compile("[$][{]([A-Za-z_][.\\w]*)[}]");

    Object mapIndexed(Object source, Expression body) {
      // Only the invocation owns these bindings. Each nested mapping creates its own scope.
      var bindings = new HashMap<>(locals);
      var child = new Scope(imports, root, current, chain, bindings, environment, nested, hidden);
      if (source instanceof List<?> list) {
        var output = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
          bindings.put("i", i);
          output.add(body.eval(child));
        }
        return output;
      }
      if (source instanceof Map<?, ?> object) {
        var output = new LinkedHashMap<String, Object>();
        for (var entry : object.entrySet()) {
          String key = (String) entry.getKey();
          bindings.put("i", key);
          output.put(key, body.eval(child));
        }
        return output;
      }
      throw new IllegalArgumentException("Expected a list or object as the first argument to @mapi");
    }

    boolean preparing() {
      return imports.preparing;
    }

    boolean rootFields() {
      return this == imports.entry && (preparing() || !imports.fields.isEmpty());
    }

    Object field(Expression field) {
      Object known = imports.fields.get(field);
      if (known != null) {
        return Values.copy(known);
      }
      Object value = field.eval(this);
      if (preparing()) {
        Values.checkOutput(value);
        imports.fields.put(field, Values.copy(value));
      }
      return value;
    }

    Object variable(String name) {
      Object result = locals.containsKey(name) ? locals.get(name) : environment.get(name);
      if (result == null) {
        if (preparing()) {
          throw new DeferredInput();
        }
        throw new MissingValue("Unknown parameter $" + name);
      }
      return Values.copy(result);
    }

    Object singlePart(Object value) {
      if (imports.acceptsHostValues() && Values.isOpaque(value)) return value;
      return String.valueOf(value);
    }

    Object merge(Object left, Object right) {
      return imports.merge(left, right);
    }

    String interpolate(String text) {
      return VARIABLE.matcher(text).replaceAll(match ->
          Matcher.quoteReplacement(String.valueOf(lookup(match.group(1)))));
    }

    Scope nested(Map<String, Source> declarations, Set<String> removed) {
      var macros = new HashMap<>(nested);
      var blocked = new HashSet<>(hidden);
      blocked.addAll(removed);
      removed.forEach(macros::remove);
      var scope = new Scope(imports, root, current, chain, locals, environment, macros, blocked);
      declarations.forEach((name, source) -> {
        Macro macro = scope.closure(source);
        macros.put(name, ignored -> source.function ? macro : macro.apply());
      });
      return scope;
    }

    Macro closure(Source source) {
      var captures = Map.copyOf(locals);
      return new Macro(source.parameters.size(), (args, named) -> {
        if (!imports.active.add(source)) {
          throw new IllegalArgumentException("Recursive local macro");
        }
        try {
          var scope = new Scope(imports, root, current, chain, new HashMap<>(captures), environment, nested, hidden);
          return scope.evaluate(source, args, named);
        } finally {
          imports.active.remove(source);
        }
      });
    }

    Object lookup(String path) {
      int dot = path.indexOf('.');
      if (dot < 0) {
        return variable(path);
      }
      Object value = variable(path.substring(0, dot));
      for (String key : path.substring(dot + 1).split("[.]")) {
        value = Builtins.accessChild(value, key);
      }
      return value;
    }

    Object require(String path) {
      String id = resolve(current, path);
      Object cached = imports.loaded.get(id);
      if (cached == null) {
        cached = invoke(id, List.of(), Map.of());
        imports.loaded.put(id, cached);
      }
      return Values.copy(cached);
    }

    /**
     * Evaluates a built-in operation or calls a document. Document names inherit the current
     * namespace when unqualified.
     *
     * @param name  the call target before interpolation
     * @param args  the positional values
     * @param named the arguments supplied by name
     * @return the operation or document result
     * @throws IllegalArgumentException if the target or its arguments are invalid
     */
    Object call(String name, List<Object> args, Map<String, Object> named) {
      return Macro.of(reference(name)).call().invoke(args, named);
    }

    Object reference(String name) {
      String path = interpolate(name);
      Expression local = nested.get(path);
      if (local != null) {
        return local.eval(this);
      }
      if (Primitives.names().contains(path)) {
        return Primitives.reference(path);
      }
      if (!imports.visible.get(current).containsKey(path)) {
        Macro function = imports.function(path);
        if (function != null) return function;
      }
      int dot = path.indexOf('.');
      if (dot > 0) {
        String prefix = path.substring(0, dot);
        if (nested.containsKey(prefix) || !imports.link(current).aliases.containsKey(prefix)
            && imports.visible.get(current).containsKey(prefix)) {
          Object item = reference(prefix);
          for (String part : path.substring(dot + 1).split("[.]")) {
            item = Builtins.accessChild(item, part);
          }
          return item;
        }
      }
      Target target = resolveMacro(path);
      Source document = imports.link(target.id);
      Source source = target.name.isEmpty() ? document : document.definitions.get(target.name);
      if (!source.function) {
        return invoke(target, List.of(), Map.of());
      }
      return new Macro(source.parameters.size(), (args, named) -> invoke(target, args, named));
    }

    private Target resolveMacro(String path) {
      int dot = path.indexOf('.');
      if (dot > 0) {
        String alias = path.substring(0, dot);
        String library = imports.link(current).aliases.get(alias);
        if (library != null) {
          String id = resolve(current, library);
          String member = path.substring(dot + 1);
          if (!imports.link(id).exports.contains(member)) {
            throw new IllegalArgumentException("Unknown macro " + member + " in " + id);
          }
          return new Target(id, member);
        }
      }
      Target macro = imports.visible.get(current).get(path);
      if (macro != null && !hidden.contains(path)) {
        return macro;
      }
      if (!hidden.contains("std") && !hidden.contains(path) && !imports.link(current).hidden.contains("std")
          && !imports.link(current).hidden.contains(path) && Standard.SOURCE.exports.contains(path)) {
        return new Target(Standard.ID, path);
      }
      return new Target(resolve(current, path), "");
    }

    /**
     * Evaluates a source with fresh bindings. Defaults can use earlier parameters, and
     * a source may be called again after its previous call returns.
     *
     * @param id    the exact source identifier
     * @param args  the positional values in declaration order
     * @param named the arguments supplied by name
     * @return the evaluated source body
     * @throws IllegalArgumentException if the call is recursive or expansion fails
     */
    Object invoke(String id, List<Object> args, Map<String, Object> named) {
      return invoke(new Target(id, ""), args, named);
    }

    private Object invoke(Target target, List<Object> args, Map<String, Object> named) {
      String id = target.id;
      if (!chain.add(target)) {
        throw new IllegalArgumentException("Recursive call " + chain + " -> " + target);
      }
      try {
        Source document = imports.link(id);
        Source source = target.name.isEmpty() ? document : document.definitions.get(target.name);
        boolean constant = !target.name.isEmpty() && !source.function;
        if (constant && imports.constants.containsKey(target)) {
          return Values.copy(imports.constants.get(target));
        }
        var bindings = new HashMap<String, Object>();
        String file = root.substring(Math.max(root.lastIndexOf('/'), root.indexOf(':')) + 1);
        bindings.put("self", file);
        bindings.put("namespace", namespace(root));
        bindings.put("source", id);
        Scope scope = new Scope(imports, root, id, chain, bindings, environment, Map.of(), Set.of());
        if (chain.size() == 1 && target.name.isEmpty()) {
          imports.entry = scope;
        }
        Object result = scope.evaluate(source, args, named);
        if (constant) {
          imports.constants.put(target, Values.copy(result));
        }
        return result;
      } catch (DeferredInput deferred) {
        throw deferred;
      } catch (RuntimeException failure) {
        throw new IllegalArgumentException(target + " -> " + failure.getMessage(), failure);
      } finally {
        chain.remove(target);
      }
    }

    private Object evaluate(Source source, List<Object> args, Map<String, Object> named) {
      int index = 0;
      for (var param : source.parameters.entrySet()) {
        String key = param.getKey();
        Object value = named.get(key);
        if (index < args.size()) {
          if (value != null) {
            throw new IllegalArgumentException("Duplicate argument " + key);
          }
          value = args.get(index++);
        }
        if (value == null) {
          if (param.getValue() == null) {
            throw new IllegalArgumentException("Missing argument " + key);
          }
          value = param.getValue().eval(this);
        }
        locals.put(key, value);
      }
      if (index != args.size() || !source.parameters.keySet().containsAll(named.keySet())) {
        throw new IllegalArgumentException("Unexpected arguments " + named.keySet());
      }
      return source.body.eval(this);
    }
  }
}
