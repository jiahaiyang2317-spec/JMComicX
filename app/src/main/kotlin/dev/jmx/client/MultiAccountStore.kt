package dev.jmx.client

import android.content.SharedPreferences
import androidx.annotation.Keep
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import dev.jmx.client.core.session.PersistentCookieStore
import java.security.MessageDigest
import java.util.Locale

internal const val MAX_SAVED_ACCOUNTS = 10
internal const val OFFICIAL_SIGNUP_URL = "https://18comic.vip/signup"
internal const val BACKUP_PUBLISH_URL = "https://jmcomicgo.org"

internal const val MULTI_ACCOUNT_PREFERENCES = "jmx_multi_accounts_v1"
private const val MULTI_ACCOUNT_ENVELOPE_KEY = "envelope_json"

/**
 * Lightweight vault abstraction so pure JVM unit tests can inject an in-memory fake
 * without touching AndroidKeyStore.
 */
internal interface AccountCredentialVault {
    fun load(accountKey: String): AccountCredentials?
    fun has(accountKey: String): Boolean
    fun save(accountKey: String, credentials: AccountCredentials): Boolean
    fun remove(accountKey: String)
}

internal interface MultiAccountStateStore {
    fun load(): MultiAccountEnvelope
    fun save(envelope: MultiAccountEnvelope): Boolean
}

@Keep
internal data class StoredAccountSnapshot(
    @SerializedName("account_key")
    val accountKey: String = "",
    @SerializedName("profile")
    val profile: AccountProfile? = null,
    @SerializedName("cookies")
    val cookies: List<PersistentCookieStore.PersistedCookie> = emptyList(),
    @SerializedName("session_endpoint")
    val sessionEndpoint: String? = null,
    @SerializedName("custom_avatar_file")
    val customAvatarFileName: String? = null,
    @SerializedName("last_used_at_ms")
    val lastUsedAtMs: Long = 0L,
)

@Keep
internal data class MultiAccountEnvelope(
    @SerializedName("active_account_key")
    val activeAccountKey: String? = null,
    @SerializedName("accounts")
    val accounts: List<StoredAccountSnapshot> = emptyList(),
    @SerializedName("migration_complete")
    val migrationComplete: Boolean = false,
)

internal data class MultiAccountUpsertResult(
    val envelope: MultiAccountEnvelope,
    val resolvedAccountKey: String,
    val supersededKeys: List<String>,
    val evictedAccounts: List<StoredAccountSnapshot>,
)

internal data class AccountRemovalResult(
    val envelope: MultiAccountEnvelope,
    val removed: StoredAccountSnapshot?,
    val wasActive: Boolean,
)

/**
 * Stable key for saved accounts: prefers numeric [AccountProfile.id], falls back to lowercased username.
 */
internal fun stableAccountKey(profile: AccountProfile): String {
    val id = profile.id
    return if (id != null && id > 0) {
        "id:$id"
    } else {
        "user:${profile.username.trim().lowercase(Locale.ROOT)}"
    }
}

internal fun safeAccountAvatarHash(accountKey: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(accountKey.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { byte -> "%02x".format(byte) }
}

internal fun matchesAccountProfile(
    existing: AccountProfile?,
    candidate: AccountProfile,
): Boolean {
    if (existing == null) return false
    val existingId = existing.id?.takeIf { it > 0 }
    val candidateId = candidate.id?.takeIf { it > 0 }
    if (existingId != null && candidateId != null) {
        return existingId == candidateId
    }
    val existingUser = existing.username.trim().lowercase(Locale.ROOT)
    val candidateUser = candidate.username.trim().lowercase(Locale.ROOT)
    return existingUser.isNotEmpty() && existingUser == candidateUser
}

internal fun isAvatarFileReferenced(
    fileName: String?,
    accounts: List<StoredAccountSnapshot>,
): Boolean {
    val target = fileName?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    return accounts.any { it.customAvatarFileName == target }
}

internal fun hasLiveAvsCookie(
    cookies: List<PersistentCookieStore.PersistedCookie>,
    nowMillis: Long,
): Boolean = cookies.any { it.name.equals("AVS", ignoreCase = true) && it.expiresAt >= nowMillis && it.value.isNotBlank() }

/**
 * Inserts or updates an account snapshot with strict deduplication:
 * - Matches by non-null positive `profile.id` first; falls back to case-insensitive `username`.
 * - Enforces [maxAccounts] by evicting least-recently-used non-active accounts.
 */
internal fun upsertAccountSnapshot(
    envelope: MultiAccountEnvelope,
    incoming: StoredAccountSnapshot,
    makeActive: Boolean,
    maxAccounts: Int = MAX_SAVED_ACCOUNTS,
    protectedAccountKey: String? = null,
): MultiAccountUpsertResult {
    val incomingProfile = incoming.profile
    val resolvedKey = incomingProfile?.let(::stableAccountKey)
        ?: incoming.accountKey.trim()
    val matched = if (incomingProfile != null) {
        envelope.accounts.filter {
            it.accountKey == resolvedKey || matchesAccountProfile(it.profile, incomingProfile)
        }
    } else {
        envelope.accounts.filter { it.accountKey == resolvedKey }
    }
    val previousBest = matched.maxByOrNull { it.lastUsedAtMs }
    val supersededKeys = matched.map { it.accountKey }.filter { it != resolvedKey }.distinct()
    val merged = incoming.copy(
        accountKey = resolvedKey,
        customAvatarFileName = incoming.customAvatarFileName ?: previousBest?.customAvatarFileName,
        sessionEndpoint = incoming.sessionEndpoint ?: previousBest?.sessionEndpoint,
    )
    val withoutMatched = envelope.accounts.filterNot { existing ->
        matched.any { it.accountKey == existing.accountKey }
    }
    val combined = (listOf(merged) + withoutMatched).sortedByDescending { it.lastUsedAtMs }
    val targetActiveKey = when {
        makeActive -> resolvedKey
        envelope.activeAccountKey != null && envelope.activeAccountKey in supersededKeys -> resolvedKey
        else -> envelope.activeAccountKey
    }
    val safeMax = maxAccounts.coerceAtLeast(1)
    val evicted = mutableListOf<StoredAccountSnapshot>()
    val retained = combined.toMutableList()
    while (retained.size > safeMax) {
        val candidate = retained
            .filter { it.accountKey != targetActiveKey && it.accountKey != resolvedKey && it.accountKey != protectedAccountKey }
            .minByOrNull { it.lastUsedAtMs }
            ?: retained.filter { it.accountKey != targetActiveKey }.minByOrNull { it.lastUsedAtMs }
            ?: break
        retained.removeAll { it.accountKey == candidate.accountKey }
        evicted += candidate
    }
    return MultiAccountUpsertResult(
        envelope = envelope.copy(
            activeAccountKey = targetActiveKey,
            accounts = retained.sortedByDescending { it.lastUsedAtMs },
        ),
        resolvedAccountKey = resolvedKey,
        supersededKeys = supersededKeys,
        evictedAccounts = evicted,
    )
}

internal fun removeAccountSnapshot(
    envelope: MultiAccountEnvelope,
    accountKey: String,
): AccountRemovalResult {
    val target = envelope.accounts.firstOrNull { it.accountKey == accountKey }
        ?: return AccountRemovalResult(envelope = envelope, removed = null, wasActive = false)
    val remaining = envelope.accounts.filterNot { it.accountKey == accountKey }
    val wasActive = envelope.activeAccountKey == accountKey
    return AccountRemovalResult(
        envelope = envelope.copy(
            activeAccountKey = if (wasActive) null else envelope.activeAccountKey,
            accounts = remaining,
        ),
        removed = target,
        wasActive = wasActive,
    )
}

internal class SharedPreferencesMultiAccountStateStore(
    private val preferences: SharedPreferences,
    private val gson: Gson = Gson(),
) : MultiAccountStateStore {
    override fun load(): MultiAccountEnvelope {
        val raw = preferences.getString(MULTI_ACCOUNT_ENVELOPE_KEY, null) ?: return MultiAccountEnvelope()
        return runCatching {
            gson.fromJson(raw, MultiAccountEnvelope::class.java) ?: MultiAccountEnvelope()
        }.getOrDefault(MultiAccountEnvelope())
    }

    override fun save(envelope: MultiAccountEnvelope): Boolean = runCatching {
        val json = gson.toJson(envelope)
        preferences.edit(commit = true) { putString(MULTI_ACCOUNT_ENVELOPE_KEY, json) }
        true
    }.getOrDefault(false)
}
