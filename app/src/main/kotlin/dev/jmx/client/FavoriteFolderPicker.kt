package dev.jmx.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jmx.client.core.api.FavoriteFolder
import dev.jmx.client.core.api.createdFolderIdOrNull
import dev.jmx.client.core.result.JmxResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

internal const val PARTIAL_CREATE_REFRESH_ERROR = "资料夹已创建，但刷新列表失败，请点击刷新资料夹"

/** Shared by adding a favorite and moving existing favorites; folder 0 is never a move target. */
@Composable
internal fun FavoriteFolderPicker(
    show: Boolean,
    repository: AccountDataRepository,
    sessionRevision: Int,
    onDismiss: () -> Unit,
    onConfirm: (FavoriteFolder) -> Unit,
    busy: Boolean = false,
    error: String? = null,
    onDefault: (() -> Unit)? = null,
    onFoldersUpdated: (List<FavoriteFolder>) -> Unit = {},
    onFolderCreatedMessage: ((String) -> Unit)? = null,
) {
    var folders by remember(repository, sessionRevision) { mutableStateOf<List<FavoriteFolder>>(emptyList()) }
    var loading by remember(repository, sessionRevision) { mutableStateOf(true) }
    var loadError by remember(repository, sessionRevision) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var selectedId by rememberSaveable(show, sessionRevision) { mutableStateOf<String?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val locked = busy || creating
    val selectedFolder = folders.firstOrNull { it.id == selectedId }
    val contentHeight = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.height.toDp() - 160.dp).coerceIn(140.dp, 520.dp)
    }

    fun resetCreateState() {
        isCreating = false
        creating = false
        newFolderName = ""
        createError = null
    }

    LaunchedEffect(show, sessionRevision) {
        resetCreateState()
    }

    LaunchedEffect(show, repository, sessionRevision, retry) {
        if (!show) return@LaunchedEffect
        loading = true
        loadError = null
        val requestedIdentity = repository.accountIdentity()
        val result = repository.loadFavoriteFolders()
        if (repository.accountIdentity() != requestedIdentity) {
            folders = emptyList()
            selectedId = null
            loadError = "账号已变化，请重新打开资料夹选择"
            loading = false
            return@LaunchedEffect
        }
        when (result) {
            is JmxResult.Success -> {
                folders = favoriteFolderChoices(result.value)
                if (selectedId != "0" && folders.none { it.id == selectedId }) selectedId = null
            }
            is JmxResult.Failure -> {
                folders = emptyList()
                loadError = result.error.toUiMessage()
            }
        }
        loading = false
    }

    fun submitCreateFolder() {
        if (creating) return
        val validationError = validateFavoriteFolderName(newFolderName, folders)
        if (validationError != null) {
            createError = validationError
            return
        }
        val trimmed = newFolderName.trim()
        val beforeIds = folders.map { it.id }.toSet()
        val requestedIdentity = repository.accountIdentity()
        creating = true
        createError = null
        scope.launch {
            try {
                when (val created = repository.createFavoriteFolder(trimmed)) {
                    is JmxResult.Failure -> {
                        if (repository.accountIdentity() != requestedIdentity) {
                            createError = "账号已变化，请重新打开资料夹选择"
                        } else {
                            createError = formatFavoriteFolderError(created.error)
                        }
                    }
                    is JmxResult.Success -> {
                        val returnedId = created.value.createdFolderIdOrNull()
                        val successMsg = created.value.message?.takeIf { it.isNotBlank() }
                        val refreshed = repository.loadFavoriteFolders()
                        if (repository.accountIdentity() != requestedIdentity) {
                            resetCreateState()
                            folders = emptyList()
                            selectedId = null
                            loadError = "账号已变化，请重新打开资料夹选择"
                            return@launch
                        }
                        when (refreshed) {
                            is JmxResult.Success -> {
                                val fresh = favoriteFolderChoices(refreshed.value)
                                folders = fresh
                                loadError = null
                                loading = false
                                onFoldersUpdated(fresh)
                                resolveCreatedFolderId(beforeIds, fresh, returnedId, trimmed)?.let { newId ->
                                    selectedId = newId
                                }
                                resetCreateState()
                                onFolderCreatedMessage?.invoke(successMsg ?: "已创建资料夹「$trimmed」")
                            }
                            is JmxResult.Failure -> {
                                // 半成功：切回列表视图并提示刷新，避免停留在新建态重复创建。
                                resetCreateState()
                                loading = false
                                loadError = PARTIAL_CREATE_REFRESH_ERROR
                                onFolderCreatedMessage?.invoke(PARTIAL_CREATE_REFRESH_ERROR)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                createError = failure.message ?: "创建资料夹失败，请重试"
            } finally {
                creating = false
            }
        }
    }

    WindowDialog(
        show = show,
        title = when {
            isCreating -> "新建资料夹"
            onDefault != null -> "选择收藏资料夹"
            else -> "移动到资料夹"
        },
        onDismissRequest = {
            if (!locked) {
                resetCreateState()
                onDismiss()
            }
        },
    ) {
        if (isCreating) {
            FavoriteFolderCreateForm(
                name = newFolderName,
                onNameChange = {
                    newFolderName = it
                    createError = null
                },
                creating = creating,
                error = createError,
                maxHeight = contentHeight,
                cancelText = "返回",
                onCancel = {
                    if (!creating) {
                        resetCreateState()
                    }
                },
                onSubmit = ::submitCreateFolder,
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = contentHeight),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (busy) {
                    LinearProgressIndicator()
                    Text(text = "正在处理，请稍候…", style = MiuixTheme.textStyles.footnote1)
                }
                if (error != null) {
                    Text(text = error, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1)
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    if (onDefault != null) {
                        item(key = "default") {
                            FavoriteFolderChoice(
                                title = "默认收藏",
                                summary = "仅收藏，不指定资料夹",
                                checked = selectedId == "0",
                                enabled = !locked,
                                onClick = { selectedId = "0" },
                            )
                        }
                    }
                    when {
                        loading -> item(key = "loading") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(size = 24.dp)
                                Text(text = "正在读取资料夹…", style = MiuixTheme.textStyles.body2)
                            }
                        }
                        loadError != null -> item(key = "error") {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(text = loadError.orEmpty(), color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        text = if (loadError == PARTIAL_CREATE_REFRESH_ERROR) "刷新资料夹" else "重试",
                                        onClick = { retry++ },
                                        enabled = !locked,
                                    )
                                    TextButton(
                                        text = "新建资料夹",
                                        onClick = {
                                            createError = null
                                            newFolderName = ""
                                            isCreating = true
                                        },
                                        enabled = !locked,
                                    )
                                }
                            }
                        }
                        folders.isEmpty() -> item(key = "empty") {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = if (onDefault != null) "暂无自建资料夹，可使用默认收藏或直接新建。" else "暂无可移动的资料夹，请先新建或刷新资料夹。",
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(text = "刷新资料夹", onClick = { retry++ }, enabled = !locked)
                                    TextButton(
                                        text = "新建资料夹",
                                        onClick = {
                                            createError = null
                                            newFolderName = ""
                                            isCreating = true
                                        },
                                        enabled = !locked,
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                    )
                                }
                            }
                        }
                        else -> items(folders, key = FavoriteFolder::id) { folder ->
                            FavoriteFolderChoice(
                                title = folder.displayName(),
                                summary = null,
                                checked = selectedId == folder.id,
                                enabled = !locked,
                                onClick = { selectedId = folder.id },
                            )
                        }
                    }
                }
                if (!loading && loadError == null && folders.isNotEmpty()) {
                    TextButton(
                        text = "新建资料夹",
                        onClick = {
                            createError = null
                            newFolderName = ""
                            isCreating = true
                        },
                        enabled = !locked,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(
                        text = "取消",
                        onClick = {
                            if (!locked) {
                                resetCreateState()
                                onDismiss()
                            }
                        },
                        enabled = !locked,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = if (busy) "正在处理…" else "确认",
                        onClick = {
                            if (selectedId == "0" && onDefault != null) onDefault()
                            else selectedFolder?.let(onConfirm)
                        },
                        enabled = !locked && ((selectedId == "0" && onDefault != null) || (!loading && loadError == null && selectedFolder != null)),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CreateFavoriteFolderDialog(
    show: Boolean,
    repository: AccountDataRepository,
    existingFolders: List<FavoriteFolder>,
    onDismiss: () -> Unit,
    onFoldersUpdated: (List<FavoriteFolder>) -> Unit,
    onPartialSuccess: (String) -> Unit,
    onSuccessMessage: (String) -> Unit,
) {
    var folderName by remember(show) { mutableStateOf("") }
    var creating by remember(show) { mutableStateOf(false) }
    var error by remember(show) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val contentHeight = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.height.toDp() - 160.dp).coerceIn(140.dp, 420.dp)
    }

    fun submit() {
        if (creating) return
        val validationError = validateFavoriteFolderName(folderName, existingFolders)
        if (validationError != null) {
            error = validationError
            return
        }
        val trimmed = folderName.trim()
        val requestedIdentity = repository.accountIdentity()
        creating = true
        error = null
        scope.launch {
            try {
                when (val created = repository.createFavoriteFolder(trimmed)) {
                    is JmxResult.Failure -> {
                        error = if (repository.accountIdentity() != requestedIdentity) {
                            "账号已变化，请重新打开收藏页"
                        } else {
                            formatFavoriteFolderError(created.error)
                        }
                    }
                    is JmxResult.Success -> {
                        val successMsg = created.value.message?.takeIf { it.isNotBlank() }
                        val refreshed = repository.loadFavoriteFolders()
                        if (repository.accountIdentity() != requestedIdentity) {
                            onDismiss()
                            return@launch
                        }
                        when (refreshed) {
                            is JmxResult.Success -> {
                                onFoldersUpdated(favoriteFolderChoices(refreshed.value))
                                onSuccessMessage(successMsg ?: "已创建资料夹「$trimmed」")
                                onDismiss()
                            }
                            is JmxResult.Failure -> {
                                onPartialSuccess(PARTIAL_CREATE_REFRESH_ERROR)
                                onDismiss()
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "创建资料夹失败，请重试"
            } finally {
                creating = false
            }
        }
    }

    WindowDialog(
        show = show,
        title = "新建资料夹",
        onDismissRequest = { if (!creating) onDismiss() },
    ) {
        FavoriteFolderCreateForm(
            name = folderName,
            onNameChange = {
                folderName = it
                error = null
            },
            creating = creating,
            error = error,
            maxHeight = contentHeight,
            cancelText = "取消",
            onCancel = { if (!creating) onDismiss() },
            onSubmit = ::submit,
        )
    }
}

@Composable
private fun FavoriteFolderCreateForm(
    name: String,
    onNameChange: (String) -> Unit,
    creating: Boolean,
    error: String?,
    maxHeight: Dp,
    cancelText: String,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (creating) {
            LinearProgressIndicator()
            Text(text = "正在创建资料夹…", style = MiuixTheme.textStyles.footnote1)
        }
        TextField(
            value = name,
            onValueChange = onNameChange,
            label = "资料夹名称",
            singleLine = true,
            enabled = !creating,
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) {
            Text(
                text = error,
                color = MiuixTheme.colorScheme.error,
                style = MiuixTheme.textStyles.footnote1,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = cancelText,
                onClick = onCancel,
                enabled = !creating,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = if (creating) "创建中…" else "创建",
                onClick = onSubmit,
                enabled = !creating,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun FavoriteFolderChoice(
    title: String,
    summary: String?,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            role = Role.RadioButton
            selected = checked
        },
        shape = RoundedCornerShape(12.dp),
        color = if (checked) MiuixTheme.colorScheme.primary.copy(alpha = 0.1f) else Color.Transparent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = title, style = MiuixTheme.textStyles.body2)
                if (summary != null) Text(text = summary, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            Checkbox(state = ToggleableState(checked), onClick = null, enabled = enabled)
        }
    }
}

