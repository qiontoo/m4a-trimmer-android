package cc.qint.m4atrimmer.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeInputValidatorTest {
    @Test
    fun defaultInputConvertsToThirtyTwoMinutes() {
        val result = TimeInputValidator.validate(TimeInput(), 3_600_000_000L)
        assertTrue(result is TimeValidation.Valid)
        result as TimeValidation.Valid
        assertEquals(1_920_000_000L, result.removeDurationUs)
        assertEquals(1_680_000_000L, result.remainingDurationUs)
    }

    @Test
    fun calculatesExampleRemainingDuration() {
        val total = (58 * 60L + 17L) * 1_000_000L
        val result = TimeInputValidator.validate(TimeInput("00", "32", "00"), total)
        assertEquals(
            TimeValidation.Valid(
                removeDurationUs = 1_920_000_000L,
                remainingDurationUs = (26 * 60L + 17L) * 1_000_000L,
            ),
            result,
        )
    }

    @Test
    fun rejectsMinuteAndSecondOverflow() {
        assertEquals(
            TimeValidation.Invalid("分钟必须在 0 到 59 之间"),
            TimeInputValidator.validate(TimeInput("0", "60", "0"), 10_000_000_000L),
        )
        assertEquals(
            TimeValidation.Invalid("秒必须在 0 到 59 之间"),
            TimeInputValidator.validate(TimeInput("0", "0", "60"), 10_000_000_000L),
        )
    }

    @Test
    fun rejectsZeroAndDeletionAtOrBeyondDuration() {
        assertEquals(
            TimeValidation.Invalid("删除时长必须大于 0 秒"),
            TimeInputValidator.validate(TimeInput("0", "0", "0"), 5_000_000L),
        )
        assertEquals(
            TimeValidation.Invalid("删除时长必须小于音频总时长"),
            TimeInputValidator.validate(TimeInput("0", "0", "5"), 5_000_000L),
        )
        assertEquals(
            TimeValidation.Invalid("删除时长必须小于音频总时长"),
            TimeInputValidator.validate(TimeInput("0", "0", "6"), 5_000_000L),
        )
    }

    @Test
    fun rejectsMissingAndNonNumericValues() {
        assertEquals(
            TimeValidation.Invalid("请先选择 M4A 音频文件"),
            TimeInputValidator.validate(TimeInput("0", "1", "0"), null),
        )
        assertEquals(
            TimeValidation.Invalid("小时必须是非负整数"),
            TimeInputValidator.validate(TimeInput("", "1", "0"), 100_000_000L),
        )
    }
}
