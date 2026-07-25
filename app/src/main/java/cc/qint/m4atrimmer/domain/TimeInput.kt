package cc.qint.m4atrimmer.domain

data class TimeInput(
    val hours: String = "00",
    val minutes: String = "32",
    val seconds: String = "00",
)

sealed interface TimeValidation {
    data class Valid(val removeDurationUs: Long, val remainingDurationUs: Long) : TimeValidation
    data class Invalid(val message: String) : TimeValidation
}

object TimeInputValidator {
    private const val MICROS_PER_SECOND = 1_000_000L

    fun validate(input: TimeInput, totalDurationUs: Long?): TimeValidation {
        val hours = input.hours.toLongOrNull()
            ?: return TimeValidation.Invalid("小时必须是非负整数")
        val minutes = input.minutes.toLongOrNull()
            ?: return TimeValidation.Invalid("分钟必须是 0 到 59 的整数")
        val seconds = input.seconds.toLongOrNull()
            ?: return TimeValidation.Invalid("秒必须是 0 到 59 的整数")

        if (hours < 0) return TimeValidation.Invalid("小时不能小于 0")
        if (minutes !in 0..59) return TimeValidation.Invalid("分钟必须在 0 到 59 之间")
        if (seconds !in 0..59) return TimeValidation.Invalid("秒必须在 0 到 59 之间")

        val totalSeconds = try {
            Math.addExact(
                Math.addExact(Math.multiplyExact(hours, 3_600L), Math.multiplyExact(minutes, 60L)),
                seconds,
            )
        } catch (_: ArithmeticException) {
            return TimeValidation.Invalid("输入的时长过大")
        }
        val removeUs = try {
            Math.multiplyExact(totalSeconds, MICROS_PER_SECOND)
        } catch (_: ArithmeticException) {
            return TimeValidation.Invalid("输入的时长过大")
        }

        if (removeUs <= 0L) return TimeValidation.Invalid("删除时长必须大于 0 秒")
        if (totalDurationUs == null) return TimeValidation.Invalid("请先选择 M4A 音频文件")
        if (removeUs >= totalDurationUs) {
            return TimeValidation.Invalid("删除时长必须小于音频总时长")
        }
        return TimeValidation.Valid(removeUs, totalDurationUs - removeUs)
    }
}

fun formatDuration(durationUs: Long): String {
    val totalSeconds = (durationUs.coerceAtLeast(0L) + 500_000L) / 1_000_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

fun estimatedRemainingDuration(totalDurationUs: Long, removeDurationUs: Long): Long =
    (totalDurationUs - removeDurationUs).coerceAtLeast(0L)
