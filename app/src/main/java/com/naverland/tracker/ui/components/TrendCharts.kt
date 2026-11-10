package com.naverland.tracker.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.ui.theme.DealBlue
import com.naverland.tracker.ui.theme.LeaseTeal
import com.naverland.tracker.ui.theme.PriceUpRed
import com.naverland.tracker.ui.theme.RentOrange
import com.naverland.tracker.util.PriceParser

private const val MAX_POINTS = 14
private const val GRID_STEPS = 4

/** 한 줄의 시계열. 값이 null 인 지점은 건너뜁니다(데이터 없음). */
private data class ChartSeries(
    val label: String,
    val color: Color,
    val values: List<Float?>
)

@Composable
fun DailyArticleCountChart(
    snapshots: List<DailySnapshotEntity>,
    modifier: Modifier = Modifier
) {
    val display = snapshots.takeLast(MAX_POINTS)
    val maxCount = (display.maxOfOrNull { maxOf(it.dealCount, it.leaseCount, it.rentCount) } ?: 0)
        .coerceAtLeast(4)
    // 눈금이 정수로 떨어지도록 상한을 4의 배수로 올림
    val axisMax = ((maxCount + GRID_STEPS - 1) / GRID_STEPS) * GRID_STEPS

    ChartCard(
        title = "일별 매물 수",
        modifier = modifier,
        series = listOf(
            ChartSeries("매매", DealBlue, display.map { it.dealCount.toFloat() }),
            ChartSeries("전세", LeaseTeal, display.map { it.leaseCount.toFloat() }),
            ChartSeries("월세", RentOrange, display.map { it.rentCount.toFloat() })
        ),
        dates = display.map { it.date },
        axisMin = 0f,
        axisMax = axisMax.toFloat(),
        emptyMessage = "아직 쌓인 일별 데이터가 없습니다.",
        formatAxisValue = { "${it.toInt()}건" }
    )
}

@Composable
fun DailyPriceRangeChart(
    snapshots: List<DailySnapshotEntity>,
    modifier: Modifier = Modifier
) {
    val display = snapshots.takeLast(MAX_POINTS).filter {
        it.dealMinPriceManwon > 0L || it.leaseMinPriceManwon > 0L
    }
    val allPrices = display.flatMap {
        listOf(it.dealMinPriceManwon, it.dealMaxPriceManwon, it.leaseMinPriceManwon)
    }.filter { it > 0L }
    val low = allPrices.minOrNull() ?: 0L
    val high = allPrices.maxOrNull() ?: 0L
    val pad = ((high - low) * 0.08).toLong().coerceAtLeast(500L)
    val axisMin = (low - pad).coerceAtLeast(0L)
    val axisMax = high + pad

    fun priceOrNull(v: Long): Float? = if (v > 0L) v.toFloat() else null

    ChartCard(
        title = "일별 호가",
        modifier = modifier,
        series = listOf(
            ChartSeries("매매 최고", PriceUpRed, display.map { priceOrNull(it.dealMaxPriceManwon) }),
            ChartSeries("매매 최저", DealBlue, display.map { priceOrNull(it.dealMinPriceManwon) }),
            ChartSeries("전세 최저", LeaseTeal, display.map { priceOrNull(it.leaseMinPriceManwon) })
        ),
        dates = display.map { it.date },
        axisMin = axisMin.toFloat(),
        axisMax = axisMax.toFloat(),
        emptyMessage = "표시할 호가 데이터가 없습니다.",
        formatAxisValue = { PriceParser.formatShortEok(it.toLong()) }
    )
}

@Composable
private fun ChartCard(
    title: String,
    series: List<ChartSeries>,
    dates: List<String>,
    axisMin: Float,
    axisMax: Float,
    emptyMessage: String,
    formatAxisValue: (Float) -> String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (dates.isNotEmpty()) {
                    Text(
                        text = "최근 ${dates.size}일",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                series.forEach { ChartLegendItem(color = it.color, label = it.label) }
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (dates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = emptyMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LineChartCanvas(
                    series = series,
                    dates = dates,
                    axisMin = axisMin,
                    axisMax = axisMax,
                    formatAxisValue = formatAxisValue
                )
            }
        }
    }
}

@Composable
private fun LineChartCanvas(
    series: List<ChartSeries>,
    dates: List<String>,
    axisMin: Float,
    axisMax: Float,
    formatAxisValue: (Float) -> String
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val pointHoleColor = MaterialTheme.colorScheme.surface

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
    ) {
        // 모든 치수를 dp/sp 기준으로 계산해 화면 밀도와 무관하게 같은 크기로 보이게 합니다.
        val axisLabelPaint = Paint().apply {
            color = labelColor.toArgb()
            textSize = 11.sp.toPx()
            isAntiAlias = true
            textAlign = Paint.Align.RIGHT
        }
        val dateLabelPaint = Paint(axisLabelPaint).apply { textAlign = Paint.Align.CENTER }

        val axisLabels = (0..GRID_STEPS).map { step ->
            formatAxisValue(axisMin + (axisMax - axisMin) * step / GRID_STEPS)
        }
        val leftPad = (axisLabels.maxOfOrNull { axisLabelPaint.measureText(it) } ?: 0f) + 8.dp.toPx()
        val rightPad = 14.dp.toPx()
        val topPad = 8.dp.toPx()
        val bottomPad = 24.dp.toPx()

        val chartWidth = (size.width - leftPad - rightPad).coerceAtLeast(1f)
        val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val range = (axisMax - axisMin).takeIf { it > 0f } ?: 1f
        val count = dates.size

        fun xAt(index: Int): Float =
            if (count <= 1) leftPad + chartWidth / 2f
            else leftPad + chartWidth * index / (count - 1)

        fun yAt(value: Float): Float {
            val ratio = ((value - axisMin) / range).coerceIn(0f, 1f)
            return topPad + chartHeight * (1f - ratio)
        }

        // 수평 눈금선 + Y축 라벨
        axisLabels.forEachIndexed { step, label ->
            val y = topPad + chartHeight * (1f - step.toFloat() / GRID_STEPS)
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 1.dp.toPx()
            )
            drawContext.canvas.nativeCanvas.drawText(
                label,
                leftPad - 6.dp.toPx(),
                y + axisLabelPaint.textSize / 3f,
                axisLabelPaint
            )
        }

        // 시계열 선 + 점 (마지막 점은 크게 강조)
        series.forEach { s ->
            val points = s.values.mapIndexedNotNull { idx, v ->
                v?.let { Offset(xAt(idx), yAt(it)) }
            }
            if (points.size > 1) {
                val path = Path().apply {
                    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
                }
                drawPath(
                    path = path,
                    color = s.color,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
            points.forEachIndexed { i, p ->
                val isLast = i == points.lastIndex
                drawCircle(color = s.color, radius = (if (isLast) 4.5f else 3f).dp.toPx(), center = p)
                drawCircle(color = pointHoleColor, radius = (if (isLast) 2f else 1.4f).dp.toPx(), center = p)
            }
        }

        // X축 날짜 라벨 (겹치지 않도록 간격을 두고, 마지막 날짜는 항상 표시)
        val labelStep = when {
            count > 10 -> 4
            count > 6 -> 2
            else -> 1
        }
        val halfLabel = dateLabelPaint.measureText("00/00") / 2f
        dates.forEachIndexed { idx, date ->
            val isLast = idx == count - 1
            val tooCloseToLast = !isLast && (count - 1 - idx) < labelStep
            if ((idx % labelStep == 0 && !tooCloseToLast) || isLast) {
                val x = xAt(idx).coerceIn(halfLabel, size.width - halfLabel)
                drawContext.canvas.nativeCanvas.drawText(
                    date.takeLast(5).replace("-", "/"),
                    x,
                    size.height - 4.dp.toPx(),
                    dateLabelPaint
                )
            }
        }
    }
}

@Composable
private fun ChartLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color = color, shape = CircleShape)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
