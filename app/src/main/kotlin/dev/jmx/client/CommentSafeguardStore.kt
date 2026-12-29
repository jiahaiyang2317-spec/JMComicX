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

internal const val COMMENT_GLOBAL_COOLDOWN_MS = 24L * 60L * 60_000L
internal const val COMMENT_CIRCUIT_BREAKER_MS = 48L * 60L * 60_000L
internal const val LEGACY_COMMENT_CIRCUIT_BREAKER_SEC = 9000L
internal const val COMMENT_DUPLICATE_WINDOW_MS = 24L * 60L * 60L * 1000L
internal const val COMMENT_DUPLICATE_RECENT_COUNT = 10
internal const val COMMENT_HISTORY_MAX_ENTRIES = 500
internal const val COMMENT_DRAFT_MAX_ENTRIES = 50

internal const val COMMENT_MEME_MELTDOWN = "触发官方红温警告，已开启 48 小时保号熔断，草稿已保留"
internal const val COMMENT_MEME_DUPLICATE = "这句刚发过，何意味？换一句再发吧"
internal const val SEARCH_EMPTY_MEME = "搜了个寂寞，这关键词何意味？"
internal const val NETWORK_RETRY_MEME = "网络红温了，点击重试"

private const val COMMENT_SAFEGUARD_PREFS = "comment_safeguard_v1"
private const val COMMENT_SAFEGUARD_JSON_KEY = "envelope_json"
private const val COMMENT_DRAFT_PREFS = "comment_drafts_v1"
private const val COMMENT_DRAFT_JSON_KEY = "drafts_json"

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
    // Nullable primitives keep Gson Unsafe deserialization safe for legacy JSON snapshots.
    @SerializedName("is_meltdown")
    val isMeltdown: Boolean? = null,
    @SerializedName("cooldown_max_sec")
    val cooldownMaxSec: Long? = null,
    @SerializedName("last_success_at_ms")
    val lastSuccessAtMs: Long? = null,
)

@Keep
internal data class CommentSafeguardEnvelope(
    @SerializedName("accounts")
    val accounts: List<AccountCommentState> = emptyList(),
)

@Keep
internal data class CommentDraftEntry(
    @SerializedName("key")
    val key: String = "",
    @SerializedName("content")
    val content: String = "",
    @SerializedName("updated_at_ms")
    val updatedAtMs: Long = 0L,
)

@Keep
internal data class CommentDraftEnvelope(
    @SerializedName("drafts")
    val drafts: List<CommentDraftEntry> = emptyList(),
)

internal data class CommentCooldownSnapshot(
    val remainingSeconds: Int,
    val isMeltdown: Boolean,
    val cooldownUntilEpochMs: Long,
    val maxDurationMs: Long,
)

internal fun isMeltdownState(state: AccountCommentState): Boolean {
    if (state.isMeltdown == true) return true
    if (state.isMeltdown == false) return false
    val maxSec = state.cooldownMaxSec ?: 0L
    // Legacy v2.9.7.0 active meltdown snapshots persisted cooldown_max_sec=9000 before v2.9.8 raised it to 48h.
    if (maxSec == LEGACY_COMMENT_CIRCUIT_BREAKER_SEC) return true
    if (maxSec >= COMMENT_CIRCUIT_BREAKER_MS / 1000L) return true
    return state.cooldownMaxDurationMs >= COMMENT_CIRCUIT_BREAKER_MS
}

internal fun resolveEffectiveMaxDurationMs(state: AccountCommentState): Long =
    if (isMeltdownState(state)) COMMENT_CIRCUIT_BREAKER_MS else COMMENT_GLOBAL_COOLDOWN_MS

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
        maxDurationMs >= COMMENT_CIRCUIT_BREAKER_MS -> COMMENT_CIRCUIT_BREAKER_MS
        else -> maxDurationMs.coerceAtMost(COMMENT_GLOBAL_COOLDOWN_MS)
    }
    val remainingMs = (cooldownUntilEpochMs - nowMillis).coerceIn(0L, safeMaxMs)
    if (remainingMs <= 0L) return 0
    return ((remainingMs + 999L) / 1000L).toInt()
}

internal fun computeRemainingCooldownSeconds(
    state: AccountCommentState,
    nowMillis: Long,
): Int = computeRemainingCooldownSeconds(
    cooldownUntilEpochMs = state.cooldownUntilEpochMs,
    maxDurationMs = resolveEffectiveMaxDurationMs(state),
    nowMillis = nowMillis,
)

internal fun formatCommentCountdown(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val h = safe / 3600
    val m = (safe % 3600) / 60
    val s = safe % 60
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

internal fun formatCommentButtonLabel(seconds: Int): String =
    "稍候 ${formatCommentCountdown(seconds)}"

internal fun formatCommentEntryLabel(seconds: Int, isMeltdown: Boolean): String =
    if (isMeltdown) {
        "保号熔断 · ${formatCommentCountdown(seconds)}"
    } else {
        "发表评论 · ${formatCommentCountdown(seconds)}"
    }

internal fun mergeCommentCooldown(
    currentUntilMs: Long,
    currentMaxDurationMs: Long,
    newDurationMs: Long,
    nowMillis: Long,
): Pair<Long, Long> {
    val normalizedCurrentMax = if (currentMaxDurationMs >= COMMENT_CIRCUIT_BREAKER_MS) {
        COMMENT_CIRCUIT_BREAKER_MS
    } else {
        COMMENT_GLOBAL_COOLDOWN_MS
    }
    val clampedExistingRemaining = computeRemainingCooldownSeconds(
        cooldownUntilEpochMs = currentUntilMs,
        maxDurationMs = normalizedCurrentMax,
        nowMillis = nowMillis,
    ).toLong() * 1000L
    val existingEffectiveUntil = nowMillis + clampedExistingRemaining
    val safeNewDuration = newDurationMs.coerceIn(0L, COMMENT_CIRCUIT_BREAKER_MS)
    val candidateUntil = nowMillis + safeNewDuration
    return if (candidateUntil >= existingEffectiveUntil) {
        candidateUntil to maxOf(
            if (clampedExistingRemaining > 0L) normalizedCurrentMax else 0L,
            safeNewDuration,
        )
    } else {
        existingEffectiveUntil to maxOf(normalizedCurrentMax, safeNewDuration)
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

internal fun commentDraftKey(
    accountKey: String,
    albumId: String,
    replyCommentId: String?,
): String {
    val safeAccount = accountKey.trim().ifEmpty { "guest" }
    val safeAlbum = albumId.trim()
    val scope = replyCommentId?.trim()?.takeIf(String::isNotEmpty)?.let { "reply:$it" } ?: "main"
    return "$safeAccount|$safeAlbum|$scope"
}

internal fun upsertCommentDraft(
    drafts: List<CommentDraftEntry>,
    key: String,
    content: String,
    nowMillis: Long,
    maxEntries: Int = COMMENT_DRAFT_MAX_ENTRIES,
): List<CommentDraftEntry> {
    val trimmedKey = key.trim()
    if (trimmedKey.isEmpty()) return drafts
    val withoutKey = drafts.filterNot { it.key == trimmedKey }
    if (content.isBlank()) {
        return withoutKey
            .sortedByDescending { it.updatedAtMs }
            .take(maxEntries.coerceAtLeast(1))
    }
    val entry = CommentDraftEntry(
        key = trimmedKey,
        content = content,
        updatedAtMs = nowMillis,
    )
    return (listOf(entry) + withoutKey)
        .sortedByDescending { it.updatedAtMs }
        .take(maxEntries.coerceAtLeast(1))
}

/** Deleting history NEVER resets cooldownUntilEpochMs, isMeltdown, cooldownMaxDurationMs, or lastSuccessAtMs. */
internal fun deleteCommentHistoryEntryPreservingCooldown(
    state: AccountCommentState,
    entryId: String,
): AccountCommentState = state.copy(
    history = state.history.filterNot { it.id == entryId },
)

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

    suspend fun checkActiveCooldown(
        userId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): CommentCooldownSnapshot = withContext(Dispatchers.IO) {
        val normalizedUser = userId.trim()
        if (normalizedUser.isEmpty()) {
            return@withContext CommentCooldownSnapshot(0, false, 0L, COMMENT_GLOBAL_COOLDOWN_MS)
        }
        val state = synchronized(lock) {
            readEnvelopeInternal().accounts.firstOrNull { it.userId == normalizedUser }
        } ?: return@withContext CommentCooldownSnapshot(0, false, 0L, COMMENT_GLOBAL_COOLDOWN_MS)
        val effectiveMax = resolveEffectiveMaxDurationMs(state)
        val meltdown = isMeltdownState(state)
        val remaining = computeRemainingCooldownSeconds(
            cooldownUntilEpochMs = state.cooldownUntilEpochMs,
            maxDurationMs = effectiveMax,
            nowMillis = nowMillis,
        )
        CommentCooldownSnapshot(
            remainingSeconds = remaining,
            isMeltdown = meltdown && remaining > 0,
            cooldownUntilEpochMs = state.cooldownUntilEpochMs,
            maxDurationMs = effectiveMax,
        )
    }

    suspend fun remainingCooldownSeconds(
        userId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int = checkActiveCooldown(userId, nowMillis).remainingSeconds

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
            val previousMax = resolveEffectiveMaxDurationMs(previous)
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
                currentMaxDurationMs = previousMax,
                newDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
                nowMillis = nowMillis,
            )
            val nextMeltdown = nextMax >= COMMENT_CIRCUIT_BREAKER_MS
            val updated = previous.copy(
                cooldownUntilEpochMs = nextUntil,
                cooldownMaxDurationMs = nextMax,
                isMeltdown = nextMeltdown,
                cooldownMaxSec = nextMax / 1000L,
                lastSuccessAtMs = nowMillis,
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
            val previousMax = resolveEffectiveMaxDurationMs(previous)
            val (nextUntil, nextMax) = mergeCommentCooldown(
                currentUntilMs = previous.cooldownUntilEpochMs,
                currentMaxDurationMs = previousMax,
                newDurationMs = COMMENT_CIRCUIT_BREAKER_MS,
                nowMillis = nowMillis,
            )
            val updated = previous.copy(
                cooldownUntilEpochMs = nextUntil,
                cooldownMaxDurationMs = nextMax,
                isMeltdown = true,
                cooldownMaxSec = nextMax / 1000L,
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
            val updated = deleteCommentHistoryEntryPreservingCooldown(previous, entryId)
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
        preferences.edit(commit = true) { putString(COMMENT_SAFEGUARD_JSON_KEY, json) }
    }
}

internal class CommentDraftStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        COMMENT_DRAFT_PREFS,
        Context.MODE_PRIVATE,
    )
    private val gson = Gson()
    private val lock = Any()

    suspend fun load(key: String): String = withContext(Dispatchers.IO) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) return@withContext ""
        synchronized(lock) {
            readEnvelopeInternal().drafts.firstOrNull { it.key == trimmedKey }?.content.orEmpty()
        }
    }

    suspend fun save(
        key: String,
        content: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val updated = upsertCommentDraft(
                drafts = readEnvelopeInternal().drafts,
                key = key,
                content = content,
                nowMillis = nowMillis,
            )
            writeEnvelopeInternal(CommentDraftEnvelope(drafts = updated))
        }
    }

    suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) return@withContext
        synchronized(lock) {
            val current = readEnvelopeInternal().drafts
            val filtered = current.filterNot { it.key == trimmedKey }
            if (filtered.size != current.size) {
                writeEnvelopeInternal(CommentDraftEnvelope(drafts = filtered))
            }
        }
    }

    private fun readEnvelopeInternal(): CommentDraftEnvelope {
        val raw = preferences.getString(COMMENT_DRAFT_JSON_KEY, null) ?: return CommentDraftEnvelope()
        return runCatching {
            gson.fromJson(raw, CommentDraftEnvelope::class.java) ?: CommentDraftEnvelope()
        }.getOrDefault(CommentDraftEnvelope())
    }

    private fun writeEnvelopeInternal(envelope: CommentDraftEnvelope) {
        val json = gson.toJson(envelope)
        preferences.edit(commit = true) { putString(COMMENT_DRAFT_JSON_KEY, json) }
    }
}
