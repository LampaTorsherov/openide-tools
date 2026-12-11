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
        println("Go Ctrl-hover display span checks PASS")
    }
}
