package com.naverland.tracker.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.ui.components.MultiComplexAskingRangeChart
import com.naverland.tracker.ui.components.MultiComplexRealTxChart
import com.naverland.tracker.ui.components.comparisonSlotColor
import com.naverland.tracker.ui.theme.DealBlue
import com.naverland.tracker.ui.theme.LeaseTeal
import com.naverland.tracker.ui.theme.PriceDownBlue
import com.naverland.tracker.ui.theme.PriceUpRed
import com.naverland.tracker.ui.viewmodel.CompareSlotUiModel
import com.naverland.tracker.ui.viewmodel.ComplexCompareViewModel
import com.naverland.tracker.util.ComplexComparisonEngine
import com.naverland.tracker.util.ComplexComparisonEngine.PairwiseGapSummary
import com.naverland.tracker.util.ComplexComparisonEngine.PeriodPreset
import com.naverland.tracker.util.ComplexComparisonEngine.SlotComparisonSummary
import com.naverland.tracker.util.PriceParser
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComplexCompareScreen(
    viewModel: ComplexCompareViewModel,
    onOpenComplexDetail: (String) -> Unit
) {
    val slots by viewModel.slotUiModels.collectAsState()
    val commonBands by viewModel.commonBandPresets.collectAsState()
    val quickPresetAsBundle by viewModel.quickPresetAsBundle.collectAsState()
    val tradeTypeCode by viewModel.tradeTypeCode.collectAsState()
    val selectedPreset by viewModel.selectedPreset.collectAsState()
    val dateRange by viewModel.dateRange.collectAsState()
    val analysis by viewModel.comparisonAnalysis.collectAsState()
    val registeredComplexes by viewModel.registeredComplexes.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val searchError by viewModel.searchError.collectAsState()
    val registeringNos by viewModel.registeringComplexNos.collectAsState()
    val shouldOpenAddSheet by viewModel.shouldOpenAddSheet.collectAsState()
    val statusToast by viewModel.statusToast.collectAsState()

    var showAddComplexSheet by remember { mutableStateOf(false) }
    var editingPyeongSlotId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(shouldOpenAddSheet) {
        if (shouldOpenAddSheet) {
            viewModel.consumeOpenAddSheetSignal()
            viewModel.resetSearchState()
            showAddComplexSheet = true
        }
    }

    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(4_500L)
            viewModel.clearStatusToast()
        }
    }

    val tradeLabel = if (tradeTypeCode == "B1") "전세" else "매매"

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "단지 시세·호가 비교",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "단지·평형별 실거래가 및 호가 범위 변화 비교",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (slots.size < ComplexCompareViewModel.MAX_COMPARE_SLOTS) {
                        TextButton(
                            onClick = {
                                viewModel.resetSearchState()
                                showAddComplexSheet = true
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("단지 추가", fontWeight = FontWeight.Bold)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!statusToast.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusToast.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }
            }

            // 1단계: 비교 대상 단지 + 평형(묶음/개별 타입) 슬롯 구성 카드
            item {
                ComparisonSlotsCard(
                    slots = slots,
                    commonBands = commonBands,
                    quickPresetAsBundle = quickPresetAsBundle,
                    registeringNos = registeringNos,
                    onOpenAddSheet = {
                        viewModel.resetSearchState()
                        showAddComplexSheet = true
                    },
                    onOpenSlotPyeongPicker = { slotId -> editingPyeongSlotId = slotId },
                    onRemoveSlot = { viewModel.removeSlot(it) },
                    onRetrySlot = { viewModel.retryAdHocSlot(it) },
                    onRegisterWatchlist = { viewModel.registerComplexToWatchlist(it) },
                    onOpenDetail = { complexNo, isRegistered ->
                        if (isRegistered) onOpenComplexDetail(complexNo)
                    },
                    onTogglePresetMode = { viewModel.setQuickPresetAsBundle(it) },
                    onSelectBandPreset = { viewModel.applyBandPresetToAllSlots(it) }
                )
            }

            if (slots.size < 2) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "비교할 단지를 2개 이상 선택해 주세요",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "등록된 관심 단지뿐 아니라 다른 단지도 바로 검색해 평형별 실거래가와 호가 범위를 비교할 수 있습니다.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    viewModel.resetSearchState()
                                    showAddComplexSheet = true
                                }
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("비교 단지 추가하기")
                            }
                        }
                    }
                }
            } else {
                // 2단계: 거래유형(매매/전세) + 원터치 기간 칩 + 양방향 RangeSlider 카드
                item {
                    PeriodAndTradeControlCard(
                        tradeTypeCode = tradeTypeCode,
                        selectedPreset = selectedPreset,
                        minBoundDate = viewModel.minBoundDate,
                        maxBoundDate = viewModel.maxBoundDate,
                        startDate = dateRange.first,
                        endDate = dateRange.second,
                        onSelectTradeType = { viewModel.selectTradeType(it) },
                        onSelectPreset = { viewModel.selectPeriodPreset(it) },
                        onSliderRangeChange = { s, e -> viewModel.updateDateRangeByFractions(s, e) }
                    )
                }

                // 3단계: 실거래가 변화 비교 차트
                item {
                    MultiComplexRealTxChart(
                        tradeLabel = tradeLabel,
                        startDate = analysis.startDate,
                        endDate = analysis.endDate,
                        slots = analysis.slots
                    )
                }

                // 4단계: 호가 범위(최저~최고) 변화 비교 차트
                item {
                    MultiComplexAskingRangeChart(
                        tradeLabel = tradeLabel,
                        slots = analysis.slots
                    )
                }

                // 5단계: 기간 내 증감액·증감률 및 단지 간 가격 격차(Gap) 요약표
                item {
                    PeriodSummaryAndGapCard(
                        tradeLabel = tradeLabel,
                        slots = analysis.slots,
                        gaps = analysis.gapsFromFirstSlot
                    )
                }
            }
        }
    }

    if (showAddComplexSheet) {
        AddCompareComplexSheet(
            registeredComplexes = registeredComplexes,
            alreadySelectedNos = slots.map { it.complexNo }.toSet(),
            searchResults = searchResults,
            isSearching = isSearching,
            errorMessage = searchError,
            onSearchInputChange = { viewModel.onSearchInputChanged(it) },
            onSelectComplex = { no, name, addr ->
                viewModel.addComplexSlot(complexNo = no, complexNameHint = name, addressHint = addr)
                showAddComplexSheet = false
            },
            onDismiss = { showAddComplexSheet = false }
        )
    }

    val editingSlot = slots.find { it.slotId == editingPyeongSlotId }
    if (editingSlot != null) {
        SlotPyeongPickerSheet(
            slot = editingSlot,
            canDuplicateSlot = slots.size < ComplexCompareViewModel.MAX_COMPARE_SLOTS && editingSlot.pyeongList.size >= 2,
            onSelectBandBundle = { band ->
                viewModel.selectSlotPyeongBand(editingSlot.slotId, band)
                editingPyeongSlotId = null
            },
            onToggleIndividualArea = { areaNo ->
                viewModel.toggleSlotIndividualArea(editingSlot.slotId, areaNo)
            },
            onDuplicateForSubtype = {
                viewModel.duplicateSlotForSubtypeComparison(editingSlot.slotId)
                editingPyeongSlotId = null
            },
            onDismiss = { editingPyeongSlotId = null }
        )
    }
}

@Composable
private fun ComparisonSlotsCard(
    slots: List<CompareSlotUiModel>,
    commonBands: List<ComplexComparisonEngine.PyeongBand>,
    quickPresetAsBundle: Boolean,
    registeringNos: Set<String>,
    onOpenAddSheet: () -> Unit,
    onOpenSlotPyeongPicker: (String) -> Unit,
    onRemoveSlot: (String) -> Unit,
    onRetrySlot: (String) -> Unit,
    onRegisterWatchlist: (String) -> Unit,
    onOpenDetail: (String, Boolean) -> Unit,
    onTogglePresetMode: (Boolean) -> Unit,
    onSelectBandPreset: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "비교 대상 단지 (${slots.size}/${ComplexCompareViewModel.MAX_COMPARE_SLOTS})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "평형 칩을 눌러 묶음·개별 타입 변경",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 공통 평형대 원터치 맞춤 바
            if (slots.size >= 2 && commonBands.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "공통 평형대 일괄 맞춤",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (quickPresetAsBundle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.clickable { onTogglePresetMode(true) }
                                ) {
                                    Text(
                                        text = "평형 묶음",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (quickPresetAsBundle) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (!quickPresetAsBundle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.clickable { onTogglePresetMode(false) }
                                ) {
                                    Text(
                                        text = "단일 타입",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (!quickPresetAsBundle) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            commonBands.forEach { band ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.clickable { onSelectBandPreset(band.bandKey) }
                                ) {
                                    Text(
                                        text = band.shortPresetLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                slots.forEachIndexed { idx, slot ->
                    val slotColor = comparisonSlotColor(slot.colorIndex)
                    val isRegistering = slot.complexNo in registeringNos

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = slotColor.copy(alpha = 0.07f),
                        border = BorderStroke(1.dp, slotColor.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable(enabled = slot.isRegistered) {
                                            onOpenDetail(slot.complexNo, slot.isRegistered)
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .background(slotColor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (idx == 0 && slots.size >= 2) {
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = slotColor.copy(alpha = 0.18f)
                                                ) {
                                                    Text(
                                                        text = "기준",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = slotColor,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(5.dp))
                                            }
                                            Text(
                                                text = slot.complexName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (slot.cortarAddress.isNotBlank()) {
                                            Text(
                                                text = slot.cortarAddress,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (slot.isLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = slotColor
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    IconButton(
                                        onClick = { onRemoveSlot(slot.slotId) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "비교 제외",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 평형 선택 버튼 (묶음/개별 타입 표시)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, slotColor.copy(alpha = 0.45f)),
                                    modifier = Modifier.clickable(enabled = slot.pyeongList.isNotEmpty()) {
                                        onOpenSlotPyeongPicker(slot.slotId)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (slot.isBundleSelection && slot.selectedAreaNos.size > 1) {
                                            Icon(
                                                imageVector = Icons.Default.Layers,
                                                contentDescription = null,
                                                tint = slotColor,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }
                                        Text(
                                            text = slot.areaLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = slotColor
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = null,
                                            tint = slotColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                if (slot.errorMessage != null) {
                                    TextButton(onClick = { onRetrySlot(slot.complexNo) }) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("다시 시도", style = MaterialTheme.typography.labelSmall)
                                    }
                                } else if (!slot.isRegistered) {
                                    TextButton(
                                        onClick = { onRegisterWatchlist(slot.complexNo) },
                                        enabled = !isRegistering,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.BookmarkAdd,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isRegistering) "등록 중..." else "관심 등록",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }

                            if (slot.errorMessage != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = slot.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                if (slots.size < ComplexCompareViewModel.MAX_COMPARE_SLOTS) {
                    OutlinedButton(
                        onClick = onOpenAddSheet,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("비교할 단지 추가 (관심 단지 · 검색)")
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodAndTradeControlCard(
    tradeTypeCode: String,
    selectedPreset: PeriodPreset?,
    minBoundDate: LocalDate,
    maxBoundDate: LocalDate,
    startDate: LocalDate,
    endDate: LocalDate,
    onSelectTradeType: (String) -> Unit,
    onSelectPreset: (PeriodPreset) -> Unit,
    onSliderRangeChange: (Float, Float) -> Unit
) {
    val sliderRange = remember(minBoundDate, maxBoundDate, startDate, endDate) {
        ComplexComparisonEngine.datesToFractions(minBoundDate, maxBoundDate, startDate, endDate)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // 거래유형 전환 (매매 / 전세)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "A1" to "매매 비교",
                        "B1" to "전세 비교"
                    ).forEach { (code, label) ->
                        val isSelected = tradeTypeCode == code
                        val accent = if (code == "B1") LeaseTeal else DealBlue
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectTradeType(code) },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }

                Text(
                    text = if (selectedPreset != null) "최근 ${selectedPreset.label}" else "직접 지정 구간",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            // 1) 원터치 기간 칩
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PeriodPreset.entries.forEach { preset ->
                    val selected = selectedPreset == preset
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 2) 선택 구간 요약 배지 + 양방향 RangeSlider
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "조회 기간",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = ComplexComparisonEngine.formatDurationSummary(startDate, endDate),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            RangeSlider(
                value = sliderRange,
                onValueChange = { range ->
                    onSliderRangeChange(range.start, range.endInclusive)
                },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format("%04d.%02d", minBoundDate.year, minBoundDate.monthValue),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "양쪽 핸들을 드래그해 시작·종료 시점 조절",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "오늘",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PeriodSummaryAndGapCard(
    tradeLabel: String,
    slots: List<SlotComparisonSummary>,
    gaps: List<PairwiseGapSummary>
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "선택 기간 $tradeLabel 변화 및 단지 간 격차(Gap) 요약",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // 1) 기준 단지 대비 가격 격차 요약
            if (gaps.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                val baseLabel = gaps.first().baseLabel
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "기준 단지($baseLabel) 대비 가격 차이",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        gaps.forEach { gap ->
                            val targetColor = comparisonSlotColor(gap.targetColorIndex)
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(targetColor, CircleShape)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = gap.targetLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Text(
                                        text = gap.endRealGapManwon?.let {
                                            "실거래 ${formatSignedPrice(it)}"
                                        } ?: "실거래 비교 불가",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = when {
                                            gap.endRealGapManwon == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                            gap.endRealGapManwon > 0L -> PriceUpRed
                                            gap.endRealGapManwon < 0L -> PriceDownBlue
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }

                                val subDetails = buildList {
                                    if (gap.startRealGapManwon != null && gap.realGapDeltaManwon != null) {
                                        add("기간 초 격차 ${formatSignedPrice(gap.startRealGapManwon)} → 변화 ${formatSignedPrice(gap.realGapDeltaManwon)}")
                                    }
                                    if (gap.currentAskingMinGapManwon != null) {
                                        add("최저호가 차이 ${formatSignedPrice(gap.currentAskingMinGapManwon)}")
                                    }
                                }.joinToString(" · ")

                                if (subDetails.isNotBlank()) {
                                    Text(
                                        text = subDetails,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2) 각 슬롯별 기간 내 실거래가·호가 범위 상세 변화 카드
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                slots.forEach { slot ->
                    val slotColor = comparisonSlotColor(slot.colorIndex)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = slotColor.copy(alpha = 0.06f),
                        border = BorderStroke(1.dp, slotColor.copy(alpha = 0.24f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .background(slotColor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "${slot.complexName} · ${slot.areaSummaryLabel}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "거래 ${slot.totalDealCount}건",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = slotColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // 실거래가 변화 줄
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "실거래 추세",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (slot.totalDealCount == 0) {
                                    Text(
                                        text = "기간 내 실거래 없음",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else if (slot.hasRealPriceChange) {
                                    val up = slot.realPriceDiffManwon > 0L
                                    val down = slot.realPriceDiffManwon < 0L
                                    val deltaStr = when {
                                        up -> "▲ ${PriceParser.formatManwon(slot.realPriceDiffManwon)} (${String.format(Locale.KOREA, "%+.1f%%", slot.realPriceChangeRate)})"
                                        down -> "▼ ${PriceParser.formatManwon(abs(slot.realPriceDiffManwon))} (${String.format(Locale.KOREA, "%+.1f%%", slot.realPriceChangeRate)})"
                                        else -> "변동 없음 (0.0%)"
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "${PriceParser.formatShortEok(slot.startRealPriceManwon)} → ${PriceParser.formatShortEok(slot.endRealPriceManwon)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = deltaStr,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = when {
                                                up -> PriceUpRed
                                                down -> PriceDownBlue
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "최근 ${PriceParser.formatManwon(slot.latestSingleDealManwon)} (${slot.latestSingleDealDate})",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (slot.totalDealCount > 0) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "기간 최저 ${PriceParser.formatShortEok(slot.periodLowDealManwon)} ~ 최고 ${PriceParser.formatShortEok(slot.periodHighDealManwon)} · 최근 계약 ${slot.latestSingleDealDate}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(modifier = Modifier.height(6.dp))

                            // 호가 범위 변화 줄
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "호가 범위",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (slot.endMinAskingManwon <= 0L) {
                                    Text(
                                        text = "기간 내 호가 기록 없음",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "${PriceParser.formatShortEok(slot.endMinAskingManwon)} ~ ${PriceParser.formatShortEok(slot.endMaxAskingManwon)} (매물 ${slot.latestAskingUnitCount}건)",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (slot.hasAskingChange) {
                                            Text(
                                                text = "기간 초(${PriceParser.formatShortEok(slot.startMinAskingManwon)}~${PriceParser.formatShortEok(slot.startMaxAskingManwon)}) 대비 최저호가 ${formatSignedPrice(slot.askingMinDiffManwon)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when {
                                                    slot.askingMinDiffManwon > 0L -> PriceUpRed
                                                    slot.askingMinDiffManwon < 0L -> PriceDownBlue
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSignedPrice(manwon: Long): String = when {
    manwon > 0L -> "+${PriceParser.formatShortEok(manwon)}"
    manwon < 0L -> "-${PriceParser.formatShortEok(abs(manwon))}"
    else -> "0원"
}

/**
 * 비교할 단지 선택·검색 바텀시트 (관심 단지 즉시 선택 + 미등록 단지 실시간 검색).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddCompareComplexSheet(
    registeredComplexes: List<ComplexEntity>,
    alreadySelectedNos: Set<String>,
    searchResults: List<SearchComplexItem>,
    isSearching: Boolean,
    errorMessage: String?,
    onSearchInputChange: (String) -> Unit,
    onSelectComplex: (complexNo: String, name: String, address: String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "비교할 단지 추가",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "등록된 관심 단지를 고르거나, 네이버 부동산 단지명·단지번호로 바로 검색해 비교할 수 있습니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    onSearchInputChange(it)
                },
                placeholder = {
                    Text("단지명 검색 (예: 헬리오시티, 마포래미안푸르지오)", style = MaterialTheme.typography.bodySmall)
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = {
                            query = ""
                            onSearchInputChange("")
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "지우기", modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (!errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (query.isBlank() && registeredComplexes.isNotEmpty()) {
                    item {
                        Text(
                            text = "등록된 관심 단지",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    items(registeredComplexes, key = { "reg_${it.complexNo}" }) { entity ->
                        val alreadyIn = entity.complexNo in alreadySelectedNos
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectComplex(entity.complexNo, entity.complexName, entity.cortarAddress)
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = entity.complexName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${entity.cortarAddress} · ${entity.totalHouseholdCount}세대",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = if (alreadyIn) "타입 추가" else "선택",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                } else {
                    item {
                        Text(
                            text = when {
                                isSearching -> "네이버 부동산 검색 중..."
                                searchResults.isEmpty() && query.length >= 2 -> "검색 결과가 없습니다."
                                searchResults.isEmpty() -> "단지명을 2글자 이상 입력하세요."
                                else -> "검색 결과 ${searchResults.size}건 (선택 시 즉시 비교)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(searchResults, key = { "search_${it.complexNo}" }) { item ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectComplex(item.complexNo, item.complexName, item.cortarAddress)
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = item.complexName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = listOfNotNull(
                                            item.cortarAddress.takeIf { it.isNotBlank() },
                                            if (item.totalHouseholdCount > 0) "${item.totalHouseholdCount}세대" else null,
                                            "#${item.complexNo}"
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "비교 추가",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 슬롯별 평형 선택 바텀시트:
 * 1) 전용면적 기준 평형대 묶음(예: 84A·84B·83C → 34평대 묶음) 원터치 선택
 * 2) 개별 타입(예: 84A 단독 또는 84A+84B) 직접 선택
 * 3) 같은 단지의 다른 타입 비교 슬롯 복제 추가
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SlotPyeongPickerSheet(
    slot: CompareSlotUiModel,
    canDuplicateSlot: Boolean,
    onSelectBandBundle: (ComplexComparisonEngine.PyeongBand) -> Unit,
    onToggleIndividualArea: (String) -> Unit,
    onDuplicateForSubtype: () -> Unit,
    onDismiss: () -> Unit
) {
    val bands = remember(slot.pyeongList) {
        ComplexComparisonEngine.groupIntoPyeongBands(slot.pyeongList)
    }
    val multiTypeBands = remember(bands) { bands.filter { it.pyeongs.size > 1 } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "${slot.complexName} 평형·타입 지정",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "같은 평형대의 여러 타입(예: 84A·84B·83C)을 하나의 묶음으로 합산하거나, 원하는 세부 타입만 따로 고를 수 있습니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (multiTypeBands.isNotEmpty()) {
                    item {
                        Text(
                            text = "평형대 묶음으로 트래킹 (권장)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    items(multiTypeBands, key = { "band_${it.bandKey}" }) { band ->
                        val isBandSelected = slot.isBundleSelection && slot.selectedAreaNos == band.areaNos
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isBandSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = if (isBandSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            } else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectBandBundle(band) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Layers,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = band.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = band.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isBandSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "선택됨",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "개별 타입 직접 지정 (단일 또는 복수 선택)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        slot.pyeongList.forEach { pyeong ->
                            val isSelected = !slot.isBundleSelection && pyeong.areaNo in slot.selectedAreaNos
                            FilterChip(
                                selected = isSelected,
                                onClick = { onToggleIndividualArea(pyeong.areaNo) },
                                label = {
                                    Text("${pyeong.areaName} (${pyeong.pyeongText} · 전용 ${pyeong.exclusiveAreaDouble}㎡)")
                                },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }

                if (canDuplicateSlot) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onDuplicateForSubtype,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("같은 단지의 다른 타입 비교 슬롯 추가")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("완료")
            }
        }
    }
}
