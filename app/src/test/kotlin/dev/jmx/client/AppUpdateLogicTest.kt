package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {
    @Test
    fun comparesReleaseVersionsWithoutPrefixOrBuildSuffix() {
        assertTrue(isVersionNewer("v1.0.11", "0.13.0-dev"))
        assertTrue(isVersionNewer("2.0.0", "1.9.9"))
        assertFalse(isVersionNewer("v2.0.0", "2.0.0"))
        assertFalse(isVersionNewer("v1.0.11", "2.0.0"))
        assertFalse(isVersionNewer("v1.0.11", "1.0.11"))
        assertFalse(isVersionNewer("1.0.10", "1.0.11"))
        assertFalse(isVersionNewer("1.0.11-beta", "1.0.11"))
    }

    @Test
    fun comparesFourPartVersionsCorrectly() {
        assertTrue(isVersionNewer("2.9.6.1", "2.9.6"))
        assertTrue(isVersionNewer("v2.9.6.1", "2.9.6"))
        assertTrue(isVersionNewer("2.9.7", "2.9.6.1"))
        assertTrue(isVersionNewer("2.9.6.10", "2.9.6.2"))
        assertFalse(isVersionNewer("2.9.6.1", "2.9.6.1"))
        assertFalse(isVersionNewer("2.9.6", "2.9.6.1"))
        assertFalse(isVersionNewer("2.9.6.0", "2.9.6"))
        assertTrue(isVersionNewer("2.9.8", "2.9.7.0"))
    }

    @Test
    fun matchesSkippedVersionNormalized() {
        assertTrue(shouldSkipVersion("2.9.6.1", "2.9.6.1"))
        assertTrue(shouldSkipVersion("v2.9.6.1", "2.9.6.1"))
        assertFalse(shouldSkipVersion("2.9.6.2", "2.9.6.1"))
        assertFalse(shouldSkipVersion("2.9.6.1", null))
        assertFalse(shouldSkipVersion("2.9.6.1", ""))
    }

    @Test
    fun formatsDownloadSizesCleanly() {
        assertEquals("512 B", formatUpdateBytes(512))
        assertEquals("2.0 KB", formatUpdateBytes(2048))
        assertEquals("1.5 MB", formatUpdateBytes(1572864))
    }
}
