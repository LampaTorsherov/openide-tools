package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.HierarchyEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.AbstractTableModel

/** A projection of the current Configurable. Never persist a second copy of semantic settings. */
internal class GoGoplsSettings(
    private val advanced: GoAdvancedJson,
    private val catalog: GoGoplsCatalog,
    private val editor: () -> Map<String, Any> = { emptyMap() },
    private val setEditor: (JsonObject) -> Unit = {},
    private val modules: () -> Boolean = { GoSettings.enabled("moduleActions") },
    private val build: () -> List<String>
) : JPanel(BorderLayout(0, JBUI.scale(5))) {
    private val project = catalog.project
    private var disposed = false
    private var original: String? = null
    private var current = ""
    private var local = JsonObject()
    private var inherited = JsonObject()
    private var effective = JsonObject()
    private var all = emptyList<GoOptionRow>()
    private var rows = emptyList<GoOptionRow>()
    private val count = JBLabel()
    private val status = GoComment()
    private val search = JBTextField().apply {
        emptyText.text = "Filter by option or description"
        getAccessibleContext().accessibleName = "Filter gopls settings"
    }
    private val group = JComboBox(arrayOf("All groups")).apply { getAccessibleContext().accessibleName = "gopls group" }
    private val detail = JBTextArea(4, 24).apply {
        isEditable = false; lineWrap = true; wrapStyleWord = true
        border = JBUI.Borders.empty(4)
        getAccessibleContext().accessibleName = "gopls option description"
        goObservationTraversalKeys(this)
    }
    private val edit = JButton("Edit…").apply { addActionListener { editSelected() } }
    private val inherit = JButton("Inherit").apply { addActionListener { selected()?.let { commit(it.edit(local, null)) } } }
    private val refresh = JButton("Refresh").apply { addActionListener { load(true) } }
    private val preview = JButton("Effective JSON").apply { addActionListener { exchange(Mode.EFFECTIVE) } }
    private val loadJson = JButton("Import…").apply { addActionListener { exchange(Mode.IMPORT) } }
    private val saveJson = JButton("Export…").apply { addActionListener { exchange(Mode.EXPORT) } }
    private val clear = JButton("Reset options…").apply {
        addActionListener {
            if (usable() && com.intellij.openapi.ui.Messages.showYesNoDialog(project,
                    if (project == null) "Reset application gopls options, analyzers, hints and formatting in this draft?"
                    else "Remove all project gopls overrides, including analyzers, from this draft?",
                    "Reset gopls Options", "Reset", "Cancel", com.intellij.openapi.ui.Messages.getQuestionIcon()) == 0)
                commit(JsonObject())
        }
    }
    private fun source(row: GoOptionRow) = when {
        row.name == "env" -> "Environment"
        row.name == "buildFlags" -> "Build"
        row.name in setOf("vulncheck", "linksInHover", "importShortcut") ||
            row.name == "codelenses" && row.reason != null -> "Go Tools"
        row.value(local) != null -> if (project == null) "Application" else "Project"
        row.value(inherited) != null -> "Application"
        row.value(effective) != null -> "Go Tools"
        row.reason != null && row.name !in setOf("analyses", "staticcheck") -> "Managed"
        else -> "Server"
    }
    private fun display(value: String): String = when (value) {
        "true" -> "On"
        "false" -> "Off"
        "\"\"" -> "(empty)"
        else -> value.removeSurrounding("\"").take(150).let { if (it.startsWith("<")) " $it" else it }
    }
    private val model = object : AbstractTableModel() {
        private val headers = listOf("Option", "Default", "Effective", "From")
        override fun getRowCount() = rows.size
        override fun getColumnCount() = headers.size
        override fun getColumnName(column: Int) = headers[column]
        override fun getValueAt(row: Int, column: Int): String {
            val item = rows[row]
            return when (column) {
                0 -> item.id
                1 -> display(item.default)
                2 -> when (item.name) {
                    "env" -> "Environment"
                    "buildFlags" -> "Build"
                    "analyses" -> "Analyzers"
                    else -> display(item.value(effective)?.toString() ?: item.default)
                }
                else -> source(item)
            }
        }
    }
    private val table = object : JBTable(model) {
        override fun getScrollableTracksViewportWidth() = (parent?.width ?: 0) >= preferredSize.width
    }.apply {
        getAccessibleContext().accessibleName = "gopls options"
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        tableHeader.reorderingAllowed = false
        fillsViewportHeight = true
        listOf(240, 125, 145, 110).forEachIndexed { i, width -> columnModel.getColumn(i).preferredWidth = JBUI.scale(width) }
        selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) describe() }
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && rowAtPoint(e.point) >= 0) editSelected()
            }
        })
        registerKeyboardAction({ editSelected() }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), WHEN_FOCUSED)
    }

    init {
        border = JBUI.Borders.empty(8)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                add(search, BorderLayout.CENTER)
                add(group, BorderLayout.WEST)
                add(count, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(GoActionPanel().apply {
                for (button in listOf(edit, inherit, preview, loadJson, saveJson, clear, refresh)) add(button)
            }, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        add(object : JBScrollPane(table) {
            override fun getPreferredSize() = Dimension(JBUI.scale(260),
                table.tableHeader.preferredSize.height + 5 * table.rowHeight + horizontalScrollBar.preferredSize.height)
        }, BorderLayout.CENTER)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JBScrollPane(detail), BorderLayout.CENTER)
            add(status, BorderLayout.SOUTH)
        }, BorderLayout.SOUTH)
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filter()
            override fun removeUpdate(e: DocumentEvent) = filter()
            override fun changedUpdate(e: DocumentEvent) = filter()
        })
        group.addActionListener { filter() }
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) load(false) else cancel()
            }
        }
        message("Open this page to read gopls settings.")
    }

    override fun getPreferredSize() = super.getPreferredSize().apply { width = JBUI.scale(280) }
    private fun usable() = !disposed && isShowing && catalog.ready() && current == advanced.text
    private fun selected() = rows.getOrNull(table.selectedRow)
    private fun describe() {
        val row = selected()
        edit.isEnabled = row != null && row.reason == null
        val managed = row != null && project == null && row.editorOwned
        inherit.text = if (managed) "Default" else "Inherit"
        inherit.isEnabled = edit.isEnabled && row != null && row.value(local) != null
        detail.text = if (row == null) "" else buildString {
            append(row.group).append("  ·  ").append(row.type)
            if (row.option.status.isNotBlank()) append("  ·  ").append(row.option.status)
            row.reason?.let { append("  ·  ").append(it) }
            append('\n').append(row.metadata?.doc?.takeIf { it.isNotBlank() } ?: row.option.doc)
        }
        detail.caretPosition = 0
    }
    private fun filter() {
        val previous = selected()?.id
        val query = search.text.trim()
        rows = all.filter { row ->
            (group.selectedIndex <= 0 || group.selectedItem == row.group) &&
                (query.isBlank() || row.id.contains(query, true) || row.option.doc.contains(query, true) ||
                    row.metadata?.doc?.contains(query, true) == true)
        }
        model.fireTableDataChanged()
        if (rows.isNotEmpty()) {
            val index = rows.indexOfFirst { it.id == previous }.coerceAtLeast(0)
            table.setRowSelectionInterval(index, index)
            table.scrollRectToVisible(table.getCellRect(index, 0, true))
        }
        count.text = if (all.isEmpty()) "" else "${rows.size} / ${all.size}"
        describe()
    }

    private fun message(text: String) {
        all = emptyList()
        filter()
        table.emptyText.text = text
        status.text = text
        for (button in listOf(preview, loadJson, saveJson, clear)) button.isEnabled = false
    }

    private fun rebuild() {
        val schema = catalog.schema() ?: return
        current = advanced.text
        if (original == null) original = current
        try {
            val raw = GoSettings.semanticObject(current, project != null, schema)
            val base = project?.let { GoSettings.configuration() }.orEmpty()
            val controls = editor()
            local = goOptionJson.toJsonTree(controls + raw).asJsonObject
            if (controls["hints"] != null && raw["hints"] != null) {
                val hints = local.getAsJsonObject("hints")
                goOptionJson.toJsonTree(controls["hints"]).asJsonObject.entrySet().forEach { (k, v) -> hints.add(k, v) }
            }
            inherited = goOptionJson.toJsonTree(base).asJsonObject
            effective = goOptionJson.toJsonTree(GoSettings.combineOptions(modules(), base, controls, raw)).asJsonObject
            all = schema.optionRows()
            val chosen = group.selectedItem
            val groups = listOf("All groups") + all.map { it.group }.distinct().sorted()
            group.model = DefaultComboBoxModel(groups.toTypedArray())
            if (chosen in groups) group.selectedItem = chosen
            table.emptyText.text = "No matching options"
            filter()
            status.text = if (project == null) "Application draft. Project overrides appear in Go Project Structure."
                else "Project draft. Inherit removes the selected override."
            for (button in listOf(preview, loadJson, saveJson, clear)) button.isEnabled = true
        } catch (e: IllegalArgumentException) {
            message("Check " + (if (project == null) "Advanced" else "Environment") + ". " + e.message.orEmpty())
        }
    }

    private fun commit(values: JsonObject) {
        if (!usable()) return
        val raw = values.deepCopy()
        if (project == null) {
            goEditorOptions.filterNot { it == "hints" }.forEach { raw.remove(it) }
            raw.getAsJsonObject("hints")?.let { hints ->
                goEditorHints.forEach { hints.remove(it) }
                if (hints.size() == 0) raw.remove("hints")
            }
        }
        val baseline = original.orEmpty()
        val next = when {
            raw == goOptionsObject(current) -> current
            raw == goOptionsObject(baseline) -> baseline
            raw.size() == 0 -> ""
            else -> goOptionJson.toJson(raw)
        }
        GoSettings.semanticObject(next, project != null, catalog.schema())
        if (project == null) setEditor(values)
        advanced.replaceDraft(next)
        rebuild()
    }

    private fun editSelected() {
        val row = selected() ?: return
        if (row.reason != null || !usable()) return
        val value = row.value(effective)
        val initial = value?.toString() ?: row.default
        val choices = when (row.type) {
            "bool" -> listOf("true", "false")
            "enum" -> row.option.values.map { it.value }
            else -> emptyList()
        }
        val raw = value ?: runCatching { com.google.gson.JsonParser.parseString(initial) }.getOrNull()
        val tokens = if (row.type == "map[string]bool") GoTokenOverrides(row.value(local)?.asJsonObject) else null
        val multiline = row.type == "[]string"
        val input = JBTextArea(if (multiline) 6 else 1, 36).apply {
            getAccessibleContext().accessibleName = "gopls value"
            text = when {
                row.type == "[]string" -> raw?.asJsonArray?.joinToString("\n") { it.asString }.orEmpty()
                raw?.isJsonPrimitive == true -> raw.asString
                else -> initial
            }
            selectAll()
        }
        val combo = JComboBox(choices.map(::display).toTypedArray()).apply {
            getAccessibleContext().accessibleName = "gopls choice"
            if (choices.isNotEmpty()) selectedIndex = choices.indexOf(initial).coerceAtLeast(0)
        }
        val hint = when (row.type) {
            "[]string" -> "One entry per line, in order. Clear the list to send an empty array."
            "time.Duration" -> "Go duration such as 250ms, 1s or 1m30s."
            "map[string]bool" -> "Only overrides at this level are listed. Remove a row to inherit its value."
            "int64", "int" -> "Enter a nonnegative integer."
            else -> row.metadata?.doc ?: row.option.doc
        }
        val form = GoForm().apply {
            full(GoComment(hint.take(280)))
            full(tokens ?: if (choices.isEmpty()) JBScrollPane(input) else combo)
            finish()
        }
        val dialog = object : DialogWrapper(this@GoGoplsSettings, true) {
            init { title = "Edit ${row.id}"; init() }
            override fun createCenterPanel(): JComponent = form
            override fun getPreferredFocusedComponent(): JComponent = tokens?.table ?: if (choices.isEmpty()) input else combo
            override fun doOKAction() {
                try {
                    require(usable()) { "The settings changed. Reopen this editor." }
                    val parsed = if (tokens != null) tokens.read() else row.parse(if (choices.isEmpty()) input.text else choices[combo.selectedIndex])
                    val changed = row.edit(local, parsed)
                    checkGoOptions(changed, true, catalog.schema())
                    commit(changed)
                } catch (e: IllegalArgumentException) {
                    setErrorText(e.message ?: "Invalid option value")
                    return
                }
                super.doOKAction()
            }
        }
        dialog.show()
    }

    private enum class Mode(val titleText: String) { EFFECTIVE("Effective gopls JSON"), IMPORT("Import gopls Settings"), EXPORT("Export gopls Settings") }

    private fun exchange(mode: Mode) {
        if (!usable()) return
        val content = try {
            when (mode) {
                Mode.EFFECTIVE -> effective.deepCopy().apply { add("buildFlags", goOptionJson.toJsonTree(build())) }
                Mode.EXPORT -> local.also { checkGoOptions(it, true, catalog.schema(), importing = true) }
                Mode.IMPORT -> null
            }
        } catch (e: IllegalArgumentException) {
            status.text = "Review settings before continuing. " + e.message.orEmpty()
            return
        }
        val area = JBTextArea(16, 58).apply {
            getAccessibleContext().accessibleName = "gopls JSON transfer"
            isEditable = mode == Mode.IMPORT
            text = content?.let(goOptionJson::toJson).orEmpty()
            caretPosition = 0
            goObservationTraversalKeys(this)
        }
        val dialog = object : DialogWrapper(this@GoGoplsSettings, true) {
            init {
                title = mode.titleText
                setOKButtonText(if (mode == Mode.IMPORT) "Merge into draft" else "Close")
                init()
            }
            override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(GoComment(when (mode) {
                    Mode.EFFECTIVE -> "Preview of settings after Apply, including build flags. Omitted options use server defaults. Process environment is excluded."
                    Mode.IMPORT -> "Paste or open JSON. Matching keys replace draft values. Nothing is saved before Apply."
                    Mode.EXPORT -> "Only this level's semantic options. Review before sharing. Environment and build flags are excluded."
                }), BorderLayout.NORTH)
                add(JBScrollPane(area), BorderLayout.CENTER)
                if (mode != Mode.EFFECTIVE) add(GoActionPanel().apply {
                    add(JButton(if (mode == Mode.IMPORT) "Open JSON…" else "Save as…").apply {
                        addActionListener { transfer(mode, area) }
                    })
                }, BorderLayout.SOUTH)
            }
            override fun createActions() = if (mode == Mode.IMPORT) super.createActions() else arrayOf(okAction)
            override fun getPreferredFocusedComponent(): JComponent = area
            override fun doOKAction() {
                if (mode == Mode.IMPORT) try {
                    require(usable() && area.text.isNotBlank()) { "Enter a JSON object or reopen this dialog." }
                    val input = goOptionsObject(area.text)
                    checkGoOptions(input, true, catalog.schema(), importing = true)
                    val merged = local.deepCopy()
                    for ((key, value) in input.entrySet()) {
                        if (value.isJsonObject && merged[key]?.isJsonObject == true)
                            value.asJsonObject.entrySet().forEach { (k, v) -> merged.getAsJsonObject(key).add(k, v) }
                        else merged.add(key, value)
                    }
                    commit(merged)
                } catch (e: IllegalArgumentException) {
                    setErrorText(e.message ?: "Invalid settings")
                    return
                }
                super.doOKAction()
            }
        }
        dialog.show()
    }

    private fun transfer(mode: Mode, area: JBTextArea) {
        if (!usable()) return
        val reading = mode == Mode.IMPORT
        val path = if (reading) {
            val descriptor = FileChooserDescriptor(true, false, false, false, false, false).withTitle("Open gopls Settings")
            FileChooser.chooseFile(descriptor, project, null)?.toNioPath()
        } else {
            val descriptor = FileSaverDescriptor("Export gopls Settings", "Choose a new JSON file", "json")
            FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save("gopls.json")?.file?.toPath()
        } ?: return
        val text = area.text
        var result: String? = null
        var failed = false
        ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
            try {
                if (reading) result = readGoOptions(path) else exportGoOptions(path, text)
            } catch (_: java.io.IOException) { failed = true }
              catch (_: IllegalArgumentException) { failed = true }
        }, mode.titleText, false, project)
        if (failed) com.intellij.openapi.ui.Messages.showErrorDialog(area,
            "Use a regular UTF-8 JSON file up to 512 KiB. Export requires a new file.", mode.titleText)
        else if (usable() && reading) result?.let { area.text = it; area.caretPosition = 0 }
    }

    private fun cancel() { catalog.cancel(this); refresh.isEnabled = true }
    fun reset() {
        cancel()
        original = null
        search.text = ""
        group.selectedIndex = 0
        if (isShowing) load(false)
    }
    fun dispose() { disposed = true; cancel() }
    private fun load(force: Boolean) {
        if (disposed) return
        message("Loading gopls settings…")
        refresh.isEnabled = false
        catalog.load(this, force) { error ->
            refresh.isEnabled = true
            if (error != null) message(error) else rebuild()
        }
    }
}

/** Token names come from the server. Store only overrides at this scope. */
private class GoTokenOverrides(current: JsonObject?) : JPanel(BorderLayout(0, JBUI.scale(4))) {
    private val entries = javax.swing.table.DefaultTableModel(arrayOf("Name", "Override"), 0)
    val table = JBTable(entries).apply {
        getAccessibleContext().accessibleName = "Semantic token overrides"
        tableHeader.reorderingAllowed = false
        putClientProperty("terminateEditOnFocusLost", true)
        columnModel.getColumn(1).cellEditor = DefaultCellEditor(JComboBox(arrayOf("On", "Off")))
        preferredScrollableViewportSize = JBUI.size(390, 135)
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
    }
    init {
        current?.entrySet()?.forEach { (key, value) -> entries.addRow(arrayOf(key, if (value.asBoolean) "On" else "Off")) }
        add(JBScrollPane(table), BorderLayout.CENTER)
        add(GoActionPanel().apply {
            add(JButton("Add token").apply {
                addActionListener {
                    table.cellEditor?.stopCellEditing()
                    entries.addRow(arrayOf("", "Off"))
                    val last = entries.rowCount - 1
                    table.setRowSelectionInterval(last, last)
                    table.scrollRectToVisible(table.getCellRect(last, 0, true))
                    if (table.editCellAt(last, 0)) table.editorComponent.requestFocusInWindow()
                }
            })
            add(JButton("Remove").apply {
                addActionListener {
                    table.cellEditor?.cancelCellEditing()
                    if (table.selectedRow >= 0) entries.removeRow(table.selectedRow)
                }
            })
        }, BorderLayout.SOUTH)
    }
    fun read(): JsonObject? {
        table.cellEditor?.stopCellEditing()
        if (entries.rowCount == 0) return null
        return JsonObject().apply {
            for (row in 0 until entries.rowCount) {
                val name = entries.getValueAt(row, 0).toString().trim()
                require(name.isNotEmpty() && !has(name)) { "Enter a unique token name on each row." }
                addProperty(name, entries.getValueAt(row, 1) == "On")
            }
        }
    }
}
