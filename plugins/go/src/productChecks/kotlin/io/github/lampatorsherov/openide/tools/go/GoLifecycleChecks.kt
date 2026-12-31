package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import io.github.lampatorsherov.openide.tools.go.GoLifecycleState.Action.*

/** Deterministic policy tests; no simulated platform events or native acceptance. */
object GoLifecycleChecks {
    private fun sdkAttachmentFailures() {
        // A rejected native write never reaches publication. A rejected
        // publication leaves the committed native SDK intact. Neither queues a query.
        for (restoring in listOf(false, true)) for (auto in listOf(false, true)) {
            for (failure in GoSdkStep.entries) {
                val sdk = GoSdkTransition()
                sdk.trust.begin(restoring && auto)
                val ticket = sdk.begin(explicit = !restoring)
                val calls = mutableListOf<GoSdkStep>()
                val completions = mutableListOf<GoSdkStep?>()
                val exception = IllegalStateException("fixture")
                fun invoke(step: GoSdkStep) {
                    calls.add(step)
                    if (failure == step) throw exception
                }
                val error = runCatching {
                    sdk.commit(ticket, true, { invoke(GoSdkStep.WRITE) }, { invoke(GoSdkStep.LIBRARIES) },
                        { invoke(GoSdkStep.REFRESH); auto }, { completions.add(it) })
                }.exceptionOrNull()
                check(error === exception && calls == GoSdkStep.entries.take(failure.ordinal + 1))
                check(completions == listOf(failure) && !sdk.current(ticket))
                check(!sdk.deferReplacement && !sdk.trust.waiting)
                val next = sdk.begin(true)
                sdk.commit(next, true, {}, {}, { auto }) { check(it == null) }
                check(sdk.deferReplacement == auto && !sdk.current(next))
                check(!sdk.attached(ticket, false) && !sdk.attached(next, false))
                check(sdk.deferReplacement == auto)
                sdk.settled()
                check(!sdk.deferReplacement)
            }
        }

        val sdk = GoSdkTransition()
        sdk.trust.begin(true)
        val a = sdk.begin(false)
        sdk.commit(a, true, {}, {}, { true }) { check(it == null) }
        check(sdk.trust.waiting && !sdk.deferReplacement)
        val b = sdk.begin(true)
        var c = 0L
        val stale = IllegalArgumentException("superseded")
        val lateFailure = runCatching {
            sdk.commit(b, true, { c = sdk.begin(true); throw stale }, { error("late publish") },
                { error("late refresh") }) { error("late completion") }
        }.exceptionOrNull()
        check(lateFailure === stale && sdk.current(c))
        sdk.settled() // terminal callback from A while C is attaching
        check(sdk.deferReplacement && sdk.trust.waiting)
        sdk.commit(b, true, { error("stale write") }, { error("stale publication") },
            { error("stale refresh") }) { error("stale completion") }
        check(sdk.current(c) && sdk.trust.waiting)
        sdk.commit(c, true, {}, {}, { false }) { check(it == null) }
        check(!sdk.deferReplacement && !sdk.trust.waiting)

        // Even a successful native callback can synchronously change selection.
        val publishing = sdk.begin(true)
        var replacement = 0L
        sdk.commit(publishing, true, {}, { replacement = sdk.begin(true) },
            { error("superseded refresh") }) { error("superseded completion") }
        check(sdk.current(replacement) && sdk.deferReplacement)
        sdk.commit(replacement, false, {}, {}, { true }) { check(it == null) }
        check(!sdk.deferReplacement) // missing SDK home, no explicit replacement wait

        val cancelled = java.util.concurrent.CancellationException()
        val ticket = sdk.begin(true)
        val caught = runCatching {
            sdk.commit(ticket, true, {}, { throw cancelled }, { error("cancelled refresh") }) {
                check(it == GoSdkStep.LIBRARIES)
            }
        }.exceptionOrNull()
        check(caught === cancelled && !sdk.deferReplacement && !sdk.current(ticket))
        val invalidated = sdk.begin(true)
        sdk.commit(invalidated, true, { sdk.invalidate() }, { error("invalidated publication") },
            { error("invalidated refresh") }) { error("invalidated completion") }
        check(!sdk.deferReplacement && !sdk.current(invalidated))
    }

    @JvmStatic fun main(args: Array<String>) {
        val s = GoLifecycleState<String>()
        check(s.decide("A", emptyList(), false) == NONE)
        check(s.decide("A", emptyList(), true, allowStart = false) == NONE)
        check(s.decide("A", emptyList(), true, deferReplacement = true) == START)
        val aTicket = s.submitted("A")
        check(s.decide("B", emptyList(), true) == WAIT)
        check(!s.completed(aTicket + 1))
        check(s.pending == "A")
        check(s.completed(aTicket))
        check(s.pending == null)
        check(s.decide("A", emptyList(), true, allowStart = false) == NONE)
        check(s.decide("B", listOf("A"), true, deferReplacement = true) == WAIT)
        check(s.decide("B", listOf("A"), true) == REPLACE)
        s.stopSubmitted(replace = true)
        check(s.decide("B", listOf("A"), true) == WAIT)
        check(!s.stopCompleted(false))
        check(s.stopCompleted(true))
        check(s.decide("B", emptyList(), true) == START)
        val bTicket = s.submitted("B")
        check(!s.completed(aTicket))
        check(s.completed(bTicket))
        check(s.decide("B", listOf("B"), true) == NONE)
        check(s.decide("B", listOf("B"), false) == NONE)
        check(s.decide("C", listOf("B"), false) == STOP)
        check(s.decide(null, listOf("B"), true) == STOP)
        check(s.decide("B", listOf("B", "B"), true) == REPLACE)
        val stale = s.submitted("B")
        s.invalidate()
        check(!s.completed(stale))
        check(s.pending == null && s.desired == null && s.applied.isEmpty())
        check(s.decide(null, listOf("B"), false) == STOP)
        // A restored project with identical intent still waits for removal.
        val revokedSession = GoLifecycleState<String>()
        val pending = revokedSession.submitted("A")
        revokedSession.invalidate()
        revokedSession.stopSubmitted(replace = false)
        check(!revokedSession.completed(pending))
        check(revokedSession.decide("A", listOf("A"), true) == WAIT)
        check(!revokedSession.reconciled("A") && !revokedSession.stopCompleted(false))
        check(revokedSession.stopCompleted(true))
        check(revokedSession.decide("A", emptyList(), true) == START)

        // A registered client is not a readiness receipt while replacement or
        // native start acknowledgement is outstanding (I10 after Go Tool).
        val ready = GoLifecycleState<String>()
        check(!ready.reconciled("A"))
        check(ready.decide("A", listOf("A"), true) == NONE)
        check(ready.reconciled("A"))
        check(ready.decide("B", listOf("A"), true) == REPLACE)
        check(!ready.reconciled("A") && !ready.reconciled("B"))
        ready.stopSubmitted(replace = true)
        check(ready.decide("A", listOf("A"), true) == WAIT)
        check(!ready.reconciled("A"))
        check(ready.stopCompleted(true))
        check(ready.decide("B", emptyList(), true) == START)
        val replacement = ready.submitted("B")
        check(ready.decide("B", listOf("B"), true) == WAIT)
        check(!ready.reconciled("B"))
        check(ready.completed(replacement))
        check(ready.decide("B", listOf("B"), true) == NONE)
        check(ready.reconciled("B"))
        ready.invalidate()
        check(!ready.reconciled("B"))
        val trust = GoTrustRestoreBarrier()
        trust.begin(true); check(trust.waiting)
        trust.settled(); check(trust.waiting) // stale result before SDK attachment
        trust.attached(true); check(trust.waiting)
        trust.settled(); check(!trust.waiting)
        trust.begin(true); trust.attached(false); check(!trust.waiting)
        trust.begin(true); trust.clear(); trust.attached(true); check(!trust.waiting)
        trust.begin(false); check(!trust.waiting)
        val sdk = GoSdkTransition()
        val initial = sdk.begin(false)
        check(!sdk.deferReplacement)
        val first = sdk.begin(true)
        check(!sdk.current(initial) && sdk.deferReplacement)
        sdk.attached(initial, false)
        sdk.settled() // old resolver result must not release attachment phase
        check(sdk.deferReplacement)
        val second = sdk.begin(true)
        sdk.attached(first, false)
        check(sdk.deferReplacement)
        sdk.attached(second, true)
        check(sdk.deferReplacement)
        sdk.settled()
        check(!sdk.deferReplacement)
        sdk.attached(sdk.begin(true), false)
        check(!sdk.deferReplacement)
        val revoked = sdk.begin(true)
        sdk.invalidate()
        check(!sdk.current(revoked) && !sdk.deferReplacement)

        sdkAttachmentFailures()
        println("Go SDK attachment failure, cancellation, stale callback and recovery checks PASS")
        val base = Path.of("project").toAbsolutePath().normalize()
        val workspace = base.resolve("go.work")
        val a = base.resolve("a")
        val b = base.resolveSibling("b")
        val c = base.resolve("standalone")
        check(goWorkspaceFolders(setOf(base), emptyList()) == setOf(base))
        check(goWorkspaceFolders(setOf(base), listOf(GoFolderContext(workspace, workspace, setOf(a, b)),
            GoFolderContext(c, null, setOf(c)))) == setOf(base, c))
        check(goWorkspaceFolders(setOf(base), listOf(GoFolderContext(a, null, setOf(a)))) == setOf(a))
        val externalWorkspace = base.parent.resolve("go.work")
        check(goWorkspaceFolders(setOf(base), listOf(GoFolderContext(externalWorkspace, externalWorkspace, setOf(a, b)))) == setOf(a, b))
        val rootWorkspace = base.root.resolve("go.work")
        check(goWorkspaceFolders(setOf(base), listOf(GoFolderContext(rootWorkspace, rootWorkspace, setOf(a, b, base.root)))) == setOf(a, b))
        check(goWorkspaceFolders(setOf(base.root), emptyList()).isEmpty())
        check(goProjectionChange(mapOf(a to "a", b to "b"), linkedMapOf(b to "b", a to "a")) == GoProjectionChange.NONE)
        check(goProjectionChange(mapOf(a to "a"), mapOf(a to "renamed")) == GoProjectionChange.PRESENTATION)
        check(goProjectionChange(mapOf(a to "a"), mapOf(b to "a")) == GoProjectionChange.PHYSICAL)

        val temp = java.nio.file.Files.createTempDirectory("go-lsp-bootstrap-").toRealPath()
        try {
            val project = java.nio.file.Files.createDirectory(temp.resolve("project"))
            val first = java.nio.file.Files.createDirectory(project.resolve("a"))
            val outside = java.nio.file.Files.createDirectory(temp.resolve("outside space"))
            val sdkRoot = java.nio.file.Files.createDirectory(temp.resolve("sdk"))
            java.nio.file.Files.writeString(first.resolve("go.mod"), "module example.org/a\n\ngo 1.23.0\n")
            java.nio.file.Files.writeString(outside.resolve("go.mod"), "module example.org/outside\n\ngo 1.23.0\n")
            val work = java.nio.file.Files.writeString(project.resolve("go.work"), "go 1.23.0\nuse (\n ./a\n \"../outside space\"\n)\n")
            fun seed() = goLocalSessionSeed(setOf(project, first), mapOf("GOENV" to "off"), sdkRoot)
            val before = checkNotNull(seed())
            check(before.contexts == setOf(GoFolderContext(work, work, setOf(first, outside))))
            check(goWorkspaceFolders(setOf(project), before.contexts.toList()) == setOf(project))
            val observation = GoLspContextState(work, setOf(first, outside), GoEffectiveToolchain("go1.23.2", sdkRoot, "local"),
                true, false, false, emptySet(), emptySet(), emptyMap(), true)
            val state = mapOf(work to observation)
            check(goInitialObservationConfirms(before, seed(), state))
            check(!goInitialObservationConfirms(before, seed(), mapOf(work to observation.copy(available = false))))
            check(!goInitialObservationConfirms(before, seed(), mapOf(work to observation.copy(partial = true))))
            check(!goInitialObservationConfirms(before, seed(), mapOf(work to observation.copy(completeBuildList = false))))
            check(!goInitialObservationConfirms(before, seed(), mapOf(work to observation.copy(toolchain = GoEffectiveToolchain("go1.23.2", outside, "local")))))
            val launcher = java.nio.file.Files.writeString(sdkRoot.resolve("go"), "test launcher")
            val invocation = GoInvocation(launcher.toString(), mapOf("GOENV" to "off"), emptyList(), emptyList())
            val routing = setOf(first, outside, sdkRoot)
            val hint = checkNotNull(goEncodeRoutingHint(seed(), invocation, routing))
            check(goDecodeRoutingHint(hint, seed(), invocation) == routing)
            check(goDecodeRoutingHint(hint.replaceFirst("v2", "v1"), seed(), invocation) == null)
            check(goEncodeRoutingHint(seed(), invocation, routing + setOf(temp.root)) == null)
            check(goDecodeRoutingHint(hint, seed(), invocation.copy(environment = invocation.environment + ("GOWORK" to "off"))) == null)
            check(goDecodeRoutingHint(hint, seed(), invocation.copy(packageFlags = listOf("-overlay=x"))) == null)
            check(goEncodeRoutingHint(seed(), invocation.copy(packageFlags = listOf("-modfile=other.mod")), routing) == null)
            check(goDecodeRoutingHint(hint + "\ninvalid", seed(), invocation) == null)
            java.nio.file.Files.writeString(outside.resolve("go.sum"), "changed local input")
            check(goDecodeRoutingHint(hint, seed(), invocation) == null)
            java.nio.file.Files.delete(outside.resolve("go.sum"))
            java.nio.file.Files.createDirectory(first.resolve("vendor"))
            check(!goInitialObservationConfirms(before, seed(), state))
            java.nio.file.Files.delete(first.resolve("vendor"))
            java.nio.file.Files.writeString(first.resolve("go.mod"), "module example.org/changed\n\ngo 1.23.0\n")
            check(!goInitialObservationConfirms(before, seed(), state))
            check(goLocalSessionSeed(setOf(first, outside), mapOf("GOWORK" to "off", "GOENV" to "off"), sdkRoot)?.contexts ==
                setOf(GoFolderContext(first, null, setOf(first)), GoFolderContext(outside, null, setOf(outside))))
        } finally { temp.toFile().deleteRecursively() }

        val sync = GoLibrarySyncState()
        sync.request(false)
        check(!sync.disableAutomatic() && !sync.hasPending)
        sync.request(false)
        val auto = checkNotNull(sync.begin())
        check(sync.disableAutomatic() && !sync.current(auto))
        sync.finish(auto)
        sync.request(true)
        val manual = checkNotNull(sync.begin())
        check(!sync.disableAutomatic() && sync.current(manual))
        sync.request(false)
        check(!sync.disableAutomatic() && sync.hasExplicit && sync.hasPending)
        sync.finish(manual)
        check(checkNotNull(sync.begin()).explicit)
        println("Go lifecycle decision, SDK transition, workspace folder, projection and auto/manual sync checks PASS")
    }
}
