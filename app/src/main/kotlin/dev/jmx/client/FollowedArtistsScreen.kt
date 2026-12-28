package dev.jmx.client

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import dev.jmx.client.core.runtime.JmxCore
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Favorites
import top.yukonga.miuix.kmp.icon.extended.FavoritesFill
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun FollowedArtistsScreen(
    innerPadding: PaddingValues,
    repository: FollowedArtistRepository,
    core: JmxCore,
    imageHost: String,
    onOpenArtistSearch: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val artists by repository.artists.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var pendingUnfollow by remember { mutableStateOf<FollowedArtist?>(null) }

    fun triggerCheckUpdates() {
        if (checking || artists.isEmpty()) return
        checking = true
        checkError = null
        scope.launch {
            try {
                val summary = repository.checkAllUpdates(core)
                if (coroutineContext.isActive) {
                    val notice = when {
                        summary.failedCount == summary.checkedCount && summary.checkedCount > 0 -> {
                            checkError = NETWORK_RETRY_MEME
                            NETWORK_RETRY_MEME
                        }
                        summary.updatedCount > 0 ->
                            "检查完成：${summary.updatedCount} 位画师有新作" +
                                if (summary.failedCount > 0) "（${summary.failedCount} 位跳过）" else ""
                        else ->
                            "检查完成：暂无新作" +
                                if (summary.failedCount > 0) "（${summary.failedCount} 位跳过）" else ""
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (coroutineContext.isActive) {
                    checkError = NETWORK_RETRY_MEME
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, NETWORK_RETRY_MEME, Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                checking = false
            }
        }
    }

    val unfollowTarget = pendingUnfollow
    WindowDialog(
        show = unfollowTarget != null,
        title = "取消关注",
        summary = unfollowTarget?.let { "确定取消关注画师「${it.artistName}」？" },
        onDismissRequest = { pendingUnfollow = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = { pendingUnfollow = null },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "确认",
                onClick = {
                    val target = pendingUnfollow
                    pendingUnfollow = null
                    if (target != null) {
                        scope.launch {
                            repository.remove(target.artistKey)
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface)
            .padding(
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding(),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val newCount = artists.count { it.hasNewUpdate }
            Text(
                text = if (artists.isEmpty()) {
                    "尚未关注画师"
                } else {
                    "共 ${artists.size} 位画师" + if (newCount > 0) " · $newCount 位有更新" else ""
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = ::triggerCheckUpdates,
                enabled = !checking && artists.isNotEmpty(),
                shape = CircleShape,
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (checking) {
                        CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = MiuixIcons.Refresh,
                            contentDescription = "检查更新",
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = if (checking) "检查中" else "检查更新",
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Medium,
                        color = if (!checking && artists.isNotEmpty()) {
                            MiuixTheme.colorScheme.primary
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                    )
                }
            }
        }

        if (checkError != null && artists.isNotEmpty()) {
            Surface(
                onClick = ::triggerCheckUpdates,
                shape = RoundedCornerShape(10.dp),
                color = MiuixTheme.colorScheme.error.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text(
                    text = checkError.orEmpty(),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (artists.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "可在作品详情页或阅读器末页点击「+ 关注」追更喜欢的画师",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = artists, key = { it.artistKey }) { artist ->
                    val coverUrl = remember(artist.latestAlbumId, artist.avatarCoverUrl, imageHost) {
                        resolveFollowedArtistCoverUrl(artist, imageHost)
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch {
                                    repository.markSeen(artist.artistKey)
                                }
                                onOpenArtistSearch(artist.artistName)
                            },
                        cornerRadius = 14.dp,
                        insideMargin = PaddingValues(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                val fallbackInitial = artist.artistName.firstOrNull()?.uppercase() ?: "?"
                                if (coverUrl == null) {
                                    Text(
                                        text = fallbackInitial,
                                        style = MiuixTheme.textStyles.title3,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                } else {
                                    SubcomposeAsyncImage(
                                        model = buildCoverRequest(context, coverUrl),
                                        contentDescription = artist.artistName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                        error = {
                                            Text(
                                                text = fallbackInitial,
                                                style = MiuixTheme.textStyles.title3,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            )
                                        },
                                        success = { SubcomposeAsyncImageContent() },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = artist.artistName,
                                        style = MiuixTheme.textStyles.body2,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (artist.hasNewUpdate) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MiuixTheme.colorScheme.error,
                                        ) {
                                            Text(
                                                text = "NEW",
                                                style = MiuixTheme.textStyles.footnote2,
                                                fontWeight = FontWeight.Bold,
                                                color = MiuixTheme.colorScheme.onError,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    if (artist.isSpecialFollow) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MiuixTheme.colorScheme.primaryContainer,
                                        ) {
                                            Text(
                                                text = "特别关注",
                                                style = MiuixTheme.textStyles.footnote2,
                                                color = MiuixTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = artist.latestAlbumTitle.ifBlank {
                                        if (artist.latestAlbumId.isNotBlank()) "JM${artist.latestAlbumId}" else "暂无作品记录"
                                    },
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "上次检查：${formatArtistCheckTime(artist.lastCheckedAtMs)}",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        repository.setSpecialFollow(artist.artistKey, !artist.isSpecialFollow)
                                    }
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (artist.isSpecialFollow) MiuixIcons.FavoritesFill else MiuixIcons.Favorites,
                                    contentDescription = if (artist.isSpecialFollow) "取消特别关注" else "设为特别关注",
                                    tint = if (artist.isSpecialFollow) {
                                        MiuixTheme.colorScheme.primary
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceVariantActions
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { pendingUnfollow = artist },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Delete,
                                    contentDescription = "取消关注 ${artist.artistName}",
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
