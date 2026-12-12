package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.projectView.ProjectView
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.MarkupModelEx
import com.intellij.openapi.editor.ex.RangeHighlighterEx
import com.intellij.openapi.editor.impl.event.MarkupModelListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.editor.markup.MarkupModel
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.keymap.KeymapManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.components.JBTextField
import com.intellij.util.execution.ParametersListUtil
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.*

/** Read actual editor attributes; never request semantic tokens or change markup. */
internal object GoResearchAttributes {
    fun observe(editor: Editor, lifetime: Disposable) {
        val project = editor.project ?: return
        if (!GoResearchTrace.enabled(project)) return
        val id = GoResearchTrace.objectId(editor)
        fun attach(model: MarkupModel?, scope: String) {
            val native = model as? MarkupModelEx ?: return
            val count = java.util.concurrent.atomic.AtomicInteger()
            native.addMarkupModelListener(lifetime, object : MarkupModelListener {
                private fun record(h: RangeHighlighterEx, operation: String) {
                    val name = h.textAttributesKey?.externalName ?: return
                    if (!name.startsWith("OPENIDE_GO_") || count.incrementAndGet() > 350) return
                    // This callback can run under a platform markup lock: no queries, no repaint, no reads of source or scheme.
                    GoResearchTrace.event(project, "editor.markup.event", "editor=$id scope=$scope operation=$operation key=${GoResearchTrace.key(name)} layer=${h.layer} start=${h.startOffset} end=${h.endOffset}")
                }
                override fun afterAdded(highlighter: RangeHighlighterEx) = record(highlighter, "add")
                override fun beforeRemoved(highlighter: RangeHighlighterEx) = record(highlighter, "remove")
                override fun attributesChanged(highlighter: RangeHighlighterEx, renderersChanged: Boolean, fontStyleOrColorChanged: Boolean) = record(highlighter, "change")
            })
            GoResearchTrace.event(project, "editor.markup.listener", "editor=$id scope=$scope")
        }
        try {
            attach(editor.markupModel, "editor")
            attach(DocumentMarkupModel.forDocument(editor.document, project, false), "document")
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
        catch (e: Exception) { GoResearchTrace.event(project, "editor.listener.failure", "type=${e.javaClass.name}") }
    }

    fun capture(editor: Editor, reason: String) {
        val project = editor.project ?: return
        if (!GoResearchTrace.enabled(project) || editor.isDisposed) return
        val ex = editor as? EditorEx ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        if (file.extension != "go") return
        // Called on EDT at the existing install boundary or from the explicit action.
        try {
            val global = EditorColorsManager.getInstance().globalScheme
            val scheme = editor.colorsScheme
            val offset = editor.caretModel.offset
            val id = GoResearchTrace.objectId(editor)
            val syntax = SyntaxHighlighterFactory.getSyntaxHighlighter(file.fileType, project, file)
            GoResearchTrace.event(project, "editor.attributes", "reason=$reason editor=$id file=${GoResearchTrace.path(file.path)} offset=$offset " +
                "fileType=${file.fileType.javaClass.name} syntax=${syntax?.javaClass?.name} highlighter=${ex.highlighter.javaClass.name} " +
                "global=${GoResearchTrace.objectId(global)} scheme=${GoResearchTrace.objectId(scheme)} schemeClass=${scheme.javaClass.name} " +
                "icon=${file.fileType.icon?.iconWidth}x${file.fileType.icon?.iconHeight}")
            // Fixed keys; no source text or arbitrary color scheme names.
            (GoColors.semantic.values + listOf(com.intellij.openapi.editor.DefaultLanguageHighlighterColors.CONSTANT,
                com.intellij.openapi.editor.DefaultLanguageHighlighterColors.NUMBER)).distinct().forEach { k ->
                GoResearchTrace.event(project, "editor.key", "editor=$id reason=$reason key=${GoResearchTrace.key(k.externalName)} " +
                    "globalFont=${global.getAttributes(k)?.fontType} editorFont=${scheme.getAttributes(k)?.fontType}")
            }
            if (offset < editor.document.textLength) {
                val iterator = ex.highlighter.createIterator(offset)
                if (!iterator.atEnd()) GoResearchTrace.event(project, "editor.lexical", "editor=$id reason=$reason offset=$offset " +
                    "start=${iterator.start} end=${iterator.end} font=${iterator.textAttributes?.fontType} keys=${iterator.textAttributesKeys.map { GoResearchTrace.key(it.externalName) }}")
            }
            fun markup(model: MarkupModel?, scope: String) {
                val all = model?.allHighlighters ?: return
                val matching = all.asSequence().filter { it.isValid && it.startOffset <= offset && offset < it.endOffset }.take(40).toList()
                GoResearchTrace.event(project, "editor.markup.count", "editor=$id reason=$reason scope=$scope total=${all.size} captured=${matching.size}")
                for (h in matching) GoResearchTrace.event(project, "editor.markup", "editor=$id reason=$reason scope=$scope layer=${h.layer} start=${h.startOffset} end=${h.endOffset} " +
                    "key=${GoResearchTrace.key(h.textAttributesKey?.externalName)} globalFont=${h.getTextAttributes(global)?.fontType} editorFont=${h.getTextAttributes(scheme)?.fontType}")
            }
            markup(editor.markupModel, "editor")
            markup(DocumentMarkupModel.forDocument(editor.document, project, false), "document")
        } catch (e: com.intellij.openapi.progress.ProcessCanceledException) { throw e }
        catch (e: Exception) { GoResearchTrace.event(project, "editor.capture.failure", "type=${e.javaClass.name}") }
    }
}

class GoResearchCaptureAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = GoResearchTrace.enabled(e.project) }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!GoResearchTrace.enabled(project)) return
        val editor = e.getData(CommonDataKeys.EDITOR)
        GoResearchTrace.event(project, "manual.capture", "editor=${editor != null}")
        if (editor != null) GoResearchAttributes.capture(editor, "manual")
        val clients = com.intellij.platform.lsp.api.LspClientManager.getInstance(project).getClients(GoLspIntegrationProvider::class.java)
        GoResearchTrace.event(project, "manual.clients", "clients=${clients.size} descriptors=${clients.map { (it.descriptor as? GoLspDescriptor)?.researchId }}")
        val snapshot = project.getServiceIfCreated(GoLibrarySynchronizer::class.java)?.snapshot
        GoResearchTrace.event(project, "manual.snapshot", "status=${snapshot?.status} contexts=${snapshot?.contexts?.size}")
        // Observe actual files already present in the IDE, no refresh/scan.
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        if (file != null) GoResearchTrace.event(project, "manual.file", "file=${GoResearchTrace.mark(project, file)} type=${file.fileType.javaClass.name} typeIcon=${file.fileType.icon?.iconWidth}x${file.fileType.icon?.iconHeight} providerIcon=${GoFileIconProvider().getIcon(file, 0, project)?.iconWidth}")
    }
}

/** Explicit dummy-only UI experiment. Does not mutate actual SDKs, modules, settings or LSP. */
class GoResearchNativeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = GoResearchTrace.enabled(e.project) }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!GoResearchTrace.enabled(project)) return
        GoResearchTrace.event(project, "native.begin")
        val manager = ActionManager.getInstance()
        for (id in listOf("ShowProjectStructureSettings", "NewModule", "OpenIDETools.GoBuild")) {
            val action = manager.getAction(id)
            val count = KeymapManager.getInstance().activeKeymap.getShortcuts(id).size
            GoResearchTrace.event(project, "native.action", "id=$id class=${action?.javaClass?.name} shortcuts=$count")
        }
        // Presence is not behavioral proof. Class names below are research candidates only.
        for (name in listOf("com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel",
            "com.intellij.execution.ui.RunConfigurationFragmentedEditor", "com.intellij.execution.configuration.EnvironmentVariablesComponent",
            "com.intellij.execution.BeforeRunTaskProvider", "com.intellij.ide.macro.MacroManager")) {
            val exists = try { Class.forName(name, false, javaClass.classLoader); true } catch (_: ClassNotFoundException) { false } catch (_: LinkageError) { false }
            GoResearchTrace.event(project, "native.class", "name=$name available=$exists")
        }
        val before = sdkState(project)
        val draft = DummyConfigurable(project)
        val result = ShowSettingsUtil.getInstance().editConfigurable(project, "GoToolsResearchDummy", draft, true)
        GoResearchTrace.event(project, "native.dialog.return", "ok=$result applies=${draft.applies} baseline=${draft.baseline} sdkUnchanged=${before == sdkState(project)}")
        val table = ProjectJdkTable.getInstance(project)
        val type = com.intellij.openapi.projectRoots.SdkType.findInstance(GoSdkType::class.java)
        val detached = table.createSdk("Go Research detached ${GoResearchTrace.id()}", type)
        val mod = detached.sdkModificator
        mod.homePath = requireNotNull(project.basePath)
        GoResearchTrace.event(project, "native.sdk.detached", "unregistered=${table.allJdks.none { it === detached }} tableUnchanged=${before == sdkState(project)}")
        // No commitChanges or addJdk. Native model disposal with no mutation/commit. Not a proof of committing SDK edits.
        for (module in ModuleManager.getInstance(project).modules) {
            val roots = ModuleRootManager.getInstance(module)
            val prior = roots.contentRoots.map { it.url }.toSet()
            val model = roots.modifiableModel
            model.dispose()
            GoResearchTrace.event(project, "native.roots.disposed", "unchanged=${prior == roots.contentRoots.map { it.url }.toSet()}")
        }
        val parsed = ParametersListUtil.parse("alpha \"\" \"two words\" \"a;b\"")
        GoResearchTrace.event(project, "native.argv", "count=${parsed.size} empty=${parsed.any { it.isEmpty() }} exact=${parsed == listOf("alpha", "", "two words", "a;b")}")
        // Report candidate API availability; do not invoke unverified internals.
        GoResearchTrace.event(project, "native.runEditor", "scope=baseline-dummy")
        researchRunConfiguration(project)
        val root = project.basePath?.let { Path.of(it) }
        if (root != null) {
            val uri = root.toUri()
            GoResearchTrace.event(project, "native.path", "roundTrip=${runCatching { Path.of(uri) == root }.getOrDefault(false)} uri=${GoResearchTrace.uri(uri.toString())}")
        }
        // Real UI refresh, no synthetic root event; actual expansion is user-observed.
        ProjectView.getInstance(project).refresh()
        GoResearchTrace.event(project, "native.projectView.refresh")
        val n = NotificationGroupManager.getInstance().getNotificationGroup("Go Tools")
            .createNotification("Research probe: dummy notification", NotificationType.INFORMATION)
        n.addAction(NotificationAction.createSimple("Expire dummy notification") {
            GoResearchTrace.event(project, "native.notification.expire")
            n.expire()
        })
        n.notify(project)
        GoResearchTrace.event(project, "native.notification.shown")
        val values = listOf("a/main.go:9:47", "b/main.go:9:47")
        JBPopupFactory.getInstance().createPopupChooserBuilder(values)
            .setRenderer(object : ColoredListCellRenderer<String>() {
                override fun customizeCellRenderer(list: JList<out String>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    append(value.orEmpty())
                }
            })
            .setNamerForFiltering { it }
            .setItemChosenCallback { GoResearchTrace.event(project, "native.chooser.selected", "index=${values.indexOf(it)}") }
            .createPopup().showCenteredInCurrentWindow(project)
        GoResearchTrace.event(project, "native.end")
    }
    private fun sdkState(project: Project) = ProjectJdkTable.getInstance(project).allJdks.map {
        listOf(it.name, it.homePath, it.versionString, it.sdkType.javaClass.name)
    }
    private class DummyConfigurable(private val project: Project) : Configurable {
        var baseline = "initial"
            private set
        var applies = 0
            private set
        private var field: JBTextField? = null
        override fun getDisplayName() = "Go Research — dummy draft"
        override fun createComponent(): JComponent = JPanel(BorderLayout(8, 8)).apply {
            add(JLabel("Dummy value: initial / applied / blank is invalid. No project settings are written."), BorderLayout.NORTH)
            add(JBTextField(baseline, 25).also { field = it }, BorderLayout.CENTER)
            GoResearchTrace.event(project, "native.dialog.create")
        }
        override fun isModified() = field?.text?.let { it != baseline } == true
        override fun reset() { field?.text = baseline; GoResearchTrace.event(project, "native.dialog.reset") }
        override fun apply() {
            val next = field?.text.orEmpty()
            if (next.isBlank()) { GoResearchTrace.event(project, "native.dialog.invalid"); throw ConfigurationException("Dummy value must not be blank") }
            // Only fixed values are logged; arbitrary text is never included.
            baseline = if (next == "initial" || next == "applied") next else "other"
            field?.text = baseline
            applies++
            GoResearchTrace.event(project, "native.dialog.apply", "count=$applies baseline=$baseline")
        }
        override fun disposeUIResources() { field = null; GoResearchTrace.event(project, "native.dialog.dispose") }
    }
}
