package com.naverland.tracker.data.backup

import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** 백업을 만들거나 읽지 못한 이유를 사용자에게 그대로 보여줄 수 있는 문장으로 담습니다. */
class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** 백업(또는 현재 기록)에 무엇이 들어 있는지 요약 */
data class BackupSummary(
    val complexCount: Int,
    val complexNames: List<String>,
    val snapshotDays: Int,
    val firstDate: String?,
    val lastDate: String?,
    val compareSlotCount: Int = 0
) {
    /** 예: "단지 2개 · 기록 120일" 또는 "단지 2개 · 기록 120일 · 단지비교 3개" */
    fun describeCounts(): String {
        val base = if (complexCount == 0) "관심 단지 없음" else "단지 ${complexCount}개 · 기록 ${snapshotDays}일"
        return if (compareSlotCount > 0) "$base · 단지비교 ${compareSlotCount}개" else base
    }

    /** 예: "2026-08-01 ~ 2026-11-27". 기록이 없으면 빈 문자열 */
    fun describePeriod(): String = when {
        complexCount == 0 || firstDate == null || lastDate == null -> ""
        firstDate == lastDate -> firstDate
        else -> "$firstDate ~ $lastDate"
    }

    /** 예: "단지 2개 · 기록 120일 (2026-08-01 ~ 2026-11-27)" */
    fun describe(): String {
        val period = describePeriod()
        return if (period.isEmpty()) describeCounts() else "${describeCounts()} ($period)"
    }

    /** 예: "가단지, 나단지 외 3개" */
    fun describeNames(limit: Int = 3): String {
        if (complexNames.isEmpty()) return ""
        val shown = complexNames.take(limit).joinToString(", ")
        val rest = complexNames.size - limit
        return if (rest > 0) "$shown 외 ${rest}개" else shown
    }
}

/**
 * 백업 파일의 형식에 관한 판단만 모은 순수 함수들.
 *
 * 백업 파일은 앱 DB(SQLite 파일)를 통째로 gzip 으로 압축한 것입니다.
 * 압축하지 않은 SQLite 파일도 그대로 받습니다.
 */
object BackupFormat {
    const val MIME_TYPE = "application/gzip"

    /** SQLite 파일 머리말 길이. 사용자 버전(Room 스키마 버전)이 이 안에 들어 있습니다. */
    const val SQLITE_HEADER_SIZE = 100

    private const val USER_VERSION_OFFSET = 60
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")

    fun fileName(now: LocalDateTime): String = "아파트트래커_백업_${now.format(FILE_STAMP)}.db.gz"

    fun isGzip(head: ByteArray): Boolean =
        head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()

    sealed interface HeaderVerdict {
        /** SQLite 파일이 아니거나, 이 앱이 만든 적 없는 빈 DB */
        object NotBackup : HeaderVerdict

        /** 이력을 보존하지 않던 시험판 스키마 */
        data class TooOld(val version: Int) : HeaderVerdict

        /** 지금 설치된 앱보다 새 버전의 앱에서 만든 백업 */
        data class TooNew(val version: Int) : HeaderVerdict

        data class Restorable(val version: Int) : HeaderVerdict
    }

    /**
     * 압축을 푼 파일의 앞부분([header], [SQLITE_HEADER_SIZE] 바이트 이상)만 보고 복원할 수 있는 백업인지 가립니다.
     *
     * @param oldestVersion 마이그레이션으로 올릴 수 있는 가장 오래된 스키마 버전
     * @param currentVersion 지금 앱의 스키마 버전
     */
    fun inspectHeader(header: ByteArray, oldestVersion: Int, currentVersion: Int): HeaderVerdict {
        if (header.size < SQLITE_HEADER_SIZE) return HeaderVerdict.NotBackup
        if (!SQLITE_MAGIC.indices.all { header[it] == SQLITE_MAGIC[it] }) return HeaderVerdict.NotBackup

        var version = 0
        for (i in 0 until 4) {
            version = (version shl 8) or (header[USER_VERSION_OFFSET + i].toInt() and 0xff)
        }
        return when {
            version <= 0 -> HeaderVerdict.NotBackup
            version < oldestVersion -> HeaderVerdict.TooOld(version)
            version > currentVersion -> HeaderVerdict.TooNew(version)
            else -> HeaderVerdict.Restorable(version)
        }
    }

    /** 앱을 켰을 때 자동 백업용 사본으로 할 일 */
    enum class StartupAction {
        /** 기록이 비어 있고 사본이 있다 → 다시 설치했거나 기기를 옮긴 직후이므로 사본에서 복원 */
        RESTORE,

        /** 기록은 있는데 사본이 없다 → 사본을 만들어 둠 */
        MAKE_COPY,

        NOTHING
    }

    /**
     * @param restoreChecked 이 설치본에서 사본 복원 여부를 이미 한 번 판단했는지.
     *   한 번 판단한 뒤에는, 사용자가 단지를 모두 지워 기록이 비어도 사본에서 되살리지 않습니다.
     */
    fun startupAction(
        restoreChecked: Boolean,
        complexCount: Int,
        copyExists: Boolean,
        compareSlotCount: Int = 0
    ): StartupAction {
        val hasRecords = complexCount > 0 || compareSlotCount > 0
        return when {
            hasRecords && !copyExists -> StartupAction.MAKE_COPY
            !hasRecords && copyExists && !restoreChecked -> StartupAction.RESTORE
            else -> StartupAction.NOTHING
        }
    }
}
