package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentSafeguardStoreTest {

    @Test
    fun dedupNormalizationAndRecentWindow_workCorrectly() {
        val now = 10_000_000_000L
        assertEquals("hello world", normalizeCommentForDedup("  Hello   World \n "))

        val recent = (1..12).map { i ->
            CommentHistoryEntry(
                id = "c$i",
                albumId = "100",
                content = "comment $i",
                createdAtMs = now - (i * 48L * 60L * 60L * 1000L), // spaced 48h apart
            )
        }
        // Within newest 10 even if older than 24h -> blocked.
        assertTrue(isDuplicateRecentComment("COMMENT  10", recent, now))
        // Outside newest 10 AND older than 24h -> allowed.
        assertFalse(isDuplicateRecentComment("comment 12", recent, now))

        // Inside 24h even if pushed past 10 entries -> blocked.
        val inside24h = recent + CommentHistoryEntry(
            id = "fresh-old-slot",
            albumId = "100",
            content = "unique today",
            createdAtMs = now - 2L * 60L * 60L * 1000L,
        )
        assertTrue(isDuplicateRecentComment("unique   today", inside24h, now))
    }

    @Test
    fun cooldownAndCircuitBreaker_clampClockJumpsAndKeepLongerDeadline() {
        val now = 1_000_000_000L
        assertEquals(86_400L, COMMENT_GLOBAL_COOLDOWN_MS / 1000L)
        assertEquals(172_800L, COMMENT_CIRCUIT_BREAKER_MS / 1000L)
        assertTrue(COMMENT_MEME_MELTDOWN.contains("48 小时"))
        assertFalse(COMMENT_MEME_MELTDOWN.contains("一坤时"))

        // Expired or clock moved forward -> 0.
        assertEquals(0, computeRemainingCooldownSeconds(now - 1L, COMMENT_GLOBAL_COOLDOWN_MS, now))
        // Normal 24h (86400s) and meltdown 48h (172800s) independent clamping.
        assertEquals(86_400, computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_GLOBAL_COOLDOWN_MS, now))
        assertEquals(172_800, computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_CIRCUIT_BREAKER_MS, now))
        // Active meltdown MUST NOT be truncated back to 24h!
        assertEquals(
            172_799,
            computeRemainingCooldownSeconds(now + 172_799_000L, COMMENT_CIRCUIT_BREAKER_MS, now),
        )
        // Normal cooldown clamps far-future rollback to 24h (never permanently locked).
        assertEquals(
            86_400,
            computeRemainingCooldownSeconds(now + 172_799_000L, COMMENT_GLOBAL_COOLDOWN_MS, now),
        )

        // Circuit breaker overrides normal 24h cooldown.
        val (breakerUntil, breakerMax) = mergeCommentCooldown(
            currentUntilMs = now + 45_000L,
            currentMaxDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
            newDurationMs = COMMENT_CIRCUIT_BREAKER_MS,
            nowMillis = now,
        )
        assertEquals(now + COMMENT_CIRCUIT_BREAKER_MS, breakerUntil)
        assertEquals(COMMENT_CIRCUIT_BREAKER_MS, breakerMax)

        // Normal 24h cooldown never shortens active 48h circuit breaker.
        val (keptUntil, keptMax) = mergeCommentCooldown(
            currentUntilMs = breakerUntil,
            currentMaxDurationMs = breakerMax,
            newDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
            nowMillis = now + 30_000L,
        )
        assertEquals(breakerUntil, keptUntil)
        assertEquals(COMMENT_CIRCUIT_BREAKER_MS, keptMax)
    }

    @Test
    fun legacyJsonDeserializationAndCountdownFormatting_workSafely() {
        val gson = com.google.gson.Gson()
        val legacyJson = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1000090000,"cooldown_max_duration_ms":60000,"history":[]}]}"""
        val env = gson.fromJson(legacyJson, CommentSafeguardEnvelope::class.java)
        val state = env.accounts.single()
        assertEquals(null, state.isMeltdown)
        assertEquals(null, state.cooldownMaxSec)
        assertEquals(null, state.lastSuccessAtMs)
        assertFalse(isMeltdownState(state))
        assertEquals(COMMENT_GLOBAL_COOLDOWN_MS, resolveEffectiveMaxDurationMs(state))
        assertEquals(90, computeRemainingCooldownSeconds(state, 1_000_000_000L))

        // Legacy v2.9.7.0 active meltdown WITH explicit is_meltdown=true.
        val meltdownJson = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1008999000,"is_meltdown":true,"cooldown_max_sec":9000}]}"""
        val meltdownState = gson.fromJson(meltdownJson, CommentSafeguardEnvelope::class.java).accounts.single()
        assertTrue(isMeltdownState(meltdownState))
        assertEquals(8999, computeRemainingCooldownSeconds(meltdownState, 1_000_000_000L))

        // Legacy v2.9.7.0 active meltdown WITH missing is_meltdown (null).
        val legacyMeltdownMissingFlag = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1008999000,"cooldown_max_sec":9000}]}"""
        val missingFlagState = gson.fromJson(legacyMeltdownMissingFlag, CommentSafeguardEnvelope::class.java).accounts.single()
        assertEquals(null, missingFlagState.isMeltdown)
        assertTrue(isMeltdownState(missingFlagState))
        assertEquals(8999, computeRemainingCooldownSeconds(missingFlagState, 1_000_000_000L))

        // Explicit is_meltdown=false overrides legacy 9000s fallback.
        val explicitNormalJson = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1086399000,"is_meltdown":false,"cooldown_max_sec":9000}]}"""
        val explicitNormalState = gson.fromJson(explicitNormalJson, CommentSafeguardEnvelope::class.java).accounts.single()
        assertFalse(isMeltdownState(explicitNormalState))
        assertEquals(86_399, computeRemainingCooldownSeconds(explicitNormalState, 1_000_000_000L))

        // Pure integer HH:MM:SS formatting including 0, >=24h, >=48h, and >=100h.
        assertEquals("00:00:00", formatCommentCountdown(0))
        assertEquals("00:00:59", formatCommentCountdown(59))
        assertEquals("00:49:59", formatCommentCountdown(2999))
        assertEquals("01:00:00", formatCommentCountdown(3600))
        assertEquals("02:29:59", formatCommentCountdown(8999))
        assertEquals("23:59:59", formatCommentCountdown(86_399))
        assertEquals("47:59:59", formatCommentCountdown(172_799))
        assertEquals("100:00:00", formatCommentCountdown(360_000))
        assertEquals("稍候 23:59:59", formatCommentButtonLabel(86_399))
        assertEquals("稍候 47:59:59", formatCommentButtonLabel(172_799))
        assertEquals("保号熔断 · 47:59:59", formatCommentEntryLabel(172_799, true))
        assertEquals("发表评论 · 23:59:59", formatCommentEntryLabel(86_399, false))
    }

    @Test
    fun deletingHistoryAndSwitchingAccounts_neverBypassCooldownOrMixUsers() {
        val now = 1_000_000_000L
        val userA = AccountCommentState(
            userId = "1001",
            cooldownUntilEpochMs = now + COMMENT_GLOBAL_COOLDOWN_MS,
            cooldownMaxDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
            isMeltdown = false,
            cooldownMaxSec = COMMENT_GLOBAL_COOLDOWN_MS / 1000L,
            lastSuccessAtMs = now,
            history = listOf(
                CommentHistoryEntry(id = "h1", albumId = "10", content = "main", createdAtMs = now),
                CommentHistoryEntry(id = "h2", albumId = "20", content = "reply", replyToUsername = "bob", createdAtMs = now),
            ),
        )
        val userB = AccountCommentState(
            userId = "2002",
            cooldownUntilEpochMs = 0L,
            cooldownMaxDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
        )
        val afterDelete = deleteCommentHistoryEntryPreservingCooldown(userA, "h1")
        assertEquals(1, afterDelete.history.size)
        assertEquals(userA.cooldownUntilEpochMs, afterDelete.cooldownUntilEpochMs)
        assertEquals(userA.cooldownMaxDurationMs, afterDelete.cooldownMaxDurationMs)
        assertEquals(userA.cooldownMaxSec, afterDelete.cooldownMaxSec)
        assertEquals(userA.isMeltdown, afterDelete.isMeltdown)
        assertEquals(userA.lastSuccessAtMs, afterDelete.lastSuccessAtMs)
        assertEquals(86_400, computeRemainingCooldownSeconds(afterDelete, now))

        // Account isolation in serialized envelope.
        val gson = com.google.gson.Gson()
        val envelope = CommentSafeguardEnvelope(accounts = listOf(afterDelete, userB))
        val restored = gson.fromJson(gson.toJson(envelope), CommentSafeguardEnvelope::class.java)
        assertEquals(86_400, computeRemainingCooldownSeconds(restored.accounts.first { it.userId == "1001" }, now))
        assertEquals(0, computeRemainingCooldownSeconds(restored.accounts.first { it.userId == "2002" }, now))
    }

    @Test
    fun commentDraftsIsolateMainAndReplyClearAndEnforceLru50() {
        val mainKey = commentDraftKey("id:1", "100", null)
        val replyKey = commentDraftKey("id:1", "100", "c77")
        assertTrue(mainKey != replyKey)

        var drafts = emptyList<CommentDraftEntry>()
        drafts = upsertCommentDraft(drafts, mainKey, "main draft", nowMillis = 10L)
        drafts = upsertCommentDraft(drafts, replyKey, "reply draft", nowMillis = 20L)
        assertEquals("main draft", drafts.first { it.key == mainKey }.content)
        assertEquals("reply draft", drafts.first { it.key == replyKey }.content)

        // Blank clears only target scope.
        drafts = upsertCommentDraft(drafts, mainKey, "   ", nowMillis = 30L)
        assertTrue(drafts.none { it.key == mainKey })
        assertTrue(drafts.any { it.key == replyKey })

        // LRU cap 50.
        var many = emptyList<CommentDraftEntry>()
        for (i in 1..60) {
            many = upsertCommentDraft(many, commentDraftKey("id:1", "$i", null), "d$i", nowMillis = i.toLong())
        }
        assertEquals(COMMENT_DRAFT_MAX_ENTRIES, many.size)
        assertEquals("d60", many.first().content)
        assertEquals("d11", many.last().content)
    }

    @Test
    fun highRiskWarningDetectionAndHistoryPrune_behaveAccurately() {
        assertTrue(isCommentHighRiskWarning("請勿連續留言 不然會被凍結喔"))
        assertTrue(isCommentHighRiskWarning("第二次：停權一周"))
        assertTrue(isCommentHighRiskWarning("第一次：跳提醒"))
        assertFalse(isCommentHighRiskWarning("网络连接超时"))

        val entries = (1..520).map { i ->
            CommentHistoryEntry(id = "e$i", albumId = "$i", content = "c$i", createdAtMs = i.toLong())
        }
        val pruned = pruneCommentHistory(entries)
        assertEquals(500, pruned.size)
        assertEquals("e520", pruned.first().id)
        assertEquals("e21", pruned.last().id)
    }
}
