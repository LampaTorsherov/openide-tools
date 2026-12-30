package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

object GoNewProjectChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goNewModulePath("", "dbg") == "dbg")
        check(goNewModulePath(" example.org/my-app ", "dbg") == "example.org/my-app")
        for (invalid in listOf("", "a b", "a\ngo 1.99", "../a", "a//b", "/a", "a/", "a\\b", "a@v1", "a/..")) {
            check(goNewModulePath(invalid, "") == null)
        }
        check(goSdkDirective("go1.27.5")?.let { goModuleManifest("dbg", it) } == "module dbg\n\ngo 1.27.5\n")
        check(goSdkDirective("go1.20.14")?.let { goModuleManifest("dbg", it) } == "module dbg\n\ngo 1.20\n")
        check(goSdkDirective("go1.27rc1")?.let { goModuleManifest("dbg", it) } == "module dbg\n\ngo 1.27\n")
        check(goSdkDirective("go1.10")?.let { goModuleManifest("dbg", it) } == null)
        check(goSdkDirective("go1.27.5")?.let { goModuleManifest("x\ny", it) } == null)
        check(goSdkDirective("unknown")?.let { goModuleManifest("dbg", it) } == null)
        check(GO_PROJECT_SAMPLE.startsWith("package main\n") && "func main()" in GO_PROJECT_SAMPLE)
        check(compareGoDirectives("1.20", "1.20.0") == 0)
        check(compareGoDirectives("1.23", "1.23beta1") < 0)
        check(compareGoDirectives("1.23beta2", "1.23rc1") < 0)
        check(compareGoDirectives("1.23rc1", "1.23.0") < 0)
        check(compareGoDirectives("1.23.10", "1.23.2") > 0)
        check(!goDirectiveValid("1.27.1rc1", GoProjectKind.WORKSPACE))
        check(goDirectiveValid("1.127.3", GoProjectKind.MODULE))
        check(goDirectiveValid("1.27rc1", GoProjectKind.WORKSPACE))
        check(!goDirectiveValid("1.17", GoProjectKind.WORKSPACE))
        check(!goDirectiveValid("1.027", GoProjectKind.MODULE))
        check(!goDirectiveValid("1.27\nuse ./other", GoProjectKind.WORKSPACE))
        check(goManifestQuote("a\\b \"c\"") == "\"a\\\\b \\\"c\\\"\"")
        check(GoWorkspaceEdit(GoWorkspaceEditKind.DROP_USE, "../module with spaces").arguments(Path.of("go.work")) ==
            listOf("work", "edit", "-dropuse=../module with spaces", "go.work"))
        check(runCatching { GoWorkspaceEdit(GoWorkspaceEditKind.REPLACE, "a=b", "c").arguments(Path.of("go.work")) }.isFailure)
        val temp = Files.createTempDirectory("go-creation-")
        try {
            val draft = GoProjectCoreDraft("", false, GoConfigurationLayer(mapOf("EMPTY" to "", "UNSET" to null), "local", GoDependencyMode.READONLY), GoConfigurationLayer(), "")
            val sdk = temp.resolve("sdk")
            fun plan(dir: Path, kind: GoProjectKind, members: List<Path> = emptyList(), sample: Boolean = false, directive: String = "") =
                goPlanCreation(dir.toString(), kind, "example.org/app", directive, members, sample, sdk, "go1.27.5", draft)
            fun rejected(field: GoCreationField, index: Int? = null, action: () -> Unit) {
                val problem = runCatching(action).exceptionOrNull()
                check(problem is GoCreationProblem && problem.field == field && problem.memberIndex == index) {
                    "Wrong creation error for $field, member $index: $problem"
                }
            }
            fun inputs(kind: GoProjectKind, module: String, directive: String, members: String = "") =
                goCreationInputs(kind, "demo", module, directive, members)
            rejected(GoCreationField.MODULE_PATH) { inputs(GoProjectKind.MODULE, "bad path", "bad") }
            rejected(GoCreationField.DIRECTIVE) { inputs(GoProjectKind.MODULE, "demo", "bad") }
            rejected(GoCreationField.MEMBERS, 1) { inputs(GoProjectKind.WORKSPACE, "", "", "$sdk\n\nrelative") }
            check(inputs(GoProjectKind.EMPTY, "bad path", "bad", "relative") == GoCreationInputs("", "", emptyList()))
            check(inputs(GoProjectKind.MODULE, "", "", "relative").module == "demo")
            check(inputs(GoProjectKind.WORKSPACE, "bad path", "1.23", "\n$sdk\n").members == listOf(sdk))
            rejected(GoCreationField.SDK) { goCreationCheck(GoCreationField.SDK) { require(false) { "unrelated wording" } } }
            rejected(GoCreationField.DESTINATION) { goCreationDirectory("relative") }
            val empty = temp.resolve("empty с пробелами")
            check(plan(empty, GoProjectKind.EMPTY).files.isEmpty() && !Files.exists(empty))
            val module = plan(empty, GoProjectKind.MODULE, sample = true, directive = "1.25")
            check(module.configuration == draft && module.files == mapOf("go.mod" to "module example.org/app\n\ngo 1.25\n", "main.go" to GO_PROJECT_SAMPLE))
            check(!Files.exists(empty))
            val ws = plan(empty, GoProjectKind.WORKSPACE)
            check(ws.files == mapOf("go.work" to "go 1.27.5\n"))
            val member = Files.createDirectories(temp.resolve("member with spaces"))
            Files.writeString(member.resolve("go.mod"), "module example.org/member\n\ngo 1.23\n")
            val withMember = plan(empty, GoProjectKind.WORKSPACE, listOf(member), directive = "1.23")
            check(withMember.files.getValue("go.work").contains(goManifestQuote(goManifestPath(empty.relativize(member)))))
            check(goManifestPath(Path.of(".").resolve("module space")) == "./module space")
            if (java.io.File.separatorChar != '\\') check(goManifestPath(Path.of("name\\with-backslash")) == "name\\with-backslash")
            val manifest = member.resolve("go.mod")
            val memberText = Files.readString(manifest)
            check(runCatching { plan(empty, GoProjectKind.WORKSPACE, listOf(member), directive = "1.18") }.isFailure)
            Files.writeString(manifest, memberText.replace("go 1.23", "go 1.23.0"))
            rejected(GoCreationField.DIRECTIVE) { plan(empty, GoProjectKind.WORKSPACE, listOf(member), directive = "1.23") }
            check(plan(empty, GoProjectKind.WORKSPACE, listOf(member), directive = "1.23.0").files.keys == setOf("go.work"))
            check(!Files.exists(empty) && Files.readString(manifest).contains("go 1.23.0"))
            Files.writeString(manifest, memberText)
            check(goModuleMinimumVersion(manifest) == "1.23")
            rejected(GoCreationField.MEMBERS, 1) { plan(empty, GoProjectKind.WORKSPACE, listOf(member, member.resolve("."))) }
            rejected(GoCreationField.MEMBERS, 0) { plan(empty, GoProjectKind.WORKSPACE, listOf(temp.resolve("missing"))) }
            Files.writeString(manifest, "module example.org/member\n\ngo INVALID\n")
            rejected(GoCreationField.MEMBERS, 0) { plan(empty, GoProjectKind.WORKSPACE, listOf(member)) }
            Files.writeString(manifest, memberText)
            check(!Files.exists(empty))
            check(runCatching { goCreationDirectory("%PROBE%/project") }.isFailure)
            check(runCatching { goCreationDirectory(temp.resolve("%PROBE%").toString()) }.isFailure)
            check(runCatching { goCreationDirectory("relative") }.isFailure)
            Files.createDirectories(empty)
            Files.writeString(empty.resolve("main.go"), "existing")
            rejected(GoCreationField.SAMPLE) { plan(empty, GoProjectKind.MODULE, sample = true) }
            check(plan(empty, GoProjectKind.MODULE, sample = false).files.keys == setOf("go.mod"))
            Files.writeString(empty.resolve("go.mod"), "existing")
            // A new collision after successful planning must still block publication.
            for (kind in GoProjectKind.entries) rejected(GoCreationField.DESTINATION) { plan(empty, kind) }
            check(Files.readString(empty.resolve("go.mod")) == "existing")
            check(Files.readString(empty.resolve("main.go")) == "existing")
            if (args.isEmpty()) println("B4.2 wizard field errors and destination recheck PASS")
            if (args.isNotEmpty()) {
                val go = args.single()
                val generated = Files.createDirectories(temp.resolve("generated workspace"))
                val actual = plan(generated, GoProjectKind.WORKSPACE, listOf(member), directive = "1.23")
                Files.writeString(generated.resolve("go.work"), actual.files.getValue("go.work"))
                val process = ProcessBuilder(go, "work", "edit", "-json", generated.resolve("go.work").toString())
                    .directory(generated.toFile()).redirectErrorStream(true).apply {
                        environment().putAll(mapOf("GOTOOLCHAIN" to "local", "GOENV" to "off", "GOPROXY" to "off", "GOSUMDB" to "off"))
                    }.start()
                val output = process.inputStream.bufferedReader().readText()
                check(process.waitFor() == 0 && "DiskPath" in output && "member with spaces" in output) { "Generated workspace did not parse with real Go" }
                println("Go generated workspace parsed by real local Go PASS")
                val staged = temp.resolve("staged.work")
                val before = Files.readString(generated.resolve("go.work"))
                Files.writeString(staged, before)
                // go work edit -dropuse matches the manifest's DiskPath spelling, not a native Path.
                val use = goManifestPath(generated.relativize(member))
                check(use == "../member with spaces" && goManifestQuote(use) in before) {
                    "Generated workspace must use portable relative paths: $before"
                }
                fun edit(operation: GoWorkspaceEdit) {
                    val child = ProcessBuilder(listOf(go) + operation.arguments(staged)).directory(generated.toFile()).redirectErrorStream(true).apply {
                        environment().putAll(mapOf("GOTOOLCHAIN" to "local", "GOENV" to "off", "GOPROXY" to "off", "GOSUMDB" to "off"))
                    }.start()
                    val result = child.inputStream.bufferedReader().readText()
                    check(child.waitFor() == 0) { result }
                }
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.DROP_USE, use))
                check("member with spaces" !in Files.readString(staged)) {
                    "go work edit -dropuse=$use did not remove the generated use entry: ${Files.readString(staged)}"
                }
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.USE, use))
                check("member with spaces" in Files.readString(staged))
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.REPLACE, "example.org/lib", use))
                check("replace example.org/lib" in Files.readString(staged))
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.DROP_REPLACE, "example.org/lib"))
                check("replace example.org/lib" !in Files.readString(staged))
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.REPLACE, "example.org/lib@v1.0.0", use))
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.REPLACE, "example.org/lib@v1.1.0", use))
                val versioned = Files.readString(staged)
                check("v1.0.0" in versioned && "v1.1.0" in versioned)
                edit(GoWorkspaceEdit(GoWorkspaceEditKind.REPLACE, "example.org/lib", use))
                val wildcard = Files.readString(staged)
                check("v1.0.0" !in wildcard && "v1.1.0" !in wildcard && "replace example.org/lib" in wildcard)
                check(Files.readString(generated.resolve("go.work")) == before)
                println("Real Go workspace use/dropuse/replace/dropreplace on private copy PASS")
            }
        } finally { temp.toFile().deleteRecursively() }
        val xml = checkNotNull(GoNewProjectChecks::class.java.classLoader.getResourceAsStream("META-INF/go-java-actions.xml")).use {
            javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newDocumentBuilder().parse(it)
        }
        val generators = xml.getElementsByTagName("newProjectWizard.languageGenerator")
        check(generators.length == 1)
        val wizard = generators.item(0) as org.w3c.dom.Element
        check(wizard.getAttribute("implementation").endsWith(".GoNewProjectWizard"))
        check((wizard.parentNode as org.w3c.dom.Element).getAttribute("defaultExtensionNs") == "com.intellij")
        val actions = xml.getElementsByTagName("action")
        for (id in listOf("NewModule", "NewModuleInGroup", "ShowProjectStructureSettings", "OpenModuleSettings", "CompileDirty")) {
            check((0 until actions.length).map { actions.item(it) as org.w3c.dom.Element }.count {
                it.getAttribute("id") == id && it.getAttribute("overrides") == "true" &&
                    it.getAttribute("class").endsWith(".GoNewModuleGuard")
            } == 1) { "Missing Go-only action guard: $id" }
        }
        val pluginXml = checkNotNull(GoNewProjectChecks::class.java.classLoader.getResourceAsStream("META-INF/plugin.xml")).use {
            javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newDocumentBuilder().parse(it)
        }
        val dependencies = pluginXml.getElementsByTagName("depends")
        val java = (0 until dependencies.length).map { dependencies.item(it) as org.w3c.dom.Element }
            .single { it.textContent.trim() == "com.intellij.java" }
        check(java.getAttribute("optional") == "true" && java.getAttribute("config-file") == "go-java-actions.xml")
        check(pluginXml.getElementsByTagName("newProjectWizard.languageGenerator").length == 0)
        check((0 until dependencies.length).map { dependencies.item(it) as org.w3c.dom.Element }.none {
            it.textContent.trim() == "com.intellij.modules.java" && it.getAttribute("optional") != "true"
        })
        check(pluginXml.getElementsByTagName("id").item(0).textContent == "io.github.lampatorsherov.go.tools")
        check(pluginXml.getElementsByTagName("name").item(0).textContent == "Go Tools")
        val notifications = pluginXml.getElementsByTagName("notificationGroup")
        check(notifications.length == 1 && (notifications.item(0) as org.w3c.dom.Element).getAttribute("id") == "Go Tools")
        val buildActions = pluginXml.getElementsByTagName("action")
        val actionElements = (0 until buildActions.length).map { buildActions.item(it) as org.w3c.dom.Element }
        for (id in listOf("OpenIDETools.GoProjectStructure", "OpenIDETools.GoNewModuleManifest", "OpenIDETools.GoNewWorkspaceManifest"))
            check(actionElements.count { it.getAttribute("id") == id } == 1)
        val structure = actionElements.single { it.getAttribute("id") == "OpenIDETools.GoProjectStructure" }
        check(structure.getElementsByTagName("keyboard-shortcut").length == 1)
        val build = (0 until buildActions.length).map { buildActions.item(it) as org.w3c.dom.Element }.single { it.getAttribute("id") == "OpenIDETools.GoBuild" }
        val groups = build.getElementsByTagName("add-to-group")
        val groupIds = (0 until groups.length).map { (groups.item(it) as org.w3c.dom.Element).getAttribute("group-id") }
        check(groupIds.count { it == "ToolbarRunGroup" } == 1 && "MainToolbarRight" !in groupIds)
        check(listOf("RunMenu", "BuildMenu", "ToolsMenu").all { it in groupIds })
        println("Go new project policy and registration checks PASS")
    }
}
