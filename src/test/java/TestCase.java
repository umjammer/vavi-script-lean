/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;

import vavi.util.properties.annotation.Property;
import vavi.util.properties.annotation.PropsEntity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;


/**
 * TestCase.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
@EnabledIf("leanExists")
@PropsEntity(url = "file:local.properties")
class TestCase {

    static boolean localPropertiesExists() {
        return Files.exists(Paths.get("local.properties"));
    }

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

    @Property(name = "foo.bar")
    String lean = "src/test/resources/test.lean";

    ScriptEngine engine;
    StringWriter out = new StringWriter();
    StringWriter err = new StringWriter();

    @BeforeEach
    void setup() throws Exception {
        if (localPropertiesExists()) {
            PropsEntity.Util.bind(this);
        }

        engine = new ScriptEngineManager().getEngineByName("lean");
        engine.getContext().setWriter(out);
        engine.getContext().setErrorWriter(err);
    }

    @Test
    //@EnabledIfSystemProperty(named = "vavi.test", matches = "ide")
    void test1() throws Exception {
        int l = 1;
        for (var line : Files.readString(Path.of(lean)).split("\n"))
            System.out.println(l++ + " " + engine.eval(line));
        System.out.println("--- out ---");
        System.out.println(out);
        System.out.println("--- err ---");
        System.out.println(err);
    }
}
