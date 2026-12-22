package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonParser

internal enum class GoTestTerminalReason { EOF, USER_STOP, PROCESS_FAILURE }

/** Translates complete go test -json records to TeamCity service messages; no source heuristics. */
internal class GoTestEvents(private val emit: (String) -> Unit, private val benchmarkMode: Boolean = false, private val userStopped: () -> Boolean = { false },
    private val observed: (GoTestIdentity, String) -> Unit = { _, _ -> }, private val streamPrefix: String = "",
    private val filePackage: String? = null) {
    private val suites = HashSet<String>()
    private data class Node(val id: String, val label: String)
    private val tests = HashMap<String, Node>()
    private var sequence = 0L
    private val failedPackages = HashSet<String>()
    private val pending = StringBuilder()
    private var discarding = false
    private var finished = false
    private fun escape(s: String) = s.replace("|", "||").replace("'", "|'").replace("\n", "|n").replace("\r", "|r").replace("[", "|[").replace("]", "|]")
    private fun message(type: String, vararg attrs: Pair<String, String>) = emit("##teamcity[$type ${attrs.joinToString(" ") { (k,v) -> "$k='${escape(v)}'" }}]\n")
    private fun suite(pkg: String): String {
        val id = "pkg:$pkg"
        if (suites.add(id)) message("testSuiteStarted", "name" to pkg, "nodeId" to id, "parentNodeId" to "0")
        return id
    }
    private fun test(pkg: String, name: String, synthetic: Boolean = false): Node {
        val key = "$pkg\u0000$name"
        return tests.getOrPut(key) {
            // Go permits slashes in a single subtest name. Only an observed running
            // test can be a parent; never invent intermediate nodes that cannot finish.
            var parentName = name.substringBeforeLast('/', "")
            var parent: Node? = null
            while (parentName.isNotEmpty()) {
                parent = tests["$pkg\u0000$parentName"]
                if (parent != null) break
                parentName = parentName.substringBeforeLast('/', "")
            }
            val node = Node("test:$streamPrefix${++sequence}", if (parent == null) name else name.removePrefix("$parentName/"))
            val attrs = arrayOf("name" to node.label, "nodeId" to node.id, "parentNodeId" to (parent?.id ?: suite(pkg)))
            if (synthetic) message("testStarted", *attrs)
            else message("testStarted", *attrs, "locationHint" to GoTestIdentity(pkg, name).url())
            node
        }
    }
    private fun interruptTests(pkg: String, reason: GoTestTerminalReason = GoTestTerminalReason.EOF) {
        val prefix = "$pkg\u0000"
        tests.keys.filter { it.startsWith(prefix) }.sortedByDescending { it.length }.forEach { key ->
            val node = tests.remove(key) ?: return@forEach
            if (reason == GoTestTerminalReason.USER_STOP) {
                message("testIgnored", "name" to node.label, "nodeId" to node.id, "message" to "Execution stopped by user")
            } else {
                message("testFailed", "name" to node.label, "nodeId" to node.id, "message" to "Go test stream ended without a terminal result (infrastructure)")
                failedPackages.add(pkg)
                observed(GoTestIdentity(pkg, ""), "infrastructure")
            }
            message("testFinished", "name" to node.label, "nodeId" to node.id)
        }
    }
    private fun record(line: String) {
        val obj = try { JsonParser.parseString(line).asJsonObject } catch (_: Exception) {
            // Do not feed untrusted raw process output to the service-message parser.
            message("message", "text" to line, "status" to "NORMAL"); return
        }
        fun field(k: String) = obj.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val rawPackage = field("Package").ifBlank { field("ImportPath") }.ifBlank { "Go" }
        val pkg = if (rawPackage == "command-line-arguments" && filePackage != null) filePackage else rawPackage
        val name = field("Test")
        val action = field("Action")
        val output = field("Output")
        val duration = ((field("Elapsed").toDoubleOrNull() ?: 0.0) * 1000).toLong().toString()
        // BuildEvent.ImportPath is a build ID, not TestEvent.Package. The latter
        // reports its terminal failure separately (FailedBuild links the two).
        if (action == "build-output") {
            if (output.isNotEmpty()) message("message", "text" to output, "status" to "NORMAL")
            return
        }
        if (action == "build-fail") {
            observed(GoTestIdentity(pkg, ""), "infrastructure")
            message("message", "text" to "Build failed: ${field("ImportPath")}", "status" to "ERROR")
            return
        }
        if (name.isBlank()) {
            when (action) {
                "start" -> suite(pkg)
                "output" -> if (output.isNotEmpty()) message("message", "text" to output, "status" to "NORMAL")
                "pass", "skip", "fail" -> {
                    val id = suite(pkg)
                    val stopped = userStopped()
                    interruptTests(pkg, if (stopped) GoTestTerminalReason.USER_STOP else GoTestTerminalReason.EOF)
                    if (action == "fail" && !stopped && pkg !in failedPackages) {
                        val node = test(pkg, "Package/build failure", synthetic = true)
                        observed(GoTestIdentity(pkg, ""), "infrastructure")
                        message("testFailed", "name" to "Package/build failure", "nodeId" to node.id, "message" to "Go command reported failure; see output")
                        message("testFinished", "name" to "Package/build failure", "nodeId" to node.id)
                        tests.remove("$pkg\u0000Package/build failure")
                        failedPackages.add(pkg)
                    }
                    if (suites.remove(id)) message("testSuiteFinished", "name" to pkg, "nodeId" to id)
                }
            }
            return
        }
        // Go 1.23 emits run/output for benchmarks but no per-benchmark pass.
        // Keep measured output and the actual package status; do not invent a
        // successful terminal event or leave a fictitious running test node.
        if (benchmarkMode && name.startsWith("Benchmark") && name.getOrNull(9)?.isLowerCase() != true && action in setOf("run", "output")) {
            if (output.isNotEmpty()) message("message", "text" to output, "status" to "NORMAL")
            return
        }
        when (action) {
            "run" -> test(pkg, name)
            "output" -> if (output.isNotEmpty()) {
                val node = test(pkg, name)
                message("testStdOut", "name" to node.label, "nodeId" to node.id, "out" to output)
            }
            "pass", "fail", "skip" -> {
                val node = test(pkg, name)
                observed(GoTestIdentity(pkg, name), action)
                if (action == "fail") { failedPackages.add(pkg); message("testFailed", "name" to node.label, "nodeId" to node.id, "message" to "Go test failed") }
                if (action == "skip") message("testIgnored", "name" to node.label, "nodeId" to node.id, "message" to "Skipped")
                message("testFinished", "name" to node.label, "nodeId" to node.id, "duration" to duration)
                tests.remove("$pkg\u0000$name")
            }
        }
    }
    @Synchronized fun accept(chunk: String) {
        if (finished) return
        for (c in chunk) {
            if (c == '\n') {
                if (!discarding && pending.isNotEmpty()) record(pending.toString().trimEnd('\r'))
                pending.setLength(0); discarding = false
            } else if (!discarding) {
                pending.append(c)
                if (pending.length > 1_048_576) {
                    message("message", "text" to "Oversized Go test output record", "status" to "WARNING")
                    pending.setLength(0); discarding = true
                }
            }
        }
    }
    @Synchronized fun finish(reason: GoTestTerminalReason = GoTestTerminalReason.EOF) {
        if (finished) return
        finished = true
        if (!discarding && pending.isNotEmpty()) record(pending.toString().trimEnd('\r'))
        pending.setLength(0); discarding = false
        for (id in suites.toList()) {
            val pkg = id.removePrefix("pkg:")
            interruptTests(pkg, reason)
            if (reason != GoTestTerminalReason.USER_STOP && pkg !in failedPackages) {
                val node = test(pkg, "Package interrupted", synthetic = true)
                observed(GoTestIdentity(pkg, ""), "infrastructure")
                message("testFailed", "name" to node.label, "nodeId" to node.id, "message" to "Go test stream ended before package completion")
                message("testFinished", "name" to node.label, "nodeId" to node.id)
                tests.remove("$pkg\u0000Package interrupted")
            }
            message("testSuiteFinished", "name" to pkg, "nodeId" to id)
        }
        if (reason == GoTestTerminalReason.USER_STOP) message("message", "text" to "Go test execution stopped by user", "status" to "NORMAL")
        else if (reason == GoTestTerminalReason.PROCESS_FAILURE) message("message", "text" to "Go test process exited unsuccessfully; see output", "status" to "ERROR")
        suites.clear(); tests.clear(); failedPackages.clear()
    }
}
