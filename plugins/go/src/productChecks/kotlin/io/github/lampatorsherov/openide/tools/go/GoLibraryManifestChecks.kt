package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import io.github.lampatorsherov.openide.tools.go.ManifestKind.*

object GoLibraryManifestChecks {
    @JvmStatic fun main(args: Array<String>) {
        fun lex(text: String): List<Pair<ManifestKind, String>> {
            var offset = 0
            val out = mutableListOf<Pair<ManifestKind, String>>()
            while (offset < text.length) {
                val token = GoManifestLex.next(text, offset, text.length)
                check(token.end > offset && token.end <= text.length)
                out += token.kind to text.substring(offset, token.end)
                offset = token.end
            }
            check(out.joinToString("") { it.second } == text)
            return out.filter { it.first != ManifestKind.SPACE }
        }
        fun expect(text: String, vararg kinds: ManifestKind) = check(lex(text).map { it.first } == kinds.toList()) { lex(text).toString() }
        run {
            expect("module v2.com/example\r\n", DIRECTIVE, PATH)
            expect("go 1.27.0\ntoolchain go1.27.1", DIRECTIVE, VERSION, DIRECTIVE, VERSION)
            expect("require (\n x.org/y v1.2.3// indirect\n)", DIRECTIVE, PUNCTUATION, PATH, VERSION, COMMENT, PUNCTUATION)
            expect("replace x.org/y=>\"../some dir\"", DIRECTIVE, PATH, PUNCTUATION, PATH)
            expect("use (`../app`)\n", DIRECTIVE, PUNCTUATION, PATH, PUNCTUATION)
            expect("x.org/y v0.0.0-20260101000000-abcd/go.mod h1:AbCd+/=", PATH, VERSION, CHECKSUM)
            expect("retract [v1.0.0, v2.0.0]", DIRECTIVE, PUNCTUATION, VERSION, PUNCTUATION, VERSION, PUNCTUATION)
            expect("use \"unterminated\n// comment", DIRECTIVE, PATH, COMMENT)
        }
        check(goSemanticKind("number", emptyList()) == GoSemanticKind.NUMBER)
        check(goSemanticKind("type", listOf("defaultLibrary")) == GoSemanticKind.BUILTIN_TYPE)
        check(goSemanticKind("function", listOf("defaultLibrary")) == GoSemanticKind.BUILTIN_FUNCTION)
        check(goSemanticKind("variable", listOf("readonly", "defaultLibrary")) == GoSemanticKind.PREDECLARED_CONSTANT)
        check(goSemanticKind("variable", listOf("readonly")) == GoSemanticKind.CONSTANT)
        check(goSemanticKind("function", listOf("definition")) == GoSemanticKind.FUNCTION_DECLARATION)
        check(goSemanticKind("method", emptyList()) == GoSemanticKind.METHOD)
        check(goSemanticKind("method", listOf("declaration")) == GoSemanticKind.METHOD_DECLARATION)
        check(goSemanticKind("typeParameter", emptyList()) == GoSemanticKind.TYPE_PARAMETER)
        check(goSemanticKind("parameter", emptyList()) == GoSemanticKind.PARAMETER)
        check(goSemanticKind("property", emptyList()) == GoSemanticKind.FIELD)
        check(goSemanticKind("namespace", emptyList()) == GoSemanticKind.PACKAGE)
        check(goSemanticKind("string", emptyList()) == null)
        val temp = Files.createTempDirectory("go-libraries-check-")
        try {
            val cache = Files.createDirectory(temp.resolve("cache"))
            val project = Files.createDirectory(temp.resolve("project"))
            val downloaded = Files.createDirectory(cache.resolve("module@v1.0.0"))
            val replacement = Files.createDirectory(cache.resolve("other@v2.0.0"))
            val local = Files.createDirectory(cache.resolve("local"))
            val sdk = Files.createDirectories(temp.resolve("sdk/src")).parent
            Files.writeString(project.resolve("go.mod"), "module example.org/main\ngo 1.27.0\n")
            fun module(path: String, version: String, dir: java.nio.file.Path, extra: Map<String, Any> = emptyMap()): Map<String, Any> =
                mapOf("Path" to path, "Version" to version, "Dir" to dir.toString()) + extra
            val modules = mutableListOf(
                module("example.org/main", "", project, mapOf("Main" to true)),
                module("example.org/module", "v1.0.0", downloaded),
                module("example.org/module", "v1.0.0", downloaded),
                module("example.org/missing", "v1.0.0", cache.resolve("missing")),
                module("example.org/outside", "v1.0.0", project),
                module("example.org/local", "v1.0.0", local, mapOf("Replace" to module("../local", "", local))),
                module("example.org/old", "v1.0.0", replacement, mapOf("Replace" to module("example.org/other", "v2.0.0", replacement)))
            )
            val link = cache.resolve("link")
            if (runCatching { Files.createSymbolicLink(link, project) }.isSuccess)
                modules += module("example.org/link", "v1.0.0", link)
            val gson = com.google.gson.Gson()
            fun resolve(failEnv: Boolean = false, failGraph: Boolean = false): GoProjectSnapshot =
                GoWorkspaceResolver(GoQueryRunner { _, args ->
                    when (goQueryOperation(args)) {
                        GoQueryOperation.ENV -> if (failEnv) throw GoQueryFailure("env failed") else gson.toJson(mapOf(
                            "GOMOD" to project.resolve("go.mod").toString(), "GOWORK" to "off", "GOROOT" to sdk.toString(),
                            "GOVERSION" to "go1.27.0", "GOTOOLCHAIN" to "local", "GOMODCACHE" to cache.toString()))
                        GoQueryOperation.PACKAGE_LIST -> if (failGraph) throw GoQueryFailure("packages failed") else ""
                        GoQueryOperation.MODULE_LIST -> if (failGraph) throw GoQueryFailure("modules failed") else modules.joinToString("\n") { gson.toJson(it) }
                        else -> error("unexpected query: $args")
                    }
                }, emptyList()) {}.resolve(setOf(project.toRealPath()))
            val snapshot = resolve()
            check(snapshot.status == GoResolutionStatus.RESOLVED)
            val bindings = goProjectionBindings(snapshot, null)
            val selected = bindings.filter { it.source == GoSourceKind.CACHE }.map { it.root }
            check(selected.size == 2 && selected.map { it.directory }.toSet() == setOf(downloaded.toRealPath(), replacement.toRealPath()))
            check(selected.any { it.label == "example.org/old@v1.0.0 => example.org/other@v2.0.0" })
            check(bindings.single { it.source == GoSourceKind.LOCAL }.root.directory == local.toRealPath())
            val failed = resolve(failGraph = true)
            check(failed.status == GoResolutionStatus.FAILED && failed.contexts.values.single().toolchain?.root == sdk.toRealPath())
            check(goProjectionBindings(failed, null).single().root.directory == sdk.toRealPath().resolve("src"))
            val noEnv = resolve(failEnv = true)
            check(noEnv.status == GoResolutionStatus.FAILED && noEnv.contexts.values.single().toolchain == null)
            check(goProjectionBindings(noEnv, null).isEmpty())
        } finally { temp.toFile().deleteRecursively() }
        println("Go library, manifest and semantic checks PASS")
    }
}
