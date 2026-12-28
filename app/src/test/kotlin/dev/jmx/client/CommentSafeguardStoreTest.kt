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
        // Backward clock jump (huge future deadline) clamped to maxDurationMs.
        assertEquals(
            60,
            computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_GLOBAL_COOLDOWN_MS, now),
        )
        assertEquals(
            600,
            computeRemainingCooldownSeconds(now + 999_999_999L, COMMENT_CIRCUIT_BREAKER_MS, now),
        )

        // Circuit breaker overrides normal 60s cooldown.
        val (breakerUntil, breakerMax) = mergeCommentCooldown(
            currentUntilMs = now + 45_000L,
            currentMaxDurationMs = COMMENT_GLOBAL_COOLDOWN_MS,
            newDurationMs = COMMENT_CIRCUIT_BREAKER_MS,
            nowMillis = now,
        )
        assertEquals(now + COMMENT_CIRCUIT_BREAKER_MS, breakerUntil)
        assertEquals(COMMENT_CIRCUIT_BREAKER_MS, breakerMax)

        // Normal 60s cooldown never shortens active 10m circuit breaker.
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
