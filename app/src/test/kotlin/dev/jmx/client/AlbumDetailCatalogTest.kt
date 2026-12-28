package dev.jmx.client

import dev.jmx.client.core.api.AlbumChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumDetailCatalogTest {

    @Test
    fun formatContinueReadingLabel_usesOneBasedIndexes() {
        assertEquals("继续阅读 · 第 1 页", formatContinueReadingLabel(chapterIndex = 0, pageIndex = 0, totalChapters = 1))
        assertEquals("继续阅读 · 第 15 页", formatContinueReadingLabel(chapterIndex = 0, pageIndex = 14, totalChapters = 1))
        assertEquals("继续阅读 · 第 3 话 · 第 12 页", formatContinueReadingLabel(chapterIndex = 2, pageIndex = 11, totalChapters = 10))
        // Negative inputs clamp safely and never produce page 0.
        assertEquals("继续阅读 · 第 1 页", formatContinueReadingLabel(chapterIndex = -1, pageIndex = -4, totalChapters = 1))
    }

    @Test
    fun orderedCatalogAndLocate_handleReverseOrderHeaderOffsetAndMissingTarget() {
        val chapters = listOf(
            AlbumChapter(id = "101", name = "第1话", sort = "1"),
            AlbumChapter(id = "102", name = "第2话", sort = "2"),
            AlbumChapter(id = "103", name = "第3话", sort = "3"),
        )
        val forward = orderedCatalogChapters(chapters, reversed = false)
        val reversed = orderedCatalogChapters(chapters, reversed = true)

        // Reversed preserves original 0-based chapter index.
        assertEquals(2, reversed.first().index)
        assertEquals("103", reversed.first().value.id)

        // Header offset (+5) applied in both orders.
        assertEquals(5, findChapterScrollItemIndex(forward, "101", headerItemCount = 5))
        assertEquals(7, findChapterScrollItemIndex(forward, "103", headerItemCount = 5))
        assertEquals(5, findChapterScrollItemIndex(reversed, "103", headerItemCount = 5))
        assertEquals(7, findChapterScrollItemIndex(reversed, "101", headerItemCount = 5))

        // Missing/blank/empty always return null (never -1).
        assertNull(findChapterScrollItemIndex(forward, "999", headerItemCount = 5))
        assertNull(findChapterScrollItemIndex(forward, "   ", headerItemCount = 5))
        assertNull(findChapterScrollItemIndex(emptyList(), "101", headerItemCount = 5))
    }
}
