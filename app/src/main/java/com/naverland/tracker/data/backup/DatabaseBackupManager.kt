package com.naverland.tracker.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.naverland.tracker.data.local.AppDatabase
import com.naverland.tracker.data.local.dao.ComplexDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** 휴대폰 자동 백업에 실리는 압축 사본의 상태 */
data class AutoBackupState(
    val copyExists: Boolean = false,
    val updatedAtMillis: Long = 0L,
    val sizeBytes: Long = 0L,
    /** 압축해도 자동 백업 한도를 넘어 사본을 두지 않은 상태 */
    val tooLarge: Boolean = false
)

/**
 * 기록(DB) 전체를 백업 파일로 만들고, 백업 파일에서 다시 불러옵니다.
 *
 * - 만들기: DB 파일을 그대로 복사해 gzip 으로 압축합니다.
 * - 불러오기: 받은 파일을 별도의 DB 로 열어(예전 버전이면 마이그레이션까지 거쳐) 검증한 뒤,
 *   한 트랜잭션 안에서 현재 기록을 지우고 옮겨 담습니다. 중간에 실패하면 현재 기록은 그대로 남습니다.
 *
 * 같은 형식의 사본을 `files/auto_backup/` 에 두어 Android 자동 백업이 DB 대신 이 사본을 가져가게 합니다.
 * (자동 백업은 앱당 25MB 까지인데, 압축하면 DB 원본의 몇 분의 일 크기입니다.)
 */
class DatabaseBackupManager(
    context: Context,
    private val database: AppDatabase
) {
    private val context = context.applicationContext

    // 불러올 백업을 풀어 둔 임시 DB 는 하나뿐이므로, 그것을 다루는 작업은 한 번에 하나만 합니다.
    private val stagingMutex = Mutex()

    private val autoBackupFile = File(File(this.context.filesDir, AUTO_BACKUP_DIR), AUTO_BACKUP_FILE)
    private val autoBackupTempFile = File(this.context.noBackupFilesDir, "auto_backup.tmp")
    private val tooLargeMarker = File(this.context.noBackupFilesDir, "auto_backup_too_large")
    private val restoreCheckedMarker = File(this.context.noBackupFilesDir, "auto_restore_checked")

    private val _autoBackupState = MutableStateFlow(readAutoBackupState())
    val autoBackupState: StateFlow<AutoBackupState> = _autoBackupState.asStateFlow()

    val hasAutoBackupCopy: Boolean get() = autoBackupFile.isFile

    /** 이 설치본에서 "사본으로 복원할지"를 이미 판단했는지. 자동 백업·기기 이전으로 옮겨지지 않는 곳에 둡니다. */
    var isAutoRestoreChecked: Boolean
        get() = restoreCheckedMarker.exists()
        set(value) {
            if (value) restoreCheckedMarker.createNewFile() else restoreCheckedMarker.delete()
        }

    // --- 만들기 ---

    /** 내보낼 백업을 잠시 담아 둘 파일. 다 쓴 뒤 호출한 쪽에서 지웁니다. */
    fun newExportTempFile(): File {
        val dir = File(context.cacheDir, "backup_export").apply { mkdirs() }
        return File(dir, "export_${System.nanoTime()}.db.gz")
    }

    /**
     * 현재 기록 전체를 [target] 에 백업 파일로 씁니다.
     * 쓰는 동안 기록이 바뀌면 안 되므로, 호출하는 쪽에서 동기화·삭제와 겹치지 않게 막아야 합니다.
     */
    suspend fun createBackupFile(target: File): BackupSummary = withContext(Dispatchers.IO) {
        val plain = File(context.cacheDir, "backup_snapshot_${System.nanoTime()}.db")
        try {
            snapshotDatabaseTo(plain)
            verifySqliteFile(plain, "백업을 만들지 못했습니다. 기록 파일을 읽는 중 문제가 생겼습니다.")
            plain.inputStream().use { input ->
                FileOutputStream(target).use { fileOut ->
                    val gzip = GZIPOutputStream(fileOut, COPY_BUFFER_SIZE)
                    try {
                        input.copyTo(gzip, COPY_BUFFER_SIZE)
                        gzip.finish()
                        // 이름을 바꿔 끼우기 전에 내용이 저장 장치에 내려가 있게 합니다.
                        fileOut.fd.sync()
                    } finally {
                        gzip.close()
                    }
                }
            }
            summarize(database.complexDao())
        } finally {
            deleteWithSidecars(plain)
        }
    }

    /**
     * 자동 백업에 실릴 사본을 지금 기록으로 다시 만듭니다.
     * 사본은 부가 기능이므로 실패해도 예외를 던지지 않습니다(동기화가 사본 때문에 실패하면 안 됨).
     */
    suspend fun refreshAutoBackupCopy() {
        try {
            createBackupFile(autoBackupTempFile)
            if (autoBackupTempFile.length() > AUTO_BACKUP_MAX_BYTES) {
                // 한도를 넘는 사본을 두면 설정까지 포함해 자동 백업 전체가 중단되므로 두지 않습니다.
                autoBackupTempFile.delete()
                autoBackupFile.delete()
                tooLargeMarker.createNewFile()
            } else {
                autoBackupFile.parentFile?.mkdirs()
                if (!autoBackupTempFile.renameTo(autoBackupFile)) {
                    autoBackupTempFile.copyTo(autoBackupFile, overwrite = true)
                    autoBackupTempFile.delete()
                }
                tooLargeMarker.delete()
            }
        } catch (e: CancellationException) {
            autoBackupTempFile.delete()
            throw e
        } catch (e: Exception) {
            autoBackupTempFile.delete()
            Log.w(TAG, "자동 백업용 사본을 만들지 못했습니다", e)
        }
        _autoBackupState.value = readAutoBackupState()
    }

    private fun readAutoBackupState(): AutoBackupState {
        val exists = autoBackupFile.isFile
        return AutoBackupState(
            copyExists = exists,
            updatedAtMillis = if (exists) autoBackupFile.lastModified() else 0L,
            sizeBytes = if (exists) autoBackupFile.length() else 0L,
            tooLarge = !exists && tooLargeMarker.exists()
        )
    }

    /**
     * 기록이 모두 담긴 상태의 DB 파일을 [target] 으로 복사합니다.
     * Room 은 최근에 쓴 내용을 별도의 로그 파일(WAL)에 두므로, 먼저 그것을 본 파일에 합친 뒤 복사하고,
     * 복사하는 사이에 새로 쓰인 것이 없는지 확인합니다.
     */
    private fun snapshotDatabaseTo(target: File) {
        val dbFile = context.getDatabasePath(AppDatabase.DATABASE_NAME)
        val walFile = File(dbFile.path + "-wal")
        val db = database.openHelper.writableDatabase

        repeat(SNAPSHOT_ATTEMPTS) { attempt ->
            if (attempt > 0) Thread.sleep(SNAPSHOT_RETRY_DELAY_MS)
            if (!mergeWriteAheadLog(db)) return@repeat
            dbFile.copyTo(target, overwrite = true)
            if (!walFile.exists() || walFile.length() == 0L) return
        }
        throw BackupException("기록을 쓰고 있어 백업을 만들지 못했습니다. 잠시 후 다시 시도하세요.")
    }

    /** @return 로그의 내용이 모두 본 파일에 합쳐졌으면 true (다른 곳에서 읽는 중이라 못 합쳤으면 false) */
    private fun mergeWriteAheadLog(db: SupportSQLiteDatabase): Boolean {
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
            // 결과: (busy, log, checkpointed). WAL 을 쓰지 않는 기기에서는 (0, -1, -1).
            return cursor.moveToFirst() && cursor.getInt(0) == 0
        }
    }

    // --- 불러오기 ---

    /**
     * [input] 의 백업을 임시 DB 로 풀어 복원할 수 있는지 확인하고, 들어 있는 내용을 요약해 돌려줍니다.
     * 현재 기록은 건드리지 않습니다. 이어서 [applyStaged] 로 복원하거나 [discardStaged] 로 버립니다.
     *
     * @throws BackupException 백업 파일이 아니거나, 손상되었거나, 이 앱 버전으로 읽을 수 없을 때
     */
    suspend fun stage(input: InputStream): BackupSummary = withContext(Dispatchers.IO) {
        stagingMutex.withLock {
            deleteStagedFiles()
            try {
                val file = stagedFile()
                file.parentFile?.mkdirs()
                unpack(input, file)
                checkHeader(file)
                verifySqliteFile(file, NOT_A_BACKUP_MESSAGE)
                readStaged { dao -> summarize(dao) }
            } catch (e: Exception) {
                deleteStagedFiles()
                throw e.asBackupFailure(NOT_A_BACKUP_MESSAGE)
            }
        }
    }

    /** 자동 백업으로 돌아온 사본을 [stage] 합니다. */
    suspend fun stageAutoBackupCopy(): BackupSummary =
        autoBackupFile.inputStream().use { stage(it) }

    /**
     * [stage] 해 둔 백업으로 현재 기록을 통째로 바꿉니다.
     * 지우기와 옮겨 담기가 한 트랜잭션이므로, 실패하면 현재 기록이 그대로 남습니다.
     * 호출하는 쪽에서 동기화·삭제와 겹치지 않게 막아야 합니다.
     */
    suspend fun applyStaged(): BackupSummary = withContext(Dispatchers.IO) {
        stagingMutex.withLock {
            if (!stagedFile().isFile) throw BackupException("복원할 백업 파일을 다시 선택하세요.")
            try {
                readStaged { source ->
                    val target = database.complexDao()
                    database.withTransaction {
                        target.deleteEverything()
                        copyAll(source, target)
                    }
                    summarize(target)
                }
            } catch (e: Exception) {
                throw e.asBackupFailure("복원하지 못했습니다. 기존 기록은 그대로입니다.")
            } finally {
                deleteStagedFiles()
            }
        }
    }

    suspend fun discardStaged() = withContext(Dispatchers.IO) {
        stagingMutex.withLock { deleteStagedFiles() }
    }

    private fun stagedFile(): File = context.getDatabasePath(STAGED_DB_NAME)

    private fun deleteStagedFiles() {
        context.deleteDatabase(STAGED_DB_NAME)
    }

    /** 압축 파일이면 풀어서, 아니면 그대로 [target] 에 씁니다. */
    private fun unpack(input: InputStream, target: File) {
        val buffered = BufferedInputStream(input, COPY_BUFFER_SIZE)
        buffered.mark(2)
        val head = ByteArray(2)
        val headLength = buffered.readNBytesCompat(head)
        buffered.reset()

        val source: InputStream =
            if (BackupFormat.isGzip(head.copyOf(headLength))) GZIPInputStream(buffered, COPY_BUFFER_SIZE) else buffered

        FileOutputStream(target).use { out ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                total += read
                // 압축 파일은 풀면 얼마든지 커질 수 있으므로 상한을 둡니다.
                if (total > MAX_UNPACKED_BYTES) throw BackupException("백업 파일이 너무 큽니다.")
                out.write(buffer, 0, read)
            }
        }
    }

    private fun checkHeader(file: File) {
        val header = ByteArray(BackupFormat.SQLITE_HEADER_SIZE)
        val length = file.inputStream().use { it.readNBytesCompat(header) }
        val verdict = BackupFormat.inspectHeader(
            header.copyOf(length),
            oldestVersion = AppDatabase.OLDEST_MIGRATABLE_VERSION,
            currentVersion = AppDatabase.SCHEMA_VERSION
        )
        when (verdict) {
            is BackupFormat.HeaderVerdict.Restorable -> Unit
            is BackupFormat.HeaderVerdict.NotBackup -> throw BackupException(NOT_A_BACKUP_MESSAGE)
            is BackupFormat.HeaderVerdict.TooOld ->
                throw BackupException("너무 오래된 버전의 백업이라 복원할 수 없습니다.")
            is BackupFormat.HeaderVerdict.TooNew ->
                throw BackupException("더 새로운 버전의 앱에서 만든 백업입니다. 앱을 업데이트한 뒤 복원하세요.")
        }
    }

    /**
     * 풀어 둔 백업을 앱 DB 와 같은 방식(Room)으로 열어 [block] 을 실행하고 닫습니다.
     * 여는 과정에서 예전 버전은 현재 스키마로 마이그레이션되고, 스키마가 맞는지 검증됩니다.
     */
    private suspend fun <T> readStaged(block: suspend (ComplexDao) -> T): T {
        // 파일을 읽지 못하면 시스템이 그 자리에 빈 DB 를 새로 만들어 줄 수 있습니다.
        // 그것을 "기록이 없는 백업"으로 받아들이면 현재 기록만 지워지므로, 새로 만들어졌는지 감시합니다.
        var recreated = false
        val staged = AppDatabase.build(
            context,
            STAGED_DB_NAME,
            object : RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    recreated = true
                }

                override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
                    recreated = true
                }
            }
        )
        try {
            staged.openHelper.writableDatabase
            if (recreated) throw BackupException(NOT_A_BACKUP_MESSAGE)
            return block(staged.complexDao())
        } finally {
            staged.close()
        }
    }

    /** [source] 의 모든 기록을 [target] 으로 옮겨 담습니다. 매물 기록은 양이 많아 하루치씩 옮깁니다. */
    private suspend fun copyAll(source: ComplexDao, target: ComplexDao) {
        for (complex in source.getAllComplexes()) {
            val complexNo = complex.complexNo
            target.upsertComplex(complex)
            target.upsertDailySnapshots(source.getAllDailySnapshots(complexNo))
            for (date in source.getArticleSnapshotDates(complexNo)) {
                target.upsertArticleSnapshots(source.getArticleSnapshotsByDate(complexNo, date))
            }
            target.insertRealTransactions(source.getRealTransactions(complexNo))
            val inferences = source.getRealTxInferences(complexNo)
            if (inferences.isNotEmpty()) {
                target.upsertRealTxInferences(inferences)
            }
            target.insertOfficialPrices(source.getOfficialPrices(complexNo))
        }
        target.insertSyncLogs(source.getAllSyncLogs())
        source.getComparisonState()?.let { target.upsertComparisonState(it) }
        val comparisonCaches = source.getAllComparisonCaches()
        if (comparisonCaches.isNotEmpty()) {
            target.upsertComparisonCaches(comparisonCaches)
        }
    }

    private suspend fun summarize(dao: ComplexDao): BackupSummary {
        val complexes = dao.getAllComplexes()
        val compareCount = countComparisonSlots(dao.getComparisonState()?.slotsJson)
        return BackupSummary(
            complexCount = complexes.size,
            complexNames = complexes.map { it.complexName },
            snapshotDays = dao.countSnapshotDays(),
            firstDate = dao.getFirstSnapshotDate(),
            lastDate = dao.getLastSnapshotDate(),
            compareSlotCount = compareCount
        )
    }

    private fun countComparisonSlots(slotsJson: String?): Int {
        if (slotsJson.isNullOrBlank()) return 0
        return try {
            JSONArray(slotsJson).length()
        } catch (_: Exception) {
            0
        }
    }

    /**
     * [file] 이 손상되지 않은 SQLite 파일이고 이 앱의 표들을 갖고 있는지 확인합니다.
     * @throws BackupException 그렇지 않을 때 ([failureMessage])
     */
    private fun verifySqliteFile(file: File, failureMessage: String) {
        try {
            // 기본 오류 처리기는 손상된 파일을 지우고 빈 DB 를 새로 만들어 버리므로 아무것도 하지 않는 처리기를 씁니다.
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE) { }
            try {
                val integrity = db.rawQuery("PRAGMA quick_check(1)", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else ""
                }
                if (!integrity.equals("ok", ignoreCase = true)) throw BackupException(failureMessage)

                val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
                if (!tables.containsAll(REQUIRED_TABLES)) throw BackupException(failureMessage)
            } finally {
                db.close()
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException(failureMessage, e)
        } finally {
            // 여는 동안 생긴 보조 파일은 남기지 않습니다(본 파일만 백업으로 쓰거나 다시 엽니다).
            deleteSidecars(file)
        }
    }

    private fun deleteSidecars(file: File) {
        for (suffix in SQLITE_SIDECAR_SUFFIXES) File(file.path + suffix).delete()
    }

    private fun deleteWithSidecars(file: File) {
        file.delete()
        deleteSidecars(file)
    }

    private fun Exception.asBackupFailure(message: String): Exception = when (this) {
        is BackupException, is CancellationException -> this
        else -> {
            Log.w(TAG, message, this)
            BackupException(message, this)
        }
    }

    /** [buffer] 가 찰 때까지(또는 끝까지) 읽고 읽은 길이를 돌려줍니다. */
    private fun InputStream.readNBytesCompat(buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    companion object {
        private const val TAG = "DatabaseBackup"

        /** 자동 백업 규칙(res/xml)이 포함시키는 폴더. 이름을 바꾸면 규칙도 함께 바꿔야 합니다. */
        const val AUTO_BACKUP_DIR = "auto_backup"
        private const val AUTO_BACKUP_FILE = "tracker_backup.db.gz"

        // Android 자동 백업은 앱당 25MB 까지. 설정 파일과 묶음 오버헤드 몫을 남겨 둡니다.
        private const val AUTO_BACKUP_MAX_BYTES = 23L * 1024 * 1024

        private const val STAGED_DB_NAME = "restore_staged.db"
        private const val MAX_UNPACKED_BYTES = 2L * 1024 * 1024 * 1024
        private const val COPY_BUFFER_SIZE = 64 * 1024

        private const val SNAPSHOT_ATTEMPTS = 5
        private const val SNAPSHOT_RETRY_DELAY_MS = 300L

        private const val NOT_A_BACKUP_MESSAGE =
            "이 앱의 백업 파일이 아니거나 손상된 파일입니다."

        private val SQLITE_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
        // v4(최초 복원 가능 스키마)부터 공통으로 존재하는 기본 테이블만 검사합니다.
        // v7에서 추가된 comparison_state, comparison_complex_cache 등은 readStaged 의 마이그레이션에서 생성됩니다.
        private val REQUIRED_TABLES = setOf(
            "complexes",
            "daily_snapshots",
            "article_snapshots",
            "real_transactions",
            "official_prices",
            "sync_logs"
        )
    }
}
