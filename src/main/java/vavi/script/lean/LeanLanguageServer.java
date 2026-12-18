/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.util.concurrent.CompletableFuture;

import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.LanguageServer;


/**
 * The language server protocol plus the Lean specific extension we need.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
interface LeanLanguageServer extends LanguageServer {

    /**
     * @param uri document uri
     * @param version document version
     */
    record WaitForDiagnosticsParams(String uri, int version) {}

    /** Responds after all diagnostics for the document version have been published. */
    @JsonRequest("textDocument/waitForDiagnostics")
    CompletableFuture<Object> waitForDiagnostics(WaitForDiagnosticsParams params);
}
