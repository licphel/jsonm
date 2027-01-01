package io.viki.jsonm;

import java.util.*;

/** Shared immutable primitive names. All iteration state belongs to a single application. */
final class Primitives {
  private static final Map<String, Primitive> TABLE = Map.ofEntries(
      Map.entry("getValue", new Primitive("get", 2)),
      Map.entry("setValue", new Primitive("put", 3)),
      Map.entry("getKeys", new Primitive("keys", 1)),
      Map.entry("getValues", new Primitive("vals", 1)),
      Map.entry("getEntries", new Primitive("flatten", 1)),
      Map.entry("selectKeys", new Primitive("select", 2)),
      Map.entry("discardKeys", new Primitive("discard", 2)),
      Map.entry("combineLists", new Primitive("concat", 2)),
      Map.entry("concatenateLists", new Primitive("listConcat", 2)),
      Map.entry("toUpperCase", new Primitive("upper", 1)),
      Map.entry("toLowerCase", new Primitive("lower", 1)),
      Map.entry("capitalizeFirst", new Primitive("cap", 1)),
      Map.entry("uncapitalizeFirst", new Primitive("uncap", 1)),
      Map.entry("splitString", new Primitive("split", 2)),
      Map.entry("joinStrings", new Primitive("join", 2)),
      Map.entry("testContains", new Primitive("contains", 2)),
      Map.entry("unionLists", new Primitive("union", 2)),
      Map.entry("removeValues", new Primitive("remove", 2)),
      Map.entry("transformCollection", new Primitive("map", 2)),
      Map.entry("filterCollection", new Primitive("filter", 2)),
      Map.entry("reduceCollection", new Primitive("fold", 3)),
      Map.entry("sortCollection", new Primitive("sort", 2)),
      Map.entry("flattenList", new Primitive("flat", 1)),
      Map.entry("repeatValue", new Primitive("repeat", 2)),
      Map.entry("createRange", new Primitive("range", 2)),
      Map.entry("zipLists", new Primitive("zip", 2)),
      Map.entry("getLength", new Primitive("len", 1)),
      Map.entry("getDistinct", new Primitive("distinct", 1)),
      Map.entry("buildObject", new Primitive("object", 1)),
      Map.entry("replaceString", new Primitive("replace", 3)),
      Map.entry("trimString", new Primitive("trim", 1)),
      Map.entry("formatString", new Primitive("fmt", 2)),
      Map.entry("getMinimum", new Primitive("min", 2)),
      Map.entry("getMaximum", new Primitive("max", 2)),
      Map.entry("clampNumber", new Primitive("clamp", 3)),
      Map.entry("roundDown", new Primitive("floor", 1)),
      Map.entry("roundUp", new Primitive("ceil", 1)),
      Map.entry("roundNumber", new Primitive("round", 1)),
      Map.entry("getAbsolute", new Primitive("abs", 1)),
      Map.entry("getPower", new Primitive("pow", 2)),
      Map.entry("getSquareRoot", new Primitive("sqrt", 1)),
      Map.entry("groupCollection", new Primitive("groupBy", 2)),
      Map.entry("indexCollection", new Primitive("indexBy", 2)),
      Map.entry("findValue", new Primitive("find", 3)),
      Map.entry("testAny", new Primitive("any", 2)),
      Map.entry("testAll", new Primitive("all", 2)),
      Map.entry("sliceList", new Primitive("slice", 3)),
      Map.entry("intersectLists", new Primitive("intersection", 2)),
      Map.entry("subtractLists", new Primitive("difference", 2)),
      Map.entry("buildFromKeys", new Primitive("fromKeys", 2)),
      Map.entry("applyRow", new Primitive("applyRow", 3)),
      Map.entry("renameKey", new Primitive("rename", 3)),
      Map.entry("partitionCollection", new Primitive("partition", 2)),
      Map.entry("chunkList", new Primitive("chunk", 2)),
      Map.entry("cartesianProduct", new Primitive("product", 2)),
      Map.entry("distinctByKey", new Primitive("uniqueBy", 2)),
      Map.entry("stringStartsWith", new Primitive("startsWith", 2)),
      Map.entry("stringEndsWith", new Primitive("endsWith", 2)),
      Map.entry("substringByCodePoint", new Primitive("substring", 3)),
      Map.entry("padStringStart", new Primitive("padStart", 3)),
      Map.entry("type", new Primitive("type", 1)),
      Map.entry("assert", new Primitive("assert", 2)));

  private Primitives() {
  }

  static Set<String> names() {
    return TABLE.keySet();
  }

  /** Creates the callable wrapper for a registered standard-library name. */
  static Macro reference(String name) {
    var primitive = TABLE.get(name);
    return new Macro(primitive.arity, (args, named) -> {
      if (!named.isEmpty()) {
        throw new IllegalArgumentException("Named argument to @" + name);
      }
      return apply(primitive, args);
    });
  }

  private static int integer(Object value) {
    if (value instanceof Number n && n.doubleValue() == n.intValue()) {
      return n.intValue();
    }
    throw new IllegalArgumentException("Expected integer, got " + value);
  }

  private static double number(Object value) {
    if (value instanceof Number n) {
      return n.doubleValue();
    }
    throw new IllegalArgumentException("Expected number, got " + value);
  }

  /**
   * Applies a standard operation after validating its argument count and value types.
   *
   * @param primitive the operation definition
   * @param args      evaluated positional arguments
   * @return the operation result
   * @throws IllegalArgumentException if the operation receives invalid arguments
   */
  private static Object apply(Primitive primitive, List<Object> args) {
    String op = primitive.operation;
    int count = args.size();
    if (op.equals("product")) {
      return product(args);
    }
    if (op.equals("range")) {
      if (count < 1 || count > 3) {
        throw new IllegalArgumentException("Expected range([start,] end[, step])");
      }
      int start = count == 1 ? 0 : integer(args.get(0));
      int end = integer(args.get(count == 1 ? 0 : 1));
      int step = count == 3 ? integer(args.get(2)) : 1;
      if (step == 0) {
        throw new IllegalArgumentException("Zero step");
      }
      var result = new ArrayList<Integer>();
      for (long i = start; step > 0 ? i < end : i > end; i += step) {
        result.add((int) i);
      }
      return result;
    }
    if (op.equals("fromKeys")) {
      return Builtins.apply("map", args);
    }
    if (Builtins.NAMES.contains(op) && !op.equals("repeat")
        && !(op.equals("map") && count == 2 && args.get(1) instanceof Macro)) {
      return Builtins.apply(op, args);
    }
    if (op.equals("fmt") && count > 0) {
      return String.format(Locale.ROOT, Builtins.key(args.get(0)), args.subList(1, count).toArray());
    }
    if (count != primitive.arity) {
      throw new IllegalArgumentException("Expected " + primitive.arity + " arguments to " + op);
    }
    Object first = args.get(0);
    return switch (op) {
      case "rename" -> {
        var fields = Builtins.object(first);
        String from = Builtins.key(args.get(1));
        String to = Builtins.key(args.get(2));
        if (!fields.containsKey(from)) {
          throw new IllegalArgumentException("Missing key " + from);
        }
        if (!from.equals(to) && fields.containsKey(to)) {
          throw new IllegalArgumentException("Duplicate key " + to);
        }
        var result = new LinkedHashMap<String, Object>();
        fields.forEach((key, value) -> result.put(key.equals(from) ? to : key, value));
        yield result;
      }
      case "chunk" -> {
        var values = Builtins.list(first);
        int size = integer(args.get(1));
        if (size <= 0) {
          throw new IllegalArgumentException("Expected positive chunk size");
        }
        var result = new ArrayList<List<Object>>();
        for (int start = 0; start < values.size(); ) {
          int end = start + Math.min(size, values.size() - start);
          result.add(new ArrayList<>(values.subList(start, end)));
          start = end;
        }
        yield result;
      }
      case "startsWith" -> Builtins.key(first).startsWith(Builtins.key(args.get(1)));
      case "endsWith" -> Builtins.key(first).endsWith(Builtins.key(args.get(1)));
      case "substring" -> {
        String text = Builtins.key(first);
        int start = integer(args.get(1));
        int end = integer(args.get(2));
        if (start < 0 || end < start || end > text.codePointCount(0, text.length())) {
          throw new IllegalArgumentException("Invalid substring bounds " + start + ".." + end);
        }
        yield text.substring(text.offsetByCodePoints(0, start), text.offsetByCodePoints(0, end));
      }
      case "padStart" -> {
        String text = first instanceof Number ? first.toString() : Builtins.key(first);
        int width = integer(args.get(1));
        String pad = Builtins.key(args.get(2));
        if (width < 0 || pad.codePointCount(0, pad.length()) != 1) {
          throw new IllegalArgumentException("Expected nonnegative width and one padding character");
        }
        yield pad.repeat(Math.max(0, width - text.codePointCount(0, text.length()))) + text;
      }
      case "type" -> type(first);
      case "assert" -> {
        if (!EnvExpression.truth(first)) {
          throw new IllegalArgumentException(Builtins.key(args.get(1)));
        }
        yield true;
      }
      case "applyRow" -> Macro.of(first).row(args.get(1), args.get(2));
      case "partition", "uniqueBy", "map", "filter", "fold", "groupBy", "indexBy", "any", "all", "find", "sort" ->
          rows(op, args);
      case "repeat" -> {
        if (first instanceof String) {
          yield Builtins.apply("repeat", args);
        }
        int size = integer(first);
        if (size < 0) {
          throw new IllegalArgumentException("Negative repeat count");
        }
        Object body = args.get(1);
        var values = new ArrayList<Object>();
        for (int i = 0; i < size; i++) {
          if (body instanceof Macro f) {
            values.add(f.arity() == 0 ? f.apply() : f.apply(i));
          } else {
            values.add(Values.copy(body));
          }
        }
        yield values;
      }
      case "flat" -> {
        var result = new ArrayList<Object>();
        for (var row : Builtins.list(first)) {
          result.addAll(Builtins.list(row));
        }
        yield result;
      }
      case "zip" -> {
        var a = Builtins.list(first);
        var b = Builtins.list(args.get(1));
        var result = new ArrayList<Object>();
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
          result.add(new ArrayList<>(List.of(a.get(i), b.get(i))));
        }
        yield result;
      }
      case "slice" -> {
        var list = Builtins.list(first);
        int start = integer(args.get(1));
        int end = integer(args.get(2));
        if (start < 0 || start > end || end > list.size()) {
          throw new IllegalArgumentException("Invalid slice");
        }
        yield new ArrayList<>(list.subList(start, end));
      }
      case "distinct", "intersection", "difference" -> {
        var result = new LinkedHashSet<>(Builtins.list(first));
        if (op.equals("intersection")) {
          result.retainAll(new HashSet<>(Builtins.list(args.get(1))));
        }
        if (op.equals("difference")) {
          result.removeAll(new HashSet<>(Builtins.list(args.get(1))));
        }
        yield new ArrayList<>(result);
      }
      case "object" -> {
        var result = new LinkedHashMap<String, Object>();
        for (var row : Builtins.list(first)) {
          var pair = Builtins.list(row);
          if (pair.size() != 2 || result.putIfAbsent(Builtins.key(pair.get(0)), pair.get(1)) != null) {
            throw new IllegalArgumentException("Expected unique key/value pairs");
          }
        }
        yield result;
      }
      case "len" -> {
        if (first instanceof String s) {
          yield s.codePointCount(0, s.length());
        }
        if (first instanceof Map<?, ?> m) {
          yield m.size();
        }
        yield Builtins.list(first).size();
      }
      case "trim" -> Builtins.key(first).strip();
      case "replace" -> Builtins.key(first).replace(Builtins.key(args.get(1)), Builtins.key(args.get(2)));
      case "min" -> number(first) <= number(args.get(1)) ? first : args.get(1);
      case "max" -> number(first) >= number(args.get(1)) ? first : args.get(1);
      case "clamp" -> {
        double low = number(args.get(1));
        double high = number(args.get(2));
        if (low > high) {
          throw new IllegalArgumentException("Reversed clamp bounds");
        }
        yield number(first) < low ? args.get(1) : number(first) > high ? args.get(2) : first;
      }
      case "floor" -> integer(Math.floor(number(first)));
      case "ceil" -> integer(Math.ceil(number(first)));
      case "round" -> integer(Math.round(number(first)));
      case "abs" -> {
        if (first instanceof Integer i) {
          yield Math.absExact(i);
        }
        yield Math.abs(number(first));
      }
      case "pow" -> Math.pow(number(first), number(args.get(1)));
      case "sqrt" -> Math.sqrt(number(first));
      default -> throw new IllegalArgumentException("Unknown primitive " + op);
    };
  }

  /**
   * Builds every tuple formed by selecting one value from each input list.
   *
   * @param args the lists that form the product axes
   * @return product tuples in axis encounter order
   * @throws IllegalArgumentException if fewer than two lists are supplied or an argument is not a list
   * @implNote Runtime and output size are proportional to the product of axis sizes times the number
   * of axes. Nested values are copied so tuples do not share mutable containers.
   */
  private static List<Object> product(List<Object> args) {
    if (args.size() < 2) {
      throw new IllegalArgumentException("Expected at least two lists for product");
    }
    var axes = args.stream().map(Builtins::list).toList();
    var result = new ArrayList<Object>();
    if (axes.stream().anyMatch(List::isEmpty)) {
      return result;
    }
    int[] index = new int[axes.size()];
    while (true) {
      var tuple = new ArrayList<Object>(axes.size());
      for (int axis = 0; axis < axes.size(); axis++) {
        tuple.add(Values.copy(axes.get(axis).get(index[axis])));
      }
      result.add(tuple);
      int axis = axes.size() - 1;
      while (++index[axis] == axes.get(axis).size()) {
        index[axis] = 0;
        if (--axis < 0) {
          return result;
        }
      }
    }
  }

  private static String type(Object value) {
    if (value instanceof List<?>) {
      return "list";
    }
    if (value instanceof Map<?, ?>) {
      return "object";
    }
    if (value instanceof Number) {
      return "number";
    }
    if (value instanceof String) {
      return "string";
    }
    if (value instanceof Boolean) {
      return "boolean";
    }
    if (value instanceof Macro) {
      return "macro";
    }
    return "null";
  }

  /**
   * Applies a row-oriented collection operation while preserving object keys when the input is an object.
   *
   * @param op   the row operation to perform
   * @param args the source collection and operation arguments
   * @return the operation result with list or object shape as appropriate
   * @throws IllegalArgumentException if a callback or operation argument is invalid
   */
  private static Object rows(String op, List<Object> args) {
    Object source = args.get(0);
    boolean object = source instanceof Map<?, ?>;
    var entries = object ? Builtins.object(source).entrySet().iterator() : Collections.<Map.Entry<String, Object>>emptyIterator();
    var list = object ? List.of() : Builtins.list(source);
    Macro f = Macro.of(args.get(op.equals("fold") ? 2 : 1));
    Object acc = args.get(1);
    var output = new ArrayList<Object>();
    var fields = new LinkedHashMap<String, Object>();
    var sorted = new ArrayList<Ranked>();
    var seen = op.equals("uniqueBy") ? new HashSet<>() : Collections.emptySet();
    var rejected = op.equals("partition") ? new ArrayList<>() : Collections.emptyList();
    var rejectedFields = op.equals("partition") ? new LinkedHashMap<String, Object>() : Collections.<String, Object>emptyMap();
    for (int i = 0; object ? entries.hasNext() : i < list.size(); i++) {
      Object key = i;
      Object value;
      if (object) {
        var entry = entries.next();
        key = entry.getKey();
        value = entry.getValue();
      } else {
        value = list.get(i);
      }
      if (op.equals("fold")) {
        acc = f.arity() == 3 ? f.apply(acc, key, value) : f.apply(acc, value);
        continue;
      }
      Object result = f.row(key, value);
      switch (op) {
        case "partition", "uniqueBy", "map", "filter" -> {
          if (op.equals("uniqueBy") && !seen.add(result)) {
            continue;
          }
          if (op.equals("partition") && !EnvExpression.truth(result)) {
            if (object) {
              rejectedFields.put((String) key, value);
            } else {
              rejected.add(value);
            }
            continue;
          }
          if (op.equals("filter") && !EnvExpression.truth(result)) {
            continue;
          }
          Object item = op.equals("map") ? result : value;
          if (object) {
            fields.put((String) key, item);
          } else {
            output.add(item);
          }
        }
        case "groupBy" ->
            Builtins.list(fields.computeIfAbsent(Builtins.key(result), k -> new ArrayList<>())).add(value);
        case "indexBy" -> {
          if (fields.putIfAbsent(Builtins.key(result), value) != null) {
            throw new IllegalArgumentException("Duplicate key " + result);
          }
        }
        case "sort" -> sorted.add(new Ranked(result, value));
        case "any" -> {
          if (EnvExpression.truth(result)) {
            return true;
          }
        }
        case "all" -> {
          if (!EnvExpression.truth(result)) {
            return false;
          }
        }
        case "find" -> {
          if (EnvExpression.truth(result)) {
            return value;
          }
        }
      }
    }
    return switch (op) {
      case "partition" -> new ArrayList<>(object ? List.of(fields, rejectedFields) : List.of(output, rejected));
      case "fold" -> acc;
      case "any" -> false;
      case "all" -> true;
      case "find" -> args.get(2);
      case "groupBy", "indexBy" -> fields;
      case "sort" -> {
        sorted.sort((a, b) -> a.key instanceof String s ? s.compareTo(Builtins.key(b.key))
            : Double.compare(number(a.key), number(b.key)));
        for (Ranked row : sorted) {
          output.add(row.value);
        }
        yield output;
      }
      default -> object ? fields : output;
    };
  }

  private record Primitive(String operation, int arity) {
  }

  private record Ranked(Object key, Object value) {
  }
}
