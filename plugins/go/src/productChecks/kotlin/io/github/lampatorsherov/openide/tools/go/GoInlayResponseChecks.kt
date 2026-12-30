package io.github.lampatorsherov.openide.tools.go

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.function.Predicate

object GoInlayResponseChecks {
    @JvmStatic fun main(args: Array<String>) {
        val pending = CompletableFuture<List<String>>()
        val normalized = normalizeGoListResponse(pending)
        check(!normalized.isDone)
        pending.complete(null)
        check(normalized.join().isEmpty())
        check(normalizeGoListResponse(CompletableFuture.completedFuture<List<String>>(null)).join().isEmpty())
        val empty = mutableListOf<String>()
        check(normalizeGoListResponse(CompletableFuture.completedFuture<List<String>>(empty)).join() === empty)
        val hints = listOf("a:", "b:")
        check(normalizeGoListResponse(CompletableFuture.completedFuture(hints)).join() === hints)

        val failed = CompletableFuture<List<String>>()
        val failure = IllegalStateException("RPC error")
        val failedResult = normalizeGoListResponse(failed)
        failed.completeExceptionally(failure)
        check(failedResult.isCompletedExceptionally && !failedResult.isCancelled)
        check((runCatching { failedResult.join() }.exceptionOrNull() as CompletionException).cause === failure)

        val upstream = CompletableFuture<List<String>>()
        val downstream = normalizeGoListResponse(upstream)
        check(downstream.cancel(true))
        check(upstream.isCancelled && downstream.isCancelled)
        check(!upstream.complete(null))
        check(downstream.isCancelled)

        val cancelled = CompletableFuture<List<String>>()
        val cancelledResult = normalizeGoListResponse(cancelled)
        cancelled.cancel(true)
        check(cancelledResult.isCancelled)
        // The real LSP4J services have Java default methods, including most RPCs.
        // Verify that the exact public-method interception forwards them unchanged.
        val negative = Predicate<String> { false }
        val thrown = IllegalStateException("delegate error")
        val delegate = object : Predicate<String> {
            override fun test(value: String): Boolean = throw thrown
            override fun negate(): Predicate<String> = negative
        }
        @Suppress("UNCHECKED_CAST")
        val contract = Predicate::class.java as Class<Predicate<String>>
        val wrapped = interceptGoInterfaceMethod(contract, delegate,
            Predicate::class.java.getMethod("test", Any::class.java)) { values -> values.single() == "accept" }
        check(wrapped.test("accept") && !wrapped.test("reject"))
        check(wrapped.negate() === negative)
        check(wrapped == wrapped && wrapped.hashCode() == System.identityHashCode(wrapped))
        val untouched = interceptGoInterfaceMethod(contract, delegate,
            Predicate::class.java.getMethod("negate")) { negative }
        check(runCatching { untouched.test("fail") }.exceptionOrNull() === thrown)
        println("Go inlay response and interface delegation checks PASS")
    }
}
