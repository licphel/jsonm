# JSONM

A Java 17 JSON macro expander with no runtime dependencies. JSpecify is used only for compilation. Run `gradle build` with Gradle 9 to produce the binary and source jars and run the assertion suite.

## Loading modules

```java
var files = Map.of(
    "example:root", Jsonm.compile("""
        @define math @import("math")
        {count: @math.twice(3), options: @import("options")}
        """),
    "example:math", Jsonm.compile("@define twice(n) @expr($n * 2)"));

var engine = new Jsonm()
    .register(files::get)
    .register(name -> name.equals("example:options")
        ? Jsonm.literal(Map.of("enabled", true)) : null);

Object result = engine.expand("example:root");
```

Import `io.viki.jsonm.Jsonm` and `java.util.Map` for this example. Register loaders in search order before sharing an engine. A loader returns null on a miss and throws on invalid content. No implicit filesystem or classpath access is performed. A bare name inherits the current module's optional namespace. The first colon separates the namespace from the path.

A named import with a literal path exposes the module's exported macros. A value import evaluates its document once per root expansion. Repeated imports receive separate copies. Cycles and unresolved imports fail with their module names. Independent expansions share no variables or import cache. Shared loaders must support concurrent access.

## Adapters

JSON values use string-keyed maps, lists, strings, numbers, booleans and `JsonNull.INSTANCE`. `Jsonm.literal(tree)` snapshots the tree. `Jsonm.literal(value, encoder)` retains the input and encodes it at each evaluation. Synchronize mutable inputs with readers. Use `engine.decode(name, decoder)` or `engine.decode(name, environment, decoder)` to consume the owned output tree.

## Expressions

`JsonmExpression.compile("base * 1.5 * bonus").bind(Map.of("base", 12))` returns an immutable expression. Call `evaluate(Map.of("bonus", 2))` for the remaining calculation. Binding is explicit. Document expansion still requires concrete output. Logical and conditional branches short-circuit.

Originally extracted from Momentum's JSONM module under the MIT license.
