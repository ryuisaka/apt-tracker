package com.naverland.tracker

import com.naverland.tracker.data.backup.BackupFormat
import com.naverland.tracker.data.backup.BackupFormat.HeaderVerdict
import com.naverland.tracker.data.backup.BackupFormat.StartupAction
import com.naverland.tracker.data.backup.BackupSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class BackupFormatTest {

    /** SQLite 파일 머리말을 흉내 냅니다. 사용자 버전은 60번째 바이트부터 4바이트(큰 자리 먼저)입니다. */
    private fun sqliteHeader(userVersion: Int): ByteArray {
        val header = ByteArray(BackupFormat.SQLITE_HEADER_SIZE)
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(header)
        header[60] = (userVersion ushr 24).toByte()
        header[61] = (userVersion ushr 16).toByte()
        header[62] = (userVersion ushr 8).toByte()
        header[63] = userVersion.toByte()
        return header
    }

    private fun inspect(header: ByteArray) =
        BackupFormat.inspectHeader(header, oldestVersion = 4, currentVersion = 8)

    @Test
    fun `gzip 은 앞의 두 바이트로 알아본다`() {
        assertTrue(BackupFormat.isGzip(byteArrayOf(0x1f, 0x8b.toByte(), 0x08)))
        assertFalse(BackupFormat.isGzip(sqliteHeader(6)))
        assertFalse(BackupFormat.isGzip(byteArrayOf(0x1f)))
        assertFalse(BackupFormat.isGzip(ByteArray(0)))
    }

    @Test
    fun `현재 버전과 마이그레이션할 수 있는 예전 버전은 복원할 수 있다`() {
        assertEquals(HeaderVerdict.Restorable(8), inspect(sqliteHeader(8)))
        assertEquals(HeaderVerdict.Restorable(7), inspect(sqliteHeader(7)))
        assertEquals(HeaderVerdict.Restorable(6), inspect(sqliteHeader(6)))
        assertEquals(HeaderVerdict.Restorable(5), inspect(sqliteHeader(5)))
        assertEquals(HeaderVerdict.Restorable(4), inspect(sqliteHeader(4)))
    }

    @Test
    fun `이력을 버리던 시험판 버전은 받지 않는다`() {
        assertEquals(HeaderVerdict.TooOld(3), inspect(sqliteHeader(3)))
        assertEquals(HeaderVerdict.TooOld(1), inspect(sqliteHeader(1)))
    }

    @Test
    fun `더 새 버전의 앱에서 만든 백업은 받지 않는다`() {
        assertEquals(HeaderVerdict.TooNew(9), inspect(sqliteHeader(9)))
        // 256 이상의 버전도 바르게 읽는다(여러 바이트)
        assertEquals(HeaderVerdict.TooNew(300), inspect(sqliteHeader(300)))
    }

    @Test
    fun `SQLite 파일이 아니거나 버전이 없는 파일은 백업이 아니다`() {
        // 버전 0: 이 앱이 한 번도 열지 않은 빈 DB. 받아들이면 "기록 없는 백업"으로 현재 기록만 지워진다.
        assertEquals(HeaderVerdict.NotBackup, inspect(sqliteHeader(0)))
        assertEquals(HeaderVerdict.NotBackup, inspect(sqliteHeader(-1)))
        assertEquals(HeaderVerdict.NotBackup, inspect(ByteArray(BackupFormat.SQLITE_HEADER_SIZE)))
        assertEquals(HeaderVerdict.NotBackup, inspect("날짜,면적,매매\n".toByteArray()))
        // 머리말이 다 들어 있지 않은 잘린 파일
        assertEquals(HeaderVerdict.NotBackup, inspect(sqliteHeader(6).copyOf(50)))
        assertEquals(HeaderVerdict.NotBackup, inspect(ByteArray(0)))
    }

    @Test
    fun `백업 파일 이름에는 만든 시각이 들어간다`() {
        assertEquals(
            "아파트트래커_백업_20261127_0905.db.gz",
            BackupFormat.fileName(LocalDateTime.of(2026, 11, 27, 9, 5, 59))
        )
    }

    @Test
    fun `다시 설치한 직후에는 사본에서 복원한다`() {
        assertEquals(
            StartupAction.RESTORE,
            BackupFormat.startupAction(restoreChecked = false, complexCount = 0, copyExists = true)
        )
    }

    @Test
    fun `한 번 판단한 뒤에는 단지를 모두 지워도 사본에서 되살리지 않는다`() {
        assertEquals(
            StartupAction.NOTHING,
            BackupFormat.startupAction(restoreChecked = true, complexCount = 0, copyExists = true)
        )
    }

    @Test
    fun `기록이 있으면 사본으로 덮어쓰지 않는다`() {
        assertEquals(
            StartupAction.NOTHING,
            BackupFormat.startupAction(restoreChecked = false, complexCount = 2, copyExists = true)
        )
    }

    @Test
    fun `기록은 있는데 사본이 없으면 사본을 만든다`() {
        assertEquals(
            StartupAction.MAKE_COPY,
            BackupFormat.startupAction(restoreChecked = false, complexCount = 2, copyExists = false)
        )
        assertEquals(
            StartupAction.MAKE_COPY,
            BackupFormat.startupAction(restoreChecked = true, complexCount = 1, copyExists = false)
        )
    }

    @Test
    fun `기록도 사본도 없으면 아무것도 하지 않는다`() {
        assertEquals(
            StartupAction.NOTHING,
            BackupFormat.startupAction(restoreChecked = false, complexCount = 0, copyExists = false)
        )
    }

    @Test
    fun `요약은 단지 수와 기록 기간을 보여준다`() {
        val summary = BackupSummary(
            complexCount = 5,
            complexNames = listOf("가", "나", "다", "라", "마"),
            snapshotDays = 120,
            firstDate = "2026-08-01",
            lastDate = "2026-11-27"
        )
        assertEquals("단지 5개 · 기록 120일 (2026-08-01 ~ 2026-11-27)", summary.describe())
        assertEquals("단지 5개 · 기록 120일", summary.describeCounts())
        assertEquals("2026-08-01 ~ 2026-11-27", summary.describePeriod())
        assertEquals("가, 나, 다 외 2개", summary.describeNames())

        val oneDay = summary.copy(complexCount = 1, complexNames = listOf("가"), snapshotDays = 1, firstDate = "2026-11-27")
        assertEquals("단지 1개 · 기록 1일 (2026-11-27)", oneDay.describe())
        assertEquals("가", oneDay.describeNames())

        val empty = BackupSummary(0, emptyList(), 0, null, null)
        assertEquals("관심 단지 없음", empty.describe())
        assertEquals("", empty.describePeriod())
        assertEquals("", empty.describeNames())

        val withCompare = summary.copy(compareSlotCount = 3)
        assertEquals("단지 5개 · 기록 120일 · 단지비교 3개", withCompare.describeCounts())
        assertEquals("단지 5개 · 기록 120일 · 단지비교 3개 (2026-08-01 ~ 2026-11-27)", withCompare.describe())

        val compareOnly = BackupSummary(0, emptyList(), 0, null, null, compareSlotCount = 2)
        assertEquals("관심 단지 없음 · 단지비교 2개", compareOnly.describe())
    }

    @Test
    fun `관심 단지가 없어도 단지 비교 기록이 있으면 사본으로 덮어쓰지 않고 사본이 없으면 만든다`() {
        assertEquals(
            StartupAction.NOTHING,
            BackupFormat.startupAction(
                restoreChecked = false,
                complexCount = 0,
                copyExists = true,
                compareSlotCount = 2
            )
        )
        assertEquals(
            StartupAction.MAKE_COPY,
            BackupFormat.startupAction(
                restoreChecked = false,
                complexCount = 0,
                copyExists = false,
                compareSlotCount = 2
            )
        )
    }
}
