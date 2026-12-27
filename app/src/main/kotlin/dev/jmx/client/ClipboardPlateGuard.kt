package dev.jmx.client

internal const val CLIPBOARD_PLATE_MAX_LENGTH = 200

private val JM_PREFIX_PLATE_REGEX = Regex("(?i)(?<![A-Za-z0-9])JM(\\d{5,8})(?![A-Za-z0-9])")
private val PURE_DIGITS_PLATE_REGEX = Regex("^\\d{6,7}$")

/**
 * Extracts a numeric JM comic plate ID from clipboard text with strict anti-false-positive guards:
 * - Ignores blank text or text longer than 200 characters.
 * - Ignores URLs (http:// or https://) and verification code messages ("验证码").
 * - Accepts `JM`/`jm` prefix + 5..8 digits inside a short message.
 * - Accepts pure 6..7 digits only when the entire trimmed text matches.
 */
internal fun extractClipboardPlateId(rawText: String?): String? {
    if (rawText.isNullOrBlank()) return null
    if (rawText.length > CLIPBOARD_PLATE_MAX_LENGTH) return null
    val lowered = rawText.lowercase()
    if (lowered.contains("http://") || lowered.contains("https://") || rawText.contains("验证码")) {
        return null
    }
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return null
    if (PURE_DIGITS_PLATE_REGEX.matches(trimmed)) {
        return trimmed
    }
    return JM_PREFIX_PLATE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
}

/**
 * Process-wide deduplication guard shared between [MainActivity] and [AlbumDetailScreen].
 * Prevents Android 13+ paste-prompt spam, skips rotation restarts, and suppresses self-copied plates.
 */
internal object ClipboardPlateGuard {
    private var lastCheckedTimestamp: Long? = null
    private var lastHandledPlateId: String? = null
    private var pendingCheck: Boolean = true

    @Synchronized
    fun onActivityStop(isChangingConfigurations: Boolean) {
        if (!isChangingConfigurations) {
            pendingCheck = true
        }
    }

    @Synchronized
    fun consumeCheckPending(): Boolean {
        if (!pendingCheck) return false
        pendingCheck = false
        return true
    }

    @Synchronized
    fun shouldInspectClipTimestamp(timestamp: Long?): Boolean {
        if (timestamp != null && timestamp == lastCheckedTimestamp) {
            return false
        }
        lastCheckedTimestamp = timestamp
        return true
    }

    @Synchronized
    fun shouldPrompt(plateId: String): Boolean {
        val normalized = plateId.trim()
        if (normalized.isEmpty() || normalized == lastHandledPlateId) return false
        lastHandledPlateId = normalized
        return true
    }

    @Synchronized
    fun markCopiedByApp(plateId: String, timestamp: Long? = null) {
        val normalized = plateId.trim()
        if (normalized.isNotEmpty()) {
            lastHandledPlateId = normalized
        }
        if (timestamp != null) {
            lastCheckedTimestamp = timestamp
        }
    }

    @Synchronized
    fun markDismissed(plateId: String) {
        val normalized = plateId.trim()
        if (normalized.isNotEmpty()) {
            lastHandledPlateId = normalized
        }
    }

    @Synchronized
    internal fun resetForTest() {
        lastCheckedTimestamp = null
        lastHandledPlateId = null
        pendingCheck = true
    }
}
