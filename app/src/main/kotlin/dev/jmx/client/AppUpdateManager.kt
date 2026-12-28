package dev.jmx.client

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import dev.jmx.client.core.network.defaultOkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class AppUpdateInfo(
    val versionName: String,
    val title: String,
    val body: String,
    val releaseUrl: String,
    val downloadUrls: List<String>,
)

internal sealed interface AppUpdatePhase {
    data object Available : AppUpdatePhase
    data object Resolving : AppUpdatePhase
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdatePhase
    data class ReadyToInstall(
        val apkFilePath: String,
        val needsInstallPermission: Boolean,
    ) : AppUpdatePhase
    data class Failed(
        val message: String,
        val fallbackUrl: String,
    ) : AppUpdatePhase
}

internal data class AppUpdateState(
    val checking: Boolean = false,
    val autoCheckEnabled: Boolean = true,
    val availableUpdate: AppUpdateInfo? = null,
    val phase: AppUpdatePhase = AppUpdatePhase.Available,
    val resultMessage: String? = null,
)

internal class AppUpdateManager(
    context: Context,
    private val gson: Gson = Gson(),
    private val client: OkHttpClient = defaultOkHttpClient().newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build(),
    private val downloadClient: OkHttpClient = defaultOkHttpClient().newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .retryOnConnectionFailure(true)
        .build(),
) {
    private val applicationContext = context.applicationContext
    private val preferences = applicationContext.getSharedPreferences(
        UPDATE_PREFERENCES,
        Context.MODE_PRIVATE,
    )
    private val activeDownloadCall = AtomicReference<Call?>(null)
    private var downloadJob: Job? = null

    val localVersionName: String = runCatching {
        applicationContext.packageManager
            .getPackageInfo(applicationContext.packageName, PackageManager.PackageInfoFlags.of(0))
            .versionName
    }.getOrNull().orEmpty().ifBlank { "0.0.0" }

    private val _state = MutableStateFlow(
        AppUpdateState(autoCheckEnabled = preferences.getBoolean(AUTO_CHECK_KEY, true)),
    )
    val state = _state.asStateFlow()

    fun setAutoCheckEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(AUTO_CHECK_KEY, enabled) }
        _state.value = _state.value.copy(autoCheckEnabled = enabled)
    }

    suspend fun checkForUpdates(manual: Boolean, fromStartup: Boolean = false) {
        if (_state.value.checking || (fromStartup && !_state.value.autoCheckEnabled)) return
        Log.i(UPDATE_LOG_TAG, "check started; startup=$fromStartup local=$localVersionName")
        _state.value = _state.value.copy(checking = true, resultMessage = null)

        val latest = runCatching { fetchLatestRelease() }.getOrNull()
        Log.i(UPDATE_LOG_TAG, "check finished; remote=${latest?.versionName ?: "none"}")
        val skippedVersion = preferences.getString(SKIPPED_VERSION_KEY, null)
        _state.value = when {
            latest == null -> _state.value.copy(
                checking = false,
                resultMessage = if (manual) "检查更新失败，请检查网络后重试。" else null,
            )
            isVersionNewer(latest.versionName, localVersionName) -> {
                if (fromStartup && shouldSkipVersion(latest.versionName, skippedVersion)) {
                    Log.i(UPDATE_LOG_TAG, "skipping dismissed version=${latest.versionName}")
                    _state.value.copy(checking = false)
                } else {
                    _state.value.copy(
                        checking = false,
                        availableUpdate = latest,
                        phase = AppUpdatePhase.Available,
                    )
                }
            }
            else -> _state.value.copy(
                checking = false,
                availableUpdate = null,
                phase = AppUpdatePhase.Available,
                resultMessage = if (manual) "当前已是最新版本。" else null,
            )
        }
    }

    fun dismissUpdate() {
        cancelActiveDownload()
        _state.value = _state.value.copy(
            availableUpdate = null,
            phase = AppUpdatePhase.Available,
        )
    }

    fun skipUpdate(versionName: String) {
        val normalized = versionName.normalizeVersion()
        if (normalized.isNotBlank()) {
            preferences.edit { putString(SKIPPED_VERSION_KEY, normalized) }
        }
        dismissUpdate()
    }

    fun dismissResultMessage() {
        _state.value = _state.value.copy(resultMessage = null)
    }

    fun reportDownloadLaunchFailure() {
        _state.value = _state.value.copy(
            resultMessage = "无法打开下载链接，请稍后重试或前往项目发布页下载。",
        )
    }

    fun startDownload(scope: CoroutineScope, info: AppUpdateInfo) {
        val currentPhase = _state.value.phase
        if (currentPhase is AppUpdatePhase.Resolving || currentPhase is AppUpdatePhase.Downloading) return
        if (info.downloadUrls.isEmpty()) {
            _state.value = _state.value.copy(
                phase = AppUpdatePhase.Failed(
                    message = "该版本未提供 APK 下载附件，请改用浏览器前往发布页下载。",
                    fallbackUrl = info.releaseUrl,
                ),
            )
            return
        }
        cancelActiveDownload()
        downloadJob = scope.launch {
            try {
                downloadAndVerify(info)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.w(UPDATE_LOG_TAG, "in-app download failed", error)
                _state.value = _state.value.copy(
                    phase = AppUpdatePhase.Failed(
                        message = error.message?.takeIf(String::isNotBlank)
                            ?: "下载安装包失败，请重试或改用浏览器下载。",
                        fallbackUrl = info.downloadUrls.firstOrNull() ?: info.releaseUrl,
                    ),
                )
            } finally {
                activeDownloadCall.set(null)
            }
        }
    }

    fun cancelDownload() {
        cancelActiveDownload()
        cleanPartialFiles()
        if (_state.value.availableUpdate != null) {
            _state.value = _state.value.copy(phase = AppUpdatePhase.Available)
        }
    }

    fun refreshInstallPermissionState() {
        val current = _state.value.phase as? AppUpdatePhase.ReadyToInstall ?: return
        val file = File(current.apkFilePath)
        if (!file.isFile || file.length() <= 0L) {
            _state.value = _state.value.copy(phase = AppUpdatePhase.Available)
            return
        }
        val needsPermission = !applicationContext.packageManager.canRequestPackageInstalls()
        if (needsPermission != current.needsInstallPermission) {
            _state.value = _state.value.copy(
                phase = current.copy(needsInstallPermission = needsPermission),
            )
        }
    }

    fun launchInstallOrSettings(context: Context, apkFilePath: String): Boolean {
        val apkFile = File(apkFilePath)
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            val fallback = _state.value.availableUpdate?.let {
                it.downloadUrls.firstOrNull() ?: it.releaseUrl
            }.orEmpty()
            _state.value = _state.value.copy(
                phase = AppUpdatePhase.Failed(
                    message = "安装包文件已失效，请重新下载。",
                    fallbackUrl = fallback,
                ),
            )
            return false
        }
        if (!applicationContext.packageManager.canRequestPackageInstalls()) {
            _state.value = _state.value.copy(
                phase = AppUpdatePhase.ReadyToInstall(apkFilePath, needsInstallPermission = true),
            )
            return runCatching {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", applicationContext.packageName, null),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(settingsIntent)
            }.onFailure { error ->
                Log.w(UPDATE_LOG_TAG, "failed to open unknown app sources settings", error)
                _state.value = _state.value.copy(
                    resultMessage = "无法打开系统授权页面，请在系统设置中手动允许本应用安装未知应用。",
                )
            }.isSuccess
        }
        return runCatching {
            val contentUri = FileProvider.getUriForFile(
                applicationContext,
                "${applicationContext.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
        }.onFailure { error ->
            Log.w(UPDATE_LOG_TAG, "failed to launch apk installer", error)
            val fallback = _state.value.availableUpdate?.let {
                it.downloadUrls.firstOrNull() ?: it.releaseUrl
            }.orEmpty()
            _state.value = _state.value.copy(
                phase = AppUpdatePhase.Failed(
                    message = "无法调起系统安装器，请重试或改用浏览器下载安装。",
                    fallbackUrl = fallback,
                ),
            )
        }.isSuccess
    }

    suspend fun resolveDownloadUrl(info: AppUpdateInfo): String {
        if (info.downloadUrls.isEmpty()) return info.releaseUrl
        return fastestReachableUrl(info.downloadUrls) ?: info.downloadUrls.first()
    }

    private suspend fun downloadAndVerify(info: AppUpdateInfo) {
        _state.value = _state.value.copy(phase = AppUpdatePhase.Resolving)
        val fastest = fastestReachableUrl(info.downloadUrls)
        val orderedCandidates = buildList {
            if (fastest != null) add(fastest)
            info.downloadUrls.forEach { if (it != fastest) add(it) }
        }

        val updatesDir = File(applicationContext.cacheDir, UPDATE_CACHE_DIR)
        withContext(Dispatchers.IO) {
            updatesDir.deleteRecursively()
            updatesDir.mkdirs()
        }
        val safeVersion = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val targetFile = File(updatesDir, "JMComicX-v$safeVersion.apk")
        val partFile = File(updatesDir, "JMComicX-v$safeVersion.apk.part")

        var lastNetworkError: String? = null
        var lastParseError: String? = null
        var lastMismatchError: String? = null
        var succeeded = false
        for (url in orderedCandidates) {
            currentCoroutineContext().ensureActive()
            try {
                streamApkToFile(url, partFile)
                val validationError = validateDownloadedApk(partFile)
                if (validationError != null) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { partFile.delete() }
                    when (validationError) {
                        is ApkValidationError.Network -> lastNetworkError = validationError.message
                        is ApkValidationError.InvalidApk -> lastParseError = validationError.message
                        is ApkValidationError.SignatureOrPackageMismatch -> lastMismatchError = validationError.message
                    }
                    Log.w(UPDATE_LOG_TAG, "candidate validation failed: $url -> $validationError")
                    continue
                }
                val moved = withContext(Dispatchers.IO) {
                    if (targetFile.exists()) targetFile.delete()
                    partFile.renameTo(targetFile) && targetFile.isFile && targetFile.length() > 0L
                }
                if (!moved) {
                    lastParseError = "安装包写入失败，请检查剩余存储空间"
                    continue
                }
                succeeded = true
                break
            } catch (cancelled: CancellationException) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { partFile.delete() }
                throw cancelled
            } catch (error: ApkValidationException) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { partFile.delete() }
                currentCoroutineContext().ensureActive()
                lastParseError = error.message
                Log.w(UPDATE_LOG_TAG, "candidate returned non-APK response: $url", error)
            } catch (error: Throwable) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { partFile.delete() }
                currentCoroutineContext().ensureActive()
                Log.w(UPDATE_LOG_TAG, "download attempt failed: $url", error)
                lastNetworkError = error.message ?: error.javaClass.simpleName
            }
        }

        if (!succeeded) {
            throw IOException(
                classifyUpdateDownloadFailure(
                    lastNetworkError = lastNetworkError,
                    lastParseError = lastParseError,
                    lastMismatchError = lastMismatchError,
                ),
            )
        }

        val needsPermission = !applicationContext.packageManager.canRequestPackageInstalls()
        _state.value = _state.value.copy(
            phase = AppUpdatePhase.ReadyToInstall(
                apkFilePath = targetFile.absolutePath,
                needsInstallPermission = needsPermission,
            ),
        )
    }

    private suspend fun validateDownloadedApk(file: File): ApkValidationError? = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() <= 4L) {
            return@withContext ApkValidationError.InvalidApk("文件为空或过小")
        }
        val header = ByteArray(4)
        val readCount = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0)
        if (!hasZipApkMagicHeader(header, readCount)) {
            return@withContext ApkValidationError.InvalidApk("文件头不是有效的 ZIP/APK 格式（PK）")
        }
        val pm = applicationContext.packageManager
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val archiveInfo = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: return@withContext ApkValidationError.InvalidApk("系统无法解析该 APK 文件")
        val installedInfo = runCatching {
            pm.getPackageInfo(applicationContext.packageName, flags)
        }.getOrNull()
        val installedSigners = installedInfo?.signingInfo?.let { info ->
            val certs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            certs.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
        }.orEmpty()
        val archiveSigners = archiveInfo.signingInfo?.let { info ->
            val certs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            certs.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
        }.orEmpty()
        verifyApkPackageAndSigners(
            expectedPackageName = applicationContext.packageName,
            archivePackageName = archiveInfo.packageName,
            installedSignersSha256 = installedSigners,
            archiveSignersSha256 = archiveSigners,
        )
    }

    private class ApkValidationException(message: String) : IOException(message)

    private suspend fun streamApkToFile(url: String, destination: File) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
            .build()
        val call = downloadClient.newCall(request)
        activeDownloadCall.set(call)
        try {
            val response = call.execute()
            response.use { res ->
                if (!res.isSuccessful) {
                    throw IOException("HTTP ${res.code}")
                }
                val contentType = res.header("Content-Type")
                if (isLikelyNonApkContentType(contentType)) {
                    throw ApkValidationException("响应类型为非安装包 ($contentType)")
                }
                val body = res.body
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L
                var lastReportAtMillis = 0L
                val firstChunk = ByteArray(4)
                var headerBytesRead = 0
                _state.value = _state.value.copy(
                    phase = AppUpdatePhase.Downloading(downloadedBytes = 0L, totalBytes = totalBytes),
                )
                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (headerBytesRead < 4) {
                                val take = minOf(read, 4 - headerBytesRead)
                                System.arraycopy(buffer, 0, firstChunk, headerBytesRead, take)
                                headerBytesRead += take
                                if (headerBytesRead == 4 && !hasZipApkMagicHeader(firstChunk, 4)) {
                                    throw ApkValidationException("下载流头部不是有效 APK（PK）")
                                }
                            }
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportAtMillis >= PROGRESS_UPDATE_INTERVAL_MILLIS) {
                                lastReportAtMillis = now
                                _state.value = _state.value.copy(
                                    phase = AppUpdatePhase.Downloading(
                                        downloadedBytes = downloadedBytes,
                                        totalBytes = totalBytes,
                                    ),
                                )
                            }
                        }
                        output.flush()
                    }
                }
                if (downloadedBytes <= 0L) {
                    throw ApkValidationException("下载内容为空")
                }
                if (totalBytes > 0L && downloadedBytes != totalBytes) {
                    throw IOException("下载不完整 ($downloadedBytes/$totalBytes)")
                }
                if (headerBytesRead < 4 || !hasZipApkMagicHeader(firstChunk, headerBytesRead)) {
                    throw ApkValidationException("下载文件头不是有效 APK（PK）")
                }
                _state.value = _state.value.copy(
                    phase = AppUpdatePhase.Downloading(
                        downloadedBytes = downloadedBytes,
                        totalBytes = if (totalBytes > 0L) totalBytes else downloadedBytes,
                    ),
                )
            }
        } finally {
            activeDownloadCall.compareAndSet(call, null)
        }
    }

    private fun cancelActiveDownload() {
        activeDownloadCall.getAndSet(null)?.cancel()
        downloadJob?.cancel()
        downloadJob = null
    }

    private fun cleanPartialFiles() {
        runCatching {
            val dir = File(applicationContext.cacheDir, UPDATE_CACHE_DIR)
            if (dir.isDirectory) {
                dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
            }
        }
    }

    private suspend fun fetchLatestRelease(): AppUpdateInfo? {
        val apiResult = firstSuccessful(RELEASE_API_ENDPOINTS) { fetchApiRelease(it) }
        return apiResult ?: fetchGitHubHtmlFallback()
    }

    private suspend fun fetchApiRelease(endpoint: String): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val response = client.newCall(
            Request.Builder()
                .url(endpoint)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", userAgent())
                .build(),
        ).execute()
        response.use {
            if (!it.isSuccessful) {
                Log.w(UPDATE_LOG_TAG, "release endpoint failed: ${it.code} $endpoint")
                return@withContext null
            }
            val release = runCatching {
                gson.fromJson(it.body.string(), GitHubRelease::class.java)
            }.onFailure { error ->
                Log.w(UPDATE_LOG_TAG, "release payload parse failed: $endpoint", error)
            }.getOrNull() ?: return@withContext null
            if (release.draft == true || release.prerelease == true) return@withContext null
            val version = release.tagName.normalizeVersion().takeIf(String::isNotBlank)
                ?: return@withContext null
            val asset = release.assets.orEmpty()
                .filter { item -> item.name.orEmpty().endsWith(".apk", ignoreCase = true) }
                .maxByOrNull { item -> item.size ?: 0L }
            AppUpdateInfo(
                versionName = version,
                title = release.name?.takeIf(String::isNotBlank) ?: "JMComicX v$version",
                body = release.body.orEmpty().trim().ifBlank { DEFAULT_UPDATE_BODY },
                releaseUrl = release.htmlUrl.orEmpty().ifBlank { releaseUrl(release.tagName.orEmpty()) },
                downloadUrls = asset?.browserDownloadUrl.downloadCandidates(),
            )
        }
    }

    private suspend fun fetchGitHubHtmlFallback(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val latestResponse = client.newCall(
            Request.Builder().url(GITHUB_LATEST_RELEASE_URL).header("User-Agent", userAgent()).build(),
        ).execute()
        latestResponse.use { response ->
            if (!response.isSuccessful) {
                Log.w(UPDATE_LOG_TAG, "release HTML fallback failed: ${response.code}")
                return@withContext null
            }
            val tag = response.request.url.pathSegments.lastOrNull()?.takeIf(String::isNotBlank)
                ?: return@withContext null
            val version = tag.normalizeVersion().takeIf(String::isNotBlank) ?: return@withContext null
            val assetsResponse = client.newCall(
                Request.Builder()
                    .url("$GITHUB_REPOSITORY_URL/releases/expanded_assets/$tag")
                    .header("User-Agent", userAgent())
                    .build(),
            ).execute()
            val assetUrl = assetsResponse.use { assets ->
                if (!assets.isSuccessful) return@use null
                APK_LINK_PATTERN.find(assets.body.string())
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.replace("&amp;", "&")
                    ?.let { href -> if (href.startsWith("http")) href else "https://github.com$href" }
            }
            AppUpdateInfo(
                versionName = version,
                title = "JMComicX v$version",
                body = DEFAULT_UPDATE_BODY,
                releaseUrl = releaseUrl(tag),
                downloadUrls = assetUrl.downloadCandidates(),
            )
        }
    }

    private suspend fun fastestReachableUrl(urls: List<String>): String? {
        return firstSuccessful(urls) { url ->
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .head()
                    .header("User-Agent", userAgent())
                    .build()
                runCatching {
                    client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            url
                        } else {
                            null
                        }
                    }
                }.getOrNull()
            }
        }
    }

    private suspend fun <T> firstSuccessful(
        inputs: List<String>,
        request: suspend (String) -> T?,
    ): T? = supervisorScope {
        val pending = inputs.map { input -> async { runCatching { request(input) }.getOrNull() } }.toMutableList()
        while (pending.isNotEmpty()) {
            val (completed, result) = pending.awaitNext()
            pending.remove(completed)
            if (result != null) {
                pending.forEach { it.cancel() }
                return@supervisorScope result
            }
        }
        null
    }

    private suspend fun <T> List<Deferred<T?>>.awaitNext(): Pair<Deferred<T?>, T?> = select {
        forEach { deferred -> deferred.onAwait { result -> deferred to result } }
    }

    private fun userAgent(): String = "JMComicX/$localVersionName (Android)"

    private data class GitHubRelease(
        @SerializedName("tag_name") val tagName: String?,
        @SerializedName("name") val name: String?,
        @SerializedName("body") val body: String?,
        @SerializedName("html_url") val htmlUrl: String?,
        @SerializedName("draft") val draft: Boolean?,
        @SerializedName("prerelease") val prerelease: Boolean?,
        @SerializedName("assets") val assets: List<GitHubAsset>?,
    )

    private data class GitHubAsset(
        @SerializedName("name") val name: String?,
        @SerializedName("browser_download_url") val browserDownloadUrl: String?,
        @SerializedName("size") val size: Long?,
    )
}

internal fun isVersionNewer(remote: String, local: String): Boolean {
    val remoteParts = remote.normalizeVersionParts()
    val localParts = local.normalizeVersionParts()
    repeat(maxOf(remoteParts.size, localParts.size)) { index ->
        val remoteValue = remoteParts.getOrElse(index) { 0 }
        val localValue = localParts.getOrElse(index) { 0 }
        if (remoteValue != localValue) return remoteValue > localValue
    }
    return false
}

internal fun shouldSkipVersion(remoteVersion: String, skippedVersion: String?): Boolean {
    val remoteNormalized = remoteVersion.normalizeVersion()
    val skippedNormalized = skippedVersion.normalizeVersion()
    return remoteNormalized.isNotBlank() && remoteNormalized == skippedNormalized
}

internal fun formatUpdateBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun String?.downloadCandidates(): List<String> {
    val direct = this?.trim()?.takeIf(String::isNotEmpty) ?: return emptyList()
    return buildList {
        add(direct)
        DOWNLOAD_PROXY_PREFIXES.forEach { prefix -> add("$prefix$direct") }
    }.distinct()
}

private fun String?.normalizeVersion(): String = this.orEmpty()
    .trim()
    .removePrefix("v")
    .removePrefix("V")
    .substringBefore('-')
    .substringBefore('+')

private fun String.normalizeVersionParts(): List<Int> = normalizeVersion()
    .split('.')
    .map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }

private fun releaseUrl(tag: String): String = "$GITHUB_REPOSITORY_URL/releases/tag/$tag"

private const val UPDATE_PREFERENCES = "jmx-update-preferences"
private const val UPDATE_LOG_TAG = "JMComicX.Update"
private const val AUTO_CHECK_KEY = "auto_check_enabled"
private const val SKIPPED_VERSION_KEY = "skipped_version_name"
private const val UPDATE_CACHE_DIR = "updates"
private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
private const val DOWNLOAD_BUFFER_BYTES = 16 * 1024
private const val PROGRESS_UPDATE_INTERVAL_MILLIS = 120L
private const val GITHUB_REPOSITORY_URL = "https://github.com/jiahaiyang2317-spec/JMComicX"
private const val GITHUB_LATEST_RELEASE_URL = "$GITHUB_REPOSITORY_URL/releases/latest"
private const val DEFAULT_UPDATE_BODY = "GitHub 已发布新版本，建议更新以获得最新功能和稳定性修复。"
private val APK_LINK_PATTERN = Regex("""href=[\"']([^\"']+/releases/download/[^\"']+\.apk(?:\?[^\"']*)?)[\"']""", RegexOption.IGNORE_CASE)
private val RELEASE_API_ENDPOINTS = listOf(
    "https://api.github.com/repos/jiahaiyang2317-spec/JMComicX/releases/latest",
    "https://gh.llkk.cc/https://api.github.com/repos/jiahaiyang2317-spec/JMComicX/releases/latest",
    "https://ghproxy.net/https://api.github.com/repos/jiahaiyang2317-spec/JMComicX/releases/latest",
)
private val DOWNLOAD_PROXY_PREFIXES = listOf(
    "https://gh.llkk.cc/",
    "https://ghproxy.net/",
)
