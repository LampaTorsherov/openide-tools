package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.toOpenProjectTask
import com.intellij.ide.util.projectWizard.ModuleBuilder
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.projectRoots.*
import com.intellij.openapi.roots.ModifiableRootModel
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
    override fun isRelevantForFile(project: Project, file: VirtualFile) = file.extension == "go" || file.name in setOf("go.mod", "go.work")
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
        val sdk = selectGoSdk()
        model.sdk = sdk
        if (sdk != null) ProjectRootManager.getInstance(model.module.project).projectSdk = sdk
    }
}

/** No Java class roots, no download, no process execution during SDK registration. Call under write access. */
private fun selectGoSdk(): Sdk? {
    val home = GoToolchain.goRoot()?.toString() ?: return null
    val type = SdkType.findInstance(GoSdkType::class.java)
    val table = ProjectJdkTable.getInstance()
    table.allJdks.firstOrNull { it.sdkType == type && it.homePath == home }?.let { return it }
    val name = type.suggestSdkName(null, home)
    val unique = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { table.findJdk(it) == null }
    val sdk = table.createSdk(unique, type)
    val mod = sdk.sdkModificator
    mod.homePath = home
    mod.versionString = type.getVersionString(home)
    mod.commitChanges()
    table.addJdk(sdk)
    return sdk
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
        val options = original.copy(isNewProject = true, useDefaultProjectAsTemplate = false, projectRootDir = path,
            runConfigurators = false, createModule = false,
            beforeOpenTasks = original.beforeOpenTasks + listOf<suspend (Project) -> Boolean>({ project: Project ->
                withContext(Dispatchers.EDT) {
                    WriteAction.run<RuntimeException> {
                        val sdk = selectGoSdk()
                        ProjectRootManager.getInstance(project).projectSdk = sdk
                        val modules = ModuleManager.getInstance(project).getModifiableModel()
                        var modulesCommitted = false
                        try {
                            val module = modules.newModule(path.resolve(".idea/go-tools.iml").toString(), GO_MODULE)
                            modules.commit(); modulesCommitted = true
                            val model = ModuleRootManager.getInstance(module).modifiableModel
                            var rootCommitted = false
                            try {
                                model.addContentEntry(dir)
                                model.sdk = sdk
                                model.commit(); rootCommitted = true
                            } finally { if (!rootCommitted) model.dispose() }
                        } finally { if (!modulesCommitted) modules.dispose() }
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
