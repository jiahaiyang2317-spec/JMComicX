package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderComicStateStoreTest {

    @Test
    fun pruneLru_keepsNewestFiveHundredEntries() {
        val input = (1..520).map { i ->
            ReaderComicRecord(
                comicId = "comic-$i",
                updatedAtMs = i.toLong(),
            )
        }
        val pruned = pruneReaderComicStatesLru(input, maxEntries = 500)
        assertEquals(500, pruned.size)
        assertEquals("comic-520", pruned.first().comicId)
        assertEquals("comic-21", pruned.last().comicId)
    }

    @Test
    fun shouldRestoreScrollOffset_resetsWhenViewportWidthChanges() {
        assertEquals(320, shouldRestoreScrollOffset(savedWidthPx = 1080, currentWidthPx = 1080, savedOffsetPx = 320))
        assertEquals(0, shouldRestoreScrollOffset(savedWidthPx = 1080, currentWidthPx = 1440, savedOffsetPx = 320))
        assertEquals(0, shouldRestoreScrollOffset(savedWidthPx = 0, currentWidthPx = 1080, savedOffsetPx = 320))
        assertEquals(0, shouldRestoreScrollOffset(savedWidthPx = 1080, currentWidthPx = 1080, savedOffsetPx = -5))
    }

    @Test
    fun restoreGuard_blocksPageZeroOverwriteAndResetsOnChapterSwitch() {
        val guard = ReaderInitialRestoreGuard()
        assertFalse(guard.canSaveProgress("ch-1"))
        guard.markRestored("ch-1")
        assertTrue(guard.canSaveProgress("ch-1"))
        assertFalse(guard.canSaveProgress("ch-2"))

        guard.resetForChapterSwitch()
        assertFalse(guard.canSaveProgress("ch-1"))
        guard.markRestored("ch-2")
        assertTrue(guard.canSaveProgress("ch-2"))
    }

    @Test
    fun nextChapterWarmupGuard_deduplicatesAndAllowsRetryAfterFailure() {
        val guard = ReaderNextChapterWarmupGuard()
        assertTrue(guard.tryBegin("ch-next"))
        assertFalse(guard.tryBegin("ch-next"))
        guard.markFailed("ch-next")
        assertTrue(guard.tryBegin("ch-next"))
        assertFalse(guard.tryBegin("  "))
    }

    @Test
    fun autoScrollState_pausesForFastScrollbarAndThumbnailSheet() {
        val base = ReaderAutoScrollState(autoScrollEnabled = true)
        assertTrue(base.shouldActivelyScroll)
        assertFalse(base.copy(pausedByFastScrollbar = true).shouldActivelyScroll)
        assertFalse(base.copy(pausedByThumbnailSheet = true).shouldActivelyScroll)
        assertFalse(base.copy(pausedByThumbnailSheet = true).shouldShowPill)
    }
}
