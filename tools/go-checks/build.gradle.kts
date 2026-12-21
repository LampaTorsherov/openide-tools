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
    val pure = listOf("GoAutoImportPolicy", "GoChoiceFields", "GoConsolePosition", "GoContextRunPolicy", "GoDecorationAnchor", "GoDependencyRoots", "GoDiagnostics",
        "GoDelve", "GoDap", "GoDapBreakpoints", "GoExecutionPlan", "GoHostEnvironment", "GoHoverSpan", "GoIndent", "GoInlayResponse",
        "GoLibrarySyncState", "GoLifecycleState", "GoLocalBootstrap", "GoManifestLex", "GoModuleActionPolicy", "GoModuleGraph", "GoNavigationLogic", "GoNewFilePolicy",
        "GoNewProjectPolicy", "GoRunUiPolicy", "GoPackagePresentation", "GoObservationPolicy", "GoSettingsPolicy", "GoPresentation", "GoProjectConfiguration", "GoSdkHome", "GoStagedOwnership", "GoSemanticKind",
        "GoTargetPolicy", "GoVisionBatch", "GoWorkspaceModel", "GoTestEvents", "GoTestSelection")
    kotlin.include(pure.map { "**/$it.kt" } + "**/*Checks.kt")
}
sourceSets.named("main") { resources.srcDir(goPlugin.dir("src/main/resources")) }
application { mainClass.set("io.github.lampatorsherov.openide.tools.go.GoProductChecks") }
val goFixture = providers.environmentVariable("GO_CHECK_EXECUTABLE")
val cliChecks = listOf("GoFoundationChecks", "GoNewProjectChecks", "GoWorkspaceChecks").map { suite ->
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
