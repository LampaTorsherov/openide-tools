package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement

/** Native Run from Context/RunClass. The TextMate PSI is not used as a Go
 * parser: only the current editor and an already verified LSP marker qualify. */
internal abstract class GoRunConfigurationProducer(private val tests: Boolean) :
    LazyRunConfigurationProducer<GoExecutionConfiguration>(), DumbAware {
    override fun getConfigurationFactory(): ConfigurationFactory =
        (if (tests) ConfigurationTypeUtil.findConfigurationType(GoTestType::class.java)
        else ConfigurationTypeUtil.findConfigurationType(GoBuildType::class.java)).configurationFactories.first()

    private fun selection(context: ConfigurationContext): GoRunSelection? {
        if (context.containsMultipleSelection()) return null
        val editor = CommonDataKeys.EDITOR.getData(context.dataContext) ?: return null
        val location = context.psiLocation ?: return null
        val file = location.containingFile?.virtualFile ?: return null
        if (editor.project !== context.project || editor.isDisposed || !location.isValid ||
            FileDocumentManager.getInstance().getFile(editor.document) != file) return null
        return GoEditorDecorations.runSelection(editor, editor.caretModel.offset)?.takeIf { it.tests == tests }
    }

    override fun setupConfigurationFromContext(configuration: GoExecutionConfiguration, context: ConfigurationContext,
                                               sourceElement: Ref<PsiElement>): Boolean {
        val selection = selection(context) ?: return false
        configuration.name = selection.name
        return selection.configure(configuration)
    }

    override fun isConfigurationFromContext(configuration: GoExecutionConfiguration, context: ConfigurationContext): Boolean =
        selection(context)?.matches(configuration) == true
}

internal class GoBuildContextProducer : GoRunConfigurationProducer(false)
internal class GoTestContextProducer : GoRunConfigurationProducer(true)
