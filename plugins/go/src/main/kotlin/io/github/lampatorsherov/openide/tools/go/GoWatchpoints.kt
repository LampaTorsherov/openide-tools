package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.xdebugger.XDebuggerManager
import javax.swing.JComboBox

/** Data IDs belong to a live Delve process. Keep them out of breakpoint XML. */
class GoWatchpointsAction : com.intellij.openapi.project.DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    private fun frame(project: Project): GoDebugFrame? {
        val session = XDebuggerManager.getInstance(project).currentSession ?: return null
        if (!session.isSuspended || session.areBreakpointsMuted()) return null
        return (session.currentStackFrame as? GoDebugFrame)?.takeIf { it.context.owner.canWatch }
    }
    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && TrustedProjects.isProjectTrusted(project) && frame(project) != null
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!TrustedProjects.isProjectTrusted(project)) return
        val frame = frame(project) ?: return
        val owner = frame.context.owner
        val points = owner.watchpoints
        val dialog = GoWatchDialog(project, points)
        if (!dialog.showAndGet()) return
        owner.updateWatches(frame, points, dialog.retained(), dialog.expression, dialog.access)
    }
}

private class GoWatchDialog(project: Project, points: List<GoWatchpoint>) : DialogWrapper(project) {
    private val input = JBTextField(32)
    private val mode = JComboBox(arrayOf("Write", "Read or write", "Read"))
    private val rows = points.associateWith { JBCheckBox(it.expression + " (" + it.access + ")", true) }
    val expression get() = input.text.trim()
    val access get() = listOf("write", "readWrite", "read")[mode.selectedIndex]
    fun retained() = rows.filterValues { it.isSelected }.keys.toList()

    init {
        title = "Go Data Breakpoints"
        setOKButtonText("Apply")
        init()
    }
    override fun getPreferredFocusedComponent() = input
    override fun createCenterPanel() = GoForm().apply {
        if (rows.isNotEmpty()) {
            heading("Active in this session · uncheck to remove")
            rows.values.forEach { full(it) }
        }
        heading("Add in selected frame")
        field("Expression", input, "An addressable Go value, e.g. counter or item.Count. Hardware limits apply.")
        field("Access", mode, "Read-only access depends on the target architecture.")
        finish()
    }
    override fun doValidate(): ValidationInfo? = when {
        expression.isEmpty() && retained().size == rows.size -> ValidationInfo("Enter an expression or uncheck a breakpoint", input)
        else -> null
    }
}
