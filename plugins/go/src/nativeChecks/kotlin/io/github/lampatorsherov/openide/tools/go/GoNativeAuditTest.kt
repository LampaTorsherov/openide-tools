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
import java.awt.Dimension
import javax.swing.JButton
import javax.swing.SwingUtilities

/** Same narrowly scoped bundled-DataGrid compatibility exception for both fixtures. */
private fun goNativeSdkLogScope(): AutoCloseable {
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
    return LoggedErrorProcessor.executeWith(processor)
}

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
        sdkLogScope = goNativeSdkLogScope()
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

    fun testGoDebugRegistration() {
        val lookup = com.intellij.xdebugger.XDebuggerUtil.getInstance()
        val type = requireNotNull(lookup.findBreakpointType(GoLineBreakpointType::class.java))
        assertEquals("openide.go.line", type.id)
        assertFalse(type.canPutAt(myFixture.configureByText("plain.txt", "package main").virtualFile, 0, project))
        val manager = com.intellij.xdebugger.XDebuggerManager.getInstance(project).breakpointManager
        val panic = requireNotNull(lookup.findBreakpointType(GoPanicBreakpointType::class.java))
        val fatal = requireNotNull(lookup.findBreakpointType(GoThrowBreakpointType::class.java))
        assertTrue(manager.getDefaultBreakpoints(panic).single().isEnabled)
        assertTrue(manager.getDefaultBreakpoints(fatal).single().isEnabled)
        assertNotNull(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("OpenIDETools.GoWatchpoints"))
        assertNotNull(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("OpenIDETools.GoDisassembly"))
        val function = requireNotNull(lookup.findBreakpointType(GoFunctionBreakpointType::class.java))
        val instruction = requireNotNull(lookup.findBreakpointType(GoInstructionBreakpointType::class.java))
        for ((targetType, value) in listOf(function to "main.finish", instruction to "0x401000")) {
            val props = GoTargetProperties().apply { target = value }
            val xml = com.intellij.util.xmlb.XmlSerializer.serialize(props.state)
            val copy = GoTargetProperties().apply {
                loadState(com.intellij.util.xmlb.XmlSerializer.deserialize(xml, GoTargetProperties::class.java))
            }
            com.intellij.openapi.application.WriteAction.run<RuntimeException> {
                val point = manager.addBreakpoint(targetType, copy)
                try {
                    assertEquals(value, targetType.getDisplayText(point))
                    assertTrue(point.isEnabled)
                } finally { manager.removeBreakpoint(point) }
            }
        }
        fun config(type: Class<out com.intellij.execution.configurations.ConfigurationType>): GoExecutionConfiguration {
            val factory = ConfigurationTypeUtil.findConfigurationType(type).configurationFactories.single()
            return RunManager.getInstance(project).createConfiguration("Debug fixture", factory).configuration as GoExecutionConfiguration
        }
        fun runner(cfg: GoExecutionConfiguration) = com.intellij.execution.runners.ProgramRunner.getRunner("Debug", cfg)
        fun coverage(cfg: GoExecutionConfiguration) = com.intellij.execution.runners.ProgramRunner.getRunner("Coverage", cfg)
        assertNotNull(goCoverageExecutor())
        val build = config(GoBuildType::class.java)
        assertTrue(coverage(build) is GoCoverageRunner)
        assertTrue(runner(build) is GoDebugRunner)
        build.buildOnly = true
        assertNull(coverage(build))
        assertNull(coverage(config(GoCommandType::class.java)))
        assertNull(runner(build))
        assertNull(runner(config(GoCommandType::class.java)))
        val test = config(GoTestType::class.java)
        for (kind in GoTargetKind.entries) {
            test.targetKind = kind
            assertTrue(coverage(test) is GoCoverageRunner)
        }
        test.targetKind = GoTargetKind.PACKAGE
        test.target = "."
        assertTrue(runner(test) is GoDebugRunner)
        test.testMode = GoTestMode.BENCHMARK
        assertTrue(runner(test) is GoDebugRunner)
        test.target = "./..."
        assertNull(runner(test))
        test.target = "."
        test.testMode = GoTestMode.FUZZ
        test.pattern = ".*"
        assertNull(runner(test))
        test.pattern = "FuzzRead/seed#0"
        assertTrue(runner(test) is GoDebugRunner)
    }


    fun testGoCoverageSuiteRoundTrip() {
        val engine = com.intellij.coverage.CoverageEngine.EP_NAME.findExtensionOrFail(GoCoverageEngine::class.java)
        val runner = com.intellij.coverage.CoverageRunner.getInstance(GoCoverageDataRunner::class.java)
        val manager = com.intellij.coverage.CoverageDataManager.getInstance(project)
        val directory = java.nio.file.Files.createTempDirectory(com.intellij.openapi.application.PathManager.getSystemDir(), "go-native-coverage-")
        val profile = java.nio.file.Files.writeString(directory.resolve("suite.gocover"), "owned fixture")
        var registered: com.intellij.coverage.CoverageSuite? = null
        try {
            val suite = requireNotNull(manager.addCoverageSuite("Go Coverage Native", com.intellij.coverage.DefaultCoverageFileProvider(profile),
                emptyArray(), 1234L, null, runner, false, false))
            registered = suite
            assertTrue(suite is GoVisualSuite)
            assertFalse(suite.canRemove())
            assertTrue(java.nio.file.Files.exists(profile))
            assertTrue(suite in manager.suites)
            val state = Element("SUITE")
            suite.writeExternal(state)
            val restored = engine.createEmptyCoverageSuite(runner) as GoVisualSuite
            restored.project = project
            restored.readExternal(state)
            assertEquals(suite.presentableName, restored.presentableName)
            assertEquals(1234L, restored.lastCoverageTimeStamp)
            assertEquals(java.nio.file.Path.of(profile.toString()), java.nio.file.Path.of(restored.coverageDataFileName))
            assertEquals(runner.id, restored.runner.id)
            assertFalse(restored.canRemove())
            assertTrue(restored.isValid)
            manager.unregisterCoverageSuite(suite)
            registered = null
            assertFalse(suite in manager.suites)
            assertTrue(java.nio.file.Files.exists(profile))
        } finally {
            registered?.let(manager::unregisterCoverageSuite)
            java.nio.file.Files.deleteIfExists(profile)
            java.nio.file.Files.deleteIfExists(directory)
        }
    }

    fun testGoCoverageConfigurationRoundTrip() {
        val factory = ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java).configurationFactories.single()
        val manager = RunManager.getInstance(project)
        fun fresh() = manager.createConfiguration("Coverage config", factory).configuration as GoExecutionConfiguration
        val source = fresh()
        val policy = GoCoveragePolicy(GoCoverageMode.ATOMIC, GoCoverageScope.CUSTOM, "./a,./b")
        source.coveragePolicy = policy
        source.shareIntent = true
        source.target = "."
        source.captureIntent(source.local, resetMissingBinding = true)
        val state = Element("configuration")
        source.writeExternal(state)
        assertEquals(policy.encode(), state.getAttributeValue("goCoverage"))
        val restored = fresh()
        restored.readExternal(state)
        assertEquals(policy, restored.coveragePolicy)
        assertEquals(policy, (restored.clone() as GoExecutionConfiguration).coveragePolicy)
        restored.coveragePolicy = null
        val inherited = Element("configuration")
        restored.writeExternal(inherited)
        assertNull(GoCoveragePolicy.decode(inherited.getAttributeValue("goCoverage")))
        assertNotNull(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("SwitchCoverage"))
        for (name in listOf("GoImportCoverage", "GoExportOriginal", "GoExportCombined", "GoExportHtml", "GoCompareCoverage", "GoDeleteCoverage")) {
            assertNotNull(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("OpenIDETools.$name"))
        }
        // Private configuration intent must carry overrides through the existing
        // local state and must never leak them into portable XML.
        source.shareIntent = false
        source.captureIntent(source.local)
        assertEquals(policy.encode(), source.local.privateIntent["goCoverage"])
        val privateState = Element("configuration")
        source.writeExternal(privateState)
        assertNull(privateState.getAttributeValue("goCoverage"))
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
        val saved = GoSettings.get("semanticTokens")
        val enabled = GoSettings.enabled("semanticTokens")
        val config = GoSettingsConfigurable()
        try {
            val component = config.createComponent()
            fun children(c: Component): Sequence<Component> = sequence {
                yield(c)
                if (c is Container) for (child in c.components) yieldAll(children(child))
            }
            val lint = GoLintConfigurable()
            val initial = GoLintSettings.get().state.copy()
            try {
                val page = lint.createComponent()
                lint.reset()
                val path = children(page).filterIsInstance<javax.swing.JTextField>().single { it.name == "Go lint executable" }
                val optIn = children(page).filterIsInstance<javax.swing.JCheckBox>().single { it.text == "Enable golangci-lint" }
                val afterSave = children(page).filterIsInstance<javax.swing.JCheckBox>()
                    .single { it.text == "Check package after saving Go files" }
                assertFalse(afterSave.isSelected)
                assertFalse(afterSave.isEnabled)
                assertFalse(initial.onSave)
                val grid = children(page).filterIsInstance<javax.swing.JTable>().single { it.name == "Go lint rules" }
                val cpus = children(page).filterIsInstance<javax.swing.JTextField>().single { it.name == "Go lint CPUs" }
                val load = children(page).filterIsInstance<javax.swing.JButton>().single { it.text == "Load linters" }
                assertFalse(load.isEnabled)
                assertFalse(cpus.isEnabled)
                assertEquals(0, grid.rowCount)
                assertEquals(2, grid.columnCount)
                assertEquals(Boolean::class.javaObjectType, grid.getColumnClass(0))
                assertEquals("", initial.only)
                assertEquals(0, initial.concurrency)
                val controls = GoLintDefaults()
                val form = GoForm()
                controls.addTo(form) { error("Unexpected CLI launch") }
                val stored = initial.copy(only = "errcheck,govet", concurrency = 2)
                controls.reset(stored)
                controls.activate(true)
                val list = children(form).filterIsInstance<javax.swing.JTable>().single()
                val input = children(form).filterIsInstance<javax.swing.JTextField>().single { it.name == "Go lint CPUs" }
                val search = children(form).filterIsInstance<javax.swing.JTextField>().single { it.name == "Go lint filter" }
                assertEquals("2", input.text)
                assertEquals(2, list.rowCount)
                search.text = "VET"
                assertEquals(1, list.rowCount)
                assertEquals("govet", list.getValueAt(0, 1))
                list.setValueAt(false, 0, 0)
                assertEquals("errcheck", controls.draft(initial).only)
                for (bad in listOf("-2", "0", "1025", "1.5", "--fix")) {
                    input.text = bad
                    assertTrue(runCatching { controls.validate(controls.draft(initial)) }.exceptionOrNull()
                        is com.intellij.openapi.options.ConfigurationException)
                }
                controls.reset(stored)
                assertEquals(stored, controls.draft(initial))
                assertEquals(initial, GoLintSettings.get().state)
                path.text = "missing-lint-fixture"
                assertTrue(lint.isModified())
                assertFalse(optIn.isEnabled)
                assertFalse(optIn.isSelected)
                assertFalse(afterSave.isEnabled)
                assertFalse(afterSave.isSelected)
                assertEquals(initial, GoLintSettings.get().state)
                lint.reset()
                assertFalse(lint.isModified())
                assertEquals(initial.executable, path.text)
            } finally { lint.disposeUIResources() }
            val session = project.getService(GoLintSession::class.java)
            val view = GoLintView(project, session)
            session.pane = view
            try {
                val file = myFixture.addFileToProject("lintsave/saved.go", "package lintsave\n").virtualFile
                session.saved(file)
                assertFalse(session.pendingSave)
                assertFalse(view.busy)
                val root = java.nio.file.Path.of("lintFixture").toAbsolutePath()
                val rows = (1..10000).map {
                    GoLintRow(GoLintIssue("rule", "finding $it", "", root.resolve("file$it.go").toString(), it, 0), null, null)
                }
                val batch = GoLintBatch(GoLintTarget(root, false), GoLintReport(null, root, null, "fixture", emptyList()),
                    rows, emptyMap(), emptyMap())
                view.publish(listOf(GoLintRun(batch, emptyMap())), emptyMap())
                val table = children(view).filterIsInstance<javax.swing.JTable>().single { it.name == "Go lint results" }
                val files = children(view).filterIsInstance<javax.swing.JComboBox<*>>().single { it.name == "Go lint files" }
                assertEquals(10000, table.rowCount)
                files.selectedIndex = files.itemCount - 1
                assertEquals(1, table.rowCount)
                session.clear()
                assertEquals(0, table.rowCount)
            } finally { Disposer.dispose(view) }
            assertNull(session.pane)
            val checkbox = children(component).filterIsInstance<javax.swing.JCheckBox>()
                .single { it.text == "Semantic highlighting" }
            assertEquals(enabled, checkbox.isSelected)
            checkbox.doClick()
            assertTrue(config.isModified())
            assertEquals(saved, GoSettings.get("semanticTokens"))
            config.reset()
            assertEquals(enabled, checkbox.isSelected)
            assertFalse(config.isModified())
            assertEquals(saved, GoSettings.get("semanticTokens"))
            val entry = children(component).filterIsInstance<javax.swing.JCheckBox>().single { it.text == "Stop on entry" }
            val before = GoSettings.get("debug.entry")
            entry.doClick()
            assertTrue(config.isModified())
            config.reset()
            assertFalse(config.isModified())
            assertEquals(before, GoSettings.get("debug.entry"))
            val tabs = children(component).filterIsInstance<javax.swing.JTabbedPane>().single()
            config.enableSearch("gopls analyzers")!!.run()
            assertEquals("Analyzers", tabs.getTitleAt(tabs.selectedIndex))
            val table = children(tabs.selectedComponent).filterIsInstance<javax.swing.JTable>().single()
            assertEquals("Override", table.getColumnName(2))
            assertEquals("Effective", table.getColumnName(3))
            assertEquals("From", table.getColumnName(4))
            assertEquals("Source", table.getColumnName(5))
            val controls = children(tabs.selectedComponent).filterIsInstance<javax.swing.JComboBox<*>>().toList()
            val group = controls.single { it.accessibleContext.accessibleName == "Staticcheck" }
            assertFalse(group.isEnabled)
            assertEquals("Default", group.selectedItem)
            controls.single { it.accessibleContext.accessibleName == "Analyzer source" }.selectedItem = "Modernize"
            controls.single { it.accessibleContext.accessibleName == "Analyzer state" }.selectedItem = "Overridden"
            assertEquals(0, table.rowCount)
            assertFalse(config.isModified())
            config.enableSearch("diagnosticsDelay")!!.run()
            assertEquals("gopls", tabs.getTitleAt(tabs.selectedIndex))
            val settings = children(tabs.selectedComponent).filterIsInstance<javax.swing.JTable>().single()
            assertEquals(0, settings.rowCount)
            assertEquals("Effective", settings.getColumnName(2))
            assertFalse(config.isModified())
            val local = GoSettings.semanticObject("""{"gofumpt":false,"hints":{"parameterNames":false},"codelenses":{"test":false}}""", true)
            val merged = GoSettings.combineOptions(true, mapOf("hints" to mapOf("ignoredError" to true)), local)
            assertEquals(mapOf("ignoredError" to true, "parameterNames" to false), merged["hints"])
            assertEquals("Off", merged["vulncheck"])
            assertEquals(false, (merged["codelenses"] as Map<*, *>)["run_govulncheck"])
            assertEquals(false, (merged["codelenses"] as Map<*, *>)["test"])
            assertTrue(runCatching { GoSettings.semanticObject("""{"codelenses":{"vulncheck":true}}""", true) }.isFailure)
            config.enableSearch("advanced gopls JSON")!!.run()
            assertEquals("Advanced", tabs.getTitleAt(tabs.selectedIndex))
            val json = children(component).filterIsInstance<GoAdvancedJson>().single()
            assertEquals("Advanced gopls JSON", json.accessibleContext.accessibleName)
            val raw = "  {\n  \"uiFixture\": true\n}  \n"
            json.resetRaw(raw)
            assertEquals(raw, json.text)
            assertEquals(true, GoSettings.semanticObject(json.text)["uiFixture"])
            json.replaceDraft(GoAnalyzerDraft(raw).edit("assign", false))
            assertEquals(false, (GoSettings.semanticObject(json.text)["analyses"] as Map<*, *>)["assign"])
            json.actionMap.get("go.json.undo").actionPerformed(java.awt.event.ActionEvent(json, 0, "undo"))
            assertEquals(raw, json.text)
            json.document.insertString(json.document.length, " ", null)
            json.actionMap.get("go.json.undo").actionPerformed(java.awt.event.ActionEvent(json, 0, "undo"))
            assertEquals(raw, json.text)
            json.text = "{"
            assertTrue(runCatching { GoSettings.semanticObject(json.text) }.isFailure)
            json.text = "{\"gofumpt\": true}"
            assertTrue(runCatching { GoSettings.semanticObject(json.text) }.isFailure)
            config.reset()
            assertEquals(GoSettings.get("advanced"), json.text)
            assertFalse(config.isModified())
        } finally { config.disposeUIResources() }
    }

    fun testDocumentLexicalInvalidation() {
        checkGoTemplates()
        val text = "// header\n" + "var x = 1\n".repeat(8000) + "func f() {"
        val document = EditorFactory.getInstance().createDocument(text)
        val cache = goDocumentIndent(document)
        assertEquals(GoIndent.State.CODE, cache.stateAt(document.charsSequence, document.textLength))
        WriteCommandAction.runWriteCommandAction(project, Runnable { document.replaceString(0, 2, "/*") })
        assertTrue(GoIndent.isProtected(cache.stateAt(document.charsSequence, document.textLength)))
        WriteCommandAction.runWriteCommandAction(project, Runnable { document.replaceString(0, 2, "//") })
        assertEquals(GoIndent.State.CODE, cache.stateAt(document.charsSequence, document.textLength))
    }

    private fun checkGoTemplates() {
        val manager = com.intellij.ide.fileTemplates.FileTemplateManager.getInstance(project)
        val expected = mapOf("Go Empty" to "package b63", "Go Test" to "package b63",
            "Go Application" to "package main\n\nfunc main() {\n}")
        for ((name, source) in expected) {
            val template = manager.getInternalTemplate(name)
            assertEquals("go", template.extension)
            assertEquals(source, template.getText(mapOf("GO_PACKAGE" to "b63")).trimEnd())
        }
        assertEquals("b63_test", goNewFileBase("b63.go", true))
        assertEquals("b63_test", goNewFileBase("b63_test.go", true))
        assertNotNull(com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("OpenIDETools.GoNewScratch"))
    }

    fun testAdaptiveNativeFieldLayout() {
        val input = JBTextField("test value", 24)
        val policy = GoToolchainField().apply { text = "go1.27.5+auto" }
        val comment = GoComment("An explanatory message must stay readable when the settings card is narrowed. ".repeat(4))
        val actions = GoActionPanel().apply { repeat(4) { add(JButton("Action ${it + 1}")) } }
        val env = GoEnvironmentEditor(project) { true }.apply { reset(mapOf("GO_AUDIT" to "secret fixture")) }
        val form = GoForm().apply { field("Value", input); field("Policy", policy); field("Compile environment", env); full(comment); full(actions); finish() }
        fun children(c: Component): Sequence<Component> = sequence {
            yield(c); if (c is Container) for (child in c.components) yieldAll(children(child))
        }
        val edit = children(env).filterIsInstance<JButton>().single { it.text == "Edit…" }
        val caption = children(form).filterIsInstance<javax.swing.JLabel>().single { it.text == "Compile environment" }
        assertSame(edit, caption.labelFor)
        assertEquals("Edit Compile environment", edit.accessibleContext.accessibleName)
        assertTrue(children(env).filterIsInstance<javax.swing.JTextArea>().none { it.text.contains("secret fixture") })
        fun visit(component: Component) {
            if (component is Container) { component.doLayout(); component.components.filter { it.isVisible }.forEach(::visit) }
        }
        for (width in listOf(280, 540, 280)) {
            form.setSize(width, 1200)
            repeat(4) { visit(form) }
            assertEquals(edit.preferredSize.width, edit.width)
            for (control in listOf(input, policy, comment, edit) + actions.components) {
                val bounds = SwingUtilities.convertRectangle(control.parent, control.bounds, form)
                assertTrue("control has no usable area", bounds.width > 0 && bounds.height > 0)
                assertTrue("control clips outside form", bounds.x >= 0 && bounds.x + bounds.width <= width && bounds.y + bounds.height <= form.height)
                if (control.parent === actions) assertTrue("action clips outside row", control.y + control.height <= actions.height)
            }
        }
        assertEquals("test value", input.text)
        assertEquals("go1.27.5+auto", policy.text)
        // A non-custom policy should use the allotted input width instead of
        // truncating its native renderer while unused space remains alongside it.
        policy.text = ""
        form.setSize(540, 1200)
        repeat(4) { visit(form) }
        assertEquals(policy.width, children(policy).filterIsInstance<javax.swing.JComboBox<*>>().single().width)
        javax.swing.UIManager.getColor("Label.foreground")?.let { assertEquals(it.rgb, comment.foreground.rgb) }
        // Reproduce the short HiDPI Settings region without changing window minima.
        // Navigation must scroll the last row, and wrapped toolbar actions must
        // not steal the viewport allocated to the settings/observation content.
        val nav = javax.swing.JList(arrayOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")).apply {
            fixedCellHeight = 40; visibleRowCount = model.size
        }
        val navScroll = goProjectNavigationScroll(nav)
        navScroll.setSize(200, 180)
        repeat(4) { visit(navScroll) }
        val last = nav.model.size - 1
        nav.ensureIndexIsVisible(last)
        assertTrue("last navigation row must be visible", nav.visibleRect.contains(nav.getCellBounds(last, last)))
        // Recreate the 2.0-scale stress allocation: a 496px host, a ~230px
        // sidebar, and a form with a genuine minimum wider than 266px.
        val compactNav = javax.swing.JList(arrayOf("Project", "Modules", "Workspace", "Dependencies", "Build", "Environment", "Analyzers", "gopls", "SDKs")).apply {
            fixedCellWidth = 186; fixedCellHeight = 40; visibleRowCount = model.size; selectedIndex = 5
        }
        val compactDraft = JBTextField("retained workspace draft", 12)
        val compactForm = GoForm().apply {
            full(compactDraft)
            full(javax.swing.JPanel().apply { minimumSize = Dimension(300, 60); preferredSize = Dimension(300, 60) })
            finish()
        }
        val compactPage = goFormScroll(compactForm)
        val responsive = GoProjectNavigationLayout(compactNav, compactPage) { 360 }
        for (width in listOf(836, 496, 836, 496)) {
            responsive.setSize(width, 247)
            repeat(4) { visit(responsive) }
            val narrow = width == 496
            assertEquals(if (narrow) javax.swing.JList.HORIZONTAL_WRAP else javax.swing.JList.VERTICAL, compactNav.layoutOrientation)
            assertEquals(5, compactNav.selectedIndex)
            assertEquals("retained workspace draft", compactDraft.text)
            assertTrue("page must retain a real viewport", compactPage.viewport.extentSize.height > 0)
            assertTrue("sidebar must not force horizontal form overflow", compactForm.width <= compactPage.viewport.extentSize.width)
            if (narrow) assertEquals(width, compactPage.width)
            // Every row must be reachable on both axes with the same model.
            for (index in 0 until compactNav.model.size) {
                compactNav.ensureIndexIsVisible(index)
                assertTrue("navigation row $index is clipped", compactNav.visibleRect.contains(compactNav.getCellBounds(index, index)))
            }
        }
        val draft = JBTextField("retained draft", 12)
        val settings = GoForm().apply { field("Value", draft); full(JButton("Another action")); finish() }
        val observations = GoObservationTable("Module", "Context", details = true)
        val page = GoProjectStructurePage(settings, observations, JButton("Refresh observations"), "Observations")
        val pageScroll = children(page).filterIsInstance<javax.swing.JScrollPane>().first()
        val details = children(page).filterIsInstance<javax.swing.JToggleButton>().single { it.text == "Go to observations" }
        for ((step, size) in listOf(Dimension(320, 183), Dimension(299, 225), Dimension(650, 400), Dimension(320, 183)).withIndex()) {
            if (step == 1) observations.replace(List(1079) { index ->
                GoObservationRow(listOf("module $index", "context"), identity = GoObservationKey("module", null, listOf(index)))
            })
            page.setSize(size)
            repeat(4) { visit(page) }
            assertTrue("page has a real viewport", pageScroll.viewport.extentSize.height > 0)
            details.doClick()
            repeat(4) { visit(page) }
            val table = children(observations).filterIsInstance<javax.swing.JTable>().single()
            val extent = (table.parent as javax.swing.JViewport).extentSize
            assertTrue("table keeps usable width and at least one row", extent.width > 0 && extent.height >= table.rowHeight)
            assertTrue("details remain inside the scrollable page", observations.y + observations.height <= pageScroll.viewport.view.height)
            page.showSettings()
            repeat(4) { visit(page) }
            assertTrue(settings.isVisible && observations.isVisible)
            assertEquals(0, pageScroll.viewport.viewPosition.y)
            assertEquals("retained draft", draft.text)
        }
        observations.dispose()
        // Registered Settings wraps the host in an ordinary JPanel before the
        // platform viewport. Direct Scrollable alone cannot constrain that wrapper.
        val host = GoSettingsHost { Dimension(850, 560) }
        val wrapper = javax.swing.JPanel(java.awt.BorderLayout()).apply {
            border = javax.swing.BorderFactory.createEmptyBorder(11, 16, 11, 16)
            add(host, java.awt.BorderLayout.CENTER)
        }
        val scroll = javax.swing.JScrollPane(wrapper)
        for (width in listOf(900, 690, 540, 900)) {
            scroll.setSize(width, 420)
            repeat(4) { visit(scroll) }
            assertEquals(scroll.viewport.extentSize.width - 32, host.width)
            assertEquals(scroll.viewport.extentSize.height - 22, host.height)
        }
    }

    fun testEnvironmentDraftOperationPreservesValue() {
        val original = mapOf("GO_AUDIT" to "previous", "GO_EMPTY" to "")
        val rows = GoEnvironmentDraftRows(original)
        rows.setValueAt("edited", 0, 2)
        rows.setValueAt("Unset", 0, 1)
        assertFalse(rows.isCellEditable(0, 2))
        assertEquals(mapOf("GO_AUDIT" to null, "GO_EMPTY" to ""), rows.entries().toMap())
        rows.setValueAt("Set", 0, 1)
        assertTrue(rows.isCellEditable(0, 2))
        assertEquals(mapOf("GO_AUDIT" to "edited", "GO_EMPTY" to ""), rows.entries().toMap())
        assertEquals("previous", original["GO_AUDIT"])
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
            val oldRaw = GoSettings.get(key)
            val oldXml = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
            try {
                val target = if (live.kind == GoExecutionKind.TOOL) "version" else "."
                live.target = target
                live.shareIntent = false
                val dlv = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "go-audit-dlv").toAbsolutePath().toString()
                live.captureIntent(GoRunLocalState(environment = mapOf("GO_AUDIT_FIXTURE" to "harmless"), delveSelection = dlv), resetMissingBinding = true)
                val editor = live.getConfigurationEditor()
                try {
                    editor.component
                    editor.resetFrom(live)
                    assertEquals("Reset must not publish the template", oldRaw, GoSettings.get(key))
                    val preview = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
                    assertNull(preview.getAttributeValue("goTarget"))
                    assertEquals(oldRaw, GoSettings.get(key))
                    fun children(c: Component): Sequence<Component> = sequence {
                        yield(c)
                        if (c is Container) for (child in c.components) yieldAll(children(child))
                    }
                    // Identify the target editor through its actual unique fixture
                    // value (directory target for Test is the browse field).
                    val field = children(editor.component).filterIsInstance<javax.swing.JTextField>()
                        .filter { it.text == target && it.isEditable }.toList()
                    if (live.kind == GoExecutionKind.TOOL) {
                        assertEquals(1, field.size)
                        field.single().text = "-C . version"
                        val before = live.local
                        val failure = runCatching { editor.applyTo(live) }.exceptionOrNull()
                        assertTrue("Invalid template must reject Apply: $failure", failure is com.intellij.openapi.options.ConfigurationException)
                        assertEquals(target, live.target)
                        assertEquals(before, live.local)
                        assertEquals(oldRaw, GoSettings.get(key))
                        field.single().text = "" // Empty tool template is allowed.
                        editor.applyTo(live)
                        assertEquals("", live.target)
                        assertTrue(runCatching { live.checkConfiguration() }.isFailure)
                        field.single().text = target
                    }
                    editor.applyTo(live)
                } finally { Disposer.dispose(editor) }
                val xml = Element("configuration").setAttribute("default", "true").also(live::writeExternal)
                val saved = GoSettings.get(key)
                assertFalse(saved.isBlank())
                assertEquals("harmless", live.local.environment["GO_AUDIT_FIXTURE"])
                assertEquals("Delve override must survive native Reset / Apply", dlv, live.local.delveSelection)
                assertEquals(live.targetKind.name, xml.getAttributeValue("goTargetKind"))
                assertEquals(live.outputKind.name, xml.getAttributeValue("goOutputKind"))
                assertEquals(live.testMode.name, xml.getAttributeValue("goTestMode"))
                assertNull(xml.getAttributeValue("goTarget"))
                val restored = factory.createTemplateConfiguration(defaultProject) as GoExecutionConfiguration
                restored.readExternal(xml)
                assertEquals(live.local, restored.local)
                assertEquals(live.targetKind, restored.targetKind)
                assertEquals(live.outputKind, restored.outputKind)
                assertEquals(live.testMode, restored.testMode)
                val detachedEditor = restored.getConfigurationEditor()
                try {
                    detachedEditor.component
                    detachedEditor.resetFrom(restored)
                    detachedEditor.applyTo(restored)
                    assertEquals("Detached Apply cannot publish live template", saved, GoSettings.get(key))
                } finally { Disposer.dispose(detachedEditor) }
                val a = factory.createConfiguration("Audit A", live) as GoExecutionConfiguration
                val b = factory.createConfiguration("Audit B", live) as GoExecutionConfiguration
                assertFalse(a.localId == b.localId)
                a.editLocal(a.local.copy(environment = emptyMap()))
                assertEquals("harmless", b.local.environment["GO_AUDIT_FIXTURE"])
                assertEquals(saved, GoSettings.get(key))
                // The native ConfigurationSettingsEditor may create a fresh object
                // for each XML comparison. It must inherit the edited instance's
                // opaque identity, not the factory-generated snapshot identity.
                val source = b
                source.target = target
                source.captureIntent(source.local, resetMissingBinding = true)
                val instanceEditor = source.getConfigurationEditor()
                try {
                    instanceEditor.component; instanceEditor.resetFrom(source)
                    fun revision(c: GoExecutionConfiguration) = Element("configuration").also(c::writeExternal).getAttributeValue("goLocalRevision")
                    fun snapshot(): GoExecutionConfiguration = (factory.createConfiguration(source.name, live) as GoExecutionConfiguration).also {
                        assertFalse(source.localId == it.localId)
                        instanceEditor.applyTo(it)
                    }
                    val originalRevision = revision(source)
                    val unchanged = snapshot()
                    assertEquals(source.localId, unchanged.localId)
                    assertEquals(originalRevision, revision(unchanged))
                    assertEquals(source.local, unchanged.local)
                    fun fields(c: Component): Sequence<Component> = sequence {
                        yield(c); if (c is Container) for (child in c.components) yieldAll(fields(child))
                    }
                    val targetName = when (source.kind) {
                        GoExecutionKind.TOOL -> "Go command input"
                        GoExecutionKind.TEST -> if (source.targetKind == GoTargetKind.DIRECTORY) "Go target directory" else "Go target input"
                        else -> if (source.targetKind == GoTargetKind.DIRECTORY) "Go target directory" else "Go target input"
                    }
                    val targetField = fields(instanceEditor.component).filterIsInstance<javax.swing.JTextField>()
                        .single { it.accessibleContext.accessibleName == targetName }
                    val changedTarget = if (source.kind == GoExecutionKind.TOOL) "env GOMOD" else "./changed"
                    targetField.text = changedTarget
                    val first = snapshot(); val second = snapshot()
                    assertEquals(source.localId, first.localId)
                    assertEquals(first.localId, second.localId)
                    assertEquals(revision(first), revision(second))
                    assertFalse(originalRevision == revision(first))
                    assertEquals(target, source.target)
                    assertEquals(originalRevision, revision(source))
                    instanceEditor.applyTo(source)
                    assertEquals(changedTarget, source.target)
                    assertEquals(revision(first), revision(source))
                    assertEquals(revision(source), revision(snapshot()))
                    // A sharing-only edit must reach a fresh native snapshot,
                    // without making the source public or leaking local values.
                    val sharing = fields(instanceEditor.component).filterIsInstance<javax.swing.JCheckBox>()
                        .single { it.text == "Include portable target and arguments" }
                    assertFalse(sharing.isSelected)
                    val privateRevision = revision(source)
                    sharing.doClick()
                    val shared = snapshot(); val sharedAgain = snapshot()
                    assertFalse(source.shareIntent)
                    assertTrue(shared.shareIntent)
                    assertEquals(source.localId, shared.localId)
                    assertFalse(privateRevision == revision(shared))
                    assertEquals(revision(shared), revision(sharedAgain))
                    assertEquals(source.local.environment, shared.local.environment)
                    assertTrue(shared.local.privateIntent.isEmpty())
                    val portableXml = Element("configuration").also(shared::writeExternal)
                    assertEquals("true", portableXml.getAttributeValue("goShareIntent"))
                    assertEquals(changedTarget, portableXml.getAttributeValue("goTarget"))
                    assertFalse(com.intellij.openapi.util.JDOMUtil.writeElement(portableXml).contains("GO_AUDIT_FIXTURE"))
                    instanceEditor.applyTo(source)
                    assertTrue(source.shareIntent)
                    assertEquals(revision(shared), revision(source))
                    assertEquals(saved, GoSettings.get(key))
                } finally { Disposer.dispose(instanceEditor) }
            } finally {
                GoSettings.put(key, oldRaw)
                live.readExternal(oldXml)
            }
        }
    }
}

/** Heavy fixture owns the complete mixed native model and its lifetime. */
class GoMixedNativeAuditTest : com.intellij.testFramework.HeavyPlatformTestCase() {
    private var sdkLogScope: AutoCloseable? = null

    override fun isCreateDirectoryBasedProject() = true

    override fun setUp() {
        sdkLogScope = goNativeSdkLogScope()
        super.setUp()
    }

    override fun tearDown() {
        try { super.tearDown() }
        finally { sdkLogScope?.close(); sdkLogScope = null }
    }

    /** Actual native module model with an existing non-Go module plus a Go
     * module. Go's dedicated-project action must not take over this project. */
    fun testMixedProjectGuardLeavesNativeModuleModel() {
        // A cold startup worker can be the first client while the EDT owns model access.
        // Bound the wait so a regression releases the write lock instead of wedging the suite.
        val owner = project
        val type = GoLibrarySynchronizer::class.java
        assertNull(owner.getServiceIfCreated(type))
        val app = com.intellij.openapi.application.ApplicationManager.getApplication()
        val startup = java.util.concurrent.FutureTask { owner.getService(type) }
        com.intellij.openapi.application.WriteAction.run<RuntimeException> {
            app.executeOnPooledThread(startup)
            startup.get(5, java.util.concurrent.TimeUnit.SECONDS)
        }
        assertSame(startup.get(), owner.getService(type))
        val manager = com.intellij.openapi.module.ModuleManager.getInstance(project)
        val initial = manager.modules.toSet()
        assertTrue(initial.isNotEmpty())
        assertTrue(initial.any { com.intellij.openapi.module.ModuleType.get(it).id != "OPENIDE_GO_MODULE" })
        val roots = com.intellij.openapi.roots.ProjectRootManager.getInstance(project)
        val sdk = roots.projectSdk
        val originalTypes = initial.associateWith { com.intellij.openapi.module.ModuleType.get(it).id }
        val dir = java.nio.file.Path.of(requireNotNull(project.basePath))
        var added: com.intellij.openapi.module.Module? = null
        fun buildVisible(): Boolean {
            val action = com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction("OpenIDETools.GoBuild") as? GoBuildAction
                ?: error("Missing Go Build action")
            val context = com.intellij.openapi.actionSystem.impl.SimpleDataContext.builder()
                .add(com.intellij.openapi.actionSystem.CommonDataKeys.PROJECT, project).build()
            val event = com.intellij.openapi.actionSystem.AnActionEvent.createEvent(action, context, null,
                com.intellij.openapi.actionSystem.ActionPlaces.UNKNOWN, com.intellij.openapi.actionSystem.ActionUiKind.NONE, null)
            action.update(event)
            return event.presentation.isEnabled || event.presentation.isVisible
        }
        assertFalse(isDedicatedGoProject(project))
        assertFalse(buildVisible())
        com.intellij.openapi.application.WriteAction.run<RuntimeException> {
            val model = manager.getModifiableModel()
            var committed = false
            try {
                added = model.newModule(dir.resolve("mixed-go.iml").toString(), "OPENIDE_GO_MODULE")
                model.commit(); committed = true
            } finally { if (!committed) model.dispose() }
        }
        assertEquals(initial + requireNotNull(added), manager.modules.toSet())
        assertEquals("OPENIDE_GO_MODULE", com.intellij.openapi.module.ModuleType.get(requireNotNull(added)).id)
        assertTrue(isGoProject(project))
        assertFalse(isDedicatedGoProject(project))
        assertFalse(buildVisible())
        assertEquals(originalTypes, initial.associateWith { com.intellij.openapi.module.ModuleType.get(it).id })
        assertSame(sdk, roots.projectSdk)
        // A heavy project owns both modules. Its normal teardown closes the
        // whole project rather than firing a moduleRemoved event on an already
        // disposed module in the reusable light-project fixture.
    }
}
