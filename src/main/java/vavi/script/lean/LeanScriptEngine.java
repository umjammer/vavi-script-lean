/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.script.AbstractScriptEngine;
import javax.script.Bindings;
import javax.script.ScriptContext;
import javax.script.ScriptEngineFactory;
import javax.script.ScriptException;
import javax.script.SimpleBindings;

import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;

import static java.lang.System.getLogger;


/**
 * LeanScriptEngine.
 * <p>
 * Works like a REPL. A script is either commands ({@code def}, {@code theorem}, {@code #eval} ...)
 * or a single term, which is evaluated by {@code #eval}. Declarations are kept for following evals,
 * a script which has an error leaves nothing.
 * </p>
 * <p>
 * The document sent to the server is
 * </p>
 * <pre>
 *  imports
 *  bindings          (def «name» : type := value)
 *  accepted scripts
 *  current script
 * </pre>
 * <p>
 * Lean only elaborates the changed part and after, so usually the current script only. When imports or
 * bindings are changed, accepted scripts are elaborated again, including {@code #eval} commands in them.
 * Accepted scripts which have errors by the change are omitted while the bindings are so.
 * </p>
 * system properties
 * <ul>
 *  <li>{@code vavi.script.lean.command} ... path for lean, default is "~/.elan/bin/lean" if exists or "lean"</li>
 *  <li>{@code vavi.script.lean.dir} ... working directory e.g. a lake project, default is the current directory</li>
 *  <li>{@code vavi.script.lean.timeout} ... timeout for an eval in milliseconds, default is 0 (unlimited)</li>
 * </ul>
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
public class LeanScriptEngine extends AbstractScriptEngine implements Closeable {

    private static final Logger logger = getLogger(LeanScriptEngine.class.getName());

    /**
     * An empty module doc. Without this, the next script may be parsed as a continuation of the previous one
     * ({@code def a := f} + {@code 1}), and lean evaluates the last command again when something is appended.
     */
    private static final String SEPARATOR = "\n/-! -/\n";

    /** white spaces and comments (nested block comments are not supported) */
    private static final String BLANK = "(?:\\s|--[^\\n]*(?:\\n|\\z)|/-(?![-!])(?s:.*?)-/)*+";

    private static final Pattern blank = Pattern.compile(BLANK);

    private static final Pattern importCommand = Pattern.compile(
            "(" + BLANK + ")((?:(?:public|private|meta)\\s+)*import\\s+(?:all\\s+)?[\\w.«»']+)");

    private static final Pattern identifier = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

    private final ScriptEngineFactory factory;

    private LeanServer server;

    private Set<String> imports = new LinkedHashSet<>();

    /** accepted scripts, each one ends with the separator */
    private final List<String> history = new ArrayList<>();

    /** imports and bindings which {@link #active} is valid for */
    private String preamble = "";

    /** accepted scripts without ones which have errors under the {@link #preamble} */
    private List<String> active = new ArrayList<>();

    /** */
    LeanScriptEngine(ScriptEngineFactory factory) {
        this.factory = factory;
    }

    @Override
    public Object eval(Reader reader, ScriptContext context) throws ScriptException {
        try {
            StringWriter writer = new StringWriter();
            reader.transferTo(writer);
            return eval(writer.toString(), context);
        } catch (IOException e) {
            throw new ScriptException(e);
        }
    }

    @Override
    public synchronized Object eval(String script, ScriptContext context) throws ScriptException {
        // positions from the server count "\r\n" as one line break anyway
        script = script.replace("\r\n", "\n");

        // imports are only allowed at the beginning of the document
        Set<String> imports = new LinkedHashSet<>(this.imports);
        StringBuilder body = new StringBuilder(script);
        Matcher matcher = importCommand.matcher(script);
        int end = 0;
        while (matcher.region(end, script.length()).lookingAt()) {
            imports.add(matcher.group(2).replaceAll("\\s+", " "));
            // keep positions
            for (int i = matcher.start(2); i < matcher.end(2); i++) {
                if (body.charAt(i) != '\n') {
                    body.setCharAt(i, ' ');
                }
            }
            end = matcher.end();
        }
        script = body.toString();

        prepare(imports, context);
        String prefix = preamble + String.join("", active);
        int scriptLine = lines(prefix);

        boolean isTerm = false;
        List<Diagnostic> diagnostics = update(prefix + script + SEPARATOR);
        if (isNotCommand(diagnostics, script, scriptLine)) {
            isTerm = true;
            // line breaks are for a trailing line comment and for keeping columns
            diagnostics = update(prefix + "#eval (\n" + script + "\n)" + SEPARATOR);
        }

        diagnostics = diagnostics.stream().filter(d -> d.getRange().getStart().getLine() >= scriptLine).toList();
        Object result = report(diagnostics, context);

        int offset = scriptLine + (isTerm ? 1 : 0);
        for (Diagnostic d : diagnostics) {
            if (d.getSeverity() == DiagnosticSeverity.Error) {
                Position start = d.getRange().getStart();
                // an error for the whole term is at "#eval", an error at the end of the script is at the separator
                int line = Math.clamp(start.getLine() - offset, 0, lines(script));
                int column = start.getLine() < offset ? 0 : start.getCharacter();
                Object fileName = context.getAttribute(FILENAME);
                int omitted = history.size() - active.size();
                String note = omitted == 0 ? "" :
                        "\n(" + omitted + " previously evaluated script(s) are omitted, because of errors under the current bindings)";
                throw new ScriptException(message(d) + note, fileName != null ? fileName.toString() : "<unknown>", line + 1, column + 1);
            }
        }

        this.imports = imports;
        if (!isTerm && !blank.matcher(script).matches()) {
            history.add(script + SEPARATOR);
            active.add(script + SEPARATOR);
        }
        return result;
    }

    /**
     * Updates {@link #preamble} and {@link #active}. This is done without the current script,
     * so that side effects of it happen only once.
     */
    private void prepare(Set<String> imports, ScriptContext context) throws ScriptException {
        StringBuilder sb = new StringBuilder();
        imports.forEach(i -> sb.append(i).append('\n'));
        int bindingsLine = lines(sb);
        sb.append(declareBindings(context));
        String preamble = sb.toString();
        if (preamble.equals(this.preamble)) {
            return;
        }

        List<String> active = new ArrayList<>(history);
        boolean changed;
        do {
            changed = false;
            List<Integer> errors = new ArrayList<>();
            int line = lines(preamble);
            for (Diagnostic d : update(preamble + String.join("", active))) {
                if (d.getSeverity() == DiagnosticSeverity.Error) {
                    int start = d.getRange().getStart().getLine();
                    if (start < line) {
                        throw new ScriptException((start < bindingsLine ? "import: " : "binding: ") + message(d));
                    }
                    errors.add(start);
                }
            }
            // scripts depending on the omitted one will be found by the next turn
            for (Iterator<String> i = active.iterator(); i.hasNext(); ) {
                int start = line;
                line += lines(i.next());
                int end = line;
                if (errors.stream().anyMatch(e -> start <= e && e < end)) {
                    i.remove();
                    changed = true;
                }
            }
        } while (changed);

        this.preamble = preamble;
        this.active = active;
    }

    /** @return true when the parser refused the very first token as a command */
    private static boolean isNotCommand(List<Diagnostic> diagnostics, String script, int scriptLine) {
        Matcher matcher = blank.matcher(script);
        int first = matcher.lookingAt() ? matcher.end() : 0;
        String skipped = script.substring(0, first);
        int line = scriptLine + lines(skipped);
        int column = first - (skipped.lastIndexOf('\n') + 1);
        return first < script.length() && diagnostics.stream()
                .filter(d -> d.getSeverity() == DiagnosticSeverity.Error && message(d).endsWith("expected command"))
                .map(d -> d.getRange().getStart())
                .anyMatch(p -> p.getLine() >= scriptLine &&
                        (p.getLine() < line || p.getLine() == line && p.getCharacter() <= column));
    }

    /**
     * Writes outputs and warnings.
     * @return the last value
     */
    private static Object report(List<Diagnostic> diagnostics, ScriptContext context) throws ScriptException {
        List<Diagnostic> infos = new ArrayList<>();
        try {
            Writer errorWriter = context.getErrorWriter();
            for (Diagnostic d : diagnostics) {
                if (d.getSeverity() == DiagnosticSeverity.Information) {
                    infos.add(d);
                } else if (d.getSeverity() == DiagnosticSeverity.Warning) {
                    errorWriter.write("warning: " + message(d) + "\n");
                }
            }
            errorWriter.flush();

            Object result = null;
            Writer writer = context.getWriter();
            for (int i = 0; i < infos.size(); i++) {
                String message = message(infos.get(i));
                // a value never ends with a line break, so this is what the script printed
                boolean isOutput = message.endsWith("\n");
                // printed without a line break, then the value follows for the same command
                boolean isFollowed = i + 1 < infos.size() && infos.get(i).getRange().equals(infos.get(i + 1).getRange());
                if (isOutput || isFollowed) {
                    writer.write(message);
                } else if (i + 1 < infos.size()) {
                    writer.write(message + "\n");
                } else {
                    result = LeanValues.toJava(message);
                }
            }
            writer.flush();
            return result;
        } catch (IOException e) {
            throw new ScriptException(e);
        }
    }

    /** Sends the document, (re)starts the server if necessary. */
    private List<Diagnostic> update(String document) throws ScriptException {
        Duration timeout = Duration.ofMillis(Long.getLong("vavi.script.lean.timeout", 0));
        try {
            if (server == null || !server.isAlive()) {
                close();
                server = new LeanServer(Path.of(System.getProperty("vavi.script.lean.dir", "")), timeout);
            }
            return server.update(document, timeout);
        } catch (IOException e) {
            close();
            throw new ScriptException(e);
        } catch (TimeoutException e) {
            close();
            throw (ScriptException) new ScriptException("timeout: " + timeout.toMillis() + " ms").initCause(e);
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
            throw new ScriptException(e);
        }
    }

    /** @return one line for each binding */
    private static String declareBindings(ScriptContext context) {
        // sorted, because the order must be stable to let lean reuse results
        Map<String, Object> variables = new TreeMap<>();
        for (int scope : new int[] {ScriptContext.GLOBAL_SCOPE, ScriptContext.ENGINE_SCOPE}) {
            Bindings bindings = context.getBindings(scope);
            if (bindings != null) {
                variables.putAll(bindings);
            }
        }
        StringBuilder sb = new StringBuilder();
        variables.forEach((name, value) -> {
            if (!identifier.matcher(name).matches()) {
                return; // e.g. "javax.script.filename"
            }
            LeanValues.toLean(value).ifPresentOrElse(
                    v -> sb.append("def «%s» : %s := %s\n".formatted(name, v.type(), v.term())),
                    () -> logger.log(Level.DEBUG, () -> "binding is ignored, no lean type for: " + name));
        });
        return sb.isEmpty() ? "" : sb.append(SEPARATOR).toString();
    }

    private static String message(Diagnostic d) {
        return d.getMessage().isLeft() ? d.getMessage().getLeft() : d.getMessage().getRight().getValue();
    }

    private static int lines(CharSequence s) {
        return (int) s.chars().filter(c -> c == '\n').count();
    }

    @Override
    public Bindings createBindings() {
        return new SimpleBindings();
    }

    @Override
    public ScriptEngineFactory getFactory() {
        return factory;
    }

    /** Stops the server. Declarations are kept, and the server will be restarted by the next eval. */
    @Override
    public synchronized void close() {
        if (server != null) {
            server.close();
            server = null;
        }
    }
}
