package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class StartupNetworkCoordinatorTest {

    @Test
    fun shouldRunAutoSpeedTest_respectsToggleAndThirtyMinuteCooldown() {
        val base = 10_000_000L
        assertFalse(shouldRunAutoSpeedTest(enabled = false, lastRunAtMillis = 0L, nowMillis = base))
        assertTrue(shouldRunAutoSpeedTest(enabled = true, lastRunAtMillis = 0L, nowMillis = base))
        assertFalse(
            shouldRunAutoSpeedTest(
                enabled = true,
                lastRunAtMillis = base,
                nowMillis = base + AUTO_SPEED_TEST_COOLDOWN_MS - 1L,
            ),
        )
        assertTrue(
            shouldRunAutoSpeedTest(
                enabled = true,
                lastRunAtMillis = base,
                nowMillis = base + 1_000L,
                forceRunForAppOpen = true,
            ),
        )
        assertFalse(
            shouldRunAutoSpeedTest(
                enabled = false,
                lastRunAtMillis = 0L,
                nowMillis = base,
                forceRunForAppOpen = true,
            ),
        )
    }

    @Test
    fun decideStartupApiSwitch_handlesAllFailedCurrentFailedAndSlowThreshold() {
        val allFailed = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = null, success = false),
            EndpointProbeUi("https://b.example.com", latencyMillis = null, success = false),
        )
        assertEquals(StartupApiDecision.AllFailed, decideStartupApiSwitch("https://a.example.com", allFailed))

        val currentFailed = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = null, success = false),
            EndpointProbeUi("https://b.example.com", latencyMillis = 420L, success = true),
        )
        assertEquals(
            StartupApiDecision.SwitchTo("https://b.example.com", 420L),
            decideStartupApiSwitch("https://a.example.com", currentFailed),
        )

        val currentSlow = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = 2_600L, success = true),
            EndpointProbeUi("https://b.example.com", latencyMillis = 2_400L, success = true),
        )
        assertEquals(
            StartupApiDecision.SwitchTo("https://b.example.com", 2_400L),
            decideStartupApiSwitch("https://a.example.com", currentSlow),
        )
    }

    @Test
    fun decideStartupApiSwitch_enforcesDebounceDeltaAndRatioWhenHealthy() {
        // 200ms vs 110ms -> delta 90ms (<100ms) -> keep current.
        val smallDelta = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = 200L, success = true),
            EndpointProbeUi("https://b.example.com", latencyMillis = 110L, success = true),
        )
        assertEquals(
            StartupApiDecision.KeepCurrentOptimal("https://a.example.com", 200L),
            decideStartupApiSwitch("https://a.example.com", smallDelta),
        )

        // 1000ms vs 850ms -> ratio 15% (<25%) -> keep current.
        val smallRatio = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = 1_000L, success = true),
            EndpointProbeUi("https://b.example.com", latencyMillis = 850L, success = true),
        )
        assertEquals(
            StartupApiDecision.KeepCurrentOptimal("https://a.example.com", 1_000L),
            decideStartupApiSwitch("https://a.example.com", smallRatio),
        )

        // 400ms vs 120ms -> delta 280ms (>=100ms) AND ratio 70% (>=25%) -> switch.
        val clearWin = listOf(
            EndpointProbeUi("https://a.example.com", latencyMillis = 400L, success = true),
            EndpointProbeUi("https://b.example.com", latencyMillis = 120L, success = true),
        )
        assertEquals(
            StartupApiDecision.SwitchTo("https://b.example.com", 120L),
            decideStartupApiSwitch("https://a.example.com", clearWin),
        )
    }

    @Test
    fun formatSummaryNotice_andDateKeyFormatCorrectly() {
        assertEquals(
            "API 线路测速失败，已保留当前线路",
            formatStartupSummaryNotice(StartupApiDecision.AllFailed, null),
        )
        assertEquals(
            "已切换最优线路 (118ms) · 今日自动签到成功",
            formatStartupSummaryNotice(StartupApiDecision.SwitchTo("https://b", 118L), AutoCheckInResult.COMPLETED),
        )
        assertEquals(
            "当前线路最优 (95ms) · 今日已签到",
            formatStartupSummaryNotice(StartupApiDecision.KeepCurrentOptimal("https://a", 95L), AutoCheckInResult.ALREADY_SIGNED),
        )
        assertNull(formatStartupSummaryNotice(null, AutoCheckInResult.FAILED))

        val cal = Calendar.getInstance(Locale.US).apply {
            set(2026, Calendar.DECEMBER, 28, 8, 30, 0)
        }
        assertEquals("2026-12-28", formatLocalDateKey(cal.timeInMillis))
    }

    @Test
    fun decoupledStartupNotices_formatIndependentlyAndSuppressAlreadySignedSpam() {
        assertEquals(
            "已切换最优线路 (118ms)",
            formatStartupApiNotice(StartupApiDecision.SwitchTo("https://b", 118L)),
        )
        assertEquals(
            "当前线路最优 (96ms)",
            formatStartupApiNotice(StartupApiDecision.KeepCurrentOptimal("https://a", 96L)),
        )
        assertEquals(
            "API 线路测速失败，已保留当前线路",
            formatStartupApiNotice(StartupApiDecision.AllFailed),
        )
        assertNull(formatStartupApiNotice(null))

        assertEquals("今日自动签到成功", formatAutoCheckInSuccessNotice(AutoCheckInResult.COMPLETED))
        assertNull(formatAutoCheckInSuccessNotice(AutoCheckInResult.ALREADY_SIGNED))
        assertNull(formatAutoCheckInSuccessNotice(AutoCheckInResult.NO_ACTIVE_EVENT))
        assertNull(formatAutoCheckInSuccessNotice(AutoCheckInResult.FAILED))
        assertNull(formatAutoCheckInSuccessNotice(null))
    }
}
