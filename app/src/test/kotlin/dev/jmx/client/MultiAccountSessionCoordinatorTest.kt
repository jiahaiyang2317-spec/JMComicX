package dev.jmx.client

import com.google.gson.Gson
import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.session.PersistentCookieStore
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiAccountSessionCoordinatorTest {
    private class FakeStateStore(
        initial: MultiAccountEnvelope = MultiAccountEnvelope(),
    ) : MultiAccountStateStore {
        var envelope: MultiAccountEnvelope = initial
        var saveResult: Boolean = true
        var saveCount: Int = 0

        override fun load(): MultiAccountEnvelope = envelope

        override fun save(envelope: MultiAccountEnvelope): Boolean {
            saveCount++
            if (!saveResult) return false
            this.envelope = envelope
            return true
        }
    }

    private class FakeCredentialVault : AccountCredentialVault {
        val entries = LinkedHashMap<String, AccountCredentials>()
        var failNextSave: Boolean = false

        override fun load(accountKey: String): AccountCredentials? = entries[accountKey]

        override fun has(accountKey: String): Boolean = entries.containsKey(accountKey)

        override fun save(accountKey: String, credentials: AccountCredentials): Boolean {
            if (failNextSave) {
                failNextSave = false
                return false
            }
            entries[accountKey] = credentials
            return true
        }

        override fun remove(accountKey: String) {
            entries.remove(accountKey)
        }
    }

    private class TestHarness(
        initialEnvelope: MultiAccountEnvelope = MultiAccountEnvelope(),
        initialNow: Long = 1_000_000L,
    ) {
        val stateStore = FakeStateStore(initialEnvelope)
        val vault = FakeCredentialVault()
        val generation = AtomicLong(0L)
        var liveCookies: List<Cookie> = emptyList()
        var liveEndpoint: String? = null
        var activeProfile: AccountProfile? = null
        var lastUsername: String? = null
        val deletedAvatars = mutableListOf<String>()
        var now: Long = initialNow

        val coordinator = MultiAccountSessionCoordinator(
            stateStore = stateStore,
            credentialVault = vault,
            readLiveCookies = { liveCookies },
            readLiveSessionEndpoint = { liveEndpoint },
            applyLiveSession = { cookies, endpoint ->
                liveCookies = cookies
                liveEndpoint = endpoint
            },
            clearLiveSession = {
                liveCookies = emptyList()
                liveEndpoint = null
            },
            bumpSessionGeneration = { generation.incrementAndGet() },
            currentGeneration = { generation.get() },
            persistActiveProfile = { profile, username ->
                activeProfile = profile
                if (profile != null && !username.isNullOrBlank()) {
                    lastUsername = username
                }
            },
            deleteOrphanAvatar = { deletedAvatars += it },
            nowMillis = { now },
        )
    }

    private fun profile(id: Int?, username: String): AccountProfile = AccountProfile(
        id = id,
        username = username,
        email = "$username@example.com",
        avatar = null,
        level = 1,
        levelName = "LV1",
        currentLevelExp = 10,
        nextLevelExp = 100,
        expPercent = 10.0,
        currentFavoriteCount = 0,
        maxFavoriteCount = 100,
        coin = 5,
    )

    private fun avsCookie(value: String, expiresAt: Long, host: String = "www.cdnblackmyth.club"): Cookie =
        Cookie.Builder()
            .name("AVS")
            .value(value)
            .expiresAt(expiresAt)
            .domain(host)
            .path("/")
            .secure()
            .httpOnly()
            .build()

    @Test
    fun legacyMigrationPersistsSnapshotAndCredentialsWithoutClearingLegacyOnFailure() {
        val harness = TestHarness()
        val legacyProfile = profile(42, "LegacyUser")
        val legacyCreds = AccountCredentials("LegacyUser", "secret-123")
        harness.liveCookies = listOf(avsCookie("legacy-avs", harness.now + 60_000L))
        harness.liveEndpoint = "https://www.cdnblackmyth.club/"

        // Vault write failure must abort migration cleanly and NOT mark migrationComplete=true.
        harness.vault.failNextSave = true
        harness.coordinator.migrateLegacyIfNeeded(
            legacyProfile = legacyProfile,
            legacyCredentials = legacyCreds,
            legacyAvatarFileName = "custom_avatar_12345.png",
        )
        assertFalse(harness.stateStore.envelope.migrationComplete)
        assertTrue(harness.stateStore.envelope.accounts.isEmpty())

        // Retry when vault succeeds: snapshot, credentials, avatar, endpoint, and migration flag persist.
        harness.coordinator.migrateLegacyIfNeeded(
            legacyProfile = legacyProfile,
            legacyCredentials = legacyCreds,
            legacyAvatarFileName = "custom_avatar_12345.png",
        )
        assertTrue(harness.stateStore.envelope.migrationComplete)
        assertEquals("id:42", harness.stateStore.envelope.activeAccountKey)
        assertEquals(legacyCreds, harness.vault.load("id:42"))
        val migrated = harness.coordinator.activeAccount()
        assertNotNull(migrated)
        assertEquals("custom_avatar_12345.png", migrated?.customAvatarFileName)
        assertEquals("https://www.cdnblackmyth.club/", migrated?.sessionEndpoint)
        assertEquals("legacy-avs", migrated?.cookies?.singleOrNull()?.value)

        // Gson round-trip must preserve PersistedCookie DTO cleanly.
        val gson = Gson()
        val roundTripped = gson.fromJson(
            gson.toJson(harness.stateStore.envelope),
            MultiAccountEnvelope::class.java,
        )
        assertEquals("legacy-avs", roundTripped.accounts.single().cookies.single().value)
    }

    @Test
    fun dedupPrefersIdThenCaseInsensitiveUsernameAndEvictsLruPreservingActiveAndSharedAvatar() {
        var envelope = MultiAccountEnvelope(migrationComplete = true)
        val userNoId = StoredAccountSnapshot(
            accountKey = "user:alice",
            profile = profile(null, "Alice"),
            customAvatarFileName = "shared_avatar.png",
            lastUsedAtMs = 10L,
        )
        val res1 = upsertAccountSnapshot(envelope, userNoId, makeActive = true)
        envelope = res1.envelope
        assertEquals("user:alice", envelope.activeAccountKey)

        // Re-login with same username (different case) and resolved numeric ID promotes key to id:100.
        val promoted = StoredAccountSnapshot(
            accountKey = "id:100",
            profile = profile(100, "alice"),
            lastUsedAtMs = 20L,
        )
        val res2 = upsertAccountSnapshot(envelope, promoted, makeActive = true)
        envelope = res2.envelope
        assertEquals(1, envelope.accounts.size)
        assertEquals("id:100", envelope.activeAccountKey)
        assertEquals(listOf("user:alice"), res2.supersededKeys)
        assertEquals("shared_avatar.png", envelope.accounts.single().customAvatarFileName)

        // Fill to 11 accounts with active account being the OLDEST timestamp; LRU eviction must spare active.
        val harness = TestHarness(initialEnvelope = envelope, initialNow = 100L)
        harness.vault.save("id:100", AccountCredentials("alice", "pw"))
        // Populate accounts 1..10 where id:100 stays active with timestamp 20L and id:1 is oldest non-active (25L).
        var filled = envelope
        for (i in 1..10) {
            val snap = StoredAccountSnapshot(
                accountKey = "id:$i",
                profile = profile(i, "user$i"),
                customAvatarFileName = if (i == 1) "shared_avatar.png" else "custom_avatar_$i.png",
                lastUsedAtMs = 24L + i,
            )
            val up = upsertAccountSnapshot(filled, snap, makeActive = false)
            filled = up.envelope
            harness.vault.save("id:$i", AccountCredentials("user$i", "pw$i"))
        }
        assertEquals(MAX_SAVED_ACCOUNTS, filled.accounts.size)
        assertTrue(filled.accounts.any { it.accountKey == "id:100" }) // Active account spared!
        assertFalse(filled.accounts.any { it.accountKey == "id:1" }) // Oldest non-active evicted!
        // Shared avatar is still referenced by id:100, so it must NOT be treated as orphaned.
        assertTrue(isAvatarFileReferenced("shared_avatar.png", filled.accounts))
    }

    @Test
    fun failedAddAccountLeavesCurrentSessionUntouched() = runBlocking {
        val harness = TestHarness()
        val alice = profile(1, "Alice")
        val aliceCookie = avsCookie("alice-avs", harness.now + 60_000L)
        val loginA = harness.coordinator.loginAndActivate("Alice", "pwA", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(
                    profile = alice,
                    cookies = listOf(aliceCookie),
                    sessionEndpoint = "https://api-a.example/",
                ),
            )
        })
        assertTrue(loginA is JmxResult.Success)
        val genBefore = harness.generation.get()

        val failB = harness.coordinator.loginAndActivate("Bob", "wrong-pw", { _, _ ->
            JmxResult.Failure(JmxError.Api(401, "密码错误"))
        })
        assertTrue(failB is JmxResult.Failure)
        assertEquals("id:1", harness.coordinator.activeAccountKey())
        assertEquals("alice-avs", harness.liveCookies.single().value)
        assertEquals("https://api-a.example/", harness.liveEndpoint)
        assertEquals(alice, harness.activeProfile)
        assertEquals(genBefore, harness.generation.get())
    }

    @Test
    fun atomicSwitchSwapsCookiesEndpointGenerationAndKeepsOriginalOnExpiredTargetReloginFailure() = runBlocking {
        val harness = TestHarness()
        val alice = profile(1, "Alice")
        val bob = profile(2, "Bob")
        val carol = profile(3, "Carol")

        harness.coordinator.loginAndActivate("Alice", "pwA", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(alice, listOf(avsCookie("avs-a", harness.now + 60_000L)), "https://ep-a/"),
            )
        })
        harness.coordinator.loginAndActivate("Bob", "pwB", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(bob, listOf(avsCookie("avs-b", harness.now + 60_000L)), "https://ep-b/"),
            )
        })
        // Add Carol with an expired AVS cookie.
        harness.coordinator.loginAndActivate("Carol", "pwC", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(carol, listOf(avsCookie("avs-c-expired", harness.now - 1_000L)), "https://ep-c/"),
            )
        })
        // Switch back to Alice (live AVS).
        val genBeforeSwitch = harness.generation.get()
        val toAlice = harness.coordinator.switchToAccount("id:1") { _, _ -> error("Should not re-login live AVS") }
        assertTrue(toAlice is SwitchAccountResult.Switched && !toAlice.reloggedIn)
        assertEquals("avs-a", harness.liveCookies.single().value)
        assertEquals("https://ep-a/", harness.liveEndpoint)
        assertTrue(harness.generation.get() > genBeforeSwitch)

        // Switching to Carol (expired AVS) when isolated re-login fails must keep Alice 100% intact.
        val genWhileAlice = harness.generation.get()
        val toCarol = harness.coordinator.switchToAccount("id:3") { _, _ ->
            JmxResult.Failure(JmxError.Api(401, "密码已变更"))
        }
        assertTrue(toCarol is SwitchAccountResult.NeedsReLogin && toCarol.username == "Carol")
        assertEquals("id:1", harness.coordinator.activeAccountKey())
        assertEquals("avs-a", harness.liveCookies.single().value)
        assertEquals("https://ep-a/", harness.liveEndpoint)
        assertEquals(alice, harness.activeProfile)
        assertEquals(genWhileAlice, harness.generation.get())
    }

    @Test
    fun recoverActiveSessionSyncsRenewedAvsAndEndpointIntoSnapshot() = runBlocking {
        val harness = TestHarness()
        val alice = profile(1, "Alice")
        val bob = profile(2, "Bob")

        harness.coordinator.loginAndActivate("Alice", "pwA", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(alice, listOf(avsCookie("avs-a-old", harness.now + 60_000L)), "https://ep-old/"),
            )
        })
        val expectedGen = harness.generation.get()
        val recovery = harness.coordinator.recoverActiveSessionLocked(expectedGen) { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(alice, listOf(avsCookie("avs-a-new", harness.now + 120_000L)), "https://ep-new/"),
            )
        }
        assertEquals(RecoveryLogin.Recovered, recovery)
        assertEquals("avs-a-new", harness.liveCookies.single().value)
        assertEquals("https://ep-new/", harness.liveEndpoint)

        // Switch away to Bob and back to Alice; Alice must retain the renewed AVS & endpoint.
        harness.coordinator.loginAndActivate("Bob", "pwB", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(bob, listOf(avsCookie("avs-b", harness.now + 120_000L)), "https://ep-b/"),
            )
        })
        val backToAlice = harness.coordinator.switchToAccount("id:1") { _, _ -> error("Should use renewed AVS") }
        assertTrue(backToAlice is SwitchAccountResult.Switched)
        assertEquals("avs-a-new", harness.liveCookies.single().value)
        assertEquals("https://ep-new/", harness.liveEndpoint)
    }

    @Test
    fun removingNonActivePreservesSessionAndActiveLogoutNeverResurrectsOnFallbackFailure() = runBlocking {
        val harness = TestHarness()
        val alice = profile(1, "Alice")
        val bob = profile(2, "Bob")
        val carol = profile(3, "Carol")

        harness.now = 100L
        harness.coordinator.loginAndActivate("Alice", "pwA", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(alice, listOf(avsCookie("avs-a-expired", 50L)), "https://ep-a/"),
            )
        })
        harness.coordinator.updateActiveCustomAvatar("avatar_a.png")

        harness.now = 200L
        harness.coordinator.loginAndActivate("Bob", "pwB", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(bob, listOf(avsCookie("avs-b", 500_000L)), "https://ep-b/"),
            )
        })
        harness.coordinator.updateActiveCustomAvatar("avatar_b.png")

        harness.now = 300L
        harness.coordinator.loginAndActivate("Carol", "pwC", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(carol, listOf(avsCookie("avs-c", 500_000L)), "https://ep-c/"),
            )
        })
        harness.coordinator.updateActiveCustomAvatar("avatar_c.png")

        // Removing non-active Bob leaves Carol active and cleans Bob's credentials & avatar.
        val removeBob = harness.coordinator.removeAccount("id:2") { _, _ -> error("No login expected") }
        assertNull(removeBob.exitedUsername)
        assertEquals("id:3", harness.coordinator.activeAccountKey())
        assertEquals("avs-c", harness.liveCookies.single().value)
        assertFalse(harness.vault.has("id:2"))
        assertEquals(listOf("avatar_b.png"), harness.deletedAvatars)

        // Removing active Carol when only Alice remains (with expired AVS) and Alice's re-login fails:
        // Must stay cleanly logged out and NEVER resurrect Carol.
        val removeCarol = harness.coordinator.removeAccount("id:3") { user, _ ->
            assertEquals("Alice", user)
            JmxResult.Failure(JmxError.Api(401, "Alice 已失效"))
        }
        assertEquals("Carol", removeCarol.exitedUsername)
        assertNull(removeCarol.nextProfile)
        assertNull(harness.coordinator.activeAccountKey())
        assertNull(harness.activeProfile)
        assertTrue(harness.liveCookies.isEmpty())
        assertNull(harness.liveEndpoint)
        assertFalse(harness.vault.has("id:3"))
        assertTrue(harness.coordinator.listAccounts().none { it.accountKey == "id:3" })
        assertTrue(harness.deletedAvatars.contains("avatar_c.png"))

        // And verify PersistedCookie DTO check helper directly.
        val expiredDto = PersistentCookieStore.PersistedCookie.fromCookie(avsCookie("x", 10L))
        assertFalse(hasLiveAvsCookie(listOf(expiredDto), 20L))
    }

    @Test
    fun activeLogoutFallsBackToNextViableAccount() = runBlocking {
        val harness = TestHarness()
        val alice = profile(1, "Alice")
        val bob = profile(2, "Bob")

        harness.now = 100L
        harness.coordinator.loginAndActivate("Alice", "pwA", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(alice, listOf(avsCookie("avs-a", 500_000L)), "https://ep-a/"),
            )
        })
        harness.now = 200L
        harness.coordinator.loginAndActivate("Bob", "pwB", { _, _ ->
            JmxResult.Success(
                AuthenticatedSessionPayload(bob, listOf(avsCookie("avs-b", 500_000L)), "https://ep-b/"),
            )
        })

        val res = harness.coordinator.removeAccount("id:2") { _, _ -> error("Should switch via live AVS") }
        assertEquals("Bob", res.exitedUsername)
        assertEquals(alice, res.nextProfile)
        assertEquals("id:1", harness.coordinator.activeAccountKey())
        assertEquals("avs-a", harness.liveCookies.single().value)
        assertEquals("https://ep-a/", harness.liveEndpoint)
    }
}
