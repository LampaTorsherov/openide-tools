package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBTextField
import com.intellij.xdebugger.XDebugSession
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.*
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import java.util.EnumSet
import javax.swing.JComponent

class GoTargetProperties : XBreakpointProperties<GoTargetProperties>() {
    var target: String = ""
    override fun getState() = this
    override fun loadState(state: GoTargetProperties) { target = state.target }
}

private typealias TargetPoint = XBreakpoint<GoTargetProperties>

// Breakpoints dialog visibility can be queried on EDT. Use the existing model, never a filesystem or index lookup.
private fun goBreakpointProject(project: Project): Boolean {
    if (project.isDefault || project.isDisposed) return false
    return project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot?.contexts?.isNotEmpty() == true ||
        com.intellij.openapi.module.ModuleManager.getInstance(project).modules.any {
            com.intellij.openapi.module.ModuleType.get(it).id == GO_MODULE
        } || XDebuggerManager.getInstance(project).debugSessions.any { it.debugProcess is GoDebugProcess }
}

abstract class GoTargetBreakpointType(id: String, title: String, private val instruction: Boolean) :
    XBreakpointType<XBreakpoint<GoTargetProperties>, GoTargetProperties>(id, title) {
    override fun createProperties() = GoTargetProperties()
    override fun getDisplayText(breakpoint: TargetPoint) = breakpoint.properties?.target.orEmpty()
    override fun isAddBreakpointButtonVisible() = true
    override fun shouldShowInBreakpointsDialog(project: Project) = goBreakpointProject(project)
    override fun getEditorsProvider(breakpoint: TargetPoint, project: Project): XDebuggerEditorsProvider = GoDebugEditors
    override fun addBreakpoint(project: Project, parentComponent: JComponent): TargetPoint? {
        val manager = XDebuggerManager.getInstance(project).breakpointManager
        val input = JBTextField(34)
        fun target() = if (instruction) goInstructionAddress(input.text) else input.text.trim().takeIf { it.isNotBlank() }
        val dialog = object : DialogWrapper(project) {
            init {
                title = if (instruction) "Add Go Instruction Breakpoint" else "Add Go Function Breakpoint"
                setOKButtonText("Add")
                init()
            }
            override fun getPreferredFocusedComponent() = input
            override fun createCenterPanel() = GoForm().apply {
                if (instruction) field("Address", input, "Decimal or hex, e.g. 0x401000. Absolute addresses can change between runs.")
                else field("Function", input, "Use a Delve function name, e.g. main.main or main.worker.")
                finish()
            }
            override fun doValidate(): ValidationInfo? {
                val value = target() ?: return ValidationInfo(if (instruction) "Enter a positive address" else "Enter a function name", input)
                if (manager.getBreakpoints(this@GoTargetBreakpointType).any { it.properties?.target == value })
                    return ValidationInfo("Breakpoint already exists", input)
                return null
            }
        }
        if (!dialog.showAndGet()) return null
        val props = GoTargetProperties().apply { this.target = requireNotNull(target()) }
        return WriteAction.compute<TargetPoint, RuntimeException> { manager.addBreakpoint(this, props) }
    }
}

class GoFunctionBreakpointType : GoTargetBreakpointType("openide.go.function", "Go Function Breakpoints", false)
class GoInstructionBreakpointType : GoTargetBreakpointType("openide.go.instruction", "Go Instruction Breakpoints", true)

abstract class GoExceptionType(id: String, private val label: String) :
    XBreakpointType<XBreakpoint<GoTargetProperties>, GoTargetProperties>(id, label) {
    override fun createProperties() = GoTargetProperties()
    override fun getDisplayText(breakpoint: TargetPoint) = label
    override fun shouldShowInBreakpointsDialog(project: Project) = goBreakpointProject(project)
    override fun getVisibleStandardPanels(): EnumSet<StandardPanels> = EnumSet.noneOf(StandardPanels::class.java)
    override fun createDefaultBreakpoint(creator: XBreakpointCreator<GoTargetProperties>): TargetPoint =
        creator.createBreakpoint(createProperties()).apply { isEnabled = true }
}

class GoPanicBreakpointType : GoExceptionType("openide.go.panic", "Go Unrecovered Panic")
class GoThrowBreakpointType : GoExceptionType("openide.go.throw", "Go Runtime Fatal Throw")

/** Handler callbacks can overlap. Only the DAP worker owns the wire state and hit IDs. */
internal class GoAdvancedBreakpoints(private val session: XDebugSession, private val changed: () -> Unit,
                                     private val warn: (String) -> Unit) {
    private enum class Kind { FUNCTION, INSTRUCTION, EXCEPTION }
    private data class Spec(val kind: Kind, val target: String, val condition: String)
    private val active = mutableMapOf<TargetPoint, Spec>()
    private val dirty = mutableSetOf(Kind.EXCEPTION)
    private val bound = mutableMapOf<Kind, Map<Int, TargetPoint>>()
    private fun handler(type: Class<out XBreakpointType<TargetPoint, *>>, kind: Kind, filter: String = "") =
        object : XBreakpointHandler<TargetPoint>(type) {
            override fun registerBreakpoint(breakpoint: TargetPoint) {
                val target = filter.ifEmpty { breakpoint.properties?.target.orEmpty() }
                val spec = Spec(kind, target, breakpoint.conditionExpression?.expression.orEmpty())
                synchronized(active) {
                    active[breakpoint] = spec
                    dirty.add(kind)
                }
                changed()
            }
            override fun unregisterBreakpoint(breakpoint: TargetPoint, temporary: Boolean) {
                synchronized(active) {
                    active.remove(breakpoint)
                    dirty.add(kind)
                }
                changed()
            }
        }

    val handlers = arrayOf<XBreakpointHandler<*>>(
        handler(GoFunctionBreakpointType::class.java, Kind.FUNCTION),
        handler(GoInstructionBreakpointType::class.java, Kind.INSTRUCTION),
        handler(GoPanicBreakpointType::class.java, Kind.EXCEPTION, GO_PANIC),
        handler(GoThrowBreakpointType::class.java, Kind.EXCEPTION, GO_THROW)
    )

    fun hit(body: JsonObject): XBreakpoint<*>? {
        val kind = when (body.text("reason")) {
            "function breakpoint" -> Kind.FUNCTION
            "instruction breakpoint" -> Kind.INSTRUCTION
            "exception" -> {
                val filter = when (body.text("description")) {
                    "panic" -> GO_PANIC
                    "fatal error" -> GO_THROW
                    else -> return null
                }
                return synchronized(active) { active.entries.find { it.value.kind == Kind.EXCEPTION && it.value.target == filter }?.key }
            }
            else -> return null
        }
        val ids = body.getAsJsonArray("hitBreakpointIds") ?: return null
        return ids.firstNotNullOfOrNull { bound[kind]?.get(it.asInt) }?.takeIf { synchronized(active) { it in active } }
    }

    private fun present(bp: TargetPoint, error: String?) {
        session.updateBreakpointPresentation(bp, if (error == null) null else AllIcons.Debugger.Db_invalid_breakpoint, error)
    }

    fun sync(dap: GoDap, caps: JsonObject, stopped: Boolean) {
        // Delve accepts setExceptionBreakpoints only before configurationDone or at a stop.
        val updates = synchronized(active) {
            val kinds = dirty.filter { stopped || it != Kind.EXCEPTION }
            dirty.removeAll(kinds.toSet())
            kinds.associateWith { k -> active.filterValues { it.kind == k } }
        }
        for ((kind, entries) in updates) {
            try {
                if (kind == Kind.EXCEPTION) {
                    val advertised = caps.items("exceptionBreakpointFilters").map { it.text("filter") }
                    val filters = goExceptionFilters(caps, entries.values.map { it.target }.toSet())
                    if (GO_THROW in advertised || GO_PANIC in advertised)
                        dap.request("setExceptionBreakpoints", dapObject("filters" to filters))
                    entries.forEach { (bp, spec) ->
                        present(bp, if (spec.target in advertised) null else "This exception filter is unavailable")
                    }
                    continue
                }
                val instruction = kind == Kind.INSTRUCTION
                val suffix = if (instruction) "InstructionBreakpoints" else "FunctionBreakpoints"
                val supported = caps.supports("supports$suffix")
                val valid = entries.filter { (bp, spec) ->
                    val error = when {
                        !supported -> "Unsupported by this Delve adapter"
                        spec.target.isBlank() || instruction && goInstructionAddress(spec.target) == null -> "Invalid breakpoint target"
                        spec.condition.isNotBlank() && !caps.supports("supportsConditionalBreakpoints") -> "Conditions are unavailable"
                        else -> null
                    }
                    if (error != null) present(bp, error)
                    error == null
                }
                if (!supported) continue
                val specs = valid.values.map { goCodeSpec(instruction, it.target, it.condition) }
                val result = dap.request("set$suffix", dapObject("breakpoints" to specs)).items("breakpoints")
                val ids = mutableMapOf<Int, TargetPoint>()
                valid.keys.forEachIndexed { index, bp ->
                    val actual = result.getOrNull(index)
                    if (actual != null && actual.supports("verified")) {
                        actual.get("id")?.asInt?.let { ids[it] = bp }
                        present(bp, null)
                    } else present(bp, "Delve could not bind this breakpoint")
                }
                bound[kind] = ids
            } catch (_: GoDapRejected) {
                entries.keys.forEach { present(it, "Delve rejected this breakpoint update") }
                warn("Delve rejected a breakpoint update. Check the target and debugger capabilities.")
            }
        }
    }
}
