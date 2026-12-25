package io.github.lampatorsherov.openide.tools.go

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.analysis.problemsView.ProblemsCollector
import com.intellij.analysis.problemsView.ProblemsProvider
import com.intellij.openapi.project.Project

/** Loaded only by the optional Problems View descriptor. Never clear a file's other providers. */
internal class GoLintProblems(override val project: Project) : ProblemsProvider, GoLintProblemSink {
    private inner class Finding(val mark: GoLintMark) : FileProblem {
        override val provider get() = this@GoLintProblems
        override val file get() = mark.file
        override val text get() = mark.label
        override val group get() = GO_LINT
        override val line get() = mark.site.line
        override val column get() = mark.site.column
        override val icon get() = mark.icon
    }

    private val published = mutableMapOf<GoLintMark, Finding>()
    override fun replace(marks: Set<GoLintMark>) {
        val collector = project.getService(ProblemsCollector::class.java) ?: return
        for (mark in published.keys - marks) collector.problemDisappeared(published.remove(mark)!!)
        for (mark in marks) if (mark !in published) {
            val finding = Finding(mark)
            published[mark] = finding
            collector.problemAppeared(finding)
        }
    }

    override fun count(file: com.intellij.openapi.vfs.VirtualFile) =
        project.getService(ProblemsCollector::class.java)?.getFileProblems(file)?.count { it.provider === this } ?: 0

    override fun dispose() {
        if (!project.isDisposed) replace(emptySet())
        published.clear()
    }
}
