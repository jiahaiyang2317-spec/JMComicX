package dev.jmx.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * Pure JVM single-flight guard ensuring next-chapter prefetch runs at most once per [nextChapterId].
 */
internal class ReaderNextChapterWarmupGuard {
    private val lock = Any()
    private val startedChapterIds = HashSet<String>()

    fun tryBegin(nextChapterId: String): Boolean {
        if (nextChapterId.isBlank()) return false
        synchronized(lock) {
            return startedChapterIds.add(nextChapterId)
        }
    }

    fun markFailed(nextChapterId: String) {
        synchronized(lock) {
            startedChapterIds.remove(nextChapterId)
        }
    }

    fun reset() {
        synchronized(lock) {
            startedChapterIds.clear()
        }
    }
}

/**
 * Unified trailing end card for vertical strip-comic LazyColumn reading.
 * Intentionally excluded from `0..pages.lastIndex` for scrollbar, long-press save, and progress.
 */
@Composable
internal fun ReaderEndCard(
    nextChapterTitle: String?,
    totalChapters: Int,
    authorName: String?,
    onNextChapter: (() -> Unit)?,
    onFavoriteClick: (() -> Unit)?,
    onAuthorClick: ((String) -> Unit)?,
    onBackToDetail: () -> Unit,
    modifier: Modifier = Modifier,
    authors: List<String> = emptyList(),
    followedArtistKeys: Set<String> = emptySet(),
    onToggleFollowArtist: ((String) -> Unit)? = null,
) {
    val parsedAuthors = remember(authorName, authors) {
        ArtistNameParser.parseAll(if (authors.isNotEmpty()) authors else listOfNotNull(authorName))
    }
    val primaryAuthor = parsedAuthors.firstOrNull()
    val allFollowed = parsedAuthors.isNotEmpty() && parsedAuthors.all { ArtistNameParser.normalizeKey(it) in followedArtistKeys }
    val anyFollowed = parsedAuthors.any { ArtistNameParser.normalizeKey(it) in followedArtistKeys }
    var showArtistPicker by remember { mutableStateOf(false) }

    WindowDialog(
        show = showArtistPicker && parsedAuthors.size > 1 && onToggleFollowArtist != null,
        title = "关注画师",
        onDismissRequest = { showArtistPicker = false },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            parsedAuthors.forEach { artist ->
                val followed = ArtistNameParser.normalizeKey(artist) in followedArtistKeys
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = artist,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = { onToggleFollowArtist?.invoke(artist) },
                        shape = CircleShape,
                        color = if (followed) MiuixTheme.colorScheme.surfaceContainerHigh else MiuixTheme.colorScheme.primary,
                    ) {
                        Text(
                            text = if (followed) "已关注" else "+ 关注",
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.Medium,
                            color = if (followed) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(
                text = "完成",
                onClick = { showArtistPicker = false },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 28.dp),
        shape = RoundedCornerShape(20.dp),
        color = MiuixTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!nextChapterTitle.isNullOrBlank() && onNextChapter != null) {
                Text(
                    text = "本话已读完",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "下一话：《$nextChapterTitle》",
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(16.dp))
                TextButton(
                    text = "继续下一话《$nextChapterTitle》",
                    onClick = onNextChapter,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            } else {
                Text(
                    text = if (totalChapters <= 1) "本篇已读完" else "已追至最新话",
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "感谢阅读，你可以收藏本作品或返回详情页查看评论",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onFavoriteClick != null) {
                    TextButton(
                        text = "收藏 / 资料夹",
                        onClick = onFavoriteClick,
                        modifier = Modifier.weight(1f),
                    )
                }
                TextButton(
                    text = "返回详情页",
                    onClick = onBackToDetail,
                    modifier = Modifier.weight(1f),
                )
            }
            if (primaryAuthor != null && (onAuthorClick != null || onToggleFollowArtist != null)) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onAuthorClick != null) {
                        TextButton(
                            text = "看该画师更多作品（$primaryAuthor）",
                            onClick = { onAuthorClick(primaryAuthor) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (onToggleFollowArtist != null) {
                        val isSingleFollowed = if (parsedAuthors.size == 1) anyFollowed else allFollowed
                        Surface(
                            onClick = {
                                if (parsedAuthors.size == 1) {
                                    onToggleFollowArtist(primaryAuthor)
                                } else {
                                    showArtistPicker = true
                                }
                            },
                            shape = CircleShape,
                            color = if (isSingleFollowed) {
                                MiuixTheme.colorScheme.surfaceContainerHigh
                            } else {
                                MiuixTheme.colorScheme.primary
                            },
                        ) {
                            Text(
                                text = when {
                                    parsedAuthors.size > 1 && anyFollowed -> "已关注(${parsedAuthors.count { ArtistNameParser.normalizeKey(it) in followedArtistKeys }})"
                                    parsedAuthors.size > 1 -> "+ 关注"
                                    isSingleFollowed -> "已关注"
                                    else -> "+ 关注"
                                },
                                style = MiuixTheme.textStyles.footnote1,
                                fontWeight = FontWeight.Medium,
                                color = if (isSingleFollowed) {
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                } else {
                                    MiuixTheme.colorScheme.onPrimary
                                },
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
