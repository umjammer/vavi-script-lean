/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import javax.script.SimpleBindings;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;


/**
 * LeanScriptEngineTest. needs lean installed.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
@EnabledIf("leanExists")
@Timeout(120)
class LeanScriptEngineTest {

    static boolean leanExists() {
        try {
            return new ProcessBuilder("lean", "--version")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @TempDir
    Path dir;

    ScriptEngine engine;
    StringWriter out = new StringWriter();
    StringWriter err = new StringWriter();

    @BeforeEach
    void setup() {
        engine = new ScriptEngineManager().getEngineByName("lean");
        engine.getContext().setWriter(out);
        engine.getContext().setErrorWriter(err);
    }

    @AfterEach
    void tearDown() {
        ((LeanScriptEngine) engine).close();
    }

    @Test
    void discovery() {
        ScriptEngineManager manager = new ScriptEngineManager();
        assertInstanceOf(LeanScriptEngine.class, manager.getEngineByExtension("lean"));
        assertInstanceOf(LeanScriptEngine.class, manager.getEngineByMimeType("text/x-lean"));
    }

    @Test
    void values() throws Exception {
        assertEquals(2, engine.eval("1 + 1"));
        assertEquals(-3, engine.eval("(-3 : Int)"));
        assertEquals(1L << 40, engine.eval("2 ^ 40"));
        assertEquals(BigInteger.TWO.pow(100), engine.eval("2 ^ 100"));
        assertEquals(1.5, engine.eval("(1.5 : Float)"));
        assertEquals(false, engine.eval("true && false"));
        assertEquals("日本𝄞\n\"q\"\\", engine.eval("\"日本𝄞\\n\\\"q\\\"\\\\\""));
        assertEquals("5", engine.eval("\"5\""));
        assertEquals('a', engine.eval("'a'"));
        assertEquals(List.of(List.of(1, 2), List.of()), engine.eval("#[[1, 2], []]"));
        assertEquals(100, ((List<?>) engine.eval("List.range 100")).size());
        assertEquals("some 3", engine.eval("some 3"));
        assertNull(engine.eval("()"));
        assertNull(engine.eval(""));
        assertNull(engine.eval("-- comment only"));
        assertEquals(3, engine.eval("-- comment\n/- block -/ 1 + 2 -- trailing"));
        assertEquals(2, engine.eval(new StringReader("1 + 1")));
    }

    @Test
    void declarationsAreKept() throws Exception {
        assertNull(engine.eval("def fact : Nat → Nat\n  | 0 => 1\n  | n + 1 => (n + 1) * fact n"));
        assertEquals(120, engine.eval("fact 5"));
        assertEquals(6, engine.eval("def six := fact 3\n#eval six"));
        // must not be parsed as "def five := 5 1"
        engine.eval("def five := 5");
        assertEquals(1, engine.eval("1"));
        assertEquals(5, engine.eval("five"));
        engine.eval("open Nat");
        assertEquals(3, engine.eval("succ 2"));
        assertEquals("fact : Nat → Nat", engine.eval("#check fact"));
    }

    @Test
    void proof() throws Exception {
        assertNull(engine.eval("theorem two : 1 + 1 = 2 := rfl"));
        assertThrows(ScriptException.class, () -> engine.eval("theorem bad : 1 + 1 = 3 := rfl"));
        assertEquals("", err.toString());
        engine.eval("theorem lazy : 1 + 1 = 3 := sorry");
        assertTrue(err.toString().contains("sorry"), err.toString());
    }

    @Test
    void output() throws Exception {
        assertNull(engine.eval(engine.getFactory().getOutputStatement("hello \"lean\"")));
        assertEquals("hello \"lean\"\n", out.toString());
        out.getBuffer().setLength(0);
        assertEquals(5, engine.eval("do\n  IO.print \"hi\"\n  return 5"));
        assertEquals("hi", out.toString());
        out.getBuffer().setLength(0);
        assertEquals(2, engine.eval("#eval 1\n#eval 2"));
        assertEquals("1\n", out.toString());
    }

    @Test
    void sideEffectsRunOnce() throws Exception {
        Path log = dir.resolve("log");
        engine.put("log", log.toString());
        engine.eval("#eval do\n  let h ← IO.FS.Handle.mk log .append\n  h.putStrLn \"run\"");
        engine.eval("def a := 1");
        engine.eval("a + 1");
        assertThrows(ScriptException.class, () -> engine.eval("nope"));
        assertEquals(1, Files.readAllLines(log).size());
    }

    @Test
    void errors() throws Exception {
        engine.eval("def a := 1");
        ScriptException e = assertThrows(ScriptException.class, () -> engine.eval("def b := 2\ndef c : Nat := \"s\""));
        assertTrue(e.getMessage().contains("Type mismatch"), e.getMessage());
        assertEquals(2, e.getLineNumber());
        assertEquals(16, e.getColumnNumber());

        // a failed script leaves nothing
        e = assertThrows(ScriptException.class, () -> engine.eval("a +\n  b"));
        assertEquals(2, e.getLineNumber());
        assertEquals(3, e.getColumnNumber());

        e = assertThrows(ScriptException.class, () -> engine.eval("def d :="));
        assertEquals(1, e.getLineNumber());
        assertThrows(ScriptException.class, () -> engine.eval("/- unterminated"));
        e = assertThrows(ScriptException.class, () -> engine.eval("(throw (IO.userError \"bad\") : IO Nat)"));
        assertTrue(e.getMessage().startsWith("bad"), e.getMessage());

        engine.put(ScriptEngine.FILENAME, "foo.lean");
        e = assertThrows(ScriptException.class, () -> engine.eval("nope"));
        assertEquals("foo.lean", e.getFileName());

        assertEquals(1, engine.eval("a"));
    }

    @Test
    void bindings() throws Exception {
        engine.put("x", 3);
        assertEquals(-2, engine.eval("x - 5"));
        engine.eval("def twice := x * 2");
        engine.put("x", 10);
        assertEquals(20, engine.eval("twice"));

        engine.put("s", "a\"\\\n\r\u0001日本");
        assertEquals("a\"\\\n\r\u0001日本", engine.eval("s"));
        engine.put("d", -1.0e-5);
        assertEquals(true, engine.eval("d == -0.00001"));
        engine.put("c", '\'');
        assertEquals('\'', engine.eval("c"));
        engine.put("l", List.of(List.of(1, 2), List.of(-3)));
        assertEquals(List.of(List.of(1, 2), List.of(-3)), engine.eval("l"));
        engine.put("end", true);
        assertEquals(true, engine.eval("«end»"));
        // no lean counterpart
        engine.put("o", new Object());
        assertThrows(ScriptException.class, () -> engine.eval("o"));

        assertEquals(7, engine.eval("y", new SimpleBindings(java.util.Map.of("y", 7))));
    }

    @Test
    void bindingBreaksPreviousScript() throws Exception {
        engine.put("x", 3);
        engine.eval("def y := x + 1");
        engine.eval("def z := y + 1");
        engine.eval("def w := 1");
        engine.put("x", "string");
        assertEquals(1, engine.eval("w"));
        ScriptException e = assertThrows(ScriptException.class, () -> engine.eval("z"));
        assertTrue(e.getMessage().contains("2 previously evaluated script(s)"), e.getMessage());
        engine.put("x", 4);
        assertEquals(6, engine.eval("z"));

        engine.put("id", 1);
        e = assertThrows(ScriptException.class, () -> engine.eval("w"));
        assertTrue(e.getMessage().startsWith("binding: "), e.getMessage());
    }

    @Test
    void imports() throws Exception {
        engine.eval("def a := 1");
        assertEquals(1, engine.eval("-- comment\nimport Std.Data.HashMap\nimport Std.Data.HashSet\n\n#eval (({} : Std.HashMap Nat Nat).insert a 2).size"));
        assertEquals(0, engine.eval("({} : Std.HashSet Nat).size"));
        ScriptException e = assertThrows(ScriptException.class, () -> engine.eval("import Nope\n#eval 1"));
        assertTrue(e.getMessage().startsWith("import: "), e.getMessage());
        assertEquals(1, engine.eval("a"));
    }

    @Test
    void recoversFromCrash() throws Exception {
        engine.eval("def a := 1");
        assertThrows(ScriptException.class, () -> engine.eval("(IO.Process.exit 3 : IO Unit)"));
        assertEquals(1, engine.eval("a"));
    }

    @Test
    void timeout() throws Exception {
        engine.eval("partial def loop (n : Nat) : IO Nat := loop (n + 1)");
        System.setProperty("vavi.script.lean.timeout", "3000");
        try {
            ScriptException e = assertThrows(ScriptException.class, () -> engine.eval("loop 0"));
            assertTrue(e.getMessage().startsWith("timeout"), e.getMessage());
        } finally {
            System.clearProperty("vavi.script.lean.timeout");
        }
        assertEquals(2, engine.eval("1 + 1"));
    }

    @Test
    void lakeProject() throws Exception {
        Files.writeString(dir.resolve("lakefile.toml"), "name = \"foo\"\n[[lean_lib]]\nname = \"Foo\"\n");
        Files.writeString(dir.resolve("Foo.lean"), "def foo := 42\n");
        System.setProperty("vavi.script.lean.dir", dir.toString());
        try {
            assertEquals(42, engine.eval("import Foo\n#eval foo"));
        } finally {
            System.clearProperty("vavi.script.lean.dir");
        }
    }
}
