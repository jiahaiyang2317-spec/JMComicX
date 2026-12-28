package dev.jmx.client

import android.content.Context
import androidx.annotation.Keep
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.github.houbb.opencc4j.util.ZhConverterUtil
import dev.jmx.client.core.api.UserProfile
import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.runtime.JmxCore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Keep
internal data class AccountProfile(
    @SerializedName("id")
    val id: Int?,
    @SerializedName("username")
    val username: String,
    @SerializedName("email")
    val email: String?,
    @SerializedName("avatar")
    val avatar: String?,
    @SerializedName("level")
    val level: Int?,
    @SerializedName("levelName")
    val levelName: String?,
    @SerializedName("currentLevelExp")
    val currentLevelExp: Int?,
    @SerializedName("nextLevelExp")
    val nextLevelExp: Int?,
    @SerializedName("expPercent")
    val expPercent: Double?,
    @SerializedName("currentFavoriteCount")
    val currentFavoriteCount: Int?,
    @SerializedName("maxFavoriteCount")
    val maxFavoriteCount: Int?,
    @SerializedName("coin")
    val coin: Int?,
)

internal class AccountRepository(
    context: Context,
    private val core: JmxCore,
    private val gson: Gson = Gson(),
    credentialVault: AccountCredentialVault? = null,
    multiAccountStore: MultiAccountStateStore? = null,
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(
        ACCOUNT_PREFERENCES,
        Context.MODE_PRIVATE,
    )
    private val settingsPreferences = appContext.getSharedPreferences(
        SETTINGS_PREFERENCES,
        Context.MODE_PRIVATE,
    )
    private val credentialStore = SecureCredentialStore(appContext, gson)
    private val vault: AccountCredentialVault = credentialVault ?: credentialStore
    private val stateStore: MultiAccountStateStore = multiAccountStore ?: SharedPreferencesMultiAccountStateStore(
        appContext.getSharedPreferences(MULTI_ACCOUNT_PREFERENCES, Context.MODE_PRIVATE),
        gson,
    )
    private val authenticationGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val recoveryGuard = SessionRecoveryGuard()

    private val coordinator = MultiAccountSessionCoordinator(
        stateStore = stateStore,
        credentialVault = vault,
        readLiveCookies = { core.sessionManager.cookies() },
        readLiveSessionEndpoint = { core.endpointManager.sessionEndpoint()?.toString() },
        applyLiveSession = { cookies, sessionEndpoint ->
            core.sessionManager.replaceCookies(cookies)
            if (!sessionEndpoint.isNullOrBlank()) {
                val applied = core.endpointManager.useSessionEndpoint(sessionEndpoint)
                if (applied is JmxResult.Failure) {
                    core.endpointManager.clearSessionEndpoint()
                }
            } else {
                core.endpointManager.clearSessionEndpoint()
            }
        },
        clearLiveSession = { core.userApi.logout() },
        bumpSessionGeneration = { authenticationGeneration.incrementAndGet() },
        currentGeneration = { authenticationGeneration.get() },
        persistActiveProfile = { profile, lastUser ->
            if (profile != null) {
                preferences.edit {
                    putString(ACCOUNT_PROFILE_KEY, gson.toJson(profile))
                    if (!lastUser.isNullOrBlank()) {
                        putString(ACCOUNT_LAST_USERNAME_KEY, lastUser)
                    }
                }
            } else {
                preferences.edit { remove(ACCOUNT_PROFILE_KEY) }
            }
        },
        deleteOrphanAvatar = { fileName ->
            runCatching {
                val safeName = fileName.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') }
                    ?: return@runCatching
                val file = File(appContext.filesDir, safeName)
                if (file.isFile && file.exists()) file.delete()
            }
        },
    )

    private fun ensureLegacyMigrated() {
        runCatching {
            val env = stateStore.load()
            if (env.migrationComplete) return
            val legacyProfile = cachedProfile()
            val legacyCreds = runCatching { credentialStore.load() }.getOrNull()
            val legacyAvatar = settingsPreferences.getString(LEGACY_GLOBAL_AVATAR_KEY, null)
                ?.takeIf { it.isNotBlank() }
            coordinator.migrateLegacyIfNeeded(
                legacyProfile = legacyProfile,
                legacyCredentials = legacyCreds,
                legacyAvatarFileName = legacyAvatar,
            )
        }
    }

    /**
     * 冷启动时立即可用的登录态（同步、不触碰 AndroidKeyStore）。
     */
    fun restore(): AccountProfile? {
        val env = stateStore.load()
        if (env.migrationComplete) {
            val active = coordinator.activeAccount() ?: return null
            if (!core.sessionManager.hasAvs() && !coordinator.hasCredentialsForActive()) return null
            return active.profile
        }
        if (!core.sessionManager.hasAvs() && !credentialStore.hasCredentials()) return null
        return cachedProfile()
    }

    /** 本地是否留有可静默重登的凭据。 */
    fun hasStoredCredentials(): Boolean {
        val env = stateStore.load()
        return if (env.migrationComplete) {
            coordinator.hasCredentialsForActive()
        } else {
            credentialStore.hasCredentials()
        }
    }

    fun savedAccounts(): List<StoredAccountSnapshot> = coordinator.listAccounts()

    fun activeAccountKey(): String? = coordinator.activeAccountKey()

    fun currentCustomAvatarFileName(): String? {
        val env = stateStore.load()
        if (env.migrationComplete) {
            return if (env.activeAccountKey != null) {
                coordinator.activeAccount()?.customAvatarFileName
            } else {
                settingsPreferences.getString(LOGGED_OUT_AVATAR_KEY, null)?.takeIf { it.isNotBlank() }
            }
        }
        return settingsPreferences.getString(LEGACY_GLOBAL_AVATAR_KEY, null)?.takeIf { it.isNotBlank() }
    }

    fun updateCustomAvatarFileName(fileName: String?) {
        val normalized = fileName?.takeIf { it.isNotBlank() }
        val env = stateStore.load()
        if (env.activeAccountKey != null) {
            coordinator.updateActiveCustomAvatar(normalized)
        } else {
            val targetKey = if (env.migrationComplete) LOGGED_OUT_AVATAR_KEY else LEGACY_GLOBAL_AVATAR_KEY
            settingsPreferences.edit {
                if (normalized == null) remove(targetKey)
                else putString(targetKey, normalized)
            }
        }
    }

    private fun cachedProfile(): AccountProfile? {
        val encoded = preferences.getString(ACCOUNT_PROFILE_KEY, null) ?: return null
        return runCatching { gson.fromJson(encoded, AccountProfile::class.java) }
            .getOrNull()
            ?.takeIf { it.username.isNotBlank() }
    }

    fun lastUsername(): String = preferences.getString(ACCOUNT_LAST_USERNAME_KEY, "").orEmpty()

    fun update(profile: AccountProfile) {
        coordinator.updateActiveProfile(profile)
    }

    private suspend fun authenticateViaCore(
        username: String,
        password: String,
    ): JmxResult<AuthenticatedSessionPayload> = withContext(Dispatchers.IO) {
        core.initializer.initialize()
        when (val result = core.userApi.authenticateIsolated(username, password)) {
            is JmxResult.Failure -> result
            is JmxResult.Success -> {
                val profile = result.value.session.profile?.toAccountProfile()
                    ?: return@withContext JmxResult.Failure(JmxError.Schema("登录成功但响应缺少用户资料"))
                JmxResult.Success(
                    AuthenticatedSessionPayload(
                        profile = profile,
                        cookies = result.value.cookies,
                        sessionEndpoint = result.value.sessionEndpoint,
                    ),
                )
            }
        }
    }

    suspend fun login(username: String, password: String): JmxResult<AccountProfile> =
        withContext(Dispatchers.IO) {
            ensureLegacyMigrated()
            coordinator.loginAndActivate(
                username = username,
                password = password,
                authenticate = ::authenticateViaCore,
            )
        }

    suspend fun switchToAccount(accountKey: String): SwitchAccountResult =
        withContext(Dispatchers.IO) {
            ensureLegacyMigrated()
            coordinator.switchToAccount(
                targetAccountKey = accountKey,
                authenticate = ::authenticateViaCore,
            )
        }

    suspend fun removeAccount(accountKey: String): LogoutResult =
        withContext(Dispatchers.IO) {
            ensureLegacyMigrated()
            val result = coordinator.removeAccount(
                targetAccountKey = accountKey,
                authenticate = ::authenticateViaCore,
            )
            if (result.nextProfile == null && coordinator.listAccounts().isEmpty()) {
                credentialStore.clear()
            }
            result
        }

    suspend fun logoutCurrent(): LogoutResult = withContext(Dispatchers.IO) {
        ensureLegacyMigrated()
        val activeKey = coordinator.activeAccountKey()
        if (activeKey == null) {
            core.userApi.logout()
            credentialStore.clear()
            authenticationGeneration.incrementAndGet()
            preferences.edit { remove(ACCOUNT_PROFILE_KEY) }
            return@withContext LogoutResult(
                exitedUsername = null,
                nextProfile = null,
                nextAvatarFileName = null,
                nextAccountKey = null,
            )
        }
        removeAccount(activeKey)
    }

    /**
     * 拉起一个真正可用的会话，并返回登录态资料。
     * 冷启动时会在 IO 线程安全完成老单账号数据迁移。
     */
    suspend fun restoreSession(): AccountProfile? = withContext(Dispatchers.IO) {
        ensureLegacyMigrated()
        val expectedGeneration = authenticationGeneration.get()
        if (core.sessionManager.hasAvs()) return@withContext restore()
        coordinator.getAuthenticationMutex().withLock {
            if (authenticationGeneration.get() != expectedGeneration || core.sessionManager.hasAvs()) {
                return@withLock restore()
            }
            coordinator.recoverActiveSessionLocked(expectedGeneration, ::authenticateViaCore)
            restore()
        }
    }

    /**
     * 执行 [block]，若失败原因是会话失效则使用当前活跃账号凭据重登，
     * 并将续签后的新 AVS 与 sessionEndpoint 同步回写多账号快照。
     */
    suspend fun <T> withSessionRecovery(
        treatEmptyDataAsSessionLoss: Boolean = false,
        allowRecovery: () -> Boolean = { true },
        block: suspend () -> JmxResult<T>,
    ): JmxResult<T> = boundedSessionRequest(
        generation = authenticationGeneration::get,
        mutex = coordinator.getAuthenticationMutex(),
        guard = recoveryGuard,
        recover = { expected ->
            withContext(Dispatchers.IO) { ensureLegacyMigrated() }
            coordinator.recoverActiveSessionLocked(expected, ::authenticateViaCore)
        },
        treatEmptyDataAsSessionLoss = treatEmptyDataAsSessionLoss,
        allowRecovery = allowRecovery,
        block = block,
    )

    fun logout() {
        ensureLegacyMigrated()
        val activeKey = coordinator.activeAccountKey()
        if (activeKey != null) {
            val env = stateStore.load()
            val removal = removeAccountSnapshot(env, activeKey)
            stateStore.save(removal.envelope)
            vault.remove(activeKey)
            if (removal.removed != null && !isAvatarFileReferenced(removal.removed.customAvatarFileName, removal.envelope.accounts)) {
                removal.removed.customAvatarFileName?.let { fileName ->
                    runCatching {
                        val file = File(appContext.filesDir, fileName)
                        if (file.isFile && file.exists()) file.delete()
                    }
                }
            }
        }
        core.userApi.logout()
        credentialStore.clear()
        authenticationGeneration.incrementAndGet()
        preferences.edit { remove(ACCOUNT_PROFILE_KEY) }
    }
}

private const val LEGACY_GLOBAL_AVATAR_KEY = "custom_avatar_file_name"
private const val LOGGED_OUT_AVATAR_KEY = "logged_out_custom_avatar_file_name"

internal fun JmxError.requiresSessionRecovery(): Boolean = when (this) {
    is JmxError.Http -> code == 401
    is JmxError.Api -> code == 401
    else -> false
}

internal fun resolveUserAvatarUrl(imageHost: String, avatar: String?): String? {
    val source = avatar?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (source.startsWith("https://") || source.startsWith("http://")) return source
    return "${imageHost.trimEnd('/')}/media/users/${source.trimStart('/')}"
}

internal fun accountProgress(current: Int?, maximum: Int?, percent: Double? = null): Float {
    val reported = percent?.takeIf { it.isFinite() && it >= 0.0 }?.let {
        if (it > 1.0) it / 100.0 else it
    }
    return (reported ?: if (current != null && maximum != null && maximum > 0) {
        current.toDouble() / maximum
    } else {
        0.0
    }).toFloat().coerceIn(0f, 1f)
}

private fun UserProfile.toAccountProfile(): AccountProfile? {
    val safeUsername = username?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return AccountProfile(
        id = id,
        username = safeUsername,
        email = email,
        avatar = avatar,
        level = level,
        levelName = levelName?.let { runCatching { ZhConverterUtil.toSimple(it) }.getOrDefault(it) },
        currentLevelExp = currentLevelExp,
        nextLevelExp = nextLevelExp,
        expPercent = expPercent,
        currentFavoriteCount = currentFavoriteCount,
        maxFavoriteCount = maxFavoriteCount,
        coin = coin,
    )
}

private const val ACCOUNT_PREFERENCES = "jmx_account"
private const val ACCOUNT_PROFILE_KEY = "profile"
private const val ACCOUNT_LAST_USERNAME_KEY = "last_username"
