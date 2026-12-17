package com.naverland.tracker.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.naverland.tracker.NaverLandTrackerApp
import com.naverland.tracker.data.local.entity.ComparisonStateEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.data.repository.ComplexRepository
import com.naverland.tracker.util.ComplexComparisonEngine
import com.naverland.tracker.util.ComplexComparisonEngine.PeriodPreset
import com.naverland.tracker.util.NaverLandUrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class PersistedCompareSlot(
    val slotId: String,
    val colorIndex: Int,
    val complexNo: String,
    val complexName: String,
    val cortarAddress: String = "",
    val selectedAreaNos: Set<String> = emptySet(),
    val isBundleSelection: Boolean = true
)

data class CompareSlotUiModel(
    val slotId: String,
    val colorIndex: Int,
    val complexNo: String,
    val complexName: String,
    val cortarAddress: String,
    val isRegistered: Boolean,
    val isLoading: Boolean,
    val errorMessage: String?,
    val pyeongList: List<ComplexPyeongInfo>,
    val selectedAreaNos: Set<String>,
    val isBundleSelection: Boolean,
    val areaLabel: String
)

@OptIn(ExperimentalCoroutinesApi::class)
class ComplexCompareViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NaverLandTrackerApp
    private val repository = app.repository
    private val syncPreferences = app.syncPreferences
    private val gson = Gson()

    val minBoundDate: LocalDate = LocalDate.now(SEOUL_ZONE).minusYears(5)
    val maxBoundDate: LocalDate = LocalDate.now(SEOUL_ZONE)

    private val _slots = MutableStateFlow<List<PersistedCompareSlot>>(emptyList())
    val rawSlots: StateFlow<List<PersistedCompareSlot>> = _slots.asStateFlow()

    // 거래유형: "A1"(매매), "B1"(전세)
    private val _tradeTypeCode = MutableStateFlow("A1")
    val tradeTypeCode: StateFlow<String> = _tradeTypeCode.asStateFlow()

    // 원터치 기간 프리셋 (슬라이더를 직접 움직이면 null 로 전환)
    private val _selectedPreset = MutableStateFlow<PeriodPreset?>(PeriodPreset.YEAR_1)
    val selectedPreset: StateFlow<PeriodPreset?> = _selectedPreset.asStateFlow()

    private val _dateRange = MutableStateFlow(maxBoundDate.minusYears(1) to maxBoundDate)
    val dateRange: StateFlow<Pair<LocalDate, LocalDate>> = _dateRange.asStateFlow()

    // 상단 공통 평형대 프리셋 클릭 시 묶음(34평 전체)으로 맞출지 대표 단일 타입으로 맞출지
    private val _quickPresetAsBundle = MutableStateFlow(true)
    val quickPresetAsBundle: StateFlow<Boolean> = _quickPresetAsBundle.asStateFlow()

    // 상세 화면에서 'VS 비교'로 넘어왔을 때 단지가 1개뿐이면 단지 추가 창을 자동으로 띄우기 위한 신호
    private val _shouldOpenAddSheet = MutableStateFlow(false)
    val shouldOpenAddSheet: StateFlow<Boolean> = _shouldOpenAddSheet.asStateFlow()

    private val _statusToast = MutableStateFlow<String?>(null)
    val statusToast: StateFlow<String?> = _statusToast.asStateFlow()

    // 단지 검색 상태 (비교 화면 전용 검색창)
    private val _searchResults = MutableStateFlow<List<SearchComplexItem>>(emptyList())
    val searchResults: StateFlow<List<SearchComplexItem>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _registeringComplexNos = MutableStateFlow<Set<String>>(emptySet())
    val registeringComplexNos: StateFlow<Set<String>> = _registeringComplexNos.asStateFlow()

    private var searchJob: Job? = null
    private var initialSeedChecked = false
    private val _isHydrated = MutableStateFlow(false)

    // 미등록(Ad-hoc) 단지 런타임 상태 + DB 영구 캐시(백업·복원 대상)
    private data class AdHocCacheEntry(
        val overview: RemoteComplexOverview? = null,
        val todaySnapshots: List<DailySnapshotEntity> = emptyList(),
        val transactionsByAreaNo: Map<String, List<RealTransactionEntity>> = emptyMap(),
        val loadingBase: Boolean = false,
        val loadingAreaNos: Set<String> = emptySet(),
        val error: String? = null
    )

    private val _adHocCache = MutableStateFlow<Map<String, AdHocCacheEntry>>(emptyMap())

    private val dbCachesByNo: StateFlow<Map<String, ComplexRepository.DecodedComparisonCache>> =
        repository.observeDecodedComparisonCaches()
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val resolvedAdHocByNo: StateFlow<Map<String, AdHocCacheEntry>> = combine(
        _adHocCache,
        dbCachesByNo
    ) { memMap, dbMap ->
        val allKeys = memMap.keys + dbMap.keys
        allKeys.associateWith { complexNo ->
            val mem = memMap[complexNo]
            val db = dbMap[complexNo]
            val overview = mem?.overview ?: db?.overview
            val snapshots = if (mem != null && mem.todaySnapshots.isNotEmpty()) {
                mem.todaySnapshots
            } else {
                db?.snapshots.orEmpty()
            }
            val dbTxByArea = db?.transactions.orEmpty().groupBy { it.areaNo }
            val mergedTxByArea = dbTxByArea + mem?.transactionsByAreaNo.orEmpty()
            val loadingBase = mem?.loadingBase == true && overview == null
            val loadingAreaNos = mem?.loadingAreaNos.orEmpty().filterNot { it in mergedTxByArea }.toSet()
            val error = if (overview == null) mem?.error else null

            AdHocCacheEntry(
                overview = overview,
                todaySnapshots = snapshots,
                transactionsByAreaNo = mergedTxByArea,
                loadingBase = loadingBase,
                loadingAreaNos = loadingAreaNos,
                error = error
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val registeredComplexes: StateFlow<List<ComplexEntity>> = repository.observeAllComplexes()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // 슬롯에 포함된 등록 단지들의 DB 실거래가·일별 스냅샷 실시간 구독
    private data class RegisteredComplexData(
        val entity: ComplexEntity,
        val pyeongList: List<ComplexPyeongInfo>,
        val realTransactions: List<RealTransactionEntity>,
        val dailySnapshots: List<DailySnapshotEntity>
    )

    private val registeredDataByNo: StateFlow<Map<String, RegisteredComplexData>> = combine(
        _slots.map { list -> list.map { it.complexNo }.distinct() }.distinctUntilChanged(),
        registeredComplexes
    ) { slotNos, regList ->
        val regByNo = regList.associateBy { it.complexNo }
        slotNos.mapNotNull { regByNo[it] }
    }.flatMapLatest { activeEntities ->
        if (activeEntities.isEmpty()) {
            flowOf(emptyMap())
        } else {
            val perComplexFlows: List<Flow<RegisteredComplexData>> = activeEntities.map { entity ->
                val pyeongs = repository.parsePyeongList(entity.pyeongListJson)
                combine(
                    repository.observeRealTransactions(entity.complexNo),
                    repository.observeAllAreaSnapshots(entity.complexNo)
                ) { txs, snaps ->
                    RegisteredComplexData(
                        entity = entity,
                        pyeongList = pyeongs,
                        realTransactions = txs,
                        dailySnapshots = snaps
                    )
                }
            }
            combine(perComplexFlows) { array ->
                array.associateBy { it.entity.complexNo }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    init {
        // 앱 시작 시 및 백업 복원(recordsVersion 증가) 시 DB에 저장된 단지 비교 상태를 그대로 복원합니다.
        viewModelScope.launch {
            repository.recordsVersion.collect {
                hydrateFromDatabase()
            }
        }

        // 저장된 비교 상태가 아예 없을 때(최초 실행 또는 비교 데이터가 없는 구버전 백업 복원 직후)만
        // 등록된 관심 단지를 최대 2개까지 초기 슬롯으로 채워 둡니다.
        viewModelScope.launch {
            combine(_isHydrated, registeredComplexes) { hydrated, list ->
                hydrated to list
            }.collect { (hydrated, list) ->
                if (hydrated && !initialSeedChecked && list.isNotEmpty()) {
                    initialSeedChecked = true
                    if (_slots.value.isEmpty()) {
                        val seeded = list.take(2).mapIndexed { idx, entity ->
                            val pyeongs = repository.parsePyeongList(entity.pyeongListJson)
                            PersistedCompareSlot(
                                slotId = UUID.randomUUID().toString(),
                                colorIndex = idx % MAX_COMPARE_SLOTS,
                                complexNo = entity.complexNo,
                                complexName = entity.complexName,
                                cortarAddress = entity.cortarAddress,
                                selectedAreaNos = ComplexComparisonEngine.defaultAreaSelection(pyeongs, preferBundle = true),
                                isBundleSelection = true
                            )
                        }
                        updateAndPersistSlots(seeded)
                    }
                }
            }
        }

        // 미등록 단지 슬롯의 온디맨드 수집 자동 트리거 (DB 캐시에 당일 데이터가 있으면 재요청 생략)
        viewModelScope.launch {
            combine(_isHydrated, _slots, registeredComplexes, dbCachesByNo) { hydrated, slots, regList, _ ->
                Triple(hydrated, slots, regList.associateBy { it.complexNo })
            }.collect { (hydrated, slots, regByNo) ->
                if (!hydrated) return@collect
                slots.forEach { slot ->
                    val reg = regByNo[slot.complexNo]
                    if (reg == null) {
                        ensureAdHocLoaded(slot)
                    }
                }
            }
        }
    }

    private suspend fun hydrateFromDatabase() {
        _adHocCache.value = emptyMap()
        val saved = repository.getComparisonState()
        if (saved != null) {
            initialSeedChecked = true
            _slots.value = parseSlotsJson(saved.slotsJson)
            _tradeTypeCode.value = saved.tradeTypeCode.ifBlank { "A1" }
            _quickPresetAsBundle.value = saved.quickPresetAsBundle

            val preset = saved.periodPresetName
                .takeIf { it.isNotBlank() }
                ?.let { name -> PeriodPreset.values().find { it.name == name } }

            if (preset != null) {
                _selectedPreset.value = preset
                val start = maxBoundDate.minusMonths(preset.months).coerceAtLeast(minBoundDate)
                _dateRange.value = start to maxBoundDate
            } else if (saved.customStartDate.isNotBlank() && saved.customEndDate.isNotBlank()) {
                val parsedStart = runCatching { LocalDate.parse(saved.customStartDate) }.getOrNull()
                val parsedEnd = runCatching { LocalDate.parse(saved.customEndDate) }.getOrNull()
                if (parsedStart != null && parsedEnd != null) {
                    val clampedStart = parsedStart.coerceIn(minBoundDate, maxBoundDate)
                    val clampedEnd = parsedEnd.coerceIn(clampedStart, maxBoundDate)
                    _selectedPreset.value = null
                    _dateRange.value = clampedStart to clampedEnd
                } else {
                    applyDefaultPeriod()
                }
            } else {
                applyDefaultPeriod()
            }
        } else {
            val legacyJson = syncPreferences.savedComparisonSlotsJson
            if (legacyJson.isNotBlank()) {
                val legacySlots = parseSlotsJson(legacyJson)
                initialSeedChecked = true
                _slots.value = legacySlots
                applyDefaultPeriod()
                persistComparisonState()
                syncPreferences.savedComparisonSlotsJson = ""
            } else {
                initialSeedChecked = false
                _slots.value = emptyList()
                _tradeTypeCode.value = "A1"
                _quickPresetAsBundle.value = true
                applyDefaultPeriod()
            }
        }
        _isHydrated.value = true
    }

    private fun applyDefaultPeriod() {
        _selectedPreset.value = PeriodPreset.YEAR_1
        _dateRange.value = maxBoundDate.minusYears(1).coerceAtLeast(minBoundDate) to maxBoundDate
    }

    val slotUiModels: StateFlow<List<CompareSlotUiModel>> = combine(
        _slots,
        registeredDataByNo,
        resolvedAdHocByNo
    ) { slots, regMap, adHocMap ->
        slots.map { slot ->
            val reg = regMap[slot.complexNo]
            val adHoc = adHocMap[slot.complexNo]
            val pyeongs = reg?.pyeongList ?: adHoc?.overview?.pyeongList.orEmpty()
            val effectiveAreas = if (slot.selectedAreaNos.isEmpty() && pyeongs.isNotEmpty()) {
                ComplexComparisonEngine.defaultAreaSelection(pyeongs, preferBundle = true)
            } else {
                slot.selectedAreaNos
            }
            val name = reg?.entity?.complexName
                ?: adHoc?.overview?.complexName
                ?: slot.complexName
            val addr = reg?.entity?.cortarAddress
                ?: adHoc?.overview?.cortarAddress
                ?: slot.cortarAddress
            val loading = reg == null && (adHoc == null || adHoc.loadingBase || adHoc.loadingAreaNos.isNotEmpty())

            CompareSlotUiModel(
                slotId = slot.slotId,
                colorIndex = slot.colorIndex,
                complexNo = slot.complexNo,
                complexName = name,
                cortarAddress = addr,
                isRegistered = reg != null,
                isLoading = loading,
                errorMessage = if (reg == null) adHoc?.error else null,
                pyeongList = pyeongs,
                selectedAreaNos = effectiveAreas,
                isBundleSelection = slot.isBundleSelection,
                areaLabel = ComplexComparisonEngine.formatSlotAreaLabel(
                    pyeongList = pyeongs,
                    selectedAreaNos = effectiveAreas,
                    isBundleSelection = slot.isBundleSelection
                )
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 현재 비교 중인 단지들의 공통/대표 전용면적 대역 프리셋 목록 */
    val commonBandPresets: StateFlow<List<ComplexComparisonEngine.PyeongBand>> = slotUiModels
        .map { models -> ComplexComparisonEngine.extractCommonBandPresets(models.map { it.pyeongList }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val comparisonAnalysis: StateFlow<ComplexComparisonEngine.ComparisonAnalysis> = combine(
        _slots,
        registeredDataByNo,
        resolvedAdHocByNo,
        _tradeTypeCode,
        _dateRange
    ) { slots, regMap, adHocMap, tradeCode, (start, end) ->
        val inputs = slots.map { slot ->
            val reg = regMap[slot.complexNo]
            val adHoc = adHocMap[slot.complexNo]
            val pyeongs = reg?.pyeongList ?: adHoc?.overview?.pyeongList.orEmpty()
            val effectiveAreas = if (slot.selectedAreaNos.isEmpty() && pyeongs.isNotEmpty()) {
                ComplexComparisonEngine.defaultAreaSelection(pyeongs, preferBundle = true)
            } else {
                slot.selectedAreaNos
            }
            val adHocTxs = adHoc?.transactionsByAreaNo?.values?.flatten().orEmpty()
            val txs = if (reg != null && reg.realTransactions.isNotEmpty()) {
                reg.realTransactions
            } else {
                adHocTxs
            }
            val snaps = reg?.dailySnapshots ?: adHoc?.todaySnapshots.orEmpty()
            val name = reg?.entity?.complexName ?: adHoc?.overview?.complexName ?: slot.complexName

            ComplexComparisonEngine.ComparisonSlotInput(
                slotId = slot.slotId,
                colorIndex = slot.colorIndex,
                complexNo = slot.complexNo,
                complexName = name,
                isRegistered = reg != null,
                pyeongList = pyeongs,
                selectedAreaNos = effectiveAreas,
                isBundleSelection = slot.isBundleSelection,
                realTransactions = txs,
                dailySnapshots = snaps
            )
        }
        ComplexComparisonEngine.analyze(
            slots = inputs,
            tradeTypeCode = tradeCode,
            startDate = start,
            endDate = end
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ComplexComparisonEngine.ComparisonAnalysis(
            tradeTypeCode = "A1",
            startDate = maxBoundDate.minusYears(1),
            endDate = maxBoundDate,
            slots = emptyList(),
            gapsFromFirstSlot = emptyList()
        )
    )

    // --- 단지 슬롯 추가·제거·복제 ---

    fun addComplexSlot(
        complexNo: String,
        complexNameHint: String = "",
        addressHint: String = "",
        initialAreaNos: Set<String> = emptySet(),
        isBundle: Boolean = initialAreaNos.isEmpty()
    ) {
        initialSeedChecked = true
        val current = _slots.value
        if (current.size >= MAX_COMPARE_SLOTS) {
            _statusToast.value = "최대 ${MAX_COMPARE_SLOTS}개 슬롯까지 동시에 비교할 수 있습니다."
            return
        }

        val regEntity = registeredComplexes.value.find { it.complexNo == complexNo }
        val regPyeongs = regEntity?.let { repository.parsePyeongList(it.pyeongListJson) }.orEmpty()
        val cachedPyeongs = resolvedAdHocByNo.value[complexNo]?.overview?.pyeongList.orEmpty()
        val knownPyeongs = regPyeongs.ifEmpty { cachedPyeongs }

        val resolvedAreas = when {
            initialAreaNos.isNotEmpty() -> initialAreaNos
            knownPyeongs.isNotEmpty() -> ComplexComparisonEngine.defaultAreaSelection(knownPyeongs, preferBundle = true)
            else -> emptySet()
        }

        val cachedOverview = resolvedAdHocByNo.value[complexNo]?.overview
        val newSlot = PersistedCompareSlot(
            slotId = UUID.randomUUID().toString(),
            colorIndex = nextAvailableColorIndex(current),
            complexNo = complexNo,
            complexName = regEntity?.complexName
                ?: cachedOverview?.complexName
                ?: complexNameHint.ifBlank { "단지 #$complexNo" },
            cortarAddress = regEntity?.cortarAddress
                ?: cachedOverview?.cortarAddress
                ?: addressHint,
            selectedAreaNos = resolvedAreas,
            isBundleSelection = isBundle
        )
        updateAndPersistSlots(current + newSlot)
    }

    /** 같은 단지의 다른 타입(예: 84A vs 84B)을 나란히 비교할 수 있도록 슬롯을 복제합니다. */
    fun duplicateSlotForSubtypeComparison(slotId: String) {
        val current = _slots.value
        if (current.size >= MAX_COMPARE_SLOTS) {
            _statusToast.value = "최대 ${MAX_COMPARE_SLOTS}개 슬롯까지 동시에 비교할 수 있습니다."
            return
        }
        val source = current.find { it.slotId == slotId } ?: return
        val uiModel = slotUiModels.value.find { it.slotId == slotId }
        val pyeongs = uiModel?.pyeongList.orEmpty()

        // 원본과 다른 타입이 있으면 그 타입을 기본 선택해 바로 비교되게 합니다.
        val alternateArea = pyeongs.firstOrNull { it.areaNo !in source.selectedAreaNos }?.areaNo
            ?: pyeongs.firstOrNull()?.areaNo

        val copy = source.copy(
            slotId = UUID.randomUUID().toString(),
            colorIndex = nextAvailableColorIndex(current),
            selectedAreaNos = if (alternateArea != null) setOf(alternateArea) else source.selectedAreaNos,
            isBundleSelection = false
        )
        updateAndPersistSlots(current + copy)
        _statusToast.value = "'${source.complexName}'의 다른 타입 비교 슬롯을 추가했습니다."
    }

    fun removeSlot(slotId: String) {
        initialSeedChecked = true
        updateAndPersistSlots(_slots.value.filterNot { it.slotId == slotId })
    }

    /** 단지 상세 화면의 'VS 비교' 버튼으로 진입했을 때 호출 */
    fun startComparisonFromDetail(complexNo: String, selectedAreaNos: Set<String>) {
        initialSeedChecked = true
        val current = _slots.value
        val existingIdx = current.indexOfFirst { it.complexNo == complexNo }

        if (existingIdx >= 0) {
            if (selectedAreaNos.isNotEmpty()) {
                val updated = current.toMutableList()
                updated[existingIdx] = updated[existingIdx].copy(
                    selectedAreaNos = selectedAreaNos,
                    isBundleSelection = false
                )
                updateAndPersistSlots(updated)
            }
        } else {
            val baseList = if (current.size >= MAX_COMPARE_SLOTS) current.dropLast(1) else current
            val regEntity = registeredComplexes.value.find { it.complexNo == complexNo }
            val pyeongs = regEntity?.let { repository.parsePyeongList(it.pyeongListJson) }.orEmpty()
            val areas = selectedAreaNos.ifEmpty {
                ComplexComparisonEngine.defaultAreaSelection(pyeongs, preferBundle = true)
            }
            val newFirst = PersistedCompareSlot(
                slotId = UUID.randomUUID().toString(),
                colorIndex = nextAvailableColorIndex(baseList),
                complexNo = complexNo,
                complexName = regEntity?.complexName ?: "단지 #$complexNo",
                cortarAddress = regEntity?.cortarAddress.orEmpty(),
                selectedAreaNos = areas,
                isBundleSelection = selectedAreaNos.isEmpty()
            )
            updateAndPersistSlots(listOf(newFirst) + baseList)
        }

        if (_slots.value.size < 2) {
            _shouldOpenAddSheet.value = true
        }
    }

    fun consumeOpenAddSheetSignal() {
        _shouldOpenAddSheet.value = false
    }

    // --- 평형(묶음 / 개별 타입) 조작 ---

    fun setQuickPresetAsBundle(asBundle: Boolean) {
        _quickPresetAsBundle.value = asBundle
        persistComparisonState()
    }

    /** 상단 공통 전용면적 대역 칩 클릭 시 모든 슬롯의 평형을 해당 대역으로 일괄 맞춤 */
    fun applyBandPresetToAllSlots(bandKey: Int) {
        val asBundle = _quickPresetAsBundle.value
        val modelsById = slotUiModels.value.associateBy { it.slotId }
        val updated = _slots.value.map { slot ->
            val pyeongs = modelsById[slot.slotId]?.pyeongList.orEmpty()
            val matched = ComplexComparisonEngine.selectAreasForBand(pyeongs, bandKey, asBundle)
            if (matched != null && matched.isNotEmpty()) {
                slot.copy(selectedAreaNos = matched, isBundleSelection = asBundle)
            } else {
                slot
            }
        }
        updateAndPersistSlots(updated)
    }

    /** 특정 슬롯에 평형대 묶음(예: 84A·84B·83C 34평대 묶음) 적용 */
    fun selectSlotPyeongBand(slotId: String, band: ComplexComparisonEngine.PyeongBand) {
        val updated = _slots.value.map { slot ->
            if (slot.slotId == slotId) {
                slot.copy(selectedAreaNos = band.areaNos, isBundleSelection = true)
            } else {
                slot
            }
        }
        updateAndPersistSlots(updated)
    }

    /** 특정 슬롯에서 개별 타입을 다중 토글(예: 84A 단독 또는 84A+84B 선택) */
    fun toggleSlotIndividualArea(slotId: String, areaNo: String) {
        val updated = _slots.value.map { slot ->
            if (slot.slotId != slotId) return@map slot
            val nextAreas = if (slot.isBundleSelection) {
                // 묶음 상태에서 개별 타입을 누르면 해당 타입 단독 선택으로 즉시 전환해 직관적으로 좁힘
                setOf(areaNo)
            } else if (areaNo in slot.selectedAreaNos) {
                if (slot.selectedAreaNos.size > 1) slot.selectedAreaNos - areaNo else slot.selectedAreaNos
            } else {
                slot.selectedAreaNos + areaNo
            }
            slot.copy(selectedAreaNos = nextAreas, isBundleSelection = false)
        }
        updateAndPersistSlots(updated)
    }

    // --- 거래유형 및 기간 조작 ---

    fun selectTradeType(tradeTypeCode: String) {
        _tradeTypeCode.value = tradeTypeCode
        persistComparisonState()
    }

    fun selectPeriodPreset(preset: PeriodPreset) {
        _selectedPreset.value = preset
        val start = maxBoundDate.minusMonths(preset.months).coerceAtLeast(minBoundDate)
        _dateRange.value = start to maxBoundDate
        persistComparisonState()
    }

    fun updateDateRangeByFractions(startFraction: Float, endFraction: Float) {
        _selectedPreset.value = null
        _dateRange.value = ComplexComparisonEngine.fractionsToDates(
            minBound = minBoundDate,
            maxBound = maxBoundDate,
            startFraction = startFraction,
            endFraction = endFraction
        )
        persistComparisonState()
    }

    // --- 미등록 단지 검색 · 온디맨드 조회 · 관심 단지 등록 ---

    fun resetSearchState() {
        searchJob?.cancel()
        _searchResults.value = emptyList()
        _isSearching.value = false
        _searchError.value = null
    }

    fun onSearchInputChanged(rawInput: String) {
        searchJob?.cancel()
        _searchError.value = null
        _isSearching.value = false

        val parsed = NaverLandUrlParser.parseInput(rawInput)
        if (parsed.complexNo != null) {
            _searchResults.value = listOf(
                SearchComplexItem(
                    complexNo = parsed.complexNo,
                    complexName = "단지번호 ${parsed.complexNo}",
                    cortarAddress = "선택하면 즉시 시세·호가를 불러와 비교합니다"
                )
            )
            return
        }

        val keyword = parsed.searchKeyword.orEmpty()
        if (keyword.length < 2) {
            _searchResults.value = emptyList()
            return
        }

        searchJob = viewModelScope.launch {
            delay(400L)
            _isSearching.value = true
            try {
                _searchResults.value = repository.searchComplexes(keyword)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _searchResults.value = emptyList()
                _searchError.value = "검색 실패: ${e.message}"
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun retryAdHocSlot(complexNo: String) {
        _adHocCache.update { it - complexNo }
        _slots.value.filter { it.complexNo == complexNo }.forEach { ensureAdHocLoaded(it, forceRefresh = true) }
    }

    /** 비교 중인 미등록 단지를 관심 단지로 정식 등록(이후 매일 호가 범위 이력 자동 누적) */
    fun registerComplexToWatchlist(complexNo: String) {
        if (complexNo in _registeringComplexNos.value) return
        viewModelScope.launch {
            _registeringComplexNos.update { it + complexNo }
            try {
                repository.addAndSyncComplex(complexNo)
                    .onSuccess { entity ->
                        _statusToast.value = "'${entity.complexName}' 단지를 관심 단지에 등록했습니다."
                        // 정식 등록된 단지는 기본 테이블(complexes 등)에 저장되므로 비교 전용 캐시 정리
                        persistComparisonState()
                    }
                    .onFailure { err ->
                        _statusToast.value = "관심 단지 등록 실패: ${err.message}"
                    }
            } finally {
                _registeringComplexNos.update { it - complexNo }
            }
        }
    }

    fun clearStatusToast() {
        _statusToast.value = null
    }

    private fun ensureAdHocLoaded(slot: PersistedCompareSlot, forceRefresh: Boolean = false) {
        val complexNo = slot.complexNo
        val todayStr = LocalDate.now(SEOUL_ZONE).toString()
        val dbCached = dbCachesByNo.value[complexNo]
        val currentEntry = _adHocCache.value[complexNo]

        // DB 캐시에 오늘 수집된 개요·스냅샷이 이미 있다면 메모리 상태로 바로 채우고 누락된 평형의 실거래가만 보충합니다.
        if (!forceRefresh && currentEntry == null && dbCached?.overview != null && dbCached.cachedDate == todayStr) {
            val cachedTxMap = dbCached.transactions.groupBy { it.areaNo }
            _adHocCache.update { map ->
                map + (complexNo to AdHocCacheEntry(
                    overview = dbCached.overview,
                    todaySnapshots = dbCached.snapshots,
                    transactionsByAreaNo = cachedTxMap,
                    loadingBase = false,
                    error = null
                ))
            }
            val neededAreas = slot.selectedAreaNos.ifEmpty {
                ComplexComparisonEngine.defaultAreaSelection(dbCached.overview.pyeongList, preferBundle = true)
            }
            fetchMissingAdHocTransactions(complexNo, dbCached.overview.pyeongList, neededAreas, todayStr)
            return
        }

        if (currentEntry == null || (currentEntry.overview == null && !currentEntry.loadingBase && currentEntry.error == null)) {
            val seedTxMap = dbCached?.transactions.orEmpty().groupBy { it.areaNo }
            _adHocCache.update { map ->
                val base = map[complexNo] ?: AdHocCacheEntry(
                    overview = dbCached?.overview,
                    todaySnapshots = dbCached?.snapshots.orEmpty(),
                    transactionsByAreaNo = seedTxMap
                )
                map + (complexNo to base.copy(loadingBase = true, error = null))
            }
            viewModelScope.launch {
                try {
                    val snap = repository.fetchAdHocComplexSnapshot(complexNo)
                    val defaultAreas = ComplexComparisonEngine.defaultAreaSelection(snap.overview.pyeongList, preferBundle = true)

                    var mergedTransactions: List<RealTransactionEntity> = emptyList()
                    _adHocCache.update { map ->
                        val prev = map[complexNo] ?: AdHocCacheEntry()
                        val preservedTxs = if (prev.transactionsByAreaNo.isNotEmpty()) {
                            prev.transactionsByAreaNo
                        } else {
                            seedTxMap
                        }
                        mergedTransactions = preservedTxs.values.flatten()
                        map + (complexNo to prev.copy(
                            overview = snap.overview,
                            todaySnapshots = snap.todaySnapshots,
                            transactionsByAreaNo = preservedTxs,
                            loadingBase = false,
                            error = null
                        ))
                    }

                    // DB 비교 캐시에 즉시 저장하여 백업 파일(.db.gz) 생성 시 함께 담기게 합니다.
                    repository.saveComparisonComplexCache(
                        complexNo = complexNo,
                        overview = snap.overview,
                        snapshots = snap.todaySnapshots,
                        transactions = mergedTransactions,
                        cachedDate = todayStr
                    )

                    // 슬롯에 아직 선택 평형이 없었거나 임시 단지명이었다면 실제 개요 정보로 보강
                    val updatedSlots = _slots.value.map { s ->
                        if (s.complexNo == complexNo) {
                            s.copy(
                                complexName = snap.overview.complexName,
                                cortarAddress = snap.overview.cortarAddress,
                                selectedAreaNos = s.selectedAreaNos.ifEmpty { defaultAreas }
                            )
                        } else {
                            s
                        }
                    }
                    updateAndPersistSlots(updatedSlots)

                    // 이어서 해당 단지의 선택 평형 실거래가 수집
                    val allNeededAreas = updatedSlots
                        .filter { it.complexNo == complexNo }
                        .flatMap { it.selectedAreaNos }
                        .toSet()
                    fetchMissingAdHocTransactions(complexNo, snap.overview.pyeongList, allNeededAreas, todayStr)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _adHocCache.update { map ->
                        val prev = map[complexNo] ?: AdHocCacheEntry()
                        map + (complexNo to prev.copy(
                            loadingBase = false,
                            error = e.message ?: "단지 정보를 불러오지 못했습니다."
                        ))
                    }
                }
            }
            return
        }

        val overview = currentEntry.overview ?: return
        val neededAreas = slot.selectedAreaNos.ifEmpty {
            ComplexComparisonEngine.defaultAreaSelection(overview.pyeongList, preferBundle = true)
        }
        fetchMissingAdHocTransactions(complexNo, overview.pyeongList, neededAreas, todayStr)
    }

    private fun fetchMissingAdHocTransactions(
        complexNo: String,
        pyeongList: List<ComplexPyeongInfo>,
        requestedAreaNos: Set<String>,
        cachedDate: String
    ) {
        val entry = _adHocCache.value[complexNo] ?: return
        val missingAreaNos = requestedAreaNos - entry.transactionsByAreaNo.keys - entry.loadingAreaNos
        val targetPyeongs = pyeongList.filter { it.areaNo in missingAreaNos }
        if (targetPyeongs.isEmpty()) return

        val fetchingNos = targetPyeongs.map { it.areaNo }.toSet()
        _adHocCache.update { map ->
            val prev = map[complexNo] ?: return@update map
            map + (complexNo to prev.copy(loadingAreaNos = prev.loadingAreaNos + fetchingNos))
        }

        viewModelScope.launch {
            try {
                for (pyeong in targetPyeongs) {
                    val fetched = repository.fetchAdHocRealTransactions(complexNo, listOf(pyeong))
                    var latestEntry: AdHocCacheEntry? = null
                    _adHocCache.update { map ->
                        val prev = map[complexNo] ?: return@update map
                        val updated = prev.copy(
                            transactionsByAreaNo = prev.transactionsByAreaNo + (pyeong.areaNo to fetched),
                            loadingAreaNos = prev.loadingAreaNos - pyeong.areaNo
                        )
                        latestEntry = updated
                        map + (complexNo to updated)
                    }
                    val snapshotToSave = latestEntry
                    val overviewToSave = snapshotToSave?.overview
                    if (snapshotToSave != null && overviewToSave != null) {
                        repository.saveComparisonComplexCache(
                            complexNo = complexNo,
                            overview = overviewToSave,
                            snapshots = snapshotToSave.todaySnapshots,
                            transactions = snapshotToSave.transactionsByAreaNo.values.flatten(),
                            cachedDate = cachedDate
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _adHocCache.update { map ->
                    val prev = map[complexNo] ?: return@update map
                    map + (complexNo to prev.copy(
                        loadingAreaNos = prev.loadingAreaNos - fetchingNos,
                        error = e.message ?: "실거래가를 불러오지 못했습니다."
                    ))
                }
            }
        }
    }

    private fun nextAvailableColorIndex(existing: List<PersistedCompareSlot>): Int {
        val used = existing.map { it.colorIndex }.toSet()
        return (0 until MAX_COMPARE_SLOTS).firstOrNull { it !in used } ?: (existing.size % MAX_COMPARE_SLOTS)
    }

    private fun updateAndPersistSlots(newSlots: List<PersistedCompareSlot>) {
        _slots.value = newSlots
        persistComparisonState()
    }

    private fun persistComparisonState() {
        val slotsSnapshot = _slots.value
        val tradeSnapshot = _tradeTypeCode.value
        val presetSnapshot = _selectedPreset.value
        val (rangeStart, rangeEnd) = _dateRange.value
        val bundleSnapshot = _quickPresetAsBundle.value
        val registeredNos = registeredComplexes.value.map { it.complexNo }.toSet()
        val activeUnregisteredNos = slotsSnapshot.map { it.complexNo }.toSet() - registeredNos

        val entity = ComparisonStateEntity(
            slotsJson = gson.toJson(slotsSnapshot),
            tradeTypeCode = tradeSnapshot,
            periodPresetName = presetSnapshot?.name.orEmpty(),
            customStartDate = if (presetSnapshot == null) rangeStart.toString() else "",
            customEndDate = if (presetSnapshot == null) rangeEnd.toString() else "",
            quickPresetAsBundle = bundleSnapshot,
            updatedAt = System.currentTimeMillis()
        )
        viewModelScope.launch {
            repository.saveComparisonState(entity, activeUnregisteredNos)
        }
    }

    private fun parseSlotsJson(raw: String): List<PersistedCompareSlot> {
        if (raw.isBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<PersistedCompareSlot>>() {}.type
            gson.fromJson<List<PersistedCompareSlot>>(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val MAX_COMPARE_SLOTS = 5
        private val SEOUL_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
