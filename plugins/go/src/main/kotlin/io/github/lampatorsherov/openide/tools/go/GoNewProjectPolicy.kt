package io.github.lampatorsherov.openide.tools.go

/** Conservative wizard input validation, not a package resolver. */
internal fun goNewModulePath(input: String, projectName: String): String? {
    val path = input.trim().ifEmpty { projectName.trim() }
    return path.takeIf { it.isNotEmpty() && it.split('/').all { part ->
        part.matches(Regex("[A-Za-z0-9_~.-]+")) && !part.startsWith('.') && !part.endsWith('.')
    } }
}

internal fun goNewModuleManifest(path: String, sdkVersion: String): String? {
    if (goNewModulePath(path, "") != path) return null
    val version = Regex("""^go(1)\.(\d+)(?:\.(\d+))?((?:rc|beta)\d+)?$""").matchEntire(sdkVersion.trim()) ?: return null
    val minor = version.groupValues[2].toIntOrNull()?.takeIf { it >= 11 } ?: return null
    val patch = version.groupValues[3]
    val suffix = version.groupValues[4]
    val directive = "1.$minor" + if (minor >= 21 && patch.isNotEmpty() && suffix.isEmpty()) ".$patch" else ""
    return "module $path\n\ngo $directive\n"
}

internal const val GO_PROJECT_SAMPLE = "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tfmt.Println(\"Hello, Go!\")\n}\n"
