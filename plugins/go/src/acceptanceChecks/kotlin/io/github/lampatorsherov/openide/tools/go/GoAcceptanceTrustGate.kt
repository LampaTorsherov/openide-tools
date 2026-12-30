package io.github.lampatorsherov.openide.tools.go

import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicInteger

/** Single use, outside project roots. Only the acceptance worker acquires or
 * releases the file lock. Never wait on EDT or put a hook in the product. */
internal class GoAcceptanceTrustGate(root: Path, phase: String) : AutoCloseable {
    val directory: Path = Files.createDirectory(root.resolve("b11-$phase"))
    val launcher: Path = Files.copy(root.resolve("trust_gate.py"), directory.resolve("gate")).also {
        check(it.toFile().setExecutable(true, true))
    }
    // A distinct link action avoids a cached binary bypassing -toolexec.
    val flags = "\"-toolexec=$launcher\" -ldflags=-buildid=b11-$phase"
    private val channel = FileChannel.open(directory.resolve("lock"), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    private val lock = channel.lock()
    private val signal = directory.resolve("ready")
    val ready get() = Files.isRegularFile(signal)
    val completions = AtomicInteger()

    fun observe(handler: ProcessHandler): ProcessHandle {
        check(handler is GoNativeExecution && !handler.isProcessTerminated)
        handler.addProcessListener(object : ProcessListener {
            override fun processTerminated(event: ProcessEvent) { completions.incrementAndGet() }
        })
        return process()
    }

    fun process(): ProcessHandle {
        val child = ProcessHandle.of(Files.readString(signal).toLong()).orElseThrow()
        val args = Files.readString(Path.of("/proc", child.pid().toString(), "cmdline")).split('\u0000')
        check(child.isAlive && launcher.toString() in args) { "Wrong trust barrier process" }
        return child
    }

    fun release() { if (lock.isValid) lock.release() }
    override fun close() = channel.close()
}
