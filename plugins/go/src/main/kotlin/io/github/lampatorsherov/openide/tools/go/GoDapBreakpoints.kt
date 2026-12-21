package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject

internal const val GO_PANIC = "unrecovered-panic"
internal const val GO_THROW = "runtime-fatal-throw"
internal fun JsonObject.supports(key: String) = get(key)?.asBoolean == true

// Delve parses instructionReference as signed base-0 int64 and ignores DAP offset.
internal fun goInstructionAddress(text: String): String? {
    val input = text.trim()
    val address = if (input.startsWith("0x", true)) input.drop(2).toLongOrNull(16) else input.toLongOrNull()
    return address?.takeIf { it > 0 }?.let { "0x" + it.toString(16) }
}

internal fun goExceptionFilters(capabilities: JsonObject, enabled: Set<String>): List<String> =
    capabilities.items("exceptionBreakpointFilters").filter {
        val id = it.text("filter")
        if (id == GO_PANIC || id == GO_THROW) id in enabled else it.supports("default")
    }.map { it.text("filter") }

internal fun goCodeSpec(instruction: Boolean, target: String, condition: String): JsonObject =
    dapObject((if (instruction) "instructionReference" else "name") to target).apply {
        if (condition.isNotBlank()) addProperty("condition", condition)
    }

internal fun GoDap.assign(parent: Int, name: String, value: String) {
    require(parent > 0 && name.isNotEmpty() && value.isNotBlank())
    request("setVariable", dapObject("variablesReference" to parent, "name" to name, "value" to value))
}

internal class GoWatchpoint(val expression: String, val access: String, val dataId: String) {
    fun spec(muted: Boolean) = dapObject("dataId" to dataId, "accessType" to access).apply {
        // Amend the existing watchpoint instead of losing the address by removing and re-evaluating it.
        if (muted) addProperty("condition", "false")
    }
}

// The dataId is opaque and must never be saved to the project or parsed as a client address.
internal fun GoDap.watchpoint(frame: Int, expression: String, access: String): GoWatchpoint? {
    val info = request("dataBreakpointInfo", dapObject("frameId" to frame, "variablesReference" to 0, "name" to expression))
    val id = info.get("dataId")?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() } ?: return null
    val types = info.getAsJsonArray("accessTypes")?.map { it.asString }.orEmpty()
    if (access !in types.ifEmpty { listOf("write") }) return null
    return GoWatchpoint(expression, access, id)
}

internal fun GoDap.installWatchpoints(points: List<GoWatchpoint>, muted: Boolean = false): List<GoWatchpoint> {
    val result = request("setDataBreakpoints", dapObject("breakpoints" to points.map { it.spec(muted) })).items("breakpoints")
    return points.filterIndexed { i, _ -> result.getOrNull(i)?.supports("verified") == true }
}
