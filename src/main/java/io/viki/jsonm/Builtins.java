package io.viki.jsonm;

import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Defines JSONM operations on evaluated values. Calls have no shared mutable state,
 * but callers must own mutable arguments that an operation may modify.
 */
final class Builtins {
  /** Call names reserved for built-in operations before resource lookup. */
  static final Set<String> NAMES = Set.of("get", "put", "listConcat", "flatten", "keys", "vals",
      "concat", "repeat", "split", "join", "upper", "lower", "cap", "uncap", "contains",
      "map", "select", "discard", "remove", "union");

  @SuppressWarnings("unchecked")
  static List<Object> list(Object value) {
    if (value instanceof List<?> list) {
      return (List<Object>) list;
    }
    throw new IllegalArgumentException("Expected a list");
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> object(Object value) {
    if (value instanceof Map<?, ?> object) {
      return (Map<String, Object>) object;
    }
    throw new IllegalArgumentException("Expected an object");
  }

  static String key(Object value) {
    if (value instanceof String text) {
      return text;
    }
    throw new IllegalArgumentException("Expected a string key");
  }

  private static int subscript(Object key) {
    if (key instanceof Integer index && index >= 0) {
      return index;
    }
    throw new IllegalArgumentException("Expected nonnegative integer list index, got " + key);
  }

  private static @Nullable Object child(Object parent, Object step) {
    if (parent instanceof List<?> list) {
      return subscript(step) < list.size() ? list.get(subscript(step)) : null;
    }
    return object(parent).get(key(step));
  }

  /** Resolves one path step and distinguishes an absent value from a valid child. */
  static Object accessChild(Object parent, Object key) {
    Object result = child(parent, key);
    if (result == null) {
      throw new MissingValue("Missing key or index " + key);
    }
    return result;
  }

  /**
   * Reads or writes a path while preserving the root value returned to the caller.
   *
   * @param name the built-in operation, either {@code get} or {@code put}
   * @param args the operation arguments in source order
   * @return the selected value or the root object after a write
   * @throws IllegalArgumentException if the path or its container types are invalid
   */
  private static Object access(String name, List<Object> args) {
    boolean write = name.equals("put");
    if (args.size() < 2 || args.size() > 3 || write && args.size() != 3) {
      throw new IllegalArgumentException(write ? "Expected @put(value, path, replacement)"
          : "Expected @get(value, path[, default])");
    }
    Object root = args.get(0);
    Object path = args.get(1);
    int length = path instanceof List<?> steps ? steps.size() : 1;
    if (length == 0) {
      throw new IllegalArgumentException("Empty @" + name + " path");
    }
    Object cursor = root;
    for (int i = 0; i < length; i++) {
      Object step = path instanceof List<?> steps ? Objects.requireNonNull(steps.get(i)) : path;
      try {
        if (write && i == length - 1) {
          Object replacement = args.get(2);
          if (cursor instanceof List<?> list) {
            int index = subscript(step);
            if (index >= list.size()) {
              throw new IllegalArgumentException("Index outside list: " + index);
            }
            list(cursor).set(index, replacement);
          } else {
            object(cursor).put(key(step), replacement);
          }
          return root;
        }
        Object next = child(cursor, step);
        if (next == null) {
          if (!write && args.size() == 3) {
            return args.get(2);
          }
          if (!write || !(cursor instanceof Map<?, ?> parent)) {
            throw new IllegalArgumentException("Missing key or index " + step);
          }
          next = new LinkedHashMap<String, Object>();
          object(parent).put(key(step), next);
        }
        cursor = next;
      } catch (IllegalArgumentException cause) {
        throw new IllegalArgumentException("@" + name + " step " + (i + 1) + " -> " + cause.getMessage(), cause);
      }
    }
    return cursor;
  }

  private static String text(Object value) {
    if (value instanceof String string) {
      return string;
    }
    throw new IllegalArgumentException("Expected a string, got " + value);
  }

  /** Applies a whole-string or first-code-point case operation using locale-independent rules. */
  private static String changeCase(String name, Object input) {
    String value = text(input);
    if (value.isEmpty()) {
      return value;
    }
    int end = switch (name) {
      case "cap", "uncap" -> value.offsetByCodePoints(0, 1);
      default -> value.length();
    };
    String prefix = value.substring(0, end);
    String changed = switch (name) {
      case "upper", "cap" -> prefix.toUpperCase(Locale.ROOT);
      default -> prefix.toLowerCase(Locale.ROOT);
    };
    return changed + value.substring(end);
  }

  /**
   * Creates a membership predicate for lists, object keys, and strings.
   *
   * @param source the collection or string being searched
   * @return a predicate that tests whether a candidate belongs to the source
   * @throws IllegalArgumentException if the source is not a supported collection or string
   */
  static Predicate<Object> membership(Object source) {
    if (source instanceof Map<?, ?> map) {
      return item -> map.get(key(item)) != null;
    }
    if (source instanceof String string) {
      return item -> string.contains(text(item));
    }
    var members = new HashSet<Object>();
    list(source).forEach(members::add);
    return members::contains;
  }

  /**
   * Joins all text parts or concatenates all list parts, preserving their encounter order.
   *
   * @param args the values to combine
   * @return the combined string or list
   * @throws IllegalArgumentException if the arguments mix strings and lists or contain another type
   */
  private static Object concat(List<Object> args) {
    Iterable<Object> parts = args.size() == 1 && args.get(0) instanceof List<?> ? list(args.get(0)) : args;
    var strings = new StringBuilder();
    var items = new ArrayList<Object>();
    boolean lists = false;
    boolean texts = false;
    for (Object part : parts) {
      if (part instanceof List<?> values) {
        lists = true;
        values.forEach(items::add);
      } else {
        texts = true;
        strings.append(text(part));
      }
      if (lists && texts) {
        throw new IllegalArgumentException("@concat cannot mix lists and strings");
      }
    }
    return lists ? items : strings.toString();
  }

  /**
   * Evaluates a built-in call on positional arguments. Results may share input values,
   * and {@code @put} and {@code @discard} modify their owned input. For discard, missing keys at any
   * depth silently skip only the affected path. Empty paths, non-string keys and
   * existing non-object parents are invalid.
   *
   * @param name the reserved operation name
   * @param args the evaluated arguments in call order
   * @return the operation result
   * @throws IllegalArgumentException if the operation, arguments, or requested path is invalid
   */
  static Object apply(String name, List<Object> args) {
    if (args.isEmpty()) {
      throw new IllegalArgumentException("Missing arguments to @" + name);
    }
    Object first = args.get(0);
    var rest = args.subList(1, args.size());
    if (name.equals("get") || name.equals("put")) {
      return access(name, args);
    }
    var result = new LinkedHashMap<String, Object>();
    switch (name) {
      case "concat" -> {
        return concat(args);
      }
      case "upper", "lower", "cap", "uncap" -> {
        if (args.size() != 1) {
          throw new IllegalArgumentException("Expected one argument to @" + name);
        }
        if (!(first instanceof List<?> values)) {
          return changeCase(name, first);
        }
        var output = new ArrayList<Object>();
        for (Object item : values) {
          output.add(changeCase(name, item));
        }
        return output;
      }
      case "repeat", "split", "join", "contains" -> {
        if (args.size() != 2) {
          throw new IllegalArgumentException("Expected two arguments to @" + name);
        }
        Object second = args.get(1);
        if (name.equals("contains")) {
          return membership(first).test(second);
        }
        if (name.equals("repeat")) {
          if (!(second instanceof Integer count) || count < 0) {
            throw new IllegalArgumentException("@repeat requires a nonnegative integer count");
          }
          return text(first).repeat(count);
        }
        String separator = text(second);
        if (name.equals("join")) {
          var joined = new StringJoiner(separator);
          for (Object item : list(first)) {
            joined.add(text(item));
          }
          return joined.toString();
        }
        var parts = new ArrayList<Object>();
        String input = text(first);
        if (separator.isEmpty()) {
          input.codePoints().forEach(cp -> parts.add(Character.toString(cp)));
        } else {
          Collections.addAll(parts, input.split(Pattern.quote(separator), -1));
        }
        return parts;
      }
      case "listConcat" -> {
        var joined = new ArrayList<Object>();
        for (Object arg : args) {
          list(arg).forEach(joined::add);
        }
        return joined;
      }
      case "flatten", "keys", "vals" -> {
        if (args.size() != 1) {
          throw new IllegalArgumentException("Expected @" + name + "(object)");
        }
        var values = new ArrayList<Object>();
        for (var entry : object(first).entrySet()) {
          if (name.equals("keys")) {
            values.add(entry.getKey());
          } else if (name.equals("vals")) {
            values.add(entry.getValue());
          } else {
            var pair = new ArrayList<Object>();
            pair.add(entry.getKey());
            pair.add(entry.getValue());
            values.add(pair);
          }
        }
        return values;
      }
      case "map" -> {
        if (args.size() != 2) {
          throw new IllegalArgumentException("Expected @map(keys, value)");
        }
        for (Object k : list(first)) {
          result.put(key(k), Values.copy(args.get(1)));
        }
      }
      case "select" -> {
        object(first);
        for (Object k : rest) {
          Object value = child(first, k);
          if (value == null) {
            throw new IllegalArgumentException("Missing key " + key(k));
          }
          result.put(key(k), value);
        }
      }
      case "discard" -> {
        var base = object(first);
        paths:
        for (Object k : rest) {
          var parent = base;
          if (k instanceof List<?> path) {
            for (int i = 0; i < path.size() - 1; i++) {
              Object child = parent.get(key(Objects.requireNonNull(path.get(i))));
              if (child == null) {
                continue paths;
              }
              parent = object(child);
            }
            if (path.isEmpty()) {
              throw new IllegalArgumentException("Empty discard path");
            }
            k = Objects.requireNonNull(path.get(path.size() - 1));
          }
          parent.remove(key(k));
        }
        return base;
      }
      case "union" -> {
        var seen = new LinkedHashSet<Object>();
        for (Object arg : args) {
          for (Object entry : list(arg)) {
            seen.add(entry);
          }
        }
        return new ArrayList<Object>(new ArrayList<>(seen));
      }
      case "remove" -> {
        var removed = new HashSet<>(rest);
        var kept = new ArrayList<Object>();
        for (Object entry : list(first)) {
          if (!removed.contains(entry)) {
            kept.add(entry);
          }
        }
        return kept;
      }
      default -> throw new IllegalArgumentException(name);
    }
    return result;
  }
}
