package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageWorkBudgetsTest {

    private val mib = 1024L * 1024L

    @Test
    fun normalPage_keepsArgb8888AndZeroExtraCopy() {
        val plan = planSafeScrambledDecode(
            sourceWidth = 1080,
            sourceHeight = 1520,
            targetWidth = 1080,
            segmentCount = 10,
            encodedBytes = 400_000,
            budgetBytes = 96L * mib,
        )
        assertFalse(plan.useRgb565)
        assertEquals(1, plan.sampleSize)
        assertEquals(1080, plan.postScaleWidth)
        assertEquals(1520, plan.postScaleHeight)
        assertTrue(plan.reservationBytes in 1L..(96L * mib))
    }

    @Test
    fun ultraTallOrOversizedPage_downgradesGracefullyWithoutExceedingBudgetOrTextureCap() {
        val budget = 64L * mib
        val plan = planSafeScrambledDecode(
            sourceWidth = 1400,
            sourceHeight = 24_000,
            targetWidth = 1080,
            segmentCount = 10,
            encodedBytes = (6L * mib).toInt(),
            budgetBytes = budget,
            maxTextureDimensionPx = 8192,
        )
        assertTrue(plan.useRgb565)
        assertTrue(plan.postScaleWidth in 1..1080)
        assertTrue(plan.postScaleHeight in 1..8192)
        assertTrue(plan.reservationBytes in 1L..budget)
    }

    @Test
    fun prefetchConcurrency_isStrictlySmallerThanForegroundDecoderSlots() {
        assertTrue(
            ImageWorkBudgets.prefetchDecoderSlots.availablePermits < ImageWorkBudgets.decoderSlots.availablePermits,
        )
        assertTrue(ImageWorkBudgets.decoderSlots.availablePermits - ImageWorkBudgets.prefetchDecoderSlots.availablePermits >= 2)
    }
}
