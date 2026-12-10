package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Files
import java.nio.file.Path

/** Match the selected executable to an installed SDK, not an unrelated environment GOROOT. */
internal fun resolveGoSdkHome(binary: Path, envRoot: Path?, suffix: String): Path? {
    val real = runCatching { binary.toRealPath() }.getOrDefault(binary)
    val candidates = listOfNotNull(real.parent?.parent, binary.parent?.parent, envRoot)
    return candidates.distinct().firstOrNull { root ->
        val goInRoot = root.resolve("bin/go$suffix")
        Files.isDirectory(root.resolve("src")) && Files.isRegularFile(goInRoot) && Files.isExecutable(goInRoot) &&
            runCatching { Files.isSameFile(goInRoot, binary) }.getOrDefault(false)
    }
}
