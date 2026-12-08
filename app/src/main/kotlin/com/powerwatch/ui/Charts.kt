package com.powerwatch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.powerwatch.util.Format

data class ChartPoint(val ts: Long, val value: Double)

/** Rounds a chart's Y maximum up to a tidy number so the axis label doesn't jitter every poll. */
fun niceCeil(v: Double): Double {
    if (v <= 0.0) return 100.0
    val steps = doubleArrayOf(100.0, 200.0, 250.0, 500.0, 1000.0, 1500.0, 2000.0, 3000.0, 5000.0, 7500.0, 10000.0)
    steps.firstOrNull { it >= v }?.let { return it }
    return Math.ceil(v / 5000.0) * 5000.0
}

/** Splits [points] into runs separated by more than [gapMs], so offline periods show as gaps. */
fun segments(points: List<ChartPoint>, gapMs: Long): List<List<ChartPoint>> {
    val out = ArrayList<MutableList<ChartPoint>>()
    var prev: ChartPoint? = null
    for (p in points) {
        if (prev == null || p.ts - prev.ts > gapMs) out.add(mutableListOf())
        out.last().add(p)
        prev = p
    }
    return out
}

private val AxisWidth = 56.dp

/** Y-axis tick labels, top to bottom, spaced to match the 4 grid lines. */
@Composable
private fun YAxis(labels: List<String>, modifier: Modifier = Modifier) {
    Column(modifier.width(AxisWidth).height(160.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
        labels.forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        }
    }
}

/** Power-vs-time line/area chart for a fixed window ending at [windowEnd]. */
@Composable
fun PowerChart(
    points: List<ChartPoint>,
    windowStart: Long,
    windowEnd: Long,
    gapMs: Long,
    modifier: Modifier = Modifier,
    unit: String = "W",
) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val maxY = niceCeil(points.maxOfOrNull { it.value } ?: 0.0)
    Column(modifier) {
        if (points.isEmpty()) Text("No data yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth()) {
        YAxis(listOf(maxY, maxY * 2 / 3, maxY / 3, 0.0).map { Format.power(it) })
        Box(Modifier.weight(1f).height(160.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                for (i in 0..3) {
                    val y = h * i / 3f
                    drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                val span = (windowEnd - windowStart).coerceAtLeast(1L).toFloat()
                fun x(ts: Long) = ((ts - windowStart) / span).coerceIn(0f, 1f) * w
                fun y(v: Double) = h - (v / maxY).toFloat().coerceIn(0f, 1f) * h
                for (seg in segments(points, gapMs)) {
                    if (seg.size == 1) {
                        drawCircle(line, 3.dp.toPx(), Offset(x(seg[0].ts), y(seg[0].value)))
                        continue
                    }
                    val path = Path().apply {
                        moveTo(x(seg[0].ts), y(seg[0].value))
                        for (i in 1 until seg.size) lineTo(x(seg[i].ts), y(seg[i].value))
                    }
                    val area = Path().apply {
                        addPath(path)
                        lineTo(x(seg.last().ts), h)
                        lineTo(x(seg.first().ts), h)
                        close()
                    }
                    drawPath(area, Brush.verticalGradient(listOf(line.copy(alpha = 0.30f), line.copy(alpha = 0.02f))))
                    drawPath(path, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = AxisWidth), horizontalArrangement = Arrangement.SpaceBetween) {
            val mins = ((windowEnd - windowStart) / 60_000L).toInt()
            Text("$mins min ago", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("now", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Horizontal bar for ranking values (e.g. months by kWh). [fraction] is 0..1. */
@Composable
fun ValueBar(fraction: Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Box(modifier.height(10.dp).fillMaxWidth()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(color.copy(alpha = 0.15f), size = Size(size.width, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            drawRoundRect(color, size = Size(size.width * fraction.coerceIn(0.02f, 1f), size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }
    }
}

/**
 * kWh bar chart. Tap a bar to select it. Estimated bars (energy spread over a gap) are drawn
 * pale with a dashed outline so they are not mistaken for measured usage.
 */
@Composable
fun BarChart(
    bars: List<Bar>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    labelEvery: Int = 1,
) {
    val color = MaterialTheme.colorScheme.primary
    val cloud = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val maxY = GraphModel.niceKwhCeil(bars.maxOfOrNull { it.value } ?: 0.0)
    Column(modifier) {
        Row(Modifier.fillMaxWidth()) {
        YAxis(listOf(maxY, maxY * 2 / 3, maxY / 3, 0.0).map { String.format(java.util.Locale.US, if (it >= 10) "%.0f" else "%.2f", it) })
        Box(
            Modifier.weight(1f).height(160.dp).pointerInput(bars.size) {
                detectTapGestures { pos ->
                    if (bars.isEmpty()) return@detectTapGestures
                    val i = (pos.x / size.width * bars.size).toInt().coerceIn(0, bars.size - 1)
                    onSelect(if (selected == i) null else i)
                }
            }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                for (i in 0..3) drawLine(grid, Offset(0f, h * i / 3f), Offset(w, h * i / 3f), strokeWidth = 1f)
                if (bars.isEmpty()) return@Canvas
                val slot = w / bars.size
                val bw = (slot * 0.7f).coerceAtLeast(2f)
                bars.forEachIndexed { i, b ->
                    val bh = (b.value / maxY).toFloat().coerceIn(0f, 1f) * h
                    val left = i * slot + (slot - bw) / 2f
                    val base = when {
                        b.estimated -> color.copy(alpha = 0.35f)
                        b.cloud -> cloud
                        else -> color
                    }
                    val c = if (selected != null && selected != i) base.copy(alpha = base.alpha * 0.45f) else base
                    if (bh > 0f) {
                        drawRoundRect(c, Offset(left, h - bh), Size(bw, bh), androidx.compose.ui.geometry.CornerRadius(minOf(bw / 3f, 4.dp.toPx())))
                        if (b.estimated) {
                            drawRect(
                                color, Offset(left, h - bh), Size(bw, bh),
                                style = Stroke(width = 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
                            )
                        }
                    }
                }
            }
        }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = AxisWidth)) {
            bars.forEachIndexed { i, b ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (i % labelEvery == 0) Text(b.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }
        }
        Text(
            selected?.let { bars.getOrNull(it)?.caption } ?: "Tap a bar for details",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
