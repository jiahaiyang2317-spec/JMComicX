package dev.jmx.client

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val READER_COMIC_STATE_MAX_ENTRIES = 500
private const val READER_COMIC_STATE_PREFS = "reader_comic_states_v1"
private const val READER_COMIC_STATE_JSON_KEY = "records_json"

/**
 * Per-comic persisted reading state. Protected against R8 obfuscation via both
 * @SerializedName annotations and explicit -keep rules in app/proguard-rules.pro.
 */
internal data class ReaderComicRecord(
    @SerializedName("comic_id")
    val comicId: String = "",
    @SerializedName("reading_mode")
    val readingMode: String = "VERTICAL_STRIP",
    @SerializedName("read_chapter_ids")
    val readChapterIds: List<String> = emptyList(),
    @SerializedName("last_chapter_id")
    val lastChapterId: String = "",
    @SerializedName("last_page_index")
    val lastPageIndex: Int = 0,
    @SerializedName("last_scroll_offset_px")
    val lastScrollOffsetPx: Int = 0,
    @SerializedName("viewport_width_px")
    val viewportWidthPx: Int = 0,
    @SerializedName("updated_at_ms")
    val updatedAtMs: Long = 0L,
)

internal data class ReaderComicStateEnvelope(
    @SerializedName("records")
    val records: List<ReaderComicRecord> = emptyList(),
)

internal fun pruneReaderComicStatesLru(
    records: List<ReaderComicRecord>,
    maxEntries: Int = READER_COMIC_STATE_MAX_ENTRIES,
): List<ReaderComicRecord> {
    val safeLimit = maxEntries.coerceAtLeast(1)
    return records
        .filter { it.comicId.isNotBlank() }
        .groupBy { it.comicId }
        .values
        .map { duplicates -> duplicates.maxByOrNull { it.updatedAtMs } ?: duplicates.first() }
        .sortedByDescending { it.updatedAtMs }
        .take(safeLimit)
}

internal fun shouldRestoreScrollOffset(
    savedWidthPx: Int,
    currentWidthPx: Int,
    savedOffsetPx: Int,
): Int {
    if (savedOffsetPx <= 0 || savedWidthPx <= 0 || currentWidthPx <= 0) return 0
    return if (savedWidthPx == currentWidthPx) savedOffsetPx else 0
}

/**
 * Guards against overwriting saved progress with Page 0 before initial restoration completes.
 * Resets cleanly whenever the user switches chapter inside the reader.
 */
internal class ReaderInitialRestoreGuard {
    private var restoredChapterId: String? = null

    fun canSaveProgress(chapterId: String): Boolean =
        chapterId.isNotBlank() && restoredChapterId == chapterId

    fun markRestored(chapterId: String) {
        restoredChapterId = chapterId
    }

    fun resetForChapterSwitch() {
        restoredChapterId = null
    }
}

internal class ReaderComicStateStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        READER_COMIC_STATE_PREFS,
        Context.MODE_PRIVATE,
    )
    private val gson = Gson()
    private val lock = Any()

    suspend fun load(comicId: String): ReaderComicRecord? = withContext(Dispatchers.IO) {
        if (comicId.isBlank()) return@withContext null
        readAllLocked().firstOrNull { it.comicId == comicId }
    }

    suspend fun saveProgress(
        comicId: String,
        chapterId: String,
        pageIndex: Int,
        scrollOffsetPx: Int,
        viewportWidthPx: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        if (comicId.isBlank() || chapterId.isBlank()) return@withContext
        synchronized(lock) {
            val existingList = readAllInternal()
            val previous = existingList.firstOrNull { it.comicId == comicId }
            val mergedReadChapters = (previous?.readChapterIds.orEmpty() + chapterId).distinct()
            val updated = ReaderComicRecord(
                comicId = comicId,
                readingMode = previous?.readingMode ?: "VERTICAL_STRIP",
                readChapterIds = mergedReadChapters,
                lastChapterId = chapterId,
                lastPageIndex = pageIndex.coerceAtLeast(0),
                lastScrollOffsetPx = scrollOffsetPx.coerceAtLeast(0),
                viewportWidthPx = viewportWidthPx.coerceAtLeast(0),
                updatedAtMs = nowMillis,
            )
            val pruned = pruneReaderComicStatesLru(
                records = existingList.filterNot { it.comicId == comicId } + updated,
                maxEntries = READER_COMIC_STATE_MAX_ENTRIES,
            )
            val json = gson.toJson(ReaderComicStateEnvelope(pruned))
            preferences.edit { putString(READER_COMIC_STATE_JSON_KEY, json) }
        }
    }

    private fun readAllLocked(): List<ReaderComicRecord> = synchronized(lock) { readAllInternal() }

    private fun readAllInternal(): List<ReaderComicRecord> {
        val raw = preferences.getString(READER_COMIC_STATE_JSON_KEY, null) ?: return emptyList()
        return runCatching {
            gson.fromJson(raw, ReaderComicStateEnvelope::class.java)?.records.orEmpty()
        }.getOrDefault(emptyList())
    }
}
