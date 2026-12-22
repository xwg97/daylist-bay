package com.daylist.bay.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class SharedAndChecklistTest {
    @Test
    fun parseSharedTextExtractsTitleDateAndPreservesBody() {
        val now = LocalDateTime.of(2026, 12, 22, 10, 0)
        val raw = "【通知】明天下午3点开组会\n请携带本周实验记录与PPT"
        val draft = ChineseDateRecognizer.parseSharedText(raw, now)
        assertTrue(draft.title.contains("开组会"))
        assertTrue(draft.body.contains("实验记录"))
        assertNotNull(draft.recognized?.dueDateTime)
        assertEquals(15, draft.recognized?.dueDateTime?.hour)
    }

    @Test
    fun checklistParseToggleAndAppendPreservePlainText() {
        val body = "备注行\n- [ ] 准备汇报\n- [x] 核对数据\n☐ 导出文档"
        val items = ChecklistHelper.parse(body)
        assertEquals(3, items.size)
        assertFalse(items[0].checked)
        assertTrue(items[1].checked)
        assertFalse(items[2].checked)

        val toggled1 = ChecklistHelper.toggleLine(body, items[0].lineIndex)
        assertTrue(ChecklistHelper.parse(toggled1)[0].checked)

        val toggled3 = ChecklistHelper.toggleLine(toggled1, items[2].lineIndex)
        assertTrue(ChecklistHelper.parse(toggled3)[2].checked)
        assertTrue(toggled3.contains("☑ 导出文档"))

        val appended = ChecklistHelper.appendItem(toggled3, "发邮件")
        assertEquals(4, ChecklistHelper.parse(appended).size)
    }
}
