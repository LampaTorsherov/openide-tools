package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.toOpenProjectTask
import com.intellij.ide.util.projectWizard.ModuleBuilder
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.projectRoots.*
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectImport.ProjectOpenProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.Icon
import org.jdom.Element

internal const val GO_MODULE = "OPENIDE_GO_MODULE"
internal const val GO_SDK = "OpenIDE Go SDK"
private val SDK_LOG = Logger.getInstance("openide.go.sdk")

class GoSdkType : SdkType(GO_SDK) {
    override fun getPresentableName() = "Go SDK"
    override fun getIcon(): Icon = GoIcons.SDK
    override fun isRelevantForFile(project: Project, file: VirtualFile) = file.extension == "go" || file.name in setOf("go.mod", "go.work", "go.sum", "go.work.sum")
    override fun isValidSdkHome(path: String): Boolean = runCatching {
        val p = requireNotNull(goAbsoluteHostPath(path))
        Files.isDirectory(p.resolve("src")) && goUsableExecutable(p.resolve("bin/go${GoHost.current().executableSuffix}"))
    }.getOrDefault(false)
    // Only the explicit, cancellable chooser should discover installations.
    override fun suggestHomePaths(project: Project?): Collection<String> = emptyList()
    override fun getVersionString(sdkHome: String): String? = runCatching {
        val file = Path.of(sdkHome).resolve("VERSION")
        if (Files.size(file) > 4096) null else Files.readAllLines(file).firstOrNull()
    }.getOrNull()
    override fun suggestSdkName(currentSdkName: String?, sdkHome: String): String = "Go ${getVersionString(sdkHome) ?: sdkHome}"
    override fun createAdditionalDataConfigurable(sdkModel: SdkModel, sdkModificator: SdkModificator): AdditionalDataConfigurable? = null
    override fun saveAdditionalData(additionalData: SdkAdditionalData, additional: Element) = Unit
}

class GoModuleType : ModuleType<GoModuleBuilder>(GO_MODULE) {
    override fun createModuleBuilder() = GoModuleBuilder()
    override fun getName() = "Go"
    override fun getDescription() = "Go project (Go modules and CGO)"
    override fun getNodeIcon(isOpened: Boolean): Icon = GoIcons.PROJECT
    override fun isValidSdk(module: com.intellij.openapi.module.Module, sdk: Sdk?) = sdk?.sdkType is GoSdkType
}

class GoModuleBuilder : ModuleBuilder() {
    private var prepared: GoCreationPlan? = null

    override fun getModuleType(): ModuleType<*> = ModuleTypeManager.getInstance().findByID(GO_MODULE)

    // The module type is still needed for imported/created projects, but the
    // legacy builder must not appear as a second, empty framework generator.
    override fun isAvailable() = false

    internal fun prepare(plan: GoCreationPlan) { prepared = plan }

    override fun setupRootModel(model: ModifiableRootModel) {
        val options = prepared ?: throw ConfigurationException("Go project settings have not been validated.")
        val project = model.module.project
        if (ModuleManager.getInstance(project).modules.any { ModuleType.get(it).id != GO_MODULE }) {
            throw ConfigurationException("Go Tools does not create mixed JVM/Go projects.")
        }
        val prior = GoSettings.coreDraft(project)
        val priorSdk = ProjectRootManager.getInstance(project).projectSdk
        val table = ProjectJdkTable.getInstance(project)
        val knownSdks = table.allJdks.toSet()
        val created = linkedMapOf<VirtualFile, Long>()
        var selectedSdk: Sdk? = null
        try {
            // Store the validated intent before publishing roots or manifests.
            GoSettings.initializeProjectCore(project, options.configuration)
            val root = doAddContentEntry(model)?.file ?: throw ConfigurationException("Cannot create the Go project directory.")
            if ((setOf("go.mod", "go.work") + options.files.keys).any { root.findChild(it) != null })
                throw ConfigurationException("A Go manifest or planned file already exists; nothing will be overwritten.")
            for ((file, content) in options.files) {
                val child = root.createChildData(this, file)
                created[child] = child.modificationStamp
                child.setBinaryContent(content.toByteArray(Charsets.UTF_8))
                created[child] = child.modificationStamp
            }
            val sdk = selectGoSdk(project, options.sdkHome, options.sdkVersion)
            selectedSdk = sdk
            ProjectRootManager.getInstance(project).projectSdk = sdk
            model.inheritSdk()
        } catch (e: Exception) {
            // Do not remove any pre-existing directory or file. Native .idea/root creation
            // is owned by the platform; the builder cannot promise whole-project rollback.
            val remaining = mutableListOf<String>()
            created.entries.toList().asReversed().forEach { (file, stamp) ->
                if (file.isValid) {
                    if (file.modificationStamp != stamp) remaining.add(file.name)
                    else try { file.delete(this) } catch (_: Exception) { remaining.add(file.name) }
                }
            }
            val sdkRestored = runCatching { ProjectRootManager.getInstance(project).projectSdk = priorSdk }.isSuccess
            val removed = selectedSdk?.takeIf { it !in knownSdks }?.let { sdk ->
                sdkRestored && runCatching { table.removeJdk(sdk) }.isSuccess
            } ?: true
            val settingsRestored = runCatching { GoSettings.initializeProjectCore(project, prior) }.isSuccess
            throw ConfigurationException("Go creation failed. Remaining created files: ${remaining.ifEmpty { listOf("none") }.joinToString()}; " +
                "SDK restored: $sdkRestored; new registration removed: $removed; configuration restored: $settingsRestored. " +
                "The IDE may have created its project directory or metadata.")
        }
    }

}

/** No Java class roots, no download, no process execution during SDK registration. Call under write access. */
private fun registeredGoSdk(project: Project, root: Path): Sdk? {
    val fs = LocalFileSystem.getInstance()
    val bound = fs.findFileByNioFile(root)
    return ProjectJdkTable.getInstance(project).allJdks.firstOrNull { sdk ->
        sdk.sdkType is GoSdkType && goAbsoluteHostPath(sdk.homePath)?.let { existing ->
            // VFS binding distinguishes actual case-sensitive directories. Do not do
            // Files.isSameFile or resolve symlinks under the write lock.
            val file = fs.findFileByNioFile(existing)
            if (bound != null && file != null) bound == file
            else existing.normalize().toString() == root.normalize().toString()
        } == true
    }
}

/** Only an explicitly validated Create may register here. Ordinary reconciliation
 * attaches an existing registration or leaves the project SDK unset. */
private fun selectGoSdk(project: Project, root: Path, preparedVersion: String? = null): Sdk {
    val home = root.toString()
    val type = SdkType.findInstance(GoSdkType::class.java)
    val table = ProjectJdkTable.getInstance(project)
    val existingSdk = registeredGoSdk(project, root)
    if (existingSdk != null) {
        return existingSdk
    }
    val name = preparedVersion?.let { "Go $it" } ?: type.suggestSdkName(null, home)
    val unique = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { table.findJdk(it) == null }
    val sdk = table.createSdk(unique, type)
    val mod = sdk.sdkModificator
    mod.homePath = home
    mod.versionString = preparedVersion ?: type.getVersionString(home)
    mod.commitChanges()
    table.addJdk(sdk)
    return sdk
}

/** URL-based roots avoid synchronous VFS refresh while holding the write lock. */
/** Only our dedicated modules are eligible. No conversion of existing JVM or mixed projects. */
internal fun isDedicatedGoProject(project: Project): Boolean = ReadAction.computeBlocking<Boolean, RuntimeException> {
    if (project.isDisposed || project.isDefault) return@computeBlocking false
    val modules = ModuleManager.getInstance(project).modules
    modules.isNotEmpty() && modules.all { ModuleType.get(it).id == GO_MODULE }
}

/** Called with write access on EDT, after the module model is committed. */
internal fun attachGoSdk(project: Project, home: Path) {
    if (!isDedicatedGoProject(project)) return
    val sdk = registeredGoSdk(project, home)
    // Auto-detected launcher and effective GOROOT are independent of registration.
    // External Libraries still publishes their sources through the synchronizer.
    val projectRoots = ProjectRootManager.getInstance(project)
    if (projectRoots.projectSdk != sdk) projectRoots.projectSdk = sdk
    for (module in ModuleManager.getInstance(project).modules) {
        val roots = ModuleRootManager.getInstance(module)
        if (roots.isSdkInherited && roots.sdk == sdk) continue
        val model = roots.modifiableModel
        var committed = false
        try {
            model.inheritSdk()
            model.commit(); committed = true
        } finally { if (!committed) model.dispose() }
    }
    SDK_LOG.debug("Go launcher reconciled; registered=${sdk != null}; inherited modules=${ModuleManager.getInstance(project).modules.count { ModuleRootManager.getInstance(it).sdk == sdk }}")
}

/** Reconcile the selected installed SDK, then submit the actual state to the lifecycle coordinator. */
internal fun refreshGoSdk(project: Project, restart: Boolean, registryOnly: Boolean = false) {
    if (project.isDisposed || !isDedicatedGoProject(project) || !isLocalProject(project)) return
    val configuration = runCatching { GoSettings.projectConfiguration(project) }.getOrNull()
    val selection = configuration?.selection.orEmpty()
    val coordinator = project.getService(GoLifecycleCoordinator::class.java)
    val generation = coordinator.beginSdkChange(restart)
    val synchronizer = project.getService(GoLibrarySynchronizer::class.java)
    if (!registryOnly) synchronizer.settingsChanged(scheduleRefresh = false)
    if (!com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)) {
        coordinator.skipSdkChange(generation)
        return
    }
    val app = ApplicationManager.getApplication()
    app.executeOnPooledThread {
        val home = runCatching {
            configuration?.let { GoToolchain.configuredHome(it) {
                if (project.isDisposed || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))
                    throw com.intellij.openapi.progress.ProcessCanceledException()
            } }?.takeIf { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it.resolve("src")) != null }
        }.getOrNull()
        app.invokeLater {
            if (!coordinator.isCurrentSdkChange(generation)) return@invokeLater
            if (!isDedicatedGoProject(project) || !com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project)) {
                coordinator.skipSdkChange(generation)
                return@invokeLater
            }
            val now = runCatching { GoSettings.projectConfiguration(project) }.getOrNull()
            if (now != configuration && (now == null || configuration == null || goConfigurationDiff(configuration, now, false, false).launcher)) {
                coordinator.skipSdkChange(generation)
                return@invokeLater
            }
            coordinator.commitSdkChange(generation, home != null, write = {
                WriteAction.run<RuntimeException> {
                    if (home != null) attachGoSdk(project, home)
                    else if (selection.isNotBlank() || restart) ProjectRootManager.getInstance(project).projectSdk = null
                }
            }, publish = {
                synchronizer.configuredSdkChanged(home)
                if (home == null) SDK_LOG.debug("Selected SDK home or source root unavailable during reconciliation")
            }, refresh = { !registryOnly && synchronizer.queueRefresh() })
        }
    }
}

/** Local SDK reconciliation plus optional automatic module synchronization on open. */
class GoSdkStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (!isLocalProject(project)) return
        withContext(Dispatchers.EDT) {
            if (project.isDisposed) return@withContext
            if (isDedicatedGoProject(project)) {
                refreshGoSdk(project, restart = false)
                return@withContext
            }
            // If an opening path publishes the Go module after startup activities,
            // Listen only until the dedicated model exists, never convert a JVM or
            // generic module and never start a periodic retry.
            if (!isGoProject(project)) return@withContext
            SDK_LOG.debug("SDK startup waiting for dedicated Go module model")
            val connection = project.messageBus.connect(project)
            connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
                private val queued = AtomicBoolean()
                override fun rootsChanged(event: ModuleRootEvent) {
                    if (project.isDisposed || !queued.compareAndSet(false, true)) return
                    ApplicationManager.getApplication().invokeLater {
                        queued.set(false)
                        if (project.isDisposed || !isDedicatedGoProject(project)) return@invokeLater
                        connection.disconnect()
                        refreshGoSdk(project, restart = false)
                    }
                }
            })
        }
    }
}

/** Only imports fresh roots. Existing .idea projects are never silently rewritten. */
@Suppress("UnstableApiUsage")
class GoProjectOpenProcessor : ProjectOpenProcessor() {
    override val name: String get() = "Go"
    override fun canOpenProject(file: VirtualFile): Boolean = root(file)?.let { dir ->
        dir.isInLocalFileSystem && dir.findChild(".idea") == null &&
            (generateSequence(dir) { it.parent }.any { it.findChild("go.mod") != null || it.findChild("go.work") != null } ||
                dir.children.any { it.isDirectory && it.name !in setOf(".git", ".idea", "vendor", "node_modules") && (it.findChild("go.mod") != null || it.findChild("go.work") != null) })
    } == true
    private fun root(file: VirtualFile): VirtualFile? = if (file.isDirectory) file else if (file.name in setOf("go.mod", "go.work")) file.parent else null
    override val isStrongProjectInfoHolder: Boolean get() = true
    override fun lookForProjectsInDirectory() = false
    override fun isProjectFile(file: VirtualFile) = !file.isDirectory && file.name in setOf("go.mod", "go.work") && canOpenProject(file)
    override suspend fun openProjectAsync(virtualFile: VirtualFile, projectOpenOptions: ProjectOpenOptions): Project? =
        openFresh(virtualFile, projectOpenOptions.toOpenProjectTask())

    internal suspend fun openFresh(virtualFile: VirtualFile, task: OpenProjectTask): Project? {
        val dir = root(virtualFile) ?: return null
        if (!canOpenProject(dir)) return null
        val path = dir.toNioPath()
        // Open/import is structural only. Startup reconciles local tools after
        // the platform trust decision; invalid SDK settings cannot block opening.
        val options = goImportTask(task, path) { project ->
            withContext(Dispatchers.EDT) {
                WriteAction.run<RuntimeException> {
                    val modules = ModuleManager.getInstance(project).getModifiableModel()
                    var modulesCommitted = false
                    try {
                        val module = modules.newModule(path.resolve(".idea/go-tools.iml").toString(), GO_MODULE)
                        modules.commit(); modulesCommitted = true
                        val model = ModuleRootManager.getInstance(module).modifiableModel
                        var rootCommitted = false
                        try {
                            model.addContentEntry(dir)
                            model.inheritSdk()
                            model.commit(); rootCommitted = true
                        } finally { if (!rootCommitted) model.dispose() }
                    } finally { if (!modulesCommitted) modules.dispose() }
                }
            }
            true
        }
        return ProjectManagerEx.getInstanceEx().openProjectAsync(path, options)
    }
}

/** IC-263 has no seeded builder. Preserve the caller's policies and hooks,
 * then let only the Go initializer create the module after all checks pass. */
internal fun goImportTask(
    original: OpenProjectTask,
    path: Path,
    create: suspend (Project) -> Boolean
): OpenProjectTask = OpenProjectTask {
    forceOpenInNewFrame = original.forceOpenInNewFrame
    forceReuseFrame = original.forceReuseFrame
    projectToClose = original.projectToClose
    project = original.project
    projectName = original.projectName
    showWelcomeScreen = original.showWelcomeScreen
    callback = original.callback
    line = original.line
    column = original.column
    runConversionBeforeOpen = original.runConversionBeforeOpen
    projectWorkspaceId = original.projectWorkspaceId
    projectFrameTypeId = original.projectFrameTypeId
    isProjectCreatedWithWizard = original.isProjectCreatedWithWizard
    preloadServices = original.preloadServices
    preventIprLookup = original.preventIprLookup
    processorChooser = original.processorChooser
    implOptions = original.implOptions
    opensFileAfterProjectOpen = original.opensFileAfterProjectOpen
    beforeInitTasks = original.beforeInitTasks
    beforeOpenTasks = original.beforeOpenTasks + create
    preparedToOpen = original.preparedToOpen

    isNewProject = true
    useDefaultProjectAsTemplate = false
    projectRootDir = path
    runConfigurators = false
    createModule = false
}
