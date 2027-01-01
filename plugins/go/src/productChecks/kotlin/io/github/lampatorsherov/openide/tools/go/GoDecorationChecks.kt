package io.github.lampatorsherov.openide.tools.go

object GoDecorationChecks {
    private fun checkSessionReplacement() {
        var revision = 102L
        val sessions = GoVisionSessions { revision++ }
        val old = GoVisionSessions.Token()
        val current = GoVisionSessions.Token()
        sessions.initialized(old)
        sessions.initialized(current)
        check(revision == 104L)
        // I20 opens the target chooser on the new client before the old one exits.
        sessions.stopped(old)
        check(goVisionSnapshotCurrent(7, 104, 7, revision))
        check(!goVisionSnapshotCurrent(7, 103, 7, revision))
        check(!goVisionSnapshotCurrent(7, 104, 8, revision))
        sessions.stopped(current)
        check(revision == 105L && !goVisionSnapshotCurrent(7, 104, 7, revision))
        sessions.stopped(current)
        check(revision == 105L)

        // Ordinary stop before replacement, plus a separate project.
        var otherRevision = 0
        val other = GoVisionSessions { otherRevision++ }
        sessions.initialized(old)
        other.initialized(GoVisionSessions.Token())
        sessions.stopped(old)
        check(revision == 107L && otherRevision == 1)
        sessions.initialized(current)
        check(revision == 108L)
        sessions.stopped(old)
        check(revision == 108L && otherRevision == 1)
        sessions.stopped(current)
        check(revision == 109L)
    }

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
        check(goVisionSnapshotCurrent(7, 11, 7, 11))
        check(!goVisionSnapshotCurrent(7, 11, 8, 11)) // local edit
        check(!goVisionSnapshotCurrent(7, 11, 7, 12)) // cross-file edit, deletion, SDK/server change
        check(!goVisionSnapshotCurrent(7, 11, 8, 12))
        checkSessionReplacement()
        println("Go decoration anchor and snapshot checks PASS")
    }
}
