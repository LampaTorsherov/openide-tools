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
        check(goDeleteImportAction("Delete import:  \"fmt\"", "fmt"))
        check(goDeleteImportAction("Delete import: alias \"example.org/dep\"", "example.org/dep"))
        check(goDeleteImportAction("Delete import: . \"fmt\"", "fmt"))
        check(!goDeleteImportAction("Delete import: _ \"fmt\"", "fmt"))
        check(!goDeleteImportAction("Delete import:  \"C\"", "C"))
        check(!goDeleteImportAction("Add import:  \"fmt\"", "fmt"))
        check(!goDeleteImportAction("Delete import:  \"other\"", "fmt"))
        check(!goDeleteImportAction("Organize Imports", "fmt"))

        check(goImportFixDiagnosticMessage("UnusedImport", "compiler", "\"fmt\" imported and not used") == "\"fmt\" imported but not used")
        check(goImportFixDiagnosticMessage("UnusedImport", "compiler", "\"fmt\" imported as f and not used") == "\"fmt\" imported but not used as f")
        check(goImportFixDiagnosticMessage("UnusedImport", "compiler", "\"fmt\" imported as _ and not used") == null)
        check(goImportFixDiagnosticMessage("UnusedVar", "compiler", "\"fmt\" imported and not used") == null)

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
        check(state.begin(30, 20) && state.retry(30) && state.begin(30, 20))
        state.block(30)
        check(!state.retry(30))
        state.userEdit(31, 100, true)
        check(!state.retry(30))
        check(state.begin(31, 20))
        state.userEdit(32, 100, false)
        check(!state.retry(31) && !state.accepts(32, 20))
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
        val lspRenderer = "com.intellij.platform.lsp.impl.features.inlayHints.LspInlayRenderer"
        check(goDeletedLspHint(lspRenderer, 6, 3, 9))
        check(!goDeletedLspHint(lspRenderer, 9, 3, 9))
        check(!goDeletedLspHint("com.intellij.codeInsight.hints.declarative.Renderer", 6, 3, 9))
        check(!goDeletedLspHint("com.intellij.platform.lsp.impl.ColorInlayRenderer", 6, 3, 9))
        println("Go editor parity checks PASS")
    }
}
