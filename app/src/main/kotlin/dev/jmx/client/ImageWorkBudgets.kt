package dev.jmx.client

import dev.jmx.client.core.runtime.WeightedResourceGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore

/** Process-wide, not per-screen: speculative images cannot fill the host's five asynchronous slots. */
internal object ImageWorkBudgets {
    private const val MIB = 1024L * 1024L
    const val MAX_ENCODED_BYTES = 24L * MIB
    const val MAX_TEXTURE_DIMENSION_PX = 8192
    val prefetch = Semaphore(3)
    val decoderSlots = Semaphore(4)
    /** Hard cap so background preload/thumbnails always leave at least 2 decoder slots for visible pages. */
    val prefetchDecoderSlots = Semaphore(2)
    val decodeDispatcher = Dispatchers.Default.limitedParallelism(4)
    val decodeMemory = WeightedResourceGate((Runtime.getRuntime().maxMemory() / 3).coerceIn(64L * MIB, 192L * MIB))
}

internal data class SafeDecodePlan(
    val sampleSize: Int,
    val useRgb565: Boolean,
    val postScaleWidth: Int,
    val postScaleHeight: Int,
    val reservationBytes: Long,
)

/** Conservative two-bitmap + encoded + scratch estimate, before any pixel allocation. */
internal fun readerDecodeReservation(
    width: Int,
    height: Int,
    sample: Int,
    encodedBytes: Int,
    bytesPerPixel: Long = 4L,
): Long {
    require(width in 1..131_072 && height in 1..131_072 && sample > 0 && encodedBytes >= 0) { "图片尺寸无效" }
    val safeBpp = bytesPerPixel.coerceIn(2L, 4L)
    val decodedWidth = (width.toLong() + sample - 1) / sample
    val decodedHeight = (height.toLong() + sample - 1) / sample
    val scratchBytes = if (safeBpp <= 2L) 4L * 1024 * 1024 else 8L * 1024 * 1024
    return decodedWidth * decodedHeight * (safeBpp * 2L) + encodedBytes + scratchBytes
}

/**
 * Computes a guaranteed-safe decode plan for normal and oversized/ultra-tall comic pages:
 * - Normal pages that fit in ARGB_8888 within [budgetBytes] and [maxTextureDimensionPx] keep
 *   zero extra scaling copy and strict segment-aligned sampling.
 * - Oversized pages downgrade gracefully: first RGB_565 (halving pixel memory without breaking
 *   unscramble seams), then safe power-of-2 sampling, then triple-clamped post-scale (target
 *   width, GPU texture dimension cap, and memory budget). Never rejects with a hard failure.
 */
internal fun planSafeScrambledDecode(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    segmentCount: Int,
    encodedBytes: Int,
    budgetBytes: Long,
    maxTextureDimensionPx: Int = ImageWorkBudgets.MAX_TEXTURE_DIMENSION_PX,
): SafeDecodePlan {
    val safeW = sourceWidth.coerceIn(1, 131_072)
    val safeH = sourceHeight.coerceIn(1, 131_072)
    val safeEncoded = encodedBytes.coerceAtLeast(0)
    val safeBudget = budgetBytes.coerceAtLeast(16L * 1024 * 1024)
    val safeMaxTex = maxTextureDimensionPx.coerceAtLeast(512)

    val alignedSample = readerScrambledSampleSize(safeW, safeH, targetWidth, segmentCount).coerceAtLeast(1)
    val alignedDecodedW = (safeW + alignedSample - 1) / alignedSample
    val alignedDecodedH = (safeH + alignedSample - 1) / alignedSample
    val argbReservation = readerDecodeReservation(safeW, safeH, alignedSample, safeEncoded, bytesPerPixel = 4L)
    if (argbReservation <= safeBudget && alignedDecodedW <= safeMaxTex && alignedDecodedH <= safeMaxTex) {
        return SafeDecodePlan(
            sampleSize = alignedSample,
            useRgb565 = false,
            postScaleWidth = alignedDecodedW,
            postScaleHeight = alignedDecodedH,
            reservationBytes = argbReservation,
        )
    }

    // Step 1: try RGB_565 at the segment-aligned sample size (halves RAM, zero seam risk).
    val rgb565AlignedRes = readerDecodeReservation(safeW, safeH, alignedSample, safeEncoded, bytesPerPixel = 2L)
    var chosenSample = alignedSample
    var chosenRes = rgb565AlignedRes
    if (chosenRes > safeBudget) {
        // Step 2: increase power-of-2 sample until estimated peak fits safeBudget.
        var candidate = alignedSample
        while (candidate < 16) {
            val next = candidate * 2
            val nextRes = readerDecodeReservation(safeW, safeH, next, safeEncoded, bytesPerPixel = 2L)
            candidate = next
            chosenSample = candidate
            chosenRes = nextRes
            if (chosenRes <= safeBudget) break
        }
    }

    val decodedW = ((safeW + chosenSample - 1) / chosenSample).coerceAtLeast(1)
    val decodedH = ((safeH + chosenSample - 1) / chosenSample).coerceAtLeast(1)

    // Step 3: triple-clamp final output dimensions: target width, GPU max texture, memory budget.
    var scale = 1.0
    if (targetWidth in 1 until decodedW) {
        scale = minOf(scale, targetWidth.toDouble() / decodedW.toDouble())
    }
    if (decodedW > safeMaxTex) {
        scale = minOf(scale, safeMaxTex.toDouble() / decodedW.toDouble())
    }
    if (decodedH > safeMaxTex) {
        scale = minOf(scale, safeMaxTex.toDouble() / decodedH.toDouble())
    }
    val maxPixelsForBudget = (safeBudget / 4L).coerceAtLeast(65_536L).toDouble()
    val currentPixels = (decodedW.toDouble() * scale) * (decodedH.toDouble() * scale)
    if (currentPixels > maxPixelsForBudget && currentPixels > 0.0) {
        scale *= kotlin.math.sqrt(maxPixelsForBudget / currentPixels)
    }

    val finalW = (decodedW * scale).toInt().coerceIn(1, decodedW)
    val finalH = (decodedH * scale).toInt().coerceIn(1, decodedH)

    return SafeDecodePlan(
        sampleSize = chosenSample,
        useRgb565 = true,
        postScaleWidth = finalW,
        postScaleHeight = finalH,
        reservationBytes = chosenRes.coerceIn(1L, safeBudget),
    )
}
