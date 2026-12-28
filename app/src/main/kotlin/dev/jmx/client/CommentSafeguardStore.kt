package dev.jmx.client

import android.content.Context
import androidx.annotation.Keep
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal const val COMMENT_GLOBAL_COOLDOWN_MS = 60_000L
internal const val COMMENT_CIRCUIT_BREAKER_MS = 10L * 60_000L
internal const val COMMENT_DUPLICATE_WINDOW_MS = 24L * 60L * 60L * 1000L
internal const val COMMENT_DUPLICATE_RECENT_COUNT = 10
internal const val COMMENT_HISTORY_MAX_ENTRIES = 500

private const val COMMENT_SAFEGUARD_PREFS = "comment_safeguard_v1"
private const val COMMENT_SAFEGUARD_JSON_KEY = "envelope_json"

@Keep
internal data class CommentHistoryEntry(
    @SerializedName("id")
    val id: String = "",
    @SerializedName("album_id")
    val albumId: String = "",
    @SerializedName("album_title")
    val albumTitle: String = "",
    @SerializedName("author")
    val author: String = "",
    @SerializedName("content")
    val content: String = "",
    @SerializedName("reply_to_username")
    val replyToUsername: String? = null,
    @SerializedName("created_at_ms")
    val createdAtMs: Long = 0L,
)

@Keep
internal data class AccountCommentState(
    @SerializedName("user_id")
    val userId: String = "",
    @SerializedName("cooldown_until_epoch_ms")
    val cooldownUntilEpochMs: Long = 0L,
    @SerializedName("cooldown_max_duration_ms")
    val cooldownMaxDurationMs: Long = COMMENT_GLOBAL_COOLDOWN_MS,
    @SerializedName("history")
    val history: List<CommentHistoryEntry> = emptyList(),
)

@Keep
internal data class CommentSafeguardEnvelope(
    @SerializedName("accounts")
    val accounts: List<AccountCommentState> = emptyList(),
)

internal fun normalizeCommentForDedup(raw: String): String =
    raw.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

internal fun isCommentHighRiskWarning(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    return listOf(
        "停權", "停权", "凍結", "冻结", "連續留言", "连续留言",
        "跳提醒", "永久停", "封禁", "封號", "封号",
    ).any(trimmed::contains)
}

internal fun computeRemainingCooldownSeconds(
    cooldownUntilEpochMs: Long,
    maxDurationMs: Long,
    nowMillis: Long,
): Int {
    if (cooldownUntilEpochMs <= 0L || nowMillis >= cooldownUntilEpochMs) return 0
    val safeMaxMs = when {
        maxDurationMs <= 0L -> COMMENT_GLOBAL_COOLDOWN_MS
        maxDurationMs > COMMENT_CIRCUIT_BREAKER_MS -> COMMENT_CIRCUIT_BREAKER_MS
        else -> maxDurationMs
    }
    val remainingMs = (cooldownUntilEpochMs - nowMillis).coerceIn(0L, safeMaxMs)
    if (remainingMs <= 0L) return 0
    return ((remainingMs + 999L) / 1000L).toInt()
}

internal fun mergeCommentCooldown(
    currentUntilMs: Long,
    currentMaxDurationMs: Long,
    newDurationMs: Long,
    nowMillis: Long,
): Pair<Long, Long> {
    val clampedExistingRemaining = computeRemainingCooldownSeconds(
        cooldownUntilEpochMs = currentUntilMs,
        maxDurationMs = currentMaxDurationMs,
        nowMillis = nowMillis,
    ).toLong() * 1000L
    val existingEffectiveUntil = nowMillis + clampedExistingRemaining
    val candidateUntil = nowMillis + newDurationMs.coerceIn(0L, COMMENT_CIRCUIT_BREAKER_MS)
    return if (candidateUntil >= existingEffectiveUntil) {
        candidateUntil to maxOf(currentMaxDurationMs.coerceIn(0L, COMMENT_CIRCUIT_BREAKER_MS), newDurationMs)
    } else {
        existingEffectiveUntil to currentMaxDurationMs.coerceIn(COMMENT_GLOBAL_COOLDOWN_MS, COMMENT_CIRCUIT_BREAKER_MS)
    }
}

internal fun isDuplicateRecentComment(
    candidate: String,
    history: List<CommentHistoryEntry>,
    nowMillis: Long,
): Boolean {
    val normalizedCandidate = normalizeCommentForDedup(candidate)
    if (normalizedCandidate.isEmpty()) return false
    val sorted = history.sortedByDescending { it.createdAtMs }
    val recentByCount = sorted.take(COMMENT_DUPLICATE_RECENT_COUNT)
    val recentByWindow = sorted.filter { entry ->
        val ageMs = nowMillis - entry.createdAtMs
        ageMs in -60_000L..COMMENT_DUPLICATE_WINDOW_MS
    }
    val pool = (recentByCount + recentByWindow).distinctBy { it.id.ifEmpty { "${it.createdAtMs}:${it.content}" } }
    return pool.any { normalizeCommentForDedup(it.content) == normalizedCandidate }
}

internal fun pruneCommentHistory(
    history: List<CommentHistoryEntry>,
    maxEntries: Int = COMMENT_HISTORY_MAX_ENTRIES,
): List<CommentHistoryEntry> =
    history
        .sortedByDescending { it.createdAtMs }
        .take(maxEntries.coerceAtLeast(1))

internal fun formatCommentHistoryTime(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMillis))
}

internal class CommentSafeguardStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        COMMENT_SAFEGUARD_PREFS,
        Context.MODE_PRIVATE,
    )
    private val gson = Gson()
    private val lock = Any()

    suspend fun loadAccountState(userId: String): AccountCommentState = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) return@withContext AccountCommentState()
        synchronized(lock) {
            readEnvelopeInternal().accounts.firstOrNull { it.userId == normalizedUser }
                ?: AccountCommentState(userId = normalizedUser)
        }
    }

    suspend fun remainingCooldownSeconds(
        userId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) return@withContext 0
        val state = synchronized(lock) {
            readEnvelopeInternal().accounts.firstOrNull { it.userId == normalizedUser }
        } ?: return@withContext 0
        computeRemainingCooldownSeconds(
            cooldownUntilEpochMs = state.cooldownUntilEpochMs,
            maxDurationMs = state.cooldownMaxDurationMs,
            nowMillis = nowMillis,
        )
    }

    suspend fun recordSuccess(
        userId: String,
        albumId: String,
        albumTitle: String,
        author: String,
        content: String,
        replyToUsername: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): AccountCommentState = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) return@withContext AccountCommentState()
        synchronized(lock) {
            val envelope = readEnvelopeInternal()
            val previous = envelope.accounts.firstOrNull { it.userId == normalizedUser }
                ?: AccountCommentState(userId = normalizedUser)
            val entry = CommentHistoryEntry(
                id = UUID.randomUUID().toString(),
                albumId = albumId.trim(),
                albumTitle = albumTitle.trim(),
                author = author.trim(),
                content = content.trim(),
                replyToUsername = replyToUsername?.trim()?.takeIf { it.isNotEmpty() },
                createdAtMs = nowMillis,
            )
            val (nextUntil, nextMax) = mergeCommentCooldown(
                currentUntilMs = previous.cooldownUntilEpochMs,
                currentMaxDurationMs = previous.cooldownMaxDurationMs,
                newDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
                nowMillis = nowMillis,
            )
            val updated = previous.copy(
                cooldownUntilEpochMs = nextUntil,
                cooldownMaxDurationMs = nextMax,
                history = pruneCommentHistory(listOf(entry) + previous.history),
            )
            writeEnvelopeInternal(
                CommentSafeguardEnvelope(
                    accounts = envelope.accounts.filterNot { it.userId == normalizedUser } + updated,
                ),
            )
            updated
        }
    }

    suspend fun recordHighRiskWarning(
        userId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): AccountCommentState = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) return@withContext AccountCommentState()
        synchronized(lock) {
            val envelope = readEnvelopeInternal()
            val previous = envelope.accounts.firstOrNull { it.userId == normalizedUser }
                ?: AccountCommentState(userId = normalizedUser)
            val (nextUntil, nextMax) = mergeCommentCooldown(
                currentUntilMs = previous.cooldownUntilEpochMs,
                currentMaxDurationMs = previous.cooldownMaxDurationMs,
                newDurationMs = COMMENT_CIRCUIT_BREAKER_MS,
                nowMillis = nowMillis,
            )
            val updated = previous.copy(
                cooldownUntilEpochMs = nextUntil,
                cooldownMaxDurationMs = nextMax,
            )
            writeEnvelopeInternal(
                CommentSafeguardEnvelope(
                    accounts = envelope.accounts.filterNot { it.userId == normalizedUser } + updated,
                ),
            )
            updated
        }
    }

    suspend fun deleteHistoryEntry(
        userId: String,
        entryId: String,
    ): AccountCommentState = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) return@withContext AccountCommentState()
        synchronized(lock) {
            val envelope = readEnvelopeInternal()
            val previous = envelope.accounts.firstOrNull { it.userId == normalizedUser }
                ?: return@withContext AccountCommentState(userId = normalizedUser)
            // Deleting history NEVER resets cooldownUntilEpochMs or cooldownMaxDurationMs.
            val updated = previous.copy(
                history = previous.history.filterNot { it.id == entryId },
            )
            writeEnvelopeInternal(
                CommentSafeguardEnvelope(
                    accounts = envelope.accounts.filterNot { it.userId == normalizedUser } + updated,
                ),
            )
            updated
        }
    }

    private fun readEnvelopeInternal(): CommentSafeguardEnvelope {
        val raw = preferences.getString(COMMENT_SAFEGUARD_JSON_KEY, null) ?: return CommentSafeguardEnvelope()
        return runCatching {
            gson.fromJson(raw, CommentSafeguardEnvelope::class.java) ?: CommentSafeguardEnvelope()
        }.getOrDefault(CommentSafeguardEnvelope())
    }

    private fun writeEnvelopeInternal(envelope: CommentSafeguardEnvelope) {
        val json = gson.toJson(envelope)
        preferences.edit { putString(COMMENT_SAFEGUARD_JSON_KEY, json) }
    }
}
