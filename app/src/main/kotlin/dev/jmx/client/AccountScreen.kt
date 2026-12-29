package dev.jmx.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Contacts
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Favorites
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Show
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

internal data class LoginUiFailure(
    val title: String,
    val message: String,
)

internal enum class LoginDialogMode {
    RE_LOGIN,
    ADD_ACCOUNT,
}

internal fun openExternalUrlSafely(
    context: Context,
    url: String,
    clipLabel: String = "JMComicX 注册链接",
) {
    val activity = context.findActivity()
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        if (activity == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launchContext = activity ?: context
    runCatching {
        launchContext.startActivity(intent)
    }.onFailure {
        val copied = runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(clipLabel, url))
            true
        }.getOrDefault(false)
        val message = if (copied) {
            "未找到可用浏览器，已复制链接"
        } else {
            "无法打开链接，请手动访问：$url"
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun AccountScreen(
    innerPadding: PaddingValues,
    backdrop: LayerBackdrop? = null,
    profile: AccountProfile?,
    imageHost: String,
    onLoginRequested: () -> Unit,
    onLogout: () -> Unit,
    onFavorites: () -> Unit,
    onHistory: () -> Unit,
    onDaily: () -> Unit,
    onAbout: () -> Unit,
    onDownloads: () -> Unit,
    favoriteUpdateCount: Int = 0,
    customAvatarFileName: String? = null,
    onCustomAvatarChanged: (String?) -> Unit = {},
    onCommentsHistory: () -> Unit = {},
    onTaskCenter: () -> Unit = {},
    accountKey: String? = null,
    savedAccounts: List<StoredAccountSnapshot> = emptyList(),
    isSwitchingAccount: Boolean = false,
    onOpenAccountSwitcher: () -> Unit = {},
    onFollowedArtists: () -> Unit = {},
    followedUpdateCount: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAvatarActions by remember { mutableStateOf(false) }
    var avatarUpdating by remember { mutableStateOf(false) }
    val customAvatarFile = remember(context.filesDir, customAvatarFileName) {
        customAvatarFileName
            ?.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') }
            ?.let { File(context.filesDir, it) }
            ?.takeIf { it.isFile && it.exists() }
    }
    val currentAccountKey by rememberUpdatedState(accountKey)
    val currentOnCustomAvatarChanged by rememberUpdatedState(onCustomAvatarChanged)
    val avatarPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null || avatarUpdating) return@rememberLauncherForActivityResult
        val targetAccountKey = currentAccountKey
        avatarUpdating = true
        scope.launch {
            try {
                val savedFileName = withContext(Dispatchers.IO) {
                    saveCustomAvatar(context, uri, targetAccountKey)
                }
                if (currentAccountKey == targetAccountKey) {
                    currentOnCustomAvatarChanged(savedFileName)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, "头像处理失败", Toast.LENGTH_SHORT).show()
            } finally {
                avatarUpdating = false
            }
        }
    }
    fun launchAvatarPicker() {
        avatarPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }
    val avatarUrl = remember(profile?.avatar, imageHost) {
        resolveUserAvatarUrl(imageHost, profile?.avatar)
    }
    val levelName = remember(profile?.levelName) {
        profile?.levelName?.takeIf { it.isNotBlank() }
    }
    WindowDialog(
        show = showAvatarActions,
        title = "头像设置",
        summary = "当前已使用本地自定义头像。",
        onDismissRequest = { if (!avatarUpdating) showAvatarActions = false },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(
                text = "更换头像",
                enabled = !avatarUpdating,
                onClick = {
                    showAvatarActions = false
                    launchAvatarPicker()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            TextButton(
                text = "恢复默认头像",
                enabled = !avatarUpdating,
                onClick = {
                    showAvatarActions = false
                    val targetAccountKey = currentAccountKey
                    avatarUpdating = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                cleanupOldCustomAvatars(
                                    filesDir = context.filesDir,
                                    accountKey = targetAccountKey,
                                    keepFileName = null,
                                )
                            }
                            if (currentAccountKey == targetAccountKey) {
                                currentOnCustomAvatarChanged(null)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context, "恢复默认头像失败", Toast.LENGTH_SHORT).show()
                        } finally {
                            avatarUpdating = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(
                text = "取消",
                enabled = !avatarUpdating,
                onClick = { showAvatarActions = false },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(
            start = 12.dp,
            top = innerPadding.calculateTopPadding() + 18.dp,
            end = 12.dp,
            bottom = innerPadding.calculateBottomPadding() + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "account-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = profile == null && !isSwitchingAccount, onClick = onLoginRequested)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AccountAvatar(
                    localFile = customAvatarFile,
                    url = avatarUrl,
                    username = profile?.username ?: "未登录",
                    enabled = !avatarUpdating && !isSwitchingAccount,
                    onClick = {
                        if (customAvatarFile == null) {
                            launchAvatarPicker()
                        } else {
                            showAvatarActions = true
                        }
                    },
                )
                Spacer(modifier = Modifier.width(18.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = profile?.username ?: "未登录",
                        style = MiuixTheme.textStyles.title2,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (levelName != null) {
                        Text(
                            text = levelName,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (profile == null) {
                        Text(
                            text = "点击登录后查看账户资料",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else {
                        profile.id?.let { uid ->
                            Text(
                                text = "UID $uid",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
                if (profile != null || savedAccounts.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        onClick = onOpenAccountSwitcher,
                        enabled = !isSwitchingAccount,
                        shape = CircleShape,
                        color = MiuixTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (isSwitchingAccount) {
                                CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
                            }
                            Text(
                                text = if (isSwitchingAccount) "切换中" else "切换账号",
                                style = MiuixTheme.textStyles.footnote1,
                                fontWeight = FontWeight.Medium,
                                color = if (isSwitchingAccount) {
                                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                                } else {
                                    MiuixTheme.colorScheme.primary
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        item(key = "account-overview") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AccountStat("等级", profile?.level?.let { "LV $it" } ?: "-")
                    AccountStat("J coins", profile?.coin?.toString() ?: "-")
                    AccountStat("收藏", profile?.currentFavoriteCount?.toString() ?: "-")
                }
                Spacer(modifier = Modifier.height(22.dp))
                AccountProgress(
                    title = "等级经验",
                    value = profile?.currentLevelExp,
                    maximum = profile?.nextLevelExp,
                    progress = accountProgress(
                        profile?.currentLevelExp,
                        profile?.nextLevelExp,
                        profile?.expPercent,
                    ),
                )
                Spacer(modifier = Modifier.height(18.dp))
                AccountProgress(
                    title = "收藏容量",
                    value = profile?.currentFavoriteCount,
                    maximum = profile?.maxFavoriteCount,
                    progress = accountProgress(
                        profile?.currentFavoriteCount,
                        profile?.maxFavoriteCount,
                    ),
                )
            }
        }
        item(key = "account-library") {
            Column {
                SmallTitle(text = "内容")
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "漫画收藏",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Favorites, "漫画收藏") },
                        endActions = {
                            // 有更新才出现：红点 + 部数。数字说的是"几部漫画有更新"，
                            // 具体更新了几话在收藏页每部漫画的封面上单独标。
                            if (favoriteUpdateCount > 0) {
                                FavoriteUpdateBadge(count = favoriteUpdateCount)
                            }
                        },
                        onClick = onFavorites,
                    )
                    ArrowPreference(
                        title = "我的关注",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Contacts, "我的关注") },
                        endActions = {
                            if (followedUpdateCount > 0) {
                                FavoriteUpdateBadge(count = followedUpdateCount)
                            }
                        },
                        onClick = onFollowedArtists,
                    )
                    ArrowPreference(
                        title = "离线下载",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Download, "离线下载") },
                        onClick = onDownloads,
                    )
                    ArrowPreference(
                        title = "观看历史",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Recent, "观看历史") },
                        onClick = onHistory,
                    )
                    ArrowPreference(
                        title = "我的评论",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Edit, "我的评论") },
                        onClick = onCommentsHistory,
                    )
                    ArrowPreference(
                        title = "每日签到",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Tasks, "每日签到") },
                        onClick = onDaily,
                    )
                    ArrowPreference(
                        title = "任务中心",
                        summary = "经验与金币任务追踪",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Notes, "任务中心") },
                        onClick = onTaskCenter,
                    )
                }
            }
        }
        item(key = "account-about") {
            Column {
                SmallTitle(text = "其他")
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "关于 JMComicX",
                        startAction = { AccountPreferenceIcon(MiuixIcons.Info, "关于") },
                        onClick = onAbout,
                    )
                }
            }
        }
        if (profile != null) item(key = "account-logout") {
            TextButton(
                text = "退出登录",
                enabled = !isSwitchingAccount,
                onClick = onLogout,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AccountPreferenceIcon(imageVector: ImageVector, contentDescription: String) {
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = Modifier
            .padding(end = 10.dp)
            .size(26.dp),
        tint = MiuixTheme.colorScheme.onSurface,
    )
}

/**
 * 漫画收藏行右侧的更新角标：红底数字，表示有几部漫画更新了。
 *
 * 用 [Badge] 的带内容形态（16dp）而不是自绘圆点——MIUIX 已经把配色、字号、垂直居中都定死了，
 * 另起一套只会在深浅色主题之间各偏一点。
 */
@Composable
private fun FavoriteUpdateBadge(count: Int) {
    Badge(
        modifier = Modifier.semantics {
            contentDescription = "$count 部漫画有更新"
        },
    ) {
        Text(text = if (count > 99) "99+" else count.toString())
    }
}

@Composable
private fun AccountAvatar(
    localFile: File?,
    url: String?,
    username: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val avatarModel: Any? = localFile ?: url
    val actionHint = if (localFile != null) "更换或恢复默认头像" else "设置自定义头像"
    Box(
        modifier = Modifier
            .size(82.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = "$username 的头像，$actionHint" },
        contentAlignment = Alignment.Center,
    ) {
        if (avatarModel == null) {
            AccountAvatarFallback()
        } else {
            SubcomposeAsyncImage(
                model = avatarModel,
                contentDescription = "$username 的头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { CircularProgressIndicator(size = 24.dp, strokeWidth = 3.dp) },
                error = { AccountAvatarFallback() },
                success = { SubcomposeAsyncImageContent() },
            )
        }
    }
}

private const val CUSTOM_AVATAR_MAX_DIMENSION = 512
private const val CUSTOM_AVATAR_FILE_PREFIX = "custom_avatar_"
private const val CUSTOM_AVATAR_FILE_SUFFIX = ".png"

private fun accountAvatarPrefix(accountKey: String?): String =
    accountKey?.takeIf { it.isNotBlank() }
        ?.let { "${CUSTOM_AVATAR_FILE_PREFIX}${safeAccountAvatarHash(it)}_" }
        ?: CUSTOM_AVATAR_FILE_PREFIX

private fun saveCustomAvatar(context: Context, uri: Uri, accountKey: String?): String {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        val maxSide = maxOf(width, height)
        if (maxSide > CUSTOM_AVATAR_MAX_DIMENSION) {
            val scale = CUSTOM_AVATAR_MAX_DIMENSION.toFloat() / maxSide.toFloat()
            val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
            val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
            decoder.setTargetSize(targetWidth, targetHeight)
        }
    }
    val prefix = accountAvatarPrefix(accountKey)
    val fileName = "$prefix${System.currentTimeMillis()}$CUSTOM_AVATAR_FILE_SUFFIX"
    val targetFile = File(context.filesDir, fileName)
    try {
        FileOutputStream(targetFile).use { stream ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                error("PNG 压缩失败")
            }
            stream.flush()
        }
    } catch (error: Throwable) {
        targetFile.delete()
        throw error
    } finally {
        bitmap.recycle()
    }
    cleanupOldCustomAvatars(context.filesDir, accountKey = accountKey, keepFileName = fileName)
    return fileName
}

private fun cleanupOldCustomAvatars(
    filesDir: File,
    accountKey: String?,
    keepFileName: String? = null,
) {
    val prefix = accountAvatarPrefix(accountKey)
    filesDir.listFiles { file ->
        if (!file.isFile || !file.name.startsWith(prefix) || !file.name.endsWith(CUSTOM_AVATAR_FILE_SUFFIX)) {
            return@listFiles false
        }
        if (file.name == keepFileName) return@listFiles false
        val middle = file.name.removePrefix(prefix).removeSuffix(CUSTOM_AVATAR_FILE_SUFFIX)
        // Ensures unhashed (logged-out) cleanup only touches legacy timestamped files, never hashed account avatars.
        middle.isNotEmpty() && middle.all { it.isDigit() }
    }?.forEach { stale -> stale.delete() }
}

@Composable
private fun AccountAvatarFallback() {
    Icon(
        imageVector = MiuixIcons.Contacts,
        contentDescription = null,
        modifier = Modifier.size(36.dp),
        tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
    )
}

@Composable
private fun AccountStat(label: String, value: String) {
    Column(
        modifier = Modifier.width(98.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = value,
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun AccountProgress(
    title: String,
    value: Int?,
    maximum: Int?,
    progress: Float,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (value != null && maximum != null) "$value/$maximum" else "-",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun AccountLoginDialog(
    show: Boolean,
    initialUsername: String,
    submitting: Boolean,
    failure: LoginUiFailure?,
    onDismiss: () -> Unit,
    onSubmit: (username: String, password: String) -> Unit,
    mode: LoginDialogMode = LoginDialogMode.RE_LOGIN,
) {
    val context = LocalContext.current
    var username by remember(show, initialUsername) { mutableStateOf(initialUsername) }
    var password by remember(show) { mutableStateOf("") }
    var passwordVisible by remember(show) { mutableStateOf(false) }
    LaunchedEffect(show) {
        if (!show) {
            password = ""
            passwordVisible = false
        }
    }
    val canSubmit = username.isNotBlank() && password.isNotBlank() && !submitting
    val title = if (mode == LoginDialogMode.ADD_ACCOUNT) "添加新账号" else "账号登录"
    val summary = failure?.let { "${it.title}：${it.message}" }
        ?: if (mode == LoginDialogMode.ADD_ACCOUNT) "登录失败或取消不会影响当前已登录账号。" else null

    WindowDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = { if (!submitting) onDismiss() },
    ) {
        TextField(
            value = username,
            onValueChange = { username = it },
            label = "账号",
            singleLine = true,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(12.dp))
        TextField(
            value = password,
            onValueChange = { password = it },
            label = "密码",
            singleLine = true,
            enabled = !submitting,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = MiuixIcons.Show,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        tint = if (passwordVisible) {
                            MiuixTheme.colorScheme.primary
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantActions
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(14.dp))
        SignupLinksRow(
            enabled = !submitting,
            onOpenUrl = { url -> openExternalUrlSafely(context, url) },
        )
        Spacer(modifier = Modifier.height(14.dp))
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
                text = if (submitting) "登录中" else "登录",
                enabled = canSubmit,
                onClick = { onSubmit(username.trim(), password) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
internal fun AccountSwitcherDialog(
    show: Boolean,
    accounts: List<StoredAccountSnapshot>,
    activeAccountKey: String?,
    imageHost: String,
    isSwitching: Boolean,
    onDismiss: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
) {
    val context = LocalContext.current
    var pendingRemoveKey by remember(show) { mutableStateOf<String?>(null) }
    LaunchedEffect(show) {
        if (!show) pendingRemoveKey = null
    }
    LaunchedEffect(accounts) {
        if (pendingRemoveKey != null && accounts.none { it.accountKey == pendingRemoveKey }) {
            pendingRemoveKey = null
        }
    }

    WindowDialog(
        show = show,
        title = "切换账号",
        summary = if (accounts.isEmpty()) {
            "暂无已保存账号，可添加新账号或前往官网注册。"
        } else {
            "最多保存 $MAX_SAVED_ACCOUNTS 个账号，点击立即热切换。"
        },
        onDismissRequest = { if (!isSwitching) onDismiss() },
    ) {
        if (accounts.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                accounts.forEach { snapshot ->
                    key(snapshot.accountKey) {
                    val isActive = snapshot.accountKey == activeAccountKey
                    val confirmingRemove = pendingRemoveKey == snapshot.accountKey
                    val displayName = snapshot.profile?.username?.takeIf { it.isNotBlank() } ?: snapshot.accountKey
                    val hasValidAvs = remember(snapshot.cookies, show) {
                        hasLiveAvsCookie(snapshot.cookies, System.currentTimeMillis())
                    }
                    val localAvatar = remember(context.filesDir, snapshot.customAvatarFileName) {
                        snapshot.customAvatarFileName
                            ?.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') }
                            ?.let { File(context.filesDir, it) }
                            ?.takeIf { it.isFile && it.exists() }
                    }
                    val avatarUrl = remember(snapshot.profile?.avatar, imageHost) {
                        resolveUserAvatarUrl(imageHost, snapshot.profile?.avatar)
                    }
                    Surface(
                        onClick = {
                            if (!confirmingRemove) {
                                onSwitchAccount(snapshot.accountKey)
                            }
                        },
                        enabled = !isSwitching,
                        shape = RoundedCornerShape(12.dp),
                        color = if (isActive) {
                            MiuixTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        } else {
                            MiuixTheme.colorScheme.surfaceContainerHigh
                        },
                        border = if (isActive) {
                            BorderStroke(1.dp, MiuixTheme.colorScheme.primary.copy(alpha = 0.45f))
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.surface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val model: Any? = localAvatar ?: avatarUrl
                                    if (model == null) {
                                        Icon(
                                            imageVector = MiuixIcons.Contacts,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                                        )
                                    } else {
                                        SubcomposeAsyncImage(
                                            model = model,
                                            contentDescription = "$displayName 的头像",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                            error = {
                                                Icon(
                                                    imageVector = MiuixIcons.Contacts,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(20.dp),
                                                    tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                                                )
                                            },
                                            success = { SubcomposeAsyncImageContent() },
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = displayName,
                                        style = MiuixTheme.textStyles.body2,
                                        fontWeight = FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val statusText = buildString {
                                        snapshot.profile?.id?.let { uid -> append("UID $uid · ") }
                                        when {
                                            isActive -> append("当前使用")
                                            hasValidAvs -> append("可直接切换")
                                            else -> append("切换时尝试自动重登")
                                        }
                                    }
                                    Text(
                                        text = statusText,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = if (isActive) {
                                            MiuixTheme.colorScheme.primary
                                        } else {
                                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isActive) {
                                    Icon(
                                        imageVector = MiuixIcons.Basic.Check,
                                        contentDescription = "当前账号",
                                        tint = MiuixTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .size(18.dp),
                                    )
                                }
                                IconButton(
                                    enabled = !isSwitching,
                                    onClick = {
                                        pendingRemoveKey = if (confirmingRemove) null else snapshot.accountKey
                                    },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Delete,
                                        contentDescription = "移除 $displayName",
                                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (confirmingRemove) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (isActive) "移除当前账号？" else "确认移除？",
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.error,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        text = "取消",
                                        enabled = !isSwitching,
                                        onClick = { pendingRemoveKey = null },
                                    )
                                    TextButton(
                                        text = "移除",
                                        enabled = !isSwitching,
                                        onClick = {
                                            pendingRemoveKey = null
                                            onRemoveAccount(snapshot.accountKey)
                                        },
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
        TextButton(
            text = if (isSwitching) "切换中..." else "添加新账号",
            enabled = !isSwitching,
            onClick = onAddAccount,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
        Spacer(modifier = Modifier.height(10.dp))
        SignupLinksRow(
            enabled = !isSwitching,
            onOpenUrl = { url -> openExternalUrlSafely(context, url) },
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextButton(
            text = "关闭",
            enabled = !isSwitching,
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SignupLinksRow(
    enabled: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "没有账号？",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = "官网注册",
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier
                .clickable(enabled = enabled) { onOpenUrl(OFFICIAL_SIGNUP_URL) }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
        Text(
            text = "·",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = "备用发布页",
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier
                .clickable(enabled = enabled) { onOpenUrl(BACKUP_PUBLISH_URL) }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}
