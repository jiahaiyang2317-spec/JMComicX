package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentFailureHintTest {

    @Test
    fun duplicateCommentErrors_appendHelpfulHint() {
        val simplified = formatCommentFailureMessage("请勿短时间重复留言")
        assertTrue(simplified.startsWith("请勿短时间重复留言"))
        assertTrue(simplified.contains("共享代理节点"))

        val traditional = formatCommentFailureMessage("請勿短時間重複留言")
        assertTrue(traditional.startsWith("請勿短時間重複留言"))
        assertTrue(traditional.contains("刷新确认"))
    }

    @Test
    fun nonDuplicateErrors_passThroughUnchanged() {
        assertEquals("网络超时", formatCommentFailureMessage(" 网络超时 "))
        assertEquals("发表失败，请稍后重试", formatCommentFailureMessage("   "))
    }
}
