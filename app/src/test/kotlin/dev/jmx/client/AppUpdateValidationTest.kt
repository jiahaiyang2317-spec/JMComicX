package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateValidationTest {

    @Test
    fun hasZipApkMagicHeader_acceptsPkSignaturesAndRejectsHtmlOrShortBuffers() {
        assertTrue(hasZipApkMagicHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertTrue(hasZipApkMagicHeader(byteArrayOf(0x50, 0x4B, 0x05, 0x06)))
        assertFalse(hasZipApkMagicHeader("<html>".toByteArray()))
        assertFalse(hasZipApkMagicHeader(byteArrayOf(0x50, 0x4B, 0x03)))
        assertFalse(hasZipApkMagicHeader(byteArrayOf()))
    }

    @Test
    fun isLikelyNonApkContentType_flagsHtmlJsonAndAllowsOctetStreamOrApk() {
        assertTrue(isLikelyNonApkContentType("text/html; charset=utf-8"))
        assertTrue(isLikelyNonApkContentType("application/json"))
        assertFalse(isLikelyNonApkContentType("application/vnd.android.package-archive"))
        assertFalse(isLikelyNonApkContentType("application/octet-stream"))
        assertFalse(isLikelyNonApkContentType(null))
    }

    @Test
    fun verifyApkPackageAndSigners_checksPackageAndDynamicSignatureIntersection() {
        val installed = setOf("abc123", "def456")
        assertNull(
            verifyApkPackageAndSigners(
                expectedPackageName = "dev.jmx.client",
                archivePackageName = "dev.jmx.client",
                installedSignersSha256 = installed,
                archiveSignersSha256 = setOf("DEF456"),
            ),
        )
        assertNotNull(
            verifyApkPackageAndSigners(
                expectedPackageName = "dev.jmx.client",
                archivePackageName = "com.other.app",
                installedSignersSha256 = installed,
                archiveSignersSha256 = installed,
            ),
        )
        assertNotNull(
            verifyApkPackageAndSigners(
                expectedPackageName = "dev.jmx.client",
                archivePackageName = "dev.jmx.client",
                installedSignersSha256 = installed,
                archiveSignersSha256 = setOf("999999"),
            ),
        )
        assertNotNull(
            verifyApkPackageAndSigners(
                expectedPackageName = "dev.jmx.client",
                archivePackageName = "dev.jmx.client",
                installedSignersSha256 = installed,
                archiveSignersSha256 = emptySet(),
            ),
        )
    }

    @Test
    fun classifyUpdateDownloadFailure_distinguishesCategoriesClearly() {
        assertTrue(
            classifyUpdateDownloadFailure("timeout", "bad pk", "签名不匹配").contains("签名不匹配"),
        )
        assertTrue(
            classifyUpdateDownloadFailure("timeout", "文件头不是有效的 ZIP/APK", null).contains("APK 解析失败"),
        )
        assertTrue(
            classifyUpdateDownloadFailure("HTTP 502", null, null).contains("网络下载异常"),
        )
        assertEquals(64, sha256Hex("jmx".toByteArray()).length)
    }
}
