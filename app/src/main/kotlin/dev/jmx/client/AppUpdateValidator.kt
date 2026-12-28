package dev.jmx.client

import java.security.MessageDigest

internal sealed interface ApkValidationError {
    data class Network(val message: String) : ApkValidationError
    data class InvalidApk(val message: String) : ApkValidationError
    data class SignatureOrPackageMismatch(val message: String) : ApkValidationError
}

internal fun hasZipApkMagicHeader(headerBytes: ByteArray, length: Int = headerBytes.size): Boolean {
    if (length < 4) return false
    // Standard ZIP/APK local file header signature: PK\x03\x04 (or PK\x05\x06 empty / PK\x07\x08 spanned)
    return headerBytes[0] == 0x50.toByte() &&
        headerBytes[1] == 0x4B.toByte() &&
        (
            (headerBytes[2] == 0x03.toByte() && headerBytes[3] == 0x04.toByte()) ||
                (headerBytes[2] == 0x05.toByte() && headerBytes[3] == 0x06.toByte()) ||
                (headerBytes[2] == 0x07.toByte() && headerBytes[3] == 0x08.toByte())
            )
}

internal fun isLikelyNonApkContentType(contentType: String?): Boolean {
    val normalized = contentType?.trim()?.lowercase().orEmpty()
    if (normalized.isEmpty()) return false
    return normalized.startsWith("text/") ||
        normalized.contains("html") ||
        normalized.contains("json") ||
        normalized.contains("xml")
}

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val chars = CharArray(digest.size * 2)
    val hex = "0123456789abcdef"
    for (i in digest.indices) {
        val v = digest[i].toInt() and 0xFF
        chars[i * 2] = hex[v ushr 4]
        chars[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(chars)
}

/**
 * Verifies that an archive's package name matches [expectedPackageName] and that its signing
 * certificate SHA-256 set intersects with the currently installed app's certificate SHA-256 set.
 * If [installedSignersSha256] is empty (e.g. test/unavailable), signature check is skipped gracefully.
 */
internal fun verifyApkPackageAndSigners(
    expectedPackageName: String,
    archivePackageName: String?,
    installedSignersSha256: Set<String>,
    archiveSignersSha256: Set<String>,
): ApkValidationError.SignatureOrPackageMismatch? {
    if (archivePackageName.isNullOrBlank() || archivePackageName != expectedPackageName) {
        return ApkValidationError.SignatureOrPackageMismatch(
            "签名/包名不匹配：安装包包名为 ${archivePackageName ?: "未知"}，期望 $expectedPackageName。",
        )
    }
    if (installedSignersSha256.isNotEmpty()) {
        if (archiveSignersSha256.isEmpty()) {
            return ApkValidationError.SignatureOrPackageMismatch(
                "签名/包名不匹配：无法读取安装包签名证书。",
            )
        }
        val normalizedInstalled = installedSignersSha256.map { it.lowercase() }.toSet()
        val normalizedArchive = archiveSignersSha256.map { it.lowercase() }.toSet()
        if (normalizedInstalled.intersect(normalizedArchive).isEmpty()) {
            return ApkValidationError.SignatureOrPackageMismatch(
                "签名/包名不匹配：安装包签名与当前已安装版本不一致，无法覆盖安装。",
            )
        }
    }
    return null
}

internal fun classifyUpdateDownloadFailure(
    lastNetworkError: String?,
    lastParseError: String?,
    lastMismatchError: String?,
): String = when {
    lastMismatchError != null -> "$lastMismatchError 请前往 GitHub Release 页核对下载。"
    lastParseError != null -> "APK 解析失败（$lastParseError），可能是代理线路返回了无效文件，请重试或改用浏览器下载。"
    lastNetworkError != null -> "网络下载异常（$lastNetworkError），请检查网络后重试或改用浏览器下载。"
    else -> "所有下载线路均不可用，请稍后重试或改用浏览器下载。"
}
