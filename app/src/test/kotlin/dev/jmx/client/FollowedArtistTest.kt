package dev.jmx.client

import dev.jmx.client.core.api.AlbumSummary
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowedArtistTest {

    @Test
    fun artistNameParserSplitsMultiFormatsFiltersPlaceholdersAndDedups() {
        assertEquals(
            listOf("Alice", "Bob", "Carol"),
            ArtistNameParser.parse(" Alice , Bob、Carol / 未知作者；暂无 ; unknown | - "),
        )
        assertTrue(ArtistNameParser.parse("未知").isEmpty())
        assertTrue(ArtistNameParser.parse("  N/A  ").isEmpty())
        assertTrue(ArtistNameParser.parse("   ").isEmpty())
        assertEquals(
            listOf("Alpha", "Beta"),
            ArtistNameParser.parseAll(listOf("Alpha, alpha", "无", "Beta / ALPHA")),
        )
        assertEquals("my artist", ArtistNameParser.normalizeKey("  My   Artist "))
    }

    @Test
    fun sortingFollowsSpecialNewRegularPriority() {
        val regularOld = FollowedArtist("r1", "R1", false, "1", "", "", false, followedAtMs = 10L)
        val regularNew = FollowedArtist("r2", "R2", false, "2", "", "", true, followedAtMs = 5L)
        val specialIdle = FollowedArtist("s1", "S1", true, "3", "", "", false, followedAtMs = 1L)
        val specialNew = FollowedArtist("s2", "S2", true, "4", "", "", true, followedAtMs = 1L)

        val sorted = sortFollowedArtists(listOf(regularOld, specialIdle, regularNew, specialNew))
        assertEquals(listOf("s2", "s1", "r2", "r1"), sorted.map { it.artistKey })
    }

    @Test
    fun updateCheckCalibratesSilentlyPreventsInversionAndFiltersMismatchedAuthors() {
        // First check with empty baseline calibrates silently without lighting NEW.
        val emptyBaseline = FollowedArtist("alice", "Alice", latestAlbumId = "")
        val (calibrated, firstIsNew) = applyArtistUpdateCheckResult(
            current = emptyBaseline,
            candidates = listOf(
                AlbumSummary("500", "Wrong Hit", "SomeoneElse", null),
                AlbumSummary("300", "Alice Vol 1", "Alice", null),
            ),
            checkedAtMs = 1000L,
            imageHost = "https://cdn.example",
        )
        assertFalse(firstIsNew)
        assertFalse(calibrated.hasNewUpdate)
        assertEquals("300", calibrated.latestAlbumId)
        assertEquals("Alice Vol 1", calibrated.latestAlbumTitle)

        // Older/inverted ID must NOT trigger false NEW badge.
        val (afterOlder, olderIsNew) = applyArtistUpdateCheckResult(
            current = calibrated,
            candidates = listOf(AlbumSummary("250", "Old Work", "Alice", null)),
            checkedAtMs = 2000L,
            imageHost = "https://cdn.example",
        )
        assertFalse(olderIsNew)
        assertFalse(afterOlder.hasNewUpdate)
        assertEquals("300", afterOlder.latestAlbumId)

        // Candidate with missing or wrong author metadata must NOT pollute cover or trigger NEW.
        val (afterPolluted, pollutedIsNew) = applyArtistUpdateCheckResult(
            current = calibrated,
            candidates = listOf(
                AlbumSummary("999", "Alice Fanbook", "Bob", null),
                AlbumSummary("998", "No Author", null, null),
            ),
            checkedAtMs = 2500L,
            imageHost = "https://cdn.example",
        )
        assertFalse(pollutedIsNew)
        assertEquals("300", afterPolluted.latestAlbumId)

        // Higher numeric ID by matching author (case-insensitive) triggers NEW.
        val (afterNew, foundNew) = applyArtistUpdateCheckResult(
            current = calibrated,
            candidates = listOf(AlbumSummary("450", "Alice Vol 2", "ALICE, Bob", null)),
            checkedAtMs = 3000L,
            imageHost = "https://cdn.example",
        )
        assertTrue(foundNew)
        assertTrue(afterNew.hasNewUpdate)
        assertEquals("450", afterNew.latestAlbumId)
        assertEquals("Alice Vol 2", afterNew.latestAlbumTitle)
        assertTrue(afterNew.avatarCoverUrl.contains("450"))
    }

    @Test
    fun throttledCheckerLimitsConcurrencyIsolatesErrorsAndRethrowsCancellation() = runBlocking {
        val artists = (1..5).map { i ->
            val name = "Artist$i"
            FollowedArtist(ArtistNameParser.normalizeKey(name), name, latestAlbumId = "100")
        }
        val active = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)

        val (updated, summary) = checkFollowedArtistsUpdates(
            artists = artists,
            maxConcurrency = 2,
            throttleDelayMillis = 20L,
            nowMillis = { 5000L },
        ) { artist ->
            val current = active.incrementAndGet()
            maxObserved.updateAndGet { maxOf(it, current) }
            try {
                delay(15L)
                if (artist.artistKey == "artist2") throw RuntimeException("network boom")
                if (artist.artistKey == "artist3") {
                    listOf(AlbumSummary("150", "New3", "Artist3", null))
                } else {
                    listOf(AlbumSummary("100", "Same", artist.artistName, null))
                }
            } finally {
                active.decrementAndGet()
            }
        }
        assertTrue("max concurrency should stay <= 2, was ${maxObserved.get()}", maxObserved.get() <= 2)
        assertEquals(5, summary.checkedCount)
        assertEquals(1, summary.updatedCount)
        assertEquals(1, summary.failedCount)
        assertTrue(updated.first { it.artistKey == "artist3" }.hasNewUpdate)

        // CancellationException MUST propagate cleanly (never swallowed as network failure).
        var caughtCancel = false
        val job = async {
            checkFollowedArtistsUpdates(
                artists = listOf(FollowedArtist("a1", "Artist1")),
                throttleDelayMillis = 0L,
            ) {
                throw CancellationException("user left page")
            }
        }
        try {
            job.await()
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
    }
}
