package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.CoverageDataManager
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileChooser.*
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.Locale
import javax.swing.Icon

internal class GoReportJob(val project: Project, private val indicator: ProgressIndicator) {
    val display = project.getService(GoCoverageDisplay::class.java)
    val reader = GoCoverageReader(project) { checkActive(); true }
    fun checkActive() {
        indicator.checkCanceled()
        if (project.isDisposed) throw ProcessCanceledException()
        checkGoProjectToolTrust(project)
    }
    fun tool(directory: Path, args: List<String>) {
        checkActive()
        val go = requireNotNull(GoToolchain.invocation(GoSettings.projectConfiguration(project), checkCanceled = ::checkActive))
        runGo(go.executable, directory, go.environment, args, ::checkActive)
    }
    fun load(suite: GoVisualSuite) = display.store.load(Path.of(suite.coverageDataFileName), reader::read)

    fun importProfile(path: Path, base: Path) {
        val raw = if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
            GoBuildArtifact.create(base, "", ".out").use { stage ->
                tool(base, goCoverageTextFormat(path, stage.file))
                GoCoverageProfile.bytes(stage.fresh(), ::checkActive)
            }
        } else {
            require(Files.isRegularFile(path, NOFOLLOW_LINKS))
            GoCoverageProfile.bytes(path, ::checkActive)
        }
        val profile = GoCoverageProfile.parse(raw.decodeToString(throwOnInvalidSequence = true), ::checkActive)
        val sync = requireNotNull(project.getServiceIfCreated(GoLibrarySynchronizer::class.java))
        val snapshot = sync.snapshot
        require(sync.packagesCurrent())
        val sources = GoCoverageSources(snapshot)
        val report = GoCoverageReport.bind(profile, sources, base, emptyMap(), true, readSource = reader::read)
        require(report.files.isNotEmpty() && sync.snapshot === snapshot && sync.packagesCurrent())
        checkActive()
        display.register(path.fileName.toString(), GoCoverageResult(listOf(GoCoveragePart(profile, report, raw, base)), 1, imported = true))
    }

    fun write(path: Path, data: ByteArray) {
        checkActive()
        Files.newOutputStream(path, java.nio.file.StandardOpenOption.CREATE_NEW).use { it.write(data) }
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)
    }

    fun html(report: GoCoverageReport, target: Path) {
        val directory = report.files.keys.first().parent
        GoBuildArtifact.create(directory, "", ".html").use { stage ->
            val input = Files.writeString(stage.directory.resolve("coverage.out"), report.export())
            tool(directory, listOf("tool", "cover", "-html=$input", "-o", stage.file.toString()))
            checkActive()
            require(Files.isRegularFile(stage.file, NOFOLLOW_LINKS))
            Files.copy(stage.file, target)
            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(target)
        }
    }
}

private fun Project.reportTask(title: String, failure: String, runJob: GoReportJob.() -> (() -> Unit)?) {
    val owner = this
    object : Task.Backgroundable(owner, title, true) {
        private var done: (() -> Unit)? = null
        override fun run(indicator: ProgressIndicator) {
            val job = GoReportJob(owner, indicator)
            try {
                job.checkActive()
                done = job.runJob()
            } catch (e: ProcessCanceledException) { throw e }
            catch (_: java.nio.file.FileAlreadyExistsException) {
                done = { Messages.showErrorDialog(owner, "Choose a new file. Existing files are preserved.", title) }
            } catch (_: Exception) {
                done = { Messages.showErrorDialog(owner, failure, title) }
            }
        }
        override fun onSuccess() {
            if (!owner.isDisposed && TrustedProjects.isProjectTrusted(owner)) done?.invoke()
        }
    }.queue()
}

private fun Project.target(extension: String) = FileChooserFactory.getInstance()
    .createSaveFileDialog(FileSaverDescriptor("Export Go Coverage", "Choose a new file", extension), this)
    .save("coverage.$extension")?.file?.toPath()

private fun GoVisualSuite.label() =
    "${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(lastCoverageTimeStamp))}  $presentableName"

private fun Project.pick(title: String, suites: List<GoVisualSuite>) =
    chooseGoValue(this, title, suites, GoVisualSuite::label, "Select")

abstract class GoReportAction(title: String, icon: Icon, private val minimum: Int) : DumbAwareAction(title, null, icon) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    internal fun history(project: Project) = CoverageDataManager.getInstance(project).suites
        .filterIsInstance<GoVisualSuite>().sortedByDescending { it.lastCoverageTimeStamp }

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null && isLocalProject(project) && TrustedProjects.isProjectTrusted(project) &&
            (minimum == 0 || history(project).size >= minimum)
    }
}

class GoImportCoverage : GoReportAction("Import Go Coverage…", AllIcons.Actions.MenuOpen, 0) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val descriptor = FileChooserDescriptor(true, true, false, false, false, false)
            .withTitle("Import Go Coverage Profile or GOCOVERDIR")
        val path = FileChooser.chooseFile(descriptor, project, null)?.goCoveragePath() ?: return
        val base = goAbsoluteHostPath(project.basePath) ?: return
        project.reportTask("Import Go Coverage", "Check the profile, current Go packages and build tags. Raw directories require go tool covdata.") {
            importProfile(path, base)
            null
        }
    }
}

class GoExportOriginal : GoReportAction("Export Original Go Profile…", AllIcons.Actions.MenuSaveall, 1) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val suite = project.pick("Export Original Go Profile", history(project)) ?: return
        project.reportTask("Read Go Profile", "The saved Go report is missing or damaged.") {
            val parts = display.store.load(Path.of(suite.coverageDataFileName)) { null }.parts
            fun save() {
                val part = parts.singleOrNull() ?: chooseGoValue(project, "Choose Original Profile", parts.withIndex().toList(),
                    { "${it.index + 1}  ${it.value.cwd}  ${it.value.profile.mode}" }, "Save")?.value ?: return
                val output = project.target("out") ?: return
                project.reportTask("Save Go Profile", "Could not write the Go profile.") { write(output, part.bytes); null }
            }
            ::save
        }
    }
}

abstract class GoExportActive(private val html: Boolean) : GoReportAction(
    if (html) "Export Go Coverage HTML…" else "Export Combined Go Profile…",
    if (html) AllIcons.FileTypes.Html else AllIcons.Actions.Download, 1
) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        if (e.project?.getServiceIfCreated(GoCoverageDisplay::class.java)?.shown(null) == null) e.presentation.isEnabled = false
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val snapshot = project.getService(GoCoverageDisplay::class.java).shown(null) ?: return
        val target = project.target(if (html) "html" else "out") ?: return
        project.reportTask("Export Go Coverage", "Select complete, compatible Go runs with unchanged sources. HTML also requires the Go SDK.") {
            val report = snapshot.bundle.suites.map { requireNotNull(load(it as GoVisualSuite).merged) }.reduce(GoCoverageReport::merge)
            if (html) html(report, target) else write(target, report.export().toByteArray())
            null
        }
    }
}

class GoExportCombined : GoExportActive(false)
class GoExportHtml : GoExportActive(true)

class GoCompareCoverage : GoReportAction("Compare Go Coverage Runs…", AllIcons.Actions.Diff, 2) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val history = history(project)
        val before = project.pick("Choose Baseline Run", history) ?: return
        val after = project.pick("Choose Run to Compare", history - before) ?: return
        project.reportTask("Compare Go Coverage", "Incomparable reports. Select complete runs with identical sources, modes, packages and block ranges.") {
            val old = requireNotNull(load(before).merged)
            val next = requireNotNull(load(after).merged)
            val delta = old.compareToRun(next)
            val title = String.format(Locale.ROOT, "%+.2f percentage points · %d newly uncovered blocks", delta.points, delta.missed.size)
            val details = "${before.label()}  ${old.statistics.display()}\n${after.label()}  ${next.statistics.display()}"
            val stamps = reader.stamps
            fun show() {
                if (delta.missed.isEmpty()) { Messages.showInfoMessage(project, details, title); return }
                val (path, range) = chooseGoValue(project, title, delta.missed, { (path, range) ->
                    "$path:${range.start.line}.${range.start.column}–${range.end.line}.${range.end.column}"
                }, "Open", details) ?: return
                val source = stamps[path]?.takeIf { it.current(path) } ?: return
                OpenFileDescriptor(project, source.file, next.files.getValue(path).offsets.getValue(range.start)).navigate(true)
            }
            ::show
        }
    }
}

class GoDeleteCoverage : GoReportAction("Delete Go Coverage Report from Disk…", AllIcons.Actions.GC, 1) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val suite = project.pick("Delete Go Coverage Report from Disk", history(project)) ?: return
        if (Messages.showYesNoDialog(project, "Delete the IDE copy of ${suite.label()}? Imported files are preserved.",
                "Delete Go Coverage Report", Messages.getWarningIcon()) != Messages.YES) return
        project.reportTask("Delete Go Coverage Report", "Could not delete the IDE copy. The report remains registered.") {
            display.store.delete(Path.of(suite.coverageDataFileName))
            fun remove() { CoverageDataManager.getInstance(project).unregisterCoverageSuite(suite) }
            ::remove
        }
    }
}
