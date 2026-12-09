pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}
rootProject.name = "openide-tools"
include(":go-tools", ":remote-tools")
project(":go-tools").projectDir = file("plugins/go")
project(":remote-tools").projectDir = file("plugins/remote")
