package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.actions.CreateFileFromTemplateAction
import com.intellij.ide.actions.CreateFileFromTemplateDialog
import com.intellij.ide.fileTemplates.FileTemplateManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.LangDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.util.IncorrectOperationException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private const val EMPTY_TEMPLATE = "Go Empty"
private const val APPLICATION_TEMPLATE = "Go Application"
private const val TEST_TEMPLATE = "Go Test"

/** Native New File dialog and bundled templates; only local writable
 * project directories. Package hint discovery is bounded and off the EDT. */
open class GoNewFileAction(private val test: Boolean = false) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    private fun allowed(project: Project, dir: VirtualFile): Boolean = !project.isDisposed &&
        dir.isValid && dir.isDirectory && dir.isWritable && dir.isInLocalFileSystem &&
        ProjectFileIndex.getInstance(project).isInContent(dir)

    override fun update(e: AnActionEvent) {
        val project = e.project
        val dirs = e.getData(LangDataKeys.IDE_VIEW)?.directories.orEmpty()
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) && isGoProject(project) &&
            dirs.any { allowed(project, it.virtualFile) }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val view = e.getData(LangDataKeys.IDE_VIEW) ?: return
        val directory = view.getOrChooseDirectory() ?: return
        val dir = directory.virtualFile
        if (!allowed(project, dir) || !isLocalProject(project) || !isGoProject(project)) return
        val synchronizer = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)
        val observation = synchronizer?.let { owner -> owner.snapshot.takeIf { owner.packagesCurrent() } }
        object : Task.Backgroundable(project, "Prepare Go file", true) {
            private var pkg = goDefaultPackage(dir.name)
            private var observedName: String? = null
            private val headerNames = linkedSetOf<String>()
            private var needsChoice = false
            override fun run(indicator: ProgressIndicator) {
                val candidates = ReadAction.computeBlocking<List<VirtualFile>, RuntimeException> {
                    if (!dir.isValid) emptyList() else dir.children.asSequence()
                        .filter { it.isValid && !it.isDirectory && it.extension == "go" &&
                            !it.name.startsWith('.') && !it.name.startsWith('_') }
                        .sortedWith(compareBy<VirtualFile> { it.name.endsWith("_test.go") }.thenBy { it.name })
                        .take(32).toList()
                }
                val physical = goAbsoluteHostPath(dir.path)?.let { path -> runCatching { path.toRealPath() }.getOrNull() }
                observedName = observation?.currentContexts?.flatMap { context ->
                    physical?.let { context.mainPackageNames[it] }.orEmpty()
                }?.distinct()?.singleOrNull()
                needsChoice = candidates.isNotEmpty()
                for (file in candidates) {
                    indicator.checkCanceled()
                    val cached = ReadAction.computeBlocking<String?, RuntimeException> {
                        if (!file.isValid) null else FileDocumentManager.getInstance().getCachedDocument(file)?.charsSequence?.take(16384)?.toString()
                    }
                    val header = cached ?: try {
                        Files.newInputStream(Path.of(file.path)).use { String(it.readNBytes(16384), Charsets.UTF_8) }
                    } catch (_: IOException) { null } catch (_: java.nio.file.InvalidPathException) { null }
                    val found = header?.let(::goPackageFromHeader) ?: continue
                    // If the only existing file is an external test, use its underlying package.
                    val name = if (file.name.endsWith("_test.go") && found.endsWith("_test")) found.removeSuffix("_test").takeIf(::goPackageNameValid) ?: found else found
                    headerNames.add(name)
                }
            }
            override fun onSuccess() {
                if (project.isDisposed || !directory.isValid || !allowed(project, dir)) return
                val currentName = observedName?.takeIf { synchronizer != null && synchronizer.packagesCurrent() && synchronizer.snapshot === observation }
                pkg = currentName ?: headerNames.singleOrNull() ?: pkg
                if (currentName == null && needsChoice) {
                    // Header-only fallback cannot evaluate build constraints. Ask rather
                    // than silently choosing a package from a different GOOS/tag context.
                    val suggested = headerNames.joinToString(limit = 5).ifBlank { "none" }
                    pkg = com.intellij.openapi.ui.Messages.showInputDialog(project,
                        "No unique current package observation. Enter the package name (headers: ${goDisplayText(suggested)}).",
                        "Go Package", null, pkg, object : InputValidatorEx {
                            override fun checkInput(inputString: String) = goPackageNameValid(inputString)
                            override fun canClose(inputString: String) = checkInput(inputString)
                            override fun getErrorText(inputString: String): String? = if (checkInput(inputString)) null else "Enter a valid Go package name"
                        }) ?: return
                }
                val builder = CreateFileFromTemplateDialog.createDialog(project)
                    .setTitle(if (test) "New Go Test File" else "New Go File")
                    .setValidator(object : InputValidatorEx {
                        override fun checkInput(inputString: String) = goNewFileBase(inputString, test) != null
                        override fun canClose(inputString: String) = checkInput(inputString)
                        override fun getErrorText(inputString: String): String? = if (checkInput(inputString)) null else "Enter a valid Go file name"
                    })
                if (test) builder.addKind("Empty test file", GoIcons.TEST_FILE, TEST_TEMPLATE)
                else {
                    builder.addKind("Empty file", GoIcons.FILE, EMPTY_TEMPLATE)
                    builder.addKind("Simple application", GoIcons.FILE, APPLICATION_TEMPLATE)
                }
                builder.show("Cannot create Go file", if (test) TEST_TEMPLATE else EMPTY_TEMPLATE,
                    object : CreateFileFromTemplateDialog.FileCreator<PsiFile> {
                        override fun startInWriteAction() = true
                        override fun getActionName(name: String, templateName: String) = "Create Go file $name"
                        override fun createFile(name: String, templateName: String): PsiFile? {
                            if (project.isDisposed || !directory.isValid || !allowed(project, dir)) return null
                            val base = goNewFileBase(name, test) ?: throw IncorrectOperationException("Invalid Go file name")
                            if (templateName == APPLICATION_TEMPLATE && base.endsWith("_test")) throw IncorrectOperationException("An application cannot use a _test.go filename")
                            val template = FileTemplateManager.getInstance(project).getInternalTemplate(templateName)
                            return CreateFileFromTemplateAction.createFileFromTemplate(base, template, directory, null, false,
                                emptyMap<String, String>(), mapOf("GO_PACKAGE" to if (templateName == APPLICATION_TEMPLATE) "main" else pkg))
                        }
                    }) { created ->
                    // Capture only the VFS identity. The callback can still be inside a write command.
                    val file = created.takeIf { it.isValid }?.containingFile?.virtualFile
                    if (file != null) com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                        if (!project.isDisposed && file.isValid) {
                            // Tree selection must not open another editor or claim keyboard focus.
                            ProjectView.getInstance(project).select(null, file, false)
                            OpenFileDescriptor(project, file).navigate(true)
                        }
                    }
                }
            }
        }.queue()
    }
}

class GoNewTestFileAction : GoNewFileAction(true)
