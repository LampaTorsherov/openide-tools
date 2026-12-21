package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.xdebugger.XDebugSessionListener
import com.intellij.xdebugger.XDebuggerManager
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.*
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.DefaultTableModel

class GoDisassemblyAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    private fun frame(project: Project): GoDebugFrame? {
        if (!TrustedProjects.isProjectTrusted(project)) return null
        val session = XDebuggerManager.getInstance(project).currentSession ?: return null
        if (!session.isSuspended) return null
        return (session.currentStackFrame as? GoDebugFrame)?.takeIf { it.pc != null && it.context.owner.canDisassemble }
    }
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let(::frame) != null
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val frame = frame(project) ?: return
        GoDisassemblyDialog(project, frame.context, requireNotNull(frame.pc)).show()
    }
}

private class GoDisassemblyDialog(project: Project, private val context: GoDebugContext, private val pc: String) :
    DialogWrapper(project) {
    private val address = JBTextField(pc, 18)
    private val go = JButton("Go")
    private val current = JButton("Current PC")
    private val previous = JButton("Previous")
    private val next = JButton("Next")
    private val status = JLabel(" ")
    private val model = object : DefaultTableModel(arrayOf("PC", "Address", "Bytes", "Instruction", "Source"), 0) {
        override fun isCellEditable(row: Int, column: Int) = false
    }
    private val table = JBTable(model).apply {
        setDefaultRenderer(Any::class.java, DefaultTableCellRenderer().apply { putClientProperty("html.disable", true) })
        listOf(38, 146, 165, 310, 145).forEachIndexed { index, width ->
            columnModel.getColumn(index).preferredWidth = JBUI.scale(width)
        }
        preferredScrollableViewportSize = JBUI.size(804, 380)
    }

    init {
        title = "Go Disassembly"
        setCancelButtonText("Close")
        init()
        context.owner.session.addSessionListener(object : XDebugSessionListener {
            private fun closeView() = SwingUtilities.invokeLater { if (!isDisposed) doCancelAction() }
            override fun sessionResumed() = closeView()
            override fun sessionStopped() = closeView()
        }, disposable)
        go.addActionListener {
            val target = goInstructionAddress(address.text)
            if (target == null) status.text = "Enter a positive decimal or hexadecimal instruction address."
            else load(target, 0)
        }
        address.addActionListener { go.doClick() }
        previous.addActionListener { load(model.getValueAt(0, 1).toString(), -GO_INSTRUCTION_PAGE) }
        next.addActionListener { load(model.getValueAt(model.rowCount - 1, 1).toString(), 1) }
        current.addActionListener { load(pc, -8) }
        load(pc, -8)
    }

    override fun createActions() = arrayOf(cancelAction)
    override fun createCenterPanel() = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
            add(JLabel("Address"))
            add(address)
            add(go)
            add(current)
            add(previous)
            add(next)
        }, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
        add(status, BorderLayout.SOUTH)
    }

    private fun controls(ready: Boolean) {
        address.isEnabled = ready
        go.isEnabled = ready
        current.isEnabled = ready
        previous.isEnabled = ready && model.rowCount > 0
        next.isEnabled = previous.isEnabled
    }

    private fun load(target: String, offset: Int) {
        controls(false)
        status.text = "Loading instructions…"
        fun display(rows: List<GoInstruction>, message: String) = SwingUtilities.invokeLater {
            if (isDisposed || context.owner.session.suspendContext !== context) return@invokeLater
            if (rows.isNotEmpty()) {
                model.rowCount = 0
                rows.forEach { row ->
                    model.addRow(arrayOf(if (row.address == pc) "→" else "", row.address, row.bytes, row.instruction, row.source))
                }
                address.text = target
                val index = rows.indexOfFirst { it.address == pc }.coerceAtLeast(0)
                table.setRowSelectionInterval(index, index)
                table.scrollRectToVisible(table.getCellRect(index, 0, true))
            }
            status.text = message
            controls(true)
        }
        context.owner.inspect(context, { display(emptyList(), it) }) { dap ->
            val rows = dap.disassemble(target, offset)
            display(rows, if (rows.isEmpty()) "No instructions at this location." else "Frame PC  $pc")
        }
    }
}
