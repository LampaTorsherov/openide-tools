package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType
import com.intellij.ide.scratch.ScratchFileService
import com.intellij.ide.scratch.ScratchRootType
import com.intellij.ide.scratch.ScratchUtil
import com.intellij.lang.Language
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vfs.VirtualFile

/** Scratch language mapping belongs to the IDE. It never grants project or LSP membership. */
internal fun isGoEditingSource(file: VirtualFile): Boolean {
    if (!file.isValid || file.isDirectory || !file.isInLocalFileSystem || file.extension != "go") return false
    if (ScratchUtil.isScratch(file)) {
        return ScratchFileService.getInstance().scratchesMapping.getMapping(file)?.id == "textmate"
    }
    return file.fileType.javaClass.name == "org.jetbrains.plugins.textmate.TextMateFileType"
}

class GoLiveTemplateContext : TemplateContextType("Go") {
    override fun isInContext(context: TemplateActionContext): Boolean {
        val psi = context.file
        if (psi.virtualFile?.let(::isGoEditingSource) != true) return false
        val document = psi.viewProvider.document ?: return false
        return goTemplatePosition(document.charsSequence, context.startOffset, goDocumentIndent(document))
    }
}

class GoNewScratchAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun language(): Language? {
        val type = FileTypeManager.getInstance().getFileTypeByFileName("scratch.go")
        if (type.javaClass.name != "org.jetbrains.plugins.textmate.TextMateFileType") return null
        return Language.findLanguageByID("textmate")
    }

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.let { !it.isDisposed && isLocalProject(it) } == true &&
            language() != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project?.takeIf { !it.isDisposed && isLocalProject(it) } ?: return
        val language = language() ?: return
        val file = ScratchRootType.getInstance().createScratchFile(project, "scratch.go", language, "",
            ScratchFileService.Option.create_new_always) ?: return
        if (!project.isDisposed && file.isValid) OpenFileDescriptor(project, file).navigate(true)
    }
}
