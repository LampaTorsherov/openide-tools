package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.toOpenProjectTask
import com.intellij.ide.util.projectWizard.ModuleBuilder
import com.intellij.ide.util.projectWizard.ModuleWizardStep
import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBCheckBox
import javax.swing.JComponent
import javax.swing.JPanel
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.projectRoots.*
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Key
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.vfs.VirtualFileManager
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
    override fun isRelevantForFile(project: Project, file: VirtualFile) = file.extension == "go" || file.name in setOf("go.mod", "go.work", "go.sum", "go.work.sum")
    override fun isValidSdkHome(path: String): Boolean = runCatching {
        val p = Path.of(path)
        Files.isDirectory(p.resolve("src")) && (Files.isRegularFile(p.resolve("bin/go")) || Files.isRegularFile(p.resolve("bin/go.exe")))
    }.getOrDefault(false)
    override fun suggestHomePath(): String? = GoToolchain.goRoot()?.toString()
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
    override fun getNodeIcon(isOpened: Boolean): Icon = GoIcons.MODULE
    override fun isValidSdk(module: com.intellij.openapi.module.Module, sdk: Sdk?) = sdk?.sdkType is GoSdkType
}

class GoModuleBuilder : ModuleBuilder() {
    private data class Prepared(val selection: String, val home: Path, val version: String, val manifest: String, val sample: Boolean)
    private var prepared: Prepared? = null

    override fun getModuleType(): ModuleType<*> = ModuleTypeManager.getInstance().findByID(GO_MODULE)

    override fun modifySettingsStep(settingsStep: SettingsStep): ModuleWizardStep {
        val executable = JBTextField(32).apply { emptyText.text = "Inherit default Go executable" }
        val modulePath = JBTextField(32).apply { emptyText.text = "Project name" }
        val sample = JBCheckBox("Add sample code", true)
        settingsStep.addSettingsField("Go executable:", executablePicker(executable, settingsStep.context.project))
        settingsStep.addSettingsField("Module path:", modulePath)
        settingsStep.addSettingsComponent(sample)
        return object : ModuleWizardStep() {
            override fun getComponent(): JComponent = JPanel()
            override fun updateDataModel() = Unit
            override fun validate(): Boolean {
                prepared = null
                if (!settingsStep.context.isCreatingNewProject) throw ConfigurationException("Create a separate Go project using File | New | Project.")
                val name = settingsStep.moduleNameLocationSettings?.moduleName ?: settingsStep.context.projectName
                val path = goNewModulePath(modulePath.text, name.orEmpty())
                    ?: throw ConfigurationException("Enter a valid Go module path (for example example.org/myapp).")
                val selection = executable.text.trim()
                val effective = selection.ifBlank { ProbeSettings.goSelection() }
                var home: Path? = null
                var version: String? = null
                val completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(Runnable {
                    home = discoverSelectedGoSdkHome(effective)
                    version = home?.let { SdkType.findInstance(GoSdkType::class.java).getVersionString(it.toString()) }
                }, "Detect Go SDK", true, settingsStep.context.project)
                if (!completed) return false
                val root = home ?: throw ConfigurationException("Select an installed Go executable with a valid GOROOT.")
                val sdkVersion = version ?: throw ConfigurationException("Cannot determine the installed Go SDK version.")
                val manifest = goNewModuleManifest(path, sdkVersion)
                    ?: throw ConfigurationException("Unsupported Go SDK version for module creation.")
                prepared = Prepared(selection, root, sdkVersion, manifest, sample.isSelected)
                return true
            }
        }
    }

    override fun setupRootModel(model: ModifiableRootModel) {
        val options = prepared ?: throw ConfigurationException("Go project settings have not been validated.")
        val project = model.module.project
        if (ModuleManager.getInstance(project).modules.any { ModuleType.get(it).id != GO_MODULE }) {
            throw ConfigurationException("Go Tools does not create mixed JVM/Go projects.")
        }
        val root = doAddContentEntry(model)?.file ?: throw ConfigurationException("Cannot create the Go project directory.")
        val sdk = selectGoSdk(project, options.home, options.version)
        ProjectRootManager.getInstance(project).projectSdk = sdk
        model.inheritSdk()
        ProbeSettings.localProjectPut(project, "go", options.selection)
        // Never overwrite an existing manifest or source. File creation uses
        // the wizard's native write command; no Go process runs under the lock.
        if (root.findChild("go.mod") == null && root.findChild("go.work") == null) {
            root.createChildData(this, "go.mod").setBinaryContent(options.manifest.toByteArray(Charsets.UTF_8))
            if (options.sample && root.children.none { !it.isDirectory && it.extension == "go" }) {
                root.createChildData(this, "main.go").setBinaryContent(GO_PROJECT_SAMPLE.toByteArray(Charsets.UTF_8))
            }
        }
    }
}

/** No Java class roots, no download, no process execution during SDK registration. Call under write access. */
private fun selectGoSdk(project: Project, root: Path, preparedVersion: String? = null): Sdk {
    val home = root.toString()
    val type = SdkType.findInstance(GoSdkType::class.java)
    val table = ProjectJdkTable.getInstance(project)
    val existingSdk = table.allJdks.firstOrNull { it.sdkType == type && it.homePath?.let { existing ->
        runCatching { Path.of(existing).normalize() == root.normalize() }.getOrDefault(false)
    } == true }
    if (existingSdk != null) {
        reconcileGoSdkSources(existingSdk, root)
        return existingSdk
    }
    val name = preparedVersion?.let { "Go $it" } ?: type.suggestSdkName(null, home)
    val unique = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { table.findJdk(it) == null }
    val sdk = table.createSdk(unique, type)
    val mod = sdk.sdkModificator
    mod.homePath = home
    mod.versionString = preparedVersion ?: type.getVersionString(home)
    addGoSdkSources(mod, root)
    mod.commitChanges()
    table.addJdk(sdk)
    return sdk
}

/** Refresh the SDK directory before committing the model; SdkModificator resolves existing VFS files. */
internal fun discoverGoSdkHome(project: Project? = null): Path? = discoverSelectedGoSdkHome(ProbeSettings.goSelection(project))
private fun discoverSelectedGoSdkHome(selection: String): Path? = GoToolchain.goRootForSelection(selection)?.takeIf { home ->
    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(home.resolve("src"))?.let { it.isValid && it.isDirectory } == true
}

/** URL-based roots avoid synchronous VFS refresh while holding the write lock. */
internal fun goRootUrl(path: Path): String = VirtualFileManager.constructUrl("file", path.toString().replace('\\', '/'))
private fun addGoSdkSources(mod: SdkModificator, home: Path) {
    // Resolve the already discovered VFS file, not a synthesized URL. On a fresh
    // project addRoot(String, ...) may silently do nothing for an unresolved URL.
    val source = LocalFileSystem.getInstance().findFileByNioFile(home.resolve("src"))?.takeIf { it.isValid && it.isDirectory } ?: return
    // Go distributions are source based. CLASSES exposes the SDK in the native tree;
    // SOURCES supplies library-source classification. No Java bytecode root is added.
    for (kind in listOf(OrderRootType.CLASSES, OrderRootType.SOURCES)) mod.addRoot(source, kind)
}
private fun reconcileGoSdkSources(sdk: Sdk, home: Path) {
    val source = LocalFileSystem.getInstance().findFileByNioFile(home.resolve("src"))?.takeIf { it.isValid && it.isDirectory } ?: return
    val missing = listOf(OrderRootType.CLASSES, OrderRootType.SOURCES).filter { kind ->
        sdk.rootProvider.getFiles(kind).none { it.isValid && it.url == source.url }
    }
    if (missing.isEmpty()) return
    val mod = sdk.sdkModificator
    for (kind in missing) mod.addRoot(source, kind)
    mod.commitChanges()
}

/** Only our dedicated modules are eligible. No conversion of existing JVM or mixed projects. */
internal fun isDedicatedGoProject(project: Project): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (project.isDisposed || project.isDefault) return@compute false
    val modules = ModuleManager.getInstance(project).modules
    modules.isNotEmpty() && modules.all { ModuleType.get(it).id == GO_MODULE }
}

/** The project SDK and each Go module must actually resolve its native roots. */
internal fun hasGoSdkRoots(project: Project): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (!isDedicatedGoProject(project)) return@compute false
    val sdk = ProjectRootManager.getInstance(project).projectSdk ?: return@compute false
    sdk.sdkType is GoSdkType && listOf(OrderRootType.CLASSES, OrderRootType.SOURCES).all { kind ->
        sdk.rootProvider.getFiles(kind).any { it.isValid && it.isDirectory }
    } && ModuleManager.getInstance(project).modules.all { module ->
        ModuleRootManager.getInstance(module).let { it.isSdkInherited && it.sdk == sdk }
    }
}

/** Called with write access on EDT, after the module model is committed. */
internal fun attachGoSdk(project: Project, home: Path) {
    if (!isDedicatedGoProject(project)) return
    val sdk = selectGoSdk(project, home)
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
    SDK_LOG.debug("Go SDK reconciled; classes=${sdk.rootProvider.getFiles(OrderRootType.CLASSES).size}, sources=${sdk.rootProvider.getFiles(OrderRootType.SOURCES).size}; inherited modules=${ModuleManager.getInstance(project).modules.count { ModuleRootManager.getInstance(it).sdk == sdk }}")
}

private val GO_SDK_GENERATION = Key.create<Long>("openide.go.sdk.generation")

/** Reconcile the selected installed SDK, then restart gopls for this setting change. */
internal fun refreshGoSdk(project: Project, restart: Boolean) {
    if (project.isDisposed || !isDedicatedGoProject(project) || !isLocalProject(project)) return
    val selection = ProbeSettings.goSelection(project)
    val generation = (project.getUserData(GO_SDK_GENERATION) ?: 0L) + 1L
    project.putUserData(GO_SDK_GENERATION, generation)
    val synchronizer = project.getService(GoLibrarySynchronizer::class.java)
    synchronizer.settingsChanged(scheduleRefresh = false)
    val app = ApplicationManager.getApplication()
    app.executeOnPooledThread {
        val home = discoverSelectedGoSdkHome(selection)
        app.invokeLater {
            if (project.isDisposed || !isDedicatedGoProject(project) || ProbeSettings.goSelection(project) != selection ||
                project.getUserData(GO_SDK_GENERATION) != generation) return@invokeLater
            WriteAction.run<RuntimeException> {
                if (home != null) attachGoSdk(project, home)
                else if (selection.isNotBlank() || restart) ProjectRootManager.getInstance(project).projectSdk = null
            }
            if (home == null) SDK_LOG.debug("Selected SDK home or source root unavailable during reconciliation")
            if (restart) LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java)
            else reconcileGoLspRoots(project)
            synchronizer.request()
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
@Suppress("UnstableApiUsage", "INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
class GoProjectOpenProcessor : ProjectOpenProcessor() {
    override val name: String get() = "Go"
    override fun canOpenProject(file: VirtualFile): Boolean = root(file)?.let { dir ->
        dir.isInLocalFileSystem && dir.findChild(".idea") == null &&
            (dir.findChild("go.mod") != null || dir.findChild("go.work") != null)
    } == true
    private fun root(file: VirtualFile): VirtualFile? = if (file.isDirectory) file else if (file.name in setOf("go.mod", "go.work")) file.parent else null
    override val isStrongProjectInfoHolder: Boolean get() = true
    override fun lookForProjectsInDirectory() = false
    override fun isProjectFile(file: VirtualFile) = !file.isDirectory && file.name in setOf("go.mod", "go.work") && canOpenProject(file)
    override suspend fun openProjectAsync(virtualFile: VirtualFile, projectToClose: Project?, forceOpenInNewFrame: Boolean): Project? {
        return openGoProject(virtualFile, OpenProjectTask(forceOpenInNewFrame = forceOpenInNewFrame, projectToClose = projectToClose,
            isNewProject = true, useDefaultProjectAsTemplate = false))
    }
    private suspend fun openGoProject(virtualFile: VirtualFile, original: OpenProjectTask): Project? {
        val dir = root(virtualFile) ?: return null
        if (!canOpenProject(dir)) return null
        val path = dir.toNioPath()
        val goHome = withContext(Dispatchers.IO) { discoverGoSdkHome() }
        val options = original.copy(isNewProject = true, useDefaultProjectAsTemplate = false, projectRootDir = path,
            runConfigurators = false, createModule = false,
            beforeOpenTasks = original.beforeOpenTasks + listOf<suspend (Project) -> Boolean>({ project: Project ->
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
                        // Assign after module/root commits; startup reconciles the loaded model again.
                        if (goHome != null) attachGoSdk(project, goHome)
                    }
                }
                true
            }))
        return ProjectManagerEx.getInstanceEx().openProjectAsync(path, options)
    }
    override suspend fun openProjectAsync(virtualFile: VirtualFile, projectOpenOptions: ProjectOpenOptions): Project? {
        return openGoProject(virtualFile, projectOpenOptions.toOpenProjectTask())
    }
}
