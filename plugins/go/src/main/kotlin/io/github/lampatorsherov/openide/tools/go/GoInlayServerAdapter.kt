package io.github.lampatorsherov.openide.tools.go

import org.eclipse.lsp4j.InlayHintParams
import org.eclipse.lsp4j.services.LanguageServer
import org.eclipse.lsp4j.services.TextDocumentService

/**
 * Compatibility with the 263.7307.200 LSP inlay cache: it treats a successful null
 * as a failed pull and retains stale hints. Normalize before the request executor
 * collapses missing requests and successful nulls. Remove when upstream fixes it.
 * No extra requests, editor ownership, or protocol framing.
 */
internal fun wrapGoInlayServer(server: LanguageServer): LanguageServer {
    val documents = server.textDocumentService
    val adapted = interceptGoInterfaceMethod(
        TextDocumentService::class.java, documents,
        TextDocumentService::class.java.getMethod("inlayHint", InlayHintParams::class.java)
    ) { args -> normalizeGoInlayResponse(documents.inlayHint(args.single() as InlayHintParams)) }
    return interceptGoInterfaceMethod(
        LanguageServer::class.java, server,
        LanguageServer::class.java.getMethod("getTextDocumentService")
    ) { adapted }
}
