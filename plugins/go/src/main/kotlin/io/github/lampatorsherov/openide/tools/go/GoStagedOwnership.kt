package io.github.lampatorsherov.openide.tools.go

import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** EDT-owned ledger for detached SDK objects. Equality, name and home cannot identify a clone.
 * A disposal listener must only capture its marker, never the editor or the whole ledger. */
internal class GoStagedOwnership<T : Any> {
    private val owned = IdentityHashMap<T, AtomicBoolean>()

    fun track(value: T): () -> Unit {
        check(!owned.containsKey(value))
        val disposed = AtomicBoolean()
        owned[value] = disposed
        return { disposed.set(true) }
    }

    /** Successful submission transfers ownership permanently, including on subsequent rollback.
     * On failure, a registration may already have been published through a different wrapper. */
    fun submit(value: T, registered: () -> Boolean, publish: () -> Unit) {
        check(owned[value]?.get() == false)
        try {
            publish()
        } catch (failure: Throwable) {
            // If the table cannot be read, never dispose a potentially live registration.
            val transferred = try { registered() } catch (lookup: Throwable) {
                failure.addSuppressed(lookup)
                true
            }
            if (transferred) owned.remove(value)
            throw failure
        }
        owned.remove(value)
    }

    fun close(dispose: (T) -> Unit) {
        val pending = owned.entries.map { it.key to it.value }
        owned.clear()
        for ((value, marker) in pending) if (marker.compareAndSet(false, true)) dispose(value)
    }
}
