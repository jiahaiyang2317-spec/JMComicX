package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderImageHostFailoverTest {

    @Test
    fun replaceImageUrlHost_preservesSchemePortPathQueryAndFragment() {
        val original = "https://cdn-primary.example.com:8443/media/photos/12345/00001.webp?v=2&sig=a%2Bb#top"
        val replaced = replaceImageUrlHost(original, "https://CDN-BACKUP.example.org/ignored")
        assertEquals(
            "https://cdn-backup.example.org:8443/media/photos/12345/00001.webp?v=2&sig=a%2Bb#top",
            replaced,
        )
    }

    @Test
    fun replaceImageUrlHost_returnsOriginalWhenHostUnchangedOrInvalid() {
        val original = "https://cdn-a.example.com/media/photos/1/00001.jpg"
        assertEquals(original, replaceImageUrlHost(original, "CDN-A.example.com"))
        assertEquals(original, replaceImageUrlHost(original, "   "))
        assertEquals("not a url", replaceImageUrlHost("not a url", "cdn-b.example.com"))
    }

    @Test
    fun buildFailoverCandidates_prefersRankedFallsBackToDefaultsAndExcludesCurrent() {
        val candidates = buildFailoverImageHostCandidates(
            currentHost = "https://cdn-a.example.com",
            rankedHosts = listOf("cdn-a.example.com", "https://cdn-b.example.com", "cdn-c.example.com"),
            defaultHosts = listOf("cdn-c.example.com", "cdn-d.example.com", "cdn-a.example.com"),
        )
        assertEquals(
            listOf("cdn-b.example.com", "cdn-c.example.com", "cdn-d.example.com"),
            candidates,
        )
    }

    @Test
    fun failoverManager_promotesAfterThresholdDistinctPages() {
        var now = 1_000L
        val manager = ReaderImageHostFailoverManager(
            switchThreshold = 2,
            cooldownMillis = 15_000L,
            nowMillis = { now },
        )
        assertNull(manager.recordBackupSuccess(pageIndex = 0, backupHost = "cdn-b.example.com"))
        // Same page twice does not double-count.
        assertNull(manager.recordBackupSuccess(pageIndex = 0, backupHost = "cdn-b.example.com"))
        // Different backup host does not combine with cdn-b.
        assertNull(manager.recordBackupSuccess(pageIndex = 1, backupHost = "cdn-c.example.com"))
        // Second distinct page succeeding on cdn-b triggers global promotion.
        assertEquals(
            "cdn-b.example.com",
            manager.recordBackupSuccess(pageIndex = 2, backupHost = "https://CDN-B.example.com"),
        )
    }

    @Test
    fun failoverManager_primarySuccessResetsFailureCount() {
        var now = 1_000L
        val manager = ReaderImageHostFailoverManager(
            switchThreshold = 2,
            cooldownMillis = 15_000L,
            nowMillis = { now },
        )
        assertNull(manager.recordBackupSuccess(pageIndex = 0, backupHost = "cdn-b.example.com"))
        manager.recordPrimarySuccess()
        assertNull(manager.recordBackupSuccess(pageIndex = 1, backupHost = "cdn-b.example.com"))
        assertEquals(
            "cdn-b.example.com",
            manager.recordBackupSuccess(pageIndex = 2, backupHost = "cdn-b.example.com"),
        )
    }

    @Test
    fun failoverManager_respectsCooldownAndResetsForChapter() {
        var now = 10_000L
        val manager = ReaderImageHostFailoverManager(
            switchThreshold = 2,
            cooldownMillis = 15_000L,
            nowMillis = { now },
        )
        assertNull(manager.recordBackupSuccess(0, "cdn-b.example.com"))
        assertEquals("cdn-b.example.com", manager.recordBackupSuccess(1, "cdn-b.example.com"))

        // Inside 15s cooldown: must not switch again even with 2 distinct pages.
        now += 10_000L
        assertNull(manager.recordBackupSuccess(2, "cdn-c.example.com"))
        assertNull(manager.recordBackupSuccess(3, "cdn-c.example.com"))

        // After cooldown elapses: promotes cleanly.
        now += 5_000L
        assertEquals("cdn-c.example.com", manager.recordBackupSuccess(4, "cdn-c.example.com"))

        // Chapter reset clears accumulated pages without erasing cooldown.
        manager.resetForChapter()
        now += 20_000L
        assertNull(manager.recordBackupSuccess(0, "cdn-d.example.com"))
    }
}
