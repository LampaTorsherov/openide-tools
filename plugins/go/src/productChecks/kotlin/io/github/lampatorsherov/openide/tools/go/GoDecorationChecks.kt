package io.github.lampatorsherov.openide.tools.go

object GoDecorationChecks {
    @JvmStatic fun main(args: Array<String>) {
        val text = "func ProbeSay() {}"
        check(GoDecorationAnchor.textAt(text, 5) == "ProbeSay")
        check(GoDecorationAnchor.matches(text, 5, "ProbeSay"))
        check(GoDecorationAnchor.matches("// comment\n" + text, 16, "ProbeSay"))
        check(!GoDecorationAnchor.matches("func ProbeSay2() {}", 5, "ProbeSay"))
        check(!GoDecorationAnchor.matches("func xProbeSay() {}", 6, "ProbeSay"))
        check(!GoDecorationAnchor.matches("func Removed() {}", 5, "ProbeSay"))
        check(!GoDecorationAnchor.matches("", 0, "ProbeSay"))
        check(!GoDecorationAnchor.matches(text, -1, "ProbeSay"))
        check(GoDecorationAnchor.textAt(text, 4) == null)
        check(GoDecorationAnchor.textAt(text, 6) == null)
        val unicode = "type 名_𐐀2 struct{}"
        check(GoDecorationAnchor.textAt(unicode, 5) == "名_𐐀2")
        check(GoDecorationAnchor.matches(unicode, 5, "名_𐐀2"))
        check(GoDecorationAnchor.prefixAt(text, 5) == "func ")
        check(GoDecorationAnchor.prefixAt("\t" + text, 6) == "func ")
        check(GoDecorationAnchor.prefixAt("// " + text, 8) == "// func ")
        check(GoDecorationAnchor.prefixAt("x".repeat(513) + " A", 514) == null)
        println("Go decoration anchor checks PASS")
    }
}
