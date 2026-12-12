package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.WindowManager
import java.awt.Component
import java.awt.Container
import java.nio.file.Files

/** On-demand inspection of the current UI, not a startup task or an API audit. */
class GoBuildUiProbe : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val manager = ActionManager.getInstance()
        val known = setOf("OpenIDETools.GoBuild", "CompileProject", "CompileDirty", "Compile", "BuildMenu", "Run", "Debug", "Stop", "RunMenu",
            "RunToolbarMainActionGroup", "RunToolbarMainActionsGroup", "ToolbarRunGroup", "MainToolbarRight", "MainToolbarLeft", "MainToolbarCenter")
        fun id(action: AnAction): String = manager.getId(action)?.takeIf { it in known } ?: "other"
        val report = buildString {
            appendLine("Build: ${ApplicationInfo.getInstance().build.asString()}")
            appendLine("Dedicated Go project: ${isDedicatedGoProject(project)}")
            val build = manager.getAction("OpenIDETools.GoBuild") as? GoBuildAction
            appendLine("Build action registered: ${build != null}")
            appendLine("Last toolbar update: ${build?.toolbarContext}")
            appendLine("Last main-menu update: ${build?.menuContext}")
            appendLine("Registered groups (not proof of visible placement):")
            for (name in listOf("MainMenu", "BuildMenu", "RunMenu", "ToolsMenu", "MainToolbarRight",
                "MainToolbarLeft", "MainToolbarCenter", "NavBarToolBar", "NavBarToolBarOthers",
                "RunToolbarMainActionGroup", "RunToolbarMainActionsGroup", "ToolbarRunGroup")) {
                section(this, name) {
                    val group = manager.getAction(name)
                    when (group) {
                        null -> "absent"
                        is DefaultActionGroup -> group.getChildren(null).joinToString(", ", transform = ::id)
                        else -> "dynamic group; not expanded"
                    }
                }
            }
            appendLine("\nVisible toolbars in this project window:")
            val frame = WindowManager.getInstance().getFrame(project)
            if (frame == null) appendLine("no frame")
            // Optional accessor names differ between platform versions; only inspect them here.
            val actions = ActionToolbar::class.java.methods.firstOrNull { it.name == "getActions" && it.parameterCount == 0 }
            val place = ActionToolbar::class.java.methods.firstOrNull { it.name == "getPlace" && it.parameterCount == 0 }
            fun visit(component: Component) {
                if (!component.isShowing) return
                if (component is ActionToolbar) {
                    val toolbar = component
                    section(this@buildString, "Toolbar") {
                        val list = actions?.invoke(toolbar) as? Iterable<*>
                        val ids = list?.filterIsInstance<AnAction>()?.joinToString(", ", transform = ::id)
                        "place=${place?.invoke(toolbar)?.let { (it as? String)?.takeIf { value -> value in known } ?: "other" } ?: "unavailable"}; actions=${ids ?: "accessor unavailable"}"
                    }
                }
                if (component is Container) component.components.forEach(::visit)
            }
            frame?.let(::visit)
        }
        try {
            val path = Files.createTempFile("openide-go-build-ui-", ".txt")
            Files.writeString(path, report)
            Messages.showInfoMessage(project, "Build UI report:\n$path", "Go Tools: Build UI Diagnostics")
        } catch (error: java.io.IOException) {
            Messages.showErrorDialog(project, error.javaClass.simpleName, "Go Tools: Build UI Diagnostics")
        }
    }
}
