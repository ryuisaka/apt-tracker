package com.naverland.tracker.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.mutableStateOf
import com.naverland.tracker.util.ListingUnit
import com.naverland.tracker.util.UnitHistoryPoint
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.remote.ReferenceReport
import com.naverland.tracker.ui.components.DailyArticleCountChart
import com.naverland.tracker.ui.components.DailyPriceRangeChart
import com.naverland.tracker.ui.theme.DealBlue
import com.naverland.tracker.ui.theme.LeaseTeal
import com.naverland.tracker.ui.theme.NaverGreen
import com.naverland.tracker.ui.theme.PriceDownBlue
import com.naverland.tracker.ui.theme.PriceUpRed
import com.naverland.tracker.ui.theme.RelistOrange
import com.naverland.tracker.ui.theme.VagueFloorPurple
import com.naverland.tracker.ui.theme.RentOrange
import com.naverland.tracker.ui.viewmodel.ArticleSortOrder
import com.naverland.tracker.ui.viewmodel.ComplexDetailViewModel
import com.naverland.tracker.util.DetailFilterMatcher
import com.naverland.tracker.util.NaverLandUrlParser
import com.naverland.tracker.util.PriceParser
import com.naverland.tracker.util.RealTransactionSummary
import com.naverland.tracker.util.RealTxListingMatcher
import com.naverland.tracker.util.RealTxVerificationEngine
import com.naverland.tracker.util.TradeStats
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 화면 위쪽 상태 문구를 보여주는 시간 */
private const val STATUS_TOAST_VISIBLE_MILLIS = 6_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComplexDetailScreen(
    complexNo: String,
    viewModel: ComplexDetailViewModel,
    onNavigateBack: () -> Unit,
    onCompareComplex: (complexNo: String, selectedAreaNos: Set<String>) -> Unit = { _, _ -> }
) {
    LaunchedEffect(complexNo) {
        viewModel.loadComplex(complexNo)
    }

    val context = LocalContext.current
    val complex by viewModel.complex.collectAsState()
    val pyeongList by viewModel.pyeongList.collectAsState()
    val buildingList by viewModel.buildingList.collectAsState()
    val selectedAreaNos by viewModel.selectedAreaNos.collectAsState()
    val selectedBuildings by viewModel.selectedBuildings.collectAsState()
    val selectedTradeType by viewModel.selectedTradeType.collectAsState()
    val selectedChangeFilter by viewModel.selectedChangeFilter.collectAsState()
    val selectedSortOrder by viewModel.selectedSortOrder.collectAsState()
    val selectedRealTradeType by viewModel.selectedRealTradeType.collectAsState()
    val selectedOfficialYear by viewModel.selectedOfficialYear.collectAsState()
    val dailySnapshots by viewModel.dailySnapshots.collectAsState()
    val filteredUnits by viewModel.filteredUnits.collectAsState()
    val changeSummary by viewModel.articleChangeSummary.collectAsState()
    val realTransactions by viewModel.realTransactions.collectAsState()
    val realTradeCounts by viewModel.realTradeCounts.collectAsState()
    val realTxMatchingReport by viewModel.realTxMatchingReport.collectAsState()
    val realTxVerificationReport by viewModel.realTxVerificationReport.collectAsState()
    val officialPrices by viewModel.officialPrices.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val statusToast by viewModel.statusToast.collectAsState()
    val availableDates by viewModel.availableDates.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()
    val snapshotForSelectedDate by viewModel.snapshotForSelectedDate.collectAsState()
    val listingStats by viewModel.listingStats.collectAsState()
    val officialPriceYears by viewModel.officialPriceYears.collectAsState()
    val selectedUnit by viewModel.selectedUnit.collectAsState()
    val unitHistory by viewModel.unitHistory.collectAsState()

    // 상태 문구("방금 동기화했습니다" 등)는 잠시 보여준 뒤 지웁니다.
    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(STATUS_TOAST_VISIBLE_MILLIS)
            viewModel.clearStatusToast()
        }
    }

    // CSV 내보내기: 저장 위치는 시스템 파일 선택 창에서 사용자가 고릅니다(별도 저장소 권한 불필요).
    var showExportMenu by remember { mutableStateOf(false) }
    val exportDailyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) viewModel.exportCsv(uri, ComplexDetailViewModel.ExportKind.DAILY) }
    val exportArticlesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> if (uri != null) viewModel.exportCsv(uri, ComplexDetailViewModel.ExportKind.ARTICLES) }
    val exportFilePrefix = (complex?.complexName ?: "단지$complexNo").replace(Regex("""[\\/:*?"<>|\s]+"""), "_")

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val tabs = listOf("매물 현황", "일별 추이", "실거래가", "공시가격")

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = complex?.complexName ?: "단지 상세 (#$complexNo)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = complex?.cortarAddress ?: "네이버 부동산 단지 #$complexNo",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "뒤로가기",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { onCompareComplex(complexNo, selectedAreaNos) }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                            contentDescription = "다른 단지와 시세 비교",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = { viewModel.refreshCurrentComplexNow() },
                        enabled = !isRefreshing
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onSurface,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "현시점 최신화",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            val webUrl = NaverLandUrlParser.buildComplexWebUrl(complexNo)
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl))
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "네이버 부동산 웹에서 열기",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Box {
                        IconButton(onClick = { showExportMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.FileDownload,
                                contentDescription = "CSV로 내보내기",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("일별 추이 내보내기 (CSV)") },
                                onClick = {
                                    showExportMenu = false
                                    exportDailyLauncher.launch("${exportFilePrefix}_일별추이.csv")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("매물 기록 전체 내보내기 (CSV)") },
                                onClick = {
                                    showExportMenu = false
                                    exportArticlesLauncher.launch("${exportFilePrefix}_매물기록.csv")
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val areaLabel = DetailFilterMatcher.formatAreaLabel(selectedAreaNos, pyeongList, emptyLabel = "전체")
            val buildingLabel = DetailFilterMatcher.formatBuildingLabel(selectedBuildings, buildingList, emptyLabel = "전체 동")

            // 단지 개요 및 평형별/동별 다중 선택 필터 바
            ComplexHeaderAndAreaBuildingSelector(
                complex = complex,
                pyeongList = pyeongList,
                buildingList = buildingList,
                selectedAreaNos = selectedAreaNos,
                selectedBuildings = selectedBuildings,
                statusToast = statusToast,
                onToggleAreaNo = { viewModel.toggleAreaNo(it) },
                onToggleBuilding = { viewModel.toggleBuilding(it) }
            )

            // 4개 탭 (매물 현황 / 일별 추이 / 실거래가 / 공시가격)
            TabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = {
                            Text(
                                text = title,
                                fontWeight = if (selectedTabIndex == index) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }

            when (selectedTabIndex) {
                0 -> CurrentListingsTab(
                    hasSnapshot = snapshotForSelectedDate != null,
                    stats = listingStats,
                    areaLabel = areaLabel,
                    buildingLabel = buildingLabel,
                    availableDates = availableDates,
                    selectedDate = selectedDate,
                    onSelectDate = { viewModel.selectDate(it) },
                    onUnitClick = { viewModel.showUnitHistory(it) },
                    units = filteredUnits,
                    inferredDealsByUnitId = realTxMatchingReport.byUnitId,
                    verifiedStatusByUnitId = realTxVerificationReport.verifiedStatusByUnitId,
                    changeSummary = changeSummary,
                    selectedTradeType = selectedTradeType,
                    selectedChangeFilter = selectedChangeFilter,
                    selectedSortOrder = selectedSortOrder,
                    onSelectTradeType = { viewModel.selectTradeType(it) },
                    onSelectChangeFilter = { viewModel.selectChangeFilter(it) },
                    onSelectSortOrder = { viewModel.selectSortOrder(it) },
                    onResetFilters = { viewModel.resetFilters() }
                )

                1 -> DailyTrendsTab(
                    snapshots = dailySnapshots
                )

                2 -> RealTransactionsTab(
                    transactions = realTransactions,
                    tradeCounts = realTradeCounts,
                    matchingByTxKey = realTxMatchingReport.byTxKey,
                    verificationReport = realTxVerificationReport,
                    selectedTradeType = selectedRealTradeType,
                    hasSelectedAreas = selectedAreaNos.isNotEmpty(),
                    areaLabel = areaLabel,
                    hasSelectedBuildings = selectedBuildings.isNotEmpty(),
                    buildingLabel = buildingLabel,
                    onSelectTradeType = { viewModel.selectRealTradeType(it) },
                    onResetFilters = { viewModel.resetFilters() },
                    onOpenMatchedUnitHistory = { viewModel.showUnitHistory(it) },
                    referenceReport = referenceReportLine(complex, "실거래가"),
                    isRefreshing = isRefreshing,
                    onRefetchReference = { viewModel.refreshCurrentComplexNow(forceReference = true) }
                )

                3 -> OfficialPricesTab(
                    officialPrices = officialPrices,
                    availableYears = officialPriceYears,
                    selectedYear = selectedOfficialYear,
                    hasSelectedAreas = selectedAreaNos.isNotEmpty(),
                    areaLabel = areaLabel,
                    hasSelectedBuildings = selectedBuildings.isNotEmpty(),
                    buildingLabel = buildingLabel,
                    onSelectYear = { viewModel.selectOfficialYear(it) },
                    onResetFilters = { viewModel.resetFilters() },
                    referenceReport = referenceReportLine(complex, "공시가격"),
                    isRefreshing = isRefreshing,
                    onRefetchReference = { viewModel.refreshCurrentComplexNow(forceReference = true) }
                )
            }
        }
    }

    selectedUnit?.let { unit ->
        UnitHistorySheet(
            unit = unit,
            history = unitHistory,
            onDismiss = { viewModel.dismissUnitHistory() }
        )
    }
}

/** 한 세대의 날짜별 호가 이력을 아래에서 올라오는 창으로 보여줍니다. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnitHistorySheet(
    unit: ListingUnit,
    history: List<UnitHistoryPoint>,
    onDismiss: () -> Unit
) {
    val article = unit.representative

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = "호가 이력",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${article.tradeTypeName} · ${article.buildingName} · ${article.areaName} · ${article.floorInfo}층 · ${article.direction}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (history.isEmpty()) {
                Text(
                    text = "아직 기록이 없습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                val listed = history.filter { it.isListed && it.minPriceManwon > 0L }
                if (listed.size >= 2) {
                    val first = listed.first()
                    val last = listed.last()
                    val totalDiff = last.minPriceManwon - first.minPriceManwon
                    Text(
                        text = when {
                            totalDiff < 0L -> "${first.date.takeLast(5)} 이후 ${PriceParser.formatManwon(-totalDiff)} 내림"
                            totalDiff > 0L -> "${first.date.takeLast(5)} 이후 ${PriceParser.formatManwon(totalDiff)} 오름"
                            else -> "${first.date.takeLast(5)} 이후 최저 호가 변동 없음"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            totalDiff < 0L -> PriceDownBlue
                            totalDiff > 0L -> PriceUpRed
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // 최신 날짜가 위로 오도록 표시
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(history.reversed(), key = { it.date }) { point ->
                        UnitHistoryRow(point)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun UnitHistoryRow(point: UnitHistoryPoint) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = point.date.takeLast(5).replace("-", "."),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(52.dp)
        )

        if (!point.isListed) {
            Text(
                text = "노출 종료",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        } else Column(modifier = Modifier.weight(1f)) {
            val price = if (point.rentPriceManwon > 0L) {
                "${PriceParser.formatManwon(point.minPriceManwon)} / ${point.rentPriceManwon}만"
            } else {
                PriceParser.formatManwon(point.minPriceManwon)
            }
            Text(
                text = price,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
            val detail = buildString {
                append("중개사 ${point.adCount}곳")
                if (point.maxPriceManwon > point.minPriceManwon) {
                    append(" · 최고 ${PriceParser.formatManwon(point.maxPriceManwon)}")
                }
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (point.isListed && point.diffFromPreviousManwon != 0L) {
            val down = point.diffFromPreviousManwon < 0L
            Text(
                text = "${if (down) "▼" else "▲"} ${PriceParser.formatManwon(kotlin.math.abs(point.diffFromPreviousManwon))}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (down) PriceDownBlue else PriceUpRed
            )
        }
    }
}

/** 실거래가/공시가격 중 해당 항목의 마지막 수집 결과 한 줄 */
private fun referenceReportLine(complex: ComplexEntity?, label: String): String {
    return complex?.referenceSyncReport
        ?.lineSequence()
        ?.firstOrNull { it.startsWith(label) }
        .orEmpty()
}

/**
 * 실거래가·공시가격의 마지막 수집 결과를 보여주고, 다시 받을 수 있게 합니다.
 * 목록이 비어 있을 때는 이유(실패 사유 또는 응답 구조)를 그대로 보여줍니다.
 */
@Composable
private fun ReferenceStatusCard(
    report: String,
    isEmpty: Boolean,
    isRefreshing: Boolean,
    onRefetch: () -> Unit
) {
    val isProblem = isEmpty && (ReferenceReport.isEmpty(report) || ReferenceReport.isFailed(report))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isProblem) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.10f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when {
                    report.isNotBlank() -> "마지막 수집: $report"
                    isEmpty -> "아직 수집하지 않았습니다. 다음 동기화 때 받아옵니다."
                    else -> "하루에 한 번 갱신됩니다."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(onClick = onRefetch, enabled = !isRefreshing) {
                Text(if (isRefreshing) "받는 중..." else "다시 받기")
            }
        }
    }
}

@Composable
private fun ComplexHeaderAndAreaBuildingSelector(
    complex: ComplexEntity?,
    pyeongList: List<ComplexPyeongInfo>,
    buildingList: List<String>,
    selectedAreaNos: Set<String>,
    selectedBuildings: Set<String>,
    statusToast: String?,
    onToggleAreaNo: (String) -> Unit,
    onToggleBuilding: (String) -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("MM.dd HH:mm", Locale.KOREA) }
    val syncedStr = if ((complex?.lastSyncedAt ?: 0L) > 0L) {
        timeFormat.format(Date(complex!!.lastSyncedAt))
    } else "-"

    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (complex != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${complex.realEstateTypeName} · ${complex.totalHouseholdCount}세대 · ${complex.totalDongCount}개동 · ${complex.useApproveYmd}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Text(
                        text = "$syncedStr 기준",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }

                // 마지막 수집이 실패했으면 사유를 보여줍니다. 아래 내용은 마지막으로 성공한 수집 기준입니다.
                if (complex.lastSyncStatus.startsWith("수집 실패")) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "최근 ${complex.lastSyncStatus} — 아래는 $syncedStr 수집분입니다.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (!statusToast.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusToast,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 1. 평형(면적) 다중 선택 가로 스크롤 칩
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "평형:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 2.dp)
                )
                FilterChip(
                    selected = selectedAreaNos.isEmpty(),
                    onClick = { onToggleAreaNo("ALL") },
                    label = { Text("전체 평형") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
                pyeongList.forEach { pyeong ->
                    val isSelected = pyeong.areaNo in selectedAreaNos
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleAreaNo(pyeong.areaNo) },
                        label = { Text("${pyeong.areaName} (${pyeong.pyeongText})") },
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

            Spacer(modifier = Modifier.height(4.dp))

            // 2. 동(Building) 다중 선택 가로 스크롤 칩
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "동:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 4.dp)
                )
                FilterChip(
                    selected = selectedBuildings.isEmpty(),
                    onClick = { onToggleBuilding("ALL") },
                    label = { Text("전체 동") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Apartment,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
                buildingList.forEach { dong ->
                    val isSelected = DetailFilterMatcher.containsDong(selectedBuildings, dong)
                    FilterChip(
                        selected = isSelected,
                        onClick = { onToggleBuilding(dong) },
                        label = { Text(dong) },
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
    }
}

/**
 * @param hasSnapshot 선택한 날짜에 수집 기록이 있는지 (없으면 현황 카드를 숨김)
 * @param stats 선택한 평형·동의 거래유형별 현황. 아래 목록과 같은 세대 목록에서 계산한 값입니다.
 * @param areaLabel 선택한 평형 요약 라벨("전체", "84A㎡", "84A㎡, 84B㎡", "평형 N개 선택")
 * @param buildingLabel 선택한 동 요약 라벨("전체 동", "101동", "101동, 102동", "동 N개 선택")
 */
@Composable
private fun CurrentListingsTab(
    hasSnapshot: Boolean,
    stats: TradeStats,
    areaLabel: String,
    buildingLabel: String,
    availableDates: List<String>,
    selectedDate: String?,
    onSelectDate: (String?) -> Unit,
    onUnitClick: (ListingUnit) -> Unit,
    units: List<ListingUnit>,
    inferredDealsByUnitId: Map<String, RealTxListingMatcher.InferredUnitDeal>,
    verifiedStatusByUnitId: Map<String, RealTxVerificationEngine.VerificationStatus> = emptyMap(),
    changeSummary: Map<String, Int>,
    selectedTradeType: String,
    selectedChangeFilter: String,
    selectedSortOrder: ArticleSortOrder,
    onSelectTradeType: (String) -> Unit,
    onSelectChangeFilter: (String) -> Unit,
    onSelectSortOrder: (ArticleSortOrder) -> Unit,
    onResetFilters: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 기록이 이틀 이상 쌓이면 과거 날짜의 매물 현황을 골라 볼 수 있습니다.
        if (availableDates.size > 1) {
            item {
                val latestDate = availableDates.first()
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(availableDates, key = { it }) { date ->
                        val isLatest = date == latestDate
                        FilterChip(
                            selected = if (isLatest) selectedDate == null || selectedDate == date else selectedDate == date,
                            onClick = { onSelectDate(if (isLatest) null else date) },
                            label = {
                                Text(
                                    text = if (isLatest) "최신 ${date.takeLast(5).replace("-", ".")}" else date.takeLast(5).replace("-", "."),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }
        }

        if (hasSnapshot) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$areaLabel 매물 현황 ($buildingLabel)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            Text(
                                text = if (stats.adCount > stats.unitCount) {
                                    "목록 ${units.size}건 · 광고 ${stats.adCount}개"
                                } else {
                                    "목록 ${units.size}건"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SnapshotStatColumn(
                                modifier = Modifier.weight(1f),
                                title = "매매",
                                count = stats.dealCount,
                                firstLine = "최저: ${PriceParser.formatManwon(stats.dealMinPriceManwon)}",
                                secondLine = "최고: ${PriceParser.formatManwon(stats.dealMaxPriceManwon)}",
                                color = DealBlue
                            )
                            SnapshotStatColumn(
                                modifier = Modifier.weight(1f),
                                title = "전세",
                                count = stats.leaseCount,
                                firstLine = "최저: ${PriceParser.formatManwon(stats.leaseMinPriceManwon)}",
                                secondLine = "최고: ${PriceParser.formatManwon(stats.leaseMaxPriceManwon)}",
                                color = LeaseTeal
                            )
                            // 보증금 최저와 월세 최저는 서로 다른 매물의 값일 수 있어 한 쌍으로 묶지 않고 따로 표시
                            SnapshotStatColumn(
                                modifier = Modifier.weight(1f),
                                title = "월세",
                                count = stats.rentCount,
                                firstLine = if (stats.rentMinDepositManwon > 0L) {
                                    "보증금 ${PriceParser.formatManwon(stats.rentMinDepositManwon)}~"
                                } else "보증금 -",
                                secondLine = if (stats.rentMinMonthlyManwon > 0L) {
                                    "월세 ${PriceParser.formatManwon(stats.rentMinMonthlyManwon)}~"
                                } else "월세 -",
                                color = RentOrange
                            )
                        }
                    }
                }
            }
        }

        // 정렬(Sort) 바 및 필터 컨트롤
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    // 1. 가격 정렬 옵션 바
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Sort,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "정렬:",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        ArticleSortOrder.values().forEach { order ->
                            FilterChip(
                                selected = selectedSortOrder == order,
                                onClick = { onSelectSortOrder(order) },
                                label = { Text(order.label, style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = if (selectedSortOrder == order) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp)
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

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))

                    // 2. 거래유형 필터 (매매/전세/월세)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "ALL" to "전체",
                            "A1" to "매매",
                            "B1" to "전세",
                            "B2" to "월세"
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = selectedTradeType == code,
                                onClick = { onSelectTradeType(code) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // 3. 변동/재등록 필터
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val activeCnt = changeSummary["ACTIVE"] ?: 0
                        val relistedCnt = changeSummary["RELISTED_ANY"] ?: 0
                        val newCnt = changeSummary[ArticleSnapshotEntity.CHANGE_NEW] ?: 0
                        val downCnt = changeSummary[ArticleSnapshotEntity.CHANGE_PRICE_DOWN] ?: 0
                        val upCnt = changeSummary[ArticleSnapshotEntity.CHANGE_PRICE_UP] ?: 0
                        val vagueFloorCnt = changeSummary["VAGUE_FLOOR"] ?: 0
                        val removedCnt = changeSummary[ArticleSnapshotEntity.CHANGE_REMOVED] ?: 0

                        listOf(
                            "ALL" to "전체 $activeCnt",
                            ArticleSnapshotEntity.CHANGE_NEW to "신규 $newCnt",
                            ArticleSnapshotEntity.CHANGE_PRICE_DOWN to "인하 $downCnt",
                            ArticleSnapshotEntity.CHANGE_PRICE_UP to "인상 $upCnt",
                            "RELISTED_ANY" to "재등록 $relistedCnt",
                            "VAGUE_FLOOR" to "층 비공개 $vagueFloorCnt",
                            ArticleSnapshotEntity.CHANGE_REMOVED to "노출 종료 $removedCnt"
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = selectedChangeFilter == code,
                                onClick = { onSelectChangeFilter(code) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }
            }
        }

        if (units.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "선택하신 조건(평형/동/거래유형)에 해당하는 매물이 없습니다.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onResetFilters,
                            colors = ButtonDefaults.buttonColors()
                        ) {
                            Text("전체 평형·동 매물 보기")
                        }
                    }
                }
            }
        } else {
            items(units, key = { "${it.status}_${it.unitId}" }) { unit ->
                val candidateDeal = if (unit.isRemoved) inferredDealsByUnitId[unit.unitId] else null
                val matchedDeal = candidateDeal?.takeIf {
                    it.statusDate.isBlank() || it.statusDate == unit.representative.date
                }
                val verifiedStatus = if (matchedDeal != null) verifiedStatusByUnitId[unit.unitId] else null
                ListingUnitCard(
                    unit = unit,
                    inferredDeal = matchedDeal,
                    verifiedStatus = verifiedStatus,
                    onClick = { onUnitClick(unit) }
                )
            }
        }
    }
}

@Composable
private fun SnapshotStatColumn(
    modifier: Modifier = Modifier,
    title: String,
    count: Int,
    firstLine: String,
    secondLine: String,
    color: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.08f)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = title, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
                Text(text = "${count}건", style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = firstLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = secondLine, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListingUnitCard(
    unit: ListingUnit,
    inferredDeal: RealTxListingMatcher.InferredUnitDeal? = null,
    verifiedStatus: RealTxVerificationEngine.VerificationStatus? = null,
    onClick: () -> Unit
) {
    // 카드 본문은 세대의 대표 광고(최저 호가) 기준으로 표시
    val article = unit.representative
    val statusArticle = unit.statusArticle
    val tradeColor = when (article.tradeTypeCode) {
        "A1" -> DealBlue
        "B1" -> LeaseTeal
        else -> RentOrange
    }

    val isRemoved = unit.isRemoved

    Card(
        // 누르면 이 세대의 날짜별 호가 이력을 보여줍니다.
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isRemoved) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = tradeColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = article.tradeTypeName,
                            style = MaterialTheme.typography.labelMedium,
                            color = tradeColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (article.rentPrc.isNotBlank() && article.rentPriceManwon > 0) {
                            "${article.dealOrWarrantPrc} / ${article.rentPrc}만"
                        } else {
                            article.dealOrWarrantPrc
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (isRemoved) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (isRemoved) TextDecoration.LineThrough else TextDecoration.None
                    )
                }

                ChangeStatusBadge(status = unit.status, priceDiffManwon = unit.priceDiffManwon)
            }

            // 중개사마다 호가가 다르면 범위를 함께 표시
            if (unit.adCount > 1 && unit.minPriceManwon > 0L && unit.maxPriceManwon > unit.minPriceManwon) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "중개사별 호가 ${PriceParser.formatManwon(unit.minPriceManwon)} ~ ${PriceParser.formatManwon(unit.maxPriceManwon)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (inferredDeal != null) {
                Spacer(modifier = Modifier.height(6.dp))
                val tx = inferredDeal.transaction
                val gapText = when {
                    inferredDeal.priceDiffFromAskManwon == 0L -> "호가 동일"
                    inferredDeal.priceDiffFromAskManwon < 0L -> {
                        val absDiff = kotlin.math.abs(inferredDeal.priceDiffFromAskManwon)
                        val fmt = if (inferredDeal.isRentDiff) "${absDiff}만" else PriceParser.formatManwon(absDiff)
                        "▼ $fmt"
                    }
                    else -> {
                        val absDiff = kotlin.math.abs(inferredDeal.priceDiffFromAskManwon)
                        val fmt = if (inferredDeal.isRentDiff) "${absDiff}만" else PriceParser.formatManwon(absDiff)
                        "▲ $fmt"
                    }
                }
                val isVerifiedHit = verifiedStatus == RealTxVerificationEngine.VerificationStatus.VERIFIED_PRIMARY_HIT ||
                    verifiedStatus == RealTxVerificationEngine.VerificationStatus.VERIFIED_ALT_HIT ||
                    verifiedStatus == RealTxVerificationEngine.VerificationStatus.REGISTERED_DONG_MATCH
                val bannerColor = if (isVerifiedHit) NaverGreen else tradeColor
                val prefixLabel = when (verifiedStatus) {
                    RealTxVerificationEngine.VerificationStatus.VERIFIED_PRIMARY_HIT -> "실거래 등기 검증 · 추론 적중"
                    RealTxVerificationEngine.VerificationStatus.VERIFIED_ALT_HIT -> "실거래 등기 검증 · 후보 적중"
                    RealTxVerificationEngine.VerificationStatus.REGISTERED_DONG_MATCH -> "실거래 등기 동 일치"
                    else -> "실거래 ${inferredDeal.confidence.label}"
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = bannerColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "$prefixLabel · ${tx.formattedPrice} (${tx.formattedDate} 계약 · $gapText)",
                        style = MaterialTheme.typography.labelSmall,
                        color = bannerColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (unit.isRelisted && statusArticle.previousArticleNo.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = RelistOrange.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val prevPriceStr = PriceParser.formatManwon(statusArticle.previousPriceManwon)
                    Text(
                        // 이전 매물번호가 같으면 새로 올린 것이 아니라 같은 광고가 다시 노출된 것
                        text = if (statusArticle.previousArticleNo == statusArticle.articleNo) {
                            "같은 매물번호로 다시 노출 · 이전 호가 $prevPriceStr"
                        } else {
                            "재등록 매물 · 이전 #${statusArticle.previousArticleNo} ($prevPriceStr)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RelistOrange,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            if (article.floorClusterLabel.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = VagueFloorPurple.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val labelText = article.floorClusterLabel
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelSmall,
                        color = VagueFloorPurple,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${article.buildingName} · ${article.areaName} (전용 ${article.exclusiveArea}㎡) · ${article.floorInfo}층 · ${article.direction}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (article.articleFeatureDesc.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = article.articleFeatureDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val tags = article.tagListText.split(",").filter { it.isNotBlank() }
            if (tags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tags.forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (unit.adCount > 1) {
                        "${article.realtorName} 외 ${unit.adCount - 1}곳"
                    } else {
                        article.realtorName
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                Text(
                    text = "확인일 ${article.articleConfirmYmd} · #${article.articleNo}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ChangeStatusBadge(status: String, priceDiffManwon: Long) {
    when (status) {
        ArticleSnapshotEntity.CHANGE_NEW -> {
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Text(
                    text = "신규",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_RELISTED -> {
            Surface(shape = RoundedCornerShape(6.dp), color = RelistOrange.copy(alpha = 0.14f)) {
                Text(
                    text = "재등록",
                    style = MaterialTheme.typography.labelSmall,
                    color = RelistOrange,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN -> {
            val diffText = PriceParser.formatManwon(kotlin.math.abs(priceDiffManwon))
            Surface(shape = RoundedCornerShape(6.dp), color = PriceDownBlue.copy(alpha = 0.12f)) {
                Text(
                    text = "재등록 · ▼ $diffText 인하",
                    style = MaterialTheme.typography.labelSmall,
                    color = PriceDownBlue,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP -> {
            val diffText = PriceParser.formatManwon(kotlin.math.abs(priceDiffManwon))
            Surface(shape = RoundedCornerShape(6.dp), color = PriceUpRed.copy(alpha = 0.12f)) {
                Text(
                    text = "재등록 · ▲ $diffText 인상",
                    style = MaterialTheme.typography.labelSmall,
                    color = PriceUpRed,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_PRICE_DOWN -> {
            val diffText = PriceParser.formatManwon(kotlin.math.abs(priceDiffManwon))
            Surface(shape = RoundedCornerShape(6.dp), color = PriceDownBlue.copy(alpha = 0.12f)) {
                Text(
                    text = "▼ $diffText 인하",
                    style = MaterialTheme.typography.labelSmall,
                    color = PriceDownBlue,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_PRICE_UP -> {
            val diffText = PriceParser.formatManwon(kotlin.math.abs(priceDiffManwon))
            Surface(shape = RoundedCornerShape(6.dp), color = PriceUpRed.copy(alpha = 0.12f)) {
                Text(
                    text = "▲ $diffText 인상",
                    style = MaterialTheme.typography.labelSmall,
                    color = PriceUpRed,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        ArticleSnapshotEntity.CHANGE_REMOVED -> {
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    text = "노출 종료",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun DailyTrendsTab(snapshots: List<DailySnapshotEntity>) {
    // 최신 날짜가 위로 오도록 표시
    val rows = remember(snapshots) { snapshots.asReversed() }
    val tableShape = RoundedCornerShape(16.dp)

    // 표의 날짜 행은 기록이 쌓일수록 늘어나므로 행마다 지연 로딩 항목으로 둡니다.
    // (카드 하나 안에서 전부 그리면 탭을 열 때마다 전 기간의 행을 한꺼번에 구성하게 됩니다.)
    // 그래서 항목 간격을 일괄로 주지 않고, 표의 머리·행·끝을 이어 붙여 카드 한 장처럼 보이게 합니다.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp)
    ) {
        item {
            DailyArticleCountChart(snapshots = snapshots)
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            DailyPriceRangeChart(snapshots = snapshots)
            Spacer(modifier = Modifier.height(16.dp))
        }

        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = tableShape.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                    Text(
                        text = "일자별 매물 수 · 호가 · 재등록/신규/종료 기록",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .padding(vertical = 8.dp, horizontal = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("날짜", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.95f))
                        Text("매매/전세/월세", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.15f))
                        Text("매매 최저~최고", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.35f))
                        Text("신규/재등록/종료", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.15f))
                    }
                }
            }
        }

        items(rows, key = { it.date }) { snap ->
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = snap.date.takeLast(5),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(0.95f)
                        )
                        Text(
                            text = "${snap.dealCount}/${snap.leaseCount}/${snap.rentCount}건",
                            style = MaterialTheme.typography.bodySmall,
                            color = DealBlue,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1.15f)
                        )
                        Text(
                            text = if (snap.dealMinPriceManwon > 0) {
                                "${PriceParser.formatShortEok(snap.dealMinPriceManwon)}~${PriceParser.formatShortEok(snap.dealMaxPriceManwon)}"
                            } else "-",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1.35f)
                        )
                        Text(
                            text = "+${snap.newArticleCount} / ↻${snap.relistedArticleCount} / -${snap.removedArticleCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1.15f)
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }

        // 표의 아래쪽 둥근 모서리
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = tableShape.copy(topStart = CornerSize(0.dp), topEnd = CornerSize(0.dp)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
            ) {}
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RealTransactionsTab(
    transactions: List<RealTransactionEntity>,
    tradeCounts: Map<String, Int>,
    matchingByTxKey: Map<String, RealTxListingMatcher.RealTxMatchResult>,
    verificationReport: RealTxVerificationEngine.VerificationReport,
    selectedTradeType: String,
    hasSelectedAreas: Boolean,
    areaLabel: String,
    hasSelectedBuildings: Boolean,
    buildingLabel: String,
    onSelectTradeType: (String) -> Unit,
    onResetFilters: () -> Unit,
    onOpenMatchedUnitHistory: (ListingUnit) -> Unit,
    referenceReport: String,
    isRefreshing: Boolean,
    onRefetchReference: () -> Unit
) {
    val summary = remember(transactions, selectedTradeType) {
        RealTransactionSummary.summarize(transactions, selectedTradeType)
    }
    val verificationStats = remember(transactions, verificationReport) {
        verificationReport.summarize(transactions)
    }
    val latestAccent = when (summary.effectiveTradeTypeCode) {
        "B1" -> LeaseTeal
        "B2" -> RentOrange
        else -> DealBlue
    }
    // 실거래 기록에 동 정보가 없으면 동을 골라도 걸러지지 않으므로, 제목에 그 동의 요약인 것처럼 쓰지 않습니다.
    val buildingApplied = hasSelectedBuildings && transactions.any { it.buildingName.isNotBlank() }
    val scopeLabel = when {
        hasSelectedAreas && buildingApplied -> "$areaLabel · $buildingLabel"
        hasSelectedAreas -> areaLabel
        buildingApplied -> buildingLabel
        else -> "단지 전체"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. 실거래가 요약 대시보드 카드
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "국토교통부 실거래가 요약 ($scopeLabel)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Text(
                            text = if (verificationStats.cancelledCount > 0) {
                                "유효 ${verificationStats.validCount}건 · 취소 ${verificationStats.cancelledCount}건"
                            } else {
                                "총 ${verificationStats.validCount}건 등록"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = latestAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (hasSelectedBuildings && !buildingApplied && transactions.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "실거래 기록에는 동 정보가 없어 동 구분 없이 거래를 보여줍니다.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = latestAccent.copy(alpha = 0.12f)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(summary.latestLabel, style = MaterialTheme.typography.labelSmall, color = latestAccent)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = summary.latestPriceText,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = latestAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = PriceUpRed.copy(alpha = 0.12f)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(summary.maxLabel, style = MaterialTheme.typography.labelSmall, color = PriceUpRed)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = summary.maxPriceText,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = PriceUpRed,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("최근 계약일", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = summary.latestDateText,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    if (verificationStats.registeredSaleCount > 0 || verificationStats.auditedCount > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = NaverGreen.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, NaverGreen.copy(alpha = 0.24f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (verificationStats.registeredSaleCount > 0) {
                                    Text(
                                        text = "소유권 이전 등기 확인 ${verificationStats.registeredSaleCount}건 (동·등기일 공개)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NaverGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (verificationStats.auditedCount > 0) {
                                    val altText = if (verificationStats.altHitCount > 0) {
                                        " · 차순위 적중 ${verificationStats.altHitCount}건"
                                    } else {
                                        ""
                                    }
                                    val missText = if (verificationStats.missCount > 0) {
                                        " · 불일치 ${verificationStats.missCount}건"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "등기 전 매물 추론 검증 ${verificationStats.auditedCount}건 · " +
                                            "1순위 적중 ${verificationStats.primaryHitCount}건$altText$missText " +
                                            "(1순위 적중률 ${verificationStats.primaryHitRatePercent}%)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. 실거래 전용 거래유형 필터 칩
        item {
            val totalInScope = tradeCounts["ALL"] ?: verificationStats.validCount
            val dealCnt = tradeCounts["A1"] ?: 0
            val leaseCnt = tradeCounts["B1"] ?: 0
            val rentCnt = tradeCounts["B2"] ?: 0

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "ALL" to "전체 거래유형 (${totalInScope}건)",
                    "A1" to if (dealCnt > 0) "매매 실거래 ($dealCnt)" else "매매 실거래",
                    "B1" to if (leaseCnt > 0) "전세 실거래 ($leaseCnt)" else "전세 실거래",
                    "B2" to if (rentCnt > 0) "월세 실거래 ($rentCnt)" else "월세 실거래"
                ).forEach { (code, label) ->
                    FilterChip(
                        selected = selectedTradeType == code,
                        onClick = { onSelectTradeType(code) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            ReferenceStatusCard(
                report = referenceReport,
                isEmpty = transactions.isEmpty(),
                isRefreshing = isRefreshing,
                onRefetch = onRefetchReference
            )
        }

        if (transactions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "현재 선택된 평형/동/거래유형의 실거래가 내역이 없습니다.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onResetFilters,
                            colors = ButtonDefaults.buttonColors()
                        ) {
                            Text("단지 전체 실거래가 보기")
                        }
                    }
                }
            }
        } else {
            items(transactions) { tx ->
                val accent = when (tx.tradeTypeCode) {
                    "A1" -> DealBlue
                    "B1" -> LeaseTeal
                    else -> RentOrange
                }
                val txKey = RealTxListingMatcher.transactionKey(tx)
                val matchResult = matchingByTxKey[txKey]
                val insight = verificationReport.byTxKey[txKey]
                val hoEstimate = insight?.hoEstimate
                val dongAndHoLabel = buildString {
                    if (tx.buildingName.isNotBlank()) {
                        append(tx.buildingName)
                        val ho = hoEstimate?.compactLabel().orEmpty()
                        if (ho.isNotBlank()) {
                            if (hoEstimate?.exactHo != null) append(" $ho") else append(" · $ho")
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (tx.isCancelled) {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = accent.copy(alpha = if (tx.isCancelled) 0.08f else 0.12f)
                                    ) {
                                        Text(
                                            text = tx.tradeTypeName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (tx.isCancelled) MaterialTheme.colorScheme.onSurfaceVariant else accent,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }

                                    if (tx.isCancelled) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = "거래취소",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    } else if (tx.isRegistered) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = NaverGreen.copy(alpha = 0.15f)
                                        ) {
                                            Text(
                                                text = "등기",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = NaverGreen,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    if (dongAndHoLabel.isNotBlank()) {
                                        val isExactHoHighlighted = !tx.isCancelled && hoEstimate?.exactHo != null
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = if (isExactHoHighlighted) {
                                                NaverGreen.copy(alpha = 0.11f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ) {
                                            Text(
                                                text = dongAndHoLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isExactHoHighlighted) {
                                                    NaverGreen
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "${tx.areaName} · ${tx.floor}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (tx.isCancelled) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = formatRealTxSubtitle(tx),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Text(
                                text = tx.formattedPrice,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (tx.isCancelled) MaterialTheme.colorScheme.onSurfaceVariant else accent,
                                textDecoration = if (tx.isCancelled) TextDecoration.LineThrough else TextDecoration.None
                            )
                        }

                        if (!tx.isCancelled) {
                            TxVerificationAndMatchBanner(
                                tx = tx,
                                insight = insight,
                                matchResult = matchResult,
                                accent = accent,
                                onSelectCandidate = onOpenMatchedUnitHistory
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatRealTxSubtitle(tx: RealTransactionEntity): String {
    val parts = mutableListOf<String>()
    parts.add("계약일: ${tx.formattedDate}")
    if (tx.isCancelled && tx.cancelDate.isNotBlank()) {
        parts.add("해제일: ${tx.cancelDate}")
    } else if (!tx.isCancelled && tx.registrationDate.isNotBlank()) {
        parts.add("등기일: ${tx.registrationDate}")
    }
    if (tx.tradeTypeDetail.isNotBlank()) {
        parts.add(tx.tradeTypeDetail)
    }
    val nonIndividualParties = buildList {
        if (tx.buyerType.isNotBlank() && tx.buyerType != "개인") add("매수:${tx.buyerType}")
        if (tx.sellerType.isNotBlank() && tx.sellerType != "개인") add("매도:${tx.sellerType}")
    }
    if (nonIndividualParties.isNotEmpty()) {
        parts.add(nonIndividualParties.joinToString("/"))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun TxVerificationAndMatchBanner(
    tx: RealTransactionEntity,
    insight: RealTxVerificationEngine.TxVerificationInsight?,
    matchResult: RealTxListingMatcher.RealTxMatchResult?,
    accent: Color,
    onSelectCandidate: (ListingUnit) -> Unit
) {
    val status = insight?.status ?: RealTxVerificationEngine.VerificationStatus.NONE
    when (status) {
        RealTxVerificationEngine.VerificationStatus.VERIFIED_PRIMARY_HIT -> {
            Spacer(modifier = Modifier.height(8.dp))
            val livePrimary = insight?.liveMatch?.primary ?: matchResult?.primary
            VerifiedBannerRow(
                badgeText = status.badgeLabel,
                bodyText = livePrimary?.let {
                    "${it.describeUnit()} · ${it.describeStatusAndAsk()} (${it.describePriceGap()})"
                } ?: insight?.describePinnedPrediction().orEmpty(),
                badgeColor = NaverGreen,
                onClick = livePrimary?.let { cand -> { onSelectCandidate(cand.unit) } }
            )
        }

        RealTxVerificationEngine.VerificationStatus.VERIFIED_ALT_HIT -> {
            Spacer(modifier = Modifier.height(8.dp))
            val livePrimary = insight?.liveMatch?.primary ?: matchResult?.primary
            val priorPrimaryDong = insight?.pinnedInference?.primaryDong.orEmpty()
            val alt = insight?.matchedPinnedAlternative
            val altSummary = livePrimary?.let {
                "${it.describeUnit()} · ${it.describeStatusAndAsk()} (${it.describePriceGap()})"
            } ?: alt?.let {
                val closeShort = it.statusDate.takeLast(5).replace("-", ".")
                "${it.dong} ${it.floorInfo}층 · $closeShort 종료 · 호가 ${PriceParser.formatManwon(it.askPriceManwon)}"
            }.orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                VerifiedBannerRow(
                    badgeText = status.badgeLabel,
                    bodyText = altSummary,
                    badgeColor = NaverGreen,
                    onClick = livePrimary?.let { cand -> { onSelectCandidate(cand.unit) } }
                )
                if (priorPrimaryDong.isNotBlank()) {
                    Text(
                        text = "등기 전 1순위 추론($priorPrimaryDong) 대신 함께 기록된 차순위 후보(${tx.buildingName})가 실제 등기 동과 일치",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        RealTxVerificationEngine.VerificationStatus.VERIFIED_MISS -> {
            Spacer(modifier = Modifier.height(8.dp))
            val livePrimary = insight?.liveMatch?.primary ?: matchResult?.primary
            val missReason = if (livePrimary == null) " (광고 미노출 거래 추정)" else ""
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VerifiedBannerRow(
                    badgeText = status.badgeLabel,
                    bodyText = "등기 전 추론: ${insight?.describePinnedPrediction().orEmpty()} → 실제 등기 ${tx.buildingName}$missReason",
                    badgeColor = RelistOrange,
                    onClick = null
                )
                if (livePrimary != null) {
                    VerifiedBannerRow(
                        badgeText = "실제 등기 동 매물",
                        bodyText = "${livePrimary.describeUnit()} · ${livePrimary.describeStatusAndAsk()} (${livePrimary.describePriceGap()})",
                        badgeColor = accent,
                        onClick = { onSelectCandidate(livePrimary.unit) }
                    )
                }
            }
        }

        RealTxVerificationEngine.VerificationStatus.REGISTERED_DONG_MATCH -> {
            val livePrimary = insight?.liveMatch?.primary ?: matchResult?.primary
            if (livePrimary != null) {
                Spacer(modifier = Modifier.height(8.dp))
                VerifiedBannerRow(
                    badgeText = status.badgeLabel,
                    bodyText = "${livePrimary.describeUnit()} · ${livePrimary.describeStatusAndAsk()} (${livePrimary.describePriceGap()})",
                    badgeColor = accent,
                    onClick = { onSelectCandidate(livePrimary.unit) }
                )
            }
        }

        RealTxVerificationEngine.VerificationStatus.UNVERIFIED_INFERRED,
        RealTxVerificationEngine.VerificationStatus.NONE -> {
            if (matchResult != null) {
                Spacer(modifier = Modifier.height(8.dp))
                InferredMatchedListingBanner(
                    matchResult = matchResult,
                    accent = accent,
                    onSelectCandidate = onSelectCandidate
                )
            }
        }
    }
}

@Composable
private fun VerifiedBannerRow(
    badgeText: String,
    bodyText: String,
    badgeColor: Color,
    onClick: (() -> Unit)?
) {
    val modifier = if (onClick != null) {
        Modifier.fillMaxWidth().clickable { onClick() }
    } else {
        Modifier.fillMaxWidth()
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = badgeColor.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.26f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = badgeColor.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (onClick != null) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (onClick != null) {
                Text(
                    text = "이력 보기",
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun InferredMatchedListingBanner(
    matchResult: RealTxListingMatcher.RealTxMatchResult,
    accent: Color,
    onSelectCandidate: (ListingUnit) -> Unit
) {
    val primary = matchResult.primary
    val badgeColor = when (primary.confidence) {
        RealTxListingMatcher.MatchConfidence.HIGH -> accent
        RealTxListingMatcher.MatchConfidence.MEDIUM -> RelistOrange
        RealTxListingMatcher.MatchConfidence.LOW -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        VerifiedBannerRow(
            badgeText = "매물 ${primary.confidence.label}",
            bodyText = "${primary.describeUnit()} · ${primary.describeStatusAndAsk()} (${primary.describePriceGap()})",
            badgeColor = badgeColor,
            onClick = { onSelectCandidate(primary.unit) }
        )

        if (matchResult.alternatives.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "다른 후보:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                matchResult.alternatives.forEach { alt ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.clickable { onSelectCandidate(alt.unit) }
                    ) {
                        Text(
                            text = "${alt.describeUnit()} · ${alt.describeStatusAndAsk()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OfficialPricesTab(
    officialPrices: List<OfficialPriceEntity>,
    availableYears: List<Int>,
    selectedYear: Int,
    hasSelectedAreas: Boolean,
    areaLabel: String,
    hasSelectedBuildings: Boolean,
    buildingLabel: String,
    onSelectYear: (Int) -> Unit,
    onResetFilters: () -> Unit,
    referenceReport: String,
    isRefreshing: Boolean,
    onRefetchReference: () -> Unit
) {
    val avgPrice = if (officialPrices.isNotEmpty()) {
        (officialPrices.map { it.officialPriceManwon }.average()).toLong()
    } else 0L
    val scopeLabel = when {
        hasSelectedAreas && hasSelectedBuildings -> "$areaLabel · $buildingLabel"
        hasSelectedAreas -> areaLabel
        hasSelectedBuildings -> buildingLabel
        else -> "단지 전체"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. 공시가격 요약 카드
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "공동주택 공시가격 현황 ($scopeLabel)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Text(
                            text = "총 ${officialPrices.size}건",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "국토교통부 부동산공시가격알리미 및 네이버 부동산 연동 고시가격입니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (avgPrice > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "선택 조건 평균 공시가격",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = PriceParser.formatManwon(avgPrice),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. 연도 선택 칩
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 연도 칩은 실제로 수집된 기준연도로 만듭니다.
                (listOf(0 to "전체 연도") + availableYears.map { it to "${it}년" }).forEach { (yr, label) ->
                    FilterChip(
                        selected = selectedYear == yr,
                        onClick = { onSelectYear(yr) },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            ReferenceStatusCard(
                report = referenceReport,
                isEmpty = officialPrices.isEmpty(),
                isRefreshing = isRefreshing,
                onRefetch = onRefetchReference
            )
        }

        if (officialPrices.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "현재 선택된 평형/동의 공시가격 데이터가 없습니다.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onResetFilters,
                            colors = ButtonDefaults.buttonColors()
                        ) {
                            Text("단지 전체 공시가격 보기")
                        }
                    }
                }
            }
        } else {
            items(officialPrices) { item ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = "${item.baseYear}년 고시",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = listOf(item.dongName, item.hoName)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" ")
                                        .let { dongHo ->
                                            if (item.areaName.isNotBlank()) "$dongHo · ${item.areaName}" else dongHo
                                        },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "동·평형 범위: ${PriceParser.formatManwon(item.minOfficialPriceManwon)} ~ ${PriceParser.formatManwon(item.maxOfficialPriceManwon)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = item.formattedPrice,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (item.yoyChangeRate != 0.0) {
                                Text(
                                    text = String.format(Locale.KOREA, "전년대비 %+.1f%%", item.yoyChangeRate),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.yoyChangeRate > 0) PriceUpRed else PriceDownBlue,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
