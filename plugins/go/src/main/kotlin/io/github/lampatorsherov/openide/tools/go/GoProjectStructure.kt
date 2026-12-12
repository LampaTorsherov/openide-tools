package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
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
    private val projectInfo = observationArea()
    private val modules = observationArea()
    private val workspace = observationArea()
    private val dependencies = observationArea()
    private var observedSnapshot = GoProjectSnapshot()
    private var dependencyPage = 0
    private var dependencyRows = emptyList<String>()
    private val dependencyPageLabel = JBLabel(" ")
    private val previousDependencies = JButton("Previous")
    private val nextDependencies = JButton("Next")
    private fun dependencyNavigation(): JComponent = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT)).apply {
        previousDependencies.addActionListener { if (dependencyPage > 0) { dependencyPage--; renderDependencyPage() } }
        nextDependencies.addActionListener { if ((dependencyPage + 1) * 100 < dependencyRows.size) { dependencyPage++; renderDependencyPage() } }
        add(previousDependencies); add(dependencyPageLabel); add(nextDependencies)
        add(JButton("Refresh saved configuration").apply {
            isEnabled = isDedicatedGoProject(project)
            addActionListener { if (!project.isDisposed) project.getService(GoLibrarySynchronizer::class.java).request(explicit = true) }
        })
    }
    private fun renderDependencyPage() {
        val page = goObservationPage(dependencyRows, dependencyPage, 100)
        dependencyPage = page.index
        val value = "Resolution: ${observedSnapshot.status}\n" + page.items.joinToString("\n\n")
        if (dependencies.text != value) { dependencies.text = value; dependencies.caretPosition = 0 }
        dependencyPageLabel.text = "Page ${page.index + 1} / ${page.count} (${dependencyRows.size} entries)"
        previousDependencies.isEnabled = page.index > 0
        nextDependencies.isEnabled = page.index + 1 < page.count
    }
    private val effectiveBuild = observationArea()
    private val effectiveEnv = observationArea()
    private val sdks = observationArea()
    private fun observationArea() = JBTextArea(10, 52).apply { isEditable = false; lineWrap = false }
    override fun getDisplayName() = "Go Project Structure"
    private fun page(form: JComponent, observed: JTextArea, extra: JComponent? = null): JComponent = JPanel(BorderLayout(JBUI.scale(4), JBUI.scale(4))).apply {
        val top = JPanel(BorderLayout()).apply {
            add(form, BorderLayout.CENTER)
            if (extra != null) add(extra, BorderLayout.SOUTH)
        }
        add(top, BorderLayout.NORTH)
        add(JBScrollPane(observed), BorderLayout.CENTER)
    }
    override fun createComponent(): JComponent {
        reset()
        val tabs = JTabbedPane().apply {
            addTab("Project", page(fields.projectPage(), projectInfo, roots))
            addTab("Modules", page(JBLabel("Observed modules; create manifests using New in Project View."), modules, JButton("Attach existing Go module…").apply {
                isEnabled = isDedicatedGoProject(project)
                addActionListener { roots.addRoot(requireManifest = true) }
            }))
            addTab("Workspace", page(fields.workspacePage(), workspace, workspaceEditor))
            addTab("Dependencies", page(fields.dependenciesPage(), dependencies, dependencyNavigation()))
            addTab("Build", page(JBScrollPane(fields.buildPage()).apply { preferredSize = JBUI.size(650, 330) }, effectiveBuild))
            addTab("Environment", page(fields.environmentPage(), effectiveEnv, GoForm().apply {
                full(JBLabel("Additional project semantic options (gopls JSON)")); full(JBScrollPane(fields.advanced)); finish()
            }))
            addTab("SDKs", page(registry, sdks))
            (0 until tabCount).firstOrNull { getTitleAt(it) == initialPage }?.let { selectedIndex = it }
            preferredSize = JBUI.size(800, 620)
        }
        unsubscribe?.invoke()
        unsubscribe = project.getService(GoLibrarySynchronizer::class.java).observe(::render)
        return tabs
    }
    override fun isModified(): Boolean = baseline?.let { initial ->
        registry.isModified() || roots.isModified() || fields.editing() || runCatching { fields.read() != initial }.getOrDefault(true)
    } ?: false
    override fun reset() {
        val initial = ProbeSettings.coreDraft(project)
        baseline = initial; fields.reset(initial); registry.reset(); roots.reset()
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
            try { stagedRoots.commit() } catch (e: ConfigurationException) {
                ProbeSettings.reconcileProjectCore(project, diff)
                project.getService(GoLifecycleCoordinator::class.java).request(GoLifecycleReason.CONTENT_ROOTS)
                if (isDedicatedGoProject(project)) project.getService(GoLibrarySynchronizer::class.java).request()
                throw ConfigurationException("Go settings applied; SDK: ${stagedRegistry.observation()}; ${e.message}")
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
        fun text(area: JTextArea, value: String) { if (area.text != value) { area.text = value; area.caretPosition = 0 } }
        val status = "Resolution: ${snapshot.status}\n"
        text(projectInfo, buildString {
            appendLine(status); appendLine("Project: ${project.name}")
            for (module in ModuleManager.getInstance(project).modules) {
                val roots = ModuleRootManager.getInstance(module)
                appendLine("Content roots: ${module.name}")
                roots.contentRoots.forEach { appendLine("  ${it.path}") }
                roots.excludeRoots.forEach { appendLine("  Excluded: ${it.path}") }
            }
            contexts.forEach { c -> appendLine("${c.key}: ${c.status} / ${c.toolchain?.version ?: "unknown"} / ${c.toolchain?.root ?: "unknown GOROOT"}") }
        })
        text(modules, buildString {
            appendLine(status)
            contexts.forEach { c ->
                appendLine("${c.key} — ${c.status}")
                c.members.forEach { appendLine("  Root: $it") }
                c.mainModules.forEach { m -> appendLine("  ${m.path}  go ${m.goVersion.ifBlank { "unknown" }}  ${m.dir}") }
            }
        })
        text(workspace, buildString {
            appendLine(status)
            contexts.forEach { c ->
                appendLine("${c.key}: ${c.workspace ?: "no observed workspace"}")
                c.workspaceUses.forEach { use -> appendLine("  use ${use.diskPath} → ${use.root}") }
                c.workspaceReplacements.forEach { r -> appendLine("  replace ${r.oldPath} ${r.oldVersion} → ${r.newPath} ${r.newVersion}") }
            }
        })
        observedSnapshot = snapshot
        dependencyRows = buildList {
            for (c in contexts) {
                add("${goDisplayNativePath(c.key)} — ${c.status}; selected build list ${if (c.completeBuildList) "complete" else "incomplete"}; vendor=${c.vendorActive}")
                for (d in c.dependencies) add(buildString {
                    val m = d.module
                    appendLine("${goDisplayNativePath(c.key)}: ${goDisplayText(m.path)}@${goDisplayText(m.version)} ${if (m.indirect) "indirect" else "directness not asserted"} ${d.source ?: "unknown source"}")
                    m.replacement?.let { appendLine("  → ${goDisplayText(it.path)}@${goDisplayText(it.version)}") }
                    appendLine("  ${d.root?.let(::goDisplayNativePath) ?: "unresolved root"}")
                })
            }
            if (snapshot.failure != null) add("Previous observation is stale or unavailable.")
            add("Current diagnostic facts (bounded stderr sample, not a complete command transcript):")
            for (group in snapshot.diagnosticReport.groups) add(buildString {
                appendLine("${group.description} — ${group.key.context?.let(::goDisplayNativePath) ?: "project"}")
                group.occurrences.forEach { occurrence ->
                    appendLine("  ${occurrence.operation}: ${goDisplayNativePath(occurrence.directory)} (exit=${occurrence.exitCode ?: "not available"})")
                }
            })
            if (snapshot.diagnosticReport.omitted > 0) add("${snapshot.diagnosticReport.omitted} additional occurrences omitted from the bounded diagnostic report.")
            add("Current physical roots and logical bindings:")
            val grouped = project.getService(GoLibrarySynchronizer::class.java).observedPresentations(snapshot)
            for (entry in grouped) add(buildString {
                appendLine("${goDisplayText(entry.label)} — ${goDisplayNativePath(entry.root.directory)}")
                entry.bindings.sortedWith(compareBy({ it.context?.toString() }, { it.source.ordinal }, { it.module?.path }, { it.module?.version })).forEach { binding ->
                    appendLine("  ${binding.source}: ${goDisplayText(binding.root.label)}; context=${binding.context?.let(::goDisplayNativePath) ?: "configured SDK"}")
                    binding.module?.let { appendLine("    module: ${goDisplayText(it.path)} ${goDisplayText(it.version)}") }
                    binding.module?.replacement?.let { appendLine("    replacement: ${goDisplayText(it.path)} ${goDisplayText(it.version)} ${goDisplayText(it.dir)}") }
                }
            })
        }
        renderDependencyPage()
        text(effectiveBuild, buildString {
            appendLine(status)
            contexts.forEach { c ->
                appendLine(c.key)
                GO_BUILD_ENV.forEach { key ->
                    // Arbitrary flag/CC/CXX values can carry secrets; do not dump them here.
                    val value = c.effectiveEnvironment[key]
                    val safe = key in setOf("GOOS", "GOARCH", "CGO_ENABLED") && value?.matches(Regex("[A-Za-z0-9_]+")) == true
                    val input = c.environmentInputs[key]
                    appendLine("  $key: ${if (value == null) "unknown" else if (safe) value else "observed (masked)"}; input: ${input?.origin?.label ?: GoEnvironmentOrigin.UNKNOWN.label}${if (input?.unset == true) " (unset)" else ""}")
                }
            }
        })
        text(effectiveEnv, buildString {
            appendLine(status); appendLine("Go env observations (masked). Input provenance is recorded at invocation; Go may transform it or use GOENV/defaults.")
            contexts.forEach { c ->
                appendLine(c.key)
                c.effectiveEnvironment.keys.filterNot { it in GO_BUILD_ENV }.sorted().forEach { key ->
                    val input = c.environmentInputs[key]
                    appendLine("  $key: observed (masked); input: ${input?.origin?.label ?: GoEnvironmentOrigin.UNKNOWN.label}${if (input?.unset == true) " (unset)" else ""}")
                }
            }
        })
        text(sdks, ProjectJdkTable.getInstance(project).allJdks.filter { it.sdkType is GoSdkType }.joinToString("\n") { "${it.name}: ${it.homePath ?: "unknown home"}" }.ifBlank { "No registered Go SDKs" })
    }
}
