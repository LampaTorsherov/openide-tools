package io.github.lampatorsherov.openide.tools.go

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ide.trustedProjects.TrustedProjects
import org.eclipse.lsp4j.Command
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.CodeLensParams
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.SymbolKind
import org.eclipse.lsp4j.TextDocumentIdentifier

internal data class GoRunnableSymbol(val name: String, val mode: GoTestMode?, val position: Position)
internal data class GoRunMarkersSnapshot(val view: GoCodeVision.View, val client: LspClient, val file: VirtualFile,
                                        val target: GoContextPackage, val symbols: List<GoRunnableSymbol>, val fingerprint: String?)

internal data class GoRunMarkersQuery(val snapshot: GoRunMarkersSnapshot? = null, val retryable: Boolean = false)

internal fun goRunningClient(project: Project): LspClient? = LspClientManager.getInstance(project)
    .getClients(GoLspIntegrationProvider::class.java).singleOrNull { it.state.toString().equals("Running", true) }

/** Top-level declaration anchors, independent of package metadata in gopls.
 * Flat SymbolInformation cannot supply the identifier selection range. */
internal fun goDocumentFunctions(client: LspClient, identifier: TextDocumentIdentifier, timeout: Int): List<DocumentSymbol>? =
    client.sendRequestSync(timeout) {
        it.textDocumentService.documentSymbol(DocumentSymbolParams(identifier))
    }?.let { symbols ->
        if (symbols.any { !it.isRight }) null else symbols.map { it.right }.filter { it.kind == SymbolKind.Function }
    }

/** gopls 0.25 emits a typed run_tests command for actual testing.T/B entry points.
 * Do not interpret a function as a test merely because its name starts with Test. */
internal fun goRunnableSymbols(client: LspClient, file: VirtualFile, tests: Boolean, timeout: Int = 500): List<GoRunnableSymbol>? {
    val identifier = client.getDocumentIdentifier(file)
    val symbols = goDocumentFunctions(client, identifier, timeout) ?: return null
    if (symbols.isEmpty()) return emptyList()
    if (!tests) return symbols.filter { it.name == "main" && it.detail == "func()" }
        .map { GoRunnableSymbol(it.name, null, it.selectionRange.start) }
    val candidates = symbols.filter { it.name.startsWith("Example") && it.detail == "func()" }
    val lenses = client.sendRequestSync(timeout) { it.textDocumentService.codeLens(CodeLensParams(identifier)) }
    if (lenses == null && candidates.isEmpty()) return null
    val entries = lenses.orEmpty().mapNotNull { lens ->
        val args = goTestLensSelection(lens.command ?: return@mapNotNull null, client, file) ?: return@mapNotNull null
        val name = args.names.singleOrNull() ?: return@mapNotNull null
        val mode = args.mode
        // Exclude the file-level benchmark command even when it contains one name.
        val symbol = symbols.singleOrNull { it.name == name && it.range.start == lens.range.start } ?: return@mapNotNull null
        GoRunnableSymbol(name, mode, symbol.selectionRange.start)
    }.distinct()
    if (candidates.isEmpty() ||
        client.initializeResult?.capabilities?.executeCommandProvider?.commands?.contains("gopls.packages") != true) return entries
    val params = org.eclipse.lsp4j.ExecuteCommandParams("gopls.packages",
        listOf<Any>(mapOf("Files" to listOf(identifier.uri), "Mode" to 1)))
    val response = try {
        client.sendRequestSync(timeout.coerceAtMost(750)) { it.workspaceService.executeCommand(params) }
    } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
    catch (e: java.util.concurrent.CancellationException) { throw e }
    catch (_: Exception) { null } ?: return entries
    val examples = goPackageExamples(response as? JsonElement ?: Gson().toJsonTree(response)) { goUriNamesFile(client, it, file) }
    return (entries + candidates.filter { (it.name to it.selectionRange.start.line) in examples }
        .map { GoRunnableSymbol(it.name, GoTestMode.TEST, it.selectionRange.start) }).distinct()
}

internal fun goQueryRunMarkers(editor: com.intellij.openapi.editor.Editor, view: GoCodeVision.View): GoRunMarkersQuery {
    val project = editor.project ?: return GoRunMarkersQuery()
    val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return GoRunMarkersQuery()
    val tests = file.name.endsWith("_test.go")
    val target = ReadAction.computeBlocking<GoContextPackage?, RuntimeException> { goContextTarget(project, file, tests, requireSource = true) } ?: return GoRunMarkersQuery()
    val client = goRunningClient(project) ?: return GoRunMarkersQuery()
    // Test CodeLens may need a cold package type-check; never treat an RPC
    // timeout as an authoritative empty set of runnable declarations.
    val symbols = goRunnableSymbols(client, file, tests, if (tests) 1500 else 500)
        ?: return GoRunMarkersQuery(retryable = true)
    val fingerprint = if (tests && symbols.any { it.mode == GoTestMode.TEST }) goRunSourceFingerprint(file) else null
    return GoRunMarkersQuery(GoRunMarkersSnapshot(view, client, file, target, symbols.take(512), fingerprint))
}

private fun goTestLensSelection(command: Command, client: LspClient, file: VirtualFile): GoTestLensSelection? {
    if (command.command != "gopls.run_tests") return null
    val args = command.arguments ?: return null
    if (args.size !in 1..2) return null
    val selection = goDecodeTestLens(args.map { it as? JsonElement ?: Gson().toJsonTree(it) }) ?: return null
    return selection.takeIf { goUriNamesFile(client, it.uri, file) }
}

/** If the platform also presents server test CodeLens, use the same execution
 * path as the gutter. Never launch gopls's independent test subprocess. */
internal fun goExecuteTestLens(project: Project, client: LspClient, file: VirtualFile, command: Command) {
    val app = ApplicationManager.getApplication()
    app.executeOnPooledThread {
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project) || !goSessionCurrent(project, client)) return@executeOnPooledThread
        val source = ReadAction.computeBlocking<GoTargetSource?, RuntimeException> {
            if (!file.isValid) null else GoTargetSource(file, file.url, file.modificationStamp,
                FileDocumentManager.getInstance().getCachedDocument(file)?.modificationStamp)
        } ?: return@executeOnPooledThread
        val selection = runCatching { goTestLensSelection(command, client, file) }.getOrNull() ?: return@executeOnPooledThread
        val target = ReadAction.computeBlocking<GoContextPackage?, RuntimeException> { goContextTarget(project, file, true, requireSource = true) } ?: return@executeOnPooledThread
        val available = runCatching { goRunnableSymbols(client, file, true) }.getOrNull() ?: return@executeOnPooledThread
        if (!selection.names.all { name -> available.any { it.name == name && it.mode == selection.mode } }) return@executeOnPooledThread
        app.invokeLater {
            if (!project.isDisposed && source.current() && goSessionCurrent(project, client) &&
                goContextTarget(project, file, true, requireSource = true) == target)
                goRunContextPackage(project, target, true, selection.mode, selection.names)
        }
    }
}
