package com.naverland.tracker.util

import java.time.ZonedDateTime

/**
 * "매일 HH:mm" 자동 동기화의 시각 계산. 기준 시간대는 [now] 에 담긴 시간대(기본값: 기기 시간대)입니다.
 *
 * 예정 시각은 "지금 + 남은 시간"으로 더해서 구하지 않고 그 시각 자체를 돌려줍니다.
 * (남은 시간을 밀리초로 자른 뒤 다시 더하면 1ms 모자란 08:59:59.999 가 되어,
 *  화면의 "다음 실행"이 1분 이르게 보이고 알람도 그만큼 이르게 걸립니다.)
 */
object DailySchedule {

    /** [now] 보다 뒤에 오는 가장 가까운 예정 시각(epoch millis). 지금이 정확히 예정 시각이면 다음 날입니다. */
    fun nextRunMillis(hour: Int, minute: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
        var next = atTime(now, hour, minute)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }

    /**
     * [now] 또는 그 이전의 가장 최근 예정 시각(epoch millis).
     * 자동 동기화가 "가장 최근에 실행됐어야 하는" 시각으로, 그 뒤에 이미 수집했는지 판단하는 기준입니다.
     */
    fun mostRecentRunMillis(hour: Int, minute: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
        var recent = atTime(now, hour, minute)
        if (recent.isAfter(now)) recent = recent.minusDays(1)
        return recent.toInstant().toEpochMilli()
    }

    private fun atTime(day: ZonedDateTime, hour: Int, minute: Int): ZonedDateTime =
        day.withHour(hour.coerceIn(0, 23))
            .withMinute(minute.coerceIn(0, 59))
            .withSecond(0)
            .withNano(0)
}
