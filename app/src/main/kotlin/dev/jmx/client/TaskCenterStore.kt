package dev.jmx.client

import android.content.Context
import androidx.annotation.Keep
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal const val TASK_DAY_MS = 86_400_000L
// UTC+8 12:00:00 equals UTC 04:00:00.
internal const val TASK_RESET_OFFSET_MS = 4L * 3_600_000L

internal const val TASK_DAILY_LIKE_TARGET = 4
internal const val TASK_DAILY_COMMENT_EXP_TARGET = 1
internal const val TASK_DAILY_REPLY_EXP_TARGET = 1
internal const val TASK_DAILY_AD_EXP_TARGET = 2
internal const val TASK_DAILY_AD_COIN_TARGET = 5
internal const val TASK_DAILY_COMMENT_COIN_TARGET = 2
internal const val TASK_DAILY_REPLY_COIN_TARGET = 3

internal const val TASK_ID_ONCE_REGISTER = "once_register"
internal const val TASK_ID_ONCE_NICKNAME = "once_nickname"
internal const val TASK_ID_ONCE_AVATAR = "once_avatar"
internal const val TASK_ID_ONCE_UPLOAD_EXP = "once_upload_exp"
internal const val TASK_ID_ONCE_UPLOAD_COIN = "once_upload_coin"
internal const val TASK_ID_DAILY_LOGIN = "daily_login"
internal const val TASK_ID_DAILY_AD_EXP = "daily_ad_exp"
internal const val TASK_ID_DAILY_AD_COIN = "daily_ad_coin"

internal const val OFFICIAL_ALT_DOMAIN_URL = "https://18comic.org"

internal const val TASK_CENTER_COMMENT_WARNING =
    "官方任务虽在 UTC+8 12:00 允许主评/回复多次，但本端为保号已强制锁定「24 小时滚动合计 1 次」，请勿为刷金币或经验频繁评论。"

private const val TASK_CENTER_PREFS = "task_center_v1"
private const val TASK_CENTER_JSON_KEY = "envelope_json"

@Keep
internal data class AccountTaskProgress(
    @SerializedName("account_key")
    val accountKey: String = "",
    @SerializedName("cycle_key")
    val cycleKey: Long = 0L,
    // Nullable so legacy/partial JSON defaults logged-in accounts to checked (1/1) while allowing manual uncheck.
    @SerializedName("once_register_done")
    val onceRegisterDone: Boolean? = null,
    @SerializedName("once_nickname_done")
    val onceNicknameDone: Boolean = false,
    @SerializedName("once_avatar_done")
    val onceAvatarDone: Boolean = false,
    @SerializedName("once_upload_exp_done")
    val onceUploadExpDone: Boolean = false,
    @SerializedName("once_upload_coin_done")
    val onceUploadCoinDone: Boolean = false,
    @SerializedName("daily_login_done")
    val dailyLoginDone: Boolean = false,
    @SerializedName("liked_album_ids")
    val likedAlbumIds: List<String>? = emptyList(),
    @SerializedName("daily_comment_count_exp")
    val dailyCommentCountExp: Int = 0,
    @SerializedName("daily_reply_count_exp")
    val dailyReplyCountExp: Int = 0,
    @SerializedName("daily_ad_count_exp")
    val dailyAdCountExp: Int = 0,
    @SerializedName("daily_ad_count_coin")
    val dailyAdCountCoin: Int = 0,
    @SerializedName("daily_comment_count_coin")
    val dailyCommentCountCoin: Int = 0,
    @SerializedName("daily_reply_count_coin")
    val dailyReplyCountCoin: Int = 0,
) {
    fun effectiveRegisterDone(): Boolean = onceRegisterDone != false

    fun safeLikedAlbumIds(): List<String> = likedAlbumIds.orEmpty()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(TASK_DAILY_LIKE_TARGET)
}

@Keep
internal data class TaskCenterEnvelope(
    @SerializedName("accounts")
    val accounts: List<AccountTaskProgress>? = emptyList(),
)

internal fun taskCycleKey(nowEpochMs: Long): Long =
    Math.floorDiv(nowEpochMs - TASK_RESET_OFFSET_MS, TASK_DAY_MS)

internal fun secondsUntilNextTaskReset(nowEpochMs: Long): Long {
    val cycle = taskCycleKey(nowEpochMs)
    val nextResetEpochMs = (cycle + 1L) * TASK_DAY_MS + TASK_RESET_OFFSET_MS
    return (nextResetEpochMs - nowEpochMs).coerceAtLeast(0L) / 1000L
}

internal fun formatTaskResetCountdown(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val h = safe / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

internal fun stripSignupPath(rawUrl: String): String {
    val trimmed = rawUrl.trim().trimEnd('/')
    return if (trimmed.endsWith("/signup", ignoreCase = true)) {
        trimmed.substring(0, trimmed.length - "/signup".length).trimEnd('/')
    } else {
        trimmed
    }
}

internal fun officialPrimaryBaseUrl(): String = stripSignupPath(OFFICIAL_SIGNUP_URL)

internal fun officialBackupBaseUrl(): String = stripSignupPath(BACKUP_PUBLISH_URL)

internal fun buildOfficialTaskProfileUrl(
    baseUrl: String,
    username: String?,
): String {
    val root = stripSignupPath(baseUrl)
    val cleanUser = username?.trim().orEmpty()
    if (cleanUser.isEmpty()) return root
    val encoded = URLEncoder.encode(cleanUser, "UTF-8").replace("+", "%20")
    return "$root/user/$encoded"
}

internal fun normalizeTaskProgressForCycle(
    progress: AccountTaskProgress?,
    accountKey: String,
    nowEpochMs: Long,
): AccountTaskProgress {
    val normalizedKey = accountKey.trim()
    val currentCycle = taskCycleKey(nowEpochMs)
    if (progress == null) {
        return AccountTaskProgress(
            accountKey = normalizedKey,
            cycleKey = currentCycle,
            onceRegisterDone = true,
            likedAlbumIds = emptyList(),
        )
    }
    val effectiveAccountKey = progress.accountKey.trim().ifEmpty { normalizedKey }
    val effectiveRegister = progress.onceRegisterDone ?: true
    if (progress.cycleKey != currentCycle) {
        // Cross-cycle reset clears ONLY daily items and likedAlbumIds; ALL one-time flags are preserved.
        return AccountTaskProgress(
            accountKey = effectiveAccountKey,
            cycleKey = currentCycle,
            onceRegisterDone = effectiveRegister,
            onceNicknameDone = progress.onceNicknameDone,
            onceAvatarDone = progress.onceAvatarDone,
            onceUploadExpDone = progress.onceUploadExpDone,
            onceUploadCoinDone = progress.onceUploadCoinDone,
            dailyLoginDone = false,
            likedAlbumIds = emptyList(),
            dailyCommentCountExp = 0,
            dailyReplyCountExp = 0,
            dailyAdCountExp = 0,
            dailyAdCountCoin = 0,
            dailyCommentCountCoin = 0,
            dailyReplyCountCoin = 0,
        )
    }
    return progress.copy(
        accountKey = effectiveAccountKey,
        cycleKey = currentCycle,
        onceRegisterDone = effectiveRegister,
        likedAlbumIds = progress.safeLikedAlbumIds(),
        dailyCommentCountExp = progress.dailyCommentCountExp.coerceIn(0, TASK_DAILY_COMMENT_EXP_TARGET),
        dailyReplyCountExp = progress.dailyReplyCountExp.coerceIn(0, TASK_DAILY_REPLY_EXP_TARGET),
        dailyAdCountExp = progress.dailyAdCountExp.coerceIn(0, TASK_DAILY_AD_EXP_TARGET),
        dailyAdCountCoin = progress.dailyAdCountCoin.coerceIn(0, TASK_DAILY_AD_COIN_TARGET),
        dailyCommentCountCoin = progress.dailyCommentCountCoin.coerceIn(0, TASK_DAILY_COMMENT_COIN_TARGET),
        dailyReplyCountCoin = progress.dailyReplyCountCoin.coerceIn(0, TASK_DAILY_REPLY_COIN_TARGET),
    )
}

internal fun applyTaskDailyLoginSuccess(
    progress: AccountTaskProgress?,
    accountKey: String,
    nowEpochMs: Long,
): AccountTaskProgress {
    val current = normalizeTaskProgressForCycle(progress, accountKey, nowEpochMs)
    // Idempotent: calling again within the same cycle keeps dailyLoginDone = true without double counting.
    return if (current.dailyLoginDone) current else current.copy(dailyLoginDone = true)
}

internal fun applyTaskAlbumLiked(
    progress: AccountTaskProgress?,
    accountKey: String,
    albumId: String,
    nowEpochMs: Long,
): AccountTaskProgress {
    val current = normalizeTaskProgressForCycle(progress, accountKey, nowEpochMs)
    val cleanAlbumId = albumId.trim()
    if (cleanAlbumId.isEmpty()) return current
    val existing = current.safeLikedAlbumIds()
    if (cleanAlbumId in existing || existing.size >= TASK_DAILY_LIKE_TARGET) return current
    return current.copy(likedAlbumIds = existing + cleanAlbumId)
}

internal fun applyTaskCommentPosted(
    progress: AccountTaskProgress?,
    accountKey: String,
    isReply: Boolean,
    nowEpochMs: Long,
): AccountTaskProgress {
    val current = normalizeTaskProgressForCycle(progress, accountKey, nowEpochMs)
    return if (isReply) {
        current.copy(
            dailyReplyCountExp = (current.dailyReplyCountExp + 1).coerceAtMost(TASK_DAILY_REPLY_EXP_TARGET),
            dailyReplyCountCoin = (current.dailyReplyCountCoin + 1).coerceAtMost(TASK_DAILY_REPLY_COIN_TARGET),
        )
    } else {
        current.copy(
            dailyCommentCountExp = (current.dailyCommentCountExp + 1).coerceAtMost(TASK_DAILY_COMMENT_EXP_TARGET),
            dailyCommentCountCoin = (current.dailyCommentCountCoin + 1).coerceAtMost(TASK_DAILY_COMMENT_COIN_TARGET),
        )
    }
}

internal fun applyManualTaskAdjustment(
    progress: AccountTaskProgress?,
    accountKey: String,
    taskId: String,
    delta: Int,
    nowEpochMs: Long,
): AccountTaskProgress {
    val current = normalizeTaskProgressForCycle(progress, accountKey, nowEpochMs)
    return when (taskId) {
        TASK_ID_ONCE_REGISTER -> current.copy(onceRegisterDone = delta > 0)
        TASK_ID_ONCE_NICKNAME -> current.copy(onceNicknameDone = delta > 0)
        TASK_ID_ONCE_AVATAR -> current.copy(onceAvatarDone = delta > 0)
        TASK_ID_ONCE_UPLOAD_EXP -> current.copy(onceUploadExpDone = delta > 0)
        TASK_ID_ONCE_UPLOAD_COIN -> current.copy(onceUploadCoinDone = delta > 0)
        TASK_ID_DAILY_LOGIN -> current.copy(dailyLoginDone = delta > 0)
        TASK_ID_DAILY_AD_EXP -> current.copy(
            dailyAdCountExp = if (delta == 0) 0 else (current.dailyAdCountExp + delta).coerceIn(0, TASK_DAILY_AD_EXP_TARGET),
        )
        TASK_ID_DAILY_AD_COIN -> current.copy(
            dailyAdCountCoin = if (delta == 0) 0 else (current.dailyAdCountCoin + delta).coerceIn(0, TASK_DAILY_AD_COIN_TARGET),
        )
        else -> current
    }
}

internal fun resolveAccountTaskProgress(
    envelope: TaskCenterEnvelope,
    accountKey: String,
    nowEpochMs: Long,
): AccountTaskProgress {
    val normalizedKey = accountKey.trim()
    val raw = envelope.accounts.orEmpty().firstOrNull { it.accountKey == normalizedKey }
    return normalizeTaskProgressForCycle(raw, normalizedKey, nowEpochMs)
}

internal fun upsertAccountTaskProgress(
    envelope: TaskCenterEnvelope,
    updated: AccountTaskProgress,
): TaskCenterEnvelope {
    val key = updated.accountKey.trim()
    if (key.isEmpty()) return envelope
    val others = envelope.accounts.orEmpty().filterNot { it.accountKey == key }
    return TaskCenterEnvelope(accounts = others + updated.copy(accountKey = key))
}

internal interface TaskCenterPersistence {
    fun load(): TaskCenterEnvelope
    fun save(envelope: TaskCenterEnvelope)
}

internal class SharedPreferencesTaskCenterPersistence(
    context: Context,
    private val gson: Gson = Gson(),
) : TaskCenterPersistence {
    private val preferences = context.applicationContext.getSharedPreferences(
        TASK_CENTER_PREFS,
        Context.MODE_PRIVATE,
    )

    override fun load(): TaskCenterEnvelope {
        val raw = preferences.getString(TASK_CENTER_JSON_KEY, null) ?: return TaskCenterEnvelope()
        return runCatching {
            gson.fromJson(raw, TaskCenterEnvelope::class.java) ?: TaskCenterEnvelope()
        }.getOrDefault(TaskCenterEnvelope())
    }

    override fun save(envelope: TaskCenterEnvelope) {
        val json = gson.toJson(envelope)
        preferences.edit(commit = true) { putString(TASK_CENTER_JSON_KEY, json) }
    }
}

internal class TaskCenterStore internal constructor(
    private val persistence: TaskCenterPersistence,
) {
    private val lock = Any()
    private val _envelope = MutableStateFlow(persistence.load())
    val envelope: StateFlow<TaskCenterEnvelope> = _envelope.asStateFlow()

    suspend fun recordDailyLogin(
        accountKey: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AccountTaskProgress = updateAccount(accountKey, nowEpochMs) { existing ->
        applyTaskDailyLoginSuccess(existing, accountKey, nowEpochMs)
    }

    suspend fun recordAlbumLiked(
        accountKey: String,
        albumId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AccountTaskProgress = updateAccount(accountKey, nowEpochMs) { existing ->
        applyTaskAlbumLiked(existing, accountKey, albumId, nowEpochMs)
    }

    suspend fun recordCommentPosted(
        accountKey: String,
        isReply: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AccountTaskProgress = updateAccount(accountKey, nowEpochMs) { existing ->
        applyTaskCommentPosted(existing, accountKey, isReply, nowEpochMs)
    }

    suspend fun adjustManualTask(
        accountKey: String,
        taskId: String,
        delta: Int,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AccountTaskProgress = updateAccount(accountKey, nowEpochMs) { existing ->
        applyManualTaskAdjustment(existing, accountKey, taskId, delta, nowEpochMs)
    }

    suspend fun ensureCurrentCycle(
        accountKey: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AccountTaskProgress = updateAccount(accountKey, nowEpochMs) { existing ->
        normalizeTaskProgressForCycle(existing, accountKey, nowEpochMs)
    }

    private suspend fun updateAccount(
        accountKey: String,
        nowEpochMs: Long,
        transform: (AccountTaskProgress?) -> AccountTaskProgress,
    ): AccountTaskProgress = withContext(Dispatchers.IO) {
        val normalizedKey = accountKey.trim()
        if (normalizedKey.isEmpty()) {
            return@withContext normalizeTaskProgressForCycle(null, "", nowEpochMs)
        }
        synchronized(lock) {
            val currentEnvelope = _envelope.value
            val existing = currentEnvelope.accounts.orEmpty().firstOrNull { it.accountKey == normalizedKey }
            val updated = transform(existing)
            if (existing != updated) {
                val nextEnvelope = upsertAccountTaskProgress(currentEnvelope, updated)
                persistence.save(nextEnvelope)
                _envelope.value = nextEnvelope
            }
            updated
        }
    }

    companion object {
        @Volatile
        private var instance: TaskCenterStore? = null

        fun get(context: Context): TaskCenterStore = instance ?: synchronized(this) {
            instance ?: TaskCenterStore(SharedPreferencesTaskCenterPersistence(context.applicationContext))
                .also { instance = it }
        }
    }
}
