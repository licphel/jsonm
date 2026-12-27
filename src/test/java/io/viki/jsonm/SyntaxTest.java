package io.viki.jsonm;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SyntaxTest {
  static Object run(String text) {
    var source = Jsonm.compile(text);
    return new Jsonm(name -> name.equals("main") ? source : null).expand("main");
  }

  private static void reject(String text) {
    assertThrows(IllegalArgumentException.class, () -> run(text));
  }

  @Test void commentsAndTrailingCommas() {
    assertEquals(Map.of("a", List.of(1)), run("/* hi */ {a: [1,], // hi\n}"));
  }

  @Test void stringEscapes() {
    assertEquals("中\n'\t", run("'\\u4E2D\\n\\'\\t'"));
  }

  @Test void constant() {
    assertEquals(List.of(6, 6), run("@define a 3 * 2 [@a, @a]"));
  }

  @Test void nullaryObject() {
    assertEquals(6, run("@define a {x:6} @a.x"));
  }

  @Test void interpolation() {
    assertEquals(Map.of("key3", "v3"), run("@define f(x) {'key${x}':'v${x}'} @f(3)"));
  }

  @Test void nestedInterpolation() {
    assertEquals("hi Ada", run("@define f(x) 'hi ${x.name}' @f({name:'Ada'})"));
  }

  @Test void namedDefaultParameters() {
    assertEquals(List.of(2, 2, 5), run("@define f(a,b=$a,c=3) [$a,$b,$c] @f(2,c=5)"));
  }

  @Test void importedRootParameters() {
    var modules = Map.of("x:m", Jsonm.compile("@define(a,b=4) $a+$b"), "x:root", Jsonm.compile("@m(2)"));
    assertTrue(modules.get("x:m").requiresArguments());
    assertEquals(6, new Jsonm(modules::get).expand("x:root"));
  }

  @Test void lexicalScope() {
    assertEquals(List.of(1, 2, 1), run("@define n 1 [@n, [@define n 2 @n][0], @n]"));
  }

  @Test void objectDeclaration() {
    assertEquals(Map.of("k", 7), run("@define f(n) {@define add(x) $n+$x k:@add(4)} @f(3)"));
  }

  @Test void arrayDeclaration() {
    assertEquals(List.of(4), run("[@define c 4 @c]"));
  }

  @Test void scopeUndef() {
    assertEquals(List.of(9, 1), run("@define n 9 [@n, [@undef n @define n 1 @n][0]]"));
    reject("@define n 9 [@undef n @n]");
  }

  @Test void undefStd() {
    reject("@undef std @len([])");
    assertEquals(1, run("@undef std @getLength([1])"));
  }

  @Test void undefAlias() {
    reject("@define len 3 @len");
    assertEquals(2, run("@undef len @define len @getMaximum @len(1,2)"));
  }

  @Test void macroAlias() {
    assertEquals("AB", run("@define shout @upper @shout('ab')"));
  }

  @Test void higherOrder() {
    assertEquals(5, run("@define inc(x) $x+1 @define twice(x,f) $f($f($x)) @twice(3,@inc)"));
  }

  @Test void returnedClosure() {
    assertEquals(List.of(3,6), run("@define times(n) @define(x) $x*$n @map([1,2],@times(3))"));
  }

  @Test void namedClosure() {
    assertEquals(12, run("@define times(n) @define(x) $x*$n @define triple @times(3) @triple(4)"));
  }

  @Test void nestedClosures() {
    assertEquals(List.of(List.of(3),List.of(6)), run("@map([1,2],@define(x) @map([3],@define(y) $x*$y))"));
  }

  @Test void anonymousIndexAndValue() {
    assertEquals(List.of(5, 8), run("@map([5,7],@define(i,v) $i+$v)"));
  }

  @Test void anonymousKeyAndValue() {
    assertEquals(Map.of("a","a2"), run("@map({a:2},@define(k,v) $k+$v)"));
  }

  @Test void pipe() {
    assertEquals(6, run("@range(6)|@filter(@define(i) $i%2==0)|@sum()"));
  }

  @Test void pipeToCustomMacro() {
    assertEquals(10, run("@define mul(a,b) $a*$b 2+3 | @mul(2)"));
  }

  @Test void listSpread() {
    assertEquals(List.of(0,1,2),run("[0,@range(1,3) | @expand()]"));
  }

  @Test void objectSpread() {
    assertEquals(Map.of("a",2),run("{@expand({a:1}),a:2}"));
  }

  @Test void argumentSpread() {
    assertEquals(Map.of("a",2),run("@select({a:2,b:1},['a'] | @expand())"));
  }

  @Test void accessPath() {
    assertEquals(3,run("@define o {a:[{b:3}]} @o.a[0].b"));
  }

  @Test void dynamicIndex() {
    assertEquals(7,run("@define f(x,k) $x[$k] @f({a:7},'a')"));
  }

  @Test void operators() {
    assertEquals(List.of(7,3,2,1,-2),run("[1+2*3,(5+4)/3,8-6,7%2,-(1+1)]"));
  }

  @Test void noWhitespaceMacroArithmetic() {
    assertEquals(4,run("@define a 2 @a+2"));
  }

  @Test void shortCircuit() {
    assertEquals(List.of(false,true),run("[false && 1/0, true || @missing]"));
  }

  @Test void condition() {
    assertEquals(List.of(2),run("!false && 1<=2 ? [2] : @missing"));
  }

  @Test void coalescing() {
    assertEquals(List.of(5,false),run("[null ?? 5, false ?? 9]"));
  }

  @Test void nullFallbackMissingField() {
    assertEquals(4,run("@define a {} @a.b ?? 4"));
  }

  @Test void callbackResultRejected() {
    reject("[@upper]");
  }

  @Test void recursionRejected() {
    reject("@define a @b @define b @a @a");
    reject("{@define self @self a:@self}");
  }

  @Test void doubleDefinitionRejected() {
    reject("@define name 1 @define name 2 @name");
  }

  @Test void malformedSyntaxRejected() {
    reject("[1 2]");
    reject("{x: 1 y: 2}");
    reject("[**{}]");
    reject("@define f(x,x) $x @f(1,2)");
    reject("@define f(x) $x @f(x=1,x=2)");
  }

  @Test void explicitImport() {
    var files = Map.of("root",Jsonm.compile("@define m @import('lib') @m.add(4)"),
        "lib",Jsonm.compile("@define add(x) $x+1"));
    assertEquals(5, new Jsonm(files::get).expand("root"));
  }

  @Test void loaderFailureStopsLookup() {
    var cause = assertThrows(IllegalArgumentException.class, () -> new Jsonm(id -> {
      throw new IllegalStateException("bad input");
    }, id -> Jsonm.literal(42)).expand("root")).getCause();
    assertInstanceOf(IllegalStateException.class, cause);
  }

  @Test void independentConstantCopies() {
    assertEquals(List.of(Map.of("k", 8), Map.of("k", 1)),run("@define a {k:1} [@put(@a,'k',8),@a]"));
  }

  @Test void reservedBindings() {
    assertEquals(List.of("root","demo","demo:dir/root"),
        new Jsonm(id -> Jsonm.compile("[$self,$namespace,$source]")).expand("demo:dir/root"));
  }

  @Test void lineDirectives() {
    assertEquals(2,run("@if false\n1\n@elif true\n2\n@else\n3\n@endif"));
  }

  @Test void legacyParameters() {
    assertEquals(2,run("@params(x=2) $x"));
  }

  @Test void legacyMapIndexed() {
    assertEquals(List.of(0,1),run("@mapi([1,2],$i)"));
  }

  @Test void legacyFilter() {
    assertEquals(List.of(2),run("@filter([1,2],value>1)"));
  }

  @Test void directConditional() {
    assertEquals(3,run("true ? 1+2 : @missing"));
  }

  @Test void includeAndPrivateHelper() {
    var files = Map.of("root",Jsonm.compile("@include 'lib' @show"),
        "lib",Jsonm.compile("@definelocal getN 4 @define show @getN"));
    assertEquals(4,new Jsonm(files::get).expand("root"));
  }

  @Test void lazyMatch() {
    assertEquals(1, run("@match('red',{red:1, blue:@missing},@missing)"));
    assertEquals(7, run("@match('green',{red:@missing},7)"));
  }

  @Test void operatorBoundary() {
    assertEquals(2, run("@define a 6 @a-2-2"));
    assertEquals(2, run("@define a 6 @a/3"));
  }

  @Test void standardMacroReference() {
    assertEquals("ABC", run("@define shout @toUpperCase @shout('abc')"));
  }

  @Test void arrayOfClosures() {
    assertEquals(java.util.List.of(0,1),run("@map(@mapi([1,2],@define() $i),@define(f) $f())"));
  }

  @Test void legacyIndexDoesNotLeak() {
    reject("[@mapi([1],$i),$i]");
  }

  @Test void nestedImportsStayRelative() {
    var files = Map.of("a:root",Jsonm.compile("@define lib @import('b:lib') @lib.value()"),
        "b:lib", Jsonm.compile("@define value() @import('data')"),"b:data",Jsonm.literal(17));
    assertEquals(17,new Jsonm(files::get).expand("a:root"));
  }

  @Test void zeroParameterFunctionAndAlias() {
    assertEquals(3, run("@define f() 3 @define alias @f @alias()"));
    assertEquals(3, run("@define f() 3 @define call(fn) $fn() @call(@f)"));
    reject("@define f() 3 @f");
    reject("@define c 3 @c()");
  }

  @Test void expansionAfterTransformation() {
    assertEquals(List.of(0,1,2,3), run("[0, @range(3) | @map(@define(n) $n+1) | @expand()]"));
    assertEquals(Map.of("a",2), run("{@select({a:2,b:1}, @expand(['a'])) | @expand()}"));
    assertEquals(List.of(1,2), run("[@expand([1,2])]"));
  }

  @Test void expansionRequiresMatchingSlot() {
    reject("[@expand({})]");
    reject("{[] | @expand()}");
    reject("@expand([1])");
    reject("@define f(x) $x @f(x=[1] | @expand())");
    reject("@select({}, {} | @expand())");
  }

  @Test void removedPrefixes() {
    reject("@define f &@upper @f('a')");
    reject("[*@range(2)]");
    reject("{**{a:1}}");
  }

  @Test void formerBuiltinNamesAreOrdinaryMacros() {
    reject("@choice(true,1,0)");
    reject("@expr(1+2)");
    assertEquals(6, run("@define choice(x) $x*2 @define expr(x) $x+1 @choice(@expr(2))"));
  }
}
