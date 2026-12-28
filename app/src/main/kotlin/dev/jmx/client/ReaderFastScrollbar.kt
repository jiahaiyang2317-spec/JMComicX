package dev.jmx.client

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

internal const val FAST_SCROLL_HIDE_DELAY_MS = 1_500L
internal const val FAST_SCROLL_FINE_PULL_DP = 36f
internal const val FAST_SCROLL_FINE_MULTIPLIER = 0.25f

internal enum class ReaderFastScrollEdge(val label: String) {
    RIGHT("右侧"),
    LEFT("左侧"),
    ;

    companion object {
        fun fromName(raw: String?): ReaderFastScrollEdge =
            entries.firstOrNull { it.name == raw } ?: RIGHT
    }
}

internal fun computeScrollbarThumbOffsetPx(
    progress: Float,
    trackHeightPx: Float,
    thumbHeightPx: Float,
): Float? {
    if (!progress.isFinite() || !trackHeightPx.isFinite() || !thumbHeightPx.isFinite()) return null
    if (trackHeightPx <= 0f) return null
    val usable = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
    if (!usable.isFinite()) return null
    val clamped = progress.coerceIn(0f, 1f)
    val result = clamped * usable
    return result.takeIf { it.isFinite() }
}

internal fun isInwardFineScroll(
    edge: ReaderFastScrollEdge,
    totalHorizontalDeltaPx: Float,
    thresholdPx: Float,
): Boolean {
    if (!totalHorizontalDeltaPx.isFinite() || !thresholdPx.isFinite() || thresholdPx <= 0f) return false
    val inward = when (edge) {
        ReaderFastScrollEdge.RIGHT -> -totalHorizontalDeltaPx
        ReaderFastScrollEdge.LEFT -> totalHorizontalDeltaPx
    }
    return inward >= thresholdPx
}

internal fun accumulateScrollbarProgress(
    currentProgress: Float,
    deltaY: Float,
    usableTrackPx: Float,
    fineMode: Boolean,
): Float {
    val safeCurrent = if (currentProgress.isFinite()) currentProgress.coerceIn(0f, 1f) else 0f
    if (!deltaY.isFinite() || !usableTrackPx.isFinite() || usableTrackPx <= 0f) return safeCurrent
    val multiplier = if (fineMode) FAST_SCROLL_FINE_MULTIPLIER else 1.0f
    val next = safeCurrent + (deltaY * multiplier) / usableTrackPx
    return if (next.isFinite()) next.coerceIn(0f, 1f) else safeCurrent
}

internal data class FastScrollTarget(
    val pageIndex: Int,
    val offsetPx: Int,
)

/**
 * Maps continuous scrollbar progress [0f, 1f] to (pageIndex, offsetPx) using cached page aspect
 * ratios (prefix sums) so dragging slides pixel-by-pixel instead of snapping page-by-page.
 * Strictly excludes any end card outside [pageAspects].
 */
internal fun resolveFastScrollTarget(
    progress: Float,
    pageAspects: List<Float>,
    viewportWidthPx: Int,
    viewportHeightPx: Int = 0,
    fallbackAspect: Float = 1.42f,
): FastScrollTarget {
    val count = pageAspects.size
    if (count == 0 || !progress.isFinite()) return FastScrollTarget(0, 0)
    if (count == 1) return FastScrollTarget(0, 0)

    val safeFallback = if (fallbackAspect.isFinite() && fallbackAspect > 0f) fallbackAspect else 1.42f
    val clampedProgress = progress.coerceIn(0f, 1f)
    val usePixels = viewportWidthPx > 0
    val scale = if (usePixels) viewportWidthPx.toDouble() else 1.0

    val heights = DoubleArray(count)
    var totalHeight = 0.0
    for (i in 0 until count) {
        val raw = pageAspects[i]
        val aspect = if (raw.isFinite() && raw > 0f) raw.toDouble() else safeFallback.toDouble()
        val h = (aspect * scale).coerceAtLeast(1.0)
        heights[i] = h
        totalHeight += h
    }
    if (!totalHeight.isFinite() || totalHeight <= 0.0) return FastScrollTarget(0, 0)

    val lastHeight = heights[count - 1]
    val maxScrollable = if (usePixels && viewportHeightPx > 0) {
        (totalHeight - viewportHeightPx.toDouble()).coerceAtLeast(0.0)
    } else {
        (totalHeight - lastHeight).coerceAtLeast(0.0)
    }
    if (!maxScrollable.isFinite() || maxScrollable <= 0.0) return FastScrollTarget(0, 0)

    val targetY = clampedProgress.toDouble() * maxScrollable
    var cumulative = 0.0
    for (i in 0 until count) {
        val h = heights[i]
        val next = cumulative + h
        if (targetY < next || i == count - 1) {
            val localOffset = (targetY - cumulative).coerceIn(0.0, h)
            val offsetPx = if (usePixels) {
                val maxOffset = (h.roundToInt() - 1).coerceAtLeast(0)
                if (localOffset.isFinite()) localOffset.roundToInt().coerceIn(0, maxOffset) else 0
            } else {
                0
            }
            return FastScrollTarget(pageIndex = i, offsetPx = offsetPx)
        }
        cumulative = next
    }
    return FastScrollTarget(pageIndex = count - 1, offsetPx = 0)
}

internal fun computeContinuousScrollProgress(
    firstVisibleIndex: Int,
    firstVisibleScrollOffsetPx: Int,
    pageAspects: List<Float>,
    viewportWidthPx: Int,
    viewportHeightPx: Int = 0,
    fallbackAspect: Float = 1.42f,
): Float {
    val count = pageAspects.size
    if (count <= 1) return 0f
    val clampedIndex = firstVisibleIndex.coerceIn(0, count - 1)
    if (viewportWidthPx <= 0) {
        return (clampedIndex.toFloat() / (count - 1).toFloat()).coerceIn(0f, 1f)
    }
    val safeFallback = if (fallbackAspect.isFinite() && fallbackAspect > 0f) fallbackAspect else 1.42f
    val scale = viewportWidthPx.toDouble()
    var totalHeight = 0.0
    var offsetBefore = 0.0
    var lastHeight = 1.0
    for (i in 0 until count) {
        val raw = pageAspects[i]
        val aspect = if (raw.isFinite() && raw > 0f) raw.toDouble() else safeFallback.toDouble()
        val h = (aspect * scale).coerceAtLeast(1.0)
        if (i < clampedIndex) offsetBefore += h
        if (i == count - 1) lastHeight = h
        totalHeight += h
    }
    if (!totalHeight.isFinite() || totalHeight <= 0.0) return 0f
    val maxScrollable = if (viewportHeightPx > 0) {
        (totalHeight - viewportHeightPx.toDouble()).coerceAtLeast(0.0)
    } else {
        (totalHeight - lastHeight).coerceAtLeast(0.0)
    }
    if (!maxScrollable.isFinite() || maxScrollable <= 0.0) return 0f
    val currentY = (offsetBefore + firstVisibleScrollOffsetPx.coerceAtLeast(0).toDouble())
        .coerceIn(0.0, maxScrollable)
    val result = (currentY / maxScrollable).toFloat()
    return if (result.isFinite()) result.coerceIn(0f, 1f) else 0f
}

internal fun fastScrollTargetPage(progress: Float, pageCount: Int): Int {
    if (pageCount <= 1 || !progress.isFinite()) return 0
    return (progress.coerceIn(0f, 1f) * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
}

internal fun formatFastScrollBubble(pageIndex: Int, pageCount: Int): String {
    val safeCount = pageCount.coerceAtLeast(1)
    val safePage = pageIndex.coerceIn(0, safeCount - 1) + 1
    val pct = (safePage * 100f / safeCount).roundToInt().coerceIn(0, 100)
    return "P.$safePage / $safeCount · $pct%"
}

/**
 * Dual-axis vertical oval pill scrollbar for strip-comic LazyColumn reading.
 * - Only rendered when [pageCount] > 1.
 * - Auto-hides after 1.5s idle; reappears while scrolling.
 * - Attaches [Modifier.systemGestureExclusion] ONLY while visible/dragging and AFTER offset().
 * - Drives scroll via a single target state + caller-side LaunchedEffect (never launches per frame).
 */
@Composable
internal fun ReaderFastScrollbar(
    pageCount: Int,
    currentPageIndex: Int,
    isListScrolling: Boolean,
    edge: ReaderFastScrollEdge,
    onDraggingChanged: (Boolean) -> Unit,
    onTargetProgressChanged: (Float, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    listProgressOverride: Float? = null,
) {
    if (pageCount <= 1) return

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val thumbWidth = 14.dp
    val thumbHeight = 52.dp
    val thumbWidthPx = with(density) { thumbWidth.toPx() }
    val thumbHeightPx = with(density) { thumbHeight.toPx() }
    val fineThresholdPx = with(density) { FAST_SCROLL_FINE_PULL_DP.dp.toPx() }
    val onDraggingChangedState = rememberUpdatedState(onDraggingChanged)
    val onTargetProgressChangedState = rememberUpdatedState(onTargetProgressChanged)

    var isDragging by remember { mutableStateOf(false) }
    var isFineMode by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var totalHorizontalDragPx by remember { mutableFloatStateOf(0f) }
    var isVisible by remember { mutableStateOf(false) }
    var lastHapticPage by remember { mutableIntStateOf(-1) }

    LaunchedEffect(isListScrolling, isDragging, currentPageIndex) {
        if (isDragging || isListScrolling) {
            isVisible = true
        } else {
            delay(FAST_SCROLL_HIDE_DELAY_MS)
            if (!isDragging && !isListScrolling) {
                isVisible = false
            }
        }
    }

    val listProgress = listProgressOverride?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        ?: if (pageCount > 1) {
            (currentPageIndex.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1).toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    val effectiveProgress = if (isDragging) dragProgress else listProgress
    val thumbAlpha by animateFloatAsState(
        targetValue = if (isVisible || isDragging) 0.94f else 0f,
        animationSpec = tween(220),
        label = "fast-scroll-alpha",
    )

    val alignment = if (edge == ReaderFastScrollEdge.RIGHT) Alignment.TopEnd else Alignment.TopStart

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val trackHeightPx = constraints.maxHeight.toFloat()
        val thumbOffsetY = computeScrollbarThumbOffsetPx(effectiveProgress, trackHeightPx, thumbHeightPx)
            ?: return@BoxWithConstraints
        val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val displayPage = fastScrollTargetPage(effectiveProgress, pageCount)

        // Bubble shown above & inward while dragging so thumb never hides current page readout.
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(alignment)
                .offset {
                    val bubbleY = (thumbOffsetY - 40f).coerceAtLeast(0f).let {
                        if (it.isFinite()) it.roundToInt() else 0
                    }
                    val bubbleX = if (edge == ReaderFastScrollEdge.RIGHT) {
                        -(thumbWidthPx + 24f).roundToInt()
                    } else {
                        (thumbWidthPx + 24f).roundToInt()
                    }
                    IntOffset(x = bubbleX, y = bubbleY)
                },
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = buildString {
                        append(formatFastScrollBubble(displayPage, pageCount))
                        if (isFineMode) append(" · 微调")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Thumb capsule: gesture exclusion ONLY while visible/dragging and strictly AFTER offset().
        val baseThumbModifier = Modifier
            .align(alignment)
            .padding(horizontal = 4.dp)
            .offset {
                val safeY = if (thumbOffsetY.isFinite()) thumbOffsetY.roundToInt() else 0
                IntOffset(x = 0, y = safeY)
            }
            .then(
                if (isVisible || isDragging) Modifier.systemGestureExclusion() else Modifier,
            )
            .width(if (isDragging) thumbWidth + 4.dp else thumbWidth)
            .height(thumbHeight)
            .graphicsLayer { alpha = thumbAlpha }
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (isDragging) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.surfaceContainerHigh
                },
            )
            .pointerInput(edge, usableTrackPx, pageCount) {
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        isVisible = true
                        isFineMode = false
                        totalHorizontalDragPx = 0f
                        dragProgress = listProgress
                        lastHapticPage = currentPageIndex
                        onDraggingChangedState.value(true)
                    },
                    onDragEnd = {
                        isDragging = false
                        isFineMode = false
                        totalHorizontalDragPx = 0f
                        onDraggingChangedState.value(false)
                    },
                    onDragCancel = {
                        isDragging = false
                        isFineMode = false
                        totalHorizontalDragPx = 0f
                        onDraggingChangedState.value(false)
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        totalHorizontalDragPx += dragAmount.x
                        val fine = isInwardFineScroll(edge, totalHorizontalDragPx, fineThresholdPx)
                        isFineMode = fine
                        val next = accumulateScrollbarProgress(
                            currentProgress = dragProgress,
                            deltaY = dragAmount.y,
                            usableTrackPx = usableTrackPx,
                            fineMode = fine,
                        )
                        dragProgress = next
                        val targetPage = fastScrollTargetPage(next, pageCount)
                        if (targetPage != lastHapticPage) {
                            lastHapticPage = targetPage
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onTargetProgressChangedState.value(next, fine)
                    },
                )
            }

        Box(modifier = baseThumbModifier) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(4.dp)
                    .fillMaxHeight(0.45f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (isDragging) {
                            MiuixTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f)
                        },
                    ),
            )
        }
    }
}
