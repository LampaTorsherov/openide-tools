import groovy.json.JsonSlurper

plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
}

group = "io.github.lampatorsherov.openide.tools"
version = "0.1.0-dev.2"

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
    intellijPlatform { local(sdk.absolutePath) }
}

kotlin { jvmToolchain(25) }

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
