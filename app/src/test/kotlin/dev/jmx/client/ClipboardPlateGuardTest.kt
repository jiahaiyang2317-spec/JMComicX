package dev.jmx.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClipboardPlateGuardTest {
    @Before
    fun setUp() {
        ClipboardPlateGuard.resetForTest()
    }

    @Test
    fun extractsJmPrefixInShortTextAndPureSixToSevenDigitsOnlyWhenWholeText() {
        assertEquals("123456", extractClipboardPlateId("JM123456"))
        assertEquals("12345678", extractClipboardPlateId("jm12345678"))
        assertEquals("12345", extractClipboardPlateId("推荐这部JM12345很好看"))
        assertEquals("123456", extractClipboardPlateId("123456"))
        assertEquals("1234567", extractClipboardPlateId("  1234567  "))
    }

    @Test
    fun rejectsUrlsVerificationCodesLongTextAndInvalidDigits() {
        assertNull(extractClipboardPlateId(null))
        assertNull(extractClipboardPlateId("   "))
        assertNull(extractClipboardPlateId("https://example.com/JM123456"))
        assertNull(extractClipboardPlateId("http://example.com/123456"))
        assertNull(extractClipboardPlateId("您的验证码是 123456"))
        assertNull(extractClipboardPlateId("验证码 JM123456"))
        assertNull(extractClipboardPlateId("12345"))
        assertNull(extractClipboardPlateId("12345678"))
        assertNull(extractClipboardPlateId("订单号 123456"))
        assertNull(extractClipboardPlateId("JM123456789"))
        assertNull(extractClipboardPlateId("AJM123456"))
        assertNull(extractClipboardPlateId("a".repeat(201)))
    }

    @Test
    fun guardHandlesColdStartRotationExclusionTimestampAndSelfCopySuppression() {
        // Cold start starts armed.
        assertTrue(ClipboardPlateGuard.consumeCheckPending())
        assertFalse(ClipboardPlateGuard.consumeCheckPending())

        // Config change (rotation) must not re-arm clipboard check.
        ClipboardPlateGuard.onActivityStop(isChangingConfigurations = true)
        assertFalse(ClipboardPlateGuard.consumeCheckPending())

        // Backgrounding without config change re-arms check.
        ClipboardPlateGuard.onActivityStop(isChangingConfigurations = false)
        assertTrue(ClipboardPlateGuard.consumeCheckPending())

        // Unchanged timestamp skips primaryClip inspection.
        assertTrue(ClipboardPlateGuard.shouldInspectClipTimestamp(1000L))
        assertFalse(ClipboardPlateGuard.shouldInspectClipTimestamp(1000L))
        assertTrue(ClipboardPlateGuard.shouldInspectClipTimestamp(2000L))

        // Self-copied plate suppresses prompt even after returning from background.
        ClipboardPlateGuard.markCopiedByApp("123456", timestamp = 3000L)
        assertFalse(ClipboardPlateGuard.shouldInspectClipTimestamp(3000L))
        assertFalse(ClipboardPlateGuard.shouldPrompt("123456"))
        assertTrue(ClipboardPlateGuard.shouldPrompt("654321"))
        ClipboardPlateGuard.markDismissed("654321")
        assertFalse(ClipboardPlateGuard.shouldPrompt("654321"))
    }
}
