package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

internal fun goCoreLaunch(binary: Path, core: Path): JsonObject {
    require(listOf(binary, core).all { it.isAbsolute && Files.isRegularFile(it) && Files.isReadable(it) } &&
        !Files.isSameFile(binary, core)) { "Select a readable executable and a separate core dump" }
    return dapObject("mode" to "core", "program" to binary.toString(), "coreFilePath" to core.toString(), "stopOnEntry" to true)
}

private val delveCommand = Regex("""^\s*(call|dlv)\s+\S""")
internal fun goCoreExpression(expression: String) = !delveCommand.containsMatchIn(expression)

internal fun goSelectedThread(threads: List<JsonObject>, reported: Int): Int {
    // Delve reports 1 on entry even if goroutine 1 has already exited.
    val available = threads.filter { it.number("id") > 0 }
    return (available.firstOrNull { it.text("name").startsWith("* ") }
        ?: available.firstOrNull { it.number("id") == reported }
        ?: available.firstOrNull())?.number("id") ?: reported
}

internal const val GO_MEMORY_PAGE = 256
internal data class GoMemoryPage(val rows: List<Pair<String, String>>, val more: Boolean)

internal fun GoDap.readMemory(reference: String, offset: Int): GoMemoryPage {
    // References are opaque Delve handles. Probe one extra byte for the next page.
    val result = request("readMemory", dapObject("memoryReference" to reference, "offset" to offset, "count" to GO_MEMORY_PAGE + 1))
    return goMemoryPage(result)
}

internal fun goMemoryPage(result: JsonObject): GoMemoryPage {
    try {
        val encoded = result.text("data")
        require(encoded.length <= ((GO_MEMORY_PAGE + 3) / 3) * 4)
        val bytes = Base64.getDecoder().decode(encoded)
        require(bytes.size <= GO_MEMORY_PAGE + 1)
        if (bytes.isEmpty()) return GoMemoryPage(emptyList(), false)
        val address = requireNotNull(goInstructionAddress(result.text("address"))).drop(2).toLong(16)
        val rows = bytes.take(GO_MEMORY_PAGE).chunked(16).mapIndexed { index, row ->
            val hex = row.joinToString(" ") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            val ascii = row.map { if (it.toInt() in 32..126) it.toInt().toChar() else '.' }.joinToString("")
            "0x" + Math.addExact(address, index * 16L).toString(16) to (hex.padEnd(47) + "  |$ascii|")
        }
        return GoMemoryPage(rows, bytes.size > GO_MEMORY_PAGE)
    } catch (_: RuntimeException) {
        throw GoDapRejected("readMemory")
    }
}

internal const val GO_INSTRUCTION_PAGE = 32
internal data class GoInstruction(val address: String, val bytes: String, val instruction: String, val source: String)

internal fun GoDap.disassemble(pc: String, offset: Int): List<GoInstruction> {
    val result = request("disassemble", dapObject("memoryReference" to pc, "instructionOffset" to offset,
        "instructionCount" to GO_INSTRUCTION_PAGE))
    return goInstructions(result)
}

internal fun goInstructions(result: JsonObject): List<GoInstruction> {
    var source = ""
    try {
        val items = result.getAsJsonArray("instructions")
        require(items.size() <= GO_INSTRUCTION_PAGE)
        return items.mapNotNull {
            val item = it.asJsonObject
            // Delve pads either end of a page and only sends locations on source changes.
            val address = goInstructionAddress(item.text("address")) ?: return@mapNotNull null
            val instruction = item.text("instruction")
            if (instruction.isBlank() || instruction == "invalid instruction") return@mapNotNull null
            item.getAsJsonObject("location")?.let { location ->
                val file = location.text("path").substringAfterLast('/').substringAfterLast('\\')
                val line = item.number("line")
                source = if (file.isNotEmpty() && line > 0) "$file:$line" else ""
            }
            GoInstruction(address, item.text("instructionBytes"), instruction, source)
        }
    } catch (_: RuntimeException) {
        throw GoDapRejected("disassemble")
    }
}
