package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import org.eclipse.lsp4j.CallHierarchyIncomingCallsParams
import org.eclipse.lsp4j.CallHierarchyItem
import org.eclipse.lsp4j.CallHierarchyOutgoingCall
import org.eclipse.lsp4j.CallHierarchyOutgoingCallsParams
import org.eclipse.lsp4j.CallHierarchyPrepareParams
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TypeHierarchyPrepareParams
import org.eclipse.lsp4j.TypeHierarchySubtypesParams
import org.eclipse.lsp4j.TypeHierarchySupertypesParams

/** Worker-side oracle for the native hierarchy views. Never feed these rows to the IDE. */
internal class GoAcceptanceHierarchy(
    private val client: LspClient,
    private val main: Source,
    private val api: Source,
    private val revision: GoVisionRevision
) {
    class Source(val name: String, val file: VirtualFile, private val text: String) {
        private val lines = text.lines()
        private val starts = lines.runningFold(0) { start, line -> start + line.length + 1 }

        fun position(offset: Int): Position {
            require(offset in text.indices)
            val line = starts.indexOfLast { it <= offset }
            return Position(line, offset - starts[line])
        }

        fun offset(range: Range, symbol: String): Int {
            fun resolve(p: Position) = requireNotNull(goUtf16Offset(p.line, p.character, lines.size,
                { starts[it] }, { starts[it] + lines[it].length }))
            val start = resolve(range.start)
            check(text.substring(start, resolve(range.end)) == symbol) { "Incorrect hierarchy range for $symbol in $name" }
            return start
        }
    }

    private val epoch = revision.value
    private fun checkCurrent() = check(revision.value == epoch && goSessionCurrent(client.project, client))

    private fun target(name: String, uri: String, range: Range): Map<String, Any> {
        val source = listOf(main, api).single { goUriNamesFile(client, uri, it.file) }
        return mapOf("name" to name, "file" to source.name, "offset" to source.offset(range, name))
    }

    fun calls(offset: Int, revised: Boolean): Map<String, Any> {
        checkCurrent()
        val params = CallHierarchyPrepareParams().apply {
            textDocument = client.getDocumentIdentifier(main.file)
            position = main.position(offset)
        }
        val root = requireNotNull(client.sendRequestSync(5000) {
            it.textDocumentService.prepareCallHierarchy(params)
        }).single()

        fun outgoing(parent: CallHierarchyItem) = requireNotNull(client.sendRequestSync(5000) {
            normalizeGoListResponse(it.textDocumentService.callHierarchyOutgoingCalls(
                CallHierarchyOutgoingCallsParams().apply { item = parent }))
        }).sortedBy { it.to.name }

        fun edges(calls: List<CallHierarchyOutgoingCall>) = calls.map {
            target(it.to.name, it.to.uri, it.to.selectionRange) + ("site" to main.offset(it.fromRanges.single(), it.to.name))
        }

        val declaration = target(root.name, root.uri, root.selectionRange)
        val branches = outgoing(root)
        val callees = edges(branches)
        if (revised) {
            checkCurrent()
            return mapOf("preparedAgain" to declaration, "revised" to callees)
        }
        val callers = requireNotNull(client.sendRequestSync(5000) {
            it.textDocumentService.callHierarchyIncomingCalls(CallHierarchyIncomingCallsParams().apply { item = root })
        }).map {
            target(it.from.name, it.from.uri, it.from.selectionRange) + ("site" to main.offset(it.fromRanges.single(), root.name))
        }
        val children = outgoing(branches.single().to)
        val expanded = edges(children)
        // Follow just the leaf. The self-edge is evidence, never a recursive walk.
        val leaf = edges(outgoing(children.single { it.to.name == "B62Leaf" }.to))
        checkCurrent()
        return mapOf("root" to declaration, "callers" to callers, "callees" to callees, "expanded" to expanded, "leaf" to leaf)
    }

    fun types(worker: Int, contract: Int): Map<String, Any> {
        checkCurrent()
        fun prepare(source: Source, offset: Int) = requireNotNull(client.sendRequestSync(5000) {
            it.textDocumentService.prepareTypeHierarchy(TypeHierarchyPrepareParams().apply {
                textDocument = client.getDocumentIdentifier(source.file)
                position = source.position(offset)
            })
        }).single()
        val iface = prepare(api, contract)
        val sub = requireNotNull(client.sendRequestSync(5000) {
            it.textDocumentService.typeHierarchySubtypes(TypeHierarchySubtypesParams().apply { item = iface })
        })
        val impl = prepare(main, worker)
        val sup = requireNotNull(client.sendRequestSync(5000) {
            it.textDocumentService.typeHierarchySupertypes(TypeHierarchySupertypesParams().apply { item = impl })
        })
        checkCurrent()
        return mapOf("contract" to target(iface.name, iface.uri, iface.selectionRange),
            "subtypes" to sub.map { target(it.name, it.uri, it.selectionRange) },
            "worker" to target(impl.name, impl.uri, impl.selectionRange),
            "supertypes" to sup.map { target(it.name, it.uri, it.selectionRange) })
    }
}
