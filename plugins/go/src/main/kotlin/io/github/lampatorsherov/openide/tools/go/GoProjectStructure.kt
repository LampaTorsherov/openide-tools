package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.Configurable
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

class GoProjectStructureAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let { isLocalProject(it) && isGoProject(it) } == true
    }
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.takeIf { !it.isDisposed && isLocalProject(it) && isGoProject(it) }?.let { showGoProjectStructure(it) }
    }
}

internal fun showGoProjectStructure(project: Project, page: String = "Project") {
    val configurable = GoProjectConfigurable(project).apply { initialPage = page }
    ShowSettingsUtil.getInstance().editConfigurable(project, "GoTools.ProjectStructure", configurable, true)
}

/** A single Configurable, seven views of one draft. Observations never change the draft.
 * No additional resolver or process is launched by creating the pages. */
class GoProjectConfigurable(private val project: Project) : Configurable {
    internal var initialPage = "Project"
    private val fields = GoProjectDraftFields(project)
    private val registry = GoSdkRegistryEditor(project, fields.sdk)
    private val roots = GoContentRootsEditor(project)
    private val workspaceEditor = GoWorkspaceEditor(project)
    private var baseline: GoProjectCoreDraft? = null
    private var unsubscribe: (() -> Unit)? = null
    private val projectInfo = GoObservationTable("Context", "Version", "Status", "GOROOT")
    private val modules = GoObservationTable("Module", "Go", "Context", "Status", details = true)
    private val workspace = GoObservationTable("Kind", "Entry", "Location / replacement", details = true)
    private val dependencies = GoObservationTable("Kind", "Module / item", "Version", "Context", details = true)
    private val effectiveBuild = GoObservationTable("Context", "Variable", "Effective", "Input")
    private val effectiveEnv = GoObservationTable("Context", "Variable", "Effective", "Input")
    private val sdks = GoObservationTable("Context", "Version", "GOROOT", "Status")
    private val status = JBLabel(" ")
    private var dependencyPage = 0
    private var dependencyRows = emptyList<GoObservationRow>()
    private val dependencyPageLabel = JBLabel(" ")
    private val previousDependencies = JButton("Previous")
    private val nextDependencies = JButton("Next")
    private fun dependencyNavigation(): JComponent = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
        previousDependencies.addActionListener { if (dependencyPage > 0) { dependencyPage--; renderDependencyPage() } }
        nextDependencies.addActionListener { if ((dependencyPage + 1) * 100 < dependencyRows.size) { dependencyPage++; renderDependencyPage() } }
        add(previousDependencies); add(dependencyPageLabel); add(nextDependencies)
        add(JButton("Refresh").apply {
            toolTipText = "Resolve dependencies using saved configuration"
            isEnabled = isDedicatedGoProject(project)
            addActionListener { if (!project.isDisposed) project.getService(GoLibrarySynchronizer::class.java).request(explicit = true) }
        })
    }
    private fun renderDependencyPage() {
        val page = goObservationPage(dependencyRows, dependencyPage, 100)
        dependencyPage = page.index
        dependencies.replace(page.items)
        dependencyPageLabel.text = "${page.index + 1} / ${page.count} (${dependencyRows.size} entries)"
        previousDependencies.isEnabled = page.index > 0
        nextDependencies.isEnabled = page.index + 1 < page.count
    }
    override fun getDisplayName() = "Go Project Structure"
    private fun section(name: String, component: JComponent): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JBLabel(name).apply { font = font.deriveFont(java.awt.Font.BOLD) }, BorderLayout.NORTH)
        add(component, BorderLayout.CENTER)
    }
    private fun page(form: JComponent, observed: JComponent, caption: String, extra: JComponent? = null): JComponent = JPanel(BorderLayout(0, JBUI.scale(12))).apply {
        border = JBUI.Borders.empty(12)
        add(form, BorderLayout.NORTH)
        add(section(caption, observed), BorderLayout.CENTER)
        if (extra != null) add(extra, BorderLayout.SOUTH)
    }
    private fun longPage(form: JComponent, observed: JComponent, caption: String): JComponent = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(12)
        val scroll = JBScrollPane(form).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER }
        // Editing and inspection each get the full available height. Do not nest
        // independently scrolling views in an unthemed Swing splitter.
        add(JTabbedPane().apply {
            addTab("Settings", scroll)
            addTab(caption, observed)
        }, BorderLayout.CENTER)
    }
    override fun createComponent(): JComponent {
        reset()
        val pages = linkedMapOf(
            "Project" to page(GoForm().apply {
                field("Name:", JBLabel(goDisplayText(project.name)).apply { putClientProperty("html.disable", true) })
                field("Project SDK:", fields.sdk)
                field("Toolchain policy:", fields.toolchain, GO_TOOLCHAIN_HELP)
                full(JBLabel("Manage content and excluded roots in Modules.")); finish()
            }, projectInfo, "Effective toolchains"),
            "Modules" to page(GoForm().apply {
                full(JBLabel("Content roots and exclusions")); full(roots)
                action(JButton("Attach existing Go module…").apply {
                    isEnabled = isDedicatedGoProject(project)
                    addActionListener { roots.addRoot(requireManifest = true) }
                }); finish()
            }, modules, "Discovered modules"),
            "Workspace" to page(GoForm().apply { full(fields.workspacePage()); full(workspaceEditor); finish() }, workspace, "Saved workspace"),
            "Dependencies" to page(fields.dependenciesPage(), dependencies, "Selected modules, library roots and diagnostics", dependencyNavigation()),
            "Build" to longPage(fields.buildPage(), effectiveBuild, "Effective build environment"),
            "Environment" to longPage(GoForm().apply {
                full(fields.environmentPage()); heading("Additional gopls semantic options (JSON)")
                full(JBScrollPane(fields.advanced)); finish()
            }, effectiveEnv, "Effective environment (masked)"),
            "SDKs" to page(GoForm().apply {
                full(registry); heading("Optional tools"); field("Delve executable:", fields.delve); finish()
            }, sdks, "Observed toolchains (not registrations)")
        )
        val navigationModel = DefaultListModel<String>().apply { pages.keys.forEach { addElement(it) } }
        val navigation = com.intellij.ui.components.JBList<String>(navigationModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            visibleRowCount = pages.size
            fixedCellHeight = JBUI.scale(28)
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
        navigation.addListSelectionListener { if (!it.valueIsAdjusting) navigation.selectedValue?.let { name -> heading.text = name; layout.show(cards, name) } }
        navigation.setSelectedValue(initialPage.takeIf(pages::containsKey) ?: "Project", true)
        unsubscribe?.invoke()
        unsubscribe = project.getService(GoLibrarySynchronizer::class.java).observe(::render)
        return JPanel(BorderLayout()).apply {
            add(JBScrollPane(navigation).apply { preferredSize = JBUI.size(160, 360) }, BorderLayout.WEST)
            add(JPanel(BorderLayout()).apply {
                add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    border = JBUI.Borders.empty(10, 12, 4, 12)
                    add(heading, BorderLayout.WEST); add(status, BorderLayout.EAST)
                }, BorderLayout.NORTH)
                add(cards, BorderLayout.CENTER)
            }, BorderLayout.CENTER)
            preferredSize = JBUI.size(850, 560)
        }
    }
    override fun isModified(): Boolean = baseline?.let { initial ->
        registry.isModified() || roots.isModified() || fields.editing() || runCatching { fields.read() != initial }.getOrDefault(true)
    } ?: false
    override fun reset() {
        roots.reset()
        reloadSettings()
    }
    private fun reloadSettings() {
        val initial = ProbeSettings.coreDraft(project)
        baseline = initial; fields.reset(initial); registry.reset()
        if (!project.isDisposed) render(project.getService(GoLibrarySynchronizer::class.java).snapshot)
    }
    override fun apply() {
        val initial = baseline ?: throw ConfigurationException("Reload Go settings before applying")
        val draft = try { fields.read() } catch (_: IllegalArgumentException) {
            throw ConfigurationException("Invalid Go configuration. Check environment ownership, flags and semantic options.")
        }
        val effective = try { resolveGoConfiguration(draft.selection.ifBlank { ProbeSettings.get("go") },
            ProbeSettings.applicationCoreLayer(), draft.shared, draft.local) }
        catch (_: IllegalArgumentException) { throw ConfigurationException("Invalid Go configuration.") }
        if (effective.selection.isNotBlank() || effective.environment.any { (key, value) -> GoHost.current().key(key) == "GOROOT" && value != null }) {
            var valid = false
            val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                try { valid = GoToolchain.invocation(effective, checkCanceled = { ProgressManager.checkCanceled() }) != null }
                catch (_: IllegalArgumentException) { valid = false }
                catch (_: java.io.IOException) { valid = false }
            }, "Validate Go SDK and environment", true, project)
            if (!completed || !valid) throw ConfigurationException("The selected local Go SDK is invalid or conflicts with GOROOT.")
        }
        if (ProbeSettings.coreDraft(project) != initial) throw ConfigurationException("Project configuration changed; reload before applying.")
        try { ProbeSettings.validateProjectCore(project, draft, initial) }
        catch (_: IllegalArgumentException) { throw ConfigurationException("Invalid or concurrently changed Go configuration; reload and check draft.") }
        roots.preflight()
        registry.preflight(draft.selection)
        val stagedRegistry = registry.stage(draft.selection)
        val stagedRoots = try { roots.stage() } catch (e: Exception) { stagedRegistry.dispose(); throw e }
        try {
            try { stagedRegistry.commit() } catch (e: ConfigurationException) {
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
                throw e
            }
            val diff = try {
                ProbeSettings.applyProjectCore(project, draft, initial, publish = false)
            } catch (_: Exception) {
                runCatching { stagedRegistry.restore() }
                val actual = runCatching { ProbeSettings.coreDraft(project) }.getOrNull()
                val fields = actual?.let { goProjectCommitObservation(initial, draft, it) } ?: "configuration unavailable"
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONFIGURATION)
                throw ConfigurationException("Go Apply failed. SDK: ${stagedRegistry.observation()}; project: $fields. Reload actual values before editing.")
            }
            try { stagedRoots.commit() } catch (e: GoContentRootsEditor.CommitFailure) {
                ProbeSettings.reconcileProjectCore(project, diff)
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONTENT_ROOTS)
                if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).request()
                val registryState = stagedRegistry.observation()
                // The core and SDK changes are already published. A retry must use the observed models.
                val recovery = roots.reloadAfterFailure()
                reloadSettings()
                throw ConfigurationException("Go settings applied. SDK: $registryState. Native content-root commit failed. " +
                    "Models committed: ${e.committed}/${e.total}. Observed: ${e.observed}. " +
                    "$recovery No source files were deleted.").apply { addSuppressed(e) }
            }
            ProbeSettings.reconcileProjectCore(project, diff)
            if (!diff.launcher && registry.isModified()) refreshGoSdk(project, restart = false, registryOnly = true)
        } finally { stagedRoots.dispose(); stagedRegistry.dispose() }
        reset()
    }

    override fun disposeUIResources() {
        unsubscribe?.invoke(); unsubscribe = null; fields.dispose(); baseline = null
    }
    private fun render(snapshot: GoProjectSnapshot) {
        if (project.isDisposed) return
        workspaceEditor.observe(snapshot)
        val contexts = snapshot.contexts.values
        status.text = "Resolution: ${snapshot.status}"
        fun path(value: java.nio.file.Path?) = value?.let(::goDisplayNativePath) ?: "Unknown"
        val labels = goContextLabels(contexts.map { it.key })
        fun row(vararg cells: String, detail: String = "", context: java.nio.file.Path? = null, contextColumn: Int = 0): GoObservationRow {
            val visible = cells.toMutableList()
            val full = if (context == null) emptyMap() else mapOf(contextColumn to path(context))
            if (context != null) visible[contextColumn] = labels[context] ?: path(context)
            return GoObservationRow(visible, detail, full)
        }
        val toolchains = contexts.map { c -> row(path(c.key), c.toolchain?.version ?: "Unknown", c.status.name, path(c.toolchain?.root), context = c.key) }
        projectInfo.replace(toolchains)
        sdks.replace(contexts.map { c -> row(path(c.key), c.toolchain?.version ?: "Unknown", path(c.toolchain?.root), c.status.name, context = c.key) })
        modules.replace(contexts.flatMap { c ->
            val observed = c.mainModules.map { m -> row(goDisplayText(m.path), m.goVersion.ifBlank { "Unknown" }, path(c.key), c.status.name,
                detail = "Directory: ${goDisplayText(m.dir)}\nContext: ${path(c.key)}\nDependencies: ${c.dependencies.size}", context = c.key, contextColumn = 2) }
            val observedDirs = c.mainModules.mapNotNull { goAbsoluteHostPath(it.dir) }.toSet()
            observed + c.members.filterNot { it in observedDirs }.map { root -> row(path(root), "Unknown", path(c.key), c.status.name, context = c.key, contextColumn = 2) }
        })
        workspace.replace(contexts.flatMap { c ->
            listOf(row("Context", path(c.key), c.workspace?.let(::path) ?: "No observed workspace", detail = c.status.name, context = c.key, contextColumn = 1)) +
                c.workspaceUses.map { use -> row("Use", goDisplayText(use.diskPath), path(use.root), detail = "Workspace: ${path(c.workspace)}\nOriginal use: ${goDisplayText(use.diskPath)}\nRoot: ${path(use.root)}") } +
                c.workspaceReplacements.map { r -> row("Replace", goDisplayText("${r.oldPath} ${r.oldVersion}"), goDisplayText("${r.newPath} ${r.newVersion}"), detail = "Workspace: ${path(c.workspace)}") }
        })
        dependencyRows = buildList {
            for (c in contexts) {
                add(row("Context", if (c.completeBuildList) "Complete selected build list" else "Incomplete selected build list", "", path(c.key),
                    detail = "${c.status}; vendor=${c.vendorActive}", context = c.key, contextColumn = 3))
                for (d in c.dependencies) {
                    val m = d.module
                    add(row(d.source?.name ?: "Unknown source", goDisplayText(m.path), goDisplayText(m.version), path(c.key), detail = buildString {
                        appendLine("Status: ${c.status}; ${if (m.indirect) "indirect" else "directness not asserted"}")
                        m.replacement?.let { appendLine("Replacement: ${goDisplayText(it.path)} ${goDisplayText(it.version)}") }
                        appendLine("Root: ${path(d.root)}")
                    }, context = c.key, contextColumn = 3))
                }
            }
            if (snapshot.failure != null) add(row("Status", "Previous observation is stale or unavailable", "", "Project"))
            for (group in snapshot.diagnosticReport.groups) add(row("Diagnostic", group.description, "", group.key.context?.let(::path) ?: "Project", detail = buildString {
                appendLine("Bounded diagnostic facts, not a complete command transcript.")
                group.occurrences.forEach { occurrence -> appendLine("${occurrence.operation}: ${path(occurrence.directory)} (exit=${occurrence.exitCode ?: "not available"})") }
            }, context = group.key.context, contextColumn = 3))
            if (snapshot.diagnosticReport.omitted > 0) add(row("Diagnostic", "${snapshot.diagnosticReport.omitted} additional occurrences omitted", "", "Project"))
            val grouped = project.getService(GoLibrarySynchronizer::class.java).observedPresentations(snapshot)
            for (entry in grouped) add(row("Library root", goDisplayText(entry.label), "", path(entry.root.directory), detail = buildString {
                appendLine("Physical root: ${path(entry.root.directory)}")
                for (binding in entry.bindings.sortedWith(compareBy({ it.context?.toString() }, { it.source.ordinal }, { it.module?.path }, { it.module?.version }))) {
                    appendLine("${binding.source}: ${goDisplayText(binding.root.label)}; context=${binding.context?.let(::path) ?: "configured SDK"}")
                    binding.module?.let { appendLine("Module: ${goDisplayText(it.path)} ${goDisplayText(it.version)}") }
                    binding.module?.replacement?.let { appendLine("Replacement: ${goDisplayText(it.path)} ${goDisplayText(it.version)} ${goDisplayText(it.dir)}") }
                }
            }))
        }
        renderDependencyPage()
        fun environmentRows(build: Boolean) = contexts.flatMap { c ->
            val keys = if (build) GO_BUILD_ENV else c.effectiveEnvironment.keys.filterNot { it in GO_BUILD_ENV }.toSet()
            keys.sorted().map { key ->
                val value = c.effectiveEnvironment[key]
                val safe = key in setOf("GOOS", "GOARCH", "CGO_ENABLED") && value?.matches(Regex("[A-Za-z0-9_]+")) == true
                val input = c.environmentInputs[key]
                row(path(c.key), key, if (value == null) "Unknown" else if (safe) value else "Observed (masked)",
                    (input?.origin?.label ?: GoEnvironmentOrigin.UNKNOWN.label) + if (input?.unset == true) " (unset)" else "", context = c.key)
            }
        }
        effectiveBuild.replace(environmentRows(true)); effectiveEnv.replace(environmentRows(false))
    }
}
