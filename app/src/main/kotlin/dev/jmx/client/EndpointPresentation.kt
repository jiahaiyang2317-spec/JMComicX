package dev.jmx.client

internal enum class EndpointProbeStatus { Pending, Normal, Slow, Failed }
internal enum class EndpointSignalTone { Neutral, Good, Caution, Poor }

internal data class EndpointProbePresentation(
    val status: EndpointProbeStatus,
    val statusLabel: String,
    val latencyLabel: String,
    val signalBars: Int = 0,
    val signalTone: EndpointSignalTone = EndpointSignalTone.Neutral,
) {
    // A visual latency grade, not radio strength or measured transfer throughput.
    val signalDescription: String? get() = if (signalBars > 0) "探测延迟等级 $signalBars/4" else null
}

internal fun EndpointProbeUi.presentation(): EndpointProbePresentation = when {
    success == null -> EndpointProbePresentation(EndpointProbeStatus.Pending, "探测中", "—")
    !success -> EndpointProbePresentation(EndpointProbeStatus.Failed, "探测失败", "—", signalTone = EndpointSignalTone.Poor)
    latencyMillis == null || latencyMillis < 0L -> EndpointProbePresentation(EndpointProbeStatus.Normal, "已连通", "耗时未知")
    latencyMillis <= 300L -> EndpointProbePresentation(EndpointProbeStatus.Normal, "正常", "$latencyMillis ms", 4, EndpointSignalTone.Good)
    latencyMillis <= 800L -> EndpointProbePresentation(EndpointProbeStatus.Normal, "正常", "$latencyMillis ms", 3, EndpointSignalTone.Good)
    latencyMillis <= 1_500L -> EndpointProbePresentation(EndpointProbeStatus.Slow, "较慢", "$latencyMillis ms", 2, EndpointSignalTone.Caution)
    else -> EndpointProbePresentation(EndpointProbeStatus.Slow, "较慢", "$latencyMillis ms", 1, EndpointSignalTone.Poor)
}

internal fun String.endpointDisplayName(): String = removePrefix("https://")
    .removePrefix("http://")
    .trimEnd('/')

internal fun EndpointSettingsState.entrySummary(): String =
    "API " + (if (automatic) "自动选择" else "手动选择") +
        " · 图片 " + (if (selectedImageUrl == null) "跟随服务" else "手动选择")

internal fun EndpointSettingsState.automaticApiSummary(): String =
    if (automatic && activeApiUrl != null) "当前使用\n" + activeApiUrl.endpointDisplayName()
    else "根据线路健康状态自动切换"

internal fun EndpointSettingsState.isApiSelected(url: String): Boolean =
    !automatic && selectedApiUrl == url

internal fun EndpointSettingsState.isImageSelected(url: String): Boolean = selectedImageUrl == url

internal fun EndpointSettingsState.withSelectionSnapshot(snapshot: EndpointSettingsState): EndpointSettingsState =
    snapshot.copy(apiEndpoints = apiEndpoints, imageEndpoints = imageEndpoints)

internal fun EndpointSettingsState.withApiProbe(probe: EndpointProbeUi, activeUrl: String?): EndpointSettingsState =
    copy(
        activeApiUrl = activeUrl,
        apiEndpoints = apiEndpoints.map { if (it.url == probe.url) probe else it },
    )

internal fun EndpointSettingsState.withImageProbe(probe: EndpointProbeUi): EndpointSettingsState =
    copy(imageEndpoints = imageEndpoints.map { if (it.url == probe.url) probe else it })

internal data class BestEndpointSelection(
    val apiUrl: String?,
    val imageUrl: String?,
)

internal fun List<EndpointProbeUi>.fastestValidEndpointUrl(): String? =
    asSequence()
        .filter { it.success == true && it.latencyMillis != null && it.latencyMillis > 0L }
        .minByOrNull { it.latencyMillis!! }
        ?.url

internal fun EndpointSettingsState.selectBestEndpoints(): BestEndpointSelection =
    BestEndpointSelection(
        apiUrl = apiEndpoints.fastestValidEndpointUrl(),
        imageUrl = imageEndpoints.fastestValidEndpointUrl(),
    )

internal class EndpointProbeBatchCoordinator {
    private var currentBatchId: Long = 0L

    fun beginBatch(): Long = ++currentBatchId

    fun invalidate() {
        currentBatchId++
    }

    fun isActive(batchId: Long): Boolean = batchId == currentBatchId
}

internal data class EndpointAutoSelectPlan(
    val switchApiTo: String?,
    val switchImageTo: String?,
    val message: String,
)

internal fun EndpointSettingsState.planAutoSelect(best: BestEndpointSelection): EndpointAutoSelectPlan {
    val switchApiTo = best.apiUrl?.takeIf { !isApiSelected(it) }
    val switchImageTo = best.imageUrl?.takeIf { !isImageSelected(it) }
    val message = when {
        best.apiUrl == null && best.imageUrl == null -> "测速失败，保留当前节点"
        switchApiTo != null && switchImageTo != null -> "已自动切换至最优线路与图源"
        switchApiTo != null && best.imageUrl == null -> "已切换最优 API 线路，图片源测速失败已保留"
        switchImageTo != null && best.apiUrl == null -> "已切换最优图片源，API 线路测速失败已保留"
        switchApiTo != null -> "已自动切换至最优 API 线路"
        switchImageTo != null -> "已自动切换至最优图片源"
        else -> "当前已是延迟最低节点"
    }
    return EndpointAutoSelectPlan(
        switchApiTo = switchApiTo,
        switchImageTo = switchImageTo,
        message = message,
    )
}

