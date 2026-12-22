package io.github.lampatorsherov.openide.tools.go

import com.intellij.coverage.*
import com.intellij.coverage.view.CoverageViewExtension
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.coverage.CoverageEnabledConfiguration
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.rt.coverage.data.LineCoverage
import com.intellij.rt.coverage.data.LineData
import com.intellij.rt.coverage.data.ProjectData
import java.nio.file.Path
import java.util.TreeMap

internal fun VirtualFile.goCoveragePath(): Path? =
    if (isValid && isInLocalFileSystem) goAbsoluteHostPath(path) else null

internal fun CoverageSuitesBundle.goSnapshot() =
    (suites.firstOrNull() as? GoVisualSuite)?.snapshot?.takeIf { it.bundle === this }

/** The platform stores lines one-based. Its gutter renderer indexes them from zero. */
internal class GoCoverageProjection(view: GoCoveragePresentation) {
    val data = ProjectData()
    val markers = mutableMapOf<Path, TreeMap<Int, LineData>>()

    init {
        var budget = 2_000_000L
        for ((path, file) in view.files) {
            budget -= file.lastLine
            require(budget >= 0) { "Select a smaller Go coverage scope for display" }
            val name = path.toString()
            val lines = arrayOfNulls<LineData>(file.lastLine + 1)
            val index = TreeMap<Int, LineData>()
            for (number in 1..file.lastLine) {
                val status = when (file.lines[number]) {
                    GoCoverageLine.FULL -> LineCoverage.FULL
                    GoCoverageLine.PARTIAL -> LineCoverage.PARTIAL
                    GoCoverageLine.UNCOVERED -> LineCoverage.NONE
                    null -> continue
                }
                val line = LineData(number, null)
                line.setHits(if (status == LineCoverage.NONE) 0 else 1)
                line.setStatus(status)
                index[number - 1] = line
                lines[number] = line
            }
            data.getOrCreateClassData(name).setLines(lines)
            markers[path] = index
        }
    }
}

/** The platform restores metadata. Only the active bundle retains its projection. */
internal class GoVisualSuite : BaseCoverageSuite {
    @Volatile var snapshot: GoCoverageSnapshot? = null
    constructor(runner: CoverageRunner) : super() { myRunner = runner }
    constructor(name: String, project: Project, runner: CoverageRunner, provider: CoverageFileProvider,
                time: Long) : super(name, project, runner, provider, time)
    override fun getCoverageEngine(): CoverageEngine = CoverageEngine.EP_NAME.findExtensionOrFail(GoCoverageEngine::class.java)
    // Native delete also runs during registration and cannot veto on Cancel.
    // The Go action confirms first, then deletes only a single owned file.
    override fun canRemove() = false
    override fun deleteCachedCoverageData() = Unit
}

class GoCoverageDataRunner : CoverageRunner() {
    override fun getPresentableName() = "Go Coverage"
    override fun getId() = "OpenIDEGoProfile"
    override fun getDataFileExtension() = "gocover"
    override fun acceptsCoverageEngine(engine: CoverageEngine) = engine is GoCoverageEngine
    // External .out and GOCOVERDIR need explicit source binding before registration.
    override fun canBeLoaded(candidate: Path) = false
    override fun loadCoverageData(sessionDataFile: Path, baseCoverageSuite: CoverageSuite?,
                                  reporter: CoverageLoadErrorReporter): CoverageLoadingResult {
        val suite = baseCoverageSuite as? GoVisualSuite
        val snapshot = suite?.snapshot
        return if (snapshot != null && sessionDataFile.toString() == suite.coverageDataFileName)
            SuccessCoverageLoadingResult(snapshot.projection.data)
        else FailedCoverageLoadingResult("No verified Go execution data for this profile")
    }
}

internal class GoCoverageConfiguration(conf: RunConfigurationBase<*>) :
    CoverageEnabledConfiguration(conf, CoverageRunner.getInstance(GoCoverageDataRunner::class.java)) {
    override fun createSuiteName() = configuration.name
}

class GoCoverageEngine : CoverageEngine() {
    override fun getPresentableText() = "Go Coverage"
    override fun isApplicableTo(conf: RunConfigurationBase<*>) =
        conf is GoExecutionConfiguration && conf.supportsGoCoverage()
    override fun createCoverageEnabledConfiguration(conf: RunConfigurationBase<*>): CoverageEnabledConfiguration = GoCoverageConfiguration(conf)
    override fun createEmptyCoverageSuite(coverageRunner: CoverageRunner): CoverageSuite? =
        if (coverageRunner is GoCoverageDataRunner) GoVisualSuite(coverageRunner) else null
    override fun createCoverageSuite(name: String, project: Project, runner: CoverageRunner, fileProvider: CoverageFileProvider,
                                     timestamp: Long): CoverageSuite? =
        if (runner is GoCoverageDataRunner) GoVisualSuite(name, project, runner, fileProvider, timestamp) else null

    override fun getCoverageAnnotator(project: Project): CoverageAnnotator = project.getService(GoCoverageDisplay::class.java)
    override fun coverageEditorHighlightingApplicableTo(psiFile: PsiFile): Boolean {
        val file = psiFile.virtualFile ?: return false
        return file.isInLocalFileSystem && file.extension == "go" && !file.name.endsWith("_test.go")
    }
    override fun acceptedByFilters(psiFile: PsiFile, suite: CoverageSuitesBundle): Boolean =
        suite.goSnapshot()?.current(psiFile.virtualFile) != null
    override fun getQualifiedNames(sourceFile: PsiFile): Set<String> =
        setOfNotNull(sourceFile.virtualFile?.goCoveragePath()?.toString())
    override fun coverageProjectViewStatisticsApplicableTo(fileOrDir: VirtualFile) =
        fileOrDir.isDirectory || fileOrDir.name == "go.mod" || fileOrDir.extension == "go" && !fileOrDir.name.endsWith("_test.go")
    override fun createSrcFileAnnotator(file: PsiFile, editor: Editor): CoverageEditorAnnotator = GoCoverageEditor(file, editor)
    override fun generateBriefReport(bundle: CoverageSuitesBundle, editor: Editor, psiFile: PsiFile,
                                     range: TextRange, lineData: LineData?): String? =
        bundle.goSnapshot()?.current(psiFile.virtualFile)?.detail(editor.document.getLineNumber(range.startOffset) + 1)
    override fun createCoverageViewExtension(project: Project, suiteBundle: CoverageSuitesBundle): CoverageViewExtension? =
        suiteBundle.goSnapshot()?.let { GoCoverageView(project, suiteBundle, it) }
}
