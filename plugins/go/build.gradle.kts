import groovy.json.JsonSlurper

plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
}

group = "io.github.lampatorsherov.openide.tools"
version = "0.2.0-dev.2"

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
    }
}

kotlin { jvmToolchain(25) }

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263.7307.200.5"
            untilBuild = "263.*"
        }
    }
}

val goProductChecks by tasks.registering(JavaExec::class) {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.lampatorsherov.openide.tools.go.GoProductChecks")
}
tasks.check { dependsOn(goProductChecks) }
