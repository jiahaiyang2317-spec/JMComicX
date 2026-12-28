package dev.jmx.client

import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.session.PersistentCookieStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie

internal data class AuthenticatedSessionPayload(
    val profile: AccountProfile,
    val cookies: List<Cookie>,
    val sessionEndpoint: String?,
)

internal sealed interface SwitchAccountResult {
    data class Switched(
        val profile: AccountProfile,
        val customAvatarFileName: String?,
        val reloggedIn: Boolean,
    ) : SwitchAccountResult

    data class NeedsReLogin(
        val accountKey: String,
        val username: String,
        val failure: JmxResult.Failure,
    ) : SwitchAccountResult

    data class Missing(val accountKey: String) : SwitchAccountResult
}

internal data class LogoutResult(
    val exitedUsername: String?,
    val nextProfile: AccountProfile?,
    val nextAvatarFileName: String?,
    val nextAccountKey: String?,
)

/**
 * Pure JVM-testable coordinator for atomic multi-account hot-switching, safe migration,
 * isolated add-account login, 401 snapshot sync, and non-resurrecting logout fallback.
 *
 * Locking contract:
 * - Network calls (`authenticate`) run ONLY under [authenticationMutex] — NEVER inside `synchronized(identityLock)`.
 * - Local snapshot commits, generation bumps, cookie swaps, and sessionEndpoint updates run atomically
 *   under `synchronized(identityLock)` with generation re-checks.
 */
internal class MultiAccountSessionCoordinator(
    private val stateStore: MultiAccountStateStore,
    private val credentialVault: AccountCredentialVault,
    private val readLiveCookies: () -> List<Cookie>,
    private val readLiveSessionEndpoint: () -> String?,
    private val applyLiveSession: (cookies: List<Cookie>, sessionEndpoint: String?) -> Unit,
    private val clearLiveSession: () -> Unit,
    private val bumpSessionGeneration: () -> Unit,
    private val currentGeneration: () -> Long,
    private val persistActiveProfile: (AccountProfile?, String?) -> Unit,
    private val deleteOrphanAvatar: (String) -> Unit = {},
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val authenticationMutex = Mutex()
    private val identityLock = Any()

    fun migrateLegacyIfNeeded(
        legacyProfile: AccountProfile?,
        legacyCredentials: AccountCredentials?,
        legacyAvatarFileName: String?,
    ) = synchronized(identityLock) {
        runCatching {
            val current = stateStore.load()
            if (current.migrationComplete) return@synchronized
            if (legacyProfile == null) {
                stateStore.save(current.copy(migrationComplete = true))
                return@synchronized
            }
            val key = stableAccountKey(legacyProfile)
            // Persist encrypted credential slot FIRST; never delete legacy credential before success!
            val credOk = if (legacyCredentials != null) {
                credentialVault.save(key, legacyCredentials)
            } else {
                true
            }
            if (!credOk) return@synchronized
            val snapshot = StoredAccountSnapshot(
                accountKey = key,
                profile = legacyProfile,
                cookies = readLiveCookies().map(PersistentCookieStore.PersistedCookie::fromCookie),
                sessionEndpoint = readLiveSessionEndpoint(),
                customAvatarFileName = legacyAvatarFileName?.takeIf { it.isNotBlank() },
                lastUsedAtMs = nowMillis(),
            )
            val upserted = upsertAccountSnapshot(
                envelope = current,
                incoming = snapshot,
                makeActive = true,
            )
            // Write migrationComplete=true ONLY after new multi-account snapshot persisted cleanly.
            val saved = stateStore.save(upserted.envelope.copy(migrationComplete = true))
            if (saved) {
                cleanupSupersededAndEvicted(upserted)
            }
        }
    }

    fun listAccounts(): List<StoredAccountSnapshot> = synchronized(identityLock) {
        stateStore.load().accounts.sortedByDescending { it.lastUsedAtMs }
    }

    fun activeAccount(): StoredAccountSnapshot? = synchronized(identityLock) {
        val env = stateStore.load()
        val key = env.activeAccountKey ?: return@synchronized null
        env.accounts.firstOrNull { it.accountKey == key }
    }

    fun activeAccountKey(): String? = synchronized(identityLock) {
        stateStore.load().activeAccountKey
    }

    fun hasCredentialsForActive(): Boolean = synchronized(identityLock) {
        val key = stateStore.load().activeAccountKey ?: return@synchronized false
        credentialVault.has(key)
    }

    fun loadCredentialsForActive(): AccountCredentials? = synchronized(identityLock) {
        val key = stateStore.load().activeAccountKey ?: return@synchronized null
        credentialVault.load(key)
    }

    fun updateActiveProfile(profile: AccountProfile) = synchronized(identityLock) {
        val env = stateStore.load()
        val key = env.activeAccountKey ?: stableAccountKey(profile)
        val existing = env.accounts.firstOrNull { it.accountKey == key }
        val updatedSnapshot = StoredAccountSnapshot(
            accountKey = key,
            profile = profile,
            cookies = readLiveCookies().map(PersistentCookieStore.PersistedCookie::fromCookie),
            sessionEndpoint = readLiveSessionEndpoint(),
            customAvatarFileName = existing?.customAvatarFileName,
            lastUsedAtMs = existing?.lastUsedAtMs ?: nowMillis(),
        )
        val upserted = upsertAccountSnapshot(env, updatedSnapshot, makeActive = true)
        stateStore.save(upserted.envelope)
        persistActiveProfile(profile, profile.username)
        cleanupSupersededAndEvicted(upserted)
    }

    fun updateActiveCustomAvatar(fileName: String?) = synchronized(identityLock) {
        val env = stateStore.load()
        val activeKey = env.activeAccountKey ?: return@synchronized
        val existing = env.accounts.firstOrNull { it.accountKey == activeKey } ?: return@synchronized
        val previousAvatar = existing.customAvatarFileName
        val normalized = fileName?.takeIf { it.isNotBlank() }
        val updated = existing.copy(customAvatarFileName = normalized)
        val upserted = upsertAccountSnapshot(env, updated, makeActive = true)
        if (stateStore.save(upserted.envelope) && previousAvatar != null && previousAvatar != normalized) {
            if (!isAvatarFileReferenced(previousAvatar, upserted.envelope.accounts)) {
                deleteOrphanAvatar(previousAvatar)
            }
        }
    }

    fun snapshotCurrentSessionLocked() {
        val env = stateStore.load()
        val activeKey = env.activeAccountKey ?: return
        val existing = env.accounts.firstOrNull { it.accountKey == activeKey } ?: return
        val refreshed = existing.copy(
            cookies = readLiveCookies().map(PersistentCookieStore.PersistedCookie::fromCookie),
            sessionEndpoint = readLiveSessionEndpoint() ?: existing.sessionEndpoint,
        )
        val upserted = upsertAccountSnapshot(env, refreshed, makeActive = true)
        stateStore.save(upserted.envelope)
    }

    /**
     * Authenticates a new or existing account without touching the currently active session
     * until authentication succeeds. On failure or cancellation, active account stays intact.
     */
    suspend fun loginAndActivate(
        username: String,
        password: String,
        authenticate: suspend (String, String) -> JmxResult<AuthenticatedSessionPayload>,
        expectedGeneration: Long? = null,
    ): JmxResult<AccountProfile> = authenticationMutex.withLock {
        val startGeneration = expectedGeneration ?: currentGeneration()
        val authResult = authenticate(username.trim(), password)
        when (authResult) {
            is JmxResult.Failure -> authResult
            is JmxResult.Success -> {
                val payload = authResult.value
                synchronized(identityLock) {
                    if (currentGeneration() != startGeneration) {
                        return@synchronized JmxResult.Failure(JmxError.Api(401, "账号操作已取消，请重新登录"))
                    }
                    // Save previous active account's latest cookies & endpoint before swapping.
                    snapshotCurrentSessionLocked()
                    val envAfterSnapshot = stateStore.load()
                    val newKey = stableAccountKey(payload.profile)
                    val upserted = upsertAccountSnapshot(
                        envelope = envAfterSnapshot,
                        incoming = StoredAccountSnapshot(
                            accountKey = newKey,
                            profile = payload.profile,
                            cookies = payload.cookies.map(PersistentCookieStore.PersistedCookie::fromCookie),
                            sessionEndpoint = payload.sessionEndpoint,
                            customAvatarFileName = null,
                            lastUsedAtMs = nowMillis(),
                        ),
                        makeActive = true,
                    )
                    credentialVault.save(newKey, AccountCredentials(username.trim(), password))
                    stateStore.save(upserted.envelope)
                    applyLiveSession(payload.cookies, payload.sessionEndpoint)
                    persistActiveProfile(payload.profile, username.trim())
                    bumpSessionGeneration()
                    cleanupSupersededAndEvicted(upserted)
                    JmxResult.Success(payload.profile)
                }
            }
        }
    }

    /**
     * Switches cleanly to [targetAccountKey]:
     * - If target has a live AVS cookie, swaps atomically under [identityLock].
     * - If target lacks AVS, keeps the current account online while attempting isolated re-login.
     *   If re-login fails, current account remains 100% intact (zero half-broken state).
     */
    suspend fun switchToAccount(
        targetAccountKey: String,
        authenticate: suspend (String, String) -> JmxResult<AuthenticatedSessionPayload>,
    ): SwitchAccountResult = authenticationMutex.withLock {
        val startGeneration = currentGeneration()
        val target = synchronized(identityLock) {
            snapshotCurrentSessionLocked()
            stateStore.load().accounts.firstOrNull { it.accountKey == targetAccountKey }
        } ?: return@withLock SwitchAccountResult.Missing(targetAccountKey)

        if (synchronized(identityLock) { stateStore.load().activeAccountKey == targetAccountKey }) {
            val profile = target.profile
            if (profile != null && hasLiveAvsCookie(target.cookies, nowMillis())) {
                return@withLock SwitchAccountResult.Switched(
                    profile = profile,
                    customAvatarFileName = target.customAvatarFileName,
                    reloggedIn = false,
                )
            }
        }

        if (target.profile != null && hasLiveAvsCookie(target.cookies, nowMillis())) {
            val restoredCookies = target.cookies.mapNotNull { it.toCookie() }
            if (restoredCookies.any { it.name.equals("AVS", ignoreCase = true) }) {
                synchronized(identityLock) {
                    if (currentGeneration() != startGeneration) {
                        return@synchronized SwitchAccountResult.Missing(targetAccountKey)
                    }
                    snapshotCurrentSessionLocked()
                    val env = stateStore.load()
                    val refreshed = target.copy(lastUsedAtMs = nowMillis())
                    val upserted = upsertAccountSnapshot(env, refreshed, makeActive = true)
                    stateStore.save(upserted.envelope)
                    applyLiveSession(restoredCookies, target.sessionEndpoint)
                    persistActiveProfile(target.profile, target.profile.username)
                    bumpSessionGeneration()
                    cleanupSupersededAndEvicted(upserted)
                    SwitchAccountResult.Switched(
                        profile = target.profile,
                        customAvatarFileName = target.customAvatarFileName,
                        reloggedIn = false,
                    )
                }.also { return@withLock it }
            }
        }

        // Target lacks a valid AVS cookie: keep current account online during isolated re-login.
        val creds = credentialVault.load(target.accountKey)
            ?: return@withLock SwitchAccountResult.NeedsReLogin(
                accountKey = target.accountKey,
                username = target.profile?.username.orEmpty(),
                failure = JmxResult.Failure(JmxError.Api(401, "会话已过期且缺少本地凭据")),
            )

        when (val relogin = authenticate(creds.username, creds.password)) {
            is JmxResult.Failure -> SwitchAccountResult.NeedsReLogin(
                accountKey = target.accountKey,
                username = target.profile?.username ?: creds.username,
                failure = relogin,
            )
            is JmxResult.Success -> {
                val payload = relogin.value
                synchronized(identityLock) {
                    if (currentGeneration() != startGeneration) {
                        return@synchronized SwitchAccountResult.NeedsReLogin(
                            accountKey = target.accountKey,
                            username = target.profile?.username ?: creds.username,
                            failure = JmxResult.Failure(JmxError.Api(401, "账号切换已取消")),
                        )
                    }
                    snapshotCurrentSessionLocked()
                    val env = stateStore.load()
                    val resolvedKey = stableAccountKey(payload.profile)
                    val upserted = upsertAccountSnapshot(
                        envelope = env,
                        incoming = StoredAccountSnapshot(
                            accountKey = resolvedKey,
                            profile = payload.profile,
                            cookies = payload.cookies.map(PersistentCookieStore.PersistedCookie::fromCookie),
                            sessionEndpoint = payload.sessionEndpoint,
                            customAvatarFileName = target.customAvatarFileName,
                            lastUsedAtMs = nowMillis(),
                        ),
                        makeActive = true,
                    )
                    credentialVault.save(resolvedKey, creds)
                    stateStore.save(upserted.envelope)
                    applyLiveSession(payload.cookies, payload.sessionEndpoint)
                    persistActiveProfile(payload.profile, creds.username)
                    bumpSessionGeneration()
                    cleanupSupersededAndEvicted(upserted)
                    SwitchAccountResult.Switched(
                        profile = payload.profile,
                        customAvatarFileName = target.customAvatarFileName,
                        reloggedIn = true,
                    )
                }
            }
        }
    }

    /**
     * Removes a saved account:
     * - Removing a NON-active account leaves the current session completely untouched.
     * - Removing the ACTIVE account (or logging out) NEVER resurrects the removed account even if
     *   all fallback accounts fail to re-login; it cleanly transitions to the next viable account
     *   or logged-out state.
     */
    suspend fun removeAccount(
        targetAccountKey: String,
        authenticate: suspend (String, String) -> JmxResult<AuthenticatedSessionPayload>,
    ): LogoutResult = authenticationMutex.withLock {
        val removal = synchronized(identityLock) {
            val env = stateStore.load()
            val result = removeAccountSnapshot(env, targetAccountKey)
            if (result.removed == null) return@synchronized result
            stateStore.save(result.envelope)
            credentialVault.remove(targetAccountKey)
            if (!isAvatarFileReferenced(result.removed.customAvatarFileName, result.envelope.accounts)) {
                result.removed.customAvatarFileName?.let(deleteOrphanAvatar)
            }
            if (result.wasActive) {
                clearLiveSession()
                persistActiveProfile(null, null)
                bumpSessionGeneration()
            }
            result
        }
        if (!removal.wasActive) {
            val active = activeAccount()
            return@withLock LogoutResult(
                exitedUsername = null,
                nextProfile = active?.profile,
                nextAvatarFileName = active?.customAvatarFileName,
                nextAccountKey = active?.accountKey,
            )
        }

        val exitedName = removal.removed?.profile?.username
        val candidates = removal.envelope.accounts.sortedByDescending { it.lastUsedAtMs }
        for (candidate in candidates) {
            // Try cached live AVS first.
            if (candidate.profile != null && hasLiveAvsCookie(candidate.cookies, nowMillis())) {
                val cookies = candidate.cookies.mapNotNull { it.toCookie() }
                if (cookies.any { it.name.equals("AVS", ignoreCase = true) }) {
                    synchronized(identityLock) {
                        val env = stateStore.load()
                        val stillPresent = env.accounts.firstOrNull { it.accountKey == candidate.accountKey }
                            ?: return@synchronized false
                        val upserted = upsertAccountSnapshot(
                            envelope = env,
                            incoming = stillPresent.copy(lastUsedAtMs = nowMillis()),
                            makeActive = true,
                        )
                        stateStore.save(upserted.envelope)
                        applyLiveSession(cookies, stillPresent.sessionEndpoint)
                        persistActiveProfile(candidate.profile, candidate.profile.username)
                        bumpSessionGeneration()
                        true
                    }.let { applied ->
                        if (applied) {
                            return@withLock LogoutResult(
                                exitedUsername = exitedName,
                                nextProfile = candidate.profile,
                                nextAvatarFileName = candidate.customAvatarFileName,
                                nextAccountKey = candidate.accountKey,
                            )
                        }
                    }
                }
            }
            // Fallback: silent isolated re-login (never resurrects exited account on failure).
            val creds = credentialVault.load(candidate.accountKey) ?: continue
            val relogin = authenticate(creds.username, creds.password)
            if (relogin is JmxResult.Success) {
                val payload = relogin.value
                synchronized(identityLock) {
                    val env = stateStore.load()
                    val resolvedKey = stableAccountKey(payload.profile)
                    val upserted = upsertAccountSnapshot(
                        envelope = env,
                        incoming = StoredAccountSnapshot(
                            accountKey = resolvedKey,
                            profile = payload.profile,
                            cookies = payload.cookies.map(PersistentCookieStore.PersistedCookie::fromCookie),
                            sessionEndpoint = payload.sessionEndpoint,
                            customAvatarFileName = candidate.customAvatarFileName,
                            lastUsedAtMs = nowMillis(),
                        ),
                        makeActive = true,
                    )
                    credentialVault.save(resolvedKey, creds)
                    stateStore.save(upserted.envelope)
                    applyLiveSession(payload.cookies, payload.sessionEndpoint)
                    persistActiveProfile(payload.profile, creds.username)
                    bumpSessionGeneration()
                    cleanupSupersededAndEvicted(upserted)
                }
                return@withLock LogoutResult(
                    exitedUsername = exitedName,
                    nextProfile = payload.profile,
                    nextAvatarFileName = candidate.customAvatarFileName,
                    nextAccountKey = stableAccountKey(payload.profile),
                )
            }
        }

        // All fallback candidates unavailable: stay cleanly logged out (NEVER resurrect exited account).
        LogoutResult(
            exitedUsername = exitedName,
            nextProfile = null,
            nextAvatarFileName = null,
            nextAccountKey = null,
        )
    }

    /**
     * Used by `withSessionRecovery` (already holding [authenticationMutex]):
     * refreshes active account's AVS/cookies/sessionEndpoint and syncs back into multi-account snapshot.
     */
    suspend fun recoverActiveSessionLocked(
        expectedGeneration: Long,
        authenticate: suspend (String, String) -> JmxResult<AuthenticatedSessionPayload>,
    ): RecoveryLogin {
        val (activeKey, creds) = synchronized(identityLock) {
            if (currentGeneration() != expectedGeneration) return RecoveryLogin.Skipped
            val key = stateStore.load().activeAccountKey ?: return RecoveryLogin.Skipped
            key to credentialVault.load(key)
        }
        if (creds == null) return RecoveryLogin.Skipped
        return when (val result = authenticate(creds.username, creds.password)) {
            is JmxResult.Failure -> RecoveryLogin.Failed(result)
            is JmxResult.Success -> {
                val payload = result.value
                synchronized(identityLock) {
                    if (currentGeneration() != expectedGeneration) return@synchronized RecoveryLogin.Skipped
                    val env = stateStore.load()
                    if (env.activeAccountKey != activeKey) return@synchronized RecoveryLogin.Skipped
                    val existing = env.accounts.firstOrNull { it.accountKey == activeKey }
                    val resolvedKey = stableAccountKey(payload.profile)
                    val upserted = upsertAccountSnapshot(
                        envelope = env,
                        incoming = StoredAccountSnapshot(
                            accountKey = resolvedKey,
                            profile = payload.profile,
                            cookies = payload.cookies.map(PersistentCookieStore.PersistedCookie::fromCookie),
                            sessionEndpoint = payload.sessionEndpoint,
                            customAvatarFileName = existing?.customAvatarFileName,
                            lastUsedAtMs = nowMillis(),
                        ),
                        makeActive = true,
                    )
                    credentialVault.save(resolvedKey, creds)
                    stateStore.save(upserted.envelope)
                    applyLiveSession(payload.cookies, payload.sessionEndpoint)
                    persistActiveProfile(payload.profile, creds.username)
                    bumpSessionGeneration()
                    cleanupSupersededAndEvicted(upserted)
                    RecoveryLogin.Recovered
                }
            }
        }
    }

    fun getAuthenticationMutex(): Mutex = authenticationMutex

    private fun cleanupSupersededAndEvicted(upserted: MultiAccountUpsertResult) {
        val remaining = upserted.envelope.accounts
        upserted.supersededKeys.forEach { oldKey ->
            if (remaining.none { it.accountKey == oldKey }) {
                credentialVault.remove(oldKey)
            }
        }
        upserted.evictedAccounts.forEach { evicted ->
            credentialVault.remove(evicted.accountKey)
            if (!isAvatarFileReferenced(evicted.customAvatarFileName, remaining)) {
                evicted.customAvatarFileName?.let(deleteOrphanAvatar)
            }
        }
    }
}
