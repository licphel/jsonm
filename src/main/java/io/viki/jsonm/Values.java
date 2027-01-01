package io.viki.jsonm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stateless JSON value operations on caller-owned data. */
final class Values {
  private Values() {
  }

  static Object literal(String raw) {
    if (raw.equals("null")) {
      return JsonNull.INSTANCE;
    }
    if (raw.equals("true") || raw.equals("false")) {
      return Boolean.valueOf(raw);
    }
    if (raw.contains(".") || raw.contains("e") || raw.contains("E")) {
      return Double.valueOf(raw);
    }
    long number = Long.parseLong(raw);
    if ((int) number == number) {
      return (int) number;
    }
    return number;
  }

  /** Rejects callable values that cannot be represented in an expanded JSON tree. */
  static void checkOutput(Object value) {
    if (value instanceof Macro) {
      throw new IllegalArgumentException("A macro cannot be a JSON result");
    }
    if (value instanceof List<?> list) {
      list.forEach(Values::checkOutput);
    }
    if (value instanceof Map<?, ?> map) {
      map.values().forEach(Values::checkOutput);
    }
  }

  static boolean isOpaque(Object value) {
    return !(value instanceof String || value instanceof Number || value instanceof Boolean
        || value instanceof Map<?, ?> || value instanceof List<?> || value == JsonNull.INSTANCE);
  }

  static Object copy(Object value) {
    return copy(value, true);
  }

  /** Copies JSON containers and either retains or rejects opaque host values. */
  static Object copy(Object value, boolean borrowHost) {
    if (value instanceof Macro) {
      return value;
    }
    if (value instanceof List<?> list) {
      var result = new ArrayList<>(list.size());
      for (Object item : list) {
        result.add(copy(item, borrowHost));
      }
      return result;
    }
    if (value instanceof Map<?, ?> map) {
      var result = new LinkedHashMap<String, Object>();
      map.forEach((key, item) -> result.put(Builtins.key(key), copy(item, borrowHost)));
      return result;
    }
    if (value instanceof String || value instanceof Boolean || value instanceof Integer
        || value instanceof Long || value instanceof Double || value instanceof Float
        || value == JsonNull.INSTANCE) {
      return value;
    }
    if (borrowHost) return java.util.Objects.requireNonNull(value);
    throw new IllegalArgumentException("Unsupported JSON value " + value);
  }
}
