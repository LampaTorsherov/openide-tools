package io.github.lampatorsherov.openide.tools.go

import com.intellij.rt.coverage.data.LineCoverage
import java.nio.file.Path

/** SDK data classes only. No project, platform startup, UI or instrumentation agent. */
object GoCoverageProjectionTest {
    @JvmStatic fun main(args: Array<String>) {
        val path = Path.of("go project", "main.go").toAbsolutePath()
        val source = GoCoverageSource(path, "example.test", path.parent, null)
        val profile = GoCoverageProfile.parse("mode: set\nx:1.1,1.3 2 1\nx:1.3,1.5 1 0\nx:2.1,3.1 1 1\nx:4.1,4.2 1 0\n")
        val blocks = profile.files.getValue("x")
        val bytes = "abcd\r\nxyz\r\n\r\nz".toByteArray()
        val offsets = goCoverageOffsets(bytes, blocks.keys.flatMap { listOf(it.start, it.end) })
        val file = GoCoverageFile(source, blocks, goCoverageFingerprint(bytes), GoCoverageRevision.VERIFIED, offsets)
        val view = GoCoverageFileView(file, profile.mode, emptyList())
        val projection = GoCoverageProjection(GoCoveragePresentation(mapOf(path to view)))
        val markers = projection.markers.getValue(path)
        val data = projection.data.getClassData(path.toString())
        check(markers.keys.toList() == listOf(0, 1, 3) && data.getLineData(3) == null)
        for ((line, status) in mapOf(1 to LineCoverage.PARTIAL, 2 to LineCoverage.FULL, 4 to LineCoverage.NONE)) {
            val item = data.getLineData(line)
            check(item === markers.getValue(line - 1) && item.lineNumber == line && item.status == status.toInt())
        }
        check(view.stats == GoCoverageStats(3, 5))
        println("Go coverage SDK ProjectData and gutter line mapping PASS")
    }
}
