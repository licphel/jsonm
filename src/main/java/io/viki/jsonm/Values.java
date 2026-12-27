package io.viki.jsonm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stateless JSON value operations on caller-owned data. */
final class Values {
  private Values() {}

  static Object literal(String raw) {
    if (raw.equals("null")) return JsonNull.INSTANCE;
    if (raw.equals("true") || raw.equals("false")) return Boolean.valueOf(raw);
    if (raw.contains(".") || raw.contains("e") || raw.contains("E")) return Double.valueOf(raw);
    long number = Long.parseLong(raw);
    if ((int) number == number) return (int) number;
    return number;
  }

  static Object copy(Object value) {
    if (value instanceof List<?> list) {
      var result = new ArrayList<Object>(list.size());
      for (Object item : list) result.add(copy(item));
      return result;
    }
    if (value instanceof Map<?, ?> map) {
      var result = new LinkedHashMap<String, Object>();
      map.forEach((key, item) -> result.put(Builtins.key(key), copy(item)));
      return result;
    }
    if (value instanceof String || value instanceof Boolean || value instanceof Integer
        || value instanceof Long || value instanceof Double || value instanceof Float
        || value == JsonNull.INSTANCE) return value;
    throw new IllegalArgumentException("Unsupported JSON value " + value);
  }
}
