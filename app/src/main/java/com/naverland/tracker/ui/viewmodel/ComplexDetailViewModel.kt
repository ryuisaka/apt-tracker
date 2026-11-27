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
import com.naverland.tracker.data.remote.NaverLandResponseParser
import com.naverland.tracker.data.remote.ReferenceReport
import android.net.Uri
import com.naverland.tracker.util.CsvExporter
import com.naverland.tracker.util.ListingUnit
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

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

    // 평형(면적) 필터: "ALL" 또는 pyeong areaNo (예: "1", "4")
    private val _selectedAreaNo = MutableStateFlow("ALL")
    val selectedAreaNo: StateFlow<String> = _selectedAreaNo.asStateFlow()

    // 동(Building) 필터: "ALL" 또는 "101동", "108동" 등
    private val _selectedBuilding = MutableStateFlow("ALL")
    val selectedBuilding: StateFlow<String> = _selectedBuilding.asStateFlow()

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

    // 공시가격 탭 전용 연도 필터 (0: 전체, 2026, 2025, 2024)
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
        _selectedAreaNo
    ) { complexNo, areaNo ->
        complexNo to areaNo
    }.flatMapLatest { (complexNo, areaNo) ->
        if (complexNo.isBlank()) flowOf(emptyList())
        else repository.observeDailySnapshots(complexNo, areaNo)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 기록이 있는 날짜 목록 (최신순)
    val availableDates: StateFlow<List<String>> = _selectedComplexNo
        .flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeAvailableArticleDates(no)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 선택한 날짜(없으면 최신)의 광고 기록
    private val allLatestArticles: StateFlow<List<ArticleSnapshotEntity>> = combine(
        _selectedComplexNo,
        _selectedDate
    ) { no, date -> no to date }
        .flatMapLatest { (no, date) ->
            when {
                no.isBlank() -> flowOf(emptyList())
                date == null -> repository.observeLatestArticles(no)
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

    // 단지에 존재하는 동(Building) 목록 자동 추출 (예: ["101동", "102동", ..., "112동"])
    val buildingList: StateFlow<List<String>> = combine(
        allLatestArticles,
        complex
    ) { articles, complexEntity ->
        val fromArticles = articles.map { it.buildingName.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val list = if (fromArticles.isNotEmpty()) {
            fromArticles
        } else {
            val dongCount = complexEntity?.totalDongCount ?: 0
            if (dongCount > 0) (1..dongCount).map { "${100 + it}동" } else emptyList()
        }

        list.sortedWith { a, b ->
            val numA = a.filter { it.isDigit() }.toIntOrNull() ?: 0
            val numB = b.filter { it.isDigit() }.toIntOrNull() ?: 0
            numA.compareTo(numB)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class ArticleFilterCriteria(
        val areaNo: String,
        val building: String,
        val tradeType: String,
        val changeFilter: String,
        val sortOrder: ArticleSortOrder
    )

    private val filterCriteria = combine(
        _selectedAreaNo,
        _selectedBuilding,
        _selectedTradeType,
        _selectedChangeFilter,
        _selectedSortOrder
    ) { areaNo, building, tradeType, changeFilter, sortOrder ->
        ArticleFilterCriteria(areaNo, building, tradeType, changeFilter, sortOrder)
    }

    // 광고를 세대 단위로 묶은 목록 (같은 세대를 여러 중개사가 올린 광고는 카드 1장)
    private val allUnits: StateFlow<List<ListingUnit>> = allLatestArticles
        .map { ListingUnit.fromArticles(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 평형 필터 + 동별 필터 + 거래유형 필터 + 변동 필터 + 가격 정렬 적용 매물(세대) 목록
    val filteredUnits: StateFlow<List<ListingUnit>> = combine(
        allUnits,
        filterCriteria
    ) { units, criteria ->
        val filtered = units.filter { unit ->
            val article = unit.representative
            val matchArea = criteria.areaNo == "ALL" || article.areaNo == criteria.areaNo
            val matchBuilding = criteria.building == "ALL" || normalizeDong(article.buildingName) == normalizeDong(criteria.building)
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

    val articleChangeSummary: StateFlow<Map<String, Int>> = combine(
        allUnits,
        _selectedAreaNo,
        _selectedBuilding
    ) { units, areaNo, building ->
        val filtered = units.filter {
            (areaNo == "ALL" || it.representative.areaNo == areaNo) &&
                (building == "ALL" || normalizeDong(it.representative.buildingName) == normalizeDong(building))
        }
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

    // 실거래가: 평형 ID 불일치 방지(areaName & exclusiveArea 병행 대조) + 동 필터 + 전용 거래유형 필터
    val realTransactions: StateFlow<List<RealTransactionEntity>> = combine(
        _selectedComplexNo.flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeRealTransactions(no)
        },
        _selectedAreaNo,
        _selectedBuilding,
        _selectedRealTradeType,
        pyeongList
    ) { list, areaNo, building, realTradeType, pyeongs ->
        val selectedPyeong = pyeongs.find { it.areaNo == areaNo }

        list.filter { tx ->
            val matchArea = if (areaNo == "ALL") {
                true
            } else {
                tx.areaNo == areaNo || (selectedPyeong != null && (
                    tx.areaName == selectedPyeong.areaName ||
                        tx.areaName.removeSuffix("㎡") == selectedPyeong.areaName.removeSuffix("㎡") ||
                        abs(tx.exclusiveArea - selectedPyeong.exclusiveAreaDouble) < 1.0
                ))
            }

            val matchBuilding = building == "ALL" || tx.buildingName.isBlank() ||
                normalizeDong(tx.buildingName) == normalizeDong(building)

            val matchTrade = realTradeType == "ALL" || tx.tradeTypeCode == realTradeType

            matchArea && matchBuilding && matchTrade
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 공시가격: 평형 ID 불일치 방지 + 동별 매칭(101동 등) + 연도별 필터
    val officialPrices: StateFlow<List<OfficialPriceEntity>> = combine(
        _selectedComplexNo.flatMapLatest { no ->
            if (no.isBlank()) flowOf(emptyList()) else repository.observeOfficialPrices(no)
        },
        _selectedAreaNo,
        _selectedBuilding,
        _selectedOfficialYear,
        pyeongList
    ) { list, areaNo, building, selectedYear, pyeongs ->
        val selectedPyeong = pyeongs.find { it.areaNo == areaNo }

        list.filter { op ->
            val matchArea = if (areaNo == "ALL") {
                true
            } else {
                op.areaNo == areaNo || (selectedPyeong != null && (
                    op.areaName.contains(selectedPyeong.areaName.removeSuffix("㎡")) ||
                        selectedPyeong.areaName.contains(op.areaName.removeSuffix("㎡")) ||
                        abs(op.exclusiveArea - selectedPyeong.exclusiveAreaDouble) < 1.0
                ))
            }

            val matchBuilding = building == "ALL" ||
                op.dongName.contains(normalizeDong(building)) ||
                op.dongName.contains("전체") ||
                op.dongName.contains("평균")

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
            _selectedAreaNo.value = "ALL"
            _selectedBuilding.value = "ALL"
            _selectedTradeType.value = "ALL"
            _selectedChangeFilter.value = "ALL"
            _selectedSortOrder.value = ArticleSortOrder.RECOMMENDED
            _selectedRealTradeType.value = "ALL"
            _selectedOfficialYear.value = 0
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
                val csv = when (kind) {
                    ExportKind.DAILY -> repository.buildDailySnapshotsCsv(no)
                    ExportKind.ARTICLES -> repository.buildArticleSnapshotsCsv(no)
                }
                withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openOutputStream(uri)
                        ?: throw IOException("파일을 열 수 없습니다")
                    stream.use {
                        it.write((CsvExporter.UTF8_BOM + csv).toByteArray(Charsets.UTF_8))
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

    fun selectAreaNo(areaNo: String) {
        _selectedAreaNo.value = areaNo
    }

    fun selectBuilding(building: String) {
        _selectedBuilding.value = building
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
        _selectedAreaNo.value = "ALL"
        _selectedBuilding.value = "ALL"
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

    private fun normalizeDong(dong: String): String {
        return dong.trim().removeSuffix("동").trim()
    }
}
