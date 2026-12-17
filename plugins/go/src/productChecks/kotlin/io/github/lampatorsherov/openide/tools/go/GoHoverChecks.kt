package io.github.lampatorsherov.openide.tools.go

object GoHoverChecks {
    @JvmStatic fun main(args: Array<String>) {
        val sample = "fmt.Println(value_2)"
        check(goHoverSpan(sample, 5) == GoHoverSpan(4, 11))
        check(goHoverSpan(sample, 10) == GoHoverSpan(4, 11))
        check(goHoverSpan(sample, 16) == GoHoverSpan(12, 19))
        check(goHoverSpan(sample, 3) == null)
        check(goHoverSpan(sample, 11) == null)
        check(goHoverSpan(sample, sample.length) == null)
        check(goHoverSpan("abc 123", 5) == null)
        check(goHoverSpan("x_2", 2) == GoHoverSpan(0, 3))
        check(goHoverSpan("变量", 1) == GoHoverSpan(0, 2))
        val supplementary = "\uD801\uDC00x"
        check(goHoverSpan(supplementary, 1) == GoHoverSpan(0, 3))
        check(goHoverSpan("x".repeat(513), 256) == null)
        val q = GoNavigationPosition(3, 5)
        check(isGoDeclarationPosition(true, q, q))
        check(!isGoDeclarationPosition(false, q, q))
        check(!isGoDeclarationPosition(true, q, GoNavigationPosition(3, 6)))
        check(!isGoDeclarationPosition(true, q, GoNavigationPosition(4, 5)))
        check(goBriefDefinition("```go\nfunc calculate(x int) int\n```\n\nFull documentation.") == "func calculate(x int) int")
        check(goBriefDefinition("func (c Counter) Value() int\r\n\r\nDocs") == "func (c Counter) Value() int")
        check(goBriefDefinition("```go\ntype T struct {\n\tX int\n}\n```\nMore") == "type T struct {\n X int\n}")
        check(goBriefDefinition(" ") == null)
        check(goBriefDefinition("```go\n```") == null)
        check(goBriefDefinition("abc\u0000def") == "abcdef")
        check(goBriefDefinition("a".repeat(200))?.length == 120)
        check(goBriefDefinition((1..12).joinToString("\n"))?.lines()?.size == 9)
        check(goNeedsFunctionDeclarationFallback(false, false))
        check(goNeedsFunctionDeclarationFallback(true, true))
        check(!goNeedsFunctionDeclarationFallback(true, false))
        val ctrl = java.awt.event.InputEvent.CTRL_DOWN_MASK
        val shift = java.awt.event.InputEvent.SHIFT_DOWN_MASK
        check(goNavigationModifiers(ctrl or shift) == (ctrl or shift))
        check(goNavigationModifiers(java.awt.event.InputEvent.BUTTON1_DOWN_MASK) == 0)
        check(goNavigationModifiers(2) == ctrl) // legacy CTRL_MASK
        var cancelled = 0
        val queued = GoNavigationRequest()
        queued.cancel()
        check(!queued.attach { cancelled++ } && !queued.current && cancelled == 0)
        val running = GoNavigationRequest()
        check(running.attach { cancelled++ })
        running.cancel(onlyPending = true)
        running.cancel()
        running.complete()
        check(!running.current && cancelled == 1)
        val completed = GoNavigationRequest()
        check(completed.attach { cancelled++ })
        completed.complete()
        completed.cancel(onlyPending = true)
        check(completed.current && cancelled == 1)
        completed.cancel()
        check(!completed.current && cancelled == 1)
        println("Go Ctrl-hover display and declaration position checks PASS")
    }
}
