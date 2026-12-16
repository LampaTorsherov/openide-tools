package io.github.lampatorsherov.openide.tools.go

/** Candidate pure checks for the next implementation. Expected to fail on the audited revision. */
object GoAuditPureChecks {
    @JvmStatic fun main(args: Array<String>) {
        val failures = mutableListOf<String>()
        fun test(id: String, assertion: () -> Boolean) {
            if (!assertion()) failures.add(id)
        }
        test("GT-P10") {
            goNewModulePath("example.org/CON", "") == null &&
                goNewModulePath("example.org/nuL.txt", "") == null &&
                goNewModulePath("example.org/console", "") == "example.org/console"
        }
        test("GT-E01") {
            val text = "h1:" + "/".repeat(42) + "8="
            val token = GoManifestLex.next(text, 0, text.length)
            token.kind == ManifestKind.CHECKSUM && token.end == text.length
        }
        test("GT-E02") {
            val line = "if s != \"\" {"
            GoIndent.splitBlock(line, "}") == ("\t" to "") &&
                GoIndent.afterEnter(line, "") == "\t" &&
                GoIndent.inRawOrComment("x := `abc", 9)
        }
        test("GT-E04") {
            val input = "a".repeat(118) + "\uD801\uDC00z"
            val brief = requireNotNull(goBriefDefinition(input))
            brief == brief.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)
        }
        test("GT-R12") {
            !goToolMayMutate(listOf("work", "edit", "-json")) &&
                goToolMayMutate(listOf("work", "edit", "-use=./a"))
        }
        test("GT-P10 short names") { goNewModulePath("example.org/FOLDER~1.txt", "") == null }
        test("GT-E03") {
            val source = "abc\uD801\uDC00def"
            val wrapped = goWrapDefinition(source, 3) { it.codePointCount(0, it.length) }
            wrapped.replace("\n", "") == source && wrapped.lines().all { it.codePointCount(0, it.length) <= 3 }
        }
        test("GT-R07") { runCatching { validateGoTestBinaryArguments(listOf("-o=sample")) }.isSuccess &&
            runCatching { validateGoTestBinaryArguments(listOf("-test.run=Other")) }.isFailure }
        test("GT-C02") { runCatching { validateGoCompileFlags(GoExecutionKind.BUILD, listOf("-o=sample")) }.isFailure &&
            runCatching { validateGoCompileFlags(GoExecutionKind.BUILD, listOf("-ldflags=-s -w")) }.isSuccess }
        test("GT-R09") {
            val a = java.nio.file.Path.of(System.getProperty("java.io.tmpdir")).resolve("a").toAbsolutePath().toString()
            val b = java.nio.file.Path.of(a).resolveSibling("b").toString()
            goOutputApproval(a, GoOutputKind.FILE)?.consent != null &&
                goOutputApproval(a, GoOutputKind.FILE)?.consent != goOutputApproval(b, GoOutputKind.FILE)?.consent &&
                goOutputApproval(a, GoOutputKind.FILE)?.consent != goOutputApproval(a, GoOutputKind.DIRECTORY)?.consent &&
                goOutputApproval("relative", GoOutputKind.FILE)?.consent == null
        }
        test("GT-R08 template identity and consent") {
            val template = GoRunLocalState(environment = mapOf("DEMO" to "value"), privateIntent = mapOf("goTarget" to "./cmd"), replacementConsent = "old")
            val inherited = goRunTemplateState(template)
            val changed = inherited.copy(environment = inherited.environment + ("DEMO" to "other"))
            val revision = newGoRunLocalId()
            val owner = goRunTemplateOwner(GoExecutionKind.BUILD)
            val keys = GoExecutionKind.entries.map(::goRunTemplateKey)
            inherited.replacementConsent.isEmpty() && inherited.privateIntent == template.privateIntent &&
                changed.environment != inherited.environment && template.environment == inherited.environment &&
                keys.distinct().size == GoExecutionKind.entries.size && keys.all { it.startsWith("run.template.") } &&
                validGoRunLocalId(revision) == revision &&
                goRunLocalBindingMatches(owner, revision, owner, revision) &&
                !goRunLocalBindingMatches(owner, revision, goRunTemplateOwner(GoExecutionKind.TEST), revision) &&
                !goRunLocalBindingMatches(owner, revision, owner, newGoRunLocalId()) &&
                !goRunLocalBindingMatches(owner, revision, "OpenIDEGoBuild:Go Build", revision)
        }
        test("FA native draft revision stability") {
            val revisions = GoRunDraftRevision()
            val base = newGoRunLocalId()
            val first = GoRunLocalState(environment = mapOf("DEMO" to "one"))
            val second = first.copy(environment = mapOf("DEMO" to "two"))
            val firstToken = revisions.revision(base, first, false)
            val repeated = revisions.revision(base, first.copy(), false)
            val changed = revisions.revision(base, second, false)
            val reset = revisions.revision(base, second, true)
            val rebased = revisions.revision(changed, second, false)
            firstToken == repeated && listOf(firstToken, changed, reset, rebased).distinct().size == 4 &&
                listOf(firstToken, changed, reset, rebased).all { validGoRunLocalId(it) == it }
        }
        test("GT-U14 stable unique identity across pages and mutable details") {
            val root = java.nio.file.Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath()
            val a = GoObservationKey("module", root.resolve("a"), listOf("same"))
            val b = GoObservationKey("module", root.resolve("b"), listOf("same"))
            val next = List(105) { GoObservationKey("other", root, listOf(it)) to "detail" } +
                listOf(b to "new b", a to "changed a")
            val selected = goUniqueObservationIndex(next, a) { it.first }
            selected == 106 && goObservationPage(next, selected / 100, 100).items[6].second == "changed a" &&
                goUniqueObservationIndex(next.filterNot { it.first == a }, a) { it.first } == -1 &&
                goUniqueObservationIndex(next + (a to "duplicate"), a) { it.first } == -1 &&
                goUniqueObservationIndex(next, b) { it.first } == 105
        }
        test("GT-U17 typed errors preserve field and layer") {
            val empty = GoConfigurationLayer()
            fun error(defaults: GoConfigurationLayer = empty, local: GoConfigurationLayer = empty, windows: Boolean = false) =
                runCatching { resolveGoConfiguration("", defaults, empty, local, windows) }.exceptionOrNull() as? GoConfigurationValidation
            val flags = error(local = GoConfigurationLayer(buildFlags = listOf("-tags=dev")))
            val resolution = error(defaults = GoConfigurationLayer(resolutionFlags = listOf("-invalid")))
            val conflict = error(defaults = GoConfigurationLayer(buildFlags = listOf("-race")), local = GoConfigurationLayer(resolutionFlags = listOf("-race")))
            val conflict2 = error(defaults = GoConfigurationLayer(resolutionFlags = listOf("-race")), local = GoConfigurationLayer(buildFlags = listOf("-race")))
            val env = error(local = GoConfigurationLayer(environment = mapOf("GOWORK" to "secret\u0000")))
            val duplicate = error(local = GoConfigurationLayer(environment = linkedMapOf("Path" to "first", "PATH" to "second")), windows = true)
            val policy = error(local = GoConfigurationLayer(toolchain = "bad policy"))
            flags?.field == GoConfigurationField.BUILD_FLAGS && flags.origin == GoEnvironmentOrigin.PROJECT_LOCAL &&
                resolution?.field == GoConfigurationField.RESOLUTION_FLAGS && resolution.origin == GoEnvironmentOrigin.APPLICATION &&
                conflict?.field == GoConfigurationField.RESOLUTION_FLAGS && conflict.origin == GoEnvironmentOrigin.PROJECT_LOCAL &&
                conflict2?.field == GoConfigurationField.BUILD_FLAGS && conflict2.origin == GoEnvironmentOrigin.PROJECT_LOCAL &&
                env?.field == GoConfigurationField.ENVIRONMENT && env.key == "GOWORK" && env.message?.contains("secret") == false &&
                duplicate?.key == "PATH" && duplicate.field == GoConfigurationField.ENVIRONMENT &&
                policy?.field == GoConfigurationField.TOOLCHAIN
        }
        check(failures.isEmpty()) { "Go audit regressions: " + failures.joinToString() }
        println("Go audit pure regression checks PASS")
    }
}
