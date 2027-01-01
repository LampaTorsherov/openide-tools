package io.github.lampatorsherov.openide.tools.go

import java.awt.BorderLayout
import javax.swing.JComboBox
import javax.swing.JPanel
import javax.swing.JTextField

/** Width-dependent measurement is explicit rather than derived from a child's
 * previous bounds. Native parent layout supplies the same width it will assign. */
internal interface GoWidthAware {
    fun preferredAtWidth(width: Int): java.awt.Dimension
}
internal fun goPreferredAtWidth(component: java.awt.Component, width: Int): java.awt.Dimension {
    val available = width.coerceAtLeast(0)
    if (component is GoWidthAware) return component.preferredAtWidth(available)
    if (component is JPanel && component.layout is java.awt.CardLayout) {
        val insets = component.insets
        val child = component.components.firstOrNull { it.isVisible }
        val inner = (available - insets.left - insets.right).coerceAtLeast(0)
        return java.awt.Dimension(available, (child?.let { goPreferredAtWidth(it, inner).height } ?: 0) + insets.top + insets.bottom)
    }
    // Native compound panels with BorderLayout may contain further adaptive
    // children. Measure the same regions as BorderLayout, without mutating bounds.
    val layout = (component as? java.awt.Container)?.layout as? BorderLayout
    if (layout != null && component is JPanel) {
        val insets = component.insets
        val inner = (available - insets.left - insets.right).coerceAtLeast(0)
        fun region(key: String) = layout.getLayoutComponent(component, key)?.takeIf { it.isVisible }
        val top = region(BorderLayout.NORTH); val bottom = region(BorderLayout.SOUTH)
        val left = region(BorderLayout.WEST); val right = region(BorderLayout.EAST); val center = region(BorderLayout.CENTER)
        val leftSize = left?.preferredSize; val rightSize = right?.preferredSize
        val middleWidth = (inner - (leftSize?.width?.plus(layout.hgap) ?: 0) - (rightSize?.width?.plus(layout.hgap) ?: 0)).coerceAtLeast(0)
        val height = (top?.let { goPreferredAtWidth(it, inner).height + layout.vgap } ?: 0) +
            (bottom?.let { goPreferredAtWidth(it, inner).height + layout.vgap } ?: 0) +
            maxOf(leftSize?.height ?: 0, rightSize?.height ?: 0, center?.let { goPreferredAtWidth(it, middleWidth).height } ?: 0)
        return java.awt.Dimension(available, height + insets.top + insets.bottom)
    }
    return java.awt.Dimension(available, maxOf(component.preferredSize.height, component.minimumSize.height))
}

/** Two native controls, side-by-side when they fit and stacked otherwise. */
internal class GoAdaptivePair(private val first: javax.swing.JComponent, private val second: javax.swing.JComponent,
                              private val gap: () -> Int = { 6 }, private val minimumSecond: () -> Int = { 96 },
                              private val firstColumn: () -> Int = { 0 }, private val alwaysStack: () -> Boolean = { false },
                              private val naturalFirst: Boolean = false) : JPanel(), GoWidthAware {
    private fun firstWidth() = maxOf(first.preferredSize.width, firstColumn())
    private fun stacked(available: Int) = alwaysStack() || available < firstWidth() + gap() + maxOf(minimumSecond(), second.minimumSize.width)
    override fun preferredAtWidth(width: Int): java.awt.Dimension {
        if (!second.isVisible) return goPreferredAtWidth(first, width)
        if (!first.isVisible) return goPreferredAtWidth(second, width)
        val height = if (stacked(width)) goPreferredAtWidth(first, width).height + gap() + goPreferredAtWidth(second, width).height
            else maxOf(goPreferredAtWidth(first, firstWidth()).height, goPreferredAtWidth(second, width - firstWidth() - gap()).height)
        return java.awt.Dimension(width, height)
    }
    init {
        isOpaque = false
        layout = object : java.awt.LayoutManager {
            override fun addLayoutComponent(name: String?, comp: java.awt.Component?) = Unit
            override fun removeLayoutComponent(comp: java.awt.Component?) = Unit
            override fun preferredLayoutSize(parent: java.awt.Container): java.awt.Dimension {
                val a = first.preferredSize; val b = second.preferredSize
                if (!second.isVisible) return a
                if (!first.isVisible) return b
                val natural = if (alwaysStack()) maxOf(a.width, b.width) else firstWidth() + gap() + b.width
                val available = parent.width.takeIf { it > 0 } ?: natural
                return java.awt.Dimension(natural, preferredAtWidth(available).height)
            }
            override fun minimumLayoutSize(parent: java.awt.Container): java.awt.Dimension {
                val a = first.minimumSize; val b = second.minimumSize
                if (!second.isVisible) return a
                if (!first.isVisible) return b
                val width = maxOf(a.width, b.width, minimumSecond())
                return preferredAtWidth(width)
            }
            override fun layoutContainer(parent: java.awt.Container) {
                val available = parent.width.coerceAtLeast(0)
                if (!second.isVisible) { val w = if (naturalFirst) minOf(available, firstWidth()) else available; first.setBounds(0, 0, w, goPreferredAtWidth(first, w).height); return }
                if (!first.isVisible) { second.setBounds(0, 0, available, goPreferredAtWidth(second, available).height); return }
                if (stacked(available)) {
                    val a = goPreferredAtWidth(first, available).height
                    first.setBounds(0, 0, if (naturalFirst) minOf(available, firstWidth()) else available, a)
                    second.setBounds(0, a + gap(), available, goPreferredAtWidth(second, available).height)
                } else {
                    val left = firstWidth(); val right = (available - left - gap()).coerceAtLeast(0)
                    val a = goPreferredAtWidth(first, left).height
                    val b = goPreferredAtWidth(second, right).height
                    first.setBounds(0, if (a < b && b <= a * 2) (b - a) / 2 else 0, left, a)
                    second.setBounds(left + gap(), 0, right, b)
                }
            }
        }
        add(first); add(second)
        addComponentListener(object : java.awt.event.ComponentAdapter() {
            private var lastWidth = -1
            override fun componentResized(e: java.awt.event.ComponentEvent) {
                if (width != lastWidth) { lastWidth = width; revalidate() }
            }
        })
    }
}

/** Keep the selector non-editable: the target Swing LAF can have a null UI
 * editor during pack/layout of editable combos. A separate native text field
 * preserves arbitrary values without relying on ComboBoxEditor state. */
internal class GoTypedEnvironmentField(private val key: String, suggestions: List<String> = emptyList(),
                                       selectSuggestions: Boolean = false, private val scale: (Int) -> Int = { it }) : JPanel(BorderLayout()) {
    private var originalKey = key
    private val choices = if (selectSuggestions) suggestions.distinct() else emptyList()
    private val mode = JComboBox(arrayOf("Inherit", "Value", "Unset"))
    private val preset = JComboBox((choices + "Custom…").toTypedArray())
    private val value = JTextField(20).apply {
        if (suggestions.isNotEmpty()) toolTipText = "Examples: ${suggestions.joinToString(", ")}"
        accessibleContext.accessibleName = "$key value"
    }
    private val input: javax.swing.JComponent = if (choices.isEmpty()) value else GoAdaptivePair(preset, value, gap = { scale(6) }, minimumSecond = { scale(96) }, naturalFirst = true)
    private val inherited = javax.swing.JLabel().apply { putClientProperty("html.disable", true) }
    private val cards = JPanel(java.awt.CardLayout()).apply { add(input, "value"); add(inherited, "inherited") }
    private var inheritedPreview = "Go default (not observed)"
    fun setInheritedPreview(text: String) { inheritedPreview = text; updateControls() }
    init {
        mode.accessibleContext.accessibleName = "$key input mode"
        preset.accessibleContext.accessibleName = "$key preset"
        add(GoAdaptivePair(mode, cards, gap = { scale(6) }, minimumSecond = { scale(96) }, naturalFirst = true), BorderLayout.CENTER)
        preset.selectedIndex = choices.size
        mode.addActionListener { updateControls() }
        preset.addActionListener { updateControls() }
        updateControls()
    }
    private fun updateControls() {
        val active = mode.selectedIndex == 1
        inherited.text = if (mode.selectedIndex == 2) "Remove inherited variable" else inheritedPreview
        inherited.toolTipText = inherited.text
        inherited.foreground = javax.swing.UIManager.getColor("Label.foreground") ?: inherited.foreground
        (cards.layout as java.awt.CardLayout).show(cards, if (active) "value" else "inherited")
        preset.isEnabled = active
        preset.isVisible = active && choices.isNotEmpty()
        value.isVisible = active && (choices.isEmpty() || preset.selectedIndex == choices.size)
        value.isEnabled = value.isVisible
        revalidate(); repaint()
    }
    fun reset(env: Map<String, String?>) {
        val entry = env.entries.firstOrNull { GoHost.current().key(it.key) == key }
        originalKey = entry?.key ?: key
        mode.selectedIndex = if (entry == null) 0 else if (entry.value == null) 2 else 1
        value.text = entry?.value.orEmpty()
        preset.selectedIndex = choices.indexOf(entry?.value).takeIf { it >= 0 } ?: choices.size
        updateControls()
    }
    fun onChanged(callback: () -> Unit) {
        mode.addActionListener { callback() }; preset.addActionListener { callback() }
        value.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = callback()
        })
    }
    fun read(): Map<String, String?> = when (mode.selectedIndex) {
        0 -> emptyMap()
        2 -> mapOf(originalKey to null)
        else -> mapOf(originalKey to (choices.getOrNull(preset.selectedIndex) ?: value.text))
    }
}

internal const val GO_TOOLCHAIN_HELP = "Inherit lower layer, reset to Go default, or select a Go toolchain policy. Use Custom for a version or other explicit policy."
internal class GoToolchainField(private val scale: (Int) -> Int = { it }) : JPanel(BorderLayout()) {
    private val policies = listOf("", "inherit", "local", "auto", "path")
    private val mode = JComboBox(arrayOf("Inherit lower layer", "Go default", "local", "auto", "path", "Custom…"))
    private val custom = JTextField(16).apply {
        toolTipText = "For example: go1.27.5+auto"
        accessibleContext.accessibleName = "Custom Go toolchain policy"
    }
    init {
        toolTipText = GO_TOOLCHAIN_HELP
        mode.toolTipText = GO_TOOLCHAIN_HELP
        mode.accessibleContext.accessibleName = "Go toolchain policy"
        add(GoAdaptivePair(mode, custom, gap = { scale(6) }, minimumSecond = { scale(96) }), BorderLayout.CENTER)
        mode.addActionListener { updateCustom() }
        updateCustom()
    }
    val focusTarget: javax.swing.JComponent get() = if (custom.isVisible) custom else mode
    private fun updateCustom() {
        val active = mode.selectedIndex == policies.size
        custom.isEnabled = active
        custom.isVisible = active
        revalidate()
        repaint()
    }
    fun onChanged(callback: () -> Unit) {
        mode.addActionListener { callback() }
        custom.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = callback()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = callback()
        })
    }
    var text: String
        get() = policies.getOrNull(mode.selectedIndex) ?: custom.text.trim().also {
            require(it.isNotBlank() && (it == "inherit" || goToolchainPolicyValid(it))) { "Enter a valid custom Go toolchain policy" }
        }
        set(value) {
            val index = policies.indexOf(value)
            custom.text = if (index < 0) value else ""
            mode.selectedIndex = if (index < 0) policies.size else index
            updateCustom()
        }
}

/** The native wizard can give its grid more width than the viewport.
 * Fit only our content. Measure wrapping at the same width we lay out,
 * independent of the current horizontal scroll position. */
internal class GoWizardCell(private val field: javax.swing.JComponent, private val scale: (Int) -> Int = { it },
                            private val widthFloor: () -> Int = { 0 }) : JPanel(BorderLayout()) {
    private var laidOutWidth = -1
    init {
        isOpaque = false
        add(field, BorderLayout.CENTER)
        addHierarchyBoundsListener(object : java.awt.event.HierarchyBoundsAdapter() {
            override fun ancestorResized(e: java.awt.event.HierarchyEvent) {
                if (e.changed is javax.swing.JViewport && fittedWidth() != laidOutWidth) revalidate()
            }
        })
    }

    private fun fittedWidth(): Int {
        val viewport = generateSequence(parent) { it.parent }.filterIsInstance<javax.swing.JViewport>().firstOrNull()
            ?: return width
        val view = viewport.view ?: return width
        val extent = viewport.extentSize.width
        if (extent <= 0 || width <= 0) return width
        val left = javax.swing.SwingUtilities.convertPoint(this, 0, 0, view).x.coerceAtLeast(0)
        val available = extent - left - scale(6)
        return minOf(width, maxOf(widthFloor(), field.minimumSize.width, available))
    }

    override fun doLayout() {
        val actual = fittedWidth()
        field.setBounds(0, 0, actual, height)
        if (laidOutWidth != actual) {
            laidOutWidth = actual
            revalidate()
        }
    }

    private fun measured(minimum: Boolean): java.awt.Dimension {
        val lower = maxOf(field.minimumSize.width, widthFloor())
        val request = maxOf(lower, scale(220))
        val available = fittedWidth().takeIf { it > 0 } ?: request
        return java.awt.Dimension(if (minimum) lower else request, goPreferredAtWidth(field, available).height)
    }
    override fun getPreferredSize() = measured(false)
    override fun getMinimumSize() = measured(true)
}

/** Secondary actions must keep their native preferred width, even when stacked. */
internal class GoValueAction(private val value: javax.swing.JComponent, private val action: javax.swing.JComponent,
                             private val scale: (Int) -> Int = { it },
                             private val actionPreferred: () -> java.awt.Dimension = { action.preferredSize }) : JPanel(), GoWidthAware {
    private fun gap() = scale(6)
    private fun actionWidth() = actionPreferred().width
    private fun stacked(width: Int) = value.isVisible && action.isVisible && width < maxOf(scale(120), value.minimumSize.width,
        if (value is JComboBox<*>) value.preferredSize.width else 0) + gap() + actionWidth()
    override fun preferredAtWidth(width: Int): java.awt.Dimension {
        val a = if (action.isVisible) goPreferredAtWidth(action, minOf(width, actionWidth())).height else 0
        val v = if (value.isVisible) goPreferredAtWidth(value, if (stacked(width) || !action.isVisible) width else (width - actionWidth() - gap()).coerceAtLeast(0)).height else 0
        return java.awt.Dimension(width, if (stacked(width)) v + gap() + a else maxOf(v, a))
    }
    init {
        isOpaque = false
        add(value); add(action)
        layout = object : java.awt.LayoutManager {
            override fun addLayoutComponent(name: String?, comp: java.awt.Component?) = Unit
            override fun removeLayoutComponent(comp: java.awt.Component?) = Unit
            override fun preferredLayoutSize(parent: java.awt.Container): java.awt.Dimension {
                val width = (if (value.isVisible) value.preferredSize.width else 0) + (if (action.isVisible) actionWidth() else 0) + if (value.isVisible && action.isVisible) gap() else 0
                return preferredAtWidth(width)
            }
            override fun minimumLayoutSize(parent: java.awt.Container) = preferredAtWidth(maxOf(if (value.isVisible) value.minimumSize.width else 0, if (action.isVisible) action.minimumSize.width else 0))
            override fun layoutContainer(parent: java.awt.Container) {
                val width = parent.width.coerceAtLeast(0)
                val stack = stacked(width)
                // FlowLayout tests the next component before adding its gap.
                // Give a wrapped action group the width of its measured lines.
                val limit = if (action.isVisible) minOf(width, actionWidth()) else 0
                val actionSize = if (action.isVisible) goPreferredAtWidth(action, limit) else java.awt.Dimension()
                val aw = if (stack) minOf(limit, actionSize.width) else limit
                val vw = if (stack || !action.isVisible) width else (width - aw - gap()).coerceAtLeast(0)
                val vh = if (value.isVisible) goPreferredAtWidth(value, vw).height else 0
                val ah = actionSize.height
                if (value.isVisible) value.setBounds(0, if (!stack) maxOf(0, (ah - vh) / 2) else 0, vw, vh)
                if (action.isVisible) action.setBounds(if (stack || !value.isVisible) 0 else width - aw, if (stack) vh + gap() else maxOf(0, (vh - ah) / 2), aw, ah)
            }
        }
    }
}
