package io.github.lampatorsherov.openide.tools.go

import com.intellij.ide.ui.search.SearchableOptionContributor
import com.intellij.ide.ui.search.SearchableOptionProcessor

/** Register only static product labels, no project loading or tool discovery. */
class GoSettingsSearch : SearchableOptionContributor() {
    override fun processOptions(processor: SearchableOptionProcessor) {
        goSettingsOptions.forEach { (section, options) ->
            (options + section).forEach { label -> processor.addOptions(label, section, label, "openide.tools.go", "Go", true) }
        }
    }
}
