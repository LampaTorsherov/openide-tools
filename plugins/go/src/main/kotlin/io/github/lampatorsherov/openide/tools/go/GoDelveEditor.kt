package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBTextField
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** Shared optional tool editor. Detect/check is explicit, never saves intent and
 * never enables a debugger in a release with no Debug runner. */
internal class GoDelveEditor(private val project: Project?, private val inherited: () -> String) : JPanel(BorderLayout()) {
    private val selectionField = JBTextField(34).apply { emptyText.text = "Inherit / detect installed Delve"; accessibleContext.accessibleName = "Delve executable" }
    private val picker = executablePicker(selectionField, project)
    private val status = GoComment("Not checked · Debug integration pending.")
    fun disposeUi() = goDisposeBrowsePicker(picker)
    var selection: String
        get() = selectionField.text
        set(value) { selectionField.text = value; resetStatus() }
    private fun resetStatus() { status.text = "Not checked · Debug integration pending."; status.toolTipText = null }
    init {
        selectionField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = resetStatus()
            override fun removeUpdate(e: DocumentEvent) = resetStatus()
            override fun changedUpdate(e: DocumentEvent) = resetStatus()
        })
        add(GoForm().apply {
            field("Delve executable", picker, "Optional; empty inherits. Run does not require Delve.")
            full(GoActionPanel().apply {
                add(JButton("Check").apply { addActionListener { checkTool() } })
                add(JButton("Inherit").apply { addActionListener { selection = "" } })
                add(JButton("Help…").apply { addActionListener { installationHelp(this) } })
            })
            full(status); finish()
        }, BorderLayout.CENTER)
    }
    private fun checkTool() {
        if (project != null && !project.isDefault && (project.isDisposed || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))) {
            status.text = "Trust the project before checking local Delve."
            return
        }
        val initial = selection
        val requested = initial.ifBlank(inherited)
        var observed = GoDelveObservation(GoDelveAvailability.MISSING)
        val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            val found = GoToolchain.resolve("dlv", requested)
            observed = validateGoDelve(found ?: requested.ifBlank { null }, GoToolchain.parentEnvironment()) {
                ProgressManager.checkCanceled(); checkGoProjectToolTrust(project)
            }
        }, "Check installed Delve", true, project)
        if (!completed) { resetStatus(); return }
        if (selection != initial) return
        status.toolTipText = observed.executable?.let(::goDisplayNativePath)
        status.text = when (observed.availability) {
            GoDelveAvailability.AVAILABLE -> "Available (${if (initial.isNotBlank()) "override" else if (requested.isNotBlank()) "inherited" else "detected"}); Debug integration pending."
            GoDelveAvailability.MISSING -> "Not found · See Help for installation."
            else -> "Check failed (${observed.availability.name.lowercase()})."
        }
    }
}
