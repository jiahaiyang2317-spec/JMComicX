package dev.jmx.client

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ReaderPreloadPolicyTest {
    @Test
    fun slidingWindowStrictlyBoundsToSixToEightPagesAhead() {
        assertEquals(6, readerSlidingWindowSize(0f))
        assertEquals(7, readerSlidingWindowSize(1.0f))
        assertEquals(8, readerSlidingWindowSize(3.0f))
        assertEquals(listOf(3, 4, 5, 6, 7, 8), readerSlidingWindowIndices(2, 20, 4))
        assertEquals(listOf(3, 4, 5, 6, 7, 8, 9, 10), readerSlidingWindowIndices(2, 20, 20))
        assertEquals(listOf(18, 19), readerSlidingWindowIndices(17, 20, 7))
        assertEquals(emptyList<Int>(), readerSlidingWindowIndices(19, 20, 7))
    }

    @Test
    fun autoRetryDelaysFollowBackoffAndStopAfterThreeAttempts() {
        assertEquals(800L, readerAutoRetryDelayOrNull(0))
        assertEquals(1_600L, readerAutoRetryDelayOrNull(1))
        assertEquals(2_400L, readerAutoRetryDelayOrNull(2))
        assertNull(readerAutoRetryDelayOrNull(3))
        assertNull(readerAutoRetryDelayOrNull(-1))
    }

    @Test
    fun slidingWindowKeepsInWindowJobsAndCancelsOnlyOutOfWindowJobs() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val gates = (0..15).associateWith { CompletableDeferred<Unit>() }
        val started = mutableListOf<Int>()
        val preloader = ReaderSlidingWindowPreloader(scope, maxConcurrent = 10) { _, index ->
            synchronized(started) { started += index }
            gates.getValue(index).await()
            true
        }
        try {
            preloader.updateWindow(chapterId = "c1", currentPage = 0, pageCount = 20, windowSize = 6)
            delay(50)
            assertEquals(setOf(1, 2, 3, 4, 5, 6), preloader.activeIndicesSnapshot())

            // Flipping forward to page 2 must keep pages 3..6 running and launch 7..8; cancel only 1..2.
            preloader.updateWindow(chapterId = "c1", currentPage = 2, pageCount = 20, windowSize = 6)
            delay(50)
            assertEquals(setOf(3, 4, 5, 6, 7, 8), preloader.activeIndicesSnapshot())
            // Pages 3..6 must only have been started once (kept alive, not cancelled & restarted).
            synchronized(started) {
                listOf(3, 4, 5, 6).forEach { page ->
                    assertEquals(1, started.count { it == page })
                }
            }

            preloader.cancelAll()
            delay(50)
            assertTrue(preloader.activeIndicesSnapshot().isEmpty())
        } finally {
            preloader.dispose()
            gates.values.forEach { it.complete(Unit) }
            scope.cancel()
        }
    }

    @Test
    fun slidingWindowRespectsMaxConcurrencyOfTwo() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val inFlight = AtomicInteger(0)
        val maxSeen = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val allDone = CompletableDeferred<Unit>()
        val preloader = ReaderSlidingWindowPreloader(scope, maxConcurrent = 2) { _, _ ->
            val now = inFlight.incrementAndGet()
            maxSeen.updateAndGet { prev -> maxOf(prev, now) }
            delay(40)
            inFlight.decrementAndGet()
            if (completed.incrementAndGet() == 6) allDone.complete(Unit)
            true
        }
        try {
            preloader.updateWindow(chapterId = "c1", currentPage = 0, pageCount = 10, windowSize = 6)
            allDone.await()
            assertTrue("Expected max concurrency <= 2, got ${maxSeen.get()}", maxSeen.get() <= 2)
        } finally {
            preloader.dispose()
            scope.cancel()
        }
    }
}
