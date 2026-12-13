package io.github.lampatorsherov.openide.tools.go

import com.intellij.lang.Language
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.project.Project
import com.intellij.psi.codeStyle.joinLines.JoinedLinesSpacingCalculator
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider

/** TextMate uses one Language for all bundles. Intercept only Go's incompatible
 * indentation rule; preserve the next native provider for every other bundle.
 * No modification of installed TextMate preferences or formatting PSI. */
class GoTextMateIndentProvider : LineIndentProvider, JoinedLinesSpacingCalculator {
    override fun isSuitableFor(language: Language?) =
        language?.javaClass?.name == "org.jetbrains.plugins.textmate.TextMateLanguage"

    private fun next(language: Language?): LineIndentProvider? =
        ExtensionPointName.create<LineIndentProvider>("com.intellij.lineIndentProvider").extensionList
            .firstOrNull { it !== this && it.isSuitableFor(language) }

    private fun goFile(editor: Editor) = editor.virtualFile?.let {
        it.extension == "go" && it.fileType.javaClass.name == "org.jetbrains.plugins.textmate.TextMateFileType"
    } == true

    override fun getLineIndent(project: Project, editor: Editor, language: Language?, offset: Int): String? {
        if (!goFile(editor)) return next(language)?.getLineIndent(project, editor, language, offset)
        val doc = editor.document
        if (offset !in 0..doc.textLength) return LineIndentProvider.DO_NOT_ADJUST
        val line = doc.getLineNumber(offset)
        if (line == 0) return LineIndentProvider.DO_NOT_ADJUST
        return GoIndent.nativeLineIndent(doc.charsSequence, doc.getLineStartOffset(line - 1), doc.getLineEndOffset(line - 1),
            doc.getLineStartOffset(line), offset, doc.getLineEndOffset(line), goDocumentIndent(doc)) ?: LineIndentProvider.DO_NOT_ADJUST
    }

    override fun getJoinedLinesSpacing(project: Project, editor: Editor, language: Language?, offset: Int): Int =
        if (goFile(editor)) -1 else (next(language) as? JoinedLinesSpacingCalculator)?.getJoinedLinesSpacing(project, editor, language, offset) ?: -1
}
