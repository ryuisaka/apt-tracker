package com.naverland.tracker

import com.naverland.tracker.util.DailySchedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** "매일 HH:mm" 자동 동기화의 다음 실행·직전 예정 시각 계산 검증. */
class DailyScheduleTest {

    private val seoul = ZoneId.of("Asia/Seoul")

    private fun at(day: Int, hour: Int, minute: Int, second: Int = 0, nano: Int = 0): ZonedDateTime =
        ZonedDateTime.of(2026, 11, day, hour, minute, second, nano, seoul)

    private fun millis(time: ZonedDateTime) = time.toInstant().toEpochMilli()

    @Test
    fun nextRun_isExactlyOnTheMinute() {
        // 밀리초 아래가 남아 있는 시각에서 계산해도 정확히 09:00:00.000 이어야 함
        // (예전 계산은 08:59:59.999 가 되어 화면에 08:59 로 표시됨)
        val next = DailySchedule.nextRunMillis(9, 0, at(27, 9, 21, 30, 123_456_789))

        assertEquals(millis(at(28, 9, 0)), next)
        assertEquals(0L, next % 60_000L)
    }

    @Test
    fun nextRun_isLaterTodayWhenTimeHasNotPassed() {
        assertEquals(millis(at(27, 9, 0)), DailySchedule.nextRunMillis(9, 0, at(27, 8, 59, 59, 999_000_000)))
        assertEquals(millis(at(27, 21, 30)), DailySchedule.nextRunMillis(21, 30, at(27, 9, 0)))
    }

    @Test
    fun nextRun_movesToTomorrowAtTheScheduledInstant() {
        // 알람이 정각에 울려 다음 알람을 걸 때, 같은 시각을 다시 잡지 않고 다음 날로 넘어가야 함
        assertEquals(millis(at(28, 9, 0)), DailySchedule.nextRunMillis(9, 0, at(27, 9, 0)))
        assertEquals(millis(at(28, 9, 0)), DailySchedule.nextRunMillis(9, 0, at(27, 9, 0, 0, 1)))
    }

    @Test
    fun mostRecentRun_isTodayOnceTheTimeHasPassedOtherwiseYesterday() {
        assertEquals(millis(at(27, 9, 0)), DailySchedule.mostRecentRunMillis(9, 0, at(27, 9, 21)))
        assertEquals(millis(at(27, 9, 0)), DailySchedule.mostRecentRunMillis(9, 0, at(27, 9, 0)))
        assertEquals(millis(at(26, 9, 0)), DailySchedule.mostRecentRunMillis(9, 0, at(27, 8, 59, 59)))
    }

    @Test
    fun outOfRangeTime_isClamped() {
        assertEquals(millis(at(27, 23, 59)), DailySchedule.nextRunMillis(99, 99, at(27, 9, 0)))
        assertEquals(millis(at(28, 0, 0)), DailySchedule.nextRunMillis(-1, -5, at(27, 9, 0)))
    }
}
