package dev.jmx.client

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import dev.jmx.client.core.api.ActionResult
import dev.jmx.client.core.api.AlbumDetail
import dev.jmx.client.core.api.AlbumChapter
import dev.jmx.client.core.api.CommentItem
import dev.jmx.client.core.api.CommentPage
import dev.jmx.client.core.result.JmxError
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.network.backgroundNetwork
import dev.jmx.client.core.runtime.publicRead
import dev.jmx.client.core.runtime.JmxCore
import dev.jmx.client.effect.BlurredBar
import dev.jmx.client.effect.TopBarBlurStyle
import dev.jmx.client.effect.rememberBarBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.FabPosition
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Favorites
import top.yukonga.miuix.kmp.icon.extended.FavoritesFill
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Send
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

internal data class AlbumDetailTransitionRequest(
    val album: HomeAlbum,
    val sourceBounds: Rect?,
    val origin: AlbumDetailOrigin,
)

internal enum class AlbumDetailOrigin { HOME, SEARCH, ACCOUNT, BOOKSHELF, DOWNLOADS, DISCOVERY }

@Composable
internal fun AlbumDetailTransitionHost(
    request: AlbumDetailTransitionRequest,
    repository: AlbumDetailRepository,
    readerActive: Boolean,
    authenticated: Boolean,
    onRequireLogin: () -> Unit,
    bookshelfRepository: BookshelfRepository,
    onBookshelfChanged: () -> Unit,
    onFavoriteChanged: (Boolean) -> Unit,
    onSearchRequested: (String) -> Unit,
    onStartReading: (ReaderLaunchRequest) -> Unit,
    onDismiss: () -> Unit,
    onChaptersLoaded: (String, Int) -> Unit = { _, _ -> },
    favoriteRepository: AccountDataRepository,
    sessionRevision: Int,
    offlineAlbum: OfflineAlbum? = null,
    offlineManifest: ReaderOfflineManifest? = null,
    onDownload: (HomeAlbum, AlbumDetail, Set<String>) -> Unit,
    topBarBlurStyle: TopBarBlurStyle = TopBarBlurStyle.GAUSSIAN,
    blockedTags: Set<String> = emptySet(),
    onAddBlockedTag: (String) -> Boolean = { false },
    accountUserId: String? = null,
    taskAccountKey: String? = null,
) {
    val transitionProgress = remember(request.album.id) { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    var targetBounds by remember(request.album.id) { mutableStateOf<Rect?>(null) }
    var hasEntered by remember(request.album.id) { mutableStateOf(false) }
    var isExiting by remember(request.album.id) { mutableStateOf(false) }
    var hasDismissed by remember(request.album.id) { mutableStateOf(false) }
    var searchAfterExit by remember(request.album.id) { mutableStateOf<String?>(null) }

    fun dismissOnce() {
        if (!hasDismissed) {
            hasDismissed = true
            onDismiss()
        }
    }

    fun exitDetail(searchQuery: String? = null) {
        searchQuery?.trim()?.takeIf(String::isNotEmpty)?.let { searchAfterExit = it }
        if (isExiting) return
        isExiting = true
        coroutineScope.launch {
            try {
                transitionProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = DETAIL_EXIT_DURATION_MILLIS,
                        easing = DetailTransitionEasing,
                    ),
                )
            } finally {
                withContext(NonCancellable) {
                    transitionProgress.snapTo(0f)
                    dismissOnce()
                    searchAfterExit?.let(onSearchRequested)
                }
            }
        }
    }

    BackHandler(onBack = { exitDetail() })

    LaunchedEffect(targetBounds) {
        if (targetBounds != null && !hasEntered) {
            hasEntered = true
            transitionProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = DETAIL_ENTER_DURATION_MILLIS,
                    easing = DetailTransitionEasing,
                ),
            )
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val pageWidthPx = constraints.maxWidth.toFloat()
        val progress = transitionProgress.value
        val blockerInteractionSource = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
                .clickable(
                    interactionSource = blockerInteractionSource,
                    indication = null,
                    onClick = {},
                ),
        )

        AlbumDetailScreen(
            album = request.album,
            repository = repository,
            readerActive = readerActive,
            authenticated = authenticated,
            onRequireLogin = onRequireLogin,
            bookshelfRepository = bookshelfRepository,
            onBookshelfChanged = onBookshelfChanged,
            onFavoriteChanged = onFavoriteChanged,
            onSearchRequested = { query -> exitDetail(query) },
            onStartReading = onStartReading,
            showCover = request.sourceBounds == null ||
                (hasEntered && progress >= 0.999f && !isExiting),
            onBack = { exitDetail() },
            onCoverTargetChanged = { bounds -> targetBounds = bounds },
            onChaptersLoaded = onChaptersLoaded,
            favoriteRepository = favoriteRepository,
            sessionRevision = sessionRevision,
            offline = request.origin == AlbumDetailOrigin.DOWNLOADS,
            offlineAlbum = offlineAlbum,
            offlineManifest = offlineManifest,
            onDownload = onDownload,
            topBarBlurStyle = topBarBlurStyle,
            blockedTags = blockedTags,
            onAddBlockedTag = onAddBlockedTag,
            accountUserId = accountUserId,
            taskAccountKey = taskAccountKey,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(2f)
                .graphicsLayer {
                    translationX = pageWidthPx * (1f - progress)
                },
        )

        val source = request.sourceBounds
        val destination = targetBounds
        if (source != null && (destination == null || !hasEntered || progress < 0.999f || isExiting)) {
            val animatedBounds = if (destination == null) {
                source
            } else {
                curvedCoverBounds(
                    start = source,
                    end = destination,
                    progress = progress,
                    maxBend = pageWidthPx * 0.26f,
                )
            }
            AsyncImage(
                model = buildCoverRequest(LocalContext.current, request.album.coverUrl),
                contentDescription = request.album.name,
                modifier = Modifier
                    .zIndex(4f)
                    .offset {
                        IntOffset(
                            x = animatedBounds.left.roundToInt(),
                            y = animatedBounds.top.roundToInt(),
                        )
                    }
                    .size(
                        width = with(density) { animatedBounds.width.toDp() },
                        height = with(density) { animatedBounds.height.toDp() },
                    )
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun AlbumDetailScreen(
    album: HomeAlbum,
    repository: AlbumDetailRepository,
    readerActive: Boolean,
    authenticated: Boolean,
    onRequireLogin: () -> Unit,
    bookshelfRepository: BookshelfRepository,
    onBookshelfChanged: () -> Unit,
    onFavoriteChanged: (Boolean) -> Unit,
    onSearchRequested: (String) -> Unit,
    onStartReading: (ReaderLaunchRequest) -> Unit,
    showCover: Boolean,
    onBack: () -> Unit,
    onCoverTargetChanged: (Rect) -> Unit,
    onChaptersLoaded: (String, Int) -> Unit = { _, _ -> },
    favoriteRepository: AccountDataRepository,
    sessionRevision: Int,
    offline: Boolean,
    offlineAlbum: OfflineAlbum? = null,
    offlineManifest: ReaderOfflineManifest? = null,
    onDownload: (HomeAlbum, AlbumDetail, Set<String>) -> Unit,
    topBarBlurStyle: TopBarBlurStyle = TopBarBlurStyle.GAUSSIAN,
    blockedTags: Set<String> = emptySet(),
    onAddBlockedTag: (String) -> Boolean = { false },
    accountUserId: String? = null,
    taskAccountKey: String? = null,
    modifier: Modifier = Modifier,
) {
    var state by remember(album.id) { mutableStateOf<AlbumDetailUiState>(AlbumDetailUiState.Loading) }
    var selectedTab by rememberSaveable(album.id) { mutableIntStateOf(0) }
    var retryKey by remember(album.id) { mutableIntStateOf(0) }
    var pageSummary by remember(album.id) { mutableStateOf<AlbumPageSummary>(AlbumPageSummary.Loading) }
    var pendingAction by remember(album.id) { mutableStateOf<DetailAccountAction?>(null) }
    var actionError by remember(album.id) { mutableStateOf<String?>(null) }
    var showCommentComposer by rememberSaveable(album.id) { mutableStateOf(false) }
    var replyCommentId by rememberSaveable(album.id) { mutableStateOf<String?>(null) }
    var replyCommentUsername by rememberSaveable(album.id) { mutableStateOf<String?>(null) }
    var commentInlineHint by remember(album.id) { mutableStateOf<String?>(null) }
    var commentCooldownUntilMs by remember(accountUserId) { mutableStateOf(0L) }
    var commentCooldownMaxMs by remember(accountUserId) { mutableStateOf(COMMENT_GLOBAL_COOLDOWN_MS) }
    var commentCooldownIsMeltdown by remember(accountUserId) { mutableStateOf(false) }
    var commentCooldownSeconds by remember(accountUserId) { mutableIntStateOf(0) }
    var commentDraftText by remember(accountUserId, album.id, replyCommentId) { mutableStateOf("") }
    var commentDraftLoadedKey by remember(accountUserId, album.id) { mutableStateOf<String?>(null) }
    var recentCommentHistory by remember(accountUserId) { mutableStateOf<List<CommentHistoryEntry>>(emptyList()) }
    var pendingBlockTag by remember(album.id) { mutableStateOf<String?>(null) }
    var inBookshelf by remember(album.id, bookshelfRepository) {
        mutableStateOf(bookshelfRepository.contains(album.id))
    }
    var resumeEntry by remember(album.id, bookshelfRepository) {
        mutableStateOf(bookshelfRepository.entry(album.id))
    }
    var savedComicRecord by remember(album.id) { mutableStateOf<ReaderComicRecord?>(null) }
    var resumeRefreshTick by remember(album.id) { mutableIntStateOf(0) }
    var showBookshelfGroupPicker by remember(album.id) { mutableStateOf(false) }
    var showFavoriteFolderPicker by remember(album.id) { mutableStateOf(false) }
    var favoriteFolderError by remember(album.id) { mutableStateOf<String?>(null) }
    var showDownloadPicker by remember(album.id) { mutableStateOf(false) }
    val applicationContext = LocalContext.current.applicationContext
    val offlineProgress = remember(applicationContext) { OfflineReadingProgressStore(applicationContext) }
    val comicStateStore = remember(applicationContext) { ReaderComicStateStore(applicationContext) }
    val commentSafeguardStore = remember(applicationContext) { CommentSafeguardStore(applicationContext) }
    val commentDraftStore = remember(applicationContext) { CommentDraftStore(applicationContext) }
    val taskCenterStore = remember(applicationContext) { TaskCenterStore.get(applicationContext) }
    val followedArtistRepo = remember(applicationContext) { FollowedArtistRepository.get(applicationContext) }
    val followedArtists by followedArtistRepo.artists.collectAsState()
    val followedArtistKeys = remember(followedArtists) { followedArtists.map { it.artistKey }.toSet() }
    val activeDraftKey = remember(accountUserId, album.id, replyCommentId) {
        commentDraftKey(
            accountKey = accountUserId?.trim().orEmpty(),
            albumId = album.id,
            replyCommentId = replyCommentId,
        )
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val hapticFeedback = LocalHapticFeedback.current
    val pageBackdrop = rememberBarBackdrop()

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                resumeRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(album.id, readerActive, resumeRefreshTick, comicStateStore, bookshelfRepository) {
        if (!readerActive) {
            savedComicRecord = comicStateStore.load(album.id)
            resumeEntry = bookshelfRepository.entry(album.id)
            inBookshelf = resumeEntry != null
        }
    }

    LaunchedEffect(accountUserId, showCommentComposer, resumeRefreshTick, commentSafeguardStore) {
        val uid = accountUserId?.trim().orEmpty()
        if (uid.isEmpty()) {
            commentCooldownUntilMs = 0L
            commentCooldownMaxMs = COMMENT_GLOBAL_COOLDOWN_MS
            commentCooldownIsMeltdown = false
            commentCooldownSeconds = 0
            recentCommentHistory = emptyList()
            return@LaunchedEffect
        }
        val saved = commentSafeguardStore.loadAccountState(uid)
        val effectiveMax = resolveEffectiveMaxDurationMs(saved)
        val meltdown = isMeltdownState(saved)
        commentCooldownUntilMs = saved.cooldownUntilEpochMs
        commentCooldownMaxMs = effectiveMax
        recentCommentHistory = saved.history
        val rem = computeRemainingCooldownSeconds(
            cooldownUntilEpochMs = saved.cooldownUntilEpochMs,
            maxDurationMs = effectiveMax,
            nowMillis = System.currentTimeMillis(),
        )
        commentCooldownSeconds = rem
        commentCooldownIsMeltdown = meltdown && rem > 0
    }

    // Recompute remaining seconds from real wall-clock deadline (zero drift across backgrounding).
    LaunchedEffect(commentCooldownUntilMs, commentCooldownMaxMs) {
        if (commentCooldownUntilMs <= 0L) {
            commentCooldownSeconds = 0
            commentCooldownIsMeltdown = false
            return@LaunchedEffect
        }
        while (true) {
            val remaining = computeRemainingCooldownSeconds(
                cooldownUntilEpochMs = commentCooldownUntilMs,
                maxDurationMs = commentCooldownMaxMs,
                nowMillis = System.currentTimeMillis(),
            )
            commentCooldownSeconds = remaining
            if (remaining <= 0) {
                commentCooldownIsMeltdown = false
                break
            }
            delay(1_000L)
        }
    }

    // Load draft whenever composer opens for a specific (account, album, main|reply) scope.
    LaunchedEffect(showCommentComposer, activeDraftKey, commentDraftStore) {
        if (!showCommentComposer) return@LaunchedEffect
        commentDraftLoadedKey = null
        commentDraftText = commentDraftStore.load(activeDraftKey)
        commentDraftLoadedKey = activeDraftKey
    }

    // Debounce draft persistence (400ms) while editing.
    LaunchedEffect(showCommentComposer, activeDraftKey, commentDraftText, commentDraftLoadedKey, commentDraftStore) {
        if (!showCommentComposer || commentDraftLoadedKey != activeDraftKey) return@LaunchedEffect
        delay(400L)
        if (commentDraftText.isBlank()) {
            commentDraftStore.remove(activeDraftKey)
        } else {
            commentDraftStore.save(activeDraftKey, commentDraftText)
        }
    }

    LaunchedEffect(album.id, repository, retryKey, offline, offlineAlbum?.detail) {
        if (offline) {
            state = if (offlineAlbum == null) AlbumDetailUiState.Error("本地下载已不可用，请返回下载页检查。")
            else AlbumDetailUiState.Content(
                detail = offlineAlbum.detail,
                comments = DetailCommentsState(endReached = true, error = "离线模式不加载评论"),
            )
            return@LaunchedEffect
        }
        coroutineScope {
            // Independent reads overlap, but the detail is published without waiting for comments.
            val pendingComments = async { repository.loadInitialComments(album.id) }
            val loaded = repository.load(album.id)
            state = loaded
            val content = loaded as? AlbumDetailUiState.Content
            if (content == null) { pendingComments.cancel(); return@coroutineScope }
            onChaptersLoaded(album.id, content.detail.readingChapters().size)
            val comments = pendingComments.await()
            val latest = state as? AlbumDetailUiState.Content
            if (latest?.detail?.id == content.detail.id) state = latest.copy(comments = comments)
        }
    }

    val detail = (state as? AlbumDetailUiState.Content)?.detail
    val visibleChapters = remember(detail, offline, offlineManifest) {
        if (offline) offlineManifest?.chapters.orEmpty().map { it.toReaderChapter() }
        else detail?.readingChapters().orEmpty()
    }
    LaunchedEffect(detail?.id, repository, readerActive, selectedTab, offline, offlineManifest) {
        pageSummary = if (detail == null) {
            AlbumPageSummary.Loading
        } else if (offline) {
            AlbumPageSummary.Ready(
                totalPages = offlineManifest?.chapters?.sumOf { it.pages.size } ?: 0,
                resolvedChapters = visibleChapters.size,
                totalChapters = visibleChapters.size,
            )
        } else if (readerActive) {
            pageSummary
        } else if ((detail.imageCount ?: 0) <= 0 && selectedTab != DETAIL_CATALOG_TAB) {
            repository.cachedPageSummary(detail)
        } else {
            repository.loadPageSummary(detail) { progress -> pageSummary = progress }
        }
    }

    fun loadMoreComments() {
        if (offline) return
        val content = state as? AlbumDetailUiState.Content ?: return
        if (content.comments.isLoading || content.comments.endReached) return
        state = content.copy(comments = content.comments.copy(isLoading = true, error = null))
        coroutineScope.launch {
            val updated = repository.loadMoreComments(album.id, content.comments)
            val latest = state as? AlbumDetailUiState.Content
            if (latest?.detail?.id == content.detail.id) {
                state = latest.copy(comments = updated)
            }
        }
    }

    fun likeAlbum() {
        if (offline) { actionError = "离线模式不执行在线操作"; return }
        if (!authenticated) {
            onRequireLogin()
            return
        }
        val content = state as? AlbumDetailUiState.Content ?: return
        if (pendingAction != null || content.detail.liked == true) return
        pendingAction = DetailAccountAction.LIKE
        actionError = null
        coroutineScope.launch {
            when (val result = repository.likeAlbum(album.id)) {
                is JmxResult.Success -> {
                    val rejection = result.value.rejectionMessageOrNull()
                    if (rejection != null) {
                        actionError = rejection
                    } else {
                        val latest = state as? AlbumDetailUiState.Content
                        if (latest != null) {
                            state = latest.copy(
                                detail = latest.detail.copy(
                                    liked = true,
                                    likes = (latest.detail.likes ?: 0) + 1,
                                ),
                            )
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            taskAccountKey?.takeIf(String::isNotBlank)?.let { key ->
                                coroutineScope.launch {
                                    taskCenterStore.recordAlbumLiked(key, album.id)
                                }
                            }
                        }
                    }
                }
                is JmxResult.Failure -> {
                    if (result.error.requiresLogin()) onRequireLogin()
                    else actionError = result.error.toUiMessage()
                }
            }
            pendingAction = null
        }
    }

    fun favoriteAlbum() {
        if (offline) { actionError = "离线模式不执行在线操作"; return }
        if (!authenticated) {
            onRequireLogin()
            return
        }
        if (pendingAction != null || state !is AlbumDetailUiState.Content) return
        if ((state as? AlbumDetailUiState.Content)?.detail?.isFavorite != true) {
            favoriteFolderError = null
            showFavoriteFolderPicker = true
            return
        }
        pendingAction = DetailAccountAction.FAVORITE
        actionError = null
        coroutineScope.launch {
            when (val result = repository.favoriteAlbum(album.id)) {
                is JmxResult.Success -> {
                    val rejection = result.value.rejectionMessageOrNull()
                    if (rejection != null) {
                        actionError = rejection
                    } else {
                        val latest = state as? AlbumDetailUiState.Content
                        if (latest != null) {
                            val wasFavorite = latest.detail.isFavorite == true
                            val favorite = when (result.value.type?.lowercase()) {
                                "add" -> true
                                "remove" -> false
                                else -> latest.detail.isFavorite != true
                            }
                            state = latest.copy(detail = latest.detail.copy(isFavorite = favorite))
                            if (favorite != wasFavorite) onFavoriteChanged(favorite)
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        }
                    }
                }
                is JmxResult.Failure -> {
                    if (result.error.requiresLogin()) onRequireLogin()
                    else actionError = result.error.toUiMessage()
                }
            }
            pendingAction = null
        }
    }

    fun addFavorite(folderId: Int) {
        if (pendingAction != null) return
        pendingAction = DetailAccountAction.FAVORITE
        favoriteFolderError = null
        coroutineScope.launch {
            try {
                when (val result = favoriteRepository.addFavoriteToFolder(album.id, folderId)) {
                    is JmxResult.Success -> {
                        val current = state as? AlbumDetailUiState.Content
                        if (current != null) {
                            val wasFavorite = current.detail.isFavorite == true
                            state = current.copy(detail = current.detail.copy(isFavorite = true))
                            if (!wasFavorite) onFavoriteChanged(true)
                        }
                        favoriteFolderError = result.value.folderError?.toUiMessage()
                        if (favoriteFolderError == null) {
                            showFavoriteFolderPicker = false
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        }
                    }
                    is JmxResult.Failure -> {
                        favoriteFolderError = result.error.toUiMessage()
                        if (result.error.requiresLogin()) onRequireLogin()
                    }
                }
            } finally {
                pendingAction = null
            }
        }
    }

    fun startReading(
        chapterId: String,
        pageIndex: Int = 0,
        forceStartFromBeginning: Boolean = false,
    ) {
        val content = state as? AlbumDetailUiState.Content ?: return
        val source = if (offline) {
            val manifest = offlineManifest
            val chapter = manifest?.chapters?.firstOrNull { it.id == chapterId }
            if (chapter == null || chapter.expectedPageCount <= 0 || chapter.pages.size != chapter.expectedPageCount) {
                actionError = "这一章尚未完整下载，请等待下载完成或重新下载"
                return
            }
            ReaderResourceSource.Offline(manifest)
        } else {
            ReaderResourceSource.OnlineJm
        }
        onStartReading(ReaderLaunchRequest(
            album = album,
            detail = content.detail,
            initialChapterId = chapterId,
            initialPageIndex = pageIndex,
            source = source,
            forceStartFromBeginning = forceStartFromBeginning,
        ))
    }

    fun requestDownload() {
        val content = state as? AlbumDetailUiState.Content ?: return
        val chapters = content.detail.readingChapters()
        if (chapters.size == 1) {
            onDownload(album, content.detail, setOf(chapters.single().id))
        } else {
            showDownloadPicker = true
        }
    }

    fun openCommentComposer(comment: CommentItem? = null) {
        if (offline) { actionError = "离线模式不加载评论"; return }
        if (!authenticated) {
            onRequireLogin()
            return
        }
        val liveRemaining = computeRemainingCooldownSeconds(
            cooldownUntilEpochMs = commentCooldownUntilMs,
            maxDurationMs = commentCooldownMaxMs,
            nowMillis = System.currentTimeMillis(),
        )
        if (liveRemaining > 0) {
            commentCooldownSeconds = liveRemaining
            val isMeltdown = commentCooldownIsMeltdown || commentCooldownMaxMs >= COMMENT_CIRCUIT_BREAKER_MS
            val notice = if (isMeltdown) {
                "账号保号熔断中，请 ${formatCommentCountdown(liveRemaining)} 后再试"
            } else {
                "发言冷却中，请 ${formatCommentCountdown(liveRemaining)} 后再试"
            }
            coroutineScope.launch(Dispatchers.Main) {
                Toast.makeText(applicationContext, notice, Toast.LENGTH_SHORT).show()
            }
            return
        }
        commentInlineHint = null
        replyCommentId = comment?.id?.takeIf(String::isNotBlank)
        replyCommentUsername = comment?.username?.takeIf(String::isNotBlank)
        showCommentComposer = true
    }

    LaunchedEffect(album.id, bookshelfRepository, readerActive) {
        val latest = bookshelfRepository.entry(album.id)
        resumeEntry = latest
        inBookshelf = latest != null
    }

    fun toggleBookshelf() {
        if (inBookshelf) {
            bookshelfRepository.remove(album.id)
            inBookshelf = false
            resumeEntry = null
            onBookshelfChanged()
            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
            return
        }
        val groups = bookshelfRepository.groups()
        if (groups.isNotEmpty()) {
            showBookshelfGroupPicker = true
        } else {
            bookshelfRepository.add(if (offline) repository.bookshelfAlbum(album) else album)
            inBookshelf = true
            resumeEntry = bookshelfRepository.entry(album.id)
            onBookshelfChanged()
            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }

    fun submitComment(comment: String) {
        val uid = accountUserId?.trim().orEmpty()
        if (!authenticated || uid.isEmpty()) {
            showCommentComposer = false
            commentInlineHint = null
            onRequireLogin()
            return
        }
        val trimmed = comment.trim()
        if (trimmed.isEmpty() || pendingAction != null) return
        val nowCheck = System.currentTimeMillis()
        val liveRemaining = computeRemainingCooldownSeconds(
            cooldownUntilEpochMs = commentCooldownUntilMs,
            maxDurationMs = commentCooldownMaxMs,
            nowMillis = nowCheck,
        )
        if (liveRemaining > 0) {
            commentCooldownSeconds = liveRemaining
            val isMeltdown = commentCooldownIsMeltdown || commentCooldownMaxMs >= COMMENT_CIRCUIT_BREAKER_MS
            commentInlineHint = if (isMeltdown) {
                "账号保号熔断中，请 ${formatCommentCountdown(liveRemaining)} 后再试"
            } else {
                "发言冷却中，请 ${formatCommentCountdown(liveRemaining)} 后再试"
            }
            return
        }
        if (isDuplicateRecentComment(trimmed, recentCommentHistory, nowCheck)) {
            commentInlineHint = COMMENT_MEME_DUPLICATE
            return
        }
        val wasReply = replyCommentId != null
        val targetCommentId = replyCommentId
        val targetReplyUsername = replyCommentUsername
        val submitDraftKey = activeDraftKey
        val beforeContent = state as? AlbumDetailUiState.Content
        val albumTitle = beforeContent?.detail?.name?.takeIf { it.isNotBlank() } ?: album.name
        val albumAuthor = beforeContent?.detail?.authors?.joinToString(" / ")?.takeIf { it.isNotBlank() } ?: album.author
        val previousCommentIds = beforeContent?.comments?.items
            ?.let { collectCommentIds(it, targetCommentId) }
            .orEmpty()
        pendingAction = DetailAccountAction.COMMENT
        actionError = null
        commentInlineHint = null
        coroutineScope.launch {
            suspend fun persistCommentSuccess() {
                val updated = commentSafeguardStore.recordSuccess(
                    userId = uid,
                    albumId = album.id,
                    albumTitle = albumTitle,
                    author = albumAuthor,
                    content = trimmed,
                    replyToUsername = targetReplyUsername,
                )
                val effectiveMax = resolveEffectiveMaxDurationMs(updated)
                val meltdown = isMeltdownState(updated)
                commentCooldownUntilMs = updated.cooldownUntilEpochMs
                commentCooldownMaxMs = effectiveMax
                recentCommentHistory = updated.history
                val rem = computeRemainingCooldownSeconds(
                    cooldownUntilEpochMs = updated.cooldownUntilEpochMs,
                    maxDurationMs = effectiveMax,
                    nowMillis = System.currentTimeMillis(),
                )
                commentCooldownSeconds = rem
                commentCooldownIsMeltdown = meltdown && rem > 0
                commentDraftText = ""
                commentDraftStore.remove(submitDraftKey)
                taskAccountKey?.takeIf(String::isNotBlank)?.let { key ->
                    taskCenterStore.recordCommentPosted(key, isReply = wasReply)
                }
            }

            suspend fun applyWarningCooldown(rawMessage: String) {
                val updated = commentSafeguardStore.recordHighRiskWarning(uid)
                val effectiveMax = resolveEffectiveMaxDurationMs(updated)
                commentCooldownUntilMs = updated.cooldownUntilEpochMs
                commentCooldownMaxMs = effectiveMax
                val rem = computeRemainingCooldownSeconds(
                    cooldownUntilEpochMs = updated.cooldownUntilEpochMs,
                    maxDurationMs = effectiveMax,
                    nowMillis = System.currentTimeMillis(),
                )
                commentCooldownSeconds = rem
                commentCooldownIsMeltdown = rem > 0
                commentInlineHint = if (isCommentHighRiskWarning(rawMessage)) {
                    COMMENT_MEME_MELTDOWN
                } else {
                    formatCommentInlineHint(rawMessage)
                }
            }

            suspend fun refreshAndVerifyLanded(
                rawHint: String,
                statusCode: Int? = null,
                applyRateLimitCooldown: Boolean,
            ) {
                val current = state as? AlbumDetailUiState.Content
                val refreshed = repository.loadInitialComments(album.id)
                val latest = state as? AlbumDetailUiState.Content
                if (current != null && latest?.detail?.id == current.detail.id) {
                    val updatedTotal = refreshed.total ?: latest.detail.commentTotal
                    state = latest.copy(
                        detail = latest.detail.copy(commentTotal = updatedTotal),
                        comments = refreshed,
                    )
                }
                val landed = hasNewMatchingComment(
                    previousIds = previousCommentIds,
                    refreshedItems = refreshed.items,
                    expectedContent = trimmed,
                    targetCommentId = targetCommentId,
                )
                if (landed) {
                    persistCommentSuccess()
                    showCommentComposer = false
                    replyCommentId = null
                    replyCommentUsername = null
                    commentInlineHint = null
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            applicationContext,
                            if (wasReply) "回复已发表" else "评论已发表",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                } else if (isCommentHighRiskWarning(rawHint)) {
                    applyWarningCooldown(rawHint)
                } else {
                    commentInlineHint = formatCommentInlineHint(rawHint, statusCode)
                    if (applyRateLimitCooldown) {
                        val fallbackUntil = System.currentTimeMillis() + COMMENT_RATE_LIMIT_COOLDOWN_SECONDS * 1_000L
                        if (fallbackUntil > commentCooldownUntilMs) {
                            commentCooldownUntilMs = fallbackUntil
                            commentCooldownMaxMs = maxOf(commentCooldownMaxMs, COMMENT_GLOBAL_COOLDOWN_MS)
                        }
                    }
                }
            }

            try {
                // Hard persisted double-check right before calling commentAlbum (blocks any UI/restart bypass).
                val persistedCooldown = commentSafeguardStore.checkActiveCooldown(uid)
                if (persistedCooldown.remainingSeconds > 0) {
                    commentCooldownUntilMs = persistedCooldown.cooldownUntilEpochMs
                    commentCooldownMaxMs = persistedCooldown.maxDurationMs
                    commentCooldownSeconds = persistedCooldown.remainingSeconds
                    commentCooldownIsMeltdown = persistedCooldown.isMeltdown
                    commentInlineHint = if (persistedCooldown.isMeltdown) {
                        COMMENT_MEME_MELTDOWN
                    } else {
                        "发言冷却中，请 ${formatCommentCountdown(persistedCooldown.remainingSeconds)} 后再试"
                    }
                    return@launch
                }
                when (val result = repository.commentAlbum(album.id, trimmed, targetCommentId)) {
                    is JmxResult.Success -> {
                        val rejection = result.value.rejectionMessageOrNull()
                        if (rejection != null) {
                            if (isCommentHighRiskWarning(rejection) || isCommentRateLimitMessage(rejection)) {
                                refreshAndVerifyLanded(
                                    rawHint = rejection,
                                    applyRateLimitCooldown = true,
                                )
                            } else {
                                commentInlineHint = formatCommentInlineHint(rejection)
                            }
                        } else {
                            persistCommentSuccess()
                            showCommentComposer = false
                            replyCommentId = null
                            replyCommentUsername = null
                            commentInlineHint = null
                            withContext(Dispatchers.Main) {
                                Toast.makeText(
                                    applicationContext,
                                    if (wasReply) "回复已发表" else "评论已发表",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            val current = state as? AlbumDetailUiState.Content
                            if (current != null) {
                                state = current.copy(
                                    comments = current.comments.copy(isLoading = true, error = null),
                                )
                                val refreshed = repository.loadInitialComments(album.id)
                                val latest = state as? AlbumDetailUiState.Content
                                if (latest?.detail?.id == current.detail.id) {
                                    val updatedTotal = refreshed.total
                                        ?: latest.detail.commentTotal?.let { if (wasReply) it else it + 1 }
                                    state = latest.copy(
                                        detail = latest.detail.copy(commentTotal = updatedTotal),
                                        comments = refreshed,
                                    )
                                }
                            }
                        }
                    }
                    is JmxResult.Failure -> {
                        if (result.error.requiresLogin()) {
                            showCommentComposer = false
                            replyCommentId = null
                            replyCommentUsername = null
                            commentInlineHint = null
                            onRequireLogin()
                        } else {
                            val rawMessage = result.error.toUiMessage()
                            val statusCode = (result.error as? JmxError.Http)?.code
                            if (isCommentHighRiskWarning(rawMessage) || isCommentRateLimitMessage(rawMessage) || statusCode == 429) {
                                refreshAndVerifyLanded(
                                    rawHint = rawMessage,
                                    statusCode = statusCode,
                                    applyRateLimitCooldown = true,
                                )
                            } else {
                                commentInlineHint = formatCommentInlineHint(rawMessage, statusCode)
                            }
                        }
                    }
                }
            } finally {
                pendingAction = null
            }
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = Color.Transparent,
        topBar = {
            BlurredBar(
                backdrop = pageBackdrop,
                style = topBarBlurStyle,
            ) {
                AlbumDetailTopBar(
                    title = when (val current = state) {
                        is AlbumDetailUiState.Content -> current.detail.name ?: album.name
                        else -> album.name
                    },
                    onBack = onBack,
                    onDownload = ::requestDownload,
                    downloadEnabled = state is AlbumDetailUiState.Content,
                    // 从离线下载页进来的是本地视图：这一页不联网，下载按钮没有去处。
                    showDownload = !offline,
                    transparent = pageBackdrop != null,
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == DETAIL_COMMENTS_TAB) {
                if (commentCooldownSeconds > 0) {
                    Surface(
                        onClick = { openCommentComposer() },
                        enabled = false,
                        shape = CircleShape,
                        color = MiuixTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { disabled() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            Text(
                                text = formatCommentEntryLabel(commentCooldownSeconds, commentCooldownIsMeltdown),
                                style = MiuixTheme.textStyles.button,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    FloatingActionButton(
                        onClick = { openCommentComposer() },
                        minWidth = 112.dp,
                        minHeight = 48.dp,
                        shape = CircleShape,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MiuixTheme.colorScheme.onPrimary,
                            )
                            Text(
                                text = "发表",
                                style = MiuixTheme.textStyles.button,
                                color = MiuixTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        floatingActionButtonPosition = FabPosition.End,
    ) { innerPadding ->
        val effectiveChapterId = if (offline) {
            offlineProgress.chapterId(album.id)
        } else {
            savedComicRecord?.lastChapterId?.takeIf { it.isNotBlank() } ?: resumeEntry?.lastChapterId
        }
        val effectivePageIndex = if (offline) {
            offlineProgress.pageIndex(album.id)
        } else if (savedComicRecord?.lastChapterId?.isNotBlank() == true) {
            savedComicRecord?.lastPageIndex ?: 0
        } else {
            resumeEntry?.lastPageIndex ?: 0
        }
        val effectiveReadChapterIds = remember(offline, savedComicRecord, effectiveChapterId) {
            if (offline) {
                effectiveChapterId?.let { setOf(it) }.orEmpty()
            } else {
                buildSet {
                    addAll(savedComicRecord?.readChapterIds.orEmpty())
                    effectiveChapterId?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val continueChapterIdx = effectiveChapterId?.let { id ->
            visibleChapters.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        }
        val continueLabel = continueChapterIdx?.let { idx ->
            formatContinueReadingLabel(
                chapterIndex = idx,
                pageIndex = effectivePageIndex,
                totalChapters = visibleChapters.size,
            )
        }
        DetailBody(
            album = album,
            state = state,
            chapters = visibleChapters,
            selectedTab = selectedTab,
            onTabSelected = { selectedTab = it },
            pageSummary = pageSummary,
            showCover = showCover,
            innerPadding = innerPadding,
            backdrop = pageBackdrop,
            onCoverTargetChanged = onCoverTargetChanged,
            onChapterSelected = { chapter -> startReading(chapter.id) },
            onStartFromBeginning = {
                val first = visibleChapters.firstOrNull()
                if (first != null) {
                    startReading(first.id, pageIndex = 0, forceStartFromBeginning = true)
                } else if (offline) {
                    actionError = "还没有完整下载的章节"
                }
            },
            continueReadingLabel = continueLabel,
            onContinueReading = {
                val targetId = effectiveChapterId ?: return@DetailBody
                if (visibleChapters.any { it.id == targetId }) {
                    startReading(targetId, pageIndex = effectivePageIndex.coerceAtLeast(0), forceStartFromBeginning = false)
                } else if (offline) {
                    actionError = "还没有完整下载的章节"
                }
            },
            readChapterIds = effectiveReadChapterIds,
            lastReadChapterId = effectiveChapterId,
            onLoadMoreComments = ::loadMoreComments,
            onReplyComment = ::openCommentComposer,
            onLike = ::likeAlbum,
            onFavorite = ::favoriteAlbum,
            inBookshelf = inBookshelf,
            onBookshelf = ::toggleBookshelf,
            onSearchRequested = onSearchRequested,
            onTagLongClick = { tag ->
                if (containsBlockedTag(blockedTags, tag)) {
                    Toast.makeText(applicationContext, "已在屏蔽列表中", Toast.LENGTH_SHORT).show()
                } else {
                    pendingBlockTag = tag
                }
            },
            pendingAction = pendingAction,
            commentCooldownSeconds = commentCooldownSeconds,
            followedArtistKeys = followedArtistKeys,
            onToggleFollowArtist = { artistName ->
                val currentDetail = (state as? AlbumDetailUiState.Content)?.detail
                coroutineScope.launch {
                    val nowFollowed = followedArtistRepo.toggleFollow(
                        artistName = artistName,
                        albumId = album.id,
                        albumTitle = currentDetail?.name?.takeIf { it.isNotBlank() } ?: album.name,
                        coverUrl = album.coverUrl,
                    )
                    Toast.makeText(
                        applicationContext,
                        if (nowFollowed) "已关注 $artistName" else "已取消关注 $artistName",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onRetry = {
                state = AlbumDetailUiState.Loading
                retryKey++
            },
        )
    }

    val tagToBlock = pendingBlockTag
    WindowDialog(
        show = tagToBlock != null,
        title = "雷区标签屏蔽",
        summary = if (tagToBlock != null) "将「$tagToBlock」加入雷区屏蔽？" else null,
        onDismissRequest = { pendingBlockTag = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = { pendingBlockTag = null },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "确认屏蔽",
                onClick = {
                    val target = pendingBlockTag
                    pendingBlockTag = null
                    if (target != null) {
                        val added = onAddBlockedTag(target)
                        Toast.makeText(
                            applicationContext,
                            if (added) "已屏蔽「$target」" else "已在屏蔽列表中",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }

    FavoriteFolderPicker(
        show = showFavoriteFolderPicker,
        repository = favoriteRepository,
        sessionRevision = sessionRevision,
        onDismiss = { if (pendingAction == null) showFavoriteFolderPicker = false },
        onConfirm = { folder -> folder.id.toIntOrNull()?.let(::addFavorite) },
        onDefault = { addFavorite(0) },
        busy = pendingAction == DetailAccountAction.FAVORITE,
        error = favoriteFolderError,
    )
    DownloadChapterPicker(
        show = showDownloadPicker,
        albumTitle = album.name,
        chapters = detail?.readingChapters().orEmpty().mapIndexed { index, chapter ->
            DownloadChapterUiModel(
                id = chapter.id,
                title = chapter.displayName(index),
                summary = if (offlineManifest?.chapters?.any {
                    it.id == chapter.id && it.expectedPageCount > 0 && it.pages.size == it.expectedPageCount
                } == true) "已下载" else null,
            )
        },
        onDismiss = { showDownloadPicker = false },
        onDownload = { ids ->
            detail?.let { onDownload(album, it, ids) }
            showDownloadPicker = false
        },
    )
    CommentComposerDialog(
        show = showCommentComposer,
        submitting = pendingAction == DetailAccountAction.COMMENT,
        replyingTo = replyCommentUsername,
        inlineHint = commentInlineHint,
        cooldownSeconds = commentCooldownSeconds,
        draftText = commentDraftText,
        onDraftChange = { commentDraftText = it },
        onDismiss = {
            if (pendingAction == null) {
                val flushKey = activeDraftKey
                val flushText = commentDraftText
                coroutineScope.launch {
                    if (flushText.isBlank()) {
                        commentDraftStore.remove(flushKey)
                    } else {
                        commentDraftStore.save(flushKey, flushText)
                    }
                }
                showCommentComposer = false
                replyCommentId = null
                replyCommentUsername = null
                commentInlineHint = null
            }
        },
        onSubmit = ::submitComment,
    )
    DetailActionErrorDialog(
        message = actionError,
        onDismiss = { actionError = null },
    )
    BookshelfGroupPickerDialog(
        show = showBookshelfGroupPicker,
        groups = bookshelfRepository.groups(),
        onDismiss = { showBookshelfGroupPicker = false },
        onConfirm = { selectedGroupIds ->
            bookshelfRepository.add(if (offline) repository.bookshelfAlbum(album) else album, selectedGroupIds)
            inBookshelf = true
            resumeEntry = bookshelfRepository.entry(album.id)
            showBookshelfGroupPicker = false
            onBookshelfChanged()
            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumDetailTopBar(
    title: String,
    onBack: () -> Unit,
    onDownload: () -> Unit,
    downloadEnabled: Boolean,
    showDownload: Boolean = true,
    transparent: Boolean = false,
) {
    Surface(color = if (transparent) Color.Transparent else MiuixTheme.colorScheme.surface) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(64.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Icon(
                    imageVector = MiuixIcons.Back,
                    contentDescription = "返回",
                    tint = MiuixTheme.colorScheme.onBackground,
                )
            }
            if (showDownload) {
                IconButton(
                    onClick = onDownload,
                    enabled = downloadEnabled,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Download,
                        contentDescription = "下载漫画",
                        tint = MiuixTheme.colorScheme.onBackground,
                    )
                }
            }
            Text(
                text = title,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 72.dp)
                    .basicMarquee(),
                style = MiuixTheme.textStyles.title3,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DetailBody(
    album: HomeAlbum,
    state: AlbumDetailUiState,
    chapters: List<AlbumChapter>,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    pageSummary: AlbumPageSummary,
    showCover: Boolean,
    innerPadding: PaddingValues,
    backdrop: LayerBackdrop? = null,
    onCoverTargetChanged: (Rect) -> Unit,
    onChapterSelected: (AlbumChapter) -> Unit,
    onStartFromBeginning: () -> Unit,
    continueReadingLabel: String?,
    onContinueReading: () -> Unit,
    readChapterIds: Set<String>,
    lastReadChapterId: String?,
    onLoadMoreComments: () -> Unit,
    onReplyComment: (CommentItem) -> Unit,
    onLike: () -> Unit,
    onFavorite: () -> Unit,
    inBookshelf: Boolean,
    onBookshelf: () -> Unit,
    onSearchRequested: (String) -> Unit,
    onTagLongClick: (String) -> Unit = {},
    pendingAction: DetailAccountAction?,
    commentCooldownSeconds: Int = 0,
    followedArtistKeys: Set<String> = emptySet(),
    onToggleFollowArtist: ((String) -> Unit)? = null,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    val bodyScope = rememberCoroutineScope()
    val density = LocalDensity.current
    var catalogReversed by rememberSaveable(album.id) { mutableStateOf(false) }
    val coverTop = innerPadding.calculateTopPadding() + 12.dp
    val targetBounds = with(density) {
        Rect(
            left = DETAIL_HORIZONTAL_PADDING.toPx(),
            top = coverTop.toPx(),
            right = (DETAIL_HORIZONTAL_PADDING + DETAIL_COVER_WIDTH).toPx(),
            bottom = (coverTop + DETAIL_COVER_HEIGHT).toPx(),
        )
    }
    LaunchedEffect(targetBounds) { onCoverTargetChanged(targetBounds) }

    val detail = (state as? AlbumDetailUiState.Content)?.detail
    val comments = (state as? AlbumDetailUiState.Content)?.comments
    val orderedChapters = remember(chapters, catalogReversed) {
        orderedCatalogChapters(chapters, reversed = catalogReversed)
    }

    LaunchedEffect(listState, selectedTab, comments?.nextPage, comments?.isLoading, comments?.endReached) {
        if (selectedTab != DETAIL_COMMENTS_TAB || comments == null || comments.isLoading || comments.endReached) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            layout.totalItemsCount > 0 && lastVisible >= layout.totalItemsCount - 3
        }.filter { it }.first()
        onLoadMoreComments()
    }

    val tabSwipeThreshold = with(density) { 56.dp.toPx() }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
            .background(MiuixTheme.colorScheme.surface)
            .pointerInput(selectedTab) {
                var dragDistance = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        dragDistance += dragAmount
                        change.consume()
                    },
                    onDragEnd = {
                        when {
                            dragDistance <= -tabSwipeThreshold && selectedTab < DETAIL_COMMENTS_TAB -> {
                                onTabSelected(selectedTab + 1)
                            }
                            dragDistance >= tabSwipeThreshold && selectedTab > DETAIL_INFO_TAB -> {
                                onTabSelected(selectedTab - 1)
                            }
                        }
                        dragDistance = 0f
                    },
                    onDragCancel = { dragDistance = 0f },
                )
            },
        contentPadding = PaddingValues(
            start = DETAIL_HORIZONTAL_PADDING,
            top = coverTop,
            end = DETAIL_HORIZONTAL_PADDING,
            bottom = if (selectedTab == DETAIL_COMMENTS_TAB) 96.dp else 32.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "summary") {
            DetailSummary(
                album = album,
                detail = detail,
                pageSummary = pageSummary,
                showCover = showCover,
                onAuthorSelected = onSearchRequested,
                followedArtistKeys = followedArtistKeys,
                onToggleFollowArtist = onToggleFollowArtist,
            )
        }
        item(key = "actions") {
            DetailActions(
                detail = detail,
                onCommentsSelected = { onTabSelected(DETAIL_COMMENTS_TAB) },
                onLike = onLike,
                onFavorite = onFavorite,
                inBookshelf = inBookshelf,
                onBookshelf = onBookshelf,
                pendingAction = pendingAction,
            )
        }
        item(key = "reading-ctas") {
            DetailReadingCapsuleButtons(
                enabled = detail != null && chapters.isNotEmpty(),
                continueReadingLabel = continueReadingLabel,
                onStartFromBeginning = onStartFromBeginning,
                onContinueReading = onContinueReading,
            )
        }
        item(key = "tabs") {
            TabRowWithContour(
                tabs = listOf(
                    "介绍",
                    "目录 ${chapters.size}",
                    "评论 ${detail?.commentTotal ?: comments?.total ?: 0}",
                ),
                selectedTabIndex = selectedTab,
                onTabSelected = onTabSelected,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        when {
            state is AlbumDetailUiState.Loading -> item(key = "loading") {
                DetailLoading()
            }
            state is AlbumDetailUiState.Error -> item(key = "error") {
                DetailError(message = state.message, onRetry = onRetry)
            }
            selectedTab == DETAIL_INFO_TAB && detail != null -> detailInfoItems(
                detail = detail,
                pageSummary = pageSummary,
                onSearchRequested = onSearchRequested,
                onTagLongClick = onTagLongClick,
            )
            selectedTab == DETAIL_CATALOG_TAB && detail != null -> catalogItems(
                chapters = orderedChapters,
                readChapterIds = readChapterIds,
                lastReadChapterId = lastReadChapterId,
                showControls = chapters.size > 1,
                reversed = catalogReversed,
                onToggleOrder = { catalogReversed = !catalogReversed },
                onLocateLastRead = {
                    val scrollIndex = findChapterScrollItemIndex(
                        orderedChapters = orderedChapters,
                        targetChapterId = lastReadChapterId,
                        headerItemCount = DETAIL_CATALOG_HEADER_ITEM_COUNT,
                    )
                    if (scrollIndex != null) {
                        bodyScope.launch {
                            listState.animateScrollToItem(scrollIndex)
                        }
                    }
                },
                onChapterSelected = onChapterSelected,
            )
            selectedTab == DETAIL_COMMENTS_TAB -> commentsItems(
                comments = comments,
                commentCooldownSeconds = commentCooldownSeconds,
                onRetry = onLoadMoreComments,
                onReplyComment = onReplyComment,
            )
        }
    }
}

@Composable
private fun DetailReadingCapsuleButtons(
    enabled: Boolean,
    continueReadingLabel: String?,
    onStartFromBeginning: () -> Unit,
    onContinueReading: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            onClick = { if (enabled) onStartFromBeginning() },
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
            shape = CircleShape,
            color = if (enabled) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.surfaceContainerHigh
            },
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MiuixIcons.Play,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (enabled) {
                        MiuixTheme.colorScheme.onPrimary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "开始观看",
                    style = MiuixTheme.textStyles.button,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) {
                        MiuixTheme.colorScheme.onPrimary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                )
            }
        }
        if (enabled && !continueReadingLabel.isNullOrBlank()) {
            Surface(
                onClick = onContinueReading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = CircleShape,
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MiuixTheme.colorScheme.primary.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = continueReadingLabel,
                        style = MiuixTheme.textStyles.button,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailSummary(
    album: HomeAlbum,
    detail: AlbumDetail?,
    pageSummary: AlbumPageSummary,
    showCover: Boolean,
    onAuthorSelected: (String) -> Unit,
    followedArtistKeys: Set<String> = emptySet(),
    onToggleFollowArtist: ((String) -> Unit)? = null,
) {
    val parsedAuthors = remember(detail?.authors, album.author) {
        ArtistNameParser.parseAll(detail?.authors?.takeIf { it.isNotEmpty() } ?: listOf(album.author))
    }
    var showArtistPicker by remember(album.id) { mutableStateOf(false) }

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

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(DETAIL_COVER_WIDTH)
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(8.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh),
        ) {
            if (showCover) {
                AsyncImage(
                    model = buildCoverRequest(LocalContext.current, album.coverUrl),
                    contentDescription = album.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        val context = LocalContext.current
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DetailMetaLine(
                label = "JM车号（点击复制）",
                value = "JM${album.id}",
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@DetailMetaLine
                    val plateText = "JM${album.id}"
                    try {
                        clipboard.setPrimaryClip(ClipData.newPlainText("JM车号", plateText))
                        val ts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching { clipboard.primaryClipDescription?.timestamp }.getOrNull()
                        } else {
                            null
                        }
                        ClipboardPlateGuard.markCopiedByApp(album.id, ts)
                        Toast.makeText(context, "已复制 $plateText", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                        Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show()
                    }
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    DetailMetaValues(
                        label = "作者",
                        values = parsedAuthors.ifEmpty {
                            detail?.authors?.takeIf { it.isNotEmpty() } ?: listOf(album.author)
                        },
                        onValueClick = onAuthorSelected,
                    )
                }
                if (parsedAuthors.isNotEmpty() && onToggleFollowArtist != null) {
                    val followedCount = parsedAuthors.count { ArtistNameParser.normalizeKey(it) in followedArtistKeys }
                    val isPillMuted = if (parsedAuthors.size == 1) followedCount == 1 else followedCount == parsedAuthors.size
                    Surface(
                        onClick = {
                            if (parsedAuthors.size == 1) {
                                onToggleFollowArtist(parsedAuthors.first())
                            } else {
                                showArtistPicker = true
                            }
                        },
                        shape = CircleShape,
                        color = if (isPillMuted) {
                            MiuixTheme.colorScheme.surfaceContainerHigh
                        } else {
                            MiuixTheme.colorScheme.primary
                        },
                    ) {
                        Text(
                            text = when {
                                parsedAuthors.size > 1 && followedCount > 0 -> "已关注($followedCount)"
                                parsedAuthors.size > 1 -> "+ 关注"
                                isPillMuted -> "已关注"
                                else -> "+ 关注"
                            },
                            style = MiuixTheme.textStyles.footnote2,
                            fontWeight = FontWeight.Medium,
                            color = if (isPillMuted) {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary
                            } else {
                                MiuixTheme.colorScheme.onPrimary
                            },
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            DetailMetaLine(
                label = "页数",
                value = pageSummary.summaryText(detail),
            )
            if (!detail?.series.isNullOrEmpty()) {
                DetailMetaLine(label = "章节", value = "${detail.series.size} 话")
            }
        }
    }
}

@Composable
private fun DetailMetaLine(
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier = if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 2.dp)
        } else {
            Modifier
        },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailMetaValues(
    label: String,
    values: List<String>,
    onValueClick: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        values.distinct().filter(String::isNotBlank).forEach { value ->
            Text(
                text = value,
                modifier = Modifier.clickable { onValueClick(value) },
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailActions(
    detail: AlbumDetail?,
    onCommentsSelected: () -> Unit,
    onLike: () -> Unit,
    onFavorite: () -> Unit,
    inBookshelf: Boolean,
    onBookshelf: () -> Unit,
    pendingAction: DetailAccountAction?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        DetailAction(
            icon = if (detail?.liked == true) MiuixIcons.FavoritesFill else MiuixIcons.Favorites,
            value = compactCount(detail?.likes),
            label = "喜欢",
            enabled = detail != null && detail.liked != true && pendingAction == null,
            selected = detail?.liked == true,
            loading = pendingAction == DetailAccountAction.LIKE,
            onClick = onLike,
        )
        DetailAction(
            icon = MiuixIcons.Edit,
            value = compactCount(detail?.commentTotal),
            label = "评论",
            enabled = true,
            onClick = onCommentsSelected,
        )
        DetailAction(
            icon = MiuixIcons.Play,
            value = compactCount(detail?.totalViews),
            label = "观看",
            enabled = false,
        )
        DetailAction(
            icon = if (detail?.isFavorite == true) MiuixIcons.FavoritesFill else MiuixIcons.Favorites,
            value = if (detail?.isFavorite == true) "已收藏" else "收藏",
            label = "收藏",
            enabled = detail != null && pendingAction == null,
            selected = detail?.isFavorite == true,
            loading = pendingAction == DetailAccountAction.FAVORITE,
            onClick = onFavorite,
        )
        DetailAction(
            icon = MiuixIcons.Notes,
            value = if (inBookshelf) "已加入" else "加入",
            label = "书架",
            enabled = detail != null,
            selected = inBookshelf,
            selectedPrimary = true,
            onClick = onBookshelf,
        )
    }
}

@Composable
private fun DetailAction(
    icon: ImageVector,
    value: String,
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
    selectedPrimary: Boolean = false,
    loading: Boolean = false,
    onClick: () -> Unit = {},
) {
    val targetContentColor = if (selected) {
        if (selectedPrimary) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error
    } else if (enabled) {
        MiuixTheme.colorScheme.onSurface
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val contentColor by animateColorAsState(targetContentColor, label = "DetailActionColor")
    val iconScale by animateFloatAsState(if (selected) 1.12f else 1f, label = "DetailActionScale")
    Column(
        modifier = Modifier.width(62.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            backgroundColor = if (selected) {
                if (selectedPrimary) {
                    MiuixTheme.colorScheme.primaryContainer
                } else {
                    MiuixTheme.colorScheme.errorContainer
                }
            } else {
                MiuixTheme.colorScheme.surfaceContainerHigh
            },
            minWidth = 42.dp,
            minHeight = 42.dp,
        ) {
            if (loading) {
                CircularProgressIndicator(size = 20.dp, strokeWidth = 3.dp)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        },
                    tint = contentColor,
                )
            }
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = value,
            style = MiuixTheme.textStyles.footnote1,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun CommentComposerDialog(
    show: Boolean,
    submitting: Boolean,
    replyingTo: String?,
    inlineHint: String? = null,
    cooldownSeconds: Int = 0,
    draftText: String = "",
    onDraftChange: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    WindowDialog(
        show = show,
        title = if (replyingTo == null) "发表评论" else "回复评论",
        onDismissRequest = { if (!submitting) onDismiss() },
    ) {
        replyingTo?.let { username ->
            Text(
                text = "回复 @$username",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        TextField(
            value = draftText,
            onValueChange = onDraftChange,
            label = "评论内容",
            minLines = 3,
            maxLines = 6,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
        )
        inlineHint?.takeIf(String::isNotBlank)?.let { hint ->
            Text(
                text = hint,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                enabled = !submitting,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = when {
                    submitting -> "发表中"
                    cooldownSeconds > 0 -> formatCommentButtonLabel(cooldownSeconds)
                    else -> "发表"
                },
                enabled = draftText.isNotBlank() && !submitting && cooldownSeconds <= 0,
                onClick = { onSubmit(draftText) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun DetailActionErrorDialog(
    message: String?,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = message != null,
        title = "操作失败",
        summary = message,
        onDismissRequest = onDismiss,
    ) {
        TextButton(
            text = "知道了",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
private fun BookshelfGroupPickerDialog(
    show: Boolean,
    groups: List<BookshelfGroup>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var selectedGroupIds by remember(show, groups) {
        mutableStateOf(emptySet<String>())
    }
    WindowDialog(
        show = show,
        title = "选择书架分组",
        summary = "不选择分组时只加入“全部”，也可以同时加入多个自定义分组。",
        onDismissRequest = onDismiss,
    ) {
        // 高度封顶 + 内部滚动：分组数量没有上限，直接 forEach 会把下面的按钮挤出屏幕（issue #10 同类问题）。
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
        ) {
            items(items = groups, key = BookshelfGroup::id) { group ->
                val selected = group.id in selectedGroupIds
                val itemColor by animateColorAsState(
                    targetValue = if (selected) {
                        MiuixTheme.colorScheme.primaryContainer
                    } else {
                        MiuixTheme.colorScheme.surfaceContainerHigh
                    },
                    animationSpec = tween(180),
                    label = "DetailBookshelfGroupColor",
                )
                Surface(
                    onClick = {
                        selectedGroupIds = if (selected) {
                            selectedGroupIds - group.id
                        } else {
                            selectedGroupIds + group.id
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = itemColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = group.name,
                            style = MiuixTheme.textStyles.body2,
                            color = if (selected) {
                                MiuixTheme.colorScheme.onPrimaryContainer
                            } else {
                                MiuixTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DetailGroupSelectionIndicator(selected = selected)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = if (selectedGroupIds.isEmpty()) "仅加入全部" else "加入书架",
                onClick = { onConfirm(selectedGroupIds) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun DetailGroupSelectionIndicator(selected: Boolean) {
    val backgroundColor by animateColorAsState(
        targetValue = if (selected) {
            MiuixTheme.colorScheme.primary
        } else {
            MiuixTheme.colorScheme.surface.copy(alpha = 0.9f)
        },
        animationSpec = tween(180),
        label = "DetailGroupSelectionIndicator",
    )
    Surface(
        modifier = Modifier.size(28.dp),
        shape = CircleShape,
        color = backgroundColor,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MiuixTheme.colorScheme.primary
            } else {
                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
            },
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (selected) {
                Icon(
                    imageVector = MiuixIcons.Basic.Check,
                    contentDescription = "已选择",
                    modifier = Modifier.size(17.dp),
                    tint = MiuixTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.detailInfoItems(
    detail: AlbumDetail,
    pageSummary: AlbumPageSummary,
    onSearchRequested: (String) -> Unit,
    onTagLongClick: (String) -> Unit = {},
) {
    item(key = "description") {
        DetailSection(title = "漫画介绍") {
            Text(
                text = detail.description
                    ?.decodeHtml()
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "暂无介绍",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
    }
    item(key = "pages") {
        DetailSection(title = "章节与页数") {
            Text(
                text = pageSummary.sectionText(detail),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
    }
    if (detail.tags.isNotEmpty()) {
        item(key = "tags") {
            DetailLabels(
                title = "标签",
                values = detail.tags,
                onValueClick = onSearchRequested,
                onValueLongClick = onTagLongClick,
            )
        }
    }
    if (detail.works.isNotEmpty()) {
        item(key = "works") {
            DetailLabels(
                title = "作品",
                values = detail.works,
                onValueClick = onSearchRequested,
            )
        }
    }
    if (detail.actors.isNotEmpty()) {
        item(key = "actors") {
            DetailLabels(
                title = "角色",
                values = detail.actors,
                onValueClick = onSearchRequested,
            )
        }
    }
}

internal const val DETAIL_CATALOG_HEADER_ITEM_COUNT = 5

internal fun formatContinueReadingLabel(
    chapterIndex: Int,
    pageIndex: Int,
    totalChapters: Int,
): String {
    val safePage = pageIndex.coerceAtLeast(0) + 1
    return if (totalChapters <= 1) {
        "继续阅读 · 第 $safePage 页"
    } else {
        val safeChapter = chapterIndex.coerceAtLeast(0) + 1
        "继续阅读 · 第 $safeChapter 话 · 第 $safePage 页"
    }
}

internal fun orderedCatalogChapters(
    chapters: List<AlbumChapter>,
    reversed: Boolean,
): List<IndexedValue<AlbumChapter>> {
    val indexed = chapters.withIndex().toList()
    return if (reversed) indexed.asReversed() else indexed
}

internal fun findChapterScrollItemIndex(
    orderedChapters: List<IndexedValue<AlbumChapter>>,
    targetChapterId: String?,
    headerItemCount: Int = DETAIL_CATALOG_HEADER_ITEM_COUNT,
): Int? {
    val target = targetChapterId?.trim().orEmpty()
    if (target.isEmpty() || orderedChapters.isEmpty()) return null
    val pos = orderedChapters.indexOfFirst { it.value.id == target }
    if (pos < 0) return null
    return headerItemCount.coerceAtLeast(0) + pos
}

private fun androidx.compose.foundation.lazy.LazyListScope.catalogItems(
    chapters: List<IndexedValue<AlbumChapter>>,
    readChapterIds: Set<String>,
    lastReadChapterId: String?,
    showControls: Boolean,
    reversed: Boolean,
    onToggleOrder: () -> Unit,
    onLocateLastRead: () -> Unit,
    onChapterSelected: (AlbumChapter) -> Unit,
) {
    if (showControls) {
        item(key = "catalog-controls") {
            val canLocate = lastReadChapterId != null && chapters.any { it.value.id == lastReadChapterId }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onToggleOrder,
                    shape = RoundedCornerShape(8.dp),
                    color = MiuixTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = if (reversed) "当前：倒序" else "当前：正序",
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (canLocate) {
                    Surface(
                        onClick = onLocateLastRead,
                        shape = RoundedCornerShape(8.dp),
                        color = MiuixTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MiuixTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = "定位到上次阅读",
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
    if (chapters.isEmpty()) {
        item(key = "catalog-empty") {
            Text(
                text = "暂无完整下载的章节，可返回离线下载页查看进度。",
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
            )
        }
    }
    items(
        items = chapters,
        key = { it.value.id },
    ) { indexedChapter ->
        val originalIndex = indexedChapter.index
        val chapter = indexedChapter.value
        val isLastRead = chapter.id == lastReadChapterId
        val isRead = chapter.id in readChapterIds
        Surface(
            onClick = { onChapterSelected(chapter) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = if (isRead && !isLastRead) {
                MiuixTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
            } else {
                MiuixTheme.colorScheme.surfaceContainerHigh
            },
            border = if (isLastRead) {
                BorderStroke(1.dp, MiuixTheme.colorScheme.primary)
            } else {
                null
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = chapter.displayName(originalIndex),
                        style = MiuixTheme.textStyles.body2,
                        fontWeight = if (isRead && !isLastRead) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (isRead && !isLastRead) {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        } else {
                            MiuixTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "JM${chapter.id}",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        if (isLastRead) {
                            Text(
                                text = "上次看到",
                                style = MiuixTheme.textStyles.footnote2,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        } else if (isRead) {
                            Text(
                                text = "已读",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
                Icon(
                    imageVector = MiuixIcons.Play,
                    contentDescription = "观看${chapter.displayName(originalIndex)}",
                    modifier = Modifier.size(20.dp),
                    tint = if (isRead && !isLastRead) {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    } else {
                        MiuixTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.commentsItems(
    comments: DetailCommentsState?,
    commentCooldownSeconds: Int = 0,
    onRetry: () -> Unit,
    onReplyComment: (CommentItem) -> Unit,
) {
    when {
        comments?.error != null && comments.items.isEmpty() -> item(key = "comments-error") {
            DetailError(message = comments.error, onRetry = onRetry)
        }
        comments?.isLoading == true && comments.items.isEmpty() -> item(key = "comments-loading") {
            DetailLoading()
        }
        comments == null || comments.items.isEmpty() -> item(key = "comments-empty") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无评论",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        else -> itemsIndexed(
            items = comments.items,
            key = { index, comment -> "${comment.id.orEmpty()}:$index" },
        ) { _, comment ->
            CommentCard(
                comment = comment,
                commentCooldownSeconds = commentCooldownSeconds,
                onReply = onReplyComment,
            )
        }
    }
    if (comments != null && comments.items.isNotEmpty()) {
        item(key = "comments-footer") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    comments.isLoading -> CircularProgressIndicator(size = 24.dp, strokeWidth = 3.dp)
                    comments.error != null -> TextButton(text = "加载失败，重试", onClick = onRetry)
                    comments.endReached -> Text(
                        text = "已显示全部 ${comments.items.size} 条评论",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun DetailLabels(
    title: String,
    values: List<String>,
    onValueClick: ((String) -> Unit)? = null,
    onValueLongClick: ((String) -> Unit)? = null,
) {
    DetailSection(title = title) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            values.distinct().forEach { value ->
                if (onValueLongClick != null) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(
                                onClick = { onValueClick?.invoke(value) },
                                onLongClick = { onValueLongClick(value) },
                            ),
                        shape = RoundedCornerShape(8.dp),
                        color = MiuixTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = value,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                } else {
                    Surface(
                        onClick = { onValueClick?.invoke(value) },
                        enabled = onValueClick != null,
                        shape = RoundedCornerShape(8.dp),
                        color = MiuixTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = value,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MiuixTheme.textStyles.footnote1,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentCard(
    comment: CommentItem,
    commentCooldownSeconds: Int = 0,
    onReply: (CommentItem) -> Unit,
) {
    var repliesExpanded by rememberSaveable(comment.id, comment.replies.size) { mutableStateOf(false) }
    val replyArrowRotation by animateFloatAsState(
        targetValue = if (repliesExpanded) 180f else 0f,
        label = "CommentReplyArrow",
    )
    val replyEnabled = commentCooldownSeconds <= 0
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 8.dp,
        insideMargin = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = comment.username?.takeIf { it.isNotBlank() } ?: "匿名用户",
                modifier = Modifier.clickable(enabled = replyEnabled) { onReply(comment) },
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if ((comment.likes ?: 0) > 0) {
                    Text(
                        text = "${comment.likes} 赞",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Text(
                    text = if (commentCooldownSeconds > 0) {
                        "回复 · ${formatCommentCountdown(commentCooldownSeconds)}"
                    } else {
                        "回复"
                    },
                    modifier = Modifier
                        .then(if (!replyEnabled) Modifier.semantics { disabled() } else Modifier)
                        .clickable(enabled = replyEnabled) { onReply(comment) },
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (commentCooldownSeconds > 0) {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    } else {
                        MiuixTheme.colorScheme.primary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = comment.content?.decodeHtml()?.trim().orEmpty().ifBlank { "评论内容为空" },
            modifier = Modifier.clickable(enabled = replyEnabled) { onReply(comment) },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
        if (comment.replies.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .clickable { repliesExpanded = !repliesExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${comment.replies.size} 条回复",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = MiuixIcons.ExpandMore,
                    contentDescription = if (repliesExpanded) "收起回复" else "展开回复",
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = replyArrowRotation },
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(
                visible = repliesExpanded,
                enter = expandVertically(animationSpec = tween(260)) + fadeIn(tween(180)),
                exit = shrinkVertically(animationSpec = tween(210)) + fadeOut(tween(120)),
            ) {
                CommentReplies(
                    replies = comment.replies,
                    replyEnabled = replyEnabled,
                    onReply = onReply,
                )
            }
        }
    }
}

@Composable
private fun CommentReplies(
    replies: List<CommentItem>,
    replyEnabled: Boolean = true,
    onReply: (CommentItem) -> Unit,
) {
    val railColor = MiuixTheme.colorScheme.primaryContainer
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 6.dp)
            .drawBehind {
                drawLine(
                    color = railColor,
                    start = Offset(0f, 0f),
                    end = Offset(0f, size.height),
                    strokeWidth = 2.dp.toPx(),
                )
            }
            .padding(start = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        replies.forEach { reply ->
            Column(
                modifier = Modifier.clickable(enabled = replyEnabled) { onReply(reply) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = reply.username?.takeIf(String::isNotBlank) ?: "匿名用户",
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.primary,
                    )
                    if ((reply.likes ?: 0) > 0) {
                        Text(
                            text = "${reply.likes} 赞",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                Text(
                    text = reply.content?.decodeHtml()?.trim().orEmpty().ifBlank { "回复内容为空" },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                reply.createdAt?.trim()?.takeIf(String::isNotBlank)?.let { createdAt ->
                    Text(
                        text = createdAt,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailLoading() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun DetailError(message: String, onRetry: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Spacer(modifier = Modifier.height(12.dp))
            TextButton(text = "重试", onClick = onRetry)
        }
    }
}

internal class AlbumDetailRepository(
    private val core: JmxCore,
    private val accountRepository: AccountRepository,
) {
    private val chapterPageCounts = ConcurrentHashMap<String, Int>()
    private val failedCountAt = ConcurrentHashMap<String, Long>()

    fun bookshelfAlbum(album: HomeAlbum): HomeAlbum {
        val host = core.imageHostRegistry.current()
        return album.copy(
            imageHost = host,
            coverUrl = dev.jmx.client.core.image.ImageUrl.albumCover(host, album.id),
        )
    }

    suspend fun likeAlbum(albumId: String): JmxResult<ActionResult> =
        accountRepository.withSessionRecovery { core.interactionApi.likeAlbum(albumId) }

    suspend fun favoriteAlbum(albumId: String): JmxResult<ActionResult> =
        core.interactionApi.favoriteAlbum(albumId)

    suspend fun commentAlbum(
        albumId: String,
        comment: String,
        commentId: String? = null,
    ): JmxResult<ActionResult> =
        core.interactionApi.commentAlbum(
            albumId = albumId,
            content = comment,
            status = null,
            commentId = commentId,
        )

    /** 详情映射（章节表、标签、`toRawMap`）也不轻，整段留在 IO 线程上，别在主线程上组装。 */
    suspend fun load(albumId: String): AlbumDetailUiState = withContext(Dispatchers.IO) {
        try {
            val detailResult = withTimeoutOrNull(DETAIL_REQUEST_TIMEOUT_MILLIS) {
                core.publicRead { core.albumApi.detailFull(albumId) }
            } ?: return@withContext AlbumDetailUiState.Error("详情请求超时，请检查网络或切换线路后重试。")
            when (detailResult) {
                is JmxResult.Success -> AlbumDetailUiState.Content(
                    detail = detailResult.value,
                    comments = DetailCommentsState(isLoading = true),
                )
                is JmxResult.Failure -> AlbumDetailUiState.Error(
                    if (detailResult.error is JmxError.Network) NETWORK_RETRY_MEME else detailResult.error.toUiMessage(),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AlbumDetailUiState.Error(error.message ?: "详情加载出现未知异常。")
        }
    }

    suspend fun loadInitialComments(albumId: String): DetailCommentsState = DetailCommentsLoader.load {
        try {
            val result = withTimeoutOrNull(COMMENT_REQUEST_TIMEOUT_MILLIS) {
                core.publicRead { core.interactionApi.albumComments(albumId, page = 1) }
            } ?: return@load DetailCommentsState(error = "评论请求超时，可稍后重试。")
            when (result) {
                is JmxResult.Success -> result.value.toDetailCommentsState()
                is JmxResult.Failure -> DetailCommentsState(
                    error = if (result.error is JmxError.Network) NETWORK_RETRY_MEME else result.error.toUiMessage(),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            DetailCommentsState(error = error.message ?: "评论加载出现未知异常。")
        }
    }

    suspend fun loadMoreComments(
        albumId: String,
        current: DetailCommentsState,
    ): DetailCommentsState = DetailCommentsLoader.load {
        if (current.endReached) return@load current.copy(isLoading = false)
        try {
            when (val result = core.publicRead { core.interactionApi.albumComments(albumId, page = current.nextPage) }) {
                is JmxResult.Success -> {
                    val merged = mergeCommentPages(current.items, result.value.comments)
                    val total = result.value.total ?: current.total
                    current.copy(
                        items = merged,
                        total = total,
                        nextPage = current.nextPage + 1,
                        isLoading = false,
                        endReached = result.value.comments.isEmpty() ||
                            (total != null && merged.size >= total),
                        error = null,
                    )
                }
                is JmxResult.Failure -> current.copy(
                    isLoading = false,
                    error = result.error.toUiMessage(),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            current.copy(isLoading = false, error = error.message ?: "评论加载出现未知异常。")
        }
    }

    fun cachedPageSummary(detail: AlbumDetail): AlbumPageSummary {
        val chapters = detail.readingChapters()
        detail.imageCount?.takeIf { it > 0 }?.let { return AlbumPageSummary.Ready(it, chapters.size, chapters.size) }
        val counts = chapters.mapNotNull { chapterPageCounts[it.id] }
        return if (counts.isEmpty()) AlbumPageSummary.Unavailable(chapters.size)
        else AlbumPageSummary.Ready(counts.sum(), counts.size, chapters.size)
    }

    suspend fun loadPageSummary(
        detail: AlbumDetail,
        onProgress: (AlbumPageSummary.Ready) -> Unit = {},
    ): AlbumPageSummary = backgroundNetwork {
        withContext(Dispatchers.IO) {
            val chapters = detail.readingChapters()
            val initial = cachedPageSummary(detail)
            if (initial is AlbumPageSummary.Ready && initial.resolvedChapters == chapters.size) return@withContext initial
            var resolved = (initial as? AlbumPageSummary.Ready)?.resolvedChapters ?: 0
            var pages = (initial as? AlbumPageSummary.Ready)?.totalPages ?: 0
            val progress = Mutex()
            val now = System.currentTimeMillis()
            val remaining = chapters.filter { !chapterPageCounts.containsKey(it.id) && failedCountAt[it.id]?.let { failed -> now < failed || now - failed >= 30_000L } != false }
            val cursor = java.util.concurrent.atomic.AtomicInteger()
            withTimeoutOrNull(30_000L) {
                coroutineScope {
                    (0 until minOf(2, remaining.size)).map { async {
                        while (true) {
                            val index = cursor.getAndIncrement()
                            if (index >= remaining.size) break
                            val chapter = remaining[index]
                            val count = withTimeoutOrNull(15_000L) { loadChapterPageCount(chapter.id) }
                            if (count == null) failedCountAt[chapter.id] = System.currentTimeMillis()
                            else {
                                chapterPageCounts[chapter.id] = count
                                failedCountAt.remove(chapter.id)
                                progress.withLock {
                                    resolved++; pages += count
                                    onProgress(AlbumPageSummary.Ready(pages, resolved, chapters.size))
                                }
                            }
                        }
                    } }.forEach { it.await() }
                }
            }
            cachedPageSummary(detail)
        }
    }
    private suspend fun loadChapterPageCount(chapterId: String): Int? {
        when (val detailResult = core.chapterApi.detail(chapterId)) {
            is JmxResult.Success -> {
                val count = detailResult.value.imageCount ?: detailResult.value.pageArr.size
                if (count > 0) return count
            }
            is JmxResult.Failure -> Unit
        }
        return when (val templateResult = core.chapterApi.template(chapterId, shunt = DEFAULT_IMAGE_SHUNT)) {
            is JmxResult.Success -> templateResult.value.imageFileNames.size.takeIf { it > 0 }
            is JmxResult.Failure -> null
        }
    }
}

internal sealed interface AlbumDetailUiState {
    data object Loading : AlbumDetailUiState
    data class Content(
        val detail: AlbumDetail,
        val comments: DetailCommentsState,
    ) : AlbumDetailUiState
    data class Error(val message: String) : AlbumDetailUiState
}

private enum class DetailAccountAction { LIKE, FAVORITE, COMMENT }

internal const val COMMENT_RATE_LIMIT_COOLDOWN_SECONDS = 3

internal fun isCommentRateLimitMessage(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    return listOf(
        "重复留言", "重複留言", "连续留言", "連續留言",
        "过快", "過快", "过于频繁", "過於頻繁", "稍后再试", "稍後再試",
    ).any(trimmed::contains)
}

internal fun formatCommentInlineHint(raw: String, statusCode: Int? = null): String {
    val trimmed = raw.trim().ifEmpty { "发表失败，请稍后重试" }
    val codePrefix = statusCode?.let { "[$it] " }.orEmpty()
    return if (isCommentRateLimitMessage(trimmed)) {
        "$codePrefix$trimmed（已保留草稿，请稍候再试）"
    } else {
        "$codePrefix$trimmed"
    }
}

internal fun formatCommentFailureMessage(raw: String): String =
    formatCommentInlineHint(raw)

internal fun collectCommentIds(
    items: List<CommentItem>,
    targetCommentId: String? = null,
): Set<String> {
    val ids = linkedSetOf<String>()
    if (targetCommentId.isNullOrBlank()) {
        items.forEach { item ->
            item.id?.trim()?.takeIf { it.isNotEmpty() }?.let(ids::add)
        }
    } else {
        val parent = items.firstOrNull { it.id == targetCommentId }
        parent?.replies.orEmpty().forEach { reply ->
            reply.id?.trim()?.takeIf { it.isNotEmpty() }?.let(ids::add)
        }
    }
    return ids
}

internal fun hasNewMatchingComment(
    previousIds: Set<String>,
    refreshedItems: List<CommentItem>,
    expectedContent: String,
    targetCommentId: String? = null,
): Boolean {
    val normalizedExpected = expectedContent.trim()
    if (normalizedExpected.isEmpty()) return false
    val candidates = if (targetCommentId.isNullOrBlank()) {
        refreshedItems
    } else {
        refreshedItems.firstOrNull { it.id == targetCommentId }?.replies.orEmpty()
    }
    return candidates.any { item ->
        val id = item.id?.trim()?.takeIf { it.isNotEmpty() } ?: return@any false
        id !in previousIds && item.content?.trim() == normalizedExpected
    }
}

internal fun ActionResult.rejectionMessageOrNull(): String? {
    val normalizedStatus = status?.trim()?.lowercase()
    val normalizedMessage = message?.trim()?.takeIf { it.isNotBlank() }
    if (normalizedStatus in DETAIL_SUCCESS_STATUSES) return null
    if (normalizedStatus.isNullOrEmpty()) {
        return normalizedMessage?.takeIf(::looksLikeActionRejection)
    }
    return normalizedMessage ?: "服务未接受本次操作（$status）"
}

private fun looksLikeActionRejection(message: String): Boolean {
    return listOf(
        "重复留言", "重複", "失败", "失敗", "拒绝", "拒絕", "禁止",
        "无权限", "無權限", "请先登录", "請先登入", "过快", "過快", "无法", "無法",
    ).any(message::contains)
}

internal data class DetailCommentsState(
    val items: List<CommentItem> = emptyList(),
    val total: Int? = null,
    val nextPage: Int = 1,
    val isLoading: Boolean = false,
    val endReached: Boolean = false,
    val error: String? = null,
)

internal sealed interface AlbumPageSummary {
    data object Loading : AlbumPageSummary

    data class Ready(
        val totalPages: Int,
        val resolvedChapters: Int,
        val totalChapters: Int,
    ) : AlbumPageSummary

    data class Unavailable(val totalChapters: Int) : AlbumPageSummary
}

internal fun AlbumDetail.readingChapters(): List<AlbumChapter> {
    return series
        .filter { it.id.isNotBlank() }
        .distinctBy { it.id }
        .ifEmpty {
            listOf(AlbumChapter(id = id, name = name, sort = null))
        }
}

internal fun AlbumChapter.displayName(index: Int): String {
    return name?.decodeHtml()?.trim()?.takeIf { it.isNotBlank() }
        ?: sort?.trim()?.takeIf { it.isNotBlank() }?.let { "第 $it 话" }
        ?: "第 ${index + 1} 话"
}

private fun CommentPage.toDetailCommentsState(): DetailCommentsState {
    val commentTotal = total
    return DetailCommentsState(
        items = comments,
        total = commentTotal,
        nextPage = 2,
        endReached = comments.isEmpty() || (commentTotal != null && comments.size >= commentTotal),
    )
}

private fun mergeCommentPages(
    existing: List<CommentItem>,
    incoming: List<CommentItem>,
): List<CommentItem> {
    val knownIds = existing.mapNotNullTo(mutableSetOf()) { it.id?.takeIf(String::isNotBlank) }
    return buildList(existing.size + incoming.size) {
        addAll(existing)
        incoming.forEach { comment ->
            val id = comment.id?.takeIf(String::isNotBlank)
            if (id == null || knownIds.add(id)) add(comment)
        }
    }
}

private fun AlbumPageSummary.summaryText(detail: AlbumDetail?): String {
    return when (this) {
        AlbumPageSummary.Loading -> detail?.readingChapters()?.size?.let { "$it 话 · 正在统计" } ?: "正在统计"
        is AlbumPageSummary.Ready -> if (resolvedChapters == totalChapters) {
            "$totalPages 页"
        } else {
            "$totalPages+ 页"
        }
        is AlbumPageSummary.Unavailable -> "$totalChapters 话"
    }
}

private fun AlbumPageSummary.sectionText(detail: AlbumDetail): String {
    val chapterCount = detail.readingChapters().size
    return when (this) {
        AlbumPageSummary.Loading -> "共 $chapterCount 话，正在汇总各话页数"
        is AlbumPageSummary.Ready -> if (resolvedChapters == totalChapters) {
            "全 $totalPages 页 · 共 $totalChapters 话"
        } else {
            "已读取 $resolvedChapters/$totalChapters 话，共 $totalPages 页"
        }
        is AlbumPageSummary.Unavailable -> "共 $totalChapters 话"
    }
}

internal fun curvedCoverBounds(
    start: Rect,
    end: Rect,
    progress: Float,
    maxBend: Float,
): Rect {
    val p = progress.coerceIn(0f, 1f)
    val startPoint = start.topLeft
    val endPoint = end.topLeft
    val dx = endPoint.x - startPoint.x
    val dy = endPoint.y - startPoint.y
    val distance = hypot(dx, dy).coerceAtLeast(1f)
    val normal = Offset(-dy / distance, dx / distance)
    val bend = min(distance * 0.24f, maxBend)
    val control1 = startPoint + Offset(dx * 0.24f, dy * 0.24f) + normal * bend
    val control2 = startPoint + Offset(dx * 0.72f, dy * 0.72f) + normal * (bend * 0.72f)
    val topLeft = cubicBezier(startPoint, control1, control2, endPoint, p)
    val width = start.width + (end.width - start.width) * p
    val height = start.height + (end.height - start.height) * p
    return Rect(topLeft, androidx.compose.ui.geometry.Size(width, height))
}

private fun cubicBezier(
    start: Offset,
    control1: Offset,
    control2: Offset,
    end: Offset,
    progress: Float,
): Offset {
    val inverse = 1f - progress
    val startWeight = inverse * inverse * inverse
    val control1Weight = 3f * inverse * inverse * progress
    val control2Weight = 3f * inverse * progress * progress
    val endWeight = progress * progress * progress
    return Offset(
        x = start.x * startWeight + control1.x * control1Weight +
            control2.x * control2Weight + end.x * endWeight,
        y = start.y * startWeight + control1.y * control1Weight +
            control2.y * control2Weight + end.y * endWeight,
    )
}

private fun compactCount(value: Int?): String {
    val number = value ?: 0
    return when {
        number >= 10_000 -> "${(number / 1_000) / 10f}万"
        number >= 1_000 -> "${(number / 100) / 10f}千"
        else -> number.toString()
    }
}

private val DetailTransitionEasing = CubicBezierEasing(0.18f, 0.82f, 0.16f, 1f)
private val DETAIL_HORIZONTAL_PADDING = 16.dp
private val DETAIL_COVER_WIDTH = 128.dp
private val DETAIL_COVER_HEIGHT = 170.6667.dp
private const val DETAIL_INFO_TAB = 0
private const val DETAIL_CATALOG_TAB = 1
private const val DETAIL_COMMENTS_TAB = 2
private const val PAGE_COUNT_CONCURRENCY = 4
internal const val DEFAULT_IMAGE_SHUNT = "1"
private const val DETAIL_ENTER_DURATION_MILLIS = 680
private const val DETAIL_EXIT_DURATION_MILLIS = 560
private const val DETAIL_REQUEST_TIMEOUT_MILLIS = 20_000L
private const val COMMENT_REQUEST_TIMEOUT_MILLIS = 10_000L
private val DETAIL_SUCCESS_STATUSES = setOf("ok", "success", "true", "1")
