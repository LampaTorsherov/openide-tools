package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path

/** Explicit operations only; never inject shell text or infer a module from its name. */
internal enum class GoModuleOperation(val title: String, val workspace: Boolean, val arguments: List<String>) {
    DOWNLOAD("Download Go Dependencies", false, listOf("mod", "download")),
    TIDY("Tidy Go Module", false, listOf("mod", "tidy")),
    VERIFY("Verify Go Dependencies", false, listOf("mod", "verify")),
    VENDOR("Vendor Go Module", false, listOf("mod", "vendor")),
    WORK_SYNC("Sync Go Workspace", true, listOf("work", "sync")),
    WORK_VENDOR("Vendor Go Workspace", true, listOf("work", "vendor")),
    GRAPH("Show Go Module Graph", false, listOf("mod", "graph")),
    WORK_GRAPH("Show Go Workspace Graph", true, listOf("mod", "graph"));
    val manifestName get() = if (workspace) "go.work" else "go.mod"
}

internal fun goModuleManifestTarget(path: Path, workspace: Boolean): Boolean = path.isAbsolute &&
    path.fileName?.toString() == (if (workspace) "go.work" else "go.mod")

internal fun goModuleVersionOperand(module: String, version: String): String? =
    if (module.startsWith('-') || goNewModulePath(module, "") != module ||
        !version.matches(Regex("v[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?(?:\\+[A-Za-z0-9.-]+)?"))) null
    else "$module@$version"

/** An alternate modfile is not the selected manifest, and vendor mode is not
 * an invitation to bypass the configured Go environment to query versions. */
internal fun goModuleActionFlagsAllowed(flags: List<String>, versions: Boolean): Boolean =
    flags.none { goFlagName(it) == "modfile" } && (!versions || flags.none { it in setOf("-mod=vendor", "--mod=vendor") } &&
        flags.zipWithNext().none { (k, v) -> goFlagName(k) == "mod" && v == "vendor" })
