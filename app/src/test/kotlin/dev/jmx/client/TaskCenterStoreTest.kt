package dev.jmx.client

import com.google.gson.Gson
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCenterStoreTest {

    // 2026-12-29T03:59:59Z == 2026-12-29 11:59:59 UTC+8 (1 second before noon reset).
    private val beforeNoonUtc8Ms = 1798516799_000L
    // 2026-12-29T04:00:00Z == 2026-12-29 12:00:00 UTC+8 (exact noon reset instant).
    private val atNoonUtc8Ms = 1798516800_000L

    @Test
    fun utc8NoonCycleBoundary_isIndependentOfDeviceTimeZone() {
        val original = TimeZone.getDefault()
        try {
            for (tzId in listOf("UTC", "America/Los_Angeles", "Asia/Tokyo", "Asia/Shanghai", "Europe/London")) {
                TimeZone.setDefault(TimeZone.getTimeZone(tzId))
                val beforeCycle = taskCycleKey(beforeNoonUtc8Ms)
                val atCycle = taskCycleKey(atNoonUtc8Ms)
                assertEquals("tz=$tzId must advance cycle at UTC+8 12:00:00", beforeCycle + 1L, atCycle)
                assertEquals("tz=$tzId 1s before reset", 1L, secondsUntilNextTaskReset(beforeNoonUtc8Ms))
                assertEquals("tz=$tzId at reset", 86_400L, secondsUntilNextTaskReset(atNoonUtc8Ms))
            }
        } finally {
            TimeZone.setDefault(original)
        }

        assertEquals("00:00:00", formatTaskResetCountdown(0L))
        assertEquals("00:00:01", formatTaskResetCountdown(1L))
        assertEquals("11:59:59", formatTaskResetCountdown(43_199L))
        assertEquals("23:59:59", formatTaskResetCountdown(86_399L))
        assertEquals("24:00:00", formatTaskResetCountdown(86_400L))
    }

    @Test
    fun crossCycleReset_clearsDailyAndLikedIdsButPreservesAllOneTimeItems() {
        val key = "id:42"
        var p = normalizeTaskProgressForCycle(null, key, beforeNoonUtc8Ms)
        assertTrue(p.effectiveRegisterDone())

        // Mark one-time items done.
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_NICKNAME, 1, beforeNoonUtc8Ms)
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_AVATAR, 1, beforeNoonUtc8Ms)
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_UPLOAD_EXP, 1, beforeNoonUtc8Ms)
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_UPLOAD_COIN, 1, beforeNoonUtc8Ms)

        // Fill daily items.
        p = applyTaskDailyLoginSuccess(p, key, beforeNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "1001", beforeNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "1002", beforeNoonUtc8Ms)
        p = applyTaskCommentPosted(p, key, isReply = false, nowEpochMs = beforeNoonUtc8Ms)
        p = applyTaskCommentPosted(p, key, isReply = true, nowEpochMs = beforeNoonUtc8Ms)
        p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_EXP, 1, beforeNoonUtc8Ms)
        p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_COIN, 3, beforeNoonUtc8Ms)

        // Advance across UTC+8 12:00:00.
        val rolled = normalizeTaskProgressForCycle(p, key, atNoonUtc8Ms)
        assertEquals(taskCycleKey(atNoonUtc8Ms), rolled.cycleKey)

        // One-time items preserved.
        assertTrue(rolled.effectiveRegisterDone())
        assertTrue(rolled.onceNicknameDone)
        assertTrue(rolled.onceAvatarDone)
        assertTrue(rolled.onceUploadExpDone)
        assertTrue(rolled.onceUploadCoinDone)

        // Daily items and likedAlbumIds reset.
        assertFalse(rolled.dailyLoginDone)
        assertTrue(rolled.safeLikedAlbumIds().isEmpty())
        assertEquals(0, rolled.dailyCommentCountExp)
        assertEquals(0, rolled.dailyReplyCountExp)
        assertEquals(0, rolled.dailyAdCountExp)
        assertEquals(0, rolled.dailyAdCountCoin)
        assertEquals(0, rolled.dailyCommentCountCoin)
        assertEquals(0, rolled.dailyReplyCountCoin)
    }

    @Test
    fun albumLikeDedupCapCommentsRepliesAndLoginIdempotency_workAccurately() {
        val key = "id:7"
        var p = normalizeTaskProgressForCycle(null, key, atNoonUtc8Ms)

        // Login idempotency.
        p = applyTaskDailyLoginSuccess(p, key, atNoonUtc8Ms)
        val afterSecondLogin = applyTaskDailyLoginSuccess(p, key, atNoonUtc8Ms + 5_000L)
        assertTrue(afterSecondLogin.dailyLoginDone)
        assertEquals(p, afterSecondLogin)

        // Like dedup and 4/4 cap.
        p = applyTaskAlbumLiked(p, key, "a1", atNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "a1", atNoonUtc8Ms) // duplicate ignored
        p = applyTaskAlbumLiked(p, key, "  ", atNoonUtc8Ms) // blank ignored
        p = applyTaskAlbumLiked(p, key, "a2", atNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "a3", atNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "a4", atNoonUtc8Ms)
        p = applyTaskAlbumLiked(p, key, "a5", atNoonUtc8Ms) // capped at 4
        assertEquals(listOf("a1", "a2", "a3", "a4"), p.safeLikedAlbumIds())

        // Main comment vs reply counted separately with independent caps.
        p = applyTaskCommentPosted(p, key, isReply = false, nowEpochMs = atNoonUtc8Ms)
        assertEquals(1, p.dailyCommentCountExp)
        assertEquals(1, p.dailyCommentCountCoin)
        assertEquals(0, p.dailyReplyCountExp)
        assertEquals(0, p.dailyReplyCountCoin)

        repeat(4) {
            p = applyTaskCommentPosted(p, key, isReply = false, nowEpochMs = atNoonUtc8Ms)
        }
        assertEquals(TASK_DAILY_COMMENT_EXP_TARGET, p.dailyCommentCountExp)
        assertEquals(TASK_DAILY_COMMENT_COIN_TARGET, p.dailyCommentCountCoin)

        repeat(5) {
            p = applyTaskCommentPosted(p, key, isReply = true, nowEpochMs = atNoonUtc8Ms)
        }
        assertEquals(TASK_DAILY_REPLY_EXP_TARGET, p.dailyReplyCountExp)
        assertEquals(TASK_DAILY_REPLY_COIN_TARGET, p.dailyReplyCountCoin)
    }

    @Test
    fun manualAdjustmentsAndUndo_respectBoundsAndAllowRegisterCalibration() {
        val key = "user:alice"
        var p = normalizeTaskProgressForCycle(null, key, atNoonUtc8Ms)
        assertTrue(p.effectiveRegisterDone())

        // Manual uncheck register & re-check.
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_REGISTER, -1, atNoonUtc8Ms)
        assertFalse(p.effectiveRegisterDone())
        p = applyManualTaskAdjustment(p, key, TASK_ID_ONCE_REGISTER, 1, atNoonUtc8Ms)
        assertTrue(p.effectiveRegisterDone())

        // Ad counters clamp at 0..target and undo works.
        p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_EXP, -1, atNoonUtc8Ms)
        assertEquals(0, p.dailyAdCountExp)
        repeat(5) { p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_EXP, 1, atNoonUtc8Ms) }
        assertEquals(TASK_DAILY_AD_EXP_TARGET, p.dailyAdCountExp)
        p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_EXP, -1, atNoonUtc8Ms)
        assertEquals(TASK_DAILY_AD_EXP_TARGET - 1, p.dailyAdCountExp)

        repeat(8) { p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_COIN, 1, atNoonUtc8Ms) }
        assertEquals(TASK_DAILY_AD_COIN_TARGET, p.dailyAdCountCoin)
        p = applyManualTaskAdjustment(p, key, TASK_ID_DAILY_AD_COIN, 0, atNoonUtc8Ms)
        assertEquals(0, p.dailyAdCountCoin)
    }

    @Test
    fun multiAccountIsolationAndLegacyJsonTolerance_behaveSafely() {
        val gson = Gson()
        val keyA = stableAccountKey(
            AccountProfile(
                id = 101, username = "Alice", email = null, avatar = null, level = 1,
                levelName = null, currentLevelExp = 0, nextLevelExp = 100, expPercent = 0.0,
                currentFavoriteCount = 0, maxFavoriteCount = 100, coin = 10,
            ),
        )
        val keyB = stableAccountKey(
            AccountProfile(
                id = null, username = "Bob", email = null, avatar = null, level = 1,
                levelName = null, currentLevelExp = 0, nextLevelExp = 100, expPercent = 0.0,
                currentFavoriteCount = 0, maxFavoriteCount = 100, coin = 5,
            ),
        )
        assertEquals("id:101", keyA)
        assertEquals("user:bob", keyB)

        val progressA = applyTaskDailyLoginSuccess(
            applyTaskAlbumLiked(null, keyA, "999", atNoonUtc8Ms),
            keyA,
            atNoonUtc8Ms,
        )
        val envelope = upsertAccountTaskProgress(TaskCenterEnvelope(), progressA)
        val roundTripped = gson.fromJson(gson.toJson(envelope), TaskCenterEnvelope::class.java)

        val resolvedA = resolveAccountTaskProgress(roundTripped, keyA, atNoonUtc8Ms)
        val resolvedB = resolveAccountTaskProgress(roundTripped, keyB, atNoonUtc8Ms)
        assertTrue(resolvedA.dailyLoginDone)
        assertEquals(listOf("999"), resolvedA.safeLikedAlbumIds())
        assertFalse(resolvedB.dailyLoginDone)
        assertTrue(resolvedB.safeLikedAlbumIds().isEmpty())

        // Empty / partial legacy JSON must not crash or return null collections.
        val emptyEnv = gson.fromJson("""{}""", TaskCenterEnvelope::class.java)
        val fromEmpty = resolveAccountTaskProgress(emptyEnv, keyA, atNoonUtc8Ms)
        assertTrue(fromEmpty.effectiveRegisterDone())
        assertTrue(fromEmpty.safeLikedAlbumIds().isEmpty())

        val partialJson = """{"accounts":[{"account_key":"id:101","cycle_key":${taskCycleKey(atNoonUtc8Ms)},"liked_album_ids":null}]}"""
        val partialEnv = gson.fromJson(partialJson, TaskCenterEnvelope::class.java)
        val fromPartial = resolveAccountTaskProgress(partialEnv, keyA, atNoonUtc8Ms)
        assertTrue(fromPartial.effectiveRegisterDone())
        assertTrue(fromPartial.safeLikedAlbumIds().isEmpty())
    }

    @Test
    fun officialTaskProfileUrls_stripSignupAndEncodeUsername() {
        assertEquals("https://18comic.vip", officialPrimaryBaseUrl())
        assertFalse(officialPrimaryBaseUrl().contains("/signup"))
        assertEquals(
            "https://18comic.vip/user/alice%2001",
            buildOfficialTaskProfileUrl(OFFICIAL_SIGNUP_URL, " alice 01 "),
        )
        assertEquals(
            "https://18comic.vip",
            buildOfficialTaskProfileUrl(OFFICIAL_SIGNUP_URL, "   "),
        )
        assertEquals(
            "https://18comic.org/user/bob",
            buildOfficialTaskProfileUrl(OFFICIAL_ALT_DOMAIN_URL, "bob"),
        )
        assertEquals(
            "https://jmcomicgo.org/user/bob",
            buildOfficialTaskProfileUrl(BACKUP_PUBLISH_URL, "bob"),
        )
        assertFalse(buildOfficialTaskProfileUrl(OFFICIAL_SIGNUP_URL, "bob").contains("/signup"))
    }
}
