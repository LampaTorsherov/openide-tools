package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** One fresh directory per shard, inside the caller's private staging area.
 * The existing execution engine owns process lifetime, output, environment and cleanup. */
internal class GoCoverageCollection(parent: Path, mode: GoCoverageMode) {
    private val stage = Files.createTempDirectory(parent.toAbsolutePath(), "coverage-")
    private val modeFlag = "-covermode=${mode.name.lowercase()}"
    val profile: Path = stage.resolve("coverage.out")
    val testFlags = listOf("-coverprofile=$profile", modeFlag)
    val buildFlags = listOf("-cover", modeFlag)

    fun applicationEnvironment(): Map<String, String> =
        mapOf("GOCOVERDIR" to Files.createDirectory(stage.resolve("raw")).toString())

    fun textFormat(packages: List<String> = emptyList()): List<String> {
        return goCoverageTextFormat(stage.resolve("raw"), profile) +
            if (packages.isEmpty()) emptyList() else listOf("-pkg=${packages.joinToString(",")}")
    }
}

internal fun goCoverageTextFormat(raw: Path, profile: Path): List<String> {
    require(raw.parent != null && ',' !in raw.toString()) { "Choose a Go coverage directory below root without commas" }
    require(Files.isDirectory(raw, NOFOLLOW_LINKS) && Files.notExists(profile, NOFOLLOW_LINKS))
    return listOf("tool", "covdata", "textfmt", "-i=$raw", "-o=$profile")
}
