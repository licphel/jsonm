package io.viki.jsonm;

import java.util.*;

/** Shared immutable primitive names. All iteration state belongs to a single application. */
final class Primitives {
  private record Primitive(String operation, int arity) {}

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
      Map.entry("type", new Primitive("type", 1)),
      Map.entry("assert", new Primitive("assert", 2)));

  private Primitives() {}

  static Set<String> names() {
    return TABLE.keySet();
  }

  static Macro reference(String name) {
    var primitive = TABLE.get(name);
    return new Macro(primitive.arity, (args, named) -> {
      if (!named.isEmpty()) throw new IllegalArgumentException("Named argument to @" + name);
      return apply(primitive, args);
    });
  }

  private static int integer(Object value) {
    if (value instanceof Number n && n.doubleValue() == n.intValue()) return n.intValue();
    throw new IllegalArgumentException("Expected integer, got " + value);
  }

  private static double number(Object value) {
    if (value instanceof Number n) return n.doubleValue();
    throw new IllegalArgumentException("Expected number, got " + value);
  }

  private static Object apply(Primitive primitive, List<Object> args) {
    String op = primitive.operation;
    int count = args.size();
    if (op.equals("range")) {
      if (count < 1 || count > 3) throw new IllegalArgumentException("Expected range([start,] end[, step])");
      int start = count == 1 ? 0 : integer(args.get(0));
      int end = integer(args.get(count == 1 ? 0 : 1));
      int step = count == 3 ? integer(args.get(2)) : 1;
      if (step == 0) throw new IllegalArgumentException("Zero step");
      var result = new ArrayList<Integer>();
      for (long i = start; step > 0 ? i < end : i > end; i += step) result.add((int) i);
      return result;
    }
    if (op.equals("fromKeys")) return Builtins.apply("map", args);
    if (Builtins.NAMES.contains(op) && !op.equals("repeat")
        && !(op.equals("map") && count == 2 && args.get(1) instanceof Macro)) {
      return Builtins.apply(op, args);
    }
    if (op.equals("fmt") && count > 0) {
      return String.format(Locale.ROOT, Builtins.key(args.get(0)), args.subList(1, count).toArray());
    }
    if (count != primitive.arity) throw new IllegalArgumentException("Expected " + primitive.arity + " arguments to " + op);
    Object first = args.get(0);
    return switch (op) {
      case "type" -> type(first);
      case "assert" -> {
        if (!EnvExpression.truth(first)) throw new IllegalArgumentException(Builtins.key(args.get(1)));
        yield true;
      }
      case "applyRow" -> Macro.of(first).row(args.get(1), args.get(2));
      case "map", "filter", "fold", "groupBy", "indexBy", "any", "all", "find", "sort" -> rows(op, args);
      case "repeat" -> {
        if (first instanceof String) yield Builtins.apply("repeat", args);
        int size = integer(first);
        if (size < 0) throw new IllegalArgumentException("Negative repeat count");
        Object body = args.get(1);
        var values = new ArrayList<Object>();
        for (int i = 0; i < size; i++) {
          if (body instanceof Macro f) values.add(f.arity() == 0 ? f.apply() : f.apply(i));
          else values.add(Values.copy(body));
        }
        yield values;
      }
      case "flat" -> {
        var result = new ArrayList<Object>();
        for (var row : Builtins.list(first)) result.addAll(Builtins.list(row));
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
        if (start < 0 || start > end || end > list.size()) throw new IllegalArgumentException("Invalid slice");
        yield new ArrayList<>(list.subList(start, end));
      }
      case "distinct", "intersection", "difference" -> {
        var result = new LinkedHashSet<>(Builtins.list(first));
        if (op.equals("intersection")) result.retainAll(new HashSet<>(Builtins.list(args.get(1))));
        if (op.equals("difference")) result.removeAll(new HashSet<>(Builtins.list(args.get(1))));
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
        if (first instanceof String s) yield s.codePointCount(0, s.length());
        if (first instanceof Map<?, ?> m) yield m.size();
        yield Builtins.list(first).size();
      }
      case "trim" -> Builtins.key(first).strip();
      case "replace" -> Builtins.key(first).replace(Builtins.key(args.get(1)), Builtins.key(args.get(2)));
      case "min" -> number(first) <= number(args.get(1)) ? first : args.get(1);
      case "max" -> number(first) >= number(args.get(1)) ? first : args.get(1);
      case "clamp" -> {
        double low = number(args.get(1));
        double high = number(args.get(2));
        if (low > high) throw new IllegalArgumentException("Reversed clamp bounds");
        yield number(first) < low ? args.get(1) : number(first) > high ? args.get(2) : first;
      }
      case "floor" -> integer(Math.floor(number(first)));
      case "ceil" -> integer(Math.ceil(number(first)));
      case "round" -> integer(Math.round(number(first)));
      case "abs" -> {
        if (first instanceof Integer i) yield Math.absExact(i);
        yield Math.abs(number(first));
      }
      case "pow" -> Math.pow(number(first), number(args.get(1)));
      case "sqrt" -> Math.sqrt(number(first));
      default -> throw new IllegalArgumentException("Unknown primitive " + op);
    };
  }

  private static String type(Object value) {
    if (value instanceof List<?>) return "list";
    if (value instanceof Map<?, ?>) return "object";
    if (value instanceof Number) return "number";
    if (value instanceof String) return "string";
    if (value instanceof Boolean) return "boolean";
    if (value instanceof Macro) return "macro";
    return "null";
  }

  private record Ranked(Object key, Object value) {}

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
        case "map", "filter" -> {
          if (op.equals("filter") && !EnvExpression.truth(result)) continue;
          Object item = op.equals("filter") ? value : result;
          if (object) fields.put((String) key, item);
          else output.add(item);
        }
        case "groupBy" -> Builtins.list(fields.computeIfAbsent(Builtins.key(result), k -> new ArrayList<>())).add(value);
        case "indexBy" -> {
          if (fields.putIfAbsent(Builtins.key(result), value) != null) throw new IllegalArgumentException("Duplicate key " + result);
        }
        case "sort" -> sorted.add(new Ranked(result, value));
        case "any" -> {
          if (EnvExpression.truth(result)) return true;
        }
        case "all" -> {
          if (!EnvExpression.truth(result)) return false;
        }
        case "find" -> {
          if (EnvExpression.truth(result)) return value;
        }
      }
    }
    return switch (op) {
      case "fold" -> acc;
      case "any" -> false;
      case "all" -> true;
      case "find" -> args.get(2);
      case "groupBy", "indexBy" -> fields;
      case "sort" -> {
        sorted.sort((a, b) -> a.key instanceof String s ? s.compareTo(Builtins.key(b.key))
            : Double.compare(number(a.key), number(b.key)));
        for (Ranked row : sorted) output.add(row.value);
        yield output;
      }
      default -> object ? fields : output;
    };
  }
}
