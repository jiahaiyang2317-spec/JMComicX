package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderImageSaverTest {

    @Test
    fun resolveLongPressPageIndex_calibratesViewportStartOffset() {
        val items = listOf(
            ReaderVisibleItemBounds(pageIndex = null, offset = 0, size = 120), // header
            ReaderVisibleItemBounds(pageIndex = 3, offset = 120, size = 1000),
            ReaderVisibleItemBounds(pageIndex = 4, offset = 1120, size = 1000),
        )
        // touchY = 50 with viewportStartOffset = 100 => contentY = 150 -> page 3
        assertEquals(
            3,
            resolveReaderLongPressPageIndex(
                touchY = 50f,
                viewportStartOffset = 100,
                visibleItems = items,
                pageCount = 10,
            ),
        )
        // touchY = 10 with viewportStartOffset = 50 => contentY = 60 -> header (null)
        assertNull(
            resolveReaderLongPressPageIndex(
                touchY = 10f,
                viewportStartOffset = 50,
                visibleItems = items,
                pageCount = 10,
            ),
        )
    }

    @Test
    fun resolveLongPressPageIndex_rejectsOutOfBoundsAndInvalidTouch() {
        val items = listOf(
            ReaderVisibleItemBounds(pageIndex = 12, offset = 0, size = 1000),
        )
        assertNull(resolveReaderLongPressPageIndex(100f, 0, items, pageCount = 10))
        assertNull(resolveReaderLongPressPageIndex(Float.NaN, 0, items, pageCount = 10))
        assertNull(resolveReaderLongPressPageIndex(100f, 0, items, pageCount = 0))
    }

    @Test
    fun sanitizeAndBuildSavedPageFileName_cleansIllegalCharacters() {
        assertEquals("12345_abc", sanitizeReaderFileNameSegment(" 12345/abc:*? "))
        assertEquals("comic", sanitizeReaderFileNameSegment("///"))
        assertEquals(
            "JM123456_P4_1700000000000.jpg",
            buildSavedPageFileName(
                comicId = "123456",
                pageIndex = 3,
                timestampMillis = 1_700_000_000_000L,
            ),
        )
    }
}
