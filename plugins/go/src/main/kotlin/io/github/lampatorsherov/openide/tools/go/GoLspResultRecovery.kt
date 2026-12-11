package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.util.Alarm

/** A bounded cache recovery after destructive edits intersecting visible hints.
 * Refresh the LSP result cache itself, not just its declarative renderer. */
@Service(Service.Level.PROJECT)
@Suppress("UnstableApiUsage", "INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
internal class GoLspResultRecovery(private val project: Project) : Disposable {
    private val alarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)
    private var pending = false
    fun edited(affected: Boolean) {
        if (!affected && !pending) return
        pending = true
        alarm.cancelAllRequests()
        alarm.addRequest({
            pending = false
            if (!project.isDisposed) {
                val client = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
                    .singleOrNull { it.state.toString().equals("Running", true) }
                if (client != null) {
                    LOG.debug("Invalidating cached Go LSP results after destructive editor edit")
                    client.invalidateServerResults()
                }
            }
        }, 700)
    }
    override fun dispose() = Unit
    private companion object { val LOG = Logger.getInstance("openide.go.lsp.recovery") }
}
