package dev.jmx.client

import android.content.Context
import androidx.annotation.Keep
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import dev.jmx.client.core.api.AlbumSummary
import dev.jmx.client.core.image.ImageUrl
import dev.jmx.client.core.protocol.JmxMagicConstants
import dev.jmx.client.core.result.JmxResult
import dev.jmx.client.core.runtime.JmxCore
import dev.jmx.client.core.runtime.publicRead
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

internal const val MAX_FOLLOWED_ARTISTS = 200
private const val FOLLOWED_ARTISTS_PREFS = "followed_artists_v1"
private const val FOLLOWED_ARTISTS_JSON_KEY = "envelope_json"

@Keep
internal data class FollowedArtist(
    @SerializedName("artist_key")
    val artistKey: String = "",
    @SerializedName("artist_name")
    val artistName: String = "",
    @SerializedName("is_special_follow")
    val isSpecialFollow: Boolean = false,
    @SerializedName("latest_album_id")
    val latestAlbumId: String = "",
    @SerializedName("latest_album_title")
    val latestAlbumTitle: String = "",
    @SerializedName("avatar_cover_url")
    val avatarCoverUrl: String = "",
    @SerializedName("has_new_update")
    val hasNewUpdate: Boolean = false,
    @SerializedName("followed_at_ms")
    val followedAtMs: Long = 0L,
    @SerializedName("last_checked_at_ms")
    val lastCheckedAtMs: Long = 0L,
)

@Keep
internal data class FollowedArtistEnvelope(
    @SerializedName("artists")
    val artists: List<FollowedArtist> = emptyList(),
)

internal data class ArtistUpdateCheckSummary(
    val checkedCount: Int,
    val updatedCount: Int,
    val failedCount: Int,
)

/**
 * Sorting priority:
 * 1) Special follow with NEW update
 * 2) Special follow
 * 3) Regular follow with NEW update
 * 4) Most recently followed first
 */
internal fun sortFollowedArtists(artists: List<FollowedArtist>): List<FollowedArtist> =
    artists.sortedWith(
        compareByDescending<FollowedArtist> { it.isSpecialFollow && it.hasNewUpdate }
            .thenByDescending { it.isSpecialFollow }
            .thenByDescending { it.hasNewUpdate }
            .thenByDescending { it.followedAtMs },
    )

internal fun formatArtistCheckTime(epochMillis: Long): String {
    if (epochMillis <= 0L) return "尚未检查"
    return SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(epochMillis))
}

internal fun resolveFollowedArtistCoverUrl(
    artist: FollowedArtist,
    imageHost: String,
): String? {
    val id = artist.latestAlbumId.trim()
    if (id.isNotEmpty() && imageHost.isNotBlank()) {
        return ImageUrl.albumCover(imageHost, id)
    }
    return artist.avatarCoverUrl.trim().takeIf(String::isNotEmpty)
}

/**
 * Applies latest search results for one followed artist:
 * - Filters strictly by matching author name when candidates contain author metadata,
 *   preventing fuzzy title hits from polluting covers or triggering false NEW badges.
 * - First-time empty baseline silently populates latest work without lighting NEW.
 * - Numeric plate comparison prevents inverted/older IDs from triggering false NEW badges.
 */
internal fun applyArtistUpdateCheckResult(
    current: FollowedArtist,
    candidates: List<AlbumSummary>,
    checkedAtMs: Long,
    imageHost: String,
): Pair<FollowedArtist, Boolean> {
    val targetKey = current.artistKey.ifBlank { ArtistNameParser.normalizeKey(current.artistName) }
    val validCandidates = candidates.filter { it.id.isNotBlank() }
    val matched = validCandidates.filter { summary ->
        val parsedAuthors = ArtistNameParser.parse(summary.author)
        if (parsedAuthors.isEmpty()) {
            // If server omitted author metadata, never let unrelated items pollute this artist.
            false
        } else {
            parsedAuthors.any { ArtistNameParser.normalizeKey(it) == targetKey }
        }
    }
    if (matched.isEmpty()) {
        return current.copy(lastCheckedAtMs = checkedAtMs) to false
    }
    val best = matched.maxByOrNull { it.id.trim().toLongOrNull() ?: Long.MIN_VALUE } ?: matched.first()
    val returnedId = best.id.trim()
    val returnedTitle = best.name?.trim().orEmpty().ifBlank { current.latestAlbumTitle }
    val returnedCover = if (imageHost.isNotBlank()) {
        ImageUrl.albumCover(imageHost, returnedId)
    } else {
        best.image?.trim().orEmpty().ifBlank { current.avatarCoverUrl }
    }

    val previousId = current.latestAlbumId.trim()
    if (previousId.isEmpty()) {
        // Silent baseline calibration: no false NEW dot on first check.
        return current.copy(
            latestAlbumId = returnedId,
            latestAlbumTitle = returnedTitle,
            avatarCoverUrl = returnedCover,
            hasNewUpdate = false,
            lastCheckedAtMs = checkedAtMs,
        ) to false
    }
    if (returnedId == previousId) {
        return current.copy(
            latestAlbumTitle = returnedTitle.ifBlank { current.latestAlbumTitle },
            avatarCoverUrl = returnedCover.ifBlank { current.avatarCoverUrl },
            lastCheckedAtMs = checkedAtMs,
        ) to false
    }
    val returnedNum = returnedId.toLongOrNull()
    val previousNum = previousId.toLongOrNull()
    val isNewer = if (returnedNum != null && previousNum != null) {
        returnedNum > previousNum
    } else {
        true
    }
    return if (isNewer) {
        current.copy(
            latestAlbumId = returnedId,
            latestAlbumTitle = returnedTitle,
            avatarCoverUrl = returnedCover,
            hasNewUpdate = true,
            lastCheckedAtMs = checkedAtMs,
        ) to true
    } else {
        current.copy(lastCheckedAtMs = checkedAtMs) to false
    }
}

/**
 * Pure JVM testable throttled updater using [Semaphore(2)], mandatory `finally { release() }`,
 * and strict `CancellationException` rethrow so cancellations never get swallowed.
 */
internal suspend fun checkFollowedArtistsUpdates(
    artists: List<FollowedArtist>,
    maxConcurrency: Int = 2,
    throttleDelayMillis: Long = 300L,
    nowMillis: () -> Long = { System.currentTimeMillis() },
    fetcher: suspend (FollowedArtist) -> List<AlbumSummary>?,
): Pair<List<FollowedArtist>, ArtistUpdateCheckSummary> = coroutineScope {
    if (artists.isEmpty()) {
        return@coroutineScope artists to ArtistUpdateCheckSummary(0, 0, 0)
    }
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val results = artists.map { artist ->
        async {
            semaphore.acquire()
            try {
                val items = try {
                    fetcher(artist)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (throttleDelayMillis > 0L) delay(throttleDelayMillis)
                if (items == null) {
                    Triple(artist, false, true)
                } else {
                    val (updated, hasNew) = applyArtistUpdateCheckResult(
                        current = artist,
                        candidates = items,
                        checkedAtMs = nowMillis(),
                        imageHost = "",
                    )
                    Triple(updated, hasNew, false)
                }
            } finally {
                semaphore.release()
            }
        }
    }.awaitAll()

    val updatedList = sortFollowedArtists(results.map { it.first })
    val updatedCount = results.count { it.second }
    val failedCount = results.count { it.third }
    updatedList to ArtistUpdateCheckSummary(
        checkedCount = artists.size,
        updatedCount = updatedCount,
        failedCount = failedCount,
    )
}

internal class FollowedArtistRepository private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FOLLOWED_ARTISTS_PREFS,
        Context.MODE_PRIVATE,
    )
    private val gson = Gson()
    private val lock = Any()
    private val _artists = MutableStateFlow(loadInternal())
    val artists: StateFlow<List<FollowedArtist>> = _artists.asStateFlow()

    fun isFollowed(artistName: String): Boolean {
        val key = ArtistNameParser.normalizeKey(artistName)
        return _artists.value.any { it.artistKey == key }
    }

    suspend fun toggleFollow(
        artistName: String,
        albumId: String = "",
        albumTitle: String = "",
        coverUrl: String = "",
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanedName = ArtistNameParser.parse(artistName).firstOrNull() ?: return@withContext false
        val key = ArtistNameParser.normalizeKey(cleanedName)
        synchronized(lock) {
            val current = readEnvelopeInternal().artists
            val existing = current.firstOrNull { it.artistKey == key }
            val next = if (existing != null) {
                current.filterNot { it.artistKey == key }
            } else {
                val created = FollowedArtist(
                    artistKey = key,
                    artistName = cleanedName,
                    isSpecialFollow = false,
                    latestAlbumId = albumId.trim(),
                    latestAlbumTitle = albumTitle.trim(),
                    avatarCoverUrl = coverUrl.trim(),
                    hasNewUpdate = false,
                    followedAtMs = nowMillis,
                    lastCheckedAtMs = 0L,
                )
                (listOf(created) + current).take(MAX_FOLLOWED_ARTISTS)
            }
            val sorted = sortFollowedArtists(next)
            writeEnvelopeInternal(FollowedArtistEnvelope(sorted))
            _artists.value = sorted
            existing == null
        }
    }

    suspend fun setSpecialFollow(artistKey: String, special: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = readEnvelopeInternal().artists
            val updated = current.map { item ->
                if (item.artistKey == artistKey) item.copy(isSpecialFollow = special) else item
            }
            val sorted = sortFollowedArtists(updated)
            writeEnvelopeInternal(FollowedArtistEnvelope(sorted))
            _artists.value = sorted
        }
    }

    suspend fun remove(artistKey: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val updated = readEnvelopeInternal().artists.filterNot { it.artistKey == artistKey }
            val sorted = sortFollowedArtists(updated)
            writeEnvelopeInternal(FollowedArtistEnvelope(sorted))
            _artists.value = sorted
        }
    }

    suspend fun markSeen(artistKey: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = readEnvelopeInternal().artists
            if (current.none { it.artistKey == artistKey && it.hasNewUpdate }) return@withContext
            val updated = current.map { item ->
                if (item.artistKey == artistKey) item.copy(hasNewUpdate = false) else item
            }
            val sorted = sortFollowedArtists(updated)
            writeEnvelopeInternal(FollowedArtistEnvelope(sorted))
            _artists.value = sorted
        }
    }

    suspend fun checkAllUpdates(core: JmxCore): ArtistUpdateCheckSummary = withContext(Dispatchers.IO) {
        val snapshot = synchronized(lock) { readEnvelopeInternal().artists }
        if (snapshot.isEmpty()) return@withContext ArtistUpdateCheckSummary(0, 0, 0)
        val imageHost = runCatching { core.imageHostRegistry.current() }.getOrDefault("")
        val (rawUpdated, summary) = checkFollowedArtistsUpdates(
            artists = snapshot,
            maxConcurrency = 2,
            throttleDelayMillis = 300L,
        ) { artist ->
            when (
                val result = core.publicRead {
                    core.albumApi.search(
                        query = artist.artistName,
                        page = 1,
                        order = JmxMagicConstants.ORDER_BY_LATEST,
                    )
                }
            ) {
                is JmxResult.Success -> result.value.content
                is JmxResult.Failure -> null
            }
        }
        val normalizedUpdated = rawUpdated.map { updated ->
            if (updated.latestAlbumId.isNotBlank() && imageHost.isNotBlank()) {
                updated.copy(avatarCoverUrl = ImageUrl.albumCover(imageHost, updated.latestAlbumId))
            } else {
                updated
            }
        }
        synchronized(lock) {
            // Merge safely in case user followed/unfollowed/marked-seen while checking.
            val live = readEnvelopeInternal().artists
            val byKey = normalizedUpdated.associateBy { it.artistKey }
            val merged = live.map { existing ->
                val checked = byKey[existing.artistKey] ?: return@map existing
                existing.copy(
                    latestAlbumId = checked.latestAlbumId.ifBlank { existing.latestAlbumId },
                    latestAlbumTitle = checked.latestAlbumTitle.ifBlank { existing.latestAlbumTitle },
                    avatarCoverUrl = checked.avatarCoverUrl.ifBlank { existing.avatarCoverUrl },
                    hasNewUpdate = existing.hasNewUpdate || checked.hasNewUpdate,
                    lastCheckedAtMs = maxOf(existing.lastCheckedAtMs, checked.lastCheckedAtMs),
                )
            }
            val sorted = sortFollowedArtists(merged)
            writeEnvelopeInternal(FollowedArtistEnvelope(sorted))
            _artists.value = sorted
        }
        summary
    }

    private fun loadInternal(): List<FollowedArtist> =
        synchronized(lock) { sortFollowedArtists(readEnvelopeInternal().artists) }

    private fun readEnvelopeInternal(): FollowedArtistEnvelope {
        val raw = preferences.getString(FOLLOWED_ARTISTS_JSON_KEY, null) ?: return FollowedArtistEnvelope()
        return runCatching {
            gson.fromJson(raw, FollowedArtistEnvelope::class.java) ?: FollowedArtistEnvelope()
        }.getOrDefault(FollowedArtistEnvelope())
    }

    private fun writeEnvelopeInternal(envelope: FollowedArtistEnvelope) {
        val json = gson.toJson(envelope)
        preferences.edit(commit = true) { putString(FOLLOWED_ARTISTS_JSON_KEY, json) }
    }

    companion object {
        @Volatile
        private var instance: FollowedArtistRepository? = null

        fun get(context: Context): FollowedArtistRepository =
            instance ?: synchronized(this) {
                instance ?: FollowedArtistRepository(context.applicationContext).also { instance = it }
            }
    }
}
