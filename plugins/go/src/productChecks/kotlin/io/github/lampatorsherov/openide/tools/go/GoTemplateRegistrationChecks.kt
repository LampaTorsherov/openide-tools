package io.github.lampatorsherov.openide.tools.go

import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Check the actual plugin resources on the productChecks runtime classpath. */
object GoTemplateRegistrationChecks {
    @JvmStatic fun main(args: Array<String>) {
        val loader = GoTemplateRegistrationChecks::class.java.classLoader
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val xml = checkNotNull(loader.getResourceAsStream("META-INF/plugin.xml")).use {
            factory.newDocumentBuilder().parse(it)
        }
        val nodes = xml.getElementsByTagName("internalFileTemplate")
        val registered = (0 until nodes.length).mapNotNull { i ->
            val node = nodes.item(i) as Element
            val parent = node.parentNode as? Element
            node.getAttribute("name").takeIf {
                parent?.tagName == "extensions" && parent.getAttribute("defaultExtensionNs") == "com.intellij"
            }
        }
        for (name in listOf("Go Empty", "Go Application", "Go Test")) {
            check(registered.count { it == name } == 1) { "Missing or duplicate internalFileTemplate: $name" }
            checkNotNull(loader.getResourceAsStream("fileTemplates/internal/$name.go.ft")) {
                "Missing Go template resource: $name"
            }.use { check(it.bufferedReader().readText().isNotBlank()) }
        }
        val context = xml.getElementsByTagName("liveTemplateContext").item(0) as Element
        check(context.getAttribute("contextId") == "OPENIDE_GO_SOURCE")
        val resource = (xml.getElementsByTagName("defaultLiveTemplates").item(0) as Element).getAttribute("file")
        val templates = checkNotNull(loader.getResourceAsStream(resource.removePrefix("/"))).use {
            factory.newDocumentBuilder().parse(it).getElementsByTagName("template")
        }
        val names = (0 until templates.length).map { i ->
            val item = templates.item(i) as Element
            val options = item.getElementsByTagName("option")
            val option = options.item(0) as Element
            check(options.length == 1 && option.getAttribute("name") == "OPENIDE_GO_SOURCE" &&
                option.getAttribute("value") == "true")
            check(item.getAttribute("value").count { it == '$' } >= 2 && "\$END\$" in item.getAttribute("value"))
            item.getAttribute("name")
        }
        check(names.sorted() == listOf("goerr", "gofn", "goif"))

        println("Go internal template registration checks PASS")
    }
}
