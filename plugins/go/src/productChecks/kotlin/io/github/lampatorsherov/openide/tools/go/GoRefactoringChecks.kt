package io.github.lampatorsherov.openide.tools.go

internal object GoRefactoringChecks {
    fun run() {
        for (bits in 0..15) {
            fun bit(n: Int) = bits and n != 0
            val route = goEditRoute(bit(8), bit(4), bit(2), bit(1))
            check((route == GoEditRoute.DIRECT) == (bits in 4..5))
            check((route == GoEditRoute.RESOLVE) == (bits == 1))
            check((route == GoEditRoute.COMMAND) == (bits in 2..3))
            check((route == GoEditRoute.DISABLED) == (bits >= 8))
        }
        val source = "🚀 x\nabc"
        check(goImportOffset(source, 0, 1) == null && goImportOffset(source, 1, 0) == 5)
        val x = GoImportTextEdit(3, 4, "value")
        val y = GoImportTextEdit(5, 8, "b")
        check(goRefactoringText(source, listOf(x, y)) == "🚀 value\nb")
        for (bad in listOf(x, y.copy(start = 2), y.copy(end = 9), y.copy(text = "\r"), y.copy(start = -1))) {
            check(goRefactoringText(source, listOf(x, bad)) == null)
        }
        check(goRefactoringText(source, List(65) { x }) == null)
        val data = mutableListOf("a", "b")
        val before = data.toList()
        fun commit(stale: Int, fail: Int) = goCommitRefactoring(listOf(0, 1),
            { it != stale && data[it] == before[it] },
            { data[it] += "!"; check(it != fail) }, { data[it] = before[it] })
        check(!commit(1, -1) && data == before)
        check(runCatching { commit(-1, 1) }.isFailure && data == before)
        check(commit(-1, -1) && !commit(-1, -1) && data == listOf("a!", "b!"))
    }
}
