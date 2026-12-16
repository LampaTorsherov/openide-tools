package io.github.lampatorsherov.openide.tools.go

internal data class GoPackageLabel(val context: String, val duplicateTag: String?)

/** Stable compact labels for identical import paths; independent of filter order. */
internal fun goPackageChoiceLabels(choices: List<GoPackageChoice>): Map<GoPackageChoice, GoPackageLabel> =
    choices.groupBy { it.name }.values.flatMap { group ->
        val contexts = group.map { it.context }.distinct().groupBy { it.fileName }
        group.mapIndexed { index, choice ->
            val relative = runCatching { choice.context.relativize(choice.cwd).toString() }.getOrNull()
                ?.takeUnless { it.startsWith("..") || it.isBlank() }
                ?: if (choice.cwd == choice.context) "." else choice.cwd.fileName?.toString().orEmpty()
            val context = choice.context.fileName?.toString() ?: choice.context.toString()
            val qualified = if ((contexts[choice.context.fileName]?.size ?: 0) > 1)
                choice.context.parent?.fileName?.let { "$it/$context" } ?: context else context
            val workspace = choice.workspace?.let { path ->
                "work: " + listOfNotNull(path.parent?.fileName, path.fileName).joinToString("/")
            }
            choice to GoPackageLabel(listOfNotNull(qualified, relative.takeUnless { it == "." }, workspace).joinToString(" · "),
                if (group.size > 1) "${index + 1}/${group.size}" else null)
        }
    }.toMap()
