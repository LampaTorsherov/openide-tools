package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.ThreeState
import com.intellij.ui.ColoredTextContainer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.frame.*

/** DAP frame ids and variable references are valid for one suspension only. */
internal class GoDebugContext(val owner: GoDebugProcess, val thread: Int, threads: List<JsonObject>, dap: GoDap) : XSuspendContext() {
    @Volatile var selectedThread = thread
    private val active = GoDebugStack(this, thread, threads.firstOrNull { it.number("id") == thread }?.text("name").orEmpty())
    private val stacks = listOf(active) + threads.filter { it.number("id") != thread }
        .map { GoDebugStack(this, it.number("id"), it.text("name")) }
    init {
        // Before the runtime creates goroutines Delve may advertise a dummy thread
        // and reject stackTrace. Keep the suspension usable for Resume and Stop.
        try { active.load(dap, 0) } catch (_: GoDapRejected) { active.unavailable = true }
    }
    override fun getActiveExecutionStack() = active
    override fun getExecutionStacks(): Array<XExecutionStack> = stacks.toTypedArray()
}

internal class GoDebugStack(private val context: GoDebugContext, private val thread: Int, name: String) :
    XExecutionStack("Goroutine $thread · $name") {
    private val frames = mutableListOf<GoDebugFrame>()
    @Volatile private var top: GoDebugFrame? = null
    private var complete = false
    var unavailable = false
    override fun getTopFrame() = top
    fun load(dap: GoDap, from: Int) {
        if (complete || from < frames.size) return
        val limit = context.owner.stackDepth
        val count = minOf(64, limit - frames.size)
        val page = dap.request("stackTrace", dapObject("threadId" to thread, "startFrame" to frames.size, "levels" to count))
        val data = page.items("stackFrames").take(count)
        frames += data.map { GoDebugFrame(context, thread, it) }
        top = frames.firstOrNull()
        val total = page.number("totalFrames")
        complete = data.isEmpty() || frames.size >= limit || if (total > 0) frames.size >= total else data.size < count
    }
    override fun computeStackFrames(firstFrameIndex: Int, container: XStackFrameContainer) {
        if (unavailable) {
            container.errorOccurred("No Go stack at this stop. Resume to a Go breakpoint or select another goroutine.")
            return
        }
        context.owner.inspect(context, container::errorOccurred) { dap ->
            var start = firstFrameIndex
            while (!container.isObsolete) {
                load(dap, start)
                container.addStackFrames(frames.drop(start), complete)
                if (complete) break
                start = frames.size
            }
        }
    }
}

internal class GoDebugFrame(val context: GoDebugContext, val thread: Int, frame: JsonObject) : XStackFrame() {
    val id = frame.number("id")
    val pc = goInstructionAddress(frame.text("instructionPointerReference"))
    private val name = frame.text("name")
    private val line = frame.number("line")
    private val path = frame.getAsJsonObject("source")?.text("path").orEmpty()
    private val position = if (line > 0 && goAbsoluteHostPath(path) != null)
        LocalFileSystem.getInstance().findFileByPath(path.replace('\\', '/'))?.let {
            XDebuggerUtil.getInstance().createPosition(it, line - 1)
        } else null
    override fun getSourcePosition() = position
    override fun customizePresentation(component: ColoredTextContainer) {
        component.append(name, SimpleTextAttributes.REGULAR_ATTRIBUTES)
        if (path.isNotBlank()) component.append("  ${path.substringAfterLast('/').substringAfterLast('\\')}:$line", SimpleTextAttributes.GRAY_ATTRIBUTES)
    }
    override fun computeChildren(node: XCompositeNode) {
        context.owner.inspect(context, node::setErrorMessage) { dap ->
            if (node.isObsolete) return@inspect
            val scopes = dap.request("scopes", dapObject("frameId" to id)).items("scopes")
            val children = XValueChildrenList()
            for (scope in scopes) {
                val label = scope.text("name")
                val locals = if (label == "Locals" || label.startsWith("Locals (")) this else null
                children.add(label, GoDebugValue(context, scope, locals = locals))
            }
            node.addChildren(children, true)
        }
    }
    fun inlineNames(): GoInlineNames? {
        val source = position ?: return null
        return ReadAction.computeBlocking<GoInlineNames?, RuntimeException> {
            val doc = FileDocumentManager.getInstance().getCachedDocument(source.file) ?: return@computeBlocking null
            if (source.line !in 0 until doc.lineCount || FileDocumentManager.getInstance().isDocumentUnsaved(doc))
                return@computeBlocking null
            val start = doc.getLineStartOffset(source.line)
            val end = doc.getLineEndOffset(source.line)
            if (end - start > 4096) return@computeBlocking null
            val state = goDocumentIndent(doc).stateAt(doc.charsSequence, start) ?: return@computeBlocking null
            GoInlineNames(this, doc, doc.modificationStamp, start, goInlineNames(doc.getText(TextRange(start, end)), state))
        }
    }
    fun evaluate(dap: GoDap, expression: String): JsonObject {
        if (context.owner.isCore && !goCoreExpression(expression)) throw GoDapRejected("evaluate")
        return dap.request("evaluate", dapObject("frameId" to id, "expression" to expression, "context" to "watch"))
    }
    override fun getEvaluator() = object : XDebuggerEvaluator() {
        override fun isCodeFragmentEvaluationSupported() = false
        override fun getExpressionRangeAtOffset(project: Project, document: Document, offset: Int, sideEffectsAllowed: Boolean): TextRange? {
            val source = position ?: return null
            if (project != context.owner.session.project || FileDocumentManager.getInstance().getFile(document) != source.file ||
                context.owner.session.currentStackFrame !== this@GoDebugFrame) return null
            val text = document.charsSequence
            val span = goDebugHover(text, offset) ?: return null
            if (GoIndent.isProtected(goDocumentIndent(document).stateAt(text, span.start), true)) return null
            return TextRange(span.start, span.end)
        }
        override fun evaluate(expression: String, callback: XEvaluationCallback, expressionPosition: XSourcePosition?) {
            context.owner.inspect(context, callback::errorOccurred) { dap ->
                callback.evaluated(GoDebugValue(context, this@GoDebugFrame.evaluate(dap, expression)))
            }
        }
    }
}

internal class GoInlineNames(val frame: GoDebugFrame, private val document: Document, private val stamp: Long,
                             private val start: Int, private val names: Map<String, Int>) {
    fun position(name: String): XSourcePosition? {
        val offset = names[name] ?: return null
        val session = frame.context.owner.session
        if (session.currentStackFrame !== frame || session.suspendContext !== frame.context || document.modificationStamp != stamp)
            return null
        val file = frame.sourcePosition?.file ?: return null
        return XDebuggerUtil.getInstance().createPositionByOffset(file, start + offset)
    }
}

internal class GoDebugValue(private val context: GoDebugContext, private val data: JsonObject, private val parent: Int = 0,
                            private val locals: GoDebugFrame? = null, private val inlineNames: GoInlineNames? = null) : XValue() {
    override fun computeInlineDebuggerData(callback: XInlineDebuggerDataCallback): ThreeState {
        val position = inlineNames?.position(data.text("name")) ?: return ThreeState.NO
        callback.computed(position)
        return ThreeState.YES
    }
    private val reference = data.number("variablesReference")
    private val memory = data.text("memoryReference").takeIf { it.isNotBlank() && context.owner.canReadMemory }
    private val indexed = data.number("indexedVariables")
    private var start = 0
    override fun computePresentation(node: XValueNode, place: XValuePlace) {
        node.setPresentation(null, data.text("type").ifBlank { null },
            data.text("value").ifEmpty { data.text("result") }, reference > 0 || memory != null)
    }
    override fun getModifier(): XValueModifier? {
        val name = data.text("name")
        if (parent <= 0 || !context.owner.canAssign || name.isEmpty() ||
            data.getAsJsonObject("presentationHint")?.getAsJsonArray("attributes")?.any { it.asString == "readOnly" } == true)
            return null
        return object : XValueModifier() {
            override fun getInitialValueEditorText() = data.text("value")
            override fun setValue(expression: com.intellij.xdebugger.XExpression, callback: XModificationCallback) {
                val value = expression.expression
                if (value.isBlank()) {
                    callback.errorOccurred("Enter a Go value")
                    return
                }
                context.owner.inspect(context, callback::errorOccurred) { dap ->
                    try {
                        dap.assign(parent, name, value)
                    } catch (_: GoDapRejected) {
                        callback.errorOccurred("Delve could not assign the value. Check the type and selected frame.")
                        return@inspect
                    }
                    // Delve echoes the input expression. Re-read scopes and watches instead of caching the echo.
                    callback.valueModified()
                    com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                        val session = context.owner.session
                        if (!session.project.isDisposed && session.suspendContext === context) session.rebuildViews()
                    }
                }
            }
        }
    }
    override fun getEvaluationExpression() = data.text("evaluateName").ifBlank { null }
    override fun computeChildren(node: XCompositeNode) {
        context.owner.inspect(context, node::setErrorMessage) { dap ->
            if (node.isObsolete) return@inspect
            val children = XValueChildrenList()
            if (start == 0 && memory != null) children.add("Memory", GoMemoryValue(context, memory))
            val editableParent = if (parent == 0 && data.text("name") == "Registers") 0 else reference
            fun fetch(filter: String) {
                val args = dapObject("variablesReference" to reference)
                if (filter.isNotEmpty()) args.addProperty("filter", filter)
                if (filter == "indexed") { args.addProperty("start", start); args.addProperty("count", minOf(100, indexed - start)) }
                val variables = dap.request("variables", args).items("variables")
                val names = locals?.inlineNames()
                for (value in variables) {
                    val name = value.text("name")
                    children.add(name, GoDebugValue(context, value, editableParent,
                        inlineNames = if (value.text("evaluateName") == name) names else null))
                }
                if (filter == "indexed") start += variables.size
            }
            if (indexed > 0) {
                if (start == 0 && data.number("namedVariables") > 0) fetch("named")
                val before = start
                fetch("indexed")
                if (start > before && start < indexed) {
                    node.addChildren(children, false)
                    node.tooManyChildren(indexed - start) { computeChildren(node) }
                    return@inspect
                }
            } else if (reference > 0) fetch("")
            node.addChildren(children, true)
        }
    }
}

private class GoMemoryValue(private val context: GoDebugContext, private val reference: String) : XValue() {
    override fun computePresentation(node: XValueNode, place: XValuePlace) =
        node.setPresentation(null, null, "Hex and ASCII · read-only", true)

    override fun computeChildren(node: XCompositeNode) = load(node, 0)
    private fun load(node: XCompositeNode, offset: Int) {
        context.owner.inspect(context, node::setErrorMessage) { dap ->
            if (node.isObsolete) return@inspect
            val page = dap.readMemory(reference, offset)
            if (node.isObsolete) return@inspect
            if (page.rows.isEmpty()) {
                node.setErrorMessage("No readable bytes at this offset")
                return@inspect
            }
            node.setAlreadySorted(true)
            val children = XValueChildrenList()
            for ((address, text) in page.rows) children.add(address, object : XValue() {
                override fun computePresentation(node: XValueNode, place: XValuePlace) =
                    node.setPresentation(null, null, text, false)
            })
            val more = page.more && offset <= Int.MAX_VALUE - GO_MEMORY_PAGE
            node.addChildren(children, !more)
            if (more) node.tooManyChildren(-1) { load(node, offset + GO_MEMORY_PAGE) }
        }
    }
}
