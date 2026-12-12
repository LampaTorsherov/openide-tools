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
        println("Go indentation checks PASS")
    }
}
