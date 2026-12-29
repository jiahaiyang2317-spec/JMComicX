package dev.jmx.client

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun TaskCenterScreen(
    innerPadding: PaddingValues,
    profile: AccountProfile?,
    store: TaskCenterStore,
    onRequireLogin: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountKey = remember(profile) { profile?.let(::stableAccountKey) }

    if (profile == null || accountKey.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.surface)
                .padding(innerPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "请先登录后查看任务中心",
                    style = MiuixTheme.textStyles.title3,
                    color = MiuixTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "任务进度按账号独立保存，不与游客或其它账号混用。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    text = "前往登录",
                    onClick = onRequireLogin,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
        return
    }

    val envelope by store.envelope.collectAsState()
    var nowEpochMs by remember(accountKey) { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(accountKey, store) {
        val currentNow = System.currentTimeMillis()
        nowEpochMs = currentNow
        store.ensureCurrentCycle(accountKey, currentNow)
        while (true) {
            delay(1_000L)
            nowEpochMs = System.currentTimeMillis()
        }
    }

    val progress = remember(envelope, accountKey, nowEpochMs / 60_000L, taskCycleKey(nowEpochMs)) {
        resolveAccountTaskProgress(envelope, accountKey, nowEpochMs)
    }
    val resetCountdown = remember(nowEpochMs) {
        formatTaskResetCountdown(secondsUntilNextTaskReset(nowEpochMs))
    }

    val officialPrimaryUrl = remember(profile.username) {
        buildOfficialTaskProfileUrl(officialPrimaryBaseUrl(), profile.username)
    }
    val officialAltUrl = remember(profile.username) {
        buildOfficialTaskProfileUrl(OFFICIAL_ALT_DOMAIN_URL, profile.username)
    }
    val officialBackupUrl = remember(profile.username) {
        buildOfficialTaskProfileUrl(officialBackupBaseUrl(), profile.username)
    }

    fun adjustManual(taskId: String, delta: Int) {
        scope.launch {
            store.adjustManualTask(accountKey, taskId, delta, System.currentTimeMillis())
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(
            start = 12.dp,
            top = innerPadding.calculateTopPadding() + 14.dp,
            end = 12.dp,
            bottom = innerPadding.calculateBottomPadding() + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "task-profile-snapshot") {
            TaskProfileSnapshotCard(
                profile = profile,
                resetCountdown = resetCountdown,
            )
        }

        item(key = "task-exp-section") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallTitle(text = "经验任务（EXP）")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    TaskGroupLabel("一次性任务（跨周期保留）")
                    Spacer(modifier = Modifier.height(8.dp))
                    TaskToggleRow(
                        title = "註冊",
                        rewardLabel = "+10 EXP",
                        hint = "登录态默认勾选 · 支持手动校正",
                        checked = progress.effectiveRegisterDone(),
                        onToggle = { next ->
                            adjustManual(TASK_ID_ONCE_REGISTER, if (next) 1 else -1)
                        },
                    )
                    TaskDivider()
                    TaskToggleRow(
                        title = "新增暱稱",
                        rewardLabel = "+25 EXP",
                        hint = "网页手动打卡",
                        checked = progress.onceNicknameDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_ONCE_NICKNAME, if (next) 1 else -1)
                        },
                    )
                    TaskDivider()
                    TaskToggleRow(
                        title = "更換大頭貼",
                        rewardLabel = "+25 EXP",
                        hint = "网页手动打卡（仅官网生效，不与本地头像联动）",
                        checked = progress.onceAvatarDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_ONCE_AVATAR, if (next) 1 else -1)
                        },
                    )
                    TaskDivider()
                    TaskToggleRow(
                        title = "上傳分享",
                        rewardLabel = "+1000 EXP",
                        hint = "网页手动打卡",
                        checked = progress.onceUploadExpDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_ONCE_UPLOAD_EXP, if (next) 1 else -1)
                        },
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    TaskGroupLabel("每日任务（UTC+8 12:00 重置）")
                    Spacer(modifier = Modifier.height(8.dp))
                    TaskToggleRow(
                        title = "每日登入",
                        rewardLabel = "+10 EXP",
                        hint = "签到自动联动 · 支持手动校正（自动签到按本地日期记录，午后切换可手动校准）",
                        checked = progress.dailyLoginDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_DAILY_LOGIN, if (next) 1 else -1)
                        },
                    )
                    TaskDivider()
                    TaskProgressRow(
                        title = "每日表示喜歡作品",
                        rewardLabel = "5 EXP / 次",
                        hint = "详情页喜欢成功自动联动 · 按作品去重封顶 4/4",
                        current = progress.safeLikedAlbumIds().size,
                        target = TASK_DAILY_LIKE_TARGET,
                    )
                    TaskDivider()
                    TaskProgressRow(
                        title = "每日發表評論",
                        rewardLabel = "+15 EXP",
                        hint = "自动联动 · 本端已锁定 24h 滚动合计 1 次",
                        current = progress.dailyCommentCountExp,
                        target = TASK_DAILY_COMMENT_EXP_TARGET,
                    )
                    TaskDivider()
                    TaskProgressRow(
                        title = "每日回覆評論",
                        rewardLabel = "+8 EXP",
                        hint = "自动联动 · 本端已锁定 24h 滚动合计 1 次",
                        current = progress.dailyReplyCountExp,
                        target = TASK_DAILY_REPLY_EXP_TARGET,
                    )
                    TaskDivider()
                    TaskManualCounterRow(
                        title = "點擊廣告",
                        rewardLabel = "5 EXP / 次",
                        hint = "网页手动打卡",
                        current = progress.dailyAdCountExp,
                        target = TASK_DAILY_AD_EXP_TARGET,
                        onIncrement = { adjustManual(TASK_ID_DAILY_AD_EXP, 1) },
                        onDecrement = { adjustManual(TASK_ID_DAILY_AD_EXP, -1) },
                    )
                }
            }
        }

        item(key = "task-coin-section") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallTitle(text = "金币任务（J Coins）")
                TaskSafeguardWarningCard()
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    TaskGroupLabel("一次性 / 网页项")
                    Spacer(modifier = Modifier.height(8.dp))
                    TaskToggleRow(
                        title = "上傳分享",
                        rewardLabel = "+10000 J Coins",
                        hint = "网页手动打卡",
                        checked = progress.onceUploadCoinDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_ONCE_UPLOAD_COIN, if (next) 1 else -1)
                        },
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    TaskGroupLabel("每日任务（UTC+8 12:00 重置）")
                    Spacer(modifier = Modifier.height(8.dp))
                    TaskToggleRow(
                        title = "每日登入",
                        rewardLabel = "+5 J Coins",
                        hint = "签到自动联动 · 与经验「每日登入」同步校正",
                        checked = progress.dailyLoginDone,
                        onToggle = { next ->
                            adjustManual(TASK_ID_DAILY_LOGIN, if (next) 1 else -1)
                        },
                    )
                    TaskDivider()
                    TaskManualCounterRow(
                        title = "每日廣告點擊",
                        rewardLabel = "1 J Coin / 次",
                        hint = "网页手动打卡",
                        current = progress.dailyAdCountCoin,
                        target = TASK_DAILY_AD_COIN_TARGET,
                        onIncrement = { adjustManual(TASK_ID_DAILY_AD_COIN, 1) },
                        onDecrement = { adjustManual(TASK_ID_DAILY_AD_COIN, -1) },
                    )
                    TaskDivider()
                    TaskProgressRow(
                        title = "每日發表評論",
                        rewardLabel = "2 J Coins / 次",
                        hint = "自动联动 · 本端为保号锁定 24h 滚动合计 1 次",
                        current = progress.dailyCommentCountCoin,
                        target = TASK_DAILY_COMMENT_COIN_TARGET,
                    )
                    TaskDivider()
                    TaskProgressRow(
                        title = "每日回覆評論",
                        rewardLabel = "1 J Coin / 次",
                        hint = "自动联动 · 本端为保号锁定 24h 滚动合计 1 次",
                        current = progress.dailyReplyCountCoin,
                        target = TASK_DAILY_REPLY_COIN_TARGET,
                    )
                }
            }
        }

        item(key = "task-official-links") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallTitle(text = "官网核对（外部浏览器）")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp),
                ) {
                    Text(
                        text = "本端无官方任务/经验/金币流水查询接口，可打开官网核对实际到账与网页专属任务。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(
                        text = "打开主站（18comic.vip）",
                        onClick = { openExternalUrlSafely(context, officialPrimaryUrl, clipLabel = "JMComicX 官网链接") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextButton(
                            text = "备选 18comic.org",
                            onClick = { openExternalUrlSafely(context, officialAltUrl, clipLabel = "JMComicX 官网链接") },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = "备选 jmcomicgo.org",
                            onClick = { openExternalUrlSafely(context, officialBackupUrl, clipLabel = "JMComicX 官网链接") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskProfileSnapshotCard(
    profile: AccountProfile,
    resetCountdown: String,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = profile.username.ifBlank { "当前账号" },
                    style = MiuixTheme.textStyles.title3,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "资料快照（登录/刷新时更新，非实时流水）",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = "重置 $resetCountdown",
                    style = MiuixTheme.textStyles.footnote2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TaskSnapshotStat("等级", profile.level?.let { "Lv.$it" } ?: "-")
            TaskSnapshotStat(
                "经验",
                if (profile.currentLevelExp != null && profile.nextLevelExp != null) {
                    "${profile.currentLevelExp}/${profile.nextLevelExp}"
                } else {
                    profile.currentLevelExp?.toString() ?: "-"
                },
            )
            TaskSnapshotStat("J Coins", profile.coin?.toString() ?: "-")
        }
        if (profile.currentLevelExp != null || profile.nextLevelExp != null || profile.expPercent != null) {
            val expProgress = accountProgress(profile.currentLevelExp, profile.nextLevelExp, profile.expPercent)
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = expProgress,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "每日重置时间：UTC+8 12:00:00（与设备本地时区无关）",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun TaskSnapshotStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun TaskSafeguardWarningCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MiuixTheme.colorScheme.error.copy(alpha = 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = MiuixIcons.Info,
                contentDescription = "保号警示",
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
                tint = MiuixTheme.colorScheme.error,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "评论保号警示",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.error,
                )
                Text(
                    text = TASK_CENTER_COMMENT_WARNING,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun TaskGroupLabel(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.primary,
    )
}

@Composable
private fun TaskDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .height(0.5.dp)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun TaskToggleRow(
    title: String,
    rewardLabel: String,
    hint: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(
            state = ToggleableState(checked),
            onClick = { onToggle(!checked) },
            enabled = true,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (checked) "1/1" else "0/1",
                    style = MiuixTheme.textStyles.footnote2,
                    fontWeight = FontWeight.SemiBold,
                    color = if (checked) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = "$rewardLabel · $hint",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun TaskProgressRow(
    title: String,
    rewardLabel: String,
    hint: String,
    current: Int,
    target: Int,
) {
    val done = current >= target
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = "$rewardLabel · $hint",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (done) {
                MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
            } else {
                MiuixTheme.colorScheme.surfaceContainerHigh
            },
        ) {
            Text(
                text = "$current/$target",
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun TaskManualCounterRow(
    title: String,
    rewardLabel: String,
    hint: String,
    current: Int,
    target: Int,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
) {
    val done = current >= target
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = "$rewardLabel · $hint",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = "$current/$target",
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onDecrement,
                enabled = current > 0,
                shape = RoundedCornerShape(8.dp),
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = "撤销",
                    style = MiuixTheme.textStyles.footnote1,
                    color = if (current > 0) {
                        MiuixTheme.colorScheme.onSurface
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
                    },
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                onClick = onIncrement,
                enabled = current < target,
                shape = RoundedCornerShape(8.dp),
                color = if (current < target) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.surfaceContainerHigh
                },
            ) {
                Text(
                    text = if (done) "已满" else "+1",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.SemiBold,
                    color = if (current < target) {
                        MiuixTheme.colorScheme.onPrimary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}
