package io.github.lampatorsherov.openide.tools.go

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.execution.RunManager
import com.intellij.execution.RunManagerListener
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project

internal fun encodeGoRunLocal(owner: String, revision: String, local: GoRunLocalState): String = JsonObject().apply {
    addProperty("owner", owner)
    addProperty("revision", revision)
    addProperty("sdk", local.selection)
    addProperty("policy", local.policy)
    addProperty("dlv", local.delveSelection)
    addProperty("replaceDestination", local.replacementConsent)
    local.pickedPackage?.let { picked -> add("pickedPackage", JsonObject().apply {
        addProperty("name", picked.name); addProperty("directory", picked.directory); addProperty("workspace", picked.workspace)
    }) }
    if (local.testShards.isNotEmpty()) add("testShards", com.google.gson.JsonArray().apply {
        local.testShards.forEach { shard -> add(JsonObject().apply {
            addProperty("name", shard.pkg.name); addProperty("directory", shard.pkg.directory); addProperty("workspace", shard.pkg.workspace)
            shard.workingDirectory?.let { addProperty("cwd", it) }
            add("tests", com.google.gson.JsonArray().apply { shard.names.forEach { add(it) } })
        }) }
    })
    addProperty("compile", encodeGoConfigurationLayer(GoConfigurationLayer(environment = local.environment)))
    addProperty("runtime", encodeGoConfigurationLayer(GoConfigurationLayer(environment = local.runtimeEnvironment)))
    add("intent", JsonObject().apply { local.privateIntent.forEach { (key, value) -> addProperty(key, value) } })
}.toString()
internal fun decodeGoRunLocal(owner: String, revision: String, raw: String): GoRunLocalState? = runCatching {
    val value = JsonParser.parseString(raw).asJsonObject
    if (!goRunLocalBindingMatches(owner, revision, value.get("owner")?.asString, value.get("revision")?.asString)) null
    else GoRunLocalState(value.get("sdk")?.asString.orEmpty(), value.get("policy")?.asString.orEmpty(),
        decodeGoConfigurationLayer(value.get("compile")?.asString.orEmpty()).environment,
        decodeGoConfigurationLayer(value.get("runtime")?.asString.orEmpty()).environment,
        value.getAsJsonObject("intent")?.entrySet()?.associate { it.key to it.value.asString }.orEmpty(),
        value.get("dlv")?.asString.orEmpty(), value.get("replaceDestination")?.asString.orEmpty(),
        value.getAsJsonObject("pickedPackage")?.let { GoPickedPackage(it.get("name").asString, it.get("directory").asString, it.get("workspace").asString) },
        value.getAsJsonArray("testShards")?.map { entry ->
            val item = entry.asJsonObject
            GoTestShard(GoPickedPackage(item.get("name").asString, item.get("directory").asString, item.get("workspace").asString),
                item.getAsJsonArray("tests").map { it.asString }, item.get("cwd")?.asString).also { it.pattern }
        }.orEmpty())
}.getOrNull()

/** Native RunManager publication commits instance edits; live template Apply commits template edits. Serializing a template,
 * cloning a snapshot, opening/canceling the editor and reading XML do not write.
 * Reload emits removal events too; defer cleanup until the native model is settled,
 * and only delete the exact old storage revision when no configuration retains its ID. */
class GoRunLocalListener(private val project: Project) : RunManagerListener {
    private val removed = linkedMapOf<Pair<Project, String>, String>()
    private val reloading = linkedMapOf<Pair<Project, String>, String>()
    private var updateDepth = 0
    private var queued = false
    private fun onEdt(action: () -> Unit) {
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) action() else app.invokeLater { action() }
    }
    private fun scheduleCleanup() {
        if (queued || updateDepth != 0) return
        queued = true
        ApplicationManager.getApplication().invokeLater {
            queued = false
            if (updateDepth != 0) return@invokeLater
            val batch = removed.toMap(); removed.clear()
            for ((owner, raw) in batch) {
                val (project, key) = owner
                if (project.isDisposed) continue
                val id = key.removePrefix("run.local.")
                val active = RunManager.getInstance(project).allSettings.any {
                    (it.configuration as? GoExecutionConfiguration)?.localId == id
                }
                if (goRunStorageMayRemove(active, raw, GoSettings.localProjectGet(project, key))) GoSettings.localProjectRemove(project, key, raw)
            }
        }
    }
    override fun beginUpdate() = onEdt { updateDepth++ }
    override fun endUpdate() = onEdt { updateDepth = (updateDepth - 1).coerceAtLeast(0); scheduleCleanup() }
    override fun runConfigurationRemoved(settings: RunnerAndConfigurationSettings) {
        val config = settings.configuration as? GoExecutionConfiguration ?: return
        if (settings.isTemplate || config.project.isDisposed) return
        val (key, raw) = config.localRemoval() ?: return
        val onDispatch = ApplicationManager.getApplication().isDispatchThread
        onEdt {
            // Background loadState emits removals before stateLoaded. Do not
            // race its replacement model using a deferred EDT deletion.
            if (onDispatch) { removed[config.project to key] = raw; scheduleCleanup() }
            else reloading[config.project to key] = raw
        }
    }
    override fun runConfigurationAdded(settings: RunnerAndConfigurationSettings) {
        val config = settings.configuration as? GoExecutionConfiguration ?: return
        if (settings.isTemplate || config.loadedFromStorage) return
        val others = RunManager.getInstance(config.project).allSettings.asSequence().filter { it !== settings }
            .mapNotNull { it.configuration as? GoExecutionConfiguration }
        if (others.any { it.localId == config.localId }) config.assignNewLocalId()
        config.persistLocal()
    }
    override fun runConfigurationChanged(settings: RunnerAndConfigurationSettings) {
        val config = settings.configuration as? GoExecutionConfiguration ?: return
        if (settings.isTemplate) return
        if (!config.loadedFromStorage || config.localDirty || config.localOwnerChanged()) {
            val collision = RunManager.getInstance(config.project).allSettings.any {
                it !== settings && (it.configuration as? GoExecutionConfiguration)?.localId == config.localId
            }
            if (collision) config.assignNewLocalId()
            config.persistLocal()
        }
    }
    override fun stateLoaded(runManager: RunManager, isFirstLoadState: Boolean) {
        // A copied XML document may carry an ID already bound to another configuration.
        // Do not copy secrets into this new logical owner just because the IDs match.
        onEdt {
        val byId = runManager.allSettings.mapNotNull { it.configuration as? GoExecutionConfiguration }.groupBy { it.localId }
        for (duplicates in byId.values.filter { it.size > 1 }) {
            // Ambiguous ownership is safer to rebind explicitly than to pick an arbitrary winner.
            val original = duplicates.singleOrNull { it.localBindingMatched }
            duplicates.filter { it !== original }.forEach { it.clearAmbiguousLocalIdentity() }
        }
        if (project.isDisposed) { reloading.clear(); removed.clear(); return@onEdt }
        val pending = reloading.filterKeys { it.first === project }
        reloading.keys.removeAll(pending.keys)
        removed.putAll(pending)
        scheduleCleanup()
        }
    }
}
