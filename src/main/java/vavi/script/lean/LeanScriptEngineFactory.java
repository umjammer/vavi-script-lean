/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.util.List;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;


/**
 * LeanScriptEngineFactory.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
public class LeanScriptEngineFactory implements ScriptEngineFactory {

    @Override
    public String getEngineName() {
        return "Vavi Lean";
    }

    @Override
    public String getEngineVersion() {
        return "0.0.1";
    }

    @Override
    public List<String> getExtensions() {
        return List.of("lean");
    }

    @Override
    public List<String> getMimeTypes() {
        return List.of("text/x-lean", "application/x-lean");
    }

    @Override
    public List<String> getNames() {
        return List.of("lean", "Lean", "lean4", "VaviLean");
    }

    @Override
    public String getLanguageName() {
        return "Lean";
    }

    @Override
    public String getLanguageVersion() {
        return "4";
    }

    @Override
    public Object getParameter(String key) {
        return switch (key) {
            case ScriptEngine.ENGINE -> getEngineName();
            case ScriptEngine.ENGINE_VERSION -> getEngineVersion();
            case ScriptEngine.LANGUAGE -> getLanguageName();
            case ScriptEngine.LANGUAGE_VERSION -> getLanguageVersion();
            case ScriptEngine.NAME -> getNames().getFirst();
            // "THREADING" is null, declarations by a thread are visible to others
            default -> null;
        };
    }

    @Override
    public String getMethodCallSyntax(String obj, String m, String... args) {
        StringBuilder sb = new StringBuilder(obj).append('.').append(m);
        for (String arg : args) {
            sb.append(" (").append(arg).append(')');
        }
        return sb.toString();
    }

    @Override
    public String getOutputStatement(String toDisplay) {
        return "#eval IO.println " + LeanValues.quote(toDisplay);
    }

    @Override
    public String getProgram(String... statements) {
        return String.join("\n", statements);
    }

    @Override
    public ScriptEngine getScriptEngine() {
        return new LeanScriptEngine(this);
    }
}
