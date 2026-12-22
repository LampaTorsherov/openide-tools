package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.ui.ConsoleView
import com.intellij.ide.trustedProjects.TrustedProjectsListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.xdebugger.*
import com.intellij.xdebugger.breakpoints.*
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import com.intellij.xdebugger.frame.XSuspendContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean

internal object GoDebugEditors : XDebuggerEditorsProvider() {
    override fun getFileType() = PlainTextFileType.INSTANCE
    override fun createDocument(project: Project, expression: XExpression, sourcePosition: XSourcePosition?,
                                mode: EvaluationMode, purpose: String?) = EditorFactory.getInstance().createDocument(expression.expression)
}

class GoLineBreakpointType : XLineBreakpointType<XBreakpointProperties<*>>("openide.go.line", "Go Line Breakpoints") {
    override fun canPutAt(file: VirtualFile, line: Int, project: Project) = line >= 0 && isGoTextMateSource(file) && isLocalProject(project)
    override fun createBreakpointProperties(file: VirtualFile, line: Int): XBreakpointProperties<*>? = null
    override fun getEditorsProvider(breakpoint: XLineBreakpoint<XBreakpointProperties<*>>, project: Project): XDebuggerEditorsProvider = GoDebugEditors
}

private typealias GoBreakpoint = XLineBreakpoint<XBreakpointProperties<*>>
private data class GoLine(val breakpoint: GoBreakpoint?, val path: String, val line: Int,
                          val condition: String = "", val log: String = "")

/** The session owns one event loop. XDebugger callbacks only enqueue work. Neither
 * a suspended program nor an idle process requires a polling task. */
internal class GoDebugProcess(session: XDebugSession, state: GoDebugState) : XDebugProcess(session) {
    val direct = state.direct
    private val project = session.project
    private val options = GoDebugOptions.read(GoSettings::get).let {
        if (direct == null) it else it.copy(stopOnEntry = direct.stopOnEntry)
    }
    val stackDepth get() = options.stackDepth
    val stdin = if (direct == null || direct.mode == GoDebugMode.BINARY) GoProcessInput() else null
    private var lifecycle: com.intellij.util.messages.MessageBusConnection? = null
    private val handler = GoNativeExecution(project, this) { check -> checkNotNull(state.config).preparePlan(checkCanceled = check) }
        .also { ProcessTerminatedListener.attach(it) }
    private val commands = LinkedBlockingDeque<() -> Unit>(1024)
    private val canceled = AtomicBoolean()
    private val lines = mutableMapOf<GoBreakpoint, GoLine>()
    private val dirty = mutableSetOf<String>()
    private val syncQueued = AtomicBoolean()
    private var temporary: GoLine? = null
    private var executable = ""
    private var exitCode = 1
    private var finished = false
    @Volatile private var capabilities = JsonObject()
    @Volatile private var paused: GoDebugContext? = null
    private val dap = GoDap(::event)

    private val advanced = GoAdvancedBreakpoints(session, ::changed) { output("$it\n", true) }
    val isCore = direct?.mode == GoDebugMode.CORE
    override fun checkCanPerformCommands() = !isCore
    override fun checkCanInitBreakpoints() = !isCore
    val canReadMemory get() = capabilities.supports("supportsReadMemoryRequest")
    val canDisassemble get() = capabilities.supports("supportsDisassembleRequest")
    val canAssign get() = !isCore && capabilities.supports("supportsSetVariable")
    val canWatch get() = !isCore && capabilities.supports("supportsDataBreakpoints")
    private var watchesMuted = false
    @Volatile var watchpoints: List<GoWatchpoint> = emptyList()
        private set

    fun updateWatches(frame: GoDebugFrame, original: List<GoWatchpoint>, retained: List<GoWatchpoint>,
                      expression: String, access: String) {
        enqueue {
            if (frame.context !== paused || original !== watchpoints || session.areBreakpointsMuted() || !canWatch) {
                output("The debugger state changed. Reopen Go Data Breakpoints.\n", true)
                return@enqueue
            }
            try {
                val point = if (expression.isEmpty()) null else dap.watchpoint(frame.id, expression, access)
                if (expression.isNotEmpty() && point == null) {
                    output("Delve cannot watch that expression or access mode.\n", true)
                    return@enqueue
                }
                if (point != null && retained.any { it.dataId == point.dataId }) {
                    output("A data breakpoint already exists for that value.\n", true)
                    return@enqueue
                }
                // Delve keys a watchpoint by dataId, so changing access needs an explicit removal.
                if (point != null && original.any { it.dataId == point.dataId }) {
                    watchpoints = dap.installWatchpoints(retained)
                }
                val requested = retained + listOfNotNull(point)
                watchpoints = dap.installWatchpoints(requested)
                watchesMuted = false
                if (watchpoints.size != requested.size)
                    output("Delve could not arm every data breakpoint. Check addressability, access mode and hardware slots.\n", true)
                output("Active Go data breakpoints: ${watchpoints.size}\n")
            } catch (_: GoDapRejected) {
                output("Delve rejected the data breakpoint request. Check the expression and selected frame.\n", true)
            }
        }
    }

    override fun sessionInitialized() {
        session.addSessionListener(object : XDebugSessionListener {
            override fun breakpointsMuted(muted: Boolean) {
                if (paused == null && watchpoints.isNotEmpty())
                    output("Delve will apply data breakpoint changes at the next suspension.\n")
            }
            override fun beforeSessionResume() {
                val frame = session.currentStackFrame as? GoDebugFrame ?: return
                paused?.selectedThread = frame.thread
            }
        })
    }

    override fun doGetProcessHandler() = handler
    override fun createConsole() = (super.createConsole() as ConsoleView).apply {
        addMessageFilter(handler.consoleFilter)
        attachToProcess(handler)
    }
    override fun getEditorsProvider(): XDebuggerEditorsProvider = GoDebugEditors
    override fun getEvaluator() = session.currentStackFrame?.evaluator
    override fun stop() { if (!handler.isProcessTerminated && !handler.isProcessTerminating) handler.destroyProcess() }
    fun startLifecycle() {
        val connection = ApplicationManager.getApplication().messageBus.connect()
        lifecycle = connection
        connection.subscribe(TrustedProjectsListener.TOPIC, object : TrustedProjectsListener {
            override fun onProjectUntrusted(project: Project) {
                if (project === this@GoDebugProcess.project) stop()
            }
        })
        connection.subscribe(ProjectManager.TOPIC, object : ProjectManagerListener {
            override fun projectClosing(project: Project) {
                if (project === this@GoDebugProcess.project) stop()
            }
        })
    }

    fun endLifecycle() {
        stdin?.abort()
        lifecycle?.disconnect()
        lifecycle = null
    }

    fun cancel() {
        if (!canceled.compareAndSet(false, true)) return
        stdin?.abort()
        dap.cancel()
        commands.clear()
        commands.offerFirst { }
    }

    private fun enqueue(action: () -> Unit) {
        if (!canceled.get() && !commands.offer(action)) {
            output("Go Debug request limit exceeded.\n", true)
            cancel()
        }
    }

    private fun output(text: String, error: Boolean = false) {
        handler.notifyTextAvailable(text, if (error) ProcessOutputTypes.STDERR else ProcessOutputTypes.STDOUT)
    }

    fun resolve(selection: String, environment: Map<String, String>, allowed: () -> Boolean) {
        val path = GoToolchain.resolve("dlv", selection, environment)
        val checked = validateGoDelve(path ?: selection.ifBlank { null }, environment) {
            if (!allowed()) throw java.util.concurrent.CancellationException()
        }
        require(checked.availability == GoDelveAvailability.AVAILABLE) {
            "Delve unavailable (${checked.availability.name.lowercase()}). Check Settings → Go or the Debugger / Delve override."
        }
        executable = checkNotNull(checked.executable).toString()
    }

    fun runBinary(binary: Path, cwd: Path, args: List<String>, env: Map<String, String>, allowed: () -> Boolean) =
        runSession(cwd, env, false, goDapLaunch(binary, cwd, args), allowed)

    fun runDirect(allowed: () -> Boolean): Int {
        val target = checkNotNull(direct)
        val env = GoToolchain.parentEnvironment()
        if (target.mode != GoDebugMode.REMOTE) resolve(GoSettings.delveSelection(project), env, allowed)
        if (target.mode == GoDebugMode.BINARY) {
            val binary = Path.of(target.target)
            val cwd = Path.of(target.cwd)
            require(goRunnableArtifact(binary) && Files.isDirectory(cwd)) { "Check the executable and working directory" }
            return runBinary(binary, cwd, goParseRunArguments(target.arguments), env, allowed)
        }
        if (isCore) {
            val launch = goCoreLaunch(Path.of(target.target), Path.of(target.coreFile))
            return runSession(Path.of(checkNotNull(project.basePath)), env, false, launch, allowed)
        }
        val pid = if (target.mode == GoDebugMode.PID) target.target.toInt() else null
        if (pid != null && target.processStart != null) {
            val current = ProcessHandle.of(pid.toLong()).orElse(null)
            require(current?.info()?.startInstant()?.orElse(null) == target.processStart) {
                "The chosen process exited or its PID was reused. Choose the process again."
            }
        }
        val args = goAttachArgs(pid)
        return runSession(Path.of(checkNotNull(project.basePath)), env, true, args, allowed)
    }

    private fun runSession(cwd: Path, env: Map<String, String>, attach: Boolean, args: JsonObject, allowed: () -> Boolean): Int {
        if (!allowed()) return 1
        val target = direct
        if (target != null) args.addSourceMappings(target.mappings)
        val remote = target?.mode == GoDebugMode.REMOTE
        var connected = false
        try {
            if (!allowed()) return 1
            if (remote) dap.connect(checkNotNull(target).target.toInt()) else dap.local(executable, cwd, env, stdin)
            connected = true
            if (!allowed()) return 1
            capabilities = dap.initialize(attach, args, options)
            if (attach && allowed()) output(if (remote)
                "Attached to headless Delve. Stop disconnects. A multi-client target keeps its current state.\n"
                else "Attached to local process. Stop detaches without terminating the process.\n")
            if (!allowed()) return 1
            if (!isCore) {
                advanced.sync(dap, capabilities, true)
                syncBreakpoints()
            }
            if (!allowed()) return 1
            dap.request("configurationDone")
            while (!finished && allowed() && !canceled.get()) {
                val command = commands.take()
                if (allowed()) command()
            }
            return exitCode
        } catch (e: GoDapRejected) {
            if (allowed()) output("${e.message}. " + when {
                remote -> "Check that the forwarded server already has a debug target.\n"
                attach -> "Check the PID, process ownership and debugger permissions.\n"
                isCore -> "Check the core format and matching executable.\n"
                else -> "Check the executable, debug symbols and debugger permissions.\n"
            }, true)
        } catch (_: Exception) {
            if (allowed() && !canceled.get()) output(when {
                remote && !connected -> "Cannot reach headless Delve. Check the local tunnel and port.\n"
                remote -> "Headless Delve connection failed. Check the server and target state before reconnecting.\n"
                !connected -> "Delve could not start its local DAP server. Check the executable and permissions.\n"
                else -> "Delve session interrupted. Check the adapter, debug symbols and target.\n"
            }, true)
        } finally {
            stdin?.abort()
            canceled.set(true)
            paused = null
            watchpoints = emptyList()
            commands.clear()
            val confirmed = runCatching { dap.disconnect(!attach && !isCore) }.getOrDefault(false)
            if (attach && connected && !finished && !confirmed)
                output("Detach was not confirmed. Check the target state.\n", true)
        }
        return 1
    }

    private fun event(name: String, body: JsonObject) {
        when (name) {
            "output" -> if (body.text("category") in setOf("stdout", "stderr", "console"))
                output(body.text("output"), body.text("category") == "stderr")
            "stopped" -> enqueue { stopped(body) }
            "exited" -> enqueue { exitCode = body.get("exitCode").asInt }
            "terminated" -> enqueue { finished = true }
            "disconnected" -> enqueue { error("Delve connection closed") }
        }
    }

    private val lineHandler = object : XBreakpointHandler<GoBreakpoint>(GoLineBreakpointType::class.java) {
        override fun registerBreakpoint(breakpoint: GoBreakpoint) {
            if (VirtualFileManager.extractProtocol(breakpoint.fileUrl) != "file") return
            val path = VfsUtilCore.urlToPath(breakpoint.fileUrl)
            val expression = breakpoint.logExpressionObject?.expression.orEmpty()
            val log = if (breakpoint.suspendPolicy != SuspendPolicy.NONE) "" else
                expression.takeIf { it.isNotBlank() }?.let { "{$it}" } ?: "Go breakpoint at line ${breakpoint.line + 1}"
            val line = GoLine(breakpoint, path, breakpoint.line + 1, breakpoint.conditionExpression?.expression.orEmpty(), log)
            synchronized(lines) {
                lines.put(breakpoint, line)?.let { dirty.add(it.path) }
                dirty.add(path)
            }
            changed()
        }
        override fun unregisterBreakpoint(breakpoint: GoBreakpoint, temporary: Boolean) {
            synchronized(lines) { lines.remove(breakpoint)?.let { dirty.add(it.path) } }
            changed()
        }
    }
    override fun getBreakpointHandlers(): Array<XBreakpointHandler<*>> =
        if (isCore) emptyArray() else arrayOf(lineHandler, *advanced.handlers)
    private fun changed() {
        if (isCore) return
        if (syncQueued.compareAndSet(false, true)) enqueue {
            syncQueued.set(false)
            advanced.sync(dap, capabilities, paused != null)
            syncBreakpoints()
        }
    }

    private fun syncBreakpoints(): Boolean {
        var cursorBound = true
        val batches = synchronized(lines) {
            dirty.associateWith { path -> lines.values.filter { it.path == path } }.also { dirty.clear() }
        }
        for ((path, batch) in batches) {
            if (canceled.get()) return false
            val requested = batch.filter { line ->
                val supported = (line.condition.isBlank() || capabilities.get("supportsConditionalBreakpoints")?.asBoolean == true) &&
                    (line.log.isBlank() || capabilities.get("supportsLogPoints")?.asBoolean == true)
                if (!supported) session.setBreakpointInvalid(checkNotNull(line.breakpoint), "This Delve version does not support the requested condition or logpoint")
                supported
            }.toMutableList()
            temporary?.takeIf { it.path == path }?.let { cursor ->
                requested.removeAll { it.line == cursor.line }
                requested.add(cursor)
            }
            val specs = requested.map { line ->
                dapObject("line" to line.line).apply {
                    if (line.condition.isNotBlank()) addProperty("condition", line.condition)
                    if (line.log.isNotBlank()) addProperty("logMessage", line.log)
                }
            }
            val actual = dap.request("setBreakpoints", dapObject("source" to mapOf("path" to path), "breakpoints" to specs)).items("breakpoints")
            requested.forEachIndexed { index, line ->
                val verified = actual.getOrNull(index)?.get("verified")?.asBoolean == true
                val bp = line.breakpoint
                if (bp == null) cursorBound = verified
                else if (synchronized(lines) { lines[bp] == line }) {
                    if (verified) session.setBreakpointVerified(bp)
                    else session.setBreakpointInvalid(bp, "Delve could not bind this Go breakpoint")
                }
            }
        }
        return cursorBound
    }

    private fun clearCursor() {
        val cursor = temporary ?: return
        temporary = null
        synchronized(lines) { dirty.add(cursor.path) }
        syncBreakpoints()
    }

    private fun stopped(body: JsonObject) {
        val cursor = temporary
        val advancedHit = if (isCore) null else advanced.hit(body)
        if (!isCore) advanced.sync(dap, capabilities, true)
        if (body.text("reason") == "data breakpoint") output("Delve stopped on a data breakpoint.\n")
        clearCursor()
        if (body.text("reason") == "exception") output("Delve stopped on an exception: ${body.text("description")}\n", true)
        val threads = dap.request("threads").items("threads")
        val reported = body.number("threadId")
        val id = if (isCore || body.text("reason") == "entry" || reported <= 0)
            goSelectedThread(threads, reported) else reported
        val context = GoDebugContext(this, id, threads, dap)
        if (canceled.get()) return
        paused = context
        val pos = context.activeExecutionStack.topFrame?.sourcePosition
        val hit = if (body.text("reason") != "breakpoint" || pos == null) advancedHit else synchronized(lines) {
            lines.values.firstOrNull { it.path == pos.file.path && it.line == pos.line + 1 }?.breakpoint
        }
        if (hit == null || cursor != null && cursor.path == pos?.file?.path && cursor.line == pos.line + 1)
            session.positionReached(context)
        else {
            val log = hit.logExpressionObject?.expression?.takeIf { it.isNotBlank() }?.let { expression ->
                runCatching { context.activeExecutionStack.topFrame?.evaluate(dap, expression)?.text("result") }.getOrNull()
            }
            if (!session.breakpointReached(hit, log, context)) resume(context)
        }
    }

    fun inspect(context: GoDebugContext, failure: (String) -> Unit, query: (GoDap) -> Unit) {
        enqueue {
            if (context !== paused || canceled.get()) failure("Execution has resumed")
            else try { query(dap) }
            catch (_: GoDapRejected) { failure("Delve could not resolve this value or frame") }
        }
    }

    private fun move(command: String, context: XSuspendContext?, position: XSourcePosition? = null) {
        if (isCore) return
        val selected = (context as? GoDebugContext)?.selectedThread
        enqueue {
            val current = paused ?: return@enqueue
            if (context != null && context !== current) return@enqueue
            if (position != null) {
                temporary = GoLine(null, position.file.path, position.line + 1)
                synchronized(lines) { dirty.add(position.file.path) }
                if (!syncBreakpoints()) {
                    clearCursor()
                    output("No executable Go code at the cursor.\n", true)
                    session.positionReached(current)
                    return@enqueue
                }
            }
            advanced.sync(dap, capabilities, true)
            val muted = session.areBreakpointsMuted()
            if (muted != watchesMuted && watchpoints.isNotEmpty()) {
                try {
                    val count = watchpoints.size
                    watchpoints = dap.installWatchpoints(watchpoints, muted)
                    watchesMuted = muted
                    if (watchpoints.size != count)
                        output("Some data breakpoints are no longer available in this scope.\n", true)
                } catch (_: GoDapRejected) {
                    output("Delve could not update data breakpoints. Execution remains suspended.\n", true)
                    clearCursor()
                    session.positionReached(current)
                    return@enqueue
                }
            }
            paused = null
            try { dap.request(command, dapObject("threadId" to (selected ?: current.thread))) }
            catch (_: GoDapRejected) {
                output("Delve rejected $command.\n", true)
                clearCursor()
                paused = current
                session.positionReached(current)
            }
        }
    }
    override fun resume(context: XSuspendContext?) = move("continue", context)
    override fun startStepOver(context: XSuspendContext?) = move("next", context)
    override fun startStepInto(context: XSuspendContext?) = move("stepIn", context)
    override fun startStepOut(context: XSuspendContext?) = move("stepOut", context)
    override fun runToPosition(position: XSourcePosition, context: XSuspendContext?) = move("continue", context, position)
    override fun startPausing() = enqueue {
        if (!isCore && paused == null) try { dap.request("pause", dapObject("threadId" to 0)) }
        catch (_: GoDapRejected) { output("Delve could not pause execution.\n", true) }
    }
}
