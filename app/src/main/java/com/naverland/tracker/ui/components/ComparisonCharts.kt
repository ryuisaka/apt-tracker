package com.naverland.tracker.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naverland.tracker.util.ComplexComparisonEngine.SlotComparisonSummary
import com.naverland.tracker.util.PriceParser
import java.time.LocalDate
import kotlin.math.abs

private const val COMPARE_GRID_STEPS = 4

private val LightSlotPalette = listOf(
    Color(0xFF1976D2), // 0: 로얄 블루
    Color(0xFFE64A19), // 1: 코랄 오렌지
    Color(0xFF00897B), // 2: 에메랄드 그린
    Color(0xFF7B1FA2), // 3: 퍼플
    Color(0xFFF57F17)  // 4: 앰버 골드
)

private val DarkSlotPalette = listOf(
    Color(0xFF64B5F6),
    Color(0xFFFF8A65),
    Color(0xFF4DB6AC),
    Color(0xFFCE93D8),
    Color(0xFFFFD54F)
)

@Composable
fun comparisonSlotColor(colorIndex: Int): Color {
    val palette = if (isSystemInDarkTheme()) DarkSlotPalette else LightSlotPalette
    return palette[colorIndex.mod(palette.size)]
}

/**
 * 다중 단지 실거래가 추이 비교 차트 (추세선 + 개별 거래 산점도 + 터치 시점 비교 인스펙터).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiComplexRealTxChart(
    tradeLabel: String,
    startDate: LocalDate,
    endDate: LocalDate,
    slots: List<SlotComparisonSummary>,
    modifier: Modifier = Modifier
) {
    var inspectedFraction by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(startDate, endDate, tradeLabel, slots.size) {
        inspectedFraction = null
    }

    val allPrices = remember(slots) {
        slots.flatMap { s ->
            s.trendPoints.map { it.avgPriceManwon } + s.scatterPoints.map { it.priceManwon }
        }.filter { it > 0L }
    }

    val startEpoch = startDate.toEpochDay()
    val endEpoch = endDate.toEpochDay().coerceAtLeast(startEpoch + 1L)
    val epochSpan = (endEpoch - startEpoch).toFloat()

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$tradeLabel 실거래가 변화 비교",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "실선: 기간별 평균 추세 · 점: 실제 개별 계약 (차트를 터치·드래그해 시점별 가격 비교)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (inspectedFraction != null) {
                    TextButton(onClick = { inspectedFraction = null }) {
                        Text("선택 해제", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 범례
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                slots.forEach { slot ->
                    SlotLegendChip(
                        color = comparisonSlotColor(slot.colorIndex),
                        label = "${slot.complexName} (${slot.areaSummaryLabel})"
                    )
                }
            }

            // 터치 인스펙터 요약 바
            inspectedFraction?.let { frac ->
                val targetEpoch = startEpoch + (epochSpan * frac.coerceIn(0f, 1f)).toLong()
                val targetDate = LocalDate.ofEpochDay(targetEpoch)
                Spacer(modifier = Modifier.height(8.dp))
                InspectedRealPriceBanner(targetDate = targetDate, targetEpoch = targetEpoch, slots = slots)
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (allPrices.isEmpty()) {
                EmptyChartBox("선택한 기간·평형에 해당하는 $tradeLabel 실거래 내역이 없습니다.")
            } else {
                val low = allPrices.minOrNull() ?: 0L
                val high = allPrices.maxOrNull() ?: 0L
                val pad = ((high - low) * 0.10).toLong().coerceAtLeast(1000L)
                val axisMin = (low - pad).coerceAtLeast(0L).toFloat()
                val axisMax = (high + pad).toFloat()

                val gridColor = MaterialTheme.colorScheme.outlineVariant
                val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                val holeColor = MaterialTheme.colorScheme.surface
                val crosshairColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                val slotColors = slots.map { comparisonSlotColor(it.colorIndex) }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(235.dp)
                        .pointerInput(startEpoch, endEpoch) {
                            detectTapGestures { offset ->
                                inspectedFraction = offset.x
                            }
                        }
                        .pointerInput(startEpoch, endEpoch) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                inspectedFraction = change.position.x
                            }
                        }
                ) {
                    val axisPaint = Paint().apply {
                        color = labelColor.toArgb()
                        textSize = 11.sp.toPx()
                        isAntiAlias = true
                        textAlign = Paint.Align.RIGHT
                    }
                    val datePaint = Paint(axisPaint).apply { textAlign = Paint.Align.CENTER }

                    val yLabels = (0..COMPARE_GRID_STEPS).map { step ->
                        PriceParser.formatShortEok((axisMin + (axisMax - axisMin) * step / COMPARE_GRID_STEPS).toLong())
                    }
                    val leftPad = (yLabels.maxOfOrNull { axisPaint.measureText(it) } ?: 0f) + 8.dp.toPx()
                    val rightPad = 14.dp.toPx()
                    val topPad = 10.dp.toPx()
                    val bottomPad = 24.dp.toPx()

                    val chartWidth = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                    val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                    val priceRange = (axisMax - axisMin).takeIf { it > 0f } ?: 1f

                    fun xOfEpoch(epochDay: Long): Float {
                        val ratio = ((epochDay - startEpoch).toFloat() / epochSpan).coerceIn(0f, 1f)
                        return leftPad + chartWidth * ratio
                    }

                    fun yOfPrice(manwon: Long): Float {
                        val ratio = ((manwon.toFloat() - axisMin) / priceRange).coerceIn(0f, 1f)
                        return topPad + chartHeight * (1f - ratio)
                    }

                    // 가로 격자선 + Y축 가격 라벨
                    yLabels.forEachIndexed { step, label ->
                        val y = topPad + chartHeight * (1f - step.toFloat() / COMPARE_GRID_STEPS)
                        drawLine(
                            color = gridColor,
                            start = Offset(leftPad, y),
                            end = Offset(size.width - rightPad, y),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawContext.canvas.nativeCanvas.drawText(
                            label,
                            leftPad - 6.dp.toPx(),
                            y + axisPaint.textSize / 3f,
                            axisPaint
                        )
                    }

                    // X축 시작·중간·종료 날짜 라벨
                    val xTickEpochs = listOf(
                        startEpoch,
                        startEpoch + (endEpoch - startEpoch) / 3L,
                        startEpoch + (endEpoch - startEpoch) * 2L / 3L,
                        endEpoch
                    )
                    val useYearMonth = (endEpoch - startEpoch) > 180L
                    val halfLabel = datePaint.measureText("00.00") / 2f
                    xTickEpochs.forEach { ep ->
                        val d = LocalDate.ofEpochDay(ep)
                        val text = if (useYearMonth) {
                            String.format("%02d.%02d", d.year % 100, d.monthValue)
                        } else {
                            String.format("%02d.%02d", d.monthValue, d.dayOfMonth)
                        }
                        val x = xOfEpoch(ep).coerceIn(leftPad + halfLabel, size.width - rightPad - halfLabel)
                        drawContext.canvas.nativeCanvas.drawText(
                            text,
                            x,
                            size.height - 4.dp.toPx(),
                            datePaint
                        )
                    }

                    // 1) 배경 개별 실거래 산점도
                    slots.forEachIndexed { idx, slot ->
                        val color = slotColors[idx].copy(alpha = 0.25f)
                        slot.scatterPoints.forEach { pt ->
                            drawCircle(
                                color = color,
                                radius = 2.4.dp.toPx(),
                                center = Offset(xOfEpoch(pt.epochDay), yOfPrice(pt.priceManwon))
                            )
                        }
                    }

                    // 2) 단지별 추세선 및 포인트
                    slots.forEachIndexed { idx, slot ->
                        val color = slotColors[idx]
                        val pts = slot.trendPoints.map { Offset(xOfEpoch(it.epochDay), yOfPrice(it.avgPriceManwon)) }
                        if (pts.size > 1) {
                            val path = Path().apply {
                                pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                            }
                            drawPath(
                                path = path,
                                color = color,
                                style = Stroke(
                                    width = 2.4.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                        pts.forEachIndexed { i, p ->
                            val isLast = i == pts.lastIndex
                            drawCircle(color = color, radius = (if (isLast) 4.8f else 3.2f).dp.toPx(), center = p)
                            drawCircle(color = holeColor, radius = (if (isLast) 2.1f else 1.4f).dp.toPx(), center = p)
                        }
                    }

                    // 3) 터치 수직선 표시 (inspectedFraction 이 픽셀 좌표로 들어온 경우 비율로 정규화)
                    inspectedFraction?.let { rawValue ->
                        val normFrac = if (rawValue > 1.001f) {
                            ((rawValue - leftPad) / chartWidth).coerceIn(0f, 1f).also {
                                inspectedFraction = it
                            }
                        } else {
                            rawValue.coerceIn(0f, 1f)
                        }
                        val cx = leftPad + chartWidth * normFrac
                        drawLine(
                            color = crosshairColor,
                            start = Offset(cx, topPad),
                            end = Offset(cx, topPad + chartHeight),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectedRealPriceBanner(
    targetDate: LocalDate,
    targetEpoch: Long,
    slots: List<SlotComparisonSummary>
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = String.format("선택 시점: %04d.%02d.%02d 부근 실거래 추세", targetDate.year, targetDate.monthValue, targetDate.dayOfMonth),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            val nearestPrices = slots.map { slot ->
                val nearest = slot.trendPoints.minByOrNull { abs(it.epochDay - targetEpoch) }
                slot to nearest
            }
            val basePrice = nearestPrices.firstOrNull()?.second?.avgPriceManwon ?: 0L

            nearestPrices.forEachIndexed { idx, (slot, point) ->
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
                                .background(comparisonSlotColor(slot.colorIndex), CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${slot.complexName} (${slot.areaSummaryLabel})",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val rightText = if (point == null) {
                        "거래 없음"
                    } else if (idx > 0 && basePrice > 0L) {
                        val gap = point.avgPriceManwon - basePrice
                        val gapSign = if (gap >= 0L) "+" else "-"
                        "${PriceParser.formatManwon(point.avgPriceManwon)} (${gapSign}${PriceParser.formatShortEok(abs(gap))})"
                    } else {
                        "${PriceParser.formatManwon(point.avgPriceManwon)} (${point.bucketLabel})"
                    }
                    Text(
                        text = rightText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * 다중 단지 호가 범위(최저~최고) 비교 차트.
 * - 수집일자가 2일 이상이면 날짜별 반투명 호가 밴드(Area) + 최저/최고 추이선으로 변화를 보여줍니다.
 * - 수집일자가 1일뿐이면(첫 수집일 또는 즉시 검색 단지 비교) 공통 가격 축 위의 호가 스펙트럼 범위 바로 선명하게 비교합니다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiComplexAskingRangeChart(
    tradeLabel: String,
    slots: List<SlotComparisonSummary>,
    modifier: Modifier = Modifier
) {
    val allPoints = remember(slots) { slots.flatMap { it.askingPoints } }
    val distinctDates = remember(allPoints) { allPoints.map { it.epochDay }.distinct().sorted() }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "$tradeLabel 호가 범위(최저~최고) 변화 비교",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            val subtitle = when {
                distinctDates.size >= 2 -> {
                    val first = LocalDate.ofEpochDay(distinctDates.first())
                    val last = LocalDate.ofEpochDay(distinctDates.last())
                    String.format(
                        "색칠 영역: 단지별 최저~최고 호가 범위 · 실선: 최저 호가 (%02d.%02d ~ %02d.%02d, %d일 기록)",
                        first.monthValue, first.dayOfMonth, last.monthValue, last.dayOfMonth, distinctDates.size
                    )
                }
                distinctDates.size == 1 -> "현재 시점 최저~최고 호가 분포 비교 (관심 단지로 등록해 두면 일별 호가 범위 변화 선이 누적됩니다)"
                else -> "선택한 기간 내에 수집된 호가 기록이 없습니다."
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                slots.forEach { slot ->
                    SlotLegendChip(
                        color = comparisonSlotColor(slot.colorIndex),
                        label = "${slot.complexName} (${slot.areaSummaryLabel})"
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                allPoints.isEmpty() -> {
                    EmptyChartBox("선택한 기간·평형에 표시할 $tradeLabel 호가 데이터가 없습니다.")
                }
                distinctDates.size == 1 -> {
                    SingleDayAskingSpectrumView(slots = slots)
                }
                else -> {
                    TimeSeriesAskingBandCanvas(slots = slots, distinctEpochs = distinctDates)
                }
            }
        }
    }
}

@Composable
private fun SingleDayAskingSpectrumView(slots: List<SlotComparisonSummary>) {
    val activePrices = slots.flatMap {
        listOf(it.endMinAskingManwon, it.endMaxAskingManwon)
    }.filter { it > 0L }
    val globalMin = activePrices.minOrNull() ?: 0L
    val globalMax = activePrices.maxOrNull() ?: 0L
    val pad = ((globalMax - globalMin) * 0.08).toLong().coerceAtLeast(500L)
    val scaleMin = (globalMin - pad).coerceAtLeast(0L)
    val scaleMax = (globalMax + pad).coerceAtLeast(scaleMin + 1000L)
    val span = (scaleMax - scaleMin).toFloat()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 상단 눈금 표시
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = PriceParser.formatShortEok(scaleMin),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = PriceParser.formatShortEok((scaleMin + scaleMax) / 2L),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = PriceParser.formatShortEok(scaleMax),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        slots.forEach { slot ->
            val color = comparisonSlotColor(slot.colorIndex)
            val last = slot.askingPoints.lastOrNull()
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${slot.complexName} · ${slot.areaSummaryLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = if (last != null) {
                            "${PriceParser.formatShortEok(last.minPriceManwon)} ~ ${PriceParser.formatShortEok(last.maxPriceManwon)} (${last.unitCount}건)"
                        } else {
                            "매물 없음"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (last != null) color else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                ) {
                    val trackY = size.height / 2f
                    drawLine(
                        color = Color.Gray.copy(alpha = 0.18f),
                        start = Offset(0f, trackY),
                        end = Offset(size.width, trackY),
                        strokeWidth = 8.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    if (last != null) {
                        val xStart = ((last.minPriceManwon - scaleMin) / span).coerceIn(0f, 1f) * size.width
                        val xEnd = ((last.maxPriceManwon - scaleMin) / span).coerceIn(xStart / size.width, 1f) * size.width
                        val xAvg = ((last.avgPriceManwon - scaleMin) / span).coerceIn(0f, 1f) * size.width

                        drawLine(
                            color = color.copy(alpha = 0.35f),
                            start = Offset(xStart, trackY),
                            end = Offset(maxOf(xStart + 2.dp.toPx(), xEnd), trackY),
                            strokeWidth = 10.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawCircle(color = color, radius = 5.dp.toPx(), center = Offset(xStart, trackY))
                        drawCircle(color = color, radius = 5.dp.toPx(), center = Offset(xEnd, trackY))
                        drawCircle(color = Color.White, radius = 2.5.dp.toPx(), center = Offset(xAvg, trackY))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeSeriesAskingBandCanvas(
    slots: List<SlotComparisonSummary>,
    distinctEpochs: List<Long>
) {
    val allValues = slots.flatMap { s ->
        s.askingPoints.flatMap { listOf(it.minPriceManwon, it.maxPriceManwon) }
    }.filter { it > 0L }

    val low = allValues.minOrNull() ?: 0L
    val high = allValues.maxOrNull() ?: 0L
    val pad = ((high - low) * 0.10).toLong().coerceAtLeast(800L)
    val axisMin = (low - pad).coerceAtLeast(0L).toFloat()
    val axisMax = (high + pad).toFloat()

    val minEpoch = distinctEpochs.first()
    val maxEpoch = distinctEpochs.last().coerceAtLeast(minEpoch + 1L)
    val epochSpan = (maxEpoch - minEpoch).toFloat()

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val holeColor = MaterialTheme.colorScheme.surface
    val slotColors = slots.map { comparisonSlotColor(it.colorIndex) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(225.dp)
    ) {
        val axisPaint = Paint().apply {
            color = labelColor.toArgb()
            textSize = 11.sp.toPx()
            isAntiAlias = true
            textAlign = Paint.Align.RIGHT
        }
        val datePaint = Paint(axisPaint).apply { textAlign = Paint.Align.CENTER }

        val yLabels = (0..COMPARE_GRID_STEPS).map { step ->
            PriceParser.formatShortEok((axisMin + (axisMax - axisMin) * step / COMPARE_GRID_STEPS).toLong())
        }
        val leftPad = (yLabels.maxOfOrNull { axisPaint.measureText(it) } ?: 0f) + 8.dp.toPx()
        val rightPad = 14.dp.toPx()
        val topPad = 10.dp.toPx()
        val bottomPad = 24.dp.toPx()

        val chartWidth = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val priceRange = (axisMax - axisMin).takeIf { it > 0f } ?: 1f

        fun xOfEpoch(ep: Long): Float =
            leftPad + chartWidth * (((ep - minEpoch).toFloat() / epochSpan).coerceIn(0f, 1f))

        fun yOfPrice(manwon: Long): Float =
            topPad + chartHeight * (1f - (((manwon.toFloat() - axisMin) / priceRange).coerceIn(0f, 1f)))

        yLabels.forEachIndexed { step, label ->
            val y = topPad + chartHeight * (1f - step.toFloat() / COMPARE_GRID_STEPS)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 1.dp.toPx()
            )
            drawContext.canvas.nativeCanvas.drawText(
                label,
                leftPad - 6.dp.toPx(),
                y + axisPaint.textSize / 3f,
                axisPaint
            )
        }

        // X축 날짜 눈금
        val ticks = if (distinctEpochs.size <= 5) {
            distinctEpochs
        } else {
            listOf(
                minEpoch,
                minEpoch + (maxEpoch - minEpoch) / 2L,
                maxEpoch
            )
        }
        val halfLabel = datePaint.measureText("00.00") / 2f
        ticks.forEach { ep ->
            val d = LocalDate.ofEpochDay(ep)
            val x = xOfEpoch(ep).coerceIn(leftPad + halfLabel, size.width - rightPad - halfLabel)
            drawContext.canvas.nativeCanvas.drawText(
                String.format("%02d.%02d", d.monthValue, d.dayOfMonth),
                x,
                size.height - 4.dp.toPx(),
                datePaint
            )
        }

        // 단지별 최저~최고 밴드 및 최저/최고 선
        slots.forEachIndexed { idx, slot ->
            val color = slotColors[idx]
            val pts = slot.askingPoints
            if (pts.isEmpty()) return@forEachIndexed

            if (pts.size == 1) {
                // 하루치 스냅샷만 있는 단지는 수직 호가 범위 막대로 함께 표시
                val single = pts.single()
                val x = xOfEpoch(single.epochDay)
                val yTop = yOfPrice(single.maxPriceManwon)
                val yBot = yOfPrice(single.minPriceManwon)
                drawLine(
                    color = color.copy(alpha = 0.45f),
                    start = Offset(x, yTop),
                    end = Offset(x, yBot),
                    strokeWidth = 6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(color = color, radius = 4.dp.toPx(), center = Offset(x, yTop))
                drawCircle(color = color, radius = 4.dp.toPx(), center = Offset(x, yBot))
            } else {
                val bandPath = Path().apply {
                    pts.forEachIndexed { i, p ->
                        val x = xOfEpoch(p.epochDay)
                        val y = yOfPrice(p.maxPriceManwon)
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    pts.asReversed().forEach { p ->
                        lineTo(xOfEpoch(p.epochDay), yOfPrice(p.minPriceManwon))
                    }
                    close()
                }
                drawPath(path = bandPath, color = color.copy(alpha = 0.16f))

                // 최고 호가 점선
                val maxPath = Path().apply {
                    pts.forEachIndexed { i, p ->
                        val x = xOfEpoch(p.epochDay)
                        val y = yOfPrice(p.maxPriceManwon)
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                drawPath(
                    path = maxPath,
                    color = color.copy(alpha = 0.65f),
                    style = Stroke(
                        width = 1.4.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                )

                // 최저 호가 실선
                val minPath = Path().apply {
                    pts.forEachIndexed { i, p ->
                        val x = xOfEpoch(p.epochDay)
                        val y = yOfPrice(p.minPriceManwon)
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                drawPath(
                    path = minPath,
                    color = color,
                    style = Stroke(
                        width = 2.3.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                pts.forEachIndexed { i, p ->
                    val isLast = i == pts.lastIndex
                    val center = Offset(xOfEpoch(p.epochDay), yOfPrice(p.minPriceManwon))
                    drawCircle(color = color, radius = (if (isLast) 4.5f else 3f).dp.toPx(), center = center)
                    drawCircle(color = holeColor, radius = (if (isLast) 2f else 1.3f).dp.toPx(), center = center)
                }
            }
        }
    }
}

@Composable
private fun SlotLegendChip(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .background(color = color, shape = CircleShape)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyChartBox(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(165.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
