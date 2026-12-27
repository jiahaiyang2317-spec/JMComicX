package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderAutoScrollTest {

    @Test
    fun stateMachine_shouldActivelyScrollAndPillPrecedence() {
        val base = ReaderAutoScrollState(autoScrollEnabled = true)
        assertTrue(base.shouldActivelyScroll)
        assertTrue(base.shouldShowPill)

        // Menu open pauses scrolling and hides pill; speed slider preview resumes scrolling only.
        val menuOpen = base.copy(menuVisible = true)
        assertFalse(menuOpen.shouldActivelyScroll)
        assertFalse(menuOpen.shouldShowPill)
        assertTrue(menuOpen.copy(isAdjustingSpeed = true).shouldActivelyScroll)

        // Single-tap release clears pausedByTouch, but open menu still keeps scrolling paused.
        val afterTapWithMenu = menuOpen.copy(pausedByTouch = false)
        assertFalse(afterTapWithMenu.shouldActivelyScroll)

        // Save dialog, loading, zoom > 1.05, user pause, touch, and background lifecycle block scroll.
        assertFalse(base.copy(saveDialogVisible = true).shouldActivelyScroll)
        assertFalse(base.copy(pausedByLoading = true).shouldActivelyScroll)
        assertFalse(base.copy(scale = 1.06f).shouldActivelyScroll)
        assertTrue(base.copy(scale = 1.05f).shouldActivelyScroll)
        assertFalse(base.copy(pausedByUser = true).shouldActivelyScroll)
        assertTrue(base.copy(pausedByUser = true).shouldShowPill)
        assertFalse(base.copy(pausedByTouch = true).shouldActivelyScroll)
        assertFalse(base.copy(isLifecycleResumed = false).shouldActivelyScroll)
    }

    @Test
    fun speedBoundsAndFrameDeltaClamp() {
        assertEquals(AUTO_SCROLL_MIN_SPEED_DP, clampAutoScrollSpeed(1f), 0.001f)
        assertEquals(AUTO_SCROLL_MAX_SPEED_DP, clampAutoScrollSpeed(500f), 0.001f)
        assertEquals(AUTO_SCROLL_DEFAULT_SPEED_DP, clampAutoScrollSpeed(Float.NaN), 0.001f)
        assertEquals(50f, stepAutoScrollSpeed(45f, 1), 0.001f)
        assertEquals(15f, stepAutoScrollSpeed(15f, -1), 0.001f)
        assertEquals(0.05f, clampFrameDeltaSeconds(500_000_000L), 0.0001f)
        assertEquals(0f, clampFrameDeltaSeconds(-10L), 0.0001f)
    }

    @Test
    fun subPixelAccumulator_preventsZeroPxStallOn120HzLowSpeed() {
        val accumulator = SubPixelScrollAccumulator()
        // At 120Hz with 15 dp/s and density ~3, per-frame delta is ~0.375px.
        assertEquals(0, accumulator.addAndExtractStep(0.375f))
        assertEquals(0, accumulator.addAndExtractStep(0.375f))
        val step = accumulator.addAndExtractStep(0.375f)
        assertEquals(1, step)
        accumulator.consume(step.toFloat())
        assertEquals(0.125f, accumulator.pendingPx, 0.0001f)
    }

    @Test
    fun beatMode_guardsZeroViewportExitsAtBottomAndPausesAtTarget() {
        assertEquals(
            BeatStepOutcome.WAIT_MEASURE,
            evaluateBeatStep(
                viewportHeightPx = 0,
                accumulatedSegmentPx = 0f,
                consumedPx = 0f,
                canScrollForward = true,
                issuedStep = false,
            ),
        )
        assertEquals(
            BeatStepOutcome.REACHED_BOTTOM,
            evaluateBeatStep(
                viewportHeightPx = 2000,
                accumulatedSegmentPx = 100f,
                consumedPx = 0f,
                canScrollForward = false,
                issuedStep = true,
            ),
        )
        assertEquals(
            BeatStepOutcome.PAUSE_NOW,
            evaluateBeatStep(
                viewportHeightPx = 2000,
                accumulatedSegmentPx = 1300f,
                consumedPx = 10f,
                canScrollForward = true,
                issuedStep = true,
            ),
        )
        assertEquals(
            BeatStepOutcome.CONTINUE,
            evaluateBeatStep(
                viewportHeightPx = 2000,
                accumulatedSegmentPx = 600f,
                consumedPx = 10f,
                canScrollForward = true,
                issuedStep = true,
            ),
        )
    }

    @Test
    fun loadingPause_releasesAfterEightSecondTimeout() {
        assertTrue(shouldPauseAutoScrollForLoading(activeOrNextPageLoading = true, waitingMillis = 7_999L))
        assertFalse(shouldPauseAutoScrollForLoading(activeOrNextPageLoading = true, waitingMillis = 8_000L))
        assertFalse(shouldPauseAutoScrollForLoading(activeOrNextPageLoading = false, waitingMillis = 0L))
    }
}
