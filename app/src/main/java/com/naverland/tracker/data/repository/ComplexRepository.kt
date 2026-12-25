package com.naverland.tracker.data.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.naverland.tracker.data.backup.BackupFormat
import com.naverland.tracker.data.backup.BackupSummary
import com.naverland.tracker.data.backup.DatabaseBackupManager
import com.naverland.tracker.data.local.SyncPreferences
import com.naverland.tracker.data.local.dao.ComplexDao
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComparisonComplexCacheEntity
import com.naverland.tracker.data.local.entity.ComparisonStateEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.RealTxInferenceEntity
import com.naverland.tracker.data.local.entity.SyncLogEntity
import com.naverland.tracker.data.remote.FetchFailureReason
import com.naverland.tracker.data.remote.NaverFetchException
import com.naverland.tracker.data.remote.NaverLandRemoteDataSource
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.naverland.tracker.util.CsvExporter
import com.naverland.tracker.util.DailySchedule
import com.naverland.tracker.util.ListingAlert
import com.naverland.tracker.util.ListingAlertEvaluator
import com.naverland.tracker.util.ListingUnit
import com.naverland.tracker.util.RealTxListingMatcher
import com.naverland.tracker.util.RealTxVerificationEngine
import com.naverland.tracker.util.UnitHistoryBuilder
import com.naverland.tracker.util.UnitHistoryPoint
import kotlinx.coroutines.flow.map
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ComplexRepository(
    private val complexDao: ComplexDao,
    private val remoteDataSource: NaverLandRemoteDataSource,
    private val syncPreferences: SyncPreferences,
    private val backupManager: DatabaseBackupManager
) {
    private val gson = Gson()

    // 알람·WorkManager·수동 실행이 겹쳐도 동기화는 한 번에 하나만 실행합니다.
    // 기록을 통째로 읽거나 바꾸는 백업·복원도 같은 잠금 아래에서 합니다.
    private val syncMutex = Mutex()

    /** 백업 복원 등으로 DB 전체 기록이 교체될 때마다 증가하는 버전 신호 */
    private val _recordsVersion = MutableStateFlow(0L)
    val recordsVersion: StateFlow<Long> = _recordsVersion.asStateFlow()

    fun observeAllComplexes(): Flow<List<ComplexEntity>> = complexDao.observeAllComplexes()

    fun observeComplex(complexNo: String): Flow<ComplexEntity?> = complexDao.observeComplex(complexNo)

    fun observeDailySnapshots(complexNo: String, areaNo: String): Flow<List<DailySnapshotEntity>> =
        complexDao.observeDailySnapshots(complexNo, areaNo)

    fun observeAllAreaSnapshots(complexNo: String): Flow<List<DailySnapshotEntity>> =
        complexDao.observeAllAreaSnapshots(complexNo)

    fun observeLatestArticles(complexNo: String): Flow<List<ArticleSnapshotEntity>> =
        complexDao.observeLatestArticles(complexNo)

    fun observeRemovedArticles(complexNo: String): Flow<List<ArticleSnapshotEntity>> =
        complexDao.observeRemovedArticles(complexNo)

    fun observeAvailableArticleDates(complexNo: String): Flow<List<String>> =
        complexDao.observeAvailableArticleDates(complexNo)

    fun observeArticlesByDate(complexNo: String, date: String): Flow<List<ArticleSnapshotEntity>> =
        complexDao.observeArticlesByDate(complexNo, date)

    fun observeRealTransactions(complexNo: String): Flow<List<RealTransactionEntity>> =
        complexDao.observeRealTransactions(complexNo)

    fun observeRealTxInferences(complexNo: String): Flow<List<RealTxInferenceEntity>> =
        complexDao.observeRealTxInferences(complexNo)

    fun observeOfficialPrices(complexNo: String): Flow<List<OfficialPriceEntity>> =
        complexDao.observeOfficialPrices(complexNo)

    fun observeSyncLogs(): Flow<List<SyncLogEntity>> = complexDao.observeSyncLogs()

    /**
     * 공공데이터포털 국토부 실거래 상세 API 인증키를 갱신합니다.
     * 유효한 새 인증키가 등록·변경되면 다음 동기화 때 즉시 국토부 등기·동 정보를 병합할 수 있도록
     * 관심 단지들의 부가 정보(실거래가) 수집 시각을 초기화합니다.
     */
    suspend fun updateMolitApiKey(rawKey: String) = withContext(Dispatchers.IO) {
        val trimmed = rawKey.trim()
        val previous = syncPreferences.molitApiKey
        syncPreferences.molitApiKey = trimmed
        if (trimmed.isNotEmpty() && trimmed != previous) {
            syncMutex.withLock {
                complexDao.resetAllReferenceSyncTimestamps()
            }
        }
    }

    // --- 단지 비교 상태 · 미등록 비교 단지 캐시 (DB 영구 저장 및 백업·복원 연동) ---

    data class DecodedComparisonCache(
        val complexNo: String,
        val overview: RemoteComplexOverview?,
        val snapshots: List<DailySnapshotEntity>,
        val transactions: List<RealTransactionEntity>,
        val cachedDate: String,
        val updatedAt: Long
    )

    fun observeComparisonState(): Flow<ComparisonStateEntity?> =
        complexDao.observeComparisonState()

    suspend fun getComparisonState(): ComparisonStateEntity? = withContext(Dispatchers.IO) {
        complexDao.getComparisonState()
    }

    fun observeDecodedComparisonCaches(): Flow<Map<String, DecodedComparisonCache>> =
        complexDao.observeAllComparisonCaches().map { rows ->
            rows.mapNotNull { decodeComparisonCache(it) }.associateBy { it.complexNo }
        }

    private fun decodeComparisonCache(entity: ComparisonComplexCacheEntity): DecodedComparisonCache? {
        return try {
            val overview = if (entity.overviewJson.isNotBlank()) {
                gson.fromJson(entity.overviewJson, RemoteComplexOverview::class.java)
            } else null
            val snapType = object : TypeToken<List<DailySnapshotEntity>>() {}.type
            val snaps: List<DailySnapshotEntity> = if (entity.snapshotsJson.isNotBlank()) {
                gson.fromJson<List<DailySnapshotEntity>>(entity.snapshotsJson, snapType) ?: emptyList()
            } else emptyList()
            val txType = object : TypeToken<List<RealTransactionEntity>>() {}.type
            val txs: List<RealTransactionEntity> = if (entity.transactionsJson.isNotBlank()) {
                gson.fromJson<List<RealTransactionEntity>>(entity.transactionsJson, txType) ?: emptyList()
            } else emptyList()

            DecodedComparisonCache(
                complexNo = entity.complexNo,
                overview = overview,
                snapshots = snaps,
                transactions = txs,
                cachedDate = entity.cachedDate,
                updatedAt = entity.updatedAt
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun saveComparisonState(
        state: ComparisonStateEntity,
        activeUnregisteredComplexNos: Set<String>
    ) = withContext(Dispatchers.IO) {
        complexDao.upsertComparisonState(state)
        if (activeUnregisteredComplexNos.isEmpty()) {
            complexDao.deleteAllComparisonCaches()
        } else {
            complexDao.pruneComparisonCachesExcept(activeUnregisteredComplexNos.toList())
        }
        refreshAutoBackupIfIdle()
    }

    suspend fun saveComparisonComplexCache(
        complexNo: String,
        overview: RemoteComplexOverview,
        snapshots: List<DailySnapshotEntity>,
        transactions: List<RealTransactionEntity>,
        cachedDate: String
    ) = withContext(Dispatchers.IO) {
        complexDao.upsertComparisonCache(
            ComparisonComplexCacheEntity(
                complexNo = complexNo,
                overviewJson = gson.toJson(overview),
                snapshotsJson = gson.toJson(snapshots),
                transactionsJson = gson.toJson(transactions),
                cachedDate = cachedDate,
                updatedAt = System.currentTimeMillis()
            )
        )
        refreshAutoBackupIfIdle()
    }

    private suspend fun refreshAutoBackupIfIdle() {
        if (syncMutex.tryLock()) {
            try {
                backupManager.refreshAutoBackupCopy()
            } finally {
                syncMutex.unlock()
            }
        }
    }

    fun parsePyeongList(pyeongListJson: String): List<ComplexPyeongInfo> {
        return try {
            val type = object : TypeToken<List<ComplexPyeongInfo>>() {}.type
            gson.fromJson<List<ComplexPyeongInfo>>(pyeongListJson, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** @throws NaverFetchException 검색 요청 실패 시 */
    suspend fun searchComplexes(keyword: String): List<SearchComplexItem> {
        return remoteDataSource.searchComplexes(keyword)
    }

    /** 미등록 단지의 비교용 기본 정보(단지 개요 + 오늘자 세대 기준 호가 스냅샷) */
    data class AdHocComplexSnapshot(
        val overview: RemoteComplexOverview,
        val todaySnapshots: List<DailySnapshotEntity>
    )

    /**
     * 관심 단지에 등록하지 않고도 비교 화면에서 즉시 단지의 평형 목록과 현재 호가 범위를 볼 수 있도록 가져옵니다.
     * DB에는 아무것도 기록하지 않습니다.
     */
    suspend fun fetchAdHocComplexSnapshot(complexNo: String): AdHocComplexSnapshot = withContext(Dispatchers.IO) {
        val (overview, articles) = remoteDataSource.fetchOverviewAndArticles(complexNo)
        val todayStr = LocalDate.now(SNAPSHOT_ZONE).toString()
        val now = System.currentTimeMillis()
        val built = SyncSnapshotBuilder.build(
            complexNo = complexNo,
            todayStr = todayStr,
            pyeongList = overview.pyeongList,
            remoteArticles = articles,
            previousActiveArticles = emptyList(),
            recentRemovedPool = emptyList(),
            hasEarlierSnapshot = false,
            syncedAt = now
        )
        AdHocComplexSnapshot(
            overview = overview,
            todaySnapshots = built.dailySnapshots
        )
    }

    /**
     * 비교 화면에서 지정한 평형([pyeongs])들의 최근 5년 매매·전세 실거래가를 즉시 조회해 엔티티 형식으로 변환합니다.
     * DB에는 저장하지 않으며 메모리 비교용으로 반환합니다.
     */
    suspend fun fetchAdHocRealTransactions(
        complexNo: String,
        pyeongs: List<ComplexPyeongInfo>
    ): List<RealTransactionEntity> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        remoteDataSource.fetchRealTransactionsForPyeongs(complexNo, pyeongs).map { tx ->
            RealTransactionEntity(
                complexNo = complexNo,
                tradeTypeCode = tx.tradeTypeCode,
                tradeTypeName = tx.tradeTypeName,
                areaNo = tx.areaNo,
                areaName = tx.areaName,
                exclusiveArea = tx.exclusiveArea,
                buildingName = tx.buildingName,
                tradeYear = tx.tradeYear,
                tradeMonth = tx.tradeMonth,
                tradeDate = tx.tradeDate,
                formattedDate = String.format("%04d.%02d.%02d", tx.tradeYear, tx.tradeMonth, tx.tradeDate),
                dealPriceManwon = tx.dealPriceManwon,
                monthlyRentManwon = tx.monthlyRentManwon,
                formattedPrice = tx.formattedPrice,
                floor = tx.floor,
                tradeTypeDetail = tx.tradeTypeDetail,
                registrationDate = tx.registrationDate,
                isCancelled = tx.isCancelled,
                cancelDate = tx.cancelDate,
                buyerType = tx.buyerType,
                sellerType = tx.sellerType,
                syncedAt = now
            )
        }
    }

    /**
     * 최초 실행 시 예시 단지(e편한세상구성역플랫폼시티, 162257)를 실제 수집으로 한 번 등록합니다.
     * 수집에 실패하면(오프라인 등) 아무것도 만들지 않고 다음 실행 때 다시 시도합니다.
     * 한 번 처리된 뒤에는 사용자가 단지를 모두 지워도 다시 추가하지 않습니다.
     */
    suspend fun ensureDefaultComplex() = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            if (syncPreferences.isDefaultComplexHandled) return@withLock
            if (complexDao.getAllComplexes().isEmpty()) {
                try {
                    syncSingleComplexLocked(DEFAULT_COMPLEX_NO, TRIGGER_INITIAL)
                    backupManager.refreshAutoBackupCopy()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 오프라인이었다면 다음 실행 때 다시 시도. 그 밖의 실패(단지 없음·인증 실패 등)는
                    // 반복해도 같은 결과이므로 앱을 켤 때마다 요청하지 않도록 한 번으로 끝냅니다.
                    val reason = (e as? NaverFetchException)?.reason
                    if (reason == FetchFailureReason.NETWORK) return@withLock
                }
            }
            syncPreferences.isDefaultComplexHandled = true
        }
    }

    suspend fun addAndSyncComplex(complexNo: String): Result<ComplexEntity> {
        return try {
            Result.success(syncSingleComplex(complexNo, TRIGGER_MANUAL_ADD))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteComplex(complexNo: String) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            complexDao.deleteComplexAllData(complexNo)
            backupManager.refreshAutoBackupCopy()
        }
    }

    /**
     * 단지 하나를 지금 수집해 오늘자 스냅샷으로 저장합니다.
     * @throws NaverFetchException 수집 실패 시. 이 경우 기존 기록은 전혀 변경되지 않습니다.
     */
    suspend fun syncSingleComplex(
        complexNo: String,
        triggerType: String = TRIGGER_MANUAL,
        forceReference: Boolean = false
    ): ComplexEntity = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val stored = syncSingleComplexLocked(complexNo, triggerType, forceReference)
            backupManager.refreshAutoBackupCopy()
            stored.complex
        }
    }

    /** 저장까지 끝난 한 단지의 동기화 결과 */
    private data class StoredSync(
        val complex: ComplexEntity,
        val articleEntities: List<ArticleSnapshotEntity>
    )

    private suspend fun syncSingleComplexLocked(
        complexNo: String,
        triggerType: String,
        forceReference: Boolean = false
    ): StoredSync {
        val startedAt = System.currentTimeMillis()
        val existing = complexDao.getComplex(complexNo)
        val writesOwnLog = triggerType in SINGLE_SYNC_LOGGED_TRIGGERS

        try {
            val stored = fetchAndStore(complexNo, existing, startedAt, forceReference)
            val updated = stored.complex
            if (writesOwnLog) {
                val count = updated.dealCount + updated.leaseCount + updated.rentCount
                complexDao.recordSyncLog(
                    keep = SYNC_LOG_KEEP_COUNT,
                    log = SyncLogEntity(
                        startedAt = startedAt,
                        finishedAt = System.currentTimeMillis(),
                        triggerType = triggerType,
                        status = STATUS_SUCCESS,
                        targetComplexCount = 1,
                        syncedComplexCount = 1,
                        totalArticlesFetched = count,
                        message = "${updated.complexName}: 매매 ${updated.dealCount} · 전세 ${updated.leaseCount} · 월세 ${updated.rentCount}"
                    )
                )
            }
            return stored
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: "알 수 없는 오류"
            // 실패 시에는 상태 문구만 갱신하고 스냅샷·통계는 건드리지 않습니다.
            if (existing != null) {
                complexDao.updateSyncStatus(complexNo, "$SYNC_FAILED_PREFIX · $reason")
            }
            if (writesOwnLog) {
                complexDao.recordSyncLog(
                    keep = SYNC_LOG_KEEP_COUNT,
                    log = SyncLogEntity(
                        startedAt = startedAt,
                        finishedAt = System.currentTimeMillis(),
                        triggerType = triggerType,
                        status = STATUS_FAILED,
                        targetComplexCount = 1,
                        syncedComplexCount = 0,
                        totalArticlesFetched = 0,
                        message = "${existing?.complexName ?: "단지 #$complexNo"}: $reason"
                    )
                )
            }
            throw e
        }
    }

    private suspend fun fetchAndStore(
        complexNo: String,
        existing: ComplexEntity?,
        startedAt: Long,
        forceReference: Boolean
    ): StoredSync {
        // 스냅샷의 날짜는 기기 시간대가 아니라 한국 날짜로 정합니다. 기기 시간대를 쓰면 해외에 있거나
        // 시간대 설정이 다른 기기에서 같은 날의 수집이 다른 날짜로 기록되어 일별 비교가 어긋납니다.
        val todayStr = LocalDate.now(SNAPSHOT_ZONE).toString() // YYYY-MM-DD

        // 실거래가·공시가격은 요청 수가 많고 자주 바뀌지 않으므로 매번 받지 않습니다.
        val includeReference = ReferenceSyncPolicy.shouldFetch(forceReference, existing, startedAt)
        val existingRealTxs = complexDao.getRealTransactions(complexNo)

        val bundle = remoteDataSource.fetchComplexBundle(
            complexNo = complexNo,
            includeReference = includeReference,
            existingRealTransactions = if (includeReference) existingRealTxs else emptyList(),
            forceFullMolit = forceReference
        )
        val overview = bundle.overview

        val prevDate = complexDao.getPreviousArticleDate(complexNo, todayStr)
        val previousActiveArticles = if (prevDate != null) {
            complexDao.getActiveArticlesByDate(complexNo, prevDate)
        } else {
            emptyList()
        }

        // 어제까지 매물이 많던 단지가 갑자기 0건이면 실제 변화보다 차단·응답 이상일 가능성이 높습니다.
        // 그대로 저장하면 전부 "종료"로 기록되므로 실패로 처리합니다.
        if (bundle.articles.isEmpty() && previousActiveArticles.size >= SUSPICIOUS_EMPTY_THRESHOLD) {
            throw NaverFetchException(
                FetchFailureReason.INVALID_RESPONSE,
                "매물 0건 응답 (직전 ${previousActiveArticles.size}건)"
            )
        }

        val snapshot = SyncSnapshotBuilder.build(
            complexNo = complexNo,
            todayStr = todayStr,
            pyeongList = overview.pyeongList,
            remoteArticles = bundle.articles,
            previousActiveArticles = previousActiveArticles,
            recentRemovedPool = complexDao.getRecentRemovedArticles(
                complexNo = complexNo,
                targetDate = todayStr,
                sinceDate = LocalDate.parse(todayStr).minusDays(RELIST_LOOKBACK_DAYS).toString()
            ),
            hasEarlierSnapshot = complexDao.hasSnapshotBefore(complexNo, todayStr),
            syncedAt = startedAt
        )
        val total = snapshot.total

        // 수집에는 성공했지만 결과가 비어 있으면(응답 형식 변경 등) 기존 데이터를 지우지 않습니다.
        val realTxEntities = bundle.realTransactions?.takeIf { it.isNotEmpty() }?.map { tx ->
            RealTransactionEntity(
                complexNo = complexNo,
                tradeTypeCode = tx.tradeTypeCode,
                tradeTypeName = tx.tradeTypeName,
                areaNo = tx.areaNo,
                areaName = tx.areaName,
                exclusiveArea = tx.exclusiveArea,
                buildingName = tx.buildingName,
                tradeYear = tx.tradeYear,
                tradeMonth = tx.tradeMonth,
                tradeDate = tx.tradeDate,
                formattedDate = String.format("%04d.%02d.%02d", tx.tradeYear, tx.tradeMonth, tx.tradeDate),
                dealPriceManwon = tx.dealPriceManwon,
                monthlyRentManwon = tx.monthlyRentManwon,
                formattedPrice = tx.formattedPrice,
                floor = tx.floor,
                tradeTypeDetail = tx.tradeTypeDetail,
                registrationDate = tx.registrationDate,
                isCancelled = tx.isCancelled,
                cancelDate = tx.cancelDate,
                buyerType = tx.buyerType,
                sellerType = tx.sellerType,
                syncedAt = startedAt
            )
        }
        val fetchedOfficialPrices = bundle.officialPrices?.takeIf { it.isNotEmpty() }?.map { op ->
            OfficialPriceEntity(
                complexNo = complexNo,
                baseYear = op.baseYear,
                areaNo = op.areaNo,
                areaName = op.areaName,
                exclusiveArea = op.exclusiveArea,
                dongName = op.dongName,
                hoName = op.hoName,
                officialPriceManwon = op.officialPriceManwon,
                minOfficialPriceManwon = op.minOfficialPriceManwon,
                maxOfficialPriceManwon = op.maxOfficialPriceManwon,
                formattedPrice = op.formattedPrice,
                yoyChangeRate = op.yoyChangeRate,
                syncedAt = startedAt
            )
        }
        // fin.land 는 평형별 범위 공시가격만 제공하므로, 기존 DB에 동일 연도 이상의 동·호수별 공시가격이
        // 이미 저장되어 있다면 호수 역추적 기능을 유지하기 위해 기존 세대별 공시가격을 덮어쓰지 않습니다.
        val officialPriceEntities = if (fetchedOfficialPrices != null) {
            val isSummaryOnly = fetchedOfficialPrices.none {
                it.hoName.endsWith("호") && !com.naverland.tracker.util.DetailFilterMatcher.isComplexWideLabel(it.dongName)
            }
            if (isSummaryOnly) {
                val existingOfficialPrices = complexDao.getOfficialPrices(complexNo)
                val existingHasPerUnit = existingOfficialPrices.any {
                    it.hoName.endsWith("호") && !com.naverland.tracker.util.DetailFilterMatcher.isComplexWideLabel(it.dongName)
                }
                val existingMaxYear = existingOfficialPrices.maxOfOrNull { it.baseYear } ?: 0
                val fetchedMaxYear = fetchedOfficialPrices.maxOfOrNull { it.baseYear } ?: 0
                if (existingHasPerUnit && existingMaxYear >= fetchedMaxYear) {
                    null
                } else {
                    fetchedOfficialPrices
                }
            } else {
                fetchedOfficialPrices
            }
        } else {
            null
        }
        val referenceFetched = bundle.realTransactions != null || bundle.officialPrices != null

        val pinsToUpsert = computePinnedInferences(
            complexNo = complexNo,
            todayStr = todayStr,
            pyeongs = overview.pyeongList,
            todayArticles = snapshot.articleEntities,
            existingRealTxs = existingRealTxs,
            newRealTxs = realTxEntities,
            newOfficialPrices = officialPriceEntities,
            nowMillis = startedAt
        )

        val updatedComplex = ComplexEntity(
            complexNo = complexNo,
            complexName = overview.complexName,
            cortarAddress = overview.cortarAddress,
            cortarNo = overview.cortarNo.ifBlank { existing?.cortarNo.orEmpty() },
            detailAddress = overview.detailAddress.ifBlank { existing?.detailAddress.orEmpty() },
            roadAddress = overview.roadAddress.ifBlank { existing?.roadAddress.orEmpty() },
            realEstateTypeName = overview.realEstateTypeName,
            totalHouseholdCount = overview.totalHouseholdCount,
            totalDongCount = overview.totalDongCount,
            useApproveYmd = overview.useApproveYmd,
            minSupplyArea = overview.minSupplyArea,
            maxSupplyArea = overview.maxSupplyArea,
            pyeongListJson = gson.toJson(overview.pyeongList),
            dealCount = total.dealCount,
            leaseCount = total.leaseCount,
            rentCount = total.rentCount,
            dealMinPriceManwon = total.dealMinPriceManwon,
            dealMaxPriceManwon = total.dealMaxPriceManwon,
            leaseMinPriceManwon = total.leaseMinPriceManwon,
            leaseMaxPriceManwon = total.leaseMaxPriceManwon,
            rentMinDepositManwon = total.rentMinDepositManwon,
            rentMinMonthlyManwon = total.rentMinMonthlyManwon,
            lastSyncedAt = System.currentTimeMillis(),
            lastSyncStatus = "수집 완료",
            lastReferenceSyncedAt = if (referenceFetched) startedAt else existing?.lastReferenceSyncedAt ?: 0L,
            referenceSyncReport = if (bundle.referenceReport.isNotEmpty()) {
                bundle.referenceReport.joinToString("\n")
            } else {
                existing?.referenceSyncReport.orEmpty()
            },
            createdAt = existing?.createdAt ?: startedAt
        )

        complexDao.saveSyncResult(
            complex = updatedComplex,
            date = todayStr,
            articles = snapshot.articleEntities,
            dailySnapshots = snapshot.dailySnapshots,
            realTransactions = realTxEntities,
            officialPrices = officialPriceEntities,
            pinnedInferences = pinsToUpsert
        )
        return StoredSync(updatedComplex, snapshot.articleEntities)
    }

    /**
     * 미등기(동 미공개) 상태인 실거래에 대해서만 매물 추론 결과를 박제합니다.
     * - Phase A: 이번 동기화로 국토부 등기 동 정보가 처음 덮어써지기 직전, 기존 DB에 미등기 상태로 남아 있던
     *   실거래의 사전 추론을 먼저 박제해 즉시 사후 적중 검증이 가능하도록 합니다.
     * - Phase B: 오늘 수집 결과 기준으로 여전히 미등기 상태인 실거래(신규 신고분 및 오늘 막 종료된 매물 매칭분)를 박제합니다.
     */
    private suspend fun computePinnedInferences(
        complexNo: String,
        todayStr: String,
        pyeongs: List<ComplexPyeongInfo>,
        todayArticles: List<ArticleSnapshotEntity>,
        existingRealTxs: List<RealTransactionEntity>,
        newRealTxs: List<RealTransactionEntity>?,
        newOfficialPrices: List<OfficialPriceEntity>?,
        nowMillis: Long
    ): List<RealTxInferenceEntity> {
        val hasPhaseAUnregistered = newRealTxs != null && existingRealTxs.any {
            !it.isCancelled && it.buildingName.isBlank() && it.registrationDate.isBlank()
        }
        val effectiveRealTxs = newRealTxs ?: existingRealTxs
        val hasPhaseBUnregistered = effectiveRealTxs.any {
            !it.isCancelled && it.buildingName.isBlank() && it.registrationDate.isBlank()
        }
        if (!hasPhaseAUnregistered && !hasPhaseBUnregistered) return emptyList()

        val existingPins = complexDao.getRealTxInferences(complexNo)
        val removedHistory = complexDao.getRemovedArticlesSnapshot(complexNo)
        val existingDates = complexDao.getArticleSnapshotDates(complexNo)
        val effectiveOfficialPrices = newOfficialPrices ?: complexDao.getOfficialPrices(complexNo)

        val allRemovedUnitIds = HashSet<String>().apply {
            removedHistory.forEach { if (it.changeStatus == "REMOVED" && it.unitId.isNotBlank()) add(it.unitId) }
            todayArticles.forEach { if (it.changeStatus == "REMOVED" && it.unitId.isNotBlank()) add(it.unitId) }
        }
        val todayRemoved = todayArticles.filter { art ->
            art.changeStatus == "REMOVED" ||
                (art.changeStatus == "AD_WITHDRAWN" && art.unitId.isNotBlank() && art.unitId in allRemovedUnitIds)
        }
        val combinedRemoved = removedHistory.filter { it.date != todayStr } + todayRemoved
        if (combinedRemoved.isEmpty()) return emptyList()

        val allDates = (existingDates + todayStr).distinct()
        val upsertsByKey = LinkedHashMap<String, RealTxInferenceEntity>()

        if (hasPhaseAUnregistered) {
            val reportA = RealTxListingMatcher.matchAll(
                transactions = existingRealTxs,
                removedArticles = combinedRemoved,
                latestArticles = todayArticles,
                pyeongs = pyeongs,
                officialPrices = effectiveOfficialPrices,
                snapshotDates = allDates
            )
            val pinsA = RealTxVerificationEngine.collectInferencesToPin(
                transactions = existingRealTxs,
                matchingReport = reportA,
                existingPins = existingPins,
                pyeongs = pyeongs,
                nowMillis = nowMillis
            )
            pinsA.forEach { upsertsByKey[it.inferenceKey] = it }
        }

        if (hasPhaseBUnregistered) {
            val mergedPins = (existingPins.associateBy { it.inferenceKey } + upsertsByKey).values.toList()
            val txsForMatching = effectiveRealTxs.mapIndexed { idx, tx ->
                if (tx.id > 0L) tx else tx.copy(id = idx + 1L)
            }
            val reportB = RealTxListingMatcher.matchAll(
                transactions = txsForMatching,
                removedArticles = combinedRemoved,
                latestArticles = todayArticles,
                pyeongs = pyeongs,
                officialPrices = effectiveOfficialPrices,
                snapshotDates = allDates
            )
            val pinsB = RealTxVerificationEngine.collectInferencesToPin(
                transactions = txsForMatching,
                matchingReport = reportB,
                existingPins = mergedPins,
                pyeongs = pyeongs,
                nowMillis = nowMillis
            )
            pinsB.forEach { upsertsByKey[it.inferenceKey] = it }
        }

        return upsertsByKey.values.toList()
    }

    /** 자동 동기화가 "가장 최근에 실행됐어야 하는" 예정 시각 (오늘 예정 시각이 지났으면 오늘, 아니면 어제) */
    private fun mostRecentScheduledTimeMillis(now: Long): Long {
        val settings = syncPreferences.settingsFlow.value
        return DailySchedule.mostRecentRunMillis(
            settings.syncHour,
            settings.syncMinute,
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault())
        )
    }

    /** 한 단지에서 알림 조건에 맞은 변동 목록 */
    data class ComplexAlerts(
        val complexNo: String,
        val complexName: String,
        val alerts: List<ListingAlert>
    )

    data class SyncRunResult(
        val log: SyncLogEntity,
        /**
         * 이번 실행에서 새로 수집한 단지들의 변동 알림 (건너뛴 단지는 포함되지 않음).
         * 같은 내용이 단지별 저장 직후 onComplexAlerts 로 이미 전달됩니다.
         */
        val alerts: List<ComplexAlerts>
    )

    /**
     * 등록된 모든 관심 단지를 차례로 동기화합니다.
     *
     * 자동 실행(알람·WorkManager)의 중복 방지:
     * - 가장 최근 예정 시각 이후에 이미 전체 동기화가 성공했다면 아무것도 하지 않고
     *   status = SKIPPED 인 로그를 (저장하지 않고) 돌려줍니다.
     * - 일부만 성공한 뒤의 재시도에서는 예정 시각 이후 이미 수집된 단지를 다시 요청하지 않습니다.
     * 수동 실행은 항상 모든 단지를 다시 수집합니다.
     *
     * @param onComplexAlerts 단지 하나의 저장이 끝날 때마다, 그 단지에 알릴 변동이 있으면 바로 호출됩니다.
     *   알림을 실행이 모두 끝난 뒤에 한꺼번에 보내면, 뒤 단지를 수집하다 작업이 중단되었을 때
     *   이미 저장된 단지의 알림이 사라집니다(재시도에서는 그 단지를 건너뛰므로 다시 만들어지지 않음).
     */
    suspend fun syncAllComplexes(
        triggerType: String,
        onComplexAlerts: suspend (ComplexAlerts) -> Unit = {}
    ): SyncRunResult = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val startedAt = System.currentTimeMillis()
            val isAutomatic = triggerType !in MANUAL_TRIGGERS
            val scheduledCutoff = mostRecentScheduledTimeMillis(startedAt)

            if (isAutomatic && syncPreferences.lastFullSyncSucceededAt >= scheduledCutoff) {
                return@withLock SyncRunResult(
                    log = SyncLogEntity(
                        startedAt = startedAt,
                        finishedAt = startedAt,
                        triggerType = triggerType,
                        status = STATUS_SKIPPED,
                        targetComplexCount = 0,
                        syncedComplexCount = 0,
                        totalArticlesFetched = 0,
                        message = "예정 시각 이후 이미 동기화되어 건너뜀"
                    ),
                    alerts = emptyList()
                )
            }

            val complexes = complexDao.getAllComplexes()
            val alertSettings = syncPreferences.alertSettingsFlow.value
            var successCount = 0
            var totalListings = 0
            var requestedCount = 0
            var consecutiveNetworkFailures = 0
            val failures = mutableListOf<String>()
            val alerts = mutableListOf<ComplexAlerts>()

            for ((index, complex) in complexes.withIndex()) {
                val alreadyDone = isAutomatic &&
                    complex.lastSyncedAt >= scheduledCutoff &&
                    !complex.lastSyncStatus.startsWith(SYNC_FAILED_PREFIX)
                if (alreadyDone) {
                    successCount++
                    totalListings += complex.dealCount + complex.leaseCount + complex.rentCount
                    continue
                }

                if (requestedCount > 0) delay(BETWEEN_COMPLEX_DELAY_MS)
                requestedCount++
                try {
                    val stored = syncSingleComplexLocked(complex.complexNo, TRIGGER_BATCH_CHILD)
                    val updated = stored.complex
                    successCount++
                    consecutiveNetworkFailures = 0
                    totalListings += updated.dealCount + updated.leaseCount + updated.rentCount

                    val complexAlerts = ListingAlertEvaluator.evaluate(
                        ListingUnit.fromArticles(stored.articleEntities),
                        alertSettings
                    )
                    if (complexAlerts.isNotEmpty()) {
                        val alertsForComplex = ComplexAlerts(updated.complexNo, updated.complexName, complexAlerts)
                        alerts.add(alertsForComplex)
                        deliverAlerts(onComplexAlerts, alertsForComplex)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures.add("${complex.complexName}: ${e.message ?: "알 수 없는 오류"}")
                    val reason = (e as? NaverFetchException)?.reason
                    if (reason == FetchFailureReason.NETWORK) {
                        consecutiveNetworkFailures++
                    } else {
                        consecutiveNetworkFailures = 0
                    }
                    // 요청 제한(429)은 즉시 중단. 네트워크 오류는 첫 단지부터 실패(오프라인)하거나
                    // 2개 단지 연속으로 실패한 경우에만 중단해, 단발성 연결 끊김이 남은 단지를 막지 않도록 합니다.
                    val shouldAbortRemaining = reason == FetchFailureReason.RATE_LIMITED ||
                        (reason == FetchFailureReason.NETWORK && (successCount == 0 || consecutiveNetworkFailures >= 2))
                    if (shouldAbortRemaining) {
                        val skipped = complexes.size - index - 1
                        if (skipped > 0) failures.add("나머지 ${skipped}개 단지는 시도하지 않음")
                        break
                    }
                }
            }

            val status = when {
                complexes.isEmpty() || successCount == complexes.size -> STATUS_SUCCESS
                successCount > 0 -> STATUS_PARTIAL
                else -> STATUS_FAILED
            }
            val message = when {
                complexes.isEmpty() -> "동기화할 관심 단지가 없습니다."
                status == STATUS_SUCCESS -> "${successCount}개 단지 · 매물 ${totalListings}건 동기화 완료"
                else -> "성공 $successCount · 실패 ${complexes.size - successCount}\n" + failures.joinToString("\n")
            }

            if (status == STATUS_SUCCESS) {
                syncPreferences.lastFullSyncSucceededAt = System.currentTimeMillis()
            }

            val log = SyncLogEntity(
                startedAt = startedAt,
                finishedAt = System.currentTimeMillis(),
                triggerType = triggerType,
                status = status,
                targetComplexCount = complexes.size,
                syncedComplexCount = successCount,
                totalArticlesFetched = totalListings,
                message = message
            )
            complexDao.recordSyncLog(log, SYNC_LOG_KEEP_COUNT)
            // 새로 받은 것이 있을 때만 자동 백업용 사본을 다시 만듭니다.
            if (requestedCount > 0 && successCount > 0) backupManager.refreshAutoBackupCopy()
            SyncRunResult(log = log, alerts = alerts)
        }
    }

    /** 알림 전달 중의 오류로 이미 저장이 끝난 단지를 실패로 세지 않도록 따로 감쌉니다. */
    private suspend fun deliverAlerts(
        onComplexAlerts: suspend (ComplexAlerts) -> Unit,
        alerts: ComplexAlerts
    ) {
        try {
            onComplexAlerts(alerts)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    // --- 세대별 호가 이력 · 내보내기 ---

    fun observeUnitHistory(complexNo: String, unitId: String): Flow<List<UnitHistoryPoint>> =
        complexDao.observeUnitHistory(complexNo, unitId).map { UnitHistoryBuilder.build(it) }

    /** 일별 추이를 CSV 로 [out] 에 씁니다. (Excel 용 BOM 포함) */
    suspend fun exportDailySnapshotsCsv(complexNo: String, out: Appendable) = withContext(Dispatchers.IO) {
        out.append(CsvExporter.UTF8_BOM)
        out.append(CsvExporter.dailySnapshotsCsv(complexDao.getAllDailySnapshots(complexNo)))
    }

    /**
     * 매물 기록 전체를 CSV 로 [out] 에 씁니다. (Excel 용 BOM 포함)
     * 기록은 광고 수 × 일수만큼 쌓이므로 하루치씩 읽어 바로 써서, 전체를 메모리에 올리지 않습니다.
     */
    suspend fun exportArticleSnapshotsCsv(complexNo: String, out: Appendable) = withContext(Dispatchers.IO) {
        out.append(CsvExporter.UTF8_BOM)
        out.append(CsvExporter.articleSnapshotsHeader())
        for (date in complexDao.getArticleSnapshotDates(complexNo)) {
            out.append(CsvExporter.articleSnapshotRows(complexDao.getArticleSnapshotsByDate(complexNo, date)))
        }
    }

    // --- 기록 백업 · 복원 ---

    /** 휴대폰 자동 백업에 실리는 사본의 상태 */
    val autoBackupState = backupManager.autoBackupState

    /** 현재 기록 전체를 백업 파일 형식으로 [out] 에 씁니다. */
    suspend fun writeBackup(out: OutputStream): BackupSummary = withContext(Dispatchers.IO) {
        val file = backupManager.newExportTempFile()
        try {
            // 기록을 읽는 동안만 잠그고, 느릴 수 있는 저장 위치(드라이브 등)로 보내는 것은 잠금 밖에서 합니다.
            val summary = syncMutex.withLock { backupManager.createBackupFile(file) }
            file.inputStream().use { it.copyTo(out) }
            summary
        } finally {
            file.delete()
        }
    }

    /**
     * [input] 의 백업 파일을 복원할 수 있는지 확인하고 내용을 요약해 돌려줍니다. 현재 기록은 바뀌지 않습니다.
     * 이어서 [restoreStagedBackup] 또는 [discardStagedBackup] 을 부릅니다.
     */
    suspend fun stageBackup(input: InputStream): BackupSummary = backupManager.stage(input)

    suspend fun discardStagedBackup() = backupManager.discardStaged()

    /** [stageBackup] 으로 확인해 둔 백업으로 현재 기록을 통째로 바꿉니다. */
    suspend fun restoreStagedBackup(): BackupSummary = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val summary = backupManager.applyStaged()
            onRecordsReplaced()
            backupManager.refreshAutoBackupCopy()
            summary
        }
    }

    /**
     * 앱을 켤 때 한 번 부릅니다.
     * 다시 설치했거나 기기를 옮긴 직후라면(기록은 비어 있고 자동 백업으로 돌아온 사본이 있음) 사본에서 복원하고,
     * 기록은 있는데 사본이 없으면 사본을 만들어 둡니다.
     */
    suspend fun prepareBackupOnStartup() = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            try {
                // 지난 실행에서 복원하려다 만 임시 파일이 있으면 치웁니다.
                backupManager.discardStaged()
                val existingComparison = complexDao.getComparisonState()
                val compareSlotCount = if (!existingComparison?.slotsJson.isNullOrBlank()) 1 else 0
                val action = BackupFormat.startupAction(
                    restoreChecked = backupManager.isAutoRestoreChecked,
                    complexCount = complexDao.countComplexes(),
                    copyExists = backupManager.hasAutoBackupCopy,
                    compareSlotCount = compareSlotCount
                )
                when (action) {
                    BackupFormat.StartupAction.RESTORE -> {
                        backupManager.stageAutoBackupCopy()
                        backupManager.applyStaged()
                        onRecordsReplaced()
                        // 시스템이 되돌려 놓은 사본은 수정 시각이 엉뚱하게(1970년) 찍히므로 지금 기록으로 다시 만듭니다.
                        backupManager.refreshAutoBackupCopy()
                    }
                    BackupFormat.StartupAction.MAKE_COPY -> backupManager.refreshAutoBackupCopy()
                    BackupFormat.StartupAction.NOTHING -> Unit
                }
                // 이전 버전(v6)이 SharedPreferences 에만 저장해 두었던 비교 슬롯이 있으면 DB로 이관합니다.
                val legacySlotsJson = syncPreferences.savedComparisonSlotsJson
                if (legacySlotsJson.isNotBlank()) {
                    if (complexDao.getComparisonState() == null) {
                        complexDao.upsertComparisonState(
                            ComparisonStateEntity(
                                slotsJson = legacySlotsJson,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        _recordsVersion.value += 1L
                        backupManager.refreshAutoBackupCopy()
                    }
                    syncPreferences.savedComparisonSlotsJson = ""
                }
                // 복원에 실패했을 때는 표시하지 않아, 기록이 비어 있는 동안 다음 실행에서 다시 시도합니다.
                backupManager.isAutoRestoreChecked = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** 기록이 백업의 것으로 바뀐 뒤, 기록에 딸린 상태를 맞춥니다. */
    private fun onRecordsReplaced() {
        // 백업 시점 이후의 날짜가 비어 있을 수 있으므로, 다음 자동 동기화가 "오늘은 이미 했다"고 건너뛰지 않게 합니다.
        syncPreferences.lastFullSyncSucceededAt = 0L
        // 기록을 복원했으면 예시 단지를 새로 넣을 이유가 없습니다.
        syncPreferences.isDefaultComplexHandled = true
        // 복원된 DB 의 단지 비교 상태가 그대로 쓰이도록 예전 SharedPreferences 값은 비웁니다.
        syncPreferences.savedComparisonSlotsJson = ""
        _recordsVersion.value += 1L
    }

    companion object {
        const val DEFAULT_COMPLEX_NO = "162257"

        const val TRIGGER_MANUAL = "MANUAL"
        const val TRIGGER_MANUAL_ADD = "MANUAL_ADD"
        const val TRIGGER_INITIAL = "INITIAL"
        const val TRIGGER_SCHEDULED_ALARM = "SCHEDULED_ALARM"
        const val TRIGGER_WORK_MANAGER = "WORK_MANAGER"
        private const val TRIGGER_BATCH_CHILD = "BATCH_CHILD"

        const val STATUS_SUCCESS = "SUCCESS"
        const val STATUS_PARTIAL = "PARTIAL"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_SKIPPED = "SKIPPED"

        private val MANUAL_TRIGGERS = setOf(TRIGGER_MANUAL, TRIGGER_MANUAL_ADD)
        private val SINGLE_SYNC_LOGGED_TRIGGERS = setOf(TRIGGER_MANUAL, TRIGGER_MANUAL_ADD, TRIGGER_INITIAL)

        private const val SYNC_FAILED_PREFIX = "수집 실패"
        private const val BETWEEN_COMPLEX_DELAY_MS = 1_000L
        private const val SUSPICIOUS_EMPTY_THRESHOLD = 10

        /** 스냅샷 날짜의 기준 시간대 (한국 부동산 매물의 "오늘") */
        private val SNAPSHOT_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

        // 화면에는 최근 100건만 보여주므로 그보다 넉넉히 남기고 오래된 동기화 기록은 지웁니다.
        private const val SYNC_LOG_KEEP_COUNT = 300

        // 종료된 매물이 다시 나왔을 때 "재등록"으로 이어 볼 기간. 이보다 오래 전에 종료된 매물과
        // 조건이 같은 새 매물은 재등록이 아니라 신규로 봅니다.
        private const val RELIST_LOOKBACK_DAYS = 60L
    }
}
