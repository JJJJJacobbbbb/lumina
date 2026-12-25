package com.genui.learn.feature.chat

import org.junit.Assert.*
import org.junit.Test

class LongTermMemoryExtractorTest {

    @Test
    fun parseOpsHandlesMarkdownFencesAndMixedActions() {
        val raw = """
            ```json
            [
              {"action": "ADD", "content": "电子信息工程专业，正在学习数字信号处理"},
              {"action": "UPDATE", "id": "mem-1", "content": "偏好先讲物理直觉，再给简洁公式推导"},
              {"action": "NONE", "content": "should be ignored"},
              {"action": "UPDATE", "id": "", "content": "missing id ignored"}
            ]
            ```
        """.trimIndent()

        val ops = LongTermMemoryExtractor.parseOps(raw)
        assertEquals(2, ops.size)
        assertEquals(MemoryOp.Add("电子信息工程专业，正在学习数字信号处理"), ops[0])
        assertEquals(MemoryOp.Update("mem-1", "偏好先讲物理直觉，再给简洁公式推导"), ops[1])
    }

    @Test
    fun parseOpsReturnsEmptyOnEmptyArrayOrGarbage() {
        assertTrue(LongTermMemoryExtractor.parseOps("[]").isEmpty())
        assertTrue(LongTermMemoryExtractor.parseOps("无需更新").isEmpty())
        assertTrue(LongTermMemoryExtractor.parseOps("```json\n[]\n```").isEmpty())
    }
}
