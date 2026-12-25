package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBTextField
import java.nio.file.Path
import java.util.concurrent.CancellationException
import javax.swing.JComponent
import javax.swing.SwingWorker

/** One executable snapshot per settings dialog. Only the visible page owns a pending probe. */
internal class GoGoplsCatalog(val project: Project? = null, private val executable: JBTextField? = null) {
    private var snapshot: GoGoplsSnapshot? = null
    private var loadedPath: String? = null
    private var worker: SwingWorker<GoGoplsSnapshot?, Void>? = null
    private var owner: JComponent? = null
    private fun path() = executable?.text?.trim() ?: configuredGopls().orEmpty()
    private fun trusted() = project == null || (!project.isDisposed && TrustedProjects.isProjectTrusted(project))

    fun schema() = snapshot?.schema?.takeIf { loadedPath == path() }
    fun ready() = worker == null && trusted() && schema() != null

    fun cancel(page: JComponent) {
        if (page !== owner) return
        worker?.cancel(false)
        worker = null
        owner = null
    }

    fun load(page: JComponent, force: Boolean, complete: (String?) -> Unit) {
        owner?.let(::cancel)
        if (!trusted()) return complete("Trust the project to read gopls settings.")
        val selected = path()
        if (!force && selected != configuredGopls().orEmpty() && loadedPath != selected)
            return complete("Select Refresh to use the new gopls path.")
        val previous = snapshot.takeUnless { force }
        val job = object : SwingWorker<GoGoplsSnapshot?, Void>() {
            override fun doInBackground(): GoGoplsSnapshot? {
                val env = GoToolchain.parentEnvironment()
                val resolved = GoToolchain.resolve("gopls", selected, env) ?: return null
                return loadGoGoplsSchema(Path.of(resolved), env, previous) { if (isCancelled) throw CancellationException() }
            }
            override fun done() {
                if (worker !== this || isCancelled) return
                worker = null
                owner = null
                if (!page.isShowing) return
                if (!trusted() || path() != selected) return load(page, false, complete)
                val result = runCatching { get() }
                snapshot = result.getOrNull()
                loadedPath = if (snapshot == null) null else selected
                complete(when {
                    result.isFailure -> "Cannot read gopls api-json. Advanced JSON is still available."
                    snapshot == null -> "Select a gopls executable in Tools, then refresh."
                    else -> null
                })
            }
        }
        owner = page
        worker = job
        job.execute()
    }
}
