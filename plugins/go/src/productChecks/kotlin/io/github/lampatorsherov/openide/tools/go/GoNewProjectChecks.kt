package io.github.lampatorsherov.openide.tools.go

object GoNewProjectChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goNewModulePath("", "dbg") == "dbg")
        check(goNewModulePath(" example.org/my-app ", "dbg") == "example.org/my-app")
        for (invalid in listOf("", "a b", "a\ngo 1.99", "../a", "a//b", "/a", "a/", "a\\b", "a@v1", "a/..")) {
            check(goNewModulePath(invalid, "") == null)
        }
        check(goNewModuleManifest("dbg", "go1.27.5") == "module dbg\n\ngo 1.27.5\n")
        check(goNewModuleManifest("dbg", "go1.20.14") == "module dbg\n\ngo 1.20\n")
        check(goNewModuleManifest("dbg", "go1.27rc1") == "module dbg\n\ngo 1.27\n")
        check(goNewModuleManifest("dbg", "go1.10") == null)
        check(goNewModuleManifest("x\ny", "go1.27.5") == null)
        check(goNewModuleManifest("dbg", "unknown") == null)
        check(GO_PROJECT_SAMPLE.startsWith("package main\n") && "func main()" in GO_PROJECT_SAMPLE)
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
        check(pluginXml.getElementsByTagName("id").item(0).textContent == "io.github.lampatorsherov.go.tools")
        check(pluginXml.getElementsByTagName("name").item(0).textContent == "Go Tools")
        val notifications = pluginXml.getElementsByTagName("notificationGroup")
        check(notifications.length == 1 && (notifications.item(0) as org.w3c.dom.Element).getAttribute("id") == "Go Tools")
        val buildActions = pluginXml.getElementsByTagName("action")
        val build = (0 until buildActions.length).map { buildActions.item(it) as org.w3c.dom.Element }.single { it.getAttribute("id") == "OpenIDETools.GoBuild" }
        val groups = build.getElementsByTagName("add-to-group")
        val groupIds = (0 until groups.length).map { (groups.item(it) as org.w3c.dom.Element).getAttribute("group-id") }
        check(groupIds.count { it == "ToolbarRunGroup" } == 1 && "MainToolbarRight" !in groupIds)
        check(listOf("RunMenu", "BuildMenu", "ToolsMenu").all { it in groupIds })
        println("Go new project policy and registration checks PASS")
    }
}
