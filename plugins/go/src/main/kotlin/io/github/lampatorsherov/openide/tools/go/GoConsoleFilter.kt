package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import java.nio.file.Path

/** Native hyperlink, not an output rewrite or custom console. Resolve only
 * actual local VFS files; do not refresh VFS or perform a recursive search. */
internal class GoConsoleFilter(private val project: Project, private val relativeRoot: () -> Path?) : Filter {
    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        if (project.isDisposed) return null
        val position = goConsolePosition(line) ?: return null
        val path = goConsolePath(position, relativeRoot()) ?: return null
        val file = LocalFileSystem.getInstance().findFileByNioFile(path)?.takeIf { it.isValid && !it.isDirectory && it.isInLocalFileSystem } ?: return null
        val start = entireLength - line.length
        if (start < 0) return null
        // Avoid loading a document from disk during a console filter callback.
        // If source is not cached, the line remains useful without a guessed column.
        val column = ReadAction.computeBlocking<Int, RuntimeException> {
            val document = FileDocumentManager.getInstance().getCachedDocument(file)
            if (document == null || position.line >= document.lineCount) 0 else {
                val source = document.charsSequence.subSequence(document.getLineStartOffset(position.line), document.getLineEndOffset(position.line))
                goConsoleUtf16Column(source, position.column) ?: 0
            }
        }
        return Filter.Result(start + position.start, start + position.end,
            OpenFileHyperlinkInfo(project, file, position.line, column))
    }
}
