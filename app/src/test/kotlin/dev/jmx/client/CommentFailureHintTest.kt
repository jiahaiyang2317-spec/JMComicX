package dev.jmx.client

import dev.jmx.client.core.api.CommentItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentFailureHintTest {

    @Test
    fun rateLimitDetectionAndInlineHint_areCompactAndDraftFriendly() {
        assertTrue(isCommentRateLimitMessage("请勿短时间重复留言"))
        assertTrue(isCommentRateLimitMessage("請勿連續留言"))
        assertTrue(isCommentRateLimitMessage("操作过快，请稍后再试"))
        assertFalse(isCommentRateLimitMessage("网络超时"))

        val simplified = formatCommentInlineHint("请勿短时间重复留言")
        assertTrue(simplified.startsWith("请勿短时间重复留言"))
        assertTrue(simplified.contains("已保留草稿"))
        assertFalse(simplified.contains('\n'))

        val withHttpCode = formatCommentInlineHint("請勿短時間重複留言", statusCode = 429)
        assertEquals("[429] 請勿短時間重複留言（已保留草稿，请稍候再试）", withHttpCode)
    }

    @Test
    fun nonDuplicateErrors_passThroughConcisely() {
        assertEquals("网络超时", formatCommentFailureMessage(" 网络超时 "))
        assertEquals("[500] 服务异常", formatCommentInlineHint("服务异常", statusCode = 500))
        assertEquals("发表失败，请稍后重试", formatCommentFailureMessage("   "))
    }

    @Test
    fun hasNewMatchingComment_ignoresExistingDuplicatesAndScopesReplies() {
        val oldTop = CommentItem("c1", "u1", "a", "好耶", "now", 0, emptyList())
        val newTop = CommentItem("c2", "u2", "b", "好耶", "now", 0, emptyList())
        val prevTopIds = collectCommentIds(listOf(oldTop), targetCommentId = null)
        assertFalse(hasNewMatchingComment(prevTopIds, listOf(oldTop), "好耶"))
        assertTrue(hasNewMatchingComment(prevTopIds, listOf(newTop, oldTop), "好耶"))

        val oldReply = CommentItem("r1", "u1", "a", "收到", "now", 0, emptyList())
        val newReply = CommentItem("r2", "u2", "b", "收到", "now", 0, emptyList())
        val parentBefore = CommentItem("p1", "u0", "p", "主楼", "now", 0, listOf(oldReply))
        val parentAfter = CommentItem("p1", "u0", "p", "主楼", "now", 0, listOf(oldReply, newReply))
        val otherParent = CommentItem("p2", "u9", "q", "他楼", "now", 0, listOf(newReply))

        val prevReplyIds = collectCommentIds(listOf(parentBefore), targetCommentId = "p1")
        assertFalse(hasNewMatchingComment(prevReplyIds, listOf(parentBefore), "收到", targetCommentId = "p1"))
        assertFalse(hasNewMatchingComment(prevReplyIds, listOf(parentBefore, otherParent), "收到", targetCommentId = "p1"))
        assertTrue(hasNewMatchingComment(prevReplyIds, listOf(parentAfter), "收到", targetCommentId = "p1"))
    }
}
