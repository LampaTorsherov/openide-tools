package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBTextField
import org.jdom.Element
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.SwingUtilities

/** Opt-in exact-SDK tests; never run against the user's live settings or sources.
 * These are native model/component fixtures, not a substitute for window/DPI or
 * IDE restart acceptance. */
class GoNativeAuditTest : BasePlatformTestCase() {
    // OpenIDE IC-263.7307.200.5: the bundled DataGrid action group has a
    // missing resource key. In the actual IDE BundleBase logs and falls back;
    // TestLoggerFactory instead throws, poisoning CustomActionsSchema before
    // our fixture can run. Permit ONLY the original resource lookup error,
    // not exceptions from services or unrelated ERRORs. Keep it in the XML
    // diagnostics and restore the framework's normal processor after the test.
    private var sdkLogScope: AutoCloseable? = null

    override fun setUp() {
        check(sdkLogScope == null)
        val processor = object : LoggedErrorProcessor() {
            override fun processError(category: String, message: String, details: Array<String>, t: Throwable?): Set<Action> {
                val knownKey = "'group.Console.TableResult.ColumnsList.Popup.text' is not found (baseBundleName=messages.DataGridBundle, bundle="
                val trace = t?.stackTrace.orEmpty().asSequence() + Thread.currentThread().stackTrace.asSequence()
                if (message.startsWith(knownKey) && trace.any {
                        it.className == "com.intellij.database.run.ui.columns.ColumnsListCustomizableGroupProvider" &&
                            it.methodName == "registerGroups"
                    }) {
                    System.err.println("OPENIDE SDK COMPATIBILITY (native fixture only): $message")
                    return Action.NONE
                }
                return super.processError(category, message, details, t)
            }
        }
        // Install before BasePlatformTestCase creates the platform fixture.
        // UsefulTestCase.runBare() is final on the pinned SDK.
        sdkLogScope = LoggedErrorProcessor.executeWith(processor)
        try {
            super.setUp()
        } catch (failure: Throwable) {
            // Do not leak a process-wide processor if fixture initialization fails.
            try {
                closeSdkLogScope()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    override fun tearDown() {
        // Platform cleanup itself can trigger CustomActionsSchema initialization.
        try {
            super.tearDown()
        } finally {
            closeSdkLogScope()
        }
    }

    private fun closeSdkLogScope() {
        val scope = sdkLogScope
        sdkLogScope = null
        scope?.close()
    }

    fun testBeforeLaunchStateRoundTrip() {
        val id = java.util.UUID.randomUUID().toString()
        for (enabled in listOf(false, true)) for (inherit in listOf(false, true)) {
            val original = GoBeforeRunTask().apply { toolId = id; inheritParent = inherit; isEnabled = enabled }
            val xml = com.intellij.util.xmlb.XmlSerializer.serialize(original.getState())
            val restored = GoBeforeRunTask().apply {
                isEnabled = !enabled
                loadState(com.intellij.util.xmlb.XmlSerializer.deserialize(xml, GoBeforeRunTask.Data::class.java))
            }
            assertEquals(original, restored)
            val cloned = restored.clone() as GoBeforeRunTask
            cloned.toolId = java.util.UUID.randomUUID().toString()
            assertEquals(id, restored.toolId)
            assertFalse(cloned == restored)
        }
    }

    fun testGlobalSettingsDraftDoesNotPublish() {
        val saved = ProbeSettings.get("semanticTokens")
        val enabled = ProbeSettings.enabled("semanticTokens")
        val config = GoProbeConfigurable()
        try {
            val component = config.createComponent()
            fun children(c: Component): Sequence<Component> = sequence {
                yield(c)
                if (c is Container) for (child in c.components) yieldAll(children(child))
            }
            val checkbox = children(component).filterIsInstance<javax.swing.JCheckBox>()
                .single { it.text == "Semantic highlighting" }
            assertEquals(enabled, checkbox.isSelected)
            checkbox.doClick()
            assertTrue(config.isModified())
            assertEquals(saved, ProbeSettings.get("semanticTokens"))
            config.reset()
            assertEquals(enabled, checkbox.isSelected)
            assertFalse(config.isModified())
            assertEquals(saved, ProbeSettings.get("semanticTokens"))
        } finally { config.disposeUIResources() }
    }

    fun testDocumentLexicalInvalidation() {
        val text = "// header\n" + "var x = 1\n".repeat(8000) + "func f() {"
        val document = EditorFactory.getInstance().createDocument(text)
        val cache = goDocumentIndent(document)
        assertEquals(GoIndent.State.CODE, cache.stateAt(document.charsSequence, document.textLength))
        WriteCommandAction.runWriteCommandAction(project, Runnable { document.replaceString(0, 2, "/*") })
        assertTrue(GoIndent.isProtected(cache.stateAt(document.charsSequence, document.textLength)))
        WriteCommandAction.runWriteCommandAction(project, Runnable { document.replaceString(0, 2, "//") })
        assertEquals(GoIndent.State.CODE, cache.stateAt(document.charsSequence, document.textLength))
    }

    fun testAdaptiveNativeFieldLayout() {
        val input = JBTextField("test value", 24)
        val policy = GoToolchainField().apply { text = "go1.27.5+auto" }
        val comment = GoComment("An explanatory message must stay readable when the settings card is narrowed. ".repeat(4))
        val actions = GoActionPanel().apply { repeat(4) { add(JButton("Action ${it + 1}")) } }
        val form = GoForm().apply { field("Value", input); field("Policy", policy); full(comment); full(actions); finish() }
        fun visit(component: Component) {
            if (component is Container) { component.doLayout(); component.components.filter { it.isVisible }.forEach(::visit) }
        }
        for (width in listOf(280, 540, 280)) {
            form.setSize(width, 1200)
            repeat(4) { visit(form) }
            for (control in listOf(input, policy, comment) + actions.components) {
                val bounds = SwingUtilities.convertRectangle(control.parent, control.bounds, form)
                assertTrue("control has no usable area", bounds.width > 0 && bounds.height > 0)
                assertTrue("control clips outside form", bounds.x >= 0 && bounds.x + bounds.width <= width && bounds.y + bounds.height <= form.height)
                if (control.parent === actions) assertTrue("action clips outside row", control.y + control.height <= actions.height)
            }
        }
        assertEquals("test value", input.text)
        assertEquals("go1.27.5+auto", policy.text)
    }

    fun testLiveDefaultRunTemplateApplyAndDetachedRoundTrip() {
        val defaultProject = ProjectManager.getInstance().defaultProject
        val manager = RunManager.getInstance(defaultProject)
        val factories = listOf(
            ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java).configurationFactories.single(),
            ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java).configurationFactories.single(),
            ConfigurationTypeUtil.findConfigurationType(GoCommandType::class.java).configurationFactories.single())
        for (factory in factories) {
            val live = manager.getConfigurationTemplate(factory).configuration as GoExecutionConfiguration
            val key = goRunTemplateKey(live.kind)
            val oldRaw = ProbeSettings.get(key)
            val oldXml = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
            try {
                val target = if (live.kind == GoExecutionKind.TOOL) "version" else "."
                live.target = target
                live.shareIntent = false
                live.captureIntent(GoRunLocalState(environment = mapOf("GO_AUDIT_FIXTURE" to "harmless")), resetMissingBinding = true)
                val editor = live.getConfigurationEditor()
                try {
                    editor.component
                    editor.resetFrom(live)
                    assertEquals("Reset must not publish the template", oldRaw, ProbeSettings.get(key))
                    val preview = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
                    assertNull(preview.getAttributeValue("goTarget"))
                    assertEquals(oldRaw, ProbeSettings.get(key))
                    editor.applyTo(live)
                } finally { Disposer.dispose(editor) }
                val xml = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
                val saved = ProbeSettings.get(key)
                assertFalse(saved.isBlank())
                assertEquals("harmless", live.local.environment["GO_AUDIT_FIXTURE"])
                assertNull(xml.getAttributeValue("goTarget"))
                val restored = factory.createTemplateConfiguration(defaultProject) as GoExecutionConfiguration
                restored.readExternal(xml)
                assertEquals(live.local, restored.local)
                val detachedEditor = restored.getConfigurationEditor()
                try {
                    detachedEditor.component
                    detachedEditor.resetFrom(restored)
                    detachedEditor.applyTo(restored)
                    assertEquals("Detached Apply cannot publish live template", saved, ProbeSettings.get(key))
                } finally { Disposer.dispose(detachedEditor) }
                val a = factory.createConfiguration("Audit A", live) as GoExecutionConfiguration
                val b = factory.createConfiguration("Audit B", live) as GoExecutionConfiguration
                assertFalse(a.localId == b.localId)
                a.editLocal(a.local.copy(environment = emptyMap()))
                assertEquals("harmless", b.local.environment["GO_AUDIT_FIXTURE"])
                assertEquals(saved, ProbeSettings.get(key))
            } finally {
                ProbeSettings.put(key, oldRaw)
                live.readExternal(oldXml)
            }
        }
    }
}
