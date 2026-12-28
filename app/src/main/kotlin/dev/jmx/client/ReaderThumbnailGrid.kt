package dev.jmx.client

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.sync.Semaphore
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val READER_THUMBNAIL_WIDTH_PX = 280
internal const val READER_THUMBNAIL_MAX_DECODE_CONCURRENCY = 2
internal val readerThumbnailDecodeSemaphore = Semaphore(READER_THUMBNAIL_MAX_DECODE_CONCURRENCY)

/**
 * 3-column thumbnail grid sheet for fast page jumping.
 * - Reuses the exact same diskCacheKey as the main reader (no re-download).
 * - Isolates memoryCacheKey with "_thumb" suffix (no high-res cache pollution).
 * - Intercepts system back with BackHandler so closing thumbnails never exits the reader.
 */
@Composable
internal fun ReaderThumbnailGridOverlay(
    show: Boolean,
    pages: List<ReaderPage>,
    currentPageIndex: Int,
    activeGlobalHost: String,
    lockedPageUrls: Map<Int, String>,
    onSelectPage: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = show, onBack = onDismiss)
    AnimatedVisibility(
        visible = show,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize(),
    ) {
        val context = LocalContext.current
        val gridState = rememberLazyGridState()
        LaunchedEffect(show, currentPageIndex, pages.size) {
            if (show && currentPageIndex in pages.indices) {
                gridState.scrollToItem(currentPageIndex)
            }
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MiuixTheme.colorScheme.surface.copy(alpha = 0.98f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "缩略图速览",
                            style = MiuixTheme.textStyles.title4,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "共 ${pages.size} 页 · 当前第 ${currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)) + 1} 页",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(text = "关闭", onClick = onDismiss)
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(
                        items = pages,
                        key = { page -> "thumb-${page.cacheKey}" },
                    ) { page ->
                        val isCurrent = page.index == currentPageIndex
                        val effectiveUrl = lockedPageUrls[page.index]
                            ?: (page.resource as? ReaderPageResource.OnlineJm)?.let {
                                replaceImageUrlHost(it.url, activeGlobalHost)
                            }
                        val request = remember(page.cacheKey, effectiveUrl) {
                            buildReaderImageRequest(
                                context = context,
                                page = page,
                                retryKey = 0,
                                viewportWidthPx = READER_THUMBNAIL_WIDTH_PX,
                                overrideUrl = effectiveUrl,
                                thumbnailMode = true,
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = if (isCurrent) 2.dp else 1.dp,
                                    color = if (isCurrent) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.outline.copy(alpha = 0.2f)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { onSelectPage(page.index) }
                                .padding(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MiuixTheme.colorScheme.surfaceContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                AsyncImage(
                                    model = request,
                                    contentDescription = "第 ${page.index + 1} 页缩略图",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${page.index + 1}",
                                style = MiuixTheme.textStyles.footnote2,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) {
                                    MiuixTheme.colorScheme.primary
                                } else {
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
