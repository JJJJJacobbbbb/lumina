package com.genui.learn.feature.chat

import com.genui.learn.core.data.MessageEntity
import com.genui.learn.core.genui.GenUiSystemPrompt
import com.genui.learn.core.llm.LlmImagePart
import com.genui.learn.core.llm.LlmMessage
import com.genui.learn.core.llm.LlmRole
import org.junit.Assert.*
import org.junit.Test

class ContextWindowManagerTest {

    private fun msg(
        id: String,
        role: String,
        content: String,
        status: String = "COMPLETED",
        attachments: String = "[]",
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        role = role,
        content = content,
        attachmentHashesJson = attachments,
        status = status,
        createdAt = 1L,
        updatedAt = 1L,
    )

    @Test
    fun sanitizeFiltersEmptyFailedOrStoppedAssistantMessages() {
        val input = listOf(
            msg("u1", "USER", "解释傅里叶变换"),
            msg("a1", "ASSISTANT", "", status = "ERROR"),
            msg("a2", "ASSISTANT", "   ", status = "STOPPED"),
            msg("a3", "ASSISTANT", "", status = "STREAMING"),
            msg("a4", "ASSISTANT", "傅里叶变换将时域信号分解为频域分量。", status = "STOPPED"),
            msg("u2", "USER", "", attachments = "[\"abc123\"]"),
        )
        val out = ContextWindowManager.sanitizeForLlm(input)
        assertEquals(listOf("u1", "a4", "u2"), out.map { it.id })
    }

    @Test
    fun sliceAfterSummaryAnchorSlicesCorrectlyAndInvalidatesStaleAnchor() {
        val list = listOf(
            msg("m1", "USER", "q1"),
            msg("m2", "ASSISTANT", "a1"),
            msg("m3", "USER", "q2"),
            msg("m4", "ASSISTANT", "a2"),
        )

        val valid = ContextWindowManager.sliceAfterSummaryAnchor(list, "已有摘要", "m2")
        assertEquals("已有摘要", valid.activeSummary)
        assertEquals(listOf("m3", "m4"), valid.recentMessages.map { it.id })

        val stale = ContextWindowManager.sliceAfterSummaryAnchor(list, "过期摘要", "deleted_id")
        assertEquals("", stale.activeSummary)
        assertEquals(4, stale.recentMessages.size)
    }

    @Test
    fun normalizeRoleAlternationMergesConsecutiveSameRoleAndDropsLeadingAssistant() {
        val img1 = LlmImagePart("image/jpeg", "AAA")
        val img2 = LlmImagePart("image/jpeg", "BBB")
        val input = listOf(
            LlmMessage(LlmRole.ASSISTANT, "orphan leading assistant"),
            LlmMessage(LlmRole.USER, "first", listOf(img1)),
            LlmMessage(LlmRole.USER, "second", listOf(img2)),
            LlmMessage(LlmRole.ASSISTANT, "reply1"),
            LlmMessage(LlmRole.ASSISTANT, "reply2"),
            LlmMessage(LlmRole.USER, "final"),
        )
        val normalized = ContextWindowManager.normalizeRoleAlternation(input)
        assertEquals(3, normalized.size)
        assertEquals(LlmRole.USER, normalized[0].role)
        assertEquals("first\n\nsecond", normalized[0].text)
        assertEquals(2, normalized[0].images.size)
        assertEquals(LlmRole.ASSISTANT, normalized[1].role)
        assertEquals("reply1\n\nreply2", normalized[1].text)
        assertEquals(LlmRole.USER, normalized[2].role)
        assertEquals("final", normalized[2].text)
    }

    @Test
    fun selectMessagesToCompactPreservesLatestFourUserTurns() {
        val history = mutableListOf<MessageEntity>()
        for (i in 1..6) {
            history.add(msg("u$i", "USER", "问题 $i"))
            history.add(msg("a$i", "ASSISTANT", "回答 $i"))
        }
        val slice = ContextWindowManager.selectMessagesToCompact(
            allMessages = history,
            summaryText = "",
            summaryUpToMsgId = null,
            keepRecentTurns = 4,
            minMessagesAfterAnchor = 6,
        )
        assertNotNull(slice)
        // Turns 1..2 summarized (u1, a1, u2, a2); turns 3..6 (8 msgs) kept verbatim
        assertEquals(listOf("u1", "a1", "u2", "a2"), slice!!.messagesToSummarize.map { it.id })
        assertEquals("a2", slice.newAnchorMsgId)
        assertEquals(8, slice.keptRecentCount)
    }

    @Test
    fun systemPromptSplitKeepsStaticPrefixImmutableAcrossMemories() {
        val (prefixA, suffixA) = GenUiSystemPrompt.splitForCaching(null, emptyList())
        val (prefixB, suffixB) = GenUiSystemPrompt.splitForCaching(
            userCustomPrompt = "自定义风格",
            userMemories = listOf("正在备考信号与系统", "偏好先讲物理直觉"),
        )
        assertEquals(prefixA, prefixB)
        assertFalse(suffixA.contains("<user_profile>"))
        assertTrue(suffixB.contains("<user_profile>"))
        assertTrue(suffixB.contains("正在备考信号与系统"))
        assertTrue(prefixA.contains("--ui-surface-subtle"))
        assertTrue(prefixA.contains("idx = r * cols + c"))
    }
}
