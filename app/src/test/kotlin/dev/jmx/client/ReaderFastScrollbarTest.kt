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
}
