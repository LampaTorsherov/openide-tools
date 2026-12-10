package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser

/** Translates complete go test -json records to TeamCity service messages; no source heuristics. */
internal class GoTestEvents(private val emit: (String) -> Unit) {
    private val suites = HashSet<String>()
    private val tests = HashMap<String, String>()
    private var sequence = 0L
    private val failedPackages = HashSet<String>()
    private val pending = StringBuilder()
    private fun escape(s: String) = s.replace("|", "||").replace("'", "|'").replace("\n", "|n").replace("\r", "|r").replace("[", "|[").replace("]", "|]")
    private fun message(type: String, vararg attrs: Pair<String, String>) = emit("##teamcity[$type ${attrs.joinToString(" ") { (k,v) -> "$k='${escape(v)}'" }}]\n")
    private fun suite(pkg: String): String {
        val id = "pkg:$pkg"
        if (suites.add(id)) message("testSuiteStarted", "name" to pkg, "nodeId" to id, "parentNodeId" to "0")
        return id
    }
    private fun test(pkg: String, name: String): String {
        val key = "$pkg\u0000$name"
        return tests.getOrPut(key) {
            val id = "test:${++sequence}"
            message("testStarted", "name" to name, "nodeId" to id, "parentNodeId" to suite(pkg))
            id
        }
    }
    private fun record(line: String) {
        val obj = try { JsonParser.parseString(line).asJsonObject } catch (_: Exception) {
            // Do not feed untrusted raw process output to the service-message parser.
            message("message", "text" to line, "status" to "NORMAL"); return
        }
        fun field(k: String) = obj.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val pkg = field("Package").ifBlank { field("ImportPath") }.ifBlank { "Go" }
        val name = field("Test")
        val action = field("Action")
        val output = field("Output")
        val duration = ((field("Elapsed").toDoubleOrNull() ?: 0.0) * 1000).toLong().toString()
        if (name.isBlank()) {
            when (action) {
                "start" -> suite(pkg)
                "output", "build-output" -> if (output.isNotEmpty()) message("message", "text" to output, "status" to "NORMAL")
                "pass", "skip", "fail", "build-fail" -> {
                    val id = suite(pkg)
                    if (action in setOf("fail", "build-fail") && pkg !in failedPackages) {
                        val node = test(pkg, "Package/build failure")
                        message("testFailed", "name" to "Package/build failure", "nodeId" to node, "message" to "Go command reported failure; see output")
                        message("testFinished", "name" to "Package/build failure", "nodeId" to node)
                        tests.remove("$pkg\u0000Package/build failure")
                        failedPackages.add(pkg)
                    }
                    if (suites.remove(id)) message("testSuiteFinished", "name" to pkg, "nodeId" to id)
                }
            }
            return
        }
        when (action) {
            "run" -> test(pkg, name)
            "output" -> if (output.isNotEmpty()) message("testStdOut", "name" to name, "nodeId" to test(pkg, name), "out" to output)
            "pass", "fail", "skip" -> {
                val id = test(pkg, name)
                if (action == "fail") { failedPackages.add(pkg); message("testFailed", "name" to name, "nodeId" to id, "message" to "Go test failed") }
                if (action == "skip") message("testIgnored", "name" to name, "nodeId" to id, "message" to "Skipped")
                message("testFinished", "name" to name, "nodeId" to id, "duration" to duration)
                tests.remove("$pkg\u0000$name")
            }
        }
    }
    @Synchronized fun accept(chunk: String) {
        for (c in chunk) {
            if (c == '\n') { record(pending.toString().trimEnd('\r')); pending.setLength(0) }
            else {
                pending.append(c)
                if (pending.length > 1_048_576) { message("message", "text" to "Oversized Go test output record", "status" to "WARNING"); pending.setLength(0) }
            }
        }
    }
}
