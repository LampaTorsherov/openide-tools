package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.FileIconProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

internal object GoIcons {
    val MODULE = IconLoader.getIcon("/icons/goModule.svg", GoIcons::class.java)
    val WORK = IconLoader.getIcon("/icons/goWorkspace.svg", GoIcons::class.java)
    val BUILD = IconLoader.getIcon("/icons/goBuild.svg", GoIcons::class.java)
    val TEST = IconLoader.getIcon("/icons/goTest.svg", GoIcons::class.java)
    val TOOL = IconLoader.getIcon("/icons/goTool.svg", GoIcons::class.java)
}

class GoFileIconProvider : FileIconProvider, DumbAware {
    override fun getIcon(file: VirtualFile, flags: Int, project: Project?): Icon? {
        if (file.isDirectory) return null
        return when (file.name) {
            "go.mod", "go.sum" -> GoIcons.MODULE
            "go.work", "go.work.sum" -> GoIcons.WORK
            else -> null
        }
    }
}
