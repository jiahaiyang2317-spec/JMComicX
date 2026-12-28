package dev.jmx.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
) {
    val cleanAuthor = authorName?.trim()?.takeIf { it.isNotEmpty() }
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
            if (cleanAuthor != null && onAuthorClick != null) {
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    text = "看该画师更多作品（$cleanAuthor）",
                    onClick = { onAuthorClick(cleanAuthor) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
