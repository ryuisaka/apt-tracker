package com.naverland.tracker.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComparisonComplexCacheEntity
import com.naverland.tracker.data.local.entity.ComparisonStateEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.RealTxInferenceEntity
import com.naverland.tracker.data.local.entity.SyncLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ComplexDao {

    // --- Complexes ---
    @Query("SELECT * FROM complexes ORDER BY createdAt ASC")
    fun observeAllComplexes(): Flow<List<ComplexEntity>>

    @Query("SELECT * FROM complexes ORDER BY createdAt ASC")
    suspend fun getAllComplexes(): List<ComplexEntity>

    @Query("SELECT * FROM complexes WHERE complexNo = :complexNo LIMIT 1")
    fun observeComplex(complexNo: String): Flow<ComplexEntity?>

    @Query("SELECT * FROM complexes WHERE complexNo = :complexNo LIMIT 1")
    suspend fun getComplex(complexNo: String): ComplexEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComplex(complex: ComplexEntity)

    @Query("DELETE FROM complexes WHERE complexNo = :complexNo")
    suspend fun deleteComplex(complexNo: String)

    @Query("UPDATE complexes SET lastSyncStatus = :status WHERE complexNo = :complexNo")
    suspend fun updateSyncStatus(complexNo: String, status: String)

    @Query("UPDATE complexes SET lastReferenceSyncedAt = 0")
    suspend fun resetAllReferenceSyncTimestamps()

    /**
     * 한 단지의 동기화 결과를 한 트랜잭션으로 저장합니다.
     * 중간에 실패하면 오늘 스냅샷이 반쯤 지워진 상태로 남지 않고 전부 되돌려집니다.
     * realTransactions / officialPrices 가 null 이면 기존 데이터를 유지합니다.
     */
    @Transaction
    suspend fun saveSyncResult(
        complex: ComplexEntity,
        date: String,
        articles: List<ArticleSnapshotEntity>,
        dailySnapshots: List<DailySnapshotEntity>,
        realTransactions: List<RealTransactionEntity>?,
        officialPrices: List<OfficialPriceEntity>?,
        pinnedInferences: List<RealTxInferenceEntity> = emptyList()
    ) {
        deleteArticleSnapshotsForDate(complex.complexNo, date)
        upsertArticleSnapshots(articles)
        deleteDailySnapshotsForDate(complex.complexNo, date)
        upsertDailySnapshots(dailySnapshots)
        if (realTransactions != null) replaceRealTransactions(complex.complexNo, realTransactions)
        if (officialPrices != null) replaceOfficialPrices(complex.complexNo, officialPrices)
        if (pinnedInferences.isNotEmpty()) upsertRealTxInferences(pinnedInferences)
        upsertComplex(complex)
    }

    // --- Daily Snapshots (일별 추이) ---
    @Query(
        """
        SELECT * FROM daily_snapshots 
        WHERE complexNo = :complexNo AND areaNo = :areaNo 
        ORDER BY date ASC
        """
    )
    fun observeDailySnapshots(complexNo: String, areaNo: String): Flow<List<DailySnapshotEntity>>

    @Query(
        """
        SELECT * FROM daily_snapshots 
        WHERE complexNo = :complexNo 
        ORDER BY date DESC, areaNo ASC
        """
    )
    fun observeAllAreaSnapshots(complexNo: String): Flow<List<DailySnapshotEntity>>

    /**
     * 해당 날짜 이전에 수집에 성공한 날이 있는지.
     * 일별 기록은 매물이 0건이던 날에도 남으므로, 광고 기록 유무와 달리 "처음 수집인지"를 정확히 알 수 있습니다.
     */
    @Query(
        """
        SELECT EXISTS(
          SELECT 1 FROM daily_snapshots
          WHERE complexNo = :complexNo AND date < :targetDate
        )
        """
    )
    suspend fun hasSnapshotBefore(complexNo: String, targetDate: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailySnapshots(snapshots: List<DailySnapshotEntity>)

    @Query("DELETE FROM daily_snapshots WHERE complexNo = :complexNo AND date = :date")
    suspend fun deleteDailySnapshotsForDate(complexNo: String, date: String)

    @Query("DELETE FROM daily_snapshots WHERE complexNo = :complexNo")
    suspend fun deleteDailySnapshotsForComplex(complexNo: String)

    // --- Article Snapshots (개별 매물 현황 및 스냅샷 비교) ---
    @Query(
        """
        SELECT MAX(date) FROM article_snapshots 
        WHERE complexNo = :complexNo
        """
    )
    suspend fun getLatestArticleDate(complexNo: String): String?

    @Query(
        """
        SELECT MAX(date) FROM article_snapshots 
        WHERE complexNo = :complexNo AND date < :targetDate
        """
    )
    suspend fun getPreviousArticleDate(complexNo: String, targetDate: String): String?

    @Query(
        """
        SELECT * FROM article_snapshots 
        WHERE complexNo = :complexNo AND date = :date
          AND changeStatus NOT IN ('REMOVED', 'AD_WITHDRAWN')
        """
    )
    suspend fun getActiveArticlesByDate(complexNo: String, date: String): List<ArticleSnapshotEntity>

    /**
     * 며칠 전 삭제(REMOVED)되었다가 다시 올라오는 매물까지 추적하기 위해
     * 최근 삭제 이력 매물 풀을 조회합니다.
     *
     * @param sinceDate 이 날짜(포함)부터의 종료 기록만 봅니다. 기간을 두지 않으면 몇 달 전에 종료된
     *   매물과 조건이 비슷한 새 매물이 "재등록"으로 판정됩니다.
     */
    @Query(
        """
        SELECT * FROM article_snapshots
        WHERE complexNo = :complexNo
          AND date >= :sinceDate
          AND date < :targetDate
          AND changeStatus = 'REMOVED'
        ORDER BY date DESC
        LIMIT 1000
        """
    )
    suspend fun getRecentRemovedArticles(
        complexNo: String,
        targetDate: String,
        sinceDate: String
    ): List<ArticleSnapshotEntity>

    /**
     * 실거래 ↔ 과거 매물 추론용: 이 단지의 누적 노출 종료(REMOVED) 매물 및
     * 최종 종료된 세대에서 직전에 먼저 내려간 중개사 광고(AD_WITHDRAWN) 이력 조회
     */
    @Query(
        """
        SELECT * FROM article_snapshots
        WHERE complexNo = :complexNo
          AND (
            changeStatus = 'REMOVED'
            OR (
              changeStatus = 'AD_WITHDRAWN'
              AND unitId != ''
              AND unitId IN (
                SELECT DISTINCT unitId FROM article_snapshots
                WHERE complexNo = :complexNo AND changeStatus = 'REMOVED'
              )
            )
          )
        ORDER BY date DESC
        LIMIT 5000
        """
    )
    fun observeRemovedArticles(complexNo: String): Flow<List<ArticleSnapshotEntity>>

    @Query(
        """
        SELECT * FROM article_snapshots
        WHERE complexNo = :complexNo
          AND (
            changeStatus = 'REMOVED'
            OR (
              changeStatus = 'AD_WITHDRAWN'
              AND unitId != ''
              AND unitId IN (
                SELECT DISTINCT unitId FROM article_snapshots
                WHERE complexNo = :complexNo AND changeStatus = 'REMOVED'
              )
            )
          )
        ORDER BY date DESC
        LIMIT 5000
        """
    )
    suspend fun getRemovedArticlesSnapshot(complexNo: String): List<ArticleSnapshotEntity>

    @Query(
        """
        SELECT * FROM article_snapshots 
        WHERE complexNo = :complexNo 
          AND date = (SELECT MAX(date) FROM article_snapshots WHERE complexNo = :complexNo)
        ORDER BY 
          CASE changeStatus 
            WHEN 'RELISTED_PRICE_DOWN' THEN 1
            WHEN 'RELISTED' THEN 2
            WHEN 'RELISTED_PRICE_UP' THEN 3
            WHEN 'NEW' THEN 4 
            WHEN 'PRICE_DOWN' THEN 5 
            WHEN 'PRICE_UP' THEN 6 
            WHEN 'REMOVED' THEN 7 
            ELSE 8 
          END,
          priceManwon ASC
        """
    )
    fun observeLatestArticles(complexNo: String): Flow<List<ArticleSnapshotEntity>>

    @Query(
        """
        SELECT DISTINCT date FROM article_snapshots 
        WHERE complexNo = :complexNo 
        ORDER BY date DESC
        """
    )
    fun observeAvailableArticleDates(complexNo: String): Flow<List<String>>

    @Query(
        """
        SELECT * FROM article_snapshots 
        WHERE complexNo = :complexNo AND date = :date
        ORDER BY 
          CASE changeStatus 
            WHEN 'RELISTED_PRICE_DOWN' THEN 1
            WHEN 'RELISTED' THEN 2
            WHEN 'RELISTED_PRICE_UP' THEN 3
            WHEN 'NEW' THEN 4 
            WHEN 'PRICE_DOWN' THEN 5 
            WHEN 'PRICE_UP' THEN 6 
            WHEN 'REMOVED' THEN 7 
            ELSE 8 
          END,
          priceManwon ASC
        """
    )
    fun observeArticlesByDate(complexNo: String, date: String): Flow<List<ArticleSnapshotEntity>>

    /** 한 세대(unitId)의 전체 기간 광고 기록 — 세대별 호가 이력용 */
    @Query(
        """
        SELECT * FROM article_snapshots
        WHERE complexNo = :complexNo AND unitId = :unitId
        ORDER BY date ASC
        """
    )
    fun observeUnitHistory(complexNo: String, unitId: String): Flow<List<ArticleSnapshotEntity>>

    // --- 내보내기용 조회 ---
    // 매물 기록은 전 기간을 한 번에 읽지 않고, 날짜 목록을 받은 뒤 하루치씩 읽습니다.
    @Query("SELECT DISTINCT date FROM article_snapshots WHERE complexNo = :complexNo ORDER BY date ASC")
    suspend fun getArticleSnapshotDates(complexNo: String): List<String>

    @Query("SELECT * FROM article_snapshots WHERE complexNo = :complexNo AND date = :date")
    suspend fun getArticleSnapshotsByDate(complexNo: String, date: String): List<ArticleSnapshotEntity>

    @Query("SELECT * FROM daily_snapshots WHERE complexNo = :complexNo ORDER BY date ASC")
    suspend fun getAllDailySnapshots(complexNo: String): List<DailySnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArticleSnapshots(articles: List<ArticleSnapshotEntity>)

    @Query("DELETE FROM article_snapshots WHERE complexNo = :complexNo AND date = :date")
    suspend fun deleteArticleSnapshotsForDate(complexNo: String, date: String)

    @Query("DELETE FROM article_snapshots WHERE complexNo = :complexNo")
    suspend fun deleteArticleSnapshotsForComplex(complexNo: String)

    // --- Real Transactions (실거래가) ---
    @Query(
        """
        SELECT * FROM real_transactions 
        WHERE complexNo = :complexNo 
        ORDER BY tradeYear DESC, tradeMonth DESC, tradeDate DESC, isCancelled ASC, dealPriceManwon DESC
        """
    )
    fun observeRealTransactions(complexNo: String): Flow<List<RealTransactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRealTransactions(items: List<RealTransactionEntity>)

    @Query("DELETE FROM real_transactions WHERE complexNo = :complexNo")
    suspend fun deleteRealTransactionsForComplex(complexNo: String)

    @Transaction
    suspend fun replaceRealTransactions(complexNo: String, items: List<RealTransactionEntity>) {
        deleteRealTransactionsForComplex(complexNo)
        if (items.isNotEmpty()) {
            insertRealTransactions(items)
        }
    }

    // --- Real Transaction Pre-Registration Inferences (미등기 시점 추론 박제) ---
    @Query("SELECT * FROM real_tx_inferences WHERE complexNo = :complexNo")
    fun observeRealTxInferences(complexNo: String): Flow<List<RealTxInferenceEntity>>

    @Query("SELECT * FROM real_tx_inferences WHERE complexNo = :complexNo")
    suspend fun getRealTxInferences(complexNo: String): List<RealTxInferenceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRealTxInferences(items: List<RealTxInferenceEntity>)

    @Query("DELETE FROM real_tx_inferences WHERE complexNo = :complexNo")
    suspend fun deleteRealTxInferencesForComplex(complexNo: String)

    @Query("DELETE FROM real_tx_inferences")
    suspend fun deleteAllRealTxInferences()

    // --- Official Prices (공시가격) ---
    @Query(
        """
        SELECT * FROM official_prices 
        WHERE complexNo = :complexNo 
        ORDER BY baseYear DESC, exclusiveArea ASC
        """
    )
    fun observeOfficialPrices(complexNo: String): Flow<List<OfficialPriceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOfficialPrices(items: List<OfficialPriceEntity>)

    @Query("DELETE FROM official_prices WHERE complexNo = :complexNo")
    suspend fun deleteOfficialPricesForComplex(complexNo: String)

    @Transaction
    suspend fun replaceOfficialPrices(complexNo: String, items: List<OfficialPriceEntity>) {
        deleteOfficialPricesForComplex(complexNo)
        if (items.isNotEmpty()) {
            insertOfficialPrices(items)
        }
    }

    // --- Sync Logs ---
    @Query("SELECT * FROM sync_logs ORDER BY startedAt DESC LIMIT 100")
    fun observeSyncLogs(): Flow<List<SyncLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncLog(log: SyncLogEntity): Long

    /** 가장 최근 [keep]건만 남기고 오래된 동기화 기록을 지웁니다. */
    @Query(
        """
        DELETE FROM sync_logs
        WHERE id NOT IN (SELECT id FROM sync_logs ORDER BY startedAt DESC, id DESC LIMIT :keep)
        """
    )
    suspend fun pruneSyncLogs(keep: Int)

    /** 동기화 기록을 남기고, 기록이 끝없이 쌓이지 않도록 오래된 것을 정리합니다. */
    @Transaction
    suspend fun recordSyncLog(log: SyncLogEntity, keep: Int) {
        insertSyncLog(log)
        pruneSyncLogs(keep)
    }

    @Transaction
    suspend fun deleteComplexAllData(complexNo: String) {
        deleteArticleSnapshotsForComplex(complexNo)
        deleteDailySnapshotsForComplex(complexNo)
        deleteRealTransactionsForComplex(complexNo)
        deleteRealTxInferencesForComplex(complexNo)
        deleteOfficialPricesForComplex(complexNo)
        deleteComplex(complexNo)
    }

    // --- 단지 비교 상태 · 비교 전용 단지 캐시 (백업·복원 대상) ---
    @Query("SELECT * FROM comparison_state WHERE id = 1 LIMIT 1")
    fun observeComparisonState(): Flow<ComparisonStateEntity?>

    @Query("SELECT * FROM comparison_state WHERE id = 1 LIMIT 1")
    suspend fun getComparisonState(): ComparisonStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComparisonState(state: ComparisonStateEntity)

    @Query("DELETE FROM comparison_state")
    suspend fun deleteAllComparisonState()

    @Query("SELECT * FROM comparison_complex_cache")
    fun observeAllComparisonCaches(): Flow<List<ComparisonComplexCacheEntity>>

    @Query("SELECT * FROM comparison_complex_cache")
    suspend fun getAllComparisonCaches(): List<ComparisonComplexCacheEntity>

    @Query("SELECT * FROM comparison_complex_cache WHERE complexNo = :complexNo LIMIT 1")
    suspend fun getComparisonCache(complexNo: String): ComparisonComplexCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComparisonCache(cache: ComparisonComplexCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComparisonCaches(caches: List<ComparisonComplexCacheEntity>)

    @Query("DELETE FROM comparison_complex_cache WHERE complexNo NOT IN (:activeComplexNos)")
    suspend fun pruneComparisonCachesExcept(activeComplexNos: List<String>)

    @Query("DELETE FROM comparison_complex_cache")
    suspend fun deleteAllComparisonCaches()

    // --- 백업 · 복원 ---
    @Query("SELECT COUNT(*) FROM complexes")
    suspend fun countComplexes(): Int

    @Query("SELECT COUNT(DISTINCT date) FROM daily_snapshots")
    suspend fun countSnapshotDays(): Int

    @Query("SELECT MIN(date) FROM daily_snapshots")
    suspend fun getFirstSnapshotDate(): String?

    @Query("SELECT MAX(date) FROM daily_snapshots")
    suspend fun getLastSnapshotDate(): String?

    @Query("SELECT * FROM real_transactions WHERE complexNo = :complexNo")
    suspend fun getRealTransactions(complexNo: String): List<RealTransactionEntity>

    @Query("SELECT * FROM official_prices WHERE complexNo = :complexNo")
    suspend fun getOfficialPrices(complexNo: String): List<OfficialPriceEntity>

    @Query("SELECT * FROM sync_logs ORDER BY id ASC")
    suspend fun getAllSyncLogs(): List<SyncLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncLogs(logs: List<SyncLogEntity>)

    @Query("DELETE FROM complexes")
    suspend fun deleteAllComplexes()

    @Query("DELETE FROM daily_snapshots")
    suspend fun deleteAllDailySnapshots()

    @Query("DELETE FROM article_snapshots")
    suspend fun deleteAllArticleSnapshots()

    @Query("DELETE FROM real_transactions")
    suspend fun deleteAllRealTransactions()

    @Query("DELETE FROM official_prices")
    suspend fun deleteAllOfficialPrices()

    @Query("DELETE FROM sync_logs")
    suspend fun deleteAllSyncLogs()

    /** 모든 기록을 지웁니다. 백업에서 복원할 때 같은 트랜잭션 안에서 새 기록을 넣기 직전에만 씁니다. */
    @Transaction
    suspend fun deleteEverything() {
        deleteAllArticleSnapshots()
        deleteAllDailySnapshots()
        deleteAllRealTransactions()
        deleteAllRealTxInferences()
        deleteAllOfficialPrices()
        deleteAllSyncLogs()
        deleteAllComparisonCaches()
        deleteAllComparisonState()
        deleteAllComplexes()
    }
}
