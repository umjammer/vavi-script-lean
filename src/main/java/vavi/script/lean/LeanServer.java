/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DidChangeTextDocumentParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.MessageActionItem;
import org.eclipse.lsp4j.MessageParams;
import org.eclipse.lsp4j.PublishDiagnosticsParams;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.ShowMessageRequestParams;
import org.eclipse.lsp4j.TextDocumentContentChangeEvent;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.VersionedTextDocumentIdentifier;
import org.eclipse.lsp4j.jsonrpc.Launcher;
import org.eclipse.lsp4j.jsonrpc.services.JsonNotification;
import org.eclipse.lsp4j.services.LanguageClient;

import static java.lang.System.getLogger;


/**
 * A {@code lean --server} process holding a single virtual document.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
class LeanServer implements Closeable {

    private static final Logger logger = getLogger(LeanServer.class.getName());

    private final Process process;
    private final ExecutorService executor;
    private final LeanLanguageServer server;
    private final String uri;

    private int version = 1;

    /** latest diagnostics, guarded by "this.client" */
    private final Client client = new Client();

    /**
     * Starts and initializes a server.
     *
     * @param directory the working directory, a lake project root makes its modules importable
     * @param timeout zero means unlimited
     * @throws IOException the server cannot be started
     */
    LeanServer(Path directory, Duration timeout) throws IOException, InterruptedException, TimeoutException {
        directory = directory.toAbsolutePath().normalize();
        // the document is never written to the disk
        this.uri = directory.resolve("VaviScript.lean").toUri().toString();
        this.process = new ProcessBuilder(command())
                .directory(directory.toFile())
                .start();
        // daemon, so that an unclosed engine never prevents the jvm from exiting
        this.executor = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("lean-", 0).factory());
        try {
            executor.execute(this::drainError);

            Launcher<LeanLanguageServer> launcher = new Launcher.Builder<LeanLanguageServer>()
                    .setLocalService(client)
                    .setRemoteInterface(LeanLanguageServer.class)
                    .setInput(process.getInputStream())
                    .setOutput(process.getOutputStream())
                    .setExecutorService(executor)
                    .create();
            launcher.startListening();
            this.server = launcher.getRemoteProxy();

            InitializeParams params = new InitializeParams();
            params.setCapabilities(new ClientCapabilities());
            await(server.initialize(params), timeout);
            server.initialized(new InitializedParams());
            server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(
                    new TextDocumentItem(uri, "lean4", version, "")));
        } catch (IOException | InterruptedException | TimeoutException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /** @return the command line for the server */
    private static List<String> command() {
        List<String> command = new ArrayList<>();
        String lean = System.getProperty("vavi.script.lean.command");
        if (lean == null) {
            // applications launched by gui often don't have elan in their PATH
            Path elan = Path.of(System.getProperty("user.home"), ".elan", "bin", "lean");
            lean = Files.isExecutable(elan) ? elan.toString() : "lean";
        }
        command.add(lean);
        command.add("--server");
        // default is 200 ms, which is meant for human typing
        command.add("-Dserver.reportDelayMs=0");
        return command;
    }

    /**
     * Replaces the whole document. Lean reuses the results for the unchanged beginning.
     *
     * @param text the new document
     * @param timeout zero means unlimited
     * @return all diagnostics of the document
     * @throws IOException the server has been crashed, this object is not usable anymore
     * @throws TimeoutException this object is not usable anymore
     */
    List<Diagnostic> update(String text, Duration timeout) throws IOException, InterruptedException, TimeoutException {
        version++;
logger.log(Level.TRACE, () -> "document: " + version + "\n" + text);
        server.getTextDocumentService().didChange(new DidChangeTextDocumentParams(
                new VersionedTextDocumentIdentifier(uri, version),
                List.of(new TextDocumentContentChangeEvent(text))));
        await(server.waitForDiagnostics(new LeanLanguageServer.WaitForDiagnosticsParams(uri, version)), timeout);
        return client.get(version);
    }

    /** Waits a response, also watches the process because nobody completes the future when it died. */
    private void await(CompletableFuture<?> future, Duration timeout) throws IOException, InterruptedException, TimeoutException {
        CompletableFuture<?> exit = process.onExit().thenAccept(p -> {
            throw new IllegalStateException("lean server exited: " + p.exitValue());
        });
        CompletableFuture<?> any = CompletableFuture.anyOf(future, exit);
        try {
            if (timeout.isZero()) {
                any.get();
            } else {
                any.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            }
        } catch (ExecutionException e) {
            throw new IOException(e.getCause().getMessage(), e.getCause());
        }
    }

    boolean isAlive() {
        return process.isAlive();
    }

    /** Kills the server, and its workers also because a worker in an infinite loop survives otherwise. */
    @Override
    public void close() {
        List<ProcessHandle> workers = process.descendants().toList();
        process.destroy();
        workers.forEach(ProcessHandle::destroyForcibly);
        executor.shutdownNow();
    }

    /** */
    private void drainError() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
logger.log(Level.DEBUG, line);
            }
        } catch (IOException e) {
logger.log(Level.TRACE, e.getMessage(), e);
        }
    }

    /** Receives messages from the server. */
    static class Client implements LanguageClient {

        private int version = -1;
        private List<Diagnostic> diagnostics = List.of();

        @Override
        public synchronized void publishDiagnostics(PublishDiagnosticsParams params) {
            version = params.getVersion() != null ? params.getVersion() : -1;
            diagnostics = params.getDiagnostics();
        }

        synchronized List<Diagnostic> get(int version) {
            return this.version == version ? diagnostics : List.of();
        }

        @JsonNotification("$/lean/fileProgress")
        public void fileProgress(Object params) {
        }

        @Override
        public CompletableFuture<Void> registerCapability(RegistrationParams params) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshInlayHints() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> refreshSemanticTokens() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void telemetryEvent(Object object) {
        }

        @Override
        public void showMessage(MessageParams params) {
logger.log(Level.INFO, params.getMessage());
        }

        @Override
        public CompletableFuture<MessageActionItem> showMessageRequest(ShowMessageRequestParams params) {
logger.log(Level.INFO, params.getMessage());
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void logMessage(MessageParams params) {
logger.log(Level.DEBUG, params.getMessage());
        }
    }
}
