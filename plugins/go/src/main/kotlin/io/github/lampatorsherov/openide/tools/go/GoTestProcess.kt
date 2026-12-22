package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.util.Key

/** No wrapper binaries or shell pipelines. Translate JSON on stdout; preserve stderr. */
internal class GoTestProcess(command: GeneralCommandLine, benchmarkMode: Boolean = false, userStopped: () -> Boolean = { false },
    observed: (GoTestIdentity, String) -> Unit = { _, _ -> }, streamPrefix: String = "", filePackage: String? = null) : OSProcessHandler(command) {
    private val events = GoTestEvents({ super.notifyTextAvailable(it, ProcessOutputTypes.STDOUT) }, benchmarkMode, userStopped, observed, streamPrefix, filePackage)
    fun finishEvents(reason: GoTestTerminalReason) = events.finish(reason)
    override fun notifyTextAvailable(text: String, outputType: Key<*>) {
        if (outputType == ProcessOutputTypes.STDOUT) events.accept(text)
        else super.notifyTextAvailable(text, outputType)
    }
}
