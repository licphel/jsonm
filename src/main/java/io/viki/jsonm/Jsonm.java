package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

import java.util.*;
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
 * {@code @define name(parameters) value} declarations. For a macro without parameters,
 * {@code @define name value} is equivalent to {@code @define name() value}.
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
 * {@code @union} keeps distinct elements in encounter order. {@code @concact} retains duplicates.
 * {@code @keys}, {@code @vals} and {@code @flatten} preserve object iteration order.
 * {@code @mapi(collection, body)} evaluates the collection once and the body once per entry.
 * Lists bind {@code $i} to a zero-based integer, objects to the original string key.
 * The output preserves the collection shape and keys. Use {@code ${i}} in text or pass
 * {@code $i} to a macro. Nested mappings shadow the binding only within their own bodies.
 * {@code @filter} evaluates a predicate per element with value and index bindings, plus key for objects.
 * {@code @contains} tests list membership, object keys or substrings. A filter indexes each referenced
 * list once per evaluation. String operations include {@code @concat}, {@code @join}, {@code @split},
 * {@code @repeat}, {@code @upper}, {@code @lower}, {@code @cap} and {@code @uncap}.
 * {@code @choice} evaluates only the branch selected by the expansion flags.
 *
 * <p>Each expansion owns its bindings and recursion stack. Provider access follows provider threading rules.
 */
public final class Jsonm {
  private final List<ModuleLoader> loaders = new ArrayList<>();

  public Jsonm(ModuleLoader... loaders) {
    for (var loader : loaders) register(loader);
  }

  /** Register in search order before publishing this instance to other threads. */
  public Jsonm register(ModuleLoader loader) {
    loaders.add(Objects.requireNonNull(loader));
    return this;
  }

  private Source load(String id) {
    for (var loader : loaders) {
      var source = loader.load(id);
      if (source != null) return source;
    }
    throw new IllegalArgumentException("Unknown JSONM module " + id);
  }

  private static String namespace(String id) {
    int separator = id.indexOf(':');
    return separator < 0 ? "" : id.substring(0, separator);
  }

  private static String resolve(String current, String path) {
    if (path.contains(":")) return path;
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

  /** Encode on each expansion. The caller coordinates mutation of the retained input. */
  public static <T> Source literal(T value, Encoder<? super T> encoder) {
    return new Source(Map.of(), scope -> Values.copy(encoder.encode(value)));
  }

  public <T> T decode(String id, Decoder<T> decoder) {
    return decoder.decode(expand(id));
  }

  public <T> T decode(String id, Map<String, ?> environment, Decoder<T> decoder) {
    return decoder.decode(expand(id, environment));
  }

  /** Snapshot a JSON value. Every expansion owns its result. */
  public static Source literal(Object data) {
    Object snapshot = Values.copy(data);
    return new Source(Map.of(), scope -> Values.copy(snapshot));
  }

  /**
   * Evaluates a root source without arguments. The root supplies {@code self} and
   * {@code namespace} throughout nested calls, while {@code source} identifies the current document.
   *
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
   * @param id root source
   * @param environment names bound to Integer, Float, Double, String or Boolean values for
   *                    line directives, {@code @expr} and {@code @choice}
   * @return the evaluated value
   */
  public Object expand(String id, Map<String, ?> environment) {
    var snapshot = Map.copyOf(environment);
    snapshot.forEach(Jsonm::validateBinding);
    return new Scope(new Imports(this::load), id, id, new LinkedHashSet<>(), Map.of(), snapshot)
        .invoke(id, List.of(), Map.of());
  }

  static void validateBinding(String name, Object value) {
    if (!(value instanceof Integer || value instanceof Float || value instanceof Double
        || value instanceof Boolean || value instanceof String)) {
      throw new IllegalArgumentException("Unsupported JSONM environment value for " + name + ": " + value);
    }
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
    private final List<String> includes;
    private final Map<String, Source> definitions;
    private final Set<String> exports;
    private final Map<String, String> aliases;

    Source(Map<String, @Nullable Expression> parameters, Expression body) {
      this(parameters, body, List.of(), Map.of(), Set.of(), Map.of());
    }

    Source(Map<String, @Nullable Expression> parameters, Expression body, List<String> includes,
           Map<String, Source> definitions, Set<String> exports, Map<String, String> aliases) {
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
  }

  private record Target(String id, String name) {
    @Override public String toString() {
      return name.isEmpty() ? id : id + "@" + name;
    }
  }

  /** Linked once per expansion. Only explicit declarations are exported to the importer. */
  private static final class Imports {
    private final Function<String, Source> provider;
    private final Map<String, Source> sources = new HashMap<>();
    private final Map<String, Map<String, Target>> visible = new HashMap<>();
    private final Map<String, Object> loaded = new HashMap<>();
    private final Set<String> linking = new LinkedHashSet<>();

    Imports(Function<String, Source> provider) {
      this.provider = provider;
    }

    Source link(String id) {
      Source existing = sources.get(id);
      if (existing != null) return existing;
      if (!linking.add(id)) throw new IllegalArgumentException("Recursive @include " + linking + " -> " + id);
      var source = provider.apply(id);
      var names = new HashMap<String, Target>();
      for (String name : source.definitions.keySet()) names.put(name, new Target(id, name));
      for (String path : source.includes) {
        String other = resolve(id, path);
        var library = link(other);
        if (library.exports.isEmpty()) throw new IllegalArgumentException("No @define in " + other);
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
   * @param imports links declarations in this expansion
   * @param root the document that establishes the expansion identity
   * @param current the source used for relative names
   * @param chain the active calls in this expansion
   * @param locals the values visible to expressions in this call
   * @param environment immutable definitions shared within the expansion
   */
  record Scope(Imports imports, String root, String current, Set<Target> chain,
               Map<String, Object> locals, Map<String, ?> environment) {
    private static final Pattern VARIABLE = Pattern.compile("[$][{]([A-Za-z_]\\w*)[}]");

    Object mapIndexed(Object source, Expression body) {
      // Only the invocation owns these bindings. Each nested mapping creates its own scope.
      var bindings = new HashMap<>(locals);
      var child = new Scope(imports, root, current, chain, bindings, environment);
      if (source instanceof List<?> list) {
        var output = new ArrayList<Object>();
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

    Object variable(String name) {
      Object result = locals.get(name);
      if (result == null) {
        throw new IllegalArgumentException("Unknown parameter $" + name);
      }
      return Values.copy(result);
    }

    String interpolate(String text) {
      return VARIABLE.matcher(text).replaceAll(match ->
          Matcher.quoteReplacement(String.valueOf(variable(match.group(1)))));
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
     * @param name the call target before interpolation
     * @param args the positional values
     * @param named the arguments supplied by name
     * @return the operation or document result
     * @throws IllegalArgumentException if the target or its arguments are invalid
     */
    Object call(String name, List<Object> args, Map<String, Object> named) {
      String path = interpolate(name);
      if (Builtins.NAMES.contains(path)) {
        if (!named.isEmpty()) {
          throw new IllegalArgumentException("Named argument to @" + path);
        }
        return Builtins.apply(path, args);
      }
      int dot = path.indexOf('.');
      if (dot > 0) {
        String alias = path.substring(0, dot);
        Source document = imports.link(current);
        String library = document.aliases.get(alias);
        if (library != null) {
          String id = resolve(current, library);
          String member = path.substring(dot + 1);
          if (!imports.link(id).exports.contains(member)) {
            throw new IllegalArgumentException("Unknown macro " + member + " in " + id);
          }
          return invoke(new Target(id, member), args, named);
        }
      }
      Target macro = imports.visible.get(current).get(path);
      if (macro != null) return invoke(macro, args, named);
      return invoke(resolve(current, path), args, named);
    }

    /**
     * Evaluates a source with fresh bindings. Defaults can use earlier parameters, and
     * a source may be called again after its previous call returns.
     *
     * @param id the exact source identifier
     * @param args the positional values in declaration order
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
        var bindings = new HashMap<String, Object>();
        String file = root.substring(Math.max(root.lastIndexOf('/'), root.indexOf(':')) + 1);
        bindings.put("self", file);
        bindings.put("namespace", namespace(root));
        bindings.put("source", id);
        Scope scope = new Scope(imports, root, id, chain, bindings, environment);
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
            value = param.getValue().eval(scope);
          }
          bindings.put(key, value);
        }
        if (index != args.size() || !source.parameters.keySet().containsAll(named.keySet())) {
          throw new IllegalArgumentException("Unexpected arguments " + named.keySet());
        }
        return source.body.eval(scope);
      } catch (RuntimeException failure) {
        throw new IllegalArgumentException(target + " -> " + failure.getMessage(), failure);
      } finally {
        chain.remove(target);
      }
    }
  }
}
