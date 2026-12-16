package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import java.awt.event.HierarchyEvent
import javax.swing.SwingUtilities

internal data class GoSdkPreviewInput(val selection: String, val source: String, val policy: String,
                                     val configuration: GoProjectConfiguration, val useObservation: Boolean, val draft: Boolean,
                                     val runEnvironment: Map<String, String?> = emptyMap())

/** A draft preview is not an invocation. Only saved-project observations can
 * establish an effective toolchain, and never for an arbitrary Run context. */
internal fun goSdkPreviewInput(project: Project?, selection: String, policy: String?, run: Boolean = false,
                               runEnvironment: Map<String, String?> = emptyMap(), configurationDraft: GoProjectConfiguration? = null): GoSdkPreviewInput? {
    if (policy == null) return null
    val actual = project?.takeUnless { it.isDefault || it.isDisposed }
    val projectSelection = if (actual != null && run) GoSettings.localProjectGet(actual, "go") else ""
    val appSelection = if (project != null) GoSettings.get("go") else ""
    val selected = selection.ifBlank { projectSelection.ifBlank { appSelection } }
    val source = when {
        selection.isNotBlank() -> if (run) "Run override" else if (project != null) "Project override" else "Application default"
        projectSelection.isNotBlank() -> "Project override"
        appSelection.isNotBlank() -> "Application default"
        else -> "PATH / GOROOT"
    }
    val appPolicy = GoSettings.applicationCoreLayer().toolchain.orEmpty()
    val projectPolicy = if (actual != null && run) GoSettings.localCoreLayer(actual).toolchain.orEmpty() else ""
    val selectedPolicy = if (project == null) policy else policy.ifBlank { projectPolicy.ifBlank { appPolicy } }
    val origin = when {
        policy.isNotBlank() -> if (run) "Run" else if (project == null) "Application" else "Project"
        projectPolicy.isNotBlank() -> "Project"
        project != null && appPolicy.isNotBlank() -> "Application"
        else -> "Go / host default"
    }
    val label = if (selectedPolicy.isBlank() || selectedPolicy == "inherit") "Go default ($origin)" else "${goDisplayText(selectedPolicy)} ($origin)"
    val saved = GoSettings.projectConfiguration(actual)
    val configuration = (configurationDraft ?: saved).copy(selection = selected, toolchain = selectedPolicy.takeUnless { it.isBlank() || it == "inherit" })
    val draft = configuration.selection != saved.selection || configuration.environment != saved.environment ||
        configuration.toolchain != saved.toolchain || runEnvironment.isNotEmpty()
    val matches = actual != null && !draft && (!run || selection.isBlank() && policy.isBlank())
    return GoSdkPreviewInput(selected, source, label, configuration, matches, draft, runEnvironment)
}

/** Filesystem-only, bounded candidate inspection. No SDK validation process,
 * no GOENV lookup, no registry mutation, no guessed home directories. */
internal fun goSdkCandidatePreview(input: GoSdkPreviewInput, inherited: Map<String, String>): String {
    val config = input.configuration.copy(environment = GoToolchain.expandParent(input.configuration.environment, inherited))
    val projectEnv = goProcessEnvironment(config, null, inherited = inherited)
    val overrides = GoToolchain.expandParent(input.runEnvironment, projectEnv)
    val effective = goProcessEnvironment(config, null, overrides, inherited)
    val candidate = goFindSdkCandidate(input.selection, input.source, effective["GOROOT"], effective)
        ?: return "${input.source}: no usable SDK layout found. Select an installed SDK or correct PATH/GOROOT."
    if (candidate.rootConflict) return "Configured GOROOT conflicts with the installed SDK candidate. Review Go settings."
    return "Installed candidate: ${candidate.version ?: "version not observed"} · ${candidate.source} · ${goDisplayNativePath(candidate.home)} (not execution-validated)"
}

/** A visible-only view over saved observations and a local SDK candidate.
 * At most one filesystem worker is in flight; hidden views detach observers. */
internal class GoSdkPreview(private val project: Project?, private val input: () -> GoSdkPreviewInput?) {
    val component = GoComment("SDK not observed").apply { accessibleContext.accessibleName = "Effective Go SDK preview" }
    private var revision = 0L
    private var busy = false
    private var pending = false
    private var scheduled = false
    private var unsubscribe: (() -> Unit)? = null
    private fun sync() = project?.takeUnless { it.isDefault || it.isDisposed }?.getServiceIfCreated(GoLibrarySynchronizer::class.java)
    init {
        component.addHierarchyListener { e ->
            if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (component.isShowing) {
                    unsubscribe?.invoke()
                    unsubscribe = sync()?.observe { refresh() }
                    refresh()
                } else { revision++; pending = false; unsubscribe?.invoke(); unsubscribe = null }
            }
        }
    }
    fun refresh() {
        if (!component.isShowing || project?.isDisposed == true) return
        revision++; pending = true
        if (!scheduled) {
            scheduled = true
            SwingUtilities.invokeLater { scheduled = false; update() }
        }
    }
    private fun update() {
        if (!component.isShowing || project?.isDisposed == true || !pending) return
        pending = false
        val next = runCatching(input).getOrNull()
        if (next == null) { component.text = "SDK preview unavailable — review configuration and toolchain policy."; return }
        val header = "Policy: ${next.policy}" + if (next.draft) " · draft inputs" else ""
        val snapshot = sync()?.snapshot
        val observed = if (next.useObservation) snapshot?.contexts?.values?.mapNotNull { it.toolchain }?.distinct().orEmpty() else emptyList()
        if (observed.isNotEmpty()) {
            val items = observed.take(3).joinToString("\n") { tool ->
                "${goDisplayText(tool.version)} · ${tool.root?.let(::goDisplayNativePath) ?: "home unknown"} · ${goDisplayText(tool.policy)}"
            }
            val freshness = if (snapshot?.status == GoResolutionStatus.RESOLVED && snapshot.contexts.values.all { it.status == GoResolutionStatus.RESOLVED }) "current saved-project observation" else "${snapshot?.status?.name?.lowercase() ?: "unknown"} saved-project observation"
            component.text = "$header\n${next.source} · $freshness\n$items" + if (observed.size > 3) "\n+${observed.size - 3} other toolchains (see Project Structure)" else ""
            return
        }
        if (busy) { pending = true; return }
        component.text = "$header\nChecking installed SDK layout…"
        val ticket = revision
        busy = true
        ApplicationManager.getApplication().executeOnPooledThread {
            val candidate = runCatching { goSdkCandidatePreview(next, GoToolchain.parentEnvironment()) }.getOrDefault("SDK layout unavailable; review the configured SDK.")
            SwingUtilities.invokeLater {
                busy = false
                if (component.isShowing && project?.isDisposed != true) {
                    if (ticket == revision) component.text = "$header\n$candidate"
                    if (pending) update()
                }
            }
        }
    }
}
