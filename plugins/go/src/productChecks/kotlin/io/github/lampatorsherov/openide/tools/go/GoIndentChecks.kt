package io.github.lampatorsherov.openide.tools.go

object GoIndentChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(GoIndent.afterEnter("func f() {", "") == "\t")
        check(GoIndent.afterEnter("\tif true {", "") == "\t\t")
        check(GoIndent.afterEnter("\tprintln(x)", "") == "\t")
        check(GoIndent.afterEnter("\t// {", "") == "\t")
        check(GoIndent.afterEnter("\t\t// b := 1", "") == "\t\t")
        check(GoIndent.afterEnter("\t// a := 0", "") == "\t")
        check(GoIndent.afterEnter("func f() {", "}") == "")
        check(GoIndent.splitBlock("func f() {", "}") == ("\t" to ""))
        check(GoIndent.splitBlock("\tif true {", "  } else {") == ("\t\t" to "\t"))
        check(GoIndent.splitBlock("func f() {", "") == null)
        check(GoIndent.splitBlock("// {", "}") == null)
        val raw = "package p\nvar x = `abc\n{"
        check(GoIndent.inRawOrComment(raw, raw.length))
        val comment = "package p\n/* open\n{"
        check(GoIndent.inRawOrComment(comment, comment.length))
        val code = "package p\nvar x = \"abc\"\nfunc f() {"
        check(!GoIndent.inRawOrComment(code, code.length))
        val lineComment = "package p\n// comment"
        check(!GoIndent.inRawOrComment(lineComment, lineComment.length))
        fun native(previous: String, current: String, offset: Int = 0): String? {
            val text = previous + "\n" + current
            return GoIndent.nativeLineIndent(text, 0, previous.length, previous.length + 1, previous.length + 1 + offset, text.length)
        }
        check(native("func f() {", "") == "\t")
        check(native("\tif ok {", "\t\t}", 2) == "\t")
        check(native("\tprintln(x)", "    ", 4) == "\t")
        check(native("var x = `abc", "") == null)
        check(native("/* open", "") == null)
        check(native("func f() {", "x", 1) == null)
        fun eligible(source: String) = goTemplatePosition(source, source.length, GoIndentPrefix())
        check(eligible("") && eligible("package p\n\t") && eligible("/* done */\n  "))
        check(!eligible("x.") && !eligible("// ") && !eligible("var s = \""))
        check(!eligible("/* open\n\t") && !eligible("var s = `raw\n  "))
        check(!eligible(" ".repeat(65537)) && !eligible("// header\n".repeat(30000)))
        for (key in listOf("gofn", "goif", "goerr")) {
            for (before in listOf("", "package p\n\t", "/* done */\n  ", "x.", "// ", "/* open\n", "var s = `raw\n")) {
                val start = before.length
                check(goTemplatePosition(before + key, start, GoIndentPrefix()) == eligible(before))
                check(goTemplatePosition(before + key + "IntellijIdeaRulezzz", start, GoIndentPrefix()) == eligible(before))
            }
        }
        check(!goTemplatePosition("", -1, GoIndentPrefix()) && !goTemplatePosition("", 1, GoIndentPrefix()))

        val prefix = GoIndentPrefix()
        val large = "// generated\n" + "var x = 1\n".repeat(8000) + "func f() {"
        check(prefix.stateAt(large, large.length) == GoIndent.State.CODE)
        check(GoIndent.nativeLineIndent(large + "\n", large.lastIndexOf('\n') + 1, large.length, large.length + 1, large.length + 1, large.length + 1, prefix) == "\t")
        val changed = "/*" + large.drop(2)
        prefix.invalidate(0)
        check(GoIndent.isProtected(prefix.stateAt(changed, changed.length)))
        prefix.invalidate(0)
        val split = " ".repeat(4095) + "/* comment */" + " `raw\ntext` "
        check(prefix.stateAt(split, 4096) == GoIndent.State.SLASH)
        check(prefix.stateAt(split, 4097) == GoIndent.State.BLOCK)
        check(prefix.stateAt(split, split.length) == GoIndent.State.CODE)
        prefix.invalidate(4095)
        val rawBoundary = " ".repeat(4095) + "`" + "x".repeat(70000)
        check(prefix.stateAt(rawBoundary, rawBoundary.length) == GoIndent.State.RAW)
        val huge = " ".repeat(600000) + "{"
        val cold = GoIndentPrefix()
        check(cold.stateAt(huge, huge.length) == null)
        check(cold.stateAt(huge, huge.length) == null)
        check(cold.stateAt(huge, huge.length) == GoIndent.State.CODE)
        val warmed = GoIndentPrefix()
        val worker = warmed.fork()
        worker.warm(huge, huge.length)
        warmed.mergeFrom(worker)
        check(warmed.stateAt(huge, huge.length) == GoIndent.State.CODE)
        warmed.invalidate(0)
        check(warmed.stateAt(huge, huge.length) == null)
        println("Go indentation checks PASS")
    }
}
