package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import javax.swing.JComponent
import javax.swing.ListSelectionModel

internal data class GoTestFunctionChoice(val pkg: GoPickedPackage, val pattern: String)

/** Explicit chooser: use the current graph and semantically validated gopls
 * declarations. Never scan a tree, execute tests, or infer tests from names. */
internal fun goChooseTestFunctions(project: Project, owner: JComponent, targets: List<String>, cwd: String,
                                  picked: GoPickedPackage?, mode: GoTestMode): GoTestFunctionChoice? {
    if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return null
    fun unavailable(): GoTestFunctionChoice? {
        Messages.showInfoMessage(owner, "Choose one observed Go package and wait for gopls to finish loading. You can also enter a pattern manually.", "Choose Go Test Functions")
        return null
    }
    if (!goSinglePackageTarget(targets)) return unavailable()
    val sync = project.getServiceIfCreated(GoLibrarySynchronizer::class.java) ?: return unavailable()
    val snapshot = sync.snapshot
    val client = goRunningClient(project) ?: return unavailable()
    if (!sync.packagesCurrent()) return unavailable()
    val base = goAbsoluteHostPath(project.basePath) ?: return unavailable()
    val directory = cwd.takeIf { it.isNotBlank() }?.let { runCatching { base.resolve(it).normalize() }.getOrNull() }
        ?: base.takeIf { targets.single() == "." && cwd.isBlank() }
    val choices = snapshot.currentContexts.flatMap { context ->
        context.mainPackages.mapNotNull { (name, dir) ->
            val target = targets.single()
            if (name !in context.mainTestPackages || !(target == name || target == "." && dir == directory)) null
            else if (picked != null && (picked.name != name || picked.directory != dir.toString() || picked.workspace != context.workspace?.toString().orEmpty())) null
            else if (directory != null && picked == null && directory != dir && directory !in context.members) null
            else Triple(name, dir, context)
        }
    }.distinct()
    val (packageName, dir, context) = choices.singleOrNull() ?: return unavailable()
    val files = context.mainSourceFiles[dir].orEmpty().filter { it.endsWith("_test.go") && '/' !in it && '\\' !in it }.sorted()
    if (files.isEmpty() || files.size > 64) return unavailable()
    var result: Pair<List<GoTargetSource>, List<GoRunnableSymbol>>? = null
    val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
        val scanned = mutableListOf<GoTargetSource>()
        val found = mutableListOf<GoRunnableSymbol>()
        val deadline = System.nanoTime() + 5_000_000_000L
        for (name in files) {
            ProgressManager.checkCanceled()
            val remaining = ((deadline - System.nanoTime()) / 2_000_000).coerceAtMost(500).toInt()
            if (remaining <= 0 || !goSessionCurrent(project, client)) return@Runnable
            val file = LocalFileSystem.getInstance().findFileByNioFile(dir.resolve(name)) ?: return@Runnable
            val source = ReadAction.computeBlocking<GoTargetSource?, RuntimeException> {
                if (!isGoTextMateSource(file)) null else GoTargetSource(file, file.url, file.modificationStamp,
                    FileDocumentManager.getInstance().getCachedDocument(file)?.modificationStamp)
            } ?: return@Runnable
            val symbols = runCatching { goRunnableSymbols(client, file, true, remaining) }.getOrNull() ?: return@Runnable
            if (!source.current()) return@Runnable
            scanned.add(source)
            found.addAll(symbols.filter { it.mode == mode })
        }
        result = scanned to found
    }, "Read Go test functions", true, project)
    if (!completed || project.isDisposed) return null
    val (scanned, observed) = result ?: return unavailable()
    // A file without matching functions can acquire one while the dialog is
    // open, making a formerly unique selection ambiguous. Guard every file.
    fun current() = !project.isDisposed && TrustedProjects.isProjectTrusted(project) &&
        sync.snapshot === snapshot && sync.packagesCurrent() && goSessionCurrent(project, client) &&
        scanned.all { it.current() && isGoTextMateSource(it.file) }
    if (!current()) return unavailable()
    val names = observed.groupBy { it.name }.filterValues { it.size == 1 }.keys.sorted()
    if (names.isEmpty() || names.size > 512) return unavailable()
    val list = JBList<String>().apply {
        setListData(names.toTypedArray())
        selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        accessibleContext.accessibleName = "Observed Go test functions"
        visibleRowCount = minOf(12, names.size)
    }
    val dialog = object : DialogWrapper(owner, true) {
        init {
            title = "Choose Go Test Functions"; init(); setOKButtonText("Choose"); setOKActionEnabled(false)
            list.addListSelectionListener { setOKActionEnabled(goExactTestPattern(list.selectedValuesList) != null) }
        }
        override fun createCenterPanel(): JComponent = JBScrollPane(list).apply {
            preferredSize = java.awt.Dimension(JBUI.scale(400), JBUI.scale(260))
        }
        override fun getPreferredFocusedComponent(): JComponent = list
    }
    if (!dialog.showAndGet()) return null
    return if (current()) goExactTestPattern(list.selectedValuesList)?.let { GoTestFunctionChoice(GoPickedPackage(packageName, dir.toString(), context.workspace?.toString().orEmpty()), it) } else unavailable()
}
