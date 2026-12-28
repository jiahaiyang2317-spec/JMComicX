package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderFastScrollbarTest {

    @Test
    fun inwardFineScroll_matchesDockEdgeDirection() {
        // Right edge: pulling LEFT (-X) enters fine mode.
        assertTrue(isInwardFineScroll(ReaderFastScrollEdge.RIGHT, -120f, 108f))
        assertFalse(isInwardFineScroll(ReaderFastScrollEdge.RIGHT, 120f, 108f))
        assertFalse(isInwardFineScroll(ReaderFastScrollEdge.RIGHT, -80f, 108f))

        // Left edge: pulling RIGHT (+X) enters fine mode.
        assertTrue(isInwardFineScroll(ReaderFastScrollEdge.LEFT, 120f, 108f))
        assertFalse(isInwardFineScroll(ReaderFastScrollEdge.LEFT, -120f, 108f))
    }

    @Test
    fun accumulateScrollbarProgress_switchesMultiplierWithoutJumping() {
        val coarse = accumulateScrollbarProgress(0.4f, 100f, usableTrackPx = 1000f, fineMode = false)
        assertEquals(0.5f, coarse, 0.0001f)

        val fine = accumulateScrollbarProgress(coarse, 100f, usableTrackPx = 1000f, fineMode = true)
        assertEquals(0.525f, fine, 0.0001f)

        // NaN and zero track guards.
        assertEquals(0.5f, accumulateScrollbarProgress(0.5f, Float.NaN, 1000f, false), 0.0001f)
        assertEquals(0.5f, accumulateScrollbarProgress(0.5f, 100f, 0f, false), 0.0001f)
    }

    @Test
    fun computeOffsetAndTargetPage_guardsNanAndClampsExcludingEndCard() {
        assertNull(computeScrollbarThumbOffsetPx(0.5f, trackHeightPx = 0f, thumbHeightPx = 100f))
        assertNull(computeScrollbarThumbOffsetPx(Float.NaN, trackHeightPx = 1000f, thumbHeightPx = 100f))
        assertEquals(450f, computeScrollbarThumbOffsetPx(0.5f, 1000f, 100f)!!, 0.001f)

        assertEquals(0, fastScrollTargetPage(Float.NaN, pageCount = 20))
        assertEquals(0, fastScrollTargetPage(0.8f, pageCount = 1))
        // Even at progress 1.0 or > 1.0, index never exceeds pages.lastIndex (19).
        assertEquals(19, fastScrollTargetPage(1.5f, pageCount = 20))
        assertEquals("P.20 / 20 · 100%", formatFastScrollBubble(25, 20))
    }

    @Test
    fun resolveFastScrollTarget_mapsUniformAndVariableHeightsContinuously() {
        // Uniform heights [1000, 1000, 1000], viewportHeight = 0 -> scrollable = 2000.
        val uniform = listOf(1.0f, 1.0f, 1.0f)
        assertEquals(FastScrollTarget(0, 0), resolveFastScrollTarget(0f, uniform, viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(0, 500), resolveFastScrollTarget(0.25f, uniform, viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(1, 0), resolveFastScrollTarget(0.5f, uniform, viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(1, 500), resolveFastScrollTarget(0.75f, uniform, viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(2, 0), resolveFastScrollTarget(1f, uniform, viewportWidthPx = 1000))

        // Variable heights [1000, 2000, 1000], viewportHeight = 800 -> total = 4000, scrollable = 3200.
        val variable = listOf(1.0f, 2.0f, 1.0f)
        assertEquals(FastScrollTarget(1, 600), resolveFastScrollTarget(0.5f, variable, viewportWidthPx = 1000, viewportHeightPx = 800))
        // Progress 1.0 stops at bottom of last comic page (never includes end card).
        assertEquals(FastScrollTarget(2, 200), resolveFastScrollTarget(1.5f, variable, viewportWidthPx = 1000, viewportHeightPx = 800))

        // Round-trip continuous progress matches target position.
        val roundTrip = computeContinuousScrollProgress(1, 600, variable, viewportWidthPx = 1000, viewportHeightPx = 800)
        assertEquals(0.5f, roundTrip, 0.001f)
    }

    @Test
    fun resolveFastScrollTarget_handlesEmptyZeroNanAndShortComics() {
        assertEquals(FastScrollTarget(0, 0), resolveFastScrollTarget(0.5f, emptyList(), viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(0, 0), resolveFastScrollTarget(Float.NaN, listOf(1.5f, 1.5f), viewportWidthPx = 1000))
        assertEquals(FastScrollTarget(0, 0), resolveFastScrollTarget(0.5f, listOf(1.0f, 1.0f), viewportWidthPx = 1000, viewportHeightPx = 3000))
        // Zero width falls back to normalized aspect weights without pixel offset.
        assertEquals(FastScrollTarget(1, 0), resolveFastScrollTarget(0.5f, listOf(1.0f, 2.0f, 1.0f), viewportWidthPx = 0))
        // Non-finite/non-positive aspect entries safely fall back to default aspect.
        val withBadAspect = listOf(Float.NaN, 0f, -1f)
        val target = resolveFastScrollTarget(0.5f, withBadAspect, viewportWidthPx = 1000)
        assertEquals(1, target.pageIndex)
        assertEquals(0, target.offsetPx)
        // Progress computation also guards zero/NaN inputs.
        assertEquals(0f, computeContinuousScrollProgress(0, 0, emptyList(), 1000), 0.0001f)
        assertEquals(0.5f, computeContinuousScrollProgress(1, 0, listOf(1f, 1f, 1f), viewportWidthPx = 0), 0.0001f)
    }
}
