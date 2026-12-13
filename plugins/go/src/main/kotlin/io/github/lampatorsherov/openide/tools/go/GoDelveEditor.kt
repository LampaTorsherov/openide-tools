package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** Shared optional tool editor. Detect/check is explicit, never saves intent and
 * never enables a debugger in a release with no Debug runner. */
internal class GoDelveEditor(private val project: Project?, private val inherited: () -> String) : JPanel(BorderLayout()) {
    private val selectionField = JBTextField(34).apply { emptyText.text = "Inherit / detect installed Delve"; accessibleContext.accessibleName = "Delve executable" }
    private val status = GoComment("Not checked; IDE debugging is not implemented yet.")
    var selection: String
        get() = selectionField.text
        set(value) { selectionField.text = value; resetStatus() }
    private fun resetStatus() { status.text = "Not checked; IDE debugging is not implemented yet." }
    init {
        selectionField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = resetStatus()
            override fun removeUpdate(e: DocumentEvent) = resetStatus()
            override fun changedUpdate(e: DocumentEvent) = resetStatus()
        })
        add(executablePicker(selectionField, project), BorderLayout.CENTER)
        add(JPanel(BorderLayout()).apply {
        add(status, BorderLayout.SOUTH)
        add(GoActionPanel().apply {
            add(JButton("Check").apply { addActionListener { checkTool() } })
            add(JButton("Inherit").apply { addActionListener { selection = "" } })
            add(JButton("Help…").apply { addActionListener { installationHelp(this) } })
        }, BorderLayout.NORTH)
        }, BorderLayout.SOUTH)
    }
    private fun checkTool() {
        if (project != null && !project.isDefault && (project.isDisposed || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))) {
            status.text = "Trust the project before checking local Delve."
            return
        }
        val initial = selection
        val requested = initial.ifBlank(inherited)
        var observed = GoDelveObservation(GoDelveAvailability.MISSING)
        var found: String? = null
        val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            GoToolchain.clear()
            found = GoToolchain.resolve("dlv", requested)
            observed = validateGoDelve(found ?: requested.ifBlank { null }, GoToolchain.parentEnvironment()) {
                ProgressManager.checkCanceled(); checkGoProjectToolTrust(project)
            }
        }, "Check installed Delve", true, project)
        if (!completed) { resetStatus(); return }
        if (selection != initial) return
        if (initial.isBlank() && requested.isBlank() && observed.availability == GoDelveAvailability.AVAILABLE)
            found?.let { selection = it }
        status.text = when (observed.availability) {
            GoDelveAvailability.AVAILABLE -> "Delve available; IDE debugging is not implemented yet."
            GoDelveAvailability.MISSING -> "Optional: Delve not found. See Installation help."
            else -> "Optional: Delve check failed (${observed.availability.name.lowercase()})."
        }
    }
}
