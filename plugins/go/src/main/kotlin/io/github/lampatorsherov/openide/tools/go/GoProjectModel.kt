package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.toOpenProjectTask
import com.intellij.ide.util.projectWizard.ModuleBuilder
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
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.projectImport.ProjectOpenProcessor
import com.intellij.icons.AllIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.Icon
import org.jdom.Element

internal const val GO_MODULE = "OPENIDE_GO_MODULE"
internal const val GO_SDK = "OpenIDE Go SDK"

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
    override fun getNodeIcon(isOpened: Boolean): Icon = AllIcons.Nodes.Module
    override fun isValidSdk(module: com.intellij.openapi.module.Module, sdk: Sdk?) = sdk?.sdkType is GoSdkType
}

class GoModuleBuilder : ModuleBuilder() {
    override fun getModuleType(): ModuleType<*> = ModuleTypeManager.getInstance().findByID(GO_MODULE)
    override fun setupRootModel(model: ModifiableRootModel) {
        doAddContentEntry(model)
        val project = model.module.project
        val sdk = GoToolchain.goRoot(project)?.let { selectGoSdk(project, it) }
        if (sdk != null) {
            ProjectRootManager.getInstance(project).projectSdk = sdk
            model.inheritSdk()
        } else model.sdk = null
    }
}

/** No Java class roots, no download, no process execution during SDK registration. Call under write access. */
private fun selectGoSdk(project: Project, root: Path): Sdk {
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
    val name = type.suggestSdkName(null, home)
    val unique = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { table.findJdk(it) == null }
    val sdk = table.createSdk(unique, type)
    val mod = sdk.sdkModificator
    mod.homePath = home
    mod.versionString = type.getVersionString(home)
    addGoSdkSources(mod, root)
    mod.commitChanges()
    table.addJdk(sdk)
    return sdk
}

/** Refresh the SDK directory before committing the model; SdkModificator resolves existing VFS files. */
internal fun discoverGoSdkHome(project: Project? = null): Path? = discoverSelectedGoSdkHome(ProbeSettings.goSelection(project))
private fun discoverSelectedGoSdkHome(selection: String): Path? = GoToolchain.goRootForSelection(selection)?.also { home ->
    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(home.resolve("src"))
}

/** URL-based roots avoid synchronous VFS refresh while holding the write lock. */
internal fun goRootUrl(path: Path): String = VirtualFileManager.constructUrl("file", path.toString().replace('\\', '/'))
private fun addGoSdkSources(mod: SdkModificator, home: Path) {
    val url = goRootUrl(home.resolve("src"))
    // Go distributions are source based. CLASSES exposes the SDK in the native tree;
    // SOURCES supplies library-source classification. No Java bytecode root is added.
    for (kind in listOf(OrderRootType.CLASSES, OrderRootType.SOURCES)) {
        mod.addRoot(url, kind)
    }
}
private fun reconcileGoSdkSources(sdk: Sdk, home: Path) {
    val url = goRootUrl(home.resolve("src"))
    if (listOf(OrderRootType.CLASSES, OrderRootType.SOURCES).all { url in sdk.rootProvider.getUrls(it) }) return
    val mod = sdk.sdkModificator
    for (kind in listOf(OrderRootType.CLASSES, OrderRootType.SOURCES)) {
        if (url !in sdk.rootProvider.getUrls(kind)) mod.addRoot(url, kind)
    }
    mod.commitChanges()
}

/** Only our dedicated modules are eligible. No conversion of existing JVM or mixed projects. */
internal fun isDedicatedGoProject(project: Project): Boolean = ReadAction.compute<Boolean, RuntimeException> {
    if (project.isDisposed || project.isDefault) return@compute false
    val modules = ModuleManager.getInstance(project).modules
    modules.isNotEmpty() && modules.all { ModuleType.get(it).id == GO_MODULE }
}

/** Called with write access on EDT, after the module model is committed. */
internal fun attachGoSdk(project: Project, home: Path) {
    if (!isDedicatedGoProject(project)) return
    val sdk = selectGoSdk(project, home)
    val projectRoots = ProjectRootManager.getInstance(project)
    if (projectRoots.projectSdk != sdk) projectRoots.projectSdk = sdk
    for (module in ModuleManager.getInstance(project).modules) {
        val roots = ModuleRootManager.getInstance(module)
        if (roots.isSdkInherited) continue
        val model = roots.modifiableModel
        var committed = false
        try {
            model.inheritSdk()
            model.commit(); committed = true
        } finally { if (!committed) model.dispose() }
    }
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
                else ProjectRootManager.getInstance(project).projectSdk = null
            }
            if (restart) LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(GoLspIntegrationProvider::class.java)
            else reconcileGoLspRoots(project)
            synchronizer.request()
        }
    }
}

/** Local SDK reconciliation plus optional automatic module synchronization on open. */
class GoSdkStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (!isDedicatedGoProject(project) || !isLocalProject(project)) return
        val selection = ProbeSettings.goSelection(project)
        val generation = project.getUserData(GO_SDK_GENERATION)
        val home = withContext(Dispatchers.IO) { discoverSelectedGoSdkHome(selection) }
        withContext(Dispatchers.EDT) {
            if (project.isDisposed || ProbeSettings.goSelection(project) != selection || project.getUserData(GO_SDK_GENERATION) != generation) return@withContext
            WriteAction.run<RuntimeException> {
                if (home != null) attachGoSdk(project, home)
                else if (selection.isNotBlank()) ProjectRootManager.getInstance(project).projectSdk = null
            }
            reconcileGoLspRoots(project)
            project.getService(GoLibrarySynchronizer::class.java).request()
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
