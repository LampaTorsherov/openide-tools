package io.github.lampatorsherov.openide.tools.go

import java.util.concurrent.CompletableFuture

/** A successful LSP null is an empty hint list, never a transport failure. */
internal fun <T> normalizeGoInlayResponse(source: CompletableFuture<List<T>>): CompletableFuture<List<T>> {
    val result = CompletableFuture<List<T>>()
    // CompletableFuture dependent stages do not propagate cancellation upstream.
    result.whenComplete { _, _ -> if (result.isCancelled && !source.isDone) source.cancel(true) }
    source.whenComplete { hints: List<T>?, failure: Throwable? ->
        if (failure == null) result.complete(hints.orEmpty())
        else result.completeExceptionally(failure)
    }
    return result
}

/**
 * Forward even Java interface default methods (Kotlin `by` does not do this).
 * Only one exact public method is intercepted. No private reflection or global hooks.
 */
internal fun <T : Any> interceptGoInterfaceMethod(
    contract: Class<T>, delegate: T, intercepted: java.lang.reflect.Method,
    replacement: (Array<out Any?>) -> Any?
): T = contract.cast(java.lang.reflect.Proxy.newProxyInstance(
    contract.classLoader, arrayOf(contract)
) { proxy, method, args ->
    val arguments = args ?: emptyArray()
    when {
        method == intercepted -> replacement(arguments)
        method.declaringClass == Any::class.java && method.name == "equals" -> proxy === arguments.singleOrNull()
        method.declaringClass == Any::class.java && method.name == "hashCode" -> System.identityHashCode(proxy)
        else -> try {
            method.invoke(delegate, *arguments)
        } catch (failure: java.lang.reflect.InvocationTargetException) {
            throw failure.targetException
        }
    }
})
