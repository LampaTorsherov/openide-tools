package io.github.lampatorsherov.openide.tools.go

import java.net.URI

/** Decode local file URIs only; never reinterpret an authority as a local path. */
internal fun goLocalTargetPath(raw: String, windows: Boolean): String? {
    val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) { return null }
    if (!uri.scheme.equals("file", true) || uri.query != null || uri.fragment != null ||
        (!uri.authority.isNullOrEmpty() && !uri.authority.equals("localhost", true))) return null
    val path = uri.path ?: return null
    if (!path.startsWith('/') || path.startsWith("//") || '\u0000' in path) return null
    if (!windows) return path
    return path.takeIf { it.length >= 4 && it[1].isLetter() && it[2] == ':' && it[3] == '/' }?.substring(1)
}

internal fun goTargetPositionValid(line: Int, column: Int, lineCount: Int, lineLength: (Int) -> Int): Boolean =
    line in 0 until lineCount && column >= 0 && column <= lineLength(line)

/** An incomplete result is never an authoritative count. */
internal fun <T, R : Any> goResolveComplete(values: List<T>, resolve: (T) -> R?): List<R>? {
    val result = ArrayList<R>(values.size)
    for (value in values) result.add(resolve(value) ?: return null)
    return result
}

/** Compare decoded local URIs, not their serialized spelling. A Windows drive
 * letter is case insensitive; do not lowercase path components (Windows can
 * have case-sensitive directories). The optional physical identity check is
 * supplied by the pooled caller and never runs for malformed/non-local URIs. */
internal fun goSameLocalFileUri(first: String, second: String, windows: Boolean,
                                sameFile: (String, String) -> Boolean = { _, _ -> false }): Boolean {
    val a = goLocalTargetPath(first, windows) ?: return false
    val b = goLocalTargetPath(second, windows) ?: return false
    fun drive(path: String) = if (windows) path[0].lowercaseChar() + path.substring(1) else path
    return drive(a) == drive(b) || sameFile(a, b)
}
