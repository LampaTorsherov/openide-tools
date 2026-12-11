package io.github.lampatorsherov.openide.tools.go

object GoNewProjectChecks {
    @JvmStatic fun main(args: Array<String>) {
        check(goNewModulePath("", "dbg") == "dbg")
        check(goNewModulePath(" example.org/my-app ", "dbg") == "example.org/my-app")
        for (invalid in listOf("", "a b", "a\ngo 1.99", "../a", "a//b", "/a", "a/", "a\\b", "a@v1", "a/..")) {
            check(goNewModulePath(invalid, "") == null)
        }
        check(goNewModuleManifest("dbg", "go1.27.5") == "module dbg\n\ngo 1.27.5\n")
        check(goNewModuleManifest("dbg", "go1.20.14") == "module dbg\n\ngo 1.20\n")
        check(goNewModuleManifest("dbg", "go1.27rc1") == "module dbg\n\ngo 1.27\n")
        check(goNewModuleManifest("dbg", "go1.10") == null)
        check(goNewModuleManifest("x\ny", "go1.27.5") == null)
        check(goNewModuleManifest("dbg", "unknown") == null)
        check(GO_PROJECT_SAMPLE.startsWith("package main\n") && "func main()" in GO_PROJECT_SAMPLE)
        println("Go new project policy checks PASS")
    }
}
