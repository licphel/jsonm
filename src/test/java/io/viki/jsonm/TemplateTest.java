package io.viki.jsonm;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class TemplateTest {
  private static JsonmTemplate prepare(String text, Map<String, ?> known) {
    var main = Jsonm.compile(text);
    return new Jsonm(name -> name.equals("main") ? main : null).prepare("main", known);
  }

  @Test void completeEnvironment() {
    var template = prepare("{n:$base*2}", Map.of("base", 3));
    assertTrue(template.isConstant());
    assertEquals(Map.of("n", 6), template.evaluate(Map.of("base", 4)));
  }

  @Test void partialEnvironment() {
    var template = prepare("{n:$base * $multiplier}", Map.of("base", 3));
    assertFalse(template.isConstant());
    assertEquals(Map.of("n", 12), template.evaluate(Map.of("multiplier", 4, "base", 0)));
    assertThrows(IllegalArgumentException.class, () -> template.evaluate(Map.of()));
  }

  @Test void independentStaticFields() {
    var reads = new AtomicInteger();
    var files = Map.of("main", Jsonm.compile("{dynamic:$x, fixed:@readCounter}"),
        "readCounter", Jsonm.literal(reads, counter -> counter.incrementAndGet()));
    var template = new Jsonm(files::get).prepare("main", Map.of());
    for (int n = 0; n < 3; n++) {
      assertEquals(Map.of("fixed", 1, "dynamic", n), template.evaluate(Map.of("x", n)));
    }
    assertEquals(1, reads.get());
  }

  @Test void concurrentClosures() {
    var template = prepare("@map([1,2],@define(n) $n * $multiplier)", Map.of());
    IntStream.range(1,100).parallel().forEach(n ->
        assertEquals(java.util.List.of(n,n*2), template.evaluate(Map.of("multiplier", n))));
  }

  @Test void conditionalEvaluation() {
    var select = prepare("$open ? 1 : @missing", Map.of());
    assertEquals(1, select.evaluate(Map.of("open", true)));
    assertThrows(IllegalArgumentException.class, () -> select.evaluate(Map.of("open", false)));
  }

  @Test void guardedEnvironment() {
    var template = prepare("(defined(level) ? (level + 3) : 7)", Map.of());
    assertEquals(7, template.evaluate(Map.of()));
    assertEquals(5, template.evaluate(Map.of("level",2)));
  }

  @Test void missingModuleDoesNotDefer() {
    assertThrows(IllegalArgumentException.class, () -> prepare("@missing", Map.of()));
  }

  @Test void noCrossRowCaching() {
    var template = prepare("{items:@repeat($n,@define(i) {id:$i})}", Map.of());
    assertEquals(SyntaxTest.run("{items:[{id:0},{id:1}]}"), template.evaluate(Map.of("n",2)));
  }

  @Test void detachedResults() {
    var template = prepare("{list:[1,2],age:$age}", Map.of());
    var first = (Map<?, ?>) template.evaluate(Map.of("age", 2));
    ((java.util.List<?>) first.get("list")).clear();
    assertEquals(SyntaxTest.run("{list:[1,2],age:3}"),template.evaluate(Map.of("age",3)));
  }

  @Test void typedDecoder() {
    var template = prepare("{answer:$n}", Map.of());
    int n = template.decode(Map.of("n", 42), tree -> (int) ((Map<?,?>) tree).get("answer"));
    assertEquals(42,n);
  }

  @Test void conditionalFieldsReuseStaticSiblings() {
    var reads = new AtomicInteger();
    var sources = Map.of("main", Jsonm.compile("""
        {
          before: @readCounter,
          @if $lit
            texture: "lit",
            @if $bright
              frames: 4,
            @else
              frames: 2,
            @endif
          @elif $off
            texture: "off",
          @else
            texture: @missing,
          @endif
          after: 1
        }
        """), "readCounter", Jsonm.literal(reads, counter -> counter.incrementAndGet()));
    var template = new Jsonm(sources::get).prepare("main", Map.of());
    assertEquals(Map.of("before", 1, "texture", "lit", "frames", 4, "after", 1),
        template.evaluate(Map.of("lit", true, "bright", true)));
    assertEquals(Map.of("before", 1, "texture", "off", "after", 1),
        template.evaluate(Map.of("lit", false, "off", true)));
    assertEquals(Map.of("before", 1, "texture", "lit", "frames", 2, "after", 1),
        template.evaluate(Map.of("lit", true, "bright", false)));
    assertEquals(1, reads.get());
  }

  @Test void conditionalEntriesAndArguments() {
    var t = prepare("""
        [0,
          @if $extra
            1, 2,
          @endif
          @max(3,
            @if $extra
              4
            @else
              0
            @endif
          )
        ]
        """, Map.of());
    assertEquals(java.util.List.of(0,1,2,4), t.evaluate(Map.of("extra", true)));
    assertEquals(java.util.List.of(0,3), t.evaluate(Map.of("extra", false)));
  }

  @Test void macroBranchUsesCallScope() {
    var template = prepare("""
        @define label(x)
        @if $x
          'on'
        @else
          'off'
        @endif
        [@label(true), @label(false)]
        """, Map.of());
    assertEquals(java.util.List.of("on","off"), template.evaluate(Map.of()));
  }

  @Test void inactiveInvalidBranchPreservesLineNumber() {
    var t = prepare("@if $valid\n1\n@else\n{a:}\n@endif", Map.of());
    assertEquals(1, t.evaluate(Map.of("valid", true)));
    var error = assertThrows(IllegalArgumentException.class, () -> t.evaluate(Map.of("valid", false)));
    assertTrue(error.getMessage().contains("4:"), error.getMessage());
  }
}
