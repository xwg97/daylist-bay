package com.daylist.bay.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ChineseDateRecognizerTest {
    private val now = LocalDateTime.of(2026, 12, 20, 12, 20)

    @Test
    fun matchesAllDateQaPositiveDateTimeCases() {
        val cases = listOf(
            "明天下午3点开组会" to LocalDateTime.of(2026, 12, 21, 15, 0),
            "今天下午三点半" to LocalDateTime.of(2026, 12, 20, 15, 30),
            "下周一上午9点" to LocalDateTime.of(2026, 12, 21, 9, 0),
            "明早八点" to LocalDateTime.of(2026, 12, 21, 8, 0),
            "半小时后看邮件 14:00" to LocalDateTime.of(2026, 12, 20, 14, 0),
            "30分钟后看邮件" to LocalDateTime.of(2026, 12, 20, 12, 50),
            "2027年3月1日 15:00" to LocalDateTime.of(2027, 3, 1, 15, 0),
            // Extra handover regression cases
            "明晚七点" to LocalDateTime.of(2026, 12, 21, 19, 0),
            "19:00—19:30 开会" to LocalDateTime.of(2026, 12, 20, 19, 0),
            "明晚21：00开展12月线上活动" to LocalDateTime.of(2026, 12, 21, 21, 0)
        )
        for ((input, expected) in cases) {
            val res = ChineseDateRecognizer.recognize(input, now)
            assertNotNull("Expected match for: $input", res)
            assertFalse("Expected non-manual for: $input -> $res", res!!.manual)
            assertEquals("DateTime mismatch for: $input", expected, res.dueDateTime)
            assertNull("Expected null dueDate for timed: $input", res.dueDate)
            assertEquals("Title must preserve raw input", input, res.title)
        }
    }

    @Test
    fun matchesAllDateQaPositiveDateOnlyCases() {
        val cases = listOf(
            "明年1月6号交材料" to LocalDate.of(2027, 1, 6),
            "２０２７／１／６提交申请" to LocalDate.of(2027, 1, 6),
            "二〇二七年一月六日交材料" to LocalDate.of(2027, 1, 6),
            "截止2027-01-06（周三）" to LocalDate.of(2027, 1, 6),
            "2027.01.06" to LocalDate.of(2027, 1, 6),
            "12月20日" to LocalDate.of(2026, 12, 20),
            "2月29日" to LocalDate.of(2028, 2, 29),
            "下个月6日" to LocalDate.of(2027, 1, 6)
        )
        for ((input, expected) in cases) {
            val res = ChineseDateRecognizer.recognize(input, now)
            assertNotNull("Expected match for: $input", res)
            assertFalse("Expected non-manual for: $input -> $res", res!!.manual)
            assertEquals("Date mismatch for: $input", expected, res.dueDate)
            assertNull("Expected null dueDateTime for date-only: $input", res.dueDateTime)
            assertEquals(input, res.title)
        }
    }

    @Test
    fun warnsOnAmbiguousOrPastCases() {
        val manualCases = listOf(
            "2027年",
            "2027年1月",
            "明天或后天",
            "2027年2月29日",
            "今天9点",
            "明天25:00"
        )
        for (input in manualCases) {
            val res = ChineseDateRecognizer.recognize(input, now)
            assertNotNull("Expected manual warning for: $input", res)
            assertTrue("Expected manual=true for: $input -> $res", res!!.manual)
        }
    }

    @Test
    fun ignoresNonDates() {
        val ignored = listOf(
            "浓度 10-20 mg/L",
            "整理2020-2025数据",
            "研究三点要求",
            "https://example.com/2026/12/20",
            "整理资料"
        )
        for (input in ignored) {
            val res = ChineseDateRecognizer.recognize(input, now)
            assertNull("Expected null for: $input -> $res", res)
        }
    }
}
