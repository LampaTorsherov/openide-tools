import groovy.json.JsonSlurper
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
}

group = "io.github.lampatorsherov.openide.tools"
version = "0.2.0-dev.108"

val sdkHome = providers.gradleProperty("openideHome")
    .orElse(providers.environmentVariable("OPENIDE_HOME"))
    .orNull ?: error("OPENIDE_HOME must point to OpenIDE 263.7307.200.5")
val sdk = file(sdkHome)
val info = JsonSlurper().parse(sdk.resolve("product-info.json")) as Map<*, *>
require(info["productCode"] == "IC" && info["buildNumber"] == "263.7307.200.5") {
    "Wrong OpenIDE SDK: ${info["productCode"]}-${info["buildNumber"]}"
}

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

// Optional native fixtures. Keep the existing host/product checks independent
// of published JetBrains test artifacts (the pinned OpenIDE SDK is a local fork).
val nativeChecks = providers.gradleProperty("goNativeChecks").map(String::toBoolean).orElse(false).get()
dependencies {
    compileOnly(files(sdk.resolve("plugins/platform-problemView-plugin/lib/modules/intellij.platform.problemView.shared.jar")))
    implementation("com.github.vlsi.mxgraph:jgraphx:4.2.2")
    intellijPlatform {
        local(sdk.absolutePath)
        bundledModule("intellij.platform.debugger")
        bundledModule("intellij.platform.coverage")
        bundledModule("intellij.platform.coverage.agent")
        bundledPlugin("com.intellij.platform.testRunner")
        bundledPlugin("org.jetbrains.plugins.textmate")
        if (nativeChecks) testFramework(TestFrameworkType.Platform)
    }
    if (nativeChecks) testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(25)
    if (nativeChecks) sourceSets.named("test") { kotlin.srcDir("src/nativeChecks/kotlin") }
}

tasks.processResources {
    from(rootProject.file("LICENSE.md")) { into("META-INF") }
}

intellijPlatform {
    pluginVerification { ides { local(sdk) } }
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263.7307.200.5"
            untilBuild = "263.*"
        }
    }
}

// These executable checks are not JUnit tests. Keep them out of src/test so
// Gradle's Test task retains its normal fail-on-no-discovered-tests behavior.
val productChecks = kotlin.target.compilations.create("productChecks") {
    associateWith(kotlin.target.compilations.getByName("main"))
}

dependencies {
    // The dedicated compilation and its launcher both need these libraries.
    // Keep them scoped to productChecks, not the plugin distribution.
    add(productChecks.defaultSourceSet.implementationConfigurationName, kotlin("stdlib"))
    add(productChecks.defaultSourceSet.implementationConfigurationName,
        files(sdk.resolve("lib/intellij.libraries.gson.jar"), sdk.resolve("lib/intellij.platform.coverage.agent.jar")))
}

val goProductChecks = tasks.register<JavaExec>("goProductChecks") {
    dependsOn(productChecks.compileTaskProvider)
    classpath = files(productChecks.output.allOutputs,
        sourceSets.main.get().output, productChecks.runtimeDependencyFiles)
    mainClass.set("io.github.lampatorsherov.openide.tools.go.GoProductChecks")
}
val goCoverageProjectionTest = tasks.register<JavaExec>("goCoverageProjectionTest") {
    dependsOn(productChecks.compileTaskProvider)
    classpath = files(productChecks.output.allOutputs,
        sourceSets.main.get().output, productChecks.runtimeDependencyFiles)
    mainClass.set("io.github.lampatorsherov.openide.tools.go.GoCoverageProjectionTest")
}
// Keep the resolved compile dependency outside the plugin staging directory.
// Build compares it with the packaged library, even if class names still match.
val goGraphReference = tasks.register<Sync>("goGraphReference") {
    from(sourceSets.main.get().compileClasspath) { include("jgraphx-4.2.2.jar") }
    into(layout.buildDirectory.dir("packaging-reference"))
}
tasks.check { dependsOn(goProductChecks, goCoverageProjectionTest, goGraphReference) }

// A separate, opt-in IDE-side test plugin. The production plugin ZIP is untouched.
// Friend paths let the harness assert actual Go services without adding test APIs
// or a network server to the product. The companion declares a plugin dependency.
if (providers.gradleProperty("goAcceptanceChecks").map(String::toBoolean).orElse(false).get()) {
    val acceptanceChecks = kotlin.target.compilations.create("acceptanceChecks") {
        associateWith(kotlin.target.compilations.getByName("main"))
    }
    dependencies {
        add(acceptanceChecks.defaultSourceSet.implementationConfigurationName, kotlin("stdlib"))
        add(acceptanceChecks.defaultSourceSet.implementationConfigurationName,
            files(sourceSets.main.get().compileClasspath))
        add(acceptanceChecks.defaultSourceSet.implementationConfigurationName,
            files(sdk.resolve("lib/intellij.libraries.gson.jar")))
    }
    tasks.register<JavaExec>("goAcceptanceGeometryChecks") {
        dependsOn(acceptanceChecks.compileTaskProvider)
        classpath = files(acceptanceChecks.output.allOutputs,
            sourceSets.main.get().output, acceptanceChecks.runtimeDependencyFiles)
        mainClass.set("io.github.lampatorsherov.openide.tools.go.GoAcceptanceGeometryChecks")
    }
    val acceptanceJar = tasks.register<Jar>("goAcceptanceJar") {
        dependsOn(acceptanceChecks.compileTaskProvider)
        archiveFileName.set("go-acceptance.jar")
        from(acceptanceChecks.output.classesDirs)
        from("src/acceptanceChecks/resources")
    }
    tasks.register<Zip>("goAcceptancePlugin") {
        dependsOn(acceptanceJar)
        archiveFileName.set("go-acceptance.zip")
        destinationDirectory.set(layout.buildDirectory.dir("acceptance"))
        into("go-acceptance/lib") { from(acceptanceJar.flatMap { it.archiveFile }) }
    }
}
