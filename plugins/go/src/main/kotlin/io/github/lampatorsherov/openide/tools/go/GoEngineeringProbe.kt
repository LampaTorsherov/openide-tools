package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClientManager
import org.eclipse.lsp4j.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.charset.StandardCharsets

class GoEngineeringProbe : DumbAwareAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!TrustedProjects.isProjectTrusted(project)) {
            Messages.showInfoMessage(project, "Trust the disposable probe project first.", "Go Tools Engineering Probe")
            return
        }
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        val text = e.getData(CommonDataKeys.EDITOR)?.document?.text.orEmpty()
        object : Task.Backgroundable(project, "Go Tools Engineering Probe", true) {
            private var report: Path? = null
            override fun run(indicator: ProgressIndicator) {
                val out = StringBuilder("Go Engineering diagnostics 0.2.0\nBuild: ${ApplicationInfo.getInstance().build.asString()}\n")
                out.appendLine("No source text, environment dump, credentials or endpoint addresses included.")
                section(out, "Project model") { projectSnapshot(project) }
                indicator.checkCanceled()
                section(out, "Existing native LSP session") { lspSnapshot(project, file, text, indicator) }
                indicator.checkCanceled()
                section(out, "Tool discovery, build, test and DAP") {
                    if (!isLocalProject(project)) "SKIP: not a bound local project"
                    else LocalToolProbe.run(indicator)
                }
                indicator.checkCanceled()
                section(out, "Native UI and lifecycle API visibility") { probeClasses(javaClass.classLoader, listOf(
                    "com.intellij.codeInsight.codeVision.CodeVisionProvider",
                    "com.intellij.codeInsight.hints.InlayHintsProvider",
                    "com.intellij.codeInsight.daemon.LineMarkerProvider",
                    "com.intellij.execution.configurations.ConfigurationType",
                    "com.intellij.execution.RunManager",
                    "com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil",
                    "com.intellij.xdebugger.XDebuggerManager",
                    "com.intellij.xdebugger.XDebugProcess",
                    "com.intellij.xdebugger.breakpoints.XLineBreakpointType",
                    "org.eclipse.lsp4j.debug.services.IDebugProtocolServer",
                    "com.intellij.projectImport.ProjectOpenProcessor",
                    "com.intellij.openapi.projectRoots.impl.ExistingJdkConfigurationActivity",
                    "com.intellij.openapi.projectRoots.impl.jdkDownloader.JdkAuto"
                )) }
                report = Files.createTempFile("openide-go-engineering-", ".txt")
                Files.writeString(report!!, out.toString(), StandardCharsets.UTF_8)
            }
            override fun onSuccess() {
                if (!project.isDisposed) Messages.showInfoMessage(project,
                    "Probe finished. Send this report to the maintainer:\n${report}", "Go Tools Engineering Probe")
            }
            override fun onThrowable(error: Throwable) {
                if (!project.isDisposed) Messages.showErrorDialog(project, error.javaClass.name, "Go Tools Engineering Probe")
            }
        }.queue()
    }
}

internal fun section(out: StringBuilder, title: String, action: () -> String) {
    out.appendLine("\n=== $title ===")
    try { out.appendLine(action()) }
    catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
    catch (e: Exception) { out.appendLine("ERROR: ${e.javaClass.name}") }
    catch (e: LinkageError) { out.appendLine("LINKAGE ERROR: ${e.javaClass.name}") }
}

internal fun probeClasses(loader: ClassLoader, names: List<String>) = names.joinToString("\n") { name ->
    try {
        val type = Class.forName(name, false, loader)
        "$name: visible (${type.declaredMethods.size} declared methods)"
    } catch (e: Exception) { "$name: ${e.javaClass.simpleName}" }
    catch (e: LinkageError) { "$name: ${e.javaClass.simpleName}" }
}

private fun sdkKind(sdk: com.intellij.openapi.projectRoots.Sdk?) = when {
    sdk == null -> "none"
    sdk.sdkType is GoSdkType -> "Go"
    else -> "other"
}

private fun projectSnapshot(project: Project): String = ReadAction.computeBlocking<String, RuntimeException> {
    if (project.isDisposed) return@computeBlocking "SKIP: disposed project"
    buildString {
        appendLine("Project SDK type: ${sdkKind(ProjectRootManager.getInstance(project).projectSdk)}")
        val modules = ModuleManager.getInstance(project).modules
        appendLine("Modules: ${modules.size}")
        modules.forEachIndexed { index, module ->
            val roots = ModuleRootManager.getInstance(module)
            appendLine("Module ${index + 1}: type=${if (ModuleType.get(module) is GoModuleType) "Go" else "other"}; sdk=${sdkKind(roots.sdk)}; contentRoots=${roots.contentRoots.size}; orderEntries=${roots.orderEntries.size}")
        }
        appendLine("Snapshot only: no SDK search or model modification performed. Global JDK indexing and startup work are not proved absent by this snapshot.")
    }
}

private fun lspSnapshot(project: Project, file: VirtualFile?, text: String, indicator: ProgressIndicator): String = buildString {
    val clients = LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
    appendLine("Client count: ${clients.size}; states: ${clients.map { it.state }}")
    val client = clients.singleOrNull { it.state.toString().equals("Running", ignoreCase = true) }
    if (client == null) { appendLine("SKIP: expected exactly one running gopls client"); return@buildString }
    val descriptor = client.descriptor as? GoLspDescriptor
    val currentSettings = ProbeSettings.configuration(project) + mapOf("buildFlags" to ProbeSettings.projectConfiguration(project).packageFlags)
    fun summary(settings: Map<String, Any>?) = settings?.let { values ->
        val booleanKeys = listOf("gofumpt", "semanticTokens", "linksInHover")
        val mapKeys = listOf("hints", "codelenses")
        booleanKeys.associateWith { values[it] as? Boolean } + mapKeys.associateWith { (values[it] as? Map<*, *>)?.values?.count { v -> v == true } }
    }
    appendLine("Current saved editor settings (selected fields): ${summary(currentSettings)}")
    appendLine("Settings at initialization (selected fields): ${summary(descriptor?.probeConfiguration)}")
    if (descriptor != null && descriptor.probeConfiguration != currentSettings) {
        appendLine("STALE SESSION: restart OpenIDE before evaluating editor settings.")
    }
    appendLine("Configuration response count is not proof the server accepted every setting.")
    appendLine("workspace/configuration calls: ${descriptor?.configurationRequests?.get()}")
    val result = client.initializeResult
    appendLine("Server version advertised: ${!result?.serverInfo?.version.isNullOrBlank()}")
    appendLine("Server capabilities advertised: ${result?.capabilities != null}")
    if (file == null || !file.isValid || file.name != "probe.go" || !text.contains("type ProbeGreeter interface") || !text.contains("func ProbeSay(")) {
        appendLine("SKIP semantic fixture assertions: open engineering-go/probe.go with editor focused."); return@buildString
    }
    fun position(marker: String, symbol: String): Position {
        val start = text.indexOf(marker)
        require(start >= 0)
        val offset = start + marker.indexOf(symbol).also { require(it >= 0) }
        return Position(text.substring(0, offset).count { it == '\n' }, offset - (text.lastIndexOf('\n', offset - 1) + 1))
    }
    val id = client.getDocumentIdentifier(file)
    val say = position("func ProbeSay(", "ProbeSay")
    val iface = position("type ProbeGreeter interface", "ProbeGreeter")
    val concrete = position("type ProbeEnglish struct", "ProbeEnglish")
    val pointer = position("type ProbePointer struct", "ProbePointer")
    val range = Range(Position(0, 0), Position(text.count { it == '\n' }, text.substringAfterLast('\n').length))
    fun check(label: String, action: () -> Any?) {
        indicator.checkCanceled()
        section(this, label) { action()?.toString() ?: "NO RESPONSE (timeout, unavailable or null)" }
    }
    check("References to ProbeSay (expect at least 2 in probe.go, 2 in tests)") {
        client.sendRequestSync(5000) { it.textDocumentService.references(ReferenceParams(id, say, ReferenceContext(false))) }?.let { refs ->
            "total=${refs.size}; currentFile=${refs.count { goUriNamesFile(client, it.uri, file) }}"
        }
    }
    for ((label, pos) in listOf("Interface -> implementations" to iface, "Value type -> interfaces" to concrete, "Pointer type -> interfaces" to pointer)) {
        check(label) {
            client.sendRequestSync(5000) { it.textDocumentService.implementation(ImplementationParams(id, pos)) }?.let { matches ->
                "targets=${if (matches.isLeft) matches.left.size else matches.right.size}"
            }
        }
    }
    check("Document symbols") { client.sendRequestSync(5000) { it.textDocumentService.documentSymbol(DocumentSymbolParams(id)) }?.size }
    check("Inlay hints") { client.sendRequestSync(5000) { it.textDocumentService.inlayHint(InlayHintParams(id, range)) }?.size }
    check("Code actions at interface declaration (read only)") {
        client.sendRequestSync(5000) { it.textDocumentService.codeAction(CodeActionParams(id, Range(iface, iface), CodeActionContext(emptyList()))) }?.let { actions -> "total=${actions.size}; commands=${actions.count { it.isLeft }}" }
    }
    check("Formatting (not applied)") {
        client.sendRequestSync(5000) { it.textDocumentService.formatting(DocumentFormattingParams(id, FormattingOptions(4, true))) }?.size
    }
    appendLine("No edits, commands or second LSP server were launched by this probe.")
}
