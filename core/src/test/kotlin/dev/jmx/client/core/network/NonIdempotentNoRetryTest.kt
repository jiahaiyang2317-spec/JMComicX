package dev.jmx.client.core.network

import dev.jmx.client.core.protocol.ApiRoute
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NonIdempotentNoRetryTest {

    private class RecordingCallFactory : Call.Factory {
        private val backing = OkHttpClient()
        val captured = mutableListOf<Request>()
        override fun newCall(request: Request): Call {
            captured += request
            return backing.newCall(request)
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
