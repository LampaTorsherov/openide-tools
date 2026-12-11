package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.OverridingAction
import com.intellij.openapi.actionSystem.impl.ActionManagerImpl
import com.intellij.openapi.project.DumbAwareAction

/** Restrict JVM build, module and project-structure actions only in dedicated Go projects. */
class GoNewModuleGuard : DumbAwareAction(), OverridingAction {
    private fun base() = (ActionManager.getInstance() as? ActionManagerImpl)?.getBaseAction(this)
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        if (e.project?.let(::isDedicatedGoProject) == true) {
            e.presentation.isEnabledAndVisible = false
        } else {
            e.presentation.isVisible = true
            val original = base()
            if (original == null) e.presentation.isEnabledAndVisible = false else original.update(e)
        }
    }
    override fun actionPerformed(e: AnActionEvent) {
        if (e.project?.let(::isDedicatedGoProject) != true) base()?.actionPerformed(e)
    }
}
