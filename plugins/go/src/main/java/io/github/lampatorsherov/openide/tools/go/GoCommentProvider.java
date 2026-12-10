package io.github.lampatorsherov.openide.tools.go;

import com.intellij.codeInsight.generation.IndentedCommenter;
import com.intellij.lang.Commenter;
import com.intellij.lang.Language;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiFile;
import com.intellij.psi.templateLanguages.MultipleLangCommentProvider;

/** Retain the native comment/uncomment action and its undo/selection semantics.
 * Override the column-zero policy only for Go, not for all TextMate files. */
public final class GoCommentProvider implements MultipleLangCommentProvider {
    private static final IndentedCommenter COMMENTER = new IndentedCommenter() {
        @Override public Boolean forceIndentedLineComment() { return Boolean.TRUE; }
        @Override public String getLineCommentPrefix() { return "//"; }
        @Override public String getBlockCommentPrefix() { return "/*"; }
        @Override public String getBlockCommentSuffix() { return "*/"; }
        @Override public String getCommentedBlockCommentPrefix() { return null; }
        @Override public String getCommentedBlockCommentSuffix() { return null; }
    };
    @Override public boolean canProcess(PsiFile file, FileViewProvider viewProvider) {
        VirtualFile virtualFile = file.getVirtualFile();
        return virtualFile != null && "go".equals(virtualFile.getExtension());
    }
    @Override public Commenter getLineCommenter(PsiFile file, Editor editor, Language start, Language end) {
        return canProcess(file, file.getViewProvider()) ? COMMENTER : null;
    }
}
