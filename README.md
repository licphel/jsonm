# JSONM

JSONM 用宏和表达式生成 JSON 数据。它可以把一组材料参数展开成多份配置，也可以把一部分计算留到运行时。独立库使用 Java 17，运行时只需要 JDK。JSpecify 用于编译期标注，JUnit 仅用于测试。

## 从一份配置开始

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

每个文件可以先声明宏，再写一个根值。根值可以是对象、数组、字符串、数字、布尔值或 null。只有声明的文件可以作为宏库导入。

对象键可用引号或简单标识符。支持单引号、双引号、行尾逗号、单行和多行注释。路径、颜色、带空格的文本建议加引号。

## 声明与引用

| 写法 | 含义 |
| --- | --- |
| `@define n 3` | 定义无参宏，在一次根展开中缓存文件级无参声明的结果 |
| `@n` | 取得值 |
| `@define f() 3` | 定义无参函数。`@f` 传递函数，`@f()` 调用函数。普通值不能加括号调用。|
| `@define f(a, b = 2) $a * $b` | 定义带参数的宏 |
| `@f(3, b = 4)` | 调用，位置参数在前，具名参数在后 |
| `$x` | 读取参数或环境绑定，保留值类型 |
| `"${x}"` | 文本插值，结果是字符串 |
| `@f` | 引用宏本身，用于别名和回调 |
| `@define(x) $x * 2` | 匿名宏 |
| `$f(3)` | 调用接收到的宏 |
| `@undef name` | 在当前作用域解除名称绑定 |
| `@undef std` | 关闭当前作用域的标准库隐式导入 |

默认参数可以引用前面的参数。同一作用域重复定义会报错。对象和数组开头允许局部声明，声明之间不加逗号。内层声明可以遮蔽外层名称。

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
    @define count 3
    @range(@count) | @expand()
  ]
}
```

```json
{"outer":2,"inner":{"value":25},"items":[0,1,2]}
```

内置名称保留。要重新定义文件级标准库短名，先用 `@undef`。可以直接把宏引用绑定为自己的短名。

```jsonm
@undef len
@define len @getMaximum
@define size @getLength
[@len(3, 7), @size([1, 2])]
```

```json
[7,2]
```

## 字段、索引与展开

用 `.name` 访问字段，用 `[0]` 访问从零开始的下标，用 `[$key]` 动态取值。下标紧贴左侧值。含点的完整键用 `["a.b"]`。访问不存在的键默认报错，允许用 `??` 或 `@get` 的第三个参数提供缺省值。

用 `value | @expand()` 或 `@expand(value)` 展开。数组元素和位置参数要求列表，对象字段要求对象。后写的同名字段覆盖前值，只覆盖当前层。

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

## 表达式

支持括号、一元 `!` 和负号、`* / %`、`+ -`、比较、相等判断、`&&`、`||`、`??` 和 `条件 ? 成立值 : 否则值`。建议在算术运算符两边留空格，避免和资源路径中的斜线、连字符混淆。整数相除截断，保留小数时使用浮点数。逻辑和条件表达式短路求值。`@match` 根据输入对应的字符串键选择分支，最后一个参数是默认值。

```jsonm
@define price(tier) @match($tier, {iron: 5, gold: 12}, 1)
@define total(tier, amount) $amount > 0 ? @price($tier) * $amount : 0
[@total("gold", 2), @total("wood", 3), @total("iron", 0)]
```

```json
[24,3,0]
```

## 高阶宏、闭包与管道

宏可以传给其他宏，也可以返回宏。匿名宏捕获声明时可见的参数。最终的 JSON 结果里不能含有宏。递归调用和循环导入都会报错。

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

`A | @f(B)` 等价于 `@f(A, B)`。管道从左到右执行。不要在末尾再加竖线。

```jsonm
@range(1, 7)
  | @filter(@define(x) $x % 2 == 0)
  | @map(@define(x) $x * $x)
  | @sum()
```

```json
56
```

### 集合回调

| 声明 | 列表 | 对象 |
| --- | --- | --- |
| `@define()` | 无参数 | 无参数 |
| `@define(v)` | 元素 | 字段值 |
| `@define(k, v)` | 从 0 开始的下标和元素 | 字段名和字段值 |

`map` 和 `filter` 保留输入的集合形状。折叠使用 `(acc, v)` 或 `(acc, k, v)`。重复生成使用 `@repeat(数量, 值或回调)`，数量是任意求值为非负整数的表达式。传普通值时复制，传宏时每次调用，可接收下标。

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

## 模块加载

加载器由宿主显式注册。按注册顺序查找，返回 null 继续查找，抛异常终止。默认不会读取文件系统或网络。模块名可以带命名空间。未限定的路径继承发起调用的文件的命名空间，从命名空间根开始解析。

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

- `@define math @import("math")` 声明命名空间，使用字符串字面路径，按需调用导出的宏。
- 直接写 `@import("options")` 计算模块的根值。一次根展开只计算一次，各次读取返回独立副本。
- `@define(x) $x * 2` 放在文件最外层时声明文件参数。可用 `@demo:double(3)` 直接调用对应文档。
- `$self` 是根文档路径的末段，`$namespace` 是根命名空间，`$source` 是当前文档的完整名字。
- 注册完成后再跨线程共享引擎。加载器、编码器和解码器需要自行保证并发安全。

## 静态展开与动态模板

`expand` 需要产出具体值。使用 `prepare` 时，已给出的环境变量固定下来。完全静态的结果只计算一次，动态文档可以复用已经求值的根对象字段。缺少输入的动态部分在 `evaluate` 时重新求值。条件行、展开和宏内部的动态计算可能重新执行。重新加载源文件后需要重新创建模板。

```java
var source = Jsonm.compile("{base: $base, damage: $base * $bonus}");
var engine = new Jsonm(name -> source);
var template = engine.prepare("weapon", Map.of("base", 12));
Object result = template.evaluate(Map.of("bonus", 1.5));
```

只计算标量时，`JsonmExpression.compile("base * 1.5 * bonus").bind(Map.of("base", 12))` 会把已知的子表达式折叠成常量。用 `isConstant()` 判断是否还有待计算的部分。环境支持 Integer、Float、Double、String、Boolean。独立标量表达式用扁平名称，不能访问模块。

## 编解码

默认输出是由有序 Map、List、字符串、数字、布尔及 `JsonNull.INSTANCE` 组成的树。每次展开返回独立结果。

```java
record Point(int x, int y) {}
Encoder<Point> encoder = p -> Map.of("x", p.x(), "y", p.y());
Decoder<Point> decoder = tree -> {
  var fields = (Map<?, ?>) tree;
  return new Point((int) fields.get("x"), (int) fields.get("y"));
};
var engine = new Jsonm(name -> Jsonm.literal(new Point(3, 4), encoder));
Point point = engine.decode("point", decoder);
```

以上类型来自 `io.viki.jsonm` 和 `java.util`。`literal(tree)` 在创建时做快照，`literal(value, encoder)` 在实际展开时读取输入。可变输入由调用方协调访问。

## 标准库速查

[std.jsonm](src/main/resources/io/viki/jsonm/std.jsonm) 随 JAR 打包并隐式导入。短名是普通宏，完整名称可以单独调用。所有以集合为输入的操作都保持确定的遍历顺序，排序为稳定排序。

| 场景 | 常用调用 |
| --- | --- |
| 集合变换 | `map(A,f)`、`filter(A,f)`、`reject(A,f)`、`flatMap(A,f)`、`flat(A)` |
| 聚合 | `fold(A,initial,f)`、`sum(A)`、`average(A)`、`groupBy(A,f)`、`indexBy(A,f)` |
| 查询 | `len(A)`、`has(A,x)`、`any(A,f)`、`all(A,f)`、`find(A,f,default)` |
| 顺序 | `sortBy(A,f)`、`reverse(A)`、`first(A)`、`last(A)`、`take(A,n)`、`drop(A,n)`、`slice(A,start,end)` |
| 序列 | `repeat(n,x)`、`range(end)`、`range(start,end,step)`、`zip(A,B)`、`concat(A,B)` |
| 集合关系 | `distinct(A)`、`union(A,B)`、`intersection(A,B)`、`difference(A,B)`、`remove(A,...values)` |
| 对象 | `get(A,path,default)`、`put(A,path,value)`、`select(A,...keys)`、`discard(A,...keys)` |
| 转换 | `keys(A)`、`vals(A)`、`entries(A)`、`fromEntries(pairs)`、`fromKeys(keys,value)` |
| 字符串 | `upper`、`lower`、`cap`、`uncap`、`trim`、`replace`、`split`、`join`、`fmt` |
| 数学 | `min`、`max`、`clamp`、`floor`、`ceil`、`round`、`abs`、`pow`、`sqrt` |
| 检查 | `type(value)`、`assert(condition,message)` |

表中省略了调用前缀 `@`。区间和切片不含右端点，zip 截到较短的输入。groupBy 和 indexBy 的键必须是字符串，indexBy 遇到重复键会报错。get 和 put 的路径可以是单个键、下标或混合路径数组。

## 原有文档语法

仍支持 `@params`、`@include`、`@definelocal`、`@expr`、`@choice`、`@mapi`、旧式筛选谓词，以及按行选择的 `@if / @elif / @else / @endif`。旧式谓词可以直接使用环境名称、`defined(name)` 和 `@contains`。`@map(keys, value)` 创建对象，`@repeat(text, count)` 重复字符串。新配置推荐使用 `@fromKeys` 和显式回调。

## 构建与测试

使用 JDK 17 或更新版本以及 Gradle 9。在仓库根目录执行 `gradle build`。运行 `gradle test` 可单独执行 JUnit 5 测试，报告位于 `build/reports/tests/test/index.html`。

最初从 Momentum 的 JSONM 模块拆出，使用 MIT 许可证。
