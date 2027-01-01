# JSONM

JSONM (JSON with Macros) is a small, parameterized language for producing JSON data. It adds macros, expressions,
imports, and conditional sections to JSON-like documents. The Java library targets Java 17 and
uses only the JDK at runtime.

## A document

A document may declare macros before its root value. Parameters use `$name`; `${name}` inserts a
value into text. The former keeps the value's type. Interpolation produces a string by default.
Expressions inside `${...}` can use calls and indexing, as in `${@upper($args[0])}`.

## Host values

Configure a `Jsonm` instance before preparing templates. Calling `hostValues(merge)` allows
opaque leaves to pass by reference through bindings and function results. Lists and maps
are still copied. A lone opaque interpolation retains its identity. Interpolation combines
multiple parts strictly from the left, so three parts produce `merge(merge(a, b), c)`.
Binary `+` also uses this merger when an operand is opaque. Injected values are never parsed
again as source. The host owns their lifetime and any conversion back to JSON.

`registerFunction(name, arity, callback)` exposes a positional function evaluated on demand.
`prepareFields(id, known)` compiles a root object into independent templates by field name.
Keys must be static and spread objects must be constant. Supply thread-safe callbacks if
sharing the engine between threads.

```jsonm
@define copper {
  "name": "copper",
  "durability": 120
}

@define tool(material, speed = 1) {
  "id": "${material.name}Pickaxe",
  "durability": $material.durability,
  "speed": $speed * 1.25
}

@tool(@copper, speed = 2)
```

```json
{"id":"copperPickaxe","durability":120,"speed":2.5}
```

Objects, arrays, strings, numbers, booleans, and `null` can be root values. JSONM also accepts
single-quoted strings, trailing commas, and line or block comments. Macro declarations are scoped
to their document or containing collection. Inner declarations can shadow outer names.

```jsonm
@define n 2
{
  "outer": @n,
  "inner": {
    @define n 5
    @define square(x) $x * $x
    "value": @square(@n)
  },
  "items": [
    @define sizeHint 3
    @range(@sizeHint) | @expand()
  ]
}
```

```json
{"outer":2,"inner":{"value":25},"items":[0,1,2]}
```

## Macros and values

`@define name value` declares a value macro. `@define name(args) value` declares a callable macro;
defaults may refer to earlier parameters. `@define()` is a zero-argument function, while a macro
reference without parentheses passes the macro itself. Anonymous macros can be passed as callbacks.
Use `@undef name` to hide a declaration or a standard-library name in the current scope.

```jsonm
@undef len
@define len @getMaximum
@define size @getLength
[@len(3, 7), @size([1, 2])]
```

```json
[7,2]
```

Use `.field` and `[index]` for access. Accessors must touch the value on their left. A full key
containing dots can be written as `object["a.b"]`. Missing paths fail unless a default is supplied
with `??` or `@get(value, path, default)`.

`@expand(value)` inserts a list into an array or positional argument list, and an object into an
object. Later object fields replace earlier fields at the same level.

```jsonm
@define base {tier: 1, speed: 2}
@define selectedKeys ["tier", "speed"]
{
  @select(@base, @selectedKeys | @expand()) | @expand(),
  "tier": 3,
  "ingredients": ["thread", @repeat(2, "copper") | @expand()],
  "bonus": @base.bonus ?? 0
}
```

```json
{"tier":3,"speed":2,"ingredients":["thread","copper","copper"],"bonus":0}
```

## Expressions and conditions

Expressions support arithmetic, comparisons, `!`, `&&`, `||`, `??`, and the ternary operator.
Parentheses make boundaries explicit. Integer division truncates; use a floating-point operand to
keep a fractional result. Logical and ternary expressions evaluate only the selected path.

```jsonm
@define price(tier) @match($tier, {iron: 5, gold: 12}, 1)
@define total(tier, amount) $amount > 0 ? @price($tier) * $amount : 0
[@total("gold", 2), @total("wood", 3), @total("iron", 0)]
```

```json
[24,3,0]
```

Line directives place complete values, fields, list elements, or arguments behind a condition.
Inactive branches are not evaluated, so a branch-specific expression can remain unresolved until
that branch is selected.

```jsonm
@define lamp(lit)
{
  @if $lit
    texture: "lampLit",
    frames: 4,
  @else
    texture: "lamp",
  @endif
  width: 16
}
[@lamp(false), @lamp(true)]
```

```json
[{"texture":"lamp","width":16},{"texture":"lampLit","frames":4,"width":16}]
```

## Collections and the standard library

The bundled [`std.jsonm`](src/main/resources/io/viki/jsonm/std.jsonm) is implicitly available.
Common operations include `map`, `filter`, `fold`, `groupBy`, `indexBy`, `sortBy`, `range`,
`zip`, `distinct`, `intersection`, `difference`, and string helpers. Collection operations keep
the input's list or object shape and encounter order unless their result is inherently a list.

Callbacks receive a list index and value, or an object key and value. A callback may accept no
arguments, the value, or the key and value. `A | @f(B)` passes `A` as the first argument to `@f`.

```jsonm
@range(1, 7)
  | @filter(@define(x) $x % 2 == 0)
  | @map(@define(x) $x * $x)
  | @sum()
```

```json
56
```

```jsonm
@define palette {red: "#ff5555", blue: "#5588ff"}
{
  "wires": @map(@palette, @define(color, tint) {
    "name": "${color}Wire",
    "tint": $tint
  }),
  "levels": @repeat(@len(@palette) + 1, @define(i) $i + 1)
}
```

```json
{"wires":{"red":{"name":"redWire","tint":"#ff5555"},"blue":{"name":"blueWire","tint":"#5588ff"}},"levels":[1,2,3]}
```

Macros can capture their defining parameters and can be returned or passed as values.

```jsonm
@define scale(factor) @define(x) $x * $factor
@define twice(x, f) $f($f($x))
@define addOne(x) $x + 1
{
  "scaled": @map([2, 4], @scale(3)),
  "twice": @twice(5, @addOne)
}
```

```json
{"scaled":[6,12],"twice":7}
```

```jsonm
@product(["red", "blue"], ["Wire", "Pipe"])
  | @map(@define(pair) $pair[0] + $pair[1])
  | @chunk(2)
```

```json
[["redWire","redPipe"],["blueWire","bluePipe"]]
```

## Loading documents from Java

Register loaders in lookup order. A loader returns `null` when it does not own an identifier.
JSONM does not read files or access the network on its own.

```java
import io.viki.jsonm.Jsonm;
import java.util.Map;

var files = Map.of(
    "demo:math", Jsonm.compile("@define double(n) $n * 2"),
    "demo:root", Jsonm.compile("""
        @define math @import("math")
        {damage: @math.double(6), options: @import("options")}
        """));
var engine = new Jsonm()
    .register(files::get)
    .register(name -> name.equals("demo:options")
        ? Jsonm.literal(Map.of("enabled", true)) : null);
Object result = engine.expand("demo:root");
```

Unqualified imports inherit the caller's namespace. `@import("path")` evaluates a document's
root value; `@define alias @import("path")` exposes its declared macros. Each root expansion owns
its bindings and result. Register providers before sharing an engine across threads, and make
shared loaders, encoders, and decoders safe for concurrent calls.

## Reuse and codecs

`prepare(id, known)` fixes known environment values and returns a reusable `JsonmTemplate` for the
rest. `JsonmExpression` is a smaller API for scalar expressions that do not need document access.
Both can report whether all inputs are already known with `isConstant()`.

```java
var source = Jsonm.compile("{base: $base, damage: $base * $bonus}");
var engine = new Jsonm(name -> source);
var template = engine.prepare("weapon", Map.of("base", 12));
Object result = template.evaluate(Map.of("bonus", 1.5));
```

The default value tree uses ordered maps, lists, strings, numbers, booleans, and
`JsonNull.INSTANCE`. `literal(tree)` snapshots its input when the source is created;
`literal(value, encoder)` calls the encoder for each expansion. Each expansion returns an owned
tree. `decode` and `JsonmTemplate.decode` adapt that tree to a host type through a `Decoder`.
