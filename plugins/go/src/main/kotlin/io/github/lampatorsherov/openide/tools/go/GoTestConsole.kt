package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.Executor
import com.intellij.execution.Location
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.PsiLocation
import com.intellij.execution.RunManager
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.SMTestLocator
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.execution.ui.ConsoleView
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope

internal data class GoTestSource(val source: GoTargetSource, val line: Int, val column: Int, val fingerprint: String? = null)

/** Bounded, optional source discovery. Never turn a source-navigation failure into a run failure. */
internal fun goCollectTestSources(
    project: Project, pkg: GoPickedPackage, names: List<String>, time: GoTestSourceBudget, allowed: () -> Boolean
): Map<String, GoTestSource> {
    val client = goRunningClient(project) ?: return emptyMap()
    if (names.size > 64) return emptyMap()
    val directory = goAbsoluteHostPath(pkg.directory) ?: return emptyMap()
    val sources = linkedMapOf<String, GoTestSource>()
    val ambiguous = hashSetOf<String>()
    for (name in names.distinct()) {
        if (!name.endsWith("_test.go") || '/' in name || '\\' in name) continue
        if (!allowed() || time.remainingMillis() == 0 || !goSessionCurrent(project, client)) return emptyMap()
        val file = LocalFileSystem.getInstance().findFileByNioFile(directory.resolve(name)) ?: return emptyMap()
        val source = ReadAction.computeBlocking<GoTargetSource?, RuntimeException> {
            if (!isGoTextMateSource(file)) null else GoTargetSource(file, file.url, file.modificationStamp,
                FileDocumentManager.getInstance().getCachedDocument(file)?.modificationStamp)
        } ?: return emptyMap()
        // The Go CLI already identifies the package's test files, and actual
        // go test JSON events identify executed tests. For navigation we need
        // only declaration anchors; requesting typed run_tests CodeLens here
        // repeats package loading before execution, especially for new files.
        val identifier = client.getDocumentIdentifier(file)
        // Charge VFS and read-action wait time before starting the one RPC.
        val timeout = time.remainingMillis()
        if (timeout == 0 || !allowed()) return emptyMap()
        val symbols = runCatching { goDocumentFunctions(client, identifier, timeout) }.getOrNull() ?: return emptyMap()
        if (!allowed() || !source.current() || !goSessionCurrent(project, client)) return emptyMap()
        val fingerprint = goRunSourceFingerprint(file)
        if (!source.current() || !goSessionCurrent(project, client)) return emptyMap()
        for (symbol in symbols) {
            val position = symbol.selectionRange.start
            if (sources.put(symbol.name, GoTestSource(source, position.line, position.character, fingerprint)) != null) ambiguous.add(symbol.name)
        }
    }
    ambiguous.forEach(sources::remove)
    return sources
}

internal class GoTestConsoleProperties(private val config: GoExecutionConfiguration, private val launchExecutor: Executor,
                                       private val process: GoNativeExecution) : SMTRunnerConsoleProperties(config, "Go", launchExecutor) {
    override fun getTestLocator(): SMTestLocator = object : SMTestLocator {
        override fun getLocation(protocol: String, path: String, project: Project, scope: GlobalSearchScope): List<Location<*>> {
            val identity = GoTestIdentity.fromUrl("$protocol://$path") ?: return emptyList()
            if (identity.pkg !in process.testPackages || project.isDisposed) return emptyList()
            val target = process.testSources[identity.pkg]?.get(identity.name.substringBefore('/')) ?: return emptyList()
            if (!target.source.current() || !isGoTextMateSource(target.source.file) || !scope.contains(target.source.file)) return emptyList()
            val psi = PsiManager.getInstance(project).findFile(target.source.file) ?: return emptyList()
            return listOf(object : PsiLocation<com.intellij.psi.PsiFile>(project, psi) {
                override fun getOpenFileDescriptor(): OpenFileDescriptor? = if (!project.isDisposed && target.source.current() && isGoTextMateSource(target.source.file))
                    OpenFileDescriptor(project, target.source.file, target.line, target.column) else null
            })
        }
        override fun getLocationCacheModificationTracker(project: Project) = ModificationTracker.EVER_CHANGED
    }

    private fun selection(identity: GoTestIdentity? = null): List<GoTestShard>? {
        if (config.testMode != GoTestMode.TEST || config.project.isDisposed || !TrustedProjects.isProjectTrusted(config.project)) return null
        return goTestShards(process.selectedTests(identity), process.testPackages)
    }
    private fun rerun(shards: List<GoTestShard>) {
        val project = config.project
        val cwd = process.testCwd ?: return
        if (project.isDisposed || !TrustedProjects.isProjectTrusted(project)) return
        val manager = RunManager.getInstance(project)
        val next = config.clone() as GoExecutionConfiguration
        next.assignNewLocalId()
        next.name = manager.suggestUniqueName("Go Test: selected tests", next.type)
        val single = shards.singleOrNull()
        val files = config.targetKind == GoTargetKind.FILES
        if (!files) {
            next.targetKind = GoTargetKind.PACKAGE
            next.target = shards.joinToString(" ") { it.pkg.name }
            next.directory = (single?.let { process.testDirectories[it.pkg.name] } ?: cwd).toString()
        }
        next.pattern = single?.pattern.orEmpty(); next.output = ""; next.replaceOutput = false; next.shareIntent = false
        // The native test cache must not swallow a requested repeat. Preserve
        // a deliberately configured repeat count, including effective GOFLAGS.
        if (!process.testCountExplicit) next.testCount = "1"
        next.beforeRunTasks = config.beforeRunTasks.map { it.clone() }
        next.captureIntent(next.local.copy(replacementConsent = "", pickedPackage = single?.pkg.takeUnless { files },
            testShards = if (single == null) shards.map { shard ->
                shard.copy(workingDirectory = process.testDirectories[shard.pkg.name]?.toString())
            } else emptyList()))
        if (runCatching { next.validateFields() }.isFailure) return
        val settings = manager.createConfiguration(next, requireNotNull(next.factory))
        settings.storeInLocalWorkspace()
        manager.setTemporaryConfiguration(settings)
        manager.selectedConfiguration = settings
        ProgramRunnerUtil.executeConfiguration(settings, launchExecutor)
    }
    override fun createRerunFailedTestsAction(consoleView: ConsoleView): AbstractRerunFailedTestsAction =
        object : AbstractRerunFailedTestsAction(consoleView) {
            override fun isActive(e: AnActionEvent) = selection() != null
            override fun actionPerformed(e: AnActionEvent) { selection()?.let(::rerun) }
        }.also { it.init(this) }

    fun selectedAction(console: SMTRunnerConsoleView) = object : DumbAwareAction("Run Selected Go Test", "Run the selected test or subtest", AllIcons.Actions.Execute) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        private fun selected(): List<GoTestShard>? {
            val proxy = console.resultsViewer.treeView?.selectedTest as? SMTestProxy ?: return null
            val identity = GoTestIdentity.fromUrl(proxy.locationUrl) ?: return null
            return selection(identity)
        }
        override fun update(e: AnActionEvent) { e.presentation.isEnabled = selected() != null }
        override fun actionPerformed(e: AnActionEvent) { selected()?.let(::rerun) }
    }
}
