package com.naverland.tracker.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naverland.tracker.NaverLandTrackerApp
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.RealTxInferenceEntity
import com.naverland.tracker.data.remote.NaverLandResponseParser
import com.naverland.tracker.data.remote.ReferenceReport
import android.net.Uri
import com.naverland.tracker.util.DetailFilterMatcher
import com.naverland.tracker.util.ListingUnit
import com.naverland.tracker.util.RealTxListingMatcher
import com.naverland.tracker.util.RealTxVerificationEngine
import com.naverland.tracker.util.TradeStats
import com.naverland.tracker.util.UnitHistoryPoint
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ArticleSortOrder(val label: String) {
    RECOMMENDED("변동·추천순"),
    PRICE_ASC("가격 싼순 ↓"),
    PRICE_DESC("가격 비싼순 ↑"),
    AREA_ASC("면적 작은순"),
    AREA_DESC("면적 큰순"),
    DATE_DESC("최신순")
}

@OptIn(ExperimentalCoroutinesApi::class)
class ComplexDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NaverLandTrackerApp
    private val repository = app.repository

    private val _selectedComplexNo = MutableStateFlow("")
    val selectedComplexNo: StateFlow<String> = _selectedComplexNo.asStateFlow()

    // 매물 현황을 볼 날짜 (YYYY-MM-DD). null 이면 가장 최근 기록.
    private val _selectedDate = MutableStateFlow<String?>(null)
    val selectedDate: StateFlow<String?> = _selectedDate.asStateFlow()

    // 호가 이력을 보려고 선택한 세대. null 이면 이력 창을 닫은 상태.
    private val _selectedUnit = MutableStateFlow<ListingUnit?>(null)
    val selectedUnit: StateFlow<ListingUnit?> = _selectedUnit.asStateFlow()

    // 평형(면적) 다중 선택 필터: 비어 있으면 전체 평형, 값이 있으면 선택한 pyeong areaNo 집합
    private val _selectedAreaNos = MutableStateFlow<Set<String>>(emptySet())
    val selectedAreaNos: StateFlow<Set<String>> = _selectedAreaNos.asStateFlow()

    // 동(Building) 다중 선택 필터: 비어 있으면 전체 동, 값이 있으면 선택한 동 이름 집합
    private val _selectedBuildings = MutableStateFlow<Set<String>>(emptySet())
    val selectedBuildings: StateFlow<Set<String>> = _selectedBuildings.asStateFlow()

    // 매물 거래유형 필터: "ALL", "A1"(매매), "B1"(전세), "B2"(월세)
    private val _selectedTradeType = MutableStateFlow("ALL")
    val selectedTradeType: StateFlow<String> = _selectedTradeType.asStateFlow()

    // 매물 변동 필터: "ALL", "RELISTED_ANY", "NEW", "PRICE_DOWN", "PRICE_UP", "VAGUE_FLOOR", "REMOVED"
    private val _selectedChangeFilter = MutableStateFlow("ALL")
    val selectedChangeFilter: StateFlow<String> = _selectedChangeFilter.asStateFlow()

    // 매물 정렬 기준 (가격 싼순, 비싼순, 변동순 등)
    private val _selectedSortOrder = MutableStateFlow(ArticleSortOrder.RECOMMENDED)
    val selectedSortOrder: StateFlow<ArticleSortOrder> = _selectedSortOrder.asStateFlow()

    // 실거래가 탭 전용 거래유형 필터 (매물 탭과 독립 운영하여 탭 전환 시 빈화면 방지)
    private val _selectedRealTradeType = MutableStateFlow("ALL")
    val selectedRealTradeType: StateFlow<String> = _selectedRealTradeType.asStateFlow()

    // 공시가격 탭 전용 연도 필터 (0: 전체, 그 외 수집된 공시가격 기준연도)
    private val _selectedOfficialYear = MutableStateFlow(0)
    val selectedOfficialYear: StateFlow<Int> = _selectedOfficialYear.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusToast = MutableStateFlow<String?>(null)
    val statusToast: StateFlow<String?> = _statusToast.asStateFlow()

    val complex: StateFlow<ComplexEntity?> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(null) else repository.observeComplex(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val pyeongList: StateFlow<List<ComplexPyeongInfo>> = complex
        .map { entity ->
            if (entity == null) emptyList() else repository.parsePyeongList(entity.pyeongListJson)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dailySnapshots: StateFlow<List<DailySnapshotEntity>> = combine(
        _selectedComplexNo,
        _selectedAreaNos
    ) { complexNo, areaNos ->
        complexNo to areaNos
    }.flatMapLatest { (complexNo, areaNos) ->
        when {
            complexNo.isBlank() -> flowOf(emptyList())
            areaNos.isEmpty() -> repository.observeDailySnapshots(complexNo, "ALL")
            areaNos.size == 1 -> repository.observeDailySnapshots(complexNo, areaNos.first())
            else -> repository.observeAllAreaSnapshots(complexNo).map { allSnapshots ->
                DetailFilterMatcher.aggregateDailySnapshots(allSnapshots, areaNos)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 기록이 있는 날짜 목록 (최신순)
    val availableDates: StateFlow<List<String>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeAvailableArticleDates(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 가장 최근 수집일의 광고 기록 (과거 날짜 칩을 보고 있을 때도 실거래 추론이 최신 활성 상태를 알 수 있도록 분리)
    private val latestSnapshotArticles: StateFlow<List<ArticleSnapshotEntity>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeLatestArticles(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 누적 노출 종료(REMOVED) 광고 기록 (실거래 ↔ 과거 매물 추론용)
    private val removedArticlesHistory: StateFlow<List<ArticleSnapshotEntity>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeRemovedArticles(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 선택한 날짜(없으면 최신)의 광고 기록
    private val allLatestArticles: StateFlow<List<ArticleSnapshotEntity>> = combine(
        _selectedComplexNo,
        _selectedDate,
        latestSnapshotArticles
    ) { no, date, latest -> Triple(no, date, latest) }
        .flatMapLatest { (no, date, latest) ->
            when {
                no.isBlank() -> flowOf(emptyList())
                date == null -> flowOf(latest)
                else -> repository.observeArticlesByDate(no, date)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 선택한 날짜(없으면 최신)의 일별 통계 — 선택한 평형 기준
    val snapshotForSelectedDate: StateFlow<DailySnapshotEntity?> = combine(
        dailySnapshots,
        _selectedDate
    ) { snapshots, date ->
        if (date == null) snapshots.lastOrNull() else snapshots.find { it.date == date }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // 선택한 세대의 날짜별 호가 이력
    val unitHistory: StateFlow<List<UnitHistoryPoint>> = combine(
        _selectedComplexNo,
        _selectedUnit
    ) { no, unit -> no to unit?.unitId }
        .flatMapLatest { (no, unitId) ->
            if (no.isBlank() || unitId == null) flowOf(emptyList())
            else repository.observeUnitHistory(no, unitId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 이 단지의 실거래가·공시가격 전체 (평형·동·연도 조건을 걸기 전)
    private val allRealTransactions: StateFlow<List<RealTransactionEntity>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeRealTransactions(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val allOfficialPrices: StateFlow<List<OfficialPriceEntity>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeOfficialPrices(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 공시가격이 수집된 기준연도 목록 (최신순). 연도 선택 칩은 이 목록으로 만듭니다. */
    val officialPriceYears: StateFlow<List<Int>> = allOfficialPrices
        .map { prices -> prices.map { it.baseYear }.distinct().sortedDescending() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 동(Building) 선택 목록. 실제로 수집된 매물·공시가격·실거래 기록에 나온 동만 보여줍니다(이름을 지어내지 않음).
    val buildingList: StateFlow<List<String>> = combine(
        allLatestArticles,
        allOfficialPrices,
        allRealTransactions
    ) { articles, officialPrices, transactions ->
        (articles.map { it.buildingName } + officialPrices.map { it.dongName } + transactions.map { it.buildingName })
            .map { it.trim() }
            .filter { it.isNotBlank() && !DetailFilterMatcher.isComplexWideLabel(it) }
            .distinctBy { DetailFilterMatcher.normalizeDong(it) }
            .sortedWith(
                compareBy<String> { NaverLandResponseParser.extractPrimaryNumber(it) }
                    .thenBy { NaverLandResponseParser.extractSecondaryNumber(it) }
                    .thenBy { it }
            )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class ArticleFilterCriteria(
        val areaNos: Set<String>,
        val buildings: Set<String>,
        val tradeType: String,
        val changeFilter: String,
        val sortOrder: ArticleSortOrder
    )

    private val filterCriteria = combine(
        _selectedAreaNos,
        _selectedBuildings,
        _selectedTradeType,
        _selectedChangeFilter,
        _selectedSortOrder
    ) { areaNos, buildings, tradeType, changeFilter, sortOrder ->
        ArticleFilterCriteria(areaNos, buildings, tradeType, changeFilter, sortOrder)
    }

    // 광고를 세대 단위로 묶은 목록 (같은 세대를 여러 중개사가 올린 광고는 카드 1장)
    private val allUnits: StateFlow<List<ListingUnit>> = allLatestArticles
        .map { ListingUnit.fromArticles(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 평형 필터 + 동별 필터 + 거래유형 필터 + 변동 필터 + 가격 정렬 적용 매물(세대) 목록
    val filteredUnits: StateFlow<List<ListingUnit>> = combine(
        allUnits,
        filterCriteria,
        pyeongList
    ) { units, criteria, pyeongs ->
        val filtered = units.filter { unit ->
            val article = unit.representative
            val matchArea = DetailFilterMatcher.matchesArea(
                selectedAreaNos = criteria.areaNos,
                pyeongs = pyeongs,
                itemAreaNo = article.areaNo,
                itemAreaName = article.areaName,
                itemExclusiveArea = article.exclusiveArea
            )
            val matchBuilding = DetailFilterMatcher.matchesListingBuilding(criteria.buildings, article.buildingName)
            val matchTrade = criteria.tradeType == "ALL" || article.tradeTypeCode == criteria.tradeType
            val matchChange = when (criteria.changeFilter) {
                "ALL" -> !unit.isRemoved
                "RELISTED_ANY" -> unit.isRelisted
                ArticleSnapshotEntity.CHANGE_PRICE_DOWN -> unit.isPriceDown
                ArticleSnapshotEntity.CHANGE_PRICE_UP -> unit.isPriceUp
                "VAGUE_FLOOR" -> !article.isExactFloor && !unit.isRemoved
                else -> unit.status == criteria.changeFilter
            }
            matchArea && matchBuilding && matchTrade && matchChange
        }

        when (criteria.sortOrder) {
            ArticleSortOrder.PRICE_ASC -> filtered.sortedWith(
                compareBy<ListingUnit> { it.representative.priceManwon }
                    .thenBy { it.representative.rentPriceManwon }
            )
            ArticleSortOrder.PRICE_DESC -> filtered.sortedWith(
                compareByDescending<ListingUnit> { it.representative.priceManwon }
                    .thenByDescending { it.representative.rentPriceManwon }
            )
            ArticleSortOrder.AREA_ASC -> filtered.sortedBy { it.representative.exclusiveArea }
            ArticleSortOrder.AREA_DESC -> filtered.sortedByDescending { it.representative.exclusiveArea }
            ArticleSortOrder.DATE_DESC -> filtered.sortedByDescending { it.representative.articleConfirmYmd }
            ArticleSortOrder.RECOMMENDED -> filtered
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 선택한 평형·동에 해당하는 세대 (거래유형·변동 조건은 걸지 않음)
    private val unitsInSelectedAreaAndBuilding: StateFlow<List<ListingUnit>> = combine(
        allUnits,
        _selectedAreaNos,
        _selectedBuildings,
        pyeongList
    ) { units, areaNos, buildings, pyeongs ->
        units.filter { unit ->
            val article = unit.representative
            DetailFilterMatcher.matchesArea(
                selectedAreaNos = areaNos,
                pyeongs = pyeongs,
                itemAreaNo = article.areaNo,
                itemAreaName = article.areaName,
                itemExclusiveArea = article.exclusiveArea
            ) && DetailFilterMatcher.matchesListingBuilding(buildings, article.buildingName)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 선택한 날짜·평형·동의 거래유형별 현황(건수, 호가 범위).
     * 목록과 같은 세대 목록에서 바로 계산하므로, 동을 골랐을 때도 요약 수치가 목록과 어긋나지 않습니다.
     */
    val listingStats: StateFlow<TradeStats> = unitsInSelectedAreaAndBuilding
        .map { units -> TradeStats.ofUnits(units.filter { !it.isRemoved }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TradeStats())

    val articleChangeSummary: StateFlow<Map<String, Int>> = unitsInSelectedAreaAndBuilding.map { filtered ->
        mapOf(
            "ACTIVE" to filtered.count { !it.isRemoved },
            "RELISTED_ANY" to filtered.count { it.isRelisted },
            ArticleSnapshotEntity.CHANGE_NEW to filtered.count { it.status == ArticleSnapshotEntity.CHANGE_NEW },
            ArticleSnapshotEntity.CHANGE_PRICE_DOWN to filtered.count { it.isPriceDown },
            ArticleSnapshotEntity.CHANGE_PRICE_UP to filtered.count { it.isPriceUp },
            "VAGUE_FLOOR" to filtered.count { !it.representative.isExactFloor && !it.isRemoved },
            ArticleSnapshotEntity.CHANGE_REMOVED to filtered.count { it.isRemoved }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // 실거래가: 선택한 평형·동 조건에 맞는 전체 실거래 (거래유형 필터 적용 전)
    private val realTransactionsInScope: StateFlow<List<RealTransactionEntity>> = combine(
        allRealTransactions,
        _selectedAreaNos,
        _selectedBuildings,
        pyeongList
    ) { list, areaNos, buildings, pyeongs ->
        list.filter { tx ->
            val matchArea = DetailFilterMatcher.matchesArea(
                selectedAreaNos = areaNos,
                pyeongs = pyeongs,
                itemAreaNo = tx.areaNo,
                itemAreaName = tx.areaName,
                itemExclusiveArea = tx.exclusiveArea
            )
            val matchBuilding = DetailFilterMatcher.matchesTransactionBuilding(buildings, tx.buildingName)
            matchArea && matchBuilding
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val realTradeCounts: StateFlow<Map<String, Int>> = realTransactionsInScope.map { list ->
        val valid = list.filter { !it.isCancelled }
        mapOf(
            "ALL" to valid.size,
            "A1" to valid.count { it.tradeTypeCode == "A1" },
            "B1" to valid.count { it.tradeTypeCode == "B1" },
            "B2" to valid.count { it.tradeTypeCode == "B2" },
            "CANCELLED" to list.count { it.isCancelled }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // 실거래가: 타입별 정확 매칭(동일 전용면적대 타 타입 혼입 방지) + 동 다중 필터 + 전용 거래유형 필터
    val realTransactions: StateFlow<List<RealTransactionEntity>> = combine(
        realTransactionsInScope,
        _selectedRealTradeType
    ) { list, realTradeType ->
        if (realTradeType == "ALL") list else list.filter { it.tradeTypeCode == realTradeType }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 실거래 내역과 DB 매물 스냅샷 이력을 교차 대조한 추정 매칭 결과 */
    val realTxMatchingReport: StateFlow<RealTxListingMatcher.MatchingReport> = combine(
        combine(
            allRealTransactions,
            removedArticlesHistory,
            latestSnapshotArticles
        ) { txs, removed, latest -> Triple(txs, removed, latest) },
        combine(
            pyeongList,
            allOfficialPrices,
            availableDates
        ) { pyeongs, officialPrices, dates -> Triple(pyeongs, officialPrices, dates) }
    ) { (txs, removed, latest), (pyeongs, officialPrices, dates) ->
        RealTxListingMatcher.matchAll(
            transactions = txs,
            removedArticles = removed,
            latestArticles = latest,
            pyeongs = pyeongs,
            officialPrices = officialPrices,
            snapshotDates = dates
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RealTxListingMatcher.MatchingReport())

    private val realTxInferences: StateFlow<List<RealTxInferenceEntity>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeRealTxInferences(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 등기 완료된 실거래의 동·호수 역산 및 미등기 시점 추론 적중 교차검증 결과 */
    val realTxVerificationReport: StateFlow<RealTxVerificationEngine.VerificationReport> = combine(
        allRealTransactions,
        realTxMatchingReport,
        realTxInferences,
        allOfficialPrices,
        pyeongList
    ) { txs, matching, pins, officialPrices, pyeongs ->
        RealTxVerificationEngine.evaluate(
            transactions = txs,
            matchingReport = matching,
            pinnedInferences = pins,
            officialPrices = officialPrices,
            pyeongs = pyeongs
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RealTxVerificationEngine.VerificationReport())

    // 공시가격: 타입별 정확 매칭 + 동 다중 매칭(101동 등) + 연도별 필터
    val officialPrices: StateFlow<List<OfficialPriceEntity>> = combine(
        allOfficialPrices,
        _selectedAreaNos,
        _selectedBuildings,
        _selectedOfficialYear,
        pyeongList
    ) { list, areaNos, buildings, selectedYear, pyeongs ->
        list.filter { op ->
            val matchArea = DetailFilterMatcher.matchesArea(
                selectedAreaNos = areaNos,
                pyeongs = pyeongs,
                itemAreaNo = op.areaNo,
                itemAreaName = op.areaName,
                itemExclusiveArea = op.exclusiveArea
            )
            val matchBuilding = DetailFilterMatcher.matchesOfficialPriceBuilding(buildings, op.dongName)
            val matchYear = selectedYear == 0 || op.baseYear == selectedYear

            matchArea && matchBuilding && matchYear
        }.sortedWith(
            compareByDescending<OfficialPriceEntity> { it.baseYear }
                .thenBy { NaverLandResponseParser.extractPrimaryNumber(it.dongName) }
                .thenBy { NaverLandResponseParser.extractSecondaryNumber(it.dongName) }
                .thenBy { it.dongName }
                .thenBy { NaverLandResponseParser.extractPrimaryNumber(it.hoName) }
                .thenBy { NaverLandResponseParser.extractSecondaryNumber(it.hoName) }
                .thenBy { it.hoName }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun loadComplex(complexNo: String) {
        if (_selectedComplexNo.value != complexNo) {
            _selectedComplexNo.value = complexNo
            _selectedDate.value = null
            _selectedUnit.value = null
            _selectedAreaNos.value = emptySet()
            _selectedBuildings.value = emptySet()
            _selectedTradeType.value = "ALL"
            _selectedChangeFilter.value = "ALL"
            _selectedSortOrder.value = ArticleSortOrder.RECOMMENDED
            _selectedRealTradeType.value = "ALL"
            _selectedOfficialYear.value = 0
            // 이전 단지에서 띄운 상태 문구가 다른 단지 화면에 남지 않게 합니다.
            _statusToast.value = null
        }
    }

    /** @param date YYYY-MM-DD, null 이면 가장 최근 기록 */
    fun selectDate(date: String?) {
        _selectedDate.value = date
    }

    fun showUnitHistory(unit: ListingUnit) {
        _selectedUnit.value = unit
    }

    fun dismissUnitHistory() {
        _selectedUnit.value = null
    }

    enum class ExportKind(val fileLabel: String) {
        DAILY("일별추이"),
        ARTICLES("매물기록")
    }

    /** 이 단지의 누적 기록을 사용자가 고른 위치(uri)에 CSV 파일로 저장합니다. */
    fun exportCsv(uri: Uri, kind: ExportKind) {
        val no = _selectedComplexNo.value
        if (no.isBlank()) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openOutputStream(uri)
                        ?: throw IOException("파일을 열 수 없습니다")
                    // 기록을 문자열 하나로 만들지 않고 파일에 바로 이어 씁니다.
                    stream.use { output ->
                        val writer = output.bufferedWriter(Charsets.UTF_8)
                        when (kind) {
                            ExportKind.DAILY -> repository.exportDailySnapshotsCsv(no, writer)
                            ExportKind.ARTICLES -> repository.exportArticleSnapshotsCsv(no, writer)
                        }
                        writer.flush()
                    }
                }
                _statusToast.value = "CSV 파일로 저장했습니다."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusToast.value = "내보내기 실패: ${e.message}"
            }
        }
    }

    fun toggleAreaNo(areaNo: String) {
        _selectedAreaNos.value = DetailFilterMatcher.toggleAreaSelection(_selectedAreaNos.value, areaNo)
    }

    fun toggleBuilding(building: String) {
        _selectedBuildings.value = DetailFilterMatcher.toggleBuildingSelection(_selectedBuildings.value, building)
    }

    fun selectTradeType(tradeType: String) {
        _selectedTradeType.value = tradeType
    }

    fun selectChangeFilter(filter: String) {
        _selectedChangeFilter.value = filter
    }

    fun selectSortOrder(order: ArticleSortOrder) {
        _selectedSortOrder.value = order
    }

    fun selectRealTradeType(tradeType: String) {
        _selectedRealTradeType.value = tradeType
    }

    fun selectOfficialYear(year: Int) {
        _selectedOfficialYear.value = year
    }

    fun resetFilters() {
        _selectedAreaNos.value = emptySet()
        _selectedBuildings.value = emptySet()
        _selectedTradeType.value = "ALL"
        _selectedRealTradeType.value = "ALL"
        _selectedOfficialYear.value = 0
        _selectedChangeFilter.value = "ALL"
    }

    fun clearStatusToast() {
        _statusToast.value = null
    }

    /**
     * @param forceReference true 이면 하루 1회 제한과 관계없이 실거래가·공시가격도 다시 받습니다.
     */
    fun refreshCurrentComplexNow(forceReference: Boolean = false) {
        val no = _selectedComplexNo.value
        if (no.isBlank() || _isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val updated = repository.syncSingleComplex(complexNo = no, forceReference = forceReference)
                _statusToast.value = if (forceReference && updated.referenceSyncReport.isNotBlank()) {
                    updated.referenceSyncReport.lineSequence().joinToString(" · ") { ReferenceReport.headline(it) }
                } else {
                    "방금 동기화했습니다."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _statusToast.value = "동기화 실패: ${e.message}"
            } finally {
                _isRefreshing.value = false
            }
        }
    }
}
