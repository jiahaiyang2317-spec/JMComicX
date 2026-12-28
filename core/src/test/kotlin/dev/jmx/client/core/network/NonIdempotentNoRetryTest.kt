package dev.jmx.client.core.network

import dev.jmx.client.core.protocol.ApiRoute
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NonIdempotentNoRetryTest {

    private class RecordingCallFactory : Call.Factory {
        val captured = mutableListOf<Request>()
        override fun newCall(request: Request): Call {
            captured += request
            return object : Call {
                override fun request(): Request = request
                override fun execute(): Response = throw UnsupportedOperationException()
                override fun enqueue(responseCallback: Callback) = throw UnsupportedOperationException()
                override fun cancel() = Unit
                override fun isExecuted(): Boolean = false
                override fun isCanceled(): Boolean = false
                override fun timeout(): Timeout = Timeout.NONE
                override fun clone(): Call = this
            }
        }
    }

    @Test
    fun isNonIdempotentWrite_blocksCommentDailyCheckFavoriteAndHeaderOnly() {
        assertTrue(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.Comment)))
        assertTrue(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.DailyCheck)))
        assertTrue(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.FavoriteAction)))
        assertTrue(
            JmxHttpClient.isNonIdempotentWrite(
                apiRequest(ApiRoute.Setting) { header(JmxHttpClient.HEADER_NO_RETRY, "1") },
            ),
        )
        // POST login and GET reads must remain unaffected.
        assertFalse(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.Login)))
        assertFalse(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.Search)))
        assertFalse(JmxHttpClient.isNonIdempotentWrite(apiRequest(ApiRoute.Forum)))
    }

    @Test
    fun callFactory_routesTaggedRequestToNoRetryClientAndStripsPrivateHeader() {
        val defaultFactory = RecordingCallFactory()
        val noRetryFactory = RecordingCallFactory()
        val router = NoRetryStripCallFactory(defaultFactory, noRetryFactory)

        val commentReq = Request.Builder()
            .url("https://example.com/comment")
            .header(JmxHttpClient.HEADER_NO_RETRY, "1")
            .build()
        router.newCall(commentReq)

        assertEquals(0, defaultFactory.captured.size)
        assertEquals(1, noRetryFactory.captured.size)
        assertNull(noRetryFactory.captured.first().header(JmxHttpClient.HEADER_NO_RETRY))

        val loginReq = Request.Builder()
            .url("https://example.com/login")
            .build()
        router.newCall(loginReq)

        assertEquals(1, defaultFactory.captured.size)
        assertEquals(1, noRetryFactory.captured.size)
    }
}
