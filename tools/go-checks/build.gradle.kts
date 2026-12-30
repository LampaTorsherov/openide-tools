// Cross-host source/CLI checks. No target IDE or product distribution dependency.
plugins {
    kotlin("jvm") version "2.4.20"
    application
}
repositories { mavenCentral() }
dependencies { implementation("com.google.code.gson:gson:2.13.2") }
kotlin { jvmToolchain(25) }
val goPlugin = layout.projectDirectory.dir("../../plugins/go")
kotlin.sourceSets.named("main") {
    kotlin.srcDirs(goPlugin.dir("src/main/kotlin"), goPlugin.dir("src/productChecks/kotlin"))
    // Explicit pure source boundary; a native import cannot silently turn this into an IDE test.
    val pure = listOf("GoLintModel", "GoLint", "GoGoplsOptions", "GoGoplsSchema", "GoAutoImportPolicy", "GoRefactoringPolicy", "GoChoiceFields", "GoConsolePosition", "GoContextRunPolicy", "GoInlining", "GoAssembly", "GoOptimization", "GoTrace", "GoTraceTimeline", "GoPprof", "GoProfileStore", "GoProfileAnalysis", "GoCoverageCollection", "GoCoverageProfile", "GoCoveragePresentation", "GoCoverageSources", "GoCoverageRun", "GoCoveragePolicy", "GoCoverageStore", "GoDecorationAnchor", "GoDependencyRoots", "GoDiagnostics",
        "GoDelve", "GoDap", "GoDapBreakpoints", "GoDapInspection", "GoDebugOptions", "GoExecutionPlan", "GoHostEnvironment", "GoHoverSpan", "GoIndent", "GoInlayResponse",
        "GoLibrarySyncState", "GoLifecycleState", "GoLocalBootstrap", "GoManifestLex", "GoModuleActionPolicy", "GoModuleGraph", "GoNavigationLogic", "GoNewFilePolicy",
        "GoNewProjectPolicy", "GoRunUiPolicy", "GoPackagePresentation", "GoObservationPolicy", "GoSettingsPolicy", "GoPresentation", "GoProjectConfiguration", "GoSdkHome", "GoStagedOwnership", "GoSemanticKind",
        "GoTargetPolicy", "GoVisionBatch", "GoWorkspaceModel", "GoTestEvents", "GoTestSelection")
    kotlin.include(pure.map { "**/$it.kt" } + "**/*Checks.kt")
}
sourceSets.named("main") { resources.srcDir(goPlugin.dir("src/main/resources")) }
application { mainClass.set("io.github.lampatorsherov.openide.tools.go.GoProductChecks") }
val goFixture = providers.environmentVariable("GO_CHECK_EXECUTABLE")
val cliChecks = listOf("GoFoundationChecks", "GoNewProjectChecks", "GoWorkspaceChecks", "GoCoverageChecks", "GoPprofChecks", "GoTraceChecks", "GoOptimizationChecks", "GoGoplsSchemaChecks", "GoLintChecks").map { suite ->
    tasks.register<JavaExec>("cli$suite") {
        dependsOn(tasks.named("classes"))
        classpath = sourceSets.named("main").get().runtimeClasspath
        mainClass.set("io.github.lampatorsherov.openide.tools.go.$suite")
        onlyIf { goFixture.isPresent }
        doFirst { args(goFixture.get()) }
    }
}
tasks.named<JavaExec>("run") {
    goFixture.orNull?.let { environment("GO_EXECUTION_CHECK_GO", it) }
}
tasks.named("check") { dependsOn(tasks.named("run"), cliChecks) }

// Explicit and separate from check. Only consume a dump from the disposable fixture.
tasks.register<JavaExec>("checkGoCore") {
    dependsOn(tasks.named("classes"))
    classpath = sourceSets.named("main").get().runtimeClasspath
    mainClass.set("io.github.lampatorsherov.openide.tools.go.GoCoreChecks")
    val coreArgs = listOf("dlv", "coreBinary", "coreFile").map { providers.gradleProperty(it) }
    doFirst { args(coreArgs.map { it.get() }) }
}
