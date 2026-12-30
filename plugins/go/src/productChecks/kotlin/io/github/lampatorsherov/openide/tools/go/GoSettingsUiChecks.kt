package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

object GoSettingsUiChecks {
    @JvmStatic fun main(args: Array<String>) {
        val root = Path.of(System.getProperty("java.io.tmpdir"), "go-observation-fixture")
        fun environment(key: String, value: String?, input: String): String {
            val row = GoObservationRow(listOf("short", key, goObservedEnvironmentValue(key, value), input),
                fullCells = mapOf(0 to "full context"), rawPaths = mapOf(0 to "raw path"),
                identity = GoObservationKey("environment", root, listOf(key)))
            return row.selectedText()
        }
        check(environment("GOOS", "linux", "Host") == "GOOS\nEffective  linux\nInput  Host\nContext  full context")
        for (name in listOf("GOOS", "GOARCH", "CGO_ENABLED", "GOPROXY", "TOKEN")) {
            val masked = environment(name, "sensitive/value", "Application")
            check("Observed (masked)" in masked && "sensitive" !in masked && "raw path" !in masked)
        }
        check(goObservedEnvironmentValue("TOKEN", "simple") == "Observed (masked)")
        check(goObservedEnvironmentValue("GOARCH", "amd64") == "amd64")
        check(goObservedEnvironmentValue("CGO_ENABLED", "0") == "0")
        check(environment("TOKEN", null, "Project (unset)").contains("Unknown\nInput  Project (unset)"))
        val reason = "toolchain " + "version ".repeat(20) + "required"
        val diagnostic = GoObservationRow(listOf("Diagnostic", reason, "", "short"),
            identity = GoObservationKey("diagnostic", root), detail = "x".repeat(33000), fullCells = mapOf(3 to "full context"))
        check(diagnostic.selectedText().startsWith(reason + "\nContext  full context\n"))
        check(diagnostic.selectedText().endsWith("additional details omitted"))
        println("B4.3 selected observation values, masking and reasons PASS")
        fun fixture(n: Int) = (0 until n).map { i ->
            val name = "example.invalid/p${i.toString().padStart(4, '0')}"
            GoObservationRow(listOf(name, "context"), identity = GoObservationKey("module", root, listOf(i)),
                fullCells = mapOf(1 to root.resolve("context-$i").toString()), rawPaths = mapOf(1 to "raw-$i"),
                detailPaths = mapOf("Directory" to root.resolve("detail-$i").toString()), lazyDetail = { error("Filtering must not evaluate detail") })
        }
        for (size in listOf(1, 100, 101, 250, 1079)) {
            val rows = fixture(size)
            check(goFilterObservations(rows, "") === rows)
            val target = rows.last()
            check(goFilterObservations(rows, target.cells.first().uppercase()) == listOf(target))
            check(goFilterObservations(rows, "context-${size - 1}").contains(target))
            check(goFilterObservations(rows, "detail-${size - 1}").contains(target))
            val sorted = goFilterObservations(rows, "", 0, false)
            check(sorted.first() == target && sorted.size == size)
            check(goUniqueObservationIndex(sorted, target.identity) { it.identity } == 0)
            val changed = target.copy(cells = listOf("changed", "context"))
            val refreshed = listOf(changed) + rows.dropLast(1)
            check(goUniqueObservationIndex(refreshed, target.identity) { it.identity } == 0)
            check(goUniqueObservationIndex(refreshed + changed, target.identity) { it.identity } == -1)
            check(goFilterObservations(rows, "not present").isEmpty())
            check(goFilterObservations(rows, "", 0) { true }.isEmpty())
        }
        check(goSettingsSection("semantic highlighting") == "Editor")
        check(goSettingsSection("CGO_ENABLED") == "Build")
        check(goSettingsSection("environment variables") == "Environment")
        check(goSettingsSection("parameter names") == "Inlay hints")
        check(goSettingsSection("gopls analyzers") == "Analyzers")
        check(goSettingsSection("warnings") == "Analyzers")
        check(goSettingsSection("diagnosticsTrigger") == "gopls")
        check(goSettingsSection("effective JSON") == "gopls")
        check(goSettingsSection("staticcheck") == "Analyzers")
        check(goSettingsSection("advanced gopls JSON") == "Advanced")
        check(goSettingsSection("toolchain policy") == "Tools")
        check(goSettingsSection("nonsense") == null && goSettingsSection("") == null)
        println("FA-IV observation filter, sorting, identity and Settings search policy checks PASS")
    }
}
