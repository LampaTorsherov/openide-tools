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
 * Override the column-zero policy for Go source and module/workspace manifests only. */
public final class GoCommentProvider implements MultipleLangCommentProvider {
    private static IndentedCommenter commenter(boolean block) {
        return new IndentedCommenter() {
            @Override public Boolean forceIndentedLineComment() { return Boolean.TRUE; }
            @Override public String getLineCommentPrefix() { return "//"; }
            @Override public String getBlockCommentPrefix() { return block ? "/*" : null; }
            @Override public String getBlockCommentSuffix() { return block ? "*/" : null; }
            @Override public String getCommentedBlockCommentPrefix() { return null; }
            @Override public String getCommentedBlockCommentSuffix() { return null; }
        };
    }
    private static final IndentedCommenter COMMENTER = commenter(true);
    private static final IndentedCommenter MANIFEST = commenter(false);
    private static boolean manifest(VirtualFile file) {
        return file != null && ("go.mod".equals(file.getName()) || "go.work".equals(file.getName()));
    }
    @Override public boolean canProcess(PsiFile file, FileViewProvider viewProvider) {
        VirtualFile virtualFile = file.getVirtualFile();
        return virtualFile != null && (GoEditingKt.isGoEditingSource(virtualFile) ||
            (manifest(virtualFile) && virtualFile.getFileType() == GoManifestFileType.INSTANCE));
    }
    @Override public Commenter getLineCommenter(PsiFile file, Editor editor, Language start, Language end) {
        return canProcess(file, file.getViewProvider()) ? (manifest(file.getVirtualFile()) ? MANIFEST : COMMENTER) : null;
    }
}
