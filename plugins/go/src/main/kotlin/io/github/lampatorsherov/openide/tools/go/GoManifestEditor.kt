package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.projectView.ProjectViewNestingRulesProvider
import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.ASTNode
import com.intellij.lang.Language
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerBase
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.LanguageFileType
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet

object GoManifestLanguage : Language("OpenIDEGoManifest")
object GoManifestFileType : LanguageFileType(GoManifestLanguage) {
    override fun getName() = "OpenIDE Go Manifest"
    override fun getDisplayName() = "Go Manifest"
    override fun getDescription() = "Go module, workspace and checksum files"
    override fun getDefaultExtension() = ""
    override fun getIcon() = GoIcons.MODULE
}

private object ManifestTypes {
    val tokens = ManifestKind.entries.associateWith { kind ->
        if (kind == ManifestKind.SPACE) TokenType.WHITE_SPACE else IElementType(kind.name, GoManifestLanguage)
    }
    val file = IFileElementType(GoManifestLanguage)
}

private class GoManifestLexer : LexerBase() {
    private var buffer: CharSequence = ""
    private var end = 0
    private var start = 0
    private var current: ManifestToken? = null
    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer; start = startOffset; end = endOffset; scan()
    }
    private fun scan() { current = if (start < end) GoManifestLex.next(buffer, start, end) else null }
    override fun getState() = 0
    override fun getTokenType(): IElementType? = current?.let { ManifestTypes.tokens.getValue(it.kind) }
    override fun getTokenStart() = start
    override fun getTokenEnd() = current?.end ?: end
    override fun advance() { start = tokenEnd; scan() }
    override fun getBufferSequence() = buffer
    override fun getBufferEnd() = end
}

/** A flat PSI file, not a second Go parser or semantic engine. */
class GoManifestParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = GoManifestLexer()
    override fun createParser(project: Project?) = PsiParser { root, builder ->
        val mark = builder.mark()
        while (!builder.eof()) builder.advanceLexer()
        mark.done(root)
        builder.treeBuilt
    }
    override fun getFileNodeType() = ManifestTypes.file
    override fun getCommentTokens() = TokenSet.create(ManifestTypes.tokens.getValue(ManifestKind.COMMENT))
    override fun getStringLiteralElements() = TokenSet.EMPTY
    override fun createElement(node: ASTNode): PsiElement = ASTWrapperPsiElement(node)
    override fun createFile(viewProvider: FileViewProvider): PsiFile = object : PsiFileBase(viewProvider, GoManifestLanguage) {
        override fun getFileType() = GoManifestFileType
    }
}

internal class GoManifestHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = GoManifestLexer()
    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
        ManifestTypes.tokens[ManifestKind.DIRECTIVE] -> arrayOf(GoColors.MANIFEST_DIRECTIVE)
        ManifestTypes.tokens[ManifestKind.PATH] -> arrayOf(GoColors.MANIFEST_PATH)
        ManifestTypes.tokens[ManifestKind.VERSION] -> arrayOf(GoColors.MANIFEST_VERSION)
        ManifestTypes.tokens[ManifestKind.CHECKSUM] -> arrayOf(GoColors.MANIFEST_CHECKSUM)
        ManifestTypes.tokens[ManifestKind.COMMENT] -> arrayOf(GoColors.MANIFEST_COMMENT)
        ManifestTypes.tokens[ManifestKind.PUNCTUATION] -> arrayOf(GoColors.MANIFEST_PUNCTUATION)
        else -> emptyArray()
    }
}
class GoManifestHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter = GoManifestHighlighter()
}

class GoManifestNesting : ProjectViewNestingRulesProvider {
    override fun addFileNestingRules(consumer: ProjectViewNestingRulesProvider.Consumer) {
        consumer.addNestingRule("go.mod", "go.sum")
        consumer.addNestingRule("go.work", "go.work.sum")
    }
}
