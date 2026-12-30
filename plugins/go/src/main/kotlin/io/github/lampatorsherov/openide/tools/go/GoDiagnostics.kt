package io.github.lampatorsherov.openide.tools.go

import java.nio.file.Path
import java.util.Locale

/** Only allowlisted facts from fixed Go/transport diagnostics; no arbitrary stderr fragments. */
internal data class GoCauseParameters(val requiredGo: String? = null, val runningGo: String? = null,
                                     val localToolchain: Boolean = false, val httpStatus: Int? = null,
                                     val subtype: GoCauseSubtype? = null) {
    fun description(): String = listOfNotNull(requiredGo?.let { "requires Go $it" }, runningGo?.let { "running Go $it" },
        "GOTOOLCHAIN=local".takeIf { localToolchain }, httpStatus?.let { "HTTP $it" }, subtype?.label).joinToString(", ")
}
internal enum class GoCauseSubtype(val label: String) {
    UNKNOWN_CA("unknown certificate authority"), EXPIRED("certificate expired"), HOSTNAME("certificate hostname mismatch"),
    DNS("DNS lookup failed"), REFUSED("connection refused"), RESET("connection reset"), TIMEOUT("network timeout"),
    TOOLCHAIN_UNAVAILABLE("toolchain unavailable"), VENDOR_INCONSISTENT("inconsistent vendoring"), VENDOR_METADATA("missing vendor metadata"),
    WORKSPACE_MEMBER("module outside workspace"), WORKSPACE_MANIFEST("missing member manifest"),
    PROXY_INVALID("invalid proxy configuration"), SUMDB_OFF("checksum database disabled"),
    NETWORK_UNREACHABLE("network unreachable"), TLS_HANDSHAKE("TLS handshake failed"),
    GOROOT_CONFLICT("GOROOT does not identify the selected local SDK"), SAMPLE_INCOMPLETE("stderr sample incomplete")
}

// Extract whole allowlisted tokens only. A vendor suffix or an overlong component
// must never become a different version in the cause key or the SDK warning.
private const val diagnosticVersion = """[1-9][0-9]{0,5}\.(?:0|[1-9][0-9]{0,5})(?:\.(?:0|[1-9][0-9]{0,5})|(?:rc|beta)[1-9][0-9]{0,5})?"""
private val versionRequirement = Regex(
    """(?:go\.(?:mod|work)|module|listed in go\.work file) requires go >= ($diagnosticVersion)""" +
    """(?: \(running go ($diagnosticVersion)(?:; GOTOOLCHAIN=(local))?(?=[;)])|(?! \(running go )(?=[ \t,;)\r\n]|\z))"""
)
private val statusPattern = Regex("\\b(401 Unauthorized|403 Forbidden|407 Proxy Authentication Required|404 Not Found|410 Gone|429 Too Many Requests|500 Internal Server Error|502 Bad Gateway|503 Service Unavailable|504 Gateway Timeout)\\b", RegexOption.IGNORE_CASE)

internal fun goExtractQueryDiagnostics(directory: Path, operation: GoQueryOperation, stderr: String, exit: Int,
                                       complete: Boolean = true): List<GoQueryDiagnostic> {
    val sample = stderr.take(65536)
    val text = sample.lowercase(Locale.ROOT)
    val facts = linkedSetOf<GoQueryDiagnostic>()
    fun add(cause: GoQueryCause, params: GoCauseParameters = GoCauseParameters()) { facts += GoQueryDiagnostic(directory, operation, cause, exit, params) }
    fun has(phrase: String) = phrase in text
    // A cut immediately after "1.27" could still be the start of "1.27rc2".
    val lines = if (complete && sample.length == stderr.length) sample else sample.substringBeforeLast('\n', "")
    versionRequirement.findAll(lines).forEach { m -> add(GoQueryCause.TOOLCHAIN, GoCauseParameters(
        m.groupValues[1], m.groupValues[2].ifBlank { null }, m.groupValues[3] == "local")) }
    if (has("toolchain not available")) add(GoQueryCause.TOOLCHAIN, GoCauseParameters(subtype = GoCauseSubtype.TOOLCHAIN_UNAVAILABLE))
    statusPattern.findAll(sample).map { it.value.take(3).toInt() }.distinct().forEach { status ->
        add(if (status in setOf(401, 403, 407)) GoQueryCause.ACCESS else GoQueryCause.HTTP, GoCauseParameters(httpStatus = status))
    }
    if (has("authentication failed") && facts.none { it.cause == GoQueryCause.ACCESS }) add(GoQueryCause.ACCESS)
    val subtypes = listOf(
        Triple("certificate signed by unknown authority", GoQueryCause.TLS, GoCauseSubtype.UNKNOWN_CA),
        Triple("certificate has expired", GoQueryCause.TLS, GoCauseSubtype.EXPIRED),
        Triple("certificate is not valid for", GoQueryCause.TLS, GoCauseSubtype.HOSTNAME),
        Triple("no such host", GoQueryCause.CONNECTIVITY, GoCauseSubtype.DNS),
        Triple("connection refused", GoQueryCause.CONNECTIVITY, GoCauseSubtype.REFUSED),
        Triple("connection reset by peer", GoQueryCause.CONNECTIVITY, GoCauseSubtype.RESET),
        Triple("i/o timeout", GoQueryCause.CONNECTIVITY, GoCauseSubtype.TIMEOUT),
        Triple("context deadline exceeded", GoQueryCause.CONNECTIVITY, GoCauseSubtype.TIMEOUT),
        Triple("inconsistent vendoring", GoQueryCause.VENDOR, GoCauseSubtype.VENDOR_INCONSISTENT),
        Triple("network is unreachable", GoQueryCause.CONNECTIVITY, GoCauseSubtype.NETWORK_UNREACHABLE),
        Triple("tls handshake timeout", GoQueryCause.CONNECTIVITY, GoCauseSubtype.TIMEOUT),
        Triple("remote error: tls:", GoQueryCause.TLS, GoCauseSubtype.TLS_HANDSHAKE),
        Triple("goproxy list is not the empty string, but contains no entries", GoQueryCause.CONFIGURATION, GoCauseSubtype.PROXY_INVALID),
        Triple("invalid proxy url", GoQueryCause.CONFIGURATION, GoCauseSubtype.PROXY_INVALID),
        Triple("unsupported protocol scheme", GoQueryCause.CONFIGURATION, GoCauseSubtype.PROXY_INVALID),
    )
    subtypes.filter { has(it.first) }.forEach { add(it.second, GoCauseParameters(subtype = it.third)) }
    if (has("x509:") && facts.none { it.cause == GoQueryCause.TLS }) add(GoQueryCause.TLS)
    if (has("proxyconnect") && facts.none { it.cause == GoQueryCause.CONNECTIVITY }) add(GoQueryCause.CONNECTIVITY)
    if (has("module lookup disabled by goproxy=off")) add(GoQueryCause.PROXY_OFF)
    if (has("checksum database disabled by gosumdb=off")) add(GoQueryCause.CHECKSUM, GoCauseParameters(subtype = GoCauseSubtype.SUMDB_OFF))
    if (has("directory prefix") && has("does not contain modules listed in go.work") || has("outside modules listed in go.work"))
        add(GoQueryCause.MANIFEST, GoCauseParameters(subtype = GoCauseSubtype.WORKSPACE_MEMBER))
    if (has("cannot load module") && has("reading") && has("go.mod") && has("no such file or directory"))
        add(GoQueryCause.MANIFEST, GoCauseParameters(subtype = GoCauseSubtype.WORKSPACE_MANIFEST))
    if (has("vendor/modules.txt") && (has("no such file or directory") || has("missing")))
        add(GoQueryCause.VENDOR, GoCauseParameters(subtype = GoCauseSubtype.VENDOR_METADATA))
    if (has("no required module provides package") || has("cannot find module providing package")) add(GoQueryCause.MISSING_PACKAGE)
    if (has("missing go.sum entry")) add(GoQueryCause.SUM_ENTRY)
    if (has("checksum mismatch") || has("security error")) add(GoQueryCause.CHECKSUM)
    if (has("errors parsing go.mod") || has("errors parsing go.work") || has("unknown directive")) add(GoQueryCause.MANIFEST)
    if (has("go.mod file not found") || has("cannot find main module")) add(GoQueryCause.MISSING_MODULE)
    if (facts.isEmpty()) add(GoQueryCause.UNKNOWN)
    return facts.toList()
}

/** Only this complete, expected diagnostic from the exact list-all operation
 * permits vendor fallback without claiming a failed resolution. */
internal fun goExpectedVendorFallback(args: List<String>, stderr: String, complete: Boolean): Boolean {
    if (!complete || goQueryOperation(args) != GoQueryOperation.MODULE_LIST || args.lastOrNull() != "all") return false
    val lines = stderr.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    return lines.size in 1..2 && lines.first() in setOf("go: can't compute 'all' using the vendor directory",
        "go: cannot compute 'all' using the vendor directory") &&
        (lines.size == 1 || lines[1] == "(Use -mod=mod or -mod=readonly to bypass.)")
}

/** A missing parameter does not prove unrelated failures identical. Keep command/member identity
 * for unknown or unspecialized diagnostics. Context always participates in the key. */
internal data class GoCauseKey(val context: Path?, val cause: GoQueryCause, val parameters: GoCauseParameters,
                              val unresolvedMember: Path?, val unresolvedOperation: GoQueryOperation?, val unresolvedExit: Int?)
internal data class GoDiagnosticOccurrence(val directory: Path, val operation: GoQueryOperation, val exitCode: Int?)
internal data class GoDiagnosticGroup(val key: GoCauseKey, val occurrences: List<GoDiagnosticOccurrence>) {
    val description get() = key.cause.label + key.parameters.description().let { if (it.isEmpty()) "" else " ($it)" }
}
internal data class GoDiagnosticReport(val groups: List<GoDiagnosticGroup>, val omitted: Int) {
    val summary: String get() {
        val first = groups.take(2).joinToString("; ") { it.description }
        val extra = groups.size - minOf(groups.size, 2)
        return listOfNotNull(first.ifBlank { null }, "$extra more cause groups".takeIf { extra > 0 },
            "$omitted omitted occurrences".takeIf { omitted > 0 }).joinToString("; ").take(500)
    }
}
internal class GoDiagnosticCollector(private val maxGroups: Int = 256, private val maxOccurrences: Int = 1024) {
    private val groups = linkedMapOf<GoCauseKey, MutableList<GoDiagnosticOccurrence>>()
    private var count = 0
    private var omitted = 0
    fun record(context: Path?, diagnostic: GoQueryDiagnostic): Boolean {
        val p = diagnostic.parameters
        // For missing package/checksum/etc the module identifier may be sensitive, so do not claim equivalence.
        val known = p != GoCauseParameters() || diagnostic.cause == GoQueryCause.PROXY_OFF
        val key = GoCauseKey(context, diagnostic.cause, p, diagnostic.directory.takeUnless { known },
            diagnostic.operation.takeUnless { known }, diagnostic.exitCode.takeUnless { known })
        if (count >= maxOccurrences || key !in groups && groups.size >= maxGroups) { omitted++; return false }
        groups.getOrPut(key) { mutableListOf() }.add(GoDiagnosticOccurrence(diagnostic.directory, diagnostic.operation, diagnostic.exitCode))
        count++
        return true
    }
    fun report(additionalOmitted: Int = 0): GoDiagnosticReport = GoDiagnosticReport(groups.map { (key, values) ->
        GoDiagnosticGroup(key, values.sortedWith(compareBy({ it.directory.toString() }, { it.operation.ordinal }, { it.exitCode })))
    }.sortedWith(compareBy({ it.key.context?.toString() }, { it.key.cause.ordinal }, { it.key.parameters.description() },
        { it.key.unresolvedMember?.toString() }, { it.key.unresolvedOperation?.ordinal }, { it.key.unresolvedExit })), omitted + additionalOmitted)
}

/** Fingerprint contains only structural facts and outcome, not notification text/generation/secret hashes. */
internal data class GoResolutionNoticeKey(val status: String, val report: GoDiagnosticReport, val scopes: Map<Path, String>)
internal enum class GoNoticeDecision { KEEP, EXPIRE, WARN, SUCCESS }
internal class GoResolutionNoticePolicy {
    private var previous: GoResolutionNoticeKey? = null
    fun clear() { previous = null }
    fun update(key: GoResolutionNoticeKey, successful: Boolean, explicit: Boolean): GoNoticeDecision {
        if (successful) {
            val hadWarning = previous != null
            previous = null
            return if (explicit) GoNoticeDecision.SUCCESS else if (hadWarning) GoNoticeDecision.EXPIRE else GoNoticeDecision.KEEP
        }
        val repeat = previous == key
        previous = key
        return if (!explicit && repeat) GoNoticeDecision.KEEP else GoNoticeDecision.WARN
    }
}
