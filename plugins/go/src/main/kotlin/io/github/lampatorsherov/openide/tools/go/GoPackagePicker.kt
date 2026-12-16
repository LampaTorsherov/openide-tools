package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** One owner-bound dialog. Explicit refresh reuses the project resolver; search
 * and sorting never run Go. The selected identity is rechecked after confirmation. */
internal class GoPackagePicker(private val project: Project, owner: JComponent,
                              private val synchronizer: GoLibrarySynchronizer?,
                              private val confirm: (GoPackageChoice) -> Boolean) {
    private val search = JBTextField(28).apply { emptyText.text = "Filter packages or paths"; accessibleContext.accessibleName = "Filter packages" }
    private val status = GoComment()
    private var labels = emptyMap<GoPackageChoice, GoPackageLabel>()
    private val selectedPaths = object : com.intellij.ui.components.JBTextArea(3, 32) {
        override fun scrollRectToVisible(aRect: java.awt.Rectangle) { if (isFocusOwner) super.scrollRectToVisible(aRect) }
    }.apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
        accessibleContext.accessibleName = "Selected package paths"
    }
    private val list = object : JBList<GoPackageChoice>() {
        override fun getScrollableTracksViewportWidth() = true
        override fun getToolTipText(event: java.awt.event.MouseEvent): String? {
            val index = locationToIndex(event.point)
            if (index < 0 || getCellBounds(index, index)?.contains(event.point) != true) return null
            val value = model.getElementAt(index)
            return goDisplayText(listOfNotNull(value.cwd, value.context, value.workspace).joinToString(" · "))
                .let { "<html>" + it.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</html>" }
        }
    }.apply {
        toolTipText = "Package paths"
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        accessibleContext.accessibleName = "Observed Go packages"
        cellRenderer = object : ColoredListCellRenderer<GoPackageChoice>() {
            override fun customizeCellRenderer(list: JList<out GoPackageChoice>, value: GoPackageChoice?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                val label = labels[value]
                label?.duplicateTag?.let { append("[$it] ", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                append(goDisplayText(value.name), SimpleTextAttributes.REGULAR_ATTRIBUTES)
                label?.let { append("  ${goDisplayText(it.context, escapeBackslash = false)}", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
            }
        }
    }
    private val refresh = JButton("Refresh")
    private val cancelRefresh = JButton("Cancel refresh")
    private var cancelOwnedRefresh: (() -> Unit)? = null
    private var queued = false
    private var closed = false
    private var busy = false
    private var pending = false
    private var generation = 0L
    private var displayed: GoProjectSnapshot? = null
    private var prepared: GoProjectSnapshot? = null
    private var choices = emptyList<GoPackageChoice>()
    private var selected: GoPackageChoice? = null
    private var unsubscribe: (() -> Unit)? = null
    private var result: GoPackageChoice? = null
    private val debounce = Timer(120) { prepare() }.apply { isRepeats = false }

    private val dialog = object : DialogWrapper(owner, true) {
        init { title = "Choose Go Package"; init(); setOKButtonText("Choose"); setOKActionEnabled(false) }
        override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply { add(search, BorderLayout.NORTH); add(status, BorderLayout.CENTER) }, BorderLayout.NORTH)
            add(JBScrollPane(list).apply { horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER }, BorderLayout.CENTER)
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                add(object : JBScrollPane(selectedPaths) {
                    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply {
                        height = selectedPaths.getFontMetrics(selectedPaths.font).height * 3 + selectedPaths.insets.top +
                            selectedPaths.insets.bottom + insets.top + insets.bottom
                    }
                }.apply { horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER }, BorderLayout.CENTER)
                add(GoActionPanel().apply { add(refresh); add(cancelRefresh) }, BorderLayout.SOUTH)
            }, BorderLayout.SOUTH)
            preferredSize = Dimension(JBUI.scale(620), JBUI.scale(350))
        }
        override fun getPreferredFocusedComponent(): JComponent = search
        override fun doOKAction() {
            result = selectedChoice() ?: return
            super.doOKAction()
        }
        fun chooseSelected() = doOKAction()
        fun enableChoose(value: Boolean) = setOKActionEnabled(value)
    }

    init {
        list.addListSelectionListener { if (!it.valueIsAdjusting) { if (list.selectedValue != null) selected = list.selectedValue; updateActions() } }
        list.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (e.clickCount == 2 && index >= 0 && list.getCellBounds(index, index)?.contains(e.point) == true) dialog.chooseSelected()
            }
        })
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = invalidate()
            override fun removeUpdate(e: DocumentEvent) = invalidate()
            override fun changedUpdate(e: DocumentEvent) = invalidate()
        })
        refresh.addActionListener {
            val sync = synchronizer ?: return@addActionListener
            if (!sync.canRefreshPackages()) return@addActionListener
            queued = true
            cancelOwnedRefresh = sync.requestPickerRefresh()
            invalidate()
        }
        cancelRefresh.addActionListener {
            val cancel = cancelOwnedRefresh ?: return@addActionListener
            cancelOwnedRefresh = null; queued = false; cancel(); invalidate()
        }
    }

    fun choose(): GoPackageChoice? {
        if (project.isDisposed) { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); close(); return null }
        try {
            unsubscribe = synchronizer?.observe { observation ->
                // A notification after a queued refresh may be an invalidation, not a result.
                if (observation.status == GoResolutionStatus.RESOLVING || !synchronizer.packageRefreshPending()) queued = false
                if (!queued && observation.status != GoResolutionStatus.RESOLVING) cancelOwnedRefresh = null
                invalidate()
            }
            invalidate()
            return if (dialog.showAndGet()) result else null
        } finally { close() }
    }

    private fun currentSnapshot(): GoProjectSnapshot? {
        val sync = synchronizer ?: return null
        if (!sync.canRefreshPackages() || !sync.packagesCurrent()) return null
        return sync.snapshot.takeIf { it.status in setOf(GoResolutionStatus.RESOLVED, GoResolutionStatus.PARTIAL) }
    }
    private fun loading() = queued || synchronizer?.snapshot?.status == GoResolutionStatus.RESOLVING
    private fun invalidate() {
        if (closed) return
        generation++; pending = true
        displayed = null
        if (list.selectedValue != null) selected = list.selectedValue
        list.setListData(emptyArray<GoPackageChoice>())
        status.text = when {
            loading() -> "Refreshing package observations…"
            synchronizer == null || !synchronizer.canRefreshPackages() -> "Package observations unavailable. Enter a target manually."
            currentSnapshot() == null -> "Package observations are stale or unavailable. Refresh to retry, or enter a target manually."
            else -> "Preparing package list…"
        }
        updateActions(); debounce.restart()
    }
    private fun updateActions() {
        val paths = list.selectedValue?.let { value ->
            listOfNotNull("Directory: ${goDisplayNativePath(value.cwd)}", "Context: ${goDisplayNativePath(value.context)}",
                value.workspace?.let { "Workspace: ${goDisplayNativePath(it)}" }).joinToString("\n")
        } ?: "Select a package to see its paths."
        if (selectedPaths.text != paths) { selectedPaths.text = paths; selectedPaths.caretPosition = 0 }
        val current = currentSnapshot()
        dialog.enableChoose(!closed && !loading() && displayed != null && displayed === current && list.selectedValue != null)
        refresh.isEnabled = !closed && !loading() && synchronizer?.canRefreshPackages() == true
        cancelRefresh.isVisible = loading() && cancelOwnedRefresh != null
        cancelRefresh.isEnabled = cancelRefresh.isVisible
    }
    private fun prepare() {
        if (closed || project.isDisposed || busy || !pending) return
        pending = false
        val snapshot = currentSnapshot() ?: return
        if (loading()) return
        val ticket = generation
        val query = search.text.trim()
        val previous = choices.takeIf { prepared === snapshot }
        busy = true
        ApplicationManager.getApplication().executeOnPooledThread {
            val all = previous ?: goSortPackageChoices(snapshot.currentContexts.flatMap { context ->
                context.mainPackages.map { (name, dir) -> GoPackageChoice(name, dir, context.key, context.workspace) }
            })
            val matches = goFilterPackageChoices(all, query)
            val presentations = goPackageChoiceLabels(all)
            SwingUtilities.invokeLater {
                busy = false
                if (!closed && !project.isDisposed) {
                    if (currentSnapshot() === snapshot) { prepared = snapshot; choices = all }
                    if (ticket == generation && currentSnapshot() === snapshot && !loading()) {
                        val wanted = selected
                        displayed = snapshot
                        labels = presentations
                        list.setListData(matches.toTypedArray())
                        if (wanted != null && wanted in matches) list.setSelectedValue(wanted, true)
                        status.text = if (matches.isEmpty()) "No matching packages. Edit the filter, Refresh, or enter a target manually."
                            else "${matches.size} of ${all.size} observed packages"
                        updateActions()
                    }
                    if (pending) debounce.restart()
                }
            }
        }
    }
    private fun selectedChoice(): GoPackageChoice? {
        val choice = list.selectedValue ?: return null
        val snapshot = displayed ?: return null
        if (closed || loading() || snapshot !== currentSnapshot()) { invalidate(); return null }
        if (!confirm(choice)) return null
        if (closed || project.isDisposed || snapshot !== currentSnapshot()) { invalidate(); return null }
        return choice
    }
    private fun close() {
        if (closed) return
        closed = true; generation++; debounce.stop(); unsubscribe?.invoke(); unsubscribe = null
        cancelOwnedRefresh?.invoke(); cancelOwnedRefresh = null
    }
}
