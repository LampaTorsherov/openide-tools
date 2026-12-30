package io.github.lampatorsherov.openide.tools.go

/** Only server edits. The preview never executes a command, even after resolve. */
internal enum class GoEditRoute { DIRECT, RESOLVE, COMMAND, DISABLED, UNSUPPORTED }

internal fun goEditRoute(disabled: Boolean, edit: Boolean, command: Boolean, data: Boolean) = when {
    disabled -> GoEditRoute.DISABLED
    edit && command -> GoEditRoute.UNSUPPORTED
    command -> GoEditRoute.COMMAND
    edit -> GoEditRoute.DIRECT
    data -> GoEditRoute.RESOLVE
    else -> GoEditRoute.UNSUPPORTED
}

internal fun goRefactoringText(original: String, edits: List<GoImportTextEdit>): String? {
    if (original.length > 1_000_000) return null
    val sorted = goValidateImportEdits(original, edits, original.length) ?: return null
    if (sorted.sumOf { it.text.length } > 256_000) return null
    return buildString {
        var start = 0
        for (edit in sorted.asReversed()) {
            append(original, start, edit.start)
            append(edit.text)
            start = edit.end
        }
        append(original, start, original.length)
    }.takeUnless { it == original }
}

/** Called under one write lock. No cancellation points after preflight. */
internal fun <T> goCommitRefactoring(files: List<T>, valid: (T) -> Boolean,
                                     apply: (T) -> Unit, restore: (T) -> Unit): Boolean {
    if (files.size !in 1..32 || !files.all(valid)) return false
    var last = -1
    try {
        for ((index, file) in files.withIndex()) {
            last = index
            apply(file)
        }
    } catch (failure: Throwable) {
        for (index in last downTo 0) {
            try { restore(files[index]) } catch (rollback: Throwable) {
                if (rollback !== failure) failure.addSuppressed(rollback)
            }
        }
        throw failure
    }
    return true
}
