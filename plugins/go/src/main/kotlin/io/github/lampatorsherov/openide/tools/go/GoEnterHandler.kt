package io.github.lampatorsherov.openide.tools.go

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegateAdapter
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiFile

/** Only leading indentation, no grammar/type inference or formatting of existing code. */
class GoEnterHandler : EnterHandlerDelegateAdapter() {
    override fun postProcessEnter(file: PsiFile, editor: Editor, dataContext: DataContext): EnterHandlerDelegate.Result {
        if (file.virtualFile?.let(::isGoTextMateSource) != true || editor.caretModel.caretCount != 1) return EnterHandlerDelegate.Result.Continue
        val doc = editor.document
        val caret = editor.caretModel.offset
        val line = doc.getLineNumber(caret)
        if (line == 0) return EnterHandlerDelegate.Result.Continue
        val start = doc.getLineStartOffset(line)
        if (doc.getLineEndOffset(line - 1) - doc.getLineStartOffset(line - 1) > 65536 ||
            doc.getLineEndOffset(line) - start > 65536) return EnterHandlerDelegate.Result.Continue
        val current = doc.charsSequence.subSequence(start, caret).toString()
        if (current.any { it != ' ' && it != '\t' }) return EnterHandlerDelegate.Result.Continue
        val prev = doc.charsSequence.subSequence(doc.getLineStartOffset(line - 1), doc.getLineEndOffset(line - 1)).toString()
        val suffix = doc.charsSequence.subSequence(caret, doc.getLineEndOffset(line)).toString()
        // Do not insert indentation inside a multiline raw string or comment.
        val state = goDocumentIndent(doc).stateAt(doc.charsSequence, doc.getLineEndOffset(line - 1))
        if (state == null) goWarmDocumentIndent(doc)
        if (GoIndent.isProtected(state)) return EnterHandlerDelegate.Result.Continue
        GoIndent.splitBlock(prev, suffix, state)?.let { (body, closing) ->
            val whitespace = suffix.takeWhile { it == ' ' || it == '\t' }.length
            doc.replaceString(start, caret + whitespace, body + "\n" + closing)
            editor.caretModel.moveToOffset(start + body.length)
            return EnterHandlerDelegate.Result.Continue
        }
        val indent = GoIndent.afterEnter(prev, suffix, state)
        if (current != indent) {
            doc.replaceString(start, caret, indent)
            editor.caretModel.moveToOffset(start + indent.length)
        }
        return EnterHandlerDelegate.Result.Continue
    }
}
