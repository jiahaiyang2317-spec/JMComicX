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
        // Expired -> 0.
        assertEquals(0, computeRemainingCooldownSeconds(now - 1L, COMMENT_GLOBAL_COOLDOWN_MS, now))
        // Normal 50m (3000s) and meltdown 2.5h / 一坤时 (9000s) independent clamping.
        assertEquals(3000, computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_GLOBAL_COOLDOWN_MS, now))
        assertEquals(9000, computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_CIRCUIT_BREAKER_MS, now))
        // Active meltdown MUST NOT be truncated back to 50m!
        assertEquals(
            8999,
            computeRemainingCooldownSeconds(now + 8_999_000L, COMMENT_CIRCUIT_BREAKER_MS, now),
        )

        // Circuit breaker overrides normal 50m cooldown.
        val (breakerUntil, breakerMax) = mergeCommentCooldown(
            currentUntilMs = now + 45_000L,
            currentMaxDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
            newDurationMs = COMMENT_CIRCUIT_BREAKER_MS,
            nowMillis = now,
        )
        assertEquals(now + COMMENT_CIRCUIT_BREAKER_MS, breakerUntil)
        assertEquals(COMMENT_CIRCUIT_BREAKER_MS, breakerMax)

        // Normal 50m cooldown never shortens active 2.5h circuit breaker.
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
        val legacyJson = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1000090000,"cooldown_max_duration_ms":60000,"history":[]}]}"""
        val env = com.google.gson.Gson().fromJson(legacyJson, CommentSafeguardEnvelope::class.java)
        val state = env.accounts.single()
        assertEquals(null, state.isMeltdown)
        assertEquals(null, state.cooldownMaxSec)
        assertFalse(isMeltdownState(state))
        assertEquals(COMMENT_GLOBAL_COOLDOWN_MS, resolveEffectiveMaxDurationMs(state))
        assertEquals(90, computeRemainingCooldownSeconds(state, 1_000_000_000L))

        val meltdownJson = """{"accounts":[{"user_id":"42","cooldown_until_epoch_ms":1008999000,"is_meltdown":true,"cooldown_max_sec":9000}]}"""
        val meltdownState = com.google.gson.Gson().fromJson(meltdownJson, CommentSafeguardEnvelope::class.java).accounts.single()
        assertTrue(isMeltdownState(meltdownState))
        assertEquals(8999, computeRemainingCooldownSeconds(meltdownState, 1_000_000_000L))

        assertEquals("2:29:59", formatCommentCountdown(8999))
        assertEquals("1:00:00", formatCommentCountdown(3600))
        assertEquals("59:59", formatCommentCountdown(3599))
        assertEquals("49:59", formatCommentCountdown(2999))
        assertEquals("59s", formatCommentCountdown(59))
        assertEquals("稍候 2:29:59", formatCommentButtonLabel(8999))
        assertEquals("稍候 49:59", formatCommentButtonLabel(2999))
        assertEquals("稍候 12s", formatCommentButtonLabel(12))
        assertEquals("熔断 2:29:59", formatCommentEntryLabel(8999, true))
        assertEquals("冷却 49:59", formatCommentEntryLabel(2999, false))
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
