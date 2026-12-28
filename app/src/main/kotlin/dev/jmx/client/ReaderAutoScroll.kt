package dev.jmx.client

import kotlin.math.roundToInt

internal const val AUTO_SCROLL_MIN_SPEED_DP = 15f
internal const val AUTO_SCROLL_MAX_SPEED_DP = 180f
internal const val AUTO_SCROLL_DEFAULT_SPEED_DP = 45f
internal const val AUTO_SCROLL_SPEED_STEP_DP = 5f

internal const val AUTO_SCROLL_MIN_PAUSE_SEC = 2.0f
internal const val AUTO_SCROLL_MAX_PAUSE_SEC = 5.0f
internal const val AUTO_SCROLL_DEFAULT_PAUSE_SEC = 3.0f
internal const val AUTO_SCROLL_PAUSE_STEP_SEC = 0.5f

internal const val AUTO_SCROLL_MAX_FRAME_DELTA_SEC = 0.05f
internal const val AUTO_SCROLL_BEAT_VIEWPORT_FRACTION = 0.65f
internal const val AUTO_SCROLL_LOADING_TIMEOUT_MS = 8_000L
internal const val AUTO_SCROLL_TOUCH_RESUME_DELAY_MS = 800L
internal const val AUTO_SCROLL_PILL_IDLE_ALPHA_DELAY_MS = 3_000L
internal const val AUTO_SCROLL_DRAG_PAUSE_THRESHOLD_DP = 12f
internal const val AUTO_SCROLL_MAX_ZOOM_SCALE = 1.05f

internal enum class ReaderAutoScrollMode(val label: String) {
    CONTINUOUS("连续匀速"),
    BEAT_PAUSE("节拍停顿"),
    ;

    companion object {
        fun fromName(raw: String?): ReaderAutoScrollMode =
            entries.firstOrNull { it.name == raw } ?: CONTINUOUS
    }
}

/**
 * Pure derived state machine eliminating fighting between menu, touch, save dialog, loading,
 * zoom scale, lifecycle, and floating pill states.
 */
internal data class ReaderAutoScrollState(
    val autoScrollEnabled: Boolean = false,
    val pausedByUser: Boolean = false,
    val pausedByTouch: Boolean = false,
    val menuVisible: Boolean = false,
    val isAdjustingSpeed: Boolean = false,
    val saveDialogVisible: Boolean = false,
    val pausedByLoading: Boolean = false,
    val pausedByFastScrollbar: Boolean = false,
    val pausedByThumbnailSheet: Boolean = false,
    val scale: Float = 1f,
    val isLifecycleResumed: Boolean = true,
) {
    val shouldActivelyScroll: Boolean
        get() = autoScrollEnabled &&
            !pausedByUser &&
            !pausedByTouch &&
            (!menuVisible || isAdjustingSpeed) &&
            !saveDialogVisible &&
            !pausedByLoading &&
            !pausedByFastScrollbar &&
            !pausedByThumbnailSheet &&
            scale <= AUTO_SCROLL_MAX_ZOOM_SCALE &&
            isLifecycleResumed

    val shouldShowPill: Boolean
        get() = autoScrollEnabled && !menuVisible && !pausedByThumbnailSheet
}

internal fun clampAutoScrollSpeed(speedDpPerSec: Float): Float {
    if (!speedDpPerSec.isFinite()) return AUTO_SCROLL_DEFAULT_SPEED_DP
    return speedDpPerSec.coerceIn(AUTO_SCROLL_MIN_SPEED_DP, AUTO_SCROLL_MAX_SPEED_DP)
}

internal fun snapAutoScrollSpeed(speedDpPerSec: Float): Float {
    val clamped = clampAutoScrollSpeed(speedDpPerSec)
    val snapped = ((clamped / AUTO_SCROLL_SPEED_STEP_DP).roundToInt() * AUTO_SCROLL_SPEED_STEP_DP)
    return clampAutoScrollSpeed(snapped)
}

internal fun stepAutoScrollSpeed(currentDpPerSec: Float, deltaSteps: Int): Float =
    snapAutoScrollSpeed(currentDpPerSec + deltaSteps * AUTO_SCROLL_SPEED_STEP_DP)

internal fun clampAutoScrollPauseSeconds(seconds: Float): Float {
    if (!seconds.isFinite()) return AUTO_SCROLL_DEFAULT_PAUSE_SEC
    return seconds.coerceIn(AUTO_SCROLL_MIN_PAUSE_SEC, AUTO_SCROLL_MAX_PAUSE_SEC)
}

internal fun snapAutoScrollPauseSeconds(seconds: Float): Float {
    val clamped = clampAutoScrollPauseSeconds(seconds)
    val snapped = ((clamped / AUTO_SCROLL_PAUSE_STEP_SEC).roundToInt() * AUTO_SCROLL_PAUSE_STEP_SEC)
    return clampAutoScrollPauseSeconds(snapped)
}

internal fun clampFrameDeltaSeconds(deltaNanos: Long): Float {
    if (deltaNanos <= 0L) return 0f
    return (deltaNanos / 1_000_000_000f).coerceAtMost(AUTO_SCROLL_MAX_FRAME_DELTA_SEC)
}

/**
 * Floating-point sub-pixel accumulator so 90Hz/120Hz displays at low speed (e.g. 15 dp/s)
 * accumulate fractional pixels instead of rounding to 0px and stalling forever.
 */
internal class SubPixelScrollAccumulator {
    var pendingPx: Float = 0f
        private set

    fun addAndExtractStep(deltaPx: Float): Int {
        if (!deltaPx.isFinite() || deltaPx <= 0f) return 0
        pendingPx += deltaPx
        return if (pendingPx >= 1f) pendingPx.toInt() else 0
    }

    fun consume(consumedPx: Float) {
        if (!consumedPx.isFinite() || consumedPx <= 0f) return
        pendingPx = (pendingPx - consumedPx).coerceAtLeast(0f)
    }

    fun reset() {
        pendingPx = 0f
    }
}

internal fun beatTargetDistancePx(viewportHeightPx: Int): Float {
    if (viewportHeightPx <= 0) return 0f
    return viewportHeightPx * AUTO_SCROLL_BEAT_VIEWPORT_FRACTION
}

internal fun shouldPauseAutoScrollForLoading(
    activeOrNextPageLoading: Boolean,
    waitingMillis: Long,
): Boolean = activeOrNextPageLoading && waitingMillis < AUTO_SCROLL_LOADING_TIMEOUT_MS

internal enum class BeatStepOutcome {
    WAIT_MEASURE,
    CONTINUE,
    PAUSE_NOW,
    REACHED_BOTTOM,
}

internal fun evaluateBeatStep(
    viewportHeightPx: Int,
    accumulatedSegmentPx: Float,
    consumedPx: Float,
    canScrollForward: Boolean,
    issuedStep: Boolean,
): BeatStepOutcome {
    if (viewportHeightPx <= 0) return BeatStepOutcome.WAIT_MEASURE
    if (issuedStep && consumedPx == 0f && !canScrollForward) return BeatStepOutcome.REACHED_BOTTOM
    if (accumulatedSegmentPx >= beatTargetDistancePx(viewportHeightPx)) return BeatStepOutcome.PAUSE_NOW
    return BeatStepOutcome.CONTINUE
}
