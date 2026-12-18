package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import com.mxgraph.layout.hierarchical.mxHierarchicalLayout
import com.mxgraph.model.mxCell
import com.mxgraph.swing.mxGraphComponent
import com.mxgraph.view.mxGraph
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.beans.PropertyChangeListener
import java.nio.file.Path
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.Icon
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager

/** An ephemeral, project-local editor tab. It is not a physical manifest,
 * and must not be indexed, persisted or offered to Go language services. */
internal class GoModuleGraphFile(val manifest: Path, val workspace: Boolean) :
    LightVirtualFile("${manifest.parent?.fileName ?: "Go"} — ${manifest.fileName} Diagram") {
    init { isWritable = false }
}

internal fun openGoModuleGraph(project: Project, manifest: Path, workspace: Boolean) {
    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
    FileDocumentManager.getInstance().saveAllDocuments()
    val manager = FileEditorManager.getInstance(project)
    val existing = manager.openFiles.filterIsInstance<GoModuleGraphFile>()
        .firstOrNull { it.manifest == manifest && it.workspace == workspace }
    if (existing != null) {
        OpenFileDescriptor(project, existing).navigate(true)
        (manager.selectedEditor as? GoModuleGraphEditor)?.takeIf { it.getFile() == existing }?.reload(false)
    } else {
        OpenFileDescriptor(project, GoModuleGraphFile(manifest, workspace)).navigate(true)
    }
}

class GoModuleGraphEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is GoModuleGraphFile
    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        GoModuleGraphEditor(project, file as GoModuleGraphFile)
    override fun getEditorTypeId() = "openide.go.module.diagram"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

private data class DiagramColors(val background: Color, val grid: Color, val fill: String, val foreground: String,
                                 val border: String, val root: String, val font: Font) {
    // Size graph geometry from the font JGraphX actually paints. Scaling
    // the gaps independently with JBUI forced tiny labels on HiDPI.
    val width = 7 * font.size
    val height = 2 * font.size
    val gap = 3 * font.size

    companion object {
        fun capture(): DiagramColors {
            fun color(key: String, fallback: Color) = UIManager.getColor(key) ?: fallback
            fun hex(c: Color) = "#%06x".format(c.rgb and 0xffffff)
            val bg = color("EditorPane.background", color("TextField.background", Color.WHITE))
            val fg = color("Label.foreground", Color.BLACK)
            val selection = color("Link.activeForeground", Color(64, 128, 210))
            val line = Color((bg.red * 3 + fg.red * 5) / 8, (bg.green * 3 + fg.green * 5) / 8,
                (bg.blue * 3 + fg.blue * 5) / 8)
            val font = UIManager.getFont("Label.font") ?: Font("Dialog", Font.PLAIN, JBUI.scale(13))
            val grid = Color((bg.red * 11 + fg.red) / 12, (bg.green * 11 + fg.green) / 12,
                (bg.blue * 11 + fg.blue) / 12)
            return DiagramColors(bg, grid, hex(color("Panel.background", bg)), hex(fg),
                hex(line), hex(selection), font)
        }
    }
}

private data class Diagram(val data: GoModuleGraph, val graph: mxGraph, val vertices: Map<String, Any>)

/** JGraphX is presentation only. Layout and graph-model construction happen
 * off EDT; no Go resolution or source inspection is performed here. */
private fun buildDiagram(data: GoModuleGraph, colors: DiagramColors, check: () -> Unit): Diagram {
    val graph = object : mxGraph() {
        override fun getToolTipForCell(cell: Any?): String? =
            (cell as? mxCell)?.takeIf { it.isVertex }?.value?.let { "Module: $it" }
    }.apply {
        setCellsEditable(false)
        setCellsResizable(false)
        setCellsDeletable(false)
        setCellsCloneable(false)
        setCellsDisconnectable(false)
        setCellsBendable(false)
        setAllowDanglingEdges(false)
        setHtmlLabels(false)
    }
    val parent = graph.defaultParent
    val vertices = linkedMapOf<String, Any>()
    // Deterministic breadth-first layering is also a bounded fallback for
    // large or cyclic graphs; the graph retains all cross/back edges.
    val outgoing = data.edges.groupBy { it.from }
    val levels = linkedMapOf<String, Int>()
    val pending = ArrayDeque<String>()
    for (root in data.roots.sorted()) { levels[root] = 0; pending.add(root) }
    while (pending.isNotEmpty()) {
        check()
        val source = pending.removeFirst()
        for (edge in outgoing[source].orEmpty()) {
            if (edge.to !in levels) {
                levels[edge.to] = requireNotNull(levels[source]) + 1
                pending.add(edge.to)
            }
        }
    }
    val detached = (levels.values.maxOrNull() ?: 0) + 1
    val rows = data.nodes.sorted().groupBy { levels[it] ?: detached }.toSortedMap()
    val maxDepth = rows.keys.maxOrNull() ?: 0
    val fontContext = FontRenderContext(null, true, true)
    graph.model.beginUpdate()
    try {
        for ((depth, row) in rows) {
            var x = colors.gap.toDouble()
            for (id in row) {
                check()
                val root = id in data.roots
                val style = "rounded=0;fillColor=${colors.fill};strokeColor=${if (root) colors.root else colors.border};" +
                    "strokeWidth=${if (root) 2 else 1};fontColor=${colors.foreground};fontSize=${colors.font.size};fontFamily=${colors.font.family};" +
                    "align=left;verticalAlign=middle;spacingLeft=${colors.font.size / 2};overflow=hidden;" +
                    "fontStyle=${if (root) 1 else 0};"
                // The complete identity is always available as the model value,
                // tooltip and search target. Distinct versions never collapse.
                val font = if (root) colors.font.deriveFont(Font.BOLD) else colors.font
                val width = (font.getStringBounds(id, fontContext).width + colors.gap / 2)
                    .coerceIn(colors.width.toDouble(), (colors.width * 16).toDouble())
                vertices[id] = graph.insertVertex(parent, null, id, x,
                    (colors.gap + (maxDepth - depth) * (colors.height + colors.gap)).toDouble(),
                    width, colors.height.toDouble(), style)
                x += width + colors.gap
            }
        }
        for (edge in data.edges) {
            check()
            graph.insertEdge(parent, null, "", vertices.getValue(edge.from), vertices.getValue(edge.to),
                "strokeColor=${colors.border};endArrow=block;endFill=1;rounded=0;edgeStyle=orthogonalEdgeStyle;")
        }
        // Keep the crossing-minimizing hierarchical layout bounded. The
        // fallback above preserves every edge even on much larger graphs.
        if (data.nodes.size <= 250 && data.edges.size <= 1500) {
            check()
            mxHierarchicalLayout(graph, SwingConstants.SOUTH).apply {
                setInterRankCellSpacing(colors.gap.toDouble())
                setIntraCellSpacing(colors.gap.toDouble())
                execute(parent)
            }
        }
        check()
    } finally { graph.model.endUpdate() }
    // SOUTH may put entire ranks above the origin. Normalize before creating
    // the Swing control so even its initial preferred size covers the graph.
    graph.view.validate()
    val bounds = graph.graphBounds
    val margin = colors.gap / 2.0
    graph.view.scaleAndTranslate(1.0, margin - bounds.x, margin - bounds.y)
    return Diagram(data, graph, vertices)
}

internal class GoModuleGraphEditor(private val project: Project, private val graphFile: GoModuleGraphFile) :
    UserDataHolderBase(), FileEditor {
    private val panel = JPanel(BorderLayout())
    private val content = JPanel(BorderLayout())
    private val status = JBLabel("Loading dependency diagram…")
    private val search = JBTextField(20).apply { emptyText.text = "Find module" }
    private val direct = JCheckBox("Direct only")
    private val controls = mutableListOf<JComponent>()
    private var diagram: Diagram? = null
    private var canvas: mxGraphComponent? = null
    private var viewRevision = 0L
    internal var data: GoModuleGraph? = null
        private set
    private var loaded: GoModuleGraph? = null
    @Volatile private var disposed = false
    @Volatile private var generation = 0L
    @Volatile private var indicator: ProgressIndicator? = null

    init {
        panel.name = "Go Module Diagram"
        val toolbar = JPanel(BorderLayout())
        val searchbar = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            border = JBUI.Borders.empty(0, 5, 3, 5)
        }
        val group = DefaultActionGroup()
        fun icon(name: String): Icon = IconLoader.getIcon("/icons/diagram/$name.svg", GoModuleGraphEditor::class.java)
        fun action(text: String, icon: Icon, always: Boolean = false, perform: () -> Unit) {
            group.add(object : DumbAwareAction(text, text, icon) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = !disposed && (always || canvas != null)
                }
                override fun actionPerformed(e: AnActionEvent) = perform()
            })
        }
        action("Zoom In", icon("zoomIn")) { zoom(1.2) }
        action("Zoom Out", icon("zoomOut")) { zoom(1.0 / 1.2) }
        action("Actual Size", icon("actualSize")) { positionGraph(requestedScale = 1.0) }
        action("Fit Content", icon("fitContent")) { positionGraph() }
        group.addSeparator()
        action("Refresh", AllIcons.Actions.Refresh, true) { reload() }
        val native = ActionManager.getInstance().createActionToolbar("GoModuleDiagram", group, true)
        native.setTargetComponent(panel)
        toolbar.add(native.component, BorderLayout.CENTER)
        controls.add(direct.apply {
            addActionListener { loaded?.let { render(it) } }
            toolbar.add(this, BorderLayout.EAST)
        })
        controls.add(search.apply {
            addActionListener { findNext() }
            searchbar.add(this, BorderLayout.CENTER)
        })
        controls.add(JButton("Find Next").apply {
            addActionListener { findNext() }
            searchbar.add(this, BorderLayout.EAST)
        })
        panel.add(JPanel(BorderLayout()).apply {
            add(toolbar, BorderLayout.NORTH)
            add(searchbar, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        panel.add(content, BorderLayout.CENTER)
        panel.add(status.apply { border = JBUI.Borders.empty(5, 8) }, BorderLayout.SOUTH)
        for (modifier in listOf(InputEvent.CTRL_DOWN_MASK, InputEvent.META_DOWN_MASK)) {
            panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_F, modifier), "findGoModule")
        }
        panel.actionMap.put("findGoModule", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                if (search.isEnabled) { search.requestFocusInWindow(); search.selectAll() }
            }
        })
        controls.forEach { it.isEnabled = false }
        SwingUtilities.invokeLater {
            if (!disposed && !project.isDisposed && generation == 0L) reload(false)
        }
    }

    private fun setLoading(message: String) {
        status.text = message
        controls.forEach { it.isEnabled = false }
        data = null
        diagram = null
        canvas = null
        content.removeAll()
        content.revalidate(); content.repaint()
    }

    fun reload(save: Boolean = true) {
        if (disposed || project.isDisposed) return
        if (!TrustedProjects.isProjectTrusted(project)) {
            generation++
            indicator?.cancel()
            loaded = null
            setLoading("A trusted local Go project is required."); return
        }
        if (save) FileDocumentManager.getInstance().saveAllDocuments()
        loaded = null
        direct.isSelected = false
        start(null)
    }

    private fun render(model: GoModuleGraph) = start(model)

    private fun start(model: GoModuleGraph?) {
        val token = ++generation
        indicator?.cancel()
        setLoading(if (model == null) "Loading dependency diagram…" else "Arranging dependency diagram…")
        val colors = DiagramColors.capture()
        val directOnly = direct.isSelected
        object : Task.Backgroundable(project, "Go Module Diagram", true) {
            private var complete: Diagram? = null
            private var full: GoModuleGraph? = null
            private var error: String? = null
            override fun run(progress: ProgressIndicator) {
                if (token != generation || disposed) throw ProcessCanceledException()
                indicator = progress
                val check = {
                    progress.checkCanceled()
                    if (disposed || token != generation || project.isDisposed) throw ProcessCanceledException()
                    checkGoProjectToolTrust(project)
                }
                try {
                    check()
                    val source = model ?: loadGoModuleGraph(project, graphFile.manifest, graphFile.workspace, check)
                    full = source
                    complete = buildDiagram(if (directOnly) source.direct() else source, colors, check)
                } catch (e: ProcessCanceledException) { throw e }
                catch (_: GoGraphLimitException) {
                    check()
                    error = "The diagram exceeds 2000 modules or 12000 requirements. Use go mod graph for the complete text."
                }
                catch (_: Exception) {
                    check()
                    error = "Could not load the Go dependency diagram. Check the selected Go context."
                }
            }

            override fun onSuccess() {
                if (disposed || project.isDisposed || token != generation) return
                indicator = null
                if (!TrustedProjects.isProjectTrusted(project)) {
                    setLoading("A trusted local Go project is required."); return
                }
                val result = complete
                if (result == null) {
                    setLoading(error ?: "Could not load the Go dependency diagram.")
                    // Retain the full model so an unsuccessful presentation can
                    // be refreshed explicitly, without publishing partial data.
                    return
                }
                loaded = full
                showDiagram(result, colors)
            }

            override fun onCancel() {
                if (!disposed && !project.isDisposed && token == generation) {
                    indicator = null
                    setLoading("Dependency diagram canceled. Use Refresh to try again.")
                }
            }
        }.queue()
    }

    private fun showDiagram(result: Diagram, colors: DiagramColors) {
        diagram = result
        data = result.data
        val view = mxGraphComponent(result.graph).apply {
            name = "Go Module Graph Canvas"
            setConnectable(false)
            setImportEnabled(false)
            setExportEnabled(false)
            setToolTips(true)
            setPanning(true)
            setAntiAlias(true)
            setTextAntiAlias(true)
            setGridColor(colors.grid)
            setGridStyle(mxGraphComponent.GRID_STYLE_LINE)
            setGridVisible(true)
            setDragEnabled(false)
            border = JBUI.Borders.empty()
            viewport.background = colors.background
            graphControl.background = colors.background
            graphControl.addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    val cell = getCellAt(e.x, e.y) as? mxCell ?: return
                    if (!cell.isVertex) return
                    val id = cell.value as? String ?: return
                    status.text = "Module: $id"
                    if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) navigate(id)
                }
            })
            graphControl.addMouseWheelListener { e ->
                if (e.isControlDown || e.isMetaDown) {
                    zoom(Math.pow(1.2, -e.preciseWheelRotation)); e.consume()
                }
            }
        }
        canvas = view
        content.removeAll()
        content.add(view, BorderLayout.CENTER)
        content.revalidate(); content.repaint()
        controls.forEach { it.isEnabled = true }
        status.text = "${result.data.nodes.size} modules · ${result.data.edges.size} requirements — double-click a module to navigate"
        // The editor can be attached before its first non-zero viewport layout.
        // Fit once, then leave subsequent zoom and scroll changes to the user.
        val firstLayout = object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                val size = view.viewport.extentSize
                if (size.width <= 0 || size.height <= 0) return
                view.viewport.removeComponentListener(this)
                if (!disposed && canvas === view) positionGraph(initial = true)
            }
        }
        view.viewport.addComponentListener(firstLayout)
        if (view.viewport.width > 0 && view.viewport.height > 0) {
            view.viewport.removeComponentListener(firstLayout)
            positionGraph(initial = true)
        }
    }

    private fun zoom(factor: Double) {
        val view = canvas ?: return
        val scale = view.graph.view.scale
        positionGraph(requestedScale = (scale * factor).coerceIn(0.08, 3.0))
    }

    /** Null scale means Fit Content. The SOUTH layout can have negative Y.
     * mxGraphComponent.zoomTo resets translation outside page mode, so set
     * scale and origin together for every operation, including search. */
    private fun positionGraph(requestedScale: Double? = null, initial: Boolean = false, target: Any? = null) {
        val view = canvas ?: return
        val transform = view.graph.view
        val bounds = view.graph.graphBounds
        val extent = view.viewport.extentSize
        if (bounds.width <= 0 || bounds.height <= 0 || extent.width <= 0 || extent.height <= 0) return
        // Bounds include the previous scale and translation. Undo both so
        // repeated fits and fits after scrolling always use model coordinates.
        val width = bounds.width / transform.scale
        val height = bounds.height / transform.scale
        val x = bounds.x / transform.scale - transform.translate.x
        val y = bounds.y / transform.scale - transform.translate.y
        val margin = status.font.size.toDouble()
        val overview = minOf((extent.width - 2 * margin) / width, (extent.height - 2 * margin) / height)
            .coerceIn(0.08, 1.0)
        // Open a large diagram at a readable scale next to a main module.
        // Explicit Fit Content is still allowed to show a smaller overview.
        val focusRoot = initial && overview < 0.9
        val scale = requestedScale ?: if (focusRoot) 1.0 else overview
        val left = maxOf(margin, (extent.width - width * scale) / 2)
        val top = maxOf(margin, (extent.height - height * scale) / 2)
        // Keep the viewport center on the same part of a scrollable graph.
        val rect = view.viewport.viewRect
        val ratio = scale / transform.scale
        val centerX = left + (rect.centerX - bounds.x) * ratio
        val centerY = top + (rect.centerY - bounds.y) * ratio
        val focus = if (focusRoot) diagram?.let { it.vertices.getValue(it.data.roots.first()) } else target
        val revision = ++viewRevision
        transform.scaleAndTranslate(scale, left / scale - x, top / scale - y)
        view.graphControl.revalidate()
        view.graphControl.repaint()
        // The scroll range changes during Swing layout. Only the newest
        // operation on the current canvas may move the viewport afterwards.
        SwingUtilities.invokeLater {
            if (disposed || canvas !== view || revision != viewRevision) return@invokeLater
            val viewport = view.viewport
            if (focus != null) {
                view.scrollCellToVisible(focus, true)
            } else if (requestedScale != null) {
                val size = viewport.viewSize
                val area = viewport.extentSize
                viewport.viewPosition = java.awt.Point(
                    (centerX - area.width / 2.0).toInt().coerceIn(0, maxOf(0, size.width - area.width)),
                    (centerY - area.height / 2.0).toInt().coerceIn(0, maxOf(0, size.height - area.height)))
            } else {
                viewport.viewPosition = java.awt.Point()
            }
        }
    }

    private fun findNext() {
        val result = diagram ?: return
        val view = canvas ?: return
        val query = search.text.trim()
        if (query.isEmpty()) return
        val matches = result.vertices.filterKeys { it.contains(query, ignoreCase = true) }.entries.toList()
        if (matches.isEmpty()) { status.text = "No matching modules"; return }
        val index = matches.indexOfFirst { it.value == result.graph.selectionCell }
        val match = matches[(index + 1) % matches.size]
        result.graph.setSelectionCell(match.value)
        val scale = view.graph.view.scale
        positionGraph(requestedScale = if (scale < 0.9) 1.0 else scale, target = match.value)
        status.text = "${(index + 1) % matches.size + 1}/${matches.size} — ${match.key}"
    }

    /** Only navigate to a matching current observation, never to a synthesized
     * path in the module cache or a different selected MVS version. */
    private fun navigate(id: String) {
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
        val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return
        val snapshot = sync.snapshot
        if (!sync.packagesCurrent()) { status.text = "Dependency observations are not current. Refresh and retry."; return }
        val context = snapshot.currentContexts.singleOrNull { c ->
            if (graphFile.workspace) c.workspace == graphFile.manifest
            else c.members.any { it.resolve("go.mod") == graphFile.manifest }
        }
        if (context != null) {
            val main = context.mainModules.singleOrNull { it.path == id && it.main }
            val directory = main?.dir?.let(::goAbsoluteHostPath)
            if (directory != null && directory in context.members) {
                val file = LocalFileSystem.getInstance().findFileByNioFile(directory.resolve("go.mod"))
                if (file != null && file.isValid && file.fileType == GoManifestFileType) {
                    OpenFileDescriptor(project, file).navigate(true)
                    return
                }
            }
        }
        val dependency = context?.dependencies?.singleOrNull { d -> "${d.module.path}@${d.module.version}" == id }
        if (context == null || dependency == null) {
            status.text = "No current source observation for $id"; return
        }
        val actions = goDependencyNavigationActions(project,
            GoObservationKey("dependency", context.key, listOf(dependency.module.path)), snapshot)
        val open = actions.firstOrNull { it.first == "Open dependency go.mod" }
            ?: actions.firstOrNull { it.first == "Show dependency sources" }
        if (open == null) status.text = "No current source observation for $id" else open.second()
    }

    override fun getFile(): VirtualFile = graphFile
    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = search
    override fun getName() = "Go Module Diagram"
    override fun setState(state: FileEditorState) {}
    override fun isModified() = false
    override fun isValid() = !disposed && graphFile.isValid
    override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
    override fun removePropertyChangeListener(listener: PropertyChangeListener) {}
    override fun dispose() {
        disposed = true
        generation++
        indicator?.cancel()
        indicator = null
        loaded = null; data = null; diagram = null; canvas = null
        content.removeAll()
    }
}
