package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurableProvider
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import javax.swing.*
import java.awt.BorderLayout

internal fun goProjectStructureAvailable(project: Project): Boolean =
    !project.isDisposed && !project.isDefault && isLocalProject(project) && isGoProject(project)

class GoProjectConfigurableProvider(private val project: Project) : ConfigurableProvider() {
    override fun canCreateConfigurable() = goProjectStructureAvailable(project)
    override fun createConfigurable(): Configurable? = if (canCreateConfigurable()) GoProjectConfigurable(project) else null
}

class GoProjectStructureAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let(::goProjectStructureAvailable) == true
    }
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.takeIf(::goProjectStructureAvailable)?.let { showGoProjectStructure(it) }
    }
}

internal fun showGoProjectStructure(project: Project, page: String = "Project") {
    if (!goProjectStructureAvailable(project)) return
    val configurable = GoProjectConfigurable(project).apply { initialPage = page }
    ShowSettingsUtil.getInstance().editConfigurable(project, "GoTools.ProjectStructure", configurable, true)
}

/** Measure the widest native row independently of the current list orientation.
 * In compact mode the preferred width of the whole list is a horizontal strip,
 * not the width required by the restored sidebar. */
private fun goProjectNavigationWidth(navigation: JList<String>): Int {
    val cellWidth = navigation.fixedCellWidth.takeIf { it > 0 } ?: (0 until navigation.model.size).maxOfOrNull { index ->
        navigation.cellRenderer.getListCellRendererComponent(navigation, navigation.model.getElementAt(index), index, false, false).preferredSize.width
    } ?: 0
    return cellWidth + navigation.insets.left + navigation.insets.right
}

/** A short sidebar must scroll vertically. A narrow dialog uses the same
 * native list as a single horizontally scrollable row, reserving scrollbar
 * space so the overlay scrollbar cannot cover the navigation labels. */
internal fun goProjectNavigationScroll(navigation: JList<String>): JScrollPane = object : JBScrollPane(navigation) {
    override fun getPreferredSize(): java.awt.Dimension {
        val natural = super.getPreferredSize()
        if (viewport?.view == null) return natural
        if (navigation.layoutOrientation == JList.HORIZONTAL_WRAP) {
            natural.height = navigation.preferredSize.height + (horizontalScrollBar?.preferredSize?.height ?: 0) + insets.top + insets.bottom
        }
        natural.width = goProjectNavigationWidth(navigation) + (verticalScrollBar?.preferredSize?.width ?: 0) + insets.left + insets.right
        return natural
    }
}.apply {
    border = JBUI.Borders.empty(8, 4, 0, 4)
    horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    verticalScrollBarPolicy = JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
}

/** The sidebar must not permanently consume most of a narrow HiDPI dialog.
 * Reflow the existing list above the page before taking away its usable width.
 * The model, selection, listeners, drafts and card hierarchy are not recreated. */
internal class GoProjectNavigationLayout(private val navigation: JList<String>, content: JComponent,
                                         private val minimumPageWidth: () -> Int = { JBUI.scale(180) }) : JPanel(BorderLayout()) {
    private val scroll = goProjectNavigationScroll(navigation)
    private var compact = false
    private val expandedRows = navigation.visibleRowCount
    init {
        add(scroll, BorderLayout.WEST)
        add(content, BorderLayout.CENTER)
    }
    override fun doLayout() {
        val sidebarWidth = goProjectNavigationWidth(navigation) + scroll.verticalScrollBar.preferredSize.width +
            scroll.insets.left + scroll.insets.right
        val available = width - insets.left - insets.right
        val nextCompact = available > 0 && available - sidebarWidth < minimumPageWidth()
        val changed = nextCompact != compact
        if (changed) {
            compact = nextCompact
            navigation.layoutOrientation = if (compact) JList.HORIZONTAL_WRAP else JList.VERTICAL
            navigation.visibleRowCount = if (compact) 1 else expandedRows
            scroll.horizontalScrollBarPolicy = if (compact) JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED else JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            scroll.verticalScrollBarPolicy = if (compact) JScrollPane.VERTICAL_SCROLLBAR_NEVER else JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED
            scroll.border = if (compact) JBUI.Borders.empty(0, 4, 0, 4) else JBUI.Borders.empty(8, 4, 0, 4)
            (layout as BorderLayout).apply {
                removeLayoutComponent(scroll)
                addLayoutComponent(scroll, if (compact) BorderLayout.NORTH else BorderLayout.WEST)
            }
        }
        super.doLayout()
        if (changed) {
            scroll.doLayout()
            scroll.viewport.doLayout()
            scroll.viewport.viewPosition = java.awt.Point(0, 0)
            if (navigation.selectedIndex >= 0) navigation.ensureIndexIsVisible(navigation.selectedIndex)
        }
    }
}

/** One scroll document owns both the draft and observations. Keep actions
 * inside the same viewport: fixed toolbars can consume the whole content area
 * in a narrow HiDPI Settings dialog. The jump does not hide either section. */
internal class GoProjectStructurePage(form: JComponent, private val observed: JComponent, refresh: JButton, caption: String) : JPanel(BorderLayout()) {
    private val toggle = JToggleButton("Go to observations").apply { toolTipText = caption }
    private val body = GoForm().apply {
        border = JBUI.Borders.empty(8)
        full(GoActionPanel().apply { add(toggle); add(refresh) })
        full(form)
        heading(caption)
        full(observed)
        finish()
    }
    private val scroll = goFormScroll(body)
    init {
        add(scroll, BorderLayout.CENTER)
        toggle.addActionListener {
            toggle.text = if (toggle.isSelected) "Go to settings" else "Go to observations"
            if (toggle.isSelected) {
                val top = SwingUtilities.convertPoint(observed, 0, 0, body).y
                val maximum = (body.height - scroll.viewport.extentSize.height).coerceAtLeast(0)
                scroll.viewport.viewPosition = java.awt.Point(0, top.coerceIn(0, maximum))
            } else resetPosition()
        }
    }
    fun resetPosition() { scroll.viewport.viewPosition = java.awt.Point(0, 0) }
    fun showSettings() { toggle.isSelected = false; toggle.text = "Go to observations"; resetPosition() }
}

/** A single Configurable, eight views of one draft. Observations never change the draft.
 * No additional resolver or process is launched by creating the pages. */
class GoProjectConfigurable(private val project: Project) : Configurable {
    internal var initialPage = "Project"
    private var view: GoProjectStructureView? = null
    private var component: JComponent? = null
    override fun getDisplayName() = "Go Project Structure"
    override fun createComponent(): JComponent {
        component?.let { return it }
        val next = GoProjectStructureView(project, initialPage)
        view = next
        return try { next.createComponent().also { component = it } }
        catch (e: Throwable) { disposeUIResources(); throw e }
    }
    override fun isModified() = view?.isModified() == true
    override fun reset() { view?.reset() }
    override fun apply() { view?.apply() }
    override fun disposeUIResources() {
        val old = view; view = null; component = null; old?.disposeUIResources()
    }
}

private class GoProjectStructureView(private val project: Project, private val initialPage: String) : Configurable {
    private val fields = GoProjectDraftFields(project)
    private val catalog = GoGoplsCatalog(project)
    private val options = GoGoplsSettings(fields.advanced, catalog, build = {
        val draft = fields.read(false)
        resolveGoConfiguration(draft.selection.ifBlank { GoSettings.get("go") },
            GoSettings.applicationCoreLayer(), draft.shared, draft.local).packageFlags
    })
    private val analyzers = GoGoplsAnalyzers(fields.advanced, catalog)
    private val registry = GoSdkRegistryEditor(project, fields.sdk)
    private val roots = GoContentRootsEditor(project)
    private val workspaceEditor = GoWorkspaceEditor(project)
    private var baseline: GoProjectCoreDraft? = null
    private val recovery = GoSettingsRecovery(project)
    private var settingsRoot: JPanel? = null
    private var revealError: ((GoDraftValidation) -> Unit)? = null
    private var unsubscribe: (() -> Unit)? = null
    private val projectInfo = GoObservationTable("Context", "Version", "Status", "GOROOT")
    private val modules = GoObservationTable("Module", "Go", "Context", "Status", details = true)
    private val workspace = GoObservationTable("Kind", "Entry", "Location / replacement", details = true)
    private val dependencies = GoObservationTable("Kind", "Module / item", "Version", "Context", details = true)
    private val effectiveBuild = GoObservationTable("Context", "Variable", "Effective", "Input", details = true)
    private val effectiveEnv = GoObservationTable("Context", "Variable", "Effective", "Input", details = true)
    private val sdks = GoObservationTable("Context", "Version", "GOROOT", "Status")
    private val status = GoComment(" ")
    private var lastRenderedObservation: GoProjectSnapshot? = null
    @Volatile private var dependencyRevision = 0L
    private val pendingDependencies = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
    private val dependencyWorker = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun queueDependencies(task: () -> Unit) {
        pendingDependencies.set(task)
        if (!dependencyWorker.compareAndSet(false, true)) return
        com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread {
            do {
                try {
                    while (true) {
                        val next = pendingDependencies.getAndSet(null) ?: break
                        try { next() } catch (e: Exception) {
                            com.intellij.openapi.diagnostic.Logger.getInstance(GoProjectConfigurable::class.java).warn("Go dependency view update failed: ${e.javaClass.simpleName}")
                        }
                    }
                } finally { dependencyWorker.set(false) }
            } while (pendingDependencies.get() != null && dependencyWorker.compareAndSet(false, true))
        }
    }
    override fun getDisplayName() = "Go Project Structure"
    private fun refreshButton() = JButton("Refresh observations").apply {
        toolTipText = "Resolve using saved configuration"
        isEnabled = isDedicatedGoProject(project)
        addActionListener { if (!project.isDisposed) project.getService(GoLibrarySynchronizer::class.java).request(explicit = true) }
    }
    private fun longPage(form: JComponent, observed: JComponent, caption: String): JComponent =
        GoProjectStructurePage(form, observed, refreshButton(), caption)
    override fun createComponent(): JComponent {
        if (!goProjectStructureAvailable(project)) return GoComment("Go Project Structure is available in local Go projects.")
        val root = GoSettingsHost { JBUI.size(850, 560) }.also { settingsRoot = it }
        reset()
        if (recovery.active) return root
        val pages = linkedMapOf(
            "Project" to longPage(GoForm().apply {
                field("Name:", JBLabel(goDisplayText(project.name)).apply { putClientProperty("html.disable", true) })
                field("Project SDK:", fields.sdk)
                field("Toolchain policy:", fields.toolchain, GO_TOOLCHAIN_HELP)
                full(fields.sdkPreview.component)
                full(GoComment("Manage content and excluded roots in Modules.")); finish()
            }, projectInfo, "Effective toolchains"),
            "Modules" to longPage(GoForm().apply {
                full(JBLabel("Content roots and exclusions")); full(roots)
                action(JButton("Attach existing Go module…").apply {
                    isEnabled = isDedicatedGoProject(project)
                    if (!isEnabled) toolTipText = "Content roots are managed by the host in mixed projects"
                    addActionListener { roots.addRoot(requireManifest = true) }
                }); finish()
            }, modules, "Discovered modules"),
            "Workspace" to goFormScroll(GoForm().apply {
                full(fields.workspacePage()); full(workspaceEditor); heading("Workspace observations"); action(refreshButton()); full(workspace); finish()
            }),
            "Dependencies" to longPage(fields.dependenciesPage(), dependencies, "Observations"),
            "Build" to longPage(fields.buildPage(), effectiveBuild, "Effective build environment"),
            "Environment" to longPage(GoForm().apply {
                full(fields.environmentPage()); heading("Additional gopls semantic options (JSON)")
                full(fields.advanced.disclosure()); finish()
            }, effectiveEnv, "Effective environment (masked)"),
            "Analyzers" to goFormScroll(analyzers),
            "gopls" to goFormScroll(options),
            "SDKs" to longPage(GoForm().apply {
                full(registry); heading("Optional tools — Delve"); full(fields.delve); finish()
            }, sdks, "Observed toolchains (not registrations)")
        )
        val navigationModel = DefaultListModel<String>().apply { pages.keys.forEach { addElement(it) } }
        val navigation = com.intellij.ui.components.JBList<String>(navigationModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            visibleRowCount = pages.size
            cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<String>() {
                override fun customizeCellRenderer(list: JList<out String>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    if (value == null) return
                    icon = when (value) {
                        "Project" -> GoIcons.PROJECT; "Modules" -> GoIcons.MODULE; "Workspace" -> GoIcons.WORK
                        "Dependencies" -> GoIcons.DEPENDENCY; "Build" -> GoIcons.BUILD; "SDKs" -> GoIcons.SDK
                        else -> GoIcons.TOOL
                    }
                    append(value, com.intellij.ui.SimpleTextAttributes.REGULAR_ATTRIBUTES)
                }
            }
        }
        val layout = java.awt.CardLayout()
        val cards = JPanel(layout).apply { pages.forEach { (name, component) -> add(component, name) } }
        val heading = JBLabel().apply { font = font.deriveFont(java.awt.Font.BOLD, font.size2D + 2f) }
        var firstBuild = true
        navigation.addListSelectionListener { if (!it.valueIsAdjusting) navigation.selectedValue?.let { name ->
            heading.text = name; layout.show(cards, name)
            if (name == "Build" && firstBuild) {
                firstBuild = false
                val page = pages[name] as? GoProjectStructurePage
                SwingUtilities.invokeLater { if (navigation.selectedValue == "Build" && page?.isShowing == true) page.resetPosition() }
            }
        } }
        navigation.setSelectedValue(initialPage.takeIf(pages::containsKey) ?: "Project", true)
        if (initialPage == "Dependencies") {
            var initial = true
            dependencies.onPublished {
                if (initial && navigation.selectedValue == "Dependencies") dependencies.showFirstDiagnostic()
                initial = false
            }
        }
        workspace.onSelection(workspaceEditor::selectEntry)
        workspace.onPublished(workspaceEditor::observationsPublished)
        revealError = { error ->
            navigation.setSelectedValue(error.page, true)
            (pages[error.page] as? GoProjectStructurePage)?.showSettings()
            if (error.field === fields.advanced) fields.advanced.reveal()
            goFocusDraftField(error)
        }
        unsubscribe?.invoke()
        unsubscribe = project.getService(GoLibrarySynchronizer::class.java).observe(::render)
        root.apply {
            add(GoProjectNavigationLayout(navigation, JPanel(BorderLayout()).apply {
                add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    border = JBUI.Borders.empty(10, 12, 4, 12)
                    add(heading, BorderLayout.NORTH); add(status, BorderLayout.CENTER)
                }, BorderLayout.NORTH)
                add(cards, BorderLayout.CENTER)
            }), BorderLayout.CENTER)
        }
        return root
    }
    override fun isModified(): Boolean = if (recovery.active) recovery.modified else baseline?.let { initial ->
        registry.isModified() || roots.isModified() || fields.editing() || runCatching { fields.read() != initial }.getOrDefault(true)
    } ?: false
    override fun reset() {
        if (!goProjectStructureAvailable(project)) return
        if (recovery.active) { recovery.resetDraft(); return }
        try {
            // Decode before mutating any draft or native root editor.
            GoSettings.coreDraft(project)
            roots.reset()
            reloadSettings()
        } catch (e: GoStoredLayerFailure) {
            baseline = null; unsubscribe?.invoke(); unsubscribe = null
            recovery.showFailure(e)
            settingsRoot?.apply { removeAll(); add(recovery, BorderLayout.CENTER); revalidate(); repaint() }
        }
    }
    private fun reloadSettings() {
        val initial = GoSettings.coreDraft(project)
        baseline = initial; fields.reset(initial); analyzers.reset(); options.reset(); registry.reset()
        if (!project.isDisposed) render(project.getService(GoLibrarySynchronizer::class.java).snapshot)
    }
    override fun apply() {
        if (!goProjectStructureAvailable(project)) throw ConfigurationException("Go Project Structure is no longer available for this project.")
        if (recovery.active) { recovery.apply(); return }
        if (!TrustedProjects.isProjectTrusted(project)) throw ConfigurationException("Trust the project before applying Go settings that may execute local tools.")
        val initial = baseline ?: throw ConfigurationException("Reload Go settings before applying")
        analyzers.finishEdit()
        val draft = try {
            fields.read().also { draft ->
                try { checkGoOptions(goOptionsObject(draft.advanced), true, catalog.schema()) }
                catch (e: IllegalArgumentException) { throw GoDraftValidation("Environment", fields.advanced, e) }
            }
        } catch (e: GoDraftValidation) {
            revealError?.invoke(e)
            throw ConfigurationException("${e.page}: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw ConfigurationException(e.message ?: "Invalid Go configuration. Check Build and Environment settings.")
        }
        val applicationSelection = GoSettings.get("go")
        val applicationLayer = GoSettings.applicationCoreLayer()
        val effective = try { resolveGoConfiguration(draft.selection.ifBlank { applicationSelection },
            applicationLayer, draft.shared, draft.local) }
        catch (e: GoConfigurationValidation) {
            val error = fields.validation(e); revealError?.invoke(error)
            throw ConfigurationException("${error.page}: ${error.message}")
        }
        if (effective.selection.isNotBlank() || effective.environment.any { (key, value) -> GoHost.current().key(key) == "GOROOT" && value != null }) {
            var valid = false
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try { valid = GoToolchain.invocation(effective, checkCanceled = { ProgressManager.checkCanceled(); checkGoProjectToolTrust(project) }) != null }
                catch (_: IllegalArgumentException) { valid = false }
                catch (_: java.io.IOException) { valid = false }
            }, "Validate Go SDK and environment", true, project)
            if (!completed) throw ConfigurationException("Go SDK validation canceled.")
            if (!valid) {
                val error = GoDraftValidation("Project", fields.sdk, IllegalArgumentException("The selected local Go SDK is invalid or conflicts with GOROOT."))
                revealError?.invoke(error); throw ConfigurationException("${error.page}: ${error.message}")
            }
        }
        if (GoSettings.get("go") != applicationSelection || GoSettings.applicationCoreLayer() != applicationLayer)
            throw ConfigurationException("Application Go settings changed during validation; Apply again to validate the current settings.")
        if (runCatching { fields.read() }.getOrNull() != draft) throw ConfigurationException("Go settings draft changed during validation; Apply again.")
        if (GoSettings.coreDraft(project) != initial) throw ConfigurationException("Project configuration changed; reload before applying.")
        try { GoSettings.validateProjectCore(project, draft, initial) }
        catch (e: GoConfigurationValidation) {
            val error = fields.validation(e); revealError?.invoke(error)
            throw ConfigurationException("${error.page}: ${error.message}")
        } catch (_: IllegalArgumentException) { throw ConfigurationException("Invalid or concurrently changed Go configuration; reload and check draft.") }
        try { roots.preflight() } catch (e: ConfigurationException) {
            revealError?.invoke(GoDraftValidation("Modules", roots, IllegalArgumentException("Check content roots"))); throw e
        }
        try { registry.preflight(draft.selection) } catch (e: ConfigurationException) {
            revealError?.invoke(GoDraftValidation("SDKs", registry, IllegalArgumentException("Check SDK registrations"))); throw e
        }
        if (!TrustedProjects.isProjectTrusted(project)) throw ConfigurationException("Project trust changed. Go settings were not applied.")
        val stagedRegistry = registry.stage(draft.selection)
        val stagedRoots = try { roots.stage() } catch (e: Exception) { stagedRegistry.dispose(); throw e }
        try {
            if (!TrustedProjects.isProjectTrusted(project)) throw ConfigurationException("Project trust changed. Go settings were not applied.")
            try { stagedRegistry.commit() } catch (e: ConfigurationException) {
                runCatching { project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION) }.onFailure { e.addSuppressed(it) }
                runCatching { reloadSettings() }.onFailure { e.addSuppressed(it) }
                throw e
            }
            val diff = try {
                GoSettings.applyProjectCore(project, draft, initial, publish = false)
            } catch (e: Exception) {
                runCatching { stagedRegistry.restore() }.onFailure { e.addSuppressed(it) }
                val actual = runCatching { GoSettings.coreDraft(project) }.getOrNull()
                val fields = actual?.let { goProjectCommitObservation(initial, draft, it) } ?: "configuration unavailable"
                runCatching { project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION) }.onFailure { e.addSuppressed(it) }
                val registryState = stagedRegistry.observation()
                val recovery = runCatching { reloadSettings() }.isSuccess
                throw ConfigurationException("Go Apply failed. SDK: $registryState; project: $fields. " +
                    if (recovery) "The draft was reloaded from actual values." else "Reload actual values before editing.").apply { addSuppressed(e) }
            }
            try { stagedRoots.commit() } catch (e: GoContentRootsEditor.CommitFailure) {
                runCatching { GoSettings.reconcileProjectCore(project, diff) }.onFailure { e.addSuppressed(it) }
                runCatching { project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONTENT_ROOTS) }.onFailure { e.addSuppressed(it) }
                runCatching { if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).request() }.onFailure { e.addSuppressed(it) }
                val registryState = stagedRegistry.observation()
                // The core and SDK changes are already published. A retry must use the observed models.
                val recovery = roots.reloadAfterFailure()
                val reloaded = runCatching { reloadSettings() }.onFailure { e.addSuppressed(it) }.isSuccess
                throw ConfigurationException("Go settings applied. SDK: $registryState. Native content-root commit failed. " +
                    "Models committed: ${e.committed}/${e.total}. Observed: ${e.observed}. " +
                    "$recovery ${if (reloaded) "Settings reloaded." else "Reload settings before retrying."} No source files were deleted.").apply { addSuppressed(e) }
            }
            try {
                GoSettings.reconcileProjectCore(project, diff)
                if (!diff.launcher && registry.isModified()) refreshGoSdk(project, restart = false, registryOnly = true)
            } catch (e: Exception) {
                runCatching { roots.reloadAfterFailure() }.onFailure { e.addSuppressed(it) }
                val reloaded = runCatching { reloadSettings() }.onFailure { e.addSuppressed(it) }.isSuccess
                throw ConfigurationException("Go settings were committed, but reconciliation failed. " +
                    if (reloaded) "Actual settings reloaded." else "Reload settings before retrying.").apply { addSuppressed(e) }
            }
        } finally { stagedRoots.dispose(); stagedRegistry.dispose() }
        reset()
    }

    override fun disposeUIResources() {
        unsubscribe?.invoke(); unsubscribe = null; options.dispose(); analyzers.dispose(); fields.dispose(); baseline = null; revealError = null; settingsRoot = null; recovery.clear()
        lastRenderedObservation = null; dependencyRevision++; pendingDependencies.set(null)
        listOf(projectInfo, sdks, modules, workspace, effectiveBuild, effectiveEnv, dependencies).forEach { it.dispose() }
    }
    private fun render(snapshot: GoProjectSnapshot) {
        if (project.isDisposed) return
        val owner = settingsRoot ?: return
        val synchronizer = project.getService(GoLibrarySynchronizer::class.java)
        status.text = when {
            snapshot.status == GoResolutionStatus.RESOLVED && synchronizer.packagesCurrent() && snapshot.nativeProjection == GoNativeProjectionStatus.CURRENT -> "Go configuration is up to date."
            snapshot.status == GoResolutionStatus.FAILED -> "Resolution failed. See dependency details."
            else -> "Go observations are not current. Refresh to update."
        }
        status.toolTipText = "Graph: ${snapshot.status} · Packages: ${if (synchronizer.packagesCurrent()) "Current" else "Stale / not observed"} · IDE libraries: ${snapshot.nativeProjection}"
        if (lastRenderedObservation === snapshot) return // package freshness notification only
        lastRenderedObservation = snapshot
        workspaceEditor.observe(snapshot)
        val revision = ++dependencyRevision
        val tables = listOf(projectInfo, sdks, modules, workspace, effectiveBuild, effectiveEnv, dependencies)
        tables.forEach { it.beginObservationUpdate() }
        // Presentation only: Swing's event queue also dispatches inside modal
        // Settings. Never use this path for VFS, PSI or project model writes.
        fun deliver(update: () -> Unit) = SwingUtilities.invokeLater {
            if (!project.isDisposed && settingsRoot === owner && baseline != null && revision == dependencyRevision) update()
        }
        queueDependencies {
            try {
                val contexts = snapshot.contexts.values
                fun path(value: java.nio.file.Path?) = value?.let(::goDisplayNativePath) ?: "Unknown"
                val labels = goContextLabels(contexts.map { it.key })
                fun row(vararg cells: String, detail: String = "", context: java.nio.file.Path? = null, contextColumn: Int = 0, identity: GoObservationKey, lazyDetail: (() -> String)? = null, rawPaths: Map<Int, String> = emptyMap(), detailPaths: Map<String, String> = emptyMap()): GoObservationRow {
                    val visible = cells.toMutableList()
                    val full = if (context == null) emptyMap() else mapOf(contextColumn to path(context))
                    if (context != null) visible[contextColumn] = labels[context] ?: path(context)
                    return GoObservationRow(visible, detail, full, identity, lazyDetail, rawPaths + (context?.let { mapOf(contextColumn to it.toString()) } ?: emptyMap()), detailPaths)
                }
                val toolchains = contexts.map { c -> row(path(c.key), c.toolchain?.version ?: "Unknown", c.status.name, path(c.toolchain?.root), context = c.key, identity = GoObservationKey("toolchain", c.key), rawPaths = c.toolchain?.root?.let { mapOf(3 to it.toString()) }.orEmpty()) }
                val sdkRows = contexts.map { c -> row(path(c.key), c.toolchain?.version ?: "Unknown", path(c.toolchain?.root), c.status.name, context = c.key, identity = GoObservationKey("sdk", c.key), rawPaths = c.toolchain?.root?.let { mapOf(2 to it.toString()) }.orEmpty()) }
                val moduleRows = contexts.flatMap { c ->
                    val observed = c.mainModules.map { m -> row(goDisplayText(m.path), m.goVersion.ifBlank { "Unknown" }, path(c.key), c.status.name,
                        detail = "Directory: ${goDisplayText(m.dir)}\nContext: ${path(c.key)}\nDependencies: ${c.dependencies.size}", context = c.key, contextColumn = 2, identity = GoObservationKey("module", c.key, listOf(goAbsoluteHostPath(m.dir) ?: m.path)), detailPaths = mapOf("Module directory" to m.dir).filterValues { it.isNotBlank() }) }
                    val observedDirs = c.mainModules.mapNotNull { goAbsoluteHostPath(it.dir) }.toSet()
                    observed + c.members.filterNot { it in observedDirs }.map { root -> row(path(root), "Unknown", path(c.key), c.status.name, context = c.key, contextColumn = 2, identity = GoObservationKey("module", c.key, listOf(root)), rawPaths = mapOf(0 to root.toString())) }
                }
                val workspaceRows = contexts.flatMap { c ->
                    listOf(row("Context", path(c.key), c.workspace?.let(::path) ?: "No observed workspace", detail = c.status.name, context = c.key, contextColumn = 1, identity = GoObservationKey("workspace-context", c.key), rawPaths = c.workspace?.let { mapOf(2 to it.toString()) }.orEmpty())) +
                        c.workspaceUses.map { use -> row("Use", goDisplayText(use.diskPath), path(use.root), detail = "Workspace: ${path(c.workspace)}\nOriginal use: ${goDisplayText(use.diskPath)}\nRoot: ${path(use.root)}", identity = GoObservationKey("workspace-use", c.key, listOf(c.workspace, use.diskPath)), rawPaths = mapOf(1 to use.diskPath, 2 to use.root.toString()), detailPaths = c.workspace?.let { mapOf("Workspace" to it.toString()) }.orEmpty()) } +
                        c.workspaceReplacements.map { r -> row("Replace", goDisplayText("${r.oldPath} ${r.oldVersion}"), goDisplayText("${r.newPath} ${r.newVersion}"), detail = "Workspace: ${path(c.workspace)}", identity = GoObservationKey("workspace-replace", c.key, listOf(c.workspace, r.oldPath, r.oldVersion)), rawPaths = if (r.newVersion.isBlank()) mapOf(2 to r.newPath) else emptyMap(), detailPaths = c.workspace?.let { mapOf("Workspace" to it.toString()) }.orEmpty()) }
                }
                fun environmentRows(build: Boolean) = contexts.flatMap { c ->
                    val keys = if (build) GO_BUILD_ENV else (c.effectiveEnvironment.keys + c.environmentInputs.keys).filterNot { it in GO_BUILD_ENV }.toSet()
                    keys.sorted().map { key ->
                        val value = c.effectiveEnvironment[key]
                        val input = c.environmentInputs[key]
                        row(path(c.key), key, goObservedEnvironmentValue(key, value),
                            (input?.origin?.label ?: GoEnvironmentOrigin.UNKNOWN.label) + if (input?.unset == true) " (unset)" else "", context = c.key, identity = GoObservationKey("environment", c.key, listOf(key)))
                    }
                }
                val buildRows = environmentRows(true); val envRows = environmentRows(false)
                val prepared = buildList {
                    for (c in contexts) {
                        add(row("Context", if (c.completeBuildList) "Complete selected build list" else "Incomplete selected build list", "", path(c.key),
                            detail = "${c.status}; vendor=${c.vendorActive}", context = c.key, contextColumn = 3, identity = GoObservationKey("dependency-context", c.key)))
                        for (d in c.dependencies) {
                            val m = d.module
                            add(row(d.source?.name ?: "Unknown source", goDisplayText(m.path), goDisplayText(m.version), path(c.key), lazyDetail = { buildString {
                                appendLine("Status: ${c.status}; ${if (m.indirect) "indirect" else "directness not asserted"}")
                                m.replacement?.let { appendLine("Replacement: ${goDisplayText(it.path)} ${goDisplayText(it.version)}") }
                                appendLine("Root: ${path(d.root)}")
                            } }, context = c.key, contextColumn = 3, identity = GoObservationKey("dependency", c.key, listOf(m.path)), detailPaths = d.root?.let { mapOf("Dependency root" to it.toString()) }.orEmpty()))
                        }
                    }
                    if (snapshot.failure != null) add(row("Status", "Previous observation is stale or unavailable", "", "Project", identity = GoObservationKey("stale", null)))
                    for (group in snapshot.diagnosticReport.groups) add(row("Diagnostic", group.description, "", group.key.context?.let(::path) ?: "Project", detail = buildString {
                        appendLine("Bounded diagnostic facts, not a complete command transcript.")
                        group.occurrences.forEach { occurrence -> appendLine("${occurrence.operation}: ${path(occurrence.directory)} (exit=${occurrence.exitCode ?: "not available"})") }
                    }, context = group.key.context, contextColumn = 3, identity = GoObservationKey("diagnostic", group.key.context, listOf(group.key))))
                    if (snapshot.diagnosticReport.omitted > 0) add(row("Diagnostic", "${snapshot.diagnosticReport.omitted} additional occurrences omitted", "", "Project", identity = GoObservationKey("diagnostic-omitted", null)))
                    val grouped = synchronizer.observedPresentations(snapshot)
                    for (entry in grouped) add(row("Library root", goDisplayText(entry.label), "", path(entry.root.directory), detail = buildString {
                        appendLine("Physical root: ${path(entry.root.directory)}")
                        for (binding in entry.bindings.sortedWith(compareBy({ it.context?.toString() }, { it.source.ordinal }, { it.module?.path }, { it.module?.version })).take(200)) {
                            appendLine("${binding.source}: ${goDisplayText(binding.root.label)}; context=${binding.context?.let(::path) ?: "configured SDK"}")
                            binding.module?.let { appendLine("Module: ${goDisplayText(it.path)} ${goDisplayText(it.version)}") }
                            binding.module?.replacement?.let { appendLine("Replacement: ${goDisplayText(it.path)} ${goDisplayText(it.version)} ${goDisplayText(it.dir)}") }
                        }
                        if (entry.bindings.size > 200) appendLine("… additional bindings omitted")
                    }, identity = GoObservationKey("library", null, listOf(entry.root.directory)), rawPaths = mapOf(3 to entry.root.directory.toString())))
                }.sortedBy { if (it.cells.firstOrNull() in setOf("Status", "Diagnostic")) 0 else 1 }
                deliver {
                    projectInfo.replace(toolchains); sdks.replace(sdkRows); modules.replace(moduleRows); workspace.replace(workspaceRows)
                    effectiveBuild.replace(buildRows); effectiveEnv.replace(envRows)
                    dependencies.rowActions = { key -> goDependencyNavigationActions(project, key, snapshot) }
                    dependencies.replace(prepared)
                    val state = when (snapshot.status) {
                        GoResolutionStatus.RESOLVED -> ""
                        GoResolutionStatus.STALE -> "Stale observations — refresh to update"
                        GoResolutionStatus.FAILED -> "Resolution failed — previous observations may be retained"
                        else -> "Graph: ${snapshot.status}"
                    }
                    tables.forEach { it.observationState(state) }
                }
            } catch (e: Exception) {
                deliver {
                    tables.forEach { it.observationState("Observation update failed — previous entries retained") }
                }
                throw e
            }
        }
    }
}
