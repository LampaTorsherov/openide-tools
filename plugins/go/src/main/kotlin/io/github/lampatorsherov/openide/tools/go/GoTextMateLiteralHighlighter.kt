package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.tree.IElementType
import org.jetbrains.plugins.textmate.language.syntax.highlighting.TextMateSyntaxHighlighterFactory
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType

/** Preserve the native TextMate lexer, incremental storage and all other scope
 * styling. A Go literal uses the same configurable key as semantic tokens;
 * it must not also merge the generic italic DEFAULT_CONSTANT fallback. */
class GoTextMateLiteralHighlighter : SyntaxHighlighterFactory() {
    private val native = TextMateSyntaxHighlighterFactory()
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter {
        val delegate = native.getSyntaxHighlighter(project, virtualFile)
        if (virtualFile == null || !isGoTextMateSource(virtualFile)) return delegate
        return object : SyntaxHighlighter by delegate {
            override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> {
                val scope = (tokenType as? TextMateElementType)?.scope ?: return delegate.getTokenHighlights(tokenType)
                val scopes = generateSequence(scope) { it.parent }.mapNotNull { it.scopeName?.toString() }.toList()
                val kind = goLexicalLiteralKind(scopes) ?: return delegate.getTokenHighlights(tokenType)
                return arrayOf(GoColors.semantic.getValue(kind))
            }
        }
    }
}
