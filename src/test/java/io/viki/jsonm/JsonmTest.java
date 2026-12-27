package io.viki.jsonm;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class JsonmTest {

  @org.junit.jupiter.api.Test void importIsolation() {
    var reads = new AtomicInteger();
    var modules = Map.of(
        "demo:main", Jsonm.compile("""
            @define math @import("lib:math")
            [@math.twice(4), @put(@import("settings"), "n", 99), @import("settings")]
            """),
        "lib:math", Jsonm.compile("@define twice(n) @expr($n * 2)"),
        "demo:loop", Jsonm.compile("@import('loop')"));
    var jsonm = new Jsonm().register(modules::get).register(name -> {
      if (!name.equals("demo:settings")) return null;
      return Jsonm.literal(reads, counter -> Map.of("n", counter.incrementAndGet()));
    });
    assert jsonm.expand("demo:main").equals(List.of(8, Map.of("n", 99), Map.of("n", 1)));
    assert jsonm.decode("demo:main", value -> ((List<?>) value).get(2)).equals(Map.of("n", 2));
    for (String name : List.of("demo:loop", "demo:missing")) {
      try {
        jsonm.expand(name);
        throw new AssertionError(name);
      } catch (IllegalArgumentException expected) {
        assert expected.getMessage().contains(name);
      }
    }
  }

  @org.junit.jupiter.api.Test void literals() {
    assert new Jsonm(key -> Jsonm.compile("[null, 'a\\n', 1.25, 2147483648]")).expand("data")
        .equals(List.of(JsonNull.INSTANCE, "a\n", 1.25, 2147483648L));
  }

  @org.junit.jupiter.api.Test void partialBinding() {
    var damage = JsonmExpression.compile("$base * 1.5 * $player.bonus");
    var bound = damage.bind(Map.of("base", 12));
    assert !bound.isConstant();
    assert bound.bind(Map.of("player.bonus", 2)).isConstant();
    assert bound.evaluate(Map.of("player.bonus", 2)).equals(36D);
    assert JsonmExpression.compile("false && 1 / 0").bind(Map.of()).evaluate(Map.of()).equals(false);
  }

  @org.junit.jupiter.api.Test void conditionalErrors() {
    var lazy = JsonmExpression.compile("flag ? 1 / 0 : 42").bind(Map.of());
    assert lazy.evaluate(Map.of("flag", false)).equals(42);
    try {
      lazy.evaluate(Map.of("flag", true));
      throw new AssertionError("Selected invalid branch");
    } catch (ArithmeticException expected) {
      // Only the selected branch executes.
    }
  }

  @org.junit.jupiter.api.Test void differentialFolding() {
    for (String op : List.of("+", "-", "*", "/", "%", "<", ">=", "==", "!=")) {
      var expression = JsonmExpression.compile("(a * 2 + 1) " + op + " (b + 2)");
      for (int a = -20; a <= 20; a++) {
        var partial = expression.bind(Map.of("a", a));
        for (int b = 0; b <= 20; b++) {
          var direct = expression.evaluate(Map.of("a", a, "b", b));
          assert direct.equals(partial.evaluate(Map.of("b", b)));
          assert direct.equals(partial.bind(Map.of("b", b)).evaluate(Map.of()));
        }
      }
    }
  }
}
