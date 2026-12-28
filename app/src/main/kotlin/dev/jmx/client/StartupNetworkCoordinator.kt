package dev.jmx.client

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val AUTO_SPEED_TEST_COOLDOWN_MS = 30L * 60L * 1000L
internal const val SLOW_API_LATENCY_MS = 2_500L
internal const val API_SWITCH_MIN_DELTA_MS = 100L
internal const val API_SWITCH_MIN_RATIO = 0.25

/**
 * Thread-safe local date formatter (yyyy-MM-dd) without static SimpleDateFormat
 * or java.time.LocalDate.now() (which requires API 26+ or core library desugaring).
 */
internal fun formatLocalDateKey(nowMillis: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillis))

internal fun shouldRunAutoSpeedTest(
    enabled: Boolean,
    lastRunAtMillis: Long,
    nowMillis: Long,
    forceRunForAppOpen: Boolean = false,
): Boolean {
    if (!enabled) return false
    if (forceRunForAppOpen) return true
    if (lastRunAtMillis <= 0L) return true
    if (nowMillis < lastRunAtMillis) return true
    return (nowMillis - lastRunAtMillis) >= AUTO_SPEED_TEST_COOLDOWN_MS
}

internal sealed interface StartupApiDecision {
    data object AllFailed : StartupApiDecision
    data class KeepCurrentOptimal(val url: String?, val latencyMillis: Long?) : StartupApiDecision
    data class SwitchTo(val url: String, val latencyMillis: Long) : StartupApiDecision
}

/**
 * Decides whether to switch the active API endpoint after startup probes:
 * - If all probes fail -> [StartupApiDecision.AllFailed] (keep current host, skip auto check-in).
 * - If current endpoint failed/timed out OR latency >= 2500ms -> switch to any faster healthy endpoint.
 * - If current endpoint is healthy (< 2500ms) -> switch only if fastest is >= 100ms faster AND >= 25% faster.
 */
internal fun decideStartupApiSwitch(
    currentUrl: String?,
    probes: List<EndpointProbeUi>,
): StartupApiDecision {
    val successful = probes.filter { it.success == true && (it.latencyMillis ?: -1L) >= 0L }
    if (successful.isEmpty()) return StartupApiDecision.AllFailed
    val fastest = successful.minByOrNull { it.latencyMillis ?: Long.MAX_VALUE }
        ?: return StartupApiDecision.AllFailed
    val fastestLatency = fastest.latencyMillis ?: Long.MAX_VALUE
    val normalizedCurrent = currentUrl?.trimEnd('/')
    val currentProbe = if (normalizedCurrent != null) {
        probes.firstOrNull { it.url.trimEnd('/').equals(normalizedCurrent, ignoreCase = true) }
    } else {
        null
    }
    if (currentProbe == null || currentProbe.success != true) {
        return if (normalizedCurrent != null && fastest.url.trimEnd('/').equals(normalizedCurrent, ignoreCase = true)) {
            StartupApiDecision.KeepCurrentOptimal(normalizedCurrent, fastestLatency)
        } else {
            StartupApiDecision.SwitchTo(fastest.url.trimEnd('/'), fastestLatency)
        }
    }
    val currentLatency = currentProbe.latencyMillis ?: Long.MAX_VALUE
    if (fastest.url.trimEnd('/').equals(normalizedCurrent, ignoreCase = true)) {
        return StartupApiDecision.KeepCurrentOptimal(normalizedCurrent, currentLatency)
    }
    if (currentLatency >= SLOW_API_LATENCY_MS && fastestLatency < currentLatency) {
        return StartupApiDecision.SwitchTo(fastest.url.trimEnd('/'), fastestLatency)
    }
    val deltaMs = currentLatency - fastestLatency
    val ratio = if (currentLatency > 0L) deltaMs.toDouble() / currentLatency.toDouble() else 0.0
    return if (deltaMs >= API_SWITCH_MIN_DELTA_MS && ratio >= API_SWITCH_MIN_RATIO) {
        StartupApiDecision.SwitchTo(fastest.url.trimEnd('/'), fastestLatency)
    } else {
        StartupApiDecision.KeepCurrentOptimal(normalizedCurrent, currentLatency)
    }
}

internal fun formatStartupApiNotice(apiDecision: StartupApiDecision?): String? =
    when (apiDecision) {
        StartupApiDecision.AllFailed -> "API 线路测速失败，已保留当前线路"
        is StartupApiDecision.SwitchTo -> "已切换最优线路 (${apiDecision.latencyMillis}ms)"
        is StartupApiDecision.KeepCurrentOptimal -> {
            val ms = apiDecision.latencyMillis
            if (ms != null) "当前线路最优 (${ms}ms)" else null
        }
        null -> null
    }

internal fun formatAutoCheckInSuccessNotice(checkInResult: AutoCheckInResult?): String? =
    if (checkInResult == AutoCheckInResult.COMPLETED) "今日自动签到成功" else null

internal fun formatStartupSummaryNotice(
    apiDecision: StartupApiDecision?,
    checkInResult: AutoCheckInResult?,
): String? {
    val apiPart = formatStartupApiNotice(apiDecision)
    val checkInPart = when (checkInResult) {
        AutoCheckInResult.COMPLETED -> "今日自动签到成功"
        AutoCheckInResult.ALREADY_SIGNED -> "今日已签到"
        AutoCheckInResult.NO_ACTIVE_EVENT, AutoCheckInResult.FAILED, null -> null
    }
    return when {
        apiPart != null && checkInPart != null -> "$apiPart · $checkInPart"
        apiPart != null -> apiPart
        checkInPart != null -> checkInPart
        else -> null
    }
}
