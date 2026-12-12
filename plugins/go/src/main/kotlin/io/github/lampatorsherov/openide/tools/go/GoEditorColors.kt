package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import java.awt.Font

/** Normalize lexical font defaults once per Go editor, before semantic overlays.
 * Do not edit the global color scheme or create per-keystroke markup. */
internal object GoEditorColors {
    fun install(editor: Editor) {
        val ex = editor as? EditorEx ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        if (file.extension != "go") return
        GoResearchAttributes.capture(editor, "before_install")
        val base = EditorColorsManager.getInstance().globalScheme
        val keys = linkedSetOf(DefaultLanguageHighlighterColors.NUMBER, DefaultLanguageHighlighterColors.CONSTANT)
        // A file type can have no registered syntax highlighter. Still normalize
        // the default language keys in that case; lexical probing is optional.
        SyntaxHighlighterFactory.getSyntaxHighlighter(file.fileType, editor.project, file)?.let { highlighter ->
            val sample = "package p\nvar n = 123\nvar a = true\nvar b = false\n"
            val literals = setOf("123", "true", "false")
            val lexer = highlighter.highlightingLexer
            lexer.start(sample)
            while (true) {
                val token = lexer.tokenType ?: break
                if (sample.substring(lexer.tokenStart, lexer.tokenEnd) in literals) {
                    keys.addAll(highlighter.getTokenHighlights(token).filter { it.externalName != "TEXT" && it.externalName != "DEFAULT_IDENTIFIER" })
                }
                lexer.advance()
            }
        }
        val copy = base.clone() as? EditorColorsScheme ?: return
        if (copy === base) return
        for (key: TextAttributesKey in keys) {
            val attributes = base.getAttributes(key) ?: continue
            if (attributes.fontType and Font.ITALIC == 0) continue
            val normal = attributes.clone()
            normal.fontType = attributes.fontType and Font.ITALIC.inv()
            copy.setAttributes(key, normal)
        }
        ex.setColorsScheme(ex.createBoundColorSchemeDelegate(copy))
        GoResearchAttributes.capture(editor, "after_install")
    }
}
