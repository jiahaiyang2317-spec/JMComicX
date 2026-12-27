package dev.jmx.client

import java.net.URI

internal const val READER_HOST_SWITCH_COOLDOWN_MILLIS = 15_000L
internal const val READER_HOST_SWITCH_THRESHOLD = 2
internal const val READER_RETRIES_BEFORE_HOST_SWITCH = 2

internal fun extractHostFromUrlOrNull(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val normalized = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    return runCatching { URI(normalized).host?.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }
}

/**
 * Replaces only the host component of [url] using pure JVM [java.net.URI].
 * Preserves scheme, userInfo, port, raw path, raw query, and raw fragment.
 */
internal fun replaceImageUrlHost(url: String, targetHost: String): String {
    val newHost = extractHostFromUrlOrNull(targetHost) ?: return url
    val parsed = runCatching { URI(url) }.getOrNull() ?: return url
    if (parsed.scheme.isNullOrBlank() || parsed.host.isNullOrBlank()) return url
    if (parsed.host.equals(newHost, ignoreCase = true)) return url
    val authority = buildString {
        if (!parsed.rawUserInfo.isNullOrEmpty()) {
            append(parsed.rawUserInfo)
            append('@')
        }
        append(newHost)
        if (parsed.port != -1) {
            append(':')
            append(parsed.port)
        }
    }
    return buildString {
        append(parsed.scheme)
        append("://")
        append(authority)
        parsed.rawPath?.let { append(it) }
        if (!parsed.rawQuery.isNullOrEmpty()) {
            append('?')
            append(parsed.rawQuery)
        }
        if (!parsed.rawFragment.isNullOrEmpty()) {
            append('#')
            append(parsed.rawFragment)
        }
    }
}

/**
 * Builds ordered backup image hosts: prefers [rankedHosts] (e.g. speed-tested / healthy registry),
 * falls back to [defaultHosts], deduplicates case-insensitively, and excludes [currentHost].
 */
internal fun buildFailoverImageHostCandidates(
    currentHost: String?,
    rankedHosts: List<String>,
    defaultHosts: List<String>,
): List<String> {
    val excluded = extractHostFromUrlOrNull(currentHost)
    val result = ArrayList<String>()
    val seen = HashSet<String>()
    for (raw in rankedHosts + defaultHosts) {
        val host = extractHostFromUrlOrNull(raw) ?: continue
        if (host == excluded) continue
        if (seen.add(host)) {
            result.add(host)
        }
    }
    return result
}

/**
 * Thread-safe tracker deciding when to promote a backup image host to the global active host.
 * Requires [switchThreshold] distinct pages failing on the current host and succeeding on the
 * same backup host, with a [cooldownMillis] guard and immediate reset on any primary success.
 */
internal class ReaderImageHostFailoverManager(
    private val switchThreshold: Int = READER_HOST_SWITCH_THRESHOLD,
    private val cooldownMillis: Long = READER_HOST_SWITCH_COOLDOWN_MILLIS,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val backupSuccessPages = LinkedHashMap<String, MutableSet<Int>>()
    private var lastSwitchAtMillis: Long = Long.MIN_VALUE

    fun recordPrimarySuccess() {
        synchronized(lock) {
            backupSuccessPages.clear()
        }
    }

    /**
     * Records that [pageIndex] failed on the current primary host and succeeded on [backupHost].
     * Returns the backup host to promote globally when threshold & cooldown are satisfied, else null.
     */
    fun recordBackupSuccess(pageIndex: Int, backupHost: String): String? {
        val normalized = extractHostFromUrlOrNull(backupHost) ?: return null
        val now = nowMillis()
        synchronized(lock) {
            val pages = backupSuccessPages.getOrPut(normalized) { LinkedHashSet() }
            pages.add(pageIndex)
            val cooldownElapsed = lastSwitchAtMillis == Long.MIN_VALUE || (now - lastSwitchAtMillis) >= cooldownMillis
            if (pages.size >= switchThreshold && cooldownElapsed) {
                lastSwitchAtMillis = now
                backupSuccessPages.clear()
                return normalized
            }
            return null
        }
    }

    fun resetForChapter() {
        synchronized(lock) {
            backupSuccessPages.clear()
        }
    }
}
