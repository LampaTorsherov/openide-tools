package io.github.lampatorsherov.openide.tools.go

import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Font
import java.awt.Toolkit
import java.awt.event.KeyEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.undo.CompoundEdit
import javax.swing.undo.UndoManager

/** Optional raw semantic configuration. No formatter or writer runs implicitly. */
internal class GoAdvancedJson(private val projectLevel: Boolean = false) : JBTextArea(6, 32) {
    private val undo = UndoManager()
    private var batch: CompoundEdit? = null
    private val validation = GoComment()
    private val open = JCheckBox("Edit advanced gopls JSON")
    private val body = JPanel(BorderLayout(0, JBUI.scale(4)))
    private var alwaysOpen = false
    private var resetting = false
    private var ticket = 0L
    private var worker: SwingWorker<String, Void>? = null
    private val validationDelay = Timer(200) { validateInput() }.apply { isRepeats = false }
    fun dispose() { validationDelay.stop(); worker?.cancel(true); worker = null; ticket++ }
    init {
        font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
        lineWrap = true; wrapStyleWord = false
        // Invoke Swing's lazy getter, not the inherited uninitialized field.
        getAccessibleContext().accessibleName = "Advanced gopls JSON"
        toolTipText = "JSON object, for example {}. Blank uses defaults."
        document.addUndoableEditListener { if (!resetting) (batch ?: undo).addEdit(it.edit) }
        document.addDocumentListener(object : DocumentListener {
            private fun changed() { if (!resetting) scheduleValidation() }
            override fun insertUpdate(e: DocumentEvent) = changed()
            override fun removeUpdate(e: DocumentEvent) = changed()
            override fun changedUpdate(e: DocumentEvent) = changed()
        })
        val mask = if (java.awt.GraphicsEnvironment.isHeadless()) KeyEvent.CTRL_DOWN_MASK else Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        fun bind(key: Int, modifiers: Int, name: String, action: () -> Unit) {
            inputMap.put(KeyStroke.getKeyStroke(key, modifiers), name)
            actionMap.put(name, object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent?) = action() })
        }
        bind(KeyEvent.VK_Z, mask, "go.json.undo") { if (undo.canUndo()) undo.undo() }
        bind(KeyEvent.VK_Z, mask or KeyEvent.SHIFT_DOWN_MASK, "go.json.redo") { if (undo.canRedo()) undo.redo() }
        bind(KeyEvent.VK_Y, mask, "go.json.redo") { if (undo.canRedo()) undo.redo() }
        open.addActionListener { body.isVisible = open.isSelected; body.parent?.revalidate() }
        body.isVisible = false
    }
    // Restoring a saved draft must not scroll an unrelated focused control
    // off screen. Keep normal caret scrolling for actual editor interaction;
    // explicit validation navigation reveals the field through its viewports.
    override fun scrollRectToVisible(aRect: java.awt.Rectangle) {
        if (isFocusOwner) super.scrollRectToVisible(aRect)
    }
    /** Replacing a nonempty document emits a removal and an insertion. Undo the table edit as one action. */
    fun replaceDraft(raw: String) {
        if (text == raw) return
        val change = CompoundEdit()
        batch = change
        try { text = raw } finally { batch = null; change.end() }
        undo.addEdit(change)
        if (raw.isNotBlank()) reveal()
    }
    fun resetRaw(raw: String) {
        resetting = true
        try { text = raw; undo.discardAllEdits(); caretPosition = 0 } finally { resetting = false }
        open.isSelected = raw.isNotBlank(); body.isVisible = alwaysOpen || open.isSelected
        scheduleValidation()
    }
    fun reveal() { open.isSelected = true; body.isVisible = true; body.parent?.revalidate() }
    private fun scheduleValidation() {
        worker?.cancel(true); worker = null; ticket++
        validation.text = "Checking JSON…"
        validationDelay.restart()
    }
    private fun validateInput() {
        val raw = text
        val revision = ticket
        val job = object : SwingWorker<String, Void>() {
            override fun doInBackground(): String = try {
                GoSettings.semanticObject(raw, projectLevel)
                if (raw.isBlank()) "Blank — use default semantic options." else "Valid semantic JSON."
            } catch (e: IllegalArgumentException) { "Invalid semantic JSON: ${e.message ?: "Check the object and reserved keys."}" }
            override fun done() {
                if (revision == ticket && worker === this && !isCancelled) {
                    worker = null; validation.text = runCatching { get() }.getOrDefault("Could not validate JSON.")
                }
            }
        }
        worker = job; job.execute()
    }
    fun disclosure(alwaysOpen: Boolean = false): JComponent = GoForm().apply {
        this@GoAdvancedJson.alwaysOpen = alwaysOpen
        body.isVisible = alwaysOpen || open.isSelected
        if (!alwaysOpen) full(open)
        body.removeAll()
        body.add(GoComment("Enter a JSON object, e.g. {}. Shared with Analyzers and gopls. Build and security settings are reserved."), BorderLayout.NORTH)
        body.add(goRowsScroll(this@GoAdvancedJson), BorderLayout.CENTER)
        body.add(validation, BorderLayout.SOUTH)
        full(body); finish()
    }
}
