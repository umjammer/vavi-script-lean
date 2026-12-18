[![Release](https://jitpack.io/v/umjammer/vavi-script-lean.svg)](https://jitpack.io/#umjammer/vavi-script-lean)
[![Java CI](https://github.com/umjammer/vavi-script-lean/actions/workflows/maven.yml/badge.svg)](https://github.com/umjammer/vavi-script-lean/actions/workflows/maven.yml)
[![CodeQL](https://github.com/umjammer/vavi-script-lean/actions/workflows/codeql.yml/badge.svg)](https://github.com/umjammer/vavi-script-lean/actions/workflows/codeql.yml)
![Java](https://img.shields.io/badge/Java-25-b07219)

# vavi-script-lean

<img alt="logo" src="src/test/resources/duke_lean.png" width="160" />

[JSR-223](https://www.jcp.org/en/jsr/detail?id=223) script engine for [Lean 4](https://lean-lang.org/),
talks with `lean --server` by the Language Server Protocol

## Install

 * [maven](https://jitpack.io/#umjammer/vavi-script-lean)
 * [lean](https://lean-lang.org/install/) ... `lean` is searched at `~/.elan/bin`, then `PATH`

## Usage

```java
ScriptEngine engine = new ScriptEngineManager().getEngineByName("lean");

engine.eval("1 + 1");                                  // 2
engine.eval("""
    def fact : Nat → Nat
      | 0 => 1
      | n + 1 => (n + 1) * fact n
    """);
engine.eval("fact 5");                                 // 120, declarations are kept

engine.put("x", 3);
engine.eval("fact x.toNat");                           // 6

engine.eval("theorem two : 1 + 1 = 2 := rfl");         // checked by lean
engine.eval("theorem bad : 1 + 1 = 3 := rfl");         // ScriptException with line and column

((Closeable) engine).close();                          // stops the server
```

 * a script is commands (`def`, `#eval` ...) or a single term
 * the result is the last message (`#eval`, `#check` ...), former ones and what the script printed go to
   the context's writer, warnings (e.g. `sorry`) go to the error writer
 * a script which has an error leaves no declaration
 * `import` is available at the beginning of any script

### types

| java                                          | lean (bindings) |
|-----------------------------------------------|-----------------|
| `Boolean`                                     | `Bool`          |
| `Byte`, `Short`, `Integer`, `Long`, `BigInteger` | `Int`        |
| `Float`, `Double`                             | `Float`         |
| `String`                                      | `String`        |
| `Character`                                   | `Char`          |
| `List` (not empty, elements have a same type) | `List`          |

 * bindings of other types are not visible from lean
 * results are converted from the text lean displays. an integer becomes the smallest of `Integer`, `Long` and
   `BigInteger`, `List` and `Array` become `List`, `()` becomes `null`, and others are `String` as displayed

### system properties

| name                       | description                                                     | default             |
|----------------------------|-----------------------------------------------------------------|---------------------|
| `vavi.script.lean.command` | path for `lean`                                                 |                     |
| `vavi.script.lean.dir`     | working directory, set a lake project's root to import its modules | current directory |
| `vavi.script.lean.timeout` | timeout for an eval \[ms\]                                      | 0 (unlimited)       |

### limitations

 * when bindings or imports are changed, previous scripts are elaborated again, so `#eval`s with side effects
   written among declarations run again (a script of a single term doesn't)
 * a previous script which gets an error by changing bindings is omitted while the bindings are so
 * lean displays `Float` in 6 decimal places, so results are rounded
 * text printed without a line break at the end by `IO Unit` is not distinguishable from a value

## References

 * https://github.com/eclipse-lsp4j/lsp4j
 * https://github.com/leanprover/lean4/tree/master/src/Lean/Server

## TODO

 * `Invocable`, `Compilable`

---

<sub>image designed by @umjammer, drawn by nano banana</sub>
