package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedTagFilterTest {
    @Test
    fun addAndRemoveReturnFreshCopiesAndDeduplicateCaseInsensitively() {
        val original = mutableSetOf("NTR")
        val (afterBlank, blankAdded) = addBlockedTag(original, "   ")
        assertFalse(blankAdded)
        assertNotSame(original, afterBlank)

        val (afterDup, dupAdded) = addBlockedTag(original, " ntr ")
        assertFalse(dupAdded)
        assertNotSame(original, afterDup)

        val (afterAdd, added) = addBlockedTag(original, " 猎奇 ")
        assertTrue(added)
        assertNotSame(original, afterAdd)
        assertEquals(setOf("NTR"), original)
        assertEquals(setOf("NTR", "猎奇"), afterAdd)

        val afterRemove = removeBlockedTag(afterAdd, "ntr")
        assertNotSame(afterAdd, afterRemove)
        assertEquals(setOf("猎奇"), afterRemove)
    }

    @Test
    fun filtersTitleCategoryAndTagsIgnoringCase() {
        val byTitle = HomeAlbum("1", "ABC Story", "a", "", "")
        val byCategory = HomeAlbum("2", "Normal", "a", "", "", category = "Doujin-Guro")
        val byTag = HomeAlbum("3", "Clean", "a", "", "", tags = listOf("纯爱", "HeavyNetorare"))
        val safe = HomeAlbum("4", "Vanilla", "a", "", "", tags = listOf("纯爱"), category = "全彩")

        val blocked = setOf("abc", "guro", "netorare")
        val filtered = listOf(byTitle, byCategory, byTag, safe).filterBlockedAlbums(blocked)
        assertEquals(listOf("4"), filtered.map { it.id })
        assertTrue(containsBlockedTag(blocked, " GURO "))
    }

    @Test
    fun autoFillGuardStopsAfterMaxAttempts() {
        assertTrue(
            shouldAutoFillBlockedPage(
                visibleCount = 0,
                rawCount = 20,
                endReached = false,
                isLoadingMore = false,
                hasError = false,
                autoFillAttempts = 0,
            ),
        )
        assertTrue(
            shouldAutoFillBlockedPage(
                visibleCount = 0,
                rawCount = 40,
                endReached = false,
                isLoadingMore = false,
                hasError = false,
                autoFillAttempts = 1,
            ),
        )
        assertFalse(
            shouldAutoFillBlockedPage(
                visibleCount = 0,
                rawCount = 60,
                endReached = false,
                isLoadingMore = false,
                hasError = false,
                autoFillAttempts = MAX_BLOCKED_TAG_AUTO_FILL_PAGES,
            ),
        )
        assertFalse(
            shouldAutoFillBlockedPage(
                visibleCount = 1,
                rawCount = 20,
                endReached = false,
                isLoadingMore = false,
                hasError = false,
                autoFillAttempts = 0,
            ),
        )
    }
}
