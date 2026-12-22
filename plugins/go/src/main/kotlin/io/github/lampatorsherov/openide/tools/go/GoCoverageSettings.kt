package io.github.lampatorsherov.openide.tools.go

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.*
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField

internal data class GoCoverageDefaults(var policy: String = GoCoveragePolicy().encode(),
                                       var masks: String = "", var generated: Boolean = false,
                                       var high: Int = 80, var low: Int = 50) {
    fun filter() = GoCoverageFilter(masks, generated, high, low)
}

@Service
@State(name = "GoToolsCoverage", storages = [Storage("goToolsCoverage.xml")])
internal class GoCoverageSettings : PersistentStateComponent<GoCoverageDefaults> {
    @Volatile private var defaults = GoCoverageDefaults()
    override fun getState() = defaults
    override fun loadState(state: GoCoverageDefaults) { defaults = state }
    companion object {
        fun get() = ApplicationManager.getApplication().getService(GoCoverageSettings::class.java)
        fun policy() = GoCoveragePolicy.decode(get().state.policy) ?: GoCoveragePolicy()
    }
}

internal class GoCoverageFields {
    private val counter = ComboBox(arrayOf("Auto", "Set", "Count", "Atomic"))
    private val scope = ComboBox(GoCoverageScope.entries.toTypedArray())
    private val patterns = JBTextField()

    fun addTo(form: GoForm) {
        form.field("Coverage mode", counter, "Auto uses Atomic with -race and Set otherwise")
        form.field("Coverage scope", scope)
        form.field("Custom -coverpkg", patterns, "Comma-separated Go package patterns")
        scope.addActionListener { patterns.isEnabled = scope.selectedItem == GoCoverageScope.CUSTOM }
    }

    fun reset(policy: GoCoveragePolicy) {
        counter.selectedIndex = (policy.mode?.ordinal ?: -1) + 1
        scope.selectedItem = policy.scope
        patterns.text = policy.patterns
        patterns.isEnabled = policy.scope == GoCoverageScope.CUSTOM
    }

    fun value() = GoCoveragePolicy(GoCoverageMode.entries.getOrNull(counter.selectedIndex - 1),
        scope.selectedItem as GoCoverageScope, patterns.text.trim()).also { it.custom() }
}

class GoCoverageConfigurable : Configurable {
    private val fields = GoCoverageFields()
    private val masks = JBTextField()
    private val generated = JBCheckBox("Exclude generated Go files")
    private val high = JBTextField()
    private val low = JBTextField()

    override fun getDisplayName() = "Coverage"
    override fun createComponent(): javax.swing.JComponent = GoForm().apply {
        fields.addTo(this)
        field("Exclude from display", masks, "Semicolon-separated globs against filenames and module-relative paths")
        full(generated)
        field("High coverage from (%)", high)
        field("Low coverage below (%)", low)
    }

    override fun reset() {
        fields.reset(GoCoverageSettings.policy())
        val saved = GoCoverageSettings.get().state
        masks.text = saved.masks
        generated.isSelected = saved.generated
        high.text = saved.high.toString()
        low.text = saved.low.toString()
    }

    private fun draft() = GoCoverageDefaults(fields.value().encode(), masks.text.trim(), generated.isSelected,
        high.text.trim().toInt(), low.text.trim().toInt()).also { it.filter() }

    override fun isModified() = runCatching { draft() != GoCoverageSettings.get().state }.getOrDefault(true)
    override fun apply() {
        val next = try { draft() } catch (e: IllegalArgumentException) {
            throw ConfigurationException(e.message ?: "Invalid coverage settings")
        }
        GoCoverageSettings.get().loadState(next)
        ProjectManager.getInstance().openProjects.forEach { it.getServiceIfCreated(GoCoverageDisplay::class.java)?.refresh() }
    }
}
