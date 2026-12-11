package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import org.eclipse.lsp4j.DocumentSymbol
import org.eclipse.lsp4j.DocumentSymbolParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.SymbolKind

/** The server remains the authority. Never infer declarations from a regex
 * or from identical text elsewhere in the source. */
internal fun goFunctionSymbolAt(client: LspClient, file: VirtualFile, position: Position, timeout: Int): DocumentSymbol? {
    val symbols = client.sendRequestSync(timeout) {
        it.textDocumentService.documentSymbol(DocumentSymbolParams(client.getDocumentIdentifier(file)))
    } ?: return null
    fun find(symbol: DocumentSymbol): DocumentSymbol? {
        if (symbol.kind in setOf(SymbolKind.Function, SymbolKind.Method) && symbol.selectionRange.start == position) return symbol
        return symbol.children.orEmpty().firstNotNullOfOrNull(::find)
    }
    // Flat SymbolInformation has a declaration range, not a selection range;
    // it cannot safely prove that the cursor is on the identifier.
    return symbols.firstNotNullOfOrNull { if (it.isRight) find(it.right) else null }
}

/** builtin.go is documentation for the universe, not an ordinary importable
 * Go package. Only recognize it under the selected SDK's actual source root. */
internal fun isGoBuiltinSource(project: Project, file: VirtualFile): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (project.isDisposed || file.name != "builtin.go") return@compute false
    val sdk = ProjectRootManager.getInstance(project).projectSdk ?: return@compute false
    if (sdk.sdkType !is GoSdkType) return@compute false
    sdk.rootProvider.getFiles(OrderRootType.SOURCES).any { root -> root.findFileByRelativePath("builtin/builtin.go") == file }
}
