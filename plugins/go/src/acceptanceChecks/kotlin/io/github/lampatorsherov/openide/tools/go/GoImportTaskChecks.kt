package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.projectImport.ProjectOpenedCallback
import java.nio.file.Path

/** Exercise the real SDK's composed callbacks without opening extra projects. */
internal suspend fun checkGoImportTask(fixture: Project, module: Module, root: Path) {
    for (frame in listOf("default", "new", "reuse")) {
        for (allow in listOf(false, true)) for (openFile in listOf(false, true)) {
            val events = mutableListOf<String>()
            val original = OpenProjectTask {
                forceOpenInNewFrame = frame == "new"
                forceReuseFrame = frame == "reuse"
                projectToClose = fixture.takeIf { frame == "reuse" }
                this.project = fixture.takeIf { frame == "default" }
                createModule = this.project == null
                projectName = "Go import"
                projectWorkspaceId = "workspace"
                projectFrameTypeId = "frame"
                line = 23
                column = 11
                showWelcomeScreen = false
                isProjectCreatedWithWizard = true
                useDefaultProjectAsTemplate = true
                runConfigurators = true
                runConversionBeforeOpen = false
                preloadServices = false
                preventIprLookup = true
                processorChooser = { it.first() }
                implOptions = Any()
                opensFileAfterProjectOpen = openFile
                beforeInitTasks = listOf({ events.add("init1") }, { events.add("init2") })
                beforeOpenTasks = listOf({ events.add("check1"); allow }, { events.add("check2"); true })
                preparedToOpen = { check(it === module); events.add("prepare") }
                callback = ProjectOpenedCallback { opened, created ->
                    check(opened === fixture && created === module)
                    events.add("opened")
                }
            }
            val task = goImportTask(original, root) { check(it === fixture); events.add("create"); true }
            check(task.isNewProject && !task.useDefaultProjectAsTemplate && task.projectRootDir == root)
            check(task.runConfigurators == false && !task.createModule)
            check(task.forceOpenInNewFrame == original.forceOpenInNewFrame && task.forceReuseFrame == original.forceReuseFrame)
            check(task.project === original.project && task.projectToClose === original.projectToClose)
            check(task.projectName == "Go import" && task.projectWorkspaceId == "workspace" && task.projectFrameTypeId == "frame")
            check(task.line == 23 && task.column == 11 && !task.showWelcomeScreen && task.isProjectCreatedWithWizard)
            check(!task.runConversionBeforeOpen && !task.preloadServices && task.preventIprLookup)
            check(task.processorChooser === original.processorChooser && task.callback === original.callback)
            check(task.implOptions == original.implOptions && task.opensFileAfterProjectOpen == openFile)
            check(original.beforeOpenTasks.size == 2 && task.beforeOpenTasks.size == 3)
            checkNotNull(task.beforeInit)(fixture)
            check(checkNotNull(task.beforeOpen)(fixture) == allow)
            if (allow) {
                checkNotNull(task.preparedToOpen)(module)
                checkNotNull(task.callback).projectOpened(fixture, module)
            }
            val expected = listOf("init1", "init2", "check1") +
                if (allow) listOf("check2", "create", "prepare", "opened") else emptyList()
            check(events == expected) { "Go import callback order ($frame, $allow, $openFile): $events" }
        }
    }
}
