import groovy.json.JsonSlurper

plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
}

group = "io.github.lampatorsherov.openide.tools"
version = "0.2.0-dev.36.2.4"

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

dependencies {
    intellijPlatform {
        local(sdk.absolutePath)
        bundledPlugin("com.intellij.platform.testRunner")
        bundledPlugin("org.jetbrains.plugins.textmate")
    }
}

kotlin { jvmToolchain(25) }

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
        files(sdk.resolve("lib/intellij.libraries.gson.jar")))
}

val goProductChecks = tasks.register<JavaExec>("goProductChecks") {
    dependsOn(productChecks.compileTaskProvider)
    classpath = files(productChecks.output.allOutputs,
        sourceSets.main.get().output, productChecks.runtimeDependencyFiles)
    mainClass.set("io.github.lampatorsherov.openide.tools.go.GoProductChecks")
}
tasks.check { dependsOn(goProductChecks) }
