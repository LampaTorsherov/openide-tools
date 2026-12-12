package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.FileIconProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFile
import javax.swing.Icon

internal object GoIcons {
    val FILE = IconLoader.getIcon("/icons/goFile.svg", GoIcons::class.java)
    val TEST_FILE = IconLoader.getIcon("/icons/goTestFile.svg", GoIcons::class.java)
    val MODULE = IconLoader.getIcon("/icons/goModule.svg", GoIcons::class.java)
    val SUM = IconLoader.getIcon("/icons/goSum.svg", GoIcons::class.java)
    val WORK = IconLoader.getIcon("/icons/goWorkspace.svg", GoIcons::class.java)
    val WORK_SUM = IconLoader.getIcon("/icons/goWorkspaceSum.svg", GoIcons::class.java)
    val PROJECT = IconLoader.getIcon("/icons/goProject.svg", GoIcons::class.java)
    val SDK = IconLoader.getIcon("/icons/goSdk.svg", GoIcons::class.java)
    val DEPENDENCY = IconLoader.getIcon("/icons/goDependency.svg", GoIcons::class.java)
    val VENDOR = IconLoader.getIcon("/icons/goVendor.svg", GoIcons::class.java)
    val LOCAL = IconLoader.getIcon("/icons/goLocalReplace.svg", GoIcons::class.java)
    val BUILD = IconLoader.getIcon("/icons/goBuild.svg", GoIcons::class.java)
    val TEST = IconLoader.getIcon("/icons/goTest.svg", GoIcons::class.java)
    val TOOL = IconLoader.getIcon("/icons/goTool.svg", GoIcons::class.java)
}

class GoFileIconProvider : FileIconProvider, DumbAware {
    override fun getIcon(file: VirtualFile, flags: Int, project: Project?): Icon? {
        if (file.isDirectory) return null
        val kind = goFileIconKind(file.name) ?: return null
        // The observed target handles .go through TextMate. Do not steal icons
        // from an unrelated association explicitly selected by the user.
        if (kind == GoFileIconKind.FILE || kind == GoFileIconKind.TEST) {
            if (file.fileType.javaClass.name != "org.jetbrains.plugins.textmate.TextMateFileType") return null
        } else if (file.fileType != GoManifestFileType) return null
        return when (kind) {
            GoFileIconKind.FILE -> GoIcons.FILE
            GoFileIconKind.TEST -> GoIcons.TEST_FILE
            GoFileIconKind.MODULE -> GoIcons.MODULE
            GoFileIconKind.SUM -> GoIcons.SUM
            GoFileIconKind.WORK -> GoIcons.WORK
            GoFileIconKind.WORK_SUM -> GoIcons.WORK_SUM
        }
    }
}
