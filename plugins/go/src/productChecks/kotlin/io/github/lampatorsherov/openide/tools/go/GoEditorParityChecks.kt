package io.github.lampatorsherov.openide.tools.go

object GoEditorParityChecks {
    @JvmStatic fun main(args: Array<String>) {
        // Large viewport: finite chunks cover every declaration exactly once.
        val visited = mutableListOf<Int>()
        var cursor = 0
        while (cursor < 97) {
            val start = cursor
            val done = goVisionBatch(97 - cursor, clock = { 0L }) { index, timeout ->
                check(timeout in 1..400); visited += start + index; true
            }
            check(done in 1..32)
            cursor += done
        }
        check(visited == (0 until 97).toList())
        var now = 0L
        check(goVisionBatch(100, clock = { now }) { _, _ -> now += 500_000_000L; true } == 3)
        check(goVisionBatch(100, clock = { 0L }) { index, _ -> index < 3 } == 3)
        check(goVisionBatch(0, clock = { 0L }) { _, _ -> error("empty batch") } == 0)
        check(goVisionRelevantName("main.go") && goVisionRelevantName("go.work.sum"))
        check(!goVisionRelevantName("README.md") && !goVisionRelevantName("main.go.bak"))

        fun unused(message: String) = goUnusedImportPath("UnusedImport", "compiler", message)
        check(unused("\"fmt\" imported but not used") == "fmt")
        check(unused("\"fmt\" imported and not used") == "fmt")
        check(unused("\"example.org/dep\" imported as dep and not used") == "example.org/dep")
        check(unused("\"fmt\" imported as _ and not used") == null)
        check(unused("\"example.org/dep\" imported but not used as dep") == "example.org/dep")
        check(unused("\"C\" imported but not used") == null)
        check(unused("\"fmt\" imported but not used as _") == null)
        check(goUnusedImportPath("UnusedVar", "compiler", "\"fmt\" imported but not used") == null)
        check(goUnusedImportPath("UnusedImport", "other", "\"fmt\" imported but not used") == null)
        val state = GoAutoImportState()
        check(!state.accepts(1, 1)) // no mutation on opening a file
        state.userEdit(1, 100, true)
        check(!state.begin(1, 100) && !state.begin(0, 20))
        check(state.begin(1, 20) && state.current(1))
        check(!state.begin(1, 20)) // only one request per snapshot
        state.block(1)
        check(!state.current(1)) // another known error invalidates pending result
        state.userEdit(2, 120, true)
        check(state.begin(2, 20))
        state.automaticEdit(3, 10, 10, 0)
        check(!state.current(2) && state.begin(3, 30))
        state.userEdit(4, 20, false) // undo or disabled
        check(!state.accepts(4, 1))
        state.userEdit(5, 1000, true)
        for (i in 5L until 21L) {
            check(state.begin(i, 1))
            state.automaticEdit(i + 1, 1, 1, 0)
        }
        check(!state.accepts(21, 1)) // bounded chain
        state.userEdit(22, 100, true)
        check(state.begin(22, 20))
        state.automaticEdit(23, 100, 2, 0)
        check(!state.accepts(23, 1)) // unexpected edit beyond origin disarms
        state.userEdit(30, 100, true)
        check(state.begin(30, 20) && !state.begin(30, 20)) // no repeated request for same edit
        state.block(30)
        check(!state.current(30))
        state.userEdit(31, 100, true)
        check(state.begin(31, 20) && !state.current(30))
        state.userEdit(32, 100, false)
        check(!state.current(31) && !state.accepts(32, 20))
        val text = "package main\n\nimport \"fmt\"\n\nfunc main() {}\n"
        val start = goImportOffset(text, 2, 0)!!
        val end = goImportOffset(text, 3, 0)!!
        val origin = text.indexOf("func main") + 12
        val deletion = GoImportTextEdit(start, end, "")
        check(goValidateImportEdits(text, listOf(deletion), origin) == listOf(deletion))
        check(text.replaceRange(start, end, "").contains("func main() {}"))
        check(goValidateImportEdits(text, listOf(deletion, deletion), origin) == null)
        check(goValidateImportEdits(text, listOf(GoImportTextEdit(start, origin+1, "")), origin) == null)
        check(goValidateImportEdits(text, listOf(GoImportTextEdit(start, end, text.substring(start, end))), origin) == null)
        check(goValidateImportEdits(text, listOf(GoImportTextEdit(start, end, "\r")), origin) == null)
        check(goImportOffset(text, 2, 500) == null && goImportOffset(text, 100, 0) == null)
        check(goImportOffset("a😀b\n", 0, 3) == 3 && goImportOffset("a😀b\n", 0, 2) == null)
        check(goImportOffset("a\n", 1, 0) == 2)
        check(goValidateOrganizeImportEdits(text, listOf(deletion), origin, setOf("fmt")) == listOf(deletion))
        check(goValidateOrganizeImportEdits(text, listOf(deletion), origin, setOf("other")) == null)
        fun organize(before: String, after: String, allowed: Set<String>): Boolean {
            // Simulate gopls's header replacement, not a local semantic decision.
            val end = before.indexOf("func main")
            val newEnd = after.indexOf("func main")
            val edit = GoImportTextEdit(0, end, after.substring(0, newEnd))
            return goValidateOrganizeImportEdits(before, listOf(edit), end, allowed) != null
        }
        val grouped = "package main\n\nimport (\n\t\"fmt\"\n\talias \"os\"\n\t_ \"net/http/pprof\"\n)\n\nfunc main() {}\n"
        val withoutFmt = grouped.replace("\t\"fmt\"\n", "")
        check(organize(grouped, withoutFmt, setOf("fmt")))
        check(organize(grouped, withoutFmt.replace("\talias \"os\"\n", ""), setOf("fmt", "os")))
        check(!organize(grouped, withoutFmt.replace("\talias \"os\"\n", ""), setOf("fmt")))
        check(!organize(grouped, withoutFmt.replace("\t_ \"net/http/pprof\"\n", ""), setOf("fmt", "net/http/pprof")))
        check(!organize(grouped, withoutFmt.replace("alias \"os\"", "\"os\""), setOf("fmt")))
        check(!organize(grouped, withoutFmt.replace("alias \"os\"", "alias \"os\"\n\t\"net\""), setOf("fmt")))
        check(!organize(grouped.replace("\"fmt\"", "\"fmt\" // preserve"), withoutFmt, setOf("fmt")))
        check(!organize(grouped.replace("\"fmt\"", "\"C\""), withoutFmt, setOf("C")))
        check(organize("// license\n" + text, "// license\n" + text.replace("import \"fmt\"\n", ""), setOf("fmt")))
        check(!organize("// license\n" + text, text.replace("import \"fmt\"\n", ""), setOf("fmt")))
        check(!organize(grouped, withoutFmt.replace("\talias \"os\"\n\t_ \"net/http/pprof\"", "\t_ \"net/http/pprof\"\n\talias \"os\""), setOf("fmt")))
        val bodyEdit = GoImportTextEdit(origin, origin + 1, "x")
        check(goValidateOrganizeImportEdits(text, listOf(deletion, bodyEdit), text.length, setOf("fmt")) == null)
        println("Go editor parity checks PASS")
    }
}
