package io.github.lampatorsherov.openide.tools.go

import java.net.URI

/** Local provider file URI. A Windows share is a native path, not a POSIX
 * authority rewrite; reject userinfo, ports, devices and drive-as-share. */
internal fun goLocalTargetPath(raw: String, windows: Boolean): String? {
    val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) { return null }
    if (!uri.scheme.equals("file", true) || uri.query != null || uri.fragment != null || uri.userInfo != null || uri.port != -1) return null
    val path = uri.path ?: return null
    if (!path.startsWith('/') || '\u0000' in path) return null
    val authority = uri.authority.orEmpty()
    if (!windows) return path.takeIf { !it.startsWith("//") && (authority.isEmpty() || authority.equals("localhost", true)) }
    if ('\\' in path) return null
    val drive = path.length >= 4 && (path[1] in 'A'..'Z' || path[1] in 'a'..'z')
    if (drive && path[2] == ':' && path[3] == '/')
        return path.substring(1).takeIf { authority.isEmpty() || authority.equals("localhost", true) }
    val unc = if (authority.isNotEmpty()) {
        if (uri.host == null || path.startsWith("//")) return null
        "//$authority$path"
    } else path.takeIf { it.startsWith("//") } ?: return null
    return unc.takeIf(::goWindowsSharePath)
}

private fun goWindowsSharePath(path: String): Boolean {
    if (!path.startsWith("//")) return false
    val parts = path.substring(2).split('/')
    if (parts.size < 3) return false
    val host = parts[0]; val share = parts[1]
    return host.isNotBlank() && share.isNotBlank() && host !in setOf(".", "..", "?") && share !in setOf(".", "..") &&
        (host + share).none { it in ":\\?*<>|\"" || it.isISOControl() }
}

internal fun goTargetPositionValid(line: Int, column: Int, lineCount: Int, lineLength: (Int) -> Int): Boolean =
    line in 0 until lineCount && column >= 0 && column <= lineLength(line)

/** LSP UTF-16 positions and editor offsets share Java CharSequence units.
 * Do not clamp an invalid server position or extend a zero-width EOF range. */
internal fun goUtf16Offset(line: Int, column: Int, lineCount: Int,
                           lineStart: (Int) -> Int, lineEnd: (Int) -> Int): Int? {
    if (!goTargetPositionValid(line, column, lineCount) { lineEnd(it) - lineStart(it) }) return null
    return lineStart(line) + column
}

/** An incomplete result is never an authoritative count. */
internal fun <T, R : Any> goResolveComplete(values: List<T>?, resolve: (T) -> R?): List<R>? {
    if (values == null) return null
    val result = ArrayList<R>(values.size)
    for (value in values) result.add(resolve(value) ?: return null)
    return result
}

/** The local Windows form emitted by gopls's DocumentURI (upper drive, Go
 * net/url path escaping). Encode the actual VFS path once; do not alter
 * directory case. Non-drive paths remain the platform's responsibility. */
internal fun goCanonicalWindowsPathUri(filePath: String): String? {
    val path = filePath.replace('\\', '/')
    if (path.length < 3 || path[0] !in 'A'..'Z' && path[0] !in 'a'..'z' || path[1] != ':' || path[2] != '/' || '\u0000' in path) return null
    val absolute = "/" + path[0].uppercaseChar() + path.substring(1)
    val hex = "0123456789ABCDEF"
    return buildString {
        append("file://")
        for (byte in absolute.toByteArray(Charsets.UTF_8)) {
            val n = byte.toInt() and 255
            val c = n.toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~$&+,/:;=@") append(c)
            else { append('%'); append(hex[n ushr 4]); append(hex[n and 15]) }
        }
    }
}

/** Compare a server URI to the actual editor path, rather than to another
 * serialization of a URI. No blind case folding of Windows directories. */
internal fun goSameLocalTargetPath(uri: String, editorPath: String, windows: Boolean,
                                   sameFile: (String, String) -> Boolean = { _, _ -> false }): Boolean {
    val target = goLocalTargetPath(uri, windows) ?: return false
    val local = if (windows) editorPath.replace('\\', '/') else editorPath
    if (windows && !(local.length >= 3 && local[0].isLetter() && local[1] == ':' && local[2] == '/') && !goWindowsSharePath(local)) return false
    if (!windows && !local.startsWith('/')) return false
    fun drive(path: String) = if (windows && path.length >= 2 && path[1] == ':') path[0].uppercaseChar() + path.substring(1) else path
    return drive(target) == drive(local) || sameFile(target, local)
}
