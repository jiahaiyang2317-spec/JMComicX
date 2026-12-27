package dev.jmx.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlin.math.abs

internal const val READER_SLIDING_PRELOAD_MIN = 6
internal const val READER_SLIDING_PRELOAD_DEFAULT = 7
internal const val READER_SLIDING_PRELOAD_MAX = 8
internal const val READER_PRELOAD_CONCURRENCY = 2

internal val READER_AUTO_RETRY_DELAYS_MS = longArrayOf(800L, 1_600L, 2_400L)
internal const val READER_MAX_AUTO_RETRIES = 3

internal fun readerSlidingWindowSize(velocity: Float): Int {
    val safeVelocity = if (velocity.isFinite()) abs(velocity) else 0f
    return when {
        safeVelocity >= 2.0f -> READER_SLIDING_PRELOAD_MAX
        safeVelocity >= 0.8f -> READER_SLIDING_PRELOAD_DEFAULT
        else -> READER_SLIDING_PRELOAD_MIN
    }
}

/** Forward-only sliding preload window strictly covering `[current+1 .. current+window]` (6..8 pages). */
internal fun readerSlidingWindowIndices(
    currentPage: Int,
    pageCount: Int,
    windowSize: Int = READER_SLIDING_PRELOAD_DEFAULT,
): List<Int> {
    if (pageCount <= 1) return emptyList()
    val safeCurrent = currentPage.coerceIn(0, pageCount - 1)
    val boundedWindow = windowSize.coerceIn(READER_SLIDING_PRELOAD_MIN, READER_SLIDING_PRELOAD_MAX)
    val start = safeCurrent + 1
    if (start >= pageCount) return emptyList()
    val end = minOf(pageCount - 1, safeCurrent + boundedWindow)
    return (start..end).toList()
}

/** Returns backoff delay in ms for the given 0-based failed retry attempt, or null when exhausted. */
internal fun readerAutoRetryDelayOrNull(failedRetryAttempt: Int): Long? {
    if (failedRetryAttempt < 0 || failedRetryAttempt >= READER_MAX_AUTO_RETRIES) return null
    return READER_AUTO_RETRY_DELAYS_MS[failedRetryAttempt]
}

/**
 * 6–8 page forward sliding-window preloader throttled with [Semaphore] (default 2 permits).
 * All reads/writes to [activeJobs] are guarded by [jobsMutex].
 */
internal class ReaderSlidingWindowPreloader(
    parentScope: CoroutineScope,
    maxConcurrent: Int = READER_PRELOAD_CONCURRENCY,
    private val execute: suspend (chapterId: String, pageIndex: Int) -> Boolean,
) {
    private val parentJob = SupervisorJob(parentScope.coroutineContext[Job])
    private val workScope = parentScope + parentJob
    private val limiter = Semaphore(maxConcurrent.coerceAtLeast(1))
    private val jobsMutex = Mutex()
    private val activeJobs: MutableMap<Int, Job> = LinkedHashMap()
    private val succeededIndices = LinkedHashSet<Int>()
    private var currentChapterId: String? = null

    suspend fun updateWindow(
        chapterId: String,
        currentPage: Int,
        pageCount: Int,
        windowSize: Int = READER_SLIDING_PRELOAD_DEFAULT,
    ) {
        val toCancel = mutableListOf<Job>()
        val toStart = mutableListOf<Job>()
        jobsMutex.withLock {
            if (!parentJob.isActive) return
            if (currentChapterId != chapterId) {
                toCancel.addAll(activeJobs.values)
                activeJobs.clear()
                succeededIndices.clear()
                currentChapterId = chapterId
            }
            val desired = readerSlidingWindowIndices(currentPage, pageCount, windowSize)
            val desiredSet = desired.toSet()
            val iterator = activeJobs.entries.iterator()
            while (iterator.hasNext()) {
                val (index, job) = iterator.next()
                if (index !in desiredSet) {
                    toCancel.add(job)
                    iterator.remove()
                }
            }
            for (index in desired) {
                if (index in activeJobs || index in succeededIndices) continue
                lateinit var job: Job
                job = workScope.launch(start = CoroutineStart.LAZY) {
                    var succeeded = false
                    try {
                        succeeded = limiter.withPermit {
                            execute(chapterId, index)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        succeeded = false
                    } finally {
                        jobsMutex.withLock {
                            if (activeJobs[index] === job) {
                                activeJobs.remove(index)
                            }
                            if (succeeded && currentChapterId == chapterId && parentJob.isActive) {
                                succeededIndices.add(index)
                            }
                        }
                    }
                }
                activeJobs[index] = job
                toStart.add(job)
            }
        }
        toCancel.forEach(Job::cancel)
        toStart.forEach(Job::start)
    }

    suspend fun markSucceeded(chapterId: String, pageIndex: Int) {
        val jobToCancel = jobsMutex.withLock {
            if (currentChapterId != chapterId) return
            succeededIndices.add(pageIndex)
            activeJobs.remove(pageIndex)
        }
        jobToCancel?.cancel()
    }

    suspend fun cancelAll() {
        val toCancel = jobsMutex.withLock {
            activeJobs.values.toList().also {
                activeJobs.clear()
                succeededIndices.clear()
                currentChapterId = null
            }
        }
        toCancel.forEach(Job::cancel)
    }

    fun dispose() {
        parentJob.cancel()
    }

    internal suspend fun activeIndicesSnapshot(): Set<Int> = jobsMutex.withLock { activeJobs.keys.toSet() }

    internal suspend fun succeededIndicesSnapshot(): Set<Int> = jobsMutex.withLock { succeededIndices.toSet() }
}
