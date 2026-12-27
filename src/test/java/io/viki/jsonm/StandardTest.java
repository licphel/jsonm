package io.viki.jsonm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.stream.Stream;

import static io.viki.jsonm.SyntaxTest.run;
import static org.junit.jupiter.api.Assertions.*;

class StandardTest {
  static Stream<String> examples() {
    return """
        @get({a:2},'a') => 2
        @put({a:2},'a',4) => {a:4}
        @keys({a:2,b:3}) => ['a','b']
        @vals({a:2,b:3}) => [2,3]
        @flatten({a:2}) => [['a',2]]
        @select({a:1,b:2},'a') => {a:1}
        @discard({a:1},'b') => {a:1}
        @concat('a','b') => 'ab'
        @concatenateLists([1],[1]) => [1,1]
        @upper('hello') => 'HELLO'
        @lower('HI') => 'hi'
        @cap('red') => 'Red'
        @uncap('Red') => 'red'
        @split('a,b',',') => ['a','b']
        @join(['a','b'],'-') => 'a-b'
        @contains([1],1) => true
        @union([1,2],[1,3]) => [1,2,3]
        @remove([1,2,3],1,3) => [2]
        @map([1,2],@define(x) $x*2) => [2,4]
        @filter([1,2],@define(x) $x>1) => [2]
        @fold([1,2],0,@define(a,x) $a+$x) => 3
        @sort([3,1,2],@identity) => [1,2,3]
        @flat([[1],[2]]) => [1,2]
        @repeat(2+1,@define(i) $i+1) => [1,2,3]
        @range(5,0,-2) => [5,3,1]
        @zip([1,2],[3]) => [[1,3]]
        @len('你好') => 2
        @distinct([1,1,2]) => [1,2]
        @object([['a',1]]) => {a:1}
        @replace('abc','a','b') => 'bbc'
        @trim(' x ') => 'x'
        @fmt('%s=%d','n',3) => 'n=3'
        @min(5,3) => 3
        @max(5,3) => 5
        @clamp(9,1,4) => 4
        @floor(1.5) => 1
        @ceil(1.5) => 2
        @round(1.5) => 2
        @abs(-2) => 2
        @pow(3,2) => 9.0
        @sqrt(4) => 2.0
        @groupBy(['a','A'],@lower) => {a:['a','A']}
        @indexBy([{id:'a'}],@define(x) $x.id) => {a:{id:'a'}}
        @find([1,3],@define(x) $x>1,0) => 3
        @any([1,0],@define(x) 1/$x>0) => true
        @all([0,1],@define(x) $x>0) => false
        @slice([1,2,3],1,3) => [2,3]
        @intersection([1,2],[2,3]) => [2]
        @difference([1,2],[2,3]) => [1]
        @fromKeys(['a','b'],2) => {a:2,b:2}
        @has({a:1},'a') => true
        @entries({a:1}) => [['a',1]]
        @values({a:1}) => [1]
        @fromEntries([['b',2]]) => {b:2}
        @sortBy([{i:2},{i:1}],@define(x) $x.i) => [{i:1},{i:2}]
        @identity(4) => 4
        @flatMap([1,2],@define(v) [$v,$v]) => [1,1,2,2]
        @first([1,2]) => 1
        @last([1,2]) => 2
        @take([1,2],1) => [1]
        @drop([1,2],1) => [2]
        @reverse([1,2]) => [2,1]
        @sum([1,2]) => 3
        @average([1,2]) => 1.5
        @reject([1,2],@define(v) $v>1) => [1]
        @update({a:[1,2]},['a',1],@define(n) $n*3) => {a:[1,6]}
        @rename({a:1,b:2},'a','x') => {x:1,b:2}
        @partition([1,2,3],@define(v) $v>1) => [[2,3],[1]]
        @partition({a:1,b:2},@define(k,v) $k=='a') => [{a:1},{b:2}]
        @chunk([1,2,3],2) => [[1,2],[3]]
        @product([1,2],['a','b']) => [[1,'a'],[1,'b'],[2,'a'],[2,'b']]
        @product([0],[1],[2,3]) => [[0,1,2],[0,1,3]]
        @product([1],[]) => []
        @zipWith([1,2],[3],@define(a,b) $a+$b) => [4]
        @count([1,2,3],@define(i,v) $i<2) => 2
        @uniqueBy([{id:2,n:1},{id:2,n:2}],@define(v) $v.id) => [{id:2,n:1}]
        @startsWith('ironSword','iron') => true
        @endsWith('ironSword','Sword') => true
        @substring('a🌱b',1,2) => '🌱'
        @padStart(5,3,'0') => '005'
        @padStart('🌱',2,'*') => '*🌱'
        @type(null) => 'null'
        @assert(true,'failed') => true
        @repeat('hi',2) => 'hihi'
        @map(['key'],4) => {key:4}
        @map({a:1},@define(k,v) $k+$v) => {a:'a1'}
        @fold({a:1},'',@define(acc,k,v) $acc+$k+$v) => 'a1'
        @get({a:[1]},['a',1],5) => 5
        @repeat(0,@define() @missing) => []
        @repeat(2,@define() 3) => [3,3]
        @repeat(2,{a:1}) => [{a:1},{a:1}]
        @repeat(@len([1,2]),@identity) => [0,1]
        """.lines();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("examples")
  void standardLibrary(String example) {
    String[] parts = example.split(" => ");
    assertEquals(run(parts[1]), run(parts[0]));
  }

  @Test void invalidArguments() {
    for (String invalid : new String[]{"@chunk([1],0)", "@product([1])", "@substring('a',1,2)",
        "@rename({a:1,b:2},'a','b')", "@padStart('x',3,'')", "@update({},'x',@identity)",
        "@assert(false,'failed')", "@repeat(-1,0)", "@repeat(2.5,1)",
        "@indexBy(['a','a'],@identity)", "@range(1,2,0)", "@object([['a',1],['a',2]])"}) {
      assertThrows(IllegalArgumentException.class, () -> run(invalid), invalid);
    }
  }
}
